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
      error: null,
      projects: [],
    };
  }

  async ensureDriveRoots() {
    if (this.rootIds) return this.rootIds;
    const rootName = this.config.driveRootFolderName || 'AntigravityControl';
    const rootId = await this.drive.ensureFolder('root', rootName);
    const projectsRootId = await this.drive.ensureFolder(rootId, 'projects');
    const devicesRootId = await this.drive.ensureFolder(rootId, 'devices');
    const conversationsRootId = await this.drive.ensureFolder(rootId, 'conversations');
    const quotaRootId = await this.drive.ensureFolder(rootId, 'quota');
    const modelsRootId = await this.drive.ensureFolder(rootId, 'models');

    this.rootIds = { rootId, projectsRootId, devicesRootId, conversationsRootId, quotaRootId, modelsRootId };
    return this.rootIds;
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
        appVersion: '1.5.0',
        protocolVersion: 4,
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

    const totals = { uploaded: 0, downloaded: 0, deleted: 0, conflicts: 0 };

    try {
      const { projectsRootId } = await this.ensureDriveRoots();
      const localProjects = this.watcher.discoverProjects();
      const localByName = new Map(localProjects.map((p) => [p.name, p]));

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

      const projectSummaries = [];
      for (const project of localByName.values()) {
        const res = await this.syncSingleProject(project.name, project.localPath, projectsRootId);
        totals.uploaded += res.uploaded;
        totals.downloaded += res.downloaded;
        totals.deleted += res.deleted;
        totals.conflicts += res.conflicts;
        projectSummaries.push(res);
      }

      await this.publishDeviceHeartbeat();
      await this.publishQuotaSnapshot();
      await this.publishModelCatalog();

      this.lastSummary = {
        status: 'synced',
        lastSyncAt: new Date().toISOString(),
        ...totals,
        error: null,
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
        const res = await this.syncSingleProject(proj.name, proj.localPath, projectsRootId);
        if (res.uploaded + res.downloaded + res.deleted > 0) {
          log.info(`Dự án [${name}]: ↑${res.uploaded} ↓${res.downloaded} ×${res.deleted} !${res.conflicts}`);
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
    for (const f of localList) {
      const md5 = await hashFile(f.fullPath, 'md5');
      localMap.set(f.relPath, { ...f, md5 });
    }

    const remoteList = await this.drive.listTreeFiles(driveFolderId);
    const remoteMap = new Map();
    for (const rf of remoteList) {
      if (rf.relPath.startsWith('.antigravity-sync/')) continue;
      if (localFilter.shouldIgnore(rf.relPath, false, rf.size)) continue;
      remoteMap.set(rf.relPath, rf);
    }

    const allPaths = new Set([
      ...localMap.keys(),
      ...remoteMap.keys(),
      ...Object.keys(prevState.files || {}),
    ]);

    let uploaded = 0;
    let downloaded = 0;
    let deleted = 0;
    let conflicts = 0;

    for (const relPath of allPaths) {
      const local = localMap.get(relPath) || null;
      const remote = remoteMap.get(relPath) || null;
      const base = prevState.files?.[relPath] || null;
      const fullLocalPath = path.join(localPath, ...relPath.split('/'));

      if (local && !remote) {
        if (base && base.md5 === local.md5) {
          // Was previously synced and unchanged locally, but deleted remotely -> delete locally
          try {
            fs.unlinkSync(fullLocalPath);
            deleted++;
          } catch {
            // ignore
          }
          this.stateStore.removeFileRecord(projectName, relPath);
        } else {
          // New local file (or edited locally after remote delete) -> upload
          const up = await this.drive.uploadLocalFile(driveFolderId, relPath, fullLocalPath, null);
          this.stateStore.setFileRecord(projectName, relPath, {
            driveFileId: up.id,
            md5: up.md5Checksum || local.md5,
            mtimeMs: local.mtimeMs,
            remoteModifiedTime: up.modifiedTime,
          });
          uploaded++;
        }
      } else if (!local && remote) {
        if (base && base.md5 === remote.md5Checksum) {
          // Was previously synced and unchanged remotely, deleted locally -> trash on Drive
          await this.drive.trashFile(remote.id);
          this.stateStore.removeFileRecord(projectName, relPath);
          deleted++;
        } else {
          // New remote file (created on Android!) -> download to PC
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
        }
      } else if (local && remote) {
        if (local.md5 === remote.md5Checksum) {
          // Already identical — keep state fresh
          this.stateStore.setFileRecord(projectName, relPath, {
            driveFileId: remote.id,
            md5: local.md5,
            mtimeMs: local.mtimeMs,
            remoteModifiedTime: remote.modifiedTime,
          });
          continue;
        }

        const localChanged = !base || base.md5 !== local.md5;
        const remoteChanged = !base || base.md5 !== remote.md5Checksum;

        if (localChanged && !remoteChanged) {
          // Only local changed -> upload
          const up = await this.drive.uploadLocalFile(driveFolderId, relPath, fullLocalPath, remote.id);
          this.stateStore.setFileRecord(projectName, relPath, {
            driveFileId: up.id,
            md5: up.md5Checksum || local.md5,
            mtimeMs: local.mtimeMs,
            remoteModifiedTime: up.modifiedTime,
          });
          uploaded++;
        } else if (!localChanged && remoteChanged) {
          // Only remote changed (edited on Android!) -> download
          await this.drive.downloadFileToPath(remote.id, fullLocalPath);
          const stat = fs.statSync(fullLocalPath);
          this.stateStore.setFileRecord(projectName, relPath, {
            driveFileId: remote.id,
            md5: remote.md5Checksum || (await hashFile(fullLocalPath, 'md5')),
            mtimeMs: stat.mtimeMs,
            remoteModifiedTime: remote.modifiedTime,
          });
          downloaded++;
        } else {
          // Both sides changed offline! Keep a conflict backup and pick newer timestamp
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
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: remote.id,
              md5: remote.md5Checksum || (await hashFile(fullLocalPath, 'md5')),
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
        }
      } else {
        // Neither exists anymore
        this.stateStore.removeFileRecord(projectName, relPath);
      }
    }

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
