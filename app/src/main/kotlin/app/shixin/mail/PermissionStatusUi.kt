package app.shixin.mail

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.net.ConnectivityManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AccessSnapshot(
    val notification: NotificationAccess,
    val notifyDisabledAccounts: Int,
    val batteryIgnored: Boolean,
    val backgroundDataAllowed: Boolean,
    val autoStart: CheckState,
    val autoStartStatus: String,
    val autoStartHint: String
)

private data class PermissionRefreshKey(
    val context: Context,
    val tick: Int,
    val isTop: Boolean,
    val accountNotifyKey: String
)

private object SystemAccess {
    fun snapshot(ctx: Context): AccessSnapshot {
        val app = ctx.applicationContext
        val notification = currentNotificationAccess(app)
        val notifyDisabledAccounts = notificationDisabledAccountCount(app)
        val pm = app.getSystemService(PowerManager::class.java)
        val batteryIgnored = runCatching { pm?.isIgnoringBatteryOptimizations(app.packageName) == true }.getOrDefault(false)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val restrictStatus = runCatching {
            cm?.restrictBackgroundStatus ?: ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED
        }.getOrDefault(ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED)
        val backgroundDataOk = backgroundDataAllowed(
            restrictStatus, ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        )
        val provider = queryColorOsAutoStart(app)
        val bootTime = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val lastBoot = app.getSharedPreferences("sample", Context.MODE_PRIVATE).getLong("lastBootAt", 0L)
        val evidence = bootAutostartEvidence(lastBoot, bootTime)
        val autoState = when (provider) {
            true -> CheckState.OK
            false -> CheckState.LIMITED
            null -> evidence
        }
        val autoStatus = when {
            provider == true -> "已允许"
            provider == false -> "未允许"
            evidence == CheckState.OK -> "已允许"
            else -> "未确认"
        }
        val autoHint = when {
            provider != null -> "ColorOS 自启动管理状态"
            evidence == CheckState.OK -> "本次开机已收到启动广播（自启动已生效）"
            else -> "系统未开放查询，点击前往系统设置确认"
        }
        return AccessSnapshot(notification, notifyDisabledAccounts, batteryIgnored, backgroundDataOk, autoState, autoStatus, autoHint)
    }

    private fun queryColorOsAutoStart(ctx: Context): Boolean? {
        return try {
            val extras = Bundle().apply { putStringArrayList("packageList", arrayListOf(ctx.packageName)) }
            val result = ctx.contentResolver.call(
                Uri.parse("content://com.oplus.startup.provider"), "getStartupState", "", extras
            )
            if (result != null && result.containsKey(ctx.packageName)) result.getBoolean(ctx.packageName) else null
        } catch (e: Throwable) {
            null
        }
    }
}

private fun launchFirst(ctx: Context, vararg intents: Intent): Boolean {
    for (intent in intents) {
        val target = if (ctx is Activity) intent else Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { ctx.startActivity(target); true }.getOrDefault(false)) return true
    }
    return false
}

private fun appDetailsIntent(ctx: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))

private fun openNotificationSettings(ctx: Context) {
    val pkg = ctx.packageName
    launchFirst(
        ctx,
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg),
        appDetailsIntent(ctx)
    )
}

private fun openBatteryOptimizationSettings(ctx: Context) {
    val pkg = ctx.packageName
    val pm = ctx.getSystemService(PowerManager::class.java)
    val ignoring = runCatching { pm?.isIgnoringBatteryOptimizations(pkg) == true }.getOrDefault(false)
    val first = if (ignoring) {
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    } else {
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg"))
    }
    launchFirst(
        ctx,
        first,
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        appDetailsIntent(ctx)
    )
}

private fun openAutoStartSettings(ctx: Context) {
    launchFirst(
        ctx,
        Intent().setComponent(ComponentName("com.oplus.battery", "com.oplus.startupapp.view.StartupAppListActivity")),
        Intent("com.oplus.battery.permission.startup.StartupAppListActivity").setPackage("com.oplus.battery"),
        Intent("safe.intent.action.OPT_AUTO_APP_ACTIVITY").setPackage("com.oplus.battery"),
        appDetailsIntent(ctx)
    )
}

private fun openBackgroundDataSettings(ctx: Context) {
    val pkg = ctx.packageName
    launchFirst(
        ctx,
        Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS, Uri.parse("package:$pkg")),
        appDetailsIntent(ctx)
    )
}

@Composable
private fun PermissionRow(title: String, state: CheckState, status: String, summary: String, onClick: () -> Unit) {
    val statusColor = when (state) {
        CheckState.OK -> colors.accentOnSurface
        CheckState.LIMITED -> Color(0xFFE5484D)
        CheckState.UNKNOWN -> colors.onSurfaceVariant
    }
    Item(
        onClick = onClick,
        summary = {
            Text(text = summary, kind = CouiTextKind.ItemSummary, color = colors.onSurfaceVariant, maxLines = 3)
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = status, kind = CouiTextKind.ItemValue, color = statusColor)
                PreferenceArrow()
            }
        }
    ) { Text(text = title, kind = CouiTextKind.ItemTitle) }
}

@Composable
private fun InfoRow(title: String, state: CheckState, status: String, summary: String) {
    val statusColor = when (state) {
        CheckState.OK -> colors.accentOnSurface
        CheckState.LIMITED -> Color(0xFFE5484D)
        CheckState.UNKNOWN -> colors.onSurfaceVariant
    }
    Item(
        summary = {
            Text(text = summary, kind = CouiTextKind.ItemSummary, color = colors.onSurfaceVariant, maxLines = 3)
        },
        trailing = {
            Text(text = status, kind = CouiTextKind.ItemValue, color = statusColor)
        }
    ) { Text(text = title, kind = CouiTextKind.ItemTitle) }
}

@Composable
internal fun PermissionStatusPage(
    onOpenMailboxes: () -> Unit,
    isTop: Boolean,
    accountNotifyKey: String
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        // 页面在 RESUMED 状态首次组合时，addObserver 会同步补发一次 ON_RESUME；初始查询已覆盖该状态，跳过以免重复启动。
        var skipReplayResume = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (skipReplayResume) skipReplayResume = false else tick++
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    // isTop 与 accountNotifyKey 作为刷新键：从我的邮箱/账号设置返回、或账户通知开关变化时重新查询；隐藏时不做 IO。
    val refreshKey = PermissionRefreshKey(ctx, tick, isTop, accountNotifyKey)
    val snap by produceState<AccessSnapshot?>(initialValue = null, refreshKey) {
        if (isTop) value = withContext(Dispatchers.IO) { SystemAccess.snapshot(ctx) }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Group(title = "权限与后台运行") {
            val current = snap
            if (current == null) {
                InfoRow(
                    "权限状态",
                    CheckState.UNKNOWN,
                    "正在检查…",
                    "正在读取系统权限与邮箱通知设置"
                )
            } else {
                val notifyState = if (current.notification == NotificationAccess.ENABLED) CheckState.OK else CheckState.LIMITED
                val notifyStatus = when (current.notification) {
                    NotificationAccess.PERMISSION_DENIED -> "未授权"
                    NotificationAccess.APP_DISABLED -> "已关闭"
                    NotificationAccess.CHANNEL_DISABLED -> "渠道已关闭"
                    NotificationAccess.CHANNEL_SILENT -> "已静音"
                    NotificationAccess.ENABLED -> "已开启"
                }
                val notifySummary = when (current.notification) {
                    NotificationAccess.PERMISSION_DENIED -> "未授予通知权限，无法显示新邮件通知"
                    NotificationAccess.APP_DISABLED -> "系统已关闭应用通知，无法显示新邮件通知"
                    NotificationAccess.CHANNEL_DISABLED -> "新邮件通知渠道已被关闭，无法显示新邮件通知"
                    NotificationAccess.CHANNEL_SILENT -> "新邮件通知渠道已静音，通知不响铃或振动"
                    NotificationAccess.ENABLED -> "新邮件通知可正常显示"
                }
                PermissionRow(
                    "通知权限",
                    notifyState,
                    notifyStatus,
                    notifySummary
                ) { openNotificationSettings(ctx) }
                Divider()
                PermissionRow(
                    "邮箱通知设置",
                    if (current.notifyDisabledAccounts == 0) CheckState.OK else CheckState.LIMITED,
                    if (current.notifyDisabledAccounts == 0) "全部开启" else "${current.notifyDisabledAccounts} 个已关闭",
                    "每个邮箱可在账号设置中独立控制新邮件通知，关闭不影响邮件同步"
                ) { onOpenMailboxes() }
                Divider()
                PermissionRow(
                    "电池优化",
                    if (current.batteryIgnored) CheckState.OK else CheckState.LIMITED,
                    if (current.batteryIgnored) "已忽略" else "未忽略",
                    "允许拾信忽略电池优化，避免后台同步被系统限制"
                ) { openBatteryOptimizationSettings(ctx) }
                Divider()
                PermissionRow("自启动", current.autoStart, current.autoStartStatus, current.autoStartHint) {
                    openAutoStartSettings(ctx)
                }
                Divider()
                PermissionRow(
                    "后台数据",
                    if (current.backgroundDataAllowed) CheckState.OK else CheckState.LIMITED,
                    if (current.backgroundDataAllowed) "已允许" else "已限制",
                    "允许应用在后台使用移动数据同步邮件"
                ) { openBackgroundDataSettings(ctx) }
            }
        }
        T("点击各项前往对应设置，返回后自动刷新状态", 13, c = colors.onSurfaceVariant,
            m = Modifier.padding(horizontal = 24.dp, vertical = 8.dp), lines = 2)
    }
}
