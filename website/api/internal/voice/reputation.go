package voice

import (
	"context"
	"net/http"
	"slices"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

const (
	// Flags after which each further one restricts the account for a while.
	rapidFlagLimit     = 5
	collusionFlagLimit = 2
	autoRestriction    = 2 * time.Hour

	// Within a day: approvals two people exchanged, and identical hurried votes on one speaker.
	mutualApprovalLimit = 5
	identicalVoteLimit  = 8

	// More recent refusals than this, with few verified recordings, are shown to moderators.
	excessiveRejections = 10
)

// checkRestricted refuses a temporarily restricted account.
func checkRestricted(ctx context.Context, q store.Querier, userID string) error {
	var restricted bool
	if err := q.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM voice_user_metrics WHERE user_id = $1 AND restricted_until > NOW())`,
		userID).Scan(&restricted); err != nil {
		return err
	}
	if restricted {
		return httpx.Fail(http.StatusForbidden, "account_restricted",
			"Voice contributions and reviews are paused for your account for a while. Please try again later.")
	}
	return nil
}

func abuseEvent(ctx context.Context, tx pgx.Tx, userID string, peerID *string, kind, severity string, detail map[string]any) error {
	_, err := tx.Exec(ctx, `INSERT INTO voice_abuse_events (user_id, peer_user_id, kind, severity, detail) VALUES ($1, $2, $3, $4, $5)`,
		userID, peerID, kind, severity, detail)
	return err
}

// RecordVoteTelemetry counts a vote that has just been stored and looks for hurried and
// coordinated voting. recordingOwnerID is empty for a guest's recording. It reports whether this
// vote got the reviewer restricted. The durations come from the browser, so they catch careless
// clicking, not someone who forges them; the pair checks do not depend on them alone.
func RecordVoteTelemetry(ctx context.Context, tx pgx.Tx, reviewerID, recordingOwnerID, recordingID string,
	listenMs, reviewMs, minReviewMs int) (bool, error) {
	rapid := reviewMs < minReviewMs
	var peer *string
	collusion := false
	if recordingOwnerID != "" {
		peer = &recordingOwnerID
		var given, received, identical int
		// "Low review duration" is anything under twice the minimum.
		if err := tx.QueryRow(ctx, `WITH recent AS (
				SELECT x.reviewer_user_id AS reviewer, v.user_id AS owner, x.verdict, x.review_duration_ms
				FROM voice_verifications x JOIN voice_recordings v ON v.id = x.recording_id
				WHERE x.created_at > NOW() - INTERVAL '1 day' AND x.invalidated_at IS NULL
				  AND ((x.reviewer_user_id = $1 AND v.user_id = $2) OR (x.reviewer_user_id = $2 AND v.user_id = $1)))
			SELECT COUNT(*) FILTER (WHERE reviewer = $1 AND verdict = 'exact_match'),
				COUNT(*) FILTER (WHERE reviewer = $2 AND verdict = 'exact_match'),
				COALESCE((SELECT MAX(n) FROM (SELECT COUNT(*) AS n FROM recent
					WHERE reviewer = $1 AND verdict <> 'skip' AND review_duration_ms < $3 GROUP BY verdict) s), 0)
			FROM recent`, reviewerID, recordingOwnerID, 2*minReviewMs).Scan(&given, &received, &identical); err != nil {
			return false, err
		}
		collusion = (given > 0 && received > 0 && given+received >= mutualApprovalLimit) || identical >= identicalVoteLimit
		if collusion {
			if err := abuseEvent(ctx, tx, reviewerID, peer, "coordinated_voting", "warning", map[string]any{
				"recordingId": recordingID, "approvalsGiven": given, "approvalsReceived": received, "identicalHurriedVotes": identical,
			}); err != nil {
				return false, err
			}
		}
	}
	if rapid {
		if err := abuseEvent(ctx, tx, reviewerID, peer, "rapid_voting", "warning", map[string]any{
			"recordingId": recordingID, "listenMs": listenMs, "reviewMs": reviewMs, "minReviewMs": minReviewMs,
		}); err != nil {
			return false, err
		}
	}
	var rapidFlags, collusionFlags int
	if err := tx.QueryRow(ctx, `INSERT INTO voice_user_metrics AS m (user_id, votes_total, rapid_vote_flags, collusion_flags)
		VALUES ($1, 1, $2::boolean::int, $3::boolean::int)
		ON CONFLICT (user_id) DO UPDATE SET votes_total = m.votes_total + 1, rapid_vote_flags = m.rapid_vote_flags + $2::boolean::int,
			collusion_flags = m.collusion_flags + $3::boolean::int, updated_at = NOW()
		RETURNING rapid_vote_flags, collusion_flags`, reviewerID, rapid, collusion).Scan(&rapidFlags, &collusionFlags); err != nil {
		return false, err
	}
	var kind string
	switch {
	case collusion && collusionFlags >= collusionFlagLimit:
		kind = "coordinated_voting"
	case rapid && rapidFlags >= rapidFlagLimit:
		kind = "rapid_voting"
	default:
		return false, nil
	}
	if _, err := tx.Exec(ctx, `UPDATE voice_user_metrics SET restriction_reason = $2,
		restricted_until = GREATEST(COALESCE(restricted_until, NOW()), NOW() + make_interval(secs => $3)) WHERE user_id = $1`,
		reviewerID, kind, autoRestriction.Seconds()); err != nil {
		return false, err
	}
	return true, abuseEvent(ctx, tx, reviewerID, peer, kind, "restricted", map[string]any{"hours": autoRestriction.Hours()})
}

// participants are the contributor of a recording and everyone who reviewed it, in a fixed order.
func participants(ctx context.Context, tx pgx.Tx, recordingID string) ([]string, error) {
	rows, err := tx.Query(ctx, `SELECT user_id FROM voice_recordings WHERE id = $1 AND user_id IS NOT NULL
		UNION SELECT reviewer_user_id FROM voice_verifications WHERE recording_id = $1 ORDER BY 1`, recordingID)
	if err != nil {
		return nil, err
	}
	return pgx.CollectRows(rows, pgx.RowTo[string])
}

// UpdateMetricsOnConsensus recomputes the counts and scores of everyone involved in a recording
// whose state has just become finalState. Counting afresh, instead of adding one, keeps them right
// when a decision is reopened and taken again.
//
// Both scores are Bayesian averages on 0.2..2.0 that start at 1.0. Only decisions people took are
// counted, never the recogniser's word error rate; and because reviewers can mistake an accent for
// a mistake, a refusal weighs half as much as a verification.
func UpdateMetricsOnConsensus(ctx context.Context, tx pgx.Tx, recordingID, finalState string) error {
	users, err := participants(ctx, tx, recordingID)
	if err != nil {
		return err
	}
	for _, id := range users {
		if _, err := tx.Exec(ctx, `WITH own AS (
				SELECT COUNT(*) FILTER (WHERE stored_at IS NOT NULL) AS submitted,
					COUNT(*) FILTER (WHERE lifecycle_state IN ('HUMAN_VERIFIED', 'TRAINING_APPROVED', 'EVALUATION_RESERVED')) AS verified,
					COUNT(*) FILTER (WHERE lifecycle_state = 'REJECTED' AND stored_at IS NOT NULL) AS rejected
				FROM voice_recordings WHERE user_id = $1),
			votes AS (
				SELECT COUNT(*) FILTER (WHERE approved = (verdict = 'exact_match')) AS agreed,
					COUNT(*) FILTER (WHERE approved <> (verdict = 'exact_match')) AS disagreed
				FROM (SELECT x.verdict, v.lifecycle_state <> 'REJECTED' AS approved
					FROM voice_verifications x JOIN voice_recordings v ON v.id = x.recording_id AND v.active_transcript_revision = x.transcript_revision
					WHERE x.reviewer_user_id = $1 AND x.invalidated_at IS NULL
					  AND x.verdict IN ('exact_match', 'partial_match', 'mismatch', 'poor_audio')
					  AND v.lifecycle_state IN ('HUMAN_VERIFIED', 'TRAINING_APPROVED', 'EVALUATION_RESERVED', 'REJECTED')) d),
			fixes AS (
				SELECT COUNT(*) AS accepted FROM voice_transcript_revisions t JOIN voice_recordings v
					ON v.id = t.recording_id AND v.active_transcript_revision = t.revision_no
				WHERE t.author_user_id = $1 AND t.source = 'reviewer_proposal'
				  AND v.lifecycle_state IN ('HUMAN_VERIFIED', 'TRAINING_APPROVED', 'EVALUATION_RESERVED')),
			fresh AS (
				SELECT own.*, votes.*, fixes.accepted,
					LEAST(2.0, GREATEST(0.2, 2.0 * (own.verified + 5) / (own.verified + 0.5 * own.rejected + 10)))::real AS reputation,
					LEAST(2.0, GREATEST(0.2, 2.0 * (votes.agreed + 5) / (votes.agreed + votes.disagreed + 10)))::real AS reliability
				FROM own, votes, fixes)
			INSERT INTO voice_user_metrics (user_id, contributor_reputation, reviewer_reliability, recordings_submitted,
				recordings_verified, recordings_rejected, votes_agreed, votes_disagreed, corrections_accepted)
			SELECT $1, reputation, reliability, submitted, verified, rejected, agreed, disagreed, accepted FROM fresh
			ON CONFLICT (user_id) DO UPDATE SET contributor_reputation = EXCLUDED.contributor_reputation,
				reviewer_reliability = EXCLUDED.reviewer_reliability, recordings_submitted = EXCLUDED.recordings_submitted,
				recordings_verified = EXCLUDED.recordings_verified, recordings_rejected = EXCLUDED.recordings_rejected,
				votes_agreed = EXCLUDED.votes_agreed, votes_disagreed = EXCLUDED.votes_disagreed,
				corrections_accepted = EXCLUDED.corrections_accepted, updated_at = NOW()`, id); err != nil {
			return err
		}
	}
	if finalState != stateRejected {
		return nil
	}
	// A pattern for a moderator to look at; it restricts nobody by itself.
	_, err = tx.Exec(ctx, `INSERT INTO voice_abuse_events (user_id, kind, detail)
		SELECT m.user_id, 'excessive_rejections', jsonb_build_object('rejected', m.recordings_rejected, 'verified', m.recordings_verified)
		FROM voice_user_metrics m JOIN voice_recordings v ON v.user_id = m.user_id
		WHERE v.id = $1 AND m.recordings_rejected >= $2 AND m.recordings_rejected > 4 * m.recordings_verified
		  AND NOT EXISTS (SELECT 1 FROM voice_abuse_events e WHERE e.user_id = m.user_id AND e.kind = 'excessive_rejections'
			AND e.created_at > NOW() - INTERVAL '7 days')`, recordingID, excessiveRejections)
	return err
}

// refreshParticipants brings metrics and badges up to date after a recording's outcome changed.
func refreshParticipants(ctx context.Context, tx pgx.Tx, recordingID, finalState string) error {
	if err := UpdateMetricsOnConsensus(ctx, tx, recordingID, finalState); err != nil {
		return err
	}
	users, err := participants(ctx, tx, recordingID)
	if err != nil {
		return err
	}
	for _, id := range users {
		if err := points.Badges(ctx, tx, id); err != nil {
			return err
		}
	}
	return nil
}

// Reevaluation reports what an administrator's review of an account changed.
type Reevaluation struct {
	InvalidatedVotes   int        `json:"invalidatedVotes"`
	ReopenedRecordings int        `json:"reopenedRecordings"`
	RestrictedUntil    *time.Time `json:"restrictedUntil"`
}

// ReevaluateUser restricts an account for restrictHours and, with revokeApprovals, discards its
// votes: every decision they took part in is reversed, points included, and goes to a moderator.
// With neither, it lifts a restriction and closes the open abuse events.
func ReevaluateUser(ctx context.Context, tx pgx.Tx, adminID, targetUserID string, restrictHours int, revokeApprovals bool,
	reason string) (Reevaluation, error) {
	var out Reevaluation
	if err := lockConsensus(ctx, tx); err != nil {
		return out, err
	}
	var exists bool
	if err := tx.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM users WHERE id = $1)`, targetUserID).Scan(&exists); err != nil {
		return out, err
	}
	if !exists {
		return out, httpx.NotFound()
	}
	if _, err := tx.Exec(ctx, `INSERT INTO voice_user_metrics (user_id) VALUES ($1) ON CONFLICT DO NOTHING`, targetUserID); err != nil {
		return out, err
	}
	detail := map[string]any{"by": adminID, "reason": reason, "restrictHours": restrictHours, "revokeApprovals": revokeApprovals}

	if restrictHours > 0 {
		if _, err := tx.Exec(ctx, `UPDATE voice_user_metrics SET restricted_until = NOW() + make_interval(hours => $2),
			restriction_reason = $3, updated_at = NOW() WHERE user_id = $1`, targetUserID, restrictHours, reason); err != nil {
			return out, err
		}
		if err := abuseEvent(ctx, tx, targetUserID, nil, "manual_restriction", "restricted", detail); err != nil {
			return out, err
		}
	} else if !revokeApprovals {
		if _, err := tx.Exec(ctx, `UPDATE voice_user_metrics SET restricted_until = NULL, restriction_reason = NULL,
			rapid_vote_flags = 0, collusion_flags = 0, updated_at = NOW() WHERE user_id = $1`, targetUserID); err != nil {
			return out, err
		}
		if _, err := tx.Exec(ctx, `UPDATE voice_abuse_events SET resolved_at = NOW(), resolved_by = $2
			WHERE user_id = $1 AND resolved_at IS NULL`, targetUserID, adminID); err != nil {
			return out, err
		}
	}

	if revokeApprovals {
		rows, err := tx.Query(ctx, `WITH gone AS (
				UPDATE voice_verifications SET invalidated_at = NOW(), invalidated_by = $2
				WHERE reviewer_user_id = $1 AND invalidated_at IS NULL AND verdict <> 'skip'
				RETURNING recording_id, transcript_revision)
			SELECT g.recording_id, v.state = 'stored' AND v.active_transcript_revision = g.transcript_revision
				AND v.lifecycle_state IN ('HUMAN_VERIFIED', 'TRAINING_APPROVED', 'EVALUATION_RESERVED', 'REJECTED')
			FROM gone g JOIN voice_recordings v ON v.id = g.recording_id`, targetUserID, adminID)
		if err != nil {
			return out, err
		}
		type vote struct {
			RecordingID string
			Decided     bool
		}
		votes, err := pgx.CollectRows(rows, pgx.RowToStructByPos[vote])
		if err != nil {
			return out, err
		}
		out.InvalidatedVotes = len(votes)
		slices.SortFunc(votes, func(a, b vote) int {
			if a.RecordingID < b.RecordingID {
				return -1
			}
			return 1
		})
		for _, v := range votes {
			if !v.Decided {
				continue
			}
			rec, err := lockRecording(ctx, tx, v.RecordingID)
			if err != nil {
				return out, err
			}
			rec.Escalated = true
			// "system" in the submission's own history: an admin may be the contributor here.
			if _, err := applyState(ctx, tx, rec, stateMoreReview, "system", &adminID, "a reviewer's votes were revoked", nil); err != nil {
				return out, err
			}
			out.ReopenedRecordings++
		}
		if err := points.Badges(ctx, tx, targetUserID); err != nil {
			return out, err
		}
	}

	severity := "warning"
	if revokeApprovals {
		severity = "revoked"
	}
	detail["invalidatedVotes"], detail["reopenedRecordings"] = out.InvalidatedVotes, out.ReopenedRecordings
	if err := abuseEvent(ctx, tx, targetUserID, nil, "reevaluation", severity, detail); err != nil {
		return out, err
	}
	if err := tx.QueryRow(ctx, `SELECT restricted_until FROM voice_user_metrics WHERE user_id = $1`, targetUserID).Scan(&out.RestrictedUntil); err != nil {
		return out, err
	}
	return out, store.Audit(ctx, tx, &adminID, "admin", "voice.user.reevaluate", "user", targetUserID, detail)
}
