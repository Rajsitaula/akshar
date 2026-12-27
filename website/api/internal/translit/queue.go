package translit

import (
	"encoding/json"
	"net/http"
	"slices"
	"strconv"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
)

var ruleQueue = httpx.Rule{Name: "translit_queue", Max: 90, Window: time.Minute}

// poolPerStatus bounds how many sentences of one status are ranked per request, so that the
// queue reads an index slice and not the whole dataset.
const poolPerStatus = 500

// queueItem carries nothing that could bias a review: no score, no engine output, no count of
// reviews and no earlier vote.
type queueItem struct {
	SentenceID         string          `json:"sentenceId"`
	SentenceGroupID    string          `json:"sentenceGroupId"`
	RevisionNo         int             `json:"revisionNo"`
	Category           string          `json:"category"`
	Difficulty         string          `json:"difficulty"`
	Register           string          `json:"register"`
	HasCodeMix         bool            `json:"hasCodeMix"`
	IsAmbiguous        bool            `json:"isAmbiguous"`
	RomanText          string          `json:"romanText,omitempty"`
	UnicodeText        string          `json:"unicodeText,omitempty"`
	LanguageSpans      json.RawMessage `json:"languageSpans,omitempty"`
	AlternativeTargets []string        `json:"alternativeTargets,omitempty"`
	RomanVariantCount  *int            `json:"romanVariantCount,omitempty"`
}

// shuffled orders candidates by a hash of the reviewer and the item: stable when the page is
// reloaded, different between people, and saying nothing about which text came first.
func shuffled(candidates []string, seed string) []string {
	out := slices.Clone(candidates)
	slices.SortFunc(out, func(a, b string) int {
		x, y := hashHex(seed+"\x00"+a), hashHex(seed+"\x00"+b)
		switch {
		case x < y:
			return -1
		case x > y:
			return 1
		}
		return 0
	})
	return out
}

// queueSQL ranks for active learning. $1 reviewer, $2 mode, $3 category, $4 statuses, $5 limit.
var queueSQL = `WITH pool AS (
	SELECT p.* FROM unnest($4::text[]) wanted(status) CROSS JOIN LATERAL (
		SELECT s.* FROM translit_sentences s
		WHERE s.verification_status = wanted.status AND NOT s.escalated_to_moderator
		  AND (NOT s.moderation_flagged OR s.moderation_cleared_at IS NOT NULL)
		  AND ($3 = '' OR s.category = $3)
		  AND ($2 <> 'validate_alternatives' OR EXISTS (SELECT 1 FROM jsonb_array_elements_text(s.alternative_unicode_targets) a(t)
			WHERE a.t <> s.unicode_text))
		  -- once per revision and mode; a blind item must never have been seen at all
		  AND NOT EXISTS (SELECT 1 FROM translit_reviews x WHERE x.sentence_id = s.id AND x.reviewer_user_id = $1::uuid
			AND ($2 = 'blind_convert' OR (x.revision_no = s.active_revision_no AND x.review_mode = $2)))
		  -- nobody verifies their own text
		  AND NOT EXISTS (SELECT 1 FROM translit_revisions v WHERE v.sentence_id = s.id AND v.author_user_id = $1::uuid
			AND (v.revision_no = s.active_revision_no
				OR (v.unicode_text = s.unicode_text AND v.source IN ('human_correction', 'human_blind', 'moderator'))))
		  AND NOT EXISTS (SELECT 1 FROM translit_reviews x JOIN translit_revisions v
				ON v.sentence_id = x.sentence_id AND v.revision_no = x.revision_no
			WHERE x.sentence_id = s.id AND x.reviewer_user_id = $1::uuid AND x.invalidated_at IS NULL
			  AND v.unicode_text <> s.unicode_text AND (x.proposed_unicode IS NOT NULL OR x.accepted_targets ? s.unicode_text))
		ORDER BY s.priority_score DESC, s.created_at, s.id LIMIT ` + poolPerStatusSQL + `) p
)
SELECT s.id, s.sentence_group_id, s.active_revision_no, s.category, s.difficulty, s.register, s.has_code_mix, s.is_ambiguous,
	s.roman_text, s.unicode_text, s.language_spans, s.alternative_unicode_targets, jsonb_array_length(s.alternative_roman_variants)
FROM pool s
ORDER BY
	CASE WHEN $2 = 'unicode_to_roman' THEN jsonb_array_length(s.alternative_roman_variants) ELSE 0 END,
	(s.verification_status IN ('PENDING_HUMAN_VERIFICATION', 'HUMAN_CORRECTED')) DESC,
	(CASE WHEN EXISTS (SELECT 1 FROM translit_reviews x WHERE x.sentence_id = s.id AND x.revision_no = s.active_revision_no
			AND x.invalidated_at IS NULL AND x.verdict NOT IN ('skip', 'roman_submitted')) THEN 4 ELSE 0 END
		+ CASE WHEN s.is_audit_sample THEN 2 ELSE 0 END
		+ CASE WHEN s.akshar_disagrees THEN 1.5 ELSE 0 END
		+ 2 * (1 - s.confidence_score)
		+ CASE WHEN s.is_ambiguous THEN CASE WHEN $2 = 'validate_alternatives' THEN 4 ELSE 1 END ELSE 0 END
		+ CASE WHEN s.has_code_mix THEN 0.5 ELSE 0 END
		+ s.priority_score) DESC,
	s.created_at, s.id
LIMIT $5`

var poolPerStatusSQL = strconv.Itoa(poolPerStatus)

// Queue answers GET /translit/queue.
func (s *Service) Queue(w http.ResponseWriter, r *http.Request) error {
	query := r.URL.Query()
	mode, category := query.Get("mode"), query.Get("category")
	if !slices.Contains(modes, mode) {
		return httpx.Invalid("mode must be verify_pair, blind_convert, unicode_to_roman or validate_alternatives.")
	}
	if category != "" && !slices.Contains(categories, category) {
		return httpx.Invalid("category is not known.")
	}
	limit := 10
	if raw := query.Get("limit"); raw != "" {
		n, err := strconv.Atoi(raw)
		if err != nil || n < 1 || n > 25 {
			return httpx.Invalid("limit must be from 1 to 25.")
		}
		limit = n
	}
	ctx, reviewer := r.Context(), auth.From(r).UserID
	if err := s.Limiter.Allow(ruleQueue, reviewer); err != nil {
		return err
	}
	wanted := openStatuses
	if mode == modeRoman {
		wanted = romanStatuses
	}
	rows, err := s.Store.Query(ctx, queueSQL, reviewer, mode, category, wanted, limit)
	if err != nil {
		return err
	}
	items, err := pgx.CollectRows(rows, func(row pgx.CollectableRow) (queueItem, error) {
		var i queueItem
		var roman, text string
		var spans json.RawMessage
		var alternatives []string
		var variants int
		err := row.Scan(&i.SentenceID, &i.SentenceGroupID, &i.RevisionNo, &i.Category, &i.Difficulty, &i.Register,
			&i.HasCodeMix, &i.IsAmbiguous, &roman, &text, &spans, &alternatives, &variants)
		if err != nil {
			return i, err
		}
		// Each mode is given only what its task needs. Everything else stays on the server.
		switch mode {
		case modeVerify:
			i.RomanText, i.UnicodeText, i.LanguageSpans = roman, text, spans
		case modeBlind:
			i.RomanText = roman
		case modeRoman:
			i.UnicodeText, i.LanguageSpans, i.RomanVariantCount = text, spans, &variants
		case modeAlternatives:
			i.RomanText = roman
			i.AlternativeTargets = shuffled(targets(text, alternatives), reviewer+"\x00"+i.SentenceID+"\x00"+strconv.Itoa(i.RevisionNo))
		}
		return i, nil
	})
	if err != nil {
		return err
	}
	if mode == modeAlternatives {
		items = slices.DeleteFunc(items, func(i queueItem) bool { return len(i.AlternativeTargets) < 2 })
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"mode": mode, "items": items})
}

// Stats answers GET /translit/stats: totals only, and synthetic never counted as verified.
func (s *Service) Stats(w http.ResponseWriter, r *http.Request) error {
	var raw json.RawMessage
	if err := s.Store.QueryRow(r.Context(), `WITH s AS (SELECT verification_status AS status, category,
				verified_at IS NOT NULL AS human, unicode_text <> original_unicode_text AS corrected FROM translit_sentences)
		SELECT jsonb_build_object(
			'totalPairs', (SELECT COUNT(*) FROM s),
			'synthetic', (SELECT COUNT(*) FROM s WHERE NOT human AND NOT corrected AND status NOT IN ('QUARANTINED', 'REJECTED')),
			'syntheticRaw', (SELECT COUNT(*) FROM s WHERE status = 'SYNTHETIC_RAW'),
			'syntheticValidated', (SELECT COUNT(*) FROM s WHERE status = 'SYNTHETIC_VALIDATED'),
			'syntheticHighConfidence', (SELECT COUNT(*) FROM s WHERE status = 'SYNTHETIC_HIGH_CONFIDENCE'),
			'pendingHumanVerification', (SELECT COUNT(*) FROM s WHERE status = 'PENDING_HUMAN_VERIFICATION'),
			'humanVerified', (SELECT COUNT(*) FROM s WHERE human),
			'humanCorrected', (SELECT COUNT(*) FROM s WHERE corrected),
			'multipleValidTargets', (SELECT COUNT(*) FROM s WHERE status = 'MULTIPLE_VALID_TARGETS'),
			'trainingApproved', (SELECT COUNT(*) FROM s WHERE status = 'TRAINING_APPROVED'),
			'evaluationReserved', (SELECT COUNT(*) FROM s WHERE status = 'EVALUATION_RESERVED'),
			'romanContributions', (SELECT COUNT(*) FROM translit_roman_contributions),
			'byStatus', (SELECT COALESCE(jsonb_object_agg(status, n), '{}') FROM (SELECT status, COUNT(*) AS n FROM s GROUP BY 1) x),
			'categories', (SELECT COALESCE(jsonb_object_agg(category, jsonb_build_object('total', n, 'humanVerified', human)), '{}')
				FROM (SELECT category, COUNT(*) AS n, COUNT(*) FILTER (WHERE human) AS human FROM s GROUP BY 1) x))`).Scan(&raw); err != nil {
		return err
	}
	body := map[string]any{}
	if err := json.Unmarshal(raw, &body); err != nil {
		return err
	}
	w.Header().Set("Cache-Control", "public, max-age=60")
	return httpx.JSON(w, http.StatusOK, body)
}
