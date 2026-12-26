<script lang="ts">
	import { appealSubmission, withdrawSubmission } from '$lib/client/api';
	import {
		describeError,
		formatDate,
		inFilter,
		MODE_LABELS,
		say,
		type ContributionFilter,
		type MySubmission
	} from '$lib/client/account';
	import type { PagedList } from '$lib/client/pagedList.svelte';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import EntryText from './EntryText.svelte';
	import ListFooter from './ListFooter.svelte';
	import Notice from './Notice.svelte';
	import StatusChip from './StatusChip.svelte';

	interface Props {
		list: PagedList<MySubmission>;
		/** Points follow a withdrawal, so the page reloads them. */
		onpointschange: () => void;
		onshowvoice: () => void;
	}

	let { list, onpointschange, onshowvoice }: Props = $props();
	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let filter = $state<ContributionFilter>('all');
	let busyId = $state<string | null>(null);
	let failure = $state.raw<{ id: string; error: unknown } | null>(null);
	let notice = $state('');
	let appealing = $state<string | null>(null);
	let statement = $state('');
	let confirming = $state<MySubmission | null>(null);

	const filters = $derived<{ id: ContributionFilter; label: string }[]>([
		{ id: 'all', label: t('All', 'सबै') },
		{ id: 'words', label: t('My words', 'मेरा शब्द') },
		{ id: 'corrections', label: t('My corrections', 'मेरा सुधार') },
		{ id: 'sentences', label: t('Sentences and translations', 'वाक्य र अनुवाद') }
	]);
	const shown = $derived(list.items.filter((item) => inFilter(item.mode, filter)));

	async function act(item: MySubmission, action: () => Promise<void>, patch: Partial<MySubmission>, message: string) {
		busyId = item.id;
		failure = null;
		notice = '';
		try {
			await action();
			list.replace(item.id, patch);
			notice = message;
			onpointschange();
			return true;
		} catch (error) {
			failure = { id: item.id, error };
			session.noteFailure(error);
			return false;
		} finally {
			busyId = null;
		}
	}

	async function withdraw(item: MySubmission) {
		await act(
			item,
			() => withdrawSubmission(item.id),
			{ status: 'withdrawn', canAppeal: false },
			t('The entry was withdrawn.', 'प्रविष्टि फिर्ता लिइयो।')
		);
		confirming = null;
	}

	/** One click, except where it takes back points that were already verified. */
	function startWithdraw(item: MySubmission) {
		if (item.status === 'accepted') confirming = item;
		else void withdraw(item);
	}

	async function appeal(event: SubmitEvent, item: MySubmission) {
		event.preventDefault();
		const sent = await act(
			item,
			() => appealSubmission(item.id, statement.trim()),
			{ status: 'appealed', canAppeal: false },
			t('Your appeal was sent.', 'तपाईंको पुनरावेदन पठाइयो।')
		);
		if (sent) appealing = null;
	}
</script>

<div class="stack-md">
	<fieldset>
		<legend class="sr-only">{t('Show', 'देखाउने')}</legend>
		{#each filters as option (option.id)}
			<button
				type="button"
				class="candidate-pill"
				class:active={filter === option.id}
				aria-pressed={filter === option.id}
				onclick={() => (filter = option.id)}>{option.label}</button
			>
		{/each}
	</fieldset>

	<div aria-live="polite">{#if notice}<Notice kind="ok">{notice}</Notice>{/if}</div>

	{#if list.loaded && shown.length === 0}
		<div class="empty">
			<p>
				{list.items.length === 0
					? t('You have not sent any contributions from this account yet.', 'यो खाताबाट अझै कुनै योगदान पठाउनुभएको छैन।')
					: t('Nothing of this kind among the loaded entries.', 'लोड भएका प्रविष्टिमा यस्तो केही छैन।')}
			</p>
			{#if list.items.length === 0}
				<a class="btn btn-outline" href="/community">{t('Open the Language Lab', 'भाषा ल्याब खोल्नुहोस्')}</a>
			{/if}
		</div>
	{/if}

	<ul>
		{#each shown as item (item.id)}
			<li>
				<div class="head">
					<strong>{say(prefs.locale, MODE_LABELS[item.mode])}</strong>
					<StatusChip status={item.status} />
					<time datetime={item.createdAt}>{formatDate(item.createdAt, prefs.locale)}</time>
				</div>
				<EntryText mode={item.mode} payload={item.payload} />
				{#if item.decisionReason}
					<p class="reason">{t('Moderator:', 'मोडरेटर:')} {item.decisionReason}</p>
				{/if}
				{#if failure?.id === item.id}
					<Notice kind="error">{describeError(failure.error, prefs.locale)}</Notice>
				{/if}

				{#if appealing === item.id}
					<form class="stack-sm" onsubmit={(event) => appeal(event, item)}>
						<div class="form-field">
							<label for="{uid}-statement">
								{t('Why should this be looked at again?', 'यसलाई किन फेरि हेर्नुपर्छ?')}
							</label>
							<textarea
								id="{uid}-statement"
								rows="3"
								maxlength="600"
								required
								aria-describedby="{uid}-statement-hint"
								bind:value={statement}
							></textarea>
							<span class="form-hint" id="{uid}-statement-hint">
								{t('Each entry can be appealed once. Leave out personal details.', 'प्रत्येक प्रविष्टिमा एक पटक मात्र पुनरावेदन गर्न मिल्छ। व्यक्तिगत विवरण नलेख्नुहोस्।')}
							</span>
						</div>
						<div class="row-wrap">
							<button type="submit" class="btn btn-primary btn-sm" disabled={busyId === item.id || !statement.trim()}>
								{t('Send appeal', 'पुनरावेदन पठाउनुहोस्')}
							</button>
							<button type="button" class="btn btn-ghost btn-sm" onclick={() => (appealing = null)}>
								{t('Cancel', 'रद्द गर्नुहोस्')}
							</button>
						</div>
					</form>
				{:else if item.mode === 'voice_prompt'}
					{#if item.status !== 'withdrawn'}
						<div>
							<button type="button" class="btn btn-ghost btn-sm" onclick={onshowvoice}>
								{t('Manage in my recordings', 'मेरा रेकर्डमा मिलाउनुहोस्')}
							</button>
						</div>
					{/if}
				{:else if item.status !== 'withdrawn'}
					<div class="row-wrap">
						<button
							type="button"
							class="btn btn-ghost btn-sm"
							disabled={busyId === item.id}
							onclick={() => startWithdraw(item)}
						>
							{t('Withdraw', 'फिर्ता लिनुहोस्')}
						</button>
						{#if item.canAppeal}
							<button
								type="button"
								class="btn btn-outline btn-sm"
								onclick={() => {
									statement = '';
									appealing = item.id;
								}}
							>
								{t('Appeal', 'पुनरावेदन गर्नुहोस्')}
							</button>
						{/if}
					</div>
				{/if}
			</li>
		{/each}
	</ul>
	<ListFooter {list} />
</div>

<ConfirmDialog
	bind:open={() => confirming !== null, (open) => !open && (confirming = null)}
	title={t('Withdraw an accepted entry?', 'स्वीकृत प्रविष्टि फिर्ता लिने?')}
	confirmLabel={t('Withdraw entry', 'प्रविष्टि फिर्ता लिनुहोस्')}
	busy={busyId !== null}
	onconfirm={() => confirming && withdraw(confirming)}
>
	<p>
		{t(
			'It will be left out of future datasets, and its verified points and any badge that depended on it are taken back. Copies already released under CC0 cannot be recalled.',
			'यो आगामी भाषा सङ्ग्रहमा राखिने छैन, र यसका प्रमाणित अंक तथा यसमा आधारित पदक फिर्ता हुन्छन्। CC0 अन्तर्गत प्रकाशित भइसकेका प्रति फिर्ता लिन सकिँदैन।'
		)}
	</p>
</ConfirmDialog>

<style>
	fieldset {
		border: 0;
		margin: 0;
		padding: 0;
		min-width: 0;
		display: flex;
		flex-wrap: wrap;
		gap: 0.5rem;
	}

	fieldset button {
		min-height: 40px;
	}

	ul {
		list-style: none;
		margin: 0;
		padding: 0;
	}

	li {
		display: grid;
		gap: 0.65rem;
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

	.reason {
		margin: 0;
		font-size: 0.93rem;
		overflow-wrap: anywhere;
	}

	.empty p {
		margin-bottom: 0.8rem;
	}
</style>
