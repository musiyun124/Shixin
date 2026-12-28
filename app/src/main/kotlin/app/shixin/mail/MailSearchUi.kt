package app.shixin.mail
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// A pending search has no actionable rows. Give each request its own state so a
// previous query or mailbox can never supply targets for a batch action.
@Composable
internal fun rememberMailResults(
    letters: List<Letter>, pages: Map<Int, FolderPage>, tab: MailTab,
    query: String, aggregate: Boolean, contactBook: ContactBook, stores: Accounts
): MailResults? {
    if (tab.remote) {
        if (query.isEmpty()) {
            return remember(pages) { MailResults(folder = folderResults(pages.values, "")) }
        }
    } else if (query.isEmpty()) {
        return null
    }
    // Debounce typing only. A refresh or a flag change must not restart the timer.
    val deadline = remember(query) { android.os.SystemClock.uptimeMillis() + SEARCH_DEBOUNCE_MS }
    val result = remember(letters, pages, tab, query, aggregate, contactBook) { mutableStateOf<MailResults?>(null) }
    LaunchedEffect(result) {
        val remaining = (deadline - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)
        result.value = searchLoadedLetters(letters, pages.values, tab, contactBook, query, aggregate, remaining) { mails ->
            withContext(Dispatchers.IO) {
                val out = HashMap<Long, String>(mails.size)
                for ((slot, list) in mails.groupBy { it.slot }) {
                    ensureActive()
                    val cache = stores.db(slot)
                    out.putAll(cache.loadBodyTexts(list))
                }
                out
            }
        }
    }
    return result.value
}
