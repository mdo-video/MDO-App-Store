package it.mdovideo.store

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val BASE="https://raw.githubusercontent.com/mdo-video/MDO-App-Store/main/screenshots/"

private fun load(url:String):ImageBitmap? = runCatching{
    val c=URL(url).openConnection() as HttpURLConnection
    c.connectTimeout=8000; c.readTimeout=8000
    c.useCaches=false
    c.setRequestProperty("Cache-Control","no-cache")
    try{
        if(c.responseCode!=200) return@runCatching null
        val bytes=c.inputStream.use{it.readBytes()}
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        var sample=1
        while(bounds.outHeight/sample>1400) sample*=2
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample})?.asImageBitmap()
    } finally { c.disconnect() }
}.getOrNull()

// screenshots/<nome app>/1.jpg, 2.jpg, 3.jpg nella repo dello store
@Composable internal fun Screenshots(name:String){
    key(name){
        val images by produceState(emptyList<ImageBitmap>()){
            // Revalidate the presentation images each time the app sheet is opened.
            val revision=System.currentTimeMillis()
            for(i in 1..6){
                val image=withContext(Dispatchers.IO){load(BASE+Uri.encode(name)+"/"+i+".jpg?rev="+revision)} ?: break
                value=value+image
            }
        }
        if(images.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(10.dp)){
            images.forEach{Image(it,"Schermata di "+name,Modifier.height(300.dp).clip(RoundedCornerShape(16.dp)),contentScale=ContentScale.FillHeight)}
        }
    }
}
