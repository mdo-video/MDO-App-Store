package it.mdovideo.store

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Optional, explicitly authorized Shizuku backend. Only receives an already
 * verified APK stream; never exposes a general-purpose command API.
 */
internal object SilentInstaller {
    const val PREF = "silent_shizuku"
    const val PERMISSION_REQUEST = 201
    fun enabled(c: Context) = Store.prefs(c).getBoolean(PREF, false)
    fun running() = runCatching { Shizuku.pingBinder() && Shizuku.getVersion() >= 13 }.getOrDefault(false)
    fun authorized() = running() && runCatching {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)
    fun available(c: Context) = enabled(c) && authorized()

    /**
     * False only if no privileged install was submitted. Once the service is
     * invoked, do not launch a second installation on an ambiguous result.
     */
    fun install(c: Context, apk: File, size: Long, stopped: () -> Boolean): Boolean {
        if (!available(c) || stopped()) return false
        val args = Shizuku.UserServiceArgs(ComponentName(c, SilentInstallService::class.java))
            .processNameSuffix("installer").daemon(false).version(1)
        val connected = CountDownLatch(1)
        val remote = AtomicReference<ISilentInstaller?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                remote.set(ISilentInstaller.Stub.asInterface(binder))
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) {
                remote.set(null)
                connected.countDown()
            }
        }
        try {
            if (!runCatching { Shizuku.bindUserService(args, connection) }.isSuccess) return false
            if (!connected.await(12, TimeUnit.SECONDS)) return false
            val service = remote.get() ?: return false
            if (!available(c) || stopped()) return false
            // A pipe works across app/shell SELinux domains without exposing a
            // filesystem path or publishing the APK in shared storage.
            val pipe = ParcelFileDescriptor.createPipe()
            val writer = Thread {
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { output ->
                        apk.inputStream().use { input ->
                            val buffer = ByteArray(65536)
                            while (!stopped()) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                output.write(buffer, 0, n)
                            }
                        }
                    }
                }
            }.apply { isDaemon = true }
            writer.start()
            try {
                val result = service.install(pipe[0], size)
                check(result == "Success") { "Shizuku: " + result.take(180) }
                return true
            } finally {
                runCatching { pipe[0].close() }
                runCatching { pipe[1].close() }
            }
        } finally {
            runCatching { Shizuku.unbindUserService(args, connection, true) }
        }
    }
}

/** Runs in the Shizuku shell process, not in the store's app process. */
@Keep
class SilentInstallService(private val context: Context) : ISilentInstaller.Stub() {
    @Synchronized
    override fun install(apk: ParcelFileDescriptor, size: Long): String {
        val caller = Binder.getCallingUid()
        require(caller == context.applicationInfo.uid) { "Caller not authorized" }
        require(size in 1..500_000_000L)
        // Android allocates 100000 UIDs per user/profile. Scope installs to the
        // store's own user and preserve the package manager's signature checks.
        val user = (caller / 100000).toString()
        val process = ProcessBuilder(
            "/system/bin/pm", "install", "-r", "--user", user,
            "-i", context.packageName, "-S", size.toString()
        ).redirectErrorStream(true).start()
        val watchdog = Executors.newSingleThreadScheduledExecutor()
        val timeout = watchdog.schedule({ process.destroyForcibly(); Unit }, 180, TimeUnit.SECONDS)
        val text = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { if (text.length < 4096) text.append(it.take(4096 - text.length)).append('\n') }
                }
            }
        }.apply { isDaemon = true }
        reader.start()
        return try {
            val copied = ParcelFileDescriptor.AutoCloseInputStream(apk).use { input ->
                process.outputStream.use { output -> input.copyTo(output, 65536) }
            }
            if (copied != size) {
                process.destroyForcibly()
                "Flusso APK incompleto"
            } else {
                val exit = process.waitFor()
                reader.join(3000)
                val result = text.toString().trim()
                if (exit == 0 && result.lineSequence().any { it.trim() == "Success" }) "Success"
                else result.ifBlank { "Installazione rifiutata da Android (codice $exit)" }
            }
        } catch (e: Exception) {
            "Installazione interrotta: " + (e.message ?: "errore")
        } finally {
            runCatching { apk.close() }
            process.destroyForcibly()
            timeout.cancel(false)
            watchdog.shutdownNow()
        }
    }

    override fun destroy() { System.exit(0) }
}
