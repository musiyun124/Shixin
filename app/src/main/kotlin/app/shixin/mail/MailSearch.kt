package app.shixin.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val SEARCH_DEBOUNCE_MS = 180L

internal class MailResults(
    val groups: Map<String, List<InboxThread>> = emptyMap(),
    val folder: List<FolderMessage> = emptyList()
)

// Only immutable inputs from the composition cross the dispatcher boundary.
internal suspend fun searchLoadedMail(
    rows: List<InboxRow>, pages: Collection<FolderPage>, tab: MailTab,
    query: String, aggregate: Boolean, debounceMillis: Long = SEARCH_DEBOUNCE_MS
): MailResults {
    require(query.isNotBlank())
    delay(debounceMillis)
    return withContext(Dispatchers.Default) {
        val filter = tab.inboxFilter
        if (filter == null) {
            MailResults(folder = folderResults(pages, query) { ensureActive() })
        } else {
            MailResults(groups = inboxThreadGroups(rows, filter, query, aggregate = aggregate) { ensureActive() })
        }
    }
}
