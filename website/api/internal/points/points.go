// Package points is the append-only server ledger, badges, streaks and daily challenges.
// Balances are sums; the browser never writes any of this.
package points

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"time"

	"github.com/jackc/pgx/v5"
)

// RuleVersion is written on every ledger row, so a change of values is visible in history.
const RuleVersion = "v1"

const (
	dailyPendingCap   = 200
	dailyChooseOneCap = 100
	newAccountAge     = 24 * time.Hour
)

// Base is the point value of an accepted contribution per mode.
var Base = map[string]int{
	"transliteration": 5, "reverse_transliteration": 5, "translation": 10, "word_correction": 5,
	"best_suggestion": 2, "sentence_improvement": 10, "vocabulary_verify": 2, "voice_prompt": 8,
}

var chooseOne = []string{"best_suggestion", "vocabulary_verify"}

// Kathmandu is Nepal time (UTC+05:45, no daylight saving).
var Kathmandu = time.FixedZone("NPT", 5*3600+45*60)

// Today is the current day in Kathmandu.
func Today() string { return time.Now().In(Kathmandu).Format(time.DateOnly) }

type entry struct {
	userID, bucket, reason, sourceType, sourceID, key string
	delta                                             int
	reverses                                          *string
}

func insert(ctx context.Context, tx pgx.Tx, e entry) error {
	_, err := tx.Exec(ctx, `INSERT INTO points_ledger
		(user_id, bucket, delta, reason, source_type, source_id, idempotency_key, reverses_id, rule_version)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9) ON CONFLICT (idempotency_key) DO NOTHING`,
		e.userID, e.bucket, e.delta, e.reason, e.sourceType, e.sourceID, e.key, e.reverses, RuleVersion)
	return err
}

// Activity records that the user contributed today.
func Activity(ctx context.Context, tx pgx.Tx, userID string) error {
	_, err := tx.Exec(ctx, `INSERT INTO user_activity_days (user_id, day) VALUES ($1, $2) ON CONFLICT DO NOTHING`, userID, Today())
	return err
}

// CreditPending adds the mode's pending points, within the daily caps, and returns what it added.
func CreditPending(ctx context.Context, tx pgx.Tx, userID, submissionID, mode string, revision int) (int, error) {
	return creditPending(ctx, tx, userID, submissionID, mode, revision, Base[mode])
}

func creditPending(ctx context.Context, tx pgx.Tx, userID, submissionID, mode string, revision, base int) (int, error) {
	// The row lock makes the cap hold under concurrent submissions.
	var created time.Time
	if err := tx.QueryRow(ctx, `SELECT created_at FROM users WHERE id = $1 FOR UPDATE`, userID).Scan(&created); err != nil {
		return 0, err
	}
	if err := Activity(ctx, tx, userID); err != nil {
		return 0, err
	}
	var total, choose int
	if err := tx.QueryRow(ctx, `SELECT COALESCE(SUM(l.delta), 0),
			COALESCE(SUM(l.delta) FILTER (WHERE s.mode = ANY($3)), 0)
		FROM points_ledger l JOIN lab_submissions s ON s.id::text = l.source_id
		WHERE l.user_id = $1 AND l.reason = 'submission_pending'
		  AND (l.created_at AT TIME ZONE 'Asia/Kathmandu')::date = $2::date`,
		userID, Today(), chooseOne).Scan(&total, &choose); err != nil {
		return 0, err
	}
	capTotal, capChoose := dailyPendingCap, dailyChooseOneCap
	if time.Since(created) < newAccountAge {
		capTotal, capChoose = capTotal/2, capChoose/2
	}
	amount := min(base, capTotal-total)
	if slices.Contains(chooseOne, mode) {
		amount = min(amount, capChoose-choose)
	}
	if amount <= 0 {
		return 0, nil
	}
	return amount, insert(ctx, tx, entry{userID: userID, bucket: "pending", delta: amount, reason: "submission_pending",
		sourceType: "submission", sourceID: submissionID, key: fmt.Sprintf("sub:%s:r%d:pending", submissionID, revision)})
}

// Release removes whatever is still pending for a submission.
func Release(ctx context.Context, tx pgx.Tx, userID, submissionID string, revision int) error {
	var outstanding int
	if err := tx.QueryRow(ctx, `SELECT COALESCE(SUM(delta), 0) FROM points_ledger
		WHERE user_id = $1 AND bucket = 'pending' AND source_type = 'submission' AND source_id = $2`,
		userID, submissionID).Scan(&outstanding); err != nil {
		return err
	}
	if outstanding <= 0 {
		return nil
	}
	return insert(ctx, tx, entry{userID: userID, bucket: "pending", delta: -outstanding, reason: "pending_released",
		sourceType: "submission", sourceID: submissionID, key: fmt.Sprintf("sub:%s:r%d:release", submissionID, revision)})
}

// Accept moves a submission's points from pending to verified. A submission that earned nothing
// pending (anonymous, or over the cap) earns nothing verified.
func Accept(ctx context.Context, tx pgx.Tx, userID, submissionID string, revision int) error {
	var original int
	if err := tx.QueryRow(ctx, `SELECT COALESCE(MAX(delta), 0) FROM points_ledger
		WHERE user_id = $1 AND reason = 'submission_pending' AND source_id = $2`, userID, submissionID).Scan(&original); err != nil {
		return err
	}
	if err := Release(ctx, tx, userID, submissionID, revision); err != nil {
		return err
	}
	if original <= 0 {
		return nil
	}
	return insert(ctx, tx, entry{userID: userID, bucket: "verified", delta: original, reason: "submission_accepted",
		sourceType: "submission", sourceID: submissionID, key: fmt.Sprintf("sub:%s:r%d:accept", submissionID, revision)})
}

// ConfirmReviews gives one point to each signed-in reviewer whose verdict matched the decision.
func ConfirmReviews(ctx context.Context, tx pgx.Tx, submissionID, verdict string) error {
	rows, err := tx.Query(ctx, `SELECT id, reviewer_user_id FROM lab_reviews
		WHERE submission_id = $1 AND verdict = $2 AND reviewer_user_id IS NOT NULL`, submissionID, verdict)
	if err != nil {
		return err
	}
	type review struct{ ID, UserID string }
	reviews, err := pgx.CollectRows(rows, pgx.RowToStructByPos[review])
	if err != nil {
		return err
	}
	for _, r := range reviews {
		if err := insert(ctx, tx, entry{userID: r.UserID, bucket: "verified", delta: 1, reason: "review_confirmed",
			sourceType: "submission", sourceID: submissionID, key: "review:" + r.ID + ":confirmed"}); err != nil {
			return err
		}
	}
	return nil
}

// Voice points. An upload earns little by itself; the rest is paid once people have verified it.
const (
	voicePending             = 2
	voiceVerified            = 8
	voiceReviewConfirmed     = 3
	voiceCorrectionAccepted  = 5
	voiceDiversityBonus      = 3
	voiceRegionalBadgeStates = `('HUMAN_VERIFIED', 'TRAINING_APPROVED', 'EVALUATION_RESERVED')`
)

// CreditVoicePending adds the pending points of an upload, within the daily caps.
func CreditVoicePending(ctx context.Context, tx pgx.Tx, userID, submissionID string, revision int) (int, error) {
	return creditPending(ctx, tx, userID, submissionID, "voice_prompt", revision, voicePending)
}

// creditVoice pays one voice reward. Every row names the submission as its source, so Reverse
// undoes all of them together; the revision in the key lets a reopened recording be paid again.
func creditVoice(ctx context.Context, tx pgx.Tx, userID, submissionID, reason, key string, revision, delta int) (int, error) {
	tag, err := tx.Exec(ctx, `INSERT INTO points_ledger
		(user_id, bucket, delta, reason, source_type, source_id, idempotency_key, rule_version)
		VALUES ($1, 'verified', $2, $3, 'submission', $4, $5, $6) ON CONFLICT (idempotency_key) DO NOTHING`,
		userID, delta, reason, submissionID, fmt.Sprintf("voice:%s:r%d:%s", submissionID, revision, key), RuleVersion)
	if err != nil || tag.RowsAffected() == 0 {
		return 0, err
	}
	return delta, nil
}

// CreditVoiceVerified releases what is pending and pays the contributor of a verified recording.
func CreditVoiceVerified(ctx context.Context, tx pgx.Tx, userID, submissionID string, revision int) (int, error) {
	if err := Release(ctx, tx, userID, submissionID, revision); err != nil {
		return 0, err
	}
	return creditVoice(ctx, tx, userID, submissionID, "voice_verified", "verified", revision, voiceVerified)
}

// CreditVoiceReviewConfirmed pays a reviewer whose independent vote matched the consensus.
func CreditVoiceReviewConfirmed(ctx context.Context, tx pgx.Tx, userID, submissionID string, revision int) (int, error) {
	return creditVoice(ctx, tx, userID, submissionID, "voice_review_confirmed", "review:"+userID, revision, voiceReviewConfirmed)
}

// CreditVoiceCorrectionAccepted pays the reviewer whose proposed transcript was verified by others.
func CreditVoiceCorrectionAccepted(ctx context.Context, tx pgx.Tx, userID, submissionID string, revision int) (int, error) {
	return creditVoice(ctx, tx, userID, submissionID, "voice_correction_accepted", "correction:"+userID, revision, voiceCorrectionAccepted)
}

// CreditVoiceDiversityBonus pays extra for a verified recording the dataset has little of.
func CreditVoiceDiversityBonus(ctx context.Context, tx pgx.Tx, userID, submissionID string, revision int) (int, error) {
	return creditVoice(ctx, tx, userID, submissionID, "voice_diversity_bonus", "diversity", revision, voiceDiversityBonus)
}

// Transliteration dataset points. All are verified points, paid once people agree, except the
// one for a new way of typing a sentence.
const (
	translitReviewConfirmed    = 3
	translitCorrectionAccepted = 6
	translitBlindVerified      = 5
	translitRomanContributed   = 3
)

// creditTranslit pays one transliteration reward, once per key however often it is asked.
func creditTranslit(ctx context.Context, tx pgx.Tx, userID, sentenceID, reason, key string, delta int) (int, error) {
	tag, err := tx.Exec(ctx, `INSERT INTO points_ledger
		(user_id, bucket, delta, reason, source_type, source_id, idempotency_key, rule_version)
		VALUES ($1, 'verified', $2, $3, 'translit_sentence', $4, $5, $6) ON CONFLICT (idempotency_key) DO NOTHING`,
		userID, delta, reason, sentenceID, "translit:"+sentenceID+":"+key, RuleVersion)
	if err != nil || tag.RowsAffected() == 0 {
		return 0, err
	}
	return delta, nil
}

// CreditTranslitReviewConfirmed pays a reviewer whose verdict matched the consensus. revision is
// the first one that held the judged text; a reviewer is paid once per text, blind or not.
func CreditTranslitReviewConfirmed(ctx context.Context, tx pgx.Tx, userID, sentenceID string, revision int) (int, error) {
	return creditTranslit(ctx, tx, userID, sentenceID, "translit_review_confirmed",
		fmt.Sprintf("r%d:review:%s", revision, userID), translitReviewConfirmed)
}

// CreditTranslitBlindVerified pays a blind transcription that matched the verified text.
func CreditTranslitBlindVerified(ctx context.Context, tx pgx.Tx, userID, sentenceID string, revision int) (int, error) {
	return creditTranslit(ctx, tx, userID, sentenceID, "translit_blind_verified",
		fmt.Sprintf("r%d:review:%s", revision, userID), translitBlindVerified)
}

// CreditTranslitCorrectionAccepted pays whoever wrote a text that others then verified.
func CreditTranslitCorrectionAccepted(ctx context.Context, tx pgx.Tx, userID, sentenceID string, revision int) (int, error) {
	return creditTranslit(ctx, tx, userID, sentenceID, "translit_correction_accepted",
		fmt.Sprintf("r%d:correction:%s", revision, userID), translitCorrectionAccepted)
}

// CreditTranslitRomanContributed pays for a new way of typing a sentence, once per sentence.
func CreditTranslitRomanContributed(ctx context.Context, tx pgx.Tx, userID, sentenceID string) (int, error) {
	return creditTranslit(ctx, tx, userID, sentenceID, "translit_roman_contributed", "roman:"+userID, translitRomanContributed)
}

// Reverse negates every verified row a submission produced, then re-checks the badges affected.
func Reverse(ctx context.Context, tx pgx.Tx, submissionID string) error {
	rows, err := tx.Query(ctx, `SELECT l.id, l.user_id, l.delta FROM points_ledger l
		WHERE l.source_type = 'submission' AND l.source_id = $1 AND l.bucket = 'verified' AND l.delta > 0
		  AND NOT EXISTS (SELECT 1 FROM points_ledger r WHERE r.reverses_id = l.id)`, submissionID)
	if err != nil {
		return err
	}
	type credit struct {
		ID, UserID string
		Delta      int
	}
	credits, err := pgx.CollectRows(rows, pgx.RowToStructByPos[credit])
	if err != nil {
		return err
	}
	for _, c := range credits {
		if err := insert(ctx, tx, entry{userID: c.UserID, bucket: "verified", delta: -c.Delta, reason: "moderator_reversal",
			sourceType: "submission", sourceID: submissionID, key: "reverse:" + c.ID, reverses: &c.ID}); err != nil {
			return err
		}
	}
	return nil
}

type badgeRule struct {
	Accepted       int      `json:"accepted"`
	Modes          []string `json:"modes"`
	DistinctModes  int      `json:"distinct_modes"`
	AccountAgeDays int      `json:"account_age_days"`

	VoiceReviewsAgreed       int `json:"voice_reviews_agreed"`
	VoiceCorrectionsAccepted int `json:"voice_corrections_accepted"`
	VoiceRegionalVerified    int `json:"voice_regional_verified"`

	TranslitReviewsAgreed    int `json:"translit_reviews_agreed"`
	TranslitBlindSubmissions int `json:"translit_blind_submissions"`
	TranslitRomanVariants    int `json:"translit_roman_variants"`
}

// Badges awards and revokes badges from the user's currently accepted contributions.
func Badges(ctx context.Context, tx pgx.Tx, userID string) error {
	var created time.Time
	err := tx.QueryRow(ctx, `SELECT created_at FROM users WHERE id = $1 AND status <> 'deleted'`, userID).Scan(&created)
	if errors.Is(err, pgx.ErrNoRows) {
		return nil
	}
	if err != nil {
		return err
	}
	counts := map[string]int{}
	rows, err := tx.Query(ctx, `SELECT mode, COUNT(*) FROM lab_submissions WHERE user_id = $1 AND status = 'accepted' GROUP BY mode`, userID)
	if err != nil {
		return err
	}
	var mode string
	var count int
	if _, err := pgx.ForEachRow(rows, []any{&mode, &count}, func() error { counts[mode] = count; return nil }); err != nil {
		return err
	}

	// Ledger rows that were reversed no longer count, so a revoked approval revokes the badge.
	var agreed, corrections, regional int
	if err := tx.QueryRow(ctx, `SELECT
			COUNT(*) FILTER (WHERE l.reason = 'voice_review_confirmed'),
			COUNT(*) FILTER (WHERE l.reason = 'voice_correction_accepted'),
			(SELECT COUNT(*) FROM voice_recordings v WHERE v.user_id = $1 AND v.state = 'stored'
				AND v.lifecycle_state IN `+voiceRegionalBadgeStates+`
				AND (v.prompt_category = 'regional' OR COALESCE(v.speaker_metadata->>'dialectAccent', '')
					NOT IN ('', 'prefer_not_to_say', 'khas_central', 'kathmandu_valley')))
		FROM points_ledger l WHERE l.user_id = $1 AND l.reason IN ('voice_review_confirmed', 'voice_correction_accepted')
		  AND NOT EXISTS (SELECT 1 FROM points_ledger r WHERE r.reverses_id = l.id)`, userID).
		Scan(&agreed, &corrections, &regional); err != nil {
		return err
	}

	var translit badgeRule
	err = tx.QueryRow(ctx, `SELECT reviews_agreed, blind_submissions, roman_variants_added FROM translit_user_metrics
		WHERE user_id = $1`, userID).
		Scan(&translit.TranslitReviewsAgreed, &translit.TranslitBlindSubmissions, &translit.TranslitRomanVariants)
	if err != nil && !errors.Is(err, pgx.ErrNoRows) {
		return err
	}

	rows, err = tx.Query(ctx, `SELECT key, rule FROM badges`)
	if err != nil {
		return err
	}
	rules := map[string]badgeRule{}
	var key string
	var raw []byte
	if _, err := pgx.ForEachRow(rows, []any{&key, &raw}, func() error {
		var rule badgeRule
		if err := json.Unmarshal(raw, &rule); err != nil {
			return err
		}
		rules[key] = rule
		return nil
	}); err != nil {
		return err
	}

	for key, rule := range rules {
		total := 0
		for mode, n := range counts {
			if len(rule.Modes) == 0 || slices.Contains(rule.Modes, mode) {
				total += n
			}
		}
		earned := total >= rule.Accepted && len(counts) >= rule.DistinctModes &&
			time.Since(created) >= time.Duration(rule.AccountAgeDays)*24*time.Hour &&
			agreed >= rule.VoiceReviewsAgreed && corrections >= rule.VoiceCorrectionsAccepted &&
			regional >= rule.VoiceRegionalVerified &&
			translit.TranslitReviewsAgreed >= rule.TranslitReviewsAgreed &&
			translit.TranslitBlindSubmissions >= rule.TranslitBlindSubmissions &&
			translit.TranslitRomanVariants >= rule.TranslitRomanVariants
		query := `UPDATE user_badges SET revoked_at = NOW() WHERE user_id = $1 AND badge_key = $2 AND revoked_at IS NULL`
		if earned {
			query = `INSERT INTO user_badges (user_id, badge_key) VALUES ($1, $2)
				ON CONFLICT (user_id, badge_key) DO UPDATE SET revoked_at = NULL, awarded_at = NOW()
				WHERE user_badges.revoked_at IS NOT NULL`
		}
		if _, err := tx.Exec(ctx, query, userID, key); err != nil {
			return err
		}
	}
	return nil
}

// Streaks returns the run of consecutive days ending today or yesterday, and the longest run.
// days must be sorted ascending.
func Streaks(days []time.Time, today time.Time) (current, longest int) {
	run := 0
	for i, day := range days {
		if i > 0 && day.Sub(days[i-1]) == 24*time.Hour {
			run++
		} else {
			run = 1
		}
		longest = max(longest, run)
	}
	if len(days) > 0 && today.Sub(days[len(days)-1]) <= 24*time.Hour {
		current = run
	}
	return current, longest
}

var milestones = []struct{ days, points int }{{7, 10}, {30, 50}}

// Milestones pays streak and daily-challenge points earned by an accepted submission.
func Milestones(ctx context.Context, tx pgx.Tx, userID, submissionID string) error {
	var day time.Time
	var mode string
	if err := tx.QueryRow(ctx, `SELECT (created_at AT TIME ZONE 'Asia/Kathmandu')::date, mode
		FROM lab_submissions WHERE id = $1`, submissionID).Scan(&day, &mode); err != nil {
		return err
	}

	// Only days with at least one accepted item count towards milestone points.
	rows, err := tx.Query(ctx, `SELECT DISTINCT (created_at AT TIME ZONE 'Asia/Kathmandu')::date AS d
		FROM lab_submissions WHERE user_id = $1 AND status = 'accepted' ORDER BY d`, userID)
	if err != nil {
		return err
	}
	days, err := pgx.CollectRows(rows, pgx.RowTo[time.Time])
	if err != nil {
		return err
	}
	start := 0
	for i := range days {
		if i > 0 && days[i].Sub(days[i-1]) != 24*time.Hour {
			start = i
		}
		for _, m := range milestones {
			if i-start+1 == m.days {
				first := days[start].Format(time.DateOnly)
				if err := insert(ctx, tx, entry{userID: userID, bucket: "verified", delta: m.points, reason: "streak_milestone",
					sourceType: "streak", sourceID: first, key: fmt.Sprintf("streak:%s:%s:%d", userID, first, m.days)}); err != nil {
					return err
				}
			}
		}
	}

	rows, err = tx.Query(ctx, `SELECT c.key, c.points FROM daily_challenges c
		WHERE c.day = $2 AND c.mode = $3 AND c.target <= (
			SELECT COUNT(*) FROM lab_submissions s WHERE s.user_id = $1 AND s.mode = c.mode AND s.status = 'accepted'
			  AND (s.created_at AT TIME ZONE 'Asia/Kathmandu')::date = c.day)`, userID, day, mode)
	if err != nil {
		return err
	}
	type challenge struct {
		Key    string
		Points int
	}
	met, err := pgx.CollectRows(rows, pgx.RowToStructByPos[challenge])
	if err != nil {
		return err
	}
	date := day.Format(time.DateOnly)
	for _, c := range met {
		if err := insert(ctx, tx, entry{userID: userID, bucket: "verified", delta: c.Points, reason: "daily_challenge",
			sourceType: "challenge", sourceID: date + ":" + c.Key, key: fmt.Sprintf("challenge:%s:%s:%s", date, c.Key, userID)}); err != nil {
			return err
		}
	}
	return nil
}
