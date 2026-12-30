import fs from 'node:fs';
import path from 'node:path';

export const DEFAULT_IGNORED_DIRS = new Set([
  'build',
  '.gradle',
  '.kotlin',
  'node_modules',
  '.git',
  '.svn',
  '.hg',
  '.dart_tool',
  '.cxx',
  'dist',
  'out',
  'target',
  '.next',
  '.nuxt',
  '.svelte-kit',
  '__pycache__',
  '.pytest_cache',
  '.mypy_cache',
  '.venv',
  'venv',
  'env',
  'bin',
  'obj',
  '.vs',
  '.cache',
  '.turbo',
  '.parcel-cache',
  '.angular',
  '.expo',
  'Pods',
  'DerivedData',
  '.antigravity-conflict-backup',
  'coverage',
  '.nyc_output',
  'dist-build',
  // Chromium / Electron / WebView2 runtime profile & cache directories
  'EBWebView',
  'BrowserMetrics',
  'Code Cache',
  'GPUCache',
  'GrShaderCache',
  'GraphiteDawnCache',
  'ShaderCache',
  'DawnCache',
  'DawnWebGPUCache',
  'DawnGraphiteCache',
  'Service Worker',
  'Crashpad',
  'Session Storage',
  'Local Storage',
  'IndexedDB',
  'blob_storage',
  'Cache',
  'Cache_Data',
  'Extension State',
  'WebStorage',
  'Shared Dictionary',
  'Safe Browsing',
  'AutofillStrikeDatabase',
]);

export const DEFAULT_IGNORED_FILE_PATTERNS = [
  '.DS_Store',
  'Thumbs.db',
  'desktop.ini',
  'dist-build-*',
  'LOCK',
  'LOCKFILE',
  'MANIFEST-*',
  '*.pma',
  '*.ldb',
  '*.sqlite-wal',
  '*.sqlite-shm',
  '*.db-wal',
  '*.db-shm',
  '*.apk',
  '*.aab',
  '*.ap_',
  '*.ipa',
  '*.jar',
  '*.war',
  '*.ear',
  '*.class',
  '*.dex',
  '*.so',
  '*.dll',
  '*.exe',
  '*.o',
  '*.obj',
  '*.pdb',
  '*.dylib',
  '*.a',
  '*.lib',
  '*.zip',
  '*.tar',
  '*.tar.gz',
  '*.tgz',
  '*.7z',
  '*.rar',
  '*.iso',
  '*.dmg',
  '*.iml',
  '*.hprof',
  '*.keystore',
  '*.jks',
  'local.properties',
  '*.pyc',
  '*.pyo',
  '*.swp',
  '*.swo',
  '*~',
];

function globToRegex(pattern) {
  let p = pattern.trim().replace(/\\/g, '/');
  if (!p || p.startsWith('#')) return null;

  const isNegated = p.startsWith('!');
  if (isNegated) p = p.slice(1);

  const dirOnly = p.endsWith('/');
  if (dirOnly) p = p.slice(0, -1);

  const anchored = p.startsWith('/');
  if (anchored) p = p.slice(1);

  const escaped = p
    .replace(/[.+^${}()|[\]\\]/g, '\\$&')
    .replace(/\*\*\//g, '(?:.*/)?')
    .replace(/\*\*/g, '.*')
    .replace(/\*/g, '[^/]*')
    .replace(/\?/g, '[^/]');

  const regexStr = anchored
    ? `^${escaped}(?:/.*)?$`
    : `(?:^|/)${escaped}(?:/.*)?$`;

  return {
    regex: new RegExp(regexStr, 'i'),
    isNegated,
    dirOnly,
    raw: pattern,
  };
}

export class IgnoreFilter {
  constructor({ projectRoot, extraPatterns = [], maxFileSizeMB = 10 } = {}) {
    this.projectRoot = projectRoot;
    this.maxFileSizeBytes = maxFileSizeMB * 1024 * 1024;
    this.rules = [];

    for (const pat of DEFAULT_IGNORED_FILE_PATTERNS) {
      const compiled = globToRegex(pat);
      if (compiled) this.rules.push(compiled);
    }

    for (const pat of extraPatterns) {
      const compiled = globToRegex(pat);
      if (compiled) this.rules.push(compiled);
    }

    if (projectRoot) {
      this.loadIgnoreFile(path.join(projectRoot, '.gitignore'));
      this.loadIgnoreFile(path.join(projectRoot, '.antigravityignore'));
    }
  }

  loadIgnoreFile(filePath) {
    if (!fs.existsSync(filePath)) return;
    try {
      const lines = fs.readFileSync(filePath, 'utf8').split(/\r?\n/);
      for (const line of lines) {
        const trimmed = line.trim();
        if (!trimmed || trimmed.startsWith('#')) continue;
        const compiled = globToRegex(trimmed);
        if (compiled) this.rules.push(compiled);
      }
    } catch {
      // ignore unreadable ignore files
    }
  }

  /**
   * @param {string} relPath POSIX-style relative path within project
   * @param {boolean} isDirectory
   * @param {number|null} sizeBytes
   */
  shouldIgnore(relPath, isDirectory = false, sizeBytes = null) {
    const normalized = relPath.replace(/\\/g, '/').replace(/^\/+/, '');
    if (!normalized) return false;

    const segments = normalized.split('/');
    // Check hardcoded junk directories on every path segment (or directory name itself)
    for (let i = 0; i < segments.length; i++) {
      const seg = segments[i];
      const segIsDir = isDirectory || i < segments.length - 1;
      if (segIsDir && DEFAULT_IGNORED_DIRS.has(seg)) {
        return true;
      }
      // Special nested IDE cache folders
      if (seg === 'caches' && i > 0 && segments[i - 1] === '.idea') {
        return true;
      }
      if (seg === 'workspace.xml' && i > 0 && segments[i - 1] === '.idea') {
        return true;
      }
    }

    if (!isDirectory && sizeBytes !== null && sizeBytes > this.maxFileSizeBytes) {
      return true;
    }

    let ignored = false;
    for (const rule of this.rules) {
      if (rule.dirOnly && !isDirectory) {
        // Still match if a parent segment matches the directory rule
        const parentMatch = segments.slice(0, -1).some((_, idx) => {
          const prefix = segments.slice(0, idx + 1).join('/');
          return rule.regex.test(prefix);
        });
        if (parentMatch) {
          ignored = !rule.isNegated;
        }
        continue;
      }
      if (rule.regex.test(normalized)) {
        ignored = !rule.isNegated;
      }
    }

    return ignored;
  }
}

export function listProjectFiles(projectRoot, options = {}) {
  const filter = new IgnoreFilter({
    projectRoot,
    extraPatterns: options.extraPatterns || [],
    maxFileSizeMB: options.maxFileSizeMB || 10,
  });

  const results = [];

  function walk(dir) {
    let entries;
    try {
      entries = fs.readdirSync(dir, { withFileTypes: true });
    } catch {
      return;
    }

    for (const entry of entries) {
      const fullPath = path.join(dir, entry.name);
      const relPath = path.relative(projectRoot, fullPath).replace(/\\/g, '/');

      if (entry.isSymbolicLink()) continue;

      if (entry.isDirectory()) {
        if (filter.shouldIgnore(relPath, true)) continue;
        walk(fullPath);
      } else if (entry.isFile()) {
        let stat;
        try {
          stat = fs.statSync(fullPath);
        } catch {
          continue;
        }
        if (filter.shouldIgnore(relPath, false, stat.size)) continue;
        results.push({
          relPath,
          fullPath,
          size: stat.size,
          mtimeMs: stat.mtimeMs,
        });
      }
    }
  }

  walk(projectRoot);
  return { files: results, filter };
}
