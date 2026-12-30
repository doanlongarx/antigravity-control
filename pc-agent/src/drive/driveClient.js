import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

const DRIVE_API = 'https://www.googleapis.com/drive/v3';
const DRIVE_UPLOAD_API = 'https://www.googleapis.com/upload/drive/v3';
const FOLDER_MIME = 'application/vnd.google-apps.folder';

function escapeQuery(str) {
  return str.replace(/\\/g, '\\\\').replace(/'/g, "\\'");
}

function guessMimeType(filePath) {
  const ext = path.extname(filePath).toLowerCase();
  const map = {
    '.kt': 'text/plain',
    '.java': 'text/plain',
    '.js': 'application/javascript',
    '.mjs': 'application/javascript',
    '.ts': 'text/typescript',
    '.tsx': 'text/typescript',
    '.json': 'application/json',
    '.md': 'text/markdown',
    '.xml': 'application/xml',
    '.html': 'text/html',
    '.css': 'text/css',
    '.svg': 'image/svg+xml',
    '.png': 'image/png',
    '.jpg': 'image/jpeg',
    '.jpeg': 'image/jpeg',
    '.webp': 'image/webp',
    '.py': 'text/x-python',
    '.dart': 'text/plain',
    '.gradle': 'text/plain',
    '.kts': 'text/plain',
    '.yaml': 'text/yaml',
    '.yml': 'text/yaml',
    '.txt': 'text/plain',
    '.sh': 'text/x-shellscript',
    '.ps1': 'text/plain',
  };
  return map[ext] || 'application/octet-stream';
}

export class DriveClient {
  constructor(auth) {
    this.auth = auth;
    this.folderCache = new Map();
    this.pendingFolders = new Map();
  }

  async apiFetch(url, options = {}, attempt = 0) {
    const token = await this.auth.getValidAccessToken();
    const headers = {
      Authorization: `Bearer ${token}`,
      ...(options.headers || {}),
    };
    const res = await fetch(url, { ...options, headers });
    if ((res.status === 429 || (res.status >= 500 && res.status <= 504)) && attempt < 3) {
      const waitMs = 600 * Math.pow(2, attempt) + Math.floor(Math.random() * 250);
      await new Promise((r) => setTimeout(r, waitMs));
      return this.apiFetch(url, options, attempt + 1);
    }
    if (!res.ok) {
      const txt = await res.text().catch(() => '');
      throw new Error(`Google Drive API ${res.status}: ${txt.slice(0, 300)}`);
    }
    return res;
  }

  async findChild(parentId, name, mimeType = null) {
    const parts = [
      `'${parentId}' in parents`,
      `name = '${escapeQuery(name)}'`,
      'trashed = false',
    ];
    if (mimeType) parts.push(`mimeType = '${mimeType}'`);

    const q = encodeURIComponent(parts.join(' and '));
    const fields = encodeURIComponent('files(id,name,mimeType,md5Checksum,modifiedTime,size)');
    const res = await this.apiFetch(`${DRIVE_API}/files?q=${q}&fields=${fields}&pageSize=10`);
    const data = await res.json();
    return data.files?.[0] || null;
  }

  async ensureFolder(parentId, name) {
    const cacheKey = `${parentId}/${name}`;
    if (this.folderCache.has(cacheKey)) {
      return this.folderCache.get(cacheKey);
    }
    if (this.pendingFolders.has(cacheKey)) {
      return this.pendingFolders.get(cacheKey);
    }

    const promise = (async () => {
      const existing = await this.findChild(parentId, name, FOLDER_MIME);
      if (existing) {
        this.folderCache.set(cacheKey, existing.id);
        return existing.id;
      }

      const res = await this.apiFetch(`${DRIVE_API}/files?fields=id,name`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          name,
          mimeType: FOLDER_MIME,
          parents: [parentId],
        }),
      });
      const created = await res.json();
      this.folderCache.set(cacheKey, created.id);
      return created.id;
    })();

    this.pendingFolders.set(cacheKey, promise);
    try {
      return await promise;
    } finally {
      this.pendingFolders.delete(cacheKey);
    }
  }

  async ensureFolderPath(rootId, segments) {
    let current = rootId;
    for (const seg of segments) {
      if (!seg) continue;
      current = await this.ensureFolder(current, seg);
    }
    return current;
  }

  async listChildren(folderId) {
    const items = [];
    let pageToken = null;
    do {
      const q = encodeURIComponent(`'${folderId}' in parents and trashed = false`);
      const fields = encodeURIComponent('nextPageToken,files(id,name,mimeType,md5Checksum,modifiedTime,size,parents)');
      const url = `${DRIVE_API}/files?q=${q}&fields=${fields}&pageSize=500${pageToken ? `&pageToken=${encodeURIComponent(pageToken)}` : ''}`;
      const res = await this.apiFetch(url);
      const data = await res.json();
      if (data.files) items.push(...data.files);
      pageToken = data.nextPageToken || null;
    } while (pageToken);
    return items;
  }

  /**
   * Recursively lists all non-folder files under a Drive folder with relative POSIX paths.
   */
  async listTreeFiles(folderId, prefix = '') {
    const children = await this.listChildren(folderId);
    const files = [];
    for (const child of children) {
      const relPath = prefix ? `${prefix}/${child.name}` : child.name;
      if (child.mimeType === FOLDER_MIME) {
        this.folderCache.set(`${folderId}/${child.name}`, child.id);
        const nested = await this.listTreeFiles(child.id, relPath);
        files.push(...nested);
      } else {
        files.push({
          id: child.id,
          name: child.name,
          relPath,
          md5Checksum: child.md5Checksum || null,
          modifiedTime: child.modifiedTime,
          size: Number(child.size || 0),
        });
      }
    }
    return files;
  }

  async uploadFile(parentId, name, buffer, existingFileId = null, mimeType = null) {
    const resolvedMime = mimeType || guessMimeType(name);
    const boundary = `antigravity_${crypto.randomBytes(12).toString('hex')}`;
    const metadata = existingFileId ? { name } : { name, parents: [parentId] };

    const pre = Buffer.from(
      `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(metadata)}\r\n--${boundary}\r\nContent-Type: ${resolvedMime}\r\n\r\n`,
      'utf8'
    );
    const post = Buffer.from(`\r\n--${boundary}--`, 'utf8');
    const body = Buffer.concat([pre, buffer, post]);

    const fields = encodeURIComponent('id,name,md5Checksum,modifiedTime,size');
    const url = existingFileId
      ? `${DRIVE_UPLOAD_API}/files/${existingFileId}?uploadType=multipart&fields=${fields}`
      : `${DRIVE_UPLOAD_API}/files?uploadType=multipart&fields=${fields}`;

    const res = await this.apiFetch(url, {
      method: existingFileId ? 'PATCH' : 'POST',
      headers: {
        'Content-Type': `multipart/related; boundary=${boundary}`,
      },
      body,
    });
    return res.json();
  }

  async uploadLocalFile(projectFolderId, relPath, localFullPath, existingFileId = null) {
    const parts = relPath.split('/');
    const fileName = parts.pop();
    const parentId = parts.length > 0
      ? await this.ensureFolderPath(projectFolderId, parts)
      : projectFolderId;

    const buffer = fs.readFileSync(localFullPath);
    return this.uploadFile(parentId, fileName, buffer, existingFileId, guessMimeType(localFullPath));
  }

  async downloadFileBuffer(fileId) {
    const res = await this.apiFetch(`${DRIVE_API}/files/${fileId}?alt=media`);
    const arrayBuf = await res.arrayBuffer();
    return Buffer.from(arrayBuf);
  }

  async downloadFileToPath(fileId, destFullPath) {
    const buf = await this.downloadFileBuffer(fileId);
    fs.mkdirSync(path.dirname(destFullPath), { recursive: true });
    fs.writeFileSync(destFullPath, buf);
    return buf;
  }

  async trashFile(fileId) {
    await this.apiFetch(`${DRIVE_API}/files/${fileId}`, {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ trashed: true }),
    });
  }

  async upsertJsonFile(parentId, fileName, jsonObject) {
    const existing = await this.findChild(parentId, fileName);
    const buf = Buffer.from(JSON.stringify(jsonObject, null, 2), 'utf8');
    return this.uploadFile(parentId, fileName, buf, existing?.id || null, 'application/json');
  }

  async downloadJsonFile(fileId) {
    const buf = await this.downloadFileBuffer(fileId);
    return JSON.parse(buf.toString('utf8'));
  }

  async searchFiles(query = '', limit = 25) {
    const cleanQ = String(query || '').trim();
    const parts = ['trashed = false'];
    if (cleanQ) {
      parts.push(`name contains '${escapeQuery(cleanQ)}'`);
    }
    const q = encodeURIComponent(parts.join(' and '));
    const fields = encodeURIComponent('files(id,name,mimeType,modifiedTime,webViewLink,size)');
    const orderBy = encodeURIComponent('modifiedTime desc');
    const pageSize = Math.max(1, Math.min(50, Number(limit) || 25));
    const res = await this.apiFetch(`${DRIVE_API}/files?q=${q}&fields=${fields}&orderBy=${orderBy}&pageSize=${pageSize}`);
    const data = await res.json();
    return (data.files || []).map((f) => ({
      id: f.id,
      name: f.name,
      mimeType: f.mimeType || '',
      modifiedTime: f.modifiedTime || '',
      webViewLink: f.webViewLink || (
        f.mimeType === FOLDER_MIME
          ? `https://drive.google.com/drive/folders/${f.id}`
          : `https://drive.google.com/file/d/${f.id}/view?usp=drivesdk`
      ),
      isFolder: f.mimeType === FOLDER_MIME,
    }));
  }

  async getFileMetadata(fileId) {
    const cleanId = String(fileId || '').trim();
    if (!cleanId) return null;
    const fields = encodeURIComponent('id,name,mimeType,modifiedTime,webViewLink');
    const res = await this.apiFetch(`${DRIVE_API}/files/${encodeURIComponent(cleanId)}?fields=${fields}`);
    const f = await res.json();
    return {
      id: f.id,
      name: f.name,
      mimeType: f.mimeType || '',
      modifiedTime: f.modifiedTime || '',
      webViewLink: f.webViewLink || (
        f.mimeType === FOLDER_MIME
          ? `https://drive.google.com/drive/folders/${f.id}`
          : `https://drive.google.com/file/d/${f.id}/view?usp=drivesdk`
      ),
      isFolder: f.mimeType === FOLDER_MIME,
    };
  }

  /**
   * Google Drive Changes API: gets initial startPageToken for ultra-lightweight polling (1 call / 7s).
   */
  async getChangesStartPageToken() {
    const res = await this.apiFetch(`${DRIVE_API}/changes/startPageToken`);
    const data = await res.json();
    return data.startPageToken || null;
  }

  /**
   * Google Drive Changes API: lists only items changed since `pageToken`.
   */
  async listChanges(pageToken) {
    const changes = [];
    let token = pageToken;
    let newStartPageToken = pageToken;

    while (token) {
      const fields = encodeURIComponent(
        'nextPageToken,newStartPageToken,changes(fileId,removed,file(id,name,mimeType,parents,md5Checksum,modifiedTime,trashed,size))'
      );
      const url = `${DRIVE_API}/changes?pageToken=${encodeURIComponent(token)}&fields=${fields}&includeRemoved=true&pageSize=200`;
      const res = await this.apiFetch(url);
      const data = await res.json();
      if (Array.isArray(data.changes)) {
        changes.push(...data.changes);
      }
      if (data.newStartPageToken) {
        newStartPageToken = data.newStartPageToken;
      }
      token = data.nextPageToken || null;
    }

    return { changes, newStartPageToken };
  }
}
