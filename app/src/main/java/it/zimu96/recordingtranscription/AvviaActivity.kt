package it.zimu96.recordingtranscription

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity

/**
 * Scorciatoia «Registra» (tenendo premuta l'icona): avvia la registrazione senza aprire l'app.
 * Trasparente e si chiude subito: resta solo la notifica con Pausa / Ferma e salva.
 * Apre l'app solo se serve: permesso del microfono da dare, o una registrazione precedente ancora da salvare.
 */
class AvviaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val wav = InCorso.wav(this)
        when {
            RecorderService.attivo ->
                Toast.makeText(this, "Sto già registrando", Toast.LENGTH_SHORT).show()
            !haPermesso(this, Manifest.permission.RECORD_AUDIO) || (wav.exists() && wav.length() > Wav.HEADER) ->
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            else -> {
                RecorderService.avvia(this)
                Toast.makeText(this, "Registrazione avviata", Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }
}
