package it.zimu96.recordingtranscription

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.text.font.FontFamily
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Paragrafi (selezionabili) con l'ora vera in cui sono stati detti e il punto nell'audio.
 * Se l'audio c'è ancora, toccando l'ora parte l'ascolto da lì ([ascolta] riceve il punto in ms).
 */
@Composable
private fun Paragrafi(data: Long, ancore: String, seg: List<Segmento>, ascolta: ((Long) -> Unit)?, formato: FormatoTesto = FormatoPredefinito.corrente) {
    val par = remember(seg) { paragrafi(seg) }
    if (formato == FormatoTesto.CONTINUO) {
        // Tutto in un colpo solo, senza suddivisioni
        SelectionContainer {
            Text(par.joinToString(" ") { it.testo }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 10.dp))
        }
        return
    }
    SelectionContainer {
        Column {
            par.forEach { p ->
                Spacer(Modifier.height(10.dp))
                val e = etichetta(formato, data, ancore, p.inizioMs)
                if (e != null) DisableSelection {
                    val riga = Modifier.clip(RoundedCornerShape(6.dp))
                    Row(
                        if (ascolta != null) riga.clickable { ascolta(p.inizioMs) }.padding(vertical = 2.dp, horizontal = 2.dp)
                        else riga,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (ascolta != null) {
                            Icon(
                                painterResource(R.drawable.ic_play), contentDescription = "Ascolta da qui",
                                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            e,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Text(p.testo, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Ascolto dal testo: tocchi l'ora di un paragrafo e l'audio parte da quel punto */
private class Ascolto(private val c: Context) {
    var uri by mutableStateOf<String?>(null)
        private set
    var titolo by mutableStateOf("")
        private set
    var suona by mutableStateOf(false)
    var pos by mutableLongStateOf(0L)
    var durata by mutableLongStateOf(1L)
        private set
    private var mp: MediaPlayer? = null

    fun da(u: String, ms: Long, t: String) {
        if (u != uri || mp == null) {
            rilascia()
            val nuovo = runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(c, Uri.parse(u))
                    prepare()
                    setOnCompletionListener { suona = false }
                }
            }.getOrNull()
            if (nuovo == null) {
                Toast.makeText(c, "Non riesco ad aprire l'audio", Toast.LENGTH_SHORT).show()
                return
            }
            mp = nuovo
            uri = u
            durata = nuovo.duration.toLong().coerceAtLeast(1)
        }
        titolo = t
        mp?.let {
            it.seekTo(ms, MediaPlayer.SEEK_CLOSEST)
            it.start()
        }
        pos = ms
        suona = true
    }

    fun pausaOGioca() {
        mp?.let {
            if (it.isPlaying) {
                it.pause()
                suona = false
            } else {
                it.start()
                suona = true
            }
        }
    }

    fun salta(ms: Long) {
        mp?.let {
            val p = (it.currentPosition + ms).coerceIn(0L, durata)
            it.seekTo(p, MediaPlayer.SEEK_CLOSEST)
            pos = p
        }
    }

    fun aggiorna() {
        mp?.let { pos = it.currentPosition.toLong() }
    }

    fun rilascia() {
        runCatching { mp?.release() }
        mp = null
        uri = null
        suona = false
    }
}

@Composable
private fun rememberAscolto(): Ascolto {
    val c = LocalContext.current
    val a = remember { Ascolto(c) }
    DisposableEffect(Unit) { onDispose { a.rilascia() } }
    LaunchedEffect(a.suona) {
        while (a.suona) {
            a.aggiorna()
            delay(250)
        }
    }
    return a
}

/** Barra dell'ascolto, sopra Copia / Condividi / Salva .txt */
@Composable
private fun BarraAscolto(a: Ascolto) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { a.pausaOGioca() }) {
                Icon(
                    painterResource(if (a.suona) R.drawable.ic_pause else R.drawable.ic_play),
                    contentDescription = if (a.suona) "Pausa" else "Ascolta",
                )
            }
            Column(Modifier.weight(1f)) {
                Text(a.titolo, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${tempo(a.pos)} / ${tempo(a.durata)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            TextButton(onClick = { a.salta(-10_000) }) { Text("−10 s") }
            TextButton(onClick = { a.salta(10_000) }) { Text("+10 s") }
            IconButton(onClick = { a.rilascia() }) { Icon(Icons.Filled.Close, contentDescription = "Chiudi l'ascolto") }
        }
    }
}

/** In basso: Copia / Condividi / Salva .txt */
@Composable
private fun BarraTesto(nome: String, abilitato: Boolean, testo: () -> String) {
    val c = LocalContext.current
    val esporta = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { u ->
        if (u != null) {
            val ok = runCatching {
                c.contentResolver.openOutputStream(u)!!.use { it.write(testo().toByteArray()) }
            }.isSuccess
            Toast.makeText(c, if (ok) "Testo salvato" else "Non riesco a salvare il file", Toast.LENGTH_SHORT).show()
        }
    }
    Surface(tonalElevation = 3.dp) {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
            TastoAzione(painterResource(R.drawable.ic_copia), "Copia", Modifier.weight(1f), abilitato = abilitato) {
                c.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(nome, testo()))
                // Da Android 13 il sistema mostra già il suo avviso
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(c, "Testo copiato", Toast.LENGTH_SHORT).show()
            }
            TastoAzione(rememberVectorPainter(Icons.Filled.Share), "Condividi", Modifier.weight(1f), abilitato = abilitato) {
                val i = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, nome)
                    .putExtra(Intent.EXTRA_TEXT, testo())
                c.startActivity(Intent.createChooser(i, "Condividi il testo"))
            }
            TastoAzione(painterResource(R.drawable.ic_scarica), "Salva .txt", Modifier.weight(1f), abilitato = abilitato) {
                esporta.launch("$nome.txt")
            }
        }
    }
}

/** Il testo di una registrazione (anche se l'audio è stato eliminato) */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchermataTesto(id: String, indietro: () -> Unit) {
    val c = LocalContext.current
    val testi by Trascrizioni.testi.collectAsStateWithLifecycle()
    val elenco by Libreria.elenco.collectAsStateWithLifecycle()
    val modello by Modello.stato.collectAsStateWithLifecycle()
    val info = testi[id]
    LaunchedEffect(info == null) { if (info == null) indietro() }
    if (info == null) return
    val r = elenco.firstOrNull { it.id == id }
    val ascolto = rememberAscolto()

    val seg by produceState<List<Segmento>?>(null, id) {
        value = withContext(Dispatchers.IO) { Trascrizioni.leggi(c, id) }
    }
    val vuoto = seg.isNullOrEmpty()
    var rifai by remember { mutableStateOf(false) }
    var formato by remember(id) { mutableStateOf(Prefs.formatoDi(c, id) ?: FormatoPredefinito.corrente) }
    var sceltaFormato by remember { mutableStateOf(false) }
    var formatoRifai by remember { mutableStateOf(Prefs.formatoTesto(c)) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(info.nome, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = indietro) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
            )
        },
        bottomBar = {
            Column {
                if (ascolto.uri != null) BarraAscolto(ascolto)
                BarraTesto(info.nome, !vuoto) { testoSemplice(info, seg ?: emptyList(), formato) }
            }
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(
                "${dataBreve(info.data)} · durata ${tempo(info.durataMs)}" + if (r == null) " · audio eliminato" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val s = seg
            when {
                s == null -> {}
                s.isEmpty() -> Text(
                    "Nessun parlato riconosciuto in questa registrazione.",
                    modifier = Modifier.padding(top = 10.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Paragrafi(info.data, info.ancore, s, r?.let { rr -> { ms: Long -> ascolto.da(rr.uri, ms, rr.nome) } }, formato)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "Trascritto sul telefono con ${Modello.NOME}. Sopra ogni paragrafo l'ora in cui è stato detto e il minuto " +
                    "nella registrazione" + (if (r != null) ": toccali per ascoltare da lì" else "") +
                    ". Tieni premuto sul testo per selezionarne una parte.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { sceltaFormato = true }) { Text("Formato del testo: ${formato.titolo}") }
            if (r != null && modello is Modello.Stato.Pronto) {
                TextButton(onClick = { rifai = true }) { Text("Trascrivi di nuovo") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (sceltaFormato) {
        DialogoFormato("Formato del testo", formato, "Applica", { sceltaFormato = false }) {
            formato = it
            Prefs.setFormatoDi(c, id, it)
            sceltaFormato = false
        }
    }

    if (rifai) {
        AlertDialog(
            onDismissRequest = { rifai = false },
            title = { Text("Trascrivere di nuovo?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Il testo attuale viene sostituito da una nuova trascrizione.")
                    if (Prefs.chiediFormato(c)) {
                        Spacer(Modifier.height(10.dp))
                        Text("Come lo vuoi scritto?", style = MaterialTheme.typography.titleSmall)
                        SceltaFormato(formatoRifai) { formatoRifai = it }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    rifai = false
                    if (Prefs.chiediFormato(c)) {
                        Prefs.setFormatoDi(c, id, formatoRifai)
                        formato = formatoRifai
                    }
                    Trascrizioni.elimina(c, id)
                    Trascrizioni.accoda(c, id)
                    indietro()
                }) { Text("Trascrivi") }
            },
            dismissButton = { TextButton(onClick = { rifai = false }) { Text("Annulla") } },
        )
    }
}

/** Testo unito: le registrazioni una dopo l'altra, ognuna col suo titolo e i paragrafi con l'ora */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchermataUnito(id: String, indietro: () -> Unit) {
    val c = LocalContext.current
    val unioni by Unioni.elenco.collectAsStateWithLifecycle()
    val testi by Trascrizioni.testi.collectAsStateWithLifecycle()
    val coda by Trascrizioni.coda.collectAsStateWithLifecycle()
    val lavoro by Trascrizioni.lavoro.collectAsStateWithLifecycle()
    val u = unioni.firstOrNull { it.id == id }
    LaunchedEffect(u == null) { if (u == null) indietro() }
    if (u == null) return

    // Si ricarica quando arriva una trascrizione che aspettava
    val parti by produceState<List<Parte>?>(null, u, testi) {
        value = withContext(Dispatchers.IO) { Unioni.leggi(c, id) }
    }
    val attesa = remember(u, coda, lavoro, testi) { if (u.pronto) 0 else u.parti.count { Unioni.inAttesa(it) } }
    val elenco by Libreria.elenco.collectAsStateWithLifecycle()
    val ascolto = rememberAscolto()
    var formato by remember(id) { mutableStateOf(Prefs.formatoDi(c, id) ?: FormatoPredefinito.corrente) }
    var sceltaFormato by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(u.nome, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = indietro) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
            )
        },
        bottomBar = {
            Column {
                if (ascolto.uri != null) BarraAscolto(ascolto)
                BarraTesto(u.nome, parti?.any { !it.segmenti.isNullOrEmpty() } == true) {
                    testoUnito(u, parti ?: emptyList(), formato)
                }
            }
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(
                "Testo unito di ${u.parti.size} registrazioni · durata ${tempo(u.durataMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { sceltaFormato = true }) { Text("Formato del testo: ${formato.titolo}") }
            if (sceltaFormato) {
                DialogoFormato("Formato del testo", formato, "Applica", { sceltaFormato = false }) {
                    formato = it
                    Prefs.setFormatoDi(c, id, it)
                    sceltaFormato = false
                }
            }
            if (attesa > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "In attesa di $attesa trascrizion${if (attesa == 1) "e" else "i"}: si completa da solo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            parti?.forEach { p ->
                Spacer(Modifier.height(20.dp))
                Text(p.nome, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    "${dataBreve(p.data)} · durata ${tempo(p.durataMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val seg = p.segmenti
                when {
                    seg == null -> Text(
                        if (Unioni.inAttesa(p.id)) "(in attesa della trascrizione)" else "(non trascritta)",
                        modifier = Modifier.padding(top = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    seg.isEmpty() -> Text(
                        "(nessun parlato riconosciuto)",
                        modifier = Modifier.padding(top = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> {
                        // Il minuto è quello dentro l'audio di questa parte
                        val audio = elenco.firstOrNull { it.id == p.id }
                        Paragrafi(p.data, p.ancore, seg, audio?.let { a -> { ms: Long -> ascolto.da(a.uri, ms, a.nome) } }, formato)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Scheda «Testi»: prima i testi uniti, poi i testi delle singole registrazioni (anche senza audio) */
@Composable
fun ListaTesti(pad: PaddingValues, apriTesto: (String) -> Unit, apriUnito: (String) -> Unit) {
    val c = LocalContext.current
    val testi by Trascrizioni.testi.collectAsStateWithLifecycle()
    val unioni by Unioni.elenco.collectAsStateWithLifecycle()
    val elenco by Libreria.elenco.collectAsStateWithLifecycle()
    // Letti solo per aggiornare «in attesa» mentre le trascrizioni vanno avanti
    val coda by Trascrizioni.coda.collectAsStateWithLifecycle()
    val lavoro by Trascrizioni.lavoro.collectAsStateWithLifecycle()
    val singoli = remember(testi) { testi.values.sortedByDescending { it.data } }
    val raggruppa = remember { Prefs.raggruppa(c) }
    val separa = remember { Prefs.separaParti(c) }
    val righe = remember(singoli, raggruppa, separa) {
        costruisciRighe(singoli.map { Elemento(it, it.id, it.nome, it.data) }, raggruppa, separa, "Testi delle registrazioni")
    }
    var gruppiAperti by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val attese = remember(unioni, coda, lavoro, testi) {
        unioni.associate { u -> u.id to if (u.pronto) 0 else u.parti.count { Unioni.inAttesa(it) } }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(pad),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (coda.isNotEmpty() && !batteriaLibera(c)) item { AvvisoBatteria(c, trascrizione = true) }
        if (singoli.isEmpty() && unioni.isEmpty()) {
            item {
                Text(
                    "Nessun testo.\nQui compaiono le registrazioni trascritte e i testi uniti.",
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (unioni.isNotEmpty()) {
            item { Sezione("Testi uniti") }
            items(unioni, key = { "u-" + it.id }) { u ->
                CardUnito(u, attese[u.id] ?: 0) { apriUnito(u.id) }
            }
        }
        if (singoli.isNotEmpty()) {
            if (righe.firstOrNull() !is Riga.Sezione) item { Sezione("Testi delle registrazioni") }
            items(righe, key = { "r-" + it.chiave }) { riga ->
                when (riga) {
                    is Riga.Titolo -> TitoloData(riga)
                    is Riga.Sezione -> TitoloSezione(riga)
                    is Riga.Singola -> riga.x.oggetto.let { i -> CardTesto(i, elenco.firstOrNull { it.id == i.id }) { apriTesto(i.id) } }
                    is Riga.Gruppo -> {
                        val aperto = riga.base in gruppiAperti
                        CardGruppo(
                            g = riga,
                            riepilogo = "${riga.parti.size} parti · durata ${tempo(riga.parti.sumOf { it.oggetto.durataMs })} · " +
                                dataBreve(riga.data),
                            aperto = aperto,
                            tocca = { gruppiAperti = if (aperto) gruppiAperti - riga.base else gruppiAperti + riga.base },
                            azioni = {},
                            parte = { i -> CardTesto(i, elenco.firstOrNull { it.id == i.id }) { apriTesto(i.id) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Sezione(t: String) {
    Text(
        t,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp),
    )
}

/** Card con titolo, righe sotto e il menu ⋮ (Rinomina / Elimina) */
@Composable
private fun CardConMenu(
    titolo: String,
    righe: @Composable () -> Unit,
    apri: () -> Unit,
    rinomina: () -> Unit,
    elimina: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(onClick = apri).padding(start = 14.dp, top = 10.dp, bottom = 12.dp)) {
            Column(Modifier.weight(1f).padding(top = 4.dp)) {
                Text(titolo, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                righe()
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Altro") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rinomina") }, onClick = {
                        menu = false
                        rinomina()
                    })
                    DropdownMenuItem(
                        text = { Text("Elimina", color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menu = false
                            elimina()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Riga(t: String, colore: Color = MaterialTheme.colorScheme.onSurfaceVariant, righe: Int = 1) {
    Text(t, style = MaterialTheme.typography.bodySmall, color = colore, maxLines = righe, overflow = TextOverflow.Ellipsis)
}

/** Testo di una registrazione: se l'audio c'è ancora, nome e cancellazione vanno insieme a lui (si sceglie) */
@Composable
private fun CardTesto(i: InfoTesto, r: Registrazione?, apri: () -> Unit) {
    val c = LocalContext.current
    var rinomina by remember { mutableStateOf(false) }
    var elimina by remember { mutableStateOf(false) }
    var uniti by remember { mutableStateOf<List<Unito>>(emptyList()) }
    CardConMenu(
        titolo = i.nome,
        righe = {
            Riga("${dataBreve(i.data)} · ${tempo(i.durataMs)}" + if (r == null) " · audio eliminato" else "")
            if (i.anteprima.isNotBlank()) Riga(i.anteprima, MaterialTheme.colorScheme.onSurface, 2)
        },
        apri = apri,
        rinomina = { rinomina = true },
        elimina = { elimina = true },
    )

    if (rinomina) {
        var nuovo by remember { mutableStateOf(i.nome) }
        AlertDialog(
            onDismissRequest = { rinomina = false },
            title = { Text("Rinomina") },
            text = {
                Column {
                    OutlinedTextField(
                        value = nuovo, onValueChange = { nuovo = it },
                        label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    if (r != null) {
                        Spacer(Modifier.height(6.dp))
                        Riga("Il testo ha lo stesso nome del suo audio: si rinominano tutti e due.", righe = 3)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    rinomina = false
                    val n = nuovo.trim().ifBlank { i.nome }
                    if (r == null) {
                        Trascrizioni.rinomina(c, i.id, n)
                    } else if (Libreria.rinomina(c, r, n) == null) {
                        Toast.makeText(c, "Non riesco a rinominare il file", Toast.LENGTH_LONG).show()
                    } else {
                        uniti = Unioni.conParte(i.id)
                    }
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { rinomina = false }) { Text("Annulla") } },
        )
    }
    ChiediRinominaUniti(uniti) { uniti = it }

    if (elimina) {
        if (r != null) {
            // Tre scelte: così non si elimina per sbaglio l'audio insieme al testo
            AlertDialog(
                onDismissRequest = { elimina = false },
                title = { Text("Eliminare il testo?") },
                text = {
                    Column {
                        Text("«${i.nome}» ha anche il suo audio. Cosa vuoi eliminare?")
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = {
                            elimina = false
                            Trascrizioni.elimina(c, i.id)
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("Solo il testo (tieni l'audio)", textAlign = TextAlign.Center)
                        }
                        OutlinedButton(onClick = {
                            elimina = false
                            if (!Libreria.elimina(c, r, ancheTesto = true)) {
                                Toast.makeText(c, "Non riesco a eliminare l'audio", Toast.LENGTH_LONG).show()
                            }
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("Testo e audio", color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { elimina = false }) { Text("Annulla") } },
            )
        } else {
            AlertDialog(
                onDismissRequest = { elimina = false },
                title = { Text("Eliminare il testo?") },
                text = { Text("«${i.nome}» verrà cancellato. L'audio era già stato eliminato.") },
                confirmButton = {
                    TextButton(onClick = {
                        elimina = false
                        Trascrizioni.elimina(c, i.id)
                    }) { Text("Elimina", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { elimina = false }) { Text("Annulla") } },
            )
        }
    }
}

/** Testo unito: nome suo; eliminarlo non tocca gli audio né i testi singoli */
@Composable
private fun CardUnito(u: Unito, attesa: Int, apri: () -> Unit) {
    val c = LocalContext.current
    var rinomina by remember { mutableStateOf(false) }
    var elimina by remember { mutableStateOf(false) }
    CardConMenu(
        titolo = u.nome,
        righe = {
            Riga("Testo unito · ${u.parti.size} registrazioni · ${dataBreve(u.data)}")
            when {
                attesa > 0 -> Riga("In attesa di $attesa trascrizion${if (attesa == 1) "e" else "i"}", MaterialTheme.colorScheme.primary)
                u.mancanti > 0 -> Riga("${u.mancanti} non trascritt${if (u.mancanti == 1) "a" else "e"}", MaterialTheme.colorScheme.error)
            }
            if (u.anteprima.isNotBlank()) Riga(u.anteprima, MaterialTheme.colorScheme.onSurface, 2)
        },
        apri = apri,
        rinomina = { rinomina = true },
        elimina = { elimina = true },
    )
    if (rinomina) {
        var nuovo by remember { mutableStateOf(u.nome) }
        AlertDialog(
            onDismissRequest = { rinomina = false },
            title = { Text("Rinomina il testo unito") },
            text = {
                OutlinedTextField(
                    value = nuovo, onValueChange = { nuovo = it },
                    label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    rinomina = false
                    Unioni.rinomina(c, u.id, nuovo.trim().ifBlank { u.nome })
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { rinomina = false }) { Text("Annulla") } },
        )
    }
    if (elimina) {
        AlertDialog(
            onDismissRequest = { elimina = false },
            title = { Text("Eliminare il testo unito?") },
            text = { Text("«${u.nome}» verrà cancellato. Gli audio e i testi delle singole registrazioni restano.") },
            confirmButton = {
                TextButton(onClick = {
                    elimina = false
                    Unioni.elimina(c, u.id)
                }) { Text("Elimina", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { elimina = false }) { Text("Annulla") } },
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
    var soloCarica by remember { mutableStateOf(Prefs.soloInCarica(c)) }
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
        "Trascrivi solo quando è in carica",
        "Le registrazioni da trascrivere aspettano che metti il telefono in carica (anche ad app chiusa). " +
            "Se ti serve prima, c'è sempre il tasto «Trascrivi adesso».",
        soloCarica,
    ) {
        soloCarica = it
        Prefs.setSoloInCarica(c, it)
        // Spento: quelle che aspettavano partono subito
        if (!it) Lavoratore.avvia(c)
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
