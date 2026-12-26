package it.mdovideo.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);setContent{Screen()}}
    @Composable private fun Screen(){
        val scope=rememberCoroutineScope()
        var ready by remember{mutableStateOf(LocalEngine.ready(this))}
        var busy by remember{mutableStateOf(false)}
        val download by ModelDownload.state.collectAsState()
        var showLicense by rememberSaveable{mutableStateOf(false)}
        var license by remember{mutableStateOf("")}
        var licenseError by remember{mutableStateOf("")}
        var loadingLicense by remember{mutableStateOf(false)}
        var importAfterConsent by rememberSaveable{mutableStateOf(false)}
        var licenseAccepted by remember{mutableStateOf(GemmaLicense.accepted(this))}
        var advanced by rememberSaveable{mutableStateOf(false)}
        val occupied=busy||download.busy
        LaunchedEffect(download.complete){
            if(download.complete){ready=LocalEngine.ready(this@MainActivity);showLicense=false}
        }
        LaunchedEffect(showLicense){
            if(showLicense&&license.isEmpty()){
                loadingLicense=true;licenseError=""
                val result=withContext(Dispatchers.IO){runCatching{GemmaLicense.read(this@MainActivity)}}
                result.onSuccess{license=it}.onFailure{licenseError="Non riesco a caricare le condizioni. Controlla la connessione e riprova."}
                loadingLicense=false
            }
        }
        var status by remember{mutableStateOf("")}
        var progress by remember{mutableLongStateOf(0)}
        var prompt by remember{mutableStateOf("")}
        var remove by remember{mutableStateOf(false)}
        var tab by rememberSaveable{mutableIntStateOf(if(callingPackage?.let{it in Clients.packages}==true)1 else 0)}
        val messages=remember{mutableStateListOf<Pair<String,String>>()}
        val grants=remember{mutableStateMapOf<String,Boolean>()}
        val cloudGrants=remember{mutableStateMapOf<String,Boolean>()}
        var configured by remember{mutableStateOf(CloudEngine.configured(this))}
        var sourceLabel by remember{mutableStateOf(GeminiConfiguration.label(this))}
        var googleAvailable by remember{mutableStateOf(GeminiConfiguration.webClientId(this)!=null)}
        var showGeminiSetup by rememberSaveable{mutableStateOf(false)}
        var cloudGoogle by remember{mutableStateOf(false)}
        var cloudEnabled by remember{mutableStateOf(CloudEngine.enabled(this))}
        var mode by rememberSaveable{mutableStateOf(if(cloudEnabled&&!ready)"auto" else "local")}
        var activating by remember{mutableStateOf(false)}
        var cloudMessage by remember{mutableStateOf("")}
        val requestingPackage=remember{callingPackage?.takeIf{it in Clients.packages}}
        var askClient by rememberSaveable{mutableStateOf(requestingPackage!=null&&!Clients.allowed(this,requestingPackage))}
        var cloudConsent by rememberSaveable{mutableStateOf(false)}
        LaunchedEffect(Unit){Clients.packages.keys.forEach{grants[it]=Clients.allowed(this@MainActivity,it);cloudGrants[it]=CloudEngine.allowed(this@MainActivity,it)}}
        val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
            if(uri!=null&&!occupied){
                ModelDownload.reset();busy=true;status="Importazione e verifica del modello";progress=0
                scope.launch{
                    val result=withContext(Dispatchers.IO){runCatching{LocalEngine.importModel(this@MainActivity,uri){n->runOnUiThread{progress=n}}}}
                    ready=LocalEngine.ready(this@MainActivity);busy=false
                    if(ready)showLicense=false
                    status=result.fold({"Gemma pronta · offline"},{it.message?:"Importazione non riuscita"})
                }
            }
        }
        val colors=if(isSystemInDarkTheme())darkColorScheme(primary=Color(0xFFA8ECDC),onPrimary=Color(0xFF123B36),background=Color(0xFF101B19),surface=Color(0xFF101B19),surfaceContainer=Color(0xFF1E2C29),surfaceContainerHigh=Color(0xFF243631),surfaceContainerHighest=Color(0xFF29413C),secondaryContainer=Color(0xFF29413C),onSecondaryContainer=Color(0xFFD8EDE6),outlineVariant=Color(0xFF344C46))else lightColorScheme(primary=Color(0xFF176B58),background=Color(0xFFF4F9F6),surface=Color(0xFFF4F9F6),surfaceContainer=Color(0xFFE7F0EB),surfaceContainerHigh=Color(0xFFE1ECE5),surfaceContainerHighest=Color(0xFFDDECE4),secondaryContainer=Color(0xFFDDECE4),onSecondaryContainer=Color(0xFF234139),outlineVariant=Color(0xFFC5D5CD))
        MaterialTheme(colorScheme=colors){
            Scaffold(containerColor=colors.background,bottomBar={Surface(modifier=Modifier.navigationBarsPadding().padding(horizontal=14.dp,vertical=8.dp),shape=RoundedCornerShape(26.dp),color=colors.surfaceContainer,border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){NavigationBar(containerColor=Color.Transparent,windowInsets=WindowInsets(0,0,0,0)){
                NavigationBarItem(tab==0,{tab=0},{Text("✦")},label={Text("Chat")})
                NavigationBarItem(tab==1,{tab=1},{Text("⚙")},label={Text("Modello")})
            }}}){insets->
                Box(Modifier.fillMaxSize().padding(insets),contentAlignment=Alignment.TopCenter){
                    Column(Modifier.widthIn(max=760.dp).fillMaxHeight().fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Text("MDO AI",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold)
                        Text(if(cloudEnabled)"Gemma 3 · Gemini online" else if(ready)"Gemma 3 1B · Locale · Offline" else "Gemma 3 1B · Modello da scaricare",color=colors.onSurfaceVariant)
                        if(tab==1||(!ready&&!cloudEnabled)){
                            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                            Card(shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=colors.surfaceContainer),border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
                                Text("Assistente offline",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                                Text(if(ready)"Pronto all'uso" else "Gemma 3 · 584 MB",style=MaterialTheme.typography.bodyMedium,color=colors.primary)
                                Text(if(ready)"Il modello è disponibile per tutte le app che hai autorizzato." else "Scaricalo una sola volta e usa l'AI anche senza Internet.",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                                when{
                                    ready->Button(onClick={tab=0},enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text("Inizia a usare l'AI")}
                                    download.busy->{
                                        LinearProgressIndicator(progress={(download.bytes.toFloat()/LocalEngine.modelBytes).coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
                                        Text(if(download.bytes>=LocalEngine.modelBytes)"Preparazione del modello…" else "Scaricamento · ${download.bytes*100/LocalEngine.modelBytes}%",style=MaterialTheme.typography.bodyMedium)
                                        Text("${download.bytes/1_000_000} di 584 MB",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                        TextButton(onClick={ModelDownload.cancel()}){Text("Annulla")}
                                    }
                                    else->Button(onClick={
                                        status=""
                                        if(licenseAccepted)ModelDownload.start(this@MainActivity)
                                        else{importAfterConsent=false;showLicense=true}
                                    },enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text(if(LocalEngine.prepared(this@MainActivity))"Attiva modello" else "Scarica modello")}
                                }
                                if(!download.busy&&!download.complete&&download.message.isNotBlank())Text(download.message,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                TextButton(onClick={advanced=!advanced},enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text(if(advanced)"Nascondi altre opzioni" else "Altre opzioni")}
                                if(advanced){
                                    HorizontalDivider(color=colors.outlineVariant)
                                    TextButton(onClick={if(licenseAccepted)picker.launch(arrayOf("*/*")) else{importAfterConsent=true;showLicense=true}},enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text(if(ready)"Sostituisci da file" else "Importa un file già scaricato")}
                                    if(ready)TextButton(onClick={remove=true},enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text("Rimuovi modello")}
                                    TextButton(onClick={importAfterConsent=false;showLicense=true},modifier=Modifier.fillMaxWidth()){Text("Condizioni di utilizzo")}
                                }
                                if(busy&&progress>0)Text("Importati "+progress/1_000_000+" MB")
                                if(status.isNotBlank())Text(status)
                            }}
                            Card(shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=colors.surfaceContainer),border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
                                Text("Gemini online",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                                Text(if(!configured)"Da configurare" else if(cloudEnabled)"Attivo · "+sourceLabel else "Pronto per l'attivazione · "+sourceLabel,color=colors.primary)
                                Text(if(!configured)"Configura Gemini qui in MDO AI. Gemma rimane disponibile offline." else "Le richieste Gemini vengono elaborate da Google. Gemma rimane indipendente e offline.",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                                Button(onClick={
                                    if(!configured)showGeminiSetup=true
                                    else if(cloudEnabled){CloudEngine.setEnabled(this@MainActivity,false);cloudEnabled=false;mode="local";cloudMessage=""}
                                    else{cloudGoogle=false;cloudConsent=true}
                                },enabled=!occupied&&!activating,modifier=Modifier.fillMaxWidth()){Text(if(!configured)"Configura Gemini" else if(cloudEnabled)"Disattiva Gemini" else "Attiva Gemini")}
                                if(configured)TextButton(onClick={showGeminiSetup=true},enabled=!occupied&&!activating,modifier=Modifier.fillMaxWidth()){Text("Configurazione Gemini")}
                                if(configured&&googleAvailable)OutlinedButton(onClick={cloudGoogle=true;cloudConsent=true},enabled=!occupied&&!activating,modifier=Modifier.fillMaxWidth()){Text("Accedi con Google")}
                                if(activating)LinearProgressIndicator(Modifier.fillMaxWidth())
                                if(cloudMessage.isNotBlank())Text(cloudMessage,style=MaterialTheme.typography.bodySmall)
                                if(cloudEnabled) Text("Richieste disponibili oggi: "+CloudEngine.remaining(this@MainActivity)+" / 15 · condivise tra le app.",style=MaterialTheme.typography.bodySmall)
                            }}
                            if(tab==1||(!ready&&!cloudEnabled))Card(shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=colors.surfaceContainer),border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){Column(Modifier.padding(16.dp)){
                                Text("App collegate",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                                Text("Scegli quali app possono usare l'assistente.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                Clients.packages.forEach{(pkg,name)->
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        Text(name,Modifier.weight(1f))
                                        Switch(checked=grants[pkg]==true,enabled=Clients.fingerprint(this@MainActivity,pkg)!=null,onCheckedChange={v->runCatching{Clients.set(this@MainActivity,pkg,v)}.onSuccess{grants[pkg]=v;if(!v){CloudEngine.setAllowed(this@MainActivity,pkg,false);cloudGrants[pkg]=false}}.onFailure{status=it.message.orEmpty()}})
                                    }
                                    if(configured&&grants[pkg]==true)Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                                        Text("Gemini online",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                                        Switch(checked=cloudGrants[pkg]==true,enabled=cloudEnabled,onCheckedChange={v->runCatching{CloudEngine.setAllowed(this@MainActivity,pkg,v)}.onSuccess{cloudGrants[pkg]=v}.onFailure{status=it.message.orEmpty()}})
                                    }
                                }
                            }}
                            }
                        }else{
                            if(cloudEnabled)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                FilterChip(selected=mode=="local",onClick={mode="local";messages.clear()},label={Text("Offline")},enabled=!busy&&ready)
                                FilterChip(selected=mode=="cloud",onClick={mode="cloud";messages.clear()},label={Text("Gemini")},enabled=!busy)
                                FilterChip(selected=mode=="auto",onClick={mode="auto";messages.clear()},label={Text("Auto")},enabled=!busy)
                            }
                            LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                if(messages.isEmpty())item{Text(if(mode!="local")"Scrivi una domanda. In modalità Gemini o Auto, il messaggio può essere elaborato da Google." else "Scrivi una domanda. L’elaborazione avviene sul dispositivo.")}
                                items(messages){(who,text)->Card(shape=RoundedCornerShape(20.dp)){Column(Modifier.fillMaxWidth().padding(12.dp)){Text(who,fontWeight=FontWeight.SemiBold);Text(text)}}}
                            }
                            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                            if(status.isNotBlank())Text(status,style=MaterialTheme.typography.bodySmall)
                            OutlinedTextField(value=prompt,onValueChange={if(it.length<=2000)prompt=it},modifier=Modifier.fillMaxWidth(),label={Text("Messaggio")},maxLines=4,enabled=!busy)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                OutlinedButton(onClick={messages.clear();status=""},enabled=!busy){Text("Nuova")}
                                Button(onClick={
                                    val input=prompt.trim();prompt="";messages.add("Tu" to input);busy=true;status=""
                                    val history=messages.takeLast(6).joinToString("\n"){it.first+": "+it.second}.takeLast(3500)
                                    scope.launch{
                                        val selectedMode=mode
                                        val answer=withContext(Dispatchers.IO){runCatching{SharedInference.generate(this@MainActivity,"Rispondi in italiano in modo conciso.\n"+history,selectedMode,cloudEnabled)}}
                                        answer.onSuccess{messages.add(it.engine to it.text)}.onFailure{status=it.message?:"Errore modello"};busy=false
                                    }
                                },enabled=!occupied&&prompt.isNotBlank()&&(if(mode=="local")ready else cloudEnabled),modifier=Modifier.weight(1f)){Text("Invia")}
                            }
                        }
                    }
                }
            }
            if(showLicense)androidx.compose.ui.window.Dialog(onDismissRequest={showLicense=false},properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false)){
                BoxWithConstraints(Modifier.fillMaxWidth().padding(20.dp),contentAlignment=Alignment.Center){
                    val available=maxHeight
                    Surface(Modifier.widthIn(max=560.dp).fillMaxWidth().heightIn(max=available),shape=RoundedCornerShape(26.dp),color=colors.surfaceContainer,border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){
                        Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                            Text("Condizioni di Gemma",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                            Text("L'uso del modello è gratuito e soggetto alle condizioni di Google, incluse le restrizioni d'uso. Non serve un account.",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                            if(loadingLicense)LinearProgressIndicator(Modifier.fillMaxWidth())
                            if(licenseError.isNotBlank()){
                                Text(licenseError,style=MaterialTheme.typography.bodyMedium)
                                OutlinedButton(onClick={loadingLicense=true;licenseError="";scope.launch{
                                    val result=withContext(Dispatchers.IO){runCatching{GemmaLicense.read(this@MainActivity)}}
                                    result.onSuccess{license=it}.onFailure{licenseError="Condizioni non disponibili. Riprova."};loadingLicense=false
                                }},modifier=Modifier.fillMaxWidth()){Text("Riprova")}
                            }
                            if(license.isNotEmpty())Surface(shape=RoundedCornerShape(16.dp),color=colors.surface,modifier=Modifier.weight(1f,fill=false).fillMaxWidth()){
                                Text(license,Modifier.verticalScroll(rememberScrollState()).padding(14.dp),style=MaterialTheme.typography.bodySmall)
                            }
                            if(licenseAccepted&&!importAfterConsent){
                                Button(onClick={showLicense=false},modifier=Modifier.fillMaxWidth()){Text("Chiudi")}
                            }else{
                                Button(onClick={
                                    val result=runCatching{GemmaLicense.accept(this@MainActivity,license)}
                                    result.onSuccess{
                                        licenseAccepted=true;showLicense=false
                                        if(importAfterConsent)picker.launch(arrayOf("*/*")) else ModelDownload.start(this@MainActivity)
                                    }.onFailure{licenseError="Impossibile salvare il consenso. Riprova."}
                                },enabled=license.isNotBlank()&&!loadingLicense,modifier=Modifier.fillMaxWidth()){Text(if(importAfterConsent)"Accetta e importa" else "Accetta e scarica")}
                                TextButton(onClick={showLicense=false},modifier=Modifier.fillMaxWidth()){Text("Annulla")}
                            }
                        }
                    }
                }
            }
            if(showGeminiSetup)GeminiSetupDialog(this@MainActivity,onDismiss={showGeminiSetup=false},onChanged={
                configured=CloudEngine.configured(this@MainActivity)
                sourceLabel=GeminiConfiguration.label(this@MainActivity)
                googleAvailable=GeminiConfiguration.webClientId(this@MainActivity)!=null
                cloudEnabled=false;mode="local";messages.clear()
                Clients.packages.keys.forEach{cloudGrants[it]=CloudEngine.allowed(this@MainActivity,it)}
                cloudMessage=if(configured)"Configurazione salvata. Attiva Gemini per verificarla." else "Configurazione personale rimossa."
            })
            if(cloudConsent)AlertDialog(
                onDismissRequest={cloudConsent=false},
                title={Text(if(cloudGoogle)"Accedi con Google" else "Attivare Gemini online?")},
                text={Text("Google elaborerà le richieste esplicite. Verrà inviata una richiesta di prova senza dati delle altre app. "+(if(cloudGoogle)"Scegli il tuo account nella schermata sicura di Android. " else "Non devi inserire email o password. ")+"Gemma resta offline. Nessuna fatturazione viene attivata.")},
                confirmButton={TextButton(onClick={
                    cloudConsent=false;activating=true;cloudMessage="Verifica di Gemini in corso…"
                    val signIn=cloudGoogle
                    scope.launch {
                        var accountSelected=!signIn
                        val result=runCatching {
                            val token=if(signIn)GoogleAccount.token(this@MainActivity,requireNotNull(GeminiConfiguration.webClientId(this@MainActivity)))else null
                            accountSelected=true
                            withContext(Dispatchers.IO){CloudEngine.activate(this@MainActivity,token)}
                        }
                        activating=false;cloudEnabled=CloudEngine.enabled(this@MainActivity)
                        if(result.isSuccess&&cloudEnabled){mode="auto";cloudMessage="Gemini attivo · verifica riuscita"}
                        else cloudMessage=if(!accountSelected)"Accesso Google non completato." else "Verifica non riuscita. Controlla configurazione, connessione e quota gratuita."
                    }
                }){Text(if(cloudGoogle)"Continua con Google" else "Verifica e attiva")}},
                dismissButton={TextButton(onClick={cloudConsent=false}){Text("Annulla")}}
            )
            if(askClient&&requestingPackage!=null)AlertDialog(onDismissRequest={askClient=false},title={Text("Collega "+Clients.packages[requestingPackage])},text={Text("Autorizzi questa app a usare MDO AI? Gemma lavora sul dispositivo. L’accesso a Gemini può essere autorizzato separatamente nella scheda Modello.")},confirmButton={TextButton(onClick={runCatching{Clients.set(this@MainActivity,requestingPackage,true)}.onSuccess{grants[requestingPackage]=true;setResult(RESULT_OK)};askClient=false;tab=1;if(ready)finish()}){Text("Consenti")}},dismissButton={TextButton(onClick={askClient=false;setResult(RESULT_CANCELED);finish()}){Text("Non ora")}})
            if(remove)AlertDialog(onDismissRequest={remove=false},title={Text("Rimuovere il modello?")},text={Text("Libera circa 584 MB. Potrai importarlo di nuovo.")},confirmButton={TextButton(onClick={remove=false;ModelDownload.reset();busy=true;scope.launch{val result=withContext(Dispatchers.IO){runCatching{LocalEngine.delete(this@MainActivity)}};ready=LocalEngine.ready(this@MainActivity);busy=false;messages.clear();status=result.fold({if(ready)"Impossibile rimuovere il modello" else "Modello rimosso"},{it.message.orEmpty()})}}){Text("Rimuovi")}},dismissButton={TextButton(onClick={remove=false}){Text("Annulla")}})
        }
    }
}
