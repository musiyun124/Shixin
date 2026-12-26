#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
d=app/src/main/kotlin/app/shixin/mail
bash app/src/check/ContactDialogCheck.sh
bash app/src/check/ContactPolishCheck.sh
bash app/src/check/FixRegressionCheck.sh
libs=.tools/gradle-9.6.0/lib
root="$HOME/.gradle/caches/modules-2/files-2.1"
cp=$(find "$libs" -name 'kotlin-stdlib-[0-9]*.jar' | head -1):$(find "$root/com.sun.mail" "$root/org.jsoup/jsoup" -name '*.jar' | paste -sd :)
mkdir -p output
tmp=$(mktemp -d output/checkmail.XXXXXX)
trap 'rm -f -- "$tmp"/{test.jar,libshixin.so,core.o,Models.kt,DraftParts.kt,LocalDraft.kt,ExportRangeDomPure.kt}; rmdir "$tmp"' EXIT
cp="$cp:$libs/gson-2.13.1.jar:$(find "$root/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.9.0" -name "*.jar" | head -1):.tools/sdk/platforms/android-37.1/android.jar"
# Use the production data classes, account hash, draft format and file chunk operations.
# Android's ContentResolver, Keystore/SQLite and networking are deliberately not run here.
{
    echo 'package app.shixin.mail'
    echo 'import java.security.MessageDigest'
    grep '^internal data class Account @JvmOverloads constructor(' "$d/Accounts.kt"
    grep '^internal data class Letter(' "$d/Cache.kt"
    sed -n '/^internal fun fingerprint/,/^internal val Account.owner/p' "$d/LocalVault.kt"
} > "$tmp/Models.kt"
{
    echo 'package app.shixin.mail'
    echo 'import java.util.Base64'
    sed -n '/^private const val BLOCK/,$p' "$d/DraftFiles.kt"
} > "$tmp/DraftParts.kt"
sed '/^internal fun respond(/,$d' "$d/Delivery.kt" > "$tmp/LocalDraft.kt"
# Extract pure-JVM helpers from ExportRangeDom.kt verbatim (excluding WebView overload) so no Android type is compiled.
python3 - "$d/ExportRangeDom.kt" "$tmp/ExportRangeDomPure.kt" <<'PYEOF'
import re, sys
src = open(sys.argv[1], encoding='utf-8').read()
def take(pat):
    m = re.search(pat, src, re.M)
    assert m, 'pure helper not found in ExportRangeDom.kt: ' + pat
    b = src.index('{', m.start())
    depth = 0
    i = b
    while i < len(src):
        if src[i] == '{':
            depth += 1
        elif src[i] == '}':
            depth -= 1
            if depth == 0:
                return src[m.start():i + 1]
        i += 1
    raise AssertionError('unbalanced braces')
parts = [
    take(r'^internal fun parseExportLayoutJson\(\n    jsonText: String,\n    viewWidthPxRaw: Double,'),
    take(r'^internal fun decodeJavascriptResult\('),
    take(r'^internal fun exportCssYForTouch\('),
    take(r'^internal fun exportCssToLocalYPx\('),
]
open(sys.argv[2], 'w', encoding='utf-8').write(
    'package app.shixin.mail\n\nimport org.json.JSONObject\n\n' + '\n\n'.join(parts) + '\n'
)
PYEOF
rustc --crate-type lib -C panic=abort -O --emit=obj core/src/lib.rs -o "$tmp/core.o"
ld.lld -shared -z defs -z max-page-size=16384 -soname libshixin.so "$tmp/core.o" -o "$tmp/libshixin.so"
sources=("$d/MailSync.kt" "$d/MailServiceGeneration.kt" "$d/MailJobWorkers.kt" "$d/MailDataBus.kt" "$d/MailReloadGate.kt" app/src/check/MailSyncCheck.kt app/src/check/MailReloadGateCheck.kt "$d/MailMeta.kt" app/src/check/MailMetaCheck.kt "$d/MailContacts.kt" "$d/ContactHomeRules.kt" app/src/check/ContactHomeCheck.kt "$d/NotificationRules.kt" app/src/check/NotificationCheck.kt "$d/ContactEditRules.kt" app/src/check/ContactsCheck.kt "$d/MailTabs.kt" app/src/check/MailTabsCheck.kt "$d/InboxSelection.kt" app/src/check/SelectionCheck.kt "$d/MovePlan.kt" app/src/check/MoveCheck.kt "$d/MailLayout.kt" "$d/MailImages.kt" "$d/MailBody.kt" "$d/Pictures.kt" app/src/check/MailLayoutCheck.kt
         "$d/RenderCache.kt" app/src/check/RenderCacheCheck.kt
         "$d/InboxText.kt" "$d/InboxRows.kt" app/src/check/InboxRowsCheck.kt "$d/MailAlerts.kt" "$d/PermissionState.kt" "$d/GmailErrors.kt" app/src/check/MailAlertsCheck.kt
         "$d/VerifyCode.kt" app/src/check/VerifyCodeCheck.kt
         "$d/MailConfig.kt" "$d/AccountFlow.kt" app/src/check/AccountFlowCheck.kt "$d/AccountSettingsOptimism.kt" app/src/check/AccountSettingsOptimismCheck.kt "$d/Outbox.kt" "$d/AttachmentData.kt" "$d/GoogleFileData.kt"
         "$tmp/Models.kt" "$tmp/DraftParts.kt" "$tmp/LocalDraft.kt"
         app/src/check/{TestVault,JsonAdapter,FileFlowCheck,OutboxCheck,AttachmentCheck}.kt)
if [[ -e app/src/check/TranslationCheck.kt ]]; then sources+=("$d/TextPlan.kt" app/src/check/TranslationCheck.kt); fi
sources+=("$d/GoogleTextPlan.kt" "$d/GoogleTranslate.kt" "$d/GoogleCacheKey.kt" "$d/GoogleHtmlTranslation.kt" "$d/GoogleIncremental.kt" "$d/GoogleReaderGate.kt" "$d/GoogleStatusBar.kt" "$d/ReaderTransition.kt" "$d/ReaderStyle.kt" app/src/check/GoogleTextPlanCheck.kt app/src/check/GoogleTranslateCheck.kt app/src/check/GoogleCacheKeyCheck.kt app/src/check/GoogleHtmlTranslationCheck.kt app/src/check/GoogleIncrementalCheck.kt app/src/check/GoogleReaderGateCheck.kt app/src/check/GoogleStatusBarCheck.kt app/src/check/ReaderTransitionCheck.kt)
sources+=("$d/AiStream.kt" "$d/AiIncremental.kt" app/src/check/AiStreamCheck.kt app/src/check/AiIncrementalCheck.kt)
sources+=("$d/ExportConfig.kt" "$d/ExportPlan.kt" "$d/ExportHtmlBuilder.kt" "$d/ExportTranslation.kt" app/src/check/ExportCheck.kt)
sources+=("$d/ExportRange.kt" "$d/ExportDocument.kt" "$d/BilingualDocument.kt" "$d/ReaderBilingual.kt" "$d/ExportSheetState.kt" "$d/EmlData.kt" "$d/EmlInfo.kt" "$tmp/ExportRangeDomPure.kt")
sources+=(app/src/check/ExportRangeCheck.kt app/src/check/BilingualCheck.kt app/src/check/EmlCheck.kt)
if [[ -e app/src/check/ExportSheetCheck.kt ]]; then sources+=(app/src/check/ExportSheetCheck.kt); fi
if [[ -e app/src/check/ExportRangeGestureCheck.kt && -e "$d/ExportRangeGestures.kt" ]]; then
    sources+=("$d/ExportRangeGestures.kt" app/src/check/ExportRangeGestureCheck.kt)
fi
java -Xmx420m -cp "$libs/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$tmp/test.jar" "${sources[@]}"
java -cp "$tmp/test.jar:$cp" app.shixin.mail.ContactsCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.ContactHomeCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.NotificationCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.MailSyncCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.MailReloadGateCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.MailMetaCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.MailTabsCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.SelectionCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.MoveCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.MailLayoutCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.InboxRowsCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.MailAlertsCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.VerifyCodeCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.AccountFlowCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.AccountSettingsOptimismCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.OutboxCheckKt
java -Djava.library.path="$tmp" -cp "$tmp/test.jar:$cp" app.shixin.mail.AttachmentCheckKt
java -Djava.library.path="$tmp" -cp "$tmp/test.jar:$cp" app.shixin.mail.FileFlowCheckKt
if [[ -e app/src/check/TranslationCheck.kt ]]; then java -cp "$tmp/test.jar:$cp" app.shixin.mail.TranslationCheckKt; fi

java -cp "$tmp/test.jar:$cp" app.shixin.mail.GoogleTextPlanCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.GoogleTranslateCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.GoogleCacheKeyCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.GoogleHtmlTranslationCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.GoogleIncrementalCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.GoogleReaderGateCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.GoogleStatusBarCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.ReaderTransitionCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.RenderCacheCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.AiStreamCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.AiIncrementalCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.ExportCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.ExportRangeCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.BilingualCheckKt
java -cp "$tmp/test.jar:$cp" app.shixin.mail.EmlCheckKt
if [[ -e app/src/check/ExportSheetCheck.kt ]]; then java -cp "$tmp/test.jar:$cp" app.shixin.mail.ExportSheetCheckKt; fi
if [[ -e app/src/check/ExportRangeGestureCheck.kt && -e "$d/ExportRangeGestures.kt" ]]; then
    java -cp "$tmp/test.jar:$cp" app.shixin.mail.ExportRangeGestureCheckKt
fi
