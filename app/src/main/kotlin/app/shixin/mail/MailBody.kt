package app.shixin.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

// null: old text cache; empty: no HTML alternative
internal data class MailBody(val plain:String,val html:String?)
internal fun Letter.cached()=body?.takeIf{it.isNotBlank() || hasRenderableMailHtml(html)}?.let{MailBody(it,html)}
internal fun preferHtml(n:Int,alternative:Boolean,part:(Int)->MailBody?):MailBody?{
 var first:MailBody?=null
 for(i in 0 until n){
  val b=runCatching{part(i)}.getOrNull()?:continue
  if(!b.html.isNullOrEmpty())return b
  if(b.plain.isNotBlank()&&first==null)first=b
  if(!alternative&&first!=null)return first
 }
 return first
}

private val unsafeTags = "script,iframe,object,embed,applet,form,template,base,link,meta,frame,frameset,svg,math,audio,video,canvas"
private fun dangerousUrl(value:String):Boolean {
    val v=value.trim().lowercase().filterNot{it.code<=32}
    return v.startsWith("javascript:")||v.startsWith("vbscript:")||v.startsWith("data:text/html")||v.startsWith("file:")
}

// Keep the sender's original HTML, <style>, class and id so the WebView renders the
// mail the way its author wrote it. Only dangerous elements, scripts, event handlers
// and script URLs are removed; pictures are still handled by retainPictures.
internal fun parseBody(raw:String,isHtml:Boolean,inline:(String)->String?={null}):MailBody{
 if(!isHtml)return MailBody(raw.trim(),"")
 if(raw.isBlank())return MailBody("",MAIL_HTML_VERSION)
 val doc=Jsoup.parse(raw);doc.outputSettings().prettyPrint(false)
 doc.select(unsafeTags).remove()
 for(el in doc.allElements){
  for(attr in el.attributes().asList()){
   val key=attr.key
   val value=attr.value
   when{
    key.startsWith("on",true)||key.equals("srcdoc",true)->el.removeAttr(key)
    key.equals("href",true)||key.equals("xlink:href",true)->if(dangerousUrl(value))el.removeAttr(key)
    key.equals("src",true)||key.equals("data-src",true)||key.equals("background",true)||
      key.equals("action",true)||key.equals("formaction",true)->if(dangerousUrl(value))el.removeAttr(key)
   }
  }
 }
 // Remove @import so remote stylesheets are never requested; CSP also blocks them.
 for(sheet in doc.select("style")){
  val css=sheet.data()
  if(css.contains("@import",true))sheet.text(css.replace(Regex("""(?is)@import\b[^;]*;?"""),""))
 }
 // Jsoup moves <style> into <head>; keep them at the start of the body for the reader.
 val headStyles=doc.select("head style").toList()
 for(sheet in headStyles.asReversed())doc.body().prependChild(sheet)
 retainPictures(doc,inline)
 val plain=doc.body().clone().also{b->b.select("img[alt]").forEach{alt->
   val text=alt.attr("alt").take(150)
   if(!isImageAltBoilerplate(text))alt.before(org.jsoup.nodes.TextNode(text))
 }}
   .wholeText().trim()
 var html=doc.body().html()
 if(html.toByteArray().size>780000){
  doc.select("style").remove()
  html=doc.body().html()
 }
 return MailBody(plain,MAIL_HTML_VERSION+html)
}
