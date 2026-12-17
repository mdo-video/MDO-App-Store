package it.mdovideo.store

import android.content.Context
import org.json.JSONObject

/**
 * Pinned upstream APK verified by the release workflow and Store.install().
 * Kept outside the MDO catalog: older stores can still read their OTA catalog.
 * This dependency is installed only on explicit request, never by AutoWorker.
 */
internal object ShizukuBootstrap {
    const val PKG = "moe.shizuku.privileged.api"
    @Volatile private var entry: Entry? = null

    fun entry(c: Context): Entry {
        entry?.let { return it }
        return Entry.read(JSONObject(c.assets.open("shizuku-bootstrap.json").bufferedReader().use { it.readText() }))
            .also {
                check(it.pkg == PKG && it.repo == "RikkaApps/Shizuku")
                check(it.url.startsWith("https://github.com/RikkaApps/Shizuku/releases/download/") && it.url.endsWith(".apk"))
                entry = it
            }
    }
}
