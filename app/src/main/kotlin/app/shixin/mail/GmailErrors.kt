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
    "RESOURCE_EXHAUSTED"
)

internal fun gmailHttpOutcome(
    status: Int,
    errorBody: String,
    isHistory: Boolean = false,
    historyFirstPage: Boolean = false
): GmailHttpOutcome = when (status) {
    200 -> GmailHttpOutcome.OK
    401 -> GmailHttpOutcome.CONSENT
    429 -> GmailHttpOutcome.RATE_LIMITED
    403 -> if (GMAIL_RATE_LIMIT_MARKERS.any { errorBody.contains(it) }) {
        GmailHttpOutcome.RATE_LIMITED
    } else {
        GmailHttpOutcome.CONSENT
    }
    404 -> when {
        isHistory && historyFirstPage -> GmailHttpOutcome.HISTORY_EXPIRED
        isHistory -> GmailHttpOutcome.HISTORY_PAGE_FAILED
        else -> GmailHttpOutcome.NOT_FOUND
    }
    400 -> when {
        isHistory && historyFirstPage -> GmailHttpOutcome.HISTORY_EXPIRED
        isHistory -> GmailHttpOutcome.HISTORY_PAGE_FAILED
        else -> GmailHttpOutcome.OTHER
    }
    else -> GmailHttpOutcome.OTHER
}
