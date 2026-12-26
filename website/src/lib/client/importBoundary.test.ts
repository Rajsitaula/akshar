/**
 * Privacy boundary: keyboard, transliteration and engine code must not be able to send what is
 * typed. This walks their import graph and fails if it reaches the API client, or if a module in
 * it names an API path or uses a beacon or socket. Loading static assets with fetch is allowed.
 */
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

const src = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const client = join(src, 'lib/client/api.ts');

const roots = ['lib/engine', 'lib/keyboard', 'routes/keyboard', 'lib/nepaliUnicodePhonetic.ts'];

function files(path: string): string[] {
	if (!existsSync(path)) return [];
	if (statSync(path).isFile()) return [path];
	return readdirSync(path).flatMap((name) => files(join(path, name)));
}

const isSource = (path: string) => /\.(ts|js|mjs|svelte)$/.test(path) && !/\.(test\.ts|d\.ts)$/.test(path);

function resolveImport(from: string, specifier: string): string | null {
	const clean = specifier.split('?')[0];
	let base: string;
	if (clean.startsWith('$lib/')) base = join(src, 'lib', clean.slice(5));
	else if (clean.startsWith('.')) base = resolve(dirname(from), clean);
	else return null;
	for (const candidate of [base, `${base}.ts`, `${base}.js`, base.replace(/\.js$/, '.ts'), join(base, 'index.ts')]) {
		if (existsSync(candidate) && statSync(candidate).isFile()) return candidate;
	}
	return null;
}

const importPattern = /(?:\bfrom\s*|\bimport\s*\(\s*|\bimport\s+)['"]([^'"]+)['"]/g;

function graph(): string[] {
	const queue = roots.flatMap((root) => files(join(src, root))).filter(isSource);
	const seen = new Set(queue);
	while (queue.length > 0) {
		const file = queue.pop()!;
		for (const match of readFileSync(file, 'utf8').matchAll(importPattern)) {
			const target = resolveImport(file, match[1]);
			if (target && isSource(target) && !seen.has(target)) {
				seen.add(target);
				queue.push(target);
			}
		}
	}
	return [...seen];
}

describe('typing code cannot reach the network API', () => {
	const modules = graph();

	it('finds the typing modules', () => {
		expect(modules.some((m) => m.includes('lib/engine/'))).toBe(true);
	});

	it('never imports the API client', () => {
		expect(modules).not.toContain(client);
	});

	it('never names an API path or uses a beacon or socket', () => {
		const offenders = modules
			// Generated engine bundles are build output from core/, checked by their own parity tests.
			.filter((m) => !m.includes('/generated/'))
			.filter((m) => /['"`]\/api\/|sendBeacon|new WebSocket|new EventSource/.test(readFileSync(m, 'utf8')))
			.map((m) => relative(src, m));
		expect(offenders).toEqual([]);
	});
});
