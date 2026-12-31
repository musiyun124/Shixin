package app.shixin.mail

import kotlinx.coroutines.runBlocking
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailHtmlDependencyTest {
    @Test
    fun styledTableSurvivesCacheAndOfflinePictureResolution() {
        val inline = "data:image/png;base64,iVBORw0KGgo="
        val mail = parseBody(
            """
            <head><style id="base">@import url('https://mail.invalid/base.css');tr > td{color:navy}</style>
            <style id="theme">.amount{color:green}</style></head>
            <body><table class="bill" width="640"><tr><td class="amount">Fees &amp; taxes</td><td>
            <img id="stamp" src="cid:&lt;receipt&gt;" alt="&copy-Receipt">
            <img data-src="//mail.invalid/logo.png" alt="Sender logo">
            <img width="1" src="https://mail.invalid/tiny.gif" data-sx="stale">
            </td></tr></table></body>
            """.trimIndent(), isHtml = true,
        ) { cid -> inline.takeIf { cid == "receipt" } }
        val html = requireNotNull(mail.html)
        assertFalse(needsMailLayout(html))
        assertTrue("Fees & taxes" in mail.plain)
        // A semicolonless named reference before '-' in an attribute decodes like browser HTML.
        assertTrue("©-Receipt" in mail.plain)
        assertFalse("Sender logo" in mail.plain)
        assertFalse("color:" in mail.plain)
        val cached = Jsoup.parseBodyFragment(html).body()
        assertEquals(listOf(inline, "https://mail.invalid/logo.png"), cached.select("[data-sx]").map { it.attr("data-sx") })

        val rendered = runBlocking { pictures(html, remote = false) }
        assertEquals(640, rendered.designWidth)
        assertEquals(1, rendered.missing)
        val body = Jsoup.parseBodyFragment(rendered.content).body()
        assertTrue(body.select("[data-sx]").isEmpty())
        assertEquals(inline, body.select("table.bill td img#stamp").single().attr("src"))
        assertEquals("Fees & taxes", body.select("td.amount").single().text())
        val sheets = body.select("style")
        assertEquals(listOf("base", "theme"), sheets.map { it.id() })
        assertFalse("@import" in sheets[0].data())
        assertTrue("tr > td" in sheets[0].data())
    }

    @Test
    fun cleanupDropsUnclosedTemplateBeforeResolvingItsPictures() {
        val requests = mutableListOf<String>()
        val mail = parseBody(
            """
            <p onclick="discard()" srcdoc="discard" data-sx="stale">
            <a id="draft" href="file:///draft">Draft</a>
            <a id="open" href="https://mail.invalid/open?a=1&amp;b=2">Open</a></p>
            <script>discard()</script><template><form>Placeholder</form><img src="cid:unused">Preview
            """.trimIndent(), isHtml = true,
        ) { cid -> requests.add(cid); null }
        val body = Jsoup.parseBodyFragment(requireNotNull(mail.html)).body()
        assertTrue(requests.isEmpty())
        assertTrue(body.select("template,form,script,img,[onclick],[srcdoc],[data-sx]").isEmpty())
        assertFalse(body.select("a#draft").single().hasAttr("href"))
        assertEquals("https://mail.invalid/open?a=1&b=2", body.select("a#open").single().attr("href"))
        assertTrue("Open" in mail.plain)
        assertFalse("Preview" in mail.plain)
    }

    @Test
    fun googleMatchesVisibleCellsAcrossInlineTextButRejectsResplitNodes() {
        val html = "<style>tr > td.preview{display:none}</style><table><tr><td class='preview'>Inbox only</td>" +
            "<td id='meal'>Fish &amp; <em>chips &#x1F35F;</em></td>" +
            "<td id='more'><a href='https://mail.invalid/menu'>Details</a></td></tr></table>"
        val plan = googleTextPlan("Menu", "", html)
        val inputs = (plan.subject + plan.body).filter { it.translate }.map { it.text }
        assertEquals(listOf("Menu", "Fish & chips 🍟", "Details"), inputs)
        val meal = "鱼 & <b>薯条</b>"
        val chunks = mapOf(0 to "菜单", 1 to meal, 2 to "详情")
        val result = GoogleResult(googlePlanSignature(plan), "菜单", "", chunks.size, inputs.size, chunks)
        assertTrue(googleTranslatedHtmlValid(html, plan, result))
        val translated = Jsoup.parseBodyFragment(googleTranslatedHtml(html, plan, result))
        assertEquals(listOf("Inbox only", meal, "详情"), translated.select("td").map { it.wholeText() })
        assertEquals("https://mail.invalid/menu", translated.select("#more a").single().attr("href"))
        assertTrue(translated.select("b").isEmpty())

        val paired = Jsoup.parseBodyFragment(requireNotNull(googleBilingualDocumentHtml(html, plan, result)))
        val pairs = paired.select("[$SX_PAIR_ATTR]")
        assertEquals(listOf("meal", "more"), pairs.map { it.id() })
        assertEquals(listOf("1", "2"), pairs.map { it.attr(SX_PAIR_ATTR) })
        assertEquals("chips 🍟", paired.select("#meal em").single().wholeText())
        assertEquals(listOf(meal, "详情"), pairs.map { it.select("[$SX_BI_ROLE_ATTR=t]").single().wholeText() })

        // Same visible text, different TextNode boundaries: never write only the first cell.
        val changed = html.replace("Details", "De<span>tails</span>")
        assertFalse(googleTranslatedHtmlValid(changed, plan, result))
        assertEquals(changed, googleTranslatedHtml(changed, plan, result))
        assertNull(googleBilingualDocumentHtml(changed, plan, result))
    }

    @Test
    fun aiMapsNestedTextInDomOrderAndPreservesPreformattedNewlines() {
        val mail = parseBody("<pre>\n\nA &amp; B</pre><p>Open <strong>the</strong> file</p>", true)
        val html = requireNotNull(mail.html)
        val plan = TextPlan.make(mail.plain, html)
        assertTrue(plan.incrementalAvailable)
        val words = mapOf("Open" to "Ouvrir", "the" to "le", "file" to "fichier")
        val values = plan.originals.map { words.getValue(it.trim()) }
        val translated = Jsoup.parseBodyFragment(aiTranslatedHtml(html, plan, values))
        // The parser consumes one initial LF; the remaining one must survive repeated serialization.
        assertEquals("\nA & B", translated.select("pre").single().wholeText())
        assertEquals("Ouvrir le fichier", translated.select("p").single().wholeText())
        assertEquals("le", translated.select("strong").single().text())
        val paired = Jsoup.parseBodyFragment(requireNotNull(aiBilingualDocumentHtml(html, plan, values)))
        assertEquals("the", paired.select("p strong").single().text())
        assertEquals("Ouvrir le fichier", paired.select("p[$SX_PAIR_ATTR] > [$SX_BI_ROLE_ATTR=t]").single().wholeText())

        // Same node count and length, different source: no stale translation on the new message.
        val changed = html.replace("file", "link")
        assertEquals(changed, aiTranslatedHtml(changed, plan, values))
        assertNull(aiBilingualDocumentHtml(changed, plan, values))
    }
}
