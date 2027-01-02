<script lang="ts">
	interface Props {
		checked: boolean;
		onchange: (checked: boolean) => void;
		label: string;
		description?: string;
		disabled?: boolean;
		variant?: 'chip' | 'switch';
		lang?: string;
	}

	let {
		checked,
		onchange,
		label,
		description,
		disabled = false,
		variant = 'chip',
		lang
	}: Props = $props();

	function toggle() {
		if (disabled) return;
		onchange(!checked);
	}
</script>

{#if variant === 'switch'}
	<button
		type="button"
		role="switch"
		aria-checked={checked}
		{disabled}
		class="m3e-switch-row"
		class:checked
		class:has-desc={Boolean(description)}
		onclick={toggle}
	>
		<span class="switch-copy">
			<span class="toggle-label" {lang}>{label}</span>
			{#if description}
				<span class="toggle-desc" {lang}>{description}</span>
			{/if}
		</span>
		<span class="switch-track" class:checked aria-hidden="true">
			<span class="switch-thumb" class:checked>
				{#if checked}
					<svg viewBox="0 0 16 16" width="12" height="12" aria-hidden="true">
						<path d="M3.5 8.2 6.6 11.3 12.5 5" />
					</svg>
				{/if}
			</span>
		</span>
	</button>
{:else}
	<button
		type="button"
		aria-pressed={checked}
		{disabled}
		class="m3e-toggle-chip"
		class:checked
		class:has-desc={Boolean(description)}
		onclick={toggle}
	>
		{#if checked}
			<span class="chip-check" aria-hidden="true">
				<svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true">
					<path d="M3.2 8.2 6.5 11.4 12.8 4.8" />
				</svg>
			</span>
		{/if}
		<span class="chip-copy">
			<span class="toggle-label" {lang}>{label}</span>
			{#if description}
				<span class="toggle-desc" {lang}>{description}</span>
			{/if}
		</span>
	</button>
{/if}

<style>
	/* --------------------------------------------------------- Variant: Shape-morphing Chip */
	.m3e-toggle-chip {
		display: inline-flex;
		align-items: center;
		gap: 0.45rem;
		min-height: 44px;
		padding: 0.45rem 0.95rem;
		border-radius: var(--shape-morph-active);
		border: 1px solid transparent;
		background: var(--surface-container);
		color: var(--ink-primary);
		font-family: inherit;
		text-align: left;
		cursor: pointer;
		user-select: none;
		touch-action: manipulation;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			border-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	.m3e-toggle-chip.has-desc {
		padding: 0.7rem 1.05rem;
		border-radius: var(--radius-lg);
		align-items: flex-start;
	}

	.m3e-toggle-chip.checked {
		border-radius: var(--radius-pill);
		border-color: transparent;
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.m3e-toggle-chip.has-desc.checked {
		border-radius: var(--radius-2xl);
	}

	@media (hover: hover) and (pointer: fine) {
		.m3e-toggle-chip:hover:not(:disabled):not(.checked) {
			background: var(--surface-container-high);
		}
	}

	.m3e-toggle-chip:active:not(:disabled) {
		border-radius: var(--radius-sm);
	}

	.m3e-toggle-chip:focus-visible:active:not(:disabled) {
		transform: scale(0.97);
	}

	.m3e-toggle-chip:disabled {
		opacity: 0.5;
		cursor: not-allowed;
	}

	.chip-check {
		display: inline-grid;
		place-items: center;
		width: 16px;
		height: 16px;
		flex-shrink: 0;
		margin-left: -0.15rem;
		animation: m3e-check-in var(--motion-spatial-fast);
	}

	@keyframes m3e-check-in {
		from {
			opacity: 0;
			transform: scale(0.6);
		}
		to {
			opacity: 1;
			transform: scale(1);
		}
	}

	.chip-check svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.chip-copy,
	.switch-copy {
		display: flex;
		flex-direction: column;
		gap: 0.12rem;
		min-width: 0;
	}

	.toggle-label {
		font-size: 0.88rem;
		font-weight: 600;
		line-height: 1.3;
	}

	.toggle-desc {
		font-size: 0.78rem;
		line-height: 1.38;
		color: var(--ink-muted);
	}

	.m3e-toggle-chip.checked .toggle-desc {
		color: var(--on-secondary-container);
		opacity: 0.84;
	}

	/* --------------------------------------------------------- Variant: M3E Switch */
	.m3e-switch-row {
		display: inline-flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.85rem;
		min-height: 48px;
		padding: 0.5rem 0.8rem;
		border-radius: var(--radius-lg);
		border: 1px solid transparent;
		background: transparent;
		color: var(--ink-primary);
		font-family: inherit;
		text-align: left;
		cursor: pointer;
		user-select: none;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	.m3e-switch-row.has-desc {
		padding: 0.7rem 1rem;
		background: var(--surface-container-low);
		border-color: transparent;
	}

	.m3e-switch-row.has-desc.checked {
		border-radius: var(--radius-2xl);
		background: var(--surface-container);
	}

	@media (pointer: coarse), (max-width: 47.99rem) {
		.m3e-toggle-chip {
			min-height: 48px;
		}
	}

	@media (hover: hover) and (pointer: fine) {
		.m3e-switch-row:hover:not(:disabled) {
			background: var(--state-hover);
		}
		.m3e-switch-row.has-desc:hover:not(:disabled) {
			background: var(--surface-container);
		}
	}

	.m3e-switch-row:disabled {
		opacity: 0.5;
		cursor: not-allowed;
	}

	.switch-track {
		position: relative;
		width: 52px;
		height: 32px;
		border-radius: var(--radius-pill);
		border: 2px solid var(--border-control);
		background: var(--surface-container-highest);
		display: inline-flex;
		align-items: center;
		flex-shrink: 0;
		transition:
			background-color var(--motion-effects-fast),
			border-color var(--motion-effects-fast);
	}

	.switch-track.checked {
		background: var(--accent-primary);
		border-color: var(--accent-primary);
	}

	.switch-thumb {
		position: absolute;
		left: 2px;
		width: 24px;
		height: 24px;
		border-radius: 50%;
		background: var(--border-control);
		color: var(--accent-primary);
		display: inline-grid;
		place-items: center;
		transform: translateX(0) scale(0.67);
		transition:
			transform var(--motion-spatial-fast),
			background-color var(--motion-effects-fast);
	}

	.switch-thumb.checked {
		background: var(--ink-on-accent);
		transform: translateX(20px) scale(1);
	}

	.m3e-switch-row:active:not(:disabled) .switch-thumb {
		transform: translateX(0) scale(0.84);
	}

	.m3e-switch-row:active:not(:disabled) .switch-thumb.checked {
		transform: translateX(20px) scale(1.08);
	}

	.switch-thumb svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.4;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	@media (prefers-contrast: more) {
		.m3e-toggle-chip,
		.m3e-switch-row.has-desc {
			border-color: var(--border-control);
		}
	}
</style>
