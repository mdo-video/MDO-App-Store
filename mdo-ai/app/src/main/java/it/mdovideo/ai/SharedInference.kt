package it.mdovideo.ai
import android.content.Context

/** The same engine policy is used by chat and opted-in clients. */
internal object SharedInference {
    data class Result(val text:String,val engine:String,val fallback:Boolean=false)
    const val LOCAL="Gemma"
    const val CLOUD="Gemini"
    const val ROUTER="Gemma 4"
    const val AUTO="auto"
    private fun dispatch(c:Context,mode:String,cloudAllowed:Boolean,routerAllowed:Boolean,call:(String)->String):Result{
        val order=ChatPolicy.engineOrder(mode,LocalEngine.ready(c),cloudAllowed&&CloudEngine.enabled(c),routerAllowed&&RouterEngine.enabled(c))
        check(order.isNotEmpty()){"Nessun modello disponibile o autorizzato. Apri Modello in MDO AI."}
        var failure:Exception?=null
        order.forEachIndexed{index,engine->
            try{return Result(call(engine),when(engine){"router"->ROUTER;"cloud"->CLOUD;else->LOCAL},index>0)}
            catch(e:Exception){failure=e}
        }
        throw (failure?:IllegalStateException("Nessuna risposta disponibile."))
    }
    fun generateChat(c:Context,input:String,history:List<ChatTurn>,mode:String,cloudAllowed:Boolean,routerAllowed:Boolean=false):Result{
        require(input.isNotBlank()&&input.length<=2000){"Messaggio non valido"}
        return dispatch(c,mode,cloudAllowed,routerAllowed){engine->when(engine){
            "router"->RouterEngine.generateChat(c,input,history)
            "cloud"->CloudEngine.generateChat(c,input,history)
            else->LocalEngine.generateChat(c,input,history)
        }}
    }
    fun generate(c:Context,prompt:String,mode:String,cloudAllowed:Boolean,routerAllowed:Boolean=false):Result{
        require(prompt.isNotBlank()&&prompt.length<=12000){"Richiesta non valida"}
        return dispatch(c,mode,cloudAllowed,routerAllowed){engine->when(engine){
            "router"->RouterEngine.generate(c,prompt)
            "cloud"->CloudEngine.generate(c,prompt)
            else->LocalEngine.generate(c,prompt)
        }}
    }
}
