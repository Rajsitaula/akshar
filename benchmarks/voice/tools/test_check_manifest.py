# Copyright 2026 The Akshar Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Tests for check_manifest.py: every rule must fire, and the shipped manifest must pass."""

import io
import json
import sys
import tempfile
import unicodedata
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

_TOOLS_DIR = str(Path(__file__).resolve().parent)
if _TOOLS_DIR not in sys.path:
    sys.path.insert(0, _TOOLS_DIR)
import check_manifest as cm  # noqa: E402

FILE_NAME = "akshar-realworld-v0.0.1.jsonl"
EYELASH = "\u0930\u094d\u200d\u092f"  # ra, virama, ZWJ, ya
REPH = "\u0930\u094d\u092f"  # ra, virama, ya

OWNER_TEXTS = {
    "owner_sample_1": "आज बिहान आकाश सफा थियो। हामी घुम्न निस्कियौँ।",
    "owner_sample_2": "हिजो साँझ ठूलो पानी प" + EYELASH + "ो।",
    "owner_sample_3": "भोलि हामी भक्तपुर जाने योजनामा छौँ।",
    "owner_sample_4": "भाइले सोध्यो, आज पनि जाने होइन र?",
}


def prompt(pid, split, category, text, **extra):
    record = {
        "schema": cm.PROMPT_SCHEMA, "id": pid, "split": split, "category": category,
        "text": text, "proper_nouns": [], "latin_tokens": [], "tags": [],
        "source": "original", "notes": "",
    }
    record.update(extra)
    return record


def base_records():
    """A small manifest that satisfies every rule."""
    records = [
        prompt("rw-000001", "dev", "household", OWNER_TEXTS["owner_sample_1"],
               source="owner_manual_test", tags=["owner_paragraph", "owner_sample_1"]),
        prompt("rw-000002", "dev", "household", "आज बिहान आकाश सफा थियो।",
               source="owner_manual_test", tags=["owner_sentence", "owner_sample_1"]),
        prompt("rw-000003", "dev", "household", "हामी घुम्न निस्कियौँ।",
               source="owner_manual_test", tags=["owner_sentence", "owner_sample_1"]),
        prompt("rw-000004", "dev", "household", OWNER_TEXTS["owner_sample_2"],
               source="owner_manual_test",
               tags=["owner_paragraph", "owner_sentence", "owner_sample_2"]),
        prompt("rw-000005", "dev", "household", OWNER_TEXTS["owner_sample_3"],
               source="owner_manual_test", proper_nouns=["भक्तपुर"],
               tags=["owner_paragraph", "owner_sentence", "owner_sample_3"]),
        prompt("rw-000006", "dev", "household", OWNER_TEXTS["owner_sample_4"],
               source="owner_manual_test",
               tags=["owner_paragraph", "owner_sentence", "owner_sample_4"]),
        prompt("rw-000007", "dev", "household", "भात पाकिसक्यो, सबैजना खान आऊ।",
               tags=["condition_matrix"]),
        prompt("rw-000008", "validation", "household", "बत्ती गयो, मैनबत्ती कहाँ राखेको छ?",
               tags=["condition_matrix"]),
        prompt("rw-000009", "test", "household", "बुबा अफिसबाट आइपुग्नुभएको छैन।",
               tags=["condition_matrix"]),
        prompt("rw-000010", "dev", "command", "ढोका खोल।"),
        prompt("rw-000011", "validation", "command", "यता आऊ।"),
        prompt("rw-000012", "test", "command", "कति बजे आउँछौ?"),
        prompt("rw-000013", "test", "numbers_dates_money", "यसको मूल्य रु. ५०० हो।",
               spoken="यसको मूल्य पाँच सय रुपैयाँ हो।"),
        prompt("rw-000014", "dev", "numbers_dates_money", "बस बिहान ६ बजे छुट्छ।",
               spoken="बस बिहान छ बजे छुट्छ।"),
        prompt("rw-000015", "validation", "numbers_dates_money", "कक्षामा ४५ जना विद्यार्थी छन्।",
               spoken="कक्षामा पैँतालीस जना विद्यार्थी छन्।",
               notes="variant:पैँतालीस=पैँतालिस; free text"),
        prompt("rw-000016", "test", "code_switch", "भोलिको meeting कति बजे हो?",
               spoken="भोलिको मिटिङ कति बजे हो?", latin_tokens=["meeting"]),
        prompt("rw-000017", "dev", "code_switch", "WiFi को password के हो?",
               spoken="वाइफाइको पासवर्ड के हो?", latin_tokens=["WiFi", "password"]),
        prompt("rw-000018", "validation", "code_switch", "यो file download भएन।",
               spoken="यो फाइल डाउनलोड भएन।", latin_tokens=["file", "download"]),
    ]
    return records


def owner_hashes():
    return {tag: cm.sha256_text(text) for tag, text in OWNER_TEXTS.items()}


class ManifestFixture(unittest.TestCase):
    """Writes a manifest directory and runs the checker on it."""

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self._tmp.name)
        self.addCleanup(self._tmp.cleanup)

    def write(self, records, manifest_patch=None, entry_patch=None, raw_lines=None):
        path = self.dir / FILE_NAME
        with path.open("w", encoding="utf-8", newline="\n") as handle:
            for record in records:
                handle.write(json.dumps(record, ensure_ascii=False) + "\n")
            for line in raw_lines or []:
                handle.write(line + "\n")
        scratch = []
        summary = cm.summarise(cm.load_jsonl(path, scratch))
        entry = {"name": "akshar-realworld", "path": FILE_NAME, "sha256": cm.sha256_file(path)}
        entry.update(summary)
        entry.update(entry_patch or {})
        manifest = {
            "schema_version": "1.0", "dataset": "akshar-realworld", "dataset_version": "0.0.1",
            "date": "2026-12-23", "license": "CC0-1.0",
            "status": list(cm.REQUIRED_STATUS), "prompt_schema": cm.PROMPT_SCHEMA,
            "total_items": summary["item_count"], "files": [entry],
            "latin_token_renderings": {
                "meeting": "मिटिङ", "wifi": "वाइफाइ", "password": "पासवर्ड",
                "file": "फाइल", "download": "डाउनलोड",
            },
        }
        manifest.update(manifest_patch or {})
        (self.dir / "MANIFEST.json").write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )

    def run_checks(self):
        return cm.run_checks(self.dir, owner_hashes())

    def assert_error(self, result, fragment):
        self.assertFalse(result["ok"], "expected a failure mentioning: " + fragment)
        self.assertTrue(
            any(fragment in error for error in result["errors"]),
            f"no error mentions {fragment!r}; got {result['errors']}",
        )

    def check_change(self, fragment, mutate):
        """Apply ``mutate`` to a valid manifest and expect an error with ``fragment``."""
        records = base_records()
        mutate(records)
        self.write(records)
        self.assert_error(self.run_checks(), fragment)


class TestValidManifest(ManifestFixture):
    def test_fixture_passes(self):
        self.write(base_records())
        result = self.run_checks()
        self.assertEqual(result["errors"], [])
        self.assertTrue(result["ok"])
        info = result["files"][FILE_NAME]
        self.assertEqual(info["item_count"], 18)
        self.assertEqual(info["split_counts"], {"dev": 10, "validation": 4, "test": 4})
        self.assertEqual(info["condition_matrix_count"], 3)
        self.assertEqual(info["owner_manual_test_count"], 6)

    def test_cli_exit_codes(self):
        self.write(base_records())
        # The command line uses the pinned owner hashes, so the fixture must fail there.
        with redirect_stdout(io.StringIO()) as out:
            code = cm.main(["--manifest-dir", str(self.dir)])
        self.assertEqual(code, 1)
        self.assertIn("RESULT: FAIL", out.getvalue())
        with redirect_stdout(io.StringIO()) as out:
            cm.main(["--manifest-dir", str(self.dir), "--json"])
        self.assertFalse(json.loads(out.getvalue())["ok"])


class TestRecordRules(ManifestFixture):
    def test_schema_value(self):
        self.check_change("'schema' must be", lambda r: r[9].update(schema="akshar.voice.prompt/2"))

    def test_missing_key(self):
        self.check_change("missing required key 'notes'", lambda r: r[9].pop("notes"))

    def test_unknown_key(self):
        self.check_change("unknown key 'speaker'", lambda r: r[9].update(speaker="spk-01"))

    def test_bad_id(self):
        self.check_change("'id' must look like", lambda r: r[9].update(id="rw-10"))

    def test_bad_split(self):
        self.check_change("'split' must be one of", lambda r: r[9].update(split="train"))

    def test_bad_source(self):
        self.check_change("'source' must be one of", lambda r: r[9].update(source="book"))

    def test_bad_tag(self):
        self.check_change("must be a lower-case identifier", lambda r: r[9].update(tags=["Bad Tag"]))

    def test_not_nfc(self):
        precomposed = "\u095cोका खोल।"  # U+095C is excluded from NFC composition
        self.assertNotEqual(precomposed, unicodedata.normalize("NFC", precomposed))
        self.check_change("is not Unicode NFC", lambda r: r[9].update(text=precomposed))

    def test_em_dash(self):
        self.check_change("em dash", lambda r: r[6].update(text="भात पाकिसक्यो \u2014 खान आऊ।"))

    def test_double_space(self):
        self.check_change("double space", lambda r: r[6].update(text="भात  पाकिसक्यो।"))

    def test_space_before_punctuation(self):
        self.check_change("space before a punctuation", lambda r: r[6].update(text="भात पाकिसक्यो ।"))

    def test_unexpected_character(self):
        self.check_change("unexpected character U+00A0", lambda r: r[6].update(text="भात\u00a0पाकिसक्यो।"))

    def test_terminal_punctuation(self):
        self.check_change("must end with", lambda r: r[6].update(text="भात पाकिसक्यो"))

    def test_eyelash_form(self):
        self.check_change("eyelash", lambda r: r[6].update(text="हिजो ठूलो पानी प" + REPH + "ो।"))

    def test_reph_in_ordinary_words_is_fine(self):
        records = base_records()
        records[6]["text"] = "सूर्योदय हेर्न पर्यटक कार्यालयबाट निस्के।"
        self.write(records)
        self.assertEqual(self.run_checks()["errors"], [])

    def test_digits_need_spoken(self):
        self.check_change("'spoken' is required", lambda r: r[12].pop("spoken"))

    def test_devanagari_digits_need_spoken(self):
        self.check_change("'spoken' is required", lambda r: r[13].pop("spoken"))

    def test_spoken_must_not_hold_digits(self):
        self.check_change("contains digits", lambda r: r[13].update(spoken="बस बिहान 6 बजे छुट्छ।"))

    def test_spoken_must_differ(self):
        self.check_change(
            "must be left out when it equals", lambda r: r[9].update(spoken=r[9]["text"])
        )

    def test_spoken_must_be_devanagari(self):
        self.check_change(
            "Devanagari only", lambda r: r[15].update(spoken="भोलिको meeting कति बजे होला?")
        )

    def test_latin_tokens_must_match(self):
        self.check_change("does not match the Latin tokens", lambda r: r[16].update(latin_tokens=["WiFi"]))

    def test_latin_needs_spoken(self):
        self.check_change("contains Latin-script tokens", lambda r: r[15].pop("spoken"))

    def test_latin_rendering_must_be_listed(self):
        records = base_records()
        self.write(records, manifest_patch={"latin_token_renderings": {"wifi": "वाइफाइ"}})
        self.assert_error(self.run_checks(), "has no entry for 'meeting'")

    def test_proper_noun_must_occur(self):
        self.check_change("does not occur in 'text'", lambda r: r[8].update(proper_nouns=["पोखरा"]))

    def test_command_length(self):
        self.check_change("at most 4", lambda r: r[9].update(text="ढोका खोल अनि भित्र आऊ।"))

    def test_paragraph_length(self):
        self.check_change("expected 40 to 120", lambda r: r[6].update(category="paragraph"))

    def test_owner_paragraph_is_exempt_from_length(self):
        records = base_records()
        for record in records[:9]:
            record["category"] = "paragraph"
        phrases = [
            "हामी सबै मिलेर खेतमा काम गर्न गयौँ",
            "दिदीले बजारबाट ताजा तरकारी किनेर ल्याउनुभयो अनि",
            "पानी परेपछि बाटो हिलो भएर हिँड्न गाह्रो",
        ]
        for record, phrase in zip(records[6:9], phrases):
            record["text"] = " ".join([phrase] * 6) + "।"
        self.write(records)
        self.assertEqual(self.run_checks()["errors"], [])

    def test_variant_note_format(self):
        self.check_change("malformed note", lambda r: r[14].update(notes="variant:पैँतालीस"))

    def test_variant_note_must_name_a_form_in_the_prompt(self):
        self.check_change("not in the prompt", lambda r: r[14].update(notes="variant:ठूलो=ठुलो"))

    def test_invalid_json_line(self):
        self.write(base_records(), raw_lines=["{not json"])
        self.assert_error(self.run_checks(), "invalid JSON")


class TestSetRules(ManifestFixture):
    def test_duplicate_id(self):
        self.check_change("duplicate id 'rw-000010'", lambda r: r[10].update(id="rw-000010"))

    def test_duplicate_text_ignores_punctuation_and_spaces(self):
        self.check_change(
            "duplicate text", lambda r: r[7].update(text="भात पाकि सक्यो; सबैजना, खान आऊ!")
        )

    def test_near_duplicate(self):
        def mutate(records):
            records[6]["text"] = "भोलि बिहान साढे सात बजे हामी सबै जना बजार जाने योजनामा छौँ।"
            records[7]["text"] = "भोलि बिहान साढे आठ बजे हामी सबै जना बजार जाने योजनामा छौँ।"
        self.check_change("near-duplicate", mutate)

    def test_short_prompts_are_not_near_duplicates(self):
        records = base_records()
        records[9]["text"] = "आऊ।"
        records[10]["text"] = "जाऊ।"
        self.write(records)
        self.assertEqual(self.run_checks()["errors"], [])

    def test_sentence_shared_between_splits(self):
        self.check_change(
            "and also in split",
            lambda r: r[8].update(text="बुबा आइपुग्नुभएको छैन। भात पाकिसक्यो, सबैजना खान आऊ।"),
        )

    def test_sentence_may_repeat_inside_one_split(self):
        records = base_records()
        records[6]["text"] = "आज बिहान आकाश सफा थियो। भात पाकिसक्यो।"
        self.write(records)
        self.assertEqual(self.run_checks()["errors"], [])

    def test_category_missing_from_a_split(self):
        self.check_change(
            "category 'command' has no prompt in split 'validation'",
            lambda r: r[10].update(category="household"),
        )

    def test_condition_matrix_in_every_split(self):
        self.check_change(
            "split 'test' has no prompt tagged 'condition_matrix'", lambda r: r[8].update(tags=[])
        )


class TestOwnerSamples(ManifestFixture):
    def test_changed_owner_text(self):
        self.check_change(
            "SHA-256 mismatch", lambda r: r[4].update(text="भोलि हामी भक्तपुर जाने योजनामा छौं।")
        )

    def test_owner_sample_missing(self):
        self.check_change("found 0", lambda r: r.pop(5))

    def test_owner_sample_outside_dev(self):
        self.check_change("must be in the 'dev' split", lambda r: r[5].update(split="test"))

    def test_owner_sentence_missing(self):
        self.check_change("is missing as its own prompt", lambda r: r.pop(2))


class TestManifestJson(ManifestFixture):
    def test_hash_mismatch(self):
        self.write(base_records(), entry_patch={"sha256": "0" * 64})
        self.assert_error(self.run_checks(), "SHA-256 mismatch")

    def test_count_mismatch(self):
        self.write(base_records(), entry_patch={"item_count": 17})
        self.assert_error(self.run_checks(), "'item_count'")

    def test_split_count_mismatch(self):
        self.write(base_records(), entry_patch={"split_counts": {"dev": 9, "validation": 5, "test": 4}})
        self.assert_error(self.run_checks(), "'split_counts'")

    def test_category_count_mismatch(self):
        self.write(base_records(), entry_patch={"category_counts": {"household": 18}})
        self.assert_error(self.run_checks(), "'category_counts'")

    def test_total_items_mismatch(self):
        self.write(base_records(), manifest_patch={"total_items": 600})
        self.assert_error(self.run_checks(), "'total_items'")

    def test_status_must_name_both_states(self):
        self.write(base_records(), manifest_patch={"status": ["prompts_only_no_recordings_yet"]})
        self.assert_error(self.run_checks(), "awaiting_native_linguist_review")

    def test_licence(self):
        self.write(base_records(), manifest_patch={"license": "CC-BY-4.0"})
        self.assert_error(self.run_checks(), "'license' must be 'CC0-1.0'")

    def test_version_must_match_file_name(self):
        self.write(base_records(), manifest_patch={"dataset_version": "0.2.0"})
        self.assert_error(self.run_checks(), "does not match the file name version")

    def test_missing_manifest(self):
        self.write(base_records())
        (self.dir / "MANIFEST.json").unlink()
        self.assert_error(self.run_checks(), "MANIFEST.json not found")

    def test_update_manifest_repairs_counts_and_hash(self):
        self.write(base_records(), entry_patch={"sha256": "0" * 64, "item_count": 1},
                   manifest_patch={"total_items": 1})
        self.assertFalse(self.run_checks()["ok"])
        with redirect_stderr(io.StringIO()):
            changed = cm.update_manifest(self.dir)
        self.assertIn(FILE_NAME + ": sha256", changed)
        self.assertIn("total_items", changed)
        self.assertEqual(self.run_checks()["errors"], [])
        self.assertEqual(cm.update_manifest(self.dir), [])


class TestHelpers(unittest.TestCase):
    def test_compare_key(self):
        self.assertEqual(cm.compare_key("हुन्छ, म आउँछु।"), cm.compare_key("हुन्छ म  आउँछु!"))
        self.assertEqual(cm.compare_key("WiFi को"), "wifiको")
        self.assertEqual(cm.compare_key("प" + EYELASH + "ो"), cm.compare_key("प" + REPH + "ो"))

    def test_split_sentences(self):
        self.assertEqual(
            cm.split_sentences("के भयो? ओहो! म आउँदै छु।"), ["के भयो", "ओहो", "म आउँदै छु"]
        )

    def test_levenshtein(self):
        self.assertEqual(cm.levenshtein("नमस्ते", "नमस्ते"), 0)
        self.assertEqual(cm.levenshtein("", "नेपाल"), 5)
        self.assertEqual(cm.levenshtein("नमस्ते", "नमसते"), 1)
        self.assertGreater(cm.levenshtein("कखगघङ", "चछजझञ", limit=2), 2)

    def test_similarity(self):
        self.assertEqual(cm.similarity("", ""), 1.0)
        self.assertAlmostEqual(cm.similarity("abcdefghij", "abcdefghiX"), 0.9)

    def test_near_duplicates_need_length(self):
        self.assertEqual(cm.find_near_duplicates([("a", "हुन्छ"), ("b", "हुन्न")]), [])


class TestShippedManifest(unittest.TestCase):
    """The manifest in the repository must pass with the pinned owner hashes."""

    @classmethod
    def setUpClass(cls):
        cls.result = cm.run_checks(cm.DEFAULT_MANIFEST_DIR)
        cls.records = []
        for path in sorted(cm.DEFAULT_MANIFEST_DIR.glob("akshar-realworld-v*.jsonl")):
            cls.records.extend(cm.load_jsonl(path, []))

    def test_passes(self):
        self.assertEqual(self.result["errors"], [])
        self.assertTrue(self.result["ok"])

    def test_size_is_within_the_requested_range(self):
        self.assertGreaterEqual(len(self.records), 500)
        self.assertLessEqual(len(self.records), 1000)

    def test_every_category_in_every_split(self):
        for info in self.result["files"].values():
            for category, counts in info["category_split_counts"].items():
                for split in cm.SPLITS:
                    self.assertGreater(counts[split], 0, f"{category} in {split}")

    def test_owner_samples_are_whole_and_in_dev(self):
        whole = [r for r in self.records if "owner_paragraph" in r["tags"]]
        self.assertEqual(len(whole), 4)
        self.assertEqual(
            sorted(cm.sha256_text(r["text"]) for r in whole),
            sorted(cm.OWNER_SAMPLE_SHA256.values()),
        )
        for record in self.records:
            if record["source"] == "owner_manual_test":
                self.assertEqual(record["split"], "dev")

    def test_owner_samples_keep_their_eyelash_forms(self):
        text = " ".join(r["text"] for r in self.records if "owner_paragraph" in r["tags"])
        self.assertIn("ग" + EYELASH + "ौँ", text)
        self.assertIn("प" + EYELASH + "ो", text)

    def test_status_says_nothing_was_recorded(self):
        manifest = json.loads(
            (cm.DEFAULT_MANIFEST_DIR / "MANIFEST.json").read_text(encoding="utf-8")
        )
        self.assertEqual(manifest["recordings"], 0)
        self.assertEqual(manifest["speakers"], 0)
        self.assertFalse(manifest["human_verified"])
        for needed in cm.REQUIRED_STATUS:
            self.assertIn(needed, manifest["status"])

    def test_test_split_is_about_half(self):
        counts = {}
        for record in self.records:
            counts[record["split"]] = counts.get(record["split"], 0) + 1
        share = counts["test"] / len(self.records)
        self.assertGreater(share, 0.4)
        self.assertLess(share, 0.6)


if __name__ == "__main__":
    unittest.main()
