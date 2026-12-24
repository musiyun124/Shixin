package app.shixin.mail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.icon.Icon

// Only the detected code itself is copied, never the surrounding message.
internal fun copyVerifyCode(context: Context, code: String): Boolean = runCatching {
    val clip = requireNotNull(context.getSystemService(ClipboardManager::class.java))
    clip.setPrimaryClip(ClipData.newPlainText("验证码", code))
    true
}.getOrDefault(false)

private val verifyCopyIcon: ImageVector by lazy {
    ImageVector.Builder("VerifyCopy", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M9 9H19V19H9Z M5 15V5H15").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
}

@Composable internal fun VerifyCodeCard(code: String, enabled: Boolean, copy: () -> Unit) {
    val accent = colors.accentOnSurface
    val ink = if (enabled) accent else accent.copy(alpha = .38f)
    val pill = if (enabled) accent.copy(alpha = .12f) else accent.copy(alpha = .05f)
    Row(Modifier.fillMaxWidth()
        .background(colors.card, RoundedCornerShape(16.dp))
        .semantics { contentDescription = "验证码 $code" }
        .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            T("邮件中的验证码", 12, c = colors.onSurfaceVariant)
            BasicText(
                code,
                style = TextStyle(
                    color = accent,
                    fontSize = 23.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 23.sp, stepSize = 1.sp)
            )
        }
        Box(Modifier.padding(horizontal = 10.dp).width(1.dp).height(24.dp).background(colors.outlineVariant))
        // Keep a 48dp touch target while the visible capsule stays compact (32dp tall).
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(50))
                .clickable(enabled = enabled, role = Role.Button, onClick = copy)
                .semantics { contentDescription = "复制验证码" }
                .padding(horizontal = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                Modifier.height(32.dp).clip(RoundedCornerShape(50)).background(pill).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Modifier.size(14.dp), imageVector = verifyCopyIcon, contentDescription = null, tint = ink)
                BasicText(
                    "复制",
                    style = TextStyle(
                        color = ink,
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
