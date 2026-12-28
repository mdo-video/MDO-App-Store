package it.mdovideo.store

internal data class GuideStep(val title:String, val instruction:String)
internal data class AppGuide(val summary:String, val about:String, val steps:List<GuideStep>){
    private val searchable = buildString {
        append(summary).append(' ').append(about)
        steps.forEach { append(' ').append(it.title).append(' ').append(it.instruction) }
    }
    fun matches(query:String)=searchable.contains(query,ignoreCase=true)
}

// The release label distinguishes siblings published by the same repository.
internal object AppGuides {
    private val entries = mapOf(
        "MDO App Store" to AppGuide(
            "Gestisci le app MDO e i loro aggiornamenti da un unico catalogo.",
            "Puoi cercare un’app per nome o funzione e leggere le novità prima di installarla. Per ogni app puoi decidere se ricevere gli aggiornamenti automatici.",
            listOf(
                GuideStep("Trova un’app", "Cerca una funzione oppure filtra le app installate e disponibili."),
                GuideStep("Installa", "Apri la scheda, tocca Installa e conferma le richieste di Android."),
                GuideStep("Scegli cosa aggiornare", "Controlla la scheda Aggiornamenti e regola le preferenze di ogni app.")
            )
        ),
        "MDO AI" to AppGuide(
            "Esegui Gemma sul dispositivo e scegli quali app MDO possono usarlo.",
            "Il modello si scarica separatamente. Una volta configurato, elabora le richieste delle app autorizzate anche senza Internet.",
            listOf(
                GuideStep("Prepara il modello", "Accetta la licenza su Hugging Face e scarica Gemma oppure importa un modello compatibile."),
                GuideStep("Autorizza le app", "Seleziona le app a cui vuoi consentire l’accesso locale."),
                GuideStep("Prova l’assistente", "Apri una funzione AI nell’app autorizzata e verifica la connessione a MDO AI.")
            )
        ),
        "Rifornimento" to AppGuide(
            "Registra i pieni, confronta i consumi e stima il costo dei viaggi.",
            "Usa lo storico dei rifornimenti per capire quanto spendi per ogni veicolo. Se hai un adattatore OBD compatibile puoi consultare anche i dati disponibili dalla centralina.",
            listOf(
                GuideStep("Aggiungi il veicolo", "Scegli l’auto e imposta i dati del carburante."),
                GuideStep("Registra un pieno", "Inserisci chilometraggio, litri e importo. Ripeti al rifornimento successivo per confrontare i consumi."),
                GuideStep("Pianifica il viaggio", "Apri Viaggi e indica il percorso per stimare la spesa.")
            )
        ),
        "Prisma" to AppGuide(
            "Organizza schede, routine, ricette e lista della spesa con un assistente personale.",
            "Puoi conservare informazioni da riutilizzare e ritrovarle nella sezione dedicata. Per esempio, una ricetta e gli ingredienti da comprare possono restare a portata di mano durante la spesa.",
            listOf(
                GuideStep("Scegli una sezione", "Parti dalle schede, dalla cucina o dalle routine."),
                GuideStep("Salva i dettagli", "Inserisci le informazioni che vuoi ritrovare e assegna un nome riconoscibile."),
                GuideStep("Usa la lista", "Quando pianifichi un pasto, annota nella spesa gli ingredienti che mancano.")
            )
        ),
        "Acqua" to AppGuide(
            "Tieni il conto di quanto bevi e di quanto manca al tuo obiettivo giornaliero.",
            "Puoi registrare una bevanda in millilitri o a sorsi. Per il latte, il diario conserva la quantità bevuta e calcola separatamente il contributo all’idratazione.",
            listOf(
                GuideStep("Imposta il tuo obiettivo", "Scegli la quantità giornaliera e regola i millilitri per sorso."),
                GuideStep("Aggiungi una bevanda", "Seleziona il tipo e indica quanto hai bevuto."),
                GuideStep("Controlla il totale", "Consulta il riepilogo della giornata per vedere quanto manca.")
            )
        ),
        "MDO Skip" to AppGuide(
            "Gestisci gli annunci di YouTube e salta quelli che mostrano il pulsante Salta.",
            "Quando riconosce un annuncio, l’app può oscurare il player e ridurre l’audio. La modalità predittiva facoltativa accelera i controlli quando cambia la riproduzione.",
            listOf(
                GuideStep("Attiva il servizio", "Abilita MDO Skip nelle impostazioni di Accessibilità di Android."),
                GuideStep("Scegli i comandi", "Regola salto automatico, schermo nero, audio e ripristino dello schermo intero."),
                GuideStep("Apri YouTube", "Avvia un video. In Strumenti puoi consultare il registro delle azioni.")
            )
        ),
        "Share" to AppGuide(
            "Invia file tra Android e Windows sulla rete locale, anche via codice QR per iPhone.",
            "Puoi trasferire più file insieme e controllare il destinatario prima dell’invio. Con la condivisione via browser, chi riceve può aprire il collegamento dal telefono.",
            listOf(
                GuideStep("Collega i dispositivi", "Usa la stessa rete locale e apri Share sul dispositivo di partenza."),
                GuideStep("Scegli i file", "Seleziona il destinatario oppure mostra il codice QR da inquadrare con l’iPhone."),
                GuideStep("Completa il trasferimento", "Controlla i file sul dispositivo di arrivo e conferma la ricezione o il download.")
            )
        ),
        "Silent" to AppGuide(
            "Metti in pausa video o musica quando arriva un suono e riprendi dopo il silenzio.",
            "Puoi usare il microfono del tablet, un microfono USB o l’audio inviato da Silent PC via Wi-Fi. La soglia determina quali suoni fanno scattare la pausa.",
            listOf(
                GuideStep("Scegli la sorgente", "Seleziona Tablet per il microfono oppure PC per ricevere l’audio da Windows."),
                GuideStep("Regola la sensibilità", "Imposta la soglia e il tempo di silenzio prima della ripresa."),
                GuideStep("Fai una prova", "Avvia l’ascolto durante un video, parla e verifica la pausa e la ripartenza.")
            )
        ),
        "MotionCues" to AppGuide(
            "Visualizza accelerazioni, frenate e curve con piccoli punti ai bordi dello schermo.",
            "Durante un viaggio da passeggero, i punti seguono i movimenti del veicolo mentre usi altre app. Puoi attivarli manualmente o con il rilevamento del viaggio.",
            listOf(
                GuideStep("Concedi i permessi", "Consenti la visualizzazione sopra le altre app."),
                GuideStep("Scegli l’avvio", "Usa il comando manuale oppure attiva il rilevamento in veicolo."),
                GuideStep("Interrompi i punti", "Premi Stop nella notifica quando hai finito.")
            )
        ),
        "Vicino" to AppGuide(
            "Cerca dispositivi Bluetooth nelle vicinanze seguendo le variazioni del segnale.",
            "Il radar e lo storico del segnale aiutano a capire se ti stai avvicinando. Muri e ostacoli possono influire sulla lettura, che non indica una distanza esatta.",
            listOf(
                GuideStep("Avvia la ricerca", "Attiva il Bluetooth e autorizza la scansione dei dispositivi vicini."),
                GuideStep("Scegli un dispositivo", "Seleziona quello che cerchi e assegnagli un nome per riconoscerlo."),
                GuideStep("Segui il segnale", "Spostati lentamente e confronta le letture del radar in punti diversi.")
            )
        ),
        "Doppia" to AppGuide(
            "Affianca sul tablet le immagini di due fotocamere Sony e controlla le riprese.",
            "Pensata per lavorare con FX30 e α6700 via Wi-Fi. Puoi confrontare inquadrature, esposizione e bilanciamento del bianco e annotare i take per il montaggio.",
            listOf(
                GuideStep("Collega le camere", "Attiva il controllo remoto sulle Sony e configura i collegamenti Wi-Fi."),
                GuideStep("Confronta le immagini", "Apri le viste affiancate e controlla esposizione e colore."),
                GuideStep("Segna i take", "Durante le riprese annota i punti che vuoi ritrovare in montaggio.")
            )
        ),
        "KelvinMeter" to AppGuide(
            "Stima la temperatura colore della luce con la fotocamera del telefono.",
            "Usa il valore in kelvin come riferimento per il bilanciamento del bianco. Una superficie neutra illuminata come il soggetto rende più facile confrontare due sorgenti.",
            listOf(
                GuideStep("Apri la fotocamera", "Concedi l’accesso e scegli la luce da misurare."),
                GuideStep("Inquadra un riferimento", "Punta verso una superficie bianca o grigia evitando riflessi e zone sovraesposte."),
                GuideStep("Leggi i kelvin", "Attendi una lettura stabile e usala come punto di partenza sulla camera.")
            )
        ),
        "Dimmer" to AppGuide(
            "Scurisci lo schermo oltre il minimo di luminosità di Android.",
            "Un filtro regolabile copre il display mentre continui a usare le altre app. Puoi cambiare intensità dalla notifica o usare i comandi rapidi.",
            listOf(
                GuideStep("Autorizza il filtro", "Consenti a Dimmer di apparire sopra le altre app."),
                GuideStep("Regola l’oscuramento", "Parti da un’intensità bassa e aumentala fino al livello desiderato."),
                GuideStep("Torna alla luminosità normale", "Usa Disattiva nella notifica.")
            )
        ),
        "TorchTest" to AppGuide(
            "Prova i livelli di intensità del flash e controlla le funzioni della torcia disponibili sul telefono.",
            "Il report mostra le capacità rilevate sul dispositivo. I livelli che puoi effettivamente usare dipendono dal modello e dal supporto Android.",
            listOf(
                GuideStep("Controlla il report", "Apri la sezione dedicata al dispositivo e verifica i livelli disponibili."),
                GuideStep("Prova la torcia", "Accendila e cambia gradualmente l’intensità osservando la luce su una parete."),
                GuideStep("Concludi la prova", "Spegni la torcia e confronta il risultato con i livelli indicati nel report.")
            )
        ),
        "Booth Camera" to AppGuide(
            "Usa il telefono come videocamera per registrare le dediche degli invitati.",
            "Il telefono acquisisce foto e video e invia l’anteprima a Booth Tablet. La registrazione resta temporanea finché sul tablet non scegli di salvarla.",
            listOf(
                GuideStep("Prepara il telefono", "Inquadra la postazione e autorizza fotocamera e microfono."),
                GuideStep("Collega il tablet", "Apri Booth Tablet sulla stessa rete Wi-Fi e verifica l’anteprima."),
                GuideStep("Registra una dedica", "Avvia la ripresa dal tablet. Scegli Salva per conservare il video sul telefono.")
            )
        ),
        "Booth Tablet" to AppGuide(
            "Offri agli invitati uno schermo per registrare, rivedere e salvare una dedica.",
            "Il tablet mostra l’anteprima della camera del telefono. Puoi preparare l’inquadratura e aggiungere una cornice personalizzata per l’evento.",
            listOf(
                GuideStep("Collega Booth Camera", "Metti telefono e tablet sulla stessa rete e controlla l’anteprima."),
                GuideStep("Prepara la postazione", "Imposta durata e inquadratura e, se vuoi, scegli una cornice PNG."),
                GuideStep("Lascia registrare gli ospiti", "Dopo la ripresa possono rivedere il video e scegliere Rifai, Salva o Condividi.")
            )
        ),
        "Booth Control" to AppGuide(
            "Gestisci la postazione delle dediche a distanza senza interrompere gli invitati.",
            "Dal dispositivo di controllo puoi vedere lo stato del tablet e del telefono camera, regolare la ripresa e controllare i video dell’evento.",
            listOf(
                GuideStep("Collega il tablet", "Apri il pannello di collegamento e seleziona la postazione sulla rete locale."),
                GuideStep("Verifica la camera", "Controlla il collegamento del telefono e regola qualità, obiettivo e durata massima."),
                GuideStep("Personalizza l’evento", "Imposta il nome dell’evento, la cornice e il salvaschermo.")
            )
        ),
        "DriveBridge" to AppGuide(
            "Prova il tablet come ricevitore Android Auto collegato allo smartphone.",
            "È una versione sperimentale. Usa il telefono come sorgente e il tablet come schermo per l’interfaccia Android Auto. La compatibilità dipende dai dispositivi.",
            listOf(
                GuideStep("Prepara il tablet", "Ad auto ferma, apri DriveBridge e chiudi altri ricevitori Android Auto."),
                GuideStep("Collega lo smartphone", "Usa un cavo USB dati e segui le richieste di autorizzazione."),
                GuideStep("Verifica la connessione", "Prova mappa, tocco e audio prima di partire.")
            )
        ),
        "Torcia" to AppGuide(
            "Illumina il viso con una barra di luce regolabile sullo schermo.",
            "Barra Luce resta visibile sopra le altre app. Puoi adattarne posizione, altezza e larghezza per lasciare liberi i comandi della fotocamera.",
            listOf(
                GuideStep("Autorizza la barra", "Consenti la visualizzazione sopra le altre app."),
                GuideStep("Posiziona la luce", "Usa le maniglie per regolare le dimensioni e spostare la barra."),
                GuideStep("Regola l’intensità", "Apri la fotocamera e adatta la luce guardando l’anteprima.")
            )
        ),
        "Booth Dediche TV" to AppGuide(
            "Mostra le dediche degli invitati sul televisore durante l’evento.",
            "La TV si collega al telefono con Booth Camera e visualizza la galleria delle dediche. Puoi avviare una presentazione delle registrazioni.",
            listOf(
                GuideStep("Connetti i dispositivi", "Usa la stessa rete Wi-Fi per TV e telefono camera."),
                GuideStep("Apri la galleria", "Inserisci l’indirizzo IP del telefono e scegli Collegati."),
                GuideStep("Mostra le dediche", "Avvia Presentazione o scegli Aggiorna per vedere i nuovi video.")
            )
        ),
        "Booth Dediche Android 8" to AppGuide(
            "Configura una postazione per le dediche con un tablet Android 8.",
            "Il tablet compatibile mostra l’anteprima e i comandi di registrazione. Il telefono con Booth Camera gestisce la ripresa e conserva le dediche salvate.",
            listOf(
                GuideStep("Prepara la camera", "Avvia Booth Camera su un telefono compatibile."),
                GuideStep("Collega il tablet", "Usa la stessa rete Wi-Fi e verifica che compaia l’anteprima."),
                GuideStep("Prova la postazione", "Registra un breve video, rivedilo e scegli se rifarlo o salvarlo.")
            )
        ),
        "Conti" to AppGuide(
            "Gestisci attività, vita personale e conti con sincronizzazione bancaria in sola lettura.",
            "Collega buddybank tramite Synci/SimpleFIN per ricevere saldi e movimenti in automatico. Il servizio esterno richiede consenso bancario e può avere un costo. Conti separa attività e personale, riconcilia le voci compatibili e calcola il 30% delle fatture incassate. Dati cifrati sul dispositivo.",
            listOf(
                GuideStep("Collega buddybank", "In Synci autorizza il tuo conto e crea una destinazione SimpleFIN; incolla il codice una sola volta nella scheda Conti."),
                GuideStep("Classifica i movimenti", "Conti riconosce le operazioni già importate e apprende le classificazioni coerenti. Conferma solo le voci ancora ambigue."),
                GuideStep("Controlla il mese", "Consulta il saldo bancario ricevuto, entrate, uscite, fatture e quota del 30%; salva un backup cifrato.")
            )
        ),
        "Accantona" to AppGuide(
            "Calcola il 30% da accantonare per ogni incasso e quanto rimane disponibile.",
            "Lo storico conserva sul dispositivo gli incassi, le quote e lo stato dell’accantonamento. Il riepilogo annuale distingue importi previsti, accantonati e ancora da accantonare. La quota è una regola personale: i trasferimenti restano manuali.",
            listOf(
                GuideStep("Calcola il 30%", "Inserisci l’importo incassato e copia la quota da accantonare."),
                GuideStep("Registra l’incasso", "Aggiungi data e, se vuoi, riferimento della fattura o cliente."),
                GuideStep("Controlla lo storico", "Segna come accantonato quando hai effettuato il trasferimento e consulta il riepilogo annuale.")
            )
        ),
        "Trading" to AppGuide(
            "Segui gli investimenti e confronta il capitale versato con il valore attuale.",
            "Consulta posizioni e grafici e simula il netto di una vendita con commissioni e imposta stimata. Puoi importare le posizioni da un backup di Prisma.",
            listOf(
                GuideStep("Crea il portafoglio", "Aggiungi una posizione o scegli Importa backup Prisma o Trading."),
                GuideStep("Verifica i dati", "Controlla quantità, prezzo di acquisto e valuta per ciascun titolo."),
                GuideStep("Confronta i risultati", "Apri il dettaglio e imposta la commissione per leggere la stima del netto.")
            )
        ),
        "Magazzino Marco" to AppGuide(
            "Organizza il tuo inventario personale con immagini, quantità, categorie e ubicazioni.",
            "Riunisci gli articoli in un archivio e individua dove sono conservati. Ogni utente può collegare il proprio repository GitHub privato per salvare e sincronizzare i dati.",
            listOf(
                GuideStep("Configura l’archivio", "Collega un tuo repository privato seguendo le istruzioni dell’app."),
                GuideStep("Registra gli articoli", "Inserisci le informazioni degli oggetti: nome, quantità, categoria e immagini."),
                GuideStep("Organizza il magazzino", "Assegna ambienti e ubicazioni e consulta l’inventario per ritrovare gli articoli.")
            )
        ),
        "InTempo" to AppGuide(
            "Scopri quando iniziare a prepararti e quando partire per gli eventi in calendario.",
            "L’app combina orario dell’appuntamento, preparazione, viaggio e margine per il parcheggio. Il conto alla rovescia ti accompagna fino alla partenza.",
            listOf(
                GuideStep("Scegli gli eventi", "Consenti l’accesso al calendario e seleziona gli appuntamenti con una destinazione."),
                GuideStep("Regola i tempi", "Imposta le fasce di preparazione e il margine per parcheggiare."),
                GuideStep("Segui il conto alla rovescia", "Controlla quando prepararti, segnala la partenza e chiudi il timer all’arrivo.")
            )
        )
    )
    fun find(name:String):AppGuide? = entries[when(name.trim()){
        "Jarvis", "In Tempo" -> "InTempo"
        "PromptBox" -> "Prisma"
        "Barra Luce" -> "Torcia"
        else -> name.trim()
    }]
}
