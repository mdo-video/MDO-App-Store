package it.mdovideo.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream

/** Bounded JPEGs provided through file descriptors, never large Binder payloads or file paths. */
internal object VisionInput {
    private const val MAX_FILE=3_000_000
    private const val MAX_TOTAL=12_000_000
    @Suppress("DEPRECATION")
    fun read(extras:Bundle?):List<ByteArray>{
        val files=extras?.getParcelableArrayList<ParcelFileDescriptor>("images").orEmpty()
        try{
            require(files.size in 1..6){"Seleziona da una a sei immagini."}
            var total=0
            return files.map{fd->
                require(fd.statSize in 3L..MAX_FILE.toLong()){"Foto troppo grande o non valida."}
                val raw=ParcelFileDescriptor.AutoCloseInputStream(fd).use{input->
                    val out=ByteArrayOutputStream();val buffer=ByteArray(8192)
                    while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=MAX_FILE){"Foto troppo grande."};out.write(buffer,0,n)}
                    out.toByteArray()
                }
                total+=raw.size;require(total<=MAX_TOTAL){"Totale delle foto troppo grande."}
                require(raw.size>=3&&(raw[0].toInt() and 255)==255&&(raw[1].toInt() and 255)==216&&(raw[2].toInt() and 255)==255){"Formato foto non supportato."}
                val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                BitmapFactory.decodeByteArray(raw,0,raw.size,opts)
                require(opts.outWidth in 1..10000&&opts.outHeight in 1..10000){"Dimensioni foto non valide."}
                var sample=1
                while(maxOf(opts.outWidth,opts.outHeight)/sample>2000)sample*=2
                val bitmap=BitmapFactory.decodeByteArray(raw,0,raw.size,BitmapFactory.Options().apply{inSampleSize=sample})?:error("Foto non leggibile.")
                try{ByteArrayOutputStream().use{out->check(bitmap.compress(Bitmap.CompressFormat.JPEG,88,out));out.toByteArray()}}
                finally{bitmap.recycle()}
            }
        }finally{files.forEach{runCatching{it.close()}}}
    }
}
