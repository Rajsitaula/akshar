package translit

import (
	"context"
	"errors"
	"net/http"
	"slices"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/voice"
)

var ruleReview = httpx.Rule{Name: "translit_review", Max: 90, Window: time.Minute}

const (
	// maxCorrections ends a back-and-forth of corrections: after this many, a moderator decides.
	maxCorrections = 3
	// maxVariantDistance: a Roman text further than this from the known one is not a way of
	// typing the same sentence.
	maxVariantDistance = 0.6
)

var (
	errSelfReview = httpx.Fail(http.StatusForbidden, "self_review", "You cannot verify your own correction.")
	errDuplicate  = httpx.Fail(http.StatusConflict, "duplicate", "You have already reviewed this sentence.")
	errStale      = httpx.Fail(http.StatusConflict, "stale_revision", "The sentence changed since you opened it. Please review the new one.")
)

type reviewInput struct {
	ReviewMode       string   `json:"reviewMode"`
	RevisionNo       int      `json:"revisionNo"`
	Verdict          string   `json:"verdict"`
	ProposedUnicode  string   `json:"proposedUnicode"`
	ProposedRoman    string   `json:"proposedRoman"`
	AcceptedTargets  []string `json:"acceptedTargets"`
	CorrectedGrammar string   `json:"correctedGrammar"`
	ReviewDurationMs int      `json:"reviewDurationMs"`
	Notes            string   `json:"notes"`
}

type comparison struct {
	SubmittedUnicode string  `json:"submittedUnicode"`
	ReferenceUnicode string  `json:"referenceUnicode"`
	ExactMatch       bool    `json:"exactMatch"`
	NormalizedMatch  bool    `json:"normalizedMatch"`
	CER              float64 `json:"cer"`
}

// validate cleans the input and applies the rules that need nothing from the database.
func (in *reviewInput) validate() error {
	if !slices.Contains(modes, in.ReviewMode) {
		return httpx.Invalid("reviewMode is not known.")
	}
	if in.RevisionNo < 1 {
		return httpx.Invalid("revisionNo is required.")
	}
	if in.ReviewDurationMs < 0 {
		return httpx.Invalid("reviewDurationMs must be a duration in milliseconds.")
	}
	in.ReviewDurationMs = min(in.ReviewDurationMs, 3_600_000) // a tab left open overnight
	in.Notes = nepali.Clean(in.Notes)
	in.CorrectedGrammar = nepali.Clean(in.CorrectedGrammar)
	in.ProposedUnicode = nepali.Clean(in.ProposedUnicode)
	in.ProposedRoman = nepali.Clean(in.ProposedRoman)
	if len([]rune(in.Notes)) > maxNotes || len([]rune(in.CorrectedGrammar)) > maxText || !printable(in.Notes) ||
		!printable(in.CorrectedGrammar) {
		return httpx.Invalid("notes must be 500 characters or fewer and correctedGrammar 2000.")
	}

	// The verdict a mode submits when the person does neither skip nor report.
	implied := map[string]string{modeBlind: verdictBlind, modeRoman: verdictRoman, modeAlternatives: verdictAlternatives}[in.ReviewMode]
	allowed := []string{implied, verdictSkip, verdictInappropriate}
	if in.ReviewMode == modeVerify {
		allowed = []string{verdictCorrect, verdictMinor, verdictIncorrect, verdictAnother, verdictUnnatural, verdictInappropriate, verdictSkip}
	} else if in.Verdict == "" {
		in.Verdict = implied
	}
	if !slices.Contains(allowed, in.Verdict) {
		return httpx.Invalid("verdict is not known for this mode.")
	}
	if in.ProposedRoman != "" && in.ReviewMode != modeRoman {
		return httpx.Invalid("proposedRoman goes with unicode_to_roman.")
	}
	if len(in.AcceptedTargets) > 0 && in.ReviewMode != modeAlternatives {
		return httpx.Invalid("acceptedTargets goes with validate_alternatives.")
	}
	if len(in.AcceptedTargets) > maxTargets {
		return httpx.Invalid("Too many acceptedTargets.")
	}
	if in.Verdict == verdictSkip || in.Verdict == verdictInappropriate {
		in.ProposedUnicode, in.ProposedRoman, in.CorrectedGrammar, in.AcceptedTargets = "", "", "", nil
		return nil
	}

	var err error
	if in.ProposedUnicode != "" {
		if in.ReviewMode == modeRoman {
			return httpx.Invalid("proposedUnicode does not go with unicode_to_roman.")
		}
		if in.ProposedUnicode, err = cleanUnicode("proposedUnicode", in.ProposedUnicode); err != nil {
			return err
		}
	}
	switch in.ReviewMode {
	case modeBlind:
		if in.ProposedUnicode == "" {
			return httpx.Invalid("proposedUnicode is required.")
		}
	case modeRoman:
		in.ProposedRoman, err = cleanRoman("proposedRoman", in.ProposedRoman)
		return err
	case modeAlternatives:
		if len(in.AcceptedTargets) == 0 && in.ProposedUnicode == "" {
			return httpx.Invalid("Choose at least one acceptable text, or write one.")
		}
	case modeVerify:
		if in.Verdict == verdictAnother && in.ProposedUnicode == "" {
			return httpx.Invalid("another_valid_form needs proposedUnicode.")
		}
	}
	return nil
}

// Review answers POST /translit/{id}/review.
func (s *Service) Review(w http.ResponseWriter, r *http.Request) error {
	id, err := lab.PathID(r)
	if err != nil {
		return err
	}
	var in reviewInput
	if err := httpx.Decode(r, &in); err != nil {
		return err
	}
	if err := in.validate(); err != nil {
		return err
	}
	ctx, reviewer := r.Context(), auth.From(r).UserID
	if err := s.Limiter.Allow(ruleReview, reviewer); err != nil {
		return err
	}
	cfg, err := loadConfig(ctx, s.Store)
	if err != nil {
		return err
	}
	terms, err := voice.LoadModerationTerms(ctx, s.Store)
	if err != nil {
		return err
	}

	var out outcome
	err = s.Store.Tx(ctx, func(tx pgx.Tx) error {
		out, err = review(ctx, tx, cfg, terms, id, reviewer, in)
		return err
	})
	if err != nil {
		return err
	}
	body := map[string]any{"reviewId": out.reviewID, "verificationStatus": out.status,
		"consensusReached": out.consensus, "pointsAwarded": out.awarded}
	if out.comparison != nil {
		body["comparison"] = out.comparison
	}
	return httpx.JSON(w, http.StatusOK, body)
}

type outcome struct {
	reviewID, status string
	consensus        bool
	awarded          int
	comparison       *comparison
}

func review(ctx context.Context, tx pgx.Tx, cfg Config, terms []voice.ModerationTerm, id, reviewer string,
	in reviewInput) (outcome, error) {
	var out outcome
	if err := lockConsensus(ctx, tx); err != nil {
		return out, err
	}
	s, err := lockSentence(ctx, tx, id)
	if err != nil {
		return out, err
	}
	if s.hidden() {
		return out, httpx.NotFound() // hidden sentences look the same as missing ones
	}
	var done, trusted bool
	if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM translit_reviews WHERE sentence_id = $1 AND revision_no = $2
				AND reviewer_user_id = $3 AND review_mode = $4),
			COALESCE((SELECT is_trusted_reviewer FROM translit_user_metrics WHERE user_id = $3), FALSE)`,
		id, in.RevisionNo, reviewer, in.ReviewMode).Scan(&done, &trusted); err != nil {
		return out, err
	}
	if done {
		return out, errDuplicate
	}
	if in.RevisionNo != s.ActiveRevision {
		return out, errStale
	}
	revisions, err := loadRevisions(ctx, tx, id)
	if err != nil {
		return out, err
	}
	if in.Verdict != verdictSkip {
		own, err := contributed(ctx, tx, s, revisions, reviewer)
		if err != nil {
			return out, err
		}
		if own {
			return out, errSelfReview
		}
	}
	// Anyone who is shown a sentence may report it, also after it was settled.
	if in.Verdict != verdictInappropriate && !s.openFor(in.ReviewMode) {
		return out, httpx.Fail(http.StatusConflict, "state_conflict", "This sentence is no longer open for review.")
	}

	// A conversion is only blind from someone who has not worked on the sentence before.
	if in.ReviewMode == modeBlind && in.Verdict == verdictBlind {
		var seen bool
		if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM translit_reviews WHERE sentence_id = $1 AND reviewer_user_id = $2)`,
			id, reviewer).Scan(&seen); err != nil {
			return out, err
		}
		if seen {
			return out, errDuplicate
		}
	}

	// What was chosen in Mode D must be what was offered.
	current := targets(s.Unicode, s.Alternatives)
	accepted := []string{}
	for _, chosen := range in.AcceptedTargets {
		i := slices.IndexFunc(current, func(t string) bool { return nepali.Normalize(t) == nepali.Normalize(chosen) })
		if i < 0 {
			return out, httpx.Invalid("acceptedTargets must come from the offered texts; write a new one in proposedUnicode.")
		}
		if !slices.Contains(accepted, current[i]) {
			accepted = append(accepted, current[i])
		}
	}

	// A proposal that is the current text proposes nothing.
	if in.ReviewMode == modeVerify && in.ProposedUnicode != "" {
		switch {
		case in.ProposedUnicode == s.Unicode && in.Verdict == verdictAnother:
			return out, httpx.Invalid("Write the other valid form in proposedUnicode.")
		case in.ProposedUnicode == s.Unicode:
			in.ProposedUnicode = ""
		case in.Verdict == verdictCorrect:
			return out, httpx.Invalid("completely_correct does not go with a different proposedUnicode.")
		}
	}

	existing := map[string]string{"roman": s.Roman, "unicode": strings.Join(current, "\n")}
	findings := newFindings(terms, existing, map[string]string{"proposed": in.ProposedUnicode, "proposed_roman": in.ProposedRoman,
		"grammar": in.CorrectedGrammar, "notes": in.Notes})
	if mustNotStore(findings) {
		return out, errContent
	}

	var matches *bool
	if in.ReviewMode == modeBlind && in.Verdict == verdictBlind {
		reference, submitted := compareKey(s.Unicode), compareKey(in.ProposedUnicode)
		out.comparison = &comparison{SubmittedUnicode: in.ProposedUnicode, ReferenceUnicode: s.Unicode,
			ExactMatch: in.ProposedUnicode == s.Unicode, NormalizedMatch: reference == submitted, CER: cer(reference, submitted)}
		matches = &out.comparison.NormalizedMatch
	}

	err = tx.QueryRow(ctx, `INSERT INTO translit_reviews (sentence_id, revision_no, reviewer_user_id, review_mode, verdict,
			proposed_unicode, proposed_roman, accepted_targets, corrected_grammar, matches_ai, review_duration_ms,
			is_trusted_reviewer, notes, created_at)
		VALUES ($1, $2, $3, $4, $5, NULLIF($6, ''), NULLIF($7, ''), $8, NULLIF($9, ''), $10, $11, $12, NULLIF($13, ''), clock_timestamp())
		RETURNING id`, id, s.ActiveRevision, reviewer, in.ReviewMode, in.Verdict, in.ProposedUnicode, in.ProposedRoman, accepted,
		in.CorrectedGrammar, matches, in.ReviewDurationMs, trusted, in.Notes).Scan(&out.reviewID)
	if err != nil {
		var pg *pgconn.PgError
		if errors.As(err, &pg) && strings.Contains(pg.Message, "self_review_forbidden") {
			return out, errSelfReview
		}
		if store.IsUnique(err, "") {
			return out, errDuplicate
		}
		return out, err
	}
	out.status = s.Status
	if in.Verdict == verdictSkip {
		return out, nil
	}

	rapid := in.ReviewDurationMs < cfg.MinReviewMs
	d := metricDelta{total: 1}
	if rapid {
		d.rapid = 1
		if _, err := tx.Exec(ctx, `UPDATE translit_reviews SET invalidated_at = NOW(), invalidation_reason = 'rapid_review'
			WHERE id = $1`, out.reviewID); err != nil {
			return out, err
		}
	} else if in.ReviewMode == modeBlind && in.Verdict == verdictBlind {
		d.blind = 1
		if *matches {
			d.blindMatches = 1
		}
	}
	if err := bumpMetrics(ctx, tx, reviewer, d); err != nil {
		return out, err
	}

	// A report hides the sentence at once, however quickly it was made: a moderator can undo it.
	if in.Verdict == verdictInappropriate {
		if err := quarantine(ctx, tx, s, voice.ModerationMatch{Source: "community", Category: verdictInappropriate, Severity: "quarantine"},
			reviewer); err != nil {
			return out, err
		}
		out.status = s.Status
		return out, nil
	}
	if rapid {
		return out, nil // kept as evidence, decides nothing
	}
	if err := points.Activity(ctx, tx, reviewer); err != nil {
		return out, err
	}
	if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET human_review_count = human_review_count + $2,
			priority_score = LEAST(10, priority_score + $3), updated_at = NOW() WHERE id = $1`,
		id, boolInt(in.ReviewMode != modeRoman), float64(boolInt(in.ReviewMode != modeRoman))*2); err != nil {
		return out, err
	}

	if in.ReviewMode == modeRoman {
		out.awarded, err = contributeRoman(ctx, tx, s, reviewer, in.ProposedRoman, len(findings) == 0)
		if err != nil {
			return out, err
		}
		return out, points.Badges(ctx, tx, reviewer)
	}

	if s.Status != statusPending && s.Status != statusCorrected {
		if err := setStatus(ctx, tx, s, statusPending, "community", &reviewer, "first human review", nil); err != nil {
			return out, err
		}
	}
	// A grammatical polish is kept beside the transliteration target and never replaces it.
	if in.CorrectedGrammar != "" && s.Grammar == nil && len(findings) == 0 {
		if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET corrected_grammar_text = $2 WHERE id = $1`, id, in.CorrectedGrammar); err != nil {
			return out, err
		}
		s.Grammar = &in.CorrectedGrammar
	}

	// A proposed text changes the sentence: a correction replaces the primary, another form joins it.
	proposal := in.ProposedUnicode
	if proposal != "" && in.ReviewMode != modeBlind && proposal != s.Unicode {
		correction := in.ReviewMode == modeVerify && in.Verdict != verdictAnother && in.Verdict != verdictCorrect
		switch {
		case correction:
			if err := applyCorrection(ctx, tx, s, cfg, "human_correction", proposal, reviewer, "community"); err != nil {
				return out, err
			}
			if err := bumpMetrics(ctx, tx, reviewer, metricDelta{proposed: 1}); err != nil {
				return out, err
			}
			if err := flagSentence(ctx, tx, s, findings); err != nil {
				return out, err
			}
			out.status = s.Status
			return out, nil
		case len(s.Alternatives) < maxTargets && len(targets(s.Unicode, s.Alternatives)) <
			len(targets(s.Unicode, append(slices.Clone(s.Alternatives), proposal))):
			if err := addRevision(ctx, tx, s, cfg, "human_alternative", s.Unicode, append(slices.Clone(s.Alternatives), proposal),
				s.Grammar, &reviewer, nil); err != nil {
				return out, err
			}
			if err := bumpMetrics(ctx, tx, reviewer, metricDelta{proposed: 1}); err != nil {
				return out, err
			}
			if revisions, err = loadRevisions(ctx, tx, id); err != nil {
				return out, err
			}
			if err := flagSentence(ctx, tx, s, findings); err != nil {
				return out, err
			}
		}
	} else if proposal != "" && len(findings) > 0 {
		if err := flagSentence(ctx, tx, s, findings); err != nil {
			return out, err
		}
	}

	credits, settled, err := decideSentence(ctx, tx, s, cfg, revisions, reviewer)
	out.status, out.consensus, out.awarded = s.Status, settled, credits[reviewer]
	return out, err
}

func boolInt(b bool) int {
	if b {
		return 1
	}
	return 0
}

// flagSentence keeps a text with a milder finding from the community until a moderator has seen it.
func flagSentence(ctx context.Context, tx pgx.Tx, s *sentence, findings []voice.ModerationMatch) error {
	if len(findings) == 0 {
		return nil
	}
	_, err := tx.Exec(ctx, `UPDATE translit_sentences SET moderation_flagged = TRUE, moderation_cleared_at = NULL,
		moderation_cleared_by = NULL, moderation_flags = moderation_flags || $2::jsonb WHERE id = $1`, s.ID, findings)
	s.Flagged, s.Cleared = true, false
	return err
}

// quarantine hides a sentence and puts it before a moderator.
func quarantine(ctx context.Context, tx pgx.Tx, s *sentence, finding voice.ModerationMatch, reporter string) error {
	if err := flagSentence(ctx, tx, s, []voice.ModerationMatch{finding}); err != nil {
		return err
	}
	s.Escalated = true
	return setStatus(ctx, tx, s, statusQuarantined, "community", &reporter, "reported as inappropriate", nil)
}

// applyCorrection replaces the primary text. The new one needs its own independent verification.
func applyCorrection(ctx context.Context, tx pgx.Tx, s *sentence, cfg Config, source, text, author, actorKind string) error {
	taken, err := duplicatePair(ctx, tx, s, text)
	if err != nil {
		return err
	}
	if taken {
		return escalate(ctx, tx, s, "the corrected text already exists with this Roman text")
	}
	alternatives := slices.DeleteFunc(slices.Clone(s.Alternatives), func(a string) bool {
		return nepali.Normalize(a) == nepali.Normalize(text)
	})
	if err := addRevision(ctx, tx, s, cfg, source, text, alternatives, s.Grammar, &author, nil); err != nil {
		return err
	}
	if err := setStatus(ctx, tx, s, statusCorrected, actorKind, &author, "a reviewer corrected the text",
		map[string]any{"revision": s.ActiveRevision, "source": source}); err != nil {
		return err
	}
	var corrections int
	if err := tx.QueryRow(ctx, `SELECT COUNT(*) FROM translit_revisions WHERE sentence_id = $1
		AND source IN ('human_correction', 'human_blind')`, s.ID).Scan(&corrections); err != nil {
		return err
	}
	if corrections > maxCorrections {
		return escalate(ctx, tx, s, "reviewers keep correcting each other")
	}
	return nil
}

func escalate(ctx context.Context, tx pgx.Tx, s *sentence, reason string) error {
	if s.Escalated {
		return nil
	}
	s.Escalated = true
	if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET escalated_to_moderator = TRUE, required_reviews = $2, updated_at = NOW()
		WHERE id = $1`, s.ID, s.Required); err != nil {
		return err
	}
	from := s.Status
	return lifecycleEvent(ctx, tx, s.ID, &from, s.Status, "system", nil, "escalated: "+reason, nil)
}

// contributeRoman records how this person types the sentence and, when it is a new and plausible
// way that moderation did not flag, adds it to the variants and pays for it.
func contributeRoman(ctx context.Context, tx pgx.Tx, s *sentence, userID, roman string, acceptable bool) (int, error) {
	normalized := normalizedRoman(roman)
	known := normalized == s.RomanNormalized || slices.ContainsFunc(s.Variants, func(v romanVariant) bool {
		return normalizedRoman(v.Roman) == normalized
	})
	tag, err := tx.Exec(ctx, `INSERT INTO translit_roman_contributions (sentence_id, user_id, roman_text, roman_normalized, roman_sha256,
			matches_existing) VALUES ($1, $2, $3, $4, $5, $6) ON CONFLICT (sentence_id, user_id, roman_sha256) DO NOTHING`,
		s.ID, userID, roman, normalized, hashHex(normalized), known)
	if err != nil || tag.RowsAffected() == 0 || known {
		return 0, err
	}
	if !acceptable || len(s.Variants) >= maxVariants || cer(compareKey(s.RomanNormalized), compareKey(normalized)) > maxVariantDistance {
		return 0, nil // kept for a moderator to see, neither merged nor paid
	}
	variant := romanVariant{Roman: roman, VariantType: "community_mobile", Source: "community_mobile"}
	if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET alternative_roman_variants = alternative_roman_variants || $2::jsonb,
		updated_at = NOW() WHERE id = $1`, s.ID, []romanVariant{variant}); err != nil {
		return 0, err
	}
	s.Variants = append(s.Variants, variant)
	paid, err := points.CreditTranslitRomanContributed(ctx, tx, userID, s.ID)
	if err != nil {
		return 0, err
	}
	return paid, bumpMetrics(ctx, tx, userID, metricDelta{roman: 1})
}

// stance is what one reviewer's latest review says about the texts of a sentence.
type stance struct {
	reviewer string
	// for and against the primary text; both false says nothing about it.
	endorses, disputes bool
	// rejects: the sentence itself is wrong or unnatural.
	rejects bool
	trusted bool
	blind   bool
	// forms are the compare keys of the texts this reviewer holds to be valid.
	forms map[string]bool
	// wrote are the keys of the texts this reviewer typed themselves.
	wrote map[string]bool
}

// judged is a stored review, as consensus reads it.
type judged struct {
	Reviewer, Mode, Verdict string
	Proposed                string
	Accepted                []string
	Trusted                 bool
}

// stances keeps the latest review of each person; reviews must be in the order they were made.
func stances(primary string, alternatives []string, reviews []judged) []stance {
	primaryKey := compareKey(primary)
	offered := map[string]bool{}
	for _, t := range targets(primary, alternatives) {
		offered[compareKey(t)] = true
	}
	latest := map[string]int{}
	var out []stance
	for _, r := range reviews {
		x := stance{reviewer: r.Reviewer, trusted: r.Trusted, forms: map[string]bool{}, wrote: map[string]bool{}}
		proposed := compareKey(r.Proposed)
		if proposed != "" {
			x.wrote[proposed] = true
		}
		switch r.Verdict {
		case verdictCorrect:
			x.endorses = true
			x.forms[primaryKey] = true
		case verdictAnother:
			x.endorses = true
			x.forms[primaryKey], x.forms[proposed] = true, true
		case verdictMinor:
			x.disputes = true
		case verdictIncorrect, verdictUnnatural:
			x.disputes, x.rejects = true, true
		case verdictBlind:
			x.blind = true
			x.forms[proposed] = true
			x.endorses = proposed == primaryKey
			// Typing another accepted form says nothing against the primary one.
			x.disputes = !offered[proposed]
		case verdictAlternatives:
			for _, a := range r.Accepted {
				x.forms[compareKey(a)] = true
			}
			if proposed != "" {
				x.forms[proposed] = true
			}
			x.endorses = x.forms[primaryKey]
			x.disputes = !x.endorses
		default:
			continue
		}
		if i, ok := latest[r.Reviewer]; ok {
			out[i] = x
			continue
		}
		latest[r.Reviewer] = len(out)
		out = append(out, x)
	}
	return out
}

type tally struct {
	endorse, dispute, reject, trusted int
	// forms counts the texts, the primary one among them, that a quorum holds to be valid.
	forms int
}

func count(all []stance, primary string) tally {
	var t tally
	support := map[string]int{}
	for _, x := range all {
		if x.endorses {
			t.endorse++
			if x.trusted {
				t.trusted++
			}
		}
		if x.disputes {
			t.dispute++
		}
		if x.rejects {
			t.reject++
		}
		for key := range x.forms {
			support[key]++
		}
	}
	if support[compareKey(primary)] >= 2 {
		for _, n := range support {
			if n >= 2 {
				t.forms++
			}
		}
	}
	return t
}

type decision int

const (
	keepWaiting decision = iota
	settleVerified
	settleMultiple
	settleRejected
	askMore
	askModerator
)

// consensus turns the reviews of one text into the next step. required is how many agreeing
// people the sentence needs, never fewer than two; disagreement is the raised bar once they
// differ. A trusted reviewer and one other suffice where nobody disputes.
func consensus(t tally, required, disagreement int) decision {
	required = max(required, 2)
	verified := settleVerified
	if t.forms >= 2 {
		verified = settleMultiple
	}
	switch {
	case t.endorse > 0 && t.dispute > 0:
		bar := max(required, disagreement)
		switch {
		case t.endorse >= bar && t.endorse > 2*t.dispute:
			return verified
		case t.reject >= bar && t.reject > 2*t.endorse:
			return settleRejected
		case t.endorse+t.dispute > disagreement:
			return askModerator
		}
		return askMore
	case t.dispute == 0:
		if t.endorse >= required || (t.endorse >= 2 && t.trusted >= 1) {
			return verified
		}
	default: // only disputes
		switch {
		case t.reject >= 2:
			return settleRejected
		case t.dispute > disagreement:
			return askModerator
		}
	}
	return keepWaiting
}

// promoted is the text, other than the primary, that two people arrived at independently and that
// should now be checked as the primary one. The text is as its longest writer typed it.
func promoted(all []stance, reviews []judged, primary string, alternatives []string) (text, author, source string) {
	primaryKey := compareKey(primary)
	offered := map[string]bool{}
	for _, t := range targets(primary, alternatives) {
		offered[compareKey(t)] = true
	}
	endorsed := slices.ContainsFunc(all, func(x stance) bool { return x.endorses })
	blind, chosen := map[string]int{}, map[string]int{}
	for _, x := range all {
		for key := range x.forms {
			if key == primaryKey {
				continue
			}
			if x.blind {
				blind[key]++
			}
			chosen[key]++
		}
	}
	var keys []string
	for key, n := range chosen {
		switch {
		// Two blind reviewers wrote a text nobody had offered.
		case blind[key] >= 2 && !offered[key]:
			keys = append(keys, key)
		// Two people hold another text and nobody holds the primary one.
		case n >= 2 && !endorsed:
			keys = append(keys, key)
		}
	}
	slices.SortFunc(keys, func(a, b string) int {
		if chosen[a] != chosen[b] {
			return chosen[b] - chosen[a]
		}
		return strings.Compare(a, b)
	})
	if len(keys) == 0 {
		return "", "", ""
	}
	source = "human_correction"
	if blind[keys[0]] >= 2 {
		source = "human_blind"
	}
	for _, r := range reviews {
		if compareKey(r.Proposed) == keys[0] && len([]rune(r.Proposed)) > len([]rune(text)) {
			text, author = r.Proposed, r.Reviewer
		}
	}
	if text == "" { // only chosen from the offered forms, never typed
		for _, a := range alternatives {
			if compareKey(a) == keys[0] {
				for _, x := range all {
					if x.forms[keys[0]] {
						return a, x.reviewer, source
					}
				}
			}
		}
	}
	return text, author, source
}

func loadReviews(ctx context.Context, q store.Querier, id string, from int) ([]judged, error) {
	rows, err := q.Query(ctx, `SELECT x.reviewer_user_id, x.review_mode, x.verdict, COALESCE(x.proposed_unicode, ''),
			x.accepted_targets, COALESCE(m.is_trusted_reviewer, FALSE)
		FROM translit_reviews x LEFT JOIN translit_user_metrics m ON m.user_id = x.reviewer_user_id
		WHERE x.sentence_id = $1 AND x.revision_no >= $2 AND x.invalidated_at IS NULL
		  AND x.review_mode <> 'unicode_to_roman' AND x.verdict NOT IN ('skip', 'inappropriate')
		ORDER BY x.created_at, x.id`, id, from)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowToStructByPos[judged])
}

// decideSentence applies the reviews of the active text, including the one just stored. It
// returns what each person was paid and whether the sentence was settled.
func decideSentence(ctx context.Context, tx pgx.Tx, s *sentence, cfg Config, revisions []revision,
	reviewer string) (map[string]int, bool, error) {
	start := lineageStart(revisions, s.ActiveRevision, s.Unicode)
	reviews, err := loadReviews(ctx, tx, s.ID, start)
	if err != nil {
		return nil, false, err
	}
	all := stances(s.Unicode, s.Alternatives, reviews)

	if text, author, source := promoted(all, reviews, s.Unicode, s.Alternatives); text != "" {
		return nil, false, applyCorrection(ctx, tx, s, cfg, source, text, author, "community")
	}

	t := count(all, s.Unicode)
	detail := map[string]any{"endorse": t.endorse, "dispute": t.dispute, "revision": s.ActiveRevision}
	step := consensus(t, max(s.Required, cfg.MinAgreeingReviews), cfg.DisagreementReviews)
	switch step {
	case settleVerified, settleMultiple, settleRejected:
		if s.blocked() {
			return nil, false, nil // a moderator has to clear the flag first
		}
		to, reason := statusVerified, "independent reviewers agree"
		switch step {
		case settleMultiple:
			to, reason = statusMultiple, "independent reviewers agree that several forms are valid"
		case settleRejected:
			to, reason = statusRejected, "independent reviewers reject the sentence"
		}
		s.Escalated = false
		if err := setStatus(ctx, tx, s, to, "community", &reviewer, reason, detail); err != nil {
			return nil, false, err
		}
		credits, err := settle(ctx, tx, s, revisions, start, all)
		return credits, true, err
	case askMore, askModerator:
		if s.Required < cfg.DisagreementReviews {
			s.Required = cfg.DisagreementReviews
			if _, err := tx.Exec(ctx, `UPDATE translit_sentences SET required_reviews = $2 WHERE id = $1`, s.ID, s.Required); err != nil {
				return nil, false, err
			}
			from := s.Status
			if err := lifecycleEvent(ctx, tx, s.ID, &from, s.Status, "system", nil, "reviewers disagree", detail); err != nil {
				return nil, false, err
			}
		}
		if step == askModerator {
			return nil, false, escalate(ctx, tx, s, "reviewers still disagree")
		}
	}
	return nil, false, nil
}

// settle pays everyone a decision proves right and updates their records. The ledger keys make
// each payment happen once, however often a sentence is settled.
func settle(ctx context.Context, tx pgx.Tx, s *sentence, revisions []revision, start int, all []stance) (map[string]int, error) {
	credits, affected := map[string]int{}, map[string]bool{}
	rejected := s.Status == statusRejected

	// Writers of the primary text, and of the other forms a quorum accepted.
	writers := map[string]bool{}
	if !rejected {
		for _, r := range revisions {
			if r.No == start && r.Author != nil && slices.Contains(humanSources, r.Source) && r.Source != "moderator" {
				writers[*r.Author] = true
			}
		}
		rows, err := tx.Query(ctx, `SELECT x.reviewer_user_id, x.proposed_unicode FROM translit_reviews x
			JOIN translit_revisions v ON v.sentence_id = x.sentence_id AND v.revision_no = x.revision_no
			WHERE x.sentence_id = $1 AND x.invalidated_at IS NULL AND x.proposed_unicode IS NOT NULL AND v.unicode_text <> $2
			  AND x.revision_no < $3`, s.ID, s.Unicode, start)
		if err != nil {
			return nil, err
		}
		var userID, proposed string
		primary := compareKey(s.Unicode)
		if _, err := pgx.ForEachRow(rows, []any{&userID, &proposed}, func() error {
			if compareKey(proposed) == primary {
				writers[userID] = true
			}
			return nil
		}); err != nil {
			return nil, err
		}
		if s.Status == statusMultiple {
			support := map[string]int{}
			for _, x := range all {
				for key := range x.forms {
					support[key]++
				}
			}
			for _, x := range all {
				for key := range x.wrote {
					if key != primary && support[key] >= 2 {
						writers[x.reviewer] = true
					}
				}
			}
		}
	}
	for userID := range writers {
		paid, err := points.CreditTranslitCorrectionAccepted(ctx, tx, userID, s.ID, start)
		if err != nil {
			return nil, err
		}
		if paid > 0 {
			credits[userID] += paid
			affected[userID] = true
			if err := bumpMetrics(ctx, tx, userID, metricDelta{accepted: 1}); err != nil {
				return nil, err
			}
		}
	}

	for _, x := range all {
		if writers[x.reviewer] {
			continue
		}
		right, wrong := x.endorses || (!x.disputes && len(x.forms) > 0), x.disputes
		if rejected {
			right, wrong = x.rejects, x.endorses
		}
		if !right {
			if wrong {
				affected[x.reviewer] = true
				if err := bumpMetrics(ctx, tx, x.reviewer, metricDelta{disagreed: 1}); err != nil {
					return nil, err
				}
			}
			continue
		}
		credit := points.CreditTranslitReviewConfirmed
		if x.blind {
			credit = points.CreditTranslitBlindVerified
		}
		paid, err := credit(ctx, tx, x.reviewer, s.ID, start)
		if err != nil {
			return nil, err
		}
		if paid > 0 {
			credits[x.reviewer] += paid
			affected[x.reviewer] = true
			if err := bumpMetrics(ctx, tx, x.reviewer, metricDelta{agreed: 1}); err != nil {
				return nil, err
			}
		}
	}

	users := make([]string, 0, len(affected))
	for userID := range affected {
		users = append(users, userID)
	}
	slices.Sort(users)
	for _, userID := range users {
		if err := points.Badges(ctx, tx, userID); err != nil {
			return nil, err
		}
	}
	return credits, nil
}
