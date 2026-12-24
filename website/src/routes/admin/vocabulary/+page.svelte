<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { untrack } from 'svelte';
	import type { PageData } from './$types';
	import type {
		VocabAdminAction,
		VocabEvent,
		VocabItem,
		VocabStatus,
		VocabVote
	} from '$lib/server/vocabTypes';
	import { taskSpec, type VocabChoice } from '$lib/vocabTaxonomy';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();

	let overview = $state(untrack(() => data.overview));
	let status = $state<VocabStatus | ''>('');
	let actor = $state('maintainer');
	let notice = $state<{ ok: boolean; text: string } | null>(null);
	let reasons = $state<Record<string, string>>({});
	let choices = $state<Record<string, VocabChoice | ''>>({});
	let values = $state<Record<string, string>>({});
	let history = $state<{ id: string; events: VocabEvent[]; votes: VocabVote[] } | null>(null);
	let importResult = $state<string[]>([]);

	async function reload() {
		const res = await fetch(`/api/admin/vocabulary${status ? `?status=${status}` : ''}`);
		const payload = await res.json();
		if (payload.ok) overview = { counts: payload.counts, queue: payload.queue };
	}

	async function act(item: VocabItem, action: VocabAdminAction, eventId?: string) {
		notice = null;
		const res = await fetch('/api/admin/vocabulary/moderate', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({
				id: item.id,
				action,
				actor,
				reason: reasons[item.id] ?? '',
				choice: choices[item.id] || undefined,
				value: values[item.id] ?? '',
				eventId
			})
		});
		const payload = await res.json();
		notice = payload.ok
			? { ok: true, text: `${item.word}: ${action} recorded.` }
			: { ok: false, text: (payload.errors ?? ['Failed.']).join(' ') };
		if (payload.ok) {
			history = null;
			await reload();
		}
	}

	async function showHistory(id: string) {
		if (history?.id === id) {
			history = null;
			return;
		}
		const res = await fetch(`/api/admin/vocabulary?id=${encodeURIComponent(id)}`);
		const payload = await res.json();
		if (payload.ok) history = { id, events: payload.events, votes: payload.votes };
	}

	async function importFile(event: Event) {
		const input = event.currentTarget as HTMLInputElement;
		const file = input.files?.[0];
		if (!file) return;
		const res = await fetch('/api/admin/vocabulary/import', {
			method: 'POST',
			headers: { 'Content-Type': 'text/tab-separated-values; charset=utf-8' },
			body: await file.text()
		});
		const payload = await res.json();
		input.value = '';
		if (!payload.ok) {
			importResult = payload.errors ?? ['Import failed.'];
			return;
		}
		const { created, unchanged, skipped } = payload.report;
		importResult = [
			`Created ${created}, unchanged ${unchanged}, skipped ${skipped.length}.`,
			...skipped.map((s: { line: number; reason: string }) => `Line ${s.line}: ${s.reason}`)
		];
		await reload();
	}
</script>

<svelte:head>
	<title>Word Review Moderation · Akshar Lab</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">Protected Maintainer Console</span>
		<h1>Word Review</h1>
		<p class="lead">
			Sign off decisions that would remove or demote a word, settle disagreements, and export
			validated decisions for review. Nothing here changes the dictionary.
		</p>
		<a href="/admin">← Contribution moderation and sign-in</a>
	</div>
</section>

<section class="container stack-lg">
	{#if !data.authenticated || !overview}
		<div class="card">Sign in on the <a href="/admin">moderation page</a> first.</div>
	{:else}
		{#if notice}
			<div class={`callout ${notice.ok ? 'callout-forest' : 'callout-crimson'}`} role="status">
				{notice.text}
			</div>
		{/if}

		<div class="card stack-sm">
			<div class="row-wrap">
				{#each Object.entries(overview.counts) as [name, count] (name)}
					<span class="badge">{name}: {count}</span>
				{/each}
			</div>
			<div class="row-wrap">
				<a class="btn btn-primary" href="/api/admin/vocabulary/export" download>
					Export validated decisions (.jsonl)
				</a>
				<a class="btn btn-secondary" href="/api/admin/vocabulary/export?format=manifest" download="community-vocabulary-decisions.manifest.json">
					Export manifest
				</a>
			</div>
			<div class="form-field">
				<label for="queue-file">Import a review queue (.tsv)</label>
				<input id="queue-file" type="file" accept=".tsv,text/tab-separated-values" onchange={importFile} />
				<span class="form-hint">
					Columns: id, kind, source, item, question, reader_labels, proposed_forms, notes. Items
					become public questions; labels, notes and source stay here. Check that you may publish
					them.
				</span>
			</div>
			{#each importResult as line (line)}<div class="form-hint">{line}</div>{/each}
		</div>

		<div class="row-wrap">
			<label for="status-filter">Show</label>
			<select id="status-filter" bind:value={status} onchange={reload} style="width: auto;">
				<option value="">Needing attention</option>
				<option value="awaiting_signoff">Awaiting sign-off</option>
				<option value="disputed">Disputed</option>
				<option value="pending">Pending</option>
				<option value="verified">Validated</option>
				<option value="rejected">Rejected</option>
			</select>
			<label for="actor">Your audit label</label>
			<input id="actor" bind:value={actor} maxlength="40" style="width: 180px;" />
		</div>

		{#if overview.queue.length === 0}
			<div class="card">Nothing to show.</div>
		{/if}
		{#each overview.queue as { item, tally, votes } (item.id)}
			<article class="card stack-sm">
				<div class="row-wrap">
					<span class="badge">{taskSpec(item.task).labelEn}</span>
					<span class="badge badge-amber">{item.status}</span>
					{#each item.flags as flag (flag)}<span class="badge">{flag}</span>{/each}
					{#if item.offensive}<span class="badge badge-crimson">offensive</span>{/if}
					{#if item.hidden}<span class="badge badge-crimson">hidden</span>{/if}
					{#if item.reportCount}<span class="badge badge-crimson">reports: {item.reportCount}</span>{/if}
					<code>{item.id}</code>
				</div>
				<div class="deva" style="font-size: 1.35rem; font-weight: 700;">{item.word}</div>
				{#each [['Stem', item.stem], ['Romanized', item.roman], ['Sentence', item.sentence], ['Region', item.region], ['Variety', item.variety], ['Note', item.note]] as [name, value] (name)}
					{#if value}<div class="form-hint">{name}: <span class="deva">{value}</span></div>{/if}
				{/each}
				{#if item.candidates.length}<div class="form-hint">Forms: {item.candidates.join(', ')}</div>{/if}
				{#if item.importData}
					<div class="card-subtle form-hint">
						<div>{item.importData.id} · {item.importData.source} · {item.importData.question}</div>
						<div>Model reader labels: {item.importData.readerLabels || 'none'}</div>
						<div>Notes: {item.importData.notes || 'none'}</div>
					</div>
				{/if}
				<div class="form-hint">
					Agreeing {tally.agreeing} · dissenting {tally.dissenting} · do not know {tally.dontKnow}
					{#if item.decision}
						· decision: <strong>{item.decision.choice} {item.decision.value ?? ''}</strong>
					{/if}
				</div>
				{#each votes as vote (vote.id)}
					<div class="form-hint">
						{vote.choice} {vote.value ?? ''} {vote.comment ? `"${vote.comment}"` : ''}
						({vote.createdAt.slice(0, 16)})
					</div>
				{/each}

				<div class="row-wrap">
					<input
						placeholder="Reason for the history"
						aria-label="Reason"
						bind:value={reasons[item.id]}
						style="flex: 1; min-width: 200px;"
					/>
					{#if item.status === 'awaiting_signoff'}
						<button type="button" class="btn btn-sm btn-forest" onclick={() => act(item, 'sign_off')}>Sign off</button>
					{/if}
					<button type="button" class="btn btn-sm btn-secondary" onclick={() => act(item, 'reject')}>Reject item</button>
					<button type="button" class="btn btn-sm btn-ghost" onclick={() => act(item, 'reopen')}>Reopen (new round)</button>
					<button type="button" class="btn btn-sm btn-ghost" onclick={() => act(item, item.hidden ? 'unhide' : 'hide')}>
						{item.hidden ? 'Unhide' : 'Hide'}
					</button>
					{#if item.offensive}
						<button type="button" class="btn btn-sm btn-ghost" onclick={() => act(item, 'clear_offensive')}>Not offensive</button>
					{/if}
					<button type="button" class="btn btn-sm btn-ghost" onclick={() => showHistory(item.id)}>History</button>
				</div>
				<div class="row-wrap">
					<select aria-label="Decision" bind:value={choices[item.id]} style="width: auto;">
						<option value={undefined}>Decide…</option>
						{#each taskSpec(item.task).choices.filter((c) => c.choice !== 'dont_know') as spec (spec.choice)}
							<option value={spec.choice}>{spec.labelEn}</option>
						{/each}
					</select>
					<input class="deva" aria-label="Correct form, region id or spelling" placeholder="form / region id / spelling" bind:value={values[item.id]} />
					<button type="button" class="btn btn-sm btn-primary" disabled={!choices[item.id]} onclick={() => act(item, 'decide')}>
						Record decision
					</button>
				</div>

				{#if history?.id === item.id}
					<div class="card-subtle stack-sm">
						{#each history.events as ev (ev.id)}
							<div class="row-wrap form-hint">
								<span>
									{ev.createdAt.slice(0, 16)} · <strong>{ev.action}</strong> · {ev.actor} ·
									{ev.before?.status ?? 'new'} → {ev.after.status}
									{ev.reason ? `· ${ev.reason}` : ''}
								</span>
								{#if ev.before}
									<button type="button" class="btn btn-sm btn-ghost" onclick={() => act(item, 'revert', ev.id)}>
										Undo this change
									</button>
								{/if}
							</div>
						{/each}
					</div>
				{/if}
			</article>
		{/each}
	{/if}
</section>
