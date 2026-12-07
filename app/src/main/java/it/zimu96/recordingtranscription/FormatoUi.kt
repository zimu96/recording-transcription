package it.zimu96.recordingtranscription

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Le sei maniere di scrivere il testo, una sotto l'altra (tocca per sceglierne una) */
@Composable
fun SceltaFormato(scelto: FormatoTesto, cambia: (FormatoTesto) -> Unit) {
    FormatoTesto.entries.forEach { f ->
        Row(
            Modifier.fillMaxWidth().selectable(selected = f == scelto) { cambia(f) }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = f == scelto, onClick = null)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(f.titolo, style = MaterialTheme.typography.bodyLarge)
                Text(
                    f.descrizione,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Finestra con la scelta del formato; [scelto] riceve quello toccato quando si preme il tasto di conferma */
@Composable
fun DialogoFormato(
    titolo: String,
    iniziale: FormatoTesto,
    conferma: String,
    chiudi: () -> Unit,
    scelto: (FormatoTesto) -> Unit,
) {
    var f by remember { mutableStateOf(iniziale) }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text(titolo) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { SceltaFormato(f) { f = it } } },
        confirmButton = { TextButton(onClick = { scelto(f) }) { Text(conferma) } },
        dismissButton = { TextButton(onClick = chiudi) { Text("Annulla") } },
    )
}

/** Impostazioni: come si scrive il testo, e come si raggruppano le liste */
@Composable
fun SezioneFormatoTesto() {
    val c = LocalContext.current
    var f by remember { mutableStateOf(Prefs.formatoTesto(c)) }
    var chiedi by remember { mutableStateOf(Prefs.chiediFormato(c)) }
    var raggruppa by remember { mutableStateOf(Prefs.raggruppa(c)) }
    var separa by remember { mutableStateOf(Prefs.separaParti(c)) }

    Titolo("Come scrivere il testo")
    SceltaFormato(f) {
        f = it
        Prefs.setFormatoTesto(c, it)
    }
    RigaInterruttore(
        "Chiedi ogni volta",
        "Quando trascrivi ti chiede in che formato scrivere il testo. Lo puoi cambiare anche dopo, dal testo stesso.",
        chiedi,
    ) {
        chiedi = it
        Prefs.setChiediFormato(c, it)
    }

    Titolo("Elenchi: registrazioni e testi")
    Text("Raggruppa per data", style = MaterialTheme.typography.bodyLarge)
    Raggruppa.entries.forEach { r ->
        Row(
            Modifier.fillMaxWidth().selectable(selected = r == raggruppa) {
                raggruppa = r
                Prefs.setRaggruppa(c, r)
            }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = r == raggruppa, onClick = null)
            Spacer(Modifier.width(10.dp))
            Text(r.titolo)
        }
    }
    RigaInterruttore(
        "Separa normali e a parti",
        "Le registrazioni a parti (congressi, riunioni) in una sezione a parte, con le parti insieme in ordine.",
        separa,
    ) {
        separa = it
        Prefs.setSeparaParti(c, it)
    }
}
