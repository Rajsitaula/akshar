package server

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"time"

	"github.com/Rajsitaula/akshar/website/api/internal/account"
	"github.com/Rajsitaula/akshar/website/api/internal/points"
)

// jobInterval is how often serve runs the background jobs.
const jobInterval = 5 * time.Minute

// locked runs fn while holding a named PostgreSQL advisory lock; a held lock means another
// instance is doing the work, so this one skips it.
func (s *Server) locked(ctx context.Context, name string, fn func(context.Context) error) error {
	conn, err := s.Store.Acquire(ctx)
	if err != nil {
		return err
	}
	defer conn.Release()
	var got bool
	if err := conn.QueryRow(ctx, `SELECT pg_try_advisory_lock(hashtext($1))`, "akshar-job-"+name).Scan(&got); err != nil {
		return err
	}
	if !got {
		return nil
	}
	defer func() {
		// Its own context: the lock must be released even when the job ran out of time.
		release, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		defer cancel()
		_, _ = conn.Exec(release, `SELECT pg_advisory_unlock(hashtext($1))`, "akshar-job-"+name)
	}()
	return fn(ctx)
}

// RunJobs runs every background job once and reports the failures together.
func (s *Server) RunJobs(ctx context.Context) error {
	if s.Store == nil {
		return errors.New("DATABASE_URL is not set")
	}
	jobs := []struct {
		name string
		run  func(context.Context) error
	}{
		{"expire", func(ctx context.Context) error {
			// Challenges are kept two days: the daily sign-in mail limit counts them.
			if _, err := s.Store.Exec(ctx, `DELETE FROM auth_challenges WHERE expires_at < NOW() - INTERVAL '2 days'`); err != nil {
				return err
			}
			_, err := s.Store.Exec(ctx, `DELETE FROM sessions WHERE absolute_expires_at < NOW() - INTERVAL '1 day'
				OR idle_expires_at < NOW() - INTERVAL '1 day' OR revoked_at < NOW() - INTERVAL '30 days'`)
			return err
		}},
		{"challenges", func(ctx context.Context) error { return points.EnsureChallenges(ctx, s.Store, points.Today()) }},
		{"voice", s.Voice.Jobs},
		{"deletions", func(ctx context.Context) error { return account.RunDeletions(ctx, s.Store, s.Voice) }},
		// Last, since a slow model may use up the time that is left.
		{"voice-asr", func(ctx context.Context) error { return s.Voice.ASRProcessor().ProcessPending(ctx, 20) }},
	}
	var failed []error
	for _, job := range jobs {
		if err := s.locked(ctx, job.name, job.run); err != nil {
			failed = append(failed, fmt.Errorf("%s: %w", job.name, err))
		}
	}
	return errors.Join(failed...)
}

// Background runs the jobs until ctx ends.
func (s *Server) Background(ctx context.Context) {
	if s.Store == nil {
		return
	}
	go s.Voice.RunASRWorker(ctx)
	ticker := time.NewTicker(jobInterval)
	defer ticker.Stop()
	for {
		run, cancel := context.WithTimeout(ctx, 2*time.Minute)
		if err := s.RunJobs(run); err != nil && ctx.Err() == nil {
			slog.Warn("background job failed", "error", err)
		}
		cancel()
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
		}
	}
}
