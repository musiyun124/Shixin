package app.shixin.mail
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.rememberCouiImeInsets
import com.itos.coui.layout.Group
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.navigation.CouiNavigationBarAction
import com.itos.coui.navigation.CouiNavigationBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.vector.*
import android.os.Bundle
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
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

/** Presentation only. The settled pager page still owns both engines and their effects. */
private class ReaderTranslationDisplay(val language: String, val engine: String?, val requested: Boolean) {
    var attached = false
    var picker by mutableStateOf<ReaderLanguageOpening?>(null)
    var original by mutableStateOf(false)
    var readiness by mutableStateOf(ReaderTranslationReadiness.PENDING)
}

class MainActivity: ComponentActivity(){
 private val startupModel by lazy(LazyThreadSafetyMode.NONE) {
  ViewModelProvider(this)[MailStartupViewModel::class.java]
 }
 private lateinit var stores: Accounts
 private val pendingOpen = mutableStateOf<Int?>(null)
 private fun handleOpenIntent(intent: Intent?) {
  val slot = intent?.getIntExtra("open_slot", Int.MIN_VALUE) ?: return
  if (slot != Int.MIN_VALUE) {
   pendingOpen.value = slot
   intent.removeExtra("open_slot")
  }
 }
 override fun onNewIntent(intent: Intent) {
  super.onNewIntent(intent)
  setIntent(intent)
  handleOpenIntent(intent)
 }
 override fun onCreate(state:Bundle?){
  super.onCreate(state);enableEdgeToEdge()
  handleOpenIntent(intent)
  val prefs=getSharedPreferences("sample",MODE_PRIVATE)
  // Persist the last uncaught crash stack to filesDir/crash-last.txt (overwritten)
  // so a release-device crash can be inspected without adb logcat. Writing is
  // wrapped in runCatching and the original handler always runs afterwards.
  val _ = runCatching {
   val previousCrashHandler=Thread.getDefaultUncaughtExceptionHandler()
   Thread.setDefaultUncaughtExceptionHandler { thread,failure ->
    val _ = runCatching {
     val stamp=java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS",java.util.Locale.US)
      .format(java.util.Date())
     java.io.File(filesDir,"crash-last.txt").writeText(
      "time="+stamp+"\nthread="+thread.name+"\n"+android.util.Log.getStackTraceString(failure)
     )
    }
    if(previousCrashHandler!=null)previousCrashHandler.uncaughtException(thread,failure)
    else{
     android.util.Log.e("ShixinCrash","uncaught exception in "+thread.name,failure)
     android.os.Process.killProcess(android.os.Process.myPid())
     Runtime.getRuntime().exit(10)
    }
   }
  }
  if(!prefs.getBoolean("imageDefaultV2",false)){
   val edit=prefs.edit().putBoolean("imageDefaultV2",true)
   if(prefs.getInt("remoteImages",2)==0)edit.putInt("remoteImages",2)
   edit.apply()
  }
  stores=startupModel.stores
  val vault=LocalVault.get(applicationContext)
  setContent { MailWindow {
   val a=colors.accentOnSurface;val muted=colors.onSurfaceVariant
   val toast=LocalShixinToast.current
   val contactHomeState=remember{ContactHomeState()}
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
   var threadKey by remember{mutableStateOf<String?>(null)}
   var threadSelection by remember(threadKey){mutableStateOf<Set<Long>?>(null)}
   var contactOverlay by remember { mutableStateOf<MailContact?>(null) }
   var previewMail by remember { mutableStateOf<Letter?>(null) }
   // Reuse only a gate-accepted disk snapshot, never an optimistic UI snapshot. A stale
   // baseline still enables incremental IO, but cannot open any business surface (notably
   // after the last account was removed). A fresh process starts unknown, not empty/loaded.
   val startup = remember { startupModel.retained.presentation(MailDataBus.version.value) }
   var baseline by remember { mutableStateOf(startup.baseline) }
   var snapshot by remember { mutableStateOf(startup.baseline.snapshot) }
   var ready by remember { mutableStateOf(startup.ready) }
   var initialAttempt by remember { mutableIntStateOf(0) }
   val reloadGate = remember(initialAttempt) {
       MailReloadGate(initialMailReloadVersion(baseline.version, MailDataBus.version.value, ready))
   }
   val settingsOptimism = remember { mutableStateOf(AccountSettingsOptimismState()) }
   fun applyLoadedSnapshot(next: InboxSnapshot, version: Long) {
       if (version < baseline.version) return
       if (!startupModel.retained.acceptDiskSnapshot(next, version)) return
       snapshot = next
       baseline = startupModel.retained.baseline
       settingsOptimism.value = settingsOptimism.value.reconcile(
           next.accounts.associate { it.settingsKey() to it.settings },
           version
       )
   }
   var optimisticEpoch by remember { mutableLongStateOf(0L) }
   var optimisticOps by remember { mutableIntStateOf(0) }
   val orderMutex = remember { Mutex() }
   // Writes outlive the reader route. A rapid change or reopen must see the latest choice.
   val readerLanguageMutex = remember { Mutex() }
   val accounts = snapshot.accounts
   val contactCanCreate = canCreateContact(accounts.size)
   val contactStore = rememberContactStore(vault)
   val noticeResolverState = remember { mutableStateOf<NoticeResolver?>(null) }
   LaunchedEffect(snapshot.accounts, contactStore.notices) {
       val accountsNow = snapshot.accounts
       val overrides = contactStore.notices
       noticeResolverState.value = withContext(Dispatchers.Default) {
           buildNoticeResolver(accountsNow, overrides)
       }
   }
   val noticeResolver = noticeResolverState.value ?: remember { buildNoticeResolver(emptyList(), NoticeOverrides()) }
   val contactBook = contactStore.book
   val ownAddresses = remember(accounts) { accounts.mapTo(hashSetOf()) { it.address.lowercase() } }
   val syncStatusStore = remember { MailSyncStatusStore.get(applicationContext) }
   var syncStatuses by remember { mutableStateOf(emptyMap<String, MailSyncStatus>()) }
   LaunchedEffect(syncStatusStore) {
       syncStatusStore.states.collectLatest { syncStatuses = it }
   }
   var selected by remember{mutableIntStateOf(-1)}
   var pendingRefresh by remember{mutableIntStateOf(0)}
   val scopeSlot=remember(snapshot, selected) { validMailboxScope(accounts, selected) }
   var accountForm by remember { mutableStateOf<AccountFormTarget?>(null) }
   val onboardingForm = remember { AccountFormTarget() }
   var accountSlot by remember { mutableStateOf<Int?>(null) }
   var providerEdit by remember { mutableStateOf<Engine?>(null) }
   val visible = remember(snapshot, scopeSlot) { accounts.filter { scopeSlot < 0 || it.slot == scopeSlot } }
   val scopeLetters = remember(snapshot, scopeSlot) { snapshot.lettersFor(scopeSlot) }
   val threadRowsState by produceState<Pair<String, List<InboxRow>>?>(null, snapshot, scopeSlot, filter, if (filter == MailTab.VIP) contactBook else null, threadKey) {
       val key = threadKey
       if (key == null) { value = null; return@produceState }
       value = withContext(Dispatchers.Default) {
           val filterId = filter.inboxFilter
           val book = if (filter == MailTab.VIP) contactBook else null
           val format = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
           val rows = scopeLetters.asSequence().filter { mail ->
               subjectKey(mail.title) == key && (filterId == null || matchesInboxFilter(mail, filterId, book))
           }.map { mail -> InboxRow(mail, inboxRowStamp(mail.time, format)) }.toList()
           key to rows
       }
   }
   val contactRecent by produceState<RecentContactsResult?>(null, snapshot, scopeSlot) {
       val source = snapshot
       val slot = scopeSlot
       val contacts = if (source.accounts.isNotEmpty()) {
           withContext(Dispatchers.Default) { recentContacts(source.accounts, slot) }
       } else emptyList()
       value = RecentContactsResult(source, slot, contacts)
   }
   val recentMatch = contactRecent?.takeIf { it.snapshot === snapshot && it.slot == scopeSlot }
   val recentReady = recentMatch != null
   val recentList = recentMatch?.contacts.orEmpty()
   // Prewarm the contact-home indices at the root so the first visit to the
   // contacts tab already has rows: the page used to build them only when it was
   // first composed, so the first frame was an empty list that then re-anchored
   // to the trailing spacer and flashed a frame. ContactsPage keeps its own
   // LaunchedEffect calls; both are idempotent and share the same state.
   val contactScope = remember(accounts, scopeSlot) { contactScopeKey(accounts, scopeSlot) }
   LaunchedEffect(contactHomeState, contactStore.ready, contactBook.people) {
       contactHomeState.syncSaved(contactStore.ready, contactBook.people)
   }
   LaunchedEffect(contactHomeState, contactStore.ready, recentReady, contactScope, recentList, contactBook.people) {
       contactHomeState.syncRecent(contactStore.ready, recentReady, contactScope, recentList, contactBook.people)
   }
   val rows = scopeLetters
   val unreadCount = remember(snapshot, scopeSlot) { rows.count { it.unread } }
   val user=visible.firstOrNull()?.address.orEmpty()
   val more=visible.any{it.more};val last=visible.minOfOrNull{it.last}?:0L
   fun choose(slot:Int){
       selected=slot;page=0;filter=MailTab.ALL;accountForm=null;open=0L
       previewMail=null;contactOverlay=null;threadKey=null;threadSelection=null
       while(stack.size>1)stack.removeAt(stack.lastIndex)
   }
   var busy by remember{mutableStateOf(startup.busy)};var note by remember{mutableStateOf("")}
   var accountSetupInFlight by remember{mutableStateOf(false)}
   var imapSetupStage by remember{mutableStateOf(ImapSetupStage.IDLE)}
   var imapVerifyVisit by remember{mutableStateOf<AccountFormTarget?>(null)}
   var newImapSyncNoticeState by remember{mutableStateOf<NewImapSyncNotice?>(null)}
   val entryState = appEntryState(ready, busy, accounts.size)
   val showStartupLoading = rememberDelayedLoading(entryState == AppEntryState.LOADING, initialAttempt)
   val notifyPermission = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()){ granted ->
       if(!granted) note="未授予通知权限，无法显示新邮件通知"
       val _ = runCatching { MailAlertController.apply(applicationContext) }
   }
   var loadingOlder by remember{mutableStateOf(false)}
   var olderScope by remember{mutableStateOf<LocalOlderScope?>(null)}
   var olderToken by remember{mutableIntStateOf(0)}
   var olderActiveToken by remember{mutableIntStateOf(0)}
   var olderSyncResult by remember{mutableStateOf<OlderSyncResult?>(null)}
   // 0 idle, 1 inbox/older refresh, 2 single-mail body download, 3 other job.
   var activeKind by remember{mutableStateOf(0)}
   var activeJob by remember{mutableStateOf<kotlinx.coroutines.Job?>(null)}
   val activeSeq=remember{intArrayOf(0)}
   val mailReady=ready && (!busy || activeKind==1 || activeKind==2)
   fun interruptSync(cancelDownload:Boolean){
       val active=activeKind
       if(active==0)return
       if(active==1 || (cancelDownload && active==2)){
           activeSeq[0]++
           activeJob?.cancel()
           activeJob=null
           if(active==1 && loadingOlder) olderScope?.let{ olderSyncResult=OlderSyncResult(it,olderActiveToken,OlderPullOutcome.Cancelled) }
           activeKind=0
           busy=false
           loadingOlder=false
           olderScope=null
           if(active==1)note=""
       }
   }
   var count by remember { mutableIntStateOf(pageSize(prefs.getInt("count", 50))) }
   var preview by remember{mutableStateOf(prefs.getBoolean("preview",true))}
   var auto by remember{mutableStateOf(prefs.getBoolean("autoRead",true))}
   var autoHideBar by remember{mutableStateOf(prefs.getBoolean("autoHideBar",false))}
   var groupBySubject by remember{mutableStateOf(prefs.getBoolean("groupBySubject",false))}
   var barVisible by remember{mutableStateOf(true)}
   var predictiveBack by remember{mutableStateOf(prefs.getBoolean("predictiveBack",true))}
   var backPreset by remember{mutableStateOf(prefs.getString("backPreset","chatgpt") ?: "chatgpt")}
   val size=17
   var search by remember{mutableStateOf("")}
   val scope=rememberCoroutineScope();val list=androidx.compose.foundation.lazy.rememberLazyListState()
   val pager=remember(scopeSlot,filter,count,groupBySubject,if(filter==MailTab.VIP) contactBook else null){
       filter.inboxFilter?.let{ LocalInboxPager(emptyList(),it,contactBook,groupBySubject,pageSize(count)) }
   }
   var localPageData by remember(pager){mutableStateOf<InboxPageData?>(null)}
   var localPageSnapshot by remember(pager){mutableStateOf<InboxSnapshot?>(null)}
   var localPageRequest by remember(pager){mutableIntStateOf(1)}
   var localPageLoading by remember(pager){mutableStateOf(pager!=null)}
   LaunchedEffect(pager,snapshot,scopeSlot,localPageRequest,ready){
       // A stale retained baseline is for incremental disk IO only. Do not prefill the
       // first visible list from accounts that the authoritative reload may remove.
       if(!ready)return@LaunchedEffect
       val active=pager ?: return@LaunchedEffect
       val source=snapshot
       localPageLoading=true
       try{
           val data=withContext(Dispatchers.Default){
               val updated=active.updateSource(source.lettersFor(scopeSlot))
               if(active.loadedPages==0 && active.totalMails>0) active.ensurePages(1)
               else if(localPageRequest>active.loadedPages) active.ensurePages(localPageRequest)
               else updated
           }
           localPageData=data
           localPageSnapshot=source
       }finally{
           localPageLoading=false
       }
   }
   val preloadDue by remember(pager,localPageData,localPageLoading){
       derivedStateOf{
           pager!=null && localPageData?.hasMore==true && !localPageLoading &&
               inboxPreloadDue(list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1,list.layoutInfo.totalItemsCount)
       }
   }
   LaunchedEffect(preloadDue,localPageData?.loadedPages){
       if(preloadDue) localPageRequest=maxOf(localPageRequest,(localPageData?.loadedPages ?: 0)+1)
   }
   val syncMutex=remember{Mutex()}
   class SettingsOwnerMutexes(private val limit:Int=10) {
    private val guard=Any()
    private val entries=LinkedHashMap<String,Mutex>(16,0.75f,true)
    private val users=HashMap<String,Int>()
    suspend fun <T> withOwner(owner:String,block:()->T):T {
     val mutex=synchronized(guard){
      val existing=entries[owner]
      if(existing!=null){
       users[owner]=(users[owner]?:0)+1
       existing
      }else{
       val created=Mutex()
       entries[owner]=created
       users[owner]=1
       trimLocked()
       created
      }
     }
     try{
      return mutex.withLock{block()}
     }finally{
      synchronized(guard){
       val left=(users[owner]?:1)-1
       if(left<=0)users.remove(owner)else users[owner]=left
       trimLocked()
      }
     }
    }
    private fun trimLocked(){
     if(entries.size<=limit)return
     val iterator=entries.entries.iterator()
     while(entries.size>limit && iterator.hasNext()){
      val e=iterator.next()
      if((users[e.key]?:0)<=0)iterator.remove()
     }
    }
   }
   val settingsSideEffectLocks=remember{SettingsOwnerMutexes()}
   val settingsRunner=remember{
    AccountSettingsSaveRunner(
     scope=scope,
     currentState={settingsOptimism.value},
     updateState={transform->settingsOptimism.value=transform(settingsOptimism.value)},
     save={key,edit->
      withContext(Dispatchers.IO){
       try{
        val owner=fingerprint(key.slot.toString(),key.address)
        val run=MailSyncCoordinator.run(owner,SyncPolicy.WAIT){
         finishSettingsSave(
          persist={stores.db(key.slot).saveAccountSettingsPatch(key.address,edit.patch,key.oauth,key.generation)},
          postSave={persisted->MailRouting.put(key.address,persisted.current)}
         )
        }
        when(run){
         is SyncRun.Completed->run.value
         SyncRun.Skipped->SettingsSaveResult.NotSaved(SETTINGS_SYNC_BUSY_MESSAGE,retryable=true)
        }
       }catch(e:CancellationException){throw e}
       catch(e:Exception){settingsSaveFailureResult(e)}
      }
     },
     onSaved={key,edit,saved->
      val stateAfter=settingsOptimism.value
      if(stateAfter.accounts.containsKey(key)){
       val patch=edit.patch
       val field=patch.field
       saved.sideEffectWarning?.let{note=it}
       val before=saved.before ?: stateAfter.committedExcluding(key,edit.revision,AccountSettings())
       val after=stateAfter.displayFor(key,before)
       try{
        if(shouldPromptNotificationPermission(field,before,after,canPostNotifications(applicationContext),android.os.Build.VERSION.SDK_INT)){
         notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
       }catch(e:CancellationException){throw e}
       catch(e:Exception){
        note=SETTINGS_SIDE_EFFECT_FAILED_MESSAGE
       }
       if(settingsFieldAffectsAlertService(field)){
        val owner=fingerprint(key.slot.toString(),key.address)
        scope.launch{
         var failed=false
         try{
          withContext(Dispatchers.IO){ settingsSideEffectLocks.withOwner(owner){
           val run=MailSyncCoordinator.run(owner,SyncPolicy.WAIT){
            val meta=stores.db(key.slot).info()
            val ident=accountIdentity(meta)
            val matches=settingsIdentityMatches(ident,key.address,key.oauth,key.generation)
            if(!matches) null
            else{
             val current=AccountSettings.from(meta,key.address,key.oauth)
             val decision=settingsSideEffectDecision(field,current,true)
             if(decision!=null){
              if(decision.syncMode!=null){
               try{MailSyncStatusStore.get(applicationContext).setSyncMode(owner,decision.syncMode)}
               catch(e:CancellationException){throw e}
               catch(e:Exception){failed=true}
              }
              if(decision.suppressPending){
               try{suppressAccountPendingAlerts(applicationContext,owner)}
               catch(e:CancellationException){throw e}
               catch(e:Exception){failed=true}
              }
             }
             decision
            }
           }
           val decision=when(run){
            is SyncRun.Completed->run.value
            SyncRun.Skipped->{failed=true;null}
           }
           if(decision?.refreshAlerts==true){
            try{MailAlertController.apply(applicationContext)}
            catch(e:CancellationException){throw e}
            catch(e:Exception){failed=true}
           }
          } }
         }catch(e:CancellationException){throw e}
         catch(e:Exception){failed=true}
         if(failed)note=SETTINGS_SIDE_EFFECT_FAILED_MESSAGE
        }
       }
      }
     },
     onFailed={key,_,result->
      if(settingsOptimism.value.accounts.containsKey(key))note=result.message
     },
     onCallbackFailed={key,edit,phase,error->
      val field=edit.patch.field
      val owner=fingerprint(key.slot.toString(),key.address)
      val errorName=error.javaClass.simpleName
       .filter{it in 'A'..'Z'||it in 'a'..'z'||it in '0'..'9'||it=='_'||it=='$'}
       .take(80)
       .ifEmpty{"Exception"}
      val safePhase=when(phase){"onSaved","onFailed"->phase;else->"unknown"}
      android.util.Log.w("ShixinSettings","settings callback failed phase=$safePhase field=${field.name} owner=$owner error=$errorName")
      if(settingsOptimism.value.accounts.containsKey(key) &&
       stack.lastOrNull()=="account-settings" &&
       accountSlot==key.slot &&
       snapshot.accounts.firstOrNull{it.slot==key.slot}?.settingsKey()==key){
       note=if(phase=="onSaved")"设置已保存，但回调异常，请重新打开设置确认" else "设置未保存，请重试"
      }
     }
    )
   }
   LaunchedEffect(Unit) {
       withContext(Dispatchers.IO) { val _ = runCatching { MailAlertController.apply(applicationContext) } }
   }
   // A stream of newer bus versions may keep rejecting reads without ever reaching
   // GIVE_UP. Bound each post-publication wait, including a manual local retry.
   if(!ready && busy && newImapSyncNoticeState!=null){
    val attempt=initialAttempt
    LaunchedEffect(attempt){
     delay(15_000L)
     if(attempt==initialAttempt && !ready && activeKind==0)busy=false
    }
   }
   LaunchedEffect(reloadGate){
    val gate=reloadGate
    // Publish committed headers during a refresh, without waiting for other accounts,
    // reconciliation or transport close. Older paging still needs its stable baseline.
    // Recheck after IO too: setup, a page request or an optimistic edit can start meanwhile.
    fun reloadBlocked()=syncMutex.isLocked || (activeKind==1 && loadingOlder) || optimisticOps>0 || accountSetupInFlight
    MailDataBus.version.collectLatest{v->
     gate.observe(v)
     while(gate.pendingVersion!=null){
      val blocked=reloadBlocked()
      val request=gate.begin(optimisticEpoch,blocked)
      if(request==null){
       if(blocked){delay(50);continue}
       break
      }
      val base=baseline
      val loaded=try{
       withContext(Dispatchers.IO) { stores.snapshot(base,request.version) }
      }catch(e:CancellationException){
       gate.abandon(request)
       throw e
      }catch(e:Exception){
       null
      }
      when(gate.finish(request,loaded!=null,optimisticEpoch,MailDataBus.version.value,blocked=reloadBlocked())){
       ReloadOutcome.APPLIED->if(loaded!=null){
        applyLoadedSnapshot(loaded,request.version)
        if(!ready && activeKind==0) busy=false
        ready=true
       }
       ReloadOutcome.RETRY_NOW->continue
       ReloadOutcome.RETRY_LATER->delay(200)
       ReloadOutcome.GIVE_UP->{
        if(!ready && activeKind==0) busy=false
        break
       }
      }
     }
    }
   }
   val pages=listOf("收件箱","联系人","设置")
   fun job(message:String,kind:Int=3,done:(String)->Unit={},failed:(()->Unit)?=null,accountSetup:Boolean=false,firstSetup:Boolean=false,newImap:Boolean=false,action:suspend ()->String){
    if(busy)return
    val seq=++activeSeq[0]
    val jobEpoch=optimisticEpoch
    val base=baseline
    busy=true;note=message;activeKind=kind
    if(accountSetup)accountSetupInFlight=true
    // Enter try/finally before a same-frame back gesture can cancel verification.
    val start=if(newImap)kotlinx.coroutines.CoroutineStart.UNDISPATCHED else kotlinx.coroutines.CoroutineStart.DEFAULT
    activeJob=scope.launch(start=start){
     var reloadFirstAccount=false
     try{
      val (messageResult,result) = withContext(Dispatchers.IO) {
         val msg=action()
         val version=MailDataBus.version.value
         // New IMAP returns an empty message only after publication. Failed checks
         // need no disk read; a missed post-commit reload is retried by the bus.
         val loaded=if(newImap && msg.isNotEmpty())null else try{stores.snapshot(base,version)}
          catch(e:CancellationException){throw e}
          catch(e:Exception){if(newImap)null else throw e}
         msg to loaded?.let{Triple(jobEpoch,it,version)}
      }
      if(seq!=activeSeq[0])return@launch
      if(result!=null){
       val accepted=reloadGate.tryApplySnapshot(
           capturedVersion=result.third,
           latestBusVersion=MailDataBus.version.value,
           capturedEpoch=result.first,
           epoch=optimisticEpoch,
           optimisticBusy=optimisticOps>0
       )
       if(accepted){applyLoadedSnapshot(result.second,result.third);ready=true}
      }
      // Publication succeeded but the gate has not supplied the first account yet.
      // The old empty snapshot is no longer permission to offer another login.
      reloadFirstAccount=newImap && firstSetup && messageResult.isEmpty() && snapshot.accounts.isEmpty()
      note = messageResult
      done(messageResult)
     }catch(e:CancellationException){throw e}
     catch(e:MoveProblem){if(seq==activeSeq[0]){note=e.hint;failed?.invoke()}}
     catch(e:NeedsConsent){if(seq==activeSeq[0]){note=if(firstSetup)"Gmail 授权不足，请在本页重新授权后重试" else "Gmail 写入权限不足，请在「设置 → 我的邮箱」中重新授权";failed?.invoke()}}
     catch(e:javax.mail.AuthenticationFailedException){if(seq==activeSeq[0]){note=if(firstSetup)"登录失败，请检查邮箱地址和授权码后重试" else "登录失败，请在「设置 → 我的邮箱」中更新授权码";failed?.invoke()}}
     catch(e:Exception){if(seq==activeSeq[0]){note=if(firstSetup)"操作失败，请检查网络、邮箱地址和授权码后重试" else "操作失败，请检查网络、授权码或缓存后重试";failed?.invoke()}}
     finally{
      if(seq==activeSeq[0]){
       activeKind=0;activeJob=null;loadingOlder=false;olderScope=null
       if(accountSetup){accountSetupInFlight=false;imapSetupStage=ImapSetupStage.IDLE;imapVerifyVisit=null}
       if(reloadFirstAccount){ready=false;initialAttempt++}
       // Only a committed first setup may hand busy off to the startup reload gate.
       busy=reloadFirstAccount
      }
     }
    }
   }
   fun cancelNewAccountVerification(visit:AccountFormTarget, exit:Boolean){
    if(!imapSetupCanCancel(imapSetupStage,busy,imapVerifyVisit===visit))return
    imapSetupStage=ImapSetupStage.IDLE
    imapVerifyVisit=null
    activeJob?.cancel()
    if(exit){
     note=""
     if(stack.lastOrNull()=="account-form"){
      pop()
      if(accountForm===visit)accountForm=null
     }else if(entryState==AppEntryState.ADD_ACCOUNT){
      this@MainActivity.finish()
     }
    }else{
     note="已取消验证，可修改后重试"
    }
   }
   fun launchNewImapBackgroundSync(success:ImapSetupSuccess, limit:Int){
    val pending=NewImapSyncNotice(success.slot,success.identity,"正在同步新邮箱…")
    newImapSyncNoticeState=pending
    scope.launch{
     val published=kotlinx.coroutines.withTimeoutOrNull(15_000L){
      snapshotFlow{snapshot.accounts.any(pending::matchesAccount)}.first{it}
     } ?: false
     val message=if(!published)NEW_IMAP_FIRST_SYNC_RETRY else try{
      stores.syncNewImapAccount(success.slot,success.identity,limit)
     }catch(e:CancellationException){throw e}
     catch(e:Exception){NEW_IMAP_FIRST_SYNC_RETRY}
     // A manual refresh or a subsequent setup may already have replaced this notice.
     if(newImapSyncNoticeState===pending){
      newImapSyncNoticeState=if(message.isEmpty())null else pending.copy(message=message)
     }
    }
   }
   fun finishGoogle(token:String?){
    busy=false
    if(token.isNullOrEmpty()){note="未取得 Gmail 授权，请重试";return}
    val limit=pageSize(count)
    val visit = if(entryState==AppEntryState.ADD_ACCOUNT) onboardingForm else accountForm
    job("正在读取 Gmail…", done = { result ->
        if(result.isEmpty() && visit!=null && (accountForm===visit || visit===onboardingForm)){
            if(stack.lastOrNull()=="account-form")pop()
            if(accountForm===visit)accountForm=null
        }
    }, accountSetup = true, firstSetup = entryState==AppEntryState.ADD_ACCOUNT){
     try{
      val api=GoogleMail(token);val addr=api.address();val all=stores.headers()
      val existing=all.find{it.address.equals(addr,true)}
      if(existing!=null&&!existing.oauth)"该账号已用应用密码添加，未更改原账户"
      else{
       val slot=existing?.slot?:(0..all.size).first{i->all.none{it.slot==i}}
       val owner=fingerprint(slot.toString(),addr.lowercase())
       val run=MailSyncCoordinator.run(owner,SyncPolicy.WAIT){
        val db=stores.db(slot)
        val meta=db.info()
        val current=accountIdentity(meta)
        val pending=isSetupPending(meta)
        if(current!=null && !pending && !(current.user.equals(addr,true) && current.oauth)) "账户已变化"
        else if(current!=null && !pending){
         // Re-authorizing an existing account never adds the first-setup marker.
         val cfg=AccountSettings.from(meta,current.user,true)
         val _ = api.sync(db,addr,limit,false,cfg.autoCache,0,false,expected=current)
         ""
        }else{
         val identity=AccountIdentity(addr,true,newAccountGeneration())
         if(!AccountSetupClaims.claim(slot,identity.gen)) "账户正在添加，请稍后重试"
         else try{
          if(!db.beginPendingSetup(identity)) "账户已变化"
          else try{
           val _ = api.sync(db,addr,limit,false,AccountSettings.defaults(addr).autoCache,0,false,expected=identity,
            publish={if(!db.completeSetupPending(identity))throw AccountChanged()})
           ""
          }catch(e:AccountChanged){
           if(db.rollbackPendingSetup(identity))MailRouting.remove(addr)
           "账户已变化，请刷新"
          }catch(e:kotlinx.coroutines.CancellationException){
           if(db.rollbackPendingSetup(identity))MailRouting.remove(addr)
           throw e
          }catch(e:Exception){
           if(db.rollbackPendingSetup(identity))MailRouting.remove(addr)
           throw e
          }
         }finally{AccountSetupClaims.release(slot,identity.gen)}
        }
       }
       when(run){
        is SyncRun.Completed->run.value
        SyncRun.Skipped->"Gmail 正在同步，请稍后重试"
       }
      }
     }catch(e:kotlinx.coroutines.CancellationException){throw e}
     catch(e:NeedsConsent){"请确认 Gmail 读写授权及测试用户后重试"}catch(e:Exception){"Gmail 读取失败，请检查网络和授权后重试"}
    }
   }
   val google=remember{com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this@MainActivity)}
   val consent=rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()){r->
    if(r.resultCode!=android.app.Activity.RESULT_OK){busy=false;note="授权已取消，请重试"}
    else try{finishGoogle(google.getAuthorizationResultFromIntent(requireNotNull(r.data)).accessToken)}catch(e:Exception){busy=false;note="Google 授权失败，请重试"}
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
       else->"Google 授权失败，请检查 Play 服务、网络和测试账号后重试"
      }
     }catch(e:Exception){busy=false;note="授权失败，请检查 Play 服务及测试账号后重试"}
    }
   }
   fun submitNewImapAccount(visit:AccountFormTarget, address:String, secret:String, cfg:AccountSettings?, target:Account, limit:Int){
    val normalized=normalizeExplicitImapConfig(cfg ?: AccountSettings.defaults(address),address)
    if(normalized==null){note=ImapVerifyError.CONFIG.userMessage;return}
    val identity=AccountIdentity(target.address,false,newAccountGeneration())
    imapVerifyVisit=visit
    imapSetupStage=ImapSetupStage.VERIFYING
    job("正在验证邮箱服务器…", done = { result ->
        if(result.isEmpty()){
            if(accountForm===visit || visit===onboardingForm){
                if(stack.lastOrNull()=="account-form")pop()
                if(accountForm===visit)accountForm=null
                selected=-1;search=""
            }
            launchNewImapBackgroundSync(ImapSetupSuccess(target.slot,identity),limit)
        }
    }, accountSetup = true, firstSetup = entryState==AppEntryState.ADD_ACCOUNT, newImap = true) {
        if(!AccountSetupClaims.claim(target.slot,identity.gen))return@job "账户正在添加，请稍后重试"
        try{
            // The same form can be retried: reject callbacks from its previous IO job.
            val attempt=kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            val verification=verifyNewImapAccount(normalized,address,secret,onInbox={
                scope.launch(Dispatchers.Main){
                    if(attempt?.isActive==true && imapSetupCanCancel(imapSetupStage,busy,imapVerifyVisit===visit)){
                        note="正在检查收件箱…"
                    }
                }
            })
            if(verification !is ImapVerifyResult.Verified)return@job imapVerifyFailureMessage(verification)
            val commitReady=withContext(Dispatchers.Main){
                val active=if(entryState==AppEntryState.ADD_ACCOUNT)onboardingForm else accountForm
                val next=imapSetupBeginCommit(imapSetupStage)
                if(next==null || imapVerifyVisit!==visit || active!==visit ||
                    (entryState!=AppEntryState.ADD_ACCOUNT && stack.lastOrNull()!="account-form"))false
                else{imapSetupStage=next;note="正在保存账户…";true}
            }
            if(!commitReady)return@job "已取消验证"
            val checked=visit.resolve(stores.headers(),address)
            if(checked==null || checked.slot!=target.slot || checked.generation!=target.generation){
                return@job "账户已变化，请返回重新选择"
            }
            val db=stores.db(checked.slot)
            val owner=fingerprint(checked.slot.toString(),checked.address.lowercase())
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            // A UI teardown may cancel the caller, but not a pending disk transaction.
            withContext(kotlinx.coroutines.NonCancellable){
                val run=MailSyncCoordinator.run(owner,SyncPolicy.SKIP_IF_BUSY){
                    var published=false
                    try{
                        if(!db.beginPendingSetup(identity,secret))return@run "账户已变化，请返回重新选择"
                        db.saveAccountSettings(checked.address,normalized,false,identity.gen)
                        published=db.completeSetupPending(identity)
                        if(published) "" else "账户已变化，请刷新"
                    }finally{
                        if(!published && db.rollbackPendingSetup(identity))MailRouting.remove(checked.address)
                    }
                }
                when(run){
                    is SyncRun.Completed->run.value
                    SyncRun.Skipped->"账户正在同步，请稍后重试"
                }
            }
        }catch(e:CancellationException){throw e}
        catch(e:AccountChanged){"账户已变化，请刷新"}
        catch(e:Exception){"账户保存失败，请稍后重试"}
        finally{AccountSetupClaims.release(target.slot,identity.gen)}
    }
   }
   fun submitAccount(visit:AccountFormTarget, entered:String, password:String, cfg:AccountSettings?=null) {
    val activeForm = if(entryState==AppEntryState.ADD_ACCOUNT) onboardingForm else accountForm
    if (busy || activeForm !== visit) return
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
    val limit=pageSize(count)
    if (visit.isNew) {
        submitNewImapAccount(visit, address, secret, cfg, target, limit)
        return
    }
    job("正在验证邮箱…", done = { result ->
        if((accountForm === visit || visit === onboardingForm) && (result.isEmpty() || result.startsWith("已保存邮箱，"))) {
            if(stack.lastOrNull()=="account-form")pop()
            if(accountForm===visit)accountForm=null
        }
    }, accountSetup = true, firstSetup = entryState==AppEntryState.ADD_ACCOUNT) {
        val current=stores.headers()
        val checked=visit.resolve(current,address)
        if(checked==null || checked.slot!=target.slot || checked.generation!=target.generation) "账户已变化，请返回重新选择"
        else {
            val db=stores.db(checked.slot)
            val owner=fingerprint(checked.slot.toString(),checked.address.lowercase())
            val run=MailSyncCoordinator.run(owner,SyncPolicy.WAIT){
                val expected=AccountIdentity(checked.address,checked.oauth,checked.generation)
                if(db.identity()!=expected)
                    return@run "账户已变化，请返回重新选择"
                db.updateMeta{ meta ->
                    val ident=accountIdentity(meta)
                    if(ident!=expected || isSetupPending(meta)) throw AccountChanged()
                    meta.put("key",secret)
                }
                val form=cfg
                val saved=AccountSettings.from(db.info(),checked.address,false)
                val merged=if(form==null) saved else saved.copy(
                    imapHost=form.imapHost,
                    imapPort=form.imapPort,
                    imapSecurity=form.imapSecurity,
                    smtpHost=form.smtpHost,
                    smtpPort=form.smtpPort,
                    smtpSecurity=form.smtpSecurity
                )
                db.saveAccountSettings(checked.address,merged,false,checked.generation)
                val skipped=receive(db,checked.address,secret,limit,false,merged.autoCache,
                    expected=expected)
                if(skipped>0) "已保存邮箱，${skipped} 封正文暂不支持" else ""
            }
            when(run){
                is SyncRun.Completed->run.value
                SyncRun.Skipped->"账户正在同步，请稍后重试"
            }
        }
    }
   }
   fun sync(older:Boolean=false,id:Long=0,mark:Boolean=false,singleAccounts:List<Account> = accounts):Boolean{
    if(!canStartLocalSync(busy))return false
    val targets=when{
     id>0->singleAccounts.filter{it.slot==(open ushr 32).toInt()}
     older->visible.filter{it.more}
     else->visible
    }
    val limit=pageSize(count)
    val isOlder=older && id==0L
    val runScope=if(isOlder) LocalOlderScope(scopeSlot,filter) else null
    val runToken=if(isOlder){ olderToken++; olderActiveToken=olderToken; olderToken } else 0
    val failures=java.util.concurrent.atomic.AtomicInteger(0)
    loadingOlder=isOlder
    olderScope=runScope
    val refreshNotice=if(!older && id==0L)newImapSyncNoticeState?.takeIf{targets.any(it::matchesAccount)} else null
    val onFailure: (() -> Unit)? = if(isOlder || refreshNotice!=null) { { failures.incrementAndGet() } } else null
    job(if(id>0)"下载正文…" else "正在收信…",kind=if(id>0)2 else 1,
      done = {
        if(refreshNotice!=null && failures.get()==0 && newImapSyncNoticeState?.identity==refreshNotice.identity &&
           newImapSyncNoticeState?.slot==refreshNotice.slot)newImapSyncNoticeState=null
        if(isOlder && runScope!=null){
          val accountsNow=snapshot.accounts
          val visibleNow=accountsNow.filter{ runScope.slot < 0 || it.slot==runScope.slot }
          val stillMore=visibleNow.any{it.more}
          val last=visibleNow.minOfOrNull{it.last}?:0L
          val outcome=localOlderOutcome(failures.get()>0,stillMore,visibleNow.size,last)
          olderSyncResult=OlderSyncResult(runScope,runToken,outcome)
        }
      },
      failed = { if(isOlder && runScope!=null) olderSyncResult=OlderSyncResult(runScope,runToken,OlderPullOutcome.Failed) }
    ){stores.fetch(targets,"",limit,older,id,mark,onFailure)}
    return true
   }
   var readerReplySession by remember { mutableStateOf<ReaderReplyRequest?>(null) }
   var readerReplyMenuOpen by remember { mutableStateOf(false) }
   var readerReplySeq by remember { mutableLongStateOf(0L) }
   var readerCloseRequester by remember { mutableStateOf<(() -> Unit)?>(null) }
   fun clearReaderReplySession(){
       readerReplySession=null
       readerReplyMenuOpen=false
       readerCloseRequester=null
   }
   val pendingOpenSlot = pendingOpen.value
   LaunchedEffect(pendingOpenSlot, ready, busy, stack.lastOrNull(), readerReplySession, readerReplyMenuOpen, entryState){
       val slot=pendingOpenSlot?:return@LaunchedEffect
       if(entryState==AppEntryState.ADD_ACCOUNT){pendingOpen.value=null;return@LaunchedEffect}
       if(entryState!=AppEntryState.MAIN || !ready || busy)return@LaunchedEffect
       // Never tear down an open compose page from a notification tap; wait until the
       // editor exits through its own save/discard flow (or until the user leaves it).
       if(stack.lastOrNull()=="editor")return@LaunchedEffect
       if(readerReplySession!=null || readerReplyMenuOpen){
           val requester=readerCloseRequester
           if(requester!=null){ requester.invoke(); return@LaunchedEffect }
           if(readerReplySession==null){ readerReplyMenuOpen=false }
           return@LaunchedEffect
       }
       pendingOpen.value=null
       if(accounts.any{it.slot==slot}){
           choose(slot)
           pendingRefresh++
       }
   }
   LaunchedEffect(pendingRefresh, entryState){
       if(pendingRefresh>0 && ready && !busy && entryState==AppEntryState.MAIN) sync()
   }
   var editor by remember { mutableStateOf<EditDraft?>(null) }
   val folderTab=filter
   val folderSearch=search
   val folderLimit=count
   val folderMailbox=if(folderTab.remote) remember(scopeSlot,visible){draftScope(scopeSlot,visible)} else null
   val draftMailbox=if(folderTab==MailTab.DRAFTS) folderMailbox else null
   val folderHome=entryState==AppEntryState.MAIN && page==0 && open==0L && editor==null && stack.lastOrNull()=="home"
   val activeDrafts=if(folderHome) draftMailbox else null
   var draftRefresh by remember(activeDrafts){mutableIntStateOf(0)}
   val draftRevision=draftRefresh
   val draftSource=rememberDraftSource(activeDrafts,visible,vault,draftRevision)
   val loadedDrafts=draftSource.value
   val feed=key(draftMailbox){rememberFolderFeed(stores,vault,visible,folderTab,folderLimit,page==0 && !busy && entryState==AppEntryState.MAIN)}
   val latestFeed by rememberUpdatedState(feed)
   val folderItem=feed.current
   val folderPages=feed.pages
   val query=folderSearch.trim()
   val mailResults = rememberMailResults(if(draftMailbox==null) scopeLetters else emptyList(), folderPages, folderTab, query, groupBySubject, contactBook, stores)
   val draftRows=rememberDraftSelection(activeDrafts,loadedDrafts?.rows,query,mailResults)
   val localDrafts=draftRows?.locals.orEmpty()
   val folderResults = when {
       draftMailbox!=null -> draftRows?.remotes.orEmpty()
       folderTab.remote -> mailResults?.folder.orEmpty()
       else -> emptyList()
   }
   val groups = when {
       filter.remote -> mailResults?.groups.orEmpty()
       query.isEmpty() -> localPageData?.groups.orEmpty()
       else -> mailResults?.groups.orEmpty()
   }
   fun backFrom(top:String){
       if(top=="account-form" && busy && imapVerifyVisit!=null){
           accountForm?.let{cancelNewAccountVerification(it,true)}
           return
       }
       if(top=="reader" && stack.lastOrNull()=="reader" && (readerReplySession!=null || readerReplyMenuOpen)){
           val requester=readerCloseRequester
           if(requester!=null){ requester.invoke() }
           else { readerReplyMenuOpen=false }
           return
       }
       if(!busy)note=""
       pop()
       when(top){
        "reader"->{ open=0L; clearReaderReplySession() }
        "thread"->threadKey=null
        "folder"->feed.current=null
        "editor"->editor=null
        "preview"->previewMail=null
        "account-form"->accountForm=null
        "provider"->providerEdit=null
       }
   }
   BackHandler(enabled = entryState==AppEntryState.MAIN && page!=0 && stack.size==1){page=0}
   LaunchedEffect(filter,search,scopeSlot){if(page==0 && open==0L) list.scrollToItem(0)}
   val inbox=page==0 && open==0L
   val header=com.itos.coui.topappbar.rememberCouiCollapsingAppBarState(list)
   val contactHeader=com.itos.coui.topappbar.rememberCouiCollapsingAppBarState(contactList)
   val density=androidx.compose.ui.platform.LocalDensity.current
   var searching by remember{mutableStateOf(false)}
   val state=com.itos.coui.search.rememberCouiSearchBarState(searching)
   BackHandler(enabled = entryState==AppEntryState.MAIN && inbox && (searching||search.isNotEmpty())){searching=false;search=""}
   BackHandler(enabled = entryState==AppEntryState.MAIN && page==1 && (contactSearching||contactQuery.isNotEmpty())){contactSearching=false;contactQuery=""}
   var selection by remember(inbox,scopeSlot,filter,search,if(filter==MailTab.VIP) contactBook else null){mutableStateOf<Set<Long>?>(null)}
   val selecting=selection!=null
   val localAllLetters=remember(pager,localPageData){pager?.filteredLetters().orEmpty()}
   val localEmptyQuery=!filter.remote && query.isEmpty()
   val chosen=remember(groups,selection,localAllLetters,localEmptyQuery){
       if(localEmptyQuery){
           val ids=selection.orEmpty()
           if(ids.isEmpty())emptyList() else localAllLetters.filter{it.identity in ids}.distinctBy{it.identity}
       }else selectedThreadMail(groups,selection.orEmpty())
   }
   val groupIds=remember(groups,selecting){
    if(selecting)groups.mapValues{(_,items)->items.flatMapTo(linkedSetOf()){thread->thread.mails.mapTo(linkedSetOf()){it.identity}}} else emptyMap()
   }
   val allIds=remember(groupIds,localAllLetters,localEmptyQuery){
       if(localEmptyQuery)localAllLetters.mapTo(linkedSetOf()){it.identity}
       else groupIds.values.flatten().toSet()
   }
   var tray by remember(inbox,scopeSlot,filter,search,busy,selecting){mutableStateOf<RevealedMail?>(null)}
   var toTrash by remember(inbox,scopeSlot,filter,search){mutableStateOf<List<Letter>>(emptyList())}
   // A fresh token even on A -> B -> A: retired dialogs and delayed row callbacks
   // cannot target the new visit, nor publish a failure into its selection.
   val folderVisit=remember(folderHome,folderMailbox,feed,folderSearch,draftSource){Any()}
   val latestVisit by rememberUpdatedState(folderVisit)
   var folderConfirm by remember(folderVisit){mutableStateOf<Pair<FolderAction,List<FolderMessage>>?>(null)}
   var folderBusy by remember(entryState){mutableStateOf(false)}
   var folderProgress by remember(folderVisit){mutableStateOf("")}
   var remoteSelection by remember(folderVisit){mutableStateOf<Set<String>?>(null)}
   val picked=remoteSelection
   val chosenDrafts=remember(draftRows,picked){draftRows?.confirm(picked.orEmpty())}
   // Keep failed keys while the same search is recomputed, but never act on them until validated.
   val draftPending=draftMailbox!=null && draftRows==null
   val stalePick=draftRows!=null && !picked.isNullOrEmpty() && chosenDrafts==null
   if(stalePick) SideEffect{if(remoteSelection==picked)remoteSelection=null}
   val remoteSelecting=folderTab.remote && picked!=null && !stalePick
   val remoteSel=selecting || remoteSelecting
   val chosenRemote=if(draftMailbox!=null) chosenDrafts?.remotes.orEmpty() else remember(folderResults,picked){folderResults.filter{it.key in picked.orEmpty()}}
   val chosenLocal=chosenDrafts?.locals.orEmpty()
   val remoteAllKeys=draftRows?.allKeys ?: remember(folderResults){folderResults.mapTo(linkedSetOf()){it.key}}
   val confirmation=remember(folderVisit,draftRows?.version,picked){mutableStateOf<DraftDeletion?>(null)}
   var draftConfirm by confirmation
   val latestConfirmation by rememberUpdatedState(confirmation)
   var folderTray by remember(folderVisit,busy,remoteSelecting){mutableStateOf<RevealedMail?>(null)}
   // The feed outlives searches. Only completed server mutations may cross visits.
   fun currentFeed():Boolean {
       if(latestFeed!==feed || filter!=folderTab || count!=folderLimit || !ready)return false
       val now=snapshot.accounts
       return now.isNotEmpty() && validMailboxScope(now,selected)==scopeSlot &&
           folderMailbox==draftScope(scopeSlot,now)
   }
   fun currentVisit():Boolean = latestVisit===folderVisit && search==folderSearch && draftRefresh==draftRevision &&
       page==0 && open==0L && editor==null && stack.lastOrNull()=="home" && currentFeed()
   fun currentRows():Boolean = currentVisit() && (draftMailbox==null ||
       (draftRows!=null && !stalePick && latestConfirmation===confirmation && remoteSelection==picked &&
           draftSource.value===loadedDrafts && feed.pages===folderPages))
   var processed by remember{mutableIntStateOf(0)}
   LaunchedEffect(list){snapshotFlow{list.isScrollInProgress}.collect{if(it)tray=null}}
   BackHandler(enabled = entryState==AppEntryState.MAIN && inbox && (selecting || tray!=null)){
    if(mailReady){tray=null;selection=null;note=""}
   }
   BackHandler(enabled = entryState==AppEntryState.MAIN && inbox && (remoteSelecting || folderTray!=null)){
    if(!folderBusy){folderTray=null;remoteSelection=null;note=""}
   }
   var previousEntryState by remember { mutableStateOf<AppEntryState?>(null) }
   LaunchedEffect(entryState) {
       val previous = previousEntryState
       previousEntryState = entryState
       if (entryState == AppEntryState.ADD_ACCOUNT) {
           // Only converge routing/overlays when the gate actually takes over,
           // never on ordinary account updates in MAIN. Keep any add-account
           // job and its error/status note intact while already gated.
           if (previous == AppEntryState.MAIN) note = ""
           accountForm = onboardingForm
           while (stack.size > 1) stack.removeAt(stack.lastIndex)
           if (stack.isEmpty()) stack.add("home")
           page = 0
           filter = MailTab.ALL
           selected = -1
           open = 0L
           threadKey = null
           threadSelection = null
           previewMail = null
           contactOverlay = null
           editor = null
           accountSlot = null
           providerEdit = null
           folderConfirm = null
           draftConfirm = null
           toTrash = emptyList()
           search = ""
           searching = false
           contactQuery = ""
           contactSearching = false
           selection = null
           tray = null
           remoteSelection = null
           folderTray = null
           processed = 0
           folderBusy = false
           folderProgress = ""
           draftSource.value = null
           pendingRefresh = 0
           pendingOpen.value = null
           feed.current = null
           clearReaderReplySession()
       }
   }
   val optimisticInbox=remember { OptimisticInbox() }
   fun batch(mails:List<Letter>,action:BatchAction,single:Boolean=false,baseAccounts:List<Account> = accounts){
    if(mails.isEmpty())return
    interruptSync(action==BatchAction.TRASH)
    if(busy && activeKind!=2)return
    val multi=!single && selecting
    val edit=OptimisticInbox.Edit(mails,action)
    val editEpoch=++optimisticEpoch
    optimisticOps++
    snapshot=optimisticInbox.begin(snapshot,edit)
    if(!single){
     tray=null;processed=0;loadingOlder=false;olderScope=null
     if(multi)selection=null
     if(threadSelection!=null)threadSelection=null
    }
    note=""
    // Enter the fair mutex in tap order, including rapid repeated toggles.
    scope.launch(start=kotlinx.coroutines.CoroutineStart.UNDISPATCHED){
     var finished=false
     try{
      syncMutex.withLock{
       val result=withContext(Dispatchers.IO){
        runMailBatch(applicationContext,stores,baseAccounts,mails,action){n->if(!single)processed=n}
       }
       snapshot=optimisticInbox.finish(snapshot,edit,result.failed)
       finished=true
       if(result.failed.isNotEmpty()){
        if(multi && selection==null && optimisticEpoch==editEpoch)selection=result.failed
        note=if(single)result.reason else "${result.failed.size} 封未完成。${result.reason}"
       }else{
        note=if(action==BatchAction.TRASH)"已将 ${mails.size} 封邮件移入回收站" else ""
       }
      }
     }finally{
      if(!finished)snapshot=optimisticInbox.cancel(edit)
      optimisticOps--
     }
    }
   }
   fun update(x:Letter,action:BatchAction)=batch(listOf(x),action,single=true)
   if(entryState==AppEntryState.MAIN && toTrash.isNotEmpty()){
    val targets=toTrash
    val owners=accounts.filter{account->targets.any{it.slot==account.slot}}
    val ownerText=if(owners.size==1)owners.first().address else "涉及 ${owners.size} 个邮箱账户"
    val subject=if(targets.size==1)oneLine(targets.first().title).take(80)+"\n" else ""
    Confirm("将 ${targets.size} 封邮件移入回收站？", "$ownerText\n${subject}邮件将按邮箱服务商的保留期限自动清理。", "移入回收站",{toTrash=emptyList()}){
     toTrash=emptyList();batch(targets,BatchAction.TRASH)
    }
   }
   fun manageMailboxes(){
       if(!busy)note=""
       push("mailboxes")
   }
   fun openCompose(to:String, closeOrigin:()->Unit):Boolean{
       if(readerReplySession!=null || readerReplyMenuOpen){
           toast.show("请先完成或关闭当前回复")
           return false
       }
       interruptSync(true)
       if(busy){
           val message="正在处理其他操作，请稍后重试"
           toast.show(message)
           return false
       }
       if(accounts.isEmpty()){
           closeOrigin()
           accountForm=AccountFormTarget()
           push("account-form")
       }else{
           val target=accounts.firstOrNull{it.slot==scopeSlot} ?: accounts.first()
           closeOrigin()
           editor=EditDraft(target,Draft(to=to))
           push("editor")
       }
       return true
   }
   fun write(to:String=""):Boolean=openCompose(to){}
   fun openMail(x:Letter){
       if(readerReplySession!=null){
           val requester=readerCloseRequester
           if(requester!=null)requester.invoke()
           return
       }
       if(readerReplyMenuOpen)readerReplyMenuOpen=false
       interruptSync(true)
       note=""
       open=x.identity
       push("reader")
   }
   fun runFolderActionNow(items:List<FolderMessage>, action:FolderAction, request:DraftDeletion?=null){
       if(folderBusy || !currentRows())return
       if(folderTab==MailTab.DRAFTS){
           if(request==null || action!=FolderAction.DELETE || !request.matches(draftRows,remoteSelection))return
       }else if(items.isEmpty() || request!=null)return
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
       val targets=request?.remotes ?: items
       folderBusy=true;folderProgress=if(request!=null) "正在删除草稿…" else "正在处理 ${targets.size} 封邮件…"
       scope.launch {
           try{
               val result=withContext(Dispatchers.IO){
                   fun send(rows:List<FolderMessage>)=runFolderServerAction(applicationContext,stores,visible,folderTab,rows,server){}
                   if(request==null){
                       ensureActive()
                       check(currentVisit())
                       send(targets)
                   }else request.execute(
                       current={
                           val owners=draftScope(scopeSlot,stores.headers())
                           ensureActive()
                           owners==request.version.scope && currentRows() && request.matches(draftRows,remoteSelection)
                       },
                       commitLocal={stores.deleteConfirmedDrafts(vault,request){ensureActive();currentRows()}},
                       deleteServer={rows->send(rows)}
                   )
               }
               if(request!=null && request.locals.isNotEmpty() && loadedDrafts!=null && draftSource.value===loadedDrafts){
                   // The source can be shared by successive queries, never by another mailbox/editor visit.
                   val gone=request.locals.associate{localDraftKey(it) to it.draft}
                   draftSource.value=DraftLoad(loadedDrafts.rows.filterNot{gone[localDraftKey(it)]==it.draft})
               }
               if(!currentFeed())return@launch
               val okKeys=targets.map{it.key}.toSet()-result.failed
               feed.applyAction(okKeys,action)
               if(currentVisit()){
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
               }
               if(okKeys.isNotEmpty()){
                   val updated=feed.pages
                   val changed=targets.filter{it.key in okKeys}.mapTo(hashSetOf()){it.mail.slot}
                   withContext(Dispatchers.IO){
                       for(acc in visible){
                           if(!currentFeed())break
                           if(acc.slot !in changed)continue
                           val page=updated[acc.slot] ?: continue
                           // The vault owner alone does not distinguish a re-added account.
                           val cache=stores.db(acc.slot)
                           cache.withLock {
                               val info=runCatching{cache.info()}.getOrNull() ?: return@withLock
                               if(isPublishedAccount(info) && accountIdentity(info)==folderMailbox?.owners?.get(acc.slot) &&
                                  currentFeed() && feed.pages[acc.slot]===page){
                                   saveFolderCache(vault,acc,folderTab,folderLimit,page)
                               }
                           }
                       }
                   }
               }
           }catch(e:CancellationException){throw e}
           catch(e:Exception){
               if(currentVisit()){
                   if(request==null)note=e.folderHint()
                   else{note="草稿已变化或删除失败，请重新选择";draftRefresh++}
               }
           }finally{folderBusy=false;folderProgress=""}
       }
   }
   fun requestDraftDelete(request:DraftDeletion?){
       if(!folderBusy && currentRows() && request!=null && request.matches(draftRows,remoteSelection)){
           folderTray=null;draftConfirm=request
       }
   }
   fun requestFolderAction(items:List<FolderMessage>, action:FolderAction){
       if(folderBusy || !currentRows())return
       if(folderTab==MailTab.DRAFTS){
           if(action==FolderAction.DELETE)requestDraftDelete(draftRows?.confirm(picked.orEmpty()))
           return
       }
       if(items.isEmpty())return
       if(action==FolderAction.TRASH || action==FolderAction.DELETE) folderConfirm=action to items
       else runFolderActionNow(items,action)
   }
   fun toggleFolderItem(key:String){
       if(folderBusy || !currentRows() || key !in remoteAllKeys)return
       folderTray=null;note=""
       val cur=remoteSelection.orEmpty()
       remoteSelection=if(key in cur)cur-key else cur+key
   }
   val render: @Composable (String)->Unit = { route ->
     when(route){
      "home" -> {
       val rootScroll=rememberScrollState()
       val barScroll=rememberBottomBarScroll(autoHideBar,{barVisible=false},{barVisible=true})
       val barSlide=bottomBarSlide(barVisible)
       val barModifier=Modifier.offset { IntOffset(0,barSlide.value.roundToInt()) }
       // Outside Scaffold and before consumeWindowInsets: same inset union that
       // COUI Scaffold uses for pad.bottom when its bottomBar slot is empty.
       val systemBottomPx = WindowInsets.systemBars.union(WindowInsets.displayCutout).getBottom(density).toFloat()
       val systemBottomDp = with(density){ systemBottomPx.toDp() }
       val hideBar=hideMailBar(inbox,autoHideBar,barVisible,remoteSel)
       // A show request immediately reinstates the measured slot. Keep a released
       // slot empty across later gestures until visibility or page mode changes.
       var bottomSpace by remember(hideBar){mutableStateOf(MailBottomSpace.WithBar)}
       LaunchedEffect(page,filter,remoteSel){barVisible=true}
       val behavior=key(page){com.itos.coui.topappbar.CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(rootScroll)}
       val ime = if (page == 1) Modifier.windowInsetsPadding(rememberCouiImeInsets()) else Modifier.imePadding()
       com.itos.coui.layout.Scaffold(modifier=when(page){
        2->Modifier.nestedScroll(behavior.nestedScrollConnection)
        else->Modifier
       }.then(Modifier.nestedScroll(barScroll)),
        topBar={if(inbox && remoteSel){
         SelectionBar(
            if(remoteSelecting) chosenRemote.size+chosenLocal.size else chosen.size,
            if(remoteSelecting) remoteAllKeys.isNotEmpty() && picked.orEmpty().containsAll(remoteAllKeys)
            else allIds.isNotEmpty() && chosen.size==allIds.size,
            if(remoteSelecting) folderBusy || draftPending else busy && !mailReady,
            close={if(remoteSelecting){if(!folderBusy && currentVisit()){remoteSelection=null;folderTray=null;note=""}}else{selection=null;note=""}},
            toggleAll={if(remoteSelecting){
                if(!folderBusy && currentRows())remoteSelection=if(picked.orEmpty().containsAll(remoteAllKeys)) emptySet() else remoteAllKeys
            }else selection=if(chosen.size==allIds.size)emptySet() else allIds})
        }else if(inbox){
         com.itos.coui.topappbar.CollapsingTopAppBar(state=header,searchState=state,title="收件箱"){
          com.itos.coui.search.SearchBar(state=state,query=search,onQueryChange={search=it},onExpandedChange={searching=it;if(!it)search=""},placeholder=if(filter.remote)"搜索已加载的邮件" else "搜索本地邮件",cancelText="取消",clearDescription="清空",shadowProgress=header.collapsedFraction)
         }
        }else if(page==1){
         Box(Modifier.fillMaxWidth()){
          com.itos.coui.topappbar.CollapsingTopAppBar(state=contactHeader,searchState=contactState,title="联系人"){
           com.itos.coui.search.SearchBar(state=contactState,query=contactQuery,onQueryChange={contactQuery=it},onExpandedChange={contactSearching=it;if(!it)contactQuery=""},placeholder="搜索姓名或邮箱",cancelText="取消",clearDescription="清空",shadowProgress=contactHeader.collapsedFraction,enabled=!busy)
          }
          if(!contactSearching && contactCanCreate){
           Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top=4.dp,end=2.dp)){
            TopIconAction(addContactIcon,"新建联系人",true){
                if(canCreateContact(accounts.size)) contactOverlay=MailContact("","")
            }
           }
          }
         }
        }else{
         com.itos.coui.topappbar.LargeTopAppBar(
          title = { BasicText(pages[page], style = com.itos.coui.theme.LocalCouiTextStyle.current, maxLines = 1, overflow = TextOverflow.Ellipsis) },
          scrollBehavior = behavior
         )
        }},bottomBar={
         if(inbox && selecting){
          BatchBar(chosen,busy && !mailReady,if(busy && !mailReady)"正在处理 $processed / ${chosen.size}" else note,modifier=barModifier){act->
           if(act==BatchAction.TRASH)toTrash=chosen else batch(chosen,act)
          }
         }else if(inbox && remoteSelecting){
          FolderBatchBar(folderTab,chosenRemote,folderBusy || draftPending,folderProgress.ifBlank{note},true,modifier=barModifier,
             hasItems=chosenRemote.isNotEmpty() || chosenLocal.isNotEmpty()){act->requestFolderAction(chosenRemote,act)}
         }else if(bottomSpace.includeBar){
          val writeIcon=remember{ composeIcon() }
          if(android.os.Build.VERSION.SDK_INT>=34){
           val items=remember{pages.mapIndexed{i,name->com.itos.coui.navigation.CouiNavigationItem(name,navIcon(i))}}
           com.itos.coui.navigation.NavigationBar(modifier=barModifier,items=items,selectedIndex=page,selectedColor=a,onSelection={page=it},leftAction=CouiNavigationBarAction(icon=writeIcon,contentDescription=if(user.isEmpty())"添加邮箱" else "写信",visible=inbox && !searching && mailReady,onClick={if(mailReady && inbox)write()},style=CouiNavigationBarDefaults.coloredActionStyle()))
          }else Row(barModifier.fillMaxWidth().background(colors.card).navigationBarsPadding(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
           if(inbox && !searching && mailReady)Box(Modifier.size(46.dp).pill(a).clickable{write()},contentAlignment=Alignment.Center){
            com.itos.coui.icon.Icon(Modifier.size(24.dp),imageVector=writeIcon,contentDescription=if(user.isEmpty())"添加邮箱" else "写信",tint=colors.background)
           }
           pages.forEachIndexed{i,s->T(s,14,page==i,if(page==i)a else muted,Modifier.clickable{page=i}.padding(14.dp))}
          }
         }
        }){pad->
        val inset=remember(header,pad,density){header.contentPadding(pad,density)}
        // BatchBar/FolderBatchBar selection modes do not shrink bottom space.
        // A one-shot composition swap on hideBar: the list bottom is already final.
        val listInset = remember(inset, hideBar, systemBottomDp, remoteSel, selecting) {
            if (!remoteSel && !selecting && hideBar) HidingMailInset(inset, systemBottomDp) else inset
        }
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
           val olderLoading = localOlderLoading(loadingOlder, busy, activeKind, olderScope, scopeSlot, filter)
           val olderSpec=remember(density){ OlderPullSpec(
               threshold=with(density){OLDER_PULL_THRESHOLD_DP.dp.toPx()},
               maxReveal=with(density){OLDER_PULL_MAX_REVEAL_DP.dp.toPx()},
               damping=OLDER_PULL_DAMPING
           ) }
           val olderPull=remember(scopeSlot,filter,if(filter.remote) feed else null,olderSpec){ OlderPullController(scopeSlot,filter,olderSpec) }
           if (hideBar && bottomSpace.includeBar) {
               // Drop the slot only once, never animate the list's scroll range.
               // Scaffold then provides its system/cutout inset to both the list
               // and consumeWindowInsets(pad) above imePadding, with no double pad.
               LaunchedEffect(barSlide, hideBar, density) {
                   val end = with(density) { BottomBarTravel.toPx() }
                   snapshotFlow {
                       canReleaseMailBar(hideBar, kotlin.math.abs(barSlide.value - end) < 0.5f)
                   }.first { it }
                   if (hideBar) bottomSpace = MailBottomSpace.SystemOnly
               }
           }
           val endGap = mailBarGapDp(hideBar, bottomSpace).dp
           val pullState=androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
           val hasMailGroup=if(filter.remote) folderResults.isNotEmpty() else groups.isNotEmpty()
           val hasFooterContent=hasMailGroup || (filter==MailTab.DRAFTS && localDrafts.isNotEmpty())
           val footerMore=if(filter.remote) feed.more else more
           val paging=if(filter.remote) feed.olderLoading else olderLoading
           val footerVisible=olderFooterVisible(
               accounts=visible.isNotEmpty(), selecting=remoteSel, paging=paging,
               more=footerMore, complete=if(filter.remote) feed.initialized else localOlderComplete(last,visible.size),
               hasContent=hasFooterContent
           )
           val canPullOlder: () -> Boolean = {
               val slot=validMailboxScope(snapshot.accounts,selected)
               val tab=filter
               val remote=tab.remote
               val interactive=page==0 && open==0L && stack.lastOrNull()=="home"
               val multi=remoteSel
               val busyNow=busy || folderBusy || optimisticOps>0
               val loadingNow=if(remote) feed.loading || feed.olderLoading else loadingOlder
               val moreNow=if(remote) feed.more else more
               val completeNow=if(remote) feed.initialized else localOlderComplete(last,visible.size)
               olderPullGate(
                   interactive=interactive,
                   scopeMatches=olderPullScopeMatches(olderPull.scopeSlot,olderPull.filter,slot,tab),
                   accounts=visible.isNotEmpty(),
                   selecting=multi,
                   busy=busyNow,
                   loading=loadingNow,
                   atBottom=!list.canScrollForward,
                   more=moreNow,
                   complete=completeNow,
                   hasContent=hasFooterContent
               )
           }
           val canLoadOlder: () -> Boolean = {
               val slot=validMailboxScope(snapshot.accounts,selected)
               val tab=filter
               if(!olderPullScopeMatches(olderPull.scopeSlot,olderPull.filter,slot,tab)) false
               else if(tab.remote) feed.more else more
           }
           val startOlderLoad: () -> Boolean = {
               if(filter.remote){
                   val before=feed.request
                   feed.reload(true)
                   feed.request!=before && feed.olderLoading
               }else{
                   sync(older=true)
               }
           }
           val shortList: () -> Boolean = { !list.canScrollForward && !list.canScrollBackward }
           val topPulled: () -> Boolean = { pullState.distanceFraction > 0f }
           val olderConnection=rememberOlderPullConnection(olderPull,canPullOlder,canLoadOlder,startOlderLoad,shortList,topPulled,blockingPull={remoteSel})
           val olderAccessible=olderPullAccessible(canPullOlder(),canLoadOlder())
           OlderPullEffects(olderPull)
           val pendingLocalResult=olderSyncResult
           if(pendingLocalResult!=null){
               val activeToken=olderActiveToken
               LaunchedEffect(pendingLocalResult,activeToken){
                   if(olderPull.phase==OlderPullPhase.Loading && olderPull.matches(pendingLocalResult.scope) &&
                       pendingLocalResult.token==activeToken){
                       olderPull.finish(pendingLocalResult.outcome)
                   }
                   if(olderSyncResult==pendingLocalResult) olderSyncResult=null
               }
           }
           val pendingRemoteResult=feed.olderResult
           if(pendingRemoteResult!=null){
               LaunchedEffect(feed,pendingRemoteResult){
                   if(olderPull.phase==OlderPullPhase.Loading && olderPull.filter.remote &&
                       pendingRemoteResult.request==feed.request){
                       olderPull.finish(pendingRemoteResult.outcome)
                   }
                   feed.clearOlderResult(pendingRemoteResult)
               }
           }
           val headline = when {
               note.isNotEmpty() && (!busy || olderLoading) -> note
               filter.remote -> if(visible.isEmpty()) "" else if(feed.loading) "正在读取${filter.heading}…" else "已加载 ${folderResults.size} 封"
               else -> newImapSyncNoticeState?.displayFor(accounts,scopeSlot) ?: mailboxInfo
           }
           val pulling=if(filter.remote)feed.loading && !feed.older && feed.request>0 else busy && note=="正在收信…" && !loadingOlder
           val canPull=remember(list,header,busy,searching,user,remoteSel,feed){
            { !remoteSel && !busy && !feed.loading && !searching && user.isNotEmpty() && !list.canScrollBackward &&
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
           val localListPreparing = !filter.remote && query.isEmpty() && pager != null &&
               (localPageData == null || (localPageData?.loadedPages == 0 &&
                   (localPageLoading || localPageSnapshot !== snapshot)))
           val showListPreparing = rememberDelayedLoading(localListPreparing, pager)
           val prewarmAccounts=rememberUpdatedState(accounts)
           val prewarmGroups=rememberUpdatedState(groups)
           val prewarmScope=rememberUpdatedState(scopeSlot)
           val prewarmAccountKey=accounts.joinToString("|"){"${it.slot}:${it.address}:${it.generation}"}
           val prewarmScrolling=list.isScrollInProgress
           LaunchedEffect(entryState,page,open,stack.lastOrNull(),filter,query,ready,busy,localListPreparing,scopeSlot,prewarmAccountKey,prewarmScrolling){
               if(!inboxWarmAllowed(
                       entryMain=entryState==AppEntryState.MAIN,
                       route=stack.lastOrNull(),
                       page=page,
                       openIdentity=open,
                       remoteFilter=filter.remote,
                       query=query,
                       ready=ready,
                       busy=busy,
                       preparing=localListPreparing,
                       accountCount=accounts.size,
                       scrolling=prewarmScrolling,
                   ))return@LaunchedEffect
               snapshotFlow{
                   if(list.isScrollInProgress)emptyList<String>()
                   else buildList{
                       for(item in list.layoutInfo.visibleItemsInfo){
                           val key=item.key as? String ?: continue
                           add(key)
                       }
                   }
               }.distinctUntilChanged().collectLatest{ keys->
                   if(keys.isEmpty())return@collectLatest
                   delay(150)
                   val groupsNow=prewarmGroups.value
                   val accountsNow=prewarmAccounts.value
                   val scopeNow=prewarmScope.value
                   val targets=withContext(Dispatchers.Default){
                       val wanted=keys.toHashSet()
                       val byKey=HashMap<String,InboxThread>()
                       for(dayThreads in groupsNow.values){
                           for(thread in dayThreads){
                               if(thread.key in wanted)byKey[thread.key]=thread
                           }
                       }
                       val bySlot=HashMap<Int,Account>(accountsNow.size)
                       for(account in accountsNow)bySlot[account.slot]=account
                       val out=ArrayList<InboxWarmTarget>()
                       for(key in keys){
                           val thread=byKey[key] ?: continue
                           for(letter in thread.mails){
                               if(scopeNow>=0 && letter.slot!=scopeNow)continue
                               val account=bySlot[letter.slot] ?: continue
                               val warm=InboxWarmMail(
                                   identity=letter.identity,
                                   slot=letter.slot,
                                   uid=letter.uid,
                                   sourceKey=letter.sourceKey(),
                                   generation=account.generation,
                                   hasBody=readerHasBodyContent(letter.body,letter.html),
                               )
                               out.add(InboxWarmTarget(warm,letter))
                           }
                       }
                       val picked=inboxWarmSelection(out.map{it.mail},INBOX_WARM_LIMIT)
                       val byIdentity=out.associateBy{it.mail.identity}
                       picked.mapNotNull{byIdentity[it.identity]}
                   }
                   for(target in targets){
                       val accountNow=prewarmAccounts.value.firstOrNull{it.slot==target.mail.slot} ?: break
                       if(accountNow.generation!=target.mail.generation)break
                       if(prewarmScope.value>=0 && target.mail.slot!=prewarmScope.value)break
                       withContext(Dispatchers.IO){runCatching{stores.db(target.mail.slot).warmBody(target.letter,target.mail.generation)}}
                       val after=prewarmAccounts.value.firstOrNull{it.slot==target.mail.slot}
                       if(after==null || after.generation!=target.mail.generation)break
                   }
               }
           }
           androidx.compose.material3.pulltorefresh.PullToRefreshBox(
            state=pullState,indicator={},isRefreshing=pulling,
            onRefresh={if(canPull()){if(filter.remote)feed.reload() else sync()}},modifier=Modifier.fillMaxSize()
           ){
            androidx.compose.foundation.lazy.LazyColumn(
                state = list,
                modifier = Modifier
                    .nestedScroll(refreshGate)
                    .nestedScroll(olderConnection)
                    .olderPullPointerInput(olderPull,canPullOlder,canLoadOlder,startOlderLoad)
                    .olderPullAccessibility(olderAccessible,olderPull,canPullOlder,canLoadOlder,startOlderLoad)
                    .then(if(remoteSel)Modifier else Modifier.nestedScroll(header.nestedScrollConnection))
                    .fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = if(remoteSel)pad else listInset,
                overscrollEffect = null
            ) {
                item(key = "inbox-header", contentType = "header") {
                    if(remoteSel){
                        T("当前结果共 ${if(remoteSelecting) remoteAllKeys.size else allIds.size} 封 · 仅含已加载邮件",13,c=muted,m=Modifier.padding(8.dp))
                    }else{
                    if(headline.isNotEmpty())T(headline,13,c=muted,m=Modifier.fillMaxWidth().padding(8.dp),lines=2)
                    MailTabStrip(accounts,scopeSlot,filter,mailReady,onScope={ target ->
                        if(mailReady){
                            selected=target;filter=MailTab.ALL;tray=null
                            if(!searching)note=""
                        }
                    }){ next ->
                        if(next!=filter && mailReady){filter=next;tray=null;note=""}
                    }
                    InboxRefresh(pullState, pulling, canPull)
                    }
                }
                if (ready && draftMailbox!=null && loadedDrafts?.failed==true) {
                    item(key="draft-load-error",contentType="status") {
                        Action("本地草稿读取失败，点击重试",!folderBusy){if(!folderBusy && currentVisit())draftRefresh++}
                    }
                }
                if (!ready) {
                    item(key = "inbox-startup", contentType = "status") {
                        if (busy) {
                            if (showStartupLoading) T("正在读取本地邮件…", 15, c=muted, m=Modifier.padding(18.dp))
                        } else Action("本地邮件读取失败，点击重试", true) {
                            if (!ready && !busy) { busy=true; initialAttempt++ }
                        }
                    }
                } else if ((query.isNotEmpty() && mailResults == null) || draftPending) {
                    item(key = "inbox-search", contentType = "status") {
                        T(if(query.isEmpty()) "正在读取草稿…" else "正在搜索…", 15, c=muted, m=Modifier.padding(18.dp))
                    }
                } else if(folderTab.remote){
                    folderItems(feed,folderResults,folderTab,folderSearch,visible,vault,!busy && !folderBusy,
                        if(remoteSelecting)picked else null,preview,folderTray,localDrafts,footerVisible,
                        reveal={if(currentRows())folderTray=it},
                        onToggle={item->toggleFolderItem(item.key)},
                        onLocalToggle={entry->toggleFolderItem(localDraftKey(entry))},
                        onLocalDelete={entry->requestDraftDelete(draftRows?.confirm(setOf(localDraftKey(entry)),swipe=true))},
                        onAction={item,act->
                            folderTray=null
                            if(folderTab==MailTab.DRAFTS)requestDraftDelete(draftRows?.confirm(setOf(item.key),swipe=true))
                            else requestFolderAction(listOf(item),act)
                        },
                        openItem={item->if(!folderBusy && currentRows()){feed.current=item;push("folder")}},
                        book=contactBook,own=ownAddresses){if(!folderBusy && currentRows()){editor=it;push("editor")}}
                }else{
                if (localListPreparing) {
                    item(key = "inbox-local-loading", contentType = "status") {
                        if (showListPreparing) T("正在整理邮件列表…", 15, c = muted, m = Modifier.padding(18.dp))
                    }
                } else {
                if (groups.isEmpty() && ready) item(key = "inbox-empty", contentType = "empty") {
                    T(if (user.isEmpty()) "请到「设置 → 我的邮箱」添加邮箱。" else "暂无匹配的本地邮件",
                        15, c = muted, m = Modifier.padding(18.dp))
                }
                val footerDay = if (footerVisible) groups.keys.lastOrNull() else null
                groups.forEach { (title, dayThreads) ->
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
                    items(count = dayThreads.size, key = { dayThreads[it].key }, contentType = { "mail" }) { i ->
                        val thread = dayThreads[i]
                        val surface = mailRowSurface(i, dayThreads.size, title == footerDay)
                        if (i > 0) Divider(modifier = Modifier.background(colors.card), startIndent = 16.dp, endIndent = 16.dp)
                        if (thread.isThread) {
                            val ids = thread.mails.mapTo(linkedSetOf()) { it.identity }
                            val display = thread.latest.mail.copy(unread = thread.unread, star = thread.allStarred)
                            SwipeMailRow(surface, display, mailReady, selecting, selection.orEmpty().any { it in ids }, tray,
                                reveal={tray=it},toggle={
                                    if(mailReady){
                                        tray=null;note=""
                                        selection=selection.orEmpty().toggleGroup(ids)
                                    }
                                },star={tray=null;batch(thread.mails,if(thread.allStarred)BatchAction.UNSTAR else BatchAction.STAR)},
                                trash={tray=null;toTrash=thread.mails},
                                toggleRead={tray=null;batch(thread.mails,if(thread.unread)BatchAction.READ else BatchAction.UNREAD)},
                                open={
                                    tray=null;note=""
                                    val key = subjectKey(thread.latest.mail.title)
                                    if (key.isNotEmpty()) {
                                        threadKey = key
                                        push("thread")
                                    }
                                },rowKey=thread.key,tapEnabled=true) { InboxThreadSummary(thread, title == "更早", preview, contactBook, ownAddresses) }
                        } else {
                            val row = thread.latest
                            val x = row.mail
                            SwipeMailRow(surface,x,mailReady,selecting,x.identity in selection.orEmpty(),tray,
                                reveal={tray=it},toggle={
                                    if(mailReady){
                                        tray=null;note=""
                                        selection=selection.orEmpty().toggleMail(x.identity)
                                    }
                                },star={tray=null;batch(listOf(x),if(x.star)BatchAction.UNSTAR else BatchAction.STAR)},
                                trash={tray=null;toTrash=listOf(x)},
                                toggleRead={tray=null;update(x,if(x.unread)BatchAction.READ else BatchAction.UNREAD)},open={openMail(x)},tapEnabled=true) { InboxSummary(row, title == "更早", preview, contactBook, ownAddresses) }
                        }
                    }
                }
                }
                }
                if (footerVisible) {
                    item(key = "mail-older-footer", contentType = "older-footer") {
                        OlderPullFooter(olderPull, footerMore, paging, joined = hasMailGroup, gap = endGap,
                            modifier = if (hasMailGroup) Modifier else Modifier.padding(top = 8.dp))
                    }
                } else {
                    item(key = "inbox-end", contentType = "spacer") { Spacer(Modifier.height(endGap)) }
                }
            }
           }
          }
          1->{
           ContactsPage(accounts,scopeSlot,true,contactList,contactHeader,contactInset,contactQuery,
               manageMailboxes={manageMailboxes()},compose={address,closeOrigin->openCompose(address,closeOrigin)},
               store=contactStore,recent=recentList,
               noticeResolver=noticeResolver,homeState=contactHomeState,recentReady=recentReady,
               canCreate=contactCanCreate,
               onOpen={ contactOverlay=it },
               onAdd={ if(canCreateContact(accounts.size)) contactOverlay=MailContact("","") })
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
            Group(title="邮件与阅读"){
             Setting("显示正文预览",preview){preview=it;prefs.edit().putBoolean("preview",it).apply()}
             Divider()
             Setting("按主题聚合邮件",groupBySubject,"同一主题合并显示，支持跨邮箱"){groupBySubject=it;prefs.edit().putBoolean("groupBySubject",it).apply()}
             Divider()
             Setting("打开邮件时标为已读",auto){auto=it;prefs.edit().putBoolean("autoRead",it).apply()}
             Divider()
             var imageMode by remember{mutableIntStateOf(prefs.getInt("remoteImages",2))}
             ImagePreference(imageMode){imageMode=it;prefs.edit().putInt("remoteImages",it).apply()}
            }
            Group(title="收信与存储"){
             PageLimit(count, !busy) { value ->
                 count = value
                 prefs.edit().putInt("count", value).apply()
             }
             Divider()
             CacheStorageItem(vault)
            }
            Group(title="通用"){
             Item(onClick={push("ai-services")},trailing={PreferenceArrow()}){Text(text="AI 服务",kind=CouiTextKind.ItemTitle)}
             Divider()
             Item(onClick={push("appearance")},trailing={PreferenceArrow()}){Text(text="外观",kind=CouiTextKind.ItemTitle)}
             Divider()
             Item(onClick={push("translation")},trailing={PreferenceArrow()}){Text(text="邮件翻译",kind=CouiTextKind.ItemTitle)}
             Divider()
             Item(onClick={push("permission-status")},
                 summary={Text(text="检查后台运行、通知等权限授权情况",kind=CouiTextKind.ItemSummary,color=muted)},
                 trailing={PreferenceArrow()}){Text(text="权限与后台运行",kind=CouiTextKind.ItemTitle)}
             Divider()
             Item(onClick={push("about")},trailing={PreferenceArrow()}){Text(text="关于",kind=CouiTextKind.ItemTitle)}
            }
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
                        val capturedEpoch=optimisticEpoch
                        val base=baseline
                        val (version,next)=withContext(Dispatchers.IO){
                            stores.reorder(ordered)
                            val savedVersion=MailDataBus.version.value
                            savedVersion to stores.snapshot(base,savedVersion)
                        }
                        if(reloadGate.tryApplySnapshot(
                                capturedVersion=version,
                                latestBusVersion=MailDataBus.version.value,
                                capturedEpoch=capturedEpoch,
                                epoch=optimisticEpoch,
                                optimisticBusy=optimisticOps>0
                            ))applyLoadedSnapshot(next,version)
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
       else{
        val key=acc.settingsKey()
        val cfg=settingsOptimism.value.displayFor(key,acc.settings)
        val pageAcc=acc.copy(settings=cfg)
        DetailPage("账号设置", onBack={if(!busy){note="";backFrom("account-settings")}}) {
        AccountSettingsPage(pageAcc,busy,note,
            onUpdate={ patch-> if(!busy){
                val keyNow=acc.settingsKey()
                val fallback=settingsOptimism.value.displayFor(keyNow,acc.settings)
                val enqueued=settingsOptimism.value.enqueue(keyNow,patch,fallback,baseline.version)
                settingsOptimism.value=enqueued.state
                if(note==SETTINGS_SAVE_FAILED_MESSAGE || note==SETTINGS_SYNC_BUSY_MESSAGE ||
                    note==SETTINGS_ACCOUNT_CHANGED_MESSAGE || note==SETTINGS_SIDE_EFFECT_FAILED_MESSAGE)note=""
                settingsRunner.kick(keyNow)
            }},
            onOpenManual={if(!busy){note="";push("manual-config")}},
            onDelete={if(!busy)job("删除中…",done={if(it.isEmpty() && scopeSlot==acc.slot){selected=-1;search=""}}){
                val run=MailSyncCoordinator.run(acc.owner,SyncPolicy.WAIT){
                 if(stores.headers().matchingAccount(acc)==null) throw MoveProblem("账户已变化，请刷新")
                 vault.removeAccount(acc.owner);RenderMemoryCache.shared.removeOwner(acc.owner);stores.db(acc.slot).wipe()
                 runCatching { clearAlertAccountState(applicationContext,acc.owner) }
                }
                if(run is SyncRun.Skipped)throw MoveProblem("账户正在同步，请稍后重试")
                val _ = runCatching { MailAlertController.apply(applicationContext) }
                ""
            }}, syncStatus=syncStatuses[acc.owner])
        }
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
                    val run=MailSyncCoordinator.run(acc.owner,SyncPolicy.WAIT){
                        if(!acc.oauth && password.isNotEmpty()) db.updateMeta{ meta ->
                            val ident=accountIdentity(meta)
                            if(ident==null || ident.user!=acc.address || ident.oauth) throw AccountChanged()
                            meta.put("key",password)
                        }
                        db.saveAccountSettings(acc.address,cfg,acc.oauth)
                    }
                    if(run is SyncRun.Skipped) "账户正在同步，请稍后重试"
                    else{
                        val _ = runCatching { MailAlertController.apply(applicationContext) }
                        "已保存配置"
                    }
                }
            }
        }
       }
      }
      "account-form" -> {
       val visit=accountForm
       if(visit==null){LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="account-form")backFrom("account-form")}}
       else DetailPage(visit.title, onBack={if(busy)cancelNewAccountVerification(visit,true) else backFrom("account-form")}, ime=true) {
        if(note.isNotEmpty())T(note,14,c=muted,m=Modifier.padding(horizontal=24.dp,vertical=8.dp),lines=3)
        AccountSetup(visit,busy,note,google={authorize()},submit={addr,secret,c -> submitAccount(visit,addr,secret,c)},
          verifying=imapSetupCanCancel(imapSetupStage,busy,imapVerifyVisit===visit),
          cancelVerify={cancelNewAccountVerification(visit,false)})
       }
      }
      "permission-status" -> {
       val isTop = stack.lastOrNull() == "permission-status"
       val accountNotifyKey = remember(accounts) {
        accounts.joinToString("|") { "${it.slot}:${it.settings.notifyNewMail}" }
       }
       DetailPage("权限状态", onBack={backFrom("permission-status")}) {
        PermissionStatusPage(
            onOpenMailboxes = { manageMailboxes() },
            isTop = isTop,
            accountNotifyKey = accountNotifyKey
        )
       }
      }
      "appearance" -> {
       DetailPage("外观", onBack={backFrom("appearance")}) {
        AppearancePage(predictiveBack,backPreset,autoHideBar,
            { value-> predictiveBack=value;prefs.edit().putBoolean("predictiveBack",value).apply() },
            { value-> backPreset=value;prefs.edit().putString("backPreset",value).apply() },
            { value-> autoHideBar=value;prefs.edit().putBoolean("autoHideBar",value).apply();if(!value)barVisible=true })
       }
      }
      "about" -> {
       DetailPage("关于", onBack={backFrom("about")}) {
        AboutPage(onOpenLicenses={ push("third-party-licenses") })
       }
      }
      "third-party-licenses" -> ThirdPartyLicensesPage(onBack={backFrom("third-party-licenses")})
      "ai-services" -> {
       DetailPage("AI 服务", onBack={backFrom("ai-services")}) {
        AiServicesSettings(vault,
            onOpenProvider={e->providerEdit=e;push("provider")},
            onOpenTask={task->push(if(task==AiTask.SUMMARY)"ai-summary-settings" else "ai-reply-settings")})
       }
      }
      "ai-summary-settings" -> {
       DetailPage("邮件摘要", onBack={backFrom("ai-summary-settings")}) { AiTaskSettings(vault,AiTask.SUMMARY) }
      }
      "ai-reply-settings" -> {
       DetailPage("辅助回复", onBack={backFrom("ai-reply-settings")}) { AiTaskSettings(vault,AiTask.REPLY) }
      }
      "translation" -> {
       DetailPage("邮件翻译", onBack={backFrom("translation")}) {
        TranslationSettings(vault, onOpenAiServices={push("ai-services")})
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
       ){pad->FolderDetail(stores,owner,filter,item,size,pad,ownAddresses){ contactOverlay=it }}
      }
      "preview" -> {
       val preview=previewMail
       val live=if(preview==null)null else
           accounts.asSequence().flatMap{it.messages.asSequence()}.firstOrNull{it.identity==preview.identity}?:preview
       val owner=if(live==null)null else accounts.firstOrNull{it.slot==live.slot}
       if(live==null||owner==null){
           LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="preview")backFrom("preview")}
       }else{
           LaunchedEffect(live.identity,live.slot,live.body==null){
               if(live.body==null){
                   withContext(Dispatchers.IO){val _ = runCatching{stores.db(live.slot).hydrate(live)}}
               }
           }
           val previewScroll=key(live.identity){rememberScrollState()}
           var details by remember(live.identity){mutableStateOf(false)}
           com.itos.coui.layout.Scaffold(
               topBar={com.itos.coui.topappbar.TopAppBar(title={T("预览",17,true)},navigationIcon={RoundBack{backFrom("preview")}})}
           ){pad->
               Column(Modifier.fillMaxSize().verticalScroll(previewScroll)
                   .padding(start=12.dp,end=12.dp,top=pad.calculateTopPadding()+8.dp,bottom=pad.calculateBottomPadding()+16.dp),
                   verticalArrangement=Arrangement.spacedBy(10.dp)){
                   T(oneLine(live.title).ifBlank{"（无主题）"},22,true,lines=10)
                   val shown=contactDisplay(live.from,senderLabel(live.from),contactBook,ownAddresses)
                   Row(verticalAlignment=Alignment.CenterVertically){
                       Row(Modifier.weight(1f).then(if(shown.contact!=null) Modifier.clickable{contactOverlay=shown.contact} else Modifier),
                           verticalAlignment=Alignment.CenterVertically){
                           T(shown.name,16,true,a,Modifier.weight(1f,fill=false))
                           if(shown.saved?.vip==true)VipCrown(filled=true,modifier=Modifier.padding(start=6.dp))
                       }
                       T(stamp(live.time),12,c=muted)
                       ReaderDetailsToggle(details){details=!details}
                   }
                   if(details) ReaderAddresses(live.from,owner.address,
                       senderContact=shown.contact,accountContact=null,onContact={ contactOverlay=it })
                   val body=live.body
                   val markup=live.html
                   if(body==null && markup.isNullOrBlank()){
                       T("正文尚未下载，暂无可预览内容",14,c=muted)
                   }else if(!markup.isNullOrBlank()){
                       HtmlReader(markup,size,owner.owner,vault,fallbackContent=body){}
                   }else if(body!=null){
                       androidx.compose.foundation.text.selection.SelectionContainer{
                           T(body,size,lines=Int.MAX_VALUE)
                       }
                   }
               }
           }
       }
      }
      "reader" -> {
       // Capture the requested scope, not validMailboxScope's all-mailbox fallback.
       // A removed/replaced account must not widen an already open reader visit.
       val readerScope = remember { captureReaderMailboxScope(accounts, selected) }
       // Freeze the VIP scope when the reader opens: un-starring a VIP in the contact
       // overlay must not shrink the pager and auto-close the mail being read.
       val readerVipKeys = remember(filter, readerScope) {
           if (filter == MailTab.VIP) {
               val book = contactBook
               readerScopeLetters(snapshot, readerScope).mapNotNull { mail ->
                   val key = contactFrom(mail.from)?.key.orEmpty()
                   key.takeIf { it.isNotEmpty() && book.byEmail[it]?.vip == true }
               }.toSet()
           } else null
       }
       val readerList=remember(snapshot,readerScope,readerVipKeys,open){
           val list=readerMailboxLetters(snapshot,readerScope,readerVipKeys,open)
           list to list.joinToString(","){it.identity.toString()}
       }
       val mailList=readerList.first
       val mailOrderKey=readerList.second
       val latestMailList=rememberUpdatedState(mailList)
       val latestAccounts=rememberUpdatedState(accounts)
       val latestOpen=rememberUpdatedState(open)
       val startIndex=mailList.indexOfFirst{it.identity==open}
       if(open==0L || startIndex<0){LaunchedEffect(stack.lastOrNull(),readerReplySession==null){if(stack.lastOrNull()=="reader" && readerReplySession==null)backFrom("reader")}}
       else {
        val pagerState=rememberPagerState(initialPage=startIndex,pageCount={latestMailList.value.size})
        var readerBodyState by remember{mutableStateOf(ReaderBodyLoadState())}
        var readerLocalBody by remember{mutableStateOf<ReaderLocalBody?>(null)}
        var readerRetryTick by remember{mutableIntStateOf(0)}
        val translatingIds=remember{mutableStateListOf<Long>()}
        var readerTranslationEngine by remember{mutableStateOf<String?>(null)}
        var translationLanguage by remember{mutableStateOf("简体中文")}
        // Publish the engine only after the saved language is resolved. An early tap can't
        // launch a request in the default language or be overwritten by a late settings read.
        if(readerTranslationEngine==null && stack.lastOrNull()=="reader")LaunchedEffect(vault){
            val saved=readerLanguageMutex.withLock {
                withContext(Dispatchers.IO){runCatching{vault.read("app",LocalVault.SETTINGS,TRANSLATION_LANGUAGE_KEY)}.getOrNull()}
            }
            if(saved!=null && saved in TRANSLATION_LANGUAGES)translationLanguage=saved
            readerTranslationEngine=withContext(Dispatchers.IO){
                runCatching{readReaderTranslationEngine(vault)}.getOrNull()
            }
        }
        // A previously opened pager page is not authorization to start a new request.
        // Clear Google mode only when leaving the reader or settling on a different mail;
        // an unsettled drag/scroll jitter must not cancel or clear the current translation.
        val settledIdentity=mailList.getOrNull(pagerState.settledPage)?.identity?.takeIf{it==open} ?: open.takeIf{it!=0L}
        LaunchedEffect(pagerState.settledPage,settledIdentity,stack.lastOrNull(),readerTranslationEngine){
            val drop=googleTranslatingIdsToClear(stack.lastOrNull(),readerTranslationEngine,settledIdentity,translatingIds)
            drop.forEach{translatingIds.remove(it)}
        }
        // Single hydrate source: re-anchor open on route/list changes, then only settled page
        // and its source/generation trigger disk reads. Drag jitter, prepends, reorders and
        // same-UID source changes are revalidated before sync or mark-read.
        LaunchedEffect(pagerState,mailOrderKey,stack.lastOrNull()=="reader"){
            if(stack.lastOrNull()!="reader")return@LaunchedEffect
            snapshotFlow{pagerState.isScrollInProgress}.first{!it}
            val anchorList=latestMailList.value
            val anchorIndex=anchorList.indexOfFirst{it.identity==latestOpen.value}
            if(anchorIndex>=0 && anchorIndex!=pagerState.currentPage)pagerState.scrollToPage(anchorIndex)
            snapshotFlow{
                val list=latestMailList.value
                val page=pagerState.settledPage
                val mail=list.getOrNull(page)
                val account=mail?.let{m->latestAccounts.value.firstOrNull{it.slot==m.slot}}
                ReaderSettleKey(page,list.size,mail?.identity?:0L,mail?.sourceKey(),account?.generation) to readerRetryTick
            }.collectLatest{ settled->
                val snap=settled.first
                val plan=readerPageSettlePlan(
                    route=stack.lastOrNull(),
                    openIdentity=latestOpen.value,
                    settledPage=snap.page,
                    listSize=snap.listSize,
                    settledIdentity=snap.identity,
                    bodyLoaded=latestMailList.value.getOrNull(snap.page)?.let{readerHasBodyContent(it.body,it.html)}==true,
                )
                val settle=plan.settleIdentity ?: return@collectLatest
                val target=latestMailList.value.getOrNull(snap.page) ?: return@collectLatest
                val sourceKey=snap.sourceKey ?: return@collectLatest
                val generation=snap.generation ?: return@collectLatest
                val targetAccount=latestAccounts.value.firstOrNull{it.slot==target.slot}
                if(pagerState.settledPage!=snap.page ||
                    snap.identity!=settle ||
                    target.identity!=settle ||
                    target.sourceKey()!=sourceKey ||
                    targetAccount?.generation!=generation)return@collectLatest
                if(open!=settle)open=settle
                fun stillValid():Boolean{
                    val list=latestMailList.value
                    val page=pagerState.settledPage
                    val mail=list.getOrNull(page)
                    val account=mail?.let{m->latestAccounts.value.firstOrNull{it.slot==m.slot}}
                    return readerSourceStillValid(
                        route=stack.lastOrNull(),
                        openIdentity=open,
                        settledPage=page,
                        listSize=list.size,
                        settledIdentity=mail?.identity?:0L,
                        sourceKey=mail?.sourceKey(),
                        generation=account?.generation,
                        targetIdentity=settle,
                        targetSourceKey=sourceKey,
                        targetGeneration=generation,
                    )
                }
                if(!stillValid())return@collectLatest
                val bodyKey=readerBodyLoadKey(settle,sourceKey,generation) ?: return@collectLatest
                val staleLocal=readerLocalBody
                if(staleLocal!=null && (staleLocal.identity!=settle || staleLocal.sourceKey!=sourceKey || staleLocal.generation!=generation)){
                    readerLocalBody=null
                }
                var hydrated:Letter?=null
                if(plan.hydrateIdentity!=null){
                    readerBodyState=readerBeginHydrate(readerBodyState,bodyKey)
                    try{
                        hydrated=withContext(Dispatchers.IO){runCatching{stores.db(target.slot).hydrate(target)}.getOrNull()}
                    }finally{
                        readerBodyState=readerFinishHydrate(readerBodyState,bodyKey)
                    }
                }
                if(!stillValid())return@collectLatest
                val live=latestMailList.value.getOrNull(pagerState.settledPage)?.takeIf{it.identity==settle} ?: return@collectLatest
                val hydratedBody=hydrated?.body
                val hydratedHtml=hydrated?.html
                val hasHydrated=readerHasBodyContent(hydratedBody,hydratedHtml)
                if(hasHydrated){
                    readerLocalBody=ReaderLocalBody(settle,sourceKey,generation,hydratedBody,hydratedHtml)
                }
                val hasLive=readerHasBodyContent(live.body,live.html)
                val bodyPresent=hasLive || hasHydrated
                val html=if(hasLive)live.html else hydratedHtml
                val needsLayout=if(bodyPresent) withContext(Dispatchers.Default){needsMailLayout(html)} else false
                if(!stillValid())return@collectLatest
                when(readerPostHydrateAction(bodyPresent,needsLayout,live.unread,auto)){
                    ReaderPostAction.SYNC->{
                        interruptSync(true)
                        while(stillValid() && busy){
                            snapshotFlow{busy}.first{!it}
                        }
                        if(!stillValid())return@collectLatest
                        val syncMail=latestMailList.value.getOrNull(pagerState.settledPage)?.takeIf{it.identity==settle} ?: return@collectLatest
                        if(!busy){
                            readerBodyState=readerClearFailed(readerBodyState,bodyKey)
                            val started=sync(id=syncMail.uid,mark=auto && syncMail.unread,singleAccounts=latestAccounts.value)
                            if(!started){
                                if(stillValid())readerBodyState=readerMarkFailed(readerBodyState,bodyKey)
                                return@collectLatest
                            }
                            snapshotFlow{busy}.first{!it}
                            if(!stillValid())return@collectLatest
                            val refreshed=latestMailList.value.getOrNull(pagerState.settledPage)?.takeIf{it.identity==settle} ?: return@collectLatest
                            if(readerHasBodyContent(refreshed.body,refreshed.html)){
                                readerBodyState=readerClearFailed(readerBodyState,bodyKey)
                            }else{
                                val fetched=withContext(Dispatchers.IO){runCatching{stores.db(refreshed.slot).hydrate(refreshed)}.getOrNull()}
                                if(!stillValid())return@collectLatest
                                val fetchedBody=fetched?.body
                                val fetchedHtml=fetched?.html
                                if(readerHasBodyContent(fetchedBody,fetchedHtml)){
                                    readerLocalBody=ReaderLocalBody(settle,sourceKey,generation,fetchedBody,fetchedHtml)
                                    readerBodyState=readerClearFailed(readerBodyState,bodyKey)
                                }else{
                                    readerBodyState=readerMarkFailed(readerBodyState,bodyKey)
                                }
                            }
                        }
                    }
                    ReaderPostAction.MARK_READ->batch(listOf(live),BatchAction.READ,single=true,baseAccounts=latestAccounts.value)
                    ReaderPostAction.NONE->Unit
                }
            }
        }
        // Never follow currentPage during an unsettled drag: keep the open mail's export/translation scope.
        val current=mailList.getOrNull(pagerState.settledPage)?.takeIf{it.identity==open}
            ?: mailList.firstOrNull{it.identity==open}
            ?: mailList.getOrNull(startIndex) ?: mailList.first()
        val acc=accounts.firstOrNull{it.slot==current.slot}
        if(acc==null){LaunchedEffect(stack.lastOrNull(),readerReplySession==null){if(stack.lastOrNull()=="reader" && readerReplySession==null)backFrom("reader")}}
        else {
         val exportVisible=remember(current.identity){mutableStateOf(false)}
         var exportMemory by remember(current.identity){mutableStateOf<ExportTranslationMemory?>(null)}
         var exportLiveVersion by remember(current.identity){mutableStateOf("")}
         var readerBilingualMode by remember{mutableStateOf(prefs.getBoolean("reader_bilingual_mode",false))}
         val translating=current.identity in translatingIds
         val currentRole=readerPageRole(stack.lastOrNull(),open,current.identity,pagerState.settledPage,startIndex,mailList.size)
         val readerOwner=remember(acc.slot,acc.address){acc.owner}
         val display=remember(readerOwner,current.identity,current.messageId,current.title,current.body,current.html,
             readerTranslationEngine,translationLanguage,currentRole,translating){
             ReaderTranslationDisplay(translationLanguage,readerTranslationEngine,translating)
         }
         // Invalidate callbacks from an old page, source, language or dismissed translation,
         // including when the user later returns to the same mail and language.
         DisposableEffect(display){
             display.attached=currentRole==ReaderPageRole.FULL
             onDispose{display.attached=false}
         }
         fun currentTranslation()=display.attached && stack.lastOrNull()=="reader" && open==current.identity &&
             latestMailList.value.getOrNull(pagerState.settledPage)?.identity==current.identity &&
             display.language==translationLanguage && display.engine==readerTranslationEngine &&
             display.requested==(current.identity in translatingIds)
         val showTranslation=readerTranslationVisible(currentRole,translating,readerTranslationEngine)
         val readiness=display.readiness
         val translationComplete=showTranslation && readiness.complete
         val currentMode=readiness.mode(display.original,readerBilingualMode)
         val currentOriginalMode=currentMode==ReaderTranslationMode.ORIGINAL
         val labels=listOf("回复 / 转发",if(current.star)"取消收藏" else "收藏","删除",if(translationComplete){if(currentOriginalMode)"译文" else "原文"}else "翻译")
         val readerBubbleMenuIcon = remember { readerBubbleMenuIcon() }
         val icons=remember(current.star,translationComplete,readerBubbleMenuIcon){listOf(readerBubbleMenuIcon,readerIcon(1,current.star),readerTrashIcon,readerIcon(2,false))}
         val itemEnabled:(Int)->Boolean={ i->if(i==0)(readerReplyReady(stack.lastOrNull()=="reader",current.body!=null,true,busy,activeKind,readerReplySession!=null) || (readerReplyMenuOpen && stack.lastOrNull()=="reader")) else (!busy || activeKind==2) && (current.body!=null||i==1||i==2) }
         fun startReaderReply(forward:Boolean){
          if(readerReplySession!=null)return
          if(!readerReplyReady(stack.lastOrNull()=="reader",current.body!=null,true,busy,activeKind,false)){ if(current.body==null)note="请先下载正文"; return }
          readerReplyMenuOpen=false
          if(!busy)note=""
          readerReplySeq++
          val mode=if(forward)ReaderReplyMode.FORWARD else ReaderReplyMode.REPLY
          // The MailEditor inside the sheet shows 收件人 / 主题 / 正文 first; an empty draft keeps
          // Cc/Bcc folded, and switching the mode later never reuses the stale request account.
          readerReplySession=ReaderReplyRequest(readerReplySeq,current.identity,mode,EditDraft(acc,readerRespondDraft(current,forward)),aiSource=current)
         }
         val toggleReaderReplyMenu:()->Unit={ if(readerReplyMenuOpen)readerReplyMenuOpen=false else if(itemEnabled(0))readerReplyMenuOpen=true }
         val dismissReaderReplyMenu:()->Unit={ readerReplyMenuOpen=false }
         val runAction:(Int)->Unit={i->when(i){
          0->if(readerReplyMenuOpen)readerReplyMenuOpen=false else if(itemEnabled(0))readerReplyMenuOpen=true
          1->update(current,if(current.star)BatchAction.UNSTAR else BatchAction.STAR)
          2->if(!busy || activeKind==2)toTrash=listOf(current)
          3->if(!busy && currentTranslation()){when{
           display.readiness.complete->display.original=!display.original
           translating->translatingIds.remove(current.identity)
           else->translatingIds.add(current.identity)
          }}
         }}
         val readerBarScroll=rememberBottomBarScroll(autoHideBar,{barVisible=false},{barVisible=true})
         val readerBarOffset=bottomBarOffset(barVisible)
         LaunchedEffect(current.identity,translating){barVisible=true}
         com.itos.coui.layout.Scaffold(
          modifier=Modifier.nestedScroll(readerBarScroll),
          topBar={com.itos.coui.topappbar.TopAppBar(title={
           if(showTranslation)ReaderTranslationCapsule(
            language=display.language,expanded=readiness.expanded,mode=currentMode,
            onMode={ selectedMode->
             if(currentTranslation() && display.readiness.expanded){
              display.original=selectedMode==ReaderTranslationMode.ORIGINAL
              val preferBilingual=selectedMode.bilingualPreference
              if(preferBilingual!=null && preferBilingual!=readerBilingualMode){
               readerBilingualMode=preferBilingual
               prefs.edit().putBoolean("reader_bilingual_mode",preferBilingual).apply()
              }
             }
            },
            onLanguage={if(currentTranslation())display.picker=ReaderLanguageOpening(display.language)},
           )
          },
           colors=com.itos.coui.topappbar.CouiTopAppBarDefaults.colors(backgroundColor=Color.Transparent),
           navigationIcon={RoundBack{backFrom("reader")}},
           actions={
            TopIconAction(readerDownloadIcon,"导出邮件",true,colors.onSurface){dismissReaderReplyMenu();exportVisible.value=true}
           })},
          bottomBar={
           ReaderBottomBar(
            labels=labels,
            icons=icons,
            itemEnabled=itemEnabled,
            menuOpen=readerReplyMenuOpen,
            onMenuToggle={ toggleReaderReplyMenu() },
            onMenuDismiss={ dismissReaderReplyMenu() },
            onMenuAction={ mode-> startReaderReply(mode.forward) },
            onRunAction={ i-> if(i==0)runAction(0) else if(itemEnabled(i))runAction(i) },
            modifier=Modifier.offset{readerBarOffset}.fillMaxWidth().navigationBarsPadding().padding(10.dp)
           )
          }
         ){pad->
          // Keep one lightweight adjacent placeholder per side for smooth dragging; only the settled open mail renders fully.
          HorizontalPager(state=pagerState,key={ page->latestMailList.value.getOrNull(page)?.identity ?: page },modifier=Modifier.fillMaxSize(),pageSpacing=12.dp,beyondViewportPageCount=1){ page->
           val mail=latestMailList.value.getOrNull(page)
           val pageAcc=if(mail==null)null else accounts.firstOrNull{it.slot==mail.slot}
           if(mail!=null && pageAcc!=null){
            val readerScroll=key(mail.identity){rememberScrollState()}
            val pageRole=readerPageRole(stack.lastOrNull(),open,mail.identity,pagerState.settledPage,page,latestMailList.value.size)
            if(pageRole!=ReaderPageRole.FULL){
             if(pageRole==ReaderPageRole.PLACEHOLDER){
              val placeholderShown=contactDisplay(mail.from,senderLabel(mail.from),contactBook,ownAddresses)
              val placeholderSummary=remember(mail.identity,mail.preview,mail.body){readerPlaceholderSummary(mail.preview,mail.body)}
              Column(Modifier.fillMaxSize().padding(start=12.dp,end=12.dp,top=pad.calculateTopPadding()+8.dp,bottom=pad.calculateBottomPadding()+16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
               T(mail.title,22,true,lines=2)
               Row(verticalAlignment=Alignment.CenterVertically){
                T(placeholderShown.name,16,true,a,Modifier.weight(1f,fill=false))
                T(stamp(mail.time),12,c=muted)
               }
               if(placeholderSummary.isNotEmpty())T(placeholderSummary,15,c=muted,lines=4)
              }
             }
             return@HorizontalPager
            }
            val liveHasContent=readerHasBodyContent(mail.body,mail.html)
            val pageSourceKey=mail.sourceKey()
            val localBody=if(liveHasContent)null else readerLocalBodyFor(readerLocalBody,mail.identity,pageSourceKey,pageAcc.generation)
            val displayBody=if(liveHasContent)mail.body else localBody?.body
            val displayHtml=if(liveHasContent)mail.html else localBody?.html
            val bodyKey=readerBodyLoadKey(mail.identity,pageSourceKey,pageAcc.generation)
            val singleSync=busy && activeKind==2
            val bodyDecision=readerBodyDecision(
                hasContent=readerHasBodyContent(displayBody,displayHtml),
                hasPreview=!mail.preview.isNullOrBlank(),
                hydrating=bodyKey!=null && readerBodyState.hydrating==bodyKey,
                downloading=singleSync,
                failed=bodyKey!=null && readerBodyState.failed==bodyKey,
            )
            var details by remember(pageAcc.owner,pageAcc.generation,pageAcc.oauth,mail.identity,mail.messageId,mail.title,mail.body,mail.html){mutableStateOf(false)}
            val pageTranslating=showTranslation && mail.identity==current.identity && mail.identity in translatingIds
            val googleActive=pageTranslating && readerTranslationEngine=="google"
            val aiActive=pageTranslating && readerTranslationEngine=="ai"
            val googlePageActive=googleReaderPageActive(stack.lastOrNull(),pagerState.settledPage,page)
            val googleState=remember(pageAcc.owner,mail.identity,mail.messageId,mail.title,mail.body,mail.html,translationLanguage){GoogleReaderState()}
            val aiState=remember(pageAcc.owner,mail.identity,mail.messageId,mail.title,mail.body,mail.html,translationLanguage){AiReaderState()}
            fun liveStatus()=when{
             !googlePageActive->null
             aiActive->aiStatusModel(aiState.running,aiState.complete,aiState.completed,aiState.total,aiState.localError,aiState.requested,aiState.skipped,translationLanguage)
             googleActive->googleState.consent?.let{onlineConsent->
              googleStatusModel(googleState.running,googleState.result,googleState.localError,googleState.requested,onlineConsent)
             }
             else->null
            }
            val pageStatus=liveStatus()
            val snapGPlan=googleState.plan
            val snapGResult=googleState.result
            val snapAiPlan=aiState.plan
            val snapAiValues=aiState.values
            // Check the complete result once, not on every chunk, mode change or status animation.
            val pageReadiness=remember(display,pageStatus?.phase,
                System.identityHashCode(snapGPlan),System.identityHashCode(snapGResult),
                System.identityHashCode(snapAiPlan),System.identityHashCode(snapAiValues)){
                readerTranslationReadiness(pageStatus?.phase){
                    readerBilingualSwitchAvailable(
                        pageActive=googlePageActive,bodyLoaded=mail.body!=null,
                        googleActive=googleActive,aiActive=aiActive,
                        googlePlan=snapGPlan,googleResult=snapGResult,
                        aiPlan=snapAiPlan,aiValues=snapAiValues,
                        aiComplete=aiActive && aiState.complete,aiSkipped=aiState.skipped,
                        googleError=googleState.localError,aiError=aiState.localError,
                    )
                }
            }
            val pageMode=pageReadiness.mode(display.original,readerBilingualMode)
            val googleTranslated=googleActive && pageMode!=ReaderTranslationMode.ORIGINAL
            val aiTranslated=aiActive && pageMode!=ReaderTranslationMode.ORIGINAL
            val biSelected=pageMode==ReaderTranslationMode.BILINGUAL
            SideEffect {
             if(page==pagerState.settledPage && mail.identity==current.identity){
              display.readiness=pageReadiness
              exportMemory=ExportTranslationMemory(engine = readerTranslationEngine ?: "google", aiPlan = aiState.plan, aiValues = aiState.values, aiComplete = aiState.complete, language = translationLanguage)
              val gr=googleState.result
              exportLiveVersion=(readerTranslationEngine?:"google")+"|"+translationLanguage+
                  "|g:"+(gr?.signature?:"")+":"+(gr?.completed?:-1)+"/"+(gr?.total?:-1)+":"+googleState.running+
                  "|a:"+aiState.signature+":"+aiState.complete+":"+aiState.completed+":"+System.identityHashCode(aiState.values)
             }
            }
            val onStatusAction:(GoogleStatusPhase)->Unit={phase->
             if(currentTranslation() && phase==liveStatus()?.phase)when(phase){
              GoogleStatusPhase.NEEDS_CONSENT->if(googleReaderPageActive(stack.lastOrNull(),pagerState.settledPage,page) &&
                  open==mail.identity && googleState.consent==false && mail.identity in translatingIds){
               googleState.onOriginal?.invoke()
               translatingIds.clear()
               readerTranslationEngine=null
               push("translation")
              }
              GoogleStatusPhase.COMPLETE->Unit
              GoogleStatusPhase.SKIPPED->(if(aiActive)aiState.onOriginal else googleState.onOriginal)?.invoke()
              GoogleStatusPhase.TRANSLATING->(if(aiActive)aiState.onCancel else googleState.onCancel)?.invoke()
              GoogleStatusPhase.FAILED,GoogleStatusPhase.PAUSED->(if(aiActive)aiState.onRetry else googleState.onRetry)?.invoke()
             }
            }
            // Keep the settings action visible even when the user is far down a long message.
            val consentBar=pageStatus?.takeIf{it.phase==GoogleStatusPhase.NEEDS_CONSENT}
            val liveGoogleStatus=if(consentBar==null)pageStatus else null
            Column(Modifier.fillMaxSize()){
             if(consentBar!=null){
              Box(Modifier.fillMaxWidth().padding(start=12.dp,end=12.dp,top=pad.calculateTopPadding()+8.dp)){
               GoogleTranslationStatusBar(consentBar,onStatusAction)
              }
             }
            Column(Modifier.fillMaxSize().verticalScroll(readerScroll).padding(start=12.dp,end=12.dp,top=if(consentBar!=null)8.dp else pad.calculateTopPadding()+8.dp,bottom=pad.calculateBottomPadding()+16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
             T(if(googleTranslated)googleDisplaySubject(mail.title,googleState.plan,googleState.result) else mail.title,22,true,m=Modifier.animateContentSize(),lines=10)
             val shown=contactDisplay(mail.from,senderLabel(mail.from),contactBook,ownAddresses)
             Row(verticalAlignment=Alignment.CenterVertically){
              Row(Modifier.weight(1f).then(if(shown.contact!=null) Modifier.clickable{ contactOverlay=shown.contact } else Modifier),
                  verticalAlignment=Alignment.CenterVertically){
               T(shown.name,16,true,a,Modifier.weight(1f,fill=false))
               if(shown.saved?.vip==true)VipCrown(filled=true,modifier=Modifier.padding(start=6.dp))
              }
              T(stamp(mail.time),12,c=muted)
              ReaderDetailsToggle(details) { details=!details }
             }
             // Conditional composition owns the entire details lifetime, including temporary AI results.
             if(details) {
              ReaderAddresses(mail.from,pageAcc.address,
                  senderContact=shown.contact,accountContact=null,onContact={ contactOverlay=it })
              AiDetailsSummary(vault,pageAcc,mail,
                  active=pageRole==ReaderPageRole.FULL && googlePageActive && mail.identity==current.identity &&
                      !pagerState.isScrollInProgress && !busy && readerReplySession==null && mail.body!=null)
             }
             val code=remember(mail.identity,mail.title,mail.body){verificationCode(mail.title,mail.body)}
             if(code!=null)VerifyCodeCard(code,!busy){
              if(copyVerifyCode(this@MainActivity,code)){
               if(note=="验证码已复制" || note=="复制失败，请长按正文手动选择")note=""
               toast.show("已复制到剪贴板")
              }else note="复制失败，请长按正文手动选择"
             }
             if(note.isNotEmpty() && !singleSync)T(note,14,c=muted,lines=3)
             // freshSuccess is true only for a real freshly completed run (never full cache hits).
             // Mode switches do not restart this 2s delay because the keys exclude the display mode.
             val freshTranslationSuccess=(aiActive && aiState.freshSuccess) || (googleActive && googleState.freshSuccess)
             var successExpired by remember(googleState,aiState,freshTranslationSuccess){mutableStateOf(false)}
             LaunchedEffect(googleState,aiState,freshTranslationSuccess){
                 if(freshTranslationSuccess){ delay(2000L); successExpired=true }
             }
             // No surrounding layout: a hidden status must not consume a spacedBy slot.
             if(liveGoogleStatus!=null){
              AnimatedVisibility(
                  visible=liveGoogleStatus.phase!=GoogleStatusPhase.COMPLETE || (freshTranslationSuccess && !successExpired),
                  enter=expandVertically(animationSpec=tween(220))+fadeIn(tween(180)),
                  exit=shrinkVertically(animationSpec=tween(180))+fadeOut(tween(120))
              ){
                  GoogleTranslationStatusBar(liveGoogleStatus,onStatusAction)
              }
             }
             val markup=displayHtml
             // Original mode restores rich HTML even when AI was rendering a plain-text plan.
             val aiPlainMode=aiTranslated && aiState.plan!=null && !aiState.plan!!.rich
             val plainRenderBranch=markup.isNullOrBlank() || aiPlainMode
             // Snapshot Compose states on main thread; coroutine only touches immutable local snapshots.
             val plainBodySnap=mail.body.orEmpty()
             val plainLangSnap=translationLanguage
             val plainGPlanSnap=if(plainRenderBranch) snapGPlan else null
             val plainGResultSnap=if(plainRenderBranch) snapGResult else null
             val plainAiPlanSnap=if(plainRenderBranch && aiPlainMode) snapAiPlan else null
             val plainAiValuesSnap=if(plainRenderBranch && aiPlainMode) snapAiValues else null
             val plainBiToken="${mail.identity}|$plainLangSnap|${System.identityHashCode(plainGPlanSnap)}|${System.identityHashCode(plainGResultSnap)}|${System.identityHashCode(plainAiPlanSnap)}|${System.identityHashCode(plainAiValuesSnap)}"
             val plainBiState by produceState<Triple<String,Boolean,String?>>(Triple("",false,null),biSelected,plainBiToken){
                 if(!biSelected || !plainRenderBranch){
                     // Inactive is not a failed pairing on the first frame after switching back.
                     value=Triple(plainBiToken,false,null)
                     return@produceState
                 }
                 val text=withContext(Dispatchers.Default){
                     readerBilingualPlainSafely(
                         plainBodySnap,plainGPlanSnap,plainGResultSnap,plainAiPlanSnap,plainAiValuesSnap,
                     )
                 }
                 value=Triple(plainBiToken,true,text)
             }
             val plainBiReady=plainBiState.first==plainBiToken && plainBiState.second
             if(bodyDecision.view!=ReaderBodyView.CONTENT){
              if(bodyDecision.showPreview){
               val previewText=mail.preview.orEmpty()
               if(previewText.isNotBlank())T(previewText,size,c=muted,lines=8)
              }
              when(bodyDecision.view){
               ReaderBodyView.LOADING_LOCAL->{
                val showLocalHint=rememberDelayedLoading(bodyDecision.showStatus,bodyKey to ReaderBodyView.LOADING_LOCAL)
                if(showLocalHint)T("正在读取正文…",14,c=muted)
               }
               ReaderBodyView.DOWNLOADING->{
                val showDownloadHint=rememberDelayedLoading(bodyDecision.showStatus,bodyKey to ReaderBodyView.DOWNLOADING)
                if(showDownloadHint)T("正在下载正文…",14,c=muted)
               }
               ReaderBodyView.FAILED->Action("重试下载正文",!busy && bodyKey!=null){
                if(bodyKey!=null){
                 readerBodyState=readerClearFailed(readerBodyState,bodyKey)
                 readerRetryTick++
                }
               }
               ReaderBodyView.WAITING->{
                val showWaitHint=rememberDelayedLoading(bodyKey!=null,bodyKey to ReaderBodyView.WAITING)
                if(showWaitHint)T("正在读取正文…",14,c=muted)
               }
              }
             }else{
              // Engine loading, Google and AI modes share this HtmlReader call site, so resolving
              // the engine or receiving translation chunks never disposes or recreates the WebView.
              if(!markup.isNullOrBlank() && !aiPlainMode)HtmlReader(markup,size,pageAcc.owner,vault,
                  if(googleTranslated)googleState.plan else null,
                  if(googleTranslated)googleState.result else null,
                  aiPlan=if(aiTranslated)aiState.plan else null,
                  aiValues=if(aiTranslated)aiState.values else null,
                  aiComplete=aiTranslated && aiState.complete,
                  aiFailed=aiTranslated && aiState.localError.isNotEmpty(),
                  fallbackContent=displayBody,
                  onRedownload={sync(id=mail.uid,singleAccounts=latestAccounts.value)},
                  bilingual=biSelected){ }
              else {
               val biText=if(plainBiReady)plainBiState.third else null
               val showUnpaired=biSelected && plainBiReady && biText==null
               if(biSelected && biText!=null){
                androidx.compose.foundation.text.selection.SelectionContainer{T(biText,size,lines=Int.MAX_VALUE)}
               }else{
                if(showUnpaired)T("原文与译文暂无法可靠配对，当前仍显示译文",13,c=muted,lines=3)
                androidx.compose.foundation.text.selection.SelectionContainer{T(when{
                    googleTranslated->googleDisplayPlain(mail.body.orEmpty(),googleState.plan,googleState.result)
                    aiTranslated->aiDisplayPlain(mail.body.orEmpty(),aiState.plan,aiState.values)
                    else->displayBody.orEmpty()
                },size,lines=Int.MAX_VALUE)}
               }
              }
              if(googleActive)GoogleReaderTranslation(vault,stores.db(pageAcc.slot),pageAcc,mail,
                  active=googlePageActive,
                  onOriginal={if(currentTranslation())translatingIds.remove(mail.identity)},state=googleState,
                  languageCode=googleLanguageCode(translationLanguage))
              if(aiActive)AiReaderTranslation(vault,pageAcc,mail,
                  active=googlePageActive,
                  onOriginal={if(currentTranslation())translatingIds.remove(mail.identity)},state=aiState,
                  language=translationLanguage)
             }
             IncomingFiles(pageAcc,mail,stores,!busy && page==pagerState.settledPage,active=page==pagerState.settledPage && stack.lastOrNull()=="reader")
            }
            }
           }
          }
         }
         // Keep per-chunk export snapshot reads out of the reader route's recomposition scope.
         val exportHost: @Composable () -> Unit = {
          MailExportSheet(exportVisible,current,acc,vault,translationLanguage,readerTranslationEngine ?: "google",exportMemory,stores=stores,contentVersion=exportLiveVersion)
         }
         exportHost()
         LaunchedEffect(current.identity,stack.lastOrNull()){
          if(readerReplyMenuOpen)readerReplyMenuOpen=false
          val req=readerReplySession
          if(req!=null && (req.mailIdentity!=current.identity || stack.lastOrNull()!="reader")){
           val r=readerCloseRequester
           if(r!=null)r.invoke() else clearReaderReplySession()
          }
         }
         DisposableEffect(Unit){
          onDispose{ readerReplyMenuOpen=false }
         }
         // MailChoices synchronously calls close before choose. Check the last composed
         // opening, not the flag just cleared by close; an old dialog can't affect a new one.
         val picker=display.picker
         val activePicker by rememberUpdatedState(picker)
         MailChoices(showTranslation && picker!=null,"翻译语言",TRANSLATION_LANGUAGES,
             TRANSLATION_LANGUAGES.indexOf(display.language),{if(display.picker===picker)display.picker=null}){ idx->
          val picked=picker?.changedLanguage(activePicker,idx)
          if(picked!=null && currentTranslation()){
           translationLanguage=picked
           scope.launch(start=kotlinx.coroutines.CoroutineStart.UNDISPATCHED){
            readerLanguageMutex.withLock {
             withContext(Dispatchers.IO){val _ = runCatching{vault.write("app",LocalVault.SETTINGS,TRANSLATION_LANGUAGE_KEY,picked)}}
            }
           }
          }
         }
        }
       }
       // Single sheet host for this reader route: kept outside the acc/startIndex branches so a
       // mail removed in the background cannot drop the live compose session (draft stays editable).
       ReaderReplySheetHost(
        request=readerReplySession,
        accounts=accounts,
        contactBook=contactBook,
        stores=stores,
        vault=vault,
        activity=this@MainActivity,
        onCloseRequest={ clearReaderReplySession() },
        onEditorFinished={ warning-> note=warning; clearReaderReplySession() },
        onCloseController={ readerCloseRequester=it }
       )
      }
      "thread" -> {
       val threadData = threadRowsState
       val threadLoading = threadKey != null && threadData?.first != threadKey
       val threadRows = if (threadLoading) emptyList() else threadData?.second.orEmpty()
       if (threadLoading) {
        com.itos.coui.layout.Scaffold(
         topBar = {
          com.itos.coui.topappbar.TopAppBar(
           title = { T("邮件会话", 17, true) },
           navigationIcon = { RoundBack { backFrom("thread") } })
         }
        ) { pad ->
         Box(Modifier.fillMaxSize().padding(pad).padding(18.dp)) {
          T("正在读取会话…", 15, c = muted)
         }
        }
       } else if (threadRows.isEmpty()) {
        LaunchedEffect(stack.lastOrNull()) { if (stack.lastOrNull() == "thread") backFrom("thread") }
       } else {
        val rowsInThread = threadRows
        val mails = rowsInThread.map { it.mail }
        val latest = mails.first()
        val title = subjectDisplay(latest.title).ifBlank { "（无主题）" }
        val threadIds = mails.mapTo(linkedSetOf()) { it.identity }
        val threadSelecting = threadSelection != null
        val threadOverscroll = rememberSelectionOverscrollConnection { threadSelecting }
        val chosenThread = mails.filter { it.identity in threadSelection.orEmpty() }
        val allThreadSelected = threadSelecting && chosenThread.size == mails.size && mails.isNotEmpty()
        val threadList = androidx.compose.foundation.lazy.rememberLazyListState()
        var threadTray by remember { mutableStateOf<RevealedMail?>(null) }
        LaunchedEffect(threadList) { snapshotFlow { threadList.isScrollInProgress }.collect { if (it) threadTray = null } }
        com.itos.coui.layout.Scaffold(
         topBar = {
          if (threadSelecting) {
           SelectionBar(chosenThread.size, allThreadSelected, busy && !mailReady,
            close = { threadSelection = null; note = "" },
            toggleAll = { threadSelection = if (allThreadSelected) emptySet() else threadIds })
          } else {
           com.itos.coui.topappbar.TopAppBar(
            title = { T(title, 17, true) },
            navigationIcon = { RoundBack { backFrom("thread") } },
            actions = { TopIconAction(selectAllIcon, if (allThreadSelected) "取消全选" else "全选", mailReady) {
             threadSelection = if (allThreadSelected) emptySet() else threadIds
            } })
          }
         },
         bottomBar = {
          if (threadSelecting) {
           BatchBar(chosenThread, busy && !mailReady, if (busy && !mailReady) "正在处理 $processed / ${chosenThread.size}" else note) { act ->
            val targets = chosenThread
            if (act == BatchAction.TRASH) toTrash = targets else {
             threadSelection = null
             batch(targets, act)
            }
           }
          }
         }
        ) { pad ->
         androidx.compose.foundation.lazy.LazyColumn(
          state = threadList,
          modifier = Modifier.fillMaxSize().nestedScroll(threadOverscroll).padding(horizontal = 16.dp),
          contentPadding = PaddingValues(top = pad.calculateTopPadding() + 8.dp, bottom = pad.calculateBottomPadding() + 16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
          overscrollEffect = null
         ) {
          if (note.isNotEmpty()) item(key = "thread-note", contentType = "note") {
           T(note, 13, c = muted, m = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), lines = 2)
          }
          items(count = rowsInThread.size, key = { rowsInThread[it].mail.identity }, contentType = { "thread-mail" }) { i ->
           val row = rowsInThread[i]
           val x = row.mail
           SwipeMailRow(Modifier.clip(InboxSingle), x, mailReady, threadSelecting, x.identity in threadSelection.orEmpty(), threadTray,
            reveal = { threadTray = it }, toggle = {
             if (mailReady) {
              threadTray = null; note = ""
              threadSelection = threadSelection.orEmpty().toggleMail(x.identity)
             }
            }, star = { threadTray = null; batch(listOf(x), if (x.star) BatchAction.UNSTAR else BatchAction.STAR) },
            trash = { threadTray = null; toTrash = listOf(x) },
            toggleRead = { threadTray = null; update(x,if(x.unread) BatchAction.READ else BatchAction.UNREAD) },
            open = { openMail(x) }, tapEnabled = true) { ThreadMailSummary(row, preview, contactBook, ownAddresses) }
          }
         }
        }
       }
      }
      "editor" -> {
       val draft=editor
       if(draft==null){LaunchedEffect(stack.lastOrNull()){if(stack.lastOrNull()=="editor")backFrom("editor")}}
       else Box(Modifier.fillMaxSize().background(colors.background)){
        key(draft.draft.id){MailEditor(this@MainActivity,draft,stores,vault,contactBook,accounts){warning->
            note=warning
            if(stack.lastOrNull()=="editor"){pop();editor=null}
        }}
       }
      }
     }
   }
   when (entryState) {
    AppEntryState.MAIN -> {
     val navDecorator=androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator<String>()
     val navEntries=androidx.navigation3.runtime.rememberDecoratedNavEntries(
         entries=stack.map{route->androidx.navigation3.runtime.NavEntry(route){render(route)}},
         entryDecorators=listOf(navDecorator)
     )
     val committingImap=stack.lastOrNull()=="account-form" && imapSetupStage==ImapSetupStage.COMMITTING
     com.itos.coui.navigation3.PredictiveBackNavDisplay(
         entries=navEntries,
         backHandlerEnabled=readerReplySession==null && !readerReplyMenuOpen && !committingImap,
         preset=if(backPreset=="aosp") com.itos.coui.navigation3.CouiBackPreset.AOSP else com.itos.coui.navigation3.CouiBackPreset.CHATGPT,
         usePredictiveTransition={ _, _ -> predictiveBack },
         onBack={backFrom(stack.lastOrNull()?:"home")}
     )
     BackHandler(enabled=committingImap){ /* Wait for publication before navigating. */ }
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
     draftConfirm?.let{request->
         val total=request.locals.size+request.remotes.size
         Confirm(
             if(total>1) "删除 ${total} 份草稿？" else "删除草稿？",
             "本地 ${request.locals.size} 份，服务器 ${request.remotes.size} 份。\n本地草稿会同时删除附件；服务器草稿将彻底删除且无法恢复。",
             "删除",
             {if(draftConfirm===request)draftConfirm=null}
         ){
             if(draftConfirm===request){
                 draftConfirm=null
                 runFolderActionNow(request.remotes,FolderAction.DELETE,request)
             }
         }
     }
     contactOverlay?.let{ target->
         ContactOverlay(
             target=target,
             store=contactStore,
             noticeResolver=noticeResolver,
             mails=scopeLetters,
             canCreate=contactCanCreate,
             onClose={contactOverlay=null},
             onWrite={address->openCompose(address){contactOverlay=null}},
             onMail={letter->
                 when{
                     stack.lastOrNull()=="preview"->previewMail=letter
                     "reader" in stack->{previewMail=letter;push("preview")}
                     else->openMail(letter)
                 }
             }
         )
     }
    }
    AppEntryState.ADD_ACCOUNT -> {
     val visit = onboardingForm
     val exit: () -> Unit = {
      if(busy)cancelNewAccountVerification(visit,true) else this@MainActivity.finish()
     }
     BackHandler(enabled = true) { exit() }
     DetailPage(visit.title, onBack = exit, ime = true) {
      AccountSetup(visit,busy,note,google={authorize()},submit={addr,secret,c -> submitAccount(visit,addr,secret,c)},
          verifying=imapSetupCanCancel(imapSetupStage,busy,imapVerifyVisit===visit),
          cancelVerify={cancelNewAccountVerification(visit,false)})
     }
    }
    AppEntryState.LOADING -> {
     Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      if (showStartupLoading) T("正在读取本地邮件…", 15, c = muted)
     }
    }
    AppEntryState.LOAD_FAILED -> {
     Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
      Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
       T(if(newImapSyncNoticeState!=null)"邮箱已保存，本地邮件读取失败" else "本地邮件读取失败", 15, c = muted)
       Action("重试", true) { if (!ready && !busy) { busy = true; initialAttempt++ } }
      }
     }
    }
   }
  }}
 }
 override fun onTrimMemory(level: Int) {
  super.onTrimMemory(level)
  if (::stores.isInitialized && (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level == android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)) {
   val _ = runCatching { stores.trimMemory(); RenderMemoryCache.shared.clear() }
  }
 }
 override fun onLowMemory() {
  super.onLowMemory()
  if (::stores.isInitialized) {
   val _ = runCatching { stores.trimMemory(); RenderMemoryCache.shared.clear() }
  }
 }
}
private class RecentContactsResult(
    val snapshot: InboxSnapshot,
    val slot: Int,
    val contacts: List<MailContact>
)
