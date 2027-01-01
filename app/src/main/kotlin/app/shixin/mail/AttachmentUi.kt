package app.shixin.mail

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

internal fun byteLabel(bytes: Long): String = when {
    bytes < 0 -> "大小未知"
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> String.format(Locale.ROOT,"%.1f KiB",bytes / 1024.0)
    else -> String.format(Locale.ROOT,"%.2f MiB",bytes / 1048576.0)
}

@Composable private fun FileRow(name:String, info:String, action: @Composable () -> Unit) {
    Item(contentPadding = PaddingValues(horizontal = 2.dp, vertical = 6.dp),
        summary = { Text(text=info, kind=CouiTextKind.ItemSummary, color=colors.onSurfaceVariant) },
        trailing = action) {
        Text(text=name, kind=CouiTextKind.ItemTitle, maxLines=3, overflow=TextOverflow.Ellipsis,
            modifier=Modifier.padding(end=6.dp))
    }
}

@Composable internal fun DraftFileRows(files:List<FileSpec>, enabled:Boolean, add:()->Unit, remove:(FileSpec)->Unit) {
    val total=files.sumOf { it.size.toLong() }
    FileRow("附件 · ${files.size}/10", "${byteLabel(total)} / 8 MiB") {
        Action("添加附件", enabled && files.size < 10 && total < 8L * 1024 * 1024, click=add)
    }
    files.forEachIndexed { i,f ->
        key(f.id) {
            FileRow("${i+1}. ${f.name}",byteLabel(f.size.toLong())) {
                Action("移除",enabled) { remove(f) }
            }
        }
    }
    Text(text="仅发送这里列出的文件。回复或转发时，原件不会自动附上。",kind=CouiTextKind.ItemSummary,
        color=colors.onSurfaceVariant)
}

private val images = setOf("image/jpeg","image/png","image/gif","image/webp")
private val texts = setOf("text/plain","text/csv","text/markdown","application/json")
private fun RemoteFile.previewType(): String? {
    if (mime in images || mime in texts) return mime
    if (mime != "application/octet-stream") return null
    return when(name.substringAfterLast('.',"").lowercase()) {
        "jpg","jpeg" -> "image/jpeg"; "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"
        "txt","csv","md","json" -> "text/plain"
        else -> null
    }
}
private sealed interface Preview {
    class Picture(val image:Bitmap):Preview
    class Plain(val content:String):Preview
}
private class PreviewOwner(val lease:AttachmentLease<Preview>):RememberObserver {
    // Acquire during composition, not a later effect. RememberObserver also releases an
    // abandoned composition, so a cancelled producer cannot recycle a soon-to-draw image.
    val retained=lease.tryRetain()
    override fun onRemembered() = Unit
    override fun onForgotten() { retained?.close() }
    override fun onAbandoned() { retained?.close() }
}
private enum class DialogChoice { CLOSE, SAVE }
private class SavePick(val uri:Uri?, val cancelled:Boolean=false, val launchFailed:Boolean=false)
private class ActiveJob { var job:Job?=null; var token=0L }
private class SaveProgress {
    @Volatile var targetSelected=false
    @Volatile var targetAttempted=false
    val mayHavePartial get() = targetSelected || targetAttempted
}
private class PickerRequest(val waiter:CompletableDeferred<SavePick>, val progress:SaveProgress) {
    var abandoned=false
    var launched=false
}
private class RunOutcome(val error:String="", val notice:String="")

// No file:// URLs, HTML, scripts, external viewers or unbounded image decoding.
private fun makePreview(file:RemoteFile, checkActive:()->Unit, open:()->InputStream):Preview {
    checkActive()
    val kind=file.previewType() ?: throw FileUnavailable()
    if (kind in texts) {
        val limit=64*1024
        val raw=open().use { input ->
            val buffer=ByteArray(limit+1)
            var n=0
            while (n < buffer.size) {
                checkActive()
                val read=input.read(buffer,n,buffer.size-n)
                if (read < 0) break
                if (read == 0) throw FileUnavailable()
                n += read
            }
            buffer.copyOf(n)
        }
        val truncated=raw.size > limit
        val sample=String(raw.copyOf(minOf(raw.size,limit)),Charsets.UTF_8).removePrefix("\uFEFF")
        if ('\u0000' in sample) error("Not plain text")
        return Preview.Plain(sample.ifEmpty { "（空文件）" } + if(truncated) "\n\n仅预览前 64 KiB" else "")
    }
    val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    open().use { BitmapFactory.decodeStream(it,null,opts) }
    require(opts.outMimeType in images)
    opts.inSampleSize=attachmentImageSample(opts.outWidth, opts.outHeight)
    opts.inJustDecodeBounds=false
    opts.inScaled=false
    opts.inPreferredConfig=Bitmap.Config.ARGB_8888
    checkActive()
    var decoded:Bitmap?=null
    try {
        open().use { decoded=BitmapFactory.decodeStream(it,null,opts) }
        val bitmap=checkNotNull(decoded)
        checkActive()
        require(bitmap.width <= 1600 && bitmap.height <= 1600 && bitmap.allocationByteCount <= 16 * 1024 * 1024)
        return Preview.Picture(bitmap)
    } catch (t:Throwable) { decoded?.recycle(); throw t }
}

// Serialize only the blocking cache operations: a cancelled write may still be in SQLite
// when the next effect starts. Network calls never occupy this dispatcher.
@OptIn(ExperimentalCoroutinesApi::class)
private val fileCacheIO = Dispatchers.IO.limitedParallelism(1)
private suspend fun <T> fileCache(block: CoroutineScope.() -> T): T? = withContext(fileCacheIO) {
    try { block() }
    catch (e: CancellationException) { throw e }
    catch (_: Exception) { null } // Metadata cache failures must not prevent listing attachments.
}

private fun sourceAccountValid(stores:Accounts, account:Account):Boolean {
    val cache=stores.db(account.slot)
    return cache.withLock {
        val info=cache.info()
        isPublishedAccount(info) && accountIdentity(info)==AccountIdentity(account.address,account.oauth,account.generation)
    }
}

@Composable internal fun IncomingFiles(account:Account, mail:Letter, stores:Accounts, enabled:Boolean, active:Boolean) {
    if (!active) return
    val context = LocalContext.current.applicationContext
    val owner = remember(account.slot, account.address) { account.owner }
    val fileRef = remember(owner, account.address, account.oauth, account.slot, account.generation,
        mail.identity, mail.from, mail.title, mail.messageId, mail.time) {
        fingerprint("sx-files-v3", owner, account.address, account.oauth.toString(), account.slot.toString(), account.generation,
            mail.uid.toString(), mail.messageId, mail.time.toString(), mail.from, mail.title)
    }
    key(fileRef) {
        IncomingFilesActive(account, mail, stores, enabled, context, owner, fileRef)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable private fun IncomingFilesActive(
    account:Account, mail:Letter, stores:Accounts, enabled:Boolean,
    context:Context, owner:String, fileRef:String
) {
    val scope = rememberCoroutineScope()
    val vault = remember { LocalVault.get(context) }
    var files by remember { mutableStateOf<List<RemoteFile>?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var shown by remember { mutableIntStateOf(10) }
    var progress by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<AttachmentLease<Preview>?>(null) }
    var previewFile by remember { mutableStateOf<RemoteFile?>(null) }
    var notice by remember { mutableStateOf("") }
    var cancelling by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var dialogWaiter by remember { mutableStateOf<CompletableDeferred<DialogChoice>?>(null) }
    var picker by remember { mutableStateOf<PickerRequest?>(null) }
    val activeJob = remember { ActiveJob() }
    var accountValid by remember { mutableStateOf(true) }
    val usable = remember { java.util.concurrent.atomic.AtomicBoolean(enabled) }
    SideEffect { usable.set(enabled && accountValid) }
    LaunchedEffect(Unit) {
        MailDataBus.version.collect {
            val valid=try {
                withContext(Dispatchers.IO) { sourceAccountValid(stores,account) }
            } catch (e:CancellationException) { throw e }
            catch (_:Exception) { false } // Fail closed; storage failures must not crash the reader.
            if (!valid) {
                accountValid=false
                usable.set(false)
                activeJob.job?.cancel()
                dialogWaiter?.let { if (!it.isCompleted) it.complete(DialogChoice.CLOSE) }
                picker?.let { it.abandoned=true; if (!it.waiter.isCompleted) it.waiter.complete(SavePick(null,cancelled=true)) }
                error="无法确认账户状态，请返回邮箱后重试。"
            }
        }
    }
    fun setProgress(text:String, token:Long) {
        scope.launch(Dispatchers.Main.immediate) {
            if (running && activeJob.token==token && activeJob.job?.isCancelled != true) progress=text
        }
    }
    // An abandoned SAF result must be consumed before a new request can be launched.
    val ready=enabled && accountValid && !running && picker == null
    DisposableEffect(Unit) {
        onDispose {
            usable.set(false)
            activeJob.job?.cancel()
            dialogWaiter?.let { if (!it.isCompleted) it.complete(DialogChoice.CLOSE) }
            picker?.let { it.abandoned=true; if (!it.waiter.isCompleted) it.waiter.complete(SavePick(null,cancelled=true)) }
        }
    }
    LaunchedEffect(enabled) {
        if (!enabled) {
            // Busy is reversible, not an account-removal marker. Cancel only the current
            // transfer, keep valid listing state, and let its finally restore the controls.
            if (activeJob.job?.isActive == true) cancelling=true
            activeJob.job?.cancel()
            dialogWaiter?.let { if (!it.isCompleted) it.complete(DialogChoice.CLOSE) }
            picker?.let { it.abandoned=true; if (!it.waiter.isCompleted) it.waiter.complete(SavePick(null,cancelled=true)) }
        }
    }
    fun source()=FileSource(context,stores.db(account.slot),account,mail)
    fun trouble(e:Exception):String = when (e) {
        is FileLimit -> "附件超过 12 MiB，或邮件结构、响应过大。"
        is FileUnavailable -> "邮件或附件信息已变更，请重新查看附件。"
        is NeedsConsent -> "请到「账户」重新授权 Gmail。"
        is javax.mail.AuthenticationFailedException -> "请到「账户」检查邮箱授权码。"
        else -> "无法获取附件，请检查网络及邮箱状态。"
    }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val request=picker
        if (request!=null) {
            picker=null
            pickerOpen=false
            val ok=result.resultCode==Activity.RESULT_OK
            val uri=result.data?.data
            request.progress.targetSelected=ok && uri!=null
            if (request.abandoned) {
                if (ok && uri!=null) error="保存已取消；系统可能已创建空文件，请在所选位置检查。"
            } else if (!request.waiter.isCompleted) {
                request.waiter.complete(SavePick(if (ok) uri else null, cancelled=!ok))
            }
        }
    }
    LaunchedEffect(enabled, attempt) {
        if (!enabled || files != null) return@LaunchedEffect
        if (!accountValid) return@LaunchedEffect
        if (attempt == 0) {
            val cached = fileCache {
                val currentSource=source().currentSource()
                vault.read(owner, LocalVault.FILES, fileRef)?.let { decodeRemoteFileCache(it,currentSource) }?.also {
                    if (source().currentSource()!=currentSource) throw FileUnavailable()
                }
            }
            if (cached != null) {
                val stillValid=fileCache { sourceAccountValid(stores,account) } == true
                ensureActive()
                if (!accountValid || !stillValid) return@LaunchedEffect
                files = cached
                return@LaunchedEffect
            }
        } else {
            // Await invalidation before fetching; never reuse stale metadata if deletion fails.
            fileCache { vault.delete(owner, LocalVault.FILES, fileRef) }
        }
        error=""
        notice=""
        try {
            val listingSource=withContext(Dispatchers.IO) { source().currentSource() }
            val listed = withContext(Dispatchers.IO) { source().list() }
            fileCache {
                val encoded = encodeRemoteFileCache(listingSource,listed)
                ensureActive()
                val cache=stores.db(account.slot)
                cache.withLock {
                    val info=cache.info()
                    if (!isPublishedAccount(info) || accountIdentity(info)!=AccountIdentity(account.address,account.oauth,account.generation)) throw FileUnavailable()
                    if (source().currentSource()!=listingSource) throw FileUnavailable()
                    ensureActive()
                    vault.write(owner, LocalVault.FILES, fileRef, encoded)
                }
            }
            val stillValid=withContext(Dispatchers.IO) {
                sourceAccountValid(stores,account) && source().currentSource()==listingSource && listed.all { it.source==listingSource }
            }
            ensureActive()
            if (!accountValid || !stillValid) throw FileUnavailable()
            files = listed
        }
        catch (e:CancellationException) { throw e }
        catch (e:Exception) { ensureActive(); error=trouble(e) }
    }
    fun begin(file:RemoteFile, view:Boolean) {
        if (!enabled || !accountValid || running || picker != null || activeJob.job?.isActive == true) return
        error=""
        notice=""
        cancelling=false
        running=true
        progress="正在读取附件…"
        val token=++activeJob.token
        activeJob.job=scope.launch(start=CoroutineStart.UNDISPATCHED) {
            val saveProgress=SaveProgress()
            val handles=AttachmentHandles()
            val closer=launch(start=CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() }
                finally { withContext(Dispatchers.IO + NonCancellable) { handles.cancel() } }
            }
            try {
                val outcome=withContext(Dispatchers.IO) {
                    val coroutine=coroutineContext
                    val checkActive={
                        coroutine.ensureActive()
                        handles.checkActive()
                        if (!usable.get()) throw CancellationException("Attachment UI unavailable")
                    }
                    var label="正在读取附件"
                    var lastTime=0L
                    var lastShown=0L
                    val report:(Long,Boolean)->Unit = { written, force ->
                        val now=System.nanoTime()
                        if (force || (written!=lastShown && (lastTime==0L || now-lastTime >= 150_000_000L))) {
                            lastTime=now
                            lastShown=written
                            setProgress("$label… ${byteLabel(written)}", token)
                        }
                    }
                    val src=source()
                    handles.useSuspending(AttachmentStage(context.cacheDir)) stageUse@ { stage ->
                        val total=runInterruptible { src.fetch(file, stage.output, checkActive) { report(it,false) } }
                        coroutine.ensureActive()
                        report(total,true)
                        if (stage.size != total) throw FileUnavailable()
                        if (view) {
                            setProgress("正在生成预览…", token)
                            val shownPreview=try { makePreview(file,checkActive) { stage.rewind() } }
                                catch (e:CancellationException) { throw e }
                                catch (_:OutOfMemoryError) { checkActive(); null }
                                catch (_:Exception) { checkActive(); null }
                            if (shownPreview == null) return@stageUse RunOutcome(error="这个文件无法预览，仍可另存。")
                            val lease=AttachmentLease(shownPreview) { value ->
                                if (value is Preview.Picture) value.image.recycle()
                            }
                            val choice=try {
                                withContext(Dispatchers.Main) {
                                    checkActive()
                                    val waiter=CompletableDeferred<DialogChoice>()
                                    progress=""
                                    preview=lease
                                    previewFile=file
                                    dialogWaiter=waiter
                                    try { waiter.await() }
                                    finally { dialogWaiter=null; preview=null; previewFile=null }
                                }
                            } finally { lease.close() }
                            if (choice != DialogChoice.SAVE) return@stageUse RunOutcome()
                        }
                        coroutine.ensureActive()
                        label="正在选择保存位置"
                        setProgress("正在选择保存位置…", token)
                        val pick=withContext(Dispatchers.Main) {
                            checkActive()
                            val waiter=CompletableDeferred<SavePick>()
                            val request=PickerRequest(waiter,saveProgress)
                            picker=request
                            pickerOpen=true
                            try {
                                val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type=file.mime
                                    putExtra(Intent.EXTRA_TITLE,file.name)
                                }
                                try { save.launch(intent); request.launched=true }
                                catch (_:Exception) { if (!waiter.isCompleted) waiter.complete(SavePick(null,launchFailed=true)) }
                                waiter.await()
                            } finally {
                                if (picker===request) {
                                    if (request.launched) request.abandoned=true else picker=null
                                }
                                pickerOpen=picker!=null
                            }
                        }
                        coroutine.ensureActive()
                        val target=pick.uri
                        when {
                            pick.launchFailed -> return@stageUse RunOutcome(error="未能打开系统保存窗口。")
                            pick.cancelled -> return@stageUse RunOutcome(notice="已取消保存。")
                            target==null || target.scheme!=ContentResolver.SCHEME_CONTENT ->
                                return@stageUse RunOutcome(error="未获得可写入的保存位置；若系统已创建文件，请在所选位置检查空文件。")
                            else -> {
                                // Local-only revalidation right before writing the user-visible copy.
                                runInterruptible { src.validate(file) }
                                coroutine.ensureActive()
                                if (total < 0L || total > Int.MAX_VALUE.toLong()) throw FileLimit()
                                val cap=total.toInt()
                                label="正在保存"
                                setProgress("正在保存…", token)
                                val result=try {
                                    val saved=runInterruptible {
                                        checkActive()
                                        saveProgress.targetAttempted=true
                                        val out=context.contentResolver.openOutputStream(target,"wt")
                                            ?: throw IOException("output unavailable")
                                        handles.use(out) { stream ->
                                            stage.rewind().use { input ->
                                                val written=streamAttachment(input, cap, stream, checkActive) { report(it,false) }
                                                checkActive()
                                                stream.flush()
                                                written
                                            }
                                        }
                                    }
                                    checkActive()
                                    runInterruptible { src.validate(file) }
                                    checkActive()
                                    if (stage.size != total || saved != total) throw IOException("saved length mismatch")
                                    RunOutcome(notice="已保存：${byteLabel(saved)}")
                                } catch (e:CancellationException) {
                                    throw e
                                } catch (_:Exception) {
                                    coroutine.ensureActive()
                                    RunOutcome(error=if (saveProgress.mayHavePartial)
                                        "文件可能未能完整保存，请检查存储空间或改选其他位置。"
                                    else "未能打开保存位置，请改选其他位置。")
                                }
                                return@stageUse result
                            }
                        }
                    }
                }
                error=outcome.error
                notice=outcome.notice
            } catch (e:CancellationException) {
                error=if (saveProgress.mayHavePartial) "保存已取消，目标位置的文件可能不完整。" else
                    if (!accountValid) "无法确认账户状态，请返回邮箱后重试。" else ""
                throw e
            } catch (e:Exception) {
                error=if (saveProgress.mayHavePartial) "文件可能为空或未完整保存，请在所选位置检查。" else trouble(e)
            }
            finally {
                withContext(NonCancellable) { closer.cancelAndJoin() }
                activeJob.job=null
                running=false
                cancelling=false
                progress=""
                pickerOpen=picker!=null
                preview=null
                previewFile=null
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        val list=files
        val status = when {
            cancelling -> "正在取消，请稍候…"
            else -> progress
        }
        if(status.isNotEmpty()) Text(text=status,kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)
        if(running) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
            Action(if(cancelling) "正在取消…" else "取消", enabled = !cancelling && !pickerOpen,
                click = {
                    if (!cancelling && !pickerOpen && activeJob.job?.isActive == true) {
                        cancelling=true
                        error=""
                        activeJob.job?.cancel()
                    }
                })
        }
        if(error.isNotEmpty()) {
            Text(text=error,kind=CouiTextKind.ItemSummary)
            Action("重试",ready){
                error=""; notice=""; files=null
                attempt++
            }
        }
        if(notice.isNotEmpty()) Text(text=notice,kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)
        if(list!=null && list.isNotEmpty()) {
            Text(text="附件 ${list.size} 个 · 单个文件最多 12 MiB。另存的副本由所选位置管理。取消、离开页面或保存失败可能留下空文件或不完整副本，请在所选位置检查；应用不会自动删除目标文件。",
                kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)
            list.take(shown).forEachIndexed { index,file ->
                Divider()
                val info=when {
                    file.size<0 -> "大小未知"
                    account.oauth -> byteLabel(file.size)
                    else -> "传输大小约 ${byteLabel(file.size)}"
                }
                FileRow("${index+1}. ${file.name}",info) { }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                    if (file.previewType()!=null) Action("预览",ready) { begin(file,true) }
                    Action("另存为",ready,primary=true) { begin(file,false) }
                }
            }
            if (list.size>shown) Action("显示更多附件",ready){ shown+=10 }
        }
    }
    val lease=preview
    val shownFile=previewFile
    val previewOwner=lease?.let { remember(it) { PreviewOwner(it) } }
    if (lease!=null && shownFile!=null && previewOwner?.retained!=null) {
        val current=lease.value
        val choose:(DialogChoice)->Unit = { choice ->
            dialogWaiter?.let { if (!it.isCompleted) it.complete(choice) }
        }
        Dialog(title=shownFile.name, onDismissRequest={ choose(DialogChoice.CLOSE) },
            confirmAction=CouiDialogAction("另存为",{ choose(DialogChoice.SAVE) },enabled=enabled),
            dismissAction=CouiDialogAction("关闭",{ choose(DialogChoice.CLOSE) })) {
            when (current) {
                is Preview.Picture -> Image(bitmap=current.image.asImageBitmap(),contentDescription=shownFile.name,
                    modifier=Modifier.fillMaxWidth().heightIn(max=440.dp),contentScale=ContentScale.Fit)
                is Preview.Plain -> SelectionContainer {
                    Text(text=current.content,kind=CouiTextKind.ItemSummary,modifier=Modifier.padding(horizontal=18.dp))
                }
            }
        }
    }
}
