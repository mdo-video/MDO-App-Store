package it.mdovideo.store

import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mdovideo.fluid.FluidEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Non-exported. Device authentication is required on every visit; GitHub
 * separately authenticates the actual owner before any remote write. */
class CatalogAdminActivity : ComponentActivity() {
    private var unlocked by mutableStateOf(false)
    private var authenticating by mutableStateOf(false)
    private var authError by mutableStateOf("")
    private var cancellation: CancellationSignal? = null
    private val credential = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        authenticating = false
        if (result.resultCode == RESULT_OK) { unlocked = true; authError = "" }
        else authError = "Accesso annullato."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        sensitive(true)
        setContent {
            val theme = Store.prefs(this).getInt("theme", 0)
            val dark = theme == 2 || (theme == 0 && isSystemInDarkTheme())
            val colors = if (dark) darkColorScheme(primary = Color(0xFFA8ECDC), onPrimary = Color(0xFF123B36),
                primaryContainer = Color(0xFF17483F), background = Color(0xFF101B19), surface = Color(0xFF101B19),
                surfaceContainer = Color(0xFF1E2C29))
            else lightColorScheme(primary = Color(0xFF176B58), onPrimary = Color.White, primaryContainer = Color(0xFFD4F7E9),
                background = Color(0xFFF4F9F6), surface = Color(0xFFF4F9F6), surfaceContainer = Color(0xFFE7F0EB))
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = colors.background) {
                    if (unlocked) AdminScreen(
                        onBack = { finish() },
                        onLock = { unlocked = false; sensitive(true) },
                        onSensitive = { sensitive(it) }
                    ) else Column(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        TextButton(onClick = { finish() }) { Text("Indietro") }
                        Text("Amministrazione Store", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Accesso riservato. Usa l'impronta, il PIN o la password di sblocco del telefono.")
                        Button(onClick = { authenticate() }, enabled = !authenticating, modifier = Modifier.fillMaxWidth()) { Text("Sblocca") }
                        if (authenticating) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        if (authError.isNotBlank()) Text(authError, color = colors.error)
                    }
                }
            }
        }
        authenticate()
    }

    private fun sensitive(enabled: Boolean) {
        if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Suppress("DEPRECATION")
    private fun authenticate() {
        if (authenticating || unlocked) return
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isDeviceSecure) {
            authError = "Configura prima un PIN o una password di blocco schermo nelle impostazioni del telefono."
            return
        }
        authenticating = true
        authError = ""
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                val signal = CancellationSignal()
                cancellation = signal
                BiometricPrompt.Builder(this).setTitle("Amministrazione MDO")
                    .setSubtitle("Verifica la tua identità")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    .build().authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            authenticating = false; unlocked = true; authError = ""
                        }
                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            authenticating = false; authError = errString.toString()
                        }
                    })
                return
            } catch (_: Exception) { /* Fall back to the device credential prompt. */ }
        }
        val intent = keyguard.createConfirmDeviceCredentialIntent("Amministrazione MDO", "Verifica la tua identità")
        if (intent != null) credential.launch(intent)
        else { authenticating = false; authError = "Sblocco sicuro non disponibile." }
    }

    override fun onStop() {
        if (unlocked) { unlocked = false; sensitive(true) }
        super.onStop()
    }

    override fun onDestroy() {
        cancellation?.cancel()
        super.onDestroy()
    }

    @Composable private fun AdminScreen(onBack: () -> Unit, onLock: () -> Unit, onSensitive: (Boolean) -> Unit) {
        val scope = rememberCoroutineScope()
        var token by remember { mutableStateOf("") }
        var snapshot by remember { mutableStateOf<AdminCatalogSnapshot?>(null) }
        var draft by remember { mutableStateOf(emptyList<AdminCatalogApp>()) }
        var busy by remember { mutableStateOf(false) }
        var rememberToken by remember { mutableStateOf(true) }
        var filter by remember { mutableIntStateOf(0) }
        var message by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf(false) }

        fun load(value: String, persist: Boolean? = null) {
            if (busy) return
            val clean = value.trim()
            busy = true; error = ""; message = ""
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { CatalogAdminApi.load(clean) } }
                result.onSuccess { loaded ->
                    token = clean; snapshot = loaded; draft = loaded.apps
                    if (persist == true) {
                        val stored = withContext(Dispatchers.IO) { runCatching { CatalogAdminVault.write(this@CatalogAdminActivity, clean) } }
                        if (stored.isFailure) message = "Accesso riuscito. Il token non è stato conservato: potrai reinserirlo alla prossima sessione."
                    } else if (persist == false) {
                        withContext(Dispatchers.IO) { CatalogAdminVault.clear(this@CatalogAdminActivity) }
                    }
                }.onFailure { error = it.message ?: "Accesso non riuscito" }
                busy = false
            }
        }

        LaunchedEffect(Unit) {
            val saved = withContext(Dispatchers.IO) { runCatching { CatalogAdminVault.read(this@CatalogAdminActivity) } }
            if (saved.isFailure) error = "Accesso memorizzato non disponibile. Inserisci nuovamente il token."
            saved.getOrNull()?.let { load(it) }
        }
        LaunchedEffect(snapshot != null) { onSensitive(snapshot == null) }

        fun update(app: AdminCatalogApp) { draft = draft.map { if (it.key == app.key) app else it } }
        val changes = snapshot?.apps?.let { old -> draft.count { row -> old.firstOrNull { it.key == row.key } != row } } ?: 0
        val invalidPrice = draft.any {
            it.mode in listOf(CatalogMode.PAID, CatalogMode.FREEMIUM) &&
                runCatching { CatalogAdminApi.priceCents(it.price) }.isFailure
        }
        val filtered = when (filter) {
            1 -> draft.filter { it.mode == CatalogMode.PAID }
            2 -> draft.filter { !it.visible || it.mode == CatalogMode.PRIVATE }
            3 -> draft.filter { it.mode in listOf(CatalogMode.FREE, CatalogMode.FREEMIUM) }
            else -> draft
        }
        val colors = MaterialTheme.colorScheme

        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("Indietro") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onLock) { Text("Blocca") }
            }
            Text("Amministrazione Store", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (message.isNotBlank()) Text(message, color = colors.primary, style = MaterialTheme.typography.bodyMedium)
            if (error.isNotBlank()) Text(error, color = colors.error, style = MaterialTheme.typography.bodyMedium)

            if (snapshot == null) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FluidEngine.Panel(Modifier.fillMaxWidth(), 20.dp) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Collega il tuo account GitHub", style = MaterialTheme.typography.titleLarge)
                            Text("L'accesso modifica il catalogo globale per tutti gli utenti. È riservato all'account mdo-video.")
                            Text("Crea un token fine-grained, scegli soltanto MDO-App-Store e concedi Contents: Read and write. Usa una scadenza. Non condividere il token.", style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = {
                                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/personal-access-tokens/new"))) }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Crea token GitHub") }
                            OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(),
                                label = { Text("Token GitHub") }, singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                enabled = !busy)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = rememberToken, onCheckedChange = { rememberToken = it }, enabled = !busy)
                                Text("Ricorda su questo telefono (archiviazione cifrata)")
                            }
                            Button(onClick = { load(token, rememberToken) }, enabled = !busy && token.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()) { Text("Collega account") }
                            TextButton(onClick = { CatalogAdminVault.clear(this@CatalogAdminActivity); token = ""; error = "" },
                                enabled = !busy) { Text("Dimentica token locale") }
                        }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Pubbliche: " + draft.count { it.publicDownload }, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("A pagamento: " + draft.count { it.mode == CatalogMode.PAID }, style = MaterialTheme.typography.bodyMedium)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Tutte", "A pagamento", "Nascoste / private", "Gratuite").forEachIndexed { index, label ->
                        FilterChip(selected = filter == index, onClick = { filter = index }, label = { Text(label) })
                    }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (filtered.isEmpty()) Text("Nessuna applicazione in questa lista.", modifier = Modifier.padding(vertical = 12.dp))
                    filtered.forEach { app ->
                        key(app.key) {
                            AdminAppCard(app, !busy, onChange = { update(it) })
                        }
                    }
                    Text("Le app a pagamento e private non vengono distribuite dal catalogo pubblico finché non sarà attivo un sistema di licenze e accesso. Gli APK già pubblicati su GitHub non diventano privati automaticamente.",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { load(token) }, enabled = !busy && changes == 0) { Text("Ricarica") }
                        OutlinedButton(onClick = { draft = snapshot!!.apps }, enabled = !busy && changes > 0) { Text("Annulla modifiche") }
                    }
                    TextButton(onClick = {
                        CatalogAdminVault.clear(this@CatalogAdminActivity)
                        token = ""; snapshot = null; draft = emptyList(); message = "Accesso rimosso da questo telefono."
                    }, enabled = !busy && changes == 0) { Text("Scollega account") }
                }
                if (invalidPrice) Text("Controlla i prezzi prima di salvare.", color = colors.error, style = MaterialTheme.typography.bodySmall)
                Button(onClick = { confirm = true }, enabled = changes > 0 && !busy && !invalidPrice,
                    modifier = Modifier.fillMaxWidth()) { Text(if (changes > 0) "Pubblica modifiche ($changes)" else "Nessuna modifica") }
                Spacer(Modifier.height(4.dp))
            }
        }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Aggiornare il catalogo globale?") },
            text = { Text("Le modifiche riguarderanno tutti gli utenti dopo la rigenerazione del catalogo. Non verranno disinstallate app dai telefoni. Le app a pagamento o private saranno escluse dal download pubblico; nessun acquisto viene attivato.") },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annulla") } },
            confirmButton = {
                Button(onClick = {
                    confirm = false
                    val base = snapshot ?: return@Button
                    val submitted = draft.toList()
                    busy = true; message = ""; error = ""
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { CatalogAdminApi.save(token, base, submitted) } }
                        result.onSuccess {
                            snapshot = base.copy(apps = submitted, policySha = it.policySha)
                            message = "Modifiche salvate su GitHub. Attendi la pubblicazione automatica del catalogo."
                        }.onFailure { error = it.message ?: "Salvataggio non riuscito" }
                        busy = false
                    }
                }) { Text("Pubblica") }
            }
        )
    }

    @Composable private fun AdminAppCard(app: AdminCatalogApp, enabled: Boolean, onChange: (AdminCatalogApp) -> Unit) {
        var menu by remember { mutableStateOf(false) }
        FluidEngine.Panel(Modifier.fillMaxWidth(), 16.dp) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(app.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(if (app.protectedEntry) "Sempre disponibile per gli aggiornamenti dello Store"
                            else if (app.publicDownload) "Download pubblico"
                            else if (app.mode == CatalogMode.PAID) "Commerciale · acquisto non ancora attivo"
                            else "Non pubblicata", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = app.visible, onCheckedChange = { onChange(app.copy(visible = it)) },
                        enabled = enabled && !app.protectedEntry)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Classificazione", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Box {
                        OutlinedButton(onClick = { menu = true }, enabled = enabled && !app.protectedEntry) { Text(app.mode.label) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            CatalogMode.entries.forEach { mode ->
                                DropdownMenuItem(text = { Text(mode.label) }, onClick = { menu = false; onChange(app.copy(mode = mode)) })
                            }
                        }
                    }
                }
                if (app.mode == CatalogMode.PAID || app.mode == CatalogMode.FREEMIUM) {
                    OutlinedTextField(value = app.price, onValueChange = { onChange(app.copy(price = it)) },
                        label = { Text("Prezzo indicativo (€)") }, placeholder = { Text("Da definire") },
                        singleLine = true, enabled = enabled, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}
