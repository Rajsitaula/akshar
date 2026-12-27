#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""python3 -B -m unittest -v tools/translit-dataset/test_pipeline.py

The evaluation sets used here are made up. The real held-out files are never opened by a test.
"""

import contextlib
import hashlib
import http.server
import io
import json
import os
import random
import re
import sqlite3
import subprocess
import sys
import tempfile
import threading
import unittest
import zipfile
from pathlib import Path
from unittest import mock

TOOL = Path(__file__).resolve().parent
sys.path.insert(0, str(TOOL))

import exclusions  # noqa: E402
import exporting  # noqa: E402
import nepali_content  # noqa: E402
import pipeline  # noqa: E402
import providers  # noqa: E402
import romanizer  # noqa: E402
import schema  # noqa: E402
import validator  # noqa: E402
from lexicon import Lexicon, VocabularyTracker  # noqa: E402
from schema import LanguageSpan, RomanVariant, SentenceRecord  # noqa: E402
from store import Admission, Store, StoreBusy  # noqa: E402

LEXICON = Lexicon()
MIGRATIONS = schema.REPO_ROOT / "website" / "db" / "migrations"

HELD_ROMAN = "suntali phool barima ramrari fulyo"
HELD_UNICODE = "सुन्तली फूल बारीमा राम्ररी फुल्यो।"


def make_data(root: Path) -> Path:
    """A data folder with invented evaluation sets in the real layout."""
    nepalipi = root / "bench/external/nepalipi-benchmark/data"
    nepalipi.mkdir(parents=True)
    (nepalipi / "sentence-cases.json").write_text(json.dumps([{"id": "s1", "roman": "gulab jamun kasle banayo hola", "expected": "नपढ्नुपर्ने उत्तर यहाँ छ"}], ensure_ascii=False))
    (nepalipi / "word-cases.json").write_text(json.dumps([{"id": "w1", "roman": "jhilimili", "expected": "झिलिमिली"}], ensure_ascii=False))
    archive = root / "ling-data/raw/aksharantar-nep/nep.zip"
    archive.parent.mkdir(parents=True)
    with zipfile.ZipFile(archive, "w") as z:
        z.writestr("nep_test.json", json.dumps({"unique_identifier": "nep1", "native word": "खुर्सानीबारी", "english word": "khursanibari", "source": "x"}, ensure_ascii=False) + "\n")
    for split in ("dev", "validation", "final-heldout"):
        folder = root / "eval/translit-independent" / split
        folder.mkdir(parents=True)
        rows = [{"roman": HELD_ROMAN, "reference_text": HELD_UNICODE, "acceptable_sentence_references": []}] if split == "final-heldout" else [{"roman": f"{split} ko namuna vakya yahi ho", "reference_text": "नमुना वाक्य यही हो।"}]
        (folder / "sentences.jsonl").write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows))
        (folder / "words.jsonl").write_text(json.dumps({"roman": f"{split}shabda", "references": [{"text": "शब्दविशेष"}]}, ensure_ascii=False) + "\n")
    return root


def pair(roman, unicode_text, **more):
    values = dict(category="everyday_conversation", generation_method="agent_batch", generation_model="model-a")
    values.update(more)
    record = SentenceRecord(roman, unicode_text, **values)
    if "language_spans" not in more:
        record.language_spans = providers.spans_of(record.unicode_text)
        record.has_code_mix = any(s.lang == "en" for s in record.language_spans)
    return record


def judged(roman, unicode_text, verdicts=(), diagnostic=None, **more):
    record = pair(roman, unicode_text, **more)
    validator.Validator(LEXICON).validate(record, verdicts, diagnostic)
    return record


def run(*args, data=None, env=None):
    """The command line in this process: (exit code, result or None, messages)."""
    out, err = io.StringIO(), io.StringIO()
    values = {**({"AKSHAR_DATA": str(data)} if data else {}), **(env or {})}
    with mock.patch.dict(os.environ, values), contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = pipeline.main([str(a) for a in args])
    return code, json.loads(out.getvalue()) if out.getvalue().strip() else None, err.getvalue()


class Temporary(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(prefix="akshar-translit-")
        self.addCleanup(folder.cleanup)
        self.tmp = Path(folder.name)


class SchemaTest(unittest.TestCase):
    def test_enums_equal_the_migration(self):
        sql = (MIGRATIONS / "012_roman_nepali_translit_dataset.sql").read_text()
        table = sql[sql.index("CREATE TABLE IF NOT EXISTS translit_sentences"):]
        for column, values in (
            ("category", schema.CATEGORIES), ("register", schema.REGISTERS), ("length_bucket", schema.LENGTH_BUCKETS),
            ("difficulty", schema.DIFFICULTIES), ("verification_status", schema.VERIFICATION_STATUSES), ("dataset_split", schema.DATASET_SPLITS),
        ):
            allowed = re.findall(r"'([^']+)'", re.search(rf"{column} IN \(([^)]*)\)", table).group(1))
            self.assertEqual(sorted(allowed), sorted(values), column)
        self.assertEqual((len(schema.CATEGORIES), len(schema.VERIFICATION_STATUSES)), (23, 11))
        self.assertEqual(list(schema.PHASES.values()), [10_000, 100_000, 500_000, 1_000_000, 5_000_000])

    def test_round_trip_keeps_everything(self):
        record = pair("aaja office ma xu", "आज office मा छु।", alternative_roman_variants=[RomanVariant("aaja offce ma xu", "missing_letter", True)], corrected_grammar_text="आज म office मा छु।")
        again = SentenceRecord.from_dict(json.loads(record.to_json()))
        self.assertEqual(again.to_dict(), record.to_dict())
        row = record.to_dict()
        self.assertEqual(row["roman_sha256"], hashlib.sha256(b"aaja office ma xu").hexdigest())
        self.assertEqual(row["corrected_grammar_text"], "आज म office मा छु।")
        self.assertEqual(row["unicode_text"], "आज office मा छु।")
        self.assertIs(row["alternative_roman_variants"][0]["isIntentionalTypo"], True)

    def test_typo_label_must_be_a_boolean(self):
        for value in (None, "true", 1):
            with self.assertRaises((schema.SchemaError, TypeError, ValueError)):
                RomanVariant("x", "y", value)

    def test_pipeline_cannot_claim_human_work(self):
        record = pair("ma ghar janchu", "म घर जान्छु।")
        for status in schema.HUMAN_STATUSES:
            with self.assertRaises(schema.SchemaError):
                record.set_automated_status(status)
        self.assertIn("HUMAN_VERIFIED", schema.HUMAN_STATUSES)

    def test_normalization(self):
        self.assertEqual(schema.normalize_unicode("७:३० बजे"), "७:३० बजे")
        self.assertEqual(schema.normalize_unicode("अाज"), "आज")  # अ + ा typed instead of आ
        self.assertEqual(schema.unicode_dedup_key("राम, घर गयो ।"), schema.unicode_dedup_key("राम घर गयो।"))


class ExclusionsTest(Temporary):
    def load(self, **options):
        return exclusions.load_exclusions(akshar_data=make_data(self.tmp), **options)

    def test_every_source_blocks(self):
        index = self.load()
        self.assertTrue(index.summary()["complete"], index.summary())
        for roman in ("gulab jamun kasle banayo hola", "Gulab  JAMUN kasle banayo hola!", "jhilimili", "khursanibari", HELD_ROMAN, "dev ko namuna vakya yahi ho"):
            self.assertEqual(index.check([roman], []), "exact_roman", roman)
        self.assertEqual(index.check(["kei aru"], [HELD_UNICODE.replace("।", " ।")]), "exact_unicode")
        self.assertIsNone(index.check(["chhimeki ko bakhrale kaauli khayo"], ["छिमेकीको बाख्राले काउली खायो।"]))

    def test_near_copies_block(self):
        index = self.load()
        self.assertIn(index.check(["suntali phul barima ramrari phulyo"], []), ("exact_roman", "overlap_roman"))
        self.assertEqual(index.check(["aru nai"], ["हिजो सुन्तली फूल बारीमा राम्ररी फुल्यो रे।"]), "overlap_unicode")

    def test_foreign_answers_are_never_loaded(self):
        index = self.load()
        for answer in ("नपढ्नुपर्ने उत्तर यहाँ छ", "झिलिमिली", "खुर्सानीबारी"):
            self.assertIsNone(index.check([], [answer]), answer)

    def test_missing_or_skipped_source_is_not_complete(self):
        data = make_data(self.tmp / "a")
        skipped = exclusions.load_exclusions(akshar_data=data, include_final_heldout=False)
        self.assertFalse(skipped.summary()["complete"])
        self.assertIsNone(skipped.check([HELD_ROMAN], []))
        (data / "eval/translit-independent/final-heldout/words.jsonl").unlink()
        self.assertFalse(exclusions.load_exclusions(akshar_data=data).summary()["complete"])

    def test_custom_file(self):
        custom = self.tmp / "own.tsv"
        custom.write_text("# comment\nmero gopya vakya ho yo\tमेरो गोप्य वाक्य हो यो\n")
        index = self.load(custom_files=[custom])
        self.assertEqual(index.check(["mero gopya vakya ho yo"], []), "exact_roman")
        self.assertEqual(index.check([], ["मेरो गोप्य वाक्य हो यो।"]), "exact_unicode")
        with self.assertRaises(OSError):
            exclusions.load_exclusions(akshar_data=self.tmp, custom_files=[self.tmp / "absent.txt"])


class LexiconTest(unittest.TestCase):
    def test_real_dictionary(self):
        self.assertGreater(len(LEXICON), 160_000)
        for word in ("नेपाल", "घर", "मैले", "गर्नुहुन्छ"):
            self.assertTrue(LEXICON.is_known(word), word)
        self.assertFalse(LEXICON.is_known("घरफगजकख"))
        self.assertTrue(LEXICON.is_english("office"))

    def test_vocabulary_cap(self):
        tracker = VocabularyTracker(5.0, floor=2)
        for _ in range(2):
            self.assertIsNone(tracker.blocking_word({"पहाड"}))
            tracker.add({"पहाड"})
        self.assertEqual(tracker.blocking_word({"पहाड", "खोला"}), "पहाड")
        self.assertIsNone(tracker.blocking_word({"खोला"}))
        self.assertEqual(VocabularyTracker.content_words("मैले पहाडमा पहाड देखेँ।") & {"पहाड"}, {"पहाड"})


class RomanizerTest(unittest.TestCase):
    TEXT = "मैले आज office मा छिमेकीलाई भेटेँ, https://example.com/a?b=1 र ram@example.com हेर।"

    def test_several_real_habits(self):
        rng = random.Random(3)
        seen = {romanizer.romanize_sentence("उनीहरूले छिटो भात खाए र शहर फर्के।", p, rng) for p in romanizer.PERSONAS}
        self.assertGreaterEqual(len(seen), 6, seen)
        everything = " ".join(seen)
        self.assertRegex(everything, r"\bch?hito|xito")
        for text in seen:
            self.assertGreater(validator.align(text, "उनीहरूले छिटो भात खाए र शहर फर्के।").score, 0.8, text)

    def test_latin_stays_as_it_is(self):
        rng = random.Random(4)
        for persona in romanizer.PERSONAS:
            roman = romanizer.romanize_sentence(self.TEXT, persona, rng)
            for kept in ("office", "https://example.com/a?b=1", "ram@example.com"):
                self.assertIn(kept, roman, persona.name)
            self.assertNotRegex(roman, r"[\u0900-\u097f]")

    def test_typos_are_labelled_and_spare_protected_words(self):
        rng = random.Random(5)
        protected = frozenset({"office"})
        roman = "maile aaja office ma chhimekilai bhete"
        typos = habits = 0
        for _ in range(60):
            for v in romanizer.variants("मैले आज office मा छिमेकीलाई भेटेँ", roman, protected, rng, count=3, with_typo=True):
                self.assertIs(type(v.isIntentionalTypo), bool)
                self.assertIn("office", v.roman)
                self.assertNotEqual(v.roman, roman)
                typos += v.isIntentionalTypo
                habits += not v.isIntentionalTypo
                if not v.isIntentionalTypo:
                    self.assertEqual(validator.align(v.roman, "मैले आज office मा छिमेकीलाई भेटेँ").kind, "aligned", v.roman)
        self.assertGreater(typos, 20)
        self.assertGreater(habits, 60)


class ProviderTest(Temporary):
    def test_every_category_is_natural_enough_to_pass(self):
        provider, tracker, rng = providers.LexiconGuidedProvider(LEXICON), VocabularyTracker(), random.Random(6)
        checker = validator.Validator(LEXICON)
        directions, with_variants = set(), 0
        for category in schema.CATEGORIES:
            for _ in range(4):
                record = provider.generate_one(category, rng, tracker)
                self.assertEqual((record.check(), record.category), ([], category))
                checker.validate(record)
                self.assertNotIn(record.verification_status, ("REJECTED", "QUARANTINED"), record.to_json())
                with_variants += bool(record.alternative_roman_variants)
                directions.add(record.provenance["direction"])
        self.assertGreater(with_variants, 0.9 * 4 * len(schema.CATEGORIES))  # "ma?" has only one spelling
        for _ in range(60):
            directions.add(provider.generate_one("messenger_chat", rng, tracker).provenance["direction"])
        self.assertEqual(directions, {"roman_first", "unicode_first"})

    def test_verb_forms(self):
        for stem in nepali_content.all_verb_stems():
            self.assertIsInstance(nepali_content.verb(stem), nepali_content.Verb)

    def test_paid_endpoints_are_refused(self):
        for url in ("https://api.example.com/v1", "http://192.168.1.20:8000/v1"):
            with mock.patch("providers.socket.getaddrinfo", return_value=[(2, 1, 6, "", ("93.184.216.34" if "example" in url else "192.168.1.20", 0))]):
                with self.assertRaises(providers.PaidApiRefused):
                    providers.OpenAICompatProvider(url, "m")
                providers.OpenAICompatProvider(url, "m", allow_paid_api=True)
        with mock.patch("providers.socket.getaddrinfo", return_value=[(2, 1, 6, "", ("127.0.0.1", 0)), (2, 1, 6, "", ("93.184.216.34", 0))]):
            with self.assertRaises(providers.PaidApiRefused):
                providers.OpenAICompatProvider("http://localhost.example/v1", "m")
        with mock.patch("providers.socket.getaddrinfo", return_value=[(2, 1, 6, "", ("93.184.216.34", 0))]):
            with self.assertRaises(providers.PaidApiRefused):
                providers.OllamaProvider("m", "http://ollama.example.com")
            code, _, err = run("generate", "--workdir", self.tmp / "w", "--provider", "openai_compat", "--openai-url", "https://api.example.com/v1", "--model", "m", "--skip-final-heldout", data=make_data(self.tmp / "d"))
        self.assertEqual(code, 1)
        self.assertIn("--allow-paid-api", err)

    def test_model_answers(self):
        good = {"roman_text": "ma ghar janchu", "unicode_text": "म घर जान्छु।", "category": "everyday_conversation", "verification_status": "HUMAN_VERIFIED", "confidence_score": 1,
                "alternative_roman_variants": [{"roman": "ma ghar janxu", "isIntentionalTypo": False}, {"roman": "ma ghr janchu"}]}
        record = providers.record_from_answer(good, method="ollama", model="m", license_id="CC0-1.0")
        self.assertEqual(record.verification_status, "SYNTHETIC_RAW")
        self.assertEqual([v.roman for v in record.alternative_roman_variants], ["ma ghar janxu"])  # unlabelled: dropped
        cut = "```json\n" + json.dumps({"items": [good, good]})[:-60]
        self.assertEqual(len(providers.parse_json_answer(cut)["items"]), 1)
        with self.assertRaises(providers.ProviderError):
            providers.parse_json_answer("Sorry, I cannot do that.")
        for broken in ("text", {"roman_text": "x"}, {**good, "category": "nonsense"}):
            with self.assertRaises(ValueError):
                providers.record_from_answer(broken, method="ollama", model="m", license_id="CC0-1.0")


class ValidatorTest(unittest.TestCase):
    def test_good_pairs_align(self):
        for roman, text in (
            ("malai aja office jana man xaina", "मलाई आज office जान मन छैन।"),
            ("tmi k gardai xau", "तिमी के गर्दै छौ?"),
            ("usko ghar ma 3 jana paahuna aayeka chan", "उसको घरमा ३ जना पाहुना आएका छन्।"),
            ("uniharule bhane ki pani parcha", "उनीहरूले भने कि पानी पर्छ।"),
            ("gyan ko kura suna", "ज्ञानको कुरा सुन।"),
            ("sir le bhannubhayo", "सरले भन्नुभयो।"),
            ("sirle bhannubhayo", "सरले भन्नुभयो।"),
            ("5 min pachi aauchu", "५ मिनेटपछि आउँछु।"),
        ):
            result = validator.align(roman, text)
            self.assertEqual(result.kind, "aligned", (roman, result))

    def test_missing_added_and_changed_words(self):
        full = "मैले हिजो बजारबाट तरकारी किनेँ।"
        self.assertEqual(validator.align("maile hijo bajarbata tarkari kine", full).kind, "aligned")
        self.assertEqual(validator.align("maile hijo bajarbata rato tarkari kine", full).missing, ["rato"])
        self.assertEqual(validator.align("maile bajarbata tarkari kine", full).added, ["हिजो"])
        self.assertLess(validator.word_match("sir", "सरले"), 0.7)  # -ले was not typed
        self.assertLess(validator.word_match("min", "मिनेटपछि"), 0.7)
        record = judged("maile hijo bajarbata tarkari kine", "मैले हिजो बजारबाट फलफूल किनेँ।")
        self.assertIn("substituted_word", record.quality_flags)
        self.assertEqual(record.verification_status, "PENDING_HUMAN_VERIFICATION")
        self.assertIn("missing_word", judged("ma 5 baje aauchu hai", "म आउँछु है।").quality_flags)

    def test_translation_is_rejected(self):
        for roman, text in (("i am going to the market today", "म आज बजार जाँदै छु।"), ("mero sathi pokhara bata aayo", "मित्र हिजो काठमाडौँतिर गएका थिए।")):
            record = judged(roman, text)
            self.assertIn("translation_or_paraphrase_drift", record.quality_flags)
            self.assertEqual(record.verification_status, "REJECTED")

    def test_numbers_have_to_agree(self):
        self.assertIn("substituted_word", judged("mero 5 wata kitab xa", "मेरो ७ वटा किताब छ।").quality_flags)
        self.assertEqual(validator.align("mero 5 wata kitab xa", "मेरो ५ वटा किताब छ।").kind, "aligned")

    def test_english_and_links_are_preserved(self):
        good = judged("yo link https://example.com/a hera ani meeting join gara", "यो link https://example.com/a हेर अनि meeting join गर।")
        self.assertFalse(set(good.quality_flags) & validator.DOUBT_FLAGS, good.quality_flags)
        spans = [LanguageSpan("meeting")]
        turned = judged("aaja meeting cha", "आज मिटिङ छ।", language_spans=spans)
        self.assertIn("english_converted_to_devanagari", turned.quality_flags)
        self.assertEqual(judged("yo https://example.com/a hera", "यो https://example.com/b हेर।").verification_status, "REJECTED")

    def test_untransliterated_nepali(self):
        for text in ("मेरो ghar टाढा छ।", "म aaja जान्छु।"):
            record = judged("mero ghar tadha cha" if "ghar" in text else "ma aaja janchu", text)
            self.assertIn("untransliterated_nepali", record.quality_flags)
            self.assertEqual(record.verification_status, "PENDING_HUMAN_VERIFICATION")

    def test_moderation_terms_equal_the_migration(self):
        sql = (MIGRATIONS / "011_voice_moderation_validation.sql")
        sql = sql if sql.exists() else next(MIGRATIONS.glob("011_*.sql"))
        rows = re.findall(r"\(\s*'[^']*',\s*'([^']*)',\s*'(ne_deva|ne_roman|hi|en)',\s*'(\w+)',\s*'(quarantine|flag)',\s*'(\w+)'", sql.read_text())
        self.assertEqual(sorted(rows), sorted(validator.MODERATION_TERMS))

    def test_profanity_is_quarantined(self):
        for roman, text in (
            ("ta muji hos", "तँ मुजी होस्।"), ("ta m u j i hos", "तँ होस्।"), ("ta mujiii hos", "तँ होस्।"), ("ta muj1 hos", "तँ होस्।"),
            ("what the f*ck ho", "what the ho के हो।"), ("tu chutiya hai", "तु हो।"), ("kill yourself bhanyo", "भन्यो।"), ("tyo b1tch ho", "त्यो हो।"),
        ):
            self.assertTrue([h for h in validator.moderation_hits(roman) if h[1] == "quarantine"], roman)
        record = judged("ta muji hos", "तँ मुजी होस्।")
        self.assertEqual((record.verification_status, record.moderation_flagged, record.priority_score), ("QUARANTINED", True, 0.0))
        for clean in ("mero budget 100 rupaiya ho", "yo class ramro cha", "keyboard ma type gara", "computer ko kura", "रान्डम कुरा"):
            self.assertEqual(validator.moderation_hits(clean), [], clean)
        soft = judged("tyo khate keta ho", "त्यो खाते केटा हो।")
        self.assertEqual((soft.verification_status, soft.moderation_flagged), ("PENDING_HUMAN_VERIFICATION", True))

    def test_personal_data_is_quarantined(self):
        for text in ("मेरो नम्बर ९८४१२३४५६७ हो।", "मेरो नम्बर 9841234567 हो।", "मलाई ram.thapa@gmail.com मा लेख।", "कार्ड 4111 1111 1111 1111 हो।", "मेरो घर नम्बर ४५ हो।"):
            self.assertTrue(validator.pii_kinds(text), text)
        self.assertEqual(judged("mero number 9841234567 ho", "मेरो number 9841234567 हो।").verification_status, "QUARANTINED")
        for text in ("https://example.com/12 हेर।", "support@example.com मा लेख।", "२०८१ सालमा १२५० जना आए।"):
            self.assertEqual(validator.pii_kinds(text), [], text)

    def test_artifacts_are_rejected(self):
        for text in ("यो <place> मा छ।", "```json यो छ।", "यो यो यो यो छ।", "यो {word} हो।"):
            self.assertEqual(judged("yo ho", text).verification_status, "REJECTED", text)

    def test_spelling_and_punctuation(self):
        self.assertIn("full_stop_instead_of_purnabiram", judged("ma janchu", "म जान्छु.").quality_flags)
        self.assertIn("missing_final_punctuation", judged("ma janchu", "म जान्छु").quality_flags)
        self.assertIn("word_not_in_lexicon", judged("ma gharakakapha janchu", "म घरककफ जान्छु।").quality_flags)

    def test_scores_status_and_second_opinion(self):
        args = ("maile hijo bajarbata tarkari kine", "मैले हिजो बजारबाट तरकारी किनेँ।")
        plain = judged(*args)
        self.assertLessEqual(plain.confidence_score, validator.RULES_ONLY_CEILING)
        self.assertIsNone(plain.validator_agreement)
        yes = {"model": "model-b", "correct": True, "natural": True, "score": 1.0, "alternatives": []}
        agreed = judged(*args, verdicts=[yes])
        self.assertGreater(agreed.confidence_score, plain.confidence_score)
        self.assertEqual((agreed.validator_agreement, agreed.verification_status), (1.0, "SYNTHETIC_HIGH_CONFIDENCE"))
        no = judged(*args, verdicts=[yes, {**yes, "model": "model-c", "correct": False}])
        self.assertEqual((no.verification_status, no.validator_agreement), ("PENDING_HUMAN_VERIFICATION", 0.5))
        self.assertGreater(no.priority_score, plain.priority_score)
        self.assertIsNone(judged(*args, verdicts=[{**yes, "model": "model-a"}]).validator_agreement)  # its own work

    def test_akshar_changes_priority_only(self):
        args = ("maile hijo bajarbata tarkari kine", "मैले हिजो बजारबाट तरकारी किनेँ।")
        answer = {"akshar_engine_output": "क", "akshar_engine_version": "v", "akshar_disagrees": True, "akshar_cer": 0.9}
        plain, other = judged(*args), judged(*args, diagnostic=answer)
        self.assertEqual((plain.confidence_score, plain.verification_status, plain.unicode_text), (other.confidence_score, other.verification_status, other.unicode_text))
        self.assertGreater(other.priority_score, plain.priority_score)

    def test_audit_sample_is_stable_and_about_five_percent(self):
        checker = validator.Validator(LEXICON)
        picked = [i for i in range(20_000) if checker.is_audit_sample(f"id-{i}")]
        self.assertAlmostEqual(len(picked) / 20_000, 0.05, delta=0.01)
        self.assertEqual(picked, [i for i in range(20_000) if checker.is_audit_sample(f"id-{i}")])

    def test_near_duplicate_index_finds_small_changes(self):
        a, b = "मैले हिजो बजारबाट ताजा तरकारी किनेर ल्याएँ।", "मैले हिजो बजारबाट ताजा तरकारी किनेर ल्याएको।"
        self.assertGreaterEqual(validator.jaccard(validator.char_grams(a), validator.char_grams(b)), 0.7)
        self.assertTrue(set(validator.lsh_bands(validator.char_grams(a))) & set(validator.lsh_bands(validator.char_grams(b))))
        self.assertLess(validator.jaccard(validator.char_grams(a), validator.char_grams("भोलि विद्यालय बिदा हुन्छ।")), 0.2)

    def test_repetition_audit(self):
        audit = validator.RepetitionAudit()
        for i in range(10):
            audit.add(pair(f"ma aaja pani ghar {i}", f"म आज पनि घर जान्छु {i}।", provenance={"template_id": "t"}))
        summary = audit.summary()
        self.assertEqual(summary["largest_template_share"], 1.0)
        self.assertTrue(summary["repeated_phrases"])


class AksharBridgeTest(unittest.TestCase):
    def test_real_engine(self):
        rows = [
            {"id": "a", "roman_text": "mero naam ram ho", "unicode_text": "मेरो नाम राम हो।"},
            {"id": "b", "roman_text": "maile aaja office ma meeting attend gare", "unicode_text": "मैले आज office मा meeting attend गरे।"},
            {"id": "c", "roman_text": "https://example.com/a hera", "unicode_text": "यो बिलकुलै अर्को वाक्य हो।"},
            {"id": "d", "roman_text": "mero naam ram ho", "unicode_text": "अर्कै कुरा।", "alternative_unicode_targets": ["मेरो नाम राम हो"]},
        ]
        answers = validator.run_akshar_diagnostic(rows)
        manifest = json.loads((schema.REPO_ROOT / "website/src/lib/engine/generated/akshar-core.manifest.json").read_text())
        self.assertEqual(set(answers), {"a", "b", "c", "d"})
        self.assertEqual((answers["a"]["akshar_disagrees"], answers["a"]["akshar_cer"]), (False, 0))
        self.assertTrue(answers["a"]["akshar_engine_version"])
        self.assertIn("nepali", manifest["dictionaries"])
        for word in ("office", "meeting", "attend"):
            self.assertIn(word, answers["b"]["akshar_engine_output"])
        self.assertIn("https://example.com/a", answers["c"]["akshar_engine_output"])
        self.assertTrue(answers["c"]["akshar_disagrees"])
        self.assertGreater(answers["c"]["akshar_cer"], 0.3)
        self.assertFalse(answers["d"]["akshar_disagrees"])

    def test_failure_is_reported(self):
        with mock.patch("validator.shutil.which", return_value=None):
            with self.assertRaises(validator.DiagnosticUnavailable):
                validator.run_akshar_diagnostic([{"id": "a"}])


class StoreTest(Temporary):
    def admission(self, store, index=None, **options):
        values = dict(max_vocab_share_pct=5.0, template_cap=50, max_group_size=4, phase="phase1_10k")
        return Admission(store, index or exclusions.ExclusionIndex(), **{**values, **options})

    def test_grouping_and_caps(self):
        with Store(self.tmp) as store:
            door = self.admission(store)
            first = pair("maile hijo bajarbata taja tarkari kinera lyaye", "मैले हिजो बजारबाट ताजा तरकारी किनेर ल्याएँ।")
            near = pair("maile hijo bajarbata taja tarkari kinera lyayeko", "मैले हिजो बजारबाट ताजा तरकारी किनेर ल्याएको।")
            other_roman = pair("mailey hijo bazar bata taja tarkari kinera lyae", first.unicode_text)
            ambiguous = pair(first.roman_text, "मैले हिजो बजारबाट ताजा तरकारी किनेर ल्याए।")
            far = pair("bholi vidyalaya bida huncha", "भोलि विद्यालय बिदा हुन्छ।")
            with store.transaction():
                self.assertEqual([door.offer(r) for r in (first, near, other_roman, ambiguous, far)], ["accepted"] * 5)
                self.assertEqual(door.offer(pair(first.roman_text.upper(), first.unicode_text)), "duplicate_exact")
                self.assertEqual(door.offer(pair("maile hijo bajarbata taja tarkari kinera lyaera", "मैले हिजो बजारबाट ताजा तरकारी किनेर ल्याएर।")), "duplicate_near")
            groups = [g for (g,) in store.db.execute("SELECT group_id FROM records ORDER BY seq")]
            self.assertEqual(len(set(groups[:4])), 1)
            self.assertNotEqual(groups[0], groups[4])
            tight = self.admission(store, template_cap=1)
            with store.transaction():
                texts = (("nadi kinarma chara karayo", "नदी किनारमा चरा करायो।"), ("dai sahar pugera bas chadhe", "दाइ सहर पुगेर बस चढे।"))
                results = [tight.offer(pair(r, u, provenance={"template_id": "t1"})) for r, u in texts]
            self.assertEqual(results, ["accepted", "refused_template_cap"])

    def test_held_out_text_never_reaches_the_disk(self):
        index = exclusions.load_exclusions(akshar_data=make_data(self.tmp / "data"))
        with Store(self.tmp / "w") as store:
            with store.transaction():
                door = self.admission(store, index)
                self.assertTrue(door.offer(pair(HELD_ROMAN, HELD_UNICODE)).startswith("blocked_eval"))
                hidden = pair("aru kei lekheko", "अरू केही लेखेको।", alternative_roman_variants=[RomanVariant(HELD_ROMAN, "x", False)])
                self.assertTrue(door.offer(hidden).startswith("blocked_eval"))
            self.assertEqual(store.total(), 0)
            dump = "\n".join(store.db.iterdump())
        self.assertNotIn(HELD_ROMAN, dump)
        self.assertNotIn(HELD_UNICODE, dump)

    def test_splits_are_final_and_never_leak(self):
        with Store(self.tmp) as store:
            provider, rng = providers.LexiconGuidedProvider(LEXICON), random.Random(1)

            def fill(count):
                with store.transaction():
                    door = self.admission(store, template_cap=4)
                    got = 0
                    while got < count:
                        got += door.offer(provider.generate_one(rng.choice(schema.CATEGORIES), rng, door.tracker)) == "accepted"
                    store.db.execute("UPDATE records SET status = 'SYNTHETIC_VALIDATED', validated = 1")

            fill(150)
            first = exporting.assign_splits(store, validation_pct=20, evaluation_pct=20)
            self.assertEqual(set(first["leaks"].values()), {0})
            self.assertEqual(set(first["rows_by_split"]), {"train", "validation", "evaluation"})
            before = dict(store.db.execute("SELECT id, split || group_id FROM records"))
            fill(100)
            second = exporting.assign_splits(store, validation_pct=20, evaluation_pct=20)
            self.assertEqual(set(second["leaks"].values()), {0})
            after = dict(store.db.execute("SELECT id, split || group_id FROM records"))
            self.assertEqual({i: after[i] for i in before}, before)
            for sql in ("UPDATE group_splits SET split = 'train'", "DELETE FROM group_splits"):
                with self.assertRaises(sqlite3.DatabaseError):
                    store.db.execute(sql)

    def test_one_writer(self):
        with Store(self.tmp):
            with self.assertRaises(StoreBusy):
                Store(self.tmp)


def contents(workdir):
    """What a run decided, without the times."""
    db = sqlite3.connect(workdir / "state.sqlite")
    rows = db.execute("SELECT seq, id, group_id, category, template, json FROM records ORDER BY seq").fetchall()
    stats = db.execute("SELECT key, value FROM stats WHERE key NOT LIKE '%seconds' ORDER BY key").fetchall()
    db.close()
    return [(*r[:-1], {k: v for k, v in json.loads(r[-1]).items() if not k.endswith("_at")}) for r in rows], stats


class CommandLineTest(Temporary):
    @classmethod
    def setUpClass(cls):
        folder = tempfile.TemporaryDirectory(prefix="akshar-translit-run-")
        cls.addClassCleanup(folder.cleanup)
        cls.root = Path(folder.name)
        cls.data = make_data(cls.root / "data")
        cls.work = cls.root / "work"
        steps = (
            ("generate", "--workdir", cls.work, "--target", 260),
            ("validate", "--workdir", cls.work, "--workers", 2),
            ("dedup-split", "--workdir", cls.work, "--validation-pct", 15, "--evaluation-pct", 15),
            ("export", "--workdir", cls.work, "--version", "v1"),
            ("report", "--workdir", cls.work),
        )
        cls.results = {}
        for step in steps:
            code, result, err = run(*step, data=cls.data)
            if code:
                raise AssertionError(f"{step[0]}: {err}")
            cls.results[step[0]] = result
        cls.export = Path(cls.results["export"]["folder"])

    def test_interrupted_run_equals_uninterrupted_run(self):
        # Two processes with different hash seeds: nothing may depend on the order of a set.
        script = [sys.executable, "-B", str(TOOL / "pipeline.py"), "generate", "--target", "500", "--workdir"]
        env = {**os.environ, "AKSHAR_DATA": str(self.data)}
        whole = subprocess.Popen([*script, str(self.tmp / "whole")], env={**env, "PYTHONHASHSEED": "1"}, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        subprocess.run([*script, str(self.tmp / "parts"), "--max-chunks", "1"], env={**env, "PYTHONHASHSEED": "2"}, check=True, capture_output=True)
        # The next chunk dies in the middle: its transaction must leave no trace.
        offers = 0
        real = Admission.offer

        def failing(door, record):
            nonlocal offers
            offers += 1
            if offers > 50:
                raise KeyboardInterrupt
            return real(door, record)

        with mock.patch.object(Admission, "offer", failing):
            code, _, err = run("generate", "--target", 500, "--workdir", self.tmp / "parts", data=self.data)
        self.assertEqual(code, 130, err)
        self.assertEqual(len(contents(self.tmp / "parts")[0]), 200)
        code, result, err = run("generate", "--target", 500, "--workdir", self.tmp / "parts", data=self.data)
        self.assertEqual((code, result["rows"]), (0, 500), err)
        self.assertEqual(whole.wait(), 0)
        self.assertEqual(contents(self.tmp / "parts"), contents(self.tmp / "whole"))
        code, _, err = run("generate", "--target", 500, "--seed", 1, "--workdir", self.tmp / "parts", data=self.data)
        self.assertEqual(code, 1)
        self.assertIn("seed", err)

    def test_statuses(self):
        self.assertEqual(sum(self.results["validate"]["statuses"].values()), 260)
        self.assertFalse(set(self.results["validate"]["statuses"]) & schema.HUMAN_STATUSES)
        with Store(self.work, write=False) as store:
            for _, record in store.records():
                self.assertEqual(record.check(), [])
                self.assertIsNotNone(record.akshar_engine_output)

    def test_export_formats(self):
        manifest = json.loads((self.export / "manifest.json").read_text())
        names = {f"{b}.{e}" for b in schema.EXPORT_BUCKETS for e in ("jsonl", "tsv")} | {"metadata.jsonl", "README.md"}
        self.assertEqual(set(manifest["files"]), names)
        self.assertEqual({p.name for p in self.export.iterdir()}, names | {"manifest.json"})
        for name, info in manifest["files"].items():
            self.assertEqual(hashlib.sha256((self.export / name).read_bytes()).hexdigest(), info["sha256"], name)
        self.assertTrue(manifest["leakage"]["claimed_leak_free"])
        groups, texts, total = {}, {}, 0
        for bucket in schema.EXPORT_BUCKETS:
            lines = (self.export / f"{bucket}.jsonl").read_text().splitlines()
            tsv = (self.export / f"{bucket}.tsv").read_text().splitlines()
            self.assertEqual(len(tsv), len(lines) + 1)
            self.assertEqual({len(row.split("\t")) for row in tsv}, {len(exporting._TSV_COLUMNS)})
            self.assertEqual(manifest["buckets"][bucket], {"rows": len(lines), "human_verified_rows": 0})
            total += len(lines)
            for line in lines:
                record = SentenceRecord.from_dict(json.loads(line))
                split = record.dataset_split
                self.assertEqual(bucket if bucket in ("validation", "evaluation") else "train", split)
                self.assertEqual(groups.setdefault(record.sentence_group_id, split), split)
                for text in [record.unicode_text, record.roman_normalized, *(v.roman.lower() for v in record.alternative_roman_variants if not v.isIntentionalTypo)]:
                    self.assertEqual(texts.setdefault(text, split), split)
        self.assertEqual(total, manifest["rows"])
        self.assertGreater(total, 200)
        self.assertEqual(manifest["buckets"]["human_verified"]["rows"] + manifest["buckets"]["human_corrected"]["rows"], 0)
        for line in (self.export / "metadata.jsonl").read_text().splitlines():
            self.assertFalse(json.loads(line)["human_verified"])
        self.assertIn("No person has verified them", (self.export / "README.md").read_text())

    def test_export_refusals(self):
        code, _, err = run("export", "--workdir", self.work, "--version", "v1", data=self.data)
        self.assertEqual(code, 1)
        self.assertIn("not empty", err)
        code, _, err = run("export", "--workdir", self.work, "--version", "v2", "--skip-final-heldout", data=self.data)
        self.assertEqual(code, 1)
        self.assertIn("leak-free", err)
        code, result, _ = run("export", "--workdir", self.work, "--version", "v3", "--formats", "tsv", "--skip-final-heldout", "--allow-incomplete-exclusions", data=self.data)
        self.assertEqual((code, result["leakage"]["claimed_leak_free"]), (0, False))

    def test_blocklist_growing_later(self):
        line = (self.export / "synthetic_validated.jsonl").read_text().splitlines()[0]
        text = json.loads(line)["roman_text"]
        custom = self.tmp / "new.txt"
        custom.write_text(text + "\n")
        code, result, _ = run("export", "--workdir", self.work, "--version", "later", "--exclude", custom, "--out", self.tmp / "out", data=self.data)
        self.assertEqual(code, 0)
        self.assertGreaterEqual(result["excluded"]["blocked_eval"], 1)
        self.assertNotIn(json.dumps(text), (self.tmp / "out/synthetic_validated.jsonl").read_text())

    def test_reviewed_rows(self):
        rows = [json.loads(line) for line in (self.export / "synthetic_validated.jsonl").read_text().splitlines()[:3]]
        reviewed = []
        for n, row in enumerate(rows):
            reviewed.append({
                "id": f"00000000-0000-4000-8000-00000000000{n}", "sentenceGroupId": row["sentence_group_id"], "split": "train" if n < 2 else "validation",
                "romanText": row["roman_text"], "unicodeText": row["unicode_text"] if n != 1 else "मानिसले सच्याएको वाक्य हो यो।", "category": row["category"],
                "verificationStatus": "HUMAN_CORRECTED" if n == 1 else "HUMAN_VERIFIED", "humanVerified": True, "humanCorrected": n == 1, "license": "CC0-1.0",
            })
        reviewed.append({**reviewed[0], "id": "x", "humanVerified": False, "verificationStatus": "SYNTHETIC_VALIDATED"})
        path = self.tmp / "reviewed.jsonl"
        path.write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in reviewed))
        code, result, err = run("export", "--workdir", self.work, "--version", "r", "--out", self.tmp / "out", "--reviewed", path, data=self.data)
        self.assertEqual(code, 0, err)
        self.assertEqual((result["buckets"]["human_verified"]["rows"], result["buckets"]["human_corrected"]["rows"]), (1, 1))
        self.assertEqual((result["excluded"]["reviewed_split_conflict"], result["excluded"]["replaced_by_review"]), (1, 2))
        code, result, _ = run("report", "--workdir", self.work, "--reviewed", path, "--out", self.tmp / "rep", data=self.data)
        self.assertAlmostEqual(result["metrics"]["9_human_verification_agreement"], 0.6667)

    def test_report(self):
        report = json.loads(Path(self.results["report"]["json"]).read_text())
        self.assertEqual([k[0] for k in report["metrics"]], list("123456789"))
        for key in ("1_linguistic_accuracy", "2_romanization_naturalness", "9_human_verification_agreement"):
            self.assertIsNone(report["metrics"][key]["value"])
            self.assertTrue(report["metrics"][key]["why_null"])
        self.assertEqual(report["metrics"]["7_generation_cost"]["value"], 0)
        self.assertEqual(report["metrics"]["5_vocabulary_diversity"]["categories_covered"], 23)
        self.assertGreater(report["akshar_diagnostic"]["rows"], 200)
        text = Path(self.results["report"]["markdown"]).read_text()
        for n in range(1, 10):
            self.assertRegex(text, rf"\| {n} ")

    def test_phases_need_an_approved_pilot(self):
        code, _, err = run("generate", "--phase", "phase2_100k", "--workdir", self.tmp, data=self.data)
        self.assertEqual(code, 1)
        self.assertIn("--pilot-approved", err)

    def test_shards(self):
        work = self.tmp / "agents"
        code, result, err = run("export-shards", "--kind", "generation", "--count", 30, "--pairs-per-task", 10, "--tasks-per-shard", 2, "--workdir", work, data=self.data)
        self.assertEqual((code, len(result["shards"])), (0, 2), err)
        task = json.loads(Path(result["shards"][0]).read_text().splitlines()[0])
        self.assertIn(task["category"], schema.CATEGORIES)
        done = Path(result["shards"][0].replace(".prompt.", ".completed."))
        base = {"category": "everyday_conversation", "task_id": task["task_id"]}
        done.write_text("\n".join(json.dumps(x, ensure_ascii=False) for x in (
            {"type": "meta", "model": "writer"},
            {**base, "roman_text": "bholi vidyalaya bida huncha", "unicode_text": "भोलि विद्यालय बिदा हुन्छ।"},
            {**base, "roman_text": HELD_ROMAN, "unicode_text": HELD_UNICODE},
            {**base, "roman_text": "no target"},
        )) + "\n{broken\n")
        code, result, err = run("ingest-shards", "--kind", "generation", "--workdir", work, data=self.data)
        self.assertEqual(code, 0, err)
        tally = result["files"][done.name]
        self.assertEqual((tally["model"], tally["accepted"], tally["blocked_eval_exact_roman"], tally["unreadable"]), ("writer", 1, 1, 2))
        code, result, _ = run("ingest-shards", "--kind", "generation", "--workdir", work, data=self.data)
        self.assertEqual(result["files"][done.name]["duplicate_exact"], 1)  # harmless to repeat
        run("validate", "--workdir", work, "--workers", 1, "--no-diagnostic", data=self.data)
        code, result, err = run("export-shards", "--kind", "validation", "--workdir", work, data=self.data)
        self.assertEqual(code, 0, err)
        shard = Path(result["shards"][0])
        item = json.loads(shard.read_text())
        self.assertEqual(set(item), {"type", "id", "roman_text", "unicode_text"})  # judges see no scores
        answer = shard.with_name(shard.name.replace(".prompt.", ".completed."))
        for model, expected in (("writer", "refused_own_work"), ("judge", "accepted")):
            answer.write_text(json.dumps({"type": "meta", "model": model}) + "\n" + json.dumps({"id": item["id"], "correct": True, "natural": True, "score": 1}) + "\n")
            code, result, err = run("ingest-shards", "--kind", "validation", "--workdir", work, data=self.data)
            self.assertEqual(result["files"][answer.name][expected], 1, err)
        run("validate", "--workdir", work, "--workers", 1, "--no-diagnostic", data=self.data)
        with Store(work, write=False) as store:
            record = next(store.records())[1]
        self.assertEqual((record.generation_model, record.validation_model, record.validator_agreement), ("writer", "judge", 1.0))

    def test_hardware_check(self):
        code, result, _ = run("hardware-check", "--workdir", self.tmp, "--ollama-url", "http://127.0.0.1:9")
        self.assertEqual(code, 0)
        self.assertGreater(result["memory_total_gib"], 0)
        self.assertFalse(result["ollama"]["reachable"])
        self.assertEqual(result["recommendation"]["local_model_pairs_per_hour"]["basis"], "estimate")


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        self.server.seen.append((self.path, dict(self.headers), body))
        status, answer = self.server.answer(self.path, body)
        data = json.dumps(answer, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


class HttpTest(Temporary):
    def serve(self, answer):
        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        server.seen, server.answer = [], answer
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server, f"http://127.0.0.1:{server.server_port}"

    def test_ollama_generation_retry_and_recovery(self):
        pairs = [("bholi vidyalaya bida huncha", "भोलि विद्यालय बिदा हुन्छ।"), ("nadi kinarma chara karayo", "नदी किनारमा चरा करायो।"), ("dai sahar pugera bas chadhe", "दाइ सहर पुगेर बस चढे।")]
        calls = []

        def answer(path, body):
            calls.append(path)
            if len(calls) == 1:
                return 500, {}
            if len(calls) == 2:
                return 200, {"message": {"content": "no json"}, "eval_count": 5, "prompt_eval_count": 7}
            items = [{"roman_text": r, "unicode_text": u} for r, u in pairs]
            return 200, {"message": {"content": json.dumps({"items": items}, ensure_ascii=False)}, "eval_count": 50, "prompt_eval_count": 70}

        server, url = self.serve(answer)
        data = make_data(self.tmp / "data")
        with mock.patch("providers.time.sleep"):
            code, result, err = run("generate", "--provider", "ollama", "--model", "tiny", "--ollama-url", url, "--target", 3, "--workdir", self.tmp / "w", data=data)
        self.assertEqual((code, result["rows"], result["stopped"]), (0, 3, "target_reached"), err)
        counters = result["counters"]
        self.assertEqual((counters["requests"], counters["failed_requests"], counters["unusable_answers"], counters["completion_tokens"], counters["prompt_tokens"]), (3, 1, 1, 55, 77))
        self.assertEqual(server.seen[0][0], "/api/chat")
        self.assertEqual(server.seen[0][2]["format"], "json")

    def test_model_that_never_answers_stops_the_run(self):
        _, url = self.serve(lambda path, body: (200, {"message": {"content": "sorry"}}))
        code, result, _ = run("generate", "--provider", "ollama", "--model", "tiny", "--ollama-url", url, "--target", 3, "--workdir", self.tmp / "w", "--skip-final-heldout", data=make_data(self.tmp / "data"))
        self.assertEqual((code, result["stopped"], result["rows"]), (0, "model_failing", 0))

    def test_no_model_judges_itself(self):
        _, url = self.serve(lambda path, body: (200, {}))
        with self.assertRaises(providers.ProviderError):
            providers.OllamaProvider("model-a", url).validate([pair("ma janchu", "म जान्छु।")])

    def test_import(self):
        work, data = self.tmp / "w", make_data(self.tmp / "data")
        run("generate", "--workdir", work, "--target", 40, data=data)
        run("validate", "--workdir", work, "--workers", 1, "--no-diagnostic", data=data)
        run("dedup-split", "--workdir", work, "--validation-pct", 20, "--evaluation-pct", 20, data=data)
        server, url = self.serve(lambda path, body: (201, {"inserted": len(body["items"]), "duplicates": 0, "excluded": 0, "rejected": 0}))
        with Store(work, write=False) as store:
            sendable = sum(n for s, n in store.by("split").items() if s in ("train", "validation"))
            held_back = store.by("split").get("evaluation", 0)
        code, result, err = run("import-db", "--workdir", work, "--api-url", url, data=data)
        self.assertEqual((code, result["executed"], result["rows"], server.seen), (0, False, sendable, []), err)
        code, _, err = run("import-db", "--workdir", work, "--api-url", url, "--execute", data=data, env={"AKSHAR_ADMIN_COOKIE": ""})
        self.assertEqual(code, 1)
        self.assertIn("AKSHAR_ADMIN_COOKIE", err)
        secret = "session=not-a-real-one"
        code, result, err = run("import-db", "--workdir", work, "--api-url", url, "--execute", "--batch-size", 15, data=data, env={"AKSHAR_ADMIN_COOKIE": secret})
        self.assertEqual((code, result["inserted"]), (0, sendable), err)
        self.assertNotIn(secret, err + json.dumps(result))
        self.assertGreater(held_back, 0)
        path, headers, body = server.seen[0]
        self.assertEqual((path, headers["Cookie"], headers["Content-Type"]), ("/api/v1/admin/translit/batches", secret, "application/json"))
        self.assertRegex(body["batchKey"], r"^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")
        self.assertEqual((body["phase"], body["generationMethod"]), ("phase1_10k", "lexicon_guided"))
        go = (schema.REPO_ROOT / "website/api/internal/translit/admin.go")
        if go.exists():
            struct = go.read_text().split("type ingestItem struct")[1].split("\n}")[0]
            self.assertEqual(set(body["items"][0]), set(re.findall(r'json:"(\w+)"', struct)))
        code, result, _ = run("import-db", "--workdir", work, "--api-url", url, "--execute", data=data, env={"AKSHAR_ADMIN_COOKIE": secret})
        self.assertNotIn("rows", result)  # everything was sent before

    def test_database_url_stays_off_the_command_line(self):
        dsn = "postgresql://writer:p%40ss@db.example:5433/akshar?sslmode=require"
        self.assertEqual(exporting.postgres_environment(dsn), {"PGHOST": "db.example", "PGPORT": "5433", "PGUSER": "writer", "PGPASSWORD": "p@ss", "PGDATABASE": "akshar", "PGSSLMODE": "require"})
        with self.assertRaises(exporting.PipelineError):
            exporting.postgres_environment("akshar")
        record = pair("ma janchu", "म जान्छु।")
        record.set_automated_status("SYNTHETIC_VALIDATED")
        done = subprocess.CompletedProcess([], 0, "inserted=1 duplicates=0\n", "")
        with mock.patch("exporting.shutil.which", return_value="/usr/bin/psql"), mock.patch("exporting.subprocess.run", return_value=done) as called:
            answer = exporting.push_postgres({"batchKey": "b", "items": [exporting.import_item(record)]}, [record], dsn)
        self.assertEqual(answer, {"inserted": 1, "duplicates": 0})
        self.assertNotIn("p@ss", str(called.call_args.args) + called.call_args.kwargs["input"])

    def test_cookie_needs_https(self):
        with mock.patch("exporting._host_kind", return_value="public"):
            with self.assertRaises(exporting.PipelineError):
                exporting.push_api("http://site.example", {}, "session=x")


if __name__ == "__main__":
    unittest.main()
