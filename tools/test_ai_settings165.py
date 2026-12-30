#!/usr/bin/env python3
"""Bounded source regression guards for AI settings; never compile or call a provider."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "app/src/main/kotlin/app/shixin/mail"
TRANSLATION = (SOURCE / "TranslationUi.kt").read_text()
SETTINGS = (SOURCE / "AiSettingsUi.kt").read_text()
TRANSPORT = (SOURCE / "Translate.kt").read_text()


def between(source, start, end):
    return source.split(start, 1)[1].split(end, 1)[0]


class AiSettings165SourceTest(unittest.TestCase):
    def test_thinking_row_and_selection_panel_share_title(self):
        self.assertIn('AiChoiceRow("思考强度",thinkingLabels', TRANSLATION)
        self.assertIn('title = "思考强度",', SETTINGS)
        self.assertNotIn('"翻译思考"', TRANSLATION)
        self.assertNotIn('"默认思考"', SETTINGS)
        choice = between(SETTINGS, '@Composable internal fun AiChoiceRow(', '/** Reloads')
        self.assertIn('title = title,', choice)
        self.assertIn('Text(text = title,', choice)

    def test_model_default_label_is_presentation_only(self):
        self.assertIn('if (value == "default") "模型默认" else thinkingLabel(value)', SETTINGS)
        self.assertIn('THINKING_LEVELS.map { aiThinkingStrengthLabel(it.first) }', SETTINGS)
        self.assertIn('跟随全局 · ${aiThinkingStrengthLabel(defaultThinking)}', TRANSLATION)
        self.assertIn('saveAiDefaultThinking(vault, value)', SETTINGS)
        self.assertIn('saveTranslationThinking(vault,v,selection,defaultSelection)', TRANSLATION)

    def test_presets_do_not_render_prompt_card_or_prompt_body(self):
        group = between(TRANSLATION, 'Group(title="翻译风格") {', 'if(configs.isNotEmpty()){')
        self.assertEqual(group.count('text="翻译提示词"'), 1)
        self.assertIn('if(style==TRANSLATION_STYLE_CUSTOM){', group)
        self.assertNotIn('}else{', group)
        self.assertNotIn('translationPresetPrompt(', group)
        self.assertNotIn('T(preset,', group)
        selection = between(group, 'AiChoiceRow("翻译风格"', 'if(style==TRANSLATION_STYLE_CUSTOM)')
        self.assertNotIn('promptDraft=', selection)
        self.assertNotIn('TRANSLATION_PROMPT_KEY', selection)

    def test_presets_still_affect_actual_translation(self):
        current = between(TRANSLATION, 'fun currentStylePrompt()', 'fun update(')
        self.assertIn('TRANSLATION_STYLE_CUSTOM -> normalizeTranslationPrompt(promptDraft ?: prompt)', current)
        self.assertIn('else -> translationPresetPrompt(style).orEmpty()', current)

    def test_reload_preserves_even_blank_custom_drafts(self):
        self.assertIn('if(draft==null || draft==previousPrompt)savedPrompt else draft', TRANSLATION)
        self.assertIn('promptDraft=translationPromptDraftAfterReload(promptDraft,prompt,state.prompt)', TRANSLATION)
        self.assertNotIn('if(promptDraft.isBlank()', TRANSLATION)

    def test_autosave_rechecks_dirty_state_after_style_engine_or_busy_changes(self):
        effect = between(TRANSLATION, 'LaunchedEffect(style,readerEngine,busy,promptDraft,prompt){', 'fun runPreview()')
        gate = effect.index('if(!shouldSaveTranslationPrompt(style,readerEngine,busy,promptDraft,prompt))return@LaunchedEffect')
        capture = effect.index('val draft=promptDraft ?: return@LaunchedEffect')
        debounce = effect.index('delay(450)')
        persist = effect.index('vault.write(')
        self.assertLess(gate, capture)
        self.assertLess(capture, debounce)
        self.assertLess(debounce, persist)
        self.assertNotIn('promptEditRevision', TRANSLATION)
        self.assertNotIn('handledPromptEditRevision', TRANSLATION)
        self.assertIn('onValueChange={promptDraft=it}', TRANSLATION)

    def test_autosave_gate_excludes_initial_clean_hidden_and_busy_drafts(self):
        gate = between(TRANSLATION, 'internal fun shouldSaveTranslationPrompt(', '// Only normalise')
        self.assertIn('style==TRANSLATION_STYLE_CUSTOM && readerEngine=="ai" && !busy &&', gate)
        self.assertIn('draft!=null && draft!=savedPrompt', gate)
        self.assertNotIn('vault.', gate)

    def test_save_normalises_only_the_snapshot_it_persisted(self):
        normalise = between(TRANSLATION, 'internal fun normalizeTranslationPrompt(', 'internal fun shouldSaveTranslationPrompt(')
        self.assertIn('value.trim().ifEmpty{DEFAULT_TRANSLATION_PROMPT}', normalise)
        merge = between(TRANSLATION, 'internal fun translationPromptDraftAfterSave(', 'private const val PREVIEW_SAMPLE')
        self.assertIn('if(draft==savingDraft)savedPrompt else draft', merge)
        effect = between(TRANSLATION, 'LaunchedEffect(style,readerEngine,busy,promptDraft,prompt){', 'fun runPreview()')
        self.assertIn('val value=normalizeTranslationPrompt(draft)', effect)
        self.assertIn('if(saved){\n                prompt=value\n                promptDraft=translationPromptDraftAfterSave(promptDraft,draft,value)', effect)
        self.assertIn('catch(e:CancellationException){throw e}', effect)

    def test_preview_captures_current_prompt_before_network_and_invalidates_old_result(self):
        preview = between(TRANSLATION, '    fun runPreview(){', '    val modelOptions=')
        self.assertLess(preview.index('val promptArg=currentStylePrompt()'), preview.index('scope.launch'))
        self.assertIn('language,text,promptArg)', preview)
        self.assertIn('LaunchedEffect(style,prompt,promptDraft,selection,thinking){previewOutput="";previewError=""}', TRANSLATION)

    def test_connection_check_only_reads_model_count(self):
        check = between(TRANSLATION, '    fun test(){', '    fun prepareRemove(){')
        self.assertIn('fetchModels(b,k,requestProtocol,requestModelsUrl,hdr).size', check)
        self.assertIn('testStatus="连接成功 · 获取到${count}个模型"', check)
        for forbidden in ('buildEngine(', 'probeAiService(', 'replaceAiModels(', 'vault.',
                          'models=', 'model=', 'current=', 'key=', 'onChanged(', 'save('):
            self.assertNotIn(forbidden, check)
        self.assertNotIn('probeAiService(', TRANSLATION)

    def test_connection_check_validation_and_safe_errors(self):
        check = between(TRANSLATION, '    fun test(){', '    fun prepareRemove(){')
        self.assertIn('if(b.isEmpty())', check)
        self.assertIn('if(k.isEmpty())', check)
        self.assertIn('val hdr=try{currentHeaders()}', check)
        self.assertIn('catch(e:CancellationException){throw e}', check)
        self.assertNotIn('e.message', check)
        self.assertNotIn('reply', check)
        self.assertNotIn('inputStream', check)
        fetch = between(TRANSPORT, 'internal fun fetchModels(', 'private fun java.net.URI.aiConnection()')
        for required in ('aiModelsEndpoint(base,modelsUrl)', 'key.all{it.code in 33..126}',
                         'validAiHeaderName(n)', 'validAiHeaderValue(v)',
                         'c.instanceFollowRedirects=false', 'throw TranslationHttp(c.responseCode)'):
            self.assertIn(required, fetch)

    def test_connection_ui_explains_scope_without_generation_claims(self):
        self.assertIn('Text(text="测试连接",', TRANSLATION)
        self.assertIn('仅验证模型列表接口及鉴权，不保存配置或更新模型列表，也不保证模型可生成内容。', TRANSLATION)
        self.assertNotIn('发送一条固定测试消息', TRANSLATION)
        self.assertIn('Text(text="获取并保存模型列表",', TRANSLATION)

    def test_explicit_fetch_keeps_failure_before_list_replacement(self):
        fetch = between(TRANSLATION, '    fun fetch(saveAfter:Boolean){', '    fun test(){')
        request = fetch.index('fetchModels(b,k,protocol,modelsUrl.trim(),hdr)')
        validate = fetch.index('replaceAiModels(fetched,model)')
        persist = fetch.index('vault.write(')
        replace = fetch.index('models=nextModels;model=nextModel')
        self.assertLess(request, validate)
        self.assertLess(validate, persist)
        self.assertLess(persist, replace)
        self.assertNotIn('models=', fetch[fetch.index('}catch(e:CancellationException)'):])


if __name__ == '__main__':
    unittest.main()
