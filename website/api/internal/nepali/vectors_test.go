package nepali

import (
	"encoding/json"
	"os"
	"slices"
	"testing"
)

type wordVector struct {
	Input            string  `json:"input"`
	Normalized       string  `json:"normalized"`
	EntryError       *string `json:"entryError"`
	JudgedError      *string `json:"judgedError"`
	NearDuplicateKey string  `json:"nearDuplicateKey"`
}

type textVector struct {
	Input          string   `json:"input"`
	NormalizedText string   `json:"normalizedText"`
	PII            []string `json:"pii"`
	Spam           *string  `json:"spam"`
}

func orEmpty(s *string) string {
	if s == nil {
		return ""
	}
	return *s
}

// The same file is run by Vitest (src/lib/server/nepaliVectors.test.ts).
func TestSharedVectors(t *testing.T) {
	raw, err := os.ReadFile("../../../spec/nepali-validation-vectors.json")
	if err != nil {
		t.Fatal(err)
	}
	var vectors struct {
		Words []wordVector `json:"words"`
		Texts []textVector `json:"texts"`
	}
	if err := json.Unmarshal(raw, &vectors); err != nil {
		t.Fatal(err)
	}
	if len(vectors.Words) < 50 || len(vectors.Texts) < 25 {
		t.Fatalf("vector file looks truncated: %d words, %d texts", len(vectors.Words), len(vectors.Texts))
	}
	for _, v := range vectors.Words {
		normalized := Normalize(v.Input)
		if normalized != v.Normalized {
			t.Errorf("Normalize(%+q) = %+q, want %+q", v.Input, normalized, v.Normalized)
		}
		if got, want := CheckEntry(normalized), orEmpty(v.EntryError); got != want {
			t.Errorf("CheckEntry(%+q) = %q, want %q", normalized, got, want)
		}
		if got, want := CheckJudgedText(normalized), orEmpty(v.JudgedError); got != want {
			t.Errorf("CheckJudgedText(%+q) = %q, want %q", normalized, got, want)
		}
		if got := NearDuplicateKey(v.Input); got != v.NearDuplicateKey {
			t.Errorf("NearDuplicateKey(%+q) = %+q, want %+q", v.Input, got, v.NearDuplicateKey)
		}
	}
	for _, v := range vectors.Texts {
		if got := NormalizeText(v.Input); got != v.NormalizedText {
			t.Errorf("NormalizeText(%+q) = %+q, want %+q", v.Input, got, v.NormalizedText)
		}
		if got := DetectPII(v.Input); !slices.Equal(got, v.PII) {
			t.Errorf("DetectPII(%+q) = %v, want %v", v.Input, got, v.PII)
		}
		if got, want := DetectSpam(v.Input), orEmpty(v.Spam); got != want {
			t.Errorf("DetectSpam(%+q) = %q, want %q", v.Input, got, want)
		}
	}
}

func TestGroupKeyIgnoresPunctuation(t *testing.T) {
	if a, b := GroupKey("आज पानी पर्‍यो।"), GroupKey("आज, पानी पर्‍यो!"); a != b || a == "" {
		t.Fatalf("group keys differ: %+q %+q", a, b)
	}
}
