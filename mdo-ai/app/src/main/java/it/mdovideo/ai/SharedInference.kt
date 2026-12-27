package it.mdovideo.ai
import android.content.Context

/** The same engine policy is used by chat and opted-in clients. */
internal object SharedInference {
    data class Result(val text:String,val engine:String,val fallback:Boolean=false)
    const val LOCAL="Gemma"
    const val CLOUD="Gemini"
    const val AUTO="auto"
    fun generateChat(c:Context,input:String,history:List<ChatTurn>,mode:String,cloudAllowed:Boolean):Result{
        require(input.isNotBlank()&&input.length<=2000){"Messaggio non valido"}
        if(mode=="cloud"){
            check(cloudAllowed&&CloudEngine.enabled(c)){"Gemini non autorizzato"}
            return Result(CloudEngine.generateChat(c,input,history),CLOUD)
        }
        if(mode==AUTO&&cloudAllowed&&CloudEngine.enabled(c)){
            if(CloudEngine.remaining(c)>0){
                try{return Result(CloudEngine.generateChat(c,input,history),CLOUD)}
                catch(e:Exception){if(!LocalEngine.ready(c))throw e}
            }
            check(LocalEngine.ready(c)){"Quota Gemini esaurita. Configura Gemma per continuare offline."}
            return Result(LocalEngine.generateChat(c,input,history),LOCAL,fallback=true)
        }
        check(LocalEngine.ready(c)){"Scarica Gemma da MDO AI o attiva Gemini quando disponibile"}
        return Result(LocalEngine.generateChat(c,input,history),LOCAL)
    }
    fun generate(c:Context,prompt:String,mode:String,cloudAllowed:Boolean):Result {
        require(prompt.isNotBlank()&&prompt.length<=12000){"Richiesta non valida"}
        if(mode=="cloud"){
            check(cloudAllowed&&CloudEngine.enabled(c)){"Gemini non autorizzato"}
            return Result(CloudEngine.generate(c,prompt),CLOUD)
        }
        if(mode==AUTO&&cloudAllowed&&CloudEngine.enabled(c)&&CloudEngine.remaining(c)>0){
            try{return Result(CloudEngine.generate(c,prompt),CLOUD)}
            catch(e:Exception){if(!LocalEngine.ready(c))throw e}
        }
        check(LocalEngine.ready(c)){"Scarica Gemma da MDO AI o attiva Gemini quando disponibile"}
        return Result(LocalEngine.generate(c,prompt),LOCAL)
    }
}
