package app.shixin.mail

import java.util.Locale

/** Estimated size of rebuildable rows in LocalVault.local_data (encrypted blob bytes). */
internal data class CacheEstimate(val entries: Long, val bytes: Long)

/**
 * Positive whitelist for rebuildable LocalVault rows that the cache cleaner may count or delete.
 *
 * Only rendered-mail HTML and attachment-list metadata are rebuildable on demand. Everything else
 * (accounts, raw mail/body, drafts and draft attachments, contacts, translations, settings,
 * provider configs, folder caches, notification queues and unknown future kinds) must stay.
 */
internal object CacheStorageRules {
    const val RENDER = "render"
    const val FILES = "files"

    val RECLAIMABLE_KINDS: List<String> = listOf(RENDER, FILES)

    /** Known LocalVault kinds that must never be counted or deleted by the cache cleaner. */
    val PROTECTED_KINDS: Set<String> = setOf(
        "config", "settings", "draft", "translation", "folder",
        "contact_book", "notice_overrides",
        "pending_alert", "notified_alert", "alert_summary", "discovery_receipt"
    )

    fun isReclaimable(kind: String): Boolean = kind in RECLAIMABLE_KINDS

    fun selectionSql(): String =
        RECLAIMABLE_KINDS.joinToString(prefix = "kind IN (", postfix = ")", separator = ",") { "?" }

    fun selectionArgs(): Array<String> = RECLAIMABLE_KINDS.toTypedArray()

    fun statsSql(): String =
        "SELECT COUNT(*), COALESCE(SUM(length(data)), 0) FROM local_data WHERE ${selectionSql()}"

    fun formatEstimate(bytes: Long): String = when {
        bytes <= 0 -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024L * 1024 -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> String.format(Locale.ROOT, "%.2f MiB", bytes / 1048576.0)
        else -> String.format(Locale.ROOT, "%.2f GiB", bytes / 1073741824.0)
    }
}
