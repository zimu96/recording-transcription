package it.zimu96.recordingtranscription

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity

/**
 * Scorciatoie tenendo premuta l'icona: «Registra» (un file) e «Registra a parti» (congressi, riunioni).
 * Avviano la registrazione senza aprire l'app: trasparente, si chiude subito e resta solo la notifica.
 * Apre l'app solo se serve: permesso del microfono da dare, o una registrazione precedente ancora da salvare.
 */
class AvviaActivity : ComponentActivity() {
    companion object {
        const val REGISTRA_PARTI = "it.zimu96.recordingtranscription.REGISTRA_PARTI"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val modo = if (intent?.action == REGISTRA_PARTI) MODO_PARTI else MODO_NORMALE
        val wav = InCorso.wav(this)
        Sessione.carica(this)
        val minuti = Spazio.minuti(this)
        when {
            RecorderService.attivo ->
                Toast.makeText(this, "Sto già registrando", Toast.LENGTH_SHORT).show()
            !haPermesso(this, Manifest.permission.RECORD_AUDIO) ||
                (wav.exists() && wav.length() > Wav.HEADER) ||
                Sessione.tagli.value > 0 || Sessione.inAttesa() ->
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            minuti < 1 ->
                Toast.makeText(this, "Spazio finito: libera spazio sul telefono per registrare", Toast.LENGTH_LONG).show()
            else -> {
                RecorderService.avvia(this, modo)
                val testo = (if (modo == MODO_PARTI) "Registrazione a parti avviata" else "Registrazione avviata") +
                    if (minuti < 60) ". Attenzione: spazio per circa $minuti minuti" else ""
                Toast.makeText(this, testo, if (minuti < 60) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }
}
