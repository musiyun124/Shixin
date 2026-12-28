package app.shixin.mail

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import java.util.Locale
import kotlinx.coroutines.*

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
private class Download(val file:RemoteFile, val bytes:ByteArray)
private sealed interface Preview {
    class Picture(val image:Bitmap):Preview
    class Plain(val content:String):Preview
}

// No file:// URLs, HTML, scripts, external viewers or unbounded image decoding.
private fun makePreview(data:Download):Preview {
    val bytes=data.bytes
    val kind=data.file.previewType() ?: throw FileUnavailable()
    if (kind in texts) {
        val n=minOf(bytes.size,64*1024)
        val sample=String(bytes,0,n,Charsets.UTF_8).removePrefix("\uFEFF")
        if ('\u0000' in sample) error("Not plain text")
        return Preview.Plain(sample.ifEmpty { "（空文件）" } + if(bytes.size>n) "\n\n仅预览前 64 KiB" else "")
    }
    val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
    require(opts.outMimeType in images && opts.outWidth in 1..32768 && opts.outHeight in 1..32768)
    require(opts.outHeight.toLong()*opts.outWidth <= 80_000_000L)
    opts.inJustDecodeBounds=false
    opts.inSampleSize=1
    while (maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize>1600) opts.inSampleSize *= 2
    return Preview.Picture(checkNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)))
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

@Composable internal fun IncomingFiles(account:Account, mail:Letter, stores:Accounts, enabled:Boolean) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val vault = remember { LocalVault.get(context) }
    val owner = remember(account.slot, account.address) { account.owner }
    val fileRef = remember(owner, mail.identity, mail.messageId, mail.time) {
        fingerprint("sx-files-v1", owner, mail.slot.toString(), mail.uid.toString(), mail.messageId, mail.time.toString())
    }
    var files by remember(fileRef) { mutableStateOf<List<RemoteFile>?>(null) }
    var attempt by remember(fileRef) { mutableIntStateOf(0) }
    var listing by remember(fileRef, enabled, attempt) { mutableStateOf(false) }
    var shown by remember { mutableIntStateOf(10) }
    var progress by remember { mutableStateOf("") }
    var error by remember(fileRef) { mutableStateOf("") }
    // One message-scoped in-memory download. Never persist attachment contents in saved instance state.
    var local by remember { mutableStateOf<Download?>(null) }
    var preview by remember { mutableStateOf<Preview?>(null) }
    var pendingSave by remember { mutableStateOf<Download?>(null) }
    val ready=enabled && !listing && progress.isEmpty() && pendingSave==null
    fun source()=FileSource(context,stores.db(account.slot),account,mail)
    fun trouble(e:Exception):String = when (e) {
        is FileLimit -> "附件超过 12 MiB，或邮件结构、响应过大。"
        is FileUnavailable -> "邮件或附件信息已变更，请重新查看附件。"
        is NeedsConsent -> "请到「账户」重新授权 Gmail。"
        is javax.mail.AuthenticationFailedException -> "请到「账户」检查邮箱授权码。"
        else -> "无法获取附件，请检查网络及邮箱状态。"
    }
    LaunchedEffect(fileRef, enabled, attempt) {
        if (!enabled || files != null) return@LaunchedEffect
        if (attempt == 0) {
            val cached = fileCache { vault.read(owner, LocalVault.FILES, fileRef)?.let(::decodeRemoteFiles) }
            if (cached != null) {
                files = cached
                return@LaunchedEffect
            }
        } else {
            // Await invalidation before fetching; never reuse stale metadata if deletion fails.
            fileCache { vault.delete(owner, LocalVault.FILES, fileRef) }
        }
        error=""
        val ticker = launch { delay(400); listing = true }
        try {
            val listed = withContext(Dispatchers.IO) { source().list() }
            fileCache {
                val encoded = encodeRemoteFiles(listed)
                ensureActive()
                vault.write(owner, LocalVault.FILES, fileRef, encoded)
            }
            files = listed
        }
        catch (e:CancellationException) { throw e }
        catch (e:Exception) { ensureActive(); error=trouble(e) }
        finally { ticker.cancel(); listing=false }
    }
    val save=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = pendingSave
        pendingSave=null
        val uri = result.data?.data
        if(result.resultCode==Activity.RESULT_OK && file!=null) {
            if (uri==null || uri.scheme!=ContentResolver.SCHEME_CONTENT) {
                error="未获得可写入的保存位置。"
            } else {
                progress="正在保存…"
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            val out=context.contentResolver.openOutputStream(uri,"wt") ?: throw FileUnavailable()
                            out.use { it.write(file.bytes) }
                        }
                    } catch (e:CancellationException) { throw e }
                      catch (_:Exception) { error="文件未能完整保存，请检查存储空间或改选其他位置。" }
                    finally { progress="" }
                }
            }
        }
    }
    fun export(data:Download) {
        if(pendingSave!=null) return
        pendingSave=data
        val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type=data.file.mime
            putExtra(Intent.EXTRA_TITLE,data.file.name)
        }
        try { save.launch(intent) } catch (_:Exception) {
            pendingSave=null; error="未能打开系统保存窗口。"
        }
    }
    fun getFile(file:RemoteFile, view:Boolean) {
        if(!enabled || progress.isNotEmpty() || pendingSave!=null) return
        progress="正在读取附件…";error=""
        scope.launch {
            try {
                val cached=local?.takeIf { it.file==file }
                if (cached==null) local=null
                val data=cached ?: withContext(Dispatchers.IO) { Download(file,source().fetch(file)) }
                ensureActive()
                local=data
                if (view) {
                    progress="正在生成预览…"
                    try { preview=withContext(Dispatchers.Default){makePreview(data)} }
                    catch (e:CancellationException) { throw e }
                    catch (_:Exception) { error="这个文件无法预览，仍可另存。" }
                } else export(data)
            } catch (e:CancellationException) { throw e }
              catch (e:Exception) { error=trouble(e) }
            finally { progress="" }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        val list=files
        val status = if (listing) "正在获取附件列表…" else progress
        if(status.isNotEmpty()) Text(text=status,kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)
        if(error.isNotEmpty()) {
            Text(text=error,kind=CouiTextKind.ItemSummary)
            Action("重试",ready){
                error=""; files=null
                attempt++
            }
        }
        if(list!=null && list.isNotEmpty()) {
            Text(text="附件 ${list.size} 个 · 单个文件最多 12 MiB。另存的副本由所选位置管理。",
                kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)
            list.take(shown).forEachIndexed { index,file ->
                Divider()
                val actual=local?.takeIf { it.file==file }?.bytes?.size
                val info=when {
                    actual!=null -> byteLabel(actual.toLong())
                    file.size<0 -> "大小未知"
                    account.oauth -> byteLabel(file.size)
                    else -> "传输大小约 ${byteLabel(file.size)}"
                }
                FileRow("${index+1}. ${file.name}",info) { }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                    if (file.previewType()!=null) Action("预览",ready) { getFile(file,true) }
                    Action("另存为",ready,primary=true) { getFile(file,false) }
                }
            }
            if (list.size>shown) Action("显示更多附件",ready){ shown+=10 }
        }
    }
    val data=local
    val current=preview
    if (data!=null && current!=null) {
        val close={ preview=null }
        Dialog(title=data.file.name, onDismissRequest=close,
            confirmAction=CouiDialogAction("另存为",{preview=null;export(data)},enabled=ready),
            dismissAction=CouiDialogAction("关闭",close)) {
            when (current) {
                is Preview.Picture -> Image(bitmap=current.image.asImageBitmap(),contentDescription=data.file.name,
                    modifier=Modifier.fillMaxWidth().heightIn(max=440.dp),contentScale=ContentScale.Fit)
                is Preview.Plain -> SelectionContainer {
                    Text(text=current.content,kind=CouiTextKind.ItemSummary,modifier=Modifier.padding(horizontal=18.dp))
                }
            }
        }
    }
}

private fun encodeRemoteFiles(files:List<RemoteFile>):String{
    val array=org.json.JSONArray()
    for(f in files){
        array.put(org.json.JSONObject().put("p",org.json.JSONArray(f.path)).put("n",f.name).put("m",f.mime)
            .put("s",f.size).put("src",f.source).put("id",f.partId))
    }
    return array.toString()
}
private fun decodeRemoteFiles(raw:String):List<RemoteFile>{
    val array=org.json.JSONArray(raw)
    return buildList{
        for(i in 0 until array.length()){
            val o=array.getJSONObject(i)
            val path=o.optJSONArray("p")?:continue
            val parts=List(path.length()){path.getInt(it)}
            val name=o.getString("n");val mime=o.getString("m");val source=o.getString("src")
            if(name.isBlank()||mime.isBlank()||source.isBlank())continue
            add(RemoteFile(parts,name,mime,o.optLong("s",-1L),source,o.optString("id","")))
        }
    }
}
