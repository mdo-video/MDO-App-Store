# MDO AI — product-first
Un'unica app Android ARM64, condivisa da tutte le app MDO. Gemma 3 si scarica una volta in-app, senza account; Gemini è attivabile dopo consenso senza account utente, con Firebase Auth anonima e App Check.
## Provisioning una volta sola (amministratore)
- Progetto Firebase Spark, app Android it.mdovideo.ai, firma SHA-256 ufficiale di MDO Store; App Check Play Integrity configurato per distribuzione fuori Play Store. Abilita Gemini Developer API, Firebase Auth anonima e modalità autenticati per AI Logic.
- Verifica quote gratuite del modello, limita richieste per utente lato progetto, nessuna fatturazione, verifica dispositivo reale. Salva il file client google-services.json nel secret Actions MDO_AI_FIREBASE_CONFIG; non inserire chiavi Gemini/segreti nell'APK.
- Genera una release. Gli utenti vedranno Attiva Gemini; il motore offline rimane indipendente. In caso di quota esaurita Auto usa Gemma, se pronta.
## Contratto client v2
Provider content://it.mdovideo.ai.inference. Clients autorizzati per package e firma. Richiamare su worker, verifica anche la firma del provider.
- status: protocol, ready, cloud_configured, cloud_enabled, cloud_authorized, cloud_remaining.
- generate: solo locale, compatibile v1.
- generate_cloud: cloud esplicito, richiede consenso per il client.
- generate_auto: Gemini se autorizzato e disponibile, altrimenti Gemma; restituisce text, engine oppure error. Non inviare dati al cloud senza consenso appropriato alla funzione.
- Collegamento guidato: Intent esplicito MainActivity di it.mdovideo.ai via startActivityForResult; il provider ri-verifica la firma del chiamante. L'utente deve confermare.
## Principio app MDO
Nessun utente deve configurare un progetto cloud, chiavi o SDK. I servizi e le autorizzazioni sono condivisi; fallback offline, privacy per funzione, quota server e test su installazione pulita. Configurazioni tecniche solo in CI/amministrazione, nessun link esterno per il normale utilizzo.
