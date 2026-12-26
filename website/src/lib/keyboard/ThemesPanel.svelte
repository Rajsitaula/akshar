<script lang="ts">
	import { keyboardThemes } from './data';
	import type { KeyboardTheme } from './types';

	interface Props {
		activeThemeId: string;
		isAutoTheme: boolean;
		onSelectTheme: (themeId: string) => void;
		onResetAuto: () => void;
		onClose: () => void;
	}

	let { activeThemeId, isAutoTheme, onSelectTheme, onResetAuto, onClose }: Props = $props();

	const plainThemes = keyboardThemes.themes.filter((t) => t.group === 'plain');
	const pictureThemes = keyboardThemes.themes.filter((t) => t.group === 'picture');
	const classicThemes = keyboardThemes.themes.filter((t) => t.group === 'classic');

	function swatchBg(theme: KeyboardTheme): string {
		const base = theme.colors['--background'] ?? '#EFEAE2';
		if (theme.backgroundImage) {
			return `background-color: ${base}; background-image: url('${theme.backgroundImage}'); background-size: cover; background-position: center;`;
		}
		return `background-color: ${base};`;
	}

	function keepFocus(e: PointerEvent) {
		e.preventDefault();
	}
</script>

<div class="themes-panel" role="region" aria-label="Akshar keyboard themes">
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
		<span class="panel-title">Akshar Themes ({keyboardThemes.themes.length})</span>
		{#if !isAutoTheme}
			<button type="button" class="auto-btn" onpointerdown={keepFocus} onclick={onResetAuto}>
				Follow site Light/Dark
			</button>
		{/if}
	</div>

	<div class="themes-body">
		<section class="theme-group">
			<h3>Akshar Signature</h3>
			<div class="theme-grid">
				{#each plainThemes as theme (theme.id)}
					{@const active = theme.id === activeThemeId}
					<button
						type="button"
						class="theme-card"
						class:active
						onpointerdown={keepFocus}
						onclick={() => onSelectTheme(theme.id)}
						aria-pressed={active}
					>
						<div class="swatch" style={swatchBg(theme)}>
							<span class="mini-key" style:background={theme.colors['--surface']}></span>
							<span class="mini-key" style:background={theme.colors['--surface']}></span>
							<span class="mini-key enter" style:background={theme.colors['--primary']}></span>
						</div>
						<span class="theme-name">{theme.label.replace(/^Akshar /, '')}</span>
					</button>
				{/each}
			</div>
		</section>

		<section class="theme-group">
			<h3>Nepal Picture Themes</h3>
			<div class="theme-grid">
				{#each pictureThemes as theme (theme.id)}
					{@const active = theme.id === activeThemeId}
					<button
						type="button"
						class="theme-card"
						class:active
						onpointerdown={keepFocus}
						onclick={() => onSelectTheme(theme.id)}
						aria-pressed={active}
					>
						<div class="swatch" style={swatchBg(theme)}>
							<span class="mini-key" style:background={theme.colors['--surface']}></span>
							<span class="mini-key" style:background={theme.colors['--surface']}></span>
							<span class="mini-key enter" style:background={theme.colors['--primary']}></span>
						</div>
						<span class="theme-name">{theme.label.replace(/^Akshar /, '')}</span>
					</button>
				{/each}
			</div>
		</section>

		<section class="theme-group">
			<h3>Classic Day &amp; Night</h3>
			<div class="theme-grid">
				{#each classicThemes as theme (theme.id)}
					{@const active = theme.id === activeThemeId}
					<button
						type="button"
						class="theme-card"
						class:active
						onpointerdown={keepFocus}
						onclick={() => onSelectTheme(theme.id)}
						aria-pressed={active}
					>
						<div class="swatch" style={swatchBg(theme)}>
							<span class="mini-key" style:background={theme.colors['--surface']}></span>
							<span class="mini-key" style:background={theme.colors['--surface']}></span>
							<span class="mini-key enter" style:background={theme.colors['--primary']}></span>
						</div>
						<span class="theme-name">{theme.label.replace(/^Akshar /, '')}</span>
					</button>
				{/each}
			</div>
		</section>

		<p class="material-note">
			Material You dynamic wallpaper themes (6 variants) follow your Android phone's wallpaper and are available in the Android app.
		</p>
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

	.auto-btn {
		margin-left: auto;
		padding: 5px 11px;
		border-radius: 999px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.76rem;
		font-weight: 600;
		cursor: pointer;
	}

	.themes-body {
		flex: 1;
		overflow-y: auto;
		padding: 7px 12px 10px;
		display: flex;
		flex-direction: column;
		gap: 8px;
	}

	.theme-group h3 {
		font-family: var(--font-ui);
		font-size: 0.74rem;
		font-weight: 700;
		color: var(--kb-on-surface-variant);
		margin: 0 0 4px;
	}

	.theme-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(128px, 1fr));
		gap: 6px;
	}

	.theme-card {
		display: flex;
		flex-direction: column;
		gap: 4px;
		padding: 5px;
		border-radius: 10px;
		border: 1.5px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		text-align: left;
		cursor: pointer;
	}

	.theme-card.active {
		border-color: var(--kb-primary);
		box-shadow: 0 0 0 1.5px var(--kb-primary);
	}

	.swatch {
		height: 26px;
		border-radius: 6px;
		padding: 4px;
		display: flex;
		align-items: flex-end;
		gap: 3px;
		border: 1px solid rgba(0, 0, 0, 0.08);
	}

	.mini-key {
		height: 10px;
		flex: 1;
		border-radius: 3px;
		box-shadow: 0 1px 1px rgba(0, 0, 0, 0.2);
	}

	.mini-key.enter {
		flex: 0.7;
	}

	.theme-name {
		font-size: 0.76rem;
		font-weight: 600;
		line-height: 1.2;
	}

	.material-note {
		margin: 0;
		font-size: 0.76rem;
		color: var(--kb-on-surface-variant);
	}
</style>
