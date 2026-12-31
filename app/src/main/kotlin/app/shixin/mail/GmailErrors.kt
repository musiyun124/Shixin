package app.shixin.mail

internal enum class GmailHttpOutcome {
    OK,
    CONSENT,
    RATE_LIMITED,
    NOT_FOUND,
    HISTORY_EXPIRED,
    HISTORY_PAGE_FAILED,
    OTHER
}

private val GMAIL_RATE_LIMIT_MARKERS = listOf(
    "rateLimitExceeded",
    "userRateLimitExceeded",
    "quotaExceeded",
    "dailyLimitExceeded",
    "RESOURCE_EXHAUSTED",
    "rate limit exceeded",
    "quota exceeded"
)

// Only a cursor-specific 400 is evidence of expiry. An ambiguous 404 with a
// page token must be retried without the token before discarding the cursor.
internal fun gmailInvalidPageToken(status: Int, body: String): Boolean =
    status in listOf(400, 404) && body.lowercase().let { text ->
        ("invalid" in text || "expired" in text || "not found" in text) &&
            ("pagetoken" in text || "page token" in text || "page_token" in text)
    }

private fun historyFailure(status: Int, body: String, first: Boolean): GmailHttpOutcome {
    val text = body.lowercase()
    val start = "starthistoryid" in text || "start history" in text || "start_history_id" in text
    return when {
        gmailInvalidPageToken(status, body) -> if (first) GmailHttpOutcome.OTHER else GmailHttpOutcome.HISTORY_PAGE_FAILED
        start && (status == 404 || "invalid" in text || "expired" in text || "too old" in text) -> GmailHttpOutcome.HISTORY_EXPIRED
        status == 404 -> if (first) GmailHttpOutcome.HISTORY_EXPIRED else GmailHttpOutcome.HISTORY_PAGE_FAILED
        else -> GmailHttpOutcome.OTHER
    }
}

internal fun gmailHttpOutcome(
    status: Int,
    errorBody: String,
    isHistory: Boolean = false,
    historyFirstPage: Boolean = false
): GmailHttpOutcome = when (status) {
    200 -> GmailHttpOutcome.OK
    401 -> GmailHttpOutcome.CONSENT
    429 -> GmailHttpOutcome.RATE_LIMITED
    403 -> if (GMAIL_RATE_LIMIT_MARKERS.any { errorBody.contains(it, ignoreCase = true) }) {
        GmailHttpOutcome.RATE_LIMITED
    } else {
        GmailHttpOutcome.CONSENT
    }
    400, 404 -> when {
        isHistory -> historyFailure(status, errorBody, historyFirstPage)
        status == 404 -> GmailHttpOutcome.NOT_FOUND
        else -> GmailHttpOutcome.OTHER
    }
    else -> GmailHttpOutcome.OTHER
}
