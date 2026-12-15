package app.shixin.mail
import com.itos.coui.layout.Group
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.rememberCouiImeInsets
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.navigation.CouiNavigationBarAction
import com.itos.coui.navigation.CouiNavigationBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import androidx.compose.ui.graphics.vector.*
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.itos.coui.theme.CouiTheme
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
  setContent { MailWindow {
   val a=colors.accentOnSurface;val muted=colors.onSurfaceVariant
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
   var page by remember{mutableIntStateOf(0)};var filter by remember{mutableStateOf(MailTab.ALL)}
   var settings by remember{mutableStateOf(SettingsPage.ROOT)}
   var contactQuery by remember(page){mutableStateOf("")}
   var contactSearching by remember(page){mutableStateOf(false)}
   val contactState=com.itos.coui.search.rememberCouiSearchBarState(contactSearching)
   val contactList=androidx.compose.foundation.lazy.rememberLazyListState()
   var open by remember{mutableLongStateOf(0L)}
   var snapshot by remember { mutableStateOf(InboxSnapshot(emptyList())) }
   val accounts = snapshot.accounts
   var selected by remember{mutableIntStateOf(-1)}
   val scopeSlot=remember(snapshot, selected) { validMailboxScope(accounts, selected) }
   var accountForm by remember { mutableStateOf<AccountFormTarget?>(null) }
   val visible = remember(snapshot, scopeSlot) { accounts.filter { scopeSlot < 0 || it.slot == scopeSlot } }
   val inboxRows = remember(snapshot, scopeSlot) { snapshot.rowsFor(scopeSlot) }
   val rows = remember(snapshot, scopeSlot) { inboxRows.map { it.mail } }
   val unreadCount = remember(snapshot, scopeSlot) { rows.count { it.unread } }
   val user=visible.firstOrNull()?.address.orEmpty()
   val more=visible.any{it.more};val last=visible.minOfOrNull{it.last}?:0L
   fun choose(slot:Int){selected=slot;page=0;settings=SettingsPage.ROOT;filter=MailTab.ALL;accountForm=null}
   var busy by remember{mutableStateOf(true)};var note by remember{mutableStateOf("读取本地缓存…")}
   var eager by remember{mutableStateOf(prefs.getBoolean("eager",false))}
   var count by remember { mutableIntStateOf(pageSize(prefs.getInt("count", 50))) }
   var preview by remember{mutableStateOf(prefs.getBoolean("preview",true))}
   var auto by remember{mutableStateOf(prefs.getBoolean("autoRead",true))}
   var size by remember{mutableIntStateOf(BodySize.fromSp(prefs.getInt("textSize",BodySize.STANDARD.sp)).sp)}
   var search by remember{mutableStateOf("")}
   val scope=rememberCoroutineScope();val list=androidx.compose.foundation.lazy.rememberLazyListState()
   val pages=listOf("收件箱","联系人","设置")
   val active = remember(snapshot, scopeSlot, open) {
       if (open == 0L) null else rows.firstOrNull { it.identity == open }
   }
   fun job(message:String,done:(String)->Unit={},action:suspend ()->String){
    if(busy)return
    busy=true;note=message
    scope.launch{try{
     val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
         action() to InboxSnapshot(stores.load())
     }
     snapshot = result.second
     note = result.first
     done(result.first)
    }catch(e:kotlinx.coroutines.CancellationException){throw e}
    catch(e:MoveProblem){note=e.hint}
    catch(e:NeedsConsent){note="Gmail 写入权限不足，请在「设置 → 我的邮箱」中重新授权"}
    catch(e:javax.mail.AuthenticationFailedException){note="登录失败，请在「设置 → 我的邮箱」中更新授权码"}
    catch(e:Exception){note="操作失败，请检查网络、授权码或缓存后重试"}finally{busy=false}}
   }
   LaunchedEffect(Unit){busy=false;job("读取缓存…"){""}}
   var loadingOlder by remember{mutableStateOf(false)}
   fun finishGoogle(token:String?){
    busy=false
    if(token.isNullOrEmpty()){note="未取得 Gmail 授权";return}
    val limit=pageSize(count);val full=eager
    val visit = accountForm
    job("正在读取 Gmail…", done = { if (it.isEmpty() && accountForm === visit) accountForm = null }){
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
   fun submitAccount(visit:AccountFormTarget, entered:String, password:String) {
    if (busy || accountForm !== visit) return
    val address = visit.fixedAddress ?: entered.trim()
    val gmail = address.endsWith("@gmail.com",true)
    val secret = if (gmail) password.filterNot { it.isWhitespace() } else password.trim()
    if (!Regex("[a-zA-Z0-9._-]+@(qq|163|gmail)[.]com",RegexOption.IGNORE_CASE).matches(address) || secret.isEmpty()) {
        note="请填写 QQ、163 或 Gmail 地址及对应授权信息";return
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
            if(visit.isNew){selected=-1;search=""}
        }
    }) {
        val current=stores.load()
        val checked=visit.resolve(current,address)
        if(checked==null || checked.slot!=target.slot) "账户已变化，请返回重新选择"
        else {
            val skipped=receive(stores.db(checked.slot),checked.address,secret,limit,false,full)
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
   var pendingRecipient by remember { mutableStateOf<String?>(null) }
   val draft=editor
   if(draft!=null){
       Box(Modifier.fillMaxSize().background(colors.background)){
           key(draft.draft.id){ MailEditor(this@MainActivity,draft,stores,vault){warning->editor=null;note=warning} }
       }
       return@MailWindow
   }
   val recipient=pendingRecipient
   MailChoices(recipient!=null, "选择发件邮箱", accounts.map { it.address }, null, { pendingRecipient=null }) { index ->
       if(!busy && recipient!=null) accounts.getOrNull(index)?.let { editor=EditDraft(it,Draft(to=recipient)) }
   }
   val feed=rememberFolderFeed(stores,visible,filter,count,page==0 && !busy)
   val folderItem=feed.current
   val folderResults=remember(feed.pages,search){folderResults(feed.pages.values,search)}
   BackHandler(folderItem!=null){feed.current=null}
   BackHandler(open!=0L||page!=0){if(open!=0L)open=0 else page=0}
   BackHandler(page==1 && (contactSearching||contactQuery.isNotEmpty())){contactSearching=false;contactQuery=""}
   LaunchedEffect(filter,search,scopeSlot){if(page==0 && active==null) list.scrollToItem(0)}
   val inbox=page==0 && active==null && folderItem==null
   val header=com.itos.coui.topappbar.rememberCouiCollapsingAppBarState(list)
   val density=androidx.compose.ui.platform.LocalDensity.current
   var searching by remember{mutableStateOf(false)}
   val state=com.itos.coui.search.rememberCouiSearchBarState(searching)
   BackHandler(inbox && (searching||search.isNotEmpty())){searching=false;search=""}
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
   var processed by remember{mutableIntStateOf(0)}
   LaunchedEffect(list){snapshotFlow{list.isScrollInProgress}.collect{if(it)tray=null}}
   BackHandler(inbox && (selecting || tray!=null)){
    if(!busy){tray=null;selection=null;note=""}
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
   var translating by remember(open){mutableStateOf(false)}
   var moreActions by remember(open){mutableStateOf(false)}
   var moveOptions by remember(open){mutableStateOf<List<MoveTarget>>(emptyList())}
   var pendingMove by remember(open){mutableStateOf<MoveTarget?>(null)}
   var showFiles by remember(open){mutableStateOf(false)}
   var rich by remember(open){mutableStateOf(true)}
   fun manageMailboxes(){
       page=2;settings=SettingsPage.MAILBOXES;accountForm=null
       if(!busy)note=""
   }
   fun write(to:String=""){
       if(busy)return
       when {
           accounts.isEmpty()->{manageMailboxes();accountForm=AccountFormTarget()}
           accounts.size==1->editor=EditDraft(accounts.first(),Draft(to=to))
           else->pendingRecipient=to
       }
   }
   val visit=accountForm
   val detail=page==2 && (settings!=SettingsPage.ROOT || visit!=null)
   fun closeDetail(){
       if(visit!=null)accountForm=null else settings=SettingsPage.ROOT
       if(!busy)note=""
   }
   BackHandler(detail){closeDetail()}
   val rootScroll = key(page) { rememberScrollState() }
   val mailboxScroll = rememberScrollState()
   val sectionScroll = when {
       visit!=null -> key(visit){rememberScrollState()}
       settings==SettingsPage.MAILBOXES -> mailboxScroll
       settings==SettingsPage.TRANSLATION -> rememberScrollState()
       else -> rootScroll
   }
   // The contacts page keeps a static bar: its list is short, so the collapsing
   // title plus the per-frame backdrop blur was pure overhead while scrolling.
   val behavior = key(page,settings,visit) {
       com.itos.coui.topappbar.CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(sectionScroll)
   }
   val ime = if (page == 1 || detail) Modifier.windowInsetsPadding(rememberCouiImeInsets()) else Modifier.imePadding()
   com.itos.coui.layout.Scaffold(modifier=if(page==2)Modifier.nestedScroll(behavior.nestedScrollConnection) else Modifier,
    topBar={if(inbox && selecting){
     SelectionBar(chosen.size,allIds.isNotEmpty() && chosen.size==allIds.size,busy,
        close={selection=null;note=""},toggleAll={selection=if(chosen.size==allIds.size)emptySet() else allIds})
    }else if(inbox){
     // Match the COUI 17.0.1 demo's default Compose progressive blur backend.
     com.itos.coui.topappbar.CollapsingTopAppBar(state=header,searchState=state,title="收件箱"){
      com.itos.coui.search.SearchBar(state=state,query=search,onQueryChange={search=it},onExpandedChange={searching=it;if(!it)search=""},placeholder=if(filter.remote)"搜索已加载的邮件" else "搜索本地邮件",cancelText="取消",clearDescription="清空",shadowProgress=header.collapsedFraction)
     }
    }else if(folderItem!=null){
     com.itos.coui.topappbar.TopAppBar(title={T(filter.heading,17,true)},navigationIcon={RoundBack{feed.current=null}})
    }else if(active!=null){
     com.itos.coui.topappbar.TopAppBar(title={},navigationIcon={RoundBack{open=0}})
    }else if(page==1){
     // COUI persistent search: a floating capsule over the list, title row above it.
     // The list scrolls underneath with contentPadding; TopAppBarSurface draws the blur.
     val toolbarHeight=com.itos.coui.topappbar.CouiTopAppBarDefaults.height
     val searchPad=6.dp
     val headerHeight=toolbarHeight+com.itos.coui.search.CouiSearchBarDefaults.height+searchPad*2
     com.itos.coui.topappbar.TopAppBarSurface(
      modifier=Modifier.fillMaxWidth(),
      fadeHeight=headerHeight+com.itos.coui.topappbar.CouiTopAppBarDefaults.bottomExtension
     ){
      Column(Modifier.statusBarsPadding()){
       Row(Modifier.fillMaxWidth().height(toolbarHeight).padding(horizontal=16.dp),
           verticalAlignment=Alignment.CenterVertically){
        BasicText("联系人", style=com.itos.coui.topappbar.CouiTopAppBarDefaults.titleTextStyle().copy(color=colors.onSurface),
            maxLines=1, overflow=TextOverflow.Ellipsis)
       }
       com.itos.coui.search.SearchBar(
        modifier=Modifier.padding(vertical=searchPad),
        state=contactState, query=contactQuery,
        onQueryChange={contactQuery=it},
        onExpandedChange={contactSearching=it;if(!it)contactQuery=""},
        placeholder="搜索姓名或邮箱", cancelText="取消", clearDescription="清空",
        enabled=!busy
       )
      }
     }
    }else{
     com.itos.coui.topappbar.LargeTopAppBar(
      title = { BasicText(visit?.title ?: settings.title ?: pages[page],
       style = com.itos.coui.theme.LocalCouiTextStyle.current, maxLines = 1, overflow = TextOverflow.Ellipsis) },
      scrollBehavior = behavior,
      navigationIcon = { if (detail) RoundBack { closeDetail() } }
     )
    }},bottomBar={if(inbox && selecting){
     BatchBar(chosen,busy,if(busy)"正在处理 $processed / ${chosen.size}" else note){act->
      if(act==BatchAction.TRASH)toTrash=chosen else batch(chosen,act)
     }
    }else if(detail || folderItem!=null){ }else if(active==null){
     if(android.os.Build.VERSION.SDK_INT>=34){
      val items=remember{pages.mapIndexed{i,name->com.itos.coui.navigation.CouiNavigationItem(name,navIcon(i))}}
      com.itos.coui.navigation.NavigationBar(items=items,selectedIndex=page,selectedColor=a,onSelection={page=it},leftAction=CouiNavigationBarAction(icon=remember{composeIcon()},contentDescription=if(user.isEmpty())"添加邮箱" else "写信",visible=inbox && !searching && !busy,onClick={if(!busy && inbox)write()},style=CouiNavigationBarDefaults.coloredActionStyle()))
     }else Row(Modifier.fillMaxWidth().background(colors.card).navigationBarsPadding(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
      if(inbox && !searching && !busy)Box(Modifier.size(46.dp).pill(a).clickable{write()},contentAlignment=Alignment.Center){
       com.itos.coui.icon.Icon(Modifier.size(24.dp),imageVector=remember{composeIcon()},contentDescription=if(user.isEmpty())"添加邮箱" else "写信",tint=colors.background)
      }
      pages.forEachIndexed{i,s->T(s,14,page==i,if(page==i)a else muted,Modifier.clickable{page=i}.padding(14.dp))}}
   }else{
    val acc=accounts.first{it.slot==active.slot}
    val labels=listOf("回复",if(active.star)"取消星标" else "加星标",if(translating)"原文" else "翻译","更多")
    val runAction:(Int)->Unit={i->when(i){
     0->editor=EditDraft(acc,respond(active,false))
     1->update(active.copy(star=!active.star))
     2->translating=!translating
     else->moreActions=true
    }}
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp),horizontalArrangement=Arrangement.Center){
     if(android.os.Build.VERSION.SDK_INT>=34){
      com.itos.coui.floatingtoolbar.FloatingToolbar(items=labels.mapIndexed{i,s->com.itos.coui.floatingtoolbar.CouiFloatingToolbarItem(i,s,readerIcon(i,active.star),!busy && (active.body!=null||i==1||i==3))},onItemClick=runAction)
     }else labels.forEachIndexed{i,s->Action(s,!busy && (active.body!=null||i==1||i==3)){runAction(i)}}
    }
   }}){pad->
    val inset=remember(header,pad,density){header.contentPadding(pad,density)}
    Column(Modifier.fillMaxSize().consumeWindowInsets(pad).then(ime)){
     when{
      folderItem!=null->key(folderItem.key){
       val owner=visible.single{it.slot==folderItem.mail.slot}
       FolderDetail(stores,owner,filter,folderItem,size,pad)
      }
      active!=null->Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pad).padding(horizontal=12.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
       val acc=accounts.first{it.slot==active.slot}
       var details by remember(open){mutableStateOf(false)}
       T(active.title,22,true,lines=10)
       Row(verticalAlignment=Alignment.CenterVertically){
        T(senderLabel(active.from),16,true,a,Modifier.weight(1f))
        T(stamp(active.time),12,c=muted)
        ReaderDetailsToggle(details) { details=!details }
       }
       if(details) ReaderAddresses(active.from,acc.address)
       val code=remember(active.identity,active.title,active.body){verificationCode(active.title,active.body)}
       if(code!=null)VerifyCodeCard(code,!busy){
        note=if(copyVerifyCode(this@MainActivity,code))"验证码已复制" else "复制失败，请长按正文手动选择"
       }
       if(note.isNotEmpty())T(note,14,c=muted,lines=3)
       val markup=active.html
       MailChoices(moreActions,"邮件操作",listOf(if(active.unread)"标为已读" else "标为未读","转发",if(showFiles)"隐藏附件入口" else "查看附件",if(rich)"纯文本" else "排版","重新获取图文","归档","移动到…","移入回收站"),null,{moreActions=false}){i->
        when(i){
         0->update(active.copy(unread=!active.unread))
         1->if(active.body!=null)editor=EditDraft(acc,respond(active,true)) else note="请先下载正文"
         2->showFiles=!showFiles
         3->{translating=false;rich=!rich}
         4->{translating=false;rich=true;sync(id=active.uid)}
         5->pendingMove=archiveTarget
         6->{
          var options=emptyList<MoveTarget>()
          job(if(acc.oauth)"读取 Gmail 标签…" else "读取服务器文件夹…",done={
           if(open==active.identity)moveOptions=options
          }){
           options=listMoveTargets(applicationContext,stores.db(acc.slot),acc,active)
           if(options.isEmpty())"暂无可移动的自定义文件夹或标签" else ""
          }
         }
         7->pendingMove=trashTarget
        }
       }
       MoveDialogs(acc,active,moveOptions,pendingMove,
        dismiss={moveOptions=emptyList();pendingMove=null},
        select={pendingMove=it},
        confirm={target->
         pendingMove=null
         if(open==active.identity && !busy)job("正在移动邮件…",done={if(open==active.identity)open=0L}){
          try { moveFromInbox(applicationContext,stores.db(acc.slot),acc,active,target) }
          catch(e:kotlinx.coroutines.CancellationException){throw e}
          catch(e:NeedsConsent){throw e}
          catch(e:MoveProblem){throw e}
          catch(e:javax.mail.AuthenticationFailedException){throw e}
          catch(_:Exception){throw MoveProblem("未能确认移动结果，请先在服务器核对，避免重复操作")}
         }
        })
       if(showFiles)IncomingFiles(acc,active,stores,!busy)
       if(active.body==null)Action("下载正文",!busy){sync(id=active.uid)} else if(translating)TranslationPanel(vault,acc,active.body,markup,size,"简体中文") else {
        if(needsMailLayout(markup))Action("重新获取图文",!busy){sync(id=active.uid)}
        if(rich&&!markup.isNullOrBlank())HtmlReader(markup,size,{rich=false}) else androidx.compose.foundation.text.selection.SelectionContainer{T(active.body,size,lines=Int.MAX_VALUE)}
       }
      }
      page==0->{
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
       // Post-scroll: list -> COUI title expansion -> guard -> pull-to-refresh.
       // Read live offsets here, not a snapshot taken before this drag delta.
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
                folderItems(feed,folderResults,filter,search,visible,vault,!busy){editor=it}
            }else{
            if (groups.isEmpty()) item(key = "inbox-empty", contentType = "empty") {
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
                        toggleRead={if(!busy){tray=null;update(x.copy(unread=!x.unread))}},open={
                        note = ""
                        open = x.identity
                        val mark = auto && x.unread
                        val oldImages = needsMailLayout(x.html)
                        if (x.body == null || (oldImages && prefs.getInt("remoteImages", 2) == 2)) {
                            sync(id = x.uid, mark = mark)
                        } else if (mark) update(x.copy(unread = false))
                    }) { InboxSummary(row, title == "更早", preview) }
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
      page==1->{
       ContactsPage(accounts,scopeSlot,!busy,contactList,pad,contactQuery,
           manageMailboxes={manageMailboxes()},compose={address->write(address)})
      }
      else->key(page,settings,visit){val sectionPad=remember(behavior.state,pad,density){behavior.state.contentPadding(pad,density)}
       Column(Modifier.fillMaxSize().couiVerticalScroll(sectionScroll).padding(sectionPad).padding(bottom = CouiPageDefaults.groupSpacing)){
       if(note.isNotEmpty() && visit==null && settings!=SettingsPage.TRANSLATION)T(note,14,c=muted,m=Modifier.padding(horizontal=24.dp,vertical=8.dp),lines=3)
       when(settings){
        SettingsPage.MAILBOXES->if(visit!=null){
            AccountSetup(visit,busy,note,google={authorize()},submit={addr,secret->submitAccount(visit,addr,secret)})
        } else {
            AccountList(accounts,scopeSlot,!busy,
                openInbox={slot->if(!busy){choose(slot);search=""}},
                add={if(!busy){note="";accountForm=AccountFormTarget()}},
                update={acc->
                    if(!busy && accounts.matchingAccount(acc)!=null){
                        if(acc.oauth) authorize(acc.address)
                        else {note="";accountForm=AccountFormTarget(acc)}
                    }
                },
                remove={acc->
                    if(!busy && accounts.matchingAccount(acc)!=null){
                        job("移除中…",done={if(it.isEmpty() && scopeSlot==acc.slot){selected=-1;search=""}}){
                            check(stores.load().matchingAccount(acc)!=null)
                            vault.removeAccount(acc.owner);stores.db(acc.slot).wipe();""
                        }
                    }
                })
        }
        SettingsPage.TRANSLATION->TranslationSettings(vault)
        SettingsPage.ROOT->{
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
          Setting("自动缓存邮件正文",eager,"关闭后，点开邮件时再下载正文"){eager=it;prefs.edit().putBoolean("eager",it).apply()}
          Divider()
          var imageMode by remember{mutableIntStateOf(prefs.getInt("remoteImages",2))}
          ImagePreference(imageMode){imageMode=it;prefs.edit().putInt("remoteImages",it).apply()}
          Divider()
          Setting("显示邮件摘要",preview){preview=it;prefs.edit().putBoolean("preview",it).apply()}
          Divider()
          Setting("打开邮件时标为已读",auto){auto=it;prefs.edit().putBoolean("autoRead",it).apply()}
         }
         BodySizePreference(size) { value ->
             size = value
             prefs.edit().putInt("textSize", value).apply()
         }
         Group(title="翻译"){Item(onClick={settings=SettingsPage.TRANSLATION},trailing={PreferenceArrow()}){Text(text="邮件翻译",kind=CouiTextKind.ItemTitle)}}
        }
       }
      }}
     }
    }
   }
  }}
 }
}
internal fun stamp(t:Long)=if(t==0L)"时间未知" else java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.CHINA).format(java.util.Date(t))
private val InboxSingle = RoundedCornerShape(22.dp)
private val InboxFirst = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)
private val InboxLast = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp)
internal fun navIcon(i:Int):ImageVector {
 val d=listOf("M3 5H21V19H3Z M3 6L12 13L21 6","M8 7A4 4 0 1 1 16 7A4 4 0 1 1 8 7 M4 21C4 12 20 12 20 21Z","M3 7H7M13 7H21 M7 7A3 3 0 1 1 13 7A3 3 0 1 1 7 7 M3 17H11M17 17H21 M11 17A3 3 0 1 1 17 17A3 3 0 1 1 11 17")[i]
 return ImageVector.Builder("nav$i",24.dp,24.dp,24f,24f).addPath(pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toNodes(),stroke=SolidColor(Color.Black),strokeLineWidth=1.9f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
}
// As in the Demo root: popups sample the window, bars sample Scaffold content.
@Composable private fun MailWindow(content: @Composable () -> Unit) {
    CouiTheme(darkTheme = isSystemInDarkTheme()) {
        com.itos.coui.menu.ProvideCouiMenuBackdrop(isolateContent = false) { windowSource ->
            Box(Modifier.fillMaxSize().then(windowSource).background(colors.background)) { content() }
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
internal fun composeIcon()=ImageVector.Builder("compose",24.dp,24.dp,24f,24f).addPath(
 pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString("M12 4V20M4 12H20").toNodes(),stroke=SolidColor(Color.White),strokeLineWidth=2f,strokeLineCap=StrokeCap.Round).build()
