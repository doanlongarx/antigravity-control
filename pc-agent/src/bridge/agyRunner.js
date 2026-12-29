import { spawn, execFile } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { APP_DATA_DIR } from '../config.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('AgyRunner');
const CLI_CONVS_PATH = path.join(APP_DATA_DIR, 'cli-conversations.json');

function loadKnownCliConversations() {
  try {
    if (fs.existsSync(CLI_CONVS_PATH)) {
      const arr = JSON.parse(fs.readFileSync(CLI_CONVS_PATH, 'utf8'));
      if (Array.isArray(arr)) return new Set(arr.map(String));
    }
  } catch {
    // ignore
  }
  return new Set();
}

function saveKnownCliConversations(set) {
  try {
    fs.mkdirSync(path.dirname(CLI_CONVS_PATH), { recursive: true });
    fs.writeFileSync(CLI_CONVS_PATH, JSON.stringify(Array.from(set).slice(-200)), 'utf8');
  } catch {
    // ignore
  }
}

export function isBenignAgyStderrWarning(text) {
  const t = String(text || '').trim();
  if (!t) return true;
  if (t.includes('--mode auto is not available') && t.includes('sandboxing on Windows')) return true;
  if (t.includes('continuing in the default mode')) return true;
  return false;
}

export function resolveAgyBinaryPath(configuredPath = '') {
  const trimmed = String(configuredPath || '').trim();
  if (trimmed && trimmed !== 'agy' && fs.existsSync(trimmed)) {
    return trimmed;
  }
  const candidates = process.platform === 'win32'
    ? [
        path.join(os.homedir(), '.gemini', 'bin', 'agy.exe'),
        path.join(os.homedir(), '.gemini', 'bin', 'agy.cmd'),
        path.join(process.env.LOCALAPPDATA || '', 'Programs', 'antigravity', 'bin', 'agy.exe'),
      ]
    : [
        path.join(os.homedir(), '.gemini', 'bin', 'agy'),
        '/usr/local/bin/agy',
      ];
  for (const c of candidates) {
    if (c && fs.existsSync(c)) return c;
  }
  return trimmed || 'agy';
}

export class AgyRunner {
  constructor(config) {
    this.config = config;
    this.activeRuns = new Map();
    this.knownCliConversationIds = loadKnownCliConversations();
  }

  markCliConversationValid(convId) {
    if (!convId) return;
    const clean = String(convId).trim();
    if (!clean || this.knownCliConversationIds.has(clean)) return;
    this.knownCliConversationIds.add(clean);
    saveKnownCliConversations(this.knownCliConversationIds);
  }

  isKnownCliConversation(convId) {
    if (!convId) return false;
    return this.knownCliConversationIds.has(String(convId).trim());
  }

  forgetCliConversation(convId) {
    if (!convId) return;
    if (this.knownCliConversationIds.delete(String(convId).trim())) {
      saveKnownCliConversations(this.knownCliConversationIds);
    }
  }

  getAgyPath() {
    return resolveAgyBinaryPath(this.config.bridge?.agyPath);
  }

  runQuickAgy(args, cwd) {
    return new Promise((resolve) => {
      execFile(this.getAgyPath(), args, { cwd, timeout: 15_000, maxBuffer: 4 * 1024 * 1024 }, (err, stdout, stderr) => {
        resolve({
          ok: !err,
          stdout: (stdout || '').toString(),
          stderr: (stderr || '').toString(),
        });
      });
    });
  }

  async getVersion() {
    const res = await this.runQuickAgy(['--version']);
    return res.ok ? res.stdout.trim() : null;
  }

  async listModels() {
    const res = await this.runQuickAgy(['models']);
    if (!res.ok) return [];
    return res.stdout
      .split(/\r?\n/)
      .map((l) => l.trim())
      .filter((l) => l && !l.startsWith('Available') && !l.startsWith('---'));
  }

  async listPlugins() {
    const res = await this.runQuickAgy(['plugin', 'list']);
    if (!res.ok) return [];
    return res.stdout
      .split(/\r?\n/)
      .map((l) => l.trim())
      .filter(Boolean);
  }

  /**
   * Starts a live streaming `agy` CLI agent turn inside `cwd`.
   * - On Windows, uses `--dangerously-skip-permissions` for Turbo without `--mode auto` (avoids Win11 24H2 sandbox warning).
   * - Only passes `--conversation <id>` when `<id>` belongs to the `agy` CLI store; if `trajectory not found` ever occurs,
   *   automatically retries cleanly with recent conversation context so replies into Desktop-mirrored threads ALWAYS succeed!
   */
  startAgyRun({ prompt, cwd, model, effort, mode, conversationId, contextSummary = '', onEvent, onClose }) {
    const runId = crypto.randomUUID();
    const canResumeCli = Boolean(conversationId && this.isKnownCliConversation(conversationId));
    const effectivePrompt = (!canResumeCli && contextSummary)
      ? `${contextSummary}\n\n---\nYêu cầu mới của người dùng:\n${prompt}`
      : prompt;

    const launch = (useConversationId, isRetry) => {
      const args = ['--output-format', 'stream-json'];
      if (model) args.push('--model', model);
      if (effort) args.push('--effort', effort);
      if (mode === 'auto') {
        if (process.platform === 'win32') {
          args.push('--dangerously-skip-permissions');
        } else {
          args.push('--mode', 'auto', '--dangerously-skip-permissions');
        }
      } else if (mode && ['plan', 'accept-edits'].includes(mode)) {
        args.push('--mode', mode);
      }
      if (useConversationId) {
        args.push('--conversation', useConversationId);
      }
      args.push('-p', useConversationId ? prompt : effectivePrompt);

      const binPath = this.getAgyPath();
      log.info(`Khởi chạy agy run ${runId} (${binPath})${useConversationId ? ` [resume ${useConversationId.slice(0, 8)}]` : ''} tại ${cwd}`);
      const child = spawn(binPath, args, {
        cwd,
        windowsHide: true,
        env: { ...process.env },
      });

      this.activeRuns.set(runId, { child, type: 'agy', cwd, startedAt: Date.now(), pendingApproval: null });

      let lineBuffer = '';
      let sawTrajectoryNotFound = false;
      let sawResult = false;
      const stderrBuf = [];

      child.stdout.on('data', (chunk) => {
        lineBuffer += chunk.toString('utf8');
        const lines = lineBuffer.split(/\r?\n/);
        lineBuffer = lines.pop() || '';
        for (const line of lines) {
          const trimmed = line.trim();
          if (!trimmed) continue;
          try {
            const parsed = JSON.parse(trimmed);
            const initConvId = parsed.conversation_id || parsed.result?.conversation_id || parsed.step_update?.conversation_id;
            if (initConvId) this.markCliConversationValid(initConvId);
            if (parsed.event === 'result') sawResult = true;

            const evType = parsed.event || '';
            const stepType = parsed.step_update?.step_type || '';
            const isApproval =
              evType === 'permission_request' ||
              evType === 'approval_request' ||
              evType === 'question' ||
              stepType === 'permission_request' ||
              stepType === 'ask_permission' ||
              stepType === 'ask_question' ||
              stepType === 'waiting_for_user';

            if (isApproval) {
              const detail = parsed.permission_request || parsed.approval_request || parsed.question || parsed.step_update || parsed;
              const approval = {
                approvalId: String(detail.id || detail.approval_id || crypto.randomUUID()),
                kind: (evType === 'question' || stepType === 'ask_question') ? 'QUESTION' : 'SHELL_COMMAND',
                title: String(detail.title || detail.tool_name || 'Antigravity PC cần xác nhận'),
                description: String(detail.description || detail.question || detail.command || detail.message || 'Xác nhận thao tác từ Antigravity PC'),
                targetPath: detail.path ? String(detail.path) : null,
                previewDiff: detail.diff ? String(detail.diff) : null,
                options: Array.isArray(detail.options) ? detail.options.map(String) : [],
              };
              const runEntry = this.activeRuns.get(runId);
              if (runEntry) runEntry.pendingApproval = approval;
              onEvent({ runId, kind: 'approval_request', approval });
            } else {
              onEvent({ runId, kind: 'agy_json', data: parsed });
            }
          } catch {
            onEvent({ runId, kind: 'stdout', text: trimmed });
          }
        }
      });

      child.stderr.on('data', (chunk) => {
        const raw = chunk.toString('utf8');
        if (/trajectory not found|not_found/i.test(raw)) {
          sawTrajectoryNotFound = true;
          if (useConversationId) this.forgetCliConversation(useConversationId);
          return;
        }
        const filteredLines = raw
          .split(/\r?\n/)
          .filter((l) => l.trim() && !isBenignAgyStderrWarning(l));
        if (filteredLines.length > 0) {
          stderrBuf.push(filteredLines.join('\n'));
        }
      });

      child.on('error', (err) => {
        this.activeRuns.delete(runId);
        onEvent({ runId, kind: 'error', text: `Không thể chạy agy CLI: ${err.message}` });
        onClose?.({ runId, exitCode: -1 });
      });

      child.on('close', (code) => {
        if (useConversationId && !isRetry && sawTrajectoryNotFound && !sawResult) {
          log.warn(`Trajectory ${useConversationId} không có trong agy CLI — tự động chạy tiếp phiên mới kèm ngữ cảnh!`);
          launch(null, true);
          return;
        }
        if (lineBuffer.trim()) {
          onEvent({ runId, kind: 'stdout', text: lineBuffer.trim() });
        }
        if ((code ?? 0) !== 0 && stderrBuf.length > 0 && !sawResult) {
          onEvent({ runId, kind: 'stderr', text: stderrBuf.join('\n') });
        }
        this.activeRuns.delete(runId);
        onClose?.({ runId, exitCode: code ?? 0 });
      });
    };

    launch(canResumeCli ? conversationId : null, false);
    return runId;
  }

  /**
   * Starts a live streaming shell/build command on the PC inside `cwd`.
   */
  startShellCommand({ command, cwd, onEvent, onClose }) {
    const runId = crypto.randomUUID();
    log.info(`Thực thi lệnh build/shell ${runId} tại ${cwd}: ${command}`);

    const isWin = process.platform === 'win32';
    const shell = isWin ? 'powershell.exe' : '/bin/sh';
    const shellArgs = isWin ? ['-NoProfile', '-Command', command] : ['-c', command];

    const child = spawn(shell, shellArgs, {
      cwd,
      windowsHide: true,
      env: { ...process.env },
    });

    this.activeRuns.set(runId, { child, type: 'shell', cwd, command, startedAt: Date.now() });

    child.stdout.on('data', (chunk) => {
      onEvent({ runId, kind: 'stdout', text: chunk.toString('utf8') });
    });

    child.stderr.on('data', (chunk) => {
      onEvent({ runId, kind: 'stderr', text: chunk.toString('utf8') });
    });

    child.on('error', (err) => {
      this.activeRuns.delete(runId);
      onEvent({ runId, kind: 'error', text: err.message });
      onClose?.({ runId, exitCode: -1 });
    });

    child.on('close', (code) => {
      this.activeRuns.delete(runId);
      onClose?.({ runId, exitCode: code ?? 0 });
    });

    return runId;
  }

  respondToApproval(runId, { approvalId, approved = true, allowForConversation = false, instruction = '' } = {}) {
    const entry = this.activeRuns.get(runId);
    if (!entry) return false;
    entry.pendingApproval = null;
    try {
      if (entry.child?.stdin && !entry.child.stdin.destroyed) {
        const payload = JSON.stringify({
          type: 'approval_response',
          approval_id: approvalId || '',
          approved: Boolean(approved),
          allow_for_conversation: Boolean(allowForConversation),
          instruction: String(instruction || ''),
        });
        entry.child.stdin.write(payload + '\n');
        return true;
      }
    } catch (err) {
      log.warn(`Không ghi được phản hồi duyệt vào agy stdin: ${err.message}`);
    }
    return false;
  }

  listActiveRuns() {
    const out = [];
    for (const [runId, entry] of this.activeRuns.entries()) {
      out.push({
        runId,
        type: entry.type,
        cwd: entry.cwd,
        startedAt: entry.startedAt,
        pendingApproval: entry.pendingApproval || null,
      });
    }
    return out;
  }

  stopRun(runId) {
    const entry = this.activeRuns.get(runId);
    if (!entry) return false;
    try {
      if (process.platform === 'win32') {
        spawn('taskkill', ['/PID', String(entry.child.pid), '/T', '/F'], { windowsHide: true });
      } else {
        entry.child.kill('SIGTERM');
      }
      this.activeRuns.delete(runId);
      return true;
    } catch {
      return false;
    }
  }
}
