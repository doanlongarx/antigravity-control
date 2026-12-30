import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { EventEmitter } from 'node:events';
import { listProjectFiles, IgnoreFilter } from './ignoreFilter.js';
import { SyncStateStore } from './syncState.js';
import { getGitInfo } from '../bridge/gitService.js';
import { hashFile } from '../utils/hash.js';
import { detectNetworkAddresses } from '../utils/network.js';
import { inspectWindowsRdpQuick } from '../bridge/internetTunnel.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('SyncEngine');
const FOLDER_MIME = 'application/vnd.google-apps.folder';
const FILE_CONCURRENCY = 6;
const CHANGES_POLL_MS = 7000;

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
  constructor({ config, driveClient, watcher, quotaStore = null, modelCatalog = null, agyRunner = null, nativeWatcher = null, internetTunnel = null, desktopInjector = null, duoRelay = null }) {
    super();
    this.config = config;
    this.drive = driveClient;
    this.watcher = watcher;
    this.quotaStore = quotaStore;
    this.modelCatalog = modelCatalog;
    this.agyRunner = agyRunner;
    this.nativeWatcher = nativeWatcher;
    this.internetTunnel = internetTunnel;
    this.desktopInjector = desktopInjector;
    this.duoRelay = duoRelay;
    this.androidConversations = [];
    this.liveSyncTimer = null;
    this.pendingLiveSessionIds = new Set();
    this.lastLivePushMs = 0;
    this.stateStore = new SyncStateStore();
    this.rootIds = null;
    this.rootIdsPromise = null;
    this.isSyncing = false;
    this.isPollingChanges = false;
    this.isProcessingCommands = false;
    this.syncQueue = new Set();
    this.recentSelfFileIds = new Map(); // fileId -> expiresAtMs (ignore own uploads in Changes API)
    this.timer = null;
    this.changesTimer = null;
    this.watcherBound = false;
    this.lastSummary = {
      status: 'idle',
      lastSyncAt: null,
      uploaded: 0,
      downloaded: 0,
      deleted: 0,
      conflicts: 0,
      skipped: 0,
      changesApiActive: false,
      error: null,
      projects: [],
    };
  }

  markSelfUpload(fileId) {
    if (!fileId) return;
    this.recentSelfFileIds.set(fileId, Date.now() + 25_000);
    if (this.recentSelfFileIds.size > 400) {
      const now = Date.now();
      for (const [id, exp] of this.recentSelfFileIds) {
        if (exp < now) this.recentSelfFileIds.delete(id);
      }
    }
  }

  isRecentSelfUpload(fileId) {
    const exp = this.recentSelfFileIds.get(fileId);
    if (!exp) return false;
    if (Date.now() > exp) {
      this.recentSelfFileIds.delete(fileId);
      return false;
    }
    return true;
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
      const liveSessionsRootId = await this.drive.ensureFolder(rootId, 'live_sessions');
      const quotaRootId = await this.drive.ensureFolder(rootId, 'quota');
      const modelsRootId = await this.drive.ensureFolder(rootId, 'models');
      const commandsRootId = await this.drive.ensureFolder(rootId, 'commands');

      this.rootIds = {
        rootId,
        projectsRootId,
        devicesRootId,
        conversationsRootId,
        liveSessionsRootId,
        quotaRootId,
        modelsRootId,
        commandsRootId,
      };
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
      const up = await this.drive.upsertJsonFile(modelsRootId, 'catalog.json', this.modelCatalog.getCatalog());
      this.markSelfUpload(up?.id);
    } catch (err) {
      log.warn('Không thể đẩy danh mục mô hình lên Google Drive:', err.message);
    }
  }

  async publishQuotaSnapshot() {
    if (!this.quotaStore || !this.drive.auth.isSignedIn()) return;
    try {
      const { quotaRootId } = await this.ensureDriveRoots();
      const up = await this.drive.upsertJsonFile(quotaRootId, 'accounts.json', this.quotaStore.getSnapshot());
      this.markSelfUpload(up?.id);
    } catch (err) {
      log.warn('Không thể đẩy dữ liệu Antigravity Quota lên Google Drive:', err.message);
    }
  }

  /**
   * Throttled real-time publisher for official Antigravity PC sessions -> Google Drive `live_sessions/`
   * so Android 4G clients can watch live steps, `Ran ... >` activities, and live Focus even off Wi-Fi!
   */
  scheduleLiveSessionPublish(session) {
    if (!this.nativeWatcher || !this.drive.auth.isSignedIn()) return;
    if (session?.id) this.pendingLiveSessionIds.add(session.id);

    const immediate = session?.status !== 'RUNNING';
    const elapsed = Date.now() - this.lastLivePushMs;
    const delayMs = immediate ? 350 : Math.max(400, 3800 - elapsed);

    if (this.liveSyncTimer) {
      if (!immediate) return;
      clearTimeout(this.liveSyncTimer);
    }
    this.liveSyncTimer = setTimeout(() => {
      this.liveSyncTimer = null;
      this.publishNativeLiveSessions();
    }, delayMs);
  }

  async publishNativeLiveSessions() {
    if (!this.nativeWatcher || !this.drive.auth.isSignedIn()) return;
    try {
      const { liveSessionsRootId } = await this.ensureDriveRoots();
      const allSessions = this.nativeWatcher.listSessions();
      if (!allSessions.length) return;

      this.lastLivePushMs = Date.now();
      const dirtyIds = new Set(this.pendingLiveSessionIds);
      this.pendingLiveSessionIds.clear();

      const toUpload = dirtyIds.size > 0
        ? allSessions.filter((s) => dirtyIds.has(s.id))
        : allSessions.slice(0, 6);

      for (const s of toUpload) {
        const up = await this.drive.upsertJsonFile(liveSessionsRootId, `${s.id}.json`, s);
        this.markSelfUpload(up?.id);
      }

      const indexPayload = {
        version: 1,
        updatedAtIso: new Date().toISOString(),
        deviceId: this.config.deviceId,
        deviceName: this.config.deviceName,
        sessions: allSessions.map((s) => ({
          id: s.id,
          nativeConversationId: s.nativeConversationId,
          title: s.title,
          projectName: s.projectName,
          deviceId: s.deviceId,
          deviceLabel: s.deviceLabel,
          model: s.model,
          effort: s.effort,
          status: s.status,
          pinned: Boolean(s.pinned),
          sidebarOrder: Number.isFinite(Number(s.sidebarOrder)) ? Number(s.sidebarOrder) : 9999,
          ageLabel: s.ageLabel || null,
          isSidebarActive: Boolean(s.isSidebarActive),
          updatedAtMs: s.updatedAtMs,
          runStartedAtMs: s.runStartedAtMs,
          liveFocus: s.liveFocus,
          stepCount: s.steps?.length || 0,
          messageCount: s.messages?.length || 0,
        })),
      };
      const idxUp = await this.drive.upsertJsonFile(liveSessionsRootId, 'index.json', indexPayload);
      this.markSelfUpload(idxUp?.id);
    } catch (err) {
      log.warn('Không thể đẩy Live Mirror Antigravity lên Google Drive:', err.message);
    }
  }

  async publishLivePrefs(prefsObj = null) {
    if (!this.drive.auth.isSignedIn()) return;
    try {
      const { liveSessionsRootId } = await this.ensureDriveRoots();
      const payload = prefsObj || this.config.livePrefs;
      if (!payload) return;
      const up = await this.drive.upsertJsonFile(liveSessionsRootId, 'prefs.json', payload);
      this.markSelfUpload(up?.id);
    } catch (err) {
      log.warn('Không thể đẩy live prefs lên Google Drive:', err.message);
    }
  }

  async pullLivePrefs() {
    if (!this.drive.auth.isSignedIn() || typeof this.drive.downloadJsonFile !== 'function') return null;
    try {
      const { liveSessionsRootId } = await this.ensureDriveRoots();
      const node = await this.drive.findChild(liveSessionsRootId, 'prefs.json');
      if (!node) return null;
      const remote = await this.drive.downloadJsonFile(node.id);
      if (remote && Number(remote.updatedAtMs || 0) > Number(this.config.livePrefs?.updatedAtMs || 0)) {
        this.config.livePrefs = { ...(this.config.livePrefs || {}), ...remote };
        this.emit('livePrefsUpdated', this.config.livePrefs);
        return this.config.livePrefs;
      }
      return null;
    } catch {
      return null;
    }
  }

  /**
   * Reverse 2-way sync: pulls Android-originated conversations from `AntigravityControl/conversations/`
   * so Windows `Antigravity Control Support` displays mobile sessions live alongside PC sessions!
   */
  async pullAndroidConversations() {
    if (!this.drive.auth.isSignedIn() || typeof this.drive.downloadJsonFile !== 'function') return [];
    try {
      const { conversationsRootId } = await this.ensureDriveRoots();
      const items = await this.drive.listChildren(conversationsRootId);
      const jsonFiles = items
        .filter((f) => f.mimeType !== FOLDER_MIME && f.name.endsWith('.json'))
        .sort((a, b) => new Date(b.modifiedTime || 0) - new Date(a.modifiedTime || 0))
        .slice(0, 12);

      const loaded = [];
      for (const f of jsonFiles) {
        try {
          const data = await this.drive.downloadJsonFile(f.id);
          if (data && data.id) loaded.push(data);
        } catch {
          // ignore unreadable JSON
        }
      }
      loaded.sort((a, b) => (b.updatedAtMs || 0) - (a.updatedAtMs || 0));
      this.androidConversations = loaded;
      this.emit('androidConversationsUpdated', loaded);
      return loaded;
    } catch (err) {
      log.warn('Không thể kéo lịch sử hội thoại từ Android:', err.message);
      return this.androidConversations;
    }
  }

  async publishRegistry(projectsList = null) {
    if (!this.drive.auth.isSignedIn()) return;
    try {
      const { rootId, projectsRootId } = await this.ensureDriveRoots();
      const discovered = projectsList || this.watcher.discoverProjects();
      const entries = [];

      await runWithConcurrency(discovered, 5, async (p) => {
        try {
          const st = this.stateStore.getProject(p.name);
          const driveFolderId = st.driveFolderId || (await this.drive.ensureFolder(projectsRootId, p.name));
          const git = await getGitInfo(p.localPath).catch(() => ({
            isGitRepo: false,
            branch: null,
            githubRepo: null,
            dirtyCount: 0,
          }));
          const fileCount = Object.keys(st.files || {}).length ||
            listProjectFiles(p.localPath, {
              extraPatterns: this.config.extraIgnorePatterns || [],
              maxFileSizeMB: this.config.maxFileSizeMB || 10,
            }).files.length;

          entries.push({
            name: p.name,
            driveFolderId,
            fileCount,
            gitBranch: git.branch || null,
            githubRepo: git.githubRepo || null,
            dirtyCount: git.dirtyCount || 0,
            lastSyncAt: st.lastSyncAt || new Date().toISOString(),
            modifiedBy: 'windows',
          });
        } catch {
          // skip unreadable project
        }
      });

      entries.sort((a, b) => a.name.localeCompare(b.name));
      const registry = {
        version: 2,
        updatedAtIso: new Date().toISOString(),
        deviceId: this.config.deviceId,
        deviceName: this.config.deviceName,
        projects: entries,
      };
      const up = await this.drive.upsertJsonFile(rootId, 'registry.json', registry);
      this.markSelfUpload(up?.id);
    } catch (err) {
      log.warn('Không thể cập nhật registry.json lên Google Drive:', err.message);
    }
  }

  async publishDeviceHeartbeat() {
    try {
      const { devicesRootId } = await this.ensureDriveRoots();
      const net = detectNetworkAddresses();
      const agyVersion = await this.agyRunner?.getVersion?.().catch(() => null);
      const rdp = await inspectWindowsRdpQuick().catch(() => ({ enabled: false, port: 3389, username: '' }));
      const tunnelUrl = this.internetTunnel?.tunnelUrl || '';
      const payload = {
        deviceId: this.config.deviceId,
        deviceName: this.config.deviceName,
        appVersion: '1.23.1',
        protocolVersion: 19,
        platform: process.platform,
        hostname: os.hostname(),
        bridgeEnabled: Boolean(this.config.bridge?.enabled),
        bridgePort: this.config.bridge?.port || 4810,
        bridgeToken: this.config.bridge?.token || '',
        agyVersion: agyVersion || null,
        lanIp: net.primaryLan,
        tailscaleIp: net.tailscale,
        allLanIps: net.allLan,
        tunnelUrl: tunnelUrl || null,
        internetReady: Boolean(tunnelUrl || this.duoRelay?.isReady?.()),
        duoRelayReady: Boolean(this.duoRelay?.isReady?.()),
        nativeWindowOpen: Boolean(this.desktopInjector?.getStatusSync?.().nativeWindowOpen),
        keepAwake: Boolean(this.config.internetRemote?.keepAwake !== false),
        rdpEnabled: Boolean(rdp.enabled),
        rdpPort: rdp.port || 3389,
        rdpUser: rdp.username || '',
        projects: this.watcher.discoverProjects().map((p) => p.name),
        online: true,
        lastSeen: new Date().toISOString(),
      };
      const up = await this.drive.upsertJsonFile(devicesRootId, `${this.config.deviceId}.json`, payload);
      this.markSelfUpload(up?.id);
    } catch (err) {
      log.warn('Không thể cập nhật heartbeat thiết bị lên Drive:', err.message);
    }
  }

  /**
   * Executes pending remote Cloud Commands queued by Android in `AntigravityControl/commands/cmd-*.json`
   * when the phone is on 4G (no LAN / Tailscale) and the PC is turned on!
   */
  async processPendingCloudCommands() {
    if (!this.agyRunner || !this.drive.auth.isSignedIn() || this.isProcessingCommands) return 0;
    if (typeof this.drive.downloadJsonFile !== 'function') return 0;

    this.isProcessingCommands = true;
    let processed = 0;
    try {
      const { commandsRootId } = await this.ensureDriveRoots();
      const items = await this.drive.listChildren(commandsRootId);
      const pendingFiles = items.filter((f) => /^cmd-[^/]+\.json$/i.test(f.name) && f.mimeType !== FOLDER_MIME);

      for (const file of pendingFiles) {
        try {
          const cmd = await this.drive.downloadJsonFile(file.id);
          if (!cmd || cmd.status !== 'pending') continue;
          if (cmd.targetDeviceId && cmd.targetDeviceId !== 'any' && cmd.targetDeviceId !== this.config.deviceId) {
            continue;
          }

          const cmdId = String(cmd.id || file.name.replace(/^cmd-|\.json$/g, ''));
          const resultFileName = `res-${cmdId}.json`;
          log.info(`Nhận Cloud Command từ Android [${cmdId}]: ${cmd.type || 'shell'} (${cmd.project || 'Root'})`);

          // Mark running immediately
          const runningMark = await this.drive.upsertJsonFile(commandsRootId, file.name, {
            ...cmd,
            status: 'running',
            pickedBy: this.config.deviceName,
            startedAtIso: new Date().toISOString(),
          });
          this.markSelfUpload(runningMark?.id);

          const projects = this.watcher.discoverProjects();
          const proj = cmd.project ? projects.find((p) => p.name === cmd.project) : null;
          const cwd = proj?.localPath || this.config.watchRoots?.[0] || process.cwd();

          // Prefer injecting directly into Antigravity zin when PC IDE window is open!
          let execResult = null;
          if (cmd.type === 'agy_run' && !cmd.forceCli && this.desktopInjector?.isDirectInjectEnabled?.()) {
            const injectRes = await this.desktopInjector.sendPromptToNative({
              prompt: String(cmd.prompt || cmd.command || ''),
              conversationTitle: cmd.title || cmd.project || '',
              model: cmd.model || '',
              autoSubmit: this.config.desktopControl?.autoSubmitPrompt !== false,
            });
            if (injectRes.ok) {
              execResult = {
                exitCode: 0,
                output: `✓ Đã nhập trực tiếp câu lệnh vào **Antigravity zin trên PC** (${injectRes.windowTitle || injectRes.method}). Tiến trình chạy & báo cáo hoàn thành sẽ đồng bộ thời gian thực ngay tại Live Mirror!`,
              };
            }
          }

          if (!execResult) execResult = await new Promise((resolve) => {
            let output = '';
            let finalResponse = '';
            const append = (ev) => {
              if (ev?.kind === 'agy_json' && ev?.data) {
                const d = ev.data;
                if (d.event === 'result' && d.result?.response) {
                  finalResponse = String(d.result.response).trim();
                } else if (d.event === 'step_update' && d.step_update?.text_delta) {
                  output += String(d.step_update.text_delta);
                } else if (d.event === 'result' && d.result?.error && !finalResponse) {
                  output += `\n⚠️ ${d.result.error}`;
                }
              } else if (ev?.text) {
                output += ev.text;
              } else if (ev?.data?.text) {
                output += ev.data.text;
              }
            };
            if (cmd.type === 'agy_run') {
              this.agyRunner.startAgyRun({
                prompt: String(cmd.prompt || cmd.command || ''),
                cwd,
                model: cmd.model || null,
                effort: cmd.effort || null,
                mode: cmd.mode || 'auto',
                onEvent: append,
                onClose: ({ exitCode }) => resolve({ exitCode: exitCode ?? 0, output: finalResponse || output.trim() }),
              });
            } else {
              this.agyRunner.startShellCommand({
                command: String(cmd.command || cmd.prompt || ''),
                cwd,
                onEvent: append,
                onClose: ({ exitCode }) => resolve({ exitCode: exitCode ?? 0, output }),
              });
            }
          });

          const resUp = await this.drive.upsertJsonFile(commandsRootId, resultFileName, {
            id: cmdId,
            status: 'completed',
            project: cmd.project || null,
            deviceName: this.config.deviceName,
            exitCode: execResult.exitCode,
            output: execResult.output.slice(-32000),
            finishedAtIso: new Date().toISOString(),
          });
          this.markSelfUpload(resUp?.id);

          const doneMark = await this.drive.upsertJsonFile(commandsRootId, file.name, {
            ...cmd,
            status: 'completed',
            pickedBy: this.config.deviceName,
            exitCode: execResult.exitCode,
            finishedAtIso: new Date().toISOString(),
          });
          this.markSelfUpload(doneMark?.id);

          // Sync any code changes made by agy/build back to Drive immediately!
          if (proj) {
            this.syncQueue.add(proj.name);
          }
          processed++;
        } catch (err) {
          log.warn(`Lỗi thực thi Cloud Command ${file.name}:`, err.message);
        }
      }
    } catch (err) {
      log.warn('Lỗi kiểm tra Cloud Commands:', err.message);
    } finally {
      this.isProcessingCommands = false;
    }
    return processed;
  }

  /**
   * Ultra-lightweight Google Drive Changes API poller (1 request every 7 seconds).
   * Detects Android edits & incoming Cloud Commands near real-time without hammering Drive tree listings!
   */
  async pollDriveChanges() {
    if (!this.drive.auth.isSignedIn() || this.isSyncing || this.isPollingChanges) return;
    if (typeof this.drive.getChangesStartPageToken !== 'function') return;

    this.isPollingChanges = true;
    try {
      let pageToken = this.stateStore.getChangesPageToken();
      if (!pageToken) {
        pageToken = await this.drive.getChangesStartPageToken();
        if (pageToken) {
          this.stateStore.setChangesPageToken(pageToken);
          this.lastSummary.changesApiActive = true;
        }
        return;
      }

      const { changes, newStartPageToken } = await this.drive.listChanges(pageToken);
      if (newStartPageToken && newStartPageToken !== pageToken) {
        this.stateStore.setChangesPageToken(newStartPageToken);
      }
      this.lastSummary.changesApiActive = true;

      if (!changes.length) return;

      const { projectsRootId, commandsRootId, conversationsRootId, liveSessionsRootId } = await this.ensureDriveRoots();
      const externalChanges = changes.filter((ch) => !this.isRecentSelfUpload(ch.fileId));
      if (!externalChanges.length) return;

      // Check if any Cloud Command arrived from Android
      const hasCommandChange = externalChanges.some((ch) => {
        const parents = ch.file?.parents || [];
        const name = ch.file?.name || '';
        return parents.includes(commandsRootId) || /^cmd-[^/]+\.json$/i.test(name);
      });
      if (hasCommandChange) {
        await this.processPendingCloudCommands();
      }

      // Map changed file IDs/parents back to affected project(s) for surgical sync!
      const folderIdToProject = new Map();
      const fileIdToProject = new Map();
      for (const [projName, projData] of Object.entries(this.stateStore.state.projects || {})) {
        if (projData.driveFolderId) folderIdToProject.set(projData.driveFolderId, projName);
        for (const rec of Object.values(projData.files || {})) {
          if (rec?.driveFileId) fileIdToProject.set(rec.driveFileId, projName);
        }
      }

      const affectedProjects = new Set();
      let needFullDiscover = false;
      let androidConversationsChanged = false;
      let livePrefsChanged = false;

      for (const ch of externalChanges) {
        const f = ch.file;
        const name = f?.name || '';
        const parents = f?.parents || [];
        if (parents.includes(liveSessionsRootId)) {
          if (name === 'prefs.json') livePrefsChanged = true;
          continue;
        }
        if (parents.includes(conversationsRootId)) {
          androidConversationsChanged = true;
          continue;
        }
        if (name === 'registry.json' || name === 'accounts.json' || name === 'catalog.json' || /^cmd-|^res-/.test(name)) {
          continue;
        }
        if (fileIdToProject.has(ch.fileId)) {
          affectedProjects.add(fileIdToProject.get(ch.fileId));
          continue;
        }
        if (parents.includes(projectsRootId)) {
          needFullDiscover = true;
          continue;
        }
        let matched = false;
        for (const p of parents) {
          if (folderIdToProject.has(p)) {
            affectedProjects.add(folderIdToProject.get(p));
            matched = true;
          }
        }
        if (!matched && f && !f.trashed && f.mimeType !== FOLDER_MIME) {
          // Changed file in a nested subfolder of a project -> reconcile cleanly
          needFullDiscover = true;
        }
      }

      if (livePrefsChanged) {
        await this.pullLivePrefs();
      }
      if (androidConversationsChanged) {
        await this.pullAndroidConversations();
      }

      if (needFullDiscover) {
        log.info(`Drive Changes API phát hiện thay đổi mới từ Android (${externalChanges.length} mục) — đang đồng bộ kéo về PC…`);
        await this.syncAll({ pullFirst: true });
      } else if (affectedProjects.size > 0) {
        const names = Array.from(affectedProjects);
        log.info(`Drive Changes API phát hiện sửa đổi từ Android tại: ${names.join(', ')}`);
        await this.syncProjects(names, { pullFirst: true });
      }
    } catch (err) {
      log.warn('Drive Changes API poll lỗi (sẽ thử lại):', err.message);
    } finally {
      this.isPollingChanges = false;
    }
  }

  async syncAll({ pullFirst = false } = {}) {
    if (!this.drive.auth.isSignedIn()) {
      this.lastSummary.status = 'unauthenticated';
      this.lastSummary.error = 'Chưa đăng nhập Google Drive';
      return this.lastSummary;
    }

    if (this.isSyncing) {
      return this.lastSummary;
    }

    this.isSyncing = true;
    if (pullFirst) this.watcher?.setPaused?.(true);
    this.emit('syncStatus', { status: 'syncing' });

    const totals = { uploaded: 0, downloaded: 0, deleted: 0, conflicts: 0, skipped: 0 };
    const projectErrors = [];

    try {
      const { projectsRootId } = await this.ensureDriveRoots();
      const localProjects = this.watcher.discoverProjects();
      const localByName = new Map(localProjects.map((p) => [p.name, p]));

      // Publish PC heartbeat, quota, model catalog & live Antigravity PC sessions upfront
      await Promise.allSettled([
        this.publishDeviceHeartbeat(),
        this.publishQuotaSnapshot(),
        this.publishModelCatalog(),
        this.publishNativeLiveSessions(),
        this.pullAndroidConversations(),
        this.pullLivePrefs(),
      ]);

      // Check remote projects created on Android while PC was off!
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

      // Phase 1: Register ALL project folders + publish registry.json (< 2s)
      const orderedProjects = Array.from(localByName.values()).sort((a, b) => a.name.localeCompare(b.name));
      await runWithConcurrency(orderedProjects, 5, async (project) => {
        try {
          const fid = await this.drive.ensureFolder(projectsRootId, project.name);
          const st = this.stateStore.getProject(project.name);
          if (!st.driveFolderId) st.driveFolderId = fid;
        } catch (err) {
          log.warn(`Không thể tạo thư mục Drive cho [${project.name}]:`, err.message);
        }
      });
      await this.publishRegistry(orderedProjects);

      // Phase 2: Sync files per project with full fault isolation & Sync Lock
      const projectSummaries = [];
      for (const project of orderedProjects) {
        try {
          const res = await this.syncSingleProject(project.name, project.localPath, projectsRootId, { pullFirst });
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

      await this.publishRegistry(orderedProjects);
      await this.publishDeviceHeartbeat();
      await this.processPendingCloudCommands();

      // Seed Drive Changes API page token if not yet initialized
      if (!this.stateStore.getChangesPageToken() && typeof this.drive.getChangesStartPageToken === 'function') {
        try {
          const tok = await this.drive.getChangesStartPageToken();
          if (tok) {
            this.stateStore.setChangesPageToken(tok);
            this.lastSummary.changesApiActive = true;
          }
        } catch {
          // non-fatal
        }
      }

      this.lastSummary = {
        status: projectErrors.length > 0 && projectSummaries.length === 0 ? 'error' : 'synced',
        lastSyncAt: new Date().toISOString(),
        ...totals,
        changesApiActive: Boolean(this.stateStore.getChangesPageToken()),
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
      if (pullFirst) this.watcher?.setPaused?.(false);
      this.isSyncing = false;
      if (this.syncQueue.size > 0) {
        const pending = Array.from(this.syncQueue);
        this.syncQueue.clear();
        setImmediate(() => this.syncProjects(pending));
      }
    }

    return this.lastSummary;
  }

  async syncProjects(projectNames, { pullFirst = false } = {}) {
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
          const res = await this.syncSingleProject(proj.name, proj.localPath, projectsRootId, { pullFirst });
          if (res.uploaded + res.downloaded + res.deleted > 0) {
            log.info(`Dự án [${name}]: ↑${res.uploaded} ↓${res.downloaded} ×${res.deleted} !${res.conflicts}`);
          }
        } catch (projErr) {
          log.error(`Lỗi đồng bộ dự án [${name}]:`, projErr.message);
        }
      }
      await this.publishRegistry();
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
   * Uses Watcher Sync Lock on every Drive -> PC write and respects Startup Pull-First reconciliation.
   */
  async syncSingleProject(projectName, localPath, projectsRootId, { pullFirst = false } = {}) {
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
            this.watcher?.lockPath?.(projectName, relPath, 6000);
            try {
              fs.unlinkSync(fullLocalPath);
              deleted++;
            } catch {
              // ignore
            }
            this.stateStore.removeFileRecord(projectName, relPath);
          } else {
            const up = await this.drive.uploadLocalFile(driveFolderId, relPath, fullLocalPath, null);
            this.markSelfUpload(up?.id);
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: up.id,
              md5: up.md5Checksum || local.md5,
              mtimeMs: local.mtimeMs,
              remoteModifiedTime: up.modifiedTime,
              modifiedBy: 'windows',
            });
            uploaded++;
            dirtySaves++;
          }
        } else if (!local && remote) {
          if (base && base.md5 === remote.md5Checksum) {
            await this.drive.trashFile(remote.id);
            this.markSelfUpload(remote.id);
            this.stateStore.removeFileRecord(projectName, relPath);
            deleted++;
            dirtySaves++;
          } else {
            this.watcher?.lockPath?.(projectName, relPath, 6000);
            await this.drive.downloadFileToPath(remote.id, fullLocalPath);
            const stat = fs.statSync(fullLocalPath);
            const md5 = remote.md5Checksum || (await hashFile(fullLocalPath, 'md5'));
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: remote.id,
              md5,
              mtimeMs: stat.mtimeMs,
              remoteModifiedTime: remote.modifiedTime,
              modifiedBy: 'android',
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
              modifiedBy: base?.modifiedBy || 'windows',
            });
            return;
          }

          const localChanged = !base || base.md5 !== local.md5;
          const remoteChanged = !base || base.md5 !== remote.md5Checksum;

          if (localChanged && !remoteChanged) {
            const up = await this.drive.uploadLocalFile(driveFolderId, relPath, fullLocalPath, remote.id);
            this.markSelfUpload(up?.id || remote.id);
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: up.id,
              md5: up.md5Checksum || local.md5,
              mtimeMs: local.mtimeMs,
              remoteModifiedTime: up.modifiedTime,
              modifiedBy: 'windows',
            });
            uploaded++;
            dirtySaves++;
          } else if (!localChanged && remoteChanged) {
            this.watcher?.lockPath?.(projectName, relPath, 6000);
            await this.drive.downloadFileToPath(remote.id, fullLocalPath);
            const stat = fs.statSync(fullLocalPath);
            const md5 = remote.md5Checksum || (await hashFile(fullLocalPath, 'md5'));
            this.stateStore.setFileRecord(projectName, relPath, {
              driveFileId: remote.id,
              md5,
              mtimeMs: stat.mtimeMs,
              remoteModifiedTime: remote.modifiedTime,
              modifiedBy: 'android',
            });
            downloaded++;
            dirtySaves++;
          } else {
            // Both sides changed offline! Keep conflict backup; on Startup Pull-First prefer remote if newer or equal
            const remoteMs = new Date(remote.modifiedTime).getTime();
            const backupDir = path.join(localPath, '.antigravity-conflict-backup');
            fs.mkdirSync(backupDir, { recursive: true });
            const stamp = new Date().toISOString().replace(/[:.]/g, '-');
            const safeName = relPath.replace(/\//g, '__');
            fs.copyFileSync(fullLocalPath, path.join(backupDir, `${stamp}_${safeName}`));
            conflicts++;

            if (pullFirst || remoteMs >= local.mtimeMs) {
              this.watcher?.lockPath?.(projectName, relPath, 6000);
              await this.drive.downloadFileToPath(remote.id, fullLocalPath);
              const stat = fs.statSync(fullLocalPath);
              const md5 = remote.md5Checksum || (await hashFile(fullLocalPath, 'md5'));
              this.stateStore.setFileRecord(projectName, relPath, {
                driveFileId: remote.id,
                md5,
                mtimeMs: stat.mtimeMs,
                remoteModifiedTime: remote.modifiedTime,
                modifiedBy: 'android',
              });
              downloaded++;
            } else {
              const up = await this.drive.uploadLocalFile(driveFolderId, relPath, fullLocalPath, remote.id);
              this.markSelfUpload(up?.id || remote.id);
              this.stateStore.setFileRecord(projectName, relPath, {
                driveFileId: up.id,
                md5: up.md5Checksum || local.md5,
                mtimeMs: local.mtimeMs,
                remoteModifiedTime: up.modifiedTime,
                modifiedBy: 'windows',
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
    if (!this.watcherBound) {
      this.watcherBound = true;
      this.watcher.on('projectChanged', ({ name }) => {
        this.syncProjects([name]);
      });
      this.watcher.on('projectDiscovered', ({ name }) => {
        this.syncProjects([name]);
      });
    }

    // 1. Lightweight Drive Changes API poller every 7 seconds (real-time Android -> PC & Cloud Commands!)
    if (this.changesTimer) clearInterval(this.changesTimer);
    this.changesTimer = setInterval(() => {
      this.pollDriveChanges();
    }, CHANGES_POLL_MS);

    // 2. Safety full reconciliation heartbeat every 5 minutes (or configured * 6)
    if (this.timer) clearInterval(this.timer);
    const fullIntervalMs = Math.max(120, (this.config.syncIntervalSeconds || 20) * 6) * 1000;
    this.timer = setInterval(() => {
      this.syncAll();
    }, fullIntervalMs);

    // 3. Startup Pull-First Reconciliation (pulls offline Android edits before enabling watcher uploads!)
    this.syncAll({ pullFirst: true });
  }

  stop() {
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = null;
    }
    if (this.changesTimer) {
      clearInterval(this.changesTimer);
      this.changesTimer = null;
    }
    if (this.liveSyncTimer) {
      clearTimeout(this.liveSyncTimer);
      this.liveSyncTimer = null;
    }
  }
}
