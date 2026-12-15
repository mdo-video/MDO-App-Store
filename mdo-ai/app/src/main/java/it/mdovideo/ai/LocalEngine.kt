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
    const val modelName="Gemma3-1B-IT_multi-prefill-seq_q4_ekv4096.litertlm"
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
