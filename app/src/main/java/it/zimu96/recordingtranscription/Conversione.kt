package it.zimu96.recordingtranscription

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * «Converti»: una registrazione già salvata in un altro formato (per esempio più leggero per WhatsApp).
 * Tieni solo il convertito: stesso id, quindi nome, testo e orari restano collegati; l'originale viene eliminato.
 * Tieni tutti e due: una copia nuova accanto all'originale (il testo resta con l'originale).
 */
object Conversione {
    /** id della registrazione -> avanzamento (0..1) */
    val inCorso = MutableStateFlow<Map<String, Float>>(emptyMap())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun avvia(c: Context, r: Registrazione, p: Preset, tieniOriginale: Boolean) {
        val app = c.applicationContext
        synchronized(this) {
            if (r.id in inCorso.value) return
            inCorso.update { it + (r.id to 0f) }
        }
        scope.launch {
            val tmp = File(app.cacheDir, "converti-${r.id}.wav")
            var nuovoUri: Uri? = null
            try {
                // Serve spazio per il WAV di lavoro e per il file nuovo
                val serve = r.durataMs * Wav.SAMPLE_RATE * 2 / 1000 + p.pesoStimato(r.durataMs) + 20L * 1024 * 1024
                check(Spazio.libero(app) > serve) {
                    "non c'è abbastanza spazio (servono circa ${Formatter.formatShortFileSize(app, serve)})"
                }
                decodificaInWav(app, Uri.parse(r.uri), tmp) { f -> segna(r.id, f * 0.5f) }

                // Stesso formato dell'originale e «solo il convertito»: nome provvisorio, poi prende quello vero
                val provvisorio = !tieniOriginale && p.formato.ext.equals(r.formato, ignoreCase = true)
                val nome = when {
                    tieniOriginale -> "${r.nome} (${p.nome})"
                    provvisorio -> "${r.nome} (convertito)"
                    else -> r.nome
                }
                val (u, cartella) = Archivio.creaAccanto(app, r, Salvataggio.pulisciNome(nome) + "." + p.formato.ext)
                nuovoUri = u
                val out = app.contentResolver.openOutputStream(u, "w") ?: error("non riesco a scrivere il file")
                BufferedOutputStream(out, 1 shl 16).use { b ->
                    Converti.esegui(app, tmp, p, b) { f -> segna(r.id, 0.5f + f * 0.5f) }
                }
                Archivio.completa(app, u)
                val nomeVero = runCatching { Archivio.nomeVero(app, u) }.getOrNull()?.substringBeforeLast('.') ?: nome
                var n = Registrazione(
                    id = if (tieniOriginale) UUID.randomUUID().toString() else r.id,
                    nome = nomeVero,
                    uri = u.toString(),
                    formato = p.formato.ext,
                    durataMs = r.durataMs,
                    byte = Archivio.peso(app, u),
                    data = r.data,
                    cartella = cartella,
                    ancore = r.ancore,
                )
                if (tieniOriginale) {
                    Libreria.aggiungiDopo(app, r.id, n)
                } else {
                    val tolto = runCatching { Archivio.eliminaUri(app, Uri.parse(r.uri)) }.getOrDefault(false)
                    check(tolto) { "non riesco a eliminare il file originale" }
                    nuovoUri = null // da qui il file nuovo è l'unico: non va più tolto
                    if (provvisorio || n.nome != r.nome) n = runCatching { Archivio.rinomina(app, n, r.nome) }.getOrDefault(n)
                    Libreria.sostituisci(app, n)
                }
                Registratore.messaggio.value =
                    "Convertita: ${n.nome}.${n.formato} (${Formatter.formatShortFileSize(app, n.byte)})"
            } catch (e: Throwable) {
                nuovoUri?.let { u -> runCatching { Archivio.eliminaUri(app, u) } }
                Diario.scrivi(app, "conversione non riuscita: ${e.javaClass.simpleName}: ${e.message}")
                Registratore.messaggio.value = "Conversione non riuscita: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                tmp.delete()
                inCorso.update { it - r.id }
            }
        }
    }

    private var ultimo = -1

    private fun segna(id: String, f: Float) {
        val pc = (f * 100).toInt()
        if (pc == ultimo) return
        ultimo = pc
        inCorso.update { if (id in it) it + (id to f) else it }
    }

    /** Il file salvato torna WAV 48 kHz mono (il formato da cui convertono i codificatori dell'app) */
    internal fun decodificaInWav(c: Context, u: Uri, dest: File, progresso: (Float) -> Unit) {
        var srIn = 0
        var ric: Lineare? = null
        BufferedOutputStream(FileOutputStream(dest), 1 shl 16).use { out ->
            out.write(Wav.intestazione(0))
            Decodifica.leggi(c, u) { x, sr, p ->
                if (sr != srIn) {
                    srIn = sr
                    ric = if (sr == Wav.SAMPLE_RATE) null else Lineare(sr, Wav.SAMPLE_RATE)
                }
                val y = ric?.processa(x) ?: x
                val b = ByteArray(y.size * 2)
                for (i in y.indices) {
                    val v = (y[i] * 32767f).roundToInt().coerceIn(-32768, 32767)
                    b[2 * i] = v.toByte()
                    b[2 * i + 1] = (v shr 8).toByte()
                }
                out.write(b)
                progresso(p)
            }
        }
        Wav.sistema(dest)
    }

    /** Cambio di frequenza semplice (lineare): basta per la voce, e i file dell'app sono già quasi sempre a 48 kHz */
    private class Lineare(da: Int, a: Int) {
        private val passo = da.toDouble() / a
        private var pos = 1.0 // posizione nel blocco esteso [ultimo, x0, x1, …]
        private var ultimo = 0f

        fun processa(x: FloatArray): FloatArray {
            val n = x.size
            if (n == 0) return x
            val out = FloatArray(((n - pos) / passo).toInt().coerceAtLeast(0) + 2)
            var k = 0
            while (pos < n && k < out.size) {
                val i = floor(pos).toInt()
                val f = (pos - i).toFloat()
                val s0 = if (i == 0) ultimo else x[i - 1]
                val s1 = x[i]
                out[k++] = s0 + (s1 - s0) * f
                pos += passo
            }
            pos -= n
            ultimo = x[n - 1]
            return out.copyOf(k)
        }
    }
}
