#!/bin/bash
set -eu
cd "$(dirname "$0")"
sdk="$PWD/.tools/sdk"
get(){
 [ ! -d "$sdk/$3" ] || return 0
 tmp=$(mktemp -d "$PWD/.tools/stage.XXXX")
 curl --retry 2 -fsSL "https://dl.google.com/android/repository/$1" -o "$tmp/pkg.zip"
 echo "$2  $tmp/pkg.zip" | sha1sum -c -
 unzip -q "$tmp/pkg.zip" -d "$tmp/unpack"
 mkdir -p "$(dirname "$sdk/$3")"
 mv "$tmp"/unpack/* "$sdk/$3"
 rm "$tmp/pkg.zip"
}
get platform-37.1_r01.zip 62aeba1ec09c2b1fdf888e79549daf678fa0d75f platforms/android-37.1
get build-tools_r37_linux.zip 70954e99f4c3d9d46ee70fa32624672fe7cd6ebe build-tools/37.0.0
test -s "$sdk/platforms/android-37.1/android.jar"
echo "sdk.dir=$sdk" > local.properties
