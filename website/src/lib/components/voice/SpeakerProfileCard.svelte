<!--
  Optional, non-identifying speaker details kept under More. Every field defaults to
  "Prefer not to say". Never collects names, contact details, or exact location.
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
		{ value: '18-24', en: '18-24', ne: '१८-२४' },
		{ value: '25-34', en: '25-34', ne: '२५-३४' },
		{ value: '35-44', en: '35-44', ne: '३५-४४' },
		{ value: '45-54', en: '45-54', ne: '४५-५४' },
		{ value: '55-64', en: '55-64', ne: '५५-६४' },
		{ value: '65+', en: '65+', ne: '६५+' }
	];

	const GENDER_OPTIONS: readonly Option[] = [
		{ value: 'prefer_not_to_say', en: 'Prefer not to say', ne: 'भन्न चाहन्नँ' },
		{ value: 'female', en: 'Female', ne: 'महिला' },
		{ value: 'male', en: 'Male', ne: 'पुरुष' },
		{ value: 'non_binary', en: 'Non-binary', ne: 'अन्य पहिचान' },
		{ value: 'other', en: 'Other', ne: 'अन्य' }
	];

	const PROVINCE_OPTIONS: readonly Option[] = [
		{ value: 'prefer_not_to_say', en: 'Prefer not to say', ne: 'भन्न चाहन्नँ' },
		{ value: 'koshi', en: 'Koshi', ne: 'कोशी प्रदेश' },
		{ value: 'madhesh', en: 'Madhesh', ne: 'मधेश प्रदेश' },
		{ value: 'bagmati', en: 'Bagmati', ne: 'बागमती प्रदेश' },
		{ value: 'gandaki', en: 'Gandaki', ne: 'गण्डकी प्रदेश' },
		{ value: 'lumbini', en: 'Lumbini', ne: 'लुम्बिनी प्रदेश' },
		{ value: 'karnali', en: 'Karnali', ne: 'कर्णाली प्रदेश' },
		{ value: 'sudurpashchim', en: 'Sudurpashchim', ne: 'सुदूरपश्चिम प्रदेश' },
		{ value: 'diaspora', en: 'Living abroad', ne: 'विदेशमा बसोबास' }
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
		{ value: 'khas_central', en: 'Central Nepali', ne: 'मध्य / खस नेपाली' },
		{ value: 'eastern', en: 'Eastern Nepali (Purbeli)', ne: 'पूर्वी नेपाली (पूर्वेली)' },
		{ value: 'western', en: 'Western Nepali (Pashchimeli)', ne: 'पश्चिमी नेपाली (पश्चिमेली)' },
		{ value: 'far_western_doteli', en: 'Far-western / Doteli', ne: 'सुदूरपश्चिमी / डोटेली' },
		{ value: 'madhesh_terai', en: 'Madhesh / Terai', ne: 'मधेश / तराई लवज' },
		{ value: 'himalayan', en: 'Himalayan', ne: 'हिमाली लवज' },
		{ value: 'kathmandu_valley', en: 'Kathmandu Valley', ne: 'काठमाडौँ उपत्यका' },
		{ value: 'diaspora', en: 'Nepali abroad', ne: 'प्रवासी नेपाली' },
		{ value: 'other', en: 'Other', ne: 'अन्य' }
	];

	const ENVIRONMENT_OPTIONS: readonly Option[] = [
		{ value: 'prefer_not_to_say', en: 'Prefer not to say', ne: 'भन्न चाहन्नँ' },
		{ value: 'quiet_indoor', en: 'Quiet room', ne: 'शान्त कोठा' },
		{ value: 'normal_room', en: 'Home or office', ne: 'घर वा कार्यालय' },
		{ value: 'outdoor', en: 'Outside', ne: 'बाहिर खुला ठाउँ' },
		{ value: 'public_noisy', en: 'Noisy place', ne: 'हल्ला भएको ठाउँ' }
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
			// Optional speaker details: ignore 404/503 cleanly.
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
						: error.errors[0] ?? t('Could not save.', 'सुरक्षित गर्न सकिएन।')
					: t('Could not save.', 'सुरक्षित गर्न सकिएन।');
		} finally {
			saving = false;
		}
	}
</script>

<details class="speaker-details">
	<summary class="speaker-summary">
		<span>
			{t('About your voice (optional)', 'तपाईंको आवाजको बारेमा (ऐच्छिक)')}
			{#if filledCount > 0}
				<span class="filled-count">
					({formatNumber(filledCount, locale)}/{formatNumber(6, locale)})
				</span>
			{/if}
		</span>
		<svg class="chevron" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
			<path d="M6.5 9.5 12 15l5.5-5.5" />
		</svg>
	</summary>

	<div class="speaker-body stack-sm">
		<p class="helper">
			{t(
				'Helps include all Nepali accents and ages. We never ask for your name or address.',
				'नेपालभरका सबै लवज र उमेर समेट्न मद्दत गर्छ। नाम वा ठेगाना कहिल्यै माग्दैन।'
			)}
		</p>

		<div class="profile-grid">
			<div class="form-field">
				<label for="{uid}-age">{t('Age', 'उमेर')}</label>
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
				<label for="{uid}-native">{t('First language', 'मातृभाषा')}</label>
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
				<label for="{uid}-dialect">{t('Accent', 'लवज')}</label>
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
				<label for="{uid}-env">{t('Place', 'ठाउँ')}</label>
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
				<button type="button" class="btn btn-tonal" disabled={saving} onclick={() => void save()}>
					{#if saving}
						<ExpressiveLoadingIndicator size="sm" label={t('Saving', 'सुरक्षित हुँदैछ')} />
						<span>{t('Saving...', 'सुरक्षित हुँदैछ...')}</span>
					{:else}
						{t('Save', 'सुरक्षित गर्नुहोस्')}
					{/if}
				</button>
			{:else}
				<span class="guest-note">
					{t(
						'Used while this page is open. Sign in to save for later.',
						'यो पृष्ठ खुला हुँदासम्म लागू हुन्छ। पछि पनि राख्न साइन इन गर्नुहोस्।'
					)}
				</span>
			{/if}

			{#if saveStatus === 'saved'}
				<span class="saved-msg" role="status">
					{t('Saved.', 'सुरक्षित भयो।')}
				</span>
			{:else if saveStatus === 'error' && errorMessage}
				<span class="error-msg" role="alert">{errorMessage}</span>
			{/if}
		</div>
	</div>
</details>

<style>
	.speaker-details {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 0.25rem;
	}

	.speaker-summary {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
		min-height: 44px;
		font-size: var(--type-ui);
		font-weight: 600;
		color: var(--ink-primary);
		cursor: pointer;
		list-style: none;
	}

	.speaker-summary::-webkit-details-marker {
		display: none;
	}

	.filled-count {
		font-weight: 500;
		color: var(--ink-muted);
	}

	.chevron {
		fill: none;
		stroke: var(--ink-secondary);
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
		transition: transform var(--motion-spatial-fast);
	}

	.speaker-details[open] .chevron {
		transform: rotate(180deg);
	}

	.speaker-body {
		padding-top: 0.5rem;
	}

	.helper {
		margin: 0;
		font-size: var(--type-meta);
		color: var(--ink-muted);
		line-height: 1.5;
	}

	.profile-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(185px, 100%), 1fr));
		gap: 0.75rem;
	}

	.profile-grid .form-field label {
		font-size: var(--type-meta);
		color: var(--ink-secondary);
	}

	.profile-grid select {
		min-height: 44px;
		font-size: 0.94rem;
		padding: 0.5rem 0.72rem;
		background: var(--surface-container-lowest);
		border-color: var(--border-control);
	}

	.profile-footer {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.75rem;
		padding-top: 0.2rem;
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
</style>