package voice

import (
	"regexp"
	"strings"
	"unicode"

	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
)

// Thresholds are the upper word-error-rate bounds of the confidence tiers.
type Thresholds struct {
	WERHighMax, WERNormalMax, WERPriorityMax float64
}

// DefaultThresholds are the ones voice_pipeline_config starts with.
func DefaultThresholds() Thresholds {
	return Thresholds{WERHighMax: 0.10, WERNormalMax: 0.30, WERPriorityMax: 0.50}
}

// Confidence tiers order the human review queue. None of them accepts or rejects a recording.
const (
	TierHigh        = "high_confidence"
	TierNormal      = "normal"
	TierPriority    = "priority_review"
	TierSuspicious  = "suspicious"
	TierUnavailable = "asr_unavailable"
)

// TranscriptMetrics compares a hypothesis with a reference after both are normalized.
type TranscriptMetrics struct {
	NormalizedRef string `json:"normalizedRef"`
	NormalizedHyp string `json:"normalizedHyp"`
	// WER and CER can exceed 1 when the hypothesis has many insertions.
	WER           float64 `json:"wer"`
	CER           float64 `json:"cer"`
	Substitutions int     `json:"substitutions"`
	Deletions     int     `json:"deletions"`
	Insertions    int     `json:"insertions"`
	RefWords      int     `json:"refWords"`
	// Completeness is the share of reference words that were matched.
	Completeness   float64 `json:"completeness"`
	ConfidenceTier string  `json:"confidenceTier"`
}

// Case markers and postpositions that Nepali writes joined to a noun or pronoun.
const postposition = `को|का|की|कै|ले|लाई|मा|बाट|देखि|सँग|सँगै|सित|सहित|भन्दा|सम्म|माथि|भित्र|बीच|प्रति|द्वारा|पनि|नै`

// joined are the second halves of polite and obligative verbs that are written both as one word
// and as two: हुनु हुन्छ and हुनुहुन्छ, गर्नु पर्छ and गर्नुपर्छ.
var joined = func() map[string]bool {
	set := map[string]bool{}
	for _, w := range strings.Fields(`हुन्छ हुन्न हुँदैन हुन्थ्यो हुँदा हुने होस् होस होला भयो भएको भएका भएन भए
		पर्छ पर्दछ पर्दैन पर्ने पर्थ्यो पर्यो पर्‍यो परेको परेन पर्ला पर्दा`) {
		set[w] = true
	}
	return set
}()

// variants are accepted or very common spellings of the same word. Differences that change the
// sound or the meaning, श/ष/स among them, are left alone so real errors stay visible.
var variants = []struct {
	re *regexp.Regexp
	to string
}{
	{regexp.MustCompile(`हरु((?:` + postposition + `)*)$`), "हरू$1"},
	{regexp.MustCompile(`^तपा[इई][ंँ]?`), "तपाईं"},
	{regexp.MustCompile(`^भोली`), "भोलि"},
	{regexp.MustCompile(`^नेपालि((?:हरू)?(?:` + postposition + `)*)$`), "नेपाली$1"},
	{regexp.MustCompile(`^(छ|छैन)न$`), "${1}न्"},
	// गर्छन, हुन्छन; not the noun लाञ्छन.
	{regexp.MustCompile(`([^ञ]्छ)न$`), "${1}न्"},
}

func normalizeWord(word string) string {
	for _, v := range variants {
		word = v.re.ReplaceAllString(word, v.to)
	}
	return word
}

// NormalizeNepali is the form in which transcripts are compared: NFC, lower-case Latin, ASCII
// digits, no punctuation, one spelling for accepted variants and single spaces. Joiners stay only
// where they shape a conjunct.
func NormalizeNepali(s string) string {
	s = strings.Map(func(c rune) rune {
		switch {
		case c >= '०' && c <= '९':
			return '0' + c - '०'
		case c == '\'' || c == '’' || c == '‘':
			return -1 // inside a word, as in don't
		case c == '\u200c' || c == '\u200d' || c == '\u200b' || c == '\ufeff' || c == '\u00ad':
			return c // nepali.Normalize decides
		case unicode.IsPunct(c) || unicode.IsSymbol(c) || unicode.IsControl(c):
			return ' '
		}
		return unicode.ToLower(c)
	}, s)
	words := strings.Fields(nepali.Normalize(s))
	out := make([]string, 0, len(words))
	for _, word := range words {
		word = normalizeWord(word)
		if last := len(out) - 1; last >= 0 && joined[word] && strings.HasSuffix(out[last], "नु") {
			out[last] += word
			continue
		}
		out = append(out, word)
	}
	return strings.Join(out, " ")
}

// foldJoiners lets गर्‍यो equal गर्यो: the joiner is a rendering hint that speech cannot carry.
var foldJoiners = strings.NewReplacer("\u200d", "", "\u200c", "")

type edits struct{ matches, substitutions, deletions, insertions int }

func (e edits) total() int { return e.substitutions + e.deletions + e.insertions }

// align finds a minimum edit alignment and counts its operations. Among equally short alignments
// it takes the one with the most matches. It keeps two rows, so memory grows with one input only.
func align[T comparable](ref, hyp []T) edits {
	better := func(a, b edits) bool {
		if a.total() != b.total() {
			return a.total() < b.total()
		}
		return a.matches > b.matches
	}
	row := make([]edits, len(hyp)+1)
	next := make([]edits, len(hyp)+1)
	for j := range row {
		row[j].insertions = j
	}
	for i := range ref {
		next[0] = edits{deletions: i + 1}
		for j := range hyp {
			best := row[j]
			if ref[i] == hyp[j] {
				best.matches++
			} else {
				best.substitutions++
			}
			deletion := row[j+1]
			deletion.deletions++
			if better(deletion, best) {
				best = deletion
			}
			insertion := next[j]
			insertion.insertions++
			if better(insertion, best) {
				best = insertion
			}
			next[j+1] = best
		}
		row, next = next, row
	}
	return row[len(hyp)]
}

func errorRate(e edits, reference int) float64 {
	if reference == 0 {
		if e.insertions == 0 {
			return 0
		}
		return 1
	}
	return float64(e.total()) / float64(reference)
}

// CompareTranscripts scores a hypothesis against a reference. With an empty reference the error
// rates are 0 for an empty hypothesis and 1 otherwise.
func CompareTranscripts(reference, hypothesis string, cfg Thresholds) TranscriptMetrics {
	m := TranscriptMetrics{NormalizedRef: NormalizeNepali(reference), NormalizedHyp: NormalizeNepali(hypothesis)}
	ref, hyp := foldJoiners.Replace(m.NormalizedRef), foldJoiners.Replace(m.NormalizedHyp)

	refWords := strings.Fields(ref)
	words := align(refWords, strings.Fields(hyp))
	m.Substitutions, m.Deletions, m.Insertions = words.substitutions, words.deletions, words.insertions
	m.RefWords = len(refWords)
	m.WER = errorRate(words, m.RefWords)

	refRunes := []rune(ref)
	m.CER = errorRate(align(refRunes, []rune(hyp)), len(refRunes))

	switch {
	case m.RefWords > 0:
		m.Completeness = float64(words.matches) / float64(m.RefWords)
	case m.Insertions == 0:
		m.Completeness = 1
	}
	m.ConfidenceTier = ConfidenceTierForWER(m.WER, cfg)
	return m
}

// ConfidenceTierForWER maps a word error rate to its tier; each bound belongs to the better tier.
func ConfidenceTierForWER(wer float64, cfg Thresholds) string {
	switch {
	case wer <= cfg.WERHighMax:
		return TierHigh
	case wer <= cfg.WERNormalMax:
		return TierNormal
	case wer <= cfg.WERPriorityMax:
		return TierPriority
	}
	return TierSuspicious
}
