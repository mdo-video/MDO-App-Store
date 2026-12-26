# MDO AI — product-first
Un'unica app Android ARM64, condivisa da tutte le app MDO. Gemma 3 si scarica una volta in-app, senza account; Gemini si configura nella scheda Modello → Configura Gemini, con Firebase Auth anonima e App Check per il servizio condiviso. L'accesso Google usa il selettore account Android se configurato il client OAuth web.
## Provisioning una volta sola (amministratore)
- Progetto Firebase Spark, app Android it.mdovideo.ai, firma SHA-256 ufficiale di MDO Store; App Check Play Integrity configurato per distribuzione fuori Play Store. Abilita Gemini Developer API, Firebase Auth anonima e modalità autenticati per AI Logic.
- Verifica quote gratuite del modello, limita richieste per utente lato progetto, nessuna fatturazione, verifica dispositivo reale. Salva il file client google-services.json nel secret Actions MDO_AI_FIREBASE_CONFIG; non inserire chiavi Gemini/segreti nell'APK.
- Genera una release. Gli utenti vedranno Attiva Gemini; il motore offline rimane indipendente. In caso di quota esaurita Auto usa Gemma, se pronta.
## Configurazione in-app
- Il servizio MDO predefinito è destinato a tutti gli utenti, senza configurazione individuale. Finché non è predisposto, il pulsante Configura Gemini resta disponibile.
- Opzioni personali facoltative: importa/incolla google-services.json di un progetto già predisposto per it.mdovideo.ai oppure inserisci una chiave Gemini del tuo progetto gratuito già esistente. Cifratura AES-GCM con Android Keystore; nessuna password, nessun link esterno, nessuna chiave nel sorgente.
- L'accesso Google è disponibile per un progetto Firebase con client OAuth web, Google Auth abilitato e firme registrate. L'accesso non crea un progetto Firebase e non attiva la fatturazione.
- L'attivazione effettua un test esplicito senza dati delle app. La scelta di un altro progetto revoca i consensi cloud delle app collegate; Gemma non viene modificata. Limite locale 15 richieste/giorno, inclusa la verifica; la quota effettiva dipende dal progetto.
## Contratto client v2
Provider content://it.mdovideo.ai.inference. Clients autorizzati per package e firma. Richiamare su worker, verifica anche la firma del provider.
- status: protocol, ready, cloud_configured, cloud_enabled, cloud_authorized, cloud_remaining.
- generate: solo locale, compatibile v1.
- generate_cloud: cloud esplicito, richiede consenso per il client.
- generate_auto: Gemini se autorizzato e disponibile, altrimenti Gemma; restituisce text, engine oppure error. Non inviare dati al cloud senza consenso appropriato alla funzione.
- Collegamento guidato: Intent esplicito MainActivity di it.mdovideo.ai via startActivityForResult; il provider ri-verifica la firma del chiamante. L'utente deve confermare.
## Principio app MDO
Nessun utente deve configurare un progetto cloud, chiavi o SDK. I servizi e le autorizzazioni sono condivisi; fallback offline, privacy per funzione, quota server e test su installazione pulita. Configurazione condivisa in CI/amministrazione; configurazioni personali facoltative in MDO AI, nessun link esterno per il normale utilizzo.
