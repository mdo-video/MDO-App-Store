package it.mdovideo.store

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.annotation.Keep
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * User-initiated Xiaomi setup navigation. No system settings are written
 * programmatically. Only the single known Security Center page can be opened.
 */
internal object XiaomiSetup {
    const val PREF = "xiaomi_install_setup_stage"
    const val INTRO = 0
    const val DEVELOPER = 1
    const val PERMISSIONS = 2
    const val RESTORE = 3
    const val TEST = 4
    const val VERIFIED = 5
    const val COMPONENT = "com.miui.securitycenter/com.miui.permcenter.SettingsAcitivty"

    fun supported(): Boolean = listOf(Build.MANUFACTURER, Build.BRAND).any {
        it.equals("xiaomi", true) || it.equals("redmi", true) || it.equals("poco", true)
    }
    fun needsRestore(stage: Int) = stage in DEVELOPER..RESTORE

    // Called off the main thread, only after an explicit button press.
    fun openPermissions(c: Context): String? {
        if (!supported() || !SilentInstaller.authorized()) return "Avvia e autorizza Shizuku prima di continuare."
        val args = Shizuku.UserServiceArgs(ComponentName(c, XiaomiSetupService::class.java))
            .processNameSuffix("xiaomi_setup").daemon(false).version(1)
        val connected = CountDownLatch(1)
        val remote = AtomicReference<IXiaomiSetup?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                remote.set(IXiaomiSetup.Stub.asInterface(binder))
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) {
                remote.set(null)
                connected.countDown()
            }
        }
        try {
            Shizuku.bindUserService(args, connection)
            if (!connected.await(12, TimeUnit.SECONDS)) return "Shizuku non risponde. Riprova."
            val service = remote.get() ?: return "Servizio non disponibile."
            if (!SilentInstaller.authorized()) return "Autorizzazione Shizuku non disponibile."
            val outcome = service.openPermissions()
            return if (outcome == "OK") null else outcome
        } catch (e: Exception) {
            return "Impossibile aprire il menu: " + (e.message ?: "errore").take(160)
        } finally {
            runCatching { Shizuku.unbindUserService(args, connection, true) }
        }
    }
}

/** Separate, restricted Shizuku service; never changes security controls itself. */
@Keep
class XiaomiSetupService(private val context: Context) : IXiaomiSetup.Stub() {
    override fun openPermissions(): String {
        val caller = Binder.getCallingUid()
        require(caller == context.applicationInfo.uid) { "Caller not authorized" }
        require(XiaomiSetup.supported()) { "Unsupported device" }
        val user = (caller / 100000).toString()
        val process = ProcessBuilder(
            "/system/bin/am", "start", "--user", user, "-n", XiaomiSetup.COMPONENT
        ).redirectErrorStream(true).start()
        return try {
            if (!process.waitFor(8, TimeUnit.SECONDS)) {
                "Il menu non risponde. Riprova o torna alla configurazione standard."
            } else {
                val output = process.inputStream.bufferedReader().use { it.readText() }
                if (process.exitValue() == 0 && !output.contains("Error", true) &&
                    !output.contains("Exception", true) && !output.contains("Permission Denial", true)) "OK"
                else "Menu non disponibile su questa versione di HyperOS."
            }
        } catch (e: Exception) {
            "Menu non disponibile: " + (e.message ?: "errore").take(160)
        } finally {
            process.destroyForcibly()
        }
    }
    override fun destroy() { System.exit(0) }
}
