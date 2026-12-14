#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
apk=output/Shixin-debug.apk
bt=.tools/sdk/build-tools/37.0.0
java -jar "$bt/lib/apksigner.jar" verify --verbose "$apk"
unzip -tq "$apk"
unzip -Z1 "$apk" | grep -Fx 'lib/arm64-v8a/libshixin.so'
./aapt2 dump badging "$apk" >output/badging.txt
code=$(sed -n 's/^ *versionCode = \([0-9][0-9]*\)$/\1/p' app/build.gradle.kts)
test -n "$code"
grep -F "package: name='app.shixin.mail' versionCode='$code'" output/badging.txt
grep -F "application-label:'拾信'" output/badging.txt
if grep -q '^application-debuggable' output/badging.txt; then
    echo 'Refusing to publish a debuggable device APK' >&2
    exit 1
fi
sha256sum "$apk" >output/SHA256SUMS
