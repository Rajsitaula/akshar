<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	/**
	 * Offline Preeti to Nepali converter kept quietly under More on the Playground page.
	 * Runs completely inside the browser using the compiled Akshar engine.
	 */
	import { pickText } from '$lib/i18n';
	import { getCoreToolsClient } from '$lib/keyboard/engineBridge';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		canInsert: boolean;
		onInsert: (text: string) => void;
		onReplace?: (text: string) => void;
	}

	let { canInsert, onInsert, onReplace }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const inputId = $props.id();

	let preetiText = $state('');
	let nepaliOutput = $state('');
	let copied = $state(false);
	let requestSeq = 0;

	async function handleInput(raw: string) {
		preetiText = raw;
		copied = false;
		const seq = ++requestSeq;
		if (!raw) {
			nepaliOutput = '';
			return;
		}
		try {
			const converted = await getCoreToolsClient().preetiToUnicode(raw);
			if (seq !== requestSeq) return;
			nepaliOutput = converted.normalize('NFC');
		} catch {
			if (seq !== requestSeq) return;
			nepaliOutput = '';
		}
	}

	function apply(replace: boolean) {
		const out = nepaliOutput.normalize('NFC').trim();
		if (!out) return;
		if (replace && onReplace) {
			onReplace(out);
		} else {
			onInsert(out);
		}
		preetiText = '';
		nepaliOutput = '';
	}

	async function copyOutput() {
		const out = nepaliOutput.normalize('NFC').trim();
		if (!out) return;
		try {
			await navigator.clipboard.writeText(out);
			copied = true;
		} catch {
			copied = false;
		}
	}

	function handleKeydown(event: KeyboardEvent) {
		if (event.isComposing || event.keyCode === 229) return;
		if (event.key === 'Enter' && canInsert && nepaliOutput.trim()) {
			event.preventDefault();
			apply(false);
		}
	}
</script>

<div class="preeti-tool">
	<div class="form-field">
		<label for={inputId}>{t('Type or paste Preeti', 'प्रीति लेख्नुहोस् वा पेस्ट गर्नुहोस्')}</label>
		<input
			id={inputId}
			type="text"
			lang="en"
			class="preeti-input"
			value={preetiText}
			oninput={(e) => void handleInput((e.currentTarget as HTMLInputElement).value)}
			onkeydown={handleKeydown}
			placeholder={t('e.g. g]kfn → नेपाल', 'जस्तै: g]kfn → नेपाल')}
			autocomplete="off"
			autocapitalize="off"
			spellcheck="false"
		/>
	</div>

	{#if nepaliOutput}
		<div class="preeti-result">
			<p class="preeti-output deva" lang="ne">{nepaliOutput}</p>
			<div class="preeti-actions">
				{#if canInsert}
					<button type="button" class="btn btn-tonal preeti-btn" onclick={() => apply(false)}>
						{t('Add to answer', 'उत्तरमा राख्नुहोस्')}
					</button>
					{#if onReplace}
						<button type="button" class="btn btn-outline preeti-btn" onclick={() => apply(true)}>
							{t('Replace answer', 'उत्तर बदल्नुहोस्')}
						</button>
					{/if}
				{:else}
					<button type="button" class="btn btn-tonal preeti-btn" onclick={() => void copyOutput()}>
						{copied ? t('Copied', 'कपी भयो') : t('Copy Nepali', 'नेपाली कपी गर्नुहोस्')}
					</button>
				{/if}
			</div>
		</div>
	{/if}
</div>

<style>
	.preeti-tool {
		display: flex;
		flex-direction: column;
		gap: 0.65rem;
	}

	.preeti-input {
		min-height: 44px;
		font-family: var(--font-ui);
		font-size: 0.96rem;
	}

	.preeti-result {
		display: flex;
		flex-direction: column;
		gap: 0.55rem;
	}

	.preeti-output {
		margin: 0;
		font-size: 1.2rem;
		font-weight: 600;
		color: var(--ink-primary);
		word-break: break-word;
	}

	.preeti-actions {
		display: flex;
		flex-wrap: wrap;
		gap: 0.5rem;
	}

	.preeti-btn {
		min-height: 44px;
		padding: 0.45rem 1rem;
		font-size: 0.88rem;
	}
</style>
