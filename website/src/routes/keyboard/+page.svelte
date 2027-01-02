<script lang="ts">
	import { SITE_COPY, pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import {
		ConnectedButtonGroup,
		FloatingToolbar,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import NativeAksharKeyboard from '$lib/keyboard/NativeAksharKeyboard.svelte';
	import {
		getAllSubtypesOrdered,
		isNepaliLayout,
		type AksharLayoutId
	} from '$lib/keyboard/layoutEngine';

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

	const layoutGroupItems = $derived<ConnectedButtonItem[]>(
		subtypes.map((st) => ({
			id: st.layout,
			label: shortName(st.pickerName, st.badge),
			lang: isNepaliLayout(st.layout as AksharLayoutId) ? 'ne' : 'en'
		}))
	);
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

		<FloatingToolbar
			variant="standard"
			ariaLabel={pickText(prefs.locale, 'Keyboard quick tools', 'किबोर्ड उपकरणहरू')}
		>
			<button
				type="button"
				class="btn btn-ghost btn-sm"
				onclick={() => keyboardRef?.openPanel('patro')}
			>
				{pickText(prefs.locale, 'Patro & Tools', 'पात्रो र उपकरण')}
			</button>
			<button
				type="button"
				class="btn btn-ghost btn-sm"
				onclick={() => keyboardRef?.openPanel('media', 'stickers')}
			>
				{pickText(prefs.locale, 'Stickers', 'स्टिकर')}
			</button>
			<button
				type="button"
				class="btn btn-ghost btn-sm"
				onclick={() => keyboardRef?.openPanel('themes')}
			>
				{pickText(prefs.locale, '14 Themes', '१४ थिम')}
			</button>
			<a href="/download" class="btn btn-primary btn-sm">{s.nav.getAkshar}</a>
		</FloatingToolbar>
	</div>

	<div class="container layout-bar">
		<ConnectedButtonGroup
			items={layoutGroupItems}
			value={layoutId}
			onchange={(next) => keyboardRef?.activateLayout(next as AksharLayoutId)}
			ariaLabel={pickText(prefs.locale, 'Switch Akshar keyboard layout', 'अक्षर किबोर्ड लेआउट छान्नुहोस्')}
			size="sm"
			variant="primary"
			wrap={true}
		/>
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
	<div class="container">
		<div class="notes-group">
			<div class="note-item">
				<h2>{pickText(prefs.locale, 'Same rule engine & dictionary', 'एपकै नियम इन्जिन र शब्दकोश')}</h2>
				<p>
					{pickText(
						prefs.locale,
						'This demo runs Akshar’s compiled Kotlin rule engine and dictionary in a local Web Worker. Nothing you type is sent over the network. The Android app can also re-rank candidates with an on-device neural model.',
						'यो परीक्षणले अक्षरको कम्पाइल गरिएको Kotlin नियम इन्जिन र शब्दकोश स्थानीय वेब वर्करमा चलाउँछ। टाइप गरिएको कुनै पाठ नेटवर्कमा जाँदैन।'
					)}
				</p>
			</div>
			<div class="note-item">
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
	</div>
</section>

<style>
	.kb-workspace-head {
		padding: clamp(1.5rem, 3vw, 2.25rem) 0 1.25rem;
		background: var(--surface-container-low);
		display: flex;
		flex-direction: column;
		gap: 1.05rem;
	}

	.head-row {
		display: flex;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem;
		flex-wrap: wrap;
	}

	.head-copy {
		min-width: 0;
	}

	.head-copy h1 {
		margin-bottom: 0.25rem;
		font-size: var(--type-headline-emphasized);
	}

	.head-copy p {
		margin: 0;
		font-size: 0.96rem;
		max-width: 58ch;
	}

	.layout-bar {
		display: flex;
		align-items: center;
	}

	.fullbleed-stage {
		width: 100%;
		margin: 0;
		padding: 0;
	}

	.kb-notes {
		padding: clamp(2rem, 4vw, 3rem) 0 clamp(2.5rem, 5vw, 3.5rem);
	}

	.notes-group {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(280px, 100%), 1fr));
		gap: 3px;
		border-radius: var(--radius-2xl);
		overflow: hidden;
	}

	.note-item {
		padding: 1.35rem 1.5rem;
		background: var(--surface-container-low);
		border: 1px solid transparent;
	}

	.note-item h2 {
		font-size: 1.06rem;
		font-weight: 700;
		margin-bottom: 0.4rem;
	}

	.note-item p {
		margin: 0;
		font-size: 0.92rem;
		line-height: 1.62;
	}

	@media (prefers-contrast: more) {
		.note-item {
			border-color: var(--border-control);
		}
	}
</style>
