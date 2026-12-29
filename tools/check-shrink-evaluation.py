#!/usr/bin/env python3
"""Static APK/ELF/DEX checks and zip byte comparison for Shrink evaluation; not runtime verification."""
import glob, hashlib, json, os, re, struct, sys, zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT, EVAL = Path.cwd(), Path.cwd() / "evaluation"
REQUIRED_NATIVE_LIB = "lib/arm64-v8a/libandroidx.graphics.path.so"
FORBIDDEN_NATIVE_LIB = "libshixin.so"
ASSET_PREFIX = "assets/licenses/coui-load-older/"
ASSET_COUNT = 3
SERVICE_PROVIDER_SUFFIX = "services/javax.mail.Provider"
REQUIRED = [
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

DEX_HEADER_SIZE = 0x70
MAX_DEX_ENTRY_BYTES = 256 * 1024 * 1024
MAIN_ACTIVITY_CLASS = "app.shixin.mail.MainActivity"
MAPPING_EVIDENCE = "static_dex_structure_and_class_mapping_not_runtime"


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


def validate_elf64_aarch64(data, label):
    require(len(data) >= 64, f"{label}: truncated ELF header ({len(data)} bytes)")
    require(data[:4] == b"\x7fELF", f"{label}: invalid ELF magic {data[:4]!r}")
    require(data[4] == 2, f"{label}: expected ELF64 (EI_CLASS={data[4]})")
    require(data[5] == 1, f"{label}: expected little-endian ELF (EI_DATA={data[5]})")
    machine = struct.unpack_from("<H", data, 18)[0]
    require(machine == 183, f"{label}: expected AArch64 e_machine=183, got {machine}")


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
        forbidden = sorted(n for n in names if FORBIDDEN_NATIVE_LIB in n.split("/"))
        require(not forbidden, f"{path.name} must not contain {FORBIDDEN_NATIVE_LIB} anywhere: {', '.join(forbidden[:5])}")
        require(REQUIRED_NATIVE_LIB in name_set, f"{path.name} missing {REQUIRED_NATIVE_LIB}")
        bad_abis = [n for n in lib_entries if not n.startswith("lib/arm64-v8a/")]
        require(not bad_abis, f"{path.name} contains non-arm64-v8a lib entries: {', '.join(bad_abis[:5])}")
        native_libraries = {}
        for name in sorted(lib_entries):
            info = archive.getinfo(name)
            require(not info.is_dir(), f"{path.name}: unexpected lib directory entry {name}")
            data = archive.read(name)
            validate_elf64_aarch64(data, f"{path.name}!/{name}")
            native_libraries[name] = hashlib.sha256(data).hexdigest()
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
        "requiredNativeLibraryPresent": REQUIRED_NATIVE_LIB,
        "requiredAssetsPresent": assets,
        "serviceProviderEntries": service_paths,
        "protectedEntryHashes": protected,
        "nativeLibraries": native_libraries,
        "libAbis": lib_abis,
    }


def verify_apk_pair(base, cand):
    base_libs, cand_libs = base["nativeLibraries"], cand["nativeLibraries"]
    require(set(base_libs) == set(cand_libs),
            f"native library sets differ: baseline={sorted(base_libs)} candidate={sorted(cand_libs)}")
    for name in sorted(base_libs):
        require(base_libs[name] == cand_libs[name],
                f"native library sha256 differs for {name}: baseline={base_libs[name]} candidate={cand_libs[name]}")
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
    return {"nativeLibrariesHashEqual": True, "nativeLibrariesCompared": sorted(base_libs),
            "libAbisOnlyArm64V8a": True, "protectedEntriesHashEqual": True,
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


class DexFile:
    def __init__(self, data, label):
        self.data = data
        self.label = label
        self.size = len(data)
        if self.size < DEX_HEADER_SIZE:
            fail(f"{label}: truncated DEX file ({self.size} bytes)")
        magic = data[:8]
        if magic.startswith(b"cdex"):
            fail(f"{label}: compact dex (cdex) is not supported")
        if not (magic[:4] == b"dex\n" and magic[4:7].isdigit() and magic[7] == 0):
            fail(f"{label}: unsupported DEX magic {magic!r}")
        file_size = self.u4(32, "header file_size")
        require(file_size == self.size, f"{label}: header file_size={file_size} != actual {self.size}")
        require(self.u4(36, "header header_size") >= DEX_HEADER_SIZE, f"{label}: invalid header_size")
        require(self.u4(40, "header endian_tag") == 0x12345678, f"{label}: unsupported endian_tag")
        self.string_ids_size = self.u4(56, "string_ids_size")
        self.string_ids_off = self.u4(60, "string_ids_off")
        self.type_ids_size = self.u4(64, "type_ids_size")
        self.type_ids_off = self.u4(68, "type_ids_off")
        proto_ids_size = self.u4(72, "proto_ids_size")
        proto_ids_off = self.u4(76, "proto_ids_off")
        method_ids_size = self.u4(88, "method_ids_size")
        method_ids_off = self.u4(92, "method_ids_off")
        self.class_defs_size = self.u4(96, "class_defs_size")
        self.class_defs_off = self.u4(100, "class_defs_off")
        self._validate_table(self.string_ids_off, self.string_ids_size, 4, "string_ids")
        self._validate_table(self.type_ids_off, self.type_ids_size, 4, "type_ids")
        self._validate_table(proto_ids_off, proto_ids_size, 12, "proto_ids")
        self._validate_table(method_ids_off, method_ids_size, 8, "method_ids")
        self._validate_table(self.class_defs_off, self.class_defs_size, 32, "class_defs")

    def require_range(self, off, size, what):
        if not isinstance(off, int) or not isinstance(size, int) or off < 0 or size < 0 or off > self.size or size > self.size - off:
            fail(f"{self.label}: {what} out of bounds offset={off} size={size} file_size={self.size}")

    def u4(self, off, what):
        self.require_range(off, 4, what)
        return struct.unpack_from("<I", self.data, off)[0]

    def uleb128(self, off, what):
        value, pos = 0, off
        for i in range(5):
            self.require_range(pos, 1, what)
            byte = self.data[pos]
            pos += 1
            value |= (byte & 0x7f) << (7 * i)
            if not (byte & 0x80):
                require(value <= 0xffffffff, f"{self.label}: {what} uleb128 exceeds u32 at {off}")
                return value, pos
        fail(f"{self.label}: {what} uleb128 exceeds 5 bytes at {off}")

    def _validate_table(self, off, count, width, name):
        if count == 0:
            return
        require(off >= DEX_HEADER_SIZE, f"{self.label}: {name}_off={off} overlaps DEX header")
        self.require_range(off, count * width, f"{name} table")

    def _string_data_pos(self, idx, what):
        if not isinstance(idx, int) or idx < 0 or idx >= self.string_ids_size:
            fail(f"{self.label}: {what} string_idx={idx} out of bounds (size={self.string_ids_size})")
        off = self.u4(self.string_ids_off + idx * 4, f"{what} string_id")
        if off < DEX_HEADER_SIZE or off >= self.size:
            fail(f"{self.label}: {what} string_data_off={off} out of bounds")
        _, pos = self.uleb128(off, f"{what} string_data utf16_size")
        return pos

    def string_is(self, idx, expected, what):
        pos = self._string_data_pos(idx, what)
        end = pos + len(expected)
        self.require_range(pos, len(expected) + 1, f"{what} string_data")
        return self.data.startswith(expected, pos, end) and self.data[end] == 0

    def type_is(self, type_idx, expected, what):
        if not isinstance(type_idx, int) or type_idx < 0 or type_idx >= self.type_ids_size:
            fail(f"{self.label}: {what} type_idx={type_idx} out of bounds (size={self.type_ids_size})")
        desc_idx = self.u4(self.type_ids_off + type_idx * 4, f"{what} type_id")
        return self.string_is(desc_idx, expected, f"{what} descriptor")

    def class_def(self, idx):
        base = self.class_defs_off + idx * 32
        class_idx = self.u4(base, f"class_def[{idx}].class_idx")
        class_data_off = self.u4(base + 24, f"class_def[{idx}].class_data_off")
        return class_idx, class_data_off

    def find_class(self, descriptor_bytes, what):
        matches = []
        for idx in range(self.class_defs_size):
            class_idx, class_data_off = self.class_def(idx)
            if class_idx >= self.type_ids_size:
                fail(f"{self.label}: class_def[{idx}] class_idx={class_idx} out of bounds")
            if self.type_is(class_idx, descriptor_bytes, f"class_def[{idx}]"):
                matches.append((class_idx, class_data_off))
        if len(matches) > 1:
            fail(f"{self.label}: duplicate class definition for {what}")
        return matches[0] if matches else None

def verify_seeds():
    path = EVAL / "mapping" / "seeds.txt"
    require(path.is_file() and path.stat().st_size > 0, f"missing or empty seeds.txt at {path}")
    try:
        with path.open("r", encoding="utf-8") as stream:
            entries = [line.strip() for line in stream if line.strip() and not line.lstrip().startswith("#")]
    except (OSError, UnicodeDecodeError) as exc:
        fail(f"cannot read seeds.txt at {path}: {exc}")
    require(entries, f"seeds.txt has no entries at {path}")
    return len(entries)


def mapping_class_rhs(path, original):
    matches = []
    try:
        with path.open("r", encoding="utf-8", errors="replace") as stream:
            for raw in stream:
                line = raw.strip()
                if not line or line.startswith("#"):
                    continue
                m = re.match(r"^(\S+) -> (\S+):$", line)
                if m and m.group(1) == original:
                    matches.append(m.group(2))
    except OSError as exc:
        fail(f"cannot read mapping.txt at {path}: {exc}")
    require(len(matches) == 1,
            f"mapping.txt must contain exactly one class line for {original}, found {len(matches)}")
    mapped = matches[0]
    require(re.fullmatch(r"[A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)*", mapped),
            f"mapping class RHS for {original} is invalid: {mapped!r}")
    return mapped


def verify_candidate_dex_main_activity(path, mapped_class):
    require(path.is_file(), f"missing candidate APK {path}")
    descriptor_text = "L" + mapped_class.replace(".", "/") + ";"
    descriptor = descriptor_text.encode("ascii")
    matches = []
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        dex_entries = sorted(n for n in names if re.fullmatch(r"classes\d*\.dex", n))
        require(dex_entries, f"{path.name}: missing classes*.dex entries")
        for entry in dex_entries:
            info = archive.getinfo(entry)
            require(info.file_size <= MAX_DEX_ENTRY_BYTES,
                    f"{path.name}!/{entry}: DEX entry too large ({info.file_size} bytes)")
            with archive.open(info) as stream:
                data = stream.read(MAX_DEX_ENTRY_BYTES + 1)
            require(len(data) == info.file_size,
                    f"{path.name}!/{entry}: read {len(data)} bytes, expected {info.file_size}")
            require(len(data) <= MAX_DEX_ENTRY_BYTES,
                    f"{path.name}!/{entry}: DEX entry exceeds {MAX_DEX_ENTRY_BYTES} bytes")
            dex = DexFile(data, f"{path.name}!/{entry}")
            loc = dex.find_class(descriptor, mapped_class)
            if loc is not None:
                class_idx, class_data_off = loc
                matches.append({"dex": entry, "classIdx": class_idx,
                                "classDataOff": class_data_off, "classDescriptor": descriptor_text})
    require(len(matches) == 1,
            f"{path.name}: expected exactly one DEX declaration of mapped MainActivity {mapped_class}, found {len(matches)}")
    return {"dexEntries": dex_entries, "declaration": matches[0]}


def verify_mapping(candidate_apk):
    path = EVAL / "mapping" / "mapping.txt"
    require(path.is_file() and path.stat().st_size > 0, f"missing or empty mapping.txt at {path}")
    mapped = mapping_class_rhs(path, MAIN_ACTIVITY_CLASS)
    seeds = verify_seeds()
    dex = verify_candidate_dex_main_activity(candidate_apk, mapped)
    return {
        "mappingTxt": "evaluation/mapping/mapping.txt",
        "seedsTxt": "evaluation/mapping/seeds.txt",
        "mainActivityClass": MAIN_ACTIVITY_CLASS,
        "mappedMainActivityClass": mapped,
        "mappedMainActivityDescriptor": dex["declaration"]["classDescriptor"],
        "seedsNonEmpty": True,
        "seedsEntries": seeds,
        "dexEntries": dex["dexEntries"],
        "mainActivityDeclaration": dex["declaration"],
        "scope": MAPPING_EVIDENCE,
    }


def main():
    EVAL.mkdir(parents=True, exist_ok=True)
    junit, scale = verify_junit(), verify_scale()
    base, cand = apk_summary(EVAL / "baseline.apk"), apk_summary(EVAL / "shrunk-unsigned.apk")
    protected = verify_apk_pair(base, cand)
    mapping = verify_mapping(EVAL / "shrunk-unsigned.apk")
    reductions = {
        "fileBytes": reduction(base["fileBytes"], cand["fileBytes"]),
        "compressedTotalBytes": reduction(base["compressedTotalBytes"], cand["compressedTotalBytes"]),
        "uncompressedTotalBytes": reduction(base["uncompressedTotalBytes"], cand["uncompressedTotalBytes"]),
        "categories": category_reductions(base["categories"], cand["categories"]),
    }
    commit = os.environ.get("GITHUB_SHA")
    report = {
        "schemaVersion": 2,
        "scope": "static_checks_apk_zip_elf_header_and_dex_structure_comparison",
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
            "native_libraries_are_static_elf_header_checks_only",
            "no_native_runtime_verification",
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
    print(f"Mapping evidence: mappedMainActivity={mapping['mappedMainActivityClass']} dexEntries={mapping['dexEntries']}; wrote {out}")


if __name__ == "__main__":
    main()
