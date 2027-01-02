<script lang="ts" generics="Id extends string">
	interface Props {
		tabs: { id: Id; label: string }[];
		active: Id;
		label: string;
		onselect: (id: Id) => void;
	}

	let { tabs, active, label, onselect }: Props = $props();
	let list = $state<HTMLElement | null>(null);

	// On a phone the row scrolls sideways: a tab opened from a link must not stay out of sight.
	$effect(() => {
		const tab = list?.querySelector<HTMLElement>(`#tab-${active}`);
		if (list && tab) list.scrollLeft = tab.offsetLeft - (list.clientWidth - tab.offsetWidth) / 2;
	});

	function select(index: number) {
		const next = tabs[(index + tabs.length) % tabs.length];
		onselect(next.id);
		list?.querySelector<HTMLElement>(`#tab-${next.id}`)?.focus();
	}

	function onkeydown(event: KeyboardEvent) {
		const index = tabs.findIndex((tab) => tab.id === active);
		if (event.key === 'ArrowRight') select(index + 1);
		else if (event.key === 'ArrowLeft') select(index - 1);
		else if (event.key === 'Home') select(0);
		else if (event.key === 'End') select(tabs.length - 1);
		else return;
		event.preventDefault();
	}
</script>

<div class="tabs" role="tablist" tabindex="-1" aria-label={label} bind:this={list} {onkeydown}>
	{#each tabs as tab (tab.id)}
		<button
			type="button"
			role="tab"
			id="tab-{tab.id}"
			aria-selected={tab.id === active}
			aria-controls={tab.id === active ? `panel-${tab.id}` : undefined}
			tabindex={tab.id === active ? 0 : -1}
			onclick={() => onselect(tab.id)}>{tab.label}</button
		>
	{/each}
</div>

<style>
	.tabs {
		position: relative;
		display: flex;
		gap: 0.25rem;
		overflow-x: auto;
		overscroll-behavior-x: contain;
		scrollbar-width: thin;
		padding: 0.3rem;
		border-radius: var(--radius-2xl);
		background: var(--surface-container-low);
		border: 1px solid transparent;
	}

	button {
		flex-shrink: 0;
		min-height: 48px;
		padding: 0.55rem 1.05rem;
		border: 1px solid transparent;
		border-radius: var(--radius-pill);
		background: transparent;
		color: var(--ink-secondary);
		font-size: 0.94rem;
		font-weight: 600;
		line-height: 1.4;
		white-space: nowrap;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		button:hover {
			color: var(--ink-primary);
			background: var(--surface-container);
		}
	}

	button:active {
		border-radius: var(--shape-morph-active);
	}

	button[aria-selected='true'] {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
		font-weight: 700;
	}

	button:focus-visible {
		outline-offset: -3px;
	}

	@media (prefers-contrast: more) {
		.tabs {
			border-color: var(--border-control);
		}

		button[aria-selected='true'] {
			border-color: var(--ink-primary);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		button {
			transition: none;
		}
	}
</style>
