// The hash of the engine sources that the committed web bundle was built from. Used by the build
// script and by the website's tests, which fail when the bundle is older than the sources.
import { createHash } from 'node:crypto';
import { readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';

export const sha256 = (data) => createHash('sha256').update(data).digest('hex');

/** One hash over the relative paths and contents of every file below `directory`. */
export function hashTree(directory) {
	const files = readdirSync(directory, { recursive: true, withFileTypes: true })
		.filter((entry) => entry.isFile())
		.map((entry) => path.join(entry.parentPath, entry.name))
		.map((file) => ({ file, name: path.relative(directory, file).split(path.sep).join('/') }))
		.sort((a, b) => (a.name < b.name ? -1 : 1));
	return sha256(files.map(({ file, name }) => `${sha256(readFileSync(file))}  ${name}\n`).join(''));
}

const module = 'core/nepali-linguistics/src';

/** @param {string} root repository root */
export const coreHashes = (root) => ({
	commonMainSha256: hashTree(path.join(root, module, 'commonMain')),
	jsMainSha256: hashTree(path.join(root, module, 'jsMain'))
});
