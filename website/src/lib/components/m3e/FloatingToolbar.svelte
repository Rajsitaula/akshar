<script lang="ts">
	import type { Snippet } from 'svelte';

	interface Props {
		variant?: 'standard' | 'vibrant';
		sticky?: boolean;
		ariaLabel: string;
		children: Snippet;
	}

	let {
		variant = 'standard',
		sticky = false,
		ariaLabel,
		children
	}: Props = $props();
</script>

<div class="m3e-toolbar-wrap" class:sticky>
	<div
		class="m3e-floating-toolbar"
		class:variant-standard={variant === 'standard'}
		class:variant-vibrant={variant === 'vibrant'}
		role="toolbar"
		aria-label={ariaLabel}
	>
		{@render children()}
	</div>
</div>

<style>
	.m3e-toolbar-wrap {
		display: inline-flex;
		max-width: 100%;
	}

	.m3e-toolbar-wrap.sticky {
		position: sticky;
		top: calc(var(--nav-h) + 0.75rem);
		z-index: 30;
	}

	.m3e-floating-toolbar {
		display: inline-flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.35rem;
		min-height: 52px;
		padding: 0.35rem 0.5rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		box-shadow: var(--shadow-floating);
		max-width: 100%;
	}

	.variant-standard {
		background: var(--surface-chrome);
		backdrop-filter: blur(18px) saturate(165%);
		-webkit-backdrop-filter: blur(18px) saturate(165%);
		color: var(--ink-primary);
	}

	.variant-vibrant {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	@media (prefers-reduced-transparency: reduce) {
		.variant-standard {
			background: var(--surface-container-low);
			backdrop-filter: none;
			-webkit-backdrop-filter: none;
		}
	}

	@media (max-width: 39.99rem) {
		.m3e-floating-toolbar {
			border-radius: var(--radius-2xl);
		}
	}

	@media (prefers-contrast: more) {
		.m3e-floating-toolbar {
			border-color: var(--border-control);
		}
	}
</style>
