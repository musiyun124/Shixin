package app.shixin.mail

/**
 * Pure reader paging policy. Adjacent pager pages are pre-composed only as lightweight
 * placeholders; the full reader (WebView, attachments, translation, layout, mark-read, IO)
 * belongs exclusively to the settled page whose identity still equals the open mail.
 */
internal enum class ReaderPageRole { FULL, PLACEHOLDER, SKIP }

internal fun readerPageRole(
    route: String?,
    openIdentity: Long,
    mailIdentity: Long,
    settledPage: Int,
    page: Int,
    listSize: Int
): ReaderPageRole {
    if (route != "reader" || openIdentity == 0L || listSize <= 0) return ReaderPageRole.SKIP
    if (page !in 0 until listSize) return ReaderPageRole.SKIP
    return if (page == settledPage && mailIdentity == openIdentity) ReaderPageRole.FULL
    else ReaderPageRole.PLACEHOLDER
}

internal data class ReaderSettlePlan(
    val settleIdentity: Long?,
    val hydrateIdentity: Long?,
)

internal enum class ReaderPostAction { NONE, SYNC, MARK_READ }

internal fun readerPostHydrateAction(
    bodyPresent: Boolean,
    needsLayout: Boolean,
    unread: Boolean,
    autoRead: Boolean
): ReaderPostAction = when {
    !bodyPresent -> ReaderPostAction.SYNC
    needsLayout -> ReaderPostAction.SYNC
    autoRead && unread -> ReaderPostAction.MARK_READ
    else -> ReaderPostAction.NONE
}

internal const val READER_PLACEHOLDER_SUMMARY_MAX = 120

/** Bounded single-paragraph summary for adjacent placeholders; never touches full body layout. */
internal fun readerPlaceholderSummary(
    preview: String?,
    body: String?,
    maxChars: Int = READER_PLACEHOLDER_SUMMARY_MAX
): String {
    if (maxChars <= 0) return ""
    val limit = maxChars * 8 + 64
    val source = preview?.take(limit)?.takeIf { it.isNotBlank() }
        ?: body?.take(limit)?.takeIf { it.isNotBlank() }
        ?: return ""
    val clean = source.replace(Regex("\\s+"), " ").trim()
    if (clean.isEmpty()) return ""
    return if (clean.length <= maxChars) clean else clean.take(maxChars).trimEnd() + "…"
}

/** Identity + source/generation snapshot for the settled pager page. */
internal data class ReaderSettleKey(
    val page: Int,
    val listSize: Int,
    val identity: Long,
    val sourceKey: String?,
    val generation: String?,
)

/** Index-free settle plan: caller supplies the single settled mail via getOrNull. */
internal fun readerPageSettlePlan(
    route: String?,
    openIdentity: Long,
    settledPage: Int,
    listSize: Int,
    settledIdentity: Long,
    bodyLoaded: Boolean
): ReaderSettlePlan {
    if (route != "reader" || openIdentity == 0L) return ReaderSettlePlan(null, null)
    if (settledPage !in 0 until listSize || settledIdentity == 0L) return ReaderSettlePlan(null, null)
    return ReaderSettlePlan(
        settleIdentity = settledIdentity,
        hydrateIdentity = if (bodyLoaded) null else settledIdentity,
    )
}

/** Re-validates route/open/settled bounds plus same non-null source and account generation. */
internal fun readerSourceStillValid(
    route: String?,
    openIdentity: Long,
    settledPage: Int,
    listSize: Int,
    settledIdentity: Long,
    sourceKey: String?,
    generation: String?,
    targetIdentity: Long,
    targetSourceKey: String?,
    targetGeneration: String?
): Boolean = route == "reader" &&
    openIdentity != 0L &&
    openIdentity == targetIdentity &&
    settledPage in 0 until listSize &&
    settledIdentity == targetIdentity &&
    sourceKey != null &&
    targetSourceKey != null &&
    generation != null &&
    targetGeneration != null &&
    sourceKey == targetSourceKey &&
    generation == targetGeneration
