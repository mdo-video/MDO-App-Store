package it.mdovideo.store

import android.os.SystemClock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Public, per-repo release sidecars avoid depending on the central Actions cron.
 * Only update packages already in the verified catalog, with the same signer.
 * Store.install still verifies the actual downloaded APK's SHA, version, package and signature. */
internal object LiveReleases {
    private const val INTERVAL_MS=60_000L
    private var lastProbe:Long?=null
    private val pool=Executors.newFixedThreadPool(6)

    private fun manifest(repo:String):JSONObject? {
        val conn=URL("https://github.com/mdo-video/$repo/releases/latest/download/mdo-update.json").openConnection() as HttpURLConnection
        conn.connectTimeout=6000;conn.readTimeout=8000
        conn.useCaches=false
        conn.setRequestProperty("Cache-Control","no-cache")
        conn.setRequestProperty("User-Agent","MDO-App-Store")
        try {
            if(conn.responseCode!=200)return null
            val raw=conn.inputStream.use{input->
                val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=262144);out.write(buffer,0,n)}
                out.toString("UTF-8")
            }
            return JSONObject(raw).takeIf{it.getInt("schema")==1&&it.getString("repo")==repo}
        } finally {conn.disconnect()}
    }

    private fun candidate(previous:Entry,manifest:JSONObject):Entry?{
        val apps=manifest.getJSONArray("apps");require(apps.length()<=100)
        for(i in 0 until apps.length()){
            val a=apps.getJSONObject(i)
            val pkg=a.getString("package");if(pkg!=previous.pkg)continue
            val code=a.getLong("code");val signer=a.getString("signer")
            if(!LiveReleasePolicy.accepts(previous.repo,previous.pkg,previous.code,previous.signer,manifest.getString("repo"),pkg,code,signer))continue
            val sha=a.getString("sha256");val bytes=a.getLong("bytes");val url=a.getString("url")
            val min=a.getInt("min");val target=a.getInt("target");val version=a.getString("version")
            require(sha.matches(Regex("[a-f0-9]{64}"))&&bytes in 1..500_000_000L&&min>=21&&target>=min&&version.isNotBlank())
            require(url.startsWith("https://github.com/mdo-video/"+previous.repo+"/releases/download/")&&url.endsWith(".apk"))
            return previous.copy(code=code,version=version,target=target,min=min,bytes=bytes,sha=sha,url=url,notes=a.optString("notes").take(3000))
        }
        return null
    }

    fun merge(central:List<Entry>,previous:List<Entry>,force:Boolean=false):List<Entry>{
        // Do not reintroduce apps removed from the central catalog, or roll back a direct update.
        val known=previous.associateBy{it.pkg}
        val base=central.map{e->
            if(e.commercialMode=="paid")e else known[e.pkg]?.takeIf{it.commercialMode!="paid"&&LiveReleasePolicy.accepts(e.repo,e.pkg,e.code,e.signer,it.repo,it.pkg,it.code,it.signer)}
                ?.copy(commercialMode=e.commercialMode,priceCents=e.priceCents,publishedAt=e.publishedAt,catalogAddedAt=e.catalogAddedAt) ?: e
        }
        val now=SystemClock.elapsedRealtime()
        if(!force&&lastProbe?.let{now-it<INTERVAL_MS}==true)return base
        lastProbe=now
        val futures=base.filter{it.commercialMode!="paid"}.map{it.repo}.distinct().associateWith{repo->pool.submit<JSONObject?>{runCatching{manifest(repo)}.getOrNull()}}
        val manifests=futures.mapValues{(_,future)->runCatching{future.get(25,TimeUnit.SECONDS)}.getOrNull()}
        return base.map{e->if(e.commercialMode=="paid")e else manifests[e.repo]?.let{runCatching{candidate(e,it)}.getOrNull()} ?: e}
    }
}
