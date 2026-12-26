#!/usr/bin/env bash
# Source regression guard for the reader reply/forward bubble menu and the inline
# half/full compose sheet (review follow-up A).
# Pure source assertions only: it does NOT build the app, run Gradle/JVM/kotlinc,
# touch Android runtime, network or credentials.
# Usage: ReaderReplyCheck.sh [source-root]
set -euo pipefail
root=${1:-"$(cd "$(dirname "$0")/../../.." && pwd)"}
[ -d "$root" ] || { echo "ReaderReplyCheck FAILED: missing root $root" >&2; exit 1; }
root=$(cd "$root" && pwd)

python3 - "$root" <<'PY'
import os, re, sys

root = sys.argv[1]
d = os.path.join(root, "app", "src", "main", "kotlin", "app", "shixin", "mail")
main_src = open(os.path.join(d, "MainActivity.kt"), encoding="utf-8").read()
compose_src = open(os.path.join(d, "ComposeMail.kt"), encoding="utf-8").read()
ui_path = os.path.join(d, "ReaderReplyUi.kt")
if not os.path.isfile(ui_path):
    print("ReaderReplyCheck FAILED: missing ReaderReplyUi.kt", file=sys.stderr)
    sys.exit(1)
ui_src = open(ui_path, encoding="utf-8").read()

def strip_comments(text):
    """Drop // line comments and /* */ block comments so docs never satisfy/forbid checks."""
    text = re.sub(r"/\*[\s\S]*?\*/", " ", text)
    return re.sub(r"//[^\n]*", " ", text)

ui = strip_comments(ui_src)
main = strip_comments(main_src)
compose = strip_comments(compose_src)

def fail(msg):
    print("ReaderReplyCheck FAILED: " + msg, file=sys.stderr)
    sys.exit(1)

def req(text, pat, label):
    if not re.search(pat, text, re.S):
        fail("missing " + label)

def forbid(text, pat, label):
    if re.search(pat, text, re.S):
        fail("forbidden " + label)

def fun_body(text, name):
    """Return the source of a (possibly private/internal) fun declaration body."""
    m = re.search(r"\bfun\s+" + re.escape(name) + r"\s*\(", text)
    if not m:
        fail("missing function " + name)
    # Skip the parameter list first: a default argument such as `= {}` must not be
    # mistaken for the function body.
    paren = text.find("(", m.end() - 1)
    depth_p = 0
    close = paren
    while close < len(text):
        if text[close] == "(":
            depth_p += 1
        elif text[close] == ")":
            depth_p -= 1
            if depth_p == 0:
                break
        close += 1
    opening = text.find("{", close)
    if opening == -1:
        fail("missing body of " + name)
    depth = 0
    i = opening
    while i < len(text):
        ch = text[i]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[m.start():i + 1]
        i += 1
    fail("unbalanced body of " + name)

# 1. Top bar: pencil removed, download keeps entry and inherits onSurface (light/dark).
forbid(main, r"readerPencilIcon", "top pencil icon reference")
forbid(main, r"readerForwardIcon", "legacy forward arrow icon reference")
req(main, r'TopIconAction\(readerDownloadIcon,"导出邮件",true,colors\.onSurface\)\{dismissReaderReplyMenu\(\);exportVisible\.value=true\}',
    "download stays enabled before the body loads, uses onSurface tint and keeps exportVisible")
forbid(main, r'TopIconAction\(readerDownloadIcon[^\n]*current\.body!=null', "download wrongly gated on a loaded body")
forbid(main, r'TopIconAction\(readerDownloadIcon[^\n]*colors\.accentOnSurface', "blue download tint removed")
forbid(ui, r'\brederPencil\b', "unused pencil helper")

# 2. Four-slot reader bar: slot 0 is the bubble menu, star/trash unchanged and slot 3 is
#    the original/translated/toggle label (原文 / 译文 / 翻译) that the translation group owns.
req(main,
    r'val labels=listOf\("回复 / 转发",if\(current\.star\)"取消收藏" else "收藏","删除",if\(translationComplete\)\{if\(currentOriginalMode\)"译文" else "原文"\}else "翻译"\)',
    "four-slot labels with slot 0 bubble and slot 3 original/translated/toggle")
req(main, r'listOf\(readerBubbleMenuIcon,readerIcon\(1,current\.star\),readerTrashIcon,readerIcon\(2,false\)\)',
    "slot icons bubble/star/trash/translate")
forbid(main, r'0->if\(current\.body!=null\)\{editor=EditDraft\(acc,respond\(current,true\)\);push\("editor"\)\}',
    "old slot 0 jumps to editor route")
req(main, r'ReaderBottomBar\(', "reader bottom bar host composable")
req(ui, r'fun readerBubbleMenuIcon\(\): ImageVector', "rounded bubble icon factory")
forbid(ui, r'fun readerBubbleMenuIcon[\s\S]{0,500}Q\d', "bubble icon must not contain arrow tail curves")

# 3. Menu geometry: the card must wrap its content (~111dp), never stretch to the screen.
card = fun_body(ui, "ReaderReplyMenuCard")
req(card, r'\.widthIn\(min = 111\.dp\)\s*\.width\(IntrinsicSize\.Max\)',
    "menu card wraps its content (~111dp) with a 111dp minimum width")
forbid(card, r'\.width\(IntrinsicSize\.Max\)\s*\.widthIn\(min = 111\.dp\)',
    "floor applied inside the intrinsic size (would not constrain the wrap)")
forbid(card, r'\.\s*fillMaxWidth\s*\(', "menu card fillMaxWidth (would stretch to screen width)")
row = fun_body(ui, "ReaderReplyMenuRow")
req(row, r'\.fillMaxWidth\(\)', "menu row fills the intrinsic card width")
req(row, r'\.heightIn\(min = 52\.dp\)', "menu row 52dp min height")
req(row, r'\.padding\(horizontal = 22\.dp\)', "menu row 22dp horizontal padding")
req(row, r'\.size\(22\.dp\)', "menu 22dp icons")
req(row, r'Spacer\(Modifier\.width\(12\.dp\)\)', "menu 12dp icon-label spacing")
# Divider: fixed width so it cannot inflate the intrinsic card.
req(card, r'Modifier\.width\(67\.dp\)\.height\(1\.dp\)', "menu divider fixed 67dp width")
forbid(card, r'\.fillMaxWidth\(\)\.padding\(horizontal = 22\.dp\)\.height\(1\.dp\)',
    "divider fillMaxWidth that stretched the menu card")
req(ui, r'RoundedCornerShape\(21\.dp\)', "menu 21dp corner radius")
req(ui, r'tween\(durationMillis = 180', "menu short animation")
req(card, r'ReaderReplyMenuRow\("回复"', "real ReaderReplyMenuRow reply call")
req(card, r'ReaderReplyMenuRow\("转发"', "real ReaderReplyMenuRow forward call")

# 4. Dismissal: Popup handles back/outside, no nested BackHandler that steals reader back;
#    dismissal only collapses the menu (never pops the reader, never deletes/stars).
req(ui, r'PopupProperties\(\s*focusable = true,\s*dismissOnBackPress = true,\s*dismissOnClickOutside = true\s*\)',
    "popup properties focusable + back + outside dismiss")
forbid(ui, r'dismissOnBackPress = false', "popup that ignored back")
menu_popup = fun_body(ui, "ReaderReplyMenuPopup")
forbid(menu_popup, r'BackHandler', "BackHandler inside the menu popup")
forbid(menu_popup, r'\bPopup\s*\([\s\S]{0,300}dismissOnBackPress\s*=\s*false', "popup back handling disabled")
req(main, r'onMenuDismiss=\{ dismissReaderReplyMenu\(\) \}', "menu dismiss only closes the menu")
req(main, r'val dismissReaderReplyMenu:\(\)->Unit=\{ readerReplyMenuOpen=false \}', "dismiss lambda only clears menu flag")
forbid(main, r'onMenuDismiss=\{[^}]*toTrash', "menu dismissal must not delete")
req(ui, r'menuOpen -> onMenuDismiss\(\)', "other slots only collapse an open menu")
req(ui, r'i == 0 -> onMenuToggle\(\)', "slot 0 toggles the menu")
req(main, r'onMenuToggle=\{ toggleReaderReplyMenu\(\) \}', "repeat tap on slot 0 toggles closed")
req(main, r'if\(itemEnabled\(0\)\)readerReplyMenuOpen=true', "toggle open gated by itemEnabled")

# 5. Anchor geometry without LayoutCoordinates; one aligned Box hosts capsule + disc + popup.
forbid(ui, r'LayoutCoordinates', "stored LayoutCoordinates")
forbid(ui, r'boundsInWindow', "window coordinate capture")
forbid(ui, r'\bonPlaced\b', "onPlaced anchor capture")
forbid(ui, r'\bonSizeChanged\b', "capsule size capture")
req(ui, r'override fun calculatePosition\([\s\S]{0,400}anchorBounds\.left', "popup x from anchorBounds.left")
req(ui, r'override fun calculatePosition\([\s\S]{0,700}anchorBounds\.top - gapPx - popupContentSize\.height',
    "popup y above the anchored capsule")
req(ui, r'\.align\(Alignment\.CenterStart\)\s*\.padding\(start = 10\.dp\)\s*\.size\(36\.dp\)',
    "decorative blue disc aligned inside the capsule Box")
req(ui, r'if \(menuOpen\) \{\s*ReaderReplyMenuPopup\(', "popup nested in the capsule Box")
# iconTint is not a confirmed CouiFloatingToolbarItem parameter: construct without it.
req(ui, r'if \(menuOpen && barEnabled\) CouiFloatingToolbarItem\(0, labels\[0\], icons\[0\], barEnabled, iconTint = accent\)',
    "open state tints slot 0 blue through the explicit iconTint branch")
forbid(ui, r'CouiFloatingToolbarItem\(0, labels\[0\], icons\[0\], barEnabled, iconTint = null\)',
    "nullable iconTint default passed to the toolbar item")
req(ui, r'CouiFloatingToolbarItem\(0, labels\[0\], icons\[0\], barEnabled\)', "four-argument slot 0 item")

# 6. Pre-34: same four-icon capsule instead of big text buttons, in the same Box.
forbid(ui, r'\bAction\(', "pre-34 text buttons removed from the reader bar")
forbid(main, r'labels\.forEachIndexed\{i,s->Action\(s', "legacy pre-34 text button row")
req(ui, r'if \(android\.os\.Build\.VERSION\.SDK_INT >= 34\)', "API 34 version gate retained")
req(ui, r'\} else \{\s*Row\(\s*Modifier\s*\.clip\(RoundedCornerShape\(50\)\)', "pre-34 icon capsule row")
req(ui, r'labels\.forEachIndexed \{ i, label ->', "pre-34 four icon slots")
req(ui, r'imageVector = icons\[i\]', "pre-34 icons use the slot icons")
req(ui, r'\.size\(ReaderSlot0ButtonSize\)', "pre-34 44dp icon slot")
req(ui, r'\.size\(22\.dp\)', "pre-34 22dp icons")

# 7. Half/full sheet: insets once, keyboard height, enter animation, hit blocking, closure safety.
sheet = fun_body(ui, "ReaderReplySheetHost")
req(sheet, r'\.safeDrawingPadding\(\)', "sheet container safe-drawing padding (status/nav/cutout)")
req(sheet, r'imePadding\(\)', "sheet IME avoidance")
forbid(sheet, r'navigationBarsPadding\(\)', "separate navigation bar padding on the sheet panel")
forbid(sheet, r'navigationBarsPadding\(\)\s*\.\s*imePadding\(\)', "double bottom inset handling")
req(sheet, r'WindowInsets\.ime\.getBottom\(density\) > 0', "keyboard-open detection")
req(sheet, r'keyboardOpen -> 1f', "panel fills the height above the keyboard")
req(sheet, r'ReaderSheetHalfFraction', "half detent fraction constant")
forbid(sheet, r'val halfH = \(maxH \* \.56f\)\.roundToInt\(\)\.coerceAtLeast\(\(maxH \* \.25f\)',
    "old half-of-remaining-height sheet sizing")
req(sheet, r'remember \{ Animatable\(0f\) \}', "sheet starts at 0 for the enter animation")
req(sheet, r'progress\.animateTo\(targetFraction, animationSpec = tween\(durationMillis = 240',
    "sheet animates in from the bottom edge")
req(sheet, r'\.pointerInput\(Unit\) \{\s*awaitPointerEventScope \{\s*while \(true\) \{\s*awaitPointerEvent\(\)\s*\}\s*\}\s*\}',
    "sheet panel hit blocker is a pure hit target (awaits without consuming)")
forbid(sheet, r'awaitPointerEvent\(\)\.changes\.forEach \{ it\.consume\(\) \}',
    "hit blocker consuming child pointer changes (breaks scroll/drag/selection)")
req(sheet, r'change\.consume\(\)\s*totalY \+= dragAmount',
    "drag handle keeps consuming only its own drag change")
req(sheet, r'clearAndSetSemantics \{\}', "scrim kept as a pure dismiss target")
req(sheet, r'onClick = \{ closeHolder\.value\(\) \}', "scrim routes to unified close")
req(sheet, r'val detentHolder = rememberUpdatedState\(detent\)', "detent holder for drag/callback closures")
req(sheet, r'val handleHolder = rememberUpdatedState\(handle\)', "handle holder for drag/callback closures")
req(sheet, r'val closeHolder = rememberUpdatedState<\(\) -> Unit>\(requestUnifiedClose\)', "close holder")
req(sheet, r'if \(h != null\) h\.requestClose\(\) else latestOnCloseRequest\.value\(\)',
    "unified close protection via editor requestClose")
req(sheet, r'BackHandler\(enabled = true\) \{ closeHolder\.value\(\) \}', "sheet back goes through unified close")
req(sheet, r'detectVerticalDragGestures\(', "drag handle gesture attached")
req(sheet, r'nextReaderSheetDetent\(cur, totalY, dragThresholdPx\)', "swipe detent transition function used")
req(sheet, r'nextReaderSheetDetentToggle\(detentHolder\.value\)', "accessibility detent toggle wired")
req(sheet, r'canInteract\?\.invoke\(\)', "drag gated by editor interactivity (nullable-safe invoke)")
req(sheet, r'canDismissSheet\?\.invoke\(\)', "swipe-down close gated by editor close protection (nullable-safe invoke)")
forbid(sheet, r'\?\.can(?:Interact|DismissSheet)\(\)', "nullable call on the optional close handle")
forbid(ui, r'rememberUpdatedStateSafely', "redundant updated-state wrapper")
req(sheet, r'DisposableEffect\(request\.sessionId\)\s*\{\s*latestOnCloseController\.value\.invoke\(\{ closeHolder\.value\(\) \}\)\s*\n\s*onDispose \{ latestOnCloseController\.value\.invoke\(null\) \}',
    "close controller registered through the fresh holder")

# 8. Compose editor: embedded mode is single-instance, close protection and IME ownership.
req(compose, r'MailEditorCloseHandle\(', "typed close handle exposed by MailEditor")
req(compose, r'BackHandler\(enabled = !embedded\) \{ onEditorBack\(\) \}', "embedded editor does not double-handle back")
req(compose, r'readerDraftDirty\(baseline, d\)', "dirty baseline protection for embedded close")
req(compose, r'requestClose = \{ onEditorBackState\.value\(\) \}', "handle requestClose routes to the latest guarded back")
req(compose, r'val onEditorBackState = rememberUpdatedState<\(\) -> Unit>\(\{ onEditorBack\(\) \}\)',
    "handle closure refreshed through rememberUpdatedState")
forbid(compose, r'requestClose = \{ onEditorBack\(\) \}', "structurally captured onEditorBack in the remembered handle")
forbid(compose, r'\.semantics \{[^}]*role = Role\.Button', "duplicate Role.Button inside semantics (set by clickable)")
req(compose, r'askSaveDraft = true', "edited content asks save/discard/cancel")
req(compose, r'val dirty = if \(embedded\) readerDraftDirty\(baseline, d\) else !d\.blank',
    "normal compose draft.blank behavior unchanged")
req(compose, r'\.then\(if \(embedded\) Modifier else Modifier\.safeDrawingPadding\(\)\.imePadding\(\)\)',
    "embedded editor does not repeat insets; standalone keeps safeDrawing+IME")
req(compose, r'\.padding\(vertical = if \(embedded\) 0\.dp else 8\.dp\)', "standalone compose padding unchanged")
req(compose, r'expandedCcBcc', "collapsible empty Cc/Bcc for the half sheet")
req(compose, r'val ccBccFilled = d\.cc\.isNotBlank\(\) \|\| d\.bcc\.isNotBlank\(\)', "non-empty Cc/Bcc stay visible")
req(compose, r'RecipientEditor\("抄送"', "Cc editor retained")
req(compose, r'RecipientEditor\("密送"', "Bcc editor retained")
req(compose, r'ComposeFieldRow\("主题"', "subject field retained")
req(compose, r'"正文"', "body field retained")
req(ui, r'MailEditor\(', "MailEditor mounted inside the sheet")
req(ui, r'embedded = true', "MailEditor embedded mode reused")
req(ui, r'start = request\.start', "reuses EditDraft prepared from respond")
req(ui, r'fun readerRespondDraft\(mail: Letter, forward: Boolean\): Draft = respond\(mail, forward\)',
    "reply/forward prefill delegates to original respond")

# 9. Notification pending protection & backFrom pop-before-clear audit.
req(main, r'if\(stack\.lastOrNull\(\)=="editor"\)return@LaunchedEffect', "original editor notification deferral preserved")
req(main, r'if\(top=="reader" && stack\.lastOrNull\(\)=="reader" && \(readerReplySession!=null \|\| readerReplyMenuOpen\)\)[\s\S]{0,250}return',
    "backFrom guards active reader sheet/menu before pop")
req(main, r'if\(!busy\)note=""\s*pop\(\)\s*when\(top\)', "backFrom still pops before clearing state")
host_open = main.find("ReaderReplySheetHost(")
if host_open == -1:
    fail("reader sheet host mounted")
if main.count("ReaderReplySheetHost(") != 1:
    fail("reader sheet host must be mounted exactly once")
thread_open = main.find('"thread" -> {')
if thread_open == -1 or host_open > thread_open:
    fail("sheet host must sit in the outer reader route before the thread branch")
before_host = main[:host_open]
rl = before_host.rfind('"reader" -> {')
if rl == -1 or host_open < rl:
    fail("sheet host must stay inside the reader route")
# The host must be at the reader route's own level: the reader block still owns braces
# and the host is no longer nested inside the acc!=null / startIndex branches.
reader_seg = main[rl:host_open]
depth = 0
for ch in reader_seg:
    if ch == "{":
        depth += 1
    elif ch == "}":
        depth -= 1
if depth != 1:
    fail("sheet host is nested inside reader branches (brace depth %d, expected 1)" % depth)
forbid(before_host[rl:], r'else \{\s*val exportVisible', "reader branches unchanged marker") if False else None
# Session must survive background mail removal: both fallbacks wait for the reply session to end.
req(main, r'if\(open==0L \|\| startIndex<0\)\{LaunchedEffect\(stack\.lastOrNull\(\),readerReplySession==null\)\{if\(stack\.lastOrNull\(\)=="reader" && readerReplySession==null\)backFrom\("reader"\)\}\}',
    "empty-list fallback waits for the reply session to finish")
req(main, r'if\(acc==null\)\{LaunchedEffect\(stack\.lastOrNull\(\),readerReplySession==null\)\{if\(stack\.lastOrNull\(\)=="reader" && readerReplySession==null\)backFrom\("reader"\)\}\}',
    "missing-account fallback waits for the reply session to finish")
forbid(main, r'LaunchedEffect\(stack\.lastOrNull\(\)\)\{if\(stack\.lastOrNull\(\)=="reader"\)backFrom\("reader"\)\}',
    "reader fallback that force-closes a live reply session")
forbid(main, r'if\(readerReplySession!=null\)\{?[^\n]*clearReaderReplySession\(\)', "force-clearing a live reply session")
req(main, r'backHandlerEnabled=readerReplySession==null && !readerReplyMenuOpen',
    "PredictiveBackNavDisplay disabled while sheet/menu open")

print("ReaderReplyCheck static assertions OK")
PY

echo "ReaderReplyCheck OK"
