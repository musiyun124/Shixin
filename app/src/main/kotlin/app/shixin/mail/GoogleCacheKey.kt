package app.shixin.mail

/** Mail scope allows deletion of every content revision without exposing addresses in keys. */
internal fun googleMailScope(mail: Letter): String = fingerprint(
    mail.uid.toString(), mail.messageId, mail.time.toString(), mail.from, mail.title
)
internal const val GOOGLE_GTX_CACHE_PREFIX = "gtx-v2:"
internal const val GOOGLE_GTX_LEGACY_CACHE_PREFIX = "gtx-v1:"
internal fun googleCachePrefix(mail: Letter): String = "$GOOGLE_GTX_CACHE_PREFIX${googleMailScope(mail)}:"
internal fun googleLegacyCachePrefix(mail: Letter): String = "$GOOGLE_GTX_LEGACY_CACHE_PREFIX${googleMailScope(mail)}:"
/** Cleanup must also remove v1 cache entries left by the previous append-below implementation. */
internal fun googleCachePrefixes(mail: Letter): List<String> = listOf(googleCachePrefix(mail), googleLegacyCachePrefix(mail))
internal fun googleCacheLanguagePrefix(mail: Letter, language: String): String =
    googleCachePrefix(mail) + "$language:"
internal fun googleCacheRef(owner: String, mail: Letter, language: String = "zh-CN"): String =
    googleCacheLanguagePrefix(mail, language) + fingerprint(
        owner, mail.title, mail.body.orEmpty(), mail.html.orEmpty(), language, GOOGLE_GTX_ENGINE
    )
