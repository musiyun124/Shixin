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
 fun putMeta(meta:JSONObject){synchronized(lock){put(0,meta.toString());MailDataBus.bump()}}
 fun updateMeta(transform:(JSONObject)->Unit){synchronized(lock){val meta=info();transform(meta);put(0,meta.toString());MailDataBus.bump()}}
 fun info():JSONObject=synchronized(lock){db.rawQuery("SELECT data FROM entries WHERE id=0",null).use{if(it.moveToFirst())JSONObject(decode(0,it.getBlob(0))) else JSONObject()}}
 fun identity():AccountIdentity?=synchronized(lock){accountIdentity(info())}
 fun requireIdentity(expected:AccountIdentity){synchronized(lock){if(accountIdentity(info())!=expected)throw AccountChanged()}}
 private fun googleOwner():String? = info().optString("user").takeIf{it.isNotBlank()}?.let{fingerprint(slot.toString(),it.lowercase())}
 private fun wipeLocked(){
  val owner=googleOwner()
  db.execSQL("DELETE FROM entries")
  if(owner!=null)LocalVault.get(appContext).removeGoogleAccount(owner)
 }
 fun wipe(){synchronized(lock){wipeLocked();MailDataBus.bump()}}
 private fun storedGoogleMail(uid:Long):Letter? = db.rawQuery("SELECT data FROM entries WHERE id=?",arrayOf(uid.toString())).use{ cur->
  if(!cur.moveToFirst())null else {
   val o=JSONObject(decode(uid,cur.getBlob(0)))
   Letter(uid,o.getString("f"),o.getString("t"),o.getLong("d"),o.getBoolean("u"),o.getBoolean("s"),if(o.has("b"))o.getString("b") else null,slot,if(o.has("html"))o.getString("html") else null,o.optString("reply"),o.optString("mid"),rawSize=o.optLong("rs",-1L).takeIf{it>0L},rawSizeApprox=o.optBoolean("rsa",false))
  }
 }
 fun matchesGoogleSource(mail:Letter):Boolean=synchronized(lock){
  if(mail.slot!=slot || mail.uid<=0)return@synchronized false
  val stored=storedGoogleMail(mail.uid) ?: return@synchronized false
  googleCacheRef("",stored)==googleCacheRef("",mail)
 }
 fun matches(mail:Letter):Boolean=synchronized(lock){
  if(mail.slot!=slot || mail.uid<=0)return@synchronized false
  db.rawQuery("SELECT data FROM entries WHERE id=?",arrayOf(mail.uid.toString())).use { cur ->
   if(!cur.moveToFirst())return@use false
   val o=JSONObject(decode(mail.uid,cur.getBlob(0)))
   o.optString("mid")==mail.messageId && o.getLong("d")==mail.time && o.getString("f")==mail.from && o.getString("t")==mail.title
  }
 }
 fun removeMoved(mail:Letter,source:JSONObject){synchronized(lock){
  db.beginTransaction()
  try {
   val current=info();val id=mail.uid.toString()
   check(current.getString("user")==source.getString("user") && current.optBoolean("oauth")==source.optBoolean("oauth") && matches(mail))
   if(current.optBoolean("oauth")){
    val ids=current.getJSONObject("ids")
    check(ids.getString(id)==source.getJSONObject("ids").getString(id))
    ids.remove(id)
    put(0,current.toString())
   }else check(current.getLong("v")==source.getLong("v"))
   check(db.delete("entries","id=?",arrayOf(id))==1)
   db.setTransactionSuccessful()
  }finally{db.endTransaction()}
  googleOwner()?.let{LocalVault.get(appContext).removeGoogleMail(it,mail)}
  MailDataBus.bump()
 }}
 private fun saveLocked(x:Letter){
  val previous=storedGoogleMail(x.uid)
  if(previous!=null && googleCacheRef("",previous)!=googleCacheRef("",x))googleOwner()?.let{LocalVault.get(appContext).removeGoogleMail(it,previous)}
  val data=JSONObject().put("f",x.from).put("t",x.title).put("d",x.time).put("u",x.unread).put("s",x.star).put("b",x.body).put("html",x.html).put("reply",x.replyTo).put("mid",x.messageId)
  x.rawSize?.takeIf{it>0L}?.let{data.put("rs",it).put("rsa",x.rawSizeApprox)}
  put(x.uid,data.toString())
 }
 // Single-row lookup without decrypting the whole mailbox; used for flag/body merges.
 fun find(uid:Long):Letter? = synchronized(lock){ if(uid<=0) null else storedGoogleMail(uid) }
 fun save(x:Letter){synchronized(lock){saveLocked(x);MailDataBus.bump()}}
 // Metadata-only size write-back (IMAP RFC822.SIZE / Gmail sizeEstimate probed on demand).
 // Keeps every other field untouched and never overwrites an already-known size.
 fun saveRawSize(mail:Letter,bytes:Long,approx:Boolean):Letter? = synchronized(lock){
  if(bytes<=0L)return@synchronized null
  val current=storedGoogleMail(mail.uid) ?: return@synchronized null
  if(current.slot!=mail.slot)return@synchronized null
  if((current.rawSize?:-1L)>0L)return@synchronized current
  val updated=current.copy(rawSize=bytes,rawSizeApprox=approx)
  saveLocked(updated)
  MailDataBus.bump()
  updated
 }
 fun saveFor(expected:AccountIdentity,x:Letter){synchronized(lock){
  if(accountIdentity(info())!=expected)throw AccountChanged()
  saveLocked(x);MailDataBus.bump()
 }}
 fun commit(expected:AccountIdentity,synced:JSONObject,rows:List<Letter>,reset:Boolean){synchronized(lock){
  val current=info()
  if(accountIdentity(current)!=expected)throw AccountChanged()
  val merged=mergeSyncMeta(current,synced)
  var committed=false
  db.beginTransaction()
  try{
   if(reset)wipeLocked()
   put(0,merged.toString())
   rows.forEach{saveLocked(it)}
   db.setTransactionSuccessful()
   committed=true
  }finally{db.endTransaction()}
  if(committed)MailDataBus.bump()
 }}
 fun list():List<Letter> = synchronized(lock){db.rawQuery("SELECT id,data FROM entries WHERE id>0 ORDER BY id DESC",null).use{cur->buildList{while(cur.moveToNext()){val id=cur.getLong(0);val o=JSONObject(decode(id,cur.getBlob(1)));add(Letter(id,o.getString("f"),o.getString("t"),o.getLong("d"),o.getBoolean("u"),o.getBoolean("s"),if(o.has("b"))o.getString("b") else null,html=if(o.has("html"))o.getString("html") else null,replyTo=o.optString("reply"),messageId=o.optString("mid"),rawSize=o.optLong("rs",-1L).takeIf{it>0L},rawSizeApprox=o.optBoolean("rsa",false)))}}}}
}
