import { execFile } from 'node:child_process';
import { createLogger } from '../utils/logger.js';

const log = createLogger('DesktopInjector');

function runPowerShell(script, timeoutMs = 10_000) {
  return new Promise((resolve) => {
    if (process.platform !== 'win32') {
      resolve({ ok: false, stdout: '', stderr: 'not_win32' });
      return;
    }
    execFile(
      'powershell.exe',
      ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-Command', script],
      { timeout: timeoutMs, windowsHide: true, maxBuffer: 2 * 1024 * 1024 },
      (err, stdout, stderr) => {
        resolve({
          ok: !err,
          stdout: (stdout || '').toString().trim(),
          stderr: (stderr || '').toString().trim(),
          error: err?.message || null,
        });
      }
    );
  });
}

function escapePsSingleQuoted(str) {
  return String(str || '').replace(/'/g, "''");
}

/**
 * Bridges remote prompts & 2-way selection updates directly into the user's open
 * official Google Antigravity Desktop ("Antigravity zin") window on Windows:
 *
 * 1) Documented `ConversationService` Connect HTTP+JSON API (when `ANTIGRAVITY_LS_ADDRESS`
 *    and `ANTIGRAVITY_CSRF_TOKEN` are explicitly provided in the environment or config).
 * 2) Standard Windows Desktop UI input automation (restores/focuses the user's open
 *    `Antigravity IDE` window, preserves clipboard, pastes UTF-8 text via Ctrl+V and
 *    submits Enter) so prompts appear right inside Antigravity zin's live chat panel
 *    and `NativeTranscriptWatcher` streams every step & completion back to Android.
 */
export class AntigravityDesktopInjector {
  constructor(config = {}, opts = {}) {
    this.config = config;
    this.lsAddress = opts.lsAddress || process.env.ANTIGRAVITY_LS_ADDRESS || '';
    this.csrfToken = opts.csrfToken || process.env.ANTIGRAVITY_CSRF_TOKEN || '';
    this.lastWindow = null;
    this.lastInjectedAtMs = 0;
    this.lastDraft = '';
    this.lastDraftUpdatedAtMs = 0;
    this.lastDraftProject = null;
    this.lastSelectionAtMs = 0;
    this.cachedWindowCheckMs = 0;
  }

  hasConversationServiceApi() {
    return Boolean(this.lsAddress && this.csrfToken);
  }

  isDirectInjectEnabled() {
    return this.config.desktopControl?.directDesktopInject !== false;
  }

  setLiveDraft({ text = '', project = null, updatedAtMs = Date.now() } = {}) {
    this.lastDraft = String(text || '').slice(0, 8000);
    this.lastDraftProject = project || null;
    this.lastDraftUpdatedAtMs = Math.round(Number(updatedAtMs) || Date.now());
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
    const now = Date.now();
    if (!force && now - this.cachedWindowCheckMs < 4000) {
      return this.lastWindow;
    }
    this.cachedWindowCheckMs = now;
    const ps = `
      $p = Get-Process | Where-Object {
        ($_.ProcessName -match '^Antigravity( IDE)?$') -and
        ($_.MainWindowHandle -ne 0) -and
        ($_.MainWindowTitle)
      } | Select-Object -First 1 -Property Id,ProcessName,MainWindowTitle
      if ($p) { $p | ConvertTo-Json -Compress }
    `;
    const res = await runPowerShell(ps, 5000);
    if (!res.ok || !res.stdout) {
      this.lastWindow = null;
      return null;
    }
    try {
      const parsed = JSON.parse(res.stdout);
      this.lastWindow = parsed?.Id ? {
        pid: Number(parsed.Id),
        processName: String(parsed.ProcessName || 'Antigravity IDE'),
        windowTitle: String(parsed.MainWindowTitle || ''),
      } : null;
      return this.lastWindow;
    } catch {
      this.lastWindow = null;
      return null;
    }
  }

  getStatusSync() {
    return {
      directDesktopInject: this.isDirectInjectEnabled(),
      hasConversationApi: this.hasConversationServiceApi(),
      nativeWindowOpen: Boolean(this.lastWindow),
      nativeWindowTitle: this.lastWindow?.windowTitle || null,
      nativePid: this.lastWindow?.pid || null,
      lastInjectedAtMs: this.lastInjectedAtMs,
      lastDraft: this.lastDraft,
      lastDraftUpdatedAtMs: this.lastDraftUpdatedAtMs,
      lastDraftProject: this.lastDraftProject,
    };
  }

  async getStatus({ force = false } = {}) {
    await this.findNativeWindow({ force });
    return this.getStatusSync();
  }

  /**
   * Injects a prompt into the official Antigravity Desktop app:
   * - Tries documented `ConversationService.CreateConversation` if configured and requested as new thread.
   * - Otherwise focuses the open `Antigravity IDE` window and pastes UTF-8 text into the active composer
   *   (preserving the user's clipboard) and submits with Enter.
   */
  async sendPromptToNative({ prompt, conversationTitle = '', model = '', autoSubmit = true, createNewViaApi = false } = {}) {
    const cleanPrompt = String(prompt || '').trim();
    if (!cleanPrompt) return { ok: false, error: 'empty_prompt' };

    // Adapter 1: Documented ConversationService HTTP+JSON API
    if (this.hasConversationServiceApi() && createNewViaApi) {
      const apiRes = await this.callConversationService('CreateConversation', {
        ...(conversationTitle ? { title: conversationTitle.slice(0, 80) } : {}),
        ...(model ? { model } : {}),
        prompt: [{ text: cleanPrompt }],
      });
      if (apiRes.ok) {
        this.lastInjectedAtMs = Date.now();
        this.lastDraft = '';
        log.info(`Đã gửi lệnh qua ConversationService API: "${cleanPrompt.slice(0, 60)}"`);
        return {
          ok: true,
          method: 'conversation_api',
          conversationId: apiRes.data?.conversation?.id || null,
        };
      }
    }

    // Adapter 2: Standard Windows Desktop UI paste into open Antigravity IDE window
    if (!this.isDirectInjectEnabled()) {
      return { ok: false, error: 'direct_inject_disabled' };
    }
    const win = await this.findNativeWindow({ force: true });
    if (!win) {
      return { ok: false, error: 'native_window_not_found' };
    }

    const promptB64 = Buffer.from(cleanPrompt, 'utf8').toString('base64');
    const submitFlag = autoSubmit ? '$true' : '$false';
    const ps = `
      Add-Type -AssemblyName System.Windows.Forms
      Add-Type -TypeDefinition @"
        using System;
        using System.Runtime.InteropServices;
        public class AgyWin32 {
          [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
          [DllImport("user32.dll")] public static extern bool ShowWindowAsync(IntPtr hWnd, int nCmdShow);
          [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr hWnd);
        }
"@ -ErrorAction SilentlyContinue
      $proc = Get-Process -Id ${win.pid} -ErrorAction Stop
      $hwnd = $proc.MainWindowHandle
      if ($hwnd -eq 0) { throw "no_window_handle" }
      if ([AgyWin32]::IsIconic($hwnd)) { [AgyWin32]::ShowWindowAsync($hwnd, 9) | Out-Null; Start-Sleep -Milliseconds 180 }
      [AgyWin32]::SetForegroundWindow($hwnd) | Out-Null
      Start-Sleep -Milliseconds 220

      $prevClip = $null
      try { if ([System.Windows.Forms.Clipboard]::ContainsText()) { $prevClip = [System.Windows.Forms.Clipboard]::GetText() } } catch {}
      $bytes = [Convert]::FromBase64String('${escapePsSingleQuoted(promptB64)}')
      $txt = [System.Text.Encoding]::UTF8.GetString($bytes)
      [System.Windows.Forms.Clipboard]::SetText($txt)
      Start-Sleep -Milliseconds 80
      [System.Windows.Forms.SendKeys]::SendWait("^v")
      if (${submitFlag}) {
        Start-Sleep -Milliseconds 120
        [System.Windows.Forms.SendKeys]::SendWait("{ENTER}")
      }
      Start-Sleep -Milliseconds 220
      try {
        if ($null -ne $prevClip) { [System.Windows.Forms.Clipboard]::SetText($prevClip) }
      } catch {}
      Write-Output "INJECT_OK"
    `;
    const res = await runPowerShell(ps, 12_000);
    if (res.ok && res.stdout.includes('INJECT_OK')) {
      this.lastInjectedAtMs = Date.now();
      this.lastDraft = '';
      log.info(`Đã nhập trực tiếp lệnh vào Antigravity zin (${win.windowTitle}): "${cleanPrompt.slice(0, 60)}"`);
      return {
        ok: true,
        method: 'desktop_ui_paste',
        windowTitle: win.windowTitle,
        pid: win.pid,
      };
    }

    log.warn(`Không thể nhập trực tiếp vào Antigravity zin: ${res.stderr || res.error || res.stdout}`);
    return { ok: false, error: res.stderr || res.error || 'inject_failed' };
  }

  /**
   * Attempts best-effort 2-way selection sync into Antigravity zin when Android switches
   * active conversation, project, or model (safe UI Automation lookup by exact visible text;
   * never clicks arbitrary screen coordinates).
   */
  async applySelectionToNativeUi(prefs = {}) {
    if (!this.isDirectInjectEnabled() || process.platform !== 'win32') {
      return { ok: false, skipped: true };
    }
    const targetTitle = String(prefs.activeConversationTitle || '').trim();
    const targetModelLabel = String(prefs.modelDisplayName || '').trim();
    if (!targetTitle && !targetModelLabel) {
      return { ok: false, skipped: true };
    }
    const now = Date.now();
    if (now - this.lastSelectionAtMs < 600) {
      return { ok: false, skipped: true, reason: 'debounced' };
    }
    this.lastSelectionAtMs = now;

    // If documented ConversationService API is present and we have conversationId, bring focus/metadata up
    if (this.hasConversationServiceApi() && prefs.activeConversationId) {
      const convId = String(prefs.activeConversationId).replace(/^native-/, '');
      await this.callConversationService('GetConversation', { conversationId: convId }).catch(() => {});
    }

    const win = await this.findNativeWindow();
    if (!win) return { ok: false, error: 'native_window_not_found' };

    const safeTitle = escapePsSingleQuoted(targetTitle.slice(0, 48));
    const safeModel = escapePsSingleQuoted(targetModelLabel.slice(0, 32));
    const ps = `
      Add-Type -AssemblyName UIAutomationClient -ErrorAction SilentlyContinue
      $root = [System.Windows.Automation.AutomationElement]::FromHandle([IntPtr]${win.pid > 0 ? `(Get-Process -Id ${win.pid}).MainWindowHandle` : '0'})
      $matched = @()
      if ($root -ne $null) {
        $all = $root.FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition)
        if ('${safeTitle}'.Length -ge 4) {
          foreach ($el in $all) {
            $nm = $el.Current.Name
            if ($nm -and $nm.IndexOf('${safeTitle}', [StringComparison]::OrdinalIgnoreCase) -ge 0) {
              $inv = $null
              if ($el.TryGetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern, [ref]$inv)) {
                $inv.Invoke()
                $matched += 'conversation'
                break
              }
            }
          }
        }
        if ('${safeModel}'.Length -ge 4) {
          foreach ($el in $all) {
            $nm = $el.Current.Name
            if ($nm -and $nm.IndexOf('${safeModel}', [StringComparison]::OrdinalIgnoreCase) -ge 0) {
              $matched += 'model_hint'
              break
            }
          }
        }
      }
      Write-Output ($matched -join ',')
    `;
    const res = await runPowerShell(ps, 6000);
    return { ok: res.ok, matched: res.stdout ? res.stdout.split(',').filter(Boolean) : [] };
  }
}
