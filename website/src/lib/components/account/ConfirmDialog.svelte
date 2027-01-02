<script lang="ts">
	import type { Snippet } from 'svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		open: boolean;
		title: string;
		confirmLabel: string;
		busy?: boolean;
		disabled?: boolean;
		onconfirm: () => void;
		children: Snippet;
	}

	let {
		open = $bindable(),
		title,
		confirmLabel,
		busy = false,
		disabled = false,
		onconfirm,
		children
	}: Props = $props();
	const prefs = usePreferences();
	const titleId = $props.id();
	let dialog = $state<HTMLDialogElement | null>(null);

	// A native modal dialog keeps focus inside, closes on Escape and returns focus by itself.
	$effect(() => {
		if (open && dialog && !dialog.open) dialog.showModal();
		if (!open && dialog?.open) dialog.close();
	});
</script>

<dialog bind:this={dialog} aria-labelledby={titleId} onclose={() => (open = false)}>
	<h2 id={titleId}>{title}</h2>
	<div class="stack-sm">{@render children()}</div>
	<div class="actions">
		<button type="button" class="btn btn-tonal" onclick={() => (open = false)}>
			{pickText(prefs.locale, 'Cancel', 'रद्द गर्नुहोस्')}
		</button>
		<button type="button" class="btn btn-primary" disabled={busy || disabled} onclick={onconfirm}>
			{confirmLabel}
		</button>
	</div>
</dialog>

<style>
	dialog {
		width: min(32rem, calc(100% - 2rem));
		max-height: calc(100dvh - 2rem);
		overflow-y: auto;
		overscroll-behavior: contain;
		padding: 1.5rem;
		border: 1px solid transparent;
		border-radius: var(--radius-2xl);
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		box-shadow: var(--shadow-floating);
	}

	dialog::backdrop {
		background: var(--surface-scrim);
	}

	h2 {
		font-size: var(--type-h3);
		margin-bottom: 0.75rem;
	}

	.actions {
		display: flex;
		flex-wrap: wrap;
		justify-content: flex-end;
		gap: 0.65rem;
		margin-top: 1.35rem;
	}

	@media (prefers-contrast: more) {
		dialog {
			border-color: var(--border-control);
		}
	}
</style>
