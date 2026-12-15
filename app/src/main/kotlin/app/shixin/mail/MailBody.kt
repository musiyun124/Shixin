package app.shixin.mail
import org.jsoup.Jsoup
import org.jsoup.safety.Safelist
import org.jsoup.nodes.Document

// null: old text cache; empty: no HTML alternative
internal data class MailBody(val plain:String,val html:String?)
internal fun Letter.cached()=body?.let{MailBody(it,html)}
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
private val allowed=Safelist.basic().addTags("div","span","table","thead","tbody","tfoot","tr","td","th","caption","h1","h2","h3","h4","h5","h6","hr","center","del","u","small","section","article","font","address","header","footer","main","figure","figcaption","colgroup","col","sup","sub").addAttributes(":all","style","align","dir").addAttributes("td","colspan","rowspan","bgcolor").removeProtocols("a","href","ftp","mailto").addProtocols("a","href","https","http").addTags("img").addAttributes("font","face","size","color").addAttributes("img","alt","width","height").addAttributes(":all","data-sx","data-sx-mobile","valign","width","height","cellspacing","cellpadding","bgcolor")
private val prop=Regex("(padding-(top|bottom|left|right)|margin-(top|bottom|left|right)|border-(top|bottom|left|right|color|style|width|spacing)|background|letter-spacing|font-family|font|word-break|white-space|text-indent|table-layout|box-sizing|display|width|height|max-width|min-height|vertical-align|background-size|background-position|background-repeat|margin|border-collapse|box-shadow|color|background-color|text-align|font-weight|font-style|font-size|line-height|padding|border-radius|border|text-decoration)")
private val safe=Regex("[a-zA-Z0-9 #.,%()-]{1,60}")
internal fun parseBody(raw:String,isHtml:Boolean,inline:(String)->String?={null}):MailBody{
 if(!isHtml)return MailBody(raw.trim().take(64000),"")
 val doc=Jsoup.parse(raw);doc.outputSettings().prettyPrint(false)
 applySheet(doc)
 val body=doc.body();val wrapper=org.jsoup.nodes.Element("div")
 for(k in listOf("style","background","bgcolor","align","dir","data-sx-mobile"))if(body.hasAttr(k)){wrapper.attr(k,body.attr(k));body.removeAttr(k)}
 wrapper.appendChildren(body.childNodes().toList());body.appendChild(wrapper)
 doc.select("script,style,iframe,object,svg,form,template").remove()
 retainPictures(doc,inline)
 val plain=doc.body().clone().also{b->b.select("img[alt]").forEach{it.before(org.jsoup.nodes.TextNode(it.attr("alt").take(150)))}}.wholeText().trim().take(64000)
 doc.select("[style]").forEach{el->
  val css=el.attr("style").split(';').mapNotNull{entry->
   val k=entry.substringBefore(':').trim().lowercase();val v=entry.substringAfter(':',"").trim().removeSuffix("!important").trim().replace("\"","").replace("'","")
   layoutStyle(k,v)?.let { return@mapNotNull it }
   if(k=="background" && v.contains("url(",true))return@mapNotNull backgroundParts(entry.substringAfter(':'))
   if(k in listOf("background","background-image") && v.matches(Regex("[a-zA-Z0-9 #.,%()-]{1,240}")) && v.startsWith("linear-gradient(") && !v.contains("url",true))return@mapNotNull "background-image:$v"
   if(prop.matches(k)&&safe.matches(v)&&(!v.contains('(')||v.matches(Regex("rgba?[(][0-9,. %]+[)]"))))"$k:$v" else null
  };el.attr("style",css.joinToString(";"))
 }
 val html=Jsoup.clean(doc.body().html(),"",allowed,Document.OutputSettings().prettyPrint(false))
 return MailBody(plain,MAIL_HTML_VERSION+if(html.toByteArray().size<=780000)html else Jsoup.clean(doc.body().html(),Safelist.basic()).take(300000))
}
