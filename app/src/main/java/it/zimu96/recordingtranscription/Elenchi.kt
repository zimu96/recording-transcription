package it.zimu96.recordingtranscription

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Elenchi raggruppati per data (giorno, mese, anno) e divisi in «normali» e «a parti» (congressi, riunioni).
 * Vale per le registrazioni e per i testi. Una registrazione a parti si riconosce dal nome «Nome – parte N»
 * (come lo dà l'app alla fine di una registrazione a parti): le parti dello stesso nome stanno insieme, in ordine.
 */
class Elemento<T>(val oggetto: T, val id: String, val nome: String, val data: Long)

sealed class Riga<out T> {
    abstract val chiave: String

    class Titolo(val testo: String, val livello: Int, override val chiave: String) : Riga<Nothing>()
    class Sezione(val testo: String, override val chiave: String) : Riga<Nothing>()
    class Singola<T>(val x: Elemento<T>) : Riga<T>() {
        override val chiave: String get() = "s-" + x.id
    }

    class Gruppo<T>(val base: String, val parti: List<Elemento<T>>) : Riga<T>() {
        override val chiave: String get() = "g-" + base + "-" + parti.first().id
        val data: Long get() = parti.minOf { it.data }
    }
}

private val RE_PARTE = Regex("^(.*) – parte (\\d+)$")

/** «Congresso – parte 2» -> («Congresso», 2); un nome qualsiasi -> null */
fun parteDi(nome: String): Pair<String, Int>? =
    RE_PARTE.find(nome.trim())?.let { it.groupValues[1] to (it.groupValues[2].toIntOrNull() ?: 0) }

private fun maiuscola(s: String) = s.replaceFirstChar { it.titlecase(Locale.ITALY) }

fun <T> costruisciRighe(
    elementi: List<Elemento<T>>,
    raggruppa: Raggruppa,
    separa: Boolean,
    etichettaNormali: String = "Registrazioni",
    etichettaParti: String = "Congressi e riunioni (a parti)",
): List<Riga<T>> {
    val perBase = elementi.mapNotNull { e -> parteDi(e.nome)?.let { (b, n) -> Triple(b, n, e) } }.groupBy { it.first }
    val inGruppo = HashSet<String>()
    val gruppi = ArrayList<Riga.Gruppo<T>>()
    for ((b, l) in perBase) {
        if (l.size < 2) continue // una parte sola rimasta: è una registrazione come le altre
        val ordinate = l.sortedBy { it.second }.map { it.third }
        ordinate.forEach { inGruppo += it.id }
        gruppi += Riga.Gruppo(b, ordinate)
    }
    val singole = elementi.filter { it.id !in inGruppo }.sortedByDescending { it.data }.map { Riga.Singola(it) }
    val gruppiOrd = gruppi.sortedByDescending { it.data }

    fun dataDi(r: Riga<T>): Long = when (r) {
        is Riga.Singola -> r.x.data
        is Riga.Gruppo -> r.data
        else -> 0L
    }

    fun conDate(prefisso: String, lista: List<Riga<T>>): List<Riga<T>> {
        if (raggruppa == Raggruppa.NESSUNO) return lista
        val out = ArrayList<Riga<T>>()
        var anno = -1
        var mese = -1
        var giorno = -1
        val cal = Calendar.getInstance()
        val fMese = SimpleDateFormat("LLLL yyyy", Locale.ITALY)
        val fGiorno = SimpleDateFormat("EEEE d MMMM", Locale.ITALY)
        val oggi = Calendar.getInstance()
        val ieri = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        for (r in lista) {
            val d = dataDi(r)
            cal.timeInMillis = d
            val a = cal.get(Calendar.YEAR)
            val m = cal.get(Calendar.MONTH)
            val g = cal.get(Calendar.DAY_OF_YEAR)
            when (raggruppa) {
                Raggruppa.ANNO -> if (a != anno) out += Riga.Titolo("$a", 0, "$prefisso-a$a")
                Raggruppa.MESE -> if (a != anno || m != mese) out += Riga.Titolo(maiuscola(fMese.format(Date(d))), 0, "$prefisso-m$a-$m")
                Raggruppa.GIORNO -> {
                    if (a != anno || m != mese) out += Riga.Titolo(maiuscola(fMese.format(Date(d))), 0, "$prefisso-m$a-$m")
                    if (a != anno || g != giorno) {
                        val nome = when {
                            a == oggi.get(Calendar.YEAR) && g == oggi.get(Calendar.DAY_OF_YEAR) -> "Oggi"
                            a == ieri.get(Calendar.YEAR) && g == ieri.get(Calendar.DAY_OF_YEAR) -> "Ieri"
                            else -> maiuscola(fGiorno.format(Date(d)))
                        }
                        out += Riga.Titolo(nome, 1, "$prefisso-g$a-$g")
                    }
                }
                Raggruppa.NESSUNO -> {}
            }
            anno = a
            mese = m
            giorno = g
            out += r
        }
        return out
    }

    return if (separa && gruppiOrd.isNotEmpty()) {
        buildList {
            if (singole.isNotEmpty()) {
                add(Riga.Sezione(etichettaNormali, "sez-n"))
                addAll(conDate("n", singole))
            }
            add(Riga.Sezione(etichettaParti, "sez-p"))
            addAll(conDate("p", gruppiOrd))
        }
    } else {
        conDate("x", (singole + gruppiOrd).sortedByDescending { dataDi(it) })
    }
}

@Composable
fun TitoloData(t: Riga.Titolo) {
    Text(
        t.testo,
        style = if (t.livello == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
        color = if (t.livello == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = if (t.livello == 0) 14.dp else 6.dp),
    )
}

@Composable
fun TitoloSezione(t: Riga.Sezione) {
    Text(
        t.testo.uppercase(Locale.ITALY),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.tertiary,
        modifier = Modifier.padding(start = 4.dp, top = 10.dp),
    )
}

/** Le parti di una registrazione a parti: una scheda sola che si apre per vedere le parti in ordine */
@Composable
fun <T> CardGruppo(
    g: Riga.Gruppo<T>,
    riepilogo: String,
    aperto: Boolean,
    tocca: () -> Unit,
    azioni: @Composable () -> Unit,
    parte: @Composable (T) -> Unit,
) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = tocca).padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(g.base, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        riepilogo,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    if (aperto) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (aperto) "Chiudi" else "Apri",
                )
            }
            if (aperto) {
                Column(
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    azioni()
                    g.parti.forEach { parte(it.oggetto) }
                }
            }
        }
    }
}
