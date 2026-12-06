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

## Prossime fasi
- Traduzione; tasto «Cerca aggiornamenti».

## Come si compila
Su GitHub Actions a ogni push (`.github/workflows/build.yml`): APK firmato con chiave fissa
(secret `RT_KEYSTORE_B64` e `RT_KEYSTORE_PASSWORD`), così si installa sopra la versione vecchia.

Codice MP3: LAME 3.100 (LGPL), in `app/src/main/cpp/lame`.
