package voice

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"slices"
	"strconv"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

// The lifecycle of a recording. The database holds the same list.
const (
	stateRaw         = "RAW"
	stateProcessing  = "PROCESSING"
	statePending     = "PENDING_VERIFICATION"
	stateMoreReview  = "NEEDS_ADDITIONAL_REVIEW"
	stateCorrection  = "TRANSCRIPT_CORRECTION_REQUIRED"
	stateQuarantined = "QUARANTINED"
	stateVerified    = "HUMAN_VERIFIED"
	stateRejected    = "REJECTED"
	stateTraining    = "TRAINING_APPROVED"
	stateEvaluation  = "EVALUATION_RESERVED"
	stateWithdrawn   = "WITHDRAWN"
)

const (
	verdictExact         = "exact_match"
	verdictPartial       = "partial_match"
	verdictMismatch      = "mismatch"
	verdictPoorAudio     = "poor_audio"
	verdictInappropriate = "inappropriate"
	verdictPersonal      = "personal_info"
	verdictSkip          = "skip"

	// maxProposals ends a back-and-forth of corrections: after this many, a moderator decides.
	maxProposals = 3
)

var verdicts = []string{verdictExact, verdictPartial, verdictMismatch, verdictPoorAudio,
	verdictInappropriate, verdictPersonal, verdictSkip}

var (
	ruleVerify      = httpx.Rule{Name: "voice_vote", Max: 60, Window: 1 * time.Minute}
	ruleVerifyAudio = httpx.Rule{Name: "voice_verify_audio", Max: 60, Window: 1 * time.Minute}
)

func isApproved(state string) bool {
	return state == stateVerified || state == stateTraining || state == stateEvaluation
}

func isDecided(state string) bool { return isApproved(state) || state == stateRejected }

// pipelineConfig is the one row of voice_pipeline_config.
type pipelineConfig struct {
	WERHighMax               float32   `json:"werHighMax"`
	WERNormalMax             float32   `json:"werNormalMax"`
	WERPriorityMax           float32   `json:"werPriorityMax"`
	MinPositiveReviews       int       `json:"minPositiveReviews"`
	DifficultPositiveReviews int       `json:"difficultPositiveReviews"`
	MaxRecordingsPerPrompt   int       `json:"maxRecordingsPerPrompt"`
	MaxSpeakerSharePct       float64   `json:"maxSpeakerSharePct"`
	MinReviewMs              int       `json:"minReviewMs"`
	UpdatedAt                time.Time `json:"updatedAt"`
}

func loadSettings(ctx context.Context, q store.Querier) (pipelineConfig, error) {
	var c pipelineConfig
	err := q.QueryRow(ctx, `SELECT wer_high_max, wer_normal_max, wer_priority_max, min_positive_reviews, difficult_positive_reviews,
		max_recordings_per_prompt, max_speaker_share_pct::float8, min_review_ms, updated_at FROM voice_pipeline_config WHERE id = 1`).
		Scan(&c.WERHighMax, &c.WERNormalMax, &c.WERPriorityMax, &c.MinPositiveReviews, &c.DifficultPositiveReviews,
			&c.MaxRecordingsPerPrompt, &c.MaxSpeakerSharePct, &c.MinReviewMs, &c.UpdatedAt)
	return c, err
}

// lifecycleEvent appends one line of a recording's history.
func lifecycleEvent(ctx context.Context, q store.Querier, id string, from *string, to, actorKind string, actorID *string,
	reason string, detail map[string]any) error {
	if detail == nil {
		detail = map[string]any{}
	}
	_, err := q.Exec(ctx, `INSERT INTO voice_lifecycle_events (recording_id, actor_kind, actor_user_id, from_state, to_state, reason, detail)
		VALUES ($1, $2, $3, $4, $5, NULLIF($6, ''), $7)`, id, actorKind, actorID, from, to, reason, detail)
	return err
}

// lockConsensus serialises everything that settles a recording for several people at once, so that
// two decisions with reviewers in common cannot deadlock on their metrics and points.
func lockConsensus(ctx context.Context, tx pgx.Tx) error {
	_, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock(hashtext('akshar-voice-consensus'))`)
	return err
}

// activeTranscript is the text reviewers judge: the active revision, or, for recordings older
// than revisions, the best text known. A recogniser's output is never shown as the transcript.
const activeTranscript = `COALESCE((SELECT t.transcript FROM voice_transcript_revisions t WHERE t.recording_id = v.id
	AND t.revision_no = v.active_transcript_revision AND t.source NOT IN ('asr_shrota', 'asr_secondary')),
	v.final_verified_transcript, v.contributor_transcript, v.expected_transcript)`

// consentWithdrawn: the speaker has since asked for deletion or taken back the training consent.
const consentWithdrawn = `EXISTS (SELECT 1 FROM voice_requests q WHERE (
		(v.user_id IS NOT NULL AND q.user_id = v.user_id) OR (v.contributor_hash IS NOT NULL AND q.contributor_hash = v.contributor_hash)
	) AND (q.recording_id IS NULL OR q.recording_id = v.id) AND q.requested_at >= v.created_at
	AND q.kind IN ('delete', 'withdraw_training'))`

// communityEligible is the only definition of what other contributors may hear. It needs the
// aliases v (voice_recordings) and c (voice_consents). The consent text the speaker agreed to must
// itself mention human review: the first version did not.
const communityEligible = `v.state = 'stored'
	AND v.lifecycle_state IN ('PENDING_VERIFICATION', 'NEEDS_ADDITIONAL_REVIEW', 'TRANSCRIPT_CORRECTION_REQUIRED')
	AND (NOT v.moderation_flagged OR v.moderation_cleared_at IS NOT NULL) AND NOT v.escalated_to_moderator
	AND EXISTS (SELECT 1 FROM consent_versions cv WHERE cv.id = c.version_id AND cv.locale = c.locale AND cv.body ? 'humanReview')
	AND NOT ` + consentWithdrawn

// VerifyQueue answers GET /voice/verify/queue. An item carries nothing that could bias a review:
// no recogniser output, no score, no contributor and no earlier vote.
func (s *Service) VerifyQueue(w http.ResponseWriter, r *http.Request) error {
	limit := 5
	if raw := r.URL.Query().Get("limit"); raw != "" {
		n, err := strconv.Atoi(raw)
		if err != nil || n < 1 {
			return httpx.Invalid("limit must be a positive integer.")
		}
		limit = min(n, 20)
	}
	ctx, reviewer := r.Context(), auth.From(r).UserID
	if err := checkRestricted(ctx, s.Store, reviewer); err != nil {
		return err
	}
	rows, err := s.Store.Query(ctx, `SELECT * FROM (
			SELECT v.id, v.active_transcript_revision, v.recording_mode, v.prompt_category, `+activeTranscript+` AS transcript, v.duration_ms
			FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id
			WHERE `+communityEligible+` AND v.user_id IS DISTINCT FROM $1::uuid AND ($2 = '' OR v.contributor_hash IS DISTINCT FROM $2)
			  AND NOT EXISTS (SELECT 1 FROM voice_verifications x WHERE x.recording_id = v.id
				AND x.transcript_revision = v.active_transcript_revision AND x.reviewer_user_id = $1::uuid)
			  AND NOT EXISTS (SELECT 1 FROM voice_transcript_revisions t WHERE t.recording_id = v.id
				AND t.revision_no = v.active_transcript_revision AND t.author_user_id = $1::uuid)
			ORDER BY (v.lifecycle_state = 'NEEDS_ADDITIONAL_REVIEW') DESC,
				EXISTS (SELECT 1 FROM voice_verifications x WHERE x.recording_id = v.id AND x.invalidated_at IS NULL
					AND x.transcript_revision = v.active_transcript_revision AND x.verdict <> 'skip') DESC,
				v.created_at, v.id) q
		WHERE q.transcript <> '' LIMIT $3`, reviewer, s.readGuestHash(r), limit)
	if err != nil {
		return err
	}
	type item struct {
		RecordingID        string `json:"recordingId"`
		TranscriptRevision int    `json:"transcriptRevision"`
		RecordingMode      string `json:"recordingMode"`
		PromptCategory     string `json:"promptCategory"`
		Transcript         string `json:"transcript"`
		DurationMs         int    `json:"durationMs"`
		AudioPath          string `json:"audioPath"`
	}
	items, err := pgx.CollectRows(rows, func(row pgx.CollectableRow) (item, error) {
		var i item
		err := row.Scan(&i.RecordingID, &i.TranscriptRevision, &i.RecordingMode, &i.PromptCategory, &i.Transcript, &i.DurationMs)
		i.AudioPath = "/api/v1/voice/verify/" + i.RecordingID + "/audio"
		return i, err
	})
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"items": items})
}

var errOwnRecording = httpx.Fail(http.StatusForbidden, "self_review", "You cannot verify your own recording or correction.")

// VerifyAudio answers GET /voice/verify/{id}/audio for exactly the recordings the queue can offer.
func (s *Service) VerifyAudio(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx, reviewer := r.Context(), auth.From(r).UserID
	if err := s.Limiter.Allow(ruleVerifyAudio, reviewer); err != nil {
		return err
	}
	if err := checkRestricted(ctx, s.Store, reviewer); err != nil {
		return err
	}
	var key string
	var wrapped []byte
	var own bool
	err = s.Store.QueryRow(ctx, `SELECT v.storage_key, v.wrapped_key,
			(v.user_id = $2::uuid OR ($3 <> '' AND v.contributor_hash = $3)) IS TRUE
		FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id
		WHERE v.id = $1 AND `+communityEligible, id, reviewer, s.readGuestHash(r)).Scan(&key, &wrapped, &own)
	if errors.Is(err, pgx.ErrNoRows) {
		return httpx.NotFound()
	}
	if err != nil {
		return err
	}
	if own {
		return errOwnRecording
	}
	return s.serve(ctx, w, key, wrapped)
}

// recordingRow is a recording locked for a decision.
type recordingRow struct {
	ID, State, Lifecycle, Category string
	UserID, GuestHash              *string
	Revision, Required             int
	Transcript                     string
	RevisionSource                 string
	RevisionAuthor                 *string
	Flagged, Cleared, Escalated    bool
	Metadata                       map[string]string
}

// blocked: a flag no moderator has cleared yet.
func (r *recordingRow) blocked() bool { return r.Flagged && !r.Cleared }

func lockRecording(ctx context.Context, tx pgx.Tx, id string) (*recordingRow, error) {
	r := &recordingRow{ID: id}
	err := tx.QueryRow(ctx, `SELECT v.state, v.lifecycle_state, v.prompt_category, v.user_id, v.contributor_hash,
			v.active_transcript_revision, v.required_positive_reviews, COALESCE(`+activeTranscript+`, ''),
			COALESCE(a.source, ''), a.author_user_id, v.moderation_flagged, v.moderation_cleared_at IS NOT NULL,
			v.escalated_to_moderator, v.speaker_metadata
		FROM voice_recordings v LEFT JOIN voice_transcript_revisions a
			ON a.recording_id = v.id AND a.revision_no = v.active_transcript_revision
		WHERE v.id = $1 FOR UPDATE OF v`, id).
		Scan(&r.State, &r.Lifecycle, &r.Category, &r.UserID, &r.GuestHash, &r.Revision, &r.Required, &r.Transcript,
			&r.RevisionSource, &r.RevisionAuthor, &r.Flagged, &r.Cleared, &r.Escalated, &r.Metadata)
	if errors.Is(err, pgx.ErrNoRows) {
		err = httpx.NotFound()
	}
	return r, err
}

// addRevision appends a transcript and makes it the active one. Nothing is overwritten.
func addRevision(ctx context.Context, tx pgx.Tx, r *recordingRow, source, transcript string, author, notes *string) error {
	var next int
	if err := tx.QueryRow(ctx, `INSERT INTO voice_transcript_revisions (recording_id, revision_no, source, transcript, author_user_id, notes)
		SELECT $1, GREATEST(COALESCE(MAX(revision_no), 0), $2) + 1, $3, $4, $5, $6
		FROM voice_transcript_revisions WHERE recording_id = $1 RETURNING revision_no`,
		r.ID, r.Revision, source, transcript, author, notes).Scan(&next); err != nil {
		return err
	}
	if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET active_transcript_revision = $2, final_verified_transcript = $3
		WHERE id = $1`, r.ID, next, transcript); err != nil {
		return err
	}
	r.Revision, r.Transcript, r.RevisionSource, r.RevisionAuthor = next, transcript, source, author
	return nil
}

// quarantine hides a recording from the community until a moderator has cleared it.
func quarantine(ctx context.Context, tx pgx.Tx, r *recordingRow, flags []ModerationMatch, actorKind string, actorID *string, reason string) error {
	if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET moderation_flagged = TRUE, moderation_cleared_at = NULL,
		moderation_cleared_by = NULL, moderation_flags = moderation_flags || $2::jsonb WHERE id = $1`, r.ID, flags); err != nil {
		return err
	}
	r.Flagged, r.Cleared, r.Escalated = true, false, false
	_, err := applyState(ctx, tx, r, stateQuarantined, actorKind, actorID, reason, map[string]any{"flags": flags})
	return err
}

type decision int

const (
	keepWaiting decision = iota
	settleVerified
	settleRejected
	askAnother
	askModerator
)

// consensus turns the votes on one transcript revision into the next step. negative counts
// mismatch, partial_match and poor_audio votes; skips and invalidated votes are not counted.
func consensus(positive, negative, required int) decision {
	switch {
	case positive >= required && negative == 0:
		return settleVerified
	case negative >= 2 && positive == 0:
		return settleRejected
	case positive >= 1 && negative >= 1 && positive+negative < required+1:
		return askAnother
	case positive >= 1 && negative >= 1:
		return askModerator
	}
	return keepWaiting
}

type voteInput struct {
	TranscriptRevision int    `json:"transcriptRevision"`
	Verdict            string `json:"verdict"`
	ProposedTranscript string `json:"proposedTranscript"`
	ListenMs           int    `json:"listenMs"`
	ReviewDurationMs   int    `json:"reviewDurationMs"`
	Notes              string `json:"notes"`
	// Accepted from clients and ignored: both follow from the verdict.
	AudioQualityOK    *bool `json:"audioQualityOk"`
	TranscriptCorrect *bool `json:"transcriptCorrect"`
}

// SubmitVote answers POST /voice/verify/{id}/vote.
func (s *Service) SubmitVote(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in voteInput
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !slices.Contains(verdicts, in.Verdict) {
		return httpx.Invalid("verdict is not known.")
	}
	if in.TranscriptRevision < 1 {
		return httpx.Invalid("transcriptRevision is required.")
	}
	const hour = 3_600_000
	if in.ListenMs < 0 || in.ListenMs > hour || in.ReviewDurationMs < 0 {
		return httpx.Invalid("listenMs and reviewDurationMs must be durations in milliseconds.")
	}
	in.ReviewDurationMs = min(in.ReviewDurationMs, hour) // a tab left open overnight
	proposal, notes := nepali.Clean(in.ProposedTranscript), nepali.Clean(in.Notes)
	if proposal != "" && in.Verdict != verdictPartial && in.Verdict != verdictMismatch {
		return httpx.Invalid("proposedTranscript goes with partial_match or mismatch.")
	}
	if len([]rune(proposal)) > maxTranscript || len([]rune(notes)) > 400 {
		return httpx.Invalid("The transcript must be 1000 characters or fewer and the notes 400.")
	}
	ctx, reviewer := r.Context(), auth.From(r).UserID
	if err := s.Limiter.Allow(ruleVerify, reviewer); err != nil {
		return err
	}
	if err := checkRestricted(ctx, s.Store, reviewer); err != nil {
		return err
	}
	cfg, err := loadSettings(ctx, s.Store)
	if err != nil {
		return err
	}
	var flags []ModerationMatch
	if proposal != "" {
		terms, err := LoadModerationTerms(ctx, s.Store)
		if err != nil {
			return err
		}
		flags = ModerateTranscripts(terms, map[string]string{"reviewer_proposal": proposal}).Matches
	}

	guestHash := s.readGuestHash(r)
	var final string
	awarded, settled := 0, false
	err = s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if err := lockConsensus(ctx, tx); err != nil {
			return err
		}
		rec, err := lockRecording(ctx, tx, id)
		if err != nil {
			return err
		}
		if (rec.UserID != nil && *rec.UserID == reviewer) || (guestHash != "" && rec.GuestHash != nil && *rec.GuestHash == guestHash) ||
			(rec.RevisionAuthor != nil && *rec.RevisionAuthor == reviewer) {
			return errOwnRecording
		}
		var eligible, voted bool
		if err := tx.QueryRow(ctx, `SELECT `+communityEligible+`, EXISTS (SELECT 1 FROM voice_verifications x
				WHERE x.recording_id = v.id AND x.transcript_revision = $2 AND x.reviewer_user_id = $3)
			FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id WHERE v.id = $1`,
			id, in.TranscriptRevision, reviewer).Scan(&eligible, &voted); err != nil {
			return err
		}
		if voted {
			return httpx.Fail(http.StatusConflict, "duplicate", "You have already reviewed this recording.")
		}
		if !eligible {
			// Hidden recordings look the same as missing ones.
			if rec.State != "stored" || rec.blocked() || rec.Lifecycle == stateQuarantined {
				return httpx.NotFound()
			}
			return httpx.Fail(http.StatusConflict, "state_conflict", "This recording is no longer open for review.")
		}
		if in.TranscriptRevision != rec.Revision {
			return httpx.Fail(http.StatusConflict, "stale_revision", "The transcript changed since you opened it. Please review the new one.")
		}

		var audioOK, correct *bool
		if slices.Contains([]string{verdictExact, verdictPartial, verdictMismatch, verdictPoorAudio}, in.Verdict) {
			good, exact := in.Verdict != verdictPoorAudio, in.Verdict == verdictExact
			audioOK, correct = &good, &exact
		}
		var voteID string
		if err := tx.QueryRow(ctx, `INSERT INTO voice_verifications (recording_id, transcript_revision, reviewer_user_id, verdict,
				audio_quality_ok, transcript_correct, proposed_transcript, listen_ms, review_duration_ms, notes)
			VALUES ($1, $2, $3, $4, $5, $6, NULLIF($7, ''), $8, $9, NULLIF($10, '')) RETURNING id`,
			id, rec.Revision, reviewer, in.Verdict, audioOK, correct, proposal, in.ListenMs, in.ReviewDurationMs, notes).Scan(&voteID); err != nil {
			if store.IsUnique(err, "") {
				return httpx.Fail(http.StatusConflict, "duplicate", "You have already reviewed this recording.")
			}
			return err
		}
		final = rec.Lifecycle
		if in.Verdict == verdictSkip {
			return nil
		}
		owner := ""
		if rec.UserID != nil {
			owner = *rec.UserID
		}
		restricted, err := RecordVoteTelemetry(ctx, tx, reviewer, owner, id, in.ListenMs, in.ReviewDurationMs, cfg.MinReviewMs)
		if err != nil {
			return err
		}
		if err := points.Activity(ctx, tx, reviewer); err != nil {
			return err
		}
		if restricted {
			// The vote that gives the abuse away is kept as evidence and decides nothing.
			_, err := tx.Exec(ctx, `UPDATE voice_verifications SET invalidated_at = NOW() WHERE id = $1`, voteID)
			return err
		}

		credits, err := decideByVotes(ctx, tx, rec, cfg, in.Verdict, proposal, flags, reviewer)
		final, awarded, settled = rec.Lifecycle, credits[reviewer], isDecided(rec.Lifecycle)
		return err
	})
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"verdict": in.Verdict, "lifecycleState": final, "consensusReached": settled, "pointsAwarded": awarded,
	})
}

// decideByVotes applies one vote, already stored, to its recording. Only people move a recording
// here: what the recogniser thought has no part in it.
func decideByVotes(ctx context.Context, tx pgx.Tx, rec *recordingRow, cfg pipelineConfig, verdict, proposal string,
	flags []ModerationMatch, reviewer string) (map[string]int, error) {
	if verdict == verdictInappropriate || verdict == verdictPersonal {
		return nil, quarantine(ctx, tx, rec, []ModerationMatch{{Source: "community", Category: verdict, Severity: severityQuarantine}},
			"community", nil, "reported by a reviewer: "+verdict)
	}
	if proposal != "" && proposal != rec.Transcript {
		if err := addRevision(ctx, tx, rec, "reviewer_proposal", proposal, &reviewer, nil); err != nil {
			return nil, err
		}
		if len(flags) > 0 {
			return nil, quarantine(ctx, tx, rec, flags, "moderation", nil, "proposed transcript needs a moderator")
		}
		var proposals int
		if err := tx.QueryRow(ctx, `SELECT COUNT(*) FROM voice_transcript_revisions
			WHERE recording_id = $1 AND source = 'reviewer_proposal'`, rec.ID).Scan(&proposals); err != nil {
			return nil, err
		}
		if proposals > maxProposals {
			rec.Escalated = true
			return applyState(ctx, tx, rec, stateMoreReview, "community", nil, "escalated: reviewers keep correcting each other", nil)
		}
		return applyState(ctx, tx, rec, stateCorrection, "community", nil, "a reviewer proposed another transcript",
			map[string]any{"revision": rec.Revision})
	}

	var positive, poor, other int
	if err := tx.QueryRow(ctx, `SELECT COUNT(*) FILTER (WHERE verdict = 'exact_match'), COUNT(*) FILTER (WHERE verdict = 'poor_audio'),
			COUNT(*) FILTER (WHERE verdict IN ('mismatch', 'partial_match'))
		FROM voice_verifications WHERE recording_id = $1 AND transcript_revision = $2 AND invalidated_at IS NULL`,
		rec.ID, rec.Revision).Scan(&positive, &poor, &other); err != nil {
		return nil, err
	}
	tally := map[string]any{"positive": positive, "negative": poor + other, "revision": rec.Revision}
	switch consensus(positive, poor+other, max(cfg.MinPositiveReviews, rec.Required)) {
	case settleVerified:
		if rec.blocked() {
			return nil, nil
		}
		return applyState(ctx, tx, rec, stateVerified, "community", nil, "independent reviewers agree", tally)
	case settleRejected:
		reason := "transcript_mismatch"
		if poor >= other {
			reason = "poor_audio"
		}
		return applyState(ctx, tx, rec, stateRejected, "community", nil, reason, tally)
	case askAnother:
		if rec.Lifecycle == stateMoreReview {
			return nil, nil
		}
		return applyState(ctx, tx, rec, stateMoreReview, "community", nil, "reviewers disagree", tally)
	case askModerator:
		rec.Escalated = true
		return applyState(ctx, tx, rec, stateMoreReview, "community", nil, "escalated: reviewers still disagree", tally)
	}
	return nil, nil
}

// applyState is the one place a recording changes state after processing. It keeps the lab
// submission, the points, the metrics and the badges in step, and returns the points it paid.
// Entering or leaving a decision settles or reverses it; r is updated in place.
func applyState(ctx context.Context, tx pgx.Tx, r *recordingRow, to, actorKind string, actorID *string, reason string,
	detail map[string]any) (map[string]int, error) {
	from := r.Lifecycle
	if to != stateMoreReview {
		r.Escalated = false
	}
	if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET lifecycle_state = $2::text, escalated_to_moderator = $3,
			verified_at = CASE WHEN $4 THEN COALESCE(verified_at, NOW()) END,
			final_verified_transcript = CASE WHEN $4 THEN NULLIF($5, '') ELSE final_verified_transcript END,
			training_approved_at = CASE WHEN $2::text = 'TRAINING_APPROVED' THEN COALESCE(training_approved_at, NOW()) END,
			training_approved_by = CASE WHEN $2::text = 'TRAINING_APPROVED' THEN COALESCE(training_approved_by, $6::uuid) END,
			rejection_reason = CASE WHEN $2::text = 'REJECTED' THEN $7::text END
		WHERE id = $1`, r.ID, to, r.Escalated, isApproved(to), r.Transcript, actorID, reason); err != nil {
		return nil, err
	}
	r.Lifecycle = to
	if err := lifecycleEvent(ctx, tx, r.ID, &from, to, actorKind, actorID, reason, detail); err != nil {
		return nil, err
	}

	var submissionID, status string
	var revision int
	err := tx.QueryRow(ctx, `SELECT s.id, s.status, s.revision FROM sub_voice_prompt p
		JOIN lab_submissions s ON s.id = p.submission_id WHERE p.recording_id = $1 FOR UPDATE OF s`, r.ID).
		Scan(&submissionID, &status, &revision)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	// Approved, rejected and undecided are the three outcomes; moving within one pays nothing new.
	outcome := func(state string) string {
		if isApproved(state) {
			return stateVerified
		}
		if state == stateRejected {
			return stateRejected
		}
		return ""
	}
	before, after := outcome(from), outcome(to)
	if before != after && before != "" {
		if err := points.Reverse(ctx, tx, submissionID); err != nil {
			return nil, err
		}
		revision++
		if _, err := tx.Exec(ctx, `UPDATE lab_submissions SET revision = $2 WHERE id = $1`, submissionID, revision); err != nil {
			return nil, err
		}
	}
	if err := syncSubmission(ctx, tx, submissionID, status, from, to, actorKind, actorID, reason); err != nil {
		return nil, err
	}
	if before == after {
		return nil, nil
	}
	var credits map[string]int
	if after != "" {
		if credits, err = settle(ctx, tx, r, submissionID, revision, after); err != nil {
			return nil, err
		}
	}
	return credits, refreshParticipants(ctx, tx, r.ID, to)
}

// settle pays everyone a decision proves right.
func settle(ctx context.Context, tx pgx.Tx, r *recordingRow, submissionID string, revision int, outcome string) (map[string]int, error) {
	credits := map[string]int{}
	pay := func(userID string, credit func(context.Context, pgx.Tx, string, string, int) (int, error)) error {
		n, err := credit(ctx, tx, userID, submissionID, revision)
		credits[userID] += n
		return err
	}
	aligned := []string{verdictExact}
	if outcome == stateRejected {
		aligned = []string{verdictPartial, verdictMismatch, verdictPoorAudio}
	}
	rows, err := tx.Query(ctx, `SELECT reviewer_user_id FROM voice_verifications WHERE recording_id = $1 AND transcript_revision = $2
		AND invalidated_at IS NULL AND verdict = ANY($3) ORDER BY reviewer_user_id`, r.ID, r.Revision, aligned)
	if err != nil {
		return nil, err
	}
	reviewers, err := pgx.CollectRows(rows, pgx.RowTo[string])
	if err != nil {
		return nil, err
	}
	for _, reviewer := range reviewers {
		if err := pay(reviewer, points.CreditVoiceReviewConfirmed); err != nil {
			return nil, err
		}
	}
	if outcome == stateRejected {
		if r.UserID != nil {
			return credits, points.Release(ctx, tx, *r.UserID, submissionID, revision)
		}
		return credits, nil
	}
	if r.RevisionSource == "reviewer_proposal" && r.RevisionAuthor != nil {
		if err := pay(*r.RevisionAuthor, points.CreditVoiceCorrectionAccepted); err != nil {
			return nil, err
		}
	}
	if r.UserID == nil {
		return credits, nil
	}
	if err := pay(*r.UserID, points.CreditVoiceVerified); err != nil {
		return nil, err
	}
	rare, err := underrepresentedVoice(ctx, tx, r)
	if err != nil {
		return nil, err
	}
	if rare {
		return credits, pay(*r.UserID, points.CreditVoiceDiversityBonus)
	}
	return credits, nil
}

// labSteps are the moves the database allows a submission, without withdrawal.
var labSteps = map[string][]string{
	"pending": {"validated", "rejected"}, "validated": {"moderated"}, "moderated": {"accepted", "rejected", "validated"},
	"accepted": {"moderated"}, "rejected": {"appealed"}, "appealed": {"moderated"},
}

// labPath is the shortest way between two submission statuses, without the start.
func labPath(from, to string) []string {
	paths := [][]string{{from}}
	seen := map[string]bool{from: true}
	for len(paths) > 0 {
		path := paths[0]
		paths = paths[1:]
		last := path[len(path)-1]
		if last == to {
			return path[1:]
		}
		for _, next := range labSteps[last] {
			if !seen[next] {
				seen[next] = true
				paths = append(paths, append(slices.Clone(path), next))
			}
		}
	}
	return nil
}

// syncSubmission walks the lab submission to the status that matches a lifecycle state. The
// general dataset snapshots take accepted submissions, so only TRAINING_APPROVED becomes accepted:
// evaluation audio must not reach a training split through them.
func syncSubmission(ctx context.Context, tx pgx.Tx, submissionID, status, from, to, actorKind string, actorID *string, reason string) error {
	var target string
	switch {
	case status == "withdrawn":
		return nil
	case to == stateTraining:
		target = "accepted"
	case to == stateEvaluation:
		target = "moderated"
	case to == stateRejected:
		target = "rejected"
	case to == stateVerified:
		if status == "accepted" && !isDecided(from) {
			return nil // a moderator accepted it before community verification existed
		}
		target = "validated"
	case to == stateQuarantined || isDecided(from):
		if status == "pending" {
			return nil
		}
		target = "moderated"
	default:
		return nil
	}
	kind, actor := "community", (*string)(nil)
	switch actorKind {
	case "moderator", "admin":
		kind, actor = "moderator", actorID
	case "community":
	default:
		kind = "system"
	}
	for _, next := range labPath(status, target) {
		if err := lab.Transition(ctx, tx, submissionID, status, next, kind, actor, reason); err != nil {
			return err
		}
		status = next
	}
	if status == "accepted" || status == "rejected" {
		if _, err := tx.Exec(ctx, `UPDATE lab_appeals SET resolved_at = NOW(),
			outcome = CASE WHEN $2 = 'accepted' THEN 'overturned' ELSE 'upheld' END
			WHERE submission_id = $1 AND resolved_at IS NULL`, submissionID, status); err != nil {
			return err
		}
	}
	return nil
}

// Diversity.

var provinces = []string{"koshi", "madhesh", "bagmati", "gandaki", "lumbini", "karnali", "sudurpashchim"}

var dialects = []string{"khas_central", "eastern", "western", "far_western_doteli", "madhesh_terai", "himalayan", "kathmandu_valley"}

// underrepresented lists the values that hold less than half of an equal share.
func underrepresented(counts map[string]int, universe []string) []string {
	total := 0
	for _, value := range universe {
		total += counts[value]
	}
	out := []string{}
	for _, value := range universe {
		if counts[value] == 0 || 2*counts[value]*len(universe) < total {
			out = append(out, value)
		}
	}
	return out
}

// inDataset is what counts as collected: not refused, withdrawn or waiting for a moderator.
const inDataset = `v.state = 'stored' AND v.lifecycle_state NOT IN ('RAW', 'REJECTED', 'WITHDRAWN', 'QUARANTINED')`

type diversity struct {
	Total, Speakers int
	VerifiedMs      int64
	By              map[string]map[string]int
	Categories      []string
}

func loadDiversity(ctx context.Context, q store.Querier) (diversity, error) {
	var d diversity
	var raw json.RawMessage
	err := q.QueryRow(ctx, `WITH v AS (
			SELECT v.*, COALESCE(v.user_id::text, v.contributor_hash) AS speaker FROM voice_recordings v WHERE `+inDataset+`),
		pairs AS (
			SELECT f.field, f.value FROM v CROSS JOIN LATERAL (VALUES
				('province', v.speaker_metadata->>'province'), ('dialectAccent', v.speaker_metadata->>'dialectAccent'),
				('ageRange', v.speaker_metadata->>'ageRange'), ('nativeLanguage', v.speaker_metadata->>'nativeLanguage'),
				('category', v.prompt_category), ('recordingMode', v.recording_mode)) f(field, value)),
		counts AS (SELECT field, COALESCE(NULLIF(value, ''), 'prefer_not_to_say') AS value, COUNT(*) AS n FROM pairs GROUP BY 1, 2)
		SELECT (SELECT COUNT(*) FROM v), (SELECT COUNT(DISTINCT speaker) FROM v),
			(SELECT COALESCE(SUM(duration_ms), 0) FROM v WHERE lifecycle_state IN ('HUMAN_VERIFIED', 'TRAINING_APPROVED', 'EVALUATION_RESERVED')),
			(SELECT COALESCE(jsonb_object_agg(field, per), '{}') FROM (SELECT field, jsonb_object_agg(value, n) AS per FROM counts GROUP BY field) x),
			(SELECT COALESCE(array_agg(DISTINCT COALESCE(NULLIF(payload->>'category', ''), 'everyday')), '{}')
				FROM lab_tasks WHERE mode = 'voice_prompt' AND status = 'published')`).
		Scan(&d.Total, &d.Speakers, &d.VerifiedMs, &raw, &d.Categories)
	if err != nil {
		return d, err
	}
	slices.Sort(d.Categories)
	err = json.Unmarshal(raw, &d.By)
	for _, field := range []string{"province", "dialectAccent", "ageRange", "nativeLanguage", "category", "recordingMode"} {
		if d.By[field] == nil {
			d.By[field] = map[string]int{}
		}
	}
	return d, err
}

// summary names the counts as both the public page and the dashboard read them.
func (d diversity) summary() map[string]any {
	return map[string]any{
		"byProvince": d.By["province"], "byDialect": d.By["dialectAccent"], "byAgeRange": d.By["ageRange"],
		"byNativeLanguage": d.By["nativeLanguage"], "byCategory": d.By["category"], "byRecordingMode": d.By["recordingMode"],
		"underrepresentedCategories": underrepresented(d.By["category"], d.Categories),
		"underrepresentedProvinces":  underrepresented(d.By["province"], provinces),
		"underrepresentedDialects":   underrepresented(d.By["dialectAccent"], dialects),
	}
}

// diversityMinTotal: in a smaller dataset everything is rare and a bonus would mean nothing.
const diversityMinTotal = 20

func underrepresentedVoice(ctx context.Context, q store.Querier, r *recordingRow) (bool, error) {
	d, err := loadDiversity(ctx, q)
	if err != nil || d.Total < diversityMinTotal {
		return false, err
	}
	return slices.Contains(underrepresented(d.By["province"], provinces), r.Metadata["province"]) ||
		slices.Contains(underrepresented(d.By["dialectAccent"], dialects), r.Metadata["dialectAccent"]) ||
		slices.Contains(underrepresented(d.By["category"], d.Categories), r.Category), nil
}

// DiversityStats answers GET /voice/stats/diversity: totals only, each answer counted by itself.
func (s *Service) DiversityStats(w http.ResponseWriter, r *http.Request) error {
	d, err := loadDiversity(r.Context(), s.Store)
	if err != nil {
		return err
	}
	body := d.summary()
	body["totalRecordings"], body["uniqueSpeakers"], body["verifiedDurationMs"] = d.Total, d.Speakers, d.VerifiedMs
	w.Header().Set("Cache-Control", "public, max-age=60")
	return httpx.JSON(w, http.StatusOK, body)
}
