package lab

import (
	"context"

	"github.com/jackc/pgx/v5"
)

// AgreementThreshold is the number of agreeing reviews that validates a submission.
const AgreementThreshold = 3

// ReportThreshold is the number of open reports that keeps an item out of validated.
const ReportThreshold = 2

// Event appends one line of a submission's history.
func Event(ctx context.Context, tx pgx.Tx, id, actorKind string, actorUserID *string, from *string, to, reason string) error {
	var why *string
	if reason != "" {
		why = &reason
	}
	_, err := tx.Exec(ctx, `INSERT INTO lab_moderation_events (submission_id, actor_kind, actor_user_id, from_status, to_status, reason)
		VALUES ($1, $2, $3, $4, $5, $6)`, id, actorKind, actorUserID, from, to, why)
	return err
}

// Transition changes a submission's status and records it. The database refuses any step that is
// not in the state machine, and a moderator deciding their own work.
func Transition(ctx context.Context, tx pgx.Tx, id, from, to, actorKind string, actorUserID *string, reason string) error {
	if _, err := tx.Exec(ctx, `UPDATE lab_submissions SET status = $2, updated_at = NOW(),
		decided_at = CASE WHEN $2::text IN ('accepted', 'rejected') THEN NOW() ELSE decided_at END
		WHERE id = $1`, id, to); err != nil {
		return err
	}
	return Event(ctx, tx, id, actorKind, actorUserID, &from, to, reason)
}

// Consensus validates a pending submission once enough reviewers agree and nothing disputes it.
// Unlike the legacy queue, agreement never publishes by itself: a moderator accepts.
func Consensus(ctx context.Context, tx pgx.Tx, id string) (string, error) {
	var status, mode string
	var revision int
	if err := tx.QueryRow(ctx, `SELECT status, mode, revision FROM lab_submissions WHERE id = $1 FOR UPDATE`, id).
		Scan(&status, &mode, &revision); err != nil {
		return "", err
	}
	if status != "pending" || mode == "voice_prompt" {
		return status, nil
	}
	var agree, disagree, pii, reports int
	if err := tx.QueryRow(ctx, `SELECT
		(SELECT COUNT(*) FROM lab_reviews WHERE submission_id = $1 AND revision = $2 AND verdict = 'agree'),
		(SELECT COUNT(*) FROM lab_reviews WHERE submission_id = $1 AND revision = $2 AND verdict = 'disagree'),
		(SELECT COUNT(*) FROM lab_reports WHERE submission_id = $1 AND resolved_at IS NULL AND reason = 'pii'),
		(SELECT COUNT(*) FROM lab_reports WHERE submission_id = $1 AND resolved_at IS NULL)`, id, revision).
		Scan(&agree, &disagree, &pii, &reports); err != nil {
		return "", err
	}
	if agree < AgreementThreshold || disagree > 0 || pii > 0 || reports >= ReportThreshold {
		return status, nil
	}
	return "validated", Transition(ctx, tx, id, status, "validated", "community", nil, "community agreement")
}
