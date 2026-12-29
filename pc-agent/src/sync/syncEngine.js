import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { EventEmitter } from 'node:events';
import { listProjectFiles, IgnoreFilter } from './ignoreFilter.js';
import { SyncStateStore } from './syncState.js';
import { hashFile } from '../utils/hash.js';
import { detectNetworkAddresses } from '../utils/network.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('SyncEngine');
const FOLDER_MIME = 'application/vnd.google-apps.folder';
const FILE_CONCURRENCY = 6;

function isTransientFsError(err) {
  const code = err?.code || '';
  return code === 'EBUSY' || code === 'ENOENT' || code === 'EPERM' || code === 'EACCES' || code === 'EMFILE';
}

async function runWithConcurrency(items, limit, worker) {
  if (!items.length) return;
  let index = 0;
  const runners = Array.from({ length: Math.min(limit, items.length) }, async () => {
    while (index < items.length) {
      const i = index++;
      await worker(items[i], i);
    }
  });
  await Promise.all(runners);
}

export class DriveSyncEngine extends EventEmitter {
  constructor({ config, driveClient, watcher, quotaStore = null, modelCatalog = null }) {
    super();
    this.config = config;
    this.drive = driveClient;
    this.watcher = watcher;
    this.quotaStore = quotaStore;
    this.modelCatalog = modelCatalog;
    this.stateStore = new SyncStateStore();
    this.rootIds = null;
    this.rootIdsPromise = null;
    this.isSyncing = false;
    this.syncQueue = new Set();
    this.timer = null;
    this.lastSummary = {
      status: 'idle',
      lastSyncAt: null,
      uploaded: 0,
      downloaded: 0,
      deleted: 0,
      conflicts: 0,
      skipped: 0,
      error: null,
      projects: [],
    };
  }

  async ensureDriveRoots() {
    if (this.rootIds) return this.rootIds;
    if (this.rootIdsPromise) return this.rootIdsPromise;

    this.rootIdsPromise = (async () => {
      const rootName = this.config.driveRootFolderName || 'AntigravityControl';
      const rootId = await this.drive.ensureFolder('root', rootName);
      const projectsRootId = await this.drive.ensureFolder(rootId, 'projects');
      const devicesRootId = await this.drive.ensureFolder(rootId, 'devices');
      const conversationsRootId = await this.drive.ensureFolder(rootId, 'conversations');
      const quotaRootId = await this.drive.ensureFolder(rootId, 'quota');
      const modelsRootId = await this.drive.ensureFolder(rootId, 'models');

      this.rootIds = { rootId, projectsRootId, devicesRootId, conversationsRootId, quotaRootId, modelsRootId };
      return this.rootIds;
    })();

    try {
      return await this.rootIdsPromise;
    } finally {
      this.rootIdsPromise = null;
    }
  }

  async publishModelCatalog() {
    if (!this.modelCatalog || !this.drive.auth.isSignedIn()) return;
    try {
      const { modelsRootId } = await this.ensureDriveRoots();
      await this.drive.upsertJsonFile(modelsRootId, 'catalog.json', this.modelCatalog.getCatalog());
    } catch (err) {
      log.warn('Không thể đẩy danh mục mô hình lên Google Drive:', err.message);
    }
  }

  async publishQuotaSnapshot() {
    if (!this.quotaStore || !this.drive.auth.isSignedIn()) return;
    try {
      const { quotaRootId } = await this.ensureDriveRoots();
      await this.drive.upsertJsonFile(quotaRootId, 'accounts.json', this.quotaStore.getSnapshot());
    } catch (err) {
      log.warn('Không thể đẩy dữ liệu Antigravity Quota lên Google Drive:', err.message);
    }
  }

  async publishDeviceHeartbeat() {
    try {
      const { devicesRootId } = await this.ensureDriveRoots();
      const net = detectNetworkAddresses();
      const payload = {
        deviceId: this.config.deviceId,
        deviceName: this.config.deviceName,
        appVersion: '1.6.1',
        protocolVersion: 5,
        platform: process.platform,
        hostname: os.hostname(),
        bridgeEnabled: Boolean(this.config.bridge?.enabled),
        bridgePort: this.config.bridge?.port || 4810,
        lanIp: net.primaryLan,
        tailscaleIp: net.tailscale,
        allLanIps: net.allLan,
        projects: this.watcher.discoverProjects().map((p) => p.name),
        online: true,
        lastSeen: new Date().toISOString(),
      };
      await this.drive.upsertJsonFile(devicesRootId, `${this.config.deviceId}.json`, payload);
    } catch (err) {
      log.warn('Không thể cập nhật heartbeat thiết bị lên Drive:', err.message);
    }
  }

  async syncAll() {
    if (!this.drive.auth.isSignedIn()) {
      this.lastSummary.status = 'unauthenticated';
      this.lastSummary.error = 'Chưa đăng nhập Google Drive';
      return this.lastSummary;
    }

    if (this.isSyncing) {
      return this.lastSummary;
    }

    this.isSyncing = true;
    this.emit('syncStatus', { status: 'syncing' });

    const totals = { uploaded: 0, downloaded: 0, deleted: 0, conflicts: 0, skipped: 0 };
    const projectErrors = [];

    try {
      const { projectsRootId } = await this.ensureDriveRoots();
      const localProjects = this.watcher.discoverProjects();
      const localByName = new Map(localProjects.map((p) => [p.name, p]));

      // Publish PC heartbeat, quota & model catalog upfront so Android immediately discovers this PC
      await Promise.allSettled([
        this.publishDeviceHeartbeat(),
        this.publishQuotaSnapshot(),
        this.publishModelCatalog(),
      ]);

      // Also check remote projects created on Android while PC was off!
      const remoteProjectFolders = (await this.drive.listChildren(projectsRootId))
        .filter((f) => f.mimeType === FOLDER_MIME);

      const defaultRoot = this.config.watchRoots?.[0];
      for (const remoteFolder of remoteProjectFolders) {
        if (!localByName.has(remoteFolder.name) && defaultRoot) {
          const newLocalPath = path.join(defaultRoot, remoteFolder.name);
          fs.mkdirSync(newLocalPath, { recursive: true });
          log.info(`Phát hiện dự án mới từ Google Drive (Android): ${remoteFolder.name} -> ${newLocalPath}`);
          localByName.set(remoteFolder.name, {
            name: remoteFolder.name,
            root: defaultRoot,
            localPath: newLocalPath,
          });
        }
      }

      // Phase 1: Register ALL project folders on Google Drive immediately (< 2s)
      // so Android sees every project right away without waiting for large uploads!
      const orderedProjects = Array.from(localByName.values()).sort((a, b) => a.name.localeCompare(b.name));
      await runWithConcurrency(orderedProjects, 5, async (project) => {
        try {
          await this.drive.ensureFolder(projectsRootId, project.name);
        } catch (err) {
          log.warn(`Không thể tạo thư mục Drive cho [${project.name}]:`, err.message);
        }
      });

      // Phase 2: Sync files per project with full fault isolation (never let 1 project block others)
      const projectSummaries = [];
      for (const project of orderedProjects) {
        try {
          const res = await this.syncSingleProject(project.name, project.localPath, projectsRootId);
          totals.uploaded += res.uploaded;
          totals.downloaded += res.downloaded;
          totals.deleted += res.deleted;
          totals.conflicts += res.conflicts;
          totals.skipped += res.skipped || 0;
          projectSummaries.push(res);
          if (res.uploaded + res.downloaded + res.deleted > 0) {
            log.info(
              `Dự án [${project.name}]: ↑${res.uploaded} ↓${res.downloaded} ×${res.deleted} !${res.conflicts}${res.skipped ? ` (bỏ qua ${res.skipped} tệp đang khóa)` : ''}`
            );
          }
        } catch (projErr) {
          log.error(`Lỗi đồng bộ dự án [${project.name}] (tiếp tục các dự án khác):`, projErr.message);
          projectErrors.push(`${project.name}: ${projErr.message}`);
        }
      }

      await this.publishDeviceHeartbeat();

      this.lastSummary = {
        status: projectErrors.length > 0 && projectSummaries.length === 0 ? 'error' : 'synced',
        lastSyncAt: new Date().toISOString(),
        ...totals,
        error: projectErrors.length > 0 ? projectErrors.join(' | ') : null,
        projects: projectSummaries,
      };
      this.emit('syncStatus', this.lastSummary);
      if (totals.uploaded + totals.downloaded + totals.deleted > 0) {
        log.info(
          `Đồng bộ xong: ↑${totals.uploaded} tải lên, ↓${totals.downloaded} tải xuống, ×${totals.deleted} xóa, !${totals.conflicts} xung đột`
        );
      }
    } catch (err) {
      log.error('Lỗi đồng bộ Google Drive:', err.message);
      this.lastSummary = {
        ...this.lastSummary,
        status: 'error',
        error: err.message,
      };
      this.emit('syncStatus', this.lastSummary);
    } finally {
      this.isSyncing = false;
      if (this.syncQueue.size > 0) {
        const pending = Array.from(this.syncQueue);
        this.syncQueue.clear();
        setImmediate(() => this.syncProjects(pending));
      }
    }

    return this.lastSummary;
  }

  async syncProjects(projectNames) {
    if (!this.drive.auth.isSignedIn()) return;
    if (this.isSyncing) {
      for (const name of projectNames) this.syncQueue.add(name);
      return;
    }

    this.isSyncing = true;
    this.emit('syncStatus', { status: 'syncing', projects: projectNames });
    try {
      const { projectsRootId } = await this.ensureDriveRoots();
      const discovered = new Map(this.watcher.discoverProjects().map((p) => [p.name, p]));
      for (const name of projectNames) {
        const proj = discovered.get(name);
        if (!proj) continue;
        try {
          const res = await this.syncSingleProject(proj.name, proj.localPath, projectsRootId);
          if (res.uploaded + res.downloaded + res.deleted > 0) {
            log.info(`Dự án [${name}]: ↑${res.uploaded} ↓${res.downloaded} ×${res.deleted} !${res.conflicts}`);
          }
        } catch (projErr) {
          log.error(`Lỗi đồng bộ dự án [${name}]:`, projErr.message);
        }
      }
      this.lastSummary.status = 'synced';
      this.lastSummary.lastSyncAt = new Date().toISOString();
      this.lastSummary.error = null;
      this.emit('syncStatus', this.lastSummary);
    } catch (err) {
      log.error('Lỗi đồng bộ dự án:', err.message);
      this.lastSummary.status = 'error';
      this.lastSummary.error = err.message;
      this.emit('syncStatus', this.lastSummary);
    } finally {
      this.isSyncing = false;
    }
  }

  /**
   * True 2-way sync between a local project folder and Google Drive `projects/<projectName>`.
   */
  async syncSingleProject(projectName, localPath, projectsRootId) {
    const driveFolderId = await this.drive.ensureFolder(projectsRootId, projectName);
    const prevState = this.stateStore.getProject(projectName);

    const { files: localList } = listProjectFiles(localPath, {
      extraPatterns: this.config.extraIgnorePatterns || [],
      maxFileSizeMB: this.config.maxFileSizeMB || 10,
    });
    const localFilter = new IgnoreFilter({
      projectRoot: localPath,
      extraPatterns: this.config.extraIgnorePatterns || [],
      maxFileSizeMB: this.config.maxFileSizeMB || 10,
    });

    const localMap = new Map();
    let skipped = 0;
    for (const f of localList) {
      try {
        const md5 = await hashFile(f.fullPath, 'md5');
        localMap.set(f.relPath, { ...f, md5 });
      } catch (err) {
        if (isTransientFsError(err)) {
          skipped++;
          continue;
        }
        throw err;
      }
    }

    const remoteList = await this.drive.listTreeFiles(driveFolderId);
    const remoteMap = new Map();
    for (const rf of remoteList) {
      if (rf.relPath.startsWith('.antigravity-sync/')) continue;
      if (localFilter.shouldIgnore(rf.relPath, false, rf.size)) continue;
      remoteMap.set(rf.relPath, rf);
    }

    const allPaths = Array.from(
      new Set([
        ...localMap.keys(),
        ...remoteMap.keys(),
        ...Object.keys(prevState.files || {}),
      ])
    );

    let uploaded = 0;
    let downloaded = 0;
    let deleted = 0;
    let conflicts = 0;
    let dirtySaves = 0;

    await runWithConcurrency(allPaths, FILE_CONCURRENCY, async (relPath) => {
      const local = localMap.get(relPath) || null;
      const remote = remoteMap.get(relPath) || null;
      const base = prevState.files?.[relPath] || null;
      const fullLocalPath = path.join(localPath, ...relPath.split('/'));

      try {
        if (local && !remote) {
          if (base && base.md5 === local.md5) {
            try {
              fs.unlinkSync(fullLocalPath);
              deleted++;
            } catch {
              // ignore
            }
            this.stateStore.removeFileRecord(projectName, relPath);
          } else {
            const up = await this.drive.uploadLocalFile(driveFolderId, relPath, fullLocalPath, null);
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: up.id,
              md5: up.md5Checksum || local.md5,
              mtimeMs: local.mtimeMs,
              remoteModifiedTime: up.modifiedTime,
            });
            uploaded++;
            dirtySaves++;
          }
        } else if (!local && remote) {
          if (base && base.md5 === remote.md5Checksum) {
            await this.drive.trashFile(remote.id);
            this.stateStore.removeFileRecord(projectName, relPath);
            deleted++;
            dirtySaves++;
          } else {
            await this.drive.downloadFileToPath(remote.id, fullLocalPath);
            const stat = fs.statSync(fullLocalPath);
            const md5 = remote.md5Checksum || (await hashFile(fullLocalPath, 'md5'));
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: remote.id,
              md5,
              mtimeMs: stat.mtimeMs,
              remoteModifiedTime: remote.modifiedTime,
            });
            downloaded++;
            dirtySaves++;
          }
        } else if (local && remote) {
          if (local.md5 === remote.md5Checksum) {
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: remote.id,
              md5: local.md5,
              mtimeMs: local.mtimeMs,
              remoteModifiedTime: remote.modifiedTime,
            });
            return;
          }

          const localChanged = !base || base.md5 !== local.md5;
          const remoteChanged = !base || base.md5 !== remote.md5Checksum;

          if (localChanged && !remoteChanged) {
            const up = await this.drive.uploadLocalFile(driveFolderId, relPath, fullLocalPath, remote.id);
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: up.id,
              md5: up.md5Checksum || local.md5,
              mtimeMs: local.mtimeMs,
              remoteModifiedTime: up.modifiedTime,
            });
            uploaded++;
            dirtySaves++;
          } else if (!localChanged && remoteChanged) {
            await this.drive.downloadFileToPath(remote.id, fullLocalPath);
            const stat = fs.statSync(fullLocalPath);
            const md5 = remote.md5Checksum || (await hashFile(fullLocalPath, 'md5'));
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: remote.id,
              md5,
              mtimeMs: stat.mtimeMs,
              remoteModifiedTime: remote.modifiedTime,
            });
            downloaded++;
            dirtySaves++;
          } else {
            const remoteMs = new Date(remote.modifiedTime).getTime();
            const backupDir = path.join(localPath, '.antigravity-conflict-backup');
            fs.mkdirSync(backupDir, { recursive: true });
            const stamp = new Date().toISOString().replace(/[:.]/g, '-');
            const safeName = relPath.replace(/\//g, '__');
            fs.copyFileSync(fullLocalPath, path.join(backupDir, `${stamp}_${safeName}`));
            conflicts++;

            if (remoteMs >= local.mtimeMs) {
              await this.drive.downloadFileToPath(remote.id, fullLocalPath);
              const stat = fs.statSync(fullLocalPath);
              const md5 = remote.md5Checksum || (await hashFile(fullLocalPath, 'md5'));
              this.stateStore.setFileRecord(projectName, relPath, {
                driveFileId: remote.id,
                md5,
                mtimeMs: stat.mtimeMs,
                remoteModifiedTime: remote.modifiedTime,
              });
              downloaded++;
            } else {
              const up = await this.drive.uploadLocalFile(driveFolderId, relPath, fullLocalPath, remote.id);
              this.stateStore.setFileRecord(projectName, relPath, {
                driveFileId: up.id,
                md5: up.md5Checksum || local.md5,
                mtimeMs: local.mtimeMs,
                remoteModifiedTime: up.modifiedTime,
              });
              uploaded++;
            }
            dirtySaves++;
          }
        } else {
          this.stateStore.removeFileRecord(projectName, relPath);
        }

        if (dirtySaves >= 25) {
          dirtySaves = 0;
          this.stateStore.save();
        }
      } catch (fileErr) {
        if (isTransientFsError(fileErr)) {
          skipped++;
          log.warn(`Bỏ qua tệp đang khóa/thay đổi [${projectName}/${relPath}]: ${fileErr.code || fileErr.message}`);
          return;
        }
        skipped++;
        log.warn(`Lỗi đồng bộ tệp [${projectName}/${relPath}]: ${fileErr.message}`);
      }
    });

    this.stateStore.markSynced(projectName, localPath, driveFolderId);
    return {
      name: projectName,
      localPath,
      driveFolderId,
      fileCount: localMap.size,
      uploaded,
      downloaded,
      deleted,
      conflicts,
      skipped,
      lastSyncAt: new Date().toISOString(),
    };
  }

  startPeriodicSync() {
    this.watcher.on('projectChanged', ({ name }) => {
      this.syncProjects([name]);
    });
    this.watcher.on('projectDiscovered', ({ name }) => {
      this.syncProjects([name]);
    });

    const intervalMs = Math.max(10, this.config.syncIntervalSeconds || 20) * 1000;
    this.timer = setInterval(() => {
      this.syncAll();
    }, intervalMs);

    // Trigger initial sync immediately
    this.syncAll();
  }

  stop() {
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }
}
