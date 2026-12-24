# Sound confusions in the recogniser output

What the voice recogniser gets wrong inside words, counted on the FLEURS `ne_np` **dev** split.
The test split was not looked at.

- Input: the stored hypotheses of 305 dev clips (5,203 reference words), stages `raw` (the model),
  `decoder`, `live` and `punct` (the committed text).
- Lexicon for "in" and "out": `akshar_ne_v1.akd`, sha256 `071c162186492c29...`, with the voice
  decoder's definition of "known". The data in this lexicon that derives from the Nepal Academy's
  Brihat dictionary has since been quarantined by the owner, so the "in" and "out" columns will
  change with the lexicon. The alignment counts do not depend on it.
- Tool: `tools/dict-pipeline/asr_confusions.py`. Counts without any word:
  `tools/dict-pipeline/data/asr_confusions_fleurs_dev.json`.

This is read speech of text translated from English, from one recogniser, and the counts are small.
It is evidence for **general** similarity weights. It is not evidence about any particular word,
and no word here may be added to a dictionary, a language model or a rule.

## Method

1. Reference and hypothesis are normalised with the scorer's `normalized` profile and aligned word
   by word with the scorer's own aligner. The word error rates match the pinned report (raw 33.21%,
   decoder 31.35%, live 31.64%, punct 31.48%).
2. Each run of adjacent word errors is aligned again character by character, with a symbol for the
   space, so that merged and split words are seen. A nasal letter with its halanta before a stop
   counts as one nasal symbol.
3. Words that share aligned characters form a group. Character differences are counted only in
   groups at least half the same. Less alike pairs are "different word".

A group can show several kinds of difference, so **shares overlap and do not add up**. Shares are
of the grouped word errors (1,758 for `raw`, against 1,728 in the scorer's count). **Sole** is the
number of groups where this kind is the only difference, which is the better guide to how often
fixing it alone would correct a word.

## Word errors against the lexicon

| Stage | Word errors | Reference and hypothesis out | Only reference out | Only hypothesis out | Neither out | Not checkable |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| raw | 1,728 | 155 (9.0%) | 149 (8.6%) | 484 (28.0%) | 885 (51.2%) | 55 (3.2%) |
| decoder | 1,631 | 130 (8.0%) | 173 (10.6%) | 291 (17.8%) | 987 (60.5%) | 50 (3.1%) |
| live | 1,646 | 131 (8.0%) | 175 (10.6%) | 298 (18.1%) | 997 (60.6%) | 45 (2.7%) |
| punct | 1,638 | 126 (7.7%) | 185 (11.3%) | 283 (17.3%) | 999 (61.0%) | 45 (2.7%) |

A deletion has only a reference side and an insertion only a hypothesis side. "Not checkable" means
digits or Latin script with nothing checkable on the other side.

Two consequences:

- About 18% to 19% of word errors have a reference word the lexicon does not know. A decoder that
  only picks lexicon words cannot produce those.
- The decoder cuts errors with an unknown hypothesis word (37.0% of errors in `raw`, 25.8% after),
  and many of the rest become real but wrong words. Errors with neither side out are now about 60%,
  and only context can separate those.

## Confusion kinds (`raw`, with `punct` for comparison)

| Kind | Groups | Share | Sole | `punct` groups | `punct` sole |
| --- | ---: | ---: | ---: | ---: | ---: |
| Words merged | 154 | 18.9% | 47 | 93 | 38 |
| Word split | 78 | 8.9% | 25 | 107 | 32 |
| Consonant dropped | 253 | 19.2% | 23 | 231 | 19 |
| Consonant added | 180 | 12.9% | 16 | 175 | 12 |
| Vowel quality (`ा`/`ो`, `ि`/`े` ...) | 162 | 11.9% | 47 | 166 | 47 |
| Vowel sign dropped | 150 | 11.7% | 25 | 136 | 19 |
| Other consonant pair | 149 | 11.5% | 36 | 147 | 29 |
| Halanta dropped | 111 | 8.9% | 7 | 100 | 3 |
| Halanta added | 87 | 6.3% | 8 | 89 | 9 |
| Vowel length (`ि`/`ी`, `ु`/`ू`, `इ`/`ई`) | 80 | 5.3% | 49 | 83 | 54 |
| `ा` added | 72 | 4.9% | 16 | 66 | 15 |
| `ा` dropped | 62 | 4.7% | 11 | 53 | 7 |
| Place of articulation | 60 | 4.9% | 7 | 55 | 7 |
| Sibilant (`श`/`स`/`ष`) | 46 | 3.4% | 18 | 39 | 15 |
| Nasal mark dropped | 42 | 3.1% | 4 | 32 | 2 |
| Aspirated against unaspirated | 38 | 3.1% | 14 | 38 | 13 |
| `ब`/`व` | 28 | 2.0% | 10 | 28 | 8 |
| Nasal spelling (`ं` against a nasal letter or `ँ`) | 23 | 1.4% | 17 | 26 | 18 |
| Nasal mark added | 22 | 1.4% | 2 | 21 | 3 |
| Reph dropped | 18 | 1.6% | 2 | 18 | 2 |
| Voicing | 19 | 1.5% | 1 | 26 | 3 |
| Liquid or flap (`र`/`ल`/`ड`/`ढ`) | 18 | 1.4% | 4 | 14 | 3 |
| `न`/`ण` | 17 | 1.1% | 9 | 15 | 8 |
| Other nasal consonant pair | 17 | 1.6% | 4 | 15 | 3 |
| Postposition dropped | 19 | 1.1% | 0 | 22 | 0 |
| Postposition added | 20 | 1.1% | 0 | 24 | 0 |
| Final vowel changed | 32 | 1.8% | 0 | 34 | 0 |
| Dental against retroflex | 10 | 0.7% | 2 | 9 | 1 |

Rarer kinds are in the data file. The ending kinds (postposition, final vowel) are a second view of
characters already counted above, so their "sole" is always 0.

### Direction and lexicon status (`raw`)

Lexicon columns are reference/hypothesis: in the lexicon or out of it, for substituted words.

| Reference to hypothesis | Times | Sole | in/in | in/out | out/in | out/out | Examples |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| halanta dropped | 115 | 7 | 25 | 49 | 5 | 31 | `खुल्यो` to `खुलियो` |
| halanta added | 90 | 8 | 30 | 30 | 9 | 17 | `खुला` to `खुल्ला` |
| `ा` added | 77 | 16 | 28 | 28 | 4 | 11 | `समान` to `सामान` |
| `ा` dropped | 63 | 11 | 23 | 24 | 3 | 11 | `ब्रान्साको` to `ब्रान्सको` |
| `र` dropped | 49 | 4 | 15 | 20 | 4 | 9 | |
| `श` to `स` | 31 | 15 | 7 | 7 | 7 | 9 | `शिकार` to `सिकार` |
| `ा` to `ो` | 29 | 20 | 23 | 2 | 3 | 1 | `युद्धका` to `युद्धको` |
| `ी` to `ि` | 27 | 18 | 10 | 5 | 10 | 2 | `करीब` to `करिब` |
| `ि` to `ी` | 19 | 8 | 3 | 6 | 2 | 6 | `जिप्सी` to `जीप्सी` |
| reph dropped | 19 | 2 | 2 | 6 | 2 | 8 | `आर्द्रताले` to `आद्रताले` |
| `ँ` dropped | 17 | 4 | 7 | 7 | 3 | 0 | `सुँघेर` to `सुघेर` |
| `व` to `ब` | 15 | 6 | 1 | 12 | 1 | 1 | `चेतावनी` to `चिताबनी` |
| `ब` to `व` | 13 | 4 | 1 | 3 | 2 | 7 | `बर्षमा` to `वर्षमा` |
| `ई` to `इ` | 13 | 8 | 1 | 1 | 8 | 2 | `माईल` to `माइल` |
| `ू` to `ु` | 12 | 7 | 2 | 2 | 6 | 2 | `पुरूष...` to `पुरुष...` |
| `ण` to `न` | 10 | 3 | 2 | 6 | 2 | 0 | `ग्यारेण्टी` to `ग्यारेन्टी` |
| `ख` to `क` | 10 | 3 | 4 | 3 | 0 | 2 | `सुख्खा` to `सुक्खा` |
| `ं` to `ङ्` | 9 | 7 | 5 | 0 | 2 | 2 | `गंगाको` to `गङ्गाको` |
| `ं` to `ँ` | 8 | 8 | 7 | 0 | 1 | 0 | `औं` to `औँ` |
| `न` to `ण` | 7 | 6 | 6 | 0 | 0 | 1 | `चरन` to `चरण` |

## What this says for similarity weights

**Spelling, not hearing.** Several kinds are two writings of one sound, and often the reference is
the less standard one: where the reference is out of the lexicon and the hypothesis is in it,
`ई` to `इ` accounts for 8 of its 12 substituted pairs and `ू` to `ु` for 6 of 12. `ं` against `ङ्`
or `ँ` is a convention and could be treated as equal when matching.

**Cheap substitutions.** Vowel length (sole in 49 of 80 groups), nasal spelling (17 of 23), `न`/`ण`
(9 of 17), sibilants (18 of 46), `ब`/`व` (10 of 28) and aspiration (14 of 38) are often the only
thing wrong with a word. They are the ones a similarity-based correction should price lowest.

**Not a sound problem.** `ा` to `ो` at the end of a word (`का` against `को`) is in the lexicon on
both sides in 20 of 20 cases. It is agreement or case, and needs context.

**Mostly garbled words.** Dropped and added consonants, halanta and reph are frequent but are
rarely the only difference (halanta dropped: 7 of 111 groups). Making them cheap would pull in many
wrong candidates for few corrections.

**Boundaries are the largest single kind.** In `raw`, merged words are 332 word errors (19.2%) and
split words 157 (9.1%). After the decoder, merged words fall to 192 (11.8%) and split words rise to
222 (13.6%): the decoder repairs merges and adds splits of its own.

## Running it again

```bash
python3 -B tools/dict-pipeline/asr_confusions.py hyp/fleurs-dev.jsonl \
    --classpath "$AKSHAR_CLI_CLASSPATH" \
    --data-out tools/dict-pipeline/data/asr_confusions_fleurs_dev.json \
    --report-out reports/confusions_fleurs_dev.full.json
```

The report file holds example word pairs; the data file holds counts only. The script refuses test
split lines unless `--allow-test-split` is given.
