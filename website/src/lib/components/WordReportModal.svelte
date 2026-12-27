<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { tick } from 'svelte';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import { ExpressiveLoadingIndicator, ExpressiveToggle } from '$lib/components/m3e';
	// Used only for this form: the account check when it opens, and the report the person sends.
	import { ApiError, getSession, submit, type SubmissionInput } from '$lib/client/api';
	import {
		CC0_CONSENT_KEY,
		readSessionConsent,
		writeSessionConsent
	} from '$lib/client/sessionConsent';
	import { insertTextAtCursor } from '$lib/formHelpers';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { REGION_OPTIONS } from '$lib/vocabTaxonomy';

	export interface WordReportSubmitResult {
		id: string;
		romanized: string;
		corrected: string;
	}

	interface Props {
		open: boolean;
		romanized?: string;
		observed?: string;
		surroundingContext?: string;
		modeHint?: 'report' | 'suggest';
		engineVersion?: string;
		datasetVersion?: string;
		turnstileSiteKey?: string;
		isSignedIn?: boolean;
		triggerEl?: HTMLElement | null;
		onClose: () => void;
		onSubmitted?: (result: WordReportSubmitResult) => void;
	}

	let {
		open,
		romanized = '',
		observed = '',
		surroundingContext = '',
		modeHint = 'report',
		engineVersion = '',
		datasetVersion = 'akshar_ne_v1',
		turnstileSiteKey = '',
		isSignedIn = false,
		triggerEl = null,
		onClose,
		onSubmitted
	}: Props = $props();

	const prefs = usePreferences();

	const LINGUISTIC_CATEGORIES = [
		{ id: '', labelEn: 'Select category (optional)', labelNe: 'भाषिक वर्ग छान्नुहोस् (ऐच्छिक)' },
		{ id: 'spelling', labelEn: 'Standard spelling', labelNe: 'मानक हिज्जे' },
		{ id: 'chat_alias', labelEn: 'Everyday chat spelling', labelNe: 'दैनिक च्याट हिज्जे' },
		{ id: 'morphology', labelEn: 'Suffix or inflected form', labelNe: 'विभक्ति वा रूपायन' },
		{ id: 'proper_noun', labelEn: 'Place or proper name', labelNe: 'स्थान वा व्यक्तिवाचक नाम' },
		{ id: 'dialect', labelEn: 'Regional or dialect word', labelNe: 'क्षेत्रीय वा भाषिका शब्द' },
		{ id: 'loanword', labelEn: 'Loanword or technical term', labelNe: 'आगन्तुक वा प्राविधिक शब्द' }
	] as const;

	const varietyRegions = REGION_OPTIONS.filter((r) => r.group === 'variety');
	const provinceRegions = REGION_OPTIONS.filter((r) => r.group === 'province');

	let dialogEl = $state<HTMLDialogElement | null>(null);
	let romanInputEl = $state<HTMLInputElement | null>(null);
	let correctedInputEl = $state<HTMLInputElement | null>(null);
	let errorSummaryEl = $state<HTMLDivElement | null>(null);
	let returnFocusTarget: HTMLElement | null = null;

	let romanInput = $state('');
	let observedRef = $state('');
	let proposedCorrection = $state('');
	let explanationNote = $state('');
	let linguisticCategory = $state('');
	let selectedVariety = $state('');
	let editedContext = $state('');
	let includeContext = $state(false);
	let cc0Consent = $state(false);
	let turnstileToken = $state('');
	let turnstileResetKey = $state(0);

	let touched = $state<{ roman: boolean; corrected: boolean; consent: boolean }>({
		roman: false,
		corrected: false,
		consent: false
	});
	let romanError = $state('');
	let correctedError = $state('');
	let consentError = $state('');
	let submitErrors = $state<string[]>([]);
	let submitting = $state(false);
	let submittedId = $state<string | null>(null);
	/** Points the account is owed for the last report; 0 when it was sent without one. */
	let pointsPending = $state(0);
	let submittedWithAccount = $state(false);

	/**
	 * Whether an account is signed in, asked only while this dialog is open: nothing is requested
	 * while the page is loaded or while someone types.
	 */
	let account = $state<'checking' | 'signed-in' | 'anonymous'>('checking');
	let accountCheck: Promise<void> = Promise.resolve();
	const signedIn = $derived(isSignedIn || account === 'signed-in');

	async function checkAccount() {
		account = 'checking';
		try {
			account = (await getSession()).user ? 'signed-in' : 'anonymous';
		} catch {
			// No accounts service here (503), or offline: report without one.
			account = 'anonymous';
		}
	}

	let wasOpen = false;

	$effect(() => {
		if (open && !wasOpen) {
			wasOpen = true;
			returnFocusTarget =
				triggerEl ?? (typeof document !== 'undefined' ? (document.activeElement as HTMLElement | null) : null);

			romanInput = romanized.normalize('NFC').trim().slice(0, 80);
			observedRef = observed.normalize('NFC').trim().slice(0, 120);
			proposedCorrection = '';
			explanationNote = '';
			linguisticCategory = '';
			selectedVariety = '';
			editedContext = surroundingContext.normalize('NFC').trim().slice(0, 200);
			includeContext = false;
			cc0Consent = readSessionConsent(CC0_CONSENT_KEY);
			turnstileToken = '';
			touched = { roman: false, corrected: false, consent: false };
			romanError = '';
			correctedError = '';
			consentError = '';
			submitErrors = [];
			submitting = false;
			submittedId = null;
			pointsPending = 0;

			accountCheck = checkAccount();
			void openDialogAndFocus();
		} else if (!open && wasOpen) {
			wasOpen = false;
			if (dialogEl?.open) {
				dialogEl.close();
			}
			restoreTriggerFocus();
		}
	});

	async function openDialogAndFocus() {
		await tick();
		if (dialogEl && !dialogEl.open) {
			try {
				dialogEl.showModal();
			} catch {
				dialogEl.setAttribute('open', '');
			}
		}
		await tick();
		if (romanInput) {
			correctedInputEl?.focus();
		} else {
			romanInputEl?.focus();
		}
	}

	function restoreTriggerFocus() {
		const target = triggerEl ?? returnFocusTarget;
		if (target && typeof target.focus === 'function') {
			target.focus();
		}
	}

	function requestClose() {
		if (submitting) return;
		onClose();
	}

	function validateRomanField(): boolean {
		const val = romanInput.normalize('NFC').trim();
		if (!val) {
			romanError = pickText(
				prefs.locale,
				'Enter the Romanized word you typed.',
				'तपाईंले टाइप गर्नुभएको रोमनाइज्ड शब्द लेख्नुहोस्।'
			);
			return false;
		}
		if (!/[A-Za-z]/.test(val)) {
			romanError = pickText(
				prefs.locale,
				'Romanized word must include Latin letters (a to z).',
				'रोमनाइज्ड शब्दमा अङ्ग्रेजी अक्षर (a देखि z) हुनुपर्छ।'
			);
			return false;
		}
		if (val.length > 80) {
			romanError = pickText(
				prefs.locale,
				'Keep Romanized token within 80 characters.',
				'रोमनाइज्ड शब्द ८० अक्षरभित्र राख्नुहोस्।'
			);
			return false;
		}
		romanError = '';
		return true;
	}

	function validateCorrectedField(): boolean {
		const val = proposedCorrection.normalize('NFC').replace(/\s+/g, ' ').trim();
		const obs = observedRef.normalize('NFC').replace(/\s+/g, ' ').trim();
		if (!val) {
			correctedError = pickText(
				prefs.locale,
				'Enter the proposed Nepali Devanagari correction.',
				'प्रस्तावित सही नेपाली देवनागरी शब्द लेख्नुहोस्।'
			);
			return false;
		}
		if (!/[\u0900-\u097F]/.test(val)) {
			correctedError = pickText(
				prefs.locale,
				'Proposed correction must be written in Nepali Devanagari.',
				'प्रस्तावित सुधार नेपाली देवनागरी लिपिमा हुनुपर्छ।'
			);
			return false;
		}
		if (val.length > 120) {
			correctedError = pickText(
				prefs.locale,
				'Keep proposed correction within 120 characters.',
				'प्रस्तावित सुधार १२० अक्षरभित्र राख्नुहोस्।'
			);
			return false;
		}
		if (obs && val === obs) {
			correctedError = pickText(
				prefs.locale,
				'Proposed correction must differ from the current Nepali output.',
				'प्रस्तावित सुधार हालको नेपाली नतिजाभन्दा फरक हुनुपर्छ।'
			);
			return false;
		}
		correctedError = '';
		return true;
	}

	function validateConsentField(): boolean {
		if (!cc0Consent) {
			consentError = pickText(
				prefs.locale,
				'Tick the CC0-1.0 open dataset consent box before submitting.',
				'पठाउनुअघि CC0-1.0 खुला डाटासेट सहमति बक्समा चिह्न लगाउनुहोस्।'
			);
			return false;
		}
		consentError = '';
		return true;
	}

	async function insertHelperChar(char: string) {
		const { value, nextCaret } = insertTextAtCursor(correctedInputEl, proposedCorrection, char);
		proposedCorrection = value;
		if (touched.corrected) validateCorrectedField();
		await tick();
		if (correctedInputEl) {
			correctedInputEl.focus();
			correctedInputEl.setSelectionRange(nextCaret, nextCaret);
		}
	}

	async function replaceHelperText(text: string) {
		proposedCorrection = text;
		if (touched.corrected) validateCorrectedField();
		await tick();
		if (correctedInputEl) {
			correctedInputEl.focus();
			correctedInputEl.setSelectionRange(text.length, text.length);
		}
	}

	async function copyObservedToCorrection() {
		if (!observedRef) return;
		proposedCorrection = observedRef;
		if (touched.corrected) validateCorrectedField();
		await tick();
		correctedInputEl?.focus();
	}

	function clearContextField() {
		editedContext = '';
		includeContext = false;
	}

	function handleDialogKeydown(event: KeyboardEvent) {
		if (event.isComposing || event.keyCode === 229) return;
		if (event.key === 'Escape') {
			event.preventDefault();
			requestClose();
			return;
		}
		if (event.key !== 'Tab' || !dialogEl) return;

		const focusables = Array.from(
			dialogEl.querySelectorAll<HTMLElement>(
				'button:not([disabled]), input:not([disabled]):not([readonly]), select:not([disabled]), textarea:not([disabled]), a[href], [tabindex]:not([tabindex="-1"])'
			)
		).filter((el) => el.offsetParent !== null);

		if (focusables.length === 0) return;
		const first = focusables[0];
		const last = focusables[focusables.length - 1];

		if (event.shiftKey && document.activeElement === first) {
			event.preventDefault();
			last.focus();
		} else if (!event.shiftKey && document.activeElement === last) {
			event.preventDefault();
			first.focus();
		}
	}

	function handleBackdropClick(event: MouseEvent) {
		if (event.target === dialogEl) {
			requestClose();
		}
	}

	function buildV1ContextString(): string {
		const parts: string[] = [];
		if (linguisticCategory) {
			parts.push(`category:${linguisticCategory}`);
		}
		const cleanNote = explanationNote.normalize('NFC').replace(/\s+/g, ' ').trim();
		if (cleanNote) {
			parts.push(cleanNote);
		}
		if (includeContext) {
			const cleanCtx = editedContext.normalize('NFC').replace(/\s+/g, ' ').trim();
			if (cleanCtx) {
				parts.push(`context:${cleanCtx}`);
			}
		}
		return parts.join(' | ').slice(0, 240);
	}

	function buildLegacyContextNote(cleanObserved: string): string {
		const parts: string[] = [];
		if (cleanObserved) {
			parts.push(`Observed: ${cleanObserved}`);
		}
		if (linguisticCategory) {
			parts.push(`Category: ${linguisticCategory}`);
		}
		if (selectedVariety) {
			parts.push(`Variety: ${selectedVariety}`);
		}
		const cleanNote = explanationNote.normalize('NFC').replace(/\s+/g, ' ').trim();
		if (cleanNote) {
			parts.push(`Note: ${cleanNote}`);
		}
		if (includeContext) {
			const cleanCtx = editedContext.normalize('NFC').replace(/\s+/g, ' ').trim();
			if (cleanCtx) {
				parts.push(`Context: ${cleanCtx}`);
			}
		}
		return parts.join(' | ').slice(0, 400);
	}

	async function handleSubmit(event: SubmitEvent) {
		event.preventDefault();
		if (submitting) return;

		touched = { roman: true, corrected: true, consent: true };
		submitErrors = [];

		const okRoman = validateRomanField();
		const okCorrected = validateCorrectedField();
		const okConsent = validateConsentField();

		if (!okRoman || !okCorrected || !okConsent) {
			await tick();
			if (!okRoman) romanInputEl?.focus();
			else if (!okCorrected) correctedInputEl?.focus();
			return;
		}

		submitting = true;

		const cleanRoman = romanInput.normalize('NFC').replace(/\s+/g, ' ').trim().slice(0, 80);
		const cleanCorrected = proposedCorrection
			.normalize('NFC')
			.replace(/\s+/g, ' ')
			.trim()
			.slice(0, 120);
		const rawObserved = observedRef.normalize('NFC').replace(/\s+/g, ' ').trim();
		const devaOnlyObserved = rawObserved.replace(/[^\u0900-\u097F\u200C\u200D -]/g, '').trim();
		const v1Context = buildV1ContextString();

		try {
			await accountCheck;
			let usedFallback = false;
			let finalOk = false;
			let createdId = 'submitted';
			let earned = 0;
			let apiErrors: string[] = [];

			// Primary path: the Language Lab API. A correction needs the Nepali that was shown; with
			// none (a report started by hand, or an untransliterated token) the pair itself is sent.
			const isCorrection = devaOnlyObserved !== '' && devaOnlyObserved !== cleanCorrected;
			const v1Payload: SubmissionInput = {
				mode: isCorrection ? 'word_correction' : 'transliteration',
				payload: isCorrection
					? {
							observed: devaOnlyObserved.slice(0, 120),
							corrected: cleanCorrected,
							roman: cleanRoman,
							...(v1Context ? { context: v1Context } : {})
						}
					: { roman: cleanRoman, devanagari: cleanCorrected },
				...(selectedVariety ? { variety: selectedVariety } : {}),
				cc0Consent: true,
				consentTextVersion: 'cc0-1.0-v1',
				...(engineVersion ? { engineVersion: engineVersion.slice(0, 40) } : {}),
				...(datasetVersion ? { datasetVersion: datasetVersion.slice(0, 40) } : {}),
				clientBuild: 'web-word-report-v1',
				...(!signedIn && turnstileToken ? { turnstileToken } : {})
			};

			try {
				const result = await submit(v1Payload);
				finalOk = true;
				createdId = result.submission.id;
				earned = result.pointsPending;
			} catch (error) {
				if (!(error instanceof ApiError) || error.status === 0) throw error;
				if (error.status === 503 || error.status === 404) usedFallback = true;
				else apiErrors = error.errors;
			}

			// Graceful fallback for single-service / unconfigured legacy deployments.
			if (usedFallback) {
				const legacyNote = buildLegacyContextNote(rawObserved);
				const legacyRes = await fetch('/api/contributions', {
					method: 'POST',
					headers: { 'Content-Type': 'application/json' },
					credentials: 'same-origin',
					body: JSON.stringify({
						kind: 'transliteration',
						romanizedInput: cleanRoman,
						devanagariText: cleanCorrected,
						...(legacyNote ? { contextNote: legacyNote } : {}),
						isAnonymous: true,
						cc0Consent: true,
						...(turnstileToken ? { turnstileToken } : {})
					})
				});

				let legacyJson: {
					ok?: boolean;
					errors?: string[];
					contribution?: { id?: string };
				} = {};
				try {
					legacyJson = (await legacyRes.json()) as typeof legacyJson;
				} catch {
					// non-JSON response
				}

				if (legacyRes.ok && legacyJson.ok) {
					finalOk = true;
					createdId = legacyJson.contribution?.id ?? 'submitted';
				} else {
					// The older endpoint has no accounts: offer the security check and let them resend.
					account = 'anonymous';
					apiErrors = legacyJson.errors ?? [
						pickText(
							prefs.locale,
							'Could not submit word correction. Please review your entry.',
							'शब्द सुधार पठाउन सकिएन। कृपया आफ्नो विवरण जाँच्नुहोस्।'
						)
					];
				}
			}

			if (finalOk) {
				submittedId = createdId;
				pointsPending = earned;
				submittedWithAccount = signedIn && !usedFallback;
				onSubmitted?.({
					id: createdId,
					romanized: cleanRoman,
					corrected: cleanCorrected
				});
			} else {
				submitErrors = apiErrors;
				await tick();
				errorSummaryEl?.focus();
			}
		} catch {
			submitErrors = [
				pickText(
					prefs.locale,
					'Network error while sending report. Your typing and draft remain safe in this tab.',
					'रिपोर्ट पठाउँदा नेटवर्क त्रुटि भयो। तपाईंको टाइपिङ र मस्यौदा यसै ट्याबमा सुरक्षित छ।'
				)
			];
			await tick();
			errorSummaryEl?.focus();
		} finally {
			submitting = false;
			turnstileResetKey += 1;
		}
	}
</script>

{#if open}
	<dialog
		class="report-dialog"
		bind:this={dialogEl}
		aria-labelledby="word-report-title"
		aria-describedby="word-report-privacy"
		oncancel={(event) => {
			event.preventDefault();
			requestClose();
		}}
		onkeydown={handleDialogKeydown}
		onclick={handleBackdropClick}
	>
		<div class="modal-surface">
			<div class="modal-header">
				<div>
					<h2 id="word-report-title">
						{modeHint === 'suggest'
							? pickText(prefs.locale, 'Suggest a word correction', 'शब्द सुधार सुझाउनुहोस्')
							: pickText(prefs.locale, 'Report an incorrect word', 'गलत शब्द रिपोर्ट गर्नुहोस्')}
					</h2>
					<p id="word-report-privacy" class="privacy-note">
						{pickText(
							prefs.locale,
							"Ordinary typing stays private in your browser. Only the fields shown in this form are sent when you press Submit. Corrections enter moderation before affecting Akshar's dictionary.",
							'सामान्य टाइपिङ तपाईंको ब्राउजरभित्रै गोप्य रहन्छ। तपाईंले पठाउनुहोस् थिच्दा यस फारममा देखाइएका विवरण मात्र पठाइन्छन्। सुधारहरू अक्षरको शब्दकोशमा समावेश हुनुअघि मोडरेसन प्रक्रियामा जान्छन्।'
						)}
					</p>
				</div>
				<button
					type="button"
					class="close-btn"
					aria-label={pickText(prefs.locale, 'Close dialog', 'संवाद बन्द गर्नुहोस्')}
					onclick={requestClose}
				>
					<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
						<path d="M6 6l12 12M18 6L6 18" />
					</svg>
				</button>
			</div>

			{#if submittedId}
				<div class="success-panel" role="status" aria-live="polite">
					<div class="callout callout-forest">
						<strong>
							{pickText(
								prefs.locale,
								'Correction submitted for moderation',
								'सुधार मोडरेसनका लागि पठाइयो'
							)}
						</strong>
						<p class="success-copy">
							{pickText(
								prefs.locale,
								`Thank you. Reference ${submittedId} is now in the community review queue.`,
								`धन्यवाद। सन्दर्भ ${submittedId} सामुदायिक समीक्षा लाममा दर्ता भएको छ।`
							)}
						</p>
						{#if submittedWithAccount}
							<p class="success-copy">
								{pointsPending > 0
									? pickText(
											prefs.locale,
											`${pointsPending} points are pending until a moderator accepts it.`,
											`मोडरेटरले स्वीकार नगरुन्जेल ${pointsPending} अङ्क विचाराधीन रहन्छन्।`
										)
									: pickText(
											prefs.locale,
											'It is saved under your account.',
											'यो तपाईंको खातामा सुरक्षित भयो।'
										)}
								<a href="/profile">{pickText(prefs.locale, 'See my contributions', 'मेरा योगदान हेर्नुहोस्')}</a>
							</p>
						{/if}
					</div>
					<div class="modal-actions">
						<button
							type="button"
							class="btn btn-outline"
							onclick={() => {
								submittedId = null;
								proposedCorrection = '';
								explanationNote = '';
								cc0Consent = readSessionConsent(CC0_CONSENT_KEY);
								touched = { roman: false, corrected: false, consent: false };
							}}
						>
							{pickText(prefs.locale, 'Report another word', 'अर्को शब्द रिपोर्ट गर्नुहोस्')}
						</button>
						<button type="button" class="btn btn-primary" onclick={requestClose}>
							{pickText(prefs.locale, 'Done', 'सम्पन्न')}
						</button>
					</div>
				</div>
			{:else}
				<form class="modal-form" novalidate onsubmit={handleSubmit}>
					{#if submitErrors.length > 0}
						<div
							class="callout callout-crimson error-summary"
							role="alert"
							tabindex="-1"
							bind:this={errorSummaryEl}
						>
							<strong>
								{pickText(
									prefs.locale,
									'Please fix the following before submitting:',
									'पठाउनुअघि कृपया यी कुरा सच्याउनुहोस्:'
								)}
							</strong>
							<ul>
								{#each submitErrors as err (err)}
									<li>{err}</li>
								{/each}
							</ul>
						</div>
					{/if}

					<div class="pair-grid">
						<div class="form-field">
							<label for="wr-roman">
								{pickText(prefs.locale, 'Original Romanized token', 'मूल रोमनाइज्ड शब्द')}
							</label>
							<input
								id="wr-roman"
								type="text"
								lang="en"
								maxlength="80"
								autocomplete="off"
								autocapitalize="off"
								spellcheck="false"
								bind:this={romanInputEl}
								bind:value={romanInput}
								aria-invalid={romanError ? 'true' : undefined}
								aria-describedby="wr-roman-hint"
								onblur={() => {
									touched.roman = true;
									validateRomanField();
								}}
								oninput={() => {
									if (touched.roman) validateRomanField();
								}}
								placeholder={pickText(prefs.locale, 'e.g. bhasha', 'जस्तै: bhasha')}
							/>
							<span id="wr-roman-hint" class="form-hint" class:field-error={Boolean(romanError)}>
								{romanError ||
									pickText(
										prefs.locale,
										'Latin spelling typed in the editor.',
										'सम्पादकमा टाइप गरिएको रोमनाइज्ड हिज्जे।'
									)}
							</span>
						</div>

						<div class="form-field">
							<div class="label-row">
								<label for="wr-observed">
									{pickText(prefs.locale, 'Current Nepali output', 'हालको नेपाली नतिजा')}
								</label>
								{#if observedRef && !proposedCorrection}
									<button
										type="button"
										class="inline-copy-btn"
										onclick={copyObservedToCorrection}
									>
										{pickText(prefs.locale, 'Copy to edit', 'सच्याउन सार्नुहोस्')}
									</button>
								{/if}
							</div>
							<input
								id="wr-observed"
								type="text"
								lang="ne"
								class="deva readonly-input"
								readonly
								value={observedRef || pickText(prefs.locale, '(none selected)', '(छानिएको छैन)')}
								aria-describedby="wr-observed-hint"
							/>
							<span id="wr-observed-hint" class="form-hint">
								{pickText(
									prefs.locale,
									'Read-only reference from your workspace.',
									'तपाईंको कार्यक्षेत्रबाट लिइएको सन्दर्भ नतिजा।'
								)}
							</span>
						</div>
					</div>

					<div class="form-field">
						<label for="wr-corrected">
							{pickText(prefs.locale, 'Proposed Nepali correction', 'प्रस्तावित सही नेपाली शब्द')}
						</label>
						<input
							id="wr-corrected"
							type="text"
							lang="ne"
							class="deva"
							maxlength="120"
							autocomplete="off"
							bind:this={correctedInputEl}
							bind:value={proposedCorrection}
							aria-invalid={correctedError ? 'true' : undefined}
							aria-describedby="wr-corrected-hint"
							onblur={() => {
								touched.corrected = true;
								validateCorrectedField();
							}}
							oninput={() => {
								if (touched.corrected) validateCorrectedField();
							}}
							placeholder={pickText(prefs.locale, 'e.g. भाषा', 'जस्तै: भाषा')}
						/>
						<span
							id="wr-corrected-hint"
							class="form-hint"
							class:field-error={Boolean(correctedError)}
						>
							{correctedError ||
								pickText(
									prefs.locale,
									'Saved in canonical NFC Devanagari Unicode.',
									'मानक NFC देवनागरी युनिकोडमा सुरक्षित गरिन्छ।'
								)}
						</span>
					</div>

					<DevanagariHelperStrip
						defaultOpen={false}
						targetLabel={pickText(
							prefs.locale,
							'Inserts into proposed correction',
							'प्रस्तावित सुधारमा थपिन्छ'
						)}
						onInsert={insertHelperChar}
						onReplace={replaceHelperText}
					/>

					<div class="pair-grid">
						<div class="form-field">
							<label for="wr-category">
								{pickText(
									prefs.locale,
									'Linguistic category (optional)',
									'भाषिक वर्ग (ऐच्छिक)'
								)}
							</label>
							<select id="wr-category" bind:value={linguisticCategory}>
								{#each LINGUISTIC_CATEGORIES as cat (cat.id)}
									<option value={cat.id}>
										{pickText(prefs.locale, cat.labelEn, cat.labelNe)}
									</option>
								{/each}
							</select>
						</div>

						<div class="form-field">
							<label for="wr-variety">
								{pickText(
									prefs.locale,
									'Dialect or province (optional)',
									'भाषिका वा प्रदेश (ऐच्छिक)'
								)}
							</label>
							<select id="wr-variety" bind:value={selectedVariety}>
								<option value="">
									{pickText(
										prefs.locale,
										'General Nepali (all regions)',
										'सामान्य नेपाली (सबै क्षेत्र)'
									)}
								</option>
								<optgroup label={pickText(prefs.locale, 'Varieties & dialects', 'भाषिका र बोलीहरू')}>
									{#each varietyRegions as reg (reg.id)}
										<option value={reg.id}>
											{pickText(prefs.locale, reg.labelEn, reg.labelNe)}
										</option>
									{/each}
								</optgroup>
								<optgroup label={pickText(prefs.locale, 'Provinces', 'प्रदेशहरू')}>
									{#each provinceRegions as reg (reg.id)}
										<option value={reg.id}>
											{pickText(prefs.locale, reg.labelEn, reg.labelNe)}
										</option>
									{/each}
								</optgroup>
							</select>
						</div>
					</div>

					<div class="form-field">
						<label for="wr-note">
							{pickText(
								prefs.locale,
								'Explanation or usage note (optional)',
								'व्याख्या वा प्रयोग टिप्पणी (ऐच्छिक)'
							)}
						</label>
						<textarea
							id="wr-note"
							rows="2"
							maxlength="180"
							bind:value={explanationNote}
							placeholder={pickText(
								prefs.locale,
								'Why this spelling fits better (do not include personal details).',
								'यो हिज्जे किन उपयुक्त छ (व्यक्तिगत विवरण नलेख्नुहोस्)।'
							)}
						></textarea>
					</div>

					<div class="context-section">
						<ExpressiveToggle
							variant="switch"
							checked={includeContext}
							onchange={(next) => (includeContext = next)}
							label={pickText(
								prefs.locale,
								'Include edited surrounding sentence context',
								'सम्पादित वरपरको वाक्य सन्दर्भ समावेश गर्नुहोस्'
							)}
							description={pickText(
								prefs.locale,
								'Off by default for your privacy. Only sent if you turn this on.',
								'गोपनीयताका लागि पूर्वनिर्धारित रूपमा बन्द हुन्छ। तपाईंले सक्रिय गरे मात्र पठाइन्छ।'
							)}
							lang={prefs.locale}
						/>

						<div class="form-field context-editor">
							<div class="label-row">
								<label for="wr-context">
									{pickText(
										prefs.locale,
										'Surrounding context preview (not sent unless checked above)',
										'वरपरको वाक्य सन्दर्भ (माथि चिह्न नलगाएसम्म पठाइँदैन)'
									)}
								</label>
								{#if editedContext}
									<button type="button" class="inline-copy-btn" onclick={clearContextField}>
										{pickText(prefs.locale, 'Clear context', 'सन्दर्भ हटाउनुहोस्')}
									</button>
								{/if}
							</div>
							<textarea
								id="wr-context"
								rows="2"
								lang="ne"
								class="deva"
								maxlength="180"
								bind:value={editedContext}
								placeholder={pickText(
									prefs.locale,
									'Optional example phrase without names, emails, or phone numbers.',
									'नाम, इमेल वा फोन नम्बर नभएको ऐच्छिक उदाहरण वाक्यांश।'
								)}
							></textarea>
						</div>
					</div>

					<div class="consent-block">
						<label class="checkbox-row">
							<input
								type="checkbox"
								bind:checked={cc0Consent}
								aria-invalid={consentError ? 'true' : undefined}
								aria-describedby="wr-consent-error"
								onchange={() => {
									writeSessionConsent(CC0_CONSENT_KEY, cc0Consent);
									touched.consent = true;
									validateConsentField();
								}}
							/>
							<span>
								<strong>
									{pickText(
										prefs.locale,
										'CC0-1.0 open dataset dedication:',
										'CC0-1.0 खुला डाटासेट समर्पण:'
									)}
								</strong>
								{pickText(
									prefs.locale,
									' I confirm this submission contains no personal data and I dedicate it to the public domain under CC0-1.0 for open redistribution in Akshar datasets and offline dictionaries. (Remembered for this session — uncheck anytime.)',
									' यस विवरणमा कुनै व्यक्तिगत जानकारी छैन भनी म पुष्टि गर्दछु र अक्षरको खुला डाटासेट तथा अफलाइन शब्दकोशका लागि यसलाई CC0-1.0 सार्वजनिक डोमेनमा समर्पण गर्दछु। (यो सत्रका लागि याद राखिन्छ — जुनसुकै बेला हटाउन सकिन्छ।)'
								)}
							</span>
						</label>
						<span id="wr-consent-error" class="form-hint" class:field-error={Boolean(consentError)}>
							{consentError}
						</span>
					</div>

					{#if signedIn}
						<p class="form-hint">
							{pickText(
								prefs.locale,
								'You are signed in: this report is saved under your account.',
								'तपाईं साइन इन हुनुहुन्छ: यो रिपोर्ट तपाईंको खातामा सुरक्षित हुन्छ।'
							)}
						</p>
					{:else if account !== 'checking'}
						<TurnstileWidget
							siteKey={turnstileSiteKey}
							onToken={(token) => (turnstileToken = token)}
							resetKey={turnstileResetKey}
						/>
					{/if}

					<div class="modal-actions">
						<button
							type="button"
							class="btn btn-outline"
							disabled={submitting}
							onclick={requestClose}
						>
							{pickText(prefs.locale, 'Cancel', 'रद्द गर्नुहोस्')}
						</button>
						<button type="submit" class="btn btn-primary" disabled={submitting}>
							{#if submitting}
								<ExpressiveLoadingIndicator
									size="sm"
									label={pickText(prefs.locale, 'Submitting correction', 'सुधार पठाउँदैछ')}
								/>
								<span>{pickText(prefs.locale, 'Submitting…', 'पठाउँदैछ…')}</span>
							{:else}
								{pickText(prefs.locale, 'Submit correction', 'सुधार पठाउनुहोस्')}
							{/if}
						</button>
					</div>
				</form>
			{/if}
		</div>
	</dialog>
{/if}

<style>
	.report-dialog {
		width: min(41rem, calc(100% - 1.5rem));
		max-height: min(90dvh, 54rem);
		margin: auto;
		padding: 0;
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		box-shadow: var(--shadow-floating);
		overflow-y: auto;
		overscroll-behavior: contain;
	}

	.report-dialog::backdrop {
		background: var(--surface-scrim);
	}

	.modal-surface {
		padding: clamp(1.25rem, 3vw, 1.75rem);
		display: flex;
		flex-direction: column;
		gap: 1.15rem;
	}

	.modal-header {
		display: flex;
		align-items: flex-start;
		justify-content: space-between;
		gap: 0.9rem;
		padding-bottom: 1rem;
		border-bottom: 1px solid var(--outline-hairline);
	}

	.modal-header h2 {
		margin: 0 0 0.35rem;
		font-size: var(--type-title-emphasized);
	}

	.privacy-note {
		margin: 0;
		font-size: 0.86rem;
		line-height: 1.58;
		color: var(--ink-secondary);
	}

	.close-btn {
		display: inline-grid;
		place-items: center;
		min-width: 44px;
		min-height: 44px;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--surface-container-low);
		color: var(--ink-secondary);
		cursor: pointer;
		flex-shrink: 0;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.close-btn:hover {
			background: var(--surface-container-high);
			color: var(--ink-primary);
		}
	}

	.close-btn:active {
		transform: scale(0.96);
	}

	.close-btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.85;
		stroke-linecap: round;
	}

	.modal-form {
		display: flex;
		flex-direction: column;
		gap: 1rem;
	}

	.modal-form input[type='text'],
	.modal-form select,
	.modal-form textarea {
		background: var(--surface-container-low);
		border-color: var(--outline-hairline);
		transition:
			background-color var(--motion-effects-fast),
			border-color var(--motion-effects-fast);
	}

	.modal-form input[type='text']:focus-visible,
	.modal-form select:focus-visible,
	.modal-form textarea:focus-visible {
		background: var(--surface-container-lowest);
		border-color: var(--focus-ring);
	}

	.pair-grid {
		display: grid;
		grid-template-columns: 1fr;
		gap: 0.9rem;
	}

	@media (min-width: 40rem) {
		.pair-grid {
			grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
		}
	}

	.label-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
		flex-wrap: wrap;
	}

	.inline-copy-btn {
		border: 0;
		background: transparent;
		padding: 0.14rem 0.48rem;
		border-radius: var(--radius-pill);
		font-size: 0.8rem;
		font-weight: 600;
		color: var(--accent-primary-text);
		cursor: pointer;
		white-space: nowrap;
		transition: background-color var(--motion-effects-fast);
	}

	.inline-copy-btn:hover {
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.readonly-input {
		background: var(--surface-container);
		border-color: transparent;
		color: var(--ink-primary);
	}

	.field-error {
		color: var(--status-danger);
		font-weight: 600;
	}

	.context-section {
		display: flex;
		flex-direction: column;
		gap: 0.75rem;
		padding: 0.95rem 1rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
	}

	.context-editor textarea {
		font-size: 1rem;
		background: var(--surface-container-lowest);
	}

	.consent-block {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.error-summary ul {
		margin: 0.4rem 0 0;
		padding-left: 1.2rem;
	}

	.success-panel {
		display: flex;
		flex-direction: column;
		gap: 1.15rem;
	}

	.success-copy {
		margin: 0.35rem 0 0;
		color: var(--ink-primary);
	}

	.modal-actions {
		display: flex;
		align-items: center;
		justify-content: flex-end;
		gap: 0.65rem;
		flex-wrap: wrap;
		padding-top: 0.5rem;
	}

	@media (prefers-contrast: more) {
		.report-dialog,
		.modal-form input[type='text'],
		.modal-form select,
		.modal-form textarea {
			border-color: var(--border-control);
		}
	}
</style>