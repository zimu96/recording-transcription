package it.zimu96.recordingtranscription

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Una registrazione dentro un testo unito; [segmenti] null = non è stata trascritta */
data class Parte(
    val id: String,
    val nome: String,
    val data: Long,
    val durataMs: Long,
    val ancore: String,
    val segmenti: List<Segmento>?,
)

/**
 * Testo unito: più registrazioni in ordine di ora, con un nome suo.
 * Finché aspetta delle trascrizioni si compone dai testi singoli; quando sono pronte ne salva una copia
 * (filesDir/uniti/<id>.json), così resta intero anche se poi elimini un audio o un testo singolo.
 */
data class Unito(
    val id: String,
    val nome: String,
    val creato: Long,
    val parti: List<String>,
    val pronto: Boolean,
    val data: Long,
    val durataMs: Long,
    val anteprima: String,
    /** Parti salvate senza testo (trascrizione non riuscita): si completano se poi vengono trascritte */
    val mancanti: Int = 0,
)

object Unioni {
    val elenco = MutableStateFlow<List<Unito>>(emptyList())

    private fun dir(c: Context) = File(c.filesDir, "uniti").apply { mkdirs() }
    private fun file(c: Context, id: String) = File(dir(c), "$id.json")

    @Synchronized
    fun carica(c: Context) {
        elenco.value = dir(c).listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { f -> runCatching { unitoDa(JSONObject(f.readText())) }.getOrNull() }
            ?.sortedByDescending { it.creato }
            ?: emptyList()
    }

    private fun unitoDa(o: JSONObject): Unito {
        val a = o.getJSONArray("parti")
        return Unito(
            id = o.getString("id"),
            nome = o.getString("nome"),
            creato = o.getLong("creato"),
            parti = (0 until a.length()).map { a.getString(it) },
            pronto = o.optBoolean("pronto"),
            data = o.optLong("data"),
            durataMs = o.optLong("durataMs"),
            anteprima = o.optString("anteprima"),
            mancanti = o.optInt("mancanti"),
        )
    }

    private fun parteJson(p: Parte): JSONObject = JSONObject()
        .put("id", p.id).put("nome", p.nome).put("data", p.data).put("durataMs", p.durataMs).put("ancore", p.ancore)
        .put("segmenti", p.segmenti?.let { Trascrizioni.segmentiJson(it) } ?: JSONObject.NULL)

    private fun parteDa(o: JSONObject): Parte = Parte(
        id = o.getString("id"),
        nome = o.optString("nome"),
        data = o.optLong("data"),
        durataMs = o.optLong("durataMs"),
        ancore = o.optString("ancore"),
        segmenti = if (o.isNull("segmenti")) null else Trascrizioni.segmentiDaJson(o.getJSONArray("segmenti")),
    )

    private fun scrivi(c: Context, u: Unito, contenuto: List<Parte>) {
        val o = JSONObject()
            .put("id", u.id).put("nome", u.nome).put("creato", u.creato)
            .put("parti", JSONArray(u.parti)).put("pronto", u.pronto)
            .put("data", u.data).put("durataMs", u.durataMs).put("anteprima", u.anteprima)
            .put("mancanti", u.mancanti)
            .put("contenuto", JSONArray().apply { contenuto.forEach { put(parteJson(it)) } })
        val f = file(c, u.id)
        val tmp = File(f.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(f)
    }

    private fun contenuto(c: Context, id: String): List<Parte> = runCatching {
        val a = JSONObject(file(c, id).readText()).optJSONArray("contenuto") ?: return emptyList()
        (0 until a.length()).map { parteDa(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    /** La parte com'è adesso, presa dal testo singolo (o dalla registrazione se non è ancora trascritta) */
    private fun parteViva(c: Context, idParte: String): Parte {
        val i = Trascrizioni.info(idParte)
        val r = Libreria.elenco.value.firstOrNull { it.id == idParte }
        return Parte(
            id = idParte,
            nome = r?.nome ?: i?.nome ?: "Registrazione",
            data = i?.data ?: r?.data ?: 0L,
            durataMs = i?.durataMs ?: r?.durataMs ?: 0L,
            ancore = i?.ancore ?: r?.ancore ?: "",
            segmenti = if (i != null) Trascrizioni.leggi(c, idParte) else null,
        )
    }

    /** Le parti da mostrare: la copia salvata se è completo, altrimenti composte dai testi singoli */
    fun leggi(c: Context, id: String): List<Parte> {
        val u = elenco.value.firstOrNull { it.id == id } ?: return emptyList()
        return if (u.pronto) contenuto(c, id) else u.parti.map { parteViva(c, it) }
    }

    fun inAttesa(idParte: String): Boolean =
        Trascrizioni.info(idParte) == null &&
            (idParte in Trascrizioni.coda.value || Trascrizioni.lavoro.value?.id == idParte)

    private fun anteprima(cont: List<Parte>): String {
        val t = cont.flatMap { it.segmenti ?: emptyList() }.take(12).joinToString(" ") { it.testo }
        return if (t.length <= 160) t else t.take(160).substringBeforeLast(' ') + "…"
    }

    @Synchronized
    private fun sostituisci(nu: Unito) {
        elenco.value = elenco.value.map { if (it.id == nu.id) nu else it }
    }

    /** Crea il testo unito; le registrazioni vanno in ordine di ora */
    @Synchronized
    fun crea(c: Context, nome: String, ids: List<String>): Unito {
        val parti = ids.map { parteViva(c, it) }.sortedBy { it.data }
        val u = Unito(
            id = UUID.randomUUID().toString(),
            nome = nome,
            creato = System.currentTimeMillis(),
            parti = parti.map { it.id },
            pronto = false,
            data = parti.minOfOrNull { it.data } ?: 0L,
            durataMs = parti.sumOf { it.durataMs },
            anteprima = "",
        )
        scrivi(c, u, emptyList())
        elenco.value = listOf(u) + elenco.value
        aggiorna(c)
        return u
    }

    /** Da chiamare quando una trascrizione finisce (o non riesce): completa i testi uniti che aspettavano */
    @Synchronized
    fun aggiorna(c: Context) {
        for (u in elenco.value) {
            if (!u.pronto) {
                if (u.parti.any { inAttesa(it) }) continue
                val cont = u.parti.map { parteViva(c, it) }
                val nu = u.copy(pronto = true, anteprima = anteprima(cont), mancanti = cont.count { it.segmenti == null })
                scrivi(c, nu, cont)
                sostituisci(nu)
            } else if (u.mancanti > 0) {
                val cont = contenuto(c, u.id)
                if (cont.none { it.segmenti == null && Trascrizioni.info(it.id) != null }) continue
                val nuovo = cont.map { if (it.segmenti == null && Trascrizioni.info(it.id) != null) parteViva(c, it.id) else it }
                val nu = u.copy(anteprima = anteprima(nuovo), mancanti = nuovo.count { it.segmenti == null })
                scrivi(c, nu, nuovo)
                sostituisci(nu)
            }
        }
    }

    /** I testi uniti che contengono questa registrazione */
    fun conParte(idParte: String): List<Unito> = elenco.value.filter { idParte in it.parti }

    @Synchronized
    fun rinomina(c: Context, id: String, nome: String) {
        val u = elenco.value.firstOrNull { it.id == id } ?: return
        val nu = u.copy(nome = nome)
        scrivi(c, nu, if (u.pronto) contenuto(c, id) else emptyList())
        sostituisci(nu)
    }

    /** L'audio è stato rinominato: nei testi uniti il titolo di quella parte prende il nome nuovo */
    @Synchronized
    fun rinominaParte(c: Context, idParte: String, nome: String) {
        for (u in elenco.value) {
            if (!u.pronto || idParte !in u.parti) continue
            val cont = contenuto(c, u.id)
            if (cont.none { it.id == idParte && it.nome != nome }) continue
            scrivi(c, u, cont.map { if (it.id == idParte) it.copy(nome = nome) else it })
        }
    }

    @Synchronized
    fun elimina(c: Context, id: String) {
        file(c, id).delete()
        elenco.value = elenco.value.filterNot { it.id == id }
    }
}

/** Testo del testo unito per Copia / Condividi / .txt */
fun testoUnito(u: Unito, parti: List<Parte>, f: FormatoTesto = FormatoPredefinito.corrente): String = buildString {
    appendLine(u.nome)
    appendLine("Testo unito di ${parti.size} registrazioni")
    for (p in parti) {
        appendLine()
        appendLine("=== ${p.nome} — ${dataBreve(p.data)} · durata ${tempo(p.durataMs)} ===")
        val seg = p.segmenti
        if (seg == null) {
            appendLine()
            appendLine("(non trascritta)")
        } else {
            aggiungiParagrafi(this, p.data, p.ancore, seg, f)
        }
    }
}
