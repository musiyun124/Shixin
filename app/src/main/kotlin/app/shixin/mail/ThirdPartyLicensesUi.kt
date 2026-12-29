package app.shixin.mail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val LICENSE_PAGE_CHUNKS = 6

private sealed interface LicenseIndexState {
    data object Loading : LicenseIndexState
    data class Ready(val index: ThirdPartyLicenseIndex) : LicenseIndexState
    data class Failed(val message: String) : LicenseIndexState
}

private sealed interface LicenseDocumentState {
    data object Loading : LicenseDocumentState
    data class Ready(val text: String) : LicenseDocumentState
    data class Failed(val message: String) : LicenseDocumentState
}

private fun licenseFailureMessage(e: Exception, fallback: String): String =
    (e as? ThirdPartyLicenseException)?.message?.takeIf { it.isNotBlank() } ?: fallback

@Composable
internal fun ThirdPartyLicensesPage(onOpenDocument: (String, String) -> Unit) {
    val ctx = LocalContext.current
    val toast = LocalShixinToast.current
    var attempt by remember { mutableIntStateOf(0) }
    var state by remember {
        mutableStateOf<LicenseIndexState>(LicenseIndexState.Loading)
    }

    LaunchedEffect(attempt) {
        state = LicenseIndexState.Loading
        state = try {
            val index = withContext(Dispatchers.IO) {
                ctx.applicationContext.assets
                    .open(ThirdPartyLicensePolicy.INDEX_ASSET_PATH)
                    .use { input -> ThirdPartyLicensePolicy.loadIndex(input) }
            }
            LicenseIndexState.Ready(index)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LicenseIndexState.Failed(
                licenseFailureMessage(e, "无法读取本地许可索引，请重试")
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when (val current = state) {
            LicenseIndexState.Loading -> {
                LicenseMessageGroup(
                    title = "第三方组件与许可",
                    message = "正在读取本地第三方组件与许可索引…",
                )
            }
            is LicenseIndexState.Failed -> {
                LicenseMessageGroup(
                    title = "许可索引读取失败",
                    message = current.message,
                    onRetry = { attempt++ },
                )
            }
            is LicenseIndexState.Ready -> {
                val index = current.index
                LicenseOverviewGroup(index)
                index.components.forEach { component ->
                    key(component.name, component.version) {
                        LicenseComponentGroup(
                            component = component,
                            ctx = ctx,
                            toast = toast,
                            onOpenDocument = onOpenDocument,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenseOverviewGroup(index: ThirdPartyLicenseIndex) {
    val summary = ThirdPartyLicensePolicy.statusCounts(index.components)
        .joinToString(" · ") { (status, count) -> "$status $count" }
    val artifactCount = index.components.sumOf { it.artifacts.size }
    val documentCount = index.components.sumOf { it.documents.size }
    Group(title = "说明") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            T(
                "共 ${index.components.size} 个组件、$artifactCount 个依赖坐标、$documentCount 份文档引用。内容为随包离线资料整理，不构成法律意见，也不表示已完全合规；请留意「待核实」「非开源」标记。",
                14,
                c = colors.onSurface,
                m = Modifier.fillMaxWidth(),
                lines = Int.MAX_VALUE,
            )
            T(
                "状态统计：$summary",
                13,
                c = colors.onSurfaceVariant,
                m = Modifier.fillMaxWidth(),
                lines = Int.MAX_VALUE,
            )
        }
    }
}

@Composable
private fun LicenseComponentGroup(
    component: ThirdPartyComponent,
    ctx: Context,
    toast: ShixinToastState,
    onOpenDocument: (String, String) -> Unit,
) {
    val unverified = ThirdPartyLicensePolicy.isUnverifiedStatus(component.status)
    val nonOpenSource = ThirdPartyLicensePolicy.isNonOpenSource(component)
    val statusSummary = licenseStatusSummary(component)
    var expanded by remember(component.name, component.version) { mutableStateOf(false) }
    var coordinatesExpanded by remember(component.name, component.version) {
        mutableStateOf(false)
    }
    Group {
        Item(
            onClick = { expanded = !expanded },
            summary = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "${component.version} · ${component.license}",
                        kind = CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant,
                        maxLines = Int.MAX_VALUE,
                    )
                    Text(
                        text = statusSummary,
                        kind = CouiTextKind.ItemSummary,
                        color = if (unverified) colors.accent else colors.onSurfaceVariant,
                        maxLines = Int.MAX_VALUE,
                    )
                }
            },
            trailing = {
                Text(
                    text = if (expanded) "收起" else "展开",
                    kind = CouiTextKind.ItemValue,
                    color = colors.accentOnSurface,
                    maxLines = 1,
                )
            },
        ) {
            Text(
                text = component.name,
                kind = CouiTextKind.ItemTitle,
                maxLines = Int.MAX_VALUE,
            )
        }
        if (expanded) {
            Divider()
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LicenseInfoLine("版本", component.version)
                LicenseInfoLine("许可证", component.license)
                LicenseInfoLine(
                    label = "状态",
                    value = statusSummary,
                    valueColor = if (unverified) colors.accent else colors.onSurface,
                )
                if (unverified) {
                    T(
                        "授权状态待核实：相关资源权利尚未确认，不应视为已确认合规。",
                        13,
                        c = colors.accent,
                        m = Modifier.fillMaxWidth(),
                        lines = Int.MAX_VALUE,
                    )
                }
                if (nonOpenSource) {
                    T(
                        "专有组件（非开源），适用其专有许可条款。",
                        13,
                        c = colors.onSurfaceVariant,
                        m = Modifier.fillMaxWidth(),
                        lines = Int.MAX_VALUE,
                    )
                }
            }
            Divider()
            Item(
                onClick = { coordinatesExpanded = !coordinatesExpanded },
                trailing = {
                    Text(
                        text = if (coordinatesExpanded) "收起" else "展开",
                        kind = CouiTextKind.ItemValue,
                        color = colors.accentOnSurface,
                        maxLines = 1,
                    )
                },
            ) {
                Text(
                    text = "依赖坐标（${component.artifacts.size}）",
                    kind = CouiTextKind.ItemTitle,
                    maxLines = Int.MAX_VALUE,
                )
            }
            if (coordinatesExpanded) {
                Divider()
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (coordinate in component.artifacts) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            SelectionContainer(Modifier.weight(1f)) {
                                BasicText(
                                    text = coordinate,
                                    modifier = Modifier.fillMaxWidth(),
                                    style = TextStyle(
                                        color = colors.onSurface,
                                        fontSize = 15.sp,
                                        lineHeight = 22.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .clickable(role = Role.Button) {
                                        val ok = copyLicenseCoordinate(ctx, coordinate)
                                        toast.show(
                                            if (ok) "已复制依赖坐标" else "复制失败，请长按坐标手动复制"
                                        )
                                    }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                BasicText(
                                    text = "复制",
                                    style = TextStyle(
                                        color = colors.accentOnSurface,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            Divider()
            component.documents.forEachIndexed { index, document ->
                Item(
                    onClick = { onOpenDocument(document.title, document.assetPath) },
                    trailing = { PreferenceArrow() },
                ) {
                    Text(
                        text = document.title,
                        kind = CouiTextKind.ItemTitle,
                        maxLines = Int.MAX_VALUE,
                    )
                }
                if (index != component.documents.lastIndex) Divider()
            }
            Divider()
            Item(
                onClick = {
                    openExternalUrl(ctx, component.projectUrl) {
                        toast.show("无法打开链接，请检查是否已安装浏览器或系统限制")
                    }
                },
                summary = {
                    Text(
                        text = component.projectUrl,
                        kind = CouiTextKind.ItemSummary,
                        color = colors.onSurfaceVariant,
                        maxLines = Int.MAX_VALUE,
                    )
                },
                trailing = { PreferenceArrow() },
            ) {
                Text(text = "项目地址", kind = CouiTextKind.ItemTitle)
            }
        }
    }
}

private fun licenseStatusSummary(component: ThirdPartyComponent): String {
    val nonOpenSource = ThirdPartyLicensePolicy.isNonOpenSource(component)
    return buildString {
        append(component.status)
        if (nonOpenSource && !component.status.contains("非开源")) {
            append(" · 非开源")
        }
    }
}

private fun copyLicenseCoordinate(ctx: Context, coordinate: String): Boolean = runCatching {
    val clip = requireNotNull(ctx.getSystemService(ClipboardManager::class.java))
    clip.setPrimaryClip(ClipData.newPlainText("依赖坐标", coordinate))
    true
}.getOrDefault(false)

@Composable
private fun LicenseInfoLine(label: String, value: String, valueColor: Color = colors.onSurface) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        BasicText(
            text = label,
            style = TextStyle(
                color = colors.onSurfaceVariant,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            ),
        )
        BasicText(
            text = value,
            style = TextStyle(
                color = valueColor,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LicenseMessageGroup(
    title: String,
    message: String,
    onRetry: (() -> Unit)? = null,
) {
    Group(title = title) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(
                text = message,
                style = TextStyle(
                    color = colors.onSurface,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            if (onRetry != null) {
                val retry = onRetry
                Action(
                    label = "重试",
                    primary = true,
                    modifier = Modifier.fillMaxWidth(),
                ) { retry() }
            }
        }
    }
}

@Composable
internal fun ThirdPartyLicenseDocumentPage(assetPath: String) {
    val ctx = LocalContext.current
    var attempt by remember(assetPath) { mutableIntStateOf(0) }
    var state by remember(assetPath) {
        mutableStateOf<LicenseDocumentState>(LicenseDocumentState.Loading)
    }

    LaunchedEffect(assetPath, attempt) {
        state = LicenseDocumentState.Loading
        state = try {
            val text = withContext(Dispatchers.IO) {
                ThirdPartyLicensePolicy.validateDocumentAssetPath(assetPath)
                ctx.applicationContext.assets.open(assetPath).use { input ->
                    ThirdPartyLicensePolicy.loadDocument(input, assetPath)
                }
            }
            LicenseDocumentState.Ready(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LicenseDocumentState.Failed(
                licenseFailureMessage(e, "无法读取本地许可文档，请重试")
            )
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when (val current = state) {
            LicenseDocumentState.Loading -> {
                LicenseMessageGroup(
                    title = "许可文档",
                    message = "正在读取本地离线文档…",
                )
            }
            is LicenseDocumentState.Failed -> {
                LicenseMessageGroup(
                    title = "许可文档读取失败",
                    message = current.message,
                    onRetry = { attempt++ },
                )
            }
            is LicenseDocumentState.Ready -> {
                LicenseDocumentContent(current.text)
            }
        }
    }
}

@Composable
private fun LicenseDocumentContent(text: String) {
    val chunks = remember(text) {
        ThirdPartyLicensePolicy.splitDocumentChunks(
            text,
            ThirdPartyLicensePolicy.DEFAULT_CHUNK_CHARS,
        )
    }
    val pageCount = remember(chunks) {
        maxOf(1, (chunks.size + LICENSE_PAGE_CHUNKS - 1) / LICENSE_PAGE_CHUNKS)
    }
    var page by remember(text) { mutableIntStateOf(0) }
    val currentPage = page.coerceIn(0, pageCount - 1)
    val startChunk = currentPage * LICENSE_PAGE_CHUNKS
    val endChunk = minOf(chunks.size, startChunk + LICENSE_PAGE_CHUNKS)
    val requester = remember { BringIntoViewRequester() }
    var hasPaged by remember(text) { mutableStateOf(false) }

    LaunchedEffect(text, currentPage) {
        if (!hasPaged) {
            hasPaged = true
            return@LaunchedEffect
        }
        withFrameNanos { }
        try {
            requester.bringIntoView()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The document can leave composition while scrolling.
        }
    }

    Group(title = "本地离线文档") {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .bringIntoViewRequester(requester),
            ) {
                LicensePageControls(
                    page = currentPage,
                    pageCount = pageCount,
                    onPrevious = { page = (currentPage - 1).coerceAtLeast(0) },
                    onNext = { page = (currentPage + 1).coerceAtMost(pageCount - 1) },
                )
            }
            SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    if (startChunk >= endChunk) {
                        BasicText(
                            text = "（文档为空）",
                            modifier = Modifier.fillMaxWidth(),
                            style = TextStyle(
                                color = colors.onSurfaceVariant,
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                            ),
                        )
                    } else {
                        for (index in startChunk until endChunk) {
                            BasicText(
                                text = chunks[index],
                                modifier = Modifier.fillMaxWidth(),
                                style = TextStyle(
                                    color = colors.onSurface,
                                    fontSize = 14.sp,
                                    lineHeight = 22.sp,
                                ),
                            )
                        }
                    }
                }
            }
            LicensePageControls(
                page = currentPage,
                pageCount = pageCount,
                onPrevious = { page = (currentPage - 1).coerceAtLeast(0) },
                onNext = { page = (currentPage + 1).coerceAtMost(pageCount - 1) },
            )
        }
    }
}

@Composable
private fun LicensePageControls(
    page: Int,
    pageCount: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        T(
            "第${page + 1}/${pageCount}页",
            13,
            c = colors.onSurfaceVariant,
            m = Modifier.fillMaxWidth(),
            lines = 1,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Action(
                label = "上一页",
                enabled = page > 0,
                primary = false,
                modifier = Modifier.weight(1f),
            ) { onPrevious() }
            Action(
                label = "下一页",
                enabled = page < pageCount - 1,
                primary = false,
                modifier = Modifier.weight(1f),
            ) { onNext() }
        }
    }
}
