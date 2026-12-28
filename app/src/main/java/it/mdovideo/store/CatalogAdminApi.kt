package it.mdovideo.store

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.math.BigDecimal
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal enum class CatalogMode(val wire: String, val label: String) {
    FREE("free", "Gratuita"), FREEMIUM("freemium", "Freemium"),
    PAID("paid", "A pagamento"), PRIVATE("private", "Privata");
    companion object {
        fun fromWire(value: String) = entries.firstOrNull { it.wire == value }
            ?: error("Classificazione non valida")
    }
}

internal data class AdminCatalogApp(
    val key: String, val name: String, val repo: String,
    val visible: Boolean = true, val mode: CatalogMode = CatalogMode.FREE,
    val price: String = ""
) {
    val protectedEntry: Boolean get() = key == "MDO-App-Store/MDO App Store"
    val publicDownload: Boolean get() = visible && mode in listOf(CatalogMode.FREE, CatalogMode.FREEMIUM)
}

internal data class AdminCatalogSnapshot(
    val apps: List<AdminCatalogApp>, val policySha: String, val masterSha: String
)

internal data class AdminCatalogSave(val commit: String, val policySha: String)

internal object CatalogAdminApi {
    private const val BASE = "https://api.github.com"
    private const val REPO = "/repos/mdo-video/MDO-App-Store/contents/tools/"
    private const val OWNER = "mdo-video"

    private fun request(token: String, path: String, method: String = "GET", body: JSONObject? = null): JSONObject {
        require(token.startsWith("github_pat_") && token.length in 20..512) {
            "Usa un token GitHub fine-grained limitato alla repository MDO-App-Store."
        }
        val connection = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Authorization", "Bearer " + token)
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "MDO-App-Store-Admin")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) error(when (status) {
                401 -> "Token non valido o scaduto."
                403 -> "GitHub non consente questa operazione. Controlla permessi o limiti del token."
                404 -> "Repository o configurazione non accessibile con questo token."
                409, 422 -> "Configurazione cambiata su GitHub. Ricarica prima di salvare."
                else -> "GitHub non disponibile (HTTP " + status + ")."
            })
            val bytes = connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(out.size() + n <= 1_000_000) { "Risposta troppo grande" }
                    out.write(buffer, 0, n)
                }
                out.toString("UTF-8")
            }
            return JSONObject(bytes)
        } finally { connection.disconnect() }
    }

    private fun file(token: String, name: String): Pair<String, String> {
        val response = request(token, REPO + name + "?ref=main")
        require(response.getString("encoding") == "base64") { "Formato GitHub non valido" }
        val raw = Base64.decode(response.getString("content"), Base64.DEFAULT).toString(Charsets.UTF_8)
        return raw to response.getString("sha")
    }

    private fun key(repo: String, label: String) =
        repo + "/" + (if (repo == "MDO-Tools" && label == "Jarvis") "InTempo" else label)

    fun load(token: String): AdminCatalogSnapshot {
        val user = request(token, "/user").getString("login")
        require(user.equals(OWNER, true)) { "Accesso riservato al proprietario MDO." }
        val (masterRaw, masterSha) = file(token, "apps.json")
        val (policyRaw, policySha) = file(token, "catalog_policy.json")
        val master = org.json.JSONArray(masterRaw)
        val policy = JSONObject(policyRaw)
        require(policy.getInt("schema") == 1) { "Versione configurazione non supportata" }
        val rules = policy.getJSONObject("apps")
        val rows = linkedMapOf<String, AdminCatalogApp>()
        for (i in 0 until master.length()) {
            val spec = master.getJSONObject(i)
            val repo = spec.getString("repo")
            val assets = spec.optJSONObject("assets")
            val labels = if (assets == null || assets.length() == 0) listOf(spec.getString("name"))
                else assets.keys().asSequence().map { assets.getString(it) }.distinct().toList()
            for (label in labels) {
                val k = key(repo, label)
                val rule = rules.optJSONObject(k)
                val mode = if (rule == null) CatalogMode.FREE else CatalogMode.fromWire(rule.getString("mode"))
                val visible = rule?.getBoolean("visible") ?: true
                val price = if (rule != null && !rule.isNull("priceCents"))
                    BigDecimal.valueOf(rule.getLong("priceCents"), 2).toPlainString().replace('.', ',') else ""
                val row = AdminCatalogApp(k, k.substringAfter('/'), repo, visible, mode, price)
                require(!row.protectedEntry || row.publicDownload && row.mode == CatalogMode.FREE) {
                    "Configurazione OTA non valida"
                }
                rows[k] = row
            }
        }
        require(rules.keys().asSequence().all { it in rows }) { "Catalogo cambiato; aggiorna lo Store prima di modificare." }
        return AdminCatalogSnapshot(rows.values.sortedBy { it.name.lowercase() }, policySha, masterSha)
    }

    fun priceCents(text: String): Long? {
        val v = text.trim()
        if (v.isEmpty()) return null
        require(v.matches(Regex("[0-9]+([.,][0-9]{1,2})?"))) { "Prezzo non valido (esempio 9,99)" }
        return BigDecimal(v.replace(',', '.')).movePointRight(2).longValueExact().also {
            require(it in 1..1_000_000) { "Prezzo consentito: da 0,01 a 10.000 euro" }
        }
    }

    fun save(token: String, snapshot: AdminCatalogSnapshot, draft: List<AdminCatalogApp>): AdminCatalogSave {
        require(draft.map { it.key }.toSet() == snapshot.apps.map { it.key }.toSet()) { "Catalogo non valido" }
        require(file(token, "apps.json").second == snapshot.masterSha) { "Elenco app cambiato. Ricarica il catalogo." }
        val rules = JSONObject()
        for (app in draft) {
            require(!app.protectedEntry || app.visible && app.mode == CatalogMode.FREE) { "Lo Store deve restare pubblico e gratuito." }
            val price = if (app.mode == CatalogMode.PAID || app.mode == CatalogMode.FREEMIUM) priceCents(app.price) else null
            if (app.visible && app.mode == CatalogMode.FREE && price == null) continue
            val item = JSONObject().put("visible", app.visible).put("mode", app.mode.wire)
            if (price != null) item.put("priceCents", price)
            rules.put(app.key, item)
        }
        val json = JSONObject().put("schema", 1).put("apps", rules).toString(2) + "\n"
        val body = JSONObject().put("message", "Update owner-managed MDO catalog policy")
            .put("content", Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            .put("branch", "main").put("sha", snapshot.policySha)
        val response = request(token, REPO + "catalog_policy.json", "PUT", body)
        return AdminCatalogSave(response.getJSONObject("commit").getString("sha"), response.getJSONObject("content").getString("sha"))
    }
}

/** Encrypted, device-authentication-bound storage. No token ships in the APK. */
internal object CatalogAdminVault {
    private const val ALIAS = "mdo_store_catalog_admin_v1"
    private fun prefs(c: Context) = c.getSharedPreferences("catalog_admin_vault", Context.MODE_PRIVATE)
    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey {
        val existing = keyStore().getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val builder = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
        if (Build.VERSION.SDK_INT >= 30) builder.setUserAuthenticationParameters(
            300, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
        ) else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(300)
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(builder.build()); generateKey()
        }
    }

    fun read(c: Context): String? {
        val p = prefs(c)
        val content = p.getString("cipher", null) ?: return null
        val iv = p.getString("iv", null) ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
        return cipher.doFinal(Base64.decode(content, Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }

    fun write(c: Context, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val content = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        check(prefs(c).edit().putString("cipher", Base64.encodeToString(content, Base64.NO_WRAP))
            .putString("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP)).commit()) { "Token non salvato" }
    }

    fun clear(c: Context) {
        prefs(c).edit().clear().apply()
        runCatching { keyStore().deleteEntry(ALIAS) }
    }
}
