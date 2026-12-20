package app.shixin.mail
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import com.itos.coui.layout.Group
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.rememberCouiImeInsets
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.navigation.CouiNavigationBarAction
import com.itos.coui.navigation.CouiNavigationBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.vector.*
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.itos.coui.theme.CouiTheme
import kotlin.math.roundToInt
internal val colors @Composable get()=CouiTheme.colorScheme
@Composable internal fun T(s:String,n:Int=15,b:Boolean=false,c:Color=colors.onSurface,m:Modifier=Modifier,lines:Int=1){
 BasicText(s,m,style=TextStyle(color=c,fontSize=n.sp,lineHeight=(n*1.42).sp,fontWeight=if(b) FontWeight.SemiBold else FontWeight.Normal),maxLines=lines,overflow=TextOverflow.Ellipsis)
}
internal fun Modifier.pill(color:Color)=clip(RoundedCornerShape(23.dp)).background(color)
class MainActivity: ComponentActivity(){
 private external fun pageSize(n:Int):Int
 override fun onCreate(state:Bundle?){
  super.onCreate(state);enableEdgeToEdge();System.loadLibrary("shixin")
  val prefs=getSharedPreferences("sample",MODE_PRIVATE)
  if(!prefs.getBoolean("imageDefaultV2",false)){
   val edit=prefs.edit().putBoolean("imageDefaultV2",true)
   if(prefs.getInt("remoteImages",2)==0)edit.putInt("remoteImages",2)
   edit.apply()
  }
  val stores=Accounts(applicationContext)
  val vault=LocalVault.get(applicationContext)
  // Read local cache before the first frame so cold start never flashes the "no mailbox" empty state.
  val initialAccounts=runCatching{stores.load()}.getOrNull()
  setContent { MailWindow {
   val a=colors.accentOnSurface;val muted=colors.onSurfaceVariant
   val toast=LocalShixinToast.current
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
   var page by remember{mutableIntStateOf(0)};var filter by remember{mutableStateOf(MailTab.ALL)}
   val stack=remember{androidx.compose.runtime.snapshots.SnapshotStateList<String>().apply{add("home")}}
   fun push(route:String){if(stack.lastOrNull()!=route)stack.add(route)}
   fun pop(){if(stack.size>1)stack.removeAt(stack.lastIndex)}
   var contactQuery by remember(page){mutableStateOf("")}
   var contactSearching by remember(page){mutableStateOf(false)}
   val contactState=com.itos.coui.search.rememberCouiSearchBarState(contactSearching)
   val contactList=androidx.compose.foundation.lazy.rememberLazyListState()
   var open by remember{mutableLongStateOf(0L)}
   var snapshot by remember { mutableStateOf(InboxSnapshot(initialAccounts ?: emptyList())) }
   var ready by remember { mutableStateOf(initialAccounts != null) }
   val orderMutex = remember { Mutex() }
   val accounts = snapshot.accounts
   var selected by remember{mutableIntStateOf(-1)}
   val scopeSlot=remember(snapshot, selected) { validMailboxScope(accounts, selected) }
   var accountForm by remember { mutableStateOf<AccountFormTarget?>(null) }
   var accountSlot by remember { mutableStateOf<Int?>(null) }
   var providerEdit by remember { mutableStateOf<Engine?>(null) }
   val visible = remember(snapshot, scopeSlot) { accounts.filter { scopeSlot < 0 || it.slot == scopeSlot } }
   val inboxRows = remember(snapshot, scopeSlot) { snapshot.rowsFor(scopeSlot) }
   val rows = remember(snapshot, scopeSlot) { inboxRows.map { it.mail } }
   val unreadCount = remember(snapshot, scopeSlot) { rows.count { it.unread } }
   val user=visible.firstOrNull()?.address.orEmpty()
   val more=visible.any{it.more};val last=visible.minOfOrNull{it.last}?:0L
   fun choose(slot:Int){
       selected=slot;page=0;filter=MailTab.ALL;accountForm=null;open=0L
       while(stack.size>1)stack.removeAt(stack.lastIndex)
   }
   var busy by remember{mutableStateOf(true)};var note by remember{mutableStateOf("")}
   var eager by remember{mutableStateOf(prefs.getBoolean("eager",false))}
   var count by remember { mutableIntStateOf(pageSize(prefs.getInt("count", 50))) }
   var preview by remember{mutableStateOf(prefs.getBoolean("preview",true))}
   var auto by remember{mutableStateOf(prefs.getBoolean("autoRead",true))}
   var autoHideBar by remember{mutableStateOf(prefs.getBoolean("autoHideBar",false))}
   var barVisible by remember{mutableStateOf(true)}
   var predictiveBack by remember{mutableStateOf(prefs.getBoolean("predictiveBack",true))}
   var backPreset by remember{mutableStateOf(prefs.getString("backPreset","chatgpt") ?: "chatgpt")}
   val size=17
   var search by remember{mutableStateOf("")}
   val scope=rememberCoroutineScope();val list=androidx.compose.foundation.lazy.rememberLazyListState()
   val pages=listOf("收件箱","联系人","设置")
   fun job(message:String,done:(String)->Unit={},action:suspend ()->String){
    if(busy)return
    busy=true;note=message
    scope.launch{try{
     val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
         action() to InboxSnapshot(stores.load())
     }
     snapshot = result.second
     ready = true
     note = result.first
     done(result.first)
    }catch(e:kotlinx.coroutines.CancellationException){throw e}
    catch(e:MoveProblem){note=e.hint}
    catch(e:NeedsConsent){note="Gmail 写入权限不足，请在「设置 → 我的邮箱」中重新授权"}
    catch(e:javax.mail.AuthenticationFailedException){note="登录失败，请在「设置 → 我的邮箱」中更新授权码"}
    catch(e:Exception){note="操作失败，请检查网络、授权码或缓存后重试"}finally{busy=false;ready=true}}
   }
   LaunchedEffect(Unit){
    if(initialAccounts!=null){busy=false;ready=true;note=""}
    else{busy=false;job(""){""}}
   }
   var loadingOlder by remember{mutableStateOf(false)}
   fun finishGoogle(token:String?){
    busy=false
    if(token.isNullOrEmpty()){note="未取得 Gmail 授权";return}
    val limit=pageSize(count);val full=eager
    val visit = accountForm
    job("正在读取 Gmail…", done = { if (it.isEmpty() && accountForm === visit) { accountForm = null; if(stack.lastOrNull()=="account-form") pop() } }){
     try{
      val api=GoogleMail(token);val addr=api.address();val all=stores.load()
      val existing=all.find{it.address.equals(addr,true)}
      if(existing!=null&&!existing.oauth)"该账号已用应用密码添加，未更改原账户"
      else{
       val slot=existing?.slot?:(0..all.size).first{i->all.none{it.slot==i}}
       api.sync(stores.db(slot),addr,limit,false,full,0,false);""
      }
     }catch(e:NeedsConsent){"请确认 Gmail 读写授权及测试用户"}catch(e:Exception){"Gmail 读取失败，请检查网络和授权"}
    }
   }
   val google=remember{com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this@MainActivity)}
   val consent=rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()){r->
    if(r.resultCode!=android.app.Activity.RESULT_OK){busy=false;note="授权已取消"}
    else try{finishGoogle(google.getAuthorizationResultFromIntent(requireNotNull(r.data)).accessToken)}catch(e:Exception){busy=false;note="Google 授权失败"}
   }
   fun authorize(addr:String?=null){
    if(busy)return
    busy=true;note="等待 Google 授权…"
    // addr == null means adding a new mailbox: always show the Google account picker
    // instead of letting Play services silently reuse the last consented account.
    val request=googleRequest(addr,selectAccount=addr==null)
    scope.launch{
     try{
      val result=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
       com.google.android.gms.tasks.Tasks.await(google.authorize(request),30,java.util.concurrent.TimeUnit.SECONDS)
      }
      if(result.hasResolution())consent.launch(androidx.activity.result.IntentSenderRequest.Builder(requireNotNull(result.pendingIntent)).build())
      else finishGoogle(result.accessToken)
     }catch(e:java.util.concurrent.TimeoutException){
      busy=false;note="Google 授权超时，请检查网络后重试"
     }catch(e:java.util.concurrent.ExecutionException){
      busy=false
      val status=(e.cause as? com.google.android.gms.common.api.ApiException)?.statusCode
      note=when(status){
       com.google.android.gms.common.api.CommonStatusCodes.DEVELOPER_ERROR->"Google 授权配置无效，请检查 OAuth 客户端与签名"
       else->"Google 授权失败，请检查 Play 服务、网络和测试账号"
      }
     }catch(e:Exception){busy=false;note="授权失败，请检查 Play 服务及测试账号"}
    }
   }
   fun submitAccount(visit:AccountFormTarget, entered:String, password:String, cfg:AccountSettings?=null) {
    if (busy || accountForm !== visit) return
    val address = visit.fixedAddress ?: entered.trim()
    val gmail = address.endsWith("@gmail.com",true)
    val secret = if (gmail) password.filterNot { it.isWhitespace() } else password.trim()
    if (!Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+").matches(address) || secret.isEmpty()) {
        note="请填写有效的邮箱地址及密码或授权码";return
    }
    val target = visit.resolve(accounts,address)
    if (target == null) {
        note=if(visit.isNew) "邮箱已添加，请从「我的邮箱」中更新授权" else "账户已变化，请返回重新选择"
        return
    }
    if (gmail && secret.length != 16) { note="请使用 Google 的 16 位应用专用密码";return }
    val limit=pageSize(count); val full=eager
    job("正在验证邮箱…", done = { result ->
        if(accountForm === visit && (result.isEmpty() || result.startsWith("已保存邮箱，"))) {
            accountForm=null
            if(stack.lastOrNull()=="account-form")pop()
            if(visit.isNew){selected=-1;search=""}
        }
    }) {
        val current=stores.load()
        val checked=visit.resolve(current,address)
        if(checked==null || checked.slot!=target.slot) "账户已变化，请返回重新选择"
        else {
            val db=stores.db(checked.slot)
            val resolved=cfg ?: AccountSettings.defaults(checked.address)
            val meta=db.info()
            meta.put("user",checked.address).put("key",secret).put("oauth",false)
            db.putMeta(meta)
            db.saveAccountSettings(checked.address,resolved,false)
            val auto=resolved.autoCache
            val skipped=receive(db,checked.address,secret,limit,false,auto)
            if(skipped>0) "已保存邮箱，${skipped} 封正文暂不支持" else ""
        }
    }
   }
   fun sync(older:Boolean=false,id:Long=0,mark:Boolean=false){
    val targets=when{
     id>0->accounts.filter{it.slot==(open ushr 32).toInt()}
     older->visible.filter{it.more}
     else->visible
    }
    val limit=pageSize(count);val full=eager
    loadingOlder=older
    job(if(id>0)"下载正文…" else "正在收信…"){stores.fetch(targets,"",limit,older,full,id,mark)}
   }
   fun update(x:Letter){job("同步邮件状态…"){
    val account=accounts.firstOrNull{it.slot==x.slot}?:error("账户不存在")
    val original=account.messages.single { it.uid==x.uid }
    setServerFlags(applicationContext,stores.db(x.slot),account,original,x.unread,x.star)
    stores.db(x.slot).save(x);""
   }}
   var editor by remember { mutableStateOf<EditDraft?>(null) }
   var folderConfirm by remember { mutableStateOf<Pair<FolderAction,List<FolderMessage>>?>(null) }
   var folderBusy by remember { mutableStateOf(false) }
   var folderProgress by remember { mutableStateOf("") }
   var localDrafts by remember { mutableStateOf(emptyList<EditDraft>()) }
   var draftConfirm by remember { mutableStateOf<Pair<List<EditDraft>,List<FolderMessage>>?>(null) }
   LaunchedEffect(filter,editor,page,accounts){
       if(page==0 && filter==MailTab.DRAFTS){
           localDrafts=withContext(Dispatchers.IO){runCatching{accounts.flatMap{vault.drafts(it)}}.getOrDefault(emptyList())}
       }else if(filter!=MailTab.DRAFTS) localDrafts=emptyList()
   }
   var pendingRecipient by remember { mutableStateOf<String?>(null) }
   val feed=rememberFolderFeed(stores,vault,visible,filter,count,page==0 && !busy)
   val folderItem=feed.current
   val folderResults=remember(feed.pages,search){folderResults(feed.pages.values,search)}
   fun backFrom(top:String){
       if(!busy)note=""
       pop()
       when(top){
        "reader"->open=0L
        "folder"->feed.current=null
        "editor"->editor=null
        "account-form"->accountForm=null
        "provider"->providerEdit=null
       }
   }
   BackHandler(page!=0 && stack.size==1){page=0}
   LaunchedEffect(filter,search,scopeSlot){if(page==0 && open==0L) list.scrollToItem(0)}
   val inbox=page==0 && open==0L
   val header=com.itos.coui.topappbar.rememberCouiCollapsingAppBarState(list)
   val contactHeader=com.itos.coui.topappbar.rememberCouiCollapsingAppBarState(contactList)
   val density=androidx.compose.ui.platform.LocalDensity.current
   var searching by remember{mutableStateOf(false)}
   val state=com.itos.coui.search.rememberCouiSearchBarState(searching)
   BackHandler(inbox && (searching||search.isNotEmpty())){searching=false;search=""}
   BackHandler(page==1 && (contactSearching||contactQuery.isNotEmpty())){contactSearching=false;contactQuery=""}
   val groups = remember(inboxRows, filter, search) { filter.inboxFilter?.let { inboxGroups(inboxRows,it,search) }.orEmpty() }
   var selection by remember(inbox,scopeSlot,filter,search){mutableStateOf<Set<Long>?>(null)}
   val selecting=selection!=null
   val chosen=remember(groups,selection){selectedMail(groups,selection.orEmpty())}
   val groupIds=remember(groups,selecting){
    if(selecting)groups.mapValues{(_,items)->items.mapTo(linkedSetOf()){it.mail.identity}} else emptyMap()
   }
   val allIds=remember(groupIds){groupIds.values.flatten().toSet()}
   var tray by remember(inbox,scopeSlot,filter,search,busy,selecting){mutableStateOf<RevealedMail?>(null)}
   var toTrash by remember(inbox,scopeSlot,filter,search){mutableStateOf<List<Letter>>(emptyList())}
   var remoteSelection by remember(inbox,scopeSlot,filter,search){mutableStateOf<Set<String>?>(null)}
   val remoteSelecting=filter.remote && remoteSelection!=null
   val chosenRemote=remember(folderResults,remoteSelection){folderResults.filter{it.key in remoteSelection.orEmpty()}}
   val chosenLocal=remember(localDrafts,remoteSelection){localDrafts.filter{localDraftKey(it) in remoteSelection.orEmpty()}}
   val remoteAllKeys=remember(folderResults,localDrafts,filter){
       linkedSetOf<String>().apply{
           addAll(folderResults.map{it.key})
           if(filter==MailTab.DRAFTS) addAll(localDrafts.map{localDraftKey(it)})
       }
   }
   var folderTray by remember(inbox,scopeSlot,filter,search,busy,remoteSelecting){mutableStateOf<RevealedMail?>(null)}
   var processed by remember{mutableIntStateOf(0)}
   LaunchedEffect(list){snapshotFlow{list.isScrollInProgress}.collect{if(it)tray=null}}
   BackHandler(inbox && (selecting || tray!=null)){
    if(!busy){tray=null;selection=null;note=""}
   }
   BackHandler(inbox && (remoteSelecting || folderTray!=null)){
    if(!folderBusy){folderTray=null;remoteSelection=null;note=""}
   }
   fun batch(mails:List<Letter>,action:BatchAction){
    if(busy || mails.isEmpty())return
    tray=null;processed=0;loadingOlder=false
    val multi=selecting
    var failed=emptySet<Long>()
    job("正在同步邮件…",done={if(multi)selection=failed.takeIf{it.isNotEmpty()}}){
     val context=kotlin.coroutines.coroutineContext
     val result=runMailBatch(applicationContext,stores,accounts,mails,action){n->
      context.ensureActive()
      processed=n
     }
     failed=result.failed
     when {
      failed.isNotEmpty()->"${failed.size} 封未完成。${result.reason}"
      action==BatchAction.TRASH->"已将 ${mails.size} 封邮件移入回收站"
      else->""
     }
    }
   }
   if(toTrash.isNotEmpty()){
    val targets=toTrash
    val owners=accounts.filter{account->targets.any{it.slot==account.slot}}
    val ownerText=if(owners.size==1)owners.first().address else "涉及 ${owners.size} 个邮箱账户"
    val subject=if(targets.size==1)oneLine(targets.first().title).take(80)+"\n" else ""
    Confirm("将 ${targets.size} 封邮件移入回收站？", "$ownerText\n${subject}邮件将按邮箱服务商的保留期限自动清理。", "移入回收站",{toTrash=emptyList()}){
     toTrash=emptyList();batch(targets,BatchAction.TRASH)
    }
   }
   val recipient=pendingRecipient
   MailChoices(recipient!=null, "选择发件邮箱", accounts.map { it.address }, null, { pendingRecipient=null }) { index ->
       if(!busy && recipient!=null) accounts.getOrNull(index)?.let { editor=EditDraft(it,Draft(to=recipient));push("editor") }
   }
   fun manageMailboxes(){
       if(!busy)note=""
       push("mailboxes")
   }
   fun write(to:String=""){
       if(busy)return
       when {
           accounts.isEmpty()->{accountForm=AccountFormTarget();push("account-form")}
           accounts.size==1->{editor=EditDraft(accounts.first(),Draft(to=to));push("editor")}
           else->pendingRecipient=to
       }
   }
   fun openMail(x:Letter){
       note=""
       open=x.identity
       val mark = auto && x.unread
       val oldImages = needsMailLayout(x.html)
       if (x.body == null || oldImages) {
           sync(id = x.uid, mark = mark)
       } else if (mark) update(x.copy(unread = false))
       push("reader")
   }
   fun runFolderActionNow(items:List<FolderMessage>, action:FolderAction){
       if(folderBusy || items.isEmpty())return
       val server=when(action){
           FolderAction.READ->FolderServerAction.READ
           FolderAction.UNREAD->FolderServerAction.UNREAD
           FolderAction.STAR->FolderServerAction.STAR
           FolderAction.UNSTAR->FolderServerAction.UNSTAR
           FolderAction.TRASH->FolderServerAction.TRASH
           FolderAction.DELETE->FolderServerAction.DELETE
           FolderAction.RESTORE->FolderServerAction.RESTORE
           FolderAction.UNSPAM->FolderServerAction.UNSPAM
       }
       folderBusy=true;folderProgress="正在处理 ${items.size} 封邮件…"
       scope.launch {
           try{
               val result=withContext(Dispatchers.IO){runFolderServerAction(applicationContext,stores,accounts,filter,items,server){}}
               val okKeys=items.map{it.key}.toSet()-result.failed
               feed.applyAction(okKeys,action)
               if(okKeys.isNotEmpty()) withContext(Dispatchers.IO){
                   visible.forEach{ acc-> feed.pages[acc.slot]?.let{ page-> saveFolderCache(vault,acc,filter,count,page) } }
               }
               if(result.failed.isNotEmpty()){
                   note=result.reason.ifBlank{"部分邮件操作失败，请刷新后重试"}
                   remoteSelection=result.failed
               }else{
                   note=when(action){
                       FolderAction.RESTORE->"已还原到收件箱"
                       FolderAction.UNSPAM->"已移回收件箱"
                       else->""
                   };remoteSelection=null
               }
           }catch(e:CancellationException){throw e}
           catch(e:Exception){note=e.folderHint()}
           finally{folderBusy=false;folderProgress=""}
       }
   }
   fun deleteLocalDrafts(entries:List<EditDraft>, remotes:List<FolderMessage> = emptyList()){
       if(entries.isEmpty()){
           if(remotes.isNotEmpty()) runFolderActionNow(remotes,FolderAction.DELETE)
           return
       }
       folderBusy=true;folderProgress="正在删除草稿…"
       scope.launch {
           try{
               withContext(Dispatchers.IO){ entries.forEach{ vault.dropDraft(it.account,it.draft) } }
               val gone=entries.map{localDraftKey(it)}.toSet()
               localDrafts=localDrafts.filterNot{localDraftKey(it) in gone}
               remoteSelection=remoteSelection?.minus(gone)?.takeIf{it.isNotEmpty()}
               note=""
           }catch(e:CancellationException){throw e}
           catch(e:Exception){note="删除草稿失败，请重试"}
           finally{folderBusy=false;folderProgress=""}
           if(remotes.isNotEmpty()) runFolderActionNow(remotes,FolderAction.DELETE)
       }
   }
   fun requestFolderAction(items:List<FolderMessage>, action:FolderAction){
       if(folderBusy || (items.isEmpty() && !(filter==MailTab.DRAFTS && chosenLocal.isNotEmpty())))return
       if(filter==MailTab.DRAFTS && action==FolderAction.DELETE){
           draftConfirm=chosenLocal to items;return
       }
       if(items.isEmpty())return
       if(action==FolderAction.TRASH || action==FolderAction.DELETE) folderConfirm=action to items
       else runFolderActionNow(items,action)
   }
   val render: @Composable (String)->Unit = { route ->
     when(route){
      "home" -> {
       val rootScroll=rememberScrollState()
       val barScroll=rememberBottomBarScroll(autoHideBar,{barVisible=false},{barVisible=true})
       val barOffset=bottomBarOffset(barVisible)
       LaunchedEffect(page,filter,selecting,remoteSelecting){barVisible=true}
       val behavior=key(page){com.itos.coui.topappbar.CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(rootScroll)}
       val ime = if (page == 1) Modifier.windowInsetsPadding(rememberCouiImeInsets()) else Modifier.imePadding()
       com.itos.coui.layout.Scaffold(modifier=when(page){
        1->Modifier.nestedScroll(contactHeader.nestedScrollConnection)
        2->Modifier.nestedScroll(behavior.nestedScrollConnection)
        else->Modifier
       }.then(Modifier.nestedScroll(barScroll)),
        topBar={if(inbox && (selecting || remoteSelecting)){
         SelectionBar(
            if(remoteSelecting) remoteSelection.orEmpty().size else chosen.size,
            if(remoteSelecting) remoteAllKeys.isNotEmpty() && remoteSelection.orEmpty().containsAll(remoteAllKeys)
            else allIds.isNotEmpty() && chosen.size==allIds.size,
            if(remoteSelecting) folderBusy else busy,
            close={if(remoteSelecting){remoteSelection=null;folderTray=null}else{selection=null};note=""},
            toggleAll={if(remoteSelecting){
                remoteSelection=if(remoteSelection.orEmpty().containsAll(remoteAllKeys)) emptySet() else remoteAllKeys
            }else selection=if(chosen.size==allIds.size)emptySet() else allIds})
        }else if(inbox){
         com.itos.coui.topappbar.CollapsingTopAppBar(state=header,searchState=state,title="收件箱"){
          com.itos.coui.search.SearchBar(state=state,query=search,onQueryChange={search=it},onExpandedChange={searching=it;if(!it)search=""},placeholder=if(filter.remote)"搜索已加载的邮件" else "搜索本地邮件",cancelText="取消",clearDescription="清空",shadowProgress=header.collapsedFraction)
         }
        }else if(page==1){
         com.itos.coui.topappbar.CollapsingTopAppBar(state=contactHeader,searchState=contactState,title="联系人"){
          com.itos.coui.search.SearchBar(state=contactState,query=contactQuery,onQueryChange={contactQuery=it},onExpandedChange={contactSearching=it;if(!it)contactQuery=""},placeholder="搜索姓名或邮箱",cancelText="取消",clearDescription="清空",shadowProgress=contactHeader.collapsedFraction,enabled=!busy)
         }
        }else{
         com.itos.coui.topappbar.LargeTopAppBar(
          title = { BasicText(pages[page], style = com.itos.coui.theme.LocalCouiTextStyle.current, maxLines = 1, overflow = TextOverflow.Ellipsis) },
          scrollBehavior = behavior
         )
        }},bottomBar={
         if(inbox && selecting){
          BatchBar(chosen,busy,if(busy)"正在处理 $processed / ${chosen.size}" else note,modifier=Modifier.offset{barOffset}){act->
           if(act==BatchAction.TRASH)toTrash=chosen else batch(chosen,act)
          }
         }else if(inbox && remoteSelecting){
          FolderBatchBar(filter,chosenRemote,folderBusy,folderProgress,true,modifier=Modifier.offset{barOffset},
             hasItems=chosenRemote.isNotEmpty() || chosenLocal.isNotEmpty()){act->requestFolderAction(chosenRemote,act)}
         }else{
          if(android.os.Build.VERSION.SDK_INT>=34){
           val items=remember{pages.mapIndexed{i,name->com.itos.coui.navigation.CouiNavigationItem(name,navIcon(i))}}
           com.itos.coui.navigation.NavigationBar(modifier=Modifier.offset{barOffset},items=items,selectedIndex=page,selectedColor=a,onSelection={page=it},leftAction=CouiNavigationBarAction(icon=remember{composeIcon()},contentDescription=if(user.isEmpty())"添加邮箱" else "写信",visible=inbox && !searching && !busy,onClick={if(!busy && inbox)write()},style=CouiNavigationBarDefaults.coloredActionStyle()))
          }else Row(Modifier.offset{barOffset}.fillMaxWidth().background(colors.card).navigationBarsPadding(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
           if(inbox && !searching && !busy)Box(Modifier.size(46.dp).pill(a).clickable{write()},contentAlignment=Alignment.Center){
            com.itos.coui.icon.Icon(Modifier.size(24.dp),imageVector=remember{composeIcon()},contentDescription=if(user.isEmpty())"添加邮箱" else "写信",tint=colors.background)
           }
           pages.forEachIndexed{i,s->T(s,14,page==i,if(page==i)a else muted,Modifier.clickable{page=i}.padding(14.dp))}
          }
         }
        }){pad->
        val inset=remember(header,pad,density){header.contentPadding(pad,density)}
        val contactInset=remember(contactHeader,pad,density){contactHeader.contentPadding(pad,density)}
        Column(Modifier.fillMaxSize().consumeWindowInsets(pad).then(ime)){
         when(page){
          0->{
           val mailboxInfo = remember(scopeSlot, visible, unreadCount, last) {
               if (visible.isEmpty()) "" else {
                   val updated = if (last > 0L) "上次刷新 ${stamp(last)}" else "仅手动收信"
                   "$unreadCount 封未读 · $updated"
               }
           }
           val headline = when {
               note.isNotEmpty() && (!busy || loadingOlder) -> note
               filter.remote -> if(visible.isEmpty()) "" else if(feed.loading) "正在读取${filter.heading}…" else "已加载 ${folderResults.size} 封"
               else -> mailboxInfo
           }
           val pulling=if(filter.remote)feed.loading && !feed.older && feed.request>0 else busy && note=="正在收信…" && !loadingOlder
           val pullState=androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
           val canPull=remember(list,header,busy,searching,user,selecting,feed){
            { !selecting && !busy && !feed.loading && !searching && user.isNotEmpty() && !list.canScrollBackward &&
              list.firstVisibleItemIndex==0 && list.firstVisibleItemScrollOffset==0 &&
              header.collapsedFraction==0f && kotlin.math.abs(header.contentTranslationY)<0.5f }
           }
           val currentGate=androidx.compose.runtime.rememberUpdatedState(canPull)
           val refreshGate=remember {
            object:androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
             override fun onPostScroll(consumed:androidx.compose.ui.geometry.Offset,available:androidx.compose.ui.geometry.Offset,source:androidx.compose.ui.input.nestedscroll.NestedScrollSource):androidx.compose.ui.geometry.Offset {
              if(available.y>0f && source==androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput && !currentGate.value())
               return androidx.compose.ui.geometry.Offset(0f,available.y)
              return androidx.compose.ui.geometry.Offset.Zero
             }
            }
           }
           androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            state=pullState,indicator={},isRefreshing=pulling,
            onRefresh={if(canPull()){if(filter.remote)feed.reload() else sync()}},modifier=Modifier.fillMaxSize()
           ){
            androidx.compose.foundation.lazy.LazyColumn(
                state = list,
                modifier = Modifier.nestedScroll(refreshGate).then(if(selecting)Modifier else Modifier.nestedScroll(header.nestedScrollConnection))
                    .fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = if(selecting)pad else inset
            ) {
                item(key = "inbox-header", contentType = "header") {
                    if(selecting){
                        T("当前结果共 ${allIds.size} 封 · 仅含已加载邮件",13,c=muted,m=Modifier.padding(8.dp))
                    }else{
                    if(headline.isNotEmpty())T(headline,13,c=muted,m=Modifier.fillMaxWidth().padding(8.dp),lines=2)
                    MailTabStrip(accounts,scopeSlot,filter,!busy,onScope={ target ->
                        if(!busy){
                            selected=target;filter=MailTab.ALL;tray=null
                            if(!searching)note=""
                        }
                    }){ next ->
                        if(next!=filter && !busy){filter=next;tray=null;note=""}
                    }
                    InboxRefresh(pullState, pulling, canPull)
                    }
                }
                if(filter.remote){
                    folderItems(feed,folderResults,filter,search,visible,vault,!busy && !folderBusy,
                        remoteSelection,preview,folderTray,localDrafts,
                        reveal={folderTray=it},
                        onToggle={item-> if(!folderBusy){folderTray=null;note="";
                            val cur=remoteSelection
                            remoteSelection=if(cur==null) setOf(item.key) else if(item.key in cur) cur-item.key else cur+item.key
                        }},
                        onLocalToggle={entry-> if(!folderBusy){folderTray=null;note="";
                            val key=localDraftKey(entry);val cur=remoteSelection
                            remoteSelection=if(cur==null) setOf(key) else if(key in cur) cur-key else cur+key
                        }},
                        onLocalDelete={entry->folderTray=null;draftConfirm=listOf(entry) to emptyList()},
                        onAction={item,act->folderTray=null;requestFolderAction(listOf(item),act)},
                        openItem={item->feed.current=item;push("folder")}){editor=it;push("editor")}
                }else{
                if (groups.isEmpty() && ready) item(key = "inbox-empty", contentType = "empty") {
                    T(if (user.isEmpty()) "请到「设置 → 我的邮箱」添加邮箱。" else "暂无匹配的本地邮件",
                        15, c = muted, m = Modifier.padding(18.dp))
                }
                groups.forEach { (title, itemsInDay) ->
                    item(key = "day:$title", contentType = "day") {
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            T(title,14,true,muted,Modifier.weight(1f).padding(10.dp))
                            if(selecting){
                                val ids=groupIds.getValue(title)
                                T(if(selection.orEmpty().containsAll(ids))"取消本组" else "全选本组",13,c=a,
                                    m=Modifier.clickable(enabled=!busy){selection=selection.orEmpty().toggleGroup(ids)}.padding(12.dp))
                            }
                        }
                    }
                    items(count = itemsInDay.size, key = { itemsInDay[it].mail.identity }, contentType = { "mail" }) { i ->
                        val row = itemsInDay[i]
                        val x = row.mail
                        val surface = when {
                            itemsInDay.size == 1 -> Modifier.clip(InboxSingle)
                            i == 0 -> Modifier.clip(InboxFirst)
                            i == itemsInDay.lastIndex -> Modifier.clip(InboxLast)
                            else -> Modifier
                        }
                        if (i > 0) Divider(modifier = Modifier.background(colors.card), startIndent = 16.dp, endIndent = 16.dp)
                        SwipeMailRow(surface,x,!busy,selecting,x.identity in selection.orEmpty(),tray,
                            reveal={tray=it},toggle={
                                if(!busy){
                                    tray=null;note=""
                                    selection=selection.orEmpty().toggleMail(x.identity)
                                }
                            },star={tray=null;batch(listOf(x),if(x.star)BatchAction.UNSTAR else BatchAction.STAR)},
                            trash={tray=null;toTrash=listOf(x)},
                            toggleRead={if(!busy){tray=null;update(x.copy(unread=!x.unread))}},open={openMail(x)}) { InboxSummary(row, title == "更早", preview) }
                    }
                }
                if (more && !selecting) item(key = "inbox-more", contentType = "more") {
                    Action("加载更早邮件", !busy) { sync(older = true) }
                }
                }
                item(key = "inbox-end", contentType = "spacer") { Spacer(Modifier.height(16.dp)) }
            }
           }
          }
          1->{
           ContactsPage(accounts,scopeSlot,!busy,contactList,contactInset,contactQuery,
               manageMailboxes={manageMailboxes()},compose={address->write(address)})
          }
          else->{
           val sectionPad=remember(behavior.state,pad,density){behavior.state.contentPadding(pad,density)}
           Column(Modifier.fillMaxSize().couiVerticalScroll(rootScroll).padding(sectionPad).padding(bottom = CouiPageDefaults.groupSpacing)){
            if(note.isNotEmpty())T(note,14,c=muted,m=Modifier.padding(horizontal=24.dp,vertical=8.dp),lines=3)
            Group {
             Item(onClick={manageMailboxes()},trailing={
              if(accounts.isNotEmpty())Text(text="${accounts.size} 个邮箱",kind=CouiTextKind.ItemValue,color=muted)
              PreferenceArrow()
             }){Text(text="我的邮箱",kind=CouiTextKind.ItemTitle)}
            }
            Group(title="收信与缓存"){
             PageLimit(count, !busy) { value ->
                 count = value
                 prefs.edit().putInt("count", value).apply()
             }
             Divider()
             var imageMode by remember{mutableIntStateOf(prefs.getInt("remoteImages",2))}
             ImagePreference(imageMode){imageMode=it;prefs.edit().putInt("remoteImages",it).apply()}
             Divider()
             Setting("显示邮件摘要",preview){preview=it;prefs.edit().putBoolean("preview",it).apply()}
             Divider()
             Setting("打开邮件时标为已读",auto){auto=it;prefs.edit().putBoolean("autoRead",it).apply()}
             Divider()
             Setting("自动隐藏底栏",autoHideBar,"上滑浏览时隐藏底栏，下滑时重新显示"){autoHideBar=it;prefs.edit().putBoolean("autoHideBar",it).apply();if(!it)barVisible=true}
            }
            Group(title="翻译"){Item(onClick={push("translation")},trailing={PreferenceArrow()}){Text(text="邮件翻译",kind=CouiTextKind.ItemTitle)}}
            Group(title="外观"){Item(onClick={push("appearance")},trailing={PreferenceArrow()}){Text(text="外观",kind=CouiTextKind.ItemTitle)}}
           }
          }
         }
        }
       }
      }
      "mailboxes" -> {
       DetailPage("我的邮箱", onBack={if(!busy){note="";pop()}}) {
        if(note.isNotEmpty())T(note,14,c=muted,m=Modifier.padding(horizontal=24.dp,vertical=8.dp),lines=3)
        AccountList(accounts,scopeSlot,!busy,
            onOpen={slot->if(!busy){note="";accountSlot=slot;push("account-settings")}},
            add={if(!busy){note="";accountForm=AccountFormTarget();push("account-form")}},
            onReorder={ordered->if(!busy) scope.launch {
                orderMutex.withLock {
                    try {
                        val next=withContext(Dispatchers.IO){InboxSnapshot(stores.reorder(ordered))}
                        snapshot=next
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){note="排序保存失败，请重试"}
                }
            }})
       }
      }
      "account-settings" -> {
       val slot=accountSlot
       val acc=accounts.firstOrNull{it.slot==slot}
       if(acc==null){LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="account-settings")backFrom("account-settings")}}
       else DetailPage("账号设置", onBack={if(!busy){note="";backFrom("account-settings")}}) {
        AccountSettingsPage(acc,busy,note,
            onUpdate={cfg-> if(!busy) scope.launch{
                try{
                    val next=withContext(Dispatchers.IO){stores.db(acc.slot).saveAccountSettings(acc.address,cfg,acc.oauth);InboxSnapshot(stores.load())}
                    snapshot=next
                }catch(e:Exception){note="保存失败，请重试"}
            }},
            onOpenManual={if(!busy){note="";push("manual-config")}},
            onDelete={if(!busy)job("删除中…",done={if(it.isEmpty() && scopeSlot==acc.slot){selected=-1;search=""}}){
                check(stores.load().matchingAccount(acc)!=null)
                vault.removeAccount(acc.owner);RenderMemoryCache.shared.removeOwner(acc.owner);stores.db(acc.slot).wipe();""
            }})
       }
      }
      "manual-config" -> {
       val slot=accountSlot
       val acc=accounts.firstOrNull{it.slot==slot}
       if(acc==null){LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="manual-config")backFrom("manual-config")}}
       else DetailPage("手动配置", onBack={if(!busy){note="";backFrom("manual-config")}}, ime=true) {
        ManualConfigPage(acc,busy,note){password,cfg->
            if(!busy){
                val meta=stores.db(acc.slot).info()
                val stored=meta.optString("key")
                val secret=if(password.isNotEmpty()) password else stored
                job("正在验证…", done={ if(it=="已保存配置"){ note=""; if(stack.lastOrNull()=="manual-config") pop() } }){
                    testAccountSettings(acc.address,secret,cfg,checkSmtp=!acc.oauth)
                    val db=stores.db(acc.slot)
                    if(!acc.oauth && password.isNotEmpty()){
                        val m=db.info();m.put("key",password);db.putMeta(m)
                    }
                    db.saveAccountSettings(acc.address,cfg,acc.oauth)
                    "已保存配置"
                }
            }
        }
       }
      }
      "account-form" -> {
       val visit=accountForm
       if(visit==null){LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="account-form")backFrom("account-form")}}
       else DetailPage(visit.title, onBack={if(!busy){note="";backFrom("account-form")}}, ime=true) {
        if(note.isNotEmpty())T(note,14,c=muted,m=Modifier.padding(horizontal=24.dp,vertical=8.dp),lines=3)
        AccountSetup(visit,busy,note,google={authorize()},submit={addr,secret,c -> submitAccount(visit,addr,secret,c)})
       }
      }
      "appearance" -> {
       DetailPage("外观", onBack={backFrom("appearance")}) {
        AppearancePage(predictiveBack,backPreset,{ value-> predictiveBack=value;prefs.edit().putBoolean("predictiveBack",value).apply() },
            { value-> backPreset=value;prefs.edit().putString("backPreset",value).apply() })
       }
      }
      "translation" -> {
       DetailPage("邮件翻译", onBack={backFrom("translation")}) {
        TranslationSettings(vault, onOpenProvider={e->providerEdit=e;push("provider")})
       }
      }
      "provider" -> {
       DetailPage("供应商配置", onBack={backFrom("provider")}, ime=true) {
        ProviderEditor(vault,providerEdit,onChanged={},onBack={backFrom("provider")})
       }
      }
      "folder" -> {
       val item=feed.current
       val owner=if(item==null)null else visible.firstOrNull{it.slot==item.mail.slot}
       if(item==null||owner==null){LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="folder")backFrom("folder")}}
       else com.itos.coui.layout.Scaffold(
        topBar={com.itos.coui.topappbar.TopAppBar(title={T(filter.heading,17,true)},navigationIcon={RoundBack{backFrom("folder")}})}
       ){pad->FolderDetail(stores,owner,filter,item,size,pad)}
      }
      "reader" -> {
       val mailList=remember(snapshot){snapshot.rowsFor(-1).map{it.mail}}
       val latestMailList=rememberUpdatedState(mailList)
       val startIndex=mailList.indexOfFirst{it.identity==open}
       if(open==0L || startIndex<0){LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="reader")backFrom("reader")}}
       else {
        val pagerState=rememberPagerState(initialPage=startIndex,pageCount={latestMailList.value.size})
        val translatingIds=remember{mutableStateListOf<Long>()}
        var readerTranslationEngine by remember{mutableStateOf<String?>(null)}
        LaunchedEffect(Unit){
            readerTranslationEngine=withContext(Dispatchers.IO){
                runCatching{readReaderTranslationEngine(vault)}.getOrNull()
            }
        }
        // A previously opened pager page is not authorization to start a new request.
        // Clear Google mode only when leaving the reader or settling on a different mail;
        // an unsettled drag/scroll jitter must not cancel or clear the current translation.
        val settledIdentity=mailList.getOrNull(pagerState.settledPage)?.identity
        LaunchedEffect(pagerState.settledPage,settledIdentity,stack.lastOrNull(),readerTranslationEngine){
            val drop=googleTranslatingIdsToClear(stack.lastOrNull(),readerTranslationEngine,settledIdentity,translatingIds)
            drop.forEach{translatingIds.remove(it)}
        }
        var translationLanguage by remember{mutableStateOf("简体中文")}
        var languagePicker by remember{mutableStateOf(false)}
        LaunchedEffect(Unit){
            val saved=withContext(Dispatchers.IO){runCatching{vault.read("app",LocalVault.SETTINGS,TRANSLATION_LANGUAGE_KEY)}.getOrNull()}
            if(saved!=null && saved in TRANSLATION_LANGUAGES)translationLanguage=saved
        }
        LaunchedEffect(pagerState){
            snapshotFlow{pagerState.settledPage}.collect{ page->
                val target=latestMailList.value.getOrNull(page) ?: return@collect
                if(open!=target.identity)open=target.identity
                val old=needsMailLayout(target.html)
                if(target.body==null || old){ if(!busy)sync(id=target.uid,mark=auto && target.unread) }
                else if(auto && target.unread)update(target.copy(unread=false))
            }
        }
        val current=mailList.getOrNull(pagerState.currentPage) ?: mailList.getOrNull(startIndex) ?: mailList.first()
        val acc=accounts.firstOrNull{it.slot==current.slot}
        if(acc==null){LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="reader")backFrom("reader")}}
        else {
         val translating=current.identity in translatingIds
         val labels=listOf("转发",if(current.star)"取消收藏" else "收藏","删除",if(translating)"原文" else "翻译")
         val icons=remember(current.star,translating){listOf(readerForwardIcon,readerIcon(1,current.star),readerTrashIcon,readerIcon(2,false))}
         val itemEnabled:(Int)->Boolean={ i->!busy && (current.body!=null||i==1||i==2) }
         val runAction:(Int)->Unit={i->when(i){
          0->if(current.body!=null){editor=EditDraft(acc,respond(current,true));push("editor")} else note="请先下载正文"
          1->update(current.copy(star=!current.star))
          2->if(!busy)toTrash=listOf(current)
          3->if(!busy){if(current.identity in translatingIds)translatingIds.remove(current.identity) else translatingIds.add(current.identity)}
         }}
         val readerBarScroll=rememberBottomBarScroll(autoHideBar,{barVisible=false},{barVisible=true})
         val readerBarOffset=bottomBarOffset(barVisible)
         LaunchedEffect(current.identity,translating){barVisible=true}
         com.itos.coui.layout.Scaffold(
          modifier=Modifier.nestedScroll(readerBarScroll),
          topBar={com.itos.coui.topappbar.TopAppBar(title={
           if(translating && (readerTranslationEngine=="ai" || readerTranslationEngine=="google"))Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
            Row(Modifier.clip(RoundedCornerShape(18.dp)).clickable{languagePicker=true}.padding(horizontal=10.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
             T(translationLanguage,15,true,lines=1)
             com.itos.coui.icon.Icon(Modifier.size(16.dp),detailChevron,contentDescription="切换翻译语言",tint=colors.onSurfaceVariant)
            }
           }
          },
           colors=com.itos.coui.topappbar.CouiTopAppBarDefaults.colors(backgroundColor=Color.Transparent),
           navigationIcon={RoundBack{backFrom("reader")}},
           actions={TopIconAction(readerPencilIcon,"回复",!busy && current.body!=null){editor=EditDraft(acc,respond(current,false));push("editor")}})},
          bottomBar={
           Row(Modifier.offset{readerBarOffset}.fillMaxWidth().navigationBarsPadding().padding(10.dp),horizontalArrangement=Arrangement.Center){
            if(android.os.Build.VERSION.SDK_INT>=34){
             com.itos.coui.floatingtoolbar.FloatingToolbar(items=labels.mapIndexed{i,s->com.itos.coui.floatingtoolbar.CouiFloatingToolbarItem(i,s,icons[i],itemEnabled(i))},onItemClick={ i->if(itemEnabled(i))runAction(i) })
            }else labels.forEachIndexed{i,s->Action(s,itemEnabled(i)){runAction(i)}}
           }
          }
         ){pad->
          // Pre-compose adjacent pages so their WebViews finish layout before the swipe reaches them.
          HorizontalPager(state=pagerState,modifier=Modifier.fillMaxSize(),pageSpacing=12.dp,beyondViewportPageCount=1){ page->
           val mail=latestMailList.value.getOrNull(page)
           val pageAcc=if(mail==null)null else accounts.firstOrNull{it.slot==mail.slot}
           if(mail!=null && pageAcc!=null){
            val readerScroll=key(mail.identity){rememberScrollState()}
            var details by remember(mail.identity){mutableStateOf(false)}
            val pageTranslating=mail.identity in translatingIds
            val googleActive=pageTranslating && readerTranslationEngine=="google"
            val aiActive=pageTranslating && readerTranslationEngine=="ai"
            val googlePageActive=googleReaderPageActive(stack.lastOrNull(),pagerState.settledPage,page)
            val googleState=remember(pageAcc.owner,mail.identity,mail.messageId,mail.title,mail.body,mail.html,translationLanguage){GoogleReaderState()}
            val aiState=remember(pageAcc.owner,mail.identity,mail.messageId,mail.title,mail.body,mail.html,translationLanguage){AiReaderState()}
            Column(Modifier.fillMaxSize().verticalScroll(readerScroll).padding(start=12.dp,end=12.dp,top=pad.calculateTopPadding()+8.dp,bottom=pad.calculateBottomPadding()+16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
             T(if(googleActive)googleDisplaySubject(mail.title,googleState.plan,googleState.result) else mail.title,22,true,m=Modifier.animateContentSize(),lines=10)
             Row(verticalAlignment=Alignment.CenterVertically){
              T(senderLabel(mail.from),16,true,a,Modifier.weight(1f))
              T(stamp(mail.time),12,c=muted)
              ReaderDetailsToggle(details) { details=!details }
             }
             if(details) ReaderAddresses(mail.from,pageAcc.address)
             val code=remember(mail.identity,mail.title,mail.body){verificationCode(mail.title,mail.body)}
             if(code!=null)VerifyCodeCard(code,!busy){
              if(copyVerifyCode(this@MainActivity,code)){
               if(note=="验证码已复制" || note=="复制失败，请长按正文手动选择")note=""
               toast.show("已复制到剪贴板")
              }else note="复制失败，请长按正文手动选择"
             }
             if(note.isNotEmpty())T(note,14,c=muted,lines=3)
             val googleBarVisible=(googleActive || aiActive) && googlePageActive
             val liveGoogleStatus=if(googleBarVisible){
                 if(aiActive)aiStatusModel(aiState.running,aiState.complete,aiState.completed,aiState.total,aiState.localError,aiState.requested,aiState.skipped,translationLanguage)
                 else googleStatusModel(googleState.running,googleState.result,googleState.localError,googleState.requested,googleState.consent)
             }else null
             var frozenGoogleStatus by remember(mail.identity){mutableStateOf<GoogleStatusModel?>(null) }
             SideEffect { if(liveGoogleStatus!=null)frozenGoogleStatus=liveGoogleStatus }
             AnimatedVisibility(
                 visible=googleBarVisible,
                 enter=expandVertically(animationSpec=tween(220))+fadeIn(tween(180)),
                 exit=shrinkVertically(animationSpec=tween(180))+fadeOut(tween(120))
             ){
                 val statusModel=liveGoogleStatus ?: frozenGoogleStatus
                 if(statusModel!=null)GoogleTranslationStatusBar(statusModel){ phase->
                     if(aiActive){
                         when(phase){
                             GoogleStatusPhase.TRANSLATING->aiState.onCancel?.invoke()
                             GoogleStatusPhase.COMPLETE->aiState.onOriginal?.invoke()
                             GoogleStatusPhase.FAILED,GoogleStatusPhase.PAUSED->aiState.onRetry?.invoke()
                         }
                     }else{
                         when(phase){
                             GoogleStatusPhase.TRANSLATING->googleState.onCancel?.invoke()
                             GoogleStatusPhase.COMPLETE->googleState.onOriginal?.invoke()
                             GoogleStatusPhase.FAILED,GoogleStatusPhase.PAUSED->googleState.onRetry?.invoke()
                         }
                     }
                 }
             }
             val markup=mail.html
             val downloading=busy && note=="下载正文…"
             if(mail.body==null){
              if(downloading)T("正在下载正文…",14,c=muted) else Action("下载正文",!busy){sync(id=mail.uid)}
             }else if(needsMailLayout(markup) && downloading){
              T("正在更新排版…",14,c=muted)
             }else{
              // Engine loading, Google and AI modes share this HtmlReader call site, so resolving
              // the engine or receiving translation chunks never disposes or recreates the WebView.
              val aiPlainMode=aiActive && aiState.plan!=null && !aiState.plan!!.rich
              if(!markup.isNullOrBlank() && !aiPlainMode)HtmlReader(markup,size,pageAcc.owner,vault,
                  if(googleActive)googleState.plan else null,
                  if(googleActive)googleState.result else null,
                  aiPlan=if(aiActive)aiState.plan else null,
                  aiValues=if(aiActive)aiState.values else null,
                  aiComplete=aiActive && aiState.complete,
                  aiFailed=aiActive && aiState.localError.isNotEmpty(),
                  fallbackContent=mail.body,
                  onRedownload={sync(id=mail.uid)}){ }
              else androidx.compose.foundation.text.selection.SelectionContainer{T(when{
                  googleActive->googleDisplayPlain(mail.body,googleState.plan,googleState.result)
                  aiActive->aiDisplayPlain(mail.body,aiState.plan,aiState.values)
                  else->mail.body
              },size,lines=Int.MAX_VALUE)}
              if(googleActive)GoogleReaderTranslation(vault,stores.db(pageAcc.slot),pageAcc,mail,
                  active=googlePageActive,
                  onOriginal={translatingIds.remove(mail.identity)},state=googleState,
                  languageCode=googleLanguageCode(translationLanguage))
              if(aiActive)AiReaderTranslation(vault,pageAcc,mail,
                  active=googlePageActive,
                  onOriginal={translatingIds.remove(mail.identity)},state=aiState,
                  language=translationLanguage)
             }
             IncomingFiles(pageAcc,mail,stores,!busy && page==pagerState.settledPage)
            }
           }
          }
         }
         MailChoices(languagePicker && (readerTranslationEngine=="ai" || readerTranslationEngine=="google"),"翻译语言",TRANSLATION_LANGUAGES,TRANSLATION_LANGUAGES.indexOf(translationLanguage),{languagePicker=false}){ idx->
          val picked=TRANSLATION_LANGUAGES[idx]
          translationLanguage=picked;languagePicker=false
          scope.launch(Dispatchers.IO){runCatching{vault.write("app",LocalVault.SETTINGS,TRANSLATION_LANGUAGE_KEY,picked)}}
         }
        }
       }
      }
      "editor" -> {
       val draft=editor
       if(draft==null){LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="editor")backFrom("editor")}}
       else Box(Modifier.fillMaxSize().background(colors.background)){
        key(draft.draft.id){MailEditor(this@MainActivity,draft,stores,vault){warning->editor=null;note=warning;if(stack.lastOrNull()=="editor")pop()}}
       }
      }
     }
   }
   val navDecorator=androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator<String>()
   val navEntries=androidx.navigation3.runtime.rememberDecoratedNavEntries(
       entries=stack.map{route->androidx.navigation3.runtime.NavEntry(route){render(route)}},
       entryDecorators=listOf(navDecorator)
   )
   com.itos.coui.navigation3.PredictiveBackNavDisplay(
       entries=navEntries,
       preset=if(backPreset=="aosp") com.itos.coui.navigation3.CouiBackPreset.AOSP else com.itos.coui.navigation3.CouiBackPreset.CHATGPT,
       usePredictiveTransition={ _, _ -> predictiveBack },
       onBack={backFrom(stack.lastOrNull()?:"home")}
   )
   folderConfirm?.let{(action,items)->
       val deleting=action==FolderAction.DELETE
       val many=items.size>1
       Confirm(
           if(deleting) "彻底删除${if(many) " ${items.size} 封邮件" else "这封邮件"}？" else "移入回收站${if(many) " ${items.size} 封邮件" else ""}？",
           if(deleting) "彻底删除后无法恢复。" else "可在回收站中找回。",
           if(deleting) "彻底删除" else "移入回收站",
           {folderConfirm=null}
       ){folderConfirm=null;runFolderActionNow(items,action)}
   }
   draftConfirm?.let{(locals,remotes)->
       val total=locals.size+remotes.size
       Confirm(
           if(total>1) "删除 ${total} 份草稿？" else "删除草稿？",
           "本地草稿会同时删除附件；服务器草稿将彻底删除且无法恢复。",
           "删除",
           {draftConfirm=null}
       ){
           draftConfirm=null
           deleteLocalDrafts(locals,remotes)
       }
   }
  }}
 }
}

@Composable private fun DetailPage(
    title:String, onBack:()->Unit, ime:Boolean=false,
    content:@Composable ()->Unit
){
    val scroll=rememberScrollState()
    val behavior=com.itos.coui.topappbar.CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(scroll)
    val density=androidx.compose.ui.platform.LocalDensity.current
    val insets=rememberCouiImeInsets()
    val imeModifier=if(ime)Modifier.windowInsetsPadding(insets) else Modifier
    com.itos.coui.layout.Scaffold(
        modifier=Modifier.nestedScroll(behavior.nestedScrollConnection),
        topBar={
            com.itos.coui.topappbar.LargeTopAppBar(
                title={BasicText(title,style=com.itos.coui.theme.LocalCouiTextStyle.current,maxLines=1,overflow=TextOverflow.Ellipsis)},
                scrollBehavior=behavior,
                navigationIcon={RoundBack{onBack()}}
            )
        }
    ){pad->
        val sectionPad=remember(behavior.state,pad,density){behavior.state.contentPadding(pad,density)}
        Column(Modifier.fillMaxSize().then(imeModifier).couiVerticalScroll(scroll).padding(sectionPad).padding(bottom=CouiPageDefaults.groupSpacing)){
            content()
        }
    }
}
internal fun stamp(t:Long)=if(t==0L)"时间未知" else java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.CHINA).format(java.util.Date(t))
internal val InboxSingle = RoundedCornerShape(22.dp)
internal val InboxFirst = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
internal val InboxLast = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp)
internal fun navIcon(i:Int):ImageVector {
 val d=listOf("M3 5H21V19H3Z M3 6L12 13L21 6","M8 7A4 4 0 1 1 16 7A4 4 0 1 1 8 7 M4 21C4 12 20 12 20 21Z","M3 7H7M13 7H21 M7 7A3 3 0 1 1 13 7A3 3 0 1 1 7 7 M3 17H11M17 17H21 M11 17A3 3 0 1 1 17 17A3 3 0 1 1 11 17")[i]
 return ImageVector.Builder("nav$i",24.dp,24.dp,24f,24f).addPath(pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toNodes(),stroke=SolidColor(Color.Black),strokeLineWidth=1.9f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
}
// As in the Demo root: popups sample the window, bars sample Scaffold content.
@Composable private fun MailWindow(content: @Composable () -> Unit) {
    CouiTheme(darkTheme = isSystemInDarkTheme()) {
        val toast = remember { ShixinToastState() }
        com.itos.coui.menu.ProvideCouiMenuBackdrop(isolateContent = false) { windowSource ->
            Box(Modifier.fillMaxSize().then(windowSource).background(colors.background)) {
                CompositionLocalProvider(LocalShixinToast provides toast) { content() }
                ShixinToastHost(toast, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}
@Composable
internal fun InboxSummary(row: InboxRow, older: Boolean, preview: Boolean) {
    val mail = row.mail
    val subject = row.subject
    val sender = row.sender
    val time = if (older) row.date else row.time
    val ink = colors.onSurface
    val secondary = ink.copy(alpha = .72f)
    val subtle = ink.copy(alpha = if (isSystemInDarkTheme()) .65f else .59f)
    val accent = colors.accentOnSurface
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (mail.unread) Box(Modifier.padding(end = 6.dp).size(6.dp).pill(accent))
        BasicText(subject, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(color = ink, fontSize = 16.sp, lineHeight = 23.sp,
                fontWeight = if (mail.unread) FontWeight.Bold else FontWeight.Medium))
        if (mail.star) T("★", 14, c = accent, m = Modifier.padding(start = 6.dp))
        if (time.isNotEmpty()) T(time, 12, c = subtle, m = Modifier.padding(start = 10.dp))
    }
    T(sender, 13, c = secondary, m = Modifier.fillMaxWidth().padding(top = 4.dp))
    if (preview && row.snippet.isNotEmpty()) {
        T(row.snippet, 13, c = subtle, m = Modifier.padding(top = 2.dp))
    }
}

internal fun readerIcon(i:Int,star:Boolean):ImageVector{
 val path=listOf("M10 5L3 11L10 17V13Q18 13 21 20Q21 9 10 9Z","M12 2L15 9L22 10L17 15L18 22L12 18L6 22L7 15L2 10L9 9Z","M2 6H14M8 3V6M12 6Q10 14 3 17M5 9L11 15M12 21L17 9L22 21M14 17H20","M5 12H5.5M12 12H12.5M19 12H19.5")[i]
 return ImageVector.Builder("action$i",24.dp,24.dp,24f,24f).addPath(pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(path).toNodes(),fill=if(i==1&&star)SolidColor(Color.Black) else null,stroke=SolidColor(Color.Black),strokeLineWidth=if(i==3)3f else 1.8f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
}

private fun readerStroke(name:String,path:String,width:Float=1.85f)=ImageVector.Builder(name,24.dp,24.dp,24f,24f).addPath(
 pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(path).toNodes(),
 stroke=SolidColor(Color.Black),strokeLineWidth=width,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
private val readerPencilIcon by lazy{readerStroke("ReplyPencil","M4 20L4 16L15 5L19 9L8 20Z M13.5 6.5L17.5 10.5")}
private val readerForwardIcon by lazy{readerStroke("Forward","M14 5L21 11L14 17V13Q6 13 3 20Q3 9 14 9Z")}
private val readerTrashIcon by lazy{readerStroke("ReaderTrash","M3 6H21 M9 6V3H15V6 M5 6L6 20Q6 21 8 21H16Q18 21 18 20L19 6 M10 10V17 M14 10V17")}

@Composable private fun TopIconAction(icon:ImageVector,label:String,enabled:Boolean,onClick:()->Unit){
 Box(Modifier.size(48.dp).clickable(enabled=enabled,onClick=onClick),contentAlignment=Alignment.Center){
  com.itos.coui.icon.Icon(Modifier.size(24.dp),imageVector=icon,contentDescription=label,
   tint=if(enabled)colors.onSurface else colors.onSurface.copy(alpha=.38f))
 }
}

internal fun composeIcon()=ImageVector.Builder("compose",24.dp,24.dp,24f,24f).addPath(
 pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString("M12 4V20M4 12H20").toNodes(),stroke=SolidColor(Color.White),strokeLineWidth=2f,strokeLineCap=StrokeCap.Round).build()

@Composable private fun bottomBarOffset(visible:Boolean):IntOffset {
    val density=androidx.compose.ui.platform.LocalDensity.current
    val hiddenOffset=with(density){120.dp.toPx()}
    val offset by androidx.compose.animation.core.animateFloatAsState(
        targetValue=if(visible) 0f else hiddenOffset,
        animationSpec=androidx.compose.animation.core.tween(durationMillis=240, easing=androidx.compose.animation.core.FastOutSlowInEasing),
        label="bottomBarSlide"
    )
    return IntOffset(0,offset.roundToInt())
}

@Composable private fun rememberBottomBarScroll(enabled:Boolean, hide:()->Unit, show:()->Unit):NestedScrollConnection {
    val density=androidx.compose.ui.platform.LocalDensity.current
    val threshold=remember(density){with(density){28.dp.toPx()}}
    val acc=remember{mutableFloatStateOf(0f)}
    return remember(enabled,threshold){
        object:NestedScrollConnection {
            override fun onPostScroll(consumed:Offset,available:Offset,source:androidx.compose.ui.input.nestedscroll.NestedScrollSource):Offset {
                if(enabled){
                    val y=consumed.y
                    if(y<0f){
                        acc.floatValue=acc.floatValue-y
                        if(acc.floatValue>threshold){acc.floatValue=0f;hide()}
                    }else if(y>0f){
                        acc.floatValue=acc.floatValue-y
                        if(-acc.floatValue>threshold){acc.floatValue=0f;show()}
                    }
                }
                return Offset.Zero
            }
        }
    }
}
