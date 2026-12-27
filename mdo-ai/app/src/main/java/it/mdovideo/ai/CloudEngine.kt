package it.mdovideo.ai
import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.content
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.*
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** All configuration, opt-in and requests are managed in MDO AI. */
internal object CloudEngine {
    private const val APP = "mdo-ai-cloud"
    private const val MODEL = "gemini-3.5-flash-lite"
    private val operation=Any()
    private fun prefs(c:Context)=c.getSharedPreferences("cloud_ai",Context.MODE_PRIVATE)
    fun configured(c:Context)=GeminiConfiguration.source(c)!=GeminiConfiguration.Source.NONE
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
    private fun resetAfterSwitch(c:Context) {
        val edit=prefs(c).edit().putBoolean("enabled",false)
        Clients.packages.keys.forEach{edit.remove("client:"+it)}
        check(edit.commit())
        FirebaseApp.getApps(c).firstOrNull{it.name==APP}?.let { old->
            runCatching{FirebaseAuth.getInstance(old).signOut()}
            runCatching{old.delete()}
        }
    }
    fun saveFirebase(c:Context,raw:String)=synchronized(operation){GeminiConfiguration.saveFirebase(c,raw);resetAfterSwitch(c)}
    fun saveKey(c:Context,raw:String)=synchronized(operation){GeminiConfiguration.saveKey(c,raw);resetAfterSwitch(c)}
    fun useMdo(c:Context)=synchronized(operation){GeminiConfiguration.useMdo(c);resetAfterSwitch(c)}
    private fun app(c:Context):FirebaseApp {
        val j=GeminiConfiguration.firebase(c)?:error("Configurazione Firebase non leggibile")
        val opts=FirebaseOptions.Builder().setApplicationId(j.getString("appId"))
            .setProjectId(j.getString("projectId")).setGcmSenderId(j.getString("projectNumber"))
            .setApiKey(j.getString("firebaseClientKey")).build()
        FirebaseApp.getApps(c).firstOrNull{it.name==APP}?.let{
            if(it.options==opts)return it
            FirebaseAuth.getInstance(it).signOut();it.delete()
        }
        return FirebaseApp.initializeApp(c.applicationContext,opts,APP).also {
            FirebaseAppCheck.getInstance(it).installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
        }
    }
    private fun authenticate(instance:FirebaseApp,googleToken:String?=null) {
        Tasks.await(FirebaseAppCheck.getInstance(instance).getAppCheckToken(false),15,TimeUnit.SECONDS)
        val auth=FirebaseAuth.getInstance(instance)
        if(googleToken!=null)Tasks.await(auth.signInWithCredential(GoogleAuthProvider.getCredential(googleToken,null)),15,TimeUnit.SECONDS)
        else if(auth.currentUser==null)Tasks.await(auth.signInAnonymously(),15,TimeUnit.SECONDS)
        check(auth.currentUser!=null){"Identità Firebase non disponibile"}
    }
    /** A real, generic test confirms access; never transmit OBD, hydration or chat data during activation. */
    fun activate(c:Context,googleToken:String?=null)=synchronized(operation) {
        require(configured(c)){"Configura prima Gemini in MDO AI"}
        query(c,"Rispondi brevemente con OK.",64,googleToken)
        setEnabled(c,true)
    }
    fun remaining(c:Context):Int {
        val p=prefs(c);return (15-(if(p.getString("day","")==LocalDate.now().toString())p.getInt("used",0)else 0)).coerceAtLeast(0)
    }
    private fun reserve(c:Context) {
        val day=LocalDate.now().toString();val p=prefs(c)
        val used=if(p.getString("day","")==day)p.getInt("used",0)else 0
        check(used<15){"Limite di 15 richieste cloud giornaliere raggiunto"}
        check(p.edit().putString("day",day).putInt("used",used+1).commit())
    }
    private fun query(c:Context,prompt:String,limit:Int,googleToken:String?=null,history:List<ChatTurn> = emptyList(),chat:Boolean=false,images:List<ByteArray> = emptyList(),instruction:String=ChatPolicy.currentInstruction()):String {
        require(prompt.isNotBlank()&&prompt.length<=12000){"Richiesta non valida"}
        if(GeminiConfiguration.source(c)==GeminiConfiguration.Source.KEY){
            require(googleToken==null)
            val key=GeminiConfiguration.personalKey(c)?:error("Chiave personale non leggibile. Riconfigura Gemini.")
            reserve(c)
            return PersonalGemini.generate(key,prompt,limit,history,if(chat)instruction else null,images)
        }
        val instance=app(c)
        try{authenticate(instance,googleToken)}catch(e:Exception){throw IllegalStateException("Firebase: autenticazione o App Check non riusciti. Verifica la configurazione del progetto.",e)}
        reserve(c)
        return runBlocking {
            withTimeout(45000L) {
                try{
                    val model=Firebase.ai(app=instance,backend=GenerativeBackend.googleAI()).generativeModel(
                        modelName=MODEL,
                        generationConfig=generationConfig {temperature=0.2f;maxOutputTokens=limit},
                        systemInstruction=if(chat)content {text(instruction)} else null
                    )
                    val response=if(chat){
                        val turns=history.flatMap{turn->listOf(
                            content(role="user"){text(turn.user)},
                            content(role="model"){text(turn.assistant)}
                        )}
                        model.startChat(history=turns).sendMessage(prompt)
                    }else if(images.isNotEmpty())model.generateContent(content {
                        images.forEach{bytes->image(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)?:error("Foto non valida"))}
                        text(prompt)
                    }) else model.generateContent(prompt)
                    response.text?.takeIf{it.isNotBlank()}?:error("Risposta vuota")
                }catch(e:Exception){throw IllegalStateException("Gemini non disponibile: verifica connessione, quota gratuita e modello.",e)}
            }
        }
    }
    fun generateChat(c:Context,input:String,history:List<ChatTurn>,instruction:String=ChatPolicy.currentInstruction()):String=synchronized(operation){
        check(enabled(c)){"Gemini non attivo in MDO AI"}
        query(c,input,1400,history=ChatPolicy.bounded(history,6,8000),chat=true,instruction=instruction)
    }
    fun generateVision(c:Context,prompt:String,images:List<ByteArray>):String=synchronized(operation){
        check(enabled(c)){"Gemini non attivo in MDO AI"}
        query(c,prompt,2048,images=images)
    }
    fun generate(c:Context,prompt:String):String=synchronized(operation){
        check(enabled(c)){"Gemini non attivo in MDO AI"}
        query(c,prompt,700)
    }
}
