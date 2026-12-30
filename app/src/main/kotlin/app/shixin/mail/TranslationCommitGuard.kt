package app.shixin.mail

/**
 * The caller holds configurationMemory -> AiSummaryLock for the entire check/commit.
 * Throw on a stale request rather than publishing an uncommitted result as cached success.
 * Callbacks keep this boundary testable without Android, a vault or a network request.
 */
internal fun commitTranslationIfCurrent(
    generation: Long,
    currentGeneration: () -> Long,
    ensureActive: () -> Unit,
    verifyConfiguration: () -> Unit,
    commit: () -> Unit,
) {
    ensureActive()
    check(generation == currentGeneration()) { "邮箱账户已变化，请重新翻译" }
    verifyConfiguration()
    // Verification can call reentrant loaders; recheck before the actual DB commit.
    ensureActive()
    check(generation == currentGeneration()) { "邮箱账户已变化，请重新翻译" }
    commit()
}
