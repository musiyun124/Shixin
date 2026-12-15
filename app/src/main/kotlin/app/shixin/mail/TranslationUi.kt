package app.shixin.mail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun TranslationSettings(vault:LocalVault){
    val scope=rememberCoroutineScope()
    var configs by remember { mutableStateOf(emptyList<Engine>()) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Engine?>(null) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Engine?>(null) }
    fun update(action:()->Unit){
        busy=true;error=""
        scope.launch {
            try {configs=withContext(Dispatchers.IO){action();Engine.all(vault)}}
            catch(e:Exception){error="操作失败，请检查配置或本机存储"}
            finally {busy=false}
        }
    }
    LaunchedEffect(Unit){update{}}
    if(adding||editing!=null){
        key(adding,editing?.id){
            ProviderEditor(vault,if(adding) null else editing,
                onChanged={configs=it},
                onBack={if(!busy){adding=false;editing=null}})
        }
        return
    }
    com.itos.coui.layout.Group(title="AI 服务",footer="点击翻译时使用所选配置及其默认模型；支持 OpenAI Chat Completions、OpenAI Responses 和 Anthropic Messages。") {
        configs.forEach { e->
            key(e.id){
                com.itos.coui.layout.Item(enabled=!busy,onClick={ if(!busy){editing=e} },
                    summary={com.itos.coui.text.Text(text=e.model+" · "+aiProtocolLabel(e.protocol)+(if(e.models.size>1)" · ${e.models.size} 个模型" else ""),
                        kind=com.itos.coui.text.CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)},
                    trailing={Action("移除",!busy){deleting=e}}) {
                    com.itos.coui.text.Text(text=e.name,kind=com.itos.coui.text.CouiTextKind.ItemTitle)
                }
                com.itos.coui.layout.Divider()
            }
        }
        com.itos.coui.layout.Item(enabled=!busy,onClick={ if(!busy){error="";adding=true;editing=null} }){
            com.itos.coui.text.Text(text="＋  添加 AI 服务",kind=com.itos.coui.text.CouiTextKind.ItemTitle,color=colors.accentOnSurface)
        }
    }
    if(error.isNotBlank()) T(error,14,m=Modifier.padding(horizontal=32.dp,vertical=8.dp),lines=4)
    com.itos.coui.layout.Group {
        com.itos.coui.layout.Item(enabled=!busy,onClick={clear=true}) {
            com.itos.coui.text.Text(text="清除译文缓存",kind=com.itos.coui.text.CouiTextKind.ItemTitle)
        }
    }
    if(clear)Confirm("清除译文？","清除所有账户的本地翻译缓存，不删除邮件、草稿和服务配置。","清除",{clear=false}){
        clear=false;update{vault.clearTranslations()}
    }
    deleting?.let{e->Confirm("移除 ${e.name}？","将删除这份本地服务配置和 Key。已缓存的译文可使用清除缓存功能删除。","移除",{deleting=null}){
        deleting=null;update{vault.delete("app",LocalVault.CONFIG,e.id)}
    }}
}

@Composable private fun ProviderEditor(
    vault:LocalVault,initial:Engine?,onChanged:(List<Engine>)->Unit,onBack:()->Unit
){
    val scope=rememberCoroutineScope()
    var current by remember { mutableStateOf(initial) }
    var preset by remember { mutableStateOf(initial?.preset ?: "custom") }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var protocol by remember { mutableStateOf(initial?.protocol ?: AI_CHAT) }
    var base by remember { mutableStateOf(initial?.base.orEmpty()) }
    var key by remember { mutableStateOf("") }
    var modelsUrl by remember { mutableStateOf(initial?.modelsUrl.orEmpty()) }
    var models by remember { mutableStateOf(initial?.models ?: emptyList()) }
    var model by remember { mutableStateOf(initial?.model.orEmpty()) }
    var headersText by remember { mutableStateOf(initial?.headers?.joinToString("\n"){"${it.first}: ${it.second}"}.orEmpty()) }
    var addOpen by remember { mutableStateOf(false) }
    var newModel by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val effectiveKey=key.trim().takeIf{it.isNotEmpty()} ?: current?.key.orEmpty()
    fun buildEngine():Engine{
        val hdr=parseAiHeaders(headersText).map{it.name to it.value}
        return Engine.create(name.trim(),base.trim(),model.trim(),effectiveKey.trim(),
            preset=preset,protocol=protocol,modelsUrl=modelsUrl.trim(),models=models,headers=hdr,
            id=current?.id ?: java.util.UUID.randomUUID().toString())
    }
    fun save(close:Boolean){
        if(busy)return
        error="";status=""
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
            }catch(e:Exception){error="保存失败，请检查本机存储"}
            finally{busy=false}
        }
    }
    fun fetch(saveAfter:Boolean){
        if(busy)return
        error="";status=""
        val b=base.trim();val k=effectiveKey.trim()
        if(b.isEmpty()){error="请填写基础 URL";return}
        if(k.isEmpty()){error="请填写 API Key";return}
        val hdr=try{parseAiHeaders(headersText).map{it.name to it.value}}
            catch(e:IllegalArgumentException){error=e.message?:"自定义请求头格式错误";return}
        busy=true
        scope.launch {
            try{
                val fetched=withContext(Dispatchers.IO){fetchModels(b,k,protocol,modelsUrl.trim(),hdr)}
                if(fetched.isEmpty()){error="服务未返回可用模型";return@launch}
                models=cleanAiModels(models+fetched)
                if(model !in models)model=models.first()
                status="已获取 ${fetched.size} 个模型"
                if(saveAfter){
                    val engine=try{buildEngine()}catch(e:IllegalArgumentException){null}
                    if(engine!=null){
                        val list=withContext(Dispatchers.IO){
                            vault.write("app",LocalVault.CONFIG,engine.id,engine.encode())
                            Engine.all(vault)
                        }
                        current=engine;key="";onChanged(list);status="已获取并保存 ${fetched.size} 个模型"
                    }else status="已获取 ${fetched.size} 个模型，请补全默认模型和 Key 后保存配置"
                }
            }catch(e:TranslationHttp){error="模型列表请求失败（HTTP ${e.status}），请检查地址、协议、Key 与模型列表端点"}
            catch(e:java.net.ConnectException){error="连接失败，请检查网络或服务地址"}
            catch(e:java.net.SocketTimeoutException){error="连接超时，请检查网络"}
            catch(e:org.json.JSONException){error="模型列表格式不兼容，需要 data 数组和 id 字段"}
            catch(e:IllegalArgumentException){error=e.message?.takeIf{it.isNotBlank()}?:"请检查地址、协议和 API Key"}
            catch(e:Exception){error="无法获取模型，请检查网络或服务配置"}
            finally{busy=false}
        }
    }
    fun test(){
        if(busy)return
        error="";status=""
        val b=base.trim();val k=effectiveKey.trim()
        if(b.isEmpty()){error="请填写基础 URL";return}
        if(k.isEmpty()){error="请填写 API Key";return}
        val hdr=try{parseAiHeaders(headersText).map{it.name to it.value}}
            catch(e:IllegalArgumentException){error=e.message?:"自定义请求头格式错误";return}
        busy=true
        scope.launch {
            try{
                val fetched=withContext(Dispatchers.IO){fetchModels(b,k,protocol,modelsUrl.trim(),hdr)}
                status="连接成功 · 返回 ${fetched.size} 个模型"
            }catch(e:TranslationHttp){error="测试失败（HTTP ${e.status}），请检查地址、协议、Key 与模型列表端点"}
            catch(e:java.net.ConnectException){error="连接失败，请检查网络或服务地址"}
            catch(e:java.net.SocketTimeoutException){error="连接超时，请检查网络"}
            catch(e:org.json.JSONException){error="连接成功但响应格式不兼容，需要 data 数组"}
            catch(e:IllegalArgumentException){error=e.message?.takeIf{it.isNotBlank()}?:"请检查地址、协议和 API Key"}
            catch(e:Exception){error="测试连接失败，请检查网络或服务配置"}
            finally{busy=false}
        }
    }
    val defaultModelUrl=remember(base){runCatching{aiModelsEndpoint(base.trim()).toString()}.getOrNull()}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            // TopAppBarButton (RoundBack on API 34+) needs a top-bar backdrop; inside page
            // content it throws, so the editor header uses a plain clickable label instead.
            T("‹ 返回",16,c=colors.accentOnSurface,m=Modifier.clickable(enabled=!busy) { onBack() }.padding(horizontal=8.dp,vertical=10.dp))
            T("供应商配置",20,true,m=Modifier.padding(start=6.dp))
        }
        MailForm("供应商") {
            com.itos.coui.layout.Item(trailing={
                com.itos.coui.text.Text(text="文字翻译",kind=com.itos.coui.text.CouiTextKind.ItemValue,color=colors.onSurfaceVariant)
            }){com.itos.coui.text.Text(text="服务类型",kind=com.itos.coui.text.CouiTextKind.ItemTitle)}
            Field("供应商名称",name,!busy,limit=60){name=it}
            ChoiceRow("协议",AI_PROTOCOLS.map{it.second},AI_PROTOCOLS.indexOfFirst{it.first==protocol}.coerceAtLeast(0),!busy){ idx->
                protocol=AI_PROTOCOLS[idx].first;status="";error=""
            }
            ChoiceRow("供应商预设",AI_PRESETS.map{it.label},AI_PRESETS.indexOfFirst{it.id==preset}.let{if(it<0)0 else it},!busy){ idx->
                val p=AI_PRESETS[idx];preset=p.id
                if(p.id!="custom"){
                    protocol=p.protocol;base=p.base;modelsUrl=p.modelsUrl
                    if(name.isBlank()||AI_PRESETS.any{it.label==name})name=p.label
                }
                status="";error=""
            }
            Field("基础 URL",base,!busy,limit=500,keyboard=androidx.compose.ui.text.input.KeyboardType.Uri){base=it;status="";error=""}
            Field("API Key",key,!busy,password=true){key=it;status="";error=""}
            T(if(current!=null)"保存在本地。留空会保留已保存的密钥。" else "保存在本地，不会写入译文缓存或导出。",13,
                c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=16.dp,vertical=2.dp),lines=2)
            com.itos.coui.layout.Divider()
            com.itos.coui.layout.Item(enabled=!busy,onClick={test()},trailing={PreferenceArrow()}){
                com.itos.coui.text.Text(text="测试连接",kind=com.itos.coui.text.CouiTextKind.ItemTitle)
            }
        }
        MailForm("供应商模型") {
            com.itos.coui.layout.Item(enabled=!busy,onClick={addOpen=!addOpen},trailing={PreferenceArrow()}){
                com.itos.coui.text.Text(text="手动添加模型",kind=com.itos.coui.text.CouiTextKind.ItemTitle)
            }
            if(addOpen){
                Field("模型 ID",newModel,!busy,limit=240){newModel=it}
                Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Action("取消",!busy,modifier=Modifier.weight(1f)){addOpen=false;newModel=""}
                    Action("添加模型",!busy && newModel.isNotBlank(),primary=true,modifier=Modifier.weight(1f)){
                        val add=newModel.trim()
                        if(add.isNotEmpty()){
                            models=cleanAiModels(models+add)
                            if(model.isBlank())model=add
                            newModel="";addOpen=false;status="已添加模型 $add";error=""
                        }
                    }
                }
            }
            com.itos.coui.layout.Divider()
            com.itos.coui.layout.Item(enabled=!busy,onClick={fetch(true)},
                summary={com.itos.coui.text.Text(text="获取模型列表并写入当前配置",kind=com.itos.coui.text.CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)},
                trailing={PreferenceArrow()}){
                com.itos.coui.text.Text(text="获取并保存模型列表",kind=com.itos.coui.text.CouiTextKind.ItemTitle)
            }
            if(models.isNotEmpty()){
                ChoiceRow("默认模型",models,models.indexOf(model).coerceAtLeast(0),!busy){model=models[it];status="";error=""}
                T("配置中共有 ${models.size} 个模型，翻译时使用默认模型。",13,c=colors.onSurfaceVariant,
                    m=Modifier.padding(horizontal=16.dp,vertical=2.dp),lines=2)
            }
        }
        MailForm("高级") {
            Field("模型列表 URL",modelsUrl,!busy,limit=500,keyboard=androidx.compose.ui.text.input.KeyboardType.Uri){modelsUrl=it;status="";error=""}
            T("可选。留空时使用该协议默认的模型列表端点。"+(defaultModelUrl?.let{"\n默认：$it"}.orEmpty()),13,
                c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=16.dp,vertical=2.dp),lines=3)
            Field("自定义请求头",headersText,!busy,multiline=true,limit=4096){headersText=it}
            T("可选。每行一个 Name: value，随每次请求发送；同名时覆盖内置请求头（含 Authorization）。",13,
                c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=16.dp,vertical=2.dp),lines=4)
        }
        if(status.isNotBlank())T(status,14,c=colors.accentOnSurface,m=Modifier.padding(horizontal=24.dp,vertical=4.dp),lines=4)
        if(error.isNotBlank())T(error,14,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=24.dp,vertical=4.dp),lines=5)
        FormActions {
            Action(if(busy)"处理中…" else "保存配置",!busy,primary=true,modifier=Modifier.fillMaxWidth()){save(true)}
        }
        Spacer(Modifier.height(12.dp))
    }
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
