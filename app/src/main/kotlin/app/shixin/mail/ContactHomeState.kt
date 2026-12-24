package app.shixin.mail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class SavedIndexState(
    val source: List<SavedContact>,
    val entries: List<SavedContactIndex>
)

internal data class RecentIndexState(
    val scopeKey: String,
    val sourceRecent: List<MailContact>,
    val sourcePeople: List<SavedContact>,
    val rows: List<RecentContactRow>
)

// Hoisted at the MainActivity root so switching tabs never recreates the shared
// pinyin cache or drops already-indexed saved/recent rows. All ICU work stays on
// Dispatchers.Default; composition only performs cache-only lightweight mapping.
internal class ContactHomeState {
    val pinyinCache = ContactPinyinCache(::contactPinyin)

    var savedState by mutableStateOf<SavedIndexState?>(null)
        private set

    var recentState by mutableStateOf<RecentIndexState?>(null)
        private set

    suspend fun syncSaved(ready: Boolean, people: List<SavedContact>) {
        if (!ready) {
            if (savedState != null) savedState = null
            return
        }
        val current = savedState
        if (current != null && current.source == people) return
        val previous = current?.entries
        val built = withContext(Dispatchers.Default) {
            ensureActive()
            val result = if (previous != null) {
                alignSavedIndex(previous, people, pinyinCache::fields)
            } else {
                val rows = ArrayList<SavedContactIndex>(people.size)
                for (person in people) {
                    ensureActive()
                    rows.add(savedContactIndex(person, pinyinCache::fields))
                }
                rows
            }
            ensureActive()
            result
        }
        currentCoroutineContext().ensureActive()
        savedState = SavedIndexState(people, built)
    }

    suspend fun syncRecent(
        storeReady: Boolean,
        recentReady: Boolean,
        scopeKey: String,
        recent: List<MailContact>,
        people: List<SavedContact>
    ) {
        if (!storeReady) {
            if (recentState != null) recentState = null
            return
        }
        // Keep retained same-scope rows while the source is refreshing; scope
        // mismatch is rejected by recentRowsForScope so another account's rows
        // can never be displayed.
        if (!recentReady) return
        val current = recentState
        if (current != null &&
            current.scopeKey == scopeKey &&
            current.sourceRecent == recent &&
            current.sourcePeople == people
        ) return
        val sameScope = current != null && current.scopeKey == scopeKey
        val oldRows = if (sameScope) current!!.rows else null
        val built = withContext(Dispatchers.Default) {
            ensureActive()
            val sourceBook = ContactBook(people, emptySet())
            val result = if (oldRows != null) {
                alignRecentRows(recent, oldRows, sourceBook, pinyinCache::fields)
            } else {
                indexRecentContacts(recent, sourceBook, pinyinCache::fields)
            }
            ensureActive()
            result
        }
        currentCoroutineContext().ensureActive()
        recentState = RecentIndexState(scopeKey, recent, people, built)
    }
}
