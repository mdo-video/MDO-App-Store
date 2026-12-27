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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import com.mdovideo.fluid.FluidEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class MainActivity:ComponentActivity(){
    companion object{@Volatile var visible=false}
    private var resumed=false
    private val shizukuPermission=Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if(requestCode==SilentInstaller.PERMISSION_REQUEST && grantResult==PackageManager.PERMISSION_GRANTED){
            Store.checkNow(this)
        }
    }
    override fun onDestroy(){
        Shizuku.removeRequestPermissionResultListener(shizukuPermission)
        super.onDestroy()
    }
    private fun openShizuku(){
        val launch=packageManager.getLaunchIntentForPackage(ShizukuBootstrap.PKG)
        if(launch!=null)runCatching{startActivity(launch)}
            .onFailure{android.widget.Toast.makeText(this,"Impossibile aprire Shizuku",android.widget.Toast.LENGTH_LONG).show()}
        else android.widget.Toast.makeText(this,"Installa prima Shizuku dalle Opzioni",android.widget.Toast.LENGTH_SHORT).show()
    }
    private fun authorizeShizuku(){
        if(!SilentInstaller.running()){openShizuku();return}
        if(SilentInstaller.authorized()){Store.checkNow(this);return}
        runCatching {
            if(Shizuku.shouldShowRequestPermissionRationale())openShizuku()
            else Shizuku.requestPermission(SilentInstaller.PERMISSION_REQUEST)
        }.onFailure{openShizuku()}
    }
    override fun onPause(){resumed=false;super.onPause()}
    override fun onStart(){super.onStart();visible=true}
    override fun onStop(){visible=false;super.onStop()}
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);Shizuku.addRequestPermissionResultListener(shizukuPermission);enableEdgeToEdge();Store.notifyChannel(this);Store.setSchedule(this);setContent{StoreScreen()}
        val preferences=Store.prefs(this)
        if(!preferences.getBoolean("new_apps_permission_asked",false)){
            preferences.edit().putBoolean("new_apps_permission_asked",true).apply()
            notificationPermission()
        }
    }
    override fun onResume(){
        super.onResume();resumed=true
        Store.checkCatalogNow(this)
        if(packageManager.canRequestPackageInstalls()){
            val prefs=Store.prefs(this);val queued=prefs.getStringSet("after_permission",emptySet()).orEmpty().toSet()
            prefs.edit().remove("after_permission").apply()
            if(queued.isNotEmpty()){
                val entries=queued.mapNotNull{Store.manualEntry(this,it)}
                if(entries.size>1&&entries.all{Store.update(this,it)})Store.requestBatch(this,entries) else entries.forEach{Store.request(this,it)}
            }
            Store.checkNow(this)
        }
    }
    private fun authorize(entries:List<Entry> = emptyList()){
        if(entries.isNotEmpty())Store.prefs(this).edit().putStringSet("after_permission",entries.map{it.pkg}.toSet()).apply()
        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+packageName)))
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<String>,grantResults:IntArray){
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==200 && grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED)Store.checkCatalogNow(this)
    }
    private fun notificationPermission(){if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),200)}
    private fun openApp(e:Entry):Boolean {
        if(e.pkg==packageName)return true
        // Every launch is initiated by the user's tap, never by a background worker.
        val pm=packageManager
        if(Store.info(this,e.pkg)==null){
            android.widget.Toast.makeText(this,"App non installata",android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        if(Build.VERSION.SDK_INT>=33){
            if(runCatching{pm.getLaunchIntentSenderForPackage(e.pkg).sendIntent(this,0,null,null,null);true}.getOrDefault(false))return true
        }
        val intents=mutableListOf<Intent>()
        runCatching{pm.getLaunchIntentForPackage(e.pkg)}.getOrNull()?.let{intents.add(it)}
        runCatching{pm.getLeanbackLaunchIntentForPackage(e.pkg)}.getOrNull()?.let{intents.add(it)}
        for(category in listOf(Intent.CATEGORY_LAUNCHER,Intent.CATEGORY_INFO,Intent.CATEGORY_LEANBACK_LAUNCHER)){
            val query=Intent(Intent.ACTION_MAIN).addCategory(category).setPackage(e.pkg)
            runCatching{pm.queryIntentActivities(query,0)}.getOrDefault(emptyList()).forEach{r->
                val a=r.activityInfo
                if(a.packageName==e.pkg&&a.exported&&a.enabled)intents.add(Intent(query).setClassName(a.packageName,a.name))
            }
        }
        for(intent in intents){
            if(runCatching{startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));true}.getOrDefault(false))return true
        }
        val message="Impossibile aprire "+e.name+": Android non espone un'attività avviabile"
        Store.status(this,e.pkg,message)
        android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_LONG).show()
        return false
    }
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun StoreScreen(){
        val scope=rememberCoroutineScope();val prefs=Store.prefs(this)
        var entries by remember{mutableStateOf(Store.cached(this))};var refreshing by remember{mutableStateOf(false)};var warning by remember{mutableStateOf("")}
        var tab by remember{mutableIntStateOf(if(intent?.action==Store.OPEN_UPDATES)1 else 0)};var theme by remember{mutableIntStateOf(prefs.getInt("theme",0))};var auto by remember{mutableStateOf(Store.auto(this))};var wifi by remember{mutableStateOf(Store.wifi(this))};var tick by remember{mutableIntStateOf(0)}
        var silent by remember{mutableStateOf(SilentInstaller.enabled(this))}
        val shizukuRunning=remember(tick){SilentInstaller.running()}
        val shizukuAuthorized=remember(tick){SilentInstaller.authorized()}
        var query by remember{mutableStateOf("")};var selected by remember{mutableStateOf<Entry?>(null)};var filter by remember{mutableIntStateOf(0)}
        fun refresh(forceLive:Boolean=true){if(refreshing)return;refreshing=true;warning="";scope.launch{val result=withContext(Dispatchers.IO){runCatching{Store.refresh(this@MainActivity,forceLive)}};result.onSuccess{entries=it;Store.checkNow(this@MainActivity)}.onFailure{warning=if(entries.isEmpty())"Catalogo non disponibile. Serve la prima pubblicazione." else "Mostro l'ultima copia salvata."};refreshing=false;tick++}}
        var queued by remember{mutableStateOf(emptySet<String>())}
        var recovering by remember{mutableStateOf(false)}
        LaunchedEffect(Unit){refresh();var checked=prefs.getLong("checked",0);while(true){
            queued=withContext(Dispatchers.IO){Store.queuedPackages(this@MainActivity)}
            val next=prefs.getLong("checked",0);if(next!=checked){checked=next;val latest=withContext(Dispatchers.IO){Store.cached(this@MainActivity)};if(latest.isNotEmpty())entries=latest}
            if(resumed&&visible)Store.foregroundConfirmation(this@MainActivity,entries+ShizukuBootstrap.entry(this@MainActivity))
            tick++;delay(1000)
        }}
        LaunchedEffect(Unit){while(true){delay(60000);if(resumed&&visible)refresh(false)}}
        LaunchedEffect(tab){if(tab==1)refresh(true)}
        val shizukuEntry=remember{ShizukuBootstrap.entry(this@MainActivity)}
        val shizukuInfo=remember(tick){Store.info(this@MainActivity,shizukuEntry.pkg)}
        val shizukuState=remember(tick,queued){Store.uiState(this@MainActivity,shizukuEntry,shizukuInfo,queued)}
        fun installShizuku(){
            val entry=shizukuEntry
            if(!packageManager.canRequestPackageInstalls())authorize(listOf(entry))
            else if(Store.sessionPending(this@MainActivity,entry.pkg))Store.recoverSession(this@MainActivity,entry)
            else Store.request(this@MainActivity,entry)
            tick++
        }
        val installed=remember(tick,entries){entries.associateWith{Store.info(this,it.pkg)}}
        val updates=entries.filter{e->installed[e]?.let{Store.code(it)<e.code}==true}
        val states=remember(tick,entries,queued){entries.associateWith{Store.uiState(this@MainActivity,it,installed[it],queued)}}
        // Native Android confirmation prevents accidental removal; never interrupt an install.
        fun canUninstall(e:Entry,state:Store.UiState):Boolean =
            e.pkg!=packageName && installed[e]!=null &&
                state.phase !in setOf(Store.Phase.QUEUED,Store.Phase.DOWNLOADING,Store.Phase.INSTALLING,Store.Phase.CONFIRM) &&
                !Store.sessionPending(this@MainActivity,e.pkg)
        fun requestUninstall(e:Entry,state:Store.UiState){
            if(!canUninstall(e,state))return
            runCatching{Store.uninstall(this@MainActivity,e)}
                .onSuccess{if(selected?.pkg==e.pkg)selected=null}
                .onFailure{
                    val message=it.message?:"Disinstallazione non disponibile"
                    Store.status(this@MainActivity,e.pkg,message)
                    android.widget.Toast.makeText(this@MainActivity,message,android.widget.Toast.LENGTH_LONG).show()
                }
            tick++
        }
        val actionable=updates.filter{states[it]?.phase in setOf(Store.Phase.UPDATE,Store.Phase.RESUME)&&!Store.sessionPending(this@MainActivity,it.pkg)}
        val readyCount=actionable.count{Store.hasPreparedApk(this@MainActivity,it)}
        val allReady=actionable.isNotEmpty()&&readyCount==actionable.size
        val queueActive=updates.any{states[it]?.phase in setOf(Store.Phase.QUEUED,Store.Phase.DOWNLOADING,Store.Phase.INSTALLING)}
        val awaiting=updates.filter{states[it]?.phase==Store.Phase.CONFIRM||states[it]?.phase==Store.Phase.RESUME&&Store.sessionPending(this@MainActivity,it.pkg)}
        val blocked=remember(tick){Store.anySessionPending(this@MainActivity)}
        val waiting=updates.any{states[it]?.detail?.contains("attesa Android",ignoreCase=true)==true}
        fun restartQueue(){
            if(recovering)return
            recovering=true;warning=""
            scope.launch{
                val problem=withContext(Dispatchers.IO){Store.restartQueue(this@MainActivity,updates)}
                warning=problem.orEmpty();recovering=false;tick++
            }
        }
        val dark=theme==2||(theme==0&&isSystemInDarkTheme())
        val colors=if(dark)darkColorScheme(primary=Color(0xFFA8ECDC),onPrimary=Color(0xFF123B36),primaryContainer=Color(0xFF17483F),onPrimaryContainer=Color(0xFFB9F5DD),secondaryContainer=Color(0xFF29413C),onSecondaryContainer=Color(0xFFD8EDE6),background=Color(0xFF101B19),surface=Color(0xFF101B19),surfaceContainer=Color(0xFF1E2C29),outlineVariant=Color(0xFF344C46)) else lightColorScheme(primary=Color(0xFF176B58),onPrimary=Color.White,primaryContainer=Color(0xFFD4F7E9),onPrimaryContainer=Color(0xFF153D34),secondaryContainer=Color(0xFFDDECE4),onSecondaryContainer=Color(0xFF234139),background=Color(0xFFF4F9F6),surface=Color(0xFFF4F9F6),surfaceContainer=Color(0xFFE7F0EB),outlineVariant=Color(0xFFC5D5CD))
        val filtered=remember(entries,query){
            val words=query.trim().split(' ').filter{it.isNotBlank()}
            entries.filter{entry->
                val guide=AppGuides.find(entry.name)
                words.all{word->entry.name.contains(word,true)||entry.repo.contains(word,true)||guide?.matches(word)==true}
            }
        }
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
                                }},label={Text(label)},colors=NavigationBarItemDefaults.colors(indicatorColor=colors.primaryContainer,selectedIconColor=colors.onPrimaryContainer,selectedTextColor=colors.primary,unselectedIconColor=colors.onSurfaceVariant,unselectedTextColor=colors.onSurfaceVariant))
                            }
                        }
                    }
                }
            }){pad->
                Box(Modifier.fillMaxSize().padding(pad),contentAlignment=Alignment.TopCenter){
                    PullToRefreshBox(isRefreshing=refreshing,onRefresh={refresh(true)},modifier=Modifier.widthIn(max=820.dp).fillMaxSize()){
                    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                        item{Row(verticalAlignment=Alignment.CenterVertically){Image(painterResource(R.drawable.store_icon),null,Modifier.size(54.dp).clip(RoundedCornerShape(16.dp)));Spacer(Modifier.width(12.dp));Column(Modifier.weight(1f)){Text("MDO App Store",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold);Text("Il tuo ecosistema digitale",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)};IconButton(onClick={refresh()},enabled=!refreshing){Icon(Icons.Default.Refresh,"Aggiorna catalogo")}}}
                        if(warning.isNotBlank())item{Text(warning,color=colors.onSurfaceVariant)}
                        if(tab!=2){
                            if(tab==0){
                                item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp,true){
                                    Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                                            Text(if(refreshing)"Controllo aggiornamenti…" else if(entries.isEmpty())"Catalogo in attesa" else if(updates.isEmpty())"Tutto aggiornato" else if(updates.size==1)"1 aggiornamento disponibile" else "${updates.size} aggiornamenti",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                                            Text(if(auto)"Download automatici attivi" else "Download automatici disattivati",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                        }
                                        if(updates.isNotEmpty())Button(onClick={tab=1},contentPadding=PaddingValues(horizontal=14.dp,vertical=8.dp)){Text("Vedi")}
                                        else Icon(Icons.Default.CheckCircle,"Aggiornata",tint=colors.primary,modifier=Modifier.size(28.dp))
                                    }
                                }}
                                item{OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),placeholder={Text("Cerca app o funzionalità")},leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true,shape=RoundedCornerShape(18.dp),trailingIcon={if(query.isNotBlank())IconButton(onClick={query=""}){Icon(Icons.Default.Close,"Cancella ricerca")}})}
                                item{Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    listOf("Tutte","Installate","Da installare").forEachIndexed{i,label->FilterChip(selected=filter==i,onClick={filter=i},label={Text(label)},shape=RoundedCornerShape(16.dp),colors=FilterChipDefaults.filterChipColors(selectedContainerColor=colors.primaryContainer,selectedLabelColor=colors.onPrimaryContainer))}
                                }}
                            }else{
                                item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp,true){Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                    Text(if(refreshing)"Controllo aggiornamenti…" else if(updates.isEmpty())"Tutto aggiornato" else "${updates.size} aggiornamenti disponibili",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                                    Text(if(auto)"Download attivi" else "Download disattivati",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    val migration=updates.count{!Store.silentEligible(this@MainActivity,it)}
                                    if(migration>0)Text("$migration app potrebbero richiedere una conferma Android iniziale. Lo Store aggiorna in sequenza.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    if(recovering){LinearProgressIndicator(Modifier.fillMaxWidth());Text("Ripristino coda · i file scaricati vengono conservati",style=MaterialTheme.typography.bodySmall)}
                                    else if(queueActive){
                                        if(updates.any{states[it]?.phase in setOf(Store.Phase.DOWNLOADING,Store.Phase.INSTALLING)})LinearProgressIndicator(Modifier.fillMaxWidth())
                                        Text(if(waiting||blocked)"In attesa di Android · controlla la conferma o sblocca la coda" else "Aggiornamenti in sequenza",style=MaterialTheme.typography.bodySmall)
                                    }
                                    if(actionable.isNotEmpty()&&!queueActive&&!recovering&&!blocked)Button(onClick={if(!packageManager.canRequestPackageInstalls())authorize(actionable) else{Store.requestBatch(this@MainActivity,actionable);tick++}},modifier=Modifier.fillMaxWidth()){Text(if(allReady)"Installa tutte" else "Aggiorna tutte")}
                                    if(readyCount>0&&!queueActive)Text("$readyCount APK pronti · nessun nuovo download necessario per questi file",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    if(awaiting.isNotEmpty())Button(onClick={Store.recoverSession(this@MainActivity,awaiting.first());tick++},modifier=Modifier.fillMaxWidth(),enabled=!recovering){Text(if(states[awaiting.first()]?.phase==Store.Phase.CONFIRM)"Conferma installazione Android" else "Riprendi installazione Android")}
                                    if((queueActive||blocked||waiting)&&!recovering){
                                        OutlinedButton(onClick={restartQueue()},modifier=Modifier.fillMaxWidth()){Text("Sblocca coda e riprova")}
                                        Text("Annulla le sessioni sospese, senza riscaricare gli APK verificati o rimuovere le app.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    }
                                }}}
                            }
                            val sections=if(tab==1)listOf("Da aggiornare" to updates) else buildList {
                                if(filter!=2)add("Installate" to filtered.filter{installed[it]!=null})
                                if(filter!=1)add("Disponibili" to filtered.filter{installed[it]==null})
                            }
                            sections.filter{it.second.isNotEmpty()}.forEach{(label,list)->
                                item(key="section-"+label){Row(Modifier.fillMaxWidth().padding(top=6.dp,start=3.dp,end=3.dp),verticalAlignment=Alignment.CenterVertically){
                                    Text(label,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                                    Text(list.size.toString(),style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
                                }}
                                item(key="group-"+label){FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){
                                    Column {
                                        list.forEachIndexed{index,e->
                                            val info=installed[e];val state=states[e]?:Store.UiState(Store.Phase.AVAILABLE);val isUpdate=info!=null&&Store.code(info)<e.code
                                            val active=state.phase in setOf(Store.Phase.QUEUED,Store.Phase.DOWNLOADING,Store.Phase.INSTALLING)
                                            val action=when(state.phase){
                                                Store.Phase.READY->"Apri";Store.Phase.AVAILABLE->"Installa";Store.Phase.UPDATE->"Aggiorna"
                                                Store.Phase.QUEUED->"In coda";Store.Phase.DOWNLOADING->"Download";Store.Phase.INSTALLING->"Installazione"
                                                Store.Phase.CONFIRM->"Conferma";Store.Phase.RESUME->if(Store.sessionPending(this@MainActivity,e.pkg))"Continua" else "Installa";Store.Phase.UNSUPPORTED->"Non compatibile"
                                            }
                                            if(index>0)HorizontalDivider(Modifier.padding(horizontal=12.dp),color=colors.outlineVariant.copy(alpha=.55f))
                                            Row(Modifier.fillMaxWidth().heightIn(min=70.dp).padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                                                Row(Modifier.weight(1f).heightIn(min=48.dp).clip(RoundedCornerShape(12.dp))
                                                    .clickable(role=Role.Button,onClickLabel="Apri scheda "+e.name){selected=e},verticalAlignment=Alignment.CenterVertically){
                                                    val bitmap=remember(e.pkg,info?.versionName,e.icon){
                                                        val native=if(info!=null)runCatching{packageManager.getApplicationIcon(e.pkg).toBitmap(96,96).asImageBitmap()}.getOrNull() else null
                                                        native?:runCatching{
                                                            if(e.icon.isBlank())null else {
                                                                val bytes=android.util.Base64.decode(e.icon,android.util.Base64.DEFAULT)
                                                                val opts=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                                                                android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
                                                                if(opts.outWidth !in 1..96||opts.outHeight !in 1..96)null
                                                                else android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)?.asImageBitmap()
                                                            }
                                                        }.getOrNull()
                                                    }
                                                    if(bitmap!=null)Image(bitmap,null,Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)))else Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(colors.primaryContainer),contentAlignment=Alignment.Center){Text(e.name.take(2).uppercase(),fontWeight=FontWeight.Bold,color=colors.onPrimaryContainer)}
                                                    Spacer(Modifier.width(10.dp))
                                                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                                                        Text(e.name,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                                        Text(if(state.detail.isNotBlank())state.detail.take(140) else if(info==null)"v"+e.version+" · "+(if(e.bytes<1_000_000)"${(e.bytes+999)/1000} KB" else "${e.bytes/1_000_000} MB") else if(isUpdate&&tab==1)"v"+info.versionName+" → "+e.version else if(isUpdate)"Aggiornamento disponibile" else "v"+info.versionName,style=MaterialTheme.typography.bodySmall,color=if(isUpdate)colors.primary else colors.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                                                    }
                                                }
                                                Spacer(Modifier.width(6.dp))
                                                val perform:()->Unit={
                                                    if(state.phase==Store.Phase.CONFIRM||state.phase==Store.Phase.RESUME){
                                                        if(!packageManager.canRequestPackageInstalls())authorize(listOf(e)) else{Store.recoverSession(this@MainActivity,e);tick++}
                                                    }else if(state.phase==Store.Phase.READY){openApp(e)}
                                                    else if(!packageManager.canRequestPackageInstalls())authorize(listOf(e))
                                                    else{Store.request(this@MainActivity,e);tick++}
                                                }
                                                if(action=="Aggiorna"||action=="Installa"||action=="Conferma"||action=="Continua")Button(onClick=perform,enabled=Store.compatible(e),contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp)){Text(action,style=MaterialTheme.typography.labelMedium)}
                                                else FilledTonalButton(onClick=perform,enabled=state.phase!=Store.Phase.UNSUPPORTED&&!active,contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp)){Text(action,style=MaterialTheme.typography.labelMedium)}
                                                if(info!=null&&e.pkg!=packageName){
                                                    IconButton(onClick={requestUninstall(e,state)},enabled=canUninstall(e,state),
                                                        colors=IconButtonDefaults.iconButtonColors(contentColor=colors.error)){
                                                        Icon(Icons.Default.Delete,"Disinstalla "+e.name)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }}
                            }
                            if(!refreshing&&sections.all{it.second.isEmpty()})item{Text(if(entries.isEmpty())"Catalogo ancora vuoto." else if(tab==1)"Non ci sono aggiornamenti disponibili." else "Nessuna app trovata.",color=colors.onSurfaceVariant,modifier=Modifier.padding(8.dp))}
                        }else{
                            item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                                Text("Aggiornamenti",style=MaterialTheme.typography.titleLarge)
                                Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Download automatici");Text("Scarica in background e conferma dalla notifica",style=MaterialTheme.typography.bodySmall)};Switch(checked=auto,onCheckedChange={auto=it;prefs.edit().putBoolean("auto",it).apply();if(it)notificationPermission();Store.setSchedule(this@MainActivity)})}
                                Row(verticalAlignment=Alignment.CenterVertically){Text("Solo Wi-Fi / rete non a consumo",Modifier.weight(1f));Switch(checked=wifi,onCheckedChange={wifi=it;prefs.edit().putBoolean("wifi",it).apply();Store.setSchedule(this@MainActivity)})}
                                OutlinedButton(onClick={authorize()},modifier=Modifier.fillMaxWidth()){Text(if(packageManager.canRequestPackageInstalls())"Autorizzazione installazione attiva" else "Autorizza installazione app")}
                                OutlinedButton(onClick={notificationPermission()},modifier=Modifier.fillMaxWidth()){Text("Abilita notifiche app e aggiornamenti")}
                            }}}
                            item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    Column(Modifier.weight(1f)){
                                        Text("Installazione silenziosa",style=MaterialTheme.typography.titleLarge)
                                        Text("Installa e aggiorna senza la finestra Android quando Shizuku è autorizzato.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    }
                                    Switch(checked=silent,onCheckedChange={silent=it;prefs.edit().putBoolean(SilentInstaller.PREF,it).apply();if(it&&shizukuRunning)authorizeShizuku();tick++})
                                }
                                Text(when {
                                    !silent->"Disattivata · installazione standard Android"
                                    shizukuAuthorized->"Shizuku collegato e autorizzato"
                                    shizukuRunning->"Shizuku avviato · autorizzazione necessaria"
                                    shizukuInfo==null->"Shizuku non installato"
                                    else->"Shizuku installato · servizio non avviato"
                                },style=MaterialTheme.typography.bodyMedium,color=if(silent&&shizukuAuthorized)colors.primary else colors.onSurfaceVariant)
                                if(silent&&!shizukuAuthorized){
                                    if(shizukuInfo==null){
                                        Text("Installa Shizuku ufficiale · 2,6 MB. La prima installazione richiede la conferma di Android.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                        if(shizukuState.detail.isNotBlank())Text(shizukuState.detail,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                        val active=shizukuState.phase in setOf(Store.Phase.DOWNLOADING,Store.Phase.INSTALLING,Store.Phase.QUEUED)
                                        if(active){
                                            val progress=shizukuState.detail.removePrefix("Download ").removeSuffix("%").toIntOrNull()
                                            if(progress!=null)LinearProgressIndicator(progress={progress.coerceIn(0,100)/100f},modifier=Modifier.fillMaxWidth())
                                            else LinearProgressIndicator(modifier=Modifier.fillMaxWidth())
                                        }
                                        Button(onClick={installShizuku()},enabled=!active&&shizukuState.phase!=Store.Phase.UNSUPPORTED,modifier=Modifier.fillMaxWidth()){
                                            Text(when(shizukuState.phase){
                                                Store.Phase.DOWNLOADING->"Download in corso"
                                                Store.Phase.QUEUED->"In coda"
                                                Store.Phase.INSTALLING->"Installazione in corso"
                                                Store.Phase.CONFIRM->"Conferma installazione Android"
                                                Store.Phase.RESUME->"Riprendi installazione"
                                                Store.Phase.UNSUPPORTED->"Android non compatibile"
                                                else->"Scarica e installa Shizuku"
                                            })
                                        }
                                    }else if(!shizukuRunning){
                                        Text("Configura Shizuku una sola volta",fontWeight=FontWeight.Medium)
                                        if(Build.VERSION.SDK_INT>=30){
                                            Text("1. Apri le opzioni sviluppatore e attiva Debug wireless. Se non le trovi, tocca più volte la versione MIUI/HyperOS nelle informazioni del dispositivo. Su Xiaomi può servire anche Debug USB (impostazioni di sicurezza).",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                            OutlinedButton(onClick={
                                                runCatching{startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))}
                                                    .onFailure{runCatching{startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))}}
                                            },modifier=Modifier.fillMaxWidth()){Text("Apri opzioni sviluppatore")}
                                            Text("2. In Shizuku, scegli l’avvio tramite debug wireless, esegui l’associazione con il codice e premi Avvia.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                        }else{
                                            Text("2. Il tuo Android richiede un PC o root per avviare Shizuku.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                        }
                                        Button(onClick={openShizuku()},modifier=Modifier.fillMaxWidth()){Text("Apri Shizuku")}
                                        Text("3. Torna qui per autorizzare MDO App Store.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    }else{
                                        Button(onClick={authorizeShizuku();tick++},modifier=Modifier.fillMaxWidth()){Text("Autorizza MDO App Store")}
                                    }
                                }
                                if(silent&&shizukuAuthorized)Text("Installazioni silenziose pronte. Dopo un riavvio, controlla che Shizuku sia ancora attivo.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                            }}}
                            item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(16.dp)){Text("Aspetto",style=MaterialTheme.typography.titleLarge);Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf("Sistema","Chiaro","Scuro").forEachIndexed{i,s->FilterChip(selected=theme==i,onClick={theme=i;prefs.edit().putInt("theme",i).apply()},label={Text(s)})}}}}}
                            item{FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){Text("MDO App Store",style=MaterialTheme.typography.titleLarge);Text("Versione "+Store.info(this@MainActivity,packageName)?.versionName);Text("Anche lo store viene aggiornato dal catalogo, con la stessa firma. Android può richiedere conferma.",style=MaterialTheme.typography.bodySmall);OutlinedButton(onClick={refresh()},modifier=Modifier.fillMaxWidth()){Text("Cerca aggiornamenti")}}}}
                        }
                    }
                    }
                }
            }
            selected?.let{chosen->
                val e=entries.firstOrNull{it.pkg==chosen.pkg}?:chosen
                val current=installed[e]
                val state=states[e]?:Store.UiState(Store.Phase.AVAILABLE)
                val guide=AppGuides.find(e.name)
                var notesExpanded by remember(e.pkg){mutableStateOf(false)}
                var appAuto by remember(e.pkg){mutableStateOf(Store.enabled(this@MainActivity,e))}
                Dialog(onDismissRequest={selected=null},properties=DialogProperties(usePlatformDefaultWidth=false)){
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(20.dp),contentAlignment=Alignment.Center){
                        val maxPanelHeight=maxHeight
                        FluidEngine.Panel(Modifier.widthIn(max=520.dp).fillMaxWidth(),26.dp){
                            Column(Modifier.heightIn(max=maxPanelHeight).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    val bitmap=remember(e.pkg,current?.versionName,e.icon){
                                        runCatching{packageManager.getApplicationIcon(e.pkg).toBitmap(96,96).asImageBitmap()}.getOrNull()
                                            ?:runCatching{val bytes=android.util.Base64.decode(e.icon,android.util.Base64.DEFAULT);android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)?.asImageBitmap()}.getOrNull()
                                    }
                                    if(bitmap!=null){Image(bitmap,null,Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)));Spacer(Modifier.width(12.dp))}
                                    Column(Modifier.weight(1f)){
                                        Text(e.name,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                                        Text(if(current!=null)"Installata · v"+current.versionName else "Disponibile · v"+e.version,style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                                    }
                                    IconButton(onClick={startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT,e.name).putExtra(Intent.EXTRA_TEXT,"Prova "+e.name+" (Android): https://mdo-video.github.io/MDO-App-Store/"+android.net.Uri.encode(e.name.replace(" ", "-"))+"/"),"Condividi "+e.name))}){Icon(Icons.Default.Share,"Condividi")}
                                    IconButton(onClick={selected=null}){Icon(Icons.Default.Close,"Chiudi")}
                                }
                                HorizontalDivider(color=colors.outlineVariant)
                                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                                    guide?.let{
                                        Text(it.summary,style=MaterialTheme.typography.bodyLarge,color=colors.onSurface)
                                    }
                                    if(current!=null){
                                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                            Button(onClick={if(openApp(e))selected=null},modifier=Modifier.weight(1f)){Text("Apri applicazione")}
                                            if(e.pkg!=packageName){
                                                FilledTonalIconButton(onClick={requestUninstall(e,state)},enabled=canUninstall(e,state),
                                                    colors=IconButtonDefaults.filledTonalIconButtonColors(containerColor=colors.errorContainer,contentColor=colors.onErrorContainer)){
                                                    Icon(Icons.Default.Delete,"Disinstalla "+e.name)
                                                }
                                            }
                                        }
                                    }
                                    if(state.phase in setOf(Store.Phase.UPDATE,Store.Phase.AVAILABLE,Store.Phase.CONFIRM,Store.Phase.RESUME)){
                                        FilledTonalButton(onClick={
                                            if(!packageManager.canRequestPackageInstalls())authorize(listOf(e))
                                            else if(state.phase in setOf(Store.Phase.CONFIRM,Store.Phase.RESUME))Store.recoverSession(this@MainActivity,e)
                                            else Store.request(this@MainActivity,e)
                                            selected=null;tick++
                                        },modifier=Modifier.fillMaxWidth()){
                                            Text(when(state.phase){Store.Phase.UPDATE->"Aggiorna";Store.Phase.AVAILABLE->"Installa";else->"Continua installazione"})
                                        }
                                    }
                                    if(state.detail.isNotBlank())Text(state.detail,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    Screenshots(e.name)
                                    if(guide!=null)GuidePanel(e.pkg,guide)
                                    if(current!=null){
                                        FluidEngine.Panel(Modifier.fillMaxWidth(),18.dp){
                                            Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                                                Column(Modifier.weight(1f)){Text("Download automatici",fontWeight=FontWeight.Medium);Text("Per questa app",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)}
                                                Switch(checked=appAuto,onCheckedChange={appAuto=it;prefs.edit().putBoolean("enable:"+e.pkg,it).apply();if(it)Store.checkNow(this@MainActivity);tick++})
                                            }
                                        }
                                    }
                                    FluidEngine.Panel(Modifier.fillMaxWidth(),18.dp){
                                        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                            Row(Modifier.fillMaxWidth().clickable{notesExpanded=!notesExpanded},verticalAlignment=Alignment.CenterVertically){
                                                Column(Modifier.weight(1f)){Text("Novità della versione",fontWeight=FontWeight.Medium);Text("v"+e.version,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)}
                                                Icon(if(notesExpanded)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null)
                                            }
                                            if(notesExpanded){
                                                Text(e.notes.take(3000).ifBlank{"Nessuna nota di rilascio"},style=MaterialTheme.typography.bodySmall)
                                                TextButton(onClick={startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/mdo-video/"+e.repo+"/releases")))}){Text("Vedi su GitHub")}
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}




@Composable private fun GuidePanel(pkg:String,guide:AppGuide){
    var expanded by rememberSaveable(pkg){mutableStateOf(false)}
    val colors=MaterialTheme.colorScheme
    val type=MaterialTheme.typography
    FluidEngine.Panel(Modifier.fillMaxWidth(),18.dp){
        Column(Modifier.fillMaxWidth()){
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .semantics{stateDescription=if(expanded)"Espansa" else "Ridotta"}
                    .clickable(role=Role.Button,onClickLabel=if(expanded)"Riduci guida" else "Mostra guida"){expanded=!expanded}
                    .padding(horizontal=14.dp,vertical=13.dp),
                verticalAlignment=Alignment.CenterVertically
            ){
                Column(Modifier.weight(1f)){
                    Text("Come funziona",style=type.titleMedium,fontWeight=FontWeight.SemiBold)
                    if(!expanded)Text("Guida rapida in 3 passaggi",style=type.bodySmall,color=colors.onSurfaceVariant)
                }
                Icon(if(expanded)Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,null)
            }
            if(expanded){
                Column(Modifier.fillMaxWidth().padding(start=14.dp,end=14.dp,bottom=16.dp),
                    verticalArrangement=Arrangement.spacedBy(14.dp)){
                    Text(guide.about,style=type.bodyMedium,color=colors.onSurfaceVariant)
                    HorizontalDivider(color=colors.outlineVariant)
                    guide.steps.forEachIndexed{index,step->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            Box(Modifier.sizeIn(minWidth=28.dp,minHeight=28.dp)
                                .background(colors.primaryContainer,RoundedCornerShape(12.dp)).padding(4.dp),
                                contentAlignment=Alignment.Center){
                                Text((index+1).toString(),style=type.labelLarge,fontWeight=FontWeight.Bold,color=colors.onPrimaryContainer)
                            }
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                                Text(step.title,style=type.titleSmall,fontWeight=FontWeight.SemiBold)
                                Text(step.instruction,style=type.bodyMedium,color=colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
