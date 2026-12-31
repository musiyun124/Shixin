package app.shixin.mail
import javax.mail.*
import java.util.Properties
import com.sun.mail.imap.IMAPSSLStore
import com.sun.mail.imap.IMAPStore
import com.sun.mail.imap.IMAPFolder
import org.json.JSONObject
private fun text(p:Part,depth:Int=0,root:Part=p):MailBody?{
 if(depth>8||Part.ATTACHMENT.equals(p.disposition,true)||p.fileName!=null)return null
 if(p.isMimeType("multipart/*")){
  val mp=p.content as Multipart
  return preferHtml(minOf(mp.count,80),p.isMimeType("multipart/alternative")){text(mp.getBodyPart(it),depth+1,root)}
 }
 if(!p.isMimeType("text/plain")&&!p.isMimeType("text/html"))return null
 if(p.size > 524288)return null
 val raw=p.content as? String?:return null
 if(raw.length > 524288)return null
 val html=p.isMimeType("text/html")
 // Never cache a blank HTML alternative as an empty rendered body; let callers fall back
 // to text/plain or retry downloading the body later.
 if(html && raw.isBlank())return null
 return parseBody(raw,html){cid->inlinePart(root,cid)}
}
internal fun <R> withReadInbox(user:String,key:String,action:(IMAPFolder)->R):R = withInbox(user,key,Folder.READ_ONLY,action)
internal fun <R> withWriteInbox(user:String,key:String,action:(IMAPFolder)->R):R = withInbox(user,key,Folder.READ_WRITE,action)
internal fun <R> withInbox(user:String,key:String,mode:Int,action:(IMAPFolder)->R):R = withInbox(user,key,mode,null,action)
// Candidate-config overload used by AccountStore.testAccountSettings: never touches MailRouting.
internal fun <R> withInbox(user:String,key:String,mode:Int,cfg:AccountSettings?,action:(IMAPFolder)->R):R = withMailStore(user,key,cfg) { store ->
 val resolved=cfg ?: MailRouting.of(user)
 val prefix=resolved.imapPrefix
 val f=store.getFolder(prefix+"INBOX") as IMAPFolder
 f.open(mode)
 try { action(f) } finally { val _ = runCatching { f.close(false) } }
}
internal fun <R> withMailStore(user:String,key:String,action:(IMAPStore)->R):R = withMailStore(user,key,null,action)
internal fun <R> withMailStore(user:String,key:String,explicit:AccountSettings?,action:(IMAPStore)->R):R = withMailStore(user,key,explicit,null,action)
// Verification-only overload: explicit cfg stays off MailRouting, and the session
// owns cancellable socket factories plus an asynchronously closed store/socket set.
internal fun <R> withMailStore(user:String,key:String,explicit:AccountSettings?,verify:ImapVerifySession?,action:(IMAPStore)->R):R {
 val cfg=explicit ?: MailRouting.of(user)
 val host=cfg.imapHost.ifBlank{AccountSettings.defaults(user).imapHost.ifBlank{error("unsupported")}}
 val ssl=cfg.imapSecurity==MailSecurity.SSL
 val prefix=if(ssl) "mail.imaps" else "mail.imap"
 val props=Properties().apply{
  setProperty("$prefix.ssl.checkserveridentity","true")
  setProperty("$prefix.ssl.protocols","TLSv1.3 TLSv1.2")
  setProperty("$prefix.connectiontimeout",if(verify!=null) IMAP_VERIFY_CONNECT_TIMEOUT_MS.toString() else "12000")
  setProperty("$prefix.timeout","18000")
  // A write timeout wraps sockets in WriteTimeoutSocket and can abandon a
  // blocked worker early; verification relies on session close/cancel instead.
  if(verify==null)setProperty("$prefix.writetimeout","12000")
  setProperty("$prefix.peek","true")
  // QQ may report an invalid BODYSTRUCTURE size (often 0) for single-part HTML
  // messages; JavaMail otherwise caps the stream there and returns an empty body.
  setProperty("$prefix.ignorebodystructuresize","true")
  if(!ssl){setProperty("mail.imap.starttls.enable","true");setProperty("mail.imap.starttls.required","true")}
  if(verify!=null){
   val tls=ImapTrackingSslSocketFactory(verify)
   val plain=ImapTrackingSocketFactory(verify)
   put("mail.imap.ssl.socketFactory",tls)
   put("mail.imaps.ssl.socketFactory",tls)
   if(ssl)put("mail.imaps.socketFactory",tls) else put("mail.imap.socketFactory",plain)
   setProperty("mail.imap.ssl.checkserveridentity","true")
   setProperty("mail.imaps.ssl.checkserveridentity","true")
   setProperty("mail.imap.ssl.protocols","TLSv1.3 TLSv1.2")
   setProperty("mail.imaps.ssl.protocols","TLSv1.3 TLSv1.2")
   setProperty("mail.imap.ssl.socketFactory.fallback","false")
   setProperty("mail.imaps.ssl.socketFactory.fallback","false")
   setProperty("mail.imap.socketFactory.fallback","false")
   setProperty("mail.imaps.socketFactory.fallback","false")
  }
 }
 val store:IMAPStore=if(ssl) IMAPSSLStore(Session.getInstance(props),URLName("imaps",host,cfg.imapPort,null,null,null))
   else IMAPStore(Session.getInstance(props),URLName("imap",host,cfg.imapPort,null,null,null))
 if(verify!=null){
  verify.ensureActive()
  if(!verify.attach{ val _ = runCatching { store.close() } })throw ImapVerifyCancelled()
 }
 try{
  store.connect(host,cfg.imapPort,user,key)
  if(verify!=null)verify.ensureActive()
  if(host.endsWith("163.com",true) && store.hasCapability("ID"))store.id(mapOf("name" to "Shixin","version" to "0.6.0","vendor" to "Shixin","os" to "Android"))
  if(verify!=null)verify.ensureActive()
  return action(store)
 }finally{
  if(verify==null){ val _ = runCatching { store.close() } }
 }
}
internal fun receive(db:Cache,user:String,key:String,limit:Int,older:Boolean,eager:Boolean,one:Long=0,mark:Boolean=false,expected:AccountIdentity?=null,source:Letter?=null,cancelled:()->Boolean={false}):Int {
 val initial=db.info()
 val ident=accountIdentity(initial) ?: throw AccountChanged()
 if(ident.user!=user || ident.oauth) throw AccountChanged()
 if(expected!=null && ident!=expected) throw AccountChanged()
 require(one in 0L..0xffffffffL)
 val cfg=AccountSettings.from(initial,user,false)
 val sourceTag=imapCoverageSource(initial) ?: throw AccountChanged()
 fun requireOwner(current:JSONObject){
  val latest=AccountSettings.from(current,user,false)
  if(accountIdentity(current)!=ident || current.optString("key")!=key ||
   latest.imapHost!=cfg.imapHost || latest.imapPort!=cfg.imapPort ||
   latest.imapSecurity!=cfg.imapSecurity || latest.imapPrefix!=cfg.imapPrefix)throw AccountChanged()
 }
 requireOwner(initial)
 if(cancelled())throw java.util.concurrent.CancellationException()
 return withInbox(user,key,if(one>0&&mark) Folder.READ_WRITE else Folder.READ_ONLY,cfg) { f ->
   if(cancelled())throw java.util.concurrent.CancellationException()
   val meta=db.info();val validity=f.uidValidity;require(validity in 1L..0xffffffffL)
   requireOwner(meta)
   if(f.getUIDNotSticky())throw AccountChanged()
   val storedCoverage=ImapInboxCoverage.fromJson(meta.optJSONObject(IMAP_COVERAGE_KEY),meta.optLong("v"))
   val validityReset=meta.optLong("v")!=validity || (storedCoverage!=null && storedCoverage.source!=sourceTag)
   if(one>0){
    if(validityReset || accountIdentity(meta)!=ident)throw AccountChanged()
    // One-message body downloads need only that row; avoid decrypting the whole mailbox.
    val row=db.find(one)?:throw AccountChanged()
    if(source!=null && !row.sameSource(source))throw AccountChanged()
    if(cancelled())throw java.util.concurrent.CancellationException()
    val msg=f.getMessageByUID(one)?:error("missing")
    val content=text(msg)
    if(content==null||(content.plain.isBlank()&&!hasRenderableMailHtml(content.html)))return@withInbox 1
    val knownSize=msg.size.takeIf{it>0}?.toLong()
    val base=row.copy(rawSize=row.rawSize?:knownSize)
    if(cancelled())throw java.util.concurrent.CancellationException()
    if(mark)msg.setFlag(Flags.Flag.SEEN,true)
    db.saveBody(ident,base,content,mark);return@withInbox 0
   }
   val coverage=if(validityReset)null else storedCoverage?.takeIf{it.source==sourceTag}
   // Only migration needs the SQL minimum; ordinary pages never decrypt/scan the full cache.
   val oldest=if(validityReset||coverage!=null)null else db.oldestUid()
   var expectedV=meta.optLong("v")
   var expectedCheckpoint=meta.opt(IMAP_COVERAGE_KEY)?.toString()
   fun checkCancelled(){
    if(cancelled() || Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
   }
   fun checkLocal():JSONObject{
    checkCancelled()
    val current=db.info()
    requireOwner(current)
    if(current.optLong("v")!=expectedV || current.opt(IMAP_COVERAGE_KEY)?.toString()!=expectedCheckpoint)throw AccountChanged()
    return current
   }
   fun checkSelection(){
    if(f.getUIDNotSticky() || f.uidValidity!=validity)throw AccountChanged()
   }
   var skipped=0
   var liveHead=emptySet<Long>()
   val completed = runImapInboxCoverage(coverage,validity,sourceTag,oldest,meta.optBoolean("more",true),validityReset,older,limit,
    uid={f.getUID(it)},
    page={before,size->
     val (messages,start)=f.envelopePage(before,size)
     ImapCoveragePage(messages.toList(),start>1)
    },check={checkSelection();val _ = checkLocal()},commit={state,messages,reset,head->
     checkSelection()
     val _ = checkLocal()
     val old=if(reset)emptyMap() else db.findAll(messages.map { f.getUID(it) })
     val rows=messages.map{m->
      if(cancelled())throw java.util.concurrent.CancellationException()
      val id=f.getUID(m);require(id in 1L..0xffffffffL);val prior=old[id]
      val envelope=Letter(id,m.from?.firstOrNull()?.let{(it as? javax.mail.internet.InternetAddress)?.toUnicodeString()?:it.toString()}?:"未知发件人",m.subject?:"无主题",m.sentDate?.time?:0,!m.isSet(Flags.Flag.SEEN),m.isSet(Flags.Flag.FLAGGED),slot=db.slot,replyTo=runCatching{(m.replyTo?.singleOrNull() as? javax.mail.internet.InternetAddress)?.address}.getOrNull().orEmpty(),messageId=(m as? com.sun.mail.imap.IMAPMessage)?.messageID.orEmpty(),rawSize=m.size.takeIf{it>0}?.toLong(),rawSizeApprox=false)
      val reuse=prior!=null && prior.sameSource(envelope) && db.hasBody(prior)
      val body=if(reuse)null else if(eager){
       val fetched=(try{text(m)}catch(e:java.util.concurrent.CancellationException){throw e}catch(e:Exception){null})?.takeIf{it.plain.isNotBlank()||hasRenderableMailHtml(it.html)}
       if(cancelled())throw java.util.concurrent.CancellationException()
       if(fetched==null){skipped += 1}
       fetched
      }else null
      if(body==null)envelope else envelope.copy(body=body.plain,html=body.html)
     }
     if(cancelled())throw java.util.concurrent.CancellationException()
     val synced=JSONObject().put("v",validity).put(IMAP_COVERAGE_KEY,state.toJson()).put("more",state.more)
     if(head){
      liveHead=rows.map{it.uid}.toSet()
      val _ = synced.put("last",System.currentTimeMillis())
     }
     checkSelection()
     db.withLock{
      val _ = checkLocal()
      db.commit(ident,synced,rows,reset,old){checkCancelled()}
      expectedV=validity
      expectedCheckpoint=synced.opt(IMAP_COVERAGE_KEY)?.toString()
     }
    })
   // Never delay first setup, a legacy repair or an unfinished coverage bridge.
   val witness=liveHead.maxOrNull()
   if(!older && coverage?.pending==false && !completed.pending && witness!=null){
    try{
     val snapshot=checkLocal()
     runImapReconcile(snapshot,validity,sourceTag,System.currentTimeMillis(),
      page={before,size->db.withLock{
       val ids=db.uidsBelow(before,size)
       val found=db.findAll(ids)
       ids.map{found.getValue(it)}
      }},observe={ids->f.reconcileFlags(ids,witness,validity,::checkCancelled)},
      active={checkSelection();val _ = checkLocal()},begin={db.beginReconcile(sourceTag)}){next,changed,removed,prior->
       // A head row observed in this same receive contradicts an absence claim.
       check(removed.none{it.uid in liveHead})
       checkSelection()
       db.withLock{
        val latest=checkLocal()
        check(latest.opt(IMAP_RECONCILE_KEY)?.toString()==snapshot.opt(IMAP_RECONCILE_KEY)?.toString())
        // Background body/size jobs can run outside the network-owner lock.
        val current=db.findAll(changed.map{it.uid})
        check(changed.all{current[it.uid]==prior[it.uid]})
        val synced=JSONObject().put("v",validity).put(IMAP_RECONCILE_KEY,next.json())
        db.commit(ident,synced,changed,false,prior,removed){checkCancelled()}
       }
      }
    }catch(e:java.util.concurrent.CancellationException){throw e}
    catch(e:AccountChanged){throw e}
    catch(e:Exception){
     val _ = checkLocal()
     android.util.Log.w("ShixinCache","IMAP reconciliation skipped: ${e.javaClass.simpleName}")
    }
   }
   skipped
 }
}
internal fun imapFolderBody(message:Message):MailBody? = text(message)
internal fun IMAPFolder.envelopePage(anchor:Long?,limit:Int):Pair<Array<Message>,Int> {
 require(limit>0 && (anchor==null || anchor in 1L..0xffffffffL))
 val end=if(anchor==null)messageCount else beforeUid(anchor)
 require(end>=0)
 val start=maxOf(1,end-limit+1)
 val messages=if(end==0) emptyArray<Message>() else getMessages(start,end)
 if(messages.isNotEmpty())fetch(messages,FetchProfile().apply{add(FetchProfile.Item.ENVELOPE);add(FetchProfile.Item.FLAGS);add(FetchProfile.Item.SIZE);add(UIDFolder.FetchProfileItem.UID)})
 return messages to start
}
private fun IMAPFolder.beforeUid(anchor: Long): Int {
    getMessageByUID(anchor)?.let { return it.messageNumber - 1 }
    // The anchor may have been moved on another client. UIDs increase in message order.
    return imapBeforeUid(anchor, messageCount) { getUID(getMessage(it)) }
}
private fun inlinePart(part:Part,cid:String,level:Int=0):String?{
 if(level>8||cid.isBlank())return null
 if(part.isMimeType("multipart/*")){
  val m=part.content as Multipart
  for(i in 0 until minOf(80,m.count))inlinePart(m.getBodyPart(i),cid,level+1)?.let{return it}
 }else if(part.isMimeType("image/*")&&part.getHeader("Content-ID")?.firstOrNull()?.trim()?.trim('<','>')==cid && part.size in 1..520000){return raster(part.inputStream.use{it.readCapped(380000)})}
 return null
}
