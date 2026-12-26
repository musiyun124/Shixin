package app.shixin.mail

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.net.URI

// Mobile browser UA for image downloads and AI requests; generic Android model on purpose.
internal const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
internal const val AI_CHAT = "chat"
internal const val AI_RESPONSES = "responses"
internal const val AI_ANTHROPIC = "anthropic"
internal val AI_PROTOCOLS = listOf(
    AI_CHAT to "OpenAI Chat Completions",
    AI_RESPONSES to "OpenAI Responses",
    AI_ANTHROPIC to "Anthropic Messages",
)
internal fun aiProtocolLabel(protocol: String) =
    AI_PROTOCOLS.firstOrNull { it.first == protocol }?.second ?: AI_PROTOCOLS[0].second

internal data class AiPreset(val id: String, val label: String, val protocol: String,
                             val base: String, val modelsUrl: String)
internal val AI_PRESETS = listOf(
    AiPreset("custom", "自定义供应商", AI_CHAT, "", ""),
    AiPreset("openai", "OpenAI", AI_CHAT, "https://api.openai.com/v1", "https://api.openai.com/v1/models"),
    AiPreset("deepseek", "DeepSeek", AI_CHAT, "https://api.deepseek.com", "https://api.deepseek.com/models"),
    AiPreset("mimo", "Xiaomi MiMo", AI_CHAT, "https://api.xiaomimimo.com/v1", "https://api.xiaomimimo.com/v1/models"),
    AiPreset("opencode_go", "OpenCode Go", AI_CHAT, "https://opencode.ai/zen/go/v1", "https://opencode.ai/zen/go/v1/models"),
)
internal fun aiPreset(id: String) = AI_PRESETS.firstOrNull { it.id == id }

private fun validatedAiUrl(raw: String): URI {
    val uri = URI(raw.trim().trimEnd('/'))
    val local = uri.scheme.equals("http", true) && uri.host?.lowercase() in setOf("127.0.0.1", "localhost")
    require((uri.scheme.equals("https", true) || local) && !uri.host.isNullOrBlank() && uri.userInfo == null &&
        uri.fragment == null && uri.rawQuery == null && !uri.isOpaque && uri.port in -1..65535 && uri.port != 0) {
        "地址需为 HTTPS（或本机 127.0.0.1／localhost HTTP），不能包含账号、查询参数或锚点"
    }
    return uri
}

private fun aiSuffix(protocol: String): String = when (protocol) {
    AI_RESPONSES -> "/responses"
    AI_ANTHROPIC -> "/messages"
    AI_CHAT -> "/chat/completions"
    else -> throw IllegalArgumentException("不支持的协议：$protocol")
}

// Base URL plus the protocol endpoint. Order bookkeeping lives in the HTTP layer.
internal fun aiEndpoint(raw: String, protocol: String = AI_CHAT): URI {
    val base = validatedAiUrl(raw)
    require(!base.path.endsWith("/chat/completions") && !base.path.endsWith("/responses") &&
        !base.path.endsWith("/messages")) { "基础 URL 不要附带 /chat/completions、/responses 或 /messages" }
    return URI(base.toASCIIString() + aiSuffix(protocol))
}

// Explicit override wins; otherwise base + /models works for all three protocols.
internal fun aiModelsEndpoint(base: String, override: String = ""): URI {
    val raw = override.trim()
    if (raw.isNotEmpty()) return validatedAiUrl(raw)
    val b = validatedAiUrl(base)
    require(!b.path.endsWith("/chat/completions") && !b.path.endsWith("/responses") &&
        !b.path.endsWith("/messages")) { "基础 URL 不要附带协议端点路径" }
    return URI(b.toASCIIString() + "/models")
}

internal data class AiHeader(val name: String, val value: String)
private val aiHeaderName = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]{1,64}$")
internal fun validAiHeaderName(name: String) = aiHeaderName.matches(name)
internal fun validAiHeaderValue(value: String) =
    value.length <= 2048 && value.none { it == '\r' || it == '\n' || (it.code < 32 && it != '\t') }

// One header per line: "Name: value". Blank lines are ignored and later duplicates win.
internal fun parseAiHeaders(raw: String): List<AiHeader> {
    if (raw.isBlank()) return emptyList()
    val result = LinkedHashMap<String, AiHeader>()
    for (line in raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
        val text = line.trim()
        if (text.isEmpty()) continue
        val colon = text.indexOf(':')
        require(colon > 0) { "自定义请求头需为每行一个 Name: value" }
        val name = text.substring(0, colon).trim()
        val value = text.substring(colon + 1).trim()
        require(validAiHeaderName(name)) { "自定义请求头名称不合法：$name" }
        require(validAiHeaderValue(value)) { "自定义请求头内容不合法：$name" }
        result[name.lowercase()] = AiHeader(name, value)
    }
    return result.values.toList()
}
internal fun cleanAiModels(models: List<String>): List<String> = models.map { it.trim() }
    .filter { it.length in 1..240 && it.none(Char::isISOControl) }.distinct()

// Keep the old default only if the new snapshot still offers it. Empty/invalid
// snapshots are failures, so callers must not change their persisted or UI list.
internal fun replaceAiModels(fetched: List<String>, preferred: String): Pair<List<String>, String> {
    val models = cleanAiModels(fetched)
    require(models.isNotEmpty()) { "服务未返回可用模型" }
    return models to (preferred.takeIf { it in models } ?: models.first())
}

// URLs, addresses and common numeric codes stay local, not in the translation prompt.
private val privateText=Regex("""(?i)https?://[^\s<>"']+|[a-z0-9.!#$%&'*+/=?^_`{|}~-]{1,128}@[a-z0-9.-]{1,253}|(?<![0-9])[0-9]{4,}(?![0-9])""")
private val marker=Regex("""⟦SX[0-9]+⟧""")
internal fun redactForWeb(text:String) = privateText.replace(text,"[…]")
private val DOM_SKIP_TAGS=setOf("style","script","noscript","template")
// Matches the WebView helper script's recursive document.body TextNode traversal.
internal fun domTextNodes(root:org.jsoup.nodes.Element):List<TextNode>{
    val out=mutableListOf<TextNode>()
    fun walk(node:org.jsoup.nodes.Node){
        for(child in node.childNodes()){
            when(child){
                is TextNode -> out+=child
                is org.jsoup.nodes.Element -> {
                    if(child.tagName().lowercase() in DOM_SKIP_TAGS)continue
                    walk(child)
                }
            }
        }
    }
    walk(root)
    return out
}
private val MAIL_ZERO_VALUE = Regex("[+-]?(?:0+(?:\\.0*)?|\\.0+)(?:px|em|rem|%|pt)?")
private val MAIL_IMPORTANT_SUFFIX = Regex("(?i)!\\s*important\\s*$")

/** Explicit hiding declarations only; never guess from a class name or a zero font-size on a layout parent. */
internal fun mailStyleExplicitlyHidden(raw: String, leaf: Boolean = false): Boolean {
    if (raw.isBlank()) return false
    val declarations = raw.split(';').mapNotNull { declaration ->
        val colon = declaration.indexOf(':')
        if (colon <= 0) null else {
            val property = declaration.substring(0, colon).trim().lowercase()
            val value = declaration.substring(colon + 1).replace(MAIL_IMPORTANT_SUFFIX, "").trim().lowercase()
            property to value
        }
    }
    fun zero(value: String) = MAIL_ZERO_VALUE.matches(value)
    return declarations.any { (property, value) ->
        when (property) {
            "display" -> value == "none"
            "visibility" -> value == "hidden" || value == "collapse"
            "content-visibility" -> value == "hidden"
            "opacity" -> zero(value)
            "mso-hide" -> value == "all"
            "width", "height", "max-width", "max-height" -> zero(value)
            // Zero font-size is a common layout wrapper (e.g. Patreon table cells); only hide a text leaf.
            "font-size" -> leaf && zero(value)
            "clip" -> value.matches(Regex("rect\\(\\s*0(?:px)?(?:[ ,]+0(?:px)?){3}\\s*\\)"))
            "clip-path" -> value.replace(" ", "") in setOf("inset(50%)", "inset(100%)")
            "left", "top", "text-indent" -> value.matches(Regex("-[1-9][0-9]{2,}(?:px|em|rem|pt)"))
            else -> false
        }
    }
}

internal fun mailNodeExplicitlyHidden(node: Node): Boolean {
    var current: Node? = node
    while (current != null) {
        if (current is Element) {
            val leaf = current.children().isEmpty()
            if (current.hasAttr("hidden") || current.attr("aria-hidden").equals("true", true) ||
                mailStyleExplicitlyHidden(current.attr("style"), leaf)) return true
            if (current.normalName() == "body") break
        }
        current = current.parent()
    }
    return false
}

internal class TextPlan private constructor(
    val originals:List<String>,private val sourceHtml:String?,private val nodeIndices:List<Int>,
    val domNodeCount:Int?=null,val incrementalNodeIndices:List<Int>?=null,
    val hiddenNodeIndices:Set<Int> = emptySet()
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
                    val dom=domTextNodes(body)
                    val positions=java.util.IdentityHashMap<TextNode,Int>()
                    dom.forEachIndexed{i,node->positions[node]=i}
                    val mapped=indices.map{positions[all[it]]}
                    val incremental=if(mapped.all{it!=null})mapped.map{it!!} else null
                    val hidden=indices.indices.filter { mailNodeExplicitlyHidden(all[indices[it]]) }.toSet()
                    return TextPlan(indices.map { all[it].wholeText },html,indices,dom.size,incremental,hidden)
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
            return TextPlan(parts,null, emptyList(),null,null)
        }
    }
    private val substitutions=mutableListOf<String>()
    val masked=originals.map { s ->
        privateText.replace(s){m -> substitutions.add(m.value);"⟦SX${substitutions.lastIndex}⟧"}
    }
    val rich get()=sourceHtml!=null
    val incrementalAvailable get()=rich && domNodeCount!=null && incrementalNodeIndices!=null
    fun batches():List<List<Int>> {
        val batches=mutableListOf<List<Int>>();val group=mutableListOf<Int>();var count=0
        masked.forEachIndexed { i,line ->
            if(i in hiddenNodeIndices || line.isBlank() || !marker.replace(line,"").any{it.isLetter()})return@forEachIndexed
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
            if(i in hiddenNodeIndices)continue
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
