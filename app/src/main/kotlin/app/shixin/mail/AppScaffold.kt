package app.shixin.mail
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.rememberCouiImeInsets
import com.itos.coui.scroll.couiVerticalScroll
import com.itos.coui.theme.CouiTheme

@Composable internal fun DetailPage(
    title:String, onBack:()->Unit, ime:Boolean=false,
    content:@Composable ()->Unit
){
    val scroll=rememberScrollState()
    val behavior=com.itos.coui.topappbar.CouiTopAppBarDefaults.exitUntilCollapsedScrollBehavior(scroll)
    val density=androidx.compose.ui.platform.LocalDensity.current
    val insets=rememberCouiImeInsets()
    val imeModifier=if(ime)Modifier.windowInsetsPadding(insets) else Modifier
    com.itos.coui.layout.Scaffold(
        modifier=Modifier.nestedScroll(behavior.nestedScrollConnection),
        topBar={
            com.itos.coui.topappbar.LargeTopAppBar(
                title={BasicText(title,style=com.itos.coui.theme.LocalCouiTextStyle.current,maxLines=1,overflow=TextOverflow.Ellipsis)},
                scrollBehavior=behavior,
                navigationIcon={RoundBack{onBack()}}
            )
        }
    ){pad->
        val sectionPad=remember(behavior.state,pad,density){behavior.state.contentPadding(pad,density)}
        Column(Modifier.fillMaxSize().then(imeModifier).couiVerticalScroll(scroll).padding(sectionPad).padding(bottom=CouiPageDefaults.groupSpacing)){
            content()
        }
    }
}

// As in the Demo root: popups sample the window, bars sample Scaffold content.
@Composable internal fun MailWindow(content: @Composable () -> Unit) {
    CouiTheme(darkTheme = isSystemInDarkTheme()) {
        val toast = remember { ShixinToastState() }
        com.itos.coui.menu.ProvideCouiMenuBackdrop(isolateContent = false) { windowSource ->
            Box(Modifier.fillMaxSize().then(windowSource).background(colors.background)) {
                CompositionLocalProvider(LocalShixinToast provides toast) { content() }
                ShixinToastHost(toast, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}
