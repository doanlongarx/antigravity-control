import { spawn } from 'node:child_process';
import { EventEmitter } from 'node:events';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import crypto from 'node:crypto';
import { createLogger } from '../utils/logger.js';

const log = createLogger('DesktopInjector');
const __dirname = path.dirname(fileURLToPath(import.meta.url));

const MODEL_NAME_TO_ID = [
  ['orchestrator gemini neon', 'gemini-pro-orchestrator-neon'],
  ['orchestrator (gemini neon)', 'gemini-pro-orchestrator-neon'],
  ['orchestrator (neon)', 'gemini-pro-orchestrator-neon'],
  ['orchestrator neon', 'gemini-pro-orchestrator-neon'],
  ['orchestrator gemini carbon', 'gemini-pro-orchestrator'],
  ['orchestrator (gemini carbon)', 'gemini-pro-orchestrator'],
  ['orchestrator (carbon)', 'gemini-pro-orchestrator'],
  ['orchestrator carbon', 'gemini-pro-orchestrator'],
  ['orchestrator claude opus', 'gemini-pro-orchestrator-opus'],
  ['gemini neon', 'gemini-4-neon'],
  ['gemini carbon', 'gemini-4-carbon'],
  ['gemini helium', 'gemini-helium'],
  ['gemini hydrogen', 'gemini-4-hydrogen'],
  ['claude opus 5.5', 'claude-opus-5-5'],
  ['claude sonnet 5.5', 'claude-sonnet-5-5'],
];

const MODEL_ID_TO_DISPLAY = {
  'gemini-4-neon': 'Gemini Neon',
  'gemini-4-carbon': 'Gemini Carbon',
  'gemini-helium': 'Gemini Helium',
  'gemini-4-hydrogen': 'Gemini Hydrogen',
  'gemini-pro-orchestrator-neon': 'Orchestrator',
  'gemini-pro-orchestrator': 'Orchestrator',
  'gemini-pro-orchestrator-opus': 'Orchestrator',
  'claude-opus-5-5': 'Claude Opus 5.5',
  'claude-sonnet-5-5': 'Claude Sonnet 5.5',
};

const ORCHESTRATOR_ID_TO_SUB = {
  'gemini-pro-orchestrator-neon': 'Gemini Neon',
  'gemini-pro-orchestrator': 'Gemini Carbon',
  'gemini-pro-orchestrator-opus': 'Claude Opus 5.5',
};

const EFFORT_TO_LABEL = {
  low: 'Low',
  medium: 'Medium',
  high: 'High',
  xhigh: 'Extra High',
};

export function parseModelButtonText(raw) {
  const txt = String(raw || '');
  const m = txt.match(/current:\s*([^.\n]+)/i);
  if (!m) return null;
  const label = m[1].trim();
  const low = label.toLowerCase();

  let effort = 'high';
  if (low.includes('extra high') || low.includes('xhigh')) effort = 'xhigh';
  else if (low.includes('medium')) effort = 'medium';
  else if (low.includes('low')) effort = 'low';
  else if (low.includes('high')) effort = 'high';

  let model = null;
  for (const [needle, id] of MODEL_NAME_TO_ID) {
    if (low.includes(needle)) {
      model = id;
      break;
    }
  }
  return model ? { model, effort, rawLabel: label } : null;
}

export function parsePermissionButtonText(raw) {
  const low = String(raw || '').toLowerCase();
  if (!low.includes('permissions preset')) return null;
  if (low.includes('turbo')) return 'TURBO';
  if (low.includes('review') || low.includes('ask')) return 'REQUEST_REVIEW';
  return null;
}

/**
 * Real-time 2-way bridge between Antigravity Control (Android) and official Google
 * Antigravity Desktop ("Antigravity zin") on Windows:
 *
 * 1) Persistent UIA bridge worker (`nativeUiBridge.ps1`) using standard Windows UI Automation:
 *    - PC -> Android (~320ms): live typing draft from `Message input`, active Model/Effort,
 *      Turbo/Review mode, and active Conversation title.
 *    - Android -> PC (< 40ms): writes live draft straight into `Message input` via ValuePattern
 *      (zero focus steal!), submits prompts reliably into `Message input` + Send button, and
 *      switches Model / Permission / Conversation directly in Antigravity zin.
 * 2) Documented `ConversationService` Connect HTTP+JSON API when `ANTIGRAVITY_LS_ADDRESS` &
 *    `ANTIGRAVITY_CSRF_TOKEN` are explicitly provided.
 */
export class AntigravityDesktopInjector extends EventEmitter {
  constructor(config = {}, opts = {}) {
    super();
    this.config = config;
    this.lsAddress = opts.lsAddress || process.env.ANTIGRAVITY_LS_ADDRESS || '';
    this.csrfToken = opts.csrfToken || process.env.ANTIGRAVITY_CSRF_TOKEN || '';
    this.lastWindow = null;
    this.lastInjectedAtMs = 0;
    this.lastDraft = '';
    this.lastDraftCursorStart = 0;
    this.lastDraftCursorEnd = 0;
    this.lastDraftChips = [];
    this.lastDraftChipsSig = '';
    this.lastDraftAttachments = [];
    this.lastDraftAttachmentsSig = '';
    this.lastUiFileChangesSig = '';
    this.lastDraftSource = 'pc';
    this.lastDraftUpdatedAtMs = 0;
    this.lastDraftProject = null;
    this.lastModelText = '';
    this.lastPermissionText = '';
    this.lastConversationTitle = '';
    this.queuedMessages = [];
    this.lastQueuedSig = '';
    this.liveTimerState = {
      liveElapsedText: '',
      liveElapsedMs: 0,
      liveRunStartedAtMs: 0,
      updatedAtMs: 0,
    };
    this.pendingReviewState = {
      hasAcceptAll: false,
      hasRejectAll: false,
      headerText: '',
      updatedAtMs: 0,
    };
    this.suppressReviewUntilMs = 0;
    this.suppressQueueUntilMs = 0;
    this.reviewRevision = 0;
    this.sidebarCachePath = opts.sidebarCachePath || path.join(os.homedir(), '.antigravity-control', 'sidebar-cache.json');
    this.sidebarItems = this.loadSidebarCache();
    this.lastSidebarSig = '';
    this.proc = null;
    this.ready = false;
    this.disposed = false;
    this.pendingReplies = new Map();
    this.draftDebounceTimer = null;
    this.pendingDraftPayload = null;
    this.draftInFlight = false;
    this.suppressPcDraftUntilMs = 0;
    this.lastSetDraftAtMs = 0;
    this.restartTimer = null;
    this.tempScriptPath = null;
  }

  hasConversationServiceApi() {
    return Boolean(this.lsAddress && this.csrfToken);
  }

  isDirectInjectEnabled() {
    return this.config.desktopControl?.directDesktopInject !== false;
  }

  start() {
    if (process.platform !== 'win32') return;
    this.disposed = false;
    if (this.proc) return;
    this.spawnWorker();
  }

  stop() {
    this.disposed = true;
    if (this.draftDebounceTimer) {
      clearTimeout(this.draftDebounceTimer);
      this.draftDebounceTimer = null;
    }
    if (this.restartTimer) {
      clearTimeout(this.restartTimer);
      this.restartTimer = null;
    }
    for (const { resolve, timer } of this.pendingReplies.values()) {
      clearTimeout(timer);
      resolve({ ok: false, error: 'stopped' });
    }
    this.pendingReplies.clear();
    if (this.proc) {
      try { this.proc.kill(); } catch { /* ignore */ }
      this.proc = null;
    }
    this.ready = false;
  }

  loadSidebarCache() {
    try {
      if (!fs.existsSync(this.sidebarCachePath)) return [];
      const parsed = JSON.parse(fs.readFileSync(this.sidebarCachePath, 'utf8'));
      return Array.isArray(parsed?.items) ? parsed.items : [];
    } catch {
      return [];
    }
  }

  saveSidebarCache(items) {
    try {
      fs.mkdirSync(path.dirname(this.sidebarCachePath), { recursive: true });
      fs.writeFileSync(this.sidebarCachePath, JSON.stringify({ updatedAtMs: Date.now(), items }, null, 2), 'utf8');
    } catch {
      // non-fatal
    }
  }

  ensureUnpackedPsScript() {
    const srcPath = path.join(__dirname, 'nativeUiBridge.ps1');
    const content = fs.readFileSync(srcPath, 'utf8');
    const dest = path.join(os.tmpdir(), 'antigravity-native-ui-bridge-v1299.ps1');
    fs.writeFileSync(dest, content, 'utf8');
    this.tempScriptPath = dest;
    return dest;
  }

  spawnWorker() {
    if (this.disposed || process.platform !== 'win32') return;
    try {
      const scriptFile = this.ensureUnpackedPsScript();
      const child = spawn(
        'powershell.exe',
        ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', scriptFile],
        { windowsHide: true, stdio: ['pipe', 'pipe', 'pipe'] }
      );
      this.proc = child;
      let buf = '';

      child.stdout.on('data', (chunk) => {
        buf += chunk.toString('utf8');
        const lines = buf.split(/\r?\n/);
        buf = lines.pop() || '';
        for (const rawLine of lines) {
          const line = rawLine.trim();
          if (!line) continue;
          try {
            const msg = JSON.parse(line);
            this.consecutiveWorkerTimeouts = 0;
            this.handleWorkerMessage(msg);
          } catch {
            // ignore non-JSON debug line
          }
        }
      });

      child.stderr.on('data', () => {
        // swallow benign PowerShell UIA warnings
      });

      child.on('exit', () => {
        if (this.proc !== child) return;
        this.proc = null;
        this.ready = false;
        if (!this.disposed) {
          this.restartTimer = setTimeout(() => {
            this.restartTimer = null;
            this.spawnWorker();
          }, 3000);
        }
      });
    } catch (err) {
      log.warn('Không khởi chạy được UIA worker:', err.message);
    }
  }

  handleWorkerMessage(msg) {
    if (!msg || typeof msg !== 'object') return;
    if (msg.event === 'bridge_ready') {
      this.ready = true;
      log.info('Cầu nối UIA 2 chiều thời gian thực với Antigravity zin đã sẵn sàng!');
      return;
    }
    if (msg.event === 'reply' && msg.reqId) {
      const entry = this.pendingReplies.get(msg.reqId);
      if (entry) {
        clearTimeout(entry.timer);
        this.pendingReplies.delete(msg.reqId);
        entry.resolve(msg.result || { ok: Boolean(msg.ok) });
      }
      return;
    }
    if (msg.event === 'pc_draft_fast') {
      const nextDraft = String(msg.draft ?? '');
      const isSubmitClear = Boolean(msg.draftCleared) || (
        nextDraft.trim().length === 0 &&
        this.lastDraft.trim().length > 0 &&
        (Date.now() - this.lastSetDraftAtMs) >= 450
      );
      // Never bounce stale PC drafts back to Android while Android is actively typing — EXCEPT genuine PC submit-clear!
      if (!isSubmitClear && Date.now() < this.suppressPcDraftUntilMs) return;
      if (isSubmitClear) this.suppressPcDraftUntilMs = 0;
      const nextCStart = Number.isFinite(Number(msg.draftCursorStart))
        ? Math.max(0, Math.min(nextDraft.length, Number(msg.draftCursorStart)))
        : nextDraft.length;
      const nextCEnd = Number.isFinite(Number(msg.draftCursorEnd))
        ? Math.max(nextCStart, Math.min(nextDraft.length, Number(msg.draftCursorEnd)))
        : nextCStart;
      const nextChips = Array.isArray(msg.draftChips)
        ? msg.draftChips
          .filter((c) => c && String(c.label || '').trim())
          .map((c) => ({
            provider: String(c.provider || 'drive'),
            label: String(c.label || '').trim(),
            url: String(c.url || '').trim(),
          }))
        : [];
      const nextChipsSig = nextChips.map((c) => `${c.provider}:${c.label}:${c.url}`).join(';');
      if (
        !msg.draftSuppressed &&
        (isSubmitClear || Date.now() >= this.suppressPcDraftUntilMs) &&
        (
          isSubmitClear ||
          nextDraft !== this.lastDraft ||
          nextCStart !== this.lastDraftCursorStart ||
          nextCEnd !== this.lastDraftCursorEnd ||
          nextChipsSig !== this.lastDraftChipsSig
        )
      ) {
        this.lastDraft = nextDraft;
        this.lastDraftCursorStart = nextCStart;
        this.lastDraftCursorEnd = nextCEnd;
        this.lastDraftChips = nextChips;
        this.lastDraftChipsSig = nextChipsSig;
        this.lastDraftSource = 'pc';
        this.lastDraftUpdatedAtMs = Number(msg.ts || Date.now());
        this.emit('pcDraftChanged', {
          text: nextDraft,
          cursorStart: nextCStart,
          cursorEnd: nextCEnd,
          chips: nextChips,
          cleared: isSubmitClear,
          source: 'pc',
          updatedAtMs: this.lastDraftUpdatedAtMs,
          conversationTitle: this.lastConversationTitle || null,
        });
      }
      return;
    }
    if (msg.event === 'onboarding_dismissed') {
      log.info(`Đã tự động vượt qua bảng "Before you get started" (${msg.method || 'auto'}, ${msg.windowTitle || 'Antigravity'})`);
      this.emit('onboardingDismissed', msg);
      return;
    }
    if (msg.event === 'pc_state') {
      const prevOpen = Boolean(this.lastWindow);
      this.lastWindow = msg.nativeWindowOpen
        ? { pid: Number(msg.pid || 0), windowTitle: String(msg.windowTitle || 'Antigravity IDE') }
        : null;

      if (prevOpen !== Boolean(this.lastWindow)) {
        this.emit('statusChanged', this.getStatusSync());
      }

      const nextDraft = String(msg.draft ?? '');
      const nextCStart = Number.isFinite(Number(msg.draftCursorStart))
        ? Math.max(0, Math.min(nextDraft.length, Number(msg.draftCursorStart)))
        : nextDraft.length;
      const nextCEnd = Number.isFinite(Number(msg.draftCursorEnd))
        ? Math.max(nextCStart, Math.min(nextDraft.length, Number(msg.draftCursorEnd)))
        : nextCStart;
      const nextChips = Array.isArray(msg.draftChips)
        ? msg.draftChips
          .filter((c) => c && String(c.label || '').trim())
          .map((c) => ({
            provider: String(c.provider || 'drive'),
            label: String(c.label || '').trim(),
            url: String(c.url || '').trim(),
          }))
        : [];
      const nextChipsSig = nextChips.map((c) => `${c.provider}:${c.label}:${c.url}`).join(';');
      const isSubmitClear = Boolean(msg.draftCleared) || (
        nextDraft.trim().length === 0 &&
        this.lastDraft.trim().length > 0 &&
        (Date.now() - this.lastSetDraftAtMs) >= 450
      );
      if (isSubmitClear) this.suppressPcDraftUntilMs = 0;
      if (
        !msg.draftSuppressed &&
        (isSubmitClear || Date.now() >= this.suppressPcDraftUntilMs) &&
        (
          isSubmitClear ||
          nextDraft !== this.lastDraft ||
          nextCStart !== this.lastDraftCursorStart ||
          nextCEnd !== this.lastDraftCursorEnd ||
          nextChipsSig !== this.lastDraftChipsSig
        )
      ) {
        this.lastDraft = nextDraft;
        this.lastDraftCursorStart = nextCStart;
        this.lastDraftCursorEnd = nextCEnd;
        this.lastDraftChips = nextChips;
        this.lastDraftChipsSig = nextChipsSig;
        this.lastDraftSource = 'pc';
        this.lastDraftUpdatedAtMs = Number(msg.ts || Date.now());
        this.emit('pcDraftChanged', {
          text: nextDraft,
          cursorStart: nextCStart,
          cursorEnd: nextCEnd,
          chips: nextChips,
          cleared: isSubmitClear,
          source: 'pc',
          updatedAtMs: this.lastDraftUpdatedAtMs,
          conversationTitle: msg.conversationTitle || this.lastConversationTitle || null,
        });
      }

      // NOTE: PowerShell 5.1 unrolls empty @() into null / {} unless wrapped with comma operator.
      // Treat null or empty plain object as empty [] so removed attachments ALWAYS clear!
      const rawAtts = msg.draftAttachments;
      const hasAttField = Object.prototype.hasOwnProperty.call(msg, 'draftAttachments');
      const normalizedAtts = Array.isArray(rawAtts)
        ? rawAtts
        : (hasAttField && (rawAtts == null || (typeof rawAtts === 'object' && Object.keys(rawAtts).length === 0)) ? [] : null);
      if (normalizedAtts !== null || isSubmitClear) {
        const cleanAtts = (normalizedAtts || [])
          .filter((a) => a && a.name)
          .map((a, idx) => ({
            id: String(a.id || `pc-att-${idx}`),
            name: String(a.name || `attachment_${idx + 1}`),
            mimeType: String(a.mimeType || (a.isImage ? 'image/jpeg' : 'application/octet-stream')),
            isImage: Boolean(a.isImage),
            thumbBase64: String(a.thumbBase64 || ''),
          }));
        const attSig = cleanAtts.map((a) => `${a.id}:${a.name}:${a.thumbBase64.length}`).join('|');
        if (attSig !== this.lastDraftAttachmentsSig) {
          this.lastDraftAttachmentsSig = attSig;
          this.lastDraftAttachments = cleanAtts;
          this.emit('pcDraftAttachmentsChanged', cleanAtts);
        }
      }

      if (Array.isArray(msg.uiFileChanges) && msg.uiFileChanges.length > 0) {
        const cleanFc = msg.uiFileChanges
          .filter((f) => f && Number.isFinite(Number(f.count)))
          .map((f) => ({
            count: Number(f.count),
            additions: Math.max(0, Number(f.additions || 0)),
            deletions: Math.max(0, Number(f.deletions || 0)),
          }));
        const fcSig = cleanFc.map((f) => `${f.count}:${f.additions}:${f.deletions}`).join(',');
        if (fcSig && fcSig !== this.lastUiFileChangesSig) {
          this.lastUiFileChangesSig = fcSig;
          this.emit('pcUiFileChanges', cleanFc);
        }
      }

      if (Array.isArray(msg.queuedMessages) && Date.now() >= this.suppressQueueUntilMs) {
        const cleanQueued = msg.queuedMessages
          .filter((q) => q && String(q.text || '').trim())
          .map((q, idx) => ({
            id: String(q.id || `pc-q-${idx}`),
            text: String(q.text || '').trim(),
            source: 'pc',
          }));
        const qSig = cleanQueued.map((q) => `${q.id}:${q.text}`).join('\n');
        if (qSig !== this.lastQueuedSig) {
          this.lastQueuedSig = qSig;
          this.queuedMessages = cleanQueued;
          this.emit('pcQueuedMessagesChanged', cleanQueued);
        }
      }

      const nextElapsedText = String(msg.liveElapsedText || '').trim();
      const nextElapsedMs = Number.isFinite(Number(msg.liveElapsedMs)) ? Math.max(0, Number(msg.liveElapsedMs)) : 0;
      const tsNow = Number(msg.ts || Date.now());
      const nextStartedAt = nextElapsedMs > 0 ? Math.round(tsNow - nextElapsedMs) : 0;
      if (nextElapsedText !== this.liveTimerState.liveElapsedText ||
        Math.abs(nextStartedAt - this.liveTimerState.liveRunStartedAtMs) > 2500) {
        this.liveTimerState = {
          liveElapsedText: nextElapsedText,
          liveElapsedMs: nextElapsedMs,
          liveRunStartedAtMs: nextStartedAt,
          updatedAtMs: tsNow,
        };
        this.emit('pcLiveTimerChanged', this.liveTimerState);
      }

      const modelChanged = msg.modelText && msg.modelText !== this.lastModelText;
      const permChanged = msg.permissionText && msg.permissionText !== this.lastPermissionText;
      const convChanged = msg.conversationTitle && msg.conversationTitle !== this.lastConversationTitle;
      if (modelChanged || permChanged || convChanged) {
        if (msg.modelText) this.lastModelText = msg.modelText;
        if (msg.permissionText) this.lastPermissionText = msg.permissionText;
        if (msg.conversationTitle) this.lastConversationTitle = msg.conversationTitle;

        const parsedModel = parseModelButtonText(this.lastModelText);
        const parsedPerm = parsePermissionButtonText(this.lastPermissionText);
        const patch = {
          ...(parsedModel ? { defaultModel: parsedModel.model, defaultEffort: parsedModel.effort } : {}),
          ...(parsedPerm ? { permissionPreset: parsedPerm } : {}),
          ...(this.lastConversationTitle ? { activeConversationTitle: this.lastConversationTitle } : {}),
          updatedAtMs: Number(msg.ts || Date.now()),
          updatedBy: 'pc_native',
        };
        if (patch.defaultModel || patch.permissionPreset || patch.activeConversationTitle) {
          this.emit('pcPrefsChanged', patch);
        }
      }

      const rawAccept = Boolean(msg.hasAcceptAll);
      const rawReject = Boolean(msg.hasRejectAll);
      const rawHeader = String(msg.pendingFilesHeader || '');
      const reviewSuppressed = Date.now() < this.suppressReviewUntilMs;
      const nextAccept = reviewSuppressed ? false : rawAccept;
      const nextReject = reviewSuppressed ? false : rawReject;
      const nextHeader = reviewSuppressed ? '' : rawHeader;
      if (
        nextAccept !== this.pendingReviewState.hasAcceptAll ||
        nextReject !== this.pendingReviewState.hasRejectAll ||
        nextHeader !== this.pendingReviewState.headerText
      ) {
        this.reviewRevision++;
        this.pendingReviewState = {
          hasAcceptAll: nextAccept,
          hasRejectAll: nextReject,
          headerText: nextHeader,
          updatedAtMs: Number(msg.ts || Date.now()),
        };
        this.emit('pcPendingChangesChanged', this.pendingReviewState);
      }

      if (Array.isArray(msg.sidebarItems) && msg.sidebarItems.length > 0) {
        const cleanItems = msg.sidebarItems
          .filter((it) => it && it.conversationId && it.title)
          .map((it, idx) => ({
            conversationId: String(it.conversationId).trim(),
            title: String(it.title).trim(),
            pinned: Boolean(it.pinned),
            order: Number.isFinite(Number(it.order)) ? Number(it.order) : idx,
            ageText: String(it.ageText || '').trim(),
            isActive: Boolean(it.isActive),
          }));
        const sig = cleanItems
          .map((i) => `${i.conversationId}:${i.pinned}:${i.order}:${i.ageText}:${i.isActive}:${i.title}`)
          .join('|');
        if (cleanItems.length > 0 && sig !== this.lastSidebarSig) {
          this.lastSidebarSig = sig;
          this.sidebarItems = cleanItems;
          this.saveSidebarCache(cleanItems);
          this.emit('pcSidebarChanged', cleanItems);
        }
      }
    }
  }

  restartStuckWorker(reason = 'worker_timeout') {
    if (this.disposed || process.platform !== 'win32') return;
    log.warn(`Worker UIA bị treo (${reason}) — tự khởi động lại cầu nối UIA…`);
    this.consecutiveWorkerTimeouts = 0;
    const oldProc = this.proc;
    this.proc = null;
    this.ready = false;
    for (const [id, entry] of this.pendingReplies.entries()) {
      clearTimeout(entry.timer);
      entry.resolve({ ok: false, error: 'worker_restarted' });
      this.pendingReplies.delete(id);
    }
    try {
      oldProc?.kill();
    } catch {
      // ignore
    }
    if (this.restartTimer) {
      clearTimeout(this.restartTimer);
      this.restartTimer = null;
    }
    this.spawnWorker();
  }

  sendWorkerOp(opObj, timeoutMs = 8000) {
    if (!this.proc || !this.proc.stdin?.writable) {
      if (!this.disposed && process.platform === 'win32') this.spawnWorker();
      return Promise.resolve({ ok: false, error: 'worker_not_ready' });
    }
    const reqId = crypto.randomBytes(6).toString('hex');
    return new Promise((resolve) => {
      const timer = setTimeout(() => {
        this.pendingReplies.delete(reqId);
        this.consecutiveWorkerTimeouts = (this.consecutiveWorkerTimeouts || 0) + 1;
        resolve({ ok: false, error: 'worker_timeout' });
        if (this.consecutiveWorkerTimeouts >= 2 || opObj?.op === 'submit_prompt') {
          this.restartStuckWorker(`timeout:${opObj?.op || 'op'}`);
        }
      }, timeoutMs);
      this.pendingReplies.set(reqId, { resolve, timer });
      try {
        this.proc.stdin.write(`${JSON.stringify({ reqId, ...opObj })}\n`, 'utf8');
      } catch (err) {
        clearTimeout(timer);
        this.pendingReplies.delete(reqId);
        resolve({ ok: false, error: err.message });
      }
    });
  }

  /**
   * Real-time Android -> PC live typing & exact text cursor mirror into Antigravity IDE's `Message input` box!
   */
  setLiveDraft({ text = '', cursorStart = -1, cursorEnd = -1, project = null, updatedAtMs = Date.now(), pushToNative = true } = {}) {
    const clean = String(text || '').slice(0, 8000);
    const cStart = Number.isFinite(Number(cursorStart)) && Number(cursorStart) >= 0
      ? Math.max(0, Math.min(clean.length, Math.round(Number(cursorStart))))
      : clean.length;
    const cEnd = Number.isFinite(Number(cursorEnd)) && Number(cursorEnd) >= cStart
      ? Math.max(cStart, Math.min(clean.length, Math.round(Number(cursorEnd))))
      : cStart;

    this.lastDraft = clean;
    this.lastDraftCursorStart = cStart;
    this.lastDraftCursorEnd = cEnd;
    this.lastDraftSource = 'android';
    this.lastDraftProject = project || null;
    this.lastDraftUpdatedAtMs = Math.round(Number(updatedAtMs) || Date.now());
    this.lastSetDraftAtMs = Date.now();
    // Immediately block PC->Android draft echoes for 2.4s so Android typing is NEVER overwritten!
    this.suppressPcDraftUntilMs = this.lastSetDraftAtMs + 2400;

    if (!pushToNative || !this.isDirectInjectEnabled() || process.platform !== 'win32') return;
    this.pendingDraftPayload = { text: clean, cursorStart: cStart, cursorEnd: cEnd };
    if (this.draftDebounceTimer) clearTimeout(this.draftDebounceTimer);
    this.draftDebounceTimer = setTimeout(() => {
      this.draftDebounceTimer = null;
      this.flushPendingDraft();
    }, 16);
  }

  flushPendingDraft() {
    if (this.draftInFlight || !this.pendingDraftPayload) return;
    const toWrite = this.pendingDraftPayload;
    this.pendingDraftPayload = null;
    this.draftInFlight = true;
    this.sendWorkerOp(
      { op: 'set_draft', text: toWrite.text, cursorStart: toWrite.cursorStart, cursorEnd: toWrite.cursorEnd },
      3500
    )
      .catch(() => { })
      .finally(() => {
        this.draftInFlight = false;
        if (this.pendingDraftPayload) {
          this.flushPendingDraft();
        }
      });
  }

  async attachDraftFilesToNative(paths = []) {
    if (!this.isDirectInjectEnabled() || process.platform !== 'win32') return { ok: false, error: 'not_win32' };
    const valid = (Array.isArray(paths) ? paths : []).map((p) => String(p || '').trim()).filter(Boolean);
    if (!valid.length) return { ok: false, error: 'empty_paths' };
    return this.sendWorkerOp({ op: 'attach_draft_files', attachmentPaths: valid }, 12_000);
  }

  async removeDraftAttachmentFromNative(index = 0) {
    if (!this.isDirectInjectEnabled() || process.platform !== 'win32') return { ok: false, error: 'not_win32' };
    const res = await this.sendWorkerOp({ op: 'remove_draft_attachment', index: Number(index) }, 5000);
    // If no remove button exists in the composer anymore, purge stale zombie attachment cache and sync [] to all clients
    if (res?.error === 'remove_button_not_found' || res?.clearedStale) {
      if (this.lastDraftAttachments.length > 0) {
        this.lastDraftAttachments = [];
        this.lastDraftAttachmentsSig = '';
        this.emit('pcDraftAttachmentsChanged', []);
      }
    }
    return res;
  }

  async triggerDismissOnboarding() {
    if (!this.isDirectInjectEnabled() || process.platform !== 'win32') return { ok: false, error: 'not_win32' };
    return this.sendWorkerOp({ op: 'dismiss_onboarding' }, 8000);
  }

  async invokeQueuedMessageAction(action = 'delete', index = 0, text = '') {
    if (process.platform !== 'win32') return { ok: false, error: 'not_win32' };
    const cleanAction = ['send_now', 'edit', 'delete'].includes(action) ? action : 'delete';
    const cleanIndex = Math.max(0, Number(index) || 0);
    const cleanText = String(text || '').trim();
    this.suppressQueueUntilMs = Date.now() + 2400;
    const res = await this.sendWorkerOp({ op: 'queued_message_action', action: cleanAction, index: cleanIndex, text: cleanText }, 8000);
    if (res?.ok) {
      log.info(`Queued action OK: ${cleanAction} idx=${cleanIndex} invoked=${res.invoked || ''} retracted=${Boolean(res.retracted)}`);
      if (cleanAction === 'edit' || cleanAction === 'delete' || cleanAction === 'send_now') {
        const next = cleanText
          ? this.queuedMessages.filter((q) => q.text.trim() !== cleanText)
          : this.queuedMessages.filter((_, i) => i !== cleanIndex);
        this.queuedMessages = next;
        this.lastQueuedSig = next.map((q) => `${q.id}:${q.text}`).join('\n');
        this.emit('pcQueuedMessagesChanged', next);
      }
    } else {
      // Do NOT hide the item if Antigravity Zin failed to retract it — re-sync true state immediately!
      this.suppressQueueUntilMs = 0;
      log.warn(`Queued action FAILED: ${cleanAction} idx=${cleanIndex} err=${res?.error || 'unknown'} diag=${res?.diag || ''}`);
    }
    return res;
  }

  async callConversationService(method, body = {}) {
    if (!this.hasConversationServiceApi()) {
      return { ok: false, error: 'conversation_api_not_configured' };
    }
    const base = this.lsAddress.startsWith('http') ? this.lsAddress : `http://${this.lsAddress}`;
    const url = `${base.replace(/\/+$/, '')}/product.v1.ConversationService/${method}`;
    try {
      const res = await fetch(url, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'Connect-Protocol-Version': '1',
          'x-antigravity-csrf-token': this.csrfToken,
        },
        body: JSON.stringify(body),
        signal: AbortSignal.timeout(8000),
      });
      const text = await res.text();
      if (!res.ok) return { ok: false, status: res.status, error: text || `HTTP ${res.status}` };
      return { ok: true, data: text ? JSON.parse(text) : {} };
    } catch (err) {
      return { ok: false, error: err.message };
    }
  }

  async findNativeWindow({ force = false } = {}) {
    if (process.platform !== 'win32') return null;
    if (this.proc && this.ready) {
      if (force) {
        const res = await this.sendWorkerOp({ op: 'snapshot' }, 4000);
        if (res?.ok && res.snapshot?.nativeWindowOpen) {
          this.lastWindow = { pid: res.snapshot.pid, windowTitle: res.snapshot.windowTitle };
        }
      }
      return this.lastWindow;
    }
    return this.lastWindow;
  }

  getStatusSync() {
    return {
      directDesktopInject: this.isDirectInjectEnabled(),
      hasConversationApi: this.hasConversationServiceApi(),
      nativeWindowOpen: Boolean(this.lastWindow),
      nativeWindowTitle: this.lastWindow?.windowTitle || null,
      nativePid: this.lastWindow?.pid || null,
      workerReady: this.ready,
      lastInjectedAtMs: this.lastInjectedAtMs,
      lastDraft: this.lastDraft,
      lastDraftCursorStart: this.lastDraftCursorStart,
      lastDraftCursorEnd: this.lastDraftCursorEnd,
      lastDraftChips: this.lastDraftChips,
      lastDraftAttachments: this.lastDraftAttachments,
      lastDraftSource: this.lastDraftSource,
      lastDraftUpdatedAtMs: this.lastDraftUpdatedAtMs,
      lastDraftProject: this.lastDraftProject,
      queuedMessages: this.queuedMessages,
      liveTimerState: this.liveTimerState,
      pendingReviewState: this.pendingReviewState,
      reviewRevision: this.reviewRevision,
      sidebarCount: this.sidebarItems.length,
    };
  }

  async triggerNewConversation() {
    if (process.platform !== 'win32') return { ok: false, error: 'not_win32' };
    return this.sendWorkerOp({ op: 'new_conversation' }, 5000);
  }

  async invokeReviewChangesAction(action = 'accept_all', { emitChange = true } = {}) {
    if (process.platform !== 'win32') return { ok: false, error: 'not_win32' };
    const cleanAction = ['accept_all', 'reject_all', 'open_review'].includes(action) ? action : 'accept_all';
    if (cleanAction === 'accept_all' || cleanAction === 'reject_all') {
      // Lock out stale UIA polling immediately (before IPC finishes) so no race brings the panel back!
      this.suppressReviewUntilMs = Date.now() + 4500;
    }
    const res = await this.sendWorkerOp({ op: 'review_changes_action', action: cleanAction }, 6000);
    if (cleanAction === 'accept_all' || cleanAction === 'reject_all') {
      this.suppressReviewUntilMs = Date.now() + 4500;
      this.reviewRevision++;
      this.pendingReviewState = {
        hasAcceptAll: false,
        hasRejectAll: false,
        headerText: '',
        updatedAtMs: Date.now(),
      };
      if (emitChange) {
        this.emit('pcPendingChangesChanged', this.pendingReviewState);
      }
      if (res?.ok) {
        log.info(`Đã thực thi [${cleanAction}] trực tiếp trên Antigravity zin (${res.invoked || 'OK'})`);
      }
    }
    return res;
  }

  async sendPromptToNative({
    prompt,
    conversationTitle = '',
    model = '',
    autoSubmit = true,
    createNewViaApi = false,
    attachmentPaths = [],
    verifyExact = true,
    onProgress = null,
  } = {}) {
    const cleanPrompt = String(prompt || '').trim();
    const cleanAtts = Array.isArray(attachmentPaths)
      ? attachmentPaths.map((p) => String(p || '').trim()).filter(Boolean)
      : [];
    if (!cleanPrompt && cleanAtts.length === 0) return { ok: false, error: 'empty_prompt' };

    if (this.hasConversationServiceApi() && createNewViaApi && cleanAtts.length === 0) {
      onProgress?.({ percent: 78, phase: 'sending_api' });
      const apiRes = await this.callConversationService('CreateConversation', {
        ...(conversationTitle ? { title: conversationTitle.slice(0, 80) } : {}),
        ...(model ? { model } : {}),
        prompt: [{ text: cleanPrompt }],
      });
      if (apiRes.ok) {
        this.lastInjectedAtMs = Date.now();
        this.lastDraft = '';
        onProgress?.({ percent: 100, phase: 'sent' });
        log.info(`Đã gửi lệnh qua ConversationService API: "${cleanPrompt.slice(0, 60)}"`);
        return { ok: true, verified: true, method: 'conversation_api', conversationId: apiRes.data?.conversation?.id || null };
      }
    }

    if (!this.isDirectInjectEnabled()) return { ok: false, error: 'direct_inject_disabled' };
    if (process.platform !== 'win32') return { ok: false, error: 'not_win32' };

    if (this.draftDebounceTimer) {
      clearTimeout(this.draftDebounceTimer);
      this.draftDebounceTimer = null;
    }
    this.pendingDraftPayload = null;

    if (cleanAtts.length > 0) {
      onProgress?.({ percent: 74, phase: 'attaching_files' });
    } else {
      onProgress?.({ percent: 80, phase: 'writing_text' });
    }

    const op = autoSubmit ? 'submit_prompt' : 'set_draft';
    const timeoutMs = cleanAtts.length > 0 ? 28_000 : 18_000;
    let res = await this.sendWorkerOp(
      { op, text: cleanPrompt, attachmentPaths: cleanAtts, verifyExact },
      timeoutMs
    );
    // Automatic single internal retry on transient first-focus verify_mismatch / stale handle!
    if (
      autoSubmit &&
      !res?.ok &&
      (res?.error === 'verify_mismatch' || res?.error === 'message_input_not_found' || res?.error === 'timeout')
    ) {
      log.warn(`Gửi lần 1 gặp lỗi tạm (${res?.error}, expected=${res?.expectedLength}, actual=${res?.actualLength}, preview=${JSON.stringify(res?.actualPreview || '')}, fgOk=${res?.fgOk}, setMethod=${res?.setMethod || ''}, setFgOk=${res?.setFgOk}) — tự thử lại lần 2…`);
      await new Promise((r) => setTimeout(r, 320));
      res = await this.sendWorkerOp(
        { op, text: cleanPrompt, attachmentPaths: cleanAtts, verifyExact },
        timeoutMs
      );
    }
    if (res?.ok) {
      this.lastInjectedAtMs = Date.now();
      if (autoSubmit) this.lastDraft = '';
      onProgress?.({ percent: 100, phase: 'sent' });
      log.info(`Đã xác minh & nhập trực tiếp vào Antigravity zin (${res.windowTitle || res.method}, đính kèm=${cleanAtts.length}): "${cleanPrompt.slice(0, 60)}"`);
      return {
        ok: true,
        verified: Boolean(res.verified !== false),
        cleared: Boolean(res.cleared),
        verifiedLength: Number(res.verifiedLength || cleanPrompt.length),
        attachedCount: Number(res.attachedCount || cleanAtts.length),
        method: res.method || 'desktop_uia_verified_submit',
        windowTitle: res.windowTitle || this.lastWindow?.windowTitle,
        pid: res.pid,
      };
    }
    log.warn(`Gửi lệnh sang Antigravity zin thất bại: err=${res?.error || 'inject_failed'} expected=${res?.expectedLength} actual=${res?.actualLength} fgOk=${res?.fgOk}`);
    return {
      ok: false,
      verified: false,
      error: res?.error || 'inject_failed',
      expectedLength: res?.expectedLength,
      actualLength: res?.actualLength,
      missing: res?.missing,
    };
  }

  async applySelectionToNativeUi(prefs = {}) {
    if (!this.isDirectInjectEnabled() || process.platform !== 'win32') {
      return { ok: false, skipped: true };
    }
    const results = {};
    if ((prefs.activeConversationId || prefs.activeConversationTitle) &&
      prefs.activeConversationTitle !== this.lastConversationTitle) {
      results.conversation = await this.sendWorkerOp({
        op: 'select_conversation',
        conversationId: String(prefs.activeConversationId || '').replace(/^native-/, ''),
        title: String(prefs.activeConversationTitle || '').slice(0, 64),
      }, 5000);
    }
    if (prefs.defaultModel) {
      const displayName = MODEL_ID_TO_DISPLAY[prefs.defaultModel] || prefs.defaultModel;
      const effortLabel = EFFORT_TO_LABEL[prefs.defaultEffort] || 'High';
      const subModelName = ORCHESTRATOR_ID_TO_SUB[prefs.defaultModel] || '';
      results.model = await this.sendWorkerOp({
        op: 'select_model',
        displayName,
        effortLabel,
        subModelName,
      }, 8000);
      if (results.model?.ok) {
        if (results.model.modelText) this.lastModelText = results.model.modelText;
        log.info(`Đồng bộ mô hình lên Antigravity zin OK: ${displayName}${subModelName ? ` (${subModelName})` : ''} ${effortLabel} [${results.model.picked || 'already'}]`);
      } else {
        log.warn(`Đồng bộ mô hình lên Antigravity zin thất bại: ${displayName} ${effortLabel} err=${results.model?.error || 'unknown'}`);
      }
    }
    if (prefs.permissionPreset) {
      results.permission = await this.sendWorkerOp({
        op: 'select_permission',
        preset: prefs.permissionPreset,
      }, 5000);
    }
    return { ok: true, results };
  }
}
