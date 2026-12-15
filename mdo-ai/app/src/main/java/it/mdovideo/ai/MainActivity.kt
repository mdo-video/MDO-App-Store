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
        var status by remember{mutableStateOf("")}
        var progress by remember{mutableLongStateOf(0)}
        var prompt by remember{mutableStateOf("")}
        var remove by remember{mutableStateOf(false)}
        var tab by remember{mutableIntStateOf(0)}
        val messages=remember{mutableStateListOf<Pair<String,String>>()}
        val grants=remember{mutableStateMapOf<String,Boolean>()}
        LaunchedEffect(Unit){Clients.packages.keys.forEach{grants[it]=Clients.allowed(this@MainActivity,it)}}
        val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
            if(uri!=null&&!busy){
                busy=true;status="Importazione e verifica del modello";progress=0
                scope.launch{
                    val result=withContext(Dispatchers.IO){runCatching{LocalEngine.importModel(this@MainActivity,uri){n->runOnUiThread{progress=n}}}}
                    ready=LocalEngine.ready(this@MainActivity);busy=false
                    status=result.fold({"Gemma pronta · offline"},{it.message?:"Importazione non riuscita"})
                }
            }
        }
        val colors=if(isSystemInDarkTheme())darkColorScheme(primary=Color(0xFFA8ECDC),onPrimary=Color(0xFF123B36),background=Color(0xFF101B19),surface=Color(0xFF101B19),surfaceContainer=Color(0xFF1E2C29))else lightColorScheme(primary=Color(0xFF176B58),background=Color(0xFFF4F9F6),surface=Color(0xFFF4F9F6),surfaceContainer=Color(0xFFE7F0EB))
        MaterialTheme(colorScheme=colors){
            Scaffold(bottomBar={NavigationBar{
                NavigationBarItem(tab==0,{tab=0},{Text("✦")},label={Text("Chat")})
                NavigationBarItem(tab==1,{tab=1},{Text("⚙")},label={Text("Modello")})
            }}){insets->
                Box(Modifier.fillMaxSize().padding(insets),contentAlignment=Alignment.TopCenter){
                    Column(Modifier.widthIn(max=760.dp).fillMaxHeight().fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Text("MDO AI",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold)
                        Text(if(ready)"Gemma 3 1B · Locale · Offline" else "Gemma 3 1B · Modello da importare",color=colors.onSurfaceVariant)
                        if(tab==1||!ready){
                            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                            Card(shape=RoundedCornerShape(24.dp)){Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
                                Text("Gemma 3 1B IT · INT4",style=MaterialTheme.typography.titleLarge)
                                Text("Circa 584 MB, separati dall'app. Accetta la licenza Gemma su Hugging Face, scarica il file indicato e importalo una volta.")
                                Text(LocalEngine.modelName,style=MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick={startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(LocalEngine.modelPage)))},modifier=Modifier.fillMaxWidth()){Text("Apri modello ufficiale")}
                                Button(onClick={picker.launch(arrayOf("*/*"))},enabled=!busy,modifier=Modifier.fillMaxWidth()){Text(if(ready)"Sostituisci modello" else "Importa modello")}
                                if(ready)TextButton(onClick={remove=true},enabled=!busy){Text("Rimuovi modello")}
                                if(busy&&progress>0)Text("Importati "+progress/1_000_000+" MB")
                                if(status.isNotBlank())Text(status)
                            }}
                            if(tab==1)Card(shape=RoundedCornerShape(24.dp)){Column(Modifier.padding(16.dp)){
                                Text("Accesso dalle altre app",style=MaterialTheme.typography.titleLarge)
                                Text("Autorizza soltanto le app MDO che desideri. Nessun dato viene inviato online.")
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
                                },enabled=!busy&&prompt.isNotBlank(),modifier=Modifier.weight(1f)){Text("Invia")}
                            }
                        }
                    }
                }
            }
            if(remove)AlertDialog(onDismissRequest={remove=false},title={Text("Rimuovere il modello?")},text={Text("Libera circa 584 MB. Potrai importarlo di nuovo.")},confirmButton={TextButton(onClick={remove=false;busy=true;scope.launch{val result=withContext(Dispatchers.IO){runCatching{LocalEngine.delete(this@MainActivity)}};ready=LocalEngine.ready(this@MainActivity);busy=false;messages.clear();status=result.fold({if(ready)"Impossibile rimuovere il modello" else "Modello rimosso"},{it.message.orEmpty()})}}){Text("Rimuovi")}},dismissButton={TextButton(onClick={remove=false}){Text("Annulla")}})
        }
    }
}
