package app.shixin.mail

import org.jsoup.nodes.Document
import java.util.Base64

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
