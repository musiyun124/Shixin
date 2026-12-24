#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
d=app/src/main/kotlin/app/shixin/mail
libs=.tools/gradle-9.6.0/lib
root="$HOME/.gradle/caches/modules-2/files-2.1"
mkdir -p output/round3
tmp=$(mktemp -d output/round3/synccheck.XXXXXX)
trap 'rm -rf -- "$tmp"' EXIT
stdlib=$(find "$libs" -name 'kotlin-stdlib-[0-9]*.jar' | head -1)
gson=$(find "$libs" -name 'gson-*.jar' | head -1)
coroutines=$(find "$root/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.9.0" -name '*.jar' | head -1)
mailjar=$(find "$root/com.sun.mail" -name '*.jar' | paste -sd :)
jsoup=$(find "$root/org.jsoup/jsoup" -name '*.jar' | paste -sd :)
cp="$stdlib:$gson:$coroutines:$mailjar:$jsoup"

cat > "$tmp/AndroidStubs.kt" <<'EOF'
package android.content

open class Context {
    open val applicationContext: Context get() = this
    open fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        throw UnsupportedOperationException("stub context")
    companion object {
        const val MODE_PRIVATE = 0
    }
}

interface SharedPreferences {
    val all: Map<String, *>
    fun getString(key: String, defValue: String?): String?
    fun getLong(key: String, defValue: Long): Long
    fun edit(): Editor
    interface Editor {
        fun putString(key: String, value: String): Editor
        fun putLong(key: String, value: Long): Editor
        fun remove(key: String): Editor
        fun commit(): Boolean
        fun apply()
    }
}
EOF

cat > "$tmp/AndroidKeyStubs.kt" <<'EOF'
package android.security.keystore

class KeyPermanentlyInvalidatedException : java.security.GeneralSecurityException()
EOF

{
    echo 'package app.shixin.mail'
    echo 'import java.security.MessageDigest'
    sed -n '/^internal fun fingerprint/,/^}/p' "$d/LocalVault.kt"
} > "$tmp/Fingerprint.kt"

sources=(
    "$d/MailQueue.kt"
    "$d/MailSyncState.kt"
    "$d/MailAlerts.kt"
    "$d/InboxText.kt"
    app/src/check/JsonAdapter.kt
    app/src/check/QueueTestSupport.kt
    app/src/check/MailQueueStoreCheck.kt
    "$tmp/AndroidStubs.kt"
    "$tmp/AndroidKeyStubs.kt"
    "$tmp/Fingerprint.kt"
)

java -Xmx420m -cp "$libs/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -classpath "$cp" -d "$tmp/test.jar" "${sources[@]}"
java -cp "$tmp/test.jar:$cp" app.shixin.mail.MailQueueStoreCheckKt
