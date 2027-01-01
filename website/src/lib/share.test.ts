import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import { shareCard } from './share';
import { GET } from '../routes/sitemap.xml/+server';

/** Width and height from the frame header of a JPEG. */
function jpegSize(data: Buffer): [number, number] {
	for (let i = 2; i < data.length; i += 2 + data.readUInt16BE(i + 2)) {
		const marker = data[i + 1];
		if (marker === 0xc0 || marker === 0xc2) return [data.readUInt16BE(i + 7), data.readUInt16BE(i + 5)];
	}
	throw new Error('no frame header');
}

async function publicPaths(): Promise<string[]> {
	const response = await GET({ url: new URL('https://example.org/sitemap.xml') } as Parameters<typeof GET>[0]);
	return [...(await response.text()).matchAll(/<loc>([^<]+)<\/loc>/g)].map((m) => new URL(m[1]).pathname);
}

describe('cards of shared links', () => {
	it('gives every public page its own words, not those of the home page', async () => {
		const paths = await publicPaths();
		expect(paths.length).toBeGreaterThan(25);
		const home = shareCard('/');
		for (const p of paths.filter((x) => x !== '/')) {
			expect(shareCard(p).title, p).not.toBe(home.title);
			expect(shareCard(p).image, p).not.toBe(home.image);
		}
	});

	it('shows a different picture for each main part', () => {
		const main = ['/', '/keyboard', '/transliteration', '/playground', '/voice', '/lab', '/lab/words', '/download', '/community'];
		expect(new Set(main.map((p) => shareCard(p).image)).size).toBe(main.length);
	});

	it('uses pictures that exist, in the size networks ask for and small enough for WhatsApp', async () => {
		for (const image of new Set((await publicPaths()).map((p) => shareCard(p).image))) {
			const data = fs.readFileSync(path.resolve('static', image.slice(1)));
			expect(jpegSize(data), image).toEqual([1200, 630]);
			expect(data.length, image).toBeLessThan(300_000);
		}
	});

	it('falls back to the nearest parent, then to the home page', () => {
		expect(shareCard('/lab/something-new')).toEqual(shareCard('/lab'));
		expect(shareCard('/voice/')).toEqual(shareCard('/voice'));
		expect(shareCard('/signin')).toEqual(shareCard('/'));
	});
});
