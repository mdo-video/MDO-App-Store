package it.mdovideo.ai

import android.content.Context
import android.net.Uri
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal object LocalEngine {
    const val modelPage="https://huggingface.co/litert-community/Gemma3-1B-IT"
    const val modelName="gemma3-1b-it-int4.litertlm"
    const val modelRevision="42d538a932e8d5b12e6b3b455f5572560bd60b2c"
    private val lock=ReentrantLock()
    fun model(c:Context)=File(c.filesDir,"gemma3-1b-int4.litertlm")
    fun ready(c:Context)=model(c).isFile && model(c).length() in 500_000_000L..700_000_000L
    fun importModel(c:Context,uri:Uri,onProgress:(Long)->Unit)=lock.withLock {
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
            require(temp.length() in 500_000_000L..700_000_000L){"Seleziona il modello Gemma 3 1B INT4 indicato"}
            // Confirm the file is loadable before replacing a working model.
            Engine(EngineConfig(modelPath=temp.absolutePath,backend=Backend.CPU(),cacheDir=c.cacheDir.absolutePath)).use{it.initialize()}
            check(temp.renameTo(model(c))){"Impossibile salvare il modello"}
        }finally{temp.delete()}
    }
    const val modelBytes=584417280L
    const val downloadUrl=modelPage+"/resolve/"+modelRevision+"/"+modelName
    class AccessRequired:Exception("Accetta la licenza Gemma e autorizza il download su Hugging Face.")
    fun download(c:Context,token:String,onProgress:(Long)->Unit,onVerify:()->Unit,cancelled:()->Boolean)=lock.withLock{
        if(ready(c))return@withLock
        require(c.filesDir.usableSpace>modelBytes+150_000_000L){"Spazio insufficiente: libera almeno 750 MB"}
        require(token.isEmpty()||token.matches(Regex("hf_[A-Za-z0-9]{10,250}"))){"Token Hugging Face non valido"}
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
                if(url.host.equals("huggingface.co",true)&&token.isNotEmpty())con.setRequestProperty("Authorization","Bearer "+token)
                val code=con.responseCode
                if(code==401||code==403)throw AccessRequired()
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
            Engine(EngineConfig(modelPath=temp.absolutePath,backend=Backend.CPU(),cacheDir=c.cacheDir.absolutePath)).use{it.initialize()}
            check(!cancelled()){"Download annullato"}
            check(temp.renameTo(model(c))){"Impossibile salvare il modello"}
        }finally{connection?.disconnect();temp.delete()}
    }
    fun delete(c:Context)=lock.withLock{model(c).delete()}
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
