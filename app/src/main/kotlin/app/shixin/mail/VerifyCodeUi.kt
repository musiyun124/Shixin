package app.shixin.mail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

// Only the detected code itself is copied, never the surrounding message.
internal fun copyVerifyCode(context: Context, code: String): Boolean = runCatching {
    val clip = requireNotNull(context.getSystemService(ClipboardManager::class.java))
    clip.setPrimaryClip(ClipData.newPlainText("验证码", code))
    true
}.getOrDefault(false)

@Composable internal fun VerifyCodeCard(code: String, enabled: Boolean, copy: () -> Unit) {
    val accent = colors.accentOnSurface
    Row(Modifier.fillMaxWidth()
        .background(colors.card, RoundedCornerShape(16.dp))
        .semantics { contentDescription = "验证码 $code" }
        .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            T("邮件中的验证码", 12, c = colors.onSurfaceVariant)
            T(code, 22, true, accent)
        }
        Action("复制", enabled) { copy() }
    }
}
