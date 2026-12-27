<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { page } from '$app/state';
	import { onMount, tick, untrack } from 'svelte';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import NepaliUnicodePhoneticPreview from '$lib/components/NepaliUnicodePhoneticPreview.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import RomanNepaliVerifyPanel from '$lib/components/translit/RomanNepaliVerifyPanel.svelte';
	import VoiceStudio from '$lib/components/voice/VoiceStudio.svelte';
	import VoiceVerifyPanel from '$lib/components/voice/VoiceVerifyPanel.svelte';
	import {
		ApiError,
		getFeatures,
		getMyPoints,
		getSession,
		listTasks,
		submit,
		type Features,
		type Points,
		type SessionUser,
		type TextMode
	} from '$lib/client/api';
	import {
		CC0_CONSENT_KEY,
		readSessionConsent,
		writeSessionConsent
	} from '$lib/client/sessionConsent';
	import engineManifest from '$lib/engine/generated/akshar-core.manifest.json';
	import { insertTextAtCursor } from '$lib/formHelpers';
	import { pickText } from '$lib/i18n';
	import {
		buildSubmissionInput,
		buildSubmissionPayload,
		createEmptyDraft,
		formatSubmissionFeedback,
		GAME_MODES,
		getModeSpec,
		isPhoneticQueryParam,
		isTextGameMode,
		parseTaskPayload,
		resolveInitialModeFromUrl,
		SENTENCE_ISSUE_CATEGORIES,
		SESSION_GOAL_DEFAULT,
		VOCAB_VERDICT_OPTIONS,
		type AnswerDraft,
		type GameModeId,
		type GameTask,
		type SentenceIssueCategory,
		type VocabVerdict
	} from '$lib/playground/modes';
	import {
		buildLegacySubmission,
		LEGACY_MODES,
		LEGACY_SENTENCE_TAGS,
		needsRomanizedForm
	} from '$lib/playground/legacy';
	import { getStarterTasksForMode } from '$lib/playground/starterTasks';
	import { usePreferences } from '$lib/preferences.svelte';
	import { REGION_OPTIONS } from '$lib/vocabTaxonomy';

	const prefs = usePreferences();
	const isNe = $derived(prefs.locale === 'ne');

	// Legacy `?tab=phonetic` / `?mode=phonetic` URL compatibility
	let showPhoneticPreview = $state<boolean>(
		untrack(() => isPhoneticQueryParam(page.url.searchParams))
	);

	// Active Language Lab game mode (A-H)
	let activeMode = $state<GameModeId>(
		untrack(() => resolveInitialModeFromUrl(page.url.searchParams))
	);

	$effect(() => {
		const params = page.url.searchParams;
		if (isPhoneticQueryParam(params)) {
			showPhoneticPreview = true;
			return;
		}
		const requestedMode = params.get('mode');
		if (requestedMode) {
			activeMode = resolveInitialModeFromUrl(params);
		}
	});

	// Account, feature flags & points state
	let features = $state<Features | null>(null);
	let sessionUser = $state<SessionUser | null>(null);
	let points = $state<Points | null>(null);
	let apiStatus = $state<'loading' | 'live' | 'practice'>('loading');

	// Session game state
	let sessionGoal = $state(SESSION_GOAL_DEFAULT);
	let sessionCompleted = $state(0);
	let sessionMilestoneReached = $state(false);
	let promptEpoch = $state(0);

	// Task queues per text mode
	let taskQueues = $state<Partial<Record<TextMode, GameTask[]>>>({});
	let taskIndices = $state<Partial<Record<TextMode, number>>>({});
	let loadingMode = $state(false);
	let queueExhausted = $state(false);

	// Current answer & submission UI state
	let draft = $state<AnswerDraft>(createEmptyDraft());
	let cc0Consent = $state(false);
	let turnstileToken = $state('');
	let turnstileResetKey = $state(0);
	let submitting = $state(false);
	let formError = $state('');
	let feedback = $state<{ tone: 'success' | 'info'; text: string; key: number } | null>(null);

	// Without the Language Lab API: whether the website's own database can still take answers.
	let legacyStorage = $state(false);
	let romanizedForm = $state('');
	let sentenceTag = $state<string>('everyday');

	// "Contribute your own": the person writes both the prompt and the answer.
	const emptyOwnPrompt = () => ({
		roman: '',
		devanagari: '',
		sourceLang: 'en',
		sourceText: '',
		observed: '',
		input: '',
		offered: '',
		original: '',
		word: ''
	});
	let ownMode = $state(false);
	let ownPrompt = $state(emptyOwnPrompt());

	// Input element references for DevanagariHelperStrip insertion
	let primaryInputEl = $state<HTMLInputElement | HTMLTextAreaElement | null>(null);
	let correctionInputEl = $state<HTMLInputElement | null>(null);
	let ownDevaInputEl = $state<HTMLInputElement | HTMLTextAreaElement | null>(null);
	let modeTabEls = $state<Record<string, HTMLButtonElement | null>>({});

	type OwnDevaField = 'devanagari' | 'observed' | 'offered' | 'word' | 'sourceText' | 'original';
	const activeOwnDevaField = $derived.by<OwnDevaField | null>(() => {
		if (!ownMode) return null;
		switch (activeMode) {
			case 'reverse_transliteration':
				return 'devanagari';
			case 'word_correction':
				return 'observed';
			case 'best_suggestion':
				return 'offered';
			case 'vocabulary_verify':
				return 'word';
			case 'translation':
				return ownPrompt.sourceLang === 'ne' ? 'sourceText' : null;
			case 'sentence_improvement':
				return 'original';
			default:
				return null;
		}
	});

	const activeSpec = $derived(getModeSpec(activeMode));
	const currentTextMode = $derived<TextMode | null>(isTextGameMode(activeMode) ? activeMode : null);
	const currentQueue = $derived<GameTask[]>(
		currentTextMode ? (taskQueues[currentTextMode] ?? []) : []
	);
	const currentIndex = $derived<number>(currentTextMode ? (taskIndices[currentTextMode] ?? 0) : 0);
	const currentTask = $derived<GameTask | null>(
		currentQueue.length > 0 && currentIndex < currentQueue.length
			? currentQueue[currentIndex]
			: null
	);
	const ownTask = $derived.by<GameTask | null>(() => {
		if (!currentTextMode) return null;
		const offered = [...new Set(ownPrompt.offered.split(/[,\n]+/).map((o) => o.trim()))];
		return {
			id: '',
			mode: currentTextMode,
			payload: { ...ownPrompt, offered: offered.filter(Boolean).slice(0, 10) },
			variety: null,
			engineVersion: null,
			datasetVersion: null,
			isStarter: false
		};
	});
	/** What is being answered: the queued prompt, or the person's own. */
	const activeTask = $derived<GameTask | null>(ownMode ? ownTask : currentTask);
	const parsedPrompt = $derived(activeTask ? parseTaskPayload(activeTask) : null);

	const legacyActive = $derived(
		apiStatus === 'practice' &&
			legacyStorage &&
			currentTextMode !== null &&
			LEGACY_MODES.has(currentTextMode)
	);
	/** Submit stores the answer somewhere, instead of being practice only. */
	const storesAnswer = $derived(
		legacyActive || (apiStatus === 'live' && activeTask !== null && !activeTask.isStarter)
	);
	const canContribute = $derived(legacyActive || apiStatus === 'live');

	const progressRatio = $derived(Math.min(1, sessionCompleted / Math.max(1, sessionGoal)));

	const varietyRegions = REGION_OPTIONS.filter((r) => r.group === 'variety');
	const provinceRegions = REGION_OPTIONS.filter((r) => r.group === 'province');

	const turnstileSiteKey = $derived<string>(
		legacyActive
			? (page.data.siteConfig?.turnstileSiteKey ?? '')
			: (features?.turnstileSiteKey ?? '')
	);
	const needsTurnstile = $derived(
		(legacyActive || (apiStatus === 'live' && !sessionUser)) && Boolean(turnstileSiteKey)
	);

	function isApiUnavailableError(error: unknown): boolean {
		if (error instanceof ApiError) {
			return (
				error.status === 0 ||
				error.status === 404 ||
				error.status === 502 ||
				error.status === 503 ||
				error.status === 504
			);
		}
		return true;
	}

	/** Sends nothing: it only asks whether the older endpoints have a database behind them. */
	async function probeLegacyStorage() {
		try {
			const response = await fetch('/api/health');
			legacyStorage = response.ok && (await response.json()).storage === 'postgres';
		} catch {
			legacyStorage = false;
		}
	}

	function seedStarterQueue(mode: TextMode) {
		taskQueues = { ...taskQueues, [mode]: getStarterTasksForMode(mode) };
		taskIndices = { ...taskIndices, [mode]: 0 };
		queueExhausted = false;
	}

	async function loadTasksForMode(mode: TextMode, forceReload = false) {
		if (!forceReload && (taskQueues[mode]?.length ?? 0) > 0) {
			queueExhausted = (taskIndices[mode] ?? 0) >= (taskQueues[mode]?.length ?? 0);
			return;
		}
		loadingMode = true;
		queueExhausted = false;
		formError = '';

		if (apiStatus === 'practice') {
			seedStarterQueue(mode);
			loadingMode = false;
			return;
		}

		try {
			const response = await listTasks(mode, undefined, 12);
			apiStatus = 'live';
			if (response.tasks.length > 0) {
				const liveTasks: GameTask[] = response.tasks.map((t) => ({ ...t, isStarter: false }));
				taskQueues = { ...taskQueues, [mode]: liveTasks };
				taskIndices = { ...taskIndices, [mode]: 0 };
				queueExhausted = false;
			} else {
				taskQueues = { ...taskQueues, [mode]: [] };
				taskIndices = { ...taskIndices, [mode]: 0 };
				queueExhausted = true;
			}
		} catch (error) {
			if (isApiUnavailableError(error)) {
				await probeLegacyStorage();
				apiStatus = 'practice';
				seedStarterQueue(mode);
			} else {
				seedStarterQueue(mode);
				formError =
					error instanceof ApiError
						? error.message
						: pickText(
								prefs.locale,
								'Could not load tasks right now. Switched to local practice prompts.',
								'अहिले कार्य लोड हुन सकेन। स्थानीय अभ्यास प्रश्नहरू देखाइएको छ।'
							);
			}
		} finally {
			loadingMode = false;
		}
	}

	async function bootstrap() {
		const [featRes, sessRes] = await Promise.allSettled([getFeatures(), getSession()]);

		if (featRes.status === 'fulfilled' && featRes.value.accounts !== false) {
			features = featRes.value;
			apiStatus = 'live';
		} else if (featRes.status === 'fulfilled' || isApiUnavailableError(featRes.reason)) {
			await probeLegacyStorage();
			apiStatus = 'practice';
		}

		if (sessRes.status === 'fulfilled') {
			sessionUser = sessRes.value.user;
			if (sessRes.value.user) {
				try {
					points = await getMyPoints();
				} catch {
					// Keep session active even if points ledger fails to load.
				}
			}
		}

		if (currentTextMode) {
			await loadTasksForMode(currentTextMode);
		}
	}

	onMount(() => {
		cc0Consent = readSessionConsent(CC0_CONSENT_KEY);
		void bootstrap();
	});

	async function selectMode(next: GameModeId) {
		if (activeMode === next) return;
		activeMode = next;
		draft = createEmptyDraft();
		formError = '';
		queueExhausted = false;
		ownMode = false;
		ownPrompt = emptyOwnPrompt();
		romanizedForm = '';
		promptEpoch += 1;
		if (isTextGameMode(next)) {
			await loadTasksForMode(next);
		}
	}

	function handleModeTabKeydown(event: KeyboardEvent, index: number) {
		let targetIndex: number | null = null;
		if (event.key === 'ArrowRight') targetIndex = (index + 1) % GAME_MODES.length;
		else if (event.key === 'ArrowLeft')
			targetIndex = (index - 1 + GAME_MODES.length) % GAME_MODES.length;
		else if (event.key === 'Home') targetIndex = 0;
		else if (event.key === 'End') targetIndex = GAME_MODES.length - 1;

		if (targetIndex === null) return;
		event.preventDefault();
		const targetMode = GAME_MODES[targetIndex];
		void selectMode(targetMode.id);
		modeTabEls[targetMode.id]?.focus();
	}

	function toggleOwnMode(on: boolean) {
		ownMode = on;
		ownPrompt = emptyOwnPrompt();
		draft = createEmptyDraft();
		romanizedForm = '';
		formError = '';
		promptEpoch += 1;
	}

	function advanceTask(mode: TextMode) {
		const queue = taskQueues[mode] ?? [];
		const nextIdx = (taskIndices[mode] ?? 0) + 1;
		draft = createEmptyDraft();
		romanizedForm = '';
		formError = '';
		promptEpoch += 1;

		// Writing one's own stays open for the next entry; the queue keeps its place.
		if (ownMode) {
			ownPrompt = emptyOwnPrompt();
			return;
		}

		if (nextIdx < queue.length) {
			taskIndices = { ...taskIndices, [mode]: nextIdx };
			queueExhausted = false;
			return;
		}

		if (queue[0]?.isStarter) {
			// Cycle practice prompts smoothly so practice never stalls.
			taskIndices = { ...taskIndices, [mode]: 0 };
			queueExhausted = false;
			return;
		}

		taskIndices = { ...taskIndices, [mode]: nextIdx };
		queueExhausted = true;
	}

	function handleSkip() {
		if (!currentTextMode || submitting) return;
		feedback = {
			tone: 'info',
			text: pickText(prefs.locale, 'Skipped to the next prompt.', 'अर्को प्रश्नमा सारियो।'),
			key: Date.now()
		};
		advanceTask(currentTextMode);
	}

	function recordSessionCompletion() {
		sessionCompleted += 1;
		if (sessionCompleted === sessionGoal) {
			sessionMilestoneReached = true;
		}
	}

	async function refreshPoints() {
		if (!sessionUser) return;
		try {
			points = await getMyPoints();
		} catch {
			// Keep existing points snapshot if refresh fails.
		}
	}

	function startAnotherRound() {
		sessionGoal += SESSION_GOAL_DEFAULT;
		sessionMilestoneReached = false;
	}

	function resetTurnstile() {
		if (!needsTurnstile) return;
		turnstileToken = '';
		turnstileResetKey += 1;
	}

	/** The older endpoints, for a deployment without the Language Lab API. */
	async function submitLegacy(mode: TextMode, payload: Record<string, unknown>) {
		const request = buildLegacySubmission({
			mode,
			payload,
			romanizedForm,
			sentenceTag,
			turnstileToken: needsTurnstile ? turnstileToken : undefined
		});
		if (!request.ok) {
			formError = pickText(prefs.locale, request.errorEn, request.errorNe);
			return;
		}

		submitting = true;
		try {
			const response = await fetch(request.url, {
				method: 'POST',
				headers: { 'content-type': 'application/json' },
				credentials: 'same-origin',
				body: JSON.stringify(request.body)
			});
			const result: { ok?: boolean; errors?: string[] } = await response.json().catch(() => ({}));
			if (!response.ok || !result.ok) {
				formError =
					result.errors?.[0] ??
					pickText(prefs.locale, 'The answer could not be saved.', 'उत्तर सुरक्षित गर्न सकिएन।');
				return;
			}
			recordSessionCompletion();
			feedback = {
				tone: 'success',
				text: pickText(
					prefs.locale,
					'Saved to the community review queue.',
					'सामुदायिक समीक्षा लाममा सुरक्षित भयो।'
				),
				key: Date.now()
			};
			advanceTask(mode);
		} catch {
			formError = pickText(
				prefs.locale,
				'You appear to be offline. Your answer is still here.',
				'तपाईं अफलाइन हुनुहुन्छ जस्तो छ। तपाईंको उत्तर यहीँ सुरक्षित छ।'
			);
		} finally {
			resetTurnstile();
			submitting = false;
		}
	}

	async function handleSubmit() {
		if (!currentTextMode || !activeTask || submitting) return;
		formError = '';

		const built = buildSubmissionPayload(currentTextMode, activeTask, draft);
		if (!built.ok) {
			formError = pickText(prefs.locale, built.errorEn, built.errorNe);
			return;
		}

		// Practice: nothing would store this answer.
		if (!storesAnswer) {
			recordSessionCompletion();
			feedback = {
				tone: 'success',
				text: formatSubmissionFeedback(prefs.locale, {
					merged: false,
					pointsPending: 0,
					isPractice: true
				}),
				key: Date.now()
			};
			advanceTask(currentTextMode);
			return;
		}

		// Anything that is stored needs explicit CC0-1.0 consent
		if (!cc0Consent) {
			formError = pickText(
				prefs.locale,
				'Please confirm the CC0-1.0 public domain dedication checkbox before submitting.',
				'पठाउनुअघि कृपया CC0-1.0 सार्वजनिक समर्पण सहमति बक्समा चिह्न लगाउनुहोस्।'
			);
			return;
		}

		if (needsTurnstile && !turnstileToken) {
			formError = pickText(
				prefs.locale,
				'Please complete the anti-spam verification before submitting.',
				'पठाउनुअघि कृपया स्पाम-रोकथाम प्रमाणीकरण पूरा गर्नुहोस्।'
			);
			return;
		}

		if (legacyActive) {
			await submitLegacy(currentTextMode, built.payload);
			return;
		}

		submitting = true;
		try {
			const input = buildSubmissionInput({
				mode: currentTextMode,
				task: activeTask,
				payload: built.payload,
				cc0Consent: true,
				engineVersion: engineManifest.engineVersion,
				turnstileToken: needsTurnstile ? turnstileToken : undefined
			});
			const response = await submit(input);
			recordSessionCompletion();
			resetTurnstile();

			if (points && response.pointsPending > 0) {
				points = {
					...points,
					balances: {
						...points.balances,
						pending: points.balances.pending + response.pointsPending
					}
				};
			}

			feedback = {
				tone: 'success',
				text: formatSubmissionFeedback(prefs.locale, {
					merged: response.merged,
					pointsPending: response.pointsPending
				}),
				key: Date.now()
			};
			advanceTask(currentTextMode);
		} catch (error) {
			if (error instanceof ApiError) {
				if (isApiUnavailableError(error)) {
					// The prompt and the answer stay as they are, so nothing written is lost.
					if (error.status !== 0) await probeLegacyStorage();
					if (error.status !== 0 && legacyStorage && LEGACY_MODES.has(currentTextMode)) {
						apiStatus = 'practice';
						formError = pickText(
							prefs.locale,
							'The Language Lab API is unreachable. Press Submit again to send this to the website database.',
							'भाषा ल्याब API सम्पर्कमा छैन। वेबसाइटको डाटाबेसमा पठाउन फेरि पठाउनुहोस् थिच्नुहोस्।'
						);
					} else {
						formError = pickText(
							prefs.locale,
							'The Language Lab API is unreachable. Your answer is still here; try again shortly.',
							'भाषा ल्याब API सम्पर्कमा छैन। तपाईंको उत्तर यहीँ छ; केही बेरमा फेरि प्रयास गर्नुहोस्।'
						);
					}
				} else if (error.status === 429 && error.retryAfter) {
					formError = pickText(
						prefs.locale,
						`Too many requests. Please wait ${error.retryAfter} seconds and try again.`,
						`धेरै अनुरोध भयो। कृपया ${error.retryAfter} सेकेन्ड पर्खेर फेरि प्रयास गर्नुहोस्।`
					);
				} else {
					formError = error.errors[0] ?? error.message;
				}
			} else {
				formError = pickText(
					prefs.locale,
					'Submission could not be completed. Please try again.',
					'योगदान पठाउन सकिएन। कृपया फेरि प्रयास गर्नुहोस्।'
				);
			}
			resetTurnstile();
		} finally {
			submitting = false;
		}
	}

	// IME-safe Enter handling for single-line inputs (preventDefault before composition guard).
	function handleSingleLineKeydown(event: KeyboardEvent) {
		if (event.key !== 'Enter') return;
		if (event.shiftKey || event.ctrlKey || event.metaKey || event.altKey) return;
		event.preventDefault();
		if (event.isComposing || event.keyCode === 229 || event.repeat) return;
		void handleSubmit();
	}

	// IME-safe Ctrl/Cmd+Enter for multi-line textareas (plain Enter keeps natural newlines).
	function handleTextareaKeydown(event: KeyboardEvent) {
		if (event.key !== 'Enter' || (!event.ctrlKey && !event.metaKey)) return;
		event.preventDefault();
		if (event.isComposing || event.keyCode === 229 || event.repeat) return;
		void handleSubmit();
	}

	async function insertIntoPrimary(char: string) {
		const res = insertTextAtCursor(primaryInputEl, draft.text, char);
		draft = { ...draft, text: res.value };
		formError = '';
		await tick();
		if (primaryInputEl) {
			primaryInputEl.focus();
			primaryInputEl.setSelectionRange(res.nextCaret, res.nextCaret);
		}
	}

	async function replacePrimary(text: string) {
		draft = { ...draft, text };
		formError = '';
		await tick();
		if (primaryInputEl) {
			primaryInputEl.focus();
			primaryInputEl.setSelectionRange(text.length, text.length);
		}
	}

	async function insertIntoCorrection(char: string) {
		const res = insertTextAtCursor(correctionInputEl, draft.correction, char);
		draft = { ...draft, correction: res.value };
		formError = '';
		await tick();
		if (correctionInputEl) {
			correctionInputEl.focus();
			correctionInputEl.setSelectionRange(res.nextCaret, res.nextCaret);
		}
	}

	async function replaceCorrection(text: string) {
		draft = { ...draft, correction: text };
		formError = '';
		await tick();
		if (correctionInputEl) {
			correctionInputEl.focus();
			correctionInputEl.setSelectionRange(text.length, text.length);
		}
	}

	async function insertIntoOwnDeva(text: string) {
		const field = activeOwnDevaField;
		if (!field) return;
		const res = insertTextAtCursor(ownDevaInputEl, ownPrompt[field], text);
		ownPrompt = { ...ownPrompt, [field]: res.value };
		formError = '';
		await tick();
		if (ownDevaInputEl) {
			ownDevaInputEl.focus();
			ownDevaInputEl.setSelectionRange(res.nextCaret, res.nextCaret);
		}
	}

	async function replaceOwnDeva(text: string) {
		const field = activeOwnDevaField;
		if (!field) return;
		ownPrompt = { ...ownPrompt, [field]: text };
		formError = '';
		await tick();
		if (ownDevaInputEl) {
			ownDevaInputEl.focus();
			ownDevaInputEl.setSelectionRange(text.length, text.length);
		}
	}

	function toggleSentenceCategory(category: SentenceIssueCategory) {
		const exists = draft.categories.includes(category);
		draft = {
			...draft,
			categories: exists
				? draft.categories.filter((c) => c !== category)
				: [...draft.categories, category]
		};
	}

	function selectSuggestionOption(value: string | null, isNone: boolean) {
		draft = {
			...draft,
			selectedSuggestion: isNone ? null : value,
			noneFit: isNone
		};
		formError = '';
	}

	function handleSuggestionKeydown(event: KeyboardEvent, index: number, offered: string[]) {
		const total = offered.length + 1; // +1 for "None of these"
		let next: number | null = null;
		if (event.key === 'ArrowRight' || event.key === 'ArrowDown') next = (index + 1) % total;
		else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp')
			next = (index - 1 + total) % total;
		else if (event.key === 'Home') next = 0;
		else if (event.key === 'End') next = total - 1;

		if (next === null) return;
		event.preventDefault();
		if (next === offered.length) {
			selectSuggestionOption(null, true);
		} else {
			selectSuggestionOption(offered[next], false);
		}
		const group = (event.currentTarget as HTMLElement).closest('[role="radiogroup"]');
		const radios = group?.querySelectorAll<HTMLButtonElement>('[role="radio"]');
		radios?.[next]?.focus();
	}

	function selectVocabVerdict(verdict: VocabVerdict) {
		draft = {
			...draft,
			verdict,
			correction: verdict === 'misspelling' ? draft.correction : '',
			region: verdict === 'regional' ? draft.region : ''
		};
		formError = '';
	}

	function handleVerdictKeydown(event: KeyboardEvent, index: number) {
		const total = VOCAB_VERDICT_OPTIONS.length;
		let next: number | null = null;
		if (event.key === 'ArrowRight' || event.key === 'ArrowDown') next = (index + 1) % total;
		else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp')
			next = (index - 1 + total) % total;
		else if (event.key === 'Home') next = 0;
		else if (event.key === 'End') next = total - 1;

		if (next === null) return;
		event.preventDefault();
		selectVocabVerdict(VOCAB_VERDICT_OPTIONS[next].id);
		const group = (event.currentTarget as HTMLElement).closest('[role="radiogroup"]');
		const radios = group?.querySelectorAll<HTMLButtonElement>('[role="radio"]');
		radios?.[next]?.focus();
	}

	function copyOriginalSentence() {
		if (!parsedPrompt?.original) return;
		draft = { ...draft, text: parsedPrompt.original };
		formError = '';
		primaryInputEl?.focus();
	}

	function formatNumber(n: number): string {
		try {
			return new Intl.NumberFormat(isNe ? 'ne-NP' : 'en-US').format(n);
		} catch {
			return String(n);
		}
	}
</script>

<svelte:head>
	<title>
		{pickText(
			prefs.locale,
			'Language Lab Playground | Akshar (अक्षर)',
			'भाषा अभ्यास प्रयोगशाला | अक्षर (Akshar)'
		)}
	</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Play eight focused Nepali language challenges: transliteration, reverse spelling, translation, word correction, suggestion ranking, sentence polish, vocabulary verification, and Voice Lab.',
			'आठवटा लक्षित नेपाली भाषा अभ्यास खेल्नुहोस्: रोमनाइज्ड रूपान्तरण, उल्टो रूपान्तरण, अनुवाद, शब्द सुधार, उत्कृष्ट सुझाव, वाक्य सुधार, शब्द जाँच र स्वर प्रयोगशाला।'
		)}
	/>
</svelte:head>

<div class="lab-shell">
	{#if showPhoneticPreview}
		<section class="container phonetic-compat stack-md">
			<div class="compat-bar">
				<div class="compat-copy">
					<h1>
						{pickText(
							prefs.locale,
							'Direct Nepali Unicode Phonetic Preview',
							'प्रत्यक्ष नेपाली युनिकोड ध्वन्यात्मक परीक्षण'
						)}
					</h1>
					<p>
						{pickText(
							prefs.locale,
							'Try the 60-key Direct Unicode Phonetic layout here, switch to the Language Lab game, or open the full six-layout Akshar keyboard.',
							'यहाँ ६०-कुञ्जी प्रत्यक्ष युनिकोड ध्वन्यात्मक लेआउट चलाउनुहोस्, भाषा अभ्यास खेलमा जानुहोस्, वा पूर्ण ६-लेआउट अक्षर किबोर्ड खोल्नुहोस्।'
						)}
					</p>
				</div>
				<div class="compat-actions">
					<button
						type="button"
						class="btn btn-primary btn-sm"
						onclick={() => (showPhoneticPreview = false)}
					>
						{pickText(prefs.locale, 'Open Language Lab Game', 'भाषा अभ्यास खेल खोल्नुहोस्')}
					</button>
					<a href="/keyboard" class="btn btn-outline btn-sm">
						{pickText(prefs.locale, 'All 6 Keyboard Layouts', 'सबै ६ किबोर्ड लेआउट')}
					</a>
				</div>
			</div>

			<NepaliUnicodePhoneticPreview />
		</section>
	{:else}
		<section class="workspace-top">
			<div class="container top-grid">
				<div class="title-block">
					<h1>{pickText(prefs.locale, 'Nepali Language Lab', 'नेपाली भाषा अभ्यास')}</h1>
					<p class="subtitle">
						{pickText(
							prefs.locale,
							'Short, focused Nepali language rounds. Every verified answer strengthens open Nepali datasets.',
							'छोटा र लक्षित नेपाली भाषा अभ्यासहरू। हरेक प्रमाणित उत्तरले खुला नेपाली भाषा तथ्याङ्क बलियो बनाउँछ।'
						)}
					</p>
				</div>

				<div class="hud-strip" aria-label={pickText(prefs.locale, 'Session progress and points', 'सत्र प्रगति र अङ्क')}>
					<div class="hud-progress">
						<div class="hud-row">
							<span class="hud-label">
								{pickText(prefs.locale, 'Session goal', 'सत्र लक्ष्य')}
							</span>
							<strong class="hud-metric tabular">
								{formatNumber(sessionCompleted)} / {formatNumber(sessionGoal)}
							</strong>
						</div>
						<div
							class="progress-track"
							role="progressbar"
							aria-label={pickText(prefs.locale, 'Session progress', 'सत्र प्रगति')}
							aria-valuemin={0}
							aria-valuemax={sessionGoal}
							aria-valuenow={Math.min(sessionCompleted, sessionGoal)}
						>
							<div
								class="progress-fill"
								style:transform={`scaleX(${progressRatio})`}
							></div>
						</div>
					</div>

					<div class="hud-divider" aria-hidden="true"></div>

					{#if sessionUser}
						<div class="hud-scores">
							<div class="score-cell">
								<span class="hud-label">{pickText(prefs.locale, 'Pending', 'प्रतीक्षारत')}</span>
								<strong class="hud-metric tabular">
									{formatNumber(points?.balances.pending ?? 0)}
								</strong>
							</div>
							<div class="score-cell">
								<span class="hud-label">{pickText(prefs.locale, 'Verified', 'प्रमाणित')}</span>
								<strong class="hud-metric verified tabular">
									{formatNumber(points?.balances.verified ?? 0)}
								</strong>
							</div>
							<div class="score-cell">
								<span class="hud-label">{pickText(prefs.locale, 'Streak', 'निरन्तरता')}</span>
								<strong class="hud-metric tabular">
									{formatNumber(points?.streak.current ?? 0)}{pickText(prefs.locale, 'd', ' दि')}
								</strong>
							</div>
							<a href="/profile" class="hud-link">
								{pickText(prefs.locale, 'Profile', 'प्रोफाइल')}
							</a>
						</div>
					{:else}
						<div class="hud-guest">
							<span class="hud-guest-text">
								{pickText(
									prefs.locale,
									'Playing as guest. Contributions stay open without an account.',
									'अतिथिका रूपमा अभ्यास गर्दै। खाता बिना पनि योगदान खुला छ।'
								)}
							</span>
							{#if features?.accounts}
								<a href="/signin" class="hud-link">
									{pickText(
										prefs.locale,
										'Sign in for points and badges',
										'अङ्क र ब्याजका लागि साइन इन'
									)}
								</a>
							{/if}
						</div>
					{/if}
				</div>
			</div>
		</section>

		<section class="container mode-nav-section">
			<div class="mode-bar-header">
				<div
					class="mode-tablist"
					role="tablist"
					aria-label={pickText(prefs.locale, 'Language Lab game modes', 'भाषा अभ्यासका प्रकारहरू')}
				>
					{#each GAME_MODES as mode, idx (mode.id)}
						<button
							type="button"
							role="tab"
							id={`mode-tab-${mode.id}`}
							aria-selected={activeMode === mode.id}
							aria-controls="lab-game-stage"
							tabindex={activeMode === mode.id ? 0 : -1}
							class="mode-pill"
							class:active={activeMode === mode.id}
							bind:this={modeTabEls[mode.id]}
							onclick={() => void selectMode(mode.id)}
							onkeydown={(e) => handleModeTabKeydown(e, idx)}
						>
							<span class="mode-icon" aria-hidden="true">
								{#if mode.icon === 'transliteration'}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><path d="M4 18 9 6l5 12M6 14h6M16 7h4M18 7v11M15 11h5" /></svg
									>
								{:else if mode.icon === 'reverse'}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><path d="M17 4l4 4-4 4M21 8H7M7 20l-4-4 4-4M3 16h14" /></svg
									>
								{:else if mode.icon === 'translation'}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><path d="M4 5h9M8.5 3v2M6 5c0 4 2 7 6 9M11 5c-1 4-4 7-7 9M14 19l3.5-9L21 19M15.2 16h4.6" /></svg
									>
								{:else if mode.icon === 'correction'}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><path d="M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z" /></svg
									>
								{:else if mode.icon === 'suggestion'}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><rect x="3" y="4" width="18" height="5" rx="1.5" /><rect x="3" y="12" width="18" height="8" rx="1.5" /><path d="m8 16 2 2 4-4" /></svg
									>
								{:else if mode.icon === 'sentence'}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><path d="M4 7h16M4 12h12M4 17h8M17 15l2 2 3-3" /></svg
									>
								{:else if mode.icon === 'vocabulary'}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><path d="M12 3l7 3v5c0 4.5-3 8.5-7 10-4-1.5-7-5.5-7-10V6l7-3Z" /><path d="m9 12 2 2 4-4" /></svg
									>
								{:else if mode.icon === 'voice_verify'}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><path d="M4 13a8 8 0 0 1 16 0" /><rect x="3" y="13" width="4" height="7" rx="1.5" /><rect x="17" y="13" width="4" height="7" rx="1.5" /><path d="m9.5 16.5 2 2 3.5-4" /></svg
									>
								{:else if mode.icon === 'roman_nepali_verify'}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><path d="M4 7h6M7 7v10M14 7h6M14 12h6M14 17l2 2 4-4" /></svg
									>
								{:else}
									<svg viewBox="0 0 24 24" width="18" height="18"
										><rect x="9" y="3" width="6" height="11" rx="3" /><path d="M5 11a7 7 0 0 0 14 0M12 18v3M8 21h8" /></svg
									>
								{/if}
							</span>
							<span class="mode-code" aria-hidden="true">{mode.code}</span>
							<span class="mode-name">{pickText(prefs.locale, mode.shortEn, mode.shortNe)}</span>
						</button>
					{/each}
				</div>

				<a href="/keyboard" class="keyboard-link">
					{pickText(prefs.locale, 'Free typing keyboard', 'स्वतन्त्र टाइपिङ किबोर्ड')}
				</a>
			</div>
		</section>

		<section class="container stage-section">
			{#if activeMode !== 'voice_prompt' && activeMode !== 'voice_verify' && activeMode !== 'roman_nepali_verify' && (apiStatus === 'practice' || (activeTask?.isStarter && apiStatus === 'live'))}
				<div class="practice-banner" role="status">
					<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
						<circle cx="12" cy="12" r="9" />
						<path d="M12 8v5M12 16.5h.01" />
					</svg>
					<span>
						{#if legacyActive}
							{pickText(
								prefs.locale,
								'The Language Lab API is not running here. What you submit in this mode is saved to the website database under CC0-1.0 and reviewed before use.',
								'यहाँ भाषा ल्याब API चलिरहेको छैन। यस विधामा तपाईंले पठाएको कुरा CC0-1.0 अन्तर्गत वेबसाइटको डाटाबेसमा सुरक्षित हुन्छ र प्रयोगअघि समीक्षा गरिन्छ।'
							)}
						{:else if apiStatus === 'live'}
							{pickText(
								prefs.locale,
								'Local practice prompts: answers to these are not sent.',
								'स्थानीय अभ्यास प्रश्न: यिनका उत्तर पठाइँदैनन्।'
							)}
						{:else if legacyStorage}
							{pickText(
								prefs.locale,
								'This mode needs the Language Lab API, which is not running here. Answers are practice only and are not sent.',
								'यस विधालाई भाषा ल्याब API चाहिन्छ, जुन यहाँ चलिरहेको छैन। उत्तर अभ्यासका लागि मात्र हुन् र पठाइँदैनन्।'
							)}
						{:else}
							{pickText(
								prefs.locale,
								'Practice mode: the submission service is unavailable, so answers are not sent.',
								'अभ्यास मोड: योगदान सेवा उपलब्ध छैन, त्यसैले उत्तर पठाइँदैनन्।'
							)}
						{/if}
					</span>
				</div>
			{/if}

			{#if sessionMilestoneReached}
				<div class="milestone-banner" role="status" aria-live="polite">
					<div class="milestone-copy">
						<strong>
							{pickText(
								prefs.locale,
								`Session goal reached: ${formatNumber(sessionCompleted)} rounds completed.`,
								`सत्र लक्ष्य पूरा भयो: ${formatNumber(sessionCompleted)} अभ्यास सम्पन्न।`
							)}
						</strong>
						<span>
							{pickText(
								prefs.locale,
								'Great focus. Keep going with another round whenever you are ready.',
								'उत्कृष्ट प्रयास। तयार हुँदा अर्को चरण जारी राख्न सक्नुहुन्छ।'
							)}
						</span>
					</div>
					<button type="button" class="btn btn-outline btn-sm" onclick={startAnotherRound}>
						{pickText(prefs.locale, 'Continue next 8 rounds', 'अर्को ८ अभ्यास जारी राख्नुहोस्')}
					</button>
				</div>
			{/if}

			<div
				id="lab-game-stage"
				class="game-stage"
				role="tabpanel"
				aria-labelledby={`mode-tab-${activeMode}`}
			>
				<div class="stage-head">
					<div class="stage-title-group">
						<h2>{pickText(prefs.locale, activeSpec.titleEn, activeSpec.titleNe)}</h2>
						<p class="stage-instruction">
							{pickText(prefs.locale, activeSpec.instructionEn, activeSpec.instructionNe)}
						</p>
					</div>
					<div class="stage-meta">
						{#if currentTask && !ownMode && activeMode !== 'voice_prompt' && activeMode !== 'voice_verify' && activeMode !== 'roman_nepali_verify'}
							<span class="meta-pill tabular">
								{pickText(
									prefs.locale,
									`Prompt ${formatNumber(currentIndex + 1)} of ${formatNumber(currentQueue.length)}`,
									`प्रश्न ${formatNumber(currentIndex + 1)} / ${formatNumber(currentQueue.length)}`
								)}
							</span>
						{/if}
						<span class="meta-pill tabular">
							{pickText(
								prefs.locale,
								`+${activeSpec.basePoints} pts when accepted`,
								`स्वीकृत हुँदा +${formatNumber(activeSpec.basePoints)} अङ्क`
							)}
						</span>
					</div>
				</div>

				<div class="feedback-slot" aria-live="polite" aria-atomic="true">
					{#if feedback}
						{#key feedback.key}
							<div class={`feedback-toast ${feedback.tone}`}>
								<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
									{#if feedback.tone === 'success'}
										<path d="m5 13 4 4L19 7" />
									{:else}
										<path d="M5 12h14M13 6l6 6-6 6" />
									{/if}
								</svg>
								<span>{feedback.text}</span>
							</div>
						{/key}
					{/if}
				</div>

				{#if activeMode === 'voice_prompt'}
					<VoiceStudio
						locale={prefs.locale}
						{features}
						user={sessionUser}
						returnTo="/playground?mode=voice_prompt"
						onSubmitted={(ev) => {
							recordSessionCompletion();
							feedback = {
								tone: 'success',
								text:
									ev.pointsPending > 0
										? pickText(
												prefs.locale,
												`Voice recording submitted (+${ev.pointsPending} pending points).`,
												`आवाज रेकर्डिङ पठाइयो (+${formatNumber(ev.pointsPending)} प्रतीक्षारत अङ्क)।`
											)
										: pickText(
												prefs.locale,
												'Voice recording submitted for community verification.',
												'आवाज रेकर्डिङ सामुदायिक प्रमाणीकरणका लागि पठाइयो।'
											),
								key: Date.now()
							};
							void refreshPoints();
						}}
						onSignedOut={() => {
							sessionUser = null;
							points = null;
						}}
						onCollectionClosed={() => {
							if (features) features = { ...features, voice: { collection: false } };
						}}
						onSwitchToVerify={() => void selectMode('voice_verify')}
					/>
				{:else if activeMode === 'voice_verify'}
					<VoiceVerifyPanel
						locale={prefs.locale}
						{features}
						user={sessionUser}
						onVerified={(ev) => {
							if (ev.verdict !== 'skip') {
								recordSessionCompletion();
								void refreshPoints();
							}
						}}
						onSignedOut={() => {
							sessionUser = null;
							points = null;
						}}
						onSwitchToRecord={() => void selectMode('voice_prompt')}
					/>
				{:else if activeMode === 'roman_nepali_verify'}
					<RomanNepaliVerifyPanel
						locale={prefs.locale}
						{features}
						user={sessionUser}
						onSubmitted={(ev) => {
							if (ev.verdict !== 'skip') {
								recordSessionCompletion();
								void refreshPoints();
							}
						}}
						onSignedOut={() => {
							sessionUser = null;
							points = null;
						}}
					/>
				{:else if loadingMode}
					<div class="stage-empty" role="status" aria-live="polite">
						{pickText(prefs.locale, 'Loading next prompt...', 'अर्को प्रश्न लोड हुँदैछ...')}
					</div>
				{:else if !activeTask || !parsedPrompt || (!ownMode && queueExhausted)}
					<div class="stage-empty">
						<h3>
							{pickText(
								prefs.locale,
								'You have finished all open prompts in this mode.',
								'यस विधाका सबै खुला प्रश्नहरू पूरा गर्नुभयो।'
							)}
						</h3>
						<p>
							{pickText(
								prefs.locale,
								'Try another mode above, check for fresh prompts, or run local practice prompts.',
								'माथिबाट अर्को विधा छान्नुहोस्, नयाँ प्रश्न जाँच गर्नुहोस् वा स्थानीय अभ्यास सुरु गर्नुहोस्।'
							)}
						</p>
						<div class="empty-actions">
							{#if canContribute}
								<button type="button" class="btn btn-primary" onclick={() => toggleOwnMode(true)}>
									{pickText(prefs.locale, 'Contribute your own', 'आफ्नै योगदान लेख्नुहोस्')}
								</button>
							{/if}
							<button
								type="button"
								class="btn btn-outline"
								onclick={() => currentTextMode && void loadTasksForMode(currentTextMode, true)}
							>
								{pickText(prefs.locale, 'Check for more prompts', 'थप प्रश्न खोज्नुहोस्')}
							</button>
							<button
								type="button"
								class="btn btn-outline"
								onclick={() => currentTextMode && seedStarterQueue(currentTextMode)}
							>
								{pickText(prefs.locale, 'Play local practice set', 'स्थानीय अभ्यास खेल्नुहोस्')}
							</button>
						</div>
					</div>
				{:else}
					{#key `${activeMode}-${ownMode ? 'own' : activeTask.id}-${promptEpoch}`}
						<div class="prompt-flow">
							<!-- Prompt Display Well -->
							<div class="prompt-well">
								{#if ownMode}
									<div class="stack-sm own-prompt">
										{#if activeMode === 'transliteration'}
											<div class="form-field">
												<label for="own-roman">{pickText(prefs.locale, 'Your Romanized text', 'तपाईंको रोमनाइज्ड पाठ')}</label>
												<input id="own-roman" type="text" lang="en" class="answer-input" maxlength="400" autocomplete="off" spellcheck="false" bind:value={ownPrompt.roman} oninput={() => (formError = '')} />
											</div>
										{:else if activeMode === 'reverse_transliteration'}
											<div class="form-field">
												<label for="own-devanagari">{pickText(prefs.locale, 'Your Nepali text', 'तपाईंको नेपाली पाठ')}</label>
												<input id="own-devanagari" type="text" lang="ne" class="answer-input deva-input" maxlength="500" autocomplete="off" spellcheck="false" bind:this={ownDevaInputEl} bind:value={ownPrompt.devanagari} oninput={() => (formError = '')} />
											</div>
										{:else if activeMode === 'word_correction'}
											<div class="form-field">
												<label for="own-observed">{pickText(prefs.locale, 'Wrong Nepali spelling', 'गलत नेपाली हिज्जे')}</label>
												<input id="own-observed" type="text" lang="ne" class="answer-input deva-input" maxlength="120" autocomplete="off" spellcheck="false" bind:this={ownDevaInputEl} bind:value={ownPrompt.observed} oninput={() => (formError = '')} />
											</div>
											<div class="form-field">
												<label for="own-observed-roman">{pickText(prefs.locale, 'What you typed (Romanized, optional)', 'तपाईंले टाइप गरेको (रोमन, ऐच्छिक)')}</label>
												<input id="own-observed-roman" type="text" lang="en" class="answer-input" maxlength="80" autocomplete="off" spellcheck="false" bind:value={ownPrompt.roman} oninput={() => (formError = '')} />
											</div>
										{:else if activeMode === 'best_suggestion'}
											<div class="form-field">
												<label for="own-input">{pickText(prefs.locale, 'What you typed', 'तपाईंले टाइप गरेको')}</label>
												<input id="own-input" type="text" lang="en" class="answer-input" maxlength="120" autocomplete="off" spellcheck="false" bind:value={ownPrompt.input} oninput={() => (formError = '')} />
											</div>
											<div class="form-field">
												<label for="own-offered">{pickText(prefs.locale, 'Suggestions the keyboard showed, separated by commas', 'किबोर्डले देखाएका सुझाव, अल्पविरामले छुट्याएर')}</label>
												<input id="own-offered" type="text" lang="ne" class="answer-input deva-input" maxlength="600" autocomplete="off" spellcheck="false" bind:this={ownDevaInputEl} bind:value={ownPrompt.offered} oninput={() => (formError = '')} />
											</div>
										{:else if activeMode === 'vocabulary_verify'}
											<div class="form-field">
												<label for="own-word">{pickText(prefs.locale, 'Nepali word', 'नेपाली शब्द')}</label>
												<input id="own-word" type="text" lang="ne" class="answer-input deva-input" maxlength="80" autocomplete="off" spellcheck="false" bind:this={ownDevaInputEl} bind:value={ownPrompt.word} oninput={() => (formError = '')} />
											</div>
										{:else if activeMode === 'translation'}
											<div class="form-field">
												<label for="own-source-lang">{pickText(prefs.locale, 'Direction', 'दिशा')}</label>
												<select id="own-source-lang" bind:value={ownPrompt.sourceLang}>
													<option value="en">{pickText(prefs.locale, 'English to Nepali', 'अङ्ग्रेजीबाट नेपाली')}</option>
													<option value="ne">{pickText(prefs.locale, 'Nepali to English', 'नेपालीबाट अङ्ग्रेजी')}</option>
												</select>
											</div>
											<div class="form-field">
												<label for="own-source">{pickText(prefs.locale, 'Sentence to translate', 'अनुवाद गर्ने वाक्य')}</label>
												<textarea id="own-source" rows="2" lang={ownPrompt.sourceLang} class={`answer-input ${ownPrompt.sourceLang === 'ne' ? 'deva-input' : ''}`} maxlength="500" bind:this={ownDevaInputEl} bind:value={ownPrompt.sourceText} oninput={() => (formError = '')}></textarea>
											</div>
										{:else if activeMode === 'sentence_improvement'}
											<div class="form-field">
												<label for="own-original">{pickText(prefs.locale, 'Sentence that needs work', 'सुधार चाहिने वाक्य')}</label>
												<textarea id="own-original" rows="2" lang="ne" class="answer-input deva-input" maxlength="500" bind:this={ownDevaInputEl} bind:value={ownPrompt.original} oninput={() => (formError = '')}></textarea>
											</div>
										{/if}
										{#if activeOwnDevaField}
											<DevanagariHelperStrip
												defaultOpen={true}
												onInsert={insertIntoOwnDeva}
												onReplace={replaceOwnDeva}
												targetLabel={pickText(prefs.locale, 'Inserts into your Nepali prompt', 'तपाईंको नेपाली प्रश्नमा थपिन्छ')}
											/>
										{/if}
										<p class="form-hint">
											{pickText(
												prefs.locale,
												'Write your own entry. Leave out names, numbers and anything private.',
												'आफ्नै प्रविष्टि लेख्नुहोस्। नाम, नम्बर र निजी कुरा नलेख्नुहोस्।'
											)}
										</p>
									</div>
								{:else if activeMode === 'transliteration'}
									<div class="prompt-caption">
										{pickText(prefs.locale, 'Romanized phrase', 'रोमनाइज्ड वाक्यांश')}
										{#if parsedPrompt.hintEn || parsedPrompt.hintNe}
											<span class="caption-hint">
												({pickText(prefs.locale, parsedPrompt.hintEn, parsedPrompt.hintNe)})
											</span>
										{/if}
									</div>
									<p class="prompt-text latin-prompt" lang="en">{parsedPrompt.roman}</p>
								{:else if activeMode === 'reverse_transliteration'}
									<div class="prompt-caption">
										{pickText(prefs.locale, 'Nepali Unicode text', 'नेपाली युनिकोड पाठ')}
										{#if parsedPrompt.hintEn || parsedPrompt.hintNe}
											<span class="caption-hint">
												({pickText(prefs.locale, parsedPrompt.hintEn, parsedPrompt.hintNe)})
											</span>
										{/if}
									</div>
									<p class="prompt-text deva-prompt" lang="ne">{parsedPrompt.devanagari}</p>
								{:else if activeMode === 'translation'}
									<div class="prompt-caption">
										<span class="direction-chip">
											{#if parsedPrompt.sourceLang === 'ne'}
												{pickText(prefs.locale, 'Nepali to English', 'नेपालीबाट अङ्ग्रेजी')}
											{:else}
												{pickText(prefs.locale, 'English to Nepali', 'अङ्ग्रेजीबाट नेपाली')}
											{/if}
										</span>
									</div>
									<p
										class={`prompt-text ${parsedPrompt.sourceLang === 'ne' ? 'deva-prompt' : 'latin-prompt'}`}
										lang={parsedPrompt.sourceLang}
									>
										{parsedPrompt.sourceText}
									</p>
								{:else if activeMode === 'word_correction'}
									<div class="correction-prompt-grid">
										<div>
											<div class="prompt-caption">
												{pickText(prefs.locale, 'Observed spelling to fix', 'सच्याउनुपर्ने देखिएको हिज्जे')}
											</div>
											<p class="prompt-text deva-prompt observed-word" lang="ne">
												{parsedPrompt.observed}
											</p>
										</div>
										{#if parsedPrompt.roman}
											<div class="roman-clue">
												<div class="prompt-caption">
													{pickText(prefs.locale, 'Romanized input', 'रोमनाइज्ड इनपुट')}
												</div>
												<p class="clue-value" lang="en">{parsedPrompt.roman}</p>
											</div>
										{/if}
									</div>
									{#if parsedPrompt.context}
										<p class="context-line" lang="ne">
											<span class="context-label">
												{pickText(prefs.locale, 'Context:', 'सन्दर्भ:')}
											</span>
											{parsedPrompt.context}
										</p>
									{/if}
								{:else if activeMode === 'best_suggestion'}
									<div class="prompt-caption">
										{pickText(prefs.locale, 'Typed input', 'टाइप गरिएको इनपुट')}
									</div>
									<p class="prompt-text latin-prompt" lang="en">{parsedPrompt.input}</p>
								{:else if activeMode === 'sentence_improvement'}
									<div class="prompt-head-split">
										<div class="prompt-caption">
											{pickText(prefs.locale, 'Original sentence', 'मूल वाक्य')}
											{#if parsedPrompt.hintEn || parsedPrompt.hintNe}
												<span class="caption-hint">
													({pickText(prefs.locale, parsedPrompt.hintEn, parsedPrompt.hintNe)})
												</span>
											{/if}
										</div>
										<button
											type="button"
											class="inline-action-btn"
											onclick={copyOriginalSentence}
										>
											{pickText(prefs.locale, 'Copy into editor', 'सम्पादकमा सार्नुहोस्')}
										</button>
									</div>
									<p class="prompt-text deva-prompt" lang="ne">{parsedPrompt.original}</p>
								{:else if activeMode === 'vocabulary_verify'}
									<div class="prompt-caption">
										{pickText(prefs.locale, 'Candidate Nepali word', 'जाँच गर्ने नेपाली शब्द')}
										{#if parsedPrompt.hintEn || parsedPrompt.hintNe}
											<span class="caption-hint">
												({pickText(prefs.locale, parsedPrompt.hintEn, parsedPrompt.hintNe)})
											</span>
										{/if}
									</div>
									<p class="prompt-text deva-prompt word-prompt" lang="ne">{parsedPrompt.word}</p>
								{/if}

								{#if activeTask.engineVersion || activeTask.datasetVersion}
									<div class="version-line">
										{#if activeTask.datasetVersion}
											<span>
												{pickText(prefs.locale, 'Dataset:', 'तथ्याङ्क:')}
												<code>{activeTask.datasetVersion}</code>
											</span>
										{/if}
										{#if activeTask.engineVersion}
											<span>
												{pickText(prefs.locale, 'Engine:', 'इन्जिन:')}
												<code>{activeTask.engineVersion}</code>
											</span>
										{/if}
									</div>
								{/if}
							</div>

							<!-- Mode-Specific Answer Input Area -->
							<div class="answer-area">
								{#if activeMode === 'transliteration'}
									<div class="form-field">
										<label for="answer-transliteration">
											{pickText(prefs.locale, 'Your Nepali Unicode answer', 'तपाईंको नेपाली युनिकोड उत्तर')}
										</label>
										<input
											id="answer-transliteration"
											type="text"
											lang="ne"
											class="answer-input deva-input"
											bind:this={primaryInputEl}
											bind:value={draft.text}
											oninput={() => (formError = '')}
											onkeydown={handleSingleLineKeydown}
											placeholder={pickText(prefs.locale, 'Example: म घर जान्छु', 'उदाहरण: म घर जान्छु')}
											autocomplete="off"
											spellcheck="false"
										/>
									</div>
									<DevanagariHelperStrip
										defaultOpen={true}
										onInsert={insertIntoPrimary}
										onReplace={replacePrimary}
										targetLabel={pickText(prefs.locale, 'Inserts into your Nepali answer', 'तपाईंको नेपाली उत्तरमा थपिन्छ')}
									/>
								{:else if activeMode === 'reverse_transliteration'}
									<div class="form-field">
										<label for="answer-reverse">
											{pickText(prefs.locale, 'Your Romanized Nepali answer', 'तपाईंको रोमनाइज्ड नेपाली उत्तर')}
										</label>
										<input
											id="answer-reverse"
											type="text"
											lang="en"
											class="answer-input"
											bind:this={primaryInputEl}
											bind:value={draft.text}
											oninput={() => (formError = '')}
											onkeydown={handleSingleLineKeydown}
											placeholder="Example: ma ghar janchhu"
											autocomplete="off"
											spellcheck="false"
										/>
									</div>
								{:else if activeMode === 'translation'}
									<div class="form-field">
										<label for="answer-translation">
											{#if parsedPrompt.sourceLang === 'ne'}
												{pickText(prefs.locale, 'Your English translation', 'तपाईंको अङ्ग्रेजी अनुवाद')}
											{:else}
												{pickText(prefs.locale, 'Your Nepali translation', 'तपाईंको नेपाली अनुवाद')}
											{/if}
										</label>
										<textarea
											id="answer-translation"
											rows="3"
											lang={parsedPrompt.sourceLang === 'ne' ? 'en' : 'ne'}
											class={`answer-input ${parsedPrompt.sourceLang === 'en' ? 'deva-input' : ''}`}
											bind:this={primaryInputEl}
											bind:value={draft.text}
											oninput={() => (formError = '')}
											onkeydown={handleTextareaKeydown}
											placeholder={parsedPrompt.sourceLang === 'ne'
												? pickText(prefs.locale, 'Write a natural English translation...', 'स्वाभाविक अङ्ग्रेजी अनुवाद लेख्नुहोस्...')
												: pickText(prefs.locale, 'स्वाभाविक नेपाली अनुवाद लेख्नुहोस्...', 'स्वाभाविक नेपाली अनुवाद लेख्नुहोस्...')}
										></textarea>
									</div>
									{#if parsedPrompt.sourceLang === 'en'}
										<DevanagariHelperStrip
											defaultOpen={true}
											onInsert={insertIntoPrimary}
											onReplace={replacePrimary}
											targetLabel={pickText(prefs.locale, 'Inserts into your Nepali translation', 'तपाईंको नेपाली अनुवादमा थपिन्छ')}
										/>
									{/if}
								{:else if activeMode === 'word_correction'}
									<div class="form-field">
										<label for="answer-correction">
											{pickText(prefs.locale, 'Corrected Nepali spelling', 'सुधारिएको नेपाली हिज्जे')}
										</label>
										<input
											id="answer-correction"
											type="text"
											lang="ne"
											class="answer-input deva-input"
											bind:this={primaryInputEl}
											bind:value={draft.text}
											oninput={() => (formError = '')}
											onkeydown={handleSingleLineKeydown}
											placeholder={pickText(prefs.locale, 'Example: परीक्षा', 'उदाहरण: परीक्षा')}
											autocomplete="off"
											spellcheck="false"
										/>
									</div>
									<DevanagariHelperStrip
										defaultOpen={true}
										onInsert={insertIntoPrimary}
										onReplace={replacePrimary}
										targetLabel={pickText(prefs.locale, 'Inserts into corrected spelling', 'सुधारिएको हिज्जेमा थपिन्छ')}
									/>
								{:else if activeMode === 'best_suggestion'}
									<div
										class="choice-grid"
										role="radiogroup"
										aria-label={pickText(prefs.locale, 'Candidate suggestions', 'उपलब्ध सुझावहरू')}
									>
										{#each parsedPrompt.offered as option, idx (option)}
											{@const isSelected = !draft.noneFit && draft.selectedSuggestion === option}
											<button
												type="button"
												role="radio"
												aria-checked={isSelected}
												tabindex={isSelected || (!draft.selectedSuggestion && !draft.noneFit && idx === 0)
													? 0
													: -1}
												class="choice-card"
												class:selected={isSelected}
												onclick={() => selectSuggestionOption(option, false)}
												onkeydown={(e) => handleSuggestionKeydown(e, idx, parsedPrompt.offered)}
											>
												<span class="choice-radio" aria-hidden="true"></span>
												<span class="choice-deva" lang="ne">{option}</span>
											</button>
										{/each}

										<button
											type="button"
											role="radio"
											aria-checked={draft.noneFit}
											tabindex={draft.noneFit ? 0 : -1}
											class="choice-card none-card"
											class:selected={draft.noneFit}
											onclick={() => selectSuggestionOption(null, true)}
											onkeydown={(e) =>
												handleSuggestionKeydown(e, parsedPrompt.offered.length, parsedPrompt.offered)}
										>
											<span class="choice-radio" aria-hidden="true"></span>
											<span class="choice-label">
												{pickText(prefs.locale, 'None of these', 'यीमध्ये कुनै होइन')}
											</span>
										</button>
									</div>
								{:else if activeMode === 'sentence_improvement'}
									<div class="form-field">
										<label for="answer-sentence">
											{pickText(prefs.locale, 'Improved Nepali sentence', 'सुधारिएको नेपाली वाक्य')}
										</label>
										<textarea
											id="answer-sentence"
											rows="3"
											lang="ne"
											class="answer-input deva-input"
											bind:this={primaryInputEl}
											bind:value={draft.text}
											oninput={() => (formError = '')}
											onkeydown={handleTextareaKeydown}
											placeholder={pickText(prefs.locale, 'Write the improved Nepali sentence...', 'सुधारिएको नेपाली वाक्य लेख्नुहोस्...')}
										></textarea>
									</div>

									<DevanagariHelperStrip
										defaultOpen={true}
										onInsert={insertIntoPrimary}
										onReplace={replacePrimary}
										targetLabel={pickText(prefs.locale, 'Inserts into improved sentence', 'सुधारिएको वाक्यमा थपिन्छ')}
									/>

									<fieldset class="category-fieldset">
										<legend>
											{pickText(prefs.locale, 'What did you improve? (optional)', 'के सुधार्नुभयो? (ऐच्छिक)')}
										</legend>
										<div class="category-pills">
											{#each SENTENCE_ISSUE_CATEGORIES as cat (cat.id)}
												{@const pressed = draft.categories.includes(cat.id)}
												<button
													type="button"
													class="category-pill"
													class:selected={pressed}
													aria-pressed={pressed}
													onclick={() => toggleSentenceCategory(cat.id)}
												>
													{pickText(prefs.locale, cat.labelEn, cat.labelNe)}
												</button>
											{/each}
										</div>
									</fieldset>
								{:else if activeMode === 'vocabulary_verify'}
									<div
										class="verdict-grid"
										role="radiogroup"
										aria-label={pickText(prefs.locale, 'Vocabulary verification verdict', 'शब्द वर्गीकरण')}
									>
										{#each VOCAB_VERDICT_OPTIONS as option, idx (option.id)}
											{@const isSelected = draft.verdict === option.id}
											<button
												type="button"
												role="radio"
												aria-checked={isSelected}
												tabindex={isSelected || (!draft.verdict && idx === 0) ? 0 : -1}
												class="verdict-card"
												class:selected={isSelected}
												onclick={() => selectVocabVerdict(option.id)}
												onkeydown={(e) => handleVerdictKeydown(e, idx)}
											>
												<div class="verdict-head">
													<span class="choice-radio" aria-hidden="true"></span>
													<strong>{pickText(prefs.locale, option.labelEn, option.labelNe)}</strong>
												</div>
												<span class="verdict-hint">
													{pickText(prefs.locale, option.hintEn, option.hintNe)}
												</span>
											</button>
										{/each}
									</div>

									{#if draft.verdict === 'regional'}
										<div class="form-field conditional-field">
											<label for="vocab-region">
												{pickText(prefs.locale, 'Select region or dialect', 'क्षेत्र वा भाषिका छान्नुहोस्')}
											</label>
											<select
												id="vocab-region"
												bind:value={draft.region}
												onchange={() => (formError = '')}
											>
												<option value="">
													{pickText(prefs.locale, 'Choose a region or variety...', 'क्षेत्र वा भाषिका छान्नुहोस्...')}
												</option>
												<optgroup label={pickText(prefs.locale, 'Nepali varieties and dialects', 'नेपाली भाषिकाहरू')}>
													{#each varietyRegions as region (region.id)}
														<option value={region.id}>
															{pickText(prefs.locale, region.labelEn, region.labelNe)}
														</option>
													{/each}
												</optgroup>
												<optgroup label={pickText(prefs.locale, 'Provinces of Nepal', 'नेपालका प्रदेशहरू')}>
													{#each provinceRegions as region (region.id)}
														<option value={region.id}>
															{pickText(prefs.locale, region.labelEn, region.labelNe)}
														</option>
													{/each}
												</optgroup>
											</select>
										</div>
									{:else if draft.verdict === 'misspelling'}
										<div class="conditional-field stack-sm">
											<div class="form-field">
												<label for="vocab-correction">
													{pickText(prefs.locale, 'Correct Nepali spelling', 'शुद्ध नेपाली हिज्जे')}
												</label>
												<input
													id="vocab-correction"
													type="text"
													lang="ne"
													class="answer-input deva-input"
													bind:this={correctionInputEl}
													bind:value={draft.correction}
													oninput={() => (formError = '')}
													onkeydown={handleSingleLineKeydown}
													placeholder={pickText(prefs.locale, 'Enter the correct spelling', 'शुद्ध हिज्जे लेख्नुहोस्')}
													autocomplete="off"
													spellcheck="false"
												/>
											</div>
											<DevanagariHelperStrip
												defaultOpen={true}
												onInsert={insertIntoCorrection}
												onReplace={replaceCorrection}
												targetLabel={pickText(prefs.locale, 'Inserts into correction', 'शुद्ध हिज्जेमा थपिन्छ')}
											/>
										</div>
									{/if}
								{/if}

								{#if activeSpec.noteEn || activeSpec.noteNe}
									<p class="mode-note">
										{pickText(prefs.locale, activeSpec.noteEn ?? '', activeSpec.noteNe ?? '')}
									</p>
								{/if}
							</div>

							<!-- Consent & Anti-spam, only when the answer will be stored -->
							{#if storesAnswer}
								<div class="submission-gates">
									{#if legacyActive && currentTextMode && needsRomanizedForm(currentTextMode, activeTask.payload)}
										<div class="form-field">
											<label for="legacy-roman">
												{pickText(prefs.locale, 'Your answer in Romanized letters', 'तपाईंको उत्तर रोमन अक्षरमा')}
											</label>
											<input id="legacy-roman" type="text" lang="en" class="answer-input" maxlength="400" autocomplete="off" spellcheck="false" bind:value={romanizedForm} oninput={() => (formError = '')} />
										</div>
									{/if}
									{#if legacyActive && activeMode === 'sentence_improvement'}
										<div class="form-field">
											<label for="legacy-tag">{pickText(prefs.locale, 'Kind of sentence', 'वाक्यको प्रकार')}</label>
											<select id="legacy-tag" bind:value={sentenceTag}>
												{#each LEGACY_SENTENCE_TAGS as tag (tag.id)}
													<option value={tag.id}>{pickText(prefs.locale, tag.labelEn, tag.labelNe)}</option>
												{/each}
											</select>
										</div>
									{/if}
									<label class="checkbox-row consent-box">
										<input
											type="checkbox"
											bind:checked={cc0Consent}
											onchange={() => {
												writeSessionConsent(CC0_CONSENT_KEY, cc0Consent);
												formError = '';
											}}
										/>
										<span>
											{pickText(
												prefs.locale,
												'I dedicate my language submissions in this session to the public domain under CC0-1.0 so they can improve open Nepali software and datasets. (Remembered for this session — uncheck anytime.)',
												'खुला नेपाली सफ्टवेयर र भाषा तथ्याङ्क सुधार गर्न म यस सत्रका मेरा योगदानहरू CC0-1.0 सार्वजनिक समर्पणअन्तर्गत प्रदान गर्दछु। (यो सत्रका लागि याद राखिन्छ — जुनसुकै बेला हटाउन सकिन्छ।)'
											)}
										</span>
									</label>

									{#if needsTurnstile}
										<TurnstileWidget
											siteKey={turnstileSiteKey}
											onToken={(token) => (turnstileToken = token)}
											resetKey={turnstileResetKey}
										/>
									{/if}
								</div>
							{/if}

							<!-- Reserved error slot (prevents layout shift) -->
							<div class="error-slot" aria-live="assertive">
								{#if formError}
									<p class="error-text" role="alert">{formError}</p>
								{/if}
							</div>

							<!-- Action Footer -->
							<div class="action-bar">
								<button
									type="button"
									class="btn btn-primary submit-btn"
									disabled={submitting}
									onclick={() => void handleSubmit()}
								>
									{#if submitting}
										{pickText(prefs.locale, 'Submitting...', 'पठाउँदै...')}
									{:else if storesAnswer}
										{pickText(prefs.locale, 'Submit answer', 'उत्तर पठाउनुहोस्')}
									{:else}
										{pickText(prefs.locale, 'Submit practice answer', 'अभ्यास उत्तर पठाउनुहोस्')}
									{/if}
								</button>

								{#if ownMode}
									<button
										type="button"
										class="btn btn-outline"
										disabled={submitting}
										onclick={() => toggleOwnMode(false)}
									>
										{pickText(prefs.locale, 'Back to prompts', 'प्रश्नहरूमा फर्कनुहोस्')}
									</button>
								{:else}
									<button type="button" class="btn btn-outline" disabled={submitting} onclick={handleSkip}>
										{pickText(prefs.locale, 'Skip', 'छोड्नुहोस्')}
									</button>
									{#if canContribute}
										<button
											type="button"
											class="btn btn-outline"
											disabled={submitting}
											onclick={() => toggleOwnMode(true)}
										>
											{pickText(prefs.locale, 'Contribute your own', 'आफ्नै योगदान लेख्नुहोस्')}
										</button>
									{/if}
								{/if}

								{#if !sessionUser && apiStatus === 'live' && features?.accounts}
									<a href="/signin" class="signin-nudge">
										{pickText(
											prefs.locale,
											'Sign in to track pending and verified points',
											'प्रतीक्षारत र प्रमाणित अङ्क जोड्न साइन इन गर्नुहोस्'
										)}
									</a>
								{/if}
							</div>
						</div>
					{/key}
				{/if}
			</div>
		</section>
	{/if}
</div>

<style>
	.lab-shell {
		padding-bottom: 3.5rem;
	}

	/* Legacy ?tab=phonetic compatibility view */
	.phonetic-compat {
		padding-top: 1.75rem;
	}

	.compat-bar {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem;
		padding-bottom: 1.25rem;
		border-bottom: 1px solid var(--border-subtle);
	}

	.compat-copy h1 {
		margin-bottom: 0.35rem;
	}

	.compat-copy p {
		margin: 0;
		max-width: var(--prose-max);
	}

	.compat-actions {
		display: flex;
		flex-wrap: wrap;
		gap: 0.55rem;
	}

	/* Focused Game Workspace Header & HUD */
	.workspace-top {
		padding: 1.5rem 0 1rem;
	}

	.top-grid {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 1rem;
		align-items: center;
	}

	@media (min-width: 60rem) {
		.top-grid {
			grid-template-columns: minmax(0, 1fr) auto;
			gap: 1.5rem;
		}
	}

	.title-block h1 {
		font-size: clamp(1.6rem, 2.5vw, 2.15rem);
		margin-bottom: 0.25rem;
	}

	.subtitle {
		margin: 0;
		font-size: 0.96rem;
		color: var(--ink-secondary);
		max-width: 56ch;
	}

	.hud-strip {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.85rem 1.15rem;
		padding: 0.75rem 1rem;
		border-radius: var(--radius-lg);
		background: var(--surface-subtle);
		border: 1px solid var(--border-subtle);
	}

	.hud-progress {
		display: flex;
		flex-direction: column;
		gap: 0.35rem;
		min-width: 150px;
		flex: 1 1 150px;
	}

	.hud-row {
		display: flex;
		align-items: baseline;
		justify-content: space-between;
		gap: 0.75rem;
	}

	.hud-label {
		font-size: 0.78rem;
		font-weight: 500;
		color: var(--ink-muted);
	}

	.hud-metric {
		font-family: var(--font-display);
		font-size: 1.05rem;
		font-weight: 700;
		color: var(--ink-primary);
		line-height: 1.15;
	}

	.hud-metric.verified {
		color: var(--status-success);
	}

	.tabular {
		font-variant-numeric: tabular-nums;
	}

	.progress-track {
		width: 100%;
		height: 8px;
		border-radius: 999px;
		background: var(--surface-well);
		overflow: hidden;
	}

	.progress-fill {
		width: 100%;
		height: 100%;
		border-radius: 999px;
		background: var(--accent-primary);
		transform-origin: left center;
		transition: transform var(--dur-modal) var(--ease-out);
	}

	.hud-divider {
		width: 1px;
		align-self: stretch;
		background: var(--border-subtle);
		display: none;
	}

	@media (min-width: 40rem) {
		.hud-divider {
			display: block;
		}
	}

	.hud-scores {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.9rem 1.15rem;
	}

	.score-cell {
		display: flex;
		flex-direction: column;
		gap: 0.08rem;
	}

	.hud-guest {
		display: flex;
		flex-direction: column;
		gap: 0.2rem;
		max-width: 30ch;
	}

	.hud-guest-text {
		font-size: 0.84rem;
		color: var(--ink-secondary);
		line-height: 1.4;
	}

	.hud-link {
		font-size: 0.85rem;
		font-weight: 600;
		color: var(--accent-primary-text);
		text-decoration: underline;
		text-underline-offset: 0.18em;
		white-space: nowrap;
	}

	/* 8-Mode Selector */
	.mode-nav-section {
		margin-bottom: 1rem;
	}

	.mode-bar-header {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
	}

	.mode-tablist {
		display: flex;
		flex-wrap: nowrap;
		gap: 0.45rem;
		overflow-x: auto;
		overscroll-behavior-x: contain;
		padding: 0.2rem 0.1rem 0.4rem;
		scrollbar-width: thin;
		flex: 1 1 auto;
		min-width: 0;
	}

	@media (min-width: 64rem) {
		.mode-tablist {
			flex-wrap: wrap;
			overflow-x: visible;
			padding-bottom: 0.2rem;
		}
	}

	.mode-pill {
		display: inline-flex;
		align-items: center;
		gap: 0.45rem;
		min-height: 44px;
		padding: 0.45rem 0.85rem;
		border-radius: var(--radius-md);
		border: 1px solid var(--border-subtle);
		background: var(--surface-elevated);
		color: var(--ink-secondary);
		font-size: 0.9rem;
		font-weight: 600;
		line-height: 1.25;
		white-space: nowrap;
		cursor: pointer;
		flex-shrink: 0;
		touch-action: manipulation;
		transition:
			background-color var(--dur-micro) var(--ease-out),
			border-color var(--dur-micro) var(--ease-out),
			color var(--dur-micro) var(--ease-out),
			transform var(--dur-micro) var(--ease-out);
	}

	.mode-pill:active {
		transform: scale(0.97);
	}

	@media (hover: hover) and (pointer: fine) {
		.mode-pill:hover {
			background: var(--surface-subtle);
			border-color: var(--border-control);
			color: var(--ink-primary);
		}
	}

	.mode-pill.active {
		background: var(--accent-primary-soft);
		border-color: var(--accent-primary);
		color: var(--accent-primary-text);
	}

	.mode-icon {
		display: inline-flex;
		align-items: center;
		justify-content: center;
	}

	.mode-icon svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.75;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.mode-code {
		font-family: var(--font-mono);
		font-size: 0.76rem;
		font-weight: 700;
		opacity: 0.75;
	}

	.keyboard-link {
		font-size: 0.88rem;
		font-weight: 600;
		color: var(--ink-secondary);
		text-decoration: underline;
		text-underline-offset: 0.18em;
		white-space: nowrap;
		padding: 0.45rem 0.25rem;
		min-height: 44px;
		display: inline-flex;
		align-items: center;
	}

	.keyboard-link:hover {
		color: var(--ink-primary);
	}

	/* Banners above stage */
	.stage-section {
		display: flex;
		flex-direction: column;
		gap: 0.9rem;
	}

	.practice-banner {
		display: flex;
		align-items: center;
		gap: 0.65rem;
		padding: 0.7rem 1rem;
		border-radius: var(--radius-md);
		background: var(--status-warning-bg);
		color: var(--status-warning);
		font-size: 0.9rem;
		font-weight: 500;
	}

	.practice-banner svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.75;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.milestone-banner {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.85rem;
		padding: 0.9rem 1.15rem;
		border-radius: var(--radius-md);
		background: var(--status-success-bg);
		color: var(--status-success);
		animation: stage-enter var(--dur-modal) var(--ease-out);
	}

	.milestone-copy {
		display: flex;
		flex-direction: column;
		gap: 0.15rem;
		font-size: 0.92rem;
	}

	/* Single Containment Game Stage (Zero Card-in-Card Nesting) */
	.game-stage {
		background: var(--surface-elevated);
		border: 1px solid var(--border-subtle);
		border-radius: var(--radius-xl);
		padding: clamp(1.15rem, 2.6vw, 2rem);
		display: flex;
		flex-direction: column;
		gap: 1.1rem;
	}

	.stage-head {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-start;
		justify-content: space-between;
		gap: 0.75rem 1.25rem;
		padding-bottom: 0.9rem;
		border-bottom: 1px solid var(--border-subtle);
	}

	.stage-title-group h2 {
		font-size: clamp(1.25rem, 1.8vw, 1.55rem);
		margin-bottom: 0.2rem;
	}

	.stage-instruction {
		margin: 0;
		font-size: 0.95rem;
		color: var(--ink-secondary);
	}

	.stage-meta {
		display: flex;
		flex-wrap: wrap;
		gap: 0.45rem;
		align-items: center;
	}

	.meta-pill {
		font-size: 0.82rem;
		font-weight: 600;
		padding: 0.25rem 0.65rem;
		border-radius: 999px;
		background: var(--surface-subtle);
		color: var(--ink-secondary);
		white-space: nowrap;
	}

	/* Live Feedback Area */
	.feedback-slot {
		min-height: 0;
	}

	.feedback-toast {
		display: flex;
		align-items: center;
		gap: 0.55rem;
		padding: 0.68rem 0.95rem;
		border-radius: var(--radius-md);
		font-size: 0.92rem;
		font-weight: 500;
		animation: stage-enter var(--dur-short) var(--ease-out);
	}

	.feedback-toast.success {
		background: var(--status-success-bg);
		color: var(--status-success);
	}

	.feedback-toast.info {
		background: var(--surface-subtle);
		color: var(--ink-secondary);
	}

	.feedback-toast svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	/* Prompt Display Well (Flat surface rung, no nested card border) */
	.prompt-flow {
		display: flex;
		flex-direction: column;
		gap: 1.15rem;
		animation: stage-enter var(--dur-short) var(--ease-out);
	}

	@keyframes stage-enter {
		from {
			opacity: 0;
			transform: translateY(6px);
		}
		to {
			opacity: 1;
			transform: translateY(0);
		}
	}

	.prompt-well {
		background: var(--surface-subtle);
		border-radius: var(--radius-lg);
		padding: clamp(1.1rem, 2.4vw, 1.65rem);
		display: flex;
		flex-direction: column;
		gap: 0.65rem;
	}

	.prompt-caption {
		font-size: 0.86rem;
		font-weight: 600;
		color: var(--ink-muted);
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.45rem;
	}

	.caption-hint {
		font-weight: 400;
		color: var(--ink-muted);
	}

	.direction-chip {
		display: inline-flex;
		align-items: center;
		padding: 0.2rem 0.65rem;
		border-radius: 999px;
		background: var(--surface-elevated);
		color: var(--ink-primary);
		font-size: 0.82rem;
		font-weight: 600;
	}

	.prompt-text {
		margin: 0;
		color: var(--ink-primary);
		word-break: break-word;
	}

	.deva-prompt {
		font-family: var(--font-display);
		font-size: clamp(1.55rem, 3vw, 2.3rem);
		font-weight: 700;
		line-height: 1.48;
		letter-spacing: 0;
	}

	.word-prompt {
		font-size: clamp(2rem, 4vw, 2.85rem);
		line-height: 1.38;
	}

	.latin-prompt {
		font-family: var(--font-display);
		font-size: clamp(1.4rem, 2.6vw, 2rem);
		font-weight: 600;
		line-height: 1.4;
	}

	.observed-word {
		color: var(--accent-primary-text);
	}

	.correction-prompt-grid {
		display: flex;
		flex-wrap: wrap;
		align-items: baseline;
		justify-content: space-between;
		gap: 1rem 2rem;
	}

	.roman-clue {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.clue-value {
		margin: 0;
		font-family: var(--font-mono);
		font-size: 1.15rem;
		font-weight: 600;
		color: var(--ink-primary);
	}

	.context-line {
		margin: 0.15rem 0 0;
		padding-top: 0.65rem;
		border-top: 1px solid var(--border-subtle);
		font-size: 1.05rem;
		line-height: 1.65;
		color: var(--ink-secondary);
	}

	.context-label {
		font-weight: 600;
		color: var(--ink-muted);
		margin-right: 0.35rem;
	}

	.prompt-head-split {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.65rem;
	}

	.inline-action-btn {
		min-height: 36px;
		padding: 0.3rem 0.75rem;
		border-radius: var(--radius-sm);
		border: 1px solid var(--border-control);
		background: var(--surface-elevated);
		color: var(--ink-primary);
		font-size: 0.84rem;
		font-weight: 600;
		cursor: pointer;
		white-space: nowrap;
		transition:
			background-color var(--dur-micro) var(--ease-out),
			transform var(--dur-micro) var(--ease-out);
	}

	.inline-action-btn:active {
		transform: scale(0.97);
	}

	.version-line {
		display: flex;
		flex-wrap: wrap;
		gap: 0.85rem;
		margin-top: 0.25rem;
		font-size: 0.78rem;
		color: var(--ink-muted);
	}

	/* Answer Inputs & Interactive Controls */
	.answer-area {
		display: flex;
		flex-direction: column;
		gap: 0.9rem;
	}

	.answer-input {
		min-height: 48px;
		font-size: 1.12rem;
		line-height: 1.6;
	}

	.deva-input {
		font-size: clamp(1.15rem, 1.8vw, 1.35rem);
		line-height: 1.72;
		letter-spacing: 0;
	}

	/* Best Suggestion Option Cards */
	.choice-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(200px, 100%), 1fr));
		gap: 0.75rem;
	}

	.choice-card {
		display: flex;
		align-items: center;
		gap: 0.75rem;
		min-height: 58px;
		padding: 0.85rem 1.05rem;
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

	.choice-card:active {
		transform: scale(0.98);
	}

	@media (hover: hover) and (pointer: fine) {
		.choice-card:hover {
			background: var(--surface-subtle);
		}
	}

	.choice-card.selected {
		border-color: var(--accent-primary);
		background: var(--accent-primary-soft);
	}

	.choice-radio {
		width: 18px;
		height: 18px;
		border-radius: 999px;
		border: 2px solid var(--border-control);
		flex-shrink: 0;
		position: relative;
	}

	.choice-card.selected .choice-radio,
	.verdict-card.selected .choice-radio {
		border-color: var(--accent-primary);
		background: var(--accent-primary);
		box-shadow: inset 0 0 0 3px var(--surface-elevated);
	}

	.choice-deva {
		font-family: var(--font-display);
		font-size: 1.4rem;
		font-weight: 600;
		line-height: 1.45;
		letter-spacing: 0;
	}

	.choice-label {
		font-size: 0.98rem;
		font-weight: 600;
	}

	.none-card {
		border-style: dashed;
	}

	/* Sentence Improvement Category Pills */
	.category-fieldset {
		border: 0;
		margin: 0;
		padding: 0;
		display: flex;
		flex-direction: column;
		gap: 0.5rem;
	}

	.category-fieldset legend {
		font-size: 0.88rem;
		font-weight: 600;
		color: var(--ink-primary);
		margin-bottom: 0.25rem;
	}

	.category-pills {
		display: flex;
		flex-wrap: wrap;
		gap: 0.5rem;
	}

	.category-pill {
		min-height: 44px;
		padding: 0.45rem 0.95rem;
		border-radius: 999px;
		border: 1px solid var(--border-control);
		background: var(--surface-elevated);
		color: var(--ink-primary);
		font-size: 0.9rem;
		font-weight: 600;
		cursor: pointer;
		white-space: nowrap;
		touch-action: manipulation;
		transition:
			background-color var(--dur-micro) var(--ease-out),
			border-color var(--dur-micro) var(--ease-out),
			transform var(--dur-micro) var(--ease-out);
	}

	.category-pill:active {
		transform: scale(0.97);
	}

	.category-pill.selected {
		background: var(--accent-primary-soft);
		border-color: var(--accent-primary);
		color: var(--accent-primary-text);
	}

	/* Vocabulary Verification Grid */
	.verdict-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr));
		gap: 0.75rem;
	}

	.verdict-card {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.35rem;
		min-height: 76px;
		padding: 0.9rem 1rem;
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

	.verdict-card:active {
		transform: scale(0.98);
	}

	@media (hover: hover) and (pointer: fine) {
		.verdict-card:hover {
			background: var(--surface-subtle);
		}
	}

	.verdict-card.selected {
		border-color: var(--accent-primary);
		background: var(--accent-primary-soft);
	}

	.verdict-head {
		display: flex;
		align-items: center;
		gap: 0.6rem;
		font-size: 0.98rem;
	}

	.verdict-hint {
		font-size: 0.84rem;
		color: var(--ink-secondary);
		line-height: 1.45;
		padding-left: 1.7rem;
	}

	.conditional-field {
		padding-top: 0.35rem;
	}

	.mode-note {
		margin: 0;
		font-size: 0.88rem;
		color: var(--ink-muted);
		max-width: var(--prose-max);
	}

	/* Consent, Error Slot & Action Footer */
	.submission-gates {
		display: flex;
		flex-direction: column;
		gap: 0.85rem;
	}

	.consent-box {
		cursor: pointer;
	}

	.error-slot {
		min-height: 1.5lh;
	}

	.error-text {
		margin: 0;
		font-size: 0.92rem;
		font-weight: 600;
		color: var(--status-danger);
	}

	.action-bar {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.75rem;
		padding-top: 0.35rem;
		border-top: 1px solid var(--border-subtle);
	}

	.submit-btn {
		min-width: 170px;
	}

	.signin-nudge {
		margin-left: auto;
		font-size: 0.88rem;
		font-weight: 500;
		color: var(--ink-secondary);
		text-decoration: underline;
		text-underline-offset: 0.18em;
	}

	/* Loading & Empty States */
	.stage-empty {
		padding: 2rem 1rem;
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.65rem;
	}

	.stage-empty h3 {
		margin: 0;
		font-weight: 700;
	}

	.stage-empty p {
		margin: 0;
		max-width: var(--prose-max);
	}

	.empty-actions {
		display: flex;
		flex-wrap: wrap;
		gap: 0.65rem;
		margin-top: 0.4rem;
	}
</style>
