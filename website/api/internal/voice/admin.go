package voice

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"slices"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

// settableStates are the ones a moderator may choose; the others belong to the upload, to
// processing and to the reviewers.
var settableStates = []string{stateTraining, stateEvaluation, stateVerified, statePending, stateMoreReview,
	stateQuarantined, stateRejected, stateWithdrawn}

var lifecycleStates = append([]string{stateRaw, stateProcessing, stateCorrection}, settableStates...)

const maxBulk = 100

func actorLabel(r *http.Request) string {
	if auth.From(r).IsAdmin() {
		return "admin"
	}
	return "moderator"
}

// first is the first non-empty query parameter of the given names.
func first(r *http.Request, names ...string) string {
	for _, name := range names {
		if v := r.URL.Query().Get(name); v != "" {
			return v
		}
	}
	return ""
}

// AdminAnalytics answers GET /admin/voice/analytics. Rates are shares from 0 to 1.
func (s *Service) AdminAnalytics(w http.ResponseWriter, r *http.Request) error {
	ctx := r.Context()
	d, err := loadDiversity(ctx, s.Store)
	if err != nil {
		return err
	}
	diversity := d.summary()

	var raw json.RawMessage
	// has: every recording that passed the audio checks, whether or not its audio still exists.
	if err := s.Store.QueryRow(ctx, `WITH has AS (
			SELECT v.*, v.lifecycle_state IN ('HUMAN_VERIFIED', 'TRAINING_APPROVED', 'EVALUATION_RESERVED') AS approved,
				COALESCE(v.user_id::text, v.contributor_hash) AS speaker
			FROM voice_recordings v WHERE v.stored_at IS NOT NULL),
		live AS (SELECT * FROM has WHERE state = 'stored'),
		scored AS (SELECT DISTINCT ON (a.recording_id) a.wer, a.cer FROM voice_asr_results a JOIN live v ON v.id = a.recording_id
			WHERE a.is_primary AND a.wer IS NOT NULL ORDER BY a.recording_id, a.created_at DESC),
		decided AS (SELECT COUNT(*) FILTER (WHERE approved)::float8 AS yes, COUNT(*) FILTER (WHERE lifecycle_state = 'REJECTED')::float8 AS no FROM has),
		days AS (SELECT generate_series((NOW() AT TIME ZONE 'Asia/Kathmandu')::date - 29, (NOW() AT TIME ZONE 'Asia/Kathmandu')::date, '1 day')::date AS day),
		uploads AS (SELECT (stored_at AT TIME ZONE 'Asia/Kathmandu')::date AS day, COUNT(*) AS n, SUM(duration_ms) AS ms FROM has GROUP BY 1),
		verified AS (SELECT (verified_at AT TIME ZONE 'Asia/Kathmandu')::date AS day, COUNT(*) AS n FROM has WHERE verified_at IS NOT NULL GROUP BY 1)
		SELECT jsonb_build_object(
			'totals', (SELECT jsonb_build_object('recordings', COUNT(*), 'speakers', COUNT(DISTINCT speaker),
				'humanVerified', COUNT(*) FILTER (WHERE lifecycle_state = 'HUMAN_VERIFIED'),
				'trainingApproved', COUNT(*) FILTER (WHERE lifecycle_state = 'TRAINING_APPROVED'),
				'evaluationReserved', COUNT(*) FILTER (WHERE lifecycle_state = 'EVALUATION_RESERVED'),
				'votes', (SELECT COUNT(*) FROM voice_verifications WHERE verdict <> 'skip'),
				'reviewers', (SELECT COUNT(DISTINCT reviewer_user_id) FROM voice_verifications)) FROM live),
			'durationsMs', (SELECT jsonb_build_object('total', COALESCE(SUM(duration_ms), 0),
				'humanVerified', COALESCE(SUM(duration_ms) FILTER (WHERE approved), 0),
				'trainingApproved', COALESCE(SUM(duration_ms) FILTER (WHERE lifecycle_state = 'TRAINING_APPROVED'), 0),
				'evaluationReserved', COALESCE(SUM(duration_ms) FILTER (WHERE lifecycle_state = 'EVALUATION_RESERVED'), 0)) FROM live),
			'queueCounts', (SELECT jsonb_build_object(
				'processing', COUNT(*) FILTER (WHERE lifecycle_state = 'PROCESSING'),
				'pendingVerification', COUNT(*) FILTER (WHERE lifecycle_state = 'PENDING_VERIFICATION'),
				'needsAdditionalReview', COUNT(*) FILTER (WHERE lifecycle_state = 'NEEDS_ADDITIONAL_REVIEW'),
				'transcriptCorrectionRequired', COUNT(*) FILTER (WHERE lifecycle_state = 'TRANSCRIPT_CORRECTION_REQUIRED'),
				'quarantined', COUNT(*) FILTER (WHERE lifecycle_state = 'QUARANTINED'),
				'escalated', COUNT(*) FILTER (WHERE escalated_to_moderator),
				'asrPending', COUNT(*) FILTER (WHERE asr_status IN ('pending', 'running'))) FROM live),
			'lifecycleCounts', (SELECT COALESCE(jsonb_object_agg(lifecycle_state, n), '{}') FROM
				(SELECT lifecycle_state, COUNT(*) AS n FROM voice_recordings WHERE state <> 'awaiting_upload' GROUP BY 1) x),
			'acceptanceRate', (SELECT COALESCE(yes / NULLIF(yes + no, 0), 0) FROM decided),
			'rejectionRate', (SELECT COALESCE(no / NULLIF(yes + no, 0), 0) FROM decided),
			'werBuckets', (SELECT jsonb_build_object('0_10', COUNT(*) FILTER (WHERE wer <= 0.1::real),
				'10_30', COUNT(*) FILTER (WHERE wer > 0.1::real AND wer <= 0.3::real),
				'30_50', COUNT(*) FILTER (WHERE wer > 0.3::real AND wer <= 0.5::real), 'over_50', COUNT(*) FILTER (WHERE wer > 0.5::real)) FROM scored),
			'cerMean', (SELECT COALESCE(AVG(cer), 0) FROM scored),
			'audioQualityStats', (SELECT jsonb_build_object('meanSnrDb', AVG(snr_db), 'meanRmsDbfs', AVG(rms_dbfs),
				'meanNoiseFloorDbfs', AVG(noise_floor_dbfs), 'meanVoicedRatio', AVG(voiced_ratio), 'meanClippedRatio', AVG(clipped_ratio),
				'passed', (SELECT COUNT(*) FROM voice_quality_reports WHERE passed),
				'refused', (SELECT COUNT(*) FROM voice_quality_reports WHERE NOT passed),
				'flags', (SELECT COALESCE(jsonb_object_agg(flag, n), '{}') FROM (SELECT f.flag, COUNT(*) AS n
					FROM live l CROSS JOIN LATERAL jsonb_array_elements_text(l.quality_flags) f(flag) GROUP BY 1) x)) FROM live),
			'moderationFlagsCount', (SELECT COUNT(*) FROM live WHERE moderation_flagged AND moderation_cleared_at IS NULL),
			'moderationFlags', (SELECT COALESCE(jsonb_object_agg(category, n), '{}') FROM (SELECT COALESCE(f.flag->>'category', 'other') AS category,
				COUNT(DISTINCT l.id) AS n FROM live l CROSS JOIN LATERAL jsonb_array_elements(l.moderation_flags) f(flag) GROUP BY 1) x),
			'reviewerAgreementRate', (SELECT COALESCE(SUM(votes_agreed)::float8 / NULLIF(SUM(votes_agreed + votes_disagreed), 0), 0) FROM voice_user_metrics),
			'flaggedUsers', (SELECT COALESCE(jsonb_agg(f), '[]') FROM (SELECT m.user_id AS "userId", u.display_name AS "displayName",
				m.contributor_reputation AS "contributorReputation", m.reviewer_reliability AS "reviewerReliability",
				m.recordings_submitted AS "recordingsSubmitted", m.recordings_rejected AS "recordingsRejected", m.votes_total AS "votesTotal",
				m.votes_agreed AS "votesAgreed", m.votes_disagreed AS "votesDisagreed", m.rapid_vote_flags AS "rapidVoteFlags",
				m.collusion_flags AS "collusionFlags", CASE WHEN m.restricted_until > NOW() THEN m.restricted_until END AS "restrictedUntil",
				CASE WHEN m.restricted_until > NOW() THEN m.restriction_reason END AS "restrictionReason"
				FROM voice_user_metrics m JOIN users u ON u.id = m.user_id
				WHERE m.restricted_until > NOW() OR m.rapid_vote_flags > 0 OR m.collusion_flags > 0 OR EXISTS (SELECT 1 FROM voice_abuse_events e
					WHERE e.user_id = m.user_id AND e.resolved_at IS NULL AND e.kind IN ('repeated_audio_pattern', 'excessive_rejections'))
				ORDER BY m.restricted_until DESC NULLS LAST, m.collusion_flags DESC, m.rapid_vote_flags DESC, m.user_id LIMIT 50) f),
			'growthByDay', (SELECT jsonb_agg(jsonb_build_object('date', d.day, 'recordings', COALESCE(p.n, 0), 'verified', COALESCE(q.n, 0),
				'durationMs', COALESCE(p.ms, 0)) ORDER BY d.day) FROM days d LEFT JOIN uploads p ON p.day = d.day LEFT JOIN verified q ON q.day = d.day),
			'rejectionReasons', (SELECT COALESCE(jsonb_object_agg(reason, n), '{}') FROM (SELECT COALESCE(rejection_reason, failure_code, 'other') AS reason,
				COUNT(*) AS n FROM voice_recordings WHERE lifecycle_state = 'REJECTED' GROUP BY 1) x))`).Scan(&raw); err != nil {
		return err
	}
	body := map[string]any{}
	if err := json.Unmarshal(raw, &body); err != nil {
		return err
	}
	body["diversity"] = diversity
	// The dashboard's flat names for the same numbers.
	totals, _ := body["totals"].(map[string]any)
	durations, _ := body["durationsMs"].(map[string]any)
	queues, _ := body["queueCounts"].(map[string]any)
	quality, _ := body["audioQualityStats"].(map[string]any)
	body["totalRecordings"], body["uniqueSpeakers"] = totals["recordings"], totals["speakers"]
	body["totalDurationMs"], body["humanVerifiedDurationMs"] = durations["total"], durations["humanVerified"]
	body["trainingApprovedDurationMs"] = durations["trainingApproved"]
	body["pendingVerificationCount"] = queues["pendingVerification"]
	body["meanCer"], body["qualityFlags"], body["dailyGrowth"] = body["cerMean"], quality["flags"], body["growthByDay"]
	return httpx.JSON(w, http.StatusOK, body)
}

// recordingJSON is a recording as moderators see it, for the aliases v (voice_recordings) and
// a (its latest primary recogniser result).
const recordingJSON = `jsonb_build_object('id', v.id, 'userId', v.user_id, 'state', v.state, 'lifecycleState', v.lifecycle_state,
	'recordingMode', v.recording_mode, 'promptCategory', v.prompt_category, 'expectedTranscript', COALESCE(v.expected_transcript, ''),
	'contributorTranscript', v.contributor_transcript, 'finalVerifiedTranscript', v.final_verified_transcript,
	'activeTranscriptRevision', v.active_transcript_revision, 'activeTranscript', ` + activeTranscript + `, 'durationMs', v.duration_ms,
	'sampleRate', v.sample_rate, 'asrStatus', v.asr_status, 'confidenceTier', v.confidence_tier, 'wer', a.wer, 'cer', a.cer,
	'moderationFlagged', v.moderation_flagged, 'moderationClearedAt', v.moderation_cleared_at, 'escalatedToModerator', v.escalated_to_moderator,
	'qualityFlags', v.quality_flags, 'moderationFlags', v.moderation_flags, 'requiredPositiveReviews', v.required_positive_reviews,
	'speakerMetadata', v.speaker_metadata, 'rejectionReason', v.rejection_reason, 'verifiedAt', v.verified_at, 'createdAt', v.created_at,
	'votesCount', (SELECT COUNT(*) FROM voice_verifications x WHERE x.recording_id = v.id AND x.transcript_revision = v.active_transcript_revision
		AND x.invalidated_at IS NULL AND x.verdict <> 'skip'),
	'positiveVotes', (SELECT COUNT(*) FROM voice_verifications x WHERE x.recording_id = v.id AND x.transcript_revision = v.active_transcript_revision
		AND x.invalidated_at IS NULL AND x.verdict = 'exact_match'),
	'audioPath', '/api/v1/mod/recordings/' || v.id || '/audio')`

const latestASR = ` LEFT JOIN LATERAL (SELECT r.wer, r.cer FROM voice_asr_results r WHERE r.recording_id = v.id AND r.is_primary
	ORDER BY r.created_at DESC LIMIT 1) a ON TRUE `

func summaryOf(ctx context.Context, q store.Querier, id string) (json.RawMessage, error) {
	var out json.RawMessage
	err := q.QueryRow(ctx, `SELECT `+recordingJSON+` FROM voice_recordings v`+latestASR+`WHERE v.id = $1`, id).Scan(&out)
	if errors.Is(err, pgx.ErrNoRows) {
		err = httpx.NotFound()
	}
	return out, err
}

// AdminListRecordings answers GET /admin/voice/recordings: escalated and flagged first, then the
// oldest undecided. The moderator's own recordings are left out, because another moderator has to
// decide them; a search still finds them.
func (s *Service) AdminListRecordings(w http.ResponseWriter, r *http.Request) error {
	state, mode, tier := first(r, "state", "lifecycleState"), first(r, "mode", "recordingMode"), first(r, "tier", "confidenceTier")
	if state != "" && !slices.Contains(lifecycleStates, state) {
		return httpx.Invalid("state is not known.")
	}
	if mode != "" && mode != modeReadAloud && mode != modeNatural {
		return httpx.Invalid("mode must be read_aloud or natural_speech.")
	}
	if tier != "" && !slices.Contains([]string{TierHigh, TierNormal, TierPriority, TierSuspicious, TierUnavailable}, tier) {
		return httpx.Invalid("tier is not known.")
	}
	var flagged, escalated *bool
	for name, into := range map[string]**bool{"flagged": &flagged, "escalated": &escalated} {
		switch r.URL.Query().Get(name) {
		case "":
		case "true", "false":
			v := r.URL.Query().Get(name) == "true"
			*into = &v
		default:
			return httpx.Invalid(name + " must be true or false.")
		}
	}
	search := nepali.Clean(first(r, "q"))
	if len([]rune(search)) > 200 {
		return httpx.Invalid("q must be 200 characters or fewer.")
	}
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	rows, err := s.Store.Query(r.Context(), `SELECT `+recordingJSON+` FROM voice_recordings v`+latestASR+`
		WHERE v.state <> 'awaiting_upload' AND ($1 = '' OR v.lifecycle_state = $1) AND ($2 = '' OR v.recording_mode = $2)
		  AND ($3 = '' OR v.confidence_tier = $3)
		  AND ($4::boolean IS NULL OR (v.moderation_flagged AND v.moderation_cleared_at IS NULL) = $4)
		  AND ($5::boolean IS NULL OR v.escalated_to_moderator = $5)
		  AND ($6 = '' OR v.speaker_metadata->>'province' = $6) AND ($7 = '' OR v.prompt_category = $7)
		  AND ($8 = '' OR v.id::text = lower($8) OR strpos(lower(concat_ws(' ', v.expected_transcript, v.contributor_transcript,
			v.final_verified_transcript)), lower($8)) > 0)
		  AND ($8 <> '' OR v.user_id IS DISTINCT FROM $11::uuid)
		ORDER BY (v.escalated_to_moderator OR v.lifecycle_state = 'QUARANTINED') DESC,
			(v.state = 'stored' AND v.lifecycle_state NOT IN ('TRAINING_APPROVED', 'EVALUATION_RESERVED', 'REJECTED', 'WITHDRAWN')) DESC,
			v.created_at, v.id LIMIT $9 OFFSET $10`,
		state, mode, tier, flagged, escalated, first(r, "province"), first(r, "category"), search, limit+1, offset,
		auth.From(r).UserID)
	if err != nil {
		return err
	}
	items, err := pgx.CollectRows(rows, pgx.RowTo[json.RawMessage])
	if err != nil {
		return err
	}
	next := httpx.NextCursor(offset, limit, len(items))
	return httpx.JSON(w, http.StatusOK, map[string]any{"items": items[:min(limit, len(items))], "nextCursor": next})
}

// AdminGetRecording answers GET /admin/voice/recordings/{id} with the whole history.
func (s *Service) AdminGetRecording(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx := r.Context()
	body := map[string]any{}
	var recording, flags json.RawMessage
	err = s.Store.QueryRow(ctx, `SELECT `+recordingJSON+` || jsonb_build_object('rmsDbfs', v.rms_dbfs, 'peakDbfs', v.peak_dbfs,
			'noiseFloorDbfs', v.noise_floor_dbfs, 'snrDb', v.snr_db, 'clippedRatio', v.clipped_ratio, 'voicedRatio', v.voiced_ratio,
			'overlapRisk', v.overlap_risk, 'originalSampleRate', v.original_sample_rate, 'consentVersion', c.version_id,
			'trainingApprovedAt', v.training_approved_at, 'allowTrainingEval', c.allow_training_eval AND NOT `+consentWithdrawn+`,
			'allowPublicDataset', c.allow_public_dataset AND NOT `+withdrawn("withdraw_public")+`,
			'allowAttribution', c.allow_attribution AND NOT `+withdrawn("withdraw_attribution")+`), v.moderation_flags
		FROM voice_recordings v`+latestASR+`JOIN voice_consents c ON c.id = v.consent_id WHERE v.id = $1`, id).Scan(&recording, &flags)
	if errors.Is(err, pgx.ErrNoRows) {
		return httpx.NotFound()
	}
	if err != nil {
		return err
	}
	body["recording"], body["moderationFlags"] = recording, flags
	for name, query := range map[string]string{
		"asrResults": `SELECT id, model_name AS "modelName", model_version AS "modelVersion", is_primary AS "isPrimary", transcript,
			normalized_ref AS "normalizedRef", normalized_hyp AS "normalizedHyp", wer, cer, substitutions, deletions, insertions,
			completeness, confidence_tier AS "confidenceTier", latency_ms AS "latencyMs", created_at AS "createdAt"
			FROM voice_asr_results WHERE recording_id = $1 ORDER BY created_at DESC`,
		"qualityReports": `SELECT id, passed, rejection_code AS "rejectionCode", duration_ms AS "durationMs", rms_dbfs AS "rmsDbfs",
			peak_dbfs AS "peakDbfs", noise_floor_dbfs AS "noiseFloorDbfs", snr_db AS "snrDb", clipped_ratio AS "clippedRatio",
			voiced_ratio AS "voicedRatio", dc_offset AS "dcOffset", overlap_risk AS "overlapRisk", flags, created_at AS "createdAt"
			FROM voice_quality_reports WHERE recording_id = $1 ORDER BY created_at DESC`,
		"transcriptRevisions": `SELECT id, revision_no AS "revisionNo", source, transcript, author_user_id AS "authorUserId", notes,
			created_at AS "createdAt" FROM voice_transcript_revisions WHERE recording_id = $1 ORDER BY revision_no`,
		"votes": `SELECT x.id, x.transcript_revision AS "transcriptRevision", x.reviewer_user_id AS "reviewerUserId",
			COALESCE(m.reviewer_reliability, 1) AS "reviewerReliability", x.verdict, x.audio_quality_ok AS "audioQualityOk",
			x.transcript_correct AS "transcriptCorrect", x.proposed_transcript AS "proposedTranscript", x.listen_ms AS "listenMs",
			x.review_duration_ms AS "reviewDurationMs", x.notes, x.invalidated_at AS "invalidatedAt", x.created_at AS "createdAt"
			FROM voice_verifications x LEFT JOIN voice_user_metrics m ON m.user_id = x.reviewer_user_id
			WHERE x.recording_id = $1 ORDER BY x.created_at`,
		"lifecycleEvents": `SELECT seq, actor_kind AS "actorKind", actor_user_id AS "actorUserId", from_state AS "fromState",
			to_state AS "toState", reason, detail, created_at AS "createdAt" FROM voice_lifecycle_events WHERE recording_id = $1 ORDER BY seq`,
	} {
		var list json.RawMessage
		if err := s.Store.QueryRow(ctx, `SELECT COALESCE(jsonb_agg(t), '[]'::jsonb) FROM (`+query+`) t`, id).Scan(&list); err != nil {
			return err
		}
		body[name] = list
	}
	// The names the dashboard's client uses.
	body["verifications"], body["events"] = body["votes"], body["lifecycleEvents"]
	return httpx.JSON(w, http.StatusOK, body)
}

// withdrawn is the condition that the speaker took back one kind of consent; kind is a constant.
func withdrawn(kind string) string {
	return strings.Replace(consentWithdrawn, "'delete', 'withdraw_training'", "'"+kind+"'", 1)
}

type stateChange struct {
	State           string `json:"state"`
	Reason          string `json:"reason"`
	ClearModeration bool   `json:"clearModeration"`
	// Override approves a recording that people have not verified; the reason is then required.
	Override bool `json:"override"`
}

// setState applies one moderator decision.
func (s *Service) setState(ctx context.Context, id string, in stateChange, actorID, label string) error {
	if !slices.Contains(settableStates, in.State) {
		return httpx.Invalid("state cannot be set by a moderator.")
	}
	reason := nepali.Clean(in.Reason)
	if len([]rune(reason)) > 400 {
		return httpx.Invalid("reason must be 400 characters or fewer.")
	}
	if in.Override && len([]rune(reason)) < 3 {
		return httpx.Invalid("An override needs a reason.")
	}
	conflict := func(code, message string) error { return httpx.Fail(http.StatusConflict, code, message) }
	err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if err := lockConsensus(ctx, tx); err != nil {
			return err
		}
		rec, err := lockRecording(ctx, tx, id)
		if err != nil {
			return err
		}
		if rec.UserID != nil && *rec.UserID == actorID {
			return httpx.Fail(http.StatusForbidden, "self_moderation", "You cannot decide your own recording.")
		}
		from := rec.Lifecycle
		if from == stateWithdrawn {
			return conflict("state_conflict", "This recording was withdrawn.")
		}
		detail := map[string]any{"from": from, "to": in.State, "override": in.Override, "clearModeration": in.ClearModeration}
		if err := store.Audit(ctx, tx, &actorID, label, "voice.state", "voice_recording", id, detail); err != nil {
			return err
		}
		if in.State == stateWithdrawn {
			return nil // purged below, in its own transaction
		}
		if rec.State != "stored" {
			return conflict("not_stored", "The audio of this recording no longer exists.")
		}
		if in.ClearModeration {
			if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET moderation_flagged = FALSE, moderation_cleared_at = NOW(),
				moderation_cleared_by = $2 WHERE id = $1`, id, actorID); err != nil {
				return err
			}
			rec.Flagged, rec.Cleared = false, true
		}
		if in.State == stateQuarantined && !rec.blocked() {
			// Without the flag, a recording could leave quarantine unnoticed.
			if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET moderation_flagged = TRUE, moderation_cleared_at = NULL,
				moderation_cleared_by = NULL WHERE id = $1`, id); err != nil {
				return err
			}
		} else if rec.blocked() && in.State != stateQuarantined && in.State != stateRejected {
			return conflict("moderation_flagged", "Clear the moderation flags first.")
		}
		if isApproved(in.State) && rec.Transcript == "" {
			return conflict("no_transcript", "This recording has no transcript to approve.")
		}
		if in.State == stateTraining || in.State == stateEvaluation {
			var consented bool
			var split string
			if err := tx.QueryRow(ctx, `SELECT c.allow_training_eval AND NOT `+consentWithdrawn+`,
					COALESCE((SELECT split FROM voice_speaker_splits WHERE speaker_key = $2), '')
				FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id WHERE v.id = $1`,
				id, speakerKey(rec.UserID, rec.GuestHash)).Scan(&consented, &split); err != nil {
				return err
			}
			if !consented {
				return conflict("consent_invalid", "The speaker's consent does not allow this, or was withdrawn.")
			}
			if !isApproved(from) && !in.Override {
				return conflict("not_human_verified", "People have not verified this recording yet. Send override with a reason to approve it anyway.")
			}
			if in.State == stateEvaluation && (split == "train" || split == "validation") {
				return conflict("split_conflict", "This speaker is already in the "+split+" split and cannot be used for evaluation.")
			}
		}
		if reason == "" {
			reason = "moderator decision"
		}
		_, err = applyState(ctx, tx, rec, in.State, label, &actorID, reason, detail)
		return err
	})
	if err != nil || in.State != stateWithdrawn {
		return err
	}
	return s.purge(ctx, id, true, label, &actorID)
}

// AdminSetState answers POST /admin/voice/recordings/{id}/state.
func (s *Service) AdminSetState(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in stateChange
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	ctx := r.Context()
	if err := s.setState(ctx, id, in, auth.From(r).UserID, actorLabel(r)); err != nil {
		return err
	}
	recording, err := summaryOf(ctx, s.Store, id)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"recording": recording})
}

// AdminEditTranscript answers PATCH /admin/voice/recordings/{id}/transcript. The new text is one
// more revision; what the contributor wrote stays as it was.
func (s *Service) AdminEditTranscript(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in struct {
		Transcript string `json:"transcript"`
		Notes      string `json:"notes"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	transcript, notes := nepali.Clean(in.Transcript), nepali.Clean(in.Notes)
	if n := len([]rune(transcript)); n < 1 || n > maxTranscript || len([]rune(notes)) > 400 {
		return httpx.Invalid("transcript must be 1 to 1000 characters and notes at most 400.")
	}
	ctx, editor, label := r.Context(), auth.From(r).UserID, actorLabel(r)
	var revision json.RawMessage
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if err := lockConsensus(ctx, tx); err != nil {
			return err
		}
		rec, err := lockRecording(ctx, tx, id)
		if err != nil {
			return err
		}
		if rec.UserID != nil && *rec.UserID == editor {
			return httpx.Fail(http.StatusForbidden, "self_moderation", "You cannot edit your own recording.")
		}
		if rec.State != "stored" || rec.Lifecycle == stateWithdrawn {
			return httpx.Fail(http.StatusConflict, "state_conflict", "The audio of this recording no longer exists.")
		}
		var note *string
		if notes != "" {
			note = &notes
		}
		if err := addRevision(ctx, tx, rec, "moderator", transcript, &editor, note); err != nil {
			return err
		}
		// Earlier votes judged another text, so a disagreement about it is settled.
		if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET escalated_to_moderator = FALSE WHERE id = $1`, id); err != nil {
			return err
		}
		detail := map[string]any{"revision": rec.Revision}
		if err := lifecycleEvent(ctx, tx, id, &rec.Lifecycle, rec.Lifecycle, label, &editor, "transcript edited", detail); err != nil {
			return err
		}
		if err := store.Audit(ctx, tx, &editor, label, "voice.transcript", "voice_recording", id, detail); err != nil {
			return err
		}
		return tx.QueryRow(ctx, `SELECT jsonb_build_object('id', id, 'revisionNo', revision_no, 'source', source, 'transcript', transcript,
				'authorUserId', author_user_id, 'notes', notes, 'createdAt', created_at)
			FROM voice_transcript_revisions WHERE recording_id = $1 AND revision_no = $2`, id, rec.Revision).Scan(&revision)
	}); err != nil {
		return err
	}
	recording, err := summaryOf(ctx, s.Store, id)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"revision": revision, "recording": recording})
}

var bulkActions = map[string]stateChange{
	"approve_training":   {State: stateTraining},
	"reserve_evaluation": {State: stateEvaluation},
	"quarantine":         {State: stateQuarantined},
	"reject":             {State: stateRejected},
	"clear_to_verify":    {State: statePending, ClearModeration: true},
}

// AdminBulkAction answers POST /admin/voice/recordings/bulk. Each recording is decided by itself,
// under the same rules as a single one; those that fail are listed with the reason.
func (s *Service) AdminBulkAction(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		stateChange
		RecordingIDs []string `json:"recordingIds"`
		Action       string   `json:"action"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	change := in.stateChange
	if in.Action != "" {
		action, ok := bulkActions[in.Action]
		if !ok {
			return httpx.Invalid("action is not known.")
		}
		change.State, change.ClearModeration = action.State, action.ClearModeration || change.ClearModeration
	}
	ids := slices.Clone(in.RecordingIDs)
	slices.Sort(ids)
	ids = slices.Compact(ids)
	if len(ids) == 0 || len(ids) > maxBulk {
		return httpx.Invalid("recordingIds must hold 1 to 100 ids.")
	}
	if !slices.Contains(settableStates, change.State) {
		return httpx.Invalid("state cannot be set by a moderator.")
	}
	type failure struct {
		ID      string `json:"id"`
		Code    string `json:"code"`
		Message string `json:"message"`
	}
	failed, failures, updated := []string{}, []failure{}, 0
	for _, id := range ids {
		err := error(httpx.NotFound())
		if lab.UUID(id) {
			err = s.setState(r.Context(), id, change, auth.From(r).UserID, actorLabel(r))
		}
		var refusal *httpx.Error
		switch {
		case err == nil:
			updated++
		case errors.As(err, &refusal):
			failed = append(failed, id)
			failures = append(failures, failure{id, refusal.Code, strings.Join(refusal.Messages, " ")})
		default:
			return err
		}
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"updated": updated, "failed": failed, "failures": failures})
}

// AdminReevaluateUser answers POST /admin/voice/users/{id}/reevaluate.
func (s *Service) AdminReevaluateUser(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in struct {
		RestrictHours   int    `json:"restrictHours"`
		RevokeApprovals bool   `json:"revokeApprovals"`
		Reason          string `json:"reason"`
		// The dashboard asks for the two halves of revokeApprovals by name. They always go
		// together: a decision must not stand on votes that no longer count.
		InvalidateVotes  bool `json:"invalidateVotes"`
		ReopenRecordings bool `json:"reopenRecordings"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	reason := nepali.Clean(in.Reason)
	if n := len([]rune(reason)); n < 3 || n > 400 {
		return httpx.Invalid("reason must be 3 to 400 characters.")
	}
	if in.RestrictHours < 0 || in.RestrictHours > 24*365 {
		return httpx.Invalid("restrictHours must be 0 to 8760.")
	}
	ctx := r.Context()
	var out Reevaluation
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		out, err = ReevaluateUser(ctx, tx, auth.From(r).UserID, id, in.RestrictHours,
			in.RevokeApprovals || in.InvalidateVotes || in.ReopenRecordings, reason)
		return err
	}); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{
		"invalidatedVotes": out.InvalidatedVotes, "reopenedRecordings": out.ReopenedRecordings, "restrictedUntil": out.RestrictedUntil,
	})
}

// Moderation dictionary.

const termJSON = `jsonb_build_object('id', id, 'term', term, 'normalizedTerm', normalized_term, 'language', language,
	'category', category, 'severity', severity, 'matchMode', match_mode, 'active', active, 'notes', notes,
	'createdAt', created_at, 'updatedAt', updated_at)`

type termInput struct {
	Term      *string `json:"term"`
	Language  *string `json:"language"`
	Category  *string `json:"category"`
	Severity  *string `json:"severity"`
	MatchMode *string `json:"matchMode"`
	Active    *bool   `json:"active"`
	Notes     *string `json:"notes"`
}

// clean validates what is present and returns the normalized term when the term is.
func (in *termInput) clean() (*string, error) {
	for _, f := range []struct {
		name    string
		value   *string
		allowed []string
	}{
		{"language", in.Language, []string{"ne_deva", "ne_roman", "hi", "en"}},
		{"category", in.Category, []string{"profanity", "harassment", "sexual", "threat", "spam"}},
		{"severity", in.Severity, []string{"flag", "quarantine"}},
		{"matchMode", in.MatchMode, []string{"word", "stem", "obfuscated"}},
	} {
		if f.value != nil && !slices.Contains(f.allowed, *f.value) {
			return nil, httpx.Invalid(f.name + " is not a known value.")
		}
	}
	if in.Notes != nil {
		notes := nepali.Clean(*in.Notes)
		if len([]rune(notes)) > 300 {
			return nil, httpx.Invalid("notes must be 300 characters or fewer.")
		}
		in.Notes = &notes
	}
	if in.Term == nil {
		return nil, nil
	}
	term := nepali.Clean(*in.Term)
	normalized := NormalizeForModeration(term)
	for _, text := range []string{term, normalized} {
		if n := len([]rune(text)); n < 2 || n > 120 {
			return nil, httpx.Invalid("term must be 2 to 120 characters.")
		}
	}
	in.Term = &term
	return &normalized, nil
}

func termFailure(err error) error {
	if store.IsUnique(err, "") {
		return httpx.Fail(http.StatusConflict, "duplicate", "That term already exists for this language.")
	}
	if errors.Is(err, pgx.ErrNoRows) {
		return httpx.NotFound()
	}
	return err
}

// AdminModerationTerms answers GET /admin/voice/moderation-terms.
func (s *Service) AdminModerationTerms(w http.ResponseWriter, r *http.Request) error {
	var terms json.RawMessage
	if err := s.Store.QueryRow(r.Context(), `SELECT COALESCE(jsonb_agg(`+termJSON+` ORDER BY language, normalized_term), '[]')
		FROM voice_moderation_terms`).Scan(&terms); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"terms": terms})
}

// changeTerm runs one audited change of the dictionary. Uploads read it live, so it applies to the
// next recording. The audit row names the term's id, not the word.
func (s *Service) changeTerm(r *http.Request, action, query string, args ...any) (json.RawMessage, error) {
	ctx, admin := r.Context(), auth.From(r).UserID
	var id string
	var term json.RawMessage
	err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if err := tx.QueryRow(ctx, query+` RETURNING id, `+termJSON, args...).Scan(&id, &term); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "voice.term."+action, "voice_moderation_term", id, nil)
	})
	return term, termFailure(err)
}

// AdminCreateModerationTerm answers POST /admin/voice/moderation-terms.
func (s *Service) AdminCreateModerationTerm(w http.ResponseWriter, r *http.Request) error {
	var in termInput
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if in.Term == nil || in.Language == nil || in.Category == nil {
		return httpx.Invalid("term, language and category are required.")
	}
	normalized, err := in.clean()
	if err != nil {
		return err
	}
	term, err := s.changeTerm(r, "create", `INSERT INTO voice_moderation_terms
		(term, normalized_term, language, category, severity, match_mode, active, notes, updated_by)
		VALUES ($1, $2, $3, $4, COALESCE($5, 'quarantine'), COALESCE($6, 'word'), COALESCE($7, TRUE), NULLIF($8, ''), $9)`,
		in.Term, normalized, in.Language, in.Category, in.Severity, in.MatchMode, in.Active, in.Notes, auth.From(r).UserID)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusCreated, map[string]any{"term": term})
}

// AdminUpdateModerationTerm answers PATCH /admin/voice/moderation-terms/{id}.
func (s *Service) AdminUpdateModerationTerm(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in termInput
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	normalized, err := in.clean()
	if err != nil {
		return err
	}
	term, err := s.changeTerm(r, "update", `UPDATE voice_moderation_terms SET term = COALESCE($2, term),
		normalized_term = COALESCE($3, normalized_term), language = COALESCE($4, language), category = COALESCE($5, category),
		severity = COALESCE($6, severity), match_mode = COALESCE($7, match_mode), active = COALESCE($8, active),
		notes = CASE WHEN $9::text IS NULL THEN notes ELSE NULLIF($9::text, '') END, updated_by = $10, updated_at = NOW() WHERE id = $1`,
		id, in.Term, normalized, in.Language, in.Category, in.Severity, in.MatchMode, in.Active, in.Notes, auth.From(r).UserID)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"term": term})
}

// AdminDeleteModerationTerm answers DELETE /admin/voice/moderation-terms/{id}.
func (s *Service) AdminDeleteModerationTerm(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	if _, err := s.changeTerm(r, "delete", `DELETE FROM voice_moderation_terms WHERE id = $1`, id); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, nil)
}

// AdminGetConfig answers GET /admin/voice/config.
func (s *Service) AdminGetConfig(w http.ResponseWriter, r *http.Request) error {
	c, err := loadSettings(r.Context(), s.Store)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"config": c})
}

// validate holds the bounds of the table, so that a mistake is a clear 400.
func (c pipelineConfig) validate() error {
	switch {
	case c.WERHighMax <= 0 || c.WERNormalMax <= c.WERHighMax || c.WERPriorityMax <= c.WERNormalMax || c.WERPriorityMax > 1 || c.WERNormalMax >= 1:
		return httpx.Invalid("The WER limits must rise from werHighMax over werNormalMax to werPriorityMax, between 0 and 1.")
	case c.MinPositiveReviews < 2 || c.MinPositiveReviews > 5:
		return httpx.Invalid("minPositiveReviews must be 2 to 5.")
	case c.DifficultPositiveReviews < 2 || c.DifficultPositiveReviews > 7:
		return httpx.Invalid("difficultPositiveReviews must be 2 to 7.")
	case c.MaxRecordingsPerPrompt < 1 || c.MaxRecordingsPerPrompt > 500:
		return httpx.Invalid("maxRecordingsPerPrompt must be 1 to 500.")
	case c.MaxSpeakerSharePct < 1 || c.MaxSpeakerSharePct > 100:
		return httpx.Invalid("maxSpeakerSharePct must be 1 to 100.")
	case c.MinReviewMs < 0 || c.MinReviewMs > 30000:
		return httpx.Invalid("minReviewMs must be 0 to 30000.")
	}
	return nil
}

// AdminUpdateConfig answers PATCH /admin/voice/config; absent fields keep their value.
func (s *Service) AdminUpdateConfig(w http.ResponseWriter, r *http.Request) error {
	var patch json.RawMessage
	if err := httpx.Decode(r, &patch); err != nil {
		return err
	}
	ctx, admin := r.Context(), auth.From(r).UserID
	var c pipelineConfig
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `SELECT 1 FROM voice_pipeline_config WHERE id = 1 FOR UPDATE`); err != nil {
			return err
		}
		before, err := loadSettings(ctx, tx)
		if err != nil {
			return err
		}
		c = before
		// Decoding over the current values changes only the fields that were sent.
		if err := httpx.DecodeBytes(patch, &c); err != nil {
			return err
		}
		if err := c.validate(); err != nil {
			return err
		}
		c.UpdatedAt = time.Now().UTC()
		if _, err := tx.Exec(ctx, `UPDATE voice_pipeline_config SET wer_high_max = $1, wer_normal_max = $2, wer_priority_max = $3,
			min_positive_reviews = $4, difficult_positive_reviews = $5, max_recordings_per_prompt = $6, max_speaker_share_pct = $7,
			min_review_ms = $8, updated_by = $9, updated_at = $10 WHERE id = 1`, c.WERHighMax, c.WERNormalMax, c.WERPriorityMax,
			c.MinPositiveReviews, c.DifficultPositiveReviews, c.MaxRecordingsPerPrompt, c.MaxSpeakerSharePct, c.MinReviewMs, admin, c.UpdatedAt); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "voice.config", "voice_pipeline_config", "1", map[string]any{"before": before, "after": c})
	}); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"config": c})
}

// SyncSubmissionDecision keeps voice_recordings.lifecycle_state synchronized when a moderator
// decides a voice_prompt submission via the general /mod/submissions/{id}/decision route, while
// strictly enforcing moderation-flag, consent, withdrawal, and speaker-split invariants.
func SyncSubmissionDecision(ctx context.Context, tx pgx.Tx, submissionID, decision, moderatorID, reason string) error {
	var recID string
	err := tx.QueryRow(ctx, `SELECT recording_id FROM sub_voice_prompt WHERE submission_id = $1`, submissionID).Scan(&recID)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil
	}
	if err != nil {
		return err
	}
	rec, err := lockRecording(ctx, tx, recID)
	if err != nil {
		return err
	}
	from := rec.Lifecycle
	conflict := func(code, msg string) error { return httpx.Fail(http.StatusConflict, code, msg) }
	switch decision {
	case "accept":
		if from == stateWithdrawn || rec.State != "stored" {
			return conflict("not_stored", "The audio of this recording no longer exists.")
		}
		if rec.blocked() {
			return conflict("moderation_flagged", "Clear the moderation flags first.")
		}
		if from == stateEvaluation {
			return conflict("split_conflict", "This recording is reserved for evaluation.")
		}
		if rec.Transcript == "" {
			return conflict("no_transcript", "This recording has no transcript to approve.")
		}
		var consented bool
		var split string
		if err := tx.QueryRow(ctx, `SELECT c.allow_training_eval AND NOT `+consentWithdrawn+`,
				COALESCE((SELECT split FROM voice_speaker_splits WHERE speaker_key = $2), '')
			FROM voice_recordings v JOIN voice_consents c ON c.id = v.consent_id WHERE v.id = $1`,
			recID, speakerKey(rec.UserID, rec.GuestHash)).Scan(&consented, &split); err != nil {
			return err
		}
		if !consented {
			return conflict("consent_invalid", "The speaker's consent does not allow this, or was withdrawn.")
		}
		if split == splitEvaluation {
			return conflict("split_conflict", "This speaker is reserved for evaluation.")
		}
		if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET lifecycle_state = 'TRAINING_APPROVED',
				escalated_to_moderator = FALSE,
				verified_at = COALESCE(verified_at, NOW()),
				final_verified_transcript = COALESCE(NULLIF(final_verified_transcript, ''), NULLIF($2, '')),
				training_approved_at = COALESCE(training_approved_at, NOW()),
				training_approved_by = COALESCE(training_approved_by, $3::uuid)
			WHERE id = $1`, recID, rec.Transcript, moderatorID); err != nil {
			return err
		}
		return lifecycleEvent(ctx, tx, recID, &from, stateTraining, "moderator", &moderatorID, reason,
			map[string]any{"via": "mod_submission_decision", "override": !isApproved(from)})
	case "reject":
		if from == stateWithdrawn {
			return nil
		}
		if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET lifecycle_state = 'REJECTED',
				escalated_to_moderator = FALSE, rejection_reason = $2 WHERE id = $1`, recID, reason); err != nil {
			return err
		}
		return lifecycleEvent(ctx, tx, recID, &from, stateRejected, "moderator", &moderatorID, reason,
			map[string]any{"via": "mod_submission_decision"})
	case "reopen":
		if from == stateWithdrawn {
			return nil
		}
		if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET lifecycle_state = 'NEEDS_ADDITIONAL_REVIEW',
				training_approved_at = NULL, training_approved_by = NULL WHERE id = $1`, recID); err != nil {
			return err
		}
		return lifecycleEvent(ctx, tx, recID, &from, stateMoreReview, "moderator", &moderatorID, reason,
			map[string]any{"via": "mod_submission_decision"})
	case "release":
		if from == stateWithdrawn || rec.blocked() {
			return nil
		}
		if _, err := tx.Exec(ctx, `UPDATE voice_recordings SET lifecycle_state = 'PENDING_VERIFICATION',
				escalated_to_moderator = FALSE WHERE id = $1`, recID); err != nil {
			return err
		}
		return lifecycleEvent(ctx, tx, recID, &from, statePending, "moderator", &moderatorID, reason,
			map[string]any{"via": "mod_submission_decision"})
	}
	return nil
}
