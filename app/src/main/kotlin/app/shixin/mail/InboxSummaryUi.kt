package app.shixin.mail
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun stamp(t:Long)=if(t==0L)"时间未知" else java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.CHINA).format(java.util.Date(t))
internal val InboxSingle = RoundedCornerShape(22.dp)
internal val InboxFirst = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
internal val InboxLast = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp)

private fun rowContact(row: InboxRow, book: ContactBook, own: Set<String>): SavedContact? =
    if (row.contactKey.isEmpty() || row.contactKey in own) null else book.byEmail[row.contactKey]

@Composable
internal fun InboxSummary(row: InboxRow, older: Boolean, preview: Boolean, book: ContactBook, own: Set<String>) {
    val mail = row.mail
    val subject = row.subject
    val saved = rowContact(row, book, own)
    val sender = saved?.label?.takeIf { it.isNotBlank() } ?: row.sender
    val time = if (older) row.date else row.time
    val ink = colors.onSurface
    val secondary = ink.copy(alpha = .72f)
    val subtle = ink.copy(alpha = if (isSystemInDarkTheme()) .65f else .59f)
    val accent = colors.accentOnSurface
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (mail.unread) Box(Modifier.padding(end = 6.dp).size(6.dp).pill(accent))
        BasicText(subject, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(color = ink, fontSize = 16.sp, lineHeight = 23.sp,
                fontWeight = if (mail.unread) FontWeight.Bold else FontWeight.Medium))
        if (mail.star) T("★", 14, c = accent, m = Modifier.padding(start = 6.dp))
        if (time.isNotEmpty()) T(time, 12, c = subtle, m = Modifier.padding(start = 10.dp))
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        T(sender, 13, c = secondary, m = Modifier.weight(1f, fill = false), lines = 1)
        if (saved?.vip == true) VipCrown(filled = true, modifier = Modifier.padding(start = 4.dp).size(14.dp))
    }
    if (preview && row.snippet.isNotEmpty()) {
        T(row.snippet, 13, c = subtle, m = Modifier.padding(top = 2.dp))
    }
}

@Composable
internal fun InboxThreadSummary(thread: InboxThread, older: Boolean, preview: Boolean, book: ContactBook, own: Set<String>) {
    val row = thread.latest
    val saved = rowContact(row, book, own)
    val sender = saved?.label?.takeIf { it.isNotBlank() } ?: row.sender
    val time = if (older) row.date else row.time
    val ink = colors.onSurface
    val subtle = ink.copy(alpha = if (isSystemInDarkTheme()) .65f else .59f)
    val accent = colors.accentOnSurface
    val unread = thread.unread
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (unread) Box(Modifier.padding(end = 6.dp).size(6.dp).pill(accent))
                BasicText(sender, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(color = ink, fontSize = 16.sp, lineHeight = 23.sp,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium))
                if (saved?.vip == true) VipCrown(filled = true, modifier = Modifier.padding(start = 4.dp).size(14.dp))
                if (thread.starred) T("★", 14, c = accent, m = Modifier.padding(start = 6.dp))
            }
            T(row.subject, 14, true, ink.copy(alpha = .86f), Modifier.fillMaxWidth().padding(top = 3.dp))
            if (preview && row.snippet.isNotEmpty()) {
                T(row.snippet, 13, c = subtle, m = Modifier.padding(top = 2.dp))
            }
        }
        Column(Modifier.padding(start = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (time.isNotEmpty()) T(time, 12, c = subtle)
            val countInk = if (unread) accent else colors.onSurfaceVariant
            val countBg = if (unread) accent.copy(alpha = .12f) else colors.onSurfaceVariant.copy(alpha = .12f)
            Box(Modifier.padding(top = 4.dp).background(countBg, RoundedCornerShape(9.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp)) {
                T("${thread.count} 封", 11, true, countInk)
            }
        }
    }
}

@Composable
internal fun ThreadMailSummary(row: InboxRow, preview: Boolean, book: ContactBook, own: Set<String>) {
    val mail = row.mail
    val saved = rowContact(row, book, own)
    val sender = saved?.label?.takeIf { it.isNotBlank() } ?: row.sender
    val ink = colors.onSurface
    val secondary = ink.copy(alpha = .72f)
    val subtle = ink.copy(alpha = if (isSystemInDarkTheme()) .65f else .59f)
    val accent = colors.accentOnSurface
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (mail.unread) Box(Modifier.padding(end = 6.dp).size(6.dp).pill(accent))
        BasicText(sender, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(color = ink, fontSize = 15.sp, lineHeight = 22.sp,
                fontWeight = if (mail.unread) FontWeight.Bold else FontWeight.Medium))
        if (saved?.vip == true) VipCrown(filled = true, modifier = Modifier.padding(start = 4.dp).size(14.dp))
        if (mail.star) T("★", 14, c = accent, m = Modifier.padding(start = 6.dp))
        T(stamp(mail.time), 12, c = subtle, m = Modifier.padding(start = 10.dp))
    }
    T(row.subject, 15, mail.unread, ink, Modifier.padding(top = 4.dp))
    if (preview && row.snippet.isNotEmpty()) {
        T(row.snippet, 13, c = subtle, m = Modifier.padding(top = 2.dp), lines = 2)
    }
}
