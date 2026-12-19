package app.shixin.mail
import android.content.Context
import android.webkit.*
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable internal fun HtmlReader(
    html:String,size:Int,owner:String,vault:LocalVault,
    googlePlan:GooglePlan?=null,googleResult:GoogleResult?=null,
    fallback:()->Unit
){
 val height=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
 val app=LocalContext.current.applicationContext
 val policy=remember(html){app.getSharedPreferences("sample",0).getInt("remoteImages",2)}
 var remote by remember(html){mutableStateOf(policy==2 || (policy==1 && runCatching{val cm=requireNotNull(app.getSystemService(android.net.ConnectivityManager::class.java));cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)==true}.getOrDefault(false)))}
 var loading by remember(html){mutableStateOf(true)}
 val result by key(html){produceState<RenderedMail?>(null,html,remote,owner,vault){
  loading=true
  try{
   val cacheKey=renderCacheKey(html,remote)
   val cached=runCatching{vault.read(owner,LocalVault.RENDER,cacheKey)}.getOrNull()
   val hit=if(cached==null)null else runCatching{decodeRender(cached)}.getOrNull()
   if(hit!=null){ value=hit }
   else{
    val fresh=pictures(html,remote)
    value=fresh
    if(fresh.content.length<=3_500_000)runCatching{
     vault.write(owner,LocalVault.RENDER,cacheKey,encodeRender(fresh),4_000_000)
    }
   }
  }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){if(value==null)fallback()}finally{loading=false}
 }}
 if(policy!=3 && html.contains("data-sx=\"https",true) && !remote)Action("加载本封图片"){remote=true}
 if(loading && result==null)T("正在排版…",13)
 val rendered=result?:return
 val baseContent=rendered.content
 var shownContent by remember(baseContent){mutableStateOf(baseContent)}
 val renderGeneration=remember(baseContent){GoogleRequestGeneration()}
 val latestResult by rememberUpdatedState(googleResult)
 LaunchedEffect(baseContent,googlePlan){
  val gen=renderGeneration.start()
  val plan=googlePlan
  if(plan==null){shownContent=baseContent;return@LaunchedEffect}
  var lastUpdate=0L
  snapshotFlow{latestResult}.conflate().collect{
   val terminal=googleResultTerminal(it)
   val wait=readerRefreshDelay(lastUpdate,SystemClock.uptimeMillis(),terminal)
   if(wait>0)delay(wait)
   val current=latestResult
   val next=withContext(Dispatchers.Default){googleTranslatedHtml(baseContent,plan,current)}
   if(renderGeneration.isCurrent(gen)){
    shownContent=next
    lastUpdate=SystemClock.uptimeMillis()
   }
  }
 }
 val content=shownContent
 BoxWithConstraints(Modifier.fillMaxWidth()) {
 val designWidth=rendered.designWidth
 val viewport=if(designWidth!=null && designWidth>maxWidth.value) "width=$designWidth" else "width=device-width,initial-scale=1"
 val page=remember(content,size,viewport){WebPage(mailHtml(content,size,viewport))}
 key(baseContent,size,viewport){
 val context = LocalContext.current
 var pendingLink by remember { mutableStateOf<Uri?>(null) }
 pendingLink?.let { link ->
  Confirm("在浏览器打开外部链接？", link.toString(), "打开", { pendingLink = null }) {
   pendingLink = null
   runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE)) }
  }
 }
 val failure by rememberUpdatedState(fallback)
 val layers=remember{ReaderLayers(page)}
 LaunchedEffect(page){layers.show(page)}
 Box(Modifier.fillMaxWidth().heightIn(min=80.dp,max=(height*8).dp)){
  layers.items.forEach { layer ->
   key(layer.id){
    LaunchedEffect(layer.id){
     delay(12000)
     if(!layer.ready && layers.items.contains(layer))failure()
    }
    LaunchedEffect(layer.ready){
     if(layer.ready){
      if(layer.alpha.value<1f)layer.alpha.animateTo(1f,tween(READER_CROSSFADE_MS))
      layers.onVisible(layer)
     }
    }
    AndroidView(modifier=Modifier.fillMaxWidth().graphicsLayer{alpha=layer.alpha.value},factory={ctx->
     mailWebView(ctx,layer,onReady={layer.ready=true},onError={failure()},onLink={u->if(pendingLink==null)pendingLink=u})
    },onRelease={it.destroy()},update={view->
     if(view.tag!=layer.page){
      view.tag=layer.page
      view.loadDataWithBaseURL("https://mail.invalid/",layer.page.html,"text/html","UTF-8",null)
     }
    })
   }
  }
 }
 }
 }
}

private data class WebPage(val html:String)

private class ReaderLayer(val id:Long,val page:WebPage,initialAlpha:Float){
 var ready by mutableStateOf(false)
 val alpha=Animatable(initialAlpha)
}

/** Keeps the last visible WebView while a new page loads, then fades the new one in. */
private class ReaderLayers(initial:WebPage){
 private var nextId=1L
 val items=mutableStateListOf(ReaderLayer(nextId++,initial,1f))
 fun show(page:WebPage){
  val existing=items.indexOfFirst{it.page==page}
  if(existing>=0){
   while(items.size>existing+1)items.removeAt(items.lastIndex)
   return
  }
  while(items.size>1 && !items.last().ready && items.last().alpha.value==0f)items.removeAt(items.lastIndex)
  items+=ReaderLayer(nextId++,page,0f)
 }
 fun onVisible(layer:ReaderLayer){
  val index=items.indexOf(layer)
  if(index<=0)return
  for(i in index-1 downTo 0)items.removeAt(i)
 }
}

private fun mailHtml(content:String,size:Int,viewport:String)="""<!doctype html><meta charset=utf-8><meta http-equiv="Content-Security-Policy" content="default-src 'none';img-src data:;style-src 'unsafe-inline';base-uri 'none';form-action 'none'"><meta name="viewport" content="$viewport"><style>${mobileStyle(size)}</style><body>$content</body>"""

private fun mailWebView(
 ctx:Context,layer:ReaderLayer,onReady:()->Unit,onError:()->Unit,onLink:(Uri)->Unit
):WebView=WebView(ctx).apply{
 layoutParams=ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT)
 setBackgroundColor(android.graphics.Color.WHITE)
 settings.apply{
  javaScriptEnabled=false;allowFileAccess=false;allowContentAccess=false;domStorageEnabled=false
  blockNetworkLoads=true;blockNetworkImage=true;loadsImagesAutomatically=true;cacheMode=WebSettings.LOAD_NO_CACHE
  setSupportZoom(true);builtInZoomControls=true;displayZoomControls=false
 }
 webViewClient=object:WebViewClient(){
  override fun onPageFinished(view:WebView,url:String){onReady()}
  override fun onReceivedError(view:WebView,r:WebResourceRequest,error:WebResourceError){if(r.isForMainFrame)onError()}
  override fun shouldOverrideUrlLoading(view:WebView,r:WebResourceRequest):Boolean{
   val u=r.url
   if(r.isForMainFrame && u.toString()=="about:blank")return false
   if(r.hasGesture()&&r.isForMainFrame&&u.scheme in listOf("https","http")&&!u.host.isNullOrBlank()&&u.userInfo==null)onLink(u)
   return true
  }
 }
 tag=layer.page
 loadDataWithBaseURL("https://mail.invalid/",layer.page.html,"text/html","UTF-8",null)
}

private fun renderCacheKey(html:String,remote:Boolean) = fingerprint("sx-render-v1",html,if(remote)"remote" else "local")
private fun encodeRender(r:RenderedMail)=JSONObject().put("c",r.content).put("m",r.missing).put("w",r.designWidth?:JSONObject.NULL).toString()
private fun decodeRender(raw:String):RenderedMail{
 val o=JSONObject(raw)
 val w=if(o.isNull("w"))null else o.getInt("w")
 return RenderedMail(o.getString("c"),o.optInt("m"),w)
}

private fun mobileStyle(size:Int)="""
html{font-size:${size}px;-webkit-text-size-adjust:100%}
body{margin:0;color:#202124;background:white;overflow-wrap:anywhere;font:1rem/1.55 sans-serif}
img{max-width:100%;height:auto;vertical-align:middle}img:not([src]){display:none}
table{max-width:100%!important}
td,th{overflow-wrap:anywhere}
pre{white-space:pre-wrap}
a{color:#0868cb}
"""
