package it.mdovideo.ai

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** No external navigation or account-password form. Configuration belongs to MDO AI. */
@Composable
internal fun GeminiSetupDialog(activity:Activity,onDismiss:()->Unit,onChanged:()->Unit) {
    val scope=rememberCoroutineScope()
    val bundled=remember{GeminiConfiguration.bundled(activity)!=null}
    val current=remember{GeminiConfiguration.source(activity)}
    var method by remember{mutableStateOf("choice")}
    var firebaseText by remember{mutableStateOf("")}
    var key by remember{mutableStateOf("")}
    var free by remember{mutableStateOf(false)}
    var working by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null){
            working=true;error=""
            scope.launch {
                val result=withContext(Dispatchers.IO){runCatching{GeminiConfiguration.readFile(activity,uri)}}
                result.onSuccess{firebaseText=it}.onFailure{error="File non leggibile o troppo grande."}
                working=false
            }
        }
    }
    fun save(action:()->Unit){
        working=true;error=""
        scope.launch {
            val result=withContext(Dispatchers.IO){runCatching{action()}}
            working=false
            result.onSuccess{firebaseText="";key="";onChanged();onDismiss()}
                .onFailure{error="Configurazione non valida. Verifica il file o la chiave e riprova."}
        }
    }
    AlertDialog(
        onDismissRequest={if(!working)onDismiss()},
        title={Text("Configura Gemini")},
        text={
            Column(Modifier.fillMaxWidth().heightIn(max=460.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("Configurazione attuale: "+GeminiConfiguration.label(activity),color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.bodyMedium)
                when(method){
                    "choice"->{
                        Text("Servizio MDO",style=MaterialTheme.typography.titleMedium)
                        Text(if(bundled)"Attiva il servizio condiviso senza chiavi personali. Puoi usare l’accesso Google se disponibile." else "Il servizio condiviso MDO non è ancora predisposto. Quando sarà disponibile, basterà attivarlo.",style=MaterialTheme.typography.bodySmall)
                        Button(onClick={save{CloudEngine.useMdo(activity)}},enabled=bundled&&!working,modifier=Modifier.fillMaxWidth()){Text("Usa servizio MDO")}
                        HorizontalDivider()
                        Text("Configurazione personale (facoltativa)",style=MaterialTheme.typography.titleMedium)
                        OutlinedButton(onClick={method="firebase";free=false;error=""},enabled=!working,modifier=Modifier.fillMaxWidth()){Text("Configura Firebase")}
                        OutlinedButton(onClick={method="key";free=false;error=""},enabled=!working,modifier=Modifier.fillMaxWidth()){Text("Chiave Gemini personale")}
                        if(current==GeminiConfiguration.Source.FIREBASE||current==GeminiConfiguration.Source.KEY)
                            TextButton(onClick={save{CloudEngine.useMdo(activity)}},enabled=!working,modifier=Modifier.fillMaxWidth()){Text("Rimuovi configurazione personale")}
                    }
                    "firebase"->{
                        Text("Importa il file google-services.json di un progetto Firebase esistente con l'app Android it.mdovideo.ai, AI Logic, Auth e App Check già abilitati.",style=MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick={picker.launch(arrayOf("application/json","text/plain","application/octet-stream"))},enabled=!working,modifier=Modifier.fillMaxWidth()){Text("Importa google-services.json")}
                        OutlinedTextField(value=firebaseText,onValueChange={if(it.length<=131072)firebaseText=it},label={Text("Oppure incolla il JSON")},minLines=3,maxLines=5,enabled=!working,modifier=Modifier.fillMaxWidth())
                        Text("L'accesso Google è disponibile se il file contiene il client OAuth web e il progetto è abilitato. Non è necessario per usare il servizio anonimo.",style=MaterialTheme.typography.bodySmall)
                    }
                    "key"->{
                        Text("Usa una chiave Gemini già in tuo possesso. Rimane cifrata su questo dispositivo; non usare chiavi altrui o condivise.",style=MaterialTheme.typography.bodyMedium)
                        OutlinedTextField(value=key,onValueChange={if(it.length<=512)key=it},label={Text("Chiave API Gemini")},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),enabled=!working,modifier=Modifier.fillMaxWidth())
                    }
                }
                if(method!="choice"){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Checkbox(checked=free,onCheckedChange={free=it},enabled=!working)
                        Text("Confermo di usare un progetto gratuito senza fatturazione attiva.",style=MaterialTheme.typography.bodySmall)
                    }
                    Text("MDO AI non può verificare il piano del tuo progetto. Nessun pagamento viene attivato dall'app.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if(working)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton={
            if(method=="choice")TextButton(onClick=onDismiss,enabled=!working){Text("Chiudi")}
            else Button(onClick={
                if(method=="firebase")save{CloudEngine.saveFirebase(activity,firebaseText)}
                else save{CloudEngine.saveKey(activity,key)}
            },enabled=!working&&free&&(if(method=="firebase")firebaseText.isNotBlank() else key.isNotBlank())){Text("Salva configurazione")}
        },
        dismissButton={if(method!="choice")TextButton(onClick={method="choice";error="";key="";firebaseText="";free=false},enabled=!working){Text("Indietro")}}
    )
}
