package app.shixin.mail

import com.sun.mail.smtp.SMTPSSLTransport
import com.sun.mail.smtp.SMTPTransport
import java.io.ByteArrayOutputStream
import java.util.Date
import java.util.Properties
import java.util.UUID
import javax.mail.Message.RecipientType
import javax.mail.Session
import javax.mail.URLName
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMultipart
import javax.mail.util.ByteArrayDataSource
import javax.activation.DataHandler
import javax.mail.Part

internal data class Draft(
    val id:String = UUID.randomUUID().toString(), val to:String="", val cc:String="", val bcc:String="",
    val subject:String="", val body:String="", val parent:String="", val uncertain:Boolean=false,
    val files:List<FileSpec> = emptyList(),
    // Empty on legacy drafts. Each prepared send gets a fresh durable CAS token.
    val deliveryAttempt:String = "", val accepted:Boolean = false
) {
    val blank get() = files.isEmpty() && listOf(to,cc,bcc,subject,body).all { it.isBlank() }
}
private val separators = Regex("[,;，；]")
private val unsafeHeader = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")
private val mailbox = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:[.][A-Za-z0-9-]+)+")
internal fun addresses(raw:String):List<String> {
    require(!unsafeHeader.containsMatchIn(raw))
    if(raw.isBlank()) return emptyList()
    return raw.split(separators).map { part ->
        val s=part.trim(); require(s.length<=254 && mailbox.matches(s))
        InternetAddress(s,true).validate(); s
    }
}

internal data class RecipientToken(
    val raw: String,
    val start: Int,
    val end: Int,
    val address: String
)

internal data class RecipientCandidate(
    val address: String,
    val name: String = "",
    val pinyin: String = "",
    val vip: Boolean = false,
    val saved: Boolean = false,
    val label: String = "",
    val primary: Boolean = false
)

private val recipientSpaces = Regex("\\s+")
private fun recipientSeparator(c: Char) = c == ',' || c == ';' || c == '，' || c == '；'
private fun recipientIsEmail(text: String): Boolean =
    text.isNotEmpty() && !unsafeHeader.containsMatchIn(text) && mailbox.matches(text)

private fun recipientAddressOf(text: String): String {
    val s = text.trim()
    if (s.isEmpty()) return ""
    val lt = s.lastIndexOf('<')
    val gt = s.lastIndexOf('>')
    val candidate = if (lt >= 0 && gt > lt) s.substring(lt + 1, gt).trim() else s
    return if (recipientIsEmail(candidate)) candidate else ""
}

// Split recipients while respecting quoted display names: commas/semicolons inside quotes stay put.
internal fun recipientTokens(raw: String): List<RecipientToken> {
    if (raw.isEmpty()) return emptyList()
    val tokens = ArrayList<RecipientToken>()
    fun segment(from: Int, to: Int) {
        var start = from
        var end = to
        while (start < end && raw[start].isWhitespace()) start++
        while (end > start && raw[end - 1].isWhitespace()) end--
        if (start >= end) return
        val text = raw.substring(start, end)
        tokens.add(RecipientToken(text, start, end, recipientAddressOf(text)))
    }
    var inQuote = false
    var from = 0
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (inQuote && c == '\\' && i + 1 < raw.length) { i += 2; continue }
        if (c == '"') { inQuote = !inQuote; i++; continue }
        if (!inQuote && recipientSeparator(c)) {
            segment(from, i)
            from = i + 1
        }
        i++
    }
    segment(from, raw.length)
    return tokens
}

private fun lastRecipientSeparator(raw: String): Int {
    var inQuote = false
    var last = -1
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (inQuote && c == '\\' && i + 1 < raw.length) { i += 2; continue }
        if (c == '"') { inQuote = !inQuote; i++; continue }
        if (!inQuote && recipientSeparator(c)) last = i
        i++
    }
    return last
}

internal fun recipientInputAddresses(raw: String): List<String> =
    recipientTokens(raw).mapNotNull { it.address.takeIf { address -> address.isNotEmpty() } }

// Compact chip label for a recipient token: the saved contact alias, an explicit
// display name, or the local part of the address. Never returns the full address
// (domain included); very long names are shortened with an ellipsis.
internal fun recipientChipLabel(token: RecipientToken, alias: String = "", limit: Int = 16): String {
    fun shorten(value: String): String =
        if (limit >= 2 && value.length > limit) value.take(limit - 1) + "…" else value
    val saved = alias.trim()
    if (saved.isNotEmpty() && !saved.contains('@') && !saved.equals(token.address, ignoreCase = true)) {
        return shorten(saved)
    }
    val raw = token.raw.trim()
    val display = raw.substringBefore('<').trim().trim('"').trim()
    if (raw.contains('<') && display.isNotEmpty() &&
        !display.equals(token.address, ignoreCase = true) && !display.contains('@')
    ) return shorten(display)
    val local = token.address.substringBefore('@').trim()
    return shorten(local.ifEmpty { raw })
}

// Display-only projection of the raw recipient string: every complete recipient
// token is replaced by its compact label while the model value keeps full
// addresses. Cursor offsets are mapped monotonically between raw and display.
internal class RecipientDisplayMap(raw: String, labels: List<String>) {
    val display: String
    private val rawToDisplay: IntArray
    private val displayToRaw: IntArray

    init {
        val tokens = recipientTokens(raw)
        if (tokens.size != labels.size) {
            display = raw
            rawToDisplay = IntArray(raw.length + 1) { it }
            displayToRaw = IntArray(raw.length + 1) { it }
        } else {
            val sb = StringBuilder(raw.length)
            val rawMap = IntArray(raw.length + 1)
            val displayMap = ArrayList<Int>(raw.length + 1)
            fun appendRaw(from: Int, to: Int) {
                var i = from
                while (i < to) {
                    rawMap[i] = sb.length
                    displayMap.add(i)
                    sb.append(raw[i])
                    i++
                }
            }
            var cursor = 0
            for ((index, token) in tokens.withIndex()) {
                appendRaw(cursor, token.start)
                val label = labels[index].takeIf { it.isNotEmpty() && token.address.isNotEmpty() && it != token.raw }
                if (label == null) {
                    appendRaw(token.start, token.end)
                } else {
                    val rawLen = token.end - token.start
                    val displayLen = label.length
                    val displayStart = sb.length
                    for (j in 0 until displayLen) {
                        displayMap.add(token.start + (j * rawLen) / displayLen)
                        sb.append(label[j])
                    }
                    for (k in 0..rawLen) {
                        rawMap[token.start + k] = displayStart + (k * displayLen) / rawLen
                    }
                }
                cursor = token.end
            }
            appendRaw(cursor, raw.length)
            rawMap[raw.length] = sb.length
            displayMap.add(raw.length)
            display = sb.toString()
            rawToDisplay = rawMap
            displayToRaw = displayMap.toIntArray()
        }
    }

    fun rawOffset(displayOffset: Int): Int =
        displayToRaw[displayOffset.coerceIn(0, display.length)]

    fun displayOffset(rawOffset: Int): Int =
        rawToDisplay[rawOffset.coerceIn(0, rawToDisplay.size - 1)]
}

// Query used for suggestions: only the trailing recipient being edited, never earlier addresses.
internal fun recipientTail(raw: String): String {
    val tail = raw.substring(lastRecipientSeparator(raw) + 1).trim()
    if (tail.isEmpty()) return ""
    val lt = tail.lastIndexOf('<')
    if (lt >= 0) return tail.substring(lt + 1).trimEnd('>').trim()
    return tail.trim('"').trim()
}

// Priority: VIP saved contacts, then other saved contacts, then recent contacts; dedupe by lowercase email.
internal fun buildRecipientCandidates(
    saved: List<RecipientCandidate>,
    recent: List<RecipientCandidate>,
    hidden: Set<String> = emptySet()
): List<RecipientCandidate> {
    val hiddenKeys = hidden.mapTo(hashSetOf<String>()) { it.trim().lowercase() }
    val seen = HashSet<String>()
    val result = ArrayList<RecipientCandidate>()
    fun addSaved(candidate: RecipientCandidate, vip: Boolean) {
        val address = candidate.address.trim()
        if (!recipientIsEmail(address)) return
        if (seen.add(address.lowercase())) {
            result.add(candidate.copy(address = address, vip = vip, saved = true))
        }
    }
    for (candidate in saved) if (candidate.vip) addSaved(candidate, vip = true)
    for (candidate in saved) if (!candidate.vip) addSaved(candidate, vip = false)
    for (candidate in recent) {
        val address = candidate.address.trim()
        if (!recipientIsEmail(address)) continue
        val key = address.lowercase()
        if (key in hiddenKeys || !seen.add(key)) continue
        result.add(candidate.copy(address = address, vip = false, saved = false))
    }
    return result
}

internal fun recipientMatches(candidate: RecipientCandidate, query: String): Boolean {
    val raw = query.trim().lowercase()
    if (raw.isEmpty()) return true
    val compact = raw.filterNot { it.isWhitespace() }
    if (compact.isEmpty()) return true
    val name = candidate.name.lowercase()
    val nameCompact = name.filterNot { it.isWhitespace() }
    val address = candidate.address.lowercase()
    val pinyin = candidate.pinyin.lowercase().trim()
    val pinyinCompact = pinyin.filterNot { it.isWhitespace() }
    val initials = pinyin.split(recipientSpaces).filter { it.isNotEmpty() }
        .joinToString("") { it.first().toString() }
    val nameInitials = name.split(recipientSpaces).filter { it.isNotEmpty() }
        .joinToString("") { it.first().toString() }
    return address.contains(compact) ||
        name.contains(raw) || nameCompact.contains(compact) ||
        pinyinCompact.contains(compact) || initials.contains(compact) ||
        nameInitials.contains(compact)
}

internal fun filterRecipientCandidates(candidates: List<RecipientCandidate>, query: String): List<RecipientCandidate> =
    if (query.isBlank()) candidates else candidates.filter { recipientMatches(it, query) }

// Full-screen contact picker model for compose fields. Every alias is a separate
// selectable entry so a contact's primary email can be chosen by default while
// other aliases remain individually selectable. Addresses already present in the
// active field are marked added and can never be selected twice.
internal data class RecipientPickerEntry(
    val key: String,
    val contactId: String,
    val name: String,
    val address: String,
    val primary: Boolean,
    val vip: Boolean,
    val notification: Boolean,
    val added: Boolean
)

internal data class RecipientPickerGroup(
    val letter: String,
    val entries: List<RecipientPickerEntry>
)

internal data class RecipientPickerModel(
    val groups: List<RecipientPickerGroup>,
    val anchors: List<Pair<String, Int>>,
    val totalContacts: Int,
    val totalEntries: Int
) {
    val isEmpty: Boolean get() = totalEntries == 0
}

internal fun normalizePickerAddresses(addresses: Iterable<String>): Set<String> =
    addresses.mapNotNullTo(HashSet()) { raw ->
        normalizeContactAddress(raw).takeIf { it.isNotEmpty() }
    }

internal fun buildRecipientPickerModel(
    people: List<SavedContact>,
    query: String = "",
    existing: Set<String> = emptySet(),
    fieldsOf: (String) -> ContactPinyinFields = { contactPinyinFields(it) }
): RecipientPickerModel {
    val existingKeys = normalizePickerAddresses(existing)
    val q = query.trim()
    val indexes = people.asSequence()
        .map { savedContactIndex(it, fieldsOf) }
        .filter { q.isEmpty() || it.matchesQuery(q) }
        .sortedWith(contactIndexComparator)
        .toList()
    val grouped = LinkedHashMap<String, MutableList<RecipientPickerEntry>>()
    // One row per address: Compose keys picker rows by the normalized address, so a
    // duplicate inside one contact or across two contacts would reuse a LazyColumn key
    // and crash the dialog. Skip repeats instead of emitting a second row.
    val seenKeys = HashSet<String>()
    var totalContacts = 0
    var totalEntries = 0
    for (index in indexes) {
        val person = index.person
        val displayName = person.name.trim().ifBlank { "未命名联系人" }
        val entries = ArrayList<RecipientPickerEntry>(person.emails.size)
        for (raw in person.emails) {
            val address = raw.trim()
            val key = normalizeContactAddress(address)
            if (key.isEmpty() || !seenKeys.add(key)) continue
            entries.add(
                RecipientPickerEntry(
                    key = key,
                    contactId = person.id,
                    name = displayName,
                    address = address,
                    primary = entries.isEmpty(),
                    vip = person.vip,
                    notification = isNotificationAddress(address),
                    added = key in existingKeys
                )
            )
        }
        if (entries.isEmpty()) continue
        totalContacts++
        totalEntries += entries.size
        grouped.getOrPut(index.letter) { ArrayList() }.addAll(entries)
    }
    val groups = grouped.map { (letter, entries) -> RecipientPickerGroup(letter, entries) }
    val anchors = ArrayList<Pair<String, Int>>(groups.size)
    var position = 0
    for (group in groups) {
        anchors.add(group.letter to position)
        position += 1 + group.entries.size
    }
    return RecipientPickerModel(groups, anchors, totalContacts, totalEntries)
}

// Full A–Z (+ #) index for the recipient picker: the column always shows every
// letter regardless of how many contacts exist; letters without a group are no-ops.
internal val recipientPickerIndexLetters: List<String> = ('A'..'Z').map { it.toString() } + "#"

internal fun recipientPickerLetterAnchor(letter: String, model: RecipientPickerModel): Int? =
    model.anchors.firstOrNull { it.first == letter }?.second

internal fun toggleRecipientPickerSelection(
    selected: Set<String>,
    key: String,
    selectable: Boolean
): Set<String> {
    if (!selectable || key.isEmpty()) return selected
    return if (key in selected) selected - key else selected + key
}

internal fun chosenPickerAddresses(selected: Set<String>, model: RecipientPickerModel): List<String> {
    val result = ArrayList<String>()
    for (group in model.groups) {
        for (entry in group.entries) {
            if (!entry.added && entry.key in selected) result.add(entry.address)
        }
    }
    return result
}

// Add addresses without local names/notes. An incomplete trailing token is replaced;
// a complete address stays intact and new addresses are appended. Earlier addresses are never dropped.
internal fun pickRecipients(raw: String, picked: List<String>): String {
    val additions = ArrayList<String>()
    val addedKeys = HashSet<String>()
    for (item in picked) {
        val address = item.trim()
        if (!recipientIsEmail(address)) continue
        if (addedKeys.add(address.lowercase())) additions.add(address)
    }
    if (additions.isEmpty()) return raw
    val tailStart = lastRecipientSeparator(raw) + 1
    var from = tailStart
    while (from < raw.length && raw[from].isWhitespace()) from++
    var to = raw.length
    while (to > from && raw[to - 1].isWhitespace()) to--
    val tail = raw.substring(from, to)
    val replacing = tail.isNotEmpty() && recipientAddressOf(tail).isEmpty()
    val existing = HashSet<String>()
    val prefix = if (replacing) raw.substring(0, from) else raw
    for (token in recipientTokens(prefix)) {
        if (token.address.isNotEmpty()) existing.add(token.address.lowercase())
    }
    val fresh = additions.filter { it.lowercase() !in existing }
    if (fresh.isEmpty()) return raw
    val joined = fresh.joinToString(", ")
    return when {
        replacing -> raw.substring(0, from) + joined + raw.substring(to)
        tail.isNotEmpty() -> {
            val base = raw.trimEnd()
            if (base.isEmpty()) joined else "$base, $joined"
        }
        raw.isBlank() -> joined
        else -> {
            val base = raw.trimEnd()
            if (base.lastOrNull()?.let { recipientSeparator(it) } == true) "$base $joined"
            else "$base, $joined"
        }
    }
}

// Remove one recipient chip while preserving surrounding separators, spaces and quoted names.
internal fun removeRecipient(raw: String, tokenIndex: Int): String {
    val tokens = recipientTokens(raw)
    if (tokenIndex !in tokens.indices) return raw
    if (tokens.size == 1) return ""
    val target = tokens[tokenIndex]
    return if (tokenIndex < tokens.lastIndex) {
        val next = raw.removeRange(target.start, tokens[tokenIndex + 1].start)
        if (tokenIndex == 0) next.trimStart() else next
    } else {
        raw.removeRange(tokens[tokenIndex - 1].end, target.end).trimEnd()
    }
}
internal fun Draft.checked():Draft {
    if (accepted) throw DeliveryAlreadyAccepted()
    require(!unsafeHeader.containsMatchIn(subject) && subject.length<=300 && (body.isNotBlank() || files.isNotEmpty()))
    if (files.isNotEmpty()) validateFiles(files)
    val tos=addresses(to);val copies=addresses(cc);val hidden=addresses(bcc)
    val all=tos+copies+hidden
    require(tos.isNotEmpty() && all.size<=50 && all.distinctBy { it.lowercase() }.size==all.size)
    return copy(to=tos.joinToString(", "),cc=copies.joinToString(", "),bcc=hidden.joinToString(", "),subject=subject.trim())
}
internal fun replyAddress(raw:String):String = runCatching {
    val single = InternetAddress.parseHeader(raw,true).single()
    require(!single.isGroup); addresses(single.address).single()
}.getOrDefault("")
internal fun subjectFor(title:String, forward:Boolean):String {
    val s=title.replace(unsafeHeader," ").trim()
    val prefix=if(forward)"Fwd:" else "Re:"
    return (if(s.startsWith(prefix,true))s else "$prefix $s").take(300)
}
internal fun composeMime(session:Session,from:String,draft:Draft,attachments:List<MailFile> = emptyList(),cfg:AccountSettings = MailRouting.of(from)):MimeMessage {
    val d=draft.checked()
    require(attachments.map { it.spec } == d.files)
    return MimeMessage(session).apply {
        val nick=cfg.senderNick.trim()
        setFrom(if (nick.isNotEmpty()) InternetAddress(addresses(from).single(),nick,"UTF-8") else InternetAddress(addresses(from).single(),true))
        setRecipients(RecipientType.TO, d.to)
        if (d.cc.isNotEmpty()) setRecipients(RecipientType.CC,d.cc)
        val bcc=when{ d.bcc.isEmpty() && !cfg.bccSelf -> ""; d.bcc.isEmpty() -> from; cfg.bccSelf -> d.bcc+","+from; else -> d.bcc }
        if (bcc.isNotEmpty()) setRecipients(RecipientType.BCC,bcc)
        setSubject(d.subject,"UTF-8")
        if (Regex("<[!-~]{1,240}@[!-~]{1,240}>").matches(d.parent) && d.parent.count{it=='<'}==1 && d.parent.count{it=='>'}==1) {
            setHeader("In-Reply-To", d.parent);setHeader("References", d.parent)
        }
        sentDate=Date()
        if (attachments.isEmpty()) setText(d.body,"UTF-8") else {
            val parts = MimeMultipart("mixed")
            parts.addBodyPart(MimeBodyPart().apply { setText(d.body,"UTF-8") })
            attachments.forEach { file ->
                parts.addBodyPart(MimeBodyPart().apply {
                    dataHandler = DataHandler(ByteArrayDataSource(file.bytes, file.spec.mime))
                    disposition = Part.ATTACHMENT
                    fileName = file.spec.name
                    setHeader("Content-Transfer-Encoding", "base64")
                })
            }
            setContent(parts)
        }
        saveChanges()
    }
}
internal fun gmailPayload(from:String,draft:Draft,attachments:List<MailFile> = emptyList(),cfg:AccountSettings = MailRouting.of(from)):ByteArray {
    val mime=composeMime(Session.getInstance(Properties()),from,draft,attachments,cfg)
    // Gmail derives its envelope from the To, Cc and Bcc headers of the raw message.
    val out = ByteArrayOutputStream()
    out.write("{\"raw\":\"".toByteArray())
    java.util.Base64.getUrlEncoder().withoutPadding().wrap(out).use { mime.writeTo(it) }
    out.write("\"}".toByteArray())
    return out.toByteArray()
}
internal fun smtpSend(from:String,password:String,draft:Draft,attachments:List<MailFile> = emptyList()){
    smtpSendWith(from,password,from,draft,attachments,MailRouting.of(from))
}

internal fun smtpSendWith(
    from: String, password: String, login: String, draft: Draft, attachments: List<MailFile>,
    cfg: AccountSettings, canSubmit: () -> Boolean = { true }
) {
    DeliveryDeadline().use { deadline ->
        submitOnce(prepare = {
            val host = cfg.smtpHost.ifBlank { AccountSettings.defaults(from).smtpHost.ifBlank { error("Unsupported mail provider") } }
            val ssl = cfg.smtpSecurity == MailSecurity.SSL
            val prefix = if (ssl) "mail.smtps" else "mail.smtp"
            val session = Session.getInstance(Properties().apply {
                put("$prefix.socketFactory", DeliverySocketFactory(deadline))
                put("$prefix.ssl.socketFactory", DeliverySslSocketFactory(deadline))
                setProperty("$prefix.socketFactory.fallback", "false")
                setProperty("$prefix.ssl.socketFactory.fallback", "false")
                setProperty("$prefix.ssl.checkserveridentity", "true")
                setProperty("$prefix.ssl.protocols", "TLSv1.3 TLSv1.2")
                setProperty("$prefix.auth", "true")
                setProperty("$prefix.connectiontimeout", "15000")
                setProperty("$prefix.timeout", "30000")
                setProperty("$prefix.writetimeout", "30000")
                setProperty("$prefix.quitwait", "false")
                setProperty("$prefix.sendpartial", "false")
                if (!ssl) {
                    setProperty("mail.smtp.starttls.enable", "true")
                    setProperty("mail.smtp.starttls.required", "true")
                }
            })
            val mail = composeMime(session, from, draft, attachments, cfg)
            val envelope = mail.allRecipients
            mail.removeHeader("Bcc")
            val secret = if (cfg.smtpKey.isNotBlank()) cfg.smtpKey else password
            val transport: SMTPTransport = if (ssl) SMTPSSLTransport(session, URLName("smtps", host, cfg.smtpPort, null, null, null))
                else SMTPTransport(session, URLName("smtp", host, cfg.smtpPort, null, null, null))
            try {
                transport.connect(host, cfg.smtpPort, login, secret)
            } catch (e: Exception) {
                try { transport.close() } catch (_: Exception) { }
                throw e
            }
            Triple(transport, mail, envelope)
        }, submit = { (transport, mail, envelope) ->
            // JavaMail does not expose a reliable DATA-acceptance boundary on every
            // exception. All sendMessage exceptions (including partial send) are unknown.
            beforeSubmission {
                deadline.check()
                if (!canSubmit()) throw SenderChangedException()
            }
            transport.sendMessage(mail, envelope)
        }, close = { (transport, _, _) -> transport.close() })
    }
}
