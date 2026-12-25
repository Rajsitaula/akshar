# Imported Third-Party Datasets (`corpus/datasets/imported/`)

Datasets tracked under the **`imported`** trust tier originate from external, license-audited open-source linguistic projects.

## Reference-Without-Duplication Policy
To keep Git history lean and maintain a single source of truth, large compiled dictionary TSVs are **not duplicated** inside `corpus/datasets/imported/`. Instead, manifests in `corpus/manifests/` reference the verified build outputs and cryptographic provenance manifests in `app/src/main/assets/ime/dict/`:

| Dataset ID | Locale | Upstream Source | License | Records | Reference Path |
| :--- | :--- | :--- | :--- | ---: | :--- |
| `akshar-ne-lexicon-v1` *(tier `generated`; listed here because its file is referenced the same way)* | `ne-NP` | The shipped Nepali lexicon: <!--lex:from-hunspell-->49,931<!--/lex--> entries from the Madan Puraskar Pustakalaya (MPP) / LibreOffice `ne_NP` Hunspell dictionary, the rest admitted words and the project's own lists | parts: <!--lex:licence-parts-->LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0 AND MIT<!--/lex--> | <!--lex:entries-->165,474<!--/lex--> | `app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv` (`PROVENANCE.json`) |
| `scowl-en-us-v1` | `en-US` | Kevin Atkinson SCOWL `en_US` Size 60 + Ispell BSD affix rules via LibreOffice | `SCOWL-Permissive` (`MIT`) | `58,000` | `app/src/main/assets/ime/dict/en_US/akshar_en_v1.tsv` (`PROVENANCE.json`) |

## Honest Provenance Notes
- The English dictionary carries **provisional frequency weights** (`"provisional_frequencies": true`). The weights of the Nepali lexicon come from aggregate counts of open corpora (`"provisional_frequencies": false`); the corpora and their licences are listed in [`docs/LEXICON_PROVENANCE.md`](../../../docs/LEXICON_PROVENANCE.md).
- The earlier manifest `mpp-ne-np-v1` was retired on `2026-12-25`; the reason is recorded under `retired_datasets` in `corpus/manifests/catalog.json`.
- **License Preservation:** Upstream licenses (`LGPL-2.1-only`, `SCOWL-Permissive` / `MIT`) are strictly preserved. `LGPL-2.1-only` linguistic data is NEVER copied into `Apache-2.0` Kotlin/Swift source files.
- **Rebuild Recipe:** See `tools/dict-pipeline/build_dictionaries.py` and `tools/dict-pipeline/sources.json`.
