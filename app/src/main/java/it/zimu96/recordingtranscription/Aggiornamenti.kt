package it.zimu96.recordingtranscription

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * «Cerca aggiornamenti»: guarda l'ultima versione pubblicata nelle Releases del repository (privato:
 * l'app usa una chiave di sola lettura messa dentro l'APK al momento della compilazione, mai nel codice),
 * la scarica e la installa SOPRA quella vecchia: registrazioni, testi e impostazioni restano.
 * Android chiede sempre conferma prima di installare.
 */
object Aggiornamenti {
    sealed interface Stato {
        data object Fermo : Stato
        data object Controllo : Stato
        data object Ultima : Stato
        data class Nuova(val versione: String, val codice: Int, val url: String, val byte: Long) : Stato
        data class Scarica(val progresso: Float) : Stato
        data object Installa : Stato
        data class Errore(val messaggio: String) : Stato
    }

    val stato = MutableStateFlow<Stato>(Stato.Fermo)

    val configurato: Boolean get() = BuildConfig.REPO_AGGIORNAMENTI.isNotEmpty()

    private val API = "https://api.github.com/repos/" + BuildConfig.REPO_AGGIORNAMENTI
    private const val NOME_APK = "recording-transcription.apk"

    private fun apri(url: String, accept: String, conChiave: Boolean): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "RecordingTranscription")
            if (conChiave && BuildConfig.TOKEN_AGGIORNAMENTI.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer ${BuildConfig.TOKEN_AGGIORNAMENTI}")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }
        }

    private fun spiega(codice: Int): String = when (codice) {
        401 -> "la chiave per gli aggiornamenti non è valida o è scaduta"
        403, 404 -> "la chiave per gli aggiornamenti non può leggere il repository"
        else -> "risposta di GitHub $codice"
    }

    fun controlla() {
        if (stato.value is Stato.Controllo || stato.value is Stato.Scarica) return
        stato.value = Stato.Controllo
        Thread {
            stato.value = try {
                val conn = apri("$API/releases/latest", "application/vnd.github+json", true)
                val codice = conn.responseCode
                if (codice == 404) {
                    Stato.Errore("nessuna versione pubblicata (o la chiave non può leggere il repository)")
                } else {
                    check(codice == 200) { spiega(codice) }
                    val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val nuovo = o.getString("tag_name").removePrefix("build-").toIntOrNull()
                        ?: error("versione pubblicata senza numero")
                    val assets = o.getJSONArray("assets")
                    val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                        .firstOrNull { it.getString("name") == NOME_APK } ?: error("nella versione pubblicata manca l'APK")
                    if (nuovo > BuildConfig.VERSION_CODE) {
                        Stato.Nuova(o.optString("name", "0.2.$nuovo"), nuovo, apk.getString("url"), apk.getLong("size"))
                    } else {
                        Stato.Ultima
                    }
                }
            } catch (e: Throwable) {
                Stato.Errore(e.message ?: "nessuna connessione")
            }
        }.start()
    }

    fun scaricaEInstalla(c: Context, n: Stato.Nuova) {
        val app = c.applicationContext
        stato.value = Stato.Scarica(0f)
        Thread {
            val f = File(app.cacheDir, "aggiornamento.apk")
            try {
                // GitHub risponde con un indirizzo provvisorio: lo apro senza la chiave
                var conn = apri(n.url, "application/octet-stream", true).apply { instanceFollowRedirects = false }
                var codice = conn.responseCode
                if (codice in 300..399) {
                    val dove = conn.getHeaderField("Location") ?: error("indirizzo di scaricamento mancante")
                    conn.disconnect()
                    conn = apri(dove, "application/octet-stream", false)
                    codice = conn.responseCode
                }
                check(codice == 200) { spiega(codice) }
                var letti = 0L
                conn.inputStream.use { inp ->
                    FileOutputStream(f).use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val k = inp.read(buf)
                            if (k < 0) break
                            out.write(buf, 0, k)
                            letti += k
                            stato.value = Stato.Scarica((letti.toFloat() / n.byte).coerceIn(0f, 1f))
                        }
                    }
                }
                check(f.length() == n.byte) { "scaricamento incompleto" }
                installa(app, f)
                stato.value = Stato.Installa
            } catch (e: Throwable) {
                f.delete()
                stato.value = Stato.Errore(e.message ?: e.javaClass.simpleName)
            }
        }.start()
    }

    /** Installazione sopra la versione vecchia (stessa firma): Android mostra la sua conferma */
    private fun installa(c: Context, f: File) {
        val pi = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("app.apk", 0, f.length()).use { out ->
                f.inputStream().use { it.copyTo(out, 1 shl 16) }
                s.fsync(out)
            }
            val esito = PendingIntent.getBroadcast(
                c, id, Intent(c, InstallaReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
            )
            s.commit(esito.intentSender)
        }
        f.delete()
    }
}

/** Risposta dell'installazione: apre la conferma di Android, o mostra l'errore */
class InstallaReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val conferma = if (Build.VERSION.SDK_INT >= 33) {
                    i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    i.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                conferma?.let { runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }
            PackageInstaller.STATUS_SUCCESS -> Aggiornamenti.stato.value = Aggiornamenti.Stato.Fermo
            PackageInstaller.STATUS_FAILURE_ABORTED -> Aggiornamenti.stato.value = Aggiornamenti.Stato.Fermo
            else -> Aggiornamenti.stato.value = Aggiornamenti.Stato.Errore(
                "installazione non riuscita: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "codice $s")
            )
        }
    }
}

@Composable
fun SezioneAggiornamenti() {
    val c = LocalContext.current
    val stato by Aggiornamenti.stato.collectAsStateWithLifecycle()
    val info by Registratore.info.collectAsStateWithLifecycle()
    val lavoro by Trascrizioni.lavoro.collectAsStateWithLifecycle()
    val av by Salvataggio.avanzamento.collectAsStateWithLifecycle()
    // Installare chiude l'app: non mentre registra, trascrive o salva
    val occupata = info.stato != Registratore.Stato.FERMO || lavoro != null || av.inCorso

    Titolo("Aggiornamenti")
    Text("Versione installata: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
    Text(
        "La versione nuova si installa sopra questa: registrazioni, testi e impostazioni restano.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    if (!Aggiornamenti.configurato) {
        Text(
            "Gli aggiornamenti dall'app non sono ancora attivi in questa versione.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    when (val s = stato) {
        Aggiornamenti.Stato.Controllo -> {
            Text("Controllo…", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Aggiornamenti.Stato.Ultima -> {
            Text("✓ Hai già l'ultima versione", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { Aggiornamenti.controlla() }) { Text("Controlla di nuovo") }
        }
        is Aggiornamenti.Stato.Nuova -> {
            Text(
                "C'è la versione ${s.versione} (${Formatter.formatShortFileSize(c, s.byte)})",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (occupata) {
                Text(
                    "Aspetta che finisca di registrare, trascrivere o salvare: installando l'app si chiude un momento.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(enabled = !occupata, onClick = {
                if (!c.packageManager.canRequestPackageInstalls()) {
                    // La prima volta Android chiede di permettere all'app di installare aggiornamenti
                    runCatching {
                        c.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))
                        )
                    }
                    Aggiornamenti.stato.value = Aggiornamenti.Stato.Errore(
                        "consenti «Installa app sconosciute» per Recording Transcription, poi torna qui e premi di nuovo"
                    )
                } else {
                    Aggiornamenti.scaricaEInstalla(c, s)
                }
            }) { Text("Scarica e installa") }
        }
        is Aggiornamenti.Stato.Scarica -> {
            Text("Scarico… ${(s.progresso * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(progress = { s.progresso }, modifier = Modifier.fillMaxWidth())
        }
        Aggiornamenti.Stato.Installa -> {
            Text("Conferma l'aggiornamento nella finestra di Android.", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { Aggiornamenti.controlla() }) { Text("Controlla di nuovo") }
        }
        is Aggiornamenti.Stato.Errore -> {
            Text(
                "Non riesco ad aggiornare: ${s.messaggio}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            OutlinedButton(onClick = { Aggiornamenti.controlla() }) { Text("Riprova") }
        }
        Aggiornamenti.Stato.Fermo -> Button(onClick = { Aggiornamenti.controlla() }) { Text("Cerca aggiornamenti") }
    }
}
