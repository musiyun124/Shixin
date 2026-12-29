#!/usr/bin/env python3
"""Create Shixin's strict update.json metadata from a signed APK and aapt2.

The manifest is derived only from the given APK (SHA-256 and byte size) and
`aapt2 dump badging` (package, versionCode, versionName, minSdk, ABI and
debuggable flag). No Gradle version values are read or accepted. The output is
written atomically in a single JSON file; an existing output is left untouched
on any validation error.

Examples:
  python3 tools/make-update-manifest.py \
      --apk /path/to/shixin-0.6.160-arm64-v8a-release.apk \
      --aapt2 /path/to/aapt2 \
      --output /path/to/update.json

  python3 tools/make-update-manifest.py \
      --apk app-release.apk --aapt2 aapt2 --output update.json \
      --tag v0.6.160

Exit status: 0 on success, 1 on validation or I/O failure, 2 on bad arguments.
"""

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

PACKAGE_NAME = "app.shixin.mail"
EXPECTED_ABI = "arm64-v8a"
EXPECTED_MIN_SDK = 31
SCHEMA_VERSION = 1
MAX_APK_BYTES = 150 * 1024 * 1024
MAX_VERSION_LENGTH = 64

VERSION_RE = re.compile(r"^(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))+$")
TAG_RE = re.compile(r"^v?(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*))+$")
ASSET_NAME_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
PACKAGE_LINE_RE = re.compile(
    r"^package:\s+name='([^']+)'\s+versionCode='([^']+)'\s+versionName='([^']+)'"
)
SDK_LINE_RE = re.compile(r"^(?:minSdkVersion|sdkVersion):'([^']+)'$")
SDK_PREFIXES = ("minSdkVersion:", "sdkVersion:")
QUOTED_RE = re.compile(r"'([^']*)'")


class ManifestError(Exception):
    pass


def parse_badging(output):
    lines = [line.strip() for line in output.splitlines()]
    if not lines:
        raise ManifestError("aapt2 badging returned no output")

    for line in lines:
        if (
            line == "application-debuggable"
            or line.startswith("application-debuggable:")
            or line.startswith("application-debuggable ")
        ):
            raise ManifestError("refusing debug APK: application is debuggable")

    package_lines = [line for line in lines if line.startswith("package:")]
    if len(package_lines) != 1:
        raise ManifestError(
            f"expected exactly one package line in aapt2 badging, got {len(package_lines)}"
        )
    package_match = PACKAGE_LINE_RE.match(package_lines[0])
    if not package_match:
        raise ManifestError("invalid package line in aapt2 badging")
    package_name, version_code_text, version_name = package_match.groups()
    if package_name != PACKAGE_NAME:
        raise ManifestError(
            f"wrong package name {package_name!r}; expected {PACKAGE_NAME!r}"
        )
    if not re.fullmatch(r"[1-9][0-9]*", version_code_text):
        raise ManifestError(f"invalid versionCode {version_code_text!r}")
    version_code = int(version_code_text)
    if version_code > 9223372036854775807:
        raise ManifestError("versionCode exceeds 64-bit signed integer range")
    if len(version_name) > MAX_VERSION_LENGTH or not VERSION_RE.fullmatch(version_name):
        raise ManifestError(
            f"invalid versionName {version_name!r}; expected numeric dotted version"
        )

    sdk_lines = [line for line in lines if line.startswith(SDK_PREFIXES)]
    if len(sdk_lines) != 1:
        raise ManifestError(
            "expected exactly one minSdkVersion or sdkVersion line in aapt2 badging, "
            f"got {len(sdk_lines)}"
        )
    sdk_match = SDK_LINE_RE.match(sdk_lines[0])
    if not sdk_match:
        raise ManifestError(
            "invalid minSdkVersion/sdkVersion line in aapt2 badging"
        )
    min_sdk_text = sdk_match.group(1)
    if not re.fullmatch(r"[1-9][0-9]*", min_sdk_text):
        raise ManifestError(f"invalid minSdk {min_sdk_text!r}")
    min_sdk = int(min_sdk_text)
    if min_sdk != EXPECTED_MIN_SDK:
        raise ManifestError(
            f"unexpected minSdk {min_sdk}; expected {EXPECTED_MIN_SDK}"
        )

    native_lines = [line for line in lines if line.startswith("native-code:")]
    if len(native_lines) != 1:
        raise ManifestError(
            f"expected exactly one native-code line in aapt2 badging, got {len(native_lines)}"
        )
    abis = QUOTED_RE.findall(native_lines[0][len("native-code:"):])
    if abis != [EXPECTED_ABI]:
        raise ManifestError(
            f"unexpected native ABIs {abis!r}; expected only [{EXPECTED_ABI!r}]"
        )

    return {
        "versionCode": version_code,
        "versionName": version_name,
        "minSdk": min_sdk,
        "abi": EXPECTED_ABI,
    }


def run_aapt2(aapt2, apk):
    try:
        result = subprocess.run(
            [str(aapt2), "dump", "badging", str(apk)],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            timeout=120,
            check=False,
        )
    except (OSError, subprocess.SubprocessError) as exc:
        raise ManifestError(f"failed to run aapt2: {exc}") from exc
    if result.returncode != 0:
        detail = (result.stderr or result.stdout).strip().replace("\n", " ")[:500]
        raise ManifestError(f"aapt2 dump badging failed: {detail}")
    return parse_badging(result.stdout)


def inspect_apk(apk):
    if not apk.is_file():
        raise ManifestError(f"APK not found or not a file: {apk}")
    name = apk.name
    if (
        len(name) > 128
        or not ASSET_NAME_RE.fullmatch(name)
        or not name.endswith(".apk")
        or name == "update.json"
    ):
        raise ManifestError(
            f"APK file name {name!r} is not a safe release asset name ending in .apk"
        )
    try:
        stat_size = apk.stat().st_size
    except OSError as exc:
        raise ManifestError(f"cannot stat APK: {exc}") from exc
    if stat_size <= 0:
        raise ManifestError("APK is empty")
    if stat_size > MAX_APK_BYTES:
        raise ManifestError(
            f"APK size {stat_size} exceeds maximum {MAX_APK_BYTES} bytes"
        )
    digest = hashlib.sha256()
    size = 0
    try:
        with apk.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                size += len(chunk)
                digest.update(chunk)
    except OSError as exc:
        raise ManifestError(f"cannot read APK: {exc}") from exc
    if size <= 0 or size > MAX_APK_BYTES:
        raise ManifestError(
            f"APK size {size} is outside allowed range 1..{MAX_APK_BYTES}"
        )
    if size != stat_size:
        raise ManifestError("APK changed while hashing")
    return name, size, digest.hexdigest()


def build_manifest(args):
    apk = Path(args.apk)
    aapt2 = args.aapt2
    output = Path(args.output)

    if output.exists() and output.is_dir():
        raise ManifestError(f"output path is a directory: {output}")
    try:
        if output.resolve(strict=False) == apk.resolve(strict=False):
            raise ManifestError("output path must not overwrite the APK")
    except OSError:
        pass

    apk_name, apk_bytes, sha256 = inspect_apk(apk)
    badging = run_aapt2(aapt2, apk)
    version_name = badging["versionName"]

    if args.tag is not None:
        tag = args.tag
        if len(tag) > MAX_VERSION_LENGTH or not TAG_RE.fullmatch(tag):
            raise ManifestError(
                f"invalid release tag {tag!r}; expected v-optional numeric dotted version"
            )
        normalized_tag = tag[1:] if tag.startswith("v") else tag
        if normalized_tag != version_name:
            raise ManifestError(
                f"release tag {tag!r} does not match APK versionName {version_name!r}"
            )

    manifest = {
        "schemaVersion": SCHEMA_VERSION,
        "versionCode": badging["versionCode"],
        "versionName": version_name,
        "minSdk": badging["minSdk"],
        "abi": badging["abi"],
        "apkName": apk_name,
        "apkBytes": apk_bytes,
        "sha256": sha256,
    }
    return manifest, output


def write_atomic(manifest, output):
    try:
        output.parent.mkdir(parents=True, exist_ok=True)
        payload = json.dumps(manifest, ensure_ascii=True, indent=2) + "\n"
        fd, temp_name = tempfile.mkstemp(
            prefix=".update-manifest-", suffix=".tmp", dir=str(output.parent)
        )
    except OSError as exc:
        raise ManifestError(f"cannot prepare output: {exc}") from exc
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as stream:
            stream.write(payload)
            stream.flush()
            os.fsync(stream.fileno())
        os.chmod(temp_name, 0o644)
        os.replace(temp_name, output)
    except OSError as exc:
        try:
            os.unlink(temp_name)
        except OSError:
            pass
        raise ManifestError(f"cannot write output atomically: {exc}") from exc


def main(argv=None):
    parser = argparse.ArgumentParser(
        description=(
            "Generate strict Shixin update.json from a signed APK and aapt2 badging. "
            "Version, package, minSdk and ABI are read only from the APK; hash and size "
            "are computed from the APK bytes. Does not use or require signing keys."
        ),
    )
    parser.add_argument(
        "--apk",
        required=True,
        help="Path to the signed release APK (file name becomes apkName).",
    )
    parser.add_argument(
        "--aapt2",
        required=True,
        help="Path to or command name of aapt2 used for `dump badging`.",
    )
    parser.add_argument(
        "--output",
        required=True,
        help="Path of the update.json to write atomically.",
    )
    parser.add_argument(
        "--tag",
        default=None,
        help=(
            "Optional GitHub release tag (v optional). When given, it must be a "
            "formal numeric dotted version matching the APK versionName."
        ),
    )
    args = parser.parse_args(argv)
    try:
        manifest, output = build_manifest(args)
        write_atomic(manifest, output)
    except ManifestError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
