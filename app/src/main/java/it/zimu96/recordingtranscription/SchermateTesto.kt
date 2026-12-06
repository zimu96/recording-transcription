package it.zimu96.recordingtranscription

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Il testo di una registrazione, diviso in paragrafi, con Copia / Condividi / Salva .txt */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchermataTesto(id: String, indietro: () -> Unit) {
    val c = LocalContext.current
    val elenco by Libreria.elenco.collectAsStateWithLifecycle()
    val modello by Modello.stato.collectAsStateWithLifecycle()
    val r = elenco.firstOrNull { it.id == id }
    LaunchedEffect(r == null) { if (r == null) indietro() }
    if (r == null) return

    val seg by produceState<List<Segmento>?>(null, id) {
        value = withContext(Dispatchers.IO) { Trascrizioni.leggi(c, id) }
    }
    val par = remember(seg) { paragrafi(seg ?: emptyList()) }
    var rifai by remember { mutableStateOf(false) }

    val esporta = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { u ->
        if (u != null) {
            val ok = runCatching {
                c.contentResolver.openOutputStream(u)!!.use { it.write(testoSemplice(r, seg ?: emptyList()).toByteArray()) }
            }.isSuccess
            Toast.makeText(c, if (ok) "Testo salvato" else "Non riesco a salvare il file", Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(r.nome, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = indietro) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
                    val testo = { testoSemplice(r, seg ?: emptyList()) }
                    val ok = par.isNotEmpty()
                    TastoAzione(painterResource(R.drawable.ic_copia), "Copia", Modifier.weight(1f), abilitato = ok) {
                        c.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText(r.nome, testo()))
                        // Da Android 13 il sistema mostra già il suo avviso
                        if (Build.VERSION.SDK_INT < 33) Toast.makeText(c, "Testo copiato", Toast.LENGTH_SHORT).show()
                    }
                    TastoAzione(rememberVectorPainter(Icons.Filled.Share), "Condividi", Modifier.weight(1f), abilitato = ok) {
                        val i = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, r.nome)
                            .putExtra(Intent.EXTRA_TEXT, testo())
                        c.startActivity(Intent.createChooser(i, "Condividi il testo"))
                    }
                    TastoAzione(painterResource(R.drawable.ic_scarica), "Salva .txt", Modifier.weight(1f), abilitato = ok) {
                        esporta.launch("${r.nome}.txt")
                    }
                }
            }
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(
                "${dataBreve(r.data)} · durata ${tempo(r.durataMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            when {
                seg == null -> {}
                par.isEmpty() -> Text(
                    "Nessun parlato riconosciuto in questa registrazione.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> SelectionContainer {
                    Column {
                        par.forEach { p ->
                            Spacer(Modifier.height(10.dp))
                            Text(
                                tempo(p.inizioMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(p.testo, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "Trascritto sul telefono con ${Modello.NOME}. Puoi tenere premuto sul testo per selezionarne una parte.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (modello is Modello.Stato.Pronto) {
                TextButton(onClick = { rifai = true }) { Text("Trascrivi di nuovo") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (rifai) {
        AlertDialog(
            onDismissRequest = { rifai = false },
            title = { Text("Trascrivere di nuovo?") },
            text = { Text("Il testo attuale viene sostituito da una nuova trascrizione.") },
            confirmButton = {
                TextButton(onClick = {
                    rifai = false
                    Trascrizioni.elimina(c, id)
                    Trascrizioni.accoda(c, id)
                    indietro()
                }) { Text("Trascrivi") }
            },
            dismissButton = { TextButton(onClick = { rifai = false }) { Text("Annulla") } },
        )
    }
}

/** Il testo che compare mentre registri con "dal vivo" acceso: solo gli ultimi paragrafi */
@Composable
fun CardDalVivo(vivo: List<Segmento>) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(
                "Trascrizione dal vivo",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            if (vivo.isEmpty()) {
                Text(
                    "In ascolto… il testo compare dopo ogni pausa.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val ps = paragrafi(vivo)
                if (ps.size > 3) Text("…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                ps.takeLast(3).forEach { p ->
                    Text(p.testo, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

/** Tasto con l'icona sopra e la scritta sotto (una riga sola, anche con i caratteri grandi) */
@Composable
fun TastoAzione(
    icona: Painter,
    testo: String,
    modifier: Modifier = Modifier,
    colore: Color = MaterialTheme.colorScheme.primary,
    abilitato: Boolean = true,
    onClick: () -> Unit,
) {
    val col = if (abilitato) colore else colore.copy(alpha = 0.38f)
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = abilitato, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icona, contentDescription = null, tint = col, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(
            testo, color = col, style = MaterialTheme.typography.labelLarge,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun RigaInterruttore(
    titolo: String,
    descrizione: String,
    valore: Boolean,
    abilitato: Boolean = true,
    cambia: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = abilitato) { cambia(!valore) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(titolo, style = MaterialTheme.typography.bodyLarge)
            Text(
                descrizione,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = valore, onCheckedChange = cambia, enabled = abilitato)
    }
}

/** Impostazioni › Trascrizione: modello (scarica / elimina) e quando trascrivere */
@Composable
fun SezioneTrascrizione() {
    val c = LocalContext.current
    val stato by Modello.stato.collectAsStateWithLifecycle()
    val errore by Modello.errore.collectAsStateWithLifecycle()
    val lavoro by Trascrizioni.lavoro.collectAsStateWithLifecycle()
    var dopo by remember { mutableStateOf(Prefs.trascriviDopo(c)) }
    var vivo by remember { mutableStateOf(Prefs.dalVivo(c)) }
    var conferma by remember { mutableStateOf(false) }
    val totale = Formatter.formatShortFileSize(c, Modello.TOTALE)

    // Durante lo scaricamento aggiorno la barra ogni secondo; il resto del tempo niente controlli
    val scaricando = stato is Modello.Stato.Scarica
    LaunchedEffect(scaricando) {
        while (scaricando) {
            withContext(Dispatchers.IO) { Modello.aggiorna(c) }
            delay(1000)
        }
    }

    Titolo("Trascrizione (IA sul telefono)")
    Text(
        "Modello: ${Modello.NOME}. Capisce l'italiano e altre 24 lingue, mette punteggiatura e maiuscole.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Spacer(Modifier.height(8.dp))
    when (val s = stato) {
        Modello.Stato.Mancante -> {
            Text(
                "Da scaricare una volta sola: $totale, solo con il Wi-Fi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Button(onClick = { Modello.scarica(c) }) { Text("Scarica il modello") }
        }
        is Modello.Stato.Scarica -> {
            LinearProgressIndicator(
                progress = { (s.byte.toFloat() / Modello.TOTALE).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            val quanto = "${Formatter.formatShortFileSize(c, s.byte)} di $totale"
            Text(
                if (s.attesaWifi) "In attesa del Wi-Fi… ($quanto)" else "Scarico il modello… $quanto",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { Modello.annulla(c) }) { Text("Annulla") }
        }
        Modello.Stato.Pronto -> {
            Text("✓ Modello pronto ($totale sul telefono)", style = MaterialTheme.typography.bodyMedium)
            TextButton(
                onClick = { conferma = true },
                enabled = lavoro == null && !DalVivo.inUso,
            ) { Text("Elimina il modello") }
        }
    }
    errore?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }

    Spacer(Modifier.height(6.dp))
    RigaInterruttore(
        "«Trascrivi in testo» già acceso",
        "Alla fine della registrazione l'interruttore «Trascrivi in testo» parte acceso. Spento: scegli tu ogni volta.",
        dopo,
    ) {
        dopo = it
        Prefs.setTrascriviDopo(c, it)
    }
    RigaInterruttore(
        "Trascrivi dal vivo mentre registri",
        "Vedi il testo mentre si parla. Consuma più batteria e tiene occupato circa 1 GB di memoria per tutta la registrazione.",
        vivo,
    ) {
        vivo = it
        Prefs.setDalVivo(c, it)
    }
    Spacer(Modifier.height(4.dp))
    Text(
        "L'audio non esce mai dal telefono. Il testo viene diviso in paragrafi quando chi parla fa una pausa.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (conferma) {
        AlertDialog(
            onDismissRequest = { conferma = false },
            title = { Text("Eliminare il modello?") },
            text = { Text("Liberi $totale. I testi già fatti restano; per trascriverne altri dovrai riscaricarlo.") },
            confirmButton = {
                TextButton(onClick = {
                    conferma = false
                    Modello.elimina(c)
                }) { Text("Elimina") }
            },
            dismissButton = { TextButton(onClick = { conferma = false }) { Text("Annulla") } },
        )
    }
}
