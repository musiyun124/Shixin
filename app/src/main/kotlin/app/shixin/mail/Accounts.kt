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
 @Synchronized fun reorder(accounts:List<Account>):List<Account>{
  val next=orderedAccounts(load(),accounts.map { it.orderKey })
  saveOrder(next)
  return next
 }
 private val slots=java.util.concurrent.ConcurrentHashMap<Int,Cache>()
 fun db(i:Int)=slots.computeIfAbsent(i){Cache(ctx,it)}
 @Synchronized fun load():List<Account>{
  val ids=ctx.databaseList().mapNotNull{Regex("mail-([0-9]+)[.]db").matchEntire(it)?.groupValues?.get(1)?.toIntOrNull()}
  val loaded=(listOf(0)+ids).distinct().sorted().mapNotNull{i->
   val c=db(i);val meta=c.info();val addr=meta.optString("user")
   if(addr.isEmpty())null else {
    val oauth=meta.optBoolean("oauth");val cfg=AccountSettings.from(meta,addr,oauth)
    MailRouting.put(addr,cfg)
    Account(i,addr,meta.optBoolean("more"),meta.optLong("last"),c.list().map{it.copy(slot=i)},oauth,cfg.accountName,cfg.senderNick,cfg.bccSelf,cfg.autoCache,cfg,meta.optString("gen"))
   }
  }
  val ordered=orderedAccounts(loaded,readOrder())
  saveOrder(ordered) // Normalizes deleted identities and appends newly created accounts.
  return ordered
 }
 suspend fun fetch(targets:List<Account>,secret:String,limit:Int,older:Boolean,full:Boolean,id:Long,mark:Boolean,onFailure:(()->Unit)?=null):String=coroutineScope{
  targets.chunked(3).flatMap{batch->batch.map{acc->async(Dispatchers.IO){
   val name=acc.address.substringAfter('@')
   try{
    val cache=db(acc.slot)
    val auto=acc.autoCache
    val run=MailSyncCoordinator.run(acc.owner,SyncPolicy.WAIT){
     val info=cache.info()
     val ident=accountIdentity(info)
     if(ident==null || ident.user!=acc.address || ident.oauth!=acc.oauth || ident.gen!=acc.generation) null
     else{
      val expected=AccountIdentity(acc.address,acc.oauth,acc.generation)
      val status=MailSyncStatusStore.get(ctx.applicationContext)
      status.beginSync(acc.owner,acc.settings.syncMode)
      try{
       val skipped=if(ident.oauth) GoogleMail.authorized(ctx,acc.address).sync(cache,acc.address,limit,older,auto,id,mark,expected=expected) else receive(cache,acc.address,secret.ifEmpty{info.getString("key")},limit,older,auto,id,mark,expected=expected)
       status.markSuccess(acc.owner)
       if(id==0L && !older) status.setCachePending(acc.owner,false)
       skipped
      }catch(e:CancellationException){status.endSync(acc.owner);throw e}
      catch(e:AccountChanged){status.endSync(acc.owner);null}
      catch(e:Exception){status.markFailure(acc.owner,syncFailureLabel(e));throw e}
     }
    }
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
