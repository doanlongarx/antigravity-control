let appState = null;
let watchRootsDraft = [];

const $ = (id) => document.getElementById(id);

function showToast(msg) {
  const el = $('toast');
  el.textContent = msg;
  el.classList.remove('hidden');
  clearTimeout(showToast._t);
  showToast._t = setTimeout(() => el.classList.add('hidden'), 3400);
}

function formatMb(bytes) {
  if (!bytes) return '0 MB';
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

function switchTab(tab) {
  document.querySelectorAll('.nav-btn').forEach((b) => {
    b.classList.toggle('active', b.dataset.tab === tab);
  });
  document.querySelectorAll('.tab-panel').forEach((p) => {
    p.classList.toggle('active', p.id === `tab-${tab}`);
  });
}

document.querySelectorAll('.nav-btn').forEach((btn) => {
  btn.addEventListener('click', () => switchTab(btn.dataset.tab));
});

function renderRootsDraft() {
  const container = $('watchRootsList');
  container.innerHTML = '';
  watchRootsDraft.forEach((root, idx) => {
    const row = document.createElement('div');
    row.className = 'root-item';
    const span = document.createElement('span');
    span.textContent = root;
    const btn = document.createElement('button');
    btn.className = 'btn danger-outline small';
    btn.textContent = 'Xóa';
    btn.disabled = watchRootsDraft.length <= 1;
    btn.onclick = () => {
      watchRootsDraft.splice(idx, 1);
      renderRootsDraft();
    };
    row.append(span, btn);
    container.appendChild(row);
  });
}

function renderState(s) {
  appState = s;
  $('sbVersion').textContent = `v${s.appVersion}`;
  $('headerDeviceMeta').textContent = `Máy tính: ${s.config.deviceName} · Protocol v${s.protocol.protocolVersion} · Cấu hình: ${s.configPath}`;

  // Sidebar status dots
  $('dotDrive').className = `dot ${s.drive.signedIn ? 'green' : 'orange'}`;
  $('sbDriveStatus').textContent = s.drive.signedIn
    ? `Drive: ${s.drive.summary?.status || 'sẵn sàng'}`
    : 'Drive: Chưa đăng nhập';

  $('dotBridge').className = `dot ${s.bridge.running ? 'green' : ''}`;
  $('sbBridgeStatus').textContent = s.bridge.running
    ? `Bridge: Bật (:${s.bridge.port})`
    : 'Bridge: Đang tắt';

  // KPIs
  $('kpiDriveState').textContent = s.drive.signedIn ? 'Đang hoạt động' : 'Chưa kết nối';
  $('kpiDriveSub').textContent = s.drive.signedIn
    ? `${s.drive.account?.email || 'Google Account'} · Thư mục ${s.config.driveRootFolderName}/`
    : 'Vào tab Google Drive & Cài đặt để đăng nhập';

  $('kpiProjectsCount').textContent = String(s.projects.length);
  $('kpiWatchRoots').textContent = (s.config.watchRoots || []).join(' · ');

  $('kpiBridgeState').textContent = s.bridge.running ? 'Trực tuyến' : 'Đã tắt';
  const tsPart = s.bridge.network?.tailscale ? ` · Tailscale ${s.bridge.network.tailscale}` : '';
  $('kpiBridgeEndpoint').textContent = `LAN ${s.bridge.network?.primaryLan || '127.0.0.1'}:${s.bridge.port}${tsPart}`;

  // Projects list
  const projEl = $('projectsList');
  projEl.innerHTML = '';
  if (!s.projects.length) {
    projEl.innerHTML = '<div class="muted">Chưa phát hiện dự án nào trong thư mục theo dõi. Hãy tạo thư mục dự án hoặc thêm đường dẫn mới.</div>';
  } else {
    for (const p of s.projects) {
      const row = document.createElement('div');
      row.className = 'proj-row';
      row.innerHTML = `
        <div class="proj-main">
          <div class="proj-name">${escapeHtml(p.name)}</div>
          <div class="proj-path">${escapeHtml(p.localPath)}</div>
          <div class="proj-meta">
            <span class="tag">${p.fileCount} tệp hợp lệ</span>
            ${p.git?.isGitRepo ? `<span class="tag green">git: ${escapeHtml(p.git.branch || 'main')}</span>` : ''}
            ${p.git?.dirtyCount > 0 ? `<span class="tag orange">${p.git.dirtyCount} thay đổi</span>` : ''}
            ${p.lastSyncAt ? `<span class="tag">Đồng bộ: ${new Date(p.lastSyncAt).toLocaleTimeString('vi-VN')}</span>` : ''}
          </div>
        </div>
        <button class="btn secondary small">Mở thư mục</button>
      `;
      row.querySelector('button').onclick = () => window.antigravityWin.openPath(p.localPath);
      projEl.appendChild(row);
    }
  }

  // Command project dropdown
  const sel = $('cmdProjectSelect');
  const prevSel = sel.value;
  sel.innerHTML = '<option value="">Thư mục gốc</option>';
  s.projects.forEach((p) => {
    const opt = document.createElement('option');
    opt.value = p.name;
    opt.textContent = p.name;
    sel.appendChild(opt);
  });
  if (prevSel) sel.value = prevSel;

  // Live logs
  $('liveLogs').textContent = (s.logs || []).join('\n') || 'Đang chờ sự kiện…';

  // Pairing QR tab
  $('pairQrBox').innerHTML = s.pairing.qrSvg;
  $('apkQrBox').innerHTML = s.pairing.apkQrSvg;
  $('networkKv').innerHTML = `
    <div class="kv"><span>Tên máy tính</span><code>${escapeHtml(s.config.deviceName)}</code></div>
    <div class="kv"><span>IP LAN (Wi-Fi)</span><code>${escapeHtml(s.bridge.network?.primaryLan || '127.0.0.1')}:${s.bridge.port}</code></div>
    <div class="kv"><span>IP Tailscale</span><code>${escapeHtml(s.bridge.network?.tailscale || 'Chưa phát hiện')}</code></div>
    <div class="kv"><span>Bridge Token</span><code>${escapeHtml(s.config.bridge?.token || '')}</code></div>
    <div class="kv"><span>Protocol</span><code>v${s.protocol.protocolVersion} · Android 8.0+</code></div>
  `;

  // Bridge tab
  $('toggleBridgeSwitch').checked = Boolean(s.bridge.running);
  $('bridgeStatusBig').textContent = s.bridge.running ? 'Đang chạy' : 'Đã tắt';
  $('bridgePortInfo').textContent = `Cổng ${s.bridge.port} · Setup Web http://localhost:${s.bridge.port}/setup`;
  $('agyVersionVal').textContent = s.bridge.agyVersion ? `v${s.bridge.agyVersion}` : 'Chưa tìm thấy';
  $('bridgeClientsCount').textContent = String(s.bridge.connectedClients || 0);

  // Settings tab (populate once or when not actively typing)
  $('driveAccountBanner').innerHTML = s.drive.signedIn
    ? `<strong style="color:#4ade80">● Đã đăng nhập Google Drive:</strong> ${escapeHtml(s.drive.account?.email || 'Google Account')} — Tự đồng bộ 2 chiều vào <code>${escapeHtml(s.config.driveRootFolderName)}/</code>.`
    : `<strong style="color:#fb923c">● Chưa đăng nhập Google Drive:</strong> Nhập OAuth Desktop Client ID &amp; Secret bên dưới rồi nhấn <strong>Đăng nhập Google Drive</strong>.`;
  $('btnSignOutDrive').classList.toggle('hidden', !s.drive.signedIn);

  if (!document.activeElement || document.activeElement === document.body) {
    $('inClientId').value = s.config.googleOAuth?.clientId || '';
    $('inClientSecret').value = s.config.googleOAuth?.clientSecret || '';
    $('inDeviceName').value = s.config.deviceName || '';
    $('inDriveRoot').value = s.config.driveRootFolderName || 'AntigravityControl';
    $('inSyncInterval').value = s.config.syncIntervalSeconds || 20;
    $('inMaxSize').value = s.config.maxFileSizeMB || 10;
    $('inExtraIgnore').value = (s.config.extraIgnorePatterns || []).join('\n');
    $('inBridgePort').value = s.config.bridge?.port || 4810;
    $('inAgyPath').value = s.config.bridge?.agyPath || 'agy';
    $('inGeminiKey').value = s.config.geminiApiKeyForPairing || '';
    $('inAutoStart').checked = Boolean(s.autoStartEnabled);
    watchRootsDraft = [...(s.config.watchRoots || [])];
    renderRootsDraft();
  }

  $('ignoredChips').innerHTML = (s.defaultIgnoredDirs || [])
    .map((d) => `<span class="chip">${escapeHtml(d)}/</span>`)
    .join('');

  renderUpdater(s.updater);
  renderQuota(s.quota);
  renderModelsCatalog(s.modelsCatalog);
}

function renderModelsCatalog(cat) {
  if (!cat) return;
  const models = cat.models || [];
  const updated = cat.updatedAtIso ? new Date(cat.updatedAtIso).toLocaleTimeString('vi-VN') : '—';
  $('modelsCatalogMeta').textContent = `${models.length} mô hình · Nguồn: ${cat.source || 'builtin'} · Cập nhật lúc ${updated}`;

  const el = $('modelsCatalogList');
  el.innerHTML = '';
  const labels = cat.effortLabels || { low: 'Low', medium: 'Medium', high: 'High', xhigh: 'Extra High' };
  for (const m of models) {
    const row = document.createElement('div');
    row.className = 'proj-row';
    const effortsHtml = (m.supportedEfforts || [])
      .map((e) => `<span class="tag${e === m.defaultEffort ? ' green' : ''}">${escapeHtml(labels[e] || e)}</span>`)
      .join('');
    row.innerHTML = `
      <div class="proj-main">
        <div class="proj-name">
          ${escapeHtml(m.displayName)}
          ${m.isNew ? '<span class="tag green" style="margin-left:6px">New</span>' : ''}
        </div>
        <div class="proj-meta">${effortsHtml}</div>
      </div>
      <span class="pill">${escapeHtml(m.id)}</span>
    `;
    el.appendChild(row);
  }
}

function quotaColor(pct) {
  if (pct >= 50) return '#22c55e';
  if (pct >= 20) return '#f97316';
  return '#ef4444';
}

function renderQuotaMetricHtml(label, bucket) {
  if (!bucket) return '';
  const pct = bucket.percentLeft ?? 0;
  const col = quotaColor(pct);
  return `
    <div>
      <div class="q-metric-row">
        <span>${label}</span>
        <span><strong style="color:${col}">${pct}%</strong> <span class="muted small">${escapeHtml(bucket.resetText || '')}</span></span>
      </div>
      <div class="q-bar"><div class="q-fill" style="width:${pct}%;background:${col}"></div></div>
    </div>
  `;
}

function renderQuota(q) {
  if (!q) return;
  const accounts = q.accounts || [];
  const badge = $('quotaNavBadge');
  if (accounts.length > 0) {
    const first = accounts.find((a) => a.source === 'Desktop (agy)') || accounts[0];
    const pct = first.gemini5h?.percentLeft ?? first.geminiWeekly?.percentLeft;
    badge.textContent = pct !== undefined && pct !== null ? `${pct}%` : `${accounts.length}`;
    badge.classList.remove('hidden');
  } else {
    badge.textContent = '0';
  }

  $('chkQuotaHover').checked = Boolean(q.autoShowOnHover);
  $('chkQuotaClaude').checked = Boolean(q.showClaude);
  $('selQuotaInterval').value = String(q.refreshIntervalSeconds || 120);

  const grid = $('quotaAccountsGrid');
  grid.innerHTML = '';
  if (!accounts.length) {
    grid.innerHTML = '<div class="card muted">Chưa có tài khoản Quota nào. Nhập Gmail ở trên và bấm <strong>Mở đăng nhập</strong> để theo dõi độc lập.</div>';
    return;
  }

  for (const a of accounts) {
    const card = document.createElement('div');
    card.className = 'q-card';
    card.innerHTML = `
      <div class="q-head">
        <div>
          <div class="q-email">${escapeHtml(a.email)}</div>
          <div class="proj-meta">
            <span class="tag">${escapeHtml(a.source || 'Độc lập')}</span>
            ${a.plan ? `<span class="tag green">${escapeHtml(a.plan)}</span>` : ''}
            ${a.needsRelogin ? '<span class="tag orange">Cần đăng nhập lại</span>' : ''}
          </div>
        </div>
      </div>
      ${renderQuotaMetricHtml('Gemini Weekly Limit', a.geminiWeekly)}
      ${renderQuotaMetricHtml('Gemini 5-Hour Limit', a.gemini5h)}
      ${q.showClaude ? renderQuotaMetricHtml('Claude / GPT Weekly', a.claudeWeekly) : ''}
      ${q.showClaude ? renderQuotaMetricHtml('Claude / GPT 5-Hour', a.claude5h) : ''}
      <div class="btn-row" style="margin-top:4px;justify-content:space-between">
        <span class="muted small">Cập nhật: ${a.updatedAtIso ? new Date(a.updatedAtIso).toLocaleTimeString('vi-VN') : '—'}</span>
        <div style="display:flex;gap:6px">
          <button class="btn secondary small" data-action="login">Đăng nhập</button>
          <button class="btn danger-outline small" data-action="remove">Xóa</button>
        </div>
      </div>
    `;
    card.querySelector('[data-action="login"]').onclick = () => {
      window.antigravityWin.quotaAddAccount(a.email);
    };
    card.querySelector('[data-action="remove"]').onclick = async () => {
      const next = await window.antigravityWin.quotaRemoveAccount(a.id);
      renderState(next);
      showToast(`Đã xóa tài khoản ${a.email}`);
    };
    grid.appendChild(card);
  }
}

function renderUpdater(u) {
  if (!u) return;
  $('updWinCur').textContent = `v${u.currentVersion}`;
  $('updProto').textContent = `Protocol v${appState?.protocol?.protocolVersion || 2}`;
  $('updLatestTag').textContent = u.latestRelease?.tagName || '—';
  $('updStatusMsg').textContent = u.message || 'Sẵn sàng kiểm tra';
  $('updApkStatus').textContent = u.latestRelease?.androidAsset
    ? `${u.latestRelease.tagName} (${formatMb(u.latestRelease.androidAsset.size)})`
    : '—';

  if (u.latestRelease?.changelog) {
    $('updChangelog').textContent = u.latestRelease.changelog;
  }

  const hasWinUpdate = u.status === 'update_available' || u.status === 'ready_to_install';
  $('updateNavBadge').classList.toggle('hidden', !hasWinUpdate);
  $('btnInstallUpdate').classList.toggle('hidden', !hasWinUpdate);

  const downloading = u.status === 'downloading';
  $('updProgressWrap').classList.toggle('hidden', !downloading);
  if (downloading) {
    const pct = Math.round((u.downloadProgress || 0) * 100);
    $('updProgressFill').style.width = `${pct}%`;
    $('updProgressText').textContent = `Đang tải bộ cài Windows: ${pct}% (${formatMb(u.downloadedBytes)} / ${formatMb(u.totalBytes)})`;
  }
}

function escapeHtml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

// Actions
$('btnQuickSync').onclick = $('btnDashSync').onclick = async () => {
  showToast('Đang đồng bộ 2 chiều Google Drive…');
  const res = await window.antigravityWin.syncNow();
  if (res.state) renderState(res.state);
  if (res.summary?.error) showToast(`Lỗi đồng bộ: ${res.summary.error}`);
  else showToast(`Đồng bộ xong: ↑${res.summary?.uploaded || 0} ↓${res.summary?.downloaded || 0}`);
};

$('btnDashQr').onclick = () => switchTab('pairing');
$('btnClearLogs').onclick = () => { $('liveLogs').textContent = ''; };

$('btnCopyPairUri').onclick = async () => {
  if (appState?.pairing?.uri) {
    await navigator.clipboard.writeText(appState.pairing.uri);
    showToast('Đã sao chép liên kết ghép đôi!');
  }
};

$('btnRotateToken').onclick = async () => {
  const next = await window.antigravityWin.rotateBridgeToken();
  renderState(next);
  showToast('Đã tạo Bridge Token mới — hãy quét lại QR trên Android.');
};

$('btnOpenApkRelease').onclick = () => {
  window.antigravityWin.openExternal(
    appState?.pairing?.apkUrl || 'https://github.com/doanlongarx/antigravity-control/releases/latest'
  );
};

$('toggleBridgeSwitch').onchange = async (e) => {
  const next = await window.antigravityWin.toggleBridge(e.target.checked);
  renderState(next);
  showToast(e.target.checked ? 'Đã bật Desktop Bridge' : 'Đã tắt Desktop Bridge');
};

$('btnRefreshModels').onclick = async () => {
  showToast('Đang tải danh sách mô hình AI mới nhất từ agy CLI & Google…');
  const next = await window.antigravityWin.refreshModelsCatalog();
  renderState(next);
  showToast(`Đã cập nhật ${next.modelsCatalog?.models?.length || 0} mô hình AI mới nhất!`);
};

$('btnRunCmd').onclick = async () => {
  const command = $('cmdInput').value.trim();
  if (!command) return;
  $('cmdOutput').textContent = `$ ${command}\nĐang thực thi…`;
  const res = await window.antigravityWin.runQuickCommand({
    projectName: $('cmdProjectSelect').value || null,
    command,
  });
  $('cmdOutput').textContent = `$ ${command}\n\n${res.output || '(Không có đầu ra)'}\n\n[Exit code: ${res.exitCode}]`;
};

$('btnAddWatchRoot').onclick = async () => {
  const picked = await window.antigravityWin.pickFolder();
  if (picked && !watchRootsDraft.includes(picked)) {
    watchRootsDraft.push(picked);
    renderRootsDraft();
  }
};

$('btnSaveSettings').onclick = async () => {
  const next = await window.antigravityWin.saveConfig({
    deviceName: $('inDeviceName').value,
    watchRoots: watchRootsDraft,
    driveRootFolderName: $('inDriveRoot').value,
    syncIntervalSeconds: Number($('inSyncInterval').value) || 20,
    maxFileSizeMB: Number($('inMaxSize').value) || 10,
    extraIgnorePatterns: $('inExtraIgnore').value.split(/\r?\n/).filter(Boolean),
    googleOAuth: {
      clientId: $('inClientId').value,
      clientSecret: $('inClientSecret').value,
    },
    bridge: {
      port: Number($('inBridgePort').value) || 4810,
      agyPath: $('inAgyPath').value || 'agy',
    },
    geminiApiKeyForPairing: $('inGeminiKey').value,
    autoStartEnabled: $('inAutoStart').checked,
  });
  renderState(next);
  showToast('Đã lưu cài đặt thành công!');
};

$('btnSignInDrive').onclick = async () => {
  await window.antigravityWin.saveConfig({
    googleOAuth: {
      clientId: $('inClientId').value,
      clientSecret: $('inClientSecret').value,
    },
  });
  showToast('Đang mở trình duyệt đăng nhập Google Drive…');
  const res = await window.antigravityWin.signInDrive();
  if (res.ok) {
    renderState(res.state);
    showToast('Đã kết nối Google Drive thành công!');
  } else {
    showToast(`Lỗi đăng nhập Drive: ${res.error}`);
  }
};

$('btnSignOutDrive').onclick = async () => {
  const next = await window.antigravityWin.signOutDrive();
  renderState(next);
  showToast('Đã đăng xuất Google Drive.');
};

$('btnOpenCloudConsole').onclick = () => {
  window.antigravityWin.openExternal('https://console.cloud.google.com/apis/credentials');
};

$('btnCheckUpdate').onclick = async () => {
  showToast('Đang kiểm tra bản phát hành mới trên GitHub…');
  const st = await window.antigravityWin.checkUpdates();
  renderUpdater(st);
  showToast(st.message || 'Đã kiểm tra xong.');
};

$('btnInstallUpdate').onclick = async () => {
  showToast('Đang tải bộ cài Antigravity Control Support (.exe)…');
  const res = await window.antigravityWin.downloadAndInstallUpdate();
  if (!res.ok) showToast(`Lỗi cập nhật: ${res.error}`);
};

$('btnOpenGitHubReleases').onclick = () => {
  window.antigravityWin.openExternal('https://github.com/doanlongarx/antigravity-control/releases');
};

// Antigravity Quota tab handlers
$('btnQuotaRefreshAll').onclick = async () => {
  showToast('Đang làm mới hạn mức Quota tất cả tài khoản…');
  const next = await window.antigravityWin.quotaRefreshAll();
  renderState(next);
  showToast('Đã làm mới Antigravity Quota & đồng bộ Google Drive!');
};

$('btnQuotaAddAccount').onclick = () => {
  const email = $('inQuotaNewEmail').value.trim();
  window.antigravityWin.quotaAddAccount(email);
  showToast(email ? `Đang mở phiên độc lập cho ${email}…` : 'Đang mở cửa sổ thêm tài khoản Google…');
};

$('chkQuotaHover').onchange = async (e) => {
  const next = await window.antigravityWin.quotaUpdatePrefs({ autoShowOnHover: e.target.checked });
  renderState(next);
};

$('chkQuotaClaude').onchange = async (e) => {
  const next = await window.antigravityWin.quotaUpdatePrefs({ showClaude: e.target.checked });
  renderState(next);
};

$('selQuotaInterval').onchange = async (e) => {
  const next = await window.antigravityWin.quotaUpdatePrefs({ refreshIntervalSeconds: Number(e.target.value) });
  renderState(next);
  showToast('Đã cập nhật chu kỳ làm mới Quota.');
};

// Live events from Electron Main
window.antigravityWin.onStateChanged((s) => renderState(s));
window.antigravityWin.onUpdateProgress((u) => renderUpdater(u));
window.antigravityWin.onNavigateTab((tab) => switchTab(tab));
window.antigravityWin.onLogLine((line) => {
  const pre = $('liveLogs');
  pre.textContent = pre.textContent ? `${pre.textContent}\n${line}` : line;
  pre.scrollTop = pre.scrollHeight;
});

// Initial load
window.antigravityWin.getState().then(renderState);
