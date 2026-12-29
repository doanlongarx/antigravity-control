#!/usr/bin/env node
import { loadConfig, saveConfig, CONFIG_PATH } from './config.js';
import { DriveAuth } from './drive/driveAuth.js';
import { DriveClient } from './drive/driveClient.js';
import { WorkspaceFileWatcher } from './sync/fileWatcher.js';
import { DriveSyncEngine } from './sync/syncEngine.js';
import { AgyRunner } from './bridge/agyRunner.js';
import { DesktopBridgeServer } from './bridge/bridgeServer.js';
import { InternetTunnelManager } from './bridge/internetTunnel.js';
import { QuotaStore } from './quota/quotaStore.js';
import { ModelCatalogService } from './models/modelCatalog.js';
import { NativeTranscriptWatcher } from './sync/nativeTranscriptWatcher.js';
import { buildPairingUri, renderTerminalQr } from './bridge/qrPairing.js';
import { detectNetworkAddresses } from './utils/network.js';
import { createLogger } from './utils/logger.js';

const log = createLogger('Main');

async function main() {
  const args = process.argv.slice(2);
  const config = loadConfig();

  if (args.includes('--add-root')) {
    const idx = args.indexOf('--add-root');
    const dir = args[idx + 1];
    if (!dir) {
      console.error('Vui lòng chỉ định đường dẫn sau --add-root');
      process.exit(1);
    }
    if (!config.watchRoots.includes(dir)) {
      config.watchRoots.push(dir);
      saveConfig(config);
      console.log(`Đã thêm thư mục theo dõi: ${dir}`);
    } else {
      console.log(`Thư mục đã có trong danh sách theo dõi: ${dir}`);
    }
    return;
  }

  const driveAuth = new DriveAuth(config);
  const driveClient = new DriveClient(driveAuth);
  const watcher = new WorkspaceFileWatcher(config);
  const quotaStore = new QuotaStore();
  const modelCatalog = new ModelCatalogService();
  const nativeWatcher = new NativeTranscriptWatcher(config);
  const agyRunner = new AgyRunner(config);
  const internetTunnel = new InternetTunnelManager({
    port: config.bridge?.port || 4810,
    enabled: config.internetRemote?.enabled !== false,
  });
  const syncEngine = new DriveSyncEngine({ config, driveClient, watcher, quotaStore, modelCatalog, agyRunner, nativeWatcher, internetTunnel });

  internetTunnel.on('tunnelReady', () => {
    syncEngine.publishDeviceHeartbeat();
  });

  nativeWatcher.on('sessionUpdated', (session) => {
    syncEngine.scheduleLiveSessionPublish(session);
  });

  // Auto-refresh live Antigravity models (agy CLI + antigravity.google) on startup & every 6h
  modelCatalog.refresh(agyRunner.getAgyPath()).then(() => syncEngine.publishModelCatalog());
  setInterval(() => {
    modelCatalog.refresh(agyRunner.getAgyPath()).then(() => syncEngine.publishModelCatalog());
  }, 6 * 3600_000);

  // Refresh Desktop (agy) quota immediately and periodically
  quotaStore.refreshFromAgyCli(agyRunner.getAgyPath());
  setInterval(() => {
    quotaStore.refreshFromAgyCli(agyRunner.getAgyPath()).then(() => syncEngine.publishQuotaSnapshot());
  }, 120_000);

  if (args.includes('--auth')) {
    await driveAuth.authenticateInteractive();
    await syncEngine.syncAll();
    return;
  }

  if (args.includes('--qr')) {
    const uri = buildPairingUri(config, { includeSecrets: true });
    console.log('\nQuét mã QR dưới đây bằng ứng dụng Antigravity Control (Android 8+):\n');
    console.log(await renderTerminalQr(uri));
    console.log('URI:', uri);
    return;
  }

  if (args.includes('--status')) {
    const projects = watcher.discoverProjects();
    const net = detectNetworkAddresses();
    console.log(JSON.stringify({
      configPath: CONFIG_PATH,
      deviceName: config.deviceName,
      watchRoots: config.watchRoots,
      driveSignedIn: driveAuth.isSignedIn(),
      driveAccount: driveAuth.getAccountInfo(),
      discoveredProjects: projects.map((p) => p.name),
      bridgePort: config.bridge.port,
      network: net,
    }, null, 2));
    return;
  }

  const syncOnly = args.includes('--sync-only');
  const bridgeOnly = args.includes('--bridge-only');

  log.info(`Khởi động Antigravity Control PC Agent (${config.deviceName})`);
  log.info(`File cấu hình: ${CONFIG_PATH}`);
  log.info(`Thư mục dự án đang theo dõi: ${config.watchRoots.join(', ')}`);

  watcher.start();
  nativeWatcher.start();

  if (!bridgeOnly) {
    if (driveAuth.isSignedIn()) {
      syncEngine.startPeriodicSync();
    } else {
      log.warn('Google Drive chưa đăng nhập. Hãy mở http://localhost:' + config.bridge.port + '/setup hoặc chạy "npm run auth" để kết nối Google Drive.');
    }
  }

  let bridgeServer = null;
  if (!syncOnly && config.bridge?.enabled !== false) {
    bridgeServer = new DesktopBridgeServer({
      config,
      watcher,
      syncEngine,
      agyRunner,
      driveAuth,
      quotaStore,
      modelCatalog,
      nativeWatcher,
      internetTunnel,
    });
    await bridgeServer.start();
    if (config.internetRemote?.enabled !== false) {
      internetTunnel.start();
    }

    if (!args.includes('--daemon')) {
      const uri = buildPairingUri(config, { includeSecrets: true });
      console.log('\n--- MÃ QR GHÉP ĐÔI NHANH (Android 8+) ---');
      console.log(await renderTerminalQr(uri));
      console.log(`Trang cài đặt PC: http://localhost:${config.bridge.port}/setup\n`);
    }
  }

  const shutdown = () => {
    log.info('Đang dừng Antigravity Control PC Agent...');
    syncEngine.stop();
    watcher.stop();
    nativeWatcher.stop();
    internetTunnel.stop();
    bridgeServer?.stop();
    process.exit(0);
  };

  process.on('SIGINT', shutdown);
  process.on('SIGTERM', shutdown);
}

main().catch((err) => {
  log.error('Lỗi nghiêm trọng:', err.message);
  process.exit(1);
});
