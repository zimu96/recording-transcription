package it.zimu96.recordingtranscription

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Registrazione «a parti» (congressi, riunioni). «Nuova parte» chiude il file e ne apre subito un altro,
 * senza perdere audio; ogni parte viene salvata subito (formato e cartella delle Impostazioni), così è al
 * sicuro anche se il telefono si spegne. Con «Fine» una finestra chiede il nome, se trascrivere e se unire i testi.
 * Se si preme «Fine» senza aver mai premuto «Nuova parte», è una registrazione normale.
 *
 * Stato su file (filesDir/sessione.json) per ritrovarlo se Android chiude l'app; le parti chiuse e non ancora
 * convertite stanno in filesDir/parti/<n>.wav (+ .json con nome, ora di inizio e ancore).
 */
object Sessione {
    /** Modalità della registrazione in corso (si può cambiare anche mentre registri) */
    val modo = MutableStateFlow(MODO_NORMALE)

    /** Parti già chiuse (salvate o in salvataggio) */
    val tagli = MutableStateFlow(0)

    /** Id delle parti salvate, in ordine */
    val parti = MutableStateFlow<List<String>>(emptyList())

    /** Parti chiuse che si stanno ancora convertendo */
    val inSalvataggio = MutableStateFlow(0)

    /** Parti non salvate (per esempio spazio finito): restano nella memoria dell'app per riprovare */
    val nonSalvate = MutableStateFlow(0)

    /** true = registrazione a parti finita: aspetta la finestra con nome / trascrivi / unisci */
    val daChiudere = MutableStateFlow(false)

    @Volatile
    var inizio = 0L
        private set

    private var caricata = false
    private val esecutore = Executors.newSingleThreadExecutor()

    private fun file(c: Context) = File(c.filesDir, "sessione.json")
    private fun dir(c: Context) = File(c.filesDir, "parti").apply { mkdirs() }

    fun nomeBase(): String = nomePredefinito(inizio)
    fun nomeParte(base: String, n: Int) = "$base – parte $n"

    /** Una registrazione a parti finita aspetta ancora la sua finestra (non se ne può iniziare un'altra) */
    fun inAttesa(): Boolean = daChiudere.value

    @Synchronized
    private fun scrivi(c: Context) {
        runCatching {
            val o = JSONObject()
                .put("modo", modo.value).put("inizio", inizio).put("tagli", tagli.value)
                .put("parti", JSONArray(parti.value)).put("daChiudere", daChiudere.value)
            val f = file(c)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(f)
        }
    }

    /** Una volta all'avvio dell'app: riprende lo stato e le parti rimaste da salvare */
    @Synchronized
    fun carica(c: Context) {
        if (caricata) return
        caricata = true
        val app = c.applicationContext
        runCatching {
            val o = JSONObject(file(app).readText())
            modo.value = o.optString("modo", MODO_NORMALE)
            inizio = o.optLong("inizio")
            tagli.value = o.optInt("tagli")
            val a = o.optJSONArray("parti") ?: JSONArray()
            parti.value = (0 until a.length()).map { a.getString(it) }
            daChiudere.value = o.optBoolean("daChiudere")
        }
        riprova(app)
    }

    /** All'inizio di ogni registrazione */
    fun inizia(c: Context, m: String) {
        modo.value = m
        tagli.value = 0
        parti.value = emptyList()
        nonSalvate.value = 0
        daChiudere.value = false
        inizio = System.currentTimeMillis()
        scrivi(c)
    }

    fun cambiaModo(c: Context, m: String) {
        modo.value = m
        Prefs.setModo(c, m)
        scrivi(c)
    }

    /**
     * Chiude la parte appena registrata: sposta [wav] da parte e la salva in sottofondo.
     * La chiama il thread che registra, prima di ripartire con un file nuovo (InCorso ha ancora l'ora di questa parte).
     */
    fun consegna(c: Context, wav: File): Boolean {
        val app = c.applicationContext
        val n = tagli.value + 1
        val nome = System.currentTimeMillis().toString()
        val dest = File(dir(app), "$nome.wav")
        if (!wav.renameTo(dest)) return false
        // Il testo dal vivo di questa parte (se è acceso) finisce qui
        val vivo = DalVivo.taglia(File(dir(app), "$nome.testo.json"))
        runCatching {
            File(dir(app), "$nome.json").writeText(
                JSONObject().put("n", n).put("nome", nomeParte(nomeBase(), n))
                    .put("inizio", InCorso.inizio(app)).put("ancore", InCorso.ancore(app)).toString()
            )
        }
        tagli.value = n
        scrivi(app)
        accoda(app, nome, vivo)
        return true
    }

    private fun accoda(app: Context, nome: String, vivo: CountDownLatch?) {
        inSalvataggio.update { it + 1 }
        esecutore.execute {
            try {
                salvaParte(app, nome, vivo)
            } finally {
                inSalvataggio.update { it - 1 }
            }
        }
    }

    private fun salvaParte(app: Context, nome: String, vivo: CountDownLatch?) {
        val wav = File(dir(app), "$nome.wav")
        val meta = File(dir(app), "$nome.json")
        val testo = File(dir(app), "$nome.testo.json")
        if (!wav.exists()) return
        try {
            val m = runCatching { JSONObject(meta.readText()) }.getOrDefault(JSONObject())
            val inizioParte = m.optLong("inizio", wav.lastModified())
            val r = Salvataggio.scrivi(
                app, wav, m.optString("nome", nomeParte(nomePredefinito(inizioParte), tagli.value)),
                preset(Prefs.presetId(app)), Prefs.cartella(app), inizioParte, m.optString("ancore"),
            ) {}
            // Aspetta che il testo dal vivo di questa parte sia scritto (di solito è già pronto)
            vivo?.await(15, TimeUnit.MINUTES)
            Trascrizioni.adotta(app, testo, r)
            synchronized(this) {
                parti.value = parti.value + r.id
                scrivi(app)
            }
            wav.delete()
            meta.delete()
            testo.delete()
        } catch (e: Throwable) {
            nonSalvate.update { it + 1 }
            Diario.scrivi(app, "parte non salvata: ${e.javaClass.simpleName}: ${e.message}")
            Registratore.messaggio.value = "Una parte non è stata salvata: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** Riprova a salvare le parti rimaste (app chiusa durante il salvataggio, o spazio finito) */
    fun riprova(c: Context) {
        if (inSalvataggio.value > 0) return
        val app = c.applicationContext
        nonSalvate.value = 0
        dir(app).listFiles { f -> f.name.endsWith(".wav") }
            ?.sortedBy { it.name }
            ?.forEach { accoda(app, it.nameWithoutExtension, null) }
    }

    /** «Fine» dopo almeno una «Nuova parte»: quello che resta è l'ultima parte, poi la finestra finale */
    fun finisci(c: Context, wav: File) {
        if (wav.exists() && Wav.durataMs(wav) >= 1000) consegna(c, wav)
        // Il testo dal vivo dell'ultima parte è già stato tagliato: niente file in più
        DalVivo.termina(salva = false)
        InCorso.pulisci(c)
        daChiudere.value = true
        scrivi(c)
    }

    /**
     * All'apertura dell'app: se Android l'aveva chiusa durante una registrazione a parti, quello che era
     * già registrato diventa l'ultima parte. Restituisce true se c'era una registrazione a parti in sospeso.
     */
    fun recupera(c: Context): Boolean {
        if (daChiudere.value) return true
        if (tagli.value == 0) return false
        val wav = InCorso.wav(c)
        if (wav.exists()) Wav.sistema(wav)
        finisci(c, wav)
        return true
    }

    /** La finestra finale: nome delle parti, trascrizione, testo unito */
    fun concludi(c: Context, nome: String, trascrivi: Boolean, adesso: Boolean, unisci: Boolean, formato: FormatoTesto? = null,
                 uniscoAudio: Boolean = false, tieniParti: Boolean = true) {
        val app = c.applicationContext
        val ids = parti.value
        val base = Salvataggio.pulisciNome(nome.trim().ifBlank { nomeBase() })
        daChiudere.value = false
        Thread {
            ids.forEachIndexed { i, id ->
                val r = Libreria.elenco.value.firstOrNull { it.id == id } ?: return@forEachIndexed
                val nuovo = nomeParte(base, i + 1)
                if (r.nome != nuovo) Libreria.rinomina(app, r, nuovo)
            }
            // Prima in coda, poi il testo unito: così sa che deve aspettarle
            if (trascrivi) ids.filter { it !in Trascrizioni.testi.value }.forEach { Trascrizioni.accoda(app, it, adesso) }
            if (formato != null) ids.forEach { Prefs.setFormatoDi(app, it, formato) }
            if (unisci && ids.size >= 2) {
                val u = Unioni.crea(app, base, ids)
                if (formato != null) Prefs.setFormatoDi(app, u.id, formato)
            }
            if (uniscoAudio && ids.size >= 2) UnioneAudio.avvia(app, base, ids, preset(Prefs.presetId(app)), tieniParti)
            chiudi(app)
            Registratore.messaggio.value = "Salvate ${ids.size} parti: «$base»"
        }.start()
    }

    /** Registrazione finita del tutto (anche quella normale) */
    fun chiudi(c: Context) {
        file(c).delete()
        tagli.value = 0
        parti.value = emptyList()
        nonSalvate.value = 0
        daChiudere.value = false
    }
}
