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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
 // produceState keys restart a coroutine, not its remembered value. Isolate the entire
 // document, including pending links, WebViews, translation state and image consent.
 key(owner,html){
  val source=if(html.startsWith(MAIL_HTML_VERSION))html else {
   // pictures() resolves references; it does not sanitize legacy HTML.
   val sanitized by produceState<String?>(null,html){
    value=try{
     withContext(Dispatchers.Default){parseBody(html,true).html.orEmpty()}
    }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){""}
   }
   sanitized
  }
  if(source==null){
   if(rememberDelayedLoadingHint(true,owner,html))T("正在加载正文…",13)
  }else if(source.isEmpty()){
   LaunchedEffect(Unit){fallback()}
   ReaderFallback(fallbackContent,size,onRedownload,failed=true)
  }else{
   ReaderDocument(source,size,owner,vault,googlePlan,googleResult,aiPlan,aiValues,
    aiComplete,aiFailed,fallbackContent,onRedownload,bilingual,fallback)
  }
 }
}

@Composable private fun rememberReaderLoad(
 owner:String,html:String,remote:Boolean,vault:LocalVault,enabled:Boolean,
):ReaderLoad{
 if(!enabled)return ReaderLoad.Idle
 val memory=remember(owner,html,remote){RenderMemoryCache.shared.get(owner,renderCacheKey(html,remote))}
 if(memory!=null)return ReaderLoad.Loaded(memory,true)
 val state by produceState<ReaderLoad>(ReaderLoad.Loading,owner,html,remote,vault){
  try{
   val loaded=loadSharedRender(owner,html,remote,vault)
   kotlinx.coroutines.currentCoroutineContext().ensureActive()
   value=ReaderLoad.Loaded(loaded.first,loaded.second)
  }catch(e:kotlinx.coroutines.CancellationException){throw e}catch(e:Exception){
   kotlinx.coroutines.currentCoroutineContext().ensureActive()
   value=ReaderLoad.Failed
  }
 }
 return state
}

@Composable private fun ReaderFallback(text:String?,size:Int,onRedownload:(()->Unit)?,failed:Boolean){
 Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
  if(text.isNullOrBlank()){
   T(if(failed)"正文加载失败" else "正文为空或尚未下载",13,c=colors.onSurfaceVariant,lines=2)
   if(onRedownload!=null)Action("重新下载"){onRedownload()}
  }else{
   androidx.compose.foundation.text.selection.SelectionContainer{T(text,size,lines=Int.MAX_VALUE)}
  }
 }
}

// Removing a WebView can synchronously remeasure the pager. Never compose the page from measure.
@Composable private fun ReaderViewport(designWidth:Int?,content:@Composable BoxScope.(String)->Unit){
 var widthPx by remember{mutableIntStateOf(0)}
 Box(Modifier.fillMaxWidth().onSizeChanged{size->
  if(readerViewportWidthChanged(widthPx,size.width))widthPx=size.width
 }){
  val viewport=readerViewportMeta(designWidth,widthPx,LocalDensity.current.density)
  if(viewport==null)Spacer(Modifier.height(80.dp)) else content(viewport)
 }
}

@Composable private fun ReaderDocument(
 html:String,size:Int,owner:String,vault:LocalVault,
 googlePlan:GooglePlan?,googleResult:GoogleResult?,aiPlan:TextPlan?,aiValues:List<String>?,
 aiComplete:Boolean,aiFailed:Boolean,fallbackContent:String?,onRedownload:(()->Unit)?,
 bilingual:Boolean,fallback:()->Unit,
){
 val height=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
 val dark=androidx.compose.foundation.isSystemInDarkTheme()
 val app=LocalContext.current.applicationContext
 val policy=remember{app.getSharedPreferences("sample",0).getInt("remoteImages",2)}
 val hasRemoteImages=remember{readerHasRemoteImages(html)}
 var remote by remember{
  val wifi=policy==1 && hasRemoteImages && runCatching{
   val cm=requireNotNull(app.getSystemService(android.net.ConnectivityManager::class.java))
   cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)==true
  }.getOrDefault(false)
  mutableStateOf(readerRemoteImagesAllowed(policy,wifi))
 }
 val needRemote=readerNeedsRemoteRender(remote,hasRemoteImages)
 val remoteState=rememberReaderLoad(owner,html,true,vault,needRemote)
 val remoteLoaded=remoteState as? ReaderLoad.Loaded
 // Choose a single local first page: simple mail is ready immediately; desktop and CID
 // layouts resolve locally without waiting for the network or loading a throwaway WebView.
 val needsLocal=remember{readerRequiresLocalLayout(html)}
 val localState=rememberReaderLoad(owner,html,false,vault,needsLocal && remoteLoaded==null)
 val localLoaded=localState as? ReaderLoad.Loaded
 val preview=remember{readerSafePreview(html)}
 // Pin a surviving local document if its remote replacement fails, even after the local
 // producer has been disposed. The pin lasts only for this keyed mail.
 var retained by remember{mutableStateOf<ReaderBaseVariant?>(null)}
 val displayed=retained?.render ?: readerDisplayedRender(needRemote,remoteLoaded?.mail,localLoaded?.mail,
  preview.takeUnless{localState is ReaderLoad.Loading})
 val pendingContent=localState is ReaderLoad.Loading || remoteState is ReaderLoad.Loading
 val fromCache=(remoteLoaded ?: localLoaded)?.fromCache==true
 val renderedContent=displayed?.content
 // A previous false result must never unmount a new image/translation layer, even for one frame.
 val renderedHasContent by key(renderedContent){
  produceState<Boolean?>(null,renderedContent){
   value=renderedContent!=null && withContext(Dispatchers.Default){readerRenderHasVisibleContent(renderedContent)}
  }
 }
 val manual=readerManualImageActionAllowed(policy,remote,hasRemoteImages)
 if(manual)Action("加载本封图片"){remote=true}
 val showSlowHint=rememberDelayedLoadingHint(
  readerSlowLoadHintActive(displayed!=null && renderedHasContent!=false,pendingContent,fromCache),
  owner,html,remote
 )
 if(showSlowHint)T("正在加载正文…",13)
 if(displayed==null || renderedHasContent==false){
  if(pendingContent)return
  when(val reason=readerMissingPage(policy,remote,hasRemoteImages,localState is ReaderLoad.Failed)){
   ReaderMissingPage.BLOCKED->T("已按设置不加载远程图片",13,c=colors.onSurfaceVariant)
   ReaderMissingPage.MANUAL->Unit // The per-mail action above is the only prompt.
   ReaderMissingPage.IMAGE_FAILED->T("远程图片加载失败",13,c=colors.onSurfaceVariant)
   ReaderMissingPage.EMPTY,ReaderMissingPage.FAILED->{
    val failed=reason==ReaderMissingPage.FAILED
    if(failed)LaunchedEffect(Unit){fallback()}
    ReaderFallback(fallbackContent,size,onRedownload,failed)
    return
   }
  }
  if(!fallbackContent.isNullOrBlank())ReaderFallback(fallbackContent,size,null,false)
  return
 }
 val baseContent=displayed.content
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
 ReaderViewport(displayed.designWidth){viewport->
 val content:String=(if(bilingual)bilingualGate.html else null)?:shownContent
 var reloadTick by remember(baseContent){mutableIntStateOf(0)}
 val isBiProjection=bilingual && bilingualGate.html!=null
 val isBase=content==baseContent && !isBiProjection
 // A base variant belongs to one concrete document revision and viewport. New WebViews
 // always get a fresh nonce, including when returning from a completed bilingual projection.
 val baseVariant=remember(displayed,size,viewport,dark,reloadTick,retained){
  retained?.takeIf{it.matches(size,viewport,dark,reloadTick)} ?: ReaderBaseVariant(displayed,size,viewport,dark)
 }
 val page=remember(content,baseVariant,isBase){
  WebPage(mailHtml(content,size,viewport,dark,googleIncrementalNonce()),baseVariant)
 }
 val context = LocalContext.current
 var pendingLink by remember { mutableStateOf<Uri?>(null) }
 pendingLink?.let { link ->
  Confirm("在浏览器打开外部链接？", link.toString(), "打开", { pendingLink = null }) {
   pendingLink = null
   val _ = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link).addCategory(Intent.CATEGORY_BROWSABLE)) }
  }
 }
 val failure by rememberUpdatedState(fallback)
 val layers=remember{ReaderLayers(page,isBase,if(isBase)baseVariant else null){retained=it}}
 var layerFailed by remember{mutableStateOf(false)}
 LaunchedEffect(page,isBase,baseVariant){
  layerFailed=false
  layers.show(page,isBase,if(isBase)baseVariant else null)
 }
 val latestResult by rememberUpdatedState(googleResult)
 val latestAiValues by rememberUpdatedState(aiValues)
 val latestAiTerminal by rememberUpdatedState(aiComplete || aiFailed)
 val incremental=baseVariant
 var layoutTick by remember(baseContent){mutableIntStateOf(0)}
 var incrementalFailed by remember(baseContent){mutableStateOf(!isBase)}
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
 LaunchedEffect(googlePlan,aiPlan,isBiProjection,baseContent,baseVariant){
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
     val view=layers.baseWebView(baseVariant)
     if(view==null){
      incremental.applied=false
      incremental.touched=false
     }else{
      val rev=incremental.nextRevision()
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
       val view=withTimeoutOrNull(8_000L){layers.awaitBaseWebView(baseVariant)}
       if(!renderGeneration.isCurrent(gen) || !readerResultCurrent(current,latestResult))return@collect
       if(view==null){
        fallbackMode=true
        incrementalFailed=true
       }else{
        val rev=incremental.nextRevision()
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
      val view=withTimeoutOrNull(8_000L){layers.awaitBaseWebView(baseVariant)}
      if(!renderGeneration.isCurrent(gen) || currentValues!=latestAiValues)return@collect
      if(view==null){
       fallbackMode=true
       incrementalFailed=true
      }else{
       val rev=incremental.nextRevision()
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
       fun discardUnreadable(){
        if(layers.discard(layer)){
         layerFailed=true
         failure()
        }
       }
       if(!layer.ready){
        delay(READER_LAYER_READY_TIMEOUT_MS)
        if(layers.isActive(layer) && !layer.ready)discardUnreadable()
        return@LaunchedEffect
       }
       if(!layers.isActive(layer))return@LaunchedEffect
       val view=layer.webView
       if(view==null){
        discardUnreadable()
        return@LaunchedEffect
       }
       if(!layers.isLiveView(layer,view))return@LaunchedEffect
       // A valid measured height after onPageFinished reveals
       // immediately; only a zero-height WRAP_CONTENT page polls briefly or uses contentHeight.
       val density=view.resources.displayMetrics.density
       val startedNs=System.nanoTime()
       while(true){
        if(!layers.isLiveView(layer,view))return@LaunchedEffect
        view.requestLayout()
        layoutTick++
        val measured=view.height
        val fallbackDp=if(readerValidHeightPx(measured))0 else readerRevealFallbackDp(measured,view.contentHeight,density,80,maxHeightDp)
        val elapsedMs=(System.nanoTime()-startedNs)/1_000_000L
        when(readerHeightAction(measured,fallbackDp,elapsedMs)){
         ReaderHeightAction.WAIT->delay(READER_REVEAL_ZERO_POLL_MS)
         ReaderHeightAction.REVEAL->{
          if(fallbackDp>0)layer.fallbackHeightDp=fallbackDp
          break
         }
         ReaderHeightAction.DISCARD->{
          discardUnreadable()
          return@LaunchedEffect
         }
        }
       }
       if(!layers.isLiveView(layer,view))return@LaunchedEffect
       val usedFallback=layer.fallbackHeightDp>0 && view.height<=0
       if(usedFallback){
        view.requestLayout()
        layoutTick++
        withFrameNanos{}
        if(!layers.isLiveView(layer,view))return@LaunchedEffect
       }
       layers.reveal(layer)
       // Continue checking height after reveal for late layout growth; bounded and cancellable.
       var lastContentHeight=view.contentHeight
       var lastHeight=view.height
       val monitorStart=System.nanoTime()
       while(layers.isLiveView(layer,view)){
        delay(READER_HEIGHT_MONITOR_POLL_MS)
        if(!layers.isLiveView(layer,view))break
        val contentHeight=view.contentHeight
        val heightPx=view.height
        if(contentHeight!=lastContentHeight || heightPx!=lastHeight){
         lastContentHeight=contentHeight
         lastHeight=heightPx
         val fallbackDp=readerFallbackHeightDp(contentHeight,density,80,maxHeightDp)
         if(fallbackDp>0 && (heightPx<=0 || layer.fallbackHeightDp>0) && fallbackDp!=layer.fallbackHeightDp){
          layer.fallbackHeightDp=fallbackDp
         }
         view.requestLayout()
         layoutTick++
        }
        if(readerHeightMonitorExpired((System.nanoTime()-monitorStart)/1_000_000L))break
       }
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
        onLink={view,u->if(layer.visible && layer.revealed && layers.isLiveView(layer,view) && pendingLink==null)pendingLink=u},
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
  if(layerFailed && layers.items.isEmpty())ReaderFallback(fallbackContent,size,onRedownload,failed=true)
 if(bilingual && !layerFailed){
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

private sealed interface ReaderLoad{
 data object Idle:ReaderLoad
 data object Loading:ReaderLoad
 data object Failed:ReaderLoad
 data class Loaded(val mail:RenderedMail,val fromCache:Boolean):ReaderLoad
}

private data class WebPage(val html:String,val variant:ReaderBaseVariant)

private class ReaderLayer(
 val id:Long,
 val page:WebPage,
 visible:Boolean,
 initialBase:Boolean,
 initialBaseKey:ReaderBaseVariant?,
){
 var alive=true
 var rendererGone=false
 var destroyed=false
 var visible by mutableStateOf(visible)
 var base:Boolean by mutableStateOf(initialBase)
 var baseKey:ReaderBaseVariant? by mutableStateOf(initialBaseKey)
 var ready by mutableStateOf(false)
 var revealed by mutableStateOf(false)
 var scriptReady by mutableStateOf(false)
 var webView:WebView?=null
 var fallbackHeightDp by mutableIntStateOf(0)
 var readyFrameFirst:Runnable?=null
 var readyFrameSecond:Runnable?=null
 var heightRefresh:Runnable?=null
 fun isCurrentView(view:WebView?):Boolean=view!=null && readerViewCallbackValid(alive,rendererGone,webView===view,destroyed)

 private class NativeFocus(view:WebView){
  val mode=view.getFocusable() // Preserve FOCUSABLE_AUTO as well as explicit true/false.
  val touch=view.isFocusableInTouchMode
  val descendants=view.descendantFocusability
 }
 private var nativeFocus:NativeFocus?=null
 fun bind(view:WebView){
  webView=view
  if(!isCurrentView(view))return
  nativeFocus=NativeFocus(view)
  // Compose alpha doesn't prevent Android focus search from finding a loading WebView.
  if(!visible || !revealed)view.blockReaderInputFocus()
 }
 fun restoreInputFocusability(view:WebView){
  val defaults=nativeFocus?:return
  if(!visible || !revealed || !isCurrentView(view))return
  view.descendantFocusability=defaults.descendants
  view.isFocusableInTouchMode=defaults.touch
  if(isCurrentView(view))view.setFocusable(defaults.mode)
 }
}

private fun WebView.blockReaderInputFocus(){
 // setFocusable(false) can synchronously give up focus; close the descendant path first.
 descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
 isFocusableInTouchMode=false
 isFocusable=false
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
 val _ = runCatching{first?.let(view::removeCallbacks)}
 val _ = runCatching{second?.let(view::removeCallbacks)}
 val _ = runCatching{refresh?.let(view::removeCallbacks)}
 val _ = runCatching{view.tag=null}
 if(!layer.rendererGone){
  val _ = runCatching{view.stopLoading()}
  val _ = runCatching{view.webViewClient=WebViewClient()}
 }
 val _ = runCatching{view.destroy()}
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
private class ReaderLayers(initial:WebPage, initialBase:Boolean, initialBaseKey:ReaderBaseVariant?,
 private val onRollback:(ReaderBaseVariant)->Unit){
 private var nextId=1L
 val items=mutableStateListOf(ReaderLayer(nextId++,initial,visible=true,initialBase=initialBase,initialBaseKey=initialBaseKey))
 private fun retire(outgoing:(ReaderLayer)->Boolean)=retireReaderLayers(
  layers=items,outgoing=outgoing,liveView=::liveView,
  blockFocus={it.blockReaderInputFocus()},hasFocus={it.hasFocus()},clearFocus={it.clearFocus()},
  invalidate={it.alive=false},
 )
 private fun removeAllExcept(keep:ReaderLayer){retire{it!==keep}}
 private fun revealContent(layer:ReaderLayer,replaceOthers:Boolean){
  val view=liveView(layer)?:return
  if(replaceOthers)removeAllExcept(layer)
  if(!isLiveView(layer,view))return
  layer.visible=true
  layer.revealed=true
  layer.restoreInputFocusability(view)
 }
 private fun reconcile(){
  // onPageFinished alone is not enough to bypass the height gate during recovery.
  val aliveItems=items.filter{it.alive && readerValidHeightPx(liveView(it)?.height ?: 0)}
  when(readerLayerRecovery(
   hasVisibleRevealed=aliveItems.any{it.visible && it.revealed},
   hasVisibleReady=aliveItems.any{it.visible && it.ready},
   hasReady=aliveItems.any{it.ready},
  )){
   ReaderLayerRecovery.REVEAL_VISIBLE->aliveItems.lastOrNull{it.visible && it.ready}?.let{revealContent(it,replaceOthers=false)}
   ReaderLayerRecovery.PROMOTE_READY->aliveItems.lastOrNull{it.ready}?.let{revealContent(it,replaceOthers=true)}
   ReaderLayerRecovery.NONE->{}
  }
 }
 fun show(page:WebPage,base:Boolean,baseKey:ReaderBaseVariant?){
  val visible=items.lastOrNull{it.alive && it.visible}
  // Rapid bilingual round-trip: keep a matching, still-live base and cancel the projection.
  if(visible!=null && (visible.page==page || (base && visible.base && visible.baseKey===baseKey))){
   visible.base=base
   visible.baseKey=baseKey
   removeAllExcept(visible)
   reconcile()
   return
  }
  val pending=items.lastOrNull{it.alive && !it.visible}
  if(pending!=null && pending.page==page){
   pending.base=base
   pending.baseKey=baseKey
   return
  }
  retire{it.alive && !it.visible}
  items+=ReaderLayer(nextId++,page,visible=false,initialBase=base,initialBaseKey=baseKey)
 }
 fun discard(layer:ReaderLayer):Boolean{
  if(!layer.alive || !retire{it===layer})return false
  if(!layer.visible){
   val previous=items.lastOrNull{it.alive && it.visible}
   readerUpgradeRollback(layer.page.variant,previous?.page?.variant)?.let(onRollback)
  }
  reconcile()
  return items.isEmpty()
 }
 fun onReady(layer:ReaderLayer){
  if(!isActive(layer) || layer.ready)return
  layer.ready=true
 }
 fun reveal(layer:ReaderLayer){
  if(!isActive(layer) || layer.revealed)return
  // Do not suppress an already usable first page just because its upgrade started.
  // Only the newest layer can replace it and remove the other views.
  if(items.lastOrNull{it.alive}!==layer){
   if(layer.visible)revealContent(layer,replaceOthers=false)
   return
  }
  val previous=items.lastOrNull{it.alive && it.visible && it!==layer && it.webView!=null && it.isCurrentView(it.webView)}
  val scroll=previous?.webView?.scrollY ?: 0
  val view=layer.webView
  if(scroll>0 && view!=null && layer.isCurrentView(view))view.scrollY=scroll
  revealContent(layer,replaceOthers=true)
 }
 fun isActive(layer:ReaderLayer):Boolean=layer.alive && items.contains(layer)
 fun isLiveView(layer:ReaderLayer,view:WebView?):Boolean=
  view!=null && readerLayerCallbackValid(layer.alive,items.contains(layer),layer.rendererGone,layer.webView===view,layer.destroyed)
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
 fun baseWebView(baseKey:ReaderBaseVariant?):WebView?{
  if(baseKey==null)return null
  val target=items.lastOrNull{it.alive}?:return null
  return if(target.base && target.baseKey===baseKey && target.scriptReady)liveView(target) else null
 }
 suspend fun awaitBaseWebView(baseKey:ReaderBaseVariant?):WebView?=
  snapshotFlow{baseWebView(baseKey)}.filterNotNull().first()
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
   // Do not impose frame delays on an already measured document.
   if(readerValidHeightPx(view.height))onReady() else postReaderReadyFrames(view,layer,onReady)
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
 layer.bind(this)
 if(layer.isCurrentView(this))loadDataWithBaseURL("https://mail.invalid/",layer.page.html,"text/html","UTF-8",null)
}

internal fun encodeRender(r:RenderedMail)=JSONObject().put("c",r.content).put("m",r.missing).put("w",r.designWidth?:JSONObject.NULL).toString()
internal fun decodeRender(raw:String):RenderedMail{
 val o=JSONObject(raw)
 val w=if(o.isNull("w"))null else o.getInt("w")
 return RenderedMail(o.getString("c"),o.optInt("m"),w)
}
