import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Run on ART with the built APK on the classpath. Uses only synthetic mail. */
public final class ReaderSmoke {
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        try {
            runChecks();
            System.out.println("Reader Android checks passed");
        } catch (Throwable error) {
            error.printStackTrace();
            System.exit(1);
        }
    }

    private static void runChecks() throws Exception {
        // This is the first call made by the inbox tap handler. Class initialization
        // compiles layout expressions with Android ICU, which differs from the JDK.
        Class<?> layout = Class.forName("app.shixin.mail.MailLayoutKt");
        Method stale = layout.getMethod("needsMailLayout", String.class);
        String[] cache = {null, "", "<!--sx3-->old", "<!--sx4-->old", "<!--sx5-->new"};
        boolean[] expected = {true, false, true, true, false};
        for (int i = 0; i < cache.length; i++) {
            check((boolean) stale.invoke(null, cache[i]) == expected[i], "cache case " + i);
        }
        for (String type : new String[]{"FlowMailKt", "MailImagesKt", "SettingsControlsKt", "ReaderKt", "PicturesKt"}) {
            Class.forName("app.shixin.mail." + type);
        }
        Class<?> body = Class.forName("app.shixin.mail.MailBodyKt");
        Class<?> fn = Class.forName("kotlin.jvm.functions.Function1");
        Object cid = Proxy.newProxyInstance(fn.getClassLoader(), new Class<?>[]{fn}, (p, m, a) -> null);
        Method parse = body.getMethod("parseBody", String.class, boolean.class, fn);
        String template = "<style>.card {width:750px; position:relative} " +
                ".card > span { position:absolute;top:15px;left:30px }</style>" +
                "<div class='card'><span>hello</span></div>";
        String notice = "<style>@media only screen and (max-width:600px){.text{padding:0 30px!important}}</style>" +
                "<table width='600'><tr><td class='text' width='520'>hello</td></tr></table>";
        Object parsed = parse.invoke(null, notice, true, cid);
        String cached = (String) parsed.getClass().getMethod("getHtml").invoke(parsed);
        Class<?> jsoup = Class.forName("org.jsoup.Jsoup");
        Object doc = jsoup.getMethod("parseBodyFragment", String.class).invoke(null, cached);
        Class.forName("app.shixin.mail.FlowMailKt").getMethod("prepareFlow", doc.getClass()).invoke(null, doc);
        String rendered = doc.toString();
        check(rendered.contains("padding:0 30px!important") && rendered.contains("data-sx-fit") &&
                rendered.contains("data-sx-wide"), "responsive notice");
        String card = "<div style='padding:10px'><table width='600' bgcolor='white'><tr><td>您好！</td></tr>" +
                "<tr><td><ul><li>项目一</li></ul></td></tr><tr><td style='padding:0 32px'>已有间距</td></tr></table></div>";
        Object cardDoc = jsoup.getMethod("parseBodyFragment", String.class).invoke(null, card);
        Class.forName("app.shixin.mail.FlowMailKt").getMethod("prepareFlow", cardDoc.getClass()).invoke(null, cardDoc);
        check(cardDoc.toString().split("data-sx-gutter", -1).length == 3, "card insets");
        String rows = "<table width='100%' bgcolor='#fff'><tr><td width='30'>&bull;</td><td>列表文字</td></tr>" +
                "<tr><td>日期</td><td>金额</td></tr><tr><td>•</td><td style='padding-right:28px'>已有留白</td></tr></table>";
        Object rowsDoc = jsoup.getMethod("parseBodyFragment", String.class).invoke(null, rows);
        Class.forName("app.shixin.mail.FlowMailKt").getMethod("prepareFlow", rowsDoc.getClass()).invoke(null, rowsDoc);
        check(rowsDoc.toString().split("data-sx-list-end", -1).length == 2, "bullet column end padding");
        String[] messages = {"hello", "<p>hello</p>", template};
        for (int i = 0; i < messages.length; i++) {
            Object result = parse.invoke(null, messages[i], i > 0, cid);
            String plain = (String) result.getClass().getMethod("getPlain").invoke(result);
            String html = (String) result.getClass().getMethod("getHtml").invoke(result);
            check(plain.contains("hello"), "body case " + i);
            check(i == 0 ? html.isEmpty() : html.contains("hello"), "markup case " + i);
            if (i == 2) check(html.contains("position:absolute") && html.contains("left:30px"), "overlay");
        }
    }
}
