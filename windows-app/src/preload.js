const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('antigravityWin', {
  getState: () => ipcRenderer.invoke('app:getState'),
  saveConfig: (patch) => ipcRenderer.invoke('config:save', patch),
  pickFolder: () => ipcRenderer.invoke('dialog:pickFolder'),
  signInDrive: (loginHint) => ipcRenderer.invoke('drive:signIn', loginHint),
  signInGoogleOidc: (loginHint) => ipcRenderer.invoke('drive:signIn', loginHint),
  cancelGoogleSignIn: () => ipcRenderer.invoke('drive:cancelSignIn'),
  importOAuthJson: () => ipcRenderer.invoke('drive:importCredentialsJson'),
  signOutDrive: () => ipcRenderer.invoke('drive:signOut'),
  syncNow: () => ipcRenderer.invoke('drive:syncNow'),
  toggleBridge: (enabled) => ipcRenderer.invoke('bridge:toggle', enabled),
  rotateBridgeToken: () => ipcRenderer.invoke('bridge:rotateToken'),
  toggleInternetTunnel: (enabled) => ipcRenderer.invoke('internet:toggle', enabled),
  restartInternetTunnel: () => ipcRenderer.invoke('internet:restart'),
  toggleKeepAwake: (enabled) => ipcRenderer.invoke('internet:keepAwake', enabled),
  toggleDirectDesktopInject: (enabled) => ipcRenderer.invoke('desktop:toggleInject', enabled),
  toggleDuoRelay: (enabled) => ipcRenderer.invoke('desktop:toggleDuoRelay', enabled),
  enableWindowsRdp: () => ipcRenderer.invoke('rdp:enable'),
  updateLivePrefs: (patch) => ipcRenderer.invoke('prefs:updateLive', patch),
  runQuickCommand: (payload) => ipcRenderer.invoke('bridge:runCommand', payload),
  openPath: (targetPath) => ipcRenderer.invoke('shell:openPath', targetPath),
  openExternal: (url) => ipcRenderer.invoke('shell:openExternal', url),
  checkUpdates: () => ipcRenderer.invoke('updater:check'),
  downloadAndInstallUpdate: () => ipcRenderer.invoke('updater:downloadAndInstall'),
  // Antigravity Quota controls
  quotaRefreshAll: () => ipcRenderer.invoke('quota:refreshAll'),
  quotaAddAccount: (email) => ipcRenderer.invoke('quota:addAccount', email),
  quotaSwitchAccount: (email) => ipcRenderer.invoke('quota:switchAccount', email),
  quotaRemoveAccount: (id) => ipcRenderer.invoke('quota:removeAccount', id),
  quotaToggleHideAccount: (id, hidden) => ipcRenderer.invoke('quota:toggleHide', { id, hidden }),
  quotaUpdatePrefs: (patch) => ipcRenderer.invoke('quota:updatePrefs', patch),
  refreshModelsCatalog: () => ipcRenderer.invoke('models:refresh'),
  openMainWindow: (tab) => ipcRenderer.invoke('app:openMainWindow', tab),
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
