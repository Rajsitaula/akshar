<script lang="ts">
	import FlagBadge from './FlagBadge.svelte';
	import { getAllSubtypesOrdered, type AksharLayoutId } from './layoutEngine';

	interface Props {
		activeLayoutId: string;
		onSelect: (layoutId: AksharLayoutId) => void;
		onClose: () => void;
	}

	let { activeLayoutId, onSelect, onClose }: Props = $props();
	const subtypes = getAllSubtypesOrdered();

	function cleanName(pickerName: string, badge: string): string {
		const stripped = pickerName.startsWith(badge) ? pickerName.slice(badge.length) : pickerName;
		return stripped.trim();
	}

	function keepFocus(e: PointerEvent) {
		e.preventDefault();
	}
</script>

<!-- svelte-ignore a11y_no_static_element_interactions -->
<div
	class="picker-backdrop"
	onpointerdown={(e) => {
		if (e.target === e.currentTarget) {
			e.preventDefault();
			onClose();
		}
	}}
>
	<div
		class="picker-popover"
		role="dialog"
		aria-label="Choose Akshar keyboard layout"
		tabindex="-1"
		onkeydown={(e) => {
			if (e.key === 'Escape') {
				e.preventDefault();
				onClose();
			}
		}}
	>
		<div class="picker-head">
			<strong>Choose layout (6)</strong>
			<span class="picker-tip">Tap flag to cycle · Hold for list</span>
		</div>

		<div class="picker-list" role="listbox" aria-label="Akshar keyboard layouts">
			{#each subtypes as st (st.layout)}
				{@const active = st.layout === activeLayoutId}
				<button
					type="button"
					role="option"
					aria-selected={active}
					class="picker-row"
					class:active
					onpointerdown={keepFocus}
					onclick={() => {
						onSelect(st.layout as AksharLayoutId);
						onClose();
					}}
				>
					<span class="flag-col">
						<FlagBadge layoutId={st.layout} size="sm" />
					</span>
					<span class="text-col">
						<span class="name" lang="ne">{cleanName(st.pickerName, st.badge)}</span>
						{#if st.subtitle}
							<span class="sub">{st.subtitle}</span>
						{:else}
							<span class="sub">Standard QWERTY · English (US)</span>
						{/if}
					</span>
					{#if active}
						<span class="check" aria-hidden="true">✓</span>
					{/if}
				</button>
			{/each}
		</div>
	</div>
</div>

<style>
	.picker-backdrop {
		position: absolute;
		inset: 0;
		z-index: 30;
		background: rgba(18, 27, 46, 0.28);
		display: flex;
		align-items: flex-start;
		justify-content: flex-end;
		padding: 46px 10px 10px;
	}

	.picker-popover {
		width: min(360px, calc(100% - 8px));
		max-height: calc(100% - 8px);
		overflow-y: auto;
		border-radius: 14px;
		background: var(--kb-popup-bg);
		color: var(--kb-on-surface);
		border: 1px solid var(--kb-key-border);
		box-shadow: 0 12px 30px rgba(18, 27, 46, 0.25);
		padding: 8px;
	}

	.picker-head {
		display: flex;
		align-items: baseline;
		justify-content: space-between;
		gap: 8px;
		padding: 4px 8px 8px;
		border-bottom: 1px solid var(--kb-key-border);
		margin-bottom: 6px;
	}

	.picker-head strong {
		font-size: 0.86rem;
	}

	.picker-tip {
		font-size: 0.72rem;
		color: var(--kb-on-surface-variant);
	}

	.picker-list {
		display: flex;
		flex-direction: column;
		gap: 4px;
	}

	.picker-row {
		display: flex;
		align-items: center;
		gap: 10px;
		width: 100%;
		padding: 7px 9px;
		border-radius: 10px;
		border: 1px solid transparent;
		background: transparent;
		color: var(--kb-on-surface);
		text-align: left;
		cursor: pointer;
	}

	.picker-row:hover {
		background: var(--kb-popup-focus);
	}

	.picker-row.active {
		background: var(--kb-auto-commit-bg);
		border-color: var(--kb-primary);
	}

	.flag-col {
		width: 44px;
		display: inline-flex;
		align-items: center;
		justify-content: center;
		flex-shrink: 0;
	}

	.text-col {
		display: flex;
		flex-direction: column;
		min-width: 0;
		flex: 1;
	}

	.name {
		font-size: 0.85rem;
		font-weight: 700;
		line-height: 1.25;
	}

	.sub {
		font-size: 0.72rem;
		color: var(--kb-on-surface-variant);
		line-height: 1.25;
	}

	.check {
		color: var(--kb-primary);
		font-weight: 800;
		font-size: 0.95rem;
	}
</style>
