# Akshar Language Lab - Moderation, Security & Export Policy

**Applies to:** Akshar Language Lab (`website/` - `/lab/**`, `/api/contributions/**`, `/admin`, `/api/admin/**`)  
**Software License:** Apache License 2.0 · **Community Dataset License:** CC0-1.0 (Public Domain)

This document defines the lifecycle states, anti-abuse defenses, PII filters, reviewer permissions, and corpus export gate governing community linguistic submissions to **Akshar (अक्षर)**.

---

## 1. Contribution Pipeline & States

Every voluntary linguistic submission (Transliteration Pair, Nepali Dictionary Word, or Parallel Sentence) follows an explicit, auditable pipeline:

```text
Submission (CC0-1.0)
  → Automated Validation (NFC Devanagari + PII Block + Spam + Duplicate Hash)
    → Pending Queue
      → Community Verification OR Maintainer Review
        → Verified (Eligible for CC0 JSONL Export)
          → Akshar Corpus → Akshar Engine
```

### Canonical Status States

| State | Meaning | Included in Verified Corpus Export? |
| --- | --- | --- |
| `pending` | Passed intake validation; awaiting peer confirmation or maintainer review. | **NEVER** |
| `verified` | Confirmed accurate by community consensus (`>= 3` independent confirmations with `0` rejections) OR explicitly approved by an authenticated maintainer. | **YES** (only when `cc0_consent = true`) |
| `disputed` | Escalated for human maintainer adjudication due to conflicting votes, a community correction suggestion, a PII report, or `>= 2` abuse reports. | **NEVER** |
| `rejected` | Confirmed invalid, off-language, spam, abusive, or copyrighted by `>= 3` independent rejections (`0` confirmations) or maintainer rejection. | **NEVER** |

---

## 2. Automated Intake Validation & PII Filtering

Before any submission is persisted in PostgreSQL (`contributions`) or the development in-memory store, `website/src/lib/server/validation.ts` enforces:

1. **Explicit CC0-1.0 Consent:** `cc0Consent === true` is mandatory. Submissions without explicit public-domain dedication are rejected with HTTP `400`.
2. **Unicode NFC & Devanagari Sanity:**
   - All Devanagari text is normalized to Unicode **NFC** and accidental double-virama sequences (`््`) are collapsed.
   - Devanagari text must contain at least one Devanagari code point (`U+0900`–`U+097F`).
   - Romanized inputs must contain Latin letters and obey strict field length limits.
   - Control characters (`U+0000`–`U+001F`, `U+007F`) are rejected.
3. **Automated PII Blocker (HTTP `422`):** Scans **all** fields (Romanized input, Devanagari text, alternatives, meaning, usage example, context note, and contributor handle) and rejects submissions containing:
   - Email addresses
   - Nepal (`+977` / `98xxxxxxxx` / `97xxxxxxxx` / `96xxxxxxxx`) and international phone numbers
   - 13–19 digit payment card numbers or long numeric identifiers
   - Obvious password/secret/OTP/API-token patterns (`password=`, `api_key=`, `Bearer ...`, `ghp_...`, `sk-...`, `AKIA...`, JWT strings)
4. **Duplicate Detection (HTTP `409`):** Canonical SHA-256 `content_hash` over `(kind, lower(romanized_input), nfc(devanagari_text), sentence_tag)` prevents duplicate flooding and directs contributors to verify the existing entry instead.
5. **Spam Heuristics:** Rejects extreme repeated characters (`aaaaaaaa`) and standalone link spam.

---

## 3. Anti-Spam, Turnstile & Rate Limiting

- **Cloudflare Turnstile (`website/src/lib/server/turnstile.ts`):**
  - When `TURNSTILE_SECRET_KEY` is configured in production, `POST /api/contributions`, `POST /api/vocabulary` and `POST /api/vocabulary/[id]/vote` strictly validates `turnstileToken` against Cloudflare's `siteverify` endpoint and fails closed on missing, invalid, or expired tokens.
  - When unset in local development or automated tests, Turnstile is cleanly bypassed (logging a warning if `NODE_ENV=production`).
- **Sliding-Window Rate Limiter (`website/src/lib/server/rateLimit.ts`):**
  - Keyed per client IP + route bucket, returning HTTP `429` with `Retry-After`:
    - `submit` (`POST /api/contributions`, `POST /api/vocabulary`): 12 requests / 10 minutes
    - `vote` (`.../[id]/vote` of either kind): 45 requests / 10 minutes
    - `report` (`.../[id]/report` of either kind): 10 requests / 10 minutes
    - `admin_login` (`POST /api/admin/login`): 8 attempts / 15 minutes
- **Voter De-Duplication:** Community review votes derive a salted HMAC-SHA256 fingerprint of the client network alone (the IPv4 address or the IPv6 /64, never a header the client controls; never storing raw IP addresses alongside public exports) enforced by a `UNIQUE (contribution_id, voter_fingerprint)` constraint.
- **Report De-Duplication:** Abuse reports use the same fingerprint, one per entry (unique index from migration `013`; a second one gets `409 already_reported`). Report details pass the PII and spam checks. A `pii` report still takes an entry down at once, by design.

---

## 4. Reviewer Permissions & Consensus Rules

### Community Reviewers (Public `/lab/words`)
- Entries are answered one at a time at `/lab/words`. `/lab/verify` is the searchable list of all entries.
- Can cast one vote per contribution: `verify`, `reject`, `correction` (with a required suggested correction), or `unsure` ("I do not know"). An `unsure` answer is stored and changes no state.
- Can file abuse reports (`spam`, `pii`, `abusive`, `wrong_language`, `copyright`, `other`).
- Consensus transitions:
  - `>= 3` `verify` votes and `0` `reject` votes on a `pending` entry → `verified`.
  - `>= 3` `reject` votes and `0` `verify` votes on a `pending` entry → `rejected`.
  - Conflicting votes (`>= 2` confirm + `>= 1` reject, or `>= 1` confirm + `>= 2` reject) or any `correction` vote → `disputed`.
  - Any single `pii` abuse report immediately quarantines a `pending` or `verified` entry to `disputed` for urgent maintainer inspection.
  - `>= 2` general abuse reports escalate a `pending` or `verified` entry to `disputed`.

### Authenticated Maintainers (Protected `/admin` & `/api/admin/**`)
- Authenticated via `ADMIN_API_TOKEN` checked with constant-time `crypto.timingSafeEqual` (SHA-256 digest comparison), issuing an HMAC-SHA256 signed `HttpOnly`, `SameSite=Strict` session cookie (12-hour TTL), or via `Authorization: Bearer <ADMIN_API_TOKEN>` for CLI tooling.
- If `ADMIN_API_TOKEN` is unset, admin login fails closed (HTTP `503`).
- Maintainers can `verify`, `reject`, `dispute`, or `restore_pending` any entry with an audit reason. Every action appends an immutable record to `moderation_events` and resolves open abuse reports when finalizing an entry.

---

## 5. Verified-Only Corpus Export Gate

`GET /api/admin/export` (authenticated maintainer-only) generates NDJSON/JSONL strictly from records matching:

```sql
WHERE status = 'verified' AND cc0_consent = TRUE
```

- **Unverified (`pending`), `disputed`, and `rejected` records are NEVER exported.**
- Exported JSONL strips all internal voter/reporter fingerprints, IP metadata, and moderation notes, emitting only clean linguistic fields, optional public contributor handle (or `"anonymous"`), `"license": "CC0-1.0"`, and `verified_at`.
- Before merging an exported JSONL drop into `corpus/`, maintainers run a final license, NFC, and PII spot-check via pull request review.

---

## 6. Word-Level Review (Vocabulary Validation)

`/lab/words`, `/api/vocabulary/**` and `/admin/vocabulary` let contributors judge single words and forms.
Design and data flow: [docs/linguistics/COMMUNITY_VALIDATION.md](linguistics/COMMUNITY_VALIDATION.md).
The rules below are implemented in `website/src/lib/server/vocabRules.ts` and `vocabulary.ts`.

### 6.1 Answers

- One answer per reviewer per item and round, and every question offers **"I do not know"**.
- An answer needs the CC0-1.0 consent box, and a passed Turnstile check where Turnstile is configured.
- A reviewer never sees other people's answers, counts, comments, an imported item's source or notes,
  or any model label before answering. Offered spellings are shown in sorted order.

### 6.2 When an item is validated

"Decisive" means any answer other than "I do not know". Two answers agree when the choice matches and,
where the choice carries one, the corrected form, region or spelling matches too.

| Situation (current round) | Result |
| --- | --- |
| `>= 3` agreeing reviewers, no other decisive answer, nothing below applies | `verified` |
| Same, for an example sentence judged unnatural | `rejected` |
| Same, but the answer removes or demotes a word (not a word, misspelling, regional only, prefer one spelling, one spelling wrong, wrong mapping, not a real form) | `awaiting_signoff` |
| Same, but the item is flagged offensive | `awaiting_signoff` |
| Same, but all agreeing answers arrived within 10 minutes (vote-ring signal) | `awaiting_signoff`, flagged `burst_agreement` |
| `>= 3` decisive answers that do not all agree | `disputed`, stays open for a maintainer |
| `awaiting_signoff`, then 1 reviewer disagrees | `disputed` |
| `verified`, then 2 reviewers disagree | `disputed` |

A disputed item keeps accepting answers and never settles by itself.

### 6.3 Maintainer actions

`sign_off`, `decide` (record a decision), `reject`, `dispute`, `reopen` (new round, earlier answers no
longer count), `revert`, `hide`, `unhide`, `clear_offensive`. Each takes an actor label and an audit
reason (required for `revert`). The actor label is free text behind the one shared `ADMIN_API_TOKEN`,
so it records who says they acted, not a verified identity.

### 6.4 History

`vocab_votes` and `vocab_events` are append-only: the application never updates or deletes them, and a
database trigger refuses both. Every submission, import, answer, report, automatic transition and
maintainer action writes an event with the actor's internal id, the time, the state before and after,
and the reason. `revert` restores the state recorded before a chosen event and writes a new event; it
never removes an answer. To stop counting a suspicious round of answers, use `reopen`.

### 6.5 Abuse and offensive content

- Text goes through the Lab's PII and spam filters; links are refused. Nepali words are checked with the
  same Devanagari rules as the dictionary build. A reported misspelling or an imported item may itself
  be badly formed, so it only has to be Devanagari and of word length.
- An exact repeat is refused (HTTP `409`). A spelling-confusable repeat is accepted and flagged
  `near_duplicate` for a maintainer.
- A `pii` or `abusive` report hides the item at once; other reasons hide it at the second report.
- A real word that is offensive is kept with the `offensive` flag, hidden from reviewers unless they ask
  for offensive words, and needs a maintainer sign-off. An example sentence flagged offensive is hidden
  from the public.
- There is no contributor reputation score.

### 6.6 Limits of these protections

Reviewers are told apart by a salted HMAC of their network (IPv4 address or IPv6 /64). One person with several devices
or networks can cast several answers. The 10-minute signal does not catch a patient vote ring. The
sign-off requirement is what stops such a ring from removing or demoting a word; it does not stop it
from confirming a wrong one. Read the history before relying on a decision that matters.

### 6.7 Export gate

`GET /api/admin/vocabulary/export` returns only decisions that pass `isExportable`: status `verified`,
not hidden, three agreeing reviewers or a named maintainer, a sign-off wherever section 6.2 requires
one, and CC0 consent for community submissions. It also lists verified missing-word dictionary
contributions. The file is **input for human review**: the dictionary build does not read it.

