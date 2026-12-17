import app.shixin.mail.*;
import kotlin.Pair;
import java.util.*;
import org.json.JSONObject;

/** Exercise provider config encoding, protocol endpoints and legacy migration on ART. */
public final class ProviderSmoke {
    private interface Act { Object run(); }
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void checkFail(Act action) {
        try { action.run(); throw new AssertionError("expected failure"); }
        catch (IllegalArgumentException | IllegalStateException ignored) { }
    }
    public static void main(String[] args) {
        try {
            List<Pair<String,String>> headers = new ArrayList<>();
            headers.add(new Pair<>("Authorization", "Custom x"));
            Engine e = Engine.Companion.create("OpenAI", "https://api.openai.com/v1/", "gpt-4o-mini",
                "sk-test-123456", "openai", "chat", "https://api.openai.com/v1/models",
                Arrays.asList("gpt-4o", "gpt-4o-mini"), headers, "engine-1");
            check(e.getId().equals("engine-1"));
            check(e.getModels().size() == 2 && e.getModels().contains("gpt-4o-mini"));
            check(e.getHeaders().size() == 1 && e.getHeaders().get(0).getFirst().equals("Authorization"));
            check(e.getEndpoint().toString().equals("https://api.openai.com/v1/chat/completions"));
            check(e.getModelsEndpoint().toString().equals("https://api.openai.com/v1/models"));
            Engine back = Engine.Companion.decode(e.getId(), new JSONObject(e.encode()));
            check(back.getProtocol().equals("chat") && back.getPreset().equals("openai"));
            check(back.getModels().equals(e.getModels()) && back.getHeaders().equals(e.getHeaders()));
            JSONObject legacy = new JSONObject().put("name", "Old").put("base", "https://example.org/v1")
                .put("model", "m1").put("key", "k-12345");
            Engine old = Engine.Companion.decode("old-id", legacy);
            check(old.getProtocol().equals("chat") && old.getPreset().equals("custom") && old.getModelsUrl().isEmpty());
            check(old.getModels().size() == 1 && old.getModels().get(0).equals("m1") && old.getHeaders().isEmpty());
            String expect = LocalVaultKt.fingerprint("sx-translate-v1", "old-id",
                "https://example.org/v1/chat/completions", "m1", "简体中文", "hello", "");
            check(TranslateKt.translationRef(old, "hello", null, "简体中文", "").equals(expect));
            Engine a = Engine.Companion.create("任意名字", "https://api.anthropic.com/v1", "claude-x", "key-123",
                "custom", "anthropic", "", (List<String>) null, Collections.emptyList(), "claude-1");
            check(a.getEndpoint().toString().equals("https://api.anthropic.com/v1/messages"));
            Engine r = Engine.Companion.create("", "https://host.example/v1", "r1", "key-123",
                "custom", "responses", "", (List<String>) null, Collections.emptyList(), "resp-1");
            check(r.getName().equals("host.example") && r.getEndpoint().toString().equals("https://host.example/v1/responses"));
            check(r.getModelsEndpoint().toString().equals("https://host.example/v1/models"));
            check(!TranslateKt.translationRef(e, "hello", null, "简体中文", "")
                .equals(TranslateKt.translationRef(old, "hello", null, "简体中文", "")));
            checkFail(() -> Engine.Companion.create("x", "http://remote.example/v1", "m", "k-123", "custom", "chat", "", (List<String>) null, Collections.emptyList(), "bad-1"));
            checkFail(() -> Engine.Companion.create("x", "https://ok.example/v1", "m", "k-123", "custom", "chat", "", (List<String>) null,
                Collections.singletonList(new Pair<>("Bad Name", "v")), "bad-2"));
            checkFail(() -> Engine.Companion.create("x", "https://ok.example/v1", "", "k-123", "custom", "chat", "", (List<String>) null, Collections.emptyList(), "bad-3"));
            check(TranslateKt.getTRANSLATION_LANGUAGES().size() == 10
                && TranslateKt.getTRANSLATION_LANGUAGES().contains("简体中文")
                && TranslateKt.getTRANSLATION_LANGUAGES().contains("葡萄牙语"));
            check("英语".equals(TranslateKt.detectLanguage("hello, world")));
            check("简体中文".equals(TranslateKt.detectLanguage("你好，世界")));
            check("英语".equals(TranslateKt.detectLanguage("Please review the attached document and let me know your thoughts by Friday. 2026年12月14日 在应用程序中浏览")));
            check("简体中文".equals(TranslateKt.detectLanguage("请查收附件并回复，谢谢。")));
            // Replacing a key's models must not resurrect the old default during encoding.
            Pair<List<String>,String> replacement = TextPlanKt.replaceAiModels(Arrays.asList("new-only"), "old-model");
            Engine refreshed = Engine.Companion.create("Changed key", "https://api.openai.com/v1", replacement.getSecond(),
                "new-key", "openai", "chat", "", replacement.getFirst(), Collections.emptyList(), "changed-provider");
            Engine decoded = Engine.Companion.decode(refreshed.getId(), new JSONObject(refreshed.encode()));
            check(decoded.getModels().equals(Collections.singletonList("new-only")));
            List<Engine> providers = Arrays.asList(e, decoded);
            Pair<Engine,String> selected = TranslateKt.resolveCurrentSelection(providers, "changed-provider\u0000old-model", "high");
            check(selected.getFirst().getId().equals("changed-provider") && selected.getSecond().equals("new-only"));
            check(selected.getFirst().getThinking().equals("high"));
            check(TranslateKt.resolveCurrentSelection(providers, "engine-1\u0000gpt-4o", "default").getSecond().equals("gpt-4o"));
            check(TranslateKt.resolveCurrentSelection(providers, "removed-provider\u0000x", "default").getFirst().getId().equals("engine-1"));
            check(TranslateKt.resolveCurrentSelection(Collections.emptyList(), null, "default") == null);
            System.out.println("ART: provider presets, protocols, multi-model config, encode/decode, legacy migration and cache fingerprint OK");
        } catch (Throwable t) { t.printStackTrace(System.out); System.exit(1); }
    }
}
