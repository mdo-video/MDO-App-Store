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
    data class Answer(val text:String,val engine:String)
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
    fun freeEnabled(c:Context)=enabled(c)&&prefs(c).getBoolean("free_chat_allowed",false)
    fun setFreeEnabled(c:Context,value:Boolean){require(!value||enabled(c));check(prefs(c).edit().putBoolean("free_chat_allowed",value).commit())}
    fun freeAllowed(c:Context,pkg:String):Boolean {
        val signer=Clients.fingerprint(c,pkg)?:return false
        return Clients.allowed(c,pkg)&&prefs(c).getString("freeclient:"+pkg,null)==signer
    }
    fun setFreeAllowed(c:Context,pkg:String,value:Boolean){
        require(pkg in Clients.packages)
        val edit=prefs(c).edit()
        if(value){require(enabled(c)&&Clients.allowed(c,pkg));edit.putString("freeclient:"+pkg,Clients.fingerprint(c,pkg))}
        else edit.remove("freeclient:"+pkg)
        check(edit.commit())
    }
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
        val wait=(prefs(c).getLong("retry_until",0L)-System.currentTimeMillis()+999L)/1000L
        check(wait<=0){"OpenRouter: servizio temporaneamente limitato. Riprova tra "+wait+" secondi."}
        val left=remaining(c)
        check(left>0){"Limite locale di 50 richieste giornaliere raggiunto."}
        check(prefs(c).edit().putString("day",LocalDate.now().toString()).putInt("used",DAILY_LIMIT-left+1).commit())
    }
    /** Authenticated metadata, without generating a response or using a chat request. */
    private fun verifyKey(apiKey:String):Int? {
        val connection=URL("https://openrouter.ai/api/v1/key").openConnection() as HttpURLConnection
        try{
            connection.instanceFollowRedirects=false
            connection.requestMethod="GET"
            connection.connectTimeout=10000
            connection.readTimeout=10000
            connection.setRequestProperty("Authorization","Bearer "+apiKey)
            connection.setRequestProperty("Accept","application/json")
            when(val code=connection.responseCode){
                200->Unit
                401,403->error("OpenRouter: chiave non valida o non autorizzata.")
                429->error("OpenRouter: verifica della chiave temporaneamente limitata. Riprova più tardi.")
                else->error("OpenRouter: verifica chiave non riuscita (HTTP $code).")
            }
            val data=JSONObject(readBody(connection)).optJSONObject("data")?:error("OpenRouter: risposta di verifica non valida.")
            return data.optJSONObject("free_model_daily_requests")?.optInt("remaining",-1)?.takeIf{it>=0}
        }catch(e:java.io.IOException){throw IllegalStateException("OpenRouter: verifica chiave non riuscita. Controlla la connessione.")}
        catch(e:org.json.JSONException){throw IllegalStateException("OpenRouter: risposta di verifica non valida.")}
        finally{connection.disconnect()}
    }
    private fun readBody(connection:HttpURLConnection):String=connection.inputStream.bufferedReader(Charsets.UTF_8).use{reader->
        val out=StringBuilder();val buf=CharArray(4096)
        while(true){val n=reader.read(buf);if(n<0)break;check(out.length+n<=512_000){"OpenRouter: risposta troppo grande."};out.append(buf,0,n)}
        out.toString()
    }
    private fun rateError(c:Context,apiKey:String,retryAfter:String?):Nothing {
        // Respect provider Retry-After where a numeric header is available.
        val seconds=retryAfter?.trim()?.toLongOrNull()?.coerceIn(1L,86400L)
        if(seconds!=null)prefs(c).edit().putLong("retry_until",System.currentTimeMillis()+seconds*1000L).apply()
        if(seconds!=null&&seconds>=60L)error("OpenRouter: limite temporaneo. Riprova tra "+((seconds+59L)/60L)+" minuti.")
        val left=runCatching{verifyKey(apiKey)}.getOrNull()
        if(left==0)error("OpenRouter: quota giornaliera gratuita dell'account esaurita. Riprova dopo il ripristino della quota.")
        if(seconds!=null)error("OpenRouter: limite temporaneo. Riprova tra "+seconds+" secondi.")
        if(left!=null&&left>0)error("OpenRouter: limite di frequenza o disponibilità dei modelli gratuiti. Hai ancora "+left+" richieste gratuite nell'account; riprova più tardi.")
        error("OpenRouter: limite temporaneo o quota gratuita esaurita. Riprova più tardi.")
    }
    fun configure(c:Context,raw:String):Int?=synchronized(operation){
        val value=raw.trim()
        require(value.startsWith("sk-or-")&&value.length in 20..512&&value.all{it.isLetterOrDigit()||it=='-'||it=='_'}){"Chiave OpenRouter non valida."}
        val encrypted=encrypt(value)
        val quota=verifyKey(value)
        val edit=prefs(c).edit().putString("secret",encrypted).putBoolean("enabled",true).remove("retry_until").remove("free_chat_allowed")
        Clients.packages.keys.forEach{edit.remove("client:"+it).remove("freeclient:"+it)}
        check(edit.commit()){"Impossibile salvare la configurazione."}
        quota
    }
    fun activate(c:Context):Int?=synchronized(operation){
        val value=secret(c)?:error("Chiave non leggibile. Riconfigura OpenRouter.")
        val quota=verifyKey(value)
        check(prefs(c).edit().putBoolean("enabled",true).commit())
        quota
    }
    fun disable(c:Context){check(prefs(c).edit().putBoolean("enabled",false).commit())}
    fun remove(c:Context){
        val edit=prefs(c).edit().remove("secret").putBoolean("enabled",false).remove("free_chat_allowed")
        Clients.packages.keys.forEach{edit.remove("client:"+it).remove("freeclient:"+it)}
        check(edit.commit())
    }
    private fun query(c:Context,apiKey:String,input:String,history:List<ChatTurn>,chat:Boolean,limit:Int,freeRouter:Boolean=false,images:List<ByteArray> = emptyList(),instruction:String=ChatPolicy.currentInstruction()):Answer {
        require(input.isNotBlank()&&input.length<=12000){"Richiesta non valida"}
        reserve(c)
        val messages=JSONArray()
        fun add(role:String,content:String){messages.put(JSONObject().put("role",role).put("content",content))}
        if(chat)add("system",instruction)
        ChatPolicy.bounded(history,6,8000).forEach{add("user",it.user);add("assistant",it.assistant)}
        if(images.isEmpty())add("user",input) else{
            val parts=JSONArray().put(JSONObject().put("type","text").put("text",input))
            images.forEach{bytes->parts.put(JSONObject().put("type","image_url").put("image_url",JSONObject().put("url","data:image/jpeg;base64,"+Base64.encodeToString(bytes,Base64.NO_WRAP))))}
            messages.put(JSONObject().put("role","user").put("content",parts))
        }
        val body=JSONObject().put("messages",messages).put("max_tokens",limit)
            .put("temperature",0.3).put("stream",false)
            .put("provider",JSONObject().put("max_price",JSONObject().put("prompt",0).put("completion",0)))
        if(freeRouter)body.put("model",ChatPolicy.FREE_ROUTER)
        else body.put("models",JSONArray(ChatPolicy.freeRouterModels))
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
                429->{val retry=connection.getHeaderField("Retry-After");connection.disconnect();rateError(c,apiKey,retry)}
                else->error("OpenRouter: modello gratuito non disponibile (HTTP $code). Riprova più tardi.")
            }
            val result=JSONObject(readBody(connection))
            if(result.optJSONObject("error")?.optInt("code",0)==429){
                val retry=connection.getHeaderField("Retry-After");connection.disconnect();rateError(c,apiKey,retry)
            }
            val message=result.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            val answer=message?.optString("content","")?.trim()?.takeIf{it.isNotBlank()&&it!="null"}
                ?:error("OpenRouter: risposta vuota. Riprova.")
            return Answer(answer,if(freeRouter)ChatPolicy.freeRouterLabel(result.optString("model","")) else ChatPolicy.routerLabel(result.optString("model","")))
        }catch(e:java.io.IOException){throw IllegalStateException("OpenRouter: connessione non riuscita o tempo scaduto. Riprova.")}
        catch(e:org.json.JSONException){throw IllegalStateException("OpenRouter: risposta non valida. Riprova.")}
        finally{connection.disconnect()}
    }
    fun generateChat(c:Context,input:String,history:List<ChatTurn>,instruction:String=ChatPolicy.currentInstruction()):Answer=synchronized(operation){
        check(enabled(c)){"Gemma 4 online non attivo."}
        query(c,secret(c)?:error("Riconfigura la chiave OpenRouter."),input,history,true,2048,instruction=instruction)
    }
    fun generateFreeChat(c:Context,input:String,history:List<ChatTurn>,instruction:String=ChatPolicy.currentInstruction()):Answer=synchronized(operation){
        check(freeEnabled(c)){"Online gratis non autorizzato."}
        query(c,secret(c)?:error("Riconfigura la chiave OpenRouter."),input,history,true,2048,freeRouter=true,instruction=instruction)
    }
    fun generateResult(c:Context,prompt:String,freeRouter:Boolean=false,images:List<ByteArray> = emptyList()):Answer=synchronized(operation){
        check(enabled(c)){"OpenRouter non attivo."}
        query(c,secret(c)?:error("Riconfigura la chiave OpenRouter."),prompt,emptyList(),false,2048,freeRouter,images)
    }
    fun generate(c:Context,prompt:String):String=generateResult(c,prompt).text
}
