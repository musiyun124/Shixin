/** Verify the packaged Nav3 + COUI transition classes are present and usable on ART. */
public final class NavSmoke {
    public static void main(String[] args) {
        try {
            Class.forName("androidx.navigation3.runtime.NavEntry");
            Class.forName("androidx.navigation3.runtime.DecoratedNavEntriesKt");
            Class.forName("com.itos.coui.navigation3.PredictiveBackNavDisplayKt");
            Class<?> preset = Class.forName("com.itos.coui.navigation3.CouiBackPreset");
            Object aosp = Enum.valueOf((Class) preset, "AOSP");
            if (!"AOSP".equals(String.valueOf(aosp))) throw new AssertionError();
            Class.forName("app.shixin.mail.MainActivity");
            System.out.println("ART: Nav3 entries, COUI PredictiveBackNavDisplay and AOSP preset present OK");
        } catch (Throwable t) { t.printStackTrace(System.out); System.exit(1); }
    }
}
