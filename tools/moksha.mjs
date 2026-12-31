import { execFileSync } from 'node:child_process';
import { resolve } from 'node:path';

export const workspace = process.env.MOKSHA_HOME;
export const cli = workspace ? resolve(workspace, 'cli/moksha') : resolve('node_modules/@nirvanacp/cli');
export const gradle = resolve(workspace || cli, 'android/gradlew');

export function runMoksha(...args) {
  execFileSync(process.execPath, [resolve(cli, 'bin/moksha.mjs'), ...args], { stdio: 'inherit' });
}

if (import.meta.main) runMoksha(...process.argv.slice(2));
