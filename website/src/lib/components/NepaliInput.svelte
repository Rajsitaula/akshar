<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	/**
	 * One box for Nepali. People type Nepali letters, or English letters and tap the word they meant.
	 * The conversion runs in the browser: nothing typed here is sent anywhere.
	 */
	import { onDestroy, tick } from 'svelte';
	import { pickText } from '$lib/i18n';
	import { KeyboardEngineBridge } from '$lib/keyboard/engineBridge';
	import { replaceLatinWord, trailingLatinWord } from '$lib/nepaliInput';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		id: string;
		label: string;
		value: string;
		placeholder?: string;
		maxlength?: number;
		required?: boolean;
		disabled?: boolean;
		/** Number of lines. More than one gives a larger box for a sentence. */
		rows?: number;
		/** Off for a second box right under one that already shows the hint. */
		hint?: boolean;
		oninput?: () => void;
		/** Enter in a one-line box, when no English letters are waiting to be converted. */
		onenter?: () => void;
	}

	let {
		id,
		label,
		value = $bindable(),
		placeholder = '',
		maxlength = 80,
		required = false,
		disabled = false,
		rows = 1,
		hint = true,
		oninput,
		onenter
	}: Props = $props();

	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let element = $state<HTMLInputElement | HTMLTextAreaElement | null>(null);
	let choices = $state<string[]>([]);
	let bridge: KeyboardEngineBridge | null = null;
	let request = 0;

	onDestroy(() => bridge?.dispose());

	export function focus() {
		element?.focus();
	}

	async function suggest() {
		const turn = ++request;
		const word = trailingLatinWord(value);
		if (!word) {
			choices = [];
			return;
		}
		if (!bridge) {
			bridge = new KeyboardEngineBridge();
			bridge.scheduleFullDictionary();
		}
		const found = await bridge.transliterateWord(word, { maxCandidates: 5 }).catch(() => null);
		if (turn !== request) return;
		choices = [...new Set((found ?? []).map((c) => c.text.normalize('NFC')))].filter((text) => /[\u0900-\u097F]/.test(text));
	}

	function changed() {
		oninput?.();
		void suggest();
	}

	async function choose(text: string) {
		value = replaceLatinWord(value, text);
		choices = [];
		request += 1;
		oninput?.();
		await tick();
		element?.focus();
		element?.setSelectionRange(value.length, value.length);
	}

	function keydown(event: KeyboardEvent) {
		if (event.key !== 'Enter' || event.isComposing || event.keyCode === 229) return;
		if (choices.length > 0) {
			event.preventDefault();
			void choose(choices[0]);
		} else if (rows === 1 && onenter) {
			event.preventDefault();
			onenter();
		}
	}
</script>

<div class="form-field">
	<label for={id}>{label}</label>
	{#if rows > 1}
		<textarea
			{id}
			{rows}
			{placeholder}
			{maxlength}
			{required}
			{disabled}
			class="deva big"
			spellcheck="false"
			aria-describedby={`${id}-hint`}
			bind:this={element}
			bind:value
			oninput={changed}
			onkeydown={keydown}
		></textarea>
	{:else}
		<input
			{id}
			{placeholder}
			{maxlength}
			{required}
			{disabled}
			type="text"
			class="deva big"
			autocomplete="off"
			autocapitalize="off"
			spellcheck="false"
			aria-describedby={`${id}-hint`}
			bind:this={element}
			bind:value
			oninput={changed}
			onkeydown={keydown}
		/>
	{/if}
	<div class="choices" aria-live="polite">
		{#each choices as choice, index (choice)}
			<button
				type="button"
				class="choice deva"
				class:first={index === 0}
				lang="ne"
				onmousedown={(e) => e.preventDefault()}
				onclick={() => void choose(choice)}>{choice}</button
			>
		{:else}
			<span id={`${id}-hint`} class="form-hint" hidden={!hint}>
				{t('You can type in English letters too: ghar → घर', 'अङ्ग्रेजी अक्षरमा पनि लेख्न मिल्छ: ghar → घर')}
			</span>
		{/each}
	</div>
</div>

<style>
	.big {
		font-size: 1.25rem;
		line-height: 1.6;
	}

	.choices {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.45rem;
		min-height: 2.75rem;
	}

	.choice {
		min-height: 2.75rem;
		padding: 0.3rem 1rem;
		border: 0;
		border-radius: var(--radius-pill);
		background: var(--surface-container-high);
		color: var(--ink-primary);
		font-size: 1.1rem;
		cursor: pointer;
	}

	.choice.first {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
		font-weight: 600;
	}
</style>
