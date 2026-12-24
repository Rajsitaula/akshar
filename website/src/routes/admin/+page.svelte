<script lang="ts">
	import { untrack } from 'svelte';
	import type { PageData } from './$types';
	import type { AdminModerationAction } from '$lib/server/types';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();

	let authenticated = $state(untrack(() => data.authenticated));
	let overview = $state(untrack(() => data.overview));
	let tokenInput = $state('');
	let actorLabel = $state('maintainer');
	let reasons = $state<Record<string, string>>({});
	let loginError = $state<string | null>(null);
	let statusNotice = $state<{ type: 'ok' | 'err'; text: string } | null>(null);
	let busy = $state(false);

	async function loadOverview() {
		const res = await fetch('/api/admin/queue');
		if (!res.ok) {
			authenticated = false;
			overview = null;
			return;
		}
		const payload = await res.json();
		if (payload.ok) {
			overview = {
				stats: payload.stats,
				queue: payload.queue,
				reports: payload.reports,
				events: payload.events
			};
			authenticated = true;
		}
	}

	async function handleLogin(event: SubmitEvent) {
		event.preventDefault();
		loginError = null;
		busy = true;
		try {
			const res = await fetch('/api/admin/login', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({ token: tokenInput })
			});
			const payload = (await res.json()) as { ok: boolean; errors?: string[] };
			if (!res.ok || !payload.ok) {
				loginError = (payload.errors ?? ['Authentication failed.']).join(' ');
				return;
			}
			tokenInput = '';
			await loadOverview();
		} finally {
			busy = false;
		}
	}

	async function handleLogout() {
		await fetch('/api/admin/logout', { method: 'POST' });
		authenticated = false;
		overview = null;
		statusNotice = null;
	}

	async function moderate(id: string, action: AdminModerationAction) {
		statusNotice = null;
		const res = await fetch('/api/admin/moderate', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({
				id,
				action,
				actor: actorLabel,
				reason: reasons[id] ?? ''
			})
		});
		const payload = (await res.json()) as { ok: boolean; errors?: string[] };
		if (!res.ok || !payload.ok) {
			statusNotice = { type: 'err', text: (payload.errors ?? ['Moderation failed.']).join(' ') };
			return;
		}
		statusNotice = { type: 'ok', text: `Updated ${id} with action "${action}".` };
		reasons = { ...reasons, [id]: '' };
		await loadOverview();
	}
</script>

<svelte:head>
	<title>Moderation Dashboard · Akshar Lab</title>
</svelte:head>

<section class="page-header">
	<div class="container row-wrap" style="justify-content: space-between;">
		<div>
			<span class="eyebrow">Protected Maintainer Console</span>
			<h1>Akshar Lab Moderation</h1>
			<p class="lead">
				Review pending and disputed entries, resolve abuse/PII reports, audit moderation history,
				and export verified-only CC0-1.0 JSONL drops.
			</p>
		</div>
		{#if authenticated}
			<div class="row-wrap">
				<a href="/admin/vocabulary" class="btn btn-secondary">Word review</a>
				<button type="button" class="btn btn-secondary" onclick={handleLogout}>Sign Out</button>
			</div>
		{/if}
	</div>
</section>

<section class="container stack-lg">
	{#if !authenticated}
		<form class="card stack-md" style="max-width: 520px; margin: 0 auto;" onsubmit={handleLogin}>
			<h2 style="margin: 0;">Maintainer Sign-In</h2>
			{#if !data.configured}
				<div class="callout callout-amber">
					<strong>Setup Required:</strong> <code>ADMIN_API_TOKEN</code> is not set in the server
					environment. Configure <code>ADMIN_API_TOKEN</code> (and optional
					<code>ADMIN_SESSION_SECRET</code>) before signing in.
				</div>
			{/if}

			{#if loginError}
				<div class="callout callout-crimson" role="alert">{loginError}</div>
			{/if}

			<div class="form-field">
				<label for="admin-token">Administrator Token</label>
				<input
					id="admin-token"
					type="password"
					bind:value={tokenInput}
					placeholder="Enter server ADMIN_API_TOKEN"
					autocomplete="current-password"
					required
				/>
				<span class="form-hint">
					Verified server-side with constant-time comparison; sets a signed HttpOnly
					<code>SameSite=Strict</code> cookie.
				</span>
			</div>

			<button type="submit" class="btn btn-primary" disabled={busy || !data.configured}>
				{busy ? 'Verifying…' : 'Sign In to Moderation Console'}
			</button>
		</form>
	{:else if overview}
		{#if statusNotice}
			<div
				class={`callout ${statusNotice.type === 'ok' ? 'callout-forest' : 'callout-crimson'}`}
				role="status"
			>
				{statusNotice.text}
			</div>
		{/if}

		<div class="grid-4">
			<div class="card">
				<div class="stat-value">{overview.stats.disputed}</div>
				<div class="stat-label">Disputed (Priority)</div>
			</div>
			<div class="card">
				<div class="stat-value">{overview.stats.pending}</div>
				<div class="stat-label">Pending Review</div>
			</div>
			<div class="card">
				<div class="stat-value">{overview.stats.verified}</div>
				<div class="stat-label">Verified (Exportable)</div>
			</div>
			<div class="card">
				<div class="stat-value">{overview.stats.openAbuseReports}</div>
				<div class="stat-label">Open Abuse Reports</div>
			</div>
		</div>

		<div class="card row-wrap" style="justify-content: space-between;">
			<div class="stack-sm">
				<h2 style="font-size: 1.15rem; margin: 0;">Verified-Only Corpus Export (CC0-1.0 JSONL)</h2>
				<p style="margin: 0; font-size: 0.9rem;">
					Strictly exports records where <code>status = verified</code> and
					<code>cc0_consent = true</code>. Pending, disputed, and rejected entries are never
					included.
				</p>
			</div>
			<div class="row-wrap">
				<a href="/api/admin/export" class="btn btn-primary" download>Download All Verified (.jsonl)</a>
				<a href="/api/admin/export?kind=transliteration" class="btn btn-sm btn-secondary" download>
					Transliteration
				</a>
				<a href="/api/admin/export?kind=dictionary" class="btn btn-sm btn-secondary" download>
					Dictionary
				</a>
				<a href="/api/admin/export?kind=sentence" class="btn btn-sm btn-secondary" download>
					Sentences
				</a>
			</div>
		</div>

		<div class="stack-md">
			<div class="row-wrap" style="justify-content: space-between;">
				<h2 style="margin: 0;">Moderation Queue ({overview.queue.length})</h2>
				<div class="row-wrap">
					<label for="actor-label" class="form-hint">Audit actor label:</label>
					<input
						id="actor-label"
						type="text"
						bind:value={actorLabel}
						style="width: 180px; padding: 0.35rem 0.6rem;"
					/>
				</div>
			</div>

			{#if overview.queue.length === 0}
				<div class="card">Moderation queue is clear! No pending or disputed items remaining.</div>
			{:else}
				{#each overview.queue as item (item.id)}
					<article class="card stack-sm">
						<div class="row-wrap" style="justify-content: space-between;">
							<div class="row-wrap">
								<span class="badge">{item.kind}</span>
								<span class={`badge ${item.status === 'disputed' ? 'badge-amber' : ''}`}>
									{item.status}
								</span>
								<code>{item.id}</code>
							</div>
							<span class="form-hint">
								✓ {item.confirmCount} · ✕ {item.rejectCount} · ⚑ {item.reportCount}
							</span>
						</div>

						<div>
							{#if item.romanizedInput}
								<div><code>{item.romanizedInput}</code></div>
							{/if}
							<div class="deva" style="font-size: 1.35rem; font-weight: 700;">
								{item.devanagariText}
							</div>
						</div>

						{#if item.alternativeSpellings.length > 0}
							<div class="form-hint">Alternatives: {item.alternativeSpellings.join(', ')}</div>
						{/if}
						{#if item.contextNote}
							<div class="form-hint">Note: {item.contextNote}</div>
						{/if}

						<div class="row-wrap" style="padding-top: 0.35rem;">
							<input
								type="text"
								placeholder="Optional moderation reason for audit log"
								value={reasons[item.id] ?? ''}
								oninput={(e) =>
									(reasons = { ...reasons, [item.id]: (e.currentTarget as HTMLInputElement).value })}
								style="flex: 1; min-width: 220px;"
							/>
							<button
								type="button"
								class="btn btn-sm btn-forest"
								onclick={() => moderate(item.id, 'verify')}
							>
								Verify
							</button>
							<button
								type="button"
								class="btn btn-sm btn-primary"
								onclick={() => moderate(item.id, 'reject')}
							>
								Reject
							</button>
							{#if item.status !== 'disputed'}
								<button
									type="button"
									class="btn btn-sm btn-secondary"
									onclick={() => moderate(item.id, 'dispute')}
								>
									Mark Disputed
								</button>
							{/if}
						</div>
					</article>
				{/each}
			{/if}
		</div>

		<div class="grid-2">
			<div class="card stack-sm">
				<h2 style="font-size: 1.15rem; margin: 0;">Open Abuse Reports ({overview.reports.length})</h2>
				{#if overview.reports.length === 0}
					<p style="margin: 0;">No unresolved abuse or PII reports.</p>
				{:else}
					<div class="stack-sm">
						{#each overview.reports as r (r.id)}
							<div class="card-subtle">
								<div class="row-wrap" style="justify-content: space-between;">
									<span class="badge badge-crimson">{r.reason}</span>
									<code>{r.contributionId}</code>
								</div>
								{#if r.details}
									<p style="margin: 0.35rem 0 0; font-size: 0.88rem;">{r.details}</p>
								{/if}
							</div>
						{/each}
					</div>
				{/if}
			</div>

			<div class="card stack-sm">
				<h2 style="font-size: 1.15rem; margin: 0;">Moderation Audit History</h2>
				{#if overview.events.length === 0}
					<p style="margin: 0;">No moderation events logged yet.</p>
				{:else}
					<div class="stack-sm">
						{#each overview.events.slice(0, 15) as ev (ev.id)}
							<div class="card-subtle" style="font-size: 0.85rem;">
								<div class="row-wrap" style="justify-content: space-between;">
									<strong>{ev.action}</strong>
									<code>{ev.contributionId}</code>
								</div>
								<div class="form-hint">
									{ev.previousStatus ?? 'new'} → <strong>{ev.newStatus}</strong> · by {ev.actor}
								</div>
								{#if ev.reason}
									<div style="margin-top: 0.25rem;">{ev.reason}</div>
								{/if}
							</div>
						{/each}
					</div>
				{/if}
			</div>
		</div>
	{/if}
</section>
