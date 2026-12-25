# Shrota's training data and the licence of the weights

Status: investigation for the owner, 2026-12-25. Written by the project, not by a lawyer. It states what
the texts say and what follows for Akshar under each reading. It does not decide the legal question.

## 1. The question

Upstream licenses the Shrota Tiny v9 model files under CC BY 4.0 and states that the acoustic model was
trained on three public datasets. One of them, OpenSLR 54, is under CC BY-SA 4.0, a share-alike licence.
Does that share-alike term, or any other term of the three datasets, put an obligation on the weights
that Akshar distributes?

Two things are not assumed here:

- that the licence of training data passes to a model trained on it;
- that upstream's relicensing settles what third parties may be owed. Upstream can license what is
  its own. It cannot remove a condition that someone else's licence puts on the same file, if there
  is one.

## 2. Facts

| Fact | Source |
| --- | --- |
| Upstream: "The acoustic models were trained on these public datasets", naming OpenSLR 54 (CC BY-SA 4.0), FLEURS (CC BY 4.0) and IndicVoices (CC BY 4.0), and "The datasets are not included in the model files and keep their own licenses." | `LICENSE-MODELS.md`, bundled next to the model; pinned in `docs/ASSET_PROVENANCE.json` |
| OpenSLR 54 is "Large Nepali ASR training data set": wave files and a TSV file with a file id, an anonymised user id and the transcription. Its page says "License: Attribution-ShareAlike 4.0 International" and "Copyright 2016, 2017, 2018 Google, Inc." | <https://www.openslr.org/54/>, read 2026-12-25 |
| The licence file of OpenSLR 54 is the CC BY-SA 4.0 legal code. No added terms were found in it. Neither the page nor the file says anything about models trained on the data. (The file was read as rendered; it was not compared byte for byte with the official text.) | <https://www.openslr.org/resources/54/LICENSE>, read 2026-12-25 |
| Akshar ships the weights, the tokenizer and the CMVN file. It ships no audio and no transcript of any of the three datasets in the voice editions, and it did not train the model. | `docs/ASSET_PROVENANCE.json`, `tools/sbom/validate_compliance.py` |
| The model is a 31 MB INT8 Conformer-CTC network of 27.65M parameters. Whether it can reproduce parts of its training audio or transcripts was not tested. | `docs/research/SHROTA_ASR_FEASIBILITY.md` |

Separate from this question: Akshar's vocabulary research holds OpenSLR 54 transcripts as a source of
class `pack` (share-alike, kept in a pack of its own, `docs/linguistics/VOCABULARY_PIPELINE.md`). That is
the direct use of the text and is governed there. This document is about the weights only.

## 3. What CC BY-SA 4.0 says

Paraphrased from the legal code (<https://creativecommons.org/licenses/by-sa/4.0/legalcode.en>), with the
section numbers:

- **Share-alike binds adapted material that you produce and share.** Section 3(b) begins: "if You Share
  Adapted Material You produce, the following conditions also apply." The adapter's licence must then be
  CC BY-SA of the same or a later version, or a licence Creative Commons has declared compatible. That
  list holds the Free Art License 1.3 and the GNU GPL version 3 (one way only). CC BY 4.0 is not on it.
- **Adapted material is a copyright notion.** Section 1(a): material "derived from or based upon the
  Licensed Material" in which the licensed material is translated, altered, arranged, transformed or
  otherwise modified in a way that needs permission under copyright or similar rights.
- **Where an exception applies, the licence does not.** Section 2(a)(2): "where Exceptions and
  Limitations apply to Your use, this Public License does not apply". Fair use, fair dealing and
  text-and-data-mining exceptions are of this kind and differ by country.
- **Attribution binds whoever shares the licensed material, changed or not.** Section 3(a)(1): credit
  the creator, keep the copyright and licence notices, say whether the material was changed, and name
  the licence.
- **Database right.** Section 4: where a database right applies, a database that includes a
  substantial part of the licensed database is adapted material. This matters in the European Union and
  a few other places; a set of trained weights is not obviously a database that "includes" the recordings.
- **Collections are not adaptations.** Putting a licensed file next to other material does not make the
  other material share-alike. Creative Commons: "CC licenses do not require the collection or the
  compilation itself to be made available under an SA license" (<https://creativecommons.org/faq/>).

## 4. What Creative Commons says about training

From "Using CC-Licensed Works for AI Training"
(<https://creativecommons.org/using-cc-licensed-works-for-ai-training-2/>) and the legal primer of
15 May 2025 (<https://creativecommons.org/2025/05/15/understanding-cc-licenses-and-ai-training-a-legal-primer/>):

- "CC licenses apply only when copyright permission is required." "If exceptions or limitations apply,
  then the CC license terms don't apply."
- "AI training is often permitted by copyright." "The application of copyright law to AI training is
  complex."
- Attribution: "For AI model training, attribution could be a simple link to the source of the dataset
  used to train the model."
- Share-alike: "If AI models or outputs are based on ShareAlike content and they will be shared publicly,
  following the ShareAlike condition would require AI developers to use the same CC license as the
  original works." Creative Commons presents this as guidance for those who want to be safe and says that
  following its practical guidance "is likely to lead to overcompliance".
- "What constitutes an adaptation depends on applicable law."

Creative Commons, then, does not say that a model trained on share-alike data must be share-alike. It
says the conditions bite only where copyright permission was needed, and that if they bite, sharing the
model publicly is what triggers them.

## 5. The two readings and what each means

| | Reading A: the weights are not adapted material | Reading B: the weights are adapted material |
| --- | --- | --- |
| When it holds | Training was covered by an exception or limitation, or the weights do not reproduce or transform the recordings in a way copyright controls | Training and sharing the weights needed the licensor's permission and the weights count as derived from the recordings |
| Licence of the weights | Whatever upstream chooses: CC BY 4.0 | The part that derives from OpenSLR 54 would have to be offered under CC BY-SA 4.0 or later. Upstream's CC BY 4.0 would be more permissive than it could grant for that part |
| What a redistributor of the unchanged weights owes | Credit to the model's author under CC BY 4.0 | The same, plus the credit CC BY-SA 3(a)(1) asks for OpenSLR 54. Share-alike 3(b) is about adapted material "You produce": someone who passes on the file unchanged has produced none |
| What someone who changes the weights and shares them owes | Credit and a statement of the change | The same, and the changed weights would have to be shared under CC BY-SA 4.0 or later |
| Effect on Akshar's code | None | None. The APK is a collection: the model is a separate file that the code loads. The code is not derived from the recordings |

Which reading is right is not settled, differs by country, and may depend on whether a model reproduces
its training data, which nobody has measured for this model. Upstream's relicensing does not decide it:
it is evidence of upstream's own view (reading A), no more.

The same reasoning applies to FLEURS and IndicVoices with less at stake, because CC BY 4.0 has no
share-alike term. In reading B they would be owed a credit, which is given.

## 6. What Akshar does, and why it holds in both readings

For this release the weights are distributed unchanged. Akshar:

1. credits the model's author as CC BY 4.0 asks, with "Changes: none" (reading A, and reading B for
   upstream's own contribution);
2. credits the three datasets by name, holder, licence and address in `NOTICE`, in its copy inside the
   APK and in `THIRD_PARTY_NOTICES.md`, and tells recipients that OpenSLR 54 is under CC BY-SA 4.0
   (reading B: the credit of section 3(a)(1); Creative Commons calls a link to the dataset a sufficient
   form of it);
3. ships the model as a plain, separate file inside the APK, with no technical measure against copying
   it and no terms of its own on top (both licences forbid added restrictions);
4. keeps its own code under Apache-2.0 and says in every notice that the two licences do not extend to
   each other;
5. produces no adapted material from the weights, so section 3(b) has nothing to apply to.

What Akshar cannot do: decide which reading is right, or change the licence upstream puts on its file.
If reading B were right, the label on the weights should say CC BY-SA 4.0 for the part derived from
OpenSLR 54. Akshar's notices state the fact that would matter to a recipient (the dataset and its
licence) without claiming either reading.

Assessment: for unchanged redistribution with these credits, no obligation was found that Akshar does
not already meet. The remaining uncertainty is about the label of the weights, and it lies with
upstream and, in the end, with the holder of the rights in OpenSLR 54.

## 7. What changes if Akshar ever distributes changed weights

Fine-tuning, re-quantising or converting the model and sharing the result would make Akshar the producer
of adapted material from the weights. Then the readings differ in what Akshar itself must do:

- Reading A: CC BY 4.0 only. Credit, name the change, any licence for Akshar's own contribution.
- Reading B: the result would have to be shared under CC BY-SA 4.0 or later.

One choice satisfies both: share any Akshar-changed weights under CC BY-SA 4.0, with the credits kept.
CC BY 4.0 allows that. The cost is that others who build on Akshar's weights must share alike. Data
added for fine-tuning brings its own terms and has to be looked at in the same way.

This is not decided now. No fine-tuning is started (`docs/architecture/VOICE_MODEL_DISTRIBUTION.md`).

## 8. Open points for the owner

None of these blocks a release with unchanged weights.

1. **Before distributing changed weights:** choose between CC BY 4.0 (relying on reading A) and
   CC BY-SA 4.0 (safe in both readings), preferably with legal advice.
2. **Asking upstream.** The author could be asked how the OpenSLR 54 term was considered. Nothing has
   been sent; a message needs the owner's approval.
3. **Not examined:** whether the model reproduces training audio or transcripts; the consent of the
   speakers of the three datasets, which is a matter of privacy law and not of these licences; the law
   of any particular country.

## 9. Sources

Read on 2026-12-25 unless a date is given.

- OpenSLR 54: <https://www.openslr.org/54/>, <https://www.openslr.org/resources/54/LICENSE>,
  <https://www.openslr.org/resources/54/about.html>; dataset card
  <https://huggingface.co/datasets/openslr/openslr>.
- CC BY-SA 4.0 legal code: <https://creativecommons.org/licenses/by-sa/4.0/legalcode.en>.
- CC BY 4.0 legal code: <https://creativecommons.org/licenses/by/4.0/legalcode>.
- Creative Commons, "Compatible Licenses":
  <https://creativecommons.org/share-your-work/licensing-considerations/compatible-licenses/>.
- Creative Commons FAQ, section "Artificial intelligence and CC licenses": <https://creativecommons.org/faq/>.
- Creative Commons, "Using CC-Licensed Works for AI Training":
  <https://creativecommons.org/using-cc-licensed-works-for-ai-training-2/>. Its longer PDF analysis was
  not read.
- Creative Commons, "Understanding CC Licenses and AI Training: A Legal Primer", 15 May 2025:
  <https://creativecommons.org/2025/05/15/understanding-cc-licenses-and-ai-training-a-legal-primer/>.
- Upstream's notice and the evidence of the relicensing: `docs/ASSET_PROVENANCE.json` (`model_record`),
  `tools/provenance/evidence/shrota-tiny-v9/`.
