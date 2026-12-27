package it.mdovideo.ai

internal data class ChatTurn(val user:String,val assistant:String)

/** Keep real alternating turns; never feed the speaker labels back as prompt text. */
internal object ChatPolicy {
    const val instruction="Rispondi in italiano in modo chiaro e accurato. Rispondi alla domanda reale; spiega quando serve. Se non conosci un fatto, dillo senza inventare."
    fun completed(messages:List<Pair<String,String>>):List<ChatTurn> {
        val turns=mutableListOf<ChatTurn>()
        var user:String?=null
        for((speaker,message) in messages){
            if(speaker=="Tu")user=message.takeIf{it.isNotBlank()}
            else if(speaker=="Gemma"||speaker=="Gemini"){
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
    fun preferredMode(saved:String?,localReady:Boolean,cloudEnabled:Boolean):String=when{
        !cloudEnabled->"local"
        saved=="local"&&localReady->"local"
        saved=="cloud"->"cloud"
        else->"auto"
    }
    fun cleanLocalAnswer(raw:String):String=raw.trim()
        .replace(Regex("^(?:Gemma|Assistente)\\s*:\\s*",RegexOption.IGNORE_CASE),"")
        .trim()
}
