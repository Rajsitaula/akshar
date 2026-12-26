<script lang="ts">
	import type { Snippet } from 'svelte';

	interface Props {
		kind?: 'error' | 'ok' | 'info';
		children: Snippet;
	}

	let { kind = 'info', children }: Props = $props();
</script>

<div class="notice {kind}" role={kind === 'error' ? 'alert' : 'status'}>
	{@render children()}
</div>

<style>
	.notice {
		padding: 0.75rem 1rem;
		border: 1px solid var(--border-control);
		border-radius: var(--radius-md);
		background: var(--surface-subtle);
		color: var(--ink-primary);
		font-size: 0.95rem;
		overflow-wrap: anywhere;
	}

	.error {
		border-color: var(--status-danger);
		background: var(--status-danger-bg);
	}

	.ok {
		border-color: var(--status-success);
		background: var(--status-success-bg);
	}
</style>
