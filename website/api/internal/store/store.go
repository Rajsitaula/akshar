// Package store owns the PostgreSQL pool and the few helpers every package shares.
package store

import (
	"context"
	"errors"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"
)

// RequiredMigration is the newest migration this binary needs; readiness fails without it.
const RequiredMigration = "012_roman_nepali_translit_dataset.sql"

// Querier is satisfied by the pool and by a transaction.
type Querier interface {
	Exec(ctx context.Context, sql string, args ...any) (pgconn.CommandTag, error)
	Query(ctx context.Context, sql string, args ...any) (pgx.Rows, error)
	QueryRow(ctx context.Context, sql string, args ...any) pgx.Row
}

// Store wraps the pool.
type Store struct{ *pgxpool.Pool }

// Open configures the pool. Connections are made lazily, so a database outage does not stop
// the process from starting.
func Open(ctx context.Context, url string) (*Store, error) {
	cfg, err := pgxpool.ParseConfig(url)
	if err != nil {
		// The parse error can quote the URL, which holds the password.
		return nil, errors.New("DATABASE_URL is not a valid PostgreSQL connection string")
	}
	cfg.MaxConns = 10
	cfg.MinConns = 1
	cfg.MaxConnLifetime = time.Hour
	cfg.MaxConnIdleTime = 5 * time.Minute
	cfg.ConnConfig.ConnectTimeout = 2 * time.Second
	for name, value := range map[string]string{
		"statement_timeout":                   "5s",
		"lock_timeout":                        "2s",
		"idle_in_transaction_session_timeout": "10s",
		"timezone":                            "UTC",
	} {
		cfg.ConnConfig.RuntimeParams[name] = value
	}
	pool, err := pgxpool.NewWithConfig(ctx, cfg)
	if err != nil {
		return nil, err
	}
	return &Store{Pool: pool}, nil
}

// Tx runs fn in a transaction and commits when it returns nil.
func (s *Store) Tx(ctx context.Context, fn func(tx pgx.Tx) error) error {
	return pgx.BeginFunc(ctx, s.Pool, fn)
}

// Ready reports whether the database answers and has the newest migration this binary needs.
func (s *Store) Ready(ctx context.Context) error {
	var applied bool
	err := s.QueryRow(ctx, `SELECT EXISTS (SELECT 1 FROM schema_migrations WHERE version = $1)`,
		RequiredMigration).Scan(&applied)
	if err != nil {
		return err
	}
	if !applied {
		return errors.New("migration " + RequiredMigration + " is not applied")
	}
	return nil
}

// IsUnique reports a unique-violation, optionally on one named constraint or index.
func IsUnique(err error, constraint string) bool {
	var pg *pgconn.PgError
	return errors.As(err, &pg) && pg.Code == "23505" && (constraint == "" || pg.ConstraintName == constraint)
}

// Audit appends to the append-only audit log. Never put an address or typed text in detail.
func Audit(ctx context.Context, q Querier, actorID *string, actorLabel, action, targetType, targetID string, detail map[string]any) error {
	if detail == nil {
		detail = map[string]any{}
	}
	_, err := q.Exec(ctx, `INSERT INTO audit_log (actor_user_id, actor_label, action, target_type, target_id, detail)
		VALUES ($1, $2, $3, $4, $5, $6)`, actorID, actorLabel, action, targetType, targetID, detail)
	return err
}
