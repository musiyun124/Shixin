#!/usr/bin/env python3
"""Source gates for temporary summaries/settings; no compiler, network or device access."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "app/src/main"
SOURCE = MAIN / "kotlin/app/shixin/mail"
SETTINGS = (SOURCE / "AiSettingsUi.kt").read_text()
TRANSLATION = (SOURCE / "TranslationUi.kt").read_text()
SERVICE = (SOURCE / "AiService.kt").read_text()
TASK_PAGE = SETTINGS.split("@Composable internal fun AiTaskSettings(", 1)[1]
SUMMARY_PAGE = TASK_PAGE.split("if (task == AiTask.SUMMARY) {", 1)[1].split(
    "if (task == AiTask.REPLY) {", 1
)[0]
NOTICE = "摘要仅临时展示，收起详情后清除，不在本地缓存。"


class AiCacheSettings166SourceTest(unittest.TestCase):
    def test_summary_page_has_one_temporary_notice_and_no_cache_controls(self):
        self.assertEqual(SETTINGS.count(NOTICE), 1)
        self.assertIn(NOTICE, SUMMARY_PAGE)
        for old in ("摘要缓存", "clearConfirm", "clearAiSummaries",
                    "AI_SUMMARY_KIND", "aiSummaryRef(", "loadAiSummary(", "storeAiSummary("):
            self.assertNotIn(old, SETTINGS)
        # Service-record recovery has its own confirmation, unrelated to summaries.
        # Keep cache-clear confirmations out of the task page, including shared controls.
        self.assertNotIn("Confirm(", TASK_PAGE)
        # The privacy explanation belongs to settings, not repeated on every mail card.
        self.assertNotIn(NOTICE, (SOURCE / "AiMailUi.kt").read_text())

    def test_task_settings_remove_clear_only_state_but_keep_update_guards(self):
        self.assertNotIn("failure:", TASK_PAGE)
        self.assertNotIn("清除失败", TASK_PAGE)
        self.assertIn("fun update(action: () -> Unit)", TASK_PAGE)
        for required in ("var busy by remember(task)", "if (busy) return",
                         "busy = true", "busy = false", "if (token == seq)",
                         'error = "保存失败，请检查本机存储"',
                         "catch (e: CancellationException)", "throw e",
                         "ReloadOnResume { reload() }"):
            self.assertIn(required, TASK_PAGE)

    def test_summary_model_length_and_language_settings_still_persist(self):
        self.assertIn('title = "使用模型"', TASK_PAGE)
        self.assertIn("saveAiTaskSelection(vault, task, null, null)", TASK_PAGE)
        self.assertIn("saveAiTaskSelection(vault, task, e.id, m)", TASK_PAGE)
        self.assertIn('title = "摘要长度"', SUMMARY_PAGE)
        self.assertIn('title = "输出语言"', SUMMARY_PAGE)
        self.assertIn("AiTaskOptions(length = value, language = current.language, tone = current.tone)", SUMMARY_PAGE)
        self.assertIn("AiTaskOptions(length = current.length, language = value, tone = current.tone)", SUMMARY_PAGE)
        self.assertEqual(SUMMARY_PAGE.count("enabled = !busy"), 2)

    def test_reply_settings_and_translation_entry_are_preserved(self):
        for required in ('Group(title = "回复设置")', 'title = "回复语气"',
                         'title = "回复长度"', 'title = "回复语言"',
                         'Group(title = "邮件翻译")',
                         "翻译的思考强度、风格、提示词与测试请前往「邮件翻译」设置。"):
            self.assertIn(required, TASK_PAGE)

    def test_provider_removal_preserves_translation_only_in_both_impact_branches(self):
        removal = TRANSLATION.split("    fun prepareRemove(){", 1)[1].split("    fun remove(){", 1)[0]
        self.assertEqual(removal.count("已缓存的译文不会被删除。"), 2)
        self.assertEqual(removal.count("删除后将移除本地配置和 API Key"), 2)
        self.assertIn("相关功能需要重新选择服务", removal)
        self.assertIn("不会修改其他供应商配置", removal)
        self.assertNotIn("摘要", removal)
        self.assertIn("readAiServiceRemovalImpact(vault,target.id)", removal)

    def test_translation_cache_clear_ui_and_confirmation_are_unchanged(self):
        self.assertIn('Text(text="清除译文缓存"', TRANSLATION)
        self.assertIn('if(clear)Confirm("清除译文？","清除所有账户的本地翻译缓存，不删除邮件、草稿和服务配置。"', TRANSLATION)
        self.assertIn('clear=false;update("清除失败，请检查本机存储"){vault.clearTranslations()}', TRANSLATION)

    def test_shared_generation_invalidation_and_legacy_cleanup_are_retained(self):
        clear = SERVICE.split("internal fun clearAiSummaries(vault: LocalVault)", 1)[1]
        self.assertIn("synchronized(AiSummaryLock)", clear)
        self.assertIn("aiSummaryGenerationValue++", clear)
        self.assertIn('delete("local_data", "kind=?", arrayOf(AI_SUMMARY_KIND))', clear)
        self.assertIn("purgeLegacyAiSummaryCache(vault)", SERVICE)
        self.assertIn("internal fun migrateLegacyAiSummaryCache(", SERVICE)

    def test_all_main_sources_have_no_stale_summary_cache_wording(self):
        for path in MAIN.rglob("*"):
            if not path.is_file() or path.suffix not in (".kt", ".xml", ".java"):
                continue
            for line in path.read_text().splitlines():
                # Legacy migration comments may describe removed cache data.
                if line.lstrip().startswith(("//", "/*", "*", "<!--")):
                    continue
                if "摘要" in line and "缓存" in line:
                    self.assertIn(NOTICE, line, str(path.relative_to(ROOT)))
                self.assertNotRegex(line, r"已缓存[^\n\"]*摘要", str(path.relative_to(ROOT)))
                self.assertNotIn("摘要缓存", line, str(path.relative_to(ROOT)))


if __name__ == "__main__":
    unittest.main()
