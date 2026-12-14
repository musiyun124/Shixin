#!/bin/bash
set -eu
cd "$(dirname "$0")/.tools"
curl -fsSL --retry 2 https://downloads.gradle.org/distributions/gradle-9.6.0-bin.zip -o gradle.zip
echo 'bbaeb2fef8710818cf0e261201dab964c572f92b942812df0c3620d62a529a01  gradle.zip' | sha256sum -c -
unzip -qo gradle.zip
curl -fsSL https://dl.google.com/android/repository/repository2-3.xml -o repository.xml
