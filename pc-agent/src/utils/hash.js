import fs from 'node:fs';
import crypto from 'node:crypto';

export function hashFile(filePath, algorithm = 'md5') {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash(algorithm);
    const stream = fs.createReadStream(filePath);
    stream.on('data', (chunk) => hash.update(chunk));
    stream.on('error', reject);
    stream.on('end', () => resolve(hash.digest('hex')));
  });
}

export function hashBuffer(buf, algorithm = 'md5') {
  return crypto.createHash(algorithm).update(buf).digest('hex');
}
