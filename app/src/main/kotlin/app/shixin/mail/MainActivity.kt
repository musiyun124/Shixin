package app.shixin.mail
import com.itos.coui.layout.Group
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.rememberCouiImeInsets
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.navigation.CouiNavigationBarAction
import com.itos.coui.navigation.CouiNavigationBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlinx.coroutines.launch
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
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.chip.ChipTabRow
import com.itos.coui.chip.CouiChipTabItem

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
   var page by remember{mutableIntStateOf(0)};var filter by remember{mutableIntStateOf(0)}
   var open by remember{mutableLongStateOf(0L)}
   var snapshot by remember { mutableStateOf(InboxSnapshot(emptyList())) }
   val accounts = snapshot.accounts
   var selected by remember{mutableIntStateOf(-1)}
   var accountForm by remember { mutableStateOf<AccountFormTarget?>(null) }
   val visible = remember(snapshot, selected) { accounts.filter { selected < 0 || it.slot == selected } }
   val inboxRows = remember(snapshot, selected) { snapshot.rowsFor(selected) }
   val rows = remember(snapshot, selected) { inboxRows.map { it.mail } }
   val unreadCount = remember(snapshot, selected) { rows.count { it.unread } }
   val user=visible.firstOrNull()?.address.orEmpty()
   val more=visible.any{it.more};val last=visible.minOfOrNull{it.last}?:0L
   fun choose(slot:Int){selected=slot;page=0;filter=0;accountForm=null}
   var busy by remember{mutableStateOf(true)};var note by remember{mutableStateOf("读取本地缓存…")}
   var eager by remember{mutableStateOf(prefs.getBoolean("eager",false))}
   var count by remember { mutableIntStateOf(pageSize(prefs.getInt("count", 50))) }
   var preview by remember{mutableStateOf(prefs.getBoolean("preview",true))}
   var auto by remember{mutableStateOf(prefs.getBoolean("autoRead",true))}
   var size by remember{mutableIntStateOf(prefs.getInt("textSize",17))}
   var search by remember{mutableStateOf("")}
   val scope=rememberCoroutineScope();val list=androidx.compose.foundation.lazy.rememberLazyListState()
   val pages=listOf("收件箱","文件夹","账户","设置")
   val active = remember(snapshot, selected, open) {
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
    }catch(e:javax.mail.AuthenticationFailedException){note="登录失败，请在账户页更新授权码"}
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
     }catch(e:NeedsConsent){"请确认 Gmail 只读授权及测试用户"}catch(e:Exception){"Gmail 读取失败，请检查网络和授权"}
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
    google.authorize(googleRequest(addr)).addOnCompleteListener(this@MainActivity){task->
     try{
      val result=task.result
      if(result.hasResolution())consent.launch(androidx.activity.result.IntentSenderRequest.Builder(requireNotNull(result.pendingIntent)).build())
      else finishGoogle(result.accessToken)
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
        note=if(visit.isNew) "邮箱已添加，请从账户右侧的菜单更新授权" else "账户已变化，请返回重新选择"
        return
    }
    if (gmail && secret.length != 16) { note="请使用 Google 的 16 位应用专用密码";return }
    val limit=pageSize(count); val full=eager
    job("正在验证邮箱…", done = { result ->
        if(accountForm === visit && (result.isEmpty() || result.startsWith("已保存邮箱，"))) {
            accountForm=null
            if(visit.isNew){choose(-1);search=""}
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
   fun update(x:Letter){job("保存中…"){stores.db(x.slot).save(x);""}}
   var editor by remember { mutableStateOf<EditDraft?>(null) }
   var chooseSender by remember { mutableStateOf(false) }
   val draft=editor
   if(draft!=null){
       Box(Modifier.fillMaxSize().background(colors.background)){
           key(draft.draft.id){ MailEditor(this@MainActivity,draft,stores,vault){warning->editor=null;note=warning} }
       }
       return@MailWindow
   }
   MailChoices(chooseSender, "选择发件邮箱", accounts.map { it.address }, null, { chooseSender=false }) { index ->
       if(!busy) accounts.getOrNull(index)?.let { editor=EditDraft(it,Draft()) }
   }
   BackHandler(open!=0L||page!=0){if(open!=0L)open=0 else page=0}
   LaunchedEffect(filter,search,selected){if(page==0 && active==null) list.scrollToItem(0)}
   val inbox=page==0 && active==null
   val header=com.itos.coui.topappbar.rememberCouiCollapsingAppBarState(list)
   val density=androidx.compose.ui.platform.LocalDensity.current
   var searching by remember{mutableStateOf(false)}
   val state=com.itos.coui.search.rememberCouiSearchBarState(searching)
   BackHandler(inbox && (searching||search.isNotEmpty())){searching=false;search=""}
   var translating by remember(open){mutableStateOf(false)}
   var moreActions by remember(open){mutableStateOf(false)}
   var showFiles by remember(open){mutableStateOf(false)}
   var rich by remember(open){mutableStateOf(true)}
   fun write(){if(user.isEmpty()){page=2;accountForm=AccountFormTarget();note=""} else if(accounts.size==1)editor=EditDraft(accounts.first(),Draft()) else chooseSender=true}
   var aiPage by remember(page){mutableStateOf(false)}
   val visit=accountForm
   val detail=aiPage || visit!=null
   fun closeDetail(){aiPage=false;accountForm=null;if(visit!=null && !busy)note=""}
   BackHandler(detail){closeDetail()}
   val parentScroll = key(page) { rememberScrollState() }
   val parentBehavior = key(page) { com.itos.coui.topappbar.CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(parentScroll) }
   val sectionScroll = if (detail) rememberScrollState() else parentScroll
   val behavior = if (detail) com.itos.coui.topappbar.CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(sectionScroll) else parentBehavior
   val ime = if (page == 2 || aiPage) Modifier.windowInsetsPadding(rememberCouiImeInsets()) else Modifier.imePadding()
   com.itos.coui.layout.Scaffold(modifier=if(!inbox && active==null)Modifier.nestedScroll(behavior.nestedScrollConnection) else Modifier,
    topBar={if(inbox){
     // Match the COUI 17.0.1 demo's default Compose progressive blur backend.
     com.itos.coui.topappbar.CollapsingTopAppBar(state=header,searchState=state,title="收件箱"){
      com.itos.coui.search.SearchBar(state=state,query=search,onQueryChange={search=it},onExpandedChange={searching=it;if(!it)search=""},placeholder="搜索本地邮件",cancelText="取消",clearDescription="清空",shadowProgress=header.collapsedFraction)
     }
    }else if(active!=null){
     com.itos.coui.topappbar.TopAppBar(title={},navigationIcon={RoundBack{open=0}})
    }else{
     com.itos.coui.topappbar.LargeTopAppBar(
      title = { BasicText(if (aiPage) "邮件翻译" else visit?.title ?: pages[page],
       style = com.itos.coui.theme.LocalCouiTextStyle.current, maxLines = 1, overflow = TextOverflow.Ellipsis) },
      scrollBehavior = behavior,
      navigationIcon = { if (detail) RoundBack { closeDetail() } }
     )
    }},bottomBar={if(detail){ }else if(active==null){
     if(android.os.Build.VERSION.SDK_INT>=34){
      val items=remember{pages.mapIndexed{i,name->com.itos.coui.navigation.CouiNavigationItem(name,navIcon(i))}}
      com.itos.coui.navigation.NavigationBar(items=items,selectedIndex=page,selectedColor=a,onSelection={page=it},rightAction=CouiNavigationBarAction(icon=remember{composeIcon()},contentDescription=if(user.isEmpty())"添加邮箱" else "写信",visible=inbox && !searching && !busy,onClick={if(!busy && inbox)write()},style=CouiNavigationBarDefaults.coloredActionStyle()))
     }else Row(Modifier.fillMaxWidth().background(colors.card).navigationBarsPadding(),horizontalArrangement=Arrangement.SpaceEvenly){pages.forEachIndexed{i,s->T(s,14,page==i,if(page==i)a else muted,Modifier.clickable{page=i}.padding(14.dp))}}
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
      active!=null->Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pad).padding(horizontal=12.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
       val acc=accounts.first{it.slot==active.slot}
       var details by remember(open){mutableStateOf(false)}
       T(active.title,22,true,lines=10)
       Row(verticalAlignment=Alignment.CenterVertically){T(senderLabel(active.from),16,true,a,Modifier.weight(1f));T(stamp(active.time),12,c=muted);Action(if(details)"收起" else "详情"){details=!details}}
       if(details){T(active.from,14,c=muted,lines=6);T("收件账户：${acc.address}",14,c=muted,lines=3)}
       if(note.isNotEmpty())T(note,14,c=muted,lines=3)
       val markup=active.html
       MailChoices(moreActions,"邮件操作",listOf(if(active.unread)"标为已读" else "标为未读","转发",if(showFiles)"隐藏附件入口" else "查看附件",if(rich)"纯文本" else "排版","重新获取图文"),null,{moreActions=false}){i->
        when(i){
         0->update(active.copy(unread=!active.unread))
         1->if(active.body!=null)editor=EditDraft(acc,respond(active,true)) else note="请先下载正文"
         2->showFiles=!showFiles
         3->{translating=false;rich=!rich}
         4->{translating=false;rich=true;sync(id=active.uid)}
        }
       }
       if(showFiles)IncomingFiles(acc,active,stores,!busy)
       if(active.body==null)Action("下载正文",!busy){sync(id=active.uid)} else if(translating)TranslationPanel(vault,acc,active.body,markup,size,"简体中文") else {
        if(markup==null||markup.isNotBlank()&&!markup.startsWith("<!--sx3-->"))Action("重新获取图文",!busy){sync(id=active.uid)}
        if(rich&&!markup.isNullOrBlank())HtmlReader(markup,size,{rich=false}) else androidx.compose.foundation.text.selection.SelectionContainer{T(active.body,size,lines=Int.MAX_VALUE)}
       }
      }
      page==0->{
       val groups = remember(inboxRows, filter, search) { inboxGroups(inboxRows, filter, search) }
       val mailboxInfo = remember(selected, user, unreadCount, last) {
           val label = if (selected < 0) "全部账户" else user.substringBefore('@')
           val updated = if (last > 0L) "上次刷新 ${stamp(last)}" else "仅手动收信"
           "$label · $unreadCount 封未读 · $updated"
       }
       val headline = if (note.isNotEmpty() && (!busy || loadingOlder)) note else mailboxInfo
       val pulling=busy && note=="正在收信…" && !loadingOlder
       val pullState=androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
       // Post-scroll: list -> COUI title expansion -> guard -> pull-to-refresh.
       // Read live offsets here, not a snapshot taken before this drag delta.
       val canPull=remember(list,header,busy,searching,user){
        { !busy && !searching && user.isNotEmpty() && !list.canScrollBackward &&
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
        onRefresh={if(canPull())sync()},modifier=Modifier.fillMaxSize()
       ){
        androidx.compose.foundation.lazy.LazyColumn(
            state = list,
            modifier = Modifier.nestedScroll(refreshGate).nestedScroll(header.nestedScrollConnection)
                .fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = inset
        ) {
            item(key = "inbox-header", contentType = "header") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(headline, 13, c = muted, m = Modifier.weight(1f).padding(8.dp))
                    if (android.os.Build.VERSION.SDK_INT < 34) {
                        Action(if (user.isEmpty()) "添加邮箱" else "写信", !busy, primary = true) { write() }
                    }
                }
                InboxFilters(selected = filter, onSelect = { filter = it })
                InboxRefresh(pullState, pulling, canPull)
            }
            if (groups.isEmpty()) item(key = "inbox-empty", contentType = "empty") {
                T(if (user.isEmpty()) "支持 QQ、网易 163 和 Gmail。" else "暂无匹配的本地邮件",
                    15, c = muted, m = Modifier.padding(18.dp))
            }
            groups.forEach { (title, itemsInDay) ->
                item(key = "day:$title", contentType = "day") {
                    T(title, 14, true, muted, Modifier.padding(10.dp))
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
                    Item(modifier = surface.background(colors.card), enabled = !busy, contentPadding = InboxPadding, onClick = {
                        open = x.identity
                        val mark = auto && x.unread
                        val oldImages = x.html?.let { it.isNotBlank() && !it.startsWith("<!--sx3-->") } ?: true
                        if (x.body == null || (oldImages && prefs.getInt("remoteImages", 2) == 2)) {
                            sync(id = x.uid, mark = mark)
                        } else if (mark) update(x.copy(unread = false))
                    }) { Column { InboxSummary(row, title == "更早", preview) } }
                }
            }
            if (more) item(key = "inbox-more", contentType = "more") {
                Action("加载更早邮件", !busy) { sync(older = true) }
            }
            item(key = "inbox-end", contentType = "spacer") { Spacer(Modifier.height(16.dp)) }
        }
       }
      }
      else->key(page,aiPage,visit){val sectionPad=remember(behavior.state,pad,density){behavior.state.contentPadding(pad,density)}
       Column(Modifier.fillMaxSize().couiVerticalScroll(sectionScroll).padding(sectionPad).padding(bottom = CouiPageDefaults.groupSpacing)){
       if(note.isNotEmpty() && !detail)T(note,14,c=muted,m=Modifier.padding(horizontal=24.dp,vertical=8.dp),lines=3)
       when(page){
        1->{
         Group { listOf("收件箱","未读","星标").forEachIndexed{i,s->
          if(i>0)Divider()
          Item(onClick={filter=i;search="";page=0},trailing={Text(text=listOf(rows.size,rows.count{it.unread},rows.count{it.star})[i].toString(),kind=CouiTextKind.ItemValue,color=muted)}){Text(text=s,kind=CouiTextKind.ItemTitle)}
         }}
         MailGroup{ DraftList(vault,accounts,!busy){editor=it} }
        }
        2->if(visit!=null){
            AccountSetup(visit,busy,note,google={authorize()},submit={addr,secret->submitAccount(visit,addr,secret)})
        } else {
            AccountList(accounts,selected,!busy,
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
                        job("移除中…",done={if(it.isEmpty() && selected==acc.slot){selected=-1;search=""}}){
                            check(stores.load().matchingAccount(acc)!=null)
                            vault.removeAccount(acc.owner);stores.db(acc.slot).wipe();""
                        }
                    }
                })
        }
        3->if(aiPage){TranslationSettings(vault)}else{
         Group(title="收信与缓存"){
          PageLimit(count, !busy) { value ->
              count = value
              prefs.edit().putInt("count", value).apply()
          }
          Divider()
         Setting("收信时同时缓存正文",eager,"关闭后，点开邮件时再下载正文"){eager=it;prefs.edit().putBoolean("eager",it).apply()}
         Divider()
         Setting("显示已缓存摘要",preview){preview=it;prefs.edit().putBoolean("preview",it).apply()}
         Divider()
         Setting("打开时本地标为已读",auto){auto=it;prefs.edit().putBoolean("autoRead",it).apply()}
         }
         Group(title="正文显示"){
         val sizes = remember { listOf(15,17,20) }
         Box(Modifier.fillMaxWidth().padding(16.dp)){MailSegments(sizes.map { "${it}号" }, sizes.indexOf(size).takeIf { it >= 0 } ?: 1) { index ->
             size = sizes[index]; prefs.edit().putInt("textSize",size).apply()
         }}
         T("正文大小预览",size,m=Modifier.padding(start=16.dp,bottom=16.dp))
         Divider()
         var imageMode by remember{mutableIntStateOf(prefs.getInt("remoteImages",2))}
         ImagePreference(imageMode){imageMode=it;prefs.edit().putInt("remoteImages",it).apply()}
         }
         Group(title="翻译"){Item(onClick={aiPage=true},trailing={PreferenceArrow()}){Text(text="邮件翻译",kind=CouiTextKind.ItemTitle)}}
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
private val InboxPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
private fun navIcon(i:Int):ImageVector {
 val d=listOf("M3 5H21V19H3Z M3 6L12 13L21 6","M2 6V4H9L12 7H22V20H2Z M2 10H22","M8 7A4 4 0 1 1 16 7A4 4 0 1 1 8 7 M4 21C4 12 20 12 20 21Z","M3 7H7M13 7H21 M7 7A3 3 0 1 1 13 7A3 3 0 1 1 7 7 M3 17H11M17 17H21 M11 17A3 3 0 1 1 17 17A3 3 0 1 1 11 17")[i]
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
private fun InboxSummary(row: InboxRow, older: Boolean, preview: Boolean) {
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

@Composable
private fun InboxFilters(selected: Int, onSelect: (Int) -> Unit) {
    val labels = remember { listOf("全部", "未读", "星标") }
    if (android.os.Build.VERSION.SDK_INT < 34) {
        MailSegments(labels, selected, onSelect)
        return
    }
    val tabs = remember(labels) { labels.mapIndexed { index, label -> CouiChipTabItem(index, label) } }
    val backdrop = rememberCouiBackdrop()
    val accent = colors.accentOnSurface
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 2.dp)) {
        // Keep the chip row outside its own sampling layer inside Scaffold content.
        Box(Modifier.matchParentSize().couiBackdrop(backdrop).background(colors.background))
        ChipTabRow(
            modifier = Modifier.fillMaxWidth(),
            items = tabs,
            selectedKey = selected,
            onSelectedKeyChange = { key -> onSelect(key as Int) },
            backdrop = backdrop,
            selectedColor = accent.copy(alpha = .14f),
            selectedContentColor = accent,
        )
    }
}
internal fun readerIcon(i:Int,star:Boolean):ImageVector{
 val path=listOf("M10 5L3 11L10 17V13Q18 13 21 20Q21 9 10 9Z","M12 2L15 9L22 10L17 15L18 22L12 18L6 22L7 15L2 10L9 9Z","M2 6H14M8 3V6M12 6Q10 14 3 17M5 9L11 15M12 21L17 9L22 21M14 17H20","M5 12H5.5M12 12H12.5M19 12H19.5")[i]
 return ImageVector.Builder("action$i",24.dp,24.dp,24f,24f).addPath(pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(path).toNodes(),fill=if(i==1&&star)SolidColor(Color.Black) else null,stroke=SolidColor(Color.Black),strokeLineWidth=if(i==3)3f else 1.8f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
}
internal fun composeIcon()=ImageVector.Builder("compose",24.dp,24.dp,24f,24f).addPath(
 pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString("M12 4V20M4 12H20").toNodes(),stroke=SolidColor(Color.White),strokeLineWidth=2f,strokeLineCap=StrokeCap.Round).build()
