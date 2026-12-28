#!/usr/bin/env python3
"""Regression tests for the static DEX checks in tools/check-shrink-evaluation.py.

These tests only inspect the real CI fixture evaluation/shrunk-unsigned.apk; they
never install, launch, or execute the APK or its JNI library.
"""
import importlib.util
import io
import re
import struct
import sys
import unittest
import zipfile
from contextlib import redirect_stdout
from functools import lru_cache
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
CHECKER_PATH = REPO_ROOT / "tools" / "check-shrink-evaluation.py"
FIXTURE = REPO_ROOT / "evaluation" / "shrunk-unsigned.apk"


def _load_checker():
    spec = importlib.util.spec_from_file_location("check_shrink_evaluation", CHECKER_PATH)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


checker = _load_checker()


@lru_cache(maxsize=1)
def _dex_entries():
    if not FIXTURE.is_file():
        raise AssertionError(f"missing real candidate fixture {FIXTURE}")
    with zipfile.ZipFile(FIXTURE) as archive:
        names = archive.namelist()
        entries = sorted(n for n in names if re.fullmatch(r"classes\d*\.dex", n))
        if not entries:
            raise AssertionError(f"{FIXTURE} has no classes*.dex entries")
        return tuple((entry, archive.read(entry)) for entry in entries)


def _first_dex_bytes():
    return _dex_entries()[0][1]


def _replace_uleb_fixed(data, start, end, value):
    """Encode value as ULEB128 using exactly end-start bytes (no offset shift)."""
    original_length = end - start
    encoded = bytearray()
    remaining = value
    while True:
        byte = remaining & 0x7f
        remaining >>= 7
        if remaining:
            encoded.append(byte | 0x80)
        else:
            encoded.append(byte)
            break
    if len(encoded) > original_length:
        raise AssertionError(
            f"value 0x{value:x} needs {len(encoded)} bytes, only {original_length} available"
        )
    while len(encoded) < original_length:
        encoded[-1] |= 0x80
        encoded.append(0x00)
    mutated = bytearray(data)
    mutated[start:end] = encoded
    return mutated


def _find_encoded_jni_method(dex, data, entry, fqcn, class_idx, class_data_off, methods):
    if class_data_off < checker.DEX_HEADER_SIZE or class_data_off >= len(data):
        return None
    pos = class_data_off
    counts = []
    for field in (
        "static_fields_size",
        "instance_fields_size",
        "direct_methods_size",
        "virtual_methods_size",
    ):
        value, pos = dex.uleb128(pos, f"{fqcn} {field}")
        counts.append(value)
    static_fields, instance_fields, direct_methods, virtual_methods = counts
    for _ in range(static_fields + instance_fields):
        _, pos = dex.uleb128(pos, f"{fqcn} encoded_field.field_idx_diff")
        _, pos = dex.uleb128(pos, f"{fqcn} encoded_field.access_flags")
    expected = {
        name.encode("ascii"): (name, descriptor.encode("ascii"))
        for name, descriptor in methods.items()
    }
    for kind, count in (("direct", direct_methods), ("virtual", virtual_methods)):
        method_idx = 0
        for i in range(count):
            diff, pos = dex.uleb128(pos, f"{fqcn} {kind}_method[{i}].method_idx_diff")
            method_idx += diff
            access_start = pos
            access_flags, pos = dex.uleb128(pos, f"{fqcn} {kind}_method[{i}].access_flags")
            access_end = pos
            code_start = pos
            code_off, pos = dex.uleb128(pos, f"{fqcn} {kind}_method[{i}].code_off")
            code_end = pos
            m_class_idx, proto_idx, name_idx = dex.method_id(
                method_idx, f"{fqcn} {kind}_method[{i}]"
            )
            if m_class_idx != class_idx:
                continue
            matched_name = None
            for name_bytes in expected:
                if dex.string_is(name_idx, name_bytes, f"{fqcn} {kind}_method[{i}] name"):
                    matched_name = name_bytes
                    break
            if matched_name is None:
                continue
            name, expected_desc = expected[matched_name]
            actual_desc = dex.proto_descriptor_bytes(proto_idx, f"{fqcn}.{name}")
            if actual_desc != expected_desc:
                continue
            return {
                "entry": entry,
                "data": data,
                "fqcn": fqcn,
                "name": name,
                "descriptor": methods[name],
                "access_flags": access_flags,
                "access_start": access_start,
                "access_end": access_end,
                "code_off": code_off,
                "code_start": code_start,
                "code_end": code_end,
            }
    return None


@lru_cache(maxsize=1)
def _locate_first_encoded_jni_method():
    for entry, data in _dex_entries():
        label = f"{FIXTURE.name}!/{entry}"
        dex = checker.DexFile(data, label)
        for fqcn, methods in checker.JNI_METHODS.items():
            descriptor = ("L" + fqcn.replace(".", "/") + ";").encode("ascii")
            location = dex.find_class(descriptor, fqcn)
            if location is None:
                continue
            class_idx, class_data_off = location
            found = _find_encoded_jni_method(
                dex, data, entry, fqcn, class_idx, class_data_off, methods
            )
            if found is not None:
                return found
    raise AssertionError("real candidate fixture lacks an encoded JNI native declaration")


def _verify_methods_after_mutation(location, mutated, label):
    dex = checker.DexFile(bytes(mutated), label)
    descriptor = ("L" + location["fqcn"].replace(".", "/") + ";").encode("ascii")
    class_idx, class_data_off = dex.find_class(descriptor, location["fqcn"])
    dex.verify_methods(
        location["fqcn"],
        class_idx,
        class_data_off,
        checker.JNI_METHODS[location["fqcn"]],
        location["fqcn"],
    )


class ShrinkCheckerDexTests(unittest.TestCase):
    def test_real_candidate_declares_three_native_methods(self):
        with redirect_stdout(io.StringIO()):
            result = checker.verify_candidate_dex_jni(FIXTURE)
        self.assertTrue(result["dexEntries"])
        declarations = result["declarations"]
        self.assertEqual(set(declarations), set(checker.JNI_METHODS))
        found = set()
        for fqcn, methods in checker.JNI_METHODS.items():
            self.assertEqual(set(declarations[fqcn]), set(methods))
            for name, descriptor in methods.items():
                detail = declarations[fqcn][name]
                self.assertEqual(detail["descriptor"], descriptor)
                self.assertNotEqual(detail["accessFlags"] & checker.DEX_ACC_NATIVE, 0)
                self.assertEqual(detail["codeOff"], 0)
                self.assertIn(detail["dex"], result["dexEntries"])
                found.add((fqcn, name, descriptor))
        self.assertEqual(len(found), 3)

    def test_truncated_dex_bytes_are_rejected(self):
        truncated = _first_dex_bytes()[: checker.DEX_HEADER_SIZE - 1]
        with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
            checker.DexFile(truncated, "truncated.dex")
        self.assertIn("truncated DEX file", str(caught.exception))

    def test_cdex_magic_is_rejected(self):
        mutated = bytearray(_first_dex_bytes())
        mutated[:8] = b"cdex001\0"
        with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
            checker.DexFile(bytes(mutated), "compact.dex")
        self.assertIn("compact dex (cdex) is not supported", str(caught.exception))

    def test_header_file_size_mismatch_is_rejected(self):
        mutated = bytearray(_first_dex_bytes())
        struct.pack_into("<I", mutated, 32, len(mutated) + 4)
        with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
            checker.DexFile(bytes(mutated), "bad-size.dex")
        self.assertIn("header file_size=", str(caught.exception))

    def test_header_table_offset_out_of_bounds_is_rejected(self):
        mutated = bytearray(_first_dex_bytes())
        self.assertGreater(struct.unpack_from("<I", mutated, 56)[0], 0)
        struct.pack_into("<I", mutated, 60, len(mutated) + 8)
        with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
            checker.DexFile(bytes(mutated), "bad-offset.dex")
        self.assertIn("string_ids table out of bounds", str(caught.exception))

    def test_clearing_native_access_flag_fails_verify_methods(self):
        location = _locate_first_encoded_jni_method()
        self.assertNotEqual(location["access_flags"] & checker.DEX_ACC_NATIVE, 0)
        cleared = location["access_flags"] & ~checker.DEX_ACC_NATIVE
        mutated = _replace_uleb_fixed(
            location["data"],
            location["access_start"],
            location["access_end"],
            cleared,
        )
        with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
            _verify_methods_after_mutation(
                location, mutated, f"cleared-native:{location['entry']}"
            )
        self.assertIn("lacks ACC_NATIVE", str(caught.exception))

    def test_nonzero_native_code_off_fails_verify_methods(self):
        location = _locate_first_encoded_jni_method()
        self.assertEqual(location["code_off"], 0)
        mutated = _replace_uleb_fixed(
            location["data"],
            location["code_start"],
            location["code_end"],
            1,
        )
        with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
            _verify_methods_after_mutation(
                location, mutated, f"nonzero-code-off:{location['entry']}"
            )
        self.assertIn("code_off=1", str(caught.exception))
        self.assertIn("expected 0", str(caught.exception))


if __name__ == "__main__":
    unittest.main()
