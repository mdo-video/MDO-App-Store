package it.mdovideo.store

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Private destination of the immutable "Installa" notification PendingIntent.
 * Only the Store's exact prepared catalog update can be enqueued. The shared
 * queue selects Shizuku or Android at execution time, never from untrusted input.
 */
class ReadyUpdateActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        var showStore = true
        try {
            if (savedInstanceState == null) {
                val pkg = intent.getStringExtra("pkg").orEmpty()
                val code = intent.getLongExtra("version", -1)
                val sha = intent.getStringExtra("sha").orEmpty()
                val entry = Store.readyNotificationEntry(this, pkg, code, sha)
                when {
                    entry == null -> {
                        if (Store.prefs(this).getLong("ready_update:"+pkg,0)==code)
                            getSystemService(NotificationManager::class.java).cancel("available:"+pkg,1)
                        Toast.makeText(this, "Aggiornamento già installato o non più disponibile", Toast.LENGTH_LONG).show()
                    }
                    !packageManager.canRequestPackageInstalls() ->
                        Toast.makeText(this, "Autorizza l'installazione di app nelle Opzioni dello Store", Toast.LENGTH_LONG).show()
                    else -> {
                        val quiet = SilentInstaller.available(this)
                        Store.request(this, entry, preparedUpdateOnly = true)
                        if (quiet) {
                            showStore = false
                            Toast.makeText(this, "Aggiornamento richiesto · Shizuku", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Apri lo Store per riprendere l'aggiornamento", Toast.LENGTH_LONG).show()
        } finally {
            // Keep the current app visible in silent mode. If Android still
            // requires confirmation, InstallResult publishes its own notification.
            if (showStore) startActivity(Intent(this, MainActivity::class.java).setAction(Store.OPEN_UPDATES)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
    }
}
