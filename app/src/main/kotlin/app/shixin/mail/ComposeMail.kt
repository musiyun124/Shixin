package app.shixin.mail

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Composable internal fun DraftList(vault:LocalVault,accounts:List<Account>,enabled:Boolean,query:String="",edit:(EditDraft)->Unit) {
    var drafts by remember { mutableStateOf(emptyList<EditDraft>()) }
    var remove by remember { mutableStateOf<EditDraft?>(null) }
    var error by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    LaunchedEffect(accounts){
        try { drafts=withContext(Dispatchers.IO){accounts.flatMap { vault.drafts(it) }} }
        catch(e:Exception){error="部分草稿暂时无法读取，请勿清除数据"}
    }
    val matches=remember(drafts,query){
        val q=query.trim()
        if(q.isEmpty())drafts else drafts.filter{item->
            with(item.draft){ listOf(to,cc,bcc,subject,body).any{it.contains(q,true)} }
        }
    }
    T("本地草稿 · ${matches.size}",16,true)
    if(error.isNotBlank())T(error,14,lines=3)
    matches.forEach { item ->
        val d=item.draft
        Item(onClick = { edit(item) }, enabled = enabled,
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
            summary = {
                Text(text = "${item.account.address} → ${d.to.ifBlank { "未填收件人" }}",
                    kind = CouiTextKind.ItemSummary, color = colors.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if(d.uncertain) T("上次发送结果待核对，请先查看已发送邮件",13,lines=3)
            }) {
            Text(text = d.subject.ifBlank { "（无主题）" }, kind = CouiTextKind.ItemTitle,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row { Action("继续编辑",enabled){edit(item)};Action("删除草稿",enabled){remove=item} }
    }
    remove?.let { item -> Confirm("删除本地草稿？",item.draft.subject.ifBlank { "（无主题）" },"删除",{remove=null}){
        remove=null; scope.launch {
            try { withContext(Dispatchers.IO){vault.dropDraft(item.account,item.draft)};drafts=drafts-item }
            catch(e:Exception){error="未能删除草稿"}
        }
    } }
}

@Composable internal fun MailEditor(activity:Activity,start:EditDraft,stores:Accounts,vault:LocalVault,exit:(String)->Unit){
    val acc=start.account
    var d by remember { mutableStateOf(start.draft) }
    var sending by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<Draft?>(null) }
    var awaiting by remember { mutableStateOf<Draft?>(null) }
    var message by remember { mutableStateOf("") }
    var discard by remember { mutableStateOf(false) }
    var translating by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val lock=remember{ Mutex() }
    val auth=remember { Identity.getAuthorizationClient(activity) }
    fun changeFiles(uris: List<android.net.Uri> = emptyList(), remove: FileSpec? = null) {
        if (sending || translating || review != null || discard || (remove == null && uris.isEmpty())) return
        val before = d
        sending = true
        message = ""
        scope.launch {
            try {
                d = lock.withLock {
                    withContext(Dispatchers.IO) {
                        val files = importFiles(activity.contentResolver, before.files, uris)
                        val next = before.copy(files = before.files.filterNot { it.id == remove?.id } + files.map { it.spec })
                        ensureActive()
                        vault.changeDraftFiles(acc,before,next,files)
                        next
                    }
                }
            } catch (e: CancellationException) { throw e }
              catch (e: FileLimit) { message = "每封信最多 10 个附件，合计不超过 8 MiB。本次未添加。" }
              catch (e: Exception) { message = "附件未更新，请检查文件是否可读、存储空间是否充足。" }
            finally { sending = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        changeFiles(uris.distinct())
    }
    suspend fun persist(snapshot:Draft) = lock.withLock {
        withContext(Dispatchers.IO){ vault.storeDraft(acc,snapshot) }
    }
    LaunchedEffect(d,sending){
        if(!sending && !d.blank){
            val snapshot=d;delay(700)
            try { persist(snapshot) }
            catch(e:CancellationException){throw e}
            catch(e:Exception){message="草稿保存失败，请保留编辑页面"}
        }
    }
    fun leave(drop:Boolean=false){
        if(sending)return
        sending=true;val snapshot=d
        scope.launch {
            try {
                if(drop || snapshot.blank) lock.withLock { withContext(Dispatchers.IO){vault.dropDraft(acc,snapshot)} }
                else persist(snapshot)
                exit("")
            }catch(e:Exception){message="草稿操作失败，内容仍在编辑器内";sending=false}
        }
    }
    fun cancelAuth(){awaiting=null;sending=false;message="没有取得 Gmail 发送权限，未发送，草稿已保留"}
    fun deliver(snapshot:Draft, token:String?){
        if(!sending || (acc.oauth && token.isNullOrBlank())){cancelAuth();return}
        awaiting=null
        scope.launch {
            var accepted=false
            try{
                lock.withLock {
                    withContext(Dispatchers.IO) {
                        val info=stores.db(acc.slot).info()
                        check(info.getString("user")==acc.address && info.optBoolean("oauth")==acc.oauth)
                        val attachments = try { vault.loadDraftFiles(acc,snapshot) }
                            catch (e:CancellationException) { throw e }
                            catch (e:Exception) { throw FileUnavailable() }
                        ensureActive()
                        vault.storeDraft(acc,snapshot.copy(uncertain=true))
                        ensureActive()
                        if(acc.oauth) sendGoogle(acc,requireNotNull(token),snapshot,attachments)
                        else smtpSend(acc.address,info.getString("key"),snapshot,attachments)
                        accepted=true
                        vault.dropDraft(acc,snapshot)
                    }
                }
                exit("")
            } catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(accepted){exit("服务器已接受邮件，本地草稿未清除，请勿重发");return@launch}
                d=if (e is FileUnavailable) snapshot else snapshot.copy(uncertain=true)
                message=when(e){
                    is FileUnavailable -> "草稿附件读取失败，未发送。请移除后重新添加附件。"
                    is javax.mail.AuthenticationFailedException->"SMTP 登录失败，请核对 SMTP 服务及授权码"
                    is NeedsConsent, is SendRejected->"Gmail 未确认发送，请检查发送权限及已发送邮件"
                    else->"未确认发送结果。草稿已保留，重发前请先核对已发送邮件。"
                };sending=false
            }
        }
    }
    val grant=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){ result ->
        val snapshot=awaiting
        if(snapshot!=null && sending){
            val token=if(result.resultCode==Activity.RESULT_OK)runCatching{
                auth.getAuthorizationResultFromIntent(requireNotNull(result.data)).accessToken
            }.getOrNull() else null
            if(token.isNullOrBlank())cancelAuth() else deliver(snapshot,token)
        }
    }
    fun send(snapshot:Draft){
        if(sending)return
        review=null;sending=true;message=""
        scope.launch {
            try { persist(snapshot) }
            catch(e:Exception){message="草稿无法保存，未发送";sending=false;return@launch}
            if(!acc.oauth){deliver(snapshot,null);return@launch}
            try{
                val task=auth.authorize(googleRequest(acc.address,send=true))
                val result=withContext(Dispatchers.IO){Tasks.await(task,30,TimeUnit.SECONDS)}
                if(result.hasResolution()){
                    awaiting=snapshot
                    grant.launch(IntentSenderRequest.Builder(requireNotNull(result.pendingIntent)).build())
                }else deliver(snapshot,result.accessToken)
            }catch(e:Exception){cancelAuth()}
        }
    }
    BackHandler { if(!sending) { if(translating) translating=false else leave() } }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(vertical=8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.SpaceBetween){
            Action("存稿返回",!sending){leave()};Action("舍弃",!sending){discard=true}
            Action(if(sending)"处理中…" else "发送", !sending && !translating, primary=true){
                message="";review=runCatching { d.checked() }.getOrElse {
                    message="请填写有效且不重复的收件地址，并填写正文或添加附件。多人用逗号分隔。";null
                }
            }
        }
        if(message.isNotBlank())T(message,14,m=Modifier.padding(horizontal=16.dp),lines=4)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=16.dp)){
            MailForm(footer = if (d.uncertain) "此前尝试过发送，请先核对邮箱，避免重复发送。" else null) {
                Item(summary = { Text(text = acc.address, kind = CouiTextKind.ItemSummary,
                    color = colors.onSurfaceVariant, maxLines = 3) }) {
                    Text(text = "发件人", kind = CouiTextKind.ItemTitle)
                }
                com.itos.coui.layout.Divider()
                Field("收件人 · 多人用逗号分隔",d.to,!sending,keyboard=KeyboardType.Email){d=d.copy(to=it)}
                Field("抄送",d.cc,!sending,keyboard=KeyboardType.Email){d=d.copy(cc=it)}
                Field("密送",d.bcc,!sending,keyboard=KeyboardType.Email){d=d.copy(bcc=it)}
            }
            MailForm {
                Field("主题",d.subject,!sending,limit=300){d=d.copy(subject=it)}
                Field("正文 · 纯文本",d.body,!sending && !translating,multiline=true,limit=140000){d=d.copy(body=it)}
            }
            MailGroup {
            DraftFileRows(
                files = d.files, enabled = !sending && !translating,
                add = {
                    runCatching { picker.launch(arrayOf("*/*")) }
                        .onFailure { message = "无法打开系统文件选择器" }
                },
                remove = { changeFiles(remove = it) }
            )
            if(d.body.isNotBlank())Action(if(translating)"关闭翻译" else "翻译正文",!sending){translating=!translating}
            if(translating)TranslationPanel(vault,acc,d.body,null,17,"英语",applyDraft={ value->
                if(value.length<=140000){d=d.copy(body=value);translating=false}else message="译文过长，未替换正文"
            })
            }
        }
    }
    if(discard)Confirm("舍弃草稿？","只删除这封本地草稿。","舍弃",{discard=false}){discard=false;leave(true)}
    review?.let{ snap->
        val summary=buildString {
            appendLine("发件人：${acc.address}"); appendLine("收件人：${snap.to}")
            if(snap.cc.isNotBlank())appendLine("抄送：${snap.cc}")
            if(snap.bcc.isNotBlank())appendLine("密送：${snap.bcc}")
            appendLine("主题：${snap.subject.ifBlank { "（无主题）" }}")
            appendLine("将发送编辑框中的全部文字，包括引用内容。")
            if (snap.files.isEmpty()) appendLine("不带附件。") else {
                appendLine("附件 ${snap.files.size} 个 · ${byteLabel(snap.files.sumOf { it.size.toLong() })}")
                snap.files.forEachIndexed { index, f -> appendLine("${index+1}. ${f.name}（${byteLabel(f.size.toLong())}）") }
            }
            if(acc.oauth)appendLine("如需授权，允许 Gmail 发送权限后将直接发送。")
            if(snap.uncertain)appendLine("此前的发送结果不确定，再次发送可能重复。")
        }
        Confirm("核对后发送",summary,"确认发送",{review=null}){send(snap)}
    }
}
