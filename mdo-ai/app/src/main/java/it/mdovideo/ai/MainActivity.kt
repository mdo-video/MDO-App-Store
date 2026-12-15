package it.mdovideo.ai

import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
        var token by remember{mutableStateOf("")}
        var access by rememberSaveable{mutableStateOf(false)}
        var accessStep by rememberSaveable{mutableIntStateOf(0)}
        var advanced by rememberSaveable{mutableStateOf(false)}
        val occupied=busy||download.busy
        LaunchedEffect(download.complete,download.needsAccess){
            if(download.complete){ready=LocalEngine.ready(this@MainActivity);access=false;accessStep=0;token=""}
            if(download.needsAccess)access=true
        }
        var status by remember{mutableStateOf("")}
        var progress by remember{mutableLongStateOf(0)}
        var prompt by remember{mutableStateOf("")}
        var remove by remember{mutableStateOf(false)}
        var tab by rememberSaveable{mutableIntStateOf(0)}
        val messages=remember{mutableStateListOf<Pair<String,String>>()}
        val grants=remember{mutableStateMapOf<String,Boolean>()}
        LaunchedEffect(Unit){Clients.packages.keys.forEach{grants[it]=Clients.allowed(this@MainActivity,it)}}
        val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
            if(uri!=null&&!occupied){
                ModelDownload.reset();token="";busy=true;status="Importazione e verifica del modello";progress=0
                scope.launch{
                    val result=withContext(Dispatchers.IO){runCatching{LocalEngine.importModel(this@MainActivity,uri){n->runOnUiThread{progress=n}}}}
                    ready=LocalEngine.ready(this@MainActivity);busy=false
                    if(ready){access=false;accessStep=0}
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
                        Text(if(ready)"Gemma 3 1B · Locale · Offline" else "Gemma 3 1B · Modello da scaricare",color=colors.onSurfaceVariant)
                        if(tab==1||!ready){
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
                                    access->{
                                        HorizontalDivider(color=colors.outlineVariant)
                                        Text("Attiva Gemma",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                                        LinearProgressIndicator(progress={((accessStep+1).coerceIn(1,3))/3f},modifier=Modifier.fillMaxWidth())
                                        Text(if(accessStep==3)"Download dal browser" else "Passaggio ${(accessStep+1).coerceIn(1,3)} di 3",style=MaterialTheme.typography.labelMedium,color=colors.primary)
                                        when(accessStep){
                                            0->{
                                                Text("Accedi e accetta la licenza",fontWeight=FontWeight.SemiBold)
                                                Text("Nel sito che si apre:",style=MaterialTheme.typography.bodyMedium)
                                                Text("1. Tocca Log In (oppure Sign Up se non hai un account).\n2. Dopo l'accesso, apri la pagina Gemma e leggi le condizioni.\n3. Tocca Agree and send request to access repo, o il pulsante di accettazione mostrato.\n4. Torna qui con Indietro o App recenti.",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                                                Button(onClick={startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(LocalEngine.modelPage)))},modifier=Modifier.fillMaxWidth()){Text("Apri Hugging Face")}
                                                OutlinedButton(onClick={accessStep=1},modifier=Modifier.fillMaxWidth()){Text("Ho accettato · Continua")}
                                            }
                                            1->{
                                                Text("Crea la chiave di download",fontWeight=FontWeight.SemiBold)
                                                Text("Apriremo il modulo già compilato. Controlla che il nome sia MDO-AI e che sia abilitata soltanto la lettura dei modelli pubblici con licenza (Read contents of all public gated repos you can access).\nTocca Create token, poi Copy per copiare la chiave. Torna qui.",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                                                Button(onClick={startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://huggingface.co/settings/tokens/new?displayName=MDO-AI&tokenType=fineGrained&canReadGatedRepos=true")))},modifier=Modifier.fillMaxWidth()){Text("Apri modulo già compilato")}
                                                OutlinedButton(onClick={accessStep=2},modifier=Modifier.fillMaxWidth()){Text("Ho copiato la chiave · Continua")}
                                                TextButton(onClick={accessStep=0}){Text("Indietro")}
                                            }
                                            2->{
                                                Text("Scarica e attiva",fontWeight=FontWeight.SemiBold)
                                                Text("Incolla la chiave copiata dal sito. Non verrà salvata. Il modello sarà scaricato e installato automaticamente.",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                                                OutlinedTextField(token,{token=it.take(260)},label={Text("Chiave di download")},visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth())
                                                OutlinedButton(onClick={
                                                    val clipboard=getSystemService(android.content.ClipboardManager::class.java)
                                                    val value=clipboard.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()?.trim().orEmpty()
                                                    if(value.matches(Regex("hf_[A-Za-z0-9]{10,250}"))){token=value;status=""}
                                                    else status="Non trovo una chiave valida. Torna su Hugging Face e premi Copy."
                                                },modifier=Modifier.fillMaxWidth()){Text("Incolla chiave")}
                                                Button(onClick={val key=token.trim();token="";status="";ModelDownload.start(this@MainActivity,key)},enabled=token.trim().matches(Regex("hf_[A-Za-z0-9]{10,250}"))&&!occupied,modifier=Modifier.fillMaxWidth()){Text("Scarica e attiva")}
                                                if(download.needsAccess)Text("Se il download non parte, verifica di aver accettato la licenza con lo stesso account e di aver abilitato la lettura dei modelli con licenza.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                                TextButton(onClick={accessStep=1;token=""}){Text("Indietro")}
                                            }
                                            else->{
                                                Text("Scarica senza chiave",fontWeight=FontWeight.SemiBold)
                                                Text("Dopo aver accettato la licenza, apri il download nel browser. Attendi che termini, torna qui e scegli il file .litertlm dalla cartella Download.",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                                                Button(onClick={startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(LocalEngine.modelPage+"/resolve/main/"+LocalEngine.modelName+"?download=true")))},modifier=Modifier.fillMaxWidth()){Text("Scarica nel browser")}
                                                OutlinedButton(onClick={picker.launch(arrayOf("*/*"))},enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text("Seleziona file scaricato")}
                                                TextButton(onClick={accessStep=0}){Text("Torna alla licenza")}
                                            }
                                        }
                                        if(accessStep!=3)TextButton(onClick={accessStep=3;token=""},modifier=Modifier.fillMaxWidth()){Text("Preferisco scaricare senza chiave")}
                                    }
                                    else->Button(onClick={status="";ModelDownload.start(this@MainActivity,"")},enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text("Scarica modello")}
                                }
                                if(!download.busy&&!download.needsAccess&&!download.complete&&download.message.isNotBlank())Text(download.message,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                TextButton(onClick={advanced=!advanced},enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text(if(advanced)"Nascondi altre opzioni" else "Altre opzioni")}
                                if(advanced){
                                    HorizontalDivider(color=colors.outlineVariant)
                                    TextButton(onClick={picker.launch(arrayOf("*/*"))},enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text(if(ready)"Sostituisci da file" else "Importa un file già scaricato")}
                                    if(ready)TextButton(onClick={remove=true},enabled=!occupied,modifier=Modifier.fillMaxWidth()){Text("Rimuovi modello")}
                                    if(!ready)TextButton(onClick={access=true;accessStep=0},modifier=Modifier.fillMaxWidth()){Text("Configura accesso")}
                                }
                                if(busy&&progress>0)Text("Importati "+progress/1_000_000+" MB")
                                if(status.isNotBlank())Text(status)
                            }}
                            if(tab==1||!ready)Card(shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=colors.surfaceContainer),border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){Column(Modifier.padding(16.dp)){
                                Text("App collegate",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                                Text("Scegli quali app possono usare l'assistente.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                Clients.packages.forEach{(pkg,name)->
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        Text(name,Modifier.weight(1f))
                                        Switch(checked=grants[pkg]==true,enabled=Clients.fingerprint(this@MainActivity,pkg)!=null,onCheckedChange={v->runCatching{Clients.set(this@MainActivity,pkg,v)}.onSuccess{grants[pkg]=v}.onFailure{status=it.message.orEmpty()}})
                                    }
                                }
                            }}
                            }
                        }else{
                            LazyColumn(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                if(messages.isEmpty())item{Text("Scrivi una domanda. L'elaborazione avviene sul dispositivo.")}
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
                                        val answer=withContext(Dispatchers.IO){runCatching{LocalEngine.generate(this@MainActivity,"Rispondi in italiano in modo conciso.\n"+history)}}
                                        answer.onSuccess{messages.add("Gemma" to it)}.onFailure{status=it.message?:"Errore modello"};busy=false
                                    }
                                },enabled=!occupied&&prompt.isNotBlank(),modifier=Modifier.weight(1f)){Text("Invia")}
                            }
                        }
                    }
                }
            }
            if(remove)AlertDialog(onDismissRequest={remove=false},title={Text("Rimuovere il modello?")},text={Text("Libera circa 584 MB. Potrai importarlo di nuovo.")},confirmButton={TextButton(onClick={remove=false;ModelDownload.reset();busy=true;scope.launch{val result=withContext(Dispatchers.IO){runCatching{LocalEngine.delete(this@MainActivity)}};ready=LocalEngine.ready(this@MainActivity);busy=false;messages.clear();status=result.fold({if(ready)"Impossibile rimuovere il modello" else "Modello rimosso"},{it.message.orEmpty()})}}){Text("Rimuovi")}},dismissButton={TextButton(onClick={remove=false}){Text("Annulla")}})
        }
    }
}
