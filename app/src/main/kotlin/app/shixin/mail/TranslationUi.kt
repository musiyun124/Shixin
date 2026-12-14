package app.shixin.mail

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun TranslationSettings(vault:LocalVault){
    val scope=rememberCoroutineScope()
    var configs by remember { mutableStateOf(emptyList<Engine>()) }
    var name by remember { mutableStateOf("") }; var base by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }; var key by remember { mutableStateOf("") }
    var models by remember{mutableStateOf(emptyList<String>())};var picking by remember{mutableStateOf(false)}
    var error by remember { mutableStateOf("") };var busy by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) };var clear by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Engine?>(null) }
    fun update(action:()->Unit){
        busy=true;error=""
        scope.launch {
            try {configs=withContext(Dispatchers.IO){action();Engine.all(vault)}}
            catch(e:Exception){error="操作失败，请检查配置或本机存储"}
            finally {busy=false}
        }
    }
    LaunchedEffect(Unit){update{}}
    com.itos.coui.layout.Group(title="AI 服务",footer="点击翻译时使用所选的 OpenAI 兼容服务。"){
    configs.forEach { e->
        com.itos.coui.layout.Item(summary={com.itos.coui.text.Text(text=e.model,kind=com.itos.coui.text.CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)},trailing={Action("移除",!busy){deleting=e}}){com.itos.coui.text.Text(text=e.name,kind=com.itos.coui.text.CouiTextKind.ItemTitle)}
        com.itos.coui.layout.Divider()
    }
    com.itos.coui.layout.Item(enabled=!busy,onClick={expanded=!expanded;models=emptyList();model="";picking=false;key="";error=""}){com.itos.coui.text.Text(text=if(expanded)"取消添加" else "＋  添加 AI 服务",kind=com.itos.coui.text.CouiTextKind.ItemTitle,color=colors.accentOnSurface)}
    }
    if (expanded) MailForm("服务配置", footer = "支持 HTTPS 服务和本机网关，例如 http://127.0.0.1:3425/v1。") {
        Field("服务名称（可选）",name,!busy,limit=60){name=it}
        Field("Base URL",base,!busy,limit=500,keyboard=androidx.compose.ui.text.input.KeyboardType.Uri){base=it;models=emptyList();model=""}
        Field("API Key",key,!busy,password=true){key=it;model="";models=emptyList()}
        FormActions {
            Action(if(busy)"处理中…" else "拉取模型",!busy && base.isNotBlank() && key.isNotBlank(),modifier=Modifier.fillMaxWidth()){
                busy=true;error="";model="";models=emptyList()
                val url=base.trim();val secret=key.trim()
                scope.launch{
                    try {
                        models=withContext(Dispatchers.IO){fetchModels(url,secret)}
                        if(models.isEmpty())error="未返回可用模型" else picking=true
                    }catch(e:TranslationHttp){error="模型列表请求失败（HTTP ${e.status}），请检查地址、Key 和 /models 支持情况"}
                    catch(e:java.net.ConnectException){error="连接失败，请检查网关是否已启动、端口是否正确"}
                    catch(e:java.net.SocketTimeoutException){error="网关响应超时"}
                    catch(e:org.json.JSONException){error="模型列表格式不兼容，需要 data 数组和 id 字段"}
                    catch(e:IllegalArgumentException){error="请检查地址和 Key，HTTP 仅限本机 127.0.0.1 或 localhost"}
                    catch(e:Exception){error="无法获取模型，请检查网络或网关配置"}
                    finally{busy=false}
                }
            }
            if(models.isNotEmpty()){
                Action(model.ifEmpty{"选择模型"},!busy,modifier=Modifier.fillMaxWidth()){picking=true}
                MailChoices(picking,"选择翻译模型",models,models.indexOf(model),{picking=false}){model=models[it]}
            }
            Action("保存配置",!busy && model in models,primary=true,modifier=Modifier.fillMaxWidth()){
                val engine=runCatching{Engine.create(name.trim(),base.trim(),model.trim(),key.trim())}.getOrNull()
                if(engine==null)error="请填写 HTTPS 或本机网关地址、模型和 Key，地址不要带 /chat/completions 或查询参数。"
                else{
                    update { vault.write("app",LocalVault.CONFIG,engine.id,engine.encode()) }
                    name="";model="";key="";base="";expanded=false;models=emptyList()
                }
            }
        }
    }
    if (error.isNotBlank()) T(error, 14, m = Modifier.padding(horizontal = 32.dp, vertical = 8.dp), lines = 4)
    com.itos.coui.layout.Group {
        com.itos.coui.layout.Item(enabled = !busy, onClick = { clear = true }) {
            com.itos.coui.text.Text(text = "清除译文缓存", kind = com.itos.coui.text.CouiTextKind.ItemTitle)
        }
    }
    if(clear)Confirm("清除译文？","清除所有账户的本地翻译缓存，不删除邮件、草稿和服务配置。","清除",{clear=false}){
        clear=false;update{vault.clearTranslations()}
    }
    deleting?.let{e->Confirm("移除 ${e.name}？","将删除这份本地服务配置和 Key。已缓存的译文可使用清除缓存功能删除。","移除",{deleting=null}){
        deleting=null;update{vault.delete("app",LocalVault.CONFIG,e.id)}
    }}
}

@Composable internal fun TranslationPanel(vault:LocalVault,acc:Account,source:String,html:String?,size:Int,
                                          defaultLanguage:String,applyDraft:((String)->Unit)?=null){
    val scope=rememberCoroutineScope()
    var engines by remember {mutableStateOf(emptyList<Engine>())}
    var selected by remember {mutableIntStateOf(0)}
    var language by remember {mutableStateOf(defaultLanguage)}
    var output by remember {mutableStateOf<Translated?>(null)}
    var both by remember {mutableStateOf(false)};var plain by remember {mutableStateOf(false)}
    var working by remember {mutableStateOf(false)}
    var replace by remember {mutableStateOf(false)};var error by remember {mutableStateOf("")}
    val engine=engines.getOrNull(selected)
    LaunchedEffect(Unit){
        try{engines=withContext(Dispatchers.IO){Engine.all(vault)}}catch(e:Exception){error="无法读取翻译配置"}
    }
    LaunchedEffect(engine,language,source,html){
        output=null;plain=false;both=false
        if(engine!=null){
            working=true;error=""
            try { output=translate(vault,acc.owner,engine,language,source,html,true) }
            catch(e:CancellationException){throw e}
            catch(e:Exception){error="缓存无法读取，请在设置中清除译文后重试"}
            finally {working=false}
        }
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        T("应用内翻译 · AI",14,true)
        if(engine==null)T("在「设置 → 邮件翻译」中添加自己的 AI 服务。",14,c=colors.onSurfaceVariant,lines=3)
        else{
            val languages=remember { listOf("简体中文","英语","日语","繁体中文") }
            ChoiceRow("翻译服务", engines.map { "${it.name} · ${it.model}" }, selected, !working) { selected=it }
            com.itos.coui.layout.Divider()
            ChoiceRow("目标语言", languages, languages.indexOf(language), !working) { language=languages[it] }
            if(working) T("正在处理…",14,c=colors.onSurfaceVariant)
            else if(output==null) Action("翻译为$language", primary=true){
            working=true;error=""
            scope.launch {
                try {output=translate(vault,acc.owner,engine,language,source,html,false)}
                catch(e:CancellationException){throw e}
                catch(e:TranslationHttp){error="服务返回 HTTP ${e.status}，请检查地址、模型、Key 和额度"}
                catch(e:Exception){error="翻译失败，可能是网络、文本过长、占位符变化或模型未返回预期格式。原文未改变。"}
                finally {working=false}
            }
        }
        }
        if(error.isNotBlank())T(error,14,c=colors.onSurfaceVariant,lines=5)
        output?.let { result->
            val markup=if(both)result.dualHtml else result.html
            MailSegments(listOf("译文", "双语对照"), if (both) 1 else 0) { both = it == 1 }
            if (markup != null) Action(if (plain) "显示排版" else "纯文本") { plain = !plain }
            if(!plain && markup!=null) HtmlReader(markup,size){plain=true}
            else SelectionContainer{T(if(both)result.both else result.text,size,lines=Int.MAX_VALUE)}
            if(applyDraft!=null)Action("将译文用于草稿"){replace=true}
        }
    }
    if(replace)Confirm("替换草稿正文？","只替换正文，不会发送邮件。","替换",{replace=false}){
        replace=false;output?.let{applyDraft?.invoke(it.text)}
    }
}
