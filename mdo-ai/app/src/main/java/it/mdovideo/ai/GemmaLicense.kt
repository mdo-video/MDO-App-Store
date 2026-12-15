package it.mdovideo.ai

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** The public redistributor supplies the unmodified model, complete license and notice. */
internal object GemmaLicense {
    private const val revision="e99e6e5c5e15889864722fb4f49fa4342e0e6157"
    private fun saved(c:Context)=File(c.filesDir,"gemma-license.txt")
    fun accepted(c:Context)=saved(c).isFile&&c.getSharedPreferences("gemma-license",Context.MODE_PRIVATE).getString("accepted",null)==revision
    fun read(c:Context):String{
        if(accepted(c))return saved(c).readText()
        var url=URL(LocalEngine.distribution+"/resolve/"+revision+"/LICENSE")
        repeat(6){
            check(url.protocol=="https"&&url.userInfo==null){"Indirizzo licenza non valido"}
            val con=url.openConnection() as HttpURLConnection
            con.instanceFollowRedirects=false;con.connectTimeout=15000;con.readTimeout=15000
            try{
                val code=con.responseCode
                if(code in listOf(301,302,303,307,308)){
                    url=URL(url,con.getHeaderField("Location")?:error("Licenza non disponibile"))
                }else{
                    check(code==200){"Licenza non disponibile. Riprova."}
                    val text=con.inputStream.use{input->
                        val out=java.io.ByteArrayOutputStream();val b=ByteArray(4096)
                        while(true){val n=input.read(b);if(n<0)break;check(out.size()+n<=100_000){"Licenza non valida"};out.write(b,0,n)}
                        out.toString("UTF-8")
                    }
                    check(text.contains("Gemma Terms of Use")&&text.contains("Prohibited Use Policy")&&text.length>5000){"Licenza non valida"}
                    return text
                }
            }finally{con.disconnect()}
        }
        error("Licenza non disponibile. Riprova.")
    }
    fun accept(c:Context,text:String){
        require(text.contains("Gemma Terms of Use")&&text.contains("Prohibited Use Policy"))
        saved(c).writeText(text)
        File(c.filesDir,"gemma-NOTICE.txt").writeText("Gemma is provided under and subject to the Gemma Terms of Use found at gemma.ai/resources/terms\n")
        check(c.getSharedPreferences("gemma-license",Context.MODE_PRIVATE).edit().putString("accepted",revision).commit())
    }
}
