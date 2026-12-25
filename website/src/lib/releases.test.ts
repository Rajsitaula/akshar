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

import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { COPY } from './i18n';
import {
	CURRENT_RELEASE_TAG,
	DOWNLOAD_EDITIONS,
	FDROID_DISTRIBUTION,
	PLAY_CLOSED_TESTING,
	RELEASE_ARTIFACTS,
	RELEASE_CHANNELS,
	buildSha256VerifyCommands,
	getFdroidQrPayload,
	getReleaseArtifact,
	releaseDownloadUrl
} from './releases';
import {
	ANDROID_SCREENSHOTS,
	HERO_COLLAGE_GRAPHIC,
	LAYOUTS_STRIP_GRAPHIC
} from './screenshots';

describe('Release Metadata, Copy Sync & Screenshot Assets', () => {
	it('keeps i18n home copy synchronized dynamically with CURRENT_RELEASE_TAG', () => {
		expect(COPY.en.home.eyebrow).toContain(CURRENT_RELEASE_TAG);
		expect(COPY.en.home.alphaNoticeBody).toContain(CURRENT_RELEASE_TAG);
		expect(COPY.en.home.ctaDownload).toContain(CURRENT_RELEASE_TAG);
		expect(COPY.ne.home.eyebrow).toContain(CURRENT_RELEASE_TAG);
		expect(COPY.ne.home.alphaNoticeBody).toContain(CURRENT_RELEASE_TAG);
		expect(COPY.ne.home.ctaDownload).toContain(CURRENT_RELEASE_TAG);

		expect(COPY.en.home.eyebrow).not.toContain('v0.1.0-alpha.1');
		expect(COPY.ne.home.eyebrow).not.toContain('v0.1.0-alpha.1');
	});

	it('derives sha256sum verification commands dynamically from DOWNLOAD_EDITIONS', () => {
		expect(DOWNLOAD_EDITIONS).toBe(RELEASE_ARTIFACTS);
		const snippet = buildSha256VerifyCommands(DOWNLOAD_EDITIONS);

		for (const artifact of DOWNLOAD_EDITIONS) {
			expect(artifact.filename).toContain(CURRENT_RELEASE_TAG);
			if (artifact.sha256 !== null) {
				expect(artifact.sha256).toMatch(/^[a-f0-9]{64}$/);
				expect(snippet).toContain(`sha256sum ${artifact.filename}`);
				expect(snippet).toContain(`# Expected: ${artifact.sha256}`);
			} else {
				expect(snippet).toContain('SHA256SUMS.txt');
				expect(snippet).toContain(artifact.filename);
			}
		}

		expect(snippet).not.toContain('v0.1.0-alpha.1');
		const offline = getReleaseArtifact('offline');
		const complete = getReleaseArtifact('voice');
		const full = getReleaseArtifact('full');
		expect(DOWNLOAD_EDITIONS.map((artifact) => artifact.id)).toEqual(['offline', 'voice', 'full']);
		expect(offline.filename).toBe(`akshar-${CURRENT_RELEASE_TAG}-offline.apk`);
		expect(complete.filename).toBe(`akshar-${CURRENT_RELEASE_TAG}-offline-complete.apk`);
		expect(full.filename).toBe(`akshar-${CURRENT_RELEASE_TAG}-full.apk`);
		expect(offline.internetPermission).toBe(false);
		expect(offline.recordAudioPermission).toBe(false);
		expect(complete.internetPermission).toBe(false);
		expect(complete.recordAudioPermission).toBe(true);
		expect(complete.nameEn).toContain('Offline Complete');
		expect(full.internetPermission).toBe(false);
		expect(full.recordAudioPermission).toBe(true);
		expect(releaseDownloadUrl('https://github.com/Rajsitaula/akshar', offline.filename)).toBe(
			`https://github.com/Rajsitaula/akshar/releases/download/${CURRENT_RELEASE_TAG}/${offline.filename}`
		);
	});

	it('publishes verified Google Play Closed Testing links for the Offline Complete Edition', () => {
		expect(PLAY_CLOSED_TESTING.active).toBe(true);
		expect(PLAY_CLOSED_TESTING.packageId).toBe('org.projectakshar.keyboard');
		expect(PLAY_CLOSED_TESTING.edition).toBe('voice');
		expect(PLAY_CLOSED_TESTING.formUrl).toBe('https://forms.gle/YvtEwjhJ9dVjb53t5');
		expect(PLAY_CLOSED_TESTING.optInUrl).toBe(
			'https://play.google.com/apps/testing/org.projectakshar.keyboard'
		);
		expect(PLAY_CLOSED_TESTING.storeUrl).toBe(
			'https://play.google.com/store/apps/details?id=org.projectakshar.keyboard'
		);
	});

	it('publishes F-Droid repository config and Alpha/Beta/Stable channel metadata', () => {
		expect(FDROID_DISTRIBUTION.repoUrl).toBe('https://rajsitaula.github.io/akshar/fdroid/repo');
		expect(FDROID_DISTRIBUTION.packageId).toBe('org.projectakshar.keyboard');
		expect(FDROID_DISTRIBUTION.edition).toBe('offline');
		expect(FDROID_DISTRIBUTION.repoFingerprint).toBe(
			'51:83:6A:65:86:38:59:8F:7F:35:74:86:8C:45:41:37:5D:EC:D3:4B:2F:D8:C7:BF:D5:91:2E:94:8A:E3:1A:3E'
		);
		expect(getFdroidQrPayload()).toBe(
			'fdroidrepos://rajsitaula.github.io/akshar/fdroid/repo?fingerprint=51836A658638598F7F3574868C4541375DECD34B2FD8C7BFD5912E948AE31A3E'
		);
		expect(RELEASE_CHANNELS.map((c) => c.id)).toEqual(['alpha', 'beta', 'stable']);
		expect(RELEASE_CHANNELS[0].active).toBe(true);
		expect(RELEASE_CHANNELS[1].active).toBe(false);
		expect(RELEASE_CHANNELS[2].active).toBe(false);
	});

	it('references real physical-device screenshots present in website/static/screenshots/', () => {
		const staticDir = path.resolve(process.cwd(), 'static');
		const allAssets = [HERO_COLLAGE_GRAPHIC, LAYOUTS_STRIP_GRAPHIC, ...ANDROID_SCREENSHOTS];

		expect(ANDROID_SCREENSHOTS).toHaveLength(7);

		for (const asset of allAssets) {
			expect(asset.src.startsWith('/screenshots/')).toBe(true);
			expect(asset.width).toBeGreaterThan(0);
			expect(asset.height).toBeGreaterThan(0);
			expect(asset.altEn.trim().length).toBeGreaterThan(10);
			expect(asset.altNe.trim().length).toBeGreaterThan(10);

			const diskPath = path.join(staticDir, asset.src.replace(/^\/+/, ''));
			expect(fs.existsSync(diskPath), `Missing screenshot asset: ${diskPath}`).toBe(true);
		}
	});
});
