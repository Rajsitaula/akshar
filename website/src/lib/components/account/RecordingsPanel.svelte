<script lang="ts">
	import { onDestroy, onMount } from 'svelte';
	import { SvelteMap } from 'svelte/reactivity';
	import { deleteRecording, getMyRecordingAudio, listMyRecordings, withdrawVoice } from '$lib/client/api';
	import { describeError, formatDate, formatNumber, type MyRecording } from '$lib/client/account';
	import { PagedList } from '$lib/client/pagedList.svelte';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import ListFooter from './ListFooter.svelte';
	import Notice from './Notice.svelte';
	import StatusChip from './StatusChip.svelte';

	type Kind = Parameters<typeof withdrawVoice>[0];

	let { onchange }: { onchange: () => void } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	const list = new PagedList<MyRecording>(listMyRecordings);
	const audio = new SvelteMap<string, string>();
	/** recording null means every recording. */
	let asked = $state.raw<{ kind: Kind; recording: MyRecording | null } | null>(null);
	let busy = $state(false);
	let failure = $state.raw<{ id: string | null; error: unknown } | null>(null);
	let notice = $state('');

	onMount(() => void list.reload());
	onDestroy(() => {
		for (const url of audio.values()) URL.revokeObjectURL(url);
	});

	const anyStored = $derived(list.items.some((item) => item.state === 'stored'));
	const states = $derived<Record<MyRecording['state'], string>>({
		stored: t('Stored', 'राखिएको'),
		awaiting_upload: t('Upload not finished', 'अपलोड अपूरो'),
		invalid: t('Not accepted by the audio check', 'ध्वनि जाँचमा अस्वीकृत'),
		purged: t('Deleted', 'मेटाइएको')
	});
	const actions = $derived<Record<Kind, { title: string; button: string; body: string; done: string }>>({
		delete: {
			title: t('Delete the recording?', 'रेकर्ड मेटाउने?'),
			button: t('Delete', 'मेटाउनुहोस्'),
			body: t(
				'The audio file and its key are destroyed and the contribution is withdrawn, with its points. This cannot be undone.',
				'ध्वनि फाइल र त्यसको साँचो नष्ट हुन्छ र योगदान अंकसहित फिर्ता हुन्छ। यो उल्टाउन सकिँदैन।'
			),
			done: t('Deleted.', 'मेटाइयो।')
		},
		withdraw_training: {
			title: t('Stop use for training?', 'तालिममा प्रयोग रोक्ने?'),
			button: t('Withdraw from training', 'तालिमबाट हटाउनुहोस्'),
			body: t(
				'It is left out of every later training and evaluation set. The recording itself stays stored until you delete it.',
				'यो अबका सबै तालिम र मूल्याङ्कन सङ्ग्रहबाट बाहिर राखिन्छ। तपाईंले नमेटाएसम्म रेकर्ड भने रहन्छ।'
			),
			done: t('Withdrawn from training.', 'तालिमबाट हटाइयो।')
		},
		withdraw_public: {
			title: t('Stop public release?', 'सार्वजनिक प्रकाशन रोक्ने?'),
			button: t('Withdraw from public datasets', 'सार्वजनिक सङ्ग्रहबाट हटाउनुहोस्'),
			body: t('It is left out of every later public dataset.', 'यो अबका सबै सार्वजनिक सङ्ग्रहबाट बाहिर राखिन्छ।'),
			done: t('Withdrawn from public datasets.', 'सार्वजनिक सङ्ग्रहबाट हटाइयो।')
		},
		withdraw_attribution: {
			title: t('Remove your name?', 'आफ्नो नाम हटाउने?'),
			button: t('Remove my name', 'मेरो नाम हटाउनुहोस्'),
			body: t('Later releases will not credit you by name.', 'अबका प्रकाशनमा तपाईंको नाम राखिने छैन।'),
			done: t('Your name is removed from later releases.', 'अबका प्रकाशनबाट तपाईंको नाम हटाइयो।')
		}
	});

	async function listen(item: MyRecording) {
		busy = true;
		failure = null;
		try {
			audio.set(item.id, URL.createObjectURL(await getMyRecordingAudio(item.id)));
		} catch (error) {
			failure = { id: item.id, error };
			session.noteFailure(error);
		} finally {
			busy = false;
		}
	}

	async function run() {
		if (!asked) return;
		const { kind, recording } = asked;
		busy = true;
		failure = null;
		notice = '';
		try {
			if (kind === 'delete' && recording) await deleteRecording(recording.id);
			else await withdrawVoice(kind, recording?.id);
			notice = actions[kind].done;
			if (kind === 'delete') {
				for (const id of recording ? [recording.id] : [...audio.keys()]) {
					const url = audio.get(id);
					if (url) URL.revokeObjectURL(url);
					audio.delete(id);
				}
				onchange();
			}
			await list.reload();
		} catch (error) {
			failure = { id: recording?.id ?? null, error };
			session.noteFailure(error);
		} finally {
			busy = false;
			asked = null;
		}
	}

	const seconds = (ms: number) => formatNumber(Math.round(ms / 100) / 10, prefs.locale);
</script>

{#snippet action(kind: Kind, recording: MyRecording | null, label = actions[kind].button)}
	<button type="button" class="btn btn-ghost btn-sm" disabled={busy} onclick={() => (asked = { kind, recording })}>
		{label}
	</button>
{/snippet}

<div class="stack-md">
	<p class="limits">
		{t(
			'Deleting removes your recording from our storage and from future datasets. A model that has already been trained with it cannot be made to forget it, and copies in a public dataset that was already released cannot be recalled.',
			'मेटाउँदा तपाईंको रेकर्ड हाम्रो भण्डार र आगामी सङ्ग्रहबाट हट्छ। त्यसबाट तालिम पाइसकेको मोडेलले भने त्यो बिर्सन सक्दैन, र प्रकाशित भइसकेको सार्वजनिक सङ्ग्रहका प्रति फिर्ता लिन सकिँदैन।'
		)}
	</p>

	<div aria-live="polite">{#if notice}<Notice kind="ok">{notice}</Notice>{/if}</div>
	{#if failure && failure.id === null}<Notice kind="error">{describeError(failure.error, prefs.locale)}</Notice>{/if}

	{#if list.loaded && list.items.length === 0}
		<p>{t('You have no recordings.', 'तपाईंको कुनै रेकर्ड छैन।')}</p>
		<div>
			<a class="btn btn-outline" href="/voice" data-sveltekit-reload>{t('Open the Voice Lab', 'स्वर प्रयोगशाला खोल्नुहोस्')}</a>
		</div>
	{/if}

	<ul>
		{#each list.items as item (item.id)}
			<li>
				<div class="head">
					<span class="badge">{states[item.state]}</span>
					{#if item.reviewStatus && item.state === 'stored'}<StatusChip status={item.reviewStatus} />{/if}
					{#if item.durationMs !== null}<span>{seconds(item.durationMs)} {t('s', 'सेकेन्ड')}</span>{/if}
					<time datetime={item.createdAt}>{formatDate(item.createdAt, prefs.locale)}</time>
				</div>
				{#if item.promptText}<p class="prompt" lang="ne">{item.promptText}</p>{/if}
				{#if item.state === 'stored'}
					<p class="uses">
						{t('Training:', 'तालिम:')}
						{item.allowTrainingEval ? t('allowed', 'अनुमति छ') : t('withdrawn', 'अनुमति छैन')},
						{t('public dataset:', 'सार्वजनिक सङ्ग्रह:')}
						{item.allowPublicDataset ? t('allowed', 'अनुमति छ') : t('not allowed', 'अनुमति छैन')},
						{t('my name:', 'मेरो नाम:')}
						{item.allowAttribution ? t('shown', 'देखाइने') : t('not shown', 'नदेखाइने')}
					</p>
					{#if audio.has(item.id)}
						<!-- svelte-ignore a11y_media_has_caption -->
						<audio controls src={audio.get(item.id)}></audio>
					{/if}
					{#if failure?.id === item.id}
						<Notice kind="error">{describeError(failure.error, prefs.locale)}</Notice>
					{/if}
					<div class="row-wrap">
						{#if !audio.has(item.id)}
							<button type="button" class="btn btn-outline btn-sm" disabled={busy} onclick={() => listen(item)}>
								{t('Listen', 'सुन्नुहोस्')}
							</button>
						{/if}
						{@render action('delete', item)}
						{#if item.allowTrainingEval}{@render action('withdraw_training', item)}{/if}
						{#if item.allowPublicDataset}{@render action('withdraw_public', item)}{/if}
						{#if item.allowAttribution}{@render action('withdraw_attribution', item)}{/if}
					</div>
				{/if}
			</li>
		{/each}
	</ul>
	<ListFooter {list} />

	{#if anyStored}
		<section class="all" aria-labelledby="all-title">
			<h2 id="all-title">{t('For all my recordings', 'मेरा सबै रेकर्डका लागि')}</h2>
			<div class="row-wrap">
				{@render action('withdraw_training', null)}
				{@render action('withdraw_public', null)}
				{@render action('withdraw_attribution', null)}
				{@render action('delete', null, t('Delete all recordings', 'सबै रेकर्ड मेटाउनुहोस्'))}
			</div>
		</section>
	{/if}
</div>

<ConfirmDialog
	bind:open={() => asked !== null, (open) => !open && (asked = null)}
	title={asked ? actions[asked.kind].title : ''}
	confirmLabel={asked ? actions[asked.kind].button : ''}
	{busy}
	onconfirm={run}
>
	{#if asked}
		{#if asked.recording}
			<p lang="ne">{asked.recording.promptText}</p>
		{:else}
			<p>
				<strong>{t('This applies to every recording you have made.', 'यो तपाईंका सबै रेकर्डमा लागू हुन्छ।')}</strong>
			</p>
		{/if}
		<p>{actions[asked.kind].body}</p>
		<p>
			{t(
				'Models already trained and datasets already released are not changed by this.',
				'तालिम पाइसकेका मोडेल र प्रकाशित भइसकेका सङ्ग्रह यसले बदल्दैन।'
			)}
		</p>
	{/if}
</ConfirmDialog>

<style>
	p {
		margin: 0;
		max-width: var(--prose-max);
	}

	ul {
		list-style: none;
		margin: 0;
		padding: 0;
	}

	li {
		display: grid;
		gap: 0.6rem;
		padding: 1.1rem 0;
		border-top: 1px solid var(--border-subtle);
	}

	.head {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.4rem 0.75rem;
	}

	time {
		margin-left: auto;
		color: var(--ink-muted);
		font-size: 0.88rem;
	}

	.prompt {
		color: var(--ink-primary);
		font-size: 1.1rem;
	}

	.uses {
		font-size: 0.9rem;
		color: var(--ink-muted);
	}

	audio {
		width: 100%;
		max-width: 28rem;
	}

	.all {
		border-top: 1px solid var(--border-subtle);
		padding-top: 1.25rem;
	}

	.all h2 {
		font-size: var(--type-h3);
	}
</style>
