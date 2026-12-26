package voice

import (
	"math"
	"math/rand"
	"strings"
	"testing"
)

func TestNormalizeNepali(t *testing.T) {
	for in, want := range map[string]string{
		"  नमस्ते,   संसार!  ":   "नमस्ते संसार",
		"के हो? यो “राम्रो” हो।": "के हो यो राम्रो हो",
		"एक॥ दुई. तीन":           "एक दुई तीन",
		"के-के":                  "के के",
		"वि.सं. २०८३ पुस ११":     "वि सं 2083 पुस 11",
		"Hello WORLD don't":      "hello world dont",
		"साथीहरु":                "साथीहरू",
		"साथीहरुको साथीहरुलाई":   "साथीहरूको साथीहरूलाई",
		"हरु":           "हरू",
		"हुनु हुन्छ":    "हुनुहुन्छ",
		"जानु भयो":      "जानुभयो",
		"गर्नु पर्छ":    "गर्नुपर्छ",
		"थाप्नु पर्ने":  "थाप्नुपर्ने",
		"छन छैनन गर्छन": "छन् छैनन् गर्छन्",
		"लाञ्छन":        "लाञ्छन",
		"तपाई तपाइँ तपाईँ तपाईंको तपाईको": "तपाईं तपाईं तपाईं तपाईंको तपाईंको",
		"भोली भोलीको":                  "भोलि भोलिको",
		"नेपालि नेपालिहरु":             "नेपाली नेपालीहरू",
		"नेपालिका":                     "नेपालीका",
		"शहर सहर षष्ठी":                "शहर सहर षष्ठी", // श, ष and स stay distinct
		"\ufeffनम\u200bस्ते क\u200dमल": "नमस्ते कमल",
		"गर्\u200dयो":                  "गर्\u200dयो",
		"":                             "",
		"।?!":                          "",
		"\u0915\u093c \u0958":          "\u0915\u093c \u0915\u093c", // one encoding of a nukta letter
		"महानगरपालिका न\u0947पालको 5G ५जी": "महानगरपालिका नेपालको 5g 5जी",
	} {
		if got := NormalizeNepali(in); got != want {
			t.Errorf("%q: got %q, want %q", in, got, want)
		}
		if once := NormalizeNepali(in); NormalizeNepali(once) != once {
			t.Errorf("%q is not stable: %q", in, NormalizeNepali(once))
		}
	}
}

func TestCompareTranscripts(t *testing.T) {
	for _, tc := range []struct {
		name, ref, hyp string
		s, d, i, words int
		wer, complete  float64
	}{
		{"same", "म घर जान्छु।", "म घर जान्छु", 0, 0, 0, 3, 0, 1},
		{"spelling", "तपाईंहरू कहिले आउनुहुन्छ?", "तपाईहरु कहिले आउनु हुन्छ", 0, 0, 0, 3, 0, 1},
		{"numerals", "कोठा नम्बर ४५", "कोठा नम्बर 45", 0, 0, 0, 3, 0, 1},
		{"joiner", "उसले काम गर्\u200dयो", "उसले काम गर्यो", 0, 0, 0, 3, 0, 1},
		{"substitution", "म घर जान्छु", "म वन जान्छु", 1, 0, 0, 3, 1. / 3, 2. / 3},
		{"deletion", "म आज घर जान्छु", "म घर जान्छु", 0, 1, 0, 4, .25, .75},
		{"insertion", "म घर जान्छु", "म त घर जान्छु", 0, 0, 1, 3, 1. / 3, 1},
		{"mixed", "क ख ग घ ङ", "क ट ग ङ च", 1, 1, 1, 5, .6, .6},
		{"sibilant", "शहर", "सहर", 1, 0, 0, 1, 1, 0},
		{"nothing heard", "म घर जान्छु", "", 0, 3, 0, 3, 1, 0},
		{"no reference", "", "म घर", 0, 0, 2, 0, 1, 0},
		{"both empty", "।", " ", 0, 0, 0, 0, 0, 1},
		{"long hypothesis", "क", "क ख ग घ", 0, 0, 3, 1, 3, 1},
	} {
		m := CompareTranscripts(tc.ref, tc.hyp, DefaultThresholds())
		if m.Substitutions != tc.s || m.Deletions != tc.d || m.Insertions != tc.i || m.RefWords != tc.words ||
			math.Abs(m.WER-tc.wer) > 1e-9 || math.Abs(m.Completeness-tc.complete) > 1e-9 {
			t.Errorf("%s: %+v", tc.name, m)
		}
		if m.ConfidenceTier != ConfidenceTierForWER(m.WER, DefaultThresholds()) {
			t.Errorf("%s: tier %s for %v", tc.name, m.ConfidenceTier, m.WER)
		}
	}
	// One wrong vowel sign in a nine character word.
	m := CompareTranscripts("महाभारतमा", "महाभारतमि", DefaultThresholds())
	if m.WER != 1 || math.Abs(m.CER-1./9) > 1e-9 {
		t.Errorf("CER %v WER %v", m.CER, m.WER)
	}
}

func TestAlignmentIsConsistent(t *testing.T) {
	r := rand.New(rand.NewSource(1))
	words := strings.Fields("क ख ग घ")
	pick := func() []string {
		out := make([]string, r.Intn(9))
		for i := range out {
			out[i] = words[r.Intn(len(words))]
		}
		return out
	}
	for n := 0; n < 3000; n++ {
		ref, hyp := pick(), pick()
		e := align(ref, hyp)
		if e.matches+e.substitutions+e.deletions != len(ref) || e.matches+e.substitutions+e.insertions != len(hyp) {
			t.Fatalf("%v / %v: %+v", ref, hyp, e)
		}
		if back := align(hyp, ref); back.total() != e.total() {
			t.Fatalf("%v / %v: distance %d one way, %d the other", ref, hyp, e.total(), back.total())
		}
	}
}

func TestConfidenceTiers(t *testing.T) {
	for wer, want := range map[float64]string{
		0: TierHigh, 0.10: TierHigh, 0.1001: TierNormal, 0.30: TierNormal, 0.31: TierPriority,
		0.50: TierPriority, 0.51: TierSuspicious, 1: TierSuspicious, 4: TierSuspicious,
	} {
		if got := ConfidenceTierForWER(wer, DefaultThresholds()); got != want {
			t.Errorf("%v: got %s, want %s", wer, got, want)
		}
	}
	if got := ConfidenceTierForWER(0.4, Thresholds{0.2, 0.45, 0.6}); got != TierNormal {
		t.Errorf("configured thresholds ignored: %s", got)
	}
}
