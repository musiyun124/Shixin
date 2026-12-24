package app.shixin.mail

internal enum class SettingsPage(val title:String?) { ROOT(null), MAILBOXES("我的邮箱"), TRANSLATION("邮件翻译") }

internal const val ALL_MAILBOXES = "全部邮箱"
internal fun mailboxScopeName(accounts: List<Account>, slot: Int): String =
    if (slot < 0) ALL_MAILBOXES else accounts.firstOrNull { it.slot == slot }?.let { it.accountName.trim().ifEmpty { it.address } } ?: ALL_MAILBOXES

internal fun mailboxScopeAccessibilityName(accounts: List<Account>, slot: Int): String =
    if (slot < 0) ALL_MAILBOXES else accounts.firstOrNull { it.slot == slot }?.let { acc ->
        acc.accountName.trim().takeIf(String::isNotEmpty)?.let { "$it，${acc.address}" } ?: acc.address
    } ?: ALL_MAILBOXES

// The pill keeps the domain recognizable without stretching the header. Menus
// and accessibility descriptions still use the complete address.
internal fun compactMailboxLabel(address: String, limit: Int = 18): String {
    require(limit >= 8)
    val value = address.trim()
    if (value.length <= limit) return value
    val at = value.lastIndexOf('@')
    if (at <= 0) return value.take(limit - 1) + "…"
    val domain = value.substring(at)
    val local = limit - domain.length - 1
    return if (local >= 3) value.take(local) + "…" + domain else value.take(limit - 1) + "…"
}

internal fun mailboxScopeLabel(accounts: List<Account>, slot: Int): String =
    if (slot < 0) ALL_MAILBOXES else accounts.firstOrNull { it.slot == slot }?.let {
        compactMailboxLabel(it.accountName.trim().ifEmpty { it.address }, 16)
    } ?: ALL_MAILBOXES

// With a single mailbox there is nothing to switch. With several, the first
// filter slot identifies the current scope and opens the mailbox menu.
// One mailbox has nothing to switch: keep the same 全部邮箱 label, just no menu arrow.
internal fun scopeTabLabel(accounts: List<Account>, slot: Int): String =
    if (accounts.size < 2) ALL_MAILBOXES else mailboxScopeLabel(accounts, slot)

internal fun validMailboxScope(accounts: List<Account>, slot: Int): Int =
    if (slot < 0 || accounts.any { it.slot == slot }) slot else -1

// All mailboxes stays first; selection never changes the user-defined order.
internal fun mailboxScopeChoices(accounts: List<Account>, selectedSlot: Int): List<Int> =
    if (accounts.size < 2) emptyList() else listOf(-1) + accounts.map { it.slot }

internal val Account.orderKey: String get() = "$slot:$address"

// Stable identity of the account set a paged folder view belongs to. Message counts,
// sync timestamps and flag edits must not reset the feed (which would lose loaded pages
// and clear the currently open folder message).
internal fun folderFeedScopeKey(accounts: List<Account>): String =
    accounts.joinToString("|") { "${it.slot}:${it.address.lowercase()}:${it.generation}" }

// Persist identities rather than database slots: a newly added account can reuse a slot.
internal fun orderedAccounts(accounts: List<Account>, keys: List<String>): List<Account> {
    val byKey = accounts.associateBy { it.orderKey }
    val known = keys.distinct().mapNotNull { byKey[it] }
    val used = known.map { it.orderKey }.toSet()
    return known + accounts.filter { it.orderKey !in used }
}

internal val Account.updateLabel: String get() = when {
    oauth -> "重新授权"
    address.endsWith("@gmail.com", true) -> "更新应用密码"
    else -> "更新授权码"
}

// An editor identifies one visit. Never store a password or a list of messages in navigation state.
internal class AccountFormTarget(edit: Account? = null) {
    val slot = edit?.slot
    val fixedAddress = edit?.address
    val generation = edit?.generation
    val title = edit?.updateLabel ?: "添加邮箱"
    val isNew get() = slot == null

    init { require(edit?.oauth != true) }

    fun resolve(accounts: List<Account>, entered: String): Account? {
        if (!isNew) return accounts.singleOrNull {
            it.slot == slot && it.address == fixedAddress && !it.oauth && it.generation == generation
        }
        val address = entered.trim()
        if (address.isEmpty() || accounts.any { it.address.equals(address, true) }) return null
        val free = (0..accounts.size).first { id -> accounts.none { it.slot == id } }
        return Account(free, address, false, 0L, emptyList())
    }
}

internal fun List<Account>.matchingAccount(target: Account): Account? = singleOrNull {
    it.slot == target.slot && it.address == target.address && it.oauth == target.oauth &&
        it.generation == target.generation
}

// Compose keeps a stable sender identity while using the latest matching account
// revision for settings, display name and server configuration.
internal fun List<Account>.composeAccount(sender: Account): Account? = matchingAccount(sender)

// Only the user-defined account name is shown when present; the address is the
// fallback so unnamed accounts remain identifiable.
internal fun composeSenderName(account: Account): String =
    account.settings.accountName.trim().ifBlank { account.address }
