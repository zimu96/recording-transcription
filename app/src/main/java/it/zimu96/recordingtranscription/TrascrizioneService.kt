package it.zimu96.recordingtranscription

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Trascrive in sottofondo le registrazioni in coda, una alla volta (anche a schermo spento).
 * Il modello si carica una volta per tutta la coda e poi si libera la memoria.
 */
class TrascrizioneService : Service() {

    companion object {
        private const val CANALE = "trascrizione"
        private const val ID_NOTIFICA = 2

        @Volatile
        var attivo = false
            private set

        /** Parte solo se il modello c'è; se Android non lo permette ora, la coda resta e riparte alla prossima apertura */
        fun avvia(c: Context) {
            if (!Modello.pronto(c) || Trascrizioni.coda.value.isEmpty()) return
            runCatching {
                ContextCompat.startForegroundService(c, Intent(c, TrascrizioneService::class.java))
            }.onFailure { Log.w(TAG, "trascrizione rimandata: ${it.message}") }
        }
    }

    private var thread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val principale = Handler(Looper.getMainLooper())
    private var ultimaNotifica = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Libreria.carica(this)
        Trascrizioni.carica(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        creaCanale()
        val tipo = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        try {
            ServiceCompat.startForeground(this, ID_NOTIFICA, notifica("Preparo la trascrizione…", null), tipo)
        } catch (e: Exception) {
            Log.w(TAG, "startForeground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (thread == null) {
            attivo = true
            thread = Thread({ lavora() }, "trascrizione").also { it.start() }
        }
        return START_NOT_STICKY
    }

    private fun lavora() {
        prendiWake()
        var t: Trascrittore? = null
        var ok = true
        try {
            // Con la trascrizione dal vivo in corso aspetto: due modelli insieme occuperebbero troppa RAM
            while (DalVivo.inUso) Thread.sleep(1000)
            while (true) {
                val id = Trascrizioni.coda.value.firstOrNull() ?: break
                val r = Libreria.elenco.value.firstOrNull { it.id == id }
                if (r == null) {
                    Trascrizioni.elimina(this, id)
                    continue
                }
                if (t == null) {
                    Trascrizioni.lavoro.value = Trascrizioni.Lavoro(r.id, r.nome, 0f)
                    t = Trascrittore(this)
                }
                try {
                    trascrivi(t, r)
                } catch (e: Throwable) {
                    Log.e(TAG, "trascrizione ${r.nome}", e)
                    Registratore.messaggio.value =
                        "Trascrizione di «${r.nome}» non riuscita: ${e.message ?: e.javaClass.simpleName}"
                }
                Trascrizioni.togliDallaCoda(this, id)
                Trascrizioni.audio(this, id).delete()
            }
        } catch (e: Throwable) {
            ok = false
            Log.e(TAG, "trascrizione", e)
            Registratore.messaggio.value = "Trascrizione non riuscita: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            runCatching { t?.close() }
            rilasciaWake()
            Trascrizioni.lavoro.value = null
            principale.post {
                thread = null
                // Se nel frattempo è arrivata un'altra registrazione, continuo
                if (ok && Trascrizioni.coda.value.isNotEmpty()) {
                    thread = Thread({ lavora() }, "trascrizione").also { it.start() }
                } else {
                    attivo = false
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun trascrivi(t: Trascrittore, r: Registrazione) {
        val t0 = SystemClock.elapsedRealtime()
        val segmenti = ArrayList<Segmento>()
        val emetti: (Segmento) -> Unit = { segmenti += it }
        var ultimo = -1
        val progresso: (Float) -> Unit = { p ->
            val pc = (p * 100).toInt()
            if (pc != ultimo) {
                ultimo = pc
                Trascrizioni.lavoro.value = Trascrizioni.Lavoro(r.id, r.nome, p)
                aggiornaNotifica(r.nome, p)
            }
        }
        progresso(0f)
        t.nuovoAudio()

        val wav = Trascrizioni.audio(this, r.id)
        if (wav.exists()) {
            leggiWav(wav, t, emetti, progresso)
        } else {
            var ric: A16k? = null
            var srRic = 0
            Decodifica.leggi(this, Uri.parse(r.uri)) { x, sr, p ->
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
        // Se nel frattempo la registrazione è stata eliminata, il testo non serve più
        if (Libreria.elenco.value.none { it.id == r.id }) return
        Trascrizioni.salva(this, r.id, segmenti, ms)
        Log.i(TAG, "trascritta «${r.nome}»: ${r.durataMs / 1000} s di audio in ${ms / 1000} s (${segmenti.size} pezzi)")
    }

    /** Il WAV della registrazione (48 kHz mono 16 bit) */
    private fun leggiWav(f: File, t: Trascrittore, emetti: (Segmento) -> Unit, progresso: (Float) -> Unit) {
        val ric = A16k(Wav.SAMPLE_RATE)
        val tot = (f.length() - Wav.HEADER).coerceAtLeast(1)
        val raw = ByteArray(Wav.SAMPLE_RATE * 2) // 1 secondo
        var letti = 0L
        BufferedInputStream(FileInputStream(f), 1 shl 16).use { inp ->
            inp.skip(Wav.HEADER.toLong())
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

    private fun prendiWake() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RecordingTranscription:trascrive")
            ?.apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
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
                NotificationChannel(CANALE, "Trascrizione", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Avanzamento della trascrizione sul telefono"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun notifica(titolo: String, p: Float?): Notification {
        val apri = PendingIntent.getActivity(
            this, 10, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(this, CANALE)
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

    private fun aggiornaNotifica(nome: String, p: Float) {
        val ora = SystemClock.elapsedRealtime()
        if (ora - ultimaNotifica < 1000 && p < 1f) return
        ultimaNotifica = ora
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(ID_NOTIFICA, notifica("Trascrivo «$nome»", p))
        }
    }
}
