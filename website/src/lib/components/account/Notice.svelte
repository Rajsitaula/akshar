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
		padding: 0.9rem 1.15rem;
		border: 1px solid transparent;
		border-radius: var(--radius-xl);
		background: var(--surface-container);
		color: var(--ink-primary);
		font-size: 0.95rem;
		overflow-wrap: anywhere;
	}

	.error {
		background: var(--status-danger-bg);
	}

	.ok {
		background: var(--status-success-bg);
	}

	@media (prefers-contrast: more) {
		.notice {
			border-color: var(--border-control);
		}

		.error {
			border-color: var(--status-danger);
		}

		.ok {
			border-color: var(--status-success);
		}
	}
</style>
