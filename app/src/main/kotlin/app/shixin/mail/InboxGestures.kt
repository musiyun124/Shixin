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

// Right swipe reveals a read/unread action on the leading edge.
private val mailOpenIcon by lazy {
    ImageVector.Builder("MailOpen",24.dp,24.dp,24f,24f).addPath(
        pathData=PathParser().parsePathString(
            "M5.5 18.5H18.5Q21 18.5 21 16V10.2Q21 9.4 20.2 8.9L13.2 4.7Q12 4 10.8 4.7L3.8 8.9Q3 9.4 3 10.2V16Q3 18.5 5.5 18.5Z " +
                "M3.7 9.6L10.8 14.1Q12 14.9 13.2 14.1L20.3 9.6"
        ).toNodes(),
        stroke=SolidColor(Color.Black),strokeLineWidth=1.8f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
}
private val mailUnreadIcon by lazy {
    ImageVector.Builder("MailUnread",24.dp,24.dp,24f,24f)
        .addPath(pathData=PathParser().parsePathString(
            "M5.5 5.5H18.5Q21 5.5 21 8V16Q21 18.5 18.5 18.5H5.5Q3 18.5 3 16V8Q3 5.5 5.5 5.5Z " +
                "M3.6 8.2L10.8 12.6Q12 13.3 13.2 12.6L20.4 8.2"
        ).toNodes(),
            stroke=SolidColor(Color.Black),strokeLineWidth=1.8f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round)
        .addPath(pathData=PathParser().parsePathString("M17.5 3.5A2.5 2.5 0 1 1 17.5 8.5A2.5 2.5 0 1 1 17.5 3.5Z").toNodes(),
            fill=SolidColor(Color.White))
        .build()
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
    star:()->Unit, trash:()->Unit, toggleRead:()->Unit, open:()->Unit,
    readEnabled:Boolean=true, starEnabled:Boolean=true, trashLabel:String="移入回收站", swipeEnabled:Boolean=true,
    rowKey:String=mail.identity.toString(),
    rightLabel:String?=null, rightIcon:ImageVector?=null, rightAction:(()->Unit)?=null,
    leftPrimaryLabel:String?=null, leftPrimaryIcon:ImageVector?=null, leftPrimaryAction:(()->Unit)?=null,
    tapEnabled:Boolean=enabled,
    content:@Composable ()->Unit
) {
    val id=rowKey
    val density=LocalDensity.current
    val width=with(density){120.dp.toPx()}
    val canSwipe=enabled && !selecting && swipeEnabled
    val canRead=canSwipe && (readEnabled || rightAction!=null)
    val revealed=canSwipe && expanded?.id==id
    val target=if(revealed) -width else 0f
    var offset by remember(id,width,canSwipe){mutableFloatStateOf(target)}
    var dragging by remember(id,width,canSwipe){mutableStateOf(false)}
    var readOffset by remember(id,width,canSwipe){mutableFloatStateOf(0f)}
    var readDragging by remember(id,width,canSwipe){mutableStateOf(false)}
    val drag=rememberDraggableState { dx ->
        if(canSwipe){
            when{
                canRead && (readDragging || readOffset>0f)->{
                    readDragging=true
                    readOffset=readSwipeOffset(readOffset+dx,width)
                }
                dragging || offset<0f->{
                    if(!dragging){dragging=true;if(expanded?.id!=id)reveal(null)}
                    offset=trayOffset(offset+dx,width)
                }
                dx>0f->{
                    if(canRead){
                        readDragging=true
                        if(expanded!=null)reveal(null)
                        readOffset=readSwipeOffset(dx,width)
                    }
                }
                dx<0f->{
                    dragging=true
                    offset=trayOffset(dx,width)
                }
            }
        }
    }
    LaunchedEffect(id,target,dragging,width,canSwipe) {
        if(!dragging && offset!=target) animate(offset,target,animationSpec=spring(dampingRatio=.86f,stiffness=430f)) { value,_ ->
            if(!dragging)offset=trayOffset(value,width)
        }
    }
    LaunchedEffect(id,readDragging,width,canSwipe) {
        if(!readDragging && readOffset!=0f) animate(readOffset,0f,animationSpec=spring(dampingRatio=.86f,stiffness=430f)) { value,_ ->
            if(!readDragging)readOffset=readSwipeOffset(value,width)
        }
    }
    val showActions by remember(id,width,canSwipe) { derivedStateOf { offset < -.5f } }
    val showRead by remember(id,width,canRead) { derivedStateOf { canRead && readOffset > .5f } }
    val starLabel=if(mail.star)"取消星标" else "加星标"
    val readLabel=if(mail.unread)"标为已读" else "标为未读"
    Box(modifier.fillMaxWidth().clipToBounds().background(colors.card)) {
        if(showRead && canRead) {
            // Same circular action button as the star/trash tray, revealed from the leading edge.
            Box(Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterLeft)
                .padding(horizontal=8.dp).graphicsLayer {
                    val p=(readOffset/width).coerceIn(0f,1f)
                    alpha=p;scaleX=.72f+.28f*p;scaleY=scaleX
                    translationX=-width*(1f-p)*.45f
                }) {
                SwipeButton(rightLabel ?: readLabel, rightIcon ?: if(mail.unread)mailOpenIcon else mailUnreadIcon,
                    Color(0xFF2B6CF6),false){}
            }
        }
        if(showActions && canSwipe) {
            Row(Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterRight)
                .padding(horizontal=8.dp).graphicsLayer {
                    val p=(-offset/width).coerceIn(0f,1f)
                    alpha=p;scaleX=.72f+.28f*p;scaleY=scaleX
                    translationX=width*(1f-p)*.45f
                },verticalAlignment=Alignment.CenterVertically) {
                if(leftPrimaryAction!=null && leftPrimaryLabel!=null && leftPrimaryIcon!=null)
                    SwipeButton(leftPrimaryLabel,leftPrimaryIcon,Color(0xFF2E9E5B),revealed && !dragging,leftPrimaryAction)
                else if(starEnabled) SwipeButton(starLabel,remember(mail.star){ readerIcon(1,mail.star) },Color(0xFFFFB120),revealed && !dragging,star)
                SwipeButton(trashLabel,trashIcon,Color(0xFFF34848),revealed && !dragging,trash)
            }
        }
        val rowModifier=Modifier.fillMaxWidth().absoluteOffset { IntOffset((offset+readOffset).roundToInt(),0) }
            .background(colors.card).then(if(checked)Modifier.background(colors.accentOnSurface.copy(alpha=.075f)) else Modifier)
            .draggable(drag,Orientation.Horizontal,enabled=canSwipe,onDragStopped={ speed ->
                if(canSwipe){
                    if(readDragging){
                        val trigger=shouldToggleRead(readOffset,speed,width)
                        readDragging=false
                        if(trigger){ if(rightAction!=null) rightAction() else toggleRead() }
                    }else if(dragging){
                        reveal(if(shouldReveal(offset,speed,width)) RevealedMail(id) else null)
                        dragging=false
                    }
                }
            }).semantics(mergeDescendants=true){
                if(selecting){ selected=checked; role=Role.Checkbox }
                else if(enabled) customActions=listOf(
                    CustomAccessibilityAction(readLabel){toggleRead();true},
                    CustomAccessibilityAction(starLabel){star();true},
                    CustomAccessibilityAction("移入回收站"){trash();true})
            }.combinedClickable(enabled=enabled || tapEnabled,onLongClickLabel="选择邮件",onLongClick=toggle,
                onClick={when{selecting->toggle();expanded!=null->reveal(null);else->open()}})
        Item(modifier=rowModifier,enabled=enabled || tapEnabled,contentPadding=PaddingValues(horizontal=16.dp,vertical=14.dp),
            trailing={ if(selecting) Checkbox(checked=checked,enabled=enabled) }) { Column { content() } }
    }
}

@Composable internal fun SelectionBar(count:Int,all:Boolean,busy:Boolean,close:()->Unit,toggleAll:()->Unit) {
    com.itos.coui.topappbar.TopAppBar(
        navigationIcon={T("取消",16,c=colors.accentOnSurface,m=Modifier.clickable(enabled=!busy,onClick=close).padding(12.dp))},
        title={ T(if(count==0)"选择邮件" else "已选择 $count 封",17,true) },
        actions={T(if(all)"取消全选" else "全选",16,c=colors.accentOnSurface,m=Modifier.clickable(enabled=!busy,onClick=toggleAll).padding(12.dp))})
}

@Composable internal fun BatchBar(mails:List<Letter>,busy:Boolean,progress:String,visible:Boolean=true,modifier:Modifier=Modifier,action:(BatchAction)->Unit) {
    val read=if(mails.any{it.unread})BatchAction.READ else BatchAction.UNREAD
    val star=if(mails.isNotEmpty() && mails.all{it.star})BatchAction.UNSTAR else BatchAction.STAR
    val labels=listOf(if(read==BatchAction.READ)"标为已读" else "标为未读",if(star==BatchAction.STAR)"加星标" else "取消星标","删除")
    val actions=listOf(read,star,BatchAction.TRASH)
    val icons=remember(star){listOf(navIcon(0),readerIcon(1,star==BatchAction.UNSTAR),trashIcon)}
    val enabled=!busy && mails.isNotEmpty()
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp),horizontalAlignment=Alignment.CenterHorizontally){
        if(progress.isNotEmpty())T(progress,13,c=colors.onSurfaceVariant,m=Modifier.padding(horizontal=18.dp,vertical=4.dp),lines=3)
        if(android.os.Build.VERSION.SDK_INT>=34) {
            com.itos.coui.floatingtoolbar.FloatingToolbar(items=labels.mapIndexed{i,s->
                com.itos.coui.floatingtoolbar.CouiFloatingToolbarItem(i,s,icons[i],enabled)
            },onItemClick={ if(enabled)action(actions[it]) },visible=visible)
        } else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
            labels.forEachIndexed{i,s-> Action(s,enabled){action(actions[i])} }
        }
    }
}
