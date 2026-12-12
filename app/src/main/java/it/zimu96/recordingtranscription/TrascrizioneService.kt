package it.zimu96.recordingtranscription

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Trascrive le registrazioni in coda, una alla volta, in un thread dell'app.
 * Il servizio in primo piano ([TrascrizioneService]) serve solo a non farla chiudere da Android
 * a schermo spento: se Android non lo permette, la trascrizione va avanti lo stesso finché l'app è aperta.
 * Il modello si carica una volta per tutta la coda e poi si libera la memoria.
 */
object Lavoratore {
    @Volatile
    var attivo = false
        private set

    private val principale = Handler(Looper.getMainLooper())

    /** Con «Trascrivi solo quando è in carica» acceso e il telefono staccato passano solo quelle chieste «adesso» */
    private fun prossima(c: Context): String? {
        val coda = Trascrizioni.coda.value
        if (coda.isEmpty()) return null
        if (!Prefs.soloInCarica(c) || Carica.controlla(c)) return coda.first()
        val subito = Trascrizioni.subito.value
        return coda.firstOrNull { it in subito }
    }

    fun avvia(c: Context) {
        val app = c.applicationContext
        if (!Modello.pronto(app) || Trascrizioni.coda.value.isEmpty()) return
        if (prossima(app) == null) {
            // Aspettano la carica: Android mi richiama quando attacchi il caricatore
            CaricaJob.programma(app)
            return
        }
        synchronized(this) {
            if (attivo) return
            attivo = true
        }
        Thread({ ciclo(app) }, "trascrizione").start()
        runCatching {
            ContextCompat.startForegroundService(app, Intent(app, TrascrizioneService::class.java))
        }.onFailure { Diario.scrivi(app, "servizio non avviato: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun ciclo(c: Context) {
        val wl = c.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RecordingTranscription:trascrive")
            ?.apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        var t: Trascrittore? = null
        try {
            // Con la trascrizione dal vivo in corso aspetto: due modelli insieme occuperebbero troppa RAM
            while (DalVivo.inUso) Thread.sleep(1000)
            while (true) {
                val id = prossima(c) ?: break
                val r = Libreria.elenco.value.firstOrNull { it.id == id }
                if (r == null) {
                    Trascrizioni.elimina(c, id)
                    continue
                }
                try {
                    val motore = t ?: run {
                        Trascrizioni.lavoro.value = Trascrizioni.Lavoro(r.id, r.nome, 0f)
                        val t0 = SystemClock.elapsedRealtime()
                        Trascrittore(c).also {
                            t = it
                            Diario.scrivi(c, "modello caricato in ${SystemClock.elapsedRealtime() - t0} ms")
                        }
                    }
                    trascrivi(c, motore, r)
                    Trascrizioni.togliDallaCoda(c, id)
                    Trascrizioni.audio(c, id).delete()
                    Unioni.aggiorna(c)
                } catch (e: Throwable) {
                    Trascrizioni.segnaErrore(c, id, "${e.javaClass.simpleName}: ${e.message ?: ""}")
                    Registratore.messaggio.value = "Trascrizione di «${r.nome}» non riuscita"
                    Unioni.aggiorna(c)
                    // Se non si è caricato nemmeno il modello, inutile provare le altre
                    if (t == null) {
                        Trascrizioni.coda.value.forEach { Trascrizioni.segnaErrore(c, it, "modello non caricato") }
                        break
                    }
                }
            }
        } catch (e: Throwable) {
            Diario.scrivi(c, "errore nel ciclo: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            runCatching { t?.close() }
            runCatching { Unioni.aggiorna(c) }
            wl?.let { if (it.isHeld) it.release() }
            Trascrizioni.lavoro.value = null
            principale.post {
                synchronized(this) { attivo = false }
                TrascrizioneService.finisci(c)
                // Se nel frattempo è arrivata un'altra registrazione, riparto (o aspetto la carica)
                if (Trascrizioni.coda.value.isNotEmpty()) avvia(c)
            }
        }
    }

    private fun trascrivi(c: Context, t: Trascrittore, r: Registrazione) {
        val t0 = SystemClock.elapsedRealtime()
        // Se Android aveva chiuso l'app a metà, si riparte dal punto salvato invece che da zero
        val parz = Trascrizioni.leggiParziale(c, r.id, r.durataMs)
        val daMs = parz?.second ?: 0L
        val segmenti = ArrayList<Segmento>(parz?.first ?: emptyList())
        if (parz != null) Diario.scrivi(c, "ripresa di «${r.nome}» dal minuto ${daMs / 60000} (${segmenti.size} pezzi già fatti)")
        var ultimoSalvataggio = SystemClock.elapsedRealtime()
        val emetti: (Segmento) -> Unit = { s ->
            segmenti += Segmento(s.inizioMs + daMs, s.fineMs + daMs, s.testo)
            val ora = SystemClock.elapsedRealtime()
            if (ora - ultimoSalvataggio > 30_000) {
                ultimoSalvataggio = ora
                Trascrizioni.salvaParziale(c, r.id, r.durataMs, segmenti, segmenti.last().fineMs)
            }
        }
        var ultimo = -1
        val progresso: (Float) -> Unit = { p ->
            val pc = (p * 100).toInt()
            if (pc != ultimo) {
                ultimo = pc
                Trascrizioni.lavoro.value = Trascrizioni.Lavoro(r.id, r.nome, p)
                TrascrizioneService.aggiornaNotifica(c, r.nome, p)
            }
        }
        progresso(0f)
        t.nuovoAudio()

        val wav = Trascrizioni.audio(c, r.id)
        val daWav = wav.exists()
        if (daWav) {
            leggiWav(wav, t, emetti, progresso, daMs)
        } else {
            var ric: A16k? = null
            var srRic = 0
            Decodifica.leggi(c, Uri.parse(r.uri), daMs) { x, sr, p ->
                if (ric == null || sr != srRic) {
                    ric = A16k(sr)
                    srRic = sr
                }
                t.accetta(ric!!.processa(x), emetti)
                progresso(p)
            }
        }
        t.fine(emetti)
        val ms = SystemClock.elapsedRealtime() - t0
        Diario.scrivi(
            c, "trascritta: ${r.durataMs / 1000} s di audio in ${ms / 1000} s, ${segmenti.size} pezzi" +
                if (daWav) " (dal WAV)" else " (dal file ${r.formato})"
        )
        // Se nel frattempo la registrazione è stata eliminata, il testo non serve più
        if (Libreria.elenco.value.none { it.id == r.id }) return
        Trascrizioni.salva(c, r, segmenti, ms)
    }

    /** Il WAV della registrazione (48 kHz mono 16 bit) */
    private fun leggiWav(f: File, t: Trascrittore, emetti: (Segmento) -> Unit, progresso: (Float) -> Unit, daMs: Long = 0L) {
        val ric = A16k(Wav.SAMPLE_RATE)
        val tot = (f.length() - Wav.HEADER).coerceAtLeast(1)
        val raw = ByteArray(Wav.SAMPLE_RATE * 2) // 1 secondo
        val salto = (daMs * Wav.SAMPLE_RATE / 1000) * 2
        var letti = salto
        BufferedInputStream(FileInputStream(f), 1 shl 16).use { inp ->
            var daSaltare = Wav.HEADER.toLong() + salto
            while (daSaltare > 0) { val k = inp.skip(daSaltare); if (k <= 0) break; daSaltare -= k }
            while (true) {
                var n = 0
                while (n < raw.size) {
                    val k = inp.read(raw, n, raw.size - n)
                    if (k < 0) break
                    n += k
                }
                n = n and 1.inv()
                if (n <= 0) break
                val sb = ByteBuffer.wrap(raw, 0, n).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val x = FloatArray(n / 2) { sb.get(it) / 32768f }
                t.accetta(ric.processa(x), emetti)
                letti += n
                progresso(letti.toFloat() / tot)
            }
        }
    }
}

/**
 * Con «Trascrivi solo quando è in carica»: Android avvia questo lavoro quando attacchi il caricatore
 * (anche ad app chiusa) e la coda riparte.
 */
class CaricaJob : JobService() {
    companion object {
        private const val ID = 7

        fun programma(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java) ?: return
            if (js.getPendingJob(ID) != null) return
            val info = JobInfo.Builder(ID, ComponentName(c, CaricaJob::class.java))
                .setRequiresCharging(true)
                .build()
            runCatching { js.schedule(info) }
                .onFailure { Diario.scrivi(c, "attesa carica non programmata: ${it.message}") }
        }
    }

    override fun onStartJob(params: JobParameters?): Boolean {
        Lavoratore.avvia(applicationContext)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false
}

/**
 * Servizio in primo piano con la notifica dell'avanzamento: tiene viva l'app mentre [Lavoratore] trascrive.
 * Prova più tipi di servizio, perché alcuni telefoni ne rifiutano qualcuno.
 */
class TrascrizioneService : Service() {

    companion object {
        private const val CANALE = "trascrizione"
        private const val ID_NOTIFICA = 2

        @Volatile
        private var istanza: TrascrizioneService? = null

        @Volatile
        private var ultimaNotifica = 0L

        /** Chiamato dal thread principale quando la coda è finita */
        fun finisci(c: Context) {
            istanza?.chiudi()
            runCatching { c.getSystemService(NotificationManager::class.java)?.cancel(ID_NOTIFICA) }
        }

        fun aggiornaNotifica(c: Context, nome: String, p: Float) {
            val ora = SystemClock.elapsedRealtime()
            if (ora - ultimaNotifica < 1000 && p < 1f) return
            ultimaNotifica = ora
            runCatching {
                creaCanale(c)
                c.getSystemService(NotificationManager::class.java)
                    ?.notify(ID_NOTIFICA, notifica(c, "Trascrivo «$nome»", p))
            }
        }

        private fun creaCanale(c: Context) {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CANALE) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CANALE, "Trascrizione", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Avanzamento della trascrizione sul telefono"
                        setShowBadge(false)
                    }
                )
            }
        }

        private fun notifica(c: Context, titolo: String, p: Float?): Notification {
            val apri = PendingIntent.getActivity(
                c, 10, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val b = NotificationCompat.Builder(c, CANALE)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(titolo)
                .setContentIntent(apri)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            if (p == null) b.setProgress(0, 0, true)
            else b.setProgress(100, (p * 100).toInt(), false).setContentText("${(p * 100).toInt()}%")
            return b.build()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        istanza = this
    }

    override fun onDestroy() {
        if (istanza === this) istanza = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        creaCanale(this)
        val tipi = buildList {
            if (Build.VERSION.SDK_INT >= 35) add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING to "mediaProcessing")
            add(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC to "dataSync")
            if (Build.VERSION.SDK_INT >= 34) add(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE to "specialUse")
        }
        var ok = false
        for ((tipo, nome) in tipi) {
            try {
                ServiceCompat.startForeground(this, ID_NOTIFICA, notifica(this, "Preparo la trascrizione…", null), tipo)
                Diario.scrivi(this, "servizio in primo piano: $nome")
                ok = true
                break
            } catch (e: Exception) {
                Diario.scrivi(this, "servizio $nome rifiutato: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        // Se Android li rifiuta tutti mi fermo subito (altrimenti chiuderebbe l'app con un errore):
        // la trascrizione continua lo stesso finché l'app resta aperta.
        if (!ok || !Lavoratore.attivo) chiudi()
        return START_NOT_STICKY
    }

    private fun chiudi() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
}
