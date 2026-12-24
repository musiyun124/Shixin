package app.shixin.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject

private fun testKey(
    slot: Int = 0,
    address: String = "user@example.invalid",
    oauth: Boolean = false,
    generation: String = "gen-1"
) = SettingsAccountKey(slot, address.lowercase(), oauth, generation)

private suspend fun awaitCondition(message: String, condition: () -> Boolean) {
    repeat(2000) {
        if (condition()) return
        yield()
    }
    error("timeout waiting for $message")
}

fun main() {
    // 1. Typed patches only touch their own preference field and normalize like encode().
    run {
        val meta = JSONObject()
            .put("user", "user@example.invalid")
            .put("oauth", false)
            .put("gen", "gen-1")
            .put("key", "secret-password")
            .put("v", 7L)
            .put("last", 100L)
            .put("next", "cursor-value")
            .put("unknown", "keep-me")
            .put("syncMode", "manual")
        SettingsPatch.BccSelf(true).writeTo(meta)
        check(meta.optBoolean("bccSelf"))
        check(meta.optString("syncMode") == "manual")
        SettingsPatch.SyncModeValue("15m").writeTo(meta)
        check(meta.optString("syncMode") == "15m")
        SettingsPatch.AccountName("  Work  ").writeTo(meta)
        check(meta.optString("accountName") == "Work")
        SettingsPatch.SenderNick("  Me  ").writeTo(meta)
        check(meta.optString("senderNick") == "Me")
        SettingsPatch.AutoCache(false).writeTo(meta)
        check(!meta.optBoolean("autoCache"))
        SettingsPatch.NotifyNewMail(false).writeTo(meta)
        check(!meta.optBoolean("notifyNewMail"))
        check(meta.optString("key") == "secret-password")
        check(meta.optLong("v", 0L) == 7L)
        check(meta.optLong("last", 0L) == 100L)
        check(meta.optString("next") == "cursor-value")
        check(meta.optString("unknown") == "keep-me")
        check(meta.getString("user") == "user@example.invalid")
        check(meta.getString("gen") == "gen-1")
        val base = AccountSettings(syncMode = SyncMode.MANUAL.key)
        check(SettingsPatch.SyncModeValue("not-a-mode").applyTo(base).syncMode == SyncMode.MANUAL.key)
        check(SettingsPatch.AccountName("  X  ").applyTo(base).accountName == "X")
    }

    // 2. Immediate optimistic visibility before any worker/save runs.
    run {
        val key = testKey()
        val initial = AccountSettings(bccSelf = false, autoCache = true, notifyNewMail = true)
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val first = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L)
        state = first.state
        check(state.displayFor(key, initial).bccSelf) { "bccSelf must update synchronously" }
        val second = state.enqueue(key, SettingsPatch.AutoCache(false), initial, 0L)
        state = second.state
        val shown = state.displayFor(key, initial)
        check(shown.bccSelf && !shown.autoCache) { "both optimistic edits must remain visible" }
        check(state.head(key)?.revision == first.edit.revision)
    }

    // 3. A/B different fields clicked rapidly are saved FIFO without loss.
    runBlocking {
        val key = testKey()
        val initial = AccountSettings(bccSelf = false, autoCache = true, notifyNewMail = true)
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val saved = mutableListOf<PendingSettingsEdit>()
        val runner = AccountSettingsSaveRunner(
            scope = this,
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            save = { _, edit -> SettingsSaveResult.Saved(edit.revision, initial) },
            onSaved = { _, edit, _ -> saved.add(edit) }
        )
        for (patch in listOf(
            SettingsPatch.BccSelf(true),
            SettingsPatch.AutoCache(false),
            SettingsPatch.NotifyNewMail(false)
        )) {
            val enqueued = state.enqueue(key, patch, initial, 0L)
            state = enqueued.state
            runner.kick(key)
        }
        awaitCondition("three saves") { saved.size == 3 && state.head(key) == null }
        check(saved.map { it.patch } == listOf(
            SettingsPatch.BccSelf(true),
            SettingsPatch.AutoCache(false),
            SettingsPatch.NotifyNewMail(false)
        ))
        val finalCfg = state.displayFor(key, initial)
        check(finalCfg.bccSelf && !finalCfg.autoCache && !finalCfg.notifyNewMail)
        check(state.accounts[key]?.active?.isEmpty() == true)
    }

    // 4. Rapid toggles of the same switch keep every revision in order and end at the last value.
    runBlocking {
        val key = testKey()
        val initial = AccountSettings(bccSelf = false)
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val saved = mutableListOf<Boolean>()
        val runner = AccountSettingsSaveRunner(
            scope = this,
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            save = { _, edit -> SettingsSaveResult.Saved(edit.revision, initial) },
            onSaved = { _, edit, _ -> saved.add((edit.patch as SettingsPatch.BccSelf).value) }
        )
        val enqueued1 = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L)
        state = enqueued1.state
        check(state.displayFor(key, initial).bccSelf)
        val enqueued2 = state.enqueue(key, SettingsPatch.BccSelf(false), initial, 0L)
        state = enqueued2.state
        check(!state.displayFor(key, initial).bccSelf)
        val enqueued3 = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L)
        state = enqueued3.state
        check(state.displayFor(key, initial).bccSelf)
        runner.kick(key)
        awaitCondition("same-field saves") { saved.size == 3 && state.head(key) == null }
        check(saved == listOf(true, false, true))
        check(state.displayFor(key, initial).bccSelf)
    }

    // 5. Head failure rolls back only the failed revision and still saves the later revision.
    runBlocking {
        val key = testKey()
        val initial = AccountSettings(bccSelf = false, autoCache = true)
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val saved = mutableListOf<Long>()
        val failed = mutableListOf<Long>()
        val runner = AccountSettingsSaveRunner(
            scope = this,
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            save = { _, edit ->
                if (edit.revision == 1L) throw IllegalStateException("first failed")
                else SettingsSaveResult.Saved(edit.revision + 10L, initial)
            },
            onSaved = { _, edit, _ -> saved.add(edit.revision) },
            onFailed = { _, edit, result ->
                failed.add(edit.revision)
                check(result.message == SETTINGS_SAVE_FAILED_MESSAGE && result.retryable)
            }
        )
        val first = state.enqueue(key, SettingsPatch.AutoCache(false), initial, 0L)
        state = first.state
        val second = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L)
        state = second.state
        runner.kick(key)
        awaitCondition("head failure and second save") { failed.size == 1 && saved.size == 1 && state.head(key) == null }
        check(failed == listOf(first.edit.revision))
        check(saved == listOf(second.edit.revision))
        val shown = state.displayFor(key, initial)
        check(shown.autoCache == initial.autoCache) { "failed head must roll back" }
        check(shown.bccSelf) { "later revision must remain and be saved" }
    }

    // 6. Second revision failure preserves the first successful revision.
    runBlocking {
        val key = testKey()
        val initial = AccountSettings(bccSelf = false, autoCache = true)
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val saved = mutableListOf<Long>()
        val failed = mutableListOf<Long>()
        val runner = AccountSettingsSaveRunner(
            scope = this,
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            save = { _, edit ->
                if (edit.revision == 2L) SettingsSaveResult.NotSaved("second failed")
                else SettingsSaveResult.Saved(edit.revision + 20L, initial)
            },
            onSaved = { _, edit, _ -> saved.add(edit.revision) },
            onFailed = { _, edit, _ -> failed.add(edit.revision) }
        )
        val first = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L)
        state = first.state
        val second = state.enqueue(key, SettingsPatch.AutoCache(false), initial, 0L)
        state = second.state
        runner.kick(key)
        awaitCondition("second failure") { failed.size == 1 && saved.size == 1 && state.head(key) == null }
        check(saved == listOf(first.edit.revision))
        check(failed == listOf(second.edit.revision))
        val shown = state.displayFor(key, initial)
        check(shown.bccSelf) { "successful first revision must stay" }
        check(shown.autoCache == initial.autoCache) { "failed second revision must roll back" }
    }

    // 7. Stale snapshots do not flicker away confirmed local edits; newer snapshots rebase.
    run {
        val key = testKey()
        val initial = AccountSettings(bccSelf = false, autoCache = true)
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val enqueued = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L)
        state = enqueued.state
        state = state.markSaved(key, enqueued.edit.revision, 5L)
        check(state.displayFor(key, initial).bccSelf)
        // Old snapshot (version 3) still has bccSelf=false, but ack 5 is newer.
        state = state.reconcile(mapOf(key to initial.copy(bccSelf = false)), 3L)
        check(state.displayFor(key, initial).bccSelf) { "old snapshot must not flash back" }
        check(state.accounts[key]?.confirmed?.size == 1)
        // Snapshot at version 5 includes the saved field and drops the local overlay.
        state = state.reconcile(mapOf(key to initial.copy(bccSelf = true)), 5L)
        check(state.displayFor(key, initial).bccSelf)
        check(state.accounts[key]?.confirmed?.isEmpty() == true)
        // A later snapshot with an external change wins after ack is covered.
        state = state.reconcile(mapOf(key to initial.copy(bccSelf = false)), 6L)
        check(!state.displayFor(key, initial).bccSelf) { "newer snapshot must rebase external changes" }
        // A snapshot older than the applied base version is ignored.
        state = state.reconcile(mapOf(key to initial.copy(bccSelf = true)), 4L)
        check(!state.displayFor(key, initial).bccSelf)
        check(state.accounts[key]?.baseVersion == 6L)
    }

    // 8. Pending edits overlay a newer snapshot; once acknowledged they rebase cleanly.
    run {
        val key = testKey()
        val initial = AccountSettings(bccSelf = false, autoCache = true)
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val enqueued = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L)
        state = enqueued.state
        state = state.reconcile(mapOf(key to initial.copy(autoCache = false)), 2L)
        val mixed = state.displayFor(key, initial)
        check(mixed.bccSelf) { "pending edit must overlay a newer snapshot" }
        check(!mixed.autoCache) { "external snapshot field must still be visible" }
        state = state.markSaved(key, enqueued.edit.revision, 3L)
        check(state.displayFor(key, initial).bccSelf)
        state = state.reconcile(mapOf(key to initial.copy(bccSelf = true, autoCache = false)), 4L)
        check(state.displayFor(key, initial).bccSelf)
        check(!state.displayFor(key, initial).autoCache)
        check(state.accounts[key]?.confirmed?.isEmpty() == true)
    }

    // 9. Different generations/identities are isolated, and stale expectedGeneration is rejected.
    run {
        val oldKey = testKey(generation = "gen-old")
        val newKey = oldKey.copy(generation = "gen-new")
        val oldCfg = AccountSettings(accountName = "Old", bccSelf = false)
        val newCfg = AccountSettings(accountName = "New", bccSelf = true)
        val oldAccount = Account(
            slot = oldKey.slot, address = oldKey.address, more = false, last = 0L,
            messages = emptyList(), oauth = oldKey.oauth, settings = oldCfg, generation = oldKey.generation
        )
        val newAccount = oldAccount.copy(settings = newCfg, generation = newKey.generation)
        check(oldAccount.settingsKey() == oldKey)
        check(newAccount.settingsKey() == newKey)
        var state = AccountSettingsOptimismState().reconcile(mapOf(oldKey to oldCfg), 0L)
        val enqueued = state.enqueue(oldKey, SettingsPatch.BccSelf(true), oldCfg, 0L)
        state = enqueued.state
        check(state.displayFor(oldKey, oldCfg).bccSelf)
        // Old account removed and recreated with a new generation: new state is untouched.
        state = state.reconcile(mapOf(newKey to newCfg), 1L)
        check(state.accounts[oldKey] == null)
        check(state.displayFor(newKey, newCfg) == newCfg)
        check(!state.hasPending(newKey))
        // Late ack/failure of the old revision cannot mutate the new generation.
        state = state.markSaved(oldKey, enqueued.edit.revision, 2L)
        state = state.markFailed(oldKey, enqueued.edit.revision)
        check(state.displayFor(newKey, newCfg) == newCfg)
        val newIdent = AccountIdentity(newKey.address, false, "gen-new")
        check(!settingsIdentityMatches(newIdent, oldKey.address, false, "gen-old"))
        check(settingsIdentityMatches(newIdent, "USER@example.invalid", false, "gen-new"))
        check(!settingsIdentityMatches(newIdent, oldKey.address, true, "gen-new"))
        check(!settingsIdentityMatches(null, oldKey.address, false, "gen-new"))
        check(settingsIdentityMatches(
            AccountIdentity("legacy@example.invalid", false, ""),
            "legacy@example.invalid", false, ""
        ))
    }

    // 10. Worker is single-flight per account, ignores duplicate kicks, preserves order,
    // and other accounts proceed independently while one is blocked.
    runBlocking {
        val keyA = testKey(slot = 0, address = "a@example.invalid", generation = "gen-a")
        val keyB = testKey(slot = 1, address = "b@example.invalid", generation = "gen-b")
        val cfg = AccountSettings()
        var state = AccountSettingsOptimismState().reconcile(mapOf(keyA to cfg, keyB to cfg), 0L)
        val firstStarted = CompletableDeferred<Long>()
        val releaseFirst = CompletableDeferred<Unit>()
        val savedA = mutableListOf<Long>()
        val savedB = mutableListOf<Long>()
        var activeA = 0
        var maxActiveA = 0
        val runner = AccountSettingsSaveRunner(
            scope = this,
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            save = { key, edit ->
                if (key == keyA) {
                    activeA++
                    maxActiveA = maxOf(maxActiveA, activeA)
                    if (edit.revision == 1L) {
                        firstStarted.complete(edit.revision)
                        releaseFirst.await()
                    }
                    activeA--
                    SettingsSaveResult.Saved(edit.revision, cfg)
                } else {
                    SettingsSaveResult.Saved(edit.revision, cfg)
                }
            },
            onSaved = { key, edit, _ ->
                if (key == keyA) savedA.add(edit.revision) else savedB.add(edit.revision)
            }
        )
        val a1 = state.enqueue(keyA, SettingsPatch.BccSelf(true), cfg, 0L); state = a1.state
        val a2 = state.enqueue(keyA, SettingsPatch.AutoCache(false), cfg, 0L); state = a2.state
        val a3 = state.enqueue(keyA, SettingsPatch.NotifyNewMail(false), cfg, 0L); state = a3.state
        val b1 = state.enqueue(keyB, SettingsPatch.BccSelf(true), cfg, 0L); state = b1.state
        runner.kick(keyA)
        runner.kick(keyA)
        runner.kick(keyA)
        runner.kick(keyB)
        check(firstStarted.await() == a1.edit.revision)
        awaitCondition("other account completes independently") { savedB == listOf(b1.edit.revision) }
        repeat(5) { yield() }
        check(savedA.isEmpty()) { "blocked account must still be single-flight" }
        check(maxActiveA == 1)
        releaseFirst.complete(Unit)
        awaitCondition("account A drains in order") { savedA.size == 3 && state.head(keyA) == null }
        check(savedA == listOf(a1.edit.revision, a2.edit.revision, a3.edit.revision))
        check(maxActiveA == 1)
    }

    // 11. Cancellation is rethrown, never reported as a save failure, and leaves the revision retryable.
    runBlocking {
        val key = testKey()
        val initial = AccountSettings()
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val enqueued = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L)
        state = enqueued.state
        var failed = 0
        val started = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        val parent = Job()
        val scope = CoroutineScope(parent + Dispatchers.Unconfined)
        val runner = AccountSettingsSaveRunner(
            scope = scope,
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            save = { _, _ ->
                started.complete(Unit)
                hold.await()
                SettingsSaveResult.Saved(1L, initial)
            },
            onFailed = { _, _, _ -> failed++ }
        )
        runner.kick(key)
        check(started.isCompleted)
        parent.cancel(CancellationException("activity destroyed"))
        parent.join()
        check(failed == 0) { "cancellation must not call onFailed" }
        check(state.head(key)?.revision == enqueued.edit.revision) { "cancelled revision stays retryable" }
        // A later runner/scope can still save the pending revision.
        var saved = 0
        val retry = AccountSettingsSaveRunner(
            scope = this,
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            save = { _, edit -> SettingsSaveResult.Saved(9L, initial) },
            onSaved = { _, _, _ -> saved++ }
        )
        retry.kick(key)
        awaitCondition("retry after cancellation") { saved == 1 && state.head(key) == null }
        check(state.displayFor(key, initial).bccSelf)
    }

    // 12. Only relevant settings trigger alert service/permission side effects.
    run {
        check(!settingsFieldAffectsAlertService(SettingsField.ACCOUNT_NAME))
        check(!settingsFieldAffectsAlertService(SettingsField.SENDER_NICK))
        check(!settingsFieldAffectsAlertService(SettingsField.BCC_SELF))
        check(settingsFieldAffectsAlertService(SettingsField.AUTO_CACHE))
        check(settingsFieldAffectsAlertService(SettingsField.NOTIFY_NEW_MAIL))
        check(settingsFieldAffectsAlertService(SettingsField.SYNC_MODE))
        val manualOff = AccountSettings(notifyNewMail = false, syncMode = SyncMode.MANUAL.key)
        val manualOn = manualOff.copy(notifyNewMail = true)
        val scheduled = manualOn.copy(syncMode = SyncMode.MIN15.key)
        val scheduledOff = manualOff.copy(syncMode = SyncMode.MIN15.key)
        val scheduledOn = scheduledOff.copy(notifyNewMail = true)
        check(shouldPromptNotificationPermission(
            SettingsField.NOTIFY_NEW_MAIL, scheduledOff, scheduledOn, false, 33
        ))
        check(!shouldPromptNotificationPermission(
            SettingsField.NOTIFY_NEW_MAIL, manualOff, manualOn, false, 33
        ))
        check(!shouldPromptNotificationPermission(
            SettingsField.NOTIFY_NEW_MAIL, scheduledOn, scheduledOn, false, 33
        ))
        check(!shouldPromptNotificationPermission(
            SettingsField.BCC_SELF, scheduledOff, scheduledOn, false, 33
        ))
        check(!shouldPromptNotificationPermission(
            SettingsField.NOTIFY_NEW_MAIL, scheduledOff, scheduledOn, true, 33
        ))
        check(!shouldPromptNotificationPermission(
            SettingsField.NOTIFY_NEW_MAIL, scheduledOff, scheduledOn, false, 32
        ))
        check(shouldPromptNotificationPermission(
            SettingsField.SYNC_MODE, manualOn, scheduled, false, 33
        ))
        check(!shouldPromptNotificationPermission(
            SettingsField.SYNC_MODE, manualOff, manualOff.copy(syncMode = SyncMode.MIN15.key), false, 33
        ))
        check(!shouldPromptNotificationPermission(
            SettingsField.SYNC_MODE, scheduled, scheduled.copy(syncMode = SyncMode.HOUR1.key), false, 33
        ))
    }

    // 13. Callback exceptions are isolated: FIFO continues, saved state stays saved,
    // and diagnostics cannot themselves break the queue.
    runBlocking {
        val key = testKey()
        val initial = AccountSettings(bccSelf = false, autoCache = true, notifyNewMail = true)
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val saved = mutableListOf<Long>()
        val failed = mutableListOf<Long>()
        val diagnostics = mutableListOf<Pair<String, Long>>()
        val runner = AccountSettingsSaveRunner(
            scope = this,
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            save = { _, edit ->
                if (edit.revision == 2L) throw IllegalStateException("second persist failed")
                SettingsSaveResult.Saved(edit.revision + 100L, initial)
            },
            onSaved = { _, edit, _ ->
                saved.add(edit.revision)
                if (edit.revision == 1L) throw IllegalStateException("onSaved failed")
            },
            onFailed = { _, edit, _ ->
                failed.add(edit.revision)
                if (edit.revision == 2L) throw IllegalStateException("onFailed failed")
            },
            onCallbackFailed = { _, edit, phase, _ ->
                diagnostics.add(phase to edit.revision)
                if (edit.revision == 1L) throw IllegalStateException("diagnostic failed")
            }
        )
        val e1 = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L); state = e1.state
        val e2 = state.enqueue(key, SettingsPatch.AutoCache(false), initial, 0L); state = e2.state
        val e3 = state.enqueue(key, SettingsPatch.NotifyNewMail(false), initial, 0L); state = e3.state
        runner.kick(key)
        awaitCondition("callbacks isolated") {
            saved == listOf(e1.edit.revision, e3.edit.revision) &&
                failed == listOf(e2.edit.revision) &&
                state.head(key) == null
        }
        check(diagnostics == listOf("onSaved" to e1.edit.revision, "onFailed" to e2.edit.revision))
        val shown = state.displayFor(key, initial)
        check(shown.bccSelf) { "saved revision must not roll back after callback failure" }
        check(shown.autoCache == initial.autoCache) { "failed revision must roll back" }
        check(!shown.notifyNewMail) { "later revision must still be saved" }
    }

    // 14. CancellationException from a callback still cancels the drain and leaves later revisions pending.
    runBlocking {
        val key = testKey()
        val initial = AccountSettings()
        var state = AccountSettingsOptimismState().reconcile(mapOf(key to initial), 0L)
        val e1 = state.enqueue(key, SettingsPatch.BccSelf(true), initial, 0L); state = e1.state
        val e2 = state.enqueue(key, SettingsPatch.AutoCache(false), initial, 0L); state = e2.state
        val saved = mutableListOf<Long>()
        var diagnostics = 0
        val parent = Job()
        val runner = AccountSettingsSaveRunner(
            scope = CoroutineScope(parent + Dispatchers.Unconfined),
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            save = { _, edit -> SettingsSaveResult.Saved(edit.revision + 100L, initial) },
            onSaved = { _, edit, _ ->
                saved.add(edit.revision)
                throw CancellationException("callback cancelled")
            },
            onCallbackFailed = { _, _, _, _ -> diagnostics++ }
        )
        runner.kick(key)
        awaitCondition("callback cancellation") { saved == listOf(e1.edit.revision) }
        repeat(5) { yield() }
        check(state.head(key)?.revision == e2.edit.revision) { "later revision must remain pending" }
        check(state.hasPending(key)) { "later revision must remain queued" }
        check(diagnostics == 0) { "cancellation is not a callback failure" }
        parent.cancel()
    }

    // 15. Shared side-effect decision uses the current persisted identity/settings, not the old patch.
    run {
        val currentOn = AccountSettings(notifyNewMail = true, syncMode = SyncMode.MIN15.key)
        val notifyDecision = settingsSideEffectDecision(
            SettingsField.NOTIFY_NEW_MAIL, currentOn, identityMatches = true
        )
        check(notifyDecision != null)
        check(!notifyDecision.suppressPending) { "delayed old notifyOff must not suppress when current is on" }
        check(notifyDecision.syncMode == null)
        check(notifyDecision.refreshAlerts)
        val currentOff = currentOn.copy(notifyNewMail = false)
        val offDecision = settingsSideEffectDecision(
            SettingsField.NOTIFY_NEW_MAIL, currentOff, identityMatches = true
        )
        check(offDecision?.suppressPending == true)
        val staleDecision = settingsSideEffectDecision(
            SettingsField.SYNC_MODE, currentOn, identityMatches = false
        )
        check(staleDecision == null) { "stale generation must not run any side effect" }
        val staleNotify = settingsSideEffectDecision(
            SettingsField.NOTIFY_NEW_MAIL, currentOff, identityMatches = false
        )
        check(staleNotify == null)
        val newIdent = AccountIdentity("user@example.invalid", false, "gen-new")
        val oldKey = testKey(generation = "gen-old")
        check(!settingsIdentityMatches(newIdent, oldKey.address, oldKey.oauth, oldKey.generation))
        val syncDecision = settingsSideEffectDecision(
            SettingsField.SYNC_MODE, currentOn.copy(syncMode = SyncMode.HOUR1.key), identityMatches = true
        )
        check(syncDecision != null)
        check(syncDecision.syncMode == SyncMode.HOUR1.key) { "syncMode must use current cfg, not old patch" }
        check(!syncDecision.suppressPending)
        check(syncDecision.refreshAlerts)
        check(settingsSideEffectDecision(SettingsField.ACCOUNT_NAME, currentOn, true) == null)
    }

    // 16. Shared persistence classification: post-save failure stays Saved with warning; only persist failure is NotSaved.
    run {
        val before = AccountSettings(bccSelf = false)
        val after = before.copy(bccSelf = true)
        val postFailure = finishSettingsSave(
            persist = { SettingsPersisted(before, after, 42L) },
            postSave = { throw IllegalStateException("routing failed") }
        )
        check(postFailure is SettingsSaveResult.Saved)
        check(postFailure.ackVersion == 42L)
        check(postFailure.before == before)
        check(postFailure.sideEffectWarning == SETTINGS_SIDE_EFFECT_FAILED_MESSAGE)
        var postRan = false
        val postOk = finishSettingsSave(
            persist = { SettingsPersisted(before, after, 43L) },
            postSave = { persisted ->
                check(persisted.current == after)
                postRan = true
            }
        )
        check(postOk is SettingsSaveResult.Saved && postOk.sideEffectWarning == null && postRan)
        val changed = finishSettingsSave(persist = { throw AccountChanged() })
        check(changed is SettingsSaveResult.NotSaved && changed.message == SETTINGS_ACCOUNT_CHANGED_MESSAGE)
        val failed = finishSettingsSave(persist = { throw IllegalStateException("db failed") })
        check(failed is SettingsSaveResult.NotSaved)
        check(failed.message == SETTINGS_SAVE_FAILED_MESSAGE && failed.retryable)
        var cancelled = false
        try {
            finishSettingsSave(persist = { throw CancellationException("persist cancelled") })
        } catch (e: CancellationException) {
            cancelled = true
        }
        check(cancelled) { "persist CancellationException must be rethrown" }
        cancelled = false
        try {
            finishSettingsSave(
                persist = { SettingsPersisted(before, after, 44L) },
                postSave = { throw CancellationException("post cancelled") }
            )
        } catch (e: CancellationException) {
            cancelled = true
        }
        check(cancelled) { "post-save CancellationException must be rethrown" }
    }

    println("Account settings optimism: immediate UI, FIFO patch saves, rollback, snapshots, generations and cancellation OK")
}
