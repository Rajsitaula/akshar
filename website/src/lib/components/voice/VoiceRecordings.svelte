<!--
  The signed-in person's recordings: a plain list with Play and Delete, status in plain words,
  and withdrawal controls kept quietly reachable.
-->
<script lang="ts">
	import { onDestroy, tick, untrack } from 'svelte';
	import {
		ApiError,
		deleteRecording,
		getMyRecordingAudio,
		listMyRecordings,
		withdrawVoice,
		type VoiceLifecycleState,
		type VoiceRecordingMode
	} from '$lib/client/api';
	import {
		plainRecordingStatus,
		recordingWithdrawKinds,
		type RecordingWithdrawKind
	} from '$lib/components/voice/voicePlain';
	import { pickText, type Locale } from '$lib/i18n';

	interface Props {
		locale: Locale;
		/** Raised by the parent after an upload. */
		refreshKey?: number;
		onSignedOut?: () => void;
	}

	let { locale, refreshKey = 0, onSignedOut }: Props = $props();

	interface Recording {
		id: string;
		state: 'awaiting_upload' | 'stored' | 'invalid' | 'withdrawn' | 'purged';
		lifecycleState?: VoiceLifecycleState;
		recordingMode?: VoiceRecordingMode;
		promptText: string;
		expectedTranscript?: string | null;
		contributorTranscript?: string | null;
		finalVerifiedTranscript?: string | null;
		durationMs: number | null;
		createdAt: string;
		reviewStatus: string | null;
		allowTrainingEval: boolean;
		allowPublicDataset: boolean;
		allowAttribution: boolean;
	}

	type Kind = 'delete' | RecordingWithdrawKind;
	/** `id` null means every recording. */
	type Pending = { kind: Kind; id: string | null };

	let items = $state<Recording[]>([]);
	let nextCursor = $state<string | null>(null);
	let load = $state<'loading' | 'ready' | 'failed'>('loading');
	let audio = $state<Record<string, string>>({});
	let pending = $state<Pending | null>(null);
	let busy = $state(false);
	let message = $state('');
	let problem = $state('');
	let heading = $state<HTMLHeadingElement>();
	let cancelButton = $state<HTMLButtonElement>();

	const t = (en: string, ne: string) => pickText(locale, en, ne);

	// Reservations that never became a recording hold no audio and are left out.
	const visible = $derived(
		items
			.filter((r) => r.state !== 'awaiting_upload' && r.state !== 'invalid')
			.map((row) => {
				const text = displayTranscript(row);
				return {
					row,
					text,
					isNepali: /[\u0900-\u097F]/.test(text),
					status: plainRecordingStatus(row),
					extraKinds: recordingWithdrawKinds(row)
				};
			})
	);

	function fail(error: unknown) {
		if (error instanceof ApiError && error.status === 401) return onSignedOut?.();
		problem =
			error instanceof ApiError && error.code === 'network_error'
				? t('You appear to be offline.', 'तपाईं अफलाइन हुनुहुन्छ जस्तो छ।')
				: t('That did not work. Please try again.', 'काम हुन सकेन। फेरि प्रयास गर्नुहोस्।');
	}

	async function fetchPage(cursor?: string) {
		try {
			const page = await listMyRecordings(cursor);
			const rows = page.items as unknown as Recording[];
			items = cursor ? [...items, ...rows] : rows;
			nextCursor = page.nextCursor;
			load = 'ready';
		} catch (error) {
			if (!cursor) load = 'failed';
			fail(error);
		}
	}

	$effect(() => {
		void refreshKey;
		untrack(() => void fetchPage());
	});

	function forget(recordingId: string) {
		if (!audio[recordingId]) return;
		URL.revokeObjectURL(audio[recordingId]);
		delete audio[recordingId];
	}

	async function play(recordingId: string) {
		problem = '';
		try {
			const blob = await getMyRecordingAudio(recordingId);
			forget(recordingId);
			audio[recordingId] = URL.createObjectURL(blob);
		} catch (error) {
			fail(error);
		}
	}

	async function ask(kind: Kind, id: string | null) {
		pending = { kind, id };
		message = '';
		problem = '';
		await tick();
		cancelButton?.focus();
	}

	async function confirm() {
		if (!pending) return;
		const { kind, id } = pending;
		busy = true;
		problem = '';
		try {
			if (kind === 'delete' && id) await deleteRecording(id);
			else await withdrawVoice(kind, id ?? undefined);
			if (kind === 'delete') for (const key of id ? [id] : Object.keys(audio)) forget(key);
			message =
				kind === 'delete'
					? t('Deleted.', 'मेटाइयो।')
					: t('Updated.', 'अद्यावधिक भयो।');
			pending = null;
			await fetchPage();
			await tick();
			heading?.focus();
		} catch (error) {
			fail(error);
		} finally {
			busy = false;
		}
	}

	onDestroy(() => {
		for (const url of Object.values(audio)) URL.revokeObjectURL(url);
	});

	const actionLabels: Record<Kind, [string, string]> = {
		delete: ['Delete', 'मेटाउनुहोस्'],
		withdraw_training: ['Stop using for training', 'तालिमबाट हटाउनुहोस्'],
		withdraw_public: ['Remove from public sharing', 'सार्वजनिक साझाबाट हटाउनुहोस्'],
		withdraw_attribution: ['Remove my name', 'मेरो नाम हटाउनुहोस्']
	};

	const confirmText: Record<Kind, [string, string]> = {
		delete: [
			'Delete this recording? The audio is removed from storage and future releases. Already trained models or earlier public releases cannot be changed.',
			'यो रेकर्डिङ मेटाउने? अडियो भण्डारण र भविष्यका प्रकाशनबाट हट्छ। पहिले तालिम पाइसकेका मोडेल वा प्रकाशित भइसकेका प्रतिलिपि बदलिँदैनन्।'
		],
		withdraw_training: [
			'Stop using this for future training? Models already trained are not changed.',
			'भविष्यको तालिममा प्रयोग रोक्ने? पहिले तालिम पाइसकेका मोडेल बदलिँदैनन्।'
		],
		withdraw_public: [
			'Leave out of future public releases? Copies already released cannot be taken back.',
			'भविष्यको सार्वजनिक प्रकाशनबाट हटाउने? प्रकाशित भइसकेका प्रतिलिपि फिर्ता लिन सकिँदैन।'
		],
		withdraw_attribution: [
			'Remove your name from later releases?',
			'पछिका प्रकाशनबाट तपाईंको नाम हटाउने?'
		]
	};

	function displayTranscript(row: Recording): string {
		return (
			row.finalVerifiedTranscript ||
			row.contributorTranscript ||
			row.expectedTranscript ||
			row.promptText ||
			''
		);
	}

	const date = (iso: string) =>
		new Intl.DateTimeFormat(locale === 'ne' ? 'ne-NP' : 'en-US', { dateStyle: 'medium' }).format(
			new Date(iso)
		);
</script>

{#snippet confirmation(id: string | null)}
	{#if pending && pending.id === id}
		<div class="callout callout-amber confirm">
			<p>{t(...confirmText[pending.kind])}</p>
			<div class="row-wrap">
				<button type="button" class="btn btn-outline" disabled={busy} onclick={confirm}>
					{busy ? t('Working...', 'हुँदैछ...') : t(...actionLabels[pending.kind])}
				</button>
				<button
					bind:this={cancelButton}
					type="button"
					class="btn btn-ghost"
					disabled={busy}
					onclick={() => (pending = null)}
				>
					{t('Cancel', 'रद्द गर्नुहोस्')}
				</button>
			</div>
		</div>
	{/if}
{/snippet}

<section class="recordings stack-sm" aria-labelledby="my-recordings">
	<h2 bind:this={heading} id="my-recordings" tabindex="-1">
		{t('My recordings', 'मेरा रेकर्डिङ')}
	</h2>

	{#if message}
		<p class="message" role="status">{message}</p>
	{/if}
	{#if problem}
		<p class="callout callout-crimson" role="alert">{problem}</p>
	{/if}

	{#if load === 'loading'}
		<p class="muted" role="status">{t('Loading...', 'लोड हुँदैछ...')}</p>
	{:else if load === 'failed'}
		<button
			type="button"
			class="btn btn-outline self-start"
			onclick={() => {
				problem = '';
				void fetchPage();
			}}
		>
			{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
		</button>
	{:else if visible.length === 0 && !nextCursor}
		<p class="muted">{t('No recordings yet.', 'अहिलेसम्म कुनै रेकर्डिङ छैन।')}</p>
	{:else}
		<ul class="list">
			{#each visible as { row, text, isNepali, status, extraKinds } (row.id)}
				<li>
					<p class="prompt-text" lang={isNepali ? 'ne' : 'en'}>{text}</p>
					<p class="meta">
						<span class={['status-word', `tone-${status.tone}`]}>{t(status.en, status.ne)}</span>
						<span class="dot" aria-hidden="true">·</span>
						<span>{date(row.createdAt)}</span>
					</p>

					{#if audio[row.id]}
						<audio controls src={audio[row.id]} aria-label={t('Your recording', 'तपाईंको रेकर्डिङ')}></audio>
					{/if}

					{#if row.state === 'stored'}
						<div class="row-actions">
							{#if !audio[row.id]}
								<button type="button" class="btn btn-outline" onclick={() => play(row.id)}>
									{t('Play', 'सुन्नुहोस्')}
								</button>
							{/if}
							<button type="button" class="btn btn-ghost" onclick={() => ask('delete', row.id)}>
								{t('Delete', 'मेटाउनुहोस्')}
							</button>
							{#if extraKinds.length > 0}
								<details class="row-more">
									<summary>
										<span>{t('More', 'थप')}</span>
										<svg class="mini-chevron" viewBox="0 0 24 24" width="15" height="15" aria-hidden="true">
											<path d="M6.5 9.5 12 15l5.5-5.5" />
										</svg>
									</summary>
									<div class="row-more-items">
										{#each extraKinds as kind (kind)}
											<button type="button" class="btn btn-ghost" onclick={() => ask(kind, row.id)}>
												{t(...actionLabels[kind])}
											</button>
										{/each}
									</div>
								</details>
							{/if}
						</div>
					{/if}

					{@render confirmation(row.id)}
				</li>
			{/each}
		</ul>

		{#if nextCursor}
			<button
				type="button"
				class="btn btn-outline self-start"
				onclick={() => fetchPage(nextCursor ?? undefined)}
			>
				{t('Show more', 'थप देखाउनुहोस्')}
			</button>
		{/if}

		<details class="all-more">
			<summary>
				<span>{t('Manage all recordings', 'सबै रेकर्डिङ व्यवस्थापन')}</span>
				<svg class="mini-chevron" viewBox="0 0 24 24" width="15" height="15" aria-hidden="true">
					<path d="M6.5 9.5 12 15l5.5-5.5" />
				</svg>
			</summary>
			<div class="all-actions stack-sm">
				<div class="row-wrap">
					<button type="button" class="btn btn-ghost" onclick={() => ask('withdraw_training', null)}>
						{t('Stop using all for training', 'सबै तालिमबाट हटाउनुहोस्')}
					</button>
					<button type="button" class="btn btn-ghost" onclick={() => ask('withdraw_public', null)}>
						{t('Remove all from public sharing', 'सबै सार्वजनिक साझाबाट हटाउनुहोस्')}
					</button>
					<button type="button" class="btn btn-ghost" onclick={() => ask('delete', null)}>
						{t('Delete all recordings', 'सबै रेकर्डिङ मेटाउनुहोस्')}
					</button>
				</div>
				{@render confirmation(null)}
			</div>
		</details>
	{/if}
</section>

<style>
	.recordings h2 {
		margin: 0;
		font-size: var(--type-h3);
	}

	.recordings h2:focus {
		outline: none;
	}

	p {
		margin: 0;
	}

	.muted {
		color: var(--ink-muted);
		font-size: var(--type-ui);
	}

	.message {
		font-size: var(--type-ui);
		font-weight: 600;
		color: var(--status-success);
	}

	.list {
		list-style: none;
		margin: 0;
		padding: 0;
		border-top: 1px solid var(--outline-hairline);
	}

	li {
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		padding: 0.9rem 0;
		border-bottom: 1px solid var(--outline-hairline);
	}

	.prompt-text {
		color: var(--ink-primary);
		font-size: 1.04rem;
		line-height: 1.55;
		overflow-wrap: anywhere;
	}

	.meta {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.35rem 0.5rem;
		font-size: var(--type-meta);
		color: var(--ink-muted);
		font-variant-numeric: tabular-nums;
	}

	.status-word {
		font-weight: 600;
	}

	.status-word.tone-neutral {
		color: var(--ink-secondary);
	}

	.status-word.tone-success {
		color: var(--status-success);
	}

	.status-word.tone-danger {
		color: var(--status-danger);
	}

	.dot {
		opacity: 0.5;
	}

	audio {
		width: 100%;
		margin-top: 0.2rem;
	}

	.row-actions {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.35rem 0.5rem;
	}

	.row-actions .btn {
		min-height: 44px;
		padding: 0.45rem 0.95rem;
		white-space: normal;
	}

	.row-more {
		display: inline-block;
	}

	.row-more summary {
		display: inline-flex;
		align-items: center;
		gap: 0.25rem;
		min-height: 44px;
		padding: 0 0.65rem;
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-muted);
		cursor: pointer;
		list-style: none;
	}

	.row-more summary::-webkit-details-marker,
	.all-more summary::-webkit-details-marker {
		display: none;
	}

	.mini-chevron {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.2;
		stroke-linecap: round;
		stroke-linejoin: round;
		transition: transform var(--motion-spatial-fast);
	}

	.row-more[open] > summary .mini-chevron,
	.all-more[open] > summary .mini-chevron {
		transform: rotate(180deg);
	}

	.row-more-items {
		display: flex;
		flex-wrap: wrap;
		gap: 0.35rem;
		padding-top: 0.35rem;
	}

	.all-more {
		padding-top: 0.25rem;
	}

	.all-more summary {
		display: inline-flex;
		align-items: center;
		gap: 0.3rem;
		min-height: 44px;
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-muted);
		cursor: pointer;
		list-style: none;
	}

	.all-actions {
		padding-top: 0.4rem;
	}

	.self-start {
		align-self: flex-start;
	}

	.confirm p {
		margin-bottom: 0.6rem;
	}
</style>
