package app.shixin.mail
import org.jsoup.Jsoup
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*

private fun downloadPicture(src:String,limit:Int,hops:Int=0):String?{
 if(hops>4)return null
 val uri=URI(src.replace(" ","%20"));require(uri.scheme.equals("https",true)&&uri.userInfo==null&&uri.port in listOf(-1,443))
 val host=requireNotNull(uri.host);require('.' in host && host.last().isLetter())
 require(java.net.InetAddress.getAllByName(host).all{!it.isLoopbackAddress&&!it.isLinkLocalAddress&&!it.isSiteLocalAddress&&!it.isAnyLocalAddress&&!it.isMulticastAddress && (it.address.size!=16 || (it.address[0].toInt() and 254) !=252)})
 val c=uri.toURL().openConnection() as HttpsURLConnection
 try{c.instanceFollowRedirects=false;c.connectTimeout=6000;c.readTimeout=8000;c.useCaches=false
 c.setRequestProperty("User-Agent",MOBILE_UA)
 c.setRequestProperty("Accept","image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
 c.setRequestProperty("Accept-Language","zh-CN,zh;q=0.9,en;q=0.8")
 if(c.responseCode in setOf(301,302,303,307,308)){
  val location=c.getHeaderField("Location")?:return null
  c.disconnect();return downloadPicture(uri.resolve(location).toString(),limit,hops+1)
 }
 if(c.responseCode!=200||c.contentLengthLong>limit)return null
 val data=c.inputStream.use{it.readCapped(limit)}
 val opts=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
 android.graphics.BitmapFactory.decodeByteArray(data,0,data.size,opts)
 if(opts.outWidth<2||opts.outHeight<2||opts.outWidth.toLong()*opts.outHeight>12000000)return null
 return raster(data)
 }finally{c.disconnect()}
}
internal data class RenderedMail(val content:String, val missing:Int, val designWidth:Int?)
internal suspend fun pictures(html:String,remote:Boolean):RenderedMail = withContext(Dispatchers.IO){
 val doc=Jsoup.parseBodyFragment(html);doc.outputSettings().prettyPrint(false)
 val designWidth=mailDesignWidth(doc)
 val refs=doc.select("[data-sx]").groupBy{it.attr("data-sx")}
 val files=mutableMapOf<String,String?>()
 var room=14_000_000
 if(remote){
  val urls=refs.keys.filter{it.startsWith("https://",true)}.take(48)
  for(batch in urls.chunked(4)){
   ensureActive();if(room<64)break
   val cap=minOf(4_000_000,room*3/4)
   val downloads=batch.map{url->async{url to runCatching{downloadPicture(url,cap)}.getOrNull()}}
   for((url,data) in downloads.awaitAll())if(data!=null&&data.length<=room){files[url]=data;room-=data.length}
  }
 }
 var missing=0;var budget=16_000_000
 for((ref,els) in refs){
  val data=if(ref.startsWith("data:image/"))ref else files[ref]
  for(el in els){
   el.removeAttr("data-sx")
   if(data==null||data.length>budget){missing++;continue};budget-=data.length
   if(el.tagName()=="img")el.attr("src",data) else {
    val css=el.attr("style")
    val fit=if(css.contains("background-size",true))"" else ";background-size:100% 100%"
    val repeat=if(css.contains("background-repeat",true))"" else ";background-repeat:no-repeat"
    el.attr("style","$css;background-image:url('$data')$fit$repeat")
   }
  }
 }
 RenderedMail(doc.body().html(),missing,designWidth)
}
