package it.mdovideo.ai
import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Firebase is provisioned by the administrator, once. */
internal object CloudEngine {
    private const val APP = "mdo-ai-cloud"
    private const val MODEL = "gemini-3.5-flash-lite"
    private fun prefs(c:Context)=c.getSharedPreferences("cloud_ai",Context.MODE_PRIVATE)
    private fun config(c:Context):JSONObject?=runCatching {
        c.assets.open("firebase-cloud.json").bufferedReader().use { JSONObject(it.readText()) }
    }.getOrNull()
    fun configured(c:Context)=config(c)!=null
    fun enabled(c:Context)=configured(c)&&prefs(c).getBoolean("enabled",false)
    fun setEnabled(c:Context,enabled:Boolean) {
        require(!enabled||configured(c))
        prefs(c).edit().putBoolean("enabled",enabled).apply()
    }
    fun allowed(c:Context,pkg:String):Boolean {
        val signer=Clients.fingerprint(c,pkg)?:return false
        return Clients.allowed(c,pkg)&&prefs(c).getString("client:"+pkg,null)==signer
    }
    fun setAllowed(c:Context,pkg:String,value:Boolean) {
        require(pkg in Clients.packages)
        val edit=prefs(c).edit()
        if(value){require(Clients.allowed(c,pkg));edit.putString("client:"+pkg,Clients.fingerprint(c,pkg))}
        else edit.remove("client:"+pkg)
        edit.apply()
    }
    @Synchronized private fun app(c:Context):FirebaseApp {
        FirebaseApp.getApps(c).firstOrNull{it.name==APP}?.let{return it}
        val j=config(c)?:error("Gemini non ancora predisposto dall'amministratore")
        val opts=FirebaseOptions.Builder().setApplicationId(j.getString("appId"))
            .setProjectId(j.getString("projectId")).setGcmSenderId(j.getString("projectNumber"))
            .setApiKey(j.getString("firebaseClientKey")).build()
        return FirebaseApp.initializeApp(c.applicationContext,opts,APP).also {
            FirebaseAppCheck.getInstance(it).installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
        }
    }
    @Synchronized private fun reserve(c:Context) {
        val day=LocalDate.now().toString();val p=prefs(c)
        val used=if(p.getString("day","")==day)p.getInt("used",0)else 0
        check(used<15){"Limite di 15 richieste cloud giornaliere raggiunto"}
        check(p.edit().putString("day",day).putInt("used",used+1).commit())
    }
    fun generate(c:Context,prompt:String):String {
        check(enabled(c)){"Gemini non attivo in MDO AI"}
        require(prompt.isNotBlank()&&prompt.length<=12000){"Richiesta non valida"}
        reserve(c)
        return runBlocking(Dispatchers.IO){
            withTimeout(45000L) {
                try {
                    val instance=app(c)
                    Tasks.await(FirebaseAppCheck.getInstance(instance).getAppCheckToken(false),15,TimeUnit.SECONDS)
                    val model=Firebase.ai(app=instance,backend=GenerativeBackend.googleAI()).generativeModel(MODEL,generationConfig {
                        temperature=0.2f;maxOutputTokens=700
                    })
                    model.generateContent(prompt).text?.takeIf{it.isNotBlank()}?:error("Risposta vuota")
                }catch(e:Exception){throw IllegalStateException("Gemini non disponibile: verifica connessione, quota o App Check. Nessun invio automatico.",e)}
            }
        }
    }
}
