package app.shixin.mail

private fun List<GooglePiece>.joined() = joinToString("") { it.text }
private fun List<GooglePiece>.uploads() = filter { it.translate }.joinToString("") { it.text }

fun main() {
    val longRaw = "Hello 😀 paragraph\n".repeat(5000)
    val parsed = parseBody(longRaw, false)
    check(parsed.plain == longRaw.trim())
    check(googleTextPlan("Long", parsed.plain, parsed.html).body.joined() == longRaw.trim())
    val plain = "Hello world!\n\nVisit https://example.com/a?q=你好&x=😀 or write user+tag@example.com.\n`secret()`\n```kotlin\nprintln(\"private code\")\n```\n    val x = 2\nGoodbye 😀 你好 & < > % + ? #."
    val plan = googleTextPlan("Hello user@example.com 😀", plain, null)
    check(plan.targetLanguage == "zh-CN")
    val enPlan = googleTextPlan("Hello user@example.com 😀", plain, null, "en")
    check(enPlan.targetLanguage == "en")
    val jaHtmlPlan = googleTextPlan("Subject", "", "<p>Hello</p>", "ja")
    check(jaHtmlPlan.targetLanguage == "ja")
    check(plan.body.joined() == plain) { "Plain layout was changed" }
    check(plan.subject.joined() == "Hello user@example.com 😀")
    val uploads = plan.body.uploads()
    listOf("https://", "example.com", "secret()", "private code", "val x").forEach {
        check(it !in uploads) { "Protected content was uploaded: $it" }
    }
    check("Hello world!" in uploads && "Goodbye" in uploads)
    check(plan.body.filter { it.translate }.all { it.text.isNotBlank() })

    val html = """<html><head><style>.tracking { display: none!important; }</style><script>script-secret</script></head><body>
        <h1>Welcome</h1><p>First<br>Second 😀</p><div hidden>hidden-secret</div>
        <div aria-hidden="true">aria-secret</div><span style="visibility: hidden">visibility-secret</span>
        <span style="opacity:0">opacity-secret</span><div style="height:0px">zero-secret</div>
        <div class="tracking">css-secret</div><template>template-secret</template>
        <img src="https://tracking.invalid/pixel" alt="tracking-alt"><iframe src="https://private.invalid">frame-secret</iframe>
        <p><a href="https://example.org/?q=private">Visible link</a> user@example.org</p>
        <pre>val secret = "keep me"\nreturn secret</pre><code>privateCode()</code>
        <p>Last paragraph</p></body></html>""".trimIndent()
    val htmlPlan = googleTextPlan("Subject", "untrusted fallback", html)
    val visible = htmlPlan.body.joined()
    val htmlUploads = htmlPlan.body.uploads()
    listOf("script-secret", "hidden-secret", "aria-secret", "visibility-secret", "opacity-secret", "zero-secret", "css-secret", "template-secret", "tracking", "frame-secret", "untrusted fallback").forEach {
        check(it !in visible) { "Invisible content retained: $it" }
    }
    check(visible.indexOf("Welcome") < visible.indexOf("First"))
    check("First\nSecond 😀" in visible)
    check("https://example.org/?q=private" in visible)
    check("user@example.org" in visible && "privateCode()" in visible)
    listOf("https://", "user@example.org", "privateCode()", "keep me").forEach { check(it !in htmlUploads) }
    check("Last paragraph" in htmlUploads)

    val splitInline = googleTextPlan("", "", "<p>Contact us<span>er@example</span>.com at <a href=\"/help?q=1&amp;x=2\">Help</a></p>")
    check("user@example.com" in splitInline.body.joined())
    check("example" !in splitInline.body.uploads())
    check("/help?q=1&x=2" in splitInline.body.joined())
    val openFence = "Before\n```python\nneverUpload = 123\n"
    check("neverUpload" !in googleTextPlan("", openFence, null).body.uploads())
    check(googleTextPlan("", openFence, null).body.joined() == openFence)

    val hardenedHtml = """<style>@media print { .message { display:none } }</style>
        <div class="message">Screen visible</div>
        <div style="display:/**/none">COMMENT_SECRET</div>
        <div style="opacity:.0">DECIMAL_SECRET</div>
        <div style="mso-hide:all">MSO_SECRET</div>
        <div style="position:absolute;clip:rect(0px, 0px, 0px, 0px)">CLIP_SECRET</div>
        <div style="clip-path:inset(50%)">PATH_SECRET</div>
        <details><summary>Closed summary</summary>DETAIL_SECRET</details>
        <details open><summary>Open summary</summary>Visible detail</details>
        <a href="reset?token=abc">Reset</a><a href="cid:some-part">Related</a>
        <a href="#fragment">Fragment</a><a href="//example.org/path">Link</a>
        <a href="javascript:alert(1)">Bad</a><a href="data:text/html,secret">Bad2</a>
        <a href="vbscript:msgbox(1)">Bad3</a>""".trimIndent()
    val hardened = googleTextPlan("", "", hardenedHtml)
    val hardenedText = hardened.body.joined()
    check("Screen visible" in hardenedText && "Visible detail" in hardenedText)
    check("Closed summary" in hardenedText)
    listOf("COMMENT_SECRET", "DECIMAL_SECRET", "MSO_SECRET", "CLIP_SECRET", "PATH_SECRET", "DETAIL_SECRET").forEach {
        check(it !in hardenedText && it !in hardened.body.uploads())
    }
    listOf("reset?token=abc", "cid:some-part", "#fragment", "//example.org/path").forEach {
        check(it in hardenedText && it !in hardened.body.uploads())
    }
    listOf("javascript:", "data:text", "vbscript:").forEach { check(it !in hardenedText) }
    val uncertain = listOf(
        "<style>@media (max-width:600px) { .private {display:none} }</style><p class=private>SECRET</p>",
        "<style>@supports(display:grid) { .private {display:none} }</style><p>SECRET</p>",
        "<style>@import url(https://example.org/a.css);</style><p>SECRET</p>",
        "<p style='display:var(--visibility)'>SECRET</p>",
        "<p style='transform:scale(0)'>SECRET</p>",
        "<p style='display:n\\6f ne'>SECRET</p>",
        "<link rel=stylesheet href='https://example.org/a.css'><p>SECRET</p>"
    )
    uncertain.forEach { sample ->
        val best = googleTextPlan("Subject", "", sample)
        check("SECRET" in best.body.uploads()) { "Best-effort translation should still translate visible text" }
    }
    check("Visible" in googleTextPlan("", "", "<style media=print>p{display:none}</style><p>Visible</p>").body.joined())

    val long = ("A sentence. Another sentence 😀 你好!\n\n".repeat(250)) + "长".repeat(3000) + "😀".repeat(1000) + " +?&%#~"
    for (budget in listOf(12, 50, 179, 1800)) {
        val chunks = googleSplitText(long, budget)
        check(chunks.joinToString("") == long)
        check(chunks.all { googleEncodedLength(it) <= budget })
        check(chunks.all { java.net.URLEncoder.encode(it, "UTF-8").length <= budget })
        check(chunks.none { it.lastOrNull()?.isHighSurrogate() == true || it.firstOrNull()?.isLowSurrogate() == true })
    }
    check(googleSplitText("").isEmpty())
    val whitespace = "\n \t\n"
    check(googleTextPlan("", whitespace, null).body.uploads().isEmpty())
    check(googleTextPlan("", whitespace, null).body.joined() == whitespace)

    // HTML plans keep source TextNode slices for in-place write-back.
    val mapped = googleTextPlan("Subject", "", "<p>Hello <b>world</b></p><p>Hidden <span hidden>secret</span></p>")
    val mappedCount = requireNotNull(mapped.nodeCount)
    check(mappedCount > 0)
    for (piece in mapped.body) {
        if (piece.slices.isEmpty()) continue
        check(piece.slices.all { it.node in 0 until mappedCount && it.start >= 0 && it.end > it.start })
        check(piece.slices.sumOf { it.end - it.start } == piece.text.length)
    }
    val inlineMapped = mapped.body.single { it.translate && "Hello" in it.text }
    check(inlineMapped.text == "Hello world" && inlineMapped.slices.size == 2)
    check(mapped.body.none { "secret" in it.text })

    // Zero font-size on layout containers (Patreon-style) must not hide children that reset it.
    val zeroFontHtml = "<table><tr><td style=\"direction:ltr;font-size:0px;padding:0\">" +
        "<div style=\"font-size:18px\"><p>Visible body</p></div></td></tr></table>" +
        "<p style=\"font-size:0px\">Zero-size leaf</p><span style=\"font-size:0\">Tiny leaf</span>"
    val zeroFontPlan = googleTextPlan("", "", zeroFontHtml)
    check("Visible body" in zeroFontPlan.body.uploads())
    check("Visible body" in zeroFontPlan.body.joined())
    check("Zero-size leaf" !in zeroFontPlan.body.joined())
    check("Tiny leaf" !in zeroFontPlan.body.joined())
    val plainMapped = googleTextPlan("", "Hello", null)
    check(plainMapped.nodeCount == null && plainMapped.body.all { it.slices.isEmpty() })
    println("Google text planning: safe HTML, literal addresses/code, Unicode, lossless encoded-budget chunks, node slices OK")
}
