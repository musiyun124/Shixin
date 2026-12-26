#!/usr/bin/env bash
# Source regression guard for the contact/mail UI polish.
# Covers detail lightweight actions/copy toast, removed saving status, compact
# edit fields, fixed save button, direct compose sender flow without sender
# choice dialogs or inline recipient suggestions, focused address-book picker,
# borderless add-mailbox input, disabled mail-list overscroll with older-pull
# and refresh retained, domain notice rules, home recent->VIP->all folding and
# pure email-row rule test coverage.
# Usage: ContactPolishCheck.sh [source-root]
set -euo pipefail
root=${1:-"$(cd "$(dirname "$0")/../../.." && pwd)"}
[ -d "$root" ] || { echo "Contact polish check FAILED: missing root $root" >&2; exit 1; }
root=$(cd "$root" && pwd)

python3 - "$root" <<'PY'
import os
import re
import sys

root = sys.argv[1]
mail_dir = os.path.join(root, "app", "src", "main", "kotlin", "app", "shixin", "mail")
check_dir = os.path.join(root, "app", "src", "check")
paths = {
    "detail": os.path.join(mail_dir, "ContactDetailUi.kt"),
    "edit": os.path.join(mail_dir, "ContactEditUi.kt"),
    "rules": os.path.join(mail_dir, "ContactEditRules.kt"),
    "list": os.path.join(mail_dir, "ContactsUi.kt"),
    "home_rules": os.path.join(mail_dir, "ContactHomeRules.kt"),
    "home_state": os.path.join(mail_dir, "ContactHomeState.kt"),
    "icons": os.path.join(mail_dir, "ContactIcons.kt"),
    "compose": os.path.join(mail_dir, "ComposeMail.kt"),
    "recipient": os.path.join(mail_dir, "RecipientUi.kt"),
    "picker": os.path.join(mail_dir, "RecipientPickerUi.kt"),
    "outbox": os.path.join(mail_dir, "Outbox.kt"),
    "account_ui": os.path.join(mail_dir, "AccountUi.kt"),
    "account_flow": os.path.join(mail_dir, "AccountFlow.kt"),
    "notification_rules": os.path.join(mail_dir, "NotificationRules.kt"),
    "main": os.path.join(mail_dir, "MainActivity.kt"),
    "contacts_check": os.path.join(check_dir, "ContactsCheck.kt"),
}


def fail(message):
    print("Contact polish check FAILED: " + message, file=sys.stderr)
    sys.exit(1)


for name, path in paths.items():
    if not os.path.isfile(path):
        fail("missing file " + path)

for removed in ("SenderChoiceUi.kt", "RecentSendersUi.kt"):
    if os.path.exists(os.path.join(mail_dir, removed)):
        fail("removed file still present: " + removed)


def read(path):
    with open(path, "r", encoding="utf-8") as stream:
        return stream.read()


def scan_kotlin(text):
    """Return (without_comments, structure_only) strings of equal length."""
    n = len(text)
    no_comment = list(text)
    structure = list(text)

    def blank(target, start, end):
        for index in range(start, end):
            if target[index] != "\n":
                target[index] = " "

    i = 0
    while i < n:
        ch = text[i]
        if ch == "/" and i + 1 < n and text[i + 1] == "/":
            end = text.find("\n", i)
            if end == -1:
                end = n
            blank(no_comment, i, end)
            blank(structure, i, end)
            i = end
        elif ch == "/" and i + 1 < n and text[i + 1] == "*":
            depth = 1
            j = i + 2
            while j < n and depth:
                if text.startswith("/*", j):
                    depth += 1
                    j += 2
                elif text.startswith("*/", j):
                    depth -= 1
                    j += 2
                else:
                    j += 1
            blank(no_comment, i, j)
            blank(structure, i, j)
            i = j
        elif text.startswith('"""', i):
            j = i + 3
            while j < n and not text.startswith('"""', j):
                if text[j] == "\\" and j + 1 < n:
                    j += 2
                else:
                    j += 1
            j = min(n, j + 3)
            blank(structure, i, j)
            i = j
        elif ch == '"':
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                elif text[j] == '"':
                    j += 1
                    break
                elif text[j] == "\n":
                    break
                else:
                    j += 1
            blank(structure, i, j)
            i = j
        elif ch == "'":
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                elif text[j] == "'":
                    j += 1
                    break
                elif text[j] == "\n":
                    break
                else:
                    j += 1
            blank(structure, i, j)
            i = j
        else:
            i += 1
    return "".join(no_comment), "".join(structure)


def norm(text):
    return re.sub(r"\s+", " ", text).strip()


def loose_literal(text):
    return r"\s*".join(re.escape(ch) for ch in text)


def require(scope, text, pattern, description):
    if not re.search(pattern, text):
        fail(scope + " missing " + description + " (/" + pattern + "/)")


def forbid(scope, text, pattern, description):
    if re.search(pattern, text):
        fail(scope + " forbidden " + description + " (/" + pattern + "/)")


def extract_fun(scope, text_pair, name):
    no_comment, structure = text_pair
    match = re.search(r"\bfun\s+" + re.escape(name) + r"\s*\(", no_comment)
    if not match:
        fail(scope + " definition not found: " + name)
    opening = structure.find("{", match.end())
    if opening == -1:
        fail(scope + " body not found: " + name)
    depth = 0
    index = opening
    while index < len(structure):
        if structure[index] == "{":
            depth += 1
        elif structure[index] == "}":
            depth -= 1
            if depth == 0:
                return (
                    no_comment[match.start():index + 1],
                    structure[match.start():index + 1],
                )
        index += 1
    fail(scope + " unbalanced body: " + name)


def extract_calls(text, structure, name):
    calls = []
    pattern = r"\b" + re.escape(name) + r"\s*\("
    for match in re.finditer(pattern, structure):
        prefix = structure[max(0, match.start() - 12):match.start()]
        if re.search(r"\bfun\s+$", prefix):
            continue
        opening = match.end() - 1
        depth = 0
        index = opening
        while index < len(structure):
            if structure[index] == "(":
                depth += 1
            elif structure[index] == ")":
                depth -= 1
                if depth == 0:
                    calls.append(text[opening + 1:index])
                    break
            index += 1
    return calls

PATH_TOKEN = re.compile(r"[MmLlHhVvQqCcSsTtAaZz]|-?\d*\.?\d+")

def path_extent(data):
    """Bounding box of an SVG-ish path string (M/L/H/V/Q/C/S/Z, absolute coords).

    Quadratic and cubic control points are included so the box is a conservative
    upper bound of the stroked glyph. Used to keep the address book glyph tall.
    Unsupported commands (arcs, text) fail loudly instead of guessing.
    """
    tokens = PATH_TOKEN.findall(data)
    xs = []
    ys = []
    x = y = 0.0
    start_x = start_y = 0.0
    last_ctrl = None
    cmd = ""
    index = 0

    def take():
        nonlocal index
        value = float(tokens[index])
        index += 1
        return value

    while index < len(tokens):
        if re.match(r"[A-Za-z]", tokens[index]):
            cmd = tokens[index]
            index += 1
        if cmd in ("Z", "z"):
            x, y = start_x, start_y
            last_ctrl = None
            continue
        if cmd == "M":
            x, y = take(), take()
            start_x, start_y = x, y
            cmd = "L"
            last_ctrl = None
        elif cmd == "L":
            x, y = take(), take()
            last_ctrl = None
        elif cmd == "H":
            x = take()
            last_ctrl = None
        elif cmd == "V":
            y = take()
            last_ctrl = None
        elif cmd == "Q":
            qx, qy = take(), take()
            x, y = take(), take()
            xs.append(qx)
            ys.append(qy)
            last_ctrl = (qx, qy)
        elif cmd == "C":
            c1x, c1y = take(), take()
            c2x, c2y = take(), take()
            x, y = take(), take()
            xs.append(c1x)
            ys.append(c1y)
            xs.append(c2x)
            ys.append(c2y)
            last_ctrl = (c2x, c2y)
        elif cmd == "S":
            px, py = x, y
            c2x, c2y = take(), take()
            x, y = take(), take()
            if last_ctrl is not None:
                xs.append(2 * px - last_ctrl[0])
                ys.append(2 * py - last_ctrl[1])
            xs.append(c2x)
            ys.append(c2y)
            last_ctrl = (c2x, c2y)
        else:
            fail("unsupported path command in address book glyph: " + cmd)
        xs.append(x)
        ys.append(y)
    if not xs or not ys:
        fail("address book glyph path has no coordinates")
    return min(xs), min(ys), max(xs), max(ys)


def block_after_marker(scope, text, structure, pattern, description):
    match = re.search(pattern, text)
    if not match:
        fail(scope + " marker not found: " + description)
    opening = structure.find("{", match.end())
    if opening == -1:
        fail(scope + " block not found after marker: " + description)
    depth = 0
    index = opening
    while index < len(structure):
        if structure[index] == "{":
            depth += 1
        elif structure[index] == "}":
            depth -= 1
            if depth == 0:
                return text[opening + 1:index], text[index + 1:]
        index += 1
    fail(scope + " unbalanced block after marker: " + description)


def mask_blocks(text, structure, pattern):
    masked = list(structure)
    for match in re.finditer(pattern, text):
        opening = structure.find("{", match.end())
        if opening == -1:
            continue
        depth = 0
        index = opening
        while index < len(structure):
            if structure[index] == "{":
                depth += 1
            elif structure[index] == "}":
                depth -= 1
                if depth == 0:
                    for pos in range(opening, index + 1):
                        if masked[pos] != "\n":
                            masked[pos] = " "
                    break
            index += 1
    return "".join(masked)


default_blocks = r"\bwithContext\s*\(\s*Dispatchers\s*\.\s*Default\s*\)"

detail_pair = scan_kotlin(read(paths["detail"]))
edit_pair = scan_kotlin(read(paths["edit"]))
rules_pair = scan_kotlin(read(paths["rules"]))
list_pair = scan_kotlin(read(paths["list"]))
home_rules_pair = scan_kotlin(read(paths["home_rules"]))
home_state_pair = scan_kotlin(read(paths["home_state"]))
icons_pair = scan_kotlin(read(paths["icons"]))
compose_pair = scan_kotlin(read(paths["compose"]))
recipient_pair = scan_kotlin(read(paths["recipient"]))
picker_pair = scan_kotlin(read(paths["picker"]))
outbox_pair = scan_kotlin(read(paths["outbox"]))
account_pair = scan_kotlin(read(paths["account_ui"]))
flow_pair = scan_kotlin(read(paths["account_flow"]))
notice_rules_pair = scan_kotlin(read(paths["notification_rules"]))
main_pair = scan_kotlin(read(paths["main"]))
contacts_check_pair = scan_kotlin(read(paths["contacts_check"]))

icons_no = icons_pair[0]
icon_env_match = re.search(r"\bval\s+ContactEnvelopeIcon\b.*?\.build\s*\(\s*\)", icons_no, re.S)
if not icon_env_match:
    fail("ContactIcons ContactEnvelopeIcon definition not found")
if icon_env_match.group(0).count("Q") < 4:
    fail("ContactIcons ContactEnvelopeIcon must use rounded Q curves")
icons_norm = norm(icons_no)
forbid("ContactIcons", icons_norm, r"M\s*3\s+6\s+H\s*21\s+V\s*18\s+H\s*3\s+Z", "old straight envelope rectangle path")
forbid("ContactIcons", icons_norm, r"M\s*3\s+7\s+L\s*12\s+13\s+L\s*21\s+7", "old straight envelope flap path")
forbid("ContactIcons", icons_norm, r"\bContactNotificationArrowIcon\b", "removed notification arrow icon")

# Compose-page address book glyph: a tall booklet, not the old flat one —
# 24x24 viewport, monochrome round stroke, glyph box ~15.0 x 18.8 (ratio 0.80) while the
# old path was 17.4 x 16.0 (ratio 1.09) and read as flattened.
icon_book_match = re.search(r"\bval\s+ContactAddressBookIcon\b.*?\.build\s*\(\s*\)", icons_no, re.S)
if not icon_book_match:
    fail("ContactIcons ContactAddressBookIcon definition not found")
icon_book = norm(icon_book_match.group(0))
require(
    "ContactIcons ContactAddressBookIcon",
    icon_book,
    r'ImageVector\s*\.\s*Builder\s*\(\s*"ContactAddressBook"\s*,\s*24\s*\.\s*dp\s*,\s*24\s*\.\s*dp\s*,\s*24f\s*,\s*24f\s*\)',
    "24x24 viewport builder",
)
require("ContactIcons ContactAddressBookIcon", icon_book, r"SolidColor\s*\(\s*Color\s*\.\s*Black\s*\)", "monochrome stroke colour")
require("ContactIcons ContactAddressBookIcon", icon_book, r"StrokeCap\s*\.\s*Round", "round stroke cap")
require("ContactIcons ContactAddressBookIcon", icon_book, r"StrokeJoin\s*\.\s*Round", "round stroke join")
require("ContactIcons ContactAddressBookIcon", icon_book, r"strokeLineWidth\s*=\s*1\s*\.\s*6f", "1.6 stroke width")
forbid("ContactIcons ContactAddressBookIcon", icon_book, r"\bfill\s*=", "filled glyph instead of a stroke glyph")
forbid("ContactIcons ContactAddressBookIcon", icon_book, r"M\s*6\s*\.\s*5\s+4\s+H\s*17\s*\.\s*5", "old wide address book cover path")
forbid("ContactIcons ContactAddressBookIcon", icon_book, r"M\s*4\s+8\s*\.\s*5\s*H\s*2\s*\.\s*6", "old left binding ring row")
icon_book_path_match = re.search(
    r"parsePathString\s*\((.*?)\)\s*\.\s*toNodes\s*\(\s*\)", icon_book_match.group(0), re.S
)
if not icon_book_path_match:
    fail("ContactIcons ContactAddressBookIcon path data not found")
icon_book_path = "".join(re.findall(r'"([^"]*)"', icon_book_path_match.group(1)))
icon_book_box = path_extent(icon_book_path)
icon_book_width = icon_book_box[2] - icon_book_box[0]
icon_book_height = icon_book_box[3] - icon_book_box[1]
if icon_book_width <= 0 or icon_book_height <= 0:
    fail("ContactIcons ContactAddressBookIcon path has an empty bounding box")
if icon_book_height <= icon_book_width:
    fail(
        "ContactIcons ContactAddressBookIcon must be taller than wide, got %.2f x %.2f"
        % (icon_book_width, icon_book_height)
    )
icon_book_ratio = icon_book_width / icon_book_height
if not 0.7 <= icon_book_ratio <= 0.9:
    fail(
        "ContactIcons ContactAddressBookIcon width/height ratio %.3f outside 0.70-0.90 (%.2f x %.2f)"
        % (icon_book_ratio, icon_book_width, icon_book_height)
    )

# 1. Real contact detail and unsaved entries.
detail_page_no, detail_page_st = extract_fun("ContactDetailUi", detail_pair, "ContactDetailPage")
detail_page = norm(detail_page_no)
forbid("ContactDetailPage", detail_page, r"\bAction\s*\(", "large Action button")
forbid("ContactDetailPage", detail_page, loose_literal("点击皇冠"), "crown click hint")
require("ContactDetailPage", detail_page, r"VipCrown\s*\(", "VIP crown")
require("ContactDetailPage", detail_page, r"\.clickable\s*\([^)]*onClick\s*=\s*onToggleVip\b", "VIP crown click")
action_entry_no, _ = extract_fun("ContactDetailUi", detail_pair, "ContactActionEntry")
action_entry = norm(action_entry_no)
require("ContactActionEntry", action_entry, r"\bIcon\s*\(", "lightweight COUI Icon")
require("ContactActionEntry", action_entry, r"\.clickable\s*\(", "clickable entry")
forbid("ContactActionEntry", action_entry, r"\bAction\s*\(", "large Action button")
require("ContactDetailUi", norm(detail_pair[0]), r"import\s+com\.itos\.coui\.icon\.Icon\b", "COUI Icon import")
entry_calls = [norm(args) for args in extract_calls(detail_page_no, detail_page_st, "ContactActionEntry")]
for label in ("新建联系人", "追加到已有"):
    if not any(re.search(r"\blabel\s*=\s*\"" + re.escape(label) + r"\"", args) for args in entry_calls):
        fail("ContactDetailPage missing lightweight ContactActionEntry: " + label)
require(
    "ContactDetailPage",
    detail_page,
    r"if\s*\(\s*!\s*noticeResolver\s*\.\s*isNotice\s*\(\s*email\s*\)\s*\)\s*\{\s*ContactIconButton\s*\(\s*ContactEnvelopeIcon\b[^)]*\)\s*\{\s*onWrite\s*\(\s*email\s*\)\s*\}\s*\}",
    "notification address hides envelope compose button",
)
if len(re.findall(r"\bContactEnvelopeIcon\b", detail_page)) != 1:
    fail("ContactDetailPage expected exactly one guarded ContactEnvelopeIcon")
require(
    "ContactDetailPage",
    detail_page,
    r"ContactIconButton\s*\(\s*ContactCopyIcon\b[^)]*\)\s*\{\s*onCopy\s*\(\s*email\s*\)\s*\}",
    "copy icon onCopy trigger",
)
require(
    "ContactDetailPage",
    detail_page,
    r"\bContactStatusBanner\s*\(\s*store\s*,\s*localError\s*,\s*onClearLocal\s*\)",
    "store and local error banner",
)
forbid("ContactDetailPage", detail_page, r"\btoast\s*\.\s*show\s*\(", "success toast on silent notice writes")
require(
    "ContactDetailPage",
    detail_page,
    r"\bval\s+canSetNotice\s*=\s*isValidContactEmail\s*\(\s*primaryEmail\s*\)",
    "manual notice eligibility",
)
require(
    "ContactDetailPage",
    detail_page,
    r"if\s*\(\s*canSetNotice\s*\)\s*\{\s*MailForm\s*\(\s*\"发件类型\"",
    "manual notice section gated by valid primary email",
)
notice_write_no, _ = extract_fun("ContactDetailUi", detail_pair, "applyNotice")
notice_write = norm(notice_write_no)
require("applyNotice", notice_write, r"if\s*\(\s*!\s*canModify\s*\)\s*return\b", "manual notice disabled while busy or not ready")
require("applyNotice", notice_write, r"if\s*\(\s*store\s*\.\s*error\s*!=\s*null\s*\)\s*store\s*\.\s*clearError\s*\(\s*\)", "clears stale error before notice write")
require("applyNotice", notice_write, r"store\s*\.\s*setNotice\s*\(\s*primaryEmail\s*,\s*value\s*\)", "store.setNotice persistence")
forbid("applyNotice", notice_write, r"\btoast\s*\.\s*show\s*\(", "success toast on notice write")
if len(re.findall(r"\bstore\s*\.\s*setNotice\s*\(", detail_page)) != 1:
    fail("ContactDetailPage must write notice only through applyNotice")
for label in (
    "通知号",
    "普通发件人",
    "手动设置",
    "自动识别",
    "设为普通地址",
    "设为通知号",
    "恢复自动识别",
):
    require("ContactDetailPage", detail_page, '"' + re.escape(label) + '"', "manual notice label: " + label)
for old_label in ("标记为通知号", "当前识别类型"):
    forbid("ContactDetailPage", detail_page, old_label, "removed notice label: " + old_label)
    forbid("ContactDetailUi", norm(detail_pair[0]), old_label, "removed notice label in file: " + old_label)
for arg in ("false", "true", "null"):
    require(
        "ContactDetailPage",
        detail_page,
        r"if\s*\(\s*canModify\s*\)\s*applyNotice\s*\(\s*" + arg + r"\s*\)",
        "guarded applyNotice(" + arg + ")",
    )

# 1b. Notice type card layout: pill badge header, inset dividers, trailing-icon action rows.
def call_args(normalized, name):
    """Balanced-paren argument lists of every call to name inside normalized text."""
    found = []
    for match in re.finditer(r"\b" + re.escape(name) + r"\s*\(", normalized):
        opening = match.end() - 1
        depth = 0
        for index in range(opening, len(normalized)):
            if normalized[index] == "(":
                depth += 1
            elif normalized[index] == ")":
                depth -= 1
                if depth == 0:
                    found.append(normalized[opening + 1:index])
                    break
    return found


notice_body, _ = block_after_marker(
    "ContactDetailPage",
    detail_page_no,
    detail_page_st,
    r"if\s*\(\s*canSetNotice\s*\)",
    "notice type card",
)
notice_section = norm(notice_body)
require(
    "notice card header",
    notice_section,
    r'T\s*\(\s*if\s*\(\s*primaryNotice\s*\)\s*"通知号"\s*else\s*"普通发件人"\s*,\s*20\s*,\s*true\s*,\s*colors\s*\.\s*onSurface',
    "large bold notice type title",
)
forbid(
    "notice card header",
    notice_section,
    r'"当前识别类型"',
    "removed notice subtitle",
)
require("ContactDetailPage", detail_page, r"\bCouiTheme\s*\.\s*isDark\b", "notice badge reads dark theme")
require(
    "ContactDetailUi",
    norm(detail_pair[0]),
    r"import\s+com\.itos\.coui\.theme\.CouiTheme\b",
    "COUI theme import",
)
badge_calls = call_args(notice_section, "ContactNoticeBadge")
if len(badge_calls) != 2:
    fail("notice card expected exactly two ContactNoticeBadge calls, got " + str(len(badge_calls)))
badge_by_text = {}
for args in badge_calls:
    label_match = re.search(r'\btext\s*=\s*"([^"]+)"', args)
    if not label_match:
        fail("notice card badge missing text: " + args)
    badge_by_text[label_match.group(1)] = args
if sorted(badge_by_text) != ["手动设置", "自动识别"]:
    fail("notice card badges must be 自动识别/手动设置, got " + str(sorted(badge_by_text)))
auto_badge = badge_by_text["自动识别"]
require(
    "notice auto badge",
    auto_badge,
    r"background\s*=\s*if\s*\(\s*dark\s*\)\s*Color\s*\(\s*0xFF1D3A2A\s*\)\s*else\s*Color\s*\(\s*0xFFE8F5EC\s*\)",
    "dark/light green pill background",
)
require(
    "notice auto badge",
    auto_badge,
    r"foreground\s*=\s*if\s*\(\s*dark\s*\)\s*Color\s*\(\s*0xFFBFE6CB\s*\)\s*else\s*Color\s*\(\s*0xFF1E6B3A\s*\)",
    "dark/light green pill text",
)
manual_badge = badge_by_text["手动设置"]
require(
    "notice manual badge",
    manual_badge,
    r"background\s*=\s*colors\s*\.\s*accentOnSurface\s*\.\s*copy\s*\(\s*alpha\s*=\s*\.\s*12f\s*\)",
    "accent tinted manual pill background",
)
require(
    "notice manual badge",
    manual_badge,
    r"foreground\s*=\s*colors\s*\.\s*accentOnSurface\b",
    "accent manual pill text",
)
badge_no, _ = extract_fun("ContactDetailUi", detail_pair, "ContactNoticeBadge")
badge = norm(badge_no)
require("ContactNoticeBadge", badge, r"RoundedCornerShape\s*\(\s*50\s*\)", "full-radius pill shape")
require(
    "ContactNoticeBadge",
    badge,
    r"\.clip\s*\(\s*RoundedCornerShape\s*\(\s*50\s*\)\s*\)\s*\.\s*background\s*\(\s*background\s*\)",
    "pill background",
)
require(
    "ContactNoticeBadge",
    badge,
    r"padding\s*\(\s*horizontal\s*=\s*12\s*\.\s*dp\s*,\s*vertical\s*=\s*4\s*\.\s*dp\s*\)",
    "pill padding",
)
require(
    "ContactNoticeBadge",
    badge,
    r"T\s*\(\s*text\s*,\s*13\s*,\s*true\s*,\s*foreground\s*,\s*lines\s*=\s*1\s*\)",
    "single-line semibold pill label",
)
divider_count = len(
    re.findall(r"Divider\s*\(\s*startIndent\s*=\s*16\.dp\s*,\s*endIndent\s*=\s*16\.dp\s*\)", notice_section)
)
if divider_count != 2:
    fail("notice card expected two inset dividers, got " + str(divider_count))
notice_actions = call_args(notice_section, "ContactNoticeAction")
if len(notice_actions) != 3:
    fail("notice card expected three ContactNoticeAction rows, got " + str(len(notice_actions)))
notice_rows = (
    ("设为普通地址", "colors.accentOnSurface", "contactChevronRight", "applyNotice(false)"),
    ("设为通知号", "colors.accentOnSurface", "contactChevronRight", "applyNotice(true)"),
    ("恢复自动识别", "colors.onSurfaceVariant", "contactRestoreIcon", "applyNotice(null)"),
)
for label, color, icon, guard in notice_rows:
    matching = [
        args for args in notice_actions
        if re.search(r'\blabel\s*=\s*"' + re.escape(label) + r'"', args)
    ]
    if len(matching) != 1:
        fail("notice card expected exactly one action row: " + label)
    args = matching[0]
    require("notice row " + label, args, r"\bcolor\s*=\s*" + re.escape(color) + r"\b", "label color")
    require("notice row " + label, args, r"\bicon\s*=\s*" + icon + r"\b", "trailing icon")
    require("notice row " + label, args, r"\benabled\s*=\s*canModify\b", "disabled while busy or not ready")
    require(
        "notice row " + label,
        args,
        r"onClick\s*=\s*\{\s*if\s*\(\s*canModify\s*\)\s*" + re.escape(guard),
        "guarded notice write",
    )
notice_action_no, _ = extract_fun("ContactDetailUi", detail_pair, "ContactNoticeAction")
notice_action = norm(notice_action_no)
require(
    "ContactNoticeAction",
    notice_action,
    r"heightIn\s*\(\s*min\s*=\s*48\s*\.\s*dp\s*\)",
    "48dp action row",
)
require(
    "ContactNoticeAction",
    notice_action,
    r"clickable\s*\(\s*enabled\s*=\s*enabled\s*,\s*role\s*=\s*Role\s*\.\s*Button\s*,\s*onClick\s*=\s*onClick\s*\)",
    "accessible disabled-aware click",
)
require(
    "ContactNoticeAction",
    notice_action,
    r"val\s+alpha\s*=\s*if\s*\(\s*enabled\s*\)\s*1f\s*else\s*\.\s*38f",
    "disabled alpha",
)
require(
    "ContactNoticeAction",
    notice_action,
    r"T\s*\(\s*label\s*,\s*15\s*,\s*c\s*=\s*color\s*\.\s*copy\s*\(\s*alpha\s*=\s*alpha\s*\)",
    "dimmed action label",
)
require(
    "ContactNoticeAction",
    notice_action,
    r"Modifier\s*\.\s*size\s*\(\s*17\s*\.\s*dp\s*\)",
    "17dp trailing icon",
)
require(
    "ContactNoticeAction",
    notice_action,
    r"tint\s*=\s*colors\s*\.\s*onSurfaceVariant\s*\.\s*copy\s*\(\s*alpha\s*=\s*alpha\s*\)",
    "dimmed grey trailing icon",
)
forbid("notice card", notice_section, r"\bContactLinkText\s*\(", "legacy right-aligned link actions")
forbid("notice card", notice_section, r"Arrangement\s*\.\s*End", "legacy right-aligned action row")
forbid(
    "notice card",
    notice_section,
    r'if\s*\(\s*primaryManual\s*\)\s*"手动设置"\s*else\s*"自动识别"',
    "legacy plain grey notice status text",
)
restore_icon_match = re.search(
    r"\bval\s+contactRestoreIcon\b.*?\.build\s*\(\s*\)", detail_pair[0], re.S
)
if not restore_icon_match:
    fail("ContactDetailUi missing contactRestoreIcon definition")
restore_icon = norm(restore_icon_match.group(0))
require("contactRestoreIcon", restore_icon, r'"M4 12A8 8 0 1 1 6\.3 17\.7 M4 6V12H10"', "restore arrow path")
require("contactRestoreIcon", restore_icon, r"strokeLineWidth\s*=\s*1\.8f", "restore stroke width")
require("contactRestoreIcon", restore_icon, r"strokeLineCap\s*=\s*StrokeCap\s*\.\s*Round", "restore round cap")
require("contactRestoreIcon", restore_icon, r"strokeLineJoin\s*=\s*StrokeJoin\s*\.\s*Round", "restore round join")
require(
    "contactRestoreIcon",
    restore_icon,
    r"stroke\s*=\s*SolidColor\s*\(\s*Color\s*\.\s*Black\s*\)",
    "tintable restore stroke",
)

overlay_no, _ = extract_fun("ContactDetailUi", detail_pair, "ContactOverlay")
overlay = norm(overlay_no)
host_count = len(re.findall(r"\bShixinToastHost\s*\(", overlay))
if host_count != 1:
    fail("ContactOverlay expected exactly one ShixinToastHost, got " + str(host_count))
file_host_count = len(re.findall(r"\bShixinToastHost\s*\(", norm(detail_pair[0])))
if file_host_count != 1:
    fail("ContactDetailUi expected exactly one ShixinToastHost, got " + str(file_host_count))
require("ContactOverlay", overlay, r"\bShixinToastState\s*\(", "existing toast state")
require("ContactOverlay", overlay, r"Dialog\s*\(", "Dialog host")
require(
    "ContactOverlay",
    overlay,
    r"onCopy\s*=\s*\{\s*email\s*->\s*copyEmail\s*\(\s*email\s*\)\s*\}",
    "onCopy wiring",
)
copy_no, _ = extract_fun("ContactDetailUi", detail_pair, "copyEmail")
copy_body = norm(copy_no)
require("copyEmail", copy_body, r"\bcopyContactText\s*\(", "clipboard write")
require("copyEmail", copy_body, r"\btoast\s*\.\s*show\s*\(", "toast feedback")
require("copyEmail", copy_body, r"\bif\s*\(\s*ok\s*\)", "success/failure branch")
require("copyEmail", copy_body, r'"[^"]*(?:已复制|复制成功)[^"]*"', "success feedback")
require("copyEmail", copy_body, r'"[^"]*失败[^"]*"', "failure feedback")

# 2. Saving status removal in banner/list and preserved error/save states.
banner_no, _ = extract_fun("ContactDetailUi", detail_pair, "ContactStatusBanner")
banner = norm(banner_no)
forbid("ContactStatusBanner", banner, loose_literal("正在保存联系人"), "saving status text")
forbid("ContactStatusBanner", banner, r"else\s+if\s*\(\s*store\s*\.\s*saving\s*\)", "saving status branch")
require("ContactStatusBanner", banner, r"store\s*\.\s*error\b", "store error handling")
require("ContactStatusBanner", banner, r"if\s*\(\s*error\s*\.\s*isNotEmpty\s*\(\s*\)\s*\)", "error row condition")
require("ContactStatusBanner", banner, r"\bT\s*\(\s*error\b", "error text display")
require("ContactStatusBanner", banner, r'"关闭"', "error dismiss action")

model_no, model_st = extract_fun("ContactHomeRules", home_rules_pair, "buildContactListModel")
model = norm(model_no)
forbid("buildContactListModel", model, loose_literal("正在保存联系人"), "saving status text")
forbid("buildContactListModel", model, loose_literal("正在读取联系人"), "loading status text")
forbid("buildContactListModel", model, loose_literal("正在整理联系人"), "indexing status text")
require("buildContactListModel", model, r"\bnotified\s*:\s*Set\s*<\s*String\s*>\s*=\s*emptySet\s*\(\s*\)", "notified set parameter")
require("buildContactListModel", model, r"\brecentReady\s*:\s*Boolean\s*=\s*true", "recentReady parameter")
require("buildContactListModel", model, r"\brecentCollapsed\s*:\s*Boolean\s*=\s*false", "recentCollapsed parameter")
require("buildContactListModel", model, r"savedIndex\s*\.\s*isEmpty\s*\(\s*\)\s*&&\s*visibleRecent\s*\.\s*isEmpty\s*\(\s*\)\s*&&\s*recentReady", "empty state gated by recentReady")
require("buildContactListModel", model, r"if\s*\(\s*total\s*==\s*0\s*\)\s*\{\s*if\s*\(\s*recentReady\s*\)\s*\{", "search empty state gated by recentReady")
forbid("buildContactListModel", model, r"\bsaving\b", "saving parameter/StatusEntry")
require(
    "buildContactListModel",
    model,
    r"val\s+errorText\s*=\s*error\s*\?\s*\.\s*trim\s*\(\s*\)\s*\.\s*orEmpty\s*\(\s*\)",
    "error normalization",
)
status_calls = [norm(args) for args in extract_calls(model_no, model_st, "StatusEntry")]
if not any(
    re.search(r"\btext\s*=\s*errorText\b", args) and re.search(r"\berror\s*=\s*true\b", args)
    for args in status_calls
):
    fail("buildContactListModel missing error StatusEntry(text = errorText, error = true)")

# 2b. Contact home revision: recent -> VIP -> all, collapsible full recent, no secondary dialog.
home_rules = norm(home_rules_pair[0])
require("ContactHomeRules", home_rules, r"CONTACT_INDEX_MIN_PEOPLE\s*=\s*8", "letter index threshold")
require("ContactHomeRules", home_rules, r"\bfun\s+isNotificationAddress\s*\(", "notification classifier")
require("ContactHomeRules", home_rules, r"\bContactRecentFoldState\b", "pure recent fold state")
require("ContactHomeRules", home_rules, r"\bTOGGLE_RECENT\b", "recent collapse toggle action")
require("ContactHomeRules", home_rules, r"\bfun\s+recentToggleLabel\s*\(", "recent collapse label helper")
require("ContactHomeRules", home_rules, r'"最近联系人"', "recent section title")
require("ContactHomeRules", home_rules, r'"VIP 联系人"', "VIP section title")
require("ContactHomeRules", home_rules, r'"全部联系人"', "all section title")
require("ContactHomeRules", home_rules, r'"收起"', "expanded recent collapse label")
require("ContactHomeRules", home_rules, r'"展开"', "collapsed recent expand label")
forbid("ContactHomeRules", home_rules, r"CONTACT_HOME_RECENT_LIMIT|\.\s*take\s*\(\s*3\s*\)", "3-row recent limit")
forbid("ContactHomeRules", home_rules, r"查看全部|展开全部|OPEN_RECENT", "legacy recent full-list entry")
require("ContactHomeRules", home_rules, r"\bfun\s+contactScopeKey\s*\(", "scope identity helper")
require("ContactHomeRules", home_rules, r"\bfun\s+savedEmailKeys\s*\(", "saved alias helper")
require("ContactHomeRules", home_rules, r"\bfun\s+recentRowsForScope\s*\(", "scope-aware recent mapping")
require("ContactHomeRules", home_rules, r"sourceScopeKey\s*==\s*null\s*\|\|\s*sourceScopeKey\s*!=\s*scopeKey", "scope mismatch rejection")
require("ContactHomeRules", home_rules, r"val\s+targetRecent\s*=\s*if\s*\(\s*recentReady\s*\)\s*recent\s+else\s+sourceRecent", "retain source recent until ready")
require("ContactHomeRules", home_rules, r"if\s*\(\s*targetRecent\s*==\s*sourceRecent\s*&&\s*sourcePeople\s*==\s*book\s*\.\s*people\s*\)\s*return\s+rows", "same-scope unchanged copy retained")
require("ContactHomeRules", home_rules, r"notification\s*=\s*index\s*\.\s*addressKey\s+in\s+notifiedKeys", "saved row notified set mapping")
require("ContactHomeRules", home_rules, r"notification\s*=\s*row\s*\.\s*addressKey\s+in\s+notifiedKeys", "recent row notified set mapping")
require("ContactHomeRules", home_rules, r"CONTACT_RECENT_FOLD_KEY\s*=\s*\"contactRecentCollapsed\"", "fold preference key")
require("ContactHomeRules", home_rules, r"CONTACT_RECENT_FOLD_DEFAULT\s*=\s*false", "fold preference default expanded")
filter_no, filter_st = extract_fun("ContactHomeRules", home_rules_pair, "filterRecentContacts")
filter_text = norm(filter_no)
require("filterRecentContacts", filter_text, r"savedAliases\s*:\s*Set\s*<\s*String\s*>\s*=\s*emptySet\s*\(\s*\)", "saved alias parameter")
require("filterRecentContacts", filter_text, r"row\s*\.\s*savedId\s*!=\s*null\s*\|\|\s*row\s*\.\s*addressKey\s+in\s+savedKeys", "saved row and alias exclusion")

list_text = norm(list_pair[0])
forbid("ContactsUi", list_text, r'"正在整理联系人', "inline indexing status in page")
forbid("ContactsUi", list_text, r'"正在保存', "inline saving status in page")
forbid("ContactsUi", list_text, r"\bproduceState\s*\(", "index state reset on book revision")
require("ContactsUi", list_text, r"\bContactRecentFoldState\s*\(", "hoisted recent fold state")
require("ContactsUi", list_text, r"recentFold\s*=\s*recentFold\s*\.\s*toggle\s*\(\s*\)", "recent fold toggle handler")
require("ContactsUi", list_text, r"recentCollapsed\s*=\s*recentFold\s*\.\s*collapsed", "recent collapsed model argument")
forbid("ContactsUi", list_text, r"\bRecentSendersDialog\b", "removed recent dialog entry")
forbid("ContactsUi", list_text, r"\bshowAllRecent\b", "removed recent dialog state")
forbid("ContactsUi", list_text, r"查看全部|展开全部", "legacy recent full-list label")

# --- 联系人页：折叠偏好持久化 + 首帧不闪 ---
require("ContactsUi", list_text, r"import\s+android\s*\.\s*content\s*\.\s*Context", "fold preference context import")
require(
    "ContactsUi",
    list_text,
    r"context\s*\.\s*applicationContext\s*\.\s*getSharedPreferences\s*\(\s*\"sample\"\s*,\s*Context\s*\.\s*MODE_PRIVATE\s*\)",
    "fold preference store",
)
require(
    "ContactsUi",
    list_text,
    r"ContactRecentFoldState\s*\(\s*collapsed\s*=\s*foldPrefs\s*\.\s*getBoolean\s*\(\s*CONTACT_RECENT_FOLD_KEY\s*,\s*CONTACT_RECENT_FOLD_DEFAULT\s*\)\s*\)",
    "fold preference restored on compose",
)
require(
    "ContactsUi",
    list_text,
    r"foldPrefs\s*\.\s*edit\s*\(\s*\)\s*\.\s*putBoolean\s*\(\s*CONTACT_RECENT_FOLD_KEY\s*,\s*recentFold\s*\.\s*collapsed\s*\)\s*\.\s*apply\s*\(\s*\)",
    "fold preference persisted on toggle",
)
require(
    "ContactsUi",
    list_text,
    r"if\s*\(\s*model\s*\.\s*entries\s*\.\s*isNotEmpty\s*\(\s*\)\s*\)\s*\{\s*item\s*\(\s*key\s*=\s*\"end\"\s*,\s*contentType\s*=\s*\"spacer\"\s*\)\s*\{\s*Spacer\s*\(\s*Modifier\s*\.\s*height\s*\(\s*12\s*\.\s*dp\s*\)\s*\)\s*\}\s*\}",
    "end spacer only rendered when the list has rows",
)
forbid("ContactsUi", list_text, r"\bContactRecentFoldState\s*\(\s*\)", "fold state built without the stored preference")
if len(re.findall(r"item\s*\(\s*key\s*=\s*\"end\"", list_text)) != 1:
    fail("ContactsUi expected exactly one trailing end spacer item")

# Contacts collapsing header must track the list itself (like the inbox list),
# and the first visit after a cold start must not leave the list anchored on the
# trailing "end" spacer (transparent expanded header overlapping rows).
require("ContactsUi", list_text, r"\bheader\s*:\s*CouiCollapsingAppBarState\b", "collapsing header state parameter")
require("ContactsUi", list_text, r"\.\s*nestedScroll\s*\(\s*header\s*\.\s*nestedScrollConnection\s*\)", "contacts list drives collapsing header")
require("ContactsUi", list_text, r"val\s+rowsReady\s*=\s*indexReady\s*&&\s*recentReady", "rows ready gate")
require("ContactsUi", list_text, r"if\s*\(\s*rowsReady\s*&&\s*!\s*listWasReady\s*\)\s*\{[^{}]*list\s*\.\s*scrollToItem\s*\(\s*0\s*\)", "first ready resets list to top")
require("ContactsUi", list_text, r"fun\s+reconcileHeaderWithList\s*\(", "programmatic scroll header reconcile")
require("ContactsUi", list_text, r"compose\s*:\s*\(\s*String\s*,\s*\(\s*\)\s*->\s*Unit\s*\)\s*->\s*Unit", "compose closeOrigin callback parameter")
require("ContactsUi", list_text, r"T\s*\(\s*entry\s*\.\s*name\s*,\s*16\s*,\s*false\s*,", "regular contact name weight")
require("ContactsUi", list_text, r"\bnoticeResolver\s*:\s*NoticeResolver\b", "noticeResolver parameter")
require("ContactsUi", list_text, r"\bhomeState\s*:\s*ContactHomeState\b", "hoisted home state parameter")
require("ContactsUi", list_text, r"\brecentReady\s*:\s*Boolean\b", "recentReady parameter")
require("ContactsUi", list_text, r"\bnoticeResolver\s*\.\s*noticeAddresses\b", "resolver notice address set")
require(
    "ContactsUi",
    list_text,
    r"\bremember\s*\(\s*noticeResolver\s*,\s*savedIndex\s*,\s*recentRows\s*\)",
    "notified recomputed when resolver or contact rows change",
)
require(
    "ContactsUi",
    list_text,
    r"savedIndex\s*\?\s*\.\s*forEach\s*\{[^{}]*for\s*\(\s*email\s+in\s+index\s*\.\s*emailsLower\s*\)\s*\{[^{}]*noticeResolver\s*\.\s*isNotice\s*\(\s*email\s*\)",
    "saved contact emails checked through resolver isNotice",
)
require(
    "ContactsUi",
    list_text,
    r"recentRows\s*\?\s*\.\s*forEach\s*\{[^{}]*noticeResolver\s*\.\s*isNotice\s*\(\s*row\s*\.\s*addressKey\s*\)",
    "recent addresses checked through resolver isNotice",
)
forbid("ContactsUi", list_text, r"\bstore\s*\.\s*notices\b", "reading stale store notices directly")
require("ContactsUi", list_text, r"\bcontactScopeKey\s*\(", "scope identity key")
require("ContactsUi", list_text, r"val\s+scopeKey\s*=\s*remember\s*\(\s*accounts\s*,\s*slot\s*\)\s*\{\s*contactScopeKey\s*\(", "scope key tied to accounts and slot")
require("ContactsUi", list_text, r"\brecentRowsForScope\s*\(", "scope-aware recent mapping")
require("ContactsUi", list_text, r"\bcachedOrPlaceholder\s*\(", "cache-only composition mapping")
require("ContactsUi", list_text, r"\bindexReady\s*=\s*savedIndex\s*!=\s*null\s*&&\s*recentRows\s*!=\s*null", "index ready only when both indexes exist")
require("ContactsUi", list_text, r"if\s*\(\s*!\s*store\s*\.\s*ready\s*\|\|\s*recentState\s*==\s*null\s*\)\s*null\s+else\s+recentRowsForScope\s*\(", "missing cached recent scope yields loading, not empty")
require("ContactsUi", list_text, r"\bhomeState\s*\.\s*syncSaved\s*\(", "background saved sync")
require("ContactsUi", list_text, r"\bhomeState\s*\.\s*syncRecent\s*\(", "background recent sync")
require("ContactsUi", list_text, r"indexReady\s*,\s*recentReady\s*,\s*notified\b", "notified/recentReady model remember keys")
forbid("ContactsUi", list_text, r"\bContactNotificationArrowIcon\b", "notification row arrow")
if len(re.findall(r"\bContactEnvelopeIcon\b", list_text)) != 1:
    fail("ContactsUi expected exactly one ContactEnvelopeIcon on normal contact rows")
row_no, row_st = extract_fun("ContactsUi", list_pair, "ContactHomeRow")
row_text = norm(row_no)
forbid("ContactHomeRow", row_text, r"\bVipCrown\s*\(", "inline VIP crown")
require("ContactHomeRow", row_text, r"weight\s*\(\s*1f\s*,\s*fill\s*=\s*false\s*\)", "name keeps notification tag adjacent")
forbid("ContactHomeRow", row_text, r"T\s*\(\s*entry\s*\.\s*name[^)]*weight\s*\(\s*1f\s*\)", "weighted name pushing tag to end")
require("ContactHomeRow", row_text, r"T\s*\(\s*entry\s*\.\s*name\s*,\s*16\s*,\s*false\s*,[^;{}]*fill\s*=\s*false[^;{}]*\)\s*if\s*\(\s*entry\s*\.\s*notification\s*\)", "notification tag follows name")
require("ContactHomeRow", row_text, r"onClick\s*=\s*\{\s*onOpenContact\s*\(\s*entry\s*\)\s*\}", "row click still opens detail")
icon_calls = extract_calls(row_no, row_st, "ContactIconButton")
if len(icon_calls) != 1 or len(re.findall(r"\bContactIconButton\s*\(", row_text)) != 1:
    fail("ContactHomeRow expected exactly one ContactIconButton")
icon_match = re.search(r"\bContactIconButton\s*\(", row_st)
if not icon_match:
    fail("ContactHomeRow ContactIconButton call not found")
icon_prefix = norm(row_no[max(0, icon_match.start() - 180):icon_match.start()])
if not re.search(r"if\s*\(\s*!\s*entry\s*\.\s*notification\s*&&\s*entry\s*\.\s*address\s*\.\s*isNotBlank\s*\(\s*\)\s*\)\s*\{\s*$", icon_prefix):
    fail("ContactHomeRow ContactIconButton must sit inside normal-row non-blank guard")
icon_args = norm(icon_calls[0])
require("ContactHomeRow icon", icon_args, r"\bContactEnvelopeIcon\b", "row compose envelope icon")
require(
    "ContactHomeRow icon",
    icon_args,
    r"onClick\s*=\s*\{[^{}]*if\s*\(\s*!\s*entry\s*\.\s*notification\s*&&\s*entry\s*\.\s*address\s*\.\s*isNotBlank\s*\(\s*\)\s*\)\s*onCompose\s*\(\s*entry\s*\.\s*address\s*\)[^{}]*\}",
    "guarded compose click",
)
forbid("ContactHomeRow", row_text, r"\bContactNotificationArrowIcon\b", "row notification arrow")
write_guards = re.findall(
    r"if\s*\(\s*!\s*entry\s*\.\s*notification\s*\)\s*add\s*\(\s*ContactRowMenu\s*\.\s*WRITE\s+to\s+\"写信\"\s*\)",
    row_text,
)
if len(write_guards) < 2:
    fail("ContactHomeRow must guard WRITE menu item for notification rows in both saved/unsaved lists")
require("ContactHomeRow", row_text, r"ContactRowMenu\s*\.\s*WRITE\s*->\s*if\s*\(\s*!\s*entry\s*\.\s*notification\s*\)\s*onCompose\s*\(\s*entry\s*\.\s*address\s*\)", "compose guarded for notification rows")
require("ContactHomeRow", row_text, r'"写信"', "normal contact write menu item retained")
header_no, _ = extract_fun("ContactsUi", list_pair, "ContactSectionHeader")
require("ContactSectionHeader", norm(header_no), r"\bVipCrown\s*\(", "VIP section header crown retained")
forbid("ContactsUi", list_text, r"\bcontactPinyin(?:Fields)?\s*\(", "cold ICU pinyin call in contacts composition")
forbid("ContactsUi", list_text, r"\bcatch\s*\([^)]*(?:Exception|Throwable)", "broad catch swallowing cancellation")
forbid("ContactsUi", list_text, r"\bContactPinyinCache\s*\(", "per-page pinyin cache")
forbid("ContactsUi", list_text, r"\b(?:savedContactIndex|indexRecentContacts|alignSavedIndex|alignRecentRows)\s*\(", "contact indexing inside composition file")
forbid("ContactsUi", list_text, r"\bpinyinCache\s*::\s*fields\b", "ICU pinyin cache fields in composition file")

home_state = norm(home_state_pair[0])
require("ContactHomeState", home_state, r"\bclass\s+ContactHomeState\b", "hoisted state class")
require("ContactHomeState", home_state, r"\bval\s+pinyinCache\s*=\s*ContactPinyinCache\s*\(\s*::\s*contactPinyin\s*\)", "shared pinyin cache")
require("ContactHomeState", home_state, r"\bvar\s+savedState\b", "saved index state")
require("ContactHomeState", home_state, r"\bvar\s+recentState\b", "recent index state")
require("ContactHomeState", home_state, r"\bfun\s+syncSaved\s*\(", "saved background sync")
require("ContactHomeState", home_state, r"\bfun\s+syncRecent\s*\(", "recent background sync")
require("ContactHomeState", home_state, r"\bwithContext\s*\(\s*Dispatchers\s*\.\s*Default\s*\)", "background indexing dispatcher")
require("ContactHomeState", home_state, r"\bensureActive\s*\(\s*\)", "cooperative cancellation")
require("ContactHomeState", home_state, r"\bsavedContactIndex\s*\(", "saved contact indexing")
require("ContactHomeState", home_state, r"\balignSavedIndex\s*\(", "saved lightweight alignment")
require("ContactHomeState", home_state, r"\bindexRecentContacts\s*\(", "recent contact indexing")
require("ContactHomeState", home_state, r"\balignRecentRows\s*\(", "recent lightweight alignment")
require("ContactHomeState", home_state, r"\bpinyinCache\s*::\s*fields\b", "background pinyin cache fields")
forbid("ContactHomeState", home_state, r"\bcatch\s*\([^)]*(?:Exception|Throwable)", "broad catch swallowing cancellation")
forbid("ContactHomeState", home_state, r"\bcontactPinyin(?:Fields)?\s*\(", "cold ICU pinyin call in state")
if len(re.findall(r"\bContactPinyinCache\s*\(", home_state)) != 1:
    fail("ContactHomeState expected exactly one shared ContactPinyinCache")
masked_home_state = mask_blocks(home_state_pair[0], home_state_pair[1], default_blocks)
forbid("ContactHomeState", norm(masked_home_state), r"\bpinyinCache\s*::\s*fields\b", "pinyin cache fields outside Dispatchers.Default")
forbid("ContactHomeState", norm(masked_home_state), r"\b(?:savedContactIndex|alignSavedIndex|indexRecentContacts|alignRecentRows)\s*\(", "contact indexing outside Dispatchers.Default")
require("ContactHomeState", home_state, r"current\.source\s*==\s*people", "same-content saved copy retained")
require("ContactHomeState", home_state, r"current\.sourceRecent\s*==\s*recent", "same-content recent copy retained")
require("ContactHomeState", home_state, r"current\.scopeKey\s*==\s*scopeKey", "recent state keyed by scope")
sync_recent_no, _ = extract_fun("ContactHomeState", home_state_pair, "syncRecent")
sync_recent = norm(sync_recent_no)
require("ContactHomeState syncRecent", sync_recent, r"if\s*\(\s*!\s*storeReady\s*\)\s*\{\s*if\s*\(\s*recentState\s*!=\s*null\s*\)\s*recentState\s*=\s*null\s+return\s*\}", "clear recent rows only when store not ready")
require("ContactHomeState syncRecent", sync_recent, r"if\s*\(\s*!\s*recentReady\s*\)\s*return\b", "retain cached rows while recent is not ready")
forbid("ContactHomeState syncRecent", sync_recent, r"if\s*\(\s*!\s*recentReady\s*\)\s*\{[^{}]*recentState\s*=\s*null", "clearing recent rows on tab switch")
require("ContactHomeState syncRecent", sync_recent, r"val\s+sameScope\s*=\s*current\s*!=\s*null\s*&&\s*current\s*\.\s*scopeKey\s*==\s*scopeKey", "reuse rows only for same scope")
require("ContactHomeState syncRecent", sync_recent, r"val\s+oldRows\s*=\s*if\s*\(\s*sameScope\s*\)\s*current!!\s*\.\s*rows\s+else\s+null", "scope mismatch rejects old rows")

# 3. Compact BasicTextField edit page, email rows, note and fixed save button.
edit_source = norm(edit_pair[0])
require("ContactEditUi", edit_source, r"\bContactCompactFieldMinHeight\s*=\s*64\.dp\b", "compact field min height 64dp")
require("ContactEditUi", edit_source, r"\bContactNoteMinHeight\s*=\s*72\.dp\b", "note min height 72dp")
forbid("ContactEditUi", edit_source, r"\bContactCompactFieldMinHeight\s*=\s*80\.dp\b", "old compact field min height")
forbid("ContactEditUi", edit_source, r"\bContactNoteMinHeight\s*=\s*88\.dp\b", "old note min height")
compact_input_no, _ = extract_fun("ContactEditUi", edit_pair, "CompactInput")
compact_input = norm(compact_input_no)
require("CompactInput", compact_input, r"\bBasicTextField\s*\(", "BasicTextField")
require("CompactInput", compact_input, r"\bsingleLine\s*=\s*singleLine\b", "singleLine forwarding")
require("CompactInput", compact_input, r"\bmaxLines\s*=", "maxLines forwarding")
forbid("CompactInput", compact_input, r"\bOutlinedTextField\b", "outlined text field")
forbid("CompactInput", compact_input, r"\bplaceholder\b", "placeholder parameter or hint")
forbid("ContactEditUi", edit_source, r"\bplaceholder\b", "placeholder parameter or hint")
for old_placeholder in ("输入邮箱地址", "填写姓名", "填写公司名称", "填写电话号码", "添加联系人备注信息…"):
    forbid("ContactEditUi", edit_source, re.escape(old_placeholder), "legacy placeholder text: " + old_placeholder)

compact_field_no, _ = extract_fun("ContactEditUi", edit_pair, "CompactField")
compact_field = norm(compact_field_no)
require("CompactField", compact_field, r"\bCompactInput\s*\(", "CompactInput body")
require("CompactField", compact_field, r"\bsingleLine\s*=\s*singleLine\b", "singleLine forwarding")

email_row_no, _ = extract_fun("ContactEditUi", edit_pair, "CompactEmailRow")
email_row = norm(email_row_no)
require("CompactEmailRow", email_row, r"\bCompactInput\s*\(", "CompactInput body")
require("CompactEmailRow", email_row, r"\bsingleLine\s*=\s*true\b", "single-line email input")
require("CompactEmailRow", email_row, r"\bmaxLines\s*=\s*1\b", "email maxLines 1")
require(
    "CompactEmailRow",
    email_row,
    r'val\s+label\s*=\s*if\s*\(\s*isDefault\s*\)\s*"默认邮箱"\s*else\s*"邮箱\s*\$\{\s*index\s*\+\s*1\s*\}"',
    "default-aware email label",
)
require("CompactEmailRow", email_row, r"\bT\s*\(\s*label\b", "email row label display")
require("CompactEmailRow", email_row, r"\blabel\s*=\s*label\b", "email input accessibility label")
forbid("CompactEmailRow", email_row, r'"默认"', "duplicate default badge")
require("CompactEmailRow", email_row, r"\bcanRemove\s*=\s*count\s*>\s*1\b", "multi-row delete rule")
forbid("CompactEmailRow", email_row, r"\bcanRemove\s*=\s*count\s*>\s*1\s*&&", "default-row delete lock")
require(
    "CompactEmailRow",
    email_row,
    r"if\s*\(\s*canRemove\s*\)\s*\{\s*ContactLinkText\s*\(\s*\"删除\"",
    "delete link shown for removable rows including default",
)
require("CompactEmailRow", email_row, r"\bonRemove\s*\(\s*\)", "remove callback")

edit_page_no, edit_page_st = extract_fun("ContactEditUi", edit_pair, "ContactEditPage")
edit_page = norm(edit_page_no)
require("ContactEditPage", edit_page, r"\bsaving\s*:\s*Boolean\b", "saving parameter")
require("ContactEditPage", edit_page, r"\bval\s+editable\s*=\s*enabled\s*&&\s*ready\s*&&\s*!\s*saving\b", "editable state")
require("ContactEditPage", edit_page, r"\bCompactEmailRow\s*\(", "compact email rows")
require("ContactEditPage", edit_page, r"\bcount\s*=\s*rows\s*\.\s*size\b", "email row count")
require("ContactEditPage", edit_page, r"\bisDefault\s*=\s*index\s*==\s*defaultIndex\b", "default label follows defaultIndex")
forbid("ContactEditPage", edit_page, r"(?<![A-Za-z0-9_])Field\s*\(", "old generic Field")

field_calls = [norm(args) for args in extract_calls(edit_page_no, edit_page_st, "CompactField")]
for label, constant in (
    ("姓名", "ContactCompactFieldMinHeight"),
    ("公司", "ContactCompactFieldMinHeight"),
    ("电话", "ContactCompactFieldMinHeight"),
):
    matching = [args for args in field_calls if re.search(r"\blabel\s*=\s*\"" + re.escape(label) + r"\"", args)]
    if not matching:
        fail("ContactEditPage missing CompactField label: " + label)
    if not any(re.search(r"\b" + constant + r"\b", args) for args in matching):
        fail("ContactEditPage missing min height for " + label)
    if any(re.search(r"\bplaceholder\b", args) for args in matching):
        fail("ContactEditPage unexpected placeholder for " + label)
note_calls = [args for args in field_calls if re.search(r"\blabel\s*=\s*\"备注\"", args)]
if not note_calls:
    fail("ContactEditPage missing CompactField label: 备注")
note_args = note_calls[0]
forbid("ContactEditPage note", note_args, r"\bplaceholder\b", "note placeholder")
require("ContactEditPage note", note_args, r"\bContactNoteMinHeight\b", "note min height constant")
require("ContactEditPage note", note_args, r"\bsingleLine\s*=\s*false\b", "multiline note")
min_match = re.search(r"\bminLines\s*=\s*(\d+)", note_args)
max_match = re.search(r"\bmaxLines\s*=\s*(\d+)", note_args)
if not min_match or int(min_match.group(1)) < 2:
    fail("ContactEditPage note missing multiline minLines >= 2")
if not max_match or int(max_match.group(1)) < 2 or int(max_match.group(1)) < int(min_match.group(1)):
    fail("ContactEditPage note missing multiline maxLines >= minLines >= 2")

save_label = r'if\s*\(\s*saving\s*\)\s*"正在保存(?:…|\.\.\.)"\s*else\s*"保存"'
require("ContactEditPage", edit_page, save_label, "save button saving label")
require("ContactEditPage", edit_page, r"if\s*\(\s*editable\s*\)\s*onSave\s*\(", "save handler guard")
action_calls = [norm(args) for args in extract_calls(edit_page_no, edit_page_st, "Action")]
if not any(
    re.search(save_label, args) and re.search(r"\beditable\b", args)
    for args in action_calls
):
    fail("ContactEditPage missing save Action with saving label and editable state")

if len(re.findall(r"\bverticalScroll\s*\(\s*scroll\s*\)", edit_page_no)) != 1:
    fail("ContactEditPage expected exactly one scroll Column")
scroll_body, after_scroll = block_after_marker(
    "ContactEditPage",
    edit_page_no,
    edit_page_st,
    r"\bverticalScroll\s*\(\s*scroll\s*\)",
    "scroll Column",
)
scroll_norm = norm(scroll_body)
after_norm = norm(after_scroll)
require("ContactEditPage scroll Column", scroll_norm, r"\bMailForm\s*\(", "scrolled form content")
forbid("ContactEditPage scroll Column", scroll_norm, r"\bonSave\b", "save handler inside scroll")
forbid("ContactEditPage scroll Column", scroll_norm, r"\bAction\s*\(", "save Action inside scroll")
forbid("ContactEditPage scroll Column", scroll_norm, r'"保存"', "save label inside scroll")
require("ContactEditPage after scroll Column", after_norm, r"\bAction\s*\(", "save Action outside scroll")
require("ContactEditPage after scroll Column", after_norm, save_label, "save label outside scroll")
require("ContactEditPage after scroll Column", after_norm, r"if\s*\(\s*editable\s*\)\s*onSave\s*\(", "save callback outside scroll")

# 3b. Compose origin wiring, notice resolver retention, sender choice and scoped home cache.
main_text = norm(main_pair[0])
require("MainActivity", main_text, r"val\s+noticeResolverState\s*=\s*remember\s*\{\s*mutableStateOf\s*<\s*NoticeResolver\s*\?\s*>\s*\(\s*null\s*\)\s*\}", "notice resolver state hoisted")
require("MainActivity", main_text, r"LaunchedEffect\s*\(\s*snapshot\s*\.\s*accounts\s*,\s*contactStore\s*\.\s*notices\s*\)\s*\{\s*val\s+accountsNow\s*=\s*snapshot\s*\.\s*accounts\s+val\s+overrides\s*=\s*contactStore\s*\.\s*notices\s+noticeResolverState\s*\.\s*value\s*=\s*withContext\s*\(\s*Dispatchers\s*\.\s*Default\s*\)\s*\{\s*buildNoticeResolver\s*\(\s*accountsNow\s*,\s*overrides\s*\)\s*\}\s*\}", "notice resolver rebuild on Default with captured inputs")
forbid("MainActivity", main_text, r"noticeResolverState\s*\.\s*value\s*=\s*null", "clearing previous resolver while rebuilding")
require("MainActivity", main_text, r"val\s+noticeResolver\s*=\s*noticeResolverState\s*\.\s*value\s*\?:\s*remember\s*\{\s*buildNoticeResolver\s*\(\s*emptyList\s*\(\s*\)\s*,\s*NoticeOverrides\s*\(\s*\)\s*\)\s*\}", "initial empty resolver fallback only")

open_no, _ = extract_fun("MainActivity", main_pair, "openCompose")
open_text = norm(open_no)
require("MainActivity openCompose", open_text, r"fun\s+openCompose\s*\(\s*to\s*:\s*String\s*,\s*closeOrigin\s*:\s*\(\s*\)\s*->\s*Unit\s*\)\s*:\s*Boolean", "closeOrigin parameter")
require("MainActivity openCompose", open_text, r"if\s*\(\s*busy\s*\)\s*\{[^{}]*toast\s*\.\s*show\s*\(\s*message\s*\)\s+return\s+false\s*\}", "busy rejects compose before closing origin")
forbid("MainActivity openCompose", open_text, r"if\s*\(\s*busy\s*\)\s*\{[^{}]*closeOrigin", "closing origin while busy")
require("MainActivity openCompose", open_text, r"if\s*\(\s*accounts\s*\.\s*isEmpty\s*\(\s*\)\s*\)\s*\{\s*closeOrigin\s*\(\s*\)\s*accountForm\s*=\s*AccountFormTarget\s*\(\s*\)\s*push\s*\(\s*\"account-form\"\s*\)\s*\}", "empty accounts closes origin")
require("MainActivity openCompose", open_text, r"else\s*\{\s*val\s+target\s*=\s*accounts\s*\.\s*firstOrNull\s*\{\s*it\s*\.\s*slot\s*==\s*scopeSlot\s*\}\s*\?:\s*accounts\s*\.\s*first\s*\(\s*\)\s*closeOrigin\s*\(\s*\)\s*editor\s*=\s*EditDraft\s*\(\s*target\s*,\s*Draft\s*\(\s*to\s*=\s*to\s*\)\s*\)\s*push\s*\(\s*\"editor\"\s*\)\s*\}", "direct editor push for active scope account")
forbid("MainActivity openCompose", open_text, r"accounts\s*\.\s*size\s*==\s*1|pendingCompose|PendingCompose|SenderChoice", "sender choice dialog flow")
forbid("MainActivity", main_text, r"\b(?:pendingCompose|PendingCompose|SenderChoice|SenderChoiceDialog|pendingRecipient)\b", "removed sender choice state")
forbid("MainActivity", main_text, r"选择发件邮箱", "removed sender choice prompt")
require("MainActivity", main_text, r"fun\s+write\s*\(\s*to\s*:\s*String\s*=\s*\"\"\s*\)\s*:\s*Boolean\s*=\s*openCompose\s*\(\s*to\s*\)\s*\{\s*\}", "default compose keeps origin")

contacts_calls = [norm(args) for args in extract_calls(main_pair[0], main_pair[1], "ContactsPage")]
if len(contacts_calls) != 1:
    fail("MainActivity expected exactly one ContactsPage call")
contacts_args = contacts_calls[0]
require("MainActivity ContactsPage", contacts_args, r"compose\s*=\s*\{\s*address\s*,\s*closeOrigin\s*->\s*openCompose\s*\(\s*address\s*,\s*closeOrigin\s*\)\s*\}", "contacts compose passes closeOrigin")
require("MainActivity ContactsPage", contacts_args, r"noticeResolver\s*=\s*noticeResolver", "contacts noticeResolver wiring")
require("MainActivity ContactsPage", contacts_args, r"homeState\s*=\s*contactHomeState", "contacts homeState wiring")
require("MainActivity ContactsPage", contacts_args, r"recentReady\s*=\s*recentReady", "contacts recentReady wiring")
forbid("MainActivity", main_text, r"1\s*->\s*Modifier\s*\.\s*nestedScroll\s*\(\s*contactHeader\s*\.\s*nestedScrollConnection\s*\)", "contacts header nested scroll on Scaffold")
require("MainActivity ContactsPage", contacts_args, r"contactList\s*,\s*contactHeader\s*,\s*contactInset", "contacts header state wired")

require("MainActivity", main_text, r"onClose\s*=\s*\{\s*contactOverlay\s*=\s*null\s*\}\s*,\s*onWrite\s*=\s*\{\s*address\s*->\s*openCompose\s*\(\s*address\s*\)\s*\{\s*contactOverlay\s*=\s*null\s*\}\s*\}", "overlay stays on busy and closes only on compose success")
forbid("MainActivity", main_text, r"\bkeepContactOverlay\b", "obsolete keepContactOverlay flag")
require("MainActivity", main_text, r"if\s*\(\s*draft\s*==\s*null\s*\)\s*\{\s*LaunchedEffect\s*\(\s*stack\s*\.\s*lastOrNull\s*\(\s*\)\s*\)\s*\{\s*if\s*\(\s*stack\s*\.\s*lastOrNull\s*\(\s*\)\s*==\s*\"editor\"\s*\)\s*backFrom\s*\(\s*\"editor\"\s*\)\s*\}\s*\}", "editor null fallback guarded by current route")
require("MainActivity", main_text, r"if\s*\(\s*stack\s*\.\s*lastOrNull\s*\(\s*\)\s*==\s*\"editor\"\s*\)\s*\{\s*pop\s*\(\s*\)\s*;\s*editor\s*=\s*null\s*\}", "editor exit pops before clearing state")
require("MainActivity", main_text, r"pop\s*\(\s*\)\s*when\s*\(\s*top\s*\)\s*\{\s*\"reader\"\s*->", "backFrom pops before clearing state")

# 联系人索引预热在根层，冷启动首次进联系人页不再先空表再插行。
require(
    "MainActivity",
    main_text,
    r"val\s+contactScope\s*=\s*remember\s*\(\s*accounts\s*,\s*scopeSlot\s*\)\s*\{\s*contactScopeKey\s*\(\s*accounts\s*,\s*scopeSlot\s*\)\s*\}",
    "root contact scope key",
)
require(
    "MainActivity",
    main_text,
    r"LaunchedEffect\s*\(\s*contactHomeState\s*,\s*contactStore\s*\.\s*ready\s*,\s*contactBook\s*\.\s*people\s*\)\s*\{\s*contactHomeState\s*\.\s*syncSaved\s*\(\s*contactStore\s*\.\s*ready\s*,\s*contactBook\s*\.\s*people\s*\)\s*\}",
    "saved index prewarm at root",
)
require(
    "MainActivity",
    main_text,
    r"LaunchedEffect\s*\(\s*contactHomeState\s*,\s*contactStore\s*\.\s*ready\s*,\s*recentReady\s*,\s*contactScope\s*,\s*recentList\s*,\s*contactBook\s*\.\s*people\s*\)\s*\{\s*contactHomeState\s*\.\s*syncRecent\s*\(\s*contactStore\s*\.\s*ready\s*,\s*recentReady\s*,\s*contactScope\s*,\s*recentList\s*,\s*contactBook\s*\.\s*people\s*\)\s*\}",
    "recent index prewarm at root",
)

# 崩溃栈落盘，且原始 handler / 进程退出流程保留。
require("MainActivity", main_text, r"Thread\s*\.\s*setDefaultUncaughtExceptionHandler\s*\{", "uncaught crash handler installed")
require(
    "MainActivity",
    main_text,
    r"java\s*\.\s*io\s*\.\s*File\s*\(\s*filesDir\s*,\s*\"crash-last\.txt\"\s*\)\s*\.\s*writeText\s*\(",
    "crash stack written to filesDir",
)
require("MainActivity", main_text, r"android\s*\.\s*util\s*\.\s*Log\s*\.\s*getStackTraceString\s*\(\s*failure\s*\)", "crash stack text")
require(
    "MainActivity",
    main_text,
    r"previousCrashHandler\s*\.\s*uncaughtException\s*\(\s*thread\s*,\s*failure\s*\)",
    "original crash handler still runs",
)
require(
    "MainActivity",
    main_text,
    r"android\s*\.\s*os\s*\.\s*Process\s*\.\s*killProcess\s*\(\s*android\s*\.\s*os\s*\.\s*Process\s*\.\s*myPid\s*\(\s*\)\s*\)",
    "default handler kills the process",
)
require("MainActivity", main_text, r"Runtime\s*\.\s*getRuntime\s*\(\s*\)\s*\.\s*exit\s*\(\s*10\s*\)", "default handler exits with code 10")

# 3c. Compose sender identity, removed inline suggestions, recipient picker and account email input.
flow_text = norm(flow_pair[0])
require("AccountFlow", flow_text, r"fun\s+composeSenderName\s*\(\s*account\s*:\s*Account\s*\)\s*:\s*String\s*=\s*account\s*\.\s*settings\s*\.\s*accountName\s*\.\s*trim\s*\(\s*\)\s*\.\s*ifBlank\s*\{\s*account\s*\.\s*address\s*\}", "account name with address fallback")

compose_text = norm(compose_pair[0])
sender_menu_no, _ = extract_fun("ComposeMail", compose_pair, "SenderAccountMenu")
sender_menu = norm(sender_menu_no)
require("SenderAccountMenu", sender_menu, r"val\s+label\s*=\s*composeSenderName\s*\(\s*current\s*\)", "top bar uses account name")
require("SenderAccountMenu", sender_menu, r"CouiMenuItem\s*\(\s*account\s*\.\s*slot\s*,\s*composeSenderName\s*\(\s*account\s*\)", "menu shows account name only")
forbid("SenderAccountMenu", sender_menu, r"account\s*\.\s*address", "address shown in sender switch")
require("ComposeMail", compose_text, r"var\s+sender\s+by\s+remember\s*\{\s*mutableStateOf\s*\(\s*start\s*\.\s*account\s*\)\s*\}", "sender state")
require("ComposeMail", compose_text, r"val\s+current\s*=\s*accounts\s*\.\s*composeAccount\s*\(\s*sender\s*\)", "live sender lookup")
require("ComposeMail", compose_text, r"val\s+acc\s*=\s*current\s*\?:\s*sender", "active sender fallback")
for fn in ("saveAndLeave", "send"):
    body_no, _ = extract_fun("ComposeMail", compose_pair, fn)
    body = norm(body_no)
    require("ComposeMail " + fn, body, r"val\s+account\s*=\s*acc\b", "uses active sender")
    forbid("ComposeMail " + fn, body, r"start\s*\.\s*account", "stale initial sender")
choose_no, _ = extract_fun("ComposeMail", compose_pair, "chooseAccount")
choose = norm(choose_no)
require("ComposeMail chooseAccount", choose, r"\bsender\s*=\s*live\b", "switches active sender")
require("ComposeMail chooseAccount", choose, r"vault\s*\.\s*moveDraft\s*\(\s*from\s*,\s*live", "moves draft to chosen sender")
for scope, text in (("ComposeMail", compose_text), ("RecipientUi", norm(recipient_pair[0]))):
    forbid(scope, text, r"\b(?:filterRecipientCandidates|buildRecipientCandidates|recipientTail|recipientMatches|RecipientCandidate)\b", "inline recipient auto-suggestion")
    forbid(scope, text, r"DropdownMenu|联想", "recipient suggestion popup")

recipient_text = norm(recipient_pair[0])
require("RecipientUi", recipient_text, r"if\s*\(\s*enabled\s*&&\s*focused\s*\)\s*\{\s*ContactIconButton\s*\(\s*icon\s*=\s*ContactAddressBookIcon", "address book icon only on focus")
require("RecipientUi", recipient_text, r"Box\s*\(\s*Modifier\s*\.\s*size\s*\(\s*44\s*\.\s*dp\s*\)", "reserved 44dp picker slot")
require("RecipientUi", recipient_text, r"pickerOpen\s*=\s*true", "focus icon opens picker")
require("RecipientUi", recipient_text, r"RecipientContactPickerDialog\s*\(", "full-screen picker dialog")
require("RecipientUi", recipient_text, r"refocus\s*=\s*true", "restores focus after picker")

# 3c-1. Recipient chips sit inside the input line: label + chips + cursor share one
# wrapping row, the old chip row below the field is gone and the model stays raw text.
recipient_editor_no, _ = extract_fun("RecipientUi", recipient_pair, "RecipientEditor")
recipient_editor = norm(recipient_editor_no)
require("RecipientUi", recipient_text, r"private\s+fun\s+RecipientFieldRow\s*\(", "inline recipient field row")
require("RecipientUi", recipient_text, r"private\s+fun\s+RecipientChip\s*\(", "chip composable")
require("RecipientEditor", recipient_editor, r"RecipientFieldRow\s*\(", "editor renders the inline field row")
require("RecipientEditor", recipient_editor, r"RecipientChip\s*\(", "chips rendered inside the field row")
require("RecipientEditor", recipient_editor, r"removeRecipient\s*\(\s*value\s*,\s*index\s*\)", "chip removal keeps token order")
forbid("RecipientUi", recipient_text, r"\bhorizontalScroll\b", "legacy chip row below the field")
forbid("RecipientUi", recipient_text, r"rememberScrollState\s*\(", "legacy scrolling chip row")
forbid("RecipientUi", recipient_text, r"\bval\s+removable\b", "legacy removable chip list")
forbid("RecipientUi", recipient_text, r"Arrangement\s*\.\s*spacedBy\s*\(\s*6\s*\.\s*dp\s*\)", "legacy chip row spacing")
forbid("RecipientEditor", recipient_editor, r"\bRow\s*\(", "separate chip row in the editor")
require("RecipientUi", recipient_text, r"recipientChipLabel\s*\(", "compact chip label")
require("RecipientUi", recipient_text, r"widthIn\s*\(\s*max\s*=\s*200\s*\.\s*dp\s*\)", "chip label width cap")
require("RecipientUi", recipient_text, r"\bBasicTextField\s*\(", "editable tail inside the field")
require("RecipientUi", recipient_text, r"keyboardType\s*=\s*KeyboardType\s*\.\s*Email", "email keyboard kept")
require("RecipientUi", recipient_text, r"cursorBrush\s*=\s*SolidColor\s*\(\s*colors\s*\.\s*accent\s*\)", "accent cursor")
require("RecipientUi", recipient_text, r"limit\s*=\s*4096", "4096 limit kept")
require("RecipientUi", recipient_text, r"\bLayout\s*\(", "chips wrap inside the line")
require("RecipientUi", recipient_text, r"placeRelative\s*\(", "wrapped items placed per line")
require("RecipientUi", recipient_text, r"animateFloatAsState\s*\(", "focus underline animation")
require("RecipientUi", recipient_text, r"tween\s*\(\s*durationMillis\s*=\s*250\s*\)", "250ms underline animation")
require("RecipientUi", recipient_text, r"drawBehind\s*\{", "focus underline draw")
require("RecipientUi", recipient_text, r"val\s+rowPadding\s*=\s*if\s*\(\s*compact\s*\)\s*12\s*\.\s*dp\s*else\s*16\s*\.\s*dp", "underline row inset supports compact 12dp / regular 16dp")
require("RecipientUi", recipient_text, r"0\s*\.\s*33\s*\.\s*dp\s*\.\s*toPx\s*\(\s*\)", "idle underline 0.33dp")
require("RecipientUi", recipient_text, r"onFocusChanged\s*\{", "focus state kept")
require("RecipientUi", recipient_text, r"contentDescription\s*=\s*label", "field semantics kept")
# Chip/tail split: a separator after the last token commits it, a picker insert commits it,
# focus changes commit a complete tail and typing resets the commit so the tail stays editable.
require("RecipientEditor", recipient_editor, r"recipientTokens\s*\(\s*value\s*\)", "tokens drive chips")
require("RecipientEditor", recipient_editor, r"value\s*\.\s*trimEnd\s*\(\s*\)\s*\.\s*length\s*>\s*lastToken\s*\.\s*end", "separator commits the last token")
require("RecipientEditor", recipient_editor, r"committedTail\s*=\s*true\s+change\s*\(\s*pickRecipients\s*\(\s*value\s*,\s*picked\s*\)\s*\)", "picker result becomes chips")
require("RecipientEditor", recipient_editor, r"committedTail\s*=\s*false", "typing keeps the tail editable")
require("RecipientEditor", recipient_editor, r"committedTail\s*=\s*true", "focus change commits the tail")
require("RecipientUi", recipient_text, r"tailPrefix\s*\+\s*typed", "typing rebuilds the raw value")
require("RecipientUi", recipient_text, r"tailPrefix\s*\+", "tail prefix keeps earlier recipients")
require("RecipientUi", recipient_text, r"chipCount", "chip count drives the inline chips")
# The label, the chips and the text input must all be emitted inside the same flow block.
row_no, row_st = extract_fun("RecipientUi", recipient_pair, "RecipientFieldRow")
row_text = norm(row_no)
require("RecipientFieldRow", row_text, r"for\s*\(\s*index\s+in\s+0\s+until\s+chipCount\s*\)\s*\{\s*key\s*\(\s*index\s*\)\s*\{\s*chip\s*\(\s*index\s*\)\s*\}\s*\}", "chips emitted inside the field row")
row_flow, _ = block_after_marker("RecipientFieldRow", row_no, row_st, r"content\s*=", "inline flow content")
row_flow_text = norm(row_flow)
require("RecipientFieldRow", row_flow_text, r"\bT\s*\(\s*label\b", "label inside the inline flow")
require("RecipientFieldRow", row_flow_text, r"\bkey\s*\(\s*index\s*\)\s*\{\s*chip\s*\(\s*index\s*\)\s*\}", "chips inside the inline flow")
require("RecipientFieldRow", row_flow_text, r"\bBasicTextField\s*\(", "cursor input inside the inline flow")
require("RecipientFieldRow", row_flow_text, r"tailPrefix\s*\+\s*typed", "typing appends to the committed prefix")
require("RecipientFieldRow", row_text, r"if\s*\(\s*cursor\s*>\s*0\s*&&\s*cursor\s*\+\s*item\s*\.\s*width\s*>\s*rowWidth\s*\)", "chips wrap when the line is full")
require("RecipientFieldRow", row_text, r"remaining\s*<\s*minInput", "input moves to its own line when the tail is cramped")
require("RecipientFieldRow", row_text, r"placeRelative\s*\(\s*lefts\s*\[\s*index\s*\]", "chips placed per wrapped line")
require("RecipientFieldRow", row_text, r"input\s*\.\s*placeRelative\s*\(\s*inputLeft", "input placed after the chips")
# Crash guard: an empty flow would make measurables.lastIndex -1, and
# ArrayList<Placeable>(-1) throws IllegalArgumentException: Illegal Capacity.
require(
    "RecipientFieldRow",
    row_text,
    r"val\s+headCount\s*=\s*inputIndex\s*\.\s*coerceAtLeast\s*\(\s*0\s*\)",
    "non-negative chip capacity",
)
require(
    "RecipientFieldRow",
    row_text,
    r"if\s*\(\s*inputIndex\s*<\s*0\s*\)\s*\{\s*layout\s*\(\s*constraints\s*\.\s*minWidth\s*,\s*0\s*\)\s*\{\s*\}\s*\}",
    "empty row when the flow has nothing measurable",
)

# 3c-2. The address-book glyph hugs the trailing edge instead of floating 25dp in: the
# 44dp slot keeps its reserved width but slides 9dp into the row's 16dp end padding, so
# the 26dp glyph (9dp of centred slack inside ContactIconButton) ends on the underline's
# 16dp inset: 16 + (44 - 26) / 2 - 9 = 16dp from the card edge.
require(
    "RecipientEditor",
    recipient_editor,
    r"Box\s*\(\s*Modifier\s*\.\s*size\s*\(\s*44\s*\.\s*dp\s*\)\s*\.\s*offset\s*\(\s*x\s*=\s*9\s*\.\s*dp\s*\)",
    "44dp address book slot shifted 9dp towards the trailing edge",
)
require("RecipientEditor", recipient_editor, r"iconSize\s*=\s*26\s*\.\s*dp", "26dp address book glyph")
forbid(
    "RecipientEditor",
    recipient_editor,
    r"Box\s*\(\s*Modifier\s*\.\s*size\s*\(\s*44\s*\.\s*dp\s*\)\s*,\s*contentAlignment\s*=\s*Alignment\s*\.\s*Center\s*\)",
    "centred address book slot without the trailing offset",
)
require(
    "RecipientFieldRow",
    row_text,
    r"val\s+rowPadding\s*=\s*if\s*\(\s*compact\s*\)\s*12\s*\.\s*dp\s*else\s*16\s*\.\s*dp",
    "recipient row keeps regular 16dp and compact 12dp horizontal padding",
)
require(
    "RecipientUi",
    recipient_text,
    r"import\s+androidx\s*\.\s*compose\s*\.\s*foundation\s*\.\s*layout\s*\.\s*offset\b",
    "layout offset import",
)
book_slot = re.search(
    r"Box\s*\(\s*Modifier\s*\.\s*size\s*\(\s*(\d+(?:\.\d+)?)\s*\.\s*dp\s*\)\s*\.\s*offset\s*\(\s*x\s*=\s*(\d+(?:\.\d+)?)\s*\.\s*dp\s*\)",
    recipient_editor,
)
book_icon = re.search(r"iconSize\s*=\s*(\d+(?:\.\d+)?)\s*\.\s*dp", recipient_editor)
row_padding = re.search(
    r"val\s+rowPadding\s*=\s*if\s*\(\s*compact\s*\)\s*12\s*\.\s*dp\s*else\s*(\d+(?:\.\d+)?)\s*\.\s*dp",
    row_text,
)
line_inset = re.search(r"val\s+inset\s*=\s*rowPadding\s*\.\s*toPx\s*\(\s*\)", row_text)
if not (book_slot and book_icon and row_padding and line_inset):
    fail("RecipientUi address book slot geometry not found")
slot_width = float(book_slot.group(1))
slot_shift = float(book_slot.group(2))
glyph_size = float(book_icon.group(1))
row_end_padding = float(row_padding.group(1))
underline_inset = row_end_padding
icon_right_gap = row_end_padding + (slot_width - glyph_size) / 2.0 - slot_shift
if icon_right_gap > underline_inset + 3.0:
    fail(
        "RecipientUi address book glyph floats %.1fdp from the card edge, expected <= %.1fdp"
        % (icon_right_gap, underline_inset + 3.0)
    )
if icon_right_gap < underline_inset - 0.01:
    fail(
        "RecipientUi address book glyph overruns the underline end: %.1fdp from the card edge, underline inset %.1fdp"
        % (icon_right_gap, underline_inset)
    )

picker_text = norm(picker_pair[0])
require("RecipientPickerUi", picker_text, r"StandaloneRoundBack\s*\{\s*onDismiss\s*\(\s*\)\s*\}", "standalone back")
require("RecipientPickerUi", picker_text, r"BackHandler\s*\{\s*onDismiss\s*\(\s*\)\s*\}", "back handler")
require("RecipientPickerUi", picker_text, r"Checkbox\s*\(\s*checked\s*=\s*checked\s*,\s*enabled\s*=\s*selectable\s*\)", "multi-select checkbox")
# Full A-Z (+ #) letter index: every letter is always rendered (never gated on how
# many groups the model has), press/drag scrubs the list and a magnified round
# bubble left of the column echoes the active letter.
require("RecipientPickerUi", picker_text, r"recipientPickerIndexLetters\s*\.\s*forEach", "full A-Z+# letter column")
forbid("RecipientPickerUi", picker_text, r"visibleModel\s*\.\s*anchors\s*\.\s*forEach", "group-only letter column")
forbid("RecipientPickerUi", picker_text, r"anchors\s*\.\s*size\s*>=\s*2", "group-count gated letter column")
forbid("RecipientPickerUi", picker_text, r"colors\s*\.\s*card\s*\.\s*copy\s*\(\s*alpha\s*=\s*\.\s*94f\s*\)", "white card behind the letter column")
forbid("RecipientPickerUi", picker_text, r"scope\s*\.\s*launch\s*\{\s*listState\s*\.\s*scrollToItem\s*\(\s*index\s*\)", "per-letter click jump that swallows drags")
require("RecipientPickerUi", picker_text, r"RecipientPickerLetterIndex\s*\(\s*model\s*=\s*visibleModel", "letter index wired to the visible model")
require("RecipientPickerUi", picker_text, r"recipientPickerLetterAnchor\s*\(", "letter to group anchor mapping")
require("RecipientPickerUi", picker_text, r'"跳转到 \$letter"', "letter anchor label")
require("RecipientPickerUi", picker_text, r"listState\s*\.\s*scrollToItem\s*\(\s*anchor\s*\)", "letter jump")
require("RecipientPickerUi", picker_text, r"BoxWithConstraints\s*\(", "height-adaptive letter column")
require("RecipientPickerUi", picker_text, r"coerceAtMost\s*\(\s*20\s*\.\s*dp\s*\)", "capped letter row height")
# Dp is Float: (maxHeight / count) * count can round slightly above maxHeight, so the
# centred top padding used to go negative and Compose threw
# "IllegalArgumentException: Padding must be non-negative". Both values are clamped.
require("RecipientPickerUi", picker_text, r"val\s+columnHeight\s*=\s*\(?\s*itemHeight\s*\*\s*count\s*\)?\s*\.\s*coerceAtMost\s*\(\s*maxHeight\s*\)", "letter column height clamped to maxHeight")
require("RecipientPickerUi", picker_text, r"val\s+columnTop\s*=\s*\(\(\s*maxHeight\s*-\s*columnHeight\s*\)\s*/\s*2\s*\)\s*\.\s*coerceAtLeast\s*\(\s*0\s*\.\s*dp\s*\)", "non-negative letter column padding")
require("RecipientPickerUi", picker_text, r"pointerInput\s*\(\s*Unit\s*\)", "letter column pointer input")
# 3c-2a-4. The letter column is an overlay of the dialog's outer Box, pinned to the safe
# area instead of the IME-padded list viewport. When it lived inside the imePadding list
# branch it centred on that viewport's maxHeight, so the open keyboard (~510dp list)
# pushed every letter to the top and closing the keyboard (~743dp) slid the column down
# by ~100dp. The outer Box carries only the background; only the inner content Box keeps
# safeDrawingPadding().imePadding(), and the column is gated exactly like the list branch.
require(
    "RecipientPickerUi",
    picker_text,
    r"Box\s*\(\s*Modifier\s*\.\s*fillMaxSize\s*\(\s*\)\s*\.\s*background\s*\(\s*colors\s*\.\s*background\s*\)\s*\)\s*\{\s*Box\s*\(\s*Modifier\s*\.\s*fillMaxSize\s*\(\s*\)\s*\.\s*safeDrawingPadding\s*\(\s*\)\s*\.\s*imePadding\s*\(\s*\)\s*\)\s*\{",
    "outer background Box wrapping the inner safeDrawing+imePadding content Box",
)
require(
    "RecipientPickerUi",
    picker_text,
    r"val\s+showLetterIndex\s*=\s*!\s*loading\s*&&\s*loadError\s*\.\s*isBlank\s*\(\s*\)\s*&&\s*people\s*\.\s*isNotEmpty\s*\(\s*\)\s*&&\s*pinyinReady\s*&&\s*!\s*visibleModel\s*\.\s*isEmpty",
    "letter column gated exactly like the list branch",
)
require(
    "RecipientPickerUi",
    picker_text,
    r"if\s*\(\s*showLetterIndex\s*\)\s*\{\s*RecipientPickerLetterIndex\s*\(",
    "letter column drawn as the outer overlay",
)
require(
    "RecipientPickerUi",
    picker_text,
    r"RecipientPickerLetterIndex\s*\([^)]*modifier\s*=\s*Modifier\s*\.\s*align\s*\(\s*Alignment\s*\.\s*CenterEnd\s*\)\s*\.\s*safeDrawingPadding\s*\(\s*\)\s*\.\s*padding\s*\(\s*end\s*=\s*2\s*\.\s*dp\s*\)",
    "letter column pinned to the safe area instead of the IME-padded list",
)
forbid(
    "RecipientPickerUi",
    picker_text,
    r"RecipientPickerLetterIndex\s*\([^)]*modifier\s*=\s*Modifier\s*\.\s*align\s*\(\s*Alignment\s*\.\s*CenterEnd\s*\)\s*\.\s*padding\s*\(\s*end\s*=\s*2\s*\.\s*dp\s*\)",
    "letter column pinned to the IME-padded list viewport (old align(CenterEnd).padding(end = 2.dp) call)",
)
picker_list_branch, _ = block_after_marker(
    "RecipientPickerUi", picker_text, picker_text,
    r"else\s*->", "picker list branch",
)
forbid(
    "RecipientPickerUi list branch",
    norm(picker_list_branch),
    r"RecipientPickerLetterIndex",
    "letter column rendered inside the IME-padded list branch",
)
require("RecipientPickerUi", picker_text, r"awaitEachGesture\s*\{", "press-and-drag gesture loop")
require("RecipientPickerUi", picker_text, r"awaitFirstDown\s*\(\s*requireUnconsumed\s*=\s*false\s*\)", "press reacts immediately")
require("RecipientPickerUi", picker_text, r"awaitPointerEvent\s*\(\s*\)", "drag keeps tracking the finger")
require("RecipientPickerUi", picker_text, r"activeLetter", "active letter state")
require("RecipientPickerUi", picker_text, r"shadow\s*\(\s*6\s*\.\s*dp\s*,\s*CircleShape\s*\)", "bubble shadow")
require("RecipientPickerUi", picker_text, r"clip\s*\(\s*CircleShape\s*\)", "round bubble")
require("RecipientPickerUi", picker_text, r"T\s*\(\s*current\s*,\s*30\s*,\s*true\s*,\s*colors\s*\.\s*onSurface", "30sp bubble letter")
require("RecipientPickerUi", picker_text, r"offset\s*\(\s*x\s*=\s*\(\s*-\s*70\s*\)\s*\.\s*dp\s*,\s*y\s*=\s*bubbleTop\s*\)", "bubble left of the column, aligned to the active letter")
require("RecipientPickerUi", picker_text, r"selected\s*=\s*toggleRecipientPickerSelection\s*\(\s*activeSelected\s*,\s*entry\s*\.\s*key\s*,\s*selectable\s*\)", "multi-select toggle")
require("RecipientPickerUi", picker_text, r"onConfirm\s*\(\s*chosen\s*\)", "confirm chosen")
forbid("RecipientPickerUi", picker_text, r"\b(?:SenderChoice|pendingCompose|closeOrigin)\b", "removed sender choice dependency")

# 3c-2a-2. Confirm moved to the title row: the bottom 取消/添加 action row is gone, the
# count button sits top-right like the 编辑 button on the contact detail page, and it
# stays inert (no confirm call) until at least one row is picked.
forbid("RecipientPickerUi", picker_text, r'Action\s*\(\s*"取消"', "bottom cancel action")
forbid("RecipientPickerUi", picker_text, r"Arrangement\s*\.\s*End", "right-aligned bottom action row")
forbid("RecipientPickerUi", picker_text, r"Spacer\s*\(\s*Modifier\s*\.\s*width\s*\(\s*8\s*\.\s*dp\s*\)\s*\)", "8dp gap between cancel and confirm")
forbid("RecipientPickerUi", picker_text, r'Action\s*\(\s*"添加', "legacy Action confirm button")
require("RecipientPickerUi", picker_text, r"val\s+canAdd\s*=\s*enabled\s*&&\s*chosen\s*\.\s*isNotEmpty\s*\(\s*\)", "confirm only when something is picked")
require("RecipientPickerUi", picker_text, r'T\s*\(\s*"添加（\$\{\s*chosen\s*\.\s*size\s*\}\s*）"\s*,\s*15\s*,\s*true\s*,', "top-right confirm label with count")
require("RecipientPickerUi", picker_text, r'semantics\s*\{\s*contentDescription\s*=\s*"添加（\$\{\s*chosen\s*\.\s*size\s*\}\s*）"\s*\}', "confirm button semantics")
require("RecipientPickerUi", picker_text, r"clickable\s*\(\s*enabled\s*=\s*canAdd\s*,\s*role\s*=\s*Role\s*\.\s*Button\s*\)", "confirm button clickable role")
require("RecipientPickerUi", picker_text, r"if\s*\(\s*canAdd\s*\)\s*onConfirm\s*\(\s*chosen\s*\)", "guarded confirm call")
require("RecipientPickerUi", picker_text, r"heightIn\s*\(\s*min\s*=\s*48\s*\.\s*dp\s*\)\s*\.\s*clip\s*\(\s*RoundedCornerShape\s*\(\s*12\s*\.\s*dp\s*\)\s*\)", "48dp confirm hit area with 12dp radius")
require("RecipientPickerUi", picker_text, r"colors\s*\.\s*accentOnSurface\s*\.\s*copy\s*\(\s*alpha\s*=\s*\.\s*38f\s*\)", "disabled confirm alpha")

# 3c-2a-3. Crash guards for the picker list: a duplicate address (same contact twice or
# two contacts sharing a mailbox) used to reuse a LazyColumn key and throw
# "Key ... was already used". The model dedupes by normalized address and the item key
# carries the group letter plus the row index so it can never collide.
require("Outbox", norm(outbox_pair[0]), r"val\s+seenKeys\s*=\s*HashSet\s*<\s*String\s*>\s*\(\s*\)", "picker address dedupe set")
require("Outbox", norm(outbox_pair[0]), r"if\s*\(\s*key\s*\.\s*isEmpty\s*\(\s*\)\s*\|\|\s*!\s*seenKeys\s*\.\s*add\s*\(\s*key\s*\)\s*\)\s*continue", "duplicate picker address skipped")
require(
    "RecipientPickerUi",
    picker_text,
    r'key\s*=\s*\{\s*index\s*->\s*"\$\{\s*group\s*\.\s*letter\s*\}\s*:\s*\$index\s*:\s*\$\{\s*group\s*\.\s*entries\s*\[\s*index\s*\]\s*\.\s*key\s*\}\s*"\s*\}',
    "picker item key scoped by letter and index",
)
forbid("RecipientPickerUi", picker_text, r"key\s*=\s*\{\s*index\s*->\s*group\s*\.\s*entries\s*\[\s*index\s*\]\s*\.\s*key\s*\}", "address-only picker item key")

# 3c-2b. Picker rows: avatar, name/email column, then the multi-select checkbox on the
# right. The old 默认/通知 text tags are gone so the row reads like a plain contact list.
picker_row_no, _ = extract_fun("RecipientPickerUi", picker_pair, "RecipientPickerRow")
picker_row = norm(picker_row_no)
forbid("RecipientPickerRow", picker_row, r'T\s*\(\s*"默认"', "默认 tag")
forbid("RecipientPickerRow", picker_row, r'T\s*\(\s*"通知"', "通知 tag")
forbid("RecipientPickerRow", picker_row, r"\bentry\s*\.\s*(?:primary|notification)\b", "默认/通知 flag display")
require("RecipientPickerRow", picker_row, r"ContactAvatar\s*\(\s*entry\s*\.\s*name\s*,\s*entry\s*\.\s*address\s*,\s*sizeDp\s*=\s*36\s*\)", "36dp contact avatar")
require("RecipientPickerRow", picker_row, r"VipCrown\s*\(", "VIP crown kept")
require("RecipientPickerRow", picker_row, r'T\s*\(\s*"已添加"', "added tag kept")
require("RecipientPickerRow", picker_row, r"clickable\s*\(\s*enabled\s*=\s*selectable\s*,\s*role\s*=\s*Role\s*\.\s*Button\s*,\s*onClick\s*=\s*onToggle\s*\)", "whole-row toggle")
picker_avatar = re.search(r"ContactAvatar\s*\(", picker_row)
picker_column = re.search(r"Column\s*\(\s*Modifier\s*\.\s*weight\s*\(\s*1f\s*\)\s*\)", picker_row)
picker_checkbox = re.search(
    r"Checkbox\s*\(\s*checked\s*=\s*checked\s*,\s*enabled\s*=\s*selectable\s*\)", picker_row
)
if not picker_avatar or not picker_column or not picker_checkbox:
    fail("RecipientPickerRow must contain avatar, weighted text column and checkbox")
if not picker_avatar.start() < picker_column.start() < picker_checkbox.start():
    fail("RecipientPickerRow must order avatar, name/email column, then checkbox on the right")
require(
    "RecipientPickerRow",
    picker_row,
    r"Checkbox\s*\(\s*checked\s*=\s*checked\s*,\s*enabled\s*=\s*selectable\s*\)\s*\}\s*\}\s*$",
    "checkbox as the trailing row child",
)

# 3c-2c. Compact picker search bar replaces the labeled MailForm/Field block.
forbid("RecipientPickerUi", picker_text, r'Field\s*\(\s*"搜索姓名', "legacy labeled search field")
forbid("RecipientPickerUi", picker_text, r"MailForm\s*\{", "legacy MailForm search block")
require("RecipientPickerUi", picker_text, r"RecipientPickerSearchBar\s*\(\s*query\s*\)", "compact search bar call")
require("RecipientPickerUi", picker_text, r"private\s+val\s+recipientSearchIcon\s*:\s*ImageVector", "magnifier glyph")
require("RecipientPickerUi", picker_text, r"recipientSearchIcon", "magnifier glyph used")
require("RecipientPickerUi", picker_text, r"BasicTextField\s*\(", "borderless search input")
require("RecipientPickerUi", picker_text, r"heightIn\s*\(\s*min\s*=\s*42\s*\.\s*dp\s*\)", "42dp search field height")
require("RecipientPickerUi", picker_text, r"clip\s*\(\s*RoundedCornerShape\s*\(\s*12\s*\.\s*dp\s*\)\s*\)", "12dp search field radius")
require("RecipientPickerUi", picker_text, r'"搜索联系人"', "search field label")
require("RecipientPickerUi", picker_text, r'"清空搜索"', "clear-search button")
require("RecipientPickerUi", picker_text, r'"搜索姓名 / 邮箱 / 公司 / 备注 / 拼音"', "search placeholder")

# 3c-2d. Full A-Z (+ #) letter index helpers live in Outbox.kt as pure functions.
outbox_text = norm(outbox_pair[0])
require(
    "Outbox",
    outbox_text,
    r"internal\s+val\s+recipientPickerIndexLetters\s*:\s*List<String>",
    "A-Z letter index list",
)
require(
    "Outbox",
    outbox_text,
    r"\(\s*'A'\s*\.\.\s*'Z'\s*\)\s*\.\s*map\s*\{\s*it\s*\.\s*toString\s*\(\s*\)\s*\}\s*\+\s*\"#\"",
    "A-Z letters plus #",
)
require(
    "Outbox",
    outbox_text,
    r"internal\s+fun\s+recipientPickerLetterAnchor\s*\(\s*letter\s*:\s*String\s*,\s*model\s*:\s*RecipientPickerModel\s*\)\s*:\s*Int\?",
    "letter anchor lookup",
)
require(
    "Outbox",
    outbox_text,
    r"model\s*\.\s*anchors\s*\.\s*firstOrNull\s*\{\s*it\s*\.\s*first\s*==\s*letter\s*\}\s*\?\s*\.\s*second",
    "anchor lookup by letter",
)

account_text = norm(account_pair[0])
account_input_no, _ = extract_fun("AccountUi", account_pair, "AccountEmailInput")
account_input = norm(account_input_no)
require("AccountEmailInput", account_input, r"\bBasicTextField\s*\(", "borderless BasicTextField")
require("AccountEmailInput", account_input, r"heightIn\s*\(\s*min\s*=\s*44\s*\.\s*dp\s*\)", "44dp min height")
forbid("AccountEmailInput", account_input, r"\b(?:UnderlinedTextField|OutlinedTextField|placeholder|label)\b", "label/underline/placeholder in email input")
forbid("AccountEmailInput", account_input, r"\bborder\s*\(", "underline border")
require("AccountSetup", account_text, r"AccountEmailInput\s*\(\s*address\s*,\s*!\s*busy\s*\)", "add-mailbox uses borderless input")
forbid("AccountUi", account_text, r'Field\s*\(\s*"邮箱地址"\s*,\s*address', "legacy labeled add-mailbox field")
require("AccountUi", account_text, r'"添加邮箱"', "add mailbox entry")

# 3c-3. Save draft dialog: 不保存 keeps the red label but shares the same white
# surface as 保存/取消, so it goes through neutralAction (destructiveAction) instead
# of a hand-rolled grey secondaryColors row.
draft_dialog_no, _ = extract_fun("ComposeMail", compose_pair, "SaveDraftDialog")
draft_dialog = norm(draft_dialog_no)
require("ComposeMail SaveDraftDialog", draft_dialog, r'neutralAction\s*=\s*CouiDialogAction\s*\(\s*text\s*=\s*"不保存"\s*,\s*onClick\s*=\s*onDiscard\s*\)', "red 不保存 on the shared dialog surface")
require("ComposeMail SaveDraftDialog", draft_dialog, r'confirmAction\s*=\s*CouiDialogAction\s*\(\s*text\s*=\s*"保存"\s*,\s*onClick\s*=\s*onSave\s*\)', "保存 confirm action")
require("ComposeMail SaveDraftDialog", draft_dialog, r'dismissAction\s*=\s*CouiDialogAction\s*\(\s*text\s*=\s*"取消"\s*,\s*onClick\s*=\s*onDismiss\s*\)', "取消 dismiss action")
forbid("ComposeMail SaveDraftDialog", draft_dialog, r"CouiButtonDefaults\s*\.\s*secondaryColors", "grey secondary button colors")
forbid("ComposeMail SaveDraftDialog", draft_dialog, r"colors\s*=\s*danger", "per-action danger colors")
forbid("ComposeMail SaveDraftDialog", draft_dialog, r"actionRows\s*=", "manual actionRows layout")

# 3d. Mail lists disable overscroll while keeping older pull and refresh.
lazy_count = len(re.findall(r"\bLazyColumn\s*\(", main_pair[0]))
if lazy_count != 2:
    fail("MainActivity expected exactly two LazyColumn lists, got " + str(lazy_count))
overscroll_count = len(re.findall(r"\boverscrollEffect\s*=\s*null\b", main_pair[0]))
if overscroll_count != 2:
    fail("MainActivity expected overscrollEffect = null on both LazyColumns, got " + str(overscroll_count))
for token in ("olderPullPointerInput", "olderPullAccessibility", "OlderPullFooter", "OlderPullController", "PullToRefreshBox", "InboxRefresh", "olderConnection", "refreshGate"):
    require("MainActivity", main_text, r"\b" + token + r"\b", "older pull/refresh " + token)

# 3e. Domain notification rules: custom domains auto-notice, personal providers conservative, manual wins.
notice_rules = norm(notice_rules_pair[0])
require("NotificationRules", notice_rules, r"fun\s+isPersonalEmailDomain\s*\(", "personal provider classifier")
require("NotificationRules", notice_rules, r"if\s*\(\s*isCustomDomainKey\s*\(\s*sender\s*\.\s*key\s*\)\s*\)\s*\{.*?reasons\s*\.\s*add\s*\(\s*\"custom_domain\"\s*\).*?return\s+NoticeAssessment\s*\(\s*true\s*,\s*0\s*,\s*reasons\s*\)", "custom domain immediate auto notice")
require("NotificationRules", notice_rules, r"manual\s*\[\s*key\s*\]\?\s*\.\s*let\s*\{[^{}]*return\s+if\s*\(\s*value\s*\)\s*NoticeMode\s*\.\s*MANUAL_NOTICE\s+else\s+NoticeMode\s*\.\s*MANUAL_NORMAL", "manual override priority")
require("NotificationRules", notice_rules, r"NOTICE_SCORE_THRESHOLD", "personal provider threshold retained")
require("NotificationRules", notice_rules, r"coreNoticeLocalParts", "core noreply evidence retained")

# 4. Pure email-row rules and their test coverage.
rules = norm(rules_pair[0])
for fn in (
    "contactEmailAddressesForSave",
    "contactEmailDefaultIndex",
    "removeContactEmail",
    "makeContactEmailDefault",
    "contactEmailDrafts",
):
    require("ContactEditRules", rules, r"\bfun\s+" + re.escape(fn) + r"\s*\(", fn)
test_main_no, _ = extract_fun("ContactsCheck", contacts_check_pair, "main")
test_main = norm(test_main_no)
require("ContactsCheck", test_main, r"\bcontactEmailDrafts\s*\(", "draft-rule tests")
require("ContactsCheck", test_main, r"\bremoveContactEmail\s*\(", "one-row removal tests")
require("ContactsCheck", test_main, r"\bremoveById\s*\(", "draft-row removal tests")
require(
    "ContactsCheck",
    test_main,
    r"removeContactEmail\s*\(\s*singleAddress\s*,\s*0\s*\)\s*==\s*singleAddress",
    "single non-blank row non-removable assertion",
)
require(
    "ContactsCheck",
    test_main,
    r"removeContactEmail\s*\(\s*singleBlank\s*,\s*0\s*\)\s*==\s*singleBlank",
    "single blank row non-removable assertion",
)
require(
    "ContactsCheck",
    test_main,
    r"removeContactEmail\s*\(\s*listOf\s*\([^)]*\)\s*,\s*0\s*\)\s*==\s*listOf\s*\(",
    "default row removable assertion",
)
require(
    "ContactsCheck",
    test_main,
    r"removeContactEmail\s*\(\s*defaultFirst\s*,\s*0\s*\)",
    "default-first removal call",
)
require(
    "ContactsCheck",
    test_main,
    r"editedDrafts\s*\.\s*removeById\s*\(\s*editedDrafts\s*\.\s*items\s*\[\s*0\s*\]\s*\.\s*id\s*\)\s*\.\s*values\s*==\s*listOf\s*\(",
    "default draft row removable assertion",
)
require(
    "ContactsCheck",
    test_main,
    r"draftsOneBlank\s*\.\s*removeById\s*\([^)]*\)\s*==\s*draftsOneBlank",
    "single draft row non-removable assertion",
)

print(
    "Contact polish check OK: detail lightweight actions/copy toast; "
    "notice card = 20sp title + full-radius 自动识别/手动设置 pill + inset dividers + "
    "设为普通地址/设为通知号/恢复自动识别 rows with chevron/restore icon, .38f disabled alpha, "
    "no legacy 标记为通知号/当前识别类型 labels; "
    "no saving status and retained errors/save state; compact placeholder-free BasicTextField fields, "
    "默认邮箱 label and deletable default email rows, multiline note, fixed save button; pure email-rule tests referenced; "
    "home recent->VIP->all, collapsible full recent, no secondary dialog, notification arrow guards OK; "
    "direct compose sender without choice dialog or inline suggestions, focused address-book picker, "
    "tall 15.0x18.8 address-book glyph hugging the 16dp underline end, "
    "recipient chips inline in the recipient input row, "
    "picker rows put the checkbox on the right with no 默认/通知 tags and a compact search field; "
    "picker confirm sits top-right in the title row (no bottom 取消/添加 row) and duplicate "
    "addresses are deduped so LazyColumn keys cannot collide, plus the empty-flow capacity guard; "
    "full A-Z+# letter index with drag scrubbing and floating letter bubble; "
    "non-negative letter column padding; "
    "letter index pinned to the safe area outside imePadding; "
    "save draft dialog buttons share one white surface with red discard label; "
    "borderless 44dp add-mailbox input, both mail LazyColumns overscrollEffect=null with older-pull/refresh, "
    "domain notice rules and crash-guard fallbacks OK; "
    "contact prewarm + conditional end spacer + persisted recent fold + crash-last.txt dump; "
)
PY
