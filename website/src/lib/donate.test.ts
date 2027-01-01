import fs from 'node:fs';
import path from 'node:path';
import { expect, it } from 'vitest';
import { DONATE_URL } from './donate';

it('has one donation address on the website, in the README and on the GitHub button', () => {
	for (const file of ['README.md', '.github/FUNDING.yml'])
		expect(fs.readFileSync(path.resolve('..', file), 'utf8'), file).toContain(DONATE_URL);
});
