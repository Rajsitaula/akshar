#!/usr/bin/env node
import fs from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import pg from 'pg';

const { Pool } = pg;
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const migrationsDir = path.join(__dirname, 'migrations');

async function main() {
	const databaseUrl = process.env.DATABASE_URL;
	if (!databaseUrl) {
		console.error('DATABASE_URL is not set. Skipping PostgreSQL migration.');
		process.exit(1);
	}

	const pool = new Pool({ connectionString: databaseUrl });
	const client = await pool.connect();

	try {
		// One runner at a time: a second one waits here, then finds everything applied. The lock
		// belongs to this session, so it is also released if the process dies.
		await client.query("SELECT pg_advisory_lock(hashtext('akshar-migrate'))");
		await client.query(`
			CREATE TABLE IF NOT EXISTS schema_migrations (
				version TEXT PRIMARY KEY,
				applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
			)
		`);

		const appliedRes = await client.query('SELECT version FROM schema_migrations');
		const applied = new Set(appliedRes.rows.map((r) => r.version));

		const files = (await fs.readdir(migrationsDir))
			.filter((f) => f.endsWith('.sql'))
			.sort();

		for (const file of files) {
			if (applied.has(file)) {
				console.log(`Already applied: ${file}`);
				continue;
			}
			const sql = await fs.readFile(path.join(migrationsDir, file), 'utf8');
			console.log(`Applying migration: ${file}`);
			await client.query('BEGIN');
			try {
				await client.query(sql);
				await client.query(
					'INSERT INTO schema_migrations (version) VALUES ($1) ON CONFLICT (version) DO NOTHING',
					[file]
				);
				await client.query('COMMIT');
				console.log(`Applied: ${file}`);
			} catch (err) {
				await client.query('ROLLBACK');
				throw err;
			}
		}
	} finally {
		// Destroying the connection ends the session, which releases the advisory lock.
		client.release(true);
		await pool.end();
	}
}

main().catch((err) => {
	console.error('Migration failed:', err);
	process.exit(1);
});
