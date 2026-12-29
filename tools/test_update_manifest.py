#!/usr/bin/env python3
"""Lightweight regression tests for tools/make-update-manifest.py (stdlib only)."""

import hashlib
import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TOOL = Path(__file__).resolve().parent / "make-update-manifest.py"

DEFAULT_BADGING = """\
package: name='app.shixin.mail' versionCode='180' versionName='0.6.160' compileSdkVersion='37' compileSdkVersionCodename='17'
minSdkVersion:'31'
targetSdkVersion:'37'
uses-permission: name='android.permission.INTERNET'
application-label:'拾信'
application-debuggable
native-code: 'arm64-v8a'
"""

# Key lines copied verbatim from the real aapt2 dump badging of the formally
# signed Shixin 0.6.159 APK (.tools/release159/badging.txt). Newer aapt2
# emits minSdkVersion, not the legacy sdkVersion field.
REAL_159_BADGING = """\
package: name='app.shixin.mail' versionCode='179' versionName='0.6.159' platformBuildVersionName='17' platformBuildVersionCode='37' compileSdkVersion='37' compileSdkVersionCodename='17'
minSdkVersion:'31'
targetSdkVersion:'37'
uses-permission: name='android.permission.INTERNET'
application-label:'拾信'
launchable-activity: name='app.shixin.mail.MainActivity'  label='' icon=''
native-code: 'arm64-v8a'
"""


class MakeUpdateManifestTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.apk = self.root / "shixin-0.6.160-arm64-v8a-release.apk"
        self.apk.write_bytes(b"fake-signed-apk-bytes-for-manifest-test")
        self.output = self.root / "update.json"
        self.aapt2 = self.root / "aapt2"
        self.write_aapt2(DEFAULT_BADGING.replace("application-debuggable\n", ""))

    def tearDown(self):
        self.temp.cleanup()

    def write_aapt2(self, badging, returncode=0):
        fixture = self.root / "badging.txt"
        fixture.write_text(badging, encoding="utf-8")
        script = (
            "#!/bin/sh\n"
            f"cat '{fixture}'\n"
            f"exit {returncode}\n"
        )
        self.aapt2.write_text(script)
        self.aapt2.chmod(self.aapt2.stat().st_mode | stat.S_IXUSR)

    def run_tool(self, *extra, apk=None, output=None):
        return subprocess.run(
            [
                sys.executable,
                str(TOOL),
                "--apk",
                str(apk or self.apk),
                "--aapt2",
                str(self.aapt2),
                "--output",
                str(output or self.output),
                *extra,
            ],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            check=False,
        )

    def test_success_generates_strict_manifest_from_apk_and_badging(self):
        result = self.run_tool("--tag", "v0.6.160")
        self.assertEqual(0, result.returncode, result.stderr)
        data = json.loads(self.output.read_text(encoding="utf-8"))
        self.assertEqual(
            [
                "schemaVersion",
                "versionCode",
                "versionName",
                "minSdk",
                "abi",
                "apkName",
                "apkBytes",
                "sha256",
            ],
            list(data.keys()),
        )
        self.assertEqual(1, data["schemaVersion"])
        self.assertEqual(180, data["versionCode"])
        self.assertEqual("0.6.160", data["versionName"])
        self.assertEqual(31, data["minSdk"])
        self.assertEqual("arm64-v8a", data["abi"])
        self.assertEqual(self.apk.name, data["apkName"])
        self.assertEqual(self.apk.stat().st_size, data["apkBytes"])
        self.assertEqual(
            hashlib.sha256(self.apk.read_bytes()).hexdigest(), data["sha256"]
        )
        self.assertEqual([], list(self.root.glob(".update-manifest-*")))

    def test_tag_without_v_is_accepted(self):
        result = self.run_tool("--tag", "0.6.160")
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertTrue(self.output.is_file())

    def test_tag_mismatch_is_rejected_and_output_untouched(self):
        self.output.write_text("sentinel", encoding="utf-8")
        result = self.run_tool("--tag", "v0.6.161")
        self.assertNotEqual(0, result.returncode)
        self.assertEqual("sentinel", self.output.read_text(encoding="utf-8"))
        self.assertEqual([], list(self.root.glob(".update-manifest-*")))

    def test_debuggable_apk_is_rejected(self):
        self.write_aapt2(DEFAULT_BADGING)
        result = self.run_tool()
        self.assertNotEqual(0, result.returncode)
        self.assertIn("debug", result.stderr.lower())
        self.assertFalse(self.output.exists())

    def test_wrong_package_is_rejected(self):
        self.write_aapt2(
            DEFAULT_BADGING.replace("application-debuggable\n", "").replace(
                "name='app.shixin.mail'", "name='app.shixin.mail.debug'"
            )
        )
        result = self.run_tool()
        self.assertNotEqual(0, result.returncode)
        self.assertIn("package", result.stderr.lower())
        self.assertFalse(self.output.exists())

    def test_wrong_abi_is_rejected(self):
        for abi_line in (
            "native-code: 'armeabi-v7a'",
            "native-code: 'arm64-v8a' 'armeabi-v7a'",
            "native-code: 'x86_64'",
            "",
        ):
            self.write_aapt2(
                DEFAULT_BADGING.replace(
                    "application-debuggable\n", ""
                ).replace("native-code: 'arm64-v8a'\n", abi_line + ("\n" if abi_line else ""))
            )
            result = self.run_tool()
            self.assertNotEqual(0, result.returncode, abi_line)
            err = result.stderr.lower()
            self.assertTrue("abi" in err or "native" in err, err)
            self.assertFalse(self.output.exists())

    def test_wrong_min_sdk_is_rejected(self):
        self.write_aapt2(
            DEFAULT_BADGING.replace("application-debuggable\n", "").replace(
                "minSdkVersion:'31'", "sdkVersion:'30'"
            )
        )
        result = self.run_tool()
        self.assertNotEqual(0, result.returncode)
        self.assertIn("minsdk", result.stderr.lower())
        self.assertFalse(self.output.exists())

    def test_new_min_sdk_version_field_with_real_159_badging_fixture(self):
        self.write_aapt2(REAL_159_BADGING)
        result = self.run_tool("--tag", "v0.6.159")
        self.assertEqual(0, result.returncode, result.stderr)
        data = json.loads(self.output.read_text(encoding="utf-8"))
        self.assertEqual(179, data["versionCode"])
        self.assertEqual("0.6.159", data["versionName"])
        self.assertEqual(31, data["minSdk"])
        self.assertEqual("arm64-v8a", data["abi"])

    def test_legacy_sdk_version_field_is_accepted(self):
        self.write_aapt2(
            REAL_159_BADGING.replace("minSdkVersion:'31'", "sdkVersion:'31'")
        )
        result = self.run_tool("--tag", "v0.6.159")
        self.assertEqual(0, result.returncode, result.stderr)
        data = json.loads(self.output.read_text(encoding="utf-8"))
        self.assertEqual(31, data["minSdk"])
        self.assertEqual(179, data["versionCode"])

    def test_both_min_sdk_fields_are_rejected_even_if_equal(self):
        for second in ("minSdkVersion:'31'", "sdkVersion:'31'"):
            self.write_aapt2(
                REAL_159_BADGING.replace(
                    "minSdkVersion:'31'",
                    "minSdkVersion:'31'\n" + second,
                )
            )
            result = self.run_tool("--tag", "v0.6.159")
            self.assertNotEqual(0, result.returncode, second)
            self.assertIn("minsdk", result.stderr.lower())
            self.assertFalse(self.output.exists())

    def test_new_min_sdk_version_wrong_31_is_rejected(self):
        self.write_aapt2(
            REAL_159_BADGING.replace("minSdkVersion:'31'", "minSdkVersion:'30'")
        )
        result = self.run_tool("--tag", "v0.6.159")
        self.assertNotEqual(0, result.returncode)
        self.assertIn("minsdk", result.stderr.lower())
        self.assertFalse(self.output.exists())

    def test_invalid_version_fields_are_rejected(self):
        for old, new in (
            ("versionCode='180'", "versionCode='abc'"),
            ("versionCode='180'", "versionCode='0180'"),
            ("versionName='0.6.160'", "versionName='0.6.160-beta'"),
            ("versionName='0.6.160'", "versionName='0.06.160'"),
            ("versionName='0.6.160'", "versionName='v0.6.160'"),
        ):
            self.write_aapt2(
                DEFAULT_BADGING.replace("application-debuggable\n", "").replace(old, new)
            )
            result = self.run_tool()
            self.assertNotEqual(0, result.returncode, (old, new))
            self.assertFalse(self.output.exists())

    def test_unsafe_apk_name_is_rejected(self):
        for name in ("app release.apk", "shixin.zip", ".hidden.apk", "更新.apk"):
            apk = self.root / name
            apk.write_bytes(b"bytes")
            result = self.run_tool(apk=apk)
            self.assertNotEqual(0, result.returncode, name)
            self.assertFalse(self.output.exists())

    def test_oversized_apk_is_rejected_before_output(self):
        apk = self.root / "shixin-0.6.160-arm64-v8a-release.apk"
        with apk.open("r+b") as stream:
            stream.truncate(150 * 1024 * 1024 + 1)
        result = self.run_tool()
        self.assertNotEqual(0, result.returncode)
        self.assertIn("exceeds", result.stderr.lower())
        self.assertFalse(self.output.exists())

    def test_output_must_not_overwrite_apk(self):
        result = self.run_tool(output=self.apk)
        self.assertNotEqual(0, result.returncode)
        self.assertTrue(self.apk.is_file())
        self.assertIn(b"fake-signed-apk-bytes", self.apk.read_bytes())

    def test_aapt2_failure_and_missing_apk_are_rejected(self):
        self.write_aapt2("bad", returncode=1)
        result = self.run_tool()
        self.assertNotEqual(0, result.returncode)
        self.assertIn("aapt2", result.stderr.lower())
        self.assertFalse(self.output.exists())

        missing = self.root / "missing.apk"
        self.write_aapt2(DEFAULT_BADGING.replace("application-debuggable\n", ""))
        result = self.run_tool(apk=missing)
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(self.output.exists())

    def test_existing_output_is_replaced_atomically(self):
        self.output.write_text("old", encoding="utf-8")
        result = self.run_tool()
        self.assertEqual(0, result.returncode, result.stderr)
        data = json.loads(self.output.read_text(encoding="utf-8"))
        self.assertEqual(180, data["versionCode"])
        self.assertEqual([], list(self.root.glob(".update-manifest-*")))


if __name__ == "__main__":
    unittest.main()
