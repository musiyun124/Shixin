import app.shixin.mail.BodySize;

/** Check the Release mapping of previously saved textSize values without touching app data. */
public final class SettingsSmoke {
    public static void main(String[] args) throws Exception {
        Class.forName("app.shixin.mail.SettingsControlsKt");
        int[] sizes = {15, 17, 20};
        String[] labels = {"较小", "标准", "较大"};
        BodySize[] options = BodySize.values();
        if (options.length != sizes.length) throw new AssertionError("size count");
        for (int i = 0; i < sizes.length; i++) {
            BodySize option = BodySize.Companion.fromSp(sizes[i]);
            if (option != options[i] || !labels[i].equals(option.getLabel()) || option.getSp() != sizes[i]) {
                throw new AssertionError("size mapping " + sizes[i]);
            }
        }
        if (BodySize.Companion.fromSp(-1) != BodySize.STANDARD) throw new AssertionError("fallback");
        System.out.println("ART: settings class, stored 15/17/20sp, label order and standard fallback OK");
    }
}
