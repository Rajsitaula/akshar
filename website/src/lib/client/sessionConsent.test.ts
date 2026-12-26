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

import { afterEach, describe, expect, it } from 'vitest';
import {
	CC0_CONSENT_KEY,
	readSessionConsent,
	voiceConsentKey,
	writeSessionConsent
} from './sessionConsent';

class MemoryStorage {
	private data = new Map<string, string>();
	getItem(k: string): string | null {
		return this.data.has(k) ? (this.data.get(k) ?? null) : null;
	}
	setItem(k: string, v: string): void {
		this.data.set(k, v);
	}
	removeItem(k: string): void {
		this.data.delete(k);
	}
}

describe('sessionConsent', () => {
	const originalWindow = globalThis.window;

	afterEach(() => {
		if (originalWindow === undefined) {
			// @ts-expect-error restore SSR environment
			delete globalThis.window;
		} else {
			globalThis.window = originalWindow;
		}
	});

	it('returns false during SSR when window is undefined', () => {
		// @ts-expect-error simulate SSR
		delete globalThis.window;
		expect(readSessionConsent(CC0_CONSENT_KEY)).toBe(false);
		expect(() => writeSessionConsent(CC0_CONSENT_KEY, true)).not.toThrow();
	});

	it('never defaults to accepted, remembers acceptance per session, and clears when unchecked', () => {
		const storage = new MemoryStorage();
		// @ts-expect-error minimal browser stub
		globalThis.window = { sessionStorage: storage };

		expect(readSessionConsent(CC0_CONSENT_KEY)).toBe(false);

		writeSessionConsent(CC0_CONSENT_KEY, true);
		expect(readSessionConsent(CC0_CONSENT_KEY)).toBe(true);

		writeSessionConsent(CC0_CONSENT_KEY, false);
		expect(readSessionConsent(CC0_CONSENT_KEY)).toBe(false);
	});

	it('scopes voice consent by consent versionId so wording updates re-prompt automatically', () => {
		const storage = new MemoryStorage();
		// @ts-expect-error minimal browser stub
		globalThis.window = { sessionStorage: storage };

		writeSessionConsent(voiceConsentKey('voice-v1'), true);
		expect(readSessionConsent(voiceConsentKey('voice-v1'))).toBe(true);
		expect(readSessionConsent(voiceConsentKey('voice-v2'))).toBe(false);
	});

	it('handles restricted sessionStorage gracefully without throwing', () => {
		globalThis.window = {
			sessionStorage: {
				getItem() {
					throw new Error('blocked');
				},
				setItem() {
					throw new Error('blocked');
				},
				removeItem() {
					throw new Error('blocked');
				}
			}
		} as unknown as Window & typeof globalThis;
		expect(readSessionConsent(CC0_CONSENT_KEY)).toBe(false);
		expect(() => writeSessionConsent(CC0_CONSENT_KEY, true)).not.toThrow();
	});
});
