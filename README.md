# Recording Transcription

**English.** A voice recorder for Android (10 and newer) that also turns recordings into text, entirely on the phone.
No account, no cloud: the audio never leaves the device. Internet is needed only once, to download the speech model
(about 670 MB, NVIDIA Parakeet TDT 0.6B v3 int8, via sherpa-onnx).

- Records with the screen off, in the background, or from the notification; "In parts" mode for meetings.
- Offline transcription with punctuation (25 languages), optional live transcription, timestamps you can tap to play.
- Formats: MP3, M4A/AAC, OGG/Opus, WAV. Copy, share or save as .txt.
- Install: download `recording-transcription.apk` from the [latest release](https://github.com/zimu96/recording-transcription/releases/latest).
  Updates come from the same releases, from inside the app.
- License: MIT (see `LICENSE`).

**Italiano.** Registratore vocale per Android (dal 10 in su) che trasforma anche le registrazioni in testo, tutto sul telefono.
Nessun account, nessun cloud: l'audio non esce mai dal dispositivo. Internet serve solo una volta, per scaricare il modello.

---

Registratore vocale per Android (dal 10 in su) con trascrizione, tutto sul telefono: l'audio non esce mai,
niente account. Internet serve solo una volta, per scaricare il modello di trascrizione.

## Fase 1 — registratore
- Registra anche a schermo spento, con l'app in sottofondo e chiudendola dalle recenti
  (servizio in primo piano con notifica: tempo, Pausa / Riprendi, Ferma e salva).
- Se Android chiude l'app durante una registrazione, alla riapertura quello registrato viene recuperato.
- Alla fine: nome proposto con data e ora, scelta del formato e della cartella.
- Formati: MP3 (LAME), M4A/AAC, OGG/Opus, WAV, con profili pronti
  (WhatsApp e Telegram, Email sotto i 25 MB per un'ora, Piccolissimo…) e peso stimato.
- Elenco delle registrazioni con lettore, Condividi, Rinomina, Elimina.
- Impostazioni: cartella predefinita, formato predefinito, chiedere o no alla fine, batteria.

## Fase 2 — trascrizione (questa versione)
- Motore: [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 2.0.3 (Apache 2.0), scaricato dal workflow
  con impronta sha256 fissa (non sta nel repository).
- Modello: Parakeet TDT 0.6B v3 int8 di NVIDIA (CC-BY-4.0, 25 lingue, punteggiatura), ~672 MB,
  scaricato dall'app una volta sola e solo col Wi-Fi in `Android/data/it.zimu96.recordingtranscription/files/modello`.
  Silero VAD (0,6 MB) divide il parlato sulle pause.
- Dopo ogni registrazione (interruttore, acceso di partenza): servizio in sottofondo, una registrazione alla volta,
  dal WAV a piena qualità; poi il modello viene tolto dalla memoria.
- Dal vivo (interruttore, spento di partenza): il testo compare mentre si registra; alla fine è già pronto.
- Testo diviso in paragrafi quando c'è una pausa di almeno 1,5 s (o il paragrafo è lungo e la frase è finita).
- Schermata del testo: Copia, Condividi, Salva .txt (con il nome della registrazione), Trascrivi di nuovo.

## Testi, ora vera e testi uniti
- Due schede in alto: **Registrazioni** (audio) e **Testi** (testi delle registrazioni e testi uniti).
- Ogni paragrafo ha l'ora vera in cui è stato detto (ora di inizio + punti di ripresa dopo le pause,
  campo `ancore` "audioMs:oraMs;…"), anche nel .txt.
- Il testo porta con sé nome, data e durata (dentro `trascrizioni/<id>.json`): resta anche se si elimina solo l'audio.
  Eliminando si sceglie: solo l'audio, solo il testo, o tutti e due.
- Testi uniti: tieni premuta una registrazione, scegli le altre, «Unisci testi». Nome suo; le parti non ancora
  trascritte vengono trascritte prima e il testo si completa da solo (copia in `uniti/<id>.json`).
  Rinominando un audio che ne fa parte, l'app chiede se rinominare anche il testo unito.
- Scorciatoia: tenendo premuta l'icona, «Registra» parte subito senza aprire l'app (`AvviaActivity`).

## Registrare a parti, carica, spazio, Converti
- Due modalità, scelte ai lati del tasto rosso (l'app ricorda l'ultima) o dalle due scorciatoie dell'icona:
  **Normale** (un file) e **A parti** (congressi, riunioni). A parti: «Nuova parte» chiude il file e ne apre
  subito un altro senza perdere audio (`Sessione.kt`, parti in `filesDir/parti/` finché non sono salvate);
  «Fine» chiede nome, «Trascrivi le parti» e «Unisci i testi in uno solo». «Fine» senza «Nuova parte» =
  registrazione normale. La modalità si cambia anche mentre registri.
- Accanto all'ora vera di ogni paragrafo c'è il minuto nel file (anche nel .txt); toccandolo l'audio parte da lì.
- «Trascrivi solo quando è in carica» (spento di partenza): la coda aspetta il caricatore (`CaricaJob`,
  JobScheduler); «Trascrivi adesso» parte comunque.
- Spazio: avviso prima di registrare se c'è posto per meno di un'ora; durante, avviso sotto i 30 minuti e
  stop automatico (con salvataggio) quando non ci sarebbe più posto per salvare.
- «Converti»: altro formato con peso stimato; «Tieni solo il convertito» (stesso id: testo e orari restano)
  o «Tieni tutti e due».

## Formato del testo, elenchi raggruppati, unione dell'audio
- **Formato del testo** (Impostazioni › Come scrivere il testo): *Tutto di seguito* (un solo blocco, senza orari),
  *Paragrafi senza orari*, *Data e ora vera*, *Solo l'ora vera*, *Solo il minuto nella registrazione*, *Ora vera e minuto*
  (come prima). Si applica a schermo, a Copia, Condividi e .txt. Con **«Chiedi ogni volta»** il formato si sceglie al
  salvataggio, a «Trascrivi», a «Trascrivi le parti»; si può cambiare in qualunque momento dal testo stesso
  («Formato del testo»), anche per i testi uniti. La scelta è per testo; senza scelta vale il predefinito.
- **Elenchi** (Registrazioni e Testi): raggruppati per **giorno** (con mese e anno), **mese**, **anno** o per niente
  (Impostazioni › Elenchi). Interruttore **«Separa normali e a parti»**: le registrazioni a parti (congressi, riunioni)
  stanno in una sezione a parte, con le parti dello stesso nome insieme, in ordine, in una scheda che si apre.
  Le parti si riconoscono dal nome «Nome – parte N»: se una parte viene rinominata esce dal gruppo.
- **Unisci l'audio in un file solo**: alla fine di una registrazione a parti, oppure dalla scheda del gruppo. Funziona con
  parti in qualunque formato (MP3, M4A, OGG, WAV, anche mescolati): ogni parte è decodificata, le parti sono unite in
  ordine e il file unico si salva nel formato scelto. Le parti si tengono o si tolgono (i testi restano); una parte che
  si sta ancora trascrivendo resta finché il testo non è pronto.

## Aggiornamenti dall'app
- Ogni versione è una **Release** di questo repository (tag `build-<numero>`, con l'APK allegato).
- «Cerca aggiornamenti» (Impostazioni) legge l'ultima Release pubblica, senza token. Installa sopra la versione vecchia con
  PackageInstaller (Android chiede conferma): dati e impostazioni restano.

## Installazione
Scarica `recording-transcription.apk` dall'ultima [Release](https://github.com/zimu96/recording-transcription/releases/latest)
e installalo (Android chiede di consentire l'installazione da questa fonte). Richiede Android 10 o successivo.

## Come si compila
Su GitHub Actions a ogni push (`.github/workflows/build.yml`): APK firmato con chiave fissa
(secret `RT_KEYSTORE_B64` e `RT_KEYSTORE_PASSWORD`), così si installa sopra la versione vecchia.

Codice MP3: LAME 3.100 (LGPL), in `app/src/main/cpp/lame`.

## Licenza
MIT, vedi il file `LICENSE`.
