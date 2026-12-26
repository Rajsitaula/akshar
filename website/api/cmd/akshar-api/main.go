// Command akshar-api is the /api/v1 service.
//
//	akshar-api serve
//	akshar-api healthcheck
//	akshar-api admin grant-role --email <address> --role admin|moderator
//	akshar-api jobs run
package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"github.com/jackc/pgx/v5"

	"github.com/Rajsitaula/akshar/website/api/internal/config"
	"github.com/Rajsitaula/akshar/website/api/internal/moderate"
	"github.com/Rajsitaula/akshar/website/api/internal/server"
	"github.com/Rajsitaula/akshar/website/api/internal/store"
)

const usage = "usage: akshar-api serve | healthcheck | admin grant-role --email <address> --role admin|moderator | jobs run"

func main() {
	slog.SetDefault(slog.New(slog.NewJSONHandler(os.Stderr, nil)))
	if err := run(os.Args[1:], os.Getenv, os.Stdout); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}

func build(ctx context.Context, getenv func(string) string) (*server.Server, error) {
	cfg, err := config.Load(getenv)
	if err != nil {
		return nil, err
	}
	for _, warning := range cfg.Warnings {
		slog.Warn(warning)
	}
	var db *store.Store
	if cfg.DatabaseURL != "" {
		if db, err = store.Open(ctx, cfg.DatabaseURL); err != nil {
			return nil, err
		}
	}
	return server.New(cfg, db), nil
}

func run(args []string, getenv func(string) string, out io.Writer) error {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	switch {
	case len(args) == 1 && args[0] == "serve":
		return serve(ctx, getenv)
	case len(args) == 1 && args[0] == "healthcheck":
		return healthcheck(getenv)
	case len(args) >= 2 && args[0] == "admin" && args[1] == "grant-role":
		flags := flag.NewFlagSet("grant-role", flag.ContinueOnError)
		email := flags.String("email", "", "address of an account that has signed in")
		role := flags.String("role", "", "admin or moderator")
		if err := flags.Parse(args[2:]); err != nil {
			return err
		}
		return grantRole(ctx, getenv, out, *email, *role)
	case len(args) == 2 && args[0] == "jobs" && args[1] == "run":
		s, err := build(ctx, getenv)
		if err != nil {
			return err
		}
		if s.Store != nil {
			defer s.Store.Close()
		}
		return s.RunJobs(ctx)
	}
	return errors.New(usage)
}

func serve(ctx context.Context, getenv func(string) string) error {
	s, err := build(ctx, getenv)
	if err != nil {
		return err
	}
	if s.Store != nil {
		defer s.Store.Close()
	}
	httpServer := &http.Server{
		Addr:              s.Cfg.Addr,
		Handler:           s.Handler(),
		ReadHeaderTimeout: 5 * time.Second,
		ReadTimeout:       15 * time.Second,
		WriteTimeout:      30 * time.Second,
		IdleTimeout:       60 * time.Second,
		MaxHeaderBytes:    16 << 10,
	}
	go s.Background(ctx)

	failed := make(chan error, 1)
	go func() { failed <- httpServer.ListenAndServe() }()
	slog.Info("akshar-api listening", "addr", s.Cfg.Addr, "accounts", s.Cfg.AccountsEnabled(), "dev", s.Cfg.Dev)

	select {
	case err := <-failed:
		return err
	case <-ctx.Done():
	}
	drain, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	err = httpServer.Shutdown(drain)
	s.Auth.Wait()
	return err
}

// healthcheck asks the local process whether it is up; it does not depend on the database, so a
// database outage does not restart the container.
func healthcheck(getenv func(string) string) error {
	cfg, err := config.Load(getenv)
	if err != nil {
		return err
	}
	_, port, err := net.SplitHostPort(cfg.Addr)
	if err != nil {
		return err
	}
	client := &http.Client{Timeout: 3 * time.Second}
	res, err := client.Get("http://127.0.0.1:" + port + "/healthz")
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return fmt.Errorf("unhealthy: status %d", res.StatusCode)
	}
	return nil
}

// grantRole names the first administrator, after their first sign-in.
func grantRole(ctx context.Context, getenv func(string) string, out io.Writer, email, role string) error {
	email = strings.ToLower(strings.TrimSpace(email))
	if email == "" || (role != "admin" && role != "moderator") {
		return errors.New(usage)
	}
	s, err := build(ctx, getenv)
	if err != nil {
		return err
	}
	if s.Store == nil {
		return errors.New("DATABASE_URL is not set")
	}
	defer s.Store.Close()
	err = s.Store.Tx(ctx, func(tx pgx.Tx) error {
		var id string
		err := tx.QueryRow(ctx, `SELECT id FROM users WHERE lower(primary_email) = $1 AND status = 'active'`, email).Scan(&id)
		if errors.Is(err, pgx.ErrNoRows) {
			return errors.New("no active account has that address; sign in once first")
		}
		if err != nil {
			return err
		}
		rows, err := tx.Query(ctx, `SELECT role FROM user_roles WHERE user_id = $1 AND revoked_at IS NULL`, id)
		if err != nil {
			return err
		}
		roles, err := pgx.CollectRows(rows, pgx.RowTo[string])
		if err != nil {
			return err
		}
		if err := moderate.ApplyRoles(ctx, tx, id, append(roles, role), "cli"); err != nil {
			return err
		}
		return store.Audit(ctx, tx, nil, "cli", "roles.grant", "user", id, map[string]any{"role": role})
	})
	if err != nil {
		return err
	}
	fmt.Fprintf(out, "Granted %s. Existing sessions were ended.\n", role)
	return nil
}
