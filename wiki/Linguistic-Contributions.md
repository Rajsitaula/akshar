🌐 **Language:** **English** | [नेपाली](Linguistic-Contributions-ne)

# Linguistic Contributions Guide

You do **not** need to know how to program to make **Akshar (अक्षर)** dramatically better for millions of Nepali speakers. Native Nepali speakers, teachers, writers, editors, linguists, students, and experienced Traditional Bakaman typists are the backbone of Akshar's accuracy.

---

## Why Your Nepali Knowledge Matters

The Nepali lexicon in the source tree (`akshar_ne_v1.akd`) holds <!--lex:entries-->165,474<!--/lex--> entries: <!--lex:from-hunspell-->49,931<!--/lex--> from the Madan Puraskar Pustakalaya (MPP) Hunspell dictionary (its roots and the forms its affix rules make, `LGPL-2.1-only`), <!--lex:from-own-lists-->303<!--/lex--> from the project's own lists (`Apache-2.0`) and <!--lex:from-admitted-->115,240<!--/lex--> words admitted by the project's pipeline on the evidence of open sources; weights and word pairs are computed from aggregate counts of open corpora (zero raw sentences). The Academy-derived word lists (a third-party dump of the *Nepali Brihat Sabdakosh*; no licence was found for the data) are quarantined: no build of this source tree reads them. The released <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> APKs still carry the older lexicon of <!--lex:released-entries-->193,423<!--/lex--> entries that contained them. It ships alongside the 58,000-word English SCOWL lexicon and the 1,575-word starter fallback. Meanwhile, Akshar's community Romanized pairs, conversational sentence pairs, and correction corpora still depend on real native Nepali speakers. **Your everyday chat spellings, regional terms, and natural sentences directly improve real-world Romanized transliteration and next-word prediction.**

---

## Five High-Impact Ways to Contribute (No Coding Required)

### 1. Romanized Nepali ↔ Devanagari Pairs (`romanized_pair`)
Nepali speakers spell Romanized words naturally in multiple ways (`chha` / `cha` / `xa` → `छ`, `hunchha` / `huncha` / `hunxa` → `हुन्छ`, `ramro` / `raamro` → `राम्रो`, `kasto` / `ksto` → `कस्तो`). Contributing everyday words alongside their real-world spelling variants teaches Akshar how people actually chat and write.

### 2. Nepali Vocabulary & Regional Terms (`vocabulary`)
Help expand everyday Nepali words, regional place names across all 7 provinces (e.g., `स्याङ्जा`, `ताप्लेजुङ`, `अर्घाखाँची`, `मुस्ताङ`), cultural/culinary vocabulary (`ढिँडो`, `गुन्द्रुक`, `नेवाः`), and contemporary technical/campus terms - without overwriting valid living usage.

### 3. Natural Nepali & Code-Mixed Sentences (`sentence_pair`)
Original, self-authored everyday Nepali and mixed Nepali–English sentences (e.g., `आज office जान अलि ढिला हुन्छ`) help build contextual next-word prediction and homograph disambiguation (`पनि` vs `पानी`).

### 4. Spelling Corrections & Living Orthographic Variants (`correction_pair`)
- **Genuine typos** (`नमसते → नमस्ते`, `विधालय → विद्यालय`, `राष्टिय → राष्ट्रीय/राष्ट्रिय`) help improve spelling suggestions.
- **Living orthographic variants** (`तपाई` / `तपाईं`, `सन्चै` / `सञ्चै`, `ठिक` / `ठीक`, `काठमाडौँ` / `काठमाडौं`) are explicitly tagged as living variants (`FLAG_VARIANT = 2`, `auto_correct_safe: false`) so Akshar respects how Nepali speakers write rather than aggressively mutating valid spellings.

### 5. Traditional Bakaman & Benchmark Review
- Test the latest Android Alpha APK ([Releases](Releases)) and report Traditional Bakaman key mappings, conjunct rendering (`क्ष`, `त्र`, `ज्ञ`, `ष्ट्र`, `द्वन्द्व`), eyelash-ra (`गर्‍यो`), or Preeti-order `ि` ergonomics via our [Bakaman Layout Issue Template](https://github.com/Rajsitaula/akshar/issues/new?template=bakaman_layout.yml) or [Transliteration Issue Template](https://github.com/Rajsitaula/akshar/issues/new?template=transliteration.yml).
- Help independently review the 215 curated `0.1.0-seed` items in [Akshar Benchmark](Akshar-Benchmark) (`benchmarks/datasets/`) toward our 5,000-example human-verified benchmark target.

---

## How to Submit Today vs. Through Akshar Lab

> [!NOTE]
> **Akshar Lab Hosting Status:** The bilingual [Akshar Lab](Akshar-Lab) web application (`website/`) - with dedicated forms for `/lab/transliteration`, `/lab/dictionary`, `/lab/sentences`, and peer review at `/lab/verify` - is **implemented and passing CI**, but is **not yet deployed on a live public domain** (domain and production hosting await project owner approval).

**How to contribute today:**
1. **GitHub Issues (Easiest - No Tools Required):** Share wordlists, Romanized pairs, spelling corrections, or Bakaman feedback using our [GitHub Issue Templates](https://github.com/Rajsitaula/akshar/issues/new/choose) or [GitHub Discussions](https://github.com/Rajsitaula/akshar/discussions).
2. **Pull Request via `tools/corpus/` CLI:** Import CSV, TSV, JSON, JSONL, or plain-text files cleanly with automatic Unicode NFC normalization, PII checks, and manifest generation (see [Akshar Corpus](Akshar-Corpus) and [`tools/corpus/README.md`](https://github.com/Rajsitaula/akshar/blob/main/tools/corpus/README.md)).
3. **Once Akshar Lab Is Deployed Publicly:** Submit and verify entries directly in the browser with one-click `CC0-1.0` consent and community peer review.

---

## Non-Negotiable Quality, Legal & Privacy Rules

To keep Akshar Corpus 100% legal, privacy-safe, and free for everyone:

1. **Original Authoring & `CC0-1.0` Dedication:** All original linguistic contributions to Akshar Corpus are dedicated to the public domain under **`CC0-1.0`** so they can be shared freely across Akshar and the wider Nepali open-source community.
2. **Never Copy Copyrighted or Proprietary Sources:**
   - **NEVER** copy text from Nepali news portals, books, blogs, social media posts, or government PDFs without an explicit open license (public web pages are **not** freely redistributable).
   - **NEVER** copy, scrape, or transcribe suggestions from Google Gboard or other proprietary keyboards.
   - **NEVER** upload proprietary `.ttf` fonts such as `Preeti.ttf`.
3. **Zero Personal Information (PII):** Never include real emails, phone numbers (`+977`, `98xxxxxxxx`, `९८xxxxxxxx`), citizenship/ID numbers, addresses, bank/card numbers, passwords, or private chat messages. Automated filters reject PII immediately, and human reviewers verify sentence corpora before merging.
4. **Human Verification Gate:** Public submissions always enter `pending` (or a PR review queue). Unverified or AI-generated wordlists are **never** silently merged into `human-verified` datasets or production dictionaries (`<= 500` records require 1 native Nepali reviewer; `> 500` records, sentences, or benchmarks require 2 independent native Nepali reviewers).

---

## Related Wiki Pages & Source Links

- **Wiki:** [नेपाली भाषागत योगदान गाइड](Linguistic-Contributions-ne) · [Akshar Corpus](Akshar-Corpus) · [Akshar Lab](Akshar-Lab) · [Akshar Benchmark](Akshar-Benchmark) · [Contributing](Contributing)
- **Repository:** [`docs/CORPUS_GOVERNANCE.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/CORPUS_GOVERNANCE.md) · [`docs/LAB_MODERATION.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/LAB_MODERATION.md) · [`corpus/README.md`](https://github.com/Rajsitaula/akshar/blob/main/corpus/README.md)
