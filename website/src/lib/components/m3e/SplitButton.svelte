<script lang="ts">
	import { tick } from 'svelte';

	export interface SplitButtonMenuItem {
		id: string;
		label: string;
		description?: string;
		disabled?: boolean;
		lang?: string;
		onSelect: () => void;
	}

	interface Props {
		primaryLabel: string;
		onPrimary: () => void;
		menuItems: readonly SplitButtonMenuItem[];
		variant?: 'primary' | 'tonal' | 'outlined';
		size?: 'sm' | 'md';
		disabled?: boolean;
		align?: 'start' | 'end';
		primaryLang?: string;
		toggleAriaLabel?: string;
		menuAriaLabel?: string;
	}

	let {
		primaryLabel,
		onPrimary,
		menuItems,
		variant = 'primary',
		size = 'md',
		disabled = false,
		align = 'end',
		primaryLang,
		toggleAriaLabel = 'More options',
		menuAriaLabel = 'More actions'
	}: Props = $props();

	let open = $state(false);
	let rootEl = $state<HTMLDivElement | null>(null);
	let toggleEl = $state<HTMLButtonElement | null>(null);
	let menuEl = $state<HTMLDivElement | null>(null);

	function getEnabledMenuButtons(): HTMLButtonElement[] {
		if (!menuEl) return [];
		return Array.from(menuEl.querySelectorAll<HTMLButtonElement>('button[role="menuitem"]:not(:disabled)'));
	}

	async function openMenu(focusTarget: 'first' | 'last' = 'first') {
		if (disabled || menuItems.length === 0) return;
		open = true;
		await tick();
		const buttons = getEnabledMenuButtons();
		if (buttons.length === 0) return;
		(focusTarget === 'last' ? buttons[buttons.length - 1] : buttons[0])?.focus();
	}

	function closeMenu(returnFocus = false) {
		open = false;
		if (returnFocus) toggleEl?.focus();
	}

	function toggleMenu() {
		if (open) closeMenu(false);
		else void openMenu('first');
	}

	function onToggleKeydown(event: KeyboardEvent) {
		if (event.key === 'ArrowDown') {
			event.preventDefault();
			void openMenu('first');
		} else if (event.key === 'ArrowUp') {
			event.preventDefault();
			void openMenu('last');
		} else if (event.key === 'Escape' && open) {
			event.preventDefault();
			closeMenu(true);
		}
	}

	function onMenuKeydown(event: KeyboardEvent) {
		if (event.key === 'Escape') {
			event.preventDefault();
			closeMenu(true);
			return;
		}
		if (event.key === 'Tab') {
			closeMenu(false);
			return;
		}

		const buttons = getEnabledMenuButtons();
		if (buttons.length === 0) return;
		const currentIdx = buttons.indexOf(document.activeElement as HTMLButtonElement);

		if (event.key === 'ArrowDown') {
			event.preventDefault();
			buttons[(currentIdx + 1 + buttons.length) % buttons.length]?.focus();
		} else if (event.key === 'ArrowUp') {
			event.preventDefault();
			buttons[(currentIdx - 1 + buttons.length) % buttons.length]?.focus();
		} else if (event.key === 'Home') {
			event.preventDefault();
			buttons[0]?.focus();
		} else if (event.key === 'End') {
			event.preventDefault();
			buttons[buttons.length - 1]?.focus();
		}
	}

	function selectItem(item: SplitButtonMenuItem) {
		if (item.disabled) return;
		closeMenu(true);
		item.onSelect();
	}

	$effect(() => {
		if (!open || typeof document === 'undefined') return;
		const onPointerDown = (event: PointerEvent) => {
			if (rootEl && !rootEl.contains(event.target as Node)) {
				closeMenu(false);
			}
		};
		document.addEventListener('pointerdown', onPointerDown);
		return () => document.removeEventListener('pointerdown', onPointerDown);
	});
</script>

<div
	bind:this={rootEl}
	class="m3e-split-root"
	class:size-sm={size === 'sm'}
	class:size-md={size === 'md'}
	class:variant-primary={variant === 'primary'}
	class:variant-tonal={variant === 'tonal'}
	class:variant-outlined={variant === 'outlined'}
>
	<div class="split-cluster">
		<button
			type="button"
			class="split-part split-leading"
			{disabled}
			lang={primaryLang}
			onclick={() => !disabled && onPrimary()}
		>
			<span lang={primaryLang}>{primaryLabel}</span>
		</button>

		<button
			bind:this={toggleEl}
			type="button"
			class="split-part split-trailing"
			class:open
			disabled={disabled || menuItems.length === 0}
			aria-haspopup="menu"
			aria-expanded={open}
			aria-label={toggleAriaLabel}
			onclick={toggleMenu}
			onkeydown={onToggleKeydown}
		>
			<svg class="chevron" class:rotated={open} viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
				<path d="M6.5 9.5 12 15l5.5-5.5" />
			</svg>
		</button>
	</div>

	{#if open}
		<div
			bind:this={menuEl}
			class="split-menu"
			class:align-start={align === 'start'}
			class:align-end={align === 'end'}
			role="menu"
			aria-label={menuAriaLabel}
			tabindex="-1"
			onkeydown={onMenuKeydown}
		>
			{#each menuItems as item (item.id)}
				<button
					type="button"
					role="menuitem"
					class="menu-item"
					disabled={item.disabled}
					lang={item.lang}
					onclick={() => selectItem(item)}
				>
					<span class="menu-item-label" lang={item.lang}>{item.label}</span>
					{#if item.description}
						<span class="menu-item-desc" lang={item.lang}>{item.description}</span>
					{/if}
				</button>
			{/each}
		</div>
	{/if}
</div>

<style>
	.m3e-split-root {
		position: relative;
		display: inline-flex;
		vertical-align: middle;
	}

	.split-cluster {
		display: inline-flex;
		align-items: stretch;
		gap: 2px;
	}

	.split-part {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		border: 1px solid transparent;
		font-family: inherit;
		font-weight: 600;
		line-height: 1.25;
		white-space: nowrap;
		cursor: pointer;
		user-select: none;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			transform var(--motion-effects-fast);
	}

	.size-sm .split-leading {
		min-height: 40px;
		padding: 0.42rem 0.95rem 0.42rem 1.1rem;
		font-size: 0.87rem;
	}

	.size-sm .split-trailing {
		min-height: 40px;
		width: 40px;
		padding: 0;
	}

	.size-md .split-leading {
		min-height: 48px;
		padding: 0.65rem 1.25rem 0.65rem 1.5rem;
		font-size: 0.98rem;
	}

	.size-md .split-trailing {
		min-height: 48px;
		width: 48px;
		padding: 0;
	}

	.split-leading {
		border-radius: var(--radius-pill) var(--shape-connected-inner) var(--shape-connected-inner)
			var(--radius-pill);
	}

	.split-trailing {
		border-radius: var(--shape-connected-inner) var(--radius-pill) var(--radius-pill)
			var(--shape-connected-inner);
	}

	/* M3 Expressive open morph: trailing trigger morphs into a crisp full pill/circle */
	.split-trailing.open {
		border-radius: var(--radius-pill);
	}

	.split-part:active:not(:disabled) {
		border-radius: var(--shape-morph-active);
	}

	.split-part:focus-visible:active:not(:disabled) {
		transform: scale(0.97);
	}

	.split-part:disabled {
		opacity: 0.52;
		cursor: not-allowed;
	}

	.variant-primary .split-part {
		background: var(--accent-primary);
		color: var(--ink-on-accent);
	}

	@media (hover: hover) and (pointer: fine) {
		.variant-primary .split-part:hover:not(:disabled) {
			background: var(--accent-primary-hover);
		}
	}

	.variant-tonal .split-part {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	@media (hover: hover) and (pointer: fine) {
		.variant-tonal .split-part:hover:not(:disabled) {
			background: var(--surface-container-highest);
		}
	}

	.variant-outlined .split-part {
		background: transparent;
		color: var(--ink-primary);
		border-color: var(--border-control);
	}

	@media (hover: hover) and (pointer: fine) {
		.variant-outlined .split-part:hover:not(:disabled) {
			background: var(--state-hover);
		}
	}

	.chevron {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.2;
		stroke-linecap: round;
		stroke-linejoin: round;
		transition: transform var(--motion-spatial-fast);
	}

	.chevron.rotated {
		transform: rotate(180deg);
	}

	.split-menu {
		position: absolute;
		top: calc(100% + 6px);
		z-index: 45;
		min-width: 15.5rem;
		max-width: min(21rem, calc(100vw - 2rem));
		padding: 0.4rem;
		border-radius: var(--radius-xl);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		box-shadow: var(--shadow-floating);
		display: flex;
		flex-direction: column;
		gap: 2px;
		text-align: left;
		animation: m3e-menu-enter var(--motion-effects-default);
	}

	.split-menu.align-start {
		left: 0;
		transform-origin: top left;
	}

	.split-menu.align-end {
		right: 0;
		transform-origin: top right;
	}

	@keyframes m3e-menu-enter {
		from {
			opacity: 0;
			transform: translateY(-4px) scale(0.96);
		}
		to {
			opacity: 1;
			transform: translateY(0) scale(1);
		}
	}

	.menu-item {
		width: 100%;
		min-height: 48px;
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		justify-content: center;
		gap: 0.12rem;
		padding: 0.58rem 0.85rem;
		border: 0;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--ink-primary);
		text-align: left;
		cursor: pointer;
		touch-action: manipulation;
		transition: background-color var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.menu-item:hover:not(:disabled) {
			background: var(--surface-container-low);
		}
	}

	.menu-item:focus-visible {
		background: var(--surface-container-low);
		outline: 2px solid var(--focus-ring);
		outline-offset: -2px;
	}

	.menu-item:disabled {
		opacity: 0.45;
		cursor: not-allowed;
	}

	.menu-item-label {
		font-size: 0.9rem;
		font-weight: 600;
		line-height: 1.35;
		color: var(--ink-primary);
	}

	.menu-item-desc {
		font-size: 0.78rem;
		line-height: 1.38;
		color: var(--ink-muted);
	}

	@media (pointer: coarse), (max-width: 47.99rem) {
		.size-sm .split-leading {
			min-height: 48px;
		}
		.size-sm .split-trailing {
			min-height: 48px;
			width: 48px;
		}
	}

	@media (prefers-contrast: more) {
		.split-menu {
			border-color: var(--border-control);
		}
		.variant-tonal .split-part {
			border-color: var(--border-control);
		}
	}
</style>
