import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import WebSocket from 'ws';

import { IgnoreFilter, listProjectFiles } from '../src/sync/ignoreFilter.js';
import { DriveSyncEngine } from '../src/sync/syncEngine.js';
import { SyncStateStore } from '../src/sync/syncState.js';
import { WorkspaceFileWatcher } from '../src/sync/fileWatcher.js';
import { DesktopBridgeServer } from '../src/bridge/bridgeServer.js';
import { AgyRunner, resolveAgyBinaryPath, isBenignAgyStderrWarning } from '../src/bridge/agyRunner.js';
import { InternetTunnelManager, findExistingCloudflared, isCloudflareRateLimited } from '../src/bridge/internetTunnel.js';
import { AntigravityDesktopInjector, parseModelButtonText, parsePermissionButtonText } from '../src/bridge/desktopInjector.js';
import {
  encryptDuoEnvelope,
  decryptDuoEnvelope,
  computeDuoTopicHash,
  buildMqttPublishPacket,
  parseMqttPackets,
} from '../src/bridge/duoRelay.js';
import { QuotaStore } from '../src/quota/quotaStore.js';
import { NativeTranscriptWatcher, parseTranscriptText } from '../src/sync/nativeTranscriptWatcher.js';
import { parseGithubRepoFromRemote } from '../src/bridge/gitService.js';
import { parseAgyModelsOutput, parseOfficialModelsMarkdown } from '../src/models/modelCatalog.js';
import {
  buildOidcAuthorizeUrl,
  parseAndValidateOidcIdToken,
  parseGoogleOAuthCredentialsJson,
  isKnownAndroidClientId,
  ANDROID_ONLY_CLIENT_ID,
} from '../src/drive/driveAuth.js';
import { hashBuffer } from '../src/utils/hash.js';

function createTempDir(prefix) {
  return fs.mkdtempSync(path.join(os.tmpdir(), prefix));
}

class MockDriveClient {
  constructor() {
    this.auth = { isSignedIn: () => true, getAccountInfo: () => ({ email: 'dev@example.com' }) };
    this.nextId = 1;
    this.nodes = new Map(); // id -> { id, parentId, name, mimeType, buf, md5Checksum, modifiedTime, trashed }
  }

  async ensureFolder(parentId, name) {
    for (const node of this.nodes.values()) {
      if (!node.trashed && node.parentId === parentId && node.name === name && node.mimeType === 'application/vnd.google-apps.folder') {
        return node.id;
      }
    }
    const id = `folder_${this.nextId++}`;
    this.nodes.set(id, {
      id,
      parentId,
      name,
      mimeType: 'application/vnd.google-apps.folder',
      modifiedTime: new Date().toISOString(),
      trashed: false,
    });
    return id;
  }

  async ensureFolderPath(rootId, segments) {
    let cur = rootId;
    for (const s of segments) cur = await this.ensureFolder(cur, s);
    return cur;
  }

  async listChildren(folderId) {
    return Array.from(this.nodes.values()).filter((n) => !n.trashed && n.parentId === folderId);
  }

  async listTreeFiles(folderId, prefix = '') {
    const out = [];
    for (const child of await this.listChildren(folderId)) {
      const relPath = prefix ? `${prefix}/${child.name}` : child.name;
      if (child.mimeType === 'application/vnd.google-apps.folder') {
        out.push(...(await this.listTreeFiles(child.id, relPath)));
      } else {
        out.push({
          id: child.id,
          name: child.name,
          relPath,
          md5Checksum: child.md5Checksum,
          modifiedTime: child.modifiedTime,
          size: child.buf.length,
        });
      }
    }
    return out;
  }

  async uploadFile(parentId, name, buffer, existingFileId = null) {
    const id = existingFileId || `file_${this.nextId++}`;
    const md5Checksum = hashBuffer(buffer, 'md5');
    const modifiedTime = new Date(Date.now() + 1000).toISOString();
    const existing = existingFileId ? this.nodes.get(existingFileId) : null;
    const node = {
      id,
      parentId: existing ? existing.parentId : parentId,
      name,
      mimeType: 'text/plain',
      buf: Buffer.from(buffer),
      md5Checksum,
      modifiedTime,
      trashed: false,
    };
    this.nodes.set(id, node);
    return { id, name, md5Checksum, modifiedTime, size: buffer.length };
  }

  async uploadLocalFile(projectFolderId, relPath, localFullPath, existingFileId = null) {
    const parts = relPath.split('/');
    const fileName = parts.pop();
    const parentId = parts.length ? await this.ensureFolderPath(projectFolderId, parts) : projectFolderId;
    return this.uploadFile(parentId, fileName, fs.readFileSync(localFullPath), existingFileId);
  }

  async downloadFileToPath(fileId, destFullPath) {
    const node = this.nodes.get(fileId);
    fs.mkdirSync(path.dirname(destFullPath), { recursive: true });
    fs.writeFileSync(destFullPath, node.buf);
    return node.buf;
  }

  async trashFile(fileId) {
    const node = this.nodes.get(fileId);
    if (node) node.trashed = true;
  }

  async upsertJsonFile(parentId, fileName, obj) {
    const existing = (await this.listChildren(parentId)).find((c) => c.name === fileName);
    return this.uploadFile(parentId, fileName, Buffer.from(JSON.stringify(obj)), existing?.id || null);
  }

  async downloadJsonFile(fileId) {
    const node = this.nodes.get(fileId);
    return JSON.parse(node.buf.toString('utf8'));
  }

  async getChangesStartPageToken() {
    return 'tok_1';
  }

  async listChanges(pageToken) {
    return { changes: this.mockChanges || [], newStartPageToken: `${pageToken}_next` };
  }
}

test('IgnoreFilter skips build/, .gradle/, node_modules/, .git/, .gitignore, and large files', () => {
  const dir = createTempDir('agy-ignore-');
  fs.writeFileSync(path.join(dir, '.gitignore'), 'secrets.env\ncustom_out/\n');
  fs.mkdirSync(path.join(dir, 'src'), { recursive: true });
  fs.mkdirSync(path.join(dir, 'build', 'outputs'), { recursive: true });
  fs.mkdirSync(path.join(dir, '.gradle', 'caches'), { recursive: true });
  fs.mkdirSync(path.join(dir, 'node_modules', 'ws'), { recursive: true });
  fs.mkdirSync(path.join(dir, '.git', 'objects'), { recursive: true });
  fs.mkdirSync(path.join(dir, 'custom_out'), { recursive: true });

  fs.writeFileSync(path.join(dir, 'src', 'Main.kt'), 'fun main() {}');
  fs.writeFileSync(path.join(dir, 'build', 'outputs', 'app.apk'), 'bin');
  fs.writeFileSync(path.join(dir, '.gradle', 'caches', 'x.bin'), 'bin');
  fs.writeFileSync(path.join(dir, 'node_modules', 'ws', 'index.js'), 'js');
  fs.writeFileSync(path.join(dir, '.git', 'objects', 'abc'), 'git');
  fs.writeFileSync(path.join(dir, 'secrets.env'), 'SECRET=1');
  fs.writeFileSync(path.join(dir, 'custom_out', 'gen.txt'), 'out');

  const { files } = listProjectFiles(dir);
  const rels = files.map((f) => f.relPath).sort();
  assert.deepEqual(rels, ['.gitignore', 'src/Main.kt']);

  const filter = new IgnoreFilter({ projectRoot: dir, maxFileSizeMB: 1 });
  assert.equal(filter.shouldIgnore('src/big.bin', false, 2 * 1024 * 1024), true);
  assert.equal(filter.shouldIgnore('profiles/user/EBWebView/Default/Cache/data_0', false, 200), true);
  assert.equal(filter.shouldIgnore('profiles/user/EBWebView/BrowserMetrics/m.pma', false, 200), true);
  assert.equal(filter.shouldIgnore('src/small.kt', false, 1024), false);

  fs.rmSync(dir, { recursive: true, force: true });
});

test('DriveSyncEngine performs 2-way sync (PC -> Drive -> Android edits -> PC)', async () => {
  const root = createTempDir('agy-sync-root-');
  const statePath = path.join(root, '.state.json');
  const projDir = path.join(root, 'DemoApp');
  fs.mkdirSync(path.join(projDir, 'src'), { recursive: true });
  fs.mkdirSync(path.join(projDir, 'node_modules', 'pkg'), { recursive: true });
  fs.writeFileSync(path.join(projDir, 'src', 'App.kt'), 'val v = 1\n');
  fs.writeFileSync(path.join(projDir, 'node_modules', 'pkg', 'junk.js'), 'ignore me');

  const config = {
    deviceId: 'test-pc-1',
    deviceName: 'Test-PC',
    watchRoots: [root],
    driveRootFolderName: 'AntigravityControl',
    bridge: { enabled: true, port: 4810 },
  };
  const drive = new MockDriveClient();
  const watcher = new WorkspaceFileWatcher(config);
  const engine = new DriveSyncEngine({ config, driveClient: drive, watcher });
  engine.stateStore = new SyncStateStore(statePath);

  // 1. Initial sync uploads src/App.kt and ignores node_modules
  const r1 = await engine.syncAll();
  assert.equal(r1.status, 'synced');
  assert.equal(r1.uploaded, 1);
  assert.equal(r1.downloaded, 0);

  // 2. Simulate Android editing src/App.kt and adding README.md directly on Google Drive while PC is off
  const { projectsRootId } = await engine.ensureDriveRoots();
  const demoFolderId = await drive.ensureFolder(projectsRootId, 'DemoApp');
  const tree = await drive.listTreeFiles(demoFolderId);
  const appFile = tree.find((f) => f.relPath === 'src/App.kt');
  assert.ok(appFile);
  await drive.uploadFile(null, 'App.kt', Buffer.from('val v = 2 // edited on Android\n'), appFile.id);
  await drive.uploadFile(demoFolderId, 'README.md', Buffer.from('# Created on Android\n'), null);

  // 3. PC boots back up and syncs -> pulls both changes!
  const r2 = await engine.syncAll();
  assert.equal(r2.downloaded, 2);
  assert.equal(fs.readFileSync(path.join(projDir, 'src', 'App.kt'), 'utf8'), 'val v = 2 // edited on Android\n');
  assert.equal(fs.readFileSync(path.join(projDir, 'README.md'), 'utf8'), '# Created on Android\n');

  fs.rmSync(root, { recursive: true, force: true });
});

test('DesktopBridgeServer serves REST API, auth, file read/write, and WebSocket shell execution', async () => {
  const root = createTempDir('agy-bridge-root-');
  const projDir = path.join(root, 'HelloProj');
  fs.mkdirSync(projDir, { recursive: true });
  fs.writeFileSync(path.join(projDir, 'hello.txt'), 'world');

  const config = {
    deviceId: 'bridge-test',
    deviceName: 'Bridge-PC',
    watchRoots: [root],
    bridge: { enabled: true, host: '127.0.0.1', port: 0, token: 'secret-token-123', agyPath: 'agy' },
  };
  const drive = new MockDriveClient();
  const watcher = new WorkspaceFileWatcher(config);
  const engine = new DriveSyncEngine({ config, driveClient: drive, watcher });
  const agyRunner = new AgyRunner(config);
  const bridge = new DesktopBridgeServer({
    config,
    watcher,
    syncEngine: engine,
    agyRunner,
    driveAuth: drive.auth,
  });

  await bridge.start();
  const port = bridge.server.address().port;
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    // Unauthorized check
    const unauth = await fetch(`${baseUrl}/api/health`);
    assert.equal(unauth.status, 401);

    // Authorized health check
    const healthRes = await fetch(`${baseUrl}/api/health`, {
      headers: { Authorization: 'Bearer secret-token-123' },
    });
    assert.equal(healthRes.status, 200);
    const health = await healthRes.json();
    assert.equal(health.deviceName, 'Bridge-PC');
    assert.equal(health.projectCount, 1);

    // File read & write
    const putRes = await fetch(`${baseUrl}/api/projects/HelloProj/file`, {
      method: 'PUT',
      headers: { Authorization: 'Bearer secret-token-123', 'Content-Type': 'application/json' },
      body: JSON.stringify({ path: 'notes.md', content: 'Updated via Bridge' }),
    });
    assert.equal(putRes.status, 200);
    assert.equal(fs.readFileSync(path.join(projDir, 'notes.md'), 'utf8'), 'Updated via Bridge');

    // WebSocket ping & shell_exec
    const events = [];
    await new Promise((resolve, reject) => {
      const ws = new WebSocket(`ws://127.0.0.1:${port}/ws?token=secret-token-123`);
      ws.on('open', () => {
        ws.send(JSON.stringify({ type: 'ping' }));
        ws.send(JSON.stringify({ type: 'shell_exec', project: 'HelloProj', command: 'echo BRIDGE_OK' }));
      });
      ws.on('message', (data) => {
        const msg = JSON.parse(data.toString());
        events.push(msg);
        if (msg.type === 'run_complete') {
          ws.close();
          resolve();
        }
      });
      ws.on('error', reject);
    });

    assert.ok(events.some((e) => e.type === 'pong'));
    assert.ok(events.some((e) => e.type === 'run_event' && (e.text || '').includes('BRIDGE_OK')));
  } finally {
    watcher.stop();
    bridge.stop();
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test('DuoInternetRelay AES-256-GCM + MQTT 3.1.1 codec and AntigravityDesktopInjector ConversationService adapter', async () => {
  // 1. DUO AES-256-GCM encrypt/decrypt round-trip + wrong-token rejection
  const deviceId = 'dev-abc-123';
  const token = 'secret-bridge-token';
  const env = encryptDuoEnvelope(deviceId, token, { type: 'agy_run', prompt: 'Xin chào Antigravity zin!' });
  const dec = decryptDuoEnvelope(deviceId, token, env);
  assert.ok(dec);
  assert.equal(dec.type, 'agy_run');
  assert.equal(dec.prompt, 'Xin chào Antigravity zin!');
  assert.equal(decryptDuoEnvelope(deviceId, 'wrong-token', env), null);
  assert.equal(computeDuoTopicHash(deviceId).length, 32);

  // 2. MQTT 3.1.1 PUBLISH packet encode/decode round-trip
  const pkt = buildMqttPublishPacket('ag/r/v1/test/cmd', env, false);
  const { packets, rest } = parseMqttPackets(pkt);
  assert.equal(rest.length, 0);
  assert.equal(packets.length, 1);
  assert.equal(packets[0].type, 3);
  assert.equal(packets[0].topic, 'ag/r/v1/test/cmd');
  assert.equal(packets[0].payload.toString('utf8'), env);

  // 3. AntigravityDesktopInjector liveDraft + documented ConversationService HTTP+JSON mock
  const http = await import('node:http');
  let receivedMethod = null;
  let receivedCsrf = null;
  const mockSrv = http.createServer((req, res) => {
    receivedMethod = req.url;
    receivedCsrf = req.headers['x-antigravity-csrf-token'];
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ conversation: { id: 'conv-native-999' } }));
  });
  await new Promise((r) => mockSrv.listen(0, '127.0.0.1', r));
  let injector = null;
  try {
    const port = mockSrv.address().port;
    injector = new AntigravityDesktopInjector(
      { desktopControl: { directDesktopInject: true, autoSubmitPrompt: true } },
      { lsAddress: `127.0.0.1:${port}`, csrfToken: 'csrf-test-xyz' }
    );
    injector.setLiveDraft({ text: 'Đang gõ trực tiếp...', project: 'Antigravity Remote', pushToNative: false });
    assert.equal(injector.getStatusSync().lastDraft, 'Đang gõ trực tiếp...');
    assert.equal(injector.hasConversationServiceApi(), true);
    const out = await injector.sendPromptToNative({
      prompt: 'Chạy test',
      conversationTitle: 'Remote Test',
      createNewViaApi: true,
    });
    assert.equal(out.ok, true);
    assert.equal(out.method, 'conversation_api');
    assert.equal(out.conversationId, 'conv-native-999');
    assert.equal(receivedMethod, '/product.v1.ConversationService/CreateConversation');
    assert.equal(receivedCsrf, 'csrf-test-xyz');

    // Verify UIA model/permission button label parsers match real Antigravity IDE button names
    const m1 = parseModelButtonText('Select model, current: Gemini Neon High. Applies to /btw and messages sent after this turn');
    assert.equal(m1?.model, 'gemini-4-neon');
    assert.equal(m1?.effort, 'high');
    const m2 = parseModelButtonText('Select model, current: Gemini Helium Extra High.');
    assert.equal(m2?.model, 'gemini-helium');
    assert.equal(m2?.effort, 'xhigh');
    assert.equal(parsePermissionButtonText('Agent permissions preset: Turbo, Permissions cannot be changed'), 'TURBO');
    assert.equal(parsePermissionButtonText('Agent permissions preset: Review Driven'), 'REQUEST_REVIEW');
  } finally {
    injector?.stop();
    mockSrv.closeAllConnections?.();
    mockSrv.close();
  }
});

test('QuotaStore manages multi-account Gemini quotas and legacy PascalCase payload', () => {
  const dir = createTempDir('agy-quota-');
  const store = new QuotaStore(path.join(dir, 'quota.json'), { autoImportLegacy: false });
  store.upsertAccount({
    email: 'dev@gmail.com',
    source: 'Độc lập',
    plan: 'Google AI Pro',
    hasStandaloneProfile: true,
    geminiWeekly: { percentLeft: 70, resetText: 'Resets in 5d 12h' },
    gemini5h: { percentLeft: 72, resetText: 'Resets in 48m' },
  });

  const snap = store.getSnapshot();
  assert.equal(snap.accounts.length, 1);
  assert.equal(snap.accounts[0].geminiWeekly.percentLeft, 70);
  assert.equal(snap.accounts[0].gemini5h.percentLeft, 72);

  // Desktop placeholder accounts must be excluded from visible accounts
  store.upsertAccount({ id: 'desktop-agy', email: 'Desktop (agy)', source: 'Desktop (agy)' });
  store.setActiveAccountEmail('dev@gmail.com');
  const snap2 = store.getSnapshot();
  assert.equal(snap2.accounts.length, 1);
  assert.equal(snap2.accounts[0].isActive, true);
  assert.equal(snap2.activeAccountEmail, 'dev@gmail.com');

  const legacy = store.getLegacyPayload();
  assert.equal(legacy.accounts[0].Email, 'dev@gmail.com');
  assert.equal(legacy.accounts[0].IsActive, true);
  assert.equal(legacy.accounts[0].Gemini5h.PercentLeft, 72);

  fs.rmSync(dir, { recursive: true, force: true });
});

test('ModelCatalog parses live agy models output and future Google models from docs', () => {
  const sampleCli = [
    'gemini-4-neon-xhigh\tGemini Neon (XHigh)',
    'gemini-4-neon-high\tGemini Neon (High)',
    'gemini-4-neon-medium\tGemini Neon (Medium)',
    'gemini-4-neon-low\tGemini Neon (Low)',
    'gemini-5-krypton-xhigh\tGemini Krypton (XHigh)',
    'gemini-pro-orchestrator-neon\tOrchestrator (Neon)',
    'claude-opus-5-5-high\tClaude Opus 5.5 (High)',
  ].join('\n');

  const parsed = parseAgyModelsOutput(sampleCli, 'gemini-5-krypton');
  const neon = parsed.find((m) => m.id === 'gemini-4-neon');
  assert.ok(neon);
  assert.deepEqual(neon.supportedEfforts, ['low', 'medium', 'high', 'xhigh']);
  assert.equal(neon.variantIds.xhigh, 'gemini-4-neon-xhigh');

  const future = parsed.find((m) => m.id === 'gemini-5-krypton');
  assert.ok(future);
  assert.equal(future.displayName, 'Gemini Krypton');
  assert.equal(future.isNew, true);

  const sampleMd = `
| Model | Free & Google AI Plus | Google AI Pro | Google AI Ultra | Enterprise |
| --- | --- | --- | --- | --- |
| ![](x)[Gemini Future](/blog/x) | ❌ | ✅ | ✅ | ✅ |
`;
  const docParsed = parseOfficialModelsMarkdown(sampleMd, 'gemini-future');
  assert.equal(docParsed.length, 1);
  assert.equal(docParsed[0].displayName, 'Gemini Future');
});

test('DriveAuth OIDC builds PKCE+nonce URL, validates JWT id_token, and imports Google Cloud JSON', () => {
  const clientId = '1234567890-desktop.apps.googleusercontent.com';
  const authUrl = new URL(
    buildOidcAuthorizeUrl({
      clientId,
      redirectUri: 'http://127.0.0.1:54321/oauth2callback',
      codeChallenge: 'challenge123',
      state: 'stateXYZ',
      nonce: 'nonceABC',
    })
  );
  assert.equal(authUrl.searchParams.get('client_id'), clientId);
  assert.equal(authUrl.searchParams.get('code_challenge_method'), 'S256');
  assert.equal(authUrl.searchParams.get('nonce'), 'nonceABC');
  assert.ok(authUrl.searchParams.get('scope').includes('openid'));
  assert.ok(authUrl.searchParams.get('scope').includes('email'));
  assert.ok(authUrl.searchParams.get('scope').includes('profile'));

  const b64u = (obj) =>
    Buffer.from(JSON.stringify(obj), 'utf8')
      .toString('base64')
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '');
  const futureExp = Math.floor(Date.now() / 1000) + 3600;
  const jwt = `${b64u({ alg: 'RS256', typ: 'JWT' })}.${b64u({
    iss: 'https://accounts.google.com',
    aud: clientId,
    sub: '108888888888888',
    email: 'dev@example.com',
    email_verified: true,
    name: 'Long Dev',
    picture: 'https://lh3.googleusercontent.com/a/photo',
    nonce: 'nonceABC',
    exp: futureExp,
  })}.sig`;

  const claims = parseAndValidateOidcIdToken(jwt, {
    expectedClientId: clientId,
    expectedNonce: 'nonceABC',
  });
  assert.equal(claims.sub, '108888888888888');
  assert.equal(claims.email, 'dev@example.com');
  assert.equal(claims.emailVerified, true);
  assert.equal(claims.name, 'Long Dev');

  assert.throws(
    () =>
      parseAndValidateOidcIdToken(jwt, {
        expectedClientId: clientId,
        expectedNonce: 'wrongNonce',
      }),
    /nonce/i
  );

  const imported = parseGoogleOAuthCredentialsJson(
    JSON.stringify({
      installed: {
        client_id: clientId,
        client_secret: 'GOCSPX-secret',
      },
    })
  );
  assert.equal(imported.clientId, clientId);
  assert.equal(imported.clientSecret, 'GOCSPX-secret');
  assert.equal(imported.clientType, 'desktop');
  assert.equal(isKnownAndroidClientId(ANDROID_ONLY_CLIENT_ID), true);
  assert.equal(isKnownAndroidClientId(clientId), false);
});

test('Sync Lock prevents Watcher feedback loop, Git remote parses GitHub repo, and registry.json + Cloud Commands work', async () => {
  assert.equal(parseGithubRepoFromRemote('https://github.com/doanlongarx/antigravity-control.git'), 'doanlongarx/antigravity-control');
  assert.equal(parseGithubRepoFromRemote('git@github.com:doanlongarx/HiFiHubTV.git'), 'doanlongarx/HiFiHubTV');
  assert.equal(parseGithubRepoFromRemote(''), null);

  const root = createTempDir('agy-wave12-');
  const projDir = path.join(root, 'TestProj');
  fs.mkdirSync(projDir, { recursive: true });
  fs.writeFileSync(path.join(projDir, 'README.md'), '# Test\n');

  const config = {
    deviceId: 'pc-wave-test',
    deviceName: 'WaveTestPC',
    watchRoots: [root],
    driveRootFolderName: 'AntigravityControl',
    extraIgnorePatterns: [],
    maxFileSizeMB: 10,
    bridge: { port: 0, token: 'tok' },
  };
  const watcher = new WorkspaceFileWatcher(config);
  watcher.lockPath('TestProj', 'README.md', 5000);
  assert.equal(watcher.isPathLocked('TestProj', 'README.md'), true);
  assert.equal(watcher.isPathLocked('TestProj', 'other.txt'), false);

  const drive = new MockDriveClient();
  const agyRunner = new AgyRunner(config);
  const engine = new DriveSyncEngine({ config, driveClient: drive, watcher, agyRunner });
  engine.stateStore = new SyncStateStore(path.join(root, '.state.json'));

  const summary = await engine.syncAll({ pullFirst: true });
  assert.equal(summary.status, 'synced');

  // Verify registry.json was published
  const rootFolder = Array.from(drive.nodes.values()).find((n) => n.name === 'AntigravityControl');
  const regNode = Array.from(drive.nodes.values()).find((n) => n.parentId === rootFolder.id && n.name === 'registry.json');
  assert.ok(regNode, 'registry.json should be published on Drive');
  const registry = JSON.parse(regNode.buf.toString('utf8'));
  assert.equal(registry.projects.length, 1);
  assert.equal(registry.projects[0].name, 'TestProj');

  // Verify Cloud Command Queue execution (Android 4G -> Drive commands/ -> PC executes -> res-*.json)
  const cmdsFolder = Array.from(drive.nodes.values()).find((n) => n.parentId === rootFolder.id && n.name === 'commands');
  assert.ok(cmdsFolder, 'commands folder should exist on Drive');
  await drive.upsertJsonFile(cmdsFolder.id, 'cmd-abc123.json', {
    id: 'abc123',
    type: 'shell_exec',
    project: 'TestProj',
    command: 'echo CLOUD_CMD_OK',
    status: 'pending',
  });
  const count = await engine.processPendingCloudCommands();
  assert.equal(count, 1);

  const resNode = Array.from(drive.nodes.values()).find((n) => n.parentId === cmdsFolder.id && n.name === 'res-abc123.json');
  assert.ok(resNode, 'res-abc123.json result should be written to Drive');
  const resPayload = JSON.parse(resNode.buf.toString('utf8'));
  assert.equal(resPayload.status, 'completed');
  assert.equal(resPayload.exitCode, 0);
  assert.ok(resPayload.output.includes('CLOUD_CMD_OK'));

  fs.rmSync(root, { recursive: true, force: true });
});

test('NativeTranscriptWatcher parses Antigravity steps/focus/activities and publishes live_sessions', async () => {
  const root = createTempDir('agy-native-mirror-');
  const brainDir = path.join(root, 'brain');
  const convId = 'conv-live-001';
  const logsDir = path.join(brainDir, convId, '.system_generated', 'logs');
  fs.mkdirSync(logsDir, { recursive: true });

  const nowIso = new Date().toISOString();
  const sampleLines = [
    JSON.stringify({
      step_index: 1,
      source: 'USER_EXPLICIT',
      type: 'USER_INPUT',
      status: 'DONE',
      created_at: nowIso,
      content: '<USER_REQUEST>\nĐồng bộ thời gian thực Antigravity\n</USER_REQUEST>\n<ADDITIONAL_METADATA>\n- d:\\Antigravity all APP\\Antigravity Remote\\README.md\n</ADDITIONAL_METADATA>',
    }),
    JSON.stringify({
      step_index: 2,
      source: 'MODEL',
      type: 'PLANNER_RESPONSE',
      status: 'DONE',
      created_at: nowIso,
      model: 'gemini-4-neon-xhigh',
      content: 'Đang triển khai đồng bộ Live Mirror.',
      tool_calls: [
        {
          name: 'update_steps',
          args: {
            steps: JSON.stringify([
              { status: 'done', title: 'Add Gemini 429 fallback and fix stuck spinner' },
              { status: 'in_progress', title: 'Commit, push, and publish v1.11.0 release' },
            ]),
          },
        },
        {
          name: 'update_focus',
          args: { focus: 'Pushing v1.11.0 to GitHub and publishing parallel release assets' },
        },
        {
          name: 'run_command',
          args: { toolSummary: 'Commit, push main, and publish GitHub Release v1.11.0', CommandLine: 'git push' },
        },
      ],
    }),
    JSON.stringify({
      step_index: 3,
      source: 'MODEL',
      type: 'GENERIC',
      status: 'RUNNING',
      created_at: nowIso,
      content: 'Running...',
    }),
  ].join('\n');

  fs.writeFileSync(path.join(logsDir, 'transcript.jsonl'), sampleLines, 'utf8');

  const config = {
    deviceId: 'pc-mirror-1',
    deviceName: 'Main-PC',
    watchRoots: ['d:\\Antigravity all APP'],
    driveRootFolderName: 'AntigravityControl',
  };
  const nativeWatcher = new NativeTranscriptWatcher(config, { brainDir });
  nativeWatcher.scanAll({ emitChanges: false });

  const sessions = nativeWatcher.listSessions();
  assert.equal(sessions.length, 1);
  const s = sessions[0];
  assert.equal(s.id, `native-${convId}`);
  assert.equal(s.projectName, 'Antigravity Remote');
  assert.equal(s.status, 'RUNNING');
  assert.equal(s.model, 'gemini-4-neon');
  assert.equal(s.effort, 'xhigh');
  assert.equal(s.steps.length, 2);
  assert.equal(s.steps[0].done, true);
  assert.equal(s.steps[1].active, true);
  assert.equal(s.liveFocus, 'Pushing v1.11.0 to GitHub and publishing parallel release assets');
  assert.ok(s.activities.some((a) => a.label === 'Running commit, push main, and publish GitHub Release v1.11.0' && a.status === 'running'));

  // Verify DriveSyncEngine publishes live_sessions/index.json & session JSON
  const drive = new MockDriveClient();
  const watcher = new WorkspaceFileWatcher({ watchRoots: [root] });
  const engine = new DriveSyncEngine({ config, driveClient: drive, watcher, nativeWatcher });
  engine.stateStore = new SyncStateStore(path.join(root, '.state.json'));
  await engine.publishNativeLiveSessions();

  const rootFolder = Array.from(drive.nodes.values()).find((n) => n.name === 'AntigravityControl');
  const liveFolder = Array.from(drive.nodes.values()).find((n) => n.parentId === rootFolder.id && n.name === 'live_sessions');
  assert.ok(liveFolder, 'live_sessions folder should exist on Drive');
  const idxNode = Array.from(drive.nodes.values()).find((n) => n.parentId === liveFolder.id && n.name === 'index.json');
  assert.ok(idxNode, 'live_sessions/index.json should be published');
  const idx = JSON.parse(idxNode.buf.toString('utf8'));
  assert.equal(idx.sessions.length, 1);
  assert.equal(idx.sessions[0].liveFocus, 'Pushing v1.11.0 to GitHub and publishing parallel release assets');

  // Verify applySidebarMetadata preserves exact Official Antigravity Zin Pinned/Conversations order & stubs
  const ordered = nativeWatcher.applySidebarMetadata([
    { conversationId: convId, title: 'Tạo ứng dụng Antigravity remote cho Android', pinned: true, order: 0, ageText: '49m', isActive: true },
    { conversationId: 'stub-pin-2', title: 'PJ2: Duo-Remote', pinned: true, order: 1, ageText: '56m', isActive: false },
    { conversationId: 'stub-conv-1', title: 'PJ3: SteadyKey Parkinson', pinned: false, order: 2, ageText: '21h', isActive: false },
  ]);
  assert.equal(ordered.length, 3);
  assert.equal(ordered[0].title, 'Tạo ứng dụng Antigravity remote cho Android');
  assert.equal(ordered[0].pinned, true);
  assert.equal(ordered[0].ageLabel, '49m');
  assert.equal(ordered[0].isSidebarActive, true);
  assert.equal(ordered[1].title, 'PJ2: Duo-Remote');
  assert.equal(ordered[1].pinned, true);
  assert.equal(ordered[2].title, 'PJ3: SteadyKey Parkinson');
  assert.equal(ordered[2].pinned, false);
  assert.equal(ordered[2].ageLabel, '21h');

  // Verify pure parser handles completed state + structured media attachments cleanly
  const mediaLine = JSON.stringify({
    step_index: 9,
    source: 'USER_EXPLICIT',
    type: 'USER_INPUT',
    status: 'DONE',
    created_at: nowIso,
    content: '<USER_REQUEST>\n\n</USER_REQUEST>',
    media: [
      { mime_type: 'image/jpeg', uri: path.join(brainDir, 'done-1', '.user_uploaded', 'photo.jpg') },
      { mime_type: 'video/mp4', uri: path.join(brainDir, 'done-1', '.user_uploaded', 'clip.mp4') },
    ],
  });
  const doneSession = parseTranscriptText('done-1', mediaLine, { ...config, brainDir });
  assert.equal(doneSession.messages.length, 1);
  assert.equal(doneSession.messages[0].text, '');
  assert.equal(doneSession.messages[0].attachments.length, 2);
  assert.equal(doneSession.messages[0].attachments[0].isImage, true);
  assert.equal(doneSession.messages[0].attachments[0].pcMediaPath, 'done-1/.user_uploaded/photo.jpg');
  assert.equal(doneSession.messages[0].attachments[1].isImage, false);
  assert.equal(doneSession.messages[0].attachments[1].mimeType, 'video/mp4');

  nativeWatcher.stop();
  fs.rmSync(root, { recursive: true, force: true });
});

test('InternetTunnelManager status & Drive heartbeat include global tunnelUrl and RDP metadata', async () => {
  const root = createTempDir('agy-inet-');
  const mgr = new InternetTunnelManager({ port: 4810, dataDir: root, enabled: false });
  assert.equal(mgr.getStatus().enabled, false);
  assert.equal(mgr.getStatus().ready, false);

  // Simulate ready tunnel URL & verify heartbeat carries it to Android
  mgr.enabled = true;
  mgr.tunnelUrl = 'https://antigravity-global-test.trycloudflare.com';
  assert.equal(mgr.getStatus().ready, true);

  const config = {
    deviceId: 'pc-global-1',
    deviceName: 'Home-PC',
    watchRoots: [root],
    driveRootFolderName: 'AntigravityControl',
    bridge: { enabled: true, port: 4810, token: 'tok-global-xyz' },
    internetRemote: { enabled: true, keepAwake: true },
  };
  const drive = new MockDriveClient();
  const watcher = new WorkspaceFileWatcher(config);
  const engine = new DriveSyncEngine({ config, driveClient: drive, watcher, internetTunnel: mgr });
  await engine.publishDeviceHeartbeat();

  const rootFolder = Array.from(drive.nodes.values()).find((n) => n.name === 'AntigravityControl');
  const devFolder = Array.from(drive.nodes.values()).find((n) => n.parentId === rootFolder.id && n.name === 'devices');
  const hbNode = Array.from(drive.nodes.values()).find((n) => n.parentId === devFolder.id && n.name === 'pc-global-1.json');
  assert.ok(hbNode);
  const hb = JSON.parse(hbNode.buf.toString('utf8'));
  assert.equal(hb.tunnelUrl, 'https://antigravity-global-test.trycloudflare.com');
  assert.equal(hb.internetReady, true);
  assert.equal(hb.bridgeToken, 'tok-global-xyz');
  assert.equal(hb.protocolVersion, 19);
  assert.ok(typeof resolveAgyBinaryPath('') === 'string');
  assert.ok(findExistingCloudflared(root) === null || typeof findExistingCloudflared(root) === 'string');

  mgr.stop();
  fs.rmSync(root, { recursive: true, force: true });
});

test('2-way real-time live prefs sync (REST + WS) and AgyRunner Windows sandbox & CLI trajectory tracking', async () => {
  // 1. Verify benign Windows sandbox stderr filter
  assert.equal(
    isBenignAgyStderrWarning('warning: --mode auto is not available: sandboxing on Windows requires Windows 11 24H2 or later'),
    true
  );
  assert.equal(isBenignAgyStderrWarning('error: failed to send message'), false);

  // 2. Verify CLI conversation ID tracking rejects Desktop-only brain IDs
  const runner = new AgyRunner({ bridge: {} });
  const fakeDesktopId = 'desktop-only-' + Date.now();
  const fakeCliId = 'cli-owned-' + Date.now();
  assert.equal(runner.isKnownCliConversation(fakeDesktopId), false);
  runner.markCliConversationValid(fakeCliId);
  assert.equal(runner.isKnownCliConversation(fakeCliId), true);
  runner.forgetCliConversation(fakeCliId);
  assert.equal(runner.isKnownCliConversation(fakeCliId), false);

  // 3. Verify 2-way livePrefs REST + WS sync & timestamp guard on DesktopBridgeServer
  const root = createTempDir('agy-prefs-sync-');
  const config = {
    deviceId: 'pc-prefs-1',
    deviceName: 'Prefs-PC',
    watchRoots: [root],
    driveRootFolderName: 'AntigravityControl',
    bridge: { enabled: true, host: '127.0.0.1', port: 0, token: 'tok-prefs-123' },
    livePrefs: {
      defaultModel: 'gemini-4-neon',
      defaultEffort: 'xhigh',
      permissionPreset: 'TURBO',
      selectedProject: null,
      updatedAtMs: 1000,
      updatedBy: 'windows',
    },
  };
  const watcher = new WorkspaceFileWatcher(config);
  const drive = new MockDriveClient();
  const syncEngine = new DriveSyncEngine({ config, driveClient: drive, watcher });
  let uiHookReceived = null;
  const bridge = new DesktopBridgeServer({
    config,
    watcher,
    syncEngine,
    agyRunner: runner,
    driveAuth: { isSignedIn: () => true, getAccountInfo: () => ({ email: 'dev@example.com' }) },
    onLivePrefsUpdated: (p) => { uiHookReceived = p; },
  });

  await bridge.start();
  const port = bridge.server.address().port;
  try {
    // Stale update (older timestamp) must be ignored
    const staleRes = await fetch(`http://127.0.0.1:${port}/api/prefs/live`, {
      method: 'POST',
      headers: { Authorization: 'Bearer tok-prefs-123', 'Content-Type': 'application/json' },
      body: JSON.stringify({ defaultModel: 'gemini-3-carbon', updatedAtMs: 500, updatedBy: 'android' }),
    });
    const staleData = await staleRes.json();
    assert.equal(staleData.prefs.defaultModel, 'gemini-4-neon');

    // Newer update via WS from client1 must broadcast to client2 and notify Windows UI hook
    const wsReceived = [];
    await new Promise((resolve, reject) => {
      const ws1 = new WebSocket(`ws://127.0.0.1:${port}/ws?token=tok-prefs-123`);
      const ws2 = new WebSocket(`ws://127.0.0.1:${port}/ws?token=tok-prefs-123`);
      let opened = 0;
      const onOpen = () => {
        opened += 1;
        if (opened === 2) {
          ws1.send(JSON.stringify({
            type: 'sync_prefs',
            prefs: {
              defaultModel: 'gemini-4-helium',
              defaultEffort: 'medium',
              permissionPreset: 'REVIEW_DRIVEN',
              selectedProject: 'Antigravity Remote',
              updatedAtMs: 5000,
              updatedBy: 'android',
            },
          }));
        }
      };
      ws1.on('open', onOpen);
      ws2.on('open', onOpen);
      ws2.on('message', (raw) => {
        const msg = JSON.parse(raw.toString());
        if (msg.type === 'live_prefs_update') {
          wsReceived.push(msg.prefs);
          ws1.close();
          ws2.close();
          resolve();
        }
      });
      ws1.on('error', reject);
      ws2.on('error', reject);
    });

    assert.equal(wsReceived.length, 1);
    assert.equal(wsReceived[0].defaultModel, 'gemini-4-helium');
    assert.equal(wsReceived[0].defaultEffort, 'medium');
    assert.equal(wsReceived[0].permissionPreset, 'REVIEW_DRIVEN');
    assert.equal(wsReceived[0].selectedProject, 'Antigravity Remote');
    assert.equal(uiHookReceived?.defaultModel, 'gemini-4-helium');

    // GET /api/prefs/live reflects synced state
    const getRes = await fetch(`http://127.0.0.1:${port}/api/prefs/live`, {
      headers: { Authorization: 'Bearer tok-prefs-123' },
    });
    const getData = await getRes.json();
    assert.equal(getData.prefs.defaultModel, 'gemini-4-helium');
    assert.equal(getData.prefs.permissionPreset, 'REVIEW_DRIVEN');

    // Regression check: isCloudflareRateLimited catches HTTP 429 provisioning errors
    assert.equal(isCloudflareRateLimited('quick tunnel provisioning failed with status 429'), true);
    assert.equal(isCloudflareRateLimited('connection established'), false);

    // Regression check: real ~/.antigravity-control/config.json MUST NOT be overwritten by test!
    const realCfgPath = path.join(os.homedir(), '.antigravity-control', 'config.json');
    if (fs.existsSync(realCfgPath)) {
      const realCfg = JSON.parse(fs.readFileSync(realCfgPath, 'utf8'));
      assert.notEqual(realCfg.deviceId, 'pc-prefs-1', 'Test must never overwrite real user config.json!');
      assert.notEqual(realCfg.deviceName, 'Prefs-PC', 'Test must never overwrite real user config.json!');
    }
  } finally {
    watcher.stop();
    bridge.stop();
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test('DuoInternetRelay AES-256-GCM + MQTT 3.1.1 codec and AntigravityDesktopInjector ConversationService adapter', async () => {
  // 1. DUO AES-256-GCM encrypt/decrypt round-trip + wrong-token rejection
  const deviceId = 'dev-abc-123';
  const token = 'secret-bridge-token';
  const env = encryptDuoEnvelope(deviceId, token, { type: 'agy_run', prompt: 'Xin chào Antigravity zin!' });
  const dec = decryptDuoEnvelope(deviceId, token, env);
  assert.ok(dec);
  assert.equal(dec.type, 'agy_run');
  assert.equal(dec.prompt, 'Xin chào Antigravity zin!');
  assert.equal(decryptDuoEnvelope(deviceId, 'wrong-token', env), null);
  assert.equal(computeDuoTopicHash(deviceId).length, 32);

  // 2. MQTT 3.1.1 PUBLISH packet encode/decode round-trip
  const pkt = buildMqttPublishPacket('ag/r/v1/test/cmd', env, false);
  const { packets, rest } = parseMqttPackets(pkt);
  assert.equal(rest.length, 0);
  assert.equal(packets.length, 1);
  assert.equal(packets[0].type, 3);
  assert.equal(packets[0].topic, 'ag/r/v1/test/cmd');
  assert.equal(packets[0].payload.toString('utf8'), env);

  // 3. AntigravityDesktopInjector liveDraft + documented ConversationService HTTP+JSON mock
  const http = await import('node:http');
  let receivedMethod = null;
  let receivedCsrf = null;
  const mockSrv = http.createServer((req, res) => {
    receivedMethod = req.url;
    receivedCsrf = req.headers['x-antigravity-csrf-token'];
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ conversation: { id: 'conv-native-999' } }));
  });
  await new Promise((r) => mockSrv.listen(0, '127.0.0.1', r));
  let injector = null;
  try {
    const port = mockSrv.address().port;
    injector = new AntigravityDesktopInjector(
      { desktopControl: { directDesktopInject: true, autoSubmitPrompt: true } },
      { lsAddress: `127.0.0.1:${port}`, csrfToken: 'csrf-test-xyz' }
    );
    injector.setLiveDraft({ text: 'Đang gõ trực tiếp...', project: 'Antigravity Remote', pushToNative: false });
    assert.equal(injector.getStatusSync().lastDraft, 'Đang gõ trực tiếp...');
    assert.equal(injector.hasConversationServiceApi(), true);
    const out = await injector.sendPromptToNative({
      prompt: 'Chạy test',
      conversationTitle: 'Remote Test',
      createNewViaApi: true,
    });
    assert.equal(out.ok, true);
    assert.equal(out.method, 'conversation_api');
    assert.equal(out.conversationId, 'conv-native-999');
    assert.equal(receivedMethod, '/product.v1.ConversationService/CreateConversation');
    assert.equal(receivedCsrf, 'csrf-test-xyz');

    // Verify UIA model/permission button label parsers match real Antigravity IDE button names
    const m1 = parseModelButtonText('Select model, current: Gemini Neon High. Applies to /btw and messages sent after this turn');
    assert.equal(m1?.model, 'gemini-4-neon');
    assert.equal(m1?.effort, 'high');
    const m2 = parseModelButtonText('Select model, current: Gemini Helium Extra High.');
    assert.equal(m2?.model, 'gemini-helium');
    assert.equal(m2?.effort, 'xhigh');
    assert.equal(parsePermissionButtonText('Agent permissions preset: Turbo, Permissions cannot be changed'), 'TURBO');
    assert.equal(parsePermissionButtonText('Agent permissions preset: Review Driven'), 'REQUEST_REVIEW');
  } finally {
    injector?.stop();
    mockSrv.closeAllConnections?.();
    mockSrv.close();
  }
});
