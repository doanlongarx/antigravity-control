import fs from 'node:fs';
import path from 'node:path';
import { LOGS_DIR } from '../config.js';

function pad(n) {
  return String(n).padStart(2, '0');
}

function getLogFilePath() {
  const now = new Date();
  const day = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
  return path.join(LOGS_DIR, `agent-${day}.log`);
}

function writeLine(level, scope, message, meta) {
  const ts = new Date().toISOString();
  const suffix = meta !== undefined ? ` ${typeof meta === 'string' ? meta : JSON.stringify(meta)}` : '';
  const line = `[${ts}] [${level}] [${scope}] ${message}${suffix}`;

  if (level === 'ERROR') {
    console.error(line);
  } else if (level === 'WARN') {
    console.warn(line);
  } else {
    console.log(line);
  }

  try {
    fs.mkdirSync(LOGS_DIR, { recursive: true });
    fs.appendFileSync(getLogFilePath(), line + '\n', 'utf8');
  } catch {
    // Ignore file logging errors
  }
}

export function createLogger(scope) {
  return {
    info: (msg, meta) => writeLine('INFO', scope, msg, meta),
    warn: (msg, meta) => writeLine('WARN', scope, msg, meta),
    error: (msg, meta) => writeLine('ERROR', scope, msg, meta),
    debug: (msg, meta) => {
      if (process.env.DEBUG) writeLine('DEBUG', scope, msg, meta);
    },
  };
}
