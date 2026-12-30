"""Tests of the packaging rules and of the guard's scan of built packages. Every fixture is invented
and assembled at run time: no export marker, no private path and no real identifier is written here."""

import gzip
import hashlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import check_private_corpus as guard  # noqa: E402
import packaged_assets as rules  # noqa: E402

REPO = Path(__file__).resolve().parents[2]
NO_PRINTS = guard.Fingerprints(set(), set())
NO_IDS = guard.Identifiers([], None)
EXPORT_ITEM = "".join(["<item><wp", ":post_id>7</wp", ":post_id><content", ":encoded>x</content", ":encoded></item>"]).encode()

TABLE = b"word\t12\n"
MODEL = b"AKLM-invented-bytes"
# An invented voice model whose group describes its own files, as the record does for the real one.
VOICE = {
    "voice/x/model.onnx": b"ONNX-invented-weights",
    "voice/x/tokens.json": b'{"tokens": ["a"]}',
    "voice/x/NOTICE.md": b"Invented model, licence notice.\n",
    "voice/x/rules.json": b'{"rules": []}',
}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def record_json(**changes):
    """A small record in the shape of docs/ASSET_PROVENANCE.json."""
    data = {
        "forbidden_asset_globs": ["**/*.ttf", "**/secret-notes.txt"],
        "raw_export_file_globs": ["**/*.xml", "**/*.sql", "**/*.jsonl"],
        "raw_resource_files": ["keep.xml"],
        "data_file_globs": ["**/*.akd", "**/*.aklm", "**/*.tsv", "**/*.onnx"],
        "shippable_distribution_classes": ["production", "pack"],
        "bundled_asset_groups": [
            {"id": "layouts", "asset_globs": ["ime/keyboard/**", "license/*.txt"]},
            {
                "id": "lexicon",
                "asset_globs": ["ime/dict/xx/words.tsv", "ime/dict/xx/PROVENANCE.json"],
                "provenance_file": "app/src/main/assets/ime/dict/xx/PROVENANCE.json",
                "distribution_class": "production",
            },
            {
                "id": "model",
                "asset_globs": ["lm/open.aklm"],
                "manifest_file": "tools/lm/open.manifest.json",
                "distribution_class": "pack",
            },
            {
                "id": "voice-model",
                "asset_globs": ["voice/x/model.onnx", "voice/x/tokens.json", "voice/x/NOTICE.md"],
                "distribution_class": "production",
                "model_record": {"files": [
                    {"name": name.split("/")[-1], "bytes": len(VOICE[name]), "sha256": sha(VOICE[name])}
                    for name in ("voice/x/model.onnx", "voice/x/tokens.json", "voice/x/NOTICE.md")
                ]},
            },
            {
                "id": "voice-rules",
                "asset_globs": ["voice/x/rules.json"],
                "file_record": {"name": "rules.json", "sha256": sha(VOICE["voice/x/rules.json"])},
            },
        ],
    }
    data.update(changes)
    return data


def record_with_group(group_id, **changes):
    """The small record with one group changed; a value of None removes the key."""
    data = record_json()
    for group in data["bundled_asset_groups"]:
        if group["id"] == group_id:
            for key, value in changes.items():
                if value is None:
                    group.pop(key, None)
                else:
                    group[key] = value
    return data


def lexicon_manifest(source_class="production", internal=False, checksum=None):
    return {
        "outputs": {"words.tsv": {"sha256": checksum or sha(TABLE), "bytes": len(TABLE)}},
        "lexicon_manifest": {
            "packs_in_this_build": ["base"],
            "packs": {"base": {"source_class": source_class}},
            "internal_statistics_used": internal,
        },
    }


def model_manifest(classes=("pack",), checksum=None):
    return {"file": "open.aklm", "sha256": checksum or sha(MODEL), "sources": [{"id": f"s{i}", "class": c} for i, c in enumerate(classes)]}


class Tree:
    """An invented source tree: paths relative to the repository root, with their bytes."""

    def __init__(self, record=None, lexicon=None, model=None):
        self.files = {
            "docs/ASSET_PROVENANCE.json": json.dumps(record or record_json()).encode(),
            "app/src/main/assets/ime/keyboard/layouts/a.json": b"{}",
            "app/src/main/assets/license/notice.txt": b"notice",
            "app/src/main/assets/ime/dict/xx/words.tsv": TABLE,
            "app/src/main/assets/ime/dict/xx/PROVENANCE.json": json.dumps(lexicon or lexicon_manifest()).encode(),
            "app/src/main/assets/lm/open.aklm": MODEL,
            "tools/lm/open.manifest.json": json.dumps(model or model_manifest()).encode(),
            "app/src/main/res/raw/keep.xml": b"<resources/>",
        }
        self.files.update({f"app/src/voice/assets/{rel}": data for rel, data in VOICE.items()})

    def read(self, rel_path):
        return self.files.get(rel_path)

    def record(self):
        return rules.record_from(json.loads(self.files["docs/ASSET_PROVENANCE.json"]))

    def problems(self):
        return rules.check_tree(sorted(self.files), self.record(), self.read)

    def rules_found(self):
        return sorted({problem.rule for _, problem in self.problems()})

    def details(self):
        return " | ".join(f"{path}: {problem.detail}" for path, problem in self.problems())

    def write_to(self, root):
        for rel_path, data in self.files.items():
            target = Path(root) / rel_path
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)


class AntPatternTests(unittest.TestCase):
    def test_a_star_stays_inside_one_folder(self):
        self.assertTrue(rules.ant_match("ime/media/emoji/*.txt", "ime/media/emoji/en.txt"))
        self.assertFalse(rules.ant_match("ime/media/emoji/*.txt", "ime/media/emoji/more/en.txt"))

    def test_double_star_spans_folders_and_none(self):
        self.assertTrue(rules.ant_match("**/*.ttf", "a.ttf"))
        self.assertTrue(rules.ant_match("**/*.ttf", "x/y/a.ttf"))
        self.assertTrue(rules.ant_match("ime/keyboard/**", "ime/keyboard/a/b/c.json"))
        self.assertFalse(rules.ant_match("ime/keyboard/**", "ime/keyboards/a.json"))
        self.assertTrue(rules.ant_match("**/private/**", "a/private/b/c"))

    def test_an_exact_path_matches_only_itself(self):
        self.assertTrue(rules.ant_match("lm/open.aklm", "lm/open.aklm"))
        self.assertFalse(rules.ant_match("lm/open.aklm", "lm/open.aklm.bak"))
        self.assertFalse(rules.ant_match("lm/open.aklm", "x/lm/open.aklm"))


class TreeRuleTests(unittest.TestCase):
    def test_the_declared_tree_is_clean(self):
        self.assertEqual(Tree().problems(), [])

    def test_an_asset_no_group_declares_is_refused(self):
        tree = Tree()
        tree.files["app/src/main/assets/notes/readme.md"] = b"x"
        self.assertEqual(tree.rules_found(), ["unexpected-asset"])

    def test_an_asset_folder_of_another_source_set_is_checked_too(self):
        tree = Tree()
        tree.files["app/src/voice/assets/extra/list.txt"] = b"x"
        self.assertEqual(tree.rules_found(), ["unexpected-asset"])

    def test_a_forbidden_pattern_is_refused_even_inside_a_declared_folder(self):
        tree = Tree()
        tree.files["app/src/main/assets/ime/keyboard/font.ttf"] = b"x"
        self.assertEqual(tree.rules_found(), ["forbidden-asset"])

    def test_a_raw_export_file_type_is_refused_even_inside_a_declared_folder(self):
        for name in ("site-export.xml", "dump.sql", "documents.jsonl"):
            tree = Tree()
            tree.files["app/src/main/assets/ime/keyboard/" + name] = b"x"
            self.assertEqual(tree.rules_found(), ["forbidden-asset"], name)
            self.assertIn("raw export", tree.details())

    def test_a_raw_resource_must_be_named_in_the_record(self):
        tree = Tree()
        tree.files["app/src/main/res/raw/sentences.txt"] = b"x"
        self.assertEqual(tree.rules_found(), ["raw-resource"])
        self.assertIn("not named", tree.details())

    def test_a_named_raw_resource_may_have_an_export_file_type_but_another_may_not(self):
        self.assertEqual(Tree().problems(), [])  # keep.xml is named
        tree = Tree(record=record_json(raw_resource_files=["keep.xml", "items.txt"]))
        tree.files["app/src/debug/res/raw/export.xml"] = b"x"
        self.assertIn("file type of a raw export or dump", tree.details())

    def test_a_table_file_declared_only_by_a_wildcard_is_refused(self):
        tree = Tree()
        tree.files["app/src/main/assets/ime/keyboard/counts.tsv"] = TABLE
        self.assertEqual(tree.rules_found(), ["data-file"])
        self.assertIn("needs its own entry", tree.details())

    def test_a_model_file_no_group_declares_is_refused_twice(self):
        tree = Tree()
        tree.files["app/src/main/assets/lm/internal.aklm"] = MODEL
        self.assertEqual(tree.rules_found(), ["data-file", "unexpected-asset"])

    def test_a_group_without_a_distribution_class_is_refused(self):
        record = record_json()
        del record["bundled_asset_groups"][2]["distribution_class"]
        self.assertIn("no distribution class that may ship", Tree(record=record).details())

    def test_a_group_of_a_class_that_may_not_ship_is_refused(self):
        record = record_json()
        record["bundled_asset_groups"][2]["distribution_class"] = "internal"
        tree = Tree(record=record)
        self.assertEqual(tree.rules_found(), ["data-file"])
        self.assertIn("'internal'", tree.details())

    def test_a_group_without_a_manifest_is_refused(self):
        record = record_json()
        del record["bundled_asset_groups"][2]["manifest_file"]
        self.assertIn("names no manifest", Tree(record=record).details())

    def test_a_manifest_that_is_not_in_the_tree_is_refused(self):
        tree = Tree()
        del tree.files["tools/lm/open.manifest.json"]
        self.assertIn("is not in the tree", tree.details())

    def test_a_model_built_from_a_source_that_may_not_ship_is_refused(self):
        tree = Tree(model=model_manifest(classes=("pack", "internal")))
        self.assertEqual(tree.rules_found(), ["data-file"])
        self.assertIn("declares a class that may not ship (internal)", tree.details())

    def test_a_lexicon_built_from_a_pack_that_may_not_ship_is_refused(self):
        self.assertIn("may not ship (internal)", Tree(lexicon=lexicon_manifest(source_class="internal")).details())

    def test_a_lexicon_built_with_internal_statistics_is_refused(self):
        self.assertIn("may not ship (internal)", Tree(lexicon=lexicon_manifest(internal=True)).details())

    def test_a_file_that_differs_from_the_checksum_of_its_manifest_is_refused(self):
        tree = Tree()
        tree.files["app/src/main/assets/lm/open.aklm"] = MODEL + b"-swapped"
        self.assertEqual(tree.rules_found(), ["data-file"])
        self.assertIn("differs from the checksum", tree.details())

    def test_a_recorded_file_that_differs_from_the_record_is_refused_whatever_its_type(self):
        for rel in VOICE:
            tree = Tree()
            tree.files[f"app/src/voice/assets/{rel}"] = VOICE[rel] + b"x"
            self.assertEqual(tree.rules_found(), ["recorded-file"], rel)
            self.assertIn(f"app/src/voice/assets/{rel}: group voice-", tree.details())
            self.assertIn("differs from the checksum the record states", tree.details())

    def test_a_group_that_describes_its_files_needs_no_manifest_but_a_class(self):
        self.assertEqual(Tree().rules_found(), [])
        tree = Tree(record=record_with_group("voice-model", distribution_class=None))
        self.assertEqual(tree.rules_found(), ["data-file"])
        self.assertIn("voice/x/model.onnx: group voice-model: no distribution class that may ship", tree.details())

    def test_a_model_file_its_group_record_does_not_state_is_refused(self):
        record = record_with_group("voice-model", model_record={"files": [
            {"name": "tokens.json", "sha256": sha(VOICE["voice/x/tokens.json"])},
            {"name": "NOTICE.md", "sha256": sha(VOICE["voice/x/NOTICE.md"])},
        ]})
        tree = Tree(record=record)
        self.assertEqual(tree.rules_found(), ["data-file"])
        self.assertIn("states no checksum for this file", tree.details())

    def test_a_tree_with_the_model_but_without_its_notice_is_refused(self):
        tree = Tree()
        del tree.files["app/src/voice/assets/voice/x/NOTICE.md"]
        self.assertEqual(tree.rules_found(), ["recorded-file"])
        self.assertIn("assets/voice/x/NOTICE.md: group voice-model: other files of the group are present", tree.details())

    def test_a_tree_without_any_voice_file_is_clean(self):
        tree = Tree()
        for rel in VOICE:
            del tree.files[f"app/src/voice/assets/{rel}"]
        self.assertEqual(tree.problems(), [])

    def test_recorded_files_reads_both_shapes(self):
        record = Tree().record()
        self.assertEqual(sorted(record.recorded), sorted(VOICE))
        self.assertEqual(record.recorded["voice/x/rules.json"], [("voice-rules", sha(VOICE["voice/x/rules.json"]))])
        self.assertEqual(rules.recorded_files({"model_record": {"files": "no list"}, "file_record": {"name": "a"}}), {})

    def test_declared_classes_reads_the_three_manifest_shapes(self):
        self.assertEqual(rules.declared_classes(lexicon_manifest("pack", internal=True)), ["pack", "internal"])
        self.assertEqual(rules.declared_classes({"source_class": "pack", "sources": [{"class": "production"}]}), ["pack", "production"])
        self.assertEqual(rules.declared_classes({"note": "no class"}), [])


def package(entries, prefix=""):
    """An invented APK (prefix '') or AAB (prefix 'base/') as bytes."""
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as archive:
        for name, data in entries.items():
            archive.writestr(prefix + name if not name.startswith("META-INF") else name, data)
    return buffer.getvalue()


GOOD_ENTRIES = {
    "AndroidManifest.xml": b"\x03\x00binary manifest",
    "classes.dex": b"dex\n035\x00 compiled code",
    "res/raw/keep.xml": b"\x03\x00binary",
    "res/layout/main.xml": b"\x03\x00binary",
    "assets/ime/keyboard/layouts/a.json": b"{}",
    "assets/license/notice.txt": b"notice",
    "assets/ime/dict/xx/words.tsv": TABLE,
    "assets/ime/dict/xx/PROVENANCE.json": json.dumps(lexicon_manifest()).encode(),
    "assets/lm/open.aklm": MODEL,
    "assets/dexopt/baseline.prof": b"pro\x00",
}
# GOOD_ENTRIES is a package of an edition without voice typing; this one holds the voice files too.
VOICE_ENTRIES = dict(GOOD_ENTRIES, **{f"assets/{rel}": data for rel, data in VOICE.items()})


class PackageScanTests(unittest.TestCase):
    def scan(self, entries, prefix="", prints=NO_PRINTS, ids=NO_IDS, tree=None):
        with tempfile.TemporaryDirectory() as tmp:
            (tree or Tree()).write_to(tmp)
            path = Path(tmp) / ("app.aab" if prefix else "app.apk")
            path.write_bytes(package(entries, prefix))
            findings, count = guard.check_archive(path, Path(tmp), prints, ids)
        self.assertEqual(count, len(entries))
        return findings

    def found(self, findings):
        return sorted({f.rule for f in findings})

    def test_a_package_of_declared_files_is_clean(self):
        self.assertEqual(self.scan(GOOD_ENTRIES), [])
        self.assertEqual(self.scan(GOOD_ENTRIES, prefix="base/"), [])

    def test_a_voice_package_with_the_recorded_files_is_clean(self):
        self.assertEqual(self.scan(VOICE_ENTRIES), [])
        self.assertEqual(self.scan(VOICE_ENTRIES, prefix="base/"), [])

    def test_a_voice_package_with_a_changed_model_byte(self):
        model = bytearray(VOICE["voice/x/model.onnx"])
        model[5] ^= 0x01
        for prefix in ("", "base/"):
            findings = self.scan(dict(VOICE_ENTRIES, **{"assets/voice/x/model.onnx": bytes(model)}), prefix=prefix)
            self.assertEqual([(f.rule, f.where) for f in findings], [
                ("recorded-file", f"app.{'aab' if prefix else 'apk'}!{prefix}assets/voice/x/model.onnx"),
            ])
            self.assertIn("group voice-model: the file differs from the checksum the record states", findings[0].detail)

    def test_a_voice_package_with_a_changed_licence_notice(self):
        notice = VOICE["voice/x/NOTICE.md"].replace(b"licence notice", b"another notice")
        for prefix in ("", "base/"):
            findings = self.scan(dict(VOICE_ENTRIES, **{"assets/voice/x/NOTICE.md": notice}), prefix=prefix)
            self.assertEqual([(f.rule, f.where) for f in findings], [
                ("recorded-file", f"app.{'aab' if prefix else 'apk'}!{prefix}assets/voice/x/NOTICE.md"),
            ])

    def test_a_voice_package_with_a_changed_tokenizer_or_rules_file(self):
        for rel in ("voice/x/tokens.json", "voice/x/rules.json"):
            findings = self.scan(dict(VOICE_ENTRIES, **{f"assets/{rel}": b"{}"}))
            self.assertEqual([(f.rule, f.where) for f in findings], [("recorded-file", f"app.apk!assets/{rel}")])

    def test_a_voice_package_without_the_licence_notice(self):
        entries = {name: data for name, data in VOICE_ENTRIES.items() if not name.endswith("NOTICE.md")}
        findings = self.scan(entries)
        self.assertEqual([(f.rule, f.where) for f in findings], [("recorded-file", "app.apk!assets/voice/x/NOTICE.md")])
        self.assertIn("this one is missing", findings[0].detail)

    def test_an_undeclared_model_in_an_apk_and_in_a_bundle(self):
        for prefix in ("", "base/"):
            findings = self.scan(dict(GOOD_ENTRIES, **{"assets/lm/private.aklm": MODEL}), prefix=prefix)
            self.assertEqual(self.found(findings), ["data-file", "unexpected-asset"], prefix)
            self.assertTrue(all("assets/lm/private.aklm" in f.where for f in findings))

    def test_the_local_only_lexicon_overlay_fails_the_scan(self):
        findings = self.scan(dict(GOOD_ENTRIES, **{"assets/ime/dict/xx/local.akd": b"AKD1"}))
        self.assertEqual(self.found(findings), ["data-file", "unexpected-asset"])

    def test_a_swapped_table_fails_against_the_checksum_of_the_record(self):
        findings = self.scan(dict(GOOD_ENTRIES, **{"assets/ime/dict/xx/words.tsv": b"other\t1\n"}))
        self.assertEqual(self.found(findings), ["data-file"])

    def test_an_export_file_type_among_the_assets(self):
        findings = self.scan(dict(GOOD_ENTRIES, **{"assets/ime/keyboard/pages.xml": b"<a/>"}))
        self.assertEqual(self.found(findings), ["forbidden-asset"])

    def test_export_markers_in_any_packaged_file(self):
        findings = self.scan(dict(GOOD_ENTRIES, **{"res/raw/keep.xml": EXPORT_ITEM}))
        self.assertEqual(self.found(findings), ["export"])
        findings = self.scan(dict(GOOD_ENTRIES, **{"assets/ime/keyboard/layouts/a.json": gzip.compress(EXPORT_ITEM)}))
        self.assertEqual(self.found(findings), ["export"])

    def test_a_registered_archive_inside_a_package(self):
        raw = b"invented raw archive bytes" * 10
        prints = guard.Fingerprints(
            {guard.fingerprint_of(sha(raw), len(raw))["sha256_of_sha256"]}, {guard.fingerprint_of(sha(raw), len(raw))["sha256_of_size"]}
        )
        findings = self.scan(dict(GOOD_ENTRIES, **{"assets/ime/keyboard/layouts/b.json": raw}), prints=prints)
        self.assertEqual(self.found(findings), ["fingerprint"])

    def test_a_private_identifier_in_compiled_code_and_in_an_asset(self):
        ids = guard.parse_identifiers(["Invented Origin Weekly"])
        entries = dict(GOOD_ENTRIES, **{"classes.dex": b"dex\n035\x00 string pool: invented  ORIGIN weekly \x00"})
        self.assertEqual(self.found(self.scan(entries, ids=ids)), ["identifier"])
        entries = dict(GOOD_ENTRIES, **{"assets/license/notice.txt": "from Invented Origin Weekly".encode()})
        findings = self.scan(entries, ids=ids)
        self.assertEqual(self.found(findings), ["identifier"])
        self.assertNotIn("Invented", " ".join(f.render() for f in findings))

    def test_a_missing_record_is_a_finding_not_a_pass(self):
        tree = Tree()
        del tree.files["docs/ASSET_PROVENANCE.json"]
        self.assertEqual(self.found(self.scan(GOOD_ENTRIES, tree=tree)), ["unexpected-asset"])

    def test_a_file_that_is_not_a_package(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "broken.apk"
            path.write_bytes(b"not a zip")
            findings, _ = guard.check_archive(path, Path(tmp), NO_PRINTS, NO_IDS)
        self.assertEqual(self.found(findings), ["path"])


class RepositoryTests(unittest.TestCase):
    """The record and the tree of this repository."""

    def test_the_asset_folders_of_the_repository_follow_the_record(self):
        paths = guard.tracked_paths(REPO)
        self.assertEqual([f.render() for f in guard.check_packaging_tree(REPO, paths)], [])

    def test_every_data_file_of_the_repository_has_its_own_entry_a_class_and_a_manifest(self):
        record = rules.load_record(REPO)
        self.assertIsNotNone(record)
        data_files = [
            m.group("rel") for m in map(rules.ASSET_DIR_RE.match, guard.tracked_paths(REPO))
            if m and rules.matches_any(m.group("rel"), record.data_globs)
        ]
        self.assertGreaterEqual(len(data_files), 5)
        for rel in data_files:
            groups = rules._groups_declaring_exactly(rel, record)
            self.assertTrue(groups, rel)
            for group in groups:
                self.assertIn(group.get("distribution_class"), record.shippable, rel)
                stated_in_the_record = rel.split("/")[-1] in rules.recorded_files(group)
                self.assertTrue(group.get("manifest_file") or group.get("provenance_file") or stated_in_the_record, rel)

    def test_the_voice_files_of_the_repository_are_compared_with_the_record(self):
        record = rules.load_record(REPO)
        expected = {
            f"voice/shrota/{name}"
            for name in ("model.int8.onnx", "tokenizer.json", "cmvn.json", "LICENSE-MODELS.md", "boundary-rules.v1.json")
        }
        self.assertEqual(expected - set(record.recorded), set())
        for rel in sorted(expected):
            data = (REPO / "app/src/shrota/assets" / rel).read_bytes()
            self.assertEqual(rules.check_recorded_file(rel, data, record), [], rel)
            self.assertEqual(
                [p.rule for p in rules.check_recorded_file(rel, data + b"\n", record)], ["recorded-file"], rel
            )

    TRANSLIT_DIR = "ime/translit/tlm-v8-compact"
    TRANSLIT_NAMES = ("encoder.int8.onnx", "decoder.int8.onnx", "vocab.json", "config.json", "LICENSE")

    def test_the_transliteration_model_files_of_the_repository_are_compared_with_the_record(self):
        record = rules.load_record(REPO)
        expected = {f"{self.TRANSLIT_DIR}/{name}" for name in self.TRANSLIT_NAMES}
        self.assertEqual(expected - set(record.recorded), set())
        for rel in sorted(expected):
            data = (REPO / "app/src/neuralModel/assets" / rel).read_bytes()
            self.assertEqual(rules.check_recorded_file(rel, data, record), [], rel)
            self.assertEqual(
                [p.rule for p in rules.check_recorded_file(rel, data + b"\n", record)], ["recorded-file"], rel
            )

    def test_a_package_with_the_recorded_files_is_clean_and_one_without_the_licence_text_is_not(self):
        entries = {"assets/license/notice.txt": b"n"}
        for name in self.TRANSLIT_NAMES:
            entries[f"assets/{self.TRANSLIT_DIR}/{name}"] = (
                REPO / "app/src/neuralModel/assets" / self.TRANSLIT_DIR / name
            ).read_bytes()
        with tempfile.TemporaryDirectory() as tmp:
            whole = Path(tmp) / "whole.apk"
            whole.write_bytes(package(entries))
            findings, _ = guard.check_archive(whole, REPO, NO_PRINTS, NO_IDS)
            self.assertEqual([f.render() for f in findings], [])
            del entries[f"assets/{self.TRANSLIT_DIR}/LICENSE"]
            bare = Path(tmp) / "bare.apk"
            bare.write_bytes(package(entries))
            findings, _ = guard.check_archive(bare, REPO, NO_PRINTS, NO_IDS)
        self.assertEqual(
            [(f.rule, f.where) for f in findings],
            [("recorded-file", f"bare.apk!assets/{self.TRANSLIT_DIR}/LICENSE")],
        )
        self.assertIn("this one is missing", findings[0].detail)

    def test_the_command_line_fails_on_a_changed_transliteration_model_and_on_an_uncleared_upstream_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "app.apk"
            path.write_bytes(package({
                "assets/license/notice.txt": b"n",
                f"assets/{self.TRANSLIT_DIR}/LICENSE": b"A licence text that is not the recorded one.\n",
                f"assets/{self.TRANSLIT_DIR}/lex_ne.tsv": b"word\t1\n",
                f"assets/{self.TRANSLIT_DIR}/ctx.int8.onnx": b"ONNX",
                f"assets/{self.TRANSLIT_DIR}/model.q8_0.gguf": b"GGUF",
            }))
            script = str(REPO / "scripts" / "ci" / "check_private_corpus.py")
            done = subprocess.run([sys.executable, "-B", script, "--archives", str(path)], capture_output=True, text=True)
        self.assertEqual(done.returncode, 1, done.stderr)
        group = "group transliteration-lm-v8-compact"
        self.assertIn(
            f"recorded-file: app.apk!assets/{self.TRANSLIT_DIR}/LICENSE: {group}: the file differs", done.stderr
        )
        for name in ("encoder.int8.onnx", "decoder.int8.onnx", "vocab.json", "config.json"):
            self.assertIn(f"recorded-file: app.apk!assets/{self.TRANSLIT_DIR}/{name}: {group}: other files", done.stderr)
        for name in ("lex_ne.tsv", "ctx.int8.onnx", "model.q8_0.gguf"):
            self.assertIn(f"forbidden-asset: app.apk!assets/{self.TRANSLIT_DIR}/{name}", done.stderr)

    def test_the_command_line_scans_a_package_and_fails_on_an_undeclared_asset(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "app.apk"
            path.write_bytes(package({"assets/license/notice.txt": b"n", "assets/lm/undeclared.aklm": MODEL}))
            script = str(REPO / "scripts" / "ci" / "check_private_corpus.py")
            done = subprocess.run([sys.executable, "-B", script, "--archives", str(path)], capture_output=True, text=True)
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("unexpected-asset: app.apk!assets/lm/undeclared.aklm", done.stderr)
        self.assertIn("data-file: app.apk!assets/lm/undeclared.aklm", done.stderr)

    def test_the_command_line_fails_on_a_changed_voice_licence_notice_and_on_a_model_shipped_without_its_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "app.apk"
            path.write_bytes(package({
                "assets/license/notice.txt": b"n",
                "assets/voice/shrota/LICENSE-MODELS.md": b"A notice that is not the recorded one.\n",
            }))
            script = str(REPO / "scripts" / "ci" / "check_private_corpus.py")
            done = subprocess.run([sys.executable, "-B", script, "--archives", str(path)], capture_output=True, text=True)
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn(
            "recorded-file: app.apk!assets/voice/shrota/LICENSE-MODELS.md: group shrota-tiny-v9-model: the file differs",
            done.stderr,
        )
        for name in ("model.int8.onnx", "tokenizer.json", "cmvn.json"):
            self.assertIn(f"recorded-file: app.apk!assets/voice/shrota/{name}: group shrota-tiny-v9-model: other files", done.stderr)
        self.assertNotIn("boundary-rules", done.stderr)

    def test_the_bundled_language_model_pack_is_recorded_and_verified(self):
        lm_dir = "ime/lm/ne_NP/open-sa"
        lm_names = ("ne-open-sa-3g-p1e-6g.aklm", "PACK.json", "LICENSE")
        record = rules.load_record(REPO)
        for name in lm_names:
            rel = f"{lm_dir}/{name}"
            self.assertIn(rel, record.recorded)
            data = (REPO / "app/src/main/assets" / rel).read_bytes()
            self.assertEqual(rules.check_recorded_file(rel, data, record), [], rel)
            self.assertEqual(
                [p.rule for p in rules.check_recorded_file(rel, data + b"\n", record)], ["recorded-file"], rel
            )
        pack_manifest = json.loads((REPO / "app/src/main/assets" / lm_dir / "PACK.json").read_text(encoding="utf-8"))
        self.assertEqual(
            rules.stated_checksum(pack_manifest, "ne-open-sa-3g-p1e-6g.aklm"),
            sha((REPO / "app/src/main/assets" / lm_dir / "ne-open-sa-3g-p1e-6g.aklm").read_bytes()),
        )
        entries = {"assets/license/notice.txt": b"n"}
        for name in lm_names:
            entries[f"assets/{lm_dir}/{name}"] = (REPO / "app/src/main/assets" / lm_dir / name).read_bytes()
        with tempfile.TemporaryDirectory() as tmp:
            whole = Path(tmp) / "whole.apk"
            whole.write_bytes(package(entries))
            findings, _ = guard.check_archive(whole, REPO, NO_PRINTS, NO_IDS)
            self.assertEqual([f.render() for f in findings], [])
            del entries[f"assets/{lm_dir}/LICENSE"]
            bare = Path(tmp) / "bare.apk"
            bare.write_bytes(package(entries))
            findings, _ = guard.check_archive(bare, REPO, NO_PRINTS, NO_IDS)
        self.assertEqual(
            [(f.rule, f.where) for f in findings],
            [("recorded-file", f"bare.apk!assets/{lm_dir}/LICENSE")],
        )


if __name__ == "__main__":
    unittest.main()
