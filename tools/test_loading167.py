#!/usr/bin/env python3
"""167 source-wiring gates only: no Compose execution, JVM, network or device.

These assertions supplement (never replace) the production-policy JUnit tests run
by CI. They guard retention, entry routing, delayed presentation, configuration
cache invalidation and the existing explicit/cancellable AI request boundaries.
"""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'app/src/main/kotlin/app/shixin/mail'


def source(name):
    return (SOURCE / name).read_text(encoding='utf-8')


def between(text, start, end):
    return text.split(start, 1)[1].split(end, 1)[0]


class Loading167SourceTests(unittest.TestCase):
    def test_activity_scoped_storage_uses_application_context_without_saved_snapshot(self):
        model = source('MailStartupViewModel.kt')
        activity = source('MainActivity.kt')
        self.assertIn('AndroidViewModel(application)', model)
        self.assertIn('Accounts(application.applicationContext)', model)
        self.assertIn('val retained = MailStartupState()', model)
        self.assertIn('ViewModelProvider(this)[MailStartupViewModel::class.java]', activity)
        self.assertIn('stores=startupModel.stores', activity)
        for forbidden in ('SavedStateHandle', 'Activity)', 'rememberSaveable'):
            self.assertNotIn(forbidden, model)
        self.assertIn('startupModel.retained.presentation(MailDataBus.version.value)', activity)
        self.assertIn('mutableStateOf(startup.baseline.snapshot)', activity)
        self.assertIn('mutableStateOf(startup.ready)', activity)

    def test_retained_baseline_is_unknown_on_new_process_and_requires_exact_bus_version(self):
        state = source('MailStartupState.kt')
        self.assertIn('MailBaseline(InboxSnapshot(emptyList()), -1L)', state)
        self.assertRegex(state, r'ready\s*=\s*baseline.version\s*>=\s*0L\s*&&\s*baseline.version\s*==\s*busVersion')
        self.assertIn('if (version < 0L || version < baseline.version) return false', state)
        self.assertIn('private set', state)
        self.assertIn('baseline = MailBaseline(snapshot, version)', state)
        self.assertIn('if (ready) baselineVersion else minOf(baselineVersion, busVersion - 1L)', state)
        for forbidden in ('object MailStartupState', 'companion object', 'SavedStateHandle'):
            self.assertNotIn(forbidden, state)

    def test_only_gate_accepted_disk_results_publish_retained_baseline(self):
        activity = source('MainActivity.kt')
        self.assertEqual(activity.count('retained.acceptDiskSnapshot('), 1)
        apply = between(activity, 'fun applyLoadedSnapshot(', 'var optimisticEpoch')
        self.assertLess(apply.index('retained.acceptDiskSnapshot(next, version)'), apply.index('snapshot = next'))
        self.assertIn('baseline = startupModel.retained.baseline', apply)
        self.assertRegex(activity, r'ReloadOutcome.APPLIED\s*->\s*if\(loaded!=null\)\s*\{\s*applyLoadedSnapshot\(loaded,request.version\)')
        self.assertIn('if(accepted){applyLoadedSnapshot(result.second,result.third);ready=true}', activity)
        self.assertIn('if(reloadGate.tryApplySnapshot(', activity)
        self.assertIn('optimisticInbox.begin(snapshot,edit)', activity)
        # Speculative mutation is separate from the retained disk-only publication.
        optimistic = between(activity, 'snapshot=optimisticInbox.begin(snapshot,edit)', 'fun update(x:Letter')
        self.assertNotIn('retained.', optimistic)

    def test_unknown_failure_and_last_account_removal_cannot_open_business_navigation(self):
        activity = source('MainActivity.kt')
        policy = source('AppEntryPolicy.kt')
        self.assertIn('appEntryState(ready, busy, accounts.size)', activity)
        self.assertIn('if (!loaded)', policy)
        self.assertIn('if (loading) AppEntryState.LOADING else AppEntryState.LOAD_FAILED', policy)
        self.assertIn('else if (accountCount > 0) AppEntryState.MAIN else AppEntryState.ADD_ACCOUNT', policy)
        root = activity.rsplit('when (entryState) {', 1)[1]
        main = between(root, 'AppEntryState.MAIN -> {', 'AppEntryState.ADD_ACCOUNT -> {')
        self.assertIn('PredictiveBackNavDisplay(', main)
        self.assertNotIn('PredictiveBackNavDisplay(', root.split('AppEntryState.ADD_ACCOUNT -> {', 1)[1])
        add = between(root, 'AppEntryState.ADD_ACCOUNT -> {', 'AppEntryState.LOADING -> {')
        self.assertIn('AccountSetup(', add)
        self.assertNotIn('render(', add)
        routing = between(activity, 'LaunchedEffect(entryState) {', 'fun batch(')
        for reset in ('while (stack.size > 1)', 'page = 0', 'editor = null', 'contactOverlay = null'):
            self.assertIn(reset, routing)
        self.assertIn('entryState!=AppEntryState.MAIN || !ready || busy', activity)

    def test_delayed_helper_resets_synchronously_and_checks_cancellation(self):
        helper = source('LoadingPresentation.kt')
        self.assertIn('delayMillis: Long = 200L', helper)
        self.assertIn('remember(loading, key, delayMillis) { mutableStateOf(false) }', helper)
        self.assertIn('LaunchedEffect(loading, key, delayMillis)', helper)
        self.assertLess(helper.index('delay(delayMillis.coerceAtLeast(0L))'), helper.index('ensureActive()'))
        self.assertLess(helper.index('ensureActive()'), helper.index('elapsed.value = true'))
        self.assertIn('return loading && elapsed.value', helper)
        self.assertNotIn('GlobalScope', helper)

    def test_startup_and_local_list_only_delay_loading_presentation(self):
        activity = source('MainActivity.kt')
        self.assertIn('rememberDelayedLoading(entryState == AppEntryState.LOADING, initialAttempt)', activity)
        self.assertIn('rememberDelayedLoading(localListPreparing, pager)', activity)
        root = activity.rsplit('when (entryState) {', 1)[1]
        loading = between(root, 'AppEntryState.LOADING -> {', 'AppEntryState.LOAD_FAILED -> {')
        self.assertIn('if (showStartupLoading)', loading)
        self.assertNotIn('ready=true', loading)
        self.assertNotIn('delay(', loading)
        failed = root.split('AppEntryState.LOAD_FAILED -> {', 1)[1]
        self.assertIn('Action("重试", true)', failed)

    def test_memory_cache_handles_absence_migration_and_failure_without_stale_publication(self):
        cache = source('ConfigurationMemoryCache.kt')
        self.assertIn('values.containsKey(key)', cache)
        self.assertIn('val started = revision', cache)
        self.assertIn('val result = loader()', cache)
        self.assertIn('transactionDepth == 0 && revision == started', cache)
        self.assertIn('values = values + (key to result)', cache)
        self.assertIn('fun <T> peek(key: Any): T? = if (transactionDepth == 0) values[key] as T? else null', cache)
        self.assertIn('@Volatile private var values:', cache)
        self.assertIn('fun <T> locked(action: () -> T): T = synchronized(monitor)', cache)
        self.assertNotIn('catch', cache)  # A failed loader cannot become cached absence.

    def test_write_delete_remove_trim_and_transaction_invalidate_the_same_cache(self):
        vault = source('LocalVault.kt')
        for start, end in (
            ('fun write(', 'private fun writeStored('),
            ('fun delete(', 'fun <R> atomic('),
            ('fun removeKind(', '// Keep the newest'),
            ('fun trimKind(', 'private fun trimStoredKind('),
        ):
            self.assertIn('configurationMemory.mutate', between(vault, start, end))
        self.assertIn('fun <R> atomic(action: () -> R): R = configurationMemory.transaction', vault)
        cache = source('ConfigurationMemoryCache.kt')
        mutate = between(cache, 'fun <T> mutate(', 'fun <T> transaction(')
        self.assertEqual(mutate.count('invalidate()'), 2)
        self.assertIn('finally { invalidate() }', mutate)
        transaction = cache.split('fun <T> transaction(', 1)[1]
        self.assertIn('transactionDepth++', transaction)
        self.assertIn('transactionDepth--', transaction)
        self.assertIn('finally', transaction)
        # Only configuration writes invalidate: unrelated mail/contact transactions
        # must not evict valid configuration on every refresh. Transaction-local
        # reads bypass publication, and mutate() clears before/after rollback.
        self.assertIn('transactionDepth == 0 && values.containsKey(key)', cache)
        self.assertIn('transactionDepth == 0 && revision == started', cache)

    def test_ai_snapshot_and_row_cache_only_hold_configuration_not_generated_mail(self):
        service = source('AiService.kt')
        vault = source('LocalVault.kt')
        data = between(service, 'internal data class AiConfigurationSnapshot(', 'private object AiConfigurationSnapshotKey')
        for forbidden in ('Letter', 'InboxSnapshot', 'Draft', 'AiSummarySession', 'output:', 'result:'):
            self.assertNotIn(forbidden, data)
        self.assertIn('vault.configurationMemory.peek(AiConfigurationSnapshotKey)', service)
        self.assertIn('vault.configurationMemory.read(AiConfigurationSnapshotKey)', service)
        policy = source('ConfigurationRoutePolicy.kt')
        self.assertIn('owner == "app"', policy)
        rows = between(policy, 'fun cachesRow(', '// SETTINGS refs')
        self.assertIn('kind == CONFIG', rows)
        self.assertIn('kind == SETTINGS', rows)
        for allowed in ('ref.startsWith("ai-")', 'ref.startsWith("translation-")',
                        'ref == "reader_translation_engine"'):
            self.assertIn(allowed, rows)
        self.assertNotIn('AI_SUMMARY_KIND', policy)
        self.assertNotIn('TRANSLATION)', policy)
        self.assertNotIn('DRAFT', policy)

    def test_summary_and_reply_revalidate_before_upload_and_preserve_cancel_boundaries(self):
        ui = source('AiMailUi.kt')
        summary = between(ui, 'private fun AiDetailsSummaryContent(', 'internal fun AiReplyInlineAssistant(')
        reply = ui.split('internal fun AiReplyInlineAssistant(', 1)[1]
        for task, block in (('SUMMARY', summary), ('REPLY', reply)):
            request = block.split('fun startRequest()', 1)[1]
            before_upload = request.split('requestAiMail(', 1)[0]
            self.assertTrue(
                f'loadAiTaskSelection(vault, AiTask.{task})' in before_upload or
                f'loadAiConfiguration(vault).tasks.getValue(AiTask.{task})' in before_upload,
                f'{task} must reload current configuration before upload',
            )
            self.assertIn('val verified = withContext', before_upload)
            self.assertIn('aiEngineSignature(', before_upload)
            self.assertIn('val text = withContext(Dispatchers.IO)', before_upload)
            if task == 'SUMMARY':
                self.assertIn('ensureActive()', before_upload)
            self.assertGreaterEqual(before_upload.count('aiSummaryGeneration() != generation'), 2)
            self.assertIn('requestJob?.cancel()', block)
            self.assertIn('Lifecycle.Event.ON_STOP) cancelRequest()', block)
            self.assertIn('catch (e: CancellationException)', block)
            self.assertRegex(block, r'catch \(e: CancellationException\)\s*\{\s*throw e')
        self.assertIn('onDispose { cancelRequest(discard = true) }', summary)
        self.assertIn('LaunchedEffect(active) { if (!active) cancelRequest() }', summary)

    def test_ai_uses_warm_configuration_for_display_but_never_for_request_permission(self):
        ui = source('AiMailUi.kt')
        settings = source('AiSettingsUi.kt')
        self.assertEqual(ui.count('peekAiConfiguration(vault)?.tasks?.get('), 2)
        self.assertEqual(ui.count('rememberDelayedLoading(loadingConfig && config == null && accepted == null, vault)'), 2)
        self.assertIn('rememberDelayedLoading(preparing, contextKey)', ui)
        self.assertGreaterEqual(settings.count('peekAiConfiguration(vault)'), 2)
        self.assertIn('rememberDelayedLoading(!loaded && error.isBlank(), vault)', settings)
        self.assertIn('rememberDelayedLoading(!loaded && error.isBlank(), task)', settings)
        for block in (
            between(ui, 'private fun AiDetailsSummaryContent(', 'internal fun AiReplyInlineAssistant('),
            ui.split('private fun AiReplyInlineContent(', 1)[1],
        ):
            # A warm display has no prepared body/fingerprint/request generation yet.
            self.assertRegex(block, r'var config by remember \{ mutableStateOf<Ai(?:Summary|Reply)Config\?>\(null\) \}')
            request = block.split('fun startRequest()', 1)[1]
            self.assertIn('val cfg = config ?: return', request)
            self.assertIn('loadingConfig', request)
        self.assertIn('if (showPreparing)', ui)
        self.assertIn('showLoadingConfig && session.output == null && !session.running', ui)

    def test_refs_enumeration_does_not_cache_settings_or_bypass_bulk_invalidation(self):
        vault = source('LocalVault.kt')
        policy = source('ConfigurationRoutePolicy.kt')
        refs = between(vault, 'fun refs(', 'fun delete(')
        self.assertIn('ConfigurationRoutePolicy.cachesRefs(owner, kind)', refs)
        self.assertIn('configurationMemory.read(ConfigRefs(owner, kind), load)', refs)
        self.assertIn('fun cachesRefs(owner: String, kind: String): Boolean = owner == "app" && kind == CONFIG', policy)
        for start, end in (('fun read(', 'fun write('), ('fun write(', 'private fun writeStored('),
                           ('fun delete(', 'fun <R> atomic(')):
            self.assertIn('ConfigurationRoutePolicy.cachesRow(owner, kind, ref)', between(vault, start, end))
        for start, end in (('fun removeKind(', '// Keep the newest'),
                           ('fun trimKind(', 'private fun trimStoredKind(')):
            self.assertIn('ConfigurationRoutePolicy.invalidatesKind(owner, kind)', between(vault, start, end))
        bulk = policy.split('fun invalidatesKind(', 1)[1]
        self.assertIn('owner == "app" && (kind == CONFIG || kind == SETTINGS)', bulk)

    def test_strict_provider_storage_does_not_validate_all_unused_provider_credentials(self):
        engine = source('Translate.kt')
        read = between(engine, 'internal fun readStored(', 'internal fun decodeStored(')
        self.assertIn('checkNotNull(vault.read(', read)
        self.assertIn('decodeStored(id, raw)', read)
        for forbidden in ('runCatching', 'getOrDefault', 'mapNotNull', '.filter', 'Engine.create', 'engine.endpoint'):
            self.assertNotIn(forbidden, read)
        decode = between(engine, 'internal fun decodeStored(', '// Management-only path:')
        self.assertIn('JSONObject(raw)', decode)
        self.assertIn('o.has(field) && o.get(field) is String', decode)
        self.assertIn('o.getJSONArray("models")', decode)
        self.assertIn('models.get(it) is String', decode)
        self.assertIn('headers.getJSONArray(i)', decode)
        self.assertIn('pair.length()==2 && pair.get(0) is String && pair.get(1) is String', decode)
        self.assertIn('return decode(id,o)', decode)
        for forbidden in ('key.isNotBlank', 'engine.endpoint', 'Engine.create', 'catch'):
            self.assertNotIn(forbidden, decode)

    def test_unreadable_provider_management_is_explicit_rechecked_and_never_partial_snapshot(self):
        engine = source('Translate.kt')
        settings = source('AiSettingsUi.kt')
        management = engine.split('internal fun unreadableIds(', 1)[1].split('\n    }\n}', 1)[0]
        self.assertIn('vault.configurationMemory.locked', management)
        self.assertIn('decodeStored(id,checkNotNull(vault.read(', management)
        self.assertIn('catch (_: Exception) { true }', management)
        self.assertNotIn('unreadableIds(', source('AiService.kt'))
        self.assertIn('if (!loaded || unreadableIds.isNotEmpty())', settings)
        self.assertIn('Action("删除此损坏记录", !busy', settings)
        self.assertIn('check(id in Engine.unreadableIds(vault))', settings)
        self.assertIn('vault.delete("app", LocalVault.CONFIG, id)', settings)
        self.assertIn('不会跳过记录并切换到其他服务', settings)

    def test_unreadable_record_delete_requires_confirmation_and_locked_id_revalidation(self):
        settings = source('AiSettingsUi.kt')
        services = between(settings, '@Composable internal fun AiServicesSettings(',
                           'private data class AiTaskPageState(')
        recovery = between(services, 'if (!loaded || unreadableIds.isNotEmpty()) {',
                           '    val configs = state.configs')
        self.assertIn('var removeUnreadable by remember(vault) { mutableStateOf<String?>(null) }', services)
        # Only an explicitly selected unreadable row can arm this confirmation;
        # clicking the row itself must not delete anything.
        self.assertRegex(recovery, r'unreadableIds\.forEachIndexed \{ index, id ->[\s\S]*?'
                         r'Action\("删除此损坏记录", !busy,[^\n]*\) \{\s*'
                         r'removeUnreadable = id\s*\}')
        self.assertEqual(services.count('removeUnreadable = id'), 1)
        row = recovery.split('removeUnreadable?.let { id ->', 1)[0]
        self.assertNotIn('vault.delete(', row)
        self.assertNotIn('Confirm(', row)
        confirmation = between(recovery, 'removeUnreadable?.let { id ->',
                               '        Action("重试", !busy')
        self.assertIn('Confirm("删除损坏的 AI 服务记录？",', confirmation)
        self.assertIn('仅删除编号 ${id.take(80)} 对应的本地服务配置和凭据，不修改其他服务或译文缓存。', confirmation)
        self.assertRegex(confirmation, r'"删除", \{ removeUnreadable = null \}\) \{\s*'
                         r'removeUnreadable = null\s*if \(!busy\) \{\s*busy = true')
        # Re-read the unreadable IDs under the same lock as the exact-ID delete;
        # a stale confirmation must never remove a subsequently repaired record.
        self.assertRegex(confirmation, r'withContext\(Dispatchers.IO\) \{\s*'
                         r'vault\.configurationMemory\.locked \{\s*'
                         r'check\(id in Engine\.unreadableIds\(vault\)\)\s*'
                         r'vault\.delete\("app", LocalVault.CONFIG, id\)\s*\}')
        self.assertEqual(services.count('vault.delete('), 1)
        self.assertEqual(services.count('Confirm('), 1)
        for forbidden in ('vault.removeKind(', 'vault.trimKind(', 'clearAiSummaries(',
                          'vault.clearTranslations('):
            self.assertNotIn(forbidden, services)
        self.assertIn('catch (e: CancellationException) { throw e }', confirmation)
        self.assertIn('记录可能已变化或删除失败，请重新读取后再试', confirmation)
        self.assertRegex(confirmation, r'finally \{ busy = false \}\s*reload\(\)')
        self.assertRegex(recovery, r'Action\("重试", !busy,[^\n]*\) \{ reload\(\) \}\s*return\s*\}')

    def test_translation_panel_has_no_invalid_selection_fallback_and_rechecks_each_upload(self):
        policy = source('TranslationSelectionPolicy.kt')
        panel = source('TranslationUi.kt').split('@Composable internal fun TranslationPanel(', 1)[1]
        engine = source('Translate.kt')
        self.assertIn('selection ?: return null', policy)
        self.assertIn('engines.firstOrNull { it.id == chosen.id } ?: return null', policy)
        self.assertIn('model.isBlank() || model !in stored.models', policy)
        self.assertIn('it.encode() == expected.encode()', policy)
        self.assertIn('revision == currentRevision', policy)
        self.assertIn('translationPanelSelection(engines,selection)', panel)
        self.assertIn('verifyConfiguration={verify(chosen,revision)}', panel)
        self.assertIn('latestEngine?.encode()==chosen.encode()', panel)
        self.assertIn('outputRevision=revision', panel)
        self.assertIn('withContext(Dispatchers.IO){verify(chosen,revision)}', panel)
        self.assertIn('val latestApplyDraft by rememberUpdatedState(applyDraft)', panel)
        self.assertIn('requestJob?.cancel()', panel)
        request = between(engine, 'private fun request(', 'private suspend fun requestStreaming(')
        streaming = between(engine, 'private suspend fun requestStreaming(', 'private suspend fun requestWithStream(')
        self.assertLess(request.index('verifyConfiguration()'), request.index('outputStream'))
        self.assertLess(streaming.index('verifyConfiguration()'), streaming.index('outputStream'))
        self.assertIn('verifyConfiguration:()->Unit = {}', engine)

    def test_summary_remains_explicit_transient_and_does_not_pollute_configuration_cache(self):
        ui = source('AiMailUi.kt')
        summary = between(ui, 'private fun AiDetailsSummaryContent(', 'internal fun AiReplyInlineAssistant(')
        before_request = summary.split('fun startRequest()', 1)[0]
        self.assertNotIn('requestAiMail(', before_request)
        self.assertNotIn('session.begin(', before_request)
        self.assertIn('mutableStateOf(AiSummarySession())', summary)
        self.assertEqual(summary.count('requestAiMail('), 1)
        self.assertEqual(summary.count('startRequest()'), 2)
        for forbidden in ('rememberSaveable', 'vault.write(', 'storeAiSummary(', 'loadAiSummary(', 'aiSummaryRef('):
            self.assertNotIn(forbidden, summary)
        self.assertNotIn('AiSummarySession', source('ConfigurationMemoryCache.kt'))


if __name__ == '__main__':
    unittest.main(verbosity=2)
