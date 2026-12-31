package app.shixin.mail

import org.json.JSONObject

fun main() {
    // Per-account sync mode parsing, labels and scheduling periods.
    check(SyncMode.of(null) == SyncMode.MANUAL)
    check(SyncMode.of("bogus") == SyncMode.MANUAL)
    check(SyncMode.of("manual") == SyncMode.MANUAL)
    check(SyncMode.of("realtime") == SyncMode.REALTIME)
    check(SyncMode.of("15m") == SyncMode.MIN15)
    check(SyncMode.of("1h") == SyncMode.HOUR1)
    check(SyncMode.of("4h") == SyncMode.HOUR4)
    check(SyncMode.of("12h") == SyncMode.HOUR12)
    check(SyncMode.entries.map { it.label } ==
        listOf("手动", "实时", "每隔 15 分钟", "每隔 1 小时", "每隔 4 小时", "每隔 12 小时"))
    check(SyncMode.MANUAL.periodMillis() == 0L)
    check(SyncMode.REALTIME.periodMillis() == 15L * 60 * 1000)
    check(SyncMode.MIN15.periodMillis() == 15L * 60 * 1000)
    check(SyncMode.HOUR1.periodMillis() == 60L * 60 * 1000)
    check(SyncMode.HOUR4.periodMillis() == 240L * 60 * 1000)
    check(SyncMode.HOUR12.periodMillis() == 720L * 60 * 1000)
    // New accounts default to manual; the encrypted metadata round-trips syncMode.
    val defaultCfg = AccountSettings.from(JSONObject("{}"), "user@qq.com", false)
    check(defaultCfg.syncMode == "manual")
    val encodedCfg = AccountSettings(syncMode = SyncMode.HOUR12.key).encode(false, "user@qq.com")
    check(encodedCfg.optString("syncMode") == "12h")
    val decodedCfg = AccountSettings.from(encodedCfg, "user@qq.com", false)
    check(decodedCfg.syncMode == "12h")

    // Boot-receipt fallback evidence for OEM autostart pages.
    check(bootAutostartEvidence(0L, 100_000L) == CheckState.UNKNOWN)
    check(bootAutostartEvidence(94_999L, 100_000L) == CheckState.UNKNOWN)
    check(bootAutostartEvidence(95_000L, 100_000L) == CheckState.OK)
    check(bootAutostartEvidence(120_000L, 100_000L) == CheckState.OK)

    // Background data mapping: only RESTRICT_BACKGROUND_STATUS_ENABLED counts as restricted.
    check(backgroundDataAllowed(1, 3))
    check(backgroundDataAllowed(2, 3))
    check(!backgroundDataAllowed(3, 3))

    // Sender/subject/snippet formatting keeps the notification readable.
    check(alertSender("Alice <alice@example.com>") == "Alice")
    check(alertSender("noreply@example.com") == "example.com")
    check(alertSender("  ") == "未知发件人")
    check(alertSubject("  \n ") == "无主题")
    check(alertSubject("  Hello\nWorld  ") == "Hello World")
    val bodyMail = alertMailWithBody("Bob <bob@example.com>", "Weekly report",
        "View in browser\nLogo weekly report text", null)
    check(bodyMail.from == "Bob")
    check(bodyMail.subject == "Weekly report")
    check(bodyMail.snippet == "weekly report text")
    check(bodyMail.snippet.length <= 140)
    val htmlMail = alertMailWithBody("Carol <carol@example.com>", "HTML",
        "", "<html><body><p>Hello <b>HTML</b> body</p></body></html>")
    check(htmlMail.snippet == "Hello HTML body")
    val longSnippet = alertMailFromSnippet("Dan <dan@example.com>", "Long", "x".repeat(400))
    check(longSnippet.snippet.length == 140)

    // IMAP UID marker progression.
    val first = imapScan(0L, 0L, 1234L, 100L)
    check(!first.notify && first.marker == 99L)
    val reset = imapScan(1234L, 50L, 5678L, 100L)
    check(!reset.notify && reset.marker == 99L)
    val newMail = imapScan(1234L, 99L, 1234L, 104L)
    check(newMail.notify && newMail.startUid == 100L && newMail.endUid == 103L && newMail.marker == 103L)
    val quiet = imapScan(1234L, 103L, 1234L, 104L)
    check(!quiet.notify && quiet.marker == 103L)
    val stale = imapScan(1234L, 200L, 1234L, 104L)
    check(!stale.notify && stale.marker == 200L)
    val emptyBox = imapScan(0L, 0L, 9L, 1L)
    check(!emptyBox.notify && emptyBox.marker == 0L)

    // Muting skips notification fetches but still detects mail for cache/status.
    val uids = listOf(0L, -1L, 103L, 100L)
    val muted = imapArrivals(uids, notifyNewMail = false) { it }
    check(muted.hasNewMail && muted.forAlerts.isEmpty())
    val gap = imapArrivals(listOf(0L, -1L), notifyNewMail = false) { it }
    check(!gap.hasNewMail && gap.forAlerts.isEmpty())
    val enabled = imapArrivals(uids, notifyNewMail = true) { it }
    check(enabled.hasNewMail && enabled.forAlerts.map { it.second } == listOf(100L, 103L))

    // An absent profile cursor must not suppress the normal history request.
    check(gmailHistoryUnchanged("900", "900"))
    check(!gmailHistoryUnchanged("900", "901"))
    check(!gmailHistoryUnchanged("900", ""))
    check(!gmailHistoryUnchanged(" ", " "))

    // Gmail history parsing deduplicates message ids and ignores other entries.
    val history = JSONObject("""{
      "historyId": "900",
      "history": [
        {"id":"1","messagesAdded":[{"message":{"id":"m1","labelIds":["INBOX","UNREAD"]}},
                                   {"message":{"id":"m2","labelIds":["INBOX"]}},
                                   {"message":{"id":"m1","labelIds":["INBOX"]}}]},
        {"id":"2","messagesDeleted":[{"message":{"id":"m9"}}]},
        {"id":"3","messagesAdded":[{"message":{"id":""}}]}
      ]
    }""")
    check(gmailNewMessageIds(history) == listOf("m1", "m2"))
    check(gmailNewMessageIds(JSONObject("{}")).isEmpty())
    check(gmailNewMessageIds(JSONObject("""{"history":[{"id":"1","messagesDeleted":[]}]}""")).isEmpty())

    // Gmail message detail filtering and header decoding.
    check(gmailAlertLabels(setOf("INBOX", "UNREAD")))
    check(!gmailAlertLabels(setOf("INBOX", "TRASH")))
    check(!gmailAlertLabels(setOf("INBOX", "SPAM")))
    check(!gmailAlertLabels(setOf("SENT")))
    check(!gmailAlertLabels(emptySet()))
    val detail = JSONObject("""{
      "id": "m1",
      "labelIds": ["INBOX", "UNREAD"],
      "internalDate": "1700000000000",
      "snippet": "  Preview   text  ",
      "payload": {"headers": [
        {"name":"From","value":"Alice <alice@example.com>"},
        {"name":"Subject","value":"=?UTF-8?B?5Lit5paH5Li76aKY?="}
      ]}
    }""")
    val gmailMail = gmailAlertMail(detail)
    check(gmailMail != null)
    check(gmailMail!!.from == "Alice")
    check(gmailMail.subject == "中文主题")
    check(gmailMail.snippet == "Preview text")
    check(gmailMail.time == 1700000000000L)
    check(gmailMail.id == "m1")
    check(gmailAlertMail(JSONObject("""{"id":"x","labelIds":["TRASH"],"snippet":"s"}""")) == null)
    check(gmailAlertMail(JSONObject("""{"id":"x","snippet":"s"}""")) == null)

    // Per-account new-mail notification preference is independent from syncMode.
    val defaultNotify = AccountSettings.from(JSONObject("{}"), "user@qq.com", false)
    check(defaultNotify.notifyNewMail)
    val legacyNotify = AccountSettings.from(JSONObject("""{"syncMode":"1h"}"""), "user@qq.com", false)
    check(legacyNotify.notifyNewMail)
    check(legacyNotify.syncMode == "1h")
    val notifyOff = AccountSettings(syncMode = SyncMode.HOUR4.key, notifyNewMail = false)
    val notifyEncoded = notifyOff.encode(false, "user@qq.com")
    check(notifyEncoded.has("notifyNewMail"))
    check(!notifyEncoded.optBoolean("notifyNewMail"))
    check(notifyEncoded.optString("syncMode") == "4h")
    val notifyDecoded = AccountSettings.from(notifyEncoded, "user@qq.com", false)
    check(!notifyDecoded.notifyNewMail)
    check(notifyDecoded.syncMode == "4h")
    val notifyOn = AccountSettings(syncMode = SyncMode.HOUR4.key, notifyNewMail = true)
        .encode(false, "user@qq.com")
    check(notifyOn.optBoolean("notifyNewMail"))
    check(notifyOn.optString("syncMode") == "4h")

    // Empty mailbox baseline (validity saved, marker=0) must not swallow the first UID=1 mail.
    val emptyBaseline = imapScan(0L, 0L, 9L, 1L)
    check(!emptyBaseline.notify && emptyBaseline.marker == 0L)
    val firstAfterEmpty = imapScan(9L, 0L, 9L, 2L)
    check(firstAfterEmpty.notify && firstAfterEmpty.startUid == 1L &&
        firstAfterEmpty.endUid == 1L && firstAfterEmpty.marker == 1L)
    val negativeMarker = imapScan(9L, -5L, 9L, 2L)
    check(negativeMarker.notify && negativeMarker.startUid == 1L && negativeMarker.endUid == 1L)
    check(MAX_ALERTS_PER_SCAN == 10)
    check(MAX_PENDING_ALERTS == 200)
    check(MAX_NOTIFIED_ALERTS == 1000)
    check(MAX_ALERT_ATTEMPTS == 6)
    check(ALERT_BULK_THRESHOLD == 20)
    check(MAX_NOTIFIED_ALERTS >= MAX_PENDING_ALERTS + ALERT_BULK_THRESHOLD + MAX_ALERTS_PER_SCAN)

    // Durable pending alert ordering and bounded batches preserve remaining items.
    val pa = PendingAlert("b", "B", "s", "", 0L, order = 2L)
    val pb = PendingAlert("a", "A", "s", "", 0L, order = 2L)
    val pc = PendingAlert("c", "C", "s", "", 0L, order = 1L)
    check(nextPendingAlerts(listOf(pa, pb, pc), 2).map { it.id } == listOf("c", "a"))
    check(requeueOrder(emptyList()) == 1L)
    check(requeueOrder(listOf(pa, pb, pc)) == 3L)
    val many = (1..25).map { PendingAlert("id$it", "F", "S", "", 0L, order = it.toLong()) }
    val batch = nextPendingAlerts(many)
    check(batch.size == 10)
    check(batch.map { it.id } == (1..10).map { "id$it" })
    val seen = batch.map { it.id }.toSet()
    val rest = many.filter { it.id !in seen }
    check(rest.size == 15)
    check(nextPendingAlerts(rest).map { it.id } == (11..20).map { "id$it" })
    val converted = pendingAlertFromMail(AlertMail("F", "S", "sn", 123L, "i:1:2"), 7L, needsMetadata = true)
    check(converted.id == "i:1:2" && converted.from == "F" && converted.time == 123L)
    check(converted.order == 7L && converted.needsMetadata && converted.attempts == 0)

    // Notification access states.
    check(notificationAccess(false, true, 4) == NotificationAccess.PERMISSION_DENIED)
    check(notificationAccess(true, false, 4) == NotificationAccess.APP_DISABLED)
    check(notificationAccess(true, true, null) == NotificationAccess.ENABLED)
    check(notificationAccess(true, true, 0) == NotificationAccess.CHANNEL_DISABLED)
    check(notificationAccess(true, true, 1) == NotificationAccess.CHANNEL_SILENT)
    check(notificationAccess(true, true, 2) == NotificationAccess.CHANNEL_SILENT)
    check(notificationAccess(true, true, 3) == NotificationAccess.ENABLED)
    check(notificationAccess(true, true, 4) == NotificationAccess.ENABLED)
    check(notificationAccess(false, false, 0) == NotificationAccess.PERMISSION_DENIED)
    check(notificationAccess(true, false, 0) == NotificationAccess.APP_DISABLED)
    check(notificationAccess(true, true, -1) == NotificationAccess.CHANNEL_DISABLED)

    // Gmail HTTP error classification: auth vs rate limit vs expired history baseline.
    check(gmailHttpOutcome(401, "") == GmailHttpOutcome.CONSENT)
    check(gmailHttpOutcome(429, "") == GmailHttpOutcome.RATE_LIMITED)
    listOf("rateLimitExceeded", "userRateLimitExceeded", "quotaExceeded",
        "dailyLimitExceeded", "RESOURCE_EXHAUSTED").forEach { marker ->
        check(gmailHttpOutcome(403, """{"error":{"errors":[{"reason":"$marker"}]}}""") ==
            GmailHttpOutcome.RATE_LIMITED)
    }
    check(gmailHttpOutcome(403, """{"error":{"message":"forbidden"}}""") == GmailHttpOutcome.CONSENT)
    check(gmailHttpOutcome(404, "") == GmailHttpOutcome.NOT_FOUND)
    check(gmailHttpOutcome(404, "", isHistory = true, historyFirstPage = true) ==
        GmailHttpOutcome.HISTORY_EXPIRED)
    check(gmailHttpOutcome(404, "", isHistory = true, historyFirstPage = false) ==
        GmailHttpOutcome.HISTORY_PAGE_FAILED)
    check(gmailHttpOutcome(400, "", isHistory = true, historyFirstPage = true) ==
        GmailHttpOutcome.OTHER)
    check(gmailHttpOutcome(400, "Bad request", isHistory = true, historyFirstPage = false) ==
        GmailHttpOutcome.OTHER)
    check(gmailHttpOutcome(400, "Invalid startHistoryId", isHistory = true, historyFirstPage = true) ==
        GmailHttpOutcome.HISTORY_EXPIRED)
    check(gmailHttpOutcome(400, "Invalid pageToken", isHistory = true, historyFirstPage = false) ==
        GmailHttpOutcome.HISTORY_PAGE_FAILED)
    check(gmailHttpOutcome(400, "") == GmailHttpOutcome.OTHER)
    check(gmailHttpOutcome(200, "") == GmailHttpOutcome.OK)
    check(gmailHttpOutcome(500, "") == GmailHttpOutcome.OTHER)

    // Sanitized sync error labels and status summaries.
    val authLabel = syncErrorLabel(SyncErrorKind.AUTH, "user@example.com token=abc")
    val consentLabel = syncErrorLabel(SyncErrorKind.CONSENT, "user@example.com")
    val networkLabel = syncErrorLabel(SyncErrorKind.NETWORK, "user@example.com")
    val rateLimitLabel = syncErrorLabel(SyncErrorKind.RATE_LIMIT, "user@example.com token=abc")
    val otherEmpty = syncErrorLabel(SyncErrorKind.OTHER)
    val otherClass = syncErrorLabel(SyncErrorKind.OTHER, "IOException")
    val otherSensitive = syncErrorLabel(SyncErrorKind.OTHER, "user@example.com password=123")
    check(authLabel == "登录验证失败，请检查授权码")
    check(consentLabel == "Gmail 授权失效，请重新授权")
    check(networkLabel == "网络连接失败")
    check(rateLimitLabel == "Gmail 请求过于频繁，请稍后重试")
    check(otherEmpty == "同步失败")
    check(otherClass == "同步失败（IOException）")
    check(otherSensitive == "同步失败")
    check(listOf(authLabel, consentLabel, networkLabel, rateLimitLabel, otherEmpty, otherClass, otherSensitive).none {
        it.contains("example.com") || it.contains("token") || it.contains("password") || it.contains("123")
    })
    check(syncStatusSummary("realtime", true, false) == "正在同步…")
    check(syncStatusSummary("realtime", false, true) == "实时监听中")
    check(syncStatusSummary("realtime", false, false) == "正在连接实时监听…")
    check(syncStatusSummary("manual", false, false) == "仅手动同步")
    check(syncStatusSummary("15m", false, false) == "等待下次定时同步")
    check(syncStatusSummary("bogus", false, false) == "等待下次定时同步")
    check(syncStatusSummary("manual", true, false) == "正在同步…")
    check(syncStatusSummary("1h", false, true) == "等待下次定时同步")

    // Stable per-account/message identities.
    check(gmailAlertKey("m1") == "g:m1")
    check(imapAlertKey(9L, 1L) == "i:9:1")
    check(gmailAlertKey("m1") != gmailAlertKey("m2"))
    check(imapAlertKey(9L, 1L) != imapAlertKey(10L, 1L))
    check(notificationIdentity("ownerA", "g:1") != notificationIdentity("ownerB", "g:1"))
    check(notificationIdentity("ownerA", "g:1") != notificationIdentity("ownerA", "g:2"))
    check(notificationIdentity("ownerA", "g:1") == notificationIdentity("ownerA", "g:1"))

    // Retry backoff is monotonic and capped.
    check(alertRetryDelayMs(0) == alertRetryDelayMs(1))
    check(alertRetryDelayMs(1) == 60_000L)
    check(alertRetryDelayMs(2) == 120_000L)
    check(alertRetryDelayMs(3) == 240_000L)
    check(alertRetryDelayMs(6) == 1_920_000L)
    check(alertRetryDelayMs(7) == 3_600_000L)
    check(alertRetryDelayMs(100) == 3_600_000L)
    val retryDelays = (1..20).map { alertRetryDelayMs(it) }
    check(retryDelays.zipWithNext().all { (a, b) -> b >= a })
    check(retryDelays.all { it <= 3_600_000L })

    // Retry decisions: permanent failures abandon, transient/auth retry until the cap.
    val retryBase = PendingAlert("r1", "F", "S", "", 0L, order = 1L)
    check(alertRetryDecision(retryBase, AlertFailure.NOT_FOUND, 1_000L) == null)
    check(alertRetryDecision(retryBase, AlertFailure.PERMANENT, 1_000L) == null)
    val transient1 = alertRetryDecision(retryBase, AlertFailure.TRANSIENT, 1_000L)
    check(transient1 != null)
    check(transient1!!.attempts == 1)
    check(transient1.nextAttemptAt == 1_000L + 60_000L)
    check(transient1.lastError == "TRANSIENT")
    val auth1 = alertRetryDecision(retryBase, AlertFailure.AUTH, 1_000L)
    check(auth1 != null)
    check(auth1!!.attempts == 1)
    check(auth1.nextAttemptAt == 1_000L + 60_000L)
    check(auth1.lastError == "AUTH")
    val almost = retryBase.copy(attempts = MAX_ALERT_ATTEMPTS - 1)
    check(alertRetryDecision(almost, AlertFailure.TRANSIENT, 1_000L) == null)
    check(alertRetryDecision(almost, AlertFailure.AUTH, 1_000L) == null)

    // dueAlerts filters entries that are not yet due and keeps order.
    val dueNow = 1_000_000L
    val dueEarly = PendingAlert("d1", "F", "S", "", 0L, order = 3L, nextAttemptAt = dueNow)
    val dueFirst = PendingAlert("d2", "F", "S", "", 0L, order = 1L, nextAttemptAt = dueNow - 1L)
    val notDue = PendingAlert("d3", "F", "S", "", 0L, order = 2L, nextAttemptAt = dueNow + 1L)
    check(dueAlerts(listOf(dueEarly, dueFirst, notDue), dueNow).map { it.id } == listOf("d2", "d1"))
    check(dueAlerts(listOf(notDue), dueNow).isEmpty())

    // Bulk planning: summarize overflow instead of dropping or freezing.
    fun planned(n: Int) = (1..n).map { PendingAlert("p$it", "F", "S", "", 0L, order = it.toLong()) }
    val smallPlan = planAlerts(planned(5), 0)
    check(smallPlan.individual.map { it.order } == (1L..5L).toList())
    check(smallPlan.summarized == 0)
    val bulkPlan = planAlerts(planned(25), 0)
    check(bulkPlan.individual.size == 10)
    check(bulkPlan.individual.map { it.order } == (16L..25L).toList())
    check(bulkPlan.summarized == 15)
    check(bulkPlan.individual.size + bulkPlan.summarized == 25)
    val nearFull = planAlerts(planned(5), MAX_PENDING_ALERTS - 3)
    check(nearFull.individual.map { it.order } == listOf(3L, 4L, 5L))
    check(nearFull.summarized == 2)
    check(nearFull.individual.size + nearFull.summarized == 5)
    val fullQueue = planAlerts(planned(5), MAX_PENDING_ALERTS)
    check(fullQueue.individual.isEmpty())
    check(fullQueue.summarized == 5)
    val emptyPlan = planAlerts(emptyList(), 0)
    check(emptyPlan.individual.isEmpty() && emptyPlan.summarized == 0)
    val hugePlan = planAlerts(planned(600), 0)
    check(hugePlan.individual.size == 10)
    check(hugePlan.summarized == 590)
    check(hugePlan.individual.size + hugePlan.summarized == 600)
    check(summaryText(3) == "另有 3 封新邮件")
    check(summaryText(590) == "另有 590 封新邮件")

    // New PendingAlert fields default for legacy decoded data.
    val legacyEntry = PendingAlert("legacy", "F", "S", "", 0L, order = 1L)
    check(legacyEntry.nextAttemptAt == 0L)
    check(legacyEntry.lastError == "")
    check(!legacyEntry.posted)
    println("MailAlertsCheck OK")
}
