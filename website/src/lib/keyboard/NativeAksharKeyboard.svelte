<script lang="ts">
	import { onDestroy, onMount, tick, untrack } from 'svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { replaceSample } from '$lib/sampleText';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';
	import FlagBadge from './FlagBadge.svelte';
	import LayoutPickerPopover from './LayoutPickerPopover.svelte';
	import MediaStickersPanel from './MediaStickersPanel.svelte';
	import PatroToolsPanel from './PatroToolsPanel.svelte';
	import QuickActionsPanel from './QuickActionsPanel.svelte';
	import SmartPhrasePanel from './SmartPhrasePanel.svelte';
	import TextEditPanel from './TextEditPanel.svelte';
	import ThemesPanel from './ThemesPanel.svelte';
	import {
		KeyboardEngineBridge,
		applyDoubleSpace,
		applyFullStop,
		composeDevanagari,
		computeDeleteCount,
		mapHardwareKey,
		repairFullStop,
		type Candidate
	} from './engineBridge';
	import { RomanComposer, type LastCommit } from './romanComposer';
	import { STORAGE_KEY, SmartPhraseStore, matchPhrase, type SmartPhrase } from './smartPhrase';
	import {
		buildKeyboardRows,
		buildThemeCssStyle,
		getNextLayoutId,
		getSubtype,
		isDevanagariDirectLayout,
		isNepaliLayout,
		resolveThemeForMode,
		type AksharLayoutId,
		type KeyboardViewMode,
		type ResolvedKey,
		type ResolvedPopupItem,
		type ShiftState
	} from './layoutEngine';

	interface Props {
		value?: string;
		/** The text `value` starts with when it is only an example: the first edit replaces it. */
		sampleText?: string;
		layoutId?: AksharLayoutId;
		themeOverrideId?: string | null;
		showComposer?: boolean;
		composerPlaceholder?: string;
		composerId?: string;
		expanded?: boolean;
	}

	let {
		value = $bindable(''),
		sampleText = '',
		layoutId = $bindable<AksharLayoutId>('nepali_romanized'),
		themeOverrideId = $bindable<string | null>(null),
		showComposer = true,
		composerPlaceholder = 'यहाँ टाइप गर्नुहोस्… Type hamro bhasha or tap any key below',
		composerId = 'akshar-live-composer',
		expanded = false
	}: Props = $props();

	const prefs = usePreferences();

	type ActivePanel = 'none' | 'patro' | 'media' | 'text_edit' | 'themes' | 'more' | 'phrases' | 'voice';

	// Keyboard state
	let viewMode = $state<KeyboardViewMode>('characters');
	let shiftState = $state<ShiftState>('unshifted');
	let activePanel = $state<ActivePanel>('none');
	let mediaInitialTab = $state<'emoji' | 'stickers' | 'art' | 'studio'>('emoji');
	let moreInitialTab = $state<'settings' | 'clipboard'>('settings');
	let layoutPickerOpen = $state(false);
	let actionsCollapsed = $state(false);
	let showActionsWhileComposing = $state(false);

	// Settings state (matches Android Akshar defaults: keypress popup off by default)
	let showKeyPressPopup = $state(false);
	let showNumberRow = $state(false);
	let preetiIkarReorder = $state(false);
	let hardwareKeyMapping = $state(true);
	let mobileVirtualOnly = $state(true);
	let isTouchViewport = $state(false);

	// Composer & selection state
	let textareaEl = $state<HTMLTextAreaElement | null>(null);
	let selStart = $state(0);
	let selEnd = $state(0);
	let textEditSelecting = $state(false);
	let undoStack = $state<string[]>([]);
	let redoStack = $state<string[]>([]);
	let demoClipboard = $state<string[]>([]);
	let copiedFlash = $state(false);

	// Romanized composition state, as `composer` last reported it
	let composingRoman = $state('');
	let candidates = $state.raw<Candidate[]>([]);
	let lastAutoCommit = $state.raw<LastCommit | null>(null);
	let textBeforeNativeEdit = '';

	/** The example in the field, until the visitor edits it. */
	let untouchedSample = untrack(() => sampleText);
	const isSample = () => untouchedSample !== '' && value === untouchedSample;

	// Double-tap tracking
	let lastShiftTapAt = 0;
	let lastSpaceTapAt = 0;
	let prevWasAutoFullStop = false;

	// Key press & long-press popup state
	let pressedKeyId = $state<string | null>(null);
	let activeKeyPreview = $state<{
		label: string;
		xPercent: number;
		rowIdx: number;
		rowCount: number;
	} | null>(null);
	let activePopup = $state<{
		keyId: string;
		items: ResolvedPopupItem[];
		xPercent: number;
		rowIdx: number;
	} | null>(null);
	let longPressTimer: ReturnType<typeof setTimeout> | null = null;
	let longPressTriggered = false;
	let flagHoldTimer: ReturnType<typeof setTimeout> | null = null;
	let flagHoldTriggered = false;

	// Smart Phrases, kept in this browser only
	const phraseStore = new SmartPhraseStore(() => localStorage);
	let phrases = $state.raw<readonly SmartPhrase[]>([]);
	let phraseToEdit = $state.raw<SmartPhrase | null>(null);
	let phraseMenuId = $state<number | null>(null);
	/** A phrase deleted from the suggestion row, and the text at that time: Undo goes with the next edit. */
	let deletedPhrase = $state.raw<{ phrase: SmartPhrase; value: string } | null>(null);
	let phraseHoldTimer: ReturnType<typeof setTimeout> | null = null;
	let phraseHeld = false;

	// Engine bridge (Web Worker for Romanized Nepali; zero network calls while typing!)
	const bridge = new KeyboardEngineBridge();
	let engineStage = $state<'idle' | 'builtin' | 'loading_full' | 'full'>('idle');
	let engineStarted = false;

	const composer = new RomanComposer({
		read: () => ({ text: value, ...readSelection() }),
		write: writeText,
		lookup: async (word, context) => {
			await ensureEngineWarm();
			const now = new Date();
			const today = { year: now.getFullYear(), month: now.getMonth() + 1, day: now.getDate() };
			return bridge.transliterateWord(word, { ...context, today });
		},
		resolve: async (word, context) => {
			await ensureEngineWarm();
			return bridge.transliterateFinishedWord(word, context);
		},
		deleteCount: (before) => computeDeleteCount(before, false),
		snapshot: pushUndo,
		changed: () => {
			if (!composer.roman) showActionsWhileComposing = false;
			composingRoman = composer.roman;
			candidates = composer.candidates;
			lastAutoCommit = composer.lastCommit;
		}
	});

	async function ensureEngineWarm() {
		if (engineStarted) return;
		engineStarted = true;
		try {
			const info = await bridge.ensureStarted();
			engineStage = info.fullDictLoaded ? 'full' : 'builtin';
			if (!info.fullDictLoaded) {
				// Load full dictionary cleanly when browser is idle (respecting Save-Data)
				const nav = typeof navigator !== 'undefined' ? (navigator as Navigator & { connection?: { saveData?: boolean } }) : null;
				if (!nav?.connection?.saveData) {
					setTimeout(() => {
						if (engineStage === 'builtin') {
							engineStage = 'loading_full';
							bridge
								.loadFullDictionaryNow()
								.then((fullInfo) => {
									engineStage = fullInfo.fullDictLoaded ? 'full' : 'builtin';
								})
								.catch(() => {
									engineStage = 'builtin';
								});
						}
					}, 900);
				}
			}
		} catch {
			engineStarted = false;
		}
	}

	onMount(() => {
		const loadPhrases = () => {
			phraseStore.load();
			phrases = phraseStore.phrases;
		};
		const onStorage = (e: StorageEvent) => {
			if (e.key === STORAGE_KEY || e.key === null) loadPhrases();
		};
		loadPhrases();
		window.addEventListener('storage', onStorage);
		return () => window.removeEventListener('storage', onStorage);
	});

	onMount(() => {
		if (typeof window !== 'undefined') {
			const mq = window.matchMedia('(pointer: coarse)');
			isTouchViewport = mq.matches;
			const onChange = (ev: MediaQueryListEvent) => {
				isTouchViewport = ev.matches;
			};
			mq.addEventListener?.('change', onChange);
			return () => mq.removeEventListener?.('change', onChange);
		}
	});

	onDestroy(() => {
		clearTimers();
		bridge.dispose();
	});

	function clearTimers() {
		clearPhraseHold();
		if (longPressTimer) {
			clearTimeout(longPressTimer);
			longPressTimer = null;
		}
		if (flagHoldTimer) {
			clearTimeout(flagHoldTimer);
			flagHoldTimer = null;
		}
	}

	// Theme & Layout derived values (chosen pair automatically flips between day and night)
	const activeTheme = $derived(resolveThemeForMode(themeOverrideId, prefs.theme));
	const themeStyle = $derived(buildThemeCssStyle(activeTheme));
	const subtype = $derived(getSubtype(layoutId));

	const keyRows = $derived(
		buildKeyboardRows({
			layoutId,
			mode: viewMode,
			shiftState,
			fieldType: 'default',
			showNumberRow
		})
	);

	const phraseMatch = $derived(
		selStart === selEnd ? matchPhrase(phrases, value.slice(0, selStart), value.slice(selEnd)) : null
	);
	const canUndoPhraseDelete = $derived(deletedPhrase !== null && deletedPhrase.value === value);

	const showCandidateBar = $derived(
		!showActionsWhileComposing &&
			(phraseMatch !== null ||
				canUndoPhraseDelete ||
				(layoutId === 'nepali_romanized' && (composingRoman.length > 0 || lastAutoCommit !== null)))
	);

	// -------------------------------------------------------------------------
	// Public imperative helpers for parent pages (Hero showcase / presets)
	// -------------------------------------------------------------------------
	export function activateLayout(next: AksharLayoutId) {
		composer.commit(false);
		layoutId = next;
		viewMode = 'characters';
		shiftState = 'unshifted';
		activePanel = 'none';
		layoutPickerOpen = false;
		focusComposer();
	}

	export function openPanel(panel: ActivePanel, mediaTab?: 'emoji' | 'stickers' | 'art' | 'studio') {
		if (mediaTab) mediaInitialTab = mediaTab;
		activePanel = panel;
		layoutPickerOpen = false;
	}

	export function insertText(text: string) {
		activePanel = 'none';
		layoutPickerOpen = false;
		handleInsertText(text);
	}

	// -------------------------------------------------------------------------
	// Smart Phrases
	// -------------------------------------------------------------------------
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	/** Puts the phrase in place of its shortcut. Only a tap does this, never Space or Enter. */
	function expandPhrase() {
		const { start, end } = readSelection();
		const match = start === end ? matchPhrase(phrases, value.slice(0, start), value.slice(end)) : null;
		if (!match) return;
		prevWasAutoFullStop = false;
		composer.replaceTyped(match.typed.length, match.phrase.text);
		focusComposer();
	}

	function openPhrases(edit: SmartPhrase | null = null) {
		phraseMenuId = null;
		phraseToEdit = edit;
		openPanel('phrases');
	}

	function removePhrase(id: number): SmartPhrase | null {
		const phrase = phraseStore.delete(id);
		phrases = phraseStore.phrases;
		return phrase;
	}

	function restorePhrase(phrase: SmartPhrase) {
		const result = phraseStore.restore(phrase);
		phrases = phraseStore.phrases;
		return result;
	}

	function clearPhraseHold() {
		if (phraseHoldTimer) clearTimeout(phraseHoldTimer);
		phraseHoldTimer = null;
	}

	function onPhrasePointerDown(e: PointerEvent, id: number) {
		e.preventDefault();
		phraseHeld = false;
		clearPhraseHold();
		phraseHoldTimer = setTimeout(() => {
			phraseHeld = true;
			phraseMenuId = id;
		}, 350);
	}

	/** The selected text, or all of it, to save as a phrase. The example text does not count. */
	function textForPhrase(): string {
		if (isSample()) return '';
		const { start, end } = readSelection();
		return end > start ? value.slice(start, end) : value;
	}

	async function toNepali(roman: string): Promise<string> {
		await ensureEngineWarm();
		return (await bridge.transliterateSentence(roman).catch(() => null))?.output ?? '';
	}

	export function focusComposer() {
		textareaEl?.focus({ preventScroll: true });
	}

	export async function loadSampleRomanized(sentence: string) {
		await ensureEngineWarm();
		layoutId = 'nepali_romanized';
		activePanel = 'none';
		viewMode = 'characters';
		composer.reset();
		const res = await bridge.transliterateSentence(sentence);
		pushUndo();
		value = res?.output ?? sentence;
		untouchedSample = value;
		await syncCaret(value.length);
		focusComposer();
	}

	// -------------------------------------------------------------------------
	// Text & Caret utilities
	// -------------------------------------------------------------------------
	function pushUndo() {
		if (undoStack[undoStack.length - 1] === value) return;
		undoStack = [...undoStack.slice(-29), value];
		redoStack = [];
	}

	function readSelection(): { start: number; end: number } {
		if (isSample()) return { start: 0, end: value.length };
		if (textareaEl) {
			return {
				start: textareaEl.selectionStart ?? value.length,
				end: textareaEl.selectionEnd ?? value.length
			};
		}
		return { start: selStart, end: selEnd };
	}

	async function syncCaret(pos: number, endPos = pos) {
		selStart = Math.max(0, Math.min(pos, value.length));
		selEnd = Math.max(0, Math.min(endPos, value.length));
		await tick();
		if (textareaEl) {
			textareaEl.setSelectionRange(selStart, selEnd);
		}
	}

	/**
	 * Writes text and cursor into the field at once. Svelte would do it only after this event, and the
	 * next step of the same event (a full stop after a word) reads the cursor back from the field.
	 */
	function writeText(text: string, caret: number) {
		untouchedSample = '';
		value = text;
		selStart = selEnd = caret;
		if (textareaEl) {
			textareaEl.value = text;
			textareaEl.setSelectionRange(caret, caret);
		}
	}

	function replaceRange(start: number, end: number, insert: string) {
		writeText(value.slice(0, start) + insert + value.slice(end), start + insert.length);
	}

	// -------------------------------------------------------------------------
	// Core Character / Action Dispatch
	// -------------------------------------------------------------------------
	function handleInsertText(text: string) {
		if (!text) return;
		composer.commit(true);
		const { start, end } = readSelection();
		pushUndo();
		replaceRange(start, end, text);
		composer.forgetLastCommit();
		focusComposer();
	}

	function handleRomanizedChar(ch: string) {
		void ensureEngineWarm();
		showActionsWhileComposing = false;
		composer.typeLetter(ch);
	}

	function handleDirectCharacter(output: string, code?: number) {
		showActionsWhileComposing = false;
		composer.forgetLastCommit();
		const { start, end } = readSelection();
		pushUndo();

		const isPreetiFull = layoutId === 'nepali_bakaman_preeti';

		// Full stop smart handling (`।` or `.`) for Romanized / Bakaman / Alphabet / Phonetic.
		// Preeti Half-Shift handles `.` -> `।`, `..` -> `॥`, and `=` -> `.` natively via composer.
		if (code === 2404 && isNepaliLayout(layoutId) && !isPreetiFull) {
			const before = value.slice(0, start);
			const edit = applyFullStop(before, 'default', prevWasAutoFullStop);
			prevWasAutoFullStop = !edit.isSwap && edit.insert === '।';
			const delStart = Math.max(0, start - edit.deleteBefore);
			replaceRange(delStart, end, edit.insert);
			return;
		}

		// Repair an auto full stop if followed by a digit or domain letter
		if (prevWasAutoFullStop && start === end) {
			const repair = repairFullStop(value.slice(0, start), output, true);
			if (repair) {
				prevWasAutoFullStop = false;
				const delStart = Math.max(0, start - repair.deleteBefore);
				replaceRange(delStart, end, repair.insert);
				return;
			}
			prevWasAutoFullStop = false;
		}

		if (isDevanagariDirectLayout(layoutId)) {
			const before = value.slice(0, start);
			const usePreeti = isPreetiFull || (preetiIkarReorder && layoutId === 'nepali_bakaman');
			const edit = composeDevanagari(before, output, usePreeti, isPreetiFull);
			const delStart = Math.max(0, start - edit.deleteBefore);
			replaceRange(delStart, end, edit.insert);
		} else {
			if (output === '\uE000') return;
			replaceRange(start, end, output);
		}
	}

	function handleSpace() {
		const now = Date.now();
		if (layoutId === 'nepali_romanized' && composer.commit(true, ' ')) {
			lastSpaceTapAt = now;
			return;
		}
		composer.forgetLastCommit();
		const { start, end } = readSelection();
		pushUndo();

		if (start === end && now - lastSpaceTapAt < 380) {
			const lang = isNepaliLayout(layoutId) ? 'ne' : 'en';
			const edit = applyDoubleSpace(value.slice(0, start), lang, 'default');
			if (edit) {
				lastSpaceTapAt = 0;
				const delStart = Math.max(0, start - edit.deleteBefore);
				replaceRange(delStart, end, edit.insert);
				prevWasAutoFullStop = edit.insert.startsWith('।');
				return;
			}
		}
		lastSpaceTapAt = now;
		prevWasAutoFullStop = false;
		replaceRange(start, end, ' ');
	}

	function handleEnter() {
		if (layoutId === 'nepali_romanized' && composer.commit(true, '\n')) return;
		composer.forgetLastCommit();
		prevWasAutoFullStop = false;
		const { start, end } = readSelection();
		pushUndo();
		replaceRange(start, end, '\n');
	}

	function handleBackspace() {
		prevWasAutoFullStop = false;
		if (layoutId === 'nepali_romanized') {
			composer.backspace();
			return;
		}
		composer.forgetLastCommit();
		const { start, end } = readSelection();

		// Selection delete
		if (end > start) {
			pushUndo();
			replaceRange(start, end, '');
			return;
		}
		if (start === 0) return;

		pushUndo();
		const before = value.slice(0, start);
		const usePreeti =
			layoutId === 'nepali_bakaman_preeti' ||
			(preetiIkarReorder && layoutId === 'nepali_bakaman');
		const delLen = computeDeleteCount(before, usePreeti);
		replaceRange(Math.max(0, start - delLen), start, '');
	}

	function handleShiftTap() {
		const now = Date.now();
		if (shiftState === 'caps_lock') {
			shiftState = 'unshifted';
			lastShiftTapAt = 0;
			return;
		}
		if (shiftState === 'shifted' && now - lastShiftTapAt < 350) {
			shiftState = 'caps_lock';
			lastShiftTapAt = 0;
			return;
		}
		shiftState = shiftState === 'unshifted' ? 'shifted' : 'unshifted';
		lastShiftTapAt = now;
	}

	function handleVirtualKey(key: ResolvedKey) {
		focusComposer();

		if (key.isShift) {
			handleShiftTap();
			return;
		}
		if (key.isDelete) {
			handleBackspace();
			return;
		}
		if (key.isSpace) {
			handleSpace();
			return;
		}
		if (key.isEnter) {
			handleEnter();
			return;
		}
		if (key.action === 'VIEW_SYMBOLS') {
			composer.commit(true);
			viewMode = 'symbols';
			return;
		}
		if (key.action === 'VIEW_SYMBOLS2') {
			composer.commit(true);
			viewMode = 'symbols2';
			return;
		}
		if (key.action === 'VIEW_CHARACTERS') {
			viewMode = 'characters';
			return;
		}
		if (key.action === 'VIEW_NUMERIC_ADVANCED') {
			composer.commit(true);
			viewMode = 'numericAdvanced';
			return;
		}

		if (key.action === 'IME_UI_MODE_MEDIA') {
			composer.commit(true);
			openPanel('media', 'emoji');
			return;
		}

		// Regular character key
		if (key.output) {
			if (
				layoutId === 'nepali_romanized' &&
				viewMode === 'characters' &&
				/^[a-zA-Z]$/.test(key.output)
			) {
				handleRomanizedChar(key.output);
			} else {
				if (layoutId === 'nepali_romanized') composer.commit(true);
				handleDirectCharacter(key.output, key.code);
			}

			// One-shot Shift releases automatically (Caps Lock stays active)
			if (shiftState === 'shifted') {
				shiftState = 'unshifted';
			}
		}
	}

	function handlePopupPick(item: ResolvedPopupItem) {
		activePopup = null;
		pressedKeyId = null;
		if (!item.output) return;
		if (layoutId === 'nepali_romanized') composer.commit(true);
		handleDirectCharacter(item.output);
		if (shiftState === 'shifted') shiftState = 'unshifted';
		focusComposer();
	}

	// -------------------------------------------------------------------------
	// Pointer handling for keys (zero focus steal + optional compact M3E popup + 300ms long press)
	// -------------------------------------------------------------------------
	function isEligibleForKeyPressPopup(key: ResolvedKey): boolean {
		return (
			!key.isSpace &&
			!key.isEnter &&
			!key.isShift &&
			!key.isDelete &&
			!key.isModifier &&
			Boolean(key.displayLabel)
		);
	}

	function onKeyPointerDown(e: PointerEvent, key: ResolvedKey, rowIdx: number, colIdx: number, rowLen: number) {
		e.preventDefault();
		activePopup = null;
		pressedKeyId = key.id;
		longPressTriggered = false;

		if (e.button === 2 || (e.altKey && key.popupItems.length > 0)) {
			activeKeyPreview = null;
			openKeyPopup(key, rowIdx, colIdx, rowLen);
			longPressTriggered = true;
			return;
		}

		if (showKeyPressPopup && isEligibleForKeyPressPopup(key)) {
			const btn = e.currentTarget as HTMLElement | null;
			const stage = btn?.closest('.keys-stage') as HTMLElement | null;
			let rawPercent = ((colIdx + 0.5) / Math.max(1, rowLen)) * 100;
			if (btn && stage) {
				const btnRect = btn.getBoundingClientRect();
				const stageRect = stage.getBoundingClientRect();
				if (stageRect.width > 0) {
					rawPercent = ((btnRect.left + btnRect.width / 2 - stageRect.left) / stageRect.width) * 100;
				}
			}
			activeKeyPreview = {
				label: key.displayLabel,
				xPercent: Math.min(96, Math.max(4, rawPercent)),
				rowIdx,
				rowCount: keyRows.length
			};
		} else {
			activeKeyPreview = null;
		}

		if (key.popupItems.length > 0) {
			clearTimers();
			longPressTimer = setTimeout(() => {
				longPressTriggered = true;
				activeKeyPreview = null;
				openKeyPopup(key, rowIdx, colIdx, rowLen);
			}, 300);
		}
	}

	function onKeyPointerUp(e: PointerEvent, key: ResolvedKey) {
		e.preventDefault();
		clearTimers();
		pressedKeyId = null;
		activeKeyPreview = null;
		if (!longPressTriggered) {
			handleVirtualKey(key);
		}
		longPressTriggered = false;
	}

	function onKeyPointerCancel() {
		clearTimers();
		pressedKeyId = null;
		activeKeyPreview = null;
	}

	function onKeyContextMenu(e: MouseEvent, key: ResolvedKey, rowIdx: number, colIdx: number, rowLen: number) {
		if (key.popupItems.length > 0) {
			e.preventDefault();
			openKeyPopup(key, rowIdx, colIdx, rowLen);
		}
	}

	function openKeyPopup(key: ResolvedKey, rowIdx: number, colIdx: number, rowLen: number) {
		const xPercent = Math.min(88, Math.max(12, ((colIdx + 0.5) / Math.max(1, rowLen)) * 100));
		activePopup = { keyId: key.id, items: key.popupItems, xPercent, rowIdx };
	}

	// -------------------------------------------------------------------------
	// Flag button: Tap = cycle layout, Hold (350ms) / Right-click = Layout Picker
	// -------------------------------------------------------------------------
	function onFlagPointerDown(e: PointerEvent) {
		e.preventDefault();
		flagHoldTriggered = false;
		if (e.button === 2) {
			flagHoldTriggered = true;
			layoutPickerOpen = !layoutPickerOpen;
			return;
		}
		clearTimers();
		flagHoldTimer = setTimeout(() => {
			flagHoldTriggered = true;
			layoutPickerOpen = true;
		}, 350);
	}

	function onFlagPointerUp(e: PointerEvent) {
		e.preventDefault();
		clearTimers();
		if (!flagHoldTriggered) {
			cycleLayout();
		}
		flagHoldTriggered = false;
	}

	function cycleLayout() {
		composer.commit(true);
		layoutId = getNextLayoutId(layoutId);
		viewMode = 'characters';
		shiftState = 'unshifted';
		activePanel = 'none';
		layoutPickerOpen = false;
	}

	// -------------------------------------------------------------------------
	// Physical Keyboard Integration (scoped ONLY to the focused composer!)
	// -------------------------------------------------------------------------
	function onComposerKeydown(e: KeyboardEvent) {
		if (e.isComposing || e.keyCode === 229) return;
		if (e.ctrlKey || e.metaKey || e.altKey) return;

		if (e.key === 'Escape') {
			if (activePopup) {
				e.preventDefault();
				activePopup = null;
			} else if (layoutPickerOpen) {
				e.preventDefault();
				layoutPickerOpen = false;
			}
			return;
		}

		// Romanized physical typing
		if (layoutId === 'nepali_romanized') {
			if (/^[a-zA-Z]$/.test(e.key)) {
				e.preventDefault();
				handleRomanizedChar(e.key);
				return;
			}
			if (e.key === ' ' && composingRoman.length > 0) {
				e.preventDefault();
				handleSpace();
				return;
			}
			if (e.key === 'Enter' && composingRoman.length > 0) {
				e.preventDefault();
				handleEnter();
				return;
			}
			if (e.key === 'Backspace') {
				e.preventDefault();
				handleBackspace();
				return;
			}
			if (e.key === '.' && composingRoman.length > 0) {
				e.preventDefault();
				composer.commit(true);
				handleDirectCharacter('।', 2404);
				return;
			}
			if (e.key.length === 1 && composingRoman.length > 0) {
				composer.commit(true);
			}
			return;
		}

		// Direct Devanagari hardware key mapping (when enabled)
		if (hardwareKeyMapping && isDevanagariDirectLayout(layoutId)) {
			if (e.key === 'Backspace') {
				e.preventDefault();
				handleBackspace();
				return;
			}
			if (e.key === ' ') {
				e.preventDefault();
				handleSpace();
				return;
			}
			const isLetterKey = /^Key[A-Z]$/.test(e.code);
			const capsOn = Boolean(e.getModifierState?.('CapsLock'));
			const effectiveShift = isLetterKey ? e.shiftKey !== capsOn : e.shiftKey;
			const mapped = mapHardwareKey(layoutId, e.code, effectiveShift);
			if (mapped) {
				e.preventDefault();
				handleDirectCharacter(mapped, mapped === '।' ? 2404 : undefined);
			}
		}
	}

	function onComposerSelect() {
		if (!textareaEl) return;
		selStart = textareaEl.selectionStart ?? 0;
		selEnd = textareaEl.selectionEnd ?? 0;
		if (layoutId === 'nepali_romanized') composer.caretMoved();
	}

	/** Edits the browser makes itself: Delete, Ctrl+Backspace, cut, paste, drop. */
	function onComposerInput() {
		untouchedSample = '';
		showActionsWhileComposing = false;
		if (textareaEl) {
			selStart = textareaEl.selectionStart;
			selEnd = textareaEl.selectionEnd;
		}
		if (layoutId === 'nepali_romanized') composer.nativeEdit(textBeforeNativeEdit);
	}

	// -------------------------------------------------------------------------
	// Text Editing Pad & Clipboard handlers
	// -------------------------------------------------------------------------
	function addToDemoClipboard(text: string) {
		const trimmed = text.trim();
		if (!trimmed) return;
		demoClipboard = [trimmed, ...demoClipboard.filter((x) => x !== trimmed)].slice(0, 20);
	}

	async function handleTextEditAction(
		action: 'selectAll' | 'copy' | 'cut' | 'paste' | 'undo' | 'redo' | 'backspace'
	) {
		focusComposer();
		const { start, end } = readSelection();
		if (action === 'selectAll') {
			await syncCaret(0, value.length);
		} else if (action === 'copy') {
			const slice = end > start ? value.slice(start, end) : value;
			if (slice) {
				addToDemoClipboard(slice);
				await navigator.clipboard?.writeText(slice).catch(() => {});
				copiedFlash = true;
				setTimeout(() => (copiedFlash = false), 1400);
			}
		} else if (action === 'cut') {
			const slice = end > start ? value.slice(start, end) : value;
			if (slice) {
				addToDemoClipboard(slice);
				await navigator.clipboard?.writeText(slice).catch(() => {});
				pushUndo();
				composer.reset();
				if (end > start) replaceRange(start, end, '');
				else {
					value = '';
					await syncCaret(0);
				}
			}
		} else if (action === 'paste') {
			// Explicit user click only!
			let text = '';
			try {
				text = (await navigator.clipboard?.readText()) ?? '';
			} catch {
				text = demoClipboard[0] ?? '';
			}
			if (text) handleInsertText(text);
		} else if (action === 'undo') {
			if (undoStack.length > 0) {
				redoStack = [...redoStack, value];
				value = undoStack[undoStack.length - 1];
				undoStack = undoStack.slice(0, -1);
				composer.reset();
				await syncCaret(value.length);
			}
		} else if (action === 'redo') {
			if (redoStack.length > 0) {
				undoStack = [...undoStack, value];
				value = redoStack[redoStack.length - 1];
				redoStack = redoStack.slice(0, -1);
				composer.reset();
				await syncCaret(value.length);
			}
		} else if (action === 'backspace') {
			handleBackspace();
		}
	}

	async function handleCursorMove(dir: 'left' | 'right' | 'up' | 'down' | 'home' | 'end') {
		focusComposer();
		const { start, end } = readSelection();
		let anchor = textEditSelecting ? start : end;
		let head = end;

		if (dir === 'left') head = Math.max(0, head - 1);
		else if (dir === 'right') head = Math.min(value.length, head + 1);
		else if (dir === 'home') head = 0;
		else if (dir === 'end') head = value.length;
		else if (dir === 'up') {
			const prevNl = value.lastIndexOf('\n', Math.max(0, head - 1));
			head = prevNl >= 0 ? prevNl : 0;
		} else if (dir === 'down') {
			const nextNl = value.indexOf('\n', head);
			head = nextNl >= 0 ? Math.min(value.length, nextNl + 1) : value.length;
		}

		if (textEditSelecting) {
			await syncCaret(Math.min(anchor, head), Math.max(anchor, head));
		} else {
			await syncCaret(head, head);
		}
		onComposerSelect();
	}

	async function copyWholeComposer() {
		if (!value) return;
		addToDemoClipboard(value);
		await navigator.clipboard?.writeText(value).catch(() => {});
		copiedFlash = true;
		setTimeout(() => (copiedFlash = false), 1400);
	}

	function clearComposer() {
		pushUndo();
		value = '';
		composer.reset();
		void syncCaret(0);
		focusComposer();
	}

	function resetDemo() {
		clearComposer();
		showKeyPressPopup = false;
		showNumberRow = false;
		preetiIkarReorder = false;
		themeOverrideId = null;
		activePanel = 'none';
	}

	function keepFocus(e: PointerEvent) {
		e.preventDefault();
	}

	const cleanLayoutName = $derived(
		(subtype.pickerName.startsWith(subtype.badge)
			? subtype.pickerName.slice(subtype.badge.length)
			: subtype.pickerName
		).trim()
	);
	const charCount = $derived(Array.from(value).length);
</script>

<!-- Full-bleed edge-to-edge native Akshar Keyboard shell (100% viewport width!) -->
<section
	class="akshar-keyboard-shell"
	class:expanded
	aria-label="Interactive Akshar Nepali Keyboard"
	style={themeStyle}
>
	{#if showComposer}
		<div class="composer-dock">
			<div class="composer-inner">
				<div class="composer-bar">
					<button
						type="button"
						class="layout-indicator"
						onpointerdown={keepFocus}
						onclick={() => (layoutPickerOpen = !layoutPickerOpen)}
						title="Switch Akshar layout"
					>
						<FlagBadge {layoutId} size="sm" />
						<span lang="ne">{cleanLayoutName}</span>
						<span class="caret" aria-hidden="true">▾</span>
					</button>

					<div class="composer-meta">
						<span class="privacy-pill">
							{#if engineStage === 'full'}
								Same rule engine &amp; dictionary · Local in browser
							{:else if engineStage === 'loading_full'}
								<ExpressiveLoadingIndicator size="sm" label="Loading full dictionary locally" />
								<span>Loading full dictionary locally…</span>
							{:else}
								Runs in your browser · Typing never leaves this device
							{/if}
						</span>
						<span class="char-count" aria-live="polite">{charCount} chars</span>
						<button
							type="button"
							class="dock-btn"
							class:copied={copiedFlash}
							disabled={!value}
							onpointerdown={keepFocus}
							onclick={copyWholeComposer}
						>
							{copiedFlash ? 'Copied' : 'Copy'}
						</button>
						<button
							type="button"
							class="dock-btn"
							disabled={!value}
							onpointerdown={keepFocus}
							onclick={clearComposer}
						>
							Clear
						</button>
					</div>
				</div>

				<textarea
					id={composerId}
					bind:this={textareaEl}
					bind:value
					use:replaceSample={isSample}
					rows={expanded ? 4 : 2}
					class="composer-input"
					lang="ne"
					spellcheck="false"
					autocomplete="off"
					autocorrect="off"
					autocapitalize="off"
					inputmode={isTouchViewport && mobileVirtualOnly ? 'none' : 'text'}
					placeholder={composerPlaceholder}
					aria-label="Live Nepali typing composer"
					onfocus={() => void ensureEngineWarm()}
					onkeydown={onComposerKeydown}
					onbeforeinput={() => (textBeforeNativeEdit = value)}
					oninput={onComposerInput}
					onselect={onComposerSelect}
					onclick={onComposerSelect}
					onkeyup={onComposerSelect}
				></textarea>
			</div>
		</div>
	{/if}

	<!-- Authentic Full-Bleed Native Akshar Keyboard Surface -->
	<div
		class="keyboard-surface"
		class:has-bg-image={Boolean(activeTheme.backgroundImage)}
		role="group"
		aria-label="Akshar virtual keyboard"
	>
		{#if activePanel === 'patro'}
			<div class="panel-stage">
				<PatroToolsPanel
					composerText={value}
					onInsert={handleInsertText}
					onReplaceComposer={(next) => {
						pushUndo();
						value = next;
						composer.reset();
						void syncCaret(next.length);
					}}
					onClose={() => (activePanel = 'none')}
				/>
			</div>
		{:else if activePanel === 'media'}
			<div class="panel-stage">
				<MediaStickersPanel
					initialTab={mediaInitialTab}
					onInsert={handleInsertText}
					onClose={() => (activePanel = 'none')}
				/>
			</div>
		{:else if activePanel === 'text_edit'}
			<div class="panel-stage">
				<TextEditPanel
					selecting={textEditSelecting}
					onToggleSelect={() => (textEditSelecting = !textEditSelecting)}
					onMove={handleCursorMove}
					onAction={handleTextEditAction}
					onClose={() => (activePanel = 'none')}
				/>
			</div>
		{:else if activePanel === 'themes'}
			<div class="panel-stage">
				<ThemesPanel
					activeThemeId={activeTheme.id}
					onSelectTheme={(id) => (themeOverrideId = id)}
					onClose={() => (activePanel = 'none')}
				/>
			</div>
		{:else if activePanel === 'more'}
			<div class="panel-stage">
				<QuickActionsPanel
					initialTab={moreInitialTab}
					onOpenThemes={() => (activePanel = 'themes')}
					{showKeyPressPopup}
					{showNumberRow}
					{preetiIkarReorder}
					{hardwareKeyMapping}
					{mobileVirtualOnly}
					clipboardItems={demoClipboard}
					composerText={value}
					onToggleKeyPressPopup={() => (showKeyPressPopup = !showKeyPressPopup)}
					onToggleNumberRow={() => (showNumberRow = !showNumberRow)}
					onTogglePreetiIkar={() => (preetiIkarReorder = !preetiIkarReorder)}
					onToggleHardwareMapping={() => (hardwareKeyMapping = !hardwareKeyMapping)}
					onToggleMobileVirtual={() => (mobileVirtualOnly = !mobileVirtualOnly)}
					onInsert={handleInsertText}
					onClearClipboard={() => (demoClipboard = [])}
					onResetDemo={resetDemo}
					onClose={() => (activePanel = 'none')}
				/>
			</div>
		{:else if activePanel === 'phrases'}
			<div class="panel-stage">
				<SmartPhrasePanel
					{phrases}
					editing={phraseToEdit}
					composerText={textForPhrase()}
					{toNepali}
					onInsert={(phrase) => insertText(phrase.text)}
					onSave={(draft, id) => {
						const result = phraseStore.save(draft, id);
						phrases = phraseStore.phrases;
						return result;
					}}
					onDelete={removePhrase}
					onRestore={restorePhrase}
					onClose={() => {
						activePanel = 'none';
						focusComposer();
					}}
				/>
			</div>
		{:else if activePanel === 'voice'}
			<div class="panel-stage voice-stage">
				<div class="voice-topbar">
					<button
						type="button"
						class="smart-circle"
						onpointerdown={keepFocus}
						onclick={() => (activePanel = 'none')}
						aria-label="Back to keyboard"
					>
						<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
							<path d="M19 12H5M11 6l-6 6 6 6" />
						</svg>
					</button>
					<strong>Shrota · On-device Nepali voice typing</strong>
				</div>
				<div class="voice-card">
					<div class="voice-icon" aria-hidden="true">
						<svg viewBox="0 0 24 24" width="28" height="28">
							<rect x="9" y="3" width="6" height="11" rx="3" />
							<path d="M5 11a7 7 0 0 0 14 0M12 18v3.5M8.5 21.5h7" />
						</svg>
					</div>
					<div class="voice-copy">
						<h3>Offline Nepali voice typing runs on Android</h3>
						<p>
							Voice typing does not run inside this browser demo. On Android, Akshar's
							<strong>Offline Complete</strong> and <strong>Full</strong> editions ship
							<strong>Shrota</strong>, an on-device Nepali speech engine with zero cloud upload.
						</p>
						<div class="voice-links">
							<a href="/voice" data-sveltekit-reload class="voice-btn primary">Explore Voice Lab</a>
							<a href="/download" class="voice-btn">Compare Android editions</a>
						</div>
					</div>
				</div>
			</div>
		{:else}
			<!-- NATIVE SMARTBAR (exact match to Screenshots 1-3!) -->
			<div class="smartbar" role="toolbar" aria-label="Akshar Smartbar">
				<button
					type="button"
					class="smart-circle"
					aria-label={showCandidateBar
						? 'Show Smartbar actions'
						: actionsCollapsed
							? 'Expand Smartbar actions'
							: 'Collapse Smartbar actions'}
					onpointerdown={keepFocus}
					onclick={() => {
						if (showCandidateBar) {
							showActionsWhileComposing = true;
						} else if ((composingRoman.length > 0 || phraseMatch) && showActionsWhileComposing) {
							showActionsWhileComposing = false;
						} else {
							actionsCollapsed = !actionsCollapsed;
						}
					}}
				>
					<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
						{#if actionsCollapsed && !showCandidateBar}
							<path d="M9 6l6 6-6 6" />
						{:else}
							<path d="M15 6l-6 6 6 6" />
						{/if}
					</svg>
				</button>

				{#if showCandidateBar}
					<!-- Romanized Nepali Candidate Strip -->
					<div class="candidates-strip" role="listbox" aria-label="Nepali word suggestions">
						{#if phraseMatch && phraseMenuId === phraseMatch.phrase.id}
							{@const phrase = phraseMatch.phrase}
							<button
								type="button"
								class="cand-chip"
								onpointerdown={keepFocus}
								onclick={() => openPhrases(phrase)}
								aria-label={t('Edit Smart Phrase', 'स्मार्ट वाक्यांश सम्पादन')}
							>
								{t('Edit', 'सम्पादन')}
							</button>
							<button
								type="button"
								class="cand-chip"
								onpointerdown={keepFocus}
								onclick={() => {
									phraseMenuId = null;
									const gone = removePhrase(phrase.id);
									deletedPhrase = gone && { phrase: gone, value };
								}}
								aria-label={t('Delete Smart Phrase', 'स्मार्ट वाक्यांश मेटाउनुहोस्')}
							>
								{t('Delete', 'मेटाउनुहोस्')}
							</button>
							<button
								type="button"
								class="cand-chip"
								onpointerdown={keepFocus}
								onclick={() => (phraseMenuId = null)}
							>
								{t('Close', 'बन्द गर्नुहोस्')}
							</button>
						{:else}
							{#if phraseMatch}
								{@const phrase = phraseMatch.phrase}
								<button
									type="button"
									role="option"
									aria-selected="false"
									class="cand-chip phrase-chip"
									aria-label={t(`Smart Phrase: ${phrase.text}`, `स्मार्ट वाक्यांश: ${phrase.text}`)}
									onpointerdown={(e) => onPhrasePointerDown(e, phrase.id)}
									onpointerup={clearPhraseHold}
									onpointerleave={clearPhraseHold}
									onpointercancel={clearPhraseHold}
									oncontextmenu={(e) => {
										e.preventDefault();
										clearPhraseHold();
										phraseMenuId = phrase.id;
									}}
									onclick={() => {
										if (!phraseHeld) expandPhrase();
										phraseHeld = false;
									}}
								>
									<span class="cand-main">⚡ {phrase.text.trim()}</span>
								</button>
							{:else if canUndoPhraseDelete}
								<button
									type="button"
									class="cand-chip undo-chip"
									onpointerdown={keepFocus}
									onclick={() => {
										if (deletedPhrase) restorePhrase(deletedPhrase.phrase);
										deletedPhrase = null;
									}}
								>
									↩ {t('Undo delete', 'मेटाएको फर्काउनुहोस्')}
								</button>
							{/if}
							{#if lastAutoCommit && !composingRoman}
								<button
									type="button"
									class="cand-chip undo-chip"
									onpointerdown={keepFocus}
									onclick={() => composer.undoLast()}
								>
									↩ "{lastAutoCommit.original}"
								</button>
							{:else}
								{#each candidates as cand, idx (`${cand.text}-${idx}`)}
									{#if idx > 0}
										<span class="cand-sep" aria-hidden="true"></span>
									{/if}
									<button
										type="button"
										role="option"
										aria-selected={cand.isAutoCommit}
										class="cand-chip"
										class:auto-commit={cand.isAutoCommit}
										onpointerdown={keepFocus}
										onclick={() => composer.pick(cand)}
									>
										<span class="cand-main" lang={cand.isVerbatim ? 'en' : 'ne'}>
											{cand.isVerbatim ? `“${cand.text}”` : cand.text}
										</span>
										{#if cand.isAutoCommit && !cand.isVerbatim}
											<span class="cand-sub">{composingRoman}</span>
										{/if}
									</button>
								{/each}
								{#if candidates.length === 0 && composingRoman}
									<button
										type="button"
										class="cand-chip auto-commit"
										onpointerdown={keepFocus}
										onclick={() => composer.commit(false, ' ')}
									>
										<span class="cand-main">{composingRoman}</span>
									</button>
								{/if}
							{/if}
						{/if}
					</div>
				{:else if !actionsCollapsed}
					<!-- The order of the Android app -->
					<div class="smartbar-actions">
						<!-- 1. Patro / Nepali Tools (Calendar) -->
						<button
							type="button"
							class="smart-action-btn"
							title="Patro, Date, Snippets, Numerals & Preeti"
							aria-label="Open Nepali Patro and tools"
							onpointerdown={keepFocus}
							onclick={() => (activePanel = 'patro')}
						>
							<svg viewBox="0 0 24 24" width="21" height="21" aria-hidden="true">
								<rect x="3.5" y="4.5" width="17" height="16" rx="2.5" />
								<path d="M8 2.5v3M16 2.5v3M3.5 9.5h17" />
								<circle cx="8.5" cy="13.5" r="0.9" fill="currentColor" stroke="none" />
								<circle cx="12" cy="13.5" r="0.9" fill="currentColor" stroke="none" />
								<circle cx="15.5" cy="13.5" r="0.9" fill="currentColor" stroke="none" />
								<circle cx="8.5" cy="17" r="0.9" fill="currentColor" stroke="none" />
								<circle cx="12" cy="17" r="0.9" fill="currentColor" stroke="none" />
							</svg>
						</button>

						<!-- 2. Stickers (emoji has its own key on the bottom row) -->
						<button
							type="button"
							class="smart-action-btn"
							title="Nepali stickers"
							aria-label="Open Nepali stickers"
							onpointerdown={keepFocus}
							onclick={() => openPanel('media', 'stickers')}
						>
							<svg viewBox="0 0 24 24" width="21" height="21" aria-hidden="true">
								<path
									d="M14 20.5H7A3.5 3.5 0 0 1 3.5 17V7A3.5 3.5 0 0 1 7 3.5h10A3.5 3.5 0 0 1 20.5 7v7L14 20.5V17a3 3 0 0 1 3-3h3.5"
								/>
								<path d="M7.8 12.2a4.2 4.2 0 0 0 4 2.4" />
								<circle cx="8.8" cy="8.7" r="1.1" fill="currentColor" stroke="none" />
								<circle cx="15.2" cy="8.7" r="1.1" fill="currentColor" stroke="none" />
							</svg>
						</button>

						<!-- 3. Text Editing (4-way diamond arrows — exact Screenshot 1-3 glyph!) -->
						<button
							type="button"
							class="smart-action-btn"
							title="Text editing and cursor pad"
							aria-label="Open text editing pad"
							onpointerdown={keepFocus}
							onclick={() => (activePanel = 'text_edit')}
						>
							<svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
								<polygon points="12,3.2 15.2,7.2 8.8,7.2" fill="currentColor" stroke="none" />
								<polygon points="12,20.8 15.2,16.8 8.8,16.8" fill="currentColor" stroke="none" />
								<polygon points="3.2,12 7.2,8.8 7.2,15.2" fill="currentColor" stroke="none" />
								<polygon points="20.8,12 16.8,8.8 16.8,15.2" fill="currentColor" stroke="none" />
								<rect x="9.8" y="9.8" width="4.4" height="4.4" rx="0.8" fill="currentColor" stroke="none" />
							</svg>
						</button>

						<!-- 4. Clipboard -->
						<button
							type="button"
							class="smart-action-btn"
							title="Clipboard"
							aria-label="Open clipboard"
							onpointerdown={keepFocus}
							onclick={() => {
								moreInitialTab = 'clipboard';
								activePanel = 'more';
							}}
						>
							<svg viewBox="0 0 24 24" width="21" height="21" aria-hidden="true">
								<path d="M9 4.5H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-12a2 2 0 0 0-2-2h-2" />
								<rect x="9" y="3" width="6" height="3.4" rx="1.2" />
								<path d="M8.5 11.5h7M8.5 15.5h4.5" />
							</svg>
						</button>

						<!-- 5. Smart Phrase -->
						<button
							type="button"
							class="smart-action-btn"
							title={t('Smart Phrase', 'स्मार्ट वाक्यांश')}
							aria-label={t('Open Smart Phrases', 'स्मार्ट वाक्यांश खोल्नुहोस्')}
							onpointerdown={keepFocus}
							onclick={() => openPhrases()}
						>
							<svg viewBox="0 0 24 24" width="21" height="21" aria-hidden="true">
								<path d="M13 3 5.5 13.5H11L10 21l8-11h-5.6L13 3z" />
							</svg>
						</button>

						<!-- 6. More (...) Quick Actions -->
						<button
							type="button"
							class="smart-action-btn"
							title="Quick actions, themes, number row & stylish text"
							aria-label="Open quick actions"
							onpointerdown={keepFocus}
							onclick={() => {
								moreInitialTab = 'settings';
								activePanel = 'more';
							}}
						>
							<svg viewBox="0 0 24 24" width="21" height="21" aria-hidden="true">
								<circle cx="6" cy="12" r="1.65" fill="currentColor" stroke="none" />
								<circle cx="12" cy="12" r="1.65" fill="currentColor" stroke="none" />
								<circle cx="18" cy="12" r="1.65" fill="currentColor" stroke="none" />
							</svg>
						</button>

						<!-- 7. Microphone (Honest Shrota Voice info) -->
						<button
							type="button"
							class="smart-action-btn"
							title="Shrota on-device voice typing (Android)"
							aria-label="About Shrota on-device Nepali voice typing"
							onpointerdown={keepFocus}
							onclick={() => (activePanel = 'voice')}
						>
							<svg viewBox="0 0 24 24" width="21" height="21" aria-hidden="true">
								<rect x="9.2" y="3.5" width="5.6" height="10.2" rx="2.8" fill="currentColor" stroke="none" />
								<path d="M6.2 11.2a5.8 5.8 0 0 0 11.6 0M12 17v3.4M9 20.4h6" />
							</svg>
						</button>
					</div>
				{:else}
					<div class="smartbar-spacer"></div>
				{/if}

				<!-- 8. FAR-RIGHT FLAG BUTTON (Tap = cycle layout, Long-press / Right-click / Caret = picker) -->
				<div class="flag-group">
					<button
						type="button"
						class="flag-btn"
						aria-label={`Switch layout (${subtype.accessibilityLabel}). Tap to cycle, hold or right-click for all 6 layouts.`}
						title="Tap to cycle layout · Hold or right-click for all 6 layouts"
						onpointerdown={onFlagPointerDown}
						onpointerup={onFlagPointerUp}
						onpointercancel={onKeyPointerCancel}
						oncontextmenu={(e) => {
							e.preventDefault();
							layoutPickerOpen = !layoutPickerOpen;
						}}
						onclick={(e) => {
							// Keyboard activation (Enter/Space) when pointer events didn't fire
							if (e.detail === 0) cycleLayout();
						}}
					>
						<FlagBadge {layoutId} size="md" />
					</button>
					<button
						type="button"
						class="flag-caret"
						aria-label="Open 6-layout picker"
						aria-expanded={layoutPickerOpen}
						onpointerdown={keepFocus}
						onclick={() => (layoutPickerOpen = !layoutPickerOpen)}
					>
						<svg viewBox="0 0 12 12" width="10" height="10" aria-hidden="true">
							<path d="M2.5 4.2 6 7.8l3.5-3.6" />
						</svg>
					</button>
				</div>
			</div>

			<!-- FIXED-HEIGHT ZERO-CLS KEYBOARD KEY GRID -->
			<div class="keys-stage" data-rows={keyRows.length}>
				{#each keyRows as row, rIdx (`row-${rIdx}-${row.length}`)}
					{@const isIndentedNineRow =
						viewMode === 'characters' &&
						(layoutId === 'qwerty' || layoutId === 'nepali_romanized') &&
						row.length === 9 &&
						!row.some((k) => k.isShift || k.isSpace)}
					<div class="key-row" class:indented-nine={isIndentedNineRow}>
						{#each row as key, cIdx (key.id)}
							<button
								type="button"
								class="keycap"
								class:pressed={pressedKeyId === key.id}
								class:enter={key.isEnter}
								class:space={key.isSpace}
								class:modifier={key.isModifier}
								class:func-key={key.isFunctionKey}
								class:caps-lock={key.isShift && shiftState === 'caps_lock'}
								class:shift-on={key.isShift && shiftState === 'shifted'}
								class:small-text={key.action === 'VIEW_SYMBOLS' ||
									key.action === 'VIEW_SYMBOLS2' ||
									key.action === 'VIEW_CHARACTERS' ||
									key.action === 'VIEW_NUMERIC_ADVANCED' ||
									key.code === 8205 ||
									key.code === 8204}
								style:--key-w={key.weight}
								aria-label={key.ariaLabel}
								aria-pressed={key.isShift ? shiftState !== 'unshifted' : undefined}
								onpointerdown={(e) => onKeyPointerDown(e, key, rIdx, cIdx, row.length)}
								onpointerup={(e) => onKeyPointerUp(e, key)}
								onpointerleave={onKeyPointerCancel}
								onpointercancel={onKeyPointerCancel}
								oncontextmenu={(e) => onKeyContextMenu(e, key, rIdx, cIdx, row.length)}
								onclick={(e) => {
									// Accessible keyboard Enter/Space trigger
									if (e.detail === 0) handleVirtualKey(key);
								}}
							>
								{#if key.hint}
									<span class="key-hint" aria-hidden="true">{key.hint}</span>
								{/if}

								{#if key.isShift}
									<!-- Authentic Akshar Shift Chevron/Arrow (Screenshot 1-3) -->
									<svg class="key-icon" viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
										{#if shiftState === 'caps_lock'}
											<path d="M5 13.5 12 6.5l7 7" stroke-width="2.3" />
											<path d="M7.5 18h9" stroke-width="2.3" />
										{:else if shiftState === 'shifted'}
											<polygon points="12,5.5 19.5,14 4.5,14" fill="currentColor" stroke="none" />
										{:else}
											<path d="M6.5 14.5 12 9l5.5 5.5" stroke-width="2.1" />
										{/if}
									</svg>
								{:else if key.isDelete}
									<!-- Authentic Akshar Backspace Pentagon-X (Screenshot 1-3) -->
									<svg class="key-icon" viewBox="0 0 26 20" width="24" height="19" aria-hidden="true">
										<path d="M9.2 2.5h12.3a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H9.2a2 2 0 0 1-1.55-.74L2.5 10l5.15-6.76A2 2 0 0 1 9.2 2.5Z" />
										<path d="m12.5 7 5 6m0-6-5 6" />
									</svg>
								{:else if key.isEnter}
									<!-- Crisp White Return Icon on Crimson Enter Key -->
									<svg class="key-icon" viewBox="0 0 24 24" width="23" height="23" aria-hidden="true">
										<path d="M19 6v6a3 3 0 0 1-3 3H6.5" stroke-width="2.2" />
										<path d="m10 11.5-3.8 3.5L10 18.5" stroke-width="2.2" />
									</svg>
								{:else if key.action === 'IME_UI_MODE_MEDIA'}
									<svg class="key-icon" viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
										<circle cx="12" cy="12" r="8.6" />
										<circle cx="9.2" cy="10.2" r="1.1" fill="currentColor" stroke="none" />
										<circle cx="14.8" cy="10.2" r="1.1" fill="currentColor" stroke="none" />
										<path d="M8.4 14a4.3 4.3 0 0 0 7.2 0" />
									</svg>
								{:else if key.isSpace}
									<span class="space-watermark" lang={isNepaliLayout(layoutId) ? 'ne' : 'en'}>
										{key.displayLabel}
									</span>
								{:else}
									<span class="key-main" lang={isNepaliLayout(layoutId) ? 'ne' : 'en'}>
										{key.displayLabel}
									</span>
								{/if}
							</button>
						{/each}
					</div>
				{/each}

				<!-- Compact M3E Floating Keypress Preview Bubble (opt-in; off by default) -->
				{#if activeKeyPreview && !activePopup}
					{@const rowTopPct = (activeKeyPreview.rowIdx / Math.max(1, activeKeyPreview.rowCount)) * 100}
					<div
						class="key-press-bubble"
						aria-hidden="true"
						style:left={`${activeKeyPreview.xPercent}%`}
						style:top={`calc(${rowTopPct}% - 48px)`}
						lang={isNepaliLayout(layoutId) ? 'ne' : 'en'}
					>
						{activeKeyPreview.label}
					</div>
				{/if}

				<!-- Long-press Floating Popup Box -->
				{#if activePopup}
					<!-- svelte-ignore a11y_no_static_element_interactions -->
					<div
						class="popup-scrim"
						onpointerdown={(e) => {
							if (e.target === e.currentTarget) {
								e.preventDefault();
								activePopup = null;
							}
						}}
					>
						<div
							class="key-popup-box"
							role="menu"
							aria-label="Alternate characters"
							style:left={`${activePopup.xPercent}%`}
							style:top={`${Math.max(4, activePopup.rowIdx * 18)}%`}
						>
							{#each activePopup.items as item (`${item.label}-${item.output}`)}
								<button
									type="button"
									role="menuitem"
									class="popup-item"
									class:main={item.isMain}
									onpointerdown={keepFocus}
									onclick={() => handlePopupPick(item)}
								>
									{item.displayLabel}
								</button>
							{/each}
						</div>
					</div>
				{/if}
			</div>

			<!-- Subtle native bottom gesture bar cue -->
			<div class="bottom-pill-bar" aria-hidden="true">
				<span class="gesture-pill"></span>
			</div>
		{/if}

		{#if layoutPickerOpen}
			<LayoutPickerPopover
				activeLayoutId={layoutId}
				onSelect={(next) => {
					composer.commit(true);
					layoutId = next;
					viewMode = 'characters';
					shiftState = 'unshifted';
					activePanel = 'none';
				}}
				onClose={() => (layoutPickerOpen = false)}
			/>
		{/if}
	</div>
</section>

<style>
	/* ------------------------------------------------------------------
	 * FULL EDGE-TO-EDGE DOCK WITH BALANCED KEY PROPORTIONS ON ALL SCREENS
	 * - Mobile / standard laptops: 100% edge-to-edge flush keys + surface
	 * - Huge / ultrawide monitors (> 1280px): full-width themed surface dock
	 *   with centered 1280px key deck and generous viewport-scaled height
	 *   so keys stay tactile and tall instead of stretched pancake strips.
	 * ------------------------------------------------------------------ */
	.akshar-keyboard-shell {
		width: 100%;
		max-width: none;
		margin: 0;
		display: flex;
		flex-direction: column;
		border-top: 1px solid var(--border-subtle);
		border-bottom: 1px solid var(--border-subtle);
		--kb-content-max: 1280px;
		--kb-body-h: clamp(380px, 47svh, 540px);
	}

	.akshar-keyboard-shell.expanded {
		--kb-body-h: clamp(410px, 52svh, 580px);
	}

	@media (max-width: 640px) {
		.akshar-keyboard-shell,
		.akshar-keyboard-shell.expanded {
			--kb-body-h: clamp(252px, 37svh, 340px);
		}
	}

	/* Integrated full-width composer docked cleanly on top of keyboard */
	.composer-dock {
		width: 100%;
		background: var(--surface-container-lowest);
		border-bottom: 1px solid var(--outline-hairline);
	}

	.composer-inner {
		width: 100%;
		max-width: var(--kb-content-max);
		margin: 0 auto;
		padding: 0.65rem clamp(0.75rem, 2vw, 1.25rem) 0.72rem;
		display: flex;
		flex-direction: column;
		gap: 0.42rem;
	}

	.composer-bar {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem 0.9rem;
		flex-wrap: wrap;
	}

	.layout-indicator {
		display: inline-flex;
		align-items: center;
		gap: 0.45rem;
		padding: 0.28rem 0.7rem;
		border-radius: var(--radius-pill);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-low);
		color: var(--ink-primary);
		font-size: 0.8rem;
		font-weight: 600;
		cursor: pointer;
		transition:
			background-color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.layout-indicator:hover {
			background: var(--surface-container);
		}
	}

	.layout-indicator:active {
		transform: scale(0.97);
	}

	.layout-indicator .caret {
		opacity: 0.65;
		font-size: 0.72rem;
	}

	.composer-meta {
		display: flex;
		align-items: center;
		gap: 0.45rem;
		flex-wrap: wrap;
		margin-left: auto;
	}

	.privacy-pill {
		display: inline-flex;
		align-items: center;
		gap: 0.4rem;
		font-size: 0.76rem;
		color: var(--ink-muted);
	}

	.char-count {
		font-size: 0.76rem;
		font-variant-numeric: tabular-nums;
		color: var(--ink-muted);
		padding: 0 0.25rem;
	}

	.dock-btn {
		min-width: 4.4rem;
		min-height: 30px;
		padding: 0.26rem 0.78rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--surface-container-low);
		color: var(--ink-primary);
		font-size: 0.78rem;
		font-weight: 600;
		text-align: center;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.dock-btn:hover:not(:disabled) {
			background: var(--surface-container-high);
		}
	}

	.dock-btn:active:not(:disabled) {
		transform: scale(0.96);
		border-radius: var(--shape-morph-active);
	}

	.dock-btn.copied {
		background: var(--status-success-bg);
		color: var(--status-success);
	}

	.dock-btn:disabled {
		opacity: 0.4;
		cursor: not-allowed;
	}

	.composer-input {
		width: 100%;
		border: 0;
		background: transparent;
		padding: 0.15rem 0;
		font-family: var(--font-ui);
		font-size: clamp(1.1rem, 1.8vw, 1.38rem);
		line-height: 1.55;
		color: var(--ink-primary);
		resize: none;
		min-height: 2.8em;
	}

	.composer-input:focus-visible {
		outline: 2px solid var(--focus-ring);
		outline-offset: 4px;
		border-radius: var(--radius-xs);
	}

	.composer-input::placeholder {
		color: var(--ink-muted);
		opacity: 0.78;
	}

	/* Phones: layout name, Copy and Clear share one line so the keyboard fits the first screen */
	@media (max-width: 640px) {
		.composer-bar {
			flex-wrap: wrap;
			gap: 0.3rem 0.4rem;
		}
		.composer-meta {
			display: contents;
		}
		.layout-indicator {
			flex: 1 1 0;
			min-width: 0;
		}
		.layout-indicator > span[lang] {
			overflow: hidden;
			text-overflow: ellipsis;
			white-space: nowrap;
		}
		.char-count {
			display: none;
		}
		.dock-btn {
			min-width: 0;
		}
		.privacy-pill {
			order: 1;
			flex-basis: 100%;
		}
		.composer-input {
			min-height: 1.7em;
			height: 1.7em;
		}
		.akshar-keyboard-shell.expanded .composer-input {
			height: auto;
		}
	}

	/* ------------------------------------------------------------------
	 * NATIVE KEYBOARD SURFACE (100% edge-to-edge full width, Zero-CLS height)
	 * ------------------------------------------------------------------ */
	.keyboard-surface {
		position: relative;
		width: 100%;
		height: var(--kb-body-h);
		background-color: var(--kb-bg);
		color: var(--kb-on-bg);
		display: flex;
		flex-direction: column;
		user-select: none;
		-webkit-user-select: none;
		touch-action: manipulation;
		overflow: hidden;
	}

	.keyboard-surface.has-bg-image {
		background-image: var(--kb-bg-image);
		background-size: cover;
		background-position: center;
	}

	.panel-stage {
		width: 100%;
		max-width: var(--kb-content-max);
		margin-inline: auto;
		height: 100%;
		display: flex;
		flex-direction: column;
	}

	/* Smartbar (exact match to Screenshots 1-3) */
	.smartbar {
		height: clamp(48px, 5.2svh, 58px);
		width: 100%;
		max-width: var(--kb-content-max);
		margin-inline: auto;
		padding: 5px 12px;
		display: flex;
		align-items: center;
		gap: 6px;
		background: var(--kb-smartbar-bg);
		flex-shrink: 0;
	}

	@media (max-width: 640px) {
		.smartbar {
			height: 46px;
			padding: 4px 6px;
			gap: 4px;
		}
	}

	.smart-circle {
		width: 38px;
		height: 38px;
		border-radius: 9999px;
		border: 0;
		background: var(--kb-secondary-container, var(--kb-surface-solid));
		color: var(--kb-on-secondary-container, var(--kb-on-surface));
		box-shadow: none;
		display: inline-grid;
		place-items: center;
		cursor: pointer;
		flex-shrink: 0;
		transition:
			background-color 90ms ease,
			color 90ms ease;
	}

	.smart-circle:active {
		background: var(--kb-surface-pressed);
		color: var(--kb-on-pressed);
	}

	.smart-circle svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.1;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.smartbar-actions {
		flex: 1;
		display: flex;
		align-items: center;
		justify-content: space-around;
		gap: 2px;
		min-width: 0;
	}

	.smartbar-spacer {
		flex: 1;
	}

	.smart-action-btn {
		width: 42px;
		height: 38px;
		/* Without its own padding, seven of them shrink to fit a 320 px screen. */
		padding: 0;
		border-radius: 10px;
		border: 0;
		background: transparent;
		color: var(--kb-on-bg);
		display: inline-grid;
		place-items: center;
		cursor: pointer;
		transition: background-color 90ms ease;
	}

	.smart-action-btn:hover,
	.smart-action-btn:active {
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
	}

	.smart-action-btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.85;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	@media (max-width: 420px) {
		.smart-action-btn {
			width: 34px;
			height: 36px;
		}
		.flag-btn {
			min-width: 38px;
			padding: 0 4px;
		}
		.smart-circle {
			width: 34px;
			height: 34px;
		}
	}

	/* Candidate Strip */
	.candidates-strip {
		flex: 1;
		min-width: 0;
		height: 40px;
		display: flex;
		align-items: center;
		gap: 4px;
		overflow-x: auto;
		scrollbar-width: none;
		padding: 0 4px;
	}

	.candidates-strip::-webkit-scrollbar {
		display: none;
	}

	.cand-sep {
		width: 1px;
		height: 20px;
		background: var(--kb-spacer);
		flex-shrink: 0;
	}

	.cand-chip {
		display: inline-flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		min-width: 52px;
		max-width: 180px;
		height: 36px;
		padding: 0 14px;
		border-radius: var(--kb-shape-pill, 9999px);
		border: 0;
		background: transparent;
		color: var(--kb-on-bg);
		font-size: 0.94rem;
		font-weight: 500;
		line-height: 1.1;
		white-space: nowrap;
		cursor: pointer;
		flex-shrink: 0;
		transition:
			background-color 90ms ease,
			color 90ms ease;
	}

	.cand-chip:hover {
		background: var(--kb-surface-pressed);
		color: var(--kb-on-pressed);
	}

	.cand-chip.auto-commit {
		background: var(--kb-auto-commit-bg);
		color: var(--kb-on-auto-commit);
		border: 0;
		font-weight: 700;
	}

	.cand-chip.auto-commit:active {
		background: var(--kb-primary);
		color: var(--kb-on-primary);
	}

	.cand-chip.phrase-chip {
		max-width: 260px;
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		touch-action: manipulation;
		user-select: none;
		-webkit-user-select: none;
		-webkit-touch-callout: none;
	}

	.phrase-chip .cand-main {
		max-width: 232px;
		/* Room for the signs above and below Devanagari letters. */
		line-height: 1.7;
	}

	.cand-chip.undo-chip {
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		border: 1px solid var(--kb-panel-border, var(--kb-key-border));
		font-size: 0.84rem;
	}

	.cand-main {
		overflow: hidden;
		text-overflow: ellipsis;
		max-width: 155px;
		/* The signs above and below Devanagari letters reach outside the line: do not cut them off. */
		padding-block: 0.35em;
		margin-block: -0.35em;
	}

	.cand-sub {
		font-size: 0.62rem;
		font-weight: 600;
		opacity: 0.78;
		line-height: 1;
		margin-top: 1px;
	}

	/* Flag Button Group */
	.flag-group {
		display: inline-flex;
		align-items: center;
		flex-shrink: 0;
		border-radius: 10px;
	}

	.flag-btn {
		height: 38px;
		min-width: 44px;
		padding: 0 7px;
		border: 0;
		border-radius: 10px 4px 4px 10px;
		background: transparent;
		color: var(--kb-on-bg);
		display: inline-flex;
		align-items: center;
		justify-content: center;
		cursor: pointer;
	}

	.flag-btn:hover,
	.flag-caret:hover {
		background: var(--kb-surface-solid);
	}

	.flag-caret {
		height: 34px;
		width: 18px;
		padding: 0;
		border: 0;
		border-radius: 4px 10px 10px 4px;
		background: transparent;
		color: var(--kb-on-surface-variant);
		display: inline-grid;
		place-items: center;
		cursor: pointer;
	}

	.flag-caret svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	/* ------------------------------------------------------------------
	 * KEY GRID (edge-to-edge on phones/laptops; centered 1280px max on ultrawide)
	 * ------------------------------------------------------------------ */
	.keys-stage {
		position: relative;
		flex: 1;
		width: 100%;
		max-width: var(--kb-content-max);
		margin-inline: auto;
		padding: 5px 10px 6px;
		display: flex;
		flex-direction: column;
		gap: 8px;
		min-height: 0;
	}

	.keys-stage[data-rows='5'] {
		gap: 6px;
	}

	@media (min-width: 1200px) {
		.keys-stage {
			padding: 6px 14px 8px;
			gap: 10px;
		}
		.keys-stage[data-rows='5'] {
			gap: 7px;
		}
	}

	@media (max-width: 640px) {
		.keys-stage {
			padding: 3px 4px 3px;
			gap: 5px;
		}
		.keys-stage[data-rows='5'] {
			gap: 4px;
		}
	}

	.key-row {
		flex: 1;
		width: 100%;
		display: flex;
		align-items: stretch;
		gap: 7px;
		min-height: 0;
	}

	@media (min-width: 1200px) {
		.key-row {
			gap: 9px;
		}
	}

	.key-row.indented-nine {
		padding-inline: 4.8%;
	}

	@media (max-width: 640px) {
		.key-row {
			gap: 4px;
		}
		.key-row.indented-nine {
			padding-inline: 4.5%;
		}
	}

	/* Material 3 Expressive keycaps: tonal separation, 0dp shadow, expressive resting & pressed shapes */
	.keycap {
		position: relative;
		flex: var(--key-w, 1) 1 0%;
		min-width: 0;
		height: 100%;
		padding: 0 2px;
		border-radius: var(--kb-shape-letter, 12px);
		border: 1px solid var(--kb-cap-border, transparent);
		background: var(--kb-surface);
		color: var(--kb-on-surface);
		box-shadow: var(--kb-key-shadow, none);
		display: inline-flex;
		align-items: center;
		justify-content: center;
		cursor: pointer;
		font-family: var(--font-ui);
		font-size: clamp(1.12rem, 1.85vw, 1.68rem);
		font-weight: 450;
		line-height: 1;
		transition:
			background-color 90ms ease,
			color 90ms ease,
			border-radius 110ms cubic-bezier(0.22, 1.08, 0.36, 1),
			transform 80ms ease;
	}

	.keys-stage[data-rows='5'] .keycap {
		font-size: clamp(1.02rem, 1.65vw, 1.46rem);
	}

	@media (max-width: 640px) {
		.keycap {
			border-radius: 10px;
		}
	}

	@media (hover: hover) and (pointer: fine) {
		.keycap:hover {
			filter: brightness(0.985);
		}
	}

	.keycap.pressed,
	.keycap:active {
		background: var(--kb-surface-pressed);
		color: var(--kb-on-pressed);
		border-color: transparent;
		border-radius: var(--kb-shape-pressed-letter, 20px);
		transform: scale(0.98);
	}

	@media (max-width: 640px) {
		.keycap.pressed,
		.keycap:active {
			border-radius: 16px;
		}
	}

	/* Function keys: secondary-container, 16dp resting -> 50% pill pressed */
	.keycap.func-key {
		background: var(--kb-func-surface);
		color: var(--kb-on-func);
		border-radius: var(--kb-shape-func, 16px);
	}

	@media (max-width: 640px) {
		.keycap.func-key {
			border-radius: 13px;
		}
	}

	.keycap.func-key.pressed,
	.keycap.func-key:active {
		background: var(--kb-surface-pressed);
		color: var(--kb-on-pressed);
		border-color: transparent;
		border-radius: var(--kb-shape-pill, 9999px);
	}

	/* Spacebar: surface-container-high, 50% pill -> 16dp pressed */
	.keycap.space {
		background: var(--kb-space-surface);
		color: var(--kb-on-surface-variant);
		border-radius: var(--kb-shape-pill, 9999px);
	}

	.keycap.space.pressed,
	.keycap.space:active {
		background: var(--kb-surface-pressed);
		color: var(--kb-on-pressed);
		border-color: transparent;
		border-radius: var(--kb-shape-func, 16px);
	}

	/* Enter: primary accent, 50% pill -> 16dp pressed, bold emphasised weight, 0dp shadow */
	.keycap.enter {
		background: var(--kb-primary);
		color: var(--kb-on-primary);
		border-radius: var(--kb-shape-pill, 9999px);
		border-color: transparent;
		box-shadow: none;
		font-weight: 700;
	}

	.keycap.enter.pressed,
	.keycap.enter:active {
		background: var(--kb-primary-variant);
		color: var(--kb-on-primary);
		border-radius: var(--kb-shape-func, 16px);
	}

	/* Active Caps Lock: tertiary-container pill, no outline */
	.keycap.caps-lock {
		background: var(--kb-active-bg);
		color: var(--kb-on-active);
		border-color: transparent;
		border-radius: var(--kb-shape-pill, 9999px);
	}

	.keycap.shift-on {
		background: var(--kb-surface-pressed);
		color: var(--kb-on-pressed);
		border-color: transparent;
	}

	@media (prefers-reduced-motion: reduce) {
		.keycap,
		.smart-circle,
		.cand-chip {
			transition: none;
		}
		.keycap.pressed,
		.keycap:active {
			transform: none;
		}
	}

	.keycap.small-text {
		font-size: clamp(0.84rem, 1.4vw, 1.08rem);
		font-weight: 500;
		white-space: pre-line;
		line-height: 1.05;
	}

	.key-hint {
		position: absolute;
		top: 4px;
		right: 6px;
		font-family: var(--font-ui);
		font-variant-numeric: tabular-nums;
		font-size: clamp(0.64rem, 0.9vw, 0.84rem);
		font-weight: 500;
		line-height: 1;
		color: var(--kb-on-surface-variant);
		opacity: 0.88;
		pointer-events: none;
	}

	@media (max-width: 480px) {
		.key-hint {
			top: 2px;
			right: 3px;
			font-size: 0.58rem;
		}
	}

	.key-main {
		display: inline-block;
		/* Poppins needs 1.4em; a tighter box cuts the tails of g, j, p, q, y */
		line-height: 1.4;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.space-watermark {
		font-family: var(--font-display);
		font-size: clamp(0.76rem, 1.1vw, 0.92rem);
		font-weight: 600;
		letter-spacing: 0.02em;
		color: var(--kb-on-surface-variant);
		opacity: 0.44;
	}

	.space-watermark:lang(ne) {
		letter-spacing: 0 !important;
	}

	.key-icon {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.85;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	/* Compact M3E Floating Keypress Preview Bubble (opt-in; mirrors Android PopupBaseBox) */
	.key-press-bubble {
		position: absolute;
		z-index: 22;
		transform: translateX(-50%);
		min-width: 44px;
		height: 46px;
		padding: 0 10px;
		border-radius: 14px;
		background: var(--kb-popup-bg);
		color: var(--kb-on-surface);
		border: 1px solid var(--kb-key-border);
		box-shadow: var(--shadow-popover);
		display: inline-flex;
		align-items: center;
		justify-content: center;
		font-family: var(--font-ui);
		font-size: 1.38rem;
		font-weight: 500;
		line-height: 1.28;
		white-space: nowrap;
		overflow: visible;
		pointer-events: none;
	}

	/* Long-press Popup Box */
	.popup-scrim {
		position: absolute;
		inset: 0;
		z-index: 25;
	}

	.key-popup-box {
		position: absolute;
		transform: translateX(-50%);
		display: flex;
		flex-wrap: wrap;
		max-width: min(320px, 90%);
		gap: 3px;
		padding: 5px;
		border-radius: var(--kb-shape-func, 16px);
		background: var(--kb-popup-bg);
		color: var(--kb-on-surface);
		border: 1px solid var(--kb-panel-border, var(--kb-key-border));
		box-shadow: 0 8px 24px rgba(18, 27, 46, 0.24);
	}

	.popup-item {
		min-width: 38px;
		height: 38px;
		padding: 0 8px;
		border-radius: var(--kb-shape-letter, 12px);
		border: 0;
		background: transparent;
		color: var(--kb-on-surface);
		font-size: 1.15rem;
		cursor: pointer;
		display: inline-grid;
		place-items: center;
	}

	.popup-item.main,
	.popup-item:hover {
		background: var(--kb-popup-focus);
		color: var(--kb-on-pressed);
		font-weight: 700;
	}

	/* Bottom subtle pill bar */
	.bottom-pill-bar {
		height: 14px;
		display: grid;
		place-items: center;
		flex-shrink: 0;
	}

	.gesture-pill {
		width: min(132px, 34%);
		height: 4px;
		border-radius: 999px;
		background: var(--kb-on-bg);
		opacity: 0.2;
	}

	/* Honest Shrota Voice Info Panel */
	.voice-stage {
		padding: 0;
	}

	.voice-topbar {
		display: flex;
		align-items: center;
		gap: 10px;
		height: 48px;
		padding: 4px 10px;
		border-bottom: 1px solid var(--kb-key-border);
	}

	.voice-card {
		flex: 1;
		max-width: 720px;
		width: 100%;
		margin: auto;
		padding: 16px;
		display: flex;
		align-items: center;
		gap: 16px;
	}

	.voice-icon {
		width: 56px;
		height: 56px;
		border-radius: 16px;
		background: var(--kb-auto-commit-bg);
		color: var(--kb-primary);
		display: inline-grid;
		place-items: center;
		flex-shrink: 0;
	}

	.voice-icon svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.voice-copy h3 {
		margin: 0 0 4px;
		font-size: 1.05rem;
		color: var(--kb-on-bg);
	}

	.voice-copy p {
		margin: 0 0 10px;
		font-size: 0.86rem;
		color: var(--kb-on-surface-variant);
		line-height: 1.5;
	}

	.voice-links {
		display: flex;
		flex-wrap: wrap;
		gap: 8px;
	}

	.voice-btn {
		display: inline-flex;
		align-items: center;
		padding: 6px 14px;
		border-radius: 999px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.82rem;
		font-weight: 600;
		text-decoration: none;
	}

	.voice-btn.primary {
		background: var(--kb-primary);
		color: var(--kb-on-primary);
		border-color: var(--kb-primary);
	}
</style>
