<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { pickText } from '$lib/i18n';
	import { AKSHAR_LAYOUT_COMPARISON } from '$lib/nepaliUnicodePhonetic';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		showTryLinks?: boolean;
	}

	let { showTryLinks = true }: Props = $props();
	const prefs = usePreferences();
</script>

<div class="stack-md">
	<div class="row-between">
		<div class="stack-xs">
			<span class="badge badge-crimson self-start">
				{pickText(
					prefs.locale,
					'5 Nepali Layouts + English US',
					'५ नेपाली लेआउट + अङ्ग्रेजी US'
				)}
			</span>
			<h2 class="comp-title">
				{pickText(
					prefs.locale,
					'Compare Akshar Keyboard Layouts',
					'अक्षर किबोर्ड लेआउटहरूको तुलना'
				)}
			</h2>
			<p class="muted-copy comp-lead">
				{pickText(
					prefs.locale,
					'Choose the key arrangement that matches your muscle memory - from Traditional Bakaman and Preeti half-shift to smart Romanized transliteration, Direct Unicode Phonetic, and Varnamala Alphabet.',
					'आफ्नो बानीअनुसार मिल्ने किबोर्ड लेआउट छान्नुहोस् - परम्परागत बकमान र प्रीति आधा-अक्षरदेखि स्मार्ट रोमनाइज्ड, प्रत्यक्ष युनिकोड ध्वन्यात्मक र वर्णमालासम्म।'
				)}
			</p>
		</div>

		{#if showTryLinks}
			<div class="row-wrap">
				<a href="/playground" class="btn btn-sm btn-tonal">
					{pickText(prefs.locale, 'Try Romanized', 'रोमनाइज्ड परीक्षण')}
				</a>
				<a href="/playground?tab=phonetic" class="btn btn-sm btn-tonal-primary">
					{pickText(prefs.locale, 'Try Unicode Phonetic', 'युनिकोड ध्वन्यात्मक परीक्षण')}
				</a>
			</div>
		{/if}
	</div>

	<div class="callout callout-forest" role="note">
		<strong>
			{pickText(
				prefs.locale,
				'100% Standard Unicode Devanagari Across All Nepali Layouts:',
				'सबै नेपाली लेआउटमा १००% मानक युनिकोड देवनागरी:'
			)}
		</strong>
		{pickText(
			prefs.locale,
			' All 5 Nepali layouts in Akshar (Bakaman, Preeti / Bakaman, Romanized, Unicode Phonetic, and Alphabet) output identical, standard NFC Unicode Devanagari text. They differ only in key arrangement and input method - never in legacy font encoding.',
			' अक्षरका सबै ५ नेपाली लेआउटहरू (बकमान, प्रीति / बकमान, रोमनाइज्ड, युनिकोड ध्वन्यात्मक र वर्णमाला) ले एउटै मानक NFC युनिकोड देवनागरी पाठ नै निकाल्छन्। यिनीहरू केवल कुञ्जी व्यवस्था र टाइप गर्ने तरिकामा मात्र फरक हुन्छन् - फन्ट संगततामा होइन।'
		)}
	</div>

	<div class="table-wrap">
		<table>
			<thead>
				<tr>
					<th>{pickText(prefs.locale, 'Layout (EN / NE)', 'लेआउट (नेपाली / अङ्ग्रेजी)')}</th>
					<th>{pickText(prefs.locale, 'Sample Keys / Style', 'नमुना कुञ्जी / शैली')}</th>
					<th>{pickText(prefs.locale, 'Input Method', 'टाइप गर्ने तरिका')}</th>
					<th>{pickText(prefs.locale, 'Best For', 'कसका लागि उपयुक्त')}</th>
					<th>{pickText(prefs.locale, 'Output Text', 'नतिजा पाठ')}</th>
				</tr>
			</thead>
			<tbody>
				{#each AKSHAR_LAYOUT_COMPARISON as layout (layout.id)}
					<tr class={layout.highlight ? 'layout-highlight-row' : ''}>
						<td>
							<div class="layout-name-cell">
								<strong>
									{pickText(prefs.locale, layout.nameEn, layout.nameNe)}
								</strong>
								<span class="deva layout-alt-name">
									{pickText(prefs.locale, layout.nameNe, layout.nameEn)}
								</span>
								<div class="row-wrap layout-tags">
									<code class="layout-id">{layout.id}</code>
									<span class={`badge ${layout.highlight ? 'badge-crimson' : ''}`}>
										{pickText(prefs.locale, layout.tagEn, layout.tagNe)}
									</span>
								</div>
							</div>
						</td>
						<td>
							<span class="deva sample-keys">{layout.sampleKeys}</span>
						</td>
						<td>
							{pickText(prefs.locale, layout.inputMethodEn, layout.inputMethodNe)}
						</td>
						<td>
							{pickText(prefs.locale, layout.bestForEn, layout.bestForNe)}
						</td>
						<td>
							<span
								class={`badge output-badge ${layout.outputUnicodeDevanagari ? 'badge-forest' : ''}`}
							>
								{pickText(prefs.locale, layout.outputLabelEn, layout.outputLabelNe)}
							</span>
						</td>
					</tr>
				{/each}
			</tbody>
		</table>
	</div>
</div>

<style>
	.self-start {
		align-self: flex-start;
	}

	.comp-title {
		margin: 0;
	}

	.comp-lead {
		max-width: 70ch;
	}

	.layout-name-cell {
		display: flex;
		flex-direction: column;
		gap: 0.14rem;
		min-width: 195px;
	}

	.layout-alt-name {
		font-size: 0.84rem;
		color: var(--ink-muted);
		line-height: 1.35;
	}

	.layout-tags {
		gap: 0.35rem;
		margin-top: 0.2rem;
	}

	.layout-id {
		font-size: 0.74rem;
		padding: 0.06rem 0.36rem;
	}

	.sample-keys {
		display: inline-block;
		padding: 0.26rem 0.62rem;
		border-radius: var(--radius-sm);
		background: var(--surface-container-lowest);
		border: 1px solid transparent;
		font-size: 0.96rem;
		font-weight: 700;
		line-height: 1.4;
		color: var(--ink-primary);
		white-space: nowrap;
	}

	.output-badge {
		white-space: normal;
	}

	.layout-highlight-row td {
		background: var(--surface-tint);
	}

	@media (prefers-contrast: more) {
		.sample-keys {
			border-color: var(--border-control);
		}
	}
</style>
