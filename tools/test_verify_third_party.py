#!/usr/bin/env python3
"""Regression tests for tools/verify-third-party.py (stdlib only, no JVM)."""
import importlib.util
import json
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
CHECKER_PATH = REPO_ROOT / "tools" / "verify-third-party.py"
ASSETS_ROOT = REPO_ROOT / "app" / "src" / "main" / "assets"
DEPENDENCIES_REPORT = REPO_ROOT / ".tools" / "release159" / "evidence" / "release-dependencies.txt"


def _load_checker():
    spec = importlib.util.spec_from_file_location("verify_third_party", CHECKER_PATH)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


checker = _load_checker()


def _copy_assets(tmp):
    root = Path(tmp) / "assets"
    shutil.copytree(ASSETS_ROOT / "third_party", root / "third_party")
    shutil.copytree(ASSETS_ROOT / "licenses" / "coui-load-older", root / "licenses" / "coui-load-older")
    return root


def _read_index(root):
    return json.loads((root / "third_party" / "index.json").read_text(encoding="utf-8"))


def _write_index(root, data):
    (root / "third_party" / "index.json").write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")


class VerifyThirdPartyTest(unittest.TestCase):
    def test_real_assets_pass(self):
        summary = checker.verify_index(ASSETS_ROOT)
        self.assertGreater(summary["components"], 0)
        self.assertEqual(summary["components"], 45)
        self.assertEqual(summary["artifacts"], 117)
        self.assertLessEqual(summary["indexBytes"], checker.MAX_INDEX_BYTES)
        self.assertLessEqual(summary["maxDocumentBytes"], checker.MAX_DOCUMENT_BYTES)

    def test_real_assets_cover_release_dependencies_when_evidence_exists(self):
        if not DEPENDENCIES_REPORT.is_file():
            self.skipTest("release159 dependency evidence not present")
        summary = checker.verify_index(ASSETS_ROOT, DEPENDENCIES_REPORT)
        self.assertEqual(summary["dependencyCount"], 117)

    def test_rejects_bad_schema_version(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            data["schemaVersion"] = 2
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "schemaVersion"):
                checker.verify_index(root)

    def test_rejects_extra_top_level_key(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            data["extra"] = True
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "only schemaVersion and components"):
                checker.verify_index(root)

    def test_rejects_missing_component_field(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            del data["components"][0]["status"]
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "exactly keys"):
                checker.verify_index(root)

    def test_rejects_duplicate_artifact(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            coordinate = data["components"][0]["artifacts"][0]
            data["components"][1]["artifacts"].append(coordinate)
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "duplicate artifact"):
                checker.verify_index(root)

    def test_rejects_bad_coordinate_and_bom(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            data["components"][0]["artifacts"].append("bad-coordinate")
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "invalid artifact coordinate"):
                checker.verify_index(root)
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            data["components"][0]["artifacts"].append("org.example:demo-bom:1.0")
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "BOM/platform"):
                checker.verify_index(root)

    def test_rejects_path_traversal_and_absolute_path(self):
        for bad in ("../outside.txt", "/etc/passwd", "third_party/../licenses/coui-load-older/MPL-2.0.txt", "third_party\\licenses\\x.txt"):
            with self.subTest(path=bad), tempfile.TemporaryDirectory() as tmp:
                root = _copy_assets(tmp)
                data = _read_index(root)
                data["components"][0]["documents"][0]["assetPath"] = bad
                _write_index(root, data)
                with self.assertRaises(checker.VerifyError):
                    checker.verify_index(root)

    def test_rejects_missing_document(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            data["components"][0]["documents"][0]["assetPath"] = "third_party/licenses/missing.txt"
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "missing asset"):
                checker.verify_index(root)

    def test_rejects_non_utf8_and_oversized_documents(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            doc = root / "third_party" / "licenses" / "bad.bin"
            doc.write_bytes(b"\xff\xfe\x00")
            data = _read_index(root)
            data["components"][0]["documents"][0]["assetPath"] = "third_party/licenses/bad.bin"
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "not valid UTF-8"):
                checker.verify_index(root)
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            doc = root / "third_party" / "licenses" / "big.txt"
            doc.write_bytes(b"a" * (checker.MAX_DOCUMENT_BYTES + 1))
            data = _read_index(root)
            data["components"][0]["documents"][0]["assetPath"] = "third_party/licenses/big.txt"
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "asset size out of range"):
                checker.verify_index(root)

    def test_rejects_oversized_index(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            data["components"][0]["projectUrl"] = "https://example.invalid/" + "x" * checker.MAX_INDEX_BYTES
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "index exceeds 512 KiB"):
                checker.verify_index(root)

    def test_enforces_coui_and_gms_risk_markers(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            for component in data["components"]:
                if component["name"] == "COUI-Kit":
                    component["status"] = "已核实"
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "COUI-Kit status must remain"):
                checker.verify_index(root)
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            for component in data["components"]:
                if component["name"] == "Google Play services":
                    component["status"] = "已核实"
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "非开源"):
                checker.verify_index(root)

    def test_enforces_license_evidence_invariants(self):
        cases = [
            (
                "Jakarta Activation for Android",
                lambda c: c.__setitem__("license", "Eclipse Public License 2.0"),
                "Eclipse Distribution License",
            ),
            (
                "Jakarta Activation for Android",
                lambda c: c.__setitem__("artifacts", ["com.sun.mail:android-activation:1.6.6"]),
                "must contain only",
            ),
            (
                "Jakarta Mail for Android",
                lambda c: c.__setitem__("license", "Eclipse Public License 2.0"),
                "Classpath",
            ),
            (
                "Kotlin Stdlib",
                lambda c: c.__setitem__("projectUrl", "https://kotlinlang.org/"),
                "v2.4.20",
            ),
            (
                "Jackson Core",
                lambda c: c["documents"].pop(),
                "FastDoubleParser-BSL",
            ),
            (
                "COUI-Kit",
                lambda c: c.__setitem__("projectUrl", "https://github.com/ItosEO/COUI-Kit"),
                "v17.0.2",
            ),
        ]
        for name, mutate, pattern in cases:
            with self.subTest(component=name), tempfile.TemporaryDirectory() as tmp:
                root = _copy_assets(tmp)
                data = _read_index(root)
                for component in data["components"]:
                    if component["name"] == name:
                        mutate(component)
                _write_index(root, data)
                with self.assertRaisesRegex(checker.VerifyError, pattern):
                    checker.verify_index(root)
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            for component in data["components"]:
                if component["name"].startswith("AndroidX "):
                    component["documents"] = [component["documents"][0]]
                    break
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "AndroidX license document"):
                checker.verify_index(root)

    def test_dependency_parser_resolution_constraints_and_boms(self):
        text = """
releaseRuntimeClasspath - Runtime classpath of '/release'.
+--- org.example:alpha:1.0
|    +--- org.example:beta:1.0 -> 2.0
|    +--- org.example:gamma:1.0 (c)
|    \\--- org.example:lib-bom:1.0
\\--- org.example:delta:3.0 (*)
"""
        parsed = checker.parse_gradle_dependencies(text)
        self.assertEqual(parsed, {"org.example:alpha:1.0", "org.example:beta:2.0", "org.example:delta:3.0"})

    def test_rejects_missing_and_extra_dependency_coverage(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            deps = Path(tmp) / "deps.txt"
            deps.write_text("releaseRuntimeClasspath\n+--- org.example:alpha:1.0\n", encoding="utf-8")
            with self.assertRaisesRegex(checker.VerifyError, "missing resolved dependencies"):
                checker.verify_index(root, deps)
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            data = _read_index(root)
            deps = Path(tmp) / "deps.txt"
            existing = [a for component in data["components"] for a in component["artifacts"]]
            deps.write_text("releaseRuntimeClasspath\n" + "\n".join(f"+--- {a}" for a in existing) + "\n", encoding="utf-8")
            data["components"][0]["artifacts"].append("org.example:extra:1.0")
            _write_index(root, data)
            with self.assertRaisesRegex(checker.VerifyError, "unresolved/non-runtime"):
                checker.verify_index(root, deps)


if __name__ == "__main__":
    unittest.main()
