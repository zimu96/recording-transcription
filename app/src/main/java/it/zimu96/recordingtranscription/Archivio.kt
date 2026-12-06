package it.zimu96.recordingtranscription

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.util.UUID

data class Registrazione(
    val id: String,
    val nome: String,
    val uri: String,
    val formato: String,
    val durataMs: Long,
    val byte: Long,
    val data: Long,
    val cartella: String,
    /** "audioMs:oraMs;..." per l'ora vera di ogni punto (vedi oraVera) */
    val ancore: String = "",
)

/** Operazioni sui file salvati: cartella del telefono (MediaStore) o cartella scelta dall'utente. */
object Archivio {
    private const val ESTERNA = "com.android.externalstorage.documents"

    private fun dirRelativa() =
        (if (Build.VERSION.SDK_INT >= 31) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC) +
            "/Recording Transcription"

    private fun inMediaStore(u: Uri) = u.authority == MediaStore.AUTHORITY

    fun nomeCartella(c: Context, cartella: String?): String {
        if (cartella == null) return "Telefono › " + dirRelativa().replace("/", " › ")
        val u = Uri.parse(cartella)
        return runCatching {
            if (u.authority == ESTERNA) {
                val id = DocumentsContract.getTreeDocumentId(u)
                val vol = id.substringBefore(':')
                val percorso = id.substringAfter(':', "")
                (listOf(if (vol == "primary") "Telefono" else "Scheda SD") +
                    percorso.split('/').filter { it.isNotBlank() }).joinToString(" › ")
            } else {
                DocumentFile.fromTreeUri(c, u)?.name ?: "Cartella scelta"
            }
        }.getOrDefault("Cartella scelta")
    }

    fun crea(c: Context, cartella: String?, nomeFile: String): Uri {
        if (cartella == null) {
            // Il tipo lo ricava Android dall'estensione del nome
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, nomeFile)
                put(MediaStore.MediaColumns.RELATIVE_PATH, dirRelativa())
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            return c.contentResolver.insert(
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v
            ) ?: error("non riesco a creare il file")
        }
        val dir = DocumentFile.fromTreeUri(c, Uri.parse(cartella)) ?: error("cartella non trovata")
        if (!dir.canWrite()) error("non posso scrivere nella cartella scelta: sceglila di nuovo")
        // octet-stream: il nome resta esattamente quello dato (estensione compresa)
        return dir.createFile("application/octet-stream", nomeFile)?.uri
            ?: error("non riesco a creare il file nella cartella")
    }

    fun completa(c: Context, u: Uri) {
        if (inMediaStore(u)) {
            c.contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }
    }

    /** Nome del file, o null se non esiste più. Lancia SecurityException se manca il permesso. */
    fun nomeVero(c: Context, u: Uri): String? = try {
        c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (e: SecurityException) {
        throw e
    } catch (e: Exception) {
        null
    }

    fun peso(c: Context, u: Uri): Long = runCatching {
        c.contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)

    fun rinomina(c: Context, r: Registrazione, nuovo: String): Registrazione {
        val nomeFile = Salvataggio.pulisciNome(nuovo) + "." + r.formato
        val u = Uri.parse(r.uri)
        val nu = if (inMediaStore(u)) {
            val n = c.contentResolver.update(
                u, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, nomeFile) }, null, null
            )
            if (n <= 0) error("rinomina non riuscita")
            u
        } else {
            DocumentsContract.renameDocument(c.contentResolver, u, nomeFile) ?: u
        }
        val vero = nomeVero(c, nu) ?: nomeFile
        return r.copy(uri = nu.toString(), nome = vero.substringBeforeLast('.'))
    }

    fun eliminaUri(c: Context, u: Uri): Boolean =
        if (inMediaStore(u)) c.contentResolver.delete(u, null, null) > 0
        else DocumentsContract.deleteDocument(c.contentResolver, u)

    fun condividi(c: Context, r: Registrazione) {
        val u = Uri.parse(r.uri)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = Formato.daExt(r.formato)?.mime ?: "audio/*"
            putExtra(Intent.EXTRA_STREAM, u)
            clipData = ClipData.newRawUri(r.nome, u)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { c.startActivity(Intent.createChooser(i, "Condividi «${r.nome}»")) }
    }
}

/** Elenco delle registrazioni salvate (registrazioni.json nella memoria dell'app). */
object Libreria {
    val elenco = MutableStateFlow<List<Registrazione>>(emptyList())
    private var caricata = false

    private fun file(c: Context) = File(c.filesDir, "registrazioni.json")

    @Synchronized
    fun carica(c: Context) {
        if (caricata) return
        caricata = true
        elenco.value = runCatching {
            val a = JSONArray(file(c).readText())
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Registrazione(
                    id = o.getString("id"),
                    nome = o.getString("nome"),
                    uri = o.getString("uri"),
                    formato = o.getString("formato"),
                    durataMs = o.optLong("durataMs"),
                    byte = o.optLong("byte"),
                    data = o.optLong("data"),
                    cartella = o.optString("cartella"),
                    ancore = o.optString("ancore"),
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun imposta(c: Context, l: List<Registrazione>) {
        elenco.value = l
        val a = JSONArray()
        l.forEach { r ->
            a.put(
                JSONObject()
                    .put("id", r.id).put("nome", r.nome).put("uri", r.uri).put("formato", r.formato)
                    .put("durataMs", r.durataMs).put("byte", r.byte).put("data", r.data)
                    .put("cartella", r.cartella).put("ancore", r.ancore)
            )
        }
        val f = file(c)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(f)
    }

    @Synchronized
    fun aggiungi(c: Context, r: Registrazione) = imposta(c, listOf(r) + elenco.value)

    /** Rinomina il file audio; il suo testo prende lo stesso nome. Restituisce il nome nuovo, o null. */
    fun rinomina(c: Context, r: Registrazione, nuovo: String): String? = runCatching {
        val n = Archivio.rinomina(c, r, nuovo)
        synchronized(this) { imposta(c, elenco.value.map { if (it.id == r.id) n else it }) }
        Trascrizioni.rinomina(c, r.id, n.nome)
        Unioni.rinominaParte(c, r.id, n.nome)
        n.nome
    }.getOrNull()

    /** Elimina il file audio; il testo trascritto resta, a meno di [ancheTesto] */
    fun elimina(c: Context, r: Registrazione, ancheTesto: Boolean): Boolean {
        val u = Uri.parse(r.uri)
        val ok = runCatching { Archivio.eliminaUri(c, u) }.getOrDefault(false)
        val sparito = ok || runCatching { Archivio.nomeVero(c, u) == null }.getOrDefault(false)
        if (sparito) {
            synchronized(this) { imposta(c, elenco.value.filterNot { it.id == r.id }) }
            if (ancheTesto) Trascrizioni.elimina(c, r.id) else Trascrizioni.audioEliminato(c, r.id)
        }
        return sparito
    }

    /** Toglie dall'elenco i file cancellati fuori dall'app e aggiorna i nomi cambiati altrove */
    fun verifica(c: Context) {
        val prima = elenco.value
        val aggiornati = HashMap<String, Registrazione?>()
        for (r in prima) {
            val n = try {
                Archivio.nomeVero(c, Uri.parse(r.uri))
            } catch (e: SecurityException) {
                continue // permesso perso: lo lascio com'è
            }
            when {
                n == null -> aggiornati[r.id] = null
                n.substringBeforeLast('.') != r.nome -> aggiornati[r.id] = r.copy(nome = n.substringBeforeLast('.'))
            }
        }
        if (aggiornati.isEmpty()) return
        synchronized(this) {
            imposta(c, elenco.value.mapNotNull { if (it.id in aggiornati) aggiornati[it.id] else it })
        }
        // Audio cancellato fuori dall'app: il testo resta (come «elimina solo l'audio»)
        aggiornati.filterValues { it == null }.keys.forEach { Trascrizioni.audioEliminato(c, it) }
        aggiornati.forEach { (id, n) ->
            if (n != null) {
                Trascrizioni.rinomina(c, id, n.nome)
                Unioni.rinominaParte(c, id, n.nome)
            }
        }
    }
}

/** Salvataggio (conversione + scrittura) in sottofondo, con avanzamento per lo schermo. */
object Salvataggio {
    data class Avanzamento(val inCorso: Boolean = false, val progresso: Float = 0f, val messaggio: String? = null)

    val avanzamento = MutableStateFlow(Avanzamento())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun messaggioLetto() {
        avanzamento.value = avanzamento.value.copy(messaggio = null)
    }

    fun pulisciNome(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "-").trim().trimStart('.').ifEmpty { "Registrazione" }

    fun salva(c: Context, wav: File, nome: String, p: Preset, cartella: String?, trascrivi: Boolean) {
        if (avanzamento.value.inCorso) return
        val app = c.applicationContext
        avanzamento.value = Avanzamento(inCorso = true)
        scope.launch {
            var uri: Uri? = null
            try {
                val durata = Wav.durataMs(wav)
                val inizio = InCorso.inizio(app)
                val nomeFile = "${pulisciNome(nome)}.${p.formato.ext}"
                val u = Archivio.crea(app, cartella, nomeFile)
                uri = u
                val out = app.contentResolver.openOutputStream(u, "w") ?: error("non riesco a scrivere il file")
                BufferedOutputStream(out, 1 shl 16).use { b ->
                    var ultimo = -1
                    Converti.esegui(app, wav, p, b) { f ->
                        val pc = (f * 100).toInt()
                        if (pc != ultimo) {
                            ultimo = pc
                            avanzamento.value = Avanzamento(true, f)
                        }
                    }
                }
                Archivio.completa(app, u)
                val nomeVero = runCatching { Archivio.nomeVero(app, u) }.getOrNull() ?: nomeFile
                val nuova = Registrazione(
                    id = UUID.randomUUID().toString(),
                    nome = nomeVero.substringBeforeLast('.'),
                    uri = u.toString(),
                    formato = p.formato.ext,
                    durataMs = durata,
                    byte = Archivio.peso(app, u),
                    data = inizio,
                    cartella = Archivio.nomeCartella(app, cartella),
                    ancore = InCorso.ancore(app),
                )
                Libreria.aggiungi(app, nuova)
                // Trascrizione: quella fatta dal vivo se c'è, altrimenti in coda (dal WAV, qualità piena)
                DalVivo.attendi()
                if (!Trascrizioni.adotta(app, InCorso.trascrizione(app), nuova) &&
                    trascrivi && Modello.pronto(app) &&
                    wav.renameTo(Trascrizioni.audio(app, nuova.id))
                ) {
                    Trascrizioni.accoda(app, nuova.id)
                }
                InCorso.pulisci(app)
                Registratore.recuperata.value = false
                Registratore.daSalvare.value = null
                avanzamento.value = Avanzamento(messaggio = "Salvata: $nomeVero")
            } catch (e: Throwable) {
                uri?.let { u -> runCatching { Archivio.eliminaUri(app, u) } }
                avanzamento.value =
                    Avanzamento(messaggio = "Salvataggio non riuscito: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    fun scarta(c: Context) {
        DalVivo.annulla()
        InCorso.pulisci(c.applicationContext)
        Registratore.recuperata.value = false
        Registratore.daSalvare.value = null
    }
}
