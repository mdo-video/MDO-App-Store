package it.mdovideo.store

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val REVERT = "xiaomi_install_setup_revert"
private const val ABORT = "xiaomi_install_setup_abort"

@Composable
internal fun XiaomiSetupPanel(
    authorized: Boolean,
    silentEnabled: Boolean,
    onTest: () -> Unit,
    onUseStandard: () -> Unit
) {
    val context = LocalContext.current
    val prefs = Store.prefs(context)
    val scope = rememberCoroutineScope()
    var stage by remember { mutableIntStateOf(prefs.getInt(XiaomiSetup.PREF, XiaomiSetup.INTRO)) }
    var reverting by remember { mutableStateOf(prefs.getBoolean(REVERT, false)) }
    var aborted by remember { mutableStateOf(prefs.getBoolean(ABORT, false)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun go(next: Int) {
        stage = next
        prefs.edit().putInt(XiaomiSetup.PREF, next).apply()
    }
    fun begin(reverse: Boolean) {
        reverting = reverse
        aborted = false
        error = ""
        prefs.edit().putBoolean(REVERT, reverse).putBoolean(ABORT, false).apply()
        go(XiaomiSetup.DEVELOPER)
    }
    fun openDeveloper() {
        error = ""
        if (!openXiaomiDeveloperSettings(context)) {
            error = "Apri manualmente Impostazioni → Impostazioni aggiuntive → Opzioni sviluppatore."
        }
    }
    fun openPermissions() {
        if (busy) return
        busy = true
        error = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) { XiaomiSetup.openPermissions(context) }
            busy = false
            if (result == null) go(XiaomiSetup.PERMISSIONS) else error = result
        }
    }
    fun restore(cancel: Boolean = false) {
        aborted = cancel
        prefs.edit().putBoolean(ABORT, cancel).apply()
        go(XiaomiSetup.RESTORE)
        openDeveloper()
    }
    val colors = MaterialTheme.colorScheme
    val secondary = MaterialTheme.typography.bodySmall
    val step = when (stage) {
        XiaomiSetup.DEVELOPER -> 1
        XiaomiSetup.PERMISSIONS -> 2
        XiaomiSetup.RESTORE -> 3
        XiaomiSetup.TEST -> 4
        else -> 0
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Configurazione Xiaomi", style = MaterialTheme.typography.titleLarge)
        if (step > 0) {
            Text("Passaggio $step di 4", style = MaterialTheme.typography.labelLarge, color = colors.primary)
            LinearProgressIndicator(progress = { step / 4f }, modifier = Modifier.fillMaxWidth())
        }
        when (stage) {
            XiaomiSetup.INTRO -> {
                Text("Se compare ancora la conferma «Installa tramite USB», HyperOS richiede una configurazione aggiuntiva.", style = secondary)
                Text("La guida apre i menu del telefono, senza terminale o app aggiuntive. La modifica è facoltativa e riguarda tutte le installazioni tramite ADB, non solo lo Store. Riduce una protezione di sistema; puoi mantenere le conferme.", style = secondary)
                Text("Disattivare temporaneamente l'ottimizzazione di sistema può ripristinare alcuni permessi delle app. Non è garantito che funzioni su ogni versione.", style = secondary, color = colors.onSurfaceVariant)
                Button(onClick = { begin(false) }, enabled = authorized && silentEnabled, modifier = Modifier.fillMaxWidth()) { Text("Ho capito, avvia configurazione") }
                if (!authorized) Text("Prima completa l'autorizzazione di Shizuku.", style = secondary)
                OutlinedButton(onClick = { go(XiaomiSetup.TEST) }, enabled = authorized && silentEnabled, modifier = Modifier.fillMaxWidth()) { Text("Già configurato · verifica") }
                if (silentEnabled) OutlinedButton(onClick = onUseStandard, modifier = Modifier.fillMaxWidth()) { Text("Mantieni installazione standard") }
                OutlinedButton(onClick = { begin(true) }, enabled = authorized, modifier = Modifier.fillMaxWidth()) { Text("Ripristina conferme Xiaomi") }
            }
            XiaomiSetup.DEVELOPER -> {
                Text("Apri le opzioni sviluppatore", fontWeight = FontWeight.SemiBold)
                Text("Scorri fino a Compilazione automatica. Tocca «Reimposta i valori predefiniti» 4–5 volte, finché compare «Attiva l'ottimizzazione di sistema». Se è già visibile, passa direttamente al prossimo punto.", style = secondary)
                Text("Disattiva temporaneamente solo «Attiva l'ottimizzazione di sistema». Non modificare Debug USB o altre protezioni. Poi torna nello Store.", style = secondary, color = colors.error)
                OutlinedButton(onClick = { openDeveloper() }, modifier = Modifier.fillMaxWidth()) { Text("Apri opzioni sviluppatore") }
                Button(onClick = { openPermissions() }, enabled = authorized && !busy, modifier = Modifier.fillMaxWidth()) { Text("Ho disattivato · apri Permessi") }
                OutlinedButton(onClick = { restore(true) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Annulla e ripristina ottimizzazione") }
            }
            XiaomiSetup.PERMISSIONS -> {
                Text("Menu Permessi del Centro sicurezza", fontWeight = FontWeight.SemiBold)
                Text(if (reverting) "Nel menu Permessi appena aperto, attiva «Installa tramite USB» per ripristinare le conferme di Xiaomi." else "Nel menu Permessi appena aperto, disattiva «Installa tramite USB». Se è già spento, accendilo e spegnilo di nuovo per salvare la scelta.", style = secondary)
                Text("È una voce diversa da quella omonima nelle Opzioni sviluppatore. Se il menu è vuoto o non compare, non modificare altre impostazioni.", style = secondary, color = colors.onSurfaceVariant)
                OutlinedButton(onClick = { openPermissions() }, enabled = authorized && !busy, modifier = Modifier.fillMaxWidth()) { Text("Riapri menu Permessi") }
                Button(onClick = { restore() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (reverting) "Ho riattivato le conferme" else "Ho disattivato la conferma") }
                OutlinedButton(onClick = { restore(true) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Menu non disponibile · ripristina") }
            }
            XiaomiSetup.RESTORE -> {
                Text("Riattiva l'ottimizzazione di sistema", fontWeight = FontWeight.SemiBold, color = colors.error)
                Text("Torna nelle Opzioni sviluppatore e riattiva «Attiva l'ottimizzazione di sistema», anche se la configurazione non è riuscita. Non proseguire finché l'interruttore non è acceso.", style = secondary)
                OutlinedButton(onClick = { openDeveloper() }, modifier = Modifier.fillMaxWidth()) { Text("Apri opzioni sviluppatore") }
                if (aborted) Text("Se hai già modificato la voce nel menu Permessi, potrai ripristinare separatamente le conferme Xiaomi tramite questa guida.", style = secondary)
                Button(onClick = {
                    if (aborted || reverting) {
                        go(XiaomiSetup.INTRO)
                        onUseStandard()
                    } else go(XiaomiSetup.TEST)
                }, modifier = Modifier.fillMaxWidth()) { Text("Ho riattivato l'ottimizzazione") }
            }
            XiaomiSetup.TEST -> {
                Text("Verifica l'installazione", fontWeight = FontWeight.SemiBold)
                Text("Prova a installare o aggiornare una tua app dal catalogo. Non installiamo nulla automaticamente per il test. Se non appare alcuna conferma Xiaomi e l'app si installa, torna qui e conferma.", style = secondary)
                Button(onClick = onTest, enabled = authorized && silentEnabled, modifier = Modifier.fillMaxWidth()) { Text("Apri catalogo per il test") }
                OutlinedButton(onClick = { go(XiaomiSetup.VERIFIED) }, enabled = authorized && silentEnabled, modifier = Modifier.fillMaxWidth()) { Text("Test riuscito: nessuna finestra") }
                OutlinedButton(onClick = { begin(false) }, enabled = authorized && silentEnabled, modifier = Modifier.fillMaxWidth()) { Text("La finestra compare ancora") }
                OutlinedButton(onClick = { begin(true) }, enabled = authorized, modifier = Modifier.fillMaxWidth()) { Text("Ripristina conferme Xiaomi") }
            }
            XiaomiSetup.VERIFIED -> {
                Text("Test confermato da te", fontWeight = FontWeight.SemiBold, color = colors.primary)
                Text("Il test è riuscito su questo dispositivo. Un aggiornamento di HyperOS o il riavvio di Shizuku potrebbe richiedere una nuova verifica.", style = secondary)
                OutlinedButton(onClick = { go(XiaomiSetup.TEST) }, modifier = Modifier.fillMaxWidth()) { Text("Ripeti test") }
                OutlinedButton(onClick = { begin(true) }, enabled = authorized, modifier = Modifier.fillMaxWidth()) { Text("Ripristina conferme Xiaomi") }
            }
            else -> {
                OutlinedButton(onClick = { go(XiaomiSetup.INTRO) }, modifier = Modifier.fillMaxWidth()) { Text("Torna alla configurazione") }
            }
        }
        if (step in 1..2 && !authorized) Text("Shizuku non è autorizzato: riavvialo e concedi il permesso. Puoi comunque ripristinare l'ottimizzazione.", style = secondary, color = colors.error)
        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, style = secondary, color = colors.error)
    }
}

private fun openXiaomiDeveloperSettings(context: Context): Boolean =
    runCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
