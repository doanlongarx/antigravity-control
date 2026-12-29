import { spawn, execFile } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { createLogger } from '../utils/logger.js';

const log = createLogger('AgyRunner');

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
   * Uses official flag order (`--output-format stream-json ... -p <prompt>`) so `agy.exe`
   * executes using the user's authenticated Google AI Pro Antigravity account directly!
   */
  startAgyRun({ prompt, cwd, model, effort, mode, conversationId, onEvent, onClose }) {
    const runId = crypto.randomUUID();
    const args = ['--output-format', 'stream-json'];

    if (model) args.push('--model', model);
    if (effort) args.push('--effort', effort);
    if (mode === 'auto') {
      args.push('--mode', 'auto', '--dangerously-skip-permissions');
    } else if (mode && ['plan', 'accept-edits'].includes(mode)) {
      args.push('--mode', mode);
    }
    if (conversationId) {
      args.push('--conversation', conversationId);
    }
    args.push('-p', prompt);

    const binPath = this.getAgyPath();
    log.info(`Khởi chạy agy run ${runId} (${binPath}) tại ${cwd}`);
    const child = spawn(binPath, args, {
      cwd,
      windowsHide: true,
      env: { ...process.env },
    });

    this.activeRuns.set(runId, { child, type: 'agy', cwd, startedAt: Date.now(), pendingApproval: null });

    let lineBuffer = '';
    child.stdout.on('data', (chunk) => {
      lineBuffer += chunk.toString('utf8');
      const lines = lineBuffer.split(/\r?\n/);
      lineBuffer = lines.pop() || '';
      for (const line of lines) {
        const trimmed = line.trim();
        if (!trimmed) continue;
        try {
          const parsed = JSON.parse(trimmed);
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
      onEvent({ runId, kind: 'stderr', text: chunk.toString('utf8') });
    });

    child.on('error', (err) => {
      this.activeRuns.delete(runId);
      onEvent({ runId, kind: 'error', text: `Không thể chạy agy CLI: ${err.message}` });
      onClose?.({ runId, exitCode: -1 });
    });

    child.on('close', (code) => {
      if (lineBuffer.trim()) {
        onEvent({ runId, kind: 'stdout', text: lineBuffer.trim() });
      }
      this.activeRuns.delete(runId);
      onClose?.({ runId, exitCode: code ?? 0 });
    });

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
