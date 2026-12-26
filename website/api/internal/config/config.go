// Package config reads the service's environment. Every variable is optional: a missing one turns
// the feature that needs it off instead of stopping the process.
package config

import (
	"encoding/base64"
	"fmt"
	"net/url"
	"strconv"
	"strings"
)

const defaultOrigin = "http://localhost:3000"

// SMTP holds the outgoing mail account for sign-in messages.
type SMTP struct {
	Host, Port, Username, Password, From string
}

// OAuth holds one provider's client credentials.
type OAuth struct {
	ClientID, ClientSecret string
}

// Config is the whole runtime configuration.
type Config struct {
	Addr         string
	DatabaseURL  string
	PublicOrigin string
	// Dev is true only for a plain-http loopback origin: cookies lose the __Host- prefix,
	// anonymous writes need no Turnstile secret and sign-in mail may be printed to stderr.
	Dev        bool
	AuthSecret []byte

	Google, GitHub   OAuth
	SMTP             SMTP
	TurnstileSiteKey string
	TurnstileSecret  string

	AdminAPIToken      string
	AdminSessionSecret string

	VoiceCollectionFlag bool
	VoiceSignedInOnly   bool
	VoiceDir            string
	VoiceMasterKey      []byte
	VoiceMaxTotalBytes  int64

	// Optional self-hosted Shrota ASR and secondary cross-validation ASR endpoints/commands.
	// Left empty by default so zero audio ever leaves self-hosted infrastructure unconfigured.
	ShrotaModelDir  string
	ShrotaCmd       string
	ShrotaURL       string
	SecondaryASRCmd string
	SecondaryASRURL string

	// Warnings lists settings that were present but unusable.
	Warnings []string
}

// Load builds a Config from a lookup function such as os.Getenv.
func Load(getenv func(string) string) (*Config, error) {
	get := func(name string) string { return strings.TrimSpace(getenv(name)) }
	or := func(value, fallback string) string {
		if value == "" {
			return fallback
		}
		return value
	}

	voiceMode := getenv("AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED")
	c := &Config{
		Addr:         or(get("AKSHAR_API_ADDR"), ":8080"),
		DatabaseURL:  get("DATABASE_URL"),
		PublicOrigin: strings.TrimRight(or(get("AKSHAR_PUBLIC_ORIGIN"), defaultOrigin), "/"),
		Google:       OAuth{get("GOOGLE_OAUTH_CLIENT_ID"), get("GOOGLE_OAUTH_CLIENT_SECRET")},
		GitHub:       OAuth{get("GITHUB_OAUTH_CLIENT_ID"), get("GITHUB_OAUTH_CLIENT_SECRET")},
		SMTP: SMTP{
			Host:     get("AKSHAR_SMTP_HOST"),
			Port:     or(get("AKSHAR_SMTP_PORT"), "587"),
			Username: get("AKSHAR_SMTP_USERNAME"),
			Password: getenv("AKSHAR_SMTP_PASSWORD"),
			From:     get("AKSHAR_SMTP_FROM"),
		},
		TurnstileSiteKey:   get("PUBLIC_TURNSTILE_SITE_KEY"),
		TurnstileSecret:    get("TURNSTILE_SECRET_KEY"),
		AdminAPIToken:      get("ADMIN_API_TOKEN"),
		AdminSessionSecret: get("ADMIN_SESSION_SECRET"),
		// Older releases treat signed-in as disabled. Only true permits guest uploads.
		VoiceCollectionFlag: voiceMode == "true" || voiceMode == "signed-in",
		VoiceSignedInOnly:   voiceMode == "signed-in",
		VoiceDir:            get("AKSHAR_VOICE_DIR"),
		VoiceMaxTotalBytes:  5 << 30,
		ShrotaModelDir:      get("AKSHAR_SHROTA_MODEL_DIR"),
		ShrotaCmd:           get("AKSHAR_SHROTA_CMD"),
		ShrotaURL:           get("AKSHAR_SHROTA_URL"),
		SecondaryASRCmd:     get("AKSHAR_SECONDARY_ASR_CMD"),
		SecondaryASRURL:     get("AKSHAR_SECONDARY_ASR_URL"),
	}

	origin, err := url.Parse(c.PublicOrigin)
	if err != nil || origin.Host == "" || (origin.Scheme != "http" && origin.Scheme != "https") || origin.Path != "" {
		return nil, fmt.Errorf("AKSHAR_PUBLIC_ORIGIN must be an origin such as https://example.org")
	}
	switch origin.Hostname() {
	case "localhost", "127.0.0.1", "::1":
		c.Dev = origin.Scheme == "http"
	}

	if secret := get("AKSHAR_AUTH_SECRET"); secret != "" {
		if len(secret) < 32 {
			c.Warnings = append(c.Warnings, "AKSHAR_AUTH_SECRET is shorter than 32 bytes; accounts and writes are off")
		} else {
			c.AuthSecret = []byte(secret)
		}
	}
	if key := get("AKSHAR_VOICE_MASTER_KEY"); key != "" {
		raw, err := base64.StdEncoding.DecodeString(key)
		if err != nil || len(raw) != 32 {
			c.Warnings = append(c.Warnings, "AKSHAR_VOICE_MASTER_KEY is not 32 bytes of base64; voice collection is off")
		} else {
			c.VoiceMasterKey = raw
		}
	}
	if limit := get("AKSHAR_VOICE_MAX_TOTAL_BYTES"); limit != "" {
		n, err := strconv.ParseInt(limit, 10, 64)
		if err != nil || n <= 0 {
			c.Warnings = append(c.Warnings, "AKSHAR_VOICE_MAX_TOTAL_BYTES is not a positive integer; using 5 GiB")
		} else {
			c.VoiceMaxTotalBytes = n
		}
	}
	return c, nil
}

// AccountsEnabled is false until there is a secret and a database: writes are refused.
func (c *Config) AccountsEnabled() bool { return len(c.AuthSecret) > 0 && c.DatabaseURL != "" }

// GoogleEnabled reports whether Google sign-in is offered.
func (c *Config) GoogleEnabled() bool {
	return c.AccountsEnabled() && c.Google.ClientID != "" && c.Google.ClientSecret != ""
}

// GitHubEnabled reports whether GitHub sign-in is offered.
func (c *Config) GitHubEnabled() bool {
	return c.AccountsEnabled() && c.GitHub.ClientID != "" && c.GitHub.ClientSecret != ""
}

// EmailEnabled reports whether e-mail sign-in is offered.
func (c *Config) EmailEnabled() bool {
	return c.AccountsEnabled() && (c.Dev || (c.SMTP.Host != "" && c.SMTP.From != ""))
}

// AdminConfigured reports whether the site's existing admin session credentials are configured.
func (c *Config) AdminConfigured() bool {
	return c.AdminAPIToken != "" && len(c.AdminSessionSecret) >= 16
}
