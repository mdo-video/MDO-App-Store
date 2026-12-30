package it.mdovideo.store

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.work.*
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class Entry(val name:String,val repo:String,val pkg:String,val version:String,val code:Long,val target:Int,val min:Int,val bytes:Long,val sha:String,val signer:String,val url:String,val notes:String,val icon:String,val commercialMode:String="free",val priceCents:Int?=null,val publishedAt:Long=0L,val catalogAddedAt:Long=0L) {
    companion object {
        fun read(o:JSONObject)=Entry(o.getString("name"),o.getString("repo"),o.getString("package"),o.getString("version"),o.getLong("code"),o.getInt("target"),o.getInt("min"),o.getLong("bytes"),o.getString("sha256"),o.getString("signer"),o.getString("url"),o.optString("notes"),o.optString("icon").takeIf{it.length<=54000}.orEmpty(),o.optString("commercialMode","free").takeIf{it in setOf("free","freemium","paid")}?:"free",o.optInt("priceCents",-1).takeIf{it in 1..1_000_000},o.optLong("publishedAt",0L).coerceAtLeast(0L),o.optLong("catalogAddedAt",0L).coerceAtLeast(0L))
    }
}
// Catalog entries carry commercial mode and optional cents-based price for client-side display and access gating.
internal object Store {
    const val catalogUrl="https://github.com/mdo-video/MDO-App-Store/releases/download/catalog-v1/catalog-v2.json"
    private val repoName=Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
    fun prefs(c:Context)=c.getSharedPreferences("mdo-store",Context.MODE_PRIVATE)
    fun auto(c:Context)=prefs(c).getBoolean("auto",true)
    fun wifi(c:Context)=prefs(c).getBoolean("wifi",false)
    fun enabled(c:Context,e:Entry)=prefs(c).getBoolean("enable:"+e.pkg,true)
    fun msg(c:Context,pkg:String)=prefs(c).getString("status:"+pkg,"").orEmpty()
    fun status(c:Context,pkg:String,text:String)=prefs(c).edit().putString("status:"+pkg,text).apply()
    private val working=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val resetting=java.util.concurrent.atomic.AtomicBoolean(false)
    private val batchLock=Any()
    private val recentQueue=java.util.concurrent.ConcurrentHashMap<String,Long>()
    private const val JOB_TAG="mdo-install-v2"
    private const val PKG_TAG="mdo-package:"
    enum class Phase { READY, AVAILABLE, UPDATE, QUEUED, DOWNLOADING, INSTALLING, CONFIRM, RESUME, UNSUPPORTED }
    data class UiState(val phase:Phase,val detail:String="")
    fun queuedPackages(c:Context):Set<String>{
        val jobs=runCatching{WorkManager.getInstance(c).getWorkInfosByTag(JOB_TAG).get(5,TimeUnit.SECONDS)}.getOrDefault(emptyList())
        val result=jobs.filter{!it.state.isFinished}.flatMap{it.tags}.filter{it.startsWith(PKG_TAG)}.map{it.removePrefix(PKG_TAG)}.toMutableSet()
        val now=android.os.SystemClock.elapsedRealtime()
        recentQueue.entries.forEach{if(now-it.value<3000)result.add(it.key) else recentQueue.remove(it.key,it.value)}
        return result
    }
    fun hasPreparedApk(c:Context,e:Entry):Boolean{
        val name=e.pkg+"-"+e.code+"-"+e.sha+".apk"
        return File(File(c.filesDir,"verified-apks"),name).length()==e.bytes||
            File(File(c.cacheDir,"verified-apks"),name).length()==e.bytes
    }
    fun uiState(c:Context,e:Entry,installed:PackageInfo?,queued:Set<String>):UiState{
        val status=msg(c,e.pkg)
        if(installed!=null&&code(installed)>=e.code)return UiState(Phase.READY)
        if(!compatible(e))return UiState(Phase.UNSUPPORTED)
        if(sessionPending(c,e.pkg)){
            if(status.startsWith("Conferma Android")||confirmation(c,e.pkg)!=null)return UiState(Phase.CONFIRM,"Conferma richiesta da Android")
            val started=prefs(c).getLong("sessionAt:"+e.pkg,0L)
            val waitingTooLong=QueuePolicy.stalledSession(started,System.currentTimeMillis())
            if(!working.contains(e.pkg)&&(waitingTooLong||status.startsWith("Installazione o conferma")||status.startsWith("Gruppo in attesa")))
                return UiState(Phase.RESUME,"Sessione Android in attesa · continua senza riscaricare")
            return UiState(Phase.INSTALLING,"Installazione in corso…")
        }
        if(working.contains(e.pkg))return if(status.startsWith("Download"))UiState(Phase.DOWNLOADING,status) else UiState(Phase.INSTALLING,"Preparazione installazione…")
        if(e.pkg in queued||recentQueue[e.pkg]?.let{android.os.SystemClock.elapsedRealtime()-it<3000}==true){
            val detail=when {
                status.startsWith("Attesa Android")->if(hasPreparedApk(c,e))"APK scaricato · attesa Android" else status
                hasPreparedApk(c,e)->"APK scaricato · in attesa di installazione"
                else->"In coda · in attesa di avvio"
            }
            return UiState(Phase.QUEUED,detail)
        }
        if(hasPreparedApk(c,e))return UiState(Phase.RESUME,when {status.startsWith("Installazione non riuscita")->status;status.startsWith("Attesa Android")->"APK scaricato · riprendi installazione";else->"APK già scaricato · pronto per installazione"})
        val problem=if(status.startsWith("Installazione non riuscita")||status.startsWith("Gruppo non installato")||status.startsWith("Richiede passaggio")||status.startsWith("Errore")||status.startsWith("Attesa Android"))status else ""
        return UiState(if(installed==null)Phase.AVAILABLE else Phase.UPDATE,problem)
    }

    fun notifyChannel(c:Context){
        val nm=c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("updates","Installazione e aggiornamenti",NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel("new_apps","Nuove app disponibili",NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(AVAILABLE_CHANNEL,"Aggiornamenti disponibili",NotificationManager.IMPORTANCE_HIGH))
    }
    const val OPEN_UPDATES = "it.mdovideo.store.OPEN_UPDATES"
    private const val AVAILABLE_CHANNEL = "available_updates"
    // Reissue old ready notifications that previously opened Android's installer directly.
    private const val READY_ROUTE = 2
    fun readyNotified(c:Context,e:Entry)=prefs(c).getLong("ready_update:"+e.pkg,0)==e.code &&
        prefs(c).getInt("ready_route:"+e.pkg,0)==READY_ROUTE && hasPreparedApk(c,e)
    private fun announceReadyUpdate(c:Context,e:Entry){
        if(readyNotified(c,e))return
        notifyChannel(c)
        val nm=c.getSystemService(NotificationManager::class.java)
        if(!notificationsAllowed(c)||!nm.areNotificationsEnabled()||
            nm.getNotificationChannel(AVAILABLE_CHANNEL).importance==NotificationManager.IMPORTANCE_NONE)return
        // Explicit immutable PendingIntent to a private Activity. A notification
        // tap is consent for this exact prepared update, not for arbitrary APKs.
        val launch=Intent(c,ReadyUpdateActivity::class.java).setData(
            android.net.Uri.Builder().scheme("mdostore").authority("ready-update")
                .appendPath(e.pkg).appendPath(e.code.toString()).appendPath(e.sha).build()
        ).putExtra("pkg",e.pkg).putExtra("version",e.code).putExtra("sha",e.sha)
        val open=PendingIntent.getActivity(c,e.pkg.hashCode(),launch,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification=Notification.Builder(c,AVAILABLE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(e.name+" · aggiornamento pronto")
            .setContentText("Versione "+e.version+" verificata · tocca per installare")
            .setContentIntent(open).setAutoCancel(false)
            .addAction(android.R.drawable.stat_sys_download_done,"Installa",open).build()
        if(runCatching{nm.notify("available:"+e.pkg,1,notification)}.isSuccess)
            prefs(c).edit().putLong("ready_update:"+e.pkg,e.code).putInt("ready_route:"+e.pkg,READY_ROUTE).apply()
    }
    fun notifyReadyFailure(c:Context,pkg:String,version:Long){
        if(prefs(c).getLong("ready_update:"+pkg,0)!=version||!notificationsAllowed(c))return
        runCatching{
            notifyChannel(c)
            val name=cached(c).firstOrNull{it.pkg==pkg}?.name?:pkg
            val intent=Intent(c,MainActivity::class.java).setAction(OPEN_UPDATES).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val open=PendingIntent.getActivity(c,pkg.hashCode(),intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            c.getSystemService(NotificationManager::class.java).notify("available:"+pkg,1,
                Notification.Builder(c,AVAILABLE_CHANNEL).setSmallIcon(R.drawable.store_icon)
                    .setContentTitle(name+" · aggiornamento da riprendere")
                    .setContentText("Apri lo Store per verificare e riprovare")
                    .setContentIntent(open).setAutoCancel(false)
                    .addAction(android.R.drawable.stat_sys_download_done,"Apri Store",open).build())
        }
    }
    private fun announceAvailableUpdates(c:Context,previous:List<Entry>,entries:List<Entry>){
        notifyChannel(c)
        val p=prefs(c)
        val nm=c.getSystemService(NotificationManager::class.java)
        val availablePackages=entries.map{it.pkg}.toSet()
        for(old in previous)if(old.pkg !in availablePackages)nm.cancel("available:"+old.pkg,1)
        for(e in entries){
            val installed=info(c,e.pkg)
            val canUpdate=e.commercialMode!="paid" && installed!=null && code(installed)<e.code && compatible(e) && e.signer in signers(installed)
            if(!canUpdate){nm.cancel("available:"+e.pkg,1);if(installed!=null&&code(installed)>=e.code)clearDownloads(c,e.pkg,e.code);continue}
            if(readyNotified(c,e))continue
            if(auto(c)&&enabled(c,e)){nm.cancel("available:"+e.pkg,1);continue}
            val key="announced_update:"+e.pkg
            if(!LiveReleasePolicy.shouldAnnounce(code(installed!!),e.code,p.getLong(key,0)))continue
            if(!notificationsAllowed(c)||!nm.areNotificationsEnabled()||
                nm.getNotificationChannel(AVAILABLE_CHANNEL).importance==NotificationManager.IMPORTANCE_NONE)continue
            val intent=Intent(c,MainActivity::class.java).setAction(OPEN_UPDATES).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val open=PendingIntent.getActivity(c,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification=Notification.Builder(c,AVAILABLE_CHANNEL)
                .setSmallIcon(R.drawable.store_icon).setContentTitle(e.name+" · nuovo aggiornamento")
                .setContentText("Versione "+e.version+" disponibile. Tocca per aggiornare.")
                .setContentIntent(open).setAutoCancel(true).build()
            if(runCatching{nm.notify("available:"+e.pkg,1,notification)}.isSuccess)
                p.edit().putLong(key,e.code).apply()
        }
    }
    private fun announceNewApps(c:Context,previous:List<Entry>,entries:List<Entry>){
        val p=prefs(c)
        val current=entries.map{it.pkg}.toSet()
        val known=p.getStringSet("known_catalog_apps",null)?.toSet()
            ?: previous.map{it.pkg}.toSet().ifEmpty{current}
        val pending=p.getStringSet("pending_new_apps",emptySet()).orEmpty().toMutableSet()
        pending.addAll(current-known)
        pending.retainAll(current)
        notifyChannel(c)
        val nm=c.getSystemService(NotificationManager::class.java)
        for(e in entries.filter{it.pkg in pending}){
            if(info(c,e.pkg)!=null || !compatible(e)){pending.remove(e.pkg);continue}
            if(!notificationsAllowed(c) || !nm.areNotificationsEnabled() ||
                nm.getNotificationChannel("new_apps").importance==NotificationManager.IMPORTANCE_NONE)continue
            val intent=Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val open=PendingIntent.getActivity(c,e.pkg.hashCode(),intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification=Notification.Builder(c,"new_apps")
                .setSmallIcon(android.R.drawable.stat_notify_more)
                .setContentTitle("Nuova app disponibile")
                .setContentText(e.name)
                .setStyle(Notification.BigTextStyle().bigText(e.name+" è disponibile su MDO App Store."))
                .setContentIntent(open).setAutoCancel(true).build()
            if(runCatching{nm.notify("new_app:"+e.pkg,1,notification)}.isSuccess)pending.remove(e.pkg)
        }
        p.edit().putStringSet("known_catalog_apps",known+current).putStringSet("pending_new_apps",pending).apply()
    }

    private fun catalogFile(c:Context)=File(c.filesDir,"catalog.json")
    fun parse(raw:String):List<Entry>{
        val root=JSONObject(raw);require(root.getInt("schema")==1)
        val a=root.getJSONArray("apps");require(a.length()<=200)
        val result=(0 until a.length()).map { Entry.read(a.getJSONObject(it)) }.filterNot{it.repo=="ClaudeChat"}
        require(result.map{it.pkg}.distinct().size==result.size)
        result.forEach{ e->
            require(e.pkg!=ShizukuBootstrap.PKG && e.repo.matches(repoName) && e.repo != "." && e.repo != ".." && e.pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")))
            require(e.code>0&&e.bytes in 1..500_000_000L&&e.min>=21&&e.sha.matches(Regex("[a-f0-9]{64}"))&&e.signer.matches(Regex("[a-f0-9]{64}")))
            require(e.url.startsWith("https://github.com/mdo-video/"+e.repo+"/releases/download/")&&e.url.endsWith(".apk"))
        };return result.sortedWith(compareBy<Entry>{it.repo!="MDO-App-Store"}.thenBy{it.name.lowercase()})
    }
    fun cached(c:Context)=runCatching{
        val raw=catalogFile(c).readText()
        // Discard caches written by builds which lost the commercial policy.
        val apps=JSONObject(raw).getJSONArray("apps")
        require((0 until apps.length()).all{apps.getJSONObject(it).has("commercialMode")})
        parse(raw)
    }.getOrDefault(emptyList())
    fun manualEntry(c:Context,pkg:String):Entry? =
        if(pkg==ShizukuBootstrap.PKG)ShizukuBootstrap.entry(c) else cached(c).firstOrNull{it.pkg==pkg}

    @Synchronized fun refresh(c:Context,forceLive:Boolean=false):List<Entry>{
        val previous=cached(c)
        val central=runCatching{
            val conn=URL(catalogUrl).openConnection() as HttpURLConnection
            conn.connectTimeout=15000;conn.readTimeout=20000;conn.useCaches=false
            conn.setRequestProperty("Cache-Control","no-cache")
            try{
                val raw=conn.inputStream.use{input->val out=java.io.ByteArrayOutputStream();val b=ByteArray(8192);while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=4_000_000);out.write(b,0,n)};out.toByteArray()}
                parse(raw.toString(Charsets.UTF_8)).also{require(it.isNotEmpty())}
            }finally{conn.disconnect()}
        }.getOrElse{if(previous.isEmpty())throw it else previous}
        val entries=LiveReleases.merge(central,previous,forceLive)
        val array=JSONArray()
        entries.forEach{e->array.put(JSONObject().put("name",e.name).put("repo",e.repo).put("package",e.pkg).put("version",e.version)
            .put("code",e.code).put("target",e.target).put("min",e.min).put("bytes",e.bytes).put("sha256",e.sha)
            .put("signer",e.signer).put("url",e.url).put("notes",e.notes).put("icon",e.icon)
            .put("commercialMode",e.commercialMode).put("priceCents",e.priceCents ?: JSONObject.NULL).put("publishedAt",e.publishedAt).put("catalogAddedAt",e.catalogAddedAt))}
        val raw=JSONObject().put("schema",1).put("apps",array).toString().toByteArray(Charsets.UTF_8)
        val af=android.util.AtomicFile(catalogFile(c));val stream=af.startWrite()
        try{stream.write(raw);af.finishWrite(stream)}catch(e:Exception){af.failWrite(stream);throw e}
        runCatching { announceNewApps(c,previous,entries) }
        runCatching { announceAvailableUpdates(c,previous,entries) }
        prefs(c).edit().putLong("checked",System.currentTimeMillis()).apply();return entries
    }
    fun info(c:Context,pkg:String):PackageInfo?=try{c.packageManager.getPackageInfo(pkg, if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)}catch(e:PackageManager.NameNotFoundException){null}
    fun code(p:PackageInfo)=if(Build.VERSION.SDK_INT>=28)p.longVersionCode else p.versionCode.toLong()
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    private fun signers(p:PackageInfo):Set<String>{val a=if(Build.VERSION.SDK_INT>=28)p.signingInfo?.apkContentsSigners else p.signatures;return a.orEmpty().map{sha(it.toByteArray())}.toSet()}
    fun update(c:Context,e:Entry)=e.commercialMode!="paid" && info(c,e.pkg)?.let{code(it)<e.code}==true
    fun compatible(e:Entry)=Build.VERSION.SDK_INT>=e.min

    // A prepared notification grants consent only to its exact catalog version.
    fun readyNotificationEntry(c:Context,pkg:String,version:Long,sha:String):Entry?{
        val entry=cached(c).firstOrNull{it.pkg==pkg&&it.code==version&&it.sha==sha}?:return null
        val installed=info(c,pkg)?:return null
        return entry.takeIf{it.commercialMode!="paid"&&compatible(it)&&code(installed)<it.code&&signers(installed)==setOf(it.signer)&&hasPreparedApk(c,it)}
    }
    fun sessionPending(c:Context,pkg:String):Boolean{
        val pi=c.packageManager.packageInstaller
        val tracked=prefs(c).getInt("session:"+pkg,-1)
        return (tracked>=0&&pi.getSessionInfo(tracked)!=null)||pi.mySessions.any{it.appPackageName==pkg}
    }
    private fun downloads(c:Context)=File(c.filesDir,"verified-apks").apply{mkdirs()}
    private fun migrateDownload(c:Context,e:Entry,target:File){
        if(target.exists())return
        val old=File(File(c.cacheDir,"verified-apks"),target.name)
        if(verifyFile(old,e)){
            if(!old.renameTo(target)){old.copyTo(target,overwrite=true);old.delete()}
        }
    }
    fun confirmationKey(c:Context,pkg:String)=prefs(c).getString("batch:"+pkg,null)?:pkg
    fun claimPresentation(c:Context,pkg:String):Boolean{
        val key=confirmationKey(c,pkg)
        val session=prefs(c).getInt("session:"+pkg,-1)
        if(session<0)return false
        if(prefs(c).getInt("presented:"+key,-1)==session)return false
        prefs(c).edit().putInt("presented:"+key,session).apply()
        return true
    }
    fun finishSession(c:Context,pkg:String){
        prefs(c).edit().remove("session:"+pkg).remove("sessionAt:"+pkg).remove("presented:"+pkg).remove("show:"+pkg).apply()
    }
    private fun cachedApk(c:Context,e:Entry)=File(downloads(c),e.pkg+"-"+e.code+"-"+e.sha+".apk")
    fun clearDownloads(c:Context,pkg:String,version:Long?=null){
        downloads(c).listFiles()?.filter{it.name.startsWith(pkg+"-")&&(version==null||it.name.startsWith(pkg+"-"+version+"-"))}?.forEach{it.delete()}
    }
    private fun verifyFile(file:File,e:Entry):Boolean=runCatching{
        if(file.length()!=e.bytes)return@runCatching false
        val md=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;md.update(b,0,n)}}
        md.digest().joinToString(""){"%02x".format(it)}==e.sha
    }.getOrDefault(false)
    fun confirmation(c:Context,pkg:String):PendingIntent?{
        InstallResult.confirmations[pkg]?.let{return it}
        val group=prefs(c).getString("batch:"+pkg,null)
        if(group!=null){
            InstallResult.confirmations[group]?.let{return it}
            return runCatching{c.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull{it.id==(group.hashCode() and 0x7fffffff)}?.notification?.contentIntent}.getOrNull()
        }
        return runCatching{c.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull{it.id==(pkg.hashCode() and 0x7fffffff)}?.notification?.contentIntent}.getOrNull()
    }
    fun notificationsAllowed(c:Context)=Build.VERSION.SDK_INT<33||c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED
    fun recoverSession(c:Context,e:Entry){
        if(e.commercialMode=="paid"){status(c,e.pkg,"Licenza richiesta");return}
        // Explicit retry: if the confirmation vanished, recreate the session using the verified APK.
        confirmation(c,e.pkg)?.let{if(runCatching{it.send();true}.getOrDefault(false))return}
        if(working.contains(e.pkg))return
        if(!sessionPending(c,e.pkg)){request(c,e);return}
        val pi=c.packageManager.packageInstaller
        val group=prefs(c).getString("batch:"+e.pkg,null)
        if(Build.VERSION.SDK_INT>=29&&pi.mySessions.any{it.appPackageName==e.pkg&&it.parentSessionId>=0}){
            val parent=pi.mySessions.first{it.appPackageName==e.pkg&&it.parentSessionId>=0}.parentSessionId
            if(!runCatching{pi.abandonSession(parent);true}.getOrDefault(false))return
            val members=cached(c).filter{it.pkg==e.pkg||(group!=null&&prefs(c).getString("batch:"+it.pkg,null)==group)}
            members.forEach{finishSession(c,it.pkg);prefs(c).edit().remove("batch:"+it.pkg).apply()}
            if(group!=null){InstallResult.confirmations.remove(group);c.getSystemService(NotificationManager::class.java).cancel(group.hashCode() and 0x7fffffff)}
            requestBatch(c,members);return
        }
        pi.mySessions.filter{it.appPackageName==e.pkg}.forEach{runCatching{pi.abandonSession(it.sessionId)}}
        val tracked=prefs(c).getInt("session:"+e.pkg,-1)
        if(tracked>=0)runCatching{pi.abandonSession(tracked)}
        finishSession(c,e.pkg)
        prefs(c).edit().remove("declined:"+e.pkg).remove("retry:"+e.pkg).apply()
        request(c,e)
    }
    private fun autoConstraints(c:Context)=Constraints.Builder().setRequiredNetworkType(if(wifi(c))NetworkType.UNMETERED else NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()
    fun setSchedule(c:Context){
        val wm=WorkManager.getInstance(c)
        val constraints=autoConstraints(c)
        wm.enqueueUniquePeriodicWork("catalog-refresh",ExistingPeriodicWorkPolicy.UPDATE,PeriodicWorkRequestBuilder<CatalogWorker>(15,TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
        wm.enqueueUniquePeriodicWork("automatic",ExistingPeriodicWorkPolicy.UPDATE,PeriodicWorkRequestBuilder<AutoWorker>(15,TimeUnit.MINUTES).setConstraints(constraints).build())
        checkCatalogNow(c)
        checkNow(c)
    }
    fun checkCatalogNow(c:Context){
        if(resetting.get())return
        WorkManager.getInstance(c).enqueueUniqueWork("catalog-now",ExistingWorkPolicy.KEEP,OneTimeWorkRequestBuilder<CatalogWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }
    fun checkNow(c:Context){
        if(resetting.get())return
        WorkManager.getInstance(c).enqueueUniqueWork("automatic-now",ExistingWorkPolicy.KEEP,OneTimeWorkRequestBuilder<AutoWorker>().setConstraints(autoConstraints(c)).build())
    }
    fun silentEligible(c:Context,e:Entry):Boolean = QueuePolicy.canInstallAutomatically(info(c,e.pkg)!=null,auto(c)&&enabled(c,e),SilentInstaller.available(c),nativeSilentEligible(c,e))
    private fun nativeSilentEligible(c:Context,e:Entry):Boolean{
        if(Build.VERSION.SDK_INT<31)return false
        val minimumTarget=when{
            Build.VERSION.SDK_INT>=37->35
            Build.VERSION.SDK_INT>=36->34
            Build.VERSION.SDK_INT>=35->33
            Build.VERSION.SDK_INT>=34->31
            Build.VERSION.SDK_INT>=33->30
            else->29
        }
        if(e.target<minimumTarget)return false
        if(e.pkg==c.packageName)return true
        return runCatching{
            val source=c.packageManager.getInstallSourceInfo(e.pkg)
            val owner=if(Build.VERSION.SDK_INT>=34)source.updateOwnerPackageName else null
            (owner?:source.installingPackageName)==c.packageName
        }.getOrDefault(false)
    }
    fun uninstall(c:Context,e:Entry){
        require(e.pkg!=c.packageName){"Lo store si può rimuovere dalle impostazioni Android"}
        require(info(c,e.pkg)!=null){"App non installata"}
        require(!sessionPending(c,e.pkg)){"Attendi la conclusione dell'aggiornamento"}
        WorkManager.getInstance(c).cancelUniqueWork("install:"+e.pkg)
        c.startActivity(Intent(Intent.ACTION_DELETE,android.net.Uri.parse("package:"+e.pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun foregroundConfirmation(c:Context,entries:List<Entry>){
        for(e in entries){
            if(e.commercialMode=="paid")continue
            if(!prefs(c).getBoolean("show:"+e.pkg,false)||!msg(c,e.pkg).startsWith("Conferma Android")||!sessionPending(c,e.pkg))continue
            val action=confirmation(c,e.pkg)?:continue
            if(claimPresentation(c,e.pkg)){
                runCatching{action.send()}.onFailure{
                    prefs(c).edit().remove("presented:"+confirmationKey(c,e.pkg)).putBoolean("show:"+e.pkg,false).apply()
                }
                return
            }
        }
    }
    fun request(c:Context,e:Entry,preparedUpdateOnly:Boolean=false){
        if(e.commercialMode=="paid"){status(c,e.pkg,"Licenza richiesta");return}
        if(resetting.get()||sessionPending(c,e.pkg)||working.contains(e.pkg))return
        if(recentQueue[e.pkg]?.let{android.os.SystemClock.elapsedRealtime()-it<3000}==true)return
        recentQueue[e.pkg]=android.os.SystemClock.elapsedRealtime()
        prefs(c).edit().remove("declined:"+e.pkg).remove("retry:"+e.pkg).putBoolean("show:"+e.pkg,true).apply()
        status(c,e.pkg,"In coda…")
        val input=if(preparedUpdateOnly)workDataOf("pkg" to e.pkg,"ready_version" to e.code,"ready_sha" to e.sha) else workDataOf("pkg" to e.pkg)
        val w=OneTimeWorkRequestBuilder<ManualWorker>().setBackoffCriteria(BackoffPolicy.LINEAR,10,TimeUnit.SECONDS).addTag(JOB_TAG).addTag(PKG_TAG+e.pkg).setInputData(input)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if(preparedUpdateOnly)NetworkType.NOT_REQUIRED else NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(c).enqueueUniqueWork("install:"+e.pkg,ExistingWorkPolicy.KEEP,w)
    }
    fun requestBatch(c:Context,entries:List<Entry>){
        if(resetting.get())return
        val candidates=entries.filter{update(c,it)&&compatible(it)&&!sessionPending(c,it.pkg)&&!working.contains(it.pkg)}
        if(candidates.isEmpty())return
        synchronized(batchLock){
            val p=prefs(c)
            p.edit().putStringSet("batch_pending",p.getStringSet("batch_pending",emptySet()).orEmpty()+candidates.map{it.pkg}).apply()
        }
        candidates.forEach{status(c,it.pkg,"In coda…");prefs(c).edit().remove("declined:"+it.pkg).remove("retry:"+it.pkg).apply()}
        enqueueBatch(c,candidates)
    }
    private fun enqueueBatch(c:Context,candidates:List<Entry>){
        if(candidates.isEmpty()||resetting.get())return
        val builder=OneTimeWorkRequestBuilder<BatchWorker>().addTag(JOB_TAG).setInputData(workDataOf("packages" to candidates.map{it.pkg}.toTypedArray(),"installReady" to true)).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        candidates.forEach{builder.addTag(PKG_TAG+it.pkg);recentQueue[it.pkg]=android.os.SystemClock.elapsedRealtime()}
        val w=builder.setBackoffCriteria(BackoffPolicy.LINEAR,10,TimeUnit.SECONDS).build()
        WorkManager.getInstance(c).enqueueUniqueWork("install-batch",ExistingWorkPolicy.APPEND_OR_REPLACE,w)
    }
    fun finishBatchItem(c:Context,pkg:String){
        synchronized(batchLock){
            val p=prefs(c)
            p.edit().putStringSet("batch_pending",p.getStringSet("batch_pending",emptySet()).orEmpty()-pkg).apply()
        }
    }
    fun resumeBatchAfterResult(c:Context){
        if(resetting.get())return
        val pending=synchronized(batchLock){prefs(c).getStringSet("batch_pending",emptySet()).orEmpty().toSet()}
        if(pending.isEmpty())return
        val remaining=cached(c).filter{it.pkg in pending&&update(c,it)&&compatible(it)&&!sessionPending(c,it.pkg)&&
            prefs(c).getLong("declined:"+it.pkg,-1)!=it.code&&prefs(c).getLong("retry:"+it.pkg,0)<=System.currentTimeMillis()}
        enqueueBatch(c,remaining)
    }
    @Synchronized fun installBatch(c:Context,entries:List<Entry>,stopped:()->Boolean){
        if(Build.VERSION.SDK_INT<29){entries.forEach{install(c,it,false,stopped=stopped)};return}
        require(c.packageManager.canRequestPackageInstalls()){"Autorizza installazione app"}
        val pi=c.packageManager.packageInstaller
        val params=PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply{
            setMultiPackage()
            if(Build.VERSION.SDK_INT>=31)setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val parent=pi.createSession(params)
        val group="batch-"+parent
        val staged=mutableListOf<Entry>()
        var committed=false
        try{
            for(e in entries){
                if(stopped())error("Aggiornamento annullato")
                if(!update(c,e)||sessionPending(c,e.pkg))continue
                try{
                    install(c,e,false,parent,stopped=stopped)
                    if(pi.mySessions.any{it.appPackageName==e.pkg&&it.parentSessionId==parent})staged.add(e)
                }catch(ex:Exception){status(c,e.pkg,ex.message?:"Preparazione non riuscita")}
            }
            if(staged.isEmpty())return
            check(!stopped()){"Aggiornamento annullato"}
            val edit=prefs(c).edit()
            staged.forEach{edit.putString("batch:"+it.pkg,group).putInt("session:"+it.pkg,parent).putLong("sessionAt:"+it.pkg,System.currentTimeMillis()).putBoolean("show:"+it.pkg,true);status(c,it.pkg,"Installazione richiesta…")}
            edit.apply()
            val result=Intent(c,InstallResult::class.java).putExtra("pkg",group).putExtra("store_session",parent).putExtra("packages",staged.map{it.pkg}.toTypedArray()).putExtra("versions",staged.map{it.code}.toLongArray()).putExtra("automatic",true)
            val pending=PendingIntent.getBroadcast(c,parent,result,PendingIntent.FLAG_UPDATE_CURRENT or (if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0))
            pi.openSession(parent).use{it.commit(pending.intentSender)}
            committed=true
        }finally{
            if(!committed){runCatching{pi.abandonSession(parent)};staged.forEach{finishSession(c,it.pkg);prefs(c).edit().remove("batch:"+it.pkg).apply();status(c,it.pkg,"Aggiornamento da riprendere")}}
        }
    }
    // Do not create another committed session while Android is processing or
    // requesting confirmation for a previous one (including old group sessions).
    fun anySessionPending(c:Context):Boolean =
        c.packageManager.packageInstaller.mySessions.isNotEmpty()

    /**
     * Only abandon old, never-committed inactive sessions automatically. A committed session
     * may legitimately be waiting for Android's confirmation and must remain recoverable.
     */
    @Synchronized private fun pruneOrphanSessions(c:Context){
        if(Build.VERSION.SDK_INT<31||working.isNotEmpty())return
        val pi=c.packageManager.packageInstaller
        val now=System.currentTimeMillis()
        for(session in pi.mySessions){
            if(session.parentSessionId>=0||!QueuePolicy.abandonOrphan(session.isActive,session.isSealed,session.createdMillis,now))continue
            runCatching{pi.abandonSession(session.sessionId)}
        }
    }

    fun waitingForAndroid(c:Context,pkg:String,attempt:Int):Boolean {
        status(c,pkg,"Attesa Android · riprendi la coda se necessario")
        return QueuePolicy.retry(attempt)
    }

    /** Explicit user recovery. Cancels only our work and installer sessions, never apps or verified APKs. */
    fun restartQueue(c:Context,entries:List<Entry>):String? {
        if(!resetting.compareAndSet(false,true))return "Ripristino già in corso."
        var result:String?=null
        try{
            val wm=WorkManager.getInstance(c)
            wm.cancelAllWorkByTag(JOB_TAG).result.get(15,TimeUnit.SECONDS)
            wm.cancelUniqueWork("automatic-now").result.get(15,TimeUnit.SECONDS)
            wm.cancelUniqueWork("automatic").result.get(15,TimeUnit.SECONDS)
            synchronized(this){
                val pi=c.packageManager.packageInstaller
                val oldSessions=pi.mySessions.toList()
                val roots=oldSessions.filter{Build.VERSION.SDK_INT<29||it.parentSessionId<0}
                roots.forEach{runCatching{pi.abandonSession(it.sessionId)}}
                // Android may take a moment to remove an abandoned session.
                repeat(10){if(pi.mySessions.isNotEmpty())Thread.sleep(150)}
                val remaining=pi.mySessions.map{it.sessionId}.toSet()
                val p=prefs(c)
                val packages=(cached(c).map{it.pkg}+entries.map{it.pkg}+
                    p.all.keys.filter{it.startsWith("session:")}.map{it.removePrefix("session:")}+
                    oldSessions.mapNotNull{it.appPackageName}).toSet()
                val nm=c.getSystemService(NotificationManager::class.java)
                for(pkg in packages){
                    val tracked=p.getInt("session:"+pkg,-1)
                    if(tracked in remaining||pi.mySessions.any{it.appPackageName==pkg})continue
                    val key=confirmationKey(c,pkg)
                    InstallResult.confirmations.remove(key);nm.cancel(key.hashCode() and 0x7fffffff)
                    finishSession(c,pkg)
                    p.edit().remove("batch:"+pkg).remove("presented:"+key).remove("declined:"+pkg).remove("retry:"+pkg).apply()
                    if(entries.any{it.pkg==pkg})status(c,pkg,"APK conservato · pronto per riprendere")
                }
                synchronized(batchLock){p.edit().remove("batch_pending").apply()}
                recentQueue.clear()
                if(remaining.isNotEmpty())result="Android sta ancora elaborando una sessione. Conferma l'installazione o riprova tra poco."
            }
        }catch(e:Exception){result="Ripristino non riuscito: "+(e.message?:"riprova")}
        finally{resetting.set(false)}
        if(result==null)requestBatch(c,entries)
        setSchedule(c)
        return result
    }
    @Synchronized fun submit(c:Context,e:Entry,automatic:Boolean,prepareOnly:Boolean=false,preparedUpdateOnly:Boolean=false,stopped:()->Boolean):Boolean {
        if(resetting.get()||stopped())return false
        if(!prepareOnly){pruneOrphanSessions(c);if(anySessionPending(c))return false}
        install(c,e,automatic,prepareOnly=prepareOnly,preparedUpdateOnly=preparedUpdateOnly,stopped=stopped)
        return true
    }
    fun awaitSession(c:Context,stopped:()->Boolean):Boolean {
        pruneOrphanSessions(c)
        val deadline=android.os.SystemClock.elapsedRealtime()+45000
        while(anySessionPending(c)){
            if(resetting.get()||stopped()||android.os.SystemClock.elapsedRealtime()>=deadline)return false
            if(c.packageManager.packageInstaller.mySessions.any{session->
                session.appPackageName?.let{msg(c,it).startsWith("Conferma Android")}==true
            })return false
            try{Thread.sleep(500)}catch(e:InterruptedException){Thread.currentThread().interrupt();return false}
        }
        return true
    }
    @Synchronized fun install(c:Context,e:Entry,automatic:Boolean,parent:Int=-1,prepareOnly:Boolean=false,preparedUpdateOnly:Boolean=false,stopped:()->Boolean){
        check(!resetting.get()&&!stopped()){"Aggiornamento annullato"}
        require(e.commercialMode!="paid" && !e.url.contains("/mdo-license-required/")){"Licenza richiesta"}
        require(!automatic||prepareOnly){"Gli aggiornamenti automatici devono attendere la conferma dalla notifica"}
        require(compatible(e)){"Android non compatibile"}
        if(!prepareOnly)require(c.packageManager.canRequestPackageInstalls()){ "Abilita installazione app da questa fonte" }
        val installed=info(c,e.pkg)
        if(preparedUpdateOnly)require(installed!=null){"App non più installata: apri lo Store"}
        if(installed!=null&&code(installed)>=e.code){clearDownloads(c,e.pkg,e.code);status(c,e.pkg,"Aggiornata");return}
        if(automatic&&(installed==null||!auto(c)||!enabled(c,e)))return
        if(automatic&&!prepareOnly&&!silentEligible(c,e)){status(c,e.pkg,"Richiede passaggio allo store o compatibilità Android");return}
        if(sessionPending(c,e.pkg))return
        if(installed!=null)require(signers(installed)==setOf(e.signer)){"Firma diversa: aggiornamento bloccato, nessun dato cancellato"}
        val tmp=cachedApk(c,e)
        val partial=File(tmp.parentFile,tmp.name+".part")
        var sessionId=-1
        working.add(e.pkg);recentQueue.remove(e.pkg)
        try{
            migrateDownload(c,e,tmp)
            if(!verifyFile(tmp,e)){
            check(!preparedUpdateOnly){"APK preparato non più valido: apri lo Store per scaricarlo di nuovo"}
            clearDownloads(c,e.pkg)
            val md=MessageDigest.getInstance("SHA-256");val con=URL(e.url).openConnection() as HttpURLConnection
            con.connectTimeout=15000;con.readTimeout=30000
            var total=0L;var last=-1
            try{con.inputStream.use{input->partial.outputStream().use{out->val b=ByteArray(65536);while(true){if(stopped())error("Download annullato");val n=input.read(b);if(n<0)break;total+=n;require(total<=e.bytes){"Dimensione APK diversa"};md.update(b,0,n);out.write(b,0,n);val pct=(total*100/e.bytes).toInt();if(pct/5!=last){last=pct/5;status(c,e.pkg,"Download $pct%")}}}}}finally{con.disconnect()}
            require(total==e.bytes && md.digest().joinToString(""){"%02x".format(it)}==e.sha){"Integrità APK non valida"}
            check(partial.renameTo(tmp)){"Impossibile salvare APK verificato"}
            }else status(c,e.pkg,"APK già scaricato · installazione")
            val apk=c.packageManager.getPackageArchiveInfo(tmp.absolutePath,if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)?:error("APK non leggibile")
            require(apk.packageName==e.pkg&&code(apk)==e.code&&signers(apk)==setOf(e.signer)){"Identità, versione o firma APK non valida"}
            if(stopped()||(automatic&&(!auto(c)||!enabled(c,e)||info(c,e.pkg)==null))){status(c,e.pkg,"Rimandato");return}
            val current=info(c,e.pkg)
            if(preparedUpdateOnly)require(current!=null){"App non più installata: aggiornamento annullato"}
            if(current!=null&&code(current)>=e.code){clearDownloads(c,e.pkg,e.code);status(c,e.pkg,"Aggiornata");return}
            if(current!=null)require(signers(current)==setOf(e.signer)){"Firma installata cambiata"}
            if(automatic&&current==null)return
            if(prepareOnly){status(c,e.pkg,"APK verificato · pronto per installazione");announceReadyUpdate(c,e);return}
            // A notification may start the process cold, before Shizuku's binder arrives.
            // Wait briefly on the worker, not the UI; then use the normal fallback.
            if(preparedUpdateOnly&&SilentInstaller.enabled(c)){
                repeat(10){
                    if(!SilentInstaller.available(c)&&!stopped()&&!resetting.get())Thread.sleep(150)
                }
                check(!stopped()&&!resetting.get()){"Aggiornamento annullato"}
            }
            if(parent<0 && e.pkg!=ShizukuBootstrap.PKG && SilentInstaller.available(c)){
                status(c,e.pkg,"Installazione silenziosa tramite Shizuku…")
                try {
                    if(SilentInstaller.install(c,tmp,e.bytes){stopped()||resetting.get()||
                            !SilentInstaller.enabled(c)||(automatic&&(!auto(c)||!enabled(c,e)))}){
                        val done=info(c,e.pkg)
                        check(done!=null&&code(done)>=e.code&&signers(done)==setOf(e.signer)){"Installazione Shizuku da verificare"}
                        clearDownloads(c,e.pkg,e.code)
                        status(c,e.pkg,"Installata · aggiornata")
                        c.getSystemService(NotificationManager::class.java).cancel("available:"+e.pkg,1)
                        prefs(c).edit().remove("declined:"+e.pkg).remove("retry:"+e.pkg).apply()
                        return
                    }
                }catch(ex:Exception){
                    // A lost Binder after submission is not proof of failure.
                    val done=info(c,e.pkg)
                    if(done!=null&&code(done)>=e.code&&signers(done)==setOf(e.signer)){
                        clearDownloads(c,e.pkg,e.code);status(c,e.pkg,"Installata · aggiornata");c.getSystemService(NotificationManager::class.java).cancel("available:"+e.pkg,1);return
                    }
                    throw IllegalStateException("Installazione Shizuku non confermata: "+(ex.message?:"errore")+
                        ". Riprova o disattiva Shizuku nelle Opzioni.",ex)
                }
                // Connection unavailable before submission: keep normal Android flow.
            }
            if(stopped()||resetting.get()||(automatic&&(!auto(c)||!enabled(c,e))))return
            if(automatic&&!nativeSilentEligible(c,e)){
                status(c,e.pkg,"APK verificato · Shizuku non disponibile, pronto per installazione");return
            }
            val pi=c.packageManager.packageInstaller
            val params=PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply{
                setAppPackageName(e.pkg);setSize(e.bytes)
                // Use the verified archive's resources, even when an older version is installed.
                runCatching {
                    val app=android.content.pm.ApplicationInfo(requireNotNull(apk.applicationInfo))
                    app.sourceDir=tmp.absolutePath
                    app.publicSourceDir=tmp.absolutePath
                    val res=c.packageManager.getResourcesForApplication(app)
                    val icon=res.getDrawable(app.icon,null)
                    val size=c.getSystemService(android.app.ActivityManager::class.java).launcherLargeIconSize.coerceIn(48,512)
                    val bitmap=android.graphics.Bitmap.createBitmap(size,size,android.graphics.Bitmap.Config.ARGB_8888)
                    icon.setBounds(0,0,size,size)
                    icon.draw(android.graphics.Canvas(bitmap))
                    setAppIcon(bitmap)
                }.onFailure { android.util.Log.w("MDOStore","Icona APK non disponibile, uso quella di sistema",it) }
                if(Build.VERSION.SDK_INT>=31)setRequireUserAction(if(current!=null)PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                if(Build.VERSION.SDK_INT>=33)setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
            }
            sessionId=pi.createSession(params)
            pi.openSession(sessionId).use{s->tmp.inputStream().use{input->s.openWrite("base.apk",0,e.bytes).use{out->input.copyTo(out);s.fsync(out)}}
                if(parent>=0&&Build.VERSION.SDK_INT>=29){
                    pi.openSession(parent).use{it.addChildSessionId(sessionId)}
                    status(c,e.pkg,"APK pronto · aggiornamento di gruppo")
                }else{
                val result=Intent(c,InstallResult::class.java).putExtra("pkg",e.pkg).putExtra("store_session",sessionId).putExtra("version",e.code).putExtra("automatic",automatic)
                val pending=PendingIntent.getBroadcast(c,sessionId,result,PendingIntent.FLAG_UPDATE_CURRENT or (if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0))
                prefs(c).edit().putInt("session:"+e.pkg,sessionId).putLong("sessionAt:"+e.pkg,System.currentTimeMillis()).putBoolean("show:"+e.pkg,!automatic).apply()
                status(c,e.pkg,"Installazione richiesta…");s.commit(pending.intentSender)
                }
            };sessionId=-1
        }finally{if(sessionId>=0){runCatching{c.packageManager.packageInstaller.abandonSession(sessionId)};finishSession(c,e.pkg)};partial.delete();working.remove(e.pkg)}
    }
}
class ManualWorker(c:Context,p:WorkerParameters):Worker(c,p){override fun doWork():Result{
    val c=applicationContext
    val pkg=inputData.getString("pkg")?:return Result.failure()
    val expectedVersion=inputData.getLong("ready_version",-1)
    val preparedOnly=expectedVersion>0
    return try{
        if(preparedOnly&&Store.info(c,pkg)?.let{Store.code(it)>=expectedVersion}==true)return Result.success()
        val entry=if(preparedOnly) {
            Store.readyNotificationEntry(c,pkg,expectedVersion,inputData.getString("ready_sha").orEmpty())
                ?:error("Aggiornamento della notifica non più disponibile: apri lo Store")
        }else Store.manualEntry(c,pkg)?:Store.refresh(c).firstOrNull{it.pkg==pkg}?:error("App non disponibile nel catalogo")
        if(Store.info(c,pkg)?.let{Store.code(it)>=entry.code}==true)return Result.success()
        if(Store.sessionPending(c,pkg))return Result.success()
        if(!Store.submit(c,entry,false,preparedUpdateOnly=preparedOnly){isStopped})return if(Store.waitingForAndroid(c,pkg,runAttemptCount))Result.retry() else Result.success()
        Result.success()
    }catch(e:Exception){
        Store.status(c,pkg,"Installazione non riuscita: "+(e.message?:"errore"))
        if(preparedOnly)Store.notifyReadyFailure(c,pkg,expectedVersion)
        Result.failure()
    }
}}
class BatchWorker(c:Context,p:WorkerParameters):Worker(c,p){override fun doWork():Result{
    val c=applicationContext
    val pkgs=inputData.getStringArray("packages")?.toSet()?:return Result.failure()
    val entries=Store.cached(c).ifEmpty{try{Store.refresh(c)}catch(e:Exception){return if(QueuePolicy.retry(runAttemptCount))Result.retry() else Result.failure()}}
        .filter{it.pkg in pkgs}.sortedBy{it.pkg==c.packageName}
    fun blocked():Result {
        val remaining=entries.filter{Store.update(c,it)&&!Store.sessionPending(c,it.pkg)}
        remaining.forEach{Store.waitingForAndroid(c,it.pkg,runAttemptCount)}
        return if(QueuePolicy.retry(runAttemptCount))Result.retry() else Result.success()
    }
    for(e in entries){
        if(isStopped)return Result.success()
        if(!Store.update(c,e)||!Store.compatible(e)){Store.finishBatchItem(c,e.pkg);continue}
        if(Store.prefs(c).getLong("declined:"+e.pkg,-1)==e.code||
           Store.prefs(c).getLong("retry:"+e.pkg,0)>System.currentTimeMillis()||
           Store.msg(c,e.pkg).startsWith("Installazione non riuscita")){Store.finishBatchItem(c,e.pkg);continue}
        if(!Store.awaitSession(c){isStopped})return blocked()
        if(!Store.update(c,e)){Store.finishBatchItem(c,e.pkg);continue}
        if(Store.prefs(c).getLong("declined:"+e.pkg,-1)==e.code||
           Store.prefs(c).getLong("retry:"+e.pkg,0)>System.currentTimeMillis()){Store.finishBatchItem(c,e.pkg);continue}
        try{
            // One tap installs downloaded APKs or downloads, verifies, then installs missing ones.
            if(!Store.submit(c,e,false){isStopped})return blocked()
            if(!Store.awaitSession(c){isStopped})return blocked()
        }catch(ex:Exception){
            Store.status(c,e.pkg,"Installazione non riuscita: "+(ex.message?:"errore"))
            Store.finishBatchItem(c,e.pkg)
        }
    }
    return Result.success()
}}
class CatalogWorker(c:Context,p:WorkerParameters):Worker(c,p){override fun doWork():Result = try{Store.refresh(applicationContext);Result.success()}catch(e:Exception){Result.retry()}}
class AutoWorker(c:Context,p:WorkerParameters):Worker(c,p){override fun doWork():Result{
    val c=applicationContext
    val entries=try{Store.refresh(c)}catch(e:Exception){return Result.retry()}
    if(!Store.auto(c))return Result.success()
    if(Store.queuedPackages(c).isNotEmpty())return if(QueuePolicy.retry(runAttemptCount))Result.retry() else Result.success()
    for(e in entries.filter{Store.update(c,it)&&Store.enabled(c,it)&&Store.compatible(it)}.sortedBy{it.pkg==c.packageName}){
        if(isStopped||!Store.auto(c))break
        if(Store.queuedPackages(c).isNotEmpty())return if(QueuePolicy.retry(runAttemptCount))Result.retry() else Result.success()
        if(Store.prefs(c).getLong("declined:"+e.pkg,-1)==e.code||Store.prefs(c).getLong("retry:"+e.pkg,0)>System.currentTimeMillis())continue
        try{
            // Automatic now means download + verify only. Installation is always user-initiated.
            if(!Store.readyNotified(c,e))Store.submit(c,e,true,prepareOnly=true){isStopped}
        }catch(ex:Exception){Store.status(c,e.pkg,"Installazione non riuscita: "+(ex.message?:"Errore aggiornamento"));Store.prefs(c).edit().putLong("retry:"+e.pkg,System.currentTimeMillis()+30*60*1000).apply()}
    };return Result.success()
}}
class InstallResult:BroadcastReceiver(){
    companion object { val confirmations=java.util.concurrent.ConcurrentHashMap<String,PendingIntent>() }
    override fun onReceive(c:Context,i:Intent){
    val pkg=i.getStringExtra("pkg")?:return;val status=i.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE);val nm=c.getSystemService(NotificationManager::class.java);Store.notifyChannel(c)
    val id=pkg.hashCode() and 0x7fffffff
    val members=i.getStringArrayExtra("packages")
    val versions=i.getLongArrayExtra("versions")
    // Ignore late callbacks from abandoned sessions (including pre-upgrade sessions).
    val callbackSession=i.getIntExtra("store_session",i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID,-1))
    val callbackPackages=members?.toList()?:listOf(pkg)
    if(callbackSession>=0&&callbackPackages.none{Store.prefs(c).getInt("session:"+it,-1)==callbackSession})return
    if(members!=null&&versions!=null&&members.size==versions.size){
        when(status){
            PackageInstaller.STATUS_PENDING_USER_ACTION->{
                members.forEach{Store.status(c,it,"Conferma Android necessaria · gruppo");Store.prefs(c).edit().putBoolean("show:"+it,true).apply()}
                @Suppress("DEPRECATION") val confirm=i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?:return
                val action=PendingIntent.getActivity(c,id,confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                confirmations[pkg]=action
                runCatching{nm.notify(id,Notification.Builder(c,"updates").setSmallIcon(R.drawable.store_icon).setContentTitle("Aggiornamenti MDO pronti").setContentText("${members.size} app · conferma di sistema").setContentIntent(action).setAutoCancel(false).build())}
            }
            else->{
                confirmations.remove(pkg);nm.cancel(id)
                members.forEachIndexed{index,member->
                    Store.finishSession(c,member)
                    Store.finishBatchItem(c,member)
                    Store.prefs(c).edit().remove("batch:"+member).remove("presented:"+pkg).apply()
                    if(status==PackageInstaller.STATUS_SUCCESS){
                        Store.status(c,member,"Installata · aggiornata");nm.cancel("available:"+member,1);Store.clearDownloads(c,member,versions[index])
                        Store.prefs(c).edit().remove("declined:"+member).remove("retry:"+member).apply()
                    }else{
                        Store.status(c,member,"Gruppo non installato · APK conservato")
                        if(status==PackageInstaller.STATUS_FAILURE_ABORTED)Store.prefs(c).edit().putLong("declined:"+member,versions[index]).apply()
                    }
                }
                Store.resumeBatchAfterResult(c)
            }
        }
        return
    }
    when(status){
        PackageInstaller.STATUS_PENDING_USER_ACTION->{
            Store.status(c,pkg,"Conferma Android necessaria · apri lo Store o la notifica")
            Store.prefs(c).edit().putBoolean("show:"+pkg,true).apply()
            @Suppress("DEPRECATION") val confirm=i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?:return
            val action=PendingIntent.getActivity(c,id,confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            confirmations[pkg]=action
            runCatching { nm.notify(id,Notification.Builder(c,"updates").setSmallIcon(R.drawable.store_icon).setContentTitle("Conferma aggiornamento MDO").setContentText(pkg).setContentIntent(action).setAutoCancel(true).build()) }
            // The foreground Activity presents manual confirmations once; never launch a system UI from a background receiver.
        }
        PackageInstaller.STATUS_SUCCESS->{confirmations.remove(pkg);Store.finishSession(c,pkg);Store.status(c,pkg,"Installata · aggiornata");nm.cancel(id);nm.cancel("available:"+pkg,1);Store.clearDownloads(c,pkg,i.getLongExtra("version",-1));Store.prefs(c).edit().remove("declined:"+pkg).remove("retry:"+pkg).apply()}
        else->{confirmations.remove(pkg);Store.finishSession(c,pkg);Store.status(c,pkg,"Installazione non riuscita o annullata: "+i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty().take(180));if(status==PackageInstaller.STATUS_FAILURE_ABORTED)Store.prefs(c).edit().putLong("declined:"+pkg,i.getLongExtra("version",-1)).apply() else Store.prefs(c).edit().putLong("retry:"+pkg,System.currentTimeMillis()+30*60*1000).apply();nm.cancel(id)}
    }
    if(status!=PackageInstaller.STATUS_PENDING_USER_ACTION){
        Store.finishBatchItem(c,pkg)
        Store.resumeBatchAfterResult(c)
    }
}}

class StoreReplaced:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){if(i.action==Intent.ACTION_MY_PACKAGE_REPLACED)Store.setSchedule(c)}}



