#!/usr/bin/env bash
# Offline STATIC regression check for compact export/preview layout and explicit-save original EML flow.
#
# Scope (bash + python3 source assertions only -- no compiler, no JVM, no Gradle, no APK):
#   1. Structural balance + delegation assertions for ExportUi.kt / ExportOptionsUi.kt / ExportCompactUi.kt /
#      ExportSheetState.kt / EmlInfo.kt.
#   2. Compact panel text, touch/minHeight budgets, sheet height budget and fallback scrolling.
#   3. EML explicit-save flow: selecting EML never fetches/writes; exactly one exportOriginalEml call site;
#      no automatic share anywhere (manual Share button only); local-only EmlInfo metadata.
#   4. Presence checks that the real regression suites (EmlCheck.kt / ExportSheetCheck.kt / ExportCheck.kt)
#      still carry the explicit-save gate, no-auto-share, compact-budget and EML-isolation assertions, and
#      that EmlCheck exercises the REAL EmlSaveController instead of a copied gate.
#
# The Kotlin suites themselves are compiled and executed by the full `check-mail.sh` run before a build.
# This script intentionally does NOT run kotlinc/java, Gradle, check-mail.sh, network, signing, or private mail.
# Usage: bash app/src/check/ExportCompactCheck.sh [source-root]
set -euo pipefail

root=${1:-"$(cd "$(dirname "$0")/../../.." && pwd)"}
[ -d "$root" ] || { echo "ExportCompactCheck FAILED: missing root $root" >&2; exit 1; }
root=$(cd "$root" && pwd)

python3 - "$root" <<'PY'
import os
import re
import sys

root = sys.argv[1]
d = os.path.join(root, "app", "src", "main", "kotlin", "app", "shixin", "mail")
c = os.path.join(root, "app", "src", "check")
checks_run = 0


def fail(msg):
    print("ExportCompactCheck FAILED: " + msg, file=sys.stderr)
    sys.exit(1)


def read(path):
    if not os.path.isfile(path):
        fail("missing file " + path)
    with open(path, encoding="utf-8") as f:
        return f.read()


def check(cond, msg="assertion failed"):
    global checks_run
    checks_run += 1
    if not cond:
        fail(msg)


def has(src, pattern):
    """Whitespace/format tolerant source match (other groups may reformat while fixing colors/clamps)."""
    return re.search(pattern, src) is not None


def strip_comments(src):
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    src = re.sub(r"//[^\n]*", "", src)
    return src


_DECL = r"(?:(?:private|internal|public)\s+)?(?:suspend\s+)?(?:inline\s+)?fun\s+"


def _try_extract_fn(src, name):
    m = re.search(_DECL + re.escape(name) + r"\s*\(", src)
    if not m:
        return None
    # Skip parameter list parentheses (default params like onDismiss: () -> Unit = { ... } contain braces).
    pos = m.end() - 1
    pdepth = 0
    instr = False
    while pos < len(src):
        ch = src[pos]
        if instr:
            if ch == '\\':
                pos += 2
                continue
            if ch == '"':
                instr = False
        else:
            if ch == '"':
                instr = True
            elif ch == '(':
                pdepth += 1
            elif ch == ')':
                pdepth -= 1
                if pdepth == 0:
                    pos += 1
                    break
        pos += 1
    # Skip optional return type : Foo<Bar> until '{' or '=' (expression body).
    while pos < len(src) and src[pos] not in '{=':
        pos += 1
    if pos >= len(src) or src[pos] == '=':
        return None
    b = pos
    depth = 0
    i = b
    in_str = False
    while i < len(src):
        ch = src[i]
        if in_str:
            if ch == "\\":
                i += 2
                continue
            if ch == '"':
                in_str = False
        else:
            if ch == '"':
                in_str = True
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    return src[m.start():i + 1]
        i += 1
    return None


def extract_fn(src, name):
    body = _try_extract_fn(src, name)
    if body is None:
        fail("function not found or unparsable: " + name)
    return body


def fn_containing(src, token):
    """Fallback for renamed functions: return the function body that contains `token`."""
    idx = src.find(token)
    if idx < 0:
        return None
    decls = list(re.finditer(_DECL + r"(\w+)\s*\(", src[:idx]))
    for decl in reversed(decls):
        body = _try_extract_fn(src[decl.start():], decl.group(1))
        if body is not None and token in body:
            return body
    return None


def body_of(src, name, tokens=()):
    """Body of `name`, or (if a fix renamed it) the function enclosing one of its core tokens."""
    body = _try_extract_fn(src, name)
    if body is not None:
        return body
    for tok in tokens:
        body = fn_containing(src, tok)
        if body is not None:
            return body
    fail("function not found: " + name)


ui = strip_comments(read(os.path.join(d, "ExportUi.kt")))
opts = strip_comments(read(os.path.join(d, "ExportOptionsUi.kt")))
compact = strip_comments(read(os.path.join(d, "ExportCompactUi.kt")))
state_src = strip_comments(read(os.path.join(d, "ExportSheetState.kt")))
eml_info_src = strip_comments(read(os.path.join(d, "EmlInfo.kt")))
eml_export = strip_comments(read(os.path.join(d, "EmlExport.kt")))
eml_source = strip_comments(read(os.path.join(d, "EmlSource.kt")))
eml_data = strip_comments(read(os.path.join(d, "EmlData.kt")))
sheet_check = read(os.path.join(c, "ExportSheetCheck.kt"))
eml_check = read(os.path.join(c, "EmlCheck.kt"))
export_check = read(os.path.join(c, "ExportCheck.kt"))

# 1. Structural balance and delegation to compact widgets.
for label, src in [("ExportUi", ui), ("ExportOptionsUi", opts), ("ExportCompactUi", compact),
                   ("ExportSheetState", state_src), ("EmlInfo", eml_info_src)]:
    check(src.count("{") == src.count("}"), label + " braces unbalanced")
    check(src.count("(") == src.count(")"), label + " parentheses unbalanced")

for name, target in [
    ("ExportMethodCards", "ExportCompactMethodCards"),
    ("ExportSectionLabel", "ExportCompactSectionLabel"),
    ("ExportContentSelector", "ExportCompactContentSelector"),
    ("ExportScopeOptions", "ExportCompactScopeOptions"),
    ("ExportQualitySelector", "ExportCompactQualitySelector"),
    ("ExportLogoSwitchRow", "ExportCompactLogoSwitchRow"),
    ("ExportSummaryBanner", "ExportCompactSummaryBanner"),
    ("ExportGenerateButton", "ExportCompactPrimaryButton"),
]:
    body = extract_fn(opts, name)
    check(has(body, re.escape(target) + r"\s*\("), f"ExportOptionsUi.{name} must delegate to {target}")

# 2. Compact panel content, touch/minHeight budgets and fallback scrolling.
check(has(compact, r"includeFontPadding\s*=\s*false"), "compact text disables includeFontPadding")
check(has(compact, r"PlatformTextStyle\(\s*includeFontPadding\s*=\s*false\s*\)"),
      "compact text uses PlatformTextStyle(includeFontPadding = false)")
check(has(compact, r"lineHeight\s*=\s*lineHeight\.sp"), "compact text style applies explicit lineHeight.sp")
check(has(compact, r"LineHeightStyle\.Alignment\.Center"), "compact text style centers line height alignment")
check("LineHeightStyle.Mode.Tight" not in compact and "Mode.Tight" not in compact,
      "compact text style no longer depends on LineHeightStyle.Mode.Tight")
for required_text in [
    "长图导出", "原始邮件", "导出内容", "完整邮件（默认）", "仅邮件正文", "自定义截取范围",
    "图片质量", "显示拾信标志", "生成长图",
]:
    check(required_text in compact or required_text in ui, "compact panel missing text: " + required_text)
check(has(compact, r"heightIn\(\s*min\s*=\s*48\.dp\s*\)"), "logo switch row budgets COUI Switch real 48dp minHeight")
check(has(compact, r"heightIn\(\s*min\s*=\s*44\.dp\s*\)") and
      has(compact, r"contentPadding\s*=\s*PaddingValues\(\s*horizontal\s*=\s*12\.dp\s*,\s*vertical\s*=\s*4\.dp\s*\)"),
      "compact buttons budget COUI defaultMinSize(44dp) and explicit contentPadding")
check(has(compact, r"import androidx\.compose\.foundation\.layout\.PaddingValues"),
      "PaddingValues import present for button contentPadding")
# v0.6.142: the compact header carries NO top-right × close button (user request). Dismissal stays
# with the COUI BottomSheet itself (tap outside -> onDismissRequest = dismissSheet) and the back
# gesture, so the header only renders the title + optional subtitle with symmetric 14dp padding.
header_body = extract_fn(compact, "ExportCompactHeader")
check(header_body is not None, "ExportCompactHeader still exists")
check("onClose" not in header_body, "compact header must not declare or call onClose any more")
check("Icon(" not in header_body and "IconButton(" not in header_body and "clickable(" not in header_body,
      "compact header must not render a close button/icon")
check("关闭导出面板" not in header_body, "compact header no longer carries a close contentDescription")
check("exportCompactCloseTouchDp" not in compact and "compactCloseIcon" not in compact,
      "close-button dp helper and icon vector are deleted from ExportCompactUi")
check(has(header_body, r"padding\(\s*start\s*=\s*14\.dp\s*,\s*end\s*=\s*14\.dp\s*,\s*top\s*=\s*1\.dp\s*,\s*bottom\s*=\s*6\.dp\s*\)"),
      "compact header padding is symmetric again (14dp / 14dp)")
check("BasicText(" in header_body and has(header_body, r"text\s*=\s*title"),
      "compact header still renders its title")
check(has(header_body, r"if\s*\(\s*subtitle != null\s*\)"), "compact header still renders the optional subtitle")
check("onClick = onClick" not in header_body, "compact header must not reference undeclared onClick")
check(has(compact, r"onClick\s*=\s*onClick") and
      has(extract_fn(compact, "ExportCompactPrimaryButton"), r"onClick\s*=\s*onClick"),
      "compact primary Button keeps its own onClick parameter")
check(has(compact, r"width\s*=\s*1\.dp"), "method cards use 1dp thin border (no thick border)")
check(has(compact, r"fontScale\s*>\s*1\.25f") and has(compact, r"screenWidthDp\s*<\s*350"),
      "content pills stack on narrow/large-font screens")
check(has(compact, r"fontScale\s*>\s*1\.5f"), "quality pills stack at very large fontScale")
check(len(re.findall(r"verticalScroll\(\s*rememberScrollState\(\)\s*\)", ui)) >= 3,
      "image options, EML info, working/failed states keep verticalScroll fallback")

# Preview compactness & retained actions (tolerant of BasicText color/style refactors and preview tweaks).
done_body = body_of(ui, "ExportDoneContent", tokens=["保存到相册", "manager.saveToGallery()"])
for token in ["保存到相册", "分享", "重新生成", "完成", "manager.saveToGallery()", "manager.share()"]:
    check(token in done_body, "ExportDoneContent missing " + token)
check('"取消"' not in done_body and 'text = "取消"' not in done_body,
      "preview no longer duplicates a Cancel button (merged into 完成/关闭)")
check(has(done_body, r"text\s*=\s*\"完成\"\s*,\s*modifier\s*=\s*Modifier\.weight\(1f\)\s*,\s*enabled\s*=\s*!saving\s*,\s*onClick\s*=\s*onClose"),
      "preview 完成 closes the sheet")
check(has(done_body, r"compactExportTextStyle\s*\(|TextStyle\s*\(|color\s*="),
      "ExportDoneContent keeps explicit compact text styling/color")
check(has(done_body, r"verticalScroll\(\s*scrollState\s*\)|verticalScroll\(\s*rememberScrollState\(\)\s*\)|LazyColumn\s*\("),
      "preview image list scrollable")
preview_img = body_of(ui, "ExportPreviewImage", tokens=["recycle()"])
check(has(preview_img, r"aspectRatio\s*\(\s*bmp\.width\.toFloat\(\)\s*/\s*bmp\.height\.coerceAtLeast\(\s*1\s*\)\.toFloat\(\)\s*\)"),
      "full-width preview keeps bitmap aspectRatio")
check(has(preview_img, r"ContentScale\.Fit"), "preview image uses ContentScale.Fit")
check(not re.search(r"heightIn\(\s*max\s*=", preview_img),
      "preview image must NOT cap height (no heightIn(max=...)) so long mails are not squeezed to a thin line")
check("recycle()" in preview_img and ("DisposableEffect(" in preview_img or "onDispose" in preview_img),
      "preview image recycles owned bitmap on dispose")
working_card = body_of(ui, "ExportWorkingCard", tokens=["onCancel"])
check('"取消"' in working_card and has(working_card, r"onClick\s*=\s*onCancel"),
      "Cancel stays available only while generation is in progress")

# BottomSheet budget: custom header inside content, titleContent=null to avoid COUI SheetToolbar overhead.
sheet_body = body_of(ui, "MailExportSheet", tokens=["titleContent = null", "exportCompactBudget("])
check(has(sheet_body, r"titleContent\s*=\s*null"), "BottomSheet titleContent=null avoids COUI SheetToolbar 11+24+50dp spacing")
check(has(sheet_body, r"ExportCompactHeader\s*\("), "custom compact header rendered in content")
# v0.6.142: the sheet must call the header without any close callback, and the only remaining
# `onClose = dismissSheet` in MailExportSheet belongs to the preview (ExportDoneContent).
check(not has(sheet_body, r"ExportCompactHeader\([^)]*onClose"),
      "sheet calls ExportCompactHeader without onClose")
check(sheet_body.count("onClose = dismissSheet") == 1,
      "only the preview 完成 action still passes onClose = dismissSheet")
check(len(re.findall(r"ExportCompactHeader\s*\(", ui)) == 1 and len(re.findall(r"ExportCompactHeader\s*\(", compact)) == 1,
      "ExportCompactHeader has exactly one definition and one call site")
check(has(sheet_body, r"exportCompactBudget\s*\(") and has(sheet_body, r"fontScale\s*=\s*configuration\.fontScale"),
      "sheet height budget uses exportCompactBudget with the real fontScale")
check(has(sheet_body, r"isLandscape\s*->") and has(sheet_body, r"screenHeight\s*<\s*680\s*->"),
      "landscape and small-height modes keep their expanded sheet height fallback")
check(has(sheet_body, r"exportEmlCompactHeightDp\s*\("), "original-mail sheet uses content-adaptive height")
check("EXPORT_COMPACT_SHEET_FRACTION" not in state_src.split("internal fun exportCompactBudget", 1)[-1].split("internal fun exportEmlCompactHeightDp", 1)[0],
      "long-image sheet no longer pads to a fixed 73% screen fraction")

# 2b. Footer sits ~8dp above the screen bottom: COUI BottomSheet already reserves the navigation-bar
#     inset below its content and every footer adds its own 8dp bottom padding, so the pinned footers
#     are pulled down by exactly the (gesture) navigation inset. Three-button navigation is never pulled.
check(has(state_src, r"internal const val EXPORT_FOOTER_MAX_PULL_NAV_DP\s*=\s*32f"),
      "gesture-navigation ceiling constant is 32dp")
pull_pure = re.search(r"internal fun exportFooterPullDp\([\s\S]{0,400}", state_src)
check(pull_pure is not None, "ExportSheetState declares exportFooterPullDp")
pull_pure_src = pull_pure.group(0) if pull_pure else ""
check(has(pull_pure_src, r"navigationBarBottomDp:\s*Float\s*\)\s*:\s*Float\s*=\s*when"),
      "exportFooterPullDp is a pure Float -> Float helper")
check(has(pull_pure_src, r"!navigationBarBottomDp\.isFinite\(\)\s*->\s*0f"), "non-finite inset pulls nothing")
check(has(pull_pure_src, r"navigationBarBottomDp <= 0f\s*->\s*0f"), "zero inset pulls nothing")
check(has(pull_pure_src, r"navigationBarBottomDp > EXPORT_FOOTER_MAX_PULL_NAV_DP\s*->\s*0f"),
      "three-button navigation (>= 40dp) is never pulled into the system button bar")
check(has(pull_pure_src, r"else -> navigationBarBottomDp"), "gesture inset is pulled by exactly its own height")
pull_mod = re.search(r"internal fun Modifier\.exportFooterPull\([\s\S]{0,700}", compact)
check(pull_mod is not None, "ExportCompactUi declares Modifier.exportFooterPull")
pull_mod_src = pull_mod.group(0) if pull_mod else ""
check(has(pull_mod_src, r"exportFooterPull\(\s*pull:\s*Dp\s*\)\s*:\s*Modifier"), "pull modifier takes a Dp")
check(has(pull_mod_src, r"if\s*\(\s*pull\s*<=\s*0\.dp\s*\)\s*this"), "zero pull keeps the modifier chain untouched")
check(has(pull_mod_src, r"layout\s*\{\s*measurable,\s*constraints\s*->"), "pull uses a custom layout modifier")
check(has(pull_mod_src, r"measurable\.measure\(\s*constraints\s*\)"), "footer is measured with its original constraints")
check(has(pull_mod_src, r"\(placeable\.height - pullPx\)\.coerceAtLeast\(\s*0\s*\)"),
      "reported height shrinks by the pull (sheet budget does not grow)")
check(has(pull_mod_src, r"layout\(\s*placeable\.width\s*,\s*reported\s*\)"), "layout reports the reduced height")
check(has(pull_mod_src, r"placeable\.place\(\s*0\s*,\s*pullPx\s*\)"), "footer content is placed pull px lower")
check("graphicsLayer" not in pull_mod_src, "pull must not use graphicsLayer (touch target must move with the content)")
check("offset(" not in pull_mod_src, "pull must not use Modifier.offset (reported height has to shrink)")
check(has(sheet_body, r"WindowInsets\.navigationBars\.getBottom\(\s*density\s*\)"),
      "sheet reads the unconsumed navigation-bar inset outside the BottomSheet content lambda")
check(has(sheet_body, r"exportFooterPullDp\(\s*navBottomDp\s*\)\.dp"), "pull is derived from the inset by the pure helper")
check(len(re.findall(r"\.exportFooterPull\(\s*footerPull\s*\)", ui)) == 3,
      "the three pinned footers (options, EML, preview) are pulled")
check(len(re.findall(r"footerPull = footerPull", sheet_body)) == 3, "every pinned footer call receives the pull")
check(len(re.findall(r"weight\(1f, fill = true\)", ui)) >= 5,
      "scroll bodies above the pulled footers absorb the freed height")
range_ui = strip_comments(read(os.path.join(d, "ExportRangeUi.kt")))
check("exportFooterPull" not in range_ui,
      "full-screen custom range page is outside the BottomSheet and must not be pulled")

# 2c. The panel height must shrink by the same pull: a pulled footer reports height - pull, so a
#     panel that kept its old height would push the freed strip back between the content and the
#     buttons (the scroll body absorbs it with weight fill = true).
check(has(state_src, r"internal const val EXPORT_SHEET_MIN_HEIGHT_DP\s*=\s*260f"), "sheet height floor is 260dp")
sheet_h = re.search(r"internal fun exportSheetHeightDp\([\s\S]{0,400}", state_src)
check(sheet_h is not None, "ExportSheetState declares exportSheetHeightDp")
sheet_h_src = sheet_h.group(0) if sheet_h else ""
check(has(sheet_h_src, r"baseHeightDp:\s*Float\s*,\s*footerPullDp:\s*Float\s*\)\s*:\s*Float"),
      "exportSheetHeightDp takes the base height and the pull")
check(has(sheet_h_src, r"!baseHeightDp\.isFinite\(\)\s*\|\|\s*baseHeightDp <= 0f\)\s*return 0f"),
      "degenerate base height returns 0")
check(has(sheet_h_src, r"\(baseHeightDp - pull\)\.coerceAtLeast\(\s*minOf\(EXPORT_SHEET_MIN_HEIGHT_DP, baseHeightDp\)\s*\)"),
      "sheet height shrinks by the pull and stops at the 260dp floor")
inset_at = sheet_body.find("navigationBars.getBottom")
pull_at = sheet_body.find("exportFooterPullDp(")
height_at = sheet_body.find("val targetHeight")
check(inset_at >= 0 and pull_at > inset_at, "navigation-bar inset is read before the footer pull is derived")
check(height_at > pull_at, "footer pull is computed before targetHeight")
check(len(re.findall(r"exportSheetHeightDp\s*\(", sheet_body)) == 3,
      "three content-adaptive branches subtract the footer pull from the target height")
check(has(sheet_body, r"exportSheetHeightDp\(\s*exportEmlCompactHeightDp\([^;]{0,220}?\)\s*,\s*footerPull\.value\s*\)"),
      "original-mail panel height subtracts the footer pull")
check(has(sheet_body, r"exportSheetHeightDp\(\s*\(screenHeight\.coerceAtLeast\(1\) \* 0\.92f\)\.coerceAtMost\(1200f\)\s*,\s*footerPull\.value\s*\)"),
      "small-screen 92% fallback subtracts the footer pull")
check(has(sheet_body, r"else\s*->\s*exportSheetHeightDp\(\s*budget\.sheetHeightDp\s*,\s*footerPull\.value\s*\)\.dp"),
      "long-image options panel height subtracts the footer pull")
# v0.6.142: the three content-adaptive branches use the calibrated static budget directly again;
# no measured* value may feed targetHeight (v0.6.141's positive feedback loop).
check("measuredHeightDp" not in sheet_body and "if (measuredHeightDp > 0f)" not in sheet_body,
      "content-adaptive branches no longer prefer a runtime-measured height")
landscape_branch = re.search(r"isLandscape -> [^\n]*", sheet_body)
check(landscape_branch is not None and "exportSheetHeightDp" not in landscape_branch.group(0),
      "landscape panel keeps its fixed fraction (no pulled footer)")
preview_branch = re.search(r"previewMode \|\|[\s\S]*?->[\s\S]*?\n", sheet_body)
check(preview_branch is not None and "exportSheetHeightDp" not in preview_branch.group(0),
      "preview/working/failed panels keep their fixed fraction (weight fill = true body)")
check("footerPull.value" in sheet_body and "footerPull = footerPull" in sheet_body,
      "targetHeight and the footers use the same pull")

# 3. EML explicit-save flow:
#    - selecting EML never fetches or writes EML
#    - exactly ONE exportOriginalEml call site in ExportUi.kt, inside startExplicitEmlSave
#    - NO automatic share anywhere after save; share only via manual Share button -> shareOriginalEml.
select_body = body_of(ui, "selectEmlMethod", tokens=["ExportMethod.EML"])
check("startExplicitEmlSave" not in select_body and "exportOriginalEml" not in select_body
      and "fetchOriginalEmlTo" not in select_body and "shareOriginalEml" not in select_body,
      "selectEmlMethod must not download, write, or share")
check(has(select_body, r"leaveEmlState\s*\(\s*\)") and "ExportMethod.EML" in select_body)

explicit_body = body_of(ui, "startExplicitEmlSave", tokens=["beginExplicitSave"])
check(has(explicit_body, r"beginExplicitSave\(\s*explicitSaveClicked\s*=\s*true\s*\)"),
      "explicit save requires explicitSaveClicked=true token")
check(has(explicit_body, r"if\s*\(\s*emlHolder\.job\?\.isActive\s*==\s*true\s*\)\s*return"),
      "in-flight job guard prevents double-save")
check(len(re.findall(r"\bexportOriginalEml\s*\(", explicit_body)) == 1, "startExplicitEmlSave calls exportOriginalEml once")
check(len(re.findall(r"\bexportOriginalEml\s*\(", ui)) == 1, "ExportUi has exactly one exportOriginalEml call site")
check(has(explicit_body, r"emlController\.onSuccess\(\s*token\s*,\s*\w+\.name\s*,\s*\w+\.bytes\s*\)"),
      "explicit save reports saved name/bytes via controller.onSuccess")
check("emlController.consumeAutoShare" not in ui and "consumeAutoShare" not in state_src and "autoShareToken" not in state_src,
      "auto-share fields and consumeAutoShare must not exist")

# shareOriginalEml in ExportUi must ONLY appear inside the manual onShare callback (wired to the manual Share button).
share_call_sites = [m.start() for m in re.finditer(r"\bshareOriginalEml\s*\(", ui)]
check(len(share_call_sites) == 1, "ExportUi must have exactly 1 shareOriginalEml call (manual share callback), found %d" % len(share_call_sites))
check(has(ui, r"onShare\s*=\s*\{\s*\w+\s*->\s*shareOriginalEml\(\s*\w+\s*,\s*\w+\s*\)\s*\}"),
      "shareOriginalEml is only passed as onShare handler")

footer_body = body_of(ui, "ExportEmlActionFooter", tokens=["onSaveClick"])
check(has(footer_body, r"onClick\s*=\s*onSaveClick"), "Save button invokes onSaveClick")
check(has(footer_body, r"\.exportFooterPull\(\s*footerPull\s*\)\s*\.fillMaxWidth\(\)\s*\.background\("),
      "EML footer pull wraps the whole footer (background + padding), not just the buttons")
check(has(footer_body, r"\.padding\(top = 4\.dp, bottom = 8\.dp\)"), "EML footer keeps its 8dp bottom padding")
check(has(footer_body, r"onClick\s*=\s*onRetry") and has(footer_body, r"onClick\s*=\s*onCancel"),
      "Retry and Cancel buttons wired")
check("分享" in footer_body and has(footer_body, r"onShare\s*\(\s*\w+\s*\)"), "manual Share button calls onShare(item)")
check(has(footer_body, r"enabled\s*=\s*savedItem\s*!=\s*null\s*&&\s*!\s*manualSharing"),
      "manual Share enabled only after savedItem exists and not busy")
check(has(sheet_body, r"onSaveClick\s*=\s*\{\s*startExplicitEmlSave\s*\(\s*\)\s*\}"),
      "onSaveClick wired to startExplicitEmlSave")
check(has(sheet_body, r"onRetry\s*=\s*\{\s*startExplicitEmlSave\s*\(\s*\)\s*\}"),
      "onRetry wired to startExplicitEmlSave")

# v0.6.141: one primary button per phase. Everything the old secondary buttons did is reachable
# without a button (tap outside -> onDismissRequest = dismissSheet, tap the 长图导出 card ->
# selectEmlMethod/backToImageKeepingConfig), so no 返回长图 / 不保存并关闭 / 关闭 / 完成 remain.
for gone in ["返回长图", "不保存并关闭", "onBackToImage", "text = \"完成\"", "text = \"关闭\""]:
    check(gone not in footer_body, "EML footer must not keep the secondary action: " + gone)
for label in ["下载", "取消下载", "重试下载", "分享"]:
    check(('text = "' + label + '"') in footer_body or ('"正在打开分享…" else "' + label + '"') in footer_body,
          "EML footer keeps the single primary action: " + label)
check(has(footer_body, r"EmlPhase\.IDLE -> ExportCompactPrimaryButton\(\s*text = \"下载\""),
      "IDLE has exactly one primary 下载 button")
check(has(footer_body, r"EmlPhase\.WORKING -> ExportSecondaryButton\(\s*text = \"取消下载\""),
      "WORKING has exactly one 取消下载 button")
check(has(footer_body, r"EmlPhase\.FAILED, EmlPhase\.CANCELLED ->\s*\n\s*ExportCompactPrimaryButton\(\s*text = \"重试下载\""),
      "FAILED/CANCELLED have exactly one 重试下载 button")
for phrase in ["已下载到 Download/拾信", "已取消下载，可点击重试下载", "先查看邮件信息，确认后再下载",
               "点击「下载」后才会下载并写入 Download/拾信", "正在下载完整原始邮件（上限 16 MiB）…"]:
    check(phrase in ui or phrase in state_src, "EML wording must say 下载: " + phrase)
# v0.6.142: the last two EML 「保存」 leftovers in the compact panel.
for phrase in ["完整 EML 原件 · 先查看信息，确认后再下载", "已选择原始邮件，仅显示信息，点击「下载」后获取"]:
    check(phrase in compact, "compact panel EML wording must say 下载: " + phrase)
for stale in ["已保存到 Download/拾信", "取消保存", "重试保存", "已取消保存", "不保存并关闭",
              "确认后再保存", "点击「保存」后才会下载", "正在下载并保存完整原始邮件", "保存时获取",
              "点击保存后下载"]:
    check(stale not in ui and stale not in state_src and stale not in eml_info_src and stale not in compact,
          "stale EML wording must be gone: " + stale)
# Tap outside dismisses (onDismissRequest = dismissSheet) and the 长图导出 card returns to the image panel.
check(has(sheet_body, r"onDismissRequest\s*=\s*dismissSheet"), "tapping outside dismisses the export sheet")
check(has(sheet_body, r"ExportMethod\.EML -> selectEmlMethod\(\)") and has(sheet_body, r"backToImageKeepingConfig\(\)"),
      "长图导出 card returns to the image panel")
check("onClose = dismissSheet" not in footer_body and "onBackToImage" not in footer_body,
      "EML footer no longer takes close/back callbacks")

# v0.6.141: metadata-only size probe (IMAP RFC822.SIZE / Gmail sizeEstimate), never the EML itself.
check("EmlSizeController" in ui and "EmlSizeController" in state_src, "EmlSizeController wired in UI + state")
check("queryOriginalEmlSize" in ui, "sheet calls the metadata-only size probe")
check(has(ui, r"sheetState\.method != ExportMethod\.EML \|\| mail\.rawSize != null"), "probe only runs for the EML panel with an unknown size")
check("saveRawSize" in ui and "updateFolderCacheRawSize" in ui, "probe writes the size back to Letter + folder cache")
check(has(sheet_body, r"knownSize = mail\.rawSize\?\.takeIf \{ it > 0L \} \?: emlSizeUi\.bytes"),
      "info card merges the probed size while rawSize is unknown")
check("sizeLoading = emlSizeUi.loading" in sheet_body, "info card shows the probe loading state")
size_ctrl = state_src.split("class EmlSizeController", 1)[-1].split("internal data class ExportCompactBudget", 1)[0]
for token in ["fun begin(alreadyKnown: Boolean): Long?", "fun onLoaded(", "fun onFailed(", "fun reset()"]:
    check(token in size_ctrl, "EmlSizeController missing: " + token)
check("gate.next()" in size_ctrl and "gate.invalidate()" in size_ctrl, "size probe is single-flight and cancellable")
check("if (alreadyKnown || state.loading || state.settled) return null" in size_ctrl,
      "size probe never repeats for a known/settled mail")
eml_source_src = strip_comments(read(os.path.join(d, "EmlSource.kt")))
probe_src = eml_source_src.split("internal suspend fun queryOriginalEmlSize", 1)[-1].split("private suspend fun fetchGmailOriginal", 1)[0]
check("FetchProfile.Item.SIZE" in probe_src, "IMAP size probe fetches SIZE only")
for forbidden in ["format=raw", "getMimeStream", "OutputStream", "exportOriginalEml", "rawMessage("]:
    check(forbidden not in probe_src, "size probe must never download the EML: " + forbidden)
google_size = strip_comments(read(os.path.join(d, "GoogleMail.kt")))
size_fn = google_size.split("internal suspend fun sizeEstimate", 1)[-1].split("internal suspend fun rawMessage", 1)[0]
check("format=minimal" in size_fn and "sizeEstimate" in size_fn and "format=raw" not in size_fn,
      "Gmail size probe reads sizeEstimate only")

# v0.6.142: the runtime height feedback is gone. v0.6.141 fed onSizeChanged heights of the header
# block, the scroll body (a weight(1f, fill = true) VIEWPORT, not the natural content height) and
# the footer back into sheetHeight, which pushed both content-adaptive panels to the 878dp screen
# cap and left a 302dp / 448dp hole above the pinned footer.
check("exportMeasuredSheetHeightDp" not in ui and "exportMeasuredSheetHeightDp" not in state_src,
      "runtime-measured sheet height helper must be deleted")
for gone in ["measuredTopDp", "measuredBodyDp", "measuredFooterDp", "measuredHeightDp"]:
    check(gone not in ui and gone not in state_src, "measured height feedback must be gone: " + gone)
check("onSizeChanged" not in ui, "MailExportSheet must not hook onSizeChanged any more")
check("onBodyHeightPx" not in ui and "onFooterHeightPx" not in ui, "measurement callbacks must be deleted")
check(has(ui, r"exportSheetHeightDp\(\s*exportEmlCompactHeightDp\("),
      "original-mail panel uses the calibrated budget + footerPull")
check(has(ui, r"else\s*->\s*exportSheetHeightDp\(\s*budget\.sheetHeightDp\s*,\s*footerPull\.value\s*\)\.dp"),
      "long-image panel uses the calibrated budget + footerPull")
check(has(ui, r"screenHeight\s*<\s*680\s*->\s*exportSheetHeightDp\(\s*\(screenHeight\.coerceAtLeast\(1\) \* 0\.92f\)\.coerceAtMost\(1200f\)\s*,\s*footerPull\.value\s*\)"),
      "small-screen branch keeps the 92% cap minus the pull")
check(has(state_src, r"val imageOptionsDp = 319f"), "image options budget calibrated to 319dp")
check(has(state_src, r"val infoDp = if \(phase == EmlPhase\.WORKING\) 242f else 206f"),
      "original-mail info budget calibrated to 242/206dp")
check(has(state_src, r"val footerDp = if \(phase == EmlPhase\.IDLE \|\| phase == EmlPhase\.WORKING\) 56f else 77f"),
      "single-button footer budget is 56dp / 77dp")
check(has(state_src, r"val footerDp = \(if \(hasBlockNotice\) 110f else 89f\)"),
      "long-image footer budget stays 110dp / 89dp")
check(has(state_src, r"EXPORT_SHEET_MIN_HEIGHT_DP\s*=\s*260f") and has(state_src, r"EXPORT_COMPACT_MAX_FRACTION\s*=\s*0\.94f"),
      "sheet floor and screen cap stay unchanged")
check("exportMeasuredSheetHeightDp(" not in sheet_check, "ExportSheetCheck no longer calls the measured helper")
for token in ["imageOptionsDp == 319f", "242f else 206f", "exportSheetHeightDp(normalBudget.sheetHeightDp, 24f) == 580f",
              "exportSheetHeightDp(emlIdle, 24f) == 434f", "onSizeChanged", "measuredLongImageContentDp", "measuredEmlContentDp"]:
    check(token in sheet_check, "ExportSheetCheck missing v0.6.142 calibration assertion: " + token)

back_img = body_of(ui, "backToImageKeepingConfig", tokens=["ExportMethod.IMAGE"])
check(has(back_img, r"leaveEmlState\s*\(\s*\)") and "ExportMethod.IMAGE" in back_img,
      "switching back to IMAGE leaves EML state")
leave_body = body_of(ui, "leaveEmlState", tokens=["cancelEmlJobOnly()"])
check(has(leave_body, r"cancelEmlJobOnly\s*\(\s*\)") and has(leave_body, r"emlController\.leaveEml\s*\(\s*\)")
      and has(leave_body, r"emlSavedItem\s*=\s*null"), "leaveEmlState cancels job and clears saved handle")
check("exportOriginalEml" not in leave_body and "shareOriginalEml" not in leave_body)

# Info card displays local metadata and unknown size honestly; never downloads for size.
info_card = body_of(ui, "ExportEmlInfoCard", tokens=["EML_MAX_SIZE_INFO_NOTICE"])
for field_label in ["主题", "发件人", "时间", "格式", "大小", "建议文件名"]:
    check(field_label in eml_info_src, "emlInfoRows missing " + field_label)
check("EML_SIZE_UNKNOWN_LABEL" in eml_info_src and '"下载时获取"' in eml_info_src, "unknown size label is 下载时获取")
check("EML_SIZE_LOADING_LABEL" in eml_info_src and "获取中…" in eml_info_src, "size probe in-flight label is 获取中…")
check(has(eml_info_src, r"fun emlSizeLabel\(\s*info: EmlInfo,\s*sizeLoading: Boolean = false\s*\)"),
      "emlSizeLabel takes the size-probe loading flag")
check(has(eml_info_src, r"if \(size == null\) return if \(sizeLoading\) EML_SIZE_LOADING_LABEL else EML_SIZE_UNKNOWN_LABEL"),
      "unknown size falls back to 下载时获取 unless a probe is running")
check(has(eml_info_src, r'return if \(info\.sizeApprox\) "约 \$text" else text'), "Gmail sizeEstimate stays labelled 约")
check("sizeBytes" in eml_info_src and "sizeApprox" in eml_info_src and "emlSizeLabel" in eml_info_src,
      "EmlInfo uses synced raw size and labels approximate Gmail estimates")
check("EmlSizeHintCache" not in ui and "EmlSizeHintCache" not in eml_info_src,
      "EmlInfo does not introduce a fabricated size cache")
for token in ["（无主题）", "未知发件人", "时间未知", "EML（message/rfc822）", "emlFileName("]:
    check(token in eml_info_src, "EmlInfo missing local-only fallback/format: " + token)
check(has(eml_info_src, r"buildEmlInfo\s*\(") and has(eml_info_src, r"emlInfoRows\s*\("),
      "EmlInfo exposes buildEmlInfo/emlInfoRows")
check(has(sheet_body, r"buildEmlInfo\s*\(") and "mail.title" in sheet_body and "mail.from" in sheet_body and "mail.time" in sheet_body)
check("mail.rawSize" in sheet_body and "mail.rawSizeApprox" in sheet_body,
      "original-mail info card uses synced rawSize and approximation flag")
google_src = strip_comments(read(os.path.join(d, "GoogleMail.kt")))
qq_src = strip_comments(read(os.path.join(d, "Qq.kt")))
cache_src = strip_comments(read(os.path.join(d, "Cache.kt")))
check("sizeEstimate" in google_src and "rawSizeApprox=true" in google_src,
      "Gmail sync reads sizeEstimate without fetching raw EML")
check("FetchProfile.Item.SIZE" in qq_src and "msg.size" in qq_src and "rawSizeApprox=false" in qq_src,
      "IMAP sync reads RFC822.SIZE and marks it exact")
check("rawSize" in cache_src and "rawSizeApprox" in cache_src,
      "Letter cache persists synced raw size and approximation flag")
check("EML_MAX_SIZE_INFO_NOTICE" in info_card, "16 MiB limit notice shown in EML info card")

# EmlData / EmlExport / EmlSource restored to HEAD behavior (existing protections intact, no duplicate size logic).
check(has(eml_export, r"runEmlPendingTransaction\s*\(") and has(eml_export, r"exportOriginalEml\s*\("),
      "EmlExport keeps pending transaction + exportOriginalEml")
check("knownSizeBytes" not in eml_export and "knownSizeBytes" not in eml_data and "knownSizeBytes" not in eml_source,
      "no leftover knownSizeBytes changes in EML source/data/export")
check("EmlSizeHintCache" not in eml_export, "EmlExport must not reference EmlSizeHintCache")
check(has(eml_data, r"EML_MAX_BYTES\s*:\s*Long\s*=\s*16L\s*\*\s*1024L?\s*\*\s*1024L?"), "16 MiB cap constant intact")
share_fn = body_of(eml_export, "shareOriginalEml", tokens=["Intent.ACTION_SEND"])
for token in [r"uri\.scheme\s*!=\s*\"content\"", r"Intent\.ACTION_SEND", r"EML_MIME_TYPE",
              r"FLAG_GRANT_READ_URI_PERMISSION", r"Intent\.createChooser"]:
    check(has(share_fn, token), "shareOriginalEml missing protection: " + token)
check("Log." not in ui and "Log." not in eml_info_src, "no private metadata logging in export UI/info")

# 4. Substantive regression suites exist and keep the new assertions (run later by check-mail.sh).
check("testExplicitSaveGateAndInfo" in eml_check, "EmlCheck contains testExplicitSaveGateAndInfo")
new_eml_test = extract_fn(eml_check, "testExplicitSaveGateAndInfo")
for token in ["late success after user cancel must be ignored", "rapid double click must not start 2nd save",
              "EmlSaveUiState must have no auto-share field", "auto-share method"]:
    check(token in new_eml_test, "EmlCheck missing assertion text: " + token)
check("EmlSaveController()" in new_eml_test and "beginExplicitSave(explicitSaveClicked = true)" in new_eml_test,
      "EmlCheck exercises the real EmlSaveController (not a copied gate)")
check("EmlSaveController::class.java.declaredMethods" in new_eml_test,
      "EmlCheck inspects EmlSaveController methods for auto-share API")
check("EmlSaveUiState::class.java.declaredMethods" not in new_eml_test,
      "EmlCheck must not inspect EmlSaveUiState methods for controller auto-share API")
check("EmlSaveUiState::class.java.declaredFields" in new_eml_test,
      "EmlCheck still inspects EmlSaveUiState fields for auto-share data")
check("testExplicitSaveGateAndInfo()" in eml_check.split("fun main()", 1)[-1],
      "EmlCheck main() invokes testExplicitSaveGateAndInfo")
for token in ["exportCompactBudget", "hasBlockNotice = true", "EXPORT_COMPACT_MAX_FRACTION"]:
    check(token in sheet_check, "ExportSheetCheck missing budget assertion: " + token)
check("afterEmlSelect" in export_check and "EML_MANUAL_SAVE_INFO_NOTICE" in export_check,
      "ExportCheck keeps EML-selection isolation assertions")

print(f"ExportCompactCheck static checks OK: {checks_run} assertions passed")
PY

echo "ExportCompactCheck OK (static checks only)"
