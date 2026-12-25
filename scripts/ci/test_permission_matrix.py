#!/usr/bin/env python3
"""Tests of the permission matrix and of the check that compares built packages with it."""

from __future__ import annotations

import contextlib
import io
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import permission_matrix as pm  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
INTERNET = "android.permission.INTERNET"
RECORD_AUDIO = "android.permission.RECORD_AUDIO"
VIBRATE = "android.permission.VIBRATE"
NOTIFY = "android.permission.POST_NOTIFICATIONS"
RELEASE_ID = "org.projectakshar.keyboard"
DEBUG_ID = "org.projectakshar.keyboard.debug"


def dump(package: str, *names: str, own: bool = True) -> str:
    """The output of ``aapt2 dump permissions`` for a package that declares [names]."""
    lines = [f"package: {package}"]
    lines += [f"uses-permission: name='{name}'" for name in names]
    if own:
        lines.append(f"permission: {package}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        lines.append(f"uses-permission: name='{package}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'")
    return "\n".join(lines) + "\n"


def manifest(package: str, *names: str) -> str:
    uses = "".join(f'    <uses-permission android:name="{name}"/>\n' for name in names)
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
        f'package="{package}">\n{uses}    <application/>\n</manifest>\n'
    )


def run(*argv: str) -> tuple:
    out, err = io.StringIO(), io.StringIO()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        try:
            code = pm.main(list(argv))
        except SystemExit as stop:
            code = stop.code
    return code, out.getvalue(), err.getvalue()


class TheTable(unittest.TestCase):
    def setUp(self) -> None:
        self.matrix = pm.load_matrix()

    def test_the_owners_three_lines(self) -> None:
        offline = self.matrix["editions"]["offline"]["permissions"]
        voice = self.matrix["editions"]["voice"]["permissions"]
        full = self.matrix["editions"]["full"]["permissions"]
        self.assertNotIn(INTERNET, offline)
        self.assertNotIn(RECORD_AUDIO, offline)
        self.assertIn(RECORD_AUDIO, voice)
        self.assertNotIn(INTERNET, voice)
        self.assertNotIn(INTERNET, full)
        self.assertEqual({INTERNET, RECORD_AUDIO}, set(self.matrix["never"]["offline"]))
        self.assertEqual({INTERNET}, set(self.matrix["never"]["voice"]))

    def test_every_permission_names_the_feature_that_needs_it(self) -> None:
        self.assertEqual(set(pm.EDITIONS), set(self.matrix["editions"]))
        for edition in pm.EDITIONS:
            for name, reason in self.matrix["editions"][edition]["permissions"].items():
                self.assertTrue(name.startswith("android.permission."), name)
                self.assertGreater(len(reason.strip()), 10, f"{edition} {name}")

    def test_no_edition_lists_a_permission_it_must_never_have(self) -> None:
        for edition in pm.EDITIONS:
            listed = set(self.matrix["editions"][edition]["permissions"])
            self.assertFalse(listed & set(self.matrix["never"][edition]), edition)

    def test_the_table_is_what_the_source_manifests_declare(self) -> None:
        """The table and the manifests of the tree say the same, edition by edition."""
        source = REPO_ROOT / "app" / "src"
        base = pm.parse_manifest_permissions((source / "main" / "AndroidManifest.xml").read_text(encoding="utf-8"))
        self.assertTrue(base.permissions)
        for edition in pm.EDITIONS:
            declared = set(base.permissions)
            flavor = source / edition / "AndroidManifest.xml"
            if flavor.is_file():
                declared |= set(pm.parse_manifest_permissions(flavor.read_text(encoding="utf-8")).permissions)
            self.assertEqual(set(self.matrix["editions"][edition]["permissions"]), declared, edition)

    def test_the_table_prints_one_row_for_every_permission(self) -> None:
        text = pm.table(self.matrix)
        self.assertIn(f"| `{INTERNET}` | never | never | absent | not used |", text)
        self.assertIn(f"| `{RECORD_AUDIO}` | never | declared | declared |", text)
        self.assertIn(f"| `{VIBRATE}` | declared | declared | declared |", text)
        self.assertEqual(2 + 4, len(text.splitlines()))


class Reading(unittest.TestCase):
    def test_an_aapt2_dump_is_read_with_its_package(self) -> None:
        declared = pm.parse_aapt2_permissions(dump(DEBUG_ID, VIBRATE, NOTIFY))
        self.assertEqual(DEBUG_ID, declared.package)
        self.assertEqual(
            sorted([VIBRATE, NOTIFY, f"{DEBUG_ID}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"]), declared.permissions
        )

    def test_the_other_spellings_of_aapt2_are_read_too(self) -> None:
        text = (
            "package: name='org.projectakshar.keyboard'\n"
            "uses-permission: name='android.permission.VIBRATE' maxSdkVersion='32'\n"
            "uses-permission-sdk-23: name='android.permission.CAMERA'\n"
            "permission: org.projectakshar.keyboard.SOMETHING\n"
        )
        declared = pm.parse_aapt2_permissions(text)
        self.assertEqual(RELEASE_ID, declared.package)
        self.assertEqual(["android.permission.CAMERA", VIBRATE], declared.permissions)

    def test_a_merged_manifest_is_read_with_its_package(self) -> None:
        declared = pm.parse_manifest_permissions(manifest(RELEASE_ID, VIBRATE, NOTIFY, RECORD_AUDIO))
        self.assertEqual(RELEASE_ID, declared.package)
        self.assertEqual(sorted([VIBRATE, NOTIFY, RECORD_AUDIO]), declared.permissions)


class Comparing(unittest.TestCase):
    def setUp(self) -> None:
        self.matrix = pm.load_matrix()

    def differences(self, edition: str, text: str) -> list:
        return pm.check(edition, pm.parse_aapt2_permissions(text), self.matrix)

    def test_every_edition_passes_with_exactly_its_permissions(self) -> None:
        for package in (RELEASE_ID, DEBUG_ID):
            self.assertEqual([], self.differences("offline", dump(package, VIBRATE, NOTIFY)))
            self.assertEqual([], self.differences("voice", dump(package, VIBRATE, NOTIFY, RECORD_AUDIO)))
            self.assertEqual([], self.differences("full", dump(package, VIBRATE, NOTIFY, RECORD_AUDIO)))

    def test_the_apps_own_permission_is_accepted_and_not_required(self) -> None:
        self.assertEqual([], self.differences("offline", dump(RELEASE_ID, VIBRATE, NOTIFY, own=False)))

    def test_the_apps_own_permission_under_another_name_is_extra(self) -> None:
        text = dump(RELEASE_ID, VIBRATE, NOTIFY, "com.example.other.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        errors = self.differences("offline", text)
        self.assertEqual(1, len(errors), errors)
        self.assertIn("com.example.other.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", errors[0])
        self.assertIn("does not list", errors[0])

    def test_internet_fails_in_every_edition(self) -> None:
        for edition, names in (
            ("offline", (VIBRATE, NOTIFY)),
            ("voice", (VIBRATE, NOTIFY, RECORD_AUDIO)),
            ("full", (VIBRATE, NOTIFY, RECORD_AUDIO)),
        ):
            errors = self.differences(edition, dump(RELEASE_ID, INTERNET, *names))
            self.assertEqual(1, len(errors), errors)
            self.assertIn(INTERNET, errors[0])
        self.assertIn("must never have", self.differences("offline", dump(RELEASE_ID, INTERNET, VIBRATE, NOTIFY))[0])
        self.assertIn("must never have", self.differences("voice", dump(RELEASE_ID, INTERNET, VIBRATE, NOTIFY, RECORD_AUDIO))[0])

    def test_the_microphone_fails_in_strict_offline(self) -> None:
        errors = self.differences("offline", dump(RELEASE_ID, VIBRATE, NOTIFY, RECORD_AUDIO))
        self.assertEqual(1, len(errors), errors)
        self.assertIn(RECORD_AUDIO, errors[0])
        self.assertIn("must never have", errors[0])

    def test_a_missing_permission_fails_and_names_its_feature(self) -> None:
        errors = self.differences("voice", dump(RELEASE_ID, VIBRATE, NOTIFY))
        self.assertEqual(1, len(errors), errors)
        self.assertIn(f"missing {RECORD_AUDIO}", errors[0])
        self.assertIn("voice typing", errors[0])

    def test_any_other_permission_is_extra(self) -> None:
        for name in ("android.permission.ACCESS_NETWORK_STATE", "android.permission.WAKE_LOCK", "android.permission.CAMERA"):
            errors = self.differences("full", dump(RELEASE_ID, VIBRATE, NOTIFY, RECORD_AUDIO, name))
            self.assertEqual(1, len(errors), errors)
            self.assertIn(name, errors[0])

    def test_a_dump_without_a_package_is_not_a_pass(self) -> None:
        errors = pm.check("offline", pm.parse_aapt2_permissions("uses-permission: name='x'\n"), self.matrix)
        self.assertEqual(1, len(errors))
        self.assertIn("nothing was compared", errors[0])


class TheCommand(unittest.TestCase):
    def test_saved_dumps_of_all_three_editions_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            (folder / "o.txt").write_text(dump(DEBUG_ID, VIBRATE, NOTIFY), encoding="utf-8")
            (folder / "v.txt").write_text(dump(DEBUG_ID, VIBRATE, NOTIFY, RECORD_AUDIO), encoding="utf-8")
            (folder / "f.txt").write_text(dump(DEBUG_ID, VIBRATE, NOTIFY, RECORD_AUDIO), encoding="utf-8")
            code, out, err = run(
                "--offline-dump", str(folder / "o.txt"),
                "--voice-dump", str(folder / "v.txt"),
                "--full-dump", str(folder / "f.txt"),
            )
        self.assertEqual(0, code, err)
        self.assertIn("[PERMISSION MATRIX OK] 3 package(s)", out)
        self.assertIn("the app's own, not a system permission", out)

    def test_one_extra_permission_fails_the_command(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "o.txt"
            path.write_text(dump(RELEASE_ID, VIBRATE, NOTIFY, INTERNET), encoding="utf-8")
            code, out, err = run("--offline-dump", str(path))
        self.assertEqual(1, code)
        self.assertIn("[PERMISSION MATRIX FAILED] 1 difference(s)", err)
        self.assertIn("NOT IN THE MATRIX", out)

    def test_a_merged_manifest_is_compared_the_same_way(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            good = Path(tmp) / "good.xml"
            good.write_text(manifest(RELEASE_ID, VIBRATE, NOTIFY, RECORD_AUDIO), encoding="utf-8")
            bad = Path(tmp) / "bad.xml"
            bad.write_text(manifest(RELEASE_ID, VIBRATE, NOTIFY, RECORD_AUDIO), encoding="utf-8")
            self.assertEqual(0, run("--voice-manifest", str(good))[0])
            self.assertEqual(1, run("--offline-manifest", str(bad))[0])

    def test_a_file_that_cannot_be_read_fails(self) -> None:
        code, _, err = run("--offline-dump", "/nonexistent/akshar-permissions.txt")
        self.assertEqual(1, code)
        self.assertIn("offline:", err)

    def test_nothing_to_compare_is_an_error_not_a_pass(self) -> None:
        self.assertNotEqual(0, run()[0])

    def test_the_table_is_printed(self) -> None:
        code, out, _ = run("--table")
        self.assertEqual(0, code)
        self.assertTrue(out.startswith("| Permission | Strict Offline | Offline Voice (Offline Complete) | Full | Needed for |"))


if __name__ == "__main__":
    unittest.main()
