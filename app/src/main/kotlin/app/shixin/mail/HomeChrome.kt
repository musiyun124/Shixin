package app.shixin.mail
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal val BottomBarTravel = 120.dp // animation distance, never used as content padding

// Wraps the home list padding so a hiding bar swaps the reserved bottom slot to
// the system safe area in one composition step instead of shrinking per frame.
// hideBar flips at the very start of the 240ms slide-out, so the list is already
// at its final bottom (systemBottomDp + the released 8dp end gap) before the
// user can scroll down to it, and the later SystemOnly slot release is a no-op.
internal class HidingMailInset(
    private val base: PaddingValues,
    private val bottom: Dp
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
        base.calculateLeftPadding(layoutDirection)

    override fun calculateTopPadding(): Dp = base.calculateTopPadding()

    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
        base.calculateRightPadding(layoutDirection)

    override fun calculateBottomPadding(): Dp = bottom
}

@Composable internal fun bottomBarSlide(visible:Boolean):State<Float> {
    val density=androidx.compose.ui.platform.LocalDensity.current
    val hiddenOffset=with(density){BottomBarTravel.toPx()}
    return androidx.compose.animation.core.animateFloatAsState(
        targetValue=if(visible) 0f else hiddenOffset,
        animationSpec=androidx.compose.animation.core.tween(durationMillis=240, easing=androidx.compose.animation.core.FastOutSlowInEasing),
        label="bottomBarSlide"
    )
}

@Composable internal fun bottomBarOffset(visible:Boolean):IntOffset =
    IntOffset(0,bottomBarSlide(visible).value.roundToInt())

@Composable internal fun rememberBottomBarScroll(enabled:Boolean, hide:()->Unit, show:()->Unit):NestedScrollConnection {
    val density=androidx.compose.ui.platform.LocalDensity.current
    val threshold=remember(density){with(density){28.dp.toPx()}}
    val acc=remember{mutableFloatStateOf(0f)}
    return remember(enabled,threshold){
        object:NestedScrollConnection {
            override fun onPostScroll(consumed:Offset,available:Offset,source:androidx.compose.ui.input.nestedscroll.NestedScrollSource):Offset {
                if(enabled){
                    val y=consumed.y
                    if(y<0f){
                        acc.floatValue=acc.floatValue-y
                        if(acc.floatValue>threshold){acc.floatValue=0f;hide()}
                    }else if(y>0f){
                        acc.floatValue=acc.floatValue-y
                        if(-acc.floatValue>threshold){acc.floatValue=0f;show()}
                    }
                }
                return Offset.Zero
            }
        }
    }
}
