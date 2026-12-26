#!/usr/bin/env bash
# Static source regression guard for the reader reply/forward menu and compact half-sheet.
# No build, compiler, JVM, network or Android runtime is used.
set -euo pipefail
root=${1:-"$(cd "$(dirname "$0")/../../.." && pwd)"}
[ -d "$root" ] || { echo "ReaderReplyCheck FAILED: missing root $root" >&2; exit 1; }
root=$(cd "$root" && pwd)

python3 - "$root" <<'PY'
import os, re, sys

root = sys.argv[1]
d = os.path.join(root, "app", "src", "main", "kotlin", "app", "shixin", "mail")
def read(name):
    return open(os.path.join(d, name), encoding="utf-8").read()
def strip(text):
    text = re.sub(r"/\*[\s\S]*?\*/", " ", text)
    return re.sub(r"//[^\n]*", " ", text)
ui = strip(read("ReaderReplyUi.kt"))
main = strip(read("MainActivity.kt"))
compose = strip(read("ComposeMail.kt"))
recipient = strip(read("RecipientUi.kt"))
controls = strip(read("MailControls.kt"))

def fail(msg):
    print("ReaderReplyCheck FAILED: " + msg, file=sys.stderr)
    sys.exit(1)
def req(text, pat, label):
    if not re.search(pat, text, re.S): fail("missing " + label)
def forbid(text, pat, label):
    if re.search(pat, text, re.S): fail("forbidden " + label)

# 1. Reader top bar / bottom bar.
forbid(main, r"readerPencilIcon", "top pencil icon reference")
forbid(main, r"readerForwardIcon", "legacy forward arrow reference")
req(main, r'TopIconAction\(readerDownloadIcon,"导出邮件",true,colors\.onSurface\)\{dismissReaderReplyMenu\(\);exportVisible\.value=true\}',
    "download stays enabled and follows onSurface tint")
req(main, r'listOf\(readerBubbleMenuIcon,readerIcon\(1,current\.star\),readerTrashIcon,readerIcon\(2,false\)\)',
    "slot icons bubble/star/trash/translate")
req(ui, r'fun readerBubbleMenuIcon\(\): ImageVector', "rounded bubble icon factory")
forbid(ui, r'fun readerBubbleMenuIcon[\s\S]{0,500}Q\d', "bubble icon must not have arrow tail")

# 2. Four slots stay inline (no fixed-width box -> COUI never folds delete/translate into "⋮"),
#    no decorative blue disc, and the menu is anchored to the measured capsule geometry.
forbid(ui, r'ReaderBarWidth', "fixed capsule width constant")
forbid(ui, r'\.width\(\s*200\.dp\s*\)', "fixed 200dp width constraint around the toolbar")
forbid(ui, r'Box\(Modifier\.width\([A-Za-z0-9_.]+\)\s*,\s*contentAlignment = Alignment\.Center\)',
    "fixed-width anchor box around the toolbar")
forbid(ui, r'\.size\(36\.dp\)', "decorative 36dp blue disc")
forbid(ui, r'\.align\(Alignment\.CenterStart\)', "decorative disc aligned to the capsule start")
forbid(ui, r'accent\.copy\(alpha = \.12f\)', "decorative accent disc background")
req(ui, r'Box\(contentAlignment = Alignment\.Center\) \{\s*if \(android\.os\.Build\.VERSION\.SDK_INT >= 34\)',
    "wrap-content anchor Box without a width constraint")
req(ui, r'CouiFloatingToolbarItem\(3, labels\[3\], icons\[3\], itemEnabled\(3\)\)',
    "fourth slot (delete/translate side) built inline, never overflowed")
req(ui, r'CouiFloatingToolbarItem\(2, labels\[2\], icons\[2\], itemEnabled\(2\)\)', "third slot built inline")
req(ui, r'private val ReaderBarCapsuleWidth = 200\.dp', "visible capsule width constant")
req(ui, r'\(CouiFloatingToolbarDefaults\.containerHeight - CouiFloatingToolbarDefaults\.height\) / 2',
    "capsule top inset from COUI containerHeight/height")
req(ui, r'\.onGloballyPositioned \{ capsuleBounds\.value = it\.boundsInWindow\(\) \}',
    "capsule node bounds measured in window coordinates")
req(ui, r'capsuleBounds: State<Rect\?>', "measured capsule bounds passed to the popup")
req(ui, r'if \(menuOpen\) \{\s*ReaderReplyMenuPopup\(', "popup nested in the capsule anchor Box")
req(ui, r'val capsuleCenterX = bounds\?\.center\?\.x\?\.roundToInt\(\) \?: anchorBounds\.center\.x',
    "menu x from the measured capsule centre")
req(ui, r'val x = capsuleCenterX - capsuleWidthPx / 2', "menu left edge equals the visible capsule left edge")
req(ui, r'val capsuleTop = \(bounds\?\.top\?\.roundToInt\(\) \?: anchorBounds\.top\) \+ capsuleTopInsetPx',
    "menu y anchored to the visible capsule top, not the 76dp node top")
req(ui, r'val y = \(capsuleTop - gapPx - popupContentSize\.height\)\.coerceAtLeast\(0\)',
    "menu bottom sits ReaderMenuGap above the visible capsule top")
req(ui, r'capsuleTopInsetPx = capsuleTopInsetPx', "popup receives the capsule top inset")
req(ui, r'x\.coerceIn\(0, \(windowSize\.width - popupContentSize\.width\)\.coerceAtLeast\(0\)\)',
    "window width bounds guard kept")
req(ui, r'if \(menuOpen && barEnabled\) CouiFloatingToolbarItem\(0, labels\[0\], icons\[0\], barEnabled, iconTint = accent\)',
    "open state still paints only the bubble icon blue")
req(ui, r'RoundedCornerShape\(21\.dp\)', "menu 21dp corner radius")
req(ui, r'\.widthIn\(min = 111\.dp\)', "menu 111dp minimum width")
req(ui, r'\.heightIn\(min = 52\.dp\)', "menu 52dp row height")
req(ui, r'\.padding\(horizontal = 22\.dp\)', "menu symmetric 22dp padding")
req(ui, r'tween\(durationMillis = 180', "menu short animation")
req(ui, r'ReaderReplyMenuRow\("回复"', "reply menu row")
req(ui, r'ReaderReplyMenuRow\("转发"', "forward menu row")
req(ui, r'PopupProperties\(\s*focusable = true,\s*dismissOnBackPress = true,\s*dismissOnClickOutside = true\s*\)',
    "menu closes on back/outside")
forbid(ui, r'dismissOnBackPress = false', "popup ignoring back")
req(main, r'onMenuDismiss=\{ dismissReaderReplyMenu\(\) \}', "menu dismiss only closes menu")
req(main, r'val dismissReaderReplyMenu:\(\)->Unit=\{ readerReplyMenuOpen=false \}', "dismiss lambda clears only menu flag")
req(ui, r'menuOpen -> onMenuDismiss\(\)', "other slots only collapse open menu")
req(ui, r'i == 0 -> onMenuToggle\(\)', "slot 0 toggles menu")

# 3. Half-sheet follows keyboard only; no drag handle, manual full-screen toggle or duplicate header.
sheet_start = ui.find("internal fun ReaderReplySheetHost(")
if sheet_start < 0: fail("missing ReaderReplySheetHost")
sheet = ui[sheet_start:]
req(sheet, r'WindowInsets\.ime\.getBottom\(density\) > 0', "keyboard detection")
req(sheet, r'val targetFraction = if \(keyboardOpen\) 1f else ReaderSheetHalfFraction', "half default / auto full on IME")
forbid(sheet, r'detectVerticalDragGestures', "manual drag gesture removed")
forbid(sheet, r'ReaderSheetDetent', "manual detent toggle removed")
forbid(sheet, r'"展开"|"半屏"', "manual expand/half buttons removed")
forbid(sheet, r'\.height\(40\.dp\)', "old drag handle row removed")
req(sheet, r'\.safeDrawingPadding\(\)', "safe drawing insets")
req(sheet, r'\.imePadding\(\)', "IME padding")
req(sheet, r'\.pointerInput\(Unit\)\s*\{\s*awaitPointerEventScope\s*\{\s*while \(true\)\s*\{\s*awaitPointerEvent\(\)\s*\}\s*\}\s*\}',
    "hit blocker without consuming child events")
req(sheet, r'BackHandler\(enabled = true\) \{ closeHolder\.value\(\) \}', "sheet back routes to close guard")
req(sheet, r'if \(h != null\) h\.requestClose\(\) else latestOnCloseRequest\.value\(\)', "unified close guard")
req(sheet, r'embeddedTitle = request\.mode\.title', "reply/forward title passed to editor")
req(sheet, r'embedded = true', "embedded MailEditor reused")
req(sheet, r'start = request\.start', "reply/forward draft reused")

# 4. Embedded editor matches the compact reference: one blue-text top bar and tight fields.
req(compose, r'embeddedTitle: String\? = null', "embedded title parameter")
req(compose, r'private fun ComposeTextButton\(label: String, enabled: Boolean, onClick: \(\) -> Unit\)', "blue text action button")
req(compose, r'ComposeTextButton\("取消", !sending && !switching && current != null\) \{ requestClose\(\) \}', "blue cancel action")
req(compose, r'T\(embeddedTitle \?: "回复", 18, true', "centered reply/forward title")
req(compose, r'if \(sending \|\| switching\) "处理中…" else "发送"', "blue send action label")
req(compose, r'RecipientEditor\(\s*"收件人", d\.to, inputsEnabled, book,\s*RecipientField\.TO, vault, compact = true\s*\)', "compact recipient row")
req(compose, r'ComposeFieldRow\("主题", d\.subject, inputsEnabled, compact = true, limit = 300\)', "compact subject row")
req(compose, r'"正文", d\.body, bodyEnabled, multiline = true, compact = true, limit = 140000', "compact body row")
forbid(compose, r'expandedCcBcc', "old cc/bcc fold row removed")
forbid(compose, r'添加抄送 / 密送', "old cc/bcc placeholder removed")
req(recipient, r'compact: Boolean = false', "RecipientEditor compact parameter")
req(recipient, r'if \(compact\) 46\.dp else 52\.dp', "compact recipient row height")
req(recipient, r'if \(compact\) 6\.dp else 10\.dp', "compact recipient vertical padding")
req(controls, r'compact: Boolean = false', "ComposeFieldRow compact parameter")
req(controls, r'if \(compact\) 12\.dp else 16\.dp', "compact field line inset")
req(compose, r'\.then\(if \(embedded\) Modifier else Modifier\.safeDrawingPadding\(\)\.imePadding\(\)\)', "embedded editor does not duplicate insets")
req(compose, r'BackHandler\(enabled = !embedded\) \{ onEditorBack\(\) \}', "embedded back handled by host")

# 5. Reply starts empty (no quote); forward keeps its forwarded body; recipient/subject/parent stay.
req(ui, r'if \(forward\) respond\(mail, true\)', "forward delegates to existing respond")
req(ui, r'body = ""', "reply body starts empty")
req(ui, r'parent = mail\.messageId', "reply keeps conversation parent")
forbid(ui, r'respond\(mail, false\)', "reply must not use quoted respond")

# 6. Session lifecycle protection retained.
req(main, r'if\(stack\.lastOrNull\(\)=="editor"\)return@LaunchedEffect', "notification editor deferral")
req(main, r'if\(top=="reader" && stack\.lastOrNull\(\)=="reader" && \(readerReplySession!=null \|\| readerReplyMenuOpen\)\)[\s\S]{0,250}return',
    "backFrom guards active reply session")
req(main, r'if\(!busy\)note=""\s*pop\(\)\s*when\(top\)', "backFrom pops before clearing state")
if main.count("ReaderReplySheetHost(") != 1: fail("sheet host must be mounted exactly once")
req(main, r'backHandlerEnabled=readerReplySession==null && !readerReplyMenuOpen', "predictive back disabled while sheet open")
forbid(main, r'if\(readerReplySession!=null\)\{?[^\n]*clearReaderReplySession\(\)', "never force-clear live reply")
print("ReaderReplyCheck static assertions OK")
PY

echo "ReaderReplyCheck OK"
