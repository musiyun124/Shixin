package app.shixin.mail

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.itos.coui.checkbox.Checkbox
import com.itos.coui.icon.Icon
import com.itos.coui.layout.Item
import kotlin.math.roundToInt

private val trashIcon by lazy {
    ImageVector.Builder("Trash",24.dp,24.dp,24f,24f).addPath(
        pathData=PathParser().parsePathString("M3 6H21 M9 6V3H15V6 M5 6L6 20Q6 21 8 21H16Q18 21 18 20L19 6 M10 10V17 M14 10V17").toNodes(),
        stroke=SolidColor(Color.Black),strokeLineWidth=1.85f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
}

@Composable private fun SwipeButton(label:String, image:ImageVector, color:Color, enabled:Boolean, click:()->Unit) {
    Box(Modifier.size(52.dp).clip(CircleShape).clickable(enabled=enabled,onClick=click),contentAlignment=Alignment.Center) {
        Box(Modifier.size(45.dp).background(color,CircleShape),contentAlignment=Alignment.Center) {
            Icon(Modifier.size(23.dp),imageVector=image,contentDescription=label,tint=Color.White)
        }
    }
}

@Composable internal fun SwipeMailRow(
    modifier:Modifier, mail:Letter, enabled:Boolean, selecting:Boolean, checked:Boolean,
    expanded:RevealedMail?, reveal:(RevealedMail?)->Unit, toggle:()->Unit,
    star:()->Unit, trash:()->Unit, open:()->Unit, content:@Composable ()->Unit
) {
    val id=mail.identity
    val width=with(LocalDensity.current){120.dp.toPx()}
    val canSwipe=enabled && !selecting
    val revealed=canSwipe && expanded?.id==id
    val target=if(revealed) -width else 0f
    var offset by remember(id,width,canSwipe){mutableFloatStateOf(target)}
    var dragging by remember(id,width,canSwipe){mutableStateOf(false)}
    val drag=rememberDraggableState { dx ->
        if(canSwipe && (dragging || dx < 0f || offset < 0f)) {
            if(!dragging){dragging=true; if(expanded?.id!=id)reveal(null)}
            offset=trayOffset(offset+dx,width)
        }
    }
    LaunchedEffect(id,target,dragging,width,canSwipe) {
        if(!dragging && offset!=target) animate(offset,target,animationSpec=spring(dampingRatio=.86f,stiffness=430f)) { value,_ ->
            if(!dragging)offset=trayOffset(value,width)
        }
    }
    val showActions by remember(id,width,canSwipe) { derivedStateOf { offset < -.5f } }
    val starLabel=if(mail.star)"取消星标" else "加星标"
    Box(modifier.fillMaxWidth().clipToBounds().background(colors.card)) {
        if(showActions && canSwipe) {
            Row(Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterRight)
                .padding(horizontal=8.dp).graphicsLayer {
                    val p=(-offset/width).coerceIn(0f,1f)
                    alpha=p;scaleX=.72f+.28f*p;scaleY=scaleX
                    translationX=width*(1f-p)*.45f
                },verticalAlignment=Alignment.CenterVertically) {
                SwipeButton(starLabel,remember(mail.star){ readerIcon(1,mail.star) },Color(0xFFFFB120),revealed && !dragging,star)
                SwipeButton("移入回收站",trashIcon,Color(0xFFF34848),revealed && !dragging,trash)
            }
        }
        val rowModifier=Modifier.fillMaxWidth().absoluteOffset { IntOffset(offset.roundToInt(),0) }
            .background(colors.card).then(if(checked)Modifier.background(colors.accentOnSurface.copy(alpha=.075f)) else Modifier)
            .draggable(drag,Orientation.Horizontal,enabled=canSwipe,onDragStopped={ speed ->
                if(dragging && canSwipe){
                    reveal(if(shouldReveal(offset,speed,width)) RevealedMail(id) else null)
                    dragging=false
                }
            }).semantics(mergeDescendants=true){
                if(selecting){ selected=checked; role=Role.Checkbox }
                else if(enabled) customActions=listOf(CustomAccessibilityAction(starLabel){star();true},CustomAccessibilityAction("移入回收站"){trash();true})
            }.combinedClickable(enabled=enabled,onLongClickLabel="选择邮件",onLongClick=toggle,
                onClick={when{selecting->toggle();expanded!=null->reveal(null);else->open()}})
        Item(modifier=rowModifier,enabled=enabled,contentPadding=PaddingValues(horizontal=16.dp,vertical=14.dp),
            trailing={ if(selecting) Checkbox(checked=checked,enabled=enabled) }) { Column { content() } }
    }
}

@Composable internal fun SelectionBar(count:Int,all:Boolean,busy:Boolean,close:()->Unit,toggleAll:()->Unit) {
    com.itos.coui.topappbar.TopAppBar(
        navigationIcon={T("取消",16,c=colors.accentOnSurface,m=Modifier.clickable(enabled=!busy,onClick=close).padding(12.dp))},
        title={ T(if(count==0)"选择邮件" else "已选择 $count 封",17,true) },
        actions={T(if(all)"取消全选" else "全选",16,c=colors.accentOnSurface,m=Modifier.clickable(enabled=!busy,onClick=toggleAll).padding(12.dp))})
}

@Composable internal fun BatchBar(mails:List<Letter>,busy:Boolean,progress:String,action:(BatchAction)->Unit) {
    val read=if(mails.any{it.unread})BatchAction.READ else BatchAction.UNREAD
    val star=if(mails.isNotEmpty() && mails.all{it.star})BatchAction.UNSTAR else BatchAction.STAR
    val labels=listOf(if(read==BatchAction.READ)"标为已读" else "标为未读",if(star==BatchAction.STAR)"加星标" else "取消星标","删除")
    val actions=listOf(read,star,BatchAction.TRASH)
    val icons=remember(star){listOf(navIcon(0),readerIcon(1,star==BatchAction.UNSTAR),trashIcon)}
    val enabled=!busy && mails.isNotEmpty()
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally){
        if(progress.isNotEmpty())T(progress,13,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=18.dp,vertical=4.dp),lines=3)
        if(android.os.Build.VERSION.SDK_INT>=34) {
            com.itos.coui.floatingtoolbar.FloatingToolbar(items=labels.mapIndexed{i,s->
                com.itos.coui.floatingtoolbar.CouiFloatingToolbarItem(i,s,icons[i],enabled)
            },onItemClick={ if(enabled)action(actions[it]) })
        } else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
            labels.forEachIndexed{i,s-> Action(s,enabled){action(actions[i])} }
        }
    }
}
