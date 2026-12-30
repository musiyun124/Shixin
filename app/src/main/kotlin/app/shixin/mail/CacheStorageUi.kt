package app.shixin.mail

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings row for clearing only rebuildable LocalVault rows (RENDER/FILES).
 * Statistics, deletion and the in-memory render cache reset all run off the main thread.
 */
@Composable
internal fun CacheStorageItem(vault: LocalVault) {
    val toast = LocalShixinToast.current
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<CacheEstimate?>(null) }
    var loading by remember { mutableStateOf(true) }
    var clearing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }

    LaunchedEffect(refresh) {
        loading = true
        failed = false
        try {
            stats = withContext(Dispatchers.IO) { vault.reclaimableCacheStats() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            stats = null
            failed = true
            toast.show("无法统计缓存大小，请稍后重试")
        } finally {
            loading = false
        }
    }

    fun clearNow() {
        if (clearing || loading) return
        confirm = false
        clearing = true
        scope.launch {
            try {
                val cleared = try {
                    withContext(Dispatchers.IO) {
                        vault.clearReclaimableCache()
                        RenderMemoryCache.shared.clear()
                    }
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    stats = null
                    failed = true
                    toast.show("清理缓存失败，请重试")
                    false
                }
                if (cleared) {
                    try {
                        stats = withContext(Dispatchers.IO) { vault.reclaimableCacheStats() }
                        failed = false
                        toast.show("已清理可重建缓存")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        stats = null
                        failed = true
                        toast.show("已清理缓存，但统计失败，请点击重试")
                    }
                }
            } finally {
                clearing = false
            }
        }
    }

    val current = stats
    val status = when {
        clearing -> "清理中…"
        loading -> "正在统计…"
        failed || current == null -> "统计失败，点击重试"
        current.entries == 0L -> "暂无可清理缓存"
        else -> "约 ${CacheStorageRules.formatEstimate(current.bytes)}"
    }
    val trailingMaxWidth = (LocalConfiguration.current.screenWidthDp * 0.42f).dp
    Item(
        enabled = !loading && !clearing,
        onClick = {
            if (!loading && !clearing) {
                val latest = stats
                if (failed || latest == null) {
                    loading = true
                    failed = false
                    refresh++
                } else if (latest.entries == 0L) {
                    toast.show("暂无可清理缓存")
                } else {
                    confirm = true
                }
            }
        },
        trailing = {
            Row(
                modifier = Modifier.widthIn(max = trailingMaxWidth),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = status,
                    kind = CouiTextKind.ItemValue,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f, fill = false).padding(start = 8.dp)
                )
                PreferenceArrow()
            }
        }
    ) { Text(text = "清理缓存", kind = CouiTextKind.ItemTitle) }

    if (confirm && !clearing) {
        val latest = stats
        Confirm(
            title = "清理缓存？",
            description = "将清理约 ${CacheStorageRules.formatEstimate(latest?.bytes ?: 0L)} · ${latest?.entries ?: 0L} 条可重建缓存（估算）。" +
                "仅删除邮件排版与附件列表缓存，不会删除邮件正文、草稿及附件、联系人、译文、设置或已保存、导出的文件；下次查看时会重新生成。",
            button = "清理",
            close = { if (!clearing) confirm = false },
            accept = { clearNow() }
        )
    }
}
