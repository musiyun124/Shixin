#!/usr/bin/env bash
# Static guard for reader translation: 3-mode switch, original mode restoration, 2s completion hide.
# Pure Kotlin behavior is covered by existing checks; this guards Compose wiring in MainActivity.
# Uses ripgrep only; no build, no compiler, no network.
# Usage: ReaderTranslationCheck.sh [source-root]
set -euo pipefail
root=${1:-"$(cd "$(dirname "$0")/../../.." && pwd)"}
[ -d "$root" ] || { echo "Reader translation check FAILED: missing root $root" >&2; exit 1; }
root=$(cd "$root" && pwd)
d="$root/app/src/main/kotlin/app/shixin/mail"
fail() { echo "Reader translation check FAILED: $*" >&2; exit 1; }
require_pattern() { # file label pattern
    rg -q -N -- "$3" "$d/$1" || fail "$1 ($2) missing: $3"
}
forbid_pattern() { # file label pattern
    if rg -q -N -- "$3" "$d/$1"; then fail "$1 ($2) forbidden: $3"; fi
}
require_count() { # file label pattern expected
    local n
    n=$(rg -o -N -- "$3" "$d/$1" | wc -l | tr -d ' ')
    [ "$n" = "$4" ] || fail "$1 ($2) expected $4 occurrence(s) of $3, found $n"
}

# 1. Both engines expose freshSuccess; only real newly-completed runs set it true.
require_pattern GoogleTranslationUi.kt "Google freshSuccess" 'var freshSuccess by mutableStateOf\(false\)'
require_pattern AiTranslationUi.kt "AI freshSuccess" 'var freshSuccess by mutableStateOf\(false\)'
require_pattern GoogleTranslationUi.kt "Google fresh only when not cached" 'state\.freshSuccess = !initialComplete && outcome\.complete && outcome\.total > 0 && outcome\.failure == null'
require_pattern AiTranslationUi.kt "AI fresh only when streamed" 'state\.freshSuccess = sawStreamingProgress'
forbid_pattern AiTranslationUi.kt "AI skipped never fresh" 'state\.freshSuccess = true'

# 2. Completion bar: COMPLETE hidden by default, only freshSuccess holds it for 2000ms.
require_pattern MainActivity.kt "delay import" '^import kotlinx\.coroutines\.delay'
require_pattern MainActivity.kt "fresh success from active engine" 'val freshTranslationSuccess=\(aiActive && aiState\.freshSuccess\) \|\| \(googleActive && googleState\.freshSuccess\)'
require_pattern MainActivity.kt "expiry state keyed by engine states" 'var successExpired by remember\(googleState,aiState,freshTranslationSuccess\)\{mutableStateOf\(false\)\}'
require_pattern MainActivity.kt "2000ms hide effect" 'LaunchedEffect\(googleState,aiState,freshTranslationSuccess\)\{'
require_pattern MainActivity.kt "2000ms delay body" 'if\(freshTranslationSuccess\)\{ delay\(2000L\); successExpired=true \}'
require_pattern MainActivity.kt "phase based visibility" 'val googleBarVisible=pageStatusActive && liveGoogleStatus!=null &&'
require_pattern MainActivity.kt "COMPLETE requires fresh and not expired" '\(liveGoogleStatus\.phase!=GoogleStatusPhase\.COMPLETE \|\| \(freshTranslationSuccess && !successExpired\)\)'
forbid_pattern MainActivity.kt "no stale fresh hold" 'freshCompletionHolding'
forbid_pattern MainActivity.kt "no stale dismissed key list" 'freshStatusDismissedKeys'

# 3. Status actions: COMPLETE is a no-op, SKIPPED closes, failure/retry preserved.
require_pattern MainActivity.kt "COMPLETE no-op" 'GoogleStatusPhase\.COMPLETE->Unit'
require_pattern MainActivity.kt "SKIPPED closes via onOriginal" 'GoogleStatusPhase\.SKIPPED->\(if\(aiActive\)aiState\.onOriginal else googleState\.onOriginal\)\?\.invoke\(\)'
require_pattern MainActivity.kt "failed/retry preserved" 'GoogleStatusPhase\.FAILED,GoogleStatusPhase\.PAUSED->\(if\(aiActive\)aiState\.onRetry else googleState\.onRetry\)\?\.invoke\(\)'

# 4. Wrapper Column is conditional so untranslated mail has no extra spacedBy(10.dp) gap.
require_pattern MainActivity.kt "conditional wrapper" 'if\(pageStatusActive \|\| biSwitchAvailable\)\{'
require_pattern MainActivity.kt "status animation kept composed" 'AnimatedVisibility\('
require_pattern MainActivity.kt "segments original/translated/bilingual" 'MailSegments\(listOf\("原文","译文","双语"\),readerSegmentSelected\)'
require_pattern MainActivity.kt "segments gated by eligibility" 'if\(biSwitchAvailable\)\{'
forbid_pattern MainActivity.kt "old 2-segment labels removed" 'MailSegments\(listOf\("仅译文","双语对照"\)'

# 5. Inspect the real MailSegments callback and surrounding effect ranges (no fragile single-line regex).
python3 - "$d/MainActivity.kt" <<'PY'
import sys
from pathlib import Path
p = Path(sys.argv[1])
s = p.read_text(encoding='utf-8')
def slice_block(src, start):
    i = src.index('{', start)
    depth = 0
    for j in range(i, len(src)):
        if src[j] == '{': depth += 1
        elif src[j] == '}':
            depth -= 1
            if depth == 0: return src[i:j+1]
    raise SystemExit('unclosed block')
call = s.index('MailSegments(listOf("原文","译文","双语")')
cb = slice_block(s, s.index(')', call))  # lambda body after the call's closing paren
# The callback may only toggle local display keys and the persisted bilingual preference.
for bad in ('translatingIds', 'googleState', 'aiState', 'onOriginal', 'onCancel', 'onRetry', 'requested', 'attempt', 'vault', 'ReaderTranslation(', 'scope.launch'):
    if bad in cb: raise SystemExit(f'MailSegments callback must not contain {bad}')
for good in ('readerOriginalModeKeys', 'readerBilingualMode', 'readerPrefs.edit()'):
    if good not in cb: raise SystemExit(f'MailSegments callback missing {good}')
# The original/translated toggle must not re-run the request or change engine active flags.
for bad in ('pageOriginalMode', 'readerOriginalModeKeys'):
    if f'LaunchedEffect' in s and any(f'LaunchedEffect({x}' in s for x in ('pageOriginalMode', 'readerOriginalModeKeys')):
        raise SystemExit('display mode must not key LaunchedEffect')
# No empty placeholder Box/Spacer when the status bar is hidden: spacing only inside AnimatedVisibility.
if 'Spacer(Modifier.height(10.dp))' not in s:
    raise SystemExit('missing inner animated spacer')
# Wrapper condition must be exactly pageStatusActive || biSwitchAvailable.
if 'if(pageStatusActive || biSwitchAvailable){' not in s:
    raise SystemExit('missing conditional wrapper')
PY

# 6. Original mode restores rich source for both engines; title and plain text use mail source.
require_pattern MainActivity.kt "original hides translated engine flags" 'val googleTranslated=googleActive && !pageOriginalMode'
require_pattern MainActivity.kt "original hides translated engine flags ai" 'val aiTranslated=aiActive && !pageOriginalMode'
require_pattern MainActivity.kt "rich original bypasses AI plain mode" 'val aiPlainMode=aiTranslated && aiState\.plan!=null && !aiState\.plan!!\.rich'
require_pattern MainActivity.kt "title restores original" 'if\(googleTranslated\)googleDisplaySubject\(mail\.title,googleState\.plan,googleState\.result\) else mail\.title'
require_pattern MainActivity.kt "HtmlReader google plan gated by translated" 'if\(googleTranslated\)googleState\.plan else null'
require_pattern MainActivity.kt "HtmlReader google result gated by translated" 'if\(googleTranslated\)googleState\.result else null'
require_pattern MainActivity.kt "HtmlReader ai plan gated by translated" 'aiPlan=if\(aiTranslated\)aiState\.plan else null'
require_pattern MainActivity.kt "HtmlReader ai values gated by translated" 'aiValues=if\(aiTranslated\)aiState\.values else null'
require_pattern MainActivity.kt "plain google restores original" 'googleTranslated->googleDisplayPlain\(mail\.body,googleState\.plan,googleState\.result\)'
require_pattern MainActivity.kt "plain ai restores original" 'aiTranslated->aiDisplayPlain\(mail\.body,aiState\.plan,aiState\.values\)'
require_pattern MainActivity.kt "plain fallback uses mail body" 'else->mail\.body'

# 7. Export snapshot and single HtmlReader call remain independent and intact.
require_pattern MainActivity.kt "export memory independent" 'exportMemory=ExportTranslationMemory\(engine = readerTranslationEngine \?: "google", aiPlan = aiState\.plan, aiValues = aiState\.values, aiComplete = aiState\.complete, language = translationLanguage\)'
require_count MainActivity.kt "single HtmlReader call" 'HtmlReader\(markup,size,pageAcc\.owner,vault' 1
require_pattern MainActivity.kt "bottom bar complete switches to original" 'translationComplete->if\(currentModeKey !in readerOriginalModeKeys\)readerOriginalModeKeys\.add\(currentModeKey\)'
require_pattern MainActivity.kt "bottom bar completed original switches back" 'translationComplete && currentOriginalMode->readerOriginalModeKeys\.remove\(currentModeKey\)'
require_pattern MainActivity.kt "bar and segments in one column" '// Keep status bar and segment control in one Column'

echo "Reader translation check OK: freshSuccess 2s hide, cache no-op, skipped/failure actions, 3 segments, original restores rich/plain both engines, single HtmlReader and export independent"
