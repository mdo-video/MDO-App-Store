package it.mdovideo.ai

import android.content.Context
import android.net.Uri
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal object LocalEngine {
    const val modelPage="https://huggingface.co/litert-community/Gemma3-1B-IT"
    const val modelName="Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm"
    const val distribution="https://huggingface.co/zendevvv/odoko-gemma3-1b"
    const val modelRevision="e99e6e5c5e15889864722fb4f49fa4342e0e6157"
    const val modelSha256="1325ae366d31950f137c9c357b9fa89448b176d76998180c08ceaca78bba98be"
    private fun verify(file:File){
        require(file.length()==modelBytes){"Dimensione del modello non valida"}
        val md=java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->val b=ByteArray(256*1024);while(true){val n=input.read(b);if(n<0)break;md.update(b,0,n)}}
        require(md.digest().joinToString(""){"%02x".format(it)}==modelSha256){"File non autentico o danneggiato. Riprova."}
    }
    private val lock=ReentrantLock()
    fun model(c:Context)=File(c.filesDir,"gemma3-1b-int4.litertlm")
    fun ready(c:Context)=model(c).isFile && model(c).length() in 500_000_000L..700_000_000L
    // LiteRT determines the container type from the path suffix. Never initialize a .part file.
    private fun staged(c:Context)=File(c.filesDir,"gemma-verified.litertlm")
    fun prepared(c:Context)=staged(c).length()==modelBytes
    private fun activate(c:Context,file:File){
        check(file.extension=="litertlm"){"Estensione modello non valida"}
        verify(file)
        Engine(EngineConfig(modelPath=file.absolutePath,backend=Backend.CPU(),cacheDir=c.cacheDir.absolutePath)).use{engine->
            engine.initialize()
            // Verify conversation creation too, not just parsing the container.
            engine.createConversation().use{ }
        }
        check(file.renameTo(model(c))){"Impossibile salvare il modello"}
    }
    fun importModel(c:Context,uri:Uri,onProgress:(Long)->Unit)=lock.withLock {
        require(GemmaLicense.accepted(c)){"Accetta prima la licenza Gemma"}
        val temp=File(c.filesDir,"gemma-import.part")
        try {
            require(c.filesDir.usableSpace>710_000_000L){"Spazio insufficiente: libera almeno 750 MB"}
            c.contentResolver.openInputStream(uri)?.use { src ->
                FileOutputStream(temp).use { dst ->
                    val b=ByteArray(1024*1024);var total=0L
                    while(true){val n=src.read(b);if(n<0)break;total+=n;require(total<=700_000_000L){"File non compatibile"};dst.write(b,0,n);onProgress(total)}
                    dst.fd.sync()
                }
            }?:error("File non leggibile")
            verify(temp)
            val candidate=staged(c)
            check(temp.renameTo(candidate)){"Impossibile preparare il modello"}
            activate(c,candidate)
        }finally{temp.delete()}
    }
    const val modelBytes=584417280L
    const val downloadUrl=distribution+"/resolve/"+modelRevision+"/"+modelName
    fun download(c:Context,onProgress:(Long)->Unit,onVerify:()->Unit,cancelled:()->Boolean)=lock.withLock{
        if(ready(c))return@withLock
        require(GemmaLicense.accepted(c)){"Accetta prima la licenza Gemma"}
        val candidate=staged(c)
        if(candidate.exists()){
            if(runCatching{verify(candidate)}.isSuccess){
                check(!cancelled()){"Download annullato"}
                onVerify()
                activate(c,candidate)
                return@withLock
            }
            candidate.delete()
        }
        require(c.filesDir.usableSpace>modelBytes+150_000_000L){"Spazio insufficiente: libera almeno 750 MB"}
        val temp=File(c.filesDir,"gemma-download.part")
        var connection:java.net.HttpURLConnection?=null
        try{
            var url=java.net.URL(downloadUrl)
            var redirects=0
            while(true){
                check(!cancelled()){"Download annullato"}
                check(url.protocol=="https"&&url.userInfo==null){"Indirizzo download non valido"}
                val con=url.openConnection() as java.net.HttpURLConnection
                connection=con
                con.instanceFollowRedirects=false
                con.connectTimeout=20000;con.readTimeout=30000
                con.setRequestProperty("Accept-Encoding","identity")
                val code=con.responseCode
                if(code==401||code==403)error("Fonte pubblica temporaneamente non disponibile. Riprova più tardi.")
                if(code in listOf(301,302,303,307,308)){
                    check(++redirects<=8){"Troppi reindirizzamenti"}
                    val next=con.getHeaderField("Location")?:error("Download non disponibile")
                    url=java.net.URL(url,next);con.disconnect();connection=null
                    continue
                }
                check(code==200){"Download non disponibile (HTTP $code)"}
                val length=con.getHeaderField("Content-Length")?.toLongOrNull()
                check(length==null||length==modelBytes){"Dimensione del modello diversa da quella prevista"}
                check(!(con.contentType.orEmpty().startsWith("text/")||con.contentType.orEmpty().contains("json"))){"Il server non ha restituito il modello"}
                con.inputStream.use{src->FileOutputStream(temp).use{dst->
                    val b=ByteArray(256*1024);var total=0L;var last=-1L
                    while(true){
                        check(!cancelled()){"Download annullato"}
                        val n=src.read(b);if(n<0)break
                        total+=n;check(total<=modelBytes){"File non compatibile"};dst.write(b,0,n)
                        val mb=total/1_000_000
                        if(mb!=last){last=mb;onProgress(total)}
                    }
                    dst.fd.sync()
                    check(total==modelBytes){"Download incompleto"}
                }}
                break
            }
            check(!cancelled()){"Download annullato"}
            onVerify()
            verify(temp)
            check(temp.renameTo(candidate)){"Impossibile preparare il modello"}
            check(!cancelled()){"Download annullato"}
            activate(c,candidate)
        }finally{connection?.disconnect();temp.delete()}
    }
    fun delete(c:Context)=lock.withLock{staged(c).delete();File(c.filesDir,"gemma-download.part").delete();model(c).delete()}
    /** Chat-specific tuning; linked applications keep their original one-shot interface. */
    fun generateChat(c:Context,input:String,history:List<ChatTurn>,instruction:String=ChatPolicy.currentInstruction()):String{
        require(input.isNotBlank()&&input.length<=2000){"Messaggio non valido"}
        check(lock.tryLock()){"MDO AI è occupata: riprova"}
        try{
            check(ready(c)){"Importa prima il modello Gemma"}
            val intro=instruction.take(1400)
            val recent=ChatPolicy.bounded(history,4,(3000-input.length-intro.length).coerceAtLeast(0))
            // Gemma 3 expects alternating user/model turns, not a standalone system role.
            val initial=recent.flatMapIndexed{index,turn->
                listOf(
                    Message.user(if(index==0)intro+"\n\n"+turn.user else turn.user),
                    Message.model(turn.assistant)
                )
            }
            val question=if(initial.isEmpty())intro+"\n\n"+input else input
            val config=ConversationConfig(
                initialMessages=initial,
                samplerConfig=SamplerConfig(topK=20,topP=0.9,temperature=0.15),
                maxOutputToken=512
            )
            return Engine(EngineConfig(modelPath=model(c).absolutePath,backend=Backend.CPU(),cacheDir=c.cacheDir.absolutePath)).use{engine->
                engine.initialize()
                engine.createConversation(config).use{conversation->
                    ChatPolicy.cleanLocalAnswer(conversation.sendMessage(question).toString())
                        .takeIf{it.isNotBlank()}?:error("Gemma non ha prodotto una risposta. Riprova o scegli Gemini.")
                }
            }
        }finally{lock.unlock()}
    }
    fun generate(c:Context,prompt:String):String {
        require(prompt.isNotBlank()&&prompt.length<=4000){"Richiesta vuota o troppo lunga"}
        check(lock.tryLock()){"MDO AI è occupata: riprova"}
        try {
            check(ready(c)){"Importa prima il modello Gemma"}
            return Engine(EngineConfig(modelPath=model(c).absolutePath,backend=Backend.CPU(),cacheDir=c.cacheDir.absolutePath)).use { engine ->
                engine.initialize()
                engine.createConversation().use{conversation->conversation.sendMessage(prompt).toString()}
            }
        }finally{lock.unlock()}
    }
}
