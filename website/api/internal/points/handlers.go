package points

import (
	"context"
	"net/http"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/auth"
	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

// Handlers serves the gamification endpoints.
type Handlers struct{ Store *store.Store }

// Badge is one badge a user holds.
type Badge struct {
	Key       string    `json:"key"`
	NameNe    string    `json:"nameNe"`
	NameEn    string    `json:"nameEn"`
	AwardedAt time.Time `json:"awardedAt"`
}

// LedgerRow is one line of a user's history.
type LedgerRow struct {
	ID         string    `json:"id"`
	Bucket     string    `json:"bucket"`
	Delta      int       `json:"delta"`
	Reason     string    `json:"reason"`
	SourceType string    `json:"sourceType"`
	SourceID   string    `json:"sourceId"`
	CreatedAt  time.Time `json:"createdAt"`
}

// Mine answers GET /me/points.
func (h *Handlers) Mine(w http.ResponseWriter, r *http.Request) error {
	offset, limit, err := httpx.Page(r)
	if err != nil {
		return err
	}
	ctx, userID := r.Context(), auth.From(r).UserID

	var pending, verified int64
	if err := h.Store.QueryRow(ctx, `SELECT
		COALESCE(SUM(delta) FILTER (WHERE bucket = 'pending'), 0),
		COALESCE(SUM(delta) FILTER (WHERE bucket = 'verified'), 0)
		FROM points_ledger WHERE user_id = $1`, userID).Scan(&pending, &verified); err != nil {
		return err
	}
	rows, err := h.Store.Query(ctx, `SELECT id, bucket, delta, reason, source_type, source_id, created_at
		FROM points_ledger WHERE user_id = $1 ORDER BY seq DESC LIMIT $2 OFFSET $3`, userID, limit+1, offset)
	if err != nil {
		return err
	}
	ledger, err := pgx.CollectRows(rows, pgx.RowToStructByPos[LedgerRow])
	if err != nil {
		return err
	}
	next := httpx.NextCursor(offset, limit, len(ledger))
	ledger = ledger[:min(limit, len(ledger))]

	rows, err = h.Store.Query(ctx, `SELECT b.key, b.name_ne, b.name_en, u.awarded_at
		FROM user_badges u JOIN badges b ON b.key = u.badge_key
		WHERE u.user_id = $1 AND u.revoked_at IS NULL ORDER BY u.awarded_at`, userID)
	if err != nil {
		return err
	}
	badges, err := pgx.CollectRows(rows, pgx.RowToStructByPos[Badge])
	if err != nil {
		return err
	}
	rows, err = h.Store.Query(ctx, `SELECT day FROM user_activity_days WHERE user_id = $1 ORDER BY day`, userID)
	if err != nil {
		return err
	}
	days, err := pgx.CollectRows(rows, pgx.RowTo[time.Time])
	if err != nil {
		return err
	}
	today, _ := time.Parse(time.DateOnly, Today())
	current, longest := Streaks(days, today)

	return httpx.JSON(w, http.StatusOK, map[string]any{
		"balances": map[string]int64{"pending": pending, "verified": verified},
		"ledger":   ledger, "nextCursor": next, "badges": badges,
		"streak": map[string]int{"current": current, "longest": longest},
	})
}

// Leaderboard lists opted-in pseudonyms only: never an address, an id or pending points.
func (h *Handlers) Leaderboard(w http.ResponseWriter, r *http.Request) error {
	period := r.URL.Query().Get("period")
	if period == "" {
		period = "all"
	}
	if period != "all" && period != "30d" {
		return httpx.Invalid("period must be all or 30d.")
	}
	rows, err := h.Store.Query(r.Context(), `
		SELECT u.leaderboard_name, SUM(l.delta)::BIGINT AS points,
			ARRAY(SELECT badge_key FROM user_badges b WHERE b.user_id = u.id AND b.revoked_at IS NULL ORDER BY badge_key)
		FROM users u JOIN points_ledger l ON l.user_id = u.id AND l.bucket = 'verified'
		WHERE u.leaderboard_opt_in AND u.status = 'active' AND ($1 = 'all' OR l.created_at > NOW() - INTERVAL '30 days')
		GROUP BY u.id HAVING SUM(l.delta) > 0 ORDER BY points DESC, u.leaderboard_name LIMIT 50`, period)
	if err != nil {
		return err
	}
	type line struct {
		Name   string   `json:"name"`
		Points int64    `json:"points"`
		Badges []string `json:"badges"`
	}
	entries, err := pgx.CollectRows(rows, pgx.RowToStructByPos[line])
	if err != nil {
		return err
	}
	w.Header().Set("Cache-Control", "public, max-age=300")
	return httpx.JSON(w, http.StatusOK, map[string]any{"period": period, "entries": entries})
}

var challengePool = []struct {
	key, mode      string
	target, points int
}{
	{"transliterate-five", "transliteration", 5, 10},
	{"translate-three", "translation", 3, 15},
	{"verify-ten", "vocabulary_verify", 10, 5},
	{"correct-five", "word_correction", 5, 10},
	{"choose-ten", "best_suggestion", 10, 5},
	{"improve-three", "sentence_improvement", 3, 15},
	{"romanize-five", "reverse_transliteration", 5, 10},
}

// EnsureChallenges creates the day's three challenges; the choice rotates with the date.
func EnsureChallenges(ctx context.Context, q store.Querier, day string) error {
	date, err := time.Parse(time.DateOnly, day)
	if err != nil {
		return err
	}
	start := int(date.Unix() / 86400)
	for i := 0; i < 3; i++ {
		c := challengePool[(start*3+i)%len(challengePool)]
		if _, err := q.Exec(ctx, `INSERT INTO daily_challenges (day, key, mode, target, points)
			VALUES ($1, $2, $3, $4, $5) ON CONFLICT DO NOTHING`, day, c.key, c.mode, c.target, c.points); err != nil {
			return err
		}
	}
	return nil
}

// DailyChallenges answers GET /daily-challenges, with progress when signed in.
func (h *Handlers) DailyChallenges(w http.ResponseWriter, r *http.Request) error {
	ctx, day := r.Context(), Today()
	if err := EnsureChallenges(ctx, h.Store, day); err != nil {
		return err
	}
	var userID *string
	if p := auth.From(r); p != nil {
		userID = &p.UserID
	}
	rows, err := h.Store.Query(ctx, `SELECT c.key, c.mode, c.target, c.points,
		(SELECT COUNT(*) FROM lab_submissions s WHERE s.user_id = $2 AND s.mode = c.mode
			AND s.status NOT IN ('rejected', 'withdrawn') AND (s.created_at AT TIME ZONE 'Asia/Kathmandu')::date = c.day),
		(SELECT COUNT(*) FROM lab_submissions s WHERE s.user_id = $2 AND s.mode = c.mode
			AND s.status = 'accepted' AND (s.created_at AT TIME ZONE 'Asia/Kathmandu')::date = c.day),
		EXISTS (SELECT 1 FROM points_ledger l WHERE l.user_id = $2 AND l.reason = 'daily_challenge'
			AND l.source_id = c.day::text || ':' || c.key)
		FROM daily_challenges c WHERE c.day = $1 ORDER BY c.key`, day, userID)
	if err != nil {
		return err
	}
	type challenge struct {
		Key       string `json:"key"`
		Mode      string `json:"mode"`
		Target    int    `json:"target"`
		Points    int    `json:"points"`
		Submitted int    `json:"submitted"`
		Accepted  int    `json:"accepted"`
		Completed bool   `json:"completed"`
	}
	challenges, err := pgx.CollectRows(rows, pgx.RowToStructByPos[challenge])
	if err != nil {
		return err
	}
	return httpx.JSON(w, http.StatusOK, map[string]any{"day": day, "timeZone": "Asia/Kathmandu", "challenges": challenges})
}
