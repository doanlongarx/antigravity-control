import QRCode from 'qrcode';
import { detectNetworkAddresses } from '../utils/network.js';

export function buildPairingUri(config, { includeSecrets = true } = {}) {
  const net = detectNetworkAddresses();
  const params = new URLSearchParams({
    id: config.deviceId,
    name: config.deviceName,
    host: net.primaryLan,
    port: String(config.bridge?.port || 4810),
    token: config.bridge?.token || '',
    driveRoot: config.driveRootFolderName || 'AntigravityControl',
  });

  if (net.tailscale) {
    params.set('tailscale', net.tailscale);
  }
  if (includeSecrets && config.googleOAuth?.clientId) {
    params.set('googleClientId', config.googleOAuth.clientId);
  }
  if (includeSecrets && config.googleOAuth?.clientSecret) {
    params.set('googleClientSecret', config.googleOAuth.clientSecret);
  }
  if (includeSecrets && config.geminiApiKeyForPairing) {
    params.set('geminiKey', config.geminiApiKeyForPairing);
  }

  return `antigravity-control://pair?${params.toString()}`;
}

export async function renderTerminalQr(uri) {
  return QRCode.toString(uri, { type: 'terminal', small: true });
}

export async function renderSvgQr(uri) {
  return QRCode.toString(uri, {
    type: 'svg',
    margin: 2,
    width: 240,
    color: { dark: '#0B0C0E', light: '#FFFFFF' },
  });
}
