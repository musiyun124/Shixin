package app.shixin.mail

import kotlinx.coroutines.runBlocking

private fun result(completed: Int, total: Int, failure: GoogleFailure? = null) = GoogleResult(
    signature = "sig", subject = "主题", body = "正文",
    completed = completed, total = total, chunks = emptyMap(), failure = failure
)

private val plan = GooglePlan(
    subject = emptyList(),
    body = listOf(GooglePiece("Hello", true, listOf(GoogleTextSlice(0, 0, 5)))),
    nodeCount = 1
)

fun main() {
    check(googleResultTerminal(null))
    check(!googleResultTerminal(result(1, 5)))
    check(googleResultTerminal(result(5, 5)))
    check(googleResultTerminal(result(2, 5, failure = GoogleFailure.RATE)))
    check(googleResultTerminal(result(0, 0)))

    // Non-terminal chunks never replace the reader HTML while a translation plan is active.
    check(!readerTranslationCommit(plan, result(1, 5)))
    check(!readerTranslationCommit(plan, result(4, 5)))
    check(readerTranslationCommit(plan, result(5, 5)))
    check(readerTranslationCommit(plan, result(2, 5, failure = GoogleFailure.RATE)))
    check(readerTranslationCommit(null, result(1, 5)))
    check(readerTranslationCommit(null, null))

    // Incremental DOM updates may apply any partial result while a plan is active.
    check(readerIncrementalCommit(plan, result(1, 5)))
    check(readerIncrementalCommit(plan, result(5, 5)))
    check(readerIncrementalCommit(plan, null))
    check(!readerIncrementalCommit(null, result(1, 5)))
    check(!readerIncrementalCommit(null, null))

    // A page computed from an older partial must never overwrite a newer terminal result.
    val partial = result(1, 5)
    val done = result(5, 5)
    check(readerResultCurrent(partial, partial))
    check(!readerResultCurrent(partial, done))
    check(readerResultCurrent(done, done))
    check(!readerResultCurrent(partial, null))

    // Viewing original before the translation finished leaves the HTML untouched (no reload).
    check(!readerContentChanged("<p>原文</p>", "<p>原文</p>"))
    check(readerContentChanged("<p>原文</p>", "<p>译文</p>"))

    // Short-page fallback height: physical px / density + 2dp buffer, clamped to 80dp..8 screens.
    check(readerFallbackHeightDp(600, 3f, 80, 1000) == 202)
    check(readerFallbackHeightDp(240, 3f, 80, 1000) == 82)
    check(readerFallbackHeightDp(30, 3f, 80, 1000) == 80)
    check(readerFallbackHeightDp(6000, 3f, 80, 1000) == 1000)
    check(readerFallbackHeightDp(0, 3f, 80, 1000) == 0)
    check(readerFallbackHeightDp(-10, 3f, 80, 1000) == 0)
    check(readerFallbackHeightDp(600, 0f, 80, 1000) == 0)
    check(readerFallbackHeightDp(600, -1f, 80, 1000) == 0)
    check(readerFallbackHeightDp(600, Float.NaN, 80, 1000) == 0)
    check(readerFallbackHeightDp(600, Float.POSITIVE_INFINITY, 80, 1000) == 0)
    check(readerFallbackHeightDp(600, 3f, 100, 50) == 100)

    // Height stability gate: only a positive height repeated `required` times in a row reveals.
    val stable = ReaderHeightStability(3)
    check(!stable.observe(0))
    check(!stable.observe(-1))
    check(!stable.observe(1200)) // first positive sample is not stable yet
    check(!stable.observe(1200))
    check(stable.observe(1200)) // third identical positive sample
    check(stable.observe(1200)) // stays stable while the height is unchanged
    // Any height change resets the streak.
    check(!stable.observe(1500))
    check(!stable.observe(1500))
    check(stable.observe(1500))
    // A zero sample in the middle resets the streak as well.
    val interrupted = ReaderHeightStability(3)
    check(!interrupted.observe(900))
    check(!interrupted.observe(900))
    check(!interrupted.observe(0))
    check(!interrupted.observe(900))
    check(!interrupted.observe(900))
    check(interrupted.observe(900))
    // Negative heights are rejected like zero and reset the streak.
    val negative = ReaderHeightStability(2)
    check(!negative.observe(800))
    check(!negative.observe(-3))
    check(!negative.observe(800))
    check(negative.observe(800))
    // required = 1 reveals on the first positive sample, but still rejects non-positive values.
    val immediate = ReaderHeightStability(1)
    check(!immediate.observe(0))
    check(!immediate.observe(-5))
    check(immediate.observe(640))
    check(!immediate.observe(0))
    check(immediate.observe(640))
    // Height wait cap: reveal at the current height once the limit is reached.
    check(!readerHeightWaitExpired(0, 1400))
    check(!readerHeightWaitExpired(1399, 1400))
    check(readerHeightWaitExpired(1400, 1400))
    check(readerHeightWaitExpired(1500, 1400))

    // Cached handling never shows "正在排版…"; fresh renders still show it after the delay.
    check(!readerPendingHintActive(true, true))
    check(!readerPendingHintActive(false, true))
    check(readerPendingHintActive(true, false))
    check(!readerPendingHintActive(false, false))

    // Delayed loading hint: hidden during the first 300ms so fast/cached loads never flash it.
    check(!readerLoadingVisible(-1))
    check(!readerLoadingVisible(0))
    check(!readerLoadingVisible(299))
    check(readerLoadingVisible(300))
    check(readerLoadingVisible(301))
    check(readerLoadingVisible(1400))
    check(!readerLoadingVisible(299, 300))
    check(readerLoadingVisible(300, 300))
    check(readerLoadingVisible(0, 0))

    // Synthetic very short HTML mail still produces non-empty sanitized body content.
    val shortHtml = "<p>Hello</p><p>Code: <strong>123456</strong></p><p>Only a synthetic test.</p>"
    val shortBody = parseBody(shortHtml, true)
    check(shortBody.html != null && shortBody.html!!.contains("Hello") && shortBody.html!!.contains("123456"))
    check(shortBody.plain.contains("Hello") && shortBody.plain.contains("123456"))
    // Two-paragraph synthetic mail survives parseBody and pictures() without being treated as empty.
    val twoParagraphs = "<p>Hello</p><p>Code: 123456</p>"
    val twoBody = parseBody(twoParagraphs, true)
    check(twoBody.html != null && hasRenderableMailHtml(twoBody.html))
    check(twoBody.plain.contains("Hello") && twoBody.plain.contains("123456"))
    val renderedTwo = runBlocking { pictures(twoBody.html!!, false) }
    check(renderedTwo.content.contains("Hello") && renderedTwo.content.contains("123456"))
    check(hasRenderableMailHtml(renderedTwo.content))
    // Blank HTML renders to a version-only marker and is classified as empty.
    val blankBody = parseBody("   \n\t", true)
    check(blankBody.html == MAIL_HTML_VERSION)
    check(needsMailLayout(blankBody.html))
    val renderedBlank = runBlocking { pictures(blankBody.html!!, false) }
    check(!hasRenderableMailHtml(renderedBlank.content))
    // Reader base style: transparent html/body (no white sheet over the page background),
    // fixed base ink/link before dark inversion, and the configured font size.
    val lightStyle = readerMobileStyle(17, false)
    val darkStyle = readerMobileStyle(17, true)
    check(lightStyle.contains("html{font-size:17px"))
    check(lightStyle.contains("background:transparent!important"))
    check(!lightStyle.contains("background:white"))
    check(lightStyle.contains("color:#202124") && lightStyle.contains("a{color:#0868cb}"))
    check(!lightStyle.contains("filter:invert(1)"))
    // Dark mode inverts the sender-styled body so white panels become dark and dark inline
    // text becomes readable; images/media are counter-inverted to keep their original colors.
    check(darkStyle.contains("background:transparent!important"))
    check(darkStyle.contains("color:#202124") && darkStyle.contains("a{color:#0868cb}"))
    check(darkStyle.contains("body{filter:$READER_DARK_FILTER}"))
    check(darkStyle.contains("img,picture,video,canvas,svg{filter:$READER_DARK_FILTER}"))
    check(READER_DARK_FILTER == "invert(1) hue-rotate(180deg)")
    // v0.6.141 reader-only leading-whitespace trim (the newsletter wrapper is the real-world case:
    // outer td padding:12px 0 + inner td padding-top:16px = 28dp of dead space above the first block).
    val newsletter = "<style>@media(max-width:600px){.x{display:block}}</style>" +
        "<table width=\"100%\"><tbody><tr><td style=\"padding:12px 0\">" +
        "<table width=\"100%\"><tbody><tr><td style=\"font-size:14px;padding-top:16px\">" +
        "<img src=\"data:image/png;base64,AAAA\"><p>Hello</p></td></tr></tbody></table>" +
        "</td></tr></tbody></table>"
    val trimmed = trimReaderLeadingTopSpace(newsletter)
    check(trimmed.contains("padding-top:0;") && trimmed.contains("padding-bottom:12px")) { "outer td padding:12px 0 must lose its top 12px and keep its bottom" }
    check(trimmed.contains("padding-top:6px")) { "inner td padding-top:16px must keep the remaining 6px of the 22px budget" }
    check(trimmed.contains("font-size:14px")) { "unrelated declarations must survive" }
    check(trimmed.contains("<img src=\"data:image/png;base64,AAAA\">") && trimmed.contains("<p>Hello</p>")) { "content must be untouched" }
    check(trimmed.length != newsletter.length)
    // 12px + 10px used = 22px budget, so the remaining 6px is kept (never a negative padding).
    check(!trimmed.contains("padding-top:-"))
    // Budget is capped: a single 60px padding keeps 38px instead of going to zero.
    val deep = trimReaderLeadingTopSpace("<div style=\"padding-top:60px\"><p>x</p></div>")
    check(deep.contains("padding-top:38px")) { "trim must be capped at 22px, got $deep" }
    // Nothing provable to trim -> byte-identical output.
    check(trimReaderLeadingTopSpace("<p>text</p>") == "<p>text</p>") { "leading text must stop the trim" }
    check(trimReaderLeadingTopSpace("plain text") == "plain text")
    check(trimReaderLeadingTopSpace("<img src=x style=\"margin-top:10px\">").contains("margin-top:0")) { "a leading img loses its top margin, then the chain stops" }
    check(trimReaderLeadingTopSpace("") == "")
    check(trimReaderLeadingTopSpace("<div style=\"color:red\"><p>x</p></div>").contains("color:red"))
    // margin-top is used once the padding is gone.
    val marginOnly = trimReaderLeadingTopSpace("<div style=\"margin:18px 0 0 0\"><p>x</p></div>")
    check(marginOnly.contains("margin-top:0") && marginOnly.contains("margin-bottom:0")) { "shorthand margin expands to longhands: $marginOnly" }
    // Elements with their own background keep a 6px floor so text never touches the edge.
    val band = trimReaderLeadingTopSpace("<td style=\"background:#0b57d0;padding-top:20px\"><span>Hi</span></td>")
    check(band.contains("padding-top:6px")) { "background band keeps a 6px floor, got $band" }
    // Comments and style blocks before the first element are skipped, and their bytes are preserved.
    val commented = trimReaderLeadingTopSpace("<!-- c --><style>p{color:red}</style><div style=\"padding-top:10px\"><p>a</p></div>")
    check(commented.startsWith("<!-- c --><style>p{color:red}</style>")) { "leading comments/style must be preserved" }
    check(commented.contains("padding-top:0;")) { "trim still applies after leading style" }
    // Single-quoted styles and the !important suffix are handled.
    val quoted = trimReaderLeadingTopSpace("<div style='padding-top:8px !important'><p>a</p></div>")
    check(quoted.contains("padding-top:0 !important")) { "single-quoted !important padding, got $quoted" }
    // Units other than px are never rewritten.
    val em = trimReaderLeadingTopSpace("<div style=\"padding-top:2em\"><p>a</p></div>")
    check(em == "<div style=\"padding-top:2em\"><p>a</p></div>") { "non-px padding must be left alone" }
    check(trimReaderLeadingTopSpace(newsletter, maxTrimPx = 0) == newsletter) { "zero budget is a no-op" }
    println("Reader transition: incremental partial commits, terminal fallback, short-page height fallback and stale-result guards OK")
}
