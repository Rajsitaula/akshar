"""Tests of the private corpus guard. Every fixture is invented and assembled at run time, so this
file holds no export marker, no private path and no real identifier."""

import gzip
import hashlib
import io
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

# CI runs this file from the repository root (`python3 -m unittest scripts/ci/test_...py`), where the
# guard module is not on the import path.
sys.path.insert(0, str(Path(__file__).resolve().parent))

import check_private_corpus as guard  # noqa: E402

NO_PRINTS = guard.Fingerprints(set(), set())
NO_IDS = guard.Identifiers([], None)

# An invented export item, written in pieces.
ITEM = "".join(
    [
        "<item><title>Example</title>",
        "<wp", ":post_id>7</wp", ":post_id>",
        "<content", ":encoded><![CDATA[text]]></content", ":encoded>",
        "</item>",
    ]
).encode("utf-8")
PRIVATE_DIR = "private-" + "corpora"


def rules(findings):
    return sorted({f.rule for f in findings})


class PathRuleTests(unittest.TestCase):
    def test_ordinary_paths_pass(self):
        for path in ("README.md", "tools/dict-pipeline/weighting.py", "docs/private-notes.md", "corpus/x.jsonl"):
            self.assertEqual(guard.check_path(path), [], path)

    def test_private_folder_is_refused(self):
        self.assertEqual(rules(guard.check_path(f"data/{PRIVATE_DIR}/any/raw/file.bin")), ["path"])
        self.assertEqual(rules(guard.check_path(f"{PRIVATE_DIR.upper()}/x")), ["path"])

    def test_export_extensions_and_artifact_names_are_refused(self):
        for path in (
            "a/site.wxr",
            "a/archive.wxr.xml",
            "a/archive.WXR.xml.gz",
            "reports/privacy-audit.md",
            "x/normalized-documents.jsonl.gz",
            "x/normalized-documents-part2.jsonl",
            "x/word-frequencies.tsv.gz",
            "manifests/private-identifiers.txt",
        ):
            self.assertEqual(rules(guard.check_path(path)), ["path"], path)


class ContentRuleTests(unittest.TestCase):
    def test_export_marker(self):
        findings = guard.check_file("notes/sample.xml", b"<rss>\n" + ITEM, NO_PRINTS, NO_IDS)
        self.assertEqual(rules(findings), ["export"])
        self.assertIn("line 2", findings[0].detail)

    def test_prose_about_exports_passes(self):
        text = b"The extractor reads extended RSS items and their post date, content and categories."
        self.assertEqual(guard.check_file("docs/x.md", text, NO_PRINTS, NO_IDS), [])

    def test_private_path_in_content(self):
        text = f"cat /data/{PRIVATE_DIR}/some-archive/raw/file".encode()
        self.assertEqual(rules(guard.check_file("scripts/run.sh", text, NO_PRINTS, NO_IDS)), ["private-path"])

    def test_ignore_files_may_name_the_private_folder(self):
        text = f"{PRIVATE_DIR}/\n**/{PRIVATE_DIR}/\n".encode()
        self.assertEqual(guard.check_file(".gitignore", text, NO_PRINTS, NO_IDS), [])
        self.assertEqual(guard.check_file("sub/.dockerignore", text, NO_PRINTS, NO_IDS), [])
        self.assertEqual(rules(guard.check_file("docs/x.md", text + b"x/" + text, NO_PRINTS, NO_IDS)), [])

    def test_marker_inside_gzip_and_zip(self):
        packed = gzip.compress(ITEM)
        self.assertEqual(rules(guard.check_file("data/blob.bin", packed, NO_PRINTS, NO_IDS)), ["export"])
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, "w") as archive:
            archive.writestr("inner/site.wxr", ITEM)
        self.assertEqual(rules(guard.check_file("data/pack.zip", buffer.getvalue(), NO_PRINTS, NO_IDS)), ["export", "path"])


class FingerprintRuleTests(unittest.TestCase):
    def setUp(self):
        self.raw = b"invented raw archive " * 500_000  # 10,500,000 bytes
        self.checksum = hashlib.sha256(self.raw).hexdigest()
        entry = guard.fingerprint_of(self.checksum, len(self.raw))
        self.prints = guard.Fingerprints({entry["sha256_of_sha256"]}, {entry["sha256_of_size"]})

    def test_registry_holds_no_plain_value(self):
        entry = guard.fingerprint_of(self.checksum, len(self.raw))
        self.assertNotIn(self.checksum, entry.values())
        self.assertNotIn(str(len(self.raw)), "".join(entry.values()))

    def test_the_archive_itself(self):
        findings = guard.check_file("data/blob.bin", self.raw, self.prints, NO_IDS)
        self.assertEqual(rules(findings), ["fingerprint"])
        self.assertEqual(len(findings), 2)  # size and checksum

    def test_checksum_and_size_written_in_a_file(self):
        text = f"raw file: {self.checksum.upper()}\n".encode()
        self.assertEqual(rules(guard.check_file("docs/x.md", text, self.prints, NO_IDS)), ["fingerprint"])
        for written in (b"size 10500000 bytes", b"size 10,500,000 bytes"):
            self.assertEqual(rules(guard.check_file("docs/x.md", written, self.prints, NO_IDS)), ["fingerprint"], written)

    def test_other_checksums_and_numbers_pass(self):
        other = hashlib.sha256(b"something else").hexdigest().encode()
        text = b"sha256 " + other + b" size 10500001 and 110500000 and 1,050,000"
        self.assertEqual(guard.check_file("docs/x.md", text, self.prints, NO_IDS), [])

    def test_committed_registry_is_well_formed(self):
        prints = guard.load_fingerprints()
        for value in prints.checksum_hashes | prints.size_hashes:
            self.assertRegex(value, r"^[0-9a-f]{64}$")


class IdentifierRuleTests(unittest.TestCase):
    def setUp(self):
        lines = ["# invented list", "", "Example Sahitya Weekly", "examplesahitya.invented", "उदाहरण साहित्य", "abc"]
        self.ids = guard.parse_identifiers(lines, source="test")

    def test_short_entries_and_comments_are_dropped(self):
        self.assertEqual([entry[0] for entry in self.ids.entries], [3, 4, 5])

    def test_entry_tolerated_in_named_files_only(self):
        ids = guard.parse_identifiers(["Example Sahitya Weekly\tallow=core/*/OldTest.kt, docs/research/*.md"])
        text = "a word list with example sahitya weekly in it".encode()
        self.assertEqual(guard.check_file("core/x/OldTest.kt", text, NO_PRINTS, ids), [])
        self.assertEqual(guard.check_file("docs/research/NOTE.md", text, NO_PRINTS, ids), [])
        self.assertEqual(rules(guard.check_file("core/x/NewTest.kt", text, NO_PRINTS, ids)), ["identifier"])
        self.assertEqual(rules(guard.check_message("about example sahitya weekly", NO_PRINTS, ids)), ["identifier"])
        self.assertEqual(rules(guard.check_file("docs/example sahitya weekly.md", b"x", NO_PRINTS, ids)), ["identifier"])

    def test_match_is_case_and_space_insensitive_and_never_printed(self):
        text = "from EXAMPLE   sahitya\nWeekly, see https://ExampleSahitya.invented/a".encode()
        findings = guard.check_file("docs/x.md", text, NO_PRINTS, self.ids)
        self.assertEqual(rules(findings), ["identifier"])
        self.assertEqual(len(findings), 2)
        for finding in findings:
            self.assertNotIn("sahitya", finding.render().lower().replace("docs/x.md", ""))

    def test_devanagari_entry_in_decomposed_form(self):
        import unicodedata

        text = unicodedata.normalize("NFD", "स्रोत: उदाहरण साहित्य").encode("utf-8")
        self.assertEqual(rules(guard.check_file("a.txt", text, NO_PRINTS, self.ids)), ["identifier"])

    def test_identifier_in_a_path_and_in_a_commit_message(self):
        findings = guard.check_file("docs/examplesahitya.invented.md", b"nothing", NO_PRINTS, self.ids)
        self.assertEqual(rules(findings), ["identifier"])
        message = "feat: import words\n\nTaken from Example Sahitya Weekly."
        self.assertEqual(rules(guard.check_message(message, NO_PRINTS, self.ids)), ["identifier"])
        self.assertEqual(guard.check_message("feat: add an internal corpus", NO_PRINTS, self.ids), [])

    def test_identifier_list_is_found_through_the_environment(self):
        with tempfile.TemporaryDirectory() as tmp:
            manifests = Path(tmp) / PRIVATE_DIR / "some-archive" / "manifests"
            manifests.mkdir(parents=True)
            (manifests / "private-identifiers.txt").write_text("Example Sahitya Weekly\n", encoding="utf-8")
            self.assertEqual(len(guard.find_identifier_files({"AKSHAR_DATA": tmp})), 1)
            self.assertEqual(len(guard.load_identifiers({"AKSHAR_DATA": tmp}).entries), 1)
            self.assertEqual(guard.find_identifier_files({"AKSHAR_DATA": str(Path(tmp) / "nothing")}), [])


class RepositoryModeTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.repo = Path(self.tmp.name)
        self.env = {k: v for k, v in os.environ.items() if not k.startswith("AKSHAR_")}
        self.git("init", "-q")
        self.git("config", "user.email", "test@example.invalid")
        self.git("config", "user.name", "Test")
        (self.repo / "README.md").write_text("clean\n", encoding="utf-8")
        self.git("add", "README.md")
        self.git("commit", "-q", "-m", "init")

    def tearDown(self):
        self.tmp.cleanup()

    def git(self, *args):
        subprocess.check_call(["git", *args], cwd=self.repo, env=self.env)

    def run_guard(self, *args):
        script = Path(guard.__file__).resolve()
        return subprocess.run(
            ["python3", "-B", str(script), "--repo-root", str(self.repo), *args],
            capture_output=True,
            text=True,
            env=self.env,
        )

    def test_clean_repository_passes(self):
        result = self.run_guard()
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("clean", result.stdout)

    def test_staged_export_fails_and_unstaged_file_is_not_looked_at(self):
        (self.repo / "sample.xml").write_bytes(ITEM)
        self.assertEqual(self.run_guard("--staged").returncode, 0)
        self.git("add", "sample.xml")
        result = self.run_guard("--staged")
        self.assertEqual(result.returncode, 1)
        self.assertIn("export: sample.xml", result.stderr)

    def test_staged_version_is_what_counts(self):
        target = self.repo / "notes.txt"
        target.write_bytes(ITEM)
        self.git("add", "notes.txt")
        target.write_text("harmless now\n", encoding="utf-8")
        self.assertEqual(self.run_guard("--staged").returncode, 1)
        self.assertEqual(self.run_guard("--paths", "notes.txt").returncode, 0)

    def test_tracked_file_in_private_folder_fails(self):
        folder = self.repo / PRIVATE_DIR / "x"
        folder.mkdir(parents=True)
        (folder / "words.tsv").write_text("word\t1\n", encoding="utf-8")
        self.git("add", "-f", ".")
        self.git("commit", "-q", "-m", "oops")
        result = self.run_guard()
        self.assertEqual(result.returncode, 1)
        self.assertIn("path:", result.stderr)

    def test_commit_message_file(self):
        message = self.repo / "MSG"
        message.write_text(f"docs: copy from /srv/{PRIVATE_DIR}/x/reports\n", encoding="utf-8")
        self.assertEqual(self.run_guard("--commit-msg-file", str(message)).returncode, 1)
        message.write_text("docs: describe the private corpus guard\n", encoding="utf-8")
        self.assertEqual(self.run_guard("--commit-msg-file", str(message)).returncode, 0)

    def test_ref_names_are_checked_against_the_identifier_list(self):
        self.git("branch", "wip/examplesahitya-import")
        self.assertEqual(self.run_guard("--refs").returncode, 0)
        listing = self.repo.parent / (self.repo.name + "-ids.txt")
        listing.write_text("examplesahitya\n", encoding="utf-8")
        self.addCleanup(listing.unlink)
        self.env["AKSHAR_PRIVATE_IDENTIFIERS"] = str(listing)
        result = self.run_guard("--refs")
        self.assertEqual(result.returncode, 1)
        self.assertNotIn("examplesahitya", result.stderr)


class ThisRepositoryTests(unittest.TestCase):
    def test_guard_and_its_tests_do_not_trip_the_guard(self):
        here = Path(guard.__file__).resolve().parent
        for name in ("check_private_corpus.py", "test_check_private_corpus.py", "private_corpus_fingerprints.json"):
            data = (here / name).read_bytes()
            self.assertEqual(guard.check_file(f"scripts/ci/{name}", data, guard.load_fingerprints(), NO_IDS), [], name)

    def test_ignore_files_exclude_private_corpora(self):
        root = guard.REPO_ROOT
        for name in (".gitignore", ".dockerignore"):
            text = (root / name).read_text(encoding="utf-8")
            self.assertIn(PRIVATE_DIR + "/", text, name)
            self.assertIn("*.wxr", text, name)


if __name__ == "__main__":
    unittest.main()
