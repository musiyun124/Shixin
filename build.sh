#!/bin/bash
set -eu
cd "$(dirname "$0")"
mkdir -p output app/src/main/jniLibs/arm64-v8a
rustc --test core/src/lib.rs -o output/check && output/check || exit 1
# Prototype only: self-contained AArch64 object, no Linux libc or system calls.
rustc --crate-type lib -C panic=abort -O --emit=obj core/src/lib.rs -o output/core.o
ld.lld -shared -z defs -z max-page-size=16384 -soname libshixin.so output/core.o -o app/src/main/jniLibs/arm64-v8a/libshixin.so
# Explicit opt-in for local testing when Google's lint-gradle artifact is unavailable.
# Keep the normal build, standalone lint and all release tasks unchanged.
device_args=()
if [[ ${SHIXIN_OFFLINE_DEVICE:-0} == 1 ]]; then
    device_args=(--offline -x :app:lintVitalDebug)
    echo 'Offline device test only: skipping :app:lintVitalDebug (NOT checked)'
fi
.tools/gradle-9.6.0/bin/gradle --no-daemon --max-workers=2 -PshixinDeviceApk=true "${device_args[@]}" :app:assembleDebug
cp app/build/outputs/apk/debug/app-debug.apk output/Shixin-debug.apk
