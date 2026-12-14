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

internal fun googleRequest(address:String?=null,send:Boolean=false):AuthorizationRequest {
 val scopes=mutableListOf(Scope("https://www.googleapis.com/auth/gmail.readonly"))
 if(send)scopes.add(Scope("https://www.googleapis.com/auth/gmail.send"))
 val builder=AuthorizationRequest.builder().setRequestedScopes(scopes)
 if(address!=null)builder.setAccount(android.accounts.Account(address,"com.google"))
 return builder.build()
}
internal class NeedsConsent:Exception()
internal class GoogleMail(private val bearer:String){
 companion object{
  fun authorized(ctx:Context,addr:String):GoogleMail{
   val result=Tasks.await(Identity.getAuthorizationClient(ctx).authorize(googleRequest(addr)),30,java.util.concurrent.TimeUnit.SECONDS)
   if(result.hasResolution())throw NeedsConsent()
   return GoogleMail(result.accessToken?:throw NeedsConsent())
  }
 }
 private fun get(path:String, maxBytes:Int = 4 * 1024 * 1024):JSONObject{
  val c=URL("https://gmail.googleapis.com/gmail/v1/users/me/$path").openConnection() as HttpsURLConnection
  try{
   c.instanceFollowRedirects=false;c.useCaches=false;c.connectTimeout=12000;c.readTimeout=20000
   c.setRequestProperty("Authorization","Bearer $bearer")
   if(c.responseCode in listOf(401,403))throw NeedsConsent()
   check(c.responseCode==200)
   if (c.contentLengthLong > maxBytes) throw FileLimit()
   val json=c.inputStream.use { it.readCapped(maxBytes) }
   return JSONObject(String(json, Charsets.UTF_8))
  }finally{c.disconnect()}
 }
 fun address()=get("profile").getString("emailAddress").also{require(it.contains('@'))}
 private fun body(p:JSONObject,gid:String,depth:Int=0,root:JSONObject=p):MailBody?{
  if(depth>8 || p.isFilePart())return null
  val parts=p.optJSONArray("parts")
  if(parts!=null)return preferHtml(minOf(parts.length(),80),p.optString("mimeType").equals("multipart/alternative",true)){body(parts.getJSONObject(it),gid,depth+1,root)}
  val mime=p.optString("mimeType");if(mime!="text/plain"&&mime!="text/html")return null
  val data=p.optJSONObject("body")?.optString("data")?:return null
  if(data.isBlank()||data.length>900000)return null
  val text=String(Base64.decode(data,Base64.URL_SAFE),Charsets.UTF_8)
  return parseBody(text,mime=="text/html"){cid->inlinePart(root,cid,gid)}
 }
 private fun read(id:String):MailBody? {
  // A small text body can belong to a large message. Limit the actual response instead
  // of refusing to open messages based on the combined size of all attachments.
  return try { body(get("messages/${Uri.encode(id)}?format=full&fields=payload").getJSONObject("payload"),id) }
  catch (_: FileLimit) { null }
 }
 internal fun listFiles(gid:String,source:String):List<RemoteFile> {
  val fields=Uri.encode(attachmentFields())
  val part=get("messages/${Uri.encode(gid)}?format=full&fields=$fields",2*1024*1024).getJSONObject("payload")
  return googleFiles(part,source)
 }
 internal fun fileBytes(gid:String,source:String,file:RemoteFile,max:Int):ByteArray {
  if(file.source!=source) throw FileUnavailable()
  if(file.size>max) throw FileLimit()
  val maxJson=4*((max+2)/3)+256*1024
  val path="messages/${Uri.encode(gid)}"
  val data=if(file.partId.isNotBlank()) {
   get("$path/attachments/${Uri.encode(file.partId)}?fields=data,size",maxJson)
  } else {
   val root=get("$path?format=full&fields=payload",maxJson).getJSONObject("payload")
   inlineGoogleFile(root,source,file)
  }
  return decodeGoogleFile(data,file.size,max)
 }
 fun sync(cache:Cache,addr:String,limit:Int,older:Boolean,eager:Boolean,one:Long,mark:Boolean):Int{
  if(!address().equals(addr,true))throw NeedsConsent()
  val meta=cache.info();require(meta.optString("user",addr)==addr && !meta.has("key"))
  val ids=meta.optJSONObject("ids")?:JSONObject();val old=cache.list().associateBy{it.uid}
  if(one>0){val x=old.getValue(one);val s=read(ids.getString(one.toString()))?:return 1;cache.save(x.copy(body=s.plain,html=s.html,unread=x.unread&&!mark));return 0}
  val next=if(older)"&pageToken="+Uri.encode(meta.getString("next")) else ""
  val page=get("messages?labelIds=INBOX&maxResults=$limit$next")
  val refs=page.optJSONArray("messages")?:org.json.JSONArray()
  val reverse=ids.keys().asSequence().associate{ids.getString(it) to it.toLong()}
  var counter=meta.optLong("seq");var skipped=0
  val rows=(0 until refs.length()).map{i->
   val gid=refs.getJSONObject(i).getString("id")
   val uid=reverse[gid]?: (++counter).also{require(it<=0xffffffffL);ids.put(it.toString(),gid)}
   val prior=old[uid];val msg=get("messages/${Uri.encode(gid)}?format=metadata&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Reply-To&metadataHeaders=Message-ID")
   val headers=msg.optJSONObject("payload")?.optJSONArray("headers")?:org.json.JSONArray()
   val h=(0 until headers.length()).map{headers.getJSONObject(it)}.associate{it.optString("name").lowercase() to it.optString("value")}
   val labels=msg.optJSONArray("labelIds")?:org.json.JSONArray();val flags=(0 until labels.length()).map{labels.getString(it)}
   val text=prior?.cached()?:if(eager)read(gid).also{if(it==null)skipped++} else null
   Letter(uid,h["from"]?:"未知发件人",h["subject"]?:"无主题",msg.optLong("internalDate"),prior?.unread?:("UNREAD" in flags),prior?.star?:("STARRED" in flags),text?.plain,html=text?.html,replyTo=h["reply-to"].orEmpty(),messageId=h["message-id"].orEmpty())
  }
  if(!older)meta.put("last",System.currentTimeMillis())
  if(older||!meta.has("next")||!meta.optBoolean("paged"))meta.put("next",page.optString("nextPageToken")).put("more",page.has("nextPageToken"))
  if(older)meta.put("paged",true)
  cache.commit(meta.put("user",addr).put("oauth",true).put("seq",counter).put("ids",ids),rows,false);return skipped
 }
 private fun inlinePart(p:JSONObject,cid:String,gid:String,depth:Int=0):String?{
  if(depth>8||cid.isBlank())return null
  val parts=p.optJSONArray("parts")
  if(parts!=null)for(i in 0 until minOf(80,parts.length()))inlinePart(parts.getJSONObject(i),cid,gid,depth+1)?.let{return it}
  if(!p.optString("mimeType").startsWith("image/"))return null
  val h=p.optJSONArray("headers")?:return null
  if((0 until h.length()).none{val x=h.getJSONObject(it);x.optString("name").equals("Content-ID",true)&&x.optString("value").trim().trim('<','>')==cid})return null
  val b=p.getJSONObject("body");val size=b.optLong("size",-1);if(size !in 1L..380000L)return null
  val data=if(b.has("attachmentId"))get("messages/${Uri.encode(gid)}/attachments/${Uri.encode(b.getString("attachmentId"))}",540000) else b
  return raster(decodeGoogleFile(data,size,380000))
 }
}
