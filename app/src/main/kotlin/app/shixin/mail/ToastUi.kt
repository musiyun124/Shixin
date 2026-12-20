package app.shixin.mail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.itos.coui.icon.Icon
import kotlinx.coroutines.delay

@Stable
internal class ShixinToastState {
    var text by mutableStateOf("")
        private set
    var visible by mutableStateOf(false)
        private set
    var generation by mutableIntStateOf(0)
        private set

    fun show(message: String) {
        text = message
        visible = true
        generation++
    }

    internal fun dismiss() {
        visible = false
    }
}

internal val LocalShixinToast = staticCompositionLocalOf { ShixinToastState() }

private val toastBackground = Color(0xE6333333)

private val toastCheckIcon: ImageVector by lazy {
    ImageVector.Builder("ToastCheck", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString("M5 12.5L10 17.5L19 7").toNodes(),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2.2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ).build()
}

@Composable
internal fun ShixinToastHost(state: ShixinToastState, modifier: Modifier = Modifier) {
    LaunchedEffect(state.visible, state.generation) {
        if (state.visible) {
            delay(1800L)
            state.dismiss()
        }
    }
    Box(
        modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 88.dp),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = state.visible,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(240))
        ) {
            Row(
                Modifier.background(toastBackground, RoundedCornerShape(50))
                    .padding(horizontal = 18.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Modifier.size(17.dp),
                    imageVector = toastCheckIcon,
                    contentDescription = null,
                    tint = Color.White
                )
                T(state.text, 14, c = Color.White)
            }
        }
    }
}
