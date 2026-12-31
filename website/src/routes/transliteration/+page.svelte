<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { onMount, tick } from 'svelte';
	import type { PageData } from './$types';
	import WordReportModal from '$lib/components/WordReportModal.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		FloatingToolbar,
		SplitButton,
		type ConnectedButtonItem,
		type SplitButtonMenuItem
	} from '$lib/components/m3e';
	import { EngineClient, type EngineInfo } from '$lib/engine/workerClient';
	import { pickText } from '$lib/i18n';
	import lexiconFacts from '$lib/lexiconFacts.json';
	import { usePreferences } from '$lib/preferences.svelte';
	import { replaceSample } from '$lib/sampleText';
	import {
		DEFAULT_ROMANIZED_SAMPLE,
		WORKSPACE_SAMPLES,
		applyEngineResult,
		buildWordReportDraft,
		clearWorkspace,
		countTextMetrics,
		createWorkspaceState,
		findTokenAtRomanOffset,
		isNfcNormalized,
		loadWorkspaceSample,
		normalizeWorkspaceUnicode,
		redoWorkspace,
		resetManualUnicodeToTokens,
		selectCandidateOverride,
		selectWorkspaceToken,
		undoWorkspace,
		updateManualUnicodeOutput,
		updateRomanizedInput,
		type AlignedWorkspaceToken
	} from '$lib/transliteration/workspace';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	let ws = $state(createWorkspaceState());
	/** The example in the editor, until the visitor types their own text. */
	let untouchedSample = DEFAULT_ROMANIZED_SAMPLE;
	const isSampleInput = () => untouchedSample !== '' && ws.input === untouchedSample;
	const isSampleOutput = () => isSampleInput() && ws.manualOutput === null;
	let outputMode = $state<'tokens' | 'unicode'>('tokens');
	let engineClient: EngineClient | null = null;
	let engineInfo = $state<EngineInfo | null>(null);
	let dictStatus = $state<'starter' | 'loading' | 'ready' | 'paused' | 'error'>('starter');

	let romanTextareaEl = $state<HTMLTextAreaElement | null>(null);
	let unicodeTextareaEl = $state<HTMLTextAreaElement | null>(null);
	let reportToolbarBtnEl = $state<HTMLButtonElement | null>(null);
	let wordPickerEl = $state<HTMLDivElement | null>(null);
	let contextMenuEl = $state<HTMLDivElement | null>(null);

	let copiedFull = $state(false);
	let copiedShare = $state(false);
	let copiedWord = $state(false);
	let nfcConfirmed = $state(false);
	let liveAnnouncement = $state('');

	let showInlineAlternatives = $state(false);
	let wordPickerOpen = $state(false);

	// Custom origin-aware desktop right-click context menu state
	let contextMenu = $state<{
		open: boolean;
		tokenIndex: number;
		x: number;
		y: number;
		originX: 'left' | 'right';
		originY: 'top' | 'bottom';
		showAlternatives: boolean;
		triggerEl: HTMLElement | null;
	}>({
		open: false,
		tokenIndex: -1,
		x: 0,
		y: 0,
		originX: 'left',
		originY: 'top',
		showAlternatives: false,
		triggerEl: null
	});

	// Word reporting modal state (strictly in-memory, never via URL query params)
	let reportModalOpen = $state(false);
	let reportModeHint = $state<'report' | 'suggest'>('report');
	let reportDraft = $state<{
		romanized: string;
		observed: string;
		surroundingContext: string;
	}>({
		romanized: '',
		observed: '',
		surroundingContext: ''
	});
	let reportTriggerEl = $state<HTMLElement | null>(null);

	let copyFullTimer: ReturnType<typeof setTimeout> | null = null;
	let copyShareTimer: ReturnType<typeof setTimeout> | null = null;
	let copyWordTimer: ReturnType<typeof setTimeout> | null = null;
	let nfcTimer: ReturnType<typeof setTimeout> | null = null;
	let longPressTimer: ReturnType<typeof setTimeout> | null = null;
	let longPressTriggered = false;

	const wordTokens = $derived(ws.tokens.filter((t) => t.isWord));
	const selectedToken = $derived<AlignedWorkspaceToken | null>(
		ws.selectedTokenIndex !== null && ws.tokens[ws.selectedTokenIndex]?.isWord
			? ws.tokens[ws.selectedTokenIndex]
			: (wordTokens[0] ?? null)
	);
	const contextMenuToken = $derived<AlignedWorkspaceToken | null>(
		contextMenu.open && ws.tokens[contextMenu.tokenIndex]?.isWord
			? ws.tokens[contextMenu.tokenIndex]
			: null
	);

	const romanMetrics = $derived(countTextMetrics(ws.input));
	const nepaliMetrics = $derived(countTextMetrics(ws.output));
	const outputIsNfc = $derived(isNfcNormalized(ws.output));
	const canShareNatively = $derived(
		typeof navigator !== 'undefined' && typeof navigator.share === 'function'
	);

	const outputModeItems = $derived<ConnectedButtonItem[]>([
		{
			id: 'tokens',
			label: pickText(prefs.locale, 'Interactive words', 'शब्द चयन'),
			lang: prefs.locale
		},
		{
			id: 'unicode',
			label: pickText(prefs.locale, 'Unicode text', 'युनिकोड पाठ'),
			lang: prefs.locale
		}
	]);

	const copyPrimaryLabel = $derived(
		copiedFull
			? pickText(prefs.locale, 'Copied', 'कपी भयो')
			: copiedShare
				? pickText(prefs.locale, 'Copied text', 'पाठ कपी भयो')
				: pickText(prefs.locale, 'Copy', 'कपी')
	);

	const copyMenuItems = $derived<SplitButtonMenuItem[]>([
		{
			id: 'share',
			label: canShareNatively
				? pickText(prefs.locale, 'Share text', 'पाठ सेयर गर्नुहोस्')
				: pickText(prefs.locale, 'Shareable copy', 'साझा कपी'),
			description: pickText(
				prefs.locale,
				'Clean NFC Nepali text only (never placed in a URL)',
				'शुद्ध NFC नेपाली पाठ मात्र (URL मा कहिल्यै राखिँदैन)'
			),
			lang: prefs.locale,
			onSelect: () => void shareOrCopyCleanText()
		},
		{
			id: 'copy-word',
			label: copiedWord
				? pickText(prefs.locale, 'Word copied', 'शब्द कपी भयो')
				: pickText(prefs.locale, 'Copy selected word', 'छानिएको शब्द कपी'),
			description: selectedToken
				? `${selectedToken.selected} (${selectedToken.raw})`
				: pickText(prefs.locale, 'Select a word on the right first', 'पहिले दायाँबाट शब्द छान्नुहोस्'),
			disabled: !selectedToken,
			lang: prefs.locale,
			onSelect: () => {
				if (selectedToken) void copySingleWord(selectedToken.selected);
			}
		},
		{
			id: 'report-word',
			label: pickText(prefs.locale, 'Report a word', 'शब्द रिपोर्ट गर्नुहोस्'),
			description: selectedToken
				? pickText(
						prefs.locale,
						`Suggest a correction for ${selectedToken.selected}`,
						`${selectedToken.selected} को सुधार सुझाउनुहोस्`
					)
				: pickText(prefs.locale, 'Report an incorrect spelling', 'गलत हिज्जे रिपोर्ट गर्नुहोस्'),
			lang: prefs.locale,
			onSelect: () =>
				openReportModalForToken(selectedToken?.tokenIndex ?? null, 'report', reportToolbarBtnEl)
		}
	]);

	function handleOutputModeChange(next: string) {
		const mode = next === 'unicode' ? 'unicode' : 'tokens';
		outputMode = mode;
		if (mode === 'unicode') {
			void tick().then(() => unicodeTextareaEl?.focus());
		}
	}

	function formatCount(n: number): string {
		return new Intl.NumberFormat(prefs.locale === 'ne' ? 'ne-NP' : 'en-US').format(n);
	}

	function announce(en: string, ne: string) {
		liveAnnouncement = pickText(prefs.locale, en, ne);
	}

	async function syncWithEngineWorker(input: string, overrides: Record<number, string>) {
		if (!engineClient) return;
		if (!input) return;
		try {
			const snapshotOverrides = { ...overrides };
			const result = await engineClient.transliterateSentence(input, snapshotOverrides, 6);
			if (result) {
				ws = applyEngineResult(ws, input, snapshotOverrides, result);
			}
		} catch {
			// Synchronous local engine output remains active if worker restarts
		}
	}

	async function loadFullLexiconNow() {
		if (!engineClient || dictStatus === 'loading' || dictStatus === 'ready') return;
		dictStatus = 'loading';
		try {
			const info = await engineClient.loadFullDictionary();
			engineInfo = info;
			dictStatus = info.fullDictLoaded ? 'ready' : 'starter';
			void syncWithEngineWorker(ws.input, ws.overrides);
		} catch {
			dictStatus = 'error';
		}
	}

	onMount(() => {
		const client = new EngineClient();
		engineClient = client;

		void client
			.start()
			.then((info) => {
				engineInfo = info;
				if (info.fullDictLoaded) {
					dictStatus = 'ready';
				}
				void syncWithEngineWorker(ws.input, ws.overrides);
			})
			.catch(() => {
				// Built-in synchronous engine continues seamlessly
			});

		const navConn = (
			navigator as Navigator & { connection?: { saveData?: boolean } }
		).connection;
		let idleHandle: number | ReturnType<typeof setTimeout> | null = null;
		let usingIdleCallback = false;

		if (navConn?.saveData) {
			dictStatus = 'paused';
		} else if (typeof requestIdleCallback === 'function') {
			usingIdleCallback = true;
			idleHandle = requestIdleCallback(() => void loadFullLexiconNow(), { timeout: 6000 });
		} else {
			idleHandle = setTimeout(() => void loadFullLexiconNow(), 900);
		}

		return () => {
			if (idleHandle !== null) {
				if (usingIdleCallback && typeof cancelIdleCallback === 'function') {
					cancelIdleCallback(idleHandle as number);
				} else {
					clearTimeout(idleHandle as ReturnType<typeof setTimeout>);
				}
			}
			if (copyFullTimer) clearTimeout(copyFullTimer);
			if (copyShareTimer) clearTimeout(copyShareTimer);
			if (copyWordTimer) clearTimeout(copyWordTimer);
			if (nfcTimer) clearTimeout(nfcTimer);
			if (longPressTimer) clearTimeout(longPressTimer);
			client.dispose();
			engineClient = null;
		};
	});

	function handleRomanInput(event: Event) {
		untouchedSample = '';
		const target = event.currentTarget as HTMLTextAreaElement;
		ws = updateRomanizedInput(ws, target.value, {
			now: Date.now(),
			coalesceMs: 420
		});
		const caretTok = findTokenAtRomanOffset(ws.tokens, target.selectionStart ?? target.value.length);
		if (caretTok) {
			ws = selectWorkspaceToken(ws, caretTok.tokenIndex);
		}
		void syncWithEngineWorker(ws.input, ws.overrides);
	}

	function syncCaretToToken() {
		if (!romanTextareaEl) return;
		const caretTok = findTokenAtRomanOffset(ws.tokens, romanTextareaEl.selectionStart ?? 0);
		if (caretTok && caretTok.tokenIndex !== ws.selectedTokenIndex) {
			ws = selectWorkspaceToken(ws, caretTok.tokenIndex);
		}
	}

	function handleUnicodeInput(event: Event) {
		const target = event.currentTarget as HTMLTextAreaElement;
		ws = updateManualUnicodeOutput(ws, target.value, {
			now: Date.now(),
			coalesceMs: 420
		});
	}

	function performUndo() {
		if (ws.undoStack.length === 0) return;
		ws = undoWorkspace(ws);
		void syncWithEngineWorker(ws.input, ws.overrides);
		announce('Undid last change.', 'पछिल्लो परिवर्तन पूर्ववत् गरियो।');
	}

	function performRedo() {
		if (ws.redoStack.length === 0) return;
		ws = redoWorkspace(ws);
		void syncWithEngineWorker(ws.input, ws.overrides);
		announce('Redid change.', 'परिवर्तन पुनः लागू गरियो।');
	}

	function performClear() {
		closeContextMenu(false);
		wordPickerOpen = false;
		ws = clearWorkspace(ws);
		romanTextareaEl?.focus();
		announce('Cleared workspace.', 'कार्यक्षेत्र खाली गरियो।');
	}

	function applySample(roman: string) {
		closeContextMenu(false);
		wordPickerOpen = false;
		outputMode = 'tokens';
		ws = loadWorkspaceSample(ws, roman);
		untouchedSample = ws.input;
		void syncWithEngineWorker(ws.input, ws.overrides);
	}

	function applyCandidate(tokenIndex: number, candidateText: string) {
		ws = selectCandidateOverride(ws, tokenIndex, candidateText);
		void syncWithEngineWorker(ws.input, ws.overrides);
		announce(`Selected ${candidateText}.`, `${candidateText} छानियो।`);
	}

	function performNfcNormalize() {
		ws = normalizeWorkspaceUnicode(ws);
		nfcConfirmed = true;
		if (nfcTimer) clearTimeout(nfcTimer);
		nfcTimer = setTimeout(() => {
			nfcConfirmed = false;
		}, 2500);
		announce('Normalized Nepali output to Unicode NFC.', 'नेपाली पाठ NFC युनिकोडमा शुद्ध गरियो।');
	}

	function restoreLiveTokens() {
		ws = resetManualUnicodeToTokens(ws);
		outputMode = 'tokens';
		void syncWithEngineWorker(ws.input, ws.overrides);
	}

	async function writeClipboard(text: string): Promise<boolean> {
		if (!text || typeof navigator === 'undefined') return false;
		try {
			await navigator.clipboard.writeText(text);
			return true;
		} catch {
			return false;
		}
	}

	async function copyFullOutput() {
		if (!ws.output) return;
		const ok = await writeClipboard(ws.output);
		if (!ok) return;
		copiedFull = true;
		if (copyFullTimer) clearTimeout(copyFullTimer);
		copyFullTimer = setTimeout(() => {
			copiedFull = false;
		}, 2500);
		announce('Copied Nepali Unicode text.', 'नेपाली युनिकोड पाठ कपी गरियो।');
	}

	async function shareOrCopyCleanText() {
		if (!ws.output) return;
		const cleanText = ws.output.normalize('NFC');
		if (typeof navigator !== 'undefined' && typeof navigator.share === 'function') {
			try {
				await navigator.share({ text: cleanText });
				return;
			} catch (err) {
				if (err instanceof DOMException && err.name === 'AbortError') return;
			}
		}
		const ok = await writeClipboard(cleanText);
		if (!ok) return;
		copiedShare = true;
		if (copyShareTimer) clearTimeout(copyShareTimer);
		copyShareTimer = setTimeout(() => {
			copiedShare = false;
		}, 2500);
		announce('Copied shareable Nepali text.', 'सेयर गर्न मिल्ने नेपाली पाठ कपी गरियो।');
	}

	async function copySingleWord(word: string) {
		if (!word) return;
		const ok = await writeClipboard(word.normalize('NFC'));
		if (!ok) return;
		copiedWord = true;
		if (copyWordTimer) clearTimeout(copyWordTimer);
		copyWordTimer = setTimeout(() => {
			copiedWord = false;
		}, 2500);
		announce(`Copied ${word}.`, `${word} कपी गरियो।`);
	}

	function openReportModalForToken(
		tokenIndex: number | null,
		mode: 'report' | 'suggest' = 'report',
		trigger: HTMLElement | null = null
	) {
		closeContextMenu(false);
		wordPickerOpen = false;

		const draft = buildWordReportDraft(ws, tokenIndex);
		reportDraft = draft
			? {
					romanized: draft.romanized,
					observed: draft.observed,
					surroundingContext: draft.surroundingContext
				}
			: {
					romanized: '',
					observed: '',
					surroundingContext: ws.output.normalize('NFC').trim().slice(0, 180)
				};
		reportModeHint = mode;
		reportTriggerEl =
			trigger ??
			(typeof document !== 'undefined' ? (document.activeElement as HTMLElement | null) : null);
		reportModalOpen = true;
	}

	async function toggleToolbarWordPicker() {
		closeContextMenu(false);
		if (wordTokens.length <= 1) {
			openReportModalForToken(
				selectedToken?.tokenIndex ?? null,
				'report',
				reportToolbarBtnEl
			);
			return;
		}
		wordPickerOpen = !wordPickerOpen;
		if (wordPickerOpen) {
			await tick();
			const activeBtn =
				wordPickerEl?.querySelector<HTMLButtonElement>('[data-selected="true"]') ??
				wordPickerEl?.querySelector<HTMLButtonElement>('button[data-word-choice]');
			activeBtn?.focus();
		}
	}

	function handleWordPickerKeydown(event: KeyboardEvent) {
		if (event.isComposing || event.keyCode === 229) return;
		if (event.key === 'Escape') {
			event.preventDefault();
			wordPickerOpen = false;
			reportToolbarBtnEl?.focus();
			return;
		}
		if (!['ArrowRight', 'ArrowLeft', 'ArrowDown', 'ArrowUp'].includes(event.key) || !wordPickerEl) {
			return;
		}
		const choices = Array.from(
			wordPickerEl.querySelectorAll<HTMLButtonElement>('button[data-word-choice]')
		);
		if (choices.length === 0) return;
		const idx = choices.indexOf(document.activeElement as HTMLButtonElement);
		if (idx < 0) return;
		event.preventDefault();
		const delta = event.key === 'ArrowRight' || event.key === 'ArrowDown' ? 1 : -1;
		const next = choices[(idx + delta + choices.length) % choices.length];
		next?.focus();
	}

	async function openContextMenuAt(
		tokenIndex: number,
		clientX: number,
		clientY: number,
		trigger: HTMLElement | null
	) {
		wordPickerOpen = false;
		ws = selectWorkspaceToken(ws, tokenIndex);

		const menuWidth = 248;
		const menuHeight = 220;
		const vw = typeof window !== 'undefined' ? window.innerWidth : 1024;
		const vh = typeof window !== 'undefined' ? window.innerHeight : 768;

		const flipX = clientX + menuWidth > vw - 12;
		const flipY = clientY + menuHeight > vh - 12;
		const clampedX = Math.max(12, flipX ? clientX - menuWidth : clientX);
		const clampedY = Math.max(12, flipY ? clientY - menuHeight : clientY);

		contextMenu = {
			open: true,
			tokenIndex,
			x: clampedX,
			y: clampedY,
			originX: flipX ? 'right' : 'left',
			originY: flipY ? 'bottom' : 'top',
			showAlternatives: false,
			triggerEl: trigger
		};

		await tick();
		const firstItem = contextMenuEl?.querySelector<HTMLButtonElement>('[role="menuitem"]');
		firstItem?.focus();
	}

	function closeContextMenu(restoreFocus = true) {
		if (!contextMenu.open) return;
		const trigger = contextMenu.triggerEl;
		contextMenu = { ...contextMenu, open: false, showAlternatives: false };
		if (restoreFocus && trigger) {
			trigger.focus();
		}
	}

	function handleTokenContextMenu(
		event: MouseEvent,
		tokenIndex: number
	) {
		event.preventDefault();
		const btn = event.currentTarget as HTMLElement;
		void openContextMenuAt(tokenIndex, event.clientX, event.clientY, btn);
	}

	function handleTokenPointerDown(event: PointerEvent, tokenIndex: number) {
		if (event.pointerType !== 'touch') return;
		longPressTriggered = false;
		if (longPressTimer) clearTimeout(longPressTimer);
		longPressTimer = setTimeout(() => {
			longPressTriggered = true;
			ws = selectWorkspaceToken(ws, tokenIndex);
			showInlineAlternatives = true;
			announce(
				'Selected word options ready below.',
				'छानिएको शब्दका विकल्पहरू तल उपलब्ध छन्।'
			);
		}, 420);
	}

	function clearLongPressTimer() {
		if (longPressTimer) {
			clearTimeout(longPressTimer);
			longPressTimer = null;
		}
	}

	function handleTokenClick(tokenIndex: number) {
		if (longPressTriggered) {
			longPressTriggered = false;
			return;
		}
		closeContextMenu(false);
		ws = selectWorkspaceToken(ws, tokenIndex);
	}

	function handleTokenKeydown(event: KeyboardEvent, tokenIndex: number) {
		if (event.isComposing || event.keyCode === 229) return;
		const target = event.currentTarget as HTMLElement;

		if (event.key === 'ContextMenu' || (event.shiftKey && event.key === 'F10')) {
			event.preventDefault();
			const rect = target.getBoundingClientRect();
			void openContextMenuAt(tokenIndex, rect.left, rect.bottom + 6, target);
			return;
		}

		if (event.key === 'ArrowRight' || event.key === 'ArrowLeft') {
			const container = target.closest('.tokens-canvas');
			if (!container) return;
			const allButtons = Array.from(
				container.querySelectorAll<HTMLButtonElement>('button.word-token')
			);
			const currentPos = allButtons.indexOf(target as HTMLButtonElement);
			if (currentPos < 0) return;
			event.preventDefault();
			const step = event.key === 'ArrowRight' ? 1 : -1;
			const nextPos = (currentPos + step + allButtons.length) % allButtons.length;
			const nextBtn = allButtons[nextPos];
			if (nextBtn) {
				nextBtn.focus();
				const nextIdx = Number(nextBtn.dataset.tokenIndex);
				if (!Number.isNaN(nextIdx)) {
					ws = selectWorkspaceToken(ws, nextIdx);
				}
			}
		}
	}

	function handleContextMenuKeydown(event: KeyboardEvent) {
		if (event.isComposing || event.keyCode === 229) return;
		if (event.key === 'Escape') {
			event.preventDefault();
			closeContextMenu(true);
			return;
		}
		if (!contextMenuEl) return;
		const items = Array.from(
			contextMenuEl.querySelectorAll<HTMLButtonElement>('[role="menuitem"]:not([disabled])')
		);
		if (items.length === 0) return;
		const currentIdx = items.indexOf(document.activeElement as HTMLButtonElement);

		if (event.key === 'ArrowDown') {
			event.preventDefault();
			const next = items[(currentIdx + 1) % items.length];
			next?.focus();
		} else if (event.key === 'ArrowUp') {
			event.preventDefault();
			const prev = items[(currentIdx - 1 + items.length) % items.length];
			prev?.focus();
		} else if (event.key === 'Home') {
			event.preventDefault();
			items[0]?.focus();
		} else if (event.key === 'End') {
			event.preventDefault();
			items[items.length - 1]?.focus();
		} else if (event.key === 'Tab') {
			closeContextMenu(false);
		}
	}

	function handleGlobalKeydown(event: KeyboardEvent) {
		if (event.isComposing || event.keyCode === 229) return;
		if (event.repeat) return;
		if (reportModalOpen) return;

		const mod = event.metaKey || event.ctrlKey;
		if (!mod) return;

		if (event.shiftKey && event.code === 'KeyC') {
			event.preventDefault();
			void copyFullOutput();
			return;
		}

		if (event.shiftKey && event.code === 'KeyR') {
			event.preventDefault();
			openReportModalForToken(selectedToken?.tokenIndex ?? null, 'report', reportToolbarBtnEl);
			return;
		}

		if ((event.shiftKey && event.code === 'KeyZ') || (!event.metaKey && !event.shiftKey && event.code === 'KeyY')) {
			event.preventDefault();
			performRedo();
			return;
		}

		if (!event.shiftKey && !event.altKey && event.code === 'KeyZ') {
			event.preventDefault();
			performUndo();
		}
	}

	function handleWindowPointerDown(event: PointerEvent) {
		const target = event.target as Node | null;
		if (contextMenu.open && contextMenuEl && target && !contextMenuEl.contains(target)) {
			closeContextMenu(false);
		}
		if (
			wordPickerOpen &&
			wordPickerEl &&
			target &&
			!wordPickerEl.contains(target) &&
			reportToolbarBtnEl &&
			!reportToolbarBtnEl.contains(target)
		) {
			wordPickerOpen = false;
		}
	}
</script>

<svelte:window
	onkeydown={handleGlobalKeydown}
	onpointerdown={handleWindowPointerDown}
	onscroll={() => {
		if (contextMenu.open) closeContextMenu(false);
	}}
	onresize={() => {
		if (contextMenu.open) closeContextMenu(false);
	}}
/>

<svelte:head>
	<title>
		{pickText(
			prefs.locale,
			'Romanized Nepali Transliteration | Akshar (अक्षर)',
			'रोमनाइज्ड नेपाली रूपान्तरण | अक्षर (Akshar)'
		)}
	</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			`Type Romanized Nepali and edit live Devanagari Unicode locally in your browser with Akshar's rule engine and ${lexiconFacts.entriesText}-word lexicon.`,
			`अक्षरको स्थानीय नियम इन्जिन र ${lexiconFacts.entriesText} शब्दको शब्दकोशमार्फत ब्राउजरमै रोमनाइज्ड नेपालीबाट शुद्ध देवनागरी युनिकोड लेख्नुहोस्।`
		)}
	/>
</svelte:head>

<div class="sr-only" aria-live="polite">{liveAnnouncement}</div>

<section class="workspace-page">
	<div class="container workspace-shell">
		<header class="workspace-top">
			<div class="title-group">
				<h1>
					{pickText(
						prefs.locale,
						'Romanized Nepali transliteration',
						'रोमनाइज्ड नेपाली रूपान्तरण'
					)}
				</h1>
				<p class="subtitle">
					{pickText(
						prefs.locale,
						'Type Romanized Nepali on the left. Click, tap, or right-click any Devanagari word on the right for alternatives or corrections.',
						'बायाँपट्टि रोमनाइज्ड नेपाली लेख्नुहोस्। विकल्प छान्न वा सुधार रिपोर्ट गर्न दायाँपट्टिको कुनै पनि देवनागरी शब्दमा थिच्नुहोस् वा राइट-क्लिक गर्नुहोस्।'
					)}
				</p>
			</div>

			<div class="top-controls">
				<div class="engine-pill" role="status">
					<span class="engine-version">
						{pickText(prefs.locale, 'Engine', 'इन्जिन')}
						<code>{engineInfo?.engineVersion ?? 'local'}</code>
					</span>
					<span class="pill-sep" aria-hidden="true">/</span>
					{#if engineInfo?.fullDictLoaded || dictStatus === 'ready'}
						<span class="dict-ready">
							{pickText(
								prefs.locale,
								`${lexiconFacts.entriesText} words loaded`,
								`${lexiconFacts.entriesText} शब्दकोश सक्रिय`
							)}
						</span>
					{:else if dictStatus === 'loading'}
						<span class="dict-loading">
							<ExpressiveLoadingIndicator
								size="sm"
								label={pickText(prefs.locale, 'Loading full dictionary', 'पूर्ण शब्दकोश लोड हुँदैछ')}
							/>
							<span class="dict-muted">
								{pickText(prefs.locale, 'Loading full dictionary…', 'पूर्ण शब्दकोश लोड हुँदैछ…')}
							</span>
						</span>
					{:else}
						<span class="dict-muted">
							{pickText(prefs.locale, 'Starter lexicon', 'आधारभूत शब्दकोश')}
						</span>
						<button type="button" class="load-dict-btn" onclick={loadFullLexiconNow}>
							{pickText(
								prefs.locale,
								`Load ${lexiconFacts.entriesText}`,
								`${lexiconFacts.entriesText} लोड गर्नुहोस्`
							)}
						</button>
					{/if}
				</div>

				<div class="picker-anchor">
					<button
						type="button"
						class="btn btn-outline btn-sm report-toolbar-btn"
						bind:this={reportToolbarBtnEl}
						aria-expanded={wordPickerOpen}
						aria-haspopup="dialog"
						onclick={toggleToolbarWordPicker}
					>
						<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
							<path d="M4 15s1-1 4-1 5 2 8 2 4-1 4-1V3s-1 1-4 1-5-2-8-2-4 1-4 1z" />
							<line x1="4" y1="22" x2="4" y2="15" />
						</svg>
						<span>{pickText(prefs.locale, 'Report a word', 'शब्द रिपोर्ट गर्नुहोस्')}</span>
					</button>

					{#if wordPickerOpen}
						<div
							class="word-picker-popover"
							role="dialog"
							tabindex="-1"
							aria-label={pickText(
								prefs.locale,
								'Choose a word to report or correct',
								'रिपोर्ट वा सुधार गर्न शब्द छान्नुहोस्'
							)}
							bind:this={wordPickerEl}
							onkeydown={handleWordPickerKeydown}
						>
							<p class="picker-heading">
								{pickText(
									prefs.locale,
									'Select a word to report or press Enter on the active word:',
									'रिपोर्ट गर्न शब्द छान्नुहोस् वा सक्रिय शब्दमा Enter थिच्नुहोस्:'
								)}
							</p>
							<div class="picker-chips">
								{#each wordTokens as tok (tok.tokenIndex)}
									<button
										type="button"
										class="picker-chip"
										data-word-choice="true"
										data-selected={selectedToken?.tokenIndex === tok.tokenIndex ? 'true' : undefined}
										class:active={selectedToken?.tokenIndex === tok.tokenIndex}
										onclick={() =>
											openReportModalForToken(tok.tokenIndex, 'report', reportToolbarBtnEl)}
									>
										<span class="deva" lang="ne">{tok.selected}</span>
										<span class="chip-roman" lang="en">{tok.raw}</span>
									</button>
								{/each}
							</div>
						</div>
					{/if}
				</div>
			</div>
		</header>

		<div class="workspace-toolbar-row">
			<FloatingToolbar
				variant="standard"
				ariaLabel={pickText(prefs.locale, 'Editor actions', 'सम्पादक कार्यहरू')}
			>
				<button
					type="button"
					class="tb-btn"
					disabled={ws.undoStack.length === 0}
					title={pickText(prefs.locale, 'Undo (Ctrl/Cmd+Z)', 'पूर्ववत् (Ctrl/Cmd+Z)')}
					aria-label={pickText(prefs.locale, 'Undo', 'पूर्ववत् गर्नुहोस्')}
					onclick={performUndo}
				>
					<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
						<path d="M9 14 4 9l5-5" />
						<path d="M4 9h10.5a5.5 5.5 0 0 1 5.5 5.5a5.5 5.5 0 0 1-5.5 5.5H11" />
					</svg>
					<span>{pickText(prefs.locale, 'Undo', 'पूर्ववत्')}</span>
				</button>

				<button
					type="button"
					class="tb-btn"
					disabled={ws.redoStack.length === 0}
					title={pickText(prefs.locale, 'Redo (Ctrl/Cmd+Shift+Z)', 'पुनः (Ctrl/Cmd+Shift+Z)')}
					aria-label={pickText(prefs.locale, 'Redo', 'पुनः लागू गर्नुहोस्')}
					onclick={performRedo}
				>
					<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
						<path d="m15 14 5-5-5-5" />
						<path d="M20 9H9.5A5.5 5.5 0 0 0 4 14.5A5.5 5.5 0 0 0 9.5 20H13" />
					</svg>
					<span>{pickText(prefs.locale, 'Redo', 'पुनः')}</span>
				</button>

				<button
					type="button"
					class="tb-btn"
					disabled={!ws.input && !ws.output}
					onclick={performClear}
				>
					<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
						<path d="M6 6l12 12M18 6L6 18" />
					</svg>
					<span>{pickText(prefs.locale, 'Clear', 'खाली')}</span>
				</button>

				<span class="tb-sep" aria-hidden="true"></span>

				<button
					type="button"
					class="tb-btn"
					class:confirmed={nfcConfirmed}
					disabled={!ws.output}
					onclick={performNfcNormalize}
					title={pickText(
						prefs.locale,
						'Normalize output to canonical Unicode NFC',
						'मानक NFC युनिकोडमा शुद्ध गर्नुहोस्'
					)}
				>
					<span>
						{nfcConfirmed
							? pickText(prefs.locale, 'NFC ready', 'NFC शुद्ध')
							: 'NFC'}
					</span>
				</button>

				{#if ws.manualOutput !== null}
					<button type="button" class="tb-btn tb-accent" onclick={restoreLiveTokens}>
						{pickText(prefs.locale, 'Sync live', 'लाइभ जोड्नुहोस्')}
					</button>
				{/if}
			</FloatingToolbar>

			<div
				class="samples-bar"
				role="group"
				aria-label={pickText(prefs.locale, 'Sample phrases', 'उदाहरण वाक्यहरू')}
			>
				<span class="samples-label">{pickText(prefs.locale, 'Try:', 'उदाहरण:')}</span>
				{#each WORKSPACE_SAMPLES as sample (sample.id)}
					<button
						type="button"
						class="sample-chip"
						class:active={ws.input === sample.roman}
						onclick={() => applySample(sample.roman)}
					>
						{pickText(prefs.locale, sample.labelEn, sample.labelNe)}
					</button>
				{/each}
			</div>
		</div>

		<div class="editors-grid">
			<!-- LEFT PANEL: ROMANIZED NEPALI INPUT -->
			<section
				class="editor-panel"
				aria-label={pickText(prefs.locale, 'Romanized Nepali input', 'रोमनाइज्ड नेपाली इनपुट')}
			>
				<div class="panel-toolbar">
					<label for="roman-editor" class="panel-title">
						{pickText(prefs.locale, 'Romanized input', 'रोमनाइज्ड इनपुट')}
					</label>
					<span class="panel-lang-tag" lang="en">Latn → देवनागरी</span>
				</div>

				<div class="editor-body">
					<textarea
						id="roman-editor"
						class="roman-textarea"
						lang="en"
						rows="8"
						spellcheck="false"
						autocapitalize="off"
						autocomplete="off"
						bind:this={romanTextareaEl}
						value={ws.input}
						use:replaceSample={isSampleInput}
						oninput={handleRomanInput}
						onclick={syncCaretToToken}
						onkeyup={syncCaretToToken}
						placeholder={pickText(
							prefs.locale,
							'Type Romanized Nepali here, for example: hamro bhasha hamro akshar',
							'यहाँ रोमनाइज्ड नेपाली टाइप गर्नुहोस्, जस्तै: hamro bhasha hamro akshar'
						)}
					></textarea>
				</div>

				<footer class="panel-footer">
					<span class="count-meta">
						{formatCount(romanMetrics.words)}
						{pickText(
							prefs.locale,
							romanMetrics.words === 1 ? 'word' : 'words',
							'शब्द'
						)},
						{formatCount(romanMetrics.characters)}
						{pickText(
							prefs.locale,
							romanMetrics.characters === 1 ? 'character' : 'characters',
							'अक्षर'
						)}
					</span>
					<span class="shortcut-hint">
						{pickText(
							prefs.locale,
							'Shortcuts: Ctrl+Z, Ctrl+Shift+C, Ctrl+Shift+R',
							'सर्टकट: Ctrl+Z, Ctrl+Shift+C, Ctrl+Shift+R'
						)}
					</span>
				</footer>
			</section>

			<!-- RIGHT PANEL: NEPALI UNICODE OUTPUT & INTERACTIVE TOKENS -->
			<section
				class="editor-panel"
				aria-label={pickText(prefs.locale, 'Nepali Unicode output', 'नेपाली युनिकोड नतिजा')}
			>
				<div class="panel-toolbar">
					<ConnectedButtonGroup
						items={outputModeItems}
						value={outputMode}
						onchange={handleOutputModeChange}
						ariaLabel={pickText(prefs.locale, 'Output view mode', 'नतिजा हेर्ने मोड')}
						size="sm"
						variant="tonal"
					/>

					<div class="toolbar-actions">
						<SplitButton
							primaryLabel={copyPrimaryLabel}
							onPrimary={() => void copyFullOutput()}
							menuItems={copyMenuItems}
							variant="primary"
							size="sm"
							disabled={!ws.output}
							align="end"
							primaryLang={prefs.locale}
							toggleAriaLabel={pickText(prefs.locale, 'More copy and report options', 'थप कपी र रिपोर्ट विकल्पहरू')}
							menuAriaLabel={pickText(prefs.locale, 'Output actions', 'नतिजा कार्यहरू')}
						/>
					</div>
				</div>

				<!-- CANDIDATE BAR FOR ACTIVE / SELECTED WORD -->
				<div
					class="candidate-bar"
					aria-label={pickText(
						prefs.locale,
						'Word candidates',
						'शब्दका विकल्पहरू'
					)}
				>
					{#if selectedToken && ws.manualOutput === null}
						<span class="candidate-source" lang="en">{selectedToken.raw}:</span>
						<div class="candidate-list">
							{#each selectedToken.candidates as cand (cand.text)}
								<button
									type="button"
									class="cand-chip deva"
									lang="ne"
									class:selected={selectedToken.selected === cand.text}
									onclick={() => applyCandidate(selectedToken.tokenIndex, cand.text)}
								>
									{cand.text}
								</button>
							{/each}
						</div>
					{:else if ws.manualOutput !== null}
						<span class="candidate-placeholder">
							{pickText(
								prefs.locale,
								'Direct Unicode edit active. Select Sync live to resume word candidates.',
								'प्रत्यक्ष युनिकोड सम्पादन सक्रिय छ। शब्द विकल्पका लागि लाइभ जोड्नुहोस् थिच्नुहोस्।'
							)}
						</span>
					{:else}
						<span class="candidate-placeholder">
							{pickText(
								prefs.locale,
								'Type Romanized Nepali to inspect ranked word candidates.',
								'शब्दका विकल्प हेर्न रोमनाइज्ड नेपाली टाइप गर्नुहोस्।'
							)}
						</span>
					{/if}
				</div>

				<div class="editor-body output-body">
					{#if outputMode === 'unicode'}
						<textarea
							id="unicode-editor"
							class="unicode-textarea deva"
							lang="ne"
							rows="8"
							bind:this={unicodeTextareaEl}
							value={ws.output}
							use:replaceSample={isSampleOutput}
							oninput={handleUnicodeInput}
							placeholder={pickText(
								prefs.locale,
								'Nepali Unicode output appears here...',
								'नेपाली युनिकोड नतिजा यहाँ देखिन्छ...'
							)}
						></textarea>
					{:else if ws.tokens.length === 0}
						<p class="empty-output">
							{pickText(
								prefs.locale,
								'Nepali Devanagari words will appear here as you type.',
								'तपाईंले टाइप गर्दै जाँदा नेपाली देवनागरी शब्दहरू यहाँ देखिनेछन्।'
							)}
						</p>
					{:else}
						<div
							class="tokens-canvas deva"
							lang="ne"
							role="group"
							aria-label={pickText(
								prefs.locale,
								'Interactive Nepali words. Select a word for alternatives or right-click for actions.',
								'अन्तरक्रियात्मक नेपाली शब्दहरू। विकल्पका लागि शब्द छान्नुहोस् वा राइट-क्लिक गर्नुहोस्।'
							)}
						>
							{#each ws.tokens as tok (tok.tokenIndex)}
								{#if tok.isWord}
									<button
										type="button"
										class="word-token deva"
										lang="ne"
										data-token-index={tok.tokenIndex}
										class:selected={selectedToken?.tokenIndex === tok.tokenIndex}
										class:overridden={tok.isOverridden}
										aria-pressed={selectedToken?.tokenIndex === tok.tokenIndex}
										onclick={() => handleTokenClick(tok.tokenIndex)}
										oncontextmenu={(e) => handleTokenContextMenu(e, tok.tokenIndex)}
										onpointerdown={(e) => handleTokenPointerDown(e, tok.tokenIndex)}
										onpointerup={clearLongPressTimer}
										onpointercancel={clearLongPressTimer}
										onpointerleave={clearLongPressTimer}
										onkeydown={(e) => handleTokenKeydown(e, tok.tokenIndex)}
									>{tok.selected}</button>
								{:else}
									<span class="punct-token">{tok.selected}</span>
								{/if}
							{/each}
						</div>
					{/if}
				</div>

				<!-- INLINE SELECTED-WORD ACTION BAR (MOBILE TAP / LONG-PRESS & KEYBOARD FRIENDLY) -->
				{#if outputMode === 'tokens' && selectedToken && ws.manualOutput === null}
					<div
						class="inline-word-bar"
						role="region"
						aria-label={pickText(
							prefs.locale,
							'Actions for selected word',
							'छानिएको शब्दका कार्यहरू'
						)}
					>
						<div class="selected-word-summary">
							<strong class="deva" lang="ne">{selectedToken.selected}</strong>
							<span class="summary-roman" lang="en">({selectedToken.raw})</span>
						</div>

						<div class="inline-word-actions">
							<button
								type="button"
								class="inline-action-btn"
								aria-expanded={showInlineAlternatives}
								onclick={() => (showInlineAlternatives = !showInlineAlternatives)}
							>
								{pickText(prefs.locale, 'Alternatives', 'विकल्पहरू')}
							</button>

							<button
								type="button"
								class="inline-action-btn"
								onclick={(e) =>
									openReportModalForToken(
										selectedToken.tokenIndex,
										'report',
										e.currentTarget as HTMLElement
									)}
							>
								{pickText(prefs.locale, 'Report / Correct word', 'शब्द रिपोर्ट / सुधार')}
							</button>

							<button
								type="button"
								class="inline-action-btn copy-word-btn"
								onclick={() => copySingleWord(selectedToken.selected)}
							>
								<span class="reserved-word-copy">
									{copiedWord
										? pickText(prefs.locale, 'Copied', 'कपी भयो')
										: pickText(prefs.locale, 'Copy word', 'शब्द कपी')}
								</span>
							</button>
						</div>

						{#if showInlineAlternatives && selectedToken.candidates.length > 0}
							<div class="inline-alt-drawer">
								{#each selectedToken.candidates as alt (alt.text)}
									<button
										type="button"
										class="cand-chip deva"
										lang="ne"
										class:selected={selectedToken.selected === alt.text}
										onclick={() => {
											applyCandidate(selectedToken.tokenIndex, alt.text);
											showInlineAlternatives = false;
										}}
									>
										{alt.text}
									</button>
								{/each}
							</div>
						{/if}
					</div>
				{/if}

				<footer class="panel-footer">
					<span class="count-meta">
						{formatCount(nepaliMetrics.words)}
						{pickText(
							prefs.locale,
							nepaliMetrics.words === 1 ? 'word' : 'words',
							'शब्द'
						)},
						{formatCount(nepaliMetrics.characters)}
						{pickText(
							prefs.locale,
							nepaliMetrics.characters === 1 ? 'character' : 'characters',
							'अक्षर'
						)}
					</span>
					<span class="nfc-status">
						{outputIsNfc
							? pickText(prefs.locale, 'Unicode NFC', 'युनिकोड NFC')
							: pickText(prefs.locale, 'Unnormalized text', 'अमानक युनिकोड')}
					</span>
				</footer>
			</section>
		</div>

		<p class="honest-engine-note">
			{pickText(
				prefs.locale,
				"Runs Akshar's rule engine & dictionary locally in your browser; Android also includes an on-device neural re-ranker.",
				'अक्षरको नियम इन्जिन र शब्दकोश तपाईंको ब्राउजरभित्रै स्थानीय रूपमा चल्छ; एन्ड्रोइड एपमा डिभाइसभित्रै चल्ने न्यूरल रि-र्‍याङ्कर पनि समावेश छ।'
			)}
		</p>
	</div>
</section>

<!-- ORIGIN-AWARE DESKTOP RIGHT-CLICK CONTEXT MENU -->
{#if contextMenu.open && contextMenuToken}
	<div
		class="word-context-menu"
		role="menu"
		tabindex="-1"
		aria-label={pickText(
			prefs.locale,
			`Actions for ${contextMenuToken.selected}`,
			`${contextMenuToken.selected} का लागि कार्यहरू`
		)}
		style="left: {contextMenu.x}px; top: {contextMenu.y}px; transform-origin: {contextMenu.originY} {contextMenu.originX};"
		bind:this={contextMenuEl}
		onkeydown={handleContextMenuKeydown}
	>
		<div class="menu-header">
			<strong class="deva" lang="ne">{contextMenuToken.selected}</strong>
			<span lang="en">{contextMenuToken.raw}</span>
		</div>

		<button
			type="button"
			role="menuitem"
			class="menu-item"
			onclick={() =>
				openReportModalForToken(
					contextMenuToken.tokenIndex,
					'report',
					contextMenu.triggerEl
				)}
		>
			{pickText(prefs.locale, 'Report incorrect word', 'गलत शब्द रिपोर्ट गर्नुहोस्')}
		</button>

		<button
			type="button"
			role="menuitem"
			class="menu-item"
			onclick={() =>
				openReportModalForToken(
					contextMenuToken.tokenIndex,
					'suggest',
					contextMenu.triggerEl
				)}
		>
			{pickText(prefs.locale, 'Suggest correction', 'सुधार सुझाउनुहोस्')}
		</button>

		<button
			type="button"
			role="menuitem"
			class="menu-item"
			aria-expanded={contextMenu.showAlternatives}
			onclick={() => {
				contextMenu = {
					...contextMenu,
					showAlternatives: !contextMenu.showAlternatives
				};
			}}
		>
			<span>{pickText(prefs.locale, 'View alternatives', 'विकल्पहरू हेर्नुहोस्')}</span>
			<span class="menu-chevron" aria-hidden="true">
				{contextMenu.showAlternatives ? '−' : '+'}
			</span>
		</button>

		{#if contextMenu.showAlternatives}
			<div class="menu-alternatives">
				{#each contextMenuToken.candidates as cand (cand.text)}
					<button
						type="button"
						role="menuitem"
						class="menu-alt-chip deva"
						lang="ne"
						class:active={contextMenuToken.selected === cand.text}
						onclick={() => {
							applyCandidate(contextMenuToken.tokenIndex, cand.text);
							closeContextMenu(true);
						}}
					>
						{cand.text}
					</button>
				{/each}
			</div>
		{/if}

		<button
			type="button"
			role="menuitem"
			class="menu-item"
			onclick={() => {
				void copySingleWord(contextMenuToken.selected);
				closeContextMenu(true);
			}}
		>
			{pickText(prefs.locale, 'Copy word', 'शब्द कपी गर्नुहोस्')}
		</button>
	</div>
{/if}

<WordReportModal
	open={reportModalOpen}
	romanized={reportDraft.romanized}
	observed={reportDraft.observed}
	surroundingContext={reportDraft.surroundingContext}
	modeHint={reportModeHint}
	engineVersion={engineInfo?.engineVersion ?? ''}
	datasetVersion={lexiconFacts.dictionaryVersion}
	turnstileSiteKey={data.siteConfig?.turnstileSiteKey ?? ''}
	triggerEl={reportTriggerEl}
	onClose={() => (reportModalOpen = false)}
/>

<style>
	.workspace-page {
		padding: clamp(1.5rem, 3vw, 2.25rem) 0 clamp(2.5rem, 5vw, 3.5rem);
	}

	.workspace-shell {
		display: flex;
		flex-direction: column;
		gap: 1.15rem;
	}

	.workspace-top {
		position: relative;
		display: flex;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem 1.5rem;
		flex-wrap: wrap;
	}

	.title-group {
		min-width: 0;
	}

	.title-group h1 {
		margin: 0 0 0.25rem;
		font-size: var(--type-headline-emphasized);
	}

	.subtitle {
		margin: 0;
		font-size: 0.96rem;
		max-width: 64ch;
		color: var(--ink-secondary);
	}

	.top-controls {
		display: flex;
		align-items: center;
		gap: 0.65rem;
		flex-wrap: wrap;
	}

	.engine-pill {
		display: inline-flex;
		align-items: center;
		gap: 0.5rem;
		min-height: 38px;
		padding: 0.3rem 0.85rem;
		border-radius: var(--radius-pill);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		font-size: 0.82rem;
		color: var(--ink-secondary);
		font-variant-numeric: tabular-nums;
	}

	.engine-version code {
		padding: 0.06rem 0.38rem;
		font-size: 0.78rem;
		background: var(--surface-container-lowest);
		border-radius: var(--radius-pill);
	}

	.pill-sep {
		color: var(--ink-muted);
		opacity: 0.6;
	}

	.dict-ready {
		color: var(--status-success);
		font-weight: 600;
	}

	.dict-loading {
		display: inline-flex;
		align-items: center;
		gap: 0.45rem;
	}

	.dict-muted {
		color: var(--ink-muted);
	}

	.load-dict-btn {
		border: 1px solid transparent;
		background: var(--secondary-container);
		color: var(--on-secondary-container);
		border-radius: var(--radius-pill);
		padding: 0.2rem 0.62rem;
		font-size: 0.76rem;
		font-weight: 600;
		cursor: pointer;
		white-space: nowrap;
		transition: background-color var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.load-dict-btn:hover {
			background: var(--surface-container-highest);
		}
	}

	.picker-anchor {
		position: static;
	}

	@media (min-width: 40rem) {
		.picker-anchor {
			position: relative;
		}
	}

	.report-toolbar-btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.75;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.word-picker-popover {
		position: absolute;
		left: 0;
		right: 0;
		top: calc(100% + 0.5rem);
		z-index: 45;
		width: auto;
		padding: 1rem;
		border-radius: var(--radius-xl);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-lowest);
		box-shadow: var(--shadow-floating);
		transform-origin: top center;
	}

	@media (min-width: 40rem) {
		.word-picker-popover {
			left: auto;
			right: 0;
			width: 22.5rem;
			transform-origin: top right;
		}
	}

	.picker-heading {
		margin: 0 0 0.65rem;
		font-size: 0.84rem;
		color: var(--ink-secondary);
	}

	.picker-chips {
		display: flex;
		flex-wrap: wrap;
		gap: 0.42rem;
		max-height: 13rem;
		overflow-y: auto;
		overscroll-behavior: contain;
	}

	.picker-chip {
		display: inline-flex;
		align-items: baseline;
		gap: 0.35rem;
		min-height: 38px;
		padding: 0.32rem 0.72rem;
		border-radius: var(--shape-morph-active);
		border: 1px solid transparent;
		background: var(--surface-container-low);
		color: var(--ink-primary);
		font-size: 0.95rem;
		cursor: pointer;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	.picker-chip.active,
	.picker-chip:hover {
		border-radius: var(--radius-pill);
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.chip-roman {
		font-size: 0.78rem;
		color: var(--ink-muted);
	}

	.picker-chip.active .chip-roman {
		color: var(--on-primary-container);
		opacity: 0.85;
	}

	/* FLOATING TOOLBAR & SAMPLES STRIP */
	.workspace-toolbar-row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem 1.25rem;
	}

	.tb-btn {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		gap: 0.35rem;
		min-height: 36px;
		padding: 0.32rem 0.78rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: transparent;
		color: var(--ink-primary);
		font-size: 0.84rem;
		font-weight: 600;
		white-space: nowrap;
		cursor: pointer;
		user-select: none;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.tb-btn:hover:not(:disabled) {
			background: var(--state-hover);
		}
	}

	.tb-btn:active:not(:disabled) {
		transform: scale(0.97);
	}

	.tb-btn:disabled {
		opacity: 0.45;
		cursor: not-allowed;
	}

	.tb-btn.confirmed {
		background: var(--status-success-bg);
		color: var(--status-success);
	}

	.tb-btn.tb-accent {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.tb-btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.85;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.tb-sep {
		width: 1px;
		height: 20px;
		background: var(--outline-hairline);
		margin: 0 0.1rem;
	}

	.samples-bar {
		display: flex;
		align-items: center;
		gap: 0.4rem;
		flex-wrap: wrap;
	}

	.samples-label {
		font-size: 0.82rem;
		font-weight: 600;
		color: var(--ink-muted);
	}

	.sample-chip {
		min-height: 34px;
		padding: 0.24rem 0.78rem;
		border-radius: var(--shape-morph-active);
		border: 1px solid transparent;
		background: var(--surface-container-low);
		color: var(--ink-primary);
		font-size: 0.82rem;
		font-weight: 600;
		white-space: nowrap;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.sample-chip:hover {
			background: var(--surface-container-high);
		}
	}

	.sample-chip.active {
		border-radius: var(--radius-pill);
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	/* TWO-PANEL M3E TONAL WORKSPACE GRID */
	.editors-grid {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 1.1rem;
	}

	@media (min-width: 64rem) {
		.editors-grid {
			grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
			gap: 1.25rem;
		}
	}

	/* Single clean tonal container per pane (no overflow: hidden so SplitButton menu never clips) */
	.editor-panel {
		display: flex;
		flex-direction: column;
		min-width: 0;
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		padding: 0.45rem;
		gap: 0.45rem;
	}

	.panel-toolbar {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.6rem;
		flex-wrap: wrap;
		padding: 0.45rem 0.65rem 0.25rem;
	}

	.panel-title {
		font-weight: 700;
		font-size: 0.94rem;
		color: var(--ink-primary);
	}

	.panel-lang-tag {
		font-size: 0.78rem;
		font-weight: 600;
		color: var(--ink-muted);
		padding: 0.18rem 0.6rem;
		border-radius: var(--radius-pill);
		background: var(--surface-container);
	}

	.toolbar-actions {
		display: flex;
		align-items: center;
		gap: 0.4rem;
		flex-wrap: wrap;
	}

	.reserved-word-copy {
		display: inline-block;
		min-width: 6.5ch;
		text-align: center;
	}

	.candidate-bar {
		display: flex;
		align-items: center;
		gap: 0.55rem;
		min-height: 3rem;
		padding: 0.45rem 0.75rem;
		border-radius: var(--radius-lg);
		background: var(--surface-container);
		overflow-x: auto;
		overscroll-behavior: contain;
	}

	.candidate-source {
		font-family: var(--font-mono);
		font-size: 0.8rem;
		color: var(--ink-muted);
		flex-shrink: 0;
	}

	.candidate-list {
		display: flex;
		align-items: center;
		gap: 0.38rem;
		flex-wrap: wrap;
	}

	.cand-chip {
		min-height: 34px;
		padding: 0.24rem 0.78rem;
		border-radius: var(--shape-morph-active);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-size: 0.98rem;
		font-weight: 600;
		line-height: 1.45;
		cursor: pointer;
		white-space: nowrap;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.cand-chip:hover:not(.selected) {
			background: var(--surface-container-high);
		}
	}

	.cand-chip:active {
		transform: scale(0.97);
	}

	.cand-chip.selected {
		border-radius: var(--radius-pill);
		background: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	.candidate-placeholder {
		font-size: 0.84rem;
		color: var(--ink-muted);
	}

	/* Clean recessed tonal editor well (--surface-container-lowest inside --surface-container-low) */
	.editor-body {
		flex: 1;
		display: flex;
		flex-direction: column;
		min-height: 14.5rem;
		background: var(--surface-container-lowest);
		border-radius: var(--radius-xl);
		box-shadow: var(--shadow-tonal);
	}

	.roman-textarea,
	.unicode-textarea {
		flex: 1;
		width: 100%;
		min-height: 14.5rem;
		padding: 1.05rem 1.15rem;
		border: 0;
		border-radius: var(--radius-xl);
		background: transparent;
		color: var(--ink-primary);
		font-size: 1.0625rem;
		line-height: 1.72;
		resize: vertical;
	}

	.unicode-textarea {
		font-size: 1.18rem;
		line-height: 1.85;
	}

	.roman-textarea:focus-visible,
	.unicode-textarea:focus-visible {
		outline: 2px solid var(--focus-ring);
		outline-offset: -2px;
	}

	.output-body {
		padding: 0;
	}

	.empty-output {
		margin: 0;
		padding: 1.1rem 1.15rem;
		font-size: 1rem;
		color: var(--ink-muted);
	}

	.tokens-canvas {
		flex: 1;
		padding: 1.05rem 1.15rem;
		font-size: 1.22rem;
		line-height: 1.95;
		white-space: pre-wrap;
		word-break: break-word;
		color: var(--ink-primary);
	}

	.word-token {
		display: inline;
		padding: 0.14rem 0.34rem;
		margin: 0 -0.04rem;
		border-radius: var(--radius-sm);
		border: 1px solid transparent;
		background: transparent;
		color: var(--ink-primary);
		font-family: var(--font-ui);
		font-size: inherit;
		line-height: 1.65;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.word-token:hover:not(.selected) {
			background: var(--surface-container);
		}
	}

	.word-token.overridden {
		text-decoration: underline;
		text-decoration-style: dotted;
		text-underline-offset: 0.22em;
		text-decoration-color: var(--border-control);
	}

	.word-token.selected {
		background: var(--primary-container);
		color: var(--on-primary-container);
		border-radius: var(--radius-sm);
	}

	.punct-token {
		white-space: pre-wrap;
	}

	/* INLINE SELECTED-WORD BAR */
	.inline-word-bar {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.55rem;
		padding: 0.55rem 0.75rem;
		border-radius: var(--radius-lg);
		background: var(--surface-container);
	}

	.selected-word-summary {
		display: inline-flex;
		align-items: baseline;
		gap: 0.42rem;
		font-size: 1rem;
		color: var(--ink-primary);
	}

	.summary-roman {
		font-size: 0.82rem;
		color: var(--ink-muted);
	}

	.inline-word-actions {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.38rem;
	}

	.inline-action-btn {
		min-height: 36px;
		padding: 0.32rem 0.78rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-size: 0.82rem;
		font-weight: 600;
		white-space: nowrap;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.inline-action-btn:hover {
			background: var(--secondary-container);
			color: var(--on-secondary-container);
		}
	}

	.inline-action-btn:active {
		transform: scale(0.97);
	}

	.inline-alt-drawer {
		width: 100%;
		display: flex;
		flex-wrap: wrap;
		gap: 0.4rem;
		padding-top: 0.5rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.panel-footer {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
		flex-wrap: wrap;
		padding: 0.25rem 0.65rem 0.35rem;
		font-size: 0.8rem;
		color: var(--ink-muted);
	}

	.count-meta {
		font-variant-numeric: tabular-nums;
	}

	.shortcut-hint {
		display: none;
	}

	@media (min-width: 64rem) {
		.shortcut-hint {
			display: inline;
		}
	}

	.nfc-status {
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.honest-engine-note {
		margin: 0.15rem 0 0;
		font-size: 0.86rem;
		color: var(--ink-muted);
	}

	/* CUSTOM RIGHT-CLICK CONTEXT MENU */
	.word-context-menu {
		position: fixed;
		z-index: 80;
		width: 16rem;
		padding: 0.38rem;
		border-radius: var(--radius-lg);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		box-shadow: var(--shadow-floating);
		display: flex;
		flex-direction: column;
		gap: 0.15rem;
	}

	.menu-header {
		display: flex;
		align-items: baseline;
		justify-content: space-between;
		gap: 0.5rem;
		padding: 0.45rem 0.65rem 0.5rem;
		border-bottom: 1px solid var(--outline-hairline);
		margin-bottom: 0.15rem;
	}

	.menu-header strong {
		font-size: 1.04rem;
	}

	.menu-header span {
		font-size: 0.78rem;
		color: var(--ink-muted);
	}

	.menu-item {
		display: flex;
		align-items: center;
		justify-content: space-between;
		width: 100%;
		min-height: 38px;
		padding: 0.42rem 0.68rem;
		border: 0;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--ink-primary);
		font-size: 0.88rem;
		font-weight: 600;
		text-align: left;
		cursor: pointer;
		transition: background-color var(--motion-effects-fast);
	}

	.menu-item:hover,
	.menu-item:focus-visible {
		background: var(--surface-container-low);
	}

	.menu-chevron {
		color: var(--ink-muted);
		font-weight: 700;
	}

	.menu-alternatives {
		display: flex;
		flex-wrap: wrap;
		gap: 0.35rem;
		padding: 0.4rem 0.55rem 0.5rem;
		border-bottom: 1px solid var(--outline-hairline);
	}

	.menu-alt-chip {
		min-height: 32px;
		padding: 0.2rem 0.6rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--surface-container);
		color: var(--ink-primary);
		font-size: 0.92rem;
		cursor: pointer;
	}

	.menu-alt-chip.active {
		background: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	@media (prefers-contrast: more) {
		.editor-panel,
		.cand-chip,
		.sample-chip,
		.inline-action-btn,
		.picker-chip {
			border-color: var(--border-control);
		}
	}

	/* TOUCH / COARSE POINTER >= 44px TARGET GUARANTEE */
	@media (pointer: coarse), (max-width: 47.99rem) {
		.tb-btn,
		.sample-chip,
		.cand-chip,
		.inline-action-btn,
		.picker-chip,
		.load-dict-btn {
			min-height: 44px;
		}

		.word-token {
			display: inline-block;
			min-height: 44px;
			padding: 0.35rem 0.38rem;
		}
	}
</style>