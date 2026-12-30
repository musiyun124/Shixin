#!/usr/bin/env python3
"""Source/SQLite guards supplement production Kotlin behavioral tests; no compiler/network."""
from pathlib import Path
import re
import sqlite3
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/kotlin/app/shixin/mail"
UI = (SOURCE / "AiMailUi.kt").read_text()
INTEGRATION = (SOURCE / "AiMailIntegration.kt").read_text()
SERVICE = (SOURCE / "AiService.kt").read_text()
SUMMARY = UI.split("private fun AiDetailsSummaryContent(", 1)[1].split(
    "internal fun AiReplyInlineAssistant(", 1)[0]
REPLY = UI.split("internal fun AiReplyInlineAssistant(", 1)[1]


class AiInline166SourceTest(unittest.TestCase):
    def test_coui_text_uses_named_text_argument(self):
        # COUI Text takes Modifier first, unlike BasicText; do not match BasicText.
        self.assertIn("import com.itos.coui.text.Text", UI)
        calls = list(re.finditer(r"(?<![\w.])Text\s*\(\s*", UI))
        self.assertTrue(calls, "Expected COUI Text calls to check")
        for call in calls:
            with self.subTest(line=UI.count("\n", 0, call.start()) + 1):
                self.assertRegex(UI[call.end():], r"^text\s*=")

    def test_no_legacy_menu_trigger_cache_or_sheet(self):
        for old in ("ReaderAiMenu", "ReaderAiState", "AiSummaryTrigger", "aiSummaryDecision",
                    "AiSummaryCard", "loadAiSummary", "storeAiSummary", "BottomSheet", "Modal"):
            self.assertNotIn(old, UI + INTEGRATION + SERVICE)

    def test_summary_is_not_saveable_or_persistent(self):
        self.assertIn("remember { mutableStateOf(AiSummarySession()) }", SUMMARY)
        for forbidden in ("rememberSaveable", "vault.write", "vault.read", "aiSummaryRef", "cached"):
            self.assertNotIn(forbidden, SUMMARY)
        self.assertIn("onDispose { cancelRequest(discard = true) }", SUMMARY)

    def test_summary_explicit_button_is_only_request_entry(self):
        self.assertEqual(SUMMARY.count("startRequest()"), 2)  # declaration and button
        self.assertIn(") { startRequest() }", SUMMARY)
        loading = SUMMARY.split("// Local settings/body preparation only.", 1)[1].split("fun startRequest()", 1)[0]
        self.assertNotIn("requestAiMail", loading)
        self.assertNotIn("session.begin", loading)
        self.assertEqual(SUMMARY.count("requestAiMail("), 1)

    def test_summary_ready_active_and_lifecycle_guard(self):
        self.assertIn("enabled = active && !loadingConfig && config != null", SUMMARY)
        self.assertIn("Lifecycle.State.STARTED", SUMMARY)
        self.assertIn("Lifecycle.Event.ON_STOP) cancelRequest()", SUMMARY)
        self.assertIn("LaunchedEffect(active) { if (!active) cancelRequest() }", SUMMARY)

    def test_summary_checks_config_after_async_reload_and_before_upload(self):
        request = SUMMARY.split("fun startRequest()", 1)[1]
        verify = request.index("val verified = withContext")
        final_gate = request.index("// Check again after suspending")
        upload = request.index("requestAiMail(")
        self.assertLess(verify, final_gate)
        self.assertLess(final_gate, upload)
        self.assertIn("aiEngineSignature(engine) == aiEngineSignature(cfg.engine) && opts == cfg.options", request)
        self.assertGreaterEqual(request.count("aiSummaryGeneration() != generation"), 3)

    def test_summary_has_one_disclosure_and_no_independent_collapse(self):
        self.assertEqual(SUMMARY.count("aiSummaryDisclosure("), 1)
        self.assertEqual(SUMMARY.count('Text(text = "AI 摘要"'), 1)
        for forbidden in ("收起", "aiServiceHost", "AI 生成 · 请核对原文"):
            self.assertNotIn(forbidden, SUMMARY)
        self.assertIn("output.service", INTEGRATION)
        self.assertIn("session.requestService ?: configuredService", INTEGRATION)

    def test_account_and_mail_keys_isolate_compositions(self):
        self.assertIn("key(account.owner, account.generation, mail.identity, mail.messageId, mail.title, mail.body, mail.html)", UI)
        self.assertIn("key(account.owner, account.generation, contextKey, subject, body)", REPLY)

    def test_reply_has_no_nested_vertical_scrolling_or_height_weight(self):
        for forbidden in ("LazyColumn", "verticalScroll", "fillMaxHeight", "weight(1f, fill = true)",
                          "BackHandler", "BottomSheet", "onDismissRequest", "item(key ="):
            self.assertNotIn(forbidden, REPLY)
        self.assertIn("modifier = modifier.fillMaxWidth().padding(vertical = 8.dp)", REPLY)
        self.assertNotIn('T("关闭"', REPLY)
        # Only the two inline sub-disclosures may expose collapse text. The
        # assistant itself still has exactly one toggle, owned by its editor.
        collapse_labels = re.findall(r'label = ([^\n]*"收起[^\n]*)', REPLY)
        self.assertEqual(collapse_labels, [
            'if (optionsExpanded) "收起" else "调整",',
            'if (disclosureExpanded) "收起发送范围" else "查看发送范围",',
        ])
        self.assertNotIn('label = "关闭"', REPLY)

    def test_reply_order_and_manual_apply_only(self):
        # Compact UI drops the old Field label, quick-intent heading and preview
        # heading. Locate the actual input, tags, result, actions and options.
        positions = [REPLY.index(x) for x in (
            'placeholder = "想怎么回复？', 'AI_REPLY_QUICK_INTENTS.forEach',
            'text = "由${currentConfig?.engine?.name', 'text = currentResult.text',
            'label = "写入正文"', 'label = "重新生成"', 'label = "复制"',
            'text = aiReplyOptionsSummary(options)',
            'title = "回复长度"', 'title = "语气"', 'title = "语言"',
            'label = if (error.isNotBlank())')]
        self.assertEqual(positions, sorted(positions))
        apply = REPLY.split("fun applyResult()", 1)[1].split("val lengthChoices", 1)[0]
        self.assertIn("latestOnApply(current.text)", apply)
        # A callback can only open confirmation or reject; the child must retain
        # the preview. The editor collapses only after an actual successful insert.
        callback_tail = apply.split("latestOnApply(current.text)", 1)[1].split("} catch", 1)[0]
        self.assertNotIn("visible.value = false", callback_tail)
        self.assertNotIn("result = null", callback_tail)
        self.assertNotRegex(apply, r"\b(send|smtp|enqueue)\b")
        self.assertIn("!matches(current)", apply)
        self.assertIn("val verified = withContext", apply)
        self.assertNotIn("Confirm(", REPLY)

    def test_reply_stop_and_preparing_cancel_without_automatic_replay(self):
        self.assertIn("Lifecycle.Event.ON_STOP) cancelRequest()", REPLY)
        self.assertIn("LaunchedEffect(enabled, preparing)", REPLY)
        self.assertIn("latestPreparing", REPLY)
        # 167 can display the last accepted configuration while async request-time
        # verification still keeps generation disabled; this is not result caching.
        self.assertRegex(REPLY, r"val displayService = currentConfig\?\.engine\?\.name\s*\?:\s*"
                         r"accepted\?\.selection\?\.first\?\.name\?\.takeIf\s*\{\s*"
                         r"loadingConfig\s*\|\|\s*error\.isNotBlank\(\)\s*\}")
        self.assertIn("aiReplyDisclosure(displayService, contextDescription)", REPLY)
        self.assertIn("compactAiReplyDisclosure(displayService, contextDescription)", REPLY)
        self.assertEqual(REPLY.count("startRequest()"), 3)  # function, generate, regenerate

    def test_cleanup_precedes_existing_migration_early_return(self):
        ensure = SERVICE.split("private fun ensureAiSettingsMigrated", 1)[1]
        self.assertLess(ensure.index("purgeLegacyAiSummaryCache(vault)"),
                        ensure.index("AI_SETTINGS_MIGRATION_VERSION) return"))
        self.assertIn("transaction = { action -> vault.atomic(action) }", SERVICE)
        self.assertIn("writeMarker(AI_SUMMARY_PURGE_VERSION)", SERVICE)
        self.assertIn("aiSummaryGenerationValue++", SERVICE)
        self.assertIn("internal fun clearAiSummaries", SERVICE)
        # () -> Unit already coerces each deletion result. An explicit tail Unit
        # warns as unused on our Kotlin compiler; cover production and its fixture.
        fixture = (ROOT / "app/src/test/kotlin/app/shixin/mail/AiLegacySummaryPurgeTest.kt").read_text()
        for source in (SERVICE, fixture):
            deletion = source.split("deleteLegacyKind = {", 1)[1].split("writeMarker =", 1)[0]
            self.assertNotRegex(deletion, r"(?m)^\s*Unit\s*$")

    def test_actual_sql_delete_selector_preserves_other_kinds_and_rollback(self):
        purge = SERVICE.split("private fun purgeLegacyAiSummaryCache", 1)[1].split("private val AiSummaryLock", 1)[0]
        match = re.search(r'delete\("([^"]+)", "([^"]+)", arrayOf\(AI_SUMMARY_KIND\)\)', purge)
        self.assertIsNotNone(match)
        table, predicate = match.groups()
        kind = re.search(r'AI_SUMMARY_KIND = "([^"]+)"', SERVICE).group(1)
        schema = (SOURCE / "LocalVault.kt").read_text()
        create = re.search(r'db.execSQL\("(CREATE TABLE local_data[^"\n]+)"\)', schema).group(1)
        db = sqlite3.connect(":memory:")
        try:
            db.execute(create)
            rows = [(owner, row_kind, "r", 1, b"unchanged")
                    for owner in ("a", "b")
                    for row_kind in (kind, "translation", "draft", "settings", "account")]
            db.executemany("INSERT INTO local_data VALUES(?,?,?,?,?)", rows)
            db.commit()
            db.execute("BEGIN")
            db.execute(f"DELETE FROM {table} WHERE {predicate}", (kind,))
            self.assertEqual(8, db.execute("SELECT COUNT(*) FROM local_data").fetchone()[0])
            db.rollback()
            self.assertEqual(rows, db.execute("SELECT * FROM local_data").fetchall())
            with db:
                db.execute(f"DELETE FROM {table} WHERE {predicate}", (kind,))
            self.assertEqual([r for r in rows if r[1] != kind], db.execute("SELECT * FROM local_data").fetchall())
        finally:
            db.close()


if __name__ == "__main__":
    unittest.main()
