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
 try { action(f) } finally { runCatching { f.close(false) } }
}
internal fun <R> withMailStore(user:String,key:String,action:(IMAPStore)->R):R = withMailStore(user,key,null,action)
internal fun <R> withMailStore(user:String,key:String,explicit:AccountSettings?,action:(IMAPStore)->R):R {
 val cfg=explicit ?: MailRouting.of(user)
 val host=cfg.imapHost.ifBlank{AccountSettings.defaults(user).imapHost.ifBlank{error("unsupported")}}
 val ssl=cfg.imapSecurity==MailSecurity.SSL
 val prefix=if(ssl) "mail.imaps" else "mail.imap"
 val props=Properties().apply{
  setProperty("$prefix.ssl.checkserveridentity","true")
  setProperty("$prefix.ssl.protocols","TLSv1.3 TLSv1.2")
  setProperty("$prefix.connectiontimeout","12000")
  setProperty("$prefix.timeout","18000")
  setProperty("$prefix.writetimeout","12000")
  setProperty("$prefix.peek","true")
  // QQ may report an invalid BODYSTRUCTURE size (often 0) for single-part HTML
  // messages; JavaMail otherwise caps the stream there and returns an empty body.
  setProperty("$prefix.ignorebodystructuresize","true")
  if(!ssl){setProperty("mail.imap.starttls.enable","true");setProperty("mail.imap.starttls.required","true")}
 }
 val store:IMAPStore=if(ssl) IMAPSSLStore(Session.getInstance(props),URLName("imaps",host,cfg.imapPort,null,null,null))
   else IMAPStore(Session.getInstance(props),URLName("imap",host,cfg.imapPort,null,null,null))
 try{
  store.connect(host,cfg.imapPort,user,key)
  if(host.endsWith("163.com",true) && store.hasCapability("ID"))store.id(mapOf("name" to "Shixin","version" to "0.6.0","vendor" to "Shixin","os" to "Android"))
  return action(store)
 }finally{runCatching { store.close() }}
}
internal fun receive(db:Cache,user:String,key:String,limit:Int,older:Boolean,eager:Boolean,one:Long=0,mark:Boolean=false,expected:AccountIdentity?=null):Int {
 val initial=db.info()
 val ident=accountIdentity(initial) ?: throw AccountChanged()
 if(ident.user!=user || ident.oauth) throw AccountChanged()
 if(expected!=null && ident!=expected) throw AccountChanged()
 return withInbox(user,key,if(one>0&&mark) Folder.READ_WRITE else Folder.READ_ONLY) { f ->
   val meta=db.info();val validity=f.uidValidity;require(validity>0)
   val reset=meta.optLong("v")!=validity
   if(one>0){
    // One-message body downloads need only that row; avoid decrypting the whole mailbox.
    val row=db.find(one)
    val msg=f.getMessageByUID(one)?:error("missing")
    val content=text(msg)
    if(content==null||(content.plain.isBlank()&&!hasRenderableMailHtml(content.html)))return@withInbox 1
    val knownSize=msg.size.takeIf{it>0}?.toLong()
    val base=row?.let{it.copy(rawSize=it.rawSize?:knownSize)}?:Letter(one,
      msg.from?.firstOrNull()?.let{(it as? javax.mail.internet.InternetAddress)?.toUnicodeString()?:it.toString()}?:"未知发件人",
      msg.subject?:"无主题",msg.sentDate?.time?:0,!msg.isSet(Flags.Flag.SEEN),msg.isSet(Flags.Flag.FLAGGED),
      slot=db.slot,
      replyTo=runCatching{(msg.replyTo?.singleOrNull() as? javax.mail.internet.InternetAddress)?.address}.getOrNull().orEmpty(),
      messageId=(msg as? com.sun.mail.imap.IMAPMessage)?.messageID.orEmpty(),
      rawSize=knownSize,rawSizeApprox=false)
    if(mark)msg.setFlag(Flags.Flag.SEEN,true)
    db.saveFor(ident,base.copy(body=content.plain,html=content.html,unread=base.unread&&!mark));return@withInbox 0
   }
   val old=if(reset)emptyMap() else db.list().associateBy{it.uid}
   // With no cached rows left after a move, load the newest page and reset its paging state.
   val anchor=if(older)old.keys.minOrNull() else null
   val (messages,start)=f.envelopePage(anchor,limit)
   var skipped=0
   val rows=messages.map{m->
    val id=f.getUID(m);require(id>0);val prior=old[id]
    val body=prior?.cached()?:if(eager){
     val fetched=runCatching{text(m)}.getOrNull()?.takeIf{it.plain.isNotBlank()||hasRenderableMailHtml(it.html)}
     if(fetched==null)skipped++
     fetched
    }else null
    Letter(id,m.from?.firstOrNull()?.let{(it as? javax.mail.internet.InternetAddress)?.toUnicodeString()?:it.toString()}?:"未知发件人",m.subject?:"无主题",m.sentDate?.time?:0,!m.isSet(Flags.Flag.SEEN),m.isSet(Flags.Flag.FLAGGED),body?.plain,html=body?.html,replyTo=runCatching{(m.replyTo?.singleOrNull() as? javax.mail.internet.InternetAddress)?.address}.getOrNull().orEmpty(),messageId=(m as? com.sun.mail.imap.IMAPMessage)?.messageID.orEmpty(),rawSize=m.size.takeIf{it>0}?.toLong(),rawSizeApprox=false)
   }
   val synced=JSONObject().put("v",validity)
   if(anchor==null)synced.put("last",System.currentTimeMillis())
   if(older||reset||old.isEmpty())synced.put("more",start>1)
   db.commit(ident,synced,rows,reset);skipped
 }
}
internal fun imapFolderBody(message:Message):MailBody? = text(message)
internal fun IMAPFolder.envelopePage(anchor:Long?,limit:Int):Pair<Array<Message>,Int> {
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
    var low = 0
    var high = messageCount
    while (low < high) {
        val mid = low + (high - low + 1) / 2
        val uid = getUID(getMessage(mid))
        require(uid > 0)
        if (uid < anchor) low = mid else high = mid - 1
    }
    return low
}
private fun inlinePart(part:Part,cid:String,level:Int=0):String?{
 if(level>8||cid.isBlank())return null
 if(part.isMimeType("multipart/*")){
  val m=part.content as Multipart
  for(i in 0 until minOf(80,m.count))inlinePart(m.getBodyPart(i),cid,level+1)?.let{return it}
 }else if(part.isMimeType("image/*")&&part.getHeader("Content-ID")?.firstOrNull()?.trim()?.trim('<','>')==cid && part.size in 1..520000){return raster(part.inputStream.use{it.readCapped(380000)})}
 return null
}
