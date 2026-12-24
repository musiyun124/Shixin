package app.shixin.mail

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

// Pure, typed settings edits shared by the optimistic UI and the save worker.
// Each patch owns exactly one account preference field and never touches
// credentials, identity or sync cursors.
internal enum class SettingsField(val metaKey: String) {
    ACCOUNT_NAME("accountName"),
    SENDER_NICK("senderNick"),
    BCC_SELF("bccSelf"),
    AUTO_CACHE("autoCache"),
    NOTIFY_NEW_MAIL("notifyNewMail"),
    SYNC_MODE("syncMode")
}

internal sealed class SettingsPatch {
    abstract val field: SettingsField
    abstract fun applyTo(cfg: AccountSettings): AccountSettings
    abstract fun writeTo(meta: JSONObject)

    data class AccountName(val value: String) : SettingsPatch() {
        override val field get() = SettingsField.ACCOUNT_NAME
        override fun applyTo(cfg: AccountSettings) = cfg.copy(accountName = value.trim())
        override fun writeTo(meta: JSONObject) { meta.put(field.metaKey, value.trim()) }
    }

    data class SenderNick(val value: String) : SettingsPatch() {
        override val field get() = SettingsField.SENDER_NICK
        override fun applyTo(cfg: AccountSettings) = cfg.copy(senderNick = value.trim())
        override fun writeTo(meta: JSONObject) { meta.put(field.metaKey, value.trim()) }
    }

    data class BccSelf(val value: Boolean) : SettingsPatch() {
        override val field get() = SettingsField.BCC_SELF
        override fun applyTo(cfg: AccountSettings) = cfg.copy(bccSelf = value)
        override fun writeTo(meta: JSONObject) { meta.put(field.metaKey, value) }
    }

    data class AutoCache(val value: Boolean) : SettingsPatch() {
        override val field get() = SettingsField.AUTO_CACHE
        override fun applyTo(cfg: AccountSettings) = cfg.copy(autoCache = value)
        override fun writeTo(meta: JSONObject) { meta.put(field.metaKey, value) }
    }

    data class NotifyNewMail(val value: Boolean) : SettingsPatch() {
        override val field get() = SettingsField.NOTIFY_NEW_MAIL
        override fun applyTo(cfg: AccountSettings) = cfg.copy(notifyNewMail = value)
        override fun writeTo(meta: JSONObject) { meta.put(field.metaKey, value) }
    }

    data class SyncModeValue(val key: String) : SettingsPatch() {
        override val field get() = SettingsField.SYNC_MODE
        override fun applyTo(cfg: AccountSettings) = cfg.copy(syncMode = SyncMode.of(key).key)
        override fun writeTo(meta: JSONObject) { meta.put(field.metaKey, SyncMode.of(key).key) }
    }
}

internal data class SettingsAccountKey(
    val slot: Int,
    val address: String,
    val oauth: Boolean,
    val generation: String
)

internal fun Account.settingsKey(): SettingsAccountKey =
    SettingsAccountKey(slot, address.lowercase(), oauth, generation)

// Shared with Cache.saveAccountSettings* inside the same slot lock.
internal fun settingsIdentityMatches(
    ident: AccountIdentity?,
    address: String,
    oauth: Boolean,
    expectedGeneration: String?
): Boolean {
    if (ident == null) return false
    if (!ident.user.equals(address, true)) return false
    if (ident.oauth != oauth) return false
    if (expectedGeneration != null && ident.gen != expectedGeneration) return false
    return true
}

internal data class PendingSettingsEdit(val revision: Long, val patch: SettingsPatch)

internal data class ConfirmedSettingsEdit(
    val revision: Long,
    val patch: SettingsPatch,
    val ackVersion: Long
)

internal data class AccountSettingsAccountState(
    val key: SettingsAccountKey,
    val base: AccountSettings,
    val baseVersion: Long,
    val active: List<PendingSettingsEdit> = emptyList(),
    val confirmed: List<ConfirmedSettingsEdit> = emptyList()
) {
    // What the page should display: last accepted snapshot, then edits that
    // were persisted after that snapshot, then still-pending edits in FIFO order.
    fun display(): AccountSettings {
        var cfg = base
        for (edit in confirmed) cfg = edit.patch.applyTo(cfg)
        for (edit in active) cfg = edit.patch.applyTo(cfg)
        return cfg
    }

    fun committed(): AccountSettings {
        var cfg = base
        for (edit in confirmed) cfg = edit.patch.applyTo(cfg)
        return cfg
    }

    fun committedExcluding(revision: Long): AccountSettings {
        var cfg = base
        for (edit in confirmed) if (edit.revision != revision) cfg = edit.patch.applyTo(cfg)
        return cfg
    }
}

internal data class AccountSettingsOptimismState(
    val accounts: Map<SettingsAccountKey, AccountSettingsAccountState> = emptyMap(),
    val nextRevision: Long = 1L
) {
    fun enqueue(
        key: SettingsAccountKey,
        patch: SettingsPatch,
        fallbackSettings: AccountSettings,
        fallbackVersion: Long
    ): EnqueuedSettingsEdit {
        val existing = accounts[key] ?: AccountSettingsAccountState(key, fallbackSettings, fallbackVersion)
        val edit = PendingSettingsEdit(nextRevision, patch)
        val updated = existing.copy(active = existing.active + edit)
        return EnqueuedSettingsEdit(
            copy(accounts = accounts + (key to updated), nextRevision = nextRevision + 1L),
            edit
        )
    }

    fun reconcile(snapshots: Map<SettingsAccountKey, AccountSettings>, version: Long): AccountSettingsOptimismState {
        val next = HashMap<SettingsAccountKey, AccountSettingsAccountState>()
        for ((key, cfg) in snapshots) {
            val old = accounts[key]
            next[key] = when {
                old == null -> AccountSettingsAccountState(key, cfg, version)
                version < old.baseVersion -> old
                else -> old.copy(
                    base = cfg,
                    baseVersion = version,
                    confirmed = old.confirmed.filter { it.ackVersion > version }
                )
            }
        }
        // Accounts absent from the accepted snapshot (deleted or re-created with
        // another generation) drop their local overlay/queue as well.
        return copy(accounts = next)
    }

    fun head(key: SettingsAccountKey): PendingSettingsEdit? = accounts[key]?.active?.firstOrNull()

    fun hasPending(key: SettingsAccountKey): Boolean = accounts[key]?.active?.isNotEmpty() == true

    fun displayFor(key: SettingsAccountKey, fallback: AccountSettings): AccountSettings =
        accounts[key]?.display() ?: fallback

    fun committedFor(key: SettingsAccountKey, fallback: AccountSettings): AccountSettings =
        accounts[key]?.committed() ?: fallback

    fun committedExcluding(key: SettingsAccountKey, revision: Long, fallback: AccountSettings): AccountSettings =
        accounts[key]?.committedExcluding(revision) ?: fallback

    fun markSaved(key: SettingsAccountKey, revision: Long, ackVersion: Long): AccountSettingsOptimismState {
        val state = accounts[key] ?: return this
        val edit = state.active.firstOrNull { it.revision == revision } ?: return this
        val active = state.active.filterNot { it.revision == revision }
        val confirmed = if (ackVersion > state.baseVersion) {
            (state.confirmed + ConfirmedSettingsEdit(revision, edit.patch, ackVersion)).sortedBy { it.revision }
        } else state.confirmed
        return copy(accounts = accounts + (key to state.copy(active = active, confirmed = confirmed)))
    }

    fun markFailed(key: SettingsAccountKey, revision: Long): AccountSettingsOptimismState {
        val state = accounts[key] ?: return this
        val active = state.active.filterNot { it.revision == revision }
        if (active.size == state.active.size) return this
        return copy(accounts = accounts + (key to state.copy(active = active)))
    }
}

internal data class EnqueuedSettingsEdit(
    val state: AccountSettingsOptimismState,
    val edit: PendingSettingsEdit
)

internal sealed class SettingsSaveResult {
    data class Saved(
        val ackVersion: Long,
        val before: AccountSettings? = null,
        val sideEffectWarning: String? = null
    ) : SettingsSaveResult()
    data class NotSaved(val message: String, val retryable: Boolean = false) : SettingsSaveResult()
}

internal data class SettingsPersisted(
    val previous: AccountSettings,
    val current: AccountSettings,
    val version: Long,
    val sideEffectWarning: String? = null
)

internal const val SETTINGS_SAVE_FAILED_MESSAGE = "保存失败，请重试"
internal const val SETTINGS_SYNC_BUSY_MESSAGE = "账户正在同步，请稍后重试"
internal const val SETTINGS_ACCOUNT_CHANGED_MESSAGE = "账户已变化，设置未保存"
internal const val SETTINGS_SIDE_EFFECT_FAILED_MESSAGE = "设置已保存，但后台服务更新失败，请稍后重试"

internal fun settingsSaveFailureResult(error: Exception): SettingsSaveResult.NotSaved =
    if (error is AccountChanged) SettingsSaveResult.NotSaved(SETTINGS_ACCOUNT_CHANGED_MESSAGE)
    else SettingsSaveResult.NotSaved(SETTINGS_SAVE_FAILED_MESSAGE, retryable = true)

internal fun settingsPostSaveWarning(action: () -> Unit): String? =
    try {
        action()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SETTINGS_SIDE_EFFECT_FAILED_MESSAGE
    }

// Persistence success is final: a failed post-save side effect is reported as a
// warning on Saved and must never roll the persisted setting back to NotSaved.
internal fun finishSettingsSave(
    persist: () -> SettingsPersisted,
    postSave: (SettingsPersisted) -> Unit = {}
): SettingsSaveResult {
    val persisted = try {
        persist()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return settingsSaveFailureResult(e)
    }
    val warning = persisted.sideEffectWarning ?: settingsPostSaveWarning { postSave(persisted) }
    return SettingsSaveResult.Saved(
        ackVersion = persisted.version,
        before = persisted.previous,
        sideEffectWarning = warning
    )
}

// One FIFO drain loop per account identity. kick() is idempotent while a loop
// is active; other accounts get independent loops and locks.
internal class AccountSettingsSaveRunner(
    private val scope: CoroutineScope,
    private val currentState: () -> AccountSettingsOptimismState,
    private val updateState: ((AccountSettingsOptimismState) -> AccountSettingsOptimismState) -> Unit,
    private val save: suspend (SettingsAccountKey, PendingSettingsEdit) -> SettingsSaveResult,
    private val onSaved: (SettingsAccountKey, PendingSettingsEdit, SettingsSaveResult.Saved) -> Unit = { _, _, _ -> },
    private val onFailed: (SettingsAccountKey, PendingSettingsEdit, SettingsSaveResult.NotSaved) -> Unit = { _, _, _ -> },
    private val onCallbackFailed: (SettingsAccountKey, PendingSettingsEdit, String, Exception) -> Unit = { _, _, _, _ -> }
) {
    private val running = mutableSetOf<SettingsAccountKey>()

    private fun invokeCallback(
        key: SettingsAccountKey,
        edit: PendingSettingsEdit,
        phase: String,
        callback: () -> Unit
    ) {
        try {
            callback()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            try {
                onCallbackFailed(key, edit, phase, e)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A diagnostic callback failure must not stop the FIFO drain.
            }
        }
    }

    fun kick(key: SettingsAccountKey) {
        if (!running.add(key)) return
        scope.launch {
            try {
                while (true) {
                    val edit = currentState().head(key) ?: break
                    val result = try {
                        save(key, edit)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        SettingsSaveResult.NotSaved(SETTINGS_SAVE_FAILED_MESSAGE, retryable = true)
                    }
                    when (result) {
                        is SettingsSaveResult.Saved -> {
                            updateState { it.markSaved(key, edit.revision, result.ackVersion) }
                            invokeCallback(key, edit, "onSaved") { onSaved(key, edit, result) }
                        }
                        is SettingsSaveResult.NotSaved -> {
                            updateState { it.markFailed(key, edit.revision) }
                            invokeCallback(key, edit, "onFailed") { onFailed(key, edit, result) }
                        }
                    }
                }
            } finally {
                running.remove(key)
            }
        }
    }
}

internal data class SettingsSideEffectDecision(
    val syncMode: String? = null,
    val suppressPending: Boolean = false,
    val refreshAlerts: Boolean = false
)

// Side effects are decided from the current persisted account identity and
// settings, never from the captured patch of a possibly delayed save.
internal fun settingsSideEffectDecision(
    field: SettingsField,
    current: AccountSettings,
    identityMatches: Boolean
): SettingsSideEffectDecision? {
    if (!identityMatches) return null
    if (!settingsFieldAffectsAlertService(field)) return null
    return SettingsSideEffectDecision(
        syncMode = if (field == SettingsField.SYNC_MODE) SyncMode.of(current.syncMode).key else null,
        suppressPending = field == SettingsField.NOTIFY_NEW_MAIL && !current.notifyNewMail,
        refreshAlerts = true
    )
}

internal fun settingsFieldAffectsAlertService(field: SettingsField): Boolean =
    field == SettingsField.SYNC_MODE || field == SettingsField.NOTIFY_NEW_MAIL || field == SettingsField.AUTO_CACHE

// Only a false->true notification switch or a manual->background sync switch
// may ask for the Android 13+ notification permission.
internal fun shouldPromptNotificationPermission(
    field: SettingsField,
    before: AccountSettings,
    after: AccountSettings,
    canPostNotifications: Boolean,
    sdkInt: Int
): Boolean {
    if (sdkInt < 33 || canPostNotifications) return false
    val notifyTurnedOn = field == SettingsField.NOTIFY_NEW_MAIL && !before.notifyNewMail && after.notifyNewMail
    val syncLeftManual = field == SettingsField.SYNC_MODE &&
        SyncMode.of(before.syncMode) == SyncMode.MANUAL && SyncMode.of(after.syncMode) != SyncMode.MANUAL
    if (!notifyTurnedOn && !syncLeftManual) return false
    return after.notifyNewMail && SyncMode.of(after.syncMode) != SyncMode.MANUAL
}
