package translit

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

const (
	splitTrain      = "train"
	splitValidation = "validation"
	splitEvaluation = "evaluation"

	// trainPercent of the groups go to train and the others to validation.
	trainPercent = 90
	// translitSplitSalt is public; it only has to be stable, since a group is assigned once for ever.
	translitSplitSalt = "akshar-translit-split-v1"

	bucketSyntheticTrain     = "synthetic_train"
	bucketSyntheticValidated = "synthetic_validated"
	bucketHumanVerified      = "human_verified"
	bucketHumanCorrected     = "human_corrected"
	bucketValidation         = "validation"
	bucketEvaluation         = "evaluation"
	bucketAll                = "all_separated"

	exportNote = "A sentence group is in one split for ever. Synthetic rows are not human-verified; read humanVerified on each row."
)

var buckets = []string{bucketSyntheticTrain, bucketSyntheticValidated, bucketHumanVerified, bucketHumanCorrected,
	bucketValidation, bucketEvaluation, bucketAll}

var (
	exportNameRe    = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{1,63}$`)
	exportVersionRe = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`)
	exportFormats   = []string{"jsonl", "tsv", "hf_metadata", "manifest"}
)

// trainingSplit is where a new group of training data belongs, from a salted hash of its
// near-duplicate key, so that equal texts in different groups fall together.
func trainingSplit(key string) string {
	sum := sha256.Sum256([]byte(translitSplitSalt + "\x00" + key))
	if binary.BigEndian.Uint32(sum[:4])%100 < trainPercent {
		return splitTrain
	}
	return splitValidation
}

// exportItem is one line of an export. It holds no account and no diagnostic output.
type exportItem struct {
	ID                        string         `json:"id"`
	SentenceGroupID           string         `json:"sentenceGroupId"`
	Split                     string         `json:"split"`
	Bucket                    string         `json:"bucket"`
	RomanText                 string         `json:"romanText"`
	UnicodeText               string         `json:"unicodeText"`
	AlternativeUnicodeTargets []string       `json:"alternativeUnicodeTargets"`
	AlternativeRomanVariants  []romanVariant `json:"alternativeRomanVariants"`
	CorrectedGrammarText      *string        `json:"correctedGrammarText"`
	LanguageSpans             any            `json:"languageSpans"`
	Category                  string         `json:"category"`
	Register                  string         `json:"register"`
	LengthBucket              string         `json:"lengthBucket"`
	Difficulty                string         `json:"difficulty"`
	HasCodeMix                bool           `json:"hasCodeMix"`
	HasIntentionalTypo        bool           `json:"hasIntentionalTypo"`
	IsAmbiguous               bool           `json:"isAmbiguous"`
	VerificationStatus        string         `json:"verificationStatus"`
	HumanVerified             bool           `json:"humanVerified"`
	HumanCorrected            bool           `json:"humanCorrected"`
	RevisionNo                int            `json:"revisionNo"`
	GenerationMethod          string         `json:"generationMethod"`
	GenerationModel           string         `json:"generationModel"`
	ValidationMethod          string         `json:"validationMethod"`
	ValidationModel           string         `json:"validationModel"`
	License                   string         `json:"license"`
	DatasetVersion            string         `json:"datasetVersion"`
}

// texts are the Nepali forms of an item, for the leakage checks.
func (i *exportItem) texts() []string {
	return append([]string{i.UnicodeText}, i.AlternativeUnicodeTargets...)
}

// classify puts an item in exactly one bucket of an all_separated export.
func classify(i *exportItem) string {
	switch {
	case i.VerificationStatus == statusEvaluation:
		return bucketEvaluation
	case i.Split == splitValidation:
		return bucketValidation
	case i.HumanCorrected:
		return bucketHumanCorrected
	case i.HumanVerified:
		return bucketHumanVerified
	case i.VerificationStatus == statusValidated || i.VerificationStatus == statusHighConfidence:
		return bucketSyntheticValidated
	}
	return bucketSyntheticTrain
}

// inBucket returns the label of the item in the wanted bucket, or "" when it does not belong.
func inBucket(wanted string, i *exportItem) string {
	evaluation := i.VerificationStatus == statusEvaluation
	synthetic := !i.HumanVerified && !i.HumanCorrected
	switch wanted {
	case bucketAll:
		return classify(i)
	case bucketEvaluation:
		if evaluation {
			return wanted
		}
		return ""
	}
	if evaluation {
		return ""
	}
	var yes bool
	switch wanted {
	case bucketSyntheticTrain:
		yes = synthetic && i.Split == splitTrain
	case bucketSyntheticValidated:
		yes = synthetic && (i.VerificationStatus == statusValidated || i.VerificationStatus == statusHighConfidence ||
			(i.VerificationStatus == statusPending && i.ValidationMethod != ""))
	case bucketHumanVerified:
		yes = i.HumanVerified && !i.HumanCorrected
	case bucketHumanCorrected:
		yes = i.HumanCorrected
	case bucketValidation:
		yes = i.Split == splitValidation
	}
	if yes {
		return wanted
	}
	return ""
}

// canonicalJSON gives equal values equal bytes: struct fields in order, map keys sorted.
func canonicalJSON(v any) ([]byte, error) {
	var buf bytes.Buffer
	enc := json.NewEncoder(&buf)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(v); err != nil {
		return nil, err
	}
	return bytes.TrimSuffix(buf.Bytes(), []byte("\n")), nil
}

func exportCandidates(ctx context.Context, tx pgx.Tx) ([]exportItem, error) {
	rows, err := tx.Query(ctx, `SELECT id, sentence_group_id, roman_text, unicode_text, alternative_unicode_targets,
			alternative_roman_variants, corrected_grammar_text, language_spans, category, register, length_bucket, difficulty,
			has_code_mix, has_intentional_typo, is_ambiguous, verification_status, verified_at IS NOT NULL,
			unicode_text <> original_unicode_text, active_revision_no, generation_method, generation_model, validation_method,
			validation_model, license, moderation_flagged AND moderation_cleared_at IS NULL, escalated_to_moderator,
			original_unicode_text, original_roman_text
		FROM translit_sentences ORDER BY id`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var items []exportItem
	for rows.Next() {
		var i exportItem
		var flagged, escalated bool
		var originalUnicode, originalRoman string
		if err := rows.Scan(&i.ID, &i.SentenceGroupID, &i.RomanText, &i.UnicodeText, &i.AlternativeUnicodeTargets,
			&i.AlternativeRomanVariants, &i.CorrectedGrammarText, &i.LanguageSpans, &i.Category, &i.Register, &i.LengthBucket,
			&i.Difficulty, &i.HasCodeMix, &i.HasIntentionalTypo, &i.IsAmbiguous, &i.VerificationStatus, &i.HumanVerified,
			&i.HumanCorrected, &i.RevisionNo, &i.GenerationMethod, &i.GenerationModel, &i.ValidationMethod, &i.ValidationModel,
			&i.License, &flagged, &escalated, &originalUnicode, &originalRoman); err != nil {
			return nil, err
		}
		// Bucket doubles as the reason an item is left out, until it is given its real one.
		switch {
		case i.VerificationStatus == statusQuarantined:
			i.Bucket = "quarantined"
		case i.VerificationStatus == statusRejected:
			i.Bucket = "rejected"
		case flagged:
			i.Bucket = "moderationFlagged"
		case escalated:
			i.Bucket = "escalated"
		case i.VerificationStatus == statusRaw:
			i.Bucket = "unvalidated"
		}
		items = append(items, i)
	}
	return items, rows.Err()
}

// pinGroups records the split of every group not yet in the registry and returns the splits of
// the groups asked for. A row, once written, never changes.
func pinGroups(ctx context.Context, tx pgx.Tx, wanted map[string]string) (map[string]string, error) {
	groups, splits := make([]string, 0, len(wanted)), make([]string, 0, len(wanted))
	for group, split := range wanted {
		groups, splits = append(groups, group), append(splits, split)
	}
	if _, err := tx.Exec(ctx, `INSERT INTO translit_group_splits (sentence_group_id, split)
		SELECT * FROM unnest($1::uuid[], $2::text[]) ON CONFLICT (sentence_group_id) DO NOTHING`, groups, splits); err != nil {
		return nil, err
	}
	rows, err := tx.Query(ctx, `SELECT sentence_group_id, split FROM translit_group_splits WHERE sentence_group_id = ANY($1::uuid[])`, groups)
	if err != nil {
		return nil, err
	}
	pinned := map[string]string{}
	var group, split string
	_, err = pgx.ForEachRow(rows, []any{&group, &split}, func() error { pinned[group] = split; return nil })
	return pinned, err
}

// evaluationKeys reserves for evaluation every group that holds a reserved sentence, and returns
// the near-duplicate keys of everything in such a group.
func evaluationKeys(ctx context.Context, tx pgx.Tx) (map[string]bool, error) {
	if _, err := tx.Exec(ctx, `INSERT INTO translit_group_splits (sentence_group_id, split)
		SELECT DISTINCT sentence_group_id, 'evaluation' FROM translit_sentences WHERE verification_status = 'EVALUATION_RESERVED'
		ON CONFLICT (sentence_group_id) DO NOTHING`); err != nil {
		return nil, err
	}
	rows, err := tx.Query(ctx, `SELECT s.unicode_text, s.alternative_unicode_targets, s.roman_text
		FROM translit_sentences s JOIN translit_group_splits g ON g.sentence_group_id = s.sentence_group_id
		WHERE g.split = 'evaluation'`)
	if err != nil {
		return nil, err
	}
	keys := map[string]bool{}
	var text, roman string
	var alternatives []string
	_, err = pgx.ForEachRow(rows, []any{&text, &alternatives, &roman}, func() error {
		for _, t := range append(alternatives, text, roman) {
			keys[nepali.GroupKey(t)] = true
		}
		return nil
	})
	return keys, err
}

type exportRequest struct {
	Name           string `json:"name"`
	DatasetVersion string `json:"datasetVersion"`
	Bucket         string `json:"bucket"`
}

// translitManifest describes a sealed export. Every field is stored, so that a download rebuilds
// the same bytes and the same checksum.
type translitManifest struct {
	Name           string         `json:"name"`
	Version        int            `json:"version"`
	DatasetVersion string         `json:"datasetVersion"`
	Bucket         string         `json:"bucket"`
	ItemCount      int            `json:"itemCount"`
	GroupCount     int            `json:"groupCount"`
	SplitCounts    map[string]int `json:"splitCounts"`
	StatusCounts   map[string]int `json:"statusCounts"`
	ExcludedCounts map[string]int `json:"excludedCounts"`
	BucketCounts   map[string]int `json:"bucketCounts"`
	Licenses       map[string]int `json:"licenses"`
	ItemsSHA256    string         `json:"itemsSha256"`
	CreatedAt      string         `json:"createdAt"`
	Note           string         `json:"note"`
}

// selectExport pins splits and chooses the items of one bucket. excluded counts, per reason, what
// was eligible by nothing but that reason.
func selectExport(ctx context.Context, tx pgx.Tx, in exportRequest) (items []exportItem, excluded map[string]int, err error) {
	excluded = map[string]int{}
	held, err := loadHeld(ctx, tx)
	if err != nil {
		return nil, nil, err
	}
	reserved, err := evaluationKeys(ctx, tx)
	if err != nil {
		return nil, nil, err
	}
	all, err := exportCandidates(ctx, tx)
	if err != nil {
		return nil, nil, err
	}

	// The split of a new group follows the smallest near-duplicate key among its sentences.
	representative := map[string]string{}
	for n := range all {
		i := &all[n]
		if i.Bucket != "" {
			continue
		}
		if heldOut(held, append(i.texts(), i.RomanText)...) {
			i.Bucket = "heldOut"
			continue
		}
		key := nepali.GroupKey(i.UnicodeText)
		if old, ok := representative[i.SentenceGroupID]; !ok || key < old {
			representative[i.SentenceGroupID] = key
		}
	}
	wanted := make(map[string]string, len(representative))
	for group, key := range representative {
		wanted[group] = trainingSplit(key)
	}
	pinned, err := pinGroups(ctx, tx, wanted)
	if err != nil {
		return nil, nil, err
	}

	for _, i := range all {
		if i.Bucket != "" {
			excluded[i.Bucket]++
			continue
		}
		i.Split = pinned[i.SentenceGroupID]
		evaluation := i.VerificationStatus == statusEvaluation
		switch {
		case evaluation && i.Split != splitEvaluation:
			excluded["splitConflict"]++
			continue
		case !evaluation && i.Split == splitEvaluation:
			excluded["evaluationGroup"]++
			continue
		case !evaluation && slices.ContainsFunc(append(i.texts(), i.RomanText), func(t string) bool { return reserved[nepali.GroupKey(t)] }):
			excluded["evaluationText"]++
			continue
		}
		if i.Bucket = inBucket(in.Bucket, &i); i.Bucket == "" {
			continue
		}
		i.DatasetVersion = in.DatasetVersion
		items = append(items, i)
	}
	return items, excluded, nil
}

// AdminCreateExport answers POST /admin/translit/exports: select, split and seal in one transaction.
func (s *Service) AdminCreateExport(w http.ResponseWriter, r *http.Request) error {
	var in exportRequest
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !exportNameRe.MatchString(in.Name) {
		return httpx.Invalid("name must be lower-case letters, digits and hyphens.")
	}
	if !exportVersionRe.MatchString(in.DatasetVersion) {
		return httpx.Invalid("datasetVersion must be letters, digits, dots, hyphens and underscores.")
	}
	if !slices.Contains(buckets, in.Bucket) {
		return httpx.Invalid("bucket is not known.")
	}
	ctx, admin := r.Context(), auth.From(r).UserID
	var id string
	err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `SET LOCAL statement_timeout = '110s'`); err != nil {
			return err
		}
		// Nothing may reserve a sentence or pin a group while this export does.
		if err := lockSplits(ctx, tx); err != nil {
			return err
		}
		items, excluded, err := selectExport(ctx, tx, in)
		if err != nil {
			return err
		}
		if len(items) == 0 {
			return httpx.Fail(http.StatusConflict, "nothing_to_export", "No sentence is eligible for this export.")
		}

		manifest := translitManifest{Name: in.Name, DatasetVersion: in.DatasetVersion, Bucket: in.Bucket, ItemCount: len(items),
			SplitCounts:  map[string]int{splitTrain: 0, splitValidation: 0, splitEvaluation: 0},
			StatusCounts: map[string]int{}, ExcludedCounts: excluded, BucketCounts: map[string]int{}, Licenses: map[string]int{}, Note: exportNote}
		var jsonl bytes.Buffer
		payloads := make([][]byte, len(items))
		groups := map[string]bool{}
		for n := range items {
			i := &items[n]
			if payloads[n], err = canonicalJSON(i); err != nil {
				return err
			}
			jsonl.Write(payloads[n])
			jsonl.WriteByte('\n')
			manifest.SplitCounts[i.Split]++
			manifest.StatusCounts[i.VerificationStatus]++
			manifest.BucketCounts[i.Bucket]++
			manifest.Licenses[i.License]++
			groups[i.SentenceGroupID] = true
		}
		manifest.GroupCount, manifest.ItemsSHA256 = len(groups), hashHex(jsonl.String())
		createdAt := time.Now().UTC().Truncate(time.Second)
		manifest.CreatedAt = createdAt.Format(time.RFC3339)
		if err := tx.QueryRow(ctx, `SELECT COALESCE(MAX(version), 0) + 1 FROM translit_dataset_exports WHERE name = $1`,
			in.Name).Scan(&manifest.Version); err != nil {
			return err
		}
		encoded, err := canonicalJSON(manifest)
		if err != nil {
			return err
		}
		if err := tx.QueryRow(ctx, `INSERT INTO translit_dataset_exports (name, version, dataset_version, bucket, filters, item_count,
				group_count, split_counts, status_counts, excluded_counts, items_sha256, manifest_sha256, created_by, created_at)
			VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14) RETURNING id`,
			manifest.Name, manifest.Version, manifest.DatasetVersion, manifest.Bucket,
			map[string]any{"bucketCounts": manifest.BucketCounts, "licenses": manifest.Licenses}, manifest.ItemCount, manifest.GroupCount,
			manifest.SplitCounts, manifest.StatusCounts, manifest.ExcludedCounts, manifest.ItemsSHA256, hashHex(string(encoded)),
			admin, createdAt).Scan(&id); err != nil {
			return err
		}
		inserts := &pgx.Batch{}
		ids := make([]string, len(items))
		for n, i := range items {
			ids[n] = i.ID
			inserts.Queue(`INSERT INTO translit_dataset_export_items
				(export_id, sentence_id, sentence_group_id, split, verification_status, payload, content_sha256)
				VALUES ($1, $2, $3, $4, $5, $6, $7)`,
				id, i.ID, i.SentenceGroupID, i.Split, i.VerificationStatus, payloads[n], hashHex(string(payloads[n])))
		}
		if err := tx.SendBatch(ctx, inserts).Close(); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE translit_sentences s SET dataset_split = g.split FROM translit_group_splits g
			WHERE g.sentence_group_id = s.sentence_group_id AND s.id = ANY($1::uuid[]) AND s.dataset_split <> g.split`, ids); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "translit.export.seal", "translit_dataset_export", id, map[string]any{
			"name": in.Name, "version": manifest.Version, "items": manifest.ItemCount, "splits": manifest.SplitCounts, "excluded": excluded})
	})
	if err != nil {
		return err
	}
	var export json.RawMessage
	if err := s.Store.QueryRow(ctx, `SELECT `+exportJSON+` FROM translit_dataset_exports WHERE id = $1`, id).Scan(&export); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusCreated, map[string]any{"export": export})
}

const exportJSON = `jsonb_build_object('id', id, 'name', name, 'version', version, 'datasetVersion', dataset_version, 'bucket', bucket,
	'itemCount', item_count, 'groupCount', group_count, 'splitCounts', split_counts, 'statusCounts', status_counts,
	'excludedCounts', excluded_counts, 'itemsSha256', items_sha256, 'manifestSha256', manifest_sha256, 'createdAt', created_at)`

// AdminListExports answers GET /admin/translit/exports, newest first.
func (s *Service) AdminListExports(w http.ResponseWriter, r *http.Request) error {
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	rows, err := s.Store.Query(r.Context(), `SELECT `+exportJSON+` FROM translit_dataset_exports
		ORDER BY created_at DESC, version DESC, id LIMIT $1 OFFSET $2`, limit+1, offset)
	if err != nil {
		return err
	}
	exports, err := pgx.CollectRows(rows, pgx.RowTo[json.RawMessage])
	if err != nil {
		return err
	}
	next := httpx.NextCursor(offset, limit, len(exports))
	return httpx.JSON(w, http.StatusOK, map[string]any{"exports": exports[:min(limit, len(exports))], "nextCursor": next})
}

// AdminDownloadExport answers GET /admin/translit/exports/{id}/download. An export never changes,
// but what has since been rejected, reported or held out is left out of every download.
func (s *Service) AdminDownloadExport(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	format := r.URL.Query().Get("format")
	if format == "" {
		format = "jsonl"
	}
	if !slices.Contains(exportFormats, format) {
		return httpx.Invalid("format must be jsonl, tsv, hf_metadata or manifest.")
	}
	ctx, admin := r.Context(), auth.From(r).UserID
	manifest := translitManifest{Note: exportNote}
	var createdAt time.Time
	var manifestSHA string
	var filters struct {
		BucketCounts map[string]int `json:"bucketCounts"`
		Licenses     map[string]int `json:"licenses"`
	}
	err = s.Store.QueryRow(ctx, `SELECT name, version, dataset_version, bucket, filters, item_count, group_count, split_counts,
			status_counts, excluded_counts, items_sha256, manifest_sha256, created_at
		FROM translit_dataset_exports WHERE id = $1`, id).
		Scan(&manifest.Name, &manifest.Version, &manifest.DatasetVersion, &manifest.Bucket, &filters, &manifest.ItemCount,
			&manifest.GroupCount, &manifest.SplitCounts, &manifest.StatusCounts, &manifest.ExcludedCounts, &manifest.ItemsSHA256,
			&manifestSHA, &createdAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return httpx.NotFound()
	}
	if err != nil {
		return err
	}
	manifest.BucketCounts, manifest.Licenses = filters.BucketCounts, filters.Licenses
	manifest.CreatedAt = createdAt.UTC().Format(time.RFC3339)
	if encoded, err := canonicalJSON(manifest); err != nil || hashHex(string(encoded)) != manifestSHA {
		return errors.Join(err, fmt.Errorf("translit export %s does not match its manifest checksum", id))
	}

	items, removed := []exportItem{}, []string{}
	var jsonl bytes.Buffer
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		items, removed = items[:0], removed[:0]
		jsonl.Reset()
		if _, err := tx.Exec(ctx, `SET LOCAL statement_timeout = '110s'`); err != nil {
			return err
		}
		held, err := loadHeld(ctx, tx)
		if err != nil {
			return err
		}
		rows, err := tx.Query(ctx, `SELECT i.payload, i.content_sha256,
				s.verification_status NOT IN ('QUARANTINED', 'REJECTED') AND (NOT s.moderation_flagged OR s.moderation_cleared_at IS NOT NULL)
			FROM translit_dataset_export_items i JOIN translit_sentences s ON s.id = i.sentence_id
			WHERE i.export_id = $1 ORDER BY i.sentence_id`, id)
		if err != nil {
			return err
		}
		defer rows.Close()
		for rows.Next() {
			var raw []byte
			var sealedSHA string
			var live bool
			if err := rows.Scan(&raw, &sealedSHA, &live); err != nil {
				return err
			}
			var i exportItem
			if err := json.Unmarshal(raw, &i); err != nil {
				return err
			}
			if !live || heldOut(held, append(i.texts(), i.RomanText)...) {
				removed = append(removed, i.ID)
				continue
			}
			payload, err := canonicalJSON(&i)
			if err != nil {
				return err
			}
			if hashHex(string(payload)) != sealedSHA {
				return fmt.Errorf("translit export %s: item %s does not match its checksum", id, i.ID)
			}
			jsonl.Write(payload)
			jsonl.WriteByte('\n')
			items = append(items, i)
		}
		return rows.Err()
	}); err != nil {
		return err
	}
	if err := store.Audit(ctx, s.Store, &admin, "admin", "translit.export.download", "translit_dataset_export", id,
		map[string]any{"format": format, "items": len(items), "removed": len(removed)}); err != nil {
		return err
	}

	base := manifest.Name + "-v" + strconv.Itoa(manifest.Version)
	w.Header().Set("X-Manifest-SHA256", manifestSHA)
	attach := func(contentType, filename string, body []byte) error {
		w.Header().Set("Content-Type", contentType)
		w.Header().Set("Content-Disposition", `attachment; filename="`+filename+`"`)
		_, err := w.Write(body)
		return err
	}
	switch format {
	case "manifest":
		// manifest is what was sealed; current is what a download holds today.
		return httpx.JSON(w, http.StatusOK, map[string]any{
			"manifest": manifest, "manifestSha256": manifestSHA, "removed": removed,
			"current": map[string]any{"itemCount": len(items), "jsonlSha256": hashHex(jsonl.String())},
		})
	case "tsv":
		return attach("text/tab-separated-values; charset=utf-8", base+".tsv", exportTSV(items))
	case "hf_metadata":
		body, err := huggingFace(items)
		if err != nil {
			return err
		}
		return attach("application/x-ndjson; charset=utf-8", "metadata.jsonl", body)
	}
	return attach("application/x-ndjson; charset=utf-8", base+".jsonl", jsonl.Bytes())
}

// tsvCell keeps a value on its line and in its column.
var tsvCell = strings.NewReplacer("\t", " ", "\n", " ", "\r", " ")

func exportTSV(items []exportItem) []byte {
	var out bytes.Buffer
	row := func(cells ...string) {
		for n, cell := range cells {
			if n > 0 {
				out.WriteByte('\t')
			}
			out.WriteString(tsvCell.Replace(cell))
		}
		out.WriteByte('\n')
	}
	row("id", "sentence_group_id", "split", "bucket", "roman_text", "unicode_text", "alternative_unicode_targets",
		"alternative_roman_variants", "corrected_grammar_text", "category", "register", "difficulty", "has_code_mix",
		"has_intentional_typo", "is_ambiguous", "verification_status", "human_verified", "license", "dataset_version")
	for _, i := range items {
		variants := make([]string, len(i.AlternativeRomanVariants))
		for n, v := range i.AlternativeRomanVariants {
			variants[n] = v.Roman
		}
		grammar := ""
		if i.CorrectedGrammarText != nil {
			grammar = *i.CorrectedGrammarText
		}
		row(i.ID, i.SentenceGroupID, i.Split, i.Bucket, i.RomanText, i.UnicodeText, strings.Join(i.AlternativeUnicodeTargets, " | "),
			strings.Join(variants, " | "), grammar, i.Category, i.Register, i.Difficulty, strconv.FormatBool(i.HasCodeMix),
			strconv.FormatBool(i.HasIntentionalTypo), strconv.FormatBool(i.IsAmbiguous), i.VerificationStatus,
			strconv.FormatBool(i.HumanVerified), i.License, i.DatasetVersion)
	}
	return out.Bytes()
}

// huggingFace writes a metadata.jsonl with one training example per line.
func huggingFace(items []exportItem) ([]byte, error) {
	var out bytes.Buffer
	for _, i := range items {
		line, err := canonicalJSON(struct {
			ID                 string   `json:"id"`
			GroupID            string   `json:"group_id"`
			Split              string   `json:"split"`
			Bucket             string   `json:"bucket"`
			Input              string   `json:"input"`
			Target             string   `json:"target"`
			AlternativeTargets []string `json:"alternative_targets"`
			Category           string   `json:"category"`
			VerificationStatus string   `json:"verification_status"`
			HumanVerified      bool     `json:"human_verified"`
			License            string   `json:"license"`
		}{i.ID, i.SentenceGroupID, i.Split, i.Bucket, i.RomanText, i.UnicodeText, i.AlternativeUnicodeTargets, i.Category,
			i.VerificationStatus, i.HumanVerified, i.License})
		if err != nil {
			return nil, err
		}
		out.Write(line)
		out.WriteByte('\n')
	}
	return out.Bytes(), nil
}
