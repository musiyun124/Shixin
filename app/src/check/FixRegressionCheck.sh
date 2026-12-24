#!/usr/bin/env bash
# Source regression guard for the reliability/cache fixes on top of v0.6.124.
# Pure behavior is covered by InboxRowsCheck (flag merge) and AccountFlowCheck
# (folder feed scope key); this guard covers Android-only call sites that the
# offline Kotlin harness cannot compile.
# Usage: FixRegressionCheck.sh [source-root]
set -euo pipefail
root=${1:-"$(cd "$(dirname "$0")/../../.." && pwd)"}
[ -d "$root" ] || { echo "Fix regression check FAILED: missing root $root" >&2; exit 1; }
root=$(cd "$root" && pwd)
d="$root/app/src/main/kotlin/app/shixin/mail"
fail() { echo "Fix regression check FAILED: $*" >&2; exit 1; }
require_pattern() { # file label pattern
    grep -Eq -- "$3" "$d/$1" || fail "$1 ($2) missing: $3"
}
forbid_pattern() { # file label pattern
    if grep -Eq -- "$3" "$d/$1"; then fail "$1 ($2) forbidden: $3"; fi
}

# 1. New-account setup must roll back a half-created mailbox when validation/receive fails.
require_pattern MainActivity.kt "new-account rollback" 'fun rollbackNew\(\)'
require_pattern MainActivity.kt "new-account rollback" 'runCatching\{db\.wipe\(\)\}'
require_pattern MainActivity.kt "new-account rollback" 'MailRouting\.remove\(checked\.address\)'
rollback_calls=$(grep -o 'rollbackNew()' "$d/MainActivity.kt" | wc -l | tr -d ' ')
[ "$rollback_calls" -ge 3 ] || fail "MainActivity.kt new-account rollback needs definition + both failure paths (found $rollback_calls)"

# 2. Flag persistence must patch flags onto the cached row and never overwrite body/HTML.
require_pattern Cache.kt "single-row lookup" 'fun find\(uid:Long\):Letter\?'
require_pattern MainActivity.kt "flag merge" 'stored\.copy\(slot=x\.slot\)\.withFlagsFrom\(latest\)'
require_pattern MainActivity.kt "single-row rollback" 'cache\.find\(x\.uid\)'
require_pattern BatchServer.kt "flag merge" 'fresh\.withFlagsFrom\(next\)'
require_pattern BatchServer.kt "flag merge" 'cache\.find\(mail\.uid\)'
forbid_pattern MainActivity.kt "no full cache scan on flag sync" 'cache\.saveFor\(identity,latest\)'
forbid_pattern BatchServer.kt "no stale full-row save" 'cache\.save\(checkNotNull\(mail\.afterBatch\(action\)\)\)'

# 3. Candidate account settings must not be published to global MailRouting during testing.
forbid_pattern AccountStore.kt "test isolation" 'val old=MailRouting\.of\(address\)'
forbid_pattern AccountStore.kt "test isolation" 'MailRouting\.put\(address,cfg\)'
require_pattern AccountStore.kt "test isolation" 'withMailStore\(address,password,cfg\)'
require_pattern Qq.kt "explicit config overload" 'withMailStore\(user:String,key:String,explicit:AccountSettings\?,action:'
require_pattern Qq.kt "single-row body load" 'val row=db\.find\(one\)'

# 4. Folder paging state must survive mailbox refreshes.
require_pattern FolderView.kt "stable folder feed" 'remember\(tab,scopeKey,limit\)\{FolderFeed\(\)\}'
forbid_pattern FolderView.kt "stable folder feed" 'remember\(tab,accounts,limit\)\{FolderFeed\(\)\}'

# 5. Render cache must be bounded on disk.
require_pattern LocalVault.kt "bounded render cache" 'fun trimKind\(owner: String, kind: String'
require_pattern Reader.kt "bounded render cache" 'trimKind\(owner,LocalVault\.RENDER'

# 6. Quiet IMAP IDLE must keep the watch heartbeat fresh.
require_pattern MailWatch.kt "idle heartbeat" 'CoroutineScope\(currentCoroutineContext\(\)\)\.launch\(Dispatchers\.Default\)'
require_pattern MailWatch.kt "idle heartbeat" 'heartbeat\.cancel\(\)'

# 7. Notification taps must not discard an open compose page; body pollers stop on leave.
require_pattern MainActivity.kt "deferred notification open" 'if\(stack\.lastOrNull\(\)=="editor"\)return@LaunchedEffect'
require_pattern MainActivity.kt "bounded body poller" 'while \(busy && open == x\.identity\)'

echo "Fix regression check OK: account rollback, flag-only cache writes, isolated config test, stable folder feed, bounded render cache, IDLE heartbeat and compose guards present"
