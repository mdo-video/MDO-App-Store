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
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class Entry(val name:String,val repo:String,val pkg:String,val version:String,val code:Long,val target:Int,val min:Int,val bytes:Long,val sha:String,val signer:String,val url:String,val notes:String,val icon:String) {
    companion object {
        fun read(o:JSONObject)=Entry(o.getString("name"),o.getString("repo"),o.getString("package"),o.getString("version"),o.getLong("code"),o.getInt("target"),o.getInt("min"),o.getLong("bytes"),o.getString("sha256"),o.getString("signer"),o.getString("url"),o.optString("notes"),o.optString("icon").takeIf{it.length<=54000}.orEmpty())
    }
}
internal object Store {
    const val catalogUrl="https://github.com/mdo-video/MDO-App-Store/releases/download/catalog-v1/catalog.json"
    private val repos=setOf("Rifornimento","PromptBox","Acqua","MDO-Skip","Share","Silent","MotionCues","Vicino","Doppia","KelvinMeter","Dimmer","Booth","TorchTest","DriveBridge","Torcia","BoothDedicheTV","BoothDediche-Android-8","MDO-App-Store")
    fun prefs(c:Context)=c.getSharedPreferences("mdo-store",Context.MODE_PRIVATE)
    fun auto(c:Context)=prefs(c).getBoolean("auto",true)
    fun wifi(c:Context)=prefs(c).getBoolean("wifi",false)
    fun enabled(c:Context,e:Entry)=prefs(c).getBoolean("enable:"+e.pkg,true)
    fun msg(c:Context,pkg:String)=prefs(c).getString("status:"+pkg,"").orEmpty()
    fun status(c:Context,pkg:String,text:String)=prefs(c).edit().putString("status:"+pkg,text).apply()
    private val working=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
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
            if(status.startsWith("Installazione o conferma")||status.startsWith("Gruppo in attesa")||(!working.contains(e.pkg)&&e.pkg !in queued&&status.startsWith("In coda")))return UiState(Phase.RESUME,"Sessione presente · continua senza riscaricare")
            return UiState(Phase.INSTALLING,"Installazione in corso…")
        }
        if(working.contains(e.pkg))return if(status.startsWith("Download"))UiState(Phase.DOWNLOADING,status) else UiState(Phase.INSTALLING,"Preparazione installazione…")
        if(e.pkg in queued||recentQueue[e.pkg]?.let{android.os.SystemClock.elapsedRealtime()-it<3000}==true)return UiState(Phase.QUEUED,"In coda")
        if(hasPreparedApk(c,e))return UiState(Phase.RESUME,"APK già scaricato · pronto per installazione")
        val problem=if(status.startsWith("Installazione non riuscita")||status.startsWith("Gruppo non installato")||status.startsWith("Richiede passaggio")||status.startsWith("Errore"))status else ""
        return UiState(if(installed==null)Phase.AVAILABLE else Phase.UPDATE,problem)
    }
    fun notifyChannel(c:Context){c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("updates","Installazione e aggiornamenti",NotificationManager.IMPORTANCE_DEFAULT))}
    private fun catalogFile(c:Context)=File(c.filesDir,"catalog.json")
    fun parse(raw:String):List<Entry>{
        val root=JSONObject(raw);require(root.getInt("schema")==1)
        val a=root.getJSONArray("apps");require(a.length()<=60)
        val result=(0 until a.length()).map { Entry.read(a.getJSONObject(it)) }.filterNot{it.repo=="ClaudeChat"}
        require(result.map{it.pkg}.distinct().size==result.size)
        result.forEach{ e->
            require(e.repo in repos && e.pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")))
            require(e.code>0&&e.bytes in 1..500_000_000L&&e.min>=21&&e.sha.matches(Regex("[a-f0-9]{64}"))&&e.signer.matches(Regex("[a-f0-9]{64}")))
            require(e.url.startsWith("https://github.com/mdo-video/"+e.repo+"/releases/download/")&&e.url.endsWith(".apk"))
        };return result.sortedWith(compareBy<Entry>{it.repo!="MDO-App-Store"}.thenBy{it.name.lowercase()})
    }
    fun cached(c:Context)=runCatching{parse(catalogFile(c).readText())}.getOrDefault(emptyList())
    @Synchronized fun refresh(c:Context):List<Entry>{
        val conn=URL(catalogUrl).openConnection() as HttpURLConnection
        conn.connectTimeout=15000;conn.readTimeout=20000
        try{
            val raw=conn.inputStream.use{input->val out=java.io.ByteArrayOutputStream();val b=ByteArray(8192);while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=4_000_000);out.write(b,0,n)};out.toByteArray()}
            val entries=parse(raw.toString(Charsets.UTF_8));require(entries.isNotEmpty())
            val af=android.util.AtomicFile(catalogFile(c));val stream=af.startWrite()
            try{stream.write(raw);af.finishWrite(stream)}catch(e:Exception){af.failWrite(stream);throw e}
            prefs(c).edit().putLong("checked",System.currentTimeMillis()).apply();return entries
        }finally{conn.disconnect()}
    }
    fun info(c:Context,pkg:String):PackageInfo?=try{c.packageManager.getPackageInfo(pkg, if(Build.VERSION.SDK_INT>=28)PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES)}catch(e:PackageManager.NameNotFoundException){null}
    fun code(p:PackageInfo)=if(Build.VERSION.SDK_INT>=28)p.longVersionCode else p.versionCode.toLong()
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    private fun signers(p:PackageInfo):Set<String>{val a=if(Build.VERSION.SDK_INT>=28)p.signingInfo?.apkContentsSigners else p.signatures;return a.orEmpty().map{sha(it.toByteArray())}.toSet()}
    fun update(c:Context,e:Entry)=info(c,e.pkg)?.let{code(it)<e.code}==true
    fun compatible(e:Entry)=Build.VERSION.SDK_INT>=e.min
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
        prefs(c).edit().remove("session:"+pkg).remove("presented:"+pkg).remove("show:"+pkg).apply()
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
        if(!auto(c)){wm.cancelUniqueWork("automatic");wm.cancelUniqueWork("automatic-now");return}
        val constraints=autoConstraints(c)
        wm.enqueueUniquePeriodicWork("automatic",ExistingPeriodicWorkPolicy.UPDATE,PeriodicWorkRequestBuilder<AutoWorker>(15,TimeUnit.MINUTES).setConstraints(constraints).build())
        checkNow(c)
    }
    fun checkNow(c:Context){
        if(!auto(c))return
        WorkManager.getInstance(c).enqueueUniqueWork("automatic-now",ExistingWorkPolicy.KEEP,OneTimeWorkRequestBuilder<AutoWorker>().setConstraints(autoConstraints(c)).build())
    }
    fun silentEligible(c:Context,e:Entry):Boolean{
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
    fun request(c:Context,e:Entry){
        if(sessionPending(c,e.pkg)||working.contains(e.pkg))return
        if(recentQueue[e.pkg]?.let{android.os.SystemClock.elapsedRealtime()-it<3000}==true)return
        recentQueue[e.pkg]=android.os.SystemClock.elapsedRealtime()
        prefs(c).edit().remove("declined:"+e.pkg).remove("retry:"+e.pkg).putBoolean("show:"+e.pkg,true).apply()
        status(c,e.pkg,"In coda…")
        val w=OneTimeWorkRequestBuilder<ManualWorker>().setBackoffCriteria(BackoffPolicy.LINEAR,10,TimeUnit.SECONDS).addTag(JOB_TAG).addTag(PKG_TAG+e.pkg).setInputData(workDataOf("pkg" to e.pkg)).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(c).enqueueUniqueWork("install:"+e.pkg,ExistingWorkPolicy.KEEP,w)
    }
    fun requestBatch(c:Context,entries:List<Entry>,installReady:Boolean=entries.all{hasPreparedApk(c,it)}){
        val candidates=entries.filter{update(c,it)&&compatible(it)&&!sessionPending(c,it.pkg)&&!working.contains(it.pkg)}
        if(candidates.isEmpty())return
        candidates.forEach{status(c,it.pkg,"In coda…");prefs(c).edit().remove("declined:"+it.pkg).remove("retry:"+it.pkg).apply()}
        val builder=OneTimeWorkRequestBuilder<BatchWorker>().addTag(JOB_TAG).setInputData(workDataOf("packages" to candidates.map{it.pkg}.toTypedArray(),"installReady" to installReady)).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        candidates.forEach{builder.addTag(PKG_TAG+it.pkg);recentQueue[it.pkg]=android.os.SystemClock.elapsedRealtime()}
        val w=builder.setBackoffCriteria(BackoffPolicy.LINEAR,10,TimeUnit.SECONDS).build()
        WorkManager.getInstance(c).enqueueUniqueWork("install-batch",ExistingWorkPolicy.KEEP,w)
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
            staged.forEach{edit.putString("batch:"+it.pkg,group).putInt("session:"+it.pkg,parent).putBoolean("show:"+it.pkg,true);status(c,it.pkg,"Installazione richiesta…")}
            edit.apply()
            val result=Intent(c,InstallResult::class.java).putExtra("pkg",group).putExtra("packages",staged.map{it.pkg}.toTypedArray()).putExtra("versions",staged.map{it.code}.toLongArray()).putExtra("automatic",true)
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
    @Synchronized fun submit(c:Context,e:Entry,automatic:Boolean,prepareOnly:Boolean=false,stopped:()->Boolean):Boolean {
        if(!prepareOnly&&anySessionPending(c))return false
        install(c,e,automatic,prepareOnly=prepareOnly,stopped=stopped)
        return true
    }
    fun awaitSession(c:Context,stopped:()->Boolean):Boolean {
        val deadline=android.os.SystemClock.elapsedRealtime()+45000
        while(anySessionPending(c)){
            if(stopped()||android.os.SystemClock.elapsedRealtime()>=deadline)return false
            if(c.packageManager.packageInstaller.mySessions.any{session->
                session.appPackageName?.let{msg(c,it).startsWith("Conferma Android")}==true
            })return false
            try{Thread.sleep(500)}catch(e:InterruptedException){Thread.currentThread().interrupt();return false}
        }
        return true
    }
    @Synchronized fun install(c:Context,e:Entry,automatic:Boolean,parent:Int=-1,prepareOnly:Boolean=false,stopped:()->Boolean){
        require(compatible(e)){"Android non compatibile"}
        require(c.packageManager.canRequestPackageInstalls()){ "Abilita installazione app da questa fonte" }
        val installed=info(c,e.pkg)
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
            if(current!=null&&code(current)>=e.code){clearDownloads(c,e.pkg,e.code);status(c,e.pkg,"Aggiornata");return}
            if(current!=null)require(signers(current)==setOf(e.signer)){"Firma installata cambiata"}
            if(automatic&&current==null)return
            if(prepareOnly){status(c,e.pkg,"APK verificato · pronto per installazione");return}
            val pi=c.packageManager.packageInstaller
            val params=PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply{
                setAppPackageName(e.pkg);setSize(e.bytes)
                if(Build.VERSION.SDK_INT>=31)setRequireUserAction(if(current!=null)PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                if(Build.VERSION.SDK_INT>=33)setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
            }
            sessionId=pi.createSession(params)
            pi.openSession(sessionId).use{s->tmp.inputStream().use{input->s.openWrite("base.apk",0,e.bytes).use{out->input.copyTo(out);s.fsync(out)}}
                if(parent>=0&&Build.VERSION.SDK_INT>=29){
                    pi.openSession(parent).use{it.addChildSessionId(sessionId)}
                    status(c,e.pkg,"APK pronto · aggiornamento di gruppo")
                }else{
                val result=Intent(c,InstallResult::class.java).putExtra("pkg",e.pkg).putExtra("version",e.code).putExtra("automatic",automatic)
                val pending=PendingIntent.getBroadcast(c,sessionId,result,PendingIntent.FLAG_UPDATE_CURRENT or (if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0))
                prefs(c).edit().putInt("session:"+e.pkg,sessionId).putBoolean("show:"+e.pkg,!automatic).apply()
                status(c,e.pkg,"Installazione richiesta…");s.commit(pending.intentSender)
                }
            };sessionId=-1
        }finally{if(sessionId>=0){runCatching{c.packageManager.packageInstaller.abandonSession(sessionId)};finishSession(c,e.pkg)};partial.delete();working.remove(e.pkg)}
    }
}
class ManualWorker(c:Context,p:WorkerParameters):Worker(c,p){override fun doWork():Result{
    val c=applicationContext
    val pkg=inputData.getString("pkg")?:return Result.failure()
    return try{
        val entry=Store.cached(c).firstOrNull{it.pkg==pkg}?:Store.refresh(c).firstOrNull{it.pkg==pkg}?:error("App non disponibile nel catalogo")
        if(Store.info(c,pkg)?.let{Store.code(it)>=entry.code}==true)return Result.success()
        if(Store.sessionPending(c,pkg))return Result.success()
        if(!Store.submit(c,entry,false){isStopped})return Result.retry()
        Result.success()
    }catch(e:Exception){Store.status(c,pkg,"Installazione non riuscita: "+(e.message?:"errore"));Result.failure()}
}}
class BatchWorker(c:Context,p:WorkerParameters):Worker(c,p){override fun doWork():Result{
    val c=applicationContext
    val pkgs=inputData.getStringArray("packages")?.toSet()?:return Result.failure()
    // Legacy queued work without the new flag is treated as an explicit install.
    val installing=inputData.getBoolean("installReady",true)
    val entries=Store.cached(c).ifEmpty{try{Store.refresh(c)}catch(e:Exception){return Result.retry()}}
        .filter{it.pkg in pkgs}.sortedBy{it.pkg==c.packageName}
    for(e in entries){
        if(isStopped)return Result.retry()
        if(!Store.update(c,e)||!Store.compatible(e))continue
        if(installing){
            if(Store.prefs(c).getLong("declined:"+e.pkg,-1)==e.code||
               Store.prefs(c).getLong("retry:"+e.pkg,0)>System.currentTimeMillis()||
               Store.msg(c,e.pkg).startsWith("Installazione non riuscita"))continue
            if(!Store.awaitSession(c){isStopped})return Result.retry()
            if(!Store.update(c,e))continue
            // A confirmation or failure callback may have arrived while waiting.
            if(Store.prefs(c).getLong("declined:"+e.pkg,-1)==e.code||
               Store.prefs(c).getLong("retry:"+e.pkg,0)>System.currentTimeMillis())continue
        }
        try{
            if(!Store.submit(c,e,false,prepareOnly=!installing){isStopped})return Result.retry()
            if(installing&&!Store.awaitSession(c){isStopped})return Result.retry()
        }catch(ex:Exception){
            Store.status(c,e.pkg,"Installazione non riuscita: "+(ex.message?:"errore"))
        }
    }
    return Result.success()
}}
class AutoWorker(c:Context,p:WorkerParameters):Worker(c,p){override fun doWork():Result{
    val c=applicationContext;if(!Store.auto(c))return Result.success()
    if(Store.queuedPackages(c).isNotEmpty())return Result.retry()
    val entries=try{Store.refresh(c)}catch(e:Exception){return Result.retry()}
    if(!c.packageManager.canRequestPackageInstalls())return Result.success()
    for(e in entries.filter{Store.update(c,it)&&Store.enabled(c,it)&&Store.compatible(it)}.sortedBy{it.pkg==c.packageName}){
        if(isStopped||!Store.auto(c))break
        if(Store.queuedPackages(c).isNotEmpty())return Result.retry()
        if(Store.prefs(c).getLong("declined:"+e.pkg,-1)==e.code||Store.prefs(c).getLong("retry:"+e.pkg,0)>System.currentTimeMillis())continue
        try{
            if(!Store.silentEligible(c,e)){
                if(!Store.hasPreparedApk(c,e))Store.submit(c,e,true,prepareOnly=true){isStopped}
                continue
            }
            if(!Store.awaitSession(c){isStopped})return Result.retry()
            if(!Store.submit(c,e,true){isStopped})return Result.retry()
            if(!Store.awaitSession(c){isStopped})return Result.retry()
        }catch(ex:Exception){Store.status(c,e.pkg,ex.message?:"Errore aggiornamento");Store.prefs(c).edit().putLong("retry:"+e.pkg,System.currentTimeMillis()+30*60*1000).apply()}
    };return Result.success()
}}
class InstallResult:BroadcastReceiver(){
    companion object { val confirmations=java.util.concurrent.ConcurrentHashMap<String,PendingIntent>() }
    override fun onReceive(c:Context,i:Intent){
    val pkg=i.getStringExtra("pkg")?:return;val status=i.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE);val nm=c.getSystemService(NotificationManager::class.java);Store.notifyChannel(c)
    val id=pkg.hashCode() and 0x7fffffff
    val members=i.getStringArrayExtra("packages")
    val versions=i.getLongArrayExtra("versions")
    if(members!=null&&versions!=null&&members.size==versions.size){
        when(status){
            PackageInstaller.STATUS_PENDING_USER_ACTION->{
                members.forEach{Store.status(c,it,"Conferma Android necessaria · gruppo")}
                @Suppress("DEPRECATION") val confirm=i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?:return
                val action=PendingIntent.getActivity(c,id,confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                confirmations[pkg]=action
                runCatching{nm.notify(id,Notification.Builder(c,"updates").setSmallIcon(R.drawable.store_icon).setContentTitle("Aggiornamenti MDO pronti").setContentText("${members.size} app · conferma di sistema").setContentIntent(action).setAutoCancel(false).build())}
            }
            else->{
                confirmations.remove(pkg);nm.cancel(id)
                members.forEachIndexed{index,member->
                    Store.finishSession(c,member)
                    Store.prefs(c).edit().remove("batch:"+member).remove("presented:"+pkg).apply()
                    if(status==PackageInstaller.STATUS_SUCCESS){
                        Store.status(c,member,"Installata · aggiornata");Store.clearDownloads(c,member,versions[index])
                        Store.prefs(c).edit().remove("declined:"+member).remove("retry:"+member).apply()
                    }else{
                        Store.status(c,member,"Gruppo non installato · APK conservato")
                        if(status==PackageInstaller.STATUS_FAILURE_ABORTED)Store.prefs(c).edit().putLong("declined:"+member,versions[index]).apply()
                    }
                }
            }
        }
        return
    }
    when(status){
        PackageInstaller.STATUS_PENDING_USER_ACTION->{
            Store.status(c,pkg,"Conferma Android necessaria · apri la notifica")
            @Suppress("DEPRECATION") val confirm=i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?:return
            val action=PendingIntent.getActivity(c,id,confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            confirmations[pkg]=action
            runCatching { nm.notify(id,Notification.Builder(c,"updates").setSmallIcon(R.drawable.store_icon).setContentTitle("Conferma aggiornamento MDO").setContentText(pkg).setContentIntent(action).setAutoCancel(true).build()) }
            // The foreground Activity presents manual confirmations once; never launch a system UI from a background receiver.
        }
        PackageInstaller.STATUS_SUCCESS->{confirmations.remove(pkg);Store.finishSession(c,pkg);Store.status(c,pkg,"Installata · aggiornata");nm.cancel(id);Store.clearDownloads(c,pkg,i.getLongExtra("version",-1));Store.prefs(c).edit().remove("declined:"+pkg).remove("retry:"+pkg).apply()}
        else->{confirmations.remove(pkg);Store.finishSession(c,pkg);Store.status(c,pkg,"Installazione non riuscita o annullata: "+i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty().take(180));if(status==PackageInstaller.STATUS_FAILURE_ABORTED)Store.prefs(c).edit().putLong("declined:"+pkg,i.getLongExtra("version",-1)).apply() else Store.prefs(c).edit().putLong("retry:"+pkg,System.currentTimeMillis()+30*60*1000).apply();nm.cancel(id)}
    }
}}

class StoreReplaced:BroadcastReceiver(){override fun onReceive(c:Context,i:Intent){if(i.action==Intent.ACTION_MY_PACKAGE_REPLACED)Store.setSchedule(c)}}
