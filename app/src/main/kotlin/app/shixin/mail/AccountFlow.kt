package app.shixin.mail

internal val Account.updateLabel: String get() = when {
    oauth -> "重新授权"
    address.endsWith("@gmail.com", true) -> "更新应用密码"
    else -> "更新授权码"
}

// An editor identifies one visit. Never store a password or a list of messages in navigation state.
internal class AccountFormTarget(edit: Account? = null) {
    val slot = edit?.slot
    val fixedAddress = edit?.address
    val title = edit?.updateLabel ?: "添加邮箱"
    val isNew get() = slot == null

    init { require(edit?.oauth != true) }

    fun resolve(accounts: List<Account>, entered: String): Account? {
        if (!isNew) return accounts.singleOrNull {
            it.slot == slot && it.address == fixedAddress && !it.oauth
        }
        val address = entered.trim()
        if (address.isEmpty() || accounts.any { it.address.equals(address, true) }) return null
        val free = (0..accounts.size).first { id -> accounts.none { it.slot == id } }
        return Account(free, address, false, 0L, emptyList())
    }
}

internal fun List<Account>.matchingAccount(target: Account): Account? = singleOrNull {
    it.slot == target.slot && it.address == target.address && it.oauth == target.oauth
}
