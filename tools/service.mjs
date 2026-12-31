import { execFileSync } from 'node:child_process';
import { runMoksha } from './moksha.mjs';
import { createHash } from 'node:crypto';
import { copyFileSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';

const service = resolve(process.env.MOKSHA_SERVELETS_DIR || '../../servelets', 'bookmarks');
if (execFileSync('git', ['status', '--porcelain', '--', '.'], { cwd: service, encoding: 'utf8' }).trim()) {
  throw Error('Build bookmarks from a clean checkout.');
}
const head = execFileSync('git', ['rev-parse', 'HEAD'], { cwd: service, encoding: 'utf8' }).trim();
if (head !== '2bfa5dda92df6035be260908bfe0d289071e4949') throw Error('Unexpected bookmarks source revision.');
runMoksha('servelet', 'check', service);
const assets = resolve('build/generated/services/moksha-services');
mkdirSync(assets, { recursive: true });
const modulePath = resolve(service, 'dist/servelet.wasm');
const digest = createHash('sha256').update(readFileSync(modulePath)).digest('hex');
copyFileSync(modulePath, resolve(assets, 'library.wasm'));
writeFileSync(resolve(assets, 'library.wasm.sha256'), digest);
