let appState = null;
let watchRootsDraft = [];
let isSigningInGoogle = false;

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
  $('kpiDriveState').textContent = s.drive.signedIn
    ? (s.drive.summary?.changesApiActive ? 'Changes API · 7s' : 'Đang hoạt động')
    : 'Chưa kết nối';
  $('kpiDriveSub').textContent = s.drive.signedIn
    ? `${s.drive.account?.email || 'Google Account'} · ${s.config.driveRootFolderName}/ + registry.json & commands/`
    : 'Vào tab Tài khoản Google (OIDC) để đăng nhập';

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
  const oidc = s.drive.oidc || {};
  $('driveAccountBanner').innerHTML = s.drive.signedIn
    ? `<strong style="color:#4ade80">● Đã đăng nhập bằng Google (${s.drive.oidcSignedIn ? 'OAuth 2.0 / OIDC ✓' : 'OAuth 2.0'}):</strong> ${escapeHtml(oidc.name || '')} ${oidc.email ? `(${escapeHtml(oidc.email)})` : ''} — Tự đồng bộ 2 chiều vào <code>${escapeHtml(s.config.driveRootFolderName)}/</code>.`
    : `<strong style="color:#fb923c">● Chưa đăng nhập bằng Google (OAuth 2.0 / OIDC):</strong> Nhập Desktop OAuth Client ID (hoặc bấm <strong>Nhập file JSON</strong>) rồi nhấn <strong>Đăng nhập bằng Google (OIDC)</strong>.`;
  $('btnSignOutDrive').classList.toggle('hidden', !s.drive.signedIn);

  if (!document.activeElement || document.activeElement === document.body) {
    $('inClientId').value = s.config.googleOAuth?.clientId || '';
    $('inClientSecret').value = s.config.googleOAuth?.clientSecret || '';
    $('inOidcClientId').value = s.config.googleOAuth?.clientId || '';
    $('inOidcClientSecret').value = s.config.googleOAuth?.clientSecret || '';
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

  renderGoogleOidc(s);
  renderUpdater(s.updater);
  renderQuota(s.quota);
  renderModelsCatalog(s.modelsCatalog);
  renderLiveMirror(s.liveMirror);
  renderInternetRemote(s.internet);
}

function renderInternetRemote(inet) {
  if (!inet) return;
  const sw = $('toggleInternetSwitch');
  if (sw) sw.checked = Boolean(inet.enabled);
  const ka = $('toggleKeepAwakeSwitch');
  if (ka) ka.checked = Boolean(inet.keepAwake);
  const st = $('inetStatusText');
  if (st) st.textContent = inet.statusMessage || '';

  const kv = $('inetKvList');
  if (kv) {
    const rdp = inet.rdp || {};
    const duo = inet.duoRelay || {};
    const inj = inet.desktopInjector || {};
    const injSw = $('toggleDirectInjectSwitch');
    if (injSw) injSw.checked = inj.directDesktopInject !== false;
    const duoSw = $('toggleDuoRelaySwitch');
    if (duoSw) duoSw.checked = duo.enabled !== false;
    kv.innerHTML = `
      <div class="kv"><span>Antigravity zin (Nhập trực tiếp)</span><code style="color:${inj.nativeWindowOpen ? '#4ade80' : '#fb923c'}">${inj.nativeWindowOpen ? `● Đang mở: ${escapeHtml(inj.nativeWindowTitle || 'Antigravity IDE')}` : 'Chưa mở cửa sổ Antigravity IDE (dùng fallback agy.exe)'}</code></div>
      <div class="kv"><span>⚡ DUO Relay (AES-256-GCM / MQTT)</span><code style="color:${duo.ready ? '#4ade80' : '#fb923c'}">${duo.ready ? `● Sẵn sàng Internet (${duo.brokersConnected}/${duo.totalBrokers} broker) — không phụ thuộc Cloudflare!` : 'Đang kết nối broker…'}</code></div>
      <div class="kv"><span>Đường hầm toàn cầu (HTTPS/WSS)</span><code>${escapeHtml(inet.tunnelUrl || (inet.enabled ? (inet.state === 'rate_limited' ? 'Cloudflare tạm giới hạn 429 (đã có DUO Relay)' : 'Đang khởi tạo…') : 'Đang tắt'))}</code></div>
      <div class="kv"><span>Windows RDP (:3389)</span><code>${rdp.enabled ? `● Sẵn sàng (User: ${escapeHtml(rdp.username || 'ADMIN')})` : 'Chưa bật — bấm nút Tự động bật Windows RDP'}</code></div>
      ${inj.lastDraft ? `<div class="kv"><span>Đang gõ trên Android (Live Draft)</span><code style="color:#78b0ff">${escapeHtml(inj.lastDraft.slice(0, 120))}</code></div>` : ''}
    `;
  }
}

function renderLiveMirror(live) {
  const pcSessions = live?.pcSessions || [];
  const androidSessions = live?.androidSessions || [];
  const inbox = live?.androidInbox || [];
  const lp = live?.livePrefs || {};
  const runningCount = pcSessions.filter((x) => x.status === 'RUNNING').length;

  // Populate 2-way synced Model / Effort / Mode / Project selectors
  const selModel = $('selLiveModel');
  if (selModel && appState?.modelsCatalog?.models?.length) {
    const models = appState.modelsCatalog.models;
    const prevOpts = selModel.options.length;
    if (prevOpts !== models.length) {
      selModel.innerHTML = models.map((m) => `<option value="${escapeHtml(m.id)}">${escapeHtml(m.displayName)}</option>`).join('');
    }
    if (lp.defaultModel) selModel.value = lp.defaultModel;
  }
  if ($('selLiveEffort') && lp.defaultEffort) $('selLiveEffort').value = lp.defaultEffort;
  if ($('selLiveMode') && lp.permissionPreset) $('selLiveMode').value = lp.permissionPreset;
  const selProj = $('selLiveProject');
  if (selProj && appState?.projects) {
    const optsHtml = ['<option value="">Tất cả dự án</option>']
      .concat(appState.projects.map((p) => `<option value="${escapeHtml(p.name)}">${escapeHtml(p.name)}</option>`))
      .join('');
    if (selProj.innerHTML !== optsHtml) selProj.innerHTML = optsHtml;
    selProj.value = lp.selectedProject || '';
  }
  if ($('livePrefsMeta') && lp.updatedAtMs) {
    $('livePrefsMeta').textContent = `Đồng bộ gần nhất lúc ${new Date(lp.updatedAtMs).toLocaleTimeString('vi-VN')} (nguồn: ${lp.updatedBy || 'PC'}) — mọi thay đổi tự cập nhật tức thì sang điện thoại Android.`;
  }

  const badge = $('liveNavBadge');
  if (badge) {
    badge.classList.toggle('hidden', pcSessions.length === 0);
    badge.textContent = runningCount > 0 ? `LIVE ${runningCount}` : String(pcSessions.length);
  }

  const pcEl = $('livePcSessionsList');
  if (pcEl) {
    pcEl.innerHTML = '';
    if (!pcSessions.length) {
      pcEl.innerHTML = '<div class="muted">Chưa phát hiện phiên Antigravity gốc nào trên máy tính này.</div>';
    } else {
      for (const s of pcSessions) {
        const row = document.createElement('div');
        row.className = 'proj-row';
        const stepsHtml = (s.steps || [])
          .map((st) => {
            const icon = st.done ? '✓' : st.active ? '∷' : '○';
            const cls = st.active ? 'color:#f8fafc;font-weight:600' : 'color:#94a3b8';
            return `<div style="font-size:12px;margin-top:2px;${cls}">${icon} ${escapeHtml(st.title)}</div>`;
          })
          .join('');
        const lastAct = (s.activities || [])[s.activities.length - 1];
        row.innerHTML = `
          <div class="proj-main" style="width:100%">
            <div class="proj-name">
              ${s.status === 'RUNNING' ? '<span class="tag green">● ĐANG CHẠY</span> ' : '<span class="tag">Rảnh</span> '}
              ${escapeHtml(s.title)}
            </div>
            <div class="proj-meta" style="margin-top:4px">
              ${s.projectName ? `<span class="tag">${escapeHtml(s.projectName)}</span>` : ''}
              <span class="tag">${escapeHtml(s.model || '')} ${escapeHtml(s.effort || '')}</span>
              <span class="tag">${(s.messages || []).length} tin nhắn</span>
              <span class="tag">Cập nhật: ${new Date(s.updatedAtMs || Date.now()).toLocaleTimeString('vi-VN')}</span>
            </div>
            ${stepsHtml ? `<div style="margin-top:8px;padding:8px 10px;border:1px solid #2a303c;border-radius:10px;background:#0d1016">${stepsHtml}</div>` : ''}
            ${lastAct ? `<div class="muted small" style="margin-top:6px">${escapeHtml(lastAct.label)} ›</div>` : ''}
            ${s.liveFocus ? `<div style="margin-top:4px;font-size:12.5px;color:#cbd5e1">${escapeHtml(s.liveFocus)}</div>` : ''}
          </div>
        `;
        pcEl.appendChild(row);
      }
    }
  }

  const inboxEl = $('liveAndroidInboxList');
  if (inboxEl) {
    inboxEl.innerHTML = '';
    for (const item of inbox.slice(0, 6)) {
      const row = document.createElement('div');
      row.className = 'proj-row';
      row.innerHTML = `
        <div class="proj-main">
          <div class="proj-name"><span class="tag orange">Lệnh mới từ Android</span> ${escapeHtml(item.projectName || 'Chung')}</div>
          <div class="proj-path" style="color:#e2e8f0;margin-top:4px">${escapeHtml(item.prompt)}</div>
        </div>
        <button class="btn secondary small">Copy lệnh</button>
      `;
      row.querySelector('button').onclick = () => {
        navigator.clipboard?.writeText(item.prompt);
        showToast('Đã copy lệnh từ Android — dán trực tiếp vào Antigravity Desktop!');
      };
      inboxEl.appendChild(row);
    }
  }

  const andEl = $('liveAndroidSessionsList');
  if (andEl) {
    andEl.innerHTML = '';
    if (!androidSessions.length) {
      andEl.innerHTML = '<div class="muted">Chưa có hội thoại nào đồng bộ từ Android (khi bạn trò chuyện trên điện thoại, lịch sử sẽ tự động đồng bộ về đây qua Google Drive).</div>';
    } else {
      for (const a of androidSessions.slice(0, 8)) {
        const lastMsg = (a.messages || [])[(a.messages || []).length - 1];
        const row = document.createElement('div');
        row.className = 'proj-row';
        row.innerHTML = `
          <div class="proj-main">
            <div class="proj-name">📱 ${escapeHtml(a.title || a.id)}</div>
            <div class="proj-meta">
              ${a.projectName ? `<span class="tag">${escapeHtml(a.projectName)}</span>` : ''}
              <span class="tag">${(a.messages || []).length} tin nhắn</span>
              <span class="tag">${new Date(a.updatedAtMs || Date.now()).toLocaleTimeString('vi-VN')}</span>
            </div>
            ${lastMsg?.text ? `<div class="muted small" style="margin-top:4px">${escapeHtml(String(lastMsg.text).slice(0, 140))}</div>` : ''}
          </div>
        `;
        andEl.appendChild(row);
      }
    }
  }
}

function renderAvatarHtml(el, oidc) {
  if (oidc.picture && /^https:\/\/[a-z0-9.-]*googleusercontent\.com\//i.test(oidc.picture)) {
    el.innerHTML = `<img src="${escapeHtml(oidc.picture)}" alt="" />`;
  } else {
    const ch = (oidc.name || oidc.email || 'G').trim().charAt(0).toUpperCase() || 'G';
    el.textContent = ch;
  }
}

function renderGoogleOidc(s) {
  const signedIn = Boolean(s.drive.signedIn);
  const oidc = s.drive.oidc || s.drive.account || {};

  $('dashGoogleSignInBanner').classList.toggle('hidden', signedIn);
  $('oidcNavBadge').classList.toggle('hidden', !signedIn);
  $('oidcNavBadge').textContent = s.drive.oidcSignedIn ? 'OIDC ✓' : 'OK';

  // Sidebar account pill
  if (signedIn) {
    renderAvatarHtml($('sbAvatar'), oidc);
    $('sbAccName').textContent = oidc.name || oidc.email || 'Tài khoản Google';
    $('sbAccSub').textContent = oidc.email || 'Google OIDC Verified';
  } else {
    $('sbAvatar').textContent = 'G';
    $('sbAccName').textContent = 'Đăng nhập bằng Google';
    $('sbAccSub').textContent = 'OAuth 2.0 / OpenID Connect';
  }

  // Dedicated OIDC Account tab
  $('oidcSignedInBox').classList.toggle('hidden', !signedIn);
  $('oidcSignedOutBox').classList.toggle('hidden', signedIn);

  if (signedIn) {
    renderAvatarHtml($('oidcAvatarLg'), oidc);
    $('oidcDisplayName').textContent = oidc.name || 'Tài khoản Google';
    $('oidcEmailText').textContent = oidc.email || 'Đã xác thực Google';
    $('oidcVerifiedBadge').textContent = s.drive.oidcSignedIn
      ? (oidc.emailVerified ? 'OIDC Verified ✓' : 'OIDC Active ✓')
      : 'OAuth 2.0 ✓';
    $('oidcSubTag').textContent = oidc.sub ? `sub: ${oidc.sub.slice(0, 12)}…` : 'Google Account';
    $('oidcDriveFolderTag').textContent = `Drive: ${s.config.driveRootFolderName || 'AntigravityControl'}/`;
  }

  $('btnOidcCancel').classList.toggle('hidden', !isSigningInGoogle);
  $('btnOidcMainSignIn').disabled = isSigningInGoogle;
  $('btnOidcMainSignInText').textContent = isSigningInGoogle
    ? 'Đang chờ xác thực trên trình duyệt…'
    : 'Đăng nhập bằng Google';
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
    const first = accounts.find((a) => a.isActive) || accounts[0];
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
    if (a.isActive) card.style.borderColor = 'rgba(34,197,94,0.65)';
    card.innerHTML = `
      <div class="q-head">
        <div>
          <div class="q-email">${a.isActive ? '<span style="color:#4ade80">●</span> ' : ''}${escapeHtml(a.email)}</div>
          <div class="proj-meta">
            ${a.isActive ? '<span class="tag green">Đang dùng trên Antigravity</span>' : ''}
            ${a.plan ? `<span class="tag">${escapeHtml(a.plan)}</span>` : ''}
            ${a.needsRelogin ? '<span class="tag orange">Cần đăng nhập lại</span>' : ''}
          </div>
        </div>
        ${a.isActive
          ? '<span class="tag green" style="font-weight:700">✓ Đang hoạt động</span>'
          : '<button class="btn primary small" data-action="switch">⇄ Đổi nhanh</button>'
        }
      </div>
      ${renderQuotaMetricHtml('Gemini Weekly Limit', a.geminiWeekly)}
      ${renderQuotaMetricHtml('Gemini 5-Hour Limit', a.gemini5h)}
      ${q.showClaude ? renderQuotaMetricHtml('Claude / GPT Weekly', a.claudeWeekly) : ''}
      ${q.showClaude ? renderQuotaMetricHtml('Claude / GPT 5-Hour', a.claude5h) : ''}
      <div class="btn-row" style="margin-top:4px;justify-content:space-between">
        <span class="muted small">Cập nhật: ${a.updatedAtIso ? new Date(a.updatedAtIso).toLocaleTimeString('vi-VN') : '—'}</span>
        <div style="display:flex;gap:6px">
          <button class="btn secondary small" data-action="login">Phiên Google</button>
          <button class="btn danger-outline small" data-action="remove">Xóa</button>
        </div>
      </div>
    `;
    const swBtn = card.querySelector('[data-action="switch"]');
    if (swBtn) {
      swBtn.onclick = async () => {
        swBtn.disabled = true;
        swBtn.textContent = 'Đang chuyển…';
        showToast(`⇄ Đang tự động chuyển Antigravity sang ${a.email}…`);
        const res = await window.antigravityWin.quotaSwitchAccount(a.email);
        if (res?.state) renderState(res.state);
        showToast(res?.ok ? `✓ ${res.message || `Đã chuyển sang ${a.email}`}` : `⚠ ${res?.error || 'Đổi tài khoản thất bại'}`);
      };
    }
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

async function startGoogleOidcFlow({ clientIdOverride = null, clientSecretOverride = null } = {}) {
  if (isSigningInGoogle) return;
  const cid = (clientIdOverride !== null ? clientIdOverride : ($('inOidcClientId').value || $('inClientId').value)).trim();
  const csec = (clientSecretOverride !== null ? clientSecretOverride : ($('inOidcClientSecret').value || $('inClientSecret').value)).trim();

  if (!cid) {
    switchTab('account');
    $('inOidcClientId').focus();
    showToast('Vui lòng nhập Desktop OAuth Client ID hoặc bấm "Nhập file JSON từ Google Cloud" trước khi đăng nhập.');
    return;
  }

  await window.antigravityWin.saveConfig({
    googleOAuth: { clientId: cid, clientSecret: csec },
  });

  isSigningInGoogle = true;
  if (appState) renderGoogleOidc(appState);
  showToast('Đang mở Google OAuth 2.0 / OIDC trên trình duyệt — hãy chọn tài khoản của bạn…');

  const res = await window.antigravityWin.signInGoogleOidc('');
  isSigningInGoogle = false;
  if (res.ok) {
    renderState(res.state);
    const acc = res.state?.drive?.oidc || res.state?.drive?.account;
    showToast(`Đăng nhập Google (OIDC) thành công: ${acc?.name || acc?.email || 'OK'}!`);
  } else {
    if (appState) renderGoogleOidc(appState);
    showToast(`Đăng nhập Google OIDC thất bại: ${res.error}`);
  }
}

async function importOAuthCredentialsFile() {
  const res = await window.antigravityWin.importOAuthJson();
  if (res.canceled) return;
  if (res.ok) {
    renderState(res.state);
    $('inOidcClientId').value = res.state.config.googleOAuth?.clientId || '';
    $('inOidcClientSecret').value = res.state.config.googleOAuth?.clientSecret || '';
    $('inClientId').value = res.state.config.googleOAuth?.clientId || '';
    $('inClientSecret').value = res.state.config.googleOAuth?.clientSecret || '';
    showToast('Đã nhập cấu hình Google OAuth Desktop JSON thành công! Bấm "Đăng nhập bằng Google" để tiếp tục.');
  } else {
    showToast(`Lỗi nhập tệp JSON: ${res.error}`);
  }
}

$('sbAccountCard').onclick = () => switchTab('account');
$('btnDashGoogleSignIn').onclick = () => startGoogleOidcFlow();
$('btnOidcMainSignIn').onclick = () => startGoogleOidcFlow();
$('btnOidcSwitchAccount').onclick = () => startGoogleOidcFlow();
$('btnOidcSaveAndSignIn').onclick = () =>
  startGoogleOidcFlow({
    clientIdOverride: $('inOidcClientId').value,
    clientSecretOverride: $('inOidcClientSecret').value,
  });

$('btnOidcCancel').onclick = async () => {
  await window.antigravityWin.cancelGoogleSignIn();
  isSigningInGoogle = false;
  if (appState) renderGoogleOidc(appState);
  showToast('Đã hủy phiên đăng nhập Google.');
};

$('btnOidcImportJson').onclick = importOAuthCredentialsFile;
$('btnSettingsImportJson').onclick = importOAuthCredentialsFile;

$('btnOidcSyncNow').onclick = () => $('btnQuickSync').click();
if ($('btnLiveSyncNow')) $('btnLiveSyncNow').onclick = () => $('btnQuickSync').click();

async function pushWinLivePrefs() {
  const patch = {
    defaultModel: $('selLiveModel')?.value || 'gemini-4-neon',
    defaultEffort: $('selLiveEffort')?.value || 'xhigh',
    permissionPreset: $('selLiveMode')?.value || 'TURBO',
    selectedProject: $('selLiveProject')?.value || null,
  };
  const next = await window.antigravityWin.updateLivePrefs(patch);
  renderState(next);
  showToast(`Đã đồng bộ sang Android: ${patch.defaultModel} (${patch.defaultEffort}) · ${patch.permissionPreset}`);
}
['selLiveModel', 'selLiveEffort', 'selLiveMode', 'selLiveProject'].forEach((id) => {
  if ($(id)) $(id).onchange = pushWinLivePrefs;
});

if ($('toggleInternetSwitch')) {
  $('toggleInternetSwitch').onchange = async (e) => {
    showToast(e.target.checked ? 'Đang mở đường hầm Internet toàn cầu (Cloudflare HTTPS/WSS)…' : 'Đã tắt đường hầm Internet.');
    const next = await window.antigravityWin.toggleInternetTunnel(e.target.checked);
    renderState(next);
  };
}
if ($('toggleKeepAwakeSwitch')) {
  $('toggleKeepAwakeSwitch').onchange = async (e) => {
    const next = await window.antigravityWin.toggleKeepAwake(e.target.checked);
    renderState(next);
    showToast(e.target.checked ? 'Đã bật Keep-Awake (máy tính ở nhà luôn sẵn sàng nhận lệnh).' : 'Đã tắt Keep-Awake.');
  };
}
if ($('btnRestartTunnel')) {
  $('btnRestartTunnel').onclick = async () => {
    showToast('Đang tạo lại đường hầm Cloudflare HTTPS/WSS…');
    const next = await window.antigravityWin.restartInternetTunnel();
    renderState(next);
  };
}
if ($('btnEnableWinRdp')) {
  $('btnEnableWinRdp').onclick = async () => {
    showToast('Đang mở quyền Administrator để tự động bật Windows Remote Desktop (RDP)…');
    const res = await window.antigravityWin.enableWindowsRdp();
    if (res.state) renderState(res.state);
    showToast(res.ok ? 'Đã bật Windows RDP (:3389) thành công!' : `Lỗi bật RDP: ${res.error || 'Đã hủy'}`);
  };
}

$('btnOidcSignOut').onclick = $('btnSignOutDrive').onclick = async () => {
  const next = await window.antigravityWin.signOutDrive();
  renderState(next);
  showToast('Đã đăng xuất tài khoản Google (OAuth 2.0 / OIDC).');
};

$('btnSignInDrive').onclick = () =>
  startGoogleOidcFlow({
    clientIdOverride: $('inClientId').value,
    clientSecretOverride: $('inClientSecret').value,
  });

$('btnOpenCloudConsole').onclick = () => {
  window.antigravityWin.openExternal('https://console.cloud.google.com/apis/credentials');
};

$('btnOidcCreateClient').onclick = () => {
  window.antigravityWin.openExternal('https://console.cloud.google.com/apis/credentials/oauthclient');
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

if ($('toggleDirectInjectSwitch')) {
  $('toggleDirectInjectSwitch').onchange = async (e) => {
    const next = await window.antigravityWin.toggleDirectDesktopInject(e.target.checked);
    renderState(next);
    showToast(e.target.checked ? 'Đã bật nhập trực tiếp vào Antigravity zin.' : 'Đã chuyển sang chạy qua agy.exe CLI.');
  };
}

if ($('toggleDuoRelaySwitch')) {
  $('toggleDuoRelaySwitch').onchange = async (e) => {
    const next = await window.antigravityWin.toggleDuoRelay(e.target.checked);
    renderState(next);
    showToast(e.target.checked ? 'Đã bật DUO Encrypted Internet Relay.' : 'Đã tắt DUO Internet Relay.');
  };
}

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
