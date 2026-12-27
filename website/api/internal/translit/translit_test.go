package translit

import (
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"testing"
)

func check(t *testing.T, what string, got, want any) {
	t.Helper()
	if fmt.Sprint(got) != fmt.Sprint(want) {
		t.Errorf("%s = %v, want %v", what, got, want)
	}
}

func TestTextForms(t *testing.T) {
	check(t, "punctuation and joiners", compareKey("म घर जान्छु।"), compareKey("म  घर जान्\u200dछु !"))
	if compareKey("म घर जान्छु") == compareKey("म घर जान्छौ") {
		t.Error("a spelling difference was ignored")
	}
	check(t, "latin case", compareKey("मेरो Laptop"), compareKey("मेरो laptop"))
	check(t, "same", cer("घर", "घर"), 0)
	check(t, "one of four", cer("abcd", "abed"), 0.25)
	check(t, "against nothing", cer("", "x"), 1)

	for _, ok := range []string{"ma ghar janchu", "2 baje aaunchu!", "k cha? 😀"} {
		if _, err := cleanRoman("r", ok); err != nil {
			t.Errorf("%q refused: %v", ok, err)
		}
	}
	for _, bad := range []string{"", "म घर", "??!", strings.Repeat("a", 2001), "a\x00b"} {
		if _, err := cleanRoman("r", bad); err == nil {
			t.Errorf("%q accepted as Roman", bad)
		}
	}
	if _, err := cleanUnicode("u", "only latin"); err == nil {
		t.Error("text without Devanagari accepted")
	}
	got, err := cleanUnicode("u", "  मेरो   laptop बिग्रियो ")
	check(t, "cleaned", fmt.Sprint(got, err), "मेरो laptop बिग्रियो<nil>")
}

func TestRomanVariantAcceptsStringsAndObjects(t *testing.T) {
	var got []romanVariant
	if err := json.Unmarshal([]byte(`["ma ghar", {"roman": "m ghr", "variantType": "vowel_dropped", "isIntentionalTypo": true}]`), &got); err != nil {
		t.Fatal(err)
	}
	check(t, "variants", got, []romanVariant{{Roman: "ma ghar"}, {Roman: "m ghr", VariantType: "vowel_dropped", IsIntentionalTypo: true}})
}

func TestReviewInput(t *testing.T) {
	valid := func(in reviewInput) string {
		if in.RevisionNo == 0 {
			in.RevisionNo = 1
		}
		if err := in.validate(); err != nil {
			return err.Error()
		}
		return "ok:" + in.Verdict
	}
	check(t, "verdict required", strings.HasPrefix(valid(reviewInput{ReviewMode: modeVerify}), "ok"), false)
	check(t, "implied", valid(reviewInput{ReviewMode: modeBlind, ProposedUnicode: "घर"}), "ok:blind_submitted")
	check(t, "blind needs text", strings.HasPrefix(valid(reviewInput{ReviewMode: modeBlind}), "ok"), false)
	check(t, "blind skip", valid(reviewInput{ReviewMode: modeBlind, Verdict: verdictSkip}), "ok:skip")
	check(t, "roman", valid(reviewInput{ReviewMode: modeRoman, ProposedRoman: "ghar"}), "ok:roman_submitted")
	check(t, "roman needs latin", strings.HasPrefix(valid(reviewInput{ReviewMode: modeRoman, ProposedRoman: "घर"}), "ok"), false)
	check(t, "alternatives need a choice", strings.HasPrefix(valid(reviewInput{ReviewMode: modeAlternatives}), "ok"), false)
	check(t, "another needs text", strings.HasPrefix(valid(reviewInput{ReviewMode: modeVerify, Verdict: verdictAnother}), "ok"), false)
	check(t, "targets only in mode D", strings.HasPrefix(valid(reviewInput{ReviewMode: modeVerify, Verdict: verdictCorrect,
		AcceptedTargets: []string{"घर"}}), "ok"), false)
	check(t, "foreign verdict", strings.HasPrefix(valid(reviewInput{ReviewMode: modeBlind, Verdict: verdictCorrect}), "ok"), false)
}

func TestConsensus(t *testing.T) {
	name := map[decision]string{keepWaiting: "wait", settleVerified: "verified", settleMultiple: "multiple",
		settleRejected: "rejected", askMore: "more", askModerator: "moderator"}
	for _, c := range []struct {
		what     string
		tally    tally
		required int
		want     decision
	}{
		{"one agrees", tally{endorse: 1}, 2, keepWaiting},
		{"two agree", tally{endorse: 2}, 2, settleVerified},
		{"never one alone", tally{endorse: 1, trusted: 1}, 1, keepWaiting},
		{"three wanted", tally{endorse: 2}, 3, keepWaiting},
		{"trusted and one more", tally{endorse: 2, trusted: 1}, 3, settleVerified},
		{"first disagreement", tally{endorse: 1, dispute: 1, reject: 1}, 2, askMore},
		{"two to one is not enough", tally{endorse: 2, dispute: 1}, 2, askMore},
		{"three to one", tally{endorse: 3, dispute: 1}, 2, settleVerified},
		{"persistent", tally{endorse: 2, dispute: 2}, 3, askModerator},
		{"two reject", tally{dispute: 2, reject: 2}, 2, settleRejected},
		{"one rejects", tally{dispute: 1, reject: 1}, 2, keepWaiting},
		{"many small errors", tally{dispute: 4}, 2, askModerator},
		{"several forms", tally{endorse: 2, forms: 2}, 2, settleMultiple},
	} {
		check(t, c.what, name[consensus(c.tally, c.required, 3)], name[c.want])
	}
}

func TestStancesAndPromotion(t *testing.T) {
	const primary, other, typed = "म घर जान्छु।", "म घर जान्छौ।", "म घर गएँ"

	// The latest review of a person is the one that counts.
	all := stances(primary, nil, []judged{
		{Reviewer: "a", Verdict: verdictIncorrect},
		{Reviewer: "a", Verdict: verdictCorrect},
		{Reviewer: "b", Mode: modeBlind, Verdict: verdictBlind, Proposed: "म घर जान्छु"},
	})
	check(t, "people", len(all), 2)
	check(t, "agree", count(all, primary), tally{endorse: 2, forms: 1})

	// Two blind reviewers who write the same unoffered text promote it.
	reviews := []judged{
		{Reviewer: "a", Verdict: verdictBlind, Proposed: typed},
		{Reviewer: "b", Verdict: verdictBlind, Proposed: typed + "।"},
	}
	text, author, source := promoted(stances(primary, nil, reviews), reviews, primary, nil)
	check(t, "promoted", []string{text, author, source}, []string{typed + "।", "b", "human_blind"})

	// One of them is not enough, and another accepted form is no dispute.
	text, _, _ = promoted(stances(primary, nil, reviews[:1]), reviews[:1], primary, nil)
	check(t, "one blind", text, "")
	offered := []judged{{Reviewer: "a", Verdict: verdictBlind, Proposed: other}, {Reviewer: "b", Verdict: verdictBlind, Proposed: other}}
	s := stances(primary, []string{other}, offered)
	check(t, "offered form", count(s, primary), tally{})

	// Mode D: two people accept both.
	both := []judged{
		{Reviewer: "a", Verdict: verdictAlternatives, Accepted: []string{primary, other}},
		{Reviewer: "b", Verdict: verdictAlternatives, Accepted: []string{primary, other}},
	}
	check(t, "both forms", count(stances(primary, []string{other}, both), primary), tally{endorse: 2, forms: 2})
	// Two who only accept the other make it the primary.
	only := []judged{
		{Reviewer: "a", Verdict: verdictAlternatives, Accepted: []string{other}},
		{Reviewer: "b", Verdict: verdictAlternatives, Accepted: []string{other}},
	}
	text, _, _ = promoted(stances(primary, []string{other}, only), only, primary, []string{other})
	check(t, "chosen instead", text, other)
}

func TestLineage(t *testing.T) {
	revisions := []revision{{No: 1, Unicode: "क"}, {No: 2, Unicode: "ख"}, {No: 3, Unicode: "ख"}, {No: 4, Unicode: "ख"}}
	check(t, "since the text changed", lineageStart(revisions, 4, "ख"), 2)
	check(t, "first", lineageStart(revisions[:1], 1, "क"), 1)
}

func TestSyntheticStatus(t *testing.T) {
	for _, c := range []struct {
		claimed, method string
		confidence      float64
		want            string
	}{
		{"", "", 0.99, statusRaw},
		{"", "model", 0.99, statusHighConfidence},
		{"", "model", 0.5, statusValidated},
		{statusHighConfidence, "model", 0.5, statusValidated},
		{statusHighConfidence, "", 0.99, statusRaw},
		{statusValidated, "model", 0.99, statusValidated},
		{statusPending, "", 0.1, statusPending},
		{statusVerified, "model", 0.99, statusPending},
		{statusTraining, "model", 0.99, statusPending},
		{statusEvaluation, "", 0.99, statusPending},
		{"made up", "", 0.99, statusPending},
	} {
		check(t, fmt.Sprint(c), syntheticStatus(c.claimed, c.method, c.confidence, 0.85), c.want)
	}
}

func TestPrepareAndGroups(t *testing.T) {
	batch := batchInput{License: "CC0-1.0"}
	cfg := Config{HighConfidenceThreshold: 0.85}
	it := ingestItem{RomanText: " mero  laptop ", UnicodeText: "मेरो laptop", Category: "mixed_nepali_english"}
	check(t, "accepted", prepare(&it, batch, cfg), "")
	check(t, "defaults", []any{it.RomanText, it.Register, it.LengthBucket, it.Difficulty, *it.HasCodeMix, *it.ConfidenceScore,
		it.VerificationStatus, *it.PriorityScore, it.License}, "[mero laptop conversational short medium true 0.5 SYNTHETIC_RAW 2 CC0-1.0]")
	for reason, bad := range map[string]ingestItem{
		"invalid_unicode_text": {RomanText: "a", UnicodeText: "a", Category: "social_media"},
		"invalid_roman_text":   {RomanText: "क", UnicodeText: "क", Category: "social_media"},
		"invalid_category":     {RomanText: "ka", UnicodeText: "क", Category: "other"},
		"invalid_label":        {RomanText: "ka", UnicodeText: "क", Category: "social_media", Register: "loud"},
	} {
		check(t, reason, prepare(&bad, batch, cfg), reason)
	}

	check(t, "near duplicates share a group", groupID("", "म घर जान्छु।"), groupID("", "म घर जान्छु"))
	check(t, "a label is stable", groupID("story-1", "क"), groupID("story-1", "ख"))
	if g := groupID("", "क"); !uuidLike.MatchString(g) {
		t.Error("not a uuid:", g)
	}
	check(t, "a uuid is kept", groupID("AAAAAAAA-0000-4000-8000-000000000001", "क"), "aaaaaaaa-0000-4000-8000-000000000001")
}

func TestConfigBounds(t *testing.T) {
	base := Config{MinAgreeingReviews: 2, DisagreementReviews: 3, HighConfidenceThreshold: 0.85, AuditSampleRate: 0.05,
		MinReviewMs: 1000, MaxVocabSharePct: 5}
	four, one := 4, 1
	if _, err := (configPatch{MinAgreeingReviews: &four}).apply(base); err == nil {
		t.Error("more agreeing than disagreement reviews was accepted")
	}
	if _, err := (configPatch{MinAgreeingReviews: &one}).apply(base); err == nil {
		t.Error("one reviewer alone was accepted")
	}
	got, err := (configPatch{DisagreementReviews: &four, MinAgreeingReviews: &four}).apply(base)
	check(t, "patched", []any{got.MinAgreeingReviews, got.DisagreementReviews, got.MinReviewMs, err}, "[4 4 1000 <nil>]")
}

func TestSplitsAndBuckets(t *testing.T) {
	counts := map[string]int{}
	for n := range 2000 {
		key := fmt.Sprint("sentence ", n)
		split := trainingSplit(key)
		if split != trainingSplit(key) {
			t.Fatal("split is not stable")
		}
		counts[split]++
	}
	if counts[splitEvaluation] != 0 || counts[splitTrain] < 1700 || counts[splitValidation] < 100 {
		t.Error("splits:", counts)
	}

	items := []exportItem{
		{VerificationStatus: statusEvaluation, Split: splitEvaluation, HumanVerified: true},
		{VerificationStatus: statusVerified, Split: splitValidation, HumanVerified: true},
		{VerificationStatus: statusVerified, Split: splitTrain, HumanVerified: true},
		{VerificationStatus: statusCorrected, Split: splitTrain, HumanCorrected: true},
		{VerificationStatus: statusValidated, Split: splitTrain},
		{VerificationStatus: statusPending, Split: splitTrain},
	}
	var got []string
	for _, i := range items {
		got = append(got, classify(&i))
	}
	check(t, "disjoint", got, []string{bucketEvaluation, bucketValidation, bucketHumanVerified, bucketHumanCorrected,
		bucketSyntheticValidated, bucketSyntheticTrain})
	for _, wanted := range buckets {
		for n := range items {
			i := items[n]
			label := inBucket(wanted, &i)
			evaluation := i.VerificationStatus == statusEvaluation
			// Reserved sentences reach only the evaluation and the separated export.
			if label != "" && evaluation != (label == bucketEvaluation) {
				t.Errorf("%s holds item %d as %s", wanted, n, label)
			}
		}
	}
}

func TestExportEncoding(t *testing.T) {
	spans := []any{map[string]any{"b": 1.0, "a": "<x>"}}
	i := exportItem{ID: "1", RomanText: "a\tb", UnicodeText: "क\nख", LanguageSpans: spans, AlternativeUnicodeTargets: []string{},
		AlternativeRomanVariants: []romanVariant{{Roman: "x"}}}
	first, err := canonicalJSON(&i)
	if err != nil {
		t.Fatal(err)
	}
	var back exportItem
	if err := json.Unmarshal(first, &back); err != nil {
		t.Fatal(err)
	}
	second, _ := canonicalJSON(&back)
	check(t, "stable", string(second), string(first))
	rows := strings.Split(strings.TrimSuffix(string(exportTSV([]exportItem{i})), "\n"), "\n")
	check(t, "one row each", len(rows), 2)
	check(t, "columns", len(strings.Split(rows[1], "\t")), len(strings.Split(rows[0], "\t")))
}

func TestShuffleHidesOrderDeterministically(t *testing.T) {
	candidates := []string{"क", "ख", "ग", "घ"}
	first := map[string]bool{}
	for n := range 64 {
		seed := fmt.Sprint(n)
		got := shuffled(slices.Clone(candidates), seed)
		check(t, "same seed", shuffled(slices.Clone(candidates), seed), got)
		sorted := slices.Clone(got)
		slices.Sort(sorted)
		check(t, "same set", sorted, candidates)
		first[got[0]] = true
	}
	check(t, "every position is used", len(first), len(candidates))
}

func TestTargets(t *testing.T) {
	check(t, "deduplicated", targets("क ख", []string{"क  ख", "ग", "ग", ""}), []string{"क ख", "ग"})
}
