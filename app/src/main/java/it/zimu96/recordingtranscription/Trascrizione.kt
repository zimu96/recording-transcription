package it.zimu96.recordingtranscription

import android.app.DownloadManager
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue

const val TAG = "RecTrans"

/** Un pezzo di parlato tra due pause, con il suo testo */
data class Segmento(val inizioMs: Long, val fineMs: Long, val testo: String)

data class Paragrafo(val inizioMs: Long, val testo: String)

/**
 * Modello Parakeet TDT 0.6B v3 (NVIDIA, int8 per sherpa-onnx) + Silero VAD per trovare le pause.
 * Si scarica una volta sola (solo col Wi-Fi) in Android/data/<app>/files/modello.
 */
object Modello {
    const val NOME = "Parakeet TDT 0.6B v3 (NVIDIA)"
    // Versione fissa (commit), così i file e le loro misure non cambiano mai
    private const val HF = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/" +
        "resolve/ed5d745623472f97cfc2e6c2916ee248798fc5a8/"

    class FileModello(val nome: String, val url: String, val byte: Long)

    val FILE = listOf(
        FileModello("encoder.int8.onnx", HF + "encoder.int8.onnx", 652_282_294L),
        FileModello("decoder.int8.onnx", HF + "decoder.int8.onnx", 11_845_274L),
        FileModello("joiner.int8.onnx", HF + "joiner.int8.onnx", 6_355_277L),
        FileModello("tokens.txt", HF + "tokens.txt", 93_939L),
        FileModello(
            "silero_vad.onnx",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx", 643_854L
        ),
    )
    val TOTALE = FILE.sumOf { it.byte }

    sealed interface Stato {
        data object Mancante : Stato
        data class Scarica(val byte: Long, val attesaWifi: Boolean) : Stato
        data object Pronto : Stato
    }

    val stato = MutableStateFlow<Stato>(Stato.Mancante)
    val errore = MutableStateFlow<String?>(null)

    fun cartella(c: Context): File? = c.getExternalFilesDir("modello")

    fun pronto(c: Context): Boolean {
        val d = cartella(c) ?: return false
        return FILE.all { File(d, it.nome).length() == it.byte }
    }

    private fun sp(c: Context) = c.getSharedPreferences("modello", Context.MODE_PRIVATE)

    /** nome file -> id dello scaricamento */
    private fun idInCorso(c: Context): Map<String, Long> =
        sp(c).all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()

    fun scarica(c: Context) {
        val d = cartella(c) ?: run {
            errore.value = "Memoria del telefono non disponibile"
            return
        }
        errore.value = null
        val mancano = FILE.sumOf { f -> if (File(d, f.nome).length() == f.byte) 0L else f.byte }
        if (d.usableSpace < mancano + 100L * 1024 * 1024) {
            errore.value = "Spazio insufficiente: servono circa ${mancano / 1_000_000 + 100} MB liberi"
            return
        }
        val dm = c.getSystemService(DownloadManager::class.java) ?: return
        val ed = sp(c).edit().clear()
        for (f in FILE) {
            val dest = File(d, f.nome)
            if (dest.length() == f.byte) continue
            dest.delete()
            val r = DownloadManager.Request(Uri.parse(f.url))
                .setTitle("Modello per la trascrizione (${f.nome})")
                .setDescription("Recording Transcription")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(c, "modello", f.nome)
                .setAllowedOverMetered(false) // solo Wi-Fi: 670 MB non devono finire sui dati mobili
                .setAllowedOverRoaming(false)
            ed.putLong(f.nome, dm.enqueue(r))
        }
        ed.apply()
        aggiorna(c)
    }

    fun annulla(c: Context) {
        val dm = c.getSystemService(DownloadManager::class.java)
        val ids = idInCorso(c).values.toLongArray()
        if (ids.isNotEmpty()) runCatching { dm?.remove(*ids) }
        sp(c).edit().clear().apply()
        cartella(c)?.let { d -> FILE.forEach { f -> File(d, f.nome).takeIf { it.length() != f.byte }?.delete() } }
        aggiorna(c)
    }

    fun elimina(c: Context) {
        annulla(c)
        cartella(c)?.listFiles()?.forEach { it.delete() }
        aggiorna(c)
    }

    /** Ricalcola lo stato (durante lo scaricamento lo schermo lo chiama ogni secondo) */
    fun aggiorna(c: Context) {
        val prima = stato.value
        if (pronto(c)) {
            if (idInCorso(c).isNotEmpty()) sp(c).edit().clear().apply()
            stato.value = Stato.Pronto
            if (prima !is Stato.Pronto && Trascrizioni.coda.value.isNotEmpty()) TrascrizioneService.avvia(c)
            return
        }
        val ids = idInCorso(c)
        if (ids.isEmpty()) {
            stato.value = Stato.Mancante
            return
        }
        val d = cartella(c)
        val dm = c.getSystemService(DownloadManager::class.java)
        val fatti = HashMap<Long, Long>()
        var attesa = false
        var fallito = false
        var finiti = 0
        runCatching {
            dm?.query(DownloadManager.Query().setFilterById(*ids.values.toLongArray()))?.use { cur ->
                val cId = cur.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                val cSt = cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                val cByte = cur.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val cMotivo = cur.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
                while (cur.moveToNext()) {
                    fatti[cur.getLong(cId)] = cur.getLong(cByte)
                    when (cur.getInt(cSt)) {
                        DownloadManager.STATUS_FAILED -> fallito = true
                        DownloadManager.STATUS_SUCCESSFUL -> finiti++
                        DownloadManager.STATUS_PAUSED -> {
                            val m = cur.getInt(cMotivo)
                            if (m == DownloadManager.PAUSED_QUEUED_FOR_WIFI || m == DownloadManager.PAUSED_WAITING_FOR_NETWORK) {
                                attesa = true
                            }
                        }
                    }
                }
            }
        }
        // Scaricamento sparito, fallito, o finito con un file della misura sbagliata
        if (fallito || fatti.size < ids.size || finiti == ids.size) {
            annulla(c)
            errore.value = "Scaricamento del modello non riuscito: riprova"
            return
        }
        var byte = 0L
        for (f in FILE) {
            val id = ids[f.nome]
            byte += if (id != null) fatti[id] ?: 0L
            else if (d != null && File(d, f.nome).length() == f.byte) f.byte else 0L
        }
        stato.value = Stato.Scarica(byte, attesa)
    }
}

/** Porta l'audio a 16 kHz mono (quello che vogliono VAD e Parakeet), un pezzo alla volta. */
class A16k(private val srIn: Int) {
    private val passo = srIn / 16000.0
    private val mezzo = maxOf(passo / 2, 0.5)
    private var buf = FloatArray(0)
    private var base = 0L // indice assoluto di buf[0]
    private var j = 0L // prossimo campione in uscita

    fun processa(x: FloatArray, n: Int = x.size): FloatArray {
        if (srIn == 16000) return x.copyOf(n)
        val unito = FloatArray(buf.size + n)
        buf.copyInto(unito)
        x.copyInto(unito, buf.size, 0, n)
        buf = unito
        val fine = base + buf.size
        val out = FloatArray(((fine - base) / passo).toInt() + 2)
        var k = 0
        while (k < out.size) {
            val centro = j * passo
            val a = maxOf(base, Math.round(centro - mezzo))
            val b = maxOf(a + 1, Math.round(centro + mezzo))
            if (b > fine) break
            var s = 0f
            for (i in a until b) s += buf[(i - base).toInt()]
            out[k++] = s / (b - a)
            j++
        }
        val prossimo = maxOf(0L, Math.round(j * passo - mezzo))
        val togli = (prossimo - base).coerceIn(0L, buf.size.toLong()).toInt()
        if (togli > 0) {
            buf = buf.copyOfRange(togli, buf.size)
            base += togli
        }
        return out.copyOf(k)
    }
}

/**
 * Motore: Silero VAD divide il parlato sulle pause, Parakeet trascrive ogni pezzo.
 * Il modello resta caricato finché non si chiama close() (circa 1 GB di RAM).
 */
class Trascrittore(c: Context, thread: Int = 2) : AutoCloseable {
    private val dir = Modello.cartella(c)?.path ?: error("modello non trovato")
    private val rec = OfflineRecognizer(
        config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = "$dir/encoder.int8.onnx",
                    decoder = "$dir/decoder.int8.onnx",
                    joiner = "$dir/joiner.int8.onnx",
                ),
                tokens = "$dir/tokens.txt",
                numThreads = thread,
                provider = "cpu",
                modelType = "nemo_transducer",
            ),
            decodingMethod = "greedy_search",
        )
    )
    private var vad: Vad? = null
    private val finestra = 512
    private var resto = FloatArray(0)

    /** Da chiamare all'inizio di ogni audio: i tempi ripartono da zero */
    fun nuovoAudio() {
        vad?.release()
        vad = Vad(
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = "$dir/silero_vad.onnx",
                    threshold = 0.5f,
                    minSilenceDuration = 0.5f,
                    minSpeechDuration = 0.25f,
                    windowSize = finestra,
                    maxSpeechDuration = 20f,
                ),
                sampleRate = 16000,
                numThreads = 1,
                provider = "cpu",
            )
        )
        resto = FloatArray(0)
    }

    /** Audio a 16 kHz; per ogni pezzo di parlato finito chiama [emetti] */
    fun accetta(x: FloatArray, emetti: (Segmento) -> Unit) {
        val v = vad ?: error("nuovoAudio() non chiamato")
        val dati = if (resto.isEmpty()) x else resto + x
        var i = 0
        while (i + finestra <= dati.size) {
            v.acceptWaveform(dati.copyOfRange(i, i + finestra))
            i += finestra
            svuota(v, emetti)
        }
        resto = dati.copyOfRange(i, dati.size)
    }

    fun fine(emetti: (Segmento) -> Unit) {
        val v = vad ?: return
        if (resto.isNotEmpty()) {
            v.acceptWaveform(resto + FloatArray(finestra - resto.size))
            resto = FloatArray(0)
        }
        v.flush()
        svuota(v, emetti)
    }

    private fun svuota(v: Vad, emetti: (Segmento) -> Unit) {
        while (!v.empty()) {
            val s = v.front()
            v.pop()
            val st = rec.createStream()
            try {
                st.acceptWaveform(s.samples, 16000)
                rec.decode(st)
                val t = rec.getResult(st).text.trim()
                if (t.isNotEmpty()) {
                    val inizio = s.start * 1000 / 16000
                    emetti(Segmento(inizio, inizio + s.samples.size * 1000L / 16000, t))
                }
            } finally {
                st.release()
            }
        }
    }

    override fun close() {
        vad?.release()
        vad = null
        rec.release()
    }
}

/** Legge un file audio qualsiasi (MP3, M4A, OGG, WAV) e lo passa a pezzi in mono float. */
object Decodifica {
    fun leggi(c: Context, u: Uri, blocco: (FloatArray, Int, Float) -> Unit) {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(c, u, null)
            val tr = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("nel file non c'è audio")
            ex.selectTrack(tr)
            val fmt = ex.getTrackFormat(tr)
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            try {
                dec.configure(fmt, null, null, 0)
                dec.start()
                var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                var float = false
                val info = MediaCodec.BufferInfo()
                var fineIn = false
                while (true) {
                    if (!fineIn) {
                        val i = dec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val b = dec.getInputBuffer(i)!!
                            val n = ex.readSampleData(b, 0)
                            if (n < 0) {
                                dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                fineIn = true
                            } else {
                                dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                                ex.advance()
                            }
                        }
                    }
                    val o = dec.dequeueOutputBuffer(info, 10_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = dec.outputFormat
                        sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        val ob = dec.getOutputBuffer(o)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.nativeOrder())
                        val mono = if (float) {
                            val fb = ob.asFloatBuffer()
                            FloatArray(fb.remaining() / ch) { k ->
                                var s = 0f
                                for (q in 0 until ch) s += fb.get(k * ch + q)
                                s / ch
                            }
                        } else {
                            val sb = ob.asShortBuffer()
                            FloatArray(sb.remaining() / ch) { k ->
                                var s = 0f
                                for (q in 0 until ch) s += sb.get(k * ch + q)
                                s / ch / 32768f
                            }
                        }
                        dec.releaseOutputBuffer(o, false)
                        if (mono.isNotEmpty()) {
                            val p = if (durUs > 0) (info.presentationTimeUs.toFloat() / durUs).coerceIn(0f, 1f) else 0f
                            blocco(mono, sr, p)
                        }
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            } finally {
                runCatching { dec.stop() }
                dec.release()
            }
        } finally {
            ex.release()
        }
    }
}

/** Trascrizioni salvate (filesDir/trascrizioni/<id>.json) e coda di quelle da fare. */
object Trascrizioni {
    data class Lavoro(val id: String, val nome: String, val progresso: Float)

    val pronte = MutableStateFlow<Set<String>>(emptySet())
    val coda = MutableStateFlow<List<String>>(emptyList())
    val lavoro = MutableStateFlow<Lavoro?>(null)

    /** Testo che compare mentre registri con "dal vivo" acceso */
    val dalVivo = MutableStateFlow<List<Segmento>>(emptyList())

    private fun dir(c: Context) = File(c.filesDir, "trascrizioni").apply { mkdirs() }
    fun file(c: Context, id: String) = File(dir(c), "$id.json")

    /** Copia WAV della registrazione, tenuta solo finché non è trascritta (qualità piena, niente decodifica) */
    fun audio(c: Context, id: String) = File(dir(c), "$id.wav")

    private fun sp(c: Context) = c.getSharedPreferences("trascrizioni", Context.MODE_PRIVATE)

    @Synchronized
    fun carica(c: Context) {
        pronte.value = dir(c).list()?.filter { it.endsWith(".json") }?.map { it.removeSuffix(".json") }?.toSet()
            ?: emptySet()
        coda.value = sp(c).getString("coda", "")!!.split(',').filter { it.isNotBlank() }
    }

    @Synchronized
    private fun impostaCoda(c: Context, l: List<String>) {
        coda.value = l
        sp(c).edit().putString("coda", l.joinToString(",")).apply()
    }

    fun accoda(c: Context, id: String) {
        synchronized(this) { if (id !in coda.value) impostaCoda(c, coda.value + id) }
        TrascrizioneService.avvia(c)
    }

    fun togliDallaCoda(c: Context, id: String) = synchronized(this) { impostaCoda(c, coda.value - id) }

    fun scriviFile(f: File, segmenti: List<Segmento>, msLavoro: Long) {
        val a = JSONArray()
        segmenti.forEach { s -> a.put(JSONArray().put(s.inizioMs).put(s.fineMs).put(s.testo)) }
        val o = JSONObject().put("modello", Modello.NOME).put("msLavoro", msLavoro).put("segmenti", a)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(f)
    }

    fun salva(c: Context, id: String, segmenti: List<Segmento>, msLavoro: Long) {
        scriviFile(file(c, id), segmenti, msLavoro)
        synchronized(this) { pronte.value = pronte.value + id }
    }

    /** La trascrizione fatta dal vivo diventa quella della registrazione appena salvata */
    fun adotta(c: Context, f: File, id: String): Boolean {
        if (!f.exists() || !f.renameTo(file(c, id))) return false
        synchronized(this) { pronte.value = pronte.value + id }
        return true
    }

    fun leggi(c: Context, id: String): List<Segmento> = runCatching {
        val a = JSONObject(file(c, id).readText()).getJSONArray("segmenti")
        (0 until a.length()).map { i ->
            val s = a.getJSONArray(i)
            Segmento(s.getLong(0), s.getLong(1), s.getString(2))
        }
    }.getOrDefault(emptyList())

    fun elimina(c: Context, id: String) {
        file(c, id).delete()
        audio(c, id).delete()
        togliDallaCoda(c, id)
        synchronized(this) { pronte.value = pronte.value - id }
    }
}

/**
 * Testo un po' ordinato: nuovo paragrafo quando chi parla fa una pausa lunga,
 * oppure quando il paragrafo è già lungo e la frase è finita.
 */
fun paragrafi(seg: List<Segmento>): List<Paragrafo> {
    val out = ArrayList<Paragrafo>()
    var sb = StringBuilder()
    var inizio = 0L
    var fineUltimo = -1L
    for (s in seg) {
        val pausa = if (fineUltimo < 0) 0L else s.inizioMs - fineUltimo
        val lungo = sb.length > 600 && sb.last() in ".?!"
        if (sb.isNotEmpty() && (pausa >= 1500 || lungo)) {
            out += Paragrafo(inizio, sb.toString())
            sb = StringBuilder()
        }
        if (sb.isEmpty()) inizio = s.inizioMs else sb.append(' ')
        sb.append(s.testo)
        fineUltimo = s.fineMs
    }
    if (sb.isNotEmpty()) out += Paragrafo(inizio, sb.toString())
    return out
}

fun testoSemplice(r: Registrazione, seg: List<Segmento>): String = buildString {
    appendLine(r.nome)
    appendLine("${dataBreve(r.data)} · durata ${tempo(r.durataMs)}")
    for (p in paragrafi(seg)) {
        appendLine()
        appendLine(p.testo)
    }
}

/**
 * Trascrizione mentre si registra: il servizio di registrazione passa l'audio qui,
 * un thread a parte lo trascrive. Alla fine il testo è già pronto (stesso modello: niente seconda passata).
 */
object DalVivo {
    private val coda = LinkedBlockingQueue<FloatArray>()
    private val FINE = FloatArray(0)

    @Volatile private var thread: Thread? = null
    @Volatile private var annullato = false
    @Volatile private var accetta = false

    val inUso: Boolean get() = thread != null

    fun avvia(c: Context) {
        coda.clear()
        annullato = false
        accetta = true
        Trascrizioni.dalVivo.value = emptyList()
        val app = c.applicationContext
        thread = Thread({ lavora(app) }, "dal-vivo").also { it.start() }
    }

    fun metti(pcm: ShortArray, n: Int) {
        if (accetta) coda.offer(FloatArray(n) { pcm[it] / 32768f })
    }

    fun termina() {
        if (accetta) {
            accetta = false
            coda.offer(FINE)
        }
    }

    fun annulla() {
        annullato = true
        termina()
    }

    /** Aspetta che finisca di trascrivere l'ultimo pezzo (da chiamare fuori dal thread principale) */
    fun attendi() {
        thread?.join()
    }

    private fun lavora(c: Context) {
        val segmenti = ArrayList<Segmento>()
        val t0 = SystemClock.elapsedRealtime()
        var t: Trascrittore? = null
        try {
            t = Trascrittore(c)
            t.nuovoAudio()
            val r = A16k(Wav.SAMPLE_RATE)
            val emetti: (Segmento) -> Unit = { s ->
                segmenti += s
                Trascrizioni.dalVivo.value = segmenti.toList()
            }
            while (true) {
                val x = coda.take()
                if (x === FINE) break
                if (!annullato) t.accetta(r.processa(x), emetti)
            }
            if (!annullato) {
                t.fine(emetti)
                Trascrizioni.scriviFile(InCorso.trascrizione(c), segmenti, SystemClock.elapsedRealtime() - t0)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "dal vivo", e)
            accetta = false
            coda.clear()
            Registratore.messaggio.value = "Trascrizione dal vivo non riuscita: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            runCatching { t?.close() }
            thread = null
        }
    }
}
