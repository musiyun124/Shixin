package app.shixin.mail

import org.jsoup.Jsoup

fun main() {
    // The sender's <style>, class and id must survive so the WebView renders the original design.
    val sample = """<style>
        .cover { width: 750px; position: relative; background: #fff6ca url('https://example.org/banner.png') center top / 100% auto no-repeat; }
        .cover > .message { position: absolute; top: 180px; left: 70px; color: red; transform: translateY(-10%); }
        @media (max-width: 600px) { .message { padding: 0 30px !important; } }
        </style><div class='cover' id='main'><span class='message' style='top:200px'>会员已开通</span><a href='https://example.org/info'>详情</a></div>"""
    val result = parseBody(sample, true)
    check("会员已开通" in result.plain)
    check(result.html!!.startsWith(MAIL_HTML_VERSION))
    val html = result.html!!
    check("class=\"cover\"" in html && "id=\"main\"" in html && "class=\"message\"" in html) { html }
    check(".cover" in html && "@media (max-width: 600px)" in html && "padding: 0 30px !important" in html) { html }
    check("position: absolute" in html && "transform: translateY(-10%)" in html) { html }
    check("https://example.org/banner.png" in html && "https://example.org/info" in html) { html }
    // Dangerous markup and script URLs are still removed.
    val unsafe = parseBody("""<p onclick="evil()">正文<script>alert(1)</script><iframe src="https://x"></iframe>
        <a href="javascript:alert(1)">链接</a><img src="https://example.org/a.png" onerror="x()"><form><input></form></p>""", true)
    val safe = unsafe.html!!
    check("正文" in safe && "链接" in safe && "script" !in safe && "iframe" !in safe && "form" !in safe && "input" !in safe)
    check("onclick" !in safe && "onerror" !in safe && "javascript:" !in safe)
    check("data-sx" in safe && "https://example.org/a.png" in safe)
    // @import is stripped from styles.
    val imported = parseBody("<style>@import url('https://evil.example/x.css');.a{color:red}</style><p class='a'>文字</p>", true)
    check("@import" !in imported.html!! && ".a{color:red}" in imported.html!!)
    check(needsMailLayout("<!--sx3--><div>old</div>") && needsMailLayout("<!--sx5--><div>old</div>"))
    check(!needsMailLayout("<!--sx6--><div>new</div>") && !needsMailLayout("") && needsMailLayout(null))
    // Version-only or content-free HTML caches must be re-downloaded instead of staying blank.
    check(needsMailLayout("<!--sx6-->"))
    check(needsMailLayout("<!--sx6-->  \n\t"))
    check(!needsMailLayout("   "))
    check(!hasRenderableMailHtml("<!--sx6-->"))
    check(!hasRenderableMailHtml("   \n"))
    check(!hasRenderableMailHtml("<style>.a{color:red}</style>"))
    check(!hasRenderableMailHtml("<script>alert(1)</script>"))
    check(!hasRenderableMailHtml("<!--comment--><style>.x{}</style><script>x()</script>   "))
    check(hasRenderableMailHtml("<p>Hello</p><p>Code: 123456</p>"))
    check(hasRenderableMailHtml("<img src=\"data:image/png;base64,AAAA\">"))
    check(hasRenderableMailHtml("<table style=\"background-image:url('https://example.org/bg.png')\"><tr><td></td></tr></table>"))
    check(hasRenderableMailHtml("<div data-sx=\"https://example.org/a.png\"></div>"))
    check(hasRenderableMailHtml("<hr>"))
    val blankBody = parseBody("   \n", true)
    check(blankBody.html == MAIL_HTML_VERSION && needsMailLayout(blankBody.html))
    check(parseBody("正文", false) == MailBody("正文", ""))
    // QQ single-part 7bit HTML verification mail must parse as a real body.
    val codeHtml = "<p>Your verification code is: <strong>123456</strong></p><p>This code will expire in 10 minutes.</p>"
    val code = parseBody(codeHtml, true)
    check(code.plain.isNotBlank() && "123456" in code.plain) { code.plain }
    check(code.html!!.startsWith(MAIL_HTML_VERSION)) { code.html!! }
    check(hasRenderableMailHtml(code.html)) { code.html!! }
    check(!needsMailLayout(code.html)) { code.html!! }
    // Blank or version-only caches must not be reused as valid bodies.
    fun letter(body: String?, html: String?) = Letter(1L, "sender@example.org", "subject", 0L, true, false, body = body, slot = 0, html = html)
    check(letter("", MAIL_HTML_VERSION).cached() == null)
    check(letter("", "<!--sx5-->").cached() == null)
    check(letter("", "   ").cached() == null)
    check(letter(null, MAIL_HTML_VERSION).cached() == null)
    check(letter(null, "<p>Hi</p>").cached() == null)
    // Valid caches: plain text, blank body with renderable HTML, and image-only HTML.
    check(letter("正文", "").cached() == MailBody("正文", ""))
    check(letter("", "<p>正文</p>").cached() == MailBody("", "<p>正文</p>"))
    check(letter("  ", "<img src=\"data:image/png;base64,AAAA\">").cached() != null)
    check(letter("", "<table style=\"background-image:url('https://example.org/bg.png')\"><tr><td></td></tr></table>").cached() != null)
    // Pictures are still marked for download/CID inline.
    val image = parseBody("<div style='position:relative'><img width='640' src='cid:img'><div style='position:absolute;top:12%;left:8%'>文字</div></div>", true) { "data:image/png;base64,AAAA" }
    check("data-sx=\"data:image/png;base64,AAAA\"" in image.html!! && "position:absolute" in image.html!!)
    // Fixed-width desktop templates are rendered at their layout width through the viewport.
    val fixed = Jsoup.parseBodyFragment("<table width='600'><tr><td>普通文字</td></tr></table>")
    check(mailDesignWidth(fixed) == 600)
    val styled = Jsoup.parseBodyFragment("<div style='width:520px'>内容</div>")
    check(mailDesignWidth(styled) == 520)
    val fluid = Jsoup.parseBodyFragment("<table width='100%'><tr><td>流式</td></tr></table>")
    check(mailDesignWidth(fluid) == null)
    val responsive = Jsoup.parseBodyFragment("<style>@media (max-width:600px){.shell{width:100%}}</style><table class='shell' width='600'><tr><td>响应式</td></tr></table>")
    check(mailDesignWidth(responsive) == null)
    val tiny = Jsoup.parseBodyFragment("<img width='1' height='1' src='https://example.org/p.gif'>")
    check(mailDesignWidth(tiny) == null)
    println("Mail layout checks passed (original styles preserved, unsafe markup stripped, fixed width detected)")
}
