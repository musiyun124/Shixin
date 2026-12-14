#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
keep=${1:?}
[[ $keep =~ ^\.\./Shixin-[0-9]+\.[0-9]+\.[0-9]+-[a-zA-Z0-9-]+\.apk$ ]]
cert(){ java -jar .tools/sdk/build-tools/37.0.0/lib/apksigner.jar verify --print-certs "$1" | grep 'certificate SHA-256 digest'; }
ref=$(cert "$keep"); test -n "$ref"
cmp "$keep" output/Shixin-debug.apk
src=backups/latest-src.tar.gz
[[ -f $src && ! -L $src && $(cat .last-release) == "$keep" ]]
release=${keep##*/Shixin-}; release=${release%.apk}
tar tzf "$src" >/dev/null
tar xOzf "$src" app/build.gradle.kts | grep -F "versionName = \"$release\"" >/dev/null
version(){ ./aapt2 dump badging "$1" | sed -n "s/^package: name='app.shixin.mail' versionCode='\([0-9]*\)'.*/\1/p"; }
v=$(version "$keep"); test -n "$v"
for f in ../Shixin-*.apk; do
 [[ $f != "$keep" && ! -L $f ]] || continue
 n=$(version "$f") || continue
 [[ -n $n && $n -lt $v ]] || continue
 sig=$(cert "$f") || continue
 if [[ $sig == "$ref" ]]; then rm -v -- "$f"; fi
done
rm -f output/check output/core.o
