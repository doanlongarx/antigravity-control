const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { spawn } = require('node:child_process');

function normalizeVersion(raw) {
  return String(raw || '').trim().replace(/^v/i, '').split('-')[0];
}

function isNewerVersion(remote, current) {
  const r = normalizeVersion(remote).split('.').map((n) => parseInt(n, 10) || 0);
  const c = normalizeVersion(current).split('.').map((n) => parseInt(n, 10) || 0);
  const len = Math.max(r.length, c.length);
  for (let i = 0; i < len; i++) {
    const rv = r[i] || 0;
    const cv = c[i] || 0;
    if (rv !== cv) return rv > cv;
  }
  return false;
}

class WindowsParallelUpdater {
  constructor({ currentVersion, githubRepo = 'doanlongarx/antigravity-control' }) {
    this.currentVersion = currentVersion;
    this.githubRepo = githubRepo;
    this.state = {
      status: 'idle', // idle | checking | up_to_date | update_available | downloading | ready_to_install | error
      currentVersion,
      githubRepo,
      latestRelease: null,
      downloadProgress: 0,
      downloadedBytes: 0,
      totalBytes: 0,
      installerPath: null,
      message: null,
      checkedAt: null,
    };
  }

  async checkForUpdates(githubToken = '') {
    this.state = {
      ...this.state,
      status: 'checking',
      message: 'Đang kiểm tra bản phát hành song song (Windows + Android) trên GitHub…',
    };

    try {
      const headers = {
        Accept: 'application/vnd.github+json',
        'User-Agent': 'AntigravityControlSupport-Windows',
      };
      if (githubToken) headers.Authorization = `Bearer ${githubToken}`;

      const res = await fetch(`https://api.github.com/repos/${this.githubRepo}/releases/latest`, { headers });
      if (res.status === 404) {
        this.state = {
          ...this.state,
          status: 'up_to_date',
          latestRelease: null,
          checkedAt: new Date().toISOString(),
          message: 'Chưa có bản phát hành mới trên GitHub.',
        };
        return this.state;
      }
      if (!res.ok) {
        throw new Error(`GitHub API HTTP ${res.status}`);
      }

      const data = await res.json();
      const assets = Array.isArray(data.assets) ? data.assets : [];
      const winAsset = assets.find((a) => /\.exe$/i.test(a.name || '')) || null;
      const apkAsset = assets.find((a) => /\.apk$/i.test(a.name || '')) || null;

      const release = {
        tagName: data.tag_name || '',
        versionName: normalizeVersion(data.tag_name || ''),
        title: data.name || data.tag_name || '',
        changelog: data.body || '',
        publishedAt: data.published_at || '',
        htmlUrl: data.html_url || '',
        windowsAsset: winAsset
          ? { name: winAsset.name, url: winAsset.browser_download_url, size: winAsset.size || 0 }
          : null,
        androidAsset: apkAsset
          ? { name: apkAsset.name, url: apkAsset.browser_download_url, size: apkAsset.size || 0 }
          : null,
      };

      const newer = isNewerVersion(release.versionName, this.currentVersion);
      this.state = {
        ...this.state,
        status: newer && release.windowsAsset ? 'update_available' : 'up_to_date',
        latestRelease: release,
        checkedAt: new Date().toISOString(),
        message: newer
          ? release.windowsAsset
            ? `Có phiên bản mới ${release.tagName} (hiện tại v${this.currentVersion})`
            : `Có phiên bản ${release.tagName} (chưa đính kèm bộ cài Windows .exe)`
          : `Đang dùng phiên bản mới nhất (v${this.currentVersion})`,
      };
      return this.state;
    } catch (err) {
      this.state = {
        ...this.state,
        status: 'error',
        checkedAt: new Date().toISOString(),
        message: `Không thể kiểm tra cập nhật: ${err.message}`,
      };
      return this.state;
    }
  }

  async downloadWindowsInstaller(onProgress, githubToken = '') {
    const winAsset = this.state.latestRelease?.windowsAsset;
    if (!winAsset?.url) {
      throw new Error('Bản phát hành chưa có tệp cài đặt Windows (.exe).');
    }

    const updatesDir = path.join(os.tmpdir(), 'antigravity-control-support-updates');
    fs.mkdirSync(updatesDir, { recursive: true });
    const safeName = winAsset.name.replace(/[^a-zA-Z0-9._-]/g, '_');
    const destPath = path.join(updatesDir, safeName);
    const partPath = `${destPath}.part`;

    this.state = {
      ...this.state,
      status: 'downloading',
      downloadProgress: 0,
      downloadedBytes: 0,
      totalBytes: winAsset.size || 0,
      message: `Đang tải ${winAsset.name}…`,
    };
    onProgress?.(this.state);

    const headers = { 'User-Agent': 'AntigravityControlSupport-Windows' };
    if (githubToken) headers.Authorization = `Bearer ${githubToken}`;

    const res = await fetch(winAsset.url, { headers });
    if (!res.ok || !res.body) {
      throw new Error(`Tải bộ cài thất bại (HTTP ${res.status})`);
    }

    const total = Number(res.headers.get('content-length') || winAsset.size || 0);
    const fileStream = fs.createWriteStream(partPath);
    const reader = res.body.getReader();
    let downloaded = 0;

    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        const buf = Buffer.from(value);
        fileStream.write(buf);
        downloaded += buf.length;
        const progress = total > 0 ? Math.min(1, downloaded / total) : 0;
        this.state = {
          ...this.state,
          downloadedBytes: downloaded,
          totalBytes: total,
          downloadProgress: progress,
        };
        onProgress?.(this.state);
      }
      await new Promise((resolve, reject) => {
        fileStream.end((err) => (err ? reject(err) : resolve()));
      });
    } catch (err) {
      fileStream.destroy();
      try { fs.unlinkSync(partPath); } catch {}
      throw err;
    }

    if (fs.existsSync(destPath)) fs.unlinkSync(destPath);
    fs.renameSync(partPath, destPath);

    this.state = {
      ...this.state,
      status: 'ready_to_install',
      downloadProgress: 1,
      downloadedBytes: downloaded,
      totalBytes: total || downloaded,
      installerPath: destPath,
      message: `Đã tải xong ${safeName}. Sẵn sàng cài đặt cập nhật!`,
    };
    onProgress?.(this.state);
    return destPath;
  }

  launchInstallerAndQuit(app) {
    const installerPath = this.state.installerPath;
    if (!installerPath || !fs.existsSync(installerPath)) {
      throw new Error('Không tìm thấy tệp cài đặt đã tải.');
    }
    const child = spawn(installerPath, [], {
      detached: true,
      stdio: 'ignore',
    });
    child.unref();
    if (app) {
      app.isQuitting = true;
      app.quit();
    }
  }
}

module.exports = {
  WindowsParallelUpdater,
  isNewerVersion,
  normalizeVersion,
};
