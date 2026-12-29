#!/usr/bin/env python3
"""Regression tests for the static APK/DEX checks in tools/check-shrink-evaluation.py.

These tests inspect the real CI fixture evaluation/shrunk-unsigned.apk and never
install, launch, or execute the APK or its native libraries.
"""
import importlib.util
import io
import re
import struct
import sys
import tempfile
import unittest
import zipfile
from contextlib import contextmanager, redirect_stdout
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


@contextmanager
def _mutated_apk(mutator):
    with tempfile.TemporaryDirectory() as tmp:
        out = Path(tmp) / "mutated.apk"
        with zipfile.ZipFile(FIXTURE) as src, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as dst:
            entries = [(info.filename, src.read(info.filename)) for info in src.infolist()]
            for name, data in mutator(entries):
                dst.writestr(name, data)
        yield out


def _replace_entry(entries, target, data):
    return [(name, data if name == target else value) for name, value in entries]


class ShrinkCheckerDexTests(unittest.TestCase):
    def test_real_candidate_mapping_matches_unique_main_activity_declaration(self):
        with redirect_stdout(io.StringIO()):
            result = checker.verify_mapping(FIXTURE)
        self.assertTrue(result["dexEntries"])
        self.assertTrue(result["seedsNonEmpty"])
        self.assertGreater(result["seedsEntries"], 0)
        self.assertEqual(result["mainActivityClass"], checker.MAIN_ACTIVITY_CLASS)
        self.assertEqual(
            result["mappedMainActivityDescriptor"],
            "L" + result["mappedMainActivityClass"].replace(".", "/") + ";",
        )
        declaration = result["mainActivityDeclaration"]
        self.assertIn(declaration["dex"], result["dexEntries"])
        self.assertEqual(declaration["classDescriptor"], result["mappedMainActivityDescriptor"])
        self.assertGreaterEqual(declaration["classDataOff"], checker.DEX_HEADER_SIZE)

    def test_real_candidate_gmail_scope_constants(self):
        # Artifact constant check, not an OAuth authorization behavior test.
        modify_url = b"https://www.googleapis.com/auth/gmail.modify"
        send_url = b"https://www.googleapis.com/auth/gmail.send"
        entries = _dex_entries()
        self.assertTrue(
            any(modify_url in dex for _name, dex in entries),
            "candidate classes*.dex must contain the full gmail.modify URL constant",
        )
        self.assertFalse(
            any(send_url in dex for _name, dex in entries),
            "candidate classes*.dex must not contain the extra gmail.send URL constant",
        )

    def test_real_candidate_has_no_legacy_gmail_token_scope(self):
        legacy_token_scope = b"oauth2:https://www.googleapis.com/auth/gmail.modify"
        entries = _dex_entries()
        self.assertFalse(
            any(legacy_token_scope in dex for _name, dex in entries),
            "candidate classes*.dex must not contain the legacy gmail.modify token scope marker",
        )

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


class ShrinkCheckerNativeLibraryTests(unittest.TestCase):
    def test_real_candidate_has_required_androidx_library_and_no_legacy_so(self):
        summary = checker.apk_summary(FIXTURE)
        libraries = summary["nativeLibraries"]
        self.assertIn(checker.REQUIRED_NATIVE_LIB, libraries)
        self.assertEqual(summary["requiredNativeLibraryPresent"], checker.REQUIRED_NATIVE_LIB)
        self.assertEqual(summary["libAbis"], ["arm64-v8a"])
        self.assertTrue(libraries)
        for name, digest in libraries.items():
            self.assertTrue(name.startswith("lib/arm64-v8a/"), name)
            self.assertRegex(digest, r"^[0-9a-f]{64}$")
        self.assertNotIn("libshixin.so", {name.rsplit("/", 1)[-1] for name in libraries})

    def test_legacy_libshixin_so_anywhere_is_rejected(self):
        for path in ("lib/arm64-v8a/libshixin.so", "assets/libshixin.so", "META-INF/libshixin.so"):
            with self.subTest(path=path), _mutated_apk(lambda entries: entries + [(path, b"\x7fELF")]) as apk:
                with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
                    checker.apk_summary(apk)
                self.assertIn("must not contain libshixin.so anywhere", str(caught.exception))

    def test_missing_required_androidx_library_is_rejected(self):
        mutator = lambda entries: [(n, d) for n, d in entries if n != checker.REQUIRED_NATIVE_LIB]
        with _mutated_apk(mutator) as apk:
            with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
                checker.apk_summary(apk)
            self.assertIn(f"missing {checker.REQUIRED_NATIVE_LIB}", str(caught.exception))

    def test_non_arm64_abi_library_is_rejected(self):
        extra = ("lib/armeabi-v7a/libother.so", b"\x7fELF" + b"\0" * 64)
        with _mutated_apk(lambda entries: entries + [extra]) as apk:
            with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
                checker.apk_summary(apk)
            self.assertIn("contains non-arm64-v8a lib entries", str(caught.exception))

    def test_invalid_elf_androidx_library_is_rejected(self):
        cases = {
            "bad-magic": (b"not-elf" + b"\0" * 64, "invalid ELF magic"),
            "truncated": (b"\x7fELF", "truncated ELF header"),
        }
        for label, (data, expected) in cases.items():
            with self.subTest(label=label):
                mutator = lambda entries: _replace_entry(entries, checker.REQUIRED_NATIVE_LIB, data)
                with _mutated_apk(mutator) as apk:
                    with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
                        checker.apk_summary(apk)
                    self.assertIn(expected, str(caught.exception))

    def test_wrong_architecture_elf_androidx_library_is_rejected(self):
        with zipfile.ZipFile(FIXTURE) as archive:
            original = bytearray(archive.read(checker.REQUIRED_NATIVE_LIB))
        struct.pack_into("<H", original, 18, 62)
        mutator = lambda entries: _replace_entry(entries, checker.REQUIRED_NATIVE_LIB, bytes(original))
        with _mutated_apk(mutator) as apk:
            with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
                checker.apk_summary(apk)
            self.assertIn("expected AArch64 e_machine=183", str(caught.exception))

    def test_native_library_hash_mismatch_between_baseline_and_candidate_is_rejected(self):
        baseline = checker.apk_summary(FIXTURE)
        with zipfile.ZipFile(FIXTURE) as archive:
            original = bytearray(archive.read(checker.REQUIRED_NATIVE_LIB))
        original[-1] ^= 0x01
        mutator = lambda entries: _replace_entry(entries, checker.REQUIRED_NATIVE_LIB, bytes(original))
        with _mutated_apk(mutator) as apk:
            candidate = checker.apk_summary(apk)
            with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
                checker.verify_apk_pair(baseline, candidate)
            self.assertIn(f"native library sha256 differs for {checker.REQUIRED_NATIVE_LIB}", str(caught.exception))

    def test_matching_native_library_hashes_pass_pair_check(self):
        summary = checker.apk_summary(FIXTURE)
        result = checker.verify_apk_pair(summary, summary)
        self.assertTrue(result["nativeLibrariesHashEqual"])
        self.assertEqual(result["nativeLibrariesCompared"], sorted(summary["nativeLibraries"]))

    def test_empty_seeds_are_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            eval_dir = Path(tmp)
            (eval_dir / "mapping").mkdir()
            (eval_dir / "mapping" / "mapping.txt").write_text(
                f"{checker.MAIN_ACTIVITY_CLASS} -> {checker.MAIN_ACTIVITY_CLASS}:\n",
                encoding="utf-8",
            )
            (eval_dir / "mapping" / "seeds.txt").write_text("# comment only\n\n", encoding="utf-8")
            original = checker.EVAL
            checker.EVAL = eval_dir
            try:
                with self.assertRaises(SystemExit) as caught, redirect_stdout(io.StringIO()):
                    checker.verify_mapping(FIXTURE)
            finally:
                checker.EVAL = original
            self.assertIn("seeds.txt has no entries", str(caught.exception))


if __name__ == "__main__":
    unittest.main()
