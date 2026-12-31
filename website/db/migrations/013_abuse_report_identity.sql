-- Expand-only migration 013: one abuse report per reporter and entry.
-- Two reports take an entry off the public lists, so one reporter must not be able to send both.

-- Repeated reports from before this rule: the first one stays, and the counter follows.
WITH removed AS (
    DELETE FROM abuse_reports r
    USING abuse_reports earlier
    WHERE earlier.contribution_id = r.contribution_id
      AND earlier.reporter_fingerprint = r.reporter_fingerprint
      AND (earlier.created_at, earlier.id) < (r.created_at, r.id)
    RETURNING r.id, r.contribution_id
), per_entry AS (
    SELECT contribution_id, COUNT(*)::int AS n FROM removed GROUP BY contribution_id
)
UPDATE contributions c
SET report_count = GREATEST(0, c.report_count - p.n)
FROM per_entry p
WHERE c.id = p.contribution_id;

CREATE UNIQUE INDEX IF NOT EXISTS idx_abuse_reports_one_per_reporter
    ON abuse_reports (contribution_id, reporter_fingerprint);
