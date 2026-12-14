#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
v=$(sed -n 's/^ *versionName = "\([a-zA-Z0-9.-]*\)"/\1/p' app/build.gradle.kts)
test -n "$v"
old=$(cat .last-release)
./build.sh 2>&1 | tee output/current.log
./verify.sh
cert(){ java -jar .tools/sdk/build-tools/37.0.0/lib/apksigner.jar verify --print-certs "$1" | grep 'certificate SHA-256 digest'; }
ref=$(cert "$old"); test -n "$ref"; test "$ref" = "$(cert output/Shixin-debug.apk)"
new="../Shixin-$v"
[[ ! -L backups ]] && mkdir -p backups || exit 1
grep -Fq "package: name='app.shixin.mail'" output/badging.txt
grep -Fq "versionName='$v'" output/badging.txt
stage=$(mktemp -d backups/.release.XXXXXX)
trap 'rm -f -- "$stage/src.tar.gz" "$stage/app.apk" "$stage/last"; rmdir "$stage"' EXIT
tar czf "$stage/src.tar.gz" --exclude=jniLibs app/src app/build.gradle.kts core/src settings.gradle.kts gradle.properties aapt2 *.sh
tar tzf "$stage/src.tar.gz" >/dev/null
tar xOzf "$stage/src.tar.gz" app/build.gradle.kts | grep -F "versionName = \"$v\"" >/dev/null
cp output/Shixin-debug.apk "$stage/app.apk"
cmp output/Shixin-debug.apk "$stage/app.apk"
printf '%s\n' "$new.apk" >"$stage/last"
mv -fT "$stage/app.apk" "$new.apk"
mv -fT "$stage/src.tar.gz" backups/latest-src.tar.gz
mv -fT "$stage/last" .last-release
./cleanup.sh "$new.apk"
