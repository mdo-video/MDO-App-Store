package it.mdovideo.ai

internal data class ChatTurn(val user:String,val assistant:String)

/** Keep real alternating turns; never feed the speaker labels back as prompt text. */
internal object ChatPolicy {
    const val instruction="Rispondi in italiano in modo chiaro e accurato. Rispondi alla domanda reale; spiega quando serve. Se non conosci un fatto, dillo senza inventare."
    // Only the two verified free Gemma variants are eligible for server-side fallback.
    val freeRouterModels=listOf("google/gemma-4-31b-it:free","google/gemma-4-26b-a4b-it:free")
    fun routerLabel(model:String):String=when{
        model.startsWith("google/gemma-4-31b-it")->"Gemma 4 31B"
        model.startsWith("google/gemma-4-26b-a4b-it")->"Gemma 4 26B"
        else->"Gemma 4"
    }
    fun completed(messages:List<Pair<String,String>>):List<ChatTurn> {
        val turns=mutableListOf<ChatTurn>()
        var user:String?=null
        for((speaker,message) in messages){
            if(speaker=="Tu")user=message.takeIf{it.isNotBlank()}
            else if(speaker=="Gemma"||speaker=="Gemini"||speaker=="Gemma 4"||speaker=="Gemma 4 31B"||speaker=="Gemma 4 26B"){
                val question=user
                if(question!=null&&message.isNotBlank())turns.add(ChatTurn(question,message))
                user=null
            }
        }
        return turns
    }
    fun bounded(turns:List<ChatTurn>,maxTurns:Int,maxChars:Int):List<ChatTurn>{
        val recent=mutableListOf<ChatTurn>()
        var chars=0
        for(turn in turns.asReversed()){
            val size=turn.user.length+turn.assistant.length
            if(recent.size>=maxTurns||chars+size>maxChars)break
            recent.add(turn);chars+=size
        }
        return recent.asReversed()
    }
    fun preferredMode(saved:String?,localReady:Boolean,cloudEnabled:Boolean,routerEnabled:Boolean=false):String=when{
        !cloudEnabled&&!routerEnabled->"local"
        saved=="local"&&localReady->"local"
        saved=="cloud"&&cloudEnabled->"cloud"
        saved=="router"&&routerEnabled->"router"
        else->"auto"
    }
    fun engineOrder(mode:String,localReady:Boolean,cloudEnabled:Boolean,routerEnabled:Boolean):List<String>{
        val available=buildList{
            if(routerEnabled)add("router")
            if(cloudEnabled)add("cloud")
            if(localReady)add("local")
        }
        return if(mode=="auto")available else available.filter{it==mode}
    }
    fun cleanLocalAnswer(raw:String):String=raw.trim()
        .replace(Regex("^(?:Gemma|Assistente)\\s*:\\s*",RegexOption.IGNORE_CASE),"")
        .trim()
}
