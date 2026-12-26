<script lang="ts">
	interface Props {
		selecting: boolean;
		onToggleSelect: () => void;
		onMove: (dir: 'left' | 'right' | 'up' | 'down' | 'home' | 'end') => void;
		onAction: (action: 'selectAll' | 'copy' | 'cut' | 'paste' | 'undo' | 'redo' | 'backspace') => void;
		onClose: () => void;
	}

	let { selecting, onToggleSelect, onMove, onAction, onClose }: Props = $props();

	function keepFocus(e: PointerEvent) {
		e.preventDefault();
	}
</script>

<div class="edit-panel" role="region" aria-label="Text editing pad">
	<div class="panel-topbar">
		<button
			type="button"
			class="back-circle"
			onpointerdown={keepFocus}
			onclick={onClose}
			aria-label="Back to keyboard"
		>
			<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
				<path d="M19 12H5M11 6l-6 6 6 6" />
			</svg>
		</button>
		<span class="panel-title">Text editing</span>
		<div class="top-actions">
			<button type="button" class="mini-pill" onpointerdown={keepFocus} onclick={() => onAction('undo')}>
				Undo
			</button>
			<button type="button" class="mini-pill" onpointerdown={keepFocus} onclick={() => onAction('redo')}>
				Redo
			</button>
		</div>
	</div>

	<div class="edit-grid">
		<div class="side-col">
			<button type="button" class="pad-key" onpointerdown={keepFocus} onclick={() => onAction('selectAll')}>
				Select All
			</button>
			<button type="button" class="pad-key" onpointerdown={keepFocus} onclick={() => onAction('cut')}>
				Cut
			</button>
			<button type="button" class="pad-key" onpointerdown={keepFocus} onclick={() => onAction('copy')}>
				Copy
			</button>
			<button type="button" class="pad-key" onpointerdown={keepFocus} onclick={() => onAction('paste')}>
				Paste
			</button>
		</div>

		<div class="dpad">
			<div></div>
			<button
				type="button"
				class="pad-key arrow"
				aria-label="Move cursor up"
				onpointerdown={keepFocus}
				onclick={() => onMove('up')}
			>
				↑
			</button>
			<div></div>

			<button
				type="button"
				class="pad-key arrow"
				aria-label="Move cursor left"
				onpointerdown={keepFocus}
				onclick={() => onMove('left')}
			>
				←
			</button>
			<button
				type="button"
				class="pad-key select-btn"
				class:active={selecting}
				aria-pressed={selecting}
				onpointerdown={keepFocus}
				onclick={onToggleSelect}
			>
				Select
			</button>
			<button
				type="button"
				class="pad-key arrow"
				aria-label="Move cursor right"
				onpointerdown={keepFocus}
				onclick={() => onMove('right')}
			>
				→
			</button>

			<div></div>
			<button
				type="button"
				class="pad-key arrow"
				aria-label="Move cursor down"
				onpointerdown={keepFocus}
				onclick={() => onMove('down')}
			>
				↓
			</button>
			<div></div>
		</div>

		<div class="side-col">
			<button type="button" class="pad-key" onpointerdown={keepFocus} onclick={() => onMove('home')}>
				Home
			</button>
			<button type="button" class="pad-key" onpointerdown={keepFocus} onclick={() => onMove('end')}>
				End
			</button>
			<button
				type="button"
				class="pad-key danger"
				aria-label="Backspace"
				onpointerdown={keepFocus}
				onclick={() => onAction('backspace')}
			>
				⌫ Delete
			</button>
		</div>
	</div>
</div>

<style>
	.edit-panel {
		display: flex;
		flex-direction: column;
		height: 100%;
		color: var(--kb-on-bg);
	}

	.panel-topbar {
		display: flex;
		align-items: center;
		gap: 10px;
		height: 48px;
		padding: 4px 10px;
		border-bottom: 1px solid var(--kb-key-border);
	}

	.back-circle {
		width: 36px;
		height: 36px;
		border-radius: 50%;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		box-shadow: var(--kb-key-shadow);
		display: inline-grid;
		place-items: center;
		cursor: pointer;
	}

	.back-circle svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.panel-title {
		font-weight: 700;
		font-size: 0.92rem;
	}

	.top-actions {
		margin-left: auto;
		display: flex;
		gap: 6px;
	}

	.mini-pill {
		padding: 5px 12px;
		border-radius: 999px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.78rem;
		font-weight: 600;
		cursor: pointer;
	}

	.edit-grid {
		flex: 1;
		max-width: 720px;
		width: 100%;
		margin: 0 auto;
		padding: 12px;
		display: grid;
		grid-template-columns: 1fr 1.6fr 1fr;
		gap: 10px;
		align-items: stretch;
	}

	.side-col {
		display: flex;
		flex-direction: column;
		gap: 7px;
	}

	.dpad {
		display: grid;
		grid-template-columns: repeat(3, 1fr);
		grid-template-rows: repeat(3, 1fr);
		gap: 7px;
	}

	.pad-key {
		flex: 1;
		min-height: 36px;
		border-radius: 10px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		box-shadow: var(--kb-key-shadow);
		font-size: 0.86rem;
		font-weight: 600;
		cursor: pointer;
		display: inline-grid;
		place-items: center;
	}

	.pad-key:hover {
		background: var(--kb-surface-pressed);
	}

	.pad-key.arrow {
		font-size: 1.2rem;
	}

	.pad-key.select-btn.active {
		background: var(--kb-primary);
		color: var(--kb-on-primary);
		border-color: var(--kb-primary);
	}

	.pad-key.danger {
		color: var(--kb-primary);
	}
</style>
