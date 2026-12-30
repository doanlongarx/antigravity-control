import fs from 'node:fs';
import path from 'node:path';
import { execFile } from 'node:child_process';
import { APP_DATA_DIR } from '../config.js';
import { createLogger } from '../utils/logger.js';

const log = createLogger('ModelCatalog');

export const MODEL_CATALOG_PATH = path.join(APP_DATA_DIR, 'model-catalog.json');

const EFFORT_ORDER = ['low', 'medium', 'high', 'xhigh'];
const EFFORT_LABELS = {
  low: 'Low',
  medium: 'Medium',
  high: 'High',
  xhigh: 'Extra High',
};

/**
 * Verified current Antigravity catalog (2026-12-29) used as instant offline baseline
 * and automatically superseded by live `agy models` + `https://antigravity.google/docs/models.md`.
 */
export function defaultModelCatalog() {
  return [
    {
      id: 'gemini-4-neon',
      displayName: 'Gemini Neon',
      provider: 'gemini',
      isNew: true,
      defaultEffort: 'xhigh',
      supportedEfforts: ['low', 'medium', 'high', 'xhigh'],
      variantIds: {
        low: 'gemini-4-neon-low',
        medium: 'gemini-4-neon-medium',
        high: 'gemini-4-neon-high',
        xhigh: 'gemini-4-neon-xhigh',
      },
      cloudApiTier: 'pro',
    },
    {
      id: 'gemini-4-carbon',
      displayName: 'Gemini Carbon',
      provider: 'gemini',
      isNew: false,
      defaultEffort: 'medium',
      supportedEfforts: ['low', 'medium', 'high'],
      variantIds: {
        low: 'gemini-4-carbon-low',
        medium: 'gemini-4-carbon-medium',
        high: 'gemini-4-carbon-high',
      },
      cloudApiTier: 'pro',
    },
    {
      id: 'gemini-helium',
      displayName: 'Gemini Helium',
      provider: 'gemini',
      isNew: true,
      defaultEffort: 'medium',
      supportedEfforts: ['low', 'medium', 'high', 'xhigh'],
      variantIds: {
        low: 'gemini-helium-low',
        medium: 'gemini-helium-medium',
        high: 'gemini-helium-high',
        xhigh: 'gemini-helium-xhigh',
      },
      cloudApiTier: 'flash',
    },
    {
      id: 'gemini-4-hydrogen',
      displayName: 'Gemini Hydrogen',
      provider: 'gemini',
      isNew: false,
      defaultEffort: 'medium',
      supportedEfforts: ['low', 'medium', 'high', 'xhigh'],
      variantIds: {
        low: 'gemini-4-hydrogen-low',
        medium: 'gemini-4-hydrogen-medium',
        high: 'gemini-4-hydrogen-high',
        xhigh: 'gemini-4-hydrogen-xhigh',
      },
      cloudApiTier: 'flash',
    },
    {
      id: 'gemini-pro-orchestrator-neon',
      displayName: 'Orchestrator (Gemini Neon)',
      provider: 'orchestrator',
      isNew: true,
      defaultEffort: 'high',
      supportedEfforts: ['high'],
      variantIds: { high: 'gemini-pro-orchestrator-neon' },
      cloudApiTier: 'pro',
    },
    {
      id: 'gemini-pro-orchestrator',
      displayName: 'Orchestrator (Gemini Carbon)',
      provider: 'orchestrator',
      isNew: false,
      defaultEffort: 'high',
      supportedEfforts: ['high'],
      variantIds: { high: 'gemini-pro-orchestrator' },
      cloudApiTier: 'pro',
    },
    {
      id: 'claude-opus-5-5',
      displayName: 'Claude Opus 5.5',
      provider: 'claude',
      isNew: false,
      defaultEffort: 'medium',
      supportedEfforts: ['low', 'medium', 'high'],
      variantIds: {
        low: 'claude-opus-5-5-low',
        medium: 'claude-opus-5-5-medium',
        high: 'claude-opus-5-5-high',
      },
      cloudApiTier: 'pro',
    },
    {
      id: 'claude-sonnet-5-5',
      displayName: 'Claude Sonnet 5.5',
      provider: 'claude',
      isNew: false,
      defaultEffort: 'medium',
      supportedEfforts: ['low', 'medium', 'high'],
      variantIds: {
        low: 'claude-sonnet-5-5-low',
        medium: 'claude-sonnet-5-5-medium',
        high: 'claude-sonnet-5-5-high',
      },
      cloudApiTier: 'flash',
    },
  ];
}

function detectProvider(id, name) {
  const s = `${id} ${name}`.toLowerCase();
  if (s.includes('orchestrator')) return 'orchestrator';
  if (s.includes('claude')) return 'claude';
  if (s.includes('gpt') || s.includes('openai')) return 'gpt';
  return 'gemini';
}

function detectCloudTier(id, name) {
  const s = `${id} ${name}`.toLowerCase();
  if (s.includes('lite')) return 'flash_lite';
  if (s.includes('helium') || s.includes('hydrogen') || s.includes('flash') || s.includes('sonnet')) return 'flash';
  return 'pro';
}

function normalizeEffortKey(raw) {
  const low = String(raw || '').trim().toLowerCase();
  if (low === 'xhigh' || low === 'extra high' || low === 'extra' || low === 'max') return 'xhigh';
  if (low === 'high') return 'high';
  if (low === 'medium' || low === 'med') return 'medium';
  if (low === 'low') return 'low';
  return null;
}

/**
 * Dynamically parses `agy models` stdout (`<id>\t<Display Name (Effort)>`) into grouped models
 * so ANY future Google/Anthropic/Orchestrator model added to Antigravity automatically appears!
 */
export function parseAgyModelsOutput(stdout, latestReleaseModelSlug = '') {
  const lines = String(stdout || '').split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
  const grouped = new Map();

  for (const line of lines) {
    if (!line.includes('\t')) continue;
    const [rawId, rawLabel] = line.split('\t').map((s) => s.trim());
    if (!rawId || !rawLabel) continue;

    // Detect trailing effort in ID or label: e.g. "gemini-4-neon-xhigh" + "Gemini Neon (XHigh)"
    const labelEffortMatch = rawLabel.match(/\((Low|Medium|High|XHigh|Extra High|Extra)\)$/i);
    const idEffortMatch = rawId.match(/-(low|medium|high|xhigh)$/i);
    const effortKey = normalizeEffortKey(labelEffortMatch?.[1] || idEffortMatch?.[1]);

    const baseId = effortKey && idEffortMatch ? rawId.slice(0, -idEffortMatch[0].length) : rawId;
    const baseName = labelEffortMatch ? rawLabel.slice(0, -labelEffortMatch[0].length).trim() : rawLabel;

    if (!grouped.has(baseId)) {
      const lower = `${baseId} ${baseName}`.toLowerCase();
      const slugNorm = String(latestReleaseModelSlug || '').trim().toLowerCase();
      const slugSpaced = slugNorm.replace(/-/g, ' ');
      const isNew =
        (slugNorm && (lower.includes(slugNorm) || lower.includes(slugSpaced))) ||
        /neon|helium|orchestrator.*neon/i.test(lower);

      grouped.set(baseId, {
        id: baseId,
        displayName: baseName,
        provider: detectProvider(baseId, baseName),
        isNew: Boolean(isNew),
        defaultEffort: effortKey || 'high',
        supportedEfforts: [],
        variantIds: {},
        cloudApiTier: detectCloudTier(baseId, baseName),
      });
    }

    const entry = grouped.get(baseId);
    const key = effortKey || 'high';
    if (!entry.supportedEfforts.includes(key)) {
      entry.supportedEfforts.push(key);
    }
    entry.variantIds[key] = rawId;
  }

  const out = Array.from(grouped.values()).map((m) => {
    m.supportedEfforts.sort((a, b) => EFFORT_ORDER.indexOf(a) - EFFORT_ORDER.indexOf(b));
    if (m.supportedEfforts.includes('xhigh') && /neon/i.test(m.id)) {
      m.defaultEffort = 'xhigh';
    } else if (m.supportedEfforts.includes('medium') && /carbon|helium|hydrogen|claude/i.test(m.id)) {
      m.defaultEffort = 'medium';
    } else if (m.supportedEfforts.includes('high')) {
      m.defaultEffort = 'high';
    } else {
      m.defaultEffort = m.supportedEfforts[0] || 'high';
    }
    return m;
  });

  return out;
}

/**
 * Parses official live https://antigravity.google/docs/models.md table to discover newly launched
 * Google Antigravity models even before the local CLI binary updates!
 */
export function parseOfficialModelsMarkdown(markdown, latestReleaseSlug = '') {
  const found = [];
  const lines = String(markdown || '').split(/\r?\n/);
  const seen = new Set();

  for (const line of lines) {
    if (!line.startsWith('|')) continue;
    // Match rows in the Reasoning model table: | ![...][Model Name](...) | ❌ | ✅ | ...
    const cols = line.split('|').map((c) => c.trim());
    if (cols.length < 5) continue;
    const rawCol = cols[1]
      .replace(/!\[[^\]]*\]\([^)]*\)/g, '')
      .replace(/\[([^\]]+)\]\([^)]*\)/g, '$1')
      .replace(/\*+/g, '')
      .replace(/\(thinking\)/gi, '')
      .trim();

    if (!rawCol || /^Model$|^---$/i.test(rawCol)) continue;
    if (!/(Gemini|Orchestrator|Claude|GPT)/i.test(rawCol)) continue;
    // Skip Enterprise-only legacy models if Free/Pro/Ultra are all ❌
    const consumerCols = `${cols[2]} ${cols[3]} ${cols[4]}`;
    if (!consumerCols.includes('✅')) continue;

    const slug = rawCol.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
    if (seen.has(slug)) continue;
    seen.add(slug);

    const hasXHigh = /(Neon|Helium|Hydrogen)/i.test(rawCol);
    const isOrch = /Orchestrator/i.test(rawCol);
    const efforts = isOrch ? ['high'] : hasXHigh ? ['low', 'medium', 'high', 'xhigh'] : ['low', 'medium', 'high'];

    found.push({
      id: slug,
      displayName: rawCol,
      provider: detectProvider(slug, rawCol),
      isNew: Boolean(
        (latestReleaseSlug && slug.includes(latestReleaseSlug.toLowerCase().replace(/[^a-z0-9]+/g, '-'))) ||
        /(Neon|Helium|Orchestrator)/i.test(rawCol)
      ),
      defaultEffort: /Neon/i.test(rawCol) ? 'xhigh' : isOrch ? 'high' : 'medium',
      supportedEfforts: efforts,
      variantIds: Object.fromEntries(efforts.map((e) => [e, isOrch ? 'gemini-pro-orchestrator-neon' : `${slug}-${e}`])),
      cloudApiTier: detectCloudTier(slug, rawCol),
    });
  }

  return found;
}

export class ModelCatalogService {
  constructor(cachePath = MODEL_CATALOG_PATH) {
    this.cachePath = cachePath;
    this.catalog = this.load();
  }

  load() {
    if (fs.existsSync(this.cachePath)) {
      try {
        const parsed = JSON.parse(fs.readFileSync(this.cachePath, 'utf8'));
        if (Array.isArray(parsed.models) && parsed.models.length > 0) {
          return parsed;
        }
      } catch {
        // fallback to default
      }
    }
    return {
      source: 'builtin',
      updatedAtIso: new Date().toISOString(),
      latestReleaseModel: 'gemini-helium',
      effortLabels: EFFORT_LABELS,
      models: defaultModelCatalog(),
    };
  }

  save() {
    fs.mkdirSync(path.dirname(this.cachePath), { recursive: true });
    fs.writeFileSync(this.cachePath, JSON.stringify(this.catalog, null, 2), 'utf8');
  }

  getCatalog() {
    return this.catalog;
  }

  queryAgyCli(agyPath = 'agy') {
    return new Promise((resolve) => {
      execFile(agyPath, ['models'], { timeout: 15_000, maxBuffer: 2 * 1024 * 1024 }, (err, stdout) => {
        if (err || !stdout) {
          resolve(null);
          return;
        }
        resolve(stdout.toString());
      });
    });
  }

  async fetchOfficialReleasesMeta() {
    try {
      const res = await fetch('https://antigravity.google/api/releases.json', {
        headers: { 'User-Agent': 'AntigravityControl-Catalog' },
      });
      if (!res.ok) return null;
      return await res.json();
    } catch {
      return null;
    }
  }

  async fetchOfficialModelsDocs() {
    try {
      const res = await fetch('https://antigravity.google/docs/models.md', {
        headers: { 'User-Agent': 'AntigravityControl-Catalog' },
      });
      if (!res.ok) return null;
      return await res.text();
    } catch {
      return null;
    }
  }

  /**
   * Auto-refreshes models from:
   * 1. Live `agy models` (exact CLI IDs & effort levels on this account)
   * 2. Official `https://antigravity.google/api/releases.json` + `docs/models.md`
   * Merges any brand-new Google models seamlessly without removing CLI-verified IDs!
   */
  async refresh(agyPath = 'agy') {
    const [cliOut, releases, docsMd] = await Promise.all([
      this.queryAgyCli(agyPath),
      this.fetchOfficialReleasesMeta(),
      this.fetchOfficialModelsDocs(),
    ]);

    const latestModelSlug = releases?.latest?.models?.version || this.catalog.latestReleaseModel || '';
    const cliModels = cliOut ? parseAgyModelsOutput(cliOut, latestModelSlug) : [];
    const docModels = docsMd ? parseOfficialModelsMarkdown(docsMd, latestModelSlug) : [];

    let merged = [];
    let source = 'builtin';

    if (cliModels.length > 0) {
      merged = [...cliModels];
      source = 'agy_cli+official_docs';
      // Append any newly announced Google models in official docs not yet in local CLI
      const existingIds = new Set(cliModels.map((m) => String(m.id || '').toLowerCase()));
      const existingNames = new Set(cliModels.map((m) => m.displayName.toLowerCase()));
      for (const dm of docModels) {
        const dmId = String(dm.id || '').toLowerCase();
        const dmName = dm.displayName.toLowerCase();
        const already = existingIds.has(dmId) || Array.from(existingNames).some(
          (n) => n === dmName || n.includes(dmName) || dmName.includes(n)
        );
        if (!already && !/orchestrator/i.test(dm.displayName)) {
          existingIds.add(dmId);
          existingNames.add(dmName);
          merged.push({ ...dm, isNew: true });
        }
      }
    } else if (docModels.length > 0) {
      merged = docModels;
      source = 'official_docs';
    } else {
      merged = this.catalog.models?.length ? this.catalog.models : defaultModelCatalog();
    }

    // Guarantee unique IDs (prevents Compose LazyColumn duplicate-key crash on Android)
    const dedupMap = new Map();
    for (const m of merged) {
      const k = String(m.id || '').toLowerCase();
      if (k && !dedupMap.has(k)) dedupMap.set(k, m);
    }
    merged = Array.from(dedupMap.values());

    this.catalog = {
      source,
      updatedAtIso: new Date().toISOString(),
      latestReleaseModel: latestModelSlug,
      effortLabels: EFFORT_LABELS,
      models: merged,
    };
    this.save();
    log.info(`Cập nhật danh mục mô hình AI (${merged.length} mô hình, nguồn: ${source})`);
    return this.catalog;
  }
}
