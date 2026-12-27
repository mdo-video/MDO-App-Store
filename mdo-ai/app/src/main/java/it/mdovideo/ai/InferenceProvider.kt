package it.mdovideo.ai

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import java.security.MessageDigest

internal object Clients {
    val packages=linkedMapOf("app.acqua" to "Acqua","com.mdovideo.rifornimento" to "Rifornimento","com.promptbox" to "Prisma","it.mdovideo.skip" to "MDO Skip","it.inventario.magazzino_marco" to "Magazzino Marco")
    private fun prefs(c:Context)=c.getSharedPreferences("clients",Context.MODE_PRIVATE)
    fun fingerprint(c:Context,pkg:String):String?=runCatching {
        val p=c.packageManager.getPackageInfo(pkg,PackageManager.GET_SIGNING_CERTIFICATES)
        val s=p.signingInfo?.apkContentsSigners.orEmpty()
        if(s.isEmpty())null else s.map{sig->MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString(""){"%02x".format(it)}}.sorted().joinToString(":")
    }.getOrNull()
    fun allowed(c:Context,pkg:String):Boolean {
        if(pkg !in packages)return false
        val current=fingerprint(c,pkg)?:return false
        if(pkg=="it.inventario.magazzino_marco"&&current!="5fd5c16367af2c2b3ddb91abbf7b01272bc8c4dd157e54a7790ce7951d4a2808")return false
        return prefs(c).getString(pkg,null)==current
    }
    private fun modeKey(c:Context,pkg:String):String="mode:"+pkg+":"+(fingerprint(c,pkg)?:"unavailable")
    fun modeConfigured(c:Context,pkg:String):Boolean=prefs(c).contains(modeKey(c,pkg))
    fun offlineOnly(c:Context,pkg:String):Boolean=ChatPolicy.linkedOffline(pkg,prefs(c).getString(modeKey(c,pkg),null))
    fun setOffline(c:Context,pkg:String,offline:Boolean){
        require(pkg in packages&&pkg!="it.mdovideo.skip"&&allowed(c,pkg))
        check(prefs(c).edit().putString(modeKey(c,pkg),if(offline)"offline" else "auto").commit())
    }
    fun dataAllowed(c:Context,pkg:String):Boolean{
        val signer=fingerprint(c,pkg)?:return false
        return pkg in setOf("app.acqua","com.promptbox")&&allowed(c,pkg)&&prefs(c).getString("data:"+pkg,null)==signer
    }
    fun setData(c:Context,pkg:String,allow:Boolean){
        require(pkg in setOf("app.acqua","com.promptbox"))
        val edit=prefs(c).edit()
        if(allow){require(allowed(c,pkg));edit.putString("data:"+pkg,fingerprint(c,pkg))}
        else edit.remove("data:"+pkg)
        check(edit.commit())
    }
    fun visionAllowed(c:Context,pkg:String):Boolean {
        val signer=fingerprint(c,pkg)?:return false
        return allowed(c,pkg)&&prefs(c).getString("vision:"+pkg,null)==signer
    }
    fun setVision(c:Context,pkg:String,allow:Boolean){
        require(pkg in packages)
        val edit=prefs(c).edit()
        if(allow){require(allowed(c,pkg));edit.putString("vision:"+pkg,fingerprint(c,pkg))}
        else edit.remove("vision:"+pkg)
        check(edit.commit())
    }
    fun set(c:Context,pkg:String,allow:Boolean){
        require(pkg in packages)
        val e=prefs(c).edit()
        if(allow)e.putString(pkg,fingerprint(c,pkg)?:error("App non installata")) else e.remove(pkg).remove("vision:"+pkg).remove("data:"+pkg).remove(modeKey(c,pkg))
        e.apply()
    }
}
class InferenceProvider:ContentProvider(){
    override fun onCreate()=true
    override fun call(method:String,arg:String?,extras:Bundle?):Bundle{
        val c=context?:error("MDO AI non disponibile")
        val caller=callingPackage?:throw SecurityException("Chiamante sconosciuto")
        if(!Clients.allowed(c,caller))throw SecurityException("App non autorizzata in MDO AI")
        val offlineOnly=Clients.offlineOnly(c,caller)
        return Bundle().apply {
            when(method){
                "status"->{
                    putInt("protocol",4)
                    putBoolean("central_mode",true)
                    putBoolean("mode_configured",Clients.modeConfigured(c,caller))
                    putBoolean("offline_only",offlineOnly)
                    putBoolean("data_authorized",Clients.dataAllowed(c,caller))
                    putBoolean("structured_chat",true)
                    putBoolean("ready",LocalEngine.ready(c))
                    putBoolean("cloud_configured",CloudEngine.configured(c))
                    putBoolean("cloud_enabled",CloudEngine.enabled(c))
                    putBoolean("cloud_authorized",!offlineOnly&&CloudEngine.allowed(c,caller))
                    putInt("cloud_remaining",CloudEngine.remaining(c))
                    putBoolean("router_configured",RouterEngine.configured(c))
                    putBoolean("router_enabled",RouterEngine.enabled(c))
                    putBoolean("router_authorized",!offlineOnly&&RouterEngine.allowed(c,caller))
                    putInt("router_remaining",RouterEngine.remaining(c))
                    val google=!offlineOnly&&CloudEngine.enabled(c)&&CloudEngine.allowed(c,caller)&&CloudEngine.remaining(c)>0
                    val router=!offlineOnly&&RouterEngine.enabled(c)&&RouterEngine.remaining(c)>0&&(RouterEngine.allowed(c,caller)||RouterEngine.freeAllowed(c,caller))
                    putBoolean("free_authorized",!offlineOnly&&RouterEngine.freeAllowed(c,caller))
                    putBoolean("vision_authorized",Clients.visionAllowed(c,caller))
                    putBoolean("online_ready",google||router)
                    putBoolean("auto_ready",LocalEngine.ready(c)||google||router)
                    putBoolean("vision_ready",Clients.visionAllowed(c,caller)&&(google||router))
                }
                "generate_auto"->{
                    val prompt=extras?.getString("prompt").orEmpty()
                    try{val answer=SharedInference.generate(c,prompt,if(offlineOnly)"local" else SharedInference.AUTO,!offlineOnly&&CloudEngine.allowed(c,caller),false);putString("text",answer.text);putString("engine",answer.engine)}
                    catch(e:Exception){putString("error",e.message?:"Analisi non riuscita")}
                }
                "generate_auto_v3"->{
                    val prompt=extras?.getString("prompt").orEmpty()
                    val online=extras?.getBoolean("online",false)==true && !offlineOnly && (extras?.getBoolean("needs_data",false)!=true||Clients.dataAllowed(c,caller))
                    try{
                        val answer=SharedInference.generate(c,prompt,if(online)SharedInference.AUTO else "local",online&&CloudEngine.allowed(c,caller),online&&RouterEngine.allowed(c,caller),online&&RouterEngine.freeAllowed(c,caller))
                        putString("text",answer.text);putString("engine",answer.engine)
                    }catch(e:Exception){putString("error",e.message?:"Analisi non riuscita")}
                }
                "generate_chat_v3"->{
                    val input=extras?.getString("input").orEmpty().take(2000)
                    val instruction=extras?.getString("instruction").orEmpty().take(8000).ifBlank{ChatPolicy.currentInstruction()}
                    val localInstruction=extras?.getString("local_instruction").orEmpty().take(1400).ifBlank{instruction.take(1400)}
                    val users=extras?.getStringArrayList("users").orEmpty()
                    val replies=extras?.getStringArrayList("replies").orEmpty()
                    val online=extras?.getBoolean("online",false)==true&&!offlineOnly&&(extras?.getBoolean("needs_data",false)!=true||Clients.dataAllowed(c,caller))
                    try{
                        require(input.isNotBlank()){"Messaggio mancante"}
                        val history=ChatPolicy.linkedTurns(users,replies)
                        val answer=SharedInference.generateChat(c,input,history,if(online)SharedInference.AUTO else "local",
                            online&&CloudEngine.allowed(c,caller),online&&RouterEngine.allowed(c,caller),online&&RouterEngine.freeAllowed(c,caller),instruction,localInstruction)
                        putString("text",answer.text);putString("engine",answer.engine)
                    }catch(e:Exception){putString("error",e.message?:"Chat MDO AI non riuscita")}
                }
                "generate_vision_v3"->{
                    if(extras?.getBoolean("online",false)!=true||offlineOnly||!Clients.visionAllowed(c,caller)||(extras?.getBoolean("needs_data",false)==true&&!Clients.dataAllowed(c,caller)))throw SecurityException("Foto online non autorizzate per questa app")
                    val google=CloudEngine.allowed(c,caller)
                    val router=RouterEngine.allowed(c,caller)
                    val free=RouterEngine.freeAllowed(c,caller)
                    if(!(google&&CloudEngine.enabled(c))&&!((router||free)&&RouterEngine.enabled(c)))throw SecurityException("Nessun motore online autorizzato")
                    try{
                        val answer=SharedInference.generateVision(c,extras?.getString("prompt").orEmpty(),VisionInput.read(extras),google,router,free)
                        putString("text",answer.text);putString("engine",answer.engine)
                    }catch(e:Exception){putString("error",e.message?:"Analisi immagini non riuscita")}
                }
                "generate_router"->{
                    if(offlineOnly||!RouterEngine.allowed(c,caller))throw SecurityException("Gemma 4 online non autorizzato per questa app")
                    val prompt=extras?.getString("prompt").orEmpty()
                    try{putString("text",RouterEngine.generate(c,prompt));putString("engine",SharedInference.ROUTER)}
                    catch(e:Exception){putString("error",e.message?:"Analisi Gemma 4 non riuscita")}
                }
                "generate_cloud"->{
                    if(offlineOnly||!CloudEngine.allowed(c,caller))throw SecurityException("Gemini non autorizzato per questa app")
                    val prompt=extras?.getString("prompt").orEmpty()
                    try{putString("text",CloudEngine.generate(c,prompt))}
                    catch(e:Exception){putString("error",e.message?:"Analisi Gemini non riuscita")}
                }
                "generate"->{
                    val prompt=extras?.getString("prompt").orEmpty()
                    try{putString("text",LocalEngine.generate(c,prompt))}
                    catch(e:Exception){putString("error",e.message?:"Inferenza non riuscita")}
                }
                else->throw IllegalArgumentException("Metodo non supportato")
            }
        }
    }
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor?=null
    override fun getType(uri:Uri):String?=null
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=0
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
}
