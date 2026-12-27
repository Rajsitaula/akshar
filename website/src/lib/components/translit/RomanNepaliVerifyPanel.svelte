<!--
  Community Roman-Nepali Transliteration Verification ("रोमन-नेपाली प्रमाणीकरण") embedded in Playground Mode J.
  Strictly blind: NEVER displays confidence scores, prior reviewer votes, or Akshar engine outputs.
  In Mode B (blind_convert), NEVER renders any AI Unicode target until after the contributor submits.
-->
<script lang="ts">
	import { onMount, tick, untrack } from 'svelte';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import {
		ApiError,
		getTranslitQueue,
		getTranslitStats,
		submitTranslitReview,
		type Features,
		type SessionUser,
		type TranslitBlindComparison,
		type TranslitCategory,
		type TranslitPublicStats,
		type TranslitQueueItem,
		type TranslitReviewMode,
		type TranslitVerdict
	} from '$lib/client/api';
	import { insertTextAtCursor } from '$lib/formHelpers';
	import { pickText, type Locale } from '$lib/i18n';
	import { cleanText, hasDevanagari, hasLatin } from '$lib/playground/modes';
	import { TRANSLIT_CATEGORIES, translitCategoryLabel } from '$lib/translit/taxonomy';
	import { formatNumber } from '$lib/voice/format';

	interface Props {
		locale: Locale;
		features: Features | null;
		user: SessionUser | null;
		onSubmitted?: (event: {
			reviewMode: TranslitReviewMode;
			verdict?: TranslitVerdict;
			pointsAwarded: number;
		}) => void;
		onSignedOut?: () => void;
	}

	let { locale, features, user, onSubmitted, onSignedOut }: Props = $props();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(locale, en, ne);
	const num = (v: number) => formatNumber(v, locale);

	interface SubModeSpec {
		id: TranslitReviewMode;
		code: 'A' | 'B' | 'C' | 'D';
		labelEn: string;
		labelNe: string;
		hintEn: string;
		hintNe: string;
	}

	const SUB_MODES: readonly SubModeSpec[] = [
		{
			id: 'verify_pair',
			code: 'A',
			labelEn: 'Verify Transliteration',
			labelNe: 'लिप्यान्तरण जाँच',
			hintEn: 'Check whether the Devanagari matches the Roman Nepali sentence.',
			hintNe: 'रोमन नेपाली वाक्यको प्रस्तावित देवनागरी रूप सही छ कि छैन जाँच्नुहोस्।'
		},
		{
			id: 'blind_convert',
			code: 'B',
			labelEn: 'Blind Roman → Unicode',
			labelNe: 'स्वतन्त्र रूपान्तरण',
			hintEn: 'Write the Nepali Unicode independently before seeing the AI candidate.',
			hintNe: 'AI उत्तर नहेरी आफैँ स्वतन्त्र रूपमा नेपाली युनिकोड लेख्नुहोस्।'
		},
		{
			id: 'unicode_to_roman',
			code: 'C',
			labelEn: 'Unicode → Mobile Roman',
			labelNe: 'मोबाइल रोमन लेखन',
			hintEn: 'Type how you would naturally write this Nepali sentence on your phone.',
			hintNe: 'यो नेपाली वाक्य तपाईं आफ्नो मोबाइलमा स्वाभाविक रूपमा कसरी रोमनमा टाइप गर्नुहुन्छ लेख्नुहोस्।'
		},
		{
			id: 'validate_alternatives',
			code: 'D',
			labelEn: 'Alternative Validations',
			labelNe: 'वैकल्पिक रूप जाँच',
			hintEn: 'Select every valid Nepali Devanagari interpretation for an ambiguous Roman sentence.',
			hintNe: 'एकभन्दा बढी अर्थ वा रूप हुन सक्ने रोमन वाक्यका सबै सही नेपाली रूपहरू छान्नुहोस्।'
		}
	] as const;

	interface ModeAChoice {
		verdict: TranslitVerdict;
		key: string;
		ne: string;
		en: string;
		tone: 'positive' | 'caution' | 'danger' | 'neutral';
	}

	const MODE_A_CHOICES: readonly ModeAChoice[] = [
		{
			verdict: 'completely_correct',
			key: '1',
			ne: 'पूर्ण रूपमा सही छ',
			en: 'Completely correct',
			tone: 'positive'
		},
		{
			verdict: 'minor_error',
			key: '2',
			ne: 'सामान्य त्रुटि छ',
			en: 'Minor error',
			tone: 'caution'
		},
		{
			verdict: 'incorrect',
			key: '3',
			ne: 'गलत छ',
			en: 'Incorrect',
			tone: 'caution'
		},
		{
			verdict: 'another_valid_form',
			key: '4',
			ne: 'अर्को रूप पनि स्वीकार्य छ',
			en: 'Another valid form exists',
			tone: 'caution'
		},
		{
			verdict: 'unnatural_sentence',
			key: '5',
			ne: 'अस्वाभाविक वाक्य छ',
			en: 'Unnatural sentence',
			tone: 'neutral'
		},
		{
			verdict: 'inappropriate',
			key: '6',
			ne: 'आपत्तिजनक सामग्री छ',
			en: 'Inappropriate content',
			tone: 'danger'
		},
		{
			verdict: 'skip',
			key: '7',
			ne: 'छोड्नुहोस्',
			en: 'Skip',
			tone: 'neutral'
		}
	] as const;

	let subMode = $state<TranslitReviewMode>('verify_pair');
	let selectedCategory = $state<TranslitCategory | ''>('');
	let subTabEls = $state<Record<string, HTMLButtonElement | null>>({});

	let publicStats = $state<TranslitPublicStats | null>(null);
	let queue = $state<TranslitQueueItem[]>([]);
	let queueState = $state<'idle' | 'loading' | 'ready' | 'failed' | 'offline'>('idle');
	let queueError = $state('');

	let openedAt = 0;
	let sessionCount = $state(0);
	let submitting = $state(false);
	let submitError = $state('');
	let lastFeedback = $state('');

	// Mode A state
	let pendingVerdict = $state<TranslitVerdict | null>(null);
	let proposedUnicode = $state('');
	let correctedGrammar = $state('');
	let showGrammarBox = $state(false);
	let modeAProposalEl = $state<HTMLTextAreaElement | null>(null);
	let modeAGrammarEl = $state<HTMLTextAreaElement | null>(null);

	// Mode B (blind) state
	let blindUnicode = $state('');
	let blindInputEl = $state<HTMLTextAreaElement | null>(null);
	let blindResult = $state<{
		comparison: TranslitBlindComparison;
		pointsAwarded: number;
		sentenceId: string;
	} | null>(null);

	// Mode C (unicode -> mobile roman) state
	let mobileRoman = $state('');
	let romanInputEl = $state<HTMLTextAreaElement | null>(null);

	// Mode D (validate alternatives) state
	let selectedTargets = $state<string[]>([]);
	let extraAlternative = $state('');
	let altInputEl = $state<HTMLTextAreaElement | null>(null);

	let loadSeq = 0;

	const currentItem = $derived<TranslitQueueItem | null>(queue[0] ?? null);
	const activeSubSpec = $derived(SUB_MODES.find((m) => m.id === subMode) ?? SUB_MODES[0]);
	const modeANeedsCorrection = $derived(
		pendingVerdict === 'minor_error' ||
			pendingVerdict === 'incorrect' ||
			pendingVerdict === 'another_valid_form'
	);
	const modeANeedsFlagConfirm = $derived(pendingVerdict === 'inappropriate');

	const preservedSpans = $derived.by(() => {
		const spans = currentItem?.languageSpans ?? [];
		return spans.filter((s) => s.text && (s.preserveLatin !== false || s.lang === 'en' || s.lang === 'und'));
	});

	const candidateAlternatives = $derived.by(() => {
		if (!currentItem) return [] as string[];
		const merged = [
			...(currentItem.unicodeText ? [currentItem.unicodeText] : []),
			...(currentItem.alternativeTargets ?? [])
		];
		return Array.from(new Set(merged.map((s) => s.trim()).filter(Boolean)));
	});

	function isUnavailableError(error: unknown): boolean {
		return (
			error instanceof ApiError &&
			(error.status === 0 || error.status === 404 || error.status === 502 || error.status === 503 || error.status === 504)
		);
	}

	function resetItemDrafts() {
		openedAt = Date.now();
		submitError = '';
		pendingVerdict = null;
		proposedUnicode = '';
		correctedGrammar = '';
		showGrammarBox = false;
		blindUnicode = '';
		blindResult = null;
		mobileRoman = '';
		selectedTargets = [];
		extraAlternative = '';
	}

	async function loadPublicStats() {
		try {
			publicStats = await getTranslitStats();
		} catch {
			// Optional public summary; fail silently if unavailable.
		}
	}

	async function loadQueue() {
		if (!user) return;
		const seq = ++loadSeq;
		queueState = 'loading';
		queueError = '';
		resetItemDrafts();
		try {
			const res = await getTranslitQueue(subMode, selectedCategory || undefined, 12);
			if (seq !== loadSeq) return;
			queue = res.items ?? [];
			queueState = 'ready';
			openedAt = Date.now();
		} catch (error) {
			if (seq !== loadSeq) return;
			if (error instanceof ApiError && error.status === 401) {
				onSignedOut?.();
				return;
			}
			if (isUnavailableError(error)) {
				queueState = 'offline';
				queueError = t(
					'The Roman-Nepali verification API is temporarily unreachable. Please try again shortly.',
					'रोमन-नेपाली प्रमाणीकरण API अहिले सम्पर्कमा छैन। कृपया केही बेरमा फेरि प्रयास गर्नुहोस्।'
				);
				return;
			}
			queueState = 'failed';
			queueError =
				error instanceof ApiError
					? error.errors[0] ?? t('Verification queue could not be loaded.', 'प्रमाणीकरण लाम लोड हुन सकेन।')
					: t('Verification queue could not be loaded.', 'प्रमाणीकरण लाम लोड हुन सकेन।');
		}
	}

	onMount(() => {
		if (features?.accounts) {
			void loadPublicStats();
		}
	});

	$effect(() => {
		const signedIn = user !== null;
		const mode = subMode;
		const cat = selectedCategory;
		void mode;
		void cat;
		if (signedIn && features?.accounts) {
			untrack(() => void loadQueue());
		} else {
			untrack(() => {
				queue = [];
				queueState = 'idle';
				resetItemDrafts();
			});
		}
	});

	function selectSubMode(next: TranslitReviewMode) {
		if (subMode === next) return;
		subMode = next;
		lastFeedback = '';
	}

	function handleSubTabKeydown(event: KeyboardEvent, index: number) {
		let next: number | null = null;
		if (event.key === 'ArrowRight') next = (index + 1) % SUB_MODES.length;
		else if (event.key === 'ArrowLeft') next = (index - 1 + SUB_MODES.length) % SUB_MODES.length;
		else if (event.key === 'Home') next = 0;
		else if (event.key === 'End') next = SUB_MODES.length - 1;
		if (next === null) return;
		event.preventDefault();
		const target = SUB_MODES[next];
		selectSubMode(target.id);
		subTabEls[target.id]?.focus();
	}

	async function advanceAfterItem(sentenceId: string) {
		queue = queue.filter((q) => q.sentenceId !== sentenceId);
		resetItemDrafts();
		if (queue.length === 0) {
			await loadQueue();
		}
	}

	function formatReviewError(error: unknown): string {
		if (error instanceof ApiError) {
			if (error.status === 401) {
				onSignedOut?.();
				return t('Your session ended. Please sign in again.', 'तपाईंको सत्र सकियो। कृपया फेरि साइन इन गर्नुहोस्।');
			}
			if (error.code === 'stale_revision') {
				void loadQueue();
				return t(
					'This sentence was updated by another reviewer. Refreshing queue…',
					'अर्को समीक्षकले यो वाक्य अद्यावधिक गर्नुभएको छ। लाम ताजा गरिँदैछ…'
				);
			}
			if (error.code === 'self_review_forbidden') {
				return t(
					'You cannot verify your own proposed correction. Skipping to the next item.',
					'आफ्नै प्रस्तावित सुधार प्रमाणित गर्न मिल्दैन। अर्को वाक्यमा सारिँदैछ।'
				);
			}
			if (isUnavailableError(error)) {
				return t(
					'The verification API is temporarily unreachable. Your text is still here.',
					'प्रमाणीकरण API अहिले सम्पर्कमा छैन। तपाईंले लेखेको पाठ यहीँ सुरक्षित छ।'
				);
			}
			if (locale === 'ne' && error.errorsNe[0]) return error.errorsNe[0];
			return error.errors[0] ?? t('Review could not be saved. Try again.', 'समीक्षा सुरक्षित हुन सकेन। फेरि प्रयास गर्नुहोस्।');
		}
		return t('Review could not be saved. Try again.', 'समीक्षा सुरक्षित हुन सकेन। फेरि प्रयास गर्नुहोस्।');
	}

	// --- Mode A handlers ---
	function handleModeAClick(verdict: TranslitVerdict) {
		if (!currentItem || submitting) return;
		submitError = '';
		if (
			verdict === 'minor_error' ||
			verdict === 'incorrect' ||
			verdict === 'another_valid_form'
		) {
			pendingVerdict = verdict;
			void tick().then(() => modeAProposalEl?.focus());
			return;
		}
		if (verdict === 'inappropriate') {
			pendingVerdict = verdict;
			return;
		}
		void sendModeAReview(verdict);
	}

	async function sendModeAReview(verdict: TranslitVerdict) {
		if (!currentItem || submitting) return;
		const cleanedProposal = cleanText(proposedUnicode);
		const cleanedGrammar = cleanText(correctedGrammar);

		if (
			(verdict === 'minor_error' || verdict === 'incorrect' || verdict === 'another_valid_form') &&
			cleanedProposal &&
			!hasDevanagari(cleanedProposal)
		) {
			submitError = t(
				'Proposed correction must include Nepali Devanagari text.',
				'प्रस्तावित सुधारमा नेपाली देवनागरी पाठ हुनुपर्छ।'
			);
			return;
		}

		if (verdict === 'another_valid_form' && !cleanedProposal) {
			submitError = t(
				'Please enter the alternative valid Nepali Devanagari form.',
				'कृपया अर्को स्वीकार्य नेपाली देवनागरी रूप लेख्नुहोस्।'
			);
			return;
		}

		submitting = true;
		submitError = '';
		const item = currentItem;
		const reviewDurationMs = Math.max(0, Date.now() - openedAt);
		try {
			const res = await submitTranslitReview(item.sentenceId, {
				reviewMode: 'verify_pair',
				revisionNo: item.revisionNo,
				verdict,
				proposedUnicode: cleanedProposal || undefined,
				correctedGrammar: cleanedGrammar || undefined,
				reviewDurationMs
			});
			if (verdict !== 'skip') {
				sessionCount += 1;
				lastFeedback = t(
					`Verification saved (${num(sessionCount)} this session${res.pointsAwarded ? `, +${num(res.pointsAwarded)} pts` : ''}).`,
					`प्रमाणीकरण सुरक्षित भयो (यस सत्रमा ${num(sessionCount)}${res.pointsAwarded ? `, +${num(res.pointsAwarded)} अङ्क` : ''})।`
				);
			} else {
				lastFeedback = t('Skipped to the next sentence.', 'अर्को वाक्यमा सारियो।');
			}
			onSubmitted?.({
				reviewMode: 'verify_pair',
				verdict,
				pointsAwarded: res.pointsAwarded ?? 0
			});
			await advanceAfterItem(item.sentenceId);
		} catch (error) {
			submitError = formatReviewError(error);
		} finally {
			submitting = false;
		}
	}

	// --- Mode B (Blind Convert) handlers ---
	async function sendBlindReview() {
		if (!currentItem || submitting || blindResult) return;
		const cleaned = cleanText(blindUnicode);
		if (!cleaned) {
			submitError = t(
				'Write the Nepali Unicode Devanagari conversion before submitting.',
				'पठाउनुअघि नेपाली युनिकोड देवनागरी रूपान्तरण लेख्नुहोस्।'
			);
			return;
		}
		if (!hasDevanagari(cleaned)) {
			submitError = t(
				'Please write your answer in Devanagari script.',
				'कृपया आफ्नो उत्तर देवनागरी लिपिमा लेख्नुहोस्।'
			);
			return;
		}

		submitting = true;
		submitError = '';
		const item = currentItem;
		const reviewDurationMs = Math.max(0, Date.now() - openedAt);
		try {
			const res = await submitTranslitReview(item.sentenceId, {
				reviewMode: 'blind_convert',
				revisionNo: item.revisionNo,
				verdict: 'blind_submitted',
				proposedUnicode: cleaned,
				reviewDurationMs
			});
			sessionCount += 1;
			onSubmitted?.({
				reviewMode: 'blind_convert',
				verdict: 'blind_submitted',
				pointsAwarded: res.pointsAwarded ?? 0
			});
			if (res.comparison) {
				blindResult = {
					comparison: res.comparison,
					pointsAwarded: res.pointsAwarded ?? 0,
					sentenceId: item.sentenceId
				};
				lastFeedback = '';
			} else {
				lastFeedback = t(
					`Blind conversion saved (${num(sessionCount)} this session).`,
					`स्वतन्त्र रूपान्तरण सुरक्षित भयो (यस सत्रमा ${num(sessionCount)})।`
				);
				await advanceAfterItem(item.sentenceId);
			}
		} catch (error) {
			submitError = formatReviewError(error);
		} finally {
			submitting = false;
		}
	}

	async function skipCurrentItem() {
		if (!currentItem || submitting) return;
		submitting = true;
		submitError = '';
		const item = currentItem;
		const reviewDurationMs = Math.max(0, Date.now() - openedAt);
		try {
			await submitTranslitReview(item.sentenceId, {
				reviewMode: subMode,
				revisionNo: item.revisionNo,
				verdict: 'skip',
				reviewDurationMs
			});
			lastFeedback = t('Skipped to the next sentence.', 'अर्को वाक्यमा सारियो।');
			onSubmitted?.({ reviewMode: subMode, verdict: 'skip', pointsAwarded: 0 });
			await advanceAfterItem(item.sentenceId);
		} catch (error) {
			submitError = formatReviewError(error);
		} finally {
			submitting = false;
		}
	}

	// --- Mode C (Unicode -> Mobile Roman) handler ---
	async function sendMobileRoman() {
		if (!currentItem || submitting) return;
		const cleaned = cleanText(mobileRoman);
		if (!cleaned) {
			submitError = t(
				'Type how you would write this sentence in Roman Nepali before submitting.',
				'पठाउनुअघि यो वाक्य रोमन नेपालीमा लेख्नुहोस्।'
			);
			return;
		}
		if (!hasLatin(cleaned)) {
			submitError = t(
				'Please use Latin letters (Roman Nepali) as you type on a phone.',
				'कृपया मोबाइलमा टाइप गरेझैँ अङ्ग्रेजी (रोमन नेपाली) अक्षर प्रयोग गर्नुहोस्।'
			);
			return;
		}

		submitting = true;
		submitError = '';
		const item = currentItem;
		const reviewDurationMs = Math.max(0, Date.now() - openedAt);
		try {
			const res = await submitTranslitReview(item.sentenceId, {
				reviewMode: 'unicode_to_roman',
				revisionNo: item.revisionNo,
				verdict: 'roman_submitted',
				proposedRoman: cleaned,
				reviewDurationMs
			});
			sessionCount += 1;
			lastFeedback = t(
				`Natural mobile Roman variant recorded (${num(sessionCount)} this session${res.pointsAwarded ? `, +${num(res.pointsAwarded)} pts` : ''}).`,
				`स्वाभाविक मोबाइल रोमन रूप दर्ता भयो (यस सत्रमा ${num(sessionCount)}${res.pointsAwarded ? `, +${num(res.pointsAwarded)} अङ्क` : ''})।`
			);
			onSubmitted?.({
				reviewMode: 'unicode_to_roman',
				verdict: 'roman_submitted',
				pointsAwarded: res.pointsAwarded ?? 0
			});
			await advanceAfterItem(item.sentenceId);
		} catch (error) {
			submitError = formatReviewError(error);
		} finally {
			submitting = false;
		}
	}

	// --- Mode D (Alternative Validations) handlers ---
	function toggleAlternative(target: string) {
		submitError = '';
		selectedTargets = selectedTargets.includes(target)
			? selectedTargets.filter((x) => x !== target)
			: [...selectedTargets, target];
	}

	async function sendAlternativesValidation() {
		if (!currentItem || submitting) return;
		const cleanedExtra = cleanText(extraAlternative);
		if (cleanedExtra && !hasDevanagari(cleanedExtra)) {
			submitError = t(
				'Additional valid interpretation must be written in Nepali Devanagari.',
				'थप वैकल्पिक रूप नेपाली देवनागरीमा लेख्नुपर्छ।'
			);
			return;
		}
		const accepted = Array.from(
			new Set([...selectedTargets, ...(cleanedExtra ? [cleanedExtra] : [])])
		);
		if (accepted.length === 0) {
			submitError = t(
				'Select at least one valid Nepali interpretation or add your own below.',
				'कम्तीमा एउटा सही नेपाली रूप छान्नुहोस् वा तल अर्को वैकल्पिक रूप थप्नुहोस्।'
			);
			return;
		}

		submitting = true;
		submitError = '';
		const item = currentItem;
		const reviewDurationMs = Math.max(0, Date.now() - openedAt);
		try {
			const res = await submitTranslitReview(item.sentenceId, {
				reviewMode: 'validate_alternatives',
				revisionNo: item.revisionNo,
				verdict: 'alternatives_validated',
				acceptedTargets: accepted,
				proposedUnicode: cleanedExtra || undefined,
				reviewDurationMs
			});
			sessionCount += 1;
			lastFeedback = t(
				`Validated ${num(accepted.length)} interpretation(s) (${num(sessionCount)} this session${res.pointsAwarded ? `, +${num(res.pointsAwarded)} pts` : ''}).`,
				`${num(accepted.length)} वैकल्पिक रूप प्रमाणित भयो (यस सत्रमा ${num(sessionCount)}${res.pointsAwarded ? `, +${num(res.pointsAwarded)} अङ्क` : ''})।`
			);
			onSubmitted?.({
				reviewMode: 'validate_alternatives',
				verdict: 'alternatives_validated',
				pointsAwarded: res.pointsAwarded ?? 0
			});
			await advanceAfterItem(item.sentenceId);
		} catch (error) {
			submitError = formatReviewError(error);
		} finally {
			submitting = false;
		}
	}

	// --- DevanagariHelperStrip insertion helpers ---
	async function insertIntoField(
		el: HTMLTextAreaElement | null,
		current: string,
		text: string,
		setter: (next: string) => void
	) {
		const res = insertTextAtCursor(el, current, text);
		setter(res.value);
		submitError = '';
		await tick();
		if (el) {
			el.focus();
			el.setSelectionRange(res.nextCaret, res.nextCaret);
		}
	}

	async function replaceField(
		el: HTMLTextAreaElement | null,
		text: string,
		setter: (next: string) => void
	) {
		setter(text);
		submitError = '';
		await tick();
		if (el) {
			el.focus();
			el.setSelectionRange(text.length, text.length);
		}
	}

	function handleWindowKeydown(event: KeyboardEvent) {
		if (!user || !currentItem || submitting) return;
		if (event.metaKey || event.ctrlKey || event.altKey) return;
		const target = event.target as HTMLElement | null;
		if (
			target &&
			(target.tagName === 'INPUT' ||
				target.tagName === 'TEXTAREA' ||
				target.tagName === 'SELECT' ||
				target.isContentEditable)
		) {
			return;
		}

		if (subMode === 'verify_pair') {
			if (pendingVerdict) {
				if (event.key === 'Escape') {
					event.preventDefault();
					pendingVerdict = null;
				}
				return;
			}
			const idx = Number(event.key) - 1;
			if (idx >= 0 && idx < MODE_A_CHOICES.length) {
				event.preventDefault();
				handleModeAClick(MODE_A_CHOICES[idx].verdict);
			}
		} else if (subMode === 'blind_convert' && blindResult && event.key === 'Enter') {
			event.preventDefault();
			void advanceAfterItem(blindResult.sentenceId);
		}
	}

	function formatCerPct(cer: number): string {
		if (!Number.isFinite(cer)) return '—';
		const pct = cer <= 1.5 ? cer * 100 : cer;
		return `${pct.toFixed(1)}%`;
	}
</script>

<svelte:window onkeydown={handleWindowKeydown} />

<div class="translit-panel stack-md">
	{#if !features?.accounts}
		<div class="callout stack-sm">
			<h3>
				{t(
					'Roman-Nepali verification is offline right now',
					'रोमन-नेपाली प्रमाणीकरण अहिले अफलाइन छ'
				)}
			</h3>
			<p>
				{t(
					'Connect the Language Lab API (/api/v1) to review synthetic Roman-Nepali pairs, submit blind conversions, and contribute natural mobile spellings.',
					'रोमन-नेपाली जोडी जाँच्न, स्वतन्त्र रूपान्तरण लेख्न र मोबाइल रोमन रूप थप्न भाषा ल्याब API (/api/v1) जडान आवश्यक छ।'
				)}
			</p>
		</div>
	{:else if !user}
		<div class="callout stack-sm" aria-labelledby="{uid}-signin-title">
			<h3 id="{uid}-signin-title">
				{t(
					'Sign in to verify Roman-Nepali transliterations',
					'रोमन-नेपाली लिप्यान्तरण प्रमाणित गर्न साइन इन गर्नुहोस्'
				)}
			</h3>
			<p>
				{t(
					'Verification is strictly blind and independent. Sign in so your account tracks verified reviewer points, badges, and prevents self-review of proposed corrections.',
					'प्रमाणीकरण पूर्ण रूपमा स्वतन्त्र र निष्पक्ष हुन्छ। प्रमाणित अङ्क, ब्याज जोड्न र आफ्नै सुधार आफैँ जाँच्न नपरोस् भनेर साइन इन आवश्यक छ।'
				)}
			</p>
			{#if publicStats}
				<div class="row-wrap stats-preview">
					<span class="badge tabular">
						{t(
							`Dataset pairs: ${num(publicStats.totalPairs)}`,
							`कुल जोडी: ${num(publicStats.totalPairs)}`
						)}
					</span>
					<span class="badge badge-forest tabular">
						{t(
							`Human-verified: ${num(publicStats.humanVerified)}`,
							`मानव-प्रमाणित: ${num(publicStats.humanVerified)}`
						)}
					</span>
					<span class="badge tabular">
						{t(
							`Human-corrected: ${num(publicStats.humanCorrected)}`,
							`मानव-सुधारिएको: ${num(publicStats.humanCorrected)}`
						)}
					</span>
				</div>
			{/if}
			<div class="row-wrap">
				<a
					class="btn btn-primary"
					href={`/signin?returnTo=${encodeURIComponent('/playground?mode=roman_nepali_verify')}`}
				>
					{t('Sign in to start verifying', 'प्रमाणीकरण सुरु गर्न साइन इन गर्नुहोस्')}
				</a>
			</div>
		</div>
	{:else}
		<!-- 4 Sub-Mode Tabs (§8 A / B / C / D) -->
		<div
			class="submode-tablist"
			role="tablist"
			aria-label={t('Roman-Nepali verification modes', 'रोमन-नेपाली प्रमाणीकरण विधाहरू')}
		>
			{#each SUB_MODES as mode, idx (mode.id)}
				<button
					type="button"
					role="tab"
					id="{uid}-subtab-{mode.id}"
					aria-selected={subMode === mode.id}
					aria-controls="{uid}-subpanel"
					tabindex={subMode === mode.id ? 0 : -1}
					class="submode-btn"
					class:active={subMode === mode.id}
					bind:this={subTabEls[mode.id]}
					onclick={() => selectSubMode(mode.id)}
					onkeydown={(e) => handleSubTabKeydown(e, idx)}
				>
					<span class="submode-code" aria-hidden="true">{mode.code}</span>
					<span>{pickText(locale, mode.labelEn, mode.labelNe)}</span>
				</button>
			{/each}
		</div>

		<!-- Toolbar: Sub-mode reminder, Category filter (all 23 categories), Session counter -->
		<div class="verify-header">
			<div class="header-left stack-xs">
				<p class="blind-reminder">{pickText(locale, activeSubSpec.hintEn, activeSubSpec.hintNe)}</p>
				<div class="filter-inline">
					<label for="{uid}-cat" class="filter-label">
						{t('Category:', 'श्रेणी:')}
					</label>
					<select
						id="{uid}-cat"
						class="category-select"
						bind:value={selectedCategory}
					>
						<option value="">{t('All 23 categories', 'सबै २३ श्रेणीहरू')}</option>
						{#each TRANSLIT_CATEGORIES as cat (cat.id)}
							<option value={cat.id}>
								{pickText(locale, cat.labelEn, cat.labelNe)}
							</option>
						{/each}
					</select>
				</div>
			</div>

			<div class="header-badges">
				<span class="badge badge-forest tabular">
					{t(`Verified: ${num(sessionCount)}`, `प्रमाणित: ${num(sessionCount)}`)}
				</span>
				{#if queue.length > 0}
					<span class="badge tabular">
						{t(`${num(queue.length)} ready`, `${num(queue.length)} बाँकी`)}
					</span>
				{/if}
				{#if publicStats}
					<span class="badge tabular">
						{t(
							`${num(publicStats.humanVerified)} / ${num(publicStats.totalPairs)} human-verified`,
							`${num(publicStats.humanVerified)} / ${num(publicStats.totalPairs)} मानव-प्रमाणित`
						)}
					</span>
				{/if}
			</div>
		</div>

		{#if lastFeedback}
			<p class="feedback-line" role="status">{lastFeedback}</p>
		{/if}

		<div
			id="{uid}-subpanel"
			role="tabpanel"
			aria-labelledby="{uid}-subtab-{subMode}"
			class="stack-md"
		>
			{#if queueState === 'loading'}
				<div class="verify-well">
					<p role="status">
						{t('Loading next sentence to verify…', 'प्रमाणीकरणका लागि अर्को वाक्य लोड हुँदैछ…')}
					</p>
				</div>
			{:else if queueState === 'offline'}
				<div class="callout callout-amber stack-sm" role="alert">
					<p>{queueError}</p>
					<button type="button" class="btn btn-outline btn-sm self-start" onclick={() => void loadQueue()}>
						{t('Retry connection', 'फेरि प्रयास गर्नुहोस्')}
					</button>
				</div>
			{:else if queueState === 'failed'}
				<div class="callout callout-crimson stack-sm" role="alert">
					<p>{queueError}</p>
					<button type="button" class="btn btn-outline btn-sm self-start" onclick={() => void loadQueue()}>
						{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
					</button>
				</div>
			{:else if !currentItem}
				<div class="verify-well empty-state stack-sm">
					<h3>
						{t(
							'You are all caught up in this mode!',
							'तपाईंले यस विधाका उपलब्ध सबै वाक्य पूरा गर्नुभयो!'
						)}
					</h3>
					<p>
						{selectedCategory
							? t(
									'No sentences are waiting in this category right now. Try switching to All 23 categories or another verification sub-mode above.',
									'यस श्रेणीमा अहिले कुनै वाक्य बाँकी छैन। सबै २३ श्रेणी छान्नुहोस् वा माथिबाट अर्को विधा रोज्नुहोस्।'
								)
							: t(
									'No sentences are waiting for your review in this sub-mode right now. Try another sub-mode tab above or refresh shortly.',
									'यस विधामा अहिले तपाईंको समीक्षाका लागि कुनै वाक्य बाँकी छैन। माथिबाट अर्को विधा छान्नुहोस् वा केही बेरमा फेरि जाँच्नुहोस्।'
								)}
					</p>
					<div class="row-wrap">
						{#if selectedCategory}
							<button type="button" class="btn btn-primary" onclick={() => (selectedCategory = '')}>
								{t('Show all 23 categories', 'सबै २३ श्रेणी देखाउनुहोस्')}
							</button>
						{/if}
						<button type="button" class="btn btn-outline" onclick={() => void loadQueue()}>
							{t('Check queue again', 'लाम फेरि जाँच्नुहोस्')}
						</button>
					</div>
				</div>
			{:else if subMode === 'verify_pair'}
				<!-- MODE A: Verify Transliteration Pair (Roman + Proposed Unicode + 7 buttons) -->
				<div class="verify-well stack-md">
					<div class="item-meta-row">
						<div class="row-wrap">
							<span class="badge">{translitCategoryLabel(currentItem.category, locale)}</span>
							{#if currentItem.register}
								<span class="badge">{currentItem.register}</span>
							{/if}
							{#if currentItem.hasCodeMix}
								<span class="badge badge-amber">
									{t('Mixed Nepali-English', 'मिश्रित नेपाली-अङ्ग्रेजी')}
								</span>
							{/if}
						</div>
						<span class="shortcut-hint">
							{t('Keys: 1–7 to select verdict', 'कुञ्जी: निर्णयका लागि 1–7 थिच्नुहोस्')}
						</span>
					</div>

					<div class="pair-grid">
						<div class="pair-block">
							<span class="pair-label">{t('Roman Nepali input', 'रोमन नेपाली वाक्य')}</span>
							<p class="roman-display" lang="en">{currentItem.romanText ?? ''}</p>
						</div>
						<div class="pair-block">
							<span class="pair-label">{t('Proposed Nepali Unicode', 'प्रस्तावित नेपाली युनिकोड')}</span>
							<p class="unicode-display" lang="ne">{currentItem.unicodeText ?? ''}</p>
						</div>
					</div>

					{#if preservedSpans.length > 0}
						<div class="codemix-strip" aria-label={t('Preserved English or technical terms', 'यथावत् राखिने अङ्ग्रेजी शब्दहरू')}>
							<span class="codemix-label">{t('EN preserved:', 'अङ्ग्रेजी यथावत्:')}</span>
							{#each preservedSpans as span, idx (`${span.text}-${idx}`)}
								<span class="badge badge-forest">{span.text}</span>
							{/each}
						</div>
					{/if}
				</div>

				{#if submitError}
					<div class="callout callout-crimson" role="alert"><p>{submitError}</p></div>
				{/if}

				<!-- All 7 exact §8A Nepali + English verdict buttons -->
				<div class="choices-grid" role="group" aria-label={t('Verification verdicts', 'प्रमाणीकरण निर्णयहरू')}>
					{#each MODE_A_CHOICES as choice (choice.verdict)}
						<button
							type="button"
							class={`choice-btn tone-${choice.tone}`}
							class:selected={pendingVerdict === choice.verdict}
							disabled={submitting}
							onclick={() => handleModeAClick(choice.verdict)}
						>
							<span class="choice-top">
								<span class="choice-ne" lang="ne">{choice.ne}</span>
								<kbd class="choice-key" aria-hidden="true">{choice.key}</kbd>
							</span>
							<span class="choice-en" lang="en">{choice.en}</span>
						</button>
					{/each}
				</div>

				<!-- Inline correction + optional separate grammatical polish (§5) -->
				{#if modeANeedsCorrection && pendingVerdict}
					<div class="followup-box stack-sm">
						<div class="followup-head">
							<strong>
								{#if pendingVerdict === 'minor_error'}
									{t(
										'Minor error — enter the corrected Nepali Unicode transliteration',
										'सामान्य त्रुटि छ — सुधारिएको नेपाली युनिकोड लिप्यान्तरण लेख्नुहोस्'
									)}
								{:else if pendingVerdict === 'incorrect'}
									{t(
										'Incorrect — enter the accurate Nepali Unicode transliteration',
										'गलत छ — सही नेपाली युनिकोड लिप्यान्तरण लेख्नुहोस्'
									)}
								{:else}
									{t(
										'Another valid form exists — enter the additional valid Nepali Unicode form',
										'अर्को रूप पनि स्वीकार्य छ — अर्को मान्य नेपाली युनिकोड रूप लेख्नुहोस्'
									)}
								{/if}
							</strong>
							{#if currentItem.unicodeText}
								<button
									type="button"
									class="btn btn-ghost btn-sm"
									onclick={() => {
										proposedUnicode = currentItem.unicodeText ?? '';
										modeAProposalEl?.focus();
									}}
								>
									{t('Copy proposed Unicode to edit', 'सम्पादन गर्न प्रस्तावित पाठ सार्नुहोस्')}
								</button>
							{/if}
						</div>

						<div class="form-field">
							<label for="{uid}-modea-unicode">
								{pendingVerdict === 'another_valid_form'
									? t('Additional valid Nepali Unicode form', 'अर्को मान्य नेपाली युनिकोड रूप')
									: t('Corrected Nepali Unicode transliteration', 'सुधारिएको नेपाली युनिकोड लिप्यान्तरण')}
							</label>
							<textarea
								id="{uid}-modea-unicode"
								rows="2"
								lang="ne"
								class="deva-textarea"
								bind:this={modeAProposalEl}
								bind:value={proposedUnicode}
								disabled={submitting}
								placeholder={t(
									'Keep spoken/colloquial wording and intended English terms intact…',
									'बोलचालको भाषा र आवश्यक अङ्ग्रेजी शब्द यथावत् राख्दै शुद्ध देवनागरी लेख्नुहोस्…'
								)}
							></textarea>
						</div>

						<DevanagariHelperStrip
							defaultOpen={true}
							onInsert={(txt) =>
								void insertIntoField(modeAProposalEl, proposedUnicode, txt, (v) => (proposedUnicode = v))}
							onReplace={(txt) =>
								void replaceField(modeAProposalEl, txt, (v) => (proposedUnicode = v))}
							targetLabel={t('Inserts into Nepali Unicode field', 'नेपाली युनिकोड कोठामा थपिन्छ')}
						/>

						<!-- §5 Separate grammatical polish (collapsible, never replaces transliteration) -->
						<details class="grammar-details" bind:open={showGrammarBox}>
							<summary>
								{t(
									'Separate grammatical polish (optional — does not replace transliteration)',
									'छुट्टै व्याकरण सुधार (ऐच्छिक — यसले लिप्यान्तरणलाई बदल्दैन)'
								)}
							</summary>
							<div class="grammar-body stack-sm">
								<p class="form-hint">
									{t(
										'Transliteration preserves spoken phrasing. Use this optional field only if you also want to suggest a separate standard-grammar rewrite.',
										'लिप्यान्तरणले बोलचालको रूप जोगाउँछ। यदि छुट्टै शुद्ध व्याकरणीय रूप पनि सुझाव दिन चाहनुहुन्छ भने मात्र यहाँ लेख्नुहोस्।'
									)}
								</p>
								<textarea
									id="{uid}-modea-grammar"
									rows="2"
									lang="ne"
									class="deva-textarea"
									bind:this={modeAGrammarEl}
									bind:value={correctedGrammar}
									disabled={submitting}
									placeholder={t(
										'Optional polished standard Nepali sentence…',
										'ऐच्छिक शुद्ध मानक नेपाली वाक्य…'
									)}
								></textarea>
								<DevanagariHelperStrip
									defaultOpen={false}
									onInsert={(txt) =>
										void insertIntoField(modeAGrammarEl, correctedGrammar, txt, (v) => (correctedGrammar = v))}
									onReplace={(txt) =>
										void replaceField(modeAGrammarEl, txt, (v) => (correctedGrammar = v))}
									targetLabel={t('Inserts into optional grammar polish', 'ऐच्छिक व्याकरण सुधारमा थपिन्छ')}
								/>
							</div>
						</details>

						<div class="row-wrap">
							<button
								type="button"
								class="btn btn-primary"
								disabled={submitting}
								onclick={() => pendingVerdict && void sendModeAReview(pendingVerdict)}
							>
								{submitting
									? t('Submitting…', 'पठाउँदै…')
									: t('Confirm & submit review', 'पुष्टि गरी समीक्षा पठाउनुहोस्')}
							</button>
							<button
								type="button"
								class="btn btn-ghost"
								disabled={submitting}
								onclick={() => {
									pendingVerdict = null;
									proposedUnicode = '';
									correctedGrammar = '';
									submitError = '';
								}}
							>
								{t('Cancel', 'रद्द गर्नुहोस्')}
							</button>
						</div>
					</div>
				{/if}

				{#if modeANeedsFlagConfirm && pendingVerdict}
					<div class="callout callout-crimson stack-sm" role="alert">
						<p>
							{t(
								'Flag this sentence as inappropriate content? It will be quarantined immediately for moderator review.',
								'यो वाक्यलाई आपत्तिजनक सामग्रीका रूपमा चिह्न लगाउने? यो तुरुन्तै मोडरेटर जाँचका लागि क्वारेन्टाइन हुनेछ।'
							)}
						</p>
						<div class="row-wrap">
							<button
								type="button"
								class="btn btn-primary btn-sm"
								disabled={submitting}
								onclick={() => pendingVerdict && void sendModeAReview(pendingVerdict)}
							>
								{submitting ? t('Sending…', 'पठाउँदै…') : t('Confirm flag', 'चिह्न पुष्टि गर्नुहोस्')}
							</button>
							<button
								type="button"
								class="btn btn-outline btn-sm"
								disabled={submitting}
								onclick={() => (pendingVerdict = null)}
							>
								{t('Cancel', 'रद्द गर्नुहोस्')}
							</button>
						</div>
					</div>
				{/if}
			{:else if subMode === 'blind_convert'}
				<!-- MODE B: Blind Roman -> Unicode (ZERO AI target shown prior to submit) -->
				<div class="verify-well stack-sm">
					<div class="item-meta-row">
						<div class="row-wrap">
							<span class="badge">{translitCategoryLabel(currentItem.category, locale)}</span>
							<span class="badge badge-forest">
								{t('Blind test: AI target hidden until submit', 'स्वतन्त्र परीक्षण: पठाउनुअघि AI उत्तर लुकाइएको छ')}
							</span>
							{#if currentItem.hasCodeMix}
								<span class="badge badge-amber">
									{t('Mixed Nepali-English', 'मिश्रित नेपाली-अङ्ग्रेजी')}
								</span>
							{/if}
						</div>
					</div>

					<span class="pair-label">{t('Roman Nepali sentence', 'रोमन नेपाली वाक्य')}</span>
					<p class="roman-display" lang="en">{currentItem.romanText ?? ''}</p>

					{#if preservedSpans.length > 0}
						<div class="codemix-strip">
							<span class="codemix-label">{t('Keep in English:', 'अङ्ग्रेजीमै राख्नुहोस्:')}</span>
							{#each preservedSpans as span, idx (`${span.text}-${idx}`)}
								<span class="badge badge-forest">{span.text}</span>
							{/each}
						</div>
					{/if}
				</div>

				{#if !blindResult}
					<div class="stack-sm">
						<div class="form-field">
							<label for="{uid}-blind-input">
								{t('Your independent Nepali Unicode conversion', 'तपाईंको स्वतन्त्र नेपाली युनिकोड रूपान्तरण')}
							</label>
							<textarea
								id="{uid}-blind-input"
								rows="3"
								lang="ne"
								class="deva-textarea"
								bind:this={blindInputEl}
								bind:value={blindUnicode}
								oninput={() => (submitError = '')}
								disabled={submitting}
								placeholder={t(
									'Type the Nepali Devanagari sentence here (use the helper strip below if you have no Nepali keyboard)…',
									'नेपाली देवनागरी वाक्य यहाँ लेख्नुहोस् (नेपाली किबोर्ड नभए तलको सहयोगी प्रयोग गर्नुहोस्)…'
								)}
							></textarea>
						</div>

						<DevanagariHelperStrip
							defaultOpen={true}
							onInsert={(txt) =>
								void insertIntoField(blindInputEl, blindUnicode, txt, (v) => (blindUnicode = v))}
							onReplace={(txt) => void replaceField(blindInputEl, txt, (v) => (blindUnicode = v))}
							targetLabel={t('Inserts into your blind Unicode answer', 'तपाईंको स्वतन्त्र उत्तरमा थपिन्छ')}
						/>

						{#if submitError}
							<div class="callout callout-crimson" role="alert"><p>{submitError}</p></div>
						{/if}

						<div class="row-wrap">
							<button
								type="button"
								class="btn btn-primary"
								disabled={submitting}
								onclick={() => void sendBlindReview()}
							>
								{submitting
									? t('Submitting…', 'पठाउँदै…')
									: t('Submit & reveal comparison', 'पठाउनुहोस् र तुलना हेर्नुहोस्')}
							</button>
							<button
								type="button"
								class="btn btn-outline"
								disabled={submitting}
								onclick={() => void skipCurrentItem()}
							>
								{t('Skip', 'छोड्नुहोस्')}
							</button>
						</div>
					</div>
				{:else}
					<!-- Post-submission Side-by-Side Comparison Card -->
					{@const cmp = blindResult.comparison}
					<div class="comparison-card stack-md" role="region" aria-live="polite" aria-label={t('Blind submission comparison', 'स्वतन्त्र उत्तर तुलना')}>
						<div class="comparison-head">
							<div class="row-wrap">
								{#if cmp.exactMatch}
									<span class="badge badge-forest">
										{t('Exact match with AI candidate', 'AI रूपसँग ठ्याक्कै मिल्यो')}
									</span>
								{:else if cmp.normalizedMatch}
									<span class="badge badge-forest">
										{t('Normalized match', 'मानकीकृत मिलान भयो')}
									</span>
								{:else}
									<span class="badge badge-amber">
										{t('Differs from AI candidate (logged for consensus)', 'AI रूपभन्दा फरक छ (सहमतिमा दर्ता भयो)')}
									</span>
								{/if}
								<span class="badge tabular">
									{t(`CER difference: ${formatCerPct(cmp.cer)}`, `CER भिन्नता: ${formatCerPct(cmp.cer)}`)}
								</span>
								{#if blindResult.pointsAwarded > 0}
									<span class="badge badge-forest tabular">
										{t(`+${num(blindResult.pointsAwarded)} pts`, `+${num(blindResult.pointsAwarded)} अङ्क`)}
									</span>
								{/if}
							</div>
						</div>

						<div class="pair-grid">
							<div class="pair-block comparison-col">
								<span class="pair-label">{t('Your answer', 'तपाईंको उत्तर')}</span>
								<p class="unicode-display" lang="ne">{cmp.submittedUnicode}</p>
							</div>
							<div class="pair-block comparison-col">
								<span class="pair-label">{t('AI candidate', 'AI प्रस्तावित रूप')}</span>
								<p class="unicode-display" lang="ne">{cmp.referenceUnicode}</p>
							</div>
						</div>

						<div class="row-wrap">
							<button
								type="button"
								class="btn btn-primary"
								onclick={() => blindResult && void advanceAfterItem(blindResult.sentenceId)}
							>
								{t('Next sentence →', 'अर्को वाक्य →')}
							</button>
						</div>
					</div>
				{/if}
			{:else if subMode === 'unicode_to_roman'}
				<!-- MODE C: Unicode -> Natural Mobile Roman -->
				<div class="verify-well stack-sm">
					<div class="item-meta-row">
						<div class="row-wrap">
							<span class="badge">{translitCategoryLabel(currentItem.category, locale)}</span>
							<span class="badge badge-forest tabular">
								{t(
									`${num(currentItem.romanVariantCount ?? 0)} natural mobile variants collected`,
									`${num(currentItem.romanVariantCount ?? 0)} स्वाभाविक मोबाइल रूप सङ्कलित`
								)}
							</span>
						</div>
					</div>

					<span class="pair-label">{t('Nepali Unicode sentence', 'नेपाली युनिकोड वाक्य')}</span>
					<p class="unicode-display" lang="ne">{currentItem.unicodeText ?? ''}</p>
				</div>

				<div class="stack-sm">
					<div class="form-field">
						<label for="{uid}-roman-input">
							{t(
								'Type this sentence naturally in Roman Nepali just as you type on your phone',
								'यो वाक्य तपाईं आफ्नो मोबाइलमा जसरी टाइप गर्नुहुन्छ त्यसै गरी स्वाभाविक रोमन नेपालीमा लेख्नुहोस्'
							)}
						</label>
						<textarea
							id="{uid}-roman-input"
							rows="2"
							lang="en"
							class="roman-textarea"
							bind:this={romanInputEl}
							bind:value={mobileRoman}
							oninput={() => (submitError = '')}
							disabled={submitting}
							spellcheck="false"
							autocomplete="off"
							placeholder={t(
								'Example: tapai aja ghar kaile aunuhunxa?',
								'उदाहरण: tapai aja ghar kaile aunuhunxa?'
							)}
						></textarea>
						<span class="form-hint">
							{t(
								'Everyday mobile styles (chha / cha / xa, bh / v, short vowels, natural code-mixing) are all valuable.',
								'दैनिक मोबाइल शैलीहरू (chha / cha / xa, bh / v, छोटो स्वर, स्वाभाविक मिश्रण) सबै उपयोगी हुन्छन्।'
							)}
						</span>
					</div>

					{#if submitError}
						<div class="callout callout-crimson" role="alert"><p>{submitError}</p></div>
					{/if}

					<div class="row-wrap">
						<button
							type="button"
							class="btn btn-primary"
							disabled={submitting}
							onclick={() => void sendMobileRoman()}
						>
							{submitting
								? t('Submitting…', 'पठाउँदै…')
								: t('Submit mobile Roman spelling', 'मोबाइल रोमन रूप पठाउनुहोस्')}
						</button>
						<button
							type="button"
							class="btn btn-outline"
							disabled={submitting}
							onclick={() => void skipCurrentItem()}
						>
							{t('Skip', 'छोड्नुहोस्')}
						</button>
					</div>
				</div>
			{:else}
				<!-- MODE D: Validate Alternative Transliterations -->
				<div class="verify-well stack-sm">
					<div class="item-meta-row">
						<div class="row-wrap">
							<span class="badge">{translitCategoryLabel(currentItem.category, locale)}</span>
							<span class="badge badge-amber">
								{t('Multiple valid interpretations possible', 'एकभन्दा बढी सही रूप सम्भव')}
							</span>
						</div>
					</div>

					<span class="pair-label">{t('Ambiguous Roman Nepali sentence', 'बहुअर्थी रोमन नेपाली वाक्य')}</span>
					<p class="roman-display" lang="en">{currentItem.romanText ?? ''}</p>

					{#if preservedSpans.length > 0}
						<div class="codemix-strip">
							<span class="codemix-label">{t('EN preserved:', 'अङ्ग्रेजी यथावत्:')}</span>
							{#each preservedSpans as span, idx (`${span.text}-${idx}`)}
								<span class="badge badge-forest">{span.text}</span>
							{/each}
						</div>
					{/if}
				</div>

				<div class="stack-md">
					<div class="stack-xs">
						<span class="pair-label">
							{t(
								'Select ALL valid Nepali Devanagari interpretations:',
								'तलका मध्ये सबै सही नेपाली देवनागरी रूपहरू छान्नुहोस्:'
							)}
						</span>
						{#if candidateAlternatives.length === 0}
							<p class="form-hint">
								{t(
									'No pre-listed interpretations yet. Add a valid Devanagari interpretation below.',
									'पहिले नै सूचीकृत विकल्प छैन। तल सही देवनागरी रूप थप्नुहोस्।'
								)}
							</p>
						{:else}
							<div class="alt-cards" role="group" aria-label={t('Candidate Nepali interpretations', 'प्रस्तावित नेपाली रूपहरू')}>
								{#each candidateAlternatives as alt (alt)}
									{@const checked = selectedTargets.includes(alt)}
									<label class="alt-card" class:selected={checked}>
										<input
											type="checkbox"
											checked={checked}
											disabled={submitting}
											onchange={() => toggleAlternative(alt)}
										/>
										<span class="alt-text" lang="ne">{alt}</span>
									</label>
								{/each}
							</div>
						{/if}
					</div>

					<div class="followup-box stack-sm">
						<div class="form-field">
							<label for="{uid}-extra-alt">
								{t(
									'Add another valid interpretation (optional)',
									'अर्को मान्य नेपाली रूप थप्नुहोस् (ऐच्छिक)'
								)}
							</label>
							<textarea
								id="{uid}-extra-alt"
								rows="2"
								lang="ne"
								class="deva-textarea"
								bind:this={altInputEl}
								bind:value={extraAlternative}
								oninput={() => (submitError = '')}
								disabled={submitting}
								placeholder={t(
									'If another valid Devanagari reading exists, write it here…',
									'यदि अर्को मान्य देवनागरी रूप पनि छ भने यहाँ लेख्नुहोस्…'
								)}
							></textarea>
						</div>
						<DevanagariHelperStrip
							defaultOpen={false}
							onInsert={(txt) =>
								void insertIntoField(altInputEl, extraAlternative, txt, (v) => (extraAlternative = v))}
							onReplace={(txt) => void replaceField(altInputEl, txt, (v) => (extraAlternative = v))}
							targetLabel={t('Inserts into additional interpretation', 'थप वैकल्पिक रूपमा थपिन्छ')}
						/>
					</div>

					{#if submitError}
						<div class="callout callout-crimson" role="alert"><p>{submitError}</p></div>
					{/if}

					<div class="row-wrap">
						<button
							type="button"
							class="btn btn-primary"
							disabled={submitting}
							onclick={() => void sendAlternativesValidation()}
						>
							{submitting
								? t('Submitting…', 'पठाउँदै…')
								: t('Confirm valid interpretations', 'सही रूपहरू पुष्टि गर्नुहोस्')}
						</button>
						<button
							type="button"
							class="btn btn-outline"
							disabled={submitting}
							onclick={() => void skipCurrentItem()}
						>
							{t('Skip', 'छोड्नुहोस्')}
						</button>
					</div>
				</div>
			{/if}
		</div>
	{/if}
</div>

<style>
	.translit-panel {
		width: 100%;
		min-width: 0;
	}

	.stack-xs {
		display: flex;
		flex-direction: column;
		gap: 0.4rem;
	}

	.submode-tablist {
		display: flex;
		flex-wrap: nowrap;
		gap: 0.45rem;
		overflow-x: auto;
		overscroll-behavior-x: contain;
		padding-bottom: 0.25rem;
		scrollbar-width: thin;
	}

	@media (min-width: 56rem) {
		.submode-tablist {
			flex-wrap: wrap;
			overflow-x: visible;
		}
	}

	.submode-btn {
		display: inline-flex;
		align-items: center;
		gap: 0.45rem;
		min-height: 44px;
		padding: 0.45rem 0.9rem;
		border-radius: var(--radius-pill);
		border: 1px solid var(--border-control);
		background: var(--surface-elevated);
		color: var(--ink-secondary);
		font-size: 0.9rem;
		font-weight: 600;
		white-space: nowrap;
		flex-shrink: 0;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--dur-micro) var(--ease-out),
			border-color var(--dur-micro) var(--ease-out),
			color var(--dur-micro) var(--ease-out);
	}

	.submode-btn.active {
		background: var(--accent-primary);
		border-color: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	@media (hover: hover) and (pointer: fine) {
		.submode-btn:not(.active):hover {
			background: var(--surface-subtle);
			color: var(--ink-primary);
		}
	}

	.submode-code {
		font-family: var(--font-mono);
		font-size: 0.76rem;
		font-weight: 700;
		opacity: 0.85;
	}

	.verify-header {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-start;
		justify-content: space-between;
		gap: 0.75rem 1rem;
		padding: 0.75rem 0.95rem;
		border-radius: var(--radius-md);
		background: var(--surface-subtle);
		border: 1px solid var(--border-subtle);
	}

	.header-left {
		flex: 1 1 18rem;
		min-width: 0;
	}

	.blind-reminder {
		margin: 0;
		font-size: var(--type-ui);
		font-weight: 600;
		color: var(--ink-primary);
	}

	.filter-inline {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.5rem;
	}

	.filter-label {
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-muted);
	}

	.category-select {
		width: auto;
		max-width: 100%;
		min-height: 36px;
		padding: 0.3rem 0.65rem;
		font-size: 0.86rem;
	}

	.header-badges {
		display: flex;
		flex-wrap: wrap;
		gap: 0.45rem;
		align-items: center;
	}

	.stats-preview {
		padding-top: 0.15rem;
	}

	.tabular {
		font-variant-numeric: tabular-nums;
	}

	.feedback-line {
		margin: 0;
		font-size: var(--type-meta);
		font-weight: 700;
		color: var(--status-success);
	}

	.verify-well {
		background: var(--surface-subtle);
		border-radius: var(--radius-lg);
		padding: clamp(1.05rem, 2.5vw, 1.65rem);
	}

	.item-meta-row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
	}

	.shortcut-hint {
		font-size: 0.78rem;
		color: var(--ink-muted);
	}

	@media (pointer: coarse) {
		.shortcut-hint,
		.choice-key {
			display: none;
		}
	}

	.pair-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(260px, 100%), 1fr));
		gap: 0.9rem 1.25rem;
	}

	.pair-block {
		display: flex;
		flex-direction: column;
		gap: 0.3rem;
		min-width: 0;
	}

	.pair-label {
		font-size: var(--type-meta);
		font-weight: 700;
		color: var(--ink-muted);
	}

	.roman-display {
		margin: 0;
		font-family: var(--font-display);
		font-size: clamp(1.25rem, 2.4vw, 1.75rem);
		font-weight: 600;
		line-height: 1.45;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.unicode-display {
		margin: 0;
		font-family: var(--font-display);
		font-size: clamp(1.35rem, 2.6vw, 1.95rem);
		font-weight: 700;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.codemix-strip {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.4rem;
		padding-top: 0.55rem;
		border-top: 1px solid var(--border-subtle);
	}

	.codemix-label {
		font-size: var(--type-meta);
		font-weight: 700;
		color: var(--ink-secondary);
	}

	.choices-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(215px, 100%), 1fr));
		gap: 0.65rem;
	}

	.choice-btn {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.25rem;
		min-height: 64px;
		padding: 0.75rem 0.9rem;
		border-radius: var(--radius-md);
		border: 1px solid var(--border-control);
		background: var(--surface-elevated);
		color: var(--ink-primary);
		text-align: left;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--dur-micro) var(--ease-out),
			border-color var(--dur-micro) var(--ease-out),
			transform var(--dur-micro) var(--ease-out);
	}

	.choice-btn:active:not(:disabled) {
		transform: scale(0.98);
	}

	.choice-btn:disabled {
		opacity: 0.55;
		cursor: not-allowed;
	}

	.choice-btn.tone-positive {
		border-color: var(--status-success);
		background: var(--status-success-bg);
	}

	.choice-btn.tone-positive .choice-ne {
		color: var(--status-success);
	}

	.choice-btn.tone-caution:hover:not(:disabled),
	.choice-btn.tone-caution.selected {
		border-color: var(--status-warning);
		background: var(--status-warning-bg);
	}

	.choice-btn.tone-danger:hover:not(:disabled),
	.choice-btn.tone-danger.selected {
		border-color: var(--accent-primary);
		background: var(--accent-primary-soft);
	}

	.choice-btn.tone-neutral:hover:not(:disabled) {
		background: var(--surface-subtle);
	}

	.choice-top {
		width: 100%;
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
	}

	.choice-ne {
		font-size: 1.02rem;
		font-weight: 700;
		color: var(--ink-primary);
		line-height: 1.35;
	}

	.choice-en {
		font-size: 0.8rem;
		color: var(--ink-secondary);
		line-height: 1.35;
	}

	.choice-key {
		font-family: var(--font-mono);
		font-size: 0.74rem;
		font-weight: 700;
		padding: 0.1rem 0.4rem;
		border-radius: var(--radius-xs);
		background: var(--surface-subtle);
		border: 1px solid var(--border-subtle);
		color: var(--ink-muted);
		flex-shrink: 0;
	}

	.followup-box {
		padding: 1rem;
		border-radius: var(--radius-md);
		border: 1px solid var(--border-control);
		background: var(--surface-subtle);
	}

	.followup-head {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
		font-size: var(--type-ui);
		color: var(--ink-primary);
	}

	.deva-textarea {
		font-size: 1.15rem;
		line-height: 1.72;
	}

	.roman-textarea {
		font-size: 1.08rem;
		line-height: 1.55;
	}

	.grammar-details {
		border-top: 1px solid var(--border-subtle);
		padding-top: 0.65rem;
	}

	.grammar-details summary {
		cursor: pointer;
		font-size: 0.88rem;
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.grammar-body {
		padding-top: 0.65rem;
	}

	.comparison-card {
		padding: 1.1rem 1.25rem;
		border-radius: var(--radius-lg);
		border: 1px solid var(--border-control);
		background: var(--surface-elevated);
	}

	.comparison-col {
		padding: 0.85rem 1rem;
		border-radius: var(--radius-md);
		background: var(--surface-subtle);
	}

	.alt-cards {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 0.6rem;
	}

	.alt-card {
		display: flex;
		align-items: flex-start;
		gap: 0.75rem;
		min-height: 54px;
		padding: 0.85rem 1rem;
		border-radius: var(--radius-md);
		border: 1px solid var(--border-control);
		background: var(--surface-elevated);
		cursor: pointer;
		transition:
			border-color var(--dur-micro) var(--ease-out),
			background-color var(--dur-micro) var(--ease-out);
	}

	.alt-card.selected {
		border-color: var(--status-success);
		background: var(--status-success-bg);
	}

	.alt-card input[type='checkbox'] {
		margin-top: 0.35rem;
		width: 1.1rem;
		height: 1.1rem;
		accent-color: var(--accent-primary);
		flex-shrink: 0;
	}

	.alt-text {
		font-family: var(--font-display);
		font-size: 1.2rem;
		font-weight: 600;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.empty-state h3,
	.empty-state p {
		margin: 0;
	}

	.self-start {
		align-self: flex-start;
	}
</style>
