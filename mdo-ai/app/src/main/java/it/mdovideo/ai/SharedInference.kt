package it.mdovideo.ai
import android.content.Context

/** The same engine policy is used by chat and opted-in clients. */
internal object SharedInference {
    data class Result(val text:String,val engine:String,val fallback:Boolean=false)
    const val LOCAL="Gemma"
    const val CLOUD="Gemini"
    const val ROUTER="Gemma 4"
    const val AUTO="auto"
    private fun dispatch(c:Context,mode:String,cloudAllowed:Boolean,routerAllowed:Boolean,freeAllowed:Boolean=false,allowLocal:Boolean=true,call:(String)->Result):Result{
        val order=ChatPolicy.engineOrder(mode,allowLocal&&LocalEngine.ready(c),cloudAllowed&&CloudEngine.enabled(c),(routerAllowed||freeAllowed)&&RouterEngine.enabled(c),freeAllowed&&RouterEngine.enabled(c)).filterNot{it=="router"&&!routerAllowed}
        check(order.isNotEmpty()){"Nessun modello disponibile o autorizzato. Apri Modello in MDO AI."}
        var failure:Exception?=null
        order.forEachIndexed{index,engine->
            try{return call(engine).copy(fallback=index>0)}
            catch(e:Exception){failure=e}
        }
        throw (failure?:IllegalStateException("Nessuna risposta disponibile."))
    }
    fun generateChat(c:Context,input:String,history:List<ChatTurn>,mode:String,cloudAllowed:Boolean,routerAllowed:Boolean=false,freeChatAllowed:Boolean=false,instruction:String=ChatPolicy.currentInstruction(),localInstruction:String=instruction):Result{
        require(input.isNotBlank()&&input.length<=2000){"Messaggio non valido"}
        return dispatch(c,mode,cloudAllowed,routerAllowed,freeChatAllowed&&RouterEngine.freeEnabled(c)){engine->when(engine){
            "free"->RouterEngine.generateFreeChat(c,input,history,instruction).let{Result(it.text,it.engine)}
            "router"->RouterEngine.generateChat(c,input,history,instruction).let{Result(it.text,it.engine)}
            "cloud"->Result(CloudEngine.generateChat(c,input,history,instruction),CLOUD)
            else->Result(LocalEngine.generateChat(c,input,history,localInstruction),LOCAL)
        }}
    }
    fun generate(c:Context,prompt:String,mode:String,cloudAllowed:Boolean,routerAllowed:Boolean=false,freeAllowed:Boolean=false):Result{
        require(prompt.isNotBlank()&&prompt.length<=12000){"Richiesta non valida"}
        return dispatch(c,mode,cloudAllowed,routerAllowed,freeAllowed){engine->when(engine){
            "free"->RouterEngine.generateResult(c,prompt,true).let{Result(it.text,it.engine)}
            "router"->RouterEngine.generateResult(c,prompt).let{Result(it.text,it.engine)}
            "cloud"->Result(CloudEngine.generate(c,prompt),CLOUD)
            else->Result(LocalEngine.generate(c,prompt),LOCAL)
        }}
    }
    fun generateVision(c:Context,prompt:String,images:List<ByteArray>,cloudAllowed:Boolean,routerAllowed:Boolean,freeAllowed:Boolean):Result{
        require(prompt.isNotBlank()&&prompt.length<=12000&&images.isNotEmpty()){"Richiesta foto non valida"}
        return dispatch(c,AUTO,cloudAllowed,routerAllowed,freeAllowed,allowLocal=false){engine->when(engine){
            "free"->RouterEngine.generateResult(c,prompt,true,images).let{Result(it.text,it.engine)}
            "router"->RouterEngine.generateResult(c,prompt,false,images).let{Result(it.text,it.engine)}
            else->Result(CloudEngine.generateVision(c,prompt,images),CLOUD)
        }}
    }
}
