import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const { isNewerVersion, normalizeVersion } = require('../src/updater.js');

test('WindowsParallelUpdater compares SemVer correctly', () => {
  assert.equal(normalizeVersion('v1.3.0-beta'), '1.3.0');
  assert.equal(isNewerVersion('v1.3.1', '1.3.0'), true);
  assert.equal(isNewerVersion('v2.0.0', '1.9.9'), true);
  assert.equal(isNewerVersion('v1.3.0', '1.3.0'), false);
  assert.equal(isNewerVersion('v1.2.9', '1.3.0'), false);
});

test('Shared protocol manifest and windows-app package.json versions stay synchronized', () => {
  const protocol = JSON.parse(
    fs.readFileSync(path.resolve(__dirname, '..', '..', 'shared', 'protocol.json'), 'utf8')
  );
  const winPkg = JSON.parse(
    fs.readFileSync(path.resolve(__dirname, '..', 'package.json'), 'utf8')
  );
  assert.equal(winPkg.version, protocol.appVersion);
  assert.equal(protocol.protocolVersion, 2);
});
