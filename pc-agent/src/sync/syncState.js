import fs from 'node:fs';
import { SYNC_STATE_PATH } from '../config.js';

export class SyncStateStore {
  constructor(statePath = SYNC_STATE_PATH) {
    this.statePath = statePath;
    this.state = this.load();
  }

  load() {
    if (!fs.existsSync(this.statePath)) {
      return { projects: {}, lastFullSyncAt: null, driveChangesPageToken: null };
    }
    try {
      const parsed = JSON.parse(fs.readFileSync(this.statePath, 'utf8'));
      return { projects: {}, lastFullSyncAt: null, driveChangesPageToken: null, ...parsed };
    } catch {
      return { projects: {}, lastFullSyncAt: null, driveChangesPageToken: null };
    }
  }

  getChangesPageToken() {
    return this.state.driveChangesPageToken || null;
  }

  setChangesPageToken(token) {
    if (!token) return;
    this.state.driveChangesPageToken = String(token);
    this.save();
  }

  save() {
    fs.writeFileSync(this.statePath, JSON.stringify(this.state, null, 2), 'utf8');
  }

  getProject(projectName) {
    if (!this.state.projects[projectName]) {
      this.state.projects[projectName] = {
        driveFolderId: null,
        localPath: null,
        lastSyncAt: null,
        files: {},
      };
    }
    return this.state.projects[projectName];
  }

  setFileRecord(projectName, relPath, record) {
    const proj = this.getProject(projectName);
    proj.files[relPath] = record;
  }

  removeFileRecord(projectName, relPath) {
    const proj = this.getProject(projectName);
    delete proj.files[relPath];
  }

  markSynced(projectName, localPath, driveFolderId) {
    const proj = this.getProject(projectName);
    proj.localPath = localPath;
    proj.driveFolderId = driveFolderId;
    proj.lastSyncAt = new Date().toISOString();
    this.state.lastFullSyncAt = proj.lastSyncAt;
    this.save();
  }
}
