import fs from 'node:fs';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { IgnoreFilter } from './ignoreFilter.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('FileWatcher');

/**
 * Watches configured workspace roots on Windows/macOS/Linux:
 * - Discovers existing project subdirectories automatically
 * - Detects newly created project subdirectories automatically
 * - Emits debounced 'projectChanged' events ignoring build/junk paths
 */
export class WorkspaceFileWatcher extends EventEmitter {
  constructor(config) {
    super();
    this.config = config;
    this.watchers = new Map();
    this.timers = new Map();
    this.knownProjects = new Map();
    this.pathLocks = new Map(); // "projectName/relPath" -> expiresAtMs (Sync Lock against feedback loops)
    this.paused = false;
  }

  setPaused(paused) {
    this.paused = Boolean(paused);
  }

  /**
   * Temporarily locks a file path while Drive -> PC download writes to disk
   * so fs.watch never mistakes an incoming Android edit for a new PC edit!
   */
  lockPath(projectName, relPath, ttlMs = 6000) {
    const key = `${projectName}/${String(relPath || '').replace(/\\/g, '/').replace(/^\/+/, '')}`;
    this.pathLocks.set(key, Date.now() + ttlMs);
  }

  isPathLocked(projectName, relPath) {
    const now = Date.now();
    const key = `${projectName}/${String(relPath || '').replace(/\\/g, '/').replace(/^\/+/, '')}`;
    const exp = this.pathLocks.get(key);
    if (!exp) return false;
    if (now > exp) {
      this.pathLocks.delete(key);
      return false;
    }
    return true;
  }

  discoverProjects() {
    const projects = new Map();
    for (const root of this.config.watchRoots || []) {
      if (!root || !fs.existsSync(root)) continue;
      let entries;
      try {
        entries = fs.readdirSync(root, { withFileTypes: true });
      } catch {
        continue;
      }

      for (const entry of entries) {
        if (!entry.isDirectory()) continue;
        if (entry.name.startsWith('.') || entry.name === 'node_modules' || entry.name === 'build') continue;
        const fullPath = path.join(root, entry.name);
        projects.set(entry.name, {
          name: entry.name,
          root,
          localPath: fullPath,
        });
      }
    }
    this.knownProjects = projects;
    return Array.from(projects.values());
  }

  start() {
    this.discoverProjects();

    for (const root of this.config.watchRoots || []) {
      if (!root) continue;
      if (!fs.existsSync(root)) {
        log.warn(`Thư mục theo dõi chưa tồn tại, sẽ tự tạo: ${root}`);
        try {
          fs.mkdirSync(root, { recursive: true });
        } catch (err) {
          log.error(`Không thể tạo thư mục ${root}:`, err.message);
          continue;
        }
      }

      try {
        const watcher = fs.watch(root, { recursive: true }, (eventType, filename) => {
          if (!filename) return;
          const normalized = filename.replace(/\\/g, '/');
          const parts = normalized.split('/');
          const projectName = parts[0];
          if (!projectName || projectName.startsWith('.')) return;

          const projectPath = path.join(root, projectName);
          if (!fs.existsSync(projectPath)) {
            // Possibly deleted file or deleted project
            if (this.knownProjects.has(projectName)) {
              this.scheduleProjectSync(projectName, projectPath, normalized);
            }
            return;
          }

          let stat;
          try {
            stat = fs.statSync(projectPath);
          } catch {
            return;
          }
          if (!stat.isDirectory()) return;

          // Newly created project directory?
          if (!this.knownProjects.has(projectName)) {
            log.info(`Phát hiện dự án mới: ${projectName} (${projectPath})`);
            this.knownProjects.set(projectName, { name: projectName, root, localPath: projectPath });
            this.emit('projectDiscovered', { name: projectName, root, localPath: projectPath });
          }

          if (this.paused) return;
          const relInsideProject = parts.slice(1).join('/');
          if (relInsideProject && this.isPathLocked(projectName, relInsideProject)) {
            return;
          }
          if (relInsideProject) {
            const filter = new IgnoreFilter({
              projectRoot: projectPath,
              extraPatterns: this.config.extraIgnorePatterns || [],
              maxFileSizeMB: this.config.maxFileSizeMB || 10,
            });
            const targetFull = path.join(projectPath, relInsideProject);
            let isDir = false;
            let size = null;
            try {
              const targetStat = fs.statSync(targetFull);
              isDir = targetStat.isDirectory();
              size = isDir ? null : targetStat.size;
            } catch {
              // File might have been deleted
            }
            if (filter.shouldIgnore(relInsideProject, isDir, size)) {
              return;
            }
          }

          this.scheduleProjectSync(projectName, projectPath, relInsideProject);
        });

        watcher.on('error', (err) => {
          log.error(`Lỗi watcher cho ${root}:`, err.message);
        });

        this.watchers.set(root, watcher);
        log.info(`Đang theo dõi thư mục dự án: ${root}`);
      } catch (err) {
        log.error(`Không thể theo dõi ${root}:`, err.message);
      }
    }
  }

  scheduleProjectSync(projectName, localPath, changedPath) {
    const existingTimer = this.timers.get(projectName);
    if (existingTimer) clearTimeout(existingTimer);

    const delay = this.config.debounceMs || 1200;
    const timer = setTimeout(() => {
      this.timers.delete(projectName);
      this.emit('projectChanged', {
        name: projectName,
        localPath,
        changedPath,
      });
    }, delay);

    this.timers.set(projectName, timer);
  }

  stop() {
    for (const timer of this.timers.values()) clearTimeout(timer);
    this.timers.clear();
    for (const watcher of this.watchers.values()) watcher.close();
    this.watchers.clear();
  }
}
