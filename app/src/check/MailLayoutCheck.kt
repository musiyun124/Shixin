package app.shixin.mail

import org.jsoup.Jsoup

fun main() {
    val sample = """<style>
        /* synthetic membership artwork */
        .cover { position: relative; width: 750px; height: 1400px; }
        .cover > .message { position: absolute; top: 180px; left: 70px; color: red; transform: translateY(-10%); }
        .message { color: blue; }
        @media (min-width: 1300px) { .message { display: none; } }
        </style><div class='cover' style="background: #fff6ca url('https://example.org/banner.png') center top / 100% auto no-repeat">
        <span class='message' style='top:200px'>会员已开通</span><a href='https://example.org/info'>详情</a></div>"""
    val result = parseBody(sample,true)
    check("会员已开通" in result.plain && !needsMailLayout(result.html))
    check(needsMailLayout("<!--sx3--><div>old</div>") && !needsMailLayout(""))
    val doc = Jsoup.parseBodyFragment(requireNotNull(result.html))
    val cover = doc.selectFirst("[data-sx]")!!
    val css = cover.attr("style")
    check("position:relative" in css && "background-size:100% auto" in css && "background-position:center top" in css && "background-repeat:no-repeat" in css && "url(" !in css) { css }
    check(cover.attr("data-sx") == "https://example.org/banner.png")
    val message = doc.selectFirst("span")!!.attr("style")
    check("position:absolute" in message && "left:70px" in message && "transform:translatey(-10%)" in message) { message }
    check(message.lastIndexOf("top:200px") > message.indexOf("top:180px") && message.lastIndexOf("color:red") > message.indexOf("color:blue") && "display:none" !in message) { message }
    check(doc.selectFirst("a")!!.attr("href") == "https://example.org/info")
    check(artworkWidth(doc) == 750)
    check("zoom:0.5;" in artworkStyle(750,375f) && "zoom:1.0;" in artworkStyle(750,900f))
    val simple = parseBody("<table width='600'><tr><td>普通文字</td></tr></table>",true)
    check(artworkWidth(Jsoup.parseBodyFragment(simple.html!!)) == null)
    check(parseBody("正文", false) == MailBody("正文", ""))
    val image = parseBody("<div style='position:relative'><img width='640' src='cid:img'><div style='position:absolute;top:12%;left:8%'>文字</div></div>",true) { "data:image/png;base64,AAAA" }
    check(artworkWidth(Jsoup.parseBodyFragment(image.html!!)) == 640)
    check(layoutStyle("position","fixed") == null && layoutStyle("top","auto") == "top:auto")
    check(needsMailLayout("<!--sx4-->cached"))
    val notice = """<style>.shell {width:600px}
        @media only screen and (max-width: 600px) {
            .shell {width:100% !important}
            td.copy {padding: 0 30px !important; background: url(ignored); white-space: normal}
        }
        @media (min-width: 700px) { .copy { padding: 0 90px } }
        </style><table class='shell'><tr><td class='copy' width='520' style='padding:0'>${"通知正文".repeat(24)}</td></tr></table>"""
    val mail = parseBody(notice,true).html!!
    val flow = Jsoup.parseBodyFragment(mail)
    check("600:padding:0 30px" in mail && "90px" !in mail && "ignored" !in mail) { mail }
    prepareFlow(flow)
    check(flow.selectFirst("table[data-sx-fit]") != null && flow.selectFirst("td[data-sx-wide][data-sx-rule]") != null)
    check("padding:0 30px!important" in flow.body().html()) { flow.body().html() }
    val legacy = Jsoup.parseBodyFragment("<table width='100%'><tr><td><div style='width:520px'>${"正文".repeat(40)}</div></td></tr></table>")
    prepareFlow(legacy)
    check(legacy.selectFirst("td[data-sx-gutter] div[data-sx-wide]") != null)
    check(mobileDeclarations("padding:0 20px; width:100%; display:none;color:red") == "padding:0 20px;width:100%")
    check(mobileLimit("@media (min-width:480px)") == null)
    val card = """<style>@media screen and (max-width:600px){.copy{padding:12px 0!important}}</style>
        <table width='100%' bgcolor='#eeeeee'><tr><td style='padding:10px'>
        <table width='600' bgcolor='#fff'><tr><td style='padding:40px'><img src='https://example.org/logo.png'></td></tr>
        <tr><td class='copy'>您好！</td></tr><tr><td><b>具体有哪些变化？</b></td></tr>
        <tr><td><ul><li>第一项</li><li>第二项</li></ul></td></tr>
        <tr><td><table width='100%'><tr><td>嵌套说明</td></tr></table></td></tr>
        <tr><td style='padding:0 28px'>保留原间距</td></tr>
        <tr><td align='center'>居中页脚</td></tr></table></td></tr></table>"""
    val parsed = Jsoup.parseBodyFragment(parseBody(card,true).html!!)
    prepareFlow(parsed)
    val inset = parsed.select("[data-sx-gutter]")
    check(inset.map { it.text() } == listOf("您好！", "具体有哪些变化？", "第一项 第二项", "嵌套说明")) { parsed.body().html() }
    check(parsed.select("[data-sx-gutter] [data-sx-gutter]").isEmpty())
    check("padding:12px var(--sx-inset) 12px var(--sx-inset)" in parsed.body().html())
    val columns = Jsoup.parseBodyFragment("<table width='100%'><tr><td>日期</td><td>金额</td></tr></table>")
    prepareFlow(columns)
    check(columns.select("[data-sx-gutter]").isEmpty())
    val lists = Jsoup.parseBodyFragment(parseBody("""<table width='600' bgcolor='white'>
        <tr><td width='30'><span>&bull;</span></td><td>分列项目<a href='https://example.org'>了解详情</a></td></tr>
        <tr><td>•</td><td style='padding:0 28px 0 0'>原有右侧间距</td></tr>
        <tr><td>日期</td><td>费用</td></tr><tr><td>1</td><td>价格</td></tr>
        <tr><td colspan='2' style='padding-left:30px'><ul><li>仅左侧间距</li></ul></td></tr>
        <tr><td colspan='2' style='padding:0 24px'><table width='100%'><tr><td>•</td><td>嵌套项目</td></tr></table></td></tr>
        <tr><td colspan='2'><ol><li>数字列表</li></ol></td></tr></table>""",true).html!!)
    prepareFlow(lists)
    check(lists.select("[data-sx-list-end]").map { it.text() } == listOf("分列项目了解详情", "仅左侧间距")) { lists.body().html() }
    check(lists.select("[data-sx-gutter] [data-sx-list-end]").isEmpty())
    println("Mail layout checks passed")
}
