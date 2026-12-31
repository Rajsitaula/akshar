<script lang="ts">
	import { replaceSample } from '$lib/sampleText';
	import { STYLISH_TEXT_STYLES } from './engineBridge';

	interface Props {
		initialTab?: 'settings' | 'clipboard';
		onOpenThemes: () => void;
		showKeyPressPopup: boolean;
		showNumberRow: boolean;
		preetiIkarReorder: boolean;
		hardwareKeyMapping: boolean;
		mobileVirtualOnly: boolean;
		clipboardItems: string[];
		composerText: string;
		onToggleKeyPressPopup: () => void;
		onToggleNumberRow: () => void;
		onTogglePreetiIkar: () => void;
		onToggleHardwareMapping: () => void;
		onToggleMobileVirtual: () => void;
		onInsert: (text: string) => void;
		onClearClipboard: () => void;
		onResetDemo: () => void;
		onClose: () => void;
	}

	let {
		initialTab = 'settings',
		onOpenThemes,
		showKeyPressPopup,
		showNumberRow,
		preetiIkarReorder,
		hardwareKeyMapping,
		mobileVirtualOnly,
		clipboardItems,
		composerText,
		onToggleKeyPressPopup,
		onToggleNumberRow,
		onTogglePreetiIkar,
		onToggleHardwareMapping,
		onToggleMobileVirtual,
		onInsert,
		onClearClipboard,
		onResetDemo,
		onClose
	}: Props = $props();

	type Tab = 'settings' | 'clipboard' | 'stylish' | 'android';
	// The panel is made anew each time it opens.
	// svelte-ignore state_referenced_locally
	let activeTab = $state<Tab>(initialTab);
	let stylishInput = $state('Project Akshar');
	let stylishIsSample = true;

	function keepFocus(e: PointerEvent) {
		const target = e.target as HTMLElement | null;
		if (target && target.tagName === 'INPUT') return;
		e.preventDefault();
	}
</script>

<div class="qa-panel" role="region" aria-label="Quick actions and keyboard settings">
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

		<div class="tab-strip" role="tablist">
			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'settings'}
				class="tool-tab"
				class:active={activeTab === 'settings'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'settings')}
			>
				Quick Settings
			</button>
			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'clipboard'}
				class="tool-tab"
				class:active={activeTab === 'clipboard'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'clipboard')}
			>
				Clipboard ({clipboardItems.length})
			</button>
			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'stylish'}
				class="tool-tab"
				class:active={activeTab === 'stylish'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'stylish')}
			>
				Stylish Text
			</button>
			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'android'}
				class="tool-tab"
				class:active={activeTab === 'android'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'android')}
			>
				Android Only
			</button>
		</div>
	</div>

	<div class="qa-body">
		{#if activeTab === 'settings'}
			<div class="settings-grid">
				<button type="button" class="toggle-card" onpointerdown={keepFocus} onclick={onOpenThemes}>
					<strong>Themes</strong>
					<span>14 day &amp; night themes</span>
				</button>

				<button
					type="button"
					class="toggle-card"
					class:on={showKeyPressPopup}
					aria-pressed={showKeyPressPopup}
					onpointerdown={keepFocus}
					onclick={onToggleKeyPressPopup}
				>
					<div class="toggle-head">
						<strong>Key press popup</strong>
						<span class="state-pill" class:on={showKeyPressPopup}>
							{showKeyPressPopup ? 'On' : 'Off'}
						</span>
					</div>
					<span>{showKeyPressPopup ? 'Compact preview bubble on key tap' : 'Off by default (faster, cleaner typing)'}</span>
				</button>

				<button
					type="button"
					class="toggle-card"
					class:on={showNumberRow}
					aria-pressed={showNumberRow}
					onpointerdown={keepFocus}
					onclick={onToggleNumberRow}
				>
					<div class="toggle-head">
						<strong>Number row</strong>
						<span class="state-pill" class:on={showNumberRow}>
							{showNumberRow ? 'On' : 'Off'}
						</span>
					</div>
					<span>{showNumberRow ? 'Shown (१-० / 1-0)' : 'Hidden (long-press top row)'}</span>
				</button>

				<button
					type="button"
					class="toggle-card"
					class:on={preetiIkarReorder}
					aria-pressed={preetiIkarReorder}
					onpointerdown={keepFocus}
					onclick={onTogglePreetiIkar}
				>
					<div class="toggle-head">
						<strong>Preeti ikar reorder</strong>
						<span class="state-pill" class:on={preetiIkarReorder}>
							{preetiIkarReorder ? 'On' : 'Off'}
						</span>
					</div>
					<span>{preetiIkarReorder ? 'On (ि before consonant on Bakaman)' : 'Off (logical Unicode order)'}</span>
				</button>

				<button
					type="button"
					class="toggle-card"
					class:on={hardwareKeyMapping}
					aria-pressed={hardwareKeyMapping}
					onpointerdown={keepFocus}
					onclick={onToggleHardwareMapping}
				>
					<div class="toggle-head">
						<strong>Physical keyboard mapping</strong>
						<span class="state-pill" class:on={hardwareKeyMapping}>
							{hardwareKeyMapping ? 'On' : 'Off'}
						</span>
					</div>
					<span>{hardwareKeyMapping ? 'Maps hardware keys to active layout' : 'Native OS typing in direct layouts'}</span>
				</button>

				<button
					type="button"
					class="toggle-card"
					class:on={mobileVirtualOnly}
					aria-pressed={mobileVirtualOnly}
					onpointerdown={keepFocus}
					onclick={onToggleMobileVirtual}
				>
					<div class="toggle-head">
						<strong>Mobile input mode</strong>
						<span class="state-pill" class:on={mobileVirtualOnly}>
							{mobileVirtualOnly ? 'On' : 'Off'}
						</span>
					</div>
					<span>{mobileVirtualOnly ? 'Virtual Akshar only (inputmode="none")' : 'Allow phone OS keyboard'}</span>
				</button>

				<button
					type="button"
					class="toggle-card reset"
					onpointerdown={keepFocus}
					onclick={onResetDemo}
				>
					<strong>Reset demo composer</strong>
					<span>Clear text and restore defaults</span>
				</button>
			</div>
		{:else if activeTab === 'clipboard'}
			<div class="clip-wrap">
				<div class="clip-header">
					<p class="note">
						Page-local demo clipboard only. Akshar never reads your system clipboard without an explicit Paste click.
					</p>
					{#if clipboardItems.length > 0}
						<button type="button" class="mini-pill" onpointerdown={keepFocus} onclick={onClearClipboard}>
							Clear history
						</button>
					{/if}
				</div>
				{#if clipboardItems.length === 0}
					<p class="empty-msg">Use Copy or Cut inside Text Editing or the composer bar to add items here.</p>
				{:else}
					<div class="clip-list">
						{#each clipboardItems as item, idx (`${idx}-${item}`)}
							<button
								type="button"
								class="clip-item"
								onpointerdown={keepFocus}
								onclick={() => onInsert(item)}
							>
								{item}
							</button>
						{/each}
					</div>
				{/if}
			</div>
		{:else if activeTab === 'stylish'}
			<div class="stylish-wrap">
				<div class="stylish-head">
					<input
						type="text"
						class="tool-input"
						bind:value={stylishInput}
						use:replaceSample={() => stylishIsSample}
						oninput={() => (stylishIsSample = false)}
						placeholder="Enter Latin text to style…"
						aria-label="Latin text for stylish Unicode preview"
					/>
					{#if composerText.trim()}
						<button
							type="button"
							class="mini-pill"
							onpointerdown={keepFocus}
							onclick={() => {
								stylishInput = composerText.trim();
								stylishIsSample = false;
							}}
						>
							Use composer text
						</button>
					{/if}
				</div>
				<p class="warn-note">
					Accessibility note: decorative Unicode math characters can be misread by screen readers. Use sparingly.
				</p>
				<div class="stylish-grid">
					{#each STYLISH_TEXT_STYLES as st (st.id)}
						{@const out = st.transform(stylishInput || 'Akshar')}
						<button
							type="button"
							class="style-chip"
							onpointerdown={keepFocus}
							onclick={() => onInsert(out)}
						>
							<span class="st-name">{st.name}</span>
							<span class="st-out">{out}</span>
						</button>
					{/each}
				</div>
			</div>
		{:else}
			<div class="android-only">
				<p class="note">
					These features depend on Android's InputMethodService and are available in the Akshar Android app rather than a web page:
				</p>
				<div class="android-tags">
					<span>Floating keyboard</span>
					<span>One-handed mode</span>
					<span>Keyboard height resize</span>
					<span>Shrota on-device voice typing</span>
					<span>Your own photo theme</span>
					<span>Typing into every app</span>
				</div>
				<a href="/download" class="download-link">Compare Android editions</a>
			</div>
		{/if}
	</div>
</div>

<style>
	.qa-panel {
		display: flex;
		flex-direction: column;
		height: 100%;
		color: var(--kb-on-bg);
		overflow: hidden;
	}

	.panel-topbar {
		display: flex;
		align-items: center;
		gap: 8px;
		height: 48px;
		padding: 4px 10px;
		border-bottom: 1px solid var(--kb-key-border);
		flex-shrink: 0;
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
		flex-shrink: 0;
	}

	.back-circle svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.tab-strip {
		display: flex;
		gap: 6px;
		overflow-x: auto;
		scrollbar-width: none;
		flex: 1;
	}

	.tab-strip::-webkit-scrollbar {
		display: none;
	}

	.tool-tab {
		padding: 6px 12px;
		border-radius: var(--shape-morph-active);
		border: 0;
		background: transparent;
		color: var(--kb-on-bg);
		font-size: 0.84rem;
		font-weight: 600;
		white-space: nowrap;
		cursor: pointer;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	.tool-tab:hover:not(.active) {
		background: var(--kb-surface-pressed);
	}

	.tool-tab:active {
		transform: scale(0.97);
	}

	.tool-tab.active {
		border-radius: var(--radius-pill);
		background: var(--kb-primary);
		color: var(--kb-on-primary);
	}

	.qa-body {
		flex: 1;
		overflow-y: auto;
		padding: 10px 12px;
	}

	.settings-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
		gap: 8px;
		max-width: 960px;
		margin: 0 auto;
	}

	.toggle-card {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 4px;
		padding: 10px 13px;
		border-radius: var(--shape-morph-active);
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		text-align: left;
		cursor: pointer;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			border-color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	.toggle-card:active {
		transform: scale(0.98);
	}

	.toggle-head {
		width: 100%;
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 8px;
	}

	.state-pill {
		font-size: 0.68rem;
		font-weight: 700;
		padding: 2px 9px;
		border-radius: var(--radius-pill);
		background: var(--kb-bg);
		color: var(--kb-on-surface-variant);
		flex-shrink: 0;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast);
	}

	.state-pill.on {
		background: var(--kb-primary);
		color: var(--kb-on-primary);
	}

	.toggle-card.on {
		border-radius: var(--radius-lg);
		border-color: var(--kb-primary);
		background: var(--kb-auto-commit-bg);
	}

	.toggle-card strong {
		font-size: 0.86rem;
	}

	.toggle-card span {
		font-size: 0.75rem;
		color: var(--kb-on-surface-variant);
	}

	.clip-wrap,
	.stylish-wrap,
	.android-only {
		max-width: 820px;
		margin: 0 auto;
		display: flex;
		flex-direction: column;
		gap: 8px;
	}

	.clip-header,
	.stylish-head {
		display: flex;
		align-items: center;
		gap: 8px;
		flex-wrap: wrap;
	}

	.tool-input {
		flex: 1;
		min-width: 180px;
		padding: 6px 10px;
		border-radius: 8px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.88rem;
	}

	.mini-pill {
		padding: 5px 11px;
		border-radius: 999px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.76rem;
		font-weight: 600;
		cursor: pointer;
	}

	.note,
	.empty-msg {
		margin: 0;
		font-size: 0.8rem;
		color: var(--kb-on-surface-variant);
	}

	.warn-note {
		margin: 0;
		font-size: 0.76rem;
		color: var(--kb-primary);
	}

	.clip-list {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
		gap: 6px;
	}

	.clip-item {
		padding: 8px 10px;
		border-radius: 9px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		text-align: left;
		font-size: 0.84rem;
		cursor: pointer;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.stylish-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(175px, 1fr));
		gap: 6px;
	}

	.style-chip {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 2px;
		padding: 7px 10px;
		border-radius: 9px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		cursor: pointer;
	}

	.st-name {
		font-size: 0.7rem;
		color: var(--kb-on-surface-variant);
	}

	.st-out {
		font-size: 0.94rem;
	}

	.android-tags {
		display: flex;
		flex-wrap: wrap;
		gap: 6px;
	}

	.android-tags span {
		padding: 5px 11px;
		border-radius: 999px;
		background: var(--kb-surface-solid);
		border: 1px solid var(--kb-key-border);
		font-size: 0.8rem;
		color: var(--kb-on-surface);
	}

	.download-link {
		align-self: flex-start;
		font-size: 0.86rem;
		font-weight: 700;
		color: var(--kb-primary);
	}
</style>
