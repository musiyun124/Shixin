package app.shixin.mail
import android.webkit.*
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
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
 LaunchedEffect(baseContent,googlePlan,googleResult){
  val gen=renderGeneration.start()
  val next=if(googlePlan==null) baseContent else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default){
   googleTranslatedHtml(baseContent,googlePlan,googleResult)
  }
  if(renderGeneration.isCurrent(gen))shownContent=next
 }
 val content=shownContent
 BoxWithConstraints(Modifier.fillMaxWidth()) {
 val designWidth=rendered.designWidth
 val viewport=if(designWidth!=null && designWidth>maxWidth.value) "width=$designWidth" else "width=device-width,initial-scale=1"
 val page=remember(content,size,viewport){WebPage("""<!doctype html><meta charset=utf-8><meta http-equiv="Content-Security-Policy" content="default-src 'none';img-src data:;style-src 'unsafe-inline';base-uri 'none';form-action 'none'"><meta name="viewport" content="$viewport"><style>${mobileStyle(size)}</style><body>$content</body>""")}
 key(baseContent,size,viewport){
 val context = LocalContext.current
 var pendingLink by remember { mutableStateOf<Uri?>(null) }
 pendingLink?.let { link ->
  Confirm("在浏览器打开外部链接？", link.toString(), "打开", { pendingLink = null }) {
   pendingLink = null
   runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE)) }
  }
 }
 var webHeight by remember{mutableIntStateOf(height)}
 var ready by remember{mutableStateOf(false)}
 val failure by rememberUpdatedState(fallback)
 LaunchedEffect(Unit){kotlinx.coroutines.delay(12000);if(!ready)failure()}
 AndroidView(modifier=Modifier.fillMaxWidth().height(webHeight.dp),factory={ctx->
  WebView(ctx).apply{
   settings.apply{
    javaScriptEnabled=false;allowFileAccess=false;allowContentAccess=false;domStorageEnabled=false
    blockNetworkLoads=true;blockNetworkImage=true;loadsImagesAutomatically=true;cacheMode=WebSettings.LOAD_NO_CACHE
    setSupportZoom(true);builtInZoomControls=true;displayZoomControls=false
   }
   webViewClient=object:WebViewClient(){
    override fun onPageFinished(view:WebView,url:String){
     fun measure(){
      if(view.isAttachedToWindow && view.contentHeight>0){
       webHeight=(view.contentHeight+2).coerceIn(80,height*8);ready=true
      }
     }
     view.postDelayed({measure()},300L)
     view.postDelayed({measure()},1000L)
    }
    override fun onReceivedError(view:WebView,r:WebResourceRequest,error:WebResourceError){if(r.isForMainFrame)failure()}
    override fun shouldOverrideUrlLoading(view:WebView,r:WebResourceRequest):Boolean{
     val u=r.url
     if(r.isForMainFrame && u.toString()=="about:blank")return false
     if(r.hasGesture()&&r.isForMainFrame&&u.scheme in listOf("https","http")&&!u.host.isNullOrBlank()&&u.userInfo==null){
      if (pendingLink == null) pendingLink = u
     };return true
    }
   }
   tag=page
   loadDataWithBaseURL("https://mail.invalid/",page.html,"text/html","UTF-8",null)
  }
 },onRelease={it.destroy()},update={view->
  if(view.tag!==page){
   view.tag=page
   view.loadDataWithBaseURL("https://mail.invalid/",page.html,"text/html","UTF-8",null)
  }
 })}
 }
}

private class WebPage(val html:String)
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
