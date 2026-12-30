import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';

export const APP_DATA_DIR = path.join(os.homedir(), '.antigravity-control');
export const CONFIG_PATH = path.join(APP_DATA_DIR, 'config.json');
export const TOKENS_PATH = path.join(APP_DATA_DIR, 'tokens.json');
export const SYNC_STATE_PATH = path.join(APP_DATA_DIR, 'sync-state.json');
export const LOGS_DIR = path.join(APP_DATA_DIR, 'logs');

function ensureDirs() {
  fs.mkdirSync(APP_DATA_DIR, { recursive: true });
  fs.mkdirSync(LOGS_DIR, { recursive: true });
}

function detectAgyBinary() {
  const candidates = [
    path.join(os.homedir(), '.gemini', 'bin', process.platform === 'win32' ? 'agy.exe' : 'agy'),
    process.platform === 'win32' ? 'agy.exe' : 'agy',
  ];
  for (const candidate of candidates) {
    if (path.isAbsolute(candidate) && fs.existsSync(candidate)) {
      return candidate;
    }
  }
  return 'agy';
}

function defaultConfig() {
  const defaultRoot = fs.existsSync('D:\\Antigravity all APP')
    ? 'D:\\Antigravity all APP'
    : path.join(os.homedir(), 'AntigravityProjects');

  return {
    deviceId: crypto.randomUUID(),
    deviceName: os.hostname() || 'Windows-PC',
    watchRoots: [defaultRoot],
    driveRootFolderName: 'AntigravityControl',
    syncIntervalSeconds: 20,
    debounceMs: 1200,
    maxFileSizeMB: 10,
    extraIgnorePatterns: ['*.log', '*.tmp', '*.swp'],
    googleOAuth: {
      clientId: process.env.ANTIGRAVITY_GOOGLE_CLIENT_ID || '',
      clientSecret: process.env.ANTIGRAVITY_GOOGLE_CLIENT_SECRET || '',
    },
    bridge: {
      enabled: true,
      host: '0.0.0.0',
      port: Number(process.env.ANTIGRAVITY_BRIDGE_PORT || 4810),
      token: crypto.randomBytes(24).toString('hex'),
      agyPath: detectAgyBinary(),
    },
    internetRemote: {
      enabled: true,
      keepAwake: true,
    },
    desktopControl: {
      directDesktopInject: true,
      autoSubmitPrompt: true,
      duoRelayEnabled: true,
    },
    autoStartConfigured: false,
    livePrefs: {
      defaultModel: 'gemini-4-neon',
      defaultEffort: 'xhigh',
      permissionPreset: 'TURBO',
      selectedProject: null,
      activeConversationId: null,
      activeConversationTitle: null,
      updatedAtMs: 0,
      updatedBy: 'windows',
    },
    geminiApiKeyForPairing: process.env.GEMINI_API_KEY || '',
  };
}

export function loadConfig(customPath) {
  ensureDirs();
  const targetPath = customPath || CONFIG_PATH;
  const base = defaultConfig();

  if (!fs.existsSync(targetPath)) {
    fs.writeFileSync(targetPath, JSON.stringify(base, null, 2), 'utf8');
    return base;
  }

  try {
    const raw = JSON.parse(fs.readFileSync(targetPath, 'utf8'));
    const merged = {
      ...base,
      ...raw,
      googleOAuth: { ...base.googleOAuth, ...(raw.googleOAuth || {}) },
      bridge: { ...base.bridge, ...(raw.bridge || {}) },
      internetRemote: { ...base.internetRemote, ...(raw.internetRemote || {}) },
      desktopControl: { ...base.desktopControl, ...(raw.desktopControl || {}) },
      livePrefs: { ...base.livePrefs, ...(raw.livePrefs || {}) },
    };
    if (!merged.deviceId) merged.deviceId = base.deviceId;
    if (!merged.bridge.token) merged.bridge.token = base.bridge.token;
    if (!merged.bridge.agyPath) merged.bridge.agyPath = detectAgyBinary();
    return merged;
  } catch (err) {
    console.error(`Failed to parse ${targetPath}, using defaults:`, err.message);
    return base;
  }
}

export function saveConfig(config, customPath) {
  ensureDirs();
  const targetPath = customPath || CONFIG_PATH;
  fs.writeFileSync(targetPath, JSON.stringify(config, null, 2), 'utf8');
  return config;
}
