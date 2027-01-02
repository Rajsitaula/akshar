<script lang="ts">
	export interface ConnectedButtonItem {
		id: string;
		label: string;
		badge?: string;
		disabled?: boolean;
		lang?: string;
	}

	interface Props {
		items: readonly ConnectedButtonItem[];
		value: string;
		onchange: (id: string) => void;
		ariaLabel: string;
		size?: 'sm' | 'md';
		variant?: 'primary' | 'tonal';
		wrap?: boolean;
	}

	let {
		items,
		value,
		onchange,
		ariaLabel,
		size = 'md',
		variant = 'tonal',
		wrap = false
	}: Props = $props();

	let groupEl = $state<HTMLDivElement | null>(null);

	function handleKeydown(event: KeyboardEvent, currentIndex: number) {
		const keys = ['ArrowRight', 'ArrowLeft', 'Home', 'End'];
		if (!keys.includes(event.key)) return;

		const enabledIndices = items
			.map((item, idx) => (item.disabled ? -1 : idx))
			.filter((idx) => idx >= 0);
		if (enabledIndices.length === 0) return;

		event.preventDefault();
		const pos = enabledIndices.indexOf(currentIndex);
		let nextIndex = enabledIndices[0];

		if (event.key === 'ArrowRight') {
			nextIndex = enabledIndices[(pos + 1) % enabledIndices.length];
		} else if (event.key === 'ArrowLeft') {
			nextIndex = enabledIndices[(pos - 1 + enabledIndices.length) % enabledIndices.length];
		} else if (event.key === 'End') {
			nextIndex = enabledIndices[enabledIndices.length - 1];
		}

		const nextItem = items[nextIndex];
		if (!nextItem) return;
		onchange(nextItem.id);

		const buttons = groupEl?.querySelectorAll<HTMLButtonElement>('button[data-m3e-seg]');
		buttons?.[nextIndex]?.focus();
	}
</script>

<div
	bind:this={groupEl}
	class="m3e-connected-group"
	class:size-sm={size === 'sm'}
	class:size-md={size === 'md'}
	class:variant-primary={variant === 'primary'}
	class:variant-tonal={variant === 'tonal'}
	class:wrap
	role="group"
	aria-label={ariaLabel}
>
	{#each items as item, idx (item.id)}
		{@const active = item.id === value}
		<button
			type="button"
			data-m3e-seg
			class="seg-btn"
			class:active
			class:first={idx === 0}
			class:last={idx === items.length - 1}
			disabled={item.disabled}
			aria-pressed={active}
			lang={item.lang}
			onclick={() => !item.disabled && onchange(item.id)}
			onkeydown={(e) => handleKeydown(e, idx)}
		>
			<span class="seg-label" lang={item.lang}>{item.label}</span>
			{#if item.badge}
				<span class="seg-badge">{item.badge}</span>
			{/if}
		</button>
	{/each}
</div>

<style>
	.m3e-connected-group {
		display: inline-flex;
		align-items: stretch;
		gap: 2px;
		max-width: 100%;
	}

	.m3e-connected-group.wrap {
		flex-wrap: wrap;
		gap: 3px 2px;
	}

	.seg-btn {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		gap: 0.4rem;
		border: 1px solid transparent;
		background: var(--surface-container-high);
		color: var(--ink-primary);
		font-family: inherit;
		font-weight: 600;
		line-height: 1.3;
		white-space: nowrap;
		cursor: pointer;
		user-select: none;
		touch-action: manipulation;
		border-radius: var(--shape-connected-inner);
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	.size-sm .seg-btn {
		min-height: 40px;
		padding: 0.38rem 0.88rem;
		font-size: 0.85rem;
	}

	.size-md .seg-btn {
		min-height: 48px;
		padding: 0.55rem 1.15rem;
		font-size: 0.92rem;
	}

	/* M3 Expressive connected geometry: pill ends, tight 4px inner joints */
	.seg-btn.first {
		border-top-left-radius: var(--radius-pill);
		border-bottom-left-radius: var(--radius-pill);
	}

	.seg-btn.last {
		border-top-right-radius: var(--radius-pill);
		border-bottom-right-radius: var(--radius-pill);
	}

	@media (hover: hover) and (pointer: fine) {
		.seg-btn:hover:not(:disabled):not(.active) {
			background: var(--surface-container-highest);
		}
	}

	.seg-btn:active:not(:disabled) {
		border-radius: var(--shape-morph-active);
	}

	.seg-btn:focus-visible:active:not(:disabled) {
		transform: scale(0.97);
	}

	/* Expressive checked morph: active segment morphs smoothly into a full pill */
	.seg-btn.active {
		border-radius: var(--radius-pill);
	}

	.seg-btn.active:active:not(:disabled) {
		border-radius: var(--shape-morph-active);
	}

	.variant-primary .seg-btn.active {
		background: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	.variant-tonal .seg-btn.active {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.seg-btn:disabled {
		opacity: 0.45;
		cursor: not-allowed;
	}

	.seg-badge {
		display: inline-flex;
		align-items: center;
		padding: 0.08rem 0.42rem;
		border-radius: var(--radius-pill);
		background: var(--state-hover);
		font-size: 0.74em;
		font-weight: 700;
		font-variant-numeric: tabular-nums;
		line-height: 1.25;
	}

	.variant-primary .seg-btn.active .seg-badge {
		background: color-mix(in srgb, var(--ink-on-accent) 22%, transparent);
		color: var(--ink-on-accent);
	}

	@media (pointer: coarse), (max-width: 47.99rem) {
		.size-sm .seg-btn {
			min-height: 48px;
		}
	}

	@media (prefers-contrast: more) {
		.seg-btn {
			border-color: var(--border-control);
		}
	}
</style>
