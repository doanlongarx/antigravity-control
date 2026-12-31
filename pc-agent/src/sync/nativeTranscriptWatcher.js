import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { EventEmitter } from 'node:events';
import { createLogger } from '../utils/logger.js';

const log = createLogger('NativeMirror');

const DEFAULT_TAIL_BYTES = 768 * 1024; // Read last 768 KB max -> full replies without clipping
const MAX_TRACKED_SESSIONS = 32;
const MAX_MESSAGES_PER_SESSION = 40;
const MAX_ACTIVITIES_PER_SESSION = 28;
const FAST_POLL_MS = 300;   // Ultra-low-latency active transcript check (300ms)
const FULL_SCAN_MS = 2800;  // Full brain directory discovery every 2.8s
const WATCH_DEBOUNCE_MS = 50; // Near-instant push on fs.watch event (50ms)

function estimateTimestampFromAge(ageText, nowMs = Date.now()) {
  const m = String(ageText || '').trim().match(/^(\d+)([smhdw])$/i);
  if (!m) return nowMs;
  const n = Number(m[1]);
  const unit = m[2].toLowerCase();
  const mult = unit === 's' ? 1000
    : unit === 'm' ? 60_000
    : unit === 'h' ? 3_600_000
    : unit === 'd' ? 86_400_000
    : 7 * 86_400_000;
  return Math.max(0, nowMs - n * mult);
}

export function getDefaultBrainDir() {
  return path.join(os.homedir(), '.gemini', 'antigravity', 'brain');
}

function parseModelAndEffort(rawModel) {
  if (!rawModel || typeof rawModel !== 'string') {
    return { model: 'gemini-4-neon', effort: 'xhigh' };
  }
  const low = rawModel.trim().toLowerCase();
  const effortMatch = low.match(/-(xhigh|high|medium|low)$/);
  const effort = effortMatch ? effortMatch[1] : 'high';
  const model = effortMatch ? low.slice(0, -effortMatch[0].length) : low;
  return { model, effort };
}

function guessMimeFromExt(name) {
  const low = String(name || '').toLowerCase();
  if (low.endsWith('.jpg') || low.endsWith('.jpeg')) return 'image/jpeg';
  if (low.endsWith('.png')) return 'image/png';
  if (low.endsWith('.webp')) return 'image/webp';
  if (low.endsWith('.gif')) return 'image/gif';
  if (low.endsWith('.bmp')) return 'image/bmp';
  if (low.endsWith('.mp4') || low.endsWith('.m4v')) return 'video/mp4';
  if (low.endsWith('.webm')) return 'video/webm';
  if (low.endsWith('.mkv')) return 'video/x-matroska';
  if (low.endsWith('.mov')) return 'video/quicktime';
  if (low.endsWith('.mp3')) return 'audio/mpeg';
  if (low.endsWith('.wav')) return 'audio/wav';
  if (low.endsWith('.m4a') || low.endsWith('.aac')) return 'audio/mp4';
  if (low.endsWith('.ogg') || low.endsWith('.opus')) return 'audio/ogg';
  if (low.endsWith('.flac')) return 'audio/flac';
  if (low.endsWith('.pdf')) return 'application/pdf';
  if (low.endsWith('.apk')) return 'application/vnd.android.package-archive';
  if (low.endsWith('.zip')) return 'application/zip';
  if (low.endsWith('.txt') || low.endsWith('.log') || low.endsWith('.md')) return 'text/plain';
  if (low.endsWith('.json')) return 'application/json';
  return 'application/octet-stream';
}

function buildStructuredAttachments(mediaList, conversationId, brainDir) {
  if (!Array.isArray(mediaList) || !mediaList.length) return [];
  const normBrain = brainDir ? path.resolve(brainDir).replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase() : '';
  const out = [];
  for (const m of mediaList) {
    const rawUri = String(m?.uri || '').trim();
    if (!rawUri) continue;
    let fsPath = rawUri.replace(/^file:\/\/\//i, '');
    try { fsPath = decodeURIComponent(fsPath); } catch { /* keep raw */ }
    const normFs = fsPath.replace(/\\/g, '/');
    const name = basenameSafe(normFs);
    if (!name) continue;
    const rawMime = String(m?.mime_type || m?.mimeType || '').trim();
    const mimeType = (!rawMime || rawMime === 'application/octet-stream') ? guessMimeFromExt(name) : rawMime;
    const isImage = /^image\//i.test(mimeType) || /\.(png|jpe?g|webp|gif|bmp)$/i.test(name);

    let pcMediaPath = null;
    if (normBrain && normFs.toLowerCase().startsWith(normBrain + '/')) {
      pcMediaPath = normFs.slice(normBrain.length + 1);
    } else {
      const idx = normFs.toLowerCase().indexOf(`/${String(conversationId || '').toLowerCase()}/`);
      if (idx >= 0) {
        pcMediaPath = normFs.slice(idx + 1);
      }
    }

    out.push({
      name,
      mimeType,
      pcMediaPath,
      conversationId,
      isImage,
    });
  }
  return out;
}

function extractUserPrompt(rawContent) {
  if (!rawContent || typeof rawContent !== 'string') return '';
  const m = rawContent.match(/<USER_REQUEST>\s*([\s\S]*?)\s*<\/USER_REQUEST>/i);
  if (m) return m[1].trim();
  // Strip metadata blocks if tag wasn't present
  return rawContent
    .replace(/<ADDITIONAL_METADATA>[\s\S]*?<\/ADDITIONAL_METADATA>/gi, '')
    .replace(/<CONTEXT_SUMMARY>[\s\S]*?<\/CONTEXT_SUMMARY>/gi, '')
    .replace(/<SYSTEM_MESSAGE>[\s\S]*?<\/SYSTEM_MESSAGE>/gi, '')
    .trim();
}

function detectProjectFromText(text, watchRoots = []) {
  if (!text || typeof text !== 'string') return null;
  const normalizedRoots = (watchRoots || [])
    .filter(Boolean)
    .map((r) => path.resolve(r).replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase());

  const normText = text.replace(/\\/g, '/');
  for (const root of normalizedRoots) {
    const idx = normText.toLowerCase().indexOf(root + '/');
    if (idx >= 0) {
      const rest = normText.slice(idx + root.length + 1);
      const proj = rest.split(/[/\r\n"')\]]/)[0]?.trim();
      if (proj && !proj.startsWith('.') && proj.length <= 80) {
        return proj;
      }
    }
  }
  return null;
}

function basenameSafe(p) {
  if (!p || typeof p !== 'string') return '';
  const clean = unwrapJsonArg(p).replace(/\\/g, '/').replace(/\/+$/, '');
  return clean.split('/').pop() || clean;
}

function unwrapJsonArg(v) {
  if (v == null) return '';
  if (typeof v !== 'string') return String(v);
  const trimmed = v.trim();
  if (trimmed.startsWith('"') && trimmed.endsWith('"') && trimmed.length >= 2) {
    try {
      const parsed = JSON.parse(trimmed);
      if (typeof parsed === 'string') return parsed;
    } catch {
      // keep raw
    }
  }
  return trimmed;
}

function describeToolCall(tc) {
  const name = tc?.name || '';
  const args = tc?.args || {};
  switch (name) {
    case 'run_command': {
      const summary = unwrapJsonArg(args.toolSummary).trim();
      const cmdFull = unwrapJsonArg(args.CommandLine);
      if (summary) {
        const lowerFirst = summary.charAt(0).toLowerCase() + summary.slice(1);
        return {
          kind: 'command',
          summaryRaw: summary,
          label: `Ran ${lowerFirst}`,
          runningLabel: `Running ${lowerFirst}`,
          command: cmdFull.slice(0, 400),
          detail: cmdFull.slice(0, 320),
        };
      }
      const cmd = cmdFull.trim().slice(0, 52);
      return {
        kind: 'command',
        summaryRaw: cmd || 'command',
        label: `Ran ${cmd || 'command'}`,
        runningLabel: `Running ${cmd || 'command'}`,
        command: cmdFull.slice(0, 400),
        detail: cmdFull.slice(0, 320),
      };
    }
    case 'read_file': {
      const fullPath = unwrapJsonArg(args.Path || args.path);
      const base = basenameSafe(fullPath);
      return { kind: 'read', summaryRaw: base || 'file', label: `Analyzed ${base || 'file'}`, detail: fullPath };
    }
    case 'edit_file': {
      const fullPath = unwrapJsonArg(args.Path || args.path);
      const base = basenameSafe(fullPath);
      return { kind: 'edit', summaryRaw: base || 'file', label: `Edited ${base || 'file'}`, detail: fullPath };
    }
    case 'write_file': {
      const fullPath = unwrapJsonArg(args.Path || args.path);
      const base = basenameSafe(fullPath);
      const rawContent = unwrapJsonArg(args.Content || args.content || '');
      let lineCount = rawContent ? rawContent.split(/\r?\n/).length : 0;
      try {
        if (fullPath && fs.existsSync(fullPath) && fs.statSync(fullPath).isFile()) {
          const diskLines = fs.readFileSync(fullPath, 'utf8').split(/\r?\n/).length;
          if (diskLines > lineCount) lineCount = diskLines;
        }
      } catch { /* fallback to transcript lineCount */ }
      return { kind: 'write', summaryRaw: base || 'file', label: `Created ${base || 'file'}`, detail: fullPath, lineCount };
    }
    case 'search_web': {
      const q = unwrapJsonArg(args.query);
      return { kind: 'search', summaryRaw: q.slice(0, 48), label: `Searched web: ${q.slice(0, 48)}`, detail: q };
    }
    case 'invoke_subagent': {
      const role = unwrapJsonArg(args.Role || args.TypeName || 'subagent');
      const prompt = unwrapJsonArg(args.Prompt);
      return { kind: 'agent', summaryRaw: role, label: `Delegated to ${role}`, detail: prompt.slice(0, 200) };
    }
    case 'manage_task':
      return { kind: 'command', summaryRaw: `task (${unwrapJsonArg(args.Action) || 'status'})`, label: `Managed task (${unwrapJsonArg(args.Action) || 'status'})`, detail: unwrapJsonArg(args.TaskId) };
    default:
      return null;
  }
}

function readTailUtf8(filePath, maxBytes = DEFAULT_TAIL_BYTES) {
  const fd = fs.openSync(filePath, 'r');
  try {
    // fstatSync on an open handle forces Windows NTFS to flush real-time written length immediately
    const stat = fs.fstatSync(fd);
    if (stat.size <= 0) return { text: '', size: 0, mtimeMs: stat.mtimeMs };
    const start = Math.max(0, stat.size - maxBytes);
    const length = stat.size - start;
    const buf = Buffer.allocUnsafe(length);
    fs.readSync(fd, buf, 0, length, start);
    let text = buf.toString('utf8');
    if (start > 0) {
      const firstNl = text.indexOf('\n');
      if (firstNl >= 0) text = text.slice(firstNl + 1);
    }
    return { text, size: stat.size, mtimeMs: stat.mtimeMs };
  } finally {
    fs.closeSync(fd);
  }
}

/**
 * Parses official Antigravity `transcript.jsonl` into a compact, real-time `LiveNativeSession`
 * matching the official Antigravity Desktop visual representation (Steps checklist, collapsed Activity
 * summary rows like `Ran ... >`, Live Focus phrase, User/Assistant messages, and live Running state).
 */
export function parseTranscriptText(conversationId, text, options = {}) {
  const {
    deviceId = 'pc-local',
    deviceName = os.hostname(),
    watchRoots = [],
    brainDir = getDefaultBrainDir(),
    mtimeMs = Date.now(),
  } = options;

  const lines = String(text || '').split(/\r?\n/);
  const messages = [];
  let steps = [];
  let liveFocus = null;
  let model = 'gemini-4-neon';
  let effort = 'xhigh';
  let projectName = null;
  let lastUserTitle = null;
  let latestStepStatus = 'DONE';
  let latestType = '';
  let latestTsMs = mtimeMs;
  let runStartedAtMs = 0;
  let segmentStartedAtMs = 0;
  let currentTurnActivities = [];
  let pendingToolCalls = [];
  let pendingDispatchQueue = [];
  let turnFileChanges = new Map(); // normPath -> { name, path, additions, deletions, status }
  let currentTurnAssistantIndices = [];
  const activeBgTasks = new Map(); // taskId -> { id, summary, command, startedAtMs }
  let hasActiveToolCallsAfterContent = false;

  function buildTurnDiffPayload() {
    if (turnFileChanges.size === 0) return { diffSummary: null, changedFiles: [] };
    const changedFiles = Array.from(turnFileChanges.values()).slice(0, 40);
    const totalAdd = changedFiles.reduce((s, f) => s + (f.additions || 0), 0);
    const totalDel = changedFiles.reduce((s, f) => s + (f.deletions || 0), 0);
    const cnt = turnFileChanges.size;
    const noun = cnt === 1 ? 'file' : 'files';
    return {
      diffSummary: `${cnt} ${noun} changed +${totalAdd} -${totalDel} >`,
      changedFiles,
    };
  }

  function isNonWorkspaceScratchFile(cleanPath) {
    const low = String(cleanPath || '').replace(/\\/g, '/').toLowerCase();
    return (
      low.includes('/.gemini/antigravity/brain/') ||
      low.includes('/.system_generated/') ||
      low.includes('/appdata/local/temp/') ||
      low.includes('/scratch/') ||
      low.startsWith('/tmp/')
    );
  }

  function recordFileDelta(filePath, add, del, status = 'MODIFIED') {
    const cleanPath = String(filePath || '').trim().replace(/\\/g, '/');
    if (!cleanPath || isNonWorkspaceScratchFile(cleanPath)) return;
    const key = cleanPath.toLowerCase();
    const prev = turnFileChanges.get(key) || {
      name: basenameSafe(cleanPath),
      path: cleanPath,
      additions: 0,
      deletions: 0,
      status,
    };
    prev.additions += Math.max(0, Number(add) || 0);
    prev.deletions += Math.max(0, Number(del) || 0);
    if (status === 'ADDED' && prev.deletions === 0) prev.status = 'ADDED';
    turnFileChanges.set(key, prev);
  }

  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line || !line.startsWith('{')) continue;

    let entry;
    try {
      entry = JSON.parse(line);
    } catch {
      continue;
    }

    const tsMs = Math.round(entry.created_at ? Date.parse(entry.created_at) || mtimeMs : mtimeMs);
    latestTsMs = Math.max(latestTsMs, tsMs);
    latestStepStatus = entry.status || latestStepStatus;
    latestType = entry.type || latestType;

    if (entry.source === 'USER_EXPLICIT' && entry.type === 'USER_INPUT') {
      const prompt = extractUserPrompt(entry.content || '');
      const attachments = buildStructuredAttachments(entry.media, conversationId, brainDir);
      const mediaLabels = attachments.map((a) => a.name);
      const detectedProj = detectProjectFromText(entry.content || '', watchRoots);
      if (detectedProj) projectName = detectedProj;

      if (prompt || attachments.length > 0) {
        if (!lastUserTitle || prompt) {
          const titleSeed = prompt || (attachments[0]?.isImage ? `Ảnh: ${attachments[0].name}` : `Tệp: ${attachments[0]?.name || ''}`);
          lastUserTitle = titleSeed.split(/\r?\n/)[0].slice(0, 68);
        }
        messages.push({
          id: `u-${entry.step_index ?? messages.length}-${messages.length}`,
          role: 'user',
          text: prompt.slice(0, 16000),
          timestampMs: tsMs,
          toolCalls: [],
          attachmentLabels: mediaLabels,
          attachments,
        });
        // Reset per-turn activity tracking on new user prompt
        currentTurnActivities = [];
        pendingToolCalls = [];
        pendingDispatchQueue = [];
        turnFileChanges = new Map();
        currentTurnAssistantIndices = [];
        runStartedAtMs = tsMs;
        segmentStartedAtMs = tsMs;
        hasActiveToolCallsAfterContent = true;
      }
      continue;
    }

    if (entry.type === 'SYSTEM_MESSAGE' && typeof entry.content === 'string') {
      const sysText = entry.content;
      const doneMatch = sysText.match(/Task id\s+"([^"]+)"\s+(finished with result|was canceled)/i);
      if (doneMatch) {
        const tid = doneMatch[1];
        const wasCanceled = /canceled/i.test(doneMatch[2]);
        const bg = activeBgTasks.get(tid);
        activeBgTasks.delete(tid);
        const exitMatch = sysText.match(/Command exited with code\s+(-?\d+)/i);
        const exitCode = exitMatch ? Number(exitMatch[1]) : null;
        const outMatch = sysText.match(/Command output:\s*([\s\S]*?)(?:\nLog:|$)/i);
        const cliOut = outMatch ? outMatch[1].trim().slice(0, 1200) : '';
        const summary = bg?.summary || `Task ${tid.split('/').pop() || tid}`;
        const finishedAct = {
          id: `bgdone-${entry.step_index ?? currentTurnActivities.length}`,
          kind: 'task_finished',
          label: wasCanceled ? `${summary} canceled` : `${summary} finished`,
          status: (exitCode !== null && exitCode !== 0) ? 'error' : 'done',
          detail: bg?.command || '',
          command: bg?.command || '',
          exitCode,
          cliOutput: cliOut,
        };
        currentTurnActivities.push(finishedAct);
        pendingToolCalls.push({
          id: finishedAct.id,
          name: 'run_command',
          kind: 'command',
          summary: finishedAct.label,
          command: bg?.command || '',
          output: cliOut || bg?.command || '',
          exitCode,
          status: finishedAct.status,
        });
      }
      if (!segmentStartedAtMs) segmentStartedAtMs = tsMs;
      continue;
    }

    if (entry.source === 'MODEL' && entry.type === 'PLANNER_RESPONSE') {
      if (!segmentStartedAtMs) segmentStartedAtMs = tsMs;
      if (!runStartedAtMs) runStartedAtMs = tsMs;

      if (entry.model) {
        const parsed = parseModelAndEffort(entry.model);
        model = parsed.model;
        effort = parsed.effort;
      }

      if (entry.thinking && typeof entry.thinking === 'string' && entry.thinking.trim()) {
        const firstSentence = entry.thinking.trim().split(/\r?\n/)[0].slice(0, 140);
        currentTurnActivities.push({
          id: `th-${entry.step_index ?? currentTurnActivities.length}`,
          kind: 'thinking',
          label: 'Thought for a moment',
          status: 'done',
          detail: firstSentence,
        });
      }

      pendingDispatchQueue = [];
      const calls = Array.isArray(entry.tool_calls) ? entry.tool_calls : [];
      for (let idx = 0; idx < calls.length; idx++) {
        const tc = calls[idx];
        const tcName = tc?.name || '';
        const args = tc?.args || {};

        // Detect project from file paths in tool args
        if (!projectName) {
          const pathArg = unwrapJsonArg(args.Path || args.path || args.CommandLine || '');
          const pFound = detectProjectFromText(pathArg, watchRoots);
          if (pFound) projectName = pFound;
        }

        if (tcName === 'update_steps' && args.steps) {
          try {
            const rawSteps = typeof args.steps === 'string' ? unwrapJsonArg(args.steps) : args.steps;
            const parsedSteps = typeof rawSteps === 'string' ? JSON.parse(rawSteps) : rawSteps;
            if (Array.isArray(parsedSteps)) {
              steps = parsedSteps.map((s) => {
                const st = String(s.status || 'pending').toLowerCase();
                return {
                  title: String(s.title || ''),
                  status: st,
                  done: st === 'done',
                  active: st === 'in_progress',
                };
              });
            }
          } catch {
            // ignore malformed steps JSON
          }
          pendingDispatchQueue.push(null);
          continue;
        }

        if (tcName === 'update_focus' && args.focus) {
          liveFocus = unwrapJsonArg(args.focus).trim();
          pendingDispatchQueue.push(null);
          continue;
        }

        const desc = describeToolCall(tc);
        if (desc) {
          const act = {
            id: `act-${entry.step_index ?? 0}-${idx}`,
            kind: desc.kind,
            label: desc.label,
            status: 'done',
            detail: desc.detail,
            command: desc.command || '',
            exitCode: null,
            cliOutput: '',
          };
          const tcRec = {
            id: act.id,
            name: tcName,
            kind: desc.kind,
            summary: desc.label,
            command: desc.command || '',
            output: desc.detail,
            exitCode: null,
            status: 'done',
          };
          currentTurnActivities.push(act);
          pendingToolCalls.push(tcRec);
          pendingDispatchQueue.push({
            name: tcName,
            desc,
            act,
            tcRec,
            tsMs,
          });
        } else {
          pendingDispatchQueue.push(null);
        }
      }

      const contentText = typeof entry.content === 'string' ? entry.content.trim() : '';
      if (contentText) {
        const workedMs = segmentStartedAtMs > 0 ? Math.max(1000, tsMs - segmentStartedAtMs) : 0;
        const stepsDone = steps.filter((s) => s.done).length;
        const stepsTotal = steps.length;
        // Move turn's cumulative "N files changed +add -del" badge onto the latest assistant message of this turn
        for (const prevIdx of currentTurnAssistantIndices) {
          if (messages[prevIdx]) {
            messages[prevIdx].diffSummary = null;
            messages[prevIdx].changedFiles = [];
          }
        }
        const { diffSummary, changedFiles } = buildTurnDiffPayload();
        const msgIdx = messages.length;
        messages.push({
          id: `a-${entry.step_index ?? messages.length}-${messages.length}`,
          role: 'assistant',
          text: contentText.slice(0, 32000),
          timestampMs: tsMs,
          workedDurationMs: workedMs,
          stepsDone,
          stepsTotal,
          diffSummary,
          changedFiles,
          toolCalls: pendingToolCalls.slice(-16),
          attachmentLabels: [],
        });
        currentTurnAssistantIndices.push(msgIdx);
        pendingToolCalls = [];
        segmentStartedAtMs = 0;
      }

      // If this planner response had tool calls, the turn is still working; if it had ONLY content (no tool calls), the turn finished!
      hasActiveToolCallsAfterContent = calls.length > 0;
      if (!hasActiveToolCallsAfterContent) {
        // Turn completed cleanly — clear focus if all steps are done
        if (steps.length > 0 && steps.every((s) => s.done)) {
          liveFocus = null;
        }
      }
      continue;
    }

    if (entry.type === 'GENERIC') {
      const dispatched = pendingDispatchQueue.length > 0 ? pendingDispatchQueue.shift() : null;
      const rawOut = typeof entry.content === 'string' ? entry.content.trim() : '';
      const exitCode = Number.isFinite(Number(entry.exit_code)) ? Number(entry.exit_code) : null;

      if (dispatched && dispatched.act && dispatched.tcRec) {
        const { desc, act, tcRec } = dispatched;
        if (entry.status === 'RUNNING') {
          act.status = 'running';
          tcRec.status = 'running';
          if (desc.runningLabel) {
            act.label = desc.runningLabel;
            tcRec.summary = desc.runningLabel;
          }
        } else {
          const isErr = exitCode !== null && exitCode !== 0;
          act.status = isErr ? 'error' : 'done';
          tcRec.status = act.status;
          act.label = desc.label;
          tcRec.summary = desc.label;
        }
        if (exitCode !== null) {
          act.exitCode = exitCode;
          tcRec.exitCode = exitCode;
        }
        if (rawOut) {
          const trimmedOut = rawOut.slice(0, 1200);
          act.cliOutput = trimmedOut;
          tcRec.output = trimmedOut;
        }

        // Parse exact edit_file line deltas: "Applied 5 edits ... in d:\...\File.kt (+117/-5 lines)."
        const editDeltaMatch = rawOut.match(/(?:in|file)\s+([^\r\n(]+?)(?:\s+starting at line \d+)?\s*\(\+(\d+)\/-(\d+)\s+lines?\)/i);
        if (editDeltaMatch) {
          recordFileDelta(editDeltaMatch[1], Number(editDeltaMatch[2]), Number(editDeltaMatch[3]), 'MODIFIED');
        } else if (dispatched.name === 'write_file' && entry.status !== 'RUNNING' && act.status === 'done') {
          const addedLines = desc.lineCount || 1;
          recordFileDelta(desc.detail, addedLines, 0, 'ADDED');
        }

        // Detect background task launch ("Tool is running as a background task with task id: ...")
        const bgMatch = rawOut.match(/background task with task id:\s*([^\r\n]+)/i);
        if (bgMatch) {
          const tid = bgMatch[1].trim();
          activeBgTasks.set(tid, {
            id: tid,
            summary: desc.summaryRaw || desc.label,
            command: desc.command || '',
            startedAtMs: tsMs,
          });
        }
      } else if (entry.status === 'RUNNING' && currentTurnActivities.length > 0) {
        const lastAct = currentTurnActivities[currentTurnActivities.length - 1];
        lastAct.status = 'running';
        if (lastAct.kind === 'command' && lastAct.label.startsWith('Ran ')) {
          lastAct.label = 'Running ' + lastAct.label.slice(4);
        }
      }
    }
  }

  const ageMs = Date.now() - latestTsMs;
  const hasInProgressStep = steps.some((s) => s.active || s.status === 'in_progress');
  const isRunning =
    latestStepStatus === 'RUNNING' ||
    (hasActiveToolCallsAfterContent && ageMs < 90_000) ||
    (hasInProgressStep && ageMs < 180_000);

  // If not running anymore, make sure no activity stays marked 'running'
  const finalActivities = currentTurnActivities.slice(-MAX_ACTIVITIES_PER_SESSION).map((a) => ({
    ...a,
    status: isRunning ? a.status : (a.status === 'running' ? 'done' : a.status),
  }));

  const finalSteps = isRunning
    ? steps
    : steps.map((s) => (s.active ? { ...s, active: false } : s));

  // Prune stale background tasks (> 25 min old) when session is idle
  const nowCheck = Date.now();
  const runningTasks = Array.from(activeBgTasks.values())
    .filter((t) => (nowCheck - (t.startedAtMs || 0)) < 25 * 60_000)
    .slice(-6);

  const title = lastUserTitle || `Antigravity PC · ${conversationId.slice(0, 8)}`;

  // Compute precise Antigravity Zin Agent Phase for Android's live composer status pill
  let agentPhase = 'ready';
  if (isRunning) {
    const lastAct = finalActivities.length > 0 ? finalActivities[finalActivities.length - 1] : null;
    const focusLow = String(liveFocus || '').toLowerCase();
    if (
      focusLow.includes('plan') ||
      focusLow.includes('kế hoạch') ||
      focusLow.includes('thiết kế') ||
      (lastAct?.kind === 'write' && /plan/i.test(lastAct.label || ''))
    ) {
      agentPhase = 'planning';
    } else if (
      lastAct?.status === 'running' &&
      ['command', 'edit', 'write', 'read', 'search', 'tool', 'agent'].includes(lastAct.kind)
    ) {
      agentPhase = 'executing';
    } else if (lastAct?.kind === 'thinking' || focusLow.includes('think') || focusLow.includes('suy nghĩ') || focusLow.includes('phân tích') || !lastAct) {
      agentPhase = 'thinking';
    } else {
      agentPhase = 'executing';
    }
  }

  return {
    id: `native-${conversationId}`,
    nativeConversationId: conversationId,
    title,
    projectName,
    deviceId,
    deviceLabel: `${deviceName} · Antigravity PC`,
    model,
    effort,
    permissionPreset: 'TURBO',
    status: isRunning ? 'RUNNING' : 'IDLE',
    agentPhase,
    pinned: false,
    archived: false,
    updatedAtMs: Math.round(latestTsMs),
    runStartedAtMs: isRunning ? Math.round(runStartedAtMs || latestTsMs) : 0,
    serverNowMs: Date.now(),
    liveFocus: isRunning ? liveFocus : null,
    isLiveNative: true,
    sourceKind: 'pc_native',
    steps: finalSteps,
    activities: finalActivities,
    runningTasks,
    messages: messages.slice(-MAX_MESSAGES_PER_SESSION),
  };
}

export class NativeTranscriptWatcher extends EventEmitter {
  constructor(config, { brainDir = null } = {}) {
    super();
    this.config = config;
    this.brainDir = brainDir || getDefaultBrainDir();
    this.sessions = new Map(); // nativeConversationId -> { session, mtimeMs, size }
    this.sidebarMap = new Map(); // nativeConversationId -> { conversationId, title, pinned, order, ageText, isActive }
    this.latestUiFileChanges = [];
    this.dirWatcher = null;
    this.pollTimer = null;
    this.fastPollTimer = null;
    this.debounceTimers = new Map();
    this.hotConvIds = new Set();
  }

  decorateWithSidebar(session) {
    if (!session) return session;
    const meta = this.sidebarMap.get(session.nativeConversationId);
    if (!meta) {
      return {
        ...session,
        sidebarOrder: session.sidebarOrder ?? 9999,
        ageLabel: session.ageLabel ?? null,
        isSidebarActive: false,
      };
    }
    return {
      ...session,
      title: meta.title || session.title,
      pinned: Boolean(meta.pinned),
      sidebarOrder: Number.isFinite(Number(meta.order)) ? Number(meta.order) : 9999,
      ageLabel: meta.ageText || null,
      isSidebarActive: Boolean(meta.isActive),
    };
  }

  applySidebarMetadata(sidebarItems = []) {
    if (!Array.isArray(sidebarItems) || sidebarItems.length === 0) return this.listSessions();
    this.sidebarMap.clear();
    const now = Date.now();
    for (let i = 0; i < sidebarItems.length; i++) {
      const it = sidebarItems[i];
      const cid = String(it?.conversationId || '').replace(/^native-/, '').trim();
      if (!cid) continue;
      const meta = {
        conversationId: cid,
        title: String(it.title || '').trim(),
        pinned: Boolean(it.pinned),
        order: Number.isFinite(Number(it.order)) ? Number(it.order) : i,
        ageText: String(it.ageText || '').trim(),
        isActive: Boolean(it.isActive),
      };
      this.sidebarMap.set(cid, meta);
    }

    // Ensure every sidebar item exists in sessions map (load transcript if present, else clean stub)
    for (const [cid, meta] of this.sidebarMap.entries()) {
      const existing = this.sessions.get(cid);
      if (existing) {
        existing.session = this.decorateWithSidebar(existing.session);
      } else {
        const loaded = this.refreshConversation(cid, false);
        if (!loaded) {
          const stub = {
            id: `native-${cid}`,
            nativeConversationId: cid,
            title: meta.title || `Antigravity PC · ${cid.slice(0, 8)}`,
            projectName: null,
            deviceId: this.config?.deviceId || 'pc-local',
            deviceLabel: `${this.config?.deviceName || os.hostname()} · Antigravity PC`,
            model: this.config?.livePrefs?.defaultModel || 'gemini-4-neon',
            effort: this.config?.livePrefs?.defaultEffort || 'high',
            permissionPreset: this.config?.livePrefs?.permissionPreset || 'TURBO',
            status: 'IDLE',
            pinned: meta.pinned,
            archived: false,
            updatedAtMs: Math.round(estimateTimestampFromAge(meta.ageText, now)),
            runStartedAtMs: 0,
            liveFocus: null,
            isLiveNative: true,
            sourceKind: 'pc_native',
            sidebarOrder: meta.order,
            ageLabel: meta.ageText || null,
            isSidebarActive: meta.isActive,
            steps: [],
            activities: [],
            messages: [],
          };
          this.sessions.set(cid, { session: stub, size: 0, mtimeMs: stub.updatedAtMs });
        }
      }
    }

    // Clear stale pinned/order flags on any non-sidebar sessions
    for (const [cid, entry] of this.sessions.entries()) {
      if (!this.sidebarMap.has(cid)) {
        entry.session = {
          ...entry.session,
          pinned: false,
          sidebarOrder: 9999,
          isSidebarActive: false,
        };
      }
    }

    const list = this.listSessions();
    this.emit('sidebarUpdated', list);
    return list;
  }

  start() {
    if (!fs.existsSync(this.brainDir)) {
      log.info(`Thư mục Antigravity brain chưa tồn tại (${this.brainDir}) — sẽ tự theo dõi khi có.`);
    }

    this.scanAll({ emitChanges: false });

    try {
      if (fs.existsSync(this.brainDir)) {
        this.dirWatcher = fs.watch(this.brainDir, { recursive: true }, (_eventType, filename) => {
          if (!filename) return;
          const norm = String(filename).replace(/\\/g, '/');
          if (!norm.endsWith('transcript.jsonl')) return;
          const convId = norm.split('/')[0];
          if (!convId || convId === 'tempmediaStorage') return;
          this.scheduleRefresh(convId);
        });
        this.dirWatcher.on('error', () => {
          // Fallback polling continues safely
        });
      }
    } catch {
      // Fallback polling continues safely
    }

    // Fast 300ms probe of the active / top 3 hot conversations (instant NTFS fstat byte check)
    this.fastPollTimer = setInterval(() => {
      this.pollHotConversations();
    }, FAST_POLL_MS);

    // Full directory scan every 2.8s for newly created conversations
    this.pollTimer = setInterval(() => {
      this.scanAll({ emitChanges: true });
    }, FULL_SCAN_MS);
  }

  stop() {
    if (this.fastPollTimer) {
      clearInterval(this.fastPollTimer);
      this.fastPollTimer = null;
    }
    if (this.pollTimer) {
      clearInterval(this.pollTimer);
      this.pollTimer = null;
    }
    if (this.dirWatcher) {
      try {
        this.dirWatcher.close();
      } catch {
        // ignore
      }
      this.dirWatcher = null;
    }
    for (const t of this.debounceTimers.values()) clearTimeout(t);
    this.debounceTimers.clear();
  }

  markHotConversation(convId) {
    const clean = String(convId || '').replace(/^native-/, '').trim();
    if (!clean) return;
    this.hotConvIds.add(clean);
    if (this.hotConvIds.size > 6) {
      const first = this.hotConvIds.values().next().value;
      if (first) this.hotConvIds.delete(first);
    }
  }

  pollHotConversations() {
    const targets = new Set(this.hotConvIds);
    // Always include active sidebar conversation, any RUNNING session, and top 2 most recently updated sessions
    const ordered = Array.from(this.sessions.entries())
      .sort((a, b) => (b[1].mtimeMs || 0) - (a[1].mtimeMs || 0));
    for (let i = 0; i < Math.min(2, ordered.length); i++) {
      targets.add(ordered[i][0]);
    }
    for (const [cid, entry] of this.sessions.entries()) {
      if (entry.session?.status === 'RUNNING' || entry.session?.isSidebarActive) {
        targets.add(cid);
      }
    }
    for (const cid of targets) {
      const transcriptPath = path.join(this.brainDir, cid, '.system_generated', 'logs', 'transcript.jsonl');
      let fd = null;
      try {
        fd = fs.openSync(transcriptPath, 'r');
        const st = fs.fstatSync(fd);
        const prev = this.sessions.get(cid);
        const runningExpired = prev?.session?.status === 'RUNNING' && (Date.now() - (prev.session.updatedAtMs || 0)) > 95_000;
        if (!prev || prev.size !== st.size || prev.mtimeMs !== st.mtimeMs || runningExpired) {
          fs.closeSync(fd);
          fd = null;
          this.refreshConversation(cid, true);
        }
      } catch {
        // file may not exist yet
      } finally {
        if (fd !== null) {
          try { fs.closeSync(fd); } catch { /* ignore */ }
        }
      }
    }
  }

  scheduleRefresh(convId) {
    this.markHotConversation(convId);
    if (this.debounceTimers.has(convId)) return;
    const t = setTimeout(() => {
      this.debounceTimers.delete(convId);
      this.refreshConversation(convId, true);
    }, WATCH_DEBOUNCE_MS);
    this.debounceTimers.set(convId, t);
  }

  findRecentTranscripts() {
    if (!fs.existsSync(this.brainDir)) return [];
    let dirs = [];
    try {
      dirs = fs.readdirSync(this.brainDir, { withFileTypes: true });
    } catch {
      return [];
    }

    const candidates = [];
    for (const d of dirs) {
      if (!d.isDirectory()) continue;
      if (d.name === 'tempmediaStorage' || d.name.startsWith('.')) continue;
      const transcriptPath = path.join(this.brainDir, d.name, '.system_generated', 'logs', 'transcript.jsonl');
      try {
        const st = fs.statSync(transcriptPath);
        if (st.size > 0) {
          candidates.push({ convId: d.name, transcriptPath, mtimeMs: st.mtimeMs, size: st.size });
        }
      } catch {
        // no transcript yet
      }
    }

    candidates.sort((a, b) => b.mtimeMs - a.mtimeMs);
    return candidates.slice(0, MAX_TRACKED_SESSIONS);
  }

  scanAll({ emitChanges = true } = {}) {
    const recent = this.findRecentTranscripts();
    for (const item of recent) {
      const prev = this.sessions.get(item.convId);
      if (prev && prev.size === item.size && prev.mtimeMs === item.mtimeMs) {
        // Re-check running timeout even if file hasn't grown recently
        if (prev.session.status === 'RUNNING' && Date.now() - prev.session.updatedAtMs > 95_000) {
          this.refreshConversation(item.convId, emitChanges);
        }
        continue;
      }
      this.refreshConversation(item.convId, emitChanges);
    }
  }

  refreshConversation(convId, emitChange = true) {
    const transcriptPath = path.join(this.brainDir, convId, '.system_generated', 'logs', 'transcript.jsonl');
    if (!fs.existsSync(transcriptPath)) return null;

    try {
      const { text, size, mtimeMs } = readTailUtf8(transcriptPath);
      const session = parseTranscriptText(convId, text, {
        deviceId: this.config?.deviceId || 'pc-local',
        deviceName: this.config?.deviceName || os.hostname(),
        watchRoots: this.config?.watchRoots || [],
        brainDir: this.brainDir,
        mtimeMs,
      });

      // Skip tiny subagent/empty transcripts unless explicitly listed in official Antigravity sidebar
      if (session.messages.length === 0 && session.steps.length === 0 && !this.sidebarMap.has(convId)) return null;

      const decorated = this.decorateWithSidebar(session);
      const prev = this.sessions.get(convId);
      const lastMsgLen = decorated.messages.length ? String(decorated.messages[decorated.messages.length - 1].text || '').length : 0;
      const prevLastMsgLen = prev?.session?.messages?.length ? String(prev.session.messages[prev.session.messages.length - 1].text || '').length : 0;
      const prevSig = prev ? `${prev.size}:${prev.session.status}:${prev.session.agentPhase}:${prev.session.liveFocus}:${prev.session.steps.length}:${prev.session.activities?.length || 0}:${prev.session.messages.length}:${prevLastMsgLen}:${prev.session.pinned}:${prev.session.title}` : '';
      const nextSig = `${size}:${decorated.status}:${decorated.agentPhase}:${decorated.liveFocus}:${decorated.steps.length}:${decorated.activities?.length || 0}:${decorated.messages.length}:${lastMsgLen}:${decorated.pinned}:${decorated.title}`;

      this.sessions.set(convId, { session: decorated, size, mtimeMs });

      if (emitChange && prevSig !== nextSig) {
        this.emit('sessionUpdated', decorated);
      }
      return decorated;
    } catch {
      return null;
    }
  }

  listSessions({ compact = false } = {}) {
    const all = Array.from(this.sessions.values()).map((x) => this.decorateWithSidebar(x.session));
    const sorted = this.sidebarMap.size > 0
      ? all
          .filter((s) => this.sidebarMap.has(s.nativeConversationId) || s.status === 'RUNNING')
          .sort((a, b) => {
            if (Boolean(a.pinned) !== Boolean(b.pinned)) return a.pinned ? -1 : 1;
            const oa = Number.isFinite(Number(a.sidebarOrder)) ? Number(a.sidebarOrder) : 9999;
            const ob = Number.isFinite(Number(b.sidebarOrder)) ? Number(b.sidebarOrder) : 9999;
            if (oa !== ob) return oa - ob;
            return (b.updatedAtMs || 0) - (a.updatedAtMs || 0);
          })
      : all.sort((a, b) => (b.updatedAtMs || 0) - (a.updatedAtMs || 0));

    if (!compact) return sorted;
    // Compact wire snapshot: full messages for RUNNING / active / top-2 sessions, lightweight metadata for older ones!
    return sorted.map((s, idx) => {
      if (idx < 2 || s.status === 'RUNNING' || s.isSidebarActive) return s;
      return {
        ...s,
        messages: [],
        steps: s.steps?.slice(0, 6) || [],
        activities: [],
      };
    });
  }

  applyUiFileChangeSummaries(summaries) {
    if (!Array.isArray(summaries) || summaries.length === 0) return;
    this.latestUiFileChanges = summaries;
    // Mirror Antigravity Zin's exact rendered "N files changed +add -del" onto the active session's latest badge!
    const activeEntry = Array.from(this.sessions.values())
      .map((x) => this.decorateWithSidebar(x.session))
      .find((s) => s.isSidebarActive || s.status === 'RUNNING');
    if (!activeEntry || !Array.isArray(activeEntry.messages) || activeEntry.messages.length === 0) return;
    const latestSummary = summaries[summaries.length - 1];
    if (!latestSummary || !Number.isFinite(Number(latestSummary.count))) return;
    const noun = latestSummary.count === 1 ? 'file' : 'files';
    const exactBadge = `${latestSummary.count} ${noun} changed +${latestSummary.additions} -${latestSummary.deletions} >`;
    let changed = false;
    for (let i = activeEntry.messages.length - 1; i >= 0; i--) {
      const m = activeEntry.messages[i];
      if (m.role === 'assistant' && m.diffSummary) {
        if (m.diffSummary !== exactBadge) {
          m.diffSummary = exactBadge;
          changed = true;
        }
        break;
      }
    }
    if (changed) {
      this.emit('sessionUpdated', activeEntry);
    }
  }

  getSession(idOrConvId) {
    const clean = String(idOrConvId || '').replace(/^native-/, '');
    return this.sessions.get(clean)?.session || null;
  }
}
