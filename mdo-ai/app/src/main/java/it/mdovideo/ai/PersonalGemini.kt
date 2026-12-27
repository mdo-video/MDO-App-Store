package it.mdovideo.ai

import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Optional BYOK mode, only for the owner of the entered key. No embedded or shared bearer key. */
internal object PersonalGemini {
    private const val MODEL="gemini-3.5-flash-lite"
    fun generate(key:String,prompt:String,limit:Int,history:List<ChatTurn> = emptyList(),instruction:String?=null,images:List<ByteArray> = emptyList()):String {
        val endpoint=URL("https://generativelanguage.googleapis.com/v1beta/models/"+MODEL+":generateContent")
        val connection=endpoint.openConnection() as HttpsURLConnection
        try {
            connection.requestMethod="POST"
            connection.instanceFollowRedirects=false
            connection.connectTimeout=15000
            connection.readTimeout=35000
            connection.doOutput=true
            connection.setRequestProperty("x-goog-api-key",key)
            connection.setRequestProperty("Content-Type","application/json")
            fun turn(role:String,text:String)=JSONObject().put("role",role).put("parts",JSONArray().put(JSONObject().put("text",text)))
            val contents=JSONArray()
            history.forEach{item->contents.put(turn("user",item.user)).put(turn("model",item.assistant))}
            val requestParts=JSONArray().put(JSONObject().put("text",prompt))
            images.forEach{requestParts.put(JSONObject().put("inlineData",JSONObject().put("mimeType","image/jpeg").put("data",android.util.Base64.encodeToString(it,android.util.Base64.NO_WRAP))))}
            contents.put(JSONObject().put("role","user").put("parts",requestParts))
            val payload=JSONObject().put("contents",contents)
                .put("generationConfig",JSONObject().put("maxOutputTokens",limit).put("temperature",0.2))
            if(instruction!=null)payload.put("systemInstruction",JSONObject().put("parts",JSONArray().put(JSONObject().put("text",instruction))))
            connection.outputStream.use{it.write(payload.toString().toByteArray(Charsets.UTF_8))}
            val code=connection.responseCode
            if(code !in 200..299)error(when(code){
                400,401,403->"Chiave o modello non autorizzato. Verifica progetto gratuito e permessi."
                429->"Quota Gemini esaurita. Non attivare la fatturazione se vuoi restare nel piano gratuito."
                404->"Modello Gemini non disponibile per questo progetto."
                else->"Gemini non raggiungibile (HTTP "+code+")."
            })
            val response=connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader->
                val out=StringBuilder();val buf=CharArray(4096)
                while(true){val n=reader.read(buf);if(n<0)break;require(out.length+n<=262144){"Risposta troppo grande"};out.append(buf,0,n)}
                JSONObject(out.toString())
            }
            val parts=response.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?:error("Risposta Gemini non disponibile")
            return (0 until parts.length()).mapNotNull{parts.optJSONObject(it)?.takeUnless{p->p.optBoolean("thought")}?.optString("text")}.joinToString("\n").trim().takeIf{it.isNotBlank()}?:error("Risposta Gemini vuota")
        } finally { connection.disconnect() }
    }
}
