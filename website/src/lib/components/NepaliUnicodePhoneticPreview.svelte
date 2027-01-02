<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { pickText } from '$lib/i18n';
	import { ConnectedButtonGroup, type ConnectedButtonItem } from '$lib/components/m3e';
	import {
		DEVANAGARI_DANDA,
		DOTTED_CIRCLE,
		LAYOUT_FEEDBACK_ISSUE_URL,
		NEPALI_UNICODE_PHONETIC_ROWS,
		PRACTICE_WORDS,
		appendPhoneticValue,
		backspaceCodePoint,
		composePhoneticKeystrokes,
		inspectUnicodeCodePoints,
		type KeyFace,
		type PhoneticKeySpec,
		type PhoneticLayer,
		type PracticeStep
	} from '$lib/nepaliUnicodePhonetic';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		compact?: boolean;
		showPlaygroundLink?: boolean;
	}

	let { compact = false, showPlaygroundLink = false }: Props = $props();
	const prefs = usePreferences();

	type ShiftMode = 'normal' | 'shift' | 'lock';

	const [row1, row2, row3] = NEPALI_UNICODE_PHONETIC_ROWS;

	let shiftMode = $state<ShiftMode>('normal');
	let physicalShiftHeld = $state(false);
	let activePracticeId = $state<string>(PRACTICE_WORDS[0].id);
	let composedText = $state<string>(PRACTICE_WORDS[0].word);
	let lastTappedSummary = $state<string>('');
	let copied = $state(false);
	let showInspector = $state(true);

	const effectiveLayer = $derived<PhoneticLayer>(
		physicalShiftHeld || shiftMode !== 'normal' ? 'shift' : 'normal'
	);

	const activeLayerTab = $derived<ShiftMode>(
		shiftMode === 'lock' ? 'lock' : physicalShiftHeld || shiftMode === 'shift' ? 'shift' : 'normal'
	);

	const layerGroupItems = $derived<ConnectedButtonItem[]>([
		{ id: 'normal', label: pickText(prefs.locale, 'Normal (30)', 'सामान्य (३०)'), lang: prefs.locale },
		{ id: 'shift', label: pickText(prefs.locale, 'Shift · 1 Tap (30)', 'Shift · १ ट्याप (३०)'), lang: prefs.locale },
		{ id: 'lock', label: pickText(prefs.locale, 'Shift Lock', 'Shift लक'), lang: prefs.locale }
	]);

	const activePractice = $derived(
		PRACTICE_WORDS.find((entry) => entry.id === activePracticeId) ?? PRACTICE_WORDS[0]
	);

	const composedCodePoints = $derived(inspectUnicodeCodePoints(composedText));
	const dottedCircleCount = $derived(
		composedCodePoints.filter((entry) => entry.isDottedCircle).length
	);
	const isNfcCanonical = $derived(composedText === composedText.normalize('NFC'));

	const practiceStatus = $derived.by(() => {
		const typedChars = Array.from(composedText);
		const targetSteps = activePractice.steps;
		let matched = 0;

		while (
			matched < typedChars.length &&
			matched < targetSteps.length &&
			typedChars[matched] === targetSteps[matched].value
		) {
			matched += 1;
		}

		const isExactPrefix = matched === typedChars.length;
		const isComplete = isExactPrefix && matched === targetSteps.length;
		const nextStep: PracticeStep | null =
			isExactPrefix && matched < targetSteps.length ? targetSteps[matched] : null;

		return {
			matched,
			total: targetSteps.length,
			isExactPrefix,
			isComplete,
			nextStep
		};
	});

	const shiftNeedsAttention = $derived(
		Boolean(
			practiceStatus.nextStep && practiceStatus.nextStep.layer !== effectiveLayer
		)
	);

	function getFace(key: PhoneticKeySpec, layer: PhoneticLayer): KeyFace {
		return layer === 'shift' ? key.shift : key.normal;
	}

	function getAltFace(key: PhoneticKeySpec, layer: PhoneticLayer): KeyFace {
		return layer === 'shift' ? key.normal : key.shift;
	}

	function handleKeyTap(key: PhoneticKeySpec) {
		const layer = effectiveLayer;
		const face = getFace(key, layer);
		composedText = appendPhoneticValue(composedText, face.value);
		lastTappedSummary = `${face.label} -> ${face.codePoint} (${pickText(prefs.locale, face.nameEn, face.nameNe)})`;

		// Mobile-like one-shot Shift auto-returns to Normal unless Shift-locked or physical Shift is held
		if (shiftMode === 'shift' && !physicalShiftHeld) {
			shiftMode = 'normal';
		}
	}

	function handleSpecialInsert(value: string, labelEn: string, labelNe: string, codePoint: string) {
		composedText = appendPhoneticValue(composedText, value);
		lastTappedSummary = `${value === ' ' ? 'SPACE' : value} -> ${codePoint} (${pickText(prefs.locale, labelEn, labelNe)})`;
	}

	function handleBackspace() {
		composedText = backspaceCodePoint(composedText);
		lastTappedSummary = pickText(
			prefs.locale,
			'Backspace (removed 1 Unicode code point)',
			'ब्याकस्पेस (१ युनिकोड कोड प्वाइन्ट हटाइयो)'
		);
	}

	function handleClear() {
		composedText = '';
		lastTappedSummary = '';
		if (shiftMode === 'shift') {
			shiftMode = 'normal';
		}
	}

	function cycleShiftKey() {
		if (shiftMode === 'normal') {
			shiftMode = 'shift';
		} else if (shiftMode === 'shift') {
			shiftMode = 'lock';
		} else {
			shiftMode = 'normal';
		}
	}

	function selectPracticeWord(wordId: string, clearForPractice: boolean) {
		activePracticeId = wordId;
		if (clearForPractice) {
			composedText = '';
			shiftMode = 'normal';
			lastTappedSummary = '';
		} else {
			const spec = PRACTICE_WORDS.find((entry) => entry.id === wordId);
			if (spec) {
				composedText = composePhoneticKeystrokes(spec.steps);
				shiftMode = 'normal';
				lastTappedSummary = pickText(
					prefs.locale,
					`Composed "${spec.word}" (${spec.steps.length} keystrokes, 0 U+25CC)`,
					`"${spec.word}" तयार भयो (${spec.steps.length} कुञ्जी, ० U+25CC)`
				);
			}
		}
	}

	function handleStepChipClick(step: PracticeStep) {
		composedText = appendPhoneticValue(composedText, step.value);
		lastTappedSummary = `${step.label} -> ${step.codePoint} (${pickText(prefs.locale, step.nameEn, step.nameNe)})`;
	}

	async function copyComposedText() {
		if (!composedText || typeof navigator === 'undefined' || !navigator.clipboard) return;
		await navigator.clipboard.writeText(composedText);
		copied = true;
		setTimeout(() => (copied = false), 1800);
	}

	function handleWindowKeyDown(event: KeyboardEvent) {
		if (event.key === 'Shift') {
			physicalShiftHeld = true;
		}
	}

	function handleWindowKeyUp(event: KeyboardEvent) {
		if (event.key === 'Shift') {
			physicalShiftHeld = false;
		}
	}

	function handleWindowBlur() {
		physicalShiftHeld = false;
	}
</script>

<svelte:window
	onkeydown={handleWindowKeyDown}
	onkeyup={handleWindowKeyUp}
	onblur={handleWindowBlur}
/>

<div class={`phonetic-preview card stack-md ${compact ? 'is-compact' : ''}`}>
	<div class="preview-header row-wrap">
		<div class="stack-xs">
			<div class="row-wrap">
				<span class="badge badge-crimson">nepali_unicode_phonetic</span>
				<span class="badge">
					{pickText(
						prefs.locale,
						'MPP Mobile 11-11-8 Grid · 60 Keys',
						'MPP मोबाइल ११-११-८ ग्रिड · ६० कुञ्जी'
					)}
				</span>
				<span class="badge badge-forest">
					{pickText(prefs.locale, 'Pure Unicode (0 U+25CC)', 'शुद्ध युनिकोड (० U+25CC)')}
				</span>
			</div>
			<h3 class="preview-title">
				{pickText(
					prefs.locale,
					'Interactive Nepali Unicode Phonetic Layout & Practice',
					'प्रत्यक्ष नेपाली युनिकोड ध्वन्यात्मक लेआउट र अभ्यास'
				)}
			</h3>
			<p class="preview-subtitle">
				{pickText(
					prefs.locale,
					'Tap keys below or hold physical Shift to explore all 30 Normal and 30 Shift keys. Combining marks show ◌ on keycaps only and emit pure Unicode Devanagari.',
					'सबै ३० सामान्य र ३० Shift कुञ्जी परीक्षण गर्न तलका कुञ्जी थिच्नुहोस् वा भौतिक Shift समात्नुहोस्। मात्रा कुञ्जीमा देखिने ◌ केवल संकेतका लागि हो - पाठमा शुद्ध युनिकोड देवनागरी मात्र थपिन्छ।'
				)}
			</p>
		</div>

		{#if showPlaygroundLink}
			<a href="/playground?tab=phonetic" class="btn btn-sm btn-secondary">
				{pickText(prefs.locale, 'Open in Playground ->', 'प्रयोगशालामा खोल्नुहोस् ->')}
			</a>
		{/if}
	</div>

	<!-- Beginner-Friendly Interactive Typing Practice Box -->
	<div class="practice-panel card-subtle stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<div class="stack-xs">
				<span class="section-kicker">
					{pickText(
						prefs.locale,
						'Guided Practice Words (Click a word to practice step-by-step)',
						'अभ्यास शब्दहरू (क्रमशः टाइप अभ्यास गर्न शब्द छान्नुहोस्)'
					)}
				</span>
			</div>
			<div class="row-wrap">
				<button
					type="button"
					class="btn btn-sm btn-ghost"
					onclick={() => selectPracticeWord(activePractice.id, true)}
				>
					{pickText(prefs.locale, 'Practice from scratch', 'सुरुबाट अभ्यास')}
				</button>
				<button
					type="button"
					class="btn btn-sm btn-secondary"
					onclick={() => selectPracticeWord(activePractice.id, false)}
				>
					{pickText(
						prefs.locale,
						`Auto-fill ${activePractice.word}`,
						`${activePractice.word} भर्नुहोस्`
					)}
				</button>
			</div>
		</div>

		<div class="row-wrap practice-word-chips" role="group" aria-label="Sample practice words">
			{#each PRACTICE_WORDS as item (item.id)}
				<button
					type="button"
					class={`word-chip deva ${activePractice.id === item.id ? 'active' : ''}`}
					aria-pressed={activePractice.id === item.id}
					onclick={() => selectPracticeWord(item.id, true)}
				>
					<span>{item.word}</span>
					<span class="word-chip-gloss">
						{pickText(prefs.locale, item.meaningEn, `${item.steps.length} कुञ्जी`)}
					</span>
				</button>
			{/each}
		</div>

		<div class="guide-box stack-xs">
			<div class="row-wrap" style="justify-content: space-between;">
				<div class="row-wrap" style="gap: 0.45rem;">
					<strong class="deva" style="font-size: 1.05rem;">{activePractice.word}</strong>
					<span class="form-hint">=</span>
					<span class="form-hint">
						{pickText(prefs.locale, activePractice.tipEn, activePractice.tipNe)}
					</span>
				</div>
				{#if practiceStatus.isComplete}
					<span class="badge badge-forest">
						{pickText(
							prefs.locale,
							`Completed (${practiceStatus.total}/${practiceStatus.total})`,
							`पूरा भयो (${practiceStatus.total}/${practiceStatus.total})`
						)}
					</span>
				{:else if practiceStatus.isExactPrefix}
					<span class="badge badge-amber">
						{pickText(
							prefs.locale,
							`Step ${practiceStatus.matched + 1} of ${practiceStatus.total}`,
							`चरण ${practiceStatus.matched + 1} / ${practiceStatus.total}`
						)}
					</span>
				{:else}
					<span class="badge">
						{pickText(prefs.locale, 'Free typing mode', 'स्वतन्त्र टाइपिङ')}
					</span>
				{/if}
			</div>

			<div class="step-sequence" aria-label="Step-by-step keystroke guide">
				{#each activePractice.steps as step, idx (`${activePractice.id}-${idx}`)}
					{@const isDone = practiceStatus.isExactPrefix && idx < practiceStatus.matched}
					{@const isNext = practiceStatus.isExactPrefix && idx === practiceStatus.matched}
					{#if idx > 0}
						<span class="step-plus" aria-hidden="true">+</span>
					{/if}
					<button
						type="button"
						class={`step-pill ${isDone ? 'done' : ''} ${isNext ? 'next' : ''}`}
						title={`${step.layer === 'shift' ? 'Shift + ' : ''}${step.nameEn} (${step.codePoint})`}
						onclick={() => handleStepChipClick(step)}
					>
						{#if step.layer === 'shift'}
							<span class="step-shift-tag" aria-label="Shift">⇧</span>
						{/if}
						<span class="deva step-char">{step.label}</span>
					</button>
				{/each}
			</div>
		</div>

		<!-- Live NFC Composed Output -->
		<div class="output-panel stack-xs">
			<div class="row-wrap" style="justify-content: space-between;">
				<div class="row-wrap" style="gap: 0.45rem;">
					<span class="section-kicker">
						{pickText(prefs.locale, 'Live NFC Composed Output', 'प्रत्यक्ष NFC युनिकोड नतिजा')}
					</span>
					<span class={`badge ${isNfcCanonical ? 'badge-forest' : 'badge-amber'}`}>
						{isNfcCanonical ? 'NFC' : 'Non-NFC'}
					</span>
					<span class={`badge ${dottedCircleCount === 0 ? 'badge-forest' : 'badge-crimson'}`}>
						{dottedCircleCount} {DOTTED_CIRCLE} (U+25CC)
					</span>
				</div>
				<div class="row-wrap">
					<button
						type="button"
						class="btn btn-sm btn-secondary"
						disabled={!composedText}
						onclick={copyComposedText}
					>
						{copied
							? pickText(prefs.locale, 'Copied', 'कपी भयो')
							: pickText(prefs.locale, 'Copy Nepali', 'नेपाली कपी')}
					</button>
					<button
						type="button"
						class="btn btn-sm btn-ghost"
						disabled={!composedText}
						onclick={handleClear}
					>
						{pickText(prefs.locale, 'Clear', 'मेटाउनुहोस्')}
					</button>
				</div>
			</div>

			<div class="live-output-box deva" aria-live="polite" data-testid="phonetic-live-output">
				{#if composedText}
					{composedText}
				{:else}
					<span class="output-placeholder">
						{pickText(
							prefs.locale,
							`Tap the highlighted key below to type "${activePractice.word}", or type freely...`,
							`"${activePractice.word}" टाइप गर्न तल हाइलाइट गरिएको कुञ्जी थिच्नुहोस् वा स्वतन्त्र रूपमा टाइप गर्नुहोस्...`
						)}
					</span>
				{/if}
			</div>

			{#if lastTappedSummary}
				<div class="form-hint" style="font-family: var(--font-mono); font-size: 0.78rem;">
					{pickText(prefs.locale, 'Last key:', 'अन्तिम कुञ्जी:')} {lastTappedSummary}
				</div>
			{/if}
		</div>

		<!-- Unicode Code-Point Inspector -->
		<div class="inspector-panel stack-xs">
			<div class="row-wrap" style="justify-content: space-between;">
				<button
					type="button"
					class="inspector-toggle"
					aria-expanded={showInspector}
					onclick={() => (showInspector = !showInspector)}
				>
					<span>
						{pickText(
							prefs.locale,
							`Unicode Code-Point Inspector (${composedCodePoints.length})`,
							`युनिकोड कोड-प्वाइन्ट निरीक्षक (${composedCodePoints.length})`
						)}
					</span>
					<span class="form-hint">{showInspector ? '▲' : '▼'}</span>
				</button>
				<span class="form-hint">
					{pickText(
						prefs.locale,
						'Combining marks render with ◌ in badges only; output contains pure Devanagari scalars.',
						'मात्रा चिह्न ब्याजमा मात्र ◌ सहित देखिन्छ; नतिजामा शुद्ध देवनागरी कोड प्वाइन्ट मात्र हुन्छ।'
					)}
				</span>
			</div>

			{#if showInspector}
				{#if composedCodePoints.length > 0}
					<div class="cp-grid" aria-label="Emitted Unicode code points">
						{#each composedCodePoints as entry (`${entry.index}-${entry.hex}`)}
							<div
								class={`cp-pill ${entry.isCombining ? 'combining' : ''} ${entry.isDottedCircle ? 'warn' : ''}`}
							>
								<span class="deva cp-glyph">{entry.displayLabel}</span>
								<span class="cp-hex">{entry.hex}</span>
							</div>
						{/each}
					</div>
				{:else}
					<div class="form-hint">
						{pickText(
							prefs.locale,
							'No code points yet. Tap any key on the keyboard below to inspect its exact Unicode scalar.',
							'अहिलेसम्म कुनै कोड प्वाइन्ट छैन। युनिकोड हेर्न तलको कुनै पनि कुञ्जी थिच्नुहोस्।'
						)}
					</div>
				{/if}
			{/if}
		</div>
	</div>

	<!-- Layer Toggle Bar -->
	<div class="layer-bar row-wrap">
		<ConnectedButtonGroup
			items={layerGroupItems}
			value={activeLayerTab}
			onchange={(next) => (shiftMode = next as ShiftMode)}
			ariaLabel="Keyboard layer mode"
			size="sm"
			variant="primary"
			wrap={true}
		/>

		<span class="form-hint">
			{physicalShiftHeld
				? pickText(prefs.locale, 'Physical Shift held - Shift layer active', 'भौतिक Shift थिचिएको छ - Shift तह सक्रिय')
				: pickText(
						prefs.locale,
						'Tip: Hold physical Shift or tap ⇧ to switch layers',
						'सुझाव: तह बदल्न भौतिक Shift समात्नुहोस् वा ⇧ थिच्नुहोस्'
					)}
		</span>
	</div>

	<!-- Visual 11-11-8 Keyboard -->
	<div
		class="keyboard-shell"
		role="group"
		aria-label={pickText(
			prefs.locale,
			'Direct Nepali Unicode Phonetic virtual keyboard',
			'प्रत्यक्ष नेपाली युनिकोड ध्वन्यात्मक भर्चुअल किबोर्ड'
		)}
	>
		<!-- Row 1: 11 keys with subtle 1..0 hints on keys 1..10 -->
		<div class="kb-row kb-row-11">
			{#each row1 as key (key.id)}
				{@const face = getFace(key, effectiveLayer)}
				{@const alt = getAltFace(key, effectiveLayer)}
				{@const isTargetKey =
					practiceStatus.nextStep?.keyId === key.id &&
					practiceStatus.nextStep?.layer === effectiveLayer}
				{@const isOtherLayerTarget =
					practiceStatus.nextStep?.keyId === key.id &&
					practiceStatus.nextStep?.layer !== effectiveLayer}
				<button
					type="button"
					class={`kb-key ${face.isCombining ? 'is-combining' : ''} ${isTargetKey ? 'is-guided' : ''} ${isOtherLayerTarget ? 'is-guided-alt' : ''}`}
					title={`${face.nameEn} (${face.codePoint}) | ${effectiveLayer === 'normal' ? 'Shift' : 'Normal'}: ${alt.label} (${alt.codePoint})`}
					aria-label={`${face.nameEn} ${face.codePoint}`}
					onclick={() => handleKeyTap(key)}
				>
					{#if key.digitHint}
						<span class="kb-digit-hint" aria-hidden="true">{key.digitHint}</span>
					{/if}
					<span class="kb-main deva">{face.label}</span>
					<span class="kb-alt deva" aria-hidden="true">{alt.label}</span>
				</button>
			{/each}
		</div>

		<!-- Row 2: 11 keys -->
		<div class="kb-row kb-row-11">
			{#each row2 as key (key.id)}
				{@const face = getFace(key, effectiveLayer)}
				{@const alt = getAltFace(key, effectiveLayer)}
				{@const isTargetKey =
					practiceStatus.nextStep?.keyId === key.id &&
					practiceStatus.nextStep?.layer === effectiveLayer}
				{@const isOtherLayerTarget =
					practiceStatus.nextStep?.keyId === key.id &&
					practiceStatus.nextStep?.layer !== effectiveLayer}
				<button
					type="button"
					class={`kb-key ${face.isCombining ? 'is-combining' : ''} ${isTargetKey ? 'is-guided' : ''} ${isOtherLayerTarget ? 'is-guided-alt' : ''}`}
					title={`${face.nameEn} (${face.codePoint}) | ${effectiveLayer === 'normal' ? 'Shift' : 'Normal'}: ${alt.label} (${alt.codePoint})`}
					aria-label={`${face.nameEn} ${face.codePoint}`}
					onclick={() => handleKeyTap(key)}
				>
					<span class="kb-main deva">{face.label}</span>
					<span class="kb-alt deva" aria-hidden="true">{alt.label}</span>
				</button>
			{/each}
		</div>

		<!-- Row 3: Shift toggle + 8 keys + Backspace -->
		<div class="kb-row kb-row-3">
			<button
				type="button"
				class={`kb-key kb-action-key kb-shift-key ${effectiveLayer === 'shift' ? 'shift-on' : ''} ${shiftMode === 'lock' ? 'shift-locked' : ''} ${shiftNeedsAttention ? 'is-guided' : ''}`}
				aria-pressed={effectiveLayer === 'shift'}
				aria-label={pickText(
					prefs.locale,
					'Toggle Shift layer (Normal / 1-tap Shift / Shift Lock)',
					'Shift तह बदल्नुहोस् (सामान्य / १-ट्याप Shift / Shift लक)'
				)}
				title={pickText(
					prefs.locale,
					'Tap to cycle: Normal -> Shift (1 tap) -> Shift Lock',
					'क्रम बदल्न थिच्नुहोस्: सामान्य -> Shift (१ ट्याप) -> Shift लक'
				)}
				onclick={cycleShiftKey}
			>
				<span class="kb-action-symbol">{shiftMode === 'lock' ? '⇪' : '⇧'}</span>
				<span class="kb-action-label">
					{shiftMode === 'lock'
						? pickText(prefs.locale, 'Lock', 'लक')
						: shiftMode === 'shift'
							? pickText(prefs.locale, '1 tap', '१ ट्याप')
							: 'Shift'}
				</span>
			</button>

			{#each row3 as key (key.id)}
				{@const face = getFace(key, effectiveLayer)}
				{@const alt = getAltFace(key, effectiveLayer)}
				{@const isTargetKey =
					practiceStatus.nextStep?.keyId === key.id &&
					practiceStatus.nextStep?.layer === effectiveLayer}
				{@const isOtherLayerTarget =
					practiceStatus.nextStep?.keyId === key.id &&
					practiceStatus.nextStep?.layer !== effectiveLayer}
				<button
					type="button"
					class={`kb-key ${face.isCombining ? 'is-combining' : ''} ${isTargetKey ? 'is-guided' : ''} ${isOtherLayerTarget ? 'is-guided-alt' : ''}`}
					title={`${face.nameEn} (${face.codePoint}) | ${effectiveLayer === 'normal' ? 'Shift' : 'Normal'}: ${alt.label} (${alt.codePoint})`}
					aria-label={`${face.nameEn} ${face.codePoint}`}
					onclick={() => handleKeyTap(key)}
				>
					<span class="kb-main deva">{face.label}</span>
					<span class="kb-alt deva" aria-hidden="true">{alt.label}</span>
				</button>
			{/each}

			<button
				type="button"
				class="kb-key kb-action-key kb-backspace-key"
				aria-label={pickText(prefs.locale, 'Backspace (delete 1 code point)', 'ब्याकस्पेस')}
				title={pickText(
					prefs.locale,
					'Backspace - removes 1 Devanagari code point cleanly',
					'ब्याकस्पेस - १ देवनागरी कोड प्वाइन्ट सफासँग मेटाउँछ'
				)}
				onclick={handleBackspace}
			>
				<span class="kb-action-symbol">⌫</span>
				<span class="kb-action-label">{pickText(prefs.locale, 'Del', 'मेट')}</span>
			</button>
		</div>

		<!-- Bottom Row: Space, Danda (।), Clear -->
		<div class="kb-row kb-row-bottom">
			<button
				type="button"
				class="kb-key kb-action-key kb-danda-key"
				title="Danda / Purna Biram (U+0964)"
				aria-label="Insert Devanagari Danda U+0964"
				onclick={() =>
					handleSpecialInsert(
						DEVANAGARI_DANDA,
						'Danda / Purna Biram',
						'पूर्णविराम (।)',
						'U+0964'
					)}
			>
				<span class="kb-main deva">{DEVANAGARI_DANDA}</span>
				<span class="kb-action-label">{pickText(prefs.locale, 'Danda', 'विराम')}</span>
			</button>

			<button
				type="button"
				class="kb-key kb-space-key"
				aria-label="Space"
				onclick={() => handleSpecialInsert(' ', 'Space', 'स्पेस', 'U+0020')}
			>
				<span class="deva">
					{pickText(
						prefs.locale,
						'Space · नेपाली (Unicode Phonetic)',
						'स्पेस · नेपाली (युनिकोड ध्वन्यात्मक)'
					)}
				</span>
			</button>

			<button
				type="button"
				class="kb-key kb-action-key kb-clear-key"
				aria-label={pickText(prefs.locale, 'Clear output', 'नतिजा मेटाउनुहोस्')}
				onclick={handleClear}
			>
				<span class="kb-action-label" style="font-size: 0.84rem; font-weight: 700;">
					{pickText(prefs.locale, 'Clear', 'सफा')}
				</span>
			</button>
		</div>
	</div>

	<!-- Layout Feedback & Community Reporting Bar -->
	<div class="feedback-bar row-wrap">
		<span class="form-hint">
			{pickText(
				prefs.locale,
				'Spotted a key mapping issue or want to suggest a Unicode Phonetic improvement?',
				'कुनै कुञ्जी म्यापिङमा त्रुटि भेटियो वा युनिकोड ध्वन्यात्मक लेआउटमा सुझाव दिन चाहनुहुन्छ?'
			)}
		</span>
		<div class="row-wrap">
			<a
				href={LAYOUT_FEEDBACK_ISSUE_URL}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-secondary"
			>
				{pickText(
					prefs.locale,
					'Report Key Mapping / Suggest Feedback (GitHub) ->',
					'कुञ्जी त्रुटि वा सुझाव पठाउनुहोस् (GitHub) ->'
				)}
			</a>
			<a href="/lab" class="btn btn-sm btn-ghost">
				{pickText(prefs.locale, 'Contribute in Akshar Lab ->', 'अक्षर ल्याबमा योगदान ->')}
			</a>
		</div>
	</div>
</div>

<style>
	.phonetic-preview {
		padding: clamp(1.1rem, 2.5vw, 1.65rem);
	}

	.phonetic-preview.is-compact {
		padding: 1.25rem;
	}

	.preview-header {
		justify-content: space-between;
		align-items: flex-start;
		gap: 0.85rem;
	}

	.preview-title {
		margin: 0.15rem 0 0;
		font-size: var(--type-title-emphasized);
	}

	.preview-subtitle {
		margin: 0;
		font-size: 0.94rem;
		max-width: 72ch;
	}

	.section-kicker {
		font-size: 0.82rem;
		font-weight: 700;
		color: var(--ink-secondary);
	}

	.practice-panel {
		padding: clamp(1rem, 2.2vw, 1.25rem);
		background: var(--surface-container-lowest);
	}

	.practice-word-chips {
		gap: 0.45rem;
	}

	.word-chip {
		display: inline-flex;
		align-items: baseline;
		gap: 0.4rem;
		min-height: 40px;
		padding: 0.35rem 0.85rem;
		border-radius: var(--shape-morph-active);
		border: 1px solid transparent;
		background: var(--surface-container);
		color: var(--ink-primary);
		font-size: 1rem;
		font-weight: 700;
		line-height: 1.3;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.word-chip:hover:not(.active) {
			background: var(--surface-container-high);
		}
	}

	.word-chip:active {
		border-radius: var(--radius-sm);
	}

	.word-chip.active {
		border-radius: var(--radius-pill);
		background: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	.word-chip-gloss {
		font-family: var(--font-ui);
		font-size: 0.74rem;
		font-weight: 600;
		opacity: 0.85;
	}

	.guide-box {
		padding: 0.85rem 1rem;
		border-radius: var(--radius-lg);
		background: var(--surface-container-low);
		border: 1px solid transparent;
	}

	.step-sequence {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.35rem;
		padding-top: 0.2rem;
	}

	.step-plus {
		font-size: 0.82rem;
		font-weight: 700;
		color: var(--ink-muted);
	}

	.step-pill {
		display: inline-flex;
		align-items: center;
		gap: 0.22rem;
		min-height: 36px;
		padding: 0.22rem 0.6rem;
		border-radius: var(--radius-sm);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-family: inherit;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.step-pill:hover {
			background: var(--surface-container-high);
		}
	}

	.step-pill.done {
		background: var(--status-success-bg);
		color: var(--status-success);
	}

	.step-pill.next {
		border-radius: var(--radius-pill);
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.step-shift-tag {
		font-size: 0.72rem;
		font-weight: 800;
		padding: 0.05rem 0.28rem;
		border-radius: var(--radius-xs);
		background: var(--tertiary-container);
		color: var(--on-tertiary-container);
		line-height: 1.1;
	}

	.step-char {
		font-size: 1.02rem;
		font-weight: 700;
		line-height: 1.2;
	}

	.live-output-box {
		min-height: 76px;
		padding: 0.9rem 1.05rem;
		border-radius: var(--radius-lg);
		border: 1px solid transparent;
		background: var(--surface-container-low);
		font-size: 1.7rem;
		font-weight: 700;
		color: var(--ink-primary);
		white-space: pre-wrap;
		word-break: break-word;
	}

	.output-placeholder {
		font-family: var(--font-ui);
		font-size: 0.94rem;
		font-weight: 500;
		color: var(--ink-muted);
	}

	.inspector-panel {
		padding-top: 0.45rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.inspector-toggle {
		display: inline-flex;
		align-items: center;
		gap: 0.4rem;
		min-height: 44px;
		padding: 0.15rem 0;
		border: 0;
		background: transparent;
		color: var(--ink-primary);
		font-family: inherit;
		font-size: 0.86rem;
		font-weight: 700;
		cursor: pointer;
	}

	.cp-grid {
		display: flex;
		flex-wrap: wrap;
		gap: 0.38rem;
	}

	.cp-pill {
		display: inline-flex;
		align-items: center;
		gap: 0.35rem;
		padding: 0.24rem 0.58rem;
		border-radius: var(--radius-sm);
		border: 1px solid transparent;
		background: var(--surface-container-low);
		font-size: 0.82rem;
	}

	.cp-pill.combining {
		background: var(--tertiary-container);
		color: var(--on-tertiary-container);
	}

	.cp-pill.warn {
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.cp-glyph {
		font-size: 1.02rem;
		font-weight: 700;
		line-height: 1.1;
		color: inherit;
	}

	.cp-hex {
		font-family: var(--font-mono);
		font-size: 0.74rem;
		font-weight: 600;
		color: var(--ink-muted);
	}

	.cp-pill.combining .cp-hex {
		color: var(--on-tertiary-container);
		opacity: 0.85;
	}

	.cp-pill.warn .cp-hex {
		color: var(--on-primary-container);
		opacity: 0.85;
	}

	.layer-bar {
		justify-content: space-between;
		align-items: center;
		gap: 0.65rem;
	}

	/* Virtual Keyboard Grid (M3E tonal surface) */
	.keyboard-shell {
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		padding: 0.75rem;
		border-radius: var(--radius-xl);
		border: 1px solid transparent;
		background: var(--surface-container);
		user-select: none;
	}

	.kb-row {
		display: grid;
		gap: 0.38rem;
	}

	.kb-row-11 {
		grid-template-columns: repeat(11, minmax(0, 1fr));
	}

	.kb-row-3 {
		grid-template-columns: 1.45fr repeat(8, minmax(0, 1fr)) 1.45fr;
	}

	.kb-row-bottom {
		grid-template-columns: 1.6fr 5.8fr 1.6fr;
	}

	.kb-key {
		position: relative;
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		min-width: 0;
		min-height: 54px;
		padding: 0.3rem 0.15rem;
		border-radius: var(--radius-md);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-family: inherit;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.kb-key:hover {
			background: var(--surface-container-high);
		}
	}

	.kb-key:active {
		border-radius: var(--radius-sm);
	}

	.kb-key.is-combining {
		background: var(--surface-container-low);
	}

	.kb-key.is-guided {
		background: var(--primary-container);
		color: var(--on-primary-container);
		box-shadow: inset 0 0 0 2px var(--accent-primary);
	}

	.kb-key.is-guided-alt {
		background: var(--tertiary-container);
		color: var(--on-tertiary-container);
	}

	.kb-digit-hint {
		position: absolute;
		top: 3px;
		right: 5px;
		font-family: var(--font-mono);
		font-size: 0.64rem;
		font-weight: 700;
		color: var(--ink-muted);
		opacity: 0.78;
		line-height: 1;
	}

	.kb-main {
		font-size: clamp(1rem, 2.2vw, 1.32rem);
		font-weight: 700;
		line-height: 1.15;
		color: inherit;
	}

	.kb-alt {
		position: absolute;
		bottom: 3px;
		right: 5px;
		font-size: 0.68rem;
		font-weight: 600;
		line-height: 1;
		color: var(--ink-muted);
		opacity: 0.72;
	}

	.kb-action-key {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
		gap: 0.1rem;
	}

	.kb-action-symbol {
		font-size: 1.05rem;
		font-weight: 800;
		line-height: 1;
	}

	.kb-action-label {
		font-size: 0.68rem;
		font-weight: 700;
		color: inherit;
		opacity: 0.85;
		line-height: 1;
	}

	.kb-shift-key.shift-on {
		background: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	.kb-shift-key.shift-locked {
		outline: 2px solid var(--accent-gold);
		outline-offset: 1px;
	}

	.kb-space-key {
		min-height: 48px;
		font-size: 0.88rem;
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.kb-danda-key,
	.kb-clear-key {
		min-height: 48px;
	}

	.feedback-bar {
		justify-content: space-between;
		align-items: center;
		padding-top: 0.75rem;
		border-top: 1px solid var(--outline-hairline);
		gap: 0.65rem;
	}

	@media (pointer: coarse), (max-width: 47.99rem) {
		.word-chip,
		.step-pill,
		.inspector-toggle {
			min-height: 48px;
		}
	}

	@media (max-width: 640px) {
		.phonetic-preview {
			padding: 0.95rem;
		}

		.keyboard-shell {
			padding: 0.45rem;
			gap: 0.3rem;
		}

		.kb-row {
			gap: 0.22rem;
		}

		.kb-key {
			min-height: 48px;
			padding: 0.2rem 0.05rem;
			border-radius: var(--radius-sm);
		}

		.kb-main {
			font-size: clamp(0.88rem, 3.6vw, 1.1rem);
		}

		.kb-digit-hint {
			top: 2px;
			right: 3px;
			font-size: 0.56rem;
		}

		.kb-alt {
			display: none;
		}

		.kb-action-label {
			font-size: 0.6rem;
		}
	}

	@media (prefers-contrast: more) {
		.word-chip,
		.guide-box,
		.step-pill,
		.live-output-box,
		.cp-pill,
		.keyboard-shell,
		.kb-key {
			border-color: var(--border-control);
		}
	}
</style>
