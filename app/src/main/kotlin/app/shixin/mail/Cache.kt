package app.shixin.mail
import android.content.Context
import android.security.keystore.*
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject
internal data class Letter(val uid:Long,val from:String,val title:String,val time:Long,val unread:Boolean,val star:Boolean,val body:String?=null,val slot:Int=0,val html:String?=null,val replyTo:String="",val messageId:String="",val rawSize:Long?=null,val rawSizeApprox:Boolean=false){val identity get()=uid or (slot.toLong() shl 32)}
internal class Cache(ctx:Context,val slot:Int){
 companion object {
  private val slotLocks=ConcurrentHashMap<Int,Any>()
  private fun lockFor(slot:Int):Any=slotLocks.computeIfAbsent(slot){Any()}
 }
 private val appContext=ctx.applicationContext
 private val db=ctx.openOrCreateDatabase(if(slot==0)"inbox.db" else "mail-$slot.db",0,null)
 init{db.execSQL("CREATE TABLE IF NOT EXISTS entries(id INTEGER PRIMARY KEY,data BLOB NOT NULL)")}
 private val alias=if(slot==0)"sx1" else "sx1-$slot"
 private val key by lazy {
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  ks.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run{
   init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());generateKey()
  }
 }
 private val lock:Any get()=lockFor(slot)
 internal fun <R> withLock(block:()->R):R=synchronized(lock){block()}
 private fun put(id:Long,s:String){val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key);c.updateAAD(id.toString().toByteArray());db.execSQL("INSERT OR REPLACE INTO entries VALUES(?,?)",arrayOf(id,c.iv+c.doFinal(s.toByteArray())))}
 private fun decode(id:Long,x:ByteArray):String{val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,x,0,12));c.updateAAD(id.toString().toByteArray());return String(c.doFinal(x,12,x.size-12),Charsets.UTF_8)}
 fun updateMeta(transform:(JSONObject)->Unit){synchronized(lock){
  val meta=info()
  val before=accountIdentity(meta)
  transform(meta)
  put(0,meta.toString())
  MailDataBus.bump(slot,if(before==accountIdentity(meta))emptySet() else null)
 }}
 fun info():JSONObject=synchronized(lock){db.rawQuery("SELECT data FROM entries WHERE id=0",null).use{if(it.moveToFirst())JSONObject(decode(0,it.getBlob(0))) else JSONObject()}}
 fun identity():AccountIdentity?=synchronized(lock){accountIdentity(info())}
 fun requireIdentity(expected:AccountIdentity){synchronized(lock){if(accountIdentity(info())!=expected)throw AccountChanged()}}
 private fun googleOwner():String? = info().optString("user").takeIf{it.isNotBlank()}?.let{fingerprint(slot.toString(),it.lowercase())}
 // Translation entries are content-addressed. A cleanup failure cannot
 // invalidate the already committed mailbox transaction or trigger a repeat MOVE.
 private fun cleanTranslations(block:()->Unit){
  try { block() } catch(e:Exception){
   android.util.Log.w("ShixinCache","Translation cleanup failed: ${e.javaClass.simpleName}")
  }
 }
 fun wipe(){synchronized(lock){
  val owner=googleOwner()
  db.execSQL("DELETE FROM entries")
  MailDataBus.bump(slot)
  if(owner!=null)LocalVault.get(appContext).removeGoogleAccount(owner)
 }}
 private fun decodeMail(uid:Long,blob:ByteArray):Letter {
  val o=JSONObject(decode(uid,blob))
  return Letter(uid,o.getString("f"),o.getString("t"),o.getLong("d"),o.getBoolean("u"),o.getBoolean("s"),
   if(o.has("b"))o.getString("b") else null,slot,if(o.has("html"))o.getString("html") else null,
   o.optString("reply"),o.optString("mid"),rawSize=o.optLong("rs",-1L).takeIf{it>0L},rawSizeApprox=o.optBoolean("rsa",false))
 }
 fun find(uid:Long):Letter? = synchronized(lock){
  if(uid<=0)return@synchronized null
  db.rawQuery("SELECT data FROM entries WHERE id=?",arrayOf(uid.toString())).use{ cur->
   if(cur.moveToFirst())decodeMail(uid,cur.getBlob(0)) else null
  }
 }
 fun findAll(uids:Collection<Long>):Map<Long,Letter> = synchronized(lock){
  val found=mutableMapOf<Long,Letter>()
  // Stay below SQLite's bind limit; never select id=0 (encrypted metadata).
  for(chunk in uids.distinct().chunked(256)){
   val binds=chunk.joinToString(","){"?"}
   db.rawQuery("SELECT id,data FROM entries WHERE id>0 AND id IN ($binds)",chunk.map{it.toString()}.toTypedArray()).use{ cur->
    while(cur.moveToNext()){
     val id=cur.getLong(0)
     found[id]=decodeMail(id,cur.getBlob(1))
    }
   }
  }
  found
 }
 fun oldestUid():Long? = synchronized(lock){
  db.rawQuery("SELECT id FROM entries WHERE id>0 ORDER BY id LIMIT 1",null).use{
   if(it.moveToFirst())it.getLong(0) else null
  }
 }
 fun list():List<Letter> = synchronized(lock){
  db.rawQuery("SELECT id,data FROM entries WHERE id>0 ORDER BY id DESC",null).use{cur->
   buildList { while(cur.moveToNext()) add(decodeMail(cur.getLong(0),cur.getBlob(1))) }
  }
 }
 fun matchesGoogleSource(mail:Letter):Boolean = find(mail.uid)?.sameContent(mail)==true
 fun matches(mail:Letter):Boolean = find(mail.uid)?.sameSource(mail)==true
 fun removeMoved(mail:Letter,source:JSONObject){synchronized(lock){
  db.beginTransaction()
  try {
   val current=info();val id=mail.uid.toString()
   check(accountIdentity(current)!=null && accountIdentity(current)==accountIdentity(source) && matches(mail))
   if(current.optBoolean("oauth")){
    val ids=current.getJSONObject("ids")
    check(ids.getString(id)==source.getJSONObject("ids").getString(id))
    ids.remove(id)
    put(0,current.toString())
   }else check(current.getLong("v")==source.getLong("v"))
   check(db.delete("entries","id=?",arrayOf(id))==1)
   db.setTransactionSuccessful()
  }finally{db.endTransaction()}
  MailDataBus.bump(slot,listOf(mail.uid))
  cleanTranslations { googleOwner()?.let{LocalVault.get(appContext).removeGoogleMail(it,mail)} }
 }}
 private fun writeLocked(x:Letter){
  require(x.slot==slot && x.uid in 1L..0xffffffffL)
  val data=JSONObject().put("f",x.from).put("t",x.title).put("d",x.time).put("u",x.unread).put("s",x.star).put("b",x.body).put("html",x.html).put("reply",x.replyTo).put("mid",x.messageId)
  x.rawSize?.takeIf{it>0L}?.let{data.put("rs",it).put("rsa",x.rawSizeApprox)}
  put(x.uid,data.toString())
 }
 fun saveRawSize(mail:Letter,bytes:Long,approx:Boolean):Letter? = synchronized(lock){
  if(bytes<=0L)return@synchronized null
  val current=find(mail.uid)?.takeIf{it.sameSource(mail)} ?: return@synchronized null
  if((current.rawSize?:-1L)>0L)return@synchronized current
  val updated=current.copy(rawSize=bytes,rawSizeApprox=approx)
  writeLocked(updated)
  MailDataBus.bump(slot,listOf(mail.uid))
  updated
 }
 fun saveBody(expected:AccountIdentity,base:Letter,body:MailBody,mark:Boolean){synchronized(lock){
  requireIdentity(expected)
  val current=find(base.uid)?.takeIf{it.sameSource(base)} ?: throw AccountChanged()
  val next=current.copy(body=body.plain,html=body.html,unread=current.unread && !mark,rawSize=current.rawSize?:base.rawSize)
  if(next==current)return@synchronized
  writeLocked(next)
  MailDataBus.bump(slot,listOf(next.uid))
  if(!next.sameContent(current))cleanTranslations { googleOwner()?.let{LocalVault.get(appContext).removeGoogleMail(it,current)} }
 }}
 private fun transaction(block:()->Unit){
  db.beginTransaction()
  try{
   block()
   db.setTransactionSuccessful()
  }finally{db.endTransaction()}
 }
 // The owner lock serializes network writers. Under the shared slot lock, merge
 // only the confirmed field into the newest row (including on-demand size writes).
 fun saveFlags(source:JSONObject,mails:List<Letter>,action:BatchAction){synchronized(lock){
  require(action!=BatchAction.TRASH)
  val meta=info()
  check(accountIdentity(meta)!=null && accountIdentity(meta)==accountIdentity(source))
  val latest=findAll(mails.map{it.uid})
  val updates=mails.mapNotNull { mail->
   val id=mail.uid.toString()
   if(meta.optBoolean("oauth"))check(meta.getJSONObject("ids").getString(id)==source.getJSONObject("ids").getString(id))
   else check(meta.getLong("v")==source.getLong("v"))
   val row=latest.getValue(mail.uid)
   check(row.sameSource(mail))
   row.afterBatch(action)?.takeUnless{it==row}
  }
  if(updates.isEmpty())return@synchronized
  transaction { updates.forEach(::writeLocked) }
  MailDataBus.bump(slot,updates.map{it.uid})
 }}
 fun commit(expected:AccountIdentity,synced:JSONObject,rows:List<Letter>,reset:Boolean,prior:Map<Long,Letter>){synchronized(lock){
  val current=info()
  if(accountIdentity(current)!=expected)throw AccountChanged()
  val merged=mergeSyncMeta(current,synced)
  // The page was read under the same owner lock. Unchanged envelopes must
  // not cause another decryption, encryption, or translation invalidation.
  val candidates=if(reset)rows else changedEnvelopes(rows,prior)
  val latest=if(reset)emptyMap() else findAll(candidates.mapNotNull{prior[it.uid]?.uid})
  val updates=if(reset)candidates else changedEnvelopes(candidates,latest)
  transaction {
   if(reset)db.execSQL("DELETE FROM entries")
   put(0,merged.toString())
   updates.forEach(::writeLocked)
  }
  MailDataBus.bump(slot,if(reset)null else updates.map{it.uid})
  val owner=fingerprint(slot.toString(),expected.user.lowercase())
  if(reset)cleanTranslations { LocalVault.get(appContext).removeGoogleAccount(owner) }
  else for(row in updates){
   val previous=latest[row.uid] ?: continue
   if(!previous.sameContent(row))cleanTranslations { LocalVault.get(appContext).removeGoogleMail(owner,previous) }
  }
 }}
}
