package app.shixin.mail
import android.content.Context
import kotlinx.coroutines.*
internal data class Account @JvmOverloads constructor(val slot:Int,val address:String,val more:Boolean,val last:Long,val messages:List<Letter>,val oauth:Boolean=false,val accountName:String="",val senderNick:String="",val bccSelf:Boolean=false,val autoCache:Boolean=true,val settings:AccountSettings=AccountSettings(),val generation:String="")
internal class Accounts(private val ctx:Context){
 private val orderPrefs=ctx.getSharedPreferences("mailbox-order",Context.MODE_PRIVATE)
 private fun readOrder():List<String> = runCatching {
  val json=org.json.JSONArray(orderPrefs.getString("identities","[]"))
  (0 until json.length()).map { json.getString(it) }
 }.getOrDefault(emptyList())
 private fun saveOrder(accounts:List<Account>){
  orderPrefs.edit().putString("identities",org.json.JSONArray(accounts.map { it.orderKey }).toString()).apply()
 }
 @Synchronized fun reorder(accounts:List<Account>){
  saveOrder(orderedAccounts(headers(),accounts.map { it.orderKey }))
  MailDataBus.reordered()
 }
 private val slots=java.util.concurrent.ConcurrentHashMap<Int,Cache>()
 fun db(i:Int)=slots.computeIfAbsent(i){Cache(ctx,it)}
 fun trimMemory(){
  for(cache in slots.values) {
   val _ = runCatching { cache.trimBodyMemory() }
  }
 }
 private fun slotIds():List<Int>{
  val ids=ctx.databaseList().mapNotNull{Regex("mail-([0-9]+)[.]db").matchEntire(it)?.groupValues?.get(1)?.toIntOrNull()}
  return (listOf(0)+ids).distinct().sorted()
 }
 private fun readAccount(i:Int,previous:Account?=null,change:SlotChange?=null,headersOnly:Boolean=false):Account? {
  val c=db(i)
  return c.withLock {
   val meta=c.info()
   if(!isPublishedAccount(meta)) return@withLock null
   val ident=accountIdentity(meta) ?: return@withLock null
   val (addr,oauth,generation)=ident
   val cfg=AccountSettings.from(meta,addr,oauth)
   MailRouting.put(addr,cfg)
   val ids=change?.uids
   val messages=when {
    headersOnly -> emptyList()
    ids==null || previous==null || ident!=AccountIdentity(previous.address,previous.oauth,previous.generation) -> c.list()
    else -> mergeMailRows(previous.messages,ids,c.findAll(ids))
   }
   Account(i,addr,meta.optBoolean("more"),meta.optLong("last"),messages,oauth,cfg.accountName,cfg.senderNick,cfg.bccSelf,cfg.autoCache,cfg,generation)
  }
 }
 @Synchronized fun headers():List<Account> = slotIds().mapNotNull { readAccount(it,headersOnly=true) }

 // Only the last accepted disk snapshot is a valid baseline. Never include
 // speculative UI edits, or advance the baseline on a cancelled/rejected load.
 @Synchronized fun snapshot(base:MailBaseline,version:Long):InboxSnapshot {
  val changes=MailDataBus.changes(base.version,version)
  if(changes!=null && version==base.version)return base.snapshot
  val loaded=if(changes==null) slotIds().mapNotNull { readAccount(it) } else {
   val bySlot=base.snapshot.accounts.associateBy { it.slot }.toMutableMap()
   for((slot,change) in changes){
    val account=readAccount(slot,bySlot[slot],change)
    if(account==null)bySlot.remove(slot) else bySlot[slot]=account
   }
   bySlot.values.sortedBy { it.slot }
  }
  val keys=readOrder()
  val ordered=orderedAccounts(loaded,keys)
  if(version==MailDataBus.version.value && ordered.map { it.orderKey }!=keys)saveOrder(ordered)
  return if(changes==null)InboxSnapshot(ordered) else base.snapshot.reloaded(ordered)
 }
 suspend fun fetch(targets:List<Account>,secret:String,limit:Int,older:Boolean,id:Long,mark:Boolean,onFailure:(()->Unit)?=null):String=coroutineScope{
  targets.chunked(3).flatMap{batch->batch.map{acc->async(Dispatchers.IO){
   val name=acc.address.substringAfter('@')
   val cancelled={ !isActive }
   try{
    val cache=db(acc.slot)
    val auto=acc.autoCache
    val run=BodyPrefetch.foreground(acc.slot){ MailSyncCoordinator.run(acc.owner,SyncPolicy.WAIT){
     val info=cache.info()
     val ident=accountIdentity(info)
     if(ident==null || ident.user!=acc.address || ident.oauth!=acc.oauth || ident.gen!=acc.generation) null
     else{
      val expected=AccountIdentity(acc.address,acc.oauth,acc.generation)
      val status=MailSyncStatusStore.get(ctx.applicationContext)
      status.beginSync(acc.owner,acc.settings.syncMode)
      try{
       val source=if(id>0)acc.messages.firstOrNull { it.uid==id } ?: throw AccountChanged() else null
       val skipped=if(ident.oauth) GoogleMail.authorized(ctx,acc.address).sync(cache,acc.address,limit,older,auto,id,mark,expected=expected,source=source,cancelled=cancelled)
        else receive(cache,acc.address,secret.ifEmpty{info.getString("key")},limit,older,auto,id,mark,expected=expected,source=source,cancelled=cancelled)
       val pending=if(id==0L) inboxCoveragePending(cache.info(),expected) else null
       status.markSuccess(acc.owner)
       if(pending!=null) status.setCachePending(acc.owner,pending)
       skipped
      }catch(e:CancellationException){status.endSync(acc.owner);throw e}
      catch(e:AccountChanged){status.endSync(acc.owner);null}
      catch(e:Exception){status.markFailure(acc.owner,syncFailureLabel(e));throw e}
     }
    }}
    when(run){
     is SyncRun.Completed->{val skipped=run.value;if(skipped==null){onFailure?.invoke();"$name：账户已变化，请刷新"} else if(skipped>0)"$name：$skipped 封正文暂不支持" else ""}
     SyncRun.Skipped->{onFailure?.invoke();"$name：正在同步，请稍后重试"}
    }
   }catch(e:CancellationException){throw e}
   catch(e:AccountChanged){onFailure?.invoke();"$name：账户已变化，请刷新"}
   catch(e:NeedsConsent){onFailure?.invoke();"Gmail：请在「设置 → 我的邮箱」中重新授权"}
   catch(e:javax.mail.AuthenticationFailedException){onFailure?.invoke();if(name.equals("gmail.com",true))"Gmail：请检查应用专用密码和账户权限" else "$name：请检查 IMAP 和授权码"}
   catch(e:Exception){onFailure?.invoke();if(acc.oauth)"Gmail：请检查网络或重新授权" else "$name：收信失败，请检查网络和 IMAP 设置"}
  }}.awaitAll()}.filter{it.isNotEmpty()}.joinToString("；")
 }
}
internal suspend fun Accounts.syncNewImapAccount(slot:Int,expected:AccountIdentity,limit:Int):String=
 newImapFirstSync(this,slot,expected,limit)
