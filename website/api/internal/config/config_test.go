package config

import (
	"encoding/base64"
	"strings"
	"testing"
)

func load(t *testing.T, env map[string]string) *Config {
	t.Helper()
	c, err := Load(func(k string) string { return env[k] })
	if err != nil {
		t.Fatal(err)
	}
	return c
}

func TestEmptyEnvironmentTurnsEverythingOff(t *testing.T) {
	c := load(t, nil)
	if c.AccountsEnabled() || c.GoogleEnabled() || c.GitHubEnabled() || c.EmailEnabled() || c.VoiceCollectionFlag {
		t.Fatalf("a feature is on with no configuration: %+v", c)
	}
}

func TestVoiceFlagNeedsTheExactString(t *testing.T) {
	c := load(t, map[string]string{"AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED": "signed-in"})
	if !c.VoiceCollectionFlag || !c.VoiceSignedInOnly {
		t.Fatal("signed-in mode must require authentication")
	}
	for _, value := range []string{"signed-in ", "TRUE", "1", "yes", " true", "True"} {
		if load(t, map[string]string{"AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED": value}).VoiceCollectionFlag {
			t.Errorf("%q enabled collection", value)
		}
	}
	if !load(t, map[string]string{"AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED": "true"}).VoiceCollectionFlag {
		t.Error("true did not enable collection")
	}
}

func TestKeysMustBeLongEnough(t *testing.T) {
	c := load(t, map[string]string{"AKSHAR_AUTH_SECRET": "short", "AKSHAR_VOICE_MASTER_KEY": "c2hvcnQ="})
	if c.AuthSecret != nil || c.VoiceMasterKey != nil || len(c.Warnings) != 2 {
		t.Fatalf("weak keys accepted: %+v", c.Warnings)
	}
	c = load(t, map[string]string{
		"AKSHAR_AUTH_SECRET":      strings.Repeat("s", 32),
		"AKSHAR_VOICE_MASTER_KEY": base64.StdEncoding.EncodeToString(make([]byte, 32)),
	})
	if len(c.AuthSecret) != 32 || len(c.VoiceMasterKey) != 32 {
		t.Fatal("good keys rejected")
	}
}

func TestDevModeIsLoopbackHTTPOnly(t *testing.T) {
	for origin, dev := range map[string]bool{
		"http://localhost:3000":     true,
		"http://127.0.0.1:8090":     true,
		"https://localhost":         false,
		"https://projectakshar.org": false,
		"http://projectakshar.org":  false,
		"http://localhost.evil.com": false,
		"http://192.168.1.10:3000":  false,
	} {
		if got := load(t, map[string]string{"AKSHAR_PUBLIC_ORIGIN": origin}).Dev; got != dev {
			t.Errorf("%s: dev=%v, want %v", origin, got, dev)
		}
	}
}
