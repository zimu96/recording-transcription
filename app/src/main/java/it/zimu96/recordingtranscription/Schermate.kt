package it.zimu96.recordingtranscription

import android.Manifest
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.sqrt

private val Rosso = Color(0xFFD32F2F)

/** Colori: rosso per il registratore, grigi neutri (niente sfumature lilla di Material) */
@Composable
fun Tema(content: @Composable () -> Unit) {
    val schema = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = Color(0xFFEF5350), onPrimary = Color.White,
            primaryContainer = Color(0xFF5C1B1B), onPrimaryContainer = Color(0xFFFFDAD6),
            secondary = Color(0xFFBDBDBD), onSecondary = Color.Black,
            secondaryContainer = Color(0xFF3A3A3A), onSecondaryContainer = Color.White,
            background = Color(0xFF121212), onBackground = Color(0xFFEEEEEE),
            surface = Color(0xFF121212), onSurface = Color(0xFFEEEEEE),
            surfaceVariant = Color(0xFF2A2A2A), onSurfaceVariant = Color(0xFFBDBDBD),
            surfaceTint = Color(0xFF9E9E9E),
            surfaceContainerLowest = Color(0xFF0D0D0D), surfaceContainerLow = Color(0xFF1A1A1A),
            surfaceContainer = Color(0xFF1F1F1F), surfaceContainerHigh = Color(0xFF292929),
            surfaceContainerHighest = Color(0xFF333333),
            outline = Color(0xFF6E6E6E), outlineVariant = Color(0xFF3A3A3A),
            error = Color(0xFFFF8A80),
        )
    } else {
        lightColorScheme(
            primary = Rosso, onPrimary = Color.White,
            primaryContainer = Color(0xFFFFDAD6), onPrimaryContainer = Color(0xFF410002),
            secondary = Color(0xFF616161), onSecondary = Color.White,
            secondaryContainer = Color(0xFFE0E0E0), onSecondaryContainer = Color.Black,
            background = Color(0xFFFAFAFA), onBackground = Color(0xFF1C1C1C),
            surface = Color(0xFFFAFAFA), onSurface = Color(0xFF1C1C1C),
            surfaceVariant = Color(0xFFEEEEEE), onSurfaceVariant = Color(0xFF5F5F5F),
            surfaceTint = Color(0xFF9E9E9E),
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF5F5F5),
            surfaceContainer = Color(0xFFEEEEEE), surfaceContainerHigh = Color(0xFFE8E8E8),
            surfaceContainerHighest = Color(0xFFE0E0E0),
            outline = Color(0xFF9E9E9E), outlineVariant = Color(0xFFDDDDDD),
        )
    }
    MaterialTheme(colorScheme = schema, content = content)
}

@Composable
fun App() {
    val c = LocalContext.current
    var impostazioni by rememberSaveable { mutableStateOf(false) }
    var testoDi by rememberSaveable { mutableStateOf<String?>(null) }
    var unitoDi by rememberSaveable { mutableStateOf<String?>(null) }
    var scheda by rememberSaveable { mutableIntStateOf(0) }
    // Dal widget: «Testi» apre direttamente la scheda dei testi
    LaunchedEffect(MainActivity.apriTesti.value) {
        if (MainActivity.apriTesti.value) {
            scheda = 1
            MainActivity.apriTesti.value = false
        }
    }
    val idTesto = testoDi
    val idUnito = unitoDi
    when {
        impostazioni -> {
            BackHandler { impostazioni = false }
            Impostazioni(indietro = { impostazioni = false })
        }
        idTesto != null -> {
            BackHandler { testoDi = null }
            SchermataTesto(idTesto, indietro = { testoDi = null })
        }
        idUnito != null -> {
            BackHandler { unitoDi = null }
            SchermataUnito(idUnito, indietro = { unitoDi = null })
        }
        else -> Home(
            scheda = scheda,
            cambiaScheda = { scheda = it },
            apriImpostazioni = { impostazioni = true },
            apriTesto = { testoDi = it },
            apriUnito = { unitoDi = it },
        )
    }

    val daSalvare by Registratore.daSalvare.collectAsStateWithLifecycle()
    // Con "Chiedi alla fine" spento salva subito con i valori predefiniti
    LaunchedEffect(daSalvare) {
        val wav = daSalvare ?: return@LaunchedEffect
        if (!Registratore.recuperata.value && !Prefs.chiediAllaFine(c)) {
            Salvataggio.salva(
                c, wav, nomePredefinito(InCorso.inizio(c)), preset(Prefs.presetId(c)), Prefs.cartella(c),
                Prefs.trascriviDopo(c),
            )
        }
    }
    daSalvare?.let { DialogoSalva(it) }
    val fineParti by Sessione.daChiudere.collectAsStateWithLifecycle()
    if (fineParti) DialogoFineParti()
}

/** Schermata principale: in alto le schede Registrazioni / Testi, in basso il tasto per registrare */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home(
    scheda: Int,
    cambiaScheda: (Int) -> Unit,
    apriImpostazioni: () -> Unit,
    apriTesto: (String) -> Unit,
    apriUnito: (String) -> Unit,
) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val elenco by Libreria.elenco.collectAsStateWithLifecycle()
    val info by Registratore.info.collectAsStateWithLifecycle()
    val av by Salvataggio.avanzamento.collectAsStateWithLifecycle()
    val errore by Registratore.messaggio.collectAsStateWithLifecycle()
    val testi by Trascrizioni.testi.collectAsStateWithLifecycle()
    val coda by Trascrizioni.coda.collectAsStateWithLifecycle()
    val lavoro by Trascrizioni.lavoro.collectAsStateWithLifecycle()
    val modello by Modello.stato.collectAsStateWithLifecycle()
    val vivo by Trascrizioni.dalVivo.collectAsStateWithLifecycle()
    val errori by Trascrizioni.errori.collectAsStateWithLifecycle()
    val unioni by Unioni.elenco.collectAsStateWithLifecycle()
    val subito by Trascrizioni.subito.collectAsStateWithLifecycle()
    val inCarica by Carica.inCarica.collectAsStateWithLifecycle()
    val conversioni by Conversione.inCorso.collectAsStateWithLifecycle()
    var soloInCarica by remember { mutableStateOf(Prefs.soloInCarica(c)) }
    var pocoSpazio by remember { mutableStateOf<Long?>(null) }
    var aperta by rememberSaveable { mutableStateOf<String?>(null) }
    var chiediPer by remember { mutableStateOf<String?>(null) }
    // Registrazioni scelte per unire i testi (si entra tenendo premuta una registrazione)
    var selezione by remember { mutableStateOf(listOf<String>()) }
    var unisci by remember { mutableStateOf(false) }
    var batteriaOk by remember { mutableStateOf(batteriaLibera(c)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        batteriaOk = batteriaLibera(c)
        soloInCarica = Prefs.soloInCarica(c)
    }
    val snack = remember { SnackbarHostState() }
    BackHandler(enabled = selezione.isNotEmpty()) { selezione = emptyList() }
    // Con «solo in carica» acceso e il telefono staccato: quelle in coda aspettano (tranne le «adesso»)
    val attesaCarica = if (soloInCarica && !inCarica) coda.filter { it !in subito && it != lavoro?.id } else emptyList()

    LaunchedEffect(av.messaggio) {
        av.messaggio?.let {
            snack.showSnackbar(it)
            Salvataggio.messaggioLetto()
        }
    }
    LaunchedEffect(errore) {
        errore?.let {
            snack.showSnackbar(it)
            Registratore.messaggio.value = null
        }
    }

    // Prima di partire guardo lo spazio: se è poco lo dico (con meno di un minuto non parto)
    val partiSeCeSpazio: () -> Unit = {
        val min = Spazio.minuti(c)
        when {
            min < 1 -> scope.launch { snack.showSnackbar("Spazio finito: libera spazio sul telefono per registrare") }
            min < 60 -> pocoSpazio = min
            else -> RecorderService.avvia(c)
        }
    }
    val permessi = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (haPermesso(c, Manifest.permission.RECORD_AUDIO)) partiSeCeSpazio()
        else scope.launch { snack.showSnackbar("Senza il permesso del microfono non posso registrare") }
    }
    val registra: () -> Unit = {
        val servono = buildList {
            if (!haPermesso(c, Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33 && !haPermesso(c, Manifest.permission.POST_NOTIFICATIONS)) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (servono.isEmpty()) partiSeCeSpazio() else permessi.launch(servono.toTypedArray())
    }

    val raggruppa = remember { Prefs.raggruppa(c) }
    val separa = remember { Prefs.separaParti(c) }
    val righe = remember(elenco, raggruppa, separa) {
        costruisciRighe(elenco.map { Elemento(it, it.id, it.nome, it.data) }, raggruppa, separa)
    }
    var gruppiAperti by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var uniscoGruppo by remember { mutableStateOf<Pair<String, List<Registrazione>>?>(null) }
    val unioneAudio by UnioneAudio.inCorso.collectAsStateWithLifecycle()

    val voceDi: @Composable (Registrazione) -> Unit = { r ->
        val lv = lavoro
        val conv = conversioni[r.id]
        val statoTesto = when {
            conv != null -> "Converto… ${(conv * 100).toInt()}%"
            lv != null && lv.id == r.id -> "Trascrivo… ${(lv.progresso * 100).toInt()}%"
            r.id in attesaCarica -> "In attesa della carica per la trascrizione"
            r.id in coda -> "In coda per la trascrizione"
            else -> null
        }
        val selezionando = selezione.isNotEmpty()
        Voce(
            r = r,
            aperta = aperta == r.id && !selezionando,
            selezionando = selezionando,
            selezionata = r.id in selezione,
            haTesto = r.id in testi,
            statoTesto = statoTesto,
            attesaCarica = r.id in attesaCarica,
            occupata = conv != null || (lv != null && lv.id == r.id),
            errore = errori[r.id],
            modelloPronto = modello is Modello.Stato.Pronto,
            tocca = {
                if (selezionando) {
                    selezione = if (r.id in selezione) selezione - r.id else selezione + r.id
                } else {
                    aperta = if (aperta == r.id) null else r.id
                }
            },
            tieniPremuto = { if (r.id !in selezione) selezione = selezione + r.id },
            apriTesto = { apriTesto(r.id) },
            // Premuto apposta: parte subito anche se il telefono non è in carica
            trascrivi = { if (Prefs.chiediFormato(c)) chiediPer = r.id else Trascrizioni.accoda(c, r.id, adesso = true) },
            apriImpostazioni = apriImpostazioni,
        )
    
    }

    Scaffold(
        topBar = {
            Column {
                if (selezione.isEmpty()) {
                    TopAppBar(
                        title = { Text("Recording Transcription") },
                        actions = {
                            IconButton(onClick = apriImpostazioni) {
                                Icon(Icons.Filled.Settings, contentDescription = "Impostazioni")
                            }
                        },
                    )
                } else {
                    TopAppBar(
                        title = { Text("${selezione.size} selezionate") },
                        navigationIcon = {
                            IconButton(onClick = { selezione = emptyList() }) {
                                Icon(Icons.Filled.Close, contentDescription = "Annulla la selezione")
                            }
                        },
                        actions = {
                            TextButton(onClick = { unisci = true }, enabled = selezione.size >= 2) {
                                Text("Unisci testi")
                            }
                        },
                    )
                }
                TabRow(selectedTabIndex = scheda) {
                    Tab(
                        selected = scheda == 0,
                        onClick = {
                            selezione = emptyList()
                            cambiaScheda(0)
                        },
                        text = { Text("Registrazioni", maxLines = 1) },
                    )
                    Tab(
                        selected = scheda == 1,
                        onClick = {
                            selezione = emptyList()
                            cambiaScheda(1)
                        },
                        text = { Text("Testi", maxLines = 1) },
                    )
                }
            }
        },
        bottomBar = { BarraRegistrazione(info, registra) },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        if (scheda == 1) ListaTesti(pad, apriTesto, apriUnito) else LazyColumn(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!batteriaOk) item { AvvisoBatteria(c) }
            if (attesaCarica.isNotEmpty()) {
                item { AvvisoCarica(attesaCarica.size) { Trascrizioni.trascriviAdesso(c, attesaCarica) } }
            }
            val registrando = info.stato != Registratore.Stato.FERMO
            if (registrando && (vivo.isNotEmpty() || (Prefs.dalVivo(c) && modello is Modello.Stato.Pronto))) {
                item { CardDalVivo(vivo) }
            }
            if (elenco.isEmpty()) {
                item {
                    Text(
                        "Nessuna registrazione.\nPremi il pulsante rosso qui sotto per iniziare.",
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (elenco.size >= 2 && unioni.isEmpty() && selezione.isEmpty()) {
                item {
                    Text(
                        "Per unire i testi di più registrazioni tienine premuta una e scegli le altre.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            items(righe, key = { it.chiave }) { riga ->
                when (riga) {
                    is Riga.Titolo -> TitoloData(riga)
                    is Riga.Sezione -> TitoloSezione(riga)
                    is Riga.Singola -> voceDi(riga.x.oggetto)
                    is Riga.Gruppo -> {
                        val aperto = riga.base in gruppiAperti
                        val unendo = unioneAudio[riga.base]
                        CardGruppo(
                            g = riga,
                            riepilogo = "${riga.parti.size} parti · durata ${tempo(riga.parti.sumOf { it.oggetto.durataMs })} · " +
                                dataBreve(riga.data),
                            aperto = aperto,
                            tocca = { gruppiAperti = if (aperto) gruppiAperti - riga.base else gruppiAperti + riga.base },
                            azioni = {
                                if (unendo != null) {
                                    Text(
                                        "Unisco l'audio… ${(unendo * 100).toInt()}%",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(start = 6.dp),
                                    )
                                } else {
                                    TextButton(onClick = { uniscoGruppo = riga.base to riga.parti.map { it.oggetto } }) {
                                        Text("Unisci l'audio in un file solo")
                                    }
                                }
                            },
                            parte = { voceDi(it) },
                        )
                    }
                }
            }
        }
    }

    pocoSpazio?.let { min ->
        AlertDialog(
            onDismissRequest = { pocoSpazio = null },
            title = { Text("Poco spazio") },
            text = {
                Text(
                    "Sul telefono c'è spazio per circa $min minuti di registrazione. " +
                        "Se finisce, la registrazione si ferma da sola e quello registrato viene salvato."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pocoSpazio = null
                    RecorderService.avvia(c)
                }) { Text("Registra lo stesso") }
            },
            dismissButton = { TextButton(onClick = { pocoSpazio = null }) { Text("Annulla") } },
        )
    }

    uniscoGruppo?.let { (base, parti) ->
        DialogoUnisciAudio(base, parti) { uniscoGruppo = null }
    }

    chiediPer?.let { rid ->
        DialogoFormato("Come vuoi il testo?", Prefs.formatoTesto(c), "Trascrivi", { chiediPer = null }) { f ->
            Prefs.setFormatoDi(c, rid, f)
            Trascrizioni.accoda(c, rid, adesso = true)
            chiediPer = null
        }
    }

    if (unisci) {
        DialogoUnisci(
            ids = selezione,
            modelloPronto = modello is Modello.Stato.Pronto,
            chiudi = { unisci = false },
            fatto = {
                unisci = false
                selezione = emptyList()
                cambiaScheda(1)
            },
        )
    }
}

/** Nome del testo unito; quelle non ancora trascritte vengono trascritte prima */
@Composable
fun DialogoUnisci(ids: List<String>, modelloPronto: Boolean, chiudi: () -> Unit, fatto: () -> Unit) {
    val c = LocalContext.current
    val predefinito = remember { "Testo unito " + nomePredefinito(System.currentTimeMillis()) }
    var nome by remember { mutableStateOf(predefinito) }
    val daTrascrivere = remember(ids) {
        ids.filter { it !in Trascrizioni.testi.value && !Unioni.inAttesa(it) }
    }
    val possibile = daTrascrivere.isEmpty() || modelloPronto
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Unisci i testi") },
        text = {
            Column {
                Text("${ids.size} registrazioni, messe in ordine di ora, in un testo solo con un nome suo.")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = nome, onValueChange = { nome = it },
                    label = { Text("Nome del testo unito") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                if (daTrascrivere.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (possibile) {
                            "${daTrascrivere.size} non sono ancora trascritte: le trascrivo prima, " +
                                "poi il testo unito si completa da solo."
                        } else {
                            "${daTrascrivere.size} non sono ancora trascritte: per unirle scarica prima il modello " +
                                "(Impostazioni › Trascrizione)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (possibile) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = possibile, onClick = {
                // Prima in coda, poi il testo unito: così sa che deve aspettarle
                daTrascrivere.forEach { Trascrizioni.accoda(c, it) }
                Unioni.crea(c, nome.trim().ifBlank { predefinito }, ids)
                fatto()
            }) { Text("Unisci") }
        },
        dismissButton = { TextButton(onClick = chiudi) { Text("Annulla") } },
    )
}

@Composable
fun AvvisoBatteria(c: Context, trascrizione: Boolean = false) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(if (trascrizione) "Trascrizione a schermo spento" else "Registrare a schermo spento", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                if (trascrizione)
                    "Android può chiudere l'app per risparmiare batteria e fermare la trascrizione. Togli il limite; " +
                        "su Realme apri anche «Impostazioni dell'app» › Consumo batteria e consenti l'attività in background."
                else
                    "Android può chiudere l'app per risparmiare batteria e fermare la registrazione. " +
                        "Togli il limite: l'app consuma solo mentre registra o salva.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row {
                TextButton(onClick = { chiediBatteriaLibera(c) }) { Text("Togli il limite") }
                if (trascrizione) TextButton(onClick = { apriImpostazioniApp(c) }) { Text("Impostazioni dell'app") }
            }
        }
    }
}

/** Scelta della modalità: evidenziata quella attiva */
@Composable
private fun ChipModo(testo: String, scelto: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (scelto) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        border = BorderStroke(
            1.dp, if (scelto) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (scelto) {
                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(
                testo,
                style = MaterialTheme.typography.labelLarge,
                color = if (scelto) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

/**
 * In basso: da fermo il tasto rosso con ai lati le due modalità (Normale / A parti);
 * mentre registra tempo, livello e tasti (con «A parti» anche «Nuova parte»). La modalità si cambia anche durante.
 */
@Composable
fun BarraRegistrazione(info: Registratore.Info, registra: () -> Unit) {
    val c = LocalContext.current
    var scelto by remember { mutableStateOf(Prefs.modo(c)) }
    val modoAttivo by Sessione.modo.collectAsStateWithLifecycle()
    val tagli by Sessione.tagli.collectAsStateWithLifecycle()
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 14.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (info.stato == Registratore.Stato.FERMO) {
                val parti = scelto == MODO_PARTI
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        ChipModo("Normale", !parti) {
                            scelto = MODO_NORMALE
                            Prefs.setModo(c, MODO_NORMALE)
                        }
                    }
                    Surface(onClick = registra, shape = CircleShape, color = Rosso, modifier = Modifier.size(72.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painterResource(R.drawable.ic_mic),
                                contentDescription = if (parti) "Registra a parti" else "Registra",
                                tint = Color.White, modifier = Modifier.size(34.dp),
                            )
                        }
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        ChipModo("A parti", parti) {
                            scelto = MODO_PARTI
                            Prefs.setModo(c, MODO_PARTI)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(if (parti) "Registra a parti" else "Registra", style = MaterialTheme.typography.labelLarge)
                Text(
                    if (parti) "Congressi, riunioni: un file per ogni parte" else "Un file solo",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val pausa = info.stato == Registratore.Stato.PAUSA
                val parti = modoAttivo == MODO_PARTI
                // Se hai fatto partire la modalità sbagliata la cambi qui, senza fermarti
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChipModo("Normale", !parti) {
                        scelto = MODO_NORMALE
                        RecorderService.cambiaModo(c, MODO_NORMALE)
                    }
                    ChipModo("A parti", parti) {
                        scelto = MODO_PARTI
                        RecorderService.cambiaModo(c, MODO_PARTI)
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (parti || tagli > 0) {
                    Text("Parte ${info.parte}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                Text(tempo(info.ms), style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(6.dp))
                if (pausa) {
                    Text("In pausa", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LinearProgressIndicator(
                        progress = { sqrt(info.livello).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(0.6f).height(6.dp),
                        color = Rosso,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
                info.spazioMin?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Spazio per ancora circa $it min",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(12.dp))
                val stretto = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            RecorderService.comando(c, if (pausa) RecorderService.RIPRENDI else RecorderService.PAUSA)
                        },
                        contentPadding = stretto,
                    ) {
                        Icon(
                            painterResource(if (pausa) R.drawable.ic_mic else R.drawable.ic_pause),
                            contentDescription = null, modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (pausa) "Riprendi" else "Pausa")
                    }
                    if (parti) {
                        OutlinedButton(
                            onClick = { RecorderService.comando(c, RecorderService.NUOVA_PARTE) },
                            contentPadding = stretto,
                        ) { Text("Nuova parte") }
                    }
                    Button(
                        onClick = { RecorderService.comando(c, RecorderService.FERMA) },
                        colors = ButtonDefaults.buttonColors(containerColor = Rosso, contentColor = Color.White),
                        contentPadding = stretto,
                    ) {
                        Icon(painterResource(R.drawable.ic_stop), contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (parti || tagli > 0) "Fine" else "Ferma e salva")
                    }
                }
            }
        }
    }
}

/** Quelle da trascrivere aspettano che il telefono vada in carica; si può farle partire subito */
@Composable
fun AvvisoCarica(n: Int, adesso: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(
                if (n == 1) "1 registrazione aspetta la carica" else "$n registrazioni aspettano la carica",
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Le trascrivo quando metti il telefono in carica (opzione nelle Impostazioni).",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = adesso) { Text("Trascrivi adesso") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Voce(
    r: Registrazione,
    aperta: Boolean,
    selezionando: Boolean,
    selezionata: Boolean,
    haTesto: Boolean,
    statoTesto: String?,
    attesaCarica: Boolean,
    occupata: Boolean,
    errore: String?,
    modelloPronto: Boolean,
    tocca: () -> Unit,
    tieniPremuto: () -> Unit,
    apriTesto: () -> Unit,
    trascrivi: () -> Unit,
    apriImpostazioni: () -> Unit,
) {
    val c = LocalContext.current
    var rinomina by remember { mutableStateOf(false) }
    var elimina by remember { mutableStateOf(false) }
    var converti by remember { mutableStateOf(false) }
    var uniti by remember { mutableStateOf<List<Unito>>(emptyList()) }
    val colori = if (selezionata) {
        CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    } else CardDefaults.elevatedCardColors()
    ElevatedCard(Modifier.fillMaxWidth(), colors = colori) {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = tocca, onLongClick = tieniPremuto).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selezionando) {
                Checkbox(checked = selezionata, onCheckedChange = null)
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(r.nome, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    "${dataBreve(r.data)} · ${tempo(r.durataMs)} · ${Formatter.formatShortFileSize(c, r.byte)} · ${r.formato.uppercase()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val riga = statoTesto ?: when {
                    haTesto -> "Trascrizione pronta"
                    errore != null -> "Trascrizione non riuscita"
                    else -> null
                }
                if (riga != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        riga,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (errore != null && statoTesto == null && !haTesto) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        if (aperta) {
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 8.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        haTesto -> FilledTonalButton(onClick = apriTesto) { Text("Leggi il testo") }
                        attesaCarica -> OutlinedButton(onClick = trascrivi) { Text("Trascrivi adesso") }
                        statoTesto != null -> {}
                        modelloPronto && errore != null -> {
                            Text(
                                errore,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                            OutlinedButton(onClick = trascrivi) { Text("Riprova a trascrivere") }
                        }
                        modelloPronto -> OutlinedButton(onClick = trascrivi) { Text("Trascrivi in testo") }
                        else -> TextButton(onClick = apriImpostazioni) {
                            Text("Per trascrivere scarica il modello (Impostazioni)", textAlign = TextAlign.Center)
                        }
                    }
                }
                Lettore(r)
                Text(r.cartella, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                // Icona sopra e scritta sotto: quattro tasti larghi uguali, la scritta non va mai a capo
                Row(Modifier.fillMaxWidth()) {
                    TastoAzione(rememberVectorPainter(Icons.Filled.Share), "Condividi", Modifier.weight(1f)) {
                        Archivio.condividi(c, r)
                    }
                    TastoAzione(rememberVectorPainter(Icons.Filled.Edit), "Rinomina", Modifier.weight(1f), abilitato = !occupata) {
                        rinomina = true
                    }
                    TastoAzione(painterResource(R.drawable.ic_converti), "Converti", Modifier.weight(1f), abilitato = !occupata) {
                        converti = true
                    }
                    TastoAzione(
                        rememberVectorPainter(Icons.Filled.Delete), "Elimina", Modifier.weight(1f),
                        colore = MaterialTheme.colorScheme.error, abilitato = !occupata,
                    ) { elimina = true }
                }
            }
        }
    }

    if (rinomina) {
        var nuovo by remember { mutableStateOf(r.nome) }
        AlertDialog(
            onDismissRequest = { rinomina = false },
            title = { Text("Rinomina") },
            text = {
                Column {
                    OutlinedTextField(
                        value = nuovo, onValueChange = { nuovo = it },
                        label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    if (haTesto) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Anche il testo trascritto prende questo nome.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    rinomina = false
                    if (Libreria.rinomina(c, r, nuovo) == null) {
                        Toast.makeText(c, "Non riesco a rinominare il file", Toast.LENGTH_LONG).show()
                    } else {
                        uniti = Unioni.conParte(r.id)
                    }
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { rinomina = false }) { Text("Annulla") } },
        )
    }
    ChiediRinominaUniti(uniti) { uniti = it }
    if (converti) DialogoConverti(r, haTesto) { converti = false }
    if (elimina) {
        val esegui: (Boolean) -> Unit = { ancheTesto ->
            elimina = false
            if (!Libreria.elimina(c, r, ancheTesto)) {
                Toast.makeText(c, "Non riesco a eliminare il file", Toast.LENGTH_LONG).show()
            }
        }
        if (haTesto) {
            // Tre scelte: così non si elimina per sbaglio il testo insieme all'audio
            AlertDialog(
                onDismissRequest = { elimina = false },
                title = { Text("Eliminare la registrazione?") },
                text = {
                    Column {
                        Text("«${r.nome}» ha anche il testo trascritto. Cosa vuoi eliminare?")
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = { esegui(false) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Solo l'audio (tieni il testo)", textAlign = TextAlign.Center)
                        }
                        OutlinedButton(onClick = { esegui(true) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Audio e testo", color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { elimina = false }) { Text("Annulla") } },
            )
        } else {
            AlertDialog(
                onDismissRequest = { elimina = false },
                title = { Text("Eliminare la registrazione?") },
                text = { Text("«${r.nome}» verrà cancellata dal telefono.") },
                confirmButton = {
                    TextButton(onClick = { esegui(false) }) { Text("Elimina", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { elimina = false }) { Text("Annulla") } },
            )
        }
    }
}

/**
 * Dopo aver rinominato un audio che fa parte di testi uniti: per ognuno chiede se rinominare anche quello
 * (è una cosa separata, quindi con un nome suo).
 */
@Composable
fun ChiediRinominaUniti(lista: List<Unito>, aggiorna: (List<Unito>) -> Unit) {
    val c = LocalContext.current
    val u = lista.firstOrNull() ?: return
    var nome by remember(u.id) { mutableStateOf(u.nome) }
    AlertDialog(
        onDismissRequest = { aggiorna(lista.drop(1)) },
        title = { Text("Rinominare anche il testo unito?") },
        text = {
            Column {
                Text("Questa registrazione fa parte del testo unito «${u.nome}». Ha un nome suo: se vuoi, cambialo.")
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = nome, onValueChange = { nome = it },
                    label = { Text("Nome del testo unito") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Unioni.rinomina(c, u.id, nome.trim().ifBlank { u.nome })
                aggiorna(lista.drop(1))
            }) { Text("Rinomina") }
        },
        dismissButton = { TextButton(onClick = { aggiorna(lista.drop(1)) }) { Text("No, lascialo") } },
    )
}

/** «Converti»: formato nuovo con il peso stimato; si tiene solo il convertito o tutti e due */
@Composable
fun DialogoConverti(r: Registrazione, haTesto: Boolean, chiudi: () -> Unit) {
    val c = LocalContext.current
    var presetId by remember { mutableStateOf(if (r.formato.equals("ogg", true)) "email" else "whatsapp") }
    val p = preset(presetId)
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Converti") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "«${r.nome}»: adesso ${r.formato.uppercase()}, ${Formatter.formatShortFileSize(c, r.byte)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text("Nuovo formato", style = MaterialTheme.typography.titleSmall)
                PRESET.forEach { q ->
                    RigaPreset(q, q.id == presetId, "≈ " + Formatter.formatShortFileSize(c, q.pesoStimato(r.durataMs))) {
                        presetId = q.id
                    }
                }
                if (!haTesto && p.id == "mini") {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Se vuoi il testo, trascrivi prima di convertire: con «Piccolissimo» la trascrizione viene peggio.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = {
                    Conversione.avvia(c, r, p, tieniOriginale = false)
                    chiudi()
                }, modifier = Modifier.fillMaxWidth()) { Text("Tieni solo il convertito") }
                Text(
                    "L'originale viene eliminato; nome, testo e orari restano.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    Conversione.avvia(c, r, p, tieniOriginale = true)
                    chiudi()
                }, modifier = Modifier.fillMaxWidth()) { Text("Tieni tutti e due") }
                Text(
                    "Una copia nuova accanto all'originale: «${r.nome} (${p.nome})».",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = chiudi) { Text("Annulla") } },
    )
}

/** Fine della registrazione a parti: nome delle parti, trascrivere sì o no, unire i testi sì o no */
@Composable
fun DialogoFineParti() {
    val c = LocalContext.current
    val parti by Sessione.parti.collectAsStateWithLifecycle()
    val attesa by Sessione.inSalvataggio.collectAsStateWithLifecycle()
    val nonSalvate by Sessione.nonSalvate.collectAsStateWithLifecycle()
    val elenco by Libreria.elenco.collectAsStateWithLifecycle()
    val testi by Trascrizioni.testi.collectAsStateWithLifecycle()
    val modelloPronto = remember { Modello.pronto(c) }
    val soloCarica = remember { Prefs.soloInCarica(c) }
    var nome by rememberSaveable { mutableStateOf(Sessione.nomeBase()) }
    var trascrivi by rememberSaveable { mutableStateOf(Prefs.trascriviDopo(c)) }
    var formato by rememberSaveable { mutableStateOf(Prefs.formatoTesto(c).chiave) }
    var unisci by rememberSaveable { mutableStateOf(true) }
    var uniscoAudio by rememberSaveable { mutableStateOf(false) }
    var tieniParti by rememberSaveable { mutableStateOf(true) }
    var adesso by rememberSaveable { mutableStateOf(false) }
    val durata = parti.sumOf { id -> elenco.firstOrNull { it.id == id }?.durataMs ?: 0L }
    val senzaTesto = parti.count { it !in testi }
    val trascrivo = trascrivi && modelloPronto && senzaTesto > 0
    val possoUnire = parti.size >= 2 && (senzaTesto == 0 || trascrivo)

    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text("Fine della registrazione a parti") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "${parti.size} part${if (parti.size == 1) "e" else "i"} · durata ${tempo(durata)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (attesa > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text("Sto salvando ancora $attesa part${if (attesa == 1) "e" else "i"}…", style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (nonSalvate > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "$nonSalvate part${if (nonSalvate == 1) "e non salvata" else "i non salvate"} (spazio finito?). " +
                            "L'audio è al sicuro nell'app: libera spazio e riprova.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = { Sessione.riprova(c) }) { Text("Riprova") }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = nome, onValueChange = { nome = it },
                    label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Le parti si chiameranno «${nome.trim()} – parte 1», «… – parte 2»…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (senzaTesto > 0) {
                    Spacer(Modifier.height(10.dp))
                    if (modelloPronto) {
                        RigaInterruttore(
                            "Trascrivi le parti",
                            if (senzaTesto == parti.size) "Tutte in testo, una dopo l'altra" else "$senzaTesto ancora senza testo",
                            trascrivi,
                        ) { trascrivi = it }
                        if (trascrivi && Prefs.chiediFormato(c)) {
                            Spacer(Modifier.height(6.dp))
                            Text("Formato del testo", style = MaterialTheme.typography.titleSmall)
                            SceltaFormato(FormatoTesto.da(formato) ?: FormatoPredefinito.corrente) { formato = it.chiave }
                        }
                        if (trascrivi && soloCarica) {
                            Row(Modifier.fillMaxWidth().selectable(selected = !adesso) { adesso = false }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = !adesso, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Quando è in carica")
                            }
                            Row(Modifier.fillMaxWidth().selectable(selected = adesso) { adesso = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = adesso, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Adesso")
                            }
                        }
                    } else {
                        Text(
                            "Per avere il testo scarica prima il modello (Impostazioni › Trascrizione).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (parti.size >= 2) {
                    RigaInterruttore(
                        "Unisci i testi in uno solo",
                        if (possoUnire) "Un testo con tutte le parti in ordine, con questo nome (scheda «Testi»)"
                        else "Serve il testo delle parti: accendi «Trascrivi le parti»",
                        unisci && possoUnire,
                        abilitato = possoUnire,
                    ) { unisci = it }
                    RigaInterruttore(
                        "Unisci l'audio in un file solo",
                        "Un solo file audio con tutte le parti in ordine, nel formato predefinito (Impostazioni). Le parti si possono tenere o togliere.",
                        uniscoAudio,
                    ) { uniscoAudio = it }
                    if (uniscoAudio) {
                        RigaInterruttore(
                            "Tieni anche le parti",
                            if (tieniParti) "Le parti restano com'erano." else "Le parti separate vengono eliminate (i testi restano).",
                            tieniParti,
                        ) { tieniParti = it }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = attesa == 0, onClick = {
                val f = if (Prefs.chiediFormato(c)) FormatoTesto.da(formato) else null
                Sessione.concludi(c, nome, trascrivo, adesso, unisci && possoUnire, f, uniscoAudio && parti.size >= 2, tieniParti)
            }) { Text("Fatto") }
        },
    )
}

@Composable
fun Lettore(r: Registrazione) {
    val c = LocalContext.current
    var lettore by remember { mutableStateOf<MediaPlayer?>(null) }
    var suona by remember { mutableStateOf(false) }
    var pos by remember { mutableIntStateOf(0) }
    var durata by remember { mutableIntStateOf(r.durataMs.toInt().coerceAtLeast(1)) }
    var trascina by remember { mutableStateOf<Float?>(null) }
    var errore by remember { mutableStateOf(false) }

    DisposableEffect(r.uri) {
        val mp = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(c, Uri.parse(r.uri))
                prepare()
            }
        }.getOrNull()
        if (mp == null) {
            errore = true
        } else {
            durata = mp.duration.coerceAtLeast(1)
            mp.setOnCompletionListener {
                suona = false
                pos = 0
                it.seekTo(0)
            }
        }
        lettore = mp
        onDispose {
            mp?.release()
            lettore = null
        }
    }
    LaunchedEffect(suona) {
        while (suona) {
            lettore?.let { pos = it.currentPosition }
            delay(200)
        }
    }

    if (errore) {
        Text("Non riesco ad aprire il file", color = MaterialTheme.colorScheme.error)
        return
    }
    Slider(
        value = (trascina ?: pos.toFloat()).coerceIn(0f, durata.toFloat()),
        onValueChange = { trascina = it },
        onValueChangeFinished = {
            trascina?.let { v ->
                lettore?.seekTo(v.toInt())
                pos = v.toInt()
            }
            trascina = null
        },
        valueRange = 0f..durata.toFloat(),
    )
    Row(Modifier.fillMaxWidth()) {
        Text(tempo(trascina?.toLong() ?: pos.toLong()), style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.weight(1f))
        Text(tempo(durata.toLong()), style = MaterialTheme.typography.labelSmall)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = {
            lettore?.let {
                val p = (it.currentPosition - 10_000).coerceAtLeast(0)
                it.seekTo(p)
                pos = p
            }
        }) { Text("−10 s") }
        Spacer(Modifier.width(12.dp))
        FilledIconButton(
            onClick = {
                lettore?.let {
                    if (it.isPlaying) {
                        it.pause()
                        suona = false
                    } else {
                        it.start()
                        suona = true
                    }
                }
            },
            modifier = Modifier.size(52.dp),
        ) {
            Icon(
                painterResource(if (suona) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = if (suona) "Pausa" else "Ascolta",
            )
        }
        Spacer(Modifier.width(12.dp))
        TextButton(onClick = {
            lettore?.let {
                val p = (it.currentPosition + 10_000).coerceAtMost(durata)
                it.seekTo(p)
                pos = p
            }
        }) { Text("+10 s") }
    }
}

@Composable
fun RigaPreset(p: Preset, scelto: Boolean, peso: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = scelto, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = scelto, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(p.nome, style = MaterialTheme.typography.bodyLarge)
            Text(p.descrizione, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (peso != null) {
            Spacer(Modifier.width(6.dp))
            Text(peso, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Alla fine della registrazione: nome (data e ora), formato, cartella. Non si chiude toccando fuori. */
@Composable
fun DialogoSalva(wav: File) {
    val c = LocalContext.current
    val av by Salvataggio.avanzamento.collectAsStateWithLifecycle()
    val recuperata by Registratore.recuperata.collectAsStateWithLifecycle()
    val durata = remember(wav) { Wav.durataMs(wav) }
    var nome by rememberSaveable { mutableStateOf(nomePredefinito(InCorso.inizio(c))) }
    var presetId by rememberSaveable { mutableStateOf(Prefs.presetId(c)) }
    var cartella by rememberSaveable { mutableStateOf(Prefs.cartella(c)) }
    var trascrivi by rememberSaveable { mutableStateOf(Prefs.trascriviDopo(c)) }
    var formato by rememberSaveable { mutableStateOf(Prefs.formatoTesto(c).chiave) }
    val modelloPronto = remember { Modello.pronto(c) }
    val testoDalVivo = remember { DalVivo.inUso || InCorso.trascrizione(c).exists() }
    var conferma by remember { mutableStateOf(false) }
    val scegli = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
        if (u != null) {
            tieniPermesso(c, u)
            cartella = u.toString()
        }
    }

    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(if (recuperata) "Registrazione recuperata" else "Salva la registrazione") },
        text = {
            if (av.inCorso) {
                Column {
                    Text("Sto salvando… ${(av.progresso * 100).toInt()}%")
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { av.progresso }, modifier = Modifier.fillMaxWidth())
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (recuperata) {
                        Text(
                            "L'app era stata chiusa mentre registrava: ecco quello che era già stato registrato.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    Text("Durata: ${tempo(durata)}", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = nome, onValueChange = { nome = it },
                        label = { Text("Nome") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("Formato", style = MaterialTheme.typography.titleSmall)
                    PRESET.forEach { p ->
                        RigaPreset(p, p.id == presetId, "≈ " + Formatter.formatShortFileSize(c, p.pesoStimato(durata))) {
                            presetId = p.id
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Cartella", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(Archivio.nomeCartella(c, cartella), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { scegli.launch(null) }) { Text("Cambia") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Testo", style = MaterialTheme.typography.titleSmall)
                    when {
                        testoDalVivo -> Text(
                            "✓ Il testo fatto dal vivo viene salvato con la registrazione.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        modelloPronto -> RigaInterruttore(
                            "Trascrivi in testo",
                            "Dopo il salvataggio, in sottofondo. Puoi farlo anche più tardi col tasto «Trascrivi».",
                            trascrivi,
                        ) { trascrivi = it }
                        else -> Text(
                            "Per avere il testo scarica prima il modello (Impostazioni › Trascrizione).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // «Chiedi ogni volta»: in che formato scrivere il testo
                    if (Prefs.chiediFormato(c) && (testoDalVivo || (modelloPronto && trascrivi))) {
                        Spacer(Modifier.height(6.dp))
                        Text("Formato del testo", style = MaterialTheme.typography.titleSmall)
                        SceltaFormato(FormatoTesto.da(formato) ?: FormatoPredefinito.corrente) { formato = it.chiave }
                    }
                }
            }
        },
        confirmButton = {
            if (!av.inCorso) {
                TextButton(onClick = {
                    val f = if (Prefs.chiediFormato(c) && (testoDalVivo || trascrivi)) FormatoTesto.da(formato) else null
                    Salvataggio.salva(c, wav, nome, preset(presetId), cartella, trascrivi, f)
                }) { Text("Salva") }
            }
        },
        dismissButton = {
            if (!av.inCorso) {
                TextButton(onClick = { conferma = true }) {
                    Text("Elimina", color = MaterialTheme.colorScheme.error)
                }
            }
        },
    )
    if (conferma) {
        AlertDialog(
            onDismissRequest = { conferma = false },
            title = { Text("Eliminare la registrazione?") },
            text = { Text("Non verrà salvata e non si potrà recuperare.") },
            confirmButton = {
                TextButton(onClick = {
                    conferma = false
                    Salvataggio.scarta(c)
                }) { Text("Elimina", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { conferma = false }) { Text("Annulla") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Impostazioni(indietro: () -> Unit) {
    val c = LocalContext.current
    var cartella by remember { mutableStateOf(Prefs.cartella(c)) }
    var presetId by remember { mutableStateOf(Prefs.presetId(c)) }
    var chiedi by remember { mutableStateOf(Prefs.chiediAllaFine(c)) }
    var batteriaOk by remember { mutableStateOf(batteriaLibera(c)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { batteriaOk = batteriaLibera(c) }
    val scegli = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
        if (u != null) {
            tieniPermesso(c, u)
            Prefs.setCartella(c, u.toString())
            cartella = u.toString()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Impostazioni") },
                navigationIcon = {
                    IconButton(onClick = indietro) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Titolo("Dove salvare")
            Text(Archivio.nomeCartella(c, cartella), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { scegli.launch(null) }) { Text("Scegli cartella") }
            if (cartella != null) {
                TextButton(onClick = {
                    Prefs.setCartella(c, null)
                    cartella = null
                }) { Text("Torna alla cartella Recordings del telefono") }
            }

            Titolo("Formato predefinito")
            PRESET.forEach { p ->
                RigaPreset(p, p.id == presetId, null) {
                    presetId = p.id
                    Prefs.setPresetId(c, p.id)
                }
            }

            Titolo("Alla fine della registrazione")
            RigaInterruttore(
                "Chiedi nome, formato e cartella",
                "Se è spento salva subito con data e ora, nel formato e nella cartella scelti qui sopra.",
                chiedi,
            ) {
                chiedi = it
                Prefs.setChiediAllaFine(c, it)
            }

            SezioneTrascrizione()
            SezioneFormatoTesto()

            Titolo("Batteria e schermo spento")
            if (batteriaOk) {
                Text(
                    "✓ Android non chiude l'app per risparmiare batteria: la registrazione continua a schermo spento e anche chiudendo l'app dalle recenti.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    "Android può chiudere l'app per risparmiare batteria e fermare la registrazione a schermo spento.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(6.dp))
                Button(onClick = { chiediBatteriaLibera(c) }) { Text("Togli il limite di batteria") }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "L'app consuma batteria solo mentre registra o salva; il resto del tempo è ferma.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Su Realme controlla anche: Impostazioni dell'app › Utilizzo batteria › «Consenti attività in background».",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { apriImpostazioniApp(c) }) { Text("Apri le impostazioni dell'app") }

            SezioneAggiornamenti()

            Titolo("Informazioni")
            Text("Recording Transcription ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Tutto resta sul telefono, niente account. Internet serve solo per scaricare il modello di trascrizione " +
                    "e gli aggiornamenti. " +
                    "MP3 creato con LAME (licenza LGPL); trascrizione con sherpa-onnx (Apache 2.0) e Parakeet di NVIDIA (CC-BY-4.0).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun Titolo(t: String) {
    Spacer(Modifier.height(20.dp))
    Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(6.dp))
}
