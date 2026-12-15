package it.mdovideo.store

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.mdovideo.fluid.FluidEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity:ComponentActivity(){
    companion object{@Volatile var visible=false}
    override fun onStart(){super.onStart();visible=true}
    override fun onStop(){visible=false;super.onStop()}
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);enableEdgeToEdge();Store.notifyChannel(this);Store.setSchedule(this);setContent{StoreScreen()}}
    private fun authorize(){startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)))}
    private fun notificationPermission(){if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),200)}
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun StoreScreen(){
        val scope=rememberCoroutineScope();val prefs=Store.prefs(this)
        var entries by remember{mutableStateOf(Store.cached(this))};var refreshing by remember{mutableStateOf(false)};var warning by remember{mutableStateOf("")}
        var tab by remember{mutableIntStateOf(0)};var theme by remember{mutableIntStateOf(prefs.getInt("theme",0))};var auto by remember{mutableStateOf(Store.auto(this))};var wifi by remember{mutableStateOf(Store.wifi(this))};var tick by remember{mutableIntStateOf(0)}
        var query by remember{mutableStateOf("")};var selected by remember{mutableStateOf<Entry?>(null)}
        fun refresh(){if(refreshing)return;refreshing=true;warning="";scope.launch{val result=withContext(Dispatchers.IO){runCatching{Store.refresh(this@MainActivity)}};result.onSuccess{entries=it}.onFailure{warning=if(entries.isEmpty())"Catalogo non disponibile. Serve la prima pubblicazione." else "Mostro l'ultima copia salvata."};refreshing=false;tick++}}
        LaunchedEffect(Unit){refresh();while(true){delay(1200);tick++}}
        val installed=remember(tick,entries){entries.associateWith{Store.info(this,it.pkg)}}
        val updates=entries.filter{e->installed[e]?.let{Store.code(it)<e.code}==true}
        val dark=theme==2||(theme==0&&isSystemInDarkTheme())
        val colors=if(dark)darkColorScheme(primary=Color(0xFFA8ECDC),onPrimary=Color(0xFF123B36),primaryContainer=Color(0xFF17483F),onPrimaryContainer=Color(0xFFB9F5DD),background=Color(0xFF101B19),surface=Color(0xFF101B19),surfaceContainer=Color(0xFF1E2C29),outlineVariant=Color(0xFF344C46)) else lightColorScheme(primary=Color(0xFF176B58),onPrimary=Color.White,primaryContainer=Color(0xFFD4F7E9),onPrimaryContainer=Color(0xFF153D34),background=Color(0xFFF4F9F6),surface=Color(0xFFF4F9F6),surfaceContainer=Color(0xFFE7F0EB),outlineVariant=Color(0xFFC5D5CD))
        MaterialTheme(colorScheme=colors){
            Scaffold(containerColor=colors.background,bottomBar={
                Box(Modifier.navigationBarsPadding().padding(horizontal=14.dp,vertical=8.dp)){
                    FluidEngine.Panel(Modifier.fillMaxWidth(),26.dp){
                        NavigationBar(containerColor=Color.Transparent,windowInsets=WindowInsets(0,0,0,0)){
                            listOf("Store","Aggiornamenti","Opzioni").forEachIndexed{i,label->
                                NavigationBarItem(selected=tab==i,onClick={tab=i},icon={when(i){
                                    0->Icon(Icons.Default.Home,null)
                                    1->BadgedBox(badge={if(updates.isNotEmpty())Badge{Text(updates.size.toString())}}){Icon(Icons.Default.Refresh,null)}
                                    else->Icon(Icons.Default.Settings,null)
                                }},label={Text(label)})
                            }
                        }
                    }
                }
            }){pad->
                Box(Modifier.fillMaxSize().padding(pad),contentAlignment=Alignment.TopCenter){
                    LazyColumn(Modifier.widthIn(max=820.dp).fillMaxWidth(),contentPadding=PaddingValues(horizontal=18.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        item{Row(verticalAlignment=Alignment.CenterVertically){Image(painterResource(R.drawable.store_icon),null,Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)));Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f)){Text("MDO App Store",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold);Text("Il tuo ecosistema digitale",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)};IconButton(onClick={refresh()},enabled=!refreshing){Icon(Icons.Default.Refresh,"Aggiorna catalogo")}}}
                        if(refreshing)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
                        if(warning.isNotBlank())item{Text(warning,color=colors.onSurfaceVariant)}
                        if(tab!=2){
                            item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp,true){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    Column(Modifier.weight(1f)){
                                        Text(if(entries.isEmpty())"Catalogo in attesa" else if(updates.isEmpty())"Tutto aggiornato" else updates.size.toString()+" aggiornamenti",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                                        Text(if(auto)"Automatici · "+(if(wifi)"rete non a consumo" else "qualsiasi rete")+" · dispositivo inattivo" else "Aggiornamenti automatici disattivati",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    };Icon(Icons.Default.Refresh,null,Modifier.size(32.dp),tint=colors.primary)
                                }
                                if(updates.isNotEmpty())Button(onClick={if(!packageManager.canRequestPackageInstalls())authorize() else{notificationPermission();updates.forEach{Store.request(this@MainActivity,it)};tick++}},modifier=Modifier.fillMaxWidth()){Text("Aggiorna tutte")}
                            }}}
                            if(tab==0)item{OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),label={Text("Cerca un'app")},leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true,shape=RoundedCornerShape(20.dp))}
                            val list=if(tab==1)updates else entries.filter{it.name.contains(query,true)||it.repo.contains(query,true)}
                            item{Text(if(tab==1)"Da aggiornare" else "Le tue applicazioni",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)}
                            if(list.isEmpty())item{Text(if(entries.isEmpty())"Catalogo ancora vuoto." else if(tab==1)"Non ci sono aggiornamenti disponibili." else "Nessuna app trovata.",color=colors.onSurfaceVariant)}
                            items(list,key={it.pkg}){e->
                                val info=installed[e];val status=Store.msg(this@MainActivity,e.pkg);val pending=Store.sessionPending(this@MainActivity,e.pkg);val isUpdate=info!=null&&Store.code(info)<e.code
                                val action=when{pending->"Conferma";!Store.compatible(e)->"Incompatibile";info==null->"Installa";isUpdate->"Aggiorna";else->"Apri"}
                                FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                    Row(verticalAlignment=Alignment.CenterVertically){
                                        val bitmap=remember(e.pkg,info?.versionName){runCatching{packageManager.getApplicationIcon(e.pkg).toBitmap(96,96).asImageBitmap()}.getOrNull()}
                                        if(bitmap!=null)Image(bitmap,null,Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)))else Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(colors.primaryContainer),contentAlignment=Alignment.Center){Text(e.name.take(2).uppercase(),fontWeight=FontWeight.Bold,color=colors.onPrimaryContainer)}
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)){Text(e.name,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold);Text(if(info==null)"v"+e.version+" · "+e.bytes/1_000_000+" MB" else "v"+info.versionName+(if(isUpdate)" → "+e.version else ""),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)}
                                        FilledTonalButton(onClick={if(pending){val confirm=InstallResult.confirmations[e.pkg];if(confirm!=null)runCatching{confirm.send()}.onFailure{selected=e}else selected=e}else if(action=="Apri"){packageManager.getLaunchIntentForPackage(e.pkg)?.let{startActivity(it)}?:run{selected=e}}else if(!packageManager.canRequestPackageInstalls())authorize()else{notificationPermission();Store.request(this@MainActivity,e);tick++}},enabled=Store.compatible(e)){Text(action)}
                                    }
                                    if(status.isNotBlank())Text(status,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){TextButton(onClick={selected=e}){Text("Dettagli")};Spacer(Modifier.weight(1f));if(info!=null){Text("Auto",style=MaterialTheme.typography.labelMedium);Switch(checked=Store.enabled(this@MainActivity,e),onCheckedChange={prefs.edit().putBoolean("enable:"+e.pkg,it).apply();tick++})}}
                                }}
                            }
                        }else{
                            item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                                Text("Aggiornamenti",style=MaterialTheme.typography.titleLarge)
                                Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Aggiornamenti automatici");Text("Solo app già installate, a schermo spento",style=MaterialTheme.typography.bodySmall)};Switch(checked=auto,onCheckedChange={auto=it;prefs.edit().putBoolean("auto",it).apply();if(it)notificationPermission();Store.setSchedule(this@MainActivity)})}
                                Row(verticalAlignment=Alignment.CenterVertically){Text("Solo rete non a consumo",Modifier.weight(1f));Switch(checked=wifi,onCheckedChange={wifi=it;prefs.edit().putBoolean("wifi",it).apply();Store.setSchedule(this@MainActivity)})}
                                OutlinedButton(onClick={authorize()},modifier=Modifier.fillMaxWidth()){Text(if(packageManager.canRequestPackageInstalls())"Autorizzazione installazione attiva" else "Autorizza installazione app")}
                                OutlinedButton(onClick={notificationPermission()},modifier=Modifier.fillMaxWidth()){Text("Abilita notifiche installazione")}
                            }}}
                            item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(16.dp)){Text("Aspetto",style=MaterialTheme.typography.titleLarge);Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf("Sistema","Chiaro","Scuro").forEachIndexed{i,s->FilterChip(selected=theme==i,onClick={theme=i;prefs.edit().putInt("theme",i).apply()},label={Text(s)})}}}}}
                            item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){Text("MDO App Store",style=MaterialTheme.typography.titleLarge);Text("Versione "+Store.info(this@MainActivity,packageName)?.versionName);Text("Anche lo store viene aggiornato dal catalogo, con la stessa firma. Android può richiedere conferma.",style=MaterialTheme.typography.bodySmall);OutlinedButton(onClick={refresh()},modifier=Modifier.fillMaxWidth()){Text("Cerca aggiornamenti")}}}}
                        }
                    }
                }
            }
            selected?.let{e->AlertDialog(onDismissRequest={selected=null},title={Text(e.name)},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("Versione "+e.version+" · Android API "+e.min+"+")
                if(Store.sessionPending(this@MainActivity,e.pkg)){Text("Conferma l'installazione dalla notifica di sistema. Se non è più disponibile, annulla la sessione per riprovare.");OutlinedButton(onClick={packageManager.packageInstaller.mySessions.filter{it.appPackageName==e.pkg}.forEach{runCatching{packageManager.packageInstaller.abandonSession(it.sessionId)}};InstallResult.confirmations.remove(e.pkg);Store.status(this@MainActivity,e.pkg,"Sessione annullata · puoi riprovare");selected=null;tick++}){Text("Annulla sessione")}}
                Text(e.notes.take(1800).ifBlank{"Nessuna nota di rilascio"});Text("Firma SHA-256: "+e.signer.take(16)+"…",style=MaterialTheme.typography.bodySmall)
            }},confirmButton={TextButton(onClick={selected=null}){Text("Chiudi")}},dismissButton={TextButton(onClick={startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/mdo-video/"+e.repo+"/releases")))}){Text("GitHub")}})}
        }
    }
}
