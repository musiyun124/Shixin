package app.shixin.mail
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.*
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

@Composable internal fun HtmlReader(
    html:String,size:Int,owner:String,vault:LocalVault,
    googlePlan:GooglePlan?=null,googleResult:GoogleResult?=null,
    aiPlan:TextPlan?=null,aiValues:List<String>?=null,aiComplete:Boolean=false,aiFailed:Boolean=false,
    fallbackContent:String?=null,
    onRedownload:(()->Unit)?=null,
    bilingual:Boolean=false,
    fallback:()->Unit
){
 val height=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
 val dark=androidx.compose.foundation.isSystemInDarkTheme()
 val app=LocalContext.current.applicationContext
 val policy=remember(html){app.getSharedPreferences("sample",0).getInt("remoteImages",2)}
 var remote by remember(html){mutableStateOf(policy==2 || (policy==1 && runCatching{val cm=requireNotNull(app.getSystemService(android.net.ConnectivityManager::class.java));cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)==true}.getOrDefault(false)))}
 val renderKey=remember(html,remote){renderCacheKey(html,remote)}
 val memoryHit=remember(owner,renderKey){RenderMemoryCache.shared.get(owner,renderKey)}
 var fromCache by remember(owner,renderKey){mutableStateOf(memoryHit!=null)}
 var loading by remember(owner,renderKey){mutableStateOf(memoryHit==null)}
 val result by key(owner,renderKey,html,remote,vault){produceState<RenderedMail?>(memoryHit,owner,renderKey,html,remote,vault){
  if(memoryHit!=null){
   fromCache=true
   value=memoryHit
   loading=false
   return@produceState
  }
  loading=true
  try{
   val loaded=loadSharedRender(owner,html,remote,vault)
   kotlinx.coroutines.currentCoroutineContext().ensureActive()
   fromCache=loaded.second
   value=loaded.first
  }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){
   kotlinx.coroutines.currentCoroutineContext().ensureActive()
   if(value==null)fallback()
  }finally{loading=false}
 }}
 if(policy!=3 && html.contains("data-sx=\"https",true) && !remote)Action("加载本封图片"){remote=true}
 val showLoadingHint=rememberDelayedLoadingHint(readerPendingHintActive(loading && result==null,fromCache),renderKey,owner,fromCache)
 if(showLoadingHint)T("正在排版…",13)
 val rendered=result
 val emptyRendered=remember(rendered?.content){rendered!=null && !hasRenderableMailHtml(rendered.content)}
 if(rendered==null || emptyRendered){
  if(emptyRendered || (!loading && fallbackContent!=null)){
   Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
    if(fallbackContent.isNullOrBlank()){
     T("正文为空或尚未下载",13,c=colors.onSurfaceVariant,lines=2)
     if(onRedownload!=null)Action("重新下载"){onRedownload()}
    }else{
     T(if(emptyRendered)"排版为空，已显示纯文本" else "排版加载失败，已显示纯文本",13,c=colors.onSurfaceVariant,lines=2)
     androidx.compose.foundation.text.selection.SelectionContainer{T(fallbackContent,size,lines=Int.MAX_VALUE)}
    }
   }
  }
  return
 }
 val baseContent=rendered.content
 // Rich bilingual projection: builds its own HTML snapshot without touching incremental node indices.
 // When closed or invalid, shownContent stays/restores translated-only.
 val biInputToken=remember(baseContent,googlePlan,googleResult,aiPlan,aiValues,aiComplete,bilingual){Any()}
 val biGateState by produceState(biInputToken to ReaderBilingualGate(null,false,computing=bilingual),biInputToken){
  val token=biInputToken
  if(!bilingual){value=token to ReaderBilingualGate(null,false,false);return@produceState}
  value=token to ReaderBilingualGate(null,false,computing=true)
  val gate=withContext(Dispatchers.Default){
   resolveReaderBilingualHtml(baseContent,googlePlan,googleResult,aiPlan,aiValues,aiComplete,true)
  }
  if(biInputToken===token)value=token to gate
 }
 val bilingualGate=currentBilingualGate(biGateState,biInputToken,bilingual)
 val bilingualResultUsableNow=remember(googlePlan,googleResult,aiPlan,aiValues,aiComplete,bilingual){
  readerBilingualResultUsable(googlePlan,googleResult,aiPlan,aiValues,aiComplete,bilingual)
 }
 var shownContent by remember(baseContent){mutableStateOf(baseContent)}
 val renderGeneration=remember(baseContent){GoogleRequestGeneration()}
 BoxWithConstraints(Modifier.fillMaxWidth()) {
 val designWidth=rendered.designWidth
 val viewport=if(designWidth!=null && designWidth>maxWidth.value) "width=$designWidth" else "width=device-width,initial-scale=1"
 key(baseContent,size,viewport,dark){
  val content:String=(if(bilingual)bilingualGate.html else null)?:shownContent
  var reloadTick by remember{mutableIntStateOf(0)}
  val page=remember(content,size,viewport,reloadTick,dark){WebPage(mailHtml(content,size,viewport,dark,googleIncrementalNonce()))}
  val isBiProjection=bilingual && bilingualGate.html!=null
  val isBase=content==baseContent && !isBiProjection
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
  var layerFailed by remember{mutableStateOf(false)}
  LaunchedEffect(page,isBase){
   layerFailed=false
   layers.show(page,isBase)
  }
  val latestResult by rememberUpdatedState(googleResult)
  val latestAiValues by rememberUpdatedState(aiValues)
  val latestAiTerminal by rememberUpdatedState(aiComplete || aiFailed)
  val incremental=remember{ReaderIncrementalState()}
  val revision=remember{AtomicLong(0)}
  var layoutTick by remember{mutableIntStateOf(0)}
  var incrementalFailed by remember{mutableStateOf(!isBase)}
  val maxHeightDp=height*8
  // After an in-place DOM edit, keep a short page's one-off fallback height in sync.
  val refreshFallbackHeight:(WebView)->Unit={ view->
   val layer=layers.liveLayer(view)
   if(layer!=null && layer.fallbackHeightDp>0){
    val dp=readerFallbackHeightDp(view.contentHeight,view.resources.displayMetrics.density,80,maxHeightDp)
    if(dp>0 && dp!=layer.fallbackHeightDp){
     layer.fallbackHeightDp=dp
     layoutTick++
    }
   }
  }
  val scheduleFallbackRefresh:(WebView)->Unit={ view->
   val layer=layers.liveLayer(view)
   if(layer!=null)postReaderHeightRefresh(view,layer){refreshFallbackHeight(view)}
  }
  LaunchedEffect(googlePlan,aiPlan,isBiProjection,baseContent){
   if(isBiProjection)return@LaunchedEffect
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
      val live={layers.liveLayer(view)!=null}
      if(applyIncrementalScript(view,googleIncrementalResetScript(rev),2_000L,live)){
       if(layers.liveLayer(view)==null)return@LaunchedEffect
       incremental.applied=false
       incremental.touched=false
       view.requestLayout();view.invalidate();layoutTick++
       scheduleFallbackRefresh(view)
      }else{
       if(layers.liveLayer(view)==null)return@LaunchedEffect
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
     if(!fallbackMode && !isBiProjection && readerIncrementalCommit(gPlan,current)){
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
        if(!renderGeneration.isCurrent(gen) || !readerResultCurrent(current,latestResult))return@collect
        if(edits.edits.isNotEmpty())incremental.touched=true
        val ok=applyIncrementalScript(view,googleIncrementalApplyScript(payload),4_000L){layers.liveLayer(view)!=null}
        if(!renderGeneration.isCurrent(gen))return@collect
        if(layers.liveLayer(view)==null)return@collect
        if(ok){
         incremental.applied=edits.edits.isNotEmpty()
         if(!incremental.applied)incremental.touched=false
         view.requestLayout();view.invalidate();layoutTick++
         scheduleFallbackRefresh(view)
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
    if(!fallbackMode && !isBiProjection){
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
       if(!renderGeneration.isCurrent(gen) || currentValues!=latestAiValues)return@collect
       if(edits.edits.isNotEmpty())incremental.touched=true
       val ok=applyIncrementalScript(view,googleIncrementalApplyScript(payload),4_000L){layers.liveLayer(view)!=null}
       if(!renderGeneration.isCurrent(gen))return@collect
       if(layers.liveLayer(view)==null)return@collect
       if(ok){
        incremental.applied=edits.edits.isNotEmpty()
        if(!incremental.applied)incremental.touched=false
        view.requestLayout();view.invalidate();layoutTick++
        scheduleFallbackRefresh(view)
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
  val fallbackHeights=layers.items.map{it.fallbackHeightDp}
  val measureKey=layoutTick
  Layout(
   content={
    layers.items.forEach { layer ->
     key(layer.id){
      LaunchedEffect(layer.id,layer.ready){
       if(!layer.ready){
        delay(12000)
        if(layers.isActive(layer) && !layer.ready && layers.discard(layer)){
         layerFailed=true
         failure()
        }
        return@LaunchedEffect
       }
       if(!layers.isActive(layer))return@LaunchedEffect
       val view=layer.webView
       if(view==null){
        layers.reveal(layer)
        return@LaunchedEffect
       }
       if(!layers.isLiveView(layer,view))return@LaunchedEffect
       // Wait for the WRAP_CONTENT height to settle before revealing the layer. Long mails,
       // tables and data-URL images can keep growing after onPageFinished, and revealing on
       // the first remeasure would show a half-height reader that jumps to full height later.
       val stability=ReaderHeightStability(3)
       val maxWaitMs=1_400L
       val sampleMs=50L
       val startedNs=System.nanoTime()
       while(true){
        if(!layers.isLiveView(layer,view))return@LaunchedEffect
        view.requestLayout()
        layoutTick++
        delay(sampleMs)
        if(!layers.isLiveView(layer,view))return@LaunchedEffect
        if(stability.observe(view.height))break
        val elapsedMs=(System.nanoTime()-startedNs)/1_000_000L
        if(readerHeightWaitExpired(elapsedMs,maxWaitMs))break
       }
       if(!layers.isLiveView(layer,view))return@LaunchedEffect
       // Very short HTML can stay collapsed at zero under WRAP_CONTENT. Only in that case,
       // read contentHeight (physical px -> dp) as a one-off height for this layer before reveal.
       if(view.height<=0){
        val dp=readerFallbackHeightDp(view.contentHeight,view.resources.displayMetrics.density,80,maxHeightDp)
        if(dp>0)layer.fallbackHeightDp=dp
       }
       // Final remeasure and one frame so the first visible frame already has the final height.
       view.requestLayout()
       layoutTick++
       withFrameNanos{}
       if(!layers.isLiveView(layer,view))return@LaunchedEffect
       layers.reveal(layer)
      }
      AndroidView(modifier=Modifier.fillMaxWidth()
       .zIndex(if(layer.visible)1f else 0f)
       .graphicsLayer{alpha=if(layer.visible && layer.revealed)1f else 0f},factory={ctx->
       mailWebView(ctx,layer,
        onReady={layers.onReady(layer)},
        onError={view->
         if(layers.onWebError(layer,view)){
          layerFailed=true
          failure()
         }
        },
        onLink={view,u->if(layers.isLiveView(layer,view) && pendingLink==null)pendingLink=u},
        onRendererGone={view->
         if(layers.onRendererGone(layer,view)){
          layerFailed=true
          failure()
         }
        })
      },onRelease={view->
       layer.alive=false
       runOnMainThread{releaseReaderView(layer,view)}
      },update={view->
       if(layers.isLiveView(layer,view) && view.tag!=layer.page){
        view.tag=layer.page
        view.loadDataWithBaseURL("https://mail.invalid/",layer.page.html,"text/html","UTF-8",null)
       }
      })
     }
    }
   },
   modifier=Modifier.fillMaxWidth().heightIn(min=80.dp,max=(height*8).dp).clipToBounds().background(colors.background)
  ){measurables,constraints->
   // measureKey forces a remeasure after in-place DOM edits change the WebView content height.
   val tick=measureKey
   val childConstraints=constraints.copy(minHeight=0)
   val placeables=measurables.mapIndexed { index, measurable ->
    val fallback=fallbackHeights.getOrElse(index){0}
    if(fallback>0 && visibility.getOrElse(index){true}){
     val fallbackPx=fallback.dp.roundToPx().coerceAtMost(constraints.maxHeight)
     if(fallbackPx>0)measurable.measure(constraints.copy(minHeight=fallbackPx,maxHeight=fallbackPx))
     else measurable.measure(childConstraints)
    }else measurable.measure(childConstraints)
   }
   val visibleHeights=placeables.indices.filter{visibility.getOrElse(it){true} && tick>=0}.map{placeables[it].height}
   val targetHeight=(visibleHeights.maxOrNull() ?: placeables.maxOfOrNull{it.height} ?: 0)
       .coerceIn(constraints.minHeight,constraints.maxHeight)
   layout(constraints.maxWidth,targetHeight){
    placeables.forEach{it.placeRelative(0,0)}
   }
  }
  if(layerFailed && layers.items.isEmpty()){
   Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
    if(fallbackContent.isNullOrBlank()){
     T("排版加载失败，请切换纯文本查看",13,c=colors.onSurfaceVariant,lines=2)
    }else{
     T("排版加载失败，已显示纯文本",13,c=colors.onSurfaceVariant,lines=2)
     androidx.compose.foundation.text.selection.SelectionContainer{T(fallbackContent,size,lines=Int.MAX_VALUE)}
    }
   }
  }else{
   val awaitingReveal=layers.items.firstOrNull{it.visible && !it.revealed}
   val showRevealHint=rememberDelayedLoadingHint(readerPendingHintActive(awaitingReveal!=null,fromCache),awaitingReveal?.id,fromCache)
   if(showRevealHint){
    T("正在排版…",13,c=colors.onSurfaceVariant,m=Modifier.padding(vertical=4.dp))
   }
  }
 }
 if(bilingual){
  val hint=when {
   !bilingualResultUsableNow -> "双语仅在完整翻译完成后可用，当前仍显示译文"
   bilingualGate.computing -> "正在准备双语对照…"
   bilingualGate.html==null -> "原文与译文未能可靠配对，已保持仅译文显示（不会重译）"
   else -> null
  }
  if(hint!=null){
   T(hint,12,c=colors.onSurfaceVariant,lines=2,m=Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(vertical=2.dp,horizontal=6.dp))
  }
 }
 }
}

/**
 * Returns the ready bilingual gate only when it was computed for the current input token and bilingual
 * is still enabled; otherwise returns a non-projecting gate so stale mail/result snapshots never display.
 */
internal fun currentBilingualGate(
    state: Pair<Any, ReaderBilingualGate>?,
    token: Any,
    bilingual: Boolean,
): ReaderBilingualGate {
    if (!bilingual || state == null || state.first !== token) return ReaderBilingualGate(null, false)
    return state.second
}

/**
 * Delays a pending-state hint until it has been active for [READER_LOADING_HINT_DELAY_MS].
 * The timer restarts when [active] or any key changes, and cancellation clears it immediately.
 */
@Composable
private fun rememberDelayedLoadingHint(active:Boolean,vararg keys:Any?):Boolean{
 var visible by remember(*keys){mutableStateOf(false)}
 LaunchedEffect(active,*keys){
  if(!active){
   visible=false
   return@LaunchedEffect
  }
  visible=false
  val startedNs=System.nanoTime()
  while(true){
   val elapsedMs=(System.nanoTime()-startedNs)/1_000_000L
   if(readerLoadingVisible(elapsedMs)){
    visible=true
    break
   }
   delay((READER_LOADING_HINT_DELAY_MS-elapsedMs).coerceAtLeast(1L))
  }
 }
 return active && visible
}

private data class WebPage(val html:String)

private class ReaderLayer(val id:Long,val page:WebPage,visible:Boolean,val base:Boolean){
 var alive=true
 var rendererGone=false
 var destroyed=false
 var visible by mutableStateOf(visible)
 var ready by mutableStateOf(false)
 var revealed by mutableStateOf(false)
 var scriptReady by mutableStateOf(false)
 var webView:WebView?=null
 var fallbackHeightDp by mutableIntStateOf(0)
 var readyFrameFirst:Runnable?=null
 var readyFrameSecond:Runnable?=null
 var heightRefresh:Runnable?=null
 fun isCurrentView(view:WebView?):Boolean=view!=null && readerViewCallbackValid(alive,rendererGone,webView===view)
}

private class ReaderIncrementalState{
 var applied:Boolean=false
 var touched:Boolean=false
}

private fun runOnMainThread(block:()->Unit){
 if(Looper.myLooper()==Looper.getMainLooper())block()else Handler(Looper.getMainLooper()).post{block()}
}

private fun releaseReaderView(layer:ReaderLayer,view:WebView){
 layer.alive=false
 if(layer.webView===view)layer.webView=null
 val first=layer.readyFrameFirst
 val second=layer.readyFrameSecond
 val refresh=layer.heightRefresh
 layer.readyFrameFirst=null
 layer.readyFrameSecond=null
 layer.heightRefresh=null
 if(layer.destroyed)return
 layer.destroyed=true
 runCatching{first?.let(view::removeCallbacks)}
 runCatching{second?.let(view::removeCallbacks)}
 runCatching{refresh?.let(view::removeCallbacks)}
 runCatching{view.tag=null}
 if(!layer.rendererGone){
  runCatching{view.stopLoading()}
  runCatching{view.webViewClient=WebViewClient()}
 }
 runCatching{view.destroy()}
}

private fun postReaderHeightRefresh(view:WebView,layer:ReaderLayer,onRefresh:()->Unit){
 if(!layer.isCurrentView(view))return
 layer.heightRefresh?.let(view::removeCallbacks)
 val runnable=object:Runnable{
  override fun run(){
   if(layer.heightRefresh!==this)return
   layer.heightRefresh=null
   if(layer.isCurrentView(view))onRefresh()
  }
 }
 layer.heightRefresh=runnable
 view.postDelayed(runnable,120L)
}

private fun postReaderReadyFrames(view:WebView,layer:ReaderLayer,onReady:()->Unit){
 if(!layer.isCurrentView(view))return
 val first=object:Runnable{
  override fun run(){
   if(layer.readyFrameFirst===this)layer.readyFrameFirst=null
   if(!layer.isCurrentView(view))return
   val second=object:Runnable{
    override fun run(){
     if(layer.readyFrameSecond===this)layer.readyFrameSecond=null
     if(layer.isCurrentView(view))onReady()
    }
   }
   layer.readyFrameSecond=second
   view.postOnAnimation(second)
  }
 }
 layer.readyFrameFirst=first
 view.postOnAnimation(first)
}

/**
 * Keeps the current opaque WebView on top while a new page loads behind it, clipped to the
 * current height. Once the pending page has committed and drawn, the old layer is removed in
 * one hard cut so no white cross-fade can flash the reader.
 */
private class ReaderLayers(initial:WebPage, initialBase:Boolean){
 private var nextId=1L
 val items=mutableStateListOf(ReaderLayer(nextId++,initial,visible=true,base=initialBase))
 private fun removeAllExcept(keep:ReaderLayer){
  val removed=items.filter{it!==keep}
  if(removed.isEmpty())return
  removed.forEach{it.alive=false}
  items.removeAll(removed)
 }
 private fun reconcile(){
  val aliveItems=items.filter{it.alive}
  when(readerLayerRecovery(
   hasVisibleRevealed=aliveItems.any{it.visible && it.revealed},
   hasVisibleReady=aliveItems.any{it.visible && it.ready},
   hasReady=aliveItems.any{it.ready},
  )){
   ReaderLayerRecovery.REVEAL_VISIBLE->aliveItems.lastOrNull{it.visible && it.ready}?.let{it.revealed=true}
   ReaderLayerRecovery.PROMOTE_READY->aliveItems.lastOrNull{it.ready}?.let{ready->
    ready.visible=true
    ready.revealed=true
    removeAllExcept(ready)
   }
   ReaderLayerRecovery.NONE->{}
  }
 }
 fun show(page:WebPage,base:Boolean){
  val visible=items.lastOrNull{it.alive && it.visible}
  if(visible?.page==page && visible.base==base){
   removeAllExcept(visible)
   reconcile()
   return
  }
  val pending=items.lastOrNull{it.alive && !it.visible}
  if(pending?.page==page && pending.base==base)return
  val replaced=items.filter{it.alive && !it.visible}
  if(replaced.isNotEmpty()){
   replaced.forEach{it.alive=false}
   items.removeAll(replaced)
  }
  items+=ReaderLayer(nextId++,page,visible=false,base=base)
 }
 fun discard(layer:ReaderLayer):Boolean{
  if(!layer.alive || !items.remove(layer))return false
  layer.alive=false
  reconcile()
  return items.isEmpty()
 }
 fun onReady(layer:ReaderLayer){
  if(!isActive(layer) || layer.ready)return
  layer.ready=true
 }
 fun reveal(layer:ReaderLayer){
  if(!isActive(layer) || layer.revealed)return
  // Only the newest requested layer may take over; older hidden layers are discarded once it
  // switches so a ready layer can never be stranded invisible behind a pending one.
  if(items.lastOrNull{it.alive}!==layer)return
  val previous=items.lastOrNull{it.alive && it.visible && it!==layer && it.webView!=null && it.isCurrentView(it.webView)}
  val scroll=previous?.webView?.scrollY ?: 0
  val view=layer.webView
  if(scroll>0 && view!=null && layer.isCurrentView(view))view.scrollY=scroll
  layer.visible=true
  layer.revealed=true
  removeAllExcept(layer)
 }
 fun isActive(layer:ReaderLayer):Boolean=layer.alive && items.contains(layer)
 fun isLiveView(layer:ReaderLayer,view:WebView?):Boolean=
  view!=null && readerLayerCallbackValid(layer.alive,items.contains(layer),layer.rendererGone,layer.webView===view)
 fun liveLayer(view:WebView):ReaderLayer?=items.lastOrNull{isLiveView(it,view)}
 fun onWebError(layer:ReaderLayer,view:WebView?):Boolean{
  if(!isLiveView(layer,view))return false
  return discard(layer)
 }
 fun onRendererGone(layer:ReaderLayer,view:WebView?):Boolean{
  if(!isLiveView(layer,view))return false
  layer.rendererGone=true
  return discard(layer)
 }
 private fun liveView(layer:ReaderLayer):WebView?=layer.webView?.takeIf{isLiveView(layer,it)}
 fun baseWebView():WebView?=
  items.lastOrNull{it.base && it.visible && it.scriptReady && liveView(it)!=null}?.let{liveView(it)}
   ?: items.lastOrNull{it.base && it.scriptReady && liveView(it)!=null}?.let{liveView(it)}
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

private suspend fun applyIncrementalScript(view:WebView,script:String,waitMs:Long,valid:()->Boolean):Boolean{
 val deadline=System.nanoTime()+waitMs*1_000_000L
 while(true){
  if(!valid())return false
  when(view.evaluateIncrementalScript(script)){
   IncrementalScriptResult.OK->return true
   IncrementalScriptResult.FAIL->return false
   IncrementalScriptResult.WAIT->{
    if(System.nanoTime()>=deadline)return false
    delay(40)
    if(!valid())return false
   }
  }
 }
}

private fun mailHtml(content:String,size:Int,viewport:String,dark:Boolean,nonce:String)="""<!doctype html><meta charset=utf-8><meta http-equiv="Content-Security-Policy" content="${googleIncrementalCsp(nonce)}"><meta name="viewport" content="$viewport"><style>${readerMobileStyle(size,dark)}</style>${googleIncrementalHelperTag(nonce)}<body>${trimReaderLeadingTopSpace(content)}</body>"""

private fun mailWebView(
 ctx:Context,layer:ReaderLayer,
 onReady:()->Unit,
 onError:(WebView)->Unit,
 onLink:(WebView,Uri)->Unit,
 onRendererGone:(WebView)->Unit
):WebView=WebView(ctx).apply{
 layoutParams=ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT)
 setBackgroundColor(android.graphics.Color.TRANSPARENT)
 settings.apply{
  // JavaScript stays limited to our nonce helper script by the page CSP; mail markup is sanitized.
  javaScriptEnabled=true;allowFileAccess=false;allowContentAccess=false;domStorageEnabled=false
  blockNetworkLoads=true;blockNetworkImage=true;loadsImagesAutomatically=true;cacheMode=WebSettings.LOAD_NO_CACHE
  setSupportZoom(true);builtInZoomControls=true;displayZoomControls=false
 }
 webViewClient=object:WebViewClient(){
  private var readyPosted=false
  override fun onPageCommitVisible(view:WebView,url:String){
   // Commit only enables incremental scripts; reveal waits for onPageFinished.
   if(layer.isCurrentView(view))layer.scriptReady=true
  }
  override fun onPageFinished(view:WebView,url:String){
   if(!layer.isCurrentView(view))return
   layer.scriptReady=true
   if(readyPosted)return
   readyPosted=true
   // Wait for two drawn frames after onPageFinished before the height stability check.
   postReaderReadyFrames(view,layer,onReady)
  }
  override fun onReceivedError(view:WebView,r:WebResourceRequest,error:WebResourceError){
   if(r.isForMainFrame && layer.isCurrentView(view))onError(view)
  }
  override fun shouldOverrideUrlLoading(view:WebView,r:WebResourceRequest):Boolean{
   if(!layer.isCurrentView(view))return true
   val u=r.url
   if(r.isForMainFrame && u.toString()=="about:blank")return false
   if(r.hasGesture()&&r.isForMainFrame&&u.scheme in listOf("https","http")&&!u.host.isNullOrBlank()&&u.userInfo==null)onLink(view,u)
   return true
  }
  override fun onRenderProcessGone(view:WebView,detail:RenderProcessGoneDetail):Boolean{
   if(layer.webView===view && !layer.destroyed){
    if(layer.isCurrentView(view))onRendererGone(view)
    layer.rendererGone=true
   }
   return true
  }
 }
 tag=layer.page
 layer.webView=this
 loadDataWithBaseURL("https://mail.invalid/",layer.page.html,"text/html","UTF-8",null)
}

internal fun encodeRender(r:RenderedMail)=JSONObject().put("c",r.content).put("m",r.missing).put("w",r.designWidth?:JSONObject.NULL).toString()
internal fun decodeRender(raw:String):RenderedMail{
 val o=JSONObject(raw)
 val w=if(o.isNull("w"))null else o.getInt("w")
 return RenderedMail(o.getString("c"),o.optInt("m"),w)
}
