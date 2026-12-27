package account

import (
	"context"
	"errors"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/lab"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
	"github.com/Rajsitaula/akshar/website/api/internal/voice"
)

// Erase removes a person. The users row stays as a tombstone: accepted CC0 text cannot be taken
// back and the ledger is append-only, but neither is attributable to a name afterwards.
func Erase(ctx context.Context, db *store.Store, recordings *voice.Service, userID string) error {
	if err := recordings.PurgeUser(ctx, userID); err != nil {
		return err
	}
	erased := false
	err := db.Tx(ctx, func(tx pgx.Tx) error {
		// The only way past the append-only triggers, for this transaction only.
		if _, err := tx.Exec(ctx, `SET LOCAL akshar.purge = 'on'`); err != nil {
			return err
		}
		var status string
		var email *string
		err := tx.QueryRow(ctx, `SELECT status, primary_email FROM users WHERE id = $1 FOR UPDATE`, userID).Scan(&status, &email)
		if errors.Is(err, pgx.ErrNoRows) || status == "deleted" {
			return nil
		}
		if err != nil {
			return err
		}

		rows, err := tx.Query(ctx, `SELECT id, status, revision FROM lab_submissions
			WHERE user_id = $1 AND status NOT IN ('accepted', 'withdrawn') FOR UPDATE`, userID)
		if err != nil {
			return err
		}
		type open struct {
			ID, Status string
			Revision   int
		}
		pending, err := pgx.CollectRows(rows, pgx.RowToStructByPos[open])
		if err != nil {
			return err
		}
		for _, s := range pending {
			if err := lab.Transition(ctx, tx, s.ID, s.Status, "withdrawn", "user", &userID, "account deleted"); err != nil {
				return err
			}
			if err := points.Release(ctx, tx, userID, s.ID, s.Revision); err != nil {
				return err
			}
		}
		// Typed text of everything that was never accepted goes.
		for _, table := range []string{"sub_transliteration", "sub_reverse_transliteration", "sub_translation",
			"sub_word_correction", "sub_best_suggestion", "sub_sentence_improvement", "sub_vocabulary_verify", "sub_voice_prompt"} {
			if _, err := tx.Exec(ctx, `DELETE FROM `+table+` WHERE submission_id IN
				(SELECT id FROM lab_submissions WHERE user_id = $1 AND status <> 'accepted')`, userID); err != nil {
				return err
			}
		}
		for _, statement := range []string{
			`UPDATE lab_reviews SET comment = NULL WHERE reviewer_user_id = $1 AND comment IS NOT NULL`,
			`UPDATE voice_verifications SET notes = NULL WHERE reviewer_user_id = $1 AND notes IS NOT NULL`,
			`UPDATE translit_reviews SET notes = NULL WHERE reviewer_user_id = $1 AND notes IS NOT NULL`,
			`DELETE FROM voice_speaker_profiles WHERE user_id = $1`,
			`DELETE FROM translit_user_metrics WHERE user_id = $1`,
			`UPDATE lab_appeals SET statement = NULL WHERE user_id = $1`,
			`UPDATE lab_reports SET details = NULL WHERE reporter_key = 'u:' || $1::uuid::text`,
			`UPDATE lab_submissions SET anon_fingerprint = NULL WHERE user_id = $1`,
			`DELETE FROM auth_identities WHERE user_id = $1`,
			`DELETE FROM sessions WHERE user_id = $1`,
			`DELETE FROM auth_challenges WHERE user_id = $1`,
			`DELETE FROM user_badges WHERE user_id = $1`,
			`DELETE FROM user_activity_days WHERE user_id = $1`,
			`UPDATE user_roles SET revoked_at = NOW() WHERE user_id = $1 AND revoked_at IS NULL`,
		} {
			if _, err := tx.Exec(ctx, statement, userID); err != nil {
				return err
			}
		}
		if email != nil {
			if _, err := tx.Exec(ctx, `DELETE FROM auth_challenges WHERE email = lower($1)`, *email); err != nil {
				return err
			}
		}
		if _, err := tx.Exec(ctx, `UPDATE users SET status = 'deleted', primary_email = NULL, email_verified_at = NULL,
			display_name = NULL, leaderboard_opt_in = FALSE, leaderboard_name = NULL, adult_attested_at = NULL,
			deleted_at = NOW(), updated_at = NOW() WHERE id = $1`, userID); err != nil {
			return err
		}
		if _, err := tx.Exec(ctx, `UPDATE account_deletions SET completed_at = NOW()
			WHERE user_id = $1 AND cancelled_at IS NULL AND completed_at IS NULL`, userID); err != nil {
			return err
		}
		erased = true
		return store.Audit(ctx, tx, nil, "system", "account.deleted", "user", userID, nil)
	})
	if err != nil || !erased {
		return err
	}
	return recordings.Storage.AppendJournal(voice.Deletion{UserID: userID, At: time.Now().UTC()})
}

// RunDeletions erases accounts whose grace has passed, and replays the journal so that a restore
// from an older backup does not bring a deleted person back.
func RunDeletions(ctx context.Context, db *store.Store, recordings *voice.Service) error {
	rows, err := db.Query(ctx, `SELECT user_id FROM account_deletions
		WHERE cancelled_at IS NULL AND completed_at IS NULL AND execute_after <= NOW()`)
	if err != nil {
		return err
	}
	due, err := pgx.CollectRows(rows, pgx.RowTo[string])
	if err != nil {
		return err
	}
	journal, err := recordings.Storage.Journal()
	if err != nil {
		return err
	}
	for _, entry := range journal {
		var live bool
		if err := db.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM users WHERE id::text = $1 AND status <> 'deleted')`,
			entry.UserID).Scan(&live); err != nil {
			return err
		}
		if live {
			due = append(due, entry.UserID)
		}
	}
	for _, id := range due {
		if err := Erase(ctx, db, recordings, id); err != nil {
			return err
		}
	}
	return nil
}
