#!/usr/bin/env python3
"""Static checks for app/src/main/assets/third_party/index.json and its documents.

This verifies the offline index contract, document paths/sizes/UTF-8, and
(optionally) exact coverage of resolved release runtime dependencies parsed
from a Gradle :app:dependencies report. It does not verify runtime behavior or
grant any legal conclusion.
"""
import argparse
import hashlib
import json
import re
import sys
from pathlib import Path

MAX_INDEX_BYTES = 512 * 1024
MAX_DOCUMENT_BYTES = 1024 * 1024
ALLOWED_DOCUMENT_PREFIXES = ("third_party/", "licenses/coui-load-older/")
REQUIRED_COMPONENT_KEYS = {
    "name",
    "version",
    "artifacts",
    "projectUrl",
    "license",
    "status",
    "documents",
}
MODULE_PATTERN = r"[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+"
COORDINATE_RE = re.compile(rf"{MODULE_PATTERN}:[A-Za-z0-9_.+-]+")
TREE_LINE_RE = re.compile(r"[| \t]*[+\\]---\s+(.+)")
ARROW_RE = re.compile(rf"({MODULE_PATTERN})" r"(?::(?:[^:\s]+|\{[^}]+\}))?\s+->\s+(\S+)")
CONSTRAINT_MARKER = "(c)"
DESUGAR_MODULES = (
    "com.android.tools:desugar_jdk_libs_nio",
    "com.android.tools:desugar_jdk_libs_configuration_nio",
)
# These two upstream originals have path-specific whitespace rules in .gitattributes.
UPSTREAM_SHA256 = {
    "third_party/licenses/jackson-core/FastDoubleParser-LICENSE.txt":
        "59067508e44346bf93dc9c5e4d673a67ecd77988c2020bb5e0f8667eb199f396",
    "third_party/licenses/desugar/ADDITIONAL_LICENSE_INFO.txt":
        "a69bce275ba7a3570af6579cb0f55682cd75fedfcd49e0e8e9022270c447c916",
}


class VerifyError(Exception):
    pass


def _require(condition, message):
    if not condition:
        raise VerifyError(message)


def parse_gradle_dependencies(text):
    """Return the set of resolved runtime coordinates from a Gradle tree report.

    Constraint-only lines marked (c) are skipped. BOM/platform coordinates
    (artifactId ending in -bom) are also skipped because they are not runtime
    artifacts. Requests may omit the version when a BOM supplies it. Arrows
    select either a version or an entire replacement coordinate.
    """
    resolved = {}
    for line in text.splitlines():
        match = TREE_LINE_RE.fullmatch(line)
        if not match:
            continue
        entry = match.group(1).strip()
        _require(not re.search(r"\bFAILED\b|\(n\)", entry), f"unresolved Gradle dependency: {entry}")
        if CONSTRAINT_MARKER in entry.split():
            continue
        coordinate = entry.removesuffix("(*)").rstrip()
        arrow = ARROW_RE.fullmatch(coordinate)
        if arrow:
            requested, target = arrow.groups()
            coordinate = target if ":" in target else f"{requested}:{target}"
        _require(COORDINATE_RE.fullmatch(coordinate), f"invalid or unresolved Gradle dependency: {entry}")

        # Deduplicate by selected module, not the request: substitutions can
        # resolve to distinct modules, and two selected versions must not hide one another.
        module = coordinate.rsplit(":", 1)[0]
        if module.endswith("-bom"):
            continue
        previous = resolved.setdefault(module, coordinate)
        _require(previous == coordinate, f"conflicting resolved dependencies: {previous} and {coordinate}")
    return set(resolved.values())


def _safe_document_path(assets_root, asset_path):
    _require(isinstance(asset_path, str) and asset_path, "document assetPath must be a non-empty string")
    _require("\\" not in asset_path, f"document path must use forward slashes: {asset_path}")
    _require(not asset_path.startswith("/"), f"document path must be relative: {asset_path}")
    parts = asset_path.split("/")
    _require(".." not in parts, f"document path must not contain '..': {asset_path}")
    _require("." not in parts, f"document path must be normalized: {asset_path}")
    _require(
        asset_path.startswith(ALLOWED_DOCUMENT_PREFIXES),
        f"document path must start with third_party/ or licenses/coui-load-older/: {asset_path}",
    )
    root = assets_root.resolve()
    target = (root / asset_path).resolve()
    try:
        target.relative_to(root)
    except ValueError:
        raise VerifyError(f"document path escapes assets root: {asset_path}")
    return target


def load_index(assets_root):
    assets_root = Path(assets_root)
    index_path = assets_root / "third_party" / "index.json"
    _require(index_path.is_file(), f"missing index: {index_path}")
    raw = index_path.read_bytes()
    _require(len(raw) <= MAX_INDEX_BYTES, f"index exceeds 512 KiB: {len(raw)} bytes")
    try:
        data = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise VerifyError(f"index is not valid UTF-8 JSON: {exc}")
    _require(isinstance(data, dict), "index top level must be an object")
    _require(set(data.keys()) == {"schemaVersion", "components"}, "index must contain only schemaVersion and components")
    _require(type(data["schemaVersion"]) is int and data["schemaVersion"] == 1, "schemaVersion must be integer 1")
    _require(isinstance(data["components"], list) and data["components"], "components must be a non-empty list")
    return data, len(raw)


def _pinned_component(by_name, name, version, *modules):
    component = by_name.get(name)
    _require(component is not None, f"missing {name} component")
    _require(component["version"] == version, f"{name} version must be {version}")
    expected = {f"{module}:{version}" for module in modules}
    _require(set(component["artifacts"]) == expected, f"{name} must contain only {', '.join(sorted(expected))}")
    return component


def _require_license_documents(component, *relative_paths):
    paths = {document["assetPath"] for document in component["documents"]}
    for relative_path in relative_paths:
        required = f"third_party/licenses/{relative_path}"
        _require(required in paths, f"{component['name']} must reference {required}")


def verify_index(assets_root, dependencies=None):
    assets_root = Path(assets_root)
    data, index_bytes = load_index(assets_root)
    seen_artifacts = {}
    document_count = 0
    max_document_bytes = 0
    components = data["components"]
    for idx, component in enumerate(components):
        label = f"components[{idx}]"
        _require(isinstance(component, dict), f"{label} must be an object")
        _require(
            set(component.keys()) == REQUIRED_COMPONENT_KEYS,
            f"{label} must contain exactly keys {sorted(REQUIRED_COMPONENT_KEYS)}",
        )
        for key in ("name", "version", "projectUrl", "license", "status"):
            _require(isinstance(component[key], str) and component[key].strip(), f"{label}.{key} must be a non-empty string")
        label = f"{component['name']} ({component['version']})"
        artifacts = component["artifacts"]
        _require(isinstance(artifacts, list) and artifacts, f"{label}: artifacts must be a non-empty list")
        for coordinate in artifacts:
            _require(isinstance(coordinate, str) and COORDINATE_RE.fullmatch(coordinate), f"{label}: invalid artifact coordinate {coordinate!r}")
            _require(coordinate not in seen_artifacts, f"duplicate artifact {coordinate} in {label} and {seen_artifacts.get(coordinate)}")
            module = coordinate.rsplit(":", 1)[0]
            _require(not module.endswith("-bom"), f"{label}: BOM/platform coordinate must not be listed as runtime artifact: {coordinate}")
            _require(module not in DESUGAR_MODULES, f"{label}: coreLibraryDesugaring is not a runtime artifact: {coordinate}")
            seen_artifacts[coordinate] = label
        documents = component["documents"]
        _require(isinstance(documents, list) and documents, f"{label}: documents must be a non-empty list")
        for doc_idx, document in enumerate(documents):
            dlabel = f"{label}.documents[{doc_idx}]"
            _require(isinstance(document, dict), f"{dlabel} must be an object")
            _require(set(document.keys()) == {"title", "assetPath"}, f"{dlabel} must contain exactly title and assetPath")
            _require(isinstance(document["title"], str) and document["title"].strip(), f"{dlabel}.title must be a non-empty string")
            asset_path = document["assetPath"]
            target = _safe_document_path(assets_root, asset_path)
            _require(target.is_file(), f"{dlabel}: missing asset {asset_path}")
            size = target.stat().st_size
            _require(0 < size <= MAX_DOCUMENT_BYTES, f"{dlabel}: asset size out of range ({size} bytes): {asset_path}")
            raw = target.read_bytes()
            try:
                text = raw.decode("utf-8")
            except UnicodeDecodeError as exc:
                raise VerifyError(f"{dlabel}: asset is not valid UTF-8: {asset_path} ({exc})")
            if asset_path in UPSTREAM_SHA256:
                _require(
                    hashlib.sha256(raw).hexdigest() == UPSTREAM_SHA256[asset_path],
                    f"{dlabel}: upstream SHA-256 mismatch: {asset_path}",
                )
            if asset_path == "third_party/licenses/desugar/ATTRIBUTION.md":
                documented = text.replace("`", " ").split()
                for module in DESUGAR_MODULES:
                    required = f"{module}:2.1.5"
                    _require(required in documented, f"{asset_path} must document {required}")
            document_count += 1
            max_document_bytes = max(max_document_bytes, size)

    # Repository-specific risk invariants: these must not regress to a clean claim.
    by_name = {component["name"]: component for component in components}
    coui = by_name.get("COUI-Kit")
    _require(coui is not None, "missing COUI-Kit component")
    _require(coui["status"] == "待核实", "COUI-Kit status must remain 待核实 while ColorOS resource rights are unresolved")
    _require(
        "ColorOS" in coui["license"] and "MPL" in coui["license"],
        "COUI-Kit license must distinguish MPL-2.0 source from unresolved ColorOS assets",
    )
    coui_paths = {document["assetPath"] for document in coui["documents"]}
    for required in (
        "licenses/coui-load-older/NOTICE.txt",
        "licenses/coui-load-older/MPL-2.0.txt",
        "licenses/coui-load-older/CouiLoadOlderIndicator.kt.txt",
    ):
        _require(required in coui_paths, f"COUI-Kit must reference existing asset {required}")
    gms = by_name.get("Google Play services")
    _require(gms is not None, "missing Google Play services component")
    _require("非开源" in gms["status"], "Google Play services status must state 非开源")
    _require("Android Software Development Kit License" in gms["license"], "Google Play services must use Android SDK License")
    gms_paths = {document["assetPath"] for document in gms["documents"]}
    _require(
        "third_party/licenses/google-play-services/Android-SDK-License.txt" in gms_paths,
        "Google Play services must include the Android SDK License document",
    )
    _require(
        "third_party/licenses/coui/SOURCE-OFFER.txt" in coui_paths,
        "COUI-Kit must include versioned source offer document",
    )
    _require(
        "/tree/v17.0.3" in coui["projectUrl"],
        "COUI-Kit projectUrl must pin the versioned v17.0.3 source tree",
    )

    mail = _pinned_component(by_name, "Jakarta Mail for Android", "1.6.8", "com.sun.mail:android-mail")
    _require(
        "Eclipse Public License" in mail["license"] and "Classpath" in mail["license"],
        "Jakarta Mail for Android must retain EPL/GPL Classpath license",
    )
    activation = _pinned_component(
        by_name, "Jakarta Activation for Android", mail["version"], "com.sun.mail:android-activation",
    )
    _require(
        "Eclipse Distribution License" in activation["license"] and "BSD-3-Clause" in activation["license"],
        "Jakarta Activation must declare Eclipse Distribution License v1.0 (BSD-3-Clause)",
    )
    _require_license_documents(activation, "javamail/EDL-1.0.txt", "javamail/activation-ATTRIBUTION.md")

    kotlin = _pinned_component(by_name, "Kotlin Stdlib", "2.5.0", "org.jetbrains.kotlin:kotlin-stdlib")
    _require(
        kotlin["projectUrl"] == f"https://github.com/JetBrains/kotlin/tree/v{kotlin['version']}",
        f"Kotlin Stdlib projectUrl must pin the v{kotlin['version']} tag",
    )
    _require_license_documents(
        kotlin,
        "kotlin/COPYRIGHT.txt",
        "kotlin/README.md",
        "kotlin/gwt_license.txt",
        "kotlin/guava_license.txt",
        "kotlin/threetenbp_license.txt",
        "kotlin/boost_LICENSE.txt",
        "kotlin/ATTRIBUTION.md",
    )

    coroutines = _pinned_component(
        by_name, "kotlinx.coroutines", "1.11.0",
        "org.jetbrains.kotlinx:kotlinx-coroutines-android",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm",
        "org.jetbrains.kotlinx:kotlinx-coroutines-core",
        "org.jetbrains.kotlinx:kotlinx-coroutines-play-services",
    )
    _require_license_documents(coroutines, "kotlinx/coroutines-LICENSE.txt", "kotlinx/coroutines-NOTICE.txt")
    serialization = _pinned_component(
        by_name, "kotlinx.serialization", "1.13.0",
        "org.jetbrains.kotlinx:kotlinx-serialization-core-jvm",
        "org.jetbrains.kotlinx:kotlinx-serialization-core",
    )
    _require_license_documents(
        serialization, "Apache-2.0.txt", "kotlinx/serialization-COPYRIGHT.txt", "kotlinx/serialization-NOTICE.txt",
    )

    jackson = _pinned_component(by_name, "Jackson Core", "2.23.1", "com.fasterxml.jackson.core:jackson-core")
    _require_license_documents(
        jackson,
        "Apache-2.0.txt",
        "jackson-core/NOTICE.txt",
        "jackson-core/thirdparty-LICENSE.txt",
        "jackson-core/FastDoubleParser-NOTICE.txt",
        "jackson-core/FastDoubleParser-LICENSE.txt",
        "jackson-core/FastDoubleParser-BSL-1.0.txt",
        "jackson-core/FastDoubleParser-BSL-ATTRIBUTION.md",
        "jackson-core/FastDoubleParser-Pinned-LICENSE.txt",
        "jackson-core/FastDoubleParser-ThirdParty-LICENSE.txt",
        "jackson-core/Schubfach-LICENSE.txt",
        "jackson-core/jsoniter-scala-LICENSE.txt",
    )
    _require(
        "Boost Software License 1.0" in jackson["license"],
        "Jackson Core license must include FastDoubleParser BSL-1.0",
    )

    # NIO desugaring has separate terms. Its notices are linked here for discovery only.
    jsoup = _pinned_component(by_name, "jsoup", "1.24.1", "org.jsoup:jsoup")
    _require(jsoup["license"] == "MIT License", "jsoup must retain its MIT License")
    _require_license_documents(
        jsoup,
        "jsoup-MIT.txt",
        "desugar/ATTRIBUTION.md",
        "desugar/GPL-2.0-with-Classpath-Exception.txt",
        "desugar/ADDITIONAL_LICENSE_INFO.txt",
        "desugar/ASSEMBLY_EXCEPTION.txt",
        "desugar/JDK-NOTICES.txt",
        "desugar/R8-BSD-3-Clause.txt",
        "Apache-2.0.txt",
    )

    androidx_components = [c for c in components if c["name"].startswith("AndroidX ")]
    _require(androidx_components, "missing AndroidX components")
    for component in androidx_components:
        paths = {document["assetPath"] for document in component["documents"]}
        for required in (
            "third_party/licenses/androidx/LICENSE.txt",
            "third_party/licenses/androidx/ATTRIBUTION.md",
        ):
            _require(
                required in paths,
                f"{component['name']} must reference embedded AndroidX license document {required}",
            )

    dependency_count = None
    if dependencies is not None:
        dep_path = Path(dependencies)
        _require(dep_path.is_file(), f"missing dependencies report: {dep_path}")
        expected = parse_gradle_dependencies(dep_path.read_text(encoding="utf-8"))
        actual = set(seen_artifacts)
        missing = sorted(expected - actual)
        extra = sorted(actual - expected)
        _require(not missing, f"index missing resolved dependencies: {missing}")
        _require(not extra, f"index lists unresolved/non-runtime dependencies: {extra}")
        dependency_count = len(expected)

    return {
        "components": len(components),
        "artifacts": len(seen_artifacts),
        "documents": document_count,
        "indexBytes": index_bytes,
        "maxDocumentBytes": max_document_bytes,
        "dependencyCount": dependency_count,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets-root", default="app/src/main/assets", help="assets directory containing third_party/index.json")
    parser.add_argument("--dependencies", default=None, help="optional Gradle :app:dependencies report for exact coverage")
    args = parser.parse_args(argv)
    try:
        summary = verify_index(args.assets_root, args.dependencies)
    except VerifyError as exc:
        print(f"::error::third-party license check failed: {exc}", file=sys.stderr)
        return 1
    details = (
        f"components={summary['components']} artifacts={summary['artifacts']} "
        f"documents={summary['documents']} indexBytes={summary['indexBytes']} "
        f"maxDocumentBytes={summary['maxDocumentBytes']}"
    )
    if summary["dependencyCount"] is not None:
        details += f" resolvedDependencies={summary['dependencyCount']}"
    print(f"third-party license check passed: {details}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
