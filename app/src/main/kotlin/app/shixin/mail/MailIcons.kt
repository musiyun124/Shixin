package app.shixin.mail
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

internal fun navIcon(i:Int):ImageVector {
 val d=listOf("M5.5 5.5H18.5Q21 5.5 21 8V16Q21 18.5 18.5 18.5H5.5Q3 18.5 3 16V8Q3 5.5 5.5 5.5Z M3.6 8.2L10.8 12.6Q12 13.3 13.2 12.6L20.4 8.2","M8 7A4 4 0 1 1 16 7A4 4 0 1 1 8 7 M4 21C4 12 20 12 20 21Z","M3 7H7M13 7H21 M7 7A3 3 0 1 1 13 7A3 3 0 1 1 7 7 M3 17H11M17 17H21 M11 17A3 3 0 1 1 17 17A3 3 0 1 1 11 17")[i]
 return ImageVector.Builder("nav$i",24.dp,24.dp,24f,24f).addPath(pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toNodes(),stroke=SolidColor(Color.Black),strokeLineWidth=1.9f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
}

internal fun readerIcon(i:Int,star:Boolean):ImageVector{
 val path=listOf("M10 5L3 11L10 17V13Q18 13 21 20Q21 9 10 9Z","M12 2L15 9L22 10L17 15L18 22L12 18L6 22L7 15L2 10L9 9Z","M2 6H14M8 3V6M12 6Q10 14 3 17M5 9L11 15M12 21L17 9L22 21M14 17H20","M5 12H5.5M12 12H12.5M19 12H19.5")[i]
 return ImageVector.Builder("action$i",24.dp,24.dp,24f,24f).addPath(pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(path).toNodes(),fill=if(i==1&&star)SolidColor(Color.Black) else null,stroke=SolidColor(Color.Black),strokeLineWidth=if(i==3)3f else 1.8f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
}

private fun readerStroke(name:String,path:String,width:Float=1.85f)=ImageVector.Builder(name,24.dp,24.dp,24f,24f).addPath(
 pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString(path).toNodes(),
 stroke=SolidColor(Color.Black),strokeLineWidth=width,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
internal val readerDownloadIcon by lazy{readerStroke("Download","M12 4V15 M7.5 10.5L12 15L16.5 10.5 M5 19.5H19")}
internal val readerTrashIcon by lazy{readerStroke("ReaderTrash","M3 6H21 M9 6V3H15V6 M5 6L6 20Q6 21 8 21H16Q18 21 18 20L19 6 M10 10V17 M14 10V17")}
internal val selectAllIcon by lazy{
 ImageVector.Builder("SelectAll",24.dp,24.dp,24f,24f)
  .addPath(pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString("M3.2 7.1L5.4 9.3L9 5.1 M3.2 12.3L5.4 14.5L9 10.3 M3.2 17.5L5.4 19.7L9 15.5").toNodes(),
   stroke=SolidColor(Color.Black),strokeLineWidth=1.6f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round)
  .addPath(pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString("M11.8 7.1H20.8 M11.8 12.3H20.8 M11.8 17.5H20.8").toNodes(),
   stroke=SolidColor(Color.Black),strokeLineWidth=1.6f,strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round)
  .build()
}

@Composable internal fun TopIconAction(icon:ImageVector,label:String,enabled:Boolean,tint:Color=colors.onSurface,onClick:()->Unit){
 if(android.os.Build.VERSION.SDK_INT>=34){
  com.itos.coui.topappbar.TopAppBarButton(onClick={if(enabled)onClick()}){
   com.itos.coui.icon.Icon(Modifier.size(24.dp),imageVector=icon,contentDescription=label,
    tint=if(enabled)tint else colors.onSurface.copy(alpha=.38f))
  }
 }else{
  Box(Modifier.size(48.dp).clickable(enabled=enabled,onClick=onClick),contentAlignment=Alignment.Center){
   com.itos.coui.icon.Icon(Modifier.size(24.dp),imageVector=icon,contentDescription=label,
    tint=if(enabled)tint else colors.onSurface.copy(alpha=.38f))
  }
 }
}

internal fun composeIcon()=ImageVector.Builder("compose",24.dp,24.dp,24f,24f).addPath(
 pathData=androidx.compose.ui.graphics.vector.PathParser().parsePathString("M12 4V20M4 12H20").toNodes(),stroke=SolidColor(Color.White),strokeLineWidth=2f,strokeLineCap=StrokeCap.Round).build()
internal val addContactIcon by lazy{readerStroke("AddContact","M12 4V20 M4 12H20",1.9f)}
