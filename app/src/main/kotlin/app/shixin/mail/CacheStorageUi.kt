package app.shixin.mail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
    val summary = when {
        clearing -> "正在清理可重建缓存…"
        loading -> "正在统计可重建缓存…"
        failed || current == null -> "统计失败，点击重试"
        current.entries == 0L -> "暂无可清理缓存"
        else -> "约 ${CacheStorageRules.formatEstimate(current.bytes)} · ${current.entries} 条（估算）\n" +
            "仅清理邮件排版与附件列表缓存，不含邮件、草稿、联系人、译文和设置"
    }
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
        summary = {
            Text(text = summary, kind = CouiTextKind.ItemSummary, color = colors.onSurfaceVariant, maxLines = 3)
        },
        trailing = {
            if (clearing) Text(text = "清理中", kind = CouiTextKind.ItemValue, color = colors.onSurfaceVariant)
            else PreferenceArrow()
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
