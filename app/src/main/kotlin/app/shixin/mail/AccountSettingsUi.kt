package app.shixin.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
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

@Composable private fun EditTextDialog(visible:Boolean,title:String,limit:Int,initial:String,enabled:Boolean,
                                       onDismiss:()->Unit,onSave:(String)->Unit){
    var text by remember(visible,initial){ mutableStateOf(initial) }
    val shape=RoundedCornerShape(14.dp)
    Dialog(visible=visible,title=title,material=CouiDialogDefaults.material(CouiTheme.isDark),onDismissRequest=onDismiss,
        confirmAction=CouiDialogAction("确定",style=CouiDialogActionStyle.Primary,onClick={ onSave(text.trim()) }),
        dismissAction=CouiDialogAction("取消",onDismiss)){
        Column(Modifier.fillMaxWidth().padding(horizontal=CouiDialogDefaults.contentPadding).padding(bottom=18.dp)){
            Box(Modifier.fillMaxWidth().background(colors.card,shape).border(1.dp,colors.outlineVariant,shape).padding(horizontal=8.dp,vertical=2.dp)){
                TextField(modifier=Modifier.fillMaxWidth(),value=text,onValueChange={ if(it.length<=limit) text=it },
                    enabled=enabled,minLines=1,maxLines=1,contentPadding=PaddingValues(horizontal=4.dp,vertical=12.dp),
                    placeholder=title)
            }
        }
    }
}

@Composable internal fun AccountSettingsPage(
    acc:Account, busy:Boolean, note:String,
    onUpdate:(AccountSettings)->Unit, onOpenManual:()->Unit, onDelete:()->Unit
){
    val cfg=acc.settings
    var editName by remember{mutableStateOf(false)}
    var editNick by remember{mutableStateOf(false)}
    var confirmDelete by remember{mutableStateOf(false)}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=16.dp)){
        if(note.isNotBlank())T(note,14,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=24.dp,vertical=8.dp),lines=4)
        Group(title="账号设置"){
            SettingTextRow("账号名称",cfg.accountName.ifBlank{acc.address},!busy){ editName=true }
            Divider()
            SettingTextRow("发件昵称",cfg.senderNick.ifBlank{"未设置"},!busy){ editNick=true }
            Divider()
            Setting("发件密送自己",cfg.bccSelf,"发送邮件时自动密送一份到本邮箱"){ if(!busy) onUpdate(cfg.copy(bccSelf=it)) }
        }
        Group(title="数据使用"){
            Setting("自动缓存邮件正文",cfg.autoCache,"开启后收信时自动下载正文，关闭后点开再下载"){ if(!busy) onUpdate(cfg.copy(autoCache=it)) }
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
        editName=false;onUpdate(cfg.copy(accountName=value))
    }
    EditTextDialog(editNick,"发件昵称",50,cfg.senderNick,!busy,{editNick=false}){ value->
        editNick=false;onUpdate(cfg.copy(senderNick=value))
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=16.dp)){
        if(note.isNotBlank())T(note,14,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=24.dp,vertical=8.dp),lines=4)
        Group(title="邮箱账号"){
            Item(enabled=false){ Text(text=acc.address,kind=CouiTextKind.ItemTitle) }
            Divider()
            if(oauth){
                Item(enabled=false,summary={ Text(text="Google 账号授权登录，无需密码",kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant) }){
                    Text(text="账号密码",kind=CouiTextKind.ItemTitle)
                }
            }else{
                Box(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)){
                    Field("账号密码 · 必填","$password",!busy,password=true,limit=200){ password=it }
                }
                if(password.isEmpty()){
                    T("留空表示沿用已保存的密码",13,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=16.dp,vertical=2.dp))
                }
            }
        }
        Group(title="服务器"){
            Box(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)){
                Field("收件服务器",imapHost,!busy){ imapHost=it }
            }
            Divider()
            Box(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)){
                Field("发件服务器",smtpHost,!busy){ smtpHost=it }
            }
            Divider()
            Item(enabled=!busy,onClick={ if(!busy)advanced=!advanced }){
                Text(text=if(advanced) "收起高级配置" else "高级配置",kind=CouiTextKind.ItemTitle,color=colors.accentOnSurface)
            }
        }
        if(advanced){
            Group(title="收件服务器"){
                Box(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)){
                    Field("收件服务器",imapHost,!busy){ imapHost=it }
                }
                Divider()
                Box(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)){
                    Field("端口",imapPort,!busy,limit=5,keyboard=KeyboardType.Number){ imapPort=it.filter{ c->c.isDigit() } }
                }
                Divider()
                Box(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)){
                    Field("IMAP 路径前缀（选填）",imapPrefix,!busy){ imapPrefix=it }
                }
                Divider()
                AnchorMenuRow("安全类型",MailSecurity.entries.map{it.label},imapSecurity.ordinal,!busy){ idx->
                    val old=imapSecurity
                    imapSecurity=MailSecurity.entries[idx]
                    if(imapPort==AccountSettings.defaultImapPort(old).toString())
                        imapPort=AccountSettings.defaultImapPort(imapSecurity).toString()
                }
            }
            Group(title="发件服务器"){
                Box(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)){
                    Field("发件服务器",smtpHost,!busy){ smtpHost=it }
                }
                Divider()
                Box(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)){
                    Field("端口",smtpPort,!busy,limit=5,keyboard=KeyboardType.Number){ smtpPort=it.filter{ c->c.isDigit() } }
                }
                Divider()
                AnchorMenuRow("安全类型",MailSecurity.entries.map{it.label},smtpSecurity.ordinal,!busy){ idx->
                    val old=smtpSecurity
                    smtpSecurity=MailSecurity.entries[idx]
                    if(smtpPort==AccountSettings.defaultSmtpPort(old).toString())
                        smtpPort=AccountSettings.defaultSmtpPort(smtpSecurity).toString()
                }
            }
            if(!oauth){
                Group(title="SMTP 登录验证"){
                    Item(enabled=false,summary={ Text(text="用户名固定为 ${acc.address}",kind=CouiTextKind.ItemSummary,color=colors.onSurfaceVariant) }){
                        Text(text="用户名",kind=CouiTextKind.ItemTitle)
                    }
                    Divider()
                    Box(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp)){
                        Field("密码",smtpKey,!busy,password=true,limit=200){ smtpKey=it }
                    }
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
