package app.shixin.mail

// Cache-side setup lifecycle operations. Pure metadata rules live in MailMeta.kt.

// Under the slot lock: reject any published or mismatched account, clear only an
// empty slot or verified stale pending slot (mail rows, credentials and Google
// vault), then write identity + pending marker together in one metadata commit.
internal fun Cache.beginPendingSetup(identity: AccountIdentity, secret: String? = null): Boolean = withLock {
    require(identity.gen.isNotBlank()) { "pending setup requires a generation" }
    if (AccountSetupClaims.activeGeneration(slot) != identity.gen) return@withLock false
    val meta = info()
    if (!canBeginPendingSetup(meta)) return@withLock false
    wipe()
    updateMeta { fresh ->
        fresh.put("user", identity.user)
        fresh.put("oauth", identity.oauth)
        fresh.put("gen", identity.gen)
        if (secret != null) fresh.put("key", secret) else fresh.remove("key")
        markSetupPending(fresh, identity)
    }
    true
}

// Clear the pending marker only after receive/sync succeeded for the same identity
// and generation; updateMeta then emits the normal bus notification.
internal fun Cache.completeSetupPending(expected: AccountIdentity): Boolean {
    var cleared = false
    try {
        updateMeta { meta ->
            if (!clearSetupPending(meta, expected)) throw AccountChanged()
            cleared = true
        }
    } catch (e: AccountChanged) {
        return false
    }
    return cleared
}

// Failure/cancellation cleanup: verified under the slot lock and only for this
// pending generation, so completed or unrelated accounts are never deleted.
internal fun Cache.rollbackPendingSetup(expected: AccountIdentity): Boolean = withLock {
    if (!canRollbackSetupPending(info(), expected)) return@withLock false
    wipe()
    true
}
