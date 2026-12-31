package app.shixin.mail

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Item
import com.itos.coui.layout.Divider
import kotlinx.coroutines.*

internal fun Exception.folderHint() = when(this) {
    is NeedsConsent -> "请在「设置 → 我的邮箱」中重新授权 Gmail"
    is MoveProblem -> hint
    is javax.mail.AuthenticationFailedException -> "请在「设置 → 我的邮箱」中检查授权码"
    else -> "读取失败，请检查网络和邮箱权限"
}

internal class FolderFeed {
    var pages by mutableStateOf<Map<Int,FolderPage>>(emptyMap())
        private set
    private var loadState by mutableStateOf(FolderLoadState())
    val loading get() = loadState.loading
    val older get() = loadState.older
    val olderLoading get() = loadState.olderLoading
    var warning by mutableStateOf("")
        private set
    var olderResult by mutableStateOf<OlderLoadResult?>(null)
        private set
    var current by mutableStateOf<FolderMessage?>(null)
    val request get() = loadState.request
    var cacheLoaded by mutableStateOf(false)
        private set
    var initialized by mutableStateOf(false)
        private set
    val more get() = pages.values.any { it.next != null }
    fun clearOlderResult(result: OlderLoadResult) {
        if (olderResult == result) olderResult = null
    }
    fun reload(append:Boolean=false) {
        loadState = loadState.acceptReload(append) ?: return
    }
    fun loadCache(vault:LocalVault, accounts:List<Account>, tab:MailTab, limit:Int) {
        if(cacheLoaded)return
        cacheLoaded=true
        val loaded=accounts.mapNotNull { acc ->
            val page=loadFolderCache(vault,acc,tab,limit) ?: return@mapNotNull null
            acc.slot to page
        }.toMap()
        if(loaded.isNotEmpty() && pages.isEmpty()) pages=loaded
    }
    fun applyAction(keys:Set<String>, action:FolderAction) {
        if(keys.isEmpty())return
        pages=pages.mapValues { (_, page) ->
            val next=page.items.mapNotNull { item ->
                if(item.key !in keys) item else when(action) {
                    FolderAction.READ -> item.copy(mail=item.mail.copy(unread=false))
                    FolderAction.UNREAD -> item.copy(mail=item.mail.copy(unread=true))
                    FolderAction.STAR -> item.copy(mail=item.mail.copy(star=true))
                    FolderAction.UNSTAR -> item.copy(mail=item.mail.copy(star=false))
                    FolderAction.TRASH, FolderAction.DELETE, FolderAction.RESTORE, FolderAction.UNSPAM -> null
                }
            }
            page.copy(items=next)
        }
    }
    suspend fun fetch(ctx:Context, stores:Accounts, accounts:List<Account>, tab:MailTab, limit:Int, vault:LocalVault, expectedRequest:Int) {
        if(expectedRequest!=loadState.request)return
        val append=older
        if(!append) initialized=false
        if(accounts.isEmpty()){ loadState=loadState.finish(expectedRequest); return }
        if(!loading) loadState=loadState.copy(loading=true)
        warning=""
        val errors=mutableListOf<String>()
        var cancelled=false
        try {
            val targets=accounts.filter { !append || pages[it.slot]?.next!=null }
            coroutineScope {
                for(batch in targets.chunked(3)) batch.map { account -> launch {
                    val slot=account.slot
                    val previous=pages[slot]
                    val cursor=if(append) previous?.next else null
                    try {
                        val page=withContext(Dispatchers.IO) {
                            loadFolderPage(ctx, stores.db(slot), account, tab, limit, cursor)
                        }
                        val result=if(cursor!=null && previous!=null)previous.appendPage(page) else page
                        pages=pages+(slot to result)
                        withContext(Dispatchers.IO){saveFolderCache(vault,account,tab,limit,result)}
                    } catch(e:CancellationException){cancelled=true;throw e}
                    catch(e:Exception){
                        errors.add("${account.address} · ${e.folderHint()}")
                        warning=errors.joinToString("\n")
                    }
                } }.joinAll()
            }
        } catch(e:CancellationException) {
            cancelled=true
            throw e
        } finally {
            val moreAfter=pages.values.any { it.next!=null }
            if(expectedRequest==loadState.request) {
                if(!append && !cancelled && errors.isEmpty()) initialized=true
                if(append) olderResult=OlderLoadResult(expectedRequest, remoteOlderOutcome(
                    failed=errors.isNotEmpty(), cancelled=cancelled, more=moreAfter, complete=initialized
                ))
            }
            loadState=loadState.finish(expectedRequest)
        }
    }
}

// Stable identity of the account set a paged folder view belongs to. Message counts,
// sync timestamps and flag edits must not reset the feed (which would lose loaded pages
// and clear the currently open folder message).
@Composable internal fun rememberFolderFeed(stores:Accounts, vault:LocalVault, accounts:List<Account>, tab:MailTab, limit:Int, enabled:Boolean):FolderFeed {
    val context=LocalContext.current.applicationContext
    val scopeKey=remember(accounts){folderFeedScopeKey(accounts)}
    val feed=remember(tab,scopeKey,limit){FolderFeed()}
    val latestAccounts=rememberUpdatedState(accounts)
    if(enabled && tab.remote) LaunchedEffect(feed) { feed.loadCache(vault,latestAccounts.value,tab,limit);feed.reload() }
    val request=feed.request
    if(enabled && tab.remote) LaunchedEffect(feed,request) { feed.fetch(context,stores,latestAccounts.value,tab,limit,vault,request) }
    return feed
}

internal enum class FolderAction { READ, UNREAD, STAR, UNSTAR, TRASH, DELETE, RESTORE, UNSPAM }

internal fun FolderMessage.afterFolderAction(action:FolderAction):FolderMessage? = when(action) {
    FolderAction.READ -> copy(mail=mail.copy(unread=false))
    FolderAction.UNREAD -> copy(mail=mail.copy(unread=true))
    FolderAction.STAR -> copy(mail=mail.copy(star=true))
    FolderAction.UNSTAR -> copy(mail=mail.copy(star=false))
    FolderAction.TRASH, FolderAction.DELETE, FolderAction.RESTORE, FolderAction.UNSPAM -> null
}

internal fun folderGroups(items:List<FolderMessage>, now:Long=System.currentTimeMillis()):Map<String,List<FolderMessage>> {
    val calendar=java.util.Calendar.getInstance().apply {
        timeInMillis=now
        set(java.util.Calendar.HOUR_OF_DAY,0);set(java.util.Calendar.MINUTE,0)
        set(java.util.Calendar.SECOND,0);set(java.util.Calendar.MILLISECOND,0)
    }
    val today=calendar.timeInMillis
    calendar.add(java.util.Calendar.DAY_OF_MONTH,-1)
    val yesterday=calendar.timeInMillis
    val groups=linkedMapOf<String,MutableList<FolderMessage>>()
    for(item in items){
        val day=when{
            item.mail.time>=today->"今天"
            item.mail.time>=yesterday->"昨天"
            else->"更早"
        }
        groups.getOrPut(day){mutableListOf()}.add(item)
    }
    return groups
}

private fun folderIcon(name:String,path:String)=androidx.compose.ui.graphics.vector.ImageVector.Builder(name,24.dp,24.dp,24f,24f).addPath(
    pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(path).toNodes(),
    stroke=androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black),
    strokeLineWidth=1.85f,strokeLineCap=androidx.compose.ui.graphics.StrokeCap.Round,
    strokeLineJoin=androidx.compose.ui.graphics.StrokeJoin.Round).build()
private val folderTrashIcon by lazy { folderIcon("FolderTrash","M3 6H21 M9 6V3H15V6 M5 6L6 20Q6 21 8 21H16Q18 21 18 20L19 6 M10 10V17 M14 10V17") }
private val folderRestoreIcon by lazy { folderIcon("FolderRestore","M4 12A8 8 0 1 1 6.3 17.7 M4 6V12H10") }
private val folderInboxIcon by lazy { folderIcon("FolderInbox","M3 5H21V19H3Z M3 13H8L10 16H14L16 13H21") }

@Composable internal fun FolderBatchBar(tab:MailTab,mails:List<FolderMessage>,busy:Boolean,progress:String,visible:Boolean,
                                       modifier:Modifier=Modifier,hasItems:Boolean=mails.isNotEmpty(),action:(FolderAction)->Unit) {
    val chosen=when(tab){
        MailTab.SENT->listOf(if(mails.isNotEmpty()&&mails.all{it.mail.star})FolderAction.UNSTAR else FolderAction.STAR,FolderAction.TRASH)
        MailTab.TRASH->listOf(FolderAction.RESTORE,FolderAction.DELETE)
        MailTab.SPAM->listOf(FolderAction.UNSPAM,
            if(mails.isNotEmpty()&&mails.all{it.mail.star})FolderAction.UNSTAR else FolderAction.STAR,FolderAction.TRASH)
        MailTab.DRAFTS->listOf(FolderAction.DELETE)
        else->emptyList()
    }
    if(chosen.isEmpty())return
    val labels=chosen.map{when(it){
        FolderAction.READ->"标为已读";FolderAction.UNREAD->"标为未读"
        FolderAction.STAR->"加星标";FolderAction.UNSTAR->"取消星标"
        FolderAction.TRASH->"删除";FolderAction.DELETE->"彻底删除"
        FolderAction.RESTORE->"还原";FolderAction.UNSPAM->"移回收件箱"
    }}
    val icons=chosen.map{when(it){
        FolderAction.READ,FolderAction.UNREAD->navIcon(0)
        FolderAction.STAR->readerIcon(1,true);FolderAction.UNSTAR->readerIcon(1,false)
        FolderAction.RESTORE,FolderAction.UNSPAM->folderRestoreIcon
        else->folderTrashIcon
    }}
    val enabled=!busy && hasItems
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally){
        if(progress.isNotEmpty())T(progress,13,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=18.dp,vertical=4.dp),lines=3)
        if(android.os.Build.VERSION.SDK_INT>=34){
            com.itos.coui.floatingtoolbar.FloatingToolbar(items=labels.mapIndexed{i,s->
                com.itos.coui.floatingtoolbar.CouiFloatingToolbarItem(i,s,icons[i],enabled)
            },onItemClick={if(enabled)action(chosen[it])})
        }else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
            labels.forEachIndexed{i,s->Action(s,enabled){action(chosen[i])}}
        }
    }
}

// Give each mailbox/editor visit its own state. The query is deliberately NOT a
// loader key: typing only filters the decrypted snapshot, never reopens SQLite.
@Composable internal fun rememberDraftSource(
    scope: DraftScope?, visible: List<Account>, vault: LocalVault, refresh: Int
): MutableState<DraftLoad?> {
    val source = remember(scope, refresh) { mutableStateOf<DraftLoad?>(null) }
    if (scope != null) LaunchedEffect(source) {
        source.value = withContext(Dispatchers.IO) { loadDraftRows(visible) { vault.drafts(it) } }
    }
    return source
}

@Composable internal fun rememberDraftSelection(
    scope: DraftScope?, loaded: List<EditDraft>?, query: String, server: MailResults?
): DraftSelection? {
    if (scope == null || loaded == null || server == null) return null
    if (query.isEmpty()) return remember(scope, loaded, server) {
        DraftSelection(scope, query, loaded, server.folder)
    }
    // Only scan bodies after the existing server search debounce has elapsed.
    val result = remember(scope, loaded, query, server) { mutableStateOf<DraftSelection?>(null) }
    LaunchedEffect(result) {
        result.value = withContext(Dispatchers.Default) { DraftSelection(scope, query, loaded, server.folder) }
    }
    return result.value
}

internal fun LazyListScope.folderItems(feed:FolderFeed, results:List<FolderMessage>, tab:MailTab, query:String,
                                      accounts:List<Account>, vault:LocalVault, enabled:Boolean,
                                      selected:Set<String>?, preview:Boolean, tray:RevealedMail?,
                                      localDrafts:List<EditDraft>, footerVisible:Boolean,
                                      reveal:(RevealedMail?)->Unit, onToggle:(FolderMessage)->Unit,
                                      onLocalToggle:(EditDraft)->Unit, onLocalDelete:(EditDraft)->Unit,
                                      onAction:(FolderMessage,FolderAction)->Unit,
                                      openItem:(FolderMessage)->Unit,
                                      book:ContactBook, own:Set<String>,
                                      edit:(EditDraft)->Unit) {
    val groups=folderGroups(results)
    // Local drafts are a separate card; only a server group joins the paging hint.
    val footerDay=if(footerVisible) groups.keys.lastOrNull() else null
    item(key="remote-header") {
        if(feed.warning.isNotEmpty()) {
            T(feed.warning,14,m=Modifier.padding(10.dp),lines=6)
            Action("重新加载",!feed.loading){feed.reload()}
        }
        if(results.isEmpty() && localDrafts.isEmpty() && feed.warning.isEmpty() && !(tab==MailTab.DRAFTS && feed.loading)) {
            val text=when {
                accounts.isEmpty()->"请先添加邮箱"
                feed.loading->"正在读取${tab.heading}…"
                query.isNotBlank()->"已加载的邮件中没有匹配结果"
                else->"暂无${tab.heading}"
            }
            T(text,15,c=colors.onSurfaceVariant,m=Modifier.padding(16.dp),lines=2)
        }
    }
    if(tab==MailTab.DRAFTS && localDrafts.isNotEmpty()){
        item(key="local-drafts-day",contentType="day"){ T("本地草稿",14,true,colors.onSurfaceVariant,Modifier.padding(10.dp)) }
        items(count=localDrafts.size,key={localDraftKey(localDrafts[it])},contentType={"local-draft"}) { index ->
            val entry=localDrafts[index]
            val d=entry.draft
            val letter=remember(entry){Letter(0L,d.to.ifBlank{"未填写收件人"},d.subject.ifBlank{"（无主题）"},0L,false,false,d.body,entry.account.slot)}
            val row=remember(entry){InboxRow(letter,"")}
            val selecting=selected!=null
            val key=localDraftKey(entry)
            val surface=mailRowSurface(index,localDrafts.size,footerFollows=false)
            if(index>0) Divider(modifier=Modifier.background(colors.card),startIndent=16.dp,endIndent=16.dp)
            SwipeMailRow(surface,letter,enabled,selecting,key in selected.orEmpty(),tray,
                reveal=reveal,toggle={onLocalToggle(entry)},star={},trash={onLocalDelete(entry)},
                toggleRead={},open={edit(entry)},readEnabled=false,starEnabled=false,trashLabel="删除",
                rowKey=key){ InboxSummary(row,false,preview,book,own) }
        }
    }
    if(tab==MailTab.DRAFTS){
        groups.forEach { (title, itemsInDay) ->
            item(key="folder-day:$title",contentType="day"){ T(title,14,true,colors.onSurfaceVariant,Modifier.padding(10.dp)) }
            items(count=itemsInDay.size,key={itemsInDay[it].key},contentType={"remote-draft"}) { i ->
                val item=itemsInDay[i]
                val row=remember(item){InboxRow(item.mail,stamp(item.mail.time))}
                val selecting=selected!=null
                val surface=mailRowSurface(i,itemsInDay.size,title==footerDay)
                if(i>0) Divider(modifier=Modifier.background(colors.card),startIndent=16.dp,endIndent=16.dp)
                SwipeMailRow(surface,item.mail,enabled,selecting,item.key in selected.orEmpty(),tray,
                    reveal=reveal,toggle={onToggle(item)},star={},trash={onAction(item,FolderAction.DELETE)},
                    toggleRead={},open={openItem(item)},readEnabled=false,starEnabled=false,swipeEnabled=false,
                    trashLabel="删除",rowKey=item.key){ InboxSummary(row,title=="更早",preview,book,own) }
            }
        }
    }else groups.forEach { (title, itemsInDay) ->
        item(key="folder-day:$title",contentType="day") {
            T(title,14,true,colors.onSurfaceVariant,m=Modifier.padding(10.dp))
        }
        items(count=itemsInDay.size,key={itemsInDay[it].key},contentType={"remote"}) { i ->
            val item=itemsInDay[i]
            val row=remember(item){InboxRow(item.mail,stamp(item.mail.time))}
            val selecting=selected!=null
            val surface=mailRowSurface(i,itemsInDay.size,title==footerDay)
            if(i>0) Divider(modifier=Modifier.background(colors.card),startIndent=16.dp,endIndent=16.dp)
            val starEnabled=tab==MailTab.SENT || tab==MailTab.SPAM
            val trashLabel=if(tab==MailTab.TRASH)"彻底删除" else "移入回收站"
            SwipeMailRow(surface,item.mail,enabled,selecting,item.key in selected.orEmpty(),tray,
                reveal=reveal,toggle={onToggle(item)},
                star={if(starEnabled)onAction(item,if(item.mail.star)FolderAction.UNSTAR else FolderAction.STAR)},
                trash={onAction(item,if(tab==MailTab.TRASH)FolderAction.DELETE else FolderAction.TRASH)},
                toggleRead={},open={openItem(item)},readEnabled=false,starEnabled=starEnabled,
                trashLabel=trashLabel,rowKey=item.key,
                leftPrimaryLabel=if(tab==MailTab.TRASH)"还原" else null,
                leftPrimaryIcon=if(tab==MailTab.TRASH)folderRestoreIcon else null,
                leftPrimaryAction=if(tab==MailTab.TRASH)({onAction(item,FolderAction.RESTORE)}) else null,
                rightLabel=if(tab==MailTab.SPAM)"移回收件箱" else null,
                rightIcon=if(tab==MailTab.SPAM)folderInboxIcon else null,
                rightAction=if(tab==MailTab.SPAM)({onAction(item,FolderAction.UNSPAM)}) else null){
                InboxSummary(row,title=="更早",preview,book,own)
            }
        }
    }
}

@Composable internal fun FolderDetail(
    stores:Accounts, account:Account, tab:MailTab, item:FolderMessage, size:Int, pad:PaddingValues,
    own:Set<String>, onContact:(MailContact)->Unit
) {
    val ctx=LocalContext.current.applicationContext
    val toast=LocalShixinToast.current
    var body by remember(item){mutableStateOf<MailBody?>(null)}
    var error by remember(item){mutableStateOf("")}
    var attempt by remember(item){mutableIntStateOf(0)}
    var rich by remember(item){mutableStateOf(tab!=MailTab.SPAM)}
    var note by remember(item){mutableStateOf("")}
    LaunchedEffect(item,attempt) {
        error=""
        try {
            body=withContext(Dispatchers.IO){loadFolderBody(ctx,stores.db(account.slot),account,tab,item)}
            if(body==null)error="暂时无法读取这封邮件的正文"
        } catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.folderHint()}
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(), overscrollEffect = null).padding(pad).padding(14.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        val outgoing=tab==MailTab.SENT || tab==MailTab.DRAFTS
        val counterpart=contactFor(item.mail.from,own)
        T(item.mail.title,22,true,lines=10)
        T(stamp(item.mail.time),13,c=colors.onSurfaceVariant)
        if(outgoing) ReaderAddresses(account.address,item.mail.from,
            senderContact=null,accountContact=counterpart,onContact=onContact)
        else ReaderAddresses(item.mail.from,account.address,
            senderContact=counterpart,accountContact=null,onContact=onContact)
        val content=body
        val code=remember(item,content){if(outgoing)null else verificationCode(item.mail.title,content?.plain)}
        if(code!=null)VerifyCodeCard(code,true){
            if(copyVerifyCode(ctx,code)){
                if(note=="验证码已复制" || note=="复制失败，请长按正文手动选择")note=""
                toast.show("已复制到剪贴板")
            }else note="复制失败，请长按正文手动选择"
        }
        if(note.isNotEmpty())T(note,13,c=colors.onSurfaceVariant,lines=2)
        val html=content?.html
        when {
            error.isNotEmpty()->{ T(error,14,lines=4);Action("重试"){attempt++} }
            content==null->T("正在读取正文…",14)
            else->{
                if(!html.isNullOrBlank())Action(if(rich)"纯文本" else "查看图文"){rich=!rich}
                if(rich && !html.isNullOrBlank())HtmlReader(html,size,account.owner,LocalVault.get(ctx)){rich=false}
                else SelectionContainer { T(content.plain,size,lines=Int.MAX_VALUE) }
            }
        }
    }
}
