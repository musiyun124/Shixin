package app.shixin.mail

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text

private const val SHIXIN_GITHUB = "https://github.com/musiyun124/Shixin"
private const val SHIXIN_RELEASES = "$SHIXIN_GITHUB/releases"
private const val SHIXIN_ISSUES = "$SHIXIN_GITHUB/issues"

internal fun openExternalUrl(ctx: Context, url: String, onFailure: () -> Unit) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
    val target = if (ctx is Activity) intent else Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        ctx.startActivity(target)
    } catch (_: ActivityNotFoundException) {
        onFailure()
    } catch (_: SecurityException) {
        onFailure()
    }
}

@Composable
private fun AboutCenteredText(
    text: String,
    size: Int,
    color: Color,
    bold: Boolean = false
) {
    BasicText(
        text = text,
        style = TextStyle(
            color = color,
            fontSize = size.sp,
            lineHeight = (size * 1.42).sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center
        )
    )
}

@Composable
private fun AboutLinkItem(title: String, onClick: () -> Unit) {
    Item(
        onClick = onClick,
        trailing = { PreferenceArrow() }
    ) {
        Text(text = title, kind = CouiTextKind.ItemTitle)
    }
}

@Composable
internal fun AboutPage(onOpenLicenses: () -> Unit) {
    val ctx = LocalContext.current
    val toast = LocalShixinToast.current
    val openUrl: (String) -> Unit = { url ->
        openExternalUrl(ctx, url) {
            toast.show("无法打开链接，请检查是否已安装浏览器或系统限制")
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.shixin_logo),
                contentDescription = null,
                modifier = Modifier.size(96.dp),
                colorFilter = ColorFilter.tint(colors.onSurface)
            )
            AboutCenteredText("拾信", 24, colors.onSurface, bold = true)
            AboutCenteredText(
                "版本 ${BuildConfig.VERSION_NAME} · 构建 ${BuildConfig.VERSION_CODE}",
                14,
                colors.onSurfaceVariant
            )
            AboutCenteredText(
                "简洁专注的多账户邮件客户端",
                14,
                colors.onSurfaceVariant
            )
        }
        Group(title = "更新") {
            AppUpdateItem()
        }
        Group {
            AboutLinkItem("第三方组件与许可") { onOpenLicenses() }
        }
        Group(title = "GitHub") {
            AboutLinkItem("项目主页") { openUrl(SHIXIN_GITHUB) }
            Divider()
            AboutLinkItem("版本记录") { openUrl(SHIXIN_RELEASES) }
            Divider()
            AboutLinkItem("问题反馈") { openUrl(SHIXIN_ISSUES) }
        }
    }
}
