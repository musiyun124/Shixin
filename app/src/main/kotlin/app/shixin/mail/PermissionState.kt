package app.shixin.mail

internal enum class CheckState { OK, LIMITED, UNKNOWN }

// Fallback autostart evidence: a BOOT_COMPLETED received during the current boot means autostart worked.
internal fun bootAutostartEvidence(lastBootAt: Long, currentBootTime: Long): CheckState =
    if (lastBootAt > 0L && lastBootAt >= currentBootTime - 5_000L) CheckState.OK else CheckState.UNKNOWN

internal fun backgroundDataAllowed(restrictBackgroundStatus: Int, restrictedStatus: Int): Boolean =
    restrictBackgroundStatus != restrictedStatus

internal enum class NotificationAccess { PERMISSION_DENIED, APP_DISABLED, CHANNEL_DISABLED, CHANNEL_SILENT, ENABLED }

internal fun notificationAccess(permission: Boolean, appEnabled: Boolean, channelImportance: Int?): NotificationAccess = when {
    !permission -> NotificationAccess.PERMISSION_DENIED
    !appEnabled -> NotificationAccess.APP_DISABLED
    channelImportance == null -> NotificationAccess.ENABLED
    channelImportance <= 0 -> NotificationAccess.CHANNEL_DISABLED
    channelImportance <= 2 -> NotificationAccess.CHANNEL_SILENT
    else -> NotificationAccess.ENABLED
}

internal enum class SyncErrorKind { AUTH, CONSENT, RATE_LIMIT, NETWORK, OTHER }

private val SIMPLE_CLASS_NAME = Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$")

internal fun syncErrorLabel(kind: SyncErrorKind, detail: String = ""): String = when (kind) {
    SyncErrorKind.AUTH -> "登录验证失败，请检查授权码"
    SyncErrorKind.CONSENT -> "Gmail 授权失效，请重新授权"
    SyncErrorKind.RATE_LIMIT -> "Gmail 请求过于频繁，请稍后重试"
    SyncErrorKind.NETWORK -> "网络连接失败"
    SyncErrorKind.OTHER -> {
        val clean = detail.trim().takeIf { SIMPLE_CLASS_NAME.matches(it) }
        if (clean == null) "同步失败" else "同步失败（$clean）"
    }
}

internal fun syncStatusSummary(syncMode: String, syncing: Boolean, watching: Boolean): String = when {
    syncing -> "正在同步…"
    syncMode == SyncMode.REALTIME.key && watching -> "实时监听中"
    syncMode == SyncMode.REALTIME.key -> "正在连接实时监听…"
    syncMode == SyncMode.MANUAL.key -> "仅手动同步"
    else -> "等待下次定时同步"
}
