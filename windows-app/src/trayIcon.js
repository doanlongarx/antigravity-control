const zlib = require('node:zlib');

const crcTable = new Uint32Array(256);
for (let n = 0; n < 256; n++) {
  let c = n;
  for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1);
  crcTable[n] = c >>> 0;
}

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = crcTable[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function chunk(type, data) {
  const t = Buffer.from(type, 'ascii');
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([t, data])), 0);
  return Buffer.concat([len, t, data, crc]);
}

function encodePng(size, rgba) {
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(size, 0);
  ihdr.writeUInt32BE(size, 4);
  ihdr[8] = 8;
  ihdr[9] = 6;
  const stride = size * 4;
  const raw = Buffer.alloc((stride + 1) * size);
  for (let y = 0; y < size; y++) {
    raw[y * (stride + 1)] = 0;
    rgba.copy(raw, y * (stride + 1) + 1, y * stride, (y + 1) * stride);
  }
  return Buffer.concat([sig, chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

/**
 * Generates a dynamic 32x32 Windows System Tray ring icon representing remaining Gemini Quota %.
 * Green >= 50%, Orange 20-49%, Red < 20%.
 */
function buildQuotaRingPng(percent = null, size = 32) {
  const rgba = Buffer.alloc(size * size * 4);
  const cx = size / 2;
  const cy = size / 2;
  const outerR = size * 0.47;
  const ringOuter = size * 0.42;
  const ringInner = size * 0.25;

  const pct = typeof percent === 'number' ? Math.max(0, Math.min(100, percent)) : null;
  let arcColor = [59, 130, 246]; // blue when unknown
  if (pct !== null) {
    if (pct >= 50) arcColor = [34, 197, 94]; // green
    else if (pct >= 20) arcColor = [249, 115, 22]; // orange
    else arcColor = [239, 68, 68]; // red
  }

  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      const dx = x + 0.5 - cx;
      const dy = y + 0.5 - cy;
      const dist = Math.hypot(dx, dy);
      const idx = (y * size + x) * 4;
      if (dist > outerR) continue;

      // Dark circle backdrop
      let r = 13, g = 15, b = 20, a = 255;

      if (dist >= ringInner && dist <= ringOuter) {
        // Angle starting at 12 o'clock clockwise in [0, 1)
        let angle = Math.atan2(dy, dx) + Math.PI / 2;
        if (angle < 0) angle += Math.PI * 2;
        const frac = angle / (Math.PI * 2);

        if (pct === null || frac <= pct / 100) {
          [r, g, b] = arcColor;
        } else {
          r = 46; g = 52; b = 66;
        }
      } else if (dist < ringInner * 0.55) {
        // Tiny colored center dot matching status
        [r, g, b] = arcColor;
      }

      rgba[idx] = r;
      rgba[idx + 1] = g;
      rgba[idx + 2] = b;
      rgba[idx + 3] = a;
    }
  }
  return encodePng(size, rgba);
}

module.exports = { buildQuotaRingPng };
