import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const winAppDir = path.resolve(__dirname, '..');
const repoRoot = path.resolve(winAppDir, '..');
const pcAgentSrc = path.join(repoRoot, 'pc-agent', 'src');
const sharedProtocol = path.join(repoRoot, 'shared', 'protocol.json');
const destEngineDir = path.join(winAppDir, 'engine');

function copyRecursive(src, dst) {
  fs.mkdirSync(dst, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, entry.name);
    const d = path.join(dst, entry.name);
    if (entry.isDirectory()) {
      copyRecursive(s, d);
    } else if (entry.isFile()) {
      fs.copyFileSync(s, d);
    }
  }
}

if (!fs.existsSync(pcAgentSrc)) {
  console.error(`Missing pc-agent source at ${pcAgentSrc}`);
  process.exit(1);
}

fs.rmSync(destEngineDir, { recursive: true, force: true });
copyRecursive(pcAgentSrc, path.join(destEngineDir, 'src'));
if (fs.existsSync(sharedProtocol)) {
  fs.copyFileSync(sharedProtocol, path.join(destEngineDir, 'protocol.json'));
}
// Mark engine/ as ESM so Electron main (CJS or ESM) can dynamically import() it cleanly
fs.writeFileSync(
  path.join(destEngineDir, 'package.json'),
  JSON.stringify({ name: 'antigravity-embedded-engine', type: 'module', private: true }, null, 2),
  'utf8'
);

console.log(`Synced pc-agent engine + shared/protocol.json -> ${destEngineDir}`);
