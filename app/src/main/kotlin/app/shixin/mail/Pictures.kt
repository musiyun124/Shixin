package app.shixin.mail
import org.jsoup.nodes.Document
import org.jsoup.Jsoup
import java.util.Base64
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.*

internal fun applySheet(doc:Document){
 var left=400
 for(sheet in doc.select("style"))for(r in Regex("([^{}]+)\\{([^{}]*)}").findAll(sheet.data().take(48000))){
  val css=r.groupValues[2].trim().removeSuffix(";")
  if(css.length>1800)continue
  for(sel in r.groupValues[1].split(',')){
   if(--left<0)return
   if(!sel.trim().matches(Regex("[.#]?[a-zA-Z0-9_-]{1,60}")))continue
   for(el in doc.select(sel.trim())){
    if(--left<0)return
    el.attr("style",css+";"+el.attr("style"))
   }
  }
 }
}
internal fun raster(bytes:ByteArray):String?{
 if(bytes.size !in 4..3000000)return null
 val type=when{
 bytes[0]==(-1).toByte() && bytes[1]==(-40).toByte()->"jpeg"
 bytes[0]==(-119).toByte() && String(bytes,1,3)=="PNG"->"png"
 String(bytes,0,3)=="GIF"->"gif"
 bytes.size>=12 && String(bytes,8,4)=="WEBP"->"webp"
 else->return null}
 return "data:image/$type;base64,"+Base64.getEncoder().encodeToString(bytes)
}
internal fun retainPictures(doc:Document,inline:(String)->String?){
 var room=520000;var count=0
 val url=Regex("""(?i)background(?:-image)?\s*:[^;]*?url\(\s*['"]?([^'"\s)]+)""")
 for(el in doc.allElements){
  el.removeAttr("data-sx")
  val img=el.tagName()=="img"
  val src=(if(img)el.attr("src").ifBlank{el.attr("data-src")} else el.attr("background").ifBlank{url.find(el.attr("style"))?.groupValues?.get(1).orEmpty()}).trim()
  if(src.isEmpty()||++count>60)continue
  if(img && listOf("height","width").any{el.attr(it).toIntOrNull() in 0..1})continue
  val ref=when{
    src.startsWith("cid:",true)&&room>0->runCatching{inline(src.drop(4).trim('<','>'))}.getOrNull()
    src.startsWith("data:image/",true)&&src.length<=room->runCatching{raster(Base64.getDecoder().decode(src.substringAfter("base64,")))}.getOrNull()
    src.startsWith("http://",true)&&src.length<4096->"https:"+src.substringAfter(":")
    src.startsWith("https://",true)&&src.length<4096->src
    src.startsWith("//")&&src.length<4096->"https:$src"
    else->null
  }?:continue
  if(ref.startsWith("data:")){if(ref.length>room)continue;room-=ref.length}
  el.attr("data-sx",ref)
 }
}
private fun downloadPicture(src:String,limit:Int,hops:Int=0):String?{
 if(hops>4)return null
 val uri=URI(src.replace(" ","%20"));require(uri.scheme.equals("https",true)&&uri.userInfo==null&&uri.port in listOf(-1,443))
 val host=requireNotNull(uri.host);require('.' in host && host.last().isLetter())
 require(java.net.InetAddress.getAllByName(host).all{!it.isLoopbackAddress&&!it.isLinkLocalAddress&&!it.isSiteLocalAddress&&!it.isAnyLocalAddress&&!it.isMulticastAddress && (it.address.size!=16 || (it.address[0].toInt() and 254) !=252)})
 val c=uri.toURL().openConnection() as HttpsURLConnection
 try{c.instanceFollowRedirects=false;c.connectTimeout=6000;c.readTimeout=8000;c.useCaches=false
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
internal suspend fun pictures(html:String,remote:Boolean):Pair<String,Int> = withContext(Dispatchers.IO){
 val doc=Jsoup.parseBodyFragment(html);doc.outputSettings().prettyPrint(false)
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
 doc.body().html() to missing
}
