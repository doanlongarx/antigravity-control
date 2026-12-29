import fs from 'node:fs';
import path from 'node:path';
import { execFile } from 'node:child_process';
import { APP_DATA_DIR } from '../config.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('QuotaStore');

export const QUOTA_FILE_PATH = path.join(APP_DATA_DIR, 'quota-accounts.json');
const LEGACY_ACCOUNTS_CANDIDATES = [
  'D:\\Antigravity all APP\\Antigravity tray info\\accounts.json',
];

export function formatResetCountdown(resetIso, fallbackText = '') {
  if (!resetIso) return fallbackText || '';
  const targetMs = Date.parse(resetIso);
  if (Number.isNaN(targetMs)) return fallbackText || '';
  const diffMs = targetMs - Date.now();
  if (diffMs <= 0) return 'Sắp làm mới';

  const totalMins = Math.ceil(diffMs / 60_000);
  const days = Math.floor(totalMins / (60 * 24));
  const hours = Math.floor((totalMins % (60 * 24)) / 60);
  const mins = totalMins % 60;

  if (days > 0) return hours > 0 ? `Resets in ${days}d ${hours}h` : `Resets in ${days}d`;
  if (hours > 0) return mins > 0 ? `Resets in ${hours}h ${mins}m` : `Resets in ${hours}h`;
  return `Resets in ${mins}m`;
}

export function safeProfileKey(email) {
  return String(email || '')
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9._-]+/g, '_')
    .replace(/^_+|_+$/g, '') || 'account';
}

function normalizeBucket(raw) {
  if (!raw) return null;
  const pct = raw.PercentLeft ?? raw.percentLeft ?? (typeof raw.remaining_fraction === 'number' ? Math.round(raw.remaining_fraction * 100) : null);
  if (pct === null || pct === undefined || Number.isNaN(Number(pct))) return null;
  const resetIso = raw.ResetIso ?? raw.resetIso ?? raw.reset_time ?? '';
  const resetText = raw.ResetText ?? raw.resetText ?? formatResetCountdown(resetIso);
  return {
    percentLeft: Math.max(0, Math.min(100, Math.round(Number(pct)))),
    resetText: resetText || '',
    resetIso: resetIso || '',
  };
}

function normalizeAccount(raw) {
  const email = (raw.Email || raw.email || raw.Label || raw.label || raw.Id || raw.id || '').trim();
  const id = (raw.Id || raw.id || email || 'unknown').toLowerCase().trim();
  return {
    id,
    email,
    label: (raw.Label || raw.label || email || id).trim(),
    source: raw.Source || raw.source || 'Độc lập',
    plan: raw.Plan ?? raw.plan ?? null,
    profileKey: raw.ProfileKey ?? raw.profileKey ?? (email.includes('@') ? safeProfileKey(email) : null),
    hasStandaloneProfile: Boolean(raw.HasStandaloneProfile ?? raw.hasStandaloneProfile ?? false),
    needsRelogin: Boolean(raw.NeedsRelogin ?? raw.needsRelogin ?? false),
    geminiWeekly: normalizeBucket(raw.GeminiWeekly || raw.geminiWeekly),
    gemini5h: normalizeBucket(raw.Gemini5h || raw.gemini5h),
    claudeWeekly: normalizeBucket(raw.ClaudeWeekly || raw.claudeWeekly),
    claude5h: normalizeBucket(raw.Claude5h || raw.claude5h),
    updatedAtIso: raw.UpdatedAtIso || raw.updatedAtIso || new Date().toISOString(),
  };
}

export class QuotaStore {
  constructor(filePath = QUOTA_FILE_PATH, { autoImportLegacy = true } = {}) {
    this.filePath = filePath;
    this.autoImportLegacy = autoImportLegacy;
    this.refreshNonce = 1;
    this.data = this.load();
  }

  load() {
    fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
    if (fs.existsSync(this.filePath)) {
      try {
        const parsed = JSON.parse(fs.readFileSync(this.filePath, 'utf8'));
        return {
          autoShowOnHover: Boolean(parsed.autoShowOnHover ?? true),
          showClaude: Boolean(parsed.showClaude ?? false),
          refreshIntervalSeconds: Number(parsed.refreshIntervalSeconds || 120),
          hiddenAccountIds: Array.isArray(parsed.hiddenAccountIds) ? parsed.hiddenAccountIds : ['desktop account'],
          accounts: Array.isArray(parsed.accounts) ? parsed.accounts.map(normalizeAccount) : [],
        };
      } catch {
        // fall through to legacy import / default
      }
    }

    // Auto-import from legacy Antigravity Quota Tray if present on the PC!
    if (this.autoImportLegacy) {
      for (const candidate of LEGACY_ACCOUNTS_CANDIDATES) {
        if (fs.existsSync(candidate)) {
          try {
            const legacy = JSON.parse(fs.readFileSync(candidate, 'utf8'));
            const imported = {
              autoShowOnHover: Boolean(legacy.AutoShowOnHover ?? true),
              showClaude: false,
              refreshIntervalSeconds: Number(legacy.RefreshIntervalSeconds || 120),
              hiddenAccountIds: Array.isArray(legacy.HiddenAccountIds) ? legacy.HiddenAccountIds : ['desktop account'],
              accounts: Array.isArray(legacy.Accounts) ? legacy.Accounts.map(normalizeAccount) : [],
            };
            this.data = imported;
            this.save();
            log.info(`Đã tự nhập ${imported.accounts.length} tài khoản từ Antigravity Quota cũ (${candidate})`);
            return imported;
          } catch (err) {
            log.warn('Không thể nhập accounts.json cũ:', err.message);
          }
        }
      }
    }

    return {
      autoShowOnHover: true,
      showClaude: false,
      refreshIntervalSeconds: 120,
      hiddenAccountIds: ['desktop account'],
      accounts: [],
    };
  }

  save() {
    fs.mkdirSync(path.dirname(this.filePath), { recursive: true });
    fs.writeFileSync(this.filePath, JSON.stringify(this.data, null, 2), 'utf8');
  }

  getVisibleAccounts() {
    const hidden = new Set((this.data.hiddenAccountIds || []).map((s) => s.toLowerCase()));
    return (this.data.accounts || [])
      .filter((a) => !hidden.has(a.id.toLowerCase()))
      .map((a) => ({
        ...a,
        geminiWeekly: a.geminiWeekly
          ? { ...a.geminiWeekly, resetText: formatResetCountdown(a.geminiWeekly.resetIso, a.geminiWeekly.resetText) }
          : null,
        gemini5h: a.gemini5h
          ? { ...a.gemini5h, resetText: formatResetCountdown(a.gemini5h.resetIso, a.gemini5h.resetText) }
          : null,
        claudeWeekly: a.claudeWeekly
          ? { ...a.claudeWeekly, resetText: formatResetCountdown(a.claudeWeekly.resetIso, a.claudeWeekly.resetText) }
          : null,
        claude5h: a.claude5h
          ? { ...a.claude5h, resetText: formatResetCountdown(a.claude5h.resetIso, a.claude5h.resetText) }
          : null,
      }));
  }

  getSnapshot() {
    return {
      autoShowOnHover: this.data.autoShowOnHover,
      showClaude: this.data.showClaude,
      refreshIntervalSeconds: this.data.refreshIntervalSeconds,
      hiddenAccountIds: this.data.hiddenAccountIds,
      refreshNonce: this.refreshNonce,
      accounts: this.getVisibleAccounts(),
      allAccounts: this.data.accounts,
      updatedAtIso: new Date().toISOString(),
    };
  }

  /**
   * Returns legacy PascalCase JSON payload compatible with AntigravityQuota Android v1.0 & Chrome extension!
   */
  getLegacyPayload() {
    const accounts = this.getVisibleAccounts().map((a) => ({
      Id: a.id,
      Email: a.email,
      Label: a.label,
      Source: a.source,
      Plan: a.plan,
      ProfileKey: a.profileKey,
      HasStandaloneProfile: a.hasStandaloneProfile,
      NeedsRelogin: a.needsRelogin,
      GeminiWeekly: a.geminiWeekly
        ? { PercentLeft: a.geminiWeekly.percentLeft, ResetText: a.geminiWeekly.resetText, ResetIso: a.geminiWeekly.resetIso }
        : null,
      Gemini5h: a.gemini5h
        ? { PercentLeft: a.gemini5h.percentLeft, ResetText: a.gemini5h.resetText, ResetIso: a.gemini5h.resetIso }
        : null,
      ClaudeWeekly: a.claudeWeekly
        ? { PercentLeft: a.claudeWeekly.percentLeft, ResetText: a.claudeWeekly.resetText, ResetIso: a.claudeWeekly.resetIso }
        : null,
      Claude5h: a.claude5h
        ? { PercentLeft: a.claude5h.percentLeft, ResetText: a.claude5h.resetText, ResetIso: a.claude5h.resetIso }
        : null,
      UpdatedAtIso: a.updatedAtIso,
    }));

    return {
      accounts,
      knownEmails: accounts.filter((a) => a.Email.includes('@')).map((a) => ({ Email: a.Email, Name: a.Label })),
      refreshNonce: this.refreshNonce,
    };
  }

  upsertAccount(partial) {
    const norm = normalizeAccount(partial);
    const idx = this.data.accounts.findIndex((a) => a.id === norm.id);
    if (idx >= 0) {
      const prev = this.data.accounts[idx];
      this.data.accounts[idx] = {
        ...prev,
        ...norm,
        plan: norm.plan || prev.plan,
        profileKey: norm.profileKey || prev.profileKey,
        hasStandaloneProfile: norm.hasStandaloneProfile || prev.hasStandaloneProfile,
        geminiWeekly: norm.geminiWeekly || prev.geminiWeekly,
        gemini5h: norm.gemini5h || prev.gemini5h,
        claudeWeekly: norm.claudeWeekly || prev.claudeWeekly,
        claude5h: norm.claude5h || prev.claude5h,
        updatedAtIso: new Date().toISOString(),
      };
    } else {
      this.data.accounts.push(norm);
    }
    // Unhide if explicitly upserted by user/live refresh
    this.data.hiddenAccountIds = (this.data.hiddenAccountIds || []).filter((h) => h.toLowerCase() !== norm.id);
    this.save();
    return this.data.accounts.find((a) => a.id === norm.id);
  }

  removeAccount(id) {
    const key = String(id || '').toLowerCase();
    this.data.accounts = this.data.accounts.filter((a) => a.id !== key);
    this.save();
  }

  hideAccount(id, hidden = true) {
    const key = String(id || '').toLowerCase();
    const set = new Set((this.data.hiddenAccountIds || []).map((s) => s.toLowerCase()));
    if (hidden) set.add(key);
    else set.delete(key);
    this.data.hiddenAccountIds = Array.from(set);
    this.save();
  }

  updatePreferences(patch) {
    if (patch.autoShowOnHover !== undefined) this.data.autoShowOnHover = Boolean(patch.autoShowOnHover);
    if (patch.showClaude !== undefined) this.data.showClaude = Boolean(patch.showClaude);
    if (patch.refreshIntervalSeconds !== undefined) {
      this.data.refreshIntervalSeconds = Math.max(30, Number(patch.refreshIntervalSeconds) || 120);
    }
    this.save();
  }

  bumpRefreshNonce() {
    this.refreshNonce += 1;
    return this.refreshNonce;
  }

  /**
   * Queries local `agy usage --json` to update the active Desktop (agy) account quota in real time.
   */
  refreshFromAgyCli(agyPath = 'agy') {
    return new Promise((resolve) => {
      execFile(agyPath, ['usage', '--json'], { timeout: 15_000, maxBuffer: 2 * 1024 * 1024 }, (err, stdout) => {
        if (err || !stdout) {
          resolve(null);
          return;
        }
        try {
          const parsed = JSON.parse(stdout.toString());
          const groups = parsed?.command?.data?.groups || [];
          const gemini = groups.find((g) => /gemini/i.test(g.name || ''));
          const claude = groups.find((g) => /claude|gpt/i.test(g.name || ''));

          const findBucket = (grp, win) =>
            (grp?.buckets || []).find((b) => b.window === win || new RegExp(win, 'i').test(b.id || ''));

          const gW = findBucket(gemini, 'weekly');
          const g5 = findBucket(gemini, '5h');
          const cW = findBucket(claude, 'weekly');
          const c5 = findBucket(claude, '5h');

          if (!gW && !g5) {
            resolve(null);
            return;
          }

          // Match existing Desktop (agy) email if known, otherwise use "Desktop (agy)"
          const existingDesktop = this.data.accounts.find(
            (a) => a.source === 'Desktop (agy)' && a.email.includes('@')
          );
          const id = existingDesktop ? existingDesktop.id : 'desktop-agy';
          const email = existingDesktop ? existingDesktop.email : 'Desktop (agy)';

          const updated = this.upsertAccount({
            id,
            email,
            label: email,
            source: 'Desktop (agy)',
            hasStandaloneProfile: false,
            needsRelogin: false,
            geminiWeekly: gW,
            gemini5h: g5,
            claudeWeekly: cW,
            claude5h: c5,
          });
          resolve(updated);
        } catch {
          resolve(null);
        }
      });
    });
  }
}
