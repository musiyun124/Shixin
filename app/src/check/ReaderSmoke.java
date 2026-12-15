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
        String[] cache = {null, "", "<!--sx3-->old", "<!--sx5-->old", "<!--sx6-->new"};
        boolean[] expected = {true, false, true, true, false};
        for (int i = 0; i < cache.length; i++) {
            check((boolean) stale.invoke(null, cache[i]) == expected[i], "cache case " + i);
        }
        for (String type : new String[]{"MailImagesKt", "SettingsControlsKt", "ReaderKt", "PicturesKt"}) {
            Class.forName("app.shixin.mail." + type);
        }
        Class<?> body = Class.forName("app.shixin.mail.MailBodyKt");
        Class<?> fn = Class.forName("kotlin.jvm.functions.Function1");
        Object cid = Proxy.newProxyInstance(fn.getClassLoader(), new Class<?>[]{fn}, (p, m, a) -> null);
        Method parse = body.getMethod("parseBody", String.class, boolean.class, fn);
        String template = "<style>.card {width:750px; position:relative} " +
                ".card > span { position:absolute;top:15px;left:30px }</style>" +
                "<div class='card'><span>hello</span><script>alert(1)</script></div>";
        String notice = "<style>@media only screen and (max-width:600px){.text{padding:0 30px!important}}</style>" +
                "<table class='shell' width='600'><tr><td class='text' width='520'>hello</td></tr></table>";
        Object parsed = parse.invoke(null, notice, true, cid);
        String cached = (String) parsed.getClass().getMethod("getHtml").invoke(parsed);
        check(cached.contains("@media only screen and (max-width:600px)") && cached.contains("class=\"text\"") &&
                cached.contains("width=\"520\"") && !cached.contains("script"), "original responsive notice kept");
        Class<?> jsoup = Class.forName("org.jsoup.Jsoup");
        Object fixedDoc = jsoup.getMethod("parseBodyFragment", String.class)
                .invoke(null, "<table width='600'><tr><td>hi</td></tr></table>");
        Method design = layout.getMethod("mailDesignWidth", Class.forName("org.jsoup.nodes.Document"));
        check(Integer.valueOf(600).equals(design.invoke(null, fixedDoc)), "fixed width 600");
        Object responsiveDoc = jsoup.getMethod("parseBodyFragment", String.class)
                .invoke(null, "<style>@media (max-width:600px){.x{width:100%}}</style><table width='600'><tr><td>hi</td></tr></table>");
        check(design.invoke(null, responsiveDoc) == null, "responsive mail is fluid");
        String[] messages = {"hello", "<p>hello</p>", template};
        for (int i = 0; i < messages.length; i++) {
            Object result = parse.invoke(null, messages[i], i > 0, cid);
            String plain = (String) result.getClass().getMethod("getPlain").invoke(result);
            String html = (String) result.getClass().getMethod("getHtml").invoke(result);
            check(plain.contains("hello"), "body case " + i);
            check(i == 0 ? html.isEmpty() : html.contains("hello"), "markup case " + i);
            if (i == 2) check(html.contains("class=\"card\"") && html.contains("position:absolute") && !html.contains("script"), "overlay");
        }
    }
}
