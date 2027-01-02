<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import {
		ANDROID_SCREENSHOTS,
		LAYOUTS_STRIP_GRAPHIC,
		type AndroidScreenshot
	} from '$lib/screenshots';

	const prefs = usePreferences();

	let activeIndex = $state(0);
	let lightboxOpen = $state(false);

	const activeShot = $derived<AndroidScreenshot>(ANDROID_SCREENSHOTS[activeIndex] ?? ANDROID_SCREENSHOTS[0]);

	function selectShot(index: number) {
		activeIndex = (index + ANDROID_SCREENSHOTS.length) % ANDROID_SCREENSHOTS.length;
	}

	function openLightbox(index?: number) {
		if (typeof index === 'number') {
			selectShot(index);
		}
		lightboxOpen = true;
	}

	function closeLightbox() {
		lightboxOpen = false;
	}

	function handleWindowKeyDown(event: KeyboardEvent) {
		if (!lightboxOpen) return;
		if (event.key === 'Escape') {
			event.preventDefault();
			closeLightbox();
		} else if (event.key === 'ArrowRight') {
			event.preventDefault();
			selectShot(activeIndex + 1);
		} else if (event.key === 'ArrowLeft') {
			event.preventDefault();
			selectShot(activeIndex - 1);
		}
	}
</script>

<svelte:window onkeydown={handleWindowKeyDown} />

<div id="screenshots" class="stack-lg">
	<div class="row-between">
		<div class="stack-xs">
			<span class="badge badge-forest self-start">
				{pickText(
					prefs.locale,
					'Real Physical-Device Android Screenshots',
					'वास्तविक एन्ड्रोइड उपकरणका स्क्रिनसटहरू'
				)}
			</span>
			<h2 class="gallery-heading">
				{pickText(
					prefs.locale,
					'See Akshar Running on Android',
					'एन्ड्रोइडमा अक्षर किबोर्डको वास्तविक रूप'
				)}
			</h2>
			<p class="muted-copy gallery-lead">
				{pickText(
					prefs.locale,
					'Unretouched physical-device screenshots captured directly from Akshar on Android - compare layouts side-by-side and click any screen below to inspect it in full detail.',
					'एन्ड्रोइड फोनमा अक्षर चलाउँदा खिचिएका वास्तविक स्क्रिनसटहरू - लेआउट तुलना गर्नुहोस् र तलको कुनै पनि स्क्रिनमा क्लिक गरेर पूर्ण आकारमा हेर्नुहोस्।'
				)}
			</p>
		</div>
		<a href="/download" class="btn btn-sm btn-tonal">
			{pickText(prefs.locale, 'Download Android APK ->', 'एन्ड्रोइड APK डाउनलोड ->')}
		</a>
	</div>

	<!-- 3-Panel Layouts Strip -->
	<figure class="strip-card card stack-sm">
		<div class="strip-frame">
			<img
				src={LAYOUTS_STRIP_GRAPHIC.src}
				width={LAYOUTS_STRIP_GRAPHIC.width}
				height={LAYOUTS_STRIP_GRAPHIC.height}
				alt={pickText(prefs.locale, LAYOUTS_STRIP_GRAPHIC.altEn, LAYOUTS_STRIP_GRAPHIC.altNe)}
				loading="eager"
				decoding="async"
				class="strip-img"
			/>
		</div>
		<figcaption class="strip-caption row-between">
			<span>
				{pickText(prefs.locale, LAYOUTS_STRIP_GRAPHIC.captionEn, LAYOUTS_STRIP_GRAPHIC.captionNe)}
			</span>
			<a href="#unicode-phonetic-preview" class="btn btn-sm btn-ghost">
				{pickText(prefs.locale, 'Try Unicode Phonetic interactively ->', 'युनिकोड ध्वन्यात्मक परीक्षण ->')}
			</a>
		</figcaption>
	</figure>

	<!-- Interactive 7-Screen Gallery -->
	<div class="card stack-md">
		<div class="row-between">
			<div class="stack-xs">
				<h3 class="gallery-sub">
					{pickText(
						prefs.locale,
						'Interactive Screen Explorer (7 Real Captures)',
						'प्रत्यक्ष स्क्रिन ग्यालेरी (७ वास्तविक स्क्रिनसट)'
					)}
				</h3>
				<span class="form-hint">
					{pickText(
						prefs.locale,
						'Click any tile below to switch the preview, or click the phone screen to zoom full size.',
						'पूर्वावलोकन बदल्न तलको कुनै पनि कार्ड थिच्नुहोस्, वा पूर्ण आकारमा हेर्न फोन स्क्रिनमा क्लिक गर्नुहोस्।'
					)}
				</span>
			</div>
			<div class="row-wrap">
				<button
					type="button"
					class="btn btn-sm btn-tonal"
					onclick={() => selectShot(activeIndex - 1)}
					aria-label={pickText(prefs.locale, 'Previous screenshot', 'अघिल्लो स्क्रिनसट')}
				>
					&larr; {pickText(prefs.locale, 'Prev', 'अघिल्लो')}
				</button>
				<span class="badge tabular">{activeIndex + 1} / {ANDROID_SCREENSHOTS.length}</span>
				<button
					type="button"
					class="btn btn-sm btn-tonal"
					onclick={() => selectShot(activeIndex + 1)}
					aria-label={pickText(prefs.locale, 'Next screenshot', 'अर्को स्क्रिनसट')}
				>
					{pickText(prefs.locale, 'Next', 'अर्को')} &rarr;
				</button>
			</div>
		</div>

		<div class="spotlight-grid">
			<div class="spotlight-phone-col">
				<button
					type="button"
					class="phone-frame-btn"
					onclick={() => openLightbox(activeIndex)}
					aria-label={pickText(
						prefs.locale,
						`Open full-size screenshot: ${activeShot.titleEn}`,
						`पूर्ण आकारमा हेर्नुहोस्: ${activeShot.titleNe}`
					)}
				>
					<img
						src={activeShot.src}
						width={activeShot.width}
						height={activeShot.height}
						alt={pickText(prefs.locale, activeShot.altEn, activeShot.altNe)}
						loading="lazy"
						decoding="async"
						class="phone-frame-img"
					/>
					<span class="zoom-pill">
						{pickText(prefs.locale, 'Click to zoom full size', 'पूर्ण आकारमा हेर्नुहोस्')}
					</span>
				</button>
			</div>

			<div class="spotlight-info stack-md">
				<div class="stack-sm">
					<div class="row-wrap">
						<span class="badge badge-crimson">
							{pickText(prefs.locale, activeShot.categoryEn, activeShot.categoryNe)}
						</span>
						<span class="badge">
							{pickText(prefs.locale, activeShot.subtitleEn, activeShot.subtitleNe)}
						</span>
					</div>
					<h3 class="deva spotlight-title">
						{pickText(prefs.locale, activeShot.titleEn, activeShot.titleNe)}
					</h3>
					<p class="muted-copy">
						{pickText(prefs.locale, activeShot.descEn, activeShot.descNe)}
					</p>
				</div>

				<div class="thumb-grid" role="tablist" aria-label="Android screenshots">
					{#each ANDROID_SCREENSHOTS as shot, idx (shot.id)}
						<button
							type="button"
							role="tab"
							aria-selected={idx === activeIndex}
							class={['thumb-card', idx === activeIndex && 'active']}
							onclick={() => selectShot(idx)}
						>
							<div class="thumb-crop">
								<img
									src={shot.src}
									width={shot.width}
									height={shot.height}
									alt={pickText(prefs.locale, shot.titleEn, shot.titleNe)}
									loading="lazy"
									decoding="async"
									class="thumb-img"
								/>
							</div>
							<div class="thumb-meta">
								<span class="thumb-cat">
									{pickText(prefs.locale, shot.categoryEn, shot.categoryNe)}
								</span>
								<strong class="thumb-title deva">
									{pickText(prefs.locale, shot.titleEn, shot.titleNe)}
								</strong>
							</div>
						</button>
					{/each}
				</div>

				<div class="row-wrap">
					<button
						type="button"
						class="btn btn-sm btn-tonal"
						onclick={() => openLightbox(activeIndex)}
					>
						{pickText(prefs.locale, 'Inspect Full-Resolution Screenshot', 'पूर्ण रिजोलुसनमा हेर्नुहोस्')}
					</button>
					<a href="/playground" class="btn btn-sm btn-ghost">
						{pickText(prefs.locale, 'Try Romanized in Browser ->', 'ब्राउजरमै रोमनाइज्ड चलाउनुहोस् ->')}
					</a>
				</div>
			</div>
		</div>
	</div>
</div>

{#if lightboxOpen}
	<div
		class="lightbox-backdrop"
		role="dialog"
		aria-modal="true"
		aria-label={pickText(prefs.locale, activeShot.titleEn, activeShot.titleNe)}
		tabindex="-1"
	>
		<button
			type="button"
			class="lightbox-scrim"
			aria-label={pickText(prefs.locale, 'Close screenshot preview', 'स्क्रिनसट पूर्वावलोकन बन्द गर्नुहोस्')}
			onclick={closeLightbox}
		></button>
		<div class="lightbox-panel card-elevated stack-md">
			<div class="row-between">
				<div class="row-wrap">
					<span class="badge badge-crimson">
						{pickText(prefs.locale, activeShot.categoryEn, activeShot.categoryNe)}
					</span>
					<strong class="deva">{pickText(prefs.locale, activeShot.titleEn, activeShot.titleNe)}</strong>
				</div>
				<div class="row-wrap">
					<button
						type="button"
						class="btn btn-sm btn-tonal"
						onclick={() => selectShot(activeIndex - 1)}
					>
						&larr; {pickText(prefs.locale, 'Prev', 'अघिल्लो')}
					</button>
					<span class="badge tabular">{activeIndex + 1} / {ANDROID_SCREENSHOTS.length}</span>
					<button
						type="button"
						class="btn btn-sm btn-tonal"
						onclick={() => selectShot(activeIndex + 1)}
					>
						{pickText(prefs.locale, 'Next', 'अर्को')} &rarr;
					</button>
					<button type="button" class="btn btn-sm btn-primary" onclick={closeLightbox}>
						{pickText(prefs.locale, 'Close (Esc)', 'बन्द गर्नुहोस्')}
					</button>
				</div>
			</div>

			<div class="lightbox-body">
				<img
					src={activeShot.src}
					width={activeShot.width}
					height={activeShot.height}
					alt={pickText(prefs.locale, activeShot.altEn, activeShot.altNe)}
					class="lightbox-img"
				/>
			</div>

			<p class="lightbox-caption">
				{pickText(prefs.locale, activeShot.descEn, activeShot.descNe)}
			</p>
		</div>
	</div>
{/if}

<style>
	.self-start {
		align-self: flex-start;
	}

	.gallery-heading,
	.gallery-sub {
		margin: 0;
	}

	.gallery-lead {
		max-width: 70ch;
	}

	.spotlight-title {
		font-size: var(--type-title-emphasized);
		margin: 0;
	}

	.strip-card {
		margin: 0;
		padding: 1rem;
	}

	.strip-frame {
		border-radius: var(--radius-xl);
		overflow: hidden;
		background: var(--surface-well);
	}

	.strip-img {
		display: block;
		width: 100%;
		height: auto;
	}

	.strip-caption {
		font-size: 0.88rem;
		color: var(--ink-muted);
	}

	.spotlight-grid {
		display: grid;
		grid-template-columns: minmax(240px, 310px) minmax(0, 1fr);
		gap: 1.5rem;
		align-items: start;
	}

	.spotlight-phone-col {
		display: flex;
		justify-content: center;
	}

	.phone-frame-btn {
		position: relative;
		display: block;
		width: 100%;
		max-width: 300px;
		padding: 0.45rem;
		border-radius: var(--radius-2xl);
		border: 1px solid transparent;
		background: var(--surface-container-highest);
		box-shadow: var(--shadow-floating);
		cursor: zoom-in;
		overflow: hidden;
		touch-action: manipulation;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast);
	}

	.phone-frame-btn:active {
		border-radius: var(--radius-lg);
	}

	.phone-frame-img {
		display: block;
		width: 100%;
		height: auto;
		border-radius: var(--radius-xl);
	}

	.zoom-pill {
		position: absolute;
		left: 50%;
		bottom: 1rem;
		transform: translateX(-50%);
		padding: 0.3rem 0.78rem;
		border-radius: var(--radius-pill);
		background: var(--ink-primary);
		color: var(--surface-canvas);
		font-size: 0.75rem;
		font-weight: 600;
		white-space: nowrap;
	}

	.thumb-grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(min(155px, 100%), 1fr));
		gap: 0.65rem;
	}

	.thumb-card {
		display: flex;
		flex-direction: column;
		text-align: left;
		padding: 0.5rem;
		border-radius: var(--radius-lg);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-family: inherit;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.thumb-card:hover:not(.active) {
			background: var(--surface-container);
		}
	}

	.thumb-card:active {
		border-radius: var(--shape-morph-active);
	}

	.thumb-card.active {
		border-radius: var(--radius-xl);
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.thumb-crop {
		width: 100%;
		aspect-ratio: 16 / 11;
		border-radius: var(--radius-sm);
		overflow: hidden;
		background: var(--surface-well);
		margin-bottom: 0.45rem;
	}

	.thumb-img {
		width: 100%;
		height: 100%;
		object-fit: cover;
		object-position: center bottom;
		display: block;
	}

	.thumb-meta {
		display: flex;
		flex-direction: column;
		gap: 0.1rem;
		padding: 0 0.15rem;
	}

	.thumb-cat {
		font-size: 0.72rem;
		font-weight: 600;
		color: var(--ink-muted);
	}

	.thumb-card.active .thumb-cat {
		color: var(--on-primary-container);
		opacity: 0.85;
	}

	.thumb-title {
		font-size: 0.84rem;
		font-weight: 700;
		line-height: 1.3;
		color: var(--ink-primary);
	}

	.thumb-card.active .thumb-title {
		color: var(--on-primary-container);
	}

	.lightbox-backdrop {
		position: fixed;
		inset: 0;
		z-index: 90;
		display: flex;
		align-items: center;
		justify-content: center;
		padding: 1rem;
		background: var(--surface-scrim);
		backdrop-filter: blur(6px);
	}

	.lightbox-scrim {
		position: fixed;
		inset: 0;
		border: 0;
		padding: 0;
		margin: 0;
		background: transparent;
		cursor: default;
	}

	.lightbox-panel {
		position: relative;
		z-index: 1;
		width: min(760px, 100%);
		max-height: 92dvh;
		overflow-y: auto;
		box-shadow: var(--shadow-floating);
	}

	.lightbox-body {
		display: flex;
		justify-content: center;
		background: var(--surface-container-low);
		border-radius: var(--radius-xl);
		padding: 0.75rem;
	}

	.lightbox-img {
		display: block;
		max-height: 68dvh;
		width: auto;
		max-width: 100%;
		border-radius: var(--radius-lg);
	}

	.lightbox-caption {
		margin: 0;
		font-size: 0.9rem;
		text-align: center;
	}

	@media (max-width: 860px) {
		.spotlight-grid {
			grid-template-columns: 1fr;
		}
		.phone-frame-btn {
			max-width: 260px;
		}
	}

	@media (prefers-contrast: more) {
		.phone-frame-btn,
		.thumb-card {
			border-color: var(--border-control);
		}
	}
</style>
