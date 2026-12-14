package app.shixin.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.TextNode
import java.net.URI

internal fun aiEndpoint(raw:String):URI {
    val base=URI(raw.trim().trimEnd('/'))
    val local=base.scheme.equals("http",true) && base.host?.lowercase() in setOf("127.0.0.1","localhost")
    require((base.scheme.equals("https",true) || local) && !base.host.isNullOrBlank() && base.userInfo==null &&
        base.fragment==null && base.rawQuery==null && !base.isOpaque && base.port in -1..65535 && base.port!=0)
    require(!base.path.endsWith("/chat/completions"))
    return URI(base.toASCIIString()+"/chat/completions")
}

// URLs, addresses and common numeric codes stay local, not in the translation prompt.
private val privateText=Regex("""(?i)https?://[^\s<>"']+|[a-z0-9.!#$%&'*+/=?^_`{|}~-]{1,128}@[a-z0-9.-]{1,253}|(?<![0-9])[0-9]{4,}(?![0-9])""")
private val marker=Regex("""⟦SX[0-9]+⟧""")
internal fun redactForWeb(text:String) = privateText.replace(text,"[…]")
internal class TextPlan private constructor(
    val originals:List<String>,private val sourceHtml:String?,private val nodeIndices:List<Int>
) {
    companion object {
        private fun nodes(root:org.jsoup.nodes.Element) = root.getAllElements().flatMap{ it.textNodes() }
        fun make(plain:String,html:String?):TextPlan {
            if(!html.isNullOrBlank()){
                val body=Jsoup.parseBodyFragment(html).body()
                val all=nodes(body)
                val indices=all.indices.filter { index->
                    val node=all[index];val t=node.wholeText
                    t.isNotBlank() && t.length<=2400 && node.parent()?.nodeName() !in listOf("pre","code","style","script")
                }
                // Large or unusually fragmented HTML falls back to paragraph translation, never truncation.
                if(indices.isNotEmpty() && indices.size<=450 && all.none{it.wholeText.length>2400}){
                    return TextPlan(indices.map { all[it].wholeText },html,indices)
                }
            }
            val parts=mutableListOf<String>()
            for(line in plain.replace("\r\n","\n").split('\n')){
                var start=0
                while(line.length-start>2400){
                    var end=start+2400
                    val space=line.lastIndexOf(' ',end-1)
                    if(space>start+1600)end=space+1
                    if(line[end-1].isHighSurrogate())end--
                    parts.add(line.substring(start,end));start=end
                }
                parts.add(line.substring(start))
            }
            return TextPlan(parts,null, emptyList())
        }
    }
    private val substitutions=mutableListOf<String>()
    val masked=originals.map { s ->
        privateText.replace(s){m -> substitutions.add(m.value);"⟦SX${substitutions.lastIndex}⟧"}
    }
    val rich get()=sourceHtml!=null
    fun batches():List<List<Int>> {
        val batches=mutableListOf<List<Int>>();val group=mutableListOf<Int>();var count=0
        masked.forEachIndexed { i,line ->
            if(line.isBlank() || !marker.replace(line,"").any{it.isLetter()})return@forEachIndexed
            if(group.isNotEmpty() && (count+line.length>3200 || group.size>=30)){
                batches.add(group.toList());group.clear();count=0
            }
            count+=line.length;group.add(i)
        }
        if(group.isNotEmpty())batches.add(group.toList())
        return batches
    }
    fun restore(i:Int,reply:String):String {
        require(reply.isNotBlank() && reply.length<=12000)
        fun keys(s:String)=marker.findAll(s).map{it.value}.sorted().toList()
        require(keys(masked[i])==keys(reply))
        return marker.replace(reply){m -> substitutions[m.value.removePrefix("⟦SX").removeSuffix("⟧").toInt()] }
    }
    fun plain(values:List<String>,dual:Boolean):String {
        require(values.size==originals.size)
        return values.indices.joinToString("\n"){i->
            if(dual && originals[i].trim()!=values[i].trim())originals[i]+"\n"+values[i]+"\n" else values[i]
        }
    }
    fun styled(values:List<String>,dual:Boolean):String? {
        require(values.size==originals.size)
        val doc=Jsoup.parseBodyFragment(sourceHtml?:return null)
        doc.outputSettings().prettyPrint(false)
        val all=nodes(doc.body())
        for((i,j) in nodeIndices.withIndex()){
            val node=all[j]; val old=node.wholeText
            if(values[i].trim()==old.trim())continue
            val text=old.takeWhile{it.isWhitespace()}+values[i].trim()+old.takeLastWhile{it.isWhitespace()}
            // Untrusted model output is a text node, never HTML, a URL or an attribute.
            if(dual){val br=org.jsoup.nodes.Element("br");node.after(br);br.after(TextNode(text))}
            else node.text(text)
        }
        return doc.body().html()
    }
}
