package it.mdovideo.ai

fun main(){
    val turns=ChatPolicy.completed(listOf("Tu" to "prima","Gemma" to "risposta","Tu" to "fallita","Tu" to "seconda","Gemini" to "risposta due","Tu" to "in attesa"))
    check(turns==listOf(ChatTurn("prima","risposta"),ChatTurn("seconda","risposta due")))
    check(ChatPolicy.bounded(turns,1,100)==listOf(turns.last()))
    check(ChatPolicy.bounded(turns,3,1).isEmpty())
    check(ChatPolicy.preferredMode(null,true,true)=="auto")
    check(ChatPolicy.preferredMode("local",true,true)=="local")
    check(ChatPolicy.preferredMode("local",false,true)=="auto")
    check(ChatPolicy.preferredMode("cloud",true,false)=="local")
    check(ChatPolicy.cleanLocalAnswer("Gemma: Roma")=="Roma")
    check(ChatPolicy.cleanLocalAnswer("Gemma è un modello")=="Gemma è un modello")
    check(ChatPolicy.completed(listOf("Tu" to "test","Gemma 4" to "ok"))==listOf(ChatTurn("test","ok")))
    check(ChatPolicy.preferredMode("router",false,false,true)=="router")
    check(ChatPolicy.preferredMode("local",false,false,true)=="auto")
    check(ChatPolicy.engineOrder("auto",true,true,true)==listOf("router","cloud","local"))
    check(ChatPolicy.engineOrder("auto",false,false,true)==listOf("router"))
    check(ChatPolicy.engineOrder("router",true,true,false).isEmpty())
    check(ChatPolicy.engineOrder("local",true,true,true)==listOf("local"))
    println("Chat history and mode checks passed")
}
