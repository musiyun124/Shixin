package app.shixin.mail

import org.json.JSONArray
import org.json.JSONObject

// Pure metadata rules shared by the Android cache and the offline checks.
//
// Field ownership inside Cache meta (id=0):
// - Identity: user, oauth, gen. Written only when an account is created or re-added;
//   background sync must never create or modify identity fields.
// - Credential: key (IMAP password / authorization code). Written only by adding an
//   account, updating the authorization code, or changing the password in manual
//   configuration; background sync (receive / GoogleMail.sync) must never write key.
// - User settings: every key produced by AccountSettings.encode (accountName,
//   senderNick, bccSelf, autoCache, notifyNewMail, syncMode, imap*, smtp*, smtpKey).
//   Written only by Cache.saveAccountSettings.
// - Sync fields: SYNC_META_KEYS. Written only by sync commits.
// - First-setup pending: setupPending (bound to gen). Written only when a new
//   account starts its first sync; cleared after success or wiped on rollback.
//   Accounts.readAccount hides pending rows until the marker is cleared.
// - Any other unknown keys are preserved by both sync commits and settings saves via
//   read-modify-write on the latest metadata.

internal class AccountChanged : Exception()

internal data class AccountIdentity(val user: String, val oauth: Boolean, val gen: String)

// Missing user is never defaulted; legacy accounts without gen keep an empty generation.
internal fun accountIdentity(meta: JSONObject): AccountIdentity? {
    val user = meta.optString("user").takeIf { it.isNotBlank() } ?: return null
    return AccountIdentity(user, meta.optBoolean("oauth"), meta.optString("gen"))
}

internal const val SETUP_PENDING_KEY = "setupPending"

// Pending marker is bound to the generation it was created for. Legacy accounts
// have no marker and stay fully compatible with accountIdentity.
internal fun setupPendingGeneration(meta: JSONObject): String? =
    meta.optString(SETUP_PENDING_KEY).takeIf { it.isNotBlank() }

internal fun isSetupPending(meta: JSONObject): Boolean =
    accountIdentity(meta) != null && setupPendingGeneration(meta) != null

internal fun isPublishedAccount(meta: JSONObject): Boolean =
    accountIdentity(meta) != null && !isSetupPending(meta)

internal fun markSetupPending(meta: JSONObject, identity: AccountIdentity) {
    require(identity.gen.isNotBlank()) { "pending setup requires a generation" }
    meta.put(SETUP_PENDING_KEY, identity.gen)
}

// Completion and rollback only ever touch the exact pending generation they created.
internal fun clearSetupPending(meta: JSONObject, expected: AccountIdentity): Boolean {
    if (accountIdentity(meta) != expected) return false
    if (expected.gen.isBlank() || setupPendingGeneration(meta) != expected.gen) return false
    meta.remove(SETUP_PENDING_KEY)
    return true
}

internal fun canRollbackSetupPending(meta: JSONObject, expected: AccountIdentity): Boolean =
    isSetupPending(meta) && accountIdentity(meta) == expected && expected.gen.isNotBlank() &&
        setupPendingGeneration(meta) == expected.gen

// A fresh setup may only wipe an empty slot or a verified leftover pending setup
// bound to the exact same identity generation. Completed accounts, legacy accounts
// without a marker, and identity/marker generation mismatches are never reclaimed.
internal fun canBeginPendingSetup(meta: JSONObject): Boolean {
    val current = accountIdentity(meta) ?: return true
    return canRollbackSetupPending(meta, current)
}

// Process-wide slot claim kept across the network step (never under Cache's lock) so
// a concurrent owner cannot mistake an active in-process setup for stale leftovers.
internal object AccountSetupClaims {
    private val active = java.util.concurrent.ConcurrentHashMap<Int, String>()

    fun claim(slot: Int, generation: String): Boolean {
        require(generation.isNotBlank()) { "setup generation must not be blank" }
        return active.putIfAbsent(slot, generation) == null
    }

    fun release(slot: Int, generation: String): Boolean =
        active.remove(slot, generation)

    fun activeGeneration(slot: Int): String? = active[slot]

    fun isActive(slot: Int): Boolean = active.containsKey(slot)
}

internal const val IMAP_RECONCILE_KEY = "imapReconcile"
internal val SYNC_META_KEYS: Set<String> = setOf("v", "last", "more", "next", "paged", "seq", "ids", "imapCoverage", "gmailCoverage", IMAP_RECONCILE_KEY)

// Merge only sync-owned keys from synced onto the latest current metadata. Identity,
// credential, settings and unknown keys from current are always preserved; any such
// keys present in synced are ignored.
internal fun mergeSyncMeta(current: JSONObject, synced: JSONObject): JSONObject {
    val merged = JSONObject(current.toString())
    for (key in SYNC_META_KEYS) {
        if (!synced.has(key)) continue
        when (val value = synced.opt(key)) {
            null -> merged.remove(key)
            is JSONObject -> merged.put(key, JSONObject(value.toString()))
            is JSONArray -> merged.put(key, JSONArray(value.toString()))
            else -> merged.put(key, value)
        }
    }
    return merged
}

internal fun newAccountGeneration(): String = java.util.UUID.randomUUID().toString()
