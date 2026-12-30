<script lang="ts">
	import { usePreferences } from '$lib/preferences.svelte';
	import { getThemePairs, isSameThemePair } from './layoutEngine';
	import type { KeyboardTheme } from './types';

	interface Props {
		activeThemeId: string;
		onSelectTheme: (themeId: string) => void;
		onClose: () => void;
	}

	let { activeThemeId, onSelectTheme, onClose }: Props = $props();

	const prefs = usePreferences();
	const pairs = getThemePairs();

	function previewBgStyle(theme: KeyboardTheme): string {
		const base = theme.colors['--background'] ?? '#F4E6D4';
		if (theme.backgroundImage) {
			return `background-color: ${base}; background-image: url('${theme.backgroundImage}'); background-size: cover; background-position: center;`;
		}
		return `background-color: ${base};`;
	}

	function keyBorderColor(theme: KeyboardTheme): string {
		return theme.colors['--key-border'] ?? 'transparent';
	}

	function keepFocus(e: PointerEvent) {
		e.preventDefault();
	}
</script>

<div class="themes-panel" role="region" aria-label={prefs.locale === 'ne' ? 'अक्षर थिमहरू' : 'Akshar themes'}>
	<div class="panel-topbar">
		<button
			type="button"
			class="back-circle"
			onpointerdown={keepFocus}
			onclick={onClose}
			aria-label={prefs.locale === 'ne' ? 'किबोर्डमा फर्कनुहोस्' : 'Back to keyboard'}
		>
			<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
				<path d="M19 12H5M11 6l-6 6 6 6" />
			</svg>
		</button>
		<span class="panel-title" lang={prefs.locale === 'ne' ? 'ne' : 'en'}>
			{prefs.locale === 'ne' ? 'थिमहरू' : 'Themes'}
		</span>
	</div>

	<div class="themes-body">
		<div class="theme-grid">
			{#each pairs as pair (pair.day.id)}
				{@const preview = prefs.theme === 'dark' ? pair.night : pair.day}
				{@const active = isSameThemePair(activeThemeId, pair.day.id)}
				{@const keySurface = preview.colors['--surface'] ?? '#FFFFFF'}
				{@const funcSurface = preview.colors['--key-function-surface'] ?? preview.colors['--secondary-container'] ?? keySurface}
				{@const onFunc = preview.colors['--on-secondary-container'] ?? preview.colors['--on-surface'] ?? '#1B2A4A'}
				{@const spaceSurface = preview.colors['--key-space-surface'] ?? preview.colors['--surface-container-high'] ?? keySurface}
				{@const smartbarBg = preview.colors['--smartbar-background'] ?? 'transparent'}
				{@const keyInk = preview.colors['--on-surface'] ?? '#1B2A4A'}
				{@const enterBg = preview.colors['--primary'] ?? '#C8102E'}
				{@const enterInk = preview.colors['--on-primary'] ?? '#FFFFFF'}
				{@const keyBorder = keyBorderColor(preview)}
				<button
					type="button"
					class="theme-card"
					class:active
					onpointerdown={keepFocus}
					onclick={() => onSelectTheme(pair.day.id)}
					aria-pressed={active}
				>
					<div class="kb-preview" style={previewBgStyle(preview)} aria-hidden="true">
						<div class="pv-sb" style:background={smartbarBg}></div>
						<div class="pv-keys">
							<div class="pv-row">
								<span class="pv-key" style:background={keySurface} style:color={keyInk} style:border-color={keyBorder} lang="ne">क</span>
								<span class="pv-key" style:background={keySurface} style:color={keyInk} style:border-color={keyBorder} lang="ne">ख</span>
								<span class="pv-key" style:background={keySurface} style:color={keyInk} style:border-color={keyBorder} lang="ne">ग</span>
								<span class="pv-key" style:background={keySurface} style:color={keyInk} style:border-color={keyBorder} lang="ne">घ</span>
							</div>
							<div class="pv-row pv-mid">
								<span class="pv-key" style:background={keySurface} style:color={keyInk} style:border-color={keyBorder} lang="ne">ब</span>
								<span class="pv-key" style:background={keySurface} style:color={keyInk} style:border-color={keyBorder} lang="ne">म</span>
								<span class="pv-key" style:background={keySurface} style:color={keyInk} style:border-color={keyBorder} lang="ne">न</span>
							</div>
							<div class="pv-row pv-bottom">
								<span class="pv-key pv-fn" style:background={funcSurface} style:color={onFunc} style:border-color={keyBorder}></span>
								<span class="pv-key pv-space" style:background={spaceSurface} style:border-color={keyBorder}></span>
								<span class="pv-key pv-enter" style:background={enterBg} style:color={enterInk}>↵</span>
							</div>
						</div>
					</div>
					<span class="theme-name" lang={prefs.locale === 'ne' ? 'ne' : 'en'}>
						{prefs.locale === 'ne' ? pair.nameNe : pair.name}
					</span>
				</button>
			{/each}
		</div>
	</div>
</div>

<style>
	.themes-panel {
		display: flex;
		flex-direction: column;
		height: 100%;
		color: var(--kb-on-bg);
		overflow: hidden;
	}

	.panel-topbar {
		display: flex;
		align-items: center;
		gap: 10px;
		height: 48px;
		padding: 4px 10px;
		border-bottom: 1px solid var(--kb-panel-border, var(--outline-hairline));
		flex-shrink: 0;
	}

	.back-circle {
		width: 36px;
		height: 36px;
		border-radius: 9999px;
		border: 0;
		background: var(--kb-secondary-container, var(--kb-surface-solid));
		color: var(--kb-on-secondary-container, var(--kb-on-surface));
		box-shadow: none;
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
		font-size: 0.94rem;
	}

	.themes-body {
		flex: 1;
		overflow-y: auto;
		padding: 10px 12px 14px;
	}

	.theme-grid {
		display: grid;
		grid-template-columns: repeat(2, minmax(0, 1fr));
		gap: 10px;
		max-width: 560px;
		margin: 0 auto;
	}

	.theme-card {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 6px;
		padding: 6px 6px 8px;
		border-radius: var(--kb-shape-func, 16px);
		border: 1.5px solid var(--kb-panel-border, var(--outline-hairline));
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		cursor: pointer;
		transition:
			border-color var(--motion-effects-fast),
			box-shadow var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	.theme-card:active {
		transform: scale(0.98);
	}

	@media (prefers-reduced-motion: reduce) {
		.theme-card {
			transition: none;
		}
		.theme-card:active {
			transform: none;
		}
	}

	.theme-card.active {
		border-color: var(--kb-primary);
		box-shadow: 0 0 0 1.5px var(--kb-primary);
	}

	.kb-preview {
		width: 100%;
		aspect-ratio: 1080 / 760;
		border-radius: 10px;
		display: flex;
		flex-direction: column;
		border: 1px solid var(--outline-hairline, rgba(0, 0, 0, 0.08));
		overflow: hidden;
	}

	.pv-sb {
		height: 15%;
		flex-shrink: 0;
	}

	.pv-keys {
		flex: 1;
		padding: 4px 5px 5px;
		display: flex;
		flex-direction: column;
		gap: 3.5px;
		min-height: 0;
	}

	.pv-row {
		flex: 1;
		display: flex;
		gap: 3.5px;
		min-height: 0;
	}

	.pv-mid {
		padding: 0 8%;
	}

	.pv-key {
		flex: 1;
		border-radius: 5px;
		border: 0.75px solid transparent;
		display: inline-flex;
		align-items: center;
		justify-content: center;
		font-size: 0.62rem;
		font-weight: 600;
		line-height: 1;
	}

	.pv-fn {
		flex: 0.92;
		border-radius: 7px;
	}

	.pv-space {
		flex: 2.7;
		border-radius: 9999px;
	}

	.pv-enter {
		flex: 1.08;
		border-radius: 9999px;
		border-color: transparent;
		font-size: 0.58rem;
		font-weight: 700;
	}

	.theme-name {
		font-size: 0.8rem;
		font-weight: 600;
		line-height: 1.25;
		text-align: center;
	}
</style>
