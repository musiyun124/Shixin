package app.shixin.mail
import android.content.Context
import android.security.keystore.*
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject
internal data class Letter(val uid:Long,val from:String,val title:String,val time:Long,val unread:Boolean,val star:Boolean,val body:String?=null,val slot:Int=0,val html:String?=null,val replyTo:String="",val messageId:String="",val rawSize:Long?=null,val rawSizeApprox:Boolean=false,val preview:String?=null){val identity get()=uid or (slot.toLong() shl 32)}
internal class Cache(ctx:Context,val slot:Int){
 companion object {
  private val slotLocks=ConcurrentHashMap<Int,SlotMemory>()
  private const val MIGRATE_BATCH=32
  private const val BODY_MEMORY_ENTRIES=64
  private const val BODY_MEMORY_CHARS=4_000_000
 }
 internal val appContext=ctx.applicationContext
 private val db=ctx.openOrCreateDatabase(if(slot==0)"inbox.db" else "mail-$slot.db",0,null)
 init{
  db.execSQL("CREATE TABLE IF NOT EXISTS entries(id INTEGER PRIMARY KEY,data BLOB NOT NULL)")
  db.execSQL("CREATE TABLE IF NOT EXISTS mail_index(id INTEGER PRIMARY KEY,data BLOB NOT NULL)")
  db.execSQL("CREATE TABLE IF NOT EXISTS mail_body(id INTEGER PRIMARY KEY,data BLOB NOT NULL)")
 }
 private val alias=if(slot==0)"sx1" else "sx1-$slot"
 private val key by lazy {
  val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
  ks.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run{
   init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());generateKey()
  }
 }
 private val lock=slotLocks.computeIfAbsent(slot){SlotMemory()}
 internal fun <R> withLock(block:()->R):R=synchronized(lock){block()}
 private fun putEntry(table:String,id:Long,s:String){val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key);c.updateAAD(id.toString().toByteArray());db.execSQL("INSERT OR REPLACE INTO $table VALUES(?,?)",arrayOf(id,c.iv+c.doFinal(s.toByteArray())))}
 private fun decode(id:Long,x:ByteArray):String{val c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,x,0,12));c.updateAAD(id.toString().toByteArray());return String(c.doFinal(x,12,x.size-12),Charsets.UTF_8)}
 private fun put(id:Long,s:String)=putEntry("entries",id,s)
 private fun putIndex(id:Long,o:JSONObject)=putEntry("mail_index",id,o.toString())
 private fun putBody(id:Long,o:JSONObject)=putEntry("mail_body",id,o.toString())
 private fun deleteEntry(table:String,id:Long){db.delete(table,"id=?",arrayOf(id.toString()))}
 fun updateMeta(transform:(JSONObject)->Unit){synchronized(lock){
  val meta=info()
  val before=accountIdentity(meta)
  transform(meta)
  put(0,meta.toString())
  val after=accountIdentity(meta)
  if(before!=after)clearBodyMemoryLocked()
  MailDataBus.bump(slot,if(before==after)emptySet() else null)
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
  db.execSQL("DELETE FROM mail_index")
  db.execSQL("DELETE FROM mail_body")
  clearBodyMemoryLocked()
  MailDataBus.bump(slot)
  if(owner!=null)LocalVault.get(appContext).removeGoogleAccount(owner)
 }}
 // Downloaded bodies are kept in a small LRU so snapshot reloads, search and
 // the reader do not decrypt the same body again while it stays in memory.
 private data class CachedBody(val key:String,val plain:String?,val html:String?,val chars:Int)
 // A watch Cache can remove a row that another Cache has already hydrated.
 private class SlotMemory {
  val bodies=LinkedHashMap<Long,CachedBody>(16,0.75f,true)
  var chars=0
  var reconcileSource:String?=null
  var reconcileAttempt=0L
 }
 // Also rate-limit retries within this process. A failed attempt never writes a checkpoint.
 internal fun beginReconcile(source:String):Boolean = synchronized(lock){
  val now=android.os.SystemClock.elapsedRealtime()
  if(lock.reconcileSource==source && now-lock.reconcileAttempt in 0L until IMAP_RECONCILE_GAP)return@synchronized false
  lock.reconcileSource=source
  lock.reconcileAttempt=now
  true
 }
 private val bodyMemory get()=lock.bodies
 private var bodyMemoryChars:Int
  get()=lock.chars
  set(value){lock.chars=value}
 private fun forgetBodyLocked(uid:Long){
  bodyMemory.remove(uid)?.let{bodyMemoryChars-=it.chars}
 }
 private fun clearBodyMemoryLocked(){bodyMemory.clear();bodyMemoryChars=0}
 fun trimBodyMemory(){synchronized(lock){clearBodyMemoryLocked()}}
 private fun rememberBodyLocked(mail:Letter,plain:String?,html:String?){
  forgetBodyLocked(mail.uid)
  val chars=(plain?.length?:0)+(html?.length?:0)
  bodyMemory[mail.uid]=CachedBody(mail.sourceKey(),plain,html,chars)
  bodyMemoryChars+=chars
  while(bodyMemory.size>BODY_MEMORY_ENTRIES || (bodyMemoryChars>BODY_MEMORY_CHARS && bodyMemory.size>1)){
   val iterator=bodyMemory.entries.iterator()
   if(!iterator.hasNext())break
   val oldest=iterator.next()
   iterator.remove()
   bodyMemoryChars-=oldest.value.chars
  }
 }
 private fun overlayBodyLocked(mail:Letter):Letter{
  val cached=bodyMemory[mail.uid] ?: return mail
  if(cached.key!=mail.sourceKey()){
   forgetBodyLocked(mail.uid)
   return mail
  }
  return mail.copy(body=cached.plain,html=cached.html)
 }
 // Memory fast path for callers that already validated the stored envelope source.
 private fun memoryBodyLocked(mail:Letter):Letter?{
  val cached=bodyMemory[mail.uid] ?: return null
  if(cached.key!=mail.sourceKey()){
   forgetBodyLocked(mail.uid)
   return null
  }
  return mail.copy(body=cached.plain,html=cached.html)
 }
 private fun transaction(block:()->Unit){
  db.beginTransaction()
  try{
   block()
   db.setTransactionSuccessful()
  }finally{db.endTransaction()}
 }
 // ---- Legacy single-row cache migration ----
 // Each legacy row is moved into mail_index/mail_body and removed from entries
 // in one SQLite transaction. An interruption rolls that row back, leaving the
 // legacy row intact and readable; the next open resumes from the remaining rows.
 // rollbackMigration() rebuilds legacy rows from the split tables for downgrade.
 private val migrationBlocked=mutableSetOf<Long>()
 private fun legacyBlobLocked(uid:Long):ByteArray? = db.rawQuery("SELECT data FROM entries WHERE id=?",arrayOf(uid.toString())).use{
  if(it.moveToFirst())it.getBlob(0) else null
 }
 private fun migrateRowLocked(uid:Long):Boolean{
  if(uid<=0 || uid in migrationBlocked)return false
  val blob=legacyBlobLocked(uid) ?: return true
  return try{
   val split=splitLegacyEntry(uid,slot,JSONObject(decode(uid,blob)))
   transaction {
    putIndex(uid,split.index)
    if(split.body!=null)putBody(uid,split.body) else deleteEntry("mail_body",uid)
    check(db.delete("entries","id=?",arrayOf(uid.toString()))==1)
   }
   true
  }catch(e:Exception){
   migrationBlocked.add(uid)
   android.util.Log.w("ShixinCache","Legacy cache row $uid kept after migration failure: ${e.javaClass.simpleName}")
   false
  }
 }
 private fun migrateLegacyLocked(){
  val ids=db.rawQuery("SELECT id FROM entries WHERE id>0 ORDER BY id",null).use{cur->buildList{while(cur.moveToNext())add(cur.getLong(0))}}.filter{it !in migrationBlocked}
  for(chunk in ids.chunked(MIGRATE_BATCH)){
   val prepared=ArrayList<Pair<Long,LegacySplit>>(chunk.size)
   for(uid in chunk){
    val blob=legacyBlobLocked(uid) ?: continue
    try{ prepared.add(uid to splitLegacyEntry(uid,slot,JSONObject(decode(uid,blob)))) }
    catch(e:Exception){
     migrationBlocked.add(uid)
     android.util.Log.w("ShixinCache","Legacy cache row $uid kept after migration failure: ${e.javaClass.simpleName}")
    }
   }
   if(prepared.isEmpty())continue
   try{
    transaction {
     for((uid,split) in prepared){
      putIndex(uid,split.index)
      if(split.body!=null)putBody(uid,split.body) else deleteEntry("mail_body",uid)
      check(db.delete("entries","id=?",arrayOf(uid.toString()))==1)
     }
    }
   }catch(e:Exception){
    // Roll back the batch, then isolate each row so one bad write cannot block the rest.
    for(pair in prepared)migrateRowLocked(pair.first)
   }
  }
 }
 private fun readIndexLocked(uid:Long):Letter? = db.rawQuery("SELECT data FROM mail_index WHERE id=?",arrayOf(uid.toString())).use{cur->
  if(!cur.moveToFirst())return@use null
  runCatching{decodeIndexLetter(uid,slot,JSONObject(decode(uid,cur.getBlob(0))))}.getOrNull()
 }
 private fun readLegacyLocked(uid:Long):Letter? = db.rawQuery("SELECT data FROM entries WHERE id=?",arrayOf(uid.toString())).use{cur->
  if(!cur.moveToFirst())return@use null
  runCatching{decodeLegacyLetter(uid,slot,JSONObject(decode(uid,cur.getBlob(0))))}.getOrNull()
 }
 private fun findEnvelopeLocked(uid:Long):Letter?{
  if(uid<=0)return null
  readIndexLocked(uid)?.let{return it}
  if(migrateRowLocked(uid))readIndexLocked(uid)?.let{return it}
  return readLegacyLocked(uid)
 }
 private fun readStoredBodyLocked(envelope:Letter):StoredBody?{
  val key=envelope.sourceKey()
  bodyMemory[envelope.uid]?.let{
   if(it.key==key)return StoredBody(it.plain,it.html,it.key)
   forgetBodyLocked(envelope.uid)
  }
  val blob=db.rawQuery("SELECT data FROM mail_body WHERE id=?",arrayOf(envelope.uid.toString())).use{cur->
   if(cur.moveToFirst())cur.getBlob(0) else null
  } ?: return null
  val body=runCatching{decodeBodyJson(JSONObject(decode(envelope.uid,blob)))}.getOrNull() ?: return null
  return body.takeIf{it.key==key}
 }
 private fun writeIndexLocked(x:Letter,preview:String?){
  require(x.slot==slot && x.uid in 1L..0xffffffffL)
  putIndex(x.uid,encodeIndexJson(x,preview))
 }
 private fun writeBodyLocked(x:Letter,remember:Boolean){
  putBody(x.uid,encodeBodyJson(x))
  if(remember)rememberBodyLocked(x,x.body,x.html)
  else bodyMemory[x.uid]?.let{cached->
   if(cached.key!=x.sourceKey() || cached.plain!=x.body || cached.html!=x.html)forgetBodyLocked(x.uid)
  }
 }
 private fun deleteBodyLocked(uid:Long){
  deleteEntry("mail_body",uid)
  forgetBodyLocked(uid)
 }
 fun find(uid:Long):Letter? = synchronized(lock){
  if(uid<=0)return@synchronized null
  findEnvelopeLocked(uid)?.let{overlayBodyLocked(it)}
 }
 fun findAll(uids:Collection<Long>):Map<Long,Letter> = synchronized(lock){
  val found=mutableMapOf<Long,Letter>()
  val distinct=uids.filter{it>0}.distinct()
  // Stay below SQLite's bind limit; never select id=0 (encrypted metadata).
  for(chunk in distinct.chunked(256)){
   val binds=chunk.joinToString(","){"?"}
   db.rawQuery("SELECT id,data FROM mail_index WHERE id IN ($binds)",chunk.map{it.toString()}.toTypedArray()).use{cur->
    while(cur.moveToNext()){
     val id=cur.getLong(0)
     runCatching{decodeIndexLetter(id,slot,JSONObject(decode(id,cur.getBlob(1))))}.getOrNull()?.let{found[id]=overlayBodyLocked(it)}
    }
   }
   for(uid in chunk){
    if(uid in found)continue
    if(migrateRowLocked(uid))readIndexLocked(uid)?.let{found[uid]=overlayBodyLocked(it)}
    else readLegacyLocked(uid)?.let{found[uid]=overlayBodyLocked(it)}
   }
  }
  found
 }
 // Two independent indexed ranges; no UNION sort or decryption of the entire mailbox.
 internal fun uidsBelow(before:Long,limit:Int):List<Long> = synchronized(lock){
  require(before in 1L..0x100000000L && limit in 1..128)
  fun range(table:String)=db.rawQuery("SELECT id FROM $table WHERE id>0 AND id<? ORDER BY id DESC LIMIT ?",
   arrayOf(before.toString(),limit.toString())).use{cur->buildList{while(cur.moveToNext())add(cur.getLong(0))}}
  (range("mail_index")+range("entries")).distinct().sortedDescending().take(limit)
 }
 fun oldestUid():Long? = synchronized(lock){
  val indexed=db.rawQuery("SELECT id FROM mail_index ORDER BY id LIMIT 1",null).use{if(it.moveToFirst())it.getLong(0) else null}
  val legacy=db.rawQuery("SELECT id FROM entries WHERE id>0 ORDER BY id LIMIT 1",null).use{if(it.moveToFirst())it.getLong(0) else null}
  listOfNotNull(indexed,legacy).minOrNull()
 }
 fun list():List<Letter> = synchronized(lock){
  migrateLegacyLocked()
  val rows=HashMap<Long,Letter>()
  db.rawQuery("SELECT id,data FROM mail_index ORDER BY id DESC",null).use{cur->
   while(cur.moveToNext()){
    val id=cur.getLong(0)
    runCatching{decodeIndexLetter(id,slot,JSONObject(decode(id,cur.getBlob(1))))}.getOrNull()?.let{rows[id]=overlayBodyLocked(it)}
   }
  }
  db.rawQuery("SELECT id,data FROM entries WHERE id>0 ORDER BY id DESC",null).use{cur->
   while(cur.moveToNext()){
    val id=cur.getLong(0)
    if(id in rows)continue
    runCatching{decodeLegacyLetter(id,slot,JSONObject(decode(id,cur.getBlob(1))))}.getOrNull()?.let{rows[id]=overlayBodyLocked(it)}
   }
  }
  rows.values.sortedByDescending{it.uid}
 }
 fun hasBody(mail:Letter):Boolean = synchronized(lock){
  if(mail.uid<=0)return@synchronized false
  val cached=bodyMemory[mail.uid]
  if(cached!=null && cached.key==mail.sourceKey())return@synchronized true
  db.rawQuery("SELECT 1 FROM mail_body WHERE id=?",arrayOf(mail.uid.toString())).use{it.moveToFirst()}
 }
 // Pure read used by search/translation: never bumps the UI bus.
 fun loadBody(mail:Letter):Letter? = synchronized(lock){
  if(mail.uid<=0)return@synchronized null
  val envelope=findEnvelopeLocked(mail.uid) ?: return@synchronized null
  if(!envelope.sameSource(mail))return@synchronized null
  val memory=memoryBodyLocked(envelope)
  if(memory!=null)return@synchronized memory
  val body=readStoredBodyLocked(envelope) ?: return@synchronized null
  rememberBodyLocked(envelope,body.plain,body.html)
  envelope.copy(body=body.plain,html=body.html)
 }
 // Reader hydration: remember the body and publish the refreshed row.
 fun hydrate(mail:Letter):Letter? = synchronized(lock){
  if(mail.uid<=0)return@synchronized null
  val envelope=findEnvelopeLocked(mail.uid) ?: return@synchronized null
  if(!envelope.sameSource(mail))return@synchronized null
  val memory=memoryBodyLocked(envelope)
  if(memory!=null){
   if(!readerHasBodyContent(memory.body,memory.html))return@synchronized null
   MailDataBus.bump(slot,listOf(envelope.uid))
   return@synchronized memory
  }
  val body=readStoredBodyLocked(envelope) ?: return@synchronized null
  if(!readerHasBodyContent(body.plain,body.html))return@synchronized null
  rememberBodyLocked(envelope,body.plain,body.html)
  MailDataBus.bump(slot,listOf(envelope.uid))
  envelope.copy(body=body.plain,html=body.html)
 }
 // Silent local prewarm for visible inbox rows: decrypts an already stored body into the
 // bounded LRU without publishing a bus event, marking read, writing or touching the network.
 fun warmBody(mail:Letter,expectedGeneration:String):Letter? = synchronized(lock){
  if(mail.uid<=0)return@synchronized null
  val meta=info()
  if(!warmBodyAllowed(isPublishedAccount(meta),accountIdentity(meta)?.gen,expectedGeneration))return@synchronized null
  // Skip legacy rows: the ordinary envelope lookup may migrate them on disk.
  val envelope=readIndexLocked(mail.uid) ?: return@synchronized null
  if(!envelope.sameSource(mail))return@synchronized null
  if(readerHasBodyContent(mail.body,mail.html))return@synchronized mail
  val memory=memoryBodyLocked(envelope)
  if(memory!=null)return@synchronized memory.takeIf{readerHasBodyContent(it.body,it.html)}
  val body=readStoredBodyLocked(envelope) ?: return@synchronized null
  if(!readerHasBodyContent(body.plain,body.html))return@synchronized null
  rememberBodyLocked(envelope,body.plain,body.html)
  envelope.copy(body=body.plain,html=body.html)
 }
 // Full-text search decrypts only the plain body rows it needs.
 fun loadBodyText(mail:Letter):String? = synchronized(lock){
  if(mail.uid<=0)return@synchronized null
  val envelope=findEnvelopeLocked(mail.uid) ?: return@synchronized null
  if(!envelope.sameSource(mail))return@synchronized null
  readStoredBodyLocked(envelope)?.plain
 }
 fun loadBodyTexts(mails:Collection<Letter>):Map<Long,String> = synchronized(lock){
  val out=HashMap<Long,String>()
  val pending=ArrayList<Letter>()
  for(mail in mails){
   if(mail.uid<=0)continue
   val cached=bodyMemory[mail.uid]
   if(cached!=null && cached.key==mail.sourceKey()){
    cached.plain?.let{out[mail.identity]=it}
    continue
   }
   pending.add(mail)
  }
  for(chunk in pending.chunked(256)){
   val binds=chunk.joinToString(","){"?"}
   val byId=chunk.associateBy{it.uid}
   db.rawQuery("SELECT id,data FROM mail_body WHERE id IN ($binds)",chunk.map{it.uid.toString()}.toTypedArray()).use{cur->
    while(cur.moveToNext()){
     val id=cur.getLong(0)
     val mail=byId[id] ?: continue
     val body=runCatching{decodeBodyJson(JSONObject(decode(id,cur.getBlob(1))))}.getOrNull() ?: continue
     if(body.key==mail.sourceKey())body.plain?.let{out[mail.identity]=it}
    }
   }
  }
  out
 }
 fun matchesGoogleSource(mail:Letter):Boolean = synchronized(lock){
  val envelope=findEnvelopeLocked(mail.uid) ?: return@synchronized false
  if(!envelope.sameSource(mail))return@synchronized false
  val stored=readStoredBodyLocked(envelope)
  stored?.plain==mail.body && stored?.html==mail.html
 }
 fun matches(mail:Letter):Boolean = synchronized(lock){findEnvelopeLocked(mail.uid)?.sameSource(mail)==true}
 fun removeMoved(mail:Letter,source:JSONObject){synchronized(lock){
  migrateLegacyLocked()
  db.beginTransaction()
  try {
   val current=info();val id=mail.uid.toString()
   check(accountIdentity(current)!=null && accountIdentity(current)==accountIdentity(source) && readIndexLocked(mail.uid)?.sameSource(mail)==true)
   if(current.optBoolean("oauth")){
    val ids=current.getJSONObject("ids")
    check(ids.getString(id)==source.getJSONObject("ids").getString(id))
    ids.remove(id)
    put(0,current.toString())
   }else check(current.getLong("v")==source.getLong("v"))
   val indexed=db.delete("mail_index","id=?",arrayOf(id))
   val legacy=db.delete("entries","id=?",arrayOf(id))
   check(indexed+legacy==1)
   deleteEntry("mail_body",mail.uid)
   db.setTransactionSuccessful()
  }finally{db.endTransaction()}
  forgetBodyLocked(mail.uid)
  MailDataBus.bump(slot,listOf(mail.uid))
  cleanTranslations { googleOwner()?.let{LocalVault.get(appContext).removeGoogleMail(it,mail)} }
 }}
 fun saveRawSize(mail:Letter,bytes:Long,approx:Boolean):Letter? = synchronized(lock){
  if(bytes<=0L)return@synchronized null
  migrateLegacyLocked()
  val current=findEnvelopeLocked(mail.uid)?.takeIf{it.sameSource(mail)} ?: return@synchronized null
  if((current.rawSize?:-1L)>0L)return@synchronized overlayBodyLocked(current)
  val updated=current.copy(rawSize=bytes,rawSizeApprox=approx)
  writeIndexLocked(updated,updated.preview)
  MailDataBus.bump(slot,listOf(mail.uid))
  overlayBodyLocked(updated)
 }
 fun saveBody(expected:AccountIdentity,base:Letter,body:MailBody,mark:Boolean){synchronized(lock){
  migrateLegacyLocked()
  requireIdentity(expected)
  val current=findEnvelopeLocked(base.uid)?.takeIf{it.sameSource(base)} ?: throw AccountChanged()
  val nextUnread=current.unread && !mark
  val nextRaw=current.rawSize ?: base.rawSize
  val oldBody=readStoredBodyLocked(current)
  val contentChanged=oldBody==null || oldBody.plain!=body.plain || oldBody.html!=body.html
  val stateChanged=contentChanged || current.unread!=nextUnread || current.rawSize!=nextRaw
  val preview=mailPreview(body.plain,body.html,current.title).takeIf{it.isNotEmpty()}
  if(stateChanged){
   val next=current.copy(body=null,html=null,unread=nextUnread,rawSize=nextRaw,preview=preview)
   transaction {
    writeBodyLocked(current.copy(body=body.plain,html=body.html),remember=false)
    writeIndexLocked(next,preview)
   }
  }
  rememberBodyLocked(current,body.plain,body.html)
  MailDataBus.bump(slot,listOf(current.uid))
  if(contentChanged)cleanTranslations { googleOwner()?.let{LocalVault.get(appContext).removeGoogleMail(it,current)} }
 }}
 // The owner lock serializes network writers. Under the shared slot lock, merge
 // only the confirmed field into the newest row (including on-demand size writes).
 fun saveFlags(source:JSONObject,mails:List<Letter>,action:BatchAction){synchronized(lock){
  require(action!=BatchAction.TRASH)
  migrateLegacyLocked()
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
  transaction { updates.forEach{writeIndexLocked(it,it.preview)} }
  MailDataBus.bump(slot,updates.map{it.uid})
 }}
 private fun removeConfirmedLocked(mail:Letter){
  val args=arrayOf(mail.uid.toString())
  val indexed=db.delete("mail_index","id=?",args)
  val legacy=db.delete("entries","id=?",args)
  check(indexed+legacy==1)
  deleteEntry("mail_body",mail.uid)
 }
 fun commit(expected:AccountIdentity,synced:JSONObject,rows:List<Letter>,reset:Boolean,prior:Map<Long,Letter>,removals:List<Letter> = emptyList(),guard:()->Unit={}){synchronized(lock){
  guard()
  migrateLegacyLocked()
  guard()
  val current=info()
  if(accountIdentity(current)!=expected)throw AccountChanged()
  val merged=mergeSyncMeta(current,synced)
  val owner=fingerprint(slot.toString(),expected.user.lowercase())
  if(reset){val _ = merged.remove(IMAP_RECONCILE_KEY)}
  if(removals.isNotEmpty()){
   check(!reset)
   requireSyncRemovals(slot,current,synced,rows,removals,findAll(removals.map{it.uid}))
  }
  // The page was read under the same owner lock. Unchanged envelopes must
  // not cause another decryption, encryption, or translation invalidation.
  val candidates=if(reset)rows else changedEnvelopes(rows,prior)
  val latest=if(reset)emptyMap() else findAll(candidates.mapNotNull{prior[it.uid]?.uid})
  val updates=if(reset)candidates else changedEnvelopes(candidates,latest)
  val invalidated=ArrayList<Letter>()
  if(!reset)for(row in updates){
   val previous=latest[row.uid] ?: prior[row.uid] ?: continue
   val changed=when{
    !previous.sameSource(row)->true
    row.body!=null || row.html!=null->{
     val old=readStoredBodyLocked(previous)
     old?.plain!=row.body || old?.html!=row.html
    }
    else->false
   }
   if(changed)invalidated.add(previous)
  }
  transaction {
   guard()
   if(reset){
    db.execSQL("DELETE FROM entries WHERE id>0")
    db.execSQL("DELETE FROM mail_index")
    db.execSQL("DELETE FROM mail_body")
    clearBodyMemoryLocked()
   }
   put(0,merged.toString())
   for(row in updates){
    val old=if(reset)null else (latest[row.uid] ?: prior[row.uid])
    val sameSource=old!=null && old.sameSource(row)
    if(row.body!=null || row.html!=null){
     writeBodyLocked(row,remember=false)
     val preview=mailPreview(row.body,row.html,row.title).takeIf{it.isNotEmpty()}
     writeIndexLocked(row,preview)
    }else{
     if(!sameSource)deleteBodyLocked(row.uid)
     val preview=if(sameSource)old.preview else null
     writeIndexLocked(row,preview)
    }
   }
   for(mail in removals){
    removeConfirmedLocked(mail)
    val _ = invalidated.add(mail)
   }
   // Cancellation observed before transaction success rolls back rows and checkpoint together.
   guard()
  }
  // Only publish after endTransaction, while still excluding all same-slot readers.
  for(mail in removals)forgetBodyLocked(mail.uid)
  MailDataBus.bump(slot,if(reset)null else updates.map{it.uid}+removals.map{it.uid})
  if(reset)cleanTranslations { LocalVault.get(appContext).removeGoogleAccount(owner) }
  else for(previous in invalidated)cleanTranslations { LocalVault.get(appContext).removeGoogleMail(owner,previous) }
 }}
 // Rebuild legacy single-row entries from the split tables. Interrupted rows stay
 // readable in the new tables; callers can retry or let a downgrade read the legacy rows.
 internal fun rollbackMigration(){synchronized(lock){
  val ids=db.rawQuery("SELECT id FROM mail_index ORDER BY id",null).use{cur->buildList{while(cur.moveToNext())add(cur.getLong(0))}}
  for(uid in ids){
   try{
    val indexBlob=db.rawQuery("SELECT data FROM mail_index WHERE id=?",arrayOf(uid.toString())).use{cur->if(cur.moveToFirst())cur.getBlob(0) else null} ?: continue
    val index=JSONObject(decode(uid,indexBlob))
    val envelope=decodeIndexLetter(uid,slot,index)
    val bodyBlob=db.rawQuery("SELECT data FROM mail_body WHERE id=?",arrayOf(uid.toString())).use{cur->if(cur.moveToFirst())cur.getBlob(0) else null}
    val body=bodyBlob?.let{runCatching{decodeBodyJson(JSONObject(decode(uid,it)))}.getOrNull()}?.takeIf{it.key==envelope.sourceKey()}
    val legacy=mergeLegacyEntry(index,body)
    transaction {
     put(uid,legacy.toString())
     check(db.delete("mail_index","id=?",arrayOf(uid.toString()))==1)
     deleteEntry("mail_body",uid)
    }
   }catch(e:Exception){
    android.util.Log.w("ShixinCache","Legacy rollback kept row $uid in split tables: ${e.javaClass.simpleName}")
   }
  }
  clearBodyMemoryLocked()
 }}
}
