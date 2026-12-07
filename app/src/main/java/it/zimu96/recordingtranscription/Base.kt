package it.zimu96.recordingtranscription

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Codificatore MP3 (LAME, libreria nativa rtlame). */
object Lame {
    init {
        System.loadLibrary("rtlame")
    }

    /** Restituisce 0 se LAME non accetta i parametri */
    @JvmStatic external fun apri(sampleRate: Int, channels: Int, kbps: Int, quality: Int): Long
    @JvmStatic external fun codifica(h: Long, pcm: ShortArray, samples: Int, out: ByteArray): Int
    @JvmStatic external fun svuota(h: Long, out: ByteArray): Int
    @JvmStatic external fun chiudi(h: Long)
}

enum class Formato(val ext: String, val mime: String) {
    MP3("mp3", "audio/mpeg"),
    M4A("m4a", "audio/mp4"),
    OGG("ogg", "audio/ogg"),
    WAV("wav", "audio/wav");

    companion object {
        fun daExt(ext: String) = entries.firstOrNull { it.ext.equals(ext, ignoreCase = true) }
    }
}

/** Formato + compressione pronti all'uso (anche per i limiti di peso di WhatsApp, email…) */
data class Preset(
    val id: String,
    val nome: String,
    val descrizione: String,
    val formato: Formato,
    val kbps: Int,
) {
    /** Peso stimato in byte per una registrazione lunga [ms] millisecondi */
    fun pesoStimato(ms: Long): Long =
        if (formato == Formato.WAV) Wav.HEADER + ms * Wav.SAMPLE_RATE * 2 / 1000
        else ms * kbps / 8
}

val PRESET = listOf(
    Preset("mp3", "MP3 normale", "Si apre ovunque · 96 kbps", Formato.MP3, 96),
    Preset("whatsapp", "WhatsApp e Telegram", "Leggero, voce chiara · OGG Opus 32 kbps", Formato.OGG, 32),
    Preset("email", "Email", "MP3 leggero: un'ora sta sotto i 25 MB · 48 kbps", Formato.MP3, 48),
    Preset("m4a", "Buona qualità", "M4A (AAC) · 96 kbps", Formato.M4A, 96),
    Preset("mini", "Piccolissimo", "Tante ore in pochi MB · OGG Opus 16 kbps", Formato.OGG, 16),
    Preset("wav", "WAV originale", "Nessuna compressione, file grande", Formato.WAV, 768),
)

fun preset(id: String?): Preset = PRESET.firstOrNull { it.id == id } ?: PRESET[0]

/** File WAV (PCM 16 bit mono 48 kHz): è il formato in cui l'app registra, poi converte al salvataggio. */
object Wav {
    const val SAMPLE_RATE = 48000
    const val HEADER = 44

    fun intestazione(dataBytes: Long): ByteArray {
        val d = dataBytes.coerceIn(0L, 0xFFFFFFFFL - 36)
        val b = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray(Charsets.US_ASCII))
        b.putInt((36 + d).toInt())
        b.put("WAVE".toByteArray(Charsets.US_ASCII))
        b.put("fmt ".toByteArray(Charsets.US_ASCII))
        b.putInt(16)
        b.putShort(1) // PCM
        b.putShort(1) // mono
        b.putInt(SAMPLE_RATE)
        b.putInt(SAMPLE_RATE * 2)
        b.putShort(2)
        b.putShort(16)
        b.put("data".toByteArray(Charsets.US_ASCII))
        b.putInt(d.toInt())
        return b.array()
    }

    /** Riscrive le dimensioni nell'intestazione in base alla lunghezza vera del file (serve dopo un'interruzione). */
    fun sistema(f: File) {
        val len = f.length()
        if (len < HEADER) return
        var data = len - HEADER
        if (data % 2 == 1L) data -= 1
        runCatching { RandomAccessFile(f, "rw").use { it.seek(0); it.write(intestazione(data)) } }
    }

    fun durataMs(f: File): Long = ((f.length() - HEADER).coerceAtLeast(0) * 1000) / (SAMPLE_RATE * 2)
}

/** La registrazione in corso (o finita e non ancora salvata) sta qui, nella memoria privata dell'app. */
object InCorso {
    fun wav(c: Context) = File(c.filesDir, "in-corso.wav")
    private fun inizioFile(c: Context) = File(c.filesDir, "in-corso.inizio")

    /** Testo trascritto dal vivo durante questa registrazione */
    fun trascrizione(c: Context) = File(c.filesDir, "in-corso.trascrizione.json")

    private fun ancoreFile(c: Context) = File(c.filesDir, "in-corso.ancore")

    fun segnaInizio(c: Context) {
        ancoreFile(c).delete()
        inizioFile(c).writeText(System.currentTimeMillis().toString())
    }

    /** Ogni volta che il microfono (ri)parte: punto dell'audio -> ora vera. Così l'ora resta giusta dopo le pause. */
    fun segnaAncora(c: Context, audioMs: Long) {
        runCatching { ancoreFile(c).appendText("$audioMs:${System.currentTimeMillis()}\n") }
    }

    fun ancore(c: Context): String =
        runCatching { ancoreFile(c).readLines().filter { it.isNotBlank() }.joinToString(";") }.getOrDefault("")

    fun inizio(c: Context): Long =
        runCatching { inizioFile(c).readText().trim().toLong() }.getOrElse { wav(c).lastModified() }

    fun pulisci(c: Context) {
        wav(c).delete()
        inizioFile(c).delete()
        ancoreFile(c).delete()
        trascrizione(c).delete()
    }
}

/** Stato condiviso tra il servizio che registra e lo schermo. */
object Registratore {
    enum class Stato { FERMO, REGISTRA, PAUSA }

    /** [ms] = durata della parte in corso; [spazioMin] = minuti che ci stanno ancora (solo se pochi) */
    data class Info(
        val stato: Stato = Stato.FERMO,
        val ms: Long = 0L,
        val livello: Float = 0f,
        val parte: Int = 1,
        val spazioMin: Long? = null,
    )

    val info = MutableStateFlow(Info())

    /** Registrazione finita (o recuperata) che aspetta di essere salvata */
    val daSalvare = MutableStateFlow<File?>(null)

    /** true se l'app era stata chiusa durante la registrazione */
    val recuperata = MutableStateFlow(false)

    /** Errori del servizio da mostrare a schermo */
    val messaggio = MutableStateFlow<String?>(null)

    /** Se c'è una registrazione rimasta a metà (app chiusa da Android), la propone per il salvataggio. */
    fun controllaRecupero(c: Context) {
        if (RecorderService.attivo || daSalvare.value != null || Salvataggio.avanzamento.value.inCorso) return
        Sessione.carica(c)
        if (Sessione.recupera(c)) return
        val wav = InCorso.wav(c)
        if (!wav.exists()) return
        Wav.sistema(wav)
        if (Wav.durataMs(wav) < 300) {
            InCorso.pulisci(c)
            return
        }
        recuperata.value = true
        daSalvare.value = wav
    }
}

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("impostazioni", Context.MODE_PRIVATE)

    /** null = cartella del telefono (Recordings/Recording Transcription) */
    fun cartella(c: Context): String? = sp(c).getString("cartella", null)
    fun setCartella(c: Context, v: String?) = sp(c).edit().putString("cartella", v).apply()

    fun presetId(c: Context): String = sp(c).getString("preset", null) ?: PRESET[0].id
    fun setPresetId(c: Context, v: String) = sp(c).edit().putString("preset", v).apply()

    fun chiediAllaFine(c: Context): Boolean = sp(c).getBoolean("chiedi", true)
    fun setChiediAllaFine(c: Context, v: Boolean) = sp(c).edit().putBoolean("chiedi", v).apply()

    /** Interruttore «Trascrivi in testo» già acceso alla fine della registrazione (spento di partenza: scegli tu) */
    fun trascriviDopo(c: Context): Boolean = sp(c).getBoolean("trascriviSempre", false)
    fun setTrascriviDopo(c: Context, v: Boolean) = sp(c).edit().putBoolean("trascriviSempre", v).apply()

    /** Trascrivere mentre si registra (consuma più batteria): spento di partenza */
    fun dalVivo(c: Context): Boolean = sp(c).getBoolean("dalVivo", false)
    fun setDalVivo(c: Context, v: Boolean) = sp(c).edit().putBoolean("dalVivo", v).apply()

    /** Modalità usata l'ultima volta: [MODO_NORMALE] (un file) o [MODO_PARTI] (congressi, riunioni) */
    fun modo(c: Context): String = sp(c).getString("modo", null) ?: MODO_NORMALE
    fun setModo(c: Context, v: String) = sp(c).edit().putString("modo", v).apply()

    /** Trascrivere solo col telefono in carica (spento di partenza); «Trascrivi adesso» parte comunque */
    fun soloInCarica(c: Context): Boolean = sp(c).getBoolean("soloInCarica", false)
    fun setSoloInCarica(c: Context, v: Boolean) = sp(c).edit().putBoolean("soloInCarica", v).apply()

    /** Come si scrive il testo trascritto (predefinito: ora vera e minuto, come prima) */
    fun formatoTesto(c: Context): FormatoTesto = FormatoTesto.da(sp(c).getString("formatoTesto", null)) ?: FormatoTesto.ORA_MINUTO
    fun setFormatoTesto(c: Context, f: FormatoTesto) {
        sp(c).edit().putString("formatoTesto", f.chiave).apply()
        FormatoPredefinito.corrente = f
    }

    /** Chiedere il formato del testo ogni volta che si trascrive */
    fun chiediFormato(c: Context): Boolean = sp(c).getBoolean("chiediFormato", false)
    fun setChiediFormato(c: Context, v: Boolean) = sp(c).edit().putBoolean("chiediFormato", v).apply()

    /** Formato scelto per un testo preciso (registrazione o testo unito); null = quello predefinito */
    private fun spFormati(c: Context) = c.getSharedPreferences("formati", Context.MODE_PRIVATE)
    fun formatoDi(c: Context, id: String): FormatoTesto? = FormatoTesto.da(spFormati(c).getString(id, null))
    fun setFormatoDi(c: Context, id: String, f: FormatoTesto?) =
        spFormati(c).edit().apply { if (f == null) remove(id) else putString(id, f.chiave) }.apply()

    /** Come si raggruppano le liste: per giorno, mese, anno o per niente */
    fun raggruppa(c: Context): Raggruppa = Raggruppa.da(sp(c).getString("raggruppa", null)) ?: Raggruppa.GIORNO
    fun setRaggruppa(c: Context, r: Raggruppa) = sp(c).edit().putString("raggruppa", r.chiave).apply()

    /** Nelle liste: registrazioni normali e registrazioni a parti (congressi, riunioni) in sezioni separate */
    fun separaParti(c: Context): Boolean = sp(c).getBoolean("separaParti", true)
    fun setSeparaParti(c: Context, v: Boolean) = sp(c).edit().putBoolean("separaParti", v).apply()
}

/** Come si scrive il testo trascritto: con o senza suddivisioni, e con quali orari */
enum class FormatoTesto(val chiave: String, val titolo: String, val descrizione: String) {
    CONTINUO("continuo", "Tutto di seguito", "Un solo testo, senza suddivisioni né orari."),
    PARAGRAFI("paragrafi", "Paragrafi, senza orari", "Diviso dove ci sono pause, senza data né ora."),
    DATA_ORA("data_ora", "Data e ora vera", "Giorno e ora in cui è stato detto ogni paragrafo."),
    ORA("ora", "Solo l'ora vera", "L'ora del giorno in cui è stato detto ogni paragrafo."),
    MINUTO("minuto", "Solo il minuto nella registrazione", "Il punto dell'audio (minuti e secondi)."),
    ORA_MINUTO("ora_minuto", "Ora vera e minuto", "Tutte e due, come finora.");

    companion object {
        fun da(k: String?): FormatoTesto? = entries.firstOrNull { it.chiave == k }
    }
}

/** Raggruppamento delle liste per data */
enum class Raggruppa(val chiave: String, val titolo: String) {
    NESSUNO("nessuno", "Nessuno"),
    GIORNO("giorno", "Per giorno (con mese e anno)"),
    MESE("mese", "Per mese"),
    ANNO("anno", "Per anno");

    companion object {
        fun da(k: String?): Raggruppa? = entries.firstOrNull { it.chiave == k }
    }
}

/** Formato predefinito corrente, letto all'avvio e aggiornato dalle Impostazioni */
object FormatoPredefinito {
    @Volatile var corrente: FormatoTesto = FormatoTesto.ORA_MINUTO
}

const val MODO_NORMALE = "normale"
const val MODO_PARTI = "parti"

/**
 * Spazio sul telefono. Mentre registri l'audio va in un WAV (96 kB al secondo) che al salvataggio
 * diventa il file nel formato scelto: serve spazio per tutti e due.
 */
object Spazio {
    private const val MARGINE = 40L * 1024 * 1024

    fun libero(c: Context): Long = runCatching { c.filesDir.usableSpace }.getOrDefault(Long.MAX_VALUE)

    /** Spazio che resta dopo aver salvato i [msGiaRegistrati] della registrazione in corso */
    private fun resto(c: Context, msGiaRegistrati: Long): Long =
        libero(c) - preset(Prefs.presetId(c)).pesoStimato(msGiaRegistrati) - MARGINE

    /** Minuti di registrazione che ci stanno ancora */
    fun minuti(c: Context, msGiaRegistrati: Long = 0): Long {
        val alSecondo = Wav.SAMPLE_RATE * 2L + preset(Prefs.presetId(c)).pesoStimato(1000)
        return (resto(c, msGiaRegistrati) / alSecondo / 60).coerceAtLeast(0)
    }

    /** true = bisogna fermarsi, altrimenti non ci sarebbe più posto per salvare */
    fun finito(c: Context, msGiaRegistrati: Long): Boolean = resto(c, msGiaRegistrati) <= 0
}

/** Telefono attaccato al caricatore (per «Trascrivi solo quando è in carica») */
object Carica {
    val inCarica = MutableStateFlow(false)
    private var ascolta = false

    fun controlla(c: Context): Boolean {
        val i = runCatching {
            ContextCompat.registerReceiver(
                c.applicationContext, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }.getOrNull()
        val v = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        inCarica.value = v
        return v
    }

    /** Finché l'app è viva: attaccando il caricatore partono le trascrizioni che aspettavano */
    @Synchronized
    fun ascolta(c: Context) {
        if (ascolta) return
        ascolta = true
        val app = c.applicationContext
        controlla(app)
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, i: Intent) {
                inCarica.value = i.action == Intent.ACTION_POWER_CONNECTED
                if (inCarica.value) Lavoratore.avvia(app)
            }
        }, f, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
}

fun tempo(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val ss = s % 60
    return if (h > 0) String.format(Locale.ITALY, "%d:%02d:%02d", h, m, ss)
    else String.format(Locale.ITALY, "%02d:%02d", m, ss)
}

/** Nome proposto: data e ora di inizio (senza ":" che alcune cartelle non accettano) */
fun nomePredefinito(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.ITALY).format(Date(ms))

fun dataBreve(ms: Long): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.ITALY).format(Date(ms))

fun orario(ms: Long): String = SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(Date(ms))

/**
 * Ora vera in cui è stato detto il punto [audioMs] di una registrazione iniziata a [data].
 * [ancore] = "audioMs:oraMs;..." segnate a ogni ripresa dopo una pausa (vuoto per le registrazioni vecchie).
 */
fun oraVera(data: Long, ancore: String, audioMs: Long): Long {
    var a = 0L
    var o = data
    for (p in ancore.split(';')) {
        val am = p.substringBefore(':').toLongOrNull() ?: continue
        val om = p.substringAfter(':').toLongOrNull() ?: continue
        if (am > audioMs) break
        a = am
        o = om
    }
    return o + (audioMs - a)
}

fun haPermesso(c: Context, p: String) =
    ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

fun batteriaLibera(c: Context): Boolean =
    c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) == true

@SuppressLint("BatteryLife")
fun chiediBatteriaLibera(c: Context) {
    val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}"))
    runCatching { c.startActivity(i) }.onFailure {
        runCatching { c.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}

fun apriImpostazioniApp(c: Context) {
    runCatching {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")))
    }
}

/** Tiene il permesso sulla cartella scelta anche dopo il riavvio del telefono */
fun tieniPermesso(c: Context, u: Uri) {
    runCatching {
        c.contentResolver.takePersistableUriPermission(
            u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    }
}
