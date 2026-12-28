#!/usr/bin/env python3
"""Static checks and APK zip byte comparison for Shrink evaluation; not runtime verification."""
import glob, hashlib, json, os, re, sys, zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT, EVAL = Path.cwd(), Path.cwd() / "evaluation"
JNI_SO = "lib/arm64-v8a/libshixin.so"
ASSET_PREFIX = "assets/licenses/coui-load-older/"
ASSET_COUNT = 3
SERVICE_PROVIDER_SUFFIX = "services/javax.mail.Provider"
REQUIRED = [
    "lib/arm64-v8a/libshixin.so",
    "META-INF/javamail.default.providers",
    "META-INF/javamail.default.address.map",
    "META-INF/javamail.charset.map",
    "META-INF/mailcap",
    "META-INF/mailcap.default",
    "META-INF/mimetypes.default",
]
SCENARIOS = ["first_screen_50", "full_pagination", "subject_aggregation", "vip_filter",
             "source_update", "fulltext_search", "render_cache_budget"]
SIZES = [100, 1000, 5000]


def fail(msg):
    sys.exit(f"::error::Shrink evaluation check failed: {msg}")


def require(ok, msg):
    if not ok:
        fail(msg)


def read_int(path):
    require(path.is_file() and path.read_text().strip().isdigit(), f"missing or invalid integer file {path}")
    return int(path.read_text().strip())


def sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def verify_junit():
    expected = {}
    sources = [*(ROOT / "app/src/test").rglob("*.kt"), *(ROOT / "app/src/test").rglob("*.java")]
    for path in sorted(sources):
        text = path.read_text(encoding="utf-8")
        count = len(re.findall(r"@(?:org\.junit\.)?Test\b", text))
        if not count:
            continue
        m = re.search(r"^\s*package\s+([\w.]+)", text, re.M)
        require(m, f"no package declaration in {path}")
        suite = f"{m.group(1)}.{path.stem}"
        require(suite not in expected, f"duplicate test source suite {suite}")
        expected[suite] = count
    require(expected, "no @Test methods found in app/src/test")
    xml_files = sorted(glob.glob(str(ROOT / "app/build/test-results/testDebugUnitTest/TEST-app.shixin.mail.*.xml")))
    require(xml_files, "no JUnit XML files found (test task may be NO-SOURCE)")
    seen, total = {}, 0
    for path in xml_files:
        root = ET.parse(path).getroot()
        name = root.get("name", "")
        require(root.tag == "testsuite" and name in expected and os.path.basename(path) == f"TEST-{name}.xml",
                f"{path}: unexpected suite/root {root.tag} {name!r}")
        require(name not in seen, f"duplicate JUnit XML suite {name}")
        attrs = {k: root.get(k) for k in ("tests", "skipped", "errors", "failures")}
        require(all(v is not None and v.isdigit() for v in attrs.values()), f"{name}: invalid counters {attrs}")
        cases = root.findall("testcase")
        require(int(attrs["tests"]) == expected[name] == len(cases),
                f"{name}: @Test={expected[name]} tests={attrs['tests']} testcases={len(cases)}")
        require(all(int(attrs[k]) == 0 for k in ("skipped", "errors", "failures")), f"{name}: non-zero counters {attrs}")
        case_names = [case.get("name") for case in cases]
        require(all(case_names) and len(case_names) == len(set(case_names)), f"{name}: duplicate or missing testcase names")
        for case in cases:
            bad = [c.tag for c in case if c.tag in ("failure", "error", "skipped")]
            require(not bad, f"{name}.{case.get('name', '?')}: {','.join(bad)}")
        seen[name], total = expected[name], total + expected[name]
    missing = sorted(set(expected) - set(seen))
    require(not missing, f"missing JUnit XML for test sources: {', '.join(missing)}")
    required = "app.shixin.mail.InboxScaleEvaluationTest"
    require(required in seen, f"missing required suite {required}")
    return {"suites": len(seen), "tests": total, "requiredSuite": required, "perSuite": seen}


def verify_scale():
    path = EVAL / "inbox-scale.json"
    require(path.is_file(), f"missing scale report {path}")
    try:
        report = json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        fail(f"invalid scale JSON {path}: {exc}")
    config, cases = report.get("config"), report.get("cases")
    require(isinstance(config, dict), f"scale config missing or invalid: {config!r}")
    require(report.get("schemaVersion") == 1, f"scale schemaVersion={report.get('schemaVersion')!r}")
    require(isinstance(config.get("sizes"), list) and config.get("sizes") == SIZES,
            f"scale sizes mismatch: {config.get('sizes')!r}")
    require(type(config.get("warmups")) is int and config.get("warmups") == 1,
            f"scale warmups must be integer 1: {config.get('warmups')!r}")
    require(type(config.get("samples")) is int and config.get("samples") == 3,
            f"scale samples must be integer 3: {config.get('samples')!r}")
    require(type(config.get("pageSize")) is int and config.get("pageSize") == 50,
            f"scale pageSize must be integer 50: {config.get('pageSize')!r}")
    expected_commit = os.environ.get("GITHUB_SHA")
    require(isinstance(expected_commit, str) and expected_commit, "GITHUB_SHA is not set")
    require(report.get("commit") == expected_commit,
            f"scale report commit={report.get('commit')!r} does not equal GITHUB_SHA={expected_commit!r}")
    require(len(SCENARIOS) == 7 and len(SIZES) == 3, "scale scenario/size constants are not 7*3")
    require(isinstance(cases, list) and len(cases) == len(SIZES) * len(SCENARIOS),
            f"scale must contain exactly {len(SIZES) * len(SCENARIOS)} cases, got {len(cases) if isinstance(cases, list) else cases!r}")
    seen = set()
    for case in cases:
        require(isinstance(case, dict), f"scale case is not an object: {case!r}")
        key = (case.get("size"), case.get("scenario"))
        require(type(key[0]) is int and key[0] in SIZES and isinstance(key[1], str) and key[1] in SCENARIOS,
                f"invalid scale case key {key!r}")
        require(key not in seen, f"duplicate scale case {key}")
        seen.add(key)
        samples = case.get("samplesNs")
        require(isinstance(samples, list) and len(samples) == 3 and all(type(x) is int and x > 0 for x in samples),
                f"scale case {key} lacks 3 positive integer samples: {samples!r}")
        ordered = sorted(samples)
        for field, expected in (("minNs", ordered[0]), ("medianNs", ordered[1]), ("maxNs", ordered[2])):
            value = case.get(field)
            require(type(value) is int and value > 0 and value == expected,
                    f"scale case {key} {field}={value!r} must strictly equal sorted(samples) value {expected!r}")
        require(isinstance(case.get("counters"), dict), f"scale case {key} missing counters")
    want = {(size, scenario) for size in SIZES for scenario in SCENARIOS}
    require(seen == want, f"scale cases mismatch: missing={sorted(want - seen)} extra={sorted(seen - want)}")
    return {
        "schemaVersion": 1,
        "sizes": SIZES,
        "scenarios": SCENARIOS,
        "samplesPerCase": 3,
        "warmups": 1,
        "pageSize": 50,
        "commit": expected_commit,
        "caseCount": len(cases),
        "minimumCasesRequired": len(SIZES) * len(SCENARIOS),
        "scenarioCountPerSize": len(SCENARIOS),
        "scope": "unshrunk_pure_jvm_not_r8_before_after",
        "isR8BeforeAfter": False,
        "isShrunk": False,
    }


def apk_summary(path):
    require(path.is_file(), f"missing APK {path}")
    with zipfile.ZipFile(path) as archive:
        infos = archive.infolist()
        names = [info.filename for info in infos]
        require(len(names) == len(set(names)), f"{path.name}: duplicate zip entries")
        name_set = set(names)
        service_paths = sorted(n for n in names if n == SERVICE_PROVIDER_SUFFIX or n.endswith("/" + SERVICE_PROVIDER_SUFFIX))
        require(service_paths, f"{path.name} missing {SERVICE_PROVIDER_SUFFIX} entry")
        lib_entries = [n for n in names if n.startswith("lib/")]
        require(JNI_SO in name_set, f"{path.name} missing {JNI_SO}")
        bad_abis = [n for n in lib_entries if not n.startswith("lib/arm64-v8a/")]
        require(not bad_abis, f"{path.name} contains non-arm64-v8a lib entries: {', '.join(bad_abis[:5])}")
        assets = sorted(n for n in names if n.startswith(ASSET_PREFIX))
        require(len(assets) == ASSET_COUNT and all(n != ASSET_PREFIX and not n.endswith("/") for n in assets),
                f"{path.name} requires exactly {ASSET_COUNT} files under {ASSET_PREFIX}, found {assets}")
        missing = [n for n in REQUIRED if n not in name_set]
        require(not missing, f"{path.name} missing required entries: {', '.join(missing)}")
        protected = {}
        for name in REQUIRED + assets + service_paths:
            data = archive.read(name)
            protected[name] = {"bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}
        cats = {k: {"entries": 0, "compressedBytes": 0, "uncompressedBytes": 0}
                for k in ("dex", "res", "native", "metadata", "other")}
        for info in infos:
            n = info.filename
            k = ("dex" if n.endswith(".dex") else "res" if n.startswith("res/") else
                 "native" if n.startswith("lib/") else "metadata" if n.startswith("META-INF/") else "other")
            cats[k]["entries"] += 1
            cats[k]["compressedBytes"] += info.compress_size
            cats[k]["uncompressedBytes"] += info.file_size
        compressed_total = sum(info.compress_size for info in infos)
        uncompressed_total = sum(info.file_size for info in infos)
        lib_abis = sorted({n.split("/")[1] for n in lib_entries if len(n.split("/")) > 2})
    return {
        "file": path.name,
        "sha256": sha256(path),
        "fileBytes": path.stat().st_size,
        "entries": len(infos),
        "compressedTotalBytes": compressed_total,
        "uncompressedTotalBytes": uncompressed_total,
        "categories": cats,
        "requiredEntriesPresent": REQUIRED,
        "requiredAssetsPresent": assets,
        "serviceProviderEntries": service_paths,
        "protectedEntryHashes": protected,
        "jniLibSha256": protected[JNI_SO]["sha256"],
        "libAbis": lib_abis,
    }


def verify_apk_pair(base, cand):
    require(base["jniLibSha256"] == cand["jniLibSha256"],
            "JNI so sha256 must be equal: baseline=%s candidate=%s" % (base["jniLibSha256"], cand["jniLibSha256"]))
    require(base["requiredAssetsPresent"] == cand["requiredAssetsPresent"],
            f"asset sets differ: baseline={base['requiredAssetsPresent']} candidate={cand['requiredAssetsPresent']}")
    require(base["serviceProviderEntries"] == cand["serviceProviderEntries"],
            f"service provider paths differ: baseline={base['serviceProviderEntries']} candidate={cand['serviceProviderEntries']}")
    require(base["libAbis"] == ["arm64-v8a"] and cand["libAbis"] == ["arm64-v8a"],
            f"lib ABIs must be only arm64-v8a: baseline={base['libAbis']} candidate={cand['libAbis']}")
    names = sorted(set(base["protectedEntryHashes"]) | set(cand["protectedEntryHashes"]))
    require(set(base["protectedEntryHashes"]) == set(cand["protectedEntryHashes"]),
            "protected entry sets differ between baseline and candidate")
    for name in names:
        b, c = base["protectedEntryHashes"][name], cand["protectedEntryHashes"][name]
        require(b["sha256"] == c["sha256"], f"protected entry bytes sha256 differs for {name}: {b['sha256']} != {c['sha256']}")
        require(b["bytes"] == c["bytes"], f"protected entry byte size differs for {name}: {b['bytes']} != {c['bytes']}")
    return {"jniLibSha256Equal": True, "libAbisOnlyArm64V8a": True, "protectedEntriesHashEqual": True,
            "comparedEntries": names}


def reduction(base_value, cand_value):
    diff = base_value - cand_value
    return {"baseline": base_value, "candidate": cand_value, "reductionBytes": diff,
            "reductionRatio": None if base_value == 0 else round(diff / base_value, 8)}


def category_reductions(base_cats, cand_cats):
    out = {}
    for key in sorted(base_cats):
        out[key] = {
            "uncompressedBytes": reduction(base_cats[key]["uncompressedBytes"], cand_cats[key]["uncompressedBytes"]),
            "compressedBytes": reduction(base_cats[key]["compressedBytes"], cand_cats[key]["compressedBytes"]),
        }
    return out


def verify_mapping():
    path = EVAL / "mapping/mapping.txt"
    require(path.is_file() and path.stat().st_size > 0, f"missing or empty mapping.txt at {path}")
    wanted = {
        "app.shixin.mail.MainActivity": ["int pageSize(int)"],
        "app.shixin.mail.AttachmentPolicy": ["int remaining(long,int,int)", "int incomingLimit()"],
    }
    found, class_seen, current = {cls: [] for cls in wanted}, set(), None
    for raw in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        m = re.match(r"^(\S+) -> (\S+):$", line)
        if m:
            original, mapped = m.group(1), m.group(2)
            if original in wanted:
                require(mapped == original,
                        f"mapping class RHS for {original} is {mapped!r}; expected original FQCN {original!r}")
                class_seen.add(original)
                current = original
            else:
                current = None
            continue
        if current:
            mm = re.match(r"^(.*?)\s+->\s+(\S+)$", line)
            if not mm:
                continue
            decl = re.sub(r"\s*,\s*", ",", mm.group(1).strip())
            decl = re.sub(r"^(?:\d+:\d+:)+", "", decl).strip()
            mapped_name = mm.group(2).strip()
            for sig in wanted[current]:
                if decl != sig:
                    continue
                name_match = re.search(r"([A-Za-z_$][\w$]*)\s*\([^)]*\)$", decl)
                require(name_match, f"cannot parse method name from signature {decl!r}")
                original_name = name_match.group(1)
                require(mapped_name == original_name,
                        f"mapping method RHS for {current}.{sig} is {mapped_name!r}; expected original name {original_name!r}")
                found[current].append(sig)
    for cls, signatures in wanted.items():
        require(cls in class_seen, f"mapping.txt lacks class line {cls} -> {cls}:")
        for sig in signatures:
            require(sig in found[cls], f"mapping.txt lacks verified {cls}.{sig} -> original method name")
    method_names = {}
    for cls, signatures in found.items():
        method_names[cls] = sorted({re.search(r"([A-Za-z_$][\w$]*)\s*\(", sig).group(1) for sig in signatures})
    return {
        "mappingTxt": "evaluation/mapping/mapping.txt",
        "jniEvidence": method_names,
        "signatures": {cls: sorted(set(signatures)) for cls, signatures in found.items()},
        "classRhsOriginal": {cls: cls in class_seen for cls in wanted},
        "methodRhsOriginal": {cls: sorted(set(found[cls])) for cls in wanted},
        "scope": "static_mapping_file_evidence_only_not_runtime_verification",
    }


def main():
    EVAL.mkdir(parents=True, exist_ok=True)
    junit, scale = verify_junit(), verify_scale()
    base, cand = apk_summary(EVAL / "baseline.apk"), apk_summary(EVAL / "shrunk-unsigned.apk")
    protected = verify_apk_pair(base, cand)
    mapping = verify_mapping()
    reductions = {
        "fileBytes": reduction(base["fileBytes"], cand["fileBytes"]),
        "compressedTotalBytes": reduction(base["compressedTotalBytes"], cand["compressedTotalBytes"]),
        "uncompressedTotalBytes": reduction(base["uncompressedTotalBytes"], cand["uncompressedTotalBytes"]),
        "categories": category_reductions(base["categories"], cand["categories"]),
    }
    commit = os.environ.get("GITHUB_SHA")
    report = {
        "schemaVersion": 1,
        "scope": "static_checks_and_apk_zip_byte_comparison",
        "commit": commit,
        "buildSeconds": {
            "baseline": read_int(EVAL / "baseline-build-seconds.txt"),
            "candidate": read_int(EVAL / "candidate-build-seconds.txt"),
        },
        "buildTimeComparison": {
            "comparability": "non-comparable_wall_time",
            "status": "non-comparable_wall_time",
            "taskSets": {
                "baseline": [":app:testDebugUnitTest", ":app:assembleRelease"],
                "candidate": [":app:assembleRelease"],
            },
            "explanation": ("Wall-clock build seconds are non-comparable_wall_time: baseline runs "
                            ":app:testDebugUnitTest plus :app:assembleRelease, candidate runs only :app:assembleRelease."),
        },
        "scaleScope": {
            "shrunk": False,
            "runtime": "pure_jvm",
            "isR8BeforeAfter": False,
            "explanation": "Inbox scale benchmark is unshrunk pure JVM, not an R8 before/after runtime comparison.",
        },
        "junit": junit,
        "scale": scale,
        "apkComparison": {
            "baseline": base,
            "candidate": cand,
            "protectedComparison": protected,
            "reductions": reductions,
            "fileBytesReduction": reductions["fileBytes"],
        },
        "mappingEvidence": mapping,
        "limitations": [
            "no_device_verification",
            "no_real_account_verification",
            "no_r8_runtime_verification",
            "mapping_evidence_is_static_only",
            "non-comparable_wall_time_due_to_different_task_sets",
            "scale_is_unshrunk_pure_jvm_not_r8_before_after",
        ],
    }
    out = EVAL / "shrink-evaluation-report.json"
    out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Verified {junit['suites']} JUnit suites / {junit['tests']} tests; scale={scale['caseCount']} cases x 3 positive samples")
    print(f"Baseline sha256={base['sha256']} fileBytes={base['fileBytes']} compressed={base['compressedTotalBytes']} bytes")
    print(f"Candidate sha256={cand['sha256']} fileBytes={cand['fileBytes']} compressed={cand['compressedTotalBytes']} bytes")
    print("Build time status=non-comparable_wall_time; taskSets baseline=:app:testDebugUnitTest,:app:assembleRelease candidate=:app:assembleRelease")
    print(f"File bytes reduction={reductions['fileBytes']['reductionBytes']} ratio={reductions['fileBytes']['reductionRatio']}")
    print(f"Mapping evidence={mapping['jniEvidence']}; wrote {out}")


if __name__ == "__main__":
    main()
