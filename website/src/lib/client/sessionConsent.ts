/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/**
 * Browser-session consent persistence (`sessionStorage`).
 *
 * Consent checkboxes always start unchecked on a new browser session (never pre-ticked by
 * default). Once the user explicitly ticks a consent box, we remember that choice for the rest
 * of the browser session so they are not forced to re-tick on every word, sentence, or voice
 * prompt. Unchecking clears the session flag immediately.
 */

export const CC0_CONSENT_KEY = 'akshar:consent:cc0-1.0-v1';

export function voiceConsentKey(versionId: string): string {
	return `akshar:consent:voice:${versionId}`;
}

export function readSessionConsent(key: string): boolean {
	if (typeof window === 'undefined') return false;
	try {
		return window.sessionStorage.getItem(key) === '1';
	} catch {
		return false;
	}
}

export function writeSessionConsent(key: string, accepted: boolean): void {
	if (typeof window === 'undefined') return;
	try {
		if (accepted) {
			window.sessionStorage.setItem(key, '1');
		} else {
			window.sessionStorage.removeItem(key);
		}
	} catch {
		// Private browsing or blocked storage: fall back cleanly to in-memory component state.
	}
}
