# MDO App Store
Store Android nativo MDO Fluid. Catalogo delle release pubbliche mdo-video, installazione, OTA dello store, aggiornamenti automatici con WorkManager. Nessun root.

## Prima pubblicazione
La prima release genera una firma privata sul runner. La password casuale di 256 bit viene cifrata con RSA-OAEP e il keystore PKCS12 resta cifrato. I due backup vengono pubblicati insieme all'APK, mentre la chiave privata di recupero è consegnata separatamente al proprietario e non deve mai essere pubblicata. Conservare tutti e tre i file. Per le release successive recuperare la password e inserire il keystore in base64 e la password nei secrets MDO_STORE_KEY_BASE64 e MDO_STORE_KEY_PASSWORD. La CI non genera una nuova firma se esiste già una release. Il catalogo centrale viene rigenerato con cron (la pianificazione GitHub può subire ritardi). Lo Store controlla anche direttamente i manifest `mdo-update.json` delle ultime release stabili dei repository già presenti nel catalogo, ogni due minuti mentre è aperto e con WorkManager ogni 15 minuti in background, senza token sul dispositivo. I manifest vengono pubblicati da una workflow riutilizzabile al termine delle build e sulle release manuali; identità, versione crescente, hash e firma rimangono obbligatori. Le nuove app e le release senza manifest passano dal catalogo centrale.

## Uso e sicurezza
Consentire installazione da questa fonte e notifiche. Attivare automatici (inizialmente spenti), rete non a consumo per default, dispositivo inattivo. Disattivare l'auto-update delle app critiche in background. PackageInstaller può richiedere conferma anche negli aggiornamenti. Il catalogo è fissato al repository, allowlist dei progetti, SHA-256, dimensioni, firma, package e versionCode verificati; nessun downgrade o disinstallazione. Le app senza APK stabile verificabile restano escluse. La prima installazione standard richiede conferma. Nessuna garanzia di installazione silenziosa su tutti i dispositivi.

### Installazione silenziosa (opzionale)
In Opzioni, attivare **Installazione silenziosa**. Premere **Scarica e installa Shizuku**: lo Store scarica direttamente la release ufficiale di RikkaApps e verifica APK, firma e identità, senza aprire il browser. Confermare la prima installazione Android, avviare Shizuku guidati dalle Opzioni e autorizzare MDO App Store. Dopo il riavvio del dispositivo verificare che Shizuku sia attivo. Con il servizio disponibile lo store invia esclusivamente APK verificati al gestore pacchetti di Android, senza conferma per ogni app. Se il collegamento non è disponibile prima dell’invio, lo store usa il normale flusso Android (gli aggiornamenti in background non compatibili restano pronti). In caso di errore o risultato incerto, l’APK viene conservato; disattivare la modalità per usare l’installazione standard. Le preferenze di aggiornamento automatico e per app rimangono valide. Shizuku è una dipendenza opzionale, separata dal catalogo MDO e installata esclusivamente su richiesta esplicita, senza aggiornamenti automatici. La CI verifica l’APK ufficiale fissato nel manifest bootstrap. 

MDO AI Core condiviso, canale beta e PC/web non ancora implementati. OTA esistenti non modificati. Test fisico necessario.

## Interfaccia compatta
Home con riepilogo, ricerca, filtri Tutte/Installate/Da installare e liste raggruppate; aggiornamenti in scheda dedicata. Preferenze per app nei dettagli toccando la riga. Palette coerente con Fluid. La CI senza segreti compila ma non sostituisce la firma originale.

## Recupero firma senza PC
In Settings → Secrets and variables → Actions creare il secret `MDO_STORE_RECOVERY_PRIVATE` con il contenuto integrale del file PEM privato di recupero già consegnato al proprietario. Non pubblicare né inviare la chiave in chat. Avviare il workflow release. La CI recupera il keystore cifrato di v1.0.2, decifra la password sul runner, verifica che la firma corrisponda alla release precedente e cancella i file temporanei. Non viene creata una nuova chiave. Senza il secret viene eseguita soltanto una build non firmata.


