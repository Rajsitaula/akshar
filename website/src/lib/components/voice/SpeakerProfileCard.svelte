<!--
  Voluntary, non-identifying speaker diversity profile. Every field is optional and defaults to
  "Prefer not to say". Never collects legal names, contact details, or precise location.
-->
<script lang="ts">
	import { untrack } from 'svelte';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';
	import {
		ApiError,
		getSpeakerProfile,
		updateSpeakerProfile,
		type SpeakerProfile
	} from '$lib/client/api';
	import { pickText, type Locale } from '$lib/i18n';
	import { formatNumber } from '$lib/voice/format';

	interface Props {
		locale: Locale;
		signedIn: boolean;
		onChange?: (profile: SpeakerProfile) => void;
	}

	let { locale, signedIn, onChange }: Props = $props();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(locale, en, ne);

	const EMPTY_PROFILE: SpeakerProfile = {
		ageRange: 'prefer_not_to_say',
		gender: 'prefer_not_to_say',
		province: 'prefer_not_to_say',
		nativeLanguage: 'prefer_not_to_say',
		dialectAccent: 'prefer_not_to_say',
		recordingEnvironment: 'prefer_not_to_say'
	};

	let profile = $state<SpeakerProfile>({ ...EMPTY_PROFILE });
	let loadedForUser = $state(false);
	let saving = $state(false);
	let saveStatus = $state<'idle' | 'saved' | 'error'>('idle');
	let errorMessage = $state('');

	type Option = { value: string; en: string; ne: string };

	const AGE_OPTIONS: readonly Option[] = [
		{ value: 'prefer_not_to_say', en: 'Prefer not to say', ne: 'भन्न चाहन्नँ' },
		{ value: '18-24', en: '18–24', ne: '१८–२४' },
		{ value: '25-34', en: '25–34', ne: '२५–३४' },
		{ value: '35-44', en: '35–44', ne: '३५–४४' },
		{ value: '45-54', en: '45–54', ne: '४५–५४' },
		{ value: '55-64', en: '55–64', ne: '५५–६४' },
		{ value: '65+', en: '65+', ne: '६५+' }
	];

	const GENDER_OPTIONS: readonly Option[] = [
		{ value: 'prefer_not_to_say', en: 'Prefer not to say', ne: 'भन्न चाहन्नँ' },
		{ value: 'female', en: 'Female', ne: 'महिला' },
		{ value: 'male', en: 'Male', ne: 'पुरुष' },
		{ value: 'non_binary', en: 'Non-binary', ne: 'गैर-द्विआधारी' },
		{ value: 'other', en: 'Other', ne: 'अन्य' }
	];

	const PROVINCE_OPTIONS: readonly Option[] = [
		{ value: 'prefer_not_to_say', en: 'Prefer not to say', ne: 'भन्न चाहन्नँ' },
		{ value: 'koshi', en: 'Koshi Province', ne: 'कोशी प्रदेश' },
		{ value: 'madhesh', en: 'Madhesh Province', ne: 'मधेश प्रदेश' },
		{ value: 'bagmati', en: 'Bagmati Province', ne: 'बागमती प्रदेश' },
		{ value: 'gandaki', en: 'Gandaki Province', ne: 'गण्डकी प्रदेश' },
		{ value: 'lumbini', en: 'Lumbini Province', ne: 'लुम्बिनी प्रदेश' },
		{ value: 'karnali', en: 'Karnali Province', ne: 'कर्णाली प्रदेश' },
		{ value: 'sudurpashchim', en: 'Sudurpashchim Province', ne: 'सुदूरपश्चिम प्रदेश' },
		{ value: 'diaspora', en: 'Nepali diaspora (abroad)', ne: 'प्रवास (विदेश)' }
	];

	const NATIVE_LANGUAGE_OPTIONS: readonly Option[] = [
		{ value: 'prefer_not_to_say', en: 'Prefer not to say', ne: 'भन्न चाहन्नँ' },
		{ value: 'nepali', en: 'Nepali', ne: 'नेपाली' },
		{ value: 'maithili', en: 'Maithili', ne: 'मैथिली' },
		{ value: 'bhojpuri', en: 'Bhojpuri', ne: 'भोजपुरी' },
		{ value: 'tharu', en: 'Tharu', ne: 'थारू' },
		{ value: 'tamang', en: 'Tamang', ne: 'तामाङ' },
		{ value: 'nepal_bhasha', en: 'Nepal Bhasha (Newari)', ne: 'नेपाल भाषा (नेवारी)' },
		{ value: 'magar', en: 'Magar', ne: 'मगर' },
		{ value: 'gurung', en: 'Gurung', ne: 'गुरुङ' },
		{ value: 'rai_kirat', en: 'Rai / Kirat', ne: 'राई / किराँत' },
		{ value: 'limbu', en: 'Limbu', ne: 'लिम्बू' },
		{ value: 'doteli', en: 'Doteli', ne: 'डोटेली' },
		{ value: 'sherpa', en: 'Sherpa', ne: 'शेर्पा' },
		{ value: 'other', en: 'Other', ne: 'अन्य' }
	];

	const DIALECT_OPTIONS: readonly Option[] = [
		{ value: 'prefer_not_to_say', en: 'Prefer not to say', ne: 'भन्न चाहन्नँ' },
		{ value: 'khas_central', en: 'Central / Khas Nepali', ne: 'मध्य / खस नेपाली' },
		{ value: 'eastern', en: 'Eastern Nepali (Purbeli)', ne: 'पूर्वी नेपाली (पूर्वेली)' },
		{ value: 'western', en: 'Western Nepali (Pashchimeli)', ne: 'पश्चिमी नेपाली (पश्चिमेली)' },
		{ value: 'far_western_doteli', en: 'Far-western / Doteli', ne: 'सुदूरपश्चिमी / डोटेली' },
		{ value: 'madhesh_terai', en: 'Madhesh / Terai accent', ne: 'मधेश / तराई लवज' },
		{ value: 'himalayan', en: 'Himalayan accent', ne: 'हिमाली लवज' },
		{ value: 'kathmandu_valley', en: 'Kathmandu Valley', ne: 'काठमाडौँ उपत्यका' },
		{ value: 'diaspora', en: 'Diaspora Nepali', ne: 'प्रवासी नेपाली' },
		{ value: 'other', en: 'Other', ne: 'अन्य' }
	];

	const ENVIRONMENT_OPTIONS: readonly Option[] = [
		{ value: 'prefer_not_to_say', en: 'Prefer not to say', ne: 'भन्न चाहन्नँ' },
		{ value: 'quiet_indoor', en: 'Quiet indoor room', ne: 'शान्त कोठा' },
		{ value: 'normal_room', en: 'Normal home / office', ne: 'सामान्य घर / कार्यालय' },
		{ value: 'outdoor', en: 'Outdoors', ne: 'बाहिर खुला ठाउँ' },
		{ value: 'public_noisy', en: 'Public / background noise', ne: 'सार्वजनिक / हल्ला भएको ठाउँ' }
	];

	const filledCount = $derived(
		[
			profile.ageRange,
			profile.gender,
			profile.province,
			profile.nativeLanguage,
			profile.dialectAccent,
			profile.recordingEnvironment
		].filter((v) => v && v !== 'prefer_not_to_say').length
	);

	async function loadProfile() {
		try {
			const res = await getSpeakerProfile();
			if (res?.profile) {
				profile = {
					ageRange: res.profile.ageRange || 'prefer_not_to_say',
					gender: res.profile.gender || 'prefer_not_to_say',
					province: res.profile.province || 'prefer_not_to_say',
					nativeLanguage: res.profile.nativeLanguage || 'prefer_not_to_say',
					dialectAccent: res.profile.dialectAccent || 'prefer_not_to_say',
					recordingEnvironment: res.profile.recordingEnvironment || 'prefer_not_to_say',
					updatedAt: res.profile.updatedAt
				};
				onChange?.({ ...profile });
			}
		} catch {
			// Voluntary profile: ignore 404/503 cleanly.
		}
	}

	$effect(() => {
		if (signedIn && !loadedForUser) {
			loadedForUser = true;
			untrack(() => void loadProfile());
		} else if (!signedIn && loadedForUser) {
			loadedForUser = false;
		}
	});

	function handleFieldChange() {
		saveStatus = 'idle';
		errorMessage = '';
		onChange?.({ ...profile });
	}

	async function save() {
		if (!signedIn || saving) return;
		saving = true;
		saveStatus = 'idle';
		errorMessage = '';
		try {
			const res = await updateSpeakerProfile({
				ageRange: profile.ageRange,
				gender: profile.gender,
				province: profile.province,
				nativeLanguage: profile.nativeLanguage,
				dialectAccent: profile.dialectAccent,
				recordingEnvironment: profile.recordingEnvironment
			});
			if (res?.profile) {
				profile = { ...profile, ...res.profile };
			}
			onChange?.({ ...profile });
			saveStatus = 'saved';
		} catch (error) {
			saveStatus = 'error';
			errorMessage =
				error instanceof ApiError
					? locale === 'ne' && error.errorsNe[0]
						? error.errorsNe[0]
						: error.errors[0] ?? t('Could not save profile.', 'विवरण सुरक्षित गर्न सकिएन।')
					: t('Could not save profile.', 'विवरण सुरक्षित गर्न सकिएन।');
		} finally {
			saving = false;
		}
	}
</script>

<details class="diversity-card">
	<summary class="diversity-summary">
		<div class="summary-title">
			<span class="summary-heading">
				{t('Voluntary speaker diversity profile', 'ऐच्छिक वक्ता विविधता विवरण')}
			</span>
			<span class="summary-sub">
				{t(
					'Helps balance accents, ages, and regions across Nepal. Never asks for your name or address.',
					'नेपालभरका लवज, उमेर र क्षेत्र सन्तुलनमा राख्न मद्दत गर्छ। नाम वा ठेगाना कहिल्यै माग्दैन।'
				)}
			</span>
		</div>
		<div class="summary-trailing">
			<span class="badge">
				{#if filledCount > 0}
					{t(
						`${formatNumber(filledCount, locale)} of 6 shared`,
						`६ मध्ये ${formatNumber(filledCount, locale)} साझा`
					)}
				{:else}
					{t('All optional', 'सबै ऐच्छिक')}
				{/if}
			</span>
			<svg class="summary-chevron" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
				<path d="M6.5 9.5 12 15l5.5-5.5" />
			</svg>
		</div>
	</summary>

	<div class="diversity-body stack-sm">
		<div class="profile-grid">
			<div class="form-field">
				<label for="{uid}-age">{t('Age range', 'उमेर समूह')}</label>
				<select id="{uid}-age" bind:value={profile.ageRange} onchange={handleFieldChange} disabled={saving}>
					{#each AGE_OPTIONS as opt (opt.value)}
						<option value={opt.value}>{t(opt.en, opt.ne)}</option>
					{/each}
				</select>
			</div>

			<div class="form-field">
				<label for="{uid}-gender">{t('Gender', 'लिङ्ग')}</label>
				<select id="{uid}-gender" bind:value={profile.gender} onchange={handleFieldChange} disabled={saving}>
					{#each GENDER_OPTIONS as opt (opt.value)}
						<option value={opt.value}>{t(opt.en, opt.ne)}</option>
					{/each}
				</select>
			</div>

			<div class="form-field">
				<label for="{uid}-province">{t('Province', 'प्रदेश')}</label>
				<select id="{uid}-province" bind:value={profile.province} onchange={handleFieldChange} disabled={saving}>
					{#each PROVINCE_OPTIONS as opt (opt.value)}
						<option value={opt.value}>{t(opt.en, opt.ne)}</option>
					{/each}
				</select>
			</div>

			<div class="form-field">
				<label for="{uid}-native">{t('Native language', 'मातृभाषा')}</label>
				<select
					id="{uid}-native"
					bind:value={profile.nativeLanguage}
					onchange={handleFieldChange}
					disabled={saving}
				>
					{#each NATIVE_LANGUAGE_OPTIONS as opt (opt.value)}
						<option value={opt.value}>{t(opt.en, opt.ne)}</option>
					{/each}
				</select>
			</div>

			<div class="form-field">
				<label for="{uid}-dialect">{t('Nepali dialect / accent', 'नेपाली भाषिका / लवज')}</label>
				<select
					id="{uid}-dialect"
					bind:value={profile.dialectAccent}
					onchange={handleFieldChange}
					disabled={saving}
				>
					{#each DIALECT_OPTIONS as opt (opt.value)}
						<option value={opt.value}>{t(opt.en, opt.ne)}</option>
					{/each}
				</select>
			</div>

			<div class="form-field">
				<label for="{uid}-env">{t('Recording environment', 'रेकर्डिङ वातावरण')}</label>
				<select
					id="{uid}-env"
					bind:value={profile.recordingEnvironment}
					onchange={handleFieldChange}
					disabled={saving}
				>
					{#each ENVIRONMENT_OPTIONS as opt (opt.value)}
						<option value={opt.value}>{t(opt.en, opt.ne)}</option>
					{/each}
				</select>
			</div>
		</div>

		<div class="profile-footer">
			{#if signedIn}
				<button type="button" class="btn btn-tonal btn-sm" disabled={saving} onclick={() => void save()}>
					{#if saving}
						<ExpressiveLoadingIndicator size="sm" label={t('Saving', 'सुरक्षित हुँदैछ')} />
						<span>{t('Saving…', 'सुरक्षित हुँदैछ…')}</span>
					{:else}
						{t('Save diversity profile', 'विविधता विवरण सुरक्षित गर्नुहोस्')}
					{/if}
				</button>
			{:else}
				<span class="guest-note">
					{t(
						'Applied to recordings in this session. Sign in to save across sessions.',
						'यस सत्रका रेकर्डिङमा लागू हुन्छ। सधैँ सुरक्षित राख्न साइन इन गर्नुहोस्।'
					)}
				</span>
			{/if}

			{#if saveStatus === 'saved'}
				<span class="saved-msg" role="status">
					{t('✓ Saved to your profile', '✓ तपाईंको प्रोफाइलमा सुरक्षित भयो')}
				</span>
			{:else if saveStatus === 'error' && errorMessage}
				<span class="error-msg" role="alert">{errorMessage}</span>
			{/if}
		</div>
	</div>
</details>

<style>
	.diversity-card {
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-xl);
		background: var(--surface-container);
		padding: 0.9rem 1.1rem;
		transition: background-color var(--motion-effects-fast);
	}

	.diversity-summary {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.55rem 1rem;
		cursor: pointer;
		list-style: none;
	}

	.diversity-summary::-webkit-details-marker {
		display: none;
	}

	.summary-title {
		display: flex;
		flex-direction: column;
		gap: 0.15rem;
		min-width: 0;
		flex: 1 1 16rem;
	}

	.summary-heading {
		font-size: var(--type-ui);
		font-weight: 700;
		color: var(--ink-primary);
	}

	.summary-sub {
		font-size: var(--type-meta);
		color: var(--ink-muted);
		line-height: 1.48;
	}

	.summary-trailing {
		display: inline-flex;
		align-items: center;
		gap: 0.5rem;
	}

	.summary-chevron {
		fill: none;
		stroke: var(--ink-secondary);
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
		transition: transform var(--motion-spatial-fast);
	}

	.diversity-card[open] .summary-chevron {
		transform: rotate(180deg);
	}

	.diversity-body {
		margin-top: 0.95rem;
		padding-top: 0.95rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.profile-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(210px, 100%), 1fr));
		gap: 0.8rem;
	}

	.profile-grid .form-field label {
		font-size: var(--type-meta);
		color: var(--ink-secondary);
	}

	.profile-grid select {
		min-height: 40px;
		font-size: 0.92rem;
		padding: 0.45rem 0.72rem;
		background: var(--surface-container-lowest);
		border-color: var(--outline-hairline);
	}

	.profile-footer {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.75rem;
		padding-top: 0.3rem;
	}

	.guest-note {
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.saved-msg {
		font-size: var(--type-meta);
		font-weight: 700;
		color: var(--status-success);
	}

	.error-msg {
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--status-danger);
	}

	@media (prefers-contrast: more) {
		.diversity-card,
		.profile-grid select {
			border-color: var(--border-control);
		}
	}
</style>
