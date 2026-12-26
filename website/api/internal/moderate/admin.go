package moderate

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"regexp"
	"slices"
	"strings"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

var voiceKinds = []string{"nepali_sentence", "numbers_words", "romanized", "english"}

var taskKeyRe = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{1,79}$`)

type prompt struct {
	Roman      string   `json:"roman,omitempty"`
	Devanagari string   `json:"devanagari,omitempty"`
	SourceLang string   `json:"sourceLang,omitempty"`
	SourceText string   `json:"sourceText,omitempty"`
	Observed   string   `json:"observed,omitempty"`
	Input      string   `json:"input,omitempty"`
	Offered    []string `json:"offered,omitempty"`
	Original   string   `json:"original,omitempty"`
	Word       string   `json:"word,omitempty"`
	Text       string   `json:"text,omitempty"`
	// Kind and Reference belong to voice prompts; see migration 009.
	Kind       string  `json:"kind,omitempty"`
	Reference  string  `json:"reference,omitempty"`
	MinSeconds float64 `json:"minSeconds,omitempty"`
	MaxSeconds float64 `json:"maxSeconds,omitempty"`
}

// taskPayload checks that a task holds exactly its mode's prompt, and returns it cleaned.
func taskPayload(mode string, raw []byte) (*prompt, error) {
	var p prompt
	if err := httpx.DecodeBytes(raw, &p); err != nil {
		return nil, httpx.Invalid("payload must be an object of the mode's prompt fields.")
	}
	clean := prompt{}
	required := map[string][]*string{}
	for _, field := range []*string{&p.Roman, &p.Devanagari, &p.SourceText, &p.Observed, &p.Input, &p.Original, &p.Word, &p.Text, &p.Reference} {
		*field = nepali.Clean(*field)
		if len([]rune(*field)) > 500 {
			return nil, httpx.Invalid("A prompt is longer than 500 characters.")
		}
	}
	for i := range p.Offered {
		p.Offered[i] = nepali.Clean(p.Offered[i])
	}
	required["transliteration"] = []*string{&p.Roman}
	required["reverse_transliteration"] = []*string{&p.Devanagari}
	required["translation"] = []*string{&p.SourceText}
	required["word_correction"] = []*string{&p.Observed}
	required["best_suggestion"] = []*string{&p.Input}
	required["sentence_improvement"] = []*string{&p.Original}
	required["vocabulary_verify"] = []*string{&p.Word}
	required["voice_prompt"] = []*string{&p.Text}
	fields, ok := required[mode]
	if !ok {
		return nil, httpx.Invalid("mode is not known.")
	}
	for _, f := range fields {
		if *f == "" {
			return nil, httpx.Invalid("The prompt text for this mode is missing.")
		}
	}
	switch mode {
	case "transliteration":
		clean.Roman = p.Roman
	case "reverse_transliteration":
		clean.Devanagari = p.Devanagari
	case "translation":
		if p.SourceLang != "en" && p.SourceLang != "ne" {
			return nil, httpx.Invalid("sourceLang must be en or ne.")
		}
		clean.SourceLang, clean.SourceText = p.SourceLang, p.SourceText
	case "word_correction":
		clean.Observed = p.Observed
	case "best_suggestion":
		if len(p.Offered) < 2 || len(p.Offered) > 10 || slices.Contains(p.Offered, "") {
			return nil, httpx.Invalid("offered must hold 2 to 10 suggestions.")
		}
		clean.Input, clean.Offered = p.Input, p.Offered
	case "sentence_improvement":
		clean.Original = p.Original
	case "vocabulary_verify":
		clean.Word = p.Word
	case "voice_prompt":
		if p.MinSeconds == 0 {
			p.MinSeconds = 0.5
		}
		if p.MaxSeconds == 0 {
			p.MaxSeconds = 30
		}
		if p.MinSeconds < 0.5 || p.MaxSeconds > 30 || p.MinSeconds >= p.MaxSeconds {
			return nil, httpx.Invalid("Durations must satisfy 0.5 <= minSeconds < maxSeconds <= 30.")
		}
		if p.Kind != "" && !slices.Contains(voiceKinds, p.Kind) {
			return nil, httpx.Invalid("kind must be nepali_sentence, numbers_words, romanized or english.")
		}
		if (p.Kind == "romanized") != (p.Reference != "") {
			return nil, httpx.Invalid("A Romanized prompt, and no other, needs the Nepali reference.")
		}
		if p.Reference != "" && !nepali.HasDevanagari(p.Reference) {
			return nil, httpx.Invalid("reference must be written in Devanagari.")
		}
		clean.Text, clean.MinSeconds, clean.MaxSeconds = p.Text, p.MinSeconds, p.MaxSeconds
		clean.Kind, clean.Reference = p.Kind, p.Reference
	}
	joined := strings.Join(append([]string{clean.Roman, clean.Devanagari, clean.SourceText, clean.Observed, clean.Input,
		clean.Original, clean.Word, clean.Text, clean.Reference}, clean.Offered...), " ")
	if len(nepali.DetectPII(joined)) > 0 {
		return nil, httpx.Fail(http.StatusUnprocessableEntity, "pii_detected", "The prompt appears to contain personal data.")
	}
	return &clean, nil
}

// CreateTask answers POST /admin/tasks with a new draft version.
func (h *Handlers) CreateTask(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		TaskKey        string          `json:"taskKey"`
		Mode           string          `json:"mode"`
		Payload        json.RawMessage `json:"payload"`
		SourceID       string          `json:"sourceId"`
		Variety        string          `json:"variety"`
		EngineVersion  string          `json:"engineVersion"`
		DatasetVersion string          `json:"datasetVersion"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !taskKeyRe.MatchString(in.TaskKey) {
		return httpx.Invalid("taskKey must be lower-case letters, digits and hyphens.")
	}
	if in.Variety != "" && !slices.Contains(lab.Regions, in.Variety) {
		return httpx.Invalid("variety is not known.")
	}
	if len(in.EngineVersion) > 40 || len(in.DatasetVersion) > 40 {
		return httpx.Invalid("A version field is too long.")
	}
	payload, err := taskPayload(in.Mode, in.Payload)
	if err != nil {
		return err
	}
	ctx, admin := r.Context(), auth.From(r).UserID
	var id string
	var version int
	err = h.Store.Tx(ctx, func(tx pgx.Tx) error {
		var known bool
		if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM lab_sources WHERE id = $1)`, in.SourceID).Scan(&known); err != nil {
			return err
		}
		if !known {
			return httpx.Invalid("sourceId is not a registered source.")
		}
		if err := tx.QueryRow(ctx, `INSERT INTO lab_tasks
			(task_key, version, mode, payload, source_id, engine_version, dataset_version, variety, created_by)
			VALUES ($1, (SELECT COALESCE(MAX(version), 0) + 1 FROM lab_tasks WHERE task_key = $1), $2, $3, $4,
				NULLIF($5, ''), NULLIF($6, ''), NULLIF($7, ''), $8) RETURNING id, version`,
			in.TaskKey, in.Mode, payload, in.SourceID, in.EngineVersion, in.DatasetVersion, in.Variety, admin).
			Scan(&id, &version); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "task.create", "lab_task", id, nil)
	})
	if store.IsUnique(err, "") {
		return httpx.Fail(http.StatusConflict, "duplicate", "Another version was just created. Please retry.")
	}
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusCreated, map[string]any{
		"task": map[string]any{"id": id, "taskKey": in.TaskKey, "version": version, "status": "draft"},
	})
}

func (h *Handlers) setTask(ctx context.Context, admin, id, action string) (string, error) {
	status := "published"
	if action == "retire" {
		status = "retired"
	}
	return status, h.Store.Tx(ctx, func(tx pgx.Tx) error {
		var current, key string
		var cleared bool
		err := tx.QueryRow(ctx, `SELECT t.status, t.task_key, s.public_export_allowed FROM lab_tasks t
			JOIN lab_sources s ON s.id = t.source_id WHERE t.id = $1 FOR UPDATE OF t`, id).Scan(&current, &key, &cleared)
		if errors.Is(err, pgx.ErrNoRows) {
			return httpx.NotFound()
		}
		if err != nil {
			return err
		}
		switch {
		case action == "publish" && current != "draft", action == "retire" && current != "published":
			return httpx.Fail(http.StatusConflict, "state_conflict", "The task is "+current+".")
		case action == "publish" && !cleared:
			return httpx.Fail(http.StatusConflict, "licence_not_cleared", "The task's source has no cleared licence.")
		}
		if action == "publish" {
			// One live version of a task at a time.
			if _, err := tx.Exec(ctx, `UPDATE lab_tasks SET status = 'retired' WHERE task_key = $1 AND status = 'published'`, key); err != nil {
				return err
			}
			_, err = tx.Exec(ctx, `UPDATE lab_tasks SET status = 'published', published_at = NOW() WHERE id = $1`, id)
		} else {
			_, err = tx.Exec(ctx, `UPDATE lab_tasks SET status = 'retired' WHERE id = $1`, id)
		}
		if err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "task."+action, "lab_task", id, nil)
	})
}

// TaskAction answers POST /admin/tasks/{id}/publish and /retire.
func (h *Handlers) TaskAction(action string) httpx.Handler {
	return func(w http.ResponseWriter, r *http.Request) error {
		id, err := lab.PathID(r)
		if err != nil {
			return err
		}
		status, err := h.setTask(r.Context(), auth.From(r).UserID, id, action)
		if err != nil {
			return err
		}
		return httpx.JSON(w, http.StatusOK, map[string]any{"task": map[string]any{"id": id, "status": status}})
	}
}

// SetRoles answers PUT /admin/users/{id}/roles with the user's complete new role set.
func (h *Handlers) SetRoles(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in struct {
		Roles []string `json:"roles"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	roles := []string{}
	for _, role := range in.Roles {
		if role != "moderator" && role != "admin" {
			return httpx.Invalid("roles may hold moderator and admin.")
		}
		if !slices.Contains(roles, role) {
			roles = append(roles, role)
		}
	}
	ctx, admin := r.Context(), auth.From(r).UserID
	err = h.Store.Tx(ctx, func(tx pgx.Tx) error {
		// Serialises role changes, so two admins cannot remove each other at once.
		if _, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock(hashtext('akshar-roles'))`); err != nil {
			return err
		}
		var status string
		if err := tx.QueryRow(ctx, `SELECT status FROM users WHERE id = $1`, id).Scan(&status); errors.Is(err, pgx.ErrNoRows) || status == "deleted" {
			return httpx.NotFound()
		} else if err != nil {
			return err
		}
		if err := ApplyRoles(ctx, tx, id, roles, "user:"+admin); err != nil {
			return err
		}
		var admins int
		if err := tx.QueryRow(ctx, `SELECT COUNT(*) FROM user_roles WHERE role = 'admin' AND revoked_at IS NULL`).Scan(&admins); err != nil {
			return err
		}
		if admins == 0 {
			return httpx.Fail(http.StatusConflict, "last_admin", "The last administrator cannot be removed.")
		}
		return store.Audit(ctx, tx, &admin, "admin", "roles.set", "user", id, map[string]any{"roles": roles})
	})
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"userId": id, "roles": roles})
}

// ApplyRoles makes roles the user's active set and, if anything changed, ends their sessions.
func ApplyRoles(ctx context.Context, tx pgx.Tx, userID string, roles []string, grantedBy string) error {
	revoked, err := tx.Exec(ctx, `UPDATE user_roles SET revoked_at = NOW()
		WHERE user_id = $1 AND revoked_at IS NULL AND NOT (role = ANY($2))`, userID, roles)
	if err != nil {
		return err
	}
	changed := revoked.RowsAffected()
	for _, role := range roles {
		tag, err := tx.Exec(ctx, `INSERT INTO user_roles (user_id, role, granted_by) VALUES ($1, $2, $3)
			ON CONFLICT (user_id, role) WHERE revoked_at IS NULL DO NOTHING`, userID, role, grantedBy)
		if err != nil {
			return err
		}
		changed += tag.RowsAffected()
	}
	if changed == 0 {
		return nil
	}
	_, err = tx.Exec(ctx, `UPDATE sessions SET revoked_at = NOW() WHERE user_id = $1 AND revoked_at IS NULL`, userID)
	return err
}
