package it.zimu96.recordingtranscription

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {

    companion object {
        /** Tasto "Ferma e salva" della notifica: apre l'app e ferma la registrazione */
        const val AZIONE_FERMA = "it.zimu96.recordingtranscription.FERMA_DALLA_NOTIFICA"
        /** Il widget chiede di aprire la scheda «Testi» */
        const val AZIONE_TESTI = "it.zimu96.recordingtranscription.APRI_TESTI"
        /** Richiesta arrivata dal widget, letta dalla schermata principale */
        val apriTesti = androidx.compose.runtime.mutableStateOf(false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        FormatoPredefinito.corrente = Prefs.formatoTesto(this)
        Libreria.carica(this)
        Trascrizioni.carica(this)
        Unioni.carica(this)
        Sessione.carica(this)
        Carica.ascolta(this)
        gestisci(intent)
        setContent { Tema { App() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        gestisci(intent)
    }

    override fun onResume() {
        super.onResume()
        Registratore.controllaRecupero(this)
        Carica.controlla(this)
        Modello.aggiorna(this)
        // Trascrizioni rimaste in coda (app chiusa, o Android non aveva permesso di partire)
        Lavoratore.avvia(this)
        Unioni.aggiorna(this)
        val app = applicationContext
        Thread { Libreria.verifica(app) }.start()
    }

    private fun gestisci(i: Intent?) {
        if (i?.action == AZIONE_TESTI) {
            apriTesti.value = true
            setIntent(Intent(this, MainActivity::class.java))
        }
        if (i?.action == AZIONE_FERMA) {
            RecorderService.comando(this, RecorderService.FERMA)
            // Così ruotando lo schermo non viene rimandato
            setIntent(Intent(this, MainActivity::class.java))
        }
    }
}
