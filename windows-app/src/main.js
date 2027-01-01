const { app, BrowserWindow, Tray, Menu, ipcMain, dialog, shell, nativeImage, screen, powerSaveBlocker } = require('electron');
const path = require('node:path');
const fs = require('node:fs');
const crypto = require('node:crypto');
const { pathToFileURL } = require('node:url');
const { WindowsParallelUpdater } = require('./updater.js');
const { buildQuotaRingPng } = require('./trayIcon.js');
const { StandaloneQuotaRunner } = require('./quotaEngine.js');

const pkg = require('../package.json');

const gotSingleLock = app.requestSingleInstanceLock();
if (!gotSingleLock) {
  app.quit();
  process.exit(0);
}

let mainWindow = null;
let trayPopup = null;
let tray = null;
let engineModules = null;
let config = null;
let driveAuth = null;
let driveClient = null;
let watcher = null;
let quotaStore = null;
let quotaRunner = null;
let modelCatalog = null;
let nativeWatcher = null;
let internetTunnel = null;
let desktopInjector = null;
let duoRelay = null;
let keepAwakeBlockerId = null;
let cachedRdpState = { supported: false, enabled: false, listening: false, port: 3389, username: '' };
let modelRefreshTimer = null;
let syncEngine = null;
let agyRunner = null;
let bridgeServer = null;
let bridgeRunning = false;
let cachedAgyVersion = null;
const logBuffer = [];

const updater = new WindowsParallelUpdater({
  currentVersion: pkg.version,
  githubRepo: 'doanlongarx/antigravity-control',
});

function pushLog(level, scope, message) {
  const line = `[${new Date().toLocaleTimeString('vi-VN')}] [${level}] [${scope}] ${message}`;
  logBuffer.push(line);
  if (logBuffer.length > 250) logBuffer.shift();
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send('app:logLine', line);
  }
}

function getEnginePath(rel) {
  return path.join(__dirname, '..', 'engine', 'src', rel);
}

async function importEngineModule(rel) {
  return import(pathToFileURL(getEnginePath(rel)).href);
}

function loadProtocolManifest() {
  const p = path.join(__dirname, '..', 'engine', 'protocol.json');
  try {
    return JSON.parse(fs.readFileSync(p, 'utf8'));
  } catch {
    return { appVersion: pkg.version, protocolVersion: 3, githubRepo: 'doanlongarx/antigravity-control' };
  }
}

async function initEngine() {
  const [
    configMod,
    driveAuthMod,
    driveClientMod,
    watcherMod,
    syncEngineMod,
    ignoreMod,
    agyRunnerMod,
    bridgeServerMod,
    gitServiceMod,
    qrMod,
    netMod,
    quotaStoreMod,
    quotaDomMod,
    modelCatalogMod,
    nativeWatcherMod,
    internetTunnelMod,
    desktopInjectorMod,
    duoRelayMod,
    telegramLogsMod,
  ] = await Promise.all([
    importEngineModule('config.js'),
    importEngineModule('drive/driveAuth.js'),
    importEngineModule('drive/driveClient.js'),
    importEngineModule('sync/fileWatcher.js'),
    importEngineModule('sync/syncEngine.js'),
    importEngineModule('sync/ignoreFilter.js'),
    importEngineModule('bridge/agyRunner.js'),
    importEngineModule('bridge/bridgeServer.js'),
    importEngineModule('bridge/gitService.js'),
    importEngineModule('bridge/qrPairing.js'),
    importEngineModule('utils/network.js'),
    importEngineModule('quota/quotaStore.js'),
    importEngineModule('quota/quotaDomScript.js'),
    importEngineModule('models/modelCatalog.js'),
    importEngineModule('sync/nativeTranscriptWatcher.js'),
    importEngineModule('bridge/internetTunnel.js'),
    importEngineModule('bridge/desktopInjector.js'),
    importEngineModule('bridge/duoRelay.js'),
    importEngineModule('utils/telegramLogSender.js'),
  ]);

  engineModules = {
    configMod,
    driveAuthMod,
    driveClientMod,
    watcherMod,
    syncEngineMod,
    ignoreMod,
    agyRunnerMod,
    bridgeServerMod,
    gitServiceMod,
    qrMod,
    netMod,
    quotaStoreMod,
    quotaDomMod,
    modelCatalogMod,
    nativeWatcherMod,
    internetTunnelMod,
    desktopInjectorMod,
    duoRelayMod,
    telegramLogsMod,
  };

  config = configMod.loadConfig();
  // Always enable hidden auto-start once on first launch so Support runs silently in tray
  if (!config.autoStartConfigured) {
    config.autoStartConfigured = true;
    try { app.setLoginItemSettings({ openAtLogin: true, args: [] }); } catch { /* ignore */ }
    configMod.saveConfig(config);
  }
  driveAuth = new driveAuthMod.DriveAuth(config, {
    openExternalUrl: (url) => shell.openExternal(url),
  });
  driveClient = new driveClientMod.DriveClient(driveAuth);
  watcher = new watcherMod.WorkspaceFileWatcher(config);
  quotaStore = new quotaStoreMod.QuotaStore();
  modelCatalog = new modelCatalogMod.ModelCatalogService();
  nativeWatcher = new nativeWatcherMod.NativeTranscriptWatcher(config);
  agyRunner = new agyRunnerMod.AgyRunner(config);
  desktopInjector = new desktopInjectorMod.AntigravityDesktopInjector(config);
  if (desktopInjector.sidebarItems?.length > 0) {
    nativeWatcher.applySidebarMetadata(desktopInjector.sidebarItems);
  }
  desktopInjector.start();
  desktopInjector.on('statusChanged', () => notifyRendererState());
  desktopInjector.on('pcDraftChanged', () => notifyRendererState());
  desktopInjector.on('pcSidebarChanged', (items) => {
    nativeWatcher?.applySidebarMetadata?.(items);
    syncEngine?.publishNativeLiveSessions?.();
    notifyRendererState();
  });
  internetTunnel = new internetTunnelMod.InternetTunnelManager({
    port: config.bridge?.port || 4810,
    dataDir: app.getPath('userData'),
    enabled: config.internetRemote?.enabled !== false,
  });
  duoRelay = new duoRelayMod.DuoInternetRelay({
    config,
    getBeaconPayload: () => ({
      tunnelUrl: internetTunnel?.tunnelUrl || null,
      rdpEnabled: Boolean(cachedRdpState?.enabled),
      rdpPort: cachedRdpState?.port || 3389,
      rdpUser: cachedRdpState?.username || '',
      nativeWindowOpen: Boolean(desktopInjector?.getStatusSync?.().nativeWindowOpen),
      nativeWindowTitle: desktopInjector?.getStatusSync?.().nativeWindowTitle || null,
      livePrefs: bridgeServer ? bridgeServer.getLivePrefs() : (config.livePrefs || {}),
      appVersion: pkg.version,
      protocolVersion: 20,
    }),
    onCommand: async (cmd) => {
      if (cmd.type === 'ping') {
        return {
          deviceName: config.deviceName,
          appVersion: pkg.version,
          protocolVersion: 20,
          nativeWindowOpen: Boolean(desktopInjector?.getStatusSync?.().nativeWindowOpen),
          rdpEnabled: Boolean(cachedRdpState?.enabled),
          tunnelUrl: internetTunnel?.tunnelUrl || null,
        };
      }
      if (cmd.type === 'new_conversation') {
        const r = await desktopInjector?.triggerNewConversation?.();
        return { ok: Boolean(r?.ok), error: r?.error || null };
      }
      if (cmd.type === 'quota_switch_account') {
        const r = await quotaRunner?.switchAccount(cmd.email);
        return { ...(r || { ok: false }), quota: quotaStore?.getSnapshot?.() || null };
      }
      if (cmd.type === 'quota_switch_remote_start') {
        const r = await quotaRunner?.startRemoteNoBrowserLogin(cmd.email);
        return { ...(r || { ok: false }), quota: quotaStore?.getSnapshot?.() || null };
      }
      if (cmd.type === 'quota_switch_remote_code') {
        const r = await quotaRunner?.submitRemoteLoginCode(cmd.sessionId || '', cmd.code || '');
        updateTrayIconAndMenu();
        notifyRendererState();
        return { ...(r || { ok: false }), quota: quotaStore?.getSnapshot?.() || null };
      }
      if (cmd.type === 'quota_switch_remote_cancel') {
        return quotaRunner?.cancelRemoteLogin(cmd.sessionId || '') || { ok: true };
      }
      if (cmd.type === 'quota_update_prefs' && cmd.prefs) {
        quotaStore?.updatePreferences(cmd.prefs);
        if (cmd.prefs.refreshIntervalSeconds !== undefined) quotaRunner?.startPeriodicRefresh();
        syncEngine?.publishQuotaSnapshot?.();
        updateTrayIconAndMenu();
        notifyRendererState();
        return { ok: true, quota: quotaStore?.getSnapshot?.() || null };
      }
      if (cmd.type === 'quota_register_account' && cmd.account) {
        quotaStore?.upsertAccount(cmd.account);
        syncEngine?.publishQuotaSnapshot?.();
        updateTrayIconAndMenu();
        notifyRendererState();
        return { ok: true, quota: quotaStore?.getSnapshot?.() || null };
      }
      if (cmd.type === 'live_prefs' && cmd.prefs) {
        const saved = bridgeServer
          ? bridgeServer.applyLivePrefsUpdate(cmd.prefs, { publishDrive: true })
          : cmd.prefs;
        return { prefs: saved };
      }
      if (cmd.type === 'live_draft') {
        desktopInjector?.setLiveDraft?.({
          text: cmd.text || '',
          cursorStart: Number.isFinite(Number(cmd.cursorStart)) ? Number(cmd.cursorStart) : -1,
          cursorEnd: Number.isFinite(Number(cmd.cursorEnd)) ? Number(cmd.cursorEnd) : -1,
          project: cmd.project || null,
        });
        notifyRendererState();
        return { received: true };
      }
      if (cmd.type === 'review_changes_action') {
        const action = String(cmd.action || 'accept_all');
        const r = await desktopInjector?.invokeReviewChangesAction?.(action);
        pushLog('INFO', 'DUO-Relay', `Nhận lệnh [${action}] qua Internet -> Antigravity zin (${r?.ok ? 'OK' : r?.error})`);
        return { action, invoked: r?.invoked || null, ok: Boolean(r?.ok), error: r?.error || null };
      }
      if (cmd.type === 'send_logs_telegram') {
        const r = await telegramLogsMod.sendBundledLogsToTelegram({
          config,
          androidLogText: cmd.androidLogText || '',
          androidDeviceName: cmd.androidDeviceName || '',
          androidErrorCount: Number(cmd.androidErrorCount || 0),
          androidWarnCount: Number(cmd.androidWarnCount || 0),
          errorsOnly: cmd.errorsOnly !== false,
          appVersion: pkg.version,
        });
        pushLog('INFO', 'Telegram', r.ok ? `Đã gửi gộp log lỗi (${r.fileName}) -> ${r.sentTo}` : `Gửi Telegram thất bại: ${r.error}`);
        return r;
      }
      if (cmd.type === 'list_sessions') {
        return { sessions: nativeWatcher ? nativeWatcher.listSessions().slice(0, 8) : [] };
      }
      if (cmd.type === 'agy_run') {
        const promptText = String(cmd.prompt || '').trim();
        const proj = cmd.project ? watcher.discoverProjects().find((p) => p.name === cmd.project) : null;
        const cwd = proj?.localPath || config.watchRoots?.[0] || process.cwd();
        if (!cmd.forceCli && desktopInjector?.isDirectInjectEnabled?.()) {
          const injectRes = await desktopInjector.sendPromptToNative({
            prompt: promptText,
            conversationTitle: cmd.title || cmd.project || '',
            model: cmd.model || '',
            verifyExact: cmd.verifyExact !== false,
            autoSubmit: config.desktopControl?.autoSubmitPrompt !== false,
          });
          if (injectRes.ok) {
            pushLog('INFO', 'DUO-Relay', `Đã xác minh & nhập lệnh qua Internet vào Antigravity zin: ${promptText.slice(0, 70)}`);
            return {
              method: injectRes.method,
              verified: Boolean(injectRes.verified),
              exitCode: 0,
              output: `✓ Đã xác minh & gửi hoàn chỉnh vào **Antigravity zin trên PC** (${injectRes.windowTitle || injectRes.method}) qua kết nối DUO Internet Relay.`,
            };
          }
          if (injectRes.error === 'verify_mismatch') {
            return { ok: false, exitCode: 1, error: 'verify_mismatch', expectedLength: injectRes.expectedLength, actualLength: injectRes.actualLength };
          }
        }
        return new Promise((resolve) => {
          let output = '';
          let finalResponse = '';
          agyRunner.startAgyRun({
            prompt: promptText,
            cwd,
            model: cmd.model || null,
            effort: cmd.effort || null,
            mode: cmd.mode || 'auto',
            onEvent: (ev) => {
              if (ev?.kind === 'agy_json' && ev?.data?.event === 'result' && ev.data.result?.response) {
                finalResponse = String(ev.data.result.response).trim();
              } else if (ev?.kind === 'agy_json' && ev?.data?.event === 'step_update' && ev.data.step_update?.text_delta) {
                output += String(ev.data.step_update.text_delta);
              }
            },
            onClose: ({ exitCode }) => resolve({ exitCode: exitCode ?? 0, output: finalResponse || output.trim(), method: 'agy_cli' }),
          });
        });
      }
      return { error: `unknown_command:${cmd.type}` };
    },
  });
  duoRelay.on('statusChanged', () => notifyRendererState());
  syncEngine = new syncEngineMod.DriveSyncEngine({ config, driveClient, watcher, quotaStore, modelCatalog, agyRunner, nativeWatcher, internetTunnel, desktopInjector, duoRelay });

  internetTunnel.on('tunnelReady', (url) => {
    pushLog('INFO', 'Internet', `Đường hầm Internet toàn cầu sẵn sàng: ${url}`);
    syncEngine?.publishDeviceHeartbeat?.();
    notifyRendererState();
  });
  internetTunnel.on('statusChanged', () => {
    notifyRendererState();
  });

  applyKeepAwakeSetting(config.internetRemote?.keepAwake !== false);
  cachedRdpState = await internetTunnelMod.inspectWindowsRdpQuick().catch(() => cachedRdpState);

  nativeWatcher.on('sessionUpdated', (session) => {
    syncEngine?.scheduleLiveSessionPublish?.(session);
    // Instant real-time Active Account Quota update whenever Antigravity zin executes / finishes!
    quotaRunner?.requestActiveRefreshSoon?.(900);
    notifyRendererState();
  });
  syncEngine.on('androidConversationsUpdated', () => {
    notifyRendererState();
  });
  syncEngine.on('livePrefsUpdated', (prefs) => {
    bridgeServer?.applyLivePrefsUpdate?.(prefs, { publishDrive: false });
    notifyRendererState();
  });

  quotaRunner = new StandaloneQuotaRunner({
    quotaStore,
    config,
    domScript: quotaDomMod.QUOTA_DOM_EXTRACTOR_JS,
    onUpdated: () => {
      syncEngine?.publishQuotaSnapshot?.();
      bridgeServer?.broadcast?.({ type: 'quota_update', quota: quotaStore?.getSnapshot?.() });
      updateTrayIconAndMenu();
      notifyRendererState();
    },
    onAccountSwitched: () => {
      desktopInjector?.triggerDismissOnboarding?.().catch(() => {});
    },
    log: pushLog,
  });

  watcher.on('projectDiscovered', ({ name, localPath }) => {
    pushLog('INFO', 'Watcher', `Phát hiện dự án mới: ${name} (${localPath})`);
    notifyRendererState();
  });

  watcher.on('projectChanged', ({ name, changedPath }) => {
    pushLog('INFO', 'Watcher', `Thay đổi tại ${name}/${changedPath || ''}`);
  });

  syncEngine.on('syncStatus', (summary) => {
    if (summary.status === 'synced') {
      pushLog(
        'INFO',
        'DriveSync',
        `Đồng bộ xong: ↑${summary.uploaded || 0} tải lên, ↓${summary.downloaded || 0} tải xuống, ×${summary.deleted || 0} xóa, !${summary.conflicts || 0} xung đột`
      );
    } else if (summary.status === 'error') {
      pushLog('ERROR', 'DriveSync', summary.error || 'Lỗi đồng bộ Google Drive');
    }
    updateTrayIconAndMenu();
    notifyRendererState();
  });

  watcher.start();
  nativeWatcher.start();
  quotaRunner.startPeriodicRefresh();
  quotaRunner.startLegacyCompatListeners();
  // Auto-update live AI models catalog from agy CLI + antigravity.google on startup & every 6h
  modelCatalog.refresh(agyRunner.getAgyPath()).then(() => {
    syncEngine?.publishModelCatalog?.();
    notifyRendererState();
  });
  modelRefreshTimer = setInterval(() => {
    modelCatalog.refresh(agyRunner.getAgyPath()).then(() => {
      syncEngine?.publishModelCatalog?.();
      notifyRendererState();
    });
  }, 6 * 3600_000);
  pushLog('INFO', 'Agent', `Đang theo dõi: ${(config.watchRoots || []).join(', ')}`);

  cachedAgyVersion = await agyRunner.getVersion().catch(() => null);

  if (driveAuth.isSignedIn()) {
    syncEngine.startPeriodicSync();
    pushLog('INFO', 'DriveSync', `Google Drive đã kết nối (${driveAuth.getAccountInfo()?.email || 'OK'})`);
  } else {
    pushLog('WARN', 'DriveSync', 'Chưa đăng nhập Google Drive — vào tab Google Drive & Cài đặt để kết nối.');
  }

  if (config.bridge?.enabled !== false) {
    await startBridgeServer();
  }
}

function applyKeepAwakeSetting(enabled) {
  if (enabled) {
    if (keepAwakeBlockerId === null || !powerSaveBlocker.isStarted(keepAwakeBlockerId)) {
      keepAwakeBlockerId = powerSaveBlocker.start('prevent-app-suspension');
      pushLog('INFO', 'Power', 'Đã bật Keep-Awake (giữ máy tính thức khi chạy ngầm ở nhà).');
    }
  } else if (keepAwakeBlockerId !== null) {
    if (powerSaveBlocker.isStarted(keepAwakeBlockerId)) {
      powerSaveBlocker.stop(keepAwakeBlockerId);
    }
    keepAwakeBlockerId = null;
  }
}

async function startBridgeServer() {
  if (bridgeRunning && bridgeServer) return;
  try {
    bridgeServer = new engineModules.bridgeServerMod.DesktopBridgeServer({
      config,
      watcher,
      syncEngine,
      agyRunner,
      driveAuth,
      quotaStore,
      modelCatalog,
      nativeWatcher,
      internetTunnel,
      desktopInjector,
      duoRelay,
      onQuotaRefreshRequested: () => quotaRunner?.refreshAll(),
      onQuotaSwitchRequested: async (email) => {
        const r = await quotaRunner?.switchAccount(email);
        updateTrayIconAndMenu();
        notifyRendererState();
        return r;
      },
      onQuotaSwitchRemoteStart: async (email) => {
        return quotaRunner?.startRemoteNoBrowserLogin(email);
      },
      onQuotaSwitchRemoteCode: async (sessionId, code) => {
        const r = await quotaRunner?.submitRemoteLoginCode(sessionId, code);
        updateTrayIconAndMenu();
        notifyRendererState();
        return r;
      },
      onQuotaSwitchRemoteCancel: (sessionId) => {
        return quotaRunner?.cancelRemoteLogin(sessionId);
      },
      onQuotaPrefsUpdated: (patch) => {
        if (patch?.refreshIntervalSeconds !== undefined) {
          quotaRunner?.startPeriodicRefresh();
        }
        updateTrayIconAndMenu();
        notifyRendererState();
      },
      onAndroidReplyReceived: (entry) => {
        pushLog('INFO', 'LiveMirror', `Nhận lệnh từ Android [${entry.projectName || 'Chung'}]: ${entry.prompt.slice(0, 80)}`);
        notifyRendererState();
      },
      onLivePrefsUpdated: (prefs) => {
        try { engineModules?.configMod?.saveConfig(config); } catch { /* ignore */ }
        pushLog('INFO', 'LiveSync', `Đồng bộ chế độ (${prefs.updatedBy}): ${prefs.defaultModel} · ${prefs.defaultEffort} · ${prefs.permissionPreset}`);
        notifyRendererState();
      },
    });
    await bridgeServer.start();
    bridgeRunning = true;
    const net = engineModules.netMod.detectNetworkAddresses();
    pushLog(
      'INFO',
      'Bridge',
      `Desktop Bridge sẵn sàng tại http://${net.primaryLan}:${config.bridge.port}${net.tailscale ? ` · Tailscale ${net.tailscale}` : ''}`
    );
    if (internetTunnel && config.internetRemote?.enabled !== false) {
      internetTunnel.start();
    }
    if (duoRelay && config.desktopControl?.duoRelayEnabled !== false) {
      duoRelay.start();
      pushLog('INFO', 'DUO-Relay', 'Đang kết nối kênh Internet mã hóa AES-256-GCM (kế thừa DUO)…');
    }
  } catch (err) {
    bridgeRunning = false;
    pushLog('ERROR', 'Bridge', `Không thể bật Desktop Bridge: ${err.message}`);
  }
  updateTrayIconAndMenu();
  notifyRendererState();
}

function stopBridgeServer() {
  if (bridgeServer) {
    bridgeServer.stop();
    bridgeServer = null;
  }
  bridgeRunning = false;
  pushLog('INFO', 'Bridge', 'Đã tắt Desktop Bridge.');
  updateTrayIconAndMenu();
  notifyRendererState();
}

async function restartWatcherAndSync() {
  watcher?.stop();
  syncEngine?.stop();

  watcher = new engineModules.watcherMod.WorkspaceFileWatcher(config);
  syncEngine = new engineModules.syncEngineMod.DriveSyncEngine({ config, driveClient, watcher, quotaStore, modelCatalog, agyRunner, nativeWatcher, internetTunnel, desktopInjector, duoRelay });

  watcher.on('projectDiscovered', ({ name }) => {
    pushLog('INFO', 'Watcher', `Phát hiện dự án mới: ${name}`);
    notifyRendererState();
  });
  syncEngine.on('syncStatus', () => {
    updateTrayIconAndMenu();
    notifyRendererState();
  });

  watcher.start();
  if (driveAuth.isSignedIn()) {
    syncEngine.startPeriodicSync();
  }
  if (bridgeRunning) {
    stopBridgeServer();
    await startBridgeServer();
  }
}

function pickPrimaryQuotaPercent() {
  const accounts = quotaStore?.getVisibleAccounts() || [];
  if (!accounts.length) return null;
  const active = accounts.find((a) => a.isActive);
  const primary = active || accounts[0];
  return primary?.gemini5h?.percentLeft ?? primary?.geminiWeekly?.percentLeft ?? null;
}

async function collectFullState() {
  const protocol = loadProtocolManifest();
  const net = engineModules.netMod.detectNetworkAddresses();
  const discovered = watcher ? watcher.discoverProjects() : [];

  const projects = await Promise.all(
    discovered.map(async (p) => {
      const git = await engineModules.gitServiceMod.getGitInfo(p.localPath).catch(() => ({
        isGitRepo: false,
        branch: null,
        dirtyCount: 0,
      }));
      const st = syncEngine?.stateStore?.getProject(p.name) || {};
      const { files } = engineModules.ignoreMod.listProjectFiles(p.localPath, {
        extraPatterns: config.extraIgnorePatterns || [],
        maxFileSizeMB: config.maxFileSizeMB || 10,
      });
      return {
        name: p.name,
        localPath: p.localPath,
        fileCount: files.length,
        lastSyncAt: st.lastSyncAt || null,
        driveFolderId: st.driveFolderId || null,
        git,
      };
    })
  );

  const pairUri = engineModules.qrMod.buildPairingUri(config, { includeSecrets: true });
  const qrSvg = await engineModules.qrMod.renderSvgQr(pairUri);
  const apkUrl =
    updater.state.latestRelease?.androidAsset?.url ||
    `https://github.com/${protocol.githubRepo}/releases/latest`;
  const apkQrSvg = await engineModules.qrMod.renderSvgQr(apkUrl);
  const loginSettings = app.getLoginItemSettings();

  return {
    appVersion: pkg.version,
    protocol,
    configPath: engineModules.configMod.CONFIG_PATH,
    config,
    autoStartEnabled: Boolean(loginSettings.openAtLogin),
    drive: {
      configured: driveAuth.isConfigured(),
      signedIn: driveAuth.isSignedIn(),
      oidcSignedIn: driveAuth.isOidcSignedIn(),
      account: driveAuth.getAccountInfo(),
      oidc: driveAuth.getOidcInfo(),
      summary: syncEngine?.lastSummary || { status: 'idle' },
    },
    bridge: {
      running: bridgeRunning,
      port: config.bridge?.port || 4810,
      connectedClients: bridgeServer?.clients?.size || 0,
      agyVersion: cachedAgyVersion,
      network: net,
    },
    internet: {
      ...(internetTunnel ? internetTunnel.getStatus() : { enabled: false, ready: false, state: 'disabled', tunnelUrl: '' }),
      duoRelay: duoRelay ? duoRelay.getStatus() : { enabled: false, ready: false, brokersConnected: 0 },
      desktopInjector: desktopInjector ? desktopInjector.getStatusSync() : { directDesktopInject: false, nativeWindowOpen: false },
      keepAwake: Boolean(config.internetRemote?.keepAwake !== false),
      rdp: cachedRdpState,
    },
    quota: quotaStore ? quotaStore.getSnapshot() : { accounts: [], allAccounts: [] },
    modelsCatalog: modelCatalog ? modelCatalog.getCatalog() : { models: [], source: 'builtin' },
    liveMirror: {
      pcSessions: nativeWatcher ? nativeWatcher.listSessions() : [],
      androidSessions: syncEngine?.androidConversations || [],
      androidInbox: bridgeServer?.androidInbox || [],
      livePrefs: bridgeServer ? bridgeServer.getLivePrefs() : (config.livePrefs || {}),
    },
    pairing: { uri: pairUri, qrSvg, apkUrl, apkQrSvg },
    defaultIgnoredDirs: Array.from(engineModules.ignoreMod.DEFAULT_IGNORED_DIRS),
    projects,
    updater: updater.state,
    logs: logBuffer.slice(-120),
  };
}

let notifyTimer = null;
function notifyRendererState() {
  if (notifyTimer) clearTimeout(notifyTimer);
  notifyTimer = setTimeout(async () => {
    notifyTimer = null;
    try {
      const state = await collectFullState();
      if (mainWindow && !mainWindow.isDestroyed()) {
        mainWindow.webContents.send('app:stateChanged', state);
      }
      if (trayPopup && !trayPopup.isDestroyed()) {
        trayPopup.webContents.send('app:stateChanged', state);
      }
    } catch {
      // ignore during shutdown
    }
  }, 220);
}

function createWindow(startHidden = false) {
  const iconPath = path.join(__dirname, '..', 'assets', 'icon.ico');
  mainWindow = new BrowserWindow({
    width: 1160,
    height: 780,
    minWidth: 900,
    minHeight: 620,
    show: !startHidden,
    title: 'Antigravity Control Support',
    backgroundColor: '#090A0D',
    icon: fs.existsSync(iconPath) ? iconPath : undefined,
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });

  mainWindow.loadFile(path.join(__dirname, 'renderer', 'index.html'));

  mainWindow.on('close', (event) => {
    if (!app.isQuitting) {
      event.preventDefault();
      mainWindow.hide();
    }
  });
}

function computeTrayPopupHeight() {
  const count = (quotaStore?.getVisibleAccounts() || []).length;
  const rowsHeight = Math.max(1, count) * 58;
  return Math.min(390, Math.max(210, 98 + rowsHeight));
}

function ensureTrayPopup() {
  if (trayPopup && !trayPopup.isDestroyed()) return trayPopup;
  trayPopup = new BrowserWindow({
    width: 376,
    height: computeTrayPopupHeight(),
    frame: false,
    resizable: false,
    show: false,
    alwaysOnTop: true,
    skipTaskbar: true,
    backgroundColor: '#0B0C10',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
    },
  });
  trayPopup.loadFile(path.join(__dirname, 'renderer', 'tray-popup.html'));
  trayPopup.on('blur', () => {
    if (trayPopup && !trayPopup.isDestroyed() && trayPopup.isVisible()) {
      trayPopup.hide();
    }
  });
  return trayPopup;
}

function showTrayPopup(toggleIfVisible = false) {
  const popup = ensureTrayPopup();
  if (toggleIfVisible && popup.isVisible()) {
    popup.hide();
    return;
  }

  const h = computeTrayPopupHeight();
  const w = 376;
  popup.setSize(w, h, false);
  const cursor = screen.getCursorScreenPoint();
  const display = screen.getDisplayNearestPoint(cursor);
  const wa = display.workArea;
  const x = Math.min(wa.x + wa.width - (w + 8), Math.max(wa.x + 8, cursor.x - Math.round(w / 2)));
  const y = wa.y + wa.height - (h + 8);
  popup.setPosition(Math.round(x), Math.round(y), false);
  popup.show();
  quotaRunner?.requestActiveRefreshSoon?.(200);
  popup.focus();
  notifyRendererState();
}

function updateTrayIconAndMenu() {
  if (!tray) return;

  const primaryPct = pickPrimaryQuotaPercent();
  const ringPng = buildQuotaRingPng(primaryPct, 32);
  tray.setImage(nativeImage.createFromBuffer(ringPng));

  const accounts = quotaStore?.getVisibleAccounts() || [];
  const tipLines = [`Antigravity Control Support v${pkg.version}`];
  accounts.slice(0, 4).forEach((a) => {
    const w = a.geminiWeekly ? `W:${a.geminiWeekly.percentLeft}%` : '';
    const h = a.gemini5h ? `5h:${a.gemini5h.percentLeft}%` : '';
    tipLines.push(`${a.email.split('@')[0]} — ${[w, h].filter(Boolean).join(' · ')}`);
  });
  tray.setToolTip(tipLines.join('\n').slice(0, 127));

  const loginSettings = app.getLoginItemSettings();
  const hoverOn = Boolean(quotaStore?.data?.autoShowOnHover);
  const oidcInfo = driveAuth?.getOidcInfo?.() || { signedIn: false };

  const menu = Menu.buildFromTemplate([
    { label: `Antigravity Control Support v${pkg.version}`, enabled: false },
    {
      label: oidcInfo.signedIn
        ? `● Google (${oidcInfo.oidcSignedIn ? 'OIDC' : 'OAuth'}): ${oidcInfo.email || oidcInfo.name || 'Đã đăng nhập'}`
        : 'Đăng nhập bằng Google (OAuth 2.0 / OIDC)…',
      click: () => {
        mainWindow?.show();
        mainWindow?.focus();
        mainWindow?.webContents.send('app:navigateTab', 'account');
      },
    },
    { type: 'separator' },
    {
      label: '⚡ Mở bảng Antigravity Quota',
      click: () => showTrayPopup(false),
    },
    ...(accounts.length > 0
      ? [{
          label: '⇄ Đổi nhanh tài khoản Antigravity',
          submenu: accounts.map((a) => ({
            label: `${a.isActive ? '● ' : '   '}${a.email}${a.gemini5h ? ` (5h: ${a.gemini5h.percentLeft}%)` : ''}`,
            click: () => quotaRunner?.switchAccount(a.email),
          })),
        }]
      : []),
    {
      label: '+ Thêm / Đăng nhập tài khoản Google',
      click: () => quotaRunner?.openLoginWindow(''),
    },
    {
      label: '↻ Làm mới hạn mức Quota ngay',
      click: () => quotaRunner?.refreshAll(),
    },
    { type: 'separator' },
    {
      label: 'Mở cửa sổ đầy đủ (Sync & Bridge)',
      click: () => {
        mainWindow?.show();
        mainWindow?.focus();
      },
    },
    {
      label: 'Đồng bộ Google Drive ngay',
      enabled: Boolean(driveAuth?.isSignedIn()),
      click: () => syncEngine?.syncAll(),
    },
    {
      label: 'Hiển thị mã QR ghép đôi Android',
      click: () => {
        mainWindow?.show();
        mainWindow?.focus();
        mainWindow?.webContents.send('app:navigateTab', 'pairing');
      },
    },
    { type: 'separator' },
    {
      label: 'Tự hiện popup khi rê chuột vào icon',
      type: 'checkbox',
      checked: hoverOn,
      click: (item) => {
        quotaStore?.updatePreferences({ autoShowOnHover: item.checked });
        updateTrayIconAndMenu();
        notifyRendererState();
      },
    },
    {
      label: 'Khởi động cùng Windows',
      type: 'checkbox',
      checked: Boolean(loginSettings.openAtLogin),
      click: (item) => {
        app.setLoginItemSettings({ openAtLogin: item.checked, args: [] });
        notifyRendererState();
      },
    },
    {
      label: 'Kiểm tra cập nhật song song',
      click: async () => {
        mainWindow?.show();
        mainWindow?.focus();
        mainWindow?.webContents.send('app:navigateTab', 'updates');
        await updater.checkForUpdates();
        notifyRendererState();
      },
    },
    { type: 'separator' },
    {
      label: 'Thoát hẳn ứng dụng',
      click: () => {
        app.isQuitting = true;
        app.quit();
      },
    },
  ]);

  tray.setContextMenu(menu);
}

function createTray() {
  const ringPng = buildQuotaRingPng(pickPrimaryQuotaPercent(), 32);
  tray = new Tray(nativeImage.createFromBuffer(ringPng));
  tray.on('click', () => showTrayPopup(true));
  tray.on('double-click', () => {
    trayPopup?.hide();
    mainWindow?.show();
    mainWindow?.focus();
  });
  let hoverCooldown = 0;
  tray.on('mouse-enter', () => {
    if (!quotaStore?.data?.autoShowOnHover) return;
    if (Date.now() - hoverCooldown < 1200) return;
    hoverCooldown = Date.now();
    if (!trayPopup || !trayPopup.isVisible()) {
      showTrayPopup(false);
    }
  });
  updateTrayIconAndMenu();
}

function registerIpcHandlers() {
  ipcMain.handle('app:getState', async () => collectFullState());

  ipcMain.handle('app:openMainWindow', async (_ev, tab) => {
    trayPopup?.hide();
    mainWindow?.show();
    mainWindow?.focus();
    if (tab) mainWindow?.webContents.send('app:navigateTab', tab);
  });

  ipcMain.handle('config:save', async (_ev, patch) => {
    const rootsChanged =
      Array.isArray(patch.watchRoots) &&
      JSON.stringify(patch.watchRoots) !== JSON.stringify(config.watchRoots);
    const portChanged = patch.bridge?.port && Number(patch.bridge.port) !== Number(config.bridge.port);

    if (patch.deviceName) config.deviceName = String(patch.deviceName).trim();
    if (Array.isArray(patch.watchRoots) && patch.watchRoots.length > 0) {
      config.watchRoots = patch.watchRoots.map((s) => String(s).trim()).filter(Boolean);
    }
    if (patch.driveRootFolderName) config.driveRootFolderName = String(patch.driveRootFolderName).trim();
    if (patch.syncIntervalSeconds) config.syncIntervalSeconds = Math.max(10, Number(patch.syncIntervalSeconds));
    if (patch.maxFileSizeMB) config.maxFileSizeMB = Math.max(1, Number(patch.maxFileSizeMB));
    if (Array.isArray(patch.extraIgnorePatterns)) {
      config.extraIgnorePatterns = patch.extraIgnorePatterns.map((s) => String(s).trim()).filter(Boolean);
    }
    if (patch.googleOAuth) {
      config.googleOAuth = {
        ...config.googleOAuth,
        clientId: String(patch.googleOAuth.clientId || '').trim(),
        clientSecret: String(patch.googleOAuth.clientSecret || '').trim(),
      };
    }
    if (patch.bridge) {
      config.bridge = {
        ...config.bridge,
        enabled: patch.bridge.enabled !== undefined ? Boolean(patch.bridge.enabled) : config.bridge.enabled,
        port: patch.bridge.port ? Number(patch.bridge.port) : config.bridge.port,
        agyPath: patch.bridge.agyPath ? String(patch.bridge.agyPath).trim() : config.bridge.agyPath,
      };
    }
    if (patch.geminiApiKeyForPairing !== undefined) {
      config.geminiApiKeyForPairing = String(patch.geminiApiKeyForPairing || '').trim();
    }
    if (patch.autoStartEnabled !== undefined) {
      app.setLoginItemSettings({ openAtLogin: Boolean(patch.autoStartEnabled), args: ['--hidden'] });
    }

    engineModules.configMod.saveConfig(config);
    pushLog('INFO', 'Config', 'Đã lưu cấu hình Antigravity Control Support.');

    if (rootsChanged || portChanged) await restartWatcherAndSync();
    cachedAgyVersion = await agyRunner.getVersion().catch(() => null);
    updateTrayIconAndMenu();
    notifyRendererState();
    return collectFullState();
  });

  ipcMain.handle('dialog:pickFolder', async () => {
    const res = await dialog.showOpenDialog(mainWindow, {
      title: 'Chọn thư mục chứa các dự án Antigravity',
      properties: ['openDirectory'],
    });
    return res.canceled || !res.filePaths?.length ? null : res.filePaths[0];
  });

  ipcMain.handle('drive:signIn', async (_ev, loginHint = '') => {
    try {
      pushLog('INFO', 'GoogleOIDC', 'Đang mở trình duyệt Đăng nhập bằng Google (OAuth 2.0 / OIDC · PKCE S256)…');
      await driveAuth.authenticateInteractive({ loginHint });
      syncEngine.stop();
      syncEngine.startPeriodicSync();
      await Promise.allSettled([
        syncEngine.publishQuotaSnapshot(),
        syncEngine.publishModelCatalog(),
      ]);
      if (mainWindow && !mainWindow.isDestroyed()) {
        if (mainWindow.isMinimized()) mainWindow.restore();
        mainWindow.show();
        mainWindow.focus();
      }
      const oidc = driveAuth.getOidcInfo();
      pushLog('INFO', 'GoogleOIDC', `Đăng nhập thành công: ${oidc.name || oidc.email} (${oidc.email})`);
      updateTrayIconAndMenu();
      notifyRendererState();
      return { ok: true, state: await collectFullState() };
    } catch (err) {
      pushLog('ERROR', 'GoogleOIDC', err.message);
      return { ok: false, error: err.message };
    }
  });

  ipcMain.handle('drive:cancelSignIn', async () => {
    driveAuth?.cancelPendingAuth?.();
    pushLog('INFO', 'GoogleOIDC', 'Đã hủy phiên chờ đăng nhập Google.');
    return { ok: true };
  });

  ipcMain.handle('drive:importCredentialsJson', async () => {
    try {
      const res = await dialog.showOpenDialog(mainWindow, {
        title: 'Chọn tệp OAuth Desktop JSON tải từ Google Cloud Console',
        filters: [{ name: 'Google OAuth JSON', extensions: ['json'] }],
        properties: ['openFile'],
      });
      if (res.canceled || !res.filePaths?.length) return { ok: false, canceled: true };
      const raw = fs.readFileSync(res.filePaths[0], 'utf8');
      const parsed = engineModules.driveAuthMod.parseGoogleOAuthCredentialsJson(raw);
      config.googleOAuth = {
        ...config.googleOAuth,
        clientId: parsed.clientId,
        clientSecret: parsed.clientSecret,
      };
      engineModules.configMod.saveConfig(config);
      pushLog('INFO', 'GoogleOIDC', `Đã nhập Google OAuth Desktop Client ID (${parsed.clientId.slice(0, 20)}…)`);
      notifyRendererState();
      return { ok: true, clientId: parsed.clientId, state: await collectFullState() };
    } catch (err) {
      pushLog('ERROR', 'GoogleOIDC', `Lỗi nhập tệp JSON: ${err.message}`);
      return { ok: false, error: err.message };
    }
  });

  ipcMain.handle('drive:signOut', async () => {
    syncEngine.stop();
    await driveAuth.signOut();
    pushLog('INFO', 'GoogleOIDC', 'Đã đăng xuất & thu hồi phiên Google OAuth 2.0 / OIDC.');
    updateTrayIconAndMenu();
    notifyRendererState();
    return collectFullState();
  });

  ipcMain.handle('drive:syncNow', async () => {
    const summary = await syncEngine.syncAll();
    return { summary, state: await collectFullState() };
  });

  ipcMain.handle('bridge:toggle', async (_ev, enabled) => {
    config.bridge.enabled = Boolean(enabled);
    engineModules.configMod.saveConfig(config);
    if (enabled) await startBridgeServer();
    else stopBridgeServer();
    return collectFullState();
  });

  ipcMain.handle('bridge:rotateToken', async () => {
    config.bridge.token = crypto.randomBytes(24).toString('hex');
    engineModules.configMod.saveConfig(config);
    syncEngine?.publishDeviceHeartbeat?.();
    return collectFullState();
  });

  ipcMain.handle('internet:toggle', async (_ev, enabled) => {
    config.internetRemote = { ...(config.internetRemote || {}), enabled: Boolean(enabled) };
    engineModules.configMod.saveConfig(config);
    await internetTunnel?.setEnabled(Boolean(enabled));
    syncEngine?.publishDeviceHeartbeat?.();
    return collectFullState();
  });

  ipcMain.handle('internet:restart', async () => {
    await internetTunnel?.restart();
    return collectFullState();
  });

  ipcMain.handle('internet:keepAwake', async (_ev, enabled) => {
    config.internetRemote = { ...(config.internetRemote || {}), keepAwake: Boolean(enabled) };
    engineModules.configMod.saveConfig(config);
    applyKeepAwakeSetting(Boolean(enabled));
    syncEngine?.publishDeviceHeartbeat?.();
    return collectFullState();
  });

  ipcMain.handle('rdp:enable', async () => {
    const res = await engineModules.internetTunnelMod.enableWindowsRdpElevated();
    cachedRdpState = await engineModules.internetTunnelMod.inspectWindowsRdpQuick().catch(() => cachedRdpState);
    syncEngine?.publishDeviceHeartbeat?.();
    notifyRendererState();
    return { ...res, state: await collectFullState() };
  });

  ipcMain.handle('prefs:updateLive', async (_ev, patch) => {
    const payload = { ...(patch || {}), updatedAtMs: Date.now(), updatedBy: 'windows' };
    if (bridgeServer) {
      bridgeServer.applyLivePrefsUpdate(payload, { publishDrive: true });
    } else {
      config.livePrefs = { ...(config.livePrefs || {}), ...payload };
      engineModules.configMod.saveConfig(config);
      syncEngine?.publishLivePrefs?.(config.livePrefs);
    }
    return collectFullState();
  });

  ipcMain.handle('desktop:toggleInject', async (_ev, enabled) => {
    config.desktopControl = { ...(config.desktopControl || {}), directDesktopInject: Boolean(enabled) };
    engineModules.configMod.saveConfig(config);
    notifyRendererState();
    return collectFullState();
  });

  ipcMain.handle('desktop:toggleDuoRelay', async (_ev, enabled) => {
    config.desktopControl = { ...(config.desktopControl || {}), duoRelayEnabled: Boolean(enabled) };
    engineModules.configMod.saveConfig(config);
    if (enabled) duoRelay?.start(); else duoRelay?.stop();
    syncEngine?.publishDeviceHeartbeat?.();
    notifyRendererState();
    return collectFullState();
  });

  ipcMain.handle('bridge:runCommand', async (_ev, { projectName, command }) => {
    const proj = watcher.discoverProjects().find((p) => p.name === projectName);
    const cwd = proj?.localPath || config.watchRoots?.[0] || process.cwd();
    return new Promise((resolve) => {
      let output = '';
      agyRunner.startShellCommand({
        command,
        cwd,
        onEvent: (ev) => { if (ev.text) output += ev.text; },
        onClose: ({ exitCode }) => resolve({ exitCode, output }),
      });
    });
  });

  // --- Antigravity Quota IPC handlers ---
  ipcMain.handle('quota:refreshAll', async () => {
    await quotaRunner.refreshAll();
    return collectFullState();
  });

  ipcMain.handle('quota:addAccount', async (_ev, email) => {
    trayPopup?.hide();
    return quotaRunner.openLoginWindow(email || '');
  });

  ipcMain.handle('quota:switchAccount', async (_ev, email) => {
    const res = await quotaRunner.switchAccount(email);
    updateTrayIconAndMenu();
    notifyRendererState();
    return { ...res, state: await collectFullState() };
  });

  ipcMain.handle('quota:removeAccount', async (_ev, id) => {
    quotaStore.removeAccount(id);
    syncEngine?.publishQuotaSnapshot?.();
    updateTrayIconAndMenu();
    notifyRendererState();
    return collectFullState();
  });

  ipcMain.handle('quota:toggleHide', async (_ev, { id, hidden }) => {
    quotaStore.hideAccount(id, hidden);
    syncEngine?.publishQuotaSnapshot?.();
    updateTrayIconAndMenu();
    notifyRendererState();
    return collectFullState();
  });

  ipcMain.handle('quota:updatePrefs', async (_ev, patch) => {
    quotaStore.updatePreferences(patch);
    if (patch.refreshIntervalSeconds !== undefined) {
      quotaRunner.startPeriodicRefresh();
    }
    updateTrayIconAndMenu();
    notifyRendererState();
    return collectFullState();
  });

  ipcMain.handle('models:refresh', async () => {
    await modelCatalog.refresh(config.bridge?.agyPath || 'agy');
    await syncEngine?.publishModelCatalog?.();
    pushLog('INFO', 'Models', `Đã cập nhật ${modelCatalog.getCatalog().models.length} mô hình AI mới nhất.`);
    notifyRendererState();
    return collectFullState();
  });

  ipcMain.handle('shell:openPath', async (_ev, targetPath) => {
    if (targetPath && fs.existsSync(targetPath)) await shell.openPath(targetPath);
  });

  ipcMain.handle('shell:openExternal', async (_ev, url) => {
    if (url && /^https?:\/\//i.test(url)) await shell.openExternal(url);
  });

  ipcMain.handle('updater:check', async () => {
    const state = await updater.checkForUpdates();
    notifyRendererState();
    return state;
  });

  ipcMain.handle('updater:downloadAndInstall', async () => {
    try {
      await updater.downloadWindowsInstaller((st) => {
        if (mainWindow && !mainWindow.isDestroyed()) {
          mainWindow.webContents.send('updater:progress', st);
        }
      });
      updater.launchInstallerAndQuit(app);
      return { ok: true };
    } catch (err) {
      pushLog('ERROR', 'Updater', err.message);
      return { ok: false, error: err.message };
    }
  });
}

app.on('second-instance', () => {
  if (mainWindow) {
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.show();
    mainWindow.focus();
  }
});

app.whenReady().then(async () => {
  // Always run silently in the background System Tray unless explicitly launched with --show
  const startHidden = !process.argv.includes('--show');
  await initEngine();
  registerIpcHandlers();
  createWindow(startHidden);
  createTray();

  setTimeout(async () => {
    await updater.checkForUpdates();
    notifyRendererState();
  }, 4000);
});

app.on('before-quit', () => {
  app.isQuitting = true;
  if (modelRefreshTimer) clearInterval(modelRefreshTimer);
  quotaRunner?.stop();
  syncEngine?.stop();
  watcher?.stop();
  nativeWatcher?.stop();
  internetTunnel?.stop();
  duoRelay?.stop();
  desktopInjector?.stop();
  applyKeepAwakeSetting(false);
  bridgeServer?.stop();
});

app.on('window-all-closed', (e) => {
  if (!app.isQuitting) e.preventDefault?.();
});
