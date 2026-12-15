package it.mdovideo.ai

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/** Process-scoped download survives rotation; no credentials on disk. */
internal object ModelDownload {
    data class State(val busy:Boolean=false,val bytes:Long=0,val message:String="",val needsAccess:Boolean=false,val complete:Boolean=false)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val mutable=MutableStateFlow(State())
    val state=mutable.asStateFlow()
    private val cancel=AtomicBoolean(false)
    @Synchronized fun start(c:Context,token:String){
        if(mutable.value.busy)return
        cancel.set(false);mutable.value=State(busy=true,message="Connessione al modello ufficiale…")
        val app=c.applicationContext
        scope.launch{
            try{
                LocalEngine.download(app,token,{n->mutable.value=State(true,n,"Download in corso")},{mutable.value=State(true,LocalEngine.modelBytes,"Verifica e installazione…")},{cancel.get()})
                mutable.value=State(message="Gemma pronta · offline",complete=true)
            }catch(e:LocalEngine.AccessRequired){
                mutable.value=State(message="Hugging Face richiede accesso al modello.",needsAccess=true)
            }catch(e:Exception){
                mutable.value=State(message=if(cancel.get())"Download annullato" else if(e is java.io.IOException)"Connessione interrotta. Riprova il download." else e.message?.take(180)?:"Download non riuscito")
            }catch(e:LinkageError){
                mutable.value=State(message="Motore AI non compatibile con questo dispositivo.")
            }finally{cancel.set(false)}
        }
    }
    fun cancel(){cancel.set(true)}
    fun reset(){if(!mutable.value.busy)mutable.value=State()}
}
