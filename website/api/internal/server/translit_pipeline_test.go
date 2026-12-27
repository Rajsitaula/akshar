package server_test

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/Rajsitaula/akshar/website/api/internal/nepali"
)

type obj = map[string]any

func tlItem(roman, unicodeText, category string, extra obj) obj {
	item := obj{"romanText": roman, "unicodeText": unicodeText, "category": category}
	for k, v := range extra {
		item[k] = v
	}
	return item
}

func tlIngest(admin *browser, key string, items ...obj) reply {
	admin.app.t.Helper()
	return admin.want(admin.post(v1+"/admin/translit/batches", obj{"batchKey": key, "generationMethod": "test-generator",
		"validationMethod": "test-validator", "items": items}), 201)
}

func (a *app) sid(roman string) string {
	a.t.Helper()
	return a.text(`SELECT id::text FROM translit_sentences WHERE roman_text = $1`, roman)
}

func (a *app) tlStatus(id string) string {
	a.t.Helper()
	return a.text(`SELECT verification_status FROM translit_sentences WHERE id = $1`, id)
}

// tlReview reviews the active revision, unhurried unless the test says otherwise.
func tlReview(b *browser, id, mode string, extra obj) reply {
	b.app.t.Helper()
	body := obj{"reviewMode": mode, "reviewDurationMs": 4000,
		"revisionNo": b.app.count(`SELECT active_revision_no FROM translit_sentences WHERE id = $1`, id)}
	for k, v := range extra {
		body[k] = v
	}
	return b.post(v1+"/translit/"+id+"/review", body)
}

func tlCorrect(b *browser, id string) reply {
	b.app.t.Helper()
	return tlReview(b, id, "verify_pair", obj{"verdict": "completely_correct"})
}

func tlState(b *browser, id, state string, extra obj) reply {
	body := obj{"state": state, "reason": "test decision"}
	for k, v := range extra {
		body[k] = v
	}
	return b.post(v1+"/admin/translit/sentences/"+id+"/state", body)
}

func tlQueue(b *browser, query string) map[string]obj {
	b.app.t.Helper()
	r := b.want(b.get(v1+"/translit/queue?limit=25&"+query), 200)
	out := map[string]obj{}
	for _, raw := range r.list("items") {
		item := raw.(obj)
		out[item["sentenceId"].(string)] = item
	}
	return out
}

func tlPeople(a *app, n int) []*browser {
	out := make([]*browser, n)
	for i := range out {
		out[i] = a.signIn(fmt.Sprintf("t%d@example.org", i))
		a.backdate(out[i].userID)
	}
	return out
}

func TestTranslitModesAndBlindness(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	p := tlPeople(a, 5)
	const category = "festivals_culture"
	tlIngest(admin, "modes",
		tlItem("dashain aayo", "दशैँ आयो।", category, obj{"priorityScore": 5, "confidenceScore": 0.6,
			"correctedGrammarText": "दशैँ आइपुग्यो।", "aksharEngineOutput": "दशै आयो", "aksharDisagrees": true,
			"languageSpans": []obj{{"start": 0, "end": 4, "lang": "ne"}}}),
		tlItem("tihar ramailo huncha", "तिहार रमाइलो हुन्छ।", category, obj{"priorityScore": 4}),
		tlItem("aaja teej ho", "आज तीज हो।", category, obj{"priorityScore": 5, "isAmbiguous": true,
			"alternativeUnicodeTargets": []string{"आज तिज हो।"}}),
	)
	dashain, tihar, teej := a.sid("dashain aayo"), a.sid("tihar ramailo huncha"), a.sid("aaja teej ho")

	// Every mode is given what its task needs and nothing that would bias it.
	common := []string{"category", "difficulty", "hasCodeMix", "isAmbiguous", "register", "revisionNo", "sentenceGroupId", "sentenceId"}
	for mode, extra := range map[string][]string{
		"verify_pair":           {"romanText", "unicodeText", "languageSpans"},
		"blind_convert":         {"romanText"},
		"unicode_to_roman":      {"unicodeText", "languageSpans", "romanVariantCount"},
		"validate_alternatives": {"romanText", "alternativeTargets"},
	} {
		r := p[0].want(p[0].get(v1+"/translit/queue?limit=25&category="+category+"&mode="+mode), 200)
		is(t, mode+" echo", r.str("mode"), mode)
		if len(r.list("items")) == 0 {
			t.Fatal(mode, "queue is empty")
		}
		allowed := append(slices.Clone(common), extra...)
		for _, item := range r.list("items") {
			for _, key := range keys(item) {
				if !slices.Contains(allowed, key) {
					t.Errorf("%s queue gives away %s", mode, key)
				}
			}
		}
		for _, secret := range []string{"confidence", "akshar", "humanReviewCount", "दशै आयो", "आइपुग्यो"} {
			if strings.Contains(string(r.raw), secret) {
				t.Errorf("%s queue contains %q", mode, secret)
			}
		}
		if mode == "blind_convert" {
			for _, secret := range []string{"unicodeText", "alternativeTargets", "correctedGrammarText", "दशैँ", "रमाइलो", "तीज"} {
				if strings.Contains(string(r.raw), secret) {
					t.Errorf("blind queue contains %q", secret)
				}
			}
		}
	}
	d := tlQueue(p[0], "mode=validate_alternatives&category="+category)
	offered := d[teej]["alternativeTargets"].([]any)
	is(t, "both forms", len(offered), 2)
	is(t, "same order again", tlQueue(p[0], "mode=validate_alternatives&category="+category)[teej]["alternativeTargets"], offered)
	if _, ok := d[tihar]; ok {
		t.Error("mode D offers a sentence with one form")
	}

	for _, query := range []string{"mode=other", "mode=verify_pair&limit=26", "mode=verify_pair&category=x", ""} {
		is(t, "bad query "+query, p[0].get(v1+"/translit/queue?"+query).status, 400)
	}
	is(t, "anonymous queue", a.browser().get(v1+"/translit/queue?mode=verify_pair").status, 401)

	// Mode B: the comparison comes only after the answer is stored.
	r := p[0].want(tlReview(p[0], dashain, "blind_convert", obj{"proposedUnicode": "दशैँ  आयो"}), 200)
	is(t, "exact", r.at("comparison", "exactMatch"), false)
	is(t, "normalized", r.at("comparison", "normalizedMatch"), true)
	is(t, "cer", r.num("comparison", "cer"), 0)
	is(t, "reference", r.str("comparison", "referenceUnicode"), "दशैँ आयो।")
	is(t, "one is not enough", r.str("verificationStatus")+fmt.Sprint(r.at("consensusReached")), "PENDING_HUMAN_VERIFICATION"+"false")
	is(t, "matches recorded", a.count(`SELECT COUNT(*) FROM translit_reviews WHERE sentence_id = $1 AND matches_ai`, dashain), 1)
	if _, ok := tlQueue(p[0], "mode=blind_convert&category="+category)[dashain]; ok {
		t.Error("reviewed sentence offered again")
	}
	if _, ok := tlQueue(p[0], "mode=verify_pair&category="+category)[dashain]; !ok {
		t.Error("another mode should still offer it")
	}
	is(t, "duplicate", tlReview(p[0], dashain, "blind_convert", obj{"proposedUnicode": "दशैँ आयो"}).code(), "duplicate")
	p[4].want(tlReview(p[4], teej, "verify_pair", obj{"verdict": "skip"}), 200)
	is(t, "not blind after seeing it", tlReview(p[4], teej, "blind_convert", obj{"proposedUnicode": "आज तीज हो"}).code(), "duplicate")
	r = p[1].want(tlReview(p[1], dashain, "blind_convert", obj{"proposedUnicode": "दशैँ आयो।"}), 200)
	is(t, "verified", r.str("verificationStatus"), "HUMAN_VERIFIED")
	is(t, "consensus", r.at("consensusReached"), true)
	is(t, "blind points", r.num("pointsAwarded"), 5)
	is(t, "first paid too", a.ledger(p[0].userID), "translit_blind_verified:5")
	is(t, "closed", tlReview(p[2], dashain, "verify_pair", obj{"verdict": "completely_correct"}).code(), "state_conflict")

	// A sentence someone already looked at is served first: it needs one more.
	p[0].want(tlCorrect(p[0], tihar), 200)
	first := p[1].want(p[1].get(v1+"/translit/queue?mode=verify_pair&limit=1&category="+category), 200)
	is(t, "second review first", first.str("items", 0, "sentenceId"), tihar)

	// Two blind reviewers who independently write something else replace the text.
	for _, person := range p[2:4] {
		r = person.want(tlReview(person, tihar, "blind_convert", obj{"proposedUnicode": "तिहार रमाईलो हुन्छ।"}), 200)
		is(t, "differs", r.at("comparison", "normalizedMatch"), false)
	}
	is(t, "promoted", r.str("verificationStatus"), "HUMAN_CORRECTED")
	is(t, "revision", a.text(`SELECT source || ' ' || unicode_text FROM translit_revisions WHERE sentence_id = $1 AND revision_no = 2`, tihar),
		"human_blind तिहार रमाईलो हुन्छ।")
	is(t, "original kept", a.text(`SELECT original_unicode_text FROM translit_sentences WHERE id = $1`, tihar), "तिहार रमाइलो हुन्छ।")

	// Neither writer may verify it, and neither is offered it.
	for _, person := range p[2:4] {
		is(t, "self review", tlCorrect(person, tihar).code(), "self_review")
		if _, ok := tlQueue(person, "mode=verify_pair&category="+category)[tihar]; ok {
			t.Error("own text offered for review")
		}
	}
	_, err := a.db.Exec(context.Background(), `INSERT INTO translit_reviews (sentence_id, revision_no, reviewer_user_id, review_mode, verdict)
		SELECT sentence_id, revision_no, author_user_id, 'verify_pair', 'completely_correct' FROM translit_revisions
		WHERE sentence_id = $1 AND revision_no = 2`, tihar)
	if err == nil || !strings.Contains(err.Error(), "self_review_forbidden") {
		t.Error("the database allowed a self review:", err)
	}
	// Reviews of the old text do not count for the new one.
	is(t, "stale", p[1].post(v1+"/translit/"+tihar+"/review", obj{"reviewMode": "verify_pair", "revisionNo": 1,
		"verdict": "completely_correct", "reviewDurationMs": 4000}).code(), "stale_revision")
	p[1].want(tlCorrect(p[1], tihar), 200)
	is(t, "one fresh review", a.tlStatus(tihar), "HUMAN_CORRECTED")
	r = p[4].want(tlCorrect(p[4], tihar), 200)
	is(t, "corrected then verified", r.str("verificationStatus"), "HUMAN_VERIFIED")
	is(t, "review points", r.num("pointsAwarded"), 3)
	for _, person := range p[2:4] {
		is(t, "writer paid", a.ledger(person.userID), "translit_correction_accepted:6")
	}

	// Mode C: ways of typing, which also verified sentences may collect.
	if item := tlQueue(p[0], "mode=unicode_to_roman&category="+category)[dashain]; item == nil || item["romanText"] != nil {
		t.Error("mode C queue:", item)
	}
	r = p[0].want(tlReview(p[0], dashain, "unicode_to_roman", obj{"proposedRoman": "dasain ayo"}), 200)
	is(t, "new variant", r.num("pointsAwarded"), 3)
	is(t, "variant", a.text(`SELECT concat_ws(' ', v->>'roman', v->>'source', v->>'isIntentionalTypo') FROM translit_sentences,
		jsonb_array_elements(alternative_roman_variants) v WHERE id = $1`, dashain), "dasain ayo community_mobile false")
	is(t, "status unchanged", r.str("verificationStatus"), "HUMAN_VERIFIED")
	r = p[1].want(tlReview(p[1], dashain, "unicode_to_roman", obj{"proposedRoman": "Dasain  Ayo"}), 200)
	is(t, "known variant", r.num("pointsAwarded"), 0)
	r = p[2].want(tlReview(p[2], dashain, "unicode_to_roman", obj{"proposedRoman": "completely unrelated words here"}), 200)
	is(t, "unrelated", r.num("pointsAwarded"), 0)
	is(t, "variants", a.count(`SELECT jsonb_array_length(alternative_roman_variants) FROM translit_sentences WHERE id = $1`, dashain), 1)
	is(t, "contributions", a.count(`SELECT COUNT(*) FROM translit_roman_contributions WHERE sentence_id = $1`, dashain), 3)
	is(t, "devanagari refused", tlReview(p[3], dashain, "unicode_to_roman", obj{"proposedRoman": "दशैँ"}).status, 400)

	// Mode D: two people accept both forms.
	both := []string{"आज तीज हो।", "आज तिज हो।"}
	is(t, "not offered", tlReview(p[0], teej, "validate_alternatives", obj{"acceptedTargets": []string{"अर्कै कुरा"}}).status, 400)
	r = p[0].want(tlReview(p[0], teej, "validate_alternatives", obj{"acceptedTargets": both}), 200)
	is(t, "waiting", r.str("verificationStatus"), "PENDING_HUMAN_VERIFICATION")
	r = p[1].want(tlReview(p[1], teej, "validate_alternatives", obj{"acceptedTargets": both}), 200)
	is(t, "multiple", r.str("verificationStatus"), "MULTIPLE_VALID_TARGETS")
	is(t, "settled", r.at("consensusReached"), true)

	// Stats are public and do not call synthetic text verified.
	stats := a.browser().get(v1 + "/translit/stats")
	is(t, "stats", stats.status, 200)
	is(t, "total", stats.num("totalPairs"), a.count(`SELECT COUNT(*) FROM translit_sentences`))
	is(t, "human", stats.num("humanVerified"), 3)
	is(t, "corrected", stats.num("humanCorrected"), 1)
	is(t, "several", stats.num("multipleValidTargets"), 1)
	is(t, "category", stats.num("categories", category, "humanVerified"), 3)
}

func TestTranslitConsensusAndAbuse(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	p := tlPeople(a, 6)
	var items []obj
	texts := map[string]string{
		"agree": "हामी घर जान्छौँ।", "rapid": "पानी पर्न थाल्यो।", "fight": "बजार टाढा छ।", "reject": "किताब टेबलमा छ।",
		"fix": "उनी विद्यालय जान्छन।", "another": "मलाई भोक लाग्यो।", "bad": "आकाश निलो देखिन्छ।", "clean": "फूल फुलेको छ।",
		"trusted": "गाडी छिटो गुड्यो।", "regular": "खोला सफा रहेछ।", "extend": "चिया तातो थियो।",
	}
	for name, text := range texts {
		items = append(items, tlItem(name+" sentence", text, "everyday_conversation", nil))
	}
	tlIngest(admin, "consensus", items...)
	id := func(name string) string { return a.sid(name + " sentence") }

	// Agreement.
	p[0].want(tlCorrect(p[0], id("agree")), 200)
	r := p[1].want(tlCorrect(p[1], id("agree")), 200)
	is(t, "verified", r.str("verificationStatus"), "HUMAN_VERIFIED")
	is(t, "paid", a.ledger(p[0].userID), "translit_review_confirmed:3")
	is(t, "history", a.text(`SELECT string_agg(to_status, ' ' ORDER BY seq) FROM translit_lifecycle_events WHERE sentence_id = $1`, id("agree")),
		"SYNTHETIC_VALIDATED PENDING_HUMAN_VERIFICATION HUMAN_VERIFIED")
	if _, err := a.db.Exec(context.Background(), `DELETE FROM translit_lifecycle_events`); err == nil {
		t.Error("lifecycle events can be deleted")
	}

	// Skips decide nothing; hurried reviews are kept and do not count.
	p[0].want(tlReview(p[0], id("rapid"), "verify_pair", obj{"verdict": "skip"}), 200)
	for _, person := range p[1:3] {
		r = person.want(tlReview(person, id("rapid"), "verify_pair", obj{"verdict": "completely_correct", "reviewDurationMs": 10}), 200)
		is(t, "hurried", r.str("verificationStatus"), "SYNTHETIC_VALIDATED")
	}
	is(t, "rapid flag", a.count(`SELECT rapid_review_flags FROM translit_user_metrics WHERE user_id = $1`, p[1].userID), 1)
	is(t, "invalidated", a.count(`SELECT COUNT(*) FROM translit_reviews WHERE sentence_id = $1 AND invalidation_reason = 'rapid_review'`, id("rapid")), 2)

	// Disagreement raises the bar, then goes to a moderator.
	p[0].want(tlCorrect(p[0], id("fight")), 200)
	r = p[1].want(tlReview(p[1], id("fight"), "verify_pair", obj{"verdict": "incorrect"}), 200)
	is(t, "more wanted", a.count(`SELECT required_reviews FROM translit_sentences WHERE id = $1`, id("fight")), 3)
	p[2].want(tlCorrect(p[2], id("fight")), 200)
	is(t, "not yet", a.tlStatus(id("fight")), "PENDING_HUMAN_VERIFICATION")
	p[3].want(tlReview(p[3], id("fight"), "verify_pair", obj{"verdict": "incorrect"}), 200)
	is(t, "escalated", a.count(`SELECT COUNT(*) FROM translit_sentences WHERE id = $1 AND escalated_to_moderator`, id("fight")), 1)
	is(t, "closed to reviewers", tlCorrect(p[4], id("fight")).code(), "state_conflict")
	if _, ok := tlQueue(p[4], "mode=verify_pair&category=everyday_conversation")[id("fight")]; ok {
		t.Error("escalated sentence still queued")
	}

	// Two rejections without a correction.
	p[0].want(tlReview(p[0], id("reject"), "verify_pair", obj{"verdict": "incorrect"}), 200)
	r = p[1].want(tlReview(p[1], id("reject"), "verify_pair", obj{"verdict": "unnatural_sentence"}), 200)
	is(t, "rejected", r.str("verificationStatus"), "REJECTED")
	is(t, "gone", tlCorrect(p[2], id("reject")).status, 404)

	// A correction is a new revision; the writer is paid when others confirm it.
	fixed := "उनी विद्यालय जान्छन्।"
	r = p[5].want(tlReview(p[5], id("fix"), "verify_pair", obj{"verdict": "minor_error", "proposedUnicode": fixed,
		"correctedGrammar": "उहाँ विद्यालय जानुहुन्छ।", "notes": "halanta"}), 200)
	is(t, "corrected", r.str("verificationStatus"), "HUMAN_CORRECTED")
	is(t, "grammar kept apart", a.text(`SELECT unicode_text || '|' || corrected_grammar_text || '|' || original_unicode_text
		FROM translit_sentences WHERE id = $1`, id("fix")), fixed+"|उहाँ विद्यालय जानुहुन्छ।|"+texts["fix"])
	is(t, "history source", a.text(`SELECT source FROM translit_revisions WHERE sentence_id = $1 AND revision_no = 2`, id("fix")), "human_correction")
	is(t, "own", tlCorrect(p[5], id("fix")).code(), "self_review")
	if _, err := a.db.Exec(context.Background(), `UPDATE translit_revisions SET unicode_text = 'x' WHERE sentence_id = $1`, id("fix")); err == nil {
		t.Error("revisions can be rewritten")
	}
	before := a.count(`SELECT COALESCE(SUM(delta), 0) FROM points_ledger WHERE user_id = $1`, p[0].userID)
	p[0].want(tlCorrect(p[0], id("fix")), 200)
	p[1].want(tlCorrect(p[1], id("fix")), 200)
	is(t, "verified correction", a.tlStatus(id("fix")), "HUMAN_VERIFIED")
	is(t, "writer", a.ledger(p[5].userID), "translit_correction_accepted:6")
	is(t, "reviewer", a.count(`SELECT SUM(delta) FROM points_ledger WHERE user_id = $1`, p[0].userID), before+3)
	is(t, "accepted metric", a.count(`SELECT corrections_accepted FROM translit_user_metrics WHERE user_id = $1`, p[5].userID), 1)

	// Another valid form joins the accepted texts.
	other := "मलाई भोक लागेको छ।"
	p[0].want(tlReview(p[0], id("another"), "verify_pair", obj{"verdict": "another_valid_form", "proposedUnicode": other}), 200)
	is(t, "primary unchanged", a.text(`SELECT unicode_text || '|' || (alternative_unicode_targets->>0) FROM translit_sentences WHERE id = $1`,
		id("another")), texts["another"]+"|"+other)
	is(t, "author of alternative", tlCorrect(p[0], id("another")).code(), "self_review")
	r = p[1].want(tlReview(p[1], id("another"), "verify_pair", obj{"verdict": "another_valid_form", "proposedUnicode": other}), 200)
	is(t, "several", r.str("verificationStatus"), "MULTIPLE_VALID_TARGETS")

	// Personal information and abuse are not stored.
	for _, extra := range []obj{
		{"verdict": "minor_error", "proposedUnicode": "मलाई 9841234567 मा फोन गर।"},
		{"verdict": "minor_error", "proposedUnicode": "तँ मुजी होस्।"},
		{"verdict": "incorrect", "notes": "you muji"},
	} {
		is(t, "refused", tlReview(p[0], id("clean"), "verify_pair", extra).code(), "content_flagged")
	}
	is(t, "abusive roman", tlReview(p[0], id("clean"), "unicode_to_roman", obj{"proposedRoman": "muji phool"}).code(), "content_flagged")
	is(t, "nothing stored", a.count(`SELECT COUNT(*) FROM translit_reviews WHERE sentence_id = $1`, id("clean")), 0)

	// A report hides the sentence at once.
	r = p[0].want(tlReview(p[0], id("bad"), "blind_convert", obj{"verdict": "inappropriate"}), 200)
	is(t, "quarantined", r.str("verificationStatus"), "QUARANTINED")
	is(t, "flagged", a.count(`SELECT COUNT(*) FROM translit_sentences WHERE id = $1 AND moderation_flagged AND escalated_to_moderator`, id("bad")), 1)
	is(t, "hidden", tlCorrect(p[1], id("bad")).status, 404)
	if _, ok := tlQueue(p[1], "mode=verify_pair&category=everyday_conversation")[id("bad")]; ok {
		t.Error("quarantined sentence queued")
	}
	// Also a settled sentence can be reported.
	p[2].want(tlReview(p[2], id("agree"), "unicode_to_roman", obj{"verdict": "inappropriate"}), 200)
	is(t, "settled reported", a.tlStatus(id("agree")), "QUARANTINED")

	// With a higher bar, a trusted reviewer and one other still suffice.
	admin.want(admin.call("PATCH", v1+"/admin/translit/config", obj{"minAgreeingReviews": 3}), 200)
	admin.want(admin.call("PUT", v1+"/admin/translit/reviewers/"+p[4].userID, obj{"trusted": true}), 200)
	p[4].want(tlCorrect(p[4], id("trusted")), 200)
	is(t, "trusted alone", a.tlStatus(id("trusted")), "PENDING_HUMAN_VERIFICATION")
	p[3].want(tlCorrect(p[3], id("trusted")), 200)
	is(t, "trusted and one", a.tlStatus(id("trusted")), "HUMAN_VERIFIED")
	p[2].want(tlCorrect(p[2], id("regular")), 200)
	p[3].want(tlCorrect(p[3], id("regular")), 200)
	is(t, "two regulars", a.tlStatus(id("regular")), "PENDING_HUMAN_VERIFICATION")
	p[5].want(tlCorrect(p[5], id("regular")), 200)
	is(t, "three regulars", a.tlStatus(id("regular")), "HUMAN_VERIFIED")
	is(t, "unknown reviewer", admin.call("PUT", v1+"/admin/translit/reviewers/"+zeroID, obj{"trusted": true}).status, 404)

	// Badges follow the records.
	a.exec(`UPDATE translit_user_metrics SET reviews_agreed = 19, blind_submissions = 10 WHERE user_id = $1`, p[3].userID)
	admin.want(admin.call("PATCH", v1+"/admin/translit/config", obj{"minAgreeingReviews": 2}), 200)
	p[3].want(tlCorrect(p[3], id("extend")), 200)
	p[2].want(tlCorrect(p[2], id("extend")), 200)
	is(t, "badges", a.text(`SELECT string_agg(b.key, ' ' ORDER BY b.key) FROM user_badges u JOIN badges b ON b.key = u.badge_key
		WHERE u.user_id = $1 AND b.key IN ('roman_verifier', 'blind_transliterator', 'roman_collector')`, p[3].userID),
		"blind_transliterator roman_verifier")

	// Reviews of one sentence arriving together settle it once.
	tlIngest(admin, "race", tlItem("race sentence", "सबै सँगै आए।", "everyday_conversation", nil))
	var wg sync.WaitGroup
	for _, person := range p {
		wg.Add(1)
		go func() {
			defer wg.Done()
			tlCorrect(person, id("race"))
		}()
	}
	wg.Wait()
	is(t, "settled once", a.count(`SELECT COUNT(*) FROM translit_lifecycle_events WHERE sentence_id = $1 AND to_status = 'HUMAN_VERIFIED'`, id("race")), 1)
	is(t, "two counted", a.count(`SELECT COUNT(*) FROM points_ledger WHERE source_id::text = $1`, id("race")), 2)
}

func TestTranslitAdministration(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	mod := a.staff("mod@example.org", "moderator")
	p := tlPeople(a, 4)
	baseline := admin.want(admin.get(v1+"/admin/translit/analytics"), 200)

	a.exec(`INSERT INTO eval_exclusions (group_key, reason) VALUES ($1, 'benchmark')`, nepali.GroupKey("यो जाँचको वाक्य हो।"))
	items := []obj{
		tlItem("claimed verified", "यो मानिसले जाँचेको होइन।", "education_exams", obj{"verificationStatus": "HUMAN_VERIFIED", "confidenceScore": 0.99}),
		tlItem("confident one", "आज मौसम राम्रो छ।", "education_exams", obj{"confidenceScore": 0.9, "aksharDisagrees": true,
			"vocabularyCoverage": []string{"testword-one", "testword-two"}, "isAuditSample": true, "unknownField": 1}),
		tlItem("confident one", "आज मौसम राम्रो छ।", "education_exams", nil),
		tlItem("held out", "यो  जाँचको वाक्य हो", "education_exams", nil),
		tlItem("bad category", "यो ठिक छैन।", "nowhere", nil),
		tlItem("private", "मलाई 9841234567 मा फोन गर।", "education_exams", nil),
		tlItem("milder", "त्यो खाते कहाँ गयो?", "education_exams", nil),
		{"romanText": 5},
	}
	r := tlIngest(admin, "admin-batch", items...)
	is(t, "counts", []int{r.num("inserted"), r.num("duplicates"), r.num("excluded"), r.num("rejected")}, []int{3, 1, 1, 3})
	is(t, "batch row", []int{r.num("batch", "rowCount"), r.num("batch", "duplicateCount"), r.num("batch", "rejectedCount")}, []int{3, 1, 3})
	claimed, confident, milder := a.sid("claimed verified"), a.sid("confident one"), a.sid("milder")
	is(t, "never verified by a batch", a.tlStatus(claimed), "PENDING_HUMAN_VERIFICATION")
	is(t, "high confidence", a.tlStatus(confident), "SYNTHETIC_HIGH_CONFIDENCE")
	is(t, "flagged word", a.count(`SELECT COUNT(*) FROM translit_sentences WHERE id = $1 AND moderation_flagged`, milder), 1)
	is(t, "revision and event", a.count(`SELECT (SELECT COUNT(*) FROM translit_revisions WHERE sentence_id = $1) +
		(SELECT COUNT(*) FROM translit_lifecycle_events WHERE sentence_id = $1)`, confident), 2)
	r = tlIngest(admin, "admin-batch", items[:2]...)
	is(t, "again", []int{r.num("inserted"), r.num("duplicates"), r.num("batch", "rowCount"), r.num("batch", "duplicateCount")}, []int{0, 2, 3, 3})
	is(t, "one batch", a.count(`SELECT COUNT(*) FROM translit_dataset_batches WHERE batch_key = 'admin-batch'`), 1)
	for _, bad := range []obj{{"batchKey": "a b", "generationMethod": "x", "items": items[:1]}, {"batchKey": "a", "items": items[:1]},
		{"batchKey": "a", "generationMethod": "x", "items": []obj{}}, {"batchKey": "a", "generationMethod": "x", "items": items[:1], "typo": 1}} {
		is(t, "bad batch", admin.post(v1+"/admin/translit/batches", bad).status, 400)
	}
	is(t, "moderator cannot ingest", mod.post(v1+"/admin/translit/batches", obj{}).status, 403)

	// Moderator decisions.
	is(t, "flag first", tlState(mod, milder, "TRAINING_APPROVED", obj{"override": true}).code(), "moderation_flagged")
	mod.want(tlState(mod, milder, "PENDING_HUMAN_VERIFICATION", obj{"clearModeration": true}), 200)
	is(t, "no reviews", tlState(mod, claimed, "HUMAN_VERIFIED", nil).code(), "not_human_verified")
	is(t, "override cannot verify", tlState(mod, claimed, "HUMAN_VERIFIED", obj{"override": true}).code(), "not_human_verified")
	is(t, "unverified", tlState(mod, claimed, "TRAINING_APPROVED", nil).code(), "not_human_verified")
	is(t, "override needs a reason", tlState(mod, claimed, "TRAINING_APPROVED", obj{"override": true, "reason": "x"}).status, 400)
	is(t, "not settable", tlState(mod, claimed, "SYNTHETIC_RAW", nil).status, 400)
	p[0].want(tlCorrect(p[0], claimed), 200)
	r = mod.want(tlState(mod, claimed, "HUMAN_VERIFIED", nil), 200)
	is(t, "moderator confirms", r.str("sentence", "verificationStatus"), "HUMAN_VERIFIED")
	is(t, "reviewer paid", a.ledger(p[0].userID), "translit_review_confirmed:3")
	r = mod.want(tlState(mod, claimed, "TRAINING_APPROVED", nil), 200)
	is(t, "approved", r.str("sentence", "verificationStatus"), "TRAINING_APPROVED")
	is(t, "still verified", a.count(`SELECT COUNT(*) FROM translit_sentences WHERE id = $1 AND verified_at IS NOT NULL AND approved_at IS NOT NULL`, claimed), 1)

	// Reopening discards the reviews that led to the decision.
	mod.want(tlState(mod, claimed, "PENDING_HUMAN_VERIFICATION", nil), 200)
	p[1].want(tlCorrect(p[1], claimed), 200)
	is(t, "starts again", a.tlStatus(claimed), "PENDING_HUMAN_VERIFICATION")

	// Editing appends a revision and asks for independent verification of the new text.
	edited := "आज मौसम निकै राम्रो छ।"
	r = mod.want(mod.call("PATCH", v1+"/admin/translit/sentences/"+confident+"/edit", obj{"unicodeText": edited,
		"alternativeUnicodeTargets": []string{"आज मौसम धेरै राम्रो छ।"}, "correctedGrammarText": nil, "notes": "clearer"}), 200)
	is(t, "revision", []any{r.num("revision", "revisionNo"), r.str("revision", "source"), r.str("revision", "unicodeText")},
		[]any{2, "moderator", edited})
	is(t, "edited status", r.str("sentence", "verificationStatus"), "HUMAN_CORRECTED")
	is(t, "original", r.str("sentence", "originalUnicodeText"), "आज मौसम राम्रो छ।")
	p[1].want(tlCorrect(p[1], confident), 200)
	is(t, "own edit", tlState(mod, confident, "HUMAN_VERIFIED", nil).code(), "self_moderation")
	is(t, "edit needs devanagari", mod.call("PATCH", v1+"/admin/translit/sentences/"+confident+"/edit", obj{"unicodeText": "latin"}).status, 400)

	// Listing and detail.
	list := mod.want(mod.get(v1+"/admin/translit/sentences?category=education_exams&q=confident"), 200)
	is(t, "found", []any{len(list.list("items")), list.str("items", 0, "id"), list.at("nextCursor")}, []any{1, confident, nil})
	list = mod.want(mod.get(v1+"/admin/translit/sentences?limit=2&aksharDisagrees=false&flagged=false"), 200)
	is(t, "page", len(list.list("items")), 2)
	if list.at("nextCursor") == nil {
		t.Error("no next page")
	}
	is(t, "bad filter", mod.get(v1+"/admin/translit/sentences?status=x").status, 400)
	is(t, "bad bool", mod.get(v1+"/admin/translit/sentences?codeMix=yes").status, 400)
	p[2].want(tlReview(p[2], confident, "unicode_to_roman", obj{"proposedRoman": "aja mausam ramro cha"}), 200)
	d := mod.want(mod.get(v1+"/admin/translit/sentences/"+confident), 200)
	is(t, "history", []int{len(d.list("revisions")), len(d.list("reviews")), len(d.list("romanContributions"))}, []int{2, 2, 1})
	is(t, "provenance", []any{d.str("sentence", "generationMethod"), d.str("sentence", "validationMethod"), d.str("sentence", "license"),
		d.at("sentence", "aksharDisagrees")}, []any{"test-generator", "test-validator", "CC0-1.0", true})
	// Ingest and the edit; the review after it changed no state.
	is(t, "events", []any{len(d.list("lifecycleEvents")), d.str("lifecycleEvents", 0, "actorKind"), d.str("lifecycleEvents", 1, "toStatus")},
		[]any{2, "admin", "HUMAN_CORRECTED"})
	is(t, "missing", mod.get(v1+"/admin/translit/sentences/"+zeroID).status, 404)

	// Configuration.
	r = admin.want(admin.get(v1+"/admin/translit/config"), 200)
	is(t, "defaults", []any{r.num("config", "minAgreeingReviews"), r.at("config", "highConfidenceThreshold")}, []any{2, 0.85})
	admin.want(admin.call("PATCH", v1+"/admin/translit/config", obj{"minReviewMs": 2000, "auditSampleRate": 0.1}), 200)
	is(t, "saved", admin.get(v1+"/admin/translit/config").num("config", "minReviewMs"), 2000)
	is(t, "out of range", admin.call("PATCH", v1+"/admin/translit/config", obj{"minAgreeingReviews": 1}).status, 400)
	is(t, "moderator config", mod.get(v1+"/admin/translit/config").status, 403)

	// Analytics: a rapid reviewer, a rejection, a quarantine and several forms.
	p[3].want(tlReview(p[3], claimed, "verify_pair", obj{"verdict": "completely_correct", "reviewDurationMs": 5}), 200)
	mod.want(tlState(mod, milder, "REJECTED", nil), 200)
	after := mod.want(mod.get(v1+"/admin/translit/analytics"), 200)
	for _, key := range []string{"totalPairs", "uniqueRoman", "uniqueUnicode", "byStatus", "autoValidated", "humanVerified",
		"humanCorrected", "multipleValidTargets", "rejected", "quarantined", "vocabCoverageCount", "romanizationDiversityAvg",
		"humanVerificationAccuracy", "reviewerAgreementRate", "generationErrorRate", "aksharDisagreementRate", "auditSampleErrorRate",
		"dailyGrowth", "categoryDistribution", "flaggedUsers"} {
		if after.at(key) == nil {
			t.Error("analytics lacks", key)
		}
	}
	delta := func(key string) int { return after.num(key) - baseline.num(key) }
	is(t, "pairs", []int{delta("totalPairs"), delta("uniqueRoman"), delta("uniqueUnicode")}, []int{3, 3, 3})
	is(t, "rejected", delta("rejected"), 1)
	is(t, "corrected", delta("humanCorrected"), 1)
	is(t, "vocabulary", delta("vocabCoverageCount"), 2)
	is(t, "counts match", []int{after.num("humanVerified"), after.num("quarantined"), after.num("multipleValidTargets")},
		[]int{a.count(`SELECT COUNT(*) FROM translit_sentences WHERE verified_at IS NOT NULL`), 0, 0})
	is(t, "status sum", func() (n int) {
		for _, v := range after.at("byStatus").(obj) {
			n += int(v.(float64))
		}
		return
	}(), after.num("totalPairs"))
	is(t, "categories", len(after.at("categoryDistribution").(obj)), 23)
	is(t, "days", len(after.list("dailyGrowth")), 30)
	zone, err := time.LoadLocation("Asia/Kathmandu")
	if err != nil {
		zone = time.FixedZone("NPT", 5*3600+45*60)
	}
	is(t, "today", after.str("dailyGrowth", 29, "date"), time.Now().In(zone).Format("2006-01-02"))
	is(t, "added today", after.num("dailyGrowth", 29, "added"), after.num("totalPairs"))
	is(t, "flagged user", []any{len(after.list("flaggedUsers")), after.str("flaggedUsers", 0, "userId"),
		after.num("flaggedUsers", 0, "rapidReviewFlags")}, []any{1, p[3].userID, 1})
	rate := func(key string) float64 { v, _ := after.at(key).(float64); return v }
	for _, key := range []string{"humanVerificationAccuracy", "reviewerAgreementRate", "generationErrorRate",
		"aksharDisagreementRate", "auditSampleErrorRate"} {
		if rate(key) < 0 || rate(key) > 1 {
			t.Error(key, "out of range:", rate(key))
		}
	}
	// Two decided sentences were wrong (one rewritten, one rejected) and none survived unchanged.
	is(t, "accuracy", rate("humanVerificationAccuracy"), 0)
	is(t, "errors", rate("generationErrorRate") > 0.5, true)
	is(t, "audit errors", rate("auditSampleErrorRate") > 0, true)
	is(t, "agreement", rate("reviewerAgreementRate"), 1)
	if rate("romanizationDiversityAvg") < 1 || rate("aksharDisagreementRate") == 0 {
		t.Error("diversity or disagreement:", string(after.raw))
	}
	is(t, "audited", a.count(`SELECT COUNT(*) FROM audit_log WHERE action LIKE 'translit.%'`) > 5, true)
}

func TestTranslitSplitsAndExports(t *testing.T) {
	t.Parallel()
	a := newApp(t)
	admin := a.staff("admin@example.org", "admin")
	p := tlPeople(a, 3)
	var items []obj
	for n := range 60 {
		for m := range 2 {
			items = append(items, tlItem(fmt.Sprintf("group %d item %d", n, m), fmt.Sprintf("समूह %d वाक्य %d हो।", n, m), "social_media",
				obj{"sentenceGroupId": fmt.Sprintf("story-%d", n)}))
		}
	}
	items = append(items,
		tlItem("same text again", "समूह 1 वाक्य 0 हो।", "social_media", obj{"sentenceGroupId": "elsewhere"}),
		tlItem("near duplicate", "समूह 0 वाक्य 0 हो", "social_media", obj{"sentenceGroupId": "near"}),
	)
	tlIngest(admin, "splits", items...)
	name := func(n, m int) string { return a.sid(fmt.Sprintf("group %d item %d", n, m)) }
	group := func(id string) string {
		return a.text(`SELECT sentence_group_id::text FROM translit_sentences WHERE id = $1`, id)
	}
	is(t, "equal text, one group", group(a.sid("same text again")), group(name(1, 0)))

	reserved, sibling, near := name(0, 0), name(0, 1), a.sid("near duplicate")
	admin.want(tlState(admin, reserved, "EVALUATION_RESERVED", obj{"override": true}), 200)
	is(t, "sibling cannot train", tlState(admin, sibling, "TRAINING_APPROVED", obj{"override": true}).code(), "split_conflict")
	is(t, "near text shares no group", group(near) != group(reserved), true)

	verified, corrected, reported, rejected, held := name(2, 0), name(3, 0), name(4, 0), name(5, 0), name(6, 0)
	p[0].want(tlCorrect(p[0], verified), 200)
	p[1].want(tlCorrect(p[1], verified), 200)
	p[2].want(tlReview(p[2], corrected, "verify_pair", obj{"verdict": "incorrect", "proposedUnicode": "समूह तीन को पहिलो वाक्य हो।"}), 200)
	p[0].want(tlCorrect(p[0], corrected), 200)
	p[1].want(tlCorrect(p[1], corrected), 200)
	p[0].want(tlReview(p[0], reported, "verify_pair", obj{"verdict": "inappropriate"}), 200)
	p[0].want(tlReview(p[0], rejected, "verify_pair", obj{"verdict": "incorrect"}), 200)
	p[1].want(tlReview(p[1], rejected, "verify_pair", obj{"verdict": "incorrect"}), 200)
	a.exec(`INSERT INTO eval_exclusions (group_key, reason) VALUES ($1, 'benchmark')`, nepali.GroupKey("समूह 6 वाक्य 0 हो।"))

	type row struct {
		ID, SentenceGroupID, Split, Bucket, VerificationStatus string
		HumanVerified                                          bool
	}
	lines := func(raw []byte) []row {
		var out []row
		for _, line := range strings.Split(strings.TrimSuffix(string(raw), "\n"), "\n") {
			var i row
			if err := json.Unmarshal([]byte(line), &i); err != nil {
				t.Fatal(err, line)
			}
			out = append(out, i)
		}
		return out
	}
	splitOf, exportIDs, got := map[string]string{}, map[string]string{}, map[string]map[string]row{}
	for _, bucket := range []string{"all_separated", "synthetic_train", "synthetic_validated", "human_verified", "human_corrected",
		"validation", "evaluation"} {
		r := admin.want(admin.post(v1+"/admin/translit/exports", obj{"name": "ds-" + strings.ReplaceAll(bucket, "_", "-"),
			"datasetVersion": "1.0", "bucket": bucket}), 201)
		exportIDs[bucket] = r.str("export", "id")
		got[bucket] = map[string]row{}
		download := admin.want(admin.get(v1+"/admin/translit/exports/"+exportIDs[bucket]+"/download?format=jsonl"), 200)
		sum := sha256.Sum256(download.raw)
		is(t, bucket+" checksum", hex.EncodeToString(sum[:]), r.str("export", "itemsSha256"))
		is(t, bucket+" manifest header", download.header.Get("X-Manifest-SHA256"), r.str("export", "manifestSha256"))
		for _, i := range lines(download.raw) {
			got[bucket][i.ID] = i
			if old, ok := splitOf[i.SentenceGroupID]; ok && old != i.Split {
				t.Errorf("group %s is in %s and %s", i.SentenceGroupID, old, i.Split)
			}
			splitOf[i.SentenceGroupID] = i.Split
			if (i.Split == "evaluation") != (i.VerificationStatus == "EVALUATION_RESERVED") {
				t.Errorf("%s: reserved and split disagree: %+v", bucket, i)
			}
			for _, never := range []string{sibling, near, reported, rejected, held} {
				if i.ID == never {
					t.Errorf("%s holds %s, which must not be exported: %+v", bucket, never, i)
				}
			}
		}
		is(t, bucket+" count", len(got[bucket]), r.num("export", "itemCount"))
	}
	is(t, "evaluation", []any{len(got["evaluation"]), got["evaluation"][reserved].Split}, []any{1, "evaluation"})
	for _, bucket := range []string{"synthetic_train", "synthetic_validated", "human_verified", "human_corrected", "validation"} {
		if _, ok := got[bucket][reserved]; ok {
			t.Error("reserved sentence in", bucket)
		}
	}
	for id, i := range got["synthetic_train"] {
		if i.Split != "train" || i.HumanVerified {
			t.Error("synthetic train:", id, i)
		}
	}
	for _, i := range got["validation"] {
		is(t, "validation split", i.Split, "validation")
	}
	if len(got["validation"]) == 0 || len(got["synthetic_train"]) == 0 {
		t.Error("a split is empty")
	}
	_, inVerified := got["human_verified"][verified]
	is(t, "verified exported", inVerified, true)
	is(t, "only verified", len(got["human_verified"]), 1)
	_, inCorrected := got["human_corrected"][corrected]
	is(t, "corrected exported", []any{inCorrected, len(got["human_corrected"])}, []any{true, 1})
	all := got["all_separated"]
	is(t, "all holds each", []any{all[verified].HumanVerified, all[corrected].HumanVerified, all[reserved].Bucket}, []any{true, true, "evaluation"})
	is(t, "split recorded", a.count(`SELECT COUNT(*) FROM translit_sentences s JOIN translit_group_splits g USING (sentence_group_id)
		WHERE s.dataset_split <> g.split AND s.id = ANY(SELECT sentence_id FROM translit_dataset_export_items)`), 0)
	for _, query := range []string{`UPDATE translit_group_splits SET split = 'train'`, `DELETE FROM translit_group_splits`} {
		if _, err := a.db.Exec(context.Background(), query); err == nil {
			t.Error("splits can change:", query)
		}
	}
	// Once pinned for training, a sentence cannot become evaluation data.
	for id := range got["synthetic_train"] {
		is(t, "pinned", tlState(admin, id, "EVALUATION_RESERVED", obj{"override": true}).code(), "split_conflict")
		break
	}

	// The other formats and the manifest.
	url := v1 + "/admin/translit/exports/" + exportIDs["all_separated"] + "/download?format="
	tsv := admin.want(admin.get(url+"tsv"), 200)
	is(t, "tsv rows", len(strings.Split(strings.TrimSuffix(string(tsv.raw), "\n"), "\n")), len(all)+1)
	is(t, "tsv header", strings.HasPrefix(string(tsv.raw), "id\tsentence_group_id\tsplit\t"), true)
	hf := admin.want(admin.get(url+"hf_metadata"), 200)
	is(t, "hf file", hf.header.Get("Content-Disposition"), `attachment; filename="metadata.jsonl"`)
	is(t, "hf rows", len(lines(hf.raw)), len(all))
	is(t, "hf fields", strings.Contains(string(hf.raw), `"input":"group 2 item 0","target":"समूह 2 वाक्य 0 हो।"`), true)
	manifest := admin.want(admin.get(url+"manifest"), 200)
	is(t, "manifest", []any{manifest.num("manifest", "itemCount"), manifest.num("current", "itemCount"), len(manifest.list("removed"))},
		[]any{len(all), len(all), 0})
	if manifest.num("manifest", "excludedCounts", "heldOut") != 1 || manifest.num("manifest", "excludedCounts", "quarantined") != 1 ||
		manifest.num("manifest", "excludedCounts", "rejected") != 1 || manifest.num("manifest", "excludedCounts", "evaluationGroup") != 1 ||
		manifest.num("manifest", "excludedCounts", "evaluationText") != 1 {
		t.Error("exclusions:", string(manifest.raw))
	}
	is(t, "bad format", admin.get(url+"csv").status, 400)

	// What is reported later leaves every later download; the sealed export itself stays.
	p[2].want(tlReview(p[2], verified, "unicode_to_roman", obj{"verdict": "inappropriate"}), 200)
	manifest = admin.want(admin.get(url+"manifest"), 200)
	is(t, "removed", []any{manifest.num("current", "itemCount"), manifest.str("removed", 0)}, []any{len(all) - 1, verified})
	is(t, "download", len(lines(admin.get(url+"jsonl").raw)), len(all)-1)

	again := admin.want(admin.post(v1+"/admin/translit/exports", obj{"name": "ds-all-separated", "datasetVersion": "1.1",
		"bucket": "all_separated"}), 201)
	is(t, "version", again.num("export", "version"), 2)
	is(t, "list", len(admin.want(admin.get(v1+"/admin/translit/exports"), 200).list("exports")), 8)
	is(t, "nothing", admin.post(v1+"/admin/translit/exports", obj{"name": "ds-none", "datasetVersion": "1", "bucket": "human_verified"}).code(),
		"nothing_to_export")
	for _, bad := range []obj{{"name": "Bad Name", "datasetVersion": "1", "bucket": "validation"},
		{"name": "ok", "datasetVersion": "", "bucket": "validation"}, {"name": "ok", "datasetVersion": "1", "bucket": "x"}} {
		is(t, "bad export", admin.post(v1+"/admin/translit/exports", bad).status, 400)
	}
	is(t, "missing export", admin.get(v1+"/admin/translit/exports/"+zeroID+"/download").status, 404)
}
