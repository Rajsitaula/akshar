<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	/**
	 * Built-in local Nepali Typing & Preeti Converter helper strip.
	 *
	 * Lets contributors enter Nepali Unicode without any Nepali OS keyboard installed, using
	 * three 100%-local tabs powered by Akshar's compiled Kotlin/JS engine (zero network calls):
	 *   1. Romanized -> Nepali (live Akshar transliteration & candidate chips)
	 *   2. Preeti -> Unicode (live Akshar PreetiConverter for typing or pasting Preeti)
	 *   3. Nepali Unicode / Direct typing (physical Bakaman/Phonetic typing + tap keypad)
	 */
	import { onDestroy } from 'svelte';
	import { pickText } from '$lib/i18n';
	import {
		KeyboardEngineBridge,
		applyFullStop,
		composeDevanagari,
		deleteDevanagari,
		getCoreToolsClient,
		mapHardwareKey,
		type Candidate
	} from '$lib/keyboard/engineBridge';
	import { DEVANAGARI_HELPER_GROUPS } from '$lib/labTaxonomy';
	import { usePreferences } from '$lib/preferences.svelte';

	type HelperTab = 'romanized' | 'preeti' | 'unicode';
	type DirectLayout = 'nepali_bakaman_preeti' | 'nepali_bakaman' | 'nepali_unicode_phonetic';

	const TAB_STORAGE_KEY = 'akshar:deva-helper-tab';

	interface Props {
		onInsert: (text: string) => void;
		onReplace?: (text: string) => void;
		defaultOpen?: boolean;
		targetLabel?: string;
	}

	let { onInsert, onReplace, defaultOpen = false, targetLabel = '' }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let open = $state(false);
	let initialized = $state(false);
	let activeTab = $state<HelperTab>('romanized');

	// Tab 1: Romanized -> Nepali
	let bridge: KeyboardEngineBridge | null = null;
	let romanInput = $state('');
	let romanOutput = $state('');
	let wordCandidates = $state<Candidate[]>([]);
	let romanSeq = 0;

	// Tab 2: Preeti -> Unicode
	let preetiInput = $state('');
	let preetiOutput = $state('');
	let preetiSeq = 0;

	// Tab 3: Direct Unicode physical typing (Bakaman / Unicode Phonetic) + clickable keypad
	let directLayout = $state<DirectLayout>('nepali_bakaman');
	let directText = $state('');
	let directInputEl = $state<HTMLInputElement | null>(null);

	function readSavedTab(): HelperTab {
		if (typeof window === 'undefined') return 'romanized';
		try {
			const saved = window.sessionStorage.getItem(TAB_STORAGE_KEY);
			if (saved === 'romanized' || saved === 'preeti' || saved === 'unicode') return saved;
		} catch {
			// Ignore storage errors
		}
		return 'romanized';
	}

	function selectTab(next: HelperTab) {
		activeTab = next;
		if (typeof window !== 'undefined') {
			try {
				window.sessionStorage.setItem(TAB_STORAGE_KEY, next);
			} catch {
				// Ignore storage errors
			}
		}
	}

	$effect(() => {
		if (!initialized) {
			open = defaultOpen;
			activeTab = readSavedTab();
			initialized = true;
		}
	});

	onDestroy(() => {
		bridge?.dispose();
		bridge = null;
	});

	function ensureBridge(): KeyboardEngineBridge {
		if (!bridge) {
			bridge = new KeyboardEngineBridge();
			bridge.scheduleFullDictionary();
		}
		return bridge;
	}

	function applyNepaliPeriod(text: string): string {
		if (!text.endsWith('.')) return text;
		const before = text.slice(0, -1);
		const edit = applyFullStop(before, 'normal', false);
		const kept = edit.deleteBefore > 0 ? before.slice(0, Math.max(0, before.length - edit.deleteBefore)) : before;
		return kept + edit.insert;
	}

	async function updateRomanized(raw: string) {
		romanInput = raw;
		const seq = ++romanSeq;
		const trimmed = raw.trim();
		if (!trimmed) {
			romanOutput = '';
			wordCandidates = [];
			return;
		}
		const b = ensureBridge();
		const lastWordMatch = raw.match(/([A-Za-z]+)$/);
		const [sentenceRes, wordRes] = await Promise.all([
			b.transliterateSentence(raw, {}, 5).catch(() => null),
			lastWordMatch ? b.transliterateWord(lastWordMatch[1], { maxCandidates: 6 }).catch(() => null) : Promise.resolve(null)
		]);
		if (seq !== romanSeq) return;
		const converted = sentenceRes?.output ?? raw;
		romanOutput = applyNepaliPeriod(converted);
		wordCandidates = wordRes ?? [];
	}

	function commitRomanOutput(replace = false) {
		const out = romanOutput.normalize('NFC').trim();
		if (!out) return;
		if (replace && onReplace) {
			onReplace(out);
		} else {
			onInsert(out);
		}
		romanInput = '';
		romanOutput = '';
		wordCandidates = [];
	}

	function pickCandidateChip(text: string) {
		const lastWordMatch = romanInput.match(/^(.*?)([A-Za-z]+)$/);
		if (lastWordMatch && lastWordMatch[1].trim().length > 0) {
			// Replace trailing token in the preview and insert the whole phrase.
			const prefixTokens = romanOutput.trimEnd().split(/\s+/);
			prefixTokens[prefixTokens.length - 1] = text;
			const merged = prefixTokens.join(' ').normalize('NFC');
			onInsert(merged);
			romanInput = '';
			romanOutput = '';
			wordCandidates = [];
			return;
		}
		onInsert(text.normalize('NFC'));
		romanInput = '';
		romanOutput = '';
		wordCandidates = [];
	}

	function handleRomanKeydown(event: KeyboardEvent) {
		if (event.isComposing || event.keyCode === 229) return;
		if (event.key === 'Enter') {
			event.preventDefault();
			commitRomanOutput(false);
		}
	}

	async function updatePreeti(raw: string) {
		preetiInput = raw;
		const seq = ++preetiSeq;
		if (!raw) {
			preetiOutput = '';
			return;
		}
		try {
			const unicode = await getCoreToolsClient().preetiToUnicode(raw);
			if (seq !== preetiSeq) return;
			preetiOutput = unicode.normalize('NFC');
		} catch {
			if (seq !== preetiSeq) return;
			preetiOutput = '';
		}
	}

	function commitPreetiOutput(replace = false) {
		const out = preetiOutput.normalize('NFC');
		if (!out.trim()) return;
		if (replace && onReplace) {
			onReplace(out);
		} else {
			onInsert(out);
		}
		preetiInput = '';
		preetiOutput = '';
	}

	function handlePreetiKeydown(event: KeyboardEvent) {
		if (event.isComposing || event.keyCode === 229) return;
		if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) {
			event.preventDefault();
			commitPreetiOutput(false);
		}
	}

	function handleDirectKeydown(event: KeyboardEvent) {
		if (event.isComposing || event.keyCode === 229) return;
		if (event.ctrlKey || event.metaKey || event.altKey) return;
		if (event.key === 'Enter') {
			event.preventDefault();
			commitDirectText(false);
			return;
		}
		const el = directInputEl;
		const start = el?.selectionStart ?? directText.length;
		const end = el?.selectionEnd ?? directText.length;

		if (event.key === 'Backspace' && start === end && start > 0) {
			const before = directText.slice(0, start);
			const delCount = deleteDevanagari(before, false);
			if (typeof delCount === 'number' && delCount > 0) {
				event.preventDefault();
				const nextPos = Math.max(0, start - delCount);
				directText = before.slice(0, nextPos) + directText.slice(end);
				requestAnimationFrame(() => el?.setSelectionRange(nextPos, nextPos));
			}
			return;
		}

		if (event.key === ' ' || event.key === 'Tab' || event.key.length > 1) return;

		const isLetterKey = /^Key[A-Z]$/.test(event.code);
		const capsOn = Boolean(event.getModifierState?.('CapsLock'));
		const effectiveShift = isLetterKey ? event.shiftKey !== capsOn : event.shiftKey;
		const mapped = mapHardwareKey(directLayout, event.code, effectiveShift);
		if (!mapped) return;
		event.preventDefault();
		const before = directText.slice(0, start);
		const after = directText.slice(end);
		const isPreetiFull = directLayout === 'nepali_bakaman_preeti';
		const edit = composeDevanagari(before, mapped, isPreetiFull, isPreetiFull);
		const kept = edit.deleteBefore > 0 ? before.slice(0, Math.max(0, before.length - edit.deleteBefore)) : before;
		const nextText = kept + edit.insert + after;
		const nextPos = kept.length + edit.insert.length;
		directText = nextText;
		requestAnimationFrame(() => el?.setSelectionRange(nextPos, nextPos));
	}

	function commitDirectText(replace = false) {
		const out = directText.normalize('NFC').trim();
		if (!out) return;
		if (replace && onReplace) {
			onReplace(out);
		} else {
			onInsert(out);
		}
		directText = '';
	}
</script>

<div class="helper-wrap">
	<div class="helper-header">
		<button
			type="button"
			class="helper-toggle"
			aria-expanded={open}
			onclick={() => (open = !open)}
		>
			<span class="deva helper-icon" aria-hidden="true">अ</span>
			<span>
				{t(
					'Nepali Typing & Preeti Converter (No Nepali keyboard needed)',
					'नेपाली टाइपिङ र प्रीति रूपान्तरण (नेपाली किबोर्ड बिना नै टाइप गर्नुहोस्)'
				)}
			</span>
			<span class="helper-caret" aria-hidden="true">{open ? '▲' : '▼'}</span>
		</button>
		{#if targetLabel}
			<span class="form-hint">{targetLabel}</span>
		{/if}
	</div>

	{#if open}
		<div class="helper-body stack-sm">
			<div
				class="helper-tabs"
				role="tablist"
				aria-label={t('Nepali typing method', 'नेपाली टाइप गर्ने तरिका')}
			>
				<button
					type="button"
					role="tab"
					aria-selected={activeTab === 'romanized'}
					class="helper-tab"
					class:active={activeTab === 'romanized'}
					onclick={() => selectTab('romanized')}
				>
					{t('Romanized → नेपाली', 'रोमनाइज्ड → नेपाली')}
				</button>
				<button
					type="button"
					role="tab"
					aria-selected={activeTab === 'preeti'}
					class="helper-tab"
					class:active={activeTab === 'preeti'}
					onclick={() => selectTab('preeti')}
				>
					{t('Preeti → युनिकोड', 'प्रीति → युनिकोड')}
				</button>
				<button
					type="button"
					role="tab"
					aria-selected={activeTab === 'unicode'}
					class="helper-tab"
					class:active={activeTab === 'unicode'}
					onclick={() => selectTab('unicode')}
				>
					{t('नेपाली अक्षर / Bakaman', 'नेपाली अक्षर / बकमान')}
				</button>
			</div>

			{#if activeTab === 'romanized'}
				<div class="tool-pane stack-xs">
					<div class="tool-row">
						<input
							type="text"
							lang="en"
							class="tool-input"
							value={romanInput}
							oninput={(e) => void updateRomanized((e.currentTarget as HTMLInputElement).value)}
							onkeydown={handleRomanKeydown}
							placeholder={t('Type Romanized Nepali (e.g. hamro bhasha, pariksha)...', 'रोमनाइज्ड टाइप गर्नुहोस् (जस्तै: hamro bhasha, pariksha)...')}
							autocomplete="off"
							autocapitalize="off"
							spellcheck="false"
							aria-label={t('Type Romanized Nepali to convert to Devanagari', 'देवनागरीमा बदल्न रोमनाइज्ड नेपाली टाइप गर्नुहोस्')}
						/>
						<button
							type="button"
							class="tool-btn primary"
							disabled={!romanOutput.trim()}
							onmousedown={(e) => e.preventDefault()}
							onclick={() => commitRomanOutput(false)}
						>
							{t('Insert', 'थप्नुहोस्')}
						</button>
						{#if onReplace}
							<button
								type="button"
								class="tool-btn"
								disabled={!romanOutput.trim()}
								onmousedown={(e) => e.preventDefault()}
								onclick={() => commitRomanOutput(true)}
							>
								{t('Replace', 'बदल्नुहोस्')}
							</button>
						{/if}
					</div>

					{#if romanOutput}
						<div class="preview-strip">
							<span class="preview-label">{t('Nepali Unicode:', 'नेपाली युनिकोड:')}</span>
							<span class="preview-deva deva" lang="ne">{romanOutput}</span>
						</div>
					{/if}

					{#if wordCandidates.length > 0}
						<div class="candidate-chips" aria-label={t('Suggestions', 'सुझावहरू')}>
							{#each wordCandidates as cand (cand.text)}
								<button
									type="button"
									class="cand-chip deva"
									lang="ne"
									onmousedown={(e) => e.preventDefault()}
									onclick={() => pickCandidateChip(cand.text)}
								>
									{cand.text}
								</button>
							{/each}
						</div>
					{:else}
						<p class="tool-hint">
							{t(
								'Runs offline in your browser with Akshar engine. Press Enter or click Insert to add to your answer.',
								'तपाईंको ब्राउजरभित्रै अफलाइन चल्छ। उत्तरमा थप्न Enter थिच्नुहोस् वा थप्नुहोस् क्लिक गर्नुहोस्।'
							)}
						</p>
					{/if}
				</div>
			{:else if activeTab === 'preeti'}
				<div class="tool-pane stack-xs">
					<div class="tool-row">
						<input
							type="text"
							lang="en"
							class="tool-input mono-preeti"
							value={preetiInput}
							oninput={(e) => void updatePreeti((e.currentTarget as HTMLInputElement).value)}
							onkeydown={handlePreetiKeydown}
							placeholder={t('Type or paste Preeti text (e.g. gd:t] -> नमस्ते)...', 'प्रीति पाठ टाइप वा पेस्ट गर्नुहोस् (जस्तै: gd:t] -> नमस्ते)...')}
							autocomplete="off"
							autocapitalize="off"
							spellcheck="false"
							aria-label={t('Preeti text input to convert to Nepali Unicode', 'नेपाली युनिकोडमा बदल्न प्रीति पाठ लेख्नुहोस्')}
						/>
						<button
							type="button"
							class="tool-btn primary"
							disabled={!preetiOutput.trim()}
							onmousedown={(e) => e.preventDefault()}
							onclick={() => commitPreetiOutput(false)}
						>
							{t('Insert Unicode', 'युनिकोड थप्नुहोस्')}
						</button>
						{#if onReplace}
							<button
								type="button"
								class="tool-btn"
								disabled={!preetiOutput.trim()}
								onmousedown={(e) => e.preventDefault()}
								onclick={() => commitPreetiOutput(true)}
							>
								{t('Replace', 'बदल्नुहोस्')}
							</button>
						{/if}
					</div>

					{#if preetiOutput}
						<div class="preview-strip">
							<span class="preview-label">{t('Unicode output:', 'युनिकोड नतिजा:')}</span>
							<span class="preview-deva deva" lang="ne">{preetiOutput}</span>
						</div>
					{:else}
						<p class="tool-hint">
							{t(
								'Instant Preeti to Unicode conversion using Akshar offline converter (e.g. g]kfn → नेपाल). Nothing leaves your browser.',
								'अक्षरको अफलाइन रूपान्तरकबाट तुरुन्तै प्रीतिबाट युनिकोड (जस्तै: g]kfn → नेपाल)। केही पनि ब्राउजरबाहिर जाँदैन।'
							)}
						</p>
					{/if}
				</div>
			{:else}
				<div class="tool-pane stack-sm">
					<div class="direct-bar">
						<select
							class="layout-select"
							bind:value={directLayout}
							aria-label={t('Physical keyboard Nepali layout', 'भौतिक किबोर्ड नेपाली लेआउट')}
						>
							<option value="nepali_bakaman">{t('Bakaman (बकमान)', 'बकमान (Bakaman)')}</option>
							<option value="nepali_bakaman_preeti">{t('Preeti Half-Shift (प्रीति)', 'प्रीति हाफ-शिफ्ट (Preeti)')}</option>
							<option value="nepali_unicode_phonetic">{t('Unicode Phonetic (ध्वन्यात्मक)', 'युनिकोड ध्वन्यात्मक')}</option>
						</select>
						<input
							type="text"
							lang="ne"
							class="tool-input deva"
							bind:this={directInputEl}
							bind:value={directText}
							onkeydown={handleDirectKeydown}
							placeholder={t('Type directly with your keyboard in Nepali Unicode...', 'आफ्नो किबोर्डबाट सिधै नेपाली युनिकोड टाइप गर्नुहोस्...')}
							autocomplete="off"
							spellcheck="false"
							aria-label={t('Direct Nepali Unicode typing box', 'प्रत्यक्ष नेपाली युनिकोड टाइपिङ बाकस')}
						/>
						<button
							type="button"
							class="tool-btn primary"
							disabled={!directText.trim()}
							onmousedown={(e) => e.preventDefault()}
							onclick={() => commitDirectText(false)}
						>
							{t('Insert', 'थप्नुहोस्')}
						</button>
						{#if onReplace}
							<button
								type="button"
								class="tool-btn"
								disabled={!directText.trim()}
								onmousedown={(e) => e.preventDefault()}
								onclick={() => commitDirectText(true)}
							>
								{t('Replace', 'बदल्नुहोस्')}
							</button>
						{/if}
					</div>

					<div class="keypad-groups stack-xs">
						{#each DEVANAGARI_HELPER_GROUPS as group (group.id)}
							<div class="helper-group">
								<span class="helper-group-label">
									{pickText(prefs.locale, group.labelEn, group.labelNe)}
								</span>
								<div class="helper-keys">
									{#each group.chars as item (item.char)}
										<button
											type="button"
											class="helper-key deva"
											title={item.title}
											aria-label={`Insert ${item.title}`}
											onmousedown={(event) => event.preventDefault()}
											onclick={() => onInsert(item.char)}
										>
											{item.char}
										</button>
									{/each}
								</div>
							</div>
						{/each}
					</div>
				</div>
			{/if}
		</div>
	{/if}
</div>

<style>
	.helper-wrap {
		border: 1px solid transparent;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		padding: 0.55rem 0.85rem;
	}

	.helper-header {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
	}

	.helper-toggle {
		display: inline-flex;
		align-items: center;
		gap: 0.5rem;
		min-height: 48px;
		padding: 0.25rem 0.35rem;
		border: 0;
		background: transparent;
		color: var(--ink-primary);
		font-family: inherit;
		font-size: 0.88rem;
		font-weight: 600;
		cursor: pointer;
		text-align: left;
	}

	.helper-icon {
		display: inline-grid;
		place-items: center;
		width: 26px;
		height: 26px;
		border-radius: var(--radius-sm);
		background: var(--primary-container);
		color: var(--on-primary-container);
		font-size: 0.9rem;
		font-weight: 800;
		line-height: 1;
		flex-shrink: 0;
	}

	.helper-caret {
		font-size: 0.7rem;
		color: var(--ink-muted);
	}

	.helper-body {
		margin-top: 0.55rem;
		padding-top: 0.7rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.helper-tabs {
		display: flex;
		flex-wrap: wrap;
		gap: 0.38rem;
	}

	.helper-tab {
		min-height: 40px;
		padding: 0.38rem 0.85rem;
		border-radius: var(--shape-morph-active);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-secondary);
		font-family: inherit;
		font-size: 0.84rem;
		font-weight: 600;
		cursor: pointer;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			color var(--motion-effects-fast);
	}

	.helper-tab.active {
		border-radius: var(--radius-pill);
		background: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	.tool-row,
	.direct-bar {
		display: flex;
		flex-wrap: wrap;
		gap: 0.45rem;
		align-items: center;
	}

	.tool-input {
		flex: 1 1 220px;
		min-width: 0;
	}

	.mono-preeti {
		font-family: var(--font-mono);
	}

	.layout-select {
		width: auto;
		font-size: 0.88rem;
	}

	.tool-btn {
		min-height: 44px;
		padding: 0.45rem 0.95rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--secondary-container);
		color: var(--on-secondary-container);
		font-family: inherit;
		font-size: 0.85rem;
		font-weight: 600;
		cursor: pointer;
		white-space: nowrap;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	.tool-btn:active:not(:disabled) {
		border-radius: var(--shape-morph-active);
	}

	.tool-btn.primary {
		background: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	.tool-btn:disabled {
		opacity: 0.45;
		cursor: not-allowed;
	}

	.preview-strip {
		display: flex;
		flex-wrap: wrap;
		align-items: baseline;
		gap: 0.5rem;
		padding: 0.55rem 0.8rem;
		border-radius: var(--radius-md);
		background: var(--surface-container-lowest);
		border: 1px solid transparent;
	}

	.preview-label {
		font-size: 0.78rem;
		font-weight: 600;
		color: var(--ink-muted);
	}

	.preview-deva {
		font-size: 1.15rem;
		font-weight: 600;
		line-height: 1.5;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.candidate-chips {
		display: flex;
		flex-wrap: wrap;
		gap: 0.38rem;
	}

	.cand-chip {
		min-height: 40px;
		padding: 0.28rem 0.78rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-size: 0.98rem;
		font-weight: 600;
		line-height: 1.35;
		cursor: pointer;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast);
	}

	.tool-hint {
		margin: 0;
		font-size: 0.8rem;
		color: var(--ink-muted);
	}

	.helper-group {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.45rem;
	}

	.helper-group-label {
		font-size: 0.78rem;
		font-weight: 700;
		color: var(--ink-muted);
		min-width: 145px;
	}

	.helper-keys {
		display: flex;
		flex-wrap: wrap;
		gap: 0.32rem;
	}

	.helper-key {
		min-width: 38px;
		height: 38px;
		padding: 0 0.5rem;
		border-radius: var(--radius-sm);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-size: 1rem;
		font-weight: 600;
		line-height: 1;
		cursor: pointer;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.helper-tab:not(.active):hover,
		.cand-chip:hover,
		.helper-key:hover {
			background: var(--secondary-container);
			color: var(--on-secondary-container);
		}
	}

	@media (pointer: coarse), (max-width: 47.99rem) {
		.helper-tab,
		.tool-btn,
		.cand-chip {
			min-height: 48px;
		}
		.helper-key {
			min-width: 44px;
			height: 44px;
		}
	}

	@media (prefers-contrast: more) {
		.helper-wrap,
		.helper-tab,
		.tool-btn,
		.preview-strip,
		.cand-chip,
		.helper-key {
			border-color: var(--border-control);
		}
	}
</style>
