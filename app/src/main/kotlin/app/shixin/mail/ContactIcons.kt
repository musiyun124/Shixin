package app.shixin.mail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import com.itos.coui.icon.Icon

internal val ContactGoldColor = Color(0xFFE3A008)
internal val ContactErrorColor = Color(0xFFE5484D)
internal val ContactDeleteColor = Color(0xFFF34848)

private val contactCrownFilled: ImageVector by lazy {
    ImageVector.Builder("ContactCrownFilled", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(
                "M3 8L7.5 11.8L12 4L16.5 11.8L21 8L19 18H5Z"
            ).toNodes(),
            fill = SolidColor(Color.Black)
        )
        .addPath(
            pathData = PathParser().parsePathString("M5 20.5H19").toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
        .build()
}

private val contactCrownOutline: ImageVector by lazy {
    ImageVector.Builder("ContactCrownOutline", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(
                "M3 8L7.5 11.8L12 4L16.5 11.8L21 8L19 18H5Z M5 20.5H19"
            ).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
        .build()
}

internal val ContactEnvelopeIcon: ImageVector by lazy {
    ImageVector.Builder("ContactEnvelope", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(
                "M5.5 5.5H18.5Q21 5.5 21 8V16Q21 18.5 18.5 18.5H5.5Q3 18.5 3 16V8Q3 5.5 5.5 5.5Z " +
                    "M3.6 8.2L10.8 12.6Q12 13.3 13.2 12.6L20.4 8.2"
            ).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
        .build()
}

internal val ContactCopyIcon: ImageVector by lazy {
    ImageVector.Builder("ContactCopy", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString("M9 9H19V19H9Z M5 15V5H15").toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
        .build()
}

// Tall booklet silhouette for the compose-page address book: a vertical rounded cover
// (13.2 wide x 18.8 tall), three binding rings on the spine and a person bust centred
// inside. The glyph box is 15.0 x 18.8 (ratio 0.80) so it reads as a booklet instead of
// the old wide 17.4 x 16.0 shape that looked flattened next to the recipient text.
internal val ContactAddressBookIcon: ImageVector by lazy {
    ImageVector.Builder("ContactAddressBook", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(
                "M8 2.6H16Q18.6 2.6 18.6 5.2V18.8Q18.6 21.4 16 21.4H8Q5.4 21.4 5.4 18.8V5.2Q5.4 2.6 8 2.6Z " +
                    "M3.6 7.4H5.4M3.6 12H5.4M3.6 16.6H5.4 " +
                    "M12 8.4C13.22 8.4 14.2 9.38 14.2 10.6C14.2 11.82 13.22 12.8 12 12.8" +
                    "C10.78 12.8 9.8 11.82 9.8 10.6C9.8 9.38 10.78 8.4 12 8.4Z " +
                    "M8.1 18.3C8.1 16.2 9.8 14.9 12 14.9C14.2 14.9 15.9 16.2 15.9 18.3Z"
            ).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        )
        .build()
}

@Composable
internal fun VipCrown(filled: Boolean, modifier: Modifier = Modifier) {
    Icon(
        modifier = modifier.size(18.dp),
        imageVector = if (filled) contactCrownFilled else contactCrownOutline,
        contentDescription = if (filled) "VIP 联系人" else "未设为 VIP",
        tint = ContactGoldColor
    )
}

@Composable
internal fun ContactAvatar(
    name: String,
    address: String,
    modifier: Modifier = Modifier,
    sizeDp: Int = 40
) {
    val trimmedName = name.trim()
    val local = address.trim().substringBefore('@').trim()
    val source = trimmedName.ifEmpty { local.ifEmpty { address.trim() } }
    val first = source.firstOrNull { it.isLetterOrDigit() } ?: source.firstOrNull() ?: '?'
    val initial = first.uppercaseChar().toString()
    val accent = colors.accentOnSurface
    Box(
        modifier.size(sizeDp.dp).clip(CircleShape).background(accent.copy(alpha = .12f)),
        contentAlignment = Alignment.Center
    ) {
        T(initial, (sizeDp * 0.42f).toInt().coerceIn(12, 24), true, accent, lines = 1)
    }
}

@Composable
internal fun ContactIconButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean = true,
    tint: Color = colors.accentOnSurface,
    iconSize: androidx.compose.ui.unit.Dp = 21.dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier.size(44.dp).clip(CircleShape)
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            modifier = Modifier.size(iconSize),
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else tint.copy(alpha = .38f)
        )
    }
}

@Composable
internal fun ContactLinkText(
    text: String,
    enabled: Boolean = true,
    color: Color = colors.accentOnSurface,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier.clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        T(text, 13, true, if (enabled) color else color.copy(alpha = .38f), lines = 1)
    }
}

// Copies exactly the given address and reports failure to the caller.
internal fun copyContactText(context: Context, text: String): Boolean = runCatching {
    val clip = requireNotNull(context.getSystemService(ClipboardManager::class.java))
    clip.setPrimaryClip(ClipData.newPlainText("邮箱地址", text))
    true
}.getOrDefault(false)
