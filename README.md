# Recording Transcription

Registratore vocale per Android (dal 10 in su), tutto sul telefono: niente internet, niente account.

## Fase 1 — registratore (questa versione)
- Registra anche a schermo spento, con l'app in sottofondo e chiudendola dalle recenti
  (servizio in primo piano con notifica: tempo, Pausa / Riprendi, Ferma e salva).
- Se Android chiude l'app durante una registrazione, alla riapertura quello registrato viene recuperato.
- Alla fine: nome proposto con data e ora, scelta del formato e della cartella.
- Formati: MP3 (LAME), M4A/AAC, OGG/Opus, WAV, con profili pronti
  (WhatsApp e Telegram, Email sotto i 25 MB per un'ora, Piccolissimo…) e peso stimato.
- Elenco delle registrazioni con lettore, Condividi, Rinomina, Elimina.
- Impostazioni: cartella predefinita, formato predefinito, chiedere o no alla fine, batteria.

## Prossime fasi
- Fase 2: trascrizione sul telefono (Parakeet di NVIDIA), dopo la registrazione oppure dal vivo
  (interruttore nelle Impostazioni, spento di partenza per risparmiare batteria); copia, condividi, esporta .txt.
- Fase 3: testo diviso in paragrafi sulle pause, citazioni in evidenza; traduzione.

## Come si compila
Su GitHub Actions a ogni push (`.github/workflows/build.yml`): APK firmato con chiave fissa
(secret `RT_KEYSTORE_B64` e `RT_KEYSTORE_PASSWORD`), così si installa sopra la versione vecchia.

Codice MP3: LAME 3.100 (LGPL), in `app/src/main/cpp/lame`.
