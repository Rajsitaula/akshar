<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { page } from '$app/state';
	import { onMount, tick, untrack } from 'svelte';
	import NepaliInput from '$lib/components/NepaliInput.svelte';
	import NepaliUnicodePhoneticPreview from '$lib/components/NepaliUnicodePhoneticPreview.svelte';
	import SimpleConsent from '$lib/components/SimpleConsent.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import { ExpressiveLoadingIndicator, ExpressiveToggle } from '$lib/components/m3e';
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
	import { CC0_CONSENT_KEY, readSessionConsent } from '$lib/client/sessionConsent';
	import engineManifest from '$lib/engine/generated/akshar-core.manifest.json';
	import { pickText } from '$lib/i18n';
	import KeyBuddy, { type BuddyMood } from '$lib/components/play/KeyBuddy.svelte';
	import { letterRound } from '$lib/components/play/letters';
	import LetterTrail from '$lib/components/play/LetterTrail.svelte';
	import PreetiTool from '$lib/playground/PreetiTool.svelte';
	import {
		buildLegacySubmission,
		LEGACY_MODES,
		LEGACY_SENTENCE_TAGS,
		needsRomanizedForm
	} from '$lib/playground/legacy';
	import {
		buildMixedStarterTasks,
		hasDraftAnswer,
		interleaveTasksByMode,
		missingTextModesForMix
	} from '$lib/playground/mixed';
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
		resolvePlaygroundSelectionFromUrl,
		SENTENCE_ISSUE_CATEGORIES,
		TEXT_GAME_MODES,
		VOCAB_VERDICT_OPTIONS,
		type AnswerDraft,
		type GameTask,
		type PlaygroundSelection,
		type SentenceIssueCategory,
		type VocabVerdict
	} from '$lib/playground/modes';
	import { getStarterTasksForMode } from '$lib/playground/starterTasks';
	import { usePreferences } from '$lib/preferences.svelte';
	import { REGION_OPTIONS } from '$lib/vocabTaxonomy';

	const MIXED_FETCH_LIMIT = 24;

	/** One small sign per game in the chooser. */
	const GAME_SIGNS: Record<PlaygroundSelection, string> = {
		mixed: 'अ+',
		transliteration: 'a→अ',
		reverse_transliteration: 'अ→a',
		translation: 'A⇄अ',
		word_correction: 'हि→ही',
		best_suggestion: 'क ख',
		sentence_improvement: 'अ…।',
		vocabulary_verify: 'अ?',
		voice_prompt: 'अ))',
		voice_verify: '((अ',
		roman_nepali_verify: 'a=अ'
	};

	const prefs = usePreferences();
	const isNe = $derived(prefs.locale === 'ne');
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	// Legacy `?tab=phonetic` / `?mode=phonetic` URL compatibility
	let showPhoneticPreview = $state<boolean>(
		untrack(() => isPhoneticQueryParam(page.url.searchParams))
	);

	// Default to a mixed round across text kinds; explicit `?mode=...` opens that kind.
	let selection = $state<PlaygroundSelection>(
		untrack(() => resolvePlaygroundSelectionFromUrl(page.url.searchParams))
	);

	let lastHandledSearch = untrack(() => page.url.search);
	$effect(() => {
		const search = page.url.search;
		if (search === lastHandledSearch) return;
		lastHandledSearch = search;
		const params = page.url.searchParams;
		if (isPhoneticQueryParam(params)) {
			showPhoneticPreview = true;
			return;
		}
		showPhoneticPreview = false;
		const next = resolvePlaygroundSelectionFromUrl(params);
		void selectGame(next);
	});

	// Account, feature flags & points state
	let features = $state<Features | null>(null);
	let sessionUser = $state<SessionUser | null>(null);
	let points = $state<Points | null>(null);
	let apiStatus = $state<'loading' | 'live' | 'practice'>('loading');

	// Round progress state
	let sessionCompleted = $state(0);
	let promptEpoch = $state(0);

	// Mixed queue and per-mode queues
	let mixedQueue = $state<GameTask[]>([]);
	let mixedIndex = $state(0);
	let taskQueues = $state<Partial<Record<TextMode, GameTask[]>>>({});
	let taskIndices = $state<Partial<Record<TextMode, number>>>({});
	let answeredTaskIds = $state<Set<string>>(new Set());
	// Until the first questions are here the page says so; "All done" would greet every new visitor.
	let loadingTasks = $state(true);
	let queueExhausted = $state(false);

	// Current answer, consent & submission UI state
	let draft = $state<AnswerDraft>(createEmptyDraft());
	let cc0Consent = $state(false);
	let consentPromptedForTask = $state(false);
	let turnstileToken = $state('');
	let turnstileResetKey = $state(0);
	let submitting = $state(false);
	let formError = $state('');
	let feedback = $state<{ tone: 'success' | 'info'; text: string; key: number } | null>(null);

	// Disclosures below the task card
	let chooserOpen = $state(false);
	let moreOpen = $state(false);
	let chooserTriggerEl = $state<HTMLButtonElement | null>(null);
	let moreTriggerEl = $state<HTMLButtonElement | null>(null);

	// Without the Language Lab API: whether the website's own database can still take answers.
	let legacyStorage = $state(false);
	let romanizedForm = $state('');
	let sentenceTag = $state<string>('everyday');

	// "Add your own" under More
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
	let ownTextMode = $state<TextMode>('transliteration');
	let ownPrompt = $state(emptyOwnPrompt());

	// Element references for focus management
	let nepaliInputRef = $state<{ focus: () => void } | null>(null);
	let plainInputRef = $state<HTMLInputElement | HTMLTextAreaElement | null>(null);
	let consentGateEl = $state<HTMLDivElement | null>(null);

	const isEmbeddedPanel = $derived(
		selection === 'voice_prompt' ||
			selection === 'voice_verify' ||
			selection === 'roman_nepali_verify'
	);

	const activeQueue = $derived<GameTask[]>(
		selection === 'mixed'
			? mixedQueue
			: isTextGameMode(selection)
				? (taskQueues[selection] ?? [])
				: []
	);

	const activeIndex = $derived<number>(
		selection === 'mixed'
			? mixedIndex
			: isTextGameMode(selection)
				? (taskIndices[selection] ?? 0)
				: 0
	);

	const currentQueueTask = $derived<GameTask | null>(
		activeQueue.length > 0 && activeIndex < activeQueue.length ? activeQueue[activeIndex] : null
	);

	const effectiveTextMode = $derived<TextMode | null>(
		isEmbeddedPanel
			? null
			: ownMode
				? ownTextMode
				: selection === 'mixed'
					? (currentQueueTask?.mode ?? null)
					: isTextGameMode(selection)
						? selection
						: null
	);

	const ownTask = $derived.by<GameTask | null>(() => {
		if (!ownMode) return null;
		const offered = [...new Set(ownPrompt.offered.split(/[,\n]+/).map((o) => o.trim()))];
		return {
			id: '',
			mode: ownTextMode,
			payload: { ...ownPrompt, offered: offered.filter(Boolean).slice(0, 10) },
			variety: null,
			engineVersion: null,
			datasetVersion: null,
			isStarter: false
		};
	});

	const activeTask = $derived<GameTask | null>(ownMode ? ownTask : currentQueueTask);
	const parsedPrompt = $derived(activeTask ? parseTaskPayload(activeTask) : null);

	type OwnDevaField = 'devanagari' | 'observed' | 'offered' | 'word' | 'sourceText' | 'original';
	const activeOwnDevaField = $derived.by<OwnDevaField | null>(() => {
		if (!ownMode) return null;
		switch (ownTextMode) {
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

	const legacyActive = $derived(
		apiStatus === 'practice' &&
			legacyStorage &&
			effectiveTextMode !== null &&
			LEGACY_MODES.has(effectiveTextMode)
	);

	/** True when sending actually stores the answer (live API or legacy database). */
	const storesAnswer = $derived(
		legacyActive || (apiStatus === 'live' && activeTask !== null && !activeTask.isStarter)
	);

	const canContribute = $derived(
		apiStatus === 'live' ||
			(apiStatus === 'practice' &&
				legacyStorage &&
				(selection === 'mixed' || (isTextGameMode(selection) && LEGACY_MODES.has(selection))))
	);

	const availableOwnModes = $derived(
		apiStatus === 'live'
			? TEXT_GAME_MODES
			: TEXT_GAME_MODES.filter((m) => isTextGameMode(m.id) && LEGACY_MODES.has(m.id))
	);

	const showInlineConsent = $derived(storesAnswer && consentPromptedForTask);

	const canInsertPreeti = $derived.by(() => {
		if (!effectiveTextMode) return false;
		if (ownMode) return activeOwnDevaField !== null;
		if (
			effectiveTextMode === 'transliteration' ||
			effectiveTextMode === 'word_correction' ||
			effectiveTextMode === 'sentence_improvement'
		) {
			return true;
		}
		if (effectiveTextMode === 'translation' && parsedPrompt?.sourceLang === 'en') {
			return true;
		}
		if (effectiveTextMode === 'vocabulary_verify' && draft.verdict === 'misspelling') {
			return true;
		}
		return false;
	});

	const roundComplete = $derived(letterRound(sessionCompleted).complete);
	const nothingLeft = $derived(!loadingTasks && !ownMode && (queueExhausted || !activeTask));
	const buddyMood = $derived<BuddyMood>(
		loadingTasks || submitting
			? 'think'
			: formError
				? 'think'
				: feedback?.tone === 'success'
					? 'happy'
					: nothingLeft
						? 'rest'
						: 'idle'
	);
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
	const showTurnstile = $derived(needsTurnstile && (cc0Consent || consentPromptedForTask));

	const selectedGameLabel = $derived(
		selection === 'mixed'
			? t('Mixed games', 'मिश्रित खेल')
			: (() => {
					const spec = getModeSpec(selection);
					return pickText(prefs.locale, spec.shortEn, spec.shortNe);
				})()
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

	async function probeLegacyStorage() {
		try {
			const response = await fetch('/api/health');
			legacyStorage = response.ok && (await response.json()).storage === 'postgres';
		} catch {
			legacyStorage = false;
		}
	}

	function seedMixedStarter() {
		mixedQueue = buildMixedStarterTasks();
		mixedIndex = 0;
		queueExhausted = false;
	}

	function seedStarterQueue(mode: TextMode) {
		taskQueues = { ...taskQueues, [mode]: getStarterTasksForMode(mode) };
		taskIndices = { ...taskIndices, [mode]: 0 };
		queueExhausted = false;
	}

	function filterUnanswered(tasks: GameTask[]): GameTask[] {
		return tasks.filter((item) => item.isStarter || !item.id || !answeredTaskIds.has(item.id));
	}

	async function loadMixedTasks(forceReload = false) {
		if (!forceReload && mixedQueue.length > 0) {
			queueExhausted = mixedIndex >= mixedQueue.length;
			return;
		}
		loadingTasks = true;
		queueExhausted = false;
		formError = '';

		if (apiStatus === 'practice') {
			seedMixedStarter();
			loadingTasks = false;
			return;
		}

		try {
			const response = await listTasks(undefined, undefined, MIXED_FETCH_LIMIT);
			apiStatus = 'live';
			let liveTasks: GameTask[] = response.tasks
				.filter((item) => isTextGameMode(item.mode))
				.map((item) => ({ ...item, isStarter: false }));

			// If one kind filled the whole page, top up the remaining kinds so the round stays mixed.
			const missing = missingTextModesForMix(liveTasks, MIXED_FETCH_LIMIT);
			if (missing.length > 0) {
				const extra = await Promise.allSettled(
					missing.map((mode) => listTasks(mode, undefined, 3))
				);
				for (const res of extra) {
					if (res.status === 'fulfilled') {
						for (const item of res.value.tasks) {
							if (isTextGameMode(item.mode)) {
								liveTasks.push({ ...item, isStarter: false });
							}
						}
					}
				}
			}

			liveTasks = interleaveTasksByMode(filterUnanswered(liveTasks));
			mixedQueue = liveTasks;
			mixedIndex = 0;
			queueExhausted = liveTasks.length === 0;
		} catch (error) {
			if (isApiUnavailableError(error)) {
				await probeLegacyStorage();
				apiStatus = 'practice';
				seedMixedStarter();
			} else {
				seedMixedStarter();
				formError =
					error instanceof ApiError
						? error.message
						: t(
								'Could not load questions right now. Showing practice questions instead.',
								'अहिले प्रश्न लोड हुन सकेन। अभ्यास प्रश्न देखाइएको छ।'
							);
			}
		} finally {
			loadingTasks = false;
		}
	}

	async function loadTasksForMode(mode: TextMode, forceReload = false) {
		if (!forceReload && (taskQueues[mode]?.length ?? 0) > 0) {
			queueExhausted = (taskIndices[mode] ?? 0) >= (taskQueues[mode]?.length ?? 0);
			return;
		}
		loadingTasks = true;
		queueExhausted = false;
		formError = '';

		if (apiStatus === 'practice') {
			seedStarterQueue(mode);
			loadingTasks = false;
			return;
		}

		try {
			const response = await listTasks(mode, undefined, 12);
			apiStatus = 'live';
			const liveTasks = filterUnanswered(
				response.tasks.map((item) => ({ ...item, isStarter: false }))
			);
			taskQueues = { ...taskQueues, [mode]: liveTasks };
			taskIndices = { ...taskIndices, [mode]: 0 };
			queueExhausted = liveTasks.length === 0;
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
						: t(
								'Could not load questions right now. Showing practice questions instead.',
								'अहिले प्रश्न लोड हुन सकेन। अभ्यास प्रश्न देखाइएको छ।'
							);
			}
		} finally {
			loadingTasks = false;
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
					// Keep signed-in state even if points fail to load.
				}
			}
		}

		if (selection === 'mixed') {
			await loadMixedTasks();
		} else if (isTextGameMode(selection)) {
			await loadTasksForMode(selection);
		}
	}

	onMount(() => {
		cc0Consent = readSessionConsent(CC0_CONSENT_KEY);
		void bootstrap();
	});

	async function selectGame(next: PlaygroundSelection) {
		chooserOpen = false;
		moreOpen = false;
		if (selection === next && !ownMode) return;
		selection = next;
		draft = createEmptyDraft();
		formError = '';
		queueExhausted = false;
		ownMode = false;
		ownPrompt = emptyOwnPrompt();
		romanizedForm = '';
		consentPromptedForTask = false;
		promptEpoch += 1;
		if (next === 'mixed') {
			await loadMixedTasks();
		} else if (isTextGameMode(next)) {
			await loadTasksForMode(next);
		}
	}

	function toggleOwnMode(on: boolean) {
		ownMode = on;
		moreOpen = false;
		chooserOpen = false;
		if (on) {
			const fallbackMode = availableOwnModes[0]?.id;
			const preferred =
				selection !== 'mixed' && isTextGameMode(selection)
					? selection
					: (currentQueueTask?.mode ?? 'transliteration');
			ownTextMode =
				availableOwnModes.some((m) => m.id === preferred)
					? preferred
					: isTextGameMode(fallbackMode ?? 'transliteration')
						? (fallbackMode as TextMode)
						: 'transliteration';
		}
		ownPrompt = emptyOwnPrompt();
		draft = createEmptyDraft();
		romanizedForm = '';
		formError = '';
		consentPromptedForTask = false;
		promptEpoch += 1;
	}

	function onAnswerEdited() {
		formError = '';
		if (storesAnswer && !cc0Consent && effectiveTextMode && hasDraftAnswer(effectiveTextMode, draft)) {
			consentPromptedForTask = true;
		}
	}

	function advanceTask(markAnswered = false) {
		if (markAnswered && activeTask && !activeTask.isStarter && activeTask.id) {
			const nextSet = new Set(answeredTaskIds);
			nextSet.add(activeTask.id);
			answeredTaskIds = nextSet;
		}

		draft = createEmptyDraft();
		romanizedForm = '';
		formError = '';
		consentPromptedForTask = false;
		promptEpoch += 1;

		if (ownMode) {
			ownPrompt = emptyOwnPrompt();
			return;
		}

		if (selection === 'mixed') {
			let nextIdx = mixedIndex + 1;
			while (
				nextIdx < mixedQueue.length &&
				!mixedQueue[nextIdx].isStarter &&
				answeredTaskIds.has(mixedQueue[nextIdx].id)
			) {
				nextIdx += 1;
			}
			if (nextIdx < mixedQueue.length) {
				mixedIndex = nextIdx;
				queueExhausted = false;
				return;
			}
			if (mixedQueue[0]?.isStarter) {
				mixedIndex = 0;
				queueExhausted = false;
				return;
			}
			mixedIndex = nextIdx;
			queueExhausted = true;
			return;
		}

		if (!isTextGameMode(selection)) return;
		const queue = taskQueues[selection] ?? [];
		let nextIdx = (taskIndices[selection] ?? 0) + 1;
		while (
			nextIdx < queue.length &&
			!queue[nextIdx].isStarter &&
			answeredTaskIds.has(queue[nextIdx].id)
		) {
			nextIdx += 1;
		}
		if (nextIdx < queue.length) {
			taskIndices = { ...taskIndices, [selection]: nextIdx };
			queueExhausted = false;
			return;
		}
		if (queue[0]?.isStarter) {
			taskIndices = { ...taskIndices, [selection]: 0 };
			queueExhausted = false;
			return;
		}
		taskIndices = { ...taskIndices, [selection]: nextIdx };
		queueExhausted = true;
	}

	function handleSkip() {
		if (!effectiveTextMode || submitting) return;
		feedback = {
			tone: 'info',
			text: t('Skipped.', 'अर्को प्रश्न।'),
			key: Date.now()
		};
		advanceTask(false);
	}

	function recordSessionCompletion() {
		sessionCompleted += 1;
	}

	async function refreshPoints() {
		if (!sessionUser) return;
		try {
			points = await getMyPoints();
		} catch {
			// Keep existing points snapshot if refresh fails.
		}
	}

	function resetTurnstile() {
		if (!needsTurnstile) return;
		turnstileToken = '';
		turnstileResetKey += 1;
	}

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
					t('Could not save your answer.', 'उत्तर सुरक्षित गर्न सकिएन।');
				return;
			}
			recordSessionCompletion();
			feedback = {
				tone: 'success',
				text: t('Thanks! Your answer was saved.', 'धन्यवाद! तपाईंको उत्तर सुरक्षित भयो।'),
				key: Date.now()
			};
			advanceTask(true);
		} catch {
			formError = t(
				'You appear to be offline. Your answer is still here.',
				'इन्टरनेट छैन जस्तो छ। तपाईंको उत्तर यहीँ छ।'
			);
		} finally {
			resetTurnstile();
			submitting = false;
		}
	}

	async function handleSubmit() {
		if (!effectiveTextMode || !activeTask || submitting) return;
		formError = '';

		const built = buildSubmissionPayload(effectiveTextMode, activeTask, draft);
		if (!built.ok) {
			formError = pickText(prefs.locale, built.errorEn, built.errorNe);
			return;
		}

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
			advanceTask(false);
			return;
		}

		if (!cc0Consent) {
			consentPromptedForTask = true;
			formError = t(
				'Tick the box above before sending.',
				'पठाउनुअघि माथिको बक्समा चिह्न लगाउनुहोस्।'
			);
			await tick();
			consentGateEl?.querySelector<HTMLInputElement>('input[type="checkbox"]')?.focus();
			return;
		}

		if (needsTurnstile && !turnstileToken) {
			formError = t(
				'Complete the check above before sending.',
				'पठाउनुअघि माथिको जाँच पूरा गर्नुहोस्।'
			);
			return;
		}

		if (legacyActive) {
			await submitLegacy(effectiveTextMode, built.payload);
			return;
		}

		submitting = true;
		try {
			const input = buildSubmissionInput({
				mode: effectiveTextMode,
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
			advanceTask(true);
		} catch (error) {
			if (error instanceof ApiError) {
				if (isApiUnavailableError(error)) {
					if (error.status !== 0) await probeLegacyStorage();
					if (error.status !== 0 && legacyStorage && LEGACY_MODES.has(effectiveTextMode)) {
						apiStatus = 'practice';
						formError = t(
							'Could not reach the main server. Tap Send again to save it here.',
							'मुख्य सर्भर भेटिएन। यहीँ सुरक्षित गर्न फेरि पठाउनुहोस् थिच्नुहोस्।'
						);
					} else {
						formError = t(
							'Could not reach the server. Your answer is still here; try again soon.',
							'सर्भर भेटिएन। तपाईंको उत्तर यहीँ छ; केही बेरमा फेरि प्रयास गर्नुहोस्।'
						);
					}
				} else if (error.status === 429 && error.retryAfter) {
					formError = t(
						`Too fast. Wait ${error.retryAfter} seconds and try again.`,
						`अलि छिटो भयो। ${formatNumber(error.retryAfter)} सेकेन्ड पर्खेर फेरि प्रयास गर्नुहोस्।`
					);
				} else {
					formError = error.errors[0] ?? error.message;
				}
			} else {
				formError = t(
					'Could not send right now. Please try again.',
					'अहिले पठाउन सकिएन। कृपया फेरि प्रयास गर्नुहोस्।'
				);
			}
			resetTurnstile();
		} finally {
			submitting = false;
		}
	}

	function handleSingleLineKeydown(event: KeyboardEvent) {
		if (event.key !== 'Enter') return;
		if (event.shiftKey || event.ctrlKey || event.metaKey || event.altKey) return;
		event.preventDefault();
		if (event.isComposing || event.keyCode === 229 || event.repeat) return;
		void handleSubmit();
	}

	function handleTextareaKeydown(event: KeyboardEvent) {
		if (event.key !== 'Enter' || (!event.ctrlKey && !event.metaKey)) return;
		event.preventDefault();
		if (event.isComposing || event.keyCode === 229 || event.repeat) return;
		void handleSubmit();
	}

	async function applyPreetiText(text: string, replace: boolean) {
		if (ownMode && activeOwnDevaField) {
			const prev = ownPrompt[activeOwnDevaField];
			const next = replace ? text : prev ? `${prev} ${text}` : text;
			ownPrompt = { ...ownPrompt, [activeOwnDevaField]: next };
		} else if (effectiveTextMode === 'vocabulary_verify' && draft.verdict === 'misspelling') {
			const next = replace ? text : draft.correction ? `${draft.correction} ${text}` : text;
			draft = { ...draft, correction: next };
		} else {
			const next = replace ? text : draft.text ? `${draft.text} ${text}` : text;
			draft = { ...draft, text: next };
		}
		onAnswerEdited();
		moreOpen = false;
		await tick();
		nepaliInputRef?.focus();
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
		onAnswerEdited();
	}

	function handleSuggestionKeydown(event: KeyboardEvent, index: number, offered: string[]) {
		const total = offered.length + 1;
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
		onAnswerEdited();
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
		onAnswerEdited();
		nepaliInputRef?.focus();
	}

	function toggleChooser() {
		chooserOpen = !chooserOpen;
		if (chooserOpen) moreOpen = false;
	}

	function toggleMore() {
		moreOpen = !moreOpen;
		if (moreOpen) chooserOpen = false;
	}

	function handleWindowKeydown(event: KeyboardEvent) {
		if (event.key !== 'Escape') return;
		if (chooserOpen) {
			event.preventDefault();
			chooserOpen = false;
			chooserTriggerEl?.focus();
		} else if (moreOpen) {
			event.preventDefault();
			moreOpen = false;
			moreTriggerEl?.focus();
		}
	}

	function formatNumber(n: number): string {
		try {
			return new Intl.NumberFormat(isNe ? 'ne-NP' : 'en-US').format(n);
		} catch {
			return String(n);
		}
	}
</script>

<svelte:window onkeydown={handleWindowKeydown} />

<svelte:head>
	<title>{t('Nepali Practice | Akshar (अक्षर)', 'नेपाली अभ्यास | अक्षर (Akshar)')}</title>
	<meta
		name="description"
		content={t(
			'Short Nepali word and sentence games. Answer one quick question at a time to help phones learn Nepali.',
			'नेपाली शब्द र वाक्यका छोटा खेलहरू। एक पटकमा एउटा सजिलो प्रश्नको उत्तर दिएर फोनलाई नेपाली सिकाउनुहोस्।'
		)}
	/>
</svelte:head>

<div class={['play-shell', (isEmbeddedPanel || showPhoneticPreview) && 'wide']}>
	{#if showPhoneticPreview}
		<section class="phonetic-view">
			<div class="phonetic-top">
				<div>
					<h1>{t('Direct Nepali layout', 'प्रत्यक्ष नेपाली लेआउट')}</h1>
					<p class="lead-line">
						{t('Type Nepali letters directly on your keyboard.', 'आफ्नो किबोर्डबाट सिधै नेपाली अक्षर लेख्नुहोस्।')}
					</p>
				</div>
				<div class="phonetic-actions">
					<button type="button" class="btn btn-primary" onclick={() => (showPhoneticPreview = false)}>
						{t('Back to Nepali practice', 'नेपाली अभ्यासमा फर्कनुहोस्')}
					</button>
					<a href="/keyboard" class="btn btn-outline">
						{t('All keyboard layouts', 'सबै किबोर्ड लेआउट')}
					</a>
				</div>
			</div>
			<NepaliUnicodePhoneticPreview />
		</section>
	{:else}
		<LetterTrail locale={prefs.locale} count={sessionCompleted} />

		<header class="play-head">
			<div class="play-title">
				<h1>{t('Nepali practice', 'नेपाली अभ्यास')}</h1>
				{#if feedback}
					{#key feedback.key}
						<p class={`feedback-line ${feedback.tone}`} role="status" aria-live="polite">
							<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
								{#if feedback.tone === 'success'}
									<path d="m5 13 4 4L19 7" />
								{:else}
									<path d="M5 12h14M13 6l6 6-6 6" />
								{/if}
							</svg>
							<span>
								{roundComplete && feedback.tone === 'success'
									? t('All 8 letters! New ones come next.', '८ वटै अक्षर जम्मा भए! अब नयाँ अक्षर आउँछन्।')
									: feedback.text}
							</span>
						</p>
					{/key}
				{:else}
					<p class="lead-line">
						{t('Answer and collect letters.', 'उत्तर दिनुहोस्, अक्षर जम्मा गर्नुहोस्।')}
					</p>
				{/if}
			</div>
			<div class="play-buddy"><KeyBuddy mood={buddyMood} hop={sessionCompleted} /></div>
		</header>

		{#if isEmbeddedPanel}
			<div class="embedded-nav">
				<button type="button" class="quiet-trigger" onclick={() => void selectGame('mixed')}>
					<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
						<path d="m15 18-6-6 6-6" />
					</svg>
					<span>{t('Back to mixed games', 'मिश्रित खेलमा फर्कनुहोस्')}</span>
				</button>
			</div>

			{#if selection === 'voice_prompt'}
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
									? t(
											`Sent! +${ev.pointsPending} points waiting.`,
											`पठाइयो! +${formatNumber(ev.pointsPending)} अङ्क प्रतीक्षामा।`
										)
									: t('Thanks! Your voice recording was sent.', 'धन्यवाद! तपाईंको आवाज पठाइयो।'),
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
					onSwitchToVerify={() => void selectGame('voice_verify')}
				/>
			{:else if selection === 'voice_verify'}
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
					onSwitchToRecord={() => void selectGame('voice_prompt')}
				/>
			{:else if selection === 'roman_nepali_verify'}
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
			{/if}
		{:else}
			<section class="task-card" aria-label={selectedGameLabel}>
				{#if loadingTasks}
					<div class="stage-state" role="status" aria-live="polite">
						<ExpressiveLoadingIndicator
							size="md"
							contained={true}
							label={t('Loading question', 'प्रश्न लोड हुँदैछ')}
						/>
						<span>{t('Loading…', 'लोड हुँदैछ…')}</span>
					</div>
				{:else if !activeTask || !parsedPrompt || !effectiveTextMode || (!ownMode && queueExhausted)}
					<div class="stage-empty">
						<h2>{t('All done for now', 'अहिलेलाई सबै सकियो')}</h2>
						<p>{t('You answered every open question here.', 'तपाईंले यहाँका सबै प्रश्नको उत्तर दिनुभयो।')}</p>
						<div class="empty-actions">
							<button
								type="button"
								class="btn btn-primary"
								onclick={() => {
									if (selection === 'mixed') void loadMixedTasks(true);
									else if (isTextGameMode(selection)) void loadTasksForMode(selection, true);
								}}
							>
								{t('Check for more', 'थप प्रश्न हेर्नुहोस्')}
							</button>
							<button
								type="button"
								class="btn btn-ghost"
								onclick={() => {
									if (selection === 'mixed') seedMixedStarter();
									else if (isTextGameMode(selection)) seedStarterQueue(selection);
								}}
							>
								{t('Practice again', 'फेरि अभ्यास गर्नुहोस्')}
							</button>
							{#if canContribute}
								<button type="button" class="btn btn-ghost" onclick={() => toggleOwnMode(true)}>
									{t('Add your own', 'आफ्नै थप्नुहोस्')}
								</button>
							{/if}
						</div>
					</div>
				{:else}
					{#key `${effectiveTextMode}-${ownMode ? 'own' : activeTask.id}-${promptEpoch}`}
						<div class="task-body">
							{#if ownMode}
								<div class="own-section">
									{#if selection === 'mixed' && availableOwnModes.length > 1}
										<div class="form-field">
											<label for="own-kind">{t('Kind of question', 'प्रश्नको प्रकार')}</label>
											<select
												id="own-kind"
												bind:value={ownTextMode}
												onchange={() => {
													ownPrompt = emptyOwnPrompt();
													draft = createEmptyDraft();
													formError = '';
												}}
											>
												{#each availableOwnModes as m (m.id)}
													<option value={m.id}>{pickText(prefs.locale, m.shortEn, m.shortNe)}</option>
												{/each}
											</select>
										</div>
									{/if}

									{#if effectiveTextMode === 'transliteration'}
										<div class="form-field">
											<label for="own-roman">{t('Text in English letters', 'अङ्ग्रेजी अक्षरको पाठ')}</label>
											<input
												id="own-roman"
												type="text"
												lang="en"
												class="plain-input"
												maxlength="400"
												autocomplete="off"
												spellcheck="false"
												bind:value={ownPrompt.roman}
												oninput={onAnswerEdited}
											/>
										</div>
									{:else if effectiveTextMode === 'reverse_transliteration'}
										<NepaliInput
											id="own-devanagari"
											label={t('Nepali text', 'नेपाली पाठ')}
											bind:value={ownPrompt.devanagari}
											maxlength={500}
											disabled={submitting}
											oninput={onAnswerEdited}
										/>
									{:else if effectiveTextMode === 'word_correction'}
										<NepaliInput
											id="own-observed"
											label={t('Wrong Nepali spelling', 'गलत नेपाली हिज्जे')}
											bind:value={ownPrompt.observed}
											maxlength={120}
											disabled={submitting}
											oninput={onAnswerEdited}
										/>
										<div class="form-field">
											<label for="own-observed-roman">
												{t('What you typed (optional)', 'तपाईंले टाइप गरेको (ऐच्छिक)')}
											</label>
											<input
												id="own-observed-roman"
												type="text"
												lang="en"
												class="plain-input"
												maxlength="80"
												autocomplete="off"
												spellcheck="false"
												bind:value={ownPrompt.roman}
												oninput={onAnswerEdited}
											/>
										</div>
									{:else if effectiveTextMode === 'best_suggestion'}
										<div class="form-field">
											<label for="own-input">{t('What you typed', 'तपाईंले टाइप गरेको')}</label>
											<input
												id="own-input"
												type="text"
												lang="en"
												class="plain-input"
												maxlength="120"
												autocomplete="off"
												spellcheck="false"
												bind:value={ownPrompt.input}
												oninput={onAnswerEdited}
											/>
										</div>
										<NepaliInput
											id="own-offered"
											label={t('Word choices, separated by commas', 'शब्द विकल्पहरू, अल्पविरामले छुट्याएर')}
											bind:value={ownPrompt.offered}
											maxlength={600}
											disabled={submitting}
											oninput={onAnswerEdited}
										/>
									{:else if effectiveTextMode === 'vocabulary_verify'}
										<NepaliInput
											id="own-word"
											label={t('Nepali word', 'नेपाली शब्द')}
											bind:value={ownPrompt.word}
											maxlength={80}
											disabled={submitting}
											oninput={onAnswerEdited}
										/>
									{:else if effectiveTextMode === 'translation'}
										<div class="form-field">
											<label for="own-source-lang">{t('Direction', 'दिशा')}</label>
											<select id="own-source-lang" bind:value={ownPrompt.sourceLang}>
												<option value="en">{t('English to Nepali', 'अङ्ग्रेजीबाट नेपाली')}</option>
												<option value="ne">{t('Nepali to English', 'नेपालीबाट अङ्ग्रेजी')}</option>
											</select>
										</div>
										{#if ownPrompt.sourceLang === 'ne'}
											<NepaliInput
												id="own-source"
												label={t('Sentence to translate', 'अनुवाद गर्ने वाक्य')}
												bind:value={ownPrompt.sourceText}
												rows={2}
												maxlength={500}
												disabled={submitting}
												oninput={onAnswerEdited}
											/>
										{:else}
											<div class="form-field">
												<label for="own-source">{t('Sentence to translate', 'अनुवाद गर्ने वाक्य')}</label>
												<textarea
													id="own-source"
													rows="2"
													lang="en"
													class="plain-input"
													maxlength="500"
													bind:value={ownPrompt.sourceText}
													oninput={onAnswerEdited}
												></textarea>
											</div>
										{/if}
									{:else if effectiveTextMode === 'sentence_improvement'}
										<NepaliInput
											id="own-original"
											label={t('Sentence to fix', 'मिलाउनुपर्ने वाक्य')}
											bind:value={ownPrompt.original}
											rows={2}
											maxlength={500}
											disabled={submitting}
											oninput={onAnswerEdited}
										/>
									{/if}
									<p class="form-hint">
										{t(
											'Leave out names, phone numbers and private details.',
											'नाम, फोन नम्बर र निजी विवरण नलेख्नुहोस्।'
										)}
									</p>
								</div>
							{:else if effectiveTextMode === 'transliteration'}
								<p class="stimulus latin-stimulus" lang="en">{parsedPrompt.roman}</p>
							{:else if effectiveTextMode === 'reverse_transliteration'}
								<p class="stimulus deva-stimulus" lang="ne">{parsedPrompt.devanagari}</p>
							{:else if effectiveTextMode === 'translation'}
								<p
									class={`stimulus ${parsedPrompt.sourceLang === 'ne' ? 'deva-stimulus' : 'latin-stimulus'}`}
									lang={parsedPrompt.sourceLang}
								>
									{parsedPrompt.sourceText}
								</p>
							{:else if effectiveTextMode === 'word_correction'}
								<div class="stimulus-group">
									<div class="word-line">
										<p class="stimulus deva-stimulus wrong-word" lang="ne">{parsedPrompt.observed}</p>
										{#if parsedPrompt.roman}
											<span class="roman-clue" lang="en">({parsedPrompt.roman})</span>
										{/if}
									</div>
									{#if parsedPrompt.context}
										<p class="context-line deva" lang="ne">{parsedPrompt.context}</p>
									{/if}
								</div>
							{:else if effectiveTextMode === 'best_suggestion'}
								<div class="stimulus-group">
									<p id="best-choice-label" class="task-question">
										{t('Pick the best Nepali word', 'सही नेपाली शब्द छान्नुहोस्')}
									</p>
									<p class="stimulus latin-stimulus" lang="en">{parsedPrompt.input}</p>
								</div>
							{:else if effectiveTextMode === 'sentence_improvement'}
								<div class="stimulus-group">
									<p class="stimulus deva-stimulus" lang="ne">{parsedPrompt.original}</p>
									<button type="button" class="copy-sentence-btn" onclick={copyOriginalSentence}>
										{t('Copy to edit', 'सच्याउन सार्नुहोस्')}
									</button>
								</div>
							{:else if effectiveTextMode === 'vocabulary_verify'}
								<div class="stimulus-group">
									<p id="word-verdict-label" class="task-question">
										{t('Is this a real Nepali word?', 'के यो साँच्चिकै नेपाली शब्द हो?')}
									</p>
									<p class="stimulus deva-stimulus word-stimulus" lang="ne">{parsedPrompt.word}</p>
								</div>
							{/if}

							<!-- Answer input -->
							{#if effectiveTextMode === 'transliteration'}
								<NepaliInput
									bind:this={nepaliInputRef}
									id="answer-transliteration"
									label={t('Write this in Nepali', 'यसलाई नेपालीमा लेख्नुहोस्')}
									bind:value={draft.text}
									placeholder={t('e.g. नमस्ते', 'जस्तै: नमस्ते')}
									maxlength={400}
									disabled={submitting}
									oninput={onAnswerEdited}
									onenter={() => void handleSubmit()}
								/>
							{:else if effectiveTextMode === 'reverse_transliteration'}
								<div class="form-field">
									<label for="answer-reverse">
										{t('Write this in English letters', 'यसलाई अङ्ग्रेजी अक्षरमा लेख्नुहोस्')}
									</label>
									<input
										id="answer-reverse"
										type="text"
										lang="en"
										class="plain-input"
										bind:this={plainInputRef}
										bind:value={draft.text}
										oninput={onAnswerEdited}
										onkeydown={handleSingleLineKeydown}
										placeholder="e.g. namaste"
										maxlength="400"
										autocomplete="off"
										autocapitalize="off"
										spellcheck="false"
										disabled={submitting}
									/>
								</div>
							{:else if effectiveTextMode === 'translation'}
								{#if parsedPrompt.sourceLang === 'en'}
									<NepaliInput
										bind:this={nepaliInputRef}
										id="answer-translation"
										label={t('Write this in Nepali', 'यसलाई नेपालीमा लेख्नुहोस्')}
										bind:value={draft.text}
										rows={2}
										maxlength={500}
										disabled={submitting}
										oninput={onAnswerEdited}
									/>
								{:else}
									<div class="form-field">
										<label for="answer-translation">
											{t('Write this in English', 'यसलाई अङ्ग्रेजीमा लेख्नुहोस्')}
										</label>
										<textarea
											id="answer-translation"
											rows="2"
											lang="en"
											class="plain-input"
											bind:this={plainInputRef}
											bind:value={draft.text}
											oninput={onAnswerEdited}
											onkeydown={handleTextareaKeydown}
											maxlength="500"
											disabled={submitting}
										></textarea>
									</div>
								{/if}
							{:else if effectiveTextMode === 'word_correction'}
								<NepaliInput
									bind:this={nepaliInputRef}
									id="answer-correction"
									label={t('Write the right spelling', 'सही हिज्जे लेख्नुहोस्')}
									bind:value={draft.text}
									placeholder={t('e.g. परीक्षा', 'जस्तै: परीक्षा')}
									maxlength={120}
									disabled={submitting}
									oninput={onAnswerEdited}
									onenter={() => void handleSubmit()}
								/>
							{:else if effectiveTextMode === 'best_suggestion'}
								<div
									class="choice-grid"
									role="radiogroup"
									aria-labelledby={ownMode ? undefined : 'best-choice-label'}
									aria-label={ownMode ? t('Pick the best Nepali word', 'सही नेपाली शब्द छान्नुहोस्') : undefined}
								>
									{#each parsedPrompt.offered as option, idx (option)}
										<button
											type="button"
											role="radio"
											aria-checked={!draft.noneFit && draft.selectedSuggestion === option}
											tabindex={(!draft.noneFit && draft.selectedSuggestion === option) ||
											(!draft.selectedSuggestion && !draft.noneFit && idx === 0)
												? 0
												: -1}
											class={[
												'choice-btn',
												!draft.noneFit && draft.selectedSuggestion === option && 'selected'
											]}
											onclick={() => selectSuggestionOption(option, false)}
											onkeydown={(e) => handleSuggestionKeydown(e, idx, parsedPrompt.offered)}
										>
											<span class="choice-dot" aria-hidden="true"></span>
											<span class="choice-deva deva" lang="ne">{option}</span>
										</button>
									{/each}

									<button
										type="button"
										role="radio"
										aria-checked={draft.noneFit}
										tabindex={draft.noneFit ? 0 : -1}
										class={['choice-btn none-btn', draft.noneFit && 'selected']}
										onclick={() => selectSuggestionOption(null, true)}
										onkeydown={(e) =>
											handleSuggestionKeydown(e, parsedPrompt.offered.length, parsedPrompt.offered)}
									>
										<span class="choice-dot" aria-hidden="true"></span>
										<span class="choice-text">{t('None of these', 'यीमध्ये कुनै होइन')}</span>
									</button>
								</div>
							{:else if effectiveTextMode === 'sentence_improvement'}
								<NepaliInput
									bind:this={nepaliInputRef}
									id="answer-sentence"
									label={t('Write a better sentence', 'वाक्य मिलाएर लेख्नुहोस्')}
									bind:value={draft.text}
									rows={2}
									maxlength={500}
									disabled={submitting}
									oninput={onAnswerEdited}
								/>

								<details class="quiet-details">
									<summary>{t('What did you fix? (optional)', 'के मिलाउनुभयो? (ऐच्छिक)')}</summary>
									<div class="category-pills">
										{#each SENTENCE_ISSUE_CATEGORIES as cat (cat.id)}
											<ExpressiveToggle
												variant="chip"
												checked={draft.categories.includes(cat.id)}
												onchange={() => toggleSentenceCategory(cat.id)}
												label={pickText(prefs.locale, cat.labelEn, cat.labelNe)}
												lang={prefs.locale}
											/>
										{/each}
									</div>
								</details>
							{:else if effectiveTextMode === 'vocabulary_verify'}
								<div
									class="choice-grid"
									role="radiogroup"
									aria-labelledby={ownMode ? undefined : 'word-verdict-label'}
									aria-label={ownMode ? t('Is this a real Nepali word?', 'के यो साँच्चिकै नेपाली शब्द हो?') : undefined}
								>
									{#each VOCAB_VERDICT_OPTIONS as option, idx (option.id)}
										<button
											type="button"
											role="radio"
											aria-checked={draft.verdict === option.id}
											tabindex={draft.verdict === option.id || (!draft.verdict && idx === 0) ? 0 : -1}
											class={['choice-btn', draft.verdict === option.id && 'selected']}
											onclick={() => selectVocabVerdict(option.id)}
											onkeydown={(e) => handleVerdictKeydown(e, idx)}
										>
											<span class="choice-dot" aria-hidden="true"></span>
											<span class="choice-text">
												{pickText(prefs.locale, option.labelEn, option.labelNe)}
											</span>
										</button>
									{/each}
								</div>

								{#if draft.verdict === 'regional'}
									<div class="form-field">
										<label for="vocab-region">
											{t('Where is this word used?', 'यो शब्द कहाँ बोलिन्छ?')}
										</label>
										<select id="vocab-region" bind:value={draft.region} onchange={onAnswerEdited}>
											<option value="">{t('Pick a place…', 'ठाउँ छान्नुहोस्…')}</option>
											<optgroup label={t('Nepali dialects', 'नेपाली भाषिकाहरू')}>
												{#each varietyRegions as region (region.id)}
													<option value={region.id}>
														{pickText(prefs.locale, region.labelEn, region.labelNe)}
													</option>
												{/each}
											</optgroup>
											<optgroup label={t('Provinces of Nepal', 'नेपालका प्रदेशहरू')}>
												{#each provinceRegions as region (region.id)}
													<option value={region.id}>
														{pickText(prefs.locale, region.labelEn, region.labelNe)}
													</option>
												{/each}
											</optgroup>
										</select>
									</div>
								{:else if draft.verdict === 'misspelling'}
									<NepaliInput
										bind:this={nepaliInputRef}
										id="vocab-correction"
										label={t('Write the right spelling', 'सही हिज्जे लेख्नुहोस्')}
										bind:value={draft.correction}
										maxlength={120}
										disabled={submitting}
										oninput={onAnswerEdited}
										onenter={() => void handleSubmit()}
									/>
								{/if}
							{/if}

							{#if storesAnswer && legacyActive && needsRomanizedForm(effectiveTextMode, activeTask.payload)}
								<div class="form-field">
									<label for="legacy-roman">
										{t('Your answer in English letters', 'तपाईंको उत्तर अङ्ग्रेजी अक्षरमा')}
									</label>
									<input
										id="legacy-roman"
										type="text"
										lang="en"
										class="plain-input"
										maxlength="400"
										autocomplete="off"
										spellcheck="false"
										bind:value={romanizedForm}
										oninput={onAnswerEdited}
									/>
								</div>
							{/if}

							{#if storesAnswer && legacyActive && effectiveTextMode === 'sentence_improvement'}
								<div class="form-field">
									<label for="legacy-tag">{t('Kind of sentence', 'वाक्यको प्रकार')}</label>
									<select id="legacy-tag" bind:value={sentenceTag}>
										{#each LEGACY_SENTENCE_TAGS as tag (tag.id)}
											<option value={tag.id}>{pickText(prefs.locale, tag.labelEn, tag.labelNe)}</option>
										{/each}
									</select>
								</div>
							{/if}

							{#if showInlineConsent}
								<div class="consent-gate" bind:this={consentGateEl}>
									<SimpleConsent bind:accepted={cc0Consent} onchange={() => (formError = '')} />
								</div>
							{/if}

							{#if showTurnstile}
								<TurnstileWidget
									siteKey={turnstileSiteKey}
									onToken={(token) => (turnstileToken = token)}
									resetKey={turnstileResetKey}
								/>
							{/if}

							{#if formError}
								<p class="error-text" role="alert" aria-live="assertive">{formError}</p>
							{/if}

							<div class="action-row">
								<button
									type="button"
									class="btn btn-primary main-btn"
									disabled={submitting}
									onclick={() => void handleSubmit()}
								>
									{#if submitting}
										<ExpressiveLoadingIndicator
											size="sm"
											label={t('Sending', 'पठाउँदै')}
										/>
										<span>{t('Sending…', 'पठाउँदै…')}</span>
									{:else if storesAnswer}
										{t('Send', 'पठाउनुहोस्')}
									{:else}
										{t('Next', 'अर्को')}
									{/if}
								</button>

								{#if ownMode}
									<button
										type="button"
										class="btn btn-ghost skip-btn"
										disabled={submitting}
										onclick={() => toggleOwnMode(false)}
									>
										{t('Back to questions', 'प्रश्नहरूमा फर्कनुहोस्')}
									</button>
								{:else}
									<button
										type="button"
										class="btn btn-ghost skip-btn"
										disabled={submitting}
										onclick={handleSkip}
									>
										{t('Skip', 'छोड्नुहोस्')}
									</button>
								{/if}
							</div>
						</div>
					{/key}
				{/if}
			</section>
		{/if}

		{#if sessionCompleted > 0 && (sessionUser || features?.accounts)}
			<p class="quiet-status" aria-live="polite">
				{#if sessionUser}
					<span>
						{t(
							`${formatNumber(points?.balances.verified ?? 0)} points`,
							`${formatNumber(points?.balances.verified ?? 0)} अङ्क`
						)}
						{#if (points?.balances.pending ?? 0) > 0}
							{t(
								` (${formatNumber(points?.balances.pending ?? 0)} waiting)`,
								` (${formatNumber(points?.balances.pending ?? 0)} प्रतीक्षामा)`
							)}
						{/if}
					</span>
					<span aria-hidden="true">·</span>
					<a href="/profile">{t('Profile', 'प्रोफाइल')}</a>
				{:else}
					<a href="/signin?returnTo=%2Fplayground">
						{t('Sign in to save points', 'अङ्क जोड्न साइन इन गर्नुहोस्')}
					</a>
				{/if}
			</p>
		{/if}

		<div class="controls-bar">
			<button
				type="button"
				class={['quiet-trigger', chooserOpen && 'open']}
				aria-expanded={chooserOpen}
				aria-controls="game-chooser-panel"
				bind:this={chooserTriggerEl}
				onclick={toggleChooser}
			>
				<span>{t('Choose a game', 'खेल छान्नुहोस्')}</span>
				<svg viewBox="0 0 24 24" width="16" height="16" class="chevron" aria-hidden="true">
					<path d="m6 9 6 6 6-6" />
				</svg>
			</button>

			<button
				type="button"
				class={['quiet-trigger', moreOpen && 'open']}
				aria-expanded={moreOpen}
				aria-controls="playground-more-panel"
				bind:this={moreTriggerEl}
				onclick={toggleMore}
			>
				<span>{t('More', 'थप')}</span>
				<svg viewBox="0 0 24 24" width="16" height="16" class="chevron" aria-hidden="true">
					<path d="m6 9 6 6 6-6" />
				</svg>
			</button>
		</div>

		{#if chooserOpen}
			<div
				id="game-chooser-panel"
				class="quiet-panel"
				role="region"
				aria-label={t('Choose a game', 'खेल छान्नुहोस्')}
			>
				<div class="game-list">
					<button
						type="button"
						class={['game-item', selection === 'mixed' && 'active']}
						aria-pressed={selection === 'mixed'}
						onclick={() => void selectGame('mixed')}
					>
						<span class="game-sign" lang="ne" aria-hidden="true">{GAME_SIGNS.mixed}</span>
						<span>{t('A bit of everything', 'सबै मिसाएर')}</span>
					</button>
					{#each GAME_MODES as mode (mode.id)}
						<button
							type="button"
							class={['game-item', selection === mode.id && 'active']}
							aria-pressed={selection === mode.id}
							onclick={() => void selectGame(mode.id)}
						>
							<span class="game-sign" lang="ne" aria-hidden="true">{GAME_SIGNS[mode.id]}</span>
							<span>{pickText(prefs.locale, mode.shortEn, mode.shortNe)}</span>
						</button>
					{/each}
				</div>
			</div>
		{/if}

		{#if moreOpen}
			<div
				id="playground-more-panel"
				class="quiet-panel more-panel"
				role="region"
				aria-label={t('More', 'थप')}
			>
				{#if !isEmbeddedPanel}
					<details class="more-sub">
						<summary>{t('Preeti converter', 'प्रीतिबाट नेपाली')}</summary>
						<div class="more-sub-body">
							<PreetiTool
								canInsert={canInsertPreeti}
								onInsert={(text) => void applyPreetiText(text, false)}
								onReplace={(text) => void applyPreetiText(text, true)}
							/>
						</div>
					</details>
				{/if}

				{#if !isEmbeddedPanel && canContribute}
					<div class="more-row">
						<button
							type="button"
							class="btn btn-outline more-action-btn"
							disabled={submitting}
							onclick={() => toggleOwnMode(!ownMode)}
						>
							{ownMode
								? t('Back to questions', 'प्रश्नहरूमा फर्कनुहोस्')
								: t('Add your own question', 'आफ्नै प्रश्न थप्नुहोस्')}
						</button>
					</div>
				{/if}

				<div class="more-links">
					<a href="/keyboard">{t('Free keyboard', 'स्वतन्त्र किबोर्ड')}</a>
					<button
						type="button"
						class="inline-link-btn"
						onclick={() => {
							moreOpen = false;
							showPhoneticPreview = true;
						}}
					>
						{t('Direct Nepali layout', 'प्रत्यक्ष नेपाली लेआउट')}
					</button>
					{#if sessionUser}
						<a href="/profile">{t('Profile', 'प्रोफाइल')}</a>
					{:else if features?.accounts}
						<a href="/signin?returnTo=%2Fplayground">{t('Sign in', 'साइन इन')}</a>
					{/if}
				</div>

				{#if !isEmbeddedPanel && (legacyActive || apiStatus === 'practice' || activeTask?.isStarter || (currentQueueTask && !ownMode))}
					<p class="more-note">
						{#if legacyActive}
							{t(
								'Answers in this kind are saved to the website review queue under CC0-1.0.',
								'यस खेलका उत्तरहरू CC0-1.0 अन्तर्गत वेबसाइटको समीक्षा लाममा सुरक्षित हुन्छन्।'
							)}
						{:else if apiStatus === 'practice' || activeTask?.isStarter}
							{t(
								'Practice mode: answers stay on your device and are not sent.',
								'अभ्यास मोड: उत्तर तपाईंको फोनमै रहन्छ, कतै पठाइँदैन।'
							)}
						{:else if currentQueueTask && !ownMode}
							{t(
								`Question ${formatNumber(activeIndex + 1)} of ${formatNumber(activeQueue.length)} in this round.`,
								`यो चरणमा प्रश्न ${formatNumber(activeIndex + 1)} / ${formatNumber(activeQueue.length)}।`
							)}
						{/if}
					</p>
				{/if}
			</div>
		{/if}
	{/if}
</div>

<style>
	.play-shell {
		width: 100%;
		max-width: 38rem;
		margin: 0 auto;
		padding: clamp(0.85rem, 2.5vw, 1.5rem) var(--gutter) 3rem;
		display: flex;
		flex-direction: column;
		gap: 0.85rem;
	}

	.play-shell.wide {
		max-width: var(--container-max);
	}

	/* The buddy sits on the top edge of the question card. */
	.play-head {
		display: flex;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem;
	}

	.play-title {
		min-height: 4.2rem;
	}

	.play-buddy {
		flex: none;
		width: clamp(4.75rem, 20vw, 6rem);
		margin: 0 1rem -0.95rem 0;
	}

	.play-head h1 {
		font-size: clamp(1.45rem, 4.5vw, 1.9rem);
		margin: 0 0 0.18rem;
	}

	.lead-line {
		margin: 0;
		font-size: 0.95rem;
		color: var(--ink-secondary);
	}

	.feedback-line {
		margin: 0;
		display: flex;
		align-items: center;
		gap: 0.45rem;
		font-size: 0.9rem;
		font-weight: 600;
	}

	.feedback-line.success {
		color: var(--status-success);
	}

	.feedback-line.info {
		color: var(--ink-muted);
	}

	.feedback-line svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	/* One single box around the task; no card in a card */
	.task-card {
		background: var(--surface-container-lowest);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		box-shadow: var(--shadow-tonal);
		padding: clamp(1.1rem, 3.5vw, 1.65rem);
	}

	.task-body {
		display: flex;
		flex-direction: column;
		gap: 1rem;
	}

	.stimulus-group {
		display: flex;
		flex-direction: column;
		gap: 0.4rem;
	}

	.task-question {
		margin: 0;
		font-size: 0.95rem;
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.stimulus {
		margin: 0;
		color: var(--ink-primary);
		word-break: break-word;
	}

	.latin-stimulus {
		font-family: var(--font-display);
		font-size: clamp(1.35rem, 4.5vw, 1.85rem);
		font-weight: 700;
		line-height: 1.35;
	}

	.deva-stimulus {
		font-family: var(--font-display);
		font-size: clamp(1.45rem, 5vw, 2rem);
		font-weight: 700;
		line-height: 1.48;
		letter-spacing: 0;
	}

	.word-stimulus {
		font-size: clamp(1.8rem, 6vw, 2.4rem);
		line-height: 1.38;
	}

	.word-line {
		display: flex;
		flex-wrap: wrap;
		align-items: baseline;
		gap: 0.35rem 0.65rem;
	}

	.wrong-word {
		color: var(--accent-primary-text);
	}

	.roman-clue {
		font-size: 0.95rem;
		color: var(--ink-muted);
	}

	.context-line {
		margin: 0;
		font-size: 1rem;
		line-height: 1.6;
		color: var(--ink-secondary);
	}

	.copy-sentence-btn {
		align-self: flex-start;
		min-height: 44px;
		padding: 0.35rem 0.95rem;
		border-radius: var(--radius-pill);
		border: 0;
		background: var(--secondary-container);
		color: var(--on-secondary-container);
		font-size: 0.88rem;
		font-weight: 600;
		cursor: pointer;
	}

	.plain-input {
		min-height: 48px;
		font-size: 1.08rem;
		line-height: 1.55;
	}

	/* Answers and Send are keys: a visible edge that goes down when pressed. */
	.choice-btn,
	.main-btn {
		--edge: var(--surface-container-highest);
		box-shadow: 0 4px 0 var(--edge);
	}

	.main-btn {
		--edge: var(--accent-primary-hover);
	}

	.choice-btn.selected {
		--edge: var(--accent-primary);
	}

	.choice-btn:active,
	.main-btn:active:not(:disabled) {
		transform: translateY(3px);
		box-shadow: 0 1px 0 var(--edge);
	}

	/* Choice buttons for Pick the best word & Is it a word */
	.choice-grid {
		display: grid;
		grid-template-columns: repeat(2, minmax(0, 1fr));
		gap: 0.6rem;
	}

	@media (max-width: 21rem) {
		.choice-grid {
			grid-template-columns: 1fr;
		}
	}

	.choice-btn {
		display: flex;
		align-items: center;
		gap: 0.6rem;
		min-height: 52px;
		padding: 0.65rem 0.9rem;
		border-radius: var(--radius-lg);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-low);
		color: var(--ink-primary);
		text-align: left;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast),
			box-shadow var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.choice-btn:hover:not(.selected) {
			background: var(--surface-container-high);
		}
	}

	.choice-btn.selected {
		border-color: var(--accent-primary);
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.none-btn {
		grid-column: 1 / -1;
		border-style: dashed;
		border-color: var(--border-control);
	}

	.choice-dot {
		width: 18px;
		height: 18px;
		border-radius: 50%;
		border: 2px solid var(--border-control);
		flex-shrink: 0;
	}

	.choice-btn.selected .choice-dot {
		border-color: var(--accent-primary);
		background: var(--accent-primary);
		box-shadow: inset 0 0 0 3px var(--surface-container-lowest);
	}

	.choice-deva {
		font-size: 1.3rem;
		font-weight: 600;
		line-height: 1.4;
	}

	.choice-text {
		font-size: 0.95rem;
		font-weight: 600;
		line-height: 1.35;
	}

	/* Optional sentence-fix tags */
	.quiet-details {
		font-size: 0.9rem;
		color: var(--ink-muted);
	}

	.quiet-details summary {
		padding: 0.62rem 0;
		min-height: 44px;
		cursor: pointer;
		font-weight: 600;
	}

	.category-pills {
		display: flex;
		flex-wrap: wrap;
		gap: 0.45rem;
		padding-top: 0.45rem;
	}

	/* Add-your-own section */
	.own-section {
		display: flex;
		flex-direction: column;
		gap: 0.75rem;
		padding-bottom: 0.75rem;
		border-bottom: 1px solid var(--outline-hairline);
	}

	.consent-gate {
		padding-top: 0.15rem;
	}

	.error-text {
		margin: 0;
		font-size: 0.92rem;
		font-weight: 600;
		color: var(--status-danger);
	}

	/* One main button + quiet Skip */
	.action-row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.65rem;
		padding-top: 0.25rem;
	}

	.main-btn {
		min-height: 48px;
		min-width: 8.5rem;
		padding: 0.65rem 1.6rem;
		font-size: 1rem;
	}

	.skip-btn {
		min-height: 48px;
		color: var(--ink-muted);
	}

	/* Quiet points line after the first answer */
	.quiet-status {
		margin: 0;
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.45rem;
		font-size: 0.88rem;
		color: var(--ink-muted);
	}

	.quiet-status a,
	.more-links a {
		display: inline-flex;
		align-items: center;
		min-height: 44px;
		font-weight: 600;
		text-decoration: underline;
		text-underline-offset: 0.18em;
	}

	/* Bottom Choose a game & More controls */
	.controls-bar {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.35rem 0.9rem;
	}

	.quiet-trigger {
		display: inline-flex;
		align-items: center;
		gap: 0.35rem;
		min-height: 44px;
		padding: 0.4rem 0.75rem;
		border: 0;
		border-radius: var(--radius-pill);
		background: transparent;
		color: var(--ink-secondary);
		font-size: 0.92rem;
		font-weight: 600;
		cursor: pointer;
		touch-action: manipulation;
	}

	@media (hover: hover) and (pointer: fine) {
		.quiet-trigger:hover {
			background: var(--state-hover);
			color: var(--ink-primary);
		}
	}

	.quiet-trigger.open {
		background: var(--surface-container);
		color: var(--ink-primary);
	}

	.quiet-trigger svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.quiet-trigger.open .chevron {
		transform: rotate(180deg);
	}

	.quiet-panel {
		padding: 0.9rem 1rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
	}

	.game-list {
		display: grid;
		grid-template-columns: repeat(2, minmax(0, 1fr));
		gap: 0.45rem;
	}

	.game-item {
		display: flex;
		flex-direction: column;
		gap: 0.15rem;
		min-height: 44px;
		padding: 0.7rem 0.9rem;
		border: 1px solid transparent;
		border-radius: var(--radius-md);
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-size: 0.9rem;
		font-weight: 600;
		text-align: left;
		cursor: pointer;
		touch-action: manipulation;
	}

	@media (hover: hover) and (pointer: fine) {
		.game-item:hover:not(.active) {
			background: var(--surface-container-high);
		}
	}

	.game-sign {
		color: var(--accent-primary-text);
		font-family: var(--font-display);
		font-size: 1.3rem;
		font-weight: 700;
		line-height: 1.5;
	}

	.game-item.active {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.more-panel {
		display: flex;
		flex-direction: column;
		gap: 0.85rem;
	}

	.more-sub summary {
		padding: 0.62rem 0;
		min-height: 44px;
		font-size: 0.94rem;
		font-weight: 600;
		color: var(--ink-primary);
		cursor: pointer;
	}

	.more-sub-body {
		padding-top: 0.55rem;
	}

	.more-row {
		display: flex;
		flex-wrap: wrap;
		gap: 0.5rem;
	}

	.more-action-btn {
		min-height: 44px;
		font-size: 0.9rem;
	}


	.more-links {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.4rem 1.1rem;
		font-size: 0.9rem;
	}

	.inline-link-btn {
		min-height: 44px;
		padding: 0.25rem 0;
		border: 0;
		background: transparent;
		color: var(--accent-primary-text);
		font-size: inherit;
		font-weight: 600;
		text-decoration: underline;
		text-underline-offset: 0.18em;
		cursor: pointer;
	}

	.more-note {
		margin: 0;
		font-size: 0.84rem;
		color: var(--ink-muted);
	}

	/* Loading & Empty */
	.stage-state {
		display: flex;
		align-items: center;
		gap: 0.85rem;
		padding: 1.25rem 0;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.stage-empty {
		display: flex;
		flex-direction: column;
		gap: 0.65rem;
	}

	.stage-empty h2 {
		font-size: 1.25rem;
		margin: 0;
	}

	.stage-empty p {
		margin: 0;
	}

	.empty-actions {
		display: flex;
		flex-wrap: wrap;
		gap: 0.55rem;
		padding-top: 0.25rem;
	}

	/* Embedded voice/verify return bar */
	.embedded-nav {
		display: flex;
		align-items: center;
	}

	/* Legacy ?tab=phonetic compatibility view */
	.phonetic-view {
		display: flex;
		flex-direction: column;
		gap: 1.25rem;
	}

	.phonetic-top {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem;
		padding-bottom: 1rem;
		border-bottom: 1px solid var(--outline-hairline);
	}

	.phonetic-top h1 {
		font-size: clamp(1.45rem, 4vw, 1.9rem);
		margin: 0 0 0.2rem;
	}

	.phonetic-actions {
		display: flex;
		flex-wrap: wrap;
		gap: 0.55rem;
	}

	@media (prefers-contrast: more) {
		.task-card,
		.choice-btn,
		.quiet-panel,
		.game-item {
			border-color: var(--border-control);
		}
	}
</style>
