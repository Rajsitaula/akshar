<script lang="ts">
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import { STUDIO_VECTORS, type StudioVectorEmoji } from '$lib/keyboard/studioVectors';

	interface Props {
		onOpenStudio: () => void;
	}

	let { onOpenStudio }: Props = $props();

	const prefs = usePreferences();

	type BlendStyleId = 'giveface' | 'pattern' | 'crown' | 'orbit' | 'badge' | 'duo';

	interface StudioPreset {
		id: string;
		leftId: string;
		rightId: string;
		style: BlendStyleId;
		labelEn: string;
		labelNe: string;
	}

	// Exact 10 Nepali presets from app/.../ime/media/studio/StudioPresets.kt
	const NEPALI_PRESETS: StudioPreset[] = [
		{ id: 'giveface_1f95f_1f970', leftId: '1f95f', rightId: '1f970', style: 'giveface', labelEn: 'Momo Love', labelNe: 'मम माया' },
		{ id: 'giveface_1f35a_1f60b', leftId: '1f35a', rightId: '1f60b', style: 'giveface', labelEn: 'Bhat', labelNe: 'भात' },
		{ id: 'giveface_1f375_263a-fe0f', leftId: '1f375', rightId: '263a-fe0f', style: 'giveface', labelEn: 'Chiya', labelNe: 'चिया' },
		{ id: 'giveface_1f3d4-fe0f_1f60e', leftId: '1f3d4-fe0f', rightId: '1f60e', style: 'giveface', labelEn: 'Cool Himal', labelNe: 'कुल हिमाल' },
		{ id: 'giveface_1fa81_1f600', leftId: '1fa81', rightId: '1f600', style: 'giveface', labelEn: 'Dashain Kite', labelNe: 'दशैं चङ्गा' },
		{ id: 'giveface_1fa98_1f609', leftId: '1fa98', rightId: '1f609', style: 'giveface', labelEn: 'Madal', labelNe: 'मादल' },
		{ id: 'pattern_2764-fe0f_1fa94', leftId: '2764-fe0f', rightId: '1fa94', style: 'pattern', labelEn: 'Tihar Diyo', labelNe: 'तिहार दियो' },
		{ id: 'pattern_2764-fe0f_1f95f', leftId: '2764-fe0f', rightId: '1f95f', style: 'pattern', labelEn: 'Momo Heart', labelNe: 'मम मुटु' },
		{ id: 'tint_1f33c_2764-fe0f', leftId: '1f33c', rightId: '2764-fe0f', style: 'badge', labelEn: 'Rhododendron', labelNe: 'लालीगुराँस' },
		{ id: 'pattern_1f98f_1f33c', leftId: '1f98f', rightId: '1f33c', style: 'pattern', labelEn: 'Rhino Flowers', labelNe: 'गैँडा फूल' }
	];

	const BLEND_STYLES: Array<{ id: BlendStyleId; labelEn: string; labelNe: string }> = [
		{ id: 'giveface', labelEn: 'Give Face', labelNe: 'अनुहार' },
		{ id: 'pattern', labelEn: 'Pattern', labelNe: 'बुट्टा' },
		{ id: 'crown', labelEn: 'Crown', labelNe: 'मुकुट' },
		{ id: 'orbit', labelEn: 'Orbit', labelNe: 'परिक्रमा' },
		{ id: 'badge', labelEn: 'Badge', labelNe: 'ब्याज' },
		{ id: 'duo', labelEn: 'Duo', labelNe: 'जोडी' }
	];

	const LEFT_IDS = [
		'1f95f',
		'1f35a',
		'1f375',
		'1f3d4-fe0f',
		'1fa81',
		'1fa98',
		'2764-fe0f',
		'1f33c',
		'1f98f',
		'1f525',
		'1f451',
		'1f389'
	];

	const RIGHT_IDS = [
		'1f970',
		'1f60b',
		'263a-fe0f',
		'1f60e',
		'1f600',
		'1f609',
		'1f602',
		'1fa94',
		'1f95f',
		'2764-fe0f',
		'1f33c',
		'2728'
	];

	const FACE_FEATURE_ROLES = new Set(['cheeks', 'mouth', 'eyes', 'extra']);

	const PATTERN_TILE_COORDS: Array<[number, number]> = [
		[420, 420],
		[1180, 420],
		[1940, 420],
		[2700, 420],
		[800, 1080],
		[1560, 1080],
		[2320, 1080],
		[420, 1740],
		[1180, 1740],
		[1940, 1740],
		[2700, 1740],
		[800, 2400],
		[1560, 2400],
		[2320, 2400]
	];

	const GARLAND_COORDS: Array<[number, number]> = [
		[160, 180],
		[2340, 180],
		[1250, 40],
		[140, 2320],
		[2360, 2320],
		[1250, 2440]
	];

	let activePresetId = $state<string | null>(NEPALI_PRESETS[0].id);
	let leftId = $state(NEPALI_PRESETS[0].leftId);
	let rightId = $state(NEPALI_PRESETS[0].rightId);
	let studioStyle = $state<BlendStyleId>(NEPALI_PRESETS[0].style);
	let stageSvgEl = $state<SVGSVGElement | null>(null);
	let exporting = $state(false);

	const activePreset = $derived(NEPALI_PRESETS.find((p) => p.id === activePresetId) ?? null);
	const leftVec = $derived(STUDIO_VECTORS[leftId]);
	const rightVec = $derived(STUDIO_VECTORS[rightId]);

	const styleGroupItems = $derived<ConnectedButtonItem[]>(
		BLEND_STYLES.map((st) => ({
			id: st.id,
			label: pickText(prefs.locale, st.labelEn, st.labelNe),
			lang: prefs.locale === 'ne' ? 'ne' : 'en'
		}))
	);

	// Compute real Fluent Emoji face-feature placement on the base emoji's anchor
	const giveFaceTransform = $derived.by(() => {
		if (!leftVec || !rightVec) return '';
		const [ax, ay, ar] = leftVec.anchor;
		const scale = Math.max(0.42, Math.min(0.92, (ar * 0.96) / 1400));
		const tx = ax - 1600 * scale;
		const ty = ay - 1600 * scale;
		return `translate(${tx.toFixed(1)} ${ty.toFixed(1)}) scale(${scale.toFixed(4)})`;
	});

	const rightFaceFeatures = $derived.by(() => {
		if (!rightVec || rightVec.kind !== 'face') return [];
		return rightVec.parts.filter((p) => FACE_FEATURE_ROLES.has(p.role));
	});

	const useClippedPattern = $derived(
		leftVec !== undefined && leftVec.kind !== 'being' && studioStyle === 'pattern'
	);

	function applyPreset(preset: StudioPreset) {
		activePresetId = preset.id;
		leftId = preset.leftId;
		rightId = preset.rightId;
		studioStyle = preset.style;
	}

	function setLeft(id: string) {
		leftId = id;
		activePresetId = null;
	}

	function setRight(id: string) {
		rightId = id;
		activePresetId = null;
	}

	function setStyle(style: BlendStyleId) {
		studioStyle = style;
		if (activePreset && activePreset.style !== style) {
			activePresetId = null;
		}
	}

	function vecParts(id: string): StudioVectorEmoji['parts'] {
		return STUDIO_VECTORS[id]?.parts ?? [];
	}

	async function downloadStudioPng() {
		if (!stageSvgEl || exporting) return;
		exporting = true;
		try {
			const rootStyles = getComputedStyle(document.documentElement);
			const topFill = rootStyles.getPropertyValue('--surface-container-lowest').trim() || '#fffdf9';
			const bottomFill = rootStyles.getPropertyValue('--surface-container').trim() || '#f0e9de';
			const borderStroke = rootStyles.getPropertyValue('--border-subtle').trim() || '#ddd4c7';

			const clone = stageSvgEl.cloneNode(true) as SVGSVGElement;
			clone.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
			clone.setAttribute('width', '448');
			clone.setAttribute('height', '448');
			clone.querySelectorAll('.badge-plate').forEach((node) => {
				node.setAttribute('fill', topFill);
				node.setAttribute('stroke', borderStroke);
				node.setAttribute('stroke-width', '55');
			});

			const svgMarkup = new XMLSerializer().serializeToString(clone);
			const blob = new Blob([svgMarkup], { type: 'image/svg+xml;charset=utf-8' });
			const url = URL.createObjectURL(blob);

			try {
				const img = new Image();
				await new Promise<void>((resolve, reject) => {
					img.onload = () => resolve();
					img.onerror = reject;
					img.src = url;
				});

				const canvas = document.createElement('canvas');
				canvas.width = 512;
				canvas.height = 512;
				const ctx = canvas.getContext('2d');
				if (!ctx) return;

				const grad = ctx.createLinearGradient(0, 0, 512, 512);
				grad.addColorStop(0, topFill);
				grad.addColorStop(1, bottomFill);
				ctx.fillStyle = grad;
				ctx.beginPath();
				ctx.roundRect(16, 16, 480, 480, 56);
				ctx.fill();
				ctx.lineWidth = 6;
				ctx.strokeStyle = borderStroke;
				ctx.stroke();

				ctx.drawImage(img, 32, 32, 448, 448);

				const slug = activePreset ? activePreset.id : `blend-${studioStyle}-${leftId}-${rightId}`;
				const link = document.createElement('a');
				link.download = `akshar-${slug}.png`;
				link.href = canvas.toDataURL('image/png');
				link.click();
			} finally {
				URL.revokeObjectURL(url);
			}
		} catch {
			// Ignore canvas export failures in restricted environments
		} finally {
			exporting = false;
		}
	}
</script>

<section class="home-section alt studio-showcase" aria-labelledby="home-studio-heading">
	<div class="container">
		<div class="section-head split">
			<div class="studio-head-copy">
				<div class="title-with-badge">
					<h2 id="home-studio-heading">
						{pickText(prefs.locale, 'Emoji Studio', 'इमोजी स्टुडियो')}
					</h2>
					<span class="badge badge-crimson">
						{pickText(prefs.locale, 'Experimental', 'प्रयोगात्मक')}
					</span>
				</div>
				<p>
					{pickText(
						prefs.locale,
						'Mix everyday Nepali presets or combine any two emoji into a downloadable sticker PNG.',
						'दैनिक नेपाली प्रिसेटहरू वा कुनै पनि दुई इमोजी मिलाएर डाउनलोड गर्न मिल्ने स्टिकर PNG तयार गर्नुहोस्।'
					)}
				</p>
			</div>
			<button type="button" class="btn btn-tonal btn-sm" onclick={onOpenStudio}>
				{pickText(
					prefs.locale,
					'Open Emoji Studio in keyboard',
					'किबोर्डमै इमोजी स्टुडियो खोल्नुहोस्'
				)}
			</button>
		</div>

		<!-- 10 Real Nepali Presets from StudioPresets.kt -->
		<div
			class="presets-strip"
			role="group"
			aria-label={pickText(
				prefs.locale,
				'Nepali Emoji Studio presets',
				'नेपाली इमोजी स्टुडियो प्रिसेटहरू'
			)}
		>
			{#each NEPALI_PRESETS as preset (preset.id)}
				<button
					type="button"
					class="preset-pill"
					class:active={activePresetId === preset.id}
					aria-pressed={activePresetId === preset.id}
					onclick={() => applyPreset(preset)}
				>
					<span class="preset-icons" aria-hidden="true">
						<svg class="mini-vec" viewBox="0 0 3200 3200" width="18" height="18" aria-hidden="true">
							{#each vecParts(preset.leftId) as part, idx (idx)}
								<path
									d={part.d}
									fill={part.fill}
									fill-rule={part.eo ? 'evenodd' : 'nonzero'}
									fill-opacity={part.opacity ?? 1}
								/>
							{/each}
						</svg>
						<svg class="mini-vec" viewBox="0 0 3200 3200" width="18" height="18" aria-hidden="true">
							{#each vecParts(preset.rightId) as part, idx (idx)}
								<path
									d={part.d}
									fill={part.fill}
									fill-rule={part.eo ? 'evenodd' : 'nonzero'}
									fill-opacity={part.opacity ?? 1}
								/>
							{/each}
						</svg>
					</span>
					<span class="preset-label" lang={prefs.locale === 'ne' ? 'ne' : 'en'}>
						{pickText(prefs.locale, preset.labelEn, preset.labelNe)}
					</span>
				</button>
			{/each}
		</div>

		<div class="studio-workspace">
			<!-- Left: Live Blended Vector Preview Stage -->
			<div class="stage-panel">
				<div class="blend-stage" data-style={studioStyle} aria-live="polite">
					{#if leftVec && rightVec}
						<svg
							bind:this={stageSvgEl}
							class="blend-svg"
							viewBox="0 0 3200 3200"
							width="224"
							height="224"
							role="img"
							aria-label={`${leftVec.name} blended with ${rightVec.name}`}
						>
							{#if studioStyle === 'giveface' && rightFaceFeatures.length > 0}
								<g>
									{#each leftVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
								<g transform={giveFaceTransform}>
									{#each rightFaceFeatures as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
							{:else if studioStyle === 'giveface'}
								<g transform="translate(80 340) scale(0.84)">
									{#each leftVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
								<g transform="translate(1320 140) scale(0.56)">
									{#each rightVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
							{:else if useClippedPattern}
								<defs>
									<clipPath id="akshar-studio-base-clip">
										{#each leftVec.parts as part, idx (idx)}
											<path d={part.d} clip-rule={part.eo ? 'evenodd' : 'nonzero'} />
										{/each}
									</clipPath>
								</defs>
								<g opacity="0.28">
									{#each leftVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
								<g clip-path="url(#akshar-studio-base-clip)">
									{#each PATTERN_TILE_COORDS as [cx, cy], tIdx (tIdx)}
										<g transform={`translate(${cx - 330} ${cy - 330}) scale(0.205)`}>
											{#each rightVec.parts as part, idx (idx)}
												<path
													d={part.d}
													fill={part.fill}
													fill-rule={part.eo ? 'evenodd' : 'nonzero'}
													fill-opacity={part.opacity ?? 1}
												/>
											{/each}
										</g>
									{/each}
								</g>
							{:else if studioStyle === 'pattern'}
								{#each GARLAND_COORDS as [gx, gy], gIdx (gIdx)}
									<g transform={`translate(${gx} ${gy}) scale(0.22)`}>
										{#each rightVec.parts as part, idx (idx)}
											<path
												d={part.d}
												fill={part.fill}
												fill-rule={part.eo ? 'evenodd' : 'nonzero'}
												fill-opacity={part.opacity ?? 1}
											/>
										{/each}
									</g>
								{/each}
								<g transform="translate(450 480) scale(0.72)">
									{#each leftVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
							{:else if studioStyle === 'crown'}
								<g transform="translate(360 760) scale(0.78)">
									{#each leftVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
								<g transform="translate(960 60) rotate(-7 640 640) scale(0.4)">
									{#each rightVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
							{:else if studioStyle === 'orbit'}
								<g transform="translate(480 480) scale(0.7)">
									{#each leftVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
								<g transform="translate(180 180) scale(0.26)">
									{#each rightVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
								<g transform="translate(2180 220) scale(0.26)">
									{#each rightVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
								<g transform="translate(2120 2140) scale(0.26)">
									{#each rightVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
							{:else if studioStyle === 'badge'}
								<g transform="translate(140 120) scale(0.84)">
									{#each leftVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
								<circle cx="2400" cy="2400" r="640" class="badge-plate" />
								<g transform="translate(1860 1860) scale(0.34)">
									{#each rightVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
							{:else}
								<g transform="translate(80 620) rotate(-5 860 860) scale(0.56)">
									{#each leftVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
								<g transform="translate(1320 620) rotate(5 860 860) scale(0.56)">
									{#each rightVec.parts as part, idx (idx)}
										<path
											d={part.d}
											fill={part.fill}
											fill-rule={part.eo ? 'evenodd' : 'nonzero'}
											fill-opacity={part.opacity ?? 1}
										/>
									{/each}
								</g>
							{/if}
						</svg>
					{/if}
				</div>

				<div class="stage-footer">
					<div class="stage-summary">
						<strong lang={prefs.locale === 'ne' ? 'ne' : 'en'}>
							{#if activePreset}
								{pickText(prefs.locale, activePreset.labelEn, activePreset.labelNe)}
							{:else}
								{pickText(prefs.locale, 'Custom blend', 'आफ्नै मिश्रण')}
							{/if}
						</strong>
						{#if leftVec && rightVec}
							<span class="pair-readout">{leftVec.name} + {rightVec.name}</span>
						{/if}
					</div>

					<button
						type="button"
						class="btn btn-tonal-primary btn-sm"
						disabled={exporting}
						onclick={() => void downloadStudioPng()}
					>
						{#if exporting}
							<ExpressiveLoadingIndicator
								size="sm"
								label={pickText(prefs.locale, 'Rendering PNG', 'PNG तयार हुँदैछ')}
							/>
						{:else}
							<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
								<path d="M12 4v11m0 0l-4-4m4 4l4-4M4 18.5h16" />
							</svg>
						{/if}
						<span>{pickText(prefs.locale, 'Download PNG', 'PNG डाउनलोड')}</span>
					</button>
				</div>
			</div>

			<!-- Right: Style & Emoji Pickers -->
			<div class="controls-panel">
				<div class="control-block">
					<span class="control-label">
						{pickText(prefs.locale, 'Blend style', 'मिश्रण शैली')}
					</span>
					<ConnectedButtonGroup
						items={styleGroupItems}
						value={studioStyle}
						onchange={(id) => setStyle(id as BlendStyleId)}
						ariaLabel={pickText(prefs.locale, 'Blend style', 'मिश्रण शैली')}
						size="sm"
						variant="primary"
						wrap={true}
					/>
				</div>

				<div class="control-block">
					<span class="control-label">
						{pickText(prefs.locale, 'Base emoji', 'मुख्य इमोजी')}
					</span>
					<div class="emoji-choices">
						{#each LEFT_IDS as id (id)}
							{@const vec = STUDIO_VECTORS[id]}
							{#if vec}
								<button
									type="button"
									class="emoji-choice"
									class:active={leftId === id}
									aria-pressed={leftId === id}
									aria-label={`${pickText(prefs.locale, 'Base emoji', 'मुख्य इमोजी')}: ${vec.name}`}
									title={vec.name}
									onclick={() => setLeft(id)}
								>
									<svg viewBox="0 0 3200 3200" width="26" height="26" aria-hidden="true">
										{#each vec.parts as part, idx (idx)}
											<path
												d={part.d}
												fill={part.fill}
												fill-rule={part.eo ? 'evenodd' : 'nonzero'}
												fill-opacity={part.opacity ?? 1}
											/>
										{/each}
									</svg>
								</button>
							{/if}
						{/each}
					</div>
				</div>

				<div class="control-block">
					<span class="control-label">
						{pickText(prefs.locale, 'Blend emoji', 'मिश्रण इमोजी')}
					</span>
					<div class="emoji-choices">
						{#each RIGHT_IDS as id (id)}
							{@const vec = STUDIO_VECTORS[id]}
							{#if vec}
								<button
									type="button"
									class="emoji-choice"
									class:active={rightId === id}
									aria-pressed={rightId === id}
									aria-label={`${pickText(prefs.locale, 'Blend emoji', 'मिश्रण इमोजी')}: ${vec.name}`}
									title={vec.name}
									onclick={() => setRight(id)}
								>
									<svg viewBox="0 0 3200 3200" width="26" height="26" aria-hidden="true">
										{#each vec.parts as part, idx (idx)}
											<path
												d={part.d}
												fill={part.fill}
												fill-rule={part.eo ? 'evenodd' : 'nonzero'}
												fill-opacity={part.opacity ?? 1}
											/>
										{/each}
									</svg>
								</button>
							{/if}
						{/each}
					</div>
				</div>

				<p class="studio-privacy-note">
					{pickText(
						prefs.locale,
						'Blends run locally on your device from open Fluent Emoji parts (MIT). Nothing is uploaded.',
						'ब्लेन्डहरू खुला Fluent Emoji भागहरू (MIT) बाट तपाईंको उपकरणमै स्थानीय रूपमा तयार हुन्छन्। केही पनि अपलोड हुँदैन।'
					)}
				</p>
			</div>
		</div>
	</div>
</section>

<style>
	.studio-showcase {
		padding: clamp(2.5rem, 4.8vw, 4rem) 0;
		background: var(--surface-container-low);
	}

	.section-head {
		margin-bottom: 1.35rem;
	}

	.section-head.split {
		display: flex;
		align-items: flex-end;
		justify-content: space-between;
		gap: 1rem;
		flex-wrap: wrap;
	}

	.studio-head-copy {
		min-width: 0;
	}

	.title-with-badge {
		display: flex;
		align-items: center;
		gap: 0.65rem;
		flex-wrap: wrap;
		margin-bottom: 0.35rem;
	}

	.title-with-badge h2 {
		margin: 0;
		font-size: var(--type-headline-emphasized);
	}

	.studio-head-copy p {
		margin: 0;
		color: var(--ink-secondary);
		max-width: 58ch;
	}

	/* 10 Real Nepali Presets: M3E shape-morphing chips */
	.presets-strip {
		display: flex;
		flex-wrap: wrap;
		gap: 0.5rem;
		margin-bottom: 1.35rem;
	}

	.preset-pill {
		display: inline-flex;
		align-items: center;
		gap: 0.45rem;
		min-height: 40px;
		padding: 0.36rem 0.9rem;
		border-radius: var(--shape-morph-active);
		border: 1px solid transparent;
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		font-size: 0.85rem;
		font-weight: 600;
		white-space: nowrap;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.preset-pill:hover:not(.active) {
			background: var(--surface-container);
		}
	}

	.preset-pill:active {
		border-radius: var(--radius-sm);
	}

	.preset-pill.active {
		border-radius: var(--radius-pill);
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.preset-icons {
		display: inline-flex;
		align-items: center;
		gap: 2px;
	}

	.mini-vec {
		display: block;
	}

	/* Workspace: two sibling tonal panels */
	.studio-workspace {
		display: grid;
		grid-template-columns: minmax(0, 0.86fr) minmax(0, 1.14fr);
		gap: 1.25rem;
		align-items: stretch;
	}

	@media (max-width: 860px) {
		.studio-workspace {
			grid-template-columns: 1fr;
		}
	}

	.stage-panel,
	.controls-panel {
		background: var(--surface-container-lowest);
		border: 1px solid transparent;
		border-radius: var(--radius-2xl);
		padding: 1.3rem;
		min-width: 0;
	}

	.stage-panel {
		display: flex;
		flex-direction: column;
		justify-content: space-between;
		gap: 1rem;
	}

	.blend-stage {
		width: 100%;
		max-width: 260px;
		aspect-ratio: 1;
		margin: 0.25rem auto;
		border-radius: var(--radius-2xl);
		background: var(--surface-container);
		display: grid;
		place-items: center;
		padding: 0.9rem;
		user-select: none;
	}

	.blend-svg {
		width: 100%;
		height: 100%;
		display: block;
		overflow: visible;
	}

	.badge-plate {
		fill: var(--surface-container-lowest);
		stroke: var(--border-subtle);
		stroke-width: 55;
	}

	.stage-footer {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
		flex-wrap: wrap;
		padding-top: 0.9rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.stage-summary {
		display: flex;
		flex-direction: column;
		line-height: 1.3;
		min-width: 0;
	}

	.stage-summary strong {
		font-family: var(--font-display);
		font-size: 1.05rem;
		color: var(--ink-primary);
	}

	.pair-readout {
		font-size: 0.8rem;
		color: var(--ink-muted);
	}

	.stage-footer .btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	/* Controls */
	.controls-panel {
		display: flex;
		flex-direction: column;
		gap: 1.1rem;
		justify-content: space-between;
	}

	.control-block {
		display: flex;
		flex-direction: column;
		gap: 0.5rem;
	}

	.control-label {
		font-size: 0.84rem;
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.emoji-choices {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(44px, 1fr));
		gap: 0.38rem;
	}

	.emoji-choice {
		height: 44px;
		border-radius: var(--radius-sm);
		border: 1px solid transparent;
		background: var(--surface-container-low);
		display: inline-grid;
		place-items: center;
		cursor: pointer;
		touch-action: manipulation;
		user-select: none;
		transition:
			border-radius var(--motion-spatial-fast),
			background-color var(--motion-effects-fast),
			box-shadow var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.emoji-choice:hover:not(.active) {
			background: var(--surface-container);
		}
	}

	.emoji-choice:active {
		transform: scale(0.95);
	}

	.emoji-choice.active {
		border-radius: var(--radius-pill);
		background: var(--primary-container);
		box-shadow: inset 0 0 0 1.5px var(--accent-primary);
	}

	.studio-privacy-note {
		margin: 0;
		padding-top: 0.8rem;
		border-top: 1px solid var(--outline-hairline);
		font-size: 0.84rem;
		color: var(--ink-muted);
		line-height: 1.5;
	}

	@media (pointer: coarse), (max-width: 47.99rem) {
		.preset-pill {
			min-height: 48px;
		}
		.emoji-choices {
			grid-template-columns: repeat(auto-fill, minmax(48px, 1fr));
		}
		.emoji-choice {
			height: 48px;
		}
	}

	@media (prefers-contrast: more) {
		.stage-panel,
		.controls-panel,
		.preset-pill,
		.emoji-choice {
			border-color: var(--border-control);
		}
	}
</style>
