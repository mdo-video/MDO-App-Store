# MDO App Store
Store Android nativo MDO Fluid. Catalogo delle release pubbliche mdo-video, installazione, OTA dello store, aggiornamenti automatici con WorkManager. Nessun root.

## Prima pubblicazione
Eseguire su Windows Configura-Firma.ps1 con GitHub CLI autenticato e JDK (keytool). Genera e conserva la firma sul PC, imposta i due segreti Actions e avvia il workflow. Non pubblicare mai la chiave. Senza segreti la CI verifica soltanto la compilazione e non pubblica APK. Dopo la prima release firmata, il catalogo viene rigenerato nominalmente ogni ora. Conservare il backup della chiave e password fuori da GitHub.

## Uso e sicurezza
Consentire installazione da questa fonte e notifiche. Attivare automatici (inizialmente spenti), rete non a consumo per default, dispositivo inattivo. Disattivare l'auto-update delle app critiche in background. PackageInstaller può richiedere conferma anche negli aggiornamenti. Il catalogo è fissato al repository, allowlist dei progetti, SHA-256, dimensioni, firma, package e versionCode verificati; nessun downgrade o disinstallazione. Le app senza APK stabile verificabile restano escluse. Prima installazione richiede conferma. Nessuna garanzia di installazione silenziosa su tutti i dispositivi. 

MDO AI Core condiviso, canale beta e PC/web non ancora implementati. OTA esistenti non modificati. Test fisico necessario.
