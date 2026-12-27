package it.mdovideo.ai

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ChatTurn(val user:String,val assistant:String)

/** Keep real alternating turns; never feed the speaker labels back as prompt text. */
internal object ChatPolicy {
    const val instruction="Sei MDO AI, un assistente digitale. Rispondi in italiano in modo chiaro e accurato. Rispondi alla domanda reale; spiega quando serve. Se non conosci un fatto, dillo senza inventare."
    fun currentInstruction(now:ZonedDateTime=ZonedDateTime.now()):String {
        val date=now.format(DateTimeFormatter.ofPattern("EEEE d MMMM uuuu, HH:mm",Locale.ITALIAN))
        return instruction+" Data e ora locali fornite dal dispositivo: "+date+" ("+now.zone.id+"). Usale per domande sulla data e l'ora."
    }
    const val FREE_ROUTER="openrouter/free"
    // Only the two verified free Gemma variants are eligible for server-side fallback.
    val freeRouterModels=listOf("google/gemma-4-31b-it:free","google/gemma-4-26b-a4b-it:free")
    fun routerLabel(model:String):String=when{
        model.startsWith("google/gemma-4-31b-it")->"Gemma 4 31B"
        model.startsWith("google/gemma-4-26b-a4b-it")->"Gemma 4 26B"
        else->"Gemma 4"
    }
    fun freeRouterLabel(model:String):String {
        val gemma=routerLabel(model)
        if(gemma!="Gemma 4")return gemma
        val id=model.trim().takeIf{it.length in 3..120&&it.all{ch->ch.isLetterOrDigit()||ch in "/-_.:"}}
        return if(id!=null&&id!=FREE_ROUTER)"OpenRouter · "+id.removeSuffix(":free") else "OpenRouter · modello gratuito"
    }
    fun completed(messages:List<Pair<String,String>>):List<ChatTurn> {
        val turns=mutableListOf<ChatTurn>()
        var user:String?=null
        for((speaker,message) in messages){
            if(speaker=="Tu")user=message.takeIf{it.isNotBlank()}
            else if(speaker=="Gemma"||speaker=="Gemini"||speaker=="Gemma 4"||speaker=="Gemma 4 31B"||speaker=="Gemma 4 26B"||speaker.startsWith("OpenRouter · ")){
                val question=user
                if(question!=null&&message.isNotBlank())turns.add(ChatTurn(question,message))
                user=null
            }
        }
        return turns
    }
    fun linkedTurns(users:List<String>,replies:List<String>):List<ChatTurn>{
        require(users.size==replies.size&&users.size<=6){"Cronologia non valida"}
        return users.zip(replies).mapNotNull{(user,reply)->
            if(user.isBlank()||reply.isBlank())null else ChatTurn(user.take(1000),reply.take(1000))
        }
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
    fun linkedOffline(pkg:String,stored:String?):Boolean=pkg=="it.mdovideo.skip"||stored=="offline"
    fun preferredMode(saved:String?,localReady:Boolean,cloudEnabled:Boolean,routerEnabled:Boolean=false,freeEnabled:Boolean=false):String=when{
        !cloudEnabled&&!routerEnabled->"local"
        saved=="local"&&localReady->"local"
        saved=="cloud"&&cloudEnabled->"cloud"
        saved=="router"&&routerEnabled->"router"
        saved=="free"&&routerEnabled&&freeEnabled->"free"
        else->"auto"
    }
    fun engineOrder(mode:String,localReady:Boolean,cloudEnabled:Boolean,routerEnabled:Boolean,freeEnabled:Boolean=false):List<String>{
        val available=buildList{
            if(routerEnabled&&freeEnabled)add("free")
            if(routerEnabled)add("router")
            if(cloudEnabled)add("cloud")
            if(localReady)add("local")
        }
        return if(mode=="auto")available.filterNot{it=="router"&&freeEnabled} else available.filter{it==mode}
    }
    fun cleanLocalAnswer(raw:String):String=raw.trim()
        .replace(Regex("^(?:Gemma|Assistente)\\s*:\\s*",RegexOption.IGNORE_CASE),"")
        .trim()
}
