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
DEPENDENCIES_REPORT = REPO_ROOT / "evaluation" / "release-dependencies.txt"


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


def _synthetic_tree():
    """Handwritten BOM/substitution fixture with the remaining entries from the index.

    This exercises the coverage checker, not Gradle resolution. Release CI separately
    requires exact coverage against its freshly generated releaseRuntimeClasspath report.
    """
    artifacts = {a for c in _read_index(ASSETS_ROOT)["components"] for a in c["artifacts"]}
    artifacts.remove("androidx.compose.material3:material3:1.5.0")
    artifacts.remove("androidx.compose.material3:material3-android:1.5.0")
    return "\n".join([
        "releaseRuntimeClasspath",
        "+--- androidx.compose:compose-bom:2026.12.00",
        "|    \\--- androidx.compose.material3:material3:1.5.0 (c)",
        "+--- androidx.compose.material3:material3 -> 1.5.0",
        "|    \\--- fixture:alias -> androidx.compose.material3:material3-android:1.5.0",
        *(f"+--- {a}" for a in sorted(artifacts)),
    ])


class VerifyThirdPartyTest(unittest.TestCase):
    def test_real_assets_pass(self):
        summary = checker.verify_index(ASSETS_ROOT)
        self.assertEqual(summary["components"], 45)
        self.assertEqual(summary["artifacts"], 119)
        self.assertEqual(summary["documents"], 121)
        self.assertLessEqual(summary["indexBytes"], checker.MAX_INDEX_BYTES)
        self.assertLessEqual(summary["maxDocumentBytes"], checker.MAX_DOCUMENT_BYTES)

    def test_exact_coverage_with_synthetic_fixture_and_optional_current_report(self):
        with tempfile.TemporaryDirectory() as tmp:
            fixture = Path(tmp) / "synthetic-tree.txt"
            fixture.write_text(_synthetic_tree(), encoding="utf-8")
            self.assertEqual(checker.verify_index(ASSETS_ROOT, fixture)["dependencyCount"], 119)
        if DEPENDENCIES_REPORT.is_file():
            with self.subTest(report=DEPENDENCIES_REPORT):
                self.assertEqual(checker.verify_index(ASSETS_ROOT, DEPENDENCIES_REPORT)["dependencyCount"], 119)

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
        for coordinate, pattern in (
            ("bad-coordinate", "invalid artifact coordinate"),
            ("org.example:unversioned", "invalid artifact coordinate"),
            ("androidx.compose:compose-bom:2026.12.00", "BOM/platform"),
            ("com.android.tools:desugar_jdk_libs_nio:2.1.5", "coreLibraryDesugaring"),
            ("com.android.tools:desugar_jdk_libs_configuration_nio:2.1.5", "coreLibraryDesugaring"),
        ):
            with self.subTest(coordinate=coordinate), tempfile.TemporaryDirectory() as tmp:
                root = _copy_assets(tmp)
                data = _read_index(root)
                data["components"][0]["artifacts"].append(coordinate)
                _write_index(root, data)
                with self.assertRaisesRegex(checker.VerifyError, pattern):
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
        for relative, mutate, pattern in (
            ("jackson-core/FastDoubleParser-LICENSE.txt", lambda b: b.rstrip(b"\n") + b"\n", "SHA-256"),
            ("desugar/ADDITIONAL_LICENSE_INFO.txt", lambda b: b.replace(b" \n", b"\n"), "SHA-256"),
            ("desugar/ATTRIBUTION.md", lambda b: b.replace(b":2.1.5", b":2.1.4"), "must document"),
        ):
            with self.subTest(document=relative), tempfile.TemporaryDirectory() as tmp:
                root = _copy_assets(tmp)
                doc = root / "third_party" / "licenses" / relative
                original = doc.read_bytes()
                changed = mutate(original)
                self.assertNotEqual(changed, original)
                doc.write_bytes(changed)
                with self.assertRaisesRegex(checker.VerifyError, pattern):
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
        cases = (
            ("Jakarta Activation for Android", "license", "Eclipse Public License 2.0", "Eclipse Distribution License"),
            ("Jakarta Activation for Android", "artifacts", ["com.sun.mail:android-activation:1.6.7"], "must contain only"),
            ("Jakarta Mail for Android", "license", "Eclipse Public License 2.0", "Classpath"),
            ("Jakarta Mail for Android", "artifacts", ["com.sun.mail:android-mail:1.6.7"], "must contain only"),
            ("Kotlin Stdlib", "projectUrl", "https://github.com/JetBrains/kotlin/tree/v2.4.20", "v2.5.0"),
            ("kotlinx.coroutines", "version", "1.9.0", "version must be 1.11.0"),
            ("kotlinx.serialization", "version", "1.7.3", "version must be 1.13.0"),
            ("Jackson Core", "version", "2.20.1", "version must be 2.23.1"),
            ("Jackson Core", "license", "Apache License 2.0", "BSL-1.0"),
            ("jsoup", "version", "1.18.3", "version must be 1.24.1"),
            ("jsoup", "license", "Apache License 2.0", "MIT License"),
            ("COUI-Kit", "projectUrl", "https://github.com/ItosEO/COUI-Kit", "v17.0.3"),
        )
        with tempfile.TemporaryDirectory() as tmp:
            root = _copy_assets(tmp)
            for name, field, value, pattern in cases:
                with self.subTest(component=name, field=field):
                    data = _read_index(ASSETS_ROOT)
                    component = next(c for c in data["components"] if c["name"] == name)
                    component[field] = value
                    _write_index(root, data)
                    with self.assertRaisesRegex(checker.VerifyError, pattern):
                        checker.verify_index(root)

            # Remove each required link in isolation, leaving the file and other references intact.
            originals = {c["name"]: c for c in _read_index(ASSETS_ROOT)["components"]}
            for name in ("Jackson Core", "jsoup", "kotlinx.coroutines", "kotlinx.serialization", "Jakarta Activation for Android"):
                for doc in originals[name]["documents"]:
                    with self.subTest(component=name, document=doc["assetPath"]):
                        data = _read_index(ASSETS_ROOT)
                        component = next(c for c in data["components"] if c["name"] == name)
                        component["documents"].remove(doc)
                        _write_index(root, data)
                        with self.assertRaisesRegex(checker.VerifyError, "must reference") as error:
                            checker.verify_index(root)
                        self.assertIn(doc["assetPath"], str(error.exception))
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
        text = r"""
releaseRuntimeClasspath - Runtime classpath of '/release'.
+--- org.example:alpha:1.0
|    +--- org.example:alpha-android:1.0
|    +--- org.example:beta:1.0 -> 2.0
|    +--- org.example:gamma:1.0 (c)
|    \--- org.example:lib-bom:1.0
+--- org.example:beta -> 2.0 (*)
\--- org.example:delta:3.0 (*)
"""
        self.assertEqual(checker.parse_gradle_dependencies(text), {
            "org.example:alpha:1.0", "org.example:alpha-android:1.0", "org.example:beta:2.0", "org.example:delta:3.0",
        })
        for entry, expected in (
            ("g:a -> 1.5.0", {"g:a:1.5.0"}),
            ("g:a:1.0 -> 1.5.0 (*)", {"g:a:1.5.0"}),
            ("g:a:{strictly 1.5.0} -> 1.5.0", {"g:a:1.5.0"}),
            ("g:a -> h:b:1.5.0 (*)", {"h:b:1.5.0"}),
            ("g:a:1.0 -> h:b:1.5.0", {"h:b:1.5.0"}),
            ("g:a -> h:b:1.5.0\n\\--- g:a -> h:c:1.5.0", {"h:b:1.5.0", "h:c:1.5.0"}),
            ("g:a -> 1.5.0 (c)", set()),
            ("g:a:1.0 -> 1.5.0 (c)", set()),
            ("g:a-bom -> 1.5.0", set()),
            ("g:a -> h:b-bom:1.5.0", set()),
        ):
            with self.subTest(entry=entry):
                self.assertEqual(checker.parse_gradle_dependencies(f"+--- {entry}"), expected)
        for bad in (
            "g:a", "g:a (*)", "g:a:1.0 (n)", "g:a FAILED", "g:a:1.0 FAILED", "g:a -> FAILED",
            "g:a -> 1.5.0 FAILED", "g:a -> h:b:1.5.0 FAILED", "g:a ->", "g:a -> h:b",
            "g:a -> h:b:1.5.0:extra", "g:a:1.0 -> 2.0 -> 3.0", "g::1.0 -> 1.5.0",
        ):
            with self.subTest(bad=bad), self.assertRaises(checker.VerifyError):
                checker.parse_gradle_dependencies(f"+--- {bad}")
        for conflict in ("g:a -> 2.0", "h:b -> g:a:2.0"):
            with self.subTest(conflict=conflict), self.assertRaisesRegex(checker.VerifyError, "conflicting"):
                checker.parse_gradle_dependencies(f"+--- g:a:1.0\n\\--- {conflict}")

    def test_rejects_missing_and_extra_dependency_coverage(self):
        tree = _synthetic_tree()
        for case, changed, pattern in (
            ("missing", tree + "\n+--- fixture:unknown -> 1.0", "missing resolved dependencies"),
            ("substitution", tree + "\n+--- fixture:alias -> fixture:new:1.0", "missing resolved dependencies"),
            ("constraint only", tree.replace("+--- androidx.compose.material3:material3 -> 1.5.0\n", ""), "unresolved/non-runtime"),
            ("failed", tree + "\n+--- fixture:unknown:1.0 FAILED", "unresolved Gradle dependency"),
        ):
            with self.subTest(case=case), tempfile.TemporaryDirectory() as tmp:
                deps = Path(tmp) / "synthetic-tree.txt"
                deps.write_text(changed, encoding="utf-8")
                with self.assertRaisesRegex(checker.VerifyError, pattern):
                    checker.verify_index(ASSETS_ROOT, deps)


if __name__ == "__main__":
    unittest.main()
