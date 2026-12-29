/**
 * Shared DOM Quota Extraction Script used by BOTH:
 * - Windows Antigravity Control Support (Electron isolated session BrowserWindow)
 * - Android 8+ Antigravity Control (standalone WebView quota tab)
 *
 * Extracts Gemini Weekly limit, Gemini 5h limit, Claude/GPT limits, Plan name,
 * signed-in Google email, and exact UTC reset timestamps from antigravity.google.com.
 */
export const QUOTA_DOM_EXTRACTOR_JS = `
(async () => {
  const EMAIL_REGEX = /[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}/g;
  const IGNORED = ['support@', 'noreply@', 'no-reply@', 'example.com', 'antigravity.google', 'google.com'];
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

  function isValidEmail(raw) {
    if (!raw || !raw.includes('@')) return false;
    const low = raw.toLowerCase().trim();
    return !IGNORED.some((ig) => low.includes(ig));
  }

  function collectDeepText(root) {
    const out = [];
    const walk = (node) => {
      if (!node) return;
      if (node.nodeType === 3) {
        const t = node.textContent && node.textContent.trim();
        if (t) out.push(t);
        return;
      }
      if (node.nodeType !== 1) return;
      const tag = node.tagName;
      if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT') return;
      if (node.shadowRoot) walk(node.shadowRoot);
      for (const c of node.childNodes) walk(c);
    };
    walk(root);
    return out.join('\\n');
  }

  function findDeep(pred, root = document.body) {
    const out = [];
    const walk = (node) => {
      if (!node || node.nodeType !== 1) return;
      if (pred(node)) out.push(node);
      if (node.shadowRoot) {
        for (const c of node.shadowRoot.children) walk(c);
      }
      for (const c of node.children) walk(c);
    };
    if (root) walk(root);
    return out;
  }

  function computeResetIso(resetText) {
    if (!resetText) return '';
    const dM = resetText.match(/(\\d+)\\s*(?:d|day|days)\\b/i);
    const hM = resetText.match(/(\\d+)\\s*(?:h|hr|hrs|hour|hours)\\b/i);
    const mM = resetText.match(/(\\d+)\\s*(?:m|min|mins|minute|minutes)\\b/i);
    const mins = ((dM ? +dM[1] : 0) * 24 + (hM ? +hM[1] : 0)) * 60 + (mM ? +mM[1] : 0);
    return mins > 0 ? new Date(Date.now() + mins * 60000).toISOString() : '';
  }

  function parseSection(text) {
    const lines = text.split(/\\r?\\n/).map((s) => s.trim()).filter(Boolean);
    const pick = (re) => {
      for (let i = 0; i < lines.length; i++) {
        if (!re.test(lines[i])) continue;
        const win = [lines[i]];
        for (let j = i + 1; j < Math.min(lines.length, i + 5); j++) {
          if (/^(Weekly limit|5h limit|Five Hour Limit|Gemini Models|Claude and GPT)/i.test(lines[j])) break;
          win.push(lines[j]);
        }
        const blk = win.join(' | ');
        const pctM = blk.match(/(\\d{1,3})\\s*%\\s*(?:left|remaining)?/i);
        const rstM = blk.match(/(Resets?\\s+in\\s+[^|]+|Refresh(?:es)?\\s+in\\s+[^|]+)/i);
        if (pctM) {
          const resetText = rstM ? rstM[1].trim() : '';
          return {
            percentLeft: Math.max(0, Math.min(100, parseInt(pctM[1], 10))),
            resetText,
            resetIso: computeResetIso(resetText),
          };
        }
      }
      return null;
    };
    return {
      weekly: pick(/Weekly\\s+limit/i),
      fiveH: pick(/(?:5h|5-hour|Five\\s+Hour)\\s+limit/i),
    };
  }

  function detectEmail() {
    const els = findDeep((el) => {
      const a = el.getAttribute('aria-label') || '';
      const t = el.getAttribute('title') || '';
      const de = el.getAttribute('data-email') || el.getAttribute('data-user-email') || '';
      return a.includes('@') || t.includes('@') || de.includes('@');
    });
    for (const el of els) {
      const s = (el.getAttribute('data-email') || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('title') || '');
      const m = s.match(EMAIL_REGEX) || [];
      for (const em of m) if (isValidEmail(em)) return em.trim();
    }
    return '';
  }

  function parseDom() {
    const href = window.location.href || '';
    if (/accounts\\.google\\.com/i.test(href)) {
      return { needsRelogin: true };
    }
    const raw = document.body ? collectDeepText(document.body) : '';
    if (!raw || !/Weekly\\s+limit|5h\\s+limit|Five\\s+Hour\\s+Limit/i.test(raw)) {
      return null;
    }
    const planM = raw.match(/Google AI (?:Ultra|Pro|Plus)|Team (?:Premium|Standard)|Gemini Enterprise/i);
    const gIdx = raw.search(/Gemini\\s+Models/i);
    const cIdx = raw.search(/Claude\\s+and\\s+GPT\\s+models/i);

    let gSec = { weekly: null, fiveH: null };
    let cSec = { weekly: null, fiveH: null };

    if (gIdx >= 0) {
      const gEnd = cIdx > gIdx ? cIdx : Math.min(raw.length, gIdx + 900);
      gSec = parseSection(raw.slice(gIdx, gEnd));
    } else {
      gSec = parseSection(raw);
    }
    if (cIdx >= 0) {
      cSec = parseSection(raw.slice(cIdx, Math.min(raw.length, cIdx + 900)));
    }

    if (!gSec.weekly && !gSec.fiveH) return null;
    return {
      needsRelogin: false,
      email: detectEmail(),
      plan: planM ? planM[0] : null,
      geminiWeekly: gSec.weekly,
      gemini5h: gSec.fiveH,
      claudeWeekly: cSec.weekly,
      claude5h: cSec.fiveH,
    };
  }

  const direct = parseDom();
  if (direct) return direct;

  // Try clicking the model selector -> View Usage popover just like the official extension
  const isVisible = (el) => {
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  };
  const btns = findDeep((el) => {
    if (!isVisible(el)) return false;
    const tag = (el.tagName || '').toUpperCase();
    const role = (el.getAttribute('role') || '').toLowerCase();
    if (tag !== 'BUTTON' && role !== 'button' && role !== 'combobox') return false;
    const txt = (el.innerText || el.textContent || '').trim();
    return txt.length > 0 && txt.length < 60 && /(Gemini\\s+(Neon|Carbon|Helium|Hydrogen|Argon)|Claude\\s+(Opus|Sonnet)|Orchestrator)/i.test(txt);
  });
  btns.sort((a, b) => b.getBoundingClientRect().top - a.getBoundingClientRect().top);

  if (btns[0]) {
    btns[0].click();
    await sleep(350);
    const items = findDeep((el) => isVisible(el) && /^View\\s+Usage$/i.test((el.innerText || el.textContent || '').trim()));
    const vu = items[items.length - 1];
    if (vu) {
      vu.dispatchEvent(new MouseEvent('mouseenter', { bubbles: true }));
      vu.click();
      for (let i = 0; i < 16; i++) {
        await sleep(180);
        const found = parseDom();
        if (found) {
          document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
          return found;
        }
      }
    }
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  }

  return parseDom() || { needsRelogin: /accounts\\.google\\.com/i.test(window.location.href || ''), notReady: true };
})()
`;
