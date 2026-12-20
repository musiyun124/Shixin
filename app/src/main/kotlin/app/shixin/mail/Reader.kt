package app.shixin.mail
import android.content.Context
import android.webkit.*
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

@Composable internal fun HtmlReader(
    html:String,size:Int,owner:String,vault:LocalVault,
    googlePlan:GooglePlan?=null,googleResult:GoogleResult?=null,
    aiPlan:TextPlan?=null,aiValues:List<String>?=null,aiComplete:Boolean=false,aiFailed:Boolean=false,
    fallbackContent:String?=null,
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
 val rendered=result
 if(rendered==null){
  if(!loading && fallbackContent!=null){
   Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
    if(fallbackContent.isBlank())T("排版加载失败",13,c=colors.onSurfaceVariant,lines=2)
    else{
     T("排版加载失败，已显示纯文本",13,c=colors.onSurfaceVariant,lines=2)
     androidx.compose.foundation.text.selection.SelectionContainer{T(fallbackContent,size,lines=Int.MAX_VALUE)}
    }
   }
  }
  return
 }
 val baseContent=rendered.content
 var shownContent by remember(baseContent){mutableStateOf(baseContent)}
 val renderGeneration=remember(baseContent){GoogleRequestGeneration()}
 BoxWithConstraints(Modifier.fillMaxWidth()) {
 val designWidth=rendered.designWidth
 val viewport=if(designWidth!=null && designWidth>maxWidth.value) "width=$designWidth" else "width=device-width,initial-scale=1"
 var retryTick by remember(baseContent,size,viewport){mutableIntStateOf(0)}
 key(baseContent,size,viewport,retryTick){
  val content=shownContent
  var reloadTick by remember{mutableIntStateOf(0)}
  val page=remember(content,size,viewport,reloadTick){WebPage(mailHtml(content,size,viewport,googleIncrementalNonce()))}
  val isBase=content==baseContent
  val context = LocalContext.current
  var pendingLink by remember { mutableStateOf<Uri?>(null) }
  pendingLink?.let { link ->
   Confirm("在浏览器打开外部链接？", link.toString(), "打开", { pendingLink = null }) {
    pendingLink = null
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE)) }
   }
  }
  val failure by rememberUpdatedState(fallback)
  val layers=remember{ReaderLayers(page,isBase)}
  LaunchedEffect(page,isBase){layers.show(page,isBase)}
  val latestResult by rememberUpdatedState(googleResult)
  val latestAiValues by rememberUpdatedState(aiValues)
  val latestAiTerminal by rememberUpdatedState(aiComplete || aiFailed)
  val incremental=remember{ReaderIncrementalState()}
  val revision=remember{AtomicLong(0)}
  var layoutTick by remember{mutableIntStateOf(0)}
  var incrementalFailed by remember{mutableStateOf(!isBase)}
  val maxHeightDp=height*8
  var failed by remember{mutableStateOf(false)}
  LaunchedEffect(page){failed=false}
  val failLayer:(ReaderLayer)->Unit={ layer->
   layers.discard(layer)
   failure()
   if(layers.items.none{it.visible && it.ready})failed=true
  }
  val requestMeasure:(WebView,Long,Boolean)->Unit={ view,delayMs,emptyCheck->
   val task=Runnable{
    val layer=layers.items.lastOrNull{it.webView===view}
    if(layer!=null)measureWebViewContentHeight(view,maxHeightDp){dp,empty->
     if(layer.webView===view && layers.items.contains(layer)){
      if(empty){
       if(emptyCheck && layer.measuredHeightDp<=0)failLayer(layer)
      }else if(dp>0){
       if(layer.measuredHeightDp!=dp)layer.measuredHeightDp=dp
       layoutTick++
       view.requestLayout()
       view.invalidate()
      }else if(emptyCheck && layer.measuredHeightDp<=0){
       failLayer(layer)
      }
     }
    }
   }
   if(delayMs>0L)view.postDelayed(task,delayMs) else view.post(task)
  }
  LaunchedEffect(googlePlan,aiPlan){
   val gen=renderGeneration.start()
   val gPlan=googlePlan
   val aPlan=aiPlan
   if(gPlan==null && aPlan==null){
    if(readerContentChanged(shownContent,baseContent)){
     shownContent=baseContent
     incremental.applied=false
     incremental.touched=false
    }else if(incremental.touched){
     val view=layers.baseWebView()
     if(view==null){
      incremental.applied=false
      incremental.touched=false
     }else{
      val rev=revision.incrementAndGet().toInt()
      if(applyIncrementalScript(view,googleIncrementalResetScript(rev),2_000L)){
       incremental.applied=false
       incremental.touched=false
       view.requestLayout();view.invalidate();layoutTick++
       requestMeasure(view,0L,false)
       requestMeasure(view,120L,false)
      }else{
       incremental.applied=false
       incremental.touched=false
       reloadTick++
      }
     }
    }
    incrementalFailed=false
    return@LaunchedEffect
   }
   if(gPlan!=null){
    val supported=googleIncrementalEdits(gPlan,null)!=null
    var fallbackMode=incrementalFailed || !supported
    if(fallbackMode)incrementalFailed=true
    snapshotFlow{latestResult}.conflate().collect{
     val current=latestResult
     if(!renderGeneration.isCurrent(gen))return@collect
     if(!fallbackMode && readerIncrementalCommit(gPlan,current)){
      val edits=withContext(Dispatchers.Default){googleIncrementalEdits(gPlan,current)}
      if(!renderGeneration.isCurrent(gen) || !readerResultCurrent(current,latestResult))return@collect
      if(edits==null){
       fallbackMode=true
       incrementalFailed=true
      }else{
       val view=withTimeoutOrNull(8_000L){layers.awaitBaseWebView()}
       if(!renderGeneration.isCurrent(gen) || !readerResultCurrent(current,latestResult))return@collect
       if(view==null){
        fallbackMode=true
        incrementalFailed=true
       }else{
        val rev=revision.incrementAndGet().toInt()
        val payload=withContext(Dispatchers.Default){googleIncrementalPayload(edits,rev)}
        if(edits.edits.isNotEmpty())incremental.touched=true
        val ok=applyIncrementalScript(view,googleIncrementalApplyScript(payload),4_000L)
        if(!renderGeneration.isCurrent(gen))return@collect
        if(ok){
         incremental.applied=edits.edits.isNotEmpty()
         if(!incremental.applied)incremental.touched=false
         view.requestLayout();view.invalidate();layoutTick++
       requestMeasure(view,0L,false)
       requestMeasure(view,120L,false)
         return@collect
        }
        fallbackMode=true
        incrementalFailed=true
       }
      }
     }
     if(!readerTranslationCommit(gPlan,current))return@collect
     if(!renderGeneration.isCurrent(gen) || !readerResultCurrent(current,latestResult))return@collect
     val next=withContext(Dispatchers.Default){googleTranslatedHtml(baseContent,gPlan,current)}
     if(renderGeneration.isCurrent(gen) && readerResultCurrent(current,latestResult) && readerContentChanged(shownContent,next)){
      shownContent=next
      incremental.applied=false
      incremental.touched=false
     }
    }
    return@LaunchedEffect
   }
   val plan=aPlan?:return@LaunchedEffect
   val supported=aiIncrementalEdits(plan,plan.originals)!=null
   var fallbackMode=incrementalFailed || !supported
   if(fallbackMode)incrementalFailed=true
   snapshotFlow{latestAiValues to latestAiTerminal}.conflate().collect{
    val currentValues=latestAiValues ?: plan.originals
    val terminal=latestAiTerminal
    if(!renderGeneration.isCurrent(gen))return@collect
    if(!fallbackMode){
     val edits=withContext(Dispatchers.Default){aiIncrementalEdits(plan,currentValues)}
     if(!renderGeneration.isCurrent(gen) || currentValues!=latestAiValues)return@collect
     if(edits==null){
      fallbackMode=true
      incrementalFailed=true
     }else if(edits.edits.isEmpty() && !incremental.touched){
      incremental.applied=false
     }else{
      val view=withTimeoutOrNull(8_000L){layers.awaitBaseWebView()}
      if(!renderGeneration.isCurrent(gen) || currentValues!=latestAiValues)return@collect
      if(view==null){
       fallbackMode=true
       incrementalFailed=true
      }else{
       val rev=revision.incrementAndGet().toInt()
       val payload=withContext(Dispatchers.Default){googleIncrementalPayload(edits,rev)}
       if(edits.edits.isNotEmpty())incremental.touched=true
       val ok=applyIncrementalScript(view,googleIncrementalApplyScript(payload),4_000L)
       if(!renderGeneration.isCurrent(gen))return@collect
       if(ok){
        incremental.applied=edits.edits.isNotEmpty()
        if(!incremental.applied)incremental.touched=false
        view.requestLayout();view.invalidate();layoutTick++
       requestMeasure(view,0L,false)
       requestMeasure(view,120L,false)
        return@collect
       }
       fallbackMode=true
       incrementalFailed=true
      }
     }
    }
    if(!terminal)return@collect
    if(!renderGeneration.isCurrent(gen) || currentValues!=latestAiValues)return@collect
    val next=withContext(Dispatchers.Default){aiTranslatedHtml(baseContent,plan,currentValues)}
    if(renderGeneration.isCurrent(gen) && currentValues==latestAiValues && readerContentChanged(shownContent,next)){
     shownContent=next
     incremental.applied=false
     incremental.touched=false
    }
   }
  }
  val visibility=layers.items.map{it.visible}
  val measuredHeights=layers.items.map{it.measuredHeightDp}
  val measureKey=layoutTick
  if(failed){
   Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
    if(fallbackContent.isNullOrBlank())T("排版加载失败",13,c=colors.onSurfaceVariant,lines=2)
    else{
     T("排版加载失败，已显示纯文本",13,c=colors.onSurfaceVariant,lines=2)
     androidx.compose.foundation.text.selection.SelectionContainer{T(fallbackContent,size,lines=Int.MAX_VALUE)}
    }
    Action("重试排版"){retryTick++}
   }
  }else{
  Layout(
   content={
    layers.items.forEach { layer ->
     key(layer.id){
      LaunchedEffect(layer.id){
       delay(12000)
       if(layers.items.contains(layer) && (!layer.ready || layer.measuredHeightDp<=0))failLayer(layer)
      }
      AndroidView(modifier=Modifier.fillMaxWidth()
         .then(if(layer.measuredHeightDp>0)Modifier.height(layer.measuredHeightDp.dp) else Modifier)
         .zIndex(if(layer.visible)1f else 0f),factory={ctx->
       mailWebView(ctx,layer,
        onReady={layers.onReady(layer)},
        onError={failLayer(layer)},
        onLink={u->if(pendingLink==null)pendingLink=u},
        onMeasure={view,delayMs,emptyCheck->requestMeasure(view,delayMs,emptyCheck)})
      },onRelease={view->
       if(layer.webView===view)layer.webView=null
       view.destroy()
      },update={view->
       if(view.tag!=layer.page){
        view.tag=layer.page
        view.loadDataWithBaseURL("https://mail.invalid/",layer.page.html,"text/html","UTF-8",null)
       }
      })
     }
    }
   },
   modifier=Modifier.fillMaxWidth().heightIn(min=80.dp,max=(height*8).dp).clipToBounds()
  ){measurables,constraints->
   // measureKey forces a remeasure after in-place DOM edits change the WebView content height.
   val tick=measureKey
   val childConstraints=constraints.copy(minHeight=0)
   val placeables=measurables.map{it.measure(childConstraints)}
   val visibleIndices=placeables.indices.filter{visibility.getOrElse(it){true} && tick>=0}
   val visibleHeights=visibleIndices.map{index->
    val explicit=measuredHeights.getOrElse(index){0}
    val explicitPx=if(explicit>0)explicit.dp.roundToPx() else 0
    val placeablePx=placeables[index].height
    when{
     explicitPx>0 && placeablePx>0->maxOf(explicitPx,placeablePx)
     explicitPx>0->explicitPx
     else->placeablePx
    }
   }
   val targetHeight=(visibleHeights.maxOrNull() ?: placeables.maxOfOrNull{it.height} ?: 0)
       .coerceIn(constraints.minHeight,constraints.maxHeight)
   layout(constraints.maxWidth,targetHeight){
    placeables.forEach{it.placeRelative(0,0)}
   }
  }
  }
 }
 }
}

private data class WebPage(val html:String)

private class ReaderLayer(val id:Long,val page:WebPage,visible:Boolean,val base:Boolean){
 var visible by mutableStateOf(visible)
 var ready by mutableStateOf(false)
 var scriptReady by mutableStateOf(false)
 var webView:WebView?=null
 var measuredHeightDp by mutableIntStateOf(0)
}

private class ReaderIncrementalState{
 var applied:Boolean=false
 var touched:Boolean=false
}

/**
 * Keeps the current opaque WebView on top while a new page loads behind it, clipped to the
 * current height. Once the pending page has committed and drawn, the old layer is removed in
 * one hard cut so no white cross-fade can flash the reader.
 */
private class ReaderLayers(initial:WebPage, initialBase:Boolean){
 private var nextId=1L
 val items=mutableStateListOf(ReaderLayer(nextId++,initial,visible=true,base=initialBase))
 fun show(page:WebPage,base:Boolean){
  val visible=items.lastOrNull{it.visible}
  if(visible?.page==page && visible.base==base){
   items.removeAll{it!==visible}
   return
  }
  val pending=items.lastOrNull{!it.visible}
  if(pending?.page==page && pending.base==base)return
  items.removeAll{!it.visible}
  items+=ReaderLayer(nextId++,page,visible=false,base=base)
 }
 fun discard(layer:ReaderLayer){
  items.remove(layer)
  if(items.none{it.visible}){
   val ready=items.lastOrNull{it.ready}
   if(ready!=null){
    ready.visible=true
    items.removeAll{it!==ready}
   }
  }
 }
 fun onReady(layer:ReaderLayer){
  if(!items.contains(layer) || layer.ready)return
  layer.ready=true
  // Only the newest requested layer may take over; older hidden layers are discarded once it
  // switches so a ready layer can never be stranded invisible behind a pending one.
  if(items.lastOrNull()!==layer)return
  val previous=items.lastOrNull{it.visible && it!==layer}
  val scroll=previous?.webView?.scrollY ?: 0
  layer.webView?.let{view->if(scroll>0)view.scrollY=scroll}
  layer.visible=true
  items.removeAll{it!==layer}
 }
 fun baseWebView():WebView?=
  items.lastOrNull{it.base && it.visible && it.scriptReady && it.webView!=null}?.webView
   ?: items.lastOrNull{it.base && it.scriptReady && it.webView!=null}?.webView
 suspend fun awaitBaseWebView():WebView?=
  snapshotFlow{baseWebView()}.filterNotNull().first()
}

private enum class IncrementalScriptResult{OK,WAIT,FAIL}

private suspend fun WebView.evaluateIncrementalScript(script:String):IncrementalScriptResult{
 val raw=withTimeoutOrNull(3_000L){
  suspendCancellableCoroutine<String?>{cont->
   try{
    evaluateJavascript(script){value->if(cont.isActive)cont.resume(value)}
   }catch(_:Exception){
    if(cont.isActive)cont.resume(null)
   }
  }
 }
 return when(raw?.trim('"')){
  "ok","stale"->IncrementalScriptResult.OK
  "wait"->IncrementalScriptResult.WAIT
  else->IncrementalScriptResult.FAIL
 }
}

private suspend fun applyIncrementalScript(view:WebView,script:String,waitMs:Long):Boolean{
 val deadline=System.nanoTime()+waitMs*1_000_000L
 while(true){
  when(view.evaluateIncrementalScript(script)){
   IncrementalScriptResult.OK->return true
   IncrementalScriptResult.FAIL->return false
   IncrementalScriptResult.WAIT->{
    if(System.nanoTime()>=deadline)return false
    delay(40)
   }
  }
 }
}

private fun mailHtml(content:String,size:Int,viewport:String,nonce:String)="""<!doctype html><meta charset=utf-8><meta http-equiv="Content-Security-Policy" content="${googleIncrementalCsp(nonce)}"><meta name="viewport" content="$viewport"><style>${mobileStyle(size)}</style>${googleIncrementalHelperTag(nonce)}<body>$content</body>"""

private fun mailWebView(
 ctx:Context,layer:ReaderLayer,onReady:()->Unit,onError:()->Unit,onLink:(Uri)->Unit,
 onMeasure:(WebView,Long,Boolean)->Unit
):WebView=WebView(ctx).apply{
 layoutParams=ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT)
 setBackgroundColor(android.graphics.Color.WHITE)
 settings.apply{
  // JavaScript stays limited to our nonce helper script by the page CSP; mail markup is sanitized.
  javaScriptEnabled=true;allowFileAccess=false;allowContentAccess=false;domStorageEnabled=false
  blockNetworkLoads=true;blockNetworkImage=true;loadsImagesAutomatically=true;cacheMode=WebSettings.LOAD_NO_CACHE
  setSupportZoom(true);builtInZoomControls=true;displayZoomControls=false
 }
 webViewClient=object:WebViewClient(){
  private var readyPosted=false
  private fun postReady(view:WebView){
   if(readyPosted)return
   readyPosted=true
   // Wait for commit plus two drawn frames before revealing the layer.
   view.postOnAnimation{view.postOnAnimation{
    onReady()
    onMeasure(view,0L,false)
    onMeasure(view,120L,false)
   }}
  }
  override fun onPageCommitVisible(view:WebView,url:String){
   layer.scriptReady=true
   // Measure early if the DOM is already available, but do not mark ready before finish.
   onMeasure(view,0L,false)
   onMeasure(view,120L,false)
  }
  override fun onPageFinished(view:WebView,url:String){
   layer.scriptReady=true
   postReady(view)
   onMeasure(view,0L,false)
   onMeasure(view,160L,false)
   onMeasure(view,600L,true)
  }
  override fun onReceivedError(view:WebView,r:WebResourceRequest,error:WebResourceError){if(r.isForMainFrame)onError()}
  override fun shouldOverrideUrlLoading(view:WebView,r:WebResourceRequest):Boolean{
   val u=r.url
   if(r.isForMainFrame && u.toString()=="about:blank")return false
   if(r.hasGesture()&&r.isForMainFrame&&u.scheme in listOf("https","http")&&!u.host.isNullOrBlank()&&u.userInfo==null)onLink(u)
   return true
  }
 }
 tag=layer.page
 layer.webView=this
 loadDataWithBaseURL("https://mail.invalid/",layer.page.html,"text/html","UTF-8",null)
}

private const val READER_HEIGHT_SCRIPT = "(function(){try{var b=document.body,d=document.documentElement;if(!b&&!d)return null;var h=0;if(b){var r=b.getBoundingClientRect();h=Math.max(h,(r&&r.height)||0,b.scrollHeight||0,b.offsetHeight||0);}if(h<=0&&d){var dr=d.getBoundingClientRect();h=Math.max(h,(dr&&dr.height)||0,d.scrollHeight||0,d.offsetHeight||0);}var w=(d&&d.clientWidth)||window.innerWidth||0;return JSON.stringify({h:Math.ceil(Math.max(0,h)),w:Math.ceil(Math.max(0,w))});}catch(e){return null;}})()"

private fun measureWebViewContentHeight(view:WebView,maxHeightDp:Int,onMeasured:(Int,Boolean)->Unit){
 val done=AtomicBoolean(false)
 val timeout=Runnable{
  if(done.compareAndSet(false,true))onMeasured(0,true)
 }
 fun finish(dp:Int,empty:Boolean):Boolean{
  if(!done.compareAndSet(false,true))return false
  runCatching{view.removeCallbacks(timeout)}
  onMeasured(dp,empty)
  return true
 }
 try{
  view.postDelayed(timeout,1500L)
  view.evaluateJavascript(READER_HEIGHT_SCRIPT){raw->
   val size=parseReaderCssSize(raw)
   if(size==null || size.height<=0.0 || size.width<=0.0){
    finish(0,true)
    return@evaluateJavascript
   }
   val dm=view.resources.displayMetrics
   val density=dm.density.let{if(it.isFinite()&&it>0f)it.toDouble() else 1.0}
   val widthPx=view.width.takeIf{it>0} ?: view.measuredWidth.takeIf{it>0} ?: dm.widthPixels
   val viewWidthDp=widthPx.toDouble()/density
   if(!viewWidthDp.isFinite() || viewWidthDp<=0.0){
    finish(0,true)
    return@evaluateJavascript
   }
   val maxDp=maxHeightDp.coerceAtLeast(READER_MIN_HEIGHT_DP)
   val dp=readerHeightDp(size.height,size.width,viewWidthDp,READER_MIN_HEIGHT_DP,maxDp,READER_HEIGHT_BUFFER_DP)
   if(finish(dp,false))view.requestLayout()
  }
 }catch(_:Exception){finish(0,true)}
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
