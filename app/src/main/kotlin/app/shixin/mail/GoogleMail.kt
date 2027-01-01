package app.shixin.mail

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import org.json.JSONObject
import android.util.Base64
import android.net.Uri
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal fun googleRequest(address:String?=null,selectAccount:Boolean=false):AuthorizationRequest {
 // gmail.modify also covers users.messages.send.
 val builder=AuthorizationRequest.builder().setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/gmail.modify")))
 if(address!=null)builder.setAccount(android.accounts.Account(address,"com.google"))
 // A new mailbox must always ask which Google account to use. Without this the
 // Play service silently reuses the last consented account (even one just removed).
 if(selectAccount)builder.setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
 return builder.build()
}
internal class NeedsConsent:Exception()
internal class GmailNotFound:IllegalStateException()
internal class GmailRateLimited:java.io.IOException("Gmail rate limited")
internal data class GmailDiscovery(
 val messageIds:List<String>,
 val historyId:String,
 val baseline:Boolean=false,
 val expired:Boolean=false
)
internal fun requireGmailAccessToken(hasResolution:Boolean,token:String?):String {
 if(hasResolution)throw NeedsConsent()
 return token?.takeIf{it.isNotBlank()}?:throw java.io.IOException("Gmail access token unavailable")
}
internal fun gmailWatchHistoryId(profile:JSONObject,expectedAddress:String):String {
 val actual=profile.opt("emailAddress") as? String
 if(actual.isNullOrBlank() || !actual.equals(expectedAddress,true))throw NeedsConsent()
 return requireNotNull(profile.opt("historyId") as? String)
}
internal class GoogleMail @JvmOverloads constructor(private val bearer:String,
 private val openRequest:(String)->HttpsURLConnection={path->URL("https://gmail.googleapis.com/gmail/v1/users/me/$path").openConnection() as HttpsURLConnection}){
 companion object{
  fun authorized(ctx:Context,addr:String,io:GmailBodyIo?=null):GoogleMail{
   io?.check()
   val task=Identity.getAuthorizationClient(ctx).authorize(googleRequest(addr))
   // Play Services owns the Task. Leave promptly on preemption without stacking await listeners.
   if(io!=null)while(!task.isComplete){io.check();Thread.sleep(100)}
   val result=Tasks.await(task,30,java.util.concurrent.TimeUnit.SECONDS)
   io?.check()
   return GoogleMail(requireGmailAccessToken(result.hasResolution(),result.accessToken))
  }
 }
 private fun get(path:String, maxBytes:Int = 4 * 1024 * 1024, io:GmailBodyIo?=null) = request(path,maxBytes,null,io)
 private fun errorBody(c:HttpsURLConnection):String = runCatching { c.errorStream?.use { String(it.readCapped(64 * 1024), Charsets.UTF_8) } ?: "" }.getOrDefault("")
 private fun request(path:String,maxBytes:Int,postBody:ByteArray?,io:GmailBodyIo?=null):JSONObject{
  io?.check()
  val c=openRequest(path)
  try{
   c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=12000;c.readTimeout=20000
   c.setRequestProperty("Authorization","Bearer $bearer")
   io?.attach(c)
   if(postBody!=null){
    c.requestMethod="POST";c.doOutput=true
    c.setFixedLengthStreamingMode(postBody.size)
    if(postBody.isNotEmpty())c.setRequestProperty("Content-Type","application/json; charset=utf-8")
    c.outputStream.use{it.write(postBody)}
   }
   val status=c.responseCode
   io?.status(status)
   val body=if(status==403 || status==429)errorBody(c) else ""
   when(gmailHttpOutcome(status,body)){
    GmailHttpOutcome.OK -> Unit
    GmailHttpOutcome.CONSENT -> throw NeedsConsent()
    GmailHttpOutcome.RATE_LIMITED -> throw GmailRateLimited()
    GmailHttpOutcome.NOT_FOUND -> throw GmailNotFound()
    GmailHttpOutcome.HISTORY_EXPIRED,
    GmailHttpOutcome.HISTORY_PAGE_FAILED,
    GmailHttpOutcome.OTHER -> check(status==200)
   }
   if (c.contentLengthLong > maxBytes) throw FileLimit()
   val json=c.inputStream.use { input->
    if(io==null)input.readCapped(maxBytes) else {
     val out=java.io.ByteArrayOutputStream(minOf(32768,maxBytes))
     val _ = streamAttachment(input,maxBytes,out,io::check,{})
     out.toByteArray()
    }
   }
   return JSONObject(String(json, Charsets.UTF_8)).also{check(!it.has("error"))}
  }finally{try{c.disconnect()}finally{io?.detach(c)}}
 }
 fun address()=get("profile").getString("emailAddress").also{require(it.contains('@'))}
 internal fun verifyBodyProfile(expected:String,io:GmailBodyIo){
  val actual=get("profile?fields=emailAddress",64*1024,io).opt("emailAddress") as? String
  if(actual.isNullOrBlank() || !actual.equals(expected,true))throw NeedsConsent()
 }
 private fun body(p:JSONObject,gid:String,depth:Int=0,root:JSONObject=p,io:GmailBodyIo?=null):MailBody?{
  io?.check()
  if(depth>8 || p.isFilePart())return null
  val parts=p.optJSONArray("parts")
  if(parts!=null)return preferHtml(minOf(parts.length(),80),p.optString("mimeType").equals("multipart/alternative",true)){body(parts.getJSONObject(it),gid,depth+1,root,io)}
  val mime=p.optString("mimeType");if(mime!="text/plain"&&mime!="text/html")return null
  val data=p.optJSONObject("body")?.optString("data")?:return null
  if(data.isBlank()||data.length>900000)return null
  val bytes=if(io==null)Base64.decode(data,Base64.URL_SAFE) else java.util.Base64.getUrlDecoder().decode(data)
  val text=String(bytes,Charsets.UTF_8)
  val html=mime=="text/html"
  if(html && text.isBlank())return null
  return parseBody(text,html){cid->inlinePart(root,cid,gid,io=io)}
 }
 internal fun prefetchBody(gid:String,source:Letter,io:GmailBodyIo):MailBody? {
  val path="messages/${gmailSegment(requireGmailMessageId(gid))}?format=full&fields=id,internalDate,payload"
  val msg=get(path,io=io)
  require(msg.strictMessageId()==gid)
  val date=requireNotNull((msg.opt("internalDate") as? String)?.toLongOrNull())
  val remote=gmailEnvelope(msg,emptySet(),source.uid,source.slot)
  if(date!=source.time || !remote.sameSource(source))return null
  val result=body(msg.getJSONObject("payload"),gid,io=io)
  io.check() // preferHtml/retainPictures tolerate part errors, but not cancellation or 401/429.
  return result?.takeIf{it.plain.isNotBlank() || hasRenderableMailHtml(it.html)}
 }
 private fun read(id:String):MailBody? {
  // A small text body can belong to a large message. Limit the actual response instead
  // of refusing to open messages based on the combined size of all attachments.
  return try { body(get("messages/${Uri.encode(id)}?format=full&fields=payload").getJSONObject("payload"),id)?.takeIf{it.plain.isNotBlank() || hasRenderableMailHtml(it.html)} }
  catch (_: FileLimit) { null }
 }
 internal fun listFiles(gid:String,source:String):List<RemoteFile> {
  val fields=Uri.encode(attachmentFields())
  val part=get("messages/${Uri.encode(gid)}?format=full&fields=$fields",2*1024*1024).getJSONObject("payload")
  return googleFiles(part,source)
 }
 internal fun fileBytes(gid:String,source:String,file:RemoteFile,max:Int,out:java.io.OutputStream,
                        checkActive:()->Unit,progress:(Long)->Unit):Long {
  if(file.source!=source) throw FileUnavailable()
  if(max<0 || file.size>max) throw FileLimit()
  checkActive()
  // Re-list first so a stale path, size or part id can never steer the transfer.
  if(file !in listFiles(gid,source)) throw FileUnavailable()
  checkActive()
  val path=if(file.partId.isNotBlank()) "messages/${Uri.encode(gid)}/attachments/${Uri.encode(file.partId)}?fields=data,size"
           else "messages/${Uri.encode(gid)}?format=full&fields=payload"
  val maxJson=4L*((max.toLong()+2L)/3L)+256L*1024L
  val c=URL("https://gmail.googleapis.com/gmail/v1/users/me/$path").openConnection() as HttpsURLConnection
  try{
   c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=12000;c.readTimeout=20000
   c.setRequestProperty("Authorization","Bearer $bearer")
   c.setRequestProperty("Accept","application/json")
   checkActive()
   val status=c.responseCode
   checkActive()
   if(status!=200){
    val errBody=if(status==403||status==429)errorBody(c) else ""
    when(gmailHttpOutcome(status,errBody)){
     GmailHttpOutcome.CONSENT -> throw NeedsConsent()
     GmailHttpOutcome.RATE_LIMITED -> throw GmailRateLimited()
     GmailHttpOutcome.NOT_FOUND -> throw GmailNotFound()
     else -> check(status==200)
    }
   }
   if(c.contentLengthLong>maxJson) throw FileLimit()
   val sink=AttachmentOutput(out,max,checkActive,progress)
   c.inputStream.use{streamGoogleAttachment(it,file,max,sink,checkActive)}
   sink.ensureActive()
   return sink.written
  }finally{c.disconnect()}
 }
 fun destinations():List<MoveTarget> {
  val labels=get("labels?fields=labels(id,name,type)").getJSONArray("labels")
  return buildList {
   for(i in 0 until labels.length()){
    val label=labels.getJSONObject(i)
    if(label.opt("type")!="user")continue
    val id=label.opt("id") as? String ?: continue
    val name=label.opt("name") as? String ?: continue
    if(id.isNotBlank() && name.isNotBlank())add(MoveTarget(MoveKind.FOLDER,id,name))
   }
  }
 }
 private fun messagePath(gid:String):String {
  require(gid.isNotBlank() && gid!="." && gid!="..")
  return "messages/${Uri.encode(gid)}"
 }
 // Metadata-only size probe: asks Gmail for sizeEstimate (never format=raw / full).
 internal suspend fun sizeEstimate(gid:String):Long {
  if(gid.isBlank()||gid=="."||gid==".."||gid.length>512)throw EmlInvalidSourceException()
  val msg=get("${messagePath(gid)}?format=minimal&fields=id,sizeEstimate",256*1024)
  val size=msg.optLong("sizeEstimate",-1L)
  if(size<=0L)throw EmlCorruptException()
  return size
 }
 // Dedicated original-message fetch: does not alter legacy get/request payload behavior.
 // Streams a bounded JSON response, validates id/raw and strictly decodes base64url.
 internal suspend fun rawMessage(gid:String,maxBytes:Long=EML_MAX_BYTES,isCancelled:()->Boolean={false}):ByteArray {
  if(gid.isBlank()||gid=="."||gid==".."||gid.length>512)throw EmlInvalidSourceException()
  val job=kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
  if(job==null)throw java.util.concurrent.CancellationException()
  if(isCancelled()||!job.isActive||Thread.currentThread().isInterrupted)throw kotlinx.coroutines.CancellationException()
  return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
  val path=messagePath(gid)+"?format=raw&fields=id,raw"
  val c=URL("https://gmail.googleapis.com/gmail/v1/users/me/$path").openConnection() as HttpsURLConnection
  val handle=job.invokeOnCompletion{c.disconnect()}
  try{
   c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=12000;c.readTimeout=20000
   c.setRequestProperty("Authorization","Bearer $bearer")
   c.setRequestProperty("Accept","application/json")
   val status=c.responseCode
   if(isCancelled()||Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
   if(status!=200){
    val errBody=if(status==403||status==429)errorBody(c) else ""
    when(gmailHttpOutcome(status,errBody)){
     GmailHttpOutcome.CONSENT -> throw EmlAuthException()
     GmailHttpOutcome.RATE_LIMITED -> throw EmlNetworkException(GmailRateLimited())
     GmailHttpOutcome.NOT_FOUND -> throw EmlInvalidSourceException(GmailNotFound())
     else -> throw EmlNetworkException(java.io.IOException("HTTP $status"))
    }
   }
   if(c.contentLengthLong>EML_MAX_JSON_BYTES)throw EmlTooLargeException()
   // Scope byte buffer to JSON string decoding so raw bytes buffer is collectible before base64 decode.
   val jsonText=try{readBoundedText(c.inputStream,EML_MAX_JSON_BYTES,isCancelled)}
    catch(oom:OutOfMemoryError){throw EmlTooLargeException(oom)}
   try{
    return@withContext decodeGmailRawJson(jsonText,gid,maxBytes)
   }catch(oom:OutOfMemoryError){throw EmlTooLargeException(oom)}
  }catch(ce:java.util.concurrent.CancellationException){throw ce}
   catch(e:EmlException){throw e}
   catch(e:java.net.SocketTimeoutException){throw EmlNetworkException(e)}
   catch(e:java.io.IOException){throw EmlNetworkException(e)}
   catch(e:org.json.JSONException){throw EmlCorruptException(e)}
   finally{handle.dispose();c.disconnect()}
  }
 }
 private fun readBoundedText(stream:java.io.InputStream,maxBytes:Int,isCancelled:()->Boolean):String{
  val out=java.io.ByteArrayOutputStream(minOf(65536,maxBytes))
  val buf=ByteArray(32768)
  var total=0L
  try{
   stream.use{input->
    while(true){
     if(isCancelled()||Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
     val n=input.read(buf)
     if(n<0)break
     if(n==0)continue
     total+=n
     if(total>maxBytes)throw EmlTooLargeException()
     out.write(buf,0,n)
    }
   }
  }catch(ce:java.util.concurrent.CancellationException){throw ce}
   catch(e:EmlException){throw e}
   catch(e:java.io.IOException){throw EmlNetworkException(e)}
  return String(out.toByteArray(),Charsets.UTF_8)
 }
 private fun messageLabels(msg:JSONObject,gid:String)=gmailMessageLabels(msg,gid)
 private fun inFolder(flags:Set<String>,label:String) = label in flags &&
  (label=="TRASH" || label=="SPAM" || ("TRASH" !in flags && "SPAM" !in flags))

 fun folderHeaders(label:String,slot:Int,limit:Int,token:String?):Pair<List<Pair<String,Letter>>,String?> {
  val include=if(label=="TRASH" || label=="SPAM")"&includeSpamTrash=true" else ""
  val pageToken=token?.let{"&pageToken=${Uri.encode(it)}"}.orEmpty()
  val page=get("messages?labelIds=${Uri.encode(label)}&maxResults=$limit$include$pageToken")
  val refs=page.optJSONArray("messages")?:org.json.JSONArray()
  val outgoing=label=="SENT" || label=="DRAFT"
  val addresses=if(outgoing)listOf("To","Cc","Bcc") else listOf("From")
  val fields=(addresses+listOf("Subject","Message-ID")).joinToString(""){"&metadataHeaders=$it"}
  val rows=(0 until refs.length()).mapNotNull { i ->
   val gid=refs.getJSONObject(i).getString("id")
   val msg=get("${messagePath(gid)}?format=metadata$fields&fields=id,labelIds,internalDate,sizeEstimate,payload(headers)")
   val flags=messageLabels(msg,gid).orEmpty()
   if(!inFolder(flags,label))return@mapNotNull null
   val headers=msg.optJSONObject("payload")?.optJSONArray("headers")?:org.json.JSONArray()
   val h=(0 until headers.length()).map{headers.getJSONObject(it)}.associate{it.optString("name").lowercase() to it.optString("value")}
   val display=addresses.firstNotNullOfOrNull{h[it.lowercase()]?.takeIf(String::isNotBlank)}
   // The server ID lives in FolderMessage.ref. Never allocate an INBOX mapping for a label view.
   gid to Letter(0L,display?.let(::decodedHeader)?:if(outgoing)"未填写收件人" else "未知发件人",
    h["subject"]?.let(::decodedHeader)?.ifBlank{null}?:"无主题",msg.optLong("internalDate"),
    "UNREAD" in flags,"STARRED" in flags,slot=slot,messageId=h["message-id"].orEmpty(),
    rawSize=msg.optLong("sizeEstimate",-1L).takeIf{it>0L},rawSizeApprox=true)
  }
  return rows to page.optString("nextPageToken").takeIf{it.isNotBlank() && it!=token}
 }

 fun folderBody(gid:String,label:String):MailBody? {
  val msg=try { get("${messagePath(gid)}?format=full&fields=id,labelIds,payload") } catch (_:FileLimit){return null}
  if(!inFolder(messageLabels(msg,gid).orEmpty(),label))throw MoveProblem("邮件已不在此文件夹，请刷新后重试")
  return body(msg.getJSONObject("payload"),gid)
 }
 private fun minimalMessage(gid:String)=get("${messagePath(gid)}?format=minimal",256*1024)
 private fun currentLabels(gid:String)=gmailMinimalLabels(minimalMessage(gid),gid)
 private fun changeLabels(gid:String,change:GoogleChange):Set<String> {
  val path=messagePath(gid)
  val action=if(change.trash)"trash" else "modify"
  val body=if(change.trash)ByteArray(0) else JSONObject()
   .put("addLabelIds",org.json.JSONArray(change.add))
   .put("removeLabelIds",org.json.JSONArray(change.remove))
   .toString().toByteArray(Charsets.UTF_8)
  val msg=request("$path/$action?fields=id,labelIds",256*1024,body)
  return messageLabels(msg,gid) ?: currentLabels(gid)
 }
 fun move(gid:String,target:MoveTarget) {
  if(target.kind==MoveKind.FOLDER && target !in destinations())
   throw MoveProblem("Gmail 标签已更改或不存在，请重新选择")
  val change=googleChange(target)
  val before=currentLabels(gid)
  if("INBOX" !in before || "TRASH" in before || "SPAM" in before)
   throw MoveProblem("邮件已不在收件箱，请刷新后重试")
  if(!googleMoveConfirmed(target,changeLabels(gid,change)))
   throw MoveProblem("未能确认 Gmail 移动结果，请刷新收件箱核对")
 }
 fun trash(gid:String) {
  request("messages/${Uri.encode(gid)}/trash?fields=id,labelIds",256*1024,ByteArray(0))
 }
 fun untrash(gid:String) {
  val msg=request("${messagePath(gid)}/untrash?fields=id,labelIds",256*1024,ByteArray(0))
  val labels=messageLabels(msg,gid) ?: currentLabels(gid)
  if("TRASH" in labels)throw MoveProblem("邮件仍在回收站中，未能确认还原成功，请刷新后检查")
 }
 fun notSpam(gid:String) {
  val before=currentLabels(gid)
  if("SPAM" !in before)throw MoveProblem("邮件已不在垃圾箱，请刷新后重试")
  val add=if("INBOX" in before)emptyList() else listOf("INBOX")
  val labels=changeLabels(gid,GoogleChange(false,add,listOf("SPAM")))
  if("SPAM" in labels || "INBOX" !in labels)
   throw MoveProblem("未能确认邮件移回收件箱，请刷新后检查")
 }
 fun deleteForever(gid:String) {
  val c=URL("https://gmail.googleapis.com/gmail/v1/users/me/messages/${Uri.encode(gid)}?fields=id").openConnection() as HttpsURLConnection
  try{
   c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=12000;c.readTimeout=20000
   c.requestMethod="DELETE";c.setRequestProperty("Authorization","Bearer $bearer")
   val status=c.responseCode
   val body=if(status==403 || status==429)errorBody(c) else ""
   when(gmailHttpOutcome(status,body)){
    GmailHttpOutcome.OK, GmailHttpOutcome.OTHER -> check(status==204 || status==200)
    GmailHttpOutcome.CONSENT -> throw NeedsConsent()
    GmailHttpOutcome.RATE_LIMITED -> throw GmailRateLimited()
    GmailHttpOutcome.NOT_FOUND -> throw GmailNotFound()
    GmailHttpOutcome.HISTORY_EXPIRED,
    GmailHttpOutcome.HISTORY_PAGE_FAILED -> check(status==204 || status==200)
   }
  }finally{c.disconnect()}
 }
 fun setFlags(gid:String,unread:Boolean?,star:Boolean?) {
  if(unread==null && star==null)return
  val add=mutableListOf<String>();val remove=mutableListOf<String>()
  if(unread!=null)(if(unread)add else remove).add("UNREAD")
  if(star!=null)(if(star)add else remove).add("STARRED")
  val labels=changeLabels(gid,GoogleChange(false,add,remove))
  check(labels.containsAll(add) && remove.none{it in labels})
 }
 private fun gmailSegment(value:String):String {
  require(value.isNotBlank() && value!="." && value!="..")
  return java.net.URLEncoder.encode(value,"UTF-8").replace("+","%20")
 }
 private fun gmailEnvelope(msg:JSONObject,flags:Set<String>,uid:Long,slot:Int):Letter {
  val headers=msg.optJSONObject("payload")?.optJSONArray("headers")?:org.json.JSONArray()
  val h=(0 until headers.length()).map{headers.getJSONObject(it)}.associate{it.optString("name").lowercase() to it.optString("value")}
  return Letter(uid,h["from"]?:"未知发件人",h["subject"]?:"无主题",msg.optLong("internalDate"),"UNREAD" in flags,"STARRED" in flags,slot=slot,replyTo=h["reply-to"].orEmpty(),messageId=h["message-id"].orEmpty(),rawSize=msg.optLong("sizeEstimate",-1L).takeIf{it>0L},rawSizeApprox=true)
 }
 fun sync(cache:Cache,addr:String,limit:Int,older:Boolean,eager:Boolean,one:Long,mark:Boolean,expected:AccountIdentity?=null,source:Letter?=null,cancelled:()->Boolean={false},publish:(()->Unit)?=null):Int{
  val meta=cache.info()
  val ident=accountIdentity(meta) ?: throw AccountChanged()
  if(!ident.user.equals(addr,true) || !ident.oauth || meta.has("key")) throw AccountChanged()
  if(expected!=null && ident!=expected) throw AccountChanged()
  fun active(){if(cancelled() || Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()}
  active()
  val mapping=GmailUidMap(meta)
  val ids=mapping.ids
  val commitBase=captureGmailCommitSnapshot(meta,ident)
  // Captured once before any coverage request. History expiry reuses this pre-repair H0
  // (still captured before the repair list request), so backdated arrivals replay from it.
  val profileHistory=if(one>0){
   if(!address().equals(addr,true))throw NeedsConsent()
   ""
  }else requireGmailHistoryId(gmailWatchHistoryId(get("profile?fields=emailAddress,historyId"),addr),"profile historyId")
  active()
  if(one>0){
   // A cache reset may have dropped the row or uid mapping; without envelope metadata
   // there is nothing safe to write back, so report skipped instead of throwing.
   val x=cache.find(one)?:return 1;val gid=ids.optString(one.toString()).takeIf{it.isNotBlank()}?:return 1
   if(source!=null && !x.sameSource(source))throw AccountChanged()
   val s=read(gid)?:return 1
   if(mark)setFlags(gid,unread=false,star=null)
   cache.saveBody(ident,x,s,mark)
   return 0
  }
  val old=mutableMapOf<Long,Letter>()
  val removals=mutableListOf<Letter>()
  val coverage=GmailInboxCoverage.read(meta.optJSONObject("gmailCoverage"))
  receiveGmailCoverage(coverage,ids.length()>0 || cache.oldestUid()!=null,
   oldestMillis={cache.list().minOfOrNull{it.time}},older=older,limit=limit,cancelled=cancelled,
   requests=object:GmailCoverageRequests<Letter>{
    override fun profileHistoryId()=profileHistory
    override fun list(afterSeconds:Long?,token:String?,max:Int):GmailCoveragePage{
     val page=coverageRequest(gmailCoverageListPath(afterSeconds,token,max),false,token!=null)
     return parseGmailCoverageListPage(page).also{check(it.next==null || it.next!=token)}
    }
    override fun history(start:String,token:String?,max:Int):GmailCoveragePage{
     val page=coverageRequest(gmailCoverageHistoryPath(start,token,max),true,token!=null)
     return parseGmailCoverageHistoryPage(page){mapping.uid(it)!=null}
    }
    override fun metadata(id:String):Letter?{
     val result=gmailInboxMetadata(id){minimal->
      active()
      if(minimal)minimalMessage(id) else get("${messagePath(id)}?format=metadata&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Reply-To&metadataHeaders=Message-ID&fields=id,labelIds,internalDate,sizeEstimate,payload(headers)")
     }
     active()
     val prior=mapping.uid(id)?.let(cache::find)
     if(result==null){
      if(prior!=null){val _ = removals.add(prior)}
      return null
     }
     val (msg,flags)=result
     val uid=mapping.allocate(id){cache.find(it)!=null}
     if(prior!=null)old[uid]=prior
     return gmailEnvelope(msg,flags,uid,cache.slot)
    }
   }){state,rows->
    // A no-change history calibration already returns the actual first page. Keep one
    // bounded extra page of source stamps for old/backdated rows and empty history pages.
    val checkpoint=state.json()
    if(eager)rememberGmailPage(checkpoint,rows,ids)
    val synced=JSONObject().put("seq",mapping.seq).put("ids",ids).put("gmailCoverage",checkpoint)
     .put("next",state.browseToken.orEmpty()).put("more",state.browseMore).put("paged",true)
    if(!older){val _ = synced.put("last",System.currentTimeMillis())}
    val commitTarget=captureGmailCommitSnapshot(synced,ident)
    cache.commit(ident,synced,rows,false,old,removals){
     active()
     requireGmailCommitCurrent(cache.info(),commitBase,commitTarget,expected)
    }
    publish?.invoke() // First setup only: a failed publication must never register work.
    if(eager && !cancelled())submitGmailBodies(cache,ident,rows,ids,meta.optJSONObject("gmailCoverage"))
   }
  return 0
 }
 // Shared list/history transport; notification and cache checkpoints remain independent.
 private fun coverageRequest(path:String,history:Boolean,hasToken:Boolean):JSONObject{
  val c=URL("https://gmail.googleapis.com/gmail/v1/users/me/$path").openConnection() as HttpsURLConnection
  try{
   c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=12000;c.readTimeout=20000
   c.setRequestProperty("Authorization","Bearer $bearer")
   val status=c.responseCode
   if(status!=200){
    val body=errorBody(c)
    val _ = gmailCoverageCursorFailure(status,body,history,hasToken)?.let{throw it}
    when(gmailHttpOutcome(status,body)){
     GmailHttpOutcome.CONSENT->throw NeedsConsent()
     GmailHttpOutcome.RATE_LIMITED->throw GmailRateLimited()
     else->throw java.io.IOException("Gmail cache HTTP $status")
    }
   }
   val cap=4*1024*1024
   if(c.contentLengthLong>cap)throw FileLimit()
   return JSONObject(c.inputStream.use{String(it.readCapped(cap),Charsets.UTF_8)}).also{check(!it.has("error"))}
  }finally{c.disconnect()}
 }
 private fun inlinePart(p:JSONObject,cid:String,gid:String,depth:Int=0,io:GmailBodyIo?=null):String?{
  if(depth==0)io?.check()
  if(depth>8||cid.isBlank())return null
  val parts=p.optJSONArray("parts")
  if(parts!=null)for(i in 0 until minOf(80,parts.length()))inlinePart(parts.getJSONObject(i),cid,gid,depth+1,io)?.let{return it}
  if(!p.optString("mimeType").startsWith("image/"))return null
  val h=p.optJSONArray("headers")?:return null
  if((0 until h.length()).none{val x=h.getJSONObject(it);x.optString("name").equals("Content-ID",true)&&x.optString("value").trim().trim('<','>')==cid})return null
  val b=p.getJSONObject("body");val size=b.optLong("size",-1);if(size !in 1L..380000L)return null
  val data=if(b.has("attachmentId")){
   val part=b.getString("attachmentId")
   if(io==null)get("messages/${Uri.encode(gid)}/attachments/${Uri.encode(part)}",540000)
   else get("messages/${gmailSegment(gid)}/attachments/${gmailSegment(part)}",540000,io)
  }else b
  return raster(decodeGoogleFile(data,size,380000))
 }
 fun discoverNew(prevHistoryId:String?,expectedAddress:String):GmailDiscovery{
  val profile=get("profile?fields=emailAddress,historyId")
  val current=gmailWatchHistoryId(profile,expectedAddress)
  return discoverGmailHistory(prevHistoryId,current){start,token->
   val tokenPart=token?.let{"&pageToken=${Uri.encode(it)}"}.orEmpty()
   coverageRequest("history?startHistoryId=$start&historyTypes=messageAdded&labelId=INBOX&maxResults=100$tokenPart",true,token!=null)
  }
 }
 fun alertMessage(gmailId:String):AlertMail?{
  val path="${messagePath(gmailId)}?format=metadata&metadataHeaders=From&metadataHeaders=Subject&fields=id,labelIds,internalDate,snippet,payload(headers)"
  val msg=get(path,256*1024)
  if(messageLabels(msg,gmailId)==null){
   val _ = msg.put("labelIds",org.json.JSONArray(currentLabels(gmailId)))
  }
  return gmailAlertMail(msg)
 }
 fun recentInboxAlerts(sinceMillis:Long,max:Int=20):List<AlertMail>{
  if(sinceMillis<=0L||max<=0)return emptyList()
  val page=get("messages?labelIds=INBOX&maxResults=${minOf(max,50)}",256*1024)
  val refs=parseGmailCoverageListPage(page).ids.distinct()
  val out=ArrayList<AlertMail>()
  for(gid in refs.take(minOf(max,50))){
   val mail=(try{ alertMessage(gid) }catch(e:GmailNotFound){ continue }) ?: continue
   if(mail.time>sinceMillis)out.add(mail)
  }
  return out
 }
}
