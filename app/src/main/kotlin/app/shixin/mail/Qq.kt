package app.shixin.mail
import javax.mail.*
import java.util.Properties
import com.sun.mail.imap.IMAPSSLStore
import com.sun.mail.imap.IMAPFolder
import org.json.JSONObject
private fun text(p:Part,depth:Int=0,root:Part=p):MailBody?{
 if(depth>8||Part.ATTACHMENT.equals(p.disposition,true)||p.fileName!=null)return null
 if(p.isMimeType("multipart/*")){
  val mp=p.content as Multipart
  return preferHtml(minOf(mp.count,80),p.isMimeType("multipart/alternative")){text(mp.getBodyPart(it),depth+1,root)}
 }
 if(!p.isMimeType("text/plain")&&!p.isMimeType("text/html"))return null
 if(p.size !in 0..524288)return null
 val raw=p.content as? String?:return null
 return parseBody(raw,p.isMimeType("text/html")){cid->inlinePart(root,cid)}
}
internal fun <R> withReadInbox(user:String,key:String,action:(IMAPFolder)->R):R {
 val host=when(user.substringAfterLast("@").lowercase()){"qq.com"->"imap.qq.com";"163.com"->"imap.163.com";"gmail.com"->"imap.gmail.com";else->error("unsupported")}
 val props=Properties().apply{
  setProperty("mail.imaps.ssl.checkserveridentity","true")
  setProperty("mail.imaps.ssl.protocols","TLSv1.3 TLSv1.2")
  setProperty("mail.imaps.connectiontimeout","12000")
  setProperty("mail.imaps.timeout","18000")
  setProperty("mail.imaps.writetimeout","12000")
  setProperty("mail.imaps.peek","true")
 }
 val store=IMAPSSLStore(Session.getInstance(props),URLName("imaps",host,993,null,null,null))
 try{
  store.connect(host,993,user,key)
  if(host=="imap.163.com" && store.hasCapability("ID"))store.id(mapOf("name" to "Shixin","version" to "0.6.0","vendor" to "Shixin","os" to "Android"))
  val f=store.getFolder("INBOX") as IMAPFolder
  f.open(Folder.READ_ONLY)
  try { return action(f) } finally { runCatching { f.close(false) } }
 }finally{runCatching { store.close() }}
}
internal fun receive(db:Cache,user:String,key:String,limit:Int,older:Boolean,eager:Boolean,one:Long=0,mark:Boolean=false):Int =
 withReadInbox(user,key) { f ->
   val meta=db.info();val validity=f.uidValidity;require(validity>0)
   val reset=meta.optLong("v")!=validity||meta.optString("user")!=user
   val old=if(reset)emptyMap() else db.list().associateBy{it.uid}
   if(one>0){
    val row=old.getValue(one);val msg=f.getMessageByUID(one)?:error("missing")
    val content=text(msg)?:return@withReadInbox 1
    db.save(row.copy(body=content.plain,html=content.html,unread=row.unread&&!mark));return@withReadInbox 0
   }
   val end=if(older&&!reset&&old.isNotEmpty())(f.getMessageByUID(old.keys.minOrNull()!!)?.messageNumber?:error("missing"))-1 else f.messageCount
   require(end>=0)
   val start=maxOf(1,end-limit+1)
   val messages=if(end==0) emptyArray<Message>() else f.getMessages(start,end)
   if(messages.isNotEmpty())f.fetch(messages,FetchProfile().apply{add(FetchProfile.Item.ENVELOPE);add(FetchProfile.Item.FLAGS);add(UIDFolder.FetchProfileItem.UID)})
   var skipped=0
   val rows=messages.map{m->
    val id=f.getUID(m);require(id>0);val prior=old[id]
    val body=prior?.cached()?:if(eager)runCatching{text(m)}.getOrNull().also{if(it==null)skipped++} else null
    Letter(id,m.from?.firstOrNull()?.let{(it as? javax.mail.internet.InternetAddress)?.toUnicodeString()?:it.toString()}?:"未知发件人",m.subject?:"无主题",m.sentDate?.time?:0,prior?.unread?:(!m.isSet(Flags.Flag.SEEN)),prior?.star?:m.isSet(Flags.Flag.FLAGGED),body?.plain,html=body?.html,replyTo=runCatching{(m.replyTo?.singleOrNull() as? javax.mail.internet.InternetAddress)?.address}.getOrNull().orEmpty(),messageId=(m as? com.sun.mail.imap.IMAPMessage)?.messageID.orEmpty())
   }
   meta.put("user",user).put("key",key).put("v",validity)
   if(!older||reset)meta.put("last",System.currentTimeMillis())
   if(older||reset||old.isEmpty())meta.put("more",start>1)
   db.commit(meta,rows,reset);skipped
}
private fun inlinePart(part:Part,cid:String,level:Int=0):String?{
 if(level>8||cid.isBlank())return null
 if(part.isMimeType("multipart/*")){
  val m=part.content as Multipart
  for(i in 0 until minOf(80,m.count))inlinePart(m.getBodyPart(i),cid,level+1)?.let{return it}
 }else if(part.isMimeType("image/*")&&part.getHeader("Content-ID")?.firstOrNull()?.trim()?.trim('<','>')==cid && part.size in 1..520000){return raster(part.inputStream.use{it.readCapped(380000)})}
 return null
}
