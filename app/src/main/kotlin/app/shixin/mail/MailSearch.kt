package app.shixin.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

internal const val SEARCH_DEBOUNCE_MS = 180L

internal class MailResults(
    val groups: Map<String, List<InboxThread>> = emptyMap(),
    val folder: List<FolderMessage> = emptyList()
)

// Only immutable inputs from the composition cross the dispatcher boundary.
internal suspend fun searchLoadedMail(
    rows: List<InboxRow>, pages: Collection<FolderPage>, tab: MailTab,
    query: String, aggregate: Boolean, debounceMillis: Long = SEARCH_DEBOUNCE_MS,
    loadBodies: suspend (List<Letter>) -> Map<Long, String> = { emptyMap() }
): MailResults {
    require(query.isNotBlank())
    delay(debounceMillis)
    return withContext(Dispatchers.Default) {
        val filter = tab.inboxFilter
        if (filter == null) {
            MailResults(folder = folderResults(pages, query) { ensureActive() })
        } else {
            // Bodies live in a separate encrypted table; decrypt only the rows
            // that pass the active filter and have no in-memory body yet.
            val missing = rows.asSequence().map { it.mail }.filter { mail ->
                mail.body == null && (filter == 0 || filter == 3 ||
                    (filter == 1 && mail.unread) || (filter == 2 && mail.star))
            }.toList()
            val loaded = if (missing.isEmpty()) emptyMap() else loadBodies(missing)
            val prepared = if (loaded.isEmpty()) rows else rows.map { row ->
                val mail = row.mail
                val text = if (mail.body == null) loaded[mail.identity] else null
                if (text == null) row else InboxRow(mail.copy(body = text), "", row)
            }
            MailResults(groups = inboxThreadGroups(prepared, filter, query, aggregate = aggregate) { ensureActive() })
        }
    }
}

internal suspend fun searchLoadedLetters(
    letters: List<Letter>, pages: Collection<FolderPage>, tab: MailTab,
    contactBook: ContactBook, query: String, aggregate: Boolean,
    debounceMillis: Long = SEARCH_DEBOUNCE_MS,
    loadBodies: suspend (List<Letter>) -> Map<Long, String> = { emptyMap() }
): MailResults {
    require(query.isNotBlank())
    delay(debounceMillis)
    return withContext(Dispatchers.Default) {
        val filter = tab.inboxFilter
        if (filter == null) {
            MailResults(folder = folderResults(pages, query) { ensureActive() })
        } else {
            // Filter the lightweight letters first (VIP included) so bodies are
            // decrypted only for mails that can appear in the active tab.
            val filtered = ArrayList<Letter>()
            for (i in letters.indices) {
                ensureActive()
                val mail = letters[i]
                if (matchesInboxFilter(mail, filter, contactBook)) filtered.add(mail)
            }
            val missing = ArrayList<Letter>()
            for (mail in filtered) {
                ensureActive()
                if (mail.body == null) missing.add(mail)
            }
            val loaded = if (missing.isEmpty()) emptyMap() else loadBodies(missing)
            val needle = query.trim()
            val format = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
            val prepared = ArrayList<InboxRow>()
            for (mail in filtered) {
                ensureActive()
                val text = if (mail.body == null) loaded[mail.identity] else null
                val withBody = if (text == null) mail else mail.copy(body = text)
                val bodyText = withBody.body
                val match = withBody.title.contains(needle, true) ||
                    withBody.from.contains(needle, true) ||
                    bodyText?.contains(needle, true) == true
                if (!match) continue
                prepared.add(InboxRow(withBody, inboxRowStamp(withBody.time, format)))
            }
            MailResults(groups = inboxThreadGroups(prepared, 0, "", aggregate = aggregate) { ensureActive() })
        }
    }
}
