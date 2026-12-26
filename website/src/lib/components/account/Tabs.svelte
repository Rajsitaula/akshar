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
		gap: 0.15rem;
		overflow-x: auto;
		overscroll-behavior-x: contain;
		scrollbar-width: thin;
		border-bottom: 1px solid var(--border-subtle);
	}

	button {
		flex-shrink: 0;
		min-height: 44px;
		padding: 0.5rem 0.85rem;
		border: 0;
		background: transparent;
		color: var(--ink-secondary);
		font-size: 0.95rem;
		font-weight: 500;
		line-height: 1.6;
		white-space: nowrap;
		cursor: pointer;
	}

	button:hover {
		color: var(--ink-primary);
		background: var(--surface-subtle);
	}

	button[aria-selected='true'] {
		color: var(--ink-primary);
		font-weight: 700;
		box-shadow: inset 0 -3px 0 var(--accent-primary);
	}

	button:focus-visible {
		outline-offset: -3px;
	}
</style>
