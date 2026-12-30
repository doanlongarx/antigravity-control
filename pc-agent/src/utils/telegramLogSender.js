import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { LOGS_DIR } from '../config.js';
import { createLogger } from './logger.js';

const log = createLogger('TelegramLogs');

function pad2(n) {
  return String(n).padStart(2, '0');
}

function fileStamp() {
  const d = new Date();
  return `${d.getFullYear()}${pad2(d.getMonth() + 1)}${pad2(d.getDate())}-${pad2(d.getHours())}${pad2(d.getMinutes())}${pad2(d.getSeconds())}`;
}

export function readRecentPcLogs({ errorsOnly = false, maxLines = 250 } = {}) {
  try {
    if (!fs.existsSync(LOGS_DIR)) return { lines: [], errorCount: 0, warnCount: 0 };
    const files = fs
      .readdirSync(LOGS_DIR)
      .filter((f) => f.startsWith('agent-') && f.endsWith('.log'))
      .sort()
      .slice(-2);

    const allLines = [];
    for (const f of files) {
      const content = fs.readFileSync(path.join(LOGS_DIR, f), 'utf8');
      allLines.push(...content.split(/\r?\n/).filter(Boolean));
    }

    let errorCount = 0;
    let warnCount = 0;
    for (const l of allLines) {
      if (l.includes('[ERROR]') || /FATAL|Exception|CRASH/i.test(l)) errorCount++;
      else if (l.includes('[WARN]')) warnCount++;
    }

    const filtered = errorsOnly
      ? allLines.filter((l) => l.includes('[ERROR]') || l.includes('[WARN]') || /FATAL|Exception|CRASH/i.test(l))
      : allLines;

    return {
      lines: filtered.slice(-maxLines),
      errorCount,
      warnCount,
      totalPcLines: allLines.length,
    };
  } catch (err) {
    return { lines: [`[WARN] Không đọc được log PC: ${err.message}`], errorCount: 0, warnCount: 1, totalPcLines: 0 };
  }
}

export function loadDuoTelegramIntegration() {
  try {
    const appData = process.env.APPDATA || path.join(os.homedir(), 'AppData', 'Roaming');
    const p = path.join(appData, 'duo-windows', 'log-integrations.json');
    if (!fs.existsSync(p)) return null;
    const data = JSON.parse(fs.readFileSync(p, 'utf8'));
    return data?.telegram || null;
  } catch {
    return null;
  }
}

export function buildBundledErrorReport({
  deviceName = os.hostname(),
  appVersion = '1.17.1',
  androidLogText = '',
  androidDeviceName = '',
  androidErrorCount = 0,
  androidWarnCount = 0,
  errorsOnly = true,
  note = '',
} = {}) {
  const pcLogs = readRecentPcLogs({ errorsOnly, maxLines: 250 });
  const totalErrors = Number(androidErrorCount || 0) + pcLogs.errorCount;
  const totalWarns = Number(androidWarnCount || 0) + pcLogs.warnCount;
  const fileName = `antigravity-errors-${fileStamp()}.txt`;

  const sections = [
    '============================================================',
    `ANTIGRAVITY CONTROL & SUPPORT — BÁO CÁO GỘP LOG LỖI (v${appVersion})`,
    `Thời gian: ${new Date().toISOString()}`,
    `PC: ${deviceName} (${os.platform()} ${os.release()})`,
    androidDeviceName ? `Android: ${androidDeviceName}` : null,
    `Thống kê: ${totalErrors} lỗi | ${totalWarns} cảnh báo | Chế độ: ${errorsOnly ? 'Chỉ Lỗi & Cảnh báo' : 'Toàn bộ'}`,
    note ? `Ghi chú: ${note}` : null,
    '============================================================',
    '',
  ].filter((x) => x !== null);

  if (androidLogText && androidLogText.trim()) {
    sections.push('--- [1] LOG LỖI & CRASH TỪ ANDROID (ANTIGRAVITY CONTROL) ---');
    sections.push(androidLogText.trim());
    sections.push('');
  }

  sections.push(`--- [2] LOG TỪ WINDOWS PC (${deviceName} · ${pcLogs.lines.length} dòng) ---`);
  sections.push(pcLogs.lines.length ? pcLogs.lines.join('\n') : '(Không có lỗi nào trên PC)');
  sections.push('');

  const fullText = sections.join('\n');
  return {
    fileName,
    fullText,
    totalErrors,
    totalWarns,
    totalLines: fullText.split('\n').length,
  };
}

/**
 * Sends bundled diagnostic error logs (.txt) to Telegram using the best available path:
 * 1) Explicit Telegram Bot Token + Chat ID (request or config) -> Telegram Bot API sendDocument
 * 2) User's already-authenticated DUO Telegram Saved Messages (@tinhthanhhung) via local DUO Hub (:19840)
 * 3) Direct Bot Token stored inside DUO's `log-integrations.json`
 */
export async function sendBundledLogsToTelegram({
  config = {},
  botToken = '',
  chatId = '',
  androidLogText = '',
  androidDeviceName = '',
  androidErrorCount = 0,
  androidWarnCount = 0,
  errorsOnly = true,
  appVersion = '1.17.1',
  note = '',
} = {}) {
  const bundle = buildBundledErrorReport({
    deviceName: config.deviceName || os.hostname(),
    appVersion,
    androidLogText,
    androidDeviceName,
    androidErrorCount,
    androidWarnCount,
    errorsOnly,
    note,
  });

  // Always save a local backup report file
  const reportsDir = path.join(LOGS_DIR, 'reports');
  fs.mkdirSync(reportsDir, { recursive: true });
  const savedPath = path.join(reportsDir, bundle.fileName);
  fs.writeFileSync(savedPath, bundle.fullText, 'utf8');

  const duoTg = loadDuoTelegramIntegration();
  const resolvedToken = String(botToken || config.telegram?.botToken || duoTg?.botToken || '').trim();
  const resolvedChatId = String(chatId || config.telegram?.chatId || (duoTg?.botToken ? duoTg?.chatId : '') || '').trim();

  const caption = [
    `📋 Antigravity Control v${appVersion} — Gộp Log Lỗi`,
    `• Thiết bị: ${androidDeviceName ? `${androidDeviceName} + ` : ''}${config.deviceName || os.hostname()}`,
    `• Thống kê: ${bundle.totalErrors} lỗi | ${bundle.totalWarns} cảnh báo (${bundle.totalLines} dòng)`,
  ].join('\n');

  // Path 1: Direct Bot API sendDocument
  if (resolvedToken && resolvedChatId) {
    try {
      const form = new FormData();
      form.append('chat_id', resolvedChatId);
      form.append('caption', caption);
      form.append('document', new Blob([bundle.fullText], { type: 'text/plain; charset=utf-8' }), bundle.fileName);
      const res = await fetch(`https://api.telegram.org/bot${resolvedToken}/sendDocument`, {
        method: 'POST',
        body: form,
        signal: AbortSignal.timeout(20_000),
      });
      const json = await res.json();
      if (json?.ok) {
        log.info(`Đã gửi file gộp log lỗi ${bundle.fileName} về Telegram (${resolvedChatId})`);
        return {
          ok: true,
          method: 'bot_api',
          fileName: bundle.fileName,
          savedPath,
          sentTo: resolvedChatId,
          totalErrors: bundle.totalErrors,
          totalWarns: bundle.totalWarns,
        };
      }
      log.warn(`Telegram Bot API lỗi: ${json?.description || res.status}`);
    } catch (err) {
      log.warn(`Telegram Bot API lỗi: ${err.message}`);
    }
  }

  // Path 2: Forward straight to user's already-logged-in DUO Telegram Saved Messages (@tinhthanhhung) on localhost:19840!
  try {
    const res = await fetch('http://127.0.0.1:19840/api/logs/send-telegram', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        deviceName: androidDeviceName ? `Antigravity (${androidDeviceName} + ${config.deviceName || 'PC'})` : `Antigravity (${config.deviceName || 'PC'})`,
        os: 'android+windows',
        version: appVersion,
        logText: bundle.fullText,
        errorCount: bundle.totalErrors,
        warnCount: bundle.totalWarns,
      }),
      signal: AbortSignal.timeout(25_000),
    });
    const json = await res.json().catch(() => null);
    if (res.ok && json?.ok) {
      const sentTo = json.sentTo || (duoTg?.userName ? `@${duoTg.userName} (Saved Messages)` : 'Telegram Saved Messages');
      log.info(`Đã gửi file gộp log lỗi ${bundle.fileName} về Telegram (${sentTo}) qua DUO session!`);
      return {
        ok: true,
        method: 'duo_telegram_session',
        fileName: json.fileName || bundle.fileName,
        savedPath,
        sentTo,
        totalErrors: bundle.totalErrors,
        totalWarns: bundle.totalWarns,
      };
    }
  } catch (err) {
    log.warn(`Không gọi được DUO Telegram relay (:19840): ${err.message}`);
  }

  return {
    ok: false,
    fileName: bundle.fileName,
    savedPath,
    totalErrors: bundle.totalErrors,
    totalWarns: bundle.totalWarns,
    error: 'Chưa cấu hình Telegram Bot Token/Chat ID và DUO Windows (:19840) chưa mở. Đã lưu bản sao tại ' + savedPath,
  };
}
