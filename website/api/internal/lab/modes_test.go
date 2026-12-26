package lab

import (
	"errors"
	"testing"

	"github.com/Rajsitaula/akshar/website/api/internal/httpx"
)

func TestPrepareEveryMode(t *testing.T) {
	good := map[string]string{
		"transliteration":         `{"roman":"Ramro","devanagari":"राम्रो","alternatives":["raamro"]}`,
		"reverse_transliteration": `{"devanagari":"राम्रो","roman":"ramro"}`,
		"translation":             `{"sourceLang":"en","sourceText":"It is raining.","targetText":"पानी पर्दै छ।"}`,
		"word_correction":         `{"observed":"बिद्यालय","corrected":"विद्यालय"}`,
		"best_suggestion":         `{"input":"doko","offered":["डोको","दोको"],"chosen":"डोको"}`,
		"sentence_improvement":    `{"original":"हामीहरु आयौँ।","improved":"हामीहरू आयौँ।","categories":["spelling"]}`,
		"vocabulary_verify":       `{"word":"गुन्द्री","verdict":"valid"}`,
	}
	hashes := map[string]bool{}
	for mode, body := range good {
		p, err := Prepare(mode, []byte(body), nil)
		if err != nil {
			t.Errorf("%s: %v", mode, err)
			continue
		}
		if p.Insert == nil || p.GroupKey == "" || len(p.Hash) != 64 {
			t.Errorf("%s: incomplete %+v", mode, p)
		}
		hashes[p.Hash] = true
	}
	if len(hashes) != len(TextModes) {
		t.Errorf("directions or modes share a content hash: %d distinct", len(hashes))
	}
}

func TestPrepareRejects(t *testing.T) {
	for name, tc := range map[string]struct{ mode, body string }{
		"unknown mode":        {"voice_prompt", `{}`},
		"field of other mode": {"translation", `{"sourceLang":"en","sourceText":"a","targetText":"अ","roman":"x"}`},
		"not an object":       {"transliteration", `[1]`},
		"latin output":        {"transliteration", `{"roman":"a","devanagari":"abc"}`},
		"same word":           {"word_correction", `{"observed":"घर","corrected":"घर"}`},
		"malformed word":      {"word_correction", `{"observed":"घर","corrected":"क्ि"}`},
		"chosen not offered":  {"best_suggestion", `{"input":"a","offered":["अ"],"chosen":"आ"}`},
		"both choices":        {"best_suggestion", `{"input":"a","offered":["अ"],"chosen":"अ","noneFit":true}`},
		"neither choice":      {"best_suggestion", `{"input":"a","offered":["अ"]}`},
		"unchanged sentence":  {"sentence_improvement", `{"original":"घर जान्छु।","improved":"घर  जान्छु।"}`},
		"missing correction":  {"vocabulary_verify", `{"word":"घर","verdict":"misspelling"}`},
		"missing region":      {"vocabulary_verify", `{"word":"घर","verdict":"regional"}`},
		"unknown region":      {"vocabulary_verify", `{"word":"घर","verdict":"regional","region":"mars"}`},
	} {
		if _, err := Prepare(tc.mode, []byte(tc.body), nil); err == nil {
			t.Errorf("%s: accepted", name)
		}
	}
}

func TestTaskFieldsOverrideTheClient(t *testing.T) {
	p, err := Prepare("transliteration", []byte(`{"roman":"something else","devanagari":"घर"}`), map[string]any{"roman": "ghar"})
	if err != nil {
		t.Fatal(err)
	}
	if p.Roman != "ghar" {
		t.Errorf("roman taken from the client: %q", p.Roman)
	}
}

func TestScreen(t *testing.T) {
	var e *httpx.Error
	if err := Screen("घर", "call 9841234567"); !errors.As(err, &e) || e.Status != 422 || e.Code != "pii_detected" {
		t.Fatalf("got %v", err)
	}
	if err := Screen("अअअअअअअअअ"); !errors.As(err, &e) || e.Code != "spam_detected" {
		t.Fatalf("got %v", err)
	}
}
