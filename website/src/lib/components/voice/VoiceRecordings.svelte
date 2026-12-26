<!--
  The signed-in person's recordings: listen, delete, withdraw consent. These work whether or not
  collection is open.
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
	import { pickText, type Locale } from '$lib/i18n';
	import { formatNumber } from '$lib/voice/format';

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

	type Kind = 'delete' | 'withdraw_training' | 'withdraw_public' | 'withdraw_attribution';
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
	const visible = $derived(items.filter((r) => r.state !== 'awaiting_upload' && r.state !== 'invalid'));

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
					: t('Your consent was withdrawn.', 'तपाईंको सहमति फिर्ता लिइयो।');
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
		withdraw_training: ['Withdraw from training', 'तालिमबाट फिर्ता लिनुहोस्'],
		withdraw_public: ['Withdraw from public dataset', 'सार्वजनिक डेटासेटबाट फिर्ता लिनुहोस्'],
		withdraw_attribution: ['Remove my name credit', 'मेरो नामको श्रेय हटाउनुहोस्']
	};

	const confirmText: Record<Kind, [string, string]> = {
		delete: [
			'Delete permanently? The audio is removed from our storage and from future datasets. Models already trained with it cannot forget it, and released datasets cannot be recalled.',
			'सधैंका लागि मेटाउने? अडियो हाम्रो भण्डारण र भविष्यका डेटासेटबाट हट्छ। यसबाट तालिम पाइसकेका मोडेलले बिर्सन सक्दैनन् र प्रकाशित डेटासेट फिर्ता लिन सकिँदैन।'
		],
		withdraw_training: [
			'Leave out of all future training and evaluation? Models already trained are not changed.',
			'भविष्यका सबै तालिम र जाँचबाट हटाउने? पहिले तालिम पाइसकेका मोडेल बदलिँदैनन्।'
		],
		withdraw_public: [
			'Leave out of future public releases? Copies already released cannot be recalled.',
			'भविष्यका सार्वजनिक प्रकाशनबाट हटाउने? प्रकाशित भइसकेका प्रतिलिपि फिर्ता लिन सकिँदैन।'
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

	function statusLabel(row: Recording): string {
		if (row.state === 'purged') return t('Deleted', 'मेटाइएको');
		if (row.state === 'withdrawn' || row.reviewStatus === 'withdrawn' || row.lifecycleState === 'WITHDRAWN') {
			return t('Withdrawn', 'फिर्ता लिइएको');
		}
		switch (row.lifecycleState) {
			case 'RAW':
			case 'PROCESSING':
				return t('Processing', 'प्रशोधन हुँदै');
			case 'PENDING_VERIFICATION':
			case 'NEEDS_ADDITIONAL_REVIEW':
			case 'TRANSCRIPT_CORRECTION_REQUIRED':
				return t('In Verification', 'प्रमाणीकरणमा');
			case 'QUARANTINED':
				return t('Under Review', 'समीक्षाधीन');
			case 'HUMAN_VERIFIED':
				return t('Human Verified', 'मानव प्रमाणित');
			case 'TRAINING_APPROVED':
			case 'EVALUATION_RESERVED':
				return t('Training Approved', 'तालिम स्वीकृत');
			case 'REJECTED':
				return t('Not Accepted', 'अस्वीकृत');
			default:
				if (row.reviewStatus === 'accepted') return t('Human Verified', 'मानव प्रमाणित');
				if (row.reviewStatus === 'rejected') return t('Not Accepted', 'अस्वीकृत');
				return t('In Verification', 'प्रमाणीकरणमा');
		}
	}

	function statusTone(row: Recording): string {
		if (row.lifecycleState === 'TRAINING_APPROVED' || row.lifecycleState === 'EVALUATION_RESERVED' || row.lifecycleState === 'HUMAN_VERIFIED') {
			return 'badge badge-forest';
		}
		if (row.lifecycleState === 'REJECTED' || row.state === 'withdrawn' || row.lifecycleState === 'WITHDRAWN') {
			return 'badge badge-crimson';
		}
		return 'badge';
	}

	const date = (iso: string) =>
		new Intl.DateTimeFormat(locale === 'ne' ? 'ne-NP' : 'en-US', { dateStyle: 'medium' }).format(new Date(iso));

	const allowed = (row: Recording): Kind[] => {
		if (row.state !== 'stored') return [];
		const kinds: Kind[] = [];
		if (row.allowTrainingEval) kinds.push('withdraw_training');
		if (row.allowPublicDataset) kinds.push('withdraw_public');
		if (row.allowAttribution) kinds.push('withdraw_attribution');
		kinds.push('delete');
		return kinds;
	};
</script>

{#snippet confirmation(id: string | null)}
	{#if pending && pending.id === id}
		<div class="callout callout-amber confirm">
			<p>{t(...confirmText[pending.kind])}</p>
			<div class="row-wrap">
				<button type="button" class="btn btn-outline btn-sm" disabled={busy} onclick={confirm}>
					{busy ? t('Working', 'हुँदैछ') : t(...actionLabels[pending.kind])}
				</button>
				<button
					bind:this={cancelButton}
					type="button"
					class="btn btn-ghost btn-sm"
					disabled={busy}
					onclick={() => (pending = null)}
				>
					{t('Cancel', 'रद्द गर्नुहोस्')}
				</button>
			</div>
		</div>
	{/if}
{/snippet}

<section class="stack-md" aria-labelledby="my-recordings">
	<h2 bind:this={heading} id="my-recordings" tabindex="-1">
		{t('My voice recordings', 'मेरा स्वर रेकर्डिङ')}
	</h2>
	<p class="message" role="status">{message}</p>
	{#if problem}
		<p class="callout callout-crimson" role="alert">{problem}</p>
	{/if}

	{#if load === 'loading'}
		<p role="status">{t('Loading your recordings.', 'तपाईंका रेकर्डिङ लोड हुँदैछन्।')}</p>
	{:else if load === 'failed'}
		<button type="button" class="btn btn-outline btn-sm self-start" onclick={() => { problem = ''; void fetchPage(); }}>
			{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
		</button>
	{:else if visible.length === 0 && !nextCursor}
		<p>{t('You have no recordings.', 'तपाईंको कुनै रेकर्डिङ छैन।')}</p>
	{:else}
		<ul class="list">
			{#each visible as row (row.id)}
				{@const text = displayTranscript(row)}
				<li>
					<p class="prompt-text" lang={/[\u0900-\u097F]/.test(text) ? 'ne' : 'en'}>{text}</p>
					<p class="meta">
						<span>{date(row.createdAt)}</span>
						{#if row.durationMs !== null}
							<span>{formatNumber(row.durationMs / 1000, locale, { maximumFractionDigits: 1 })} {t('s', 'से.')}</span>
						{/if}
						{#if row.recordingMode === 'natural_speech'}
							<span class="badge">{t('Natural speech', 'स्वाभाविक बोली')}</span>
						{/if}
						<span class={statusTone(row)}>{statusLabel(row)}</span>
					</p>
					{#if audio[row.id]}
						<audio controls src={audio[row.id]} aria-label={t('Your recording', 'तपाईंको रेकर्डिङ')}></audio>
					{/if}
					{#if row.state === 'stored'}
						<div class="row-wrap">
							{#if !audio[row.id]}
								<button type="button" class="btn btn-outline btn-sm" onclick={() => play(row.id)}>
									{t('Listen', 'सुन्नुहोस्')}
								</button>
							{/if}
							{#each allowed(row) as kind (kind)}
								<button type="button" class="btn btn-ghost btn-sm" onclick={() => ask(kind, row.id)}>
									{t(...actionLabels[kind])}
								</button>
							{/each}
						</div>
					{/if}
					{@render confirmation(row.id)}
				</li>
			{/each}
		</ul>

		{#if nextCursor}
			<button type="button" class="btn btn-outline btn-sm self-start" onclick={() => fetchPage(nextCursor ?? undefined)}>
				{t('Show more', 'थप देखाउनुहोस्')}
			</button>
		{/if}

		<div class="all">
			<h3>{t('All recordings', 'सबै रेकर्डिङ')}</h3>
			<div class="row-wrap">
				<button type="button" class="btn btn-ghost btn-sm" onclick={() => ask('withdraw_training', null)}>
					{t('Withdraw all from training', 'सबै तालिमबाट फिर्ता लिनुहोस्')}
				</button>
				<button type="button" class="btn btn-ghost btn-sm" onclick={() => ask('withdraw_public', null)}>
					{t('Withdraw all from public dataset', 'सबै सार्वजनिक डेटासेटबाट फिर्ता लिनुहोस्')}
				</button>
				<button type="button" class="btn btn-ghost btn-sm" onclick={() => ask('delete', null)}>
					{t('Delete all recordings', 'सबै रेकर्डिङ मेटाउनुहोस्')}
				</button>
			</div>
			{@render confirmation(null)}
		</div>
	{/if}
</section>

<style>
	h2,
	h3,
	p {
		margin: 0;
	}

	h3 {
		margin-bottom: 0.6rem;
	}

	.message {
		min-height: 1lh;
		color: var(--status-success);
	}

	.list {
		list-style: none;
		margin: 0;
		padding: 0;
		border-top: 1px solid var(--border-subtle);
	}

	li {
		display: flex;
		flex-direction: column;
		gap: 0.6rem;
		padding: 1rem 0;
		border-bottom: 1px solid var(--border-subtle);
	}

	.prompt-text {
		color: var(--ink-primary);
		font-size: 1.05rem;
		overflow-wrap: anywhere;
	}

	.meta {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.4rem 1rem;
		font-size: var(--type-meta);
		color: var(--ink-muted);
		font-variant-numeric: tabular-nums;
	}

	audio {
		width: 100%;
	}

	.btn {
		white-space: normal;
		min-height: 44px;
	}

	.self-start {
		align-self: flex-start;
	}

	.confirm p {
		margin-bottom: 0.6rem;
	}
</style>
