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

@Composable internal fun HtmlReader(html:String,size:Int,fallback:()->Unit){
 val height=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
 val app=LocalContext.current.applicationContext
 val policy=remember(html){app.getSharedPreferences("sample",0).getInt("remoteImages",2)}
 var remote by remember(html){mutableStateOf(policy==2 || (policy==1 && runCatching{val cm=requireNotNull(app.getSystemService(android.net.ConnectivityManager::class.java));cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)==true}.getOrDefault(false)))}
 var loading by remember(html){mutableStateOf(true)}
 val result by key(html){produceState<RenderedMail?>(null,html,remote){
  loading=true
  try{
   value=pictures(html,false)
   if(remote && (value?.missing?:0)>0)value=pictures(html,true)
  }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){if(value==null)fallback()}finally{loading=false}
 }}
 if(policy!=3 && html.contains("data-sx=\"https",true) && !remote)Action("加载本封图片"){remote=true}
 if(loading && result==null)T("正在排版…",13)
 val rendered=result?:return
 val content=rendered.content
 BoxWithConstraints(Modifier.fillMaxWidth()) {
 val layout=artworkStyle(rendered.designWidth,maxWidth.value)
 val container=if(layout.isEmpty())"sx-flow" else "sx-art"
 key(content,size,layout){
 val context = LocalContext.current
 var pendingLink by remember { mutableStateOf<Uri?>(null) }
 pendingLink?.let { link ->
  Confirm("在浏览器打开外部链接？", link.toString(), "打开", { pendingLink = null }) {
   pendingLink = null
   runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE)) }
  }
 }
 var webHeight by remember{mutableIntStateOf(180)}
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
     view.postDelayed({if(view.isAttachedToWindow){if(view.contentHeight>0){webHeight=(view.contentHeight+2).coerceIn(80,height*8);ready=true}}},300L)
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
   val page="""<!doctype html><meta charset=utf-8><meta http-equiv="Content-Security-Policy" content="default-src 'none';img-src data:;style-src 'unsafe-inline';base-uri 'none';form-action 'none'"><meta name="viewport" content="width=device-width,initial-scale=1"><style>${mobileStyle(size)}</style><body><div id="$container" style="position:relative;isolation:isolate;${layout}">${content}</div></body>"""
   loadDataWithBaseURL("https://mail.invalid/",page,"text/html","UTF-8",null)
  }
 },onRelease={it.destroy()},update={})}
 }
}

private fun mobileStyle(size:Int)="""
html{font-size:${size}px;-webkit-text-size-adjust:100%}
body{margin:0;color:#202124;background:white;overflow-wrap:anywhere;font:1rem/1.55 sans-serif}
img{max-width:100%;height:auto;vertical-align:middle}img:not([src]){display:none}table,div,section{max-width:100%}td{overflow-wrap:anywhere}
table:not([cellspacing]){border-spacing:0}table:not([cellpadding])>tbody>tr>td{padding:0}pre{white-space:pre-wrap}
h1,h2,h3{line-height:1.35;text-wrap:balance}
a{color:#0868cb}
a[style*='padding' i],a[style*='background' i],a[style*='border-radius' i],a:has(>span[style*='padding' i]){display:inline-block!important;vertical-align:middle;white-space:normal}
a>span[style*='padding' i]{display:inline-block!important}
$FLOW_STYLE
"""
