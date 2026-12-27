package it.mdovideo.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);enableEdgeToEdge();setContent{Screen()}}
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
        var prompt by rememberSaveable{mutableStateOf("")}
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
        var routerConfigured by remember{mutableStateOf(RouterEngine.configured(this))}
        var routerEnabled by remember{mutableStateOf(RouterEngine.enabled(this))}
        var freeEnabled by remember{mutableStateOf(RouterEngine.freeEnabled(this))}
        var showFreeConsent by remember{mutableStateOf(false)}
        var showRouterSetup by remember{mutableStateOf(false)}
        var removeRouter by remember{mutableStateOf(false)}
        val routerGrants=remember{mutableStateMapOf<String,Boolean>()}
        val freeGrants=remember{mutableStateMapOf<String,Boolean>()}
        val visionGrants=remember{mutableStateMapOf<String,Boolean>()}
        val dataGrants=remember{mutableStateMapOf<String,Boolean>()}
        val offlineModes=remember{mutableStateMapOf<String,Boolean>()}
        val chatPrefs=remember{getSharedPreferences("chat_ui",MODE_PRIVATE)}
        var mode by rememberSaveable{mutableStateOf(ChatPolicy.preferredMode(chatPrefs.getString("mode",null),ready,cloudEnabled,routerEnabled,freeEnabled))}
        LaunchedEffect(ready,cloudEnabled,routerEnabled,freeEnabled){mode=ChatPolicy.preferredMode(mode,ready,cloudEnabled,routerEnabled,freeEnabled)}
        var activating by remember{mutableStateOf(false)}
        var cloudMessage by remember{mutableStateOf("")}
        val requestingPackage=remember{callingPackage?.takeIf{it in Clients.packages}}
        var askClient by rememberSaveable{mutableStateOf(requestingPackage!=null&&!Clients.allowed(this,requestingPackage))}
        var cloudConsent by rememberSaveable{mutableStateOf(false)}
        LaunchedEffect(Unit){Clients.packages.keys.forEach{grants[it]=Clients.allowed(this@MainActivity,it);cloudGrants[it]=CloudEngine.allowed(this@MainActivity,it);routerGrants[it]=RouterEngine.allowed(this@MainActivity,it);freeGrants[it]=RouterEngine.freeAllowed(this@MainActivity,it);visionGrants[it]=Clients.visionAllowed(this@MainActivity,it);dataGrants[it]=Clients.dataAllowed(this@MainActivity,it);offlineModes[it]=Clients.offlineOnly(this@MainActivity,it)}}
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
        val colors=if(isSystemInDarkTheme())darkColorScheme(primary=Color(0xFFA8ECDC),onPrimary=Color(0xFF123B36),primaryContainer=Color(0xFF17483F),onPrimaryContainer=Color(0xFFB9F5DD),background=Color(0xFF101B19),surface=Color(0xFF101B19),surfaceContainer=Color(0xFF1E2C29),surfaceContainerHigh=Color(0xFF243631),surfaceContainerHighest=Color(0xFF29413C),secondaryContainer=Color(0xFF29413C),onSecondaryContainer=Color(0xFFD8EDE6),outlineVariant=Color(0xFF344C46))else lightColorScheme(primary=Color(0xFF176B58),onPrimary=Color.White,primaryContainer=Color(0xFFD4F7E9),onPrimaryContainer=Color(0xFF153D34),background=Color(0xFFF4F9F6),surface=Color(0xFFF4F9F6),surfaceContainer=Color(0xFFE7F0EB),surfaceContainerHigh=Color(0xFFE1ECE5),surfaceContainerHighest=Color(0xFFDDECE4),secondaryContainer=Color(0xFFDDECE4),onSecondaryContainer=Color(0xFF234139),outlineVariant=Color(0xFFC5D5CD))
        val keyboardOpen=WindowInsets.ime.getBottom(LocalDensity.current)>0
        val focus=LocalFocusManager.current
        val canSend=!occupied&&!activating&&prompt.isNotBlank()&&ChatPolicy.engineOrder(mode,ready,cloudEnabled,routerEnabled,freeEnabled).isNotEmpty()
        fun selectMode(next:String){
            if(occupied||mode==next)return
            if(next=="free"&&!freeEnabled){showFreeConsent=true;return}
            // Switching engines starts a new chat; private history is not migrated to other providers.
            messages.clear();status="";mode=next
            chatPrefs.edit().putString("mode",next).apply()
        }
        fun submit(){
            val input=prompt.trim()
            if(!canSend||input.isEmpty()||busy)return
            val history=ChatPolicy.completed(messages.toList())
            val selectedMode=mode
            val allowCloudAtSend=cloudEnabled
            val allowRouterAtSend=routerEnabled
            val allowFreeAtSend=freeEnabled
            prompt="";status="";messages.add("Tu" to input);busy=true
            focus.clearFocus()
            scope.launch{
                val answer=withContext(Dispatchers.IO){
                    runCatching{SharedInference.generateChat(this@MainActivity,input,history,selectedMode,allowCloudAtSend,allowRouterAtSend,allowFreeAtSend)}
                }
                answer.onSuccess{
                    messages.add(it.engine to it.text)
                    if(it.fallback)status="Modello prioritario non disponibile · risposta generata da "+it.engine+"."
                }.onFailure{
                    // Leave a recoverable draft instead of a dead-end user turn.
                    if(messages.lastOrNull()==("Tu" to input))messages.removeAt(messages.lastIndex)
                    if(prompt.isBlank())prompt=input
                    status=it.message?:"Risposta non disponibile. Riprova."
                }
                busy=false
            }
        }
        MaterialTheme(colorScheme=colors){
            Scaffold(
                modifier=Modifier.fillMaxSize().imePadding(),
                containerColor=colors.background,
                contentWindowInsets=WindowInsets.safeDrawing,
                bottomBar={
                    if(!keyboardOpen)Surface(modifier=Modifier.navigationBarsPadding().padding(horizontal=14.dp,vertical=8.dp),
                        shape=RoundedCornerShape(26.dp),color=colors.surfaceContainer,
                        border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){
                        NavigationBar(containerColor=Color.Transparent,windowInsets=WindowInsets(0,0,0,0)){
                            val navColors=NavigationBarItemDefaults.colors(indicatorColor=colors.primaryContainer,selectedIconColor=colors.onPrimaryContainer,selectedTextColor=colors.primary,unselectedIconColor=colors.onSurfaceVariant,unselectedTextColor=colors.onSurfaceVariant)
                            NavigationBarItem(selected=tab==0,onClick={tab=0;status=""},icon={Icon(Icons.Default.Star,null)},label={Text("Chat")},colors=navColors)
                            NavigationBarItem(selected=tab==1,onClick={tab=1;focus.clearFocus()},icon={Icon(Icons.Default.Settings,null)},label={Text("Modello")},colors=navColors)
                        }
                    }
                }
            ){insets->
                Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),contentAlignment=Alignment.TopCenter){
                    Column(Modifier.widthIn(max=760.dp).fillMaxHeight().fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),
                        verticalArrangement=Arrangement.spacedBy(if(keyboardOpen)6.dp else 12.dp)){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                            Image(painterResource(R.drawable.ai_icon),null,Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)))
                            Column(Modifier.weight(1f)){
                                Text(if(tab==1)"Modelli AI" else "MDO AI",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                                if(!keyboardOpen)Text(when{
                                    tab==1->"Configurazione e app collegate"
                                    mode=="free"&&freeEnabled->"Online gratis · OpenRouter"
                                    mode=="router"&&routerEnabled->"Gemma 4 · online"
                                    mode=="cloud"&&cloudEnabled->"Gemini · online"
                                    mode=="auto"&&freeEnabled->"Auto · online gratis"
                                    mode=="auto"&&routerEnabled->"Auto · Gemma 4 online"
                                    mode=="auto"&&cloudEnabled->if(ready)"Auto · Gemini con alternativa locale" else "Auto · Gemini online"
                                    ready->"Gemma 3 1B · offline"
                                    else->"Configura un modello"
                                },style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                            }
                            if(tab==0)FilledTonalIconButton(onClick={messages.clear();prompt="";status="";focus.clearFocus()},
                                enabled=!occupied&&(messages.isNotEmpty()||prompt.isNotBlank()),
                                colors=IconButtonDefaults.filledTonalIconButtonColors(containerColor=colors.surfaceContainer,contentColor=colors.primary)){
                                Icon(Icons.Default.Add,"Nuova conversazione")
                            }
                        }
                        if(tab==1||(!ready&&!cloudEnabled&&!routerEnabled)){
                            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                            Card(shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=colors.surfaceContainer),border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
                                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                    Text("Gemma 4 online",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                                    Text("31B / 26B",style=MaterialTheme.typography.labelLarge,color=colors.primary)
                                }
                                Text(if(routerEnabled)"Chiave verificata · OpenRouter" else "Gratuito · nessun download",style=MaterialTheme.typography.bodyMedium,color=colors.primary)
                                Text("Due varianti gratuite: 31B e 26B. Se la prima non è disponibile, viene provata la seconda. I messaggi vengono elaborati da OpenRouter e dai suoi fornitori.",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                                Button(onClick={
                                    if(routerEnabled){
                                        RouterEngine.disable(this@MainActivity);routerEnabled=false;freeEnabled=false
                                        mode=ChatPolicy.preferredMode("auto",ready,cloudEnabled,false);messages.clear();status=""
                                        chatPrefs.edit().putString("mode",mode).apply()
                                    }else showRouterSetup=true
                                },enabled=!occupied&&!activating,modifier=Modifier.fillMaxWidth()){Text(if(routerEnabled)"Disattiva Gemma 4" else if(routerConfigured)"Verifica e attiva" else "Configura Gemma 4")}
                                if(routerEnabled)Text("Tentativi disponibili nel limite locale oggi: "+RouterEngine.remaining(this@MainActivity)+" / "+RouterEngine.DAILY_LIMIT+". OpenRouter può applicare limiti ulteriori.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                if(routerEnabled){
                                    HorizontalDivider(color=colors.outlineVariant)
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f)){
                                            Text("Altri modelli gratuiti",style=MaterialTheme.typography.titleSmall)
                                            Text("Usa il modello gratuito disponibile in Auto e Gratis. Solo nella chat MDO AI.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                        }
                                        Switch(checked=freeEnabled,enabled=!occupied&&!activating,onCheckedChange={v->
                                            if(v)showFreeConsent=true else{
                                                RouterEngine.setFreeEnabled(this@MainActivity,false);freeEnabled=false
                                                messages.clear();status="";if(mode=="free")mode="router"
                                                chatPrefs.edit().putString("mode",mode).apply()
                                            }
                                        })
                                    }
                                }
                                if(routerConfigured)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                                    TextButton(onClick={showRouterSetup=true},enabled=!occupied&&!activating){Text("Sostituisci chiave")}
                                    TextButton(onClick={removeRouter=true},enabled=!occupied&&!activating){Text("Rimuovi chiave")}
                                }
                            }}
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
                                    else if(cloudEnabled){CloudEngine.setEnabled(this@MainActivity,false);cloudEnabled=false;mode=ChatPolicy.preferredMode("auto",ready,false,routerEnabled,freeEnabled);messages.clear();status="";cloudMessage=""}
                                    else{cloudGoogle=false;cloudConsent=true}
                                },enabled=!occupied&&!activating,modifier=Modifier.fillMaxWidth()){Text(if(!configured)"Configura Gemini" else if(cloudEnabled)"Disattiva Gemini" else "Attiva Gemini")}
                                if(configured)TextButton(onClick={showGeminiSetup=true},enabled=!occupied&&!activating,modifier=Modifier.fillMaxWidth()){Text("Configurazione Gemini")}
                                if(configured&&googleAvailable)OutlinedButton(onClick={cloudGoogle=true;cloudConsent=true},enabled=!occupied&&!activating,modifier=Modifier.fillMaxWidth()){Text("Accedi con Google")}
                                if(activating)LinearProgressIndicator(Modifier.fillMaxWidth())
                                if(cloudMessage.isNotBlank())Text(cloudMessage,style=MaterialTheme.typography.bodySmall)
                                if(cloudEnabled) Text("Richieste disponibili oggi: "+CloudEngine.remaining(this@MainActivity)+" / 15 · condivise tra le app.",style=MaterialTheme.typography.bodySmall)
                            }}
                            if(tab==1||(!ready&&!cloudEnabled&&!routerEnabled))Card(shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=colors.surfaceContainer),border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){Column(Modifier.padding(16.dp)){
                                Text("App collegate",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                                Text("Un’unica configurazione. Auto sceglie i motori già autorizzati, senza concedere nuovi accessi a foto o dati.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                OutlinedButton(onClick={runCatching{Clients.packages.keys.filter{it!="it.mdovideo.skip"&&Clients.allowed(this@MainActivity,it)}.forEach{Clients.setOffline(this@MainActivity,it,false);offlineModes[it]=false}}.onFailure{status=it.message.orEmpty()}},modifier=Modifier.fillMaxWidth(),enabled=grants.any{(pkg,allowed)->allowed&&pkg!="it.mdovideo.skip"}){Text("Imposta Auto per tutte le app collegate")}
                                Text("Le app aggiornate seguono la modalità qui impostata.",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                Clients.packages.forEach{(pkg,name)->
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        Text(name,Modifier.weight(1f))
                                        Switch(checked=grants[pkg]==true,enabled=Clients.fingerprint(this@MainActivity,pkg)!=null,onCheckedChange={v->runCatching{Clients.set(this@MainActivity,pkg,v)}.onSuccess{grants[pkg]=v;if(!v){CloudEngine.setAllowed(this@MainActivity,pkg,false);cloudGrants[pkg]=false;RouterEngine.setAllowed(this@MainActivity,pkg,false);routerGrants[pkg]=false;RouterEngine.setFreeAllowed(this@MainActivity,pkg,false);freeGrants[pkg]=false;Clients.setVision(this@MainActivity,pkg,false);visionGrants[pkg]=false;dataGrants[pkg]=false;offlineModes[pkg]=false}else{offlineModes[pkg]=Clients.offlineOnly(this@MainActivity,pkg);dataGrants[pkg]=Clients.dataAllowed(this@MainActivity,pkg)}}.onFailure{status=it.message.orEmpty()}})
                                    }
                                    if(grants[pkg]==true&&pkg!="it.mdovideo.skip"){
                                        Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                                            Column(Modifier.weight(1f)){
                                                Text(if(offlineModes[pkg]==true)"Solo offline" else "MDO AI Auto",style=MaterialTheme.typography.bodyMedium)
                                                Text(if(offlineModes[pkg]==true)"Blocca ogni richiesta online di questa app." else "Seleziona automaticamente i motori autorizzati.",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                            }
                                            Switch(checked=offlineModes[pkg]!=true,onCheckedChange={v->runCatching{Clients.setOffline(this@MainActivity,pkg,!v)}.onSuccess{offlineModes[pkg]=!v}.onFailure{status=it.message.orEmpty()}})
                                        }
                                    }
                                    if(routerConfigured&&grants[pkg]==true&&pkg!="it.mdovideo.skip"){
                                        Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                                            Column(Modifier.weight(1f)){
                                                Text("Gemma 4 online",style=MaterialTheme.typography.bodySmall)
                                                Text("Invia le richieste a OpenRouter",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                            }
                                            Switch(checked=routerGrants[pkg]==true,enabled=routerEnabled||routerGrants[pkg]==true,onCheckedChange={v->runCatching{RouterEngine.setAllowed(this@MainActivity,pkg,v)}.onSuccess{routerGrants[pkg]=v}.onFailure{status="Impossibile aggiornare il consenso."}})
                                        }
                                    }
                                    if(routerConfigured&&grants[pkg]==true&&pkg!="it.mdovideo.skip")Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f)){
                                            Text("Gratis · altri modelli",style=MaterialTheme.typography.bodySmall)
                                            Text("Invia il testo ai fornitori gratuiti di OpenRouter",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                        }
                                        Switch(checked=freeGrants[pkg]==true,enabled=routerEnabled||freeGrants[pkg]==true,onCheckedChange={v->runCatching{RouterEngine.setFreeAllowed(this@MainActivity,pkg,v)}.onSuccess{freeGrants[pkg]=v}.onFailure{status="Impossibile aggiornare il consenso."}})
                                    }
                                    if(configured&&grants[pkg]==true&&pkg!="it.mdovideo.skip")Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                                        Text("Gemini online",Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                                        Switch(checked=cloudGrants[pkg]==true,enabled=cloudEnabled||cloudGrants[pkg]==true,onCheckedChange={v->runCatching{CloudEngine.setAllowed(this@MainActivity,pkg,v)}.onSuccess{cloudGrants[pkg]=v}.onFailure{status=it.message.orEmpty()}})
                                    }
                                    if(grants[pkg]==true&&pkg!="it.mdovideo.skip")Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f)){
                                            Text("Foto online",style=MaterialTheme.typography.bodySmall)
                                            Text("Consenti l'elaborazione delle foto dai motori online autorizzati, solo su richiesta dell'app.",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                        }
                                        Switch(checked=visionGrants[pkg]==true,onCheckedChange={v->runCatching{Clients.setVision(this@MainActivity,pkg,v)}.onSuccess{visionGrants[pkg]=v}.onFailure{status="Impossibile aggiornare il consenso."}})
                                    }
                                    if(grants[pkg]==true&&pkg in setOf("app.acqua","com.promptbox"))Row(Modifier.fillMaxWidth().padding(start=12.dp),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f)){
                                            Text(if(pkg=="app.acqua")"Riepilogo diario online" else "Documenti online",style=MaterialTheme.typography.bodySmall)
                                            Text(if(pkg=="app.acqua")"Consenti l’uso del riepilogo delle bevute e dell’obiettivo nella chat online." else "Consenti l’elaborazione del testo degli allegati della chat online.",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                        }
                                        Switch(checked=dataGrants[pkg]==true,onCheckedChange={v->runCatching{Clients.setData(this@MainActivity,pkg,v)}.onSuccess{dataGrants[pkg]=v}.onFailure{status="Impossibile aggiornare il consenso."}})
                                    }
                                    if(pkg=="it.mdovideo.skip"&&grants[pkg]==true)Text("Solo offline per le analisi in background.",style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                }
                            }}
                            }
                        }else{
                            if((cloudEnabled||routerEnabled)&&!keyboardOpen){
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    listOf("auto" to "Auto","free" to "Gratis","router" to "Gemma 4","cloud" to "Gemini","local" to "Offline").filter{(value,_)->value=="auto"||((value=="router"||value=="free")&&routerEnabled)||(value=="cloud"&&cloudEnabled)||(value=="local"&&ready)}.forEach{(value,label)->
                                        FilterChip(selected=mode==value,onClick={selectMode(value)},label={Text(label)},enabled=!occupied&&(value!="local"||ready),
                                            shape=RoundedCornerShape(24.dp),colors=FilterChipDefaults.filterChipColors(selectedContainerColor=colors.primaryContainer,selectedLabelColor=colors.onPrimaryContainer))
                                    }
                                }
                            }
                            val chatScroll=rememberLazyListState()
                            LaunchedEffect(messages.size,busy,keyboardOpen){
                                if(messages.isNotEmpty())chatScroll.animateScrollToItem(if(busy)messages.size else messages.lastIndex)
                            }
                            LazyColumn(Modifier.weight(1f).fillMaxWidth(),state=chatScroll,contentPadding=PaddingValues(vertical=10.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
                                if(messages.isEmpty()&&!busy)item{
                                    Column(Modifier.fillParentMaxHeight().fillMaxWidth().padding(horizontal=12.dp,vertical=12.dp),
                                        verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
                                        if(!keyboardOpen){
                                            Image(painterResource(R.drawable.ai_icon),null,Modifier.size(64.dp).clip(RoundedCornerShape(19.dp)))
                                            Spacer(Modifier.height(16.dp))
                                        }
                                        Text("Come posso aiutarti?",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                                        Spacer(Modifier.height(8.dp))
                                        Text(when(mode){
                                            "free"->"OpenRouter sceglie un modello gratuito disponibile, senza download."
                                            "router"->"Gemma 4 risponde online, senza scaricare il modello."
                                            "cloud"->"Gemini elabora le domande online."
                                            "auto"->if(freeEnabled)"Modello gratuito online, con gli altri motori attivi come alternativa." else if(routerEnabled)"Gemma 4 online, con gli altri modelli attivi come alternativa." else if(ready)"Gemini online, con Gemma offline se disponibile." else "Gemini elabora le domande online."
                                            else->"Gemma 1B lavora sul dispositivo. È un modello leggero e può sbagliare."
                                        },style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                                    }
                                }
                                items(messages){(who,message)->ChatMessage(who,message)}
                                if(busy)item{
                                    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                        CircularProgressIndicator(modifier=Modifier.size(20.dp),strokeWidth=2.dp)
                                        Text("Sto preparando la risposta…",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    }
                                }
                            }
                            if(status.isNotBlank()){
                                Surface(shape=RoundedCornerShape(14.dp),color=colors.surfaceContainer){
                                    Text(status,modifier=Modifier.fillMaxWidth().padding(10.dp),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                }
                            }
                            Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(26.dp),color=colors.surfaceContainer,
                                border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){
                                Row(Modifier.fillMaxWidth().padding(start=4.dp,end=6.dp,top=3.dp,bottom=3.dp),verticalAlignment=Alignment.CenterVertically){
                                    TextField(
                                        value=prompt,onValueChange={if(it.length<=2000)prompt=it},
                                        modifier=Modifier.weight(1f).onPreviewKeyEvent{event->
                                            if(event.key==Key.Enter&&event.type==KeyEventType.KeyDown&&!event.isShiftPressed){if(canSend)submit();canSend}else false
                                        },
                                        placeholder={Text("Scrivi un messaggio")},
                                        enabled=!occupied, minLines=1,maxLines=4,
                                        keyboardOptions=KeyboardOptions(capitalization=KeyboardCapitalization.Sentences,imeAction=ImeAction.Send),
                                        keyboardActions=KeyboardActions(onSend={submit()}),
                                        colors=TextFieldDefaults.colors(
                                            focusedContainerColor=Color.Transparent,unfocusedContainerColor=Color.Transparent,disabledContainerColor=Color.Transparent,
                                            focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,disabledIndicatorColor=Color.Transparent
                                        )
                                    )
                                    FilledIconButton(onClick={submit()},enabled=canSend,modifier=Modifier.size(44.dp),
                                        colors=IconButtonDefaults.filledIconButtonColors(containerColor=colors.primary,contentColor=colors.onPrimary)){
                                        Icon(Icons.Default.Send,"Invia messaggio",modifier=Modifier.size(21.dp))
                                    }
                                }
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
            if(showFreeConsent)AlertDialog(
                onDismissRequest={showFreeConsent=false},
                title={Text("Usare altri modelli gratuiti?")},
                text={Text("OpenRouter sceglierà un modello gratuito disponibile, anche diverso da Gemma. I messaggi saranno elaborati dai fornitori di OpenRouter; il modello utilizzato comparirà nella risposta. Nessun modello a pagamento. L'autorizzazione vale solo per la chat MDO AI.")},
                confirmButton={TextButton(onClick={
                    RouterEngine.setFreeEnabled(this@MainActivity,true);freeEnabled=true;showFreeConsent=false
                    messages.clear();status="";mode="free";tab=0
                    chatPrefs.edit().putString("mode","free").apply()
                }){Text("Attiva Gratis")}},
                dismissButton={TextButton(onClick={showFreeConsent=false}){Text("Annulla")}}
            )
            if(showRouterSetup)RouterSetupDialog(this@MainActivity,onDismiss={showRouterSetup=false},onChanged={quota->
                routerConfigured=RouterEngine.configured(this@MainActivity)
                routerEnabled=RouterEngine.enabled(this@MainActivity)
                freeEnabled=RouterEngine.freeEnabled(this@MainActivity)
                Clients.packages.keys.forEach{routerGrants[it]=RouterEngine.allowed(this@MainActivity,it);freeGrants[it]=RouterEngine.freeAllowed(this@MainActivity,it)}
                if(routerEnabled){mode="router";chatPrefs.edit().putString("mode","router").apply();messages.clear();status=when{quota==0->"Chiave verificata. Quota gratuita dell’account OpenRouter esaurita: riprova dopo il ripristino.";quota!=null->"Chiave verificata · "+quota+" richieste gratuite nell’account. Invia un messaggio per provare Gemma 4.";else->"Chiave verificata. Invia un messaggio per provare Gemma 4."};tab=0}
            })
            if(removeRouter)AlertDialog(
                onDismissRequest={removeRouter=false},
                title={Text("Rimuovere la chiave OpenRouter?")},
                text={Text("Disattiva Gemma 4 su questo dispositivo e revoca tutte le autorizzazioni OpenRouter delle app collegate. Non revoca la chiave dal tuo account OpenRouter.")},
                confirmButton={TextButton(onClick={
                    RouterEngine.remove(this@MainActivity);routerConfigured=false;routerEnabled=false;freeEnabled=false;removeRouter=false
                    Clients.packages.keys.forEach{routerGrants[it]=false;freeGrants[it]=false}
                    messages.clear();status="";mode=ChatPolicy.preferredMode("auto",ready,cloudEnabled,false)
                    chatPrefs.edit().putString("mode",mode).apply()
                }){Text("Rimuovi")}},
                dismissButton={TextButton(onClick={removeRouter=false}){Text("Annulla")}}
            )
            if(showGeminiSetup)GeminiSetupDialog(this@MainActivity,onDismiss={showGeminiSetup=false},onChanged={
                configured=CloudEngine.configured(this@MainActivity)
                sourceLabel=GeminiConfiguration.label(this@MainActivity)
                googleAvailable=GeminiConfiguration.webClientId(this@MainActivity)!=null
                cloudEnabled=false;mode=ChatPolicy.preferredMode("auto",ready,false,routerEnabled,freeEnabled);messages.clear()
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
                        if(result.isSuccess&&cloudEnabled){mode="auto";chatPrefs.edit().putString("mode","auto").apply();messages.clear();status="";cloudMessage="Gemini attivo · verifica riuscita"}
                        else cloudMessage=if(!accountSelected)"Accesso Google non completato." else "Verifica non riuscita. Controlla configurazione, connessione e quota gratuita."
                    }
                }){Text(if(cloudGoogle)"Continua con Google" else "Verifica e attiva")}},
                dismissButton={TextButton(onClick={cloudConsent=false}){Text("Annulla")}}
            )
            if(askClient&&requestingPackage!=null)AlertDialog(onDismissRequest={askClient=false},title={Text("Collega "+Clients.packages[requestingPackage])},text={Text("Autorizzi questa app a usare MDO AI? Gemma lavora sul dispositivo. I motori online e l’invio di immagini richiedono autorizzazioni separate nella scheda Modello.")},confirmButton={TextButton(onClick={runCatching{Clients.set(this@MainActivity,requestingPackage,true)}.onSuccess{grants[requestingPackage]=true;setResult(RESULT_OK)};askClient=false;tab=1;if(ready)finish()}){Text("Consenti")}},dismissButton={TextButton(onClick={askClient=false;setResult(RESULT_CANCELED);finish()}){Text("Non ora")}})
            if(remove)AlertDialog(onDismissRequest={remove=false},title={Text("Rimuovere il modello?")},text={Text("Libera circa 584 MB. Potrai importarlo di nuovo.")},confirmButton={TextButton(onClick={remove=false;ModelDownload.reset();busy=true;scope.launch{val result=withContext(Dispatchers.IO){runCatching{LocalEngine.delete(this@MainActivity)}};ready=LocalEngine.ready(this@MainActivity);busy=false;messages.clear();status=result.fold({if(ready)"Impossibile rimuovere il modello" else "Modello rimosso"},{it.message.orEmpty()})}}){Text("Rimuovi")}},dismissButton={TextButton(onClick={remove=false}){Text("Annulla")}})
        }
    }
}

/** Distinct user and assistant messages; the engine is visible on each answer. */
@Composable private fun ChatMessage(who:String,message:String){
    val colors=MaterialTheme.colorScheme
    if(who=="Tu"){
        BoxWithConstraints(Modifier.fillMaxWidth()){
            Surface(Modifier.align(Alignment.CenterEnd).widthIn(max=maxWidth*0.86f),
                shape=RoundedCornerShape(topStart=22.dp,topEnd=22.dp,bottomStart=22.dp,bottomEnd=6.dp),
                color=colors.primaryContainer,contentColor=colors.onPrimaryContainer){
                SelectionContainer{Text(message,Modifier.padding(horizontal=15.dp,vertical=11.dp),style=MaterialTheme.typography.bodyLarge)}
            }
        }
    }else{
        Column(Modifier.fillMaxWidth().padding(end=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Image(painterResource(R.drawable.ai_icon),null,Modifier.size(25.dp).clip(RoundedCornerShape(8.dp)))
                Text(when {who=="Gemma"->"Gemma · offline";who.startsWith("Gemma 4")||who.startsWith("OpenRouter · ")->who+" · online";else->"Gemini · online"},style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.SemiBold,color=colors.primary)
            }
            SelectionContainer{Text(message,Modifier.padding(start=2.dp),style=MaterialTheme.typography.bodyLarge,color=colors.onSurface)}
        }
    }
}
