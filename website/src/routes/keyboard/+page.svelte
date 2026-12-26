<script lang="ts">
	import { SITE_COPY, pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import FlagBadge from '$lib/keyboard/FlagBadge.svelte';
	import NativeAksharKeyboard from '$lib/keyboard/NativeAksharKeyboard.svelte';
	import { getAllSubtypesOrdered, type AksharLayoutId } from '$lib/keyboard/layoutEngine';

	const prefs = usePreferences();
	const s = $derived(SITE_COPY[prefs.locale]);

	let keyboardRef = $state<NativeAksharKeyboard | null>(null);
	let text = $state('');
	let layoutId = $state<AksharLayoutId>('nepali_romanized');
	let themeOverrideId = $state<string | null>(null);

	const subtypes = getAllSubtypesOrdered();

	function shortName(pickerName: string, badge: string): string {
		const withoutBadge = pickerName.startsWith(badge) ? pickerName.slice(badge.length) : pickerName;
		return withoutBadge.trim().replace(/^नेपाली\s*-\s*/, '').trim();
	}
</script>

<svelte:head>
	<title>{s.keyboardPage.title} | Akshar (अक्षर)</title>
	<meta name="description" content={s.keyboardPage.metaDescription} />
</svelte:head>

<section class="kb-workspace-head">
	<div class="container head-row">
		<div class="head-copy">
			<h1>{s.keyboardPage.title}</h1>
			<p>{s.keyboardPage.lead}</p>
		</div>
		<div class="head-actions">
			<button
				type="button"
				class="btn btn-outline btn-sm"
				onclick={() => keyboardRef?.openPanel('patro')}
			>
				{pickText(prefs.locale, 'Patro & Tools', 'पात्रो र उपकरण')}
			</button>
			<button
				type="button"
				class="btn btn-outline btn-sm"
				onclick={() => keyboardRef?.openPanel('media', 'stickers')}
			>
				{pickText(prefs.locale, 'Stickers', 'स्टिकर')}
			</button>
			<button
				type="button"
				class="btn btn-outline btn-sm"
				onclick={() => keyboardRef?.openPanel('themes')}
			>
				{pickText(prefs.locale, '16 Themes', '१६ थिम')}
			</button>
			<a href="/download" class="btn btn-primary btn-sm">{s.nav.getAkshar}</a>
		</div>
	</div>

	<div class="container layout-bar" role="tablist" aria-label="Switch Akshar keyboard layout">
		{#each subtypes as st (st.layout)}
			<button
				type="button"
				role="tab"
				aria-selected={layoutId === st.layout}
				class="layout-pill"
				class:active={layoutId === st.layout}
				onclick={() => keyboardRef?.activateLayout(st.layout as AksharLayoutId)}
			>
				<FlagBadge layoutId={st.layout} size="sm" />
				<span lang="ne">{shortName(st.pickerName, st.badge)}</span>
			</button>
		{/each}
	</div>
</section>

<div class="fullbleed-stage">
	<NativeAksharKeyboard
		bind:this={keyboardRef}
		bind:value={text}
		bind:layoutId
		bind:themeOverrideId
		expanded={true}
	/>
</div>

<section class="kb-notes">
	<div class="container notes-grid">
		<div>
			<h2>{pickText(prefs.locale, 'Same rule engine & dictionary', 'एपकै नियम इन्जिन र शब्दकोश')}</h2>
			<p>
				{pickText(
					prefs.locale,
					'This demo runs Akshar’s compiled Kotlin rule engine and dictionary in a local Web Worker. Nothing you type is sent over the network. The Android app can also re-rank candidates with an on-device neural model.',
					'यो परीक्षणले अक्षरको कम्पाइल गरिएको Kotlin नियम इन्जिन र शब्दकोश स्थानीय वेब वर्करमा चलाउँछ। टाइप गरिएको कुनै पाठ नेटवर्कमा जाँदैन।'
				)}
			</p>
		</div>
		<div>
			<h2>{pickText(prefs.locale, 'Desktop & mobile tips', 'डेस्कटप र मोबाइल टिप्स')}</h2>
			<p>
				{pickText(
					prefs.locale,
					'Hold any key for 300 ms (or right-click / Alt-click on desktop) for alternate characters and digits. Tap the Smartbar flag to cycle layouts, or hold it to open all six layouts.',
					'वैकल्पिक अक्षर र अङ्कका लागि कुनै पनि कुञ्जी ३०० मिलिसेकेन्ड थिचिराख्नुहोस् (वा डेस्कटपमा राइट-क्लिक गर्नुहोस्)। लेआउट बदल्न स्मार्टबारको झण्डा थिच्नुहोस्।'
				)}
			</p>
		</div>
	</div>
</section>

<style>
	.kb-workspace-head {
		padding: 1.5rem 0 1rem;
		display: flex;
		flex-direction: column;
		gap: 0.9rem;
	}

	.head-row {
		display: flex;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem;
		flex-wrap: wrap;
	}

	.head-copy h1 {
		margin-bottom: 0.2rem;
	}

	.head-copy p {
		margin: 0;
		font-size: 0.96rem;
	}

	.head-actions {
		display: flex;
		flex-wrap: wrap;
		gap: 0.45rem;
	}

	.layout-bar {
		display: flex;
		flex-wrap: wrap;
		gap: 0.45rem;
	}

	.layout-pill {
		display: inline-flex;
		align-items: center;
		gap: 0.45rem;
		padding: 0.36rem 0.72rem;
		border-radius: 999px;
		border: 1px solid var(--border-subtle);
		background: var(--surface-elevated);
		color: var(--ink-primary);
		font-size: 0.82rem;
		font-weight: 600;
		cursor: pointer;
	}

	.layout-pill.active {
		border-color: var(--accent-primary);
		background: var(--accent-primary-soft);
		color: var(--accent-primary-text);
	}

	.fullbleed-stage {
		width: 100%;
		margin: 0;
		padding: 0;
	}

	.kb-notes {
		padding: 2rem 0 2.75rem;
	}

	.notes-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(280px, 100%), 1fr));
		gap: 1.5rem;
	}

	.notes-grid h2 {
		font-size: 1.05rem;
		font-weight: 700;
		margin-bottom: 0.35rem;
	}

	.notes-grid p {
		margin: 0;
		font-size: 0.9rem;
	}
</style>
