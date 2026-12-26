// Package snapshot builds immutable, reproducible dataset snapshots. Nothing here writes a
// dictionary, weight or engine file.
package snapshot

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"net/http"
	"regexp"
	"slices"
	"strconv"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

// Handlers serves /admin/snapshots.
type Handlers struct{ Store *store.Store }

var (
	nameRe = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{1,63}$`)
	// splitSalt is public; it only has to be stable, since each group is assigned once for ever.
	splitSalt = "akshar-split-v1"
)

const groupingNote = "Near-duplicate grouping does not catch paraphrases; evaluation reports must say so."

// Split assigns a group to train, dev or test (80/10/10) from a salted hash.
func Split(groupKey string) string {
	sum := sha256.Sum256([]byte(splitSalt + "\x00" + groupKey))
	switch n := int(sum[0])<<8 | int(sum[1]); {
	case n%10 < 8:
		return "train"
	case n%10 == 8:
		return "dev"
	}
	return "test"
}

// Filters selects what a snapshot holds.
type Filters struct {
	Modes         []string `json:"modes"`
	IncludeLegacy bool     `json:"includeLegacy"`
	PublicRelease bool     `json:"publicRelease"`
}

type item struct {
	origin, originID string
	submissionID     *string
	revision         int
	groupKey         string
	payload          map[string]any
}

// Manifest describes a sealed snapshot; its SHA-256 is what a pull request cites.
type Manifest struct {
	Name        string         `json:"name"`
	Version     int            `json:"version"`
	Filters     Filters        `json:"filters"`
	ItemCount   int            `json:"itemCount"`
	Splits      map[string]int `json:"splits"`
	ItemsSHA256 string         `json:"itemsSha256"`
	SealedAt    string         `json:"sealedAt"`
	Note        string         `json:"note"`
}

type line struct {
	Origin   string          `json:"origin"`
	ID       string          `json:"id"`
	Revision int             `json:"revision"`
	Split    string          `json:"split"`
	SHA256   string          `json:"sha256"`
	Payload  json.RawMessage `json:"payload"`
}

func canonical(v any) ([]byte, error) {
	// encoding/json writes map keys in sorted order, so equal values give equal bytes.
	var buf bytes.Buffer
	enc := json.NewEncoder(&buf)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(v); err != nil {
		return nil, err
	}
	return bytes.TrimSuffix(buf.Bytes(), []byte("\n")), nil
}

func sum(b []byte) string {
	s := sha256.Sum256(b)
	return hex.EncodeToString(s[:])
}

func labItems(ctx context.Context, tx pgx.Tx, f Filters, salt string) ([]item, error) {
	// Only accepted items with a cleared licence and no open report.
	rows, err := tx.Query(ctx, `SELECT s.id, s.mode, s.revision, s.group_key, s.variety, s.engine_version, s.dataset_version,
			src.licence, `+lab.PayloadSQL+`
		FROM lab_submissions s JOIN lab_sources src ON src.id = s.source_id
		WHERE s.status = 'accepted' AND s.mode = ANY($1) AND s.mode <> 'voice_prompt' AND src.public_export_allowed
		  AND NOT EXISTS (SELECT 1 FROM lab_reports x WHERE x.submission_id = s.id AND x.resolved_at IS NULL)`, f.Modes)
	if err != nil {
		return nil, err
	}
	var items []item
	for rows.Next() {
		var id, mode, groupKey, licence string
		var revision int
		var variety, engine, dataset *string
		var raw []byte
		if err := rows.Scan(&id, &mode, &revision, &groupKey, &variety, &engine, &dataset, &licence, &raw); err != nil {
			return nil, err
		}
		var data map[string]any
		if err := json.Unmarshal(raw, &data); err != nil || data == nil {
			continue // the typed row was purged
		}
		items = append(items, item{origin: "lab", originID: id, submissionID: &id, revision: revision, groupKey: groupKey,
			payload: map[string]any{"mode": mode, "data": data, "variety": variety, "engineVersion": engine,
				"datasetVersion": dataset, "licence": licence}})
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	if !slices.Contains(f.Modes, "voice_prompt") {
		return items, nil
	}

	// Voice is covered by each speaker's own consent, and carries no account identifier: a fresh
	// pseudonym per snapshot, and a name only with the attribution box.
	rows, err = tx.Query(ctx, `SELECT s.id, s.revision, s.group_key, s.variety, p.prompt_text, v.id, v.pcm_sha256,
			v.duration_ms, v.sample_rate, COALESCE(v.user_id::text, 'guest:' || v.contributor_hash),
			CASE WHEN c.allow_attribution AND v.user_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE q.user_id = v.user_id
				AND q.kind = 'withdraw_attribution' AND (q.recording_id IS NULL OR q.recording_id = v.id))
				THEN u.leaderboard_name END,
			COALESCE(t.payload->>'kind', ''), COALESCE(t.payload->>'reference', ''), v.bytes, c.version_id,
			c.allow_public_dataset AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE (
				(v.user_id IS NOT NULL AND q.user_id = v.user_id) OR (v.contributor_hash IS NOT NULL AND q.contributor_hash = v.contributor_hash)
			) AND q.kind = 'withdraw_public' AND (q.recording_id IS NULL OR q.recording_id = v.id))
		FROM lab_submissions s
		JOIN lab_tasks t ON t.id = s.task_id
		JOIN sub_voice_prompt p ON p.submission_id = s.id
		JOIN voice_recordings v ON v.id = p.recording_id
		JOIN voice_consents c ON c.id = v.consent_id
		LEFT JOIN users u ON u.id = v.user_id
		WHERE s.status = 'accepted' AND v.state = 'stored' AND v.lifecycle_state = 'TRAINING_APPROVED' AND c.allow_training_eval
		  AND (NOT $1 OR c.allow_public_dataset)
		  AND NOT EXISTS (SELECT 1 FROM voice_requests q WHERE (
		      (v.user_id IS NOT NULL AND q.user_id = v.user_id) OR (v.contributor_hash IS NOT NULL AND q.contributor_hash = v.contributor_hash)
		  ) AND (q.recording_id IS NULL OR q.recording_id = v.id)
		      AND (q.kind IN ('delete', 'withdraw_training') OR ($1 AND q.kind = 'withdraw_public')))
		  AND NOT EXISTS (SELECT 1 FROM lab_reports x WHERE x.submission_id = s.id AND x.resolved_at IS NULL)`, f.PublicRelease)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var id, groupKey, prompt, recording, pcm, userID, kind, reference, consentVersion string
		var revision, duration, rate, size int
		var variety, credit *string
		var publicAllowed bool
		if err := rows.Scan(&id, &revision, &groupKey, &variety, &prompt, &recording, &pcm, &duration, &rate, &userID, &credit,
			&kind, &reference, &size, &consentVersion, &publicAllowed); err != nil {
			return nil, err
		}
		transcript, language := spoken(kind, prompt, reference)
		// The manifest of one file: how to fetch it and how to check it. The storage key, the file
		// key and the account never leave the service.
		data := map[string]any{"recordingId": recording, "pcmSha256": pcm, "promptText": prompt,
			"promptKind": kind, "transcript": transcript, "language": language,
			"durationMs": duration, "sampleRate": rate, "channels": 1, "encoding": "wav/pcm_s16le", "bytes": size,
			"audioPath":      "/api/v1/mod/recordings/" + recording + "/audio",
			"consentVersion": consentVersion, "allowPublicDataset": publicAllowed,
			"speaker": hex.EncodeToString(auth.MAC([]byte(salt), "speaker", userID))[:12]}
		if f.PublicRelease && credit != nil {
			data["creditName"] = *credit
		}
		items = append(items, item{origin: "lab", originID: id, submissionID: &id, revision: revision, groupKey: groupKey,
			payload: map[string]any{"mode": "voice_prompt", "data": data, "variety": variety, "licence": "per-recording-consent"}})
	}
	return items, rows.Err()
}

// spoken is what the speaker was asked to say: the training transcript of a recording.
func spoken(kind, prompt, reference string) (transcript, language string) {
	switch {
	case reference != "":
		return reference, "ne"
	case kind == "english":
		return prompt, "en"
	case nepali.HasDevanagari(prompt):
		return prompt, "ne"
	}
	return prompt, "und"
}

func legacyItems(ctx context.Context, tx pgx.Tx, f Filters) ([]item, error) {
	var items []item
	collect := func(origin, query string, args ...any) error {
		rows, err := tx.Query(ctx, query, args...)
		if err != nil {
			return err
		}
		defer rows.Close()
		for rows.Next() {
			var id, nepaliText string
			var raw []byte
			if err := rows.Scan(&id, &nepaliText, &raw); err != nil {
				return err
			}
			var data map[string]any
			if err := json.Unmarshal(raw, &data); err != nil {
				return err
			}
			key := nepali.GroupKey(nepaliText)
			if key == "" {
				key = origin + ":" + id
			}
			items = append(items, item{origin: origin, originID: id, revision: 1, groupKey: key,
				payload: map[string]any{"data": data, "licence": "CC0-1.0"}})
		}
		return rows.Err()
	}
	// Legacy contributor handles are never copied.
	if slices.Contains(f.Modes, "transliteration") {
		if err := collect("contributions", `SELECT id, devanagari_text, jsonb_build_object('kind', kind,
				'romanizedInput', romanized_input, 'devanagariText', devanagari_text,
				'alternativeSpellings', alternative_spellings, 'meaningPos', meaning_pos,
				'usageExample', usage_example, 'sentenceTag', sentence_tag)
			FROM contributions WHERE status = 'verified' AND cc0_consent`); err != nil {
			return nil, err
		}
	}
	if slices.Contains(f.Modes, "vocabulary_verify") {
		if err := collect("vocab_items", `SELECT id, word, jsonb_build_object('task', task, 'unit', unit, 'word', word,
				'decision', decision, 'region', region, 'variety', variety)
			FROM vocab_items WHERE status = 'verified' AND cc0_consent AND origin = 'community' AND NOT hidden`); err != nil {
			return nil, err
		}
	}
	return items, nil
}

// Create answers POST /admin/snapshots: build, freeze and seal in one transaction.
func (h *Handlers) Create(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Name          string   `json:"name"`
		Modes         []string `json:"modes"`
		IncludeLegacy bool     `json:"includeLegacy"`
		PublicRelease bool     `json:"publicRelease"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !nameRe.MatchString(in.Name) {
		return httpx.Invalid("name must be lower-case letters, digits and hyphens.")
	}
	if len(in.Modes) == 0 {
		return httpx.Invalid("modes must name at least one mode.")
	}
	for _, mode := range in.Modes {
		if mode != "voice_prompt" && !slices.Contains(lab.TextModes, mode) {
			return httpx.Invalid("modes holds an unknown value.")
		}
	}
	slices.Sort(in.Modes)
	filters := Filters{Modes: slices.Compact(in.Modes), IncludeLegacy: in.IncludeLegacy, PublicRelease: in.PublicRelease}

	ctx, admin := r.Context(), auth.From(r).UserID
	var id, manifestSHA string
	var manifest Manifest
	excluded := 0
	err := h.Store.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `SET LOCAL statement_timeout = '110s'`); err != nil {
			return err
		}
		var version int
		if err := tx.QueryRow(ctx, `INSERT INTO dataset_snapshots (name, version, filters, created_by)
			VALUES ($1, (SELECT COALESCE(MAX(version), 0) + 1 FROM dataset_snapshots WHERE name = $1), $2, $3)
			RETURNING id, version`, in.Name, filters, admin).Scan(&id, &version); err != nil {
			return err
		}
		items, err := labItems(ctx, tx, filters, auth.Random(32))
		if err != nil {
			return err
		}
		if filters.IncludeLegacy {
			legacy, err := legacyItems(ctx, tx, filters)
			if err != nil {
				return err
			}
			items = append(items, legacy...)
		}
		slices.SortFunc(items, func(a, b item) int {
			if a.origin != b.origin {
				return bytes.Compare([]byte(a.origin), []byte(b.origin))
			}
			return bytes.Compare([]byte(a.originID), []byte(b.originID))
		})

		held := map[string]bool{}
		rows, err := tx.Query(ctx, `SELECT group_key FROM eval_exclusions`)
		if err != nil {
			return err
		}
		keys, err := pgx.CollectRows(rows, pgx.RowTo[string])
		if err != nil {
			return err
		}
		for _, k := range keys {
			held[k] = true
		}

		var jsonl bytes.Buffer
		splits := map[string]int{"train": 0, "dev": 0, "test": 0}
		count := 0
		for _, it := range items {
			// Held-out benchmark material stays out altogether; the database also refuses it in train.
			if held[it.groupKey] {
				excluded++
				continue
			}
			if _, err := tx.Exec(ctx, `INSERT INTO lab_split_assignments (group_key, split) VALUES ($1, $2)
				ON CONFLICT (group_key) DO NOTHING`, it.groupKey, Split(it.groupKey)); err != nil {
				return err
			}
			var split string
			if err := tx.QueryRow(ctx, `SELECT split FROM lab_split_assignments WHERE group_key = $1`, it.groupKey).Scan(&split); err != nil {
				return err
			}
			payload, err := canonical(it.payload)
			if err != nil {
				return err
			}
			var stored []byte
			if err := tx.QueryRow(ctx, `INSERT INTO dataset_snapshot_items
				(snapshot_id, origin, origin_id, submission_id, revision, group_key, split, payload, content_sha256)
				VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9) RETURNING payload`,
				id, it.origin, it.originID, it.submissionID, it.revision, it.groupKey, split, payload, sum(payload)).
				Scan(&stored); err != nil {
				return err
			}
			// Hash what a download will read back, not what was sent: jsonb reorders keys.
			if err := writeLine(&jsonl, it.origin, it.originID, it.revision, split, sum(payload), stored); err != nil {
				return err
			}
			splits[split]++
			count++
		}

		sealedAt := time.Now().UTC().Truncate(time.Second)
		manifest = Manifest{Name: in.Name, Version: version, Filters: filters, ItemCount: count, Splits: splits,
			ItemsSHA256: sum(jsonl.Bytes()), SealedAt: sealedAt.Format(time.RFC3339), Note: groupingNote}
		encoded, err := canonical(manifest)
		if err != nil {
			return err
		}
		manifestSHA = sum(encoded)
		if _, err := tx.Exec(ctx, `UPDATE dataset_snapshots SET status = 'sealed', item_count = $2, manifest_sha256 = $3, sealed_at = $4
			WHERE id = $1`, id, count, manifestSHA, sealedAt); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "snapshot.seal", "dataset_snapshot", id,
			map[string]any{"name": in.Name, "version": version, "items": count, "heldOutExcluded": excluded})
	})
	if store.IsUnique(err, "") {
		return httpx.Fail(http.StatusConflict, "duplicate", "A snapshot of that name was just built. Please retry.")
	}
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusCreated, map[string]any{
		"snapshot": map[string]any{"id": id, "manifest": manifest, "manifestSha256": manifestSHA, "heldOutExcluded": excluded},
	})
}

func writeLine(buf *bytes.Buffer, origin, id string, revision int, split, sha string, payload []byte) error {
	var compact bytes.Buffer
	if err := json.Compact(&compact, payload); err != nil {
		return err
	}
	encoded, err := canonical(line{origin, id, revision, split, sha, compact.Bytes()})
	if err != nil {
		return err
	}
	buf.Write(encoded)
	buf.WriteByte('\n')
	return nil
}

// List answers GET /admin/snapshots.
func (h *Handlers) List(w http.ResponseWriter, r *http.Request) error {
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	rows, err := h.Store.Query(r.Context(), `SELECT id, name, version, status, item_count, manifest_sha256, created_at, sealed_at
		FROM dataset_snapshots ORDER BY created_at DESC, id LIMIT $1 OFFSET $2`, limit+1, offset)
	if err != nil {
		return err
	}
	type row struct {
		ID             string     `json:"id"`
		Name           string     `json:"name"`
		Version        int        `json:"version"`
		Status         string     `json:"status"`
		ItemCount      *int       `json:"itemCount"`
		ManifestSHA256 *string    `json:"manifestSha256"`
		CreatedAt      time.Time  `json:"createdAt"`
		SealedAt       *time.Time `json:"sealedAt"`
	}
	items, err := pgx.CollectRows(rows, pgx.RowToStructByPos[row])
	if err != nil {
		return err
	}
	next := httpx.NextCursor(offset, limit, len(items))
	return httpx.JSON(w, http.StatusOK, map[string]any{"items": items[:min(limit, len(items))], "nextCursor": next})
}

// Download answers GET /admin/snapshots/{id}/download: the JSONL, or ?part=manifest. Audio
// deleted since sealing is left out of the JSONL and listed in the manifest part as removed.
func (h *Handlers) Download(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	part := r.URL.Query().Get("part")
	if part != "" && part != "manifest" && part != "data" {
		return httpx.Invalid("part must be data or manifest.")
	}
	ctx, admin := r.Context(), auth.From(r).UserID
	manifest := Manifest{Note: groupingNote}
	var sealedAt time.Time
	var manifestSHA string
	var rawFilters []byte
	err = h.Store.QueryRow(ctx, `SELECT name, version, filters, item_count, manifest_sha256, sealed_at
		FROM dataset_snapshots WHERE id = $1 AND status = 'sealed'`, id).
		Scan(&manifest.Name, &manifest.Version, &rawFilters, &manifest.ItemCount, &manifestSHA, &sealedAt)
	if errors.Is(err, pgx.ErrNoRows) {
		return httpx.NotFound()
	}
	if err != nil {
		return err
	}
	if err := json.Unmarshal(rawFilters, &manifest.Filters); err != nil {
		return err
	}
	rows, err := h.Store.Query(ctx, `SELECT i.origin, i.origin_id, i.revision, i.split, i.content_sha256, i.payload,
			i.payload->>'mode' = 'voice_prompt' AND NOT EXISTS (SELECT 1 FROM voice_recordings v
				WHERE v.id::text = i.payload->'data'->>'recordingId' AND v.state = 'stored')
		FROM dataset_snapshot_items i WHERE i.snapshot_id = $1 ORDER BY i.origin COLLATE "C", i.origin_id COLLATE "C"`, id)
	if err != nil {
		return err
	}
	defer rows.Close()
	var full, served bytes.Buffer
	removed := []string{}
	manifest.Splits = map[string]int{"train": 0, "dev": 0, "test": 0}
	for rows.Next() {
		var origin, originID, split, sha string
		var revision int
		var payload []byte
		var gone *bool
		if err := rows.Scan(&origin, &originID, &revision, &split, &sha, &payload, &gone); err != nil {
			return err
		}
		if err := writeLine(&full, origin, originID, revision, split, sha, payload); err != nil {
			return err
		}
		manifest.Splits[split]++
		if gone != nil && *gone {
			removed = append(removed, originID)
			continue
		}
		if err := writeLine(&served, origin, originID, revision, split, sha, payload); err != nil {
			return err
		}
	}
	if err := rows.Err(); err != nil {
		return err
	}
	// Byte order above, as at sealing.
	manifest.ItemsSHA256 = sum(full.Bytes())
	manifest.SealedAt = sealedAt.UTC().Format(time.RFC3339)
	if err := store.Audit(ctx, h.Store, &admin, "admin", "snapshot.download", "dataset_snapshot", id, nil); err != nil {
		return err
	}
	base := manifest.Name + "-v" + strconv.Itoa(manifest.Version)
	w.Header().Set("X-Manifest-SHA256", manifestSHA)
	if part == "manifest" {
		return httpx.JSON(w, http.StatusOK, map[string]any{"manifest": manifest, "manifestSha256": manifestSHA, "removed": removed})
	}
	w.Header().Set("Content-Type", "application/x-ndjson; charset=utf-8")
	w.Header().Set("Content-Disposition", `attachment; filename="`+base+`.jsonl"`)
	_, err = w.Write(served.Bytes())
	return err
}
