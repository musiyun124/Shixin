package app.shixin.mail

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.layout.Scaffold
import com.itos.coui.sheet.BottomSheet
import com.itos.coui.theme.CouiTheme
import com.itos.coui.topappbar.TopAppBar
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val LICENSE_SHEET_MAX_TOTAL_DOCUMENT_BYTES = 8 * 1024 * 1024

private sealed interface LicenseIndexState {
    data object Loading : LicenseIndexState
    data class Ready(val index: ThirdPartyLicenseIndex) : LicenseIndexState
    data class Failed(val message: String) : LicenseIndexState
}

private data class LoadedLicenseDocument(
    val title: String,
    val chunks: List<String>,
)

private sealed interface LicenseDocumentState {
    data object Loading : LicenseDocumentState
    data class Ready(val documents: List<LoadedLicenseDocument>) : LicenseDocumentState
    data class Failed(val message: String) : LicenseDocumentState
}

private sealed interface LicenseSheetRow {
    val key: String

    data class DocumentHeader(
        val documentIndex: Int,
        val documentCount: Int,
        val title: String,
    ) : LicenseSheetRow {
        override val key: String get() = "doc-$documentIndex-title"
    }

    data class Chunk(
        val documentIndex: Int,
        val chunkIndex: Int,
        val text: String,
    ) : LicenseSheetRow {
        override val key: String get() = "doc-$documentIndex-chunk-$chunkIndex"
    }
}

private fun licenseFailureMessage(e: Exception, fallback: String): String =
    (e as? ThirdPartyLicenseException)?.message?.takeIf { it.isNotBlank() } ?: fallback

@Composable
internal fun ThirdPartyLicensesPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<LicenseIndexState>(LicenseIndexState.Loading) }
    val listState = rememberLazyListState()
    var selectedItem by remember { mutableStateOf<ThirdPartyLibraryItem?>(null) }
    val sheetVisible = remember { mutableStateOf(false) }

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

    val openSheet: (ThirdPartyLibraryItem) -> Unit = { item ->
        selectedItem = item
        sheetVisible.value = true
    }
    val closeSheet: () -> Unit = { sheetVisible.value = false }

    val currentSelected = selectedItem

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                title = { T("第三方组件与许可", 17, true) },
                navigationIcon = { RoundBack { onBack() } },
            )
        },
    ) { pad ->
        when (val current = state) {
            LicenseIndexState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    T(
                        s = "正在读取本地第三方组件与许可索引…",
                        n = 14,
                        c = colors.onSurfaceVariant,
                        m = Modifier.fillMaxWidth(),
                        lines = Int.MAX_VALUE,
                    )
                }
            }

            is LicenseIndexState.Failed -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    T("许可索引读取失败", 16, true, m = Modifier.fillMaxWidth(), lines = Int.MAX_VALUE)
                    Spacer(Modifier.height(8.dp))
                    T(
                        s = current.message,
                        n = 14,
                        c = colors.onSurfaceVariant,
                        m = Modifier.fillMaxWidth(),
                        lines = Int.MAX_VALUE,
                    )
                    Spacer(Modifier.height(16.dp))
                    Action(
                        label = "重试",
                        primary = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) { attempt++ }
                }
            }

            is LicenseIndexState.Ready -> {
                val libraries = remember(current.index) {
                    ThirdPartyLicensePresentation.libraries(current.index)
                }
                if (libraries.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        T(
                            s = "没有可显示的第三方组件",
                            n = 14,
                            c = colors.onSurfaceVariant,
                            m = Modifier.fillMaxWidth(),
                            lines = Int.MAX_VALUE,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(pad),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = 16.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(
                            items = libraries,
                            key = { it.id },
                            contentType = { "library" },
                        ) { item ->
                            LicenseLibraryCard(
                                item = item,
                                onClick = { openSheet(item) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (currentSelected != null) {
        ThirdPartyLicenseSheet(
            item = currentSelected,
            visible = sheetVisible,
            onDismiss = closeSheet,
        )
    }
}

@Composable
private fun LicenseLibraryCard(
    item: ThirdPartyLibraryItem,
    onClick: () -> Unit,
) {
    val palette = colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(palette.surface)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            T(
                s = item.name,
                n = 16,
                b = true,
                c = palette.onSurface,
                m = Modifier.fillMaxWidth(),
                lines = Int.MAX_VALUE,
            )
            T(
                s = "${item.version} · ${item.licenseSummary}",
                n = 13,
                c = palette.onSurfaceVariant,
                m = Modifier.fillMaxWidth(),
                lines = Int.MAX_VALUE,
            )
        }
        PreferenceArrow()
    }
}

@Composable
private fun ThirdPartyLicenseSheet(
    item: ThirdPartyLibraryItem,
    visible: MutableState<Boolean>,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val toast = LocalShixinToast.current
    val palette = colors
    val dark = CouiTheme.isDark
    val configuration = LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.coerceAtLeast(1)
    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp
    val heightFraction = if (isLandscape) 0.92f else 0.88f
    val sheetHeight = (screenHeight * heightFraction).coerceAtMost(1200f).dp
    val sheetColors = CouiDialogDefaults.themeColors(dark).let { base ->
        base.copy(surface = palette.surface)
    }
    val openUrl: (String) -> Unit = { url ->
        openExternalUrl(ctx, url) {
            toast.show("无法打开链接，请检查是否已安装浏览器或系统限制")
        }
    }

    // Keep back inside the sheet only while it is actually visible so the exit animation cannot swallow a back press.
    BackHandler(enabled = visible.value) { onDismiss() }

    BottomSheet(
        visible = visible,
        onDismissRequest = onDismiss,
        dismissDescription = "关闭许可详情",
        dark = dark,
        sheetHeight = sheetHeight,
        showDragHandle = false,
        colors = sheetColors,
        backdrop = null,
        material = null,
        nestedScrollEnabled = true,
        scrollableContent = false,
        leadingButton = null,
        trailingButton = null,
        titleContent = null,
    ) {
        val component = item.component
        val unverified = ThirdPartyLicensePolicy.isUnverifiedStatus(component.status)
        val nonOpenSource = ThirdPartyLicensePolicy.isNonOpenSource(component)
        val licenseLinks = ThirdPartyLicensePresentation.licenseLinks(component)
        val bodyListState = remember(item.id) { LazyListState() }
        var documentAttempt by remember(item.id) { mutableIntStateOf(0) }
        var documentState by remember(item.id) {
            mutableStateOf<LicenseDocumentState>(LicenseDocumentState.Loading)
        }

        LaunchedEffect(item.id, visible.value) {
            if (visible.value) {
                bodyListState.scrollToItem(0)
            }
        }

        LaunchedEffect(item.id, documentAttempt) {
            documentState = LicenseDocumentState.Loading
            documentState = try {
                LicenseDocumentState.Ready(
                    loadComponentDocuments(ctx.applicationContext, component.documents)
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LicenseDocumentState.Failed(
                    licenseFailureMessage(e, "无法读取本地许可文档，请重试")
                )
            }
        }

        val currentDocumentState = documentState
        val sheetRows = remember(currentDocumentState) {
            val documents = (currentDocumentState as? LicenseDocumentState.Ready)?.documents
            if (documents == null) emptyList() else buildLicenseSheetRows(documents)
        }

        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText(
                    text = item.name,
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        color = palette.onSurface,
                        fontSize = 18.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    ),
                )
            }

            LazyColumn(
                state = bodyListState,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = true),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 4.dp,
                    bottom = 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "meta", contentType = "meta") {
                    LicenseSheetMetadata(
                        version = item.version,
                        coordinate = item.id,
                        component = component,
                        licenseLinks = licenseLinks,
                        unverified = unverified,
                        nonOpenSource = nonOpenSource,
                        onOpenUrl = openUrl,
                    )
                }
                when (val current = currentDocumentState) {
                    LicenseDocumentState.Loading -> {
                        item(key = "docs-loading", contentType = "status") {
                            Box(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                T(
                                    s = "正在读取本地许可文档…",
                                    n = 14,
                                    c = palette.onSurfaceVariant,
                                    m = Modifier.fillMaxWidth(),
                                    lines = Int.MAX_VALUE,
                                )
                            }
                        }
                    }

                    is LicenseDocumentState.Failed -> {
                        item(key = "docs-failed", contentType = "status") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                T("许可文档读取失败", 15, true, lines = Int.MAX_VALUE)
                                T(
                                    s = current.message,
                                    n = 14,
                                    c = palette.onSurfaceVariant,
                                    m = Modifier.fillMaxWidth(),
                                    lines = Int.MAX_VALUE,
                                )
                                Action(
                                    label = "重试",
                                    primary = true,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { documentAttempt++ }
                            }
                        }
                    }

                    is LicenseDocumentState.Ready -> {
                        items(
                            items = sheetRows,
                            key = { it.key },
                            contentType = { row ->
                                when (row) {
                                    is LicenseSheetRow.DocumentHeader -> "doc-header"
                                    is LicenseSheetRow.Chunk -> "doc-chunk"
                                }
                            },
                        ) { row ->
                            when (row) {
                                is LicenseSheetRow.DocumentHeader -> LicenseDocumentHeader(row)
                                is LicenseSheetRow.Chunk -> LicenseDocumentChunk(row.text)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenseSheetMetadata(
    version: String,
    coordinate: String,
    component: ThirdPartyComponent,
    licenseLinks: List<Pair<String, String>>,
    unverified: Boolean,
    nonOpenSource: Boolean,
    onOpenUrl: (String) -> Unit,
) {
    val palette = colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        T(
            s = version,
            n = 13,
            c = palette.onSurfaceVariant,
            m = Modifier.fillMaxWidth(),
            lines = Int.MAX_VALUE,
        )
        SelectionContainer {
            BasicText(
                text = coordinate,
                modifier = Modifier.fillMaxWidth(),
                style = TextStyle(
                    color = palette.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                ),
            )
        }
        BasicText(
            text = component.projectUrl,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button) { onOpenUrl(component.projectUrl) }
                .padding(vertical = 2.dp),
            style = TextStyle(
                color = palette.accentOnSurface,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
        T(
            s = component.license,
            n = 14,
            c = palette.onSurface,
            m = Modifier.fillMaxWidth(),
            lines = Int.MAX_VALUE,
        )
        licenseLinks.forEach { (label, url) ->
            val showLabel = licenseLinks.size > 1 ||
                canonicalLicenseName(label) != canonicalLicenseName(component.license)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button) { onOpenUrl(url) }
                    .padding(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                if (showLabel) {
                    T(
                        s = label,
                        n = 14,
                        b = true,
                        c = palette.accentOnSurface,
                        m = Modifier.fillMaxWidth(),
                        lines = Int.MAX_VALUE,
                    )
                }
                BasicText(
                    text = url,
                    modifier = Modifier.fillMaxWidth(),
                    style = TextStyle(
                        color = palette.accentOnSurface,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    ),
                )
            }
        }
        if (unverified) {
            val reason = if (component.license.contains("ColorOS")) {
                "内置 ColorOS 系统图像/矢量授权未明，"
            } else {
                "相关资源权利尚未确认，"
            }
            T(
                s = "资源授权待核实：${reason}不能仅凭署名视为合规。",
                n = 13,
                c = palette.accent,
                m = Modifier.fillMaxWidth(),
                lines = Int.MAX_VALUE,
            )
        }
        if (nonOpenSource) {
            T(
                s = "专有组件（非开源），适用其专有许可条款。",
                n = 13,
                c = palette.onSurfaceVariant,
                m = Modifier.fillMaxWidth(),
                lines = Int.MAX_VALUE,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(palette.outlineVariant.copy(alpha = 0.6f))
        )
    }
}

private fun canonicalLicenseName(value: String): String =
    value.lowercase(Locale.ROOT)
        .replace("mozilla public", "mpl")
        .replace("eclipse public", "epl")
        .replace("license", "")
        .replace("licence", "")
        .filter { it.isLetterOrDigit() }

@Composable
private fun LicenseDocumentHeader(row: LicenseSheetRow.DocumentHeader) {
    val palette = colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        T(
            s = "文档 ${row.documentIndex + 1}/${row.documentCount}",
            n = 12,
            c = palette.onSurfaceVariant,
            m = Modifier.fillMaxWidth(),
            lines = 1,
        )
        T(
            s = row.title,
            n = 15,
            b = true,
            c = palette.onSurface,
            m = Modifier.fillMaxWidth(),
            lines = Int.MAX_VALUE,
        )
    }
}

@Composable
private fun LicenseDocumentChunk(text: String) {
    val palette = colors
    SelectionContainer {
        BasicText(
            text = text,
            modifier = Modifier.fillMaxWidth(),
            style = TextStyle(
                color = palette.onSurface,
                fontSize = 14.sp,
                lineHeight = 22.sp,
            ),
        )
    }
}

private fun buildLicenseSheetRows(
    documents: List<LoadedLicenseDocument>,
): List<LicenseSheetRow> {
    val rows = ArrayList<LicenseSheetRow>()
    documents.forEachIndexed { documentIndex, document ->
        rows.add(
            LicenseSheetRow.DocumentHeader(
                documentIndex = documentIndex,
                documentCount = documents.size,
                title = document.title,
            )
        )
        document.chunks.forEachIndexed { chunkIndex, chunk ->
            rows.add(
                LicenseSheetRow.Chunk(
                    documentIndex = documentIndex,
                    chunkIndex = chunkIndex,
                    text = chunk,
                )
            )
        }
    }
    return rows
}

private suspend fun loadComponentDocuments(
    ctx: Context,
    documents: List<ThirdPartyDocument>,
): List<LoadedLicenseDocument> = withContext(Dispatchers.IO) {
    val loaded = ArrayList<LoadedLicenseDocument>(documents.size)
    var totalBytes = 0
    for (document in documents) {
        currentCoroutineContext().ensureActive()
        val assetPath = ThirdPartyLicensePolicy.validateDocumentAssetPath(document.assetPath)
        val bytes = readLicenseDocumentBytes(ctx, assetPath)
        totalBytes += bytes.size
        if (totalBytes > LICENSE_SHEET_MAX_TOTAL_DOCUMENT_BYTES) {
            throw ThirdPartyLicenseException("该组件的许可文档总大小超过 8 MiB 上限")
        }
        val text = ThirdPartyLicensePolicy.validateDocumentBytes(bytes)
        val chunks = ThirdPartyLicensePolicy.splitDocumentChunks(
            text,
            ThirdPartyLicensePolicy.DEFAULT_CHUNK_CHARS,
        )
        currentCoroutineContext().ensureActive()
        loaded.add(LoadedLicenseDocument(document.title, chunks))
    }
    loaded
}

private suspend fun readLicenseDocumentBytes(ctx: Context, assetPath: String): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    ctx.applicationContext.assets.open(assetPath).use { input ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            currentCoroutineContext().ensureActive()
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > ThirdPartyLicensePolicy.MAX_DOCUMENT_BYTES) {
                throw ThirdPartyLicenseException("许可文档超过 1 MiB 上限")
            }
            output.write(buffer, 0, read)
        }
    }
    return output.toByteArray()
}
