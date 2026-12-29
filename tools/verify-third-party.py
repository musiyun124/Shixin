#!/usr/bin/env python3
"""Static checks for app/src/main/assets/third_party/index.json and its documents.

This verifies the offline index contract, document paths/sizes/UTF-8, and
(optionally) exact coverage of resolved release runtime dependencies parsed
from a Gradle :app:dependencies report. It does not verify runtime behavior or
grant any legal conclusion.
"""
import argparse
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
COORDINATE_RE = re.compile(r"^[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+-]+$")
TREE_LINE_RE = re.compile(r"[+\\]--- ([^\s]+)(.*)$")
ARROW_RE = re.compile(r"-> ([^\s(]+)")
CONSTRAINT_MARKER = "(c)"


class VerifyError(Exception):
    pass


def _require(condition, message):
    if not condition:
        raise VerifyError(message)


def parse_gradle_dependencies(text):
    """Return the set of resolved runtime coordinates from a Gradle tree report.

    Constraint-only lines marked (c) are skipped. BOM/platform coordinates
    (artifactId ending in -bom) are also skipped because they are not runtime
    artifacts. Resolution arrows (a:b:1 -> a:b:2) select the resolved version.
    """
    resolved = {}
    for line in text.splitlines():
        match = TREE_LINE_RE.search(line)
        if not match:
            continue
        coordinate = match.group(1)
        rest = match.group(2)
        parts = coordinate.split(":")
        if len(parts) < 3:
            continue
        if CONSTRAINT_MARKER in rest:
            continue
        group, artifact, version = parts[:3]
        arrow = ARROW_RE.search(rest)
        if arrow:
            target = arrow.group(1)
            target_parts = target.split(":")
            if len(target_parts) >= 3:
                coordinate = ":".join(target_parts[:3])
            else:
                coordinate = f"{group}:{artifact}:{target}"
        else:
            coordinate = f"{group}:{artifact}:{version}"
        resolved[(group, artifact)] = coordinate
    return {
        coordinate
        for coordinate in resolved.values()
        if not coordinate.split(":")[1].endswith("-bom")
    }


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
            _require(isinstance(coordinate, str) and COORDINATE_RE.match(coordinate), f"{label}: invalid artifact coordinate {coordinate!r}")
            _require(coordinate not in seen_artifacts, f"duplicate artifact {coordinate} in {label} and {seen_artifacts.get(coordinate)}")
            _require(not coordinate.split(":")[1].endswith("-bom"), f"{label}: BOM/platform coordinate must not be listed as runtime artifact: {coordinate}")
            seen_artifacts[coordinate] = label
        documents = component["documents"]
        _require(isinstance(documents, list) and documents, f"{label}: documents must be a non-empty list")
        for doc_idx, document in enumerate(documents):
            dlabel = f"{label}.documents[{doc_idx}]"
            _require(isinstance(document, dict), f"{dlabel} must be an object")
            _require(set(document.keys()) == {"title", "assetPath"}, f"{dlabel} must contain exactly title and assetPath")
            _require(isinstance(document["title"], str) and document["title"].strip(), f"{dlabel}.title must be a non-empty string")
            target = _safe_document_path(assets_root, document["assetPath"])
            _require(target.is_file(), f"{dlabel}: missing asset {document['assetPath']}")
            size = target.stat().st_size
            _require(0 < size <= MAX_DOCUMENT_BYTES, f"{dlabel}: asset size out of range ({size} bytes): {document['assetPath']}")
            try:
                target.read_text(encoding="utf-8")
            except UnicodeDecodeError as exc:
                raise VerifyError(f"{dlabel}: asset is not valid UTF-8: {document['assetPath']} ({exc})")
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
        "/tree/v17.0.2" in coui["projectUrl"],
        "COUI-Kit projectUrl must pin the versioned v17.0.2 source tree",
    )

    mail = by_name.get("Jakarta Mail for Android")
    _require(mail is not None, "missing Jakarta Mail for Android component")
    _require(
        mail["artifacts"] == ["com.sun.mail:android-mail:1.6.7"],
        "Jakarta Mail for Android must contain only com.sun.mail:android-mail:1.6.7",
    )
    _require(
        "Eclipse Public License" in mail["license"] and "Classpath" in mail["license"],
        "Jakarta Mail for Android must retain EPL/GPL Classpath license",
    )
    activation = by_name.get("Jakarta Activation for Android")
    _require(activation is not None, "missing Jakarta Activation for Android component")
    _require(
        activation["artifacts"] == ["com.sun.mail:android-activation:1.6.7"],
        "Jakarta Activation for Android must contain only com.sun.mail:android-activation:1.6.7",
    )
    _require(
        "Eclipse Distribution License" in activation["license"] and "BSD-3-Clause" in activation["license"],
        "Jakarta Activation must declare Eclipse Distribution License v1.0 (BSD-3-Clause)",
    )
    activation_paths = {document["assetPath"] for document in activation["documents"]}
    for required in (
        "third_party/licenses/javamail/EDL-1.0.txt",
        "third_party/licenses/javamail/activation-ATTRIBUTION.md",
    ):
        _require(required in activation_paths, f"Jakarta Activation must reference {required}")

    kotlin = by_name.get("Kotlin Stdlib")
    _require(kotlin is not None, "missing Kotlin Stdlib component")
    _require(
        "/tree/v2.4.20" in kotlin["projectUrl"],
        "Kotlin Stdlib projectUrl must pin the v2.4.20 tag",
    )
    kotlin_paths = {document["assetPath"] for document in kotlin["documents"]}
    for required in (
        "third_party/licenses/kotlin/COPYRIGHT.txt",
        "third_party/licenses/kotlin/README.md",
        "third_party/licenses/kotlin/gwt_license.txt",
        "third_party/licenses/kotlin/guava_license.txt",
        "third_party/licenses/kotlin/threetenbp_license.txt",
        "third_party/licenses/kotlin/boost_LICENSE.txt",
        "third_party/licenses/kotlin/ATTRIBUTION.md",
    ):
        _require(required in kotlin_paths, f"Kotlin Stdlib must reference {required}")

    jackson = by_name.get("Jackson Core")
    _require(jackson is not None, "missing Jackson Core component")
    jackson_paths = {document["assetPath"] for document in jackson["documents"]}
    for required in (
        "third_party/licenses/jackson-core/FastDoubleParser-BSL-1.0.txt",
        "third_party/licenses/jackson-core/FastDoubleParser-BSL-ATTRIBUTION.md",
    ):
        _require(required in jackson_paths, f"Jackson Core must reference {required}")
    _require(
        "Boost Software License 1.0" in jackson["license"],
        "Jackson Core license must include FastDoubleParser BSL-1.0",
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
