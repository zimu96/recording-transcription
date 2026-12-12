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
import java.util.concurrent.CountDownLatch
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
            if (prima !is Stato.Pronto && Trascrizioni.coda.value.isNotEmpty()) Lavoratore.avvia(c)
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

/**
 * Porta l'audio a 16 kHz mono (quello che vogliono VAD e Parakeet), un pezzo alla volta.
 * Da 48 kHz (le nostre registrazioni) usa un vero filtro passa-basso: senza, i suoni acuti
 * (s, z, f) si "ripiegano" sulle frequenze della voce e il modello capisce peggio.
 */
class A16k(private val srIn: Int) {
    private val k = if (srIn >= 16000 && srIn % 16000 == 0) srIn / 16000 else 0

    // Filtro FIR (sinc con finestra di Blackman), taglio a ~7,2 kHz
    private val h: FloatArray = if (k > 1) {
        val n = 21 * k
        val fc = 0.45 / k // frequenza di taglio rispetto alla frequenza d'ingresso
        val m = (n - 1) / 2.0
        val v = DoubleArray(n) { i ->
            val x = i - m
            val sinc = if (x == 0.0) 2 * fc else Math.sin(2 * Math.PI * fc * x) / (Math.PI * x)
            val w = 0.42 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1)) + 0.08 * Math.cos(4 * Math.PI * i / (n - 1))
            sinc * w
        }
        val s = v.sum()
        FloatArray(n) { (v[it] / s).toFloat() }
    } else FloatArray(0)
    private var storia = FloatArray(maxOf(h.size - 1, 0))
    private var off = 0

    // Ripiego per frequenze strane (mai usato con le nostre registrazioni): media semplice
    private val passo = srIn / 16000.0
    private val mezzo = maxOf(passo / 2, 0.5)
    private var buf = FloatArray(0)
    private var base = 0L
    private var j = 0L

    fun processa(x: FloatArray, n: Int = x.size): FloatArray = when {
        k == 1 -> x.copyOf(n)
        k > 1 -> fir(x, n)
        else -> media(x, n)
    }

    private fun fir(x: FloatArray, n: Int): FloatArray {
        val nh = h.size
        val w = FloatArray(storia.size + n)
        storia.copyInto(w)
        x.copyInto(w, storia.size, 0, n)
        var t = nh - 1 + off
        val out = FloatArray(maxOf(0, (w.size - t + k - 1) / k))
        var q = 0
        while (t < w.size) {
            var s = 0f
            var i = 0
            while (i < nh) {
                s += h[i] * w[t - i]
                i++
            }
            out[q++] = s
            t += k
        }
        off = t - w.size
        storia = w.copyOfRange(w.size - (nh - 1), w.size)
        return if (q == out.size) out else out.copyOf(q)
    }

    private fun media(x: FloatArray, n: Int): FloatArray {
        val unito = FloatArray(buf.size + n)
        buf.copyInto(unito)
        x.copyInto(unito, buf.size, 0, n)
        buf = unito
        val fine = base + buf.size
        val out = FloatArray(((fine - base) / passo).toInt() + 2)
        var q = 0
        while (q < out.size) {
            val centro = j * passo
            val a = maxOf(base, Math.round(centro - mezzo))
            val b = maxOf(a + 1, Math.round(centro + mezzo))
            if (b > fine) break
            var s = 0f
            for (i in a until b) s += buf[(i - base).toInt()]
            out[q++] = s / (b - a)
            j++
        }
        val prossimo = maxOf(0L, Math.round(j * passo - mezzo))
        val togli = (prossimo - base).coerceIn(0L, buf.size.toLong()).toInt()
        if (togli > 0) {
            buf = buf.copyOfRange(togli, buf.size)
            base += togli
        }
        return out.copyOf(q)
    }
}

/**
 * Motore: Silero VAD trova dove si parla; i pezzi vicini vengono uniti (pause brevi comprese)
 * fino a [maxSecondi], e Parakeet li trascrive con un po' di margine prima e dopo.
 * Così il modello ha il contesto della frase intera e non taglia l'inizio delle parole.
 * Un pezzo si chiude quando chi parla fa una pausa di almeno 1,5 s (= nuovo paragrafo).
 * Il modello resta caricato finché non si chiama close() (circa 1 GB di RAM).
 */
class Trascrittore(c: Context, private val maxSecondi: Int = 25, thread: Int = 2) : AutoCloseable {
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

    private companion object {
        const val SR = 16000
        const val MARGINE = SR / 4 // 0,25 s prima e dopo il parlato
        const val PAUSA = SR * 3 / 2 // 1,5 s di silenzio chiudono il pezzo
        const val TIENI = SR * 23 // audio sempre tenuto da parte (il VAD segnala un parlato fino a 20 s dopo)
    }

    // Audio a 16 kHz tenuto da parte per ritagliare i pezzi: buf[0] è il campione assoluto bufInizio
    private var buf = FloatArray(SR * 60)
    private var bufInizio = 0L
    private var bufLen = 0
    private var dati = 0L
    // Pezzo in costruzione [pInizio, pFine) in campioni assoluti; -1 = nessuno
    private var pInizio = -1L
    private var pFine = -1L

    /** Da chiamare all'inizio di ogni audio: i tempi ripartono da zero */
    fun nuovoAudio() {
        vad?.release()
        vad = Vad(
            config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = "$dir/silero_vad.onnx",
                    threshold = 0.5f,
                    minSilenceDuration = 0.4f,
                    minSpeechDuration = 0.15f,
                    windowSize = finestra,
                    maxSpeechDuration = 20f,
                ),
                sampleRate = SR,
                numThreads = 1,
                provider = "cpu",
            )
        )
        resto = FloatArray(0)
        bufInizio = 0L
        bufLen = 0
        dati = 0L
        pInizio = -1L
        pFine = -1L
    }

    /** Audio a 16 kHz; per ogni pezzo trascritto chiama [emetti] */
    fun accetta(x: FloatArray, emetti: (Segmento) -> Unit) {
        val v = vad ?: error("nuovoAudio() non chiamato")
        aggiungi(x)
        val tutto = if (resto.isEmpty()) x else resto + x
        var i = 0
        while (i + finestra <= tutto.size) {
            v.acceptWaveform(tutto.copyOfRange(i, i + finestra))
            i += finestra
            svuota(v, emetti)
        }
        resto = tutto.copyOfRange(i, tutto.size)
        // Pausa lunga dopo l'ultimo parlato: il pezzo è finito, lo trascrivo subito
        if (pInizio >= 0 && dati - pFine > PAUSA + SR / 2) chiudi(emetti)
        accorcia()
    }

    fun fine(emetti: (Segmento) -> Unit) {
        val v = vad ?: return
        if (resto.isNotEmpty()) {
            v.acceptWaveform(resto + FloatArray(finestra - resto.size))
            resto = FloatArray(0)
        }
        v.flush()
        svuota(v, emetti)
        chiudi(emetti)
    }

    private fun aggiungi(x: FloatArray) {
        if (bufLen + x.size > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, bufLen + x.size))
        x.copyInto(buf, bufLen)
        bufLen += x.size
        dati += x.size
    }

    /** Butta l'audio che non può più servire */
    private fun accorcia() {
        var da = dati - TIENI
        if (pInizio >= 0) da = minOf(da, pInizio - MARGINE)
        val togli = (da - bufInizio).toInt()
        if (togli > SR * 10) {
            System.arraycopy(buf, togli, buf, 0, bufLen - togli)
            bufLen -= togli
            bufInizio += togli
        }
    }

    private fun svuota(v: Vad, emetti: (Segmento) -> Unit) {
        while (!v.empty()) {
            val s = v.front()
            v.pop()
            val a = s.start
            val b = s.start + s.samples.size
            when {
                pInizio < 0 -> {
                    pInizio = a
                    pFine = b
                }
                a - pFine >= PAUSA || b - pInizio > maxSecondi * SR -> {
                    chiudi(emetti)
                    pInizio = a
                    pFine = b
                }
                else -> pFine = maxOf(pFine, b)
            }
        }
    }

    private fun chiudi(emetti: (Segmento) -> Unit) {
        if (pInizio < 0) return
        val da = maxOf(pInizio - MARGINE, bufInizio)
        val a = minOf(pFine + MARGINE, bufInizio + bufLen)
        val inizioMs = pInizio * 1000 / SR
        val fineMs = pFine * 1000 / SR
        pInizio = -1L
        pFine = -1L
        if (a - da < SR / 10) return
        val pezzo = buf.copyOfRange((da - bufInizio).toInt(), (a - bufInizio).toInt())
        val st = rec.createStream()
        try {
            st.acceptWaveform(pezzo, SR)
            rec.decode(st)
            val t = rec.getResult(st).text.trim()
            if (t.isNotEmpty()) emetti(Segmento(inizioMs, fineMs, t))
        } finally {
            st.release()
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
    fun leggi(c: Context, u: Uri, daMs: Long = 0L, blocco: (FloatArray, Int, Float) -> Unit) {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(c, u, null)
            val tr = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("nel file non c'è audio")
            ex.selectTrack(tr)
            if (daMs > 0) ex.seekTo(daMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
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

/** Nome, data e ora di un testo: stanno dentro il suo file, così il testo resta leggibile anche senza l'audio */
data class InfoTesto(
    val id: String,
    val nome: String,
    val data: Long,
    val durataMs: Long,
    val ancore: String,
    val anteprima: String,
)

/** Trascrizioni salvate (filesDir/trascrizioni/<id>.json, id = quello della registrazione) e coda di quelle da fare. */
object Trascrizioni {
    data class Lavoro(val id: String, val nome: String, val progresso: Float)

    /** Tutti i testi, anche quelli il cui audio è stato eliminato */
    val testi = MutableStateFlow<Map<String, InfoTesto>>(emptyMap())
    val coda = MutableStateFlow<List<String>>(emptyList())
    val lavoro = MutableStateFlow<Lavoro?>(null)

    /** Registrazioni la cui trascrizione non è riuscita (id -> motivo), finché non si riprova */
    val errori = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Testo che compare mentre registri con "dal vivo" acceso */
    val dalVivo = MutableStateFlow<List<Segmento>>(emptyList())

    /** Da trascrivere subito anche col telefono staccato dal caricatore («Trascrivi adesso») */
    val subito = MutableStateFlow<Set<String>>(emptySet())

    private fun dir(c: Context) = File(c.filesDir, "trascrizioni").apply { mkdirs() }
    fun file(c: Context, id: String) = File(dir(c), "$id.json")

    /** Copia WAV della registrazione, tenuta solo finché non è trascritta (qualità piena, niente decodifica) */
    fun audio(c: Context, id: String) = File(dir(c), "$id.wav")

    /** Lavoro a metà (testo già fatto + punto dell'audio da cui riprendere), per quando Android chiude l'app */
    fun parziale(c: Context, id: String) = File(dir(c), "$id.parziale.json")

    fun salvaParziale(c: Context, id: String, durataMs: Long, segmenti: List<Segmento>, ripartiMs: Long) {
        runCatching {
            val o = JSONObject().put("durataMs", durataMs).put("ripartiMs", ripartiMs).put("segmenti", segmentiJson(segmenti))
            val f = parziale(c, id)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(f)
        }
    }

    /** Il lavoro a metà, se è della stessa registrazione (stessa durata): (testo fatto, millisecondi da cui riprendere) */
    fun leggiParziale(c: Context, id: String, durataMs: Long): Pair<List<Segmento>, Long>? {
        val f = parziale(c, id)
        if (!f.exists()) return null
        return runCatching {
            val o = JSONObject(f.readText())
            if (o.optLong("durataMs") != durataMs) return null
            Pair(segmentiDaJson(o.optJSONArray("segmenti")), o.optLong("ripartiMs"))
        }.getOrNull()
    }

    private fun sp(c: Context) = c.getSharedPreferences("trascrizioni", Context.MODE_PRIVATE)

    fun info(id: String): InfoTesto? = testi.value[id]

    @Synchronized
    fun carica(c: Context) {
        val m = HashMap<String, InfoTesto>()
        dir(c).listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            val id = f.name.removeSuffix(".json")
            runCatching {
                val o = JSONObject(f.readText())
                val r = Libreria.elenco.value.firstOrNull { it.id == id }
                if (!o.has("nome") && r != null) {
                    // File delle versioni vecchie: ci scrivo nome e data, così restano anche senza l'audio
                    val seg = segmentiDa(o)
                    scriviFile(f, infoDa(r, seg), seg, o.optLong("msLavoro"))
                    m[id] = infoDa(r, seg)
                } else {
                    m[id] = InfoTesto(
                        id = id,
                        nome = o.optString("nome", "Testo"),
                        data = o.optLong("data", f.lastModified()),
                        durataMs = o.optLong("durataMs"),
                        ancore = o.optString("ancore"),
                        anteprima = o.optString("anteprima"),
                    )
                }
            }
        }
        testi.value = m
        coda.value = sp(c).getString("coda", "")!!.split(',').filter { it.isNotBlank() }
    }

    @Synchronized
    private fun impostaCoda(c: Context, l: List<String>) {
        coda.value = l
        sp(c).edit().putString("coda", l.joinToString(",")).apply()
    }

    /** [adesso] = parte anche se «Trascrivi solo quando è in carica» è acceso e il telefono non è in carica */
    fun accoda(c: Context, id: String, adesso: Boolean = false) {
        synchronized(this) {
            errori.value = errori.value - id
            if (adesso) subito.value = subito.value + id
            if (id !in coda.value) impostaCoda(c, coda.value + id)
        }
        Lavoratore.avvia(c)
    }

    /** «Trascrivi adesso»: quelle che aspettavano la carica partono subito */
    fun trascriviAdesso(c: Context, ids: Collection<String> = coda.value) {
        synchronized(this) { subito.value = subito.value + ids }
        Lavoratore.avvia(c)
    }

    fun segnaErrore(c: Context, id: String, motivo: String) {
        parziale(c, id).delete()
        synchronized(this) {
            impostaCoda(c, coda.value - id)
            subito.value = subito.value - id
            errori.value = errori.value + (id to motivo)
        }
        Diario.scrivi(c, "trascrizione non riuscita ($id): $motivo")
    }

    fun togliDallaCoda(c: Context, id: String) = synchronized(this) {
        parziale(c, id).delete()
        impostaCoda(c, coda.value - id)
        subito.value = subito.value - id
    }

    private fun anteprimaDi(seg: List<Segmento>): String {
        val t = seg.joinToString(" ") { it.testo }
        return if (t.length <= 160) t else t.take(160).substringBeforeLast(' ') + "…"
    }

    private fun infoDa(r: Registrazione, seg: List<Segmento>) =
        InfoTesto(r.id, r.nome, r.data, r.durataMs, r.ancore, anteprimaDi(seg))

    private fun segmentiDa(o: JSONObject): List<Segmento> {
        val a = o.optJSONArray("segmenti") ?: return emptyList()
        return (0 until a.length()).map { i ->
            val s = a.getJSONArray(i)
            Segmento(s.getLong(0), s.getLong(1), s.getString(2))
        }
    }

    fun segmentiJson(segmenti: List<Segmento>): JSONArray {
        val a = JSONArray()
        segmenti.forEach { s -> a.put(JSONArray().put(s.inizioMs).put(s.fineMs).put(s.testo)) }
        return a
    }

    fun segmentiDaJson(a: JSONArray?): List<Segmento> =
        if (a == null) emptyList() else (0 until a.length()).map { i ->
            val s = a.getJSONArray(i)
            Segmento(s.getLong(0), s.getLong(1), s.getString(2))
        }

    /** [info] null = testo dal vivo ancora senza registrazione */
    fun scriviFile(f: File, info: InfoTesto?, segmenti: List<Segmento>, msLavoro: Long) {
        val o = JSONObject().put("modello", Modello.NOME).put("msLavoro", msLavoro)
        if (info != null) {
            o.put("nome", info.nome).put("data", info.data).put("durataMs", info.durataMs)
                .put("ancore", info.ancore).put("anteprima", info.anteprima)
        }
        o.put("segmenti", segmentiJson(segmenti))
        val tmp = File(f.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(f)
    }

    fun salva(c: Context, r: Registrazione, segmenti: List<Segmento>, msLavoro: Long) {
        val i = infoDa(r, segmenti)
        scriviFile(file(c, r.id), i, segmenti, msLavoro)
        synchronized(this) { testi.value = testi.value + (r.id to i) }
    }

    /** La trascrizione fatta dal vivo diventa quella della registrazione appena salvata */
    fun adotta(c: Context, f: File, r: Registrazione): Boolean {
        if (!f.exists()) return false
        return runCatching {
            val o = JSONObject(f.readText())
            salva(c, r, segmentiDa(o), o.optLong("msLavoro"))
            f.delete()
        }.isSuccess
    }

    fun leggi(c: Context, id: String): List<Segmento> =
        runCatching { segmentiDa(JSONObject(file(c, id).readText())) }.getOrDefault(emptyList())

    /** Il testo prende il nome nuovo (stesso nome dell'audio, o nome suo se l'audio non c'è più) */
    fun rinomina(c: Context, id: String, nome: String) {
        val i = info(id) ?: return
        if (i.nome == nome) return
        runCatching {
            val f = file(c, id)
            val o = JSONObject(f.readText())
            o.put("nome", nome)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(f)
            synchronized(this) { testi.value = testi.value + (id to i.copy(nome = nome)) }
        }
    }

    /** Eliminato solo l'audio: il testo resta, ma non c'è più niente da trascrivere */
    fun audioEliminato(c: Context, id: String) {
        audio(c, id).delete()
        togliDallaCoda(c, id)
        synchronized(this) { errori.value = errori.value - id }
    }

    fun elimina(c: Context, id: String) {
        file(c, id).delete()
        audioEliminato(c, id)
        synchronized(this) { testi.value = testi.value - id }
    }
}

/**
 * Piccolo registro in Android/data/<app>/files/registro.txt (errori e tempi, mai il testo trascritto):
 * su questo telefono i messaggi dell'app non compaiono nel logcat, così si leggono con adb.
 */
object Diario {
    fun scrivi(c: Context, msg: String) {
        Log.i(TAG, msg)
        runCatching {
            val f = File(c.getExternalFilesDir(null) ?: return, "registro.txt")
            if (f.length() > 200_000) f.delete()
            val ora = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ITALY).format(java.util.Date())
            f.appendText("$ora  $msg\n")
        }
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

/** Testo per Copia / Condividi / .txt, nel formato scelto (predefinito o quello di questo testo) */
fun testoSemplice(i: InfoTesto, seg: List<Segmento>, f: FormatoTesto = FormatoPredefinito.corrente): String = buildString {
    appendLine(i.nome)
    appendLine("${dataBreve(i.data)} · durata ${tempo(i.durataMs)}")
    aggiungiParagrafi(this, i.data, i.ancore, seg, f)
}

/** L'etichetta davanti a un paragrafo nel formato [f], o null se quel formato non ne ha */
fun etichetta(f: FormatoTesto, data: Long, ancore: String, inizioMs: Long): String? {
    val ora = oraVera(data, ancore, inizioMs)
    return when (f) {
        FormatoTesto.CONTINUO, FormatoTesto.PARAGRAFI -> null
        FormatoTesto.DATA_ORA -> "${dataBreve(ora)}"
        FormatoTesto.ORA -> orario(ora)
        FormatoTesto.MINUTO -> tempo(inizioMs)
        FormatoTesto.ORA_MINUTO -> "${orario(ora)} · ${tempo(inizioMs)}"
    }
}

fun aggiungiParagrafi(sb: StringBuilder, data: Long, ancore: String, seg: List<Segmento>, f: FormatoTesto = FormatoPredefinito.corrente) {
    if (f == FormatoTesto.CONTINUO) {
        // Tutto in un colpo solo: nessuna suddivisione
        sb.appendLine()
        sb.appendLine(paragrafi(seg).joinToString(" ") { it.testo })
        return
    }
    for (p in paragrafi(seg)) {
        sb.appendLine()
        val e = etichetta(f, data, ancore, p.inizioMs)
        sb.appendLine(if (e != null) "[$e] ${p.testo}" else p.testo)
    }
}

/**
 * Trascrizione mentre si registra: il servizio di registrazione passa l'audio qui,
 * un thread a parte lo trascrive. Alla fine il testo è già pronto (stesso modello: niente seconda passata).
 */
object DalVivo {
    /** «Nuova parte»: il testo fin qui va in [file]; [fatto] scatta quando è scritto */
    private class Taglio(val file: File, val fatto: CountDownLatch)

    private val coda = LinkedBlockingQueue<Any>()
    private val FINE = Any()

    @Volatile private var thread: Thread? = null
    @Volatile private var annullato = false
    @Volatile private var accetta = false
    @Volatile private var salvaFinale = true

    val inUso: Boolean get() = thread != null

    fun avvia(c: Context) {
        coda.clear()
        annullato = false
        salvaFinale = true
        accetta = true
        Trascrizioni.dalVivo.value = emptyList()
        val app = c.applicationContext
        thread = Thread({ lavora(app) }, "dal-vivo").also { it.start() }
    }

    fun metti(pcm: ShortArray, n: Int) {
        if (accetta) coda.offer(FloatArray(n) { pcm[it] / 32768f })
    }

    /** [salva] = false: non scrive il testo finale (registrazione a parti: è già stato tagliato) */
    fun termina(salva: Boolean = true) {
        if (accetta) {
            salvaFinale = salva
            accetta = false
            coda.offer(FINE)
        }
    }

    /** Registrazione a parti: chiude il testo della parte finita in [file]. null se il dal vivo non è acceso. */
    fun taglia(file: File): CountDownLatch? {
        if (!accetta) return null
        val t = Taglio(file, CountDownLatch(1))
        coda.offer(t)
        return t.fatto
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
        var t0 = SystemClock.elapsedRealtime()
        var t: Trascrittore? = null
        try {
            t = Trascrittore(c, maxSecondi = 15) // pezzi più corti: il testo compare prima
            t.nuovoAudio()
            var r = A16k(Wav.SAMPLE_RATE)
            val emetti: (Segmento) -> Unit = { s ->
                segmenti += s
                Trascrizioni.dalVivo.value = segmenti.toList()
            }
            while (true) {
                val x = coda.take()
                if (x === FINE) break
                if (x is Taglio) {
                    // Fine di una parte: il suo testo va nel suo file, poi si riparte da zero (stesso modello)
                    try {
                        if (!annullato) {
                            t.fine(emetti)
                            Trascrizioni.scriviFile(x.file, null, segmenti, SystemClock.elapsedRealtime() - t0)
                        }
                    } finally {
                        x.fatto.countDown()
                    }
                    segmenti.clear()
                    Trascrizioni.dalVivo.value = emptyList()
                    t.nuovoAudio()
                    r = A16k(Wav.SAMPLE_RATE)
                    t0 = SystemClock.elapsedRealtime()
                    continue
                }
                if (!annullato && x is FloatArray) t.accetta(r.processa(x), emetti)
            }
            if (!annullato && salvaFinale) {
                t.fine(emetti)
                Trascrizioni.scriviFile(InCorso.trascrizione(c), null, segmenti, SystemClock.elapsedRealtime() - t0)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "dal vivo", e)
            Diario.scrivi(c, "dal vivo non riuscito: ${e.javaClass.simpleName}: ${e.message}")
            accetta = false
            Registratore.messaggio.value = "Trascrizione dal vivo non riuscita: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            // Nessuno deve restare ad aspettare un taglio che non arriverà più
            while (true) {
                val x = coda.poll() ?: break
                (x as? Taglio)?.fatto?.countDown()
            }
            runCatching { t?.close() }
            thread = null
        }
    }
}
