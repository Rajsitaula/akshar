# Community Vocabulary Validation

How contributors help check the Nepali vocabulary, and what has to happen before anything they say can
change the keyboard. The review rules are in [LAB_MODERATION.md](../LAB_MODERATION.md) section 6.

**Status:** implemented in `website/`, not deployed. The queue is empty until a maintainer imports one
or contributors suggest items.

## 1. Flow

```text
maintainer TSV import        contributor suggestion         verified dictionary contribution
          \                          |                                  |
           v                         v                                  |
        /lab/words: independent answers, "I do not know" allowed        |
                               |                                        |
                 consensus, maintainer sign-off, history                |
                               v                                        v
                      export of validated decisions (JSONL + manifest)
                               |
                      a person reads it and, if they agree,
                      edits the dictionary sources by pull request
```

Nothing in `tools/dict-pipeline`, `app/` or `core/` reads the export or the Lab database. The keyboard
makes no network call, and nothing typed on it reaches the Lab.

## 2. What contributors can do

| Need | Where | Task id |
| --- | --- | --- |
| Is a word valid: valid, misspelling of, not a word, do not know | `/lab/words` | `validity` |
| Suggest a missing word | `/lab/dictionary`, then `/lab/verify` (existing) | dictionary contribution |
| Report a wrong spelling with the correct one | `/lab/words/suggest` | `spelling_report` |
| Say which region or variety uses a word | `/lab/words/suggest` | `regional` |
| Choose between accepted spellings | `/lab/words/suggest` | `preferred_spelling` |
| Give a natural example sentence for a word | `/lab/words/suggest` | `example_sentence` |
| Check a Romanized mapping | `/lab/words/suggest`; `/lab/verify` for Lab pairs | `romanization` |
| Check an uncertain word form | `/lab/words/suggest` | `morph_form` |

Imported queue items are asked as `validity` questions. For a two-word item the same answers are worded
as "a natural pair" or "not a natural pair". Proposed forms in the file are offered as suggestions.

## 3. Region list

Contributors pick from a fixed list or choose "somewhere else" and write their own words.

- Varieties: the dialects [Glottolog 5.4](https://glottolog.org) lists under Nepali (`nepa1254`), except
  "Nuclear Nepali", plus Dotyali and Jumli, its sister languages under Eastern Pahari (`east1436`).
  Glottolog is CC BY 4.0. The option ids are Glottocodes.
- Places: the seven provinces of Schedule 4 of the Constitution of Nepal (2015).

The Nepali labels of the varieties are our own transliterations and need a native speaker's check.

## 4. Importing a review queue

`/admin/vocabulary`, or:

```bash
curl -H "Authorization: Bearer $ADMIN_API_TOKEN" \
  -H "Content-Type: text/tab-separated-values" \
  --data-binary @human_review_queue.tsv \
  https://<site>/api/admin/vocabulary/import
```

The first line must be the columns `id kind source item question reader_labels proposed_forms notes`,
tab-separated. `kind` is `word`, `phrase` or `bigram`; `proposed_forms` are separated by `|`. A file may
have up to 2000 rows and 512 KB. The import is repeatable: a row already imported is left alone, and a
row whose id now carries a different item is skipped and reported.

`source`, `question`, `reader_labels` and `notes` are shown to maintainers only. **The item and its
proposed forms become public.** Do not import words from a source whose licence does not allow that. No
queue and no word list is stored in this repository.

## 5. Export

```bash
curl -H "Authorization: Bearer $ADMIN_API_TOKEN" https://<site>/api/admin/vocabulary/export \
  -o community-vocabulary-decisions.jsonl
curl -H "Authorization: Bearer $ADMIN_API_TOKEN" \
  "https://<site>/api/admin/vocabulary/export?format=manifest" \
  -o community-vocabulary-decisions.manifest.json
```

One JSON object per validated decision, following
[community_vocabulary_decision.schema.json](../../corpus/schemas/community_vocabulary_decision.schema.json):
the item, the decision, reviewer counts and agreement, the maintainer sign-off, dates, origin and licence
grant. `license_grant.item_text` is `not_granted` for imported items, and `judgements` is
`none_recorded` for missing words verified in the older queue, which asks reviewers for no licence
grant. Voter fingerprints and comments are never exported.

The committed manifest, `corpus/manifests/community-vocabulary-decisions-v0.manifest.json`, has no
records. It reserves the dataset's description and licence boundary.

## 6. Data and attribution

- A suggestion is anonymous unless the contributor gives a public handle, as elsewhere in the Lab.
- No new kind of personal data is collected. Answers are stored with the same salted HMAC of IP address
  and User-Agent that the verify queue uses.
- Suggestions and answers need the Lab's CC0-1.0 consent box.

## 7. Deploying

1. Apply `website/db/migrations/003_vocabulary_validation.sql` (`npm run db:migrate`). It adds three
   tables and allows the `unsure` vote in `contribution_votes`.
2. Check that the server sees each visitor's real address. Rate limits and reviewer separation depend
   on it (see `ADDRESS_HEADER` in the SvelteKit adapter-node documentation).
3. Import a queue only after deciding that its items may be shown publicly.

## 8. Open decisions

- Whether the Lab's CC0 wording, written for submissions, is the right grant for one-tap judgements.
- Which queue to import first, given the licence status of its sources.
- Who the maintainers are. One shared token signs off today.
- Whether reviewers need accounts before their sign-off-free confirmations can be trusted more.
