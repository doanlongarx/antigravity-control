import os from 'node:os';

function isTailscaleIp(ip) {
  // Tailscale uses CGNAT 100.64.0.0/10 (100.64.0.0 - 100.127.255.255)
  const parts = ip.split('.').map(Number);
  return parts.length === 4 && parts[0] === 100 && parts[1] >= 64 && parts[1] <= 127;
}

function isPrivateLanIp(ip) {
  return (
    ip.startsWith('192.168.') ||
    ip.startsWith('10.') ||
    /^172\.(1[6-9]|2\d|3[0-1])\./.test(ip)
  );
}

export function detectNetworkAddresses() {
  const ifaces = os.networkInterfaces();
  const lanIps = [];
  const tailscaleIps = [];

  for (const [name, list] of Object.entries(ifaces)) {
    if (!list) continue;
    const lowerName = name.toLowerCase();
    for (const addr of list) {
      if (addr.family !== 'IPv4' || addr.internal) continue;
      if (isTailscaleIp(addr.address) || lowerName.includes('tailscale')) {
        tailscaleIps.push({ interface: name, address: addr.address });
      } else if (isPrivateLanIp(addr.address)) {
        // Deprioritize virtual adapters (vEthernet, WSL, Hyper-V, VirtualBox, VMware)
        const isVirtual = /vethernet|wsl|hyper-v|virtual|vmware|vbox|docker|loopback/.test(lowerName);
        lanIps.push({ interface: name, address: addr.address, priority: isVirtual ? 10 : 1 });
      }
    }
  }

  lanIps.sort((a, b) => a.priority - b.priority);

  return {
    primaryLan: lanIps[0]?.address || '127.0.0.1',
    tailscale: tailscaleIps[0]?.address || null,
    allLan: lanIps.map((x) => x.address),
    allTailscale: tailscaleIps.map((x) => x.address),
  };
}
