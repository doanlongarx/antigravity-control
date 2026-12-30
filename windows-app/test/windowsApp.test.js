import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const { isNewerVersion, normalizeVersion } = require('../src/updater.js');
const { buildQuotaRingPng } = require('../src/trayIcon.js');

test('WindowsParallelUpdater compares SemVer correctly', () => {
  assert.equal(normalizeVersion('v1.4.0-beta'), '1.4.0');
  assert.equal(isNewerVersion('v1.4.1', '1.4.0'), true);
  assert.equal(isNewerVersion('v2.0.0', '1.9.9'), true);
  assert.equal(isNewerVersion('v1.4.0', '1.4.0'), false);
  assert.equal(isNewerVersion('v1.3.9', '1.4.0'), false);
});

test('Shared protocol manifest and windows-app package.json versions stay synchronized', () => {
  const protocol = JSON.parse(
    fs.readFileSync(path.resolve(__dirname, '..', '..', 'shared', 'protocol.json'), 'utf8')
  );
  const winPkg = JSON.parse(
    fs.readFileSync(path.resolve(__dirname, '..', 'package.json'), 'utf8')
  );
  assert.equal(winPkg.version, protocol.appVersion);
  assert.equal(protocol.protocolVersion, 20);
});

test('buildQuotaRingPng produces valid PNG signature and buffers for all color thresholds', () => {
  for (const pct of [null, 10, 35, 85, 100]) {
    const png = buildQuotaRingPng(pct, 32);
    assert.ok(Buffer.isBuffer(png));
    assert.equal(png[0], 137);
    assert.equal(png[1], 80); // P
    assert.equal(png[2], 78); // N
    assert.equal(png[3], 71); // G
  }
});
