#!/bin/bash
set -eu
cd "$(dirname "$0")"
root="$PWD/.tools/sdk"
cli="$root/cmdline-tools/20.0"
if [ ! -x "$cli/bin/sdkmanager" ]; then
 tmp=$(mktemp -d "$PWD/.tools/cli.XXXXXX")
 curl -fsSL --retry 2 https://dl.google.com/android/repository/commandlinetools-linux-14742923_latest.zip -o "$tmp/tools.zip"
 echo "48833c34b761c10cb20bcd16582129395d121b27  $tmp/tools.zip" | sha1sum -c -
 unzip -q "$tmp/tools.zip" -d "$tmp"
 mkdir -p "$root/cmdline-tools"
 mv "$tmp/cmdline-tools" "$cli"
fi
sdk(){ "$cli/bin/sdkmanager" --sdk_root="$root" "$@"; }
sdk --version
p="$root/platforms/android-37.1"
if [ -d "$p" ] && [ ! -s "$p/package.xml" ]; then
 backup=$(mktemp -d "$PWD/.tools/backup.XXXXXX")
 mv "$p" "$backup/"
 trap 'if [ ! -s "$p/package.xml" ]; then if [ -d "$p" ]; then mv "$p" "$backup/partial"; fi; mv "$backup/android-37.1" "$p"; fi' EXIT
fi
printf 'y\n' | sdk 'platforms;android-37.1'
test -s "$p/package.xml" && test -s "$p/android.jar" || exit 1
sdk --list_installed | grep 'platforms;android-37.1' || exit 1
