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
// - Any other unknown keys are preserved by both sync commits and settings saves via
//   read-modify-write on the latest metadata.

internal class AccountChanged : Exception()

internal data class AccountIdentity(val user: String, val oauth: Boolean, val gen: String)

// Missing user is never defaulted; legacy accounts without gen keep an empty generation.
internal fun accountIdentity(meta: JSONObject): AccountIdentity? {
    val user = meta.optString("user").takeIf { it.isNotBlank() } ?: return null
    return AccountIdentity(user, meta.optBoolean("oauth"), meta.optString("gen"))
}

internal val SYNC_META_KEYS: Set<String> = setOf("v", "last", "more", "next", "paged", "seq", "ids")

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
