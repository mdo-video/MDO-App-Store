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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
    // Remove the encrypted credentials left on devices that installed v1.0.62.
    // The old GitHub token must also be revoked on GitHub if it was created.
    private fun removeLegacyOwnerCredentials(){
        runCatching { deleteSharedPreferences("catalog_admin_vault") }
        runCatching {
            val store=java.security.KeyStore.getInstance("AndroidKeyStore").apply {load(null)}
            if(store.containsAlias("mdo_store_catalog_admin_v1"))store.deleteEntry("mdo_store_catalog_admin_v1")
        }
    }
    override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);removeLegacyOwnerCredentials();Shizuku.addRequestPermissionResultListener(shizukuPermission);enableEdgeToEdge();Store.notifyChannel(this);Store.setSchedule(this);setContent{StoreScreen()}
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
        var tab by rememberSaveable{mutableIntStateOf(if(XiaomiSetup.supported()&&XiaomiSetup.needsRestore(prefs.getInt(XiaomiSetup.PREF,0)))2 else if(intent?.action==Store.OPEN_UPDATES)1 else 0)};var theme by remember{mutableIntStateOf(prefs.getInt("theme",0))};var auto by remember{mutableStateOf(Store.auto(this))};var wifi by remember{mutableStateOf(Store.wifi(this))};var tick by remember{mutableIntStateOf(0)}
        var silent by remember{mutableStateOf(SilentInstaller.enabled(this))}
        val shizukuRunning=remember(tick){SilentInstaller.running()}
        val shizukuAuthorized=remember(tick){SilentInstaller.authorized()}
        var query by rememberSaveable{mutableStateOf("")};var selected by remember{mutableStateOf<Entry?>(null)};var category by rememberSaveable{mutableStateOf("Tutte")}
        var managedSort by rememberSaveable{mutableIntStateOf(0)}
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
        val updates=entries.filter{e->e.commercialMode!="paid"&&installed[e]?.let{Store.code(it)<e.code}==true}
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
        val filtered=remember(entries,query,category,tab){
            val words=query.trim().split(' ').filter{it.isNotBlank()}
            entries.filter{entry->
                val guide=AppGuides.find(entry.name)
                (tab!=0 || category=="Tutte" || category=="Gratuite"&&entry.commercialMode=="free" || category=="Freemium"&&entry.commercialMode=="freemium" || category=="A pagamento"&&entry.commercialMode=="paid" || catalogCategory(entry.name)==category) && words.all{word->entry.name.contains(word,true)||entry.repo.contains(word,true)||catalogCategory(entry.name).contains(word,true)||guide?.matches(word)==true}
            }
        }
        val managedApps=if(tab==3)filtered.filter{installed[it]!=null}.let{ apps ->
            when(managedSort){
                1->apps.sortedWith(compareByDescending<Entry>{installed[it]?.firstInstallTime?:0L}.thenBy{it.name.lowercase()})
                2->apps.sortedWith(compareByDescending<Entry>{it in updates}.thenBy{it.name.lowercase()})
                else->apps.sortedBy{it.name.lowercase()}
            }
        }else emptyList()
        // Stable for a day; recalculated on a catalog change or the next UTC day.
        val featuredDay=System.currentTimeMillis()/86_400_000L
        val featured=remember(entries,featuredDay){
            FeaturedPolicy.select(
                entries.filter{it.pkg!=packageName && Store.compatible(it)},
                featuredDay, {it.pkg}, {it.publishedAt}, {it.catalogAddedAt})
        }
        MaterialTheme(colorScheme=colors){
            Scaffold(containerColor=colors.background,bottomBar={
                Box(Modifier.navigationBarsPadding().padding(horizontal=14.dp,vertical=8.dp)){
                    FluidEngine.Panel(Modifier.fillMaxWidth(),26.dp){
                        NavigationBar(containerColor=Color.Transparent,windowInsets=WindowInsets(0,0,0,0)){
                            listOf(0 to "Esplora",3 to "Le mie app",1 to "Aggiorna",2 to "Opzioni").forEach{(i,label)->
                                NavigationBarItem(selected=tab==i,onClick={if(tab!=i){query="";tab=i}},icon={when(i){
                                    0->Icon(Icons.Default.Home,null)
                                    3->Icon(Icons.Default.List,null)
                                    1->BadgedBox(badge={if(updates.isNotEmpty())Badge{Text(updates.size.toString())}}){Icon(Icons.Default.Refresh,null)}
                                    else->Icon(Icons.Default.Settings,null)
                                }},label={Text(label,style=MaterialTheme.typography.labelSmall,maxLines=1)},colors=NavigationBarItemDefaults.colors(indicatorColor=colors.primaryContainer,selectedIconColor=colors.onPrimaryContainer,selectedTextColor=colors.primary,unselectedIconColor=colors.onSurfaceVariant,unselectedTextColor=colors.onSurfaceVariant))
                            }
                        }
                    }
                }
            }){pad->
                Box(Modifier.fillMaxSize().padding(pad),contentAlignment=Alignment.TopCenter){
                    PullToRefreshBox(isRefreshing=refreshing,onRefresh={refresh(true)},modifier=Modifier.widthIn(max=820.dp).fillMaxSize()){
                    val listState=key(tab){rememberLazyListState()}
                    LazyColumn(Modifier.fillMaxSize(),state=listState,contentPadding=PaddingValues(horizontal=18.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(if(tab==0||tab==3)8.dp else 12.dp)){
                        item{
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Image(painterResource(R.drawable.store_icon),null,Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)){
                                    Text(when(tab){0->"MDO App Store";3->"Le mie app";1->"Aggiornamenti";else->"Opzioni"},style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                    if(tab!=3)Text(when(tab){0->"${entries.size} applicazioni";1->if(updates.isEmpty())"Tutto aggiornato" else "${updates.size} disponibili";else->"Preferenze dello store"},style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                }
                                IconButton(onClick={refresh()},enabled=!refreshing){Icon(Icons.Default.Refresh,"Aggiorna catalogo")}
                            }
                        }
                        if(warning.isNotBlank())item{Text(warning,color=colors.onSurfaceVariant)}
                        if(tab!=2&&XiaomiSetup.supported()&&XiaomiSetup.needsRestore(prefs.getInt(XiaomiSetup.PREF,0)))item(key="xiaomi-restore-reminder"){
                            FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                Text("Configurazione Xiaomi in corso",fontWeight=FontWeight.SemiBold,color=colors.error)
                                Text("Prima di uscire, verifica di aver riattivato l'ottimizzazione di sistema.",style=MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick={query="";tab=2},modifier=Modifier.fillMaxWidth()){Text("Riprendi configurazione")}
                            }}
                        }
                        if(tab==3){
                            item(key="managed-overview"){
                                ManagedOverview(
                                    installedCount=installed.values.count{it!=null},
                                    updateCount=updates.size,
                                    checking=refreshing,
                                    catalogReady=entries.isNotEmpty(),
                                    onUpdates={query="";tab=1}
                                )
                            }
                            item(key="managed-search"){
                                OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),
                                    placeholder={Text("Cerca nelle tue app")},
                                    leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true,
                                    shape=RoundedCornerShape(24.dp),
                                    colors=OutlinedTextFieldDefaults.colors(unfocusedContainerColor=colors.surfaceContainer,focusedContainerColor=colors.surfaceContainer,unfocusedBorderColor=Color.Transparent),
                                    trailingIcon={if(query.isNotBlank())IconButton(onClick={query=""}){Icon(Icons.Default.Close,"Cancella ricerca")}})
                            }
                            item(key="managed-toolbar"){
                                ManagedToolbar(query,managedApps.size,managedSort){managedSort=it}
                            }
                            items(managedApps,key={it.pkg}){ e ->
                                val info=installed[e]
                                if(info!=null){
                                    val state=states[e]?:Store.UiState(Store.Phase.AVAILABLE)
                                    val canRemove=e.pkg!=packageName
                                    val perform:()->Unit={
                                        if(e.commercialMode=="paid"&&state.phase!=Store.Phase.READY){selected=e}
                                        else if(state.phase==Store.Phase.CONFIRM||state.phase==Store.Phase.RESUME){
                                            if(!packageManager.canRequestPackageInstalls())authorize(listOf(e))
                                            else{Store.recoverSession(this@MainActivity,e);tick++}
                                        }else if(state.phase==Store.Phase.READY){openApp(e)}
                                        else if(!packageManager.canRequestPackageInstalls())authorize(listOf(e))
                                        else{Store.request(this@MainActivity,e);tick++}
                                    }
                                    ManagedAppCard(
                                        e=e,
                                        version=info.versionName.orEmpty(),
                                        state=state,
                                        compatible=Store.compatible(e),
                                        pending=Store.sessionPending(this@MainActivity,e.pkg),
                                        showUninstall=canRemove,
                                        canUninstall=canUninstall(e,state),
                                        onDetails={selected=e},
                                        onAction=perform,
                                        onUninstall={requestUninstall(e,state)}
                                    )
                                }
                            }
                            if(!refreshing&&managedApps.isEmpty())item{
                                FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){
                                    Column(Modifier.fillMaxWidth().padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(10.dp)){
                                        Icon(if(query.isBlank())Icons.Default.List else Icons.Default.Search,null,modifier=Modifier.size(30.dp),tint=colors.primary)
                                        Text(if(query.isNotBlank())"Nessuna app trovata" else if(entries.isEmpty())"Catalogo non disponibile" else "Nessuna app installata",style=MaterialTheme.typography.titleMedium)
                                        if(query.isNotBlank())TextButton(onClick={query=""}){Text("Cancella ricerca")}
                                        else if(entries.isNotEmpty())Button(onClick={tab=0;category="Tutte"}){Text("Esplora catalogo")}
                                        else TextButton(onClick={refresh()}){Text("Riprova")}
                                    }
                                }
                            }
                        }else if(tab!=2){
                            if(tab==0){
                                item{
                                    OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),
                                        placeholder={Text("Cerca app o funzionalità")},
                                        leadingIcon={Icon(Icons.Default.Search,null)},singleLine=true,
                                        shape=RoundedCornerShape(26.dp),
                                        colors=OutlinedTextFieldDefaults.colors(unfocusedContainerColor=colors.surfaceContainer,focusedContainerColor=colors.surfaceContainer,unfocusedBorderColor=Color.Transparent),
                                        trailingIcon={if(query.isNotBlank())IconButton(onClick={query=""}){Icon(Icons.Default.Close,"Cancella ricerca")}})
                                }
                                if(tab==0){
                                    item{
                                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                            (listOf("Tutte","Gratuite","A pagamento","Freemium")+catalogCategories).forEach{label->
                                                FilterChip(selected=category==label,onClick={category=label},label={Text(label)},shape=RoundedCornerShape(22.dp),
                                                    colors=FilterChipDefaults.filterChipColors(selectedContainerColor=colors.primaryContainer,selectedLabelColor=colors.onPrimaryContainer))
                                            }
                                        }
                                    }
                                    if(query.isBlank()&&category=="Tutte"&&entries.isNotEmpty()){
                                        if(featured.isNotEmpty())item{
                                            Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                                                Text("In evidenza",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                                                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(12.dp)){
                                                    featured.forEachIndexed{index,e->
                                                        FeaturedApp(e,installed[e]!=null,index,onClick={selected=e})
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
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
                            val sections=when(tab){
                                1->listOf("Da aggiornare" to updates)
                                else->if(category=="Tutte")listOf("Gratuite" to filtered.filter{it.commercialMode=="free"}.sortedBy{it.name.lowercase()},"Freemium" to filtered.filter{it.commercialMode=="freemium"}.sortedBy{it.name.lowercase()},"A pagamento" to filtered.filter{it.commercialMode=="paid"}.sortedBy{it.name.lowercase()}) else listOf(category to filtered.sortedBy{it.name.lowercase()})
                            }
                            sections.filter{it.second.isNotEmpty()}.forEach{(label,list)->
                                item(key="section-"+label){Row(Modifier.fillMaxWidth().padding(top=6.dp,start=3.dp,end=3.dp),verticalAlignment=Alignment.CenterVertically){
                                    Text(label,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                                    Text("${list.size} app",style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
                                }}
                                items(list,key={it.pkg}){e->
                                            val info=installed[e];val state=states[e]?:Store.UiState(Store.Phase.AVAILABLE);val isUpdate=info!=null&&Store.code(info)<e.code
                                            val active=state.phase in setOf(Store.Phase.QUEUED,Store.Phase.DOWNLOADING,Store.Phase.INSTALLING)
                                            val action=when(state.phase){
                                                Store.Phase.READY->"Apri";Store.Phase.AVAILABLE->"Installa";Store.Phase.UPDATE->"Aggiorna"
                                                Store.Phase.QUEUED->"In coda";Store.Phase.DOWNLOADING->"Download";Store.Phase.INSTALLING->"Installazione"
                                                Store.Phase.CONFIRM->"Conferma";Store.Phase.RESUME->if(Store.sessionPending(this@MainActivity,e.pkg))"Continua" else "Installa";Store.Phase.UNSUPPORTED->"Non compatibile"
                                            }
                                            val perform:()->Unit={
                                                if(state.phase==Store.Phase.CONFIRM||state.phase==Store.Phase.RESUME){
                                                    if(!packageManager.canRequestPackageInstalls())authorize(listOf(e)) else{Store.recoverSession(this@MainActivity,e);tick++}
                                                }else if(state.phase==Store.Phase.READY){openApp(e)}
                                                else if(!packageManager.canRequestPackageInstalls())authorize(listOf(e))
                                                else{Store.request(this@MainActivity,e);tick++}
                                            }
                                            if(tab==0){
                                                ExploreAppCard(
                                                    e=e, installed=info!=null, state=state,
                                                    compatible=Store.compatible(e), action=action,
                                                    onDetails={selected=e},
                                                    onAction={
                                                        if(e.commercialMode=="paid"){
                                                            if(info!=null)openApp(e) else selected=e
                                                        }else if(state.phase==Store.Phase.UNSUPPORTED)selected=e
                                                        else perform()
                                                    }
                                                )
                                            }else{
                                                Row(Modifier.fillMaxWidth().heightIn(min=80.dp).padding(horizontal=2.dp,vertical=5.dp),verticalAlignment=Alignment.CenterVertically){
                                                    Row(Modifier.weight(1f).heightIn(min=48.dp).clip(RoundedCornerShape(12.dp))
                                                        .clickable(role=Role.Button,onClickLabel="Apri scheda "+e.name){selected=e},verticalAlignment=Alignment.CenterVertically){
                                                        CatalogIcon(e,info!=null,56)
                                                        Spacer(Modifier.width(12.dp))
                                                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                                                            Text(e.name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                                            Text(when { state.detail.isNotBlank() -> state.detail.take(140); isUpdate -> "v"+info?.versionName+" → "+e.version; else -> catalogSubtitle(e.name) },style=MaterialTheme.typography.bodySmall,color=if(isUpdate)colors.primary else colors.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                                                        }
                                                    }
                                                    Spacer(Modifier.width(6.dp))
                                                    if(action=="Aggiorna"||action=="Installa"||action=="Conferma"||action=="Continua")Button(onClick=perform,enabled=Store.compatible(e),contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp)){Text(action,style=MaterialTheme.typography.labelMedium)}
                                                    else FilledTonalButton(onClick=perform,enabled=state.phase!=Store.Phase.UNSUPPORTED&&!active,contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp)){Text(action,style=MaterialTheme.typography.labelMedium)}
                                                }
                                                HorizontalDivider(color=colors.outlineVariant.copy(alpha=.35f))
                                            }
                                }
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
                                        Text("Usa Shizuku per installare e aggiornare. Il sistema può richiedere una conferma.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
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
                                if(silent&&shizukuAuthorized)Text(if(XiaomiSetup.supported())"Se HyperOS richiede ancora conferma, segui la configurazione Xiaomi qui sotto." else "Shizuku autorizzato. Dopo un riavvio, controlla che sia ancora attivo.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                            }}}
                            if(XiaomiSetup.supported())item(key="xiaomi-setup"){FluidEngine.Panel(Modifier.fillMaxWidth(),20.dp){Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                                 XiaomiSetupPanel(
                                     authorized=shizukuAuthorized,
                                     silentEnabled=silent,
                                     onTest={query="";tab=0},
                                     onUseStandard={silent=false;prefs.edit().putBoolean(SilentInstaller.PREF,false).apply();tick++}
                                 )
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
                    BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal=14.dp,vertical=10.dp),contentAlignment=Alignment.Center){
                        val maxPanelHeight=maxHeight
                        FluidEngine.Panel(Modifier.widthIn(max=640.dp).fillMaxWidth(),26.dp){
                            Column(Modifier.heightIn(max=maxPanelHeight).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    CatalogIcon(e,current!=null,64)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)){
                                        Text(e.name,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
                                        Text(catalogCategory(e.name),style=MaterialTheme.typography.bodyMedium,color=colors.primary)
                                    }
                                    IconButton(onClick={startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT,e.name).putExtra(Intent.EXTRA_TEXT,"Prova "+e.name+" (Android): https://mdo-video.github.io/MDO-App-Store/"+android.net.Uri.encode(e.name.replace(" ", "-"))+"/"),"Condividi "+e.name))}){Icon(Icons.Default.Share,"Condividi")}
                                    IconButton(onClick={selected=null}){Icon(Icons.Default.Close,"Chiudi")}
                                }
                                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)){
                                    guide?.let{
                                        Text(it.summary,style=MaterialTheme.typography.bodyLarge,color=colors.onSurface)
                                    }
                                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                        DetailMetric("Versione",e.version,Modifier.weight(1f))
                                        DetailMetric("Download",apkSize(e.bytes),Modifier.weight(1f))
                                        DetailMetric("Stato",if(current!=null)"Installata" else "Disponibile",Modifier.weight(1f))
                                    }
                                    if(current!=null){
                                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                            if(state.phase==Store.Phase.READY)Button(onClick={if(openApp(e))selected=null},modifier=Modifier.weight(1f)){Text("Apri applicazione")}
                                            else OutlinedButton(onClick={if(openApp(e))selected=null},modifier=Modifier.weight(1f)){Text("Apri versione installata")}
                                            if(e.pkg!=packageName){
                                                FilledTonalIconButton(onClick={requestUninstall(e,state)},enabled=canUninstall(e,state),
                                                    colors=IconButtonDefaults.filledTonalIconButtonColors(containerColor=colors.surfaceContainer,contentColor=colors.onSurfaceVariant)){
                                                    Icon(Icons.Default.Delete,"Disinstalla "+e.name)
                                                }
                                            }
                                        }
                                    }
                                    if(e.commercialMode!="paid"&&state.phase in setOf(Store.Phase.UPDATE,Store.Phase.AVAILABLE,Store.Phase.CONFIRM,Store.Phase.RESUME)){
                                        Button(onClick={
                                            if(!packageManager.canRequestPackageInstalls())authorize(listOf(e))
                                            else if(state.phase in setOf(Store.Phase.CONFIRM,Store.Phase.RESUME))Store.recoverSession(this@MainActivity,e)
                                            else Store.request(this@MainActivity,e)
                                            selected=null;tick++
                                        },modifier=Modifier.fillMaxWidth()){
                                            Text(when(state.phase){Store.Phase.UPDATE->"Aggiorna";Store.Phase.AVAILABLE->"Installa";else->"Continua installazione"})
                                        }
                                    }
                                    if(e.commercialMode=="paid"){
                                        val price=catalogPrice(e.priceCents)
                                        val purchasePage:()->Unit={
                                            val slug=Uri.encode(e.name.replace(' ','-'))
                                            startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://mdo-video.github.io/MDO-App-Store/"+slug+"/")))
                                        }
                                        Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),color=colors.surfaceContainer){
                                            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                                                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                                    Text("Acquisto unico",style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant,modifier=Modifier.weight(1f))
                                                    if(price!=null)Text(price,style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold,color=colors.onSurface)
                                                }
                                                if(current==null){
                                                    Button(onClick=purchasePage,modifier=Modifier.fillMaxWidth(),enabled=Store.compatible(e)){
                                                        Text("Disponibilità e acquisto")
                                                    }
                                                }else{
                                                    OutlinedButton(onClick=purchasePage,modifier=Modifier.fillMaxWidth()){
                                                        Text("Gestisci acquisto")
                                                    }
                                                }
                                                Text("Acquisto e recupero della licenza dalla pagina ufficiale.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                            }
                                        }
                                    }
                                    if(e.commercialMode=="freemium")Text("Versione base gratuita · funzioni premium previste con licenza.",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    if(state.detail.isNotBlank())Text(state.detail,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    if(state.phase in setOf(Store.Phase.DOWNLOADING,Store.Phase.INSTALLING,Store.Phase.QUEUED))LinearProgressIndicator(Modifier.fillMaxWidth())
                                    if(state.phase==Store.Phase.UNSUPPORTED)Text("Non compatibile con questo dispositivo",style=MaterialTheme.typography.bodyMedium,color=colors.error)
                                    Screenshots(e.name)
                                    if(guide!=null){
                                        Text("Informazioni sull’app",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
                                        Text(guide.about,style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                                    }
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
                                                if(e.commercialMode!="paid")TextButton(onClick={startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/mdo-video/"+e.repo+"/releases")))}){Text("Vedi su GitHub")}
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

private val catalogCategories=listOf("Produttività","Video e fotografia","Mobilità","Benessere","Utility")

private fun catalogCategory(name:String):String=when(name.lowercase(java.util.Locale.ROOT)){
    "prisma","mdo ai","trading","magazzino marco","drivebridge"->"Produttività"
    "doppia","kelvinmeter","dimmer","torchtest","booth camera","booth control","booth tablet","booth dediche tv","booth dediche android 8"->"Video e fotografia"
    "rifornimento","intempo","jarvis","motioncues"->"Mobilità"
    "acqua"->"Benessere"
    else->"Utility"
}

private fun apkSize(bytes:Long):String=if(bytes<1_000_000) "${(bytes+999)/1000} KB" else String.format(java.util.Locale.ITALY,"%.1f MB",bytes/1_000_000.0)

@Composable private fun CatalogIcon(e:Entry,installed:Boolean,size:Int){
    val context=LocalContext.current
    val colors=MaterialTheme.colorScheme
    val bitmap=remember(e.pkg,installed,e.icon){
        val native=if(installed)runCatching{context.packageManager.getApplicationIcon(e.pkg).toBitmap(96,96).asImageBitmap()}.getOrNull() else null
        native?:runCatching{
            if(e.icon.isBlank())null else{
                val bytes=android.util.Base64.decode(e.icon,android.util.Base64.DEFAULT)
                val options=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
                if(options.outWidth !in 1..96||options.outHeight !in 1..96)null
                else android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)?.asImageBitmap()
            }
        }.getOrNull()
    }
    val shape=RoundedCornerShape((size/4).dp)
    if(bitmap!=null)Image(bitmap,null,Modifier.size(size.dp).clip(shape))
    else Box(Modifier.size(size.dp).clip(shape).background(colors.primaryContainer),contentAlignment=Alignment.Center){
        Text(e.name.take(2).uppercase(),fontWeight=FontWeight.Bold,color=colors.onPrimaryContainer)
    }
}


/** Short storefront descriptions; the full guides remain available in each app's detail sheet. */
private fun catalogSubtitle(name:String):String=when(name.lowercase(java.util.Locale.ROOT)){
    "acqua"->"Diario di idratazione"
    "booth camera"->"Riprese delle videodediche"
    "booth control"->"Regia remota delle videodediche"
    "booth tablet"->"Postazione per gli invitati"
    "conti"->"Contabilità personale e attività"
    "doppia"->"Monitoraggio di due Sony"
    "kelvinmeter"->"Temperatura colore della luce"
    "mdo ai"->"Assistente AI per le app MDO"
    "mdo skip"->"Gestione annunci video"
    "motioncues"->"Indicatori del movimento in viaggio"
    "prisma"->"Schede, routine e organizzazione"
    "rifornimento"->"Carburante, consumi e viaggi"
    "silent"->"Pausa automatica con i rumori"
    "trading"->"Portafoglio e investimenti"
    "accantona"->"Accantonamenti sugli incassi"
    "magazzino marco"->"Inventario e attrezzatura"
    "intempo","jarvis","in tempo"->"Preparazione, agenda e viaggi"
    "vicino"->"Trova dispositivi Bluetooth"
    "share"->"Condivisione di file in rete"
    "dimmer"->"Luminosità oltre il minimo"
    "torcia"->"Luce regolabile sullo schermo"
    "drivebridge"->"Android Auto sul tablet"
    "mdo app store"->"App e aggiornamenti MDO"
    else->AppGuides.find(name)?.summary?:catalogCategory(name)
}

private fun catalogPrice(cents:Int?):String?=cents?.let{java.lang.String.format(java.util.Locale.ITALY,"%.2f €",it/100.0)}

/** Storefront cards keep commerce separate from Android installation status.
 * The price opens details, never starts a purchase or bypasses a license check.
 */
@Composable private fun ExploreAppCard(
    e:Entry,
    installed:Boolean,
    state:Store.UiState,
    compatible:Boolean,
    action:String,
    onDetails:()->Unit,
    onAction:()->Unit
){
    val colors=MaterialTheme.colorScheme
    val paid=e.commercialMode=="paid"
    val active=state.phase in setOf(Store.Phase.QUEUED,Store.Phase.DOWNLOADING,Store.Phase.INSTALLING)
    val price=catalogPrice(e.priceCents)
    val label=when{
        paid&&installed->"Apri"
        active->if(state.phase==Store.Phase.QUEUED)"In coda" else "In corso"
        !compatible&&state.phase!=Store.Phase.READY->"Info"
        paid->price?:"Dettagli"
        else->action
    }
    val purchase=paid&&!installed&&compatible&&!active
    val enabled=(!active||paid&&installed)
    val important=purchase||label in setOf("Installa","Aggiorna","Conferma","Continua")
    val identity:@Composable (Modifier)->Unit={ modifier ->
        Row(modifier.clip(RoundedCornerShape(14.dp)).clickable(
            role=Role.Button,onClickLabel="Apri scheda "+e.name,onClick=onDetails
        ),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)){
            CatalogIcon(e,installed,54)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(e.name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(catalogSubtitle(e.name),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                if(e.commercialMode=="freemium")Text("Base gratuita",style=MaterialTheme.typography.labelSmall,color=colors.primary)
            }
        }
    }
    val control:@Composable ()->Unit={
        val padding=PaddingValues(horizontal=14.dp,vertical=8.dp)
        if(important){
            Button(onClick=onAction,enabled=enabled,modifier=Modifier.defaultMinSize(minWidth=82.dp),
                contentPadding=padding,colors=ButtonDefaults.buttonColors(containerColor=colors.primaryContainer,contentColor=colors.onPrimaryContainer)){
                Text(label,style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold)
            }
        }else{
            FilledTonalButton(onClick=onAction,enabled=enabled,modifier=Modifier.defaultMinSize(minWidth=82.dp),
                contentPadding=padding,colors=ButtonDefaults.filledTonalButtonColors(containerColor=colors.secondaryContainer,contentColor=colors.onSecondaryContainer)){
                Text(label,style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold)
            }
        }
    }
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),color=colors.surfaceContainer){
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=11.dp)){
            val stacked=maxWidth<270.dp||LocalDensity.current.fontScale>=1.3f
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(stacked){
                    identity(Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){control()}
                }else{
                    Row(Modifier.fillMaxWidth().heightIn(min=56.dp),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
                        identity(Modifier.weight(1f))
                        control()
                    }
                }
                if(!paid&&state.detail.isNotBlank()){
                    Text(state.detail,style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                if(active)LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable private fun FeaturedApp(e:Entry,installed:Boolean,index:Int,onClick:()->Unit){
    val tones=listOf(
        listOf(Color(0xFF123D45),Color(0xFF20685F)),
        listOf(Color(0xFF252C46),Color(0xFF415878)),
        listOf(Color(0xFF362C42),Color(0xFF5C4565)),
        listOf(Color(0xFF254238),Color(0xFF386754))
    )
    val shape=RoundedCornerShape(26.dp)
    Column(
        Modifier.width(284.dp).height(204.dp).clip(shape)
            .background(Brush.linearGradient(tones[index%tones.size]))
            .clickable(role=Role.Button,onClickLabel="Scopri "+e.name,onClick=onClick)
            .padding(16.dp),
        verticalArrangement=Arrangement.spacedBy(8.dp)
    ){
        Row(verticalAlignment=Alignment.CenterVertically){
            CatalogIcon(e,installed,54)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)){
                Text(catalogCategory(e.name),style=MaterialTheme.typography.labelMedium,color=Color(0xFFD8EEE8))
                Text(e.name,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold,color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
        Text(AppGuides.find(e.name)?.summary?:catalogCategory(e.name),style=MaterialTheme.typography.bodyMedium,color=Color.White,maxLines=3,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(if(installed)"Scopri l’app installata" else "Scopri l’app",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold,color=Color(0xFFD2FAEA),modifier=Modifier.weight(1f))
            Icon(Icons.Default.KeyboardArrowRight,null,tint=Color.White)
        }
    }
}

@Composable private fun DetailMetric(label:String,value:String,modifier:Modifier=Modifier){
    val colors=MaterialTheme.colorScheme
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainer).padding(horizontal=10.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text(label,style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
        Text(value,style=MaterialTheme.typography.bodyMedium,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
    }
}

/** Installed apps are a compact library, not a second promotional catalog. */
@Composable private fun ManagedOverview(
    installedCount:Int,
    updateCount:Int,
    checking:Boolean,
    catalogReady:Boolean,
    onUpdates:()->Unit
){
    val colors=MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(24.dp),color=colors.surfaceContainer){
        Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Row(Modifier.weight(1f).padding(start=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(colors.primaryContainer),contentAlignment=Alignment.Center){
                    Icon(Icons.Default.List,null,tint=colors.onPrimaryContainer,modifier=Modifier.size(22.dp))
                }
                Column{
                    Text(installedCount.toString(),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold,color=colors.onSurface)
                    Text("Installate",style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                }
            }
            Surface(onClick=onUpdates,modifier=Modifier.weight(1.15f),shape=RoundedCornerShape(18.dp),color=colors.primaryContainer,contentColor=colors.onPrimaryContainer){
                Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    Icon(if(updateCount==0&&!checking&&catalogReady)Icons.Default.CheckCircle else Icons.Default.Refresh,null,modifier=Modifier.size(22.dp))
                    Column(Modifier.weight(1f)){
                        Text(when{checking->"Verifica…";!catalogReady->"Catalogo";updateCount==0->"Aggiornate";else->updateCount.toString()},style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=2)
                        if(updateCount>0&&!checking)Text("Da aggiornare",style=MaterialTheme.typography.labelSmall,maxLines=2)
                        else if(!catalogReady&&!checking)Text("Non disponibile",style=MaterialTheme.typography.labelSmall,maxLines=2)
                    }
                    Icon(Icons.Default.KeyboardArrowRight,"Aggiornamenti",modifier=Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable private fun ManagedToolbar(query:String,count:Int,sort:Int,onSort:(Int)->Unit){
    val colors=MaterialTheme.colorScheme
    var sorting by remember{mutableStateOf(false)}
    val labels=listOf("Nome A–Z","Installate di recente","Aggiornamenti prima")
    Row(Modifier.fillMaxWidth().padding(start=4.dp),verticalAlignment=Alignment.CenterVertically){
        Text(if(query.isBlank())"Applicazioni" else if(count==1)"1 risultato" else "$count risultati",
            modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
        Box{
            TextButton(onClick={sorting=true},contentPadding=PaddingValues(horizontal=8.dp,vertical=4.dp)){
                Text(labels[sort.coerceIn(0,labels.lastIndex)],style=MaterialTheme.typography.labelMedium,color=colors.primary)
                Icon(Icons.Default.KeyboardArrowDown,"Ordina applicazioni",modifier=Modifier.size(18.dp))
            }
            DropdownMenu(expanded=sorting,onDismissRequest={sorting=false}){
                labels.forEachIndexed{i,label->
                    DropdownMenuItem(text={Text(label)},onClick={onSort(i);sorting=false},
                        trailingIcon={if(i==sort)Icon(Icons.Default.Check,null,tint=colors.primary)})
                }
            }
        }
    }
}

@Composable private fun ManagedAppCard(
    e:Entry,
    version:String,
    state:Store.UiState,
    compatible:Boolean,
    pending:Boolean,
    showUninstall:Boolean,
    canUninstall:Boolean,
    onDetails:()->Unit,
    onAction:()->Unit,
    onUninstall:()->Unit
){
    val colors=MaterialTheme.colorScheme
    val phase=state.phase
    val active=phase in setOf(Store.Phase.QUEUED,Store.Phase.DOWNLOADING,Store.Phase.INSTALLING)
    val action=when(phase){
        Store.Phase.READY->"Apri"
        Store.Phase.AVAILABLE->"Installa"
        Store.Phase.UPDATE->"Aggiorna"
        Store.Phase.QUEUED->"In coda"
        Store.Phase.DOWNLOADING,Store.Phase.INSTALLING->"In corso"
        Store.Phase.CONFIRM->"Conferma"
        Store.Phase.RESUME->if(pending)"Continua" else "Installa"
        Store.Phase.UNSUPPORTED->"Info"
    }
    val status=when(phase){
        Store.Phase.READY->null
        Store.Phase.UPDATE->"Nuova versione " + e.version
        Store.Phase.UNSUPPORTED->"Non compatibile"
        else->state.detail.takeIf{it.isNotBlank()}?:action
    }
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),color=colors.surfaceContainer){
        Column(Modifier.fillMaxWidth().padding(start=10.dp,end=4.dp,top=6.dp,bottom=6.dp)){
            Row(Modifier.fillMaxWidth().heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically){
                Row(
                    Modifier.weight(1f).heightIn(min=48.dp).clip(RoundedCornerShape(12.dp))
                        .clickable(role=Role.Button,onClickLabel="Apri scheda "+e.name,onClick=onDetails),
                    verticalAlignment=Alignment.CenterVertically
                ){
                    CatalogIcon(e,true,44)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                        Text(e.name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                        Text(if(version.isBlank())"Installata" else "v"+version,style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(4.dp))
                if(phase==Store.Phase.UNSUPPORTED){
                    TextButton(onClick=onDetails,contentPadding=PaddingValues(horizontal=10.dp)){Text("Info",style=MaterialTheme.typography.labelMedium)}
                }else if(phase in setOf(Store.Phase.UPDATE,Store.Phase.AVAILABLE,Store.Phase.CONFIRM,Store.Phase.RESUME)){
                    Button(onClick=onAction,enabled=compatible,contentPadding=PaddingValues(horizontal=12.dp,vertical=6.dp)){
                        Text(action,style=MaterialTheme.typography.labelMedium)
                    }
                }else{
                    FilledTonalButton(onClick=onAction,enabled=!active,contentPadding=PaddingValues(horizontal=14.dp,vertical=6.dp)){
                        Text(action,style=MaterialTheme.typography.labelMedium)
                    }
                }
                if(showUninstall){
                    IconButton(onClick=onUninstall,enabled=canUninstall,
                        colors=IconButtonDefaults.iconButtonColors(contentColor=colors.onSurfaceVariant.copy(alpha=.78f))){
                        Icon(Icons.Default.Delete,"Disinstalla "+e.name,modifier=Modifier.size(19.dp))
                    }
                }else Spacer(Modifier.width(48.dp))
            }
            if(status!=null){
                Text(status,modifier=Modifier.padding(start=54.dp,end=10.dp,bottom=4.dp),
                    style=MaterialTheme.typography.labelSmall,color=if(phase==Store.Phase.UPDATE)colors.primary else colors.onSurfaceVariant,
                    maxLines=2,overflow=TextOverflow.Ellipsis)
            }
            if(active)LinearProgressIndicator(Modifier.fillMaxWidth().padding(start=54.dp,end=10.dp,bottom=5.dp))
        }
    }
}
