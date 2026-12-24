package app.shixin.mail

/** Always acquire before opening a mail-cache transaction; shared across Cache instances. */
internal object GoogleCacheLock { var generation: Long = 0 }

internal fun LocalVault.removeGoogleMail(owner: String, mail: Letter) {
    val prefixes = googleCachePrefixes(mail)
    refs(owner, LocalVault.TRANSLATION).filter { ref -> prefixes.any { ref.startsWith(it) } }.forEach {
        delete(owner, LocalVault.TRANSLATION, it)
    }
}

internal fun LocalVault.removeGoogleAccount(owner: String) {
    refs(owner, LocalVault.TRANSLATION).filter { it.startsWith("gtx-") }.forEach {
        delete(owner, LocalVault.TRANSLATION, it)
    }
}

/** Deleted/replaced messages cannot resurrect their cache when a late response arrives. */
internal fun LocalVault.writeGoogleTranslation(
    account: Account, mail: Letter, cache: Cache, ref: String, payload: String, generation: Long,
    language: String = "zh-CN"
): Boolean = synchronized(GoogleCacheLock) {
    if (generation != GoogleCacheLock.generation) return@synchronized false
    cache.withLock {
        val info = cache.info()
        if (cache.slot != account.slot || mail.slot != account.slot ||
            !info.optString("user").equals(account.address, true) ||
            info.optBoolean("oauth") != account.oauth || !cache.matchesGoogleSource(mail) ||
            ref != googleCacheRef(account.owner, mail, language)) return@withLock false
        atomic {
            // Bound retention to the current source revision of this language, including legacy v1 keys.
            val languagePrefix = googleCacheLanguagePrefix(mail, language)
            val legacyPrefix = googleLegacyCachePrefix(mail)
            refs(account.owner, LocalVault.TRANSLATION).filter { old ->
                old != ref && (old.startsWith(languagePrefix) || old.startsWith(legacyPrefix))
            }.forEach {
                delete(account.owner, LocalVault.TRANSLATION, it)
            }
            write(account.owner, LocalVault.TRANSLATION, ref, payload, max = 16000000)
        }
        true
    }
}
