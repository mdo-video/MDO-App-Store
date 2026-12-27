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
    fun set(c:Context,pkg:String,allow:Boolean){
        require(pkg in packages)
        val e=prefs(c).edit()
        if(allow)e.putString(pkg,fingerprint(c,pkg)?:error("App non installata")) else e.remove(pkg)
        e.apply()
    }
}
class InferenceProvider:ContentProvider(){
    override fun onCreate()=true
    override fun call(method:String,arg:String?,extras:Bundle?):Bundle{
        val c=context?:error("MDO AI non disponibile")
        val caller=callingPackage?:throw SecurityException("Chiamante sconosciuto")
        if(!Clients.allowed(c,caller))throw SecurityException("App non autorizzata in MDO AI")
        return Bundle().apply {
            when(method){
                "status"->{
                    putInt("protocol",2)
                    putBoolean("ready",LocalEngine.ready(c))
                    putBoolean("cloud_configured",CloudEngine.configured(c))
                    putBoolean("cloud_enabled",CloudEngine.enabled(c))
                    putBoolean("cloud_authorized",CloudEngine.allowed(c,caller))
                    putInt("cloud_remaining",CloudEngine.remaining(c))
                    putBoolean("router_configured",RouterEngine.configured(c))
                    putBoolean("router_enabled",RouterEngine.enabled(c))
                    putBoolean("router_authorized",RouterEngine.allowed(c,caller))
                    putInt("router_remaining",RouterEngine.remaining(c))
                    putBoolean("auto_ready",LocalEngine.ready(c)||(CloudEngine.enabled(c)&&CloudEngine.allowed(c,caller))||(RouterEngine.enabled(c)&&RouterEngine.allowed(c,caller)))
                }
                "generate_auto"->{
                    val prompt=extras?.getString("prompt").orEmpty()
                    try{val answer=SharedInference.generate(c,prompt,SharedInference.AUTO,CloudEngine.allowed(c,caller),RouterEngine.allowed(c,caller));putString("text",answer.text);putString("engine",answer.engine)}
                    catch(e:Exception){putString("error",e.message?:"Analisi non riuscita")}
                }
                "generate_router"->{
                    if(!RouterEngine.allowed(c,caller))throw SecurityException("Gemma 4 online non autorizzato per questa app")
                    val prompt=extras?.getString("prompt").orEmpty()
                    try{putString("text",RouterEngine.generate(c,prompt));putString("engine",SharedInference.ROUTER)}
                    catch(e:Exception){putString("error",e.message?:"Analisi Gemma 4 non riuscita")}
                }
                "generate_cloud"->{
                    if(!CloudEngine.allowed(c,caller))throw SecurityException("Gemini non autorizzato per questa app")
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
