package app.shixin.mail

/**
 * Pure first-paint policy for the reader body area.
 *
 * The reader must never flash a "download body" action while the local cache is still being
 * hydrated, must keep showing readable content (including an older layout) while a refresh is
 * running, and may only offer a retry after an actual download attempt failed.
 */
internal enum class ReaderBodyView { CONTENT, WAITING, LOADING_LOCAL, DOWNLOADING, FAILED }

internal data class ReaderBodyDecision(
    val view: ReaderBodyView,
    val showPreview: Boolean,
    val canRetry: Boolean,
    val showStatus: Boolean,
)

/** Empty plain text is a completed download; whitespace-only markup alone is not. */
internal fun readerHasBodyContent(plain: String?, html: String?): Boolean =
    plain != null || !html.isNullOrBlank()

internal fun readerBodyDecision(
    hasContent: Boolean,
    hasPreview: Boolean,
    hydrating: Boolean,
    downloading: Boolean,
    failed: Boolean,
): ReaderBodyDecision {
    if (hasContent) return ReaderBodyDecision(ReaderBodyView.CONTENT, false, false, false)
    return when {
        downloading -> ReaderBodyDecision(ReaderBodyView.DOWNLOADING, hasPreview, false, true)
        hydrating -> ReaderBodyDecision(ReaderBodyView.LOADING_LOCAL, hasPreview, false, true)
        failed -> ReaderBodyDecision(ReaderBodyView.FAILED, hasPreview, true, false)
        else -> ReaderBodyDecision(ReaderBodyView.WAITING, hasPreview, false, false)
    }
}

/** Binds a hydrated local body to one settled page, source and account generation. */
internal data class ReaderBodyLoadKey(
    val identity: Long,
    val sourceKey: String,
    val generation: String,
)

internal fun readerBodyLoadKey(
    identity: Long,
    sourceKey: String?,
    generation: String?,
): ReaderBodyLoadKey? {
    if (identity == 0L || sourceKey.isNullOrEmpty() || generation == null) return null
    return ReaderBodyLoadKey(identity, sourceKey, generation)
}

internal data class ReaderLocalBody(
    val identity: Long,
    val sourceKey: String,
    val generation: String,
    val body: String?,
    val html: String?,
)

internal fun readerLocalBodyFor(
    local: ReaderLocalBody?,
    identity: Long,
    sourceKey: String?,
    generation: String?,
): ReaderLocalBody? {
    if (local == null || identity == 0L || sourceKey.isNullOrEmpty() || generation == null) return null
    return local.takeIf {
        it.identity == identity && it.sourceKey == sourceKey && it.generation == generation
    }
}

/** Hydration/failure state for the settled reader page. Stale completions cannot clear a new key. */
internal data class ReaderBodyLoadState(
    val hydrating: ReaderBodyLoadKey? = null,
    val failed: ReaderBodyLoadKey? = null,
)

internal fun readerBeginHydrate(state: ReaderBodyLoadState, key: ReaderBodyLoadKey): ReaderBodyLoadState =
    state.copy(hydrating = key, failed = null)

internal fun readerFinishHydrate(state: ReaderBodyLoadState, key: ReaderBodyLoadKey): ReaderBodyLoadState =
    if (state.hydrating == key) state.copy(hydrating = null) else state

internal fun readerMarkFailed(state: ReaderBodyLoadState, key: ReaderBodyLoadKey): ReaderBodyLoadState {
    if (state.hydrating != null && state.hydrating != key) return state
    if (state.hydrating == null && state.failed != null && state.failed != key) return state
    return state.copy(
        hydrating = if (state.hydrating == key) null else state.hydrating,
        failed = key,
    )
}

internal fun readerClearFailed(state: ReaderBodyLoadState, key: ReaderBodyLoadKey): ReaderBodyLoadState =
    if (state.failed == key) state.copy(failed = null) else state

/** Small bounded silent prewarm selection for static visible inbox rows. */
internal const val INBOX_WARM_LIMIT = 3

internal data class InboxWarmMail(
    val identity: Long,
    val slot: Int,
    val uid: Long,
    val sourceKey: String,
    val generation: String,
    val hasBody: Boolean,
)

internal class InboxWarmTarget(val mail: InboxWarmMail, val letter: Letter) {
    override fun equals(other: Any?): Boolean = other is InboxWarmTarget && mail == other.mail
    override fun hashCode(): Int = mail.hashCode()
}

internal fun inboxWarmSelection(
    mails: List<InboxWarmMail>,
    limit: Int = INBOX_WARM_LIMIT,
): List<InboxWarmMail> {
    if (limit <= 0) return emptyList()
    val seen = HashSet<Long>()
    val out = ArrayList<InboxWarmMail>(minOf(limit, mails.size))
    for (mail in mails) {
        if (out.size >= limit) break
        if (mail.identity == 0L || mail.uid <= 0L || mail.slot < 0) continue
        if (mail.sourceKey.isEmpty() || mail.generation.isEmpty()) continue
        if (mail.hasBody) continue
        if (!seen.add(mail.identity)) continue
        out.add(mail)
    }
    return out
}

internal fun warmBodyAllowed(
    published: Boolean,
    currentGeneration: String?,
    expectedGeneration: String?,
): Boolean = published &&
    !expectedGeneration.isNullOrEmpty() &&
    currentGeneration == expectedGeneration

internal fun inboxWarmAllowed(
    entryMain: Boolean,
    route: String?,
    page: Int,
    openIdentity: Long,
    remoteFilter: Boolean,
    query: String,
    ready: Boolean,
    busy: Boolean,
    preparing: Boolean,
    accountCount: Int,
    scrolling: Boolean,
): Boolean = entryMain &&
    route == "home" &&
    page == 0 &&
    openIdentity == 0L &&
    !remoteFilter &&
    query.isEmpty() &&
    ready &&
    !busy &&
    !preparing &&
    accountCount > 0 &&
    !scrolling
