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
import androidx.compose.ui.draw.clip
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
    var loading by mutableStateOf(false)
        private set
    var warning by mutableStateOf("")
        private set
    var current by mutableStateOf<FolderMessage?>(null)
    var request by mutableIntStateOf(0)
        private set
    var older by mutableStateOf(false)
        private set
    val more get() = pages.values.any { it.next != null }
    fun reload(append:Boolean=false) {
        if(loading)return
        older=append
        request++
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
                    FolderAction.TRASH, FolderAction.DELETE -> null
                }
            }
            page.copy(items=next)
        }
    }
    suspend fun fetch(ctx:Context, stores:Accounts, accounts:List<Account>, tab:MailTab, limit:Int) {
        if(accounts.isEmpty())return
        loading=true
        warning=""
        val errors=mutableListOf<String>()
        try {
            val targets=accounts.filter { !older || pages[it.slot]?.next!=null }
            coroutineScope {
                for(batch in targets.chunked(3)) batch.map { account -> launch {
                    val slot=account.slot
                    val previous=pages[slot]
                    val cursor=if(older) previous?.next else null
                    try {
                        val page=withContext(Dispatchers.IO) {
                            loadFolderPage(ctx, stores.db(slot), account, tab, limit, cursor)
                        }
                        val result=if(cursor!=null && previous!=null)previous.appendPage(page) else page
                        pages=pages+(slot to result)
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){
                        errors.add("${account.address} · ${e.folderHint()}")
                        warning=errors.joinToString("\n")
                    }
                } }.joinAll()
            }
        } finally { loading=false }
    }
}

@Composable internal fun rememberFolderFeed(stores:Accounts, accounts:List<Account>, tab:MailTab, limit:Int, enabled:Boolean):FolderFeed {
    val context=LocalContext.current.applicationContext
    val feed=remember(tab,accounts,limit){FolderFeed()}
    if(enabled && tab.remote) LaunchedEffect(feed,feed.request) { feed.fetch(context,stores,accounts,tab,limit) }
    return feed
}

internal enum class FolderAction { READ, UNREAD, STAR, UNSTAR, TRASH, DELETE }

internal fun FolderMessage.afterFolderAction(action:FolderAction):FolderMessage? = when(action) {
    FolderAction.READ -> copy(mail=mail.copy(unread=false))
    FolderAction.UNREAD -> copy(mail=mail.copy(unread=true))
    FolderAction.STAR -> copy(mail=mail.copy(star=true))
    FolderAction.UNSTAR -> copy(mail=mail.copy(star=false))
    FolderAction.TRASH, FolderAction.DELETE -> null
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

private val folderTrashIcon by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder("FolderTrash",24.dp,24.dp,24f,24f).addPath(
        pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(
            "M3 6H21 M9 6V3H15V6 M5 6L6 20Q6 21 8 21H16Q18 21 18 20L19 6 M10 10V17 M14 10V17").toNodes(),
        stroke=androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black),
        strokeLineWidth=1.85f,strokeLineCap=androidx.compose.ui.graphics.StrokeCap.Round,
        strokeLineJoin=androidx.compose.ui.graphics.StrokeJoin.Round).build()
}

@Composable internal fun FolderBatchBar(tab:MailTab,mails:List<FolderMessage>,busy:Boolean,progress:String,visible:Boolean,action:(FolderAction)->Unit) {
    val actions=when(tab){
        MailTab.SENT->listOf(FolderAction.STAR,FolderAction.UNSTAR,FolderAction.TRASH)
        MailTab.TRASH->listOf(FolderAction.DELETE)
        MailTab.SPAM->listOf(FolderAction.READ,FolderAction.UNREAD,FolderAction.STAR,FolderAction.UNSTAR,FolderAction.TRASH)
        MailTab.DRAFTS->listOf(FolderAction.DELETE)
        else->emptyList()
    }
    val chosen=when(tab){
        MailTab.SENT->listOf(if(mails.isNotEmpty()&&mails.all{it.mail.star})FolderAction.UNSTAR else FolderAction.STAR,FolderAction.TRASH)
        MailTab.TRASH->listOf(FolderAction.DELETE)
        MailTab.SPAM->listOf(if(mails.any{it.mail.unread})FolderAction.READ else FolderAction.UNREAD,
            if(mails.isNotEmpty()&&mails.all{it.mail.star})FolderAction.UNSTAR else FolderAction.STAR,FolderAction.TRASH)
        MailTab.DRAFTS->listOf(FolderAction.DELETE)
        else->emptyList()
    }
    if(chosen.isEmpty())return
    val labels=chosen.map{when(it){
        FolderAction.READ->"标为已读";FolderAction.UNREAD->"标为未读"
        FolderAction.STAR->"加星标";FolderAction.UNSTAR->"取消星标"
        FolderAction.TRASH->"删除";FolderAction.DELETE->"彻底删除"
    }}
    val icons=chosen.map{when(it){
        FolderAction.READ,FolderAction.UNREAD->navIcon(0)
        FolderAction.STAR->readerIcon(1,true);FolderAction.UNSTAR->readerIcon(1,false)
        else->folderTrashIcon
    }}
    val enabled=!busy && mails.isNotEmpty()
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally){
        if(progress.isNotEmpty())T(progress,13,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=18.dp,vertical=4.dp),lines=3)
        if(android.os.Build.VERSION.SDK_INT>=34){
            com.itos.coui.floatingtoolbar.FloatingToolbar(items=labels.mapIndexed{i,s->
                com.itos.coui.floatingtoolbar.CouiFloatingToolbarItem(i,s,icons[i],enabled)
            },onItemClick={if(enabled)action(chosen[it])},visible=visible)
        }else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
            labels.forEachIndexed{i,s->Action(s,enabled){action(chosen[i])}}
        }
    }
}

internal fun LazyListScope.folderItems(feed:FolderFeed, results:List<FolderMessage>, tab:MailTab, query:String,
                                      accounts:List<Account>, vault:LocalVault, enabled:Boolean,
                                      selected:Set<String>?, preview:Boolean, tray:RevealedMail?,
                                      reveal:(RevealedMail?)->Unit, onToggle:(FolderMessage)->Unit,
                                      onAction:(FolderMessage,FolderAction)->Unit,
                                      openItem:(FolderMessage)->Unit, edit:(EditDraft)->Unit) {
    if(tab==MailTab.DRAFTS) item(key="local-drafts") {
        MailGroup { DraftList(vault,accounts,enabled,query,edit) }
    }
    val groups=if(tab==MailTab.DRAFTS) emptyMap() else folderGroups(results)
    item(key="remote-header") {
        if(tab!=MailTab.DRAFTS){
            T(tab.heading+" · ${results.size}",14,true,colors.onSurfaceVariant,Modifier.padding(10.dp))
        }
        if(feed.warning.isNotEmpty()) {
            T(feed.warning,14,m=Modifier.padding(10.dp),lines=6)
            Action("重新加载",!feed.loading){feed.reload()}
        }
        if(results.isEmpty() && feed.warning.isEmpty()) {
            val text=when {
                accounts.isEmpty()->"请先添加邮箱"
                feed.loading->"正在读取${tab.heading}…"
                query.isNotBlank()->"已加载的邮件中没有匹配结果"
                else->"暂无${tab.heading}"
            }
            T(text,15,c=colors.onSurfaceVariant,m=Modifier.padding(16.dp),lines=2)
        }
    }
    if(tab==MailTab.DRAFTS){
        items(count=results.size,key={results[it].key},contentType={"remote-draft"}) { index ->
            val item=results[index]
            val row=remember(item){InboxRow(item.mail,stamp(item.mail.time))}
            val selecting=selected!=null
            val surface=if(results.size==1) Modifier.clip(InboxSingle) else when(index){
                0->Modifier.clip(InboxFirst)
                results.lastIndex->Modifier.clip(InboxLast)
                else->Modifier
            }
            if(index>0) Divider(modifier=Modifier.background(colors.card),startIndent=16.dp,endIndent=16.dp)
            SwipeMailRow(surface,item.mail,enabled,selecting,item.key in selected.orEmpty(),tray,
                reveal=reveal,toggle={onToggle(item)},star={},trash={onAction(item,FolderAction.DELETE)},
                toggleRead={},open={openItem(item)},readEnabled=false,starEnabled=false,swipeEnabled=false){
                InboxSummary(row,false,preview)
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
            val surface=when {
                itemsInDay.size==1->Modifier.clip(InboxSingle)
                i==0->Modifier.clip(InboxFirst)
                i==itemsInDay.lastIndex->Modifier.clip(InboxLast)
                else->Modifier
            }
            if(i>0) Divider(modifier=Modifier.background(colors.card),startIndent=16.dp,endIndent=16.dp)
            val starEnabled=tab==MailTab.SENT || tab==MailTab.SPAM
            val readEnabled=tab==MailTab.SPAM
            val trashLabel=if(tab==MailTab.TRASH)"彻底删除" else "移入回收站"
            SwipeMailRow(surface,item.mail,enabled,selecting,item.key in selected.orEmpty(),tray,
                reveal=reveal,toggle={onToggle(item)},
                star={if(starEnabled)onAction(item,if(item.mail.star)FolderAction.UNSTAR else FolderAction.STAR)},
                trash={onAction(item,if(tab==MailTab.TRASH)FolderAction.DELETE else FolderAction.TRASH)},
                toggleRead={if(readEnabled)onAction(item,if(item.mail.unread)FolderAction.READ else FolderAction.UNREAD)},
                open={openItem(item)},readEnabled=readEnabled,starEnabled=starEnabled,trashLabel=trashLabel){
                InboxSummary(row,title=="更早",preview)
            }
        }
    }
    if(feed.more || (feed.loading && results.isNotEmpty()))item(key="remote-more") {
        Action(if(feed.loading)"正在读取…" else "加载更早邮件",enabled && !feed.loading){feed.reload(true)}
    }
}

@Composable internal fun FolderDetail(stores:Accounts,account:Account,tab:MailTab,item:FolderMessage,size:Int,pad:PaddingValues) {
    val ctx=LocalContext.current.applicationContext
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pad).padding(14.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp)) {
        val outgoing=tab==MailTab.SENT || tab==MailTab.DRAFTS
        T(item.mail.title,22,true,lines=10)
        T(stamp(item.mail.time),13,c=colors.onSurfaceVariant)
        ReaderAddresses(if(outgoing)account.address else item.mail.from,if(outgoing)item.mail.from else account.address)
        val content=body
        val code=remember(item,content){if(outgoing)null else verificationCode(item.mail.title,content?.plain)}
        if(code!=null)VerifyCodeCard(code,true){note=if(copyVerifyCode(ctx,code))"验证码已复制" else "复制失败，请长按正文手动选择"}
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
