package it.mdovideo.ai

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** User-owned configuration is local, encrypted at rest; the shipped MDO project is the default. */
internal object GeminiConfiguration {
    enum class Source { MDO, FIREBASE, KEY, NONE }
    private const val PREFS="gemini_setup_v1"
    private const val ALIAS="mdo_gemini_config_v1"
    private fun prefs(c:Context)=c.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    private fun encode(value:String):String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        return Base64.encodeToString(cipher.iv,Base64.NO_WRAP)+":"+Base64.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
    }
    private fun decode(value:String):String {
        val parts=value.split(":",limit=2);require(parts.size==2)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)))
        return cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }
    fun bundled(c:Context):JSONObject?=runCatching {
        c.assets.open("firebase-cloud.json").bufferedReader().use{JSONObject(it.readText())}
    }.getOrNull()
    fun source(c:Context):Source=when(prefs(c).getString("mode","mdo")){
        "key" -> if(prefs(c).contains("secret"))Source.KEY else Source.NONE
        "firebase" -> if(prefs(c).contains("secret"))Source.FIREBASE else Source.NONE
        else -> if(bundled(c)!=null)Source.MDO else Source.NONE
    }
    fun firebase(c:Context):JSONObject?=when(source(c)){
        Source.MDO->bundled(c)
        Source.FIREBASE->runCatching{JSONObject(decode(prefs(c).getString("secret",null)?:error("Configurazione mancante")))}.getOrNull()
        else->null
    }
    fun personalKey(c:Context):String?=if(source(c)==Source.KEY)runCatching{decode(prefs(c).getString("secret",null)?:error("Configurazione mancante"))}.getOrNull()else null
    fun webClientId(c:Context):String?=firebase(c)?.optString("googleWebClientId")?.takeIf{it.endsWith(".apps.googleusercontent.com")}
    fun label(c:Context)=when(source(c)){
        Source.MDO->"Servizio condiviso MDO"
        Source.FIREBASE->"Progetto Firebase personale"
        Source.KEY->"Chiave Gemini personale"
        Source.NONE->"Nessuna configurazione"
    }
    fun normaliseFirebase(raw:String):JSONObject {
        require(raw.toByteArray(Charsets.UTF_8).size<=131072){"File troppo grande"}
        val root=runCatching{JSONObject(raw)}.getOrElse{error("Il file non è un JSON valido")}
        require(!root.has("private_key")&&!root.has("client_secret")){"Non usare credenziali di service account"}
        val project=root.optJSONObject("project_info")?:error("Serve il file google-services.json di Firebase")
        val clients=root.optJSONArray("client")?:error("Il file non contiene app Android")
        val client=(0 until clients.length()).mapNotNull{clients.optJSONObject(it)}.firstOrNull{
            it.optJSONObject("client_info")?.optJSONObject("android_client_info")?.optString("package_name")=="it.mdovideo.ai"
        }?:error("Il file deve contenere l'app Android it.mdovideo.ai")
        val result=JSONObject().put("appId",client.getJSONObject("client_info").getString("mobilesdk_app_id"))
            .put("projectId",project.getString("project_id")).put("projectNumber",project.getString("project_number"))
            .put("firebaseClientKey",client.getJSONArray("api_key").getJSONObject(0).getString("current_key"))
        require(result.getString("appId").startsWith("1:"+result.getString("projectNumber")+":android:"))
        require(listOf("appId","projectId","projectNumber","firebaseClientKey").all{result.getString(it).isNotBlank()})
        client.optJSONArray("oauth_client")?.let{arr->
            for(i in 0 until arr.length()){
                val item=arr.optJSONObject(i)?:continue
                if(item.optInt("client_type")==3&&item.optString("client_id").endsWith(".apps.googleusercontent.com")){
                    result.put("googleWebClientId",item.getString("client_id"));break
                }
            }
        }
        return result
    }
    fun readFile(c:Context,uri:Uri):String {
        val bytes=ByteArrayOutputStream()
        c.contentResolver.openInputStream(uri)?.use { input->
            val buf=ByteArray(4096)
            while(true){val n=input.read(buf);if(n<0)break;require(bytes.size()+n<=131072){"File troppo grande"};bytes.write(buf,0,n)}
        }?:error("Impossibile leggere il file")
        return bytes.toString("UTF-8")
    }
    @Synchronized fun saveFirebase(c:Context,raw:String){val normalized=normaliseFirebase(raw);check(prefs(c).edit().putString("mode","firebase").putString("secret",encode(normalized.toString())).commit())}
    @Synchronized fun saveKey(c:Context,raw:String){
        val value=raw.trim();require(value.length in 20..512&&value.all{it.isLetterOrDigit()||it=='_'||it=='-'||it=='.'}){"Chiave Gemini non valida"}
        check(prefs(c).edit().putString("mode","key").putString("secret",encode(value)).commit())
    }
    @Synchronized fun useMdo(c:Context){check(prefs(c).edit().remove("secret").putString("mode","mdo").commit())}
}
