package voice

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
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

	// trainPercent of the speakers go to train and the others to validation.
	trainPercent = 85
	// voiceSplitSalt is public; it only has to be stable, since a speaker is assigned once for ever.
	voiceSplitSalt = "akshar-voice-split-v1"

	exportLicense = "per-recording-consent"
	exportNote    = "Speakers never appear in two splits. The same sentence may be read by speakers of different splits."
)

var (
	exportNameRe    = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{1,63}$`)
	exportVersionRe = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$`)
	exportFormats   = []string{"jsonl", "tsv", "hf_metadata", "manifest"}
)

// speakerKey names a speaker in the split registry without naming the account. It uses no
// secret: were one rotated, every speaker would look new and could change split.
func speakerKey(userID, guestHash *string) string {
	owner := ""
	switch {
	case userID != nil:
		owner = "user:" + *userID
	case guestHash != nil:
		owner = "guest:" + *guestHash
	}
	return hexSum([]byte("akshar-voice-speaker-v1\x00" + owner))
}

func hexSum(b []byte) string {
	sum := sha256.Sum256(b)
	return hex.EncodeToString(sum[:])
}

// trainingSplit is where a speaker of training data belongs, from a salted hash.
func trainingSplit(key string) string {
	sum := sha256.Sum256([]byte(voiceSplitSalt + "\x00" + key))
	if binary.BigEndian.Uint32(sum[:4])%100 < trainPercent {
		return splitTrain
	}
	return splitValidation
}

type exportQuality struct {
	RMSDBFS         *float64        `json:"rmsDbfs"`
	PeakDBFS        *float64        `json:"peakDbfs"`
	NoiseFloorDBFS  *float64        `json:"noiseFloorDbfs"`
	SNRDB           *float64        `json:"snrDb"`
	ClippedRatio    *float64        `json:"clippedRatio"`
	VoicedRatio     *float64        `json:"voicedRatio"`
	OverlapRisk     *float64        `json:"overlapRisk"`
	Flags           json.RawMessage `json:"flags"`
	PositiveReviews int             `json:"positiveReviews"`
}

type exportConsent struct {
	TrainingEval   bool   `json:"trainingEval"`
	PublicDataset  bool   `json:"publicDataset"`
	Attribution    bool   `json:"attribution"`
	ConsentVersion string `json:"consentVersion"`
}

// exportItem is one line of an export. It holds no account, e-mail or storage key.
type exportItem struct {
	AnonymousRecordingID    string            `json:"anonymousRecordingId"`
	AnonymousSpeakerID      string            `json:"anonymousSpeakerId"`
	Split                   string            `json:"split"`
	AudioFile               string            `json:"audioFile"`
	AudioPath               string            `json:"audioPath"`
	OriginalTranscript      string            `json:"originalTranscript"`
	FinalVerifiedTranscript string            `json:"finalVerifiedTranscript"`
	DurationMs              int               `json:"durationMs"`
	SampleRate              int               `json:"sampleRate"`
	Language                string            `json:"language"`
	RecordingMode           string            `json:"recordingMode"`
	PromptCategory          string            `json:"promptCategory"`
	DialectMetadata         map[string]string `json:"dialectMetadata"`
	QualityMetrics          exportQuality     `json:"qualityMetrics"`
	VerificationStatus      string            `json:"verificationStatus"`
	ConsentEligibility      exportConsent     `json:"consentEligibility"`
	License                 string            `json:"license"`
	DatasetVersion          string            `json:"datasetVersion"`
	AudioSHA256             string            `json:"audioSha256"`
}

// voiceManifest describes a sealed export. Every field is stored, so that a download rebuilds the
// same bytes and the same checksum.
type voiceManifest struct {
	Name              string         `json:"name"`
	Version           int            `json:"version"`
	DatasetVersion    string         `json:"datasetVersion"`
	IncludePublicOnly bool           `json:"includePublicOnly"`
	IncludeEvaluation bool           `json:"includeEvaluation"`
	ItemCount         int            `json:"itemCount"`
	TotalDurationMs   int64          `json:"totalDurationMs"`
	Splits            map[string]int `json:"splits"`
	ItemsSHA256       string         `json:"itemsSha256"`
	License           string         `json:"license"`
	CreatedAt         string         `json:"createdAt"`
	Note              string         `json:"note"`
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

// candidate is a recording that consent and state allow into an export.
type candidate struct {
	recordingID       string
	userID, guestHash *string
	expected, kind    string
	public            bool
	item              exportItem
}

// exportCandidates reads the decided recordings, evaluation first and otherwise oldest first, so
// that of two equal files the evaluation copy, or else the older one, is kept.
func exportCandidates(ctx context.Context, tx pgx.Tx) ([]candidate, error) {
	rows, err := tx.Query(ctx, `SELECT v.id, v.user_id, v.contributor_hash, COALESCE(v.expected_transcript, ''), COALESCE(t.payload->>'kind', ''),
			c.allow_public_dataset AND NOT `+withdrawn("withdraw_public")+`,
			c.allow_attribution AND NOT `+withdrawn("withdraw_attribution")+`, c.version_id,
			COALESCE(NULLIF(v.contributor_transcript, ''), v.expected_transcript, ''), COALESCE(`+activeTranscript+`, ''),
			COALESCE(v.duration_ms, 0), COALESCE(v.sample_rate, 0), v.recording_mode, v.prompt_category, v.speaker_metadata,
			v.rms_dbfs, v.peak_dbfs, v.noise_floor_dbfs, v.snr_db, v.clipped_ratio, v.voiced_ratio, v.overlap_risk, v.quality_flags,
			(SELECT COUNT(*) FROM voice_verifications x WHERE x.recording_id = v.id AND x.transcript_revision = v.active_transcript_revision
				AND x.invalidated_at IS NULL AND x.verdict = 'exact_match'),
			v.lifecycle_state, COALESCE(v.pcm_sha256, '')
		FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id JOIN lab_tasks t ON t.id = v.task_id
		WHERE v.state = 'stored' AND v.lifecycle_state IN ('TRAINING_APPROVED', 'EVALUATION_RESERVED')
		  AND c.allow_training_eval AND NOT `+consentWithdrawn+` AND (NOT v.moderation_flagged OR v.moderation_cleared_at IS NOT NULL)
		ORDER BY (v.lifecycle_state = 'EVALUATION_RESERVED') DESC, v.created_at, v.id`)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, func(row pgx.CollectableRow) (candidate, error) {
		var c candidate
		i := &c.item
		q := &i.QualityMetrics
		err := row.Scan(&c.recordingID, &c.userID, &c.guestHash, &c.expected, &c.kind, &c.public, &i.ConsentEligibility.Attribution,
			&i.ConsentEligibility.ConsentVersion, &i.OriginalTranscript, &i.FinalVerifiedTranscript, &i.DurationMs, &i.SampleRate,
			&i.RecordingMode, &i.PromptCategory, &i.DialectMetadata, &q.RMSDBFS, &q.PeakDBFS, &q.NoiseFloorDBFS, &q.SNRDB,
			&q.ClippedRatio, &q.VoicedRatio, &q.OverlapRisk, &q.Flags, &q.PositiveReviews, &i.VerificationStatus, &i.AudioSHA256)
		i.ConsentEligibility.TrainingEval, i.ConsentEligibility.PublicDataset = true, c.public
		return c, err
	})
}

func spokenLanguage(transcript, kind string) string {
	switch {
	case nepali.HasDevanagari(transcript):
		return "ne"
	case kind == "english":
		return "en"
	}
	return "und"
}

// pinSpeakers records the split of every speaker not yet in the registry and returns the whole
// registry. A row, once written, never changes.
func pinSpeakers(ctx context.Context, tx pgx.Tx, wanted map[string]string) (map[string]string, error) {
	if len(wanted) > 0 {
		keys, splits := make([]string, 0, len(wanted)), make([]string, 0, len(wanted))
		for key, split := range wanted {
			keys, splits = append(keys, key), append(splits, split)
		}
		if _, err := tx.Exec(ctx, `INSERT INTO voice_speaker_splits (speaker_key, split)
			SELECT * FROM unnest($1::text[], $2::text[]) ON CONFLICT (speaker_key) DO NOTHING`, keys, splits); err != nil {
			return nil, err
		}
	}
	rows, err := tx.Query(ctx, `SELECT speaker_key, split FROM voice_speaker_splits`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	pinned := map[string]string{}
	for rows.Next() {
		var key, split string
		if err := rows.Scan(&key, &split); err != nil {
			return nil, err
		}
		pinned[key] = split
	}
	return pinned, rows.Err()
}

type exportRequest struct {
	Name              string `json:"name"`
	DatasetVersion    string `json:"datasetVersion"`
	IncludePublicOnly bool   `json:"includePublicOnly"`
	IncludeEvaluation bool   `json:"includeEvaluation"`
}

// AdminCreateExport answers POST /admin/voice/exports: select, split and seal in one transaction.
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
	ctx, admin := r.Context(), auth.From(r).UserID
	var id string
	// Why recordings that consent and state allow were still left out.
	excluded := map[string]int{"speakerSplitConflict": 0, "duplicateAudio": 0, "heldOutText": 0, "notPublic": 0, "noTranscript": 0}
	err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `SET LOCAL statement_timeout = '110s'`); err != nil {
			return err
		}
		// One export at a time, or two could disagree about a new speaker's split.
		if _, err := tx.Exec(ctx, `SET LOCAL lock_timeout = '60s'`); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock(hashtext('akshar-voice-export'))`); err != nil {
			return err
		}
		candidates, err := exportCandidates(ctx, tx)
		if err != nil {
			return err
		}
		rows, err := tx.Query(ctx, `SELECT group_key FROM eval_exclusions`)
		if err != nil {
			return err
		}
		groups, err := pgx.CollectRows(rows, pgx.RowTo[string])
		if err != nil {
			return err
		}
		held := map[string]bool{}
		for _, group := range groups {
			held[group] = true
		}

		// Evaluation comes first in the list, so its claim on a speaker wins over training, and it
		// is made even when this export leaves evaluation out.
		wanted := map[string]string{}
		for _, c := range candidates {
			key := speakerKey(c.userID, c.guestHash)
			if _, ok := wanted[key]; ok {
				continue
			}
			if c.item.VerificationStatus == stateEvaluation {
				wanted[key] = splitEvaluation
			} else {
				wanted[key] = trainingSplit(key)
			}
		}
		pinned, err := pinSpeakers(ctx, tx, wanted)
		if err != nil {
			return err
		}

		manifest := voiceManifest{Name: in.Name, DatasetVersion: in.DatasetVersion, IncludePublicOnly: in.IncludePublicOnly,
			IncludeEvaluation: in.IncludeEvaluation, Splits: map[string]int{splitTrain: 0, splitValidation: 0, splitEvaluation: 0},
			License: exportLicense, Note: exportNote}
		var jsonl bytes.Buffer
		inserts := &pgx.Batch{}
		type sealedItem struct {
			candidate
			payload []byte
		}
		var items []sealedItem
		seen := map[string]bool{}
		for _, c := range candidates {
			i := &c.item
			evaluation := i.VerificationStatus == stateEvaluation
			if seen[i.AudioSHA256] {
				excluded["duplicateAudio"]++
				continue
			}
			key := speakerKey(c.userID, c.guestHash)
			i.Split = pinned[key]
			if evaluation != (i.Split == splitEvaluation) {
				excluded["speakerSplitConflict"]++
				continue
			}
			if evaluation && !in.IncludeEvaluation {
				seen[i.AudioSHA256] = true // the same audio must not enter training either
				continue
			}
			if i.FinalVerifiedTranscript == "" {
				excluded["noTranscript"]++
				continue
			}
			if !evaluation && slices.ContainsFunc([]string{i.FinalVerifiedTranscript, i.OriginalTranscript, c.expected}, func(text string) bool {
				return text != "" && held[nepali.GroupKey(text)]
			}) {
				excluded["heldOutText"]++
				continue
			}
			if in.IncludePublicOnly && !c.public {
				if evaluation {
					seen[i.AudioSHA256] = true
				}
				excluded["notPublic"]++
				continue
			}
			seen[i.AudioSHA256] = true

			// Stable within a dataset name, unrelated between two of them.
			pseudonym := func(purpose, value string) string {
				return hex.EncodeToString(auth.MAC(s.Cfg.AuthSecret, purpose, in.Name+"\x00"+value))[:24]
			}
			i.AnonymousRecordingID = "rec_" + pseudonym("voice-export-recording", c.recordingID)
			i.AnonymousSpeakerID = "spk_" + pseudonym("voice-export-speaker", key)
			i.AudioFile = "audio/" + i.Split + "/" + i.AnonymousRecordingID + ".wav"
			i.AudioPath = "/api/v1/mod/recordings/" + c.recordingID + "/audio"
			i.Language = spokenLanguage(i.FinalVerifiedTranscript, c.kind)
			i.License, i.DatasetVersion = exportLicense, in.DatasetVersion
			payload, err := i.encode()
			if err != nil {
				return err
			}
			items = append(items, sealedItem{c, payload})
			manifest.Splits[i.Split]++
			manifest.TotalDurationMs += int64(i.DurationMs)
		}
		if len(items) == 0 {
			return httpx.Fail(http.StatusConflict, "nothing_to_export", "No approved recording is eligible for this export.")
		}
		slices.SortFunc(items, func(a, b sealedItem) int {
			return strings.Compare(a.item.AnonymousRecordingID, b.item.AnonymousRecordingID)
		})
		for _, it := range items {
			jsonl.Write(it.payload)
			jsonl.WriteByte('\n')
		}

		createdAt := time.Now().UTC().Truncate(time.Second)
		manifest.ItemCount, manifest.ItemsSHA256 = len(items), hexSum(jsonl.Bytes())
		manifest.CreatedAt = createdAt.Format(time.RFC3339)
		if err := tx.QueryRow(ctx, `SELECT COALESCE(MAX(version), 0) + 1 FROM voice_dataset_exports WHERE name = $1`,
			in.Name).Scan(&manifest.Version); err != nil {
			return err
		}
		encoded, err := canonicalJSON(manifest)
		if err != nil {
			return err
		}
		if err := tx.QueryRow(ctx, `INSERT INTO voice_dataset_exports (name, version, dataset_version, include_public_only, include_evaluation,
				status, item_count, total_duration_ms, splits, manifest_sha256, items_sha256, created_by, created_at)
			VALUES ($1, $2, $3, $4, $5, 'sealed', $6, $7, $8, $9, $10, $11, $12) RETURNING id`,
			manifest.Name, manifest.Version, manifest.DatasetVersion, manifest.IncludePublicOnly, manifest.IncludeEvaluation,
			manifest.ItemCount, manifest.TotalDurationMs, manifest.Splits, hexSum(encoded), manifest.ItemsSHA256, admin, createdAt).Scan(&id); err != nil {
			return err
		}
		for _, it := range items {
			inserts.Queue(`INSERT INTO voice_dataset_export_items
				(export_id, recording_id, anonymous_speaker_id, split, pcm_sha256, payload, content_sha256) VALUES ($1, $2, $3, $4, $5, $6, $7)`,
				id, it.recordingID, it.item.AnonymousSpeakerID, it.item.Split, it.item.AudioSHA256, it.payload, hexSum(it.payload))
		}
		if err := tx.SendBatch(ctx, inserts).Close(); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "voice.export.seal", "voice_dataset_export", id, map[string]any{
			"name": in.Name, "version": manifest.Version, "items": manifest.ItemCount, "splits": manifest.Splits, "excluded": excluded})
	})
	if err != nil {
		return err
	}
	var export json.RawMessage
	if err := s.Store.QueryRow(ctx, `SELECT `+exportJSON+` FROM voice_dataset_exports WHERE id = $1`, id).Scan(&export); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusCreated, map[string]any{"export": export, "excluded": excluded})
}

// encode settles the parts that jsonb may write differently, so that hashing before storing and
// after reading back agree.
func (i *exportItem) encode() ([]byte, error) {
	var flags []string
	if len(i.QualityMetrics.Flags) > 0 {
		if err := json.Unmarshal(i.QualityMetrics.Flags, &flags); err != nil {
			return nil, err
		}
	}
	if flags == nil {
		flags = []string{}
	}
	encoded, err := canonicalJSON(flags)
	if err != nil {
		return nil, err
	}
	i.QualityMetrics.Flags = encoded
	if i.DialectMetadata == nil {
		i.DialectMetadata = map[string]string{}
	}
	return canonicalJSON(i)
}

const exportJSON = `jsonb_build_object('id', id, 'name', name, 'version', version, 'datasetVersion', dataset_version,
	'includePublicOnly', include_public_only, 'includeEvaluation', include_evaluation, 'status', status, 'itemCount', item_count,
	'totalDurationMs', total_duration_ms, 'splits', splits, 'manifestSha256', manifest_sha256, 'itemsSha256', items_sha256,
	'createdAt', created_at)`

// AdminListExports answers GET /admin/voice/exports, newest first.
func (s *Service) AdminListExports(w http.ResponseWriter, r *http.Request) error {
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	rows, err := s.Store.Query(r.Context(), `SELECT `+exportJSON+` FROM voice_dataset_exports
		ORDER BY created_at DESC, id LIMIT $1 OFFSET $2`, limit+1, offset)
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

// AdminDownloadExport answers GET /admin/voice/exports/{id}/download. An export never changes, but
// what has since been deleted, withdrawn or decided otherwise is left out of every download.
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
	manifest := voiceManifest{License: exportLicense, Note: exportNote}
	var createdAt time.Time
	var manifestSHA string
	err = s.Store.QueryRow(ctx, `SELECT name, version, dataset_version, include_public_only, include_evaluation, item_count,
			total_duration_ms, splits, items_sha256, manifest_sha256, created_at
		FROM voice_dataset_exports WHERE id = $1 AND status = 'sealed'`, id).
		Scan(&manifest.Name, &manifest.Version, &manifest.DatasetVersion, &manifest.IncludePublicOnly, &manifest.IncludeEvaluation,
			&manifest.ItemCount, &manifest.TotalDurationMs, &manifest.Splits, &manifest.ItemsSHA256, &manifestSHA, &createdAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return httpx.NotFound()
	}
	if err != nil {
		return err
	}
	manifest.CreatedAt = createdAt.UTC().Format(time.RFC3339)
	if encoded, err := canonicalJSON(manifest); err != nil || hexSum(encoded) != manifestSHA {
		return errors.Join(err, fmt.Errorf("voice export %s does not match its manifest checksum", id))
	}

	items, removed := []exportItem{}, []string{}
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `SET LOCAL statement_timeout = '110s'`); err != nil {
			return err
		}
		rows, err := tx.Query(ctx, `SELECT i.payload, i.content_sha256,
			v.state = 'stored' AND v.lifecycle_state = COALESCE(i.payload->>'verificationStatus', '') AND c.allow_training_eval
				AND NOT `+consentWithdrawn+` AND (NOT v.moderation_flagged OR v.moderation_cleared_at IS NOT NULL),
			c.allow_public_dataset AND NOT `+withdrawn("withdraw_public")+`,
			c.allow_attribution AND NOT `+withdrawn("withdraw_attribution")+`
		FROM voice_dataset_export_items i JOIN voice_recordings v ON v.id = i.recording_id JOIN voice_consents c ON c.id = v.consent_id
		WHERE i.export_id = $1 ORDER BY i.payload->>'anonymousRecordingId' COLLATE "C"`, id)
		if err != nil {
			return err
		}
		defer rows.Close()
		for rows.Next() {
			var raw []byte
			var sealedSHA string
			var live, public, attribution bool
			if err := rows.Scan(&raw, &sealedSHA, &live, &public, &attribution); err != nil {
				return err
			}
			var i exportItem
			if err := json.Unmarshal(raw, &i); err != nil {
				return err
			}
			if !live || (manifest.IncludePublicOnly && !public) {
				removed = append(removed, i.AnonymousRecordingID)
				continue
			}
			payload, err := i.encode()
			if err != nil {
				return err
			}
			if hexSum(payload) != sealedSHA {
				return fmt.Errorf("voice export %s: item %s does not match its checksum", id, i.AnonymousRecordingID)
			}
			i.ConsentEligibility.PublicDataset, i.ConsentEligibility.Attribution = public, attribution
			items = append(items, i)
		}
		return rows.Err()
	}); err != nil {
		return err
	}

	var jsonl bytes.Buffer
	splits := map[string]int{splitTrain: 0, splitValidation: 0, splitEvaluation: 0}
	for n := range items {
		payload, err := items[n].encode()
		if err != nil {
			return err
		}
		jsonl.Write(payload)
		jsonl.WriteByte('\n')
		splits[items[n].Split]++
	}
	if err := store.Audit(ctx, s.Store, &admin, "admin", "voice.export.download", "voice_dataset_export", id,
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
			"manifest": manifest, "manifestSha256": manifestSHA, "splits": manifest.Splits, "removed": removed,
			"current": map[string]any{"itemCount": len(items), "splits": splits, "jsonlSha256": hexSum(jsonl.Bytes())},
		})
	case "tsv":
		return attach("text/tab-separated-values; charset=utf-8", base+".tsv", exportTSV(items))
	case "hf_metadata":
		body, err := huggingFace(items)
		if err != nil {
			return err
		}
		// The audiofolder loader looks for exactly this name.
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
	number := func(v *float64) string {
		if v == nil {
			return ""
		}
		return strconv.FormatFloat(*v, 'g', 6, 64)
	}
	row("anonymous_recording_id", "anonymous_speaker_id", "split", "audio_file", "audio_path", "original_transcript",
		"final_verified_transcript", "duration_ms", "sample_rate", "language", "recording_mode", "prompt_category",
		"province", "dialect_accent", "native_language", "age_range", "gender", "recording_environment",
		"snr_db", "rms_dbfs", "peak_dbfs", "noise_floor_dbfs", "clipped_ratio", "voiced_ratio", "overlap_risk",
		"verification_status", "positive_reviews", "consent_training_eval", "consent_public_dataset", "consent_attribution",
		"consent_version", "license", "dataset_version", "audio_sha256")
	for _, i := range items {
		q, c, d := i.QualityMetrics, i.ConsentEligibility, i.DialectMetadata
		row(i.AnonymousRecordingID, i.AnonymousSpeakerID, i.Split, i.AudioFile, i.AudioPath, i.OriginalTranscript,
			i.FinalVerifiedTranscript, strconv.Itoa(i.DurationMs), strconv.Itoa(i.SampleRate), i.Language, i.RecordingMode, i.PromptCategory,
			d["province"], d["dialectAccent"], d["nativeLanguage"], d["ageRange"], d["gender"], d["recordingEnvironment"],
			number(q.SNRDB), number(q.RMSDBFS), number(q.PeakDBFS), number(q.NoiseFloorDBFS), number(q.ClippedRatio), number(q.VoicedRatio),
			number(q.OverlapRisk), i.VerificationStatus, strconv.Itoa(q.PositiveReviews), strconv.FormatBool(c.TrainingEval),
			strconv.FormatBool(c.PublicDataset), strconv.FormatBool(c.Attribution), c.ConsentVersion, i.License, i.DatasetVersion, i.AudioSHA256)
	}
	return out.Bytes()
}

// huggingFace writes the metadata.jsonl of an audiofolder dataset, to lie beside the audio folder.
func huggingFace(items []exportItem) ([]byte, error) {
	var out bytes.Buffer
	for _, i := range items {
		line, err := canonicalJSON(struct {
			FileName      string `json:"file_name"`
			Transcription string `json:"transcription"`
			SpeakerID     string `json:"speaker_id"`
			Split         string `json:"split"`
			DurationMs    int    `json:"duration_ms"`
			Dialect       string `json:"dialect"`
			License       string `json:"license"`
		}{i.AudioFile, i.FinalVerifiedTranscript, i.AnonymousSpeakerID, i.Split, i.DurationMs, i.DialectMetadata["dialectAccent"], i.License})
		if err != nil {
			return nil, err
		}
		out.Write(line)
		out.WriteByte('\n')
	}
	return out.Bytes(), nil
}
