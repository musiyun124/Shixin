import android.net.Uri;
import app.shixin.mail.*;

/** Synthetic Android-framework checks. Never uses account data or the network. */
public final class GoogleAndroidSmoke {
    private static void verify(boolean value) { if (!value) throw new AssertionError("Google Android fixture failed"); }
    public static void main(String[] args) {
      try {
        String text = "Hello 你好 😀 &?#+%=\nmail@example.org";
        Uri uri = GoogleTranslateKt.googleRequestUri(text);
        verify("https".equals(uri.getScheme()));
        verify("translate.googleapis.com".equals(uri.getHost()));
        verify("/translate_a/single".equals(uri.getPath()));
        verify(text.equals(uri.getQueryParameter("q")));
        verify("gtx".equals(uri.getQueryParameter("client")));
        verify("auto".equals(uri.getQueryParameter("sl")));
        verify("zh-CN".equals(uri.getQueryParameter("tl")));
        verify("1".equals(uri.getQueryParameter("dj")));
        verify("t".equals(uri.getQueryParameter("dt")));
        verify("UTF-8".equals(uri.getQueryParameter("ie")));
        Uri fallback = GoogleTranslateKt.googleFallbackRequestUri(text);
        verify("https".equals(fallback.getScheme()));
        verify("clients5.google.com".equals(fallback.getHost()));
        verify("/translate_a/t".equals(fallback.getPath()));
        verify(text.equals(fallback.getQueryParameter("q")));
        verify("dict-chrome-ex".equals(fallback.getQueryParameter("client")));
        verify("auto".equals(fallback.getQueryParameter("sl")));
        verify("zh-CN".equals(fallback.getQueryParameter("tl")));
        Uri enUri = GoogleTranslateKt.googleRequestUri(text, "en");
        verify("en".equals(enUri.getQueryParameter("tl")) && text.equals(enUri.getQueryParameter("q")));
        Uri jaFallback = GoogleTranslateKt.googleFallbackRequestUri(text, "ja");
        verify("ja".equals(jaFallback.getQueryParameter("tl")) && text.equals(jaFallback.getQueryParameter("q")));
        verify("备用译文".equals(GoogleTranslateKt.parseGoogleFallback("[[\"备用译文\",\"en\"]]")));
        boolean fallbackMalformed = false;
        try { GoogleTranslateKt.parseGoogleFallback("{}"); } catch (Exception expected) { fallbackMalformed = expected instanceof GoogleTranslationException; }
        verify(fallbackMalformed);
        boolean malformed = false;
        try { GoogleTranslateKt.parseGoogleTranslation("{}"); } catch (Exception expected) { malformed = expected instanceof GoogleTranslationException; }
        verify(malformed);
        System.out.println("ART Google: Uri.Builder Unicode/query encoding, fixed HTTPS endpoint, Android JSON success/error fixtures passed");
      } catch (Throwable error) { error.printStackTrace(System.out); System.exit(1); }
    }
}
