package it.mdovideo.ai

import android.app.Activity
import android.content.Intent
import android.net.Uri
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

@Composable
internal fun RouterSetupDialog(activity:Activity,onDismiss:()->Unit,onChanged:(Int?)->Unit){
    val scope=rememberCoroutineScope()
    val configured=remember{RouterEngine.configured(activity)}
    var key by remember{mutableStateOf("")}
    var consent by remember{mutableStateOf(false)}
    var working by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    fun perform(){
        working=true;error=""
        val value=key
        scope.launch{
            val result=withContext(Dispatchers.IO){runCatching{
                if(value.isBlank()&&configured)RouterEngine.activate(activity) else RouterEngine.configure(activity,value)
            }}
            working=false
            result.onSuccess{key="";onChanged(it);onDismiss()}
                .onFailure{error=it.message?.takeIf{m->m.startsWith("OpenRouter:")||m.startsWith("Limite locale")||m.startsWith("Chiave")} ?: "Attivazione non riuscita. Controlla chiave e connessione."}
        }
    }
    AlertDialog(
        onDismissRequest={if(!working)onDismiss()},
        title={Text("Gemma 4 online")},
        text={Column(Modifier.fillMaxWidth().heightIn(max=450.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text("31B / 26B · nessun download",color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.titleSmall)
            Text("Crea una chiave personale gratuita su OpenRouter. Non serve acquistare credito. La chiave viene verificata senza generare messaggi. Se il modello 31B è saturo, viene provato il 26B gratuito.")
            OutlinedButton(onClick={runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://openrouter.ai/settings/keys")))}.onFailure{error="Apri openrouter.ai/settings/keys nel browser."}},enabled=!working,modifier=Modifier.fillMaxWidth()){Text("Crea chiave OpenRouter")}
            OutlinedTextField(value=key,onValueChange={if(it.length<=512)key=it},label={Text(if(configured)"Nuova chiave (facoltativa)" else "Chiave API OpenRouter")},singleLine=true,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),enabled=!working,modifier=Modifier.fillMaxWidth())
            if(configured)Text("Lascia vuoto per verificare la chiave già salvata.",style=MaterialTheme.typography.bodySmall)
            Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(checked=consent,onCheckedChange={consent=it},enabled=!working)
                Text("Acconsento all'elaborazione dei messaggi da parte di OpenRouter e dei suoi fornitori.",style=MaterialTheme.typography.bodySmall)
            }
            Text("Chiave cifrata sul dispositivo. Gemma 4 usa solo le due varianti gratuite. Gli altri modelli gratuiti richiedono un’autorizzazione separata. In Auto gli altri motori già attivati possono intervenire come alternativa.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(working)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        }},
        confirmButton={Button(onClick={perform()},enabled=consent&&!working&&(configured||key.isNotBlank())){Text("Verifica e attiva")}},
        dismissButton={TextButton(onClick=onDismiss,enabled=!working){Text("Annulla")}}
    )
}
