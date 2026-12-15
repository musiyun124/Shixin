package app.shixin.mail

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.Item
import kotlinx.coroutines.*

private fun Exception.folderHint() = when(this) {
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

internal fun LazyListScope.folderItems(feed:FolderFeed, results:List<FolderMessage>, tab:MailTab, query:String,
                                      accounts:List<Account>, vault:LocalVault, enabled:Boolean,
                                      openItem:(FolderMessage)->Unit, edit:(EditDraft)->Unit) {
    if(tab==MailTab.DRAFTS) item(key="local-drafts") {
        MailGroup { DraftList(vault,accounts,enabled,query,edit) }
    }
    item(key="remote-header") {
        T(tab.heading+" · ${results.size}",14,true,colors.onSurfaceVariant,Modifier.padding(10.dp))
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
    items(count=results.size,key={results[it].key},contentType={"remote"}) { index ->
        val item=results[index]
        val row=remember(item){InboxRow(item.mail,stamp(item.mail.time))}
        Item(modifier=Modifier.padding(bottom=2.dp).pill(colors.card),enabled=enabled,
            contentPadding=PaddingValues(horizontal=16.dp,vertical=14.dp),onClick={openItem(item)}) {
            Column { InboxSummary(row,true,false) }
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
