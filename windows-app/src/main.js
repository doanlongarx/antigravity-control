const { app, BrowserWindow, Tray, Menu, ipcMain, dialog, shell, nativeImage } = require('electron');
const path = require('node:path');
const fs = require('node:fs');
const crypto = require('node:crypto');
const { pathToFileURL } = require('node:url');
const { WindowsParallelUpdater } = require('./updater.js');

const pkg = require('../package.json');

// Prevent multiple instances running conflicting sync/bridge ports
const gotSingleLock = app.requestSingleInstanceLock();
if (!gotSingleLock) {
  app.quit();
  process.exit(0);
}

let mainWindow = null;
let tray = null;
let engineModules = null;
let config = null;
let driveAuth = null;
let driveClient = null;
let watcher = null;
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
  const abs = getEnginePath(rel);
  return import(pathToFileURL(abs).href);
}

function loadProtocolManifest() {
  const p = path.join(__dirname, '..', 'engine', 'protocol.json');
  try {
    return JSON.parse(fs.readFileSync(p, 'utf8'));
  } catch {
    return { appVersion: pkg.version, protocolVersion: 2, githubRepo: 'doanlongarx/antigravity-control' };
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
  };

  config = configMod.loadConfig();
  driveAuth = new driveAuthMod.DriveAuth(config);
  driveClient = new driveClientMod.DriveClient(driveAuth);
  watcher = new watcherMod.WorkspaceFileWatcher(config);
  syncEngine = new syncEngineMod.DriveSyncEngine({ config, driveClient, watcher });
  agyRunner = new agyRunnerMod.AgyRunner(config);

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
    updateTrayMenu();
    notifyRendererState();
  });

  watcher.start();
  pushLog('INFO', 'Agent', `Đang theo dõi: ${(config.watchRoots || []).join(', ')}`);

  cachedAgyVersion = await agyRunner.getVersion().catch(() => null);

  if (driveAuth.isSignedIn()) {
    syncEngine.startPeriodicSync();
    pushLog('INFO', 'DriveSync', `Google Drive đã kết nối (${driveAuth.getAccountInfo()?.email || 'OK'})`);
  } else {
    pushLog('WARN', 'DriveSync', 'Chưa đăng nhập Google Drive — vào tab Cài đặt để đăng nhập bằng Google.');
  }

  if (config.bridge?.enabled !== false) {
    await startBridgeServer();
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
    });
    await bridgeServer.start();
    bridgeRunning = true;
    const net = engineModules.netMod.detectNetworkAddresses();
    pushLog(
      'INFO',
      'Bridge',
      `Desktop Bridge sẵn sàng tại http://${net.primaryLan}:${config.bridge.port}${net.tailscale ? ` · Tailscale ${net.tailscale}` : ''}`
    );
  } catch (err) {
    bridgeRunning = false;
    pushLog('ERROR', 'Bridge', `Không thể bật Desktop Bridge: ${err.message}`);
  }
  updateTrayMenu();
  notifyRendererState();
}

function stopBridgeServer() {
  if (bridgeServer) {
    bridgeServer.stop();
    bridgeServer = null;
  }
  bridgeRunning = false;
  pushLog('INFO', 'Bridge', 'Đã tắt Desktop Bridge (chế độ chỉ đồng bộ Google Drive)');
  updateTrayMenu();
  notifyRendererState();
}

async function restartWatcherAndSync() {
  watcher?.stop();
  syncEngine?.stop();

  watcher = new engineModules.watcherMod.WorkspaceFileWatcher(config);
  syncEngine = new engineModules.syncEngineMod.DriveSyncEngine({ config, driveClient, watcher });

  watcher.on('projectDiscovered', ({ name }) => {
    pushLog('INFO', 'Watcher', `Phát hiện dự án mới: ${name}`);
    notifyRendererState();
  });
  syncEngine.on('syncStatus', () => {
    updateTrayMenu();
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
      account: driveAuth.getAccountInfo(),
      summary: syncEngine?.lastSummary || { status: 'idle' },
    },
    bridge: {
      running: bridgeRunning,
      port: config.bridge?.port || 4810,
      connectedClients: bridgeServer?.clients?.size || 0,
      agyVersion: cachedAgyVersion,
      network: net,
    },
    pairing: {
      uri: pairUri,
      qrSvg,
      apkUrl,
      apkQrSvg,
    },
    defaultIgnoredDirs: Array.from(engineModules.ignoreMod.DEFAULT_IGNORED_DIRS),
    projects,
    updater: updater.state,
    logs: logBuffer.slice(-120),
  };
}

let notifyTimer = null;
function notifyRendererState() {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  if (notifyTimer) clearTimeout(notifyTimer);
  notifyTimer = setTimeout(async () => {
    notifyTimer = null;
    try {
      const state = await collectFullState();
      if (mainWindow && !mainWindow.isDestroyed()) {
        mainWindow.webContents.send('app:stateChanged', state);
      }
    } catch {
      // ignore transient shutdown state
    }
  }, 250);
}

function createWindow(startHidden = false) {
  const iconPath = path.join(__dirname, '..', 'assets', 'icon.ico');
  mainWindow = new BrowserWindow({
    width: 1140,
    height: 760,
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
      if (tray) {
        tray.displayBalloon?.({
          title: 'Antigravity Control Support vẫn đang chạy ngầm',
          content: 'Đồng bộ Google Drive 2 chiều & Desktop Bridge vẫn hoạt động tại khay hệ thống.',
        });
      }
    }
  });
}

function updateTrayMenu() {
  if (!tray) return;
  const loginSettings = app.getLoginItemSettings();
  const driveStatus = driveAuth?.isSignedIn()
    ? `Google Drive: ${syncEngine?.lastSummary?.status || 'sẵn sàng'}`
    : 'Google Drive: Chưa đăng nhập';
  const bridgeStatus = bridgeRunning ? `Desktop Bridge: Bật (:${config?.bridge?.port || 4810})` : 'Desktop Bridge: Tắt';

  tray.setToolTip(`Antigravity Control Support v${pkg.version}\n${driveStatus}\n${bridgeStatus}`);

  const menu = Menu.buildFromTemplate([
    { label: `Antigravity Control Support v${pkg.version}`, enabled: false },
    { label: driveStatus, enabled: false },
    { label: bridgeStatus, enabled: false },
    { type: 'separator' },
    {
      label: 'Mở cửa sổ chính',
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
      label: 'Khởi động cùng Windows',
      type: 'checkbox',
      checked: Boolean(loginSettings.openAtLogin),
      click: (item) => {
        app.setLoginItemSettings({
          openAtLogin: item.checked,
          args: ['--hidden'],
        });
        notifyRendererState();
      },
    },
    {
      label: 'Kiểm tra cập nhật (Windows + Android)',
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
  const trayIconPath = path.join(__dirname, '..', 'assets', 'tray.png');
  const img = fs.existsSync(trayIconPath)
    ? nativeImage.createFromPath(trayIconPath)
    : nativeImage.createEmpty();

  tray = new Tray(img);
  tray.on('double-click', () => {
    mainWindow?.show();
    mainWindow?.focus();
  });
  updateTrayMenu();
}

function registerIpcHandlers() {
  ipcMain.handle('app:getState', async () => collectFullState());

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
      app.setLoginItemSettings({
        openAtLogin: Boolean(patch.autoStartEnabled),
        args: ['--hidden'],
      });
    }

    engineModules.configMod.saveConfig(config);
    pushLog('INFO', 'Config', 'Đã lưu cấu hình Antigravity Control Support.');

    if (rootsChanged || portChanged) {
      await restartWatcherAndSync();
    }
    cachedAgyVersion = await agyRunner.getVersion().catch(() => null);
    updateTrayMenu();
    return collectFullState();
  });

  ipcMain.handle('dialog:pickFolder', async () => {
    const res = await dialog.showOpenDialog(mainWindow, {
      title: 'Chọn thư mục chứa các dự án Antigravity',
      properties: ['openDirectory'],
    });
    if (res.canceled || !res.filePaths?.length) return null;
    return res.filePaths[0];
  });

  ipcMain.handle('drive:signIn', async () => {
    try {
      pushLog('INFO', 'DriveAuth', 'Đang mở trình duyệt đăng nhập Google Drive…');
      await driveAuth.authenticateInteractive();
      pushLog('INFO', 'DriveAuth', `Đăng nhập thành công: ${driveAuth.getAccountInfo()?.email || 'Google Account'}`);
      syncEngine.stop();
      syncEngine.startPeriodicSync();
      updateTrayMenu();
      return { ok: true, state: await collectFullState() };
    } catch (err) {
      pushLog('ERROR', 'DriveAuth', err.message);
      return { ok: false, error: err.message };
    }
  });

  ipcMain.handle('drive:signOut', async () => {
    syncEngine.stop();
    const tokensPath = engineModules.configMod.TOKENS_PATH;
    if (fs.existsSync(tokensPath)) fs.unlinkSync(tokensPath);
    driveAuth.tokens = null;
    pushLog('INFO', 'DriveAuth', 'Đã đăng xuất Google Drive trên PC.');
    updateTrayMenu();
    return collectFullState();
  });

  ipcMain.handle('drive:syncNow', async () => {
    const summary = await syncEngine.syncAll();
    return { summary, state: await collectFullState() };
  });

  ipcMain.handle('bridge:toggle', async (_ev, enabled) => {
    config.bridge.enabled = Boolean(enabled);
    engineModules.configMod.saveConfig(config);
    if (enabled) {
      await startBridgeServer();
    } else {
      stopBridgeServer();
    }
    return collectFullState();
  });

  ipcMain.handle('bridge:rotateToken', async () => {
    config.bridge.token = crypto.randomBytes(24).toString('hex');
    engineModules.configMod.saveConfig(config);
    pushLog('INFO', 'Bridge', 'Đã tạo mới Bridge Token (hãy quét lại mã QR trên Android).');
    return collectFullState();
  });

  ipcMain.handle('bridge:runCommand', async (_ev, { projectName, command }) => {
    const discovered = watcher.discoverProjects();
    const proj = discovered.find((p) => p.name === projectName);
    const cwd = proj?.localPath || config.watchRoots?.[0] || process.cwd();
    return new Promise((resolve) => {
      let output = '';
      agyRunner.startShellCommand({
        command,
        cwd,
        onEvent: (ev) => {
          if (ev.text) output += ev.text;
        },
        onClose: ({ exitCode }) => {
          resolve({ exitCode, output });
        },
      });
    });
  });

  ipcMain.handle('shell:openPath', async (_ev, targetPath) => {
    if (targetPath && fs.existsSync(targetPath)) {
      await shell.openPath(targetPath);
    }
  });

  ipcMain.handle('shell:openExternal', async (_ev, url) => {
    if (url && /^https?:\/\//i.test(url)) {
      await shell.openExternal(url);
    }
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
  const startHidden = process.argv.includes('--hidden');
  await initEngine();
  registerIpcHandlers();
  createWindow(startHidden);
  createTray();

  // Check for parallel Windows + Android updates quietly on startup
  setTimeout(async () => {
    await updater.checkForUpdates();
    notifyRendererState();
  }, 4000);
});

app.on('before-quit', () => {
  app.isQuitting = true;
  syncEngine?.stop();
  watcher?.stop();
  bridgeServer?.stop();
});

app.on('window-all-closed', (e) => {
  // Stay alive in Windows system tray until user chooses Quit
  if (!app.isQuitting) e.preventDefault?.();
});
