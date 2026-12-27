<script lang="ts">
	import { onMount } from 'svelte';
	import { createSnapshot, listSnapshots, snapshotDownloadUrl } from '$lib/client/api';
	import {
		describeError,
		formatDate,
		formatNumber,
		MODE_LABELS,
		MODES,
		say,
		type BuiltSnapshot,
		type Mode,
		type Snapshot
	} from '$lib/client/account';
	import { PagedList } from '$lib/client/pagedList.svelte';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import ListFooter from '$lib/components/account/ListFooter.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import { ExpressiveLoadingIndicator, ExpressiveToggle } from '$lib/components/m3e';

	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const number = (value: number) => formatNumber(value, prefs.locale);

	const list = new PagedList<Snapshot>(listSnapshots);
	let name = $state('');
	let modes = $state<Mode[]>([]);
	let includeLegacy = $state(false);
	let publicRelease = $state(false);
	let busy = $state(false);
	let error = $state.raw<unknown>(null);
	let built = $state.raw<BuiltSnapshot | null>(null);

	onMount(() => void list.reload());

	async function build(event: SubmitEvent) {
		event.preventDefault();
		busy = true;
		error = null;
		built = null;
		try {
			const { snapshot } = await createSnapshot({ name: name.trim(), modes, includeLegacy, publicRelease });
			built = snapshot as unknown as BuiltSnapshot;
			await list.reload();
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
		} finally {
			busy = false;
		}
	}
</script>

<div class="stack-lg">
	<section class="panel-card" aria-labelledby="{uid}-build">
		<h2 id="{uid}-build">{t('Build a snapshot', 'स्न्यापसट बनाउने')}</h2>
		<p>
			{t(
				'A snapshot freezes the accepted entries with a cleared licence and no open report. It never changes afterwards, and building one changes no dictionary, model or app. Paraphrases are not detected across the train, dev and test parts.',
				'स्न्यापसटले इजाजत स्पष्ट भएका र उजुरी नभएका स्वीकृत प्रविष्टि जस्ताको तस्तै राख्छ। त्यसपछि त्यो बदलिँदैन, र यसले कुनै शब्दकोश, मोडेल वा एप बदल्दैन। train, dev र test भागबीच अर्कै शब्दमा लेखिएका उस्तै वाक्य भने पत्ता लाग्दैनन्।'
			)}
		</p>
		<form class="stack-sm" onsubmit={build}>
			<div class="form-field">
				<label for="{uid}-name">{t('Name', 'नाम')}</label>
				<input
					id="{uid}-name"
					type="text"
					required
					pattern="[a-z0-9][a-z0-9\-]{'{'}1,63{'}'}"
					autocomplete="off"
					aria-describedby="{uid}-name-hint"
					bind:value={name}
				/>
				<span class="form-hint" id="{uid}-name-hint">
					{t(
						'Lower-case letters, digits and hyphens. A name used before gets the next version.',
						'साना अङ्ग्रेजी अक्षर, अङ्क र हाइफन। पहिले प्रयोग भएको नामले अर्को संस्करण पाउँछ।'
					)}
				</span>
			</div>
			<fieldset>
				<legend>{t('Task types to include', 'समावेश गर्ने कार्य')}</legend>
				{#each MODES as id (id)}
					<label><input type="checkbox" value={id} bind:group={modes} /> {say(prefs.locale, MODE_LABELS[id])}</label>
				{/each}
			</fieldset>
			<div class="toggles-col">
				<ExpressiveToggle
					variant="switch"
					checked={includeLegacy}
					onchange={(next) => (includeLegacy = next)}
					label={t('Include verified entries of the older Lab', 'पुरानो ल्याबका प्रमाणित प्रविष्टि पनि राख्ने')}
					lang={prefs.locale}
				/>
				<ExpressiveToggle
					variant="switch"
					checked={publicRelease}
					onchange={(next) => (publicRelease = next)}
					label={t(
						'Public release only (voice from speakers who allowed a public dataset)',
						'सार्वजनिक प्रकाशनका लागि मात्र (सार्वजनिक सङ्ग्रहको अनुमति दिनेका स्वर मात्र)'
					)}
					lang={prefs.locale}
				/>
			</div>
			{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}
			<div class="row-wrap">
				<button type="submit" class="btn btn-primary" disabled={busy || modes.length === 0}>
					{#if busy}
						<ExpressiveLoadingIndicator size="sm" label={t('Building snapshot', 'स्न्यापसट बन्दैछ')} />
					{/if}
					<span>{t('Build and seal', 'बनाएर बन्द गर्नुहोस्')}</span>
				</button>
				{#if busy}
					<span class="build-status" role="status">
						{t('Building. This can take up to 2 minutes.', 'बन्दैछ। २ मिनेटसम्म लाग्न सक्छ।')}
					</span>
				{/if}
			</div>
		</form>
		{#if built}
			<div class="built">
				<Notice kind="ok">
					<strong>{built.manifest.name} v{built.manifest.version}</strong>:
					{t(`${built.manifest.itemCount} entries`, `${number(built.manifest.itemCount)} प्रविष्टि`)}
					(train {number(built.manifest.splits.train ?? 0)}, dev {number(built.manifest.splits.dev ?? 0)}, test {number(
						built.manifest.splits.test ?? 0
					)}).
					{t(
						`${built.heldOutExcluded} held-out benchmark entries were left out.`,
						`छुट्टै राखिएका ${number(built.heldOutExcluded)} मापन प्रविष्टि समावेश गरिएनन्।`
					)}
					<span class="hash">{t('Manifest SHA-256', 'म्यानिफेस्ट SHA-256')}: <code>{built.manifestSha256}</code></span>
					<span class="hash">{t('Entries SHA-256', 'प्रविष्टि SHA-256')}: <code>{built.manifest.itemsSha256}</code></span>
				</Notice>
			</div>
		{/if}
	</section>

	<section class="panel-card" aria-labelledby="{uid}-list">
		<h2 id="{uid}-list">{t('Sealed snapshots', 'बन्द गरिएका स्न्यापसट')}</h2>
		<p>
			{t(
				'Cite the name, version and manifest hash in any model or dictionary change. Every download is written to the audit log.',
				'मोडेल वा शब्दकोश बदल्दा नाम, संस्करण र म्यानिफेस्ट ह्यास उल्लेख गर्नुहोस्। प्रत्येक डाउनलोड अभिलेखमा लेखिन्छ।'
			)}
		</p>
		{#if list.loaded && list.items.length === 0}
			<p>{t('No snapshots yet.', 'अझै स्न्यापसट छैन।')}</p>
		{/if}
		<ul>
			{#each list.items as item (item.id)}
				<li>
					<div class="row-wrap">
						<strong>{item.name} v{item.version}</strong>
						{#if item.itemCount !== null}
							<span>{t(`${item.itemCount} entries`, `${number(item.itemCount)} प्रविष्टि`)}</span>
						{/if}
						<time datetime={item.sealedAt ?? item.createdAt}>
							{formatDate(item.sealedAt ?? item.createdAt, prefs.locale, true)}
						</time>
					</div>
					{#if item.manifestSha256}
						<span class="hash">{t('Manifest SHA-256', 'म्यानिफेस्ट SHA-256')}: <code>{item.manifestSha256}</code></span>
					{/if}
					{#if item.status === 'sealed'}
						<div class="row-wrap">
							<a
								class="btn btn-outline btn-sm"
								href={snapshotDownloadUrl(item.id)}
								download="{item.name}-v{item.version}.jsonl"
								data-sveltekit-reload>{t('Download data (JSONL)', 'डेटा डाउनलोड (JSONL)')}</a
							>
							<a
								class="btn btn-ghost btn-sm"
								href={snapshotDownloadUrl(item.id, 'manifest')}
								download="{item.name}-v{item.version}.manifest.json"
								data-sveltekit-reload>{t('Download manifest', 'म्यानिफेस्ट डाउनलोड')}</a
							>
						</div>
					{/if}
				</li>
			{/each}
		</ul>
		<ListFooter {list} />
	</section>
</div>

<style>
	.panel-card {
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		padding: clamp(1.2rem, 2.5vw, 1.65rem);
	}

	h2 {
		margin-bottom: 0.4rem;
		font-size: var(--type-title-emphasized);
	}

	p {
		max-width: var(--prose-max);
		margin-bottom: 0.85rem;
	}

	form {
		max-width: 42rem;
	}

	fieldset {
		margin: 0;
		padding: 0;
		border: 0;
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(14rem, 100%), 1fr));
	}

	legend {
		font-size: 0.9rem;
		font-weight: 600;
	}

	fieldset label {
		display: flex;
		align-items: center;
		gap: 0.5rem;
		min-height: 40px;
	}

	fieldset input {
		width: 1.05rem;
		height: 1.05rem;
		accent-color: var(--accent-primary);
	}

	.toggles-col {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.45rem;
	}

	.build-status {
		font-size: 0.88rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.built {
		margin-top: 1rem;
	}

	.hash {
		display: block;
		font-size: 0.88rem;
		overflow-wrap: anywhere;
	}

	ul {
		list-style: none;
		margin: 0 0 1rem;
		padding: 0;
	}

	li {
		display: grid;
		gap: 0.5rem;
		padding: 0.95rem 0;
		border-top: 1px solid var(--outline-hairline);
	}

	time {
		color: var(--ink-muted);
		font-size: 0.9rem;
	}

	@media (prefers-contrast: more) {
		.panel-card {
			border-color: var(--border-control);
		}
	}
</style>
