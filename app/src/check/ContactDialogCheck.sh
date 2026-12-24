#!/usr/bin/env bash
# Source regression guard for the v0.6.119 contact-dialog back-button fix.
# Boundary: the 3 contact dialog pages use StandaloneRoundBack, which has no
# COUI top-bar dependency; real RoundBack keeps its COUI branch + fallback.
# Usage: ContactDialogCheck.sh [source-root]
set -euo pipefail
root=${1:-"$(cd "$(dirname "$0")/../../.." && pwd)"}
[ -d "$root" ] || { echo "Contact dialog check FAILED: missing root $root" >&2; exit 1; }
root=$(cd "$root" && pwd)
d="$root/app/src/main/kotlin/app/shixin/mail"
settings="$d/SettingsControls.kt"; detail="$d/ContactDetailUi.kt"; edit="$d/ContactEditUi.kt"
for f in "$settings" "$detail" "$edit"; do
    [ -f "$f" ] || { echo "Contact dialog check FAILED: missing $f" >&2; exit 1; }
done
fail() { echo "Contact dialog check FAILED: $*" >&2; exit 1; }

# Print whitespace-normalized function declaration and balanced body.
extract_fun() {
    awk -v fn="$2" '
        !inside && $0 ~ ("(^|[[:space:]])fun[[:space:]]+" fn "[[:space:]]*[(]") { inside = 1 }
        inside {
            line = $0
            sub(/\/\/.*/, "", line)
            gsub(/"[^"]*"/, "\"\"", line)
            opens = gsub(/\{/, "{", line); closes = gsub(/\}/, "}", line)
            depth += opens - closes
            if (opens > 0) seen = 1
            printf "%s ", $0
            if (seen && depth <= 0) exit
        }
    ' "$1" | tr -s '[:space:]' ' '
}
require() {
    printf '%s' "$2" | grep -Eq -- "$3" || fail "$1 missing: $3"
}
forbid() {
    printf '%s' "$2" | grep -Eq -- "$3" && fail "$1 forbidden: $3"
    return 0
}
call() { printf '(^|[^A-Za-z0-9_])%s[[:space:]]*[({]' "$1"; }
topbar='(^|[^A-Za-z0-9_])(TopAppBarButton|RoundBack|TopIconAction)([^A-Za-z0-9_]|$)'

standalone=$(extract_fun "$settings" StandaloneRoundBack)
[ -n "$standalone" ] || fail "StandaloneRoundBack definition not found"
forbid "StandaloneRoundBack" "$standalone" "$topbar"

roundback=$(extract_fun "$settings" RoundBack)
[ -n "$roundback" ] || fail "RoundBack definition not found"
require "RoundBack COUI branch" "$roundback" "$(call TopAppBarButton)"
require "RoundBack fallback" "$roundback" "$(call StandaloneRoundBack)"

for entry in "ContactDetailPage:$detail" "ContactPickerPage:$detail" "ContactEditPage:$edit"; do
    fn=${entry%%:*} file=${entry#*:}
    body=$(extract_fun "$file" "$fn")
    [ -n "$body" ] || fail "$fn definition not found in $file"
    require "$fn" "$body" "$(call StandaloneRoundBack)"
    forbid "$fn" "$body" "$topbar"
done

echo "Contact dialog check OK: 3 contact dialog pages use StandaloneRoundBack; real RoundBack keeps COUI TopAppBarButton branch with standalone fallback"
