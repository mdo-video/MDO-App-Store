# MDO App Store
Store Android nativo MDO Fluid. Catalogo delle release pubbliche mdo-video, installazione, OTA dello store, aggiornamenti automatici con WorkManager. Nessun root.

## Prima pubblicazione
La prima release genera una firma privata sul runner. La password casuale di 256 bit viene cifrata con RSA-OAEP e il keystore PKCS12 resta cifrato. I due backup vengono pubblicati insieme all'APK, mentre la chiave privata di recupero è consegnata separatamente al proprietario e non deve mai essere pubblicata. Conservare tutti e tre i file. Per le release successive recuperare la password e inserire il keystore in base64 e la password nei secrets MDO_STORE_KEY_BASE64 e MDO_STORE_KEY_PASSWORD. La CI non genera una nuova firma se esiste già una release. Il catalogo viene rigenerato nominalmente ogni ora.

## Uso e sicurezza
Consentire installazione da questa fonte e notifiche. Attivare automatici (inizialmente spenti), rete non a consumo per default, dispositivo inattivo. Disattivare l'auto-update delle app critiche in background. PackageInstaller può richiedere conferma anche negli aggiornamenti. Il catalogo è fissato al repository, allowlist dei progetti, SHA-256, dimensioni, firma, package e versionCode verificati; nessun downgrade o disinstallazione. Le app senza APK stabile verificabile restano escluse. Prima installazione richiede conferma. Nessuna garanzia di installazione silenziosa su tutti i dispositivi. 

MDO AI Core condiviso, canale beta e PC/web non ancora implementati. OTA esistenti non modificati. Test fisico necessario.

## Interfaccia compatta
Home con riepilogo, ricerca, filtri Tutte/Installate/Da installare e liste raggruppate; aggiornamenti in scheda dedicata. Preferenze per app nei dettagli toccando la riga. Palette coerente con Fluid. La CI senza segreti compila ma non sostituisce la firma originale.

## Recupero firma senza PC
In Settings → Secrets and variables → Actions creare il secret `MDO_STORE_RECOVERY_PRIVATE` con il contenuto integrale del file PEM privato di recupero già consegnato al proprietario. Non pubblicare né inviare la chiave in chat. Avviare il workflow release. La CI recupera il keystore cifrato di v1.0.2, decifra la password sul runner, verifica che la firma corrisponda alla release precedente e cancella i file temporanei. Non viene creata una nuova chiave. Senza il secret viene eseguita soltanto una build non firmata.
