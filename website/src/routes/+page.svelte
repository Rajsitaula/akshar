<script lang="ts">
	import { goto } from '$app/navigation';
	import { onMount } from 'svelte';
	import { SITE_COPY, pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { CURRENT_RELEASE_TAG } from '$lib/releases';
	import {
		ConnectedButtonGroup,
		SplitButton,
		type ConnectedButtonItem,
		type SplitButtonMenuItem
	} from '$lib/components/m3e';
	import HomeBsCalendar from '$lib/components/HomeBsCalendar.svelte';
	import HomeEmojiStudio from '$lib/components/HomeEmojiStudio.svelte';
	import FlagBadge from '$lib/keyboard/FlagBadge.svelte';
	import NativeAksharKeyboard from '$lib/keyboard/NativeAksharKeyboard.svelte';
	import { keyboardThemes, stickerCatalog } from '$lib/keyboard/data';
	import type { AksharLayoutId } from '$lib/keyboard/layoutEngine';
	import type { KeyboardTheme } from '$lib/keyboard/types';

	const prefs = usePreferences();
	const s = $derived(SITE_COPY[prefs.locale]);

	let heroKeyboard = $state<NativeAksharKeyboard | null>(null);
	let composerValue = $state('नमस्ते! हाम्रो भाषा, हाम्रो अक्षर। ');
	let activeLayoutId = $state<AksharLayoutId>('nepali_romanized');
	let activeThemeOverride = $state<string | null>(null);
	let showAllMobileThemes = $state(false);

	const allKeyboardThemes = keyboardThemes.themes;
	const effectiveThemeId = $derived(
		activeThemeOverride ??
			(prefs.theme === 'dark' ? 'akshar_himalayan_night' : 'akshar_parchment_day')
	);

	const heroDownloadMenu = $derived<SplitButtonMenuItem[]>([
		{
			id: 'play',
			label: pickText(prefs.locale, 'Google Play Closed Testing', 'गुगल प्ले क्लोज्ड टेस्टिङ'),
			description: pickText(
				prefs.locale,
				'Offline Complete edition via Google Play',
				'गुगल प्लेमार्फत Offline Complete संस्करण'
			),
			lang: prefs.locale === 'ne' ? 'ne' : 'en',
			onSelect: () => void goto('/download#google-play-testing')
		},
		{
			id: 'github-apk',
			label: pickText(
				prefs.locale,
				`GitHub Offline APK (${CURRENT_RELEASE_TAG})`,
				`GitHub अफलाइन APK (${CURRENT_RELEASE_TAG})`
			),
			description: pickText(
				prefs.locale,
				'Signed direct APKs with SHA-256 checksums',
				'SHA-256 चेकसमसहित प्रत्यक्ष हस्ताक्षरित APK'
			),
			lang: prefs.locale === 'ne' ? 'ne' : 'en',
			onSelect: () => void goto('/download#apk-editions')
		},
		{
			id: 'fdroid',
			label: pickText(prefs.locale, 'F-Droid Repository', 'F-Droid रिपोजिटरी'),
			description: pickText(
				prefs.locale,
				'Strict Offline edition via Akshar F-Droid repo',
				'अक्षर F-Droid रिपोजिटरीबाट पूर्ण अफलाइन संस्करण'
			),
			lang: prefs.locale === 'ne' ? 'ne' : 'en',
			onSelect: () => void goto('/download#fdroid')
		},
		{
			id: 'compare',
			label: pickText(prefs.locale, 'Compare Android Editions', 'एन्ड्रोइड संस्करण तुलना'),
			description: pickText(
				prefs.locale,
				'Strict Offline, Offline Complete, and Full',
				'पूर्ण अफलाइन, Offline Complete र पूर्ण संस्करण'
			),
			lang: prefs.locale === 'ne' ? 'ne' : 'en',
			onSelect: () => void goto('/download')
		}
	]);

	function themeSwatchStyle(theme: KeyboardTheme): string {
		const base = theme.colors['--background'] ?? 'var(--surface-container)';
		if (theme.backgroundImage) {
			return `background-color: ${base}; background-image: url('${theme.backgroundImage}'); background-size: cover; background-position: center;`;
		}
		return `background-color: ${base};`;
	}

	function selectHeroTheme(themeId: string) {
		activeThemeOverride = themeId;
		const kbEl = document.getElementById('hero-keyboard');
		if (kbEl) {
			const rect = kbEl.getBoundingClientRect();
			if (rect.top < 0 || rect.bottom > window.innerHeight) {
				kbEl.scrollIntoView({ behavior: 'smooth', block: 'center' });
			}
		}
	}

	const featuredStickerIds = [
		'greet_namaste',
		'food_momo',
		'food_chiya',
		'fun_babal',
		'fest_dashain',
		'day_ramro',
		'couple_maya_garchu',
		'couple_sangai_khaun'
	];

	const styleMap = new Map(stickerCatalog.styles.map((st) => [st.id, st]));
	const featuredStickers = featuredStickerIds
		.map((id) => stickerCatalog.stickers.find((item) => item.id === id))
		.filter((item): item is NonNullable<typeof item> => Boolean(item));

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

	const romanExamples = [
		{
			id: 'akshar',
			shortEn: 'Hamro Akshar',
			shortNe: 'हाम्रो अक्षर',
			latin: 'hamro bhasha hamro akshar',
			ne: 'हाम्रो भाषा हाम्रो अक्षर'
		},
		{
			id: 'mixed',
			shortEn: 'Mixed English',
			shortNe: 'मिश्रित वाक्य',
			latin: 'aaja office jaana ali dhila hunchha',
			ne: 'आज office जान अलि ढिला हुन्छ'
		},
		{
			id: 'ktm',
			shortEn: 'Kathmandu',
			shortNe: 'काठमाडौं',
			latin: 'kathmandu ramro chha',
			ne: 'काठमाडौं राम्रो छ'
		}
	] as const;

	let selectedExampleId = $state<string>(romanExamples[0].id);
	const activeExample = $derived(
		romanExamples.find((ex) => ex.id === selectedExampleId) ?? romanExamples[0]
	);

	const romanGroupItems = $derived<ConnectedButtonItem[]>(
		romanExamples.map((ex) => ({
			id: ex.id,
			label: pickText(prefs.locale, ex.shortEn, ex.shortNe),
			lang: prefs.locale === 'ne' ? 'ne' : 'en'
		}))
	);

	function scrollToHeroKeyboard() {
		document.getElementById('hero-keyboard')?.scrollIntoView({ behavior: 'smooth', block: 'center' });
	}

	function insertDateIntoKeyboard(formatted: string) {
		heroKeyboard?.insertText(formatted);
		scrollToHeroKeyboard();
	}

	function openPatroInKeyboard() {
		heroKeyboard?.openPanel('patro');
		scrollToHeroKeyboard();
	}

	function openStickersInKeyboard() {
		heroKeyboard?.openPanel('media', 'stickers');
		scrollToHeroKeyboard();
	}

	function openEmojiStudioInKeyboard() {
		heroKeyboard?.openPanel('media', 'studio');
		scrollToHeroKeyboard();
	}

	function playRomanExample(latin: string) {
		void heroKeyboard?.loadSampleRomanized(latin);
		scrollToHeroKeyboard();
	}
</script>

<svelte:head>
	<title>Akshar (अक्षर) | Open-Source Offline Nepali Keyboard</title>
</svelte:head>

<!-- 1. HERO: Centered Bold Display Title + Crisp Subtitle + Expressive SplitButton CTA + 100% Edge-to-Edge Native Keyboard -->
<section class="hero-band">
	<!-- First screen: title, CTA and keyboard. On large screens the keyboard stretches to the bottom edge. -->
	<div class="hero-fold">
		<div class="hero-top">
			<div class="hero-copy">
				<h1 class="hero-title" lang="ne">{s.hero.title}</h1>
				<p class="hero-subtitle">
					{pickText(
						prefs.locale,
						'Your language. Your keyboard. Your expression.',
						'तपाईंको भाषा। तपाईंको किबोर्ड। तपाईंको अभिव्यक्ति।'
					)}
				</p>
			</div>
			<div class="hero-cta">
				<SplitButton
					primaryLabel={s.hero.cta}
					primaryLang={prefs.locale === 'ne' ? 'ne' : 'en'}
					onPrimary={() => void goto('/download')}
					menuItems={heroDownloadMenu}
					variant="primary"
					size="md"
					align="end"
					toggleAriaLabel={pickText(prefs.locale, 'More download options', 'थप डाउनलोड विकल्पहरू')}
					menuAriaLabel={pickText(prefs.locale, 'Download Akshar options', 'अक्षर डाउनलोड विकल्पहरू')}
				/>
			</div>
		</div>

		<div id="hero-keyboard" class="fullbleed-keyboard">
			<NativeAksharKeyboard
				bind:this={heroKeyboard}
				bind:value={composerValue}
				bind:layoutId={activeLayoutId}
				bind:themeOverrideId={activeThemeOverride}
			/>
		</div>
	</div>
</section>

<!-- 1B. BELOW THE FOLD: LAYOUT SWITCH TIP + ALL 16 ORIGINAL AKSHAR KEYBOARD THEMES -->
<section class="home-section themes-band" aria-labelledby="home-themes-heading">
	<div class="container">
		<div class="flag-tip-bar">
			<span class="flag-tip-badge">
				<FlagBadge layoutId={activeLayoutId} size="sm" />
			</span>
			<p class="flag-tip-text" lang={prefs.locale === 'ne' ? 'ne' : 'en'}>
				{pickText(
					prefs.locale,
					"Tap the flag on the keyboard's right edge to switch between Romanized, बकमान, वर्णमाला, English, Unicode Phonetic, and प्रीति/बकमान (hold it to view all six).",
					'Romanized, बकमान, वर्णमाला, English, युनिकोड ध्वन्यात्मक र प्रीति/बकमान बदल्न किबोर्डको दायाँ छेउको झण्डा थिच्नुहोस् (सबै छ लेआउट हेर्न थिचिराख्नुहोस्)।'
				)}
			</p>
		</div>

		<div class="section-head split">
			<div>
				<h2 id="home-themes-heading">
					{pickText(
						prefs.locale,
						'Original Akshar keyboard themes',
						'अक्षरका मौलिक किबोर्ड थिमहरू'
					)}
				</h2>
				<p>
					{pickText(
						prefs.locale,
						'Click any of Akshar’s 16 built-in themes to change the live keyboard above immediately.',
						'माथिको प्रत्यक्ष किबोर्डको थिम तुरुन्त बदल्न अक्षरका १६ मौलिक थिममध्ये कुनैमा क्लिक गर्नुहोस्।'
					)}
				</p>
			</div>
			{#if activeThemeOverride !== null}
				<button
					type="button"
					class="btn btn-tonal btn-sm"
					onclick={() => (activeThemeOverride = null)}
				>
					{pickText(prefs.locale, 'Reset to site theme', 'साइट थिममै फर्काउनुहोस्')}
				</button>
			{/if}
		</div>

		<div
			class="themes-strip"
			class:mobile-collapsed={!showAllMobileThemes}
			role="group"
			aria-label={pickText(prefs.locale, 'Akshar themes', 'अक्षर थिमहरू')}
		>
			{#each allKeyboardThemes as theme (theme.id)}
				{@const active = theme.id === effectiveThemeId}
				{@const keySurface = theme.colors['--surface'] ?? 'var(--surface-container-lowest)'}
				{@const keyInk = theme.colors['--on-surface'] ?? 'var(--ink-primary)'}
				{@const enterBg = theme.colors['--primary'] ?? 'var(--accent-primary)'}
				<button
					type="button"
					class="theme-tile"
					class:active
					aria-pressed={active}
					onclick={() => selectHeroTheme(theme.id)}
				>
					<div class="theme-preview" style={themeSwatchStyle(theme)} aria-hidden="true">
						<div class="tp-row">
							<span class="tp-key" style:background={keySurface} style:color={keyInk} lang="ne">क</span>
							<span class="tp-key" style:background={keySurface} style:color={keyInk} lang="ne">ख</span>
							<span class="tp-key" style:background={keySurface} style:color={keyInk} lang="ne">ग</span>
						</div>
						<div class="tp-row tp-bottom">
							<span class="tp-key tp-space" style:background={keySurface}></span>
							<span class="tp-key tp-enter" style:background={enterBg}></span>
						</div>
					</div>
					<span class="theme-tile-name">{theme.label.replace(/^Akshar /, '')}</span>
				</button>
			{/each}
		</div>

		<div class="themes-mobile-more">
			<button
				type="button"
				class="btn btn-tonal btn-sm"
				aria-expanded={showAllMobileThemes}
				onclick={() => (showAllMobileThemes = !showAllMobileThemes)}
			>
				{#if showAllMobileThemes}
					{pickText(prefs.locale, 'Show fewer themes', 'कम थिम देखाउनुहोस्')}
				{:else}
					{pickText(
						prefs.locale,
						`Load more themes (${allKeyboardThemes.length - 4} more)`,
						`थप थिम हेर्नुहोस् (थप १२)`
					)}
				{/if}
			</button>
		</div>
	</div>
</section>

<!-- 2. LIVE BIKRAM SAMBAT CALENDAR (Full BS Month Grid, 6 Insert Formats & Android Widget Preview) -->
<HomeBsCalendar onInsertDate={insertDateIntoKeyboard} onOpenPatro={openPatroInKeyboard} />

<!-- 3. REAL NEPALI STICKERS & ANIMATED MOMO COUPLE -->
<section class="home-section">
	<div class="container">
		<div class="section-head split">
			<div>
				<h2>{s.sections.stickersTitle}</h2>
				<p>{s.sections.stickersBody}</p>
			</div>
			<button type="button" class="btn btn-tonal btn-sm" onclick={openStickersInKeyboard}>
				{pickText(prefs.locale, 'Open Stickers in keyboard', 'किबोर्डमै स्टिकर खोल्नुहोस्')}
			</button>
		</div>

		<div class="stickers-strip">
			{#each featuredStickers as item (item.id)}
				{@const st = styleMap.get(item.style)}
				<button
					type="button"
					class="showcase-sticker"
					style={st
						? `background: linear-gradient(160deg, ${st.bgTop}, ${st.bgBottom}); border-color: ${st.border}; color: ${st.text};`
						: ''}
					onclick={openStickersInKeyboard}
				>
					<img
						src={item.altSvg && coupleFrame === 1 ? item.altSvg : item.svg}
						alt={item.text}
						width="76"
						height="76"
						loading="lazy"
					/>
					<span class="st-label" lang="ne">{item.text}</span>
				</button>
			{/each}
		</div>
	</div>
</section>

<!-- 4. EMOJI STUDIO (Experimental) HIGHLIGHT -->
<HomeEmojiStudio onOpenStudio={openEmojiStudioInKeyboard} />

<!-- 5. INTERACTIVE ROMANIZED NEPALI SHOWCASE -->
<section class="home-section">
	<div class="container">
		<div class="roman-band">
			<div class="roman-copy">
				<h2>{s.sections.romanTitle}</h2>
				<p>{s.sections.romanBody}</p>
				<div class="roman-actions">
					<button
						type="button"
						class="btn btn-primary btn-sm"
						onclick={() => playRomanExample(activeExample.latin)}
					>
						{s.sections.romanPlay}
					</button>
					<a href="/transliteration" class="btn btn-tonal btn-sm">{s.sections.romanLink}</a>
				</div>
			</div>

			<div class="roman-stage">
				<div class="equation-box">
					<div class="eq-latin">{activeExample.latin}</div>
					<div class="eq-arrow" aria-hidden="true">↓</div>
					<div class="eq-ne" lang="ne">{activeExample.ne}</div>
				</div>
				<div class="eq-switcher">
					<ConnectedButtonGroup
						items={romanGroupItems}
						value={selectedExampleId}
						onchange={(id) => {
							selectedExampleId = id;
							const next = romanExamples.find((ex) => ex.id === id);
							if (next) playRomanExample(next.latin);
						}}
						ariaLabel={pickText(prefs.locale, 'Romanized Nepali examples', 'रोमनाइज्ड नेपाली उदाहरणहरू')}
						size="sm"
						variant="tonal"
						wrap={true}
					/>
				</div>
			</div>
		</div>
	</div>
</section>

<!-- 6. COMMUNITY & LANGUAGE LAB INVITE -->
<section class="home-section alt">
	<div class="container">
		<div class="open-band">
			<div class="section-head">
				<h2>{s.sections.openTitle}</h2>
				<p>{s.sections.openBody}</p>
			</div>

			<div class="open-links">
				<a href="/playground" class="open-tile">
					<strong>{s.sections.openPlayground}</strong>
					<span
						>{pickText(
							prefs.locale,
							'Test words & inspect rule scores',
							'शब्द र नियम अङ्क परीक्षण गर्नुहोस्'
						)}</span
					>
				</a>
				<a href="/voice" data-sveltekit-reload class="open-tile">
					<strong>{s.sections.openVoice}</strong>
					<span
						>{pickText(
							prefs.locale,
							'Donate Nepali voice clips for Shrota',
							'श्रोताका लागि नेपाली आवाज योगदान गर्नुहोस्'
						)}</span
					>
				</a>
				<a href="/community" class="open-tile">
					<strong>{s.sections.openCommunity}</strong>
					<span
						>{pickText(
							prefs.locale,
							'Verify CC0-1.0 Nepali pairs & words',
							'CC0-1.0 नेपाली शब्द जोडी प्रमाणित गर्नुहोस्'
						)}</span
					>
				</a>
				<a href="/support" class="open-tile">
					<strong>{s.sections.openSupport}</strong>
					<span
						>{pickText(
							prefs.locale,
							'Guides, FAQ & project support',
							'निर्देशन, प्रश्नोत्तर र सहयोग'
						)}</span
					>
				</a>
			</div>
		</div>
	</div>
</section>

<!-- 7. COMPACT DOWNLOAD STRIP -->
<section class="home-section download-strip">
	<div class="container">
		<div class="section-head split">
			<div>
				<h2>{s.sections.downloadTitle}</h2>
				<p>{s.sections.downloadBody}</p>
			</div>
			<a href="/download" class="btn btn-primary">{s.sections.downloadCta}</a>
		</div>

		<div class="editions-grid">
			<div class="edition-item">
				<h3>{s.sections.strict}</h3>
				<p>{s.sections.strictBody}</p>
			</div>
			<div class="edition-item">
				<h3>{s.sections.complete}</h3>
				<p>{s.sections.completeBody}</p>
			</div>
			<div class="edition-item">
				<h3>{s.sections.full}</h3>
				<p>{s.sections.fullBody}</p>
			</div>
		</div>
	</div>
</section>

<style>
	/* ---------------------------------------------------------------- Hero
	 * Full-viewport first impression across ALL screen sizes:
	 * Navbar + Bold Hero Title + Subtitle + Download Button + Keyboard ONLY.
	 * Themes, layout tip, Patro, Emoji Studio, etc. begin cleanly after scroll.
	 * ---------------------------------------------------------------- */
	.hero-band {
		width: 100%;
		min-height: calc(100svh - var(--nav-h));
		padding-top: clamp(1rem, 3svh, 2.6rem);
		padding-bottom: 0;
		display: flex;
		flex-direction: column;
	}

	.hero-fold {
		flex: 1;
		display: flex;
		flex-direction: column;
		justify-content: space-between;
		gap: clamp(0.85rem, 2.2svh, 1.75rem);
	}

	.hero-top {
		flex: 1 0 auto;
		width: 100%;
		max-width: var(--container-max);
		margin: 0 auto;
		padding: 0 var(--gutter);
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		text-align: center;
		gap: clamp(0.75rem, 1.8svh, 1.15rem);
	}

	.hero-copy {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 0.4rem;
		min-width: 0;
	}

	.hero-title {
		margin: 0;
		font-family: var(--font-display);
		font-size: var(--type-display-emphasized);
		font-weight: 800;
		line-height: 1.15;
		color: var(--ink-primary);
	}

	.hero-subtitle {
		margin: 0;
		font-size: clamp(1rem, 1.45vw, 1.24rem);
		font-weight: 500;
		color: var(--ink-secondary);
		line-height: 1.45;
	}

	.hero-cta {
		flex-shrink: 0;
		position: relative;
		z-index: 35;
	}

	.fullbleed-keyboard {
		width: 100%;
		margin: 0;
		padding: 0;
		flex-shrink: 0;
	}

	/* Large screens: the first view ends at the keyboard's bottom edge. The keyboard grows with the
	   screen up to a cap, and any height left over goes around the title. */
	@media (min-width: 961px) and (min-height: 640px) {
		/* Tall screens have room for a bigger headline */
		.hero-title {
			font-size: max(var(--type-display-emphasized), min(8.5vh, 7rem));
		}

		.hero-subtitle {
			font-size: max(1.24rem, min(2.1vh, 1.75rem));
		}

		.fullbleed-keyboard :global(.akshar-keyboard-shell) {
			border-bottom: 0;
		}

		.fullbleed-keyboard :global(.keyboard-surface) {
			height: clamp(300px, 40vh, 500px);
			height: clamp(300px, 40dvh, 500px);
		}

		.fullbleed-keyboard :global(.key-main) {
			font-size: clamp(1.15rem, 1.8vh, 1.45rem);
		}
	}

	/* Quiet tonal tip pill placed below the fold right above the Themes section */
	.flag-tip-bar {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: 0.65rem;
		padding: 0.56rem 1.05rem;
		margin-bottom: clamp(1.25rem, 2.6vw, 2rem);
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
	}

	.flag-tip-badge {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		padding: 0.24rem 0.52rem;
		border-radius: var(--radius-xs);
		background: var(--surface-container-lowest);
		border: 1px solid var(--outline-hairline);
		color: var(--ink-primary);
		flex-shrink: 0;
	}

	.flag-tip-text {
		margin: 0;
		font-size: 0.88rem;
		line-height: 1.55;
		color: var(--ink-secondary);
		min-width: 0;
	}

	@media (max-width: 640px) {
		.hero-band {
			padding-top: 0.9rem;
		}

		.flag-tip-bar {
			align-items: flex-start;
			justify-content: flex-start;
			padding: 0.58rem 0.8rem;
		}
		.flag-tip-badge {
			margin-top: 0.1rem;
		}
	}

	/* ---------------------------------------------------------------- Sections */
	.home-section {
		padding: clamp(2.5rem, 4.8vw, 4rem) 0;
	}

	.home-section.alt {
		background: var(--surface-container-low);
		border-top: 1px solid var(--outline-hairline);
		border-bottom: 1px solid var(--outline-hairline);
	}

	.section-head {
		margin-bottom: 1.5rem;
	}

	.section-head h2 {
		margin-bottom: 0.35rem;
		font-size: var(--type-headline-emphasized);
	}

	.section-head p {
		margin: 0;
		color: var(--ink-secondary);
		max-width: 58ch;
	}

	.section-head.split {
		display: flex;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem;
		flex-wrap: wrap;
	}

	/* Original Akshar Themes Strip — M3E tonal tiles with expressive shape morphing */
	.themes-band {
		padding-top: clamp(1.5rem, 3vw, 2.4rem);
		padding-bottom: clamp(2.25rem, 4.2vw, 3.25rem);
	}

	.themes-strip {
		display: grid;
		grid-template-columns: repeat(8, minmax(0, 1fr));
		gap: 0.72rem;
	}

	@media (max-width: 1180px) {
		.themes-strip {
			grid-template-columns: repeat(4, minmax(0, 1fr));
		}
	}

	.themes-mobile-more {
		display: none;
	}

	@media (max-width: 640px) {
		.themes-strip {
			grid-template-columns: repeat(2, minmax(0, 1fr));
		}

		.themes-strip.mobile-collapsed .theme-tile:nth-child(n + 5) {
			display: none;
		}

		.themes-mobile-more {
			display: flex;
			justify-content: center;
			margin-top: 0.95rem;
		}
	}

	.theme-tile {
		display: flex;
		flex-direction: column;
		align-items: stretch;
		gap: 0.48rem;
		padding: 0.48rem;
		border-radius: var(--radius-lg);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-low);
		color: var(--ink-primary);
		cursor: pointer;
		text-align: center;
		touch-action: manipulation;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			box-shadow var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.theme-tile:hover:not(.active) {
			background: var(--surface-container);
		}
	}

	.theme-tile:active {
		transform: scale(0.97);
	}

	.theme-tile.active {
		border-radius: var(--radius-2xl);
		border-color: transparent;
		background: var(--primary-container);
		box-shadow: inset 0 0 0 2px var(--accent-primary);
	}

	.theme-preview {
		width: 100%;
		aspect-ratio: 16 / 10;
		border-radius: var(--radius-sm);
		padding: 0.35rem;
		display: flex;
		flex-direction: column;
		justify-content: center;
		gap: 0.24rem;
		border: 1px solid var(--outline-hairline);
		overflow: hidden;
		transition: border-radius var(--motion-spatial-fast);
	}

	.theme-tile.active .theme-preview {
		border-radius: var(--radius-md);
	}

	.tp-row {
		display: grid;
		grid-template-columns: repeat(3, minmax(0, 1fr));
		gap: 0.22rem;
		flex: 1;
	}

	.tp-row.tp-bottom {
		grid-template-columns: 2.2fr 1fr;
	}

	.tp-key {
		border-radius: 4px;
		display: flex;
		align-items: center;
		justify-content: center;
		font-family: var(--font-ui);
		font-size: 0.68rem;
		font-weight: 600;
		line-height: 1;
		box-shadow: 0 1px 0 var(--outline-hairline);
	}

	.theme-tile-name {
		font-size: 0.78rem;
		font-weight: 600;
		line-height: 1.25;
		color: var(--ink-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
		padding: 0 0.15rem 0.08rem;
	}

	.theme-tile.active .theme-tile-name {
		color: var(--on-primary-container);
	}

	/* Stickers Showcase */
	.stickers-strip {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(128px, 1fr));
		gap: 0.85rem;
	}

	.showcase-sticker {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: 0.35rem;
		padding: 0.88rem 0.5rem 0.68rem;
		border-radius: var(--radius-xl);
		border: 2px solid var(--outline-hairline);
		background: var(--accent-primary);
		color: var(--ink-on-accent);
		cursor: pointer;
		touch-action: manipulation;
		transition:
			transform var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	.showcase-sticker:active {
		transform: scale(0.97);
		border-radius: var(--radius-md);
	}

	.st-label {
		font-family: var(--font-display);
		font-size: 0.92rem;
		font-weight: 700;
		text-align: center;
		line-height: 1.2;
	}

	/* Romanized Showcase */
	.roman-band {
		display: grid;
		grid-template-columns: minmax(0, 1fr) minmax(0, 1.15fr);
		gap: 1.85rem;
		align-items: center;
	}

	@media (max-width: 820px) {
		.roman-band {
			grid-template-columns: 1fr;
		}
	}

	.roman-copy h2 {
		margin-bottom: 0.45rem;
		font-size: var(--type-headline-emphasized);
	}

	.roman-copy p {
		margin-bottom: 1.2rem;
	}

	.roman-actions {
		display: flex;
		flex-wrap: wrap;
		gap: 0.65rem;
	}

	.roman-stage {
		display: flex;
		flex-direction: column;
		gap: 0.85rem;
	}

	.equation-box {
		padding: 1.45rem 1.6rem;
		border-radius: var(--radius-xl);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-lowest);
		box-shadow: var(--shadow-tonal);
		display: flex;
		flex-direction: column;
		gap: 0.38rem;
	}

	.eq-latin {
		font-family: var(--font-mono);
		font-size: 0.98rem;
		color: var(--ink-muted);
	}

	.eq-arrow {
		font-size: 1.05rem;
		color: var(--accent-primary);
		font-weight: 700;
	}

	.eq-ne {
		font-family: var(--font-display);
		font-size: clamp(1.5rem, 2.7vw, 2.05rem);
		font-weight: 700;
		color: var(--ink-primary);
		line-height: 1.28;
	}

	.eq-switcher {
		display: flex;
		flex-wrap: wrap;
	}

	/* Community & Open Links */
	.open-links {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr));
		gap: 0.9rem;
	}

	.open-tile {
		display: flex;
		flex-direction: column;
		gap: 0.3rem;
		padding: 1.15rem 1.25rem;
		border-radius: var(--radius-xl);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-lowest);
		box-shadow: var(--shadow-tonal);
		color: var(--ink-primary);
		text-decoration: none;
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.open-tile:hover {
			background: var(--surface-container);
			text-decoration: none;
		}
	}

	.open-tile:active {
		transform: scale(0.98);
		border-radius: var(--radius-md);
	}

	.open-tile strong {
		font-family: var(--font-display);
		font-size: 1.08rem;
		line-height: 1.3;
	}

	.open-tile span {
		font-size: 0.87rem;
		color: var(--ink-secondary);
		line-height: 1.5;
	}

	/* Download Strip */
	.editions-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr));
		gap: 1rem;
	}

	.edition-item {
		padding: 1.2rem 1.3rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid transparent;
	}

	@media (prefers-contrast: more) {
		.edition-item {
			border-color: var(--border-control);
		}
	}

	.edition-item h3 {
		margin-bottom: 0.28rem;
		font-weight: 700;
	}

	.edition-item p {
		margin: 0;
		font-size: 0.9rem;
		line-height: 1.55;
	}
</style>
