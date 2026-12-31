package app.shixin.mail

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.icon.Icon
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Item
import com.itos.coui.menu.CouiMenuDefaults
import com.itos.coui.menu.CouiMenuItem
import com.itos.coui.menu.Menu
import com.itos.coui.menu.couiMenuAnchor
import com.itos.coui.menu.rememberCouiMenuAnchor
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.*
private data class TranslationSettingsState(
    val configs:List<Engine>,
    val selection:Pair<Engine,String>?,
    val style:String,
    val prompt:String,
    val readerEngine:String,
    val followsDefault:Boolean,
    val defaultSelection:Pair<Engine,String>?,
    val defaultThinking:String,
    val thinking:String,
    val thinkingOverride:String?,
    val legacyThinking:Boolean
)
private fun translationTaskSelectionRaw(vault:LocalVault):String? =
    vault.read("app",LocalVault.SETTINGS,aiTaskSelectionKey(AiTask.TRANSLATION))
private fun saveTranslationThinking(
    vault:LocalVault,value:String,selection:Pair<Engine,String>?,defaultSelection:Pair<Engine,String>?
) = vault.atomic {
    if(value=="follow"){
        vault.delete("app",LocalVault.SETTINGS,TRANSLATION_THINKING_KEY)
        // Legacy translation without a task selection falls back to the old key, not the global
        // default; save an explicit/follow selection so the task really follows global thinking.
        if(translationTaskSelectionRaw(vault)==null && selection!=null){
            val sameAsDefault=defaultSelection!=null &&
                selection.first.id==defaultSelection.first.id && selection.second==defaultSelection.second
            if(sameAsDefault)saveAiTaskSelection(vault,AiTask.TRANSLATION,null,null)
            else saveAiTaskSelection(vault,AiTask.TRANSLATION,selection.first.id,selection.second)
        }
        return@atomic
    }
    vault.write("app",LocalVault.SETTINGS,TRANSLATION_THINKING_KEY,value)
}
private fun AiConfigurationSnapshot.translationSettings():TranslationSettingsState {
    val view=tasks.getValue(AiTask.TRANSLATION)
    val override=translationThinkingRaw?.let(::normalizeThinking)?.takeIf{it!="default"}
    val style=translationStyle?.takeIf{
        it==TRANSLATION_STYLE_CUSTOM || TRANSLATION_STYLE_PRESETS.any{p->p.first==it}
    } ?: TRANSLATION_STYLE_DEFAULT
    val prompt=translationPrompt?.trim()?.takeIf{it.isNotEmpty()} ?: DEFAULT_TRANSLATION_PROMPT
    val thinking=normalizeThinking(view.selection?.first?.thinking ?: override ?: defaultThinking)
    return TranslationSettingsState(engines,view.selection,style,prompt,
        readerTranslationEngine,view.followsDefault,defaultSelection,defaultThinking,thinking,override,
        translationTaskRaw==null && override==null)
}
private fun readTranslationSettings(vault:LocalVault):TranslationSettingsState =
    loadAiConfiguration(vault).translationSettings()
// A hidden custom prompt is still a draft. In particular, an intentionally empty draft
// must not be mistaken for an uninitialised field during a style change/reload.
internal fun translationPromptDraftAfterReload(draft:String?,previousPrompt:String,savedPrompt:String):String =
    if(draft==null || draft==previousPrompt)savedPrompt else draft

internal fun normalizeTranslationPrompt(value:String):String =
    value.trim().ifEmpty{DEFAULT_TRANSLATION_PROMPT}

internal fun shouldSaveTranslationPrompt(
    style:String,readerEngine:String?,busy:Boolean,draft:String?,savedPrompt:String
):Boolean = style==TRANSLATION_STYLE_CUSTOM && readerEngine=="ai" && !busy &&
    draft!=null && draft!=savedPrompt

// Only normalise the exact draft that was saved; an edit made while IO was running wins.
internal fun translationPromptDraftAfterSave(draft:String?,savingDraft:String,savedPrompt:String):String? =
    if(draft==savingDraft)savedPrompt else draft

private const val PREVIEW_SAMPLE="Beneath the moonlit sky, where stars whisper their secrets to the night, I found a little piece of forever. Perhaps some dreams are never meant to fade, and some beautiful moments are meant to live in our hearts, like stardust drifting through eternity."

@Composable internal fun TranslationSettings(vault:LocalVault, onOpenAiServices:()->Unit){
    val scope=rememberCoroutineScope()
    val accepted=remember(vault){peekAiConfiguration(vault)?.translationSettings()}
    var readerEngine by remember { mutableStateOf<String?>(accepted?.readerEngine) }
    var googleConsent by remember(vault) { mutableStateOf<Result<Boolean>?>(null) }
    var confirmGoogle by remember(vault) { mutableStateOf(false) }
    var configs by remember { mutableStateOf(accepted?.configs ?: emptyList()) }
    var selection by remember { mutableStateOf(accepted?.selection) }
    var followsDefault by remember { mutableStateOf(accepted?.followsDefault ?: true) }
    var defaultSelection by remember { mutableStateOf(accepted?.defaultSelection) }
    var defaultThinking by remember { mutableStateOf(accepted?.defaultThinking ?: "default") }
    var style by remember { mutableStateOf(accepted?.style ?: TRANSLATION_STYLE_DEFAULT) }
    var thinking by remember { mutableStateOf(accepted?.thinking ?: "default") }
    var thinkingOverride by remember { mutableStateOf(accepted?.thinkingOverride) }
    var legacyThinking by remember { mutableStateOf(accepted?.legacyThinking ?: false) }
    var prompt by remember { mutableStateOf(accepted?.prompt ?: DEFAULT_TRANSLATION_PROMPT) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var promptDraft by remember { mutableStateOf<String?>(null) }
    var previewInput by remember { mutableStateOf(PREVIEW_SAMPLE) }
    var previewOutput by remember { mutableStateOf("") }
    var previewError by remember { mutableStateOf("") }
    var previewWorking by remember { mutableStateOf(false) }
    var previewLanguage by remember { mutableStateOf("简体中文") }
    var testOpen by remember { mutableStateOf(false) }
    fun apply(state:TranslationSettingsState){
        promptDraft=translationPromptDraftAfterReload(promptDraft,prompt,state.prompt)
        configs=state.configs;selection=state.selection;style=state.style;prompt=state.prompt
        readerEngine=state.readerEngine;followsDefault=state.followsDefault
        defaultSelection=state.defaultSelection;defaultThinking=state.defaultThinking
        thinking=state.thinking;thinkingOverride=state.thinkingOverride;legacyThinking=state.legacyThinking
    }
    fun currentStylePrompt():String = when(style){
        TRANSLATION_STYLE_DEFAULT -> ""
        TRANSLATION_STYLE_CUSTOM -> normalizeTranslationPrompt(promptDraft ?: prompt)
        else -> translationPresetPrompt(style).orEmpty()
    }
    fun update(failure:String="操作失败，请检查配置或本机存储", action:()->Unit){
        if(busy || confirmGoogle)return
        busy=true;error=""
        scope.launch {
            try {
                val (state,consent)=withContext(Dispatchers.IO){
                    action()
                    val settings=readTranslationSettings(vault)
                    // Consent is independent of the AI snapshot; a read failure must not discard AI settings.
                    val result=try {Result.success(hasGoogleTranslationConsent(vault))}
                        catch(e:CancellationException){throw e}
                        catch(e:Exception){Result.failure<Boolean>(e)}
                    settings to result
                }
                apply(state)
                googleConsent=consent
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=failure}
            finally {busy=false}
        }
    }
    fun chooseEngine(requested:String){
        when(translationEngineChoice(readerEngine,requested,googleConsent?.getOrNull(),busy || confirmGoogle)){
            TranslationEngineChoice.NONE -> Unit
            TranslationEngineChoice.SAVE_AI -> update{vault.write("app",LocalVault.SETTINGS,READER_TRANSLATION_ENGINE_KEY,"ai")}
            TranslationEngineChoice.SAVE_GOOGLE -> update{vault.write("app",LocalVault.SETTINGS,READER_TRANSLATION_ENGINE_KEY,"google")}
            TranslationEngineChoice.CONFIRM_GOOGLE -> confirmGoogle=true
        }
    }
    LaunchedEffect(vault){update{}}
    ReloadOnResume{update{}}
    LaunchedEffect(Unit){
        val saved=withContext(Dispatchers.IO){runCatching{vault.read("app",LocalVault.SETTINGS,TRANSLATION_LANGUAGE_KEY)}.getOrNull()}
        if(saved!=null && saved in TRANSLATION_LANGUAGES)previewLanguage=saved
    }
    LaunchedEffect(style,prompt,promptDraft,selection,thinking){previewOutput="";previewError=""}
    LaunchedEffect(style,readerEngine,busy,promptDraft,prompt){
        // Dirty state, rather than a consumed edit event, survives a cancelled debounce.
        // Presets/Google/busy never write; returning to custom AI resumes the pending edit.
        if(!shouldSaveTranslationPrompt(style,readerEngine,busy,promptDraft,prompt))return@LaunchedEffect
        val draft=promptDraft ?: return@LaunchedEffect
        delay(450)
        val value=normalizeTranslationPrompt(draft)
        try{
            val saved=withContext(Dispatchers.IO){
                runCatching{vault.write("app",LocalVault.SETTINGS,TRANSLATION_PROMPT_KEY,value)}.isSuccess
            }
            if(saved){
                prompt=value
                promptDraft=translationPromptDraftAfterSave(promptDraft,draft,value)
            }else error="保存翻译提示词失败"
        }catch(e:CancellationException){throw e}
    }
    fun runPreview(){
        if(previewWorking || busy)return
        previewError="";previewOutput=""
        val text=previewInput.trim()
        if(text.isEmpty()){previewError="请输入要测试的文本";return}
        val sel=selection
        if(sel==null){previewError="请先在 AI 服务中添加供应商并选择翻译模型";return}
        val promptArg=currentStylePrompt()
        val language=previewLanguage
        previewWorking=true
        scope.launch {
            try{
                val result=withContext(Dispatchers.IO){
                    val current=loadAiTaskSelection(vault,AiTask.TRANSLATION)
                    require(current!=null && current.second==sel.second && current.first.encode()==sel.first.encode()) {
                        "AI 服务配置已变化，请重新选择后测试"
                    }
                    translateText(sel.first.withModel(sel.second),language,text,promptArg)
                }
                previewOutput=result
            }catch(e:CancellationException){throw e}
            catch(e:TranslationHttp){previewError="测试失败（HTTP ${e.status}），请检查地址、模型、Key 和额度"}
            catch(e:java.net.ConnectException){previewError="连接失败，请检查网络或服务地址"}
            catch(e:java.net.SocketTimeoutException){previewError="连接超时，请检查网络"}
            catch(e:org.json.JSONException){previewError="服务返回格式不兼容，无法解析译文"}
            catch(e:IllegalArgumentException){previewError=e.message?.takeIf{it.isNotBlank()}?:"请检查配置"}
            catch(e:Exception){previewError="测试失败，请检查网络或服务配置"}
            finally{previewWorking=false}
        }
    }
    val modelOptions=configs.flatMap{e->e.models.map{e to it}}.distinctBy{it.first.id to it.second}
    val modelLabels=modelOptions.map{(e,m)->"$m · ${e.name}"}
    val defaultLabel=defaultSelection?.let{sel->"${sel.second} · ${sel.first.name}"}
    val translationModelLabels=listOf("跟随默认"+(defaultLabel?.let{" · $it"} ?: ""))+modelLabels
    val explicitIndex=selection?.let{sel->modelOptions.indexOfFirst{it.first.id==sel.first.id && it.second==sel.second}.takeIf{it>=0}}
    val translationModelIndex=when{followsDefault->0; explicitIndex!=null->explicitIndex+1; else->null}
    val thinkingOptions=(if(legacyThinking)listOf("legacy") else emptyList())+listOf("follow")+THINKING_LEVELS.filter{it.first!="default"}.map{it.first}
    val thinkingLabels=(if(legacyThinking)listOf("保留原配置 · ${aiThinkingStrengthLabel(thinking)}") else emptyList())+listOf("跟随全局 · ${aiThinkingStrengthLabel(defaultThinking)}")+
        THINKING_LEVELS.filter{it.first!="default"}.map{it.second}
    val thinkingIndex=if(legacyThinking)0 else thinkingOverride?.let{v->thinkingOptions.indexOf(v).takeIf{it>=0}} ?: 0
    val styleOptions=listOf(TRANSLATION_STYLE_DEFAULT)+TRANSLATION_STYLE_PRESETS.map{it.first}+listOf(TRANSLATION_STYLE_CUSTOM)
    val styleLabels=styleOptions.map{styleLabel(it)}
    val styleIndex=styleOptions.indexOf(style).let{if(it<0)0 else it}
    com.itos.coui.layout.Group(title="阅读页翻译") {
        AiChoiceRow("翻译引擎",listOf("Google 在线翻译","AI 模型"),
            if(readerEngine==null)null else if(readerEngine=="ai")1 else 0,!busy && !confirmGoogle && readerEngine!=null){ idx->
            when(idx){
                0 -> chooseEngine("google")
                1 -> chooseEngine("ai")
            }
        }
        if(readerEngine=="google") {
            T("免 Key，直接由手机请求 Google，可在阅读页顶栏切换目标语言（与 AI 翻译共用语言设置）。使用非正式 GTX 端点，不属于 Google Cloud Translation；可用性和限流可能变化。",13,
                c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=16.dp,vertical=10.dp),lines=10)
        }
        val failed=googleConsent?.isFailure==true
        if(failed || (readerEngine=="google" && googleConsent?.getOrNull()==false)){
            Item(enabled=!busy && !confirmGoogle,onClick={
                if(failed)update{} else chooseEngine("google")
            },trailing={
                Text(text=if(failed)"重试" else "立即启用",kind=CouiTextKind.ItemValue,color=colors.accentOnSurface)
            }){
                Text(text=if(failed)"无法读取 Google 翻译授权" else "Google 在线翻译未授权",kind=CouiTextKind.ItemTitle)
            }
        }
    }
    if(confirmGoogle)Confirm("Google 在线翻译",
        "使用 Google 在线翻译时，待翻译的邮件内容将发送至 Google。请勿翻译不愿向第三方提供的敏感信息。",
        "同意并启用",{confirmGoogle=false}){
        if(confirmGoogle && !busy){
            confirmGoogle=false
            update("无法保存 Google 翻译授权，请重试"){
                vault.atomic {
                    vault.write("app",LocalVault.SETTINGS,GOOGLE_TRANSLATION_CONSENT_KEY,"agreed")
                    vault.write("app",LocalVault.SETTINGS,READER_TRANSLATION_ENGINE_KEY,"google")
                }
            }
        }
    }
    val showLoading=rememberDelayedLoading(readerEngine==null && error.isBlank(),vault)
    if(showLoading) T("正在读取翻译设置…",14,c=colors.onSurfaceVariant,
        m=Modifier.padding(horizontal=24.dp,vertical=12.dp),lines=2)
    if(readerEngine=="ai") {
        if(configs.isEmpty()){
            com.itos.coui.layout.Group(title="AI 服务") {
                Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp)){
                    T("尚未添加 AI 服务。请先添加供应商并选择模型，再使用 AI 翻译。",14,c=colors.onSurfaceVariant,lines=4)
                }
                Item(enabled=!busy,onClick={if(!busy)onOpenAiServices()},trailing={PreferenceArrow()}){
                    Text(text="前往 AI 服务",kind=CouiTextKind.ItemTitle,color=colors.accentOnSurface)
                }
            }
        }else{
            com.itos.coui.layout.Group(title="翻译模型") {
                AiChoiceRow("翻译模型",translationModelLabels,translationModelIndex,!busy,placeholder="未选择"){ idx->
                    if(idx==0) update{saveAiTaskSelection(vault,AiTask.TRANSLATION,null,null)}
                    else modelOptions.getOrNull(idx-1)?.let{(e,m)->update{saveAiTaskSelection(vault,AiTask.TRANSLATION,e.id,m)}}
                }
                com.itos.coui.layout.Divider()
                AiChoiceRow("思考强度",thinkingLabels,thinkingIndex,!busy){ idx->
                    thinkingOptions.getOrNull(idx)?.takeIf{it!="legacy"}?.let{v->
                        update{saveTranslationThinking(vault,v,selection,defaultSelection)}
                    }
                }
            }
        }
        com.itos.coui.layout.Group(title="翻译风格") {
            AiChoiceRow("翻译风格",styleLabels,styleIndex,!busy){ idx->
                update{vault.write("app",LocalVault.SETTINGS,TRANSLATION_STYLE_KEY,styleOptions[idx])}
            }
            if(style==TRANSLATION_STYLE_CUSTOM){
                val cardShape=RoundedCornerShape(16.dp)
                Box(Modifier.fillMaxWidth().padding(horizontal=CouiPageDefaults.rowPadding,vertical=8.dp)
                    .background(colors.card,cardShape).border(1.dp,colors.outlineVariant,cardShape)
                    .padding(horizontal=16.dp,vertical=14.dp)){
                    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Text(text="翻译提示词",kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)
                        com.itos.coui.textfield.TextField(modifier=Modifier.fillMaxWidth(),value=promptDraft ?: prompt,
                            onValueChange={promptDraft=it},enabled=!busy,minLines=2,maxLines=8,
                            contentPadding=PaddingValues(0.dp),placeholder=DEFAULT_TRANSLATION_PROMPT)
                    }
                }
            }
        }
        if(configs.isNotEmpty()){
            MailForm("翻译测试") {
                FoldRow("测试翻译","展开后可输入测试文本，测试当前翻译服务。",testOpen,!busy && selection!=null,
                    onToggle={testOpen=!testOpen}){
                    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),
                        verticalArrangement=Arrangement.spacedBy(8.dp)){
                        T("测试文本将发送到当前选择的 AI 服务，仅用于测试，不会写入译文缓存。",13,
                            c=colors.onSurfaceVariant,lines=4)
                        com.itos.coui.textfield.TextField(modifier=Modifier.fillMaxWidth(),value=previewInput,
                            onValueChange={previewInput=it},enabled=!previewWorking,minLines=3,maxLines=6,
                            contentPadding=PaddingValues(0.dp),placeholder="输入要测试翻译的文本")
                        Action("发送并测试",!previewWorking && !busy,primary=true,modifier=Modifier.fillMaxWidth()){runPreview()}
                        if(previewWorking) T("正在测试…",14,c=colors.onSurfaceVariant)
                        else if(previewError.isNotBlank()) T(previewError,14,c=colors.onSurfaceVariant,lines=4)
                        else if(previewOutput.isNotBlank()){
                            com.itos.coui.layout.Divider()
                            Text(text="测试结果 · $previewLanguage",kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)
                            T(previewOutput,15,c=colors.onSurface,lines=40)
                        }
                    }
                }
            }
        }
    }
    if(error.isNotBlank()) {
        T(error,14,m=Modifier.padding(horizontal=32.dp,vertical=8.dp),lines=4)
        Action("管理或修复 AI 服务",!busy,modifier=Modifier.padding(horizontal=24.dp)){onOpenAiServices()}
        Action("重试",!busy,modifier=Modifier.padding(horizontal=24.dp)){update{}}
    }
    com.itos.coui.layout.Group {
        com.itos.coui.layout.Item(enabled=!busy && readerEngine!=null,onClick={if(!busy && readerEngine!=null)clear=true}) {
            com.itos.coui.text.Text(text="清除译文缓存",kind=com.itos.coui.text.CouiTextKind.ItemTitle)
        }
    }
    if(clear)Confirm("清除译文？","清除所有账户的本地翻译缓存，不删除邮件、草稿和服务配置。","清除",{clear=false}){
        clear=false;update("清除失败，请检查本机存储"){vault.clearTranslations()}
    }
}

@Composable internal fun ProviderEditor(
    vault:LocalVault,initial:Engine?,onChanged:(List<Engine>)->Unit,onBack:()->Unit
){
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    var current by remember { mutableStateOf(initial) }
    var preset by remember { mutableStateOf(initial?.preset ?: "custom") }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var protocol by remember { mutableStateOf(initial?.protocol ?: AI_CHAT) }
    var base by remember { mutableStateOf(initial?.base.orEmpty()) }
    var key by remember { mutableStateOf("") }
    var modelsUrl by remember { mutableStateOf(initial?.modelsUrl.orEmpty()) }
    var models by remember { mutableStateOf(initial?.models ?: emptyList()) }
    var model by remember { mutableStateOf(initial?.model.orEmpty()) }
    var headers by remember { mutableStateOf(initial?.headers ?: emptyList()) }
    var baseOpen by remember { mutableStateOf(false) }
    var baseEdit by remember { mutableStateOf(initial?.base.orEmpty()) }
    var modelsUrlOpen by remember { mutableStateOf(false) }
    var modelsUrlEdit by remember { mutableStateOf(initial?.modelsUrl.orEmpty()) }
    var headersDialog by remember { mutableStateOf(false) }
    var headersDraft by remember { mutableStateOf(listOf<Pair<String,String>>()) }
    var headersError by remember { mutableStateOf("") }
    var keyDialog by remember { mutableStateOf(false) }
    var keyInput by remember { mutableStateOf("") }
    var keyVisible by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var testStatus by remember { mutableStateOf("") }
    var testError by remember { mutableStateOf("") }
    var fetchError by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var removeConfirm by remember { mutableStateOf(false) }
    var removePrompt by remember { mutableStateOf("") }
    var checkingRemoval by remember { mutableStateOf(false) }
    fun clearTest(){testStatus="";testError="";fetchError=""}
    val effectiveKey=key.trim().takeIf{it.isNotEmpty()} ?: current?.key.orEmpty()
    fun currentHeaders():List<Pair<String,String>>{
        val hdr=headers.filter{it.first.isNotBlank()||it.second.isNotBlank()}.map{it.first.trim() to it.second.trim()}
        if(hdr.any{it.first.isEmpty()})throw IllegalArgumentException("请填写请求头名称")
        hdr.forEach{(n,v)->
            if(!validAiHeaderName(n))throw IllegalArgumentException("自定义请求头名称不合法：$n")
            if(!validAiHeaderValue(v))throw IllegalArgumentException("自定义请求头内容不合法：$n")
        }
        return hdr
    }
    fun buildEngine(choices:List<String> = models, preferred:String = model):Engine{
        val hdr=currentHeaders()
        val chosen=preferred.takeIf{it in choices} ?: choices.firstOrNull().orEmpty()
        return Engine.create(name.trim(),base.trim(),chosen,effectiveKey.trim(),
            preset=preset,protocol=protocol,modelsUrl=modelsUrl.trim(),models=choices,headers=hdr,
            id=current?.id ?: java.util.UUID.randomUUID().toString(),
            thinking=current?.thinking ?: "default")
    }
    fun save(close:Boolean){
        if(busy)return
        error="";status="";clearTest()
        val engine=try{buildEngine()}catch(e:IllegalArgumentException){
            error=e.message?.takeIf{it.isNotBlank()}?:"请检查基础 URL、协议、模型和 API Key";return
        }
        busy=true
        scope.launch {
            try{
                val list=withContext(Dispatchers.IO){
                    vault.write("app",LocalVault.CONFIG,engine.id,engine.encode())
                    Engine.all(vault)
                }
                current=engine;key="";onChanged(list)
                if(close)onBack() else status="配置已保存"
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error="保存失败，请检查本机存储"}
            finally{busy=false}
        }
    }
    fun fetch(saveAfter:Boolean){
        if(busy)return
        error="";status="";clearTest()
        val b=base.trim();val k=effectiveKey.trim()
        if(b.isEmpty()){fetchError="请填写基础 URL";return}
        if(k.isEmpty()){fetchError="请填写 API Key";return}
        val hdr=try{currentHeaders()}
            catch(e:IllegalArgumentException){fetchError=e.message?:"自定义请求头格式错误";return}
        busy=true
        scope.launch {
            try{
                val fetched=withContext(Dispatchers.IO){fetchModels(b,k,protocol,modelsUrl.trim(),hdr)}
                // A successful fetch is a complete snapshot for this key, never an append.
                // Validate/save first: failed requests or persistence leave the old list intact.
                val (nextModels,nextModel)=replaceAiModels(fetched,model)
                if(saveAfter){
                    val engine=buildEngine(nextModels,nextModel)
                    val list=withContext(Dispatchers.IO){
                        vault.write("app",LocalVault.CONFIG,engine.id,engine.encode())
                        Engine.all(vault)
                    }
                    models=nextModels;model=nextModel
                    current=engine;key="";onChanged(list)
                    Toast.makeText(context,"已获取并保存 ${nextModels.size} 个模型",Toast.LENGTH_SHORT).show()
                }else{
                    models=nextModels;model=nextModel
                    Toast.makeText(context,"已获取 ${nextModels.size} 个模型",Toast.LENGTH_SHORT).show()
                }
            }catch(e:CancellationException){throw e}
            catch(e:TranslationHttp){fetchError="模型列表请求失败（HTTP ${e.status}），请检查地址、协议、Key 与模型列表端点"}
            catch(e:java.net.ConnectException){fetchError="连接失败，请检查网络或服务地址"}
            catch(e:java.net.SocketTimeoutException){fetchError="连接超时，请检查网络"}
            catch(e:org.json.JSONException){fetchError="模型列表格式不兼容，需要 data 数组和 id 字段"}
            catch(e:IllegalArgumentException){fetchError=e.message?.takeIf{it.isNotBlank()}?:"请检查地址、协议和 API Key"}
            catch(e:Exception){fetchError="无法获取模型，请检查网络或服务配置"}
            finally{busy=false}
        }
    }
    fun test(){
        if(busy)return
        testStatus="";testError=""
        val b=base.trim();val k=effectiveKey.trim()
        if(b.isEmpty()){testError="请填写基础 URL";return}
        if(k.isEmpty()){testError="请填写 API Key";return}
        val hdr=try{currentHeaders()}
            catch(e:IllegalArgumentException){testError="自定义请求头格式错误，请检查名称和内容";return}
        val requestProtocol=protocol
        val requestModelsUrl=modelsUrl.trim()
        busy=true
        scope.launch {
            try{
                // A read-only check of the list endpoint/authentication. Do not build an
                // Engine (which requires a selected model), generate text or save anything.
                val count=withContext(Dispatchers.IO){fetchModels(b,k,requestProtocol,requestModelsUrl,hdr).size}
                testStatus="连接成功 · 获取到${count}个模型"
            }catch(e:CancellationException){throw e}
            catch(e:TranslationHttp){testError="连接测试失败（HTTP ${e.status}），请检查地址、协议、Key 与模型列表端点"}
            catch(e:java.net.ConnectException){testError="连接失败，请检查网络或服务地址"}
            catch(e:java.net.SocketTimeoutException){testError="连接超时，请检查网络"}
            catch(e:org.json.JSONException){testError="模型列表格式不兼容，需要 data 数组和 id 字段"}
            catch(e:IllegalArgumentException){testError="连接配置不合法，请检查地址、协议、API Key 和自定义请求头"}
            catch(e:Exception){testError="连接测试失败，请检查网络或服务配置"}
            finally{busy=false}
        }
    }
    fun prepareRemove(){
        if(busy || checkingRemoval)return
        val target=current ?: return
        error="";status="";clearTest()
        checkingRemoval=true
        scope.launch {
            try{
                val impact=withContext(Dispatchers.IO){readAiServiceRemovalImpact(vault,target.id)}
                removePrompt=if(impact.isEmpty()){
                    "此服务当前未被默认模型或任何功能使用。删除后将移除本地配置和 API Key，已缓存的译文不会被删除。"
                }else{
                    "此服务当前用于：${impact.joinToString("、")}。删除后将移除本地配置和 API Key，相关功能需要重新选择服务；不会修改其他供应商配置，已缓存的译文不会被删除。"
                }
                removeConfirm=true
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error="无法读取当前服务使用情况，请稍后重试"}
            finally{checkingRemoval=false}
        }
    }
    fun remove(){
        if(busy)return
        val target=current ?: return
        busy=true;error="";status="";clearTest()
        scope.launch {
            try{
                val list=withContext(Dispatchers.IO){
                    vault.delete("app",LocalVault.CONFIG,target.id)
                    Engine.all(vault)
                }
                onChanged(list)
                onBack()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error="删除失败，请检查本机存储"}
            finally{busy=false}
        }
    }
    val defaultModelUrl=remember(base){runCatching{aiModelsEndpoint(base.trim()).toString()}.getOrNull()}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        MailForm("供应商") {
            Field("供应商名称",name,!busy,limit=60){name=it}
            AnchorMenuRow("协议",AI_PROTOCOLS.map{it.second},AI_PROTOCOLS.indexOfFirst{it.first==protocol}.coerceAtLeast(0),!busy){ idx->
                protocol=AI_PROTOCOLS[idx].first;status="";error="";clearTest()
            }
            AnchorMenuRow("供应商预设",AI_PRESETS.map{it.label},AI_PRESETS.indexOfFirst{it.id==preset}.let{if(it<0)0 else it},!busy){ idx->
                val p=AI_PRESETS[idx];preset=p.id
                if(p.id!="custom"){
                    protocol=p.protocol;base=p.base;modelsUrl=p.modelsUrl
                    // Expanded inputs have independent confirmation drafts; sync both now.
                    baseEdit=p.base;modelsUrlEdit=p.modelsUrl
                    if(name.isBlank()||AI_PRESETS.any{it.label==name})name=p.label
                }
                status="";error="";clearTest()
            }
            FoldRow("基础 URL",null,baseOpen,!busy,onToggle={ if(!baseOpen){baseEdit=base;baseOpen=true}else{baseOpen=false;baseEdit=base};status="";error="";clearTest() }){
                Field("编辑",baseEdit,!busy,limit=500,keyboard=androidx.compose.ui.text.input.KeyboardType.Uri){baseEdit=it}
                Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Action("默认",!busy,modifier=Modifier.weight(1f)){baseEdit=aiPreset(preset)?.base.orEmpty();status="";error="";clearTest()}
                    Action("确认",!busy,primary=true,modifier=Modifier.weight(1f)){
                        val value=baseEdit.trim()
                        val ok=runCatching{aiEndpoint(value,protocol);aiModelsEndpoint(value,"")}.isSuccess
                        if(!ok)error="请填写 HTTPS（或本机 127.0.0.1／localhost）基础 URL，且不要附带协议端点路径"
                        else{base=value;baseOpen=false;status="";error="";clearTest()}
                    }
                }
            }
            Item(enabled=!busy,onClick={keyInput="";keyVisible=false;keyDialog=true},
                summary={Text(text=if(current!=null)"保存在本地。留空会保留已保存的密钥。" else "保存在本地，不会写入译文缓存或导出。",
                    kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)},
                trailing={PreferenceArrow()}){Text(text="API Key",kind=CouiTextKind.ItemTitle)}
            com.itos.coui.layout.Divider()
            Item(enabled=!busy,onClick={if(!busy)test()},
                summary={Text(text="仅验证模型列表接口及鉴权，不保存配置或更新模型列表，也不保证模型可生成内容。",
                    kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)},
                trailing={PreferenceArrow()}){
                Text(text="测试连接",kind=CouiTextKind.ItemTitle)
            }
            if(testStatus.isNotBlank())T(testStatus,14,c=colors.accentOnSurface,
                m=Modifier.padding(horizontal=16.dp,vertical=4.dp),lines=4)
            if(testError.isNotBlank())T(testError,14,c=colors.onSurfaceVariant,
                m=Modifier.padding(horizontal=16.dp,vertical=4.dp),lines=5)
            com.itos.coui.layout.Divider()
            Item(enabled=!busy,onClick={fetch(true)},
                summary={Text(text="获取模型列表并覆盖当前配置中的旧模型",kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)},
                trailing={PreferenceArrow()}){Text(text="获取并保存模型列表",kind=CouiTextKind.ItemTitle)}
            if(fetchError.isNotBlank())T(fetchError,14,c=colors.onSurfaceVariant,
                m=Modifier.padding(horizontal=16.dp,vertical=4.dp),lines=5)
        }
        MailForm("供应商模型") {
            if(models.isNotEmpty()){
                models.forEachIndexed { idx, m ->
                    if(idx>0) com.itos.coui.layout.Divider()
                    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                        T(m,15,c=colors.onSurface,m=Modifier.weight(1f),lines=1)
                        Box(Modifier.clip(RoundedCornerShape(14.dp)).clickable(enabled=!busy,role=Role.Button){
                            if(!busy){
                                val next=models.filterNot{it==m}
                                models=next
                                if(model==m)model=next.firstOrNull().orEmpty()
                                status="";error="";clearTest()
                            }
                        }.padding(horizontal=10.dp,vertical=6.dp)){
                            T("删除",13,c=Color(0xFFF34848))
                        }
                    }
                }
            }else{
                T("请先获取并保存模型列表。",13,c=colors.onSurfaceVariant,
                    m=Modifier.padding(horizontal=16.dp,vertical=10.dp),lines=2)
            }
        }
        MailForm("高级") {
            FoldRow("模型列表 URL","可选。留空时使用该协议默认的模型列表端点。",modelsUrlOpen,!busy,onToggle={ if(!modelsUrlOpen){modelsUrlEdit=modelsUrl;modelsUrlOpen=true}else{modelsUrlOpen=false;modelsUrlEdit=modelsUrl};status="";error="" }){
                Field("编辑",modelsUrlEdit,!busy,limit=500,keyboard=androidx.compose.ui.text.input.KeyboardType.Uri){modelsUrlEdit=it}
                Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Action("默认",!busy,modifier=Modifier.weight(1f)){modelsUrlEdit="";status="";error=""}
                    Action("确认",!busy,primary=true,modifier=Modifier.weight(1f)){
                        val value=modelsUrlEdit.trim()
                        val ok=value.isEmpty() || runCatching{aiModelsEndpoint("",value)}.isSuccess
                        if(!ok)error="模型列表 URL 需为 HTTPS（或本机 HTTP），且不能带查询参数"
                        else{modelsUrl=value;modelsUrlOpen=false;status="";error=""}
                    }
                }
            }
            com.itos.coui.layout.Divider()
            Item(enabled=!busy,onClick={headersDraft=headers;headersError="";headersDialog=true},
                summary={Text(text="可选。随每次请求发送的额外 HTTP 请求头；同名时覆盖内置请求头。",
                    kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)},
                trailing={PreferenceArrow()}){Text(text="自定义请求头",kind=CouiTextKind.ItemTitle)}
        }
        Dialog(visible=headersDialog,title="自定义请求头",material=CouiDialogDefaults.material(CouiTheme.isDark),onDismissRequest={headersDialog=false},
                confirmAction=CouiDialogAction("确认",style=CouiDialogActionStyle.Primary,onClick={
                    val list=headersDraft.filter{it.first.isNotBlank()||it.second.isNotBlank()}.map{it.first.trim() to it.second.trim()}
                    val err=when{
                        list.any{it.first.isEmpty()}->"请填写请求头名称"
                        else->list.firstNotNullOfOrNull{(n,v)->
                            if(!validAiHeaderName(n))"自定义请求头名称不合法：$n"
                            else if(!validAiHeaderValue(v))"自定义请求头内容不合法：$n"
                            else null
                        }
                    }
                    if(err!=null)headersError=err
                    else{headers=list;headersDialog=false;headersError="";status="";error="";clearTest()}
                }),
                dismissAction=CouiDialogAction("取消",{headersDialog=false})){
                Column(Modifier.fillMaxWidth().padding(horizontal=CouiDialogDefaults.contentPadding).padding(bottom=18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    headersDraft.forEachIndexed { idx, entry ->
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                            Box(Modifier.weight(1f)){RoundedField(entry.first,"请求头名称",!busy){ v->headersDraft=headersDraft.toMutableList().also{it[idx]=v to entry.second} }}
                            Box(Modifier.weight(1f)){RoundedField(entry.second,"请求头值",!busy){ v->headersDraft=headersDraft.toMutableList().also{it[idx]=entry.first to v} }}
                            Box(Modifier.size(36.dp).clickable(enabled=!busy,role=Role.Button){headersDraft=headersDraft.toMutableList().also{it.removeAt(idx)};headersError=""},contentAlignment=Alignment.Center){
                                Icon(Modifier.size(20.dp),trashHeaderIcon,contentDescription="删除请求头",tint=colors.onSurface)
                            }
                        }
                    }
                    if(headersError.isNotBlank())T(headersError,13,c=colors.onSurfaceVariant,lines=3)
                    Box(Modifier.fillMaxWidth().clickable(enabled=!busy,role=Role.Button){headersDraft=headersDraft+("" to "");headersError=""},contentAlignment=Alignment.Center){
                        Text(text="＋ 添加请求头",kind=CouiTextKind.ItemTitle,color=colors.accentOnSurface,modifier=Modifier.padding(vertical=10.dp))
                    }
                }
        }
        Dialog(visible=keyDialog,title="API Key",material=CouiDialogDefaults.material(CouiTheme.isDark),onDismissRequest={keyDialog=false},
                confirmAction=CouiDialogAction("确认",style=CouiDialogActionStyle.Primary,onClick={
                    val value=keyInput.trim()
                    if(value.isNotEmpty()){key=value;status="";error="";clearTest()}
                    keyDialog=false;keyInput=""
                }),
                dismissAction=CouiDialogAction("取消",{keyDialog=false;keyInput=""})){
                val keyShape=RoundedCornerShape(14.dp)
                Box(Modifier.fillMaxWidth().padding(horizontal=CouiDialogDefaults.contentPadding).padding(bottom=18.dp).background(colors.card,keyShape).border(1.dp,colors.outlineVariant,keyShape).padding(horizontal=8.dp,vertical=2.dp)){
                    com.itos.coui.textfield.TextField(modifier=Modifier.fillMaxWidth(),value=keyInput,onValueChange={keyInput=it},
                        enabled=!busy,minLines=1,maxLines=1,contentPadding=PaddingValues(horizontal=4.dp,vertical=12.dp),
                        placeholder="API Key",
                        visualTransformation=if(keyVisible)VisualTransformation.None else PasswordVisualTransformation(),
                        trailing={
                            Box(Modifier.size(40.dp).clickable(enabled=!busy,role=Role.Button){keyVisible=!keyVisible},contentAlignment=Alignment.Center){
                                Icon(Modifier.size(20.dp),if(keyVisible)eyeIcon else eyeOffIcon,contentDescription=if(keyVisible)"隐藏密钥" else "显示密钥",tint=colors.onSurfaceVariant)
                            }
                        })
                }
            }
        if(removeConfirm)Confirm("移除此服务？",removePrompt,"移除",{removeConfirm=false}){
            removeConfirm=false;remove()
        }
        if(status.isNotBlank())T(status,14,c=colors.accentOnSurface,m=Modifier.padding(horizontal=24.dp,vertical=4.dp),lines=4)
        if(error.isNotBlank())T(error,14,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=24.dp,vertical=4.dp),lines=5)
        FormActions {
            Action(if(busy)"处理中…" else "保存配置",!busy,primary=true,modifier=Modifier.fillMaxWidth()){save(true)}
            if(current!=null){
                Box(Modifier.fillMaxWidth().height(44.dp)
                    .clickable(enabled=!busy && !checkingRemoval,role=Role.Button){
                        if(!busy && !checkingRemoval)prepareRemove()
                    },
                    contentAlignment=Alignment.Center){
                    T(if(checkingRemoval)"正在检查使用情况…" else "移除此服务",15,c=Color(0xFFF34848))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

private data class TranslationPanelConfiguration(
    val snapshot:AiConfigurationSnapshot,val style:String,val thinking:String,val revision:Long,
)

@Composable internal fun TranslationPanel(vault:LocalVault,acc:Account,source:String,html:String?,size:Int,
                                          defaultLanguage:String,applyDraft:((String)->Unit)?=null){
    val scope=rememberCoroutineScope()
    var engines by remember(vault) {mutableStateOf(emptyList<Engine>())}
    var selection by remember(vault) {mutableStateOf<Pair<Engine,String>?>(null)}
    var loaded by remember(vault) {mutableStateOf(false)}
    var configRevision by remember(vault) {mutableStateOf(-1L)}
    var stylePrompt by remember(vault) {mutableStateOf("")}
    var thinking by remember(vault) {mutableStateOf("default")}
    var language by remember {mutableStateOf(defaultLanguage)}
    var output by remember {mutableStateOf<Translated?>(null)}
    var outputEngine by remember {mutableStateOf<Engine?>(null)}
    var outputRevision by remember {mutableStateOf(-1L)}
    var both by remember {mutableStateOf(false)};var plain by remember {mutableStateOf(false)}
    var working by remember {mutableStateOf(false)}
    var replace by remember {mutableStateOf(false)};var error by remember {mutableStateOf("")}
    var sequence by remember {mutableIntStateOf(0)}
    var requestJob by remember {mutableStateOf<Job?>(null)}
    var reloadJob by remember {mutableStateOf<Job?>(null)}
    var reloadSequence by remember {mutableIntStateOf(0)}
    val engine=remember(engines,selection){translationPanelSelection(engines,selection)}
    val latestEngine by rememberUpdatedState(engine)
    val latestSource by rememberUpdatedState(source)
    val latestHtml by rememberUpdatedState(html)
    val latestOwner by rememberUpdatedState(acc.owner)
    val latestLanguage by rememberUpdatedState(language)
    val latestApplyDraft by rememberUpdatedState(applyDraft)

    fun discard() {
        sequence++;requestJob?.cancel();requestJob=null;working=false
        output=null;outputEngine=null;outputRevision=-1L;replace=false
    }
    fun verify(expected:Engine,revision:Long) = vault.configurationMemory.locked {
        check(translationConfigurationIsCurrent(revision,vault.configurationMemory.revision,
            expected,Engine.all(vault))) { "AI 服务配置已变化，请重新选择后翻译" }
        validateTranslationEngine(expected)
    }
    fun reload() {
        discard()
        reloadJob?.cancel()
        val token=++reloadSequence
        reloadJob=scope.launch {
            try {
                val data=withContext(Dispatchers.IO){vault.configurationMemory.locked {
                    val snapshot=loadAiConfiguration(vault)
                    TranslationPanelConfiguration(snapshot,loadStylePrompt(vault),loadThinking(vault),
                        vault.configurationMemory.revision)
                }}
                if(token!=reloadSequence)return@launch
                val next=data.snapshot
                selection=if(!loaded)next.tasks.getValue(AiTask.TRANSLATION).selection
                    else reloadTranslationPanelSelection(next.engines,selection,data.thinking)
                engines=next.engines;stylePrompt=data.style;thinking=data.thinking
                configRevision=data.revision;loaded=true;error=""
            }catch(e:CancellationException){throw e}
            catch(_:Exception){if(token==reloadSequence){selection=null;error="无法读取翻译配置，请在设置 → AI 服务中管理或修复"}}
        }
    }
    fun loadOutput(cacheOnly:Boolean) {
        val chosen=engine ?: return
        discard()
        val token=sequence
        val revision=configRevision
        val owner=acc.owner;val input=source;val markup=html;val target=language;val prompt=stylePrompt
        plain=false;both=false;working=true;error=""
        requestJob=scope.launch {
            try {
                val result=withContext(Dispatchers.IO){
                    verify(chosen,revision)
                    val translated=translate(vault,owner,chosen,target,input,markup,cacheOnly,prompt,
                        verifyConfiguration={verify(chosen,revision)})
                    verify(chosen,revision)
                    translated
                }
                ensureActive()
                if(token==sequence && vault.configurationMemory.revision==revision &&
                    latestEngine?.encode()==chosen.encode() && latestOwner==owner &&
                    latestSource==input && latestHtml==markup && latestLanguage==target) {
                    output=result;outputEngine=chosen;outputRevision=revision
                }
            }catch(e:CancellationException){throw e}
            catch(e:TranslationHttp){if(token==sequence)error="服务返回 HTTP ${e.status}，请检查地址、模型、Key 和额度"}
            catch(_:Exception){if(token==sequence)error="翻译未完成：配置可能已变化，或网络、文本及缓存无效。请重新选择服务后重试，原文未改变。"}
            finally {if(token==sequence)working=false}
        }
    }
    DisposableEffect(vault){onDispose{sequence++;reloadSequence++;requestJob?.cancel();reloadJob?.cancel()}}
    LaunchedEffect(vault){reload()}
    ReloadOnResume{reload()}
    LaunchedEffect(engine,language,source,html,stylePrompt,acc.owner){
        discard()
        // Cache-only reads never upload content. Network generation remains an explicit action.
        if(engine!=null)loadOutput(true)
    }
    val choices=engines.flatMap{e->e.models.map{e to it}}
    val selected=engine?.let{chosen->
        choices.indexOfFirst{it.first.id==chosen.id && it.second==chosen.model}.takeIf{it>=0}
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        T("应用内翻译 · AI",14,true)
        if(engines.isEmpty())T("在「设置 → AI 服务」中添加自己的 AI 服务。",14,c=colors.onSurfaceVariant,lines=3)
        else {
            AiChoiceRow("翻译模型",choices.map{(e,m)->"${e.name} · $m"},selected,!working,
                placeholder="请明确选择服务和模型") { index ->
                if(!working)choices.getOrNull(index)?.let{(e,m)->
                    discard();selection=e.withModel(m,thinking) to m;error=""
                }
            }
            if(engine==null)T("当前选择已失效，请重新选择服务和模型。不会自动切换到其他服务。",14,c=colors.onSurfaceVariant,lines=3)
            com.itos.coui.layout.Divider()
            ChoiceRow("目标语言",TRANSLATION_LANGUAGES,TRANSLATION_LANGUAGES.indexOf(language),!working){language=TRANSLATION_LANGUAGES[it]}
            if(working)T("正在处理…",14,c=colors.onSurfaceVariant)
            else if(output==null)Action("翻译为$language",enabled=engine!=null,primary=true){loadOutput(false)}
        }
        if(error.isNotBlank()) {
            T(error,14,c=colors.onSurfaceVariant,lines=5)
            Action("重新读取配置",!working){reload()}
        }
        output?.let { result->
            val markup=if(both)result.dualHtml else result.html
            MailSegments(listOf("译文", "双语对照"), if (both) 1 else 0) { both = it == 1 }
            if (markup != null) Action(if (plain) "显示排版" else "纯文本") { plain = !plain }
            if(!plain && markup!=null) HtmlReader(markup,size,acc.owner,vault){plain=true}
            else SelectionContainer{T(if(both)result.both else result.text,size,lines=Int.MAX_VALUE)}
            if(applyDraft!=null)Action("将译文用于草稿",!working){replace=true}
        }
    }
    if(replace)Confirm("替换草稿正文？","只替换正文，不会发送邮件。","替换",{replace=false}){
        replace=false
        val result=output;val chosen=outputEngine;val revision=outputRevision
        val token=sequence;val owner=acc.owner;val input=source;val markup=html;val target=language
        if(result!=null && chosen!=null && !working){
            working=true
            requestJob=scope.launch {
                try {
                    withContext(Dispatchers.IO){verify(chosen,revision)}
                    ensureActive()
                    if(token==sequence && output===result && vault.configurationMemory.revision==revision &&
                        latestOwner==owner && latestSource==input && latestHtml==markup && latestLanguage==target) {
                        latestApplyDraft?.invoke(result.text)
                    }
                }catch(e:CancellationException){throw e}
                catch(_:Exception){if(token==sequence){output=null;error="服务配置已变化，未替换草稿，请重新翻译"}}
                finally {if(token==sequence)working=false}
            }
        }
    }
}



@Composable private fun FoldRow(title:String,subtitle:String?,open:Boolean,enabled:Boolean,onToggle:()->Unit,content:@Composable ColumnScope.() -> Unit){
    val rotation by animateFloatAsState(if(open)180f else 0f,label="FoldRow arrow")
    Item(enabled=enabled,onClick=onToggle,
        summary=subtitle?.let{ hint->{ Text(text=hint,kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant) } },
        trailing={
            Icon(Modifier.size(16.dp).graphicsLayer{rotationZ=rotation},detailChevron,
                contentDescription=null,tint=if(open)colors.accentOnSurface else colors.onSurfaceVariant)
        }){Text(text=title,kind=CouiTextKind.ItemTitle)}
    AnimatedVisibility(visible=open,
        enter=expandVertically(animationSpec=tween(240,easing=FastOutSlowInEasing))+fadeIn(tween(240)),
        exit=shrinkVertically(animationSpec=tween(220,easing=FastOutSlowInEasing))+fadeOut(tween(180))){
        val requester=remember{BringIntoViewRequester()}
        LaunchedEffect(open){
            if(open){
                delay(180);val _ = runCatching{requester.bringIntoView()}
                delay(300);val _ = runCatching{requester.bringIntoView()}
            }
        }
        Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester),content=content)
    }
}

@Composable private fun RoundedField(value:String,placeholder:String,enabled:Boolean,onChange:(String)->Unit){
    val shape=RoundedCornerShape(12.dp)
    Box(Modifier.fillMaxWidth().background(colors.card,shape).border(1.dp,colors.outlineVariant,shape)){
        com.itos.coui.textfield.TextField(modifier=Modifier.fillMaxWidth(),value=value,onValueChange=onChange,
            enabled=enabled,minLines=1,maxLines=1,
            contentPadding=PaddingValues(horizontal=12.dp,vertical=10.dp),placeholder=placeholder)
    }
}

private fun uiStroke(name:String,path:String,width:Float=1.8f)=ImageVector.Builder(name,24.dp,24.dp,24f,24f).addPath(
    pathData=PathParser().parsePathString(path).toNodes(),stroke=SolidColor(Color.Black),strokeLineWidth=width,
    strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
private val eyeIcon by lazy{uiStroke("Eye","M2 12Q12 4 22 12Q12 20 2 12Z M12 9A3 3 0 1 1 12 15A3 3 0 1 1 12 9Z")}
private val eyeOffIcon by lazy{uiStroke("EyeOff","M3 3L21 21 M2 12Q7 6.5 12 6.5Q17 6.5 22 12 M7 16.2Q9.4 17.5 12 17.5Q14.6 17.5 17 16.2")}
private val trashHeaderIcon by lazy{uiStroke("TrashHeader","M3 6H21 M9 6V3H15V6 M5 6L6 20Q6 21 8 21H16Q18 21 18 20L19 6 M10 10V17 M14 10V17")}

// Right-anchored COUI menu row: current value stays visible, popup opens beside the row.
@Composable internal fun AnchorMenuRow(
    title:String, labels:List<String>, selected:Int, enabled:Boolean, onSelect:(Int)->Unit
){
    if(labels.isEmpty())return
    val safe=selected.coerceIn(labels.indices)
    val anchor=rememberCouiMenuAnchor()
    val source=remember{MutableInteractionSource()}
    val palette=CouiPageDefaults.themeColors()
    var expanded by remember{mutableStateOf(false)}
    val pressed by source.collectIsPressedAsState()
    val active=pressed || expanded
    val buttonShape=RoundedCornerShape(18.dp)
    Box(Modifier.fillMaxWidth()){
        Item(modifier=Modifier.fillMaxWidth(),
            trailing={
                Row(Modifier.couiMenuAnchor(anchor)
                        .clip(buttonShape)
                        .background(if(active) colors.accentOnSurface.copy(alpha=.12f) else Color.Transparent,buttonShape)
                        .clickable(enabled=enabled,interactionSource=source,indication=null,role=Role.Button){
                            if(enabled)anchor.open{expanded=true}
                        }.padding(horizontal=12.dp,vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center){
                    Text(text=labels[safe],kind=CouiTextKind.ItemValue,
                        color=if(enabled) colors.accentOnSurface else palette.summary.copy(alpha=.38f),
                        modifier=Modifier.widthIn(max=168.dp),maxLines=2,overflow=TextOverflow.Ellipsis)
                    PreferenceArrow(popup=true)
                }
            }){Text(text=title,kind=CouiTextKind.ItemTitle,color=palette.title,maxLines=2)}
        val baseStyle=CouiMenuDefaults.style(CouiTheme.isDark)
        val menuStyle=baseStyle.copy(itemTextStyle=baseStyle.itemTextStyle.copy(color=colors.accentOnSurface))
        Menu(expanded=enabled && expanded,anchor=anchor,style=menuStyle,onDismissRequest={expanded=false},
            items=labels.mapIndexed{i,label->CouiMenuItem(i,label,selected=i==safe)},
            onItemClick={ item-> expanded=false; onSelect(item.value) })
    }
}