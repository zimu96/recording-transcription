# Recording Transcription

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

## Prossime fasi
- Traduzione; tasto «Cerca aggiornamenti» (repository privato: niente repo pubblico).

## Come si compila
Su GitHub Actions a ogni push (`.github/workflows/build.yml`): APK firmato con chiave fissa
(secret `RT_KEYSTORE_B64` e `RT_KEYSTORE_PASSWORD`), così si installa sopra la versione vecchia.

Codice MP3: LAME 3.100 (LGPL), in `app/src/main/cpp/lame`.
