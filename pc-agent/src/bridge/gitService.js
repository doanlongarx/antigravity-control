import { execFile } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';

function runGit(cwd, args, timeoutMs = 15_000) {
  return new Promise((resolve) => {
    execFile('git', args, { cwd, timeout: timeoutMs, maxBuffer: 8 * 1024 * 1024 }, (err, stdout, stderr) => {
      resolve({
        ok: !err,
        stdout: (stdout || '').toString(),
        stderr: (stderr || '').toString(),
        code: err ? err.code : 0,
      });
    });
  });
}

export function parseGithubRepoFromRemote(remoteUrl) {
  const raw = String(remoteUrl || '').trim();
  if (!raw) return null;
  const httpsMatch = raw.match(/github\.com[:/]([^/\s]+\/[^/\s]+?)(?:\.git)?$/i);
  if (httpsMatch) return httpsMatch[1].replace(/\/+$/, '');
  return null;
}

export async function getGithubRepo(projectPath) {
  const res = await runGit(projectPath, ['remote', 'get-url', 'origin']);
  if (!res.ok) return null;
  return parseGithubRepoFromRemote(res.stdout);
}

export async function getGitInfo(projectPath) {
  const inside = await runGit(projectPath, ['rev-parse', '--is-inside-work-tree']);
  if (!inside.ok || inside.stdout.trim() !== 'true') {
    return { isGitRepo: false, branch: null, branches: [], dirtyCount: 0, githubRepo: null };
  }

  const [branchRes, branchesRes, statusRes, remoteRes] = await Promise.all([
    runGit(projectPath, ['rev-parse', '--abbrev-ref', 'HEAD']),
    runGit(projectPath, ['branch', '--format=%(refname:short)']),
    runGit(projectPath, ['status', '--porcelain']),
    runGit(projectPath, ['remote', 'get-url', 'origin']),
  ]);

  const statusLines = statusRes.stdout
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter(Boolean);

  return {
    isGitRepo: true,
    branch: branchRes.ok ? branchRes.stdout.trim() : 'main',
    branches: branchesRes.ok
      ? branchesRes.stdout.split(/\r?\n/).map((b) => b.trim()).filter(Boolean)
      : [],
    dirtyCount: statusLines.length,
    githubRepo: remoteRes.ok ? parseGithubRepoFromRemote(remoteRes.stdout) : null,
  };
}

function parseUnifiedDiff(rawDiff) {
  const files = [];
  const chunks = rawDiff.split(/^diff --git /m).filter(Boolean);

  for (const chunk of chunks) {
    const lines = chunk.split(/\r?\n/);
    const header = lines[0] || '';
    const m = header.match(/^a\/(.+?) b\/(.+)$/);
    const filePath = m ? m[2] : 'unknown';

    let status = 'MODIFIED';
    if (chunk.includes('\nnew file mode ')) status = 'ADDED';
    else if (chunk.includes('\ndeleted file mode ')) status = 'DELETED';
    else if (chunk.includes('\nrename from ')) status = 'RENAMED';

    let additions = 0;
    let deletions = 0;
    const bodyLines = [];
    let inHunk = false;

    for (let i = 1; i < lines.length; i++) {
      const line = lines[i];
      if (line.startsWith('@@')) {
        inHunk = true;
        bodyLines.push(line);
        continue;
      }
      if (!inHunk) continue;
      if (line.startsWith('+') && !line.startsWith('+++')) additions++;
      else if (line.startsWith('-') && !line.startsWith('---')) deletions++;
      bodyLines.push(line);
    }

    files.push({
      path: filePath,
      status,
      additions,
      deletions,
      diff: bodyLines.join('\n'),
    });
  }

  return files;
}

export async function getUnifiedDiff(projectPath) {
  const info = await getGitInfo(projectPath);
  if (!info.isGitRepo) {
    return { isGitRepo: false, totalAdditions: 0, totalDeletions: 0, files: [] };
  }

  const diffRes = await runGit(projectPath, ['diff', 'HEAD']);
  const files = diffRes.ok ? parseUnifiedDiff(diffRes.stdout) : [];

  // Also include untracked text files (up to 100 KB each)
  const untrackedRes = await runGit(projectPath, ['ls-files', '--others', '--exclude-standard']);
  if (untrackedRes.ok) {
    const untracked = untrackedRes.stdout.split(/\r?\n/).map((s) => s.trim()).filter(Boolean);
    for (const rel of untracked.slice(0, 30)) {
      const full = path.join(projectPath, rel);
      try {
        const stat = fs.statSync(full);
        if (!stat.isFile() || stat.size > 100_000) continue;
        const content = fs.readFileSync(full, 'utf8');
        const contentLines = content.split(/\r?\n/);
        const diffLines = [
          `@@ -0,0 +1,${contentLines.length} @@`,
          ...contentLines.map((l) => `+${l}`),
        ];
        files.push({
          path: rel.replace(/\\/g, '/'),
          status: 'ADDED',
          additions: contentLines.length,
          deletions: 0,
          diff: diffLines.join('\n'),
        });
      } catch {
        // skip binary/unreadable
      }
    }
  }

  const totalAdditions = files.reduce((sum, f) => sum + f.additions, 0);
  const totalDeletions = files.reduce((sum, f) => sum + f.deletions, 0);

  return {
    isGitRepo: true,
    branch: info.branch,
    totalAdditions,
    totalDeletions,
    files,
  };
}

export async function switchBranch(projectPath, branchName) {
  if (!branchName || /[^a-zA-Z0-9._/-]/.test(branchName)) {
    throw new Error('Tên nhánh Git không hợp lệ');
  }
  const res = await runGit(projectPath, ['checkout', branchName]);
  if (!res.ok) throw new Error(res.stderr || 'Không thể chuyển nhánh');
  return { branch: branchName, output: res.stdout || res.stderr };
}
