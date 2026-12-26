/**
 * The public status filter against a real server: the SQL branch of the in-memory rules in
 * contributionsPrivacy.test.ts. Skipped unless AKSHAR_TEST_DATABASE_URL names a throwaway
 * database; the test migrates it and leaves rows behind.
 */

import { execFileSync } from 'node:child_process';
import path from 'node:path';
import pg from 'pg';
import { describe, expect, it } from 'vitest';
import { ContributionService } from './contributions';
import { getStore } from './db';

const url = process.env.AKSHAR_TEST_DATABASE_URL;

describe.skipIf(!url)('PostgreSQL public contribution listing', () => {
	it('never returns quarantined entries or private fields', async () => {
		execFileSync('node', [path.resolve('db/migrate.mjs')], {
			env: { ...process.env, DATABASE_URL: url },
			encoding: 'utf8'
		});
		process.env.DATABASE_URL = url;
		const service = new ContributionService(getStore());
		const run = Math.random().toString(36).slice(2, 8);
		const sql = new pg.Pool({ connectionString: url, max: 1 });
		try {
			for (const status of ['pending', 'verified', 'disputed', 'rejected']) {
				await sql.query(
					`INSERT INTO contributions (id, kind, status, romanized_input, devanagari_text, moderator_note, is_anonymous, cc0_consent, content_hash)
					 VALUES ($1, 'transliteration', $2, $3, 'घर', 'private note', TRUE, TRUE, $1)`,
					[`${run}-${status}`, status, run]
				);
			}
			const listed = await service.listPublicContributions({ search: run, status: 'all' });
			expect(listed.map((c) => c.status).sort()).toEqual(['pending', 'verified']);
			for (const entry of listed) {
				expect(entry).not.toHaveProperty('moderatorNote');
				expect(entry).not.toHaveProperty('contentHash');
			}
			expect(await service.listPublicContributions({ search: run, status: 'disputed' })).toEqual([]);
		} finally {
			await sql.end();
		}
	});
});
