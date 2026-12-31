package app.shixin.mail

import org.json.JSONArray
import org.json.JSONObject

private const val FOLDER_CACHE_VERSION = 1
private const val FOLDER_CACHE_MAX_ITEMS = 200
private const val FOLDER_CACHE_MAX_BYTES = 2_000_000

// Cache key is scoped by the account owner and tab; the vault row itself is also owner-scoped.
internal fun folderCacheKey(owner: String, tab: MailTab): String =
    "folder:${fingerprint(owner, tab.name)}"

internal fun loadFolderCache(vault: LocalVault, account: Account, tab: MailTab, limit: Int): FolderPage? {
    if (limit !in 1..500) return null
    return runCatching {
        val raw = vault.read(account.owner, LocalVault.FOLDER, folderCacheKey(account.owner, tab)) ?: return null
        val root = JSONObject(raw)
        if (root.getInt("version") != FOLDER_CACHE_VERSION) return null
        if (root.getInt("limit") != limit) return null
        if (root.getString("owner") != account.owner) return null
        if (!root.getString("address").equals(account.address, true)) return null
        if (root.optBoolean("oauth") != account.oauth) return null
        if (root.getString("tab") != tab.name) return null
        val next = if (root.has("next")) root.getString("next").takeIf { it.isNotBlank() } else null
        val rows = root.getJSONArray("items")
        val count = minOf(rows.length(), FOLDER_CACHE_MAX_ITEMS)
        val items = ArrayList<FolderMessage>(count)
        for (i in 0 until count) {
            val row = rows.getJSONObject(i)
            val uid = row.getString("uid").toLongOrNull() ?: return null
            val slot = row.getInt("slot")
            if (slot != account.slot) return null
            val ref = row.getString("ref").takeIf { it.isNotBlank() } ?: return null
            val validity = row.getString("validity").toLongOrNull() ?: return null
            val time = row.getString("time").toLongOrNull() ?: return null
            val mail = Letter(
                uid, row.getString("from"), row.getString("title"), time,
                row.optBoolean("unread"), row.optBoolean("star"), body = null,
                slot = slot, html = null, messageId = row.getString("messageId"),
                rawSize = row.optLong("rs", -1L).takeIf { it > 0L },
                rawSizeApprox = row.optBoolean("rsa", false)
            )
            items += FolderMessage(mail, ref, row.getString("path"), validity)
        }
        FolderPage(items, next)
    }.getOrNull()
}

internal fun saveFolderCache(vault: LocalVault, account: Account, tab: MailTab, limit: Int, page: FolderPage) {
    if (limit !in 1..500) return
    val _ = runCatching {
        val kept = page.items.take(FOLDER_CACHE_MAX_ITEMS)
        val truncated = page.items.size > FOLDER_CACHE_MAX_ITEMS
        val rows = JSONArray()
        for (item in kept) {
            val mail = item.mail
            rows.put(JSONObject()
                .put("uid", mail.uid.toString())
                .put("from", mail.from)
                .put("title", mail.title)
                .put("time", mail.time.toString())
                .put("unread", mail.unread)
                .put("star", mail.star)
                .put("slot", mail.slot)
                .put("messageId", mail.messageId)
                .put("rs", mail.rawSize ?: -1L)
                .put("rsa", mail.rawSizeApprox)
                .put("ref", item.ref)
                .put("path", item.path)
                .put("validity", item.validity.toString()))
        }
        val root = JSONObject()
            .put("version", FOLDER_CACHE_VERSION)
            .put("owner", account.owner)
            .put("address", account.address)
            .put("oauth", account.oauth)
            .put("slot", account.slot)
            .put("tab", tab.name)
            .put("limit", limit)
            .put("items", rows)
        // If the list was truncated, drop the cursor instead of skipping the removed middle items.
        val next = page.next?.takeIf { it.isNotBlank() }
        if (!truncated && next != null) root.put("next", next)
        vault.write(account.owner, LocalVault.FOLDER, folderCacheKey(account.owner, tab), root.toString(), FOLDER_CACHE_MAX_BYTES)
    }
}

/**
 * Patches cached folder rows whose uid/slot match with a metadata-only size (IMAP RFC822.SIZE or
 * Gmail sizeEstimate) so the next open or sync shows the size without probing again.
 * Rows that already carry a size are left alone; anything unreadable is ignored.
 */
internal fun updateFolderCacheRawSize(
    vault: LocalVault,
    account: Account,
    uid: Long,
    bytes: Long,
    approx: Boolean,
) {
    if (uid <= 0L || bytes <= 0L) return
    val _ = runCatching {
        for (ref in vault.refs(account.owner, LocalVault.FOLDER)) {
            val raw = vault.read(account.owner, LocalVault.FOLDER, ref) ?: continue
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: continue
            if (root.optInt("version") != FOLDER_CACHE_VERSION) continue
            if (root.optString("owner") != account.owner) continue
            val rows = root.optJSONArray("items") ?: continue
            var changed = false
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                if (row.optString("uid").toLongOrNull() != uid) continue
                if (row.optInt("slot") != account.slot) continue
                if (row.optLong("rs", -1L) > 0L) continue
                row.put("rs", bytes).put("rsa", approx)
                changed = true
            }
            if (changed) {
                vault.write(account.owner, LocalVault.FOLDER, ref, root.toString(), FOLDER_CACHE_MAX_BYTES)
            }
        }
    }
}

internal fun clearFolderCache(vault: LocalVault, account: Account) {
    val _ = runCatching {
        vault.refs(account.owner, LocalVault.FOLDER).forEach { ref ->
            val _ = runCatching { vault.delete(account.owner, LocalVault.FOLDER, ref) }
        }
    }
}
