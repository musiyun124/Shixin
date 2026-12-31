package app.shixin.mail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.icon.Icon
import com.itos.coui.theme.CouiTheme
import kotlin.math.abs

@Composable
internal fun ReaderTranslationCapsule(
    language: String,
    expanded: Boolean,
    mode: ReaderTranslationMode,
    onMode: (ReaderTranslationMode) -> Unit,
    onLanguage: () -> Unit,
) {
    // The four adjacent targets already fill the row. Don't expand a narrow target
    // horizontally into its neighbours (including in the accessibility bounds).
    val platform = LocalViewConfiguration.current
    val touch = remember(platform) {
        object : ViewConfiguration by platform {
            override val minimumTouchTargetSize = DpSize(0.dp, 48.dp)
        }
    }
    val reveal by animateFloatAsState(if (expanded) 1f else 0f, tween(280), label = "Reader capsule")
    CompositionLocalProvider(LocalViewConfiguration provides touch) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
            val font = with(LocalDensity.current) { 15.sp.toDp().value }
            val sizes = readerCapsuleLayout(maxWidth.value, font, language)
            val width = sizes.middle + (sizes.width - sizes.middle) * reveal
            Box(Modifier.width(width.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                CapsuleTrack(sizes, reveal, mode)
                // A press started on the single picker must not finish on a newly created tab.
                key(expanded, language) {
                    // Fade the sides over the last 40%; retire their actions as soon as we close.
                    val sides = (2.5f * reveal - 1.5f).coerceIn(0f, 1f)
                    val interactive = expanded && sides > .5f
                    val group = if (expanded) Modifier.selectableGroup() else Modifier
                    Row(Modifier.fillMaxSize().then(group), horizontalArrangement = Arrangement.Center) {
                        CapsuleSide("原文", sizes, sides, interactive, mode == ReaderTranslationMode.ORIGINAL) {
                            onMode(ReaderTranslationMode.ORIGINAL)
                        }
                        CapsuleLanguage(language, sizes, expanded, mode, onMode, onLanguage)
                        CapsuleSide("双语", sizes, sides, interactive, mode == ReaderTranslationMode.BILINGUAL) {
                            onMode(ReaderTranslationMode.BILINGUAL)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CapsuleTrack(sizes: ReaderCapsuleLayout, reveal: Float, mode: ReaderTranslationMode) {
    val dark = CouiTheme.isDark
    val track = colors.onSurface.copy(alpha = if (dark) .12f else .075f).compositeOver(colors.surface)
    val thumb = if (dark) Color.White.copy(alpha = .17f).compositeOver(track) else Color.White
    Box(Modifier.fillMaxWidth().height(38.dp).clip(CircleShape).background(track), Alignment.Center) {
        if (reveal > 0f) {
            val target = when (mode) {
                ReaderTranslationMode.ORIGINAL -> -1f
                ReaderTranslationMode.TRANSLATED -> 0f
                ReaderTranslationMode.BILINGUAL -> 1f
            }
            // Animate logical position and width independently. Crossing the middle from
            // one side to the other keeps the thumb narrow. Modifier.offset mirrors in RTL.
            val position by animateFloatAsState(target, tween(240), label = "Reader mode position")
            val narrow by animateFloatAsState(abs(target), tween(240), label = "Reader mode width")
            val shift = (sizes.middle + sizes.side) * .5f * position * reveal
            val width = sizes.middle + (sizes.side - sizes.middle) * narrow * reveal
            Box(Modifier.offset(x = shift.dp).width((width - 6f).coerceAtLeast(0f).dp).height(32.dp)
                .alpha(reveal).shadow(1.5.dp, CircleShape).background(thumb, CircleShape))
        }
    }
}

@Composable
private fun RowScope.CapsuleSide(
    text: String, sizes: ReaderCapsuleLayout, opacity: Float, interactive: Boolean,
    selected: Boolean, onClick: () -> Unit,
) {
    if (opacity > 0f) {
        val action = if (interactive) Modifier.capsuleAction(selected, onClick)
            else Modifier.clearAndSetSemantics { }
        CapsuleLabel(text, sizes, selected, Modifier.weight(1f).fillMaxHeight().alpha(opacity)
            .then(action).clipToBounds().wrapContentWidth(unbounded = true).width(sizes.side.dp))
    }
}

@Composable
private fun CapsuleLanguage(
    language: String, sizes: ReaderCapsuleLayout, expanded: Boolean, mode: ReaderTranslationMode,
    onMode: (ReaderTranslationMode) -> Unit, onLanguage: () -> Unit,
) {
    val selected = !expanded || mode == ReaderTranslationMode.TRANSLATED
    val picker = Modifier.semantics {
        contentDescription = if (expanded) "切换翻译语言" else "切换翻译语言，当前$language"
    }.capsuleAction(onClick = onLanguage)
    val translation = if (expanded) Modifier.semantics { contentDescription = "译文，$language" }
        .capsuleAction(selected) { onMode(ReaderTranslationMode.TRANSLATED) } else Modifier
    val inset = (sizes.label - language.length * sizes.font - 4f).coerceIn(0f, 10f)
    Row(Modifier.width(sizes.middle.dp).fillMaxHeight().then(if (expanded) Modifier else picker)) {
        CapsuleLabel(language, sizes, selected, Modifier.weight(1f).fillMaxHeight()
            .then(translation).padding(start = inset.dp))
        Box(Modifier.width(sizes.arrow.dp).fillMaxHeight().then(if (expanded) picker else Modifier)
            .padding(end = 4.dp), contentAlignment = Alignment.Center) {
            Icon(Modifier.size(18.dp), detailChevron, contentDescription = null,
                tint = colors.onSurface.copy(alpha = if (selected) .9f else .76f))
        }
    }
}

@Composable
private fun CapsuleLabel(text: String, sizes: ReaderCapsuleLayout, selected: Boolean, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        BasicText(text, maxLines = if (sizes.font < 12f) 2 else 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontSize = with(LocalDensity.current) { sizes.font.dp.toSp() },
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = colors.onSurface.copy(alpha = if (selected) 1f else .76f),
                textAlign = TextAlign.Center,
            ))
    }
}

@Composable
private fun Modifier.capsuleAction(selected: Boolean? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val action = if (selected == null) clickable(source, null, role = Role.Button, onClick = onClick)
        else selectable(selected, source, null, role = Role.Tab, onClick = onClick)
    return action.padding(vertical = 5.dp).clip(RoundedCornerShape(12.dp))
        .couiButtonFeedback(CouiTheme.isDark, source, true, list = true)
}
