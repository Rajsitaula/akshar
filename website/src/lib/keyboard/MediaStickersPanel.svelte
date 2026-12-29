<script lang="ts">
	import { onMount } from 'svelte';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';
	import { EMOJI_CATALOG_URL, artTextCatalog, stickerCatalog } from './data';
	import type { ArtTextSticker, EmojiCatalog, StickerItem } from './types';

	interface Props {
		initialTab?: 'emoji' | 'stickers' | 'art' | 'studio';
		onInsert: (text: string) => void;
		onClose: () => void;
	}

	let { initialTab = 'emoji', onInsert, onClose }: Props = $props();

	type MediaTab = 'emoji' | 'stickers' | 'art' | 'studio';
	let activeTab = $state<MediaTab>('emoji');
	$effect(() => {
		activeTab = initialTab;
	});

	// Lazy-loaded emoji catalog (NEVER fetched until Emoji tab opens!)
	let emojiCatalog = $state<EmojiCatalog | null>(null);
	let emojiLoading = $state(false);
	let emojiError = $state<string | null>(null);
	let activeEmojiGroup = $state(0);
	let emojiQuery = $state('');

	async function ensureEmojiLoaded() {
		if (emojiCatalog || emojiLoading) return;
		emojiLoading = true;
		emojiError = null;
		try {
			const res = await fetch(EMOJI_CATALOG_URL);
			if (!res.ok) throw new Error(`HTTP ${res.status}`);
			emojiCatalog = (await res.json()) as EmojiCatalog;
		} catch {
			emojiError = 'Could not load emoji catalog.';
		} finally {
			emojiLoading = false;
		}
	}

	$effect(() => {
		if (activeTab === 'emoji') {
			void ensureEmojiLoaded();
		}
	});

	const visibleEmojis = $derived.by(() => {
		if (!emojiCatalog) return [];
		const q = emojiQuery.trim().toLowerCase();
		if (!q) {
			return emojiCatalog.groups[activeEmojiGroup]?.emojis ?? [];
		}
		const matches = [];
		for (const group of emojiCatalog.groups) {
			for (const entry of group.emojis) {
				const [char, name, kw] = entry;
				const ne = emojiCatalog.nepali[char];
				const hay = `${name} ${kw} ${ne ? ne.join(' ') : ''}`.toLowerCase();
				if (hay.includes(q)) {
					matches.push(entry);
					if (matches.length >= 96) return matches;
				}
			}
		}
		return matches;
	});

	// Stickers state
	let stickerFilter = $state<string>('all');
	let selectedSticker = $state<StickerItem | null>(null);
	let coupleFrame = $state<0 | 1>(0);

	onMount(() => {
		const reduced =
			typeof window !== 'undefined' &&
			window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
		if (reduced) return;
		const timer = setInterval(() => {
			coupleFrame = coupleFrame === 0 ? 1 : 0;
		}, 1200);
		return () => clearInterval(timer);
	});

	const styleMap = new Map(stickerCatalog.styles.map((s) => [s.id, s]));
	const artPaletteMap = new Map(artTextCatalog.palettes.map((p) => [p.id, p]));

	const filteredStickers = $derived.by(() => {
		if (stickerFilter === 'all') return stickerCatalog.stickers;
		if (stickerFilter === 'momo_couple') {
			return stickerCatalog.stickers.filter((s) => s.pack === 'akshar_momo_couple_v1');
		}
		return stickerCatalog.stickers.filter((s) => s.category === stickerFilter);
	});

	// Art text state
	let artFilter = $state<string>('all');
	let selectedArt = $state<ArtTextSticker | null>(null);

	const filteredArt = $derived(
		artFilter === 'all'
			? artTextCatalog.stickers
			: artTextCatalog.stickers.filter((s) => s.category === artFilter)
	);

	// Emoji Studio (Experimental)
	const STUDIO_EMOJIS = ['😊', '😂', '🥰', '😎', '🙏', '🔥', '❤️', '🥟', '☕', '🏔️', '🎉', '✨', '🐼', '🌸', '🇳🇵', '⚡'];
	const BLEND_STYLES = [
		{ id: 'overlap', label: 'Overlap' },
		{ id: 'crown', label: 'Crown' },
		{ id: 'orbit', label: 'Orbit' },
		{ id: 'badge', label: 'Badge' },
		{ id: 'split', label: 'Duo' }
	] as const;

	let studioLeft = $state('🥟');
	let studioRight = $state('❤️');
	let studioStyle = $state<(typeof BLEND_STYLES)[number]['id']>('overlap');

	function keepFocus(e: PointerEvent) {
		const target = e.target as HTMLElement | null;
		if (target && target.tagName === 'INPUT') return;
		e.preventDefault();
	}

	async function downloadStickerPng(item: StickerItem) {
		try {
			const style = styleMap.get(item.style);
			const canvas = document.createElement('canvas');
			canvas.width = 512;
			canvas.height = 512;
			const ctx = canvas.getContext('2d');
			if (!ctx) return;

			const grad = ctx.createLinearGradient(0, 0, 0, 512);
			grad.addColorStop(0, style?.bgTop ?? '#9b1b30');
			grad.addColorStop(1, style?.bgBottom ?? '#6b0f21');
			ctx.fillStyle = grad;
			ctx.beginPath();
			ctx.roundRect(16, 16, 480, 480, 48);
			ctx.fill();
			ctx.lineWidth = 8;
			ctx.strokeStyle = style?.border ?? '#f4c46b';
			ctx.stroke();

			const img = new Image();
			img.crossOrigin = 'anonymous';
			await new Promise<void>((resolve, reject) => {
				img.onload = () => resolve();
				img.onerror = reject;
				img.src = item.svg;
			});
			ctx.drawImage(img, 106, 46, 300, 300);

			ctx.fillStyle = style?.text ?? '#ffffff';
			ctx.font = 'bold 48px "Poppins", "Noto Sans Devanagari", sans-serif';
			ctx.textAlign = 'center';
			ctx.fillText(item.text, 256, 412, 440);

			ctx.fillStyle = style?.subtitle ?? '#f9e4b7';
			ctx.font = 'bold 22px system-ui, sans-serif';
			ctx.fillText(item.subtitle, 256, 456, 440);

			const link = document.createElement('a');
			link.download = `akshar-${item.id}.png`;
			link.href = canvas.toDataURL('image/png');
			link.click();
		} catch {
			// Fallback silently if canvas tainted
		}
	}

	function downloadArtPng(item: ArtTextSticker) {
		const pal = artPaletteMap.get(item.palette);
		const canvas = document.createElement('canvas');
		canvas.width = 512;
		canvas.height = 256;
		const ctx = canvas.getContext('2d');
		if (!ctx) return;

		ctx.translate(256, 136);
		ctx.rotate((item.tiltDeg * Math.PI) / 180);
		ctx.font = '800 68px "Poppins", "Noto Sans Devanagari", sans-serif';
		ctx.textAlign = 'center';
		ctx.textBaseline = 'middle';

		ctx.fillStyle = pal?.extrusion ?? '#6a0f24';
		ctx.fillText(item.text, 6, 8, 460);

		ctx.lineWidth = 10;
		ctx.strokeStyle = pal?.outline ?? '#33111a';
		ctx.strokeText(item.text, 0, 0, 460);

		const grad = ctx.createLinearGradient(0, -40, 0, 40);
		grad.addColorStop(0, pal?.fillTop ?? '#ffd166');
		grad.addColorStop(1, pal?.fillBottom ?? '#e63946');
		ctx.fillStyle = grad;
		ctx.fillText(item.text, 0, 0, 460);

		const link = document.createElement('a');
		link.download = `akshar-${item.id}.png`;
		link.href = canvas.toDataURL('image/png');
		link.click();
	}

	function downloadStudioPng() {
		const canvas = document.createElement('canvas');
		canvas.width = 512;
		canvas.height = 512;
		const ctx = canvas.getContext('2d');
		if (!ctx) return;
		ctx.fillStyle = '#faf6f0';
		ctx.beginPath();
		ctx.roundRect(16, 16, 480, 480, 48);
		ctx.fill();
		ctx.textAlign = 'center';
		ctx.textBaseline = 'middle';
		if (studioStyle === 'crown') {
			ctx.font = '210px sans-serif';
			ctx.fillText(studioLeft, 256, 300);
			ctx.font = '120px sans-serif';
			ctx.fillText(studioRight, 256, 130);
		} else if (studioStyle === 'badge') {
			ctx.font = '230px sans-serif';
			ctx.fillText(studioLeft, 236, 260);
			ctx.font = '110px sans-serif';
			ctx.fillText(studioRight, 355, 355);
		} else if (studioStyle === 'orbit') {
			ctx.font = '200px sans-serif';
			ctx.fillText(studioLeft, 256, 268);
			ctx.font = '72px sans-serif';
			ctx.fillText(studioRight, 115, 130);
			ctx.fillText(studioRight, 395, 130);
			ctx.fillText(studioRight, 385, 390);
		} else if (studioStyle === 'split') {
			ctx.font = '175px sans-serif';
			ctx.fillText(studioLeft, 170, 265);
			ctx.fillText(studioRight, 342, 265);
		} else {
			ctx.font = '210px sans-serif';
			ctx.fillText(studioLeft, 224, 275);
			ctx.font = '150px sans-serif';
			ctx.fillText(studioRight, 326, 210);
		}
		const link = document.createElement('a');
		link.download = 'akshar-emoji-studio.png';
		link.href = canvas.toDataURL('image/png');
		link.click();
	}
</script>

<div class="media-panel" role="region" aria-label="Emoji and Stickers">
	<div class="media-topbar">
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
				aria-selected={activeTab === 'emoji'}
				class="tool-tab"
				class:active={activeTab === 'emoji'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'emoji')}
			>
				Emoji
			</button>
			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'stickers'}
				class="tool-tab"
				class:active={activeTab === 'stickers'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'stickers')}
			>
				Stickers (36)
			</button>
			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'art'}
				class="tool-tab"
				class:active={activeTab === 'art'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'art')}
			>
				Art Text (116)
			</button>
			<button
				type="button"
				role="tab"
				aria-selected={activeTab === 'studio'}
				class="tool-tab"
				class:active={activeTab === 'studio'}
				onpointerdown={keepFocus}
				onclick={() => (activeTab = 'studio')}
			>
				Emoji Studio <span class="exp-pill">Experimental</span>
			</button>
		</div>
	</div>

	<div class="media-body">
		{#if activeTab === 'emoji'}
			<div class="emoji-bar">
				<input
					type="search"
					class="tool-input"
					bind:value={emojiQuery}
					placeholder="Search emoji in Nepali, Romanized, or English (e.g. namaste, momo, maya)…"
					aria-label="Search emoji"
				/>
				{#if emojiCatalog && !emojiQuery.trim()}
					<div class="cat-strip">
						{#each emojiCatalog.groups as group, idx (group.id)}
							<button
								type="button"
								class="cat-pill"
								class:active={activeEmojiGroup === idx}
								onpointerdown={keepFocus}
								onclick={() => (activeEmojiGroup = idx)}
							>
								{group.label}
							</button>
						{/each}
					</div>
				{/if}
			</div>

			{#if emojiLoading}
				<div class="status-msg loading">
					<ExpressiveLoadingIndicator size="sm" contained label="Loading emoji catalog" />
					<span>Loading emoji catalog…</span>
				</div>
			{:else if emojiError}
				<div class="status-msg">{emojiError}</div>
			{:else}
				<div class="emoji-grid">
					{#each visibleEmojis as entry (entry[0])}
						<button
							type="button"
							class="emoji-btn"
							title={entry[1]}
							aria-label={entry[1]}
							onpointerdown={keepFocus}
							onclick={() => onInsert(entry[0])}
						>
							{entry[0]}
						</button>
					{/each}
				</div>
			{/if}
		{:else if activeTab === 'stickers'}
			<div class="cat-strip">
				<button
					type="button"
					class="cat-pill"
					class:active={stickerFilter === 'all'}
					onpointerdown={keepFocus}
					onclick={() => (stickerFilter = 'all')}
				>
					All ({stickerCatalog.stickers.length})
				</button>
				<button
					type="button"
					class="cat-pill"
					class:active={stickerFilter === 'momo_couple'}
					onpointerdown={keepFocus}
					onclick={() => (stickerFilter = 'momo_couple')}
				>
					Momo Couple (12)
				</button>
				{#each stickerCatalog.categories as cat (cat.id)}
					<button
						type="button"
						class="cat-pill"
						class:active={stickerFilter === cat.id}
						onpointerdown={keepFocus}
						onclick={() => (stickerFilter = cat.id)}
					>
						{cat.labelEn}
					</button>
				{/each}
			</div>

			{#if selectedSticker}
				{@const stStyle = styleMap.get(selectedSticker.style)}
				<div class="sticker-preview-bar">
					<img
						src={selectedSticker.altSvg && coupleFrame === 1 ? selectedSticker.altSvg : selectedSticker.svg}
						alt={selectedSticker.text}
						width="48"
						height="48"
						style:background={stStyle ? `linear-gradient(${stStyle.bgTop}, ${stStyle.bgBottom})` : undefined}
						class="preview-thumb"
					/>
					<div class="preview-info">
						<strong lang="ne">{selectedSticker.text}</strong>
						<span class="preview-note">
							Download PNG here · Direct send into chat apps is Android-only.
						</span>
					</div>
					<div class="preview-actions">
						<button
							type="button"
							class="action-primary"
							onpointerdown={keepFocus}
							onclick={() => selectedSticker && downloadStickerPng(selectedSticker)}
						>
							Download PNG
						</button>
						<button
							type="button"
							class="cat-pill"
							onpointerdown={keepFocus}
							onclick={() => selectedSticker && onInsert(selectedSticker.text)}
						>
							Insert text
						</button>
					</div>
				</div>
			{/if}

			<div class="stickers-grid">
				{#each filteredStickers as item (item.id)}
					{@const st = styleMap.get(item.style)}
					<button
						type="button"
						class="sticker-tile"
						class:selected={selectedSticker?.id === item.id}
						style={`background: linear-gradient(160deg, ${st?.bgTop ?? '#9b1b30'}, ${st?.bgBottom ?? '#6b0f21'}); border-color: ${st?.border ?? '#f4c46b'}; color: ${st?.text ?? '#fff'};`}
						onpointerdown={keepFocus}
						onclick={() => (selectedSticker = item)}
					>
						<img
							src={item.altSvg && coupleFrame === 1 ? item.altSvg : item.svg}
							alt=""
							width="54"
							height="54"
							loading="lazy"
						/>
						<span class="sticker-text" lang="ne">{item.text}</span>
					</button>
				{/each}
			</div>
		{:else if activeTab === 'art'}
			<div class="cat-strip">
				<button
					type="button"
					class="cat-pill"
					class:active={artFilter === 'all'}
					onpointerdown={keepFocus}
					onclick={() => (artFilter = 'all')}
				>
					All ({artTextCatalog.stickers.length})
				</button>
				{#each artTextCatalog.categories as cat (cat.id)}
					<button
						type="button"
						class="cat-pill"
						class:active={artFilter === cat.id}
						onpointerdown={keepFocus}
						onclick={() => (artFilter = cat.id)}
					>
						{cat.labelEn} ({cat.count})
					</button>
				{/each}
			</div>

			{#if selectedArt}
				<div class="sticker-preview-bar">
					<div class="preview-info">
						<strong lang="ne">{selectedArt.text}</strong>
						<span class="preview-note">Download PNG or insert text · Direct chat stickers are Android-only.</span>
					</div>
					<div class="preview-actions">
						<button
							type="button"
							class="action-primary"
							onpointerdown={keepFocus}
							onclick={() => selectedArt && downloadArtPng(selectedArt)}
						>
							Download PNG
						</button>
						<button
							type="button"
							class="cat-pill"
							onpointerdown={keepFocus}
							onclick={() => selectedArt && onInsert(selectedArt.text)}
						>
							Insert text
						</button>
					</div>
				</div>
			{/if}

			<div class="art-grid">
				{#each filteredArt as item (item.id)}
					{@const pal = artPaletteMap.get(item.palette)}
					<button
						type="button"
						class="art-tile"
						class:selected={selectedArt?.id === item.id}
						style={`background: ${pal?.outline ?? '#1b2a4a'}; border-color: ${pal?.accent ?? '#e0a458'};`}
						onpointerdown={keepFocus}
						onclick={() => (selectedArt = item)}
					>
						<span
							class="art-word"
							lang="ne"
							style={`color: ${pal?.fillTop ?? '#ffd166'}; text-shadow: 2px 2px 0 ${pal?.extrusion ?? '#6a0f24'}; transform: rotate(${item.tiltDeg}deg);`}
						>
							{item.text}
						</span>
					</button>
				{/each}
			</div>
		{:else}
			<div class="studio-layout">
				<div class="studio-preview">
					<div class="studio-stage" data-style={studioStyle}>
						<span class="st-a">{studioLeft}</span>
						<span class="st-b">{studioRight}</span>
						{#if studioStyle === 'orbit'}
							<span class="st-c">{studioRight}</span>
						{/if}
					</div>
					<div class="studio-meta">
						<span class="exp-badge">Experimental</span>
						<p class="preview-note">
							Combine any two emoji into a downloadable sticker PNG. The Android app blends Fluent Emoji vector layers locally.
						</p>
						<div class="preview-actions">
							<button
								type="button"
								class="action-primary"
								onpointerdown={keepFocus}
								onclick={downloadStudioPng}
							>
								Download PNG
							</button>
							<button
								type="button"
								class="cat-pill"
								onpointerdown={keepFocus}
								onclick={() => onInsert(`${studioLeft}${studioRight}`)}
							>
								Insert {studioLeft}{studioRight}
							</button>
						</div>
					</div>
				</div>

				<div class="studio-pickers">
					<div class="picker-row">
						<span class="picker-label">Style</span>
						<div class="cat-strip">
							{#each BLEND_STYLES as st (st.id)}
								<button
									type="button"
									class="cat-pill"
									class:active={studioStyle === st.id}
									onpointerdown={keepFocus}
									onclick={() => (studioStyle = st.id)}
								>
									{st.label}
								</button>
							{/each}
						</div>
					</div>
					<div class="picker-row">
						<span class="picker-label">Base</span>
						<div class="mini-emoji-row">
							{#each STUDIO_EMOJIS as em (em)}
								<button
									type="button"
									class="mini-em"
									class:active={studioLeft === em}
									onpointerdown={keepFocus}
									onclick={() => (studioLeft = em)}
								>
									{em}
								</button>
							{/each}
						</div>
					</div>
					<div class="picker-row">
						<span class="picker-label">Blend</span>
						<div class="mini-emoji-row">
							{#each STUDIO_EMOJIS as em (em)}
								<button
									type="button"
									class="mini-em"
									class:active={studioRight === em}
									onpointerdown={keepFocus}
									onclick={() => (studioRight = em)}
								>
									{em}
								</button>
							{/each}
						</div>
					</div>
				</div>
			</div>
		{/if}
	</div>
</div>

<style>
	.media-panel {
		display: flex;
		flex-direction: column;
		height: 100%;
		color: var(--kb-on-bg);
		overflow: hidden;
	}

	.media-topbar {
		display: flex;
		align-items: center;
		gap: 8px;
		height: 48px;
		padding: 4px 10px;
		flex-shrink: 0;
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
		align-items: center;
		gap: 6px;
		overflow-x: auto;
		scrollbar-width: none;
		flex: 1;
	}

	.tab-strip::-webkit-scrollbar {
		display: none;
	}

	.tool-tab {
		display: inline-flex;
		align-items: center;
		gap: 6px;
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

	.exp-pill {
		font-size: 0.68rem;
		padding: 1px 6px;
		border-radius: 999px;
		background: rgba(255, 255, 255, 0.2);
		border: 1px solid currentColor;
	}

	.media-body {
		flex: 1;
		overflow-y: auto;
		padding: 8px 12px 10px;
		display: flex;
		flex-direction: column;
		gap: 8px;
	}

	.emoji-bar {
		display: flex;
		flex-direction: column;
		gap: 6px;
	}

	.tool-input {
		width: 100%;
		padding: 6px 10px;
		border-radius: 8px;
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.86rem;
	}

	.cat-strip {
		display: flex;
		gap: 5px;
		overflow-x: auto;
		scrollbar-width: none;
		padding-bottom: 2px;
		flex-shrink: 0;
	}

	.cat-strip::-webkit-scrollbar {
		display: none;
	}

	.cat-pill {
		padding: 4px 10px;
		border-radius: var(--radius-sm);
		border: 1px solid var(--kb-key-border);
		background: var(--kb-surface-solid);
		color: var(--kb-on-surface);
		font-size: 0.76rem;
		font-weight: 600;
		white-space: nowrap;
		cursor: pointer;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	.cat-pill:active {
		transform: scale(0.96);
	}

	.cat-pill.active {
		border-radius: var(--radius-pill);
		background: var(--kb-primary);
		color: var(--kb-on-primary);
		border-color: var(--kb-primary);
	}

	.emoji-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(40px, 1fr));
		gap: 3px;
	}

	.emoji-btn {
		height: 38px;
		border: 0;
		border-radius: 8px;
		background: transparent;
		font-size: 1.45rem;
		cursor: pointer;
		display: inline-grid;
		place-items: center;
	}

	.emoji-btn:hover {
		background: var(--kb-surface-pressed);
	}

	.sticker-preview-bar {
		display: flex;
		align-items: center;
		gap: 10px;
		padding: 6px 10px;
		border-radius: 12px;
		background: var(--kb-surface-solid);
		border: 1px solid var(--kb-key-border);
		flex-wrap: wrap;
	}

	.preview-thumb {
		border-radius: 10px;
		padding: 3px;
	}

	.preview-info {
		display: flex;
		flex-direction: column;
		flex: 1;
		min-width: 160px;
		line-height: 1.3;
	}

	.preview-note {
		font-size: 0.75rem;
		color: var(--kb-on-surface-variant);
		margin: 0;
	}

	.preview-actions {
		display: flex;
		gap: 6px;
		flex-wrap: wrap;
	}

	.action-primary {
		padding: 5px 12px;
		border-radius: 999px;
		border: 0;
		background: var(--kb-primary);
		color: var(--kb-on-primary);
		font-size: 0.78rem;
		font-weight: 600;
		cursor: pointer;
	}

	.stickers-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(98px, 1fr));
		gap: 7px;
	}

	.sticker-tile {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: 3px;
		padding: 7px 5px 5px;
		border-radius: 12px;
		border: 2px solid transparent;
		cursor: pointer;
		transition: transform 120ms ease;
	}

	.sticker-tile:hover {
		transform: translateY(-1px);
	}

	.sticker-tile.selected {
		box-shadow: 0 0 0 2px var(--kb-primary);
	}

	.sticker-text {
		font-family: var(--font-display);
		font-size: 0.78rem;
		font-weight: 700;
		text-align: center;
		line-height: 1.15;
	}

	.art-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(112px, 1fr));
		gap: 6px;
	}

	.art-tile {
		min-height: 54px;
		padding: 6px 8px;
		border-radius: 10px;
		border: 1.5px solid;
		display: grid;
		place-items: center;
		cursor: pointer;
	}

	.art-tile.selected {
		box-shadow: 0 0 0 2px var(--kb-primary);
	}

	.art-word {
		font-family: var(--font-display);
		font-size: 0.96rem;
		font-weight: 800;
		line-height: 1.1;
	}

	/* Studio */
	.studio-layout {
		display: grid;
		grid-template-columns: minmax(220px, 1fr) minmax(240px, 1.4fr);
		gap: 12px;
		align-items: start;
	}

	@media (max-width: 680px) {
		.studio-layout {
			grid-template-columns: 1fr;
		}
	}

	.studio-preview {
		display: flex;
		align-items: center;
		gap: 12px;
		padding: 10px;
		border-radius: 14px;
		background: var(--kb-surface-solid);
		border: 1px solid var(--kb-key-border);
	}

	.studio-stage {
		position: relative;
		width: 86px;
		height: 86px;
		border-radius: 14px;
		background: var(--kb-bg);
		display: grid;
		place-items: center;
		flex-shrink: 0;
		overflow: hidden;
	}

	.studio-stage .st-a {
		font-size: 2.5rem;
		line-height: 1;
	}

	.studio-stage .st-b {
		position: absolute;
		font-size: 1.5rem;
		right: 6px;
		top: 6px;
	}

	.studio-stage[data-style='crown'] .st-a {
		transform: translateY(10px);
	}
	.studio-stage[data-style='crown'] .st-b {
		top: 2px;
		right: auto;
		font-size: 1.4rem;
	}
	.studio-stage[data-style='badge'] .st-b {
		top: auto;
		bottom: 4px;
		right: 4px;
		font-size: 1.35rem;
	}
	.studio-stage[data-style='split'] .st-a {
		font-size: 2rem;
		transform: translateX(-16px);
	}
	.studio-stage[data-style='split'] .st-b {
		position: absolute;
		font-size: 2rem;
		top: auto;
		right: 8px;
	}
	.studio-stage .st-c {
		position: absolute;
		font-size: 1rem;
		left: 8px;
		bottom: 8px;
	}

	.studio-meta {
		display: flex;
		flex-direction: column;
		gap: 6px;
	}

	.exp-badge {
		align-self: flex-start;
		font-size: 0.7rem;
		font-weight: 700;
		padding: 2px 7px;
		border-radius: 999px;
		background: var(--kb-auto-commit-bg);
		color: var(--kb-primary);
		border: 1px solid var(--kb-primary);
	}

	.studio-pickers {
		display: flex;
		flex-direction: column;
		gap: 6px;
	}

	.picker-row {
		display: flex;
		align-items: center;
		gap: 8px;
	}

	.picker-label {
		font-size: 0.74rem;
		font-weight: 700;
		width: 44px;
		flex-shrink: 0;
		color: var(--kb-on-surface-variant);
	}

	.mini-emoji-row {
		display: flex;
		flex-wrap: wrap;
		gap: 3px;
	}

	.mini-em {
		width: 30px;
		height: 30px;
		border-radius: 7px;
		border: 1px solid transparent;
		background: var(--kb-surface-solid);
		font-size: 1.05rem;
		cursor: pointer;
		display: inline-grid;
		place-items: center;
	}

	.mini-em.active {
		border-color: var(--kb-primary);
		background: var(--kb-auto-commit-bg);
	}

	.status-msg {
		padding: 1.5rem;
		text-align: center;
		color: var(--kb-on-surface-variant);
	}

	.status-msg.loading {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: 0.65rem;
	}
</style>
