// Package translit serves the Roman-Nepali transliteration dataset: community verification,
// moderation, synthetic batch ingest and split-safe exports. The contract is
// docs/website-redesign/09-roman-nepali-transliteration-dataset.md.
//
// Nothing generated or automatically validated ever becomes HUMAN_VERIFIED: that takes
// independent human agreement.
package translit

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"net/http"
	"slices"
	"strings"
	"time"
	"unicode"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/voice"
)

// Service serves /translit and /admin/translit.
type Service struct {
	Store   *store.Store
	Limiter *httpx.Limiter
}

// The lifecycle of a sentence. The database holds the same list.
const (
	statusRaw            = "SYNTHETIC_RAW"
	statusValidated      = "SYNTHETIC_VALIDATED"
	statusHighConfidence = "SYNTHETIC_HIGH_CONFIDENCE"
	statusPending        = "PENDING_HUMAN_VERIFICATION"
	statusCorrected      = "HUMAN_CORRECTED"
	statusVerified       = "HUMAN_VERIFIED"
	statusMultiple       = "MULTIPLE_VALID_TARGETS"
	statusQuarantined    = "QUARANTINED"
	statusRejected       = "REJECTED"
	statusTraining       = "TRAINING_APPROVED"
	statusEvaluation     = "EVALUATION_RESERVED"
)

var statuses = []string{statusRaw, statusValidated, statusHighConfidence, statusPending, statusCorrected,
	statusVerified, statusMultiple, statusQuarantined, statusRejected, statusTraining, statusEvaluation}

// syntheticStatuses are the only ones an ingested batch may claim.
var syntheticStatuses = []string{statusRaw, statusValidated, statusHighConfidence, statusPending}

// openStatuses still wait for people to verify the pair.
var openStatuses = []string{statusRaw, statusValidated, statusHighConfidence, statusPending, statusCorrected}

// romanStatuses may still collect the ways people type a sentence in Roman letters.
var romanStatuses = append([]string{statusVerified, statusMultiple, statusTraining}, openStatuses...)

const (
	modeVerify       = "verify_pair"
	modeBlind        = "blind_convert"
	modeRoman        = "unicode_to_roman"
	modeAlternatives = "validate_alternatives"
)

var modes = []string{modeVerify, modeBlind, modeRoman, modeAlternatives}

const (
	verdictCorrect       = "completely_correct"
	verdictMinor         = "minor_error"
	verdictIncorrect     = "incorrect"
	verdictAnother       = "another_valid_form"
	verdictUnnatural     = "unnatural_sentence"
	verdictInappropriate = "inappropriate"
	verdictSkip          = "skip"
	verdictBlind         = "blind_submitted"
	verdictRoman         = "roman_submitted"
	verdictAlternatives  = "alternatives_validated"
)

var categories = []string{
	"everyday_conversation", "family_relationships", "social_media", "messenger_chat",
	"education_exams", "business_office", "shopping_finance", "technology_programming",
	"agriculture_rural", "health_fitness", "travel_transport", "nepali_literature",
	"news_journalism", "government_admin", "festivals_culture", "regional_expressions",
	"colloquial_nepali", "formal_informal", "questions_commands", "humour_idioms",
	"numbers_dates_units", "names_places", "mixed_nepali_english",
}

var (
	registers     = []string{"conversational", "informal", "formal", "literary", "news", "technical", "educational"}
	lengthBuckets = []string{"short", "medium", "paragraph"}
	difficulties  = []string{"easy", "medium", "hard", "ambiguous"}
)

const (
	maxText     = 2000
	maxNotes    = 500
	maxVariants = 50
	maxTargets  = 20
)

// Config is the one row of translit_pipeline_config.
type Config struct {
	MinAgreeingReviews      int       `json:"minAgreeingReviews"`
	DisagreementReviews     int       `json:"disagreementReviews"`
	HighConfidenceThreshold float64   `json:"highConfidenceThreshold"`
	AuditSampleRate         float64   `json:"auditSampleRate"`
	MinReviewMs             int       `json:"minReviewMs"`
	MaxVocabSharePct        float64   `json:"maxVocabSharePct"`
	UpdatedAt               time.Time `json:"updatedAt"`
}

func loadConfig(ctx context.Context, q store.Querier) (Config, error) {
	var c Config
	err := q.QueryRow(ctx, `SELECT min_agreeing_reviews, disagreement_reviews, round(high_confidence_threshold::numeric, 4)::float8,
			round(audit_sample_rate::numeric, 4)::float8, min_review_ms, round(max_vocab_share_pct::numeric, 4)::float8, updated_at
		FROM translit_pipeline_config WHERE id = 1`).
		Scan(&c.MinAgreeingReviews, &c.DisagreementReviews, &c.HighConfidenceThreshold, &c.AuditSampleRate,
			&c.MinReviewMs, &c.MaxVocabSharePct, &c.UpdatedAt)
	return c, err
}

// romanVariant is one way of typing a sentence in Roman letters.
type romanVariant struct {
	Roman             string `json:"roman"`
	VariantType       string `json:"variantType,omitempty"`
	IsIntentionalTypo bool   `json:"isIntentionalTypo"`
	Source            string `json:"source,omitempty"`
}

// UnmarshalJSON also reads a bare string.
func (v *romanVariant) UnmarshalJSON(raw []byte) error {
	var s string
	if json.Unmarshal(raw, &s) == nil {
		*v = romanVariant{Roman: s}
		return nil
	}
	type plain romanVariant
	return json.Unmarshal(raw, (*plain)(v))
}

// Text forms.

func hashHex(s string) string {
	sum := sha256.Sum256([]byte(s))
	return hex.EncodeToString(sum[:])
}

// normalizedRoman and nepali.Clean match what the seed rows of migration 012 store, so that
// exact duplicates collide on the unique index.
func normalizedRoman(s string) string { return strings.ToLower(nepali.Clean(s)) }

// compareKey ignores what people disagree about without disagreeing on the words: punctuation,
// joiners, white space, Latin case and Unicode composition. Spelling differences stay.
func compareKey(s string) string {
	stripped := strings.Map(func(c rune) rune {
		switch {
		case c == '\u200c' || c == '\u200d':
			return -1
		case unicode.IsPunct(c):
			return ' '
		}
		return unicode.ToLower(c)
	}, nepali.Normalize(s))
	return strings.Join(strings.Fields(stripped), " ")
}

// cer is the character error rate of a hypothesis against a reference, both as compare keys.
func cer(reference, hypothesis string) float64 {
	a, b := []rune(reference), []rune(hypothesis)
	if len(a) == 0 {
		if len(b) == 0 {
			return 0
		}
		return 1
	}
	row := make([]int, len(b)+1)
	for j := range row {
		row[j] = j
	}
	for i := 1; i <= len(a); i++ {
		diagonal := row[0]
		row[0] = i
		for j := 1; j <= len(b); j++ {
			cost := 1
			if a[i-1] == b[j-1] {
				cost = 0
			}
			diagonal, row[j] = row[j], min(diagonal+cost, row[j]+1, row[j-1]+1)
		}
	}
	return float64(row[len(b)]) / float64(len(a))
}

// printable reports text without control or format characters other than the joiners.
func printable(s string) bool {
	for _, c := range s {
		if c != '\u200c' && c != '\u200d' && (unicode.IsControl(c) || c == unicode.ReplacementChar) {
			return false
		}
	}
	return true
}

// cleanUnicode is a Nepali sentence as typed by a person; Latin words may stand inside it.
func cleanUnicode(field, raw string) (string, error) {
	s := nepali.Clean(raw)
	switch {
	case s == "" || len([]rune(s)) > maxText:
		return "", httpx.Invalid(field + " must be 1 to 2000 characters.")
	case !printable(s):
		return "", httpx.Invalid(field + " holds unsupported characters.")
	case !nepali.HasDevanagari(s):
		return "", httpx.Invalid(field + " must contain Devanagari.")
	}
	return s, nil
}

// cleanRoman is Latin letters, digits, punctuation and symbols.
func cleanRoman(field, raw string) (string, error) {
	s := nepali.Clean(raw)
	if s == "" || len([]rune(s)) > maxText {
		return "", httpx.Invalid(field + " must be 1 to 2000 characters.")
	}
	typed := false
	for _, c := range s {
		switch {
		case unicode.Is(unicode.Latin, c) || (c >= '0' && c <= '9'):
			typed = true
		case c == ' ' || unicode.IsPunct(c) || unicode.IsSymbol(c):
		default:
			return "", httpx.Invalid(field + " must be written in Latin letters, digits and punctuation.")
		}
	}
	if !typed {
		return "", httpx.Invalid(field + " must contain letters or digits.")
	}
	return s, nil
}

// Moderation reuses the voice dictionary and its personal-information checks.

// newFindings are the matches in typed text that the sentence itself does not already carry, so
// that correcting a sentence which mentions a flagged word is not punished.
func newFindings(terms []voice.ModerationTerm, existing, typed map[string]string) []voice.ModerationMatch {
	known := map[string]bool{}
	for _, m := range voice.ModerateTranscripts(terms, existing).Matches {
		known[m.Category+"\x00"+m.Term] = true
	}
	var out []voice.ModerationMatch
	for _, m := range voice.ModerateTranscripts(terms, typed).Matches {
		if !known[m.Category+"\x00"+m.Term] {
			out = append(out, m)
		}
	}
	return out
}

func mustNotStore(matches []voice.ModerationMatch) bool {
	return slices.ContainsFunc(matches, func(m voice.ModerationMatch) bool { return m.Severity == "quarantine" })
}

var errContent = httpx.Fail(http.StatusBadRequest, "content_flagged",
	"This text contains personal information or language that cannot be accepted.")

// lockConsensus serialises decisions, so that two of them with reviewers in common cannot
// deadlock on their metrics and points.
func lockConsensus(ctx context.Context, tx pgx.Tx) error {
	_, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock(hashtext('akshar-translit-consensus'))`)
	return err
}

// lockSplits serialises everything that writes translit_group_splits or depends on it.
func lockSplits(ctx context.Context, tx pgx.Tx) error {
	if _, err := tx.Exec(ctx, `SET LOCAL lock_timeout = '25s'`); err != nil {
		return err
	}
	_, err := tx.Exec(ctx, `SELECT pg_advisory_xact_lock(hashtext('akshar-translit-split'))`)
	return err
}

// sentence is a row locked for a decision.
type sentence struct {
	ID, GroupID, Status      string
	Roman, RomanNormalized   string
	Unicode                  string
	Alternatives             []string
	Variants                 []romanVariant
	Grammar                  *string
	Flagged, Cleared         bool
	Escalated, Verified      bool
	Required, ActiveRevision int
}

// blocked: a flag no moderator has cleared yet.
func (s *sentence) blocked() bool { return s.Flagged && !s.Cleared }

// hidden sentences are not there as far as the community is concerned.
func (s *sentence) hidden() bool {
	return s.blocked() || s.Status == statusQuarantined || s.Status == statusRejected || s.Status == statusEvaluation
}

// openFor reports whether the community may still work on the sentence in this mode.
func (s *sentence) openFor(mode string) bool {
	allowed := openStatuses
	if mode == modeRoman {
		allowed = romanStatuses
	}
	return !s.hidden() && !s.Escalated && slices.Contains(allowed, s.Status)
}

// targets is the primary text followed by the other accepted forms, without repeats.
func targets(primary string, alternatives []string) []string {
	out := []string{primary}
	seen := map[string]bool{nepali.Normalize(primary): true}
	for _, a := range alternatives {
		if key := nepali.Normalize(a); key != "" && !seen[key] {
			seen[key] = true
			out = append(out, a)
		}
	}
	return out
}

func lockSentence(ctx context.Context, tx pgx.Tx, id string) (*sentence, error) {
	s := &sentence{ID: id}
	err := tx.QueryRow(ctx, `SELECT sentence_group_id, verification_status, roman_text, roman_normalized, unicode_text,
			alternative_unicode_targets, alternative_roman_variants, corrected_grammar_text, moderation_flagged,
			moderation_cleared_at IS NOT NULL, escalated_to_moderator, verified_at IS NOT NULL, required_reviews, active_revision_no
		FROM translit_sentences WHERE id = $1 FOR NO KEY UPDATE`, id).
		Scan(&s.GroupID, &s.Status, &s.Roman, &s.RomanNormalized, &s.Unicode, &s.Alternatives, &s.Variants, &s.Grammar,
			&s.Flagged, &s.Cleared, &s.Escalated, &s.Verified, &s.Required, &s.ActiveRevision)
	if errors.Is(err, pgx.ErrNoRows) {
		err = httpx.NotFound()
	}
	return s, err
}

// revision is one line of the append-only text history.
type revision struct {
	No      int
	Source  string
	Unicode string
	Author  *string
}

// textAuthors sources mark a text a person wrote, as opposed to one a generator produced.
var humanSources = []string{"human_correction", "human_blind", "moderator"}

func loadRevisions(ctx context.Context, q store.Querier, id string) ([]revision, error) {
	rows, err := q.Query(ctx, `SELECT revision_no, source, unicode_text, author_user_id FROM translit_revisions
		WHERE sentence_id = $1 ORDER BY revision_no`, id)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowToStructByPos[revision])
}

// lineageStart is the first revision of the unbroken run that holds the active primary text.
// Reviews from there on judged the same text, also when an alternative was added since.
func lineageStart(revisions []revision, active int, primary string) int {
	start := active
	for i := len(revisions) - 1; i >= 0; i-- {
		r := revisions[i]
		if r.No > active {
			continue
		}
		if r.Unicode != primary {
			break
		}
		start = r.No
	}
	return start
}

// contributed reports whether the reviewer had a hand in the active text, and so may not verify it.
func contributed(ctx context.Context, q store.Querier, s *sentence, revisions []revision, reviewer string) (bool, error) {
	text := map[int]string{}
	for _, r := range revisions {
		text[r.No] = r.Unicode
		if r.Author != nil && *r.Author == reviewer && (r.No == s.ActiveRevision ||
			(r.Unicode == s.Unicode && slices.Contains(humanSources, r.Source))) {
			return true, nil
		}
	}
	rows, err := q.Query(ctx, `SELECT revision_no, COALESCE(proposed_unicode, ''), accepted_targets FROM translit_reviews
		WHERE sentence_id = $1 AND reviewer_user_id = $2 AND invalidated_at IS NULL`, s.ID, reviewer)
	if err != nil {
		return false, err
	}
	found, key := false, compareKey(s.Unicode)
	var no int
	var proposed string
	var accepted []string
	_, err = pgx.ForEachRow(rows, []any{&no, &proposed, &accepted}, func() error {
		// Proposing or choosing this text while another was on screen is authorship of it.
		if text[no] != s.Unicode && (compareKey(proposed) == key || slices.Contains(accepted, s.Unicode)) {
			found = true
		}
		return nil
	})
	return found, err
}

func lifecycleEvent(ctx context.Context, q store.Querier, id string, from *string, to, actorKind string, actorID *string,
	reason string, detail map[string]any) error {
	if detail == nil {
		detail = map[string]any{}
	}
	_, err := q.Exec(ctx, `INSERT INTO translit_lifecycle_events (sentence_id, from_status, to_status, actor_kind, actor_user_id, reason, detail)
		VALUES ($1, $2, $3, $4, $5, $6, $7)`, id, from, to, actorKind, actorID, reason, detail)
	return err
}

// setStatus is the one place a locked sentence changes state; every change leaves an event.
func setStatus(ctx context.Context, tx pgx.Tx, s *sentence, to, actorKind string, actorID *string, reason string,
	detail map[string]any) error {
	from := s.Status
	if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET verification_status = $2::text, escalated_to_moderator = $3,
			required_reviews = $4, updated_at = NOW(),
			verified_at = CASE WHEN $2::text IN ('HUMAN_VERIFIED', 'MULTIPLE_VALID_TARGETS') THEN COALESCE(verified_at, NOW())
				WHEN $2::text IN ('TRAINING_APPROVED', 'EVALUATION_RESERVED') THEN verified_at END,
			approved_at = CASE WHEN $2::text IN ('TRAINING_APPROVED', 'EVALUATION_RESERVED') THEN NOW() END,
			approved_by = CASE WHEN $2::text IN ('TRAINING_APPROVED', 'EVALUATION_RESERVED') THEN $5::uuid END
		WHERE id = $1`, s.ID, to, s.Escalated, s.Required, actorID); err != nil {
		return err
	}
	s.Status = to
	switch to {
	case statusVerified, statusMultiple:
		s.Verified = true
	case statusTraining, statusEvaluation:
	default:
		s.Verified = false
	}
	return lifecycleEvent(ctx, tx, s.ID, &from, to, actorKind, actorID, reason, detail)
}

// duplicatePair reports another sentence that already pairs this Roman text with that Unicode text.
func duplicatePair(ctx context.Context, q store.Querier, s *sentence, unicodeText string) (bool, error) {
	var taken bool
	err := q.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM translit_sentences WHERE roman_sha256 = $2 AND unicode_sha256 = $3 AND id <> $1)`,
		s.ID, hashHex(s.RomanNormalized), hashHex(nepali.Clean(unicodeText))).Scan(&taken)
	return taken, err
}

// addRevision appends a version of the target text and makes it active. Nothing is overwritten.
// A new primary text starts verification from the beginning.
func addRevision(ctx context.Context, tx pgx.Tx, s *sentence, cfg Config, source, unicodeText string, alternatives []string,
	grammar, author, notes *string) error {
	if alternatives == nil {
		alternatives = []string{}
	}
	var next int
	if err := tx.QueryRow(ctx, `INSERT INTO translit_revisions (sentence_id, revision_no, source, unicode_text,
			alternative_unicode_targets, corrected_grammar_text, author_user_id, notes)
		SELECT $1, GREATEST(COALESCE(MAX(revision_no), 0), $2) + 1, $3, $4, $5, $6, $7, $8
		FROM translit_revisions WHERE sentence_id = $1 RETURNING revision_no`,
		s.ID, s.ActiveRevision, source, unicodeText, alternatives, grammar, author, notes).Scan(&next); err != nil {
		return err
	}
	changed := unicodeText != s.Unicode
	if changed {
		s.Required, s.Escalated = cfg.MinAgreeingReviews, false
	}
	if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET active_revision_no = $2, unicode_text = $3, unicode_normalized = $4,
			unicode_sha256 = $5, alternative_unicode_targets = $6, corrected_grammar_text = $7, required_reviews = $8,
			escalated_to_moderator = $9, updated_at = NOW()
		WHERE id = $1`, s.ID, next, unicodeText, nepali.Clean(unicodeText), hashHex(nepali.Clean(unicodeText)), alternatives,
		grammar, s.Required, s.Escalated); err != nil {
		return err
	}
	s.ActiveRevision, s.Unicode, s.Alternatives, s.Grammar = next, unicodeText, alternatives, grammar
	return nil
}

// metricDelta is what one event adds to a reviewer's record.
type metricDelta struct {
	total, agreed, disagreed, proposed, accepted, blind, blindMatches, roman, rapid int
}

func bumpMetrics(ctx context.Context, tx pgx.Tx, userID string, d metricDelta) error {
	_, err := tx.Exec(ctx, `INSERT INTO translit_user_metrics AS m (user_id, reviews_total, reviews_agreed, reviews_disagreed,
			corrections_proposed, corrections_accepted, blind_submissions, blind_matches, roman_variants_added, rapid_review_flags,
			reviewer_reliability)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, CASE WHEN $3::int + $4::int > 0 THEN $3::real / ($3::int + $4::int) ELSE 1 END)
		ON CONFLICT (user_id) DO UPDATE SET reviews_total = m.reviews_total + $2, reviews_agreed = m.reviews_agreed + $3,
			reviews_disagreed = m.reviews_disagreed + $4, corrections_proposed = m.corrections_proposed + $5,
			corrections_accepted = m.corrections_accepted + $6, blind_submissions = m.blind_submissions + $7,
			blind_matches = m.blind_matches + $8, roman_variants_added = m.roman_variants_added + $9,
			rapid_review_flags = m.rapid_review_flags + $10, updated_at = NOW(),
			reviewer_reliability = CASE WHEN m.reviews_agreed + $3 + m.reviews_disagreed + $4 > 0
				THEN (m.reviews_agreed + $3)::real / (m.reviews_agreed + $3 + m.reviews_disagreed + $4) ELSE 1 END`,
		userID, d.total, d.agreed, d.disagreed, d.proposed, d.accepted, d.blind, d.blindMatches, d.roman, d.rapid)
	return err
}

func actorLabel(r *http.Request) string {
	if auth.From(r).IsAdmin() {
		return "admin"
	}
	return "moderator"
}
