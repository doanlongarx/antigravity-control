const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('antigravityWin', {
  getState: () => ipcRenderer.invoke('app:getState'),
  saveConfig: (patch) => ipcRenderer.invoke('config:save', patch),
  pickFolder: () => ipcRenderer.invoke('dialog:pickFolder'),
  signInDrive: () => ipcRenderer.invoke('drive:signIn'),
  signOutDrive: () => ipcRenderer.invoke('drive:signOut'),
  syncNow: () => ipcRenderer.invoke('drive:syncNow'),
  toggleBridge: (enabled) => ipcRenderer.invoke('bridge:toggle', enabled),
  rotateBridgeToken: () => ipcRenderer.invoke('bridge:rotateToken'),
  runQuickCommand: (payload) => ipcRenderer.invoke('bridge:runCommand', payload),
  openPath: (targetPath) => ipcRenderer.invoke('shell:openPath', targetPath),
  openExternal: (url) => ipcRenderer.invoke('shell:openExternal', url),
  checkUpdates: () => ipcRenderer.invoke('updater:check'),
  downloadAndInstallUpdate: () => ipcRenderer.invoke('updater:downloadAndInstall'),
  onStateChanged: (cb) => {
    const handler = (_ev, data) => cb(data);
    ipcRenderer.on('app:stateChanged', handler);
    return () => ipcRenderer.removeListener('app:stateChanged', handler);
  },
  onLogLine: (cb) => {
    const handler = (_ev, line) => cb(line);
    ipcRenderer.on('app:logLine', handler);
    return () => ipcRenderer.removeListener('app:logLine', handler);
  },
  onUpdateProgress: (cb) => {
    const handler = (_ev, state) => cb(state);
    ipcRenderer.on('updater:progress', handler);
    return () => ipcRenderer.removeListener('updater:progress', handler);
  },
  onNavigateTab: (cb) => {
    const handler = (_ev, tab) => cb(tab);
    ipcRenderer.on('app:navigateTab', handler);
    return () => ipcRenderer.removeListener('app:navigateTab', handler);
  },
});
