package translit

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"regexp"
	"slices"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/voice"
)

// analyticsSQL computes every dataset metric in one statement. Rates are shares from 0 to 1.
// A sentence is "decided" once people verified, rejected or rewrote it, and "wrong" when what was
// generated did not survive that.
const analyticsSQL = `WITH s AS (SELECT id, category, verification_status AS status, roman_sha256, unicode_sha256, created_at, verified_at,
			verified_at IS NOT NULL AS human, unicode_text <> original_unicode_text AS corrected, validation_method, akshar_disagrees,
			is_audit_sample, human_review_count, alternative_roman_variants, vocabulary_coverage FROM translit_sentences),
	d AS (SELECT *, (human OR corrected OR status = 'REJECTED') AS decided, (corrected OR status = 'REJECTED') AS wrong FROM s),
	days AS (SELECT generate_series((NOW() AT TIME ZONE 'Asia/Kathmandu')::date - 29, (NOW() AT TIME ZONE 'Asia/Kathmandu')::date, '1 day')::date AS day),
	added AS (SELECT (created_at AT TIME ZONE 'Asia/Kathmandu')::date AS day, COUNT(*) AS n FROM s GROUP BY 1),
	reviewed AS (SELECT (created_at AT TIME ZONE 'Asia/Kathmandu')::date AS day, COUNT(*) AS n FROM translit_reviews
		WHERE verdict <> 'skip' AND invalidated_at IS NULL GROUP BY 1),
	verified AS (SELECT (verified_at AT TIME ZONE 'Asia/Kathmandu')::date AS day, COUNT(*) AS n FROM s WHERE verified_at IS NOT NULL GROUP BY 1),
	rewritten AS (SELECT (created_at AT TIME ZONE 'Asia/Kathmandu')::date AS day, COUNT(*) AS n FROM translit_revisions
		WHERE source IN ('human_correction', 'human_blind', 'moderator') GROUP BY 1)
	SELECT jsonb_build_object(
		'totalPairs', (SELECT COUNT(*) FROM s),
		'uniqueRoman', (SELECT COUNT(DISTINCT roman_sha256) FROM s),
		'uniqueUnicode', (SELECT COUNT(DISTINCT unicode_sha256) FROM s),
		'byStatus', (SELECT COALESCE(jsonb_object_agg(status, n), '{}') FROM (SELECT status, COUNT(*) AS n FROM s GROUP BY 1) x),
		'autoValidated', (SELECT COUNT(*) FROM s WHERE validation_method <> ''
			AND status IN ('SYNTHETIC_VALIDATED', 'SYNTHETIC_HIGH_CONFIDENCE', 'PENDING_HUMAN_VERIFICATION')),
		'humanVerified', (SELECT COUNT(*) FROM s WHERE human),
		'humanCorrected', (SELECT COUNT(*) FROM s WHERE corrected),
		'multipleValidTargets', (SELECT COUNT(*) FROM s WHERE status = 'MULTIPLE_VALID_TARGETS'),
		'rejected', (SELECT COUNT(*) FROM s WHERE status = 'REJECTED'),
		'quarantined', (SELECT COUNT(*) FROM s WHERE status = 'QUARANTINED'),
		'vocabCoverageCount', (SELECT COUNT(DISTINCT w.word) FROM s CROSS JOIN LATERAL jsonb_array_elements_text(s.vocabulary_coverage) w(word)
			WHERE s.status NOT IN ('REJECTED', 'QUARANTINED')),
		'romanizationDiversityAvg', (SELECT COALESCE(AVG(1 + jsonb_array_length(alternative_roman_variants)), 0)::float8 FROM s),
		'humanVerificationAccuracy', (SELECT COALESCE(COUNT(*) FILTER (WHERE NOT wrong)::float8 / NULLIF(COUNT(*), 0), 0) FROM d WHERE decided),
		'reviewerAgreementRate', (SELECT COALESCE(SUM(reviews_agreed)::float8 / NULLIF(SUM(reviews_agreed + reviews_disagreed), 0), 0)
			FROM translit_user_metrics),
		'generationErrorRate', (SELECT COALESCE(COUNT(*) FILTER (WHERE wrong)::float8 / NULLIF(COUNT(*), 0), 0)
			FROM d WHERE decided OR human_review_count > 0),
		'aksharDisagreementRate', (SELECT COALESCE(COUNT(*) FILTER (WHERE akshar_disagrees)::float8 / NULLIF(COUNT(*), 0), 0) FROM s),
		'auditSampleErrorRate', (SELECT COALESCE(COUNT(*) FILTER (WHERE wrong)::float8 / NULLIF(COUNT(*), 0), 0)
			FROM d WHERE decided AND is_audit_sample),
		'dailyGrowth', (SELECT jsonb_agg(jsonb_build_object('date', days.day, 'added', COALESCE(a.n, 0), 'reviews', COALESCE(r.n, 0),
			'verified', COALESCE(v.n, 0), 'corrected', COALESCE(c.n, 0)) ORDER BY days.day)
			FROM days LEFT JOIN added a ON a.day = days.day LEFT JOIN reviewed r ON r.day = days.day
				LEFT JOIN verified v ON v.day = days.day LEFT JOIN rewritten c ON c.day = days.day),
		'categoryDistribution', (SELECT jsonb_object_agg(c.name, (SELECT COUNT(*) FROM s WHERE s.category = c.name))
			FROM unnest($1::text[]) c(name)),
		'flaggedUsers', (SELECT COALESCE(jsonb_agg(f), '[]') FROM (SELECT m.user_id AS "userId", u.display_name AS "displayName",
			m.is_trusted_reviewer AS "isTrustedReviewer", m.reviews_total AS "reviewsTotal", m.reviews_agreed AS "reviewsAgreed",
			m.reviews_disagreed AS "reviewsDisagreed", m.corrections_proposed AS "correctionsProposed",
			m.corrections_accepted AS "correctionsAccepted", m.blind_submissions AS "blindSubmissions", m.blind_matches AS "blindMatches",
			m.roman_variants_added AS "romanVariantsAdded", m.rapid_review_flags AS "rapidReviewFlags",
			m.reviewer_reliability AS "reviewerReliability"
			FROM translit_user_metrics m JOIN users u ON u.id = m.user_id
			WHERE m.rapid_review_flags > 0 OR (m.reviews_agreed + m.reviews_disagreed >= 5 AND m.reviewer_reliability < 0.6)
			ORDER BY m.rapid_review_flags DESC, m.reviewer_reliability, m.user_id LIMIT 50) f))`

// AdminAnalytics answers GET /admin/translit/analytics.
func (s *Service) AdminAnalytics(w http.ResponseWriter, r *http.Request) error {
	var raw json.RawMessage
	if err := s.Store.QueryRow(r.Context(), analyticsSQL, categories).Scan(&raw); err != nil {
		return err
	}
	body := map[string]any{}
	if err := json.Unmarshal(raw, &body); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, body)
}

// summaryJSON is a sentence as moderators list it, for the alias s.
const summaryJSON = `jsonb_build_object('id', s.id, 'sentenceGroupId', s.sentence_group_id, 'romanText', s.roman_text,
	'unicodeText', s.unicode_text, 'originalRomanText', s.original_roman_text, 'originalUnicodeText', s.original_unicode_text,
	'category', s.category, 'register', s.register, 'lengthBucket', s.length_bucket, 'difficulty', s.difficulty,
	'hasCodeMix', s.has_code_mix, 'hasIntentionalTypo', s.has_intentional_typo, 'isAmbiguous', s.is_ambiguous,
	'aksharDisagrees', s.akshar_disagrees, 'aksharCer', s.akshar_cer, 'confidenceScore', s.confidence_score,
	'moderationFlagged', s.moderation_flagged AND s.moderation_cleared_at IS NULL, 'escalatedToModerator', s.escalated_to_moderator,
	'isAuditSample', s.is_audit_sample, 'verificationStatus', s.verification_status, 'priorityScore', s.priority_score,
	'requiredReviews', s.required_reviews, 'humanReviewCount', s.human_review_count, 'activeRevisionNo', s.active_revision_no,
	'datasetSplit', s.dataset_split, 'createdAt', s.created_at, 'updatedAt', s.updated_at)`

// detailJSON is everything else a moderator sees of one sentence. Two calls to
// jsonb_build_object stay under PostgreSQL's limit of 100 arguments each.
const detailJSON = summaryJSON + ` || jsonb_build_object('alternativeUnicodeTargets', s.alternative_unicode_targets,
	'alternativeRomanVariants', s.alternative_roman_variants, 'correctedGrammarText', s.corrected_grammar_text,
	'languageSpans', s.language_spans, 'vocabularyCoverage', s.vocabulary_coverage, 'romanVariantTags', s.roman_variant_tags,
	'generationMethod', s.generation_method, 'generationModel', s.generation_model, 'validationMethod', s.validation_method,
	'validationModel', s.validation_model, 'aksharEngineOutput', s.akshar_engine_output, 'aksharEngineVersion', s.akshar_engine_version,
	'validatorAgreement', s.validator_agreement, 'qualityFlags', s.quality_flags, 'moderationFlags', s.moderation_flags,
	'moderationClearedAt', s.moderation_cleared_at, 'provenance', s.provenance, 'license', s.license, 'batchId', s.batch_id,
	'verifiedAt', s.verified_at, 'approvedAt', s.approved_at, 'approvedBy', s.approved_by)`

func summaryOf(ctx context.Context, q store.Querier, id string) (json.RawMessage, error) {
	var out json.RawMessage
	err := q.QueryRow(ctx, `SELECT `+summaryJSON+` FROM translit_sentences s WHERE s.id = $1`, id).Scan(&out)
	if errors.Is(err, pgx.ErrNoRows) {
		err = httpx.NotFound()
	}
	return out, err
}

// AdminList answers GET /admin/translit/sentences: escalated and reported first, then by priority.
func (s *Service) AdminList(w http.ResponseWriter, r *http.Request) error {
	query := r.URL.Query()
	status, category, difficulty := query.Get("status"), query.Get("category"), query.Get("difficulty")
	if status != "" && !slices.Contains(statuses, status) {
		return httpx.Invalid("status is not known.")
	}
	if category != "" && !slices.Contains(categories, category) {
		return httpx.Invalid("category is not known.")
	}
	if difficulty != "" && !slices.Contains(difficulties, difficulty) {
		return httpx.Invalid("difficulty is not known.")
	}
	var codeMix, disagrees, escalated, flagged, audit *bool
	for name, into := range map[string]**bool{"codeMix": &codeMix, "aksharDisagrees": &disagrees, "escalated": &escalated,
		"flagged": &flagged, "auditSample": &audit} {
		switch query.Get(name) {
		case "":
		case "true", "false":
			v := query.Get(name) == "true"
			*into = &v
		default:
			return httpx.Invalid(name + " must be true or false.")
		}
	}
	search := nepali.Clean(query.Get("q"))
	if len([]rune(search)) > 200 {
		return httpx.Invalid("q must be 200 characters or fewer.")
	}
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	rows, err := s.Store.Query(r.Context(), `SELECT `+summaryJSON+` FROM translit_sentences s
		WHERE ($1 = '' OR s.verification_status = $1) AND ($2 = '' OR s.category = $2) AND ($3 = '' OR s.difficulty = $3)
		  AND ($4::boolean IS NULL OR s.has_code_mix = $4) AND ($5::boolean IS NULL OR s.akshar_disagrees = $5)
		  AND ($6::boolean IS NULL OR s.escalated_to_moderator = $6)
		  AND ($7::boolean IS NULL OR (s.moderation_flagged AND s.moderation_cleared_at IS NULL) = $7)
		  AND ($8::boolean IS NULL OR s.is_audit_sample = $8)
		  AND ($9 = '' OR s.id::text = lower($9) OR strpos(lower(concat_ws(' ', s.roman_text, s.unicode_text)), lower($9)) > 0)
		ORDER BY (s.escalated_to_moderator OR s.verification_status = 'QUARANTINED') DESC, s.priority_score DESC, s.created_at, s.id
		LIMIT $10 OFFSET $11`,
		status, category, difficulty, codeMix, disagrees, escalated, flagged, audit, search, limit+1, offset)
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

// AdminGet answers GET /admin/translit/sentences/{id} with the whole history.
func (s *Service) AdminGet(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	ctx := r.Context()
	var one json.RawMessage
	err = s.Store.QueryRow(ctx, `SELECT `+detailJSON+` FROM translit_sentences s WHERE s.id = $1`, id).Scan(&one)
	if errors.Is(err, pgx.ErrNoRows) {
		return httpx.NotFound()
	}
	if err != nil {
		return err
	}
	body := map[string]any{"sentence": one}
	for name, query := range map[string]string{
		"revisions": `SELECT id, revision_no AS "revisionNo", source, unicode_text AS "unicodeText",
			alternative_unicode_targets AS "alternativeUnicodeTargets", corrected_grammar_text AS "correctedGrammarText",
			author_user_id AS "authorUserId", notes, created_at AS "createdAt" FROM translit_revisions
			WHERE sentence_id = $1 ORDER BY revision_no`,
		"reviews": `SELECT id, revision_no AS "revisionNo", reviewer_user_id AS "reviewerUserId", review_mode AS "reviewMode", verdict,
			proposed_unicode AS "proposedUnicode", proposed_roman AS "proposedRoman", accepted_targets AS "acceptedTargets",
			corrected_grammar AS "correctedGrammar", matches_ai AS "matchesAi", review_duration_ms AS "reviewDurationMs",
			is_trusted_reviewer AS "isTrustedReviewer", notes, invalidated_at AS "invalidatedAt",
			invalidation_reason AS "invalidationReason", created_at AS "createdAt"
			FROM translit_reviews WHERE sentence_id = $1 ORDER BY created_at, id`,
		"romanContributions": `SELECT id, user_id AS "userId", roman_text AS "romanText", matches_existing AS "matchesExisting",
			created_at AS "createdAt" FROM translit_roman_contributions WHERE sentence_id = $1 ORDER BY created_at, id`,
		"lifecycleEvents": `SELECT seq, from_status AS "fromStatus", to_status AS "toStatus", actor_kind AS "actorKind",
			actor_user_id AS "actorUserId", reason, detail, created_at AS "createdAt" FROM translit_lifecycle_events
			WHERE sentence_id = $1 ORDER BY seq`,
	} {
		var list json.RawMessage
		if err := s.Store.QueryRow(ctx, `SELECT COALESCE(jsonb_agg(t), '[]'::jsonb) FROM (`+query+`) t`, id).Scan(&list); err != nil {
			return err
		}
		body[name] = list
	}
	return httpx.JSON(w, http.StatusOK, body)
}

// settableStates are the ones a moderator may choose; the others belong to ingest and reviewers.
var settableStates = []string{statusPending, statusVerified, statusMultiple, statusQuarantined, statusRejected,
	statusTraining, statusEvaluation}

type stateChange struct {
	State           string `json:"state"`
	Reason          string `json:"reason"`
	ClearModeration bool   `json:"clearModeration"`
	// Override approves a sentence that people have not verified; the reason is then required.
	// It never makes a sentence HUMAN_VERIFIED.
	Override bool `json:"override"`
}

func conflict(code, message string) error { return httpx.Fail(http.StatusConflict, code, message) }

// splitAllows refuses an approval that would let one text reach both training and evaluation.
func splitAllows(ctx context.Context, tx pgx.Tx, sent *sentence, state string) error {
	var group string
	var trained, reserved bool
	// trained: this text, or one of its group, is already in a training or validation split.
	// reserved: this text, or one of its group, is held for evaluation.
	if err := tx.QueryRow(ctx, `WITH same AS (SELECT sentence_group_id, verification_status, id FROM translit_sentences
				WHERE sentence_group_id = $1 OR unicode_sha256 = $3 OR roman_sha256 = $4)
			SELECT COALESCE((SELECT split FROM translit_group_splits WHERE sentence_group_id = $1), ''),
				EXISTS (SELECT 1 FROM same JOIN translit_group_splits g USING (sentence_group_id) WHERE g.split <> 'evaluation'),
				EXISTS (SELECT 1 FROM same WHERE id <> $2 AND verification_status = 'EVALUATION_RESERVED')
					OR EXISTS (SELECT 1 FROM same JOIN translit_group_splits g USING (sentence_group_id) WHERE g.split = 'evaluation')`,
		sent.GroupID, sent.ID, hashHex(nepali.Clean(sent.Unicode)), hashHex(sent.RomanNormalized)).Scan(&group, &trained, &reserved); err != nil {
		return err
	}
	switch {
	case state == statusEvaluation && trained:
		return conflict("split_conflict", "This sentence is already in a training or validation split and cannot be used for evaluation.")
	case state == statusTraining && (group == "evaluation" || reserved):
		return conflict("split_conflict", "This sentence is held for evaluation and cannot be used for training.")
	}
	return nil
}

// setState applies one moderator decision inside a transaction that holds both locks.
func setState(ctx context.Context, tx pgx.Tx, cfg Config, id string, in stateChange, actorID, label string) error {
	sent, err := lockSentence(ctx, tx, id)
	if err != nil {
		return err
	}
	from := sent.Status
	detail := map[string]any{"from": from, "to": in.State, "override": in.Override, "clearModeration": in.ClearModeration}
	if err := store.Audit(ctx, tx, &actorID, label, "translit.state", "translit_sentence", id, detail); err != nil {
		return err
	}
	if in.ClearModeration {
		if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET moderation_flagged = FALSE, moderation_cleared_at = NOW(),
			moderation_cleared_by = $2 WHERE id = $1`, id, actorID); err != nil {
			return err
		}
		sent.Flagged, sent.Cleared = false, true
	}
	if in.State == statusQuarantined {
		// Without the flag, a sentence could leave quarantine unnoticed.
		if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET moderation_flagged = TRUE, moderation_cleared_at = NULL,
			moderation_cleared_by = NULL WHERE id = $1`, id); err != nil {
			return err
		}
	} else if sent.blocked() && in.State != statusRejected {
		return conflict("moderation_flagged", "Clear the moderation flags first.")
	}

	revisions, err := loadRevisions(ctx, tx, id)
	if err != nil {
		return err
	}
	start := lineageStart(revisions, sent.ActiveRevision, sent.Unicode)
	reviews, err := loadReviews(ctx, tx, id, start)
	if err != nil {
		return err
	}
	all := stances(sent.Unicode, sent.Alternatives, reviews)

	switch in.State {
	case statusVerified, statusMultiple:
		// The moderator counts as a trusted reviewer, and still needs one independent person.
		own, err := contributed(ctx, tx, sent, revisions, actorID)
		if err != nil {
			return err
		}
		if own {
			return httpx.Fail(http.StatusForbidden, "self_moderation", "You cannot verify your own text.")
		}
		if !slices.ContainsFunc(all, func(x stance) bool { return x.endorses && x.reviewer != actorID }) {
			return conflict("not_human_verified", "No independent reviewer has confirmed this text yet.")
		}
		if in.State == statusMultiple && len(targets(sent.Unicode, sent.Alternatives)) < 2 {
			return conflict("no_alternatives", "This sentence has only one accepted text.")
		}
	case statusTraining, statusEvaluation:
		verified := from == statusVerified || from == statusMultiple ||
			((from == statusTraining || from == statusEvaluation) && sent.Verified)
		if !verified && !in.Override {
			return conflict("not_human_verified", "People have not verified this sentence yet. Send override with a reason to approve it anyway.")
		}
		if err := splitAllows(ctx, tx, sent, in.State); err != nil {
			return err
		}
		if in.State == statusEvaluation {
			// Reserved for ever: no export can put the group anywhere else afterwards.
			if _, err := tx.Exec(ctx, `INSERT INTO translit_group_splits (sentence_group_id, split) VALUES ($1, 'evaluation')
				ON CONFLICT (sentence_group_id) DO NOTHING`, sent.GroupID); err != nil {
				return err
			}
			if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET dataset_split = 'evaluation' WHERE sentence_group_id = $1`,
				sent.GroupID); err != nil {
				return err
			}
		}
	case statusPending:
		// Reopening a decision discards the reviews that led to it, or it would settle again at once.
		if _, err := tx.Exec(ctx, `UPDATE translit_reviews SET invalidated_at = NOW(), invalidated_by = $2,
				invalidation_reason = 'reopened by a moderator' WHERE sentence_id = $1 AND revision_no >= $3 AND invalidated_at IS NULL`,
			id, actorID, start); err != nil {
			return err
		}
		sent.Required = cfg.MinAgreeingReviews
	}

	sent.Escalated = false
	reason := in.Reason
	if reason == "" {
		reason = "moderator decision"
	}
	if err := setStatus(ctx, tx, sent, in.State, label, &actorID, reason, detail); err != nil {
		return err
	}
	if (in.State == statusVerified || in.State == statusMultiple || in.State == statusRejected) && from != in.State {
		if _, err := settle(ctx, tx, sent, revisions, start, all); err != nil {
			return err
		}
	}
	return nil
}

// AdminSetState answers POST /admin/translit/sentences/{id}/state.
func (s *Service) AdminSetState(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in stateChange
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if !slices.Contains(settableStates, in.State) {
		return httpx.Invalid("state cannot be set by a moderator.")
	}
	in.Reason = nepali.Clean(in.Reason)
	if len([]rune(in.Reason)) > 400 || !printable(in.Reason) {
		return httpx.Invalid("reason must be 400 characters or fewer.")
	}
	if in.Override && len([]rune(in.Reason)) < 3 {
		return httpx.Invalid("An override needs a reason.")
	}
	ctx := r.Context()
	cfg, err := loadConfig(ctx, s.Store)
	if err != nil {
		return err
	}
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if err := lockSplits(ctx, tx); err != nil {
			return err
		}
		if err := lockConsensus(ctx, tx); err != nil {
			return err
		}
		return setState(ctx, tx, cfg, id, in, auth.From(r).UserID, actorLabel(r))
	}); err != nil {
		return err
	}
	summary, err := summaryOf(ctx, s.Store, id)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"sentence": summary})
}

type editInput struct {
	UnicodeText               string    `json:"unicodeText"`
	AlternativeUnicodeTargets *[]string `json:"alternativeUnicodeTargets"`
	CorrectedGrammarText      *string   `json:"correctedGrammarText"`
	Notes                     string    `json:"notes"`
}

// AdminEdit answers PATCH /admin/translit/sentences/{id}/edit. The edit is one more revision; the
// originals stay as they were. A changed primary text needs independent verification again.
func (s *Service) AdminEdit(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in editInput
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	text, err := cleanUnicode("unicodeText", in.UnicodeText)
	if err != nil {
		return err
	}
	notes := nepali.Clean(in.Notes)
	if len([]rune(notes)) > maxNotes || !printable(notes) {
		return httpx.Invalid("notes must be 500 characters or fewer.")
	}
	var alternatives []string
	if in.AlternativeUnicodeTargets != nil {
		if len(*in.AlternativeUnicodeTargets) > maxTargets {
			return httpx.Invalid("Too many alternativeUnicodeTargets.")
		}
		alternatives = []string{}
		for _, raw := range *in.AlternativeUnicodeTargets {
			a, err := cleanUnicode("alternativeUnicodeTargets", raw)
			if err != nil {
				return err
			}
			if !slices.Contains(alternatives, a) {
				alternatives = append(alternatives, a)
			}
		}
	}
	var grammar *string
	if in.CorrectedGrammarText != nil {
		if g := nepali.Clean(*in.CorrectedGrammarText); g != "" {
			if len([]rune(g)) > maxText || !printable(g) {
				return httpx.Invalid("correctedGrammarText must be 2000 characters or fewer.")
			}
			grammar = &g
		}
	}

	ctx, editor, label := r.Context(), auth.From(r).UserID, actorLabel(r)
	cfg, err := loadConfig(ctx, s.Store)
	if err != nil {
		return err
	}
	var made json.RawMessage
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if err := lockConsensus(ctx, tx); err != nil {
			return err
		}
		sent, err := lockSentence(ctx, tx, id)
		if err != nil {
			return err
		}
		if alternatives == nil {
			alternatives = sent.Alternatives
		}
		if in.CorrectedGrammarText == nil {
			grammar = sent.Grammar
		}
		changed := text != sent.Unicode
		if changed {
			taken, err := duplicatePair(ctx, tx, sent, text)
			if err != nil {
				return err
			}
			if taken {
				return conflict("duplicate_pair", "Another sentence already pairs this Roman text with that Unicode text.")
			}
		}
		var note *string
		if notes != "" {
			note = &notes
		}
		if err := addRevision(ctx, tx, sent, cfg, "moderator", text, alternatives, grammar, &editor, note); err != nil {
			return err
		}
		// Earlier reviews judged what was there before, so a disagreement about it is settled.
		sent.Escalated = false
		if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET escalated_to_moderator = FALSE WHERE id = $1`, id); err != nil {
			return err
		}
		detail := map[string]any{"revision": sent.ActiveRevision, "textChanged": changed}
		// A withdrawn sentence is not brought back by editing it.
		to := sent.Status
		if changed && to != statusQuarantined && to != statusRejected {
			to = statusCorrected
		}
		if err := setStatusKeepingApproval(ctx, tx, sent, to, label, &editor, "text edited by a moderator", detail); err != nil {
			return err
		}
		if err := store.Audit(ctx, tx, &editor, label, "translit.edit", "translit_sentence", id, detail); err != nil {
			return err
		}
		return tx.QueryRow(ctx, `SELECT jsonb_build_object('id', id, 'revisionNo', revision_no, 'source', source, 'unicodeText', unicode_text,
				'alternativeUnicodeTargets', alternative_unicode_targets, 'correctedGrammarText', corrected_grammar_text,
				'authorUserId', author_user_id, 'notes', notes, 'createdAt', created_at)
			FROM translit_revisions WHERE sentence_id = $1 AND revision_no = $2`, id, sent.ActiveRevision).Scan(&made)
	}); err != nil {
		return err
	}
	summary, err := summaryOf(ctx, s.Store, id)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"revision": made, "sentence": summary})
}

// setStatusKeepingApproval records the event of an edit; an unchanged status keeps its dates.
func setStatusKeepingApproval(ctx context.Context, tx pgx.Tx, s *sentence, to, actorKind string, actorID *string, reason string,
	detail map[string]any) error {
	if to != s.Status {
		return setStatus(ctx, tx, s, to, actorKind, actorID, reason, detail)
	}
	from := s.Status
	return lifecycleEvent(ctx, tx, s.ID, &from, to, actorKind, actorID, reason, detail)
}

// Batch ingest.

var (
	batchKeyRe = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$`)
	phases     = []string{"seed", "phase1_10k", "phase2_100k", "phase3_500k", "phase4_1m", "phase5_5m", "community"}
	uuidLike   = regexp.MustCompile(`^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$`)
)

const maxBatchItems = 10_000

type batchInput struct {
	BatchKey         string            `json:"batchKey"`
	Phase            string            `json:"phase"`
	GenerationMethod string            `json:"generationMethod"`
	GenerationModel  string            `json:"generationModel"`
	ValidationMethod string            `json:"validationMethod"`
	ValidationModel  string            `json:"validationModel"`
	License          string            `json:"license"`
	Items            []json.RawMessage `json:"items"`
}

// ingestItem is one generated pair. Fields the service does not know are ignored, so that a
// generator may keep its own notes in its records.
type ingestItem struct {
	SentenceGroupID           string           `json:"sentenceGroupId"`
	RomanText                 string           `json:"romanText"`
	UnicodeText               string           `json:"unicodeText"`
	AlternativeUnicodeTargets []string         `json:"alternativeUnicodeTargets"`
	AlternativeRomanVariants  []romanVariant   `json:"alternativeRomanVariants"`
	CorrectedGrammarText      string           `json:"correctedGrammarText"`
	LanguageSpans             []map[string]any `json:"languageSpans"`
	Category                  string           `json:"category"`
	Register                  string           `json:"register"`
	LengthBucket              string           `json:"lengthBucket"`
	Difficulty                string           `json:"difficulty"`
	HasCodeMix                *bool            `json:"hasCodeMix"`
	HasIntentionalTypo        bool             `json:"hasIntentionalTypo"`
	IsAmbiguous               bool             `json:"isAmbiguous"`
	VocabularyCoverage        []string         `json:"vocabularyCoverage"`
	RomanVariantTags          []string         `json:"romanVariantTags"`
	AksharEngineOutput        *string          `json:"aksharEngineOutput"`
	AksharEngineVersion       *string          `json:"aksharEngineVersion"`
	AksharDisagrees           bool             `json:"aksharDisagrees"`
	AksharCer                 *float64         `json:"aksharCer"`
	ConfidenceScore           *float64         `json:"confidenceScore"`
	ValidatorAgreement        *float64         `json:"validatorAgreement"`
	QualityFlags              []string         `json:"qualityFlags"`
	VerificationStatus        string           `json:"verificationStatus"`
	PriorityScore             *float64         `json:"priorityScore"`
	IsAuditSample             bool             `json:"isAuditSample"`
	Provenance                map[string]any   `json:"provenance"`
	License                   string           `json:"license"`
}

// syntheticStatus is the status an ingested sentence may have. No batch can say that people have
// verified anything: such a claim is put before people instead.
func syntheticStatus(claimed, validationMethod string, confidence, threshold float64) string {
	validated, high := validationMethod != "", confidence >= threshold
	switch {
	case claimed != "" && !slices.Contains(syntheticStatuses, claimed):
		return statusPending
	case claimed == statusPending || claimed == statusRaw:
		return claimed
	case !validated:
		return statusRaw
	case high && claimed != statusValidated:
		return statusHighConfidence
	}
	return statusValidated
}

// prepare cleans one item and fills what it leaves out. reason is non-empty when it is refused.
func prepare(it *ingestItem, batch batchInput, cfg Config) (reason string) {
	var err error
	if it.UnicodeText, err = cleanUnicode("unicodeText", it.UnicodeText); err != nil {
		return "invalid_unicode_text"
	}
	if it.RomanText, err = cleanRoman("romanText", it.RomanText); err != nil {
		return "invalid_roman_text"
	}
	if !slices.Contains(categories, it.Category) {
		return "invalid_category"
	}
	alternatives := []string{}
	for _, raw := range it.AlternativeUnicodeTargets {
		a, err := cleanUnicode("alternativeUnicodeTargets", raw)
		if err != nil {
			return "invalid_alternative"
		}
		if len(alternatives) < maxTargets && !slices.Contains(alternatives, a) {
			alternatives = append(alternatives, a)
		}
	}
	it.AlternativeUnicodeTargets = alternatives
	variants := []romanVariant{}
	for _, v := range it.AlternativeRomanVariants {
		if v.Roman, err = cleanRoman("alternativeRomanVariants", v.Roman); err != nil {
			return "invalid_roman_variant"
		}
		if len(variants) < maxVariants {
			variants = append(variants, v)
		}
	}
	it.AlternativeRomanVariants = variants
	it.CorrectedGrammarText = nepali.Clean(it.CorrectedGrammarText)
	if len([]rune(it.CorrectedGrammarText)) > maxText || !printable(it.CorrectedGrammarText) {
		return "invalid_grammar_text"
	}

	orDefault := func(value *string, fallback string, allowed []string) bool {
		if *value == "" {
			*value = fallback
		}
		return slices.Contains(allowed, *value)
	}
	length := "paragraph"
	if n := len([]rune(it.UnicodeText)); n <= 40 {
		length = "short"
	} else if n <= 160 {
		length = "medium"
	}
	if !orDefault(&it.Register, "conversational", registers) || !orDefault(&it.LengthBucket, length, lengthBuckets) ||
		!orDefault(&it.Difficulty, "medium", difficulties) {
		return "invalid_label"
	}
	within := func(v *float64, hi float64) bool { return v == nil || (*v >= 0 && *v <= hi) }
	if !within(it.ConfidenceScore, 1) || !within(it.ValidatorAgreement, 1) || !within(it.AksharCer, 10) || !within(it.PriorityScore, 10) {
		return "invalid_score"
	}
	if it.ConfidenceScore == nil {
		half := 0.5
		it.ConfidenceScore = &half
	}
	if it.HasCodeMix == nil {
		mixed := nepali.HasLatin(it.UnicodeText)
		it.HasCodeMix = &mixed
	}
	it.VerificationStatus = syntheticStatus(it.VerificationStatus, batch.ValidationMethod, *it.ConfidenceScore, cfg.HighConfidenceThreshold)

	// A stable sample of each batch is marked, to measure how often confident output is wrong.
	digest := hashHex("akshar-translit-audit-v1\x00" + it.RomanText + "\x00" + it.UnicodeText)
	sample := uint32(0)
	for _, c := range digest[:7] {
		sample = sample<<4 | uint32(strings.IndexRune("0123456789abcdef", c))
	}
	it.IsAuditSample = it.IsAuditSample || float64(sample%10000) < cfg.AuditSampleRate*10000
	if it.PriorityScore == nil {
		priority := 0.5 + 2*(1-*it.ConfidenceScore)
		for _, add := range []struct {
			yes bool
			by  float64
		}{{it.IsAuditSample, 2}, {it.AksharDisagrees, 1.5}, {it.IsAmbiguous, 1}, {*it.HasCodeMix, 0.5}} {
			if add.yes {
				priority += add.by
			}
		}
		it.PriorityScore = &priority
	}
	if it.License == "" {
		it.License = batch.License
	}
	if it.LanguageSpans == nil {
		it.LanguageSpans = []map[string]any{}
	}
	if it.VocabularyCoverage == nil {
		it.VocabularyCoverage = []string{}
	}
	if it.RomanVariantTags == nil {
		it.RomanVariantTags = []string{}
	}
	if it.QualityFlags == nil {
		it.QualityFlags = []string{}
	}
	if it.Provenance == nil {
		it.Provenance = map[string]any{}
	}
	return ""
}

// groupID keeps variants and near-duplicates together: a given id is kept, any other label is
// hashed into one, and without either the near-duplicate key of the sentence decides.
func groupID(given, unicodeText string) string {
	if uuidLike.MatchString(given) {
		return strings.ToLower(given)
	}
	seed := "label\x00" + given
	if given == "" {
		seed = "text\x00" + nepali.GroupKey(unicodeText)
	}
	h := hashHex("akshar-translit-group-v1\x00" + seed)
	return h[:8] + "-" + h[8:12] + "-5" + h[13:16] + "-8" + h[17:20] + "-" + h[20:32]
}

// heldOut reports text that is reserved for measuring quality and must never enter the dataset.
func heldOut(held map[string]bool, texts ...string) bool {
	return slices.ContainsFunc(texts, func(t string) bool { return t != "" && held[nepali.GroupKey(t)] })
}

func loadHeld(ctx context.Context, q store.Querier) (map[string]bool, error) {
	rows, err := q.Query(ctx, `SELECT group_key FROM eval_exclusions`)
	if err != nil {
		return nil, err
	}
	keys, err := pgx.CollectRows(rows, pgx.RowTo[string])
	held := make(map[string]bool, len(keys))
	for _, key := range keys {
		held[key] = true
	}
	return held, err
}

const ingestSQL = `WITH ins AS (
		INSERT INTO translit_sentences (batch_id, sentence_group_id, roman_text, roman_normalized, roman_sha256,
			unicode_text, unicode_normalized, unicode_sha256, original_roman_text, original_unicode_text,
			alternative_unicode_targets, alternative_roman_variants, corrected_grammar_text, language_spans, category, register,
			length_bucket, difficulty, has_code_mix, has_intentional_typo, is_ambiguous, vocabulary_coverage, roman_variant_tags,
			generation_method, generation_model, validation_method, validation_model, akshar_engine_output, akshar_engine_version,
			akshar_disagrees, akshar_cer, confidence_score, validator_agreement, quality_flags, moderation_flags, moderation_flagged,
			verification_status, priority_score, is_audit_sample, required_reviews, provenance, license)
		VALUES ($1, COALESCE((SELECT sentence_group_id FROM translit_sentences WHERE unicode_sha256 = $7 ORDER BY created_at, id LIMIT 1), $2::uuid),
			$3, $4, $5, $6, $8, $7, $3, $6, $9, $10, NULLIF($11, ''), $12, $13, $14, $15, $16, $17, $18, $19, $20, $21,
			$22, $23, $24, $25, $26, $27, $28, $29, $30, $31, $32, $33, $34, $35, $36, $37, $38, $39, $40)
		ON CONFLICT (roman_sha256, unicode_sha256) DO NOTHING
		RETURNING id, unicode_text, alternative_unicode_targets, corrected_grammar_text, verification_status),
	rev AS (INSERT INTO translit_revisions (sentence_id, revision_no, source, unicode_text, alternative_unicode_targets, corrected_grammar_text, notes)
		SELECT id, 1, 'generator', unicode_text, alternative_unicode_targets, corrected_grammar_text, 'Initial batch revision' FROM ins),
	ev AS (INSERT INTO translit_lifecycle_events (sentence_id, to_status, actor_kind, actor_user_id, reason, detail)
		SELECT id, verification_status, 'admin', $41, 'batch ingest', jsonb_build_object('batchKey', $42::text) FROM ins)
	SELECT COUNT(*) FROM ins`

// AdminIngest answers POST /admin/translit/batches.
func (s *Service) AdminIngest(w http.ResponseWriter, r *http.Request) error {
	var in batchInput
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if in.Phase == "" {
		in.Phase = "phase1_10k"
	}
	if in.License == "" {
		in.License = "CC0-1.0"
	}
	in.GenerationMethod = nepali.Clean(in.GenerationMethod)
	switch {
	case !batchKeyRe.MatchString(in.BatchKey):
		return httpx.Invalid("batchKey must be letters, digits, dots, colons, hyphens and underscores.")
	case !slices.Contains(phases, in.Phase):
		return httpx.Invalid("phase is not known.")
	case in.GenerationMethod == "":
		return httpx.Invalid("generationMethod is required.")
	case len(in.Items) == 0 || len(in.Items) > maxBatchItems:
		return httpx.Invalid("items must hold 1 to 10000 records.")
	}
	for _, v := range []string{in.GenerationMethod, in.GenerationModel, in.ValidationMethod, in.ValidationModel, in.License} {
		if len(v) > 200 || !printable(v) {
			return httpx.Invalid("Batch labels must be 200 characters or fewer.")
		}
	}
	ctx, admin := r.Context(), auth.From(r).UserID
	cfg, err := loadConfig(ctx, s.Store)
	if err != nil {
		return err
	}
	terms, err := voice.LoadModerationTerms(ctx, s.Store)
	if err != nil {
		return err
	}
	held, err := loadHeld(ctx, s.Store)
	if err != nil {
		return err
	}

	var inserted, duplicates, excluded, rejected int
	var batch json.RawMessage
	var batchID string
	err = s.Store.Tx(ctx, func(tx pgx.Tx) error {
		inserted, duplicates, excluded, rejected = 0, 0, 0, 0
		reasons := map[string]int{}
		if _, err := tx.Exec(ctx, `SET LOCAL statement_timeout = '50s'`); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `SET LOCAL lock_timeout = '40s'`); err != nil {
			return err
		}
		// One ingest at a time: two would each miss the groups of the other.
		if _, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock(hashtext('akshar-translit-ingest'))`); err != nil {
			return err
		}
		if err := tx.QueryRow(ctx, `INSERT INTO translit_dataset_batches AS b (batch_key, phase, generation_method, generation_model,
				validation_method, validation_model, license, imported_by) VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
			ON CONFLICT (batch_key) DO UPDATE SET imported_by = $8 RETURNING id`,
			in.BatchKey, in.Phase, in.GenerationMethod, in.GenerationModel, in.ValidationMethod, in.ValidationModel, in.License, admin).
			Scan(&batchID); err != nil {
			return err
		}
		refuse := func(reason string) {
			rejected++
			reasons[reason]++
		}
		for _, raw := range in.Items {
			var it ingestItem
			if err := json.Unmarshal(raw, &it); err != nil {
				refuse("invalid_record")
				continue
			}
			// Held-out text is refused before anything else looks at it.
			texts := append([]string{it.RomanText, it.UnicodeText, it.CorrectedGrammarText}, it.AlternativeUnicodeTargets...)
			for _, v := range it.AlternativeRomanVariants {
				texts = append(texts, v.Roman)
			}
			if heldOut(held, texts...) {
				excluded++
				continue
			}
			if reason := prepare(&it, in, cfg); reason != "" {
				refuse(reason)
				continue
			}
			roman := []string{it.RomanText}
			for _, v := range it.AlternativeRomanVariants {
				roman = append(roman, v.Roman)
			}
			findings := voice.ModerateTranscripts(terms, map[string]string{
				"unicode": it.UnicodeText, "alternatives": strings.Join(it.AlternativeUnicodeTargets, "\n"),
				"grammar": it.CorrectedGrammarText, "roman": strings.Join(roman, "\n"),
			})
			if findings.Quarantine {
				refuse("moderation")
				continue
			}
			normalized, clean := normalizedRoman(it.RomanText), nepali.Clean(it.UnicodeText)
			var n int
			if err := tx.QueryRow(ctx, ingestSQL, batchID, groupID(it.SentenceGroupID, it.UnicodeText), it.RomanText, normalized,
				hashHex(normalized), it.UnicodeText, hashHex(clean), clean, it.AlternativeUnicodeTargets, it.AlternativeRomanVariants,
				it.CorrectedGrammarText, it.LanguageSpans, it.Category, it.Register, it.LengthBucket, it.Difficulty, *it.HasCodeMix,
				it.HasIntentionalTypo, it.IsAmbiguous, it.VocabularyCoverage, it.RomanVariantTags, in.GenerationMethod,
				in.GenerationModel, in.ValidationMethod, in.ValidationModel, it.AksharEngineOutput, it.AksharEngineVersion,
				it.AksharDisagrees, it.AksharCer, *it.ConfidenceScore, it.ValidatorAgreement, it.QualityFlags, findings.Matches,
				findings.Flagged, it.VerificationStatus, *it.PriorityScore, it.IsAuditSample, cfg.MinAgreeingReviews,
				it.Provenance, it.License, admin, in.BatchKey).Scan(&n); err != nil {
				return err
			}
			if n == 0 {
				duplicates++
			} else {
				inserted++
			}
		}
		if err := tx.QueryRow(ctx, `UPDATE translit_dataset_batches SET row_count = row_count + $2, rejected_count = rejected_count + $3,
				duplicate_count = duplicate_count + $4, metrics = metrics || jsonb_build_object(
					'excludedEval', COALESCE((metrics->>'excludedEval')::int, 0) + $5::int, 'lastRejectedReasons', $6::jsonb)
			WHERE id = $1 RETURNING jsonb_build_object('id', id, 'batchKey', batch_key, 'phase', phase, 'rowCount', row_count,
				'rejectedCount', rejected_count, 'duplicateCount', duplicate_count, 'metrics', metrics, 'createdAt', created_at)`,
			batchID, inserted, rejected, duplicates, excluded, reasons).Scan(&batch); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "translit.batch.ingest", "translit_batch", batchID, map[string]any{
			"batchKey": in.BatchKey, "inserted": inserted, "duplicates": duplicates, "excluded": excluded, "rejected": rejected})
	})
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusCreated, map[string]any{"batch": batch, "batchId": batchID, "inserted": inserted,
		"duplicates": duplicates, "excluded": excluded, "excludedEval": excluded, "rejected": rejected})
}

// Configuration and reviewers.

// AdminGetConfig answers GET /admin/translit/config.
func (s *Service) AdminGetConfig(w http.ResponseWriter, r *http.Request) error {
	cfg, err := loadConfig(r.Context(), s.Store)
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"config": cfg})
}

type configPatch struct {
	MinAgreeingReviews      *int     `json:"minAgreeingReviews"`
	DisagreementReviews     *int     `json:"disagreementReviews"`
	HighConfidenceThreshold *float64 `json:"highConfidenceThreshold"`
	AuditSampleRate         *float64 `json:"auditSampleRate"`
	MinReviewMs             *int     `json:"minReviewMs"`
	MaxVocabSharePct        *float64 `json:"maxVocabSharePct"`
	// Accepted so that a client may send back what it read, and ignored.
	UpdatedAt *time.Time `json:"updatedAt"`
}

func set[T any](into *T, value *T) {
	if value != nil {
		*into = *value
	}
}

// apply returns the configuration with the patch applied, within the bounds the database has.
func (p configPatch) apply(c Config) (Config, error) {
	set(&c.MinAgreeingReviews, p.MinAgreeingReviews)
	set(&c.DisagreementReviews, p.DisagreementReviews)
	set(&c.HighConfidenceThreshold, p.HighConfidenceThreshold)
	set(&c.AuditSampleRate, p.AuditSampleRate)
	set(&c.MinReviewMs, p.MinReviewMs)
	set(&c.MaxVocabSharePct, p.MaxVocabSharePct)
	switch {
	case c.MinAgreeingReviews < 2 || c.MinAgreeingReviews > 5:
		return c, httpx.Invalid("minAgreeingReviews must be from 2 to 5.")
	case c.DisagreementReviews < c.MinAgreeingReviews || c.DisagreementReviews > 7:
		return c, httpx.Invalid("disagreementReviews must be from minAgreeingReviews to 7.")
	case c.HighConfidenceThreshold <= 0.5 || c.HighConfidenceThreshold > 1:
		return c, httpx.Invalid("highConfidenceThreshold must be above 0.5 and at most 1.")
	case c.AuditSampleRate < 0 || c.AuditSampleRate > 0.5:
		return c, httpx.Invalid("auditSampleRate must be from 0 to 0.5.")
	case c.MinReviewMs < 0 || c.MinReviewMs > 30000:
		return c, httpx.Invalid("minReviewMs must be from 0 to 30000.")
	case c.MaxVocabSharePct <= 0 || c.MaxVocabSharePct > 50:
		return c, httpx.Invalid("maxVocabSharePct must be above 0 and at most 50.")
	}
	return c, nil
}

// AdminUpdateConfig answers PATCH /admin/translit/config.
func (s *Service) AdminUpdateConfig(w http.ResponseWriter, r *http.Request) error {
	var patch configPatch
	if err := httpx.Decode(r, &patch); err != nil {
		return err
	}
	ctx, admin := r.Context(), auth.From(r).UserID
	var saved Config
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		if _, err := tx.Exec(ctx, `SELECT 1 FROM translit_pipeline_config WHERE id = 1 FOR UPDATE`); err != nil {
			return err
		}
		current, err := loadConfig(ctx, tx)
		if err != nil {
			return err
		}
		c, err := patch.apply(current)
		if err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE translit_pipeline_config SET min_agreeing_reviews = $1, disagreement_reviews = $2,
				high_confidence_threshold = $3, audit_sample_rate = $4, min_review_ms = $5, max_vocab_share_pct = $6,
				updated_by = $7, updated_at = NOW() WHERE id = 1`, c.MinAgreeingReviews, c.DisagreementReviews,
			c.HighConfidenceThreshold, c.AuditSampleRate, c.MinReviewMs, c.MaxVocabSharePct, admin); err != nil {
			return err
		}
		if saved, err = loadConfig(ctx, tx); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "translit.config", "translit_config", "1", map[string]any{"config": saved})
	}); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"config": saved})
}

// AdminSetReviewer answers PUT /admin/translit/reviewers/{id}.
func (s *Service) AdminSetReviewer(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in struct {
		Trusted *bool `json:"trusted"`
	}
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if in.Trusted == nil {
		return httpx.Invalid("trusted is required.")
	}
	ctx, admin := r.Context(), auth.From(r).UserID
	if err := s.Store.Tx(ctx, func(tx pgx.Tx) error {
		tag, err := tx.Exec(ctx, `INSERT INTO translit_user_metrics (user_id, is_trusted_reviewer)
			SELECT id, $2 FROM users WHERE id = $1 AND status <> 'deleted'
			ON CONFLICT (user_id) DO UPDATE SET is_trusted_reviewer = $2, updated_at = NOW()`, id, *in.Trusted)
		if err != nil {
			return err
		}
		if tag.RowsAffected() == 0 {
			return httpx.NotFound()
		}
		if err := points.Badges(ctx, tx, id); err != nil {
			return err
		}
		return store.Audit(ctx, tx, &admin, "admin", "translit.reviewer", "user", id, map[string]any{"trusted": *in.Trusted})
	}); err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"userId": id, "trusted": *in.Trusted})
}
