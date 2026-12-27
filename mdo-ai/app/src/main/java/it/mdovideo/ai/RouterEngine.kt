package it.mdovideo.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A user-owned key and a strictly free model; no model weights are installed. */
internal object RouterEngine {
    const val MODEL="google/gemma-4-31b-it:free"
    const val DAILY_LIMIT=50
    private const val ALIAS="mdo_openrouter_v1"
    private val operation=Any()
    private fun prefs(c:Context)=c.getSharedPreferences("openrouter_v1",Context.MODE_PRIVATE)
    private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(ALIAS,null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    private fun encrypt(value:String):String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        return Base64.encodeToString(cipher.iv,Base64.NO_WRAP)+":"+Base64.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
    }
    private fun secret(c:Context):String?=runCatching{
        val parts=(prefs(c).getString("secret",null)?:error("Chiave mancante")).split(":",limit=2)
        require(parts.size==2)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)))
        cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }.getOrNull()
    fun configured(c:Context)=prefs(c).contains("secret")
    fun enabled(c:Context)=configured(c)&&prefs(c).getBoolean("enabled",false)
    fun allowed(c:Context,pkg:String):Boolean {
        val signer=Clients.fingerprint(c,pkg)?:return false
        return Clients.allowed(c,pkg)&&prefs(c).getString("client:"+pkg,null)==signer
    }
    fun setAllowed(c:Context,pkg:String,value:Boolean){
        require(pkg in Clients.packages)
        val edit=prefs(c).edit()
        if(value){require(enabled(c)&&Clients.allowed(c,pkg));edit.putString("client:"+pkg,Clients.fingerprint(c,pkg))}
        else edit.remove("client:"+pkg)
        check(edit.commit())
    }
    fun remaining(c:Context):Int {
        val p=prefs(c)
        return (DAILY_LIMIT-(if(p.getString("day","")==LocalDate.now().toString())p.getInt("used",0)else 0)).coerceAtLeast(0)
    }
    private fun reserve(c:Context){
        val left=remaining(c)
        check(left>0){"Limite locale di 50 richieste giornaliere raggiunto."}
        check(prefs(c).edit().putString("day",LocalDate.now().toString()).putInt("used",DAILY_LIMIT-left+1).commit())
    }
    fun configure(c:Context,raw:String)=synchronized(operation){
        val value=raw.trim()
        require(value.startsWith("sk-or-")&&value.length in 20..512&&value.all{it.isLetterOrDigit()||it=='-'||it=='_'}){"Chiave OpenRouter non valida."}
        val encrypted=encrypt(value)
        query(c,value,"Rispondi brevemente con OK.",emptyList(),true,1024)
        val edit=prefs(c).edit().putString("secret",encrypted).putBoolean("enabled",true)
        Clients.packages.keys.forEach{edit.remove("client:"+it)}
        check(edit.commit()){"Impossibile salvare la configurazione."}
    }
    fun activate(c:Context)=synchronized(operation){
        val value=secret(c)?:error("Chiave non leggibile. Riconfigura OpenRouter.")
        query(c,value,"Rispondi brevemente con OK.",emptyList(),true,1024)
        check(prefs(c).edit().putBoolean("enabled",true).commit())
    }
    fun disable(c:Context){check(prefs(c).edit().putBoolean("enabled",false).commit())}
    fun remove(c:Context){
        val edit=prefs(c).edit().remove("secret").putBoolean("enabled",false)
        Clients.packages.keys.forEach{edit.remove("client:"+it)}
        check(edit.commit())
    }
    private fun query(c:Context,apiKey:String,input:String,history:List<ChatTurn>,chat:Boolean,limit:Int):String {
        require(input.isNotBlank()&&input.length<=12000){"Richiesta non valida"}
        reserve(c)
        val messages=JSONArray()
        fun add(role:String,content:String){messages.put(JSONObject().put("role",role).put("content",content))}
        if(chat)add("system",ChatPolicy.instruction)
        ChatPolicy.bounded(history,6,8000).forEach{add("user",it.user);add("assistant",it.assistant)}
        add("user",input)
        val body=JSONObject().put("model",MODEL).put("messages",messages).put("max_tokens",limit)
            .put("temperature",0.3).put("stream",false)
            .put("provider",JSONObject().put("max_price",JSONObject().put("prompt",0).put("completion",0)))
        val connection=URL("https://openrouter.ai/api/v1/chat/completions").openConnection() as HttpURLConnection
        try{
            connection.instanceFollowRedirects=false
            connection.requestMethod="POST"
            connection.connectTimeout=12000
            connection.readTimeout=50000
            connection.doOutput=true
            connection.setRequestProperty("Authorization","Bearer "+apiKey)
            connection.setRequestProperty("Content-Type","application/json; charset=utf-8")
            connection.setRequestProperty("Accept","application/json")
            connection.setRequestProperty("X-OpenRouter-Title","MDO AI")
            connection.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
            when(val code=connection.responseCode){
                200->Unit
                401,403->error("OpenRouter: chiave non valida o non autorizzata.")
                402->error("OpenRouter: richiesta gratuita non disponibile per questo account. Nessun modello a pagamento viene usato.")
                429->error("OpenRouter: quota o limite di frequenza raggiunto. Riprova più tardi.")
                else->error("OpenRouter: modello gratuito non disponibile (HTTP $code). Riprova più tardi.")
            }
            val raw=connection.inputStream.bufferedReader(Charsets.UTF_8).use{reader->
                val out=StringBuilder();val buf=CharArray(4096)
                while(true){val n=reader.read(buf);if(n<0)break;check(out.length+n<=512_000){"Risposta troppo grande."};out.append(buf,0,n)}
                out.toString()
            }
            val message=JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            return message?.optString("content","")?.trim()?.takeIf{it.isNotBlank()&&it!="null"}
                ?:error("OpenRouter: risposta vuota. Riprova.")
        }catch(e:java.io.IOException){throw IllegalStateException("OpenRouter: connessione non riuscita o tempo scaduto. Riprova.")}
        catch(e:org.json.JSONException){throw IllegalStateException("OpenRouter: risposta non valida. Riprova.")}
        finally{connection.disconnect()}
    }
    fun generateChat(c:Context,input:String,history:List<ChatTurn>):String=synchronized(operation){
        check(enabled(c)){"Gemma 4 online non attivo."}
        query(c,secret(c)?:error("Riconfigura la chiave OpenRouter."),input,history,true,2048)
    }
    fun generate(c:Context,prompt:String):String=synchronized(operation){
        check(enabled(c)){"Gemma 4 online non attivo."}
        query(c,secret(c)?:error("Riconfigura la chiave OpenRouter."),prompt,emptyList(),false,2048)
    }
}
