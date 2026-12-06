package it.zimu96.recordingtranscription

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max

/**
 * Registra dal microfono in un servizio "in primo piano" (notifica fissa):
 * continua a schermo spento, con l'app in sottofondo e anche chiudendola dalle recenti.
 * L'audio va in un WAV nella memoria dell'app; la conversione nel formato scelto si fa al salvataggio.
 */
class RecorderService : Service() {

    companion object {
        const val AVVIA = "it.zimu96.recordingtranscription.AVVIA"
        const val PAUSA = "it.zimu96.recordingtranscription.PAUSA"
        const val RIPRENDI = "it.zimu96.recordingtranscription.RIPRENDI"
        const val FERMA = "it.zimu96.recordingtranscription.FERMA"
        const val NUOVA_PARTE = "it.zimu96.recordingtranscription.NUOVA_PARTE"
        const val CAMBIA_MODO = "it.zimu96.recordingtranscription.CAMBIA_MODO"
        private const val EXTRA_MODO = "modo"
        private const val CANALE = "registrazione"
        private const val ID_NOTIFICA = 1

        @Volatile
        var attivo = false
            private set

        /** [modo]: [MODO_NORMALE] (un file) o [MODO_PARTI] (congressi, riunioni) */
        fun avvia(c: Context, modo: String = Prefs.modo(c)) {
            Prefs.setModo(c, modo)
            ContextCompat.startForegroundService(
                c, Intent(c, RecorderService::class.java).setAction(AVVIA).putExtra(EXTRA_MODO, modo)
            )
        }

        fun comando(c: Context, azione: String) {
            if (attivo) c.startService(Intent(c, RecorderService::class.java).setAction(azione))
        }

        /** Cambia modalità mentre registri (per esempio se hai premuto il tasto con quella sbagliata) */
        fun cambiaModo(c: Context, modo: String) {
            if (attivo) {
                c.startService(Intent(c, RecorderService::class.java).setAction(CAMBIA_MODO).putExtra(EXTRA_MODO, modo))
            } else {
                Prefs.setModo(c, modo)
            }
        }
    }

    @Volatile private var inPausa = false
    @Volatile private var fermare = false
    @Volatile private var msRegistrati = 0L
    @Volatile private var taglia = false
    @Volatile private var spazioMin: Long? = null
    private var thread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val principale = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            AVVIA -> inizia(intent.getStringExtra(EXTRA_MODO) ?: Prefs.modo(this))
            PAUSA -> if (attivo && !inPausa) {
                inPausa = true
                rilasciaWake()
                aggiornaNotifica()
            }
            RIPRENDI -> if (attivo && inPausa) {
                inPausa = false
                prendiWake()
                aggiornaNotifica()
            }
            FERMA -> ferma()
            NUOVA_PARTE -> if (attivo) taglia = true
            CAMBIA_MODO -> if (attivo) {
                Sessione.cambiaModo(this, intent.getStringExtra(EXTRA_MODO) ?: MODO_NORMALE)
                aggiornaNotifica()
            }
            else -> if (!attivo) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun inizia(modo: String) {
        creaCanale()
        // Va chiamato subito (entro 5 secondi da startForegroundService), anche se stiamo già registrando
        val ok = try {
            ServiceCompat.startForeground(
                this, ID_NOTIFICA, notifica(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            true
        } catch (e: Exception) {
            Registratore.messaggio.value = "Non riesco ad avviare la registrazione: ${e.message}"
            false
        }
        if (!ok) {
            stopSelf()
            return
        }
        if (attivo) return

        val wav = InCorso.wav(this)
        Sessione.carica(this)
        if ((wav.exists() && wav.length() > Wav.HEADER) || Sessione.tagli.value > 0 || Sessione.inAttesa()) {
            // C'è ancora una registrazione da salvare (o una a parti da chiudere): non la sovrascrivo
            Registratore.controllaRecupero(this)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        attivo = true
        inPausa = false
        fermare = false
        taglia = false
        msRegistrati = 0L
        spazioMin = null
        Sessione.inizia(this, modo)
        aggiornaNotifica() // titolo e tasti della modalità scelta
        InCorso.segnaInizio(this)
        InCorso.trascrizione(this).delete()
        Trascrizioni.dalVivo.value = emptyList()
        // Dal vivo solo se acceso nelle Impostazioni e se il modello non sta già lavorando (troppa RAM)
        if (Prefs.dalVivo(this) && Modello.pronto(this) && !Lavoratore.attivo && !DalVivo.inUso) {
            DalVivo.avvia(this)
        }
        Registratore.info.value = Registratore.Info(Registratore.Stato.REGISTRA)
        prendiWake()
        thread = Thread({ ciclo(wav) }, "registrazione").also { it.start() }
    }

    @SuppressLint("MissingPermission")
    private fun ciclo(wav: File) {
        val sr = Wav.SAMPLE_RATE
        val blocco = sr / 5 // 200 ms: poche letture al secondo = meno risvegli del processore
        val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, max(minBuf, blocco * 4)
            )
        } catch (e: Exception) {
            null
        }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            erroreDalThread("Il microfono non è disponibile (forse lo sta usando un'altra app)")
            return
        }

        val pcm = ShortArray(blocco)
        val byte = ByteArray(blocco * 2)
        var scritti = 0L
        var letture = 0
        var out = try {
            BufferedOutputStream(FileOutputStream(wav), 1 shl 16)
        } catch (e: Exception) {
            rec.release()
            erroreDalThread("Non riesco a scrivere la registrazione: ${e.message}")
            return
        }
        try {
            out.write(Wav.intestazione(0))
            while (!fermare) {
                if (taglia) {
                    taglia = false
                    // «Nuova parte»: chiudo questo file e ne apro subito un altro (il microfono non si ferma)
                    if (scritti >= sr * 2L) {
                        out.flush()
                        out.close()
                        Wav.sistema(wav)
                        if (!Sessione.consegna(this, wav)) {
                            erroreDalThread("Non riesco a chiudere la parte")
                            break
                        }
                        InCorso.segnaInizio(this)
                        out = BufferedOutputStream(FileOutputStream(wav), 1 shl 16)
                        out.write(Wav.intestazione(0))
                        scritti = 0L
                        msRegistrati = 0L
                        if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) InCorso.segnaAncora(this, 0)
                        Registratore.info.value = Registratore.Info(
                            if (inPausa) Registratore.Stato.PAUSA else Registratore.Stato.REGISTRA,
                            0L, 0f, Sessione.tagli.value + 1, spazioMin,
                        )
                        principale.post { aggiornaNotifica() }
                    }
                }
                if (inPausa) {
                    if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        rec.stop()
                        out.flush()
                        Registratore.info.value = Registratore.Info(
                            Registratore.Stato.PAUSA, msRegistrati, 0f, Sessione.tagli.value + 1, spazioMin,
                        )
                    }
                    Thread.sleep(150)
                    continue
                }
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    rec.startRecording()
                    if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        erroreDalThread("Il microfono non è disponibile (forse lo sta usando un'altra app)")
                        break
                    }
                    InCorso.segnaAncora(this, scritti * 1000 / (sr * 2))
                }
                val n = rec.read(pcm, 0, pcm.size)
                if (n < 0) {
                    erroreDalThread("Errore del microfono ($n)")
                    break
                }
                if (n == 0) continue
                var picco = 0
                for (i in 0 until n) {
                    val v = pcm[i].toInt()
                    byte[2 * i] = v.toByte()
                    byte[2 * i + 1] = (v shr 8).toByte()
                    val a = abs(v)
                    if (a > picco) picco = a
                }
                out.write(byte, 0, n * 2)
                DalVivo.metti(pcm, n)
                scritti += n * 2
                msRegistrati = scritti * 1000 / (sr * 2)
                Registratore.info.value = Registratore.Info(
                    Registratore.Stato.REGISTRA, msRegistrati, picco / 32768f, Sessione.tagli.value + 1, spazioMin,
                )
                // Ogni 10 secondi: spazio libero. Se sta finendo mi fermo, così quello registrato si salva.
                if (++letture % 50 == 0) {
                    if (Spazio.finito(this, msRegistrati)) {
                        erroreDalThread("Spazio quasi finito: ho fermato la registrazione così non perdi niente")
                        break
                    }
                    val m = Spazio.minuti(this, msRegistrati).takeIf { it < 30 }
                    if (m != spazioMin) {
                        spazioMin = m
                        principale.post { aggiornaNotifica() }
                    }
                }
            }
        } catch (e: Exception) {
            erroreDalThread("Registrazione interrotta: ${e.message}")
        } finally {
            runCatching { if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec.stop() }
            rec.release()
            runCatching { out.flush(); out.close() }
            Wav.sistema(wav)
        }
    }

    private fun erroreDalThread(msg: String) {
        principale.post {
            Registratore.messaggio.value = msg
            ferma()
        }
    }

    private fun ferma() {
        if (!attivo) {
            stopSelf()
            return
        }
        chiudiRegistrazione()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun chiudiRegistrazione() {
        fermare = true
        thread?.join(3000)
        thread = null
        attivo = false
        inPausa = false
        rilasciaWake()
        Registratore.info.value = Registratore.Info()
        val wav = InCorso.wav(this)
        if (Sessione.tagli.value > 0) {
            // Registrazione a parti: quello che resta è l'ultima parte, poi la finestra con nome / trascrivi / unisci
            Sessione.finisci(this, wav)
        } else if (wav.exists() && Wav.durataMs(wav) >= 300) {
            DalVivo.termina() // finisce l'ultimo pezzo mentre compare la finestra di salvataggio
            Registratore.recuperata.value = false
            Registratore.daSalvare.value = wav
        } else {
            DalVivo.annulla()
            InCorso.pulisci(this)
        }
    }

    override fun onDestroy() {
        if (attivo) chiudiRegistrazione()
        super.onDestroy()
    }

    private fun prendiWake() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RecordingTranscription:registra")
            ?.apply {
                setReferenceCounted(false)
                acquire(12 * 60 * 60 * 1000L)
            }
    }

    private fun rilasciaWake() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun creaCanale() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CANALE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CANALE, "Registrazione in corso", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Tempo e tasti Pausa / Ferma mentre registri"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setShowBadge(false)
                }
            )
        }
    }

    private fun notifica(): Notification {
        val flag = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val apri = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flag
        )
        // "Ferma" apre l'app, che chiede nome e formato
        val ferma = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.AZIONE_FERMA)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flag
        )
        val pausa = PendingIntent.getService(
            this, 2,
            Intent(this, RecorderService::class.java).setAction(if (inPausa) RIPRENDI else PAUSA), flag
        )
        val parti = Sessione.modo.value == MODO_PARTI
        val tagli = Sessione.tagli.value
        val titolo = buildString {
            if (parti) append("A parti · ")
            if (parti || tagli > 0) append("parte ${tagli + 1} · ")
            append(if (inPausa) "in pausa" else "sto registrando")
        }.replaceFirstChar { it.uppercase() }
        val b = NotificationCompat.Builder(this, CANALE)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(titolo)
            .setContentIntent(apri)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                if (inPausa) R.drawable.ic_mic else R.drawable.ic_pause,
                if (inPausa) "Riprendi" else "Pausa", pausa
            )
        if (parti) {
            val nuova = PendingIntent.getService(
                this, 3, Intent(this, RecorderService::class.java).setAction(NUOVA_PARTE), flag
            )
            b.addAction(R.drawable.ic_mic, "Nuova parte", nuova)
        }
        b.addAction(R.drawable.ic_stop, if (parti || tagli > 0) "Fine" else "Ferma e salva", ferma)
        val spazio = spazioMin?.let { "Spazio per ancora circa $it min" }
        if (inPausa) {
            b.setContentText(spazio ?: "Registrati ${tempo(msRegistrati)}").setShowWhen(false)
        } else {
            b.setContentText(spazio ?: "Tocca per aprire")
                .setUsesChronometer(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis() - msRegistrati)
        }
        return b.build()
    }

    private fun aggiornaNotifica() {
        runCatching { getSystemService(NotificationManager::class.java)?.notify(ID_NOTIFICA, notifica()) }
    }
}
