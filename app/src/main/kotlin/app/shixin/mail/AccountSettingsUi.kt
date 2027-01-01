package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.Dialog
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.textfield.TextField
import com.itos.coui.theme.CouiTheme

@Composable private fun SettingTextRow(title:String,value:String,enabled:Boolean,onClick:()->Unit){
    Item(enabled=enabled,onClick=onClick,summary={
        if(value.isNotBlank()) Text(text=value,kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant,maxLines=2)
    }){ Text(text=title,kind=CouiTextKind.ItemTitle) }
}

@Composable private fun StatusTextRow(title:String,value:String){
    Item(summary={
        if(value.isNotBlank()) Text(text=value,kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant,maxLines=3)
    }){ Text(text=title,kind=CouiTextKind.ItemTitle) }
}

@Composable private fun EditTextDialog(visible:Boolean,title:String,limit:Int,initial:String,enabled:Boolean,
                                       onDismiss:()->Unit,onSave:(String)->Unit){
    var text by remember(visible,initial){ mutableStateOf(initial) }
    val focus=remember{FocusRequester()}
    val keyboard=LocalSoftwareKeyboardController.current
    LaunchedEffect(visible){
        if(visible){ delay(150); val _ = runCatching{ focus.requestFocus() }; keyboard?.show() }
    }
    Dialog(visible=visible,title=title,material=CouiDialogDefaults.material(CouiTheme.isDark),onDismissRequest=onDismiss,
        confirmAction=CouiDialogAction("确定",style=CouiDialogActionStyle.Primary,onClick={ onSave(text.trim()) }),
        dismissAction=CouiDialogAction("取消",onDismiss)){
        Column(Modifier.fillMaxWidth().padding(horizontal=CouiDialogDefaults.contentPadding).padding(bottom=18.dp)){
            Box(Modifier.fillMaxWidth()){
                if(text.isEmpty()){
                    T(title,17,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=8.dp,vertical=14.dp))
                }
                BasicTextField(value=text,onValueChange={ if(it.length<=limit) text=it },enabled=enabled,singleLine=true,
                    textStyle=TextStyle(fontSize=17.sp,color=colors.onSurface),
                    cursorBrush=SolidColor(colors.accentOnSurface),
                    modifier=Modifier.fillMaxWidth().focusRequester(focus).padding(horizontal=8.dp,vertical=14.dp))
                Row(Modifier.align(Alignment.CenterEnd).padding(end=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    T("${text.length}/$limit",13,c=colors.onSurfaceVariant)
                    if(text.isNotEmpty()){
                        Box(Modifier.size(28.dp).clickable(enabled=enabled){ text="" },contentAlignment=Alignment.Center){
                            T("×",18,c=colors.onSurfaceVariant)
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant))
        }
    }
}

@Composable internal fun AppearancePage(
    predictiveBack:Boolean, preset:String, autoHideBar:Boolean,
    onChange:(Boolean)->Unit, onPreset:(String)->Unit, onAutoHideBar:(Boolean)->Unit
){
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Group(title="返回手势"){
            Setting("预测性返回手势",predictiveBack,"开启后返回手势可预览上一页，关闭后使用普通返回动画"){ onChange(it) }
            if(predictiveBack){
                Divider()
                AnchorMenuRow("返回效果",listOf("AOSP","ChatGPT"),if(preset=="aosp") 0 else 1,true){ idx->
                    onPreset(if(idx==0) "aosp" else "chatgpt")
                }
            }
        }
        Group(title="界面交互"){
            Setting("自动隐藏底栏",autoHideBar,"上滑浏览时隐藏底栏，下滑时重新显示"){ onAutoHideBar(it) }
        }
    }
}

@Composable internal fun AccountSettingsPage(
    acc:Account, busy:Boolean, note:String,
    onUpdate:(SettingsPatch)->Unit, onOpenManual:()->Unit, onDelete:()->Unit,
    syncStatus:MailSyncStatus? = null
){
    val cfg=acc.settings
    var editName by remember{mutableStateOf(false)}
    var editNick by remember{mutableStateOf(false)}
    var confirmDelete by remember{mutableStateOf(false)}
    Column(Modifier.fillMaxWidth()){
        if(note.isNotBlank())T(note,14,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=24.dp,vertical=8.dp),lines=4)
        Group(title="账号设置"){
            SettingTextRow("账号名称",cfg.accountName.ifBlank{acc.address},!busy){ editName=true }
            Divider()
            SettingTextRow("发件昵称",cfg.senderNick.ifBlank{"未设置"},!busy){ editNick=true }
            Divider()
            Setting("发件密送自己",cfg.bccSelf,"发送邮件时自动密送一份到本邮箱"){ if(!busy) onUpdate(SettingsPatch.BccSelf(it)) }
        }
        Group(title="数据使用"){
            AnchorMenuRow("同步频率",SyncMode.entries.map{it.label},SyncMode.of(cfg.syncMode).ordinal,!busy){ idx->
                if(!busy) onUpdate(SettingsPatch.SyncModeValue(SyncMode.entries[idx].key))
            }
            Divider()
            Setting("自动缓存邮件正文",cfg.autoCache,"开启后先显示邮件列表，正文在后台缓存；关闭后点开邮件时再下载正文"){ if(!busy) onUpdate(SettingsPatch.AutoCache(it)) }
        }
        Group(title="通知"){
            Setting("新邮件通知",cfg.notifyNewMail,"后台收信发现新邮件时提醒；关闭不影响邮件同步"){ if(!busy) onUpdate(SettingsPatch.NotifyNewMail(it)) }
        }
        val status=syncStatus ?: MailSyncStatus()
        val watchFresh=watchingFresh(status,System.currentTimeMillis())
        val baseSummary=syncStatusSummary(cfg.syncMode,status.syncing,watchFresh)
        val statusSummary=if(status.cachePending) "$baseSummary · 缓存待重试" else baseSummary
        Group(title="同步状态"){
            StatusTextRow("当前状态",statusSummary)
            Divider()
            StatusTextRow("最近成功",if(status.lastSuccessAt>0) stamp(status.lastSuccessAt) else "尚未同步")
            if(status.lastFailureReason.isNotBlank() && status.lastFailureAt>0){
                Divider()
                StatusTextRow("最近失败","${stamp(status.lastFailureAt)} · ${status.lastFailureReason}")
            }
            if(status.pendingCount>0){
                Divider()
                StatusTextRow("待处理通知","${status.pendingCount} 封")
            }
        }
        Group(title="手动配置"){
            Item(enabled=!busy,onClick={ if(!busy)onOpenManual() },summary={
                Text(text="密码和其他收发服务器设置",kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant)
            }){ Text(text="手动配置",kind=CouiTextKind.ItemTitle) }
        }
        FormActions {
            Action("删除账号",!busy,primary=true,modifier=Modifier.fillMaxWidth()){ confirmDelete=true }
        }
    }
    EditTextDialog(editName,"账号名称",50,cfg.accountName,!busy,{editName=false}){ value->
        editName=false;onUpdate(SettingsPatch.AccountName(value))
    }
    EditTextDialog(editNick,"发件昵称",50,cfg.senderNick,!busy,{editNick=false}){ value->
        editNick=false;onUpdate(SettingsPatch.SenderNick(value))
    }
    if(confirmDelete)Confirm("删除账号？","${acc.address}\n仅清除此账户在本机的邮件、登录信息、草稿和译文。服务器上的邮件不受影响。",
        "删除账号",{confirmDelete=false}){ confirmDelete=false;onDelete() }
}

@Composable internal fun ManualConfigPage(
    acc:Account, busy:Boolean, note:String,
    onLogin:(password:String,cfg:AccountSettings)->Unit
){
    val initial=acc.settings
    val oauth=acc.oauth
    var password by remember(acc.address){ mutableStateOf("") }
    var smtpKey by remember(acc.address){ mutableStateOf(initial.smtpKey) }
    var advanced by remember{ mutableStateOf(false) }
    var imapHost by remember(acc.address){ mutableStateOf(initial.imapHost.ifBlank{AccountSettings.defaults(acc.address).imapHost}) }
    var imapPort by remember(acc.address){ mutableStateOf(initial.imapPort.toString()) }
    var imapSecurity by remember(acc.address){ mutableStateOf(initial.imapSecurity) }
    var imapPrefix by remember(acc.address){ mutableStateOf(initial.imapPrefix) }
    var smtpHost by remember(acc.address){ mutableStateOf(initial.smtpHost.ifBlank{AccountSettings.defaults(acc.address).smtpHost}) }
    var smtpPort by remember(acc.address){ mutableStateOf(initial.smtpPort.toString()) }
    var smtpSecurity by remember(acc.address){ mutableStateOf(initial.smtpSecurity) }
    fun build():AccountSettings{
        val ip=imapPort.toIntOrNull() ?: 0
        val sp=smtpPort.toIntOrNull() ?: 0
        return initial.copy(
            imapHost=imapHost.trim(),imapPort=ip,imapSecurity=imapSecurity,imapPrefix=imapPrefix.trim(),
            smtpHost=smtpHost.trim(),smtpPort=sp,smtpSecurity=smtpSecurity,smtpKey=if(oauth) "" else smtpKey.trim()
        )
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
        MailForm("邮箱账号"){
            Item(enabled=false,summary={ Text(text=acc.address,kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant) }){
                Text(text="账号",kind=CouiTextKind.ItemTitle)
            }
            Divider()
            if(oauth){
                Item(enabled=false,summary={ Text(text="Google 账号授权登录，无需密码",kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant) }){
                    Text(text="密码",kind=CouiTextKind.ItemTitle)
                }
            }else{
                Field("密码",password,!busy,password=true,limit=200){ password=it }
                if(password.isEmpty())T("留空表示沿用已保存的密码",13,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=16.dp,vertical=2.dp))
            }
        }
        MailForm("服务器"){
            Item(summary={ Text(text=imapHost,kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant) }){
                Text(text="收件服务器",kind=CouiTextKind.ItemTitle)
            }
            Divider()
            Item(summary={ Text(text=smtpHost,kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant) }){
                Text(text="发件服务器",kind=CouiTextKind.ItemTitle)
            }
            Divider()
            Item(enabled=!busy,onClick={ if(!busy)advanced=!advanced }){
                T(if(advanced) "收起配置" else "高级配置",15,c=colors.accentOnSurface)
            }
        }
        if(advanced){
            MailForm("收件服务器"){
                Field("收件服务器",imapHost,!busy){ imapHost=it }
                Field("端口",imapPort,!busy,limit=5,keyboard=KeyboardType.Number){ imapPort=it.filter{ c->c.isDigit() } }
                Field("IMAP 路径前缀（选填）",imapPrefix,!busy){ imapPrefix=it }
                Divider()
                AnchorMenuRow("安全类型",MailSecurity.entries.map{it.label},imapSecurity.ordinal,!busy){ idx->
                    val old=imapSecurity
                    imapSecurity=MailSecurity.entries[idx]
                    if(imapPort==AccountSettings.defaultImapPort(old).toString())
                        imapPort=AccountSettings.defaultImapPort(imapSecurity).toString()
                }
            }
            MailForm("发件服务器"){
                Field("发件服务器",smtpHost,!busy){ smtpHost=it }
                Field("端口",smtpPort,!busy,limit=5,keyboard=KeyboardType.Number){ smtpPort=it.filter{ c->c.isDigit() } }
                Divider()
                AnchorMenuRow("安全类型",MailSecurity.entries.map{it.label},smtpSecurity.ordinal,!busy){ idx->
                    val old=smtpSecurity
                    smtpSecurity=MailSecurity.entries[idx]
                    if(smtpPort==AccountSettings.defaultSmtpPort(old).toString())
                        smtpPort=AccountSettings.defaultSmtpPort(smtpSecurity).toString()
                }
            }
            if(!oauth){
                MailForm("SMTP 登录验证"){
                    Item(enabled=false,summary={ Text(text="用户名固定为 ${acc.address}",kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant) }){
                        Text(text="用户名",kind=CouiTextKind.ItemTitle)
                    }
                    Divider()
                    Field("密码",smtpKey,!busy,password=true,limit=200){ smtpKey=it }
                }
            }
        }
        FormActions {
            Action(if(busy)"正在验证…" else "登录",!busy,primary=true,modifier=Modifier.fillMaxWidth()){
                onLogin(password.trim(),build())
            }
        }
    }
}
