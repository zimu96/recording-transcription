package it.zimu96.recordingtranscription

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * Unisce l'audio delle parti di una registrazione in un solo file, in qualunque formato siano le parti
 * (MP3, M4A, OGG, WAV): ogni parte viene decodificata, le parti si uniscono in ordine e il risultato
 * si salva nel formato scelto. Le parti si possono tenere o togliere (i testi restano).
 */
object UnioneAudio {
    /** nome del gruppo -> avanzamento (0..1) */
    val inCorso = MutableStateFlow<Map<String, Float>>(emptyMap())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun avvia(c: Context, base: String, ids: List<String>, p: Preset, tieniParti: Boolean) {
        val app = c.applicationContext
        synchronized(this) {
            if (base in inCorso.value) return
            inCorso.update { it + (base to 0f) }
        }
        scope.launch {
            val dir = File(app.cacheDir, "unisci-${System.nanoTime()}").apply { mkdirs() }
            try {
                val parti = ids.mapNotNull { id -> Libreria.elenco.value.firstOrNull { it.id == id } }.sortedBy { it.data }
                check(parti.size >= 2) { "servono almeno due parti" }
                val durata = parti.sumOf { it.durataMs }
                // Il WAV unico e quello di una parte stanno insieme per un po': serve spazio per tutti e due, più il file nuovo
                val serve = durata * Wav.SAMPLE_RATE * 2 / 1000 * 2 + p.pesoStimato(durata) + 20L * 1024 * 1024
                check(Spazio.libero(app) > serve) {
                    "non c'è abbastanza spazio (servono circa ${Formatter.formatShortFileSize(app, serve)})"
                }
                val unico = File(dir, "unico.wav")
                BufferedOutputStream(FileOutputStream(unico), 1 shl 16).use { out ->
                    out.write(Wav.intestazione(0))
                    parti.forEachIndexed { i, r ->
                        val t = File(dir, "p$i.wav")
                        Conversione.decodificaInWav(app, Uri.parse(r.uri), t) { f -> segna(base, (i + f) / parti.size * 0.6f) }
                        t.inputStream().use { inp ->
                            inp.skip(Wav.HEADER.toLong())
                            inp.copyTo(out, 1 shl 16)
                        }
                        t.delete()
                    }
                }
                Wav.sistema(unico)
                val nuova = Salvataggio.scrivi(app, unico, base, p, Prefs.cartella(app), parti.first().data, "") { f ->
                    segna(base, 0.6f + f * 0.4f)
                }
                var tenute = 0
                if (!tieniParti) {
                    for (r in parti) {
                        // Una parte che si sta ancora trascrivendo serve ancora: resta finché il testo non è pronto
                        val serveAncora = r.id in Trascrizioni.coda.value || Trascrizioni.lavoro.value?.id == r.id
                        if (serveAncora) tenute++ else Libreria.elimina(app, r, ancheTesto = false)
                    }
                }
                Registratore.messaggio.value = "Audio unito: «${nuova.nome}.${nuova.formato}»" +
                    if (tenute > 0) ". $tenute part${if (tenute == 1) "e resta" else "i restano"}: si stanno ancora trascrivendo." else ""
            } catch (e: Throwable) {
                Registratore.messaggio.value = "Unione dell'audio non riuscita: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                dir.deleteRecursively()
                inCorso.update { it - base }
            }
        }
    }

    private var ultimo = -1

    private fun segna(base: String, f: Float) {
        val pc = (f * 100).toInt()
        if (pc == ultimo) return
        ultimo = pc
        inCorso.update { if (base in it) it + (base to f) else it }
    }
}

/** Dal gruppo di parti: formato del file unico e se tenere anche le parti */
@Composable
fun DialogoUnisciAudio(base: String, parti: List<Registrazione>, chiudi: () -> Unit) {
    val c = LocalContext.current
    var presetId by remember { mutableStateOf(Prefs.presetId(c)) }
    var tieni by remember { mutableStateOf(true) }
    val durata = parti.sumOf { it.durataMs }
    AlertDialog(
        onDismissRequest = chiudi,
        title = { Text("Unisci l'audio") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "${parti.size} parti di «$base», durata ${tempo(durata)}: un solo file con le parti in ordine.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text("Formato del file unico", style = MaterialTheme.typography.titleSmall)
                PRESET.forEach { q ->
                    RigaPreset(q, q.id == presetId, "≈ " + Formatter.formatShortFileSize(c, q.pesoStimato(durata))) {
                        presetId = q.id
                    }
                }
                Spacer(Modifier.height(6.dp))
                RigaInterruttore(
                    "Tieni anche le parti",
                    if (tieni) "Le parti restano com'erano e il file unico si aggiunge."
                    else "Le parti separate vengono eliminate (i testi restano).",
                    tieni,
                ) { tieni = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                UnioneAudio.avvia(c, base, parti.map { it.id }, preset(presetId), tieni)
                chiudi()
            }) { Text("Unisci") }
        },
        dismissButton = { TextButton(onClick = chiudi) { Text("Annulla") } },
    )
}
