/* ═══════════════════════════════════════════════════════════════════════
   毛豆聊天管理后台 — 主应用

   八个分组：概览 / 用户 / 群组 / 内容审核 / 举报 / AI / 运营 / 系统。
   所有数据都来自 /api/admin 现有接口；这里只重建展示与交互，不改变任何
   接口路径、请求体或后端语义。
   ═══════════════════════════════════════════════════════════════════════ */
(function () {
  'use strict';

  var A = window.Admin;
  var el = A.el, esc = A.esc, api = A.api, toast = A.toast, icon = A.icon;
  var date = A.date, dateShort = A.dateShort, timeAgo = A.timeAgo;
  var fmtBytes = A.fmtBytes, fmtDuration = A.fmtDuration, fmtNumber = A.fmtNumber;
  var asList = A.asList;
  var showConfirm = A.showConfirm, showPrompt = A.showPrompt, showSelect = A.showSelect, showForm = A.showForm;
  var UI = A.ui, session = A.session;

  var PAGE_SIZE = 25;
  var pages = {};
  var searches = {};
  var filters = { users: '', posts: '', reports: 'OPEN', 'risk-events': 'true', audit: '' };
  var activePage = 'dashboard';
  var activeSub = '';
  var loadSeq = 0;
  var chartJobs = [];
  var chartResizeTimer = 0;
  var hashLock = false;
  var brandName = '毛豆聊天';

  var NAV = [
    { label: '概览', items: [
      { id: 'dashboard', page: 'dashboard', tab: 'dashboard', label: '概览', icon: 'dashboard' }
    ]},
    { label: '用户', items: [
      { id: 'users', page: 'users', tab: 'users', label: '用户管理', icon: 'users' },
      { id: 'online', page: 'online', tab: 'online', label: '在线用户', icon: 'online' },
      { id: 'user-tags', page: 'user-tags', label: '用户标签', icon: 'tag' }
    ]},
    { label: '群组', items: [
      { id: 'chats', page: 'content', sub: 'chats', label: '群组管理', icon: 'group' }
    ]},
    { label: '内容审核', items: [
      { id: 'content', page: 'content', sub: 'posts', tab: 'content', label: '内容管理', icon: 'content' },
      { id: 'risk', page: 'risk', sub: 'events', tab: 'risk', label: '风控中心', icon: 'moderation' }
    ]},
    { label: '举报', items: [
      { id: 'reports', page: 'moderation', tab: 'moderation', label: '举报审核', icon: 'flag' }
    ]},
    { label: 'AI', items: [
      { id: 'ai-usage', page: 'diagnostics', sub: 'ai-usage', label: 'AI 使用审计', icon: 'ai' },
      { id: 'ai-settings', page: 'ai-settings', label: 'AI 设置', icon: 'settings' }
    ]},
    { label: '运营', items: [
      { id: 'ranking', page: 'ranking', tab: 'ranking', label: '活跃排行', icon: 'ranking' },
      { id: 'announcements', page: 'announcements', tab: 'announcements', label: '公告广播', icon: 'megaphone' },
      { id: 'rate-limit', page: 'rate-limit', label: '限流仪表盘', icon: 'activity' }
    ]},
    { label: '系统', items: [
      { id: 'system', page: 'system', sub: 'settings', tab: 'system', label: '运营开关', icon: 'settings' },
      { id: 'bots', page: 'system', sub: 'bots', label: '机器人', icon: 'bot' },
      { id: 'channels', page: 'system', sub: 'channels', label: '密钥与通道', icon: 'key' },
      { id: 'device', page: 'system', sub: 'device', label: '设备一致性', icon: 'device' },
      { id: 'storage', page: 'diagnostics', sub: 'storage', label: '存储用量', icon: 'storage' },
      { id: 'push-tokens', page: 'diagnostics', sub: 'push-tokens', label: '推送令牌', icon: 'push' },
      { id: 'watermark', page: 'diagnostics', sub: 'watermark', label: '水印取证', icon: 'watermark' },
      { id: 'exports', page: 'system', sub: 'exports', label: '数据导出', icon: 'export' },
      { id: 'diagnostics', page: 'diagnostics', sub: 'ai-usage', tab: 'diagnostics', label: '诊断', icon: 'activity' },
      { id: 'audit', page: 'audit', tab: 'audit', label: '操作审计', icon: 'audit' }
    ]}
  ];

  var DEFAULT_SUB = {
    content: 'posts',
    risk: 'events',
    diagnostics: 'ai-usage',
    system: 'settings'
  };

  var META = {
    dashboard: { title: '概览', desc: '站点关键指标、近 7 日趋势与最近管理动作。' },
    users: { title: '用户管理', desc: '搜索、查看与处置账号。默认列表不包含已注销用户。' },
    online: { title: '在线用户', desc: '当前 WebSocket 在线会话对应的账号快照。' },
    'user-tags': { title: '用户标签', desc: '自定义标签与风控级别，可按标签查看归属用户。' },
    'content/posts': { title: '动态管理', desc: '审核公开动态，必要时删除内容。' },
    'content/comments': { title: '评论管理', desc: '按评论内容或作者检索并删除。' },
    'content/chats': { title: '群组管理', desc: '查看群聊规模与活跃时间，必要时解散群聊。' },
    'content/messages': { title: '消息检索', desc: '只检索消息元数据；端到端加密正文不可读。' },
    'risk/events': { title: '风控事件', desc: '规则命中后的待处理队列，可直接封禁、禁言或删除内容。' },
    'risk/rules': { title: '风控规则', desc: '规则只扫描动态与评论，不扫描聊天密文。' },
    moderation: { title: '举报审核', desc: '处理用户举报。消息类举报请让审核员在 App 内处理。' },
    ranking: { title: '活跃排行', desc: '消息、动态、存储与群活跃 Top 20，以及近 7 日趋势。' },
    announcements: { title: '公告广播', desc: '可回看的系统公告（含已读确认），区别于在线 WebSocket 广播。' },
    'rate-limit': { title: '限流仪表盘', desc: '全局 IP 限流的分钟桶、实时桶占用与拒绝峰值。' },
    'system/settings': { title: '运营开关', desc: '常用开关一键切换；高级运行时 key 收纳在折叠区。' },
    'system/bots': { title: '机器人', desc: '查看机器人、启停与最近指令日志。' },
    'system/channels': { title: '密钥与通道', desc: '只显示是否配置与掩码，绝不返回密钥明文。' },
    'system/device': { title: '设备一致性', desc: '设备事件序列与 STALE / DUPLICATE / OUT_OF_ORDER 异常。' },
    'system/exports': { title: '数据导出', desc: '按域导出 CSV / JSON。导出含敏感元数据，仅主管理员可用。' },
    'diagnostics/ai-usage': { title: 'AI 使用审计', desc: '只有模型、token、延迟与状态等元数据，不展示 prompt 或正文。' },
    'diagnostics/push-tokens': { title: '推送令牌', desc: '设备推送登记快照，可按用户 ID 检索。' },
    'diagnostics/storage': { title: '存储用量', desc: '附件总占用、配额与分类明细。' },
    'diagnostics/watermark': { title: '水印取证', desc: '从疑似密聊截图提取 DCT-QIM 盲水印。' },
    'ai-settings': { title: 'AI 设置', desc: 'AI 入口、审帖开关、重试与每日 token 预算。' },
    audit: { title: '操作审计', desc: '管理动作的不可变流水，可按动作与关键词筛选。' }
  };

  function pageMeta() {
    var key = activeSub ? activePage + '/' + activeSub : activePage;
    var m = META[key] || META[activePage] || { title: activePage, desc: '' };
    var group = '';
    for (var i = 0; i < NAV.length; i++) {
      for (var j = 0; j < NAV[i].items.length; j++) {
        var it = NAV[i].items[j];
        if (it.page === activePage && (it.sub || '') === (activeSub || '')) { group = NAV[i].label; break; }
      }
      if (group) break;
    }
    if (!group) {
      for (var k = 0; k < NAV.length; k++) {
        if (NAV[k].items.some(function (it) { return it.page === activePage; })) { group = NAV[k].label; break; }
      }
    }
    return { title: m.title, desc: m.desc, eyebrow: group || '概览' };
  }

  function stale(seq) { return seq !== loadSeq; }
  function setContent(seq, html) {
    if (stale(seq)) return false;
    el('content').innerHTML = html;
    return true;
  }

  function pageOf(kind) { return pages[kind] || 0; }

  function pageHead(title, desc, actions) {
    return '<div class="page-head"><div class="page-head-copy"><h2>' + esc(title) + '</h2>' +
      (desc ? '<p>' + esc(desc) + '</p>' : '') + '</div>' +
      (actions ? '<div class="page-head-actions">' + actions + '</div>' : '') + '</div>';
  }

  function card(title, sub, body, tools, flush) {
    return '<section class="card">' +
      (title ? '<div class="card-head"><div class="card-head-copy"><h2 class="card-title">' + esc(title) + '</h2>' +
        (sub ? '<p class="card-sub">' + esc(sub) + '</p>' : '') + '</div>' +
        (tools ? '<div class="card-tools">' + tools + '</div>' : '') + '</div>' : '') +
      '<div class="card-body' + (flush ? ' flush' : '') + '">' + body + '</div>' +
      '</section>';
  }

  function searchBar(kind, placeholder, extra, right) {
    return '<div class="toolbar">' +
      '<label class="search-field">' + icon('search') +
      '<input id="search-' + kind + '" type="search" value="' + esc(searches[kind] || '') + '" placeholder="' + esc(placeholder || '搜索…') + '"/>' +
      '</label>' + (extra || '') +
      '<button class="btn btn-primary btn-sm" id="search-btn-' + kind + '" type="button">搜索</button>' +
      (right ? '<div class="toolbar-right">' + right + '</div>' : '') +
      '</div>';
  }

  function bindSearch(kind, loader) {
    var input = el('search-' + kind);
    var btn = el('search-btn-' + kind);
    function run() {
      if (input) searches[kind] = input.value.trim();
      pages[kind] = 0;
      loader();
    }
    if (btn) btn.onclick = run;
    if (input) input.onkeydown = function (e) { if (e.key === 'Enter') { e.preventDefault(); run(); } };
  }

  function chipButtons(options, current) {
    return options.map(function (o) {
      return '<button type="button" class="chip' + (String(o.value) === String(current) ? ' active' : '') +
        '" data-chip-value="' + esc(o.value) + '">' + esc(o.label) +
        (o.count != null ? '<span class="chip-count">' + esc(o.count) + '</span>' : '') + '</button>';
    }).join('');
  }

  function chipRow(id, options, current) {
    return '<div class="chips" id="' + id + '">' + chipButtons(options, current) + '</div>';
  }

  function bindChips(id, loader, target) {
    var host = el(id);
    if (!host) return;
    host.querySelectorAll('[data-chip-value]').forEach(function (b) {
      b.onclick = function () {
        if (target) filters[target] = b.getAttribute('data-chip-value');
        pages[target || id] = 0;
        loader();
      };
    });
  }

  function pager(kind, count) {
    var p = pageOf(kind);
    return '<div class="pager"><span class="pager-info">第 <strong>' + (p + 1) + '</strong> 页 · 本页 <strong>' + count + '</strong> 条</span>' +
      '<div class="pager-btns">' +
      '<button class="btn btn-ghost btn-sm" type="button" data-prev="' + kind + '"' + (p === 0 ? ' disabled' : '') + '>' + icon('arrow-left') + '上一页</button>' +
      '<button class="btn btn-ghost btn-sm" type="button" data-next="' + kind + '"' + (count < PAGE_SIZE ? ' disabled' : '') + '>下一页' + icon('arrow-right') + '</button>' +
      '</div></div>';
  }

  function bindPager(kind, count, loader) {
    var prev = document.querySelector('[data-prev="' + kind + '"]');
    var next = document.querySelector('[data-next="' + kind + '"]');
    if (prev) prev.onclick = function () { if (pageOf(kind) > 0) { pages[kind] = pageOf(kind) - 1; loader(); } };
    if (next) next.onclick = function () { if (count === PAGE_SIZE) { pages[kind] = pageOf(kind) + 1; loader(); } };
  }

  function table(headers, rows) {
    var labels = headers.map(function (h) { return Array.isArray(h) ? h[0] : h; });
    var labelledRows = String(rows).replace(/<tr\b[^>]*>[\s\S]*?<\/tr>/g, function (row) {
      var i = 0;
      return row.replace(/<td\b([^>]*)>/g, function (tag, attrs) {
        var label = /colspan\s*=/.test(attrs) ? '' : (labels[i] || '');
        i += 1;
        return '<td' + attrs + ' data-label="' + esc(label) + '">';
      });
    });
    return '<div class="table-wrap"><table class="table"><thead><tr>' +
      headers.map(function (h) {
        var label = Array.isArray(h) ? h[0] : h;
        var cls = Array.isArray(h) && h[1] ? ' class="' + esc(h[1]) + '"' : '';
        return '<th' + cls + '>' + esc(label) + '</th>';
      }).join('') +
      '</tr></thead><tbody>' + labelledRows + '</tbody></table></div>';
  }

  function emptyRow(colspan, title, desc, iconName) {
    return '<tr><td colspan="' + colspan + '">' + UI.empty(title, desc, iconName) + '</td></tr>';
  }

  function errText(e) {
    if (!e) return '未知错误';
    var text = e.message || String(e);
    if (e.code && text.indexOf(e.code) < 0) text += '（' + e.code + '）';
    return text;
  }

  function parseJson(text) {
    if (!text) return null;
    try { return JSON.parse(text); } catch (e) { return null; }
  }

  function decodeTokenSubject(token) {
    try {
      var part = String(token || '').split('.')[1];
      if (!part) return '';
      part = part.replace(/-/g, '+').replace(/_/g, '/');
      var padded = part + '='.repeat((4 - part.length % 4) % 4);
      var payload = JSON.parse(atob(padded));
      return payload.sub || '';
    } catch (e) { return ''; }
  }

  /* ─── 导航 ───────────────────────────────────────────────────────── */
  function buildNav() {
    var html = '';
    NAV.forEach(function (group) {
      html += '<div class="nav-group"><div class="nav-group-label">' + esc(group.label) + '</div>';
      group.items.forEach(function (item) {
        var badge = '';
        if (item.id === 'online') badge = '<em class="nav-badge hidden" id="nav-online-badge">0</em>';
        if (item.id === 'reports') badge = '<em class="nav-badge hidden" id="nav-reports-badge">0</em>';
        if (item.id === 'risk') badge = '<em class="nav-badge nav-badge-warn hidden" id="nav-risk-badge">0</em>';
        html += '<button type="button" class="nav-item" data-page="' + esc(item.page) + '" data-sub="' + esc(item.sub || '') + '"' +
          (item.tab ? ' data-tab="' + esc(item.tab) + '"' : '') + '>' +
          icon(item.icon) + '<span>' + esc(item.label) + '</span>' + badge + '</button>';
      });
      html += '</div>';
    });
    var nav = el('nav');
    nav.innerHTML = html;
    nav.addEventListener('click', function (e) {
      var b = e.target.closest('button[data-page]');
      if (!b) return;
      navigate(b.getAttribute('data-page'), b.getAttribute('data-sub') || '');
    });
    setActiveNav();
  }

  function setActiveNav() {
    var active = false;
    document.querySelectorAll('#nav .nav-item').forEach(function (b) {
      var p = b.getAttribute('data-page');
      var s = b.getAttribute('data-sub') || '';
      var on = p === activePage && s === (activeSub || '');
      b.classList.toggle('active', on);
      if (on) active = true;
    });
    if (!active) {
      for (var i = 0; i < document.querySelectorAll('#nav .nav-item').length; i++) {
        var node = document.querySelectorAll('#nav .nav-item')[i];
        if (node.getAttribute('data-page') === activePage) { node.classList.add('active'); break; }
      }
    }
    var activeNode = document.querySelector('#nav .nav-item.active');
    var sidebarOpen = el('sidebar').classList.contains('open');
    if (activeNode && activeNode.scrollIntoView && (window.innerWidth > 960 || sidebarOpen)) {
      try { activeNode.scrollIntoView({ block: 'nearest', inline: 'nearest' }); } catch (e) { /* 老浏览器忽略 */ }
    }
  }

  function normalizeSub(page, sub) {
    if (DEFAULT_SUB[page]) return sub || DEFAULT_SUB[page];
    return '';
  }

  function navigate(page, sub, fromHash) {
    if (!page) page = 'dashboard';
    var nextSub = normalizeSub(page, sub);
    if (!META[nextSub ? page + '/' + nextSub : page]) { page = 'dashboard'; nextSub = ''; }
    activePage = page;
    activeSub = nextSub;
    var meta = pageMeta();
    el('page-title').textContent = meta.title;
    el('page-eyebrow').textContent = meta.eyebrow;
    document.title = meta.title + ' · ' + brandName + ' 管理后台';
    setActiveNav();
    A.closeSidebar();
    if (!fromHash) {
      hashLock = true;
      var hash = '#/' + activePage + (activeSub ? '/' + activeSub : '');
      if (location.hash !== hash) location.hash = hash;
      setTimeout(function () { hashLock = false; }, 0);
    }
    render();
  }

  function routeFromHash() {
    var raw = String(location.hash || '').replace(/^#\/?/, '');
    if (!raw) return { page: 'dashboard', sub: '' };
    var parts = raw.split('/');
    return { page: parts[0] || 'dashboard', sub: parts[1] || '' };
  }

  /* ─── 页面渲染 ───────────────────────────────────────────────────── */
  function loadingMarkup() {
    return '<div class="page-stack" aria-busy="true">' +
      '<div><div class="skeleton skeleton-title"></div><div class="skeleton skeleton-line w80" style="margin-top:10px"></div></div>' +
      UI.skeletonKpis(4) +
      '<div class="card"><div class="card-body">' + UI.skeletonTable(6) + '</div></div>' +
      '</div>';
  }

  async function render() {
    var seq = ++loadSeq;
    chartJobs = [];
    el('content').innerHTML = loadingMarkup();
    var meta = pageMeta();
    try {
      var loader = LOADERS[activePage];
      if (loader) await loader(seq, activeSub);
    } catch (e) {
      if (stale(seq)) return;
      el('content').innerHTML = pageHead(meta.title, meta.desc, '') + UI.errorBanner(e);
      UI.bindRetry(el('content'), function () { render(); });
    }
  }

  /* ─── 登录与会话 ─────────────────────────────────────────────────── */
  function showLoginError(msg) {
    el('login-error').textContent = msg || '';
  }

  function updateAccount() {
    var who = session.email || '主管理员';
    var initial = (who.split('@')[0] || 'M').slice(0, 1).toUpperCase();
    el('account-avatar').textContent = initial;
    el('account-name').textContent = '主管理员';
    el('account-email').textContent = who;
  }

  async function loadServerInfo() {
    try {
      var r = await fetch('/api/server/info');
      if (!r.ok) return;
      var info = await r.json();
      var host = location.hostname;
      var local = host === 'localhost' || host === '127.0.0.1' || host === '::1' || host.endsWith('.local');
      var label = (local ? '本地环境' : '线上环境') + (info.version ? ' · v' + info.version : '');
      var badge = el('env-badge');
      badge.querySelector('span').textContent = label;
      badge.classList.toggle('prod', !local);
      var loginEnv = el('login-env-label');
      if (loginEnv) loginEnv.textContent = local ? '本地开发环境 · H2 / 隔离端口' : '线上入口 · ' + host;
      if (info.name) {
        brandName = String(info.name).slice(0, 60);
        el('login-mobile-brand-name').textContent = info.name;
      }
    } catch (e) { /* 品牌与版本是可选信息 */ }
  }

  async function loadNavBadges() {
    try {
      var d = await api('/api/admin/dashboard');
      var rb = el('nav-reports-badge');
      if (rb) {
        rb.textContent = d.pendingReports;
        rb.classList.toggle('hidden', !(d.pendingReports > 0));
      }
    } catch (e) { /* 角标失败不打断主页面 */ }
    try {
      var s = await api('/api/admin/system-stats');
      var rib = el('nav-risk-badge');
      if (rib) {
        rib.textContent = s.pendingRiskEvents;
        rib.classList.toggle('hidden', !(s.pendingRiskEvents > 0));
      }
      var ob = el('nav-online-badge');
      if (ob) {
        ob.textContent = s.onlineUsers;
        ob.classList.toggle('hidden', !(s.onlineUsers > 0));
      }
    } catch (e) { /* 同上 */ }
  }

  function completeLogin(email, userId) {
    session.email = email || '';
    session.userId = userId || '';
    updateAccount();
    A.startSessionClock();
    el('login').classList.add('hidden');
    el('app').classList.remove('hidden');
    el('password').value = '';
    el('totp-code').value = '';
    showLoginError('');
    var route = routeFromHash();
    if (!route.page) route.page = 'dashboard';
    navigate(route.page, route.sub, true);
    loadNavBadges();
  }

  el('login-form').addEventListener('submit', async function (e) {
    e.preventDefault();
    showLoginError('');
    var btn = e.target.querySelector('button[type="submit"]');
    var btnLabel = el('login-btn-label');
    btn.disabled = true;
    btnLabel.textContent = '验证中…';
    var email = el('email').value.trim();
    var password = el('password').value;
    var totpCode = el('totp-code').value.trim();
    try {
      var r = await fetch('/api/auth/login', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ email: email, password: password, totpCode: totpCode })
      });
      var rtext = await r.text();
      var d = parseJson(rtext);
      if (r.ok && d && d.requiresTotp) {
        el('totp-field').classList.remove('hidden');
        el('totp-code').focus();
        btnLabel.textContent = '验证并登录';
        return;
      }
      if (!r.ok || !d || !d.token) {
        var msg = (d && (d.error || d.message)) || ('请求失败 ' + r.status);
        if (d && d.code) msg += '（' + d.code + '）';
        if (r.status === 401) msg = (d && (d.error || d.message)) || '邮箱或密码错误';
        if (r.status === 403) msg = (d && (d.error || d.message)) || '该账号不是主管理员。MASTER_ADMINS 配的是用户 ID，不是邮箱。';
        throw new Error(msg);
      }

      var sr = await fetch('/api/admin/session', {
        method: 'POST',
        headers: { Authorization: 'Bearer ' + d.token, 'Content-Type': 'application/json' },
        body: JSON.stringify({ password: password, totpCode: totpCode })
      });
      var srtext = await sr.text();
      var sd = parseJson(srtext);
      if (!sr.ok || !sd || !sd.token) {
        if (sd && sd.code === 'TOTP_REQUIRED') {
          el('totp-field').classList.remove('hidden');
          el('totp-code').focus();
          throw new Error((sd.error || '该账号已启用动态验证码，请填写后重试') + '（TOTP_REQUIRED）');
        }
        if (sd && sd.code === 'TOTP_INVALID') throw new Error((sd.error || '动态验证码错误或已过期') + '（TOTP_INVALID）');
        var amsg = (sd && (sd.error || sd.message)) || ('管理员二次验证失败 ' + sr.status);
        if (sd && sd.code) amsg += '（' + sd.code + '）';
        throw new Error(amsg);
      }

      session.token = sd.token;
      session.expiresAt = sd.expiresAt;
      session.email = email;
      session.userId = decodeTokenSubject(sd.token) || decodeTokenSubject(d.token);
      completeLogin(email, session.userId);
    } catch (x) {
      session.token = '';
      showLoginError(errText(x));
    } finally {
      btn.disabled = false;
      if (el('totp-field') && !el('totp-field').classList.contains('hidden') && !session.token) btnLabel.textContent = '验证并登录';
      else btnLabel.textContent = '登录';
    }
  });

  /* ─── Canvas 趋势图 ──────────────────────────────────────────────── */
  function queueChart(canvas, points, color, label) {
    if (!canvas || !points || !points.length) return;
    chartJobs.push({ canvas: canvas, points: points, color: color, label: label });
  }

  function cssVar(name) {
    return getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  }

  function niceMax(v) {
    if (v <= 5) return 5;
    var pow = Math.pow(10, Math.floor(Math.log10(v)));
    var n = Math.ceil(v / pow * 2) / 2 * pow;
    return n < v ? v : n;
  }

  function drawChart(job) {
    var canvas = job.canvas;
    if (!canvas || !canvas.isConnected) return;
    var wrap = canvas.parentElement;
    var w = wrap ? wrap.clientWidth : 0;
    var h = wrap ? wrap.clientHeight : 150;
    if (w <= 2 || h <= 2) return;
    var dpr = Math.min(window.devicePixelRatio || 1, 2.5);
    canvas.width = Math.round(w * dpr);
    canvas.height = Math.round(h * dpr);
    var ctx = canvas.getContext('2d');
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);

    var pts = job.points;
    var values = pts.map(function (p) { return Number(p.value) || 0; });
    var max = niceMax(Math.max.apply(null, values.concat([1])));
    var padL = 34, padR = 9, padT = 12, padB = 22;
    var iw = w - padL - padR;
    var ih = h - padT - padB;
    var text3 = cssVar('--text-3') || '#8b93a3';
    var border = cssVar('--border') || '#e6e9f0';
    var surface = cssVar('--surface') || '#fff';

    ctx.font = '10px ' + (cssVar('--mono') || 'monospace');
    ctx.fillStyle = text3;
    ctx.strokeStyle = border;
    ctx.lineWidth = 1;
    for (var g = 0; g <= 2; g++) {
      var gy = padT + ih - (g / 2) * ih;
      ctx.beginPath();
      ctx.moveTo(padL, gy + .5);
      ctx.lineTo(w - padR, gy + .5);
      ctx.stroke();
      var gv = Math.round(max * (g / 2));
      ctx.fillText(String(gv), 4, gy + 3.5);
    }

    function xAt(i) { return padL + (pts.length === 1 ? iw / 2 : i / (pts.length - 1) * iw); }
    function yAt(v) { return padT + ih - (v / max) * ih; }

    var grad = ctx.createLinearGradient(0, padT, 0, padT + ih);
    grad.addColorStop(0, job.color + '2e');
    grad.addColorStop(1, job.color + '00');
    ctx.beginPath();
    ctx.moveTo(xAt(0), padT + ih);
    pts.forEach(function (p, i) { ctx.lineTo(xAt(i), yAt(Number(p.value) || 0)); });
    ctx.lineTo(xAt(pts.length - 1), padT + ih);
    ctx.closePath();
    ctx.fillStyle = grad;
    ctx.fill();

    ctx.beginPath();
    pts.forEach(function (p, i) {
      var x = xAt(i), y = yAt(Number(p.value) || 0);
      if (i === 0) ctx.moveTo(x, y);
      else {
        var px = xAt(i - 1), py = yAt(Number(pts[i - 1].value) || 0);
        var mx = (px + x) / 2;
        ctx.bezierCurveTo(mx, py, mx, y, x, y);
      }
    });
    ctx.strokeStyle = job.color;
    ctx.lineWidth = 2.1;
    ctx.lineJoin = 'round';
    ctx.lineCap = 'round';
    ctx.stroke();

    var step = Math.max(1, Math.ceil(pts.length / 4));
    ctx.fillStyle = text3;
    ctx.textAlign = 'center';
    pts.forEach(function (p, i) {
      if (i !== 0 && i !== pts.length - 1 && i % step !== 0) return;
      var dt = new Date(Number(p.timestamp));
      if (Number.isNaN(dt.getTime())) return;
      var label = (dt.getMonth() + 1) + '/' + dt.getDate();
      var x = xAt(i);
      if (i === 0) ctx.textAlign = 'left';
      else if (i === pts.length - 1) ctx.textAlign = 'right';
      else ctx.textAlign = 'center';
      ctx.fillText(label, x, h - 5);
    });

    var lastX = xAt(pts.length - 1), lastY = yAt(values[values.length - 1]);
    ctx.beginPath();
    ctx.arc(lastX, lastY, 3.2, 0, Math.PI * 2);
    ctx.fillStyle = surface;
    ctx.fill();
    ctx.lineWidth = 2;
    ctx.strokeStyle = job.color;
    ctx.stroke();

    job.geom = { xAt: xAt, yAt: yAt, padT: padT, ih: ih, w: w };
    attachChartHover(job, wrap);
  }

  function attachChartHover(job, wrap) {
    if (!wrap || wrap.dataset.hoverBound === '1') return;
    wrap.dataset.hoverBound = '1';
    var tip = document.createElement('div');
    tip.className = 'chart-tooltip';
    wrap.appendChild(tip);
    job.canvas.onmousemove = function (ev) {
      if (!job.geom) return;
      var rect = job.canvas.getBoundingClientRect();
      var x = ev.clientX - rect.left;
      var best = 0, bestD = Infinity;
      job.points.forEach(function (p, i) {
        var d = Math.abs(job.geom.xAt(i) - x);
        if (d < bestD) { bestD = d; best = i; }
      });
      var p = job.points[best];
      var dt = new Date(Number(p.timestamp));
      tip.textContent = (dt.getMonth() + 1) + '/' + dt.getDate() + ' · ' + fmtNumber(p.value);
      tip.style.left = Math.max(42, Math.min(job.geom.w - 42, job.geom.xAt(best))) + 'px';
      tip.style.top = Math.max(16, job.geom.yAt(Number(p.value) || 0)) + 'px';
      tip.classList.add('show');
    };
    job.canvas.onmouseleave = function () { tip.classList.remove('show'); };
  }

  function flushCharts() {
    requestAnimationFrame(function () {
      chartJobs.forEach(drawChart);
    });
  }

  function redrawCharts() {
    if (!chartJobs.length) return;
    requestAnimationFrame(function () { chartJobs.forEach(drawChart); });
  }

  /* ─── 概览 ───────────────────────────────────────────────────────── */
  function kpi(label, value, sub, iconName, tone, flag) {
    return '<article class="kpi stat-card"><div class="kpi-icon ' + (tone || '') + '">' + icon(iconName || 'chart') + '</div>' +
      '<div class="kpi-meta"><span class="kpi-label">' + esc(label) + '</span>' +
      '<strong class="kpi-value">' + esc(fmtNumber(value)) + '</strong>' +
      '<span class="kpi-sub">' + sub + '</span></div>' +
      (flag ? '<span class="kpi-flag">' + esc(flag) + '</span>' : '') + '</article>';
  }

  var auditLabels = {
    ADMIN_SESSION_ISSUED: '高权限会话签发',
    ADMIN_STATUS_UPDATE: '用户封禁状态变更',
    ADMIN_POST_RESTRICT: '禁动态状态变更',
    ADMIN_ACCOUNT_DEACTIVATED: '账号匿名化停用',
    ADMIN_POST_DELETED: '删除动态',
    ADMIN_COMMENT_DELETED: '删除评论',
    ADMIN_RULE_CREATED: '创建风控规则',
    ADMIN_RULE_UPDATED: '更新风控规则',
    ADMIN_RULE_DELETED: '删除风控规则',
    REPORT_STATUS_UPDATE: '更新举报状态',
    REPORT_ACTION_APPLIED: '执行举报处置',
    ADMIN_AUDIT_EXPORTED: '导出审计日志',
    ADMIN_CHAT_DISSOLVED: '解散群聊',
    RISK_EVENT_RESOLVED: '风控事件已处理',
    ADMIN_SETTINGS_UPDATED: '更新运行时设置',
    ADMIN_BROADCAST_SENT: '在线广播',
    ADMIN_MODERATOR_UPDATED: '审核员角色变更',
    ADMIN_USER_SESSIONS_REVOKED: '撤销用户会话',
    ADMIN_USER_FORCE_LOGOUT: '强制用户下线',
    ADMIN_TOTP_DISABLED: '关闭用户 TOTP',
    ANNOUNCEMENT_CREATED: '创建公告',
    ANNOUNCEMENT_UPDATED: '更新公告',
    ANNOUNCEMENT_PUBLISHED: '发布公告',
    ANNOUNCEMENT_CANCELLED: '取消公告',
    ANNOUNCEMENT_DELETED: '删除公告',
    RATE_LIMIT_MANUAL_SAMPLE: '手动限流采样',
    USER_TAGS_ASSIGNED: '用户打标',
    USER_TAGS_UNASSIGNED: '移除用户标签',
    USER_TAG_CREATED: '创建用户标签',
    USER_TAG_UPDATED: '更新用户标签',
    USER_TAG_DELETED: '删除用户标签'
  };
  function auditLabel(action) { return auditLabels[action] || action; }

  function chartCard(id, title, points, color) {
    if (!points || !points.length) {
      return '<div class="chart-card"><div class="chart-card-head"><h3>' + esc(title) + '</h3></div><div class="chart-empty">暂无数据</div></div>';
    }
    var total = points.reduce(function (sum, p) { return sum + (Number(p.value) || 0); }, 0);
    return '<div class="chart-card"><div class="chart-card-head"><h3>' + esc(title) + '</h3><span class="chart-total">7d ' + fmtNumber(total) + '</span></div>' +
      '<div class="chart-canvas-wrap"><canvas class="chart-canvas" id="' + id + '"></canvas></div></div>';
  }

  function queueChartSet(prefix, defs) {
    defs.forEach(function (d) {
      var canvas = el(prefix + d.key);
      if (canvas) queueChart(canvas, d.points, d.color, d.title);
    });
  }

  async function optional(promise) {
    try { return await promise; } catch (e) { return null; }
  }

  async function loadDashboard(seq) {
    var d = await api('/api/admin/dashboard');
    var s = await api('/api/admin/system-stats');
    var t = await api('/api/admin/trends');
    var ops = await optional(api('/api/admin/ops-snapshot'));
    var sec = await optional(api('/api/admin/security-snapshot'));
    var health = await optional(api('/api/admin/channel-health'));
    var audit = await optional(api('/api/admin/audit-logs?limit=7&offset=0'));

    var activePct = d.totalUsers > 0 ? Math.round(d.activeUsers24h / d.totalUsers * 100) : 0;
    var memPct = s.jvmMaxMemoryBytes > 0 ? Math.round(s.jvmUsedMemoryBytes / s.jvmMaxMemoryBytes * 100) : 0;

    function healthCard(name, on, sub) {
      return '<div class="health-card"><span class="health-dot ' + (on ? 'on' : 'off') + '"></span>' +
        '<div class="health-copy"><div class="health-name">' + esc(name) + '</div>' +
        '<div class="health-sub">' + esc(sub || (on ? '已配置' : '未配置')) + '</div></div></div>';
    }

    var kpis = '<div class="kpi-grid">' +
      kpi('总用户', d.totalUsers, '<strong>' + fmtNumber(d.activeUsers24h) + '</strong> 人 24h 活跃', 'users', '', 'USERS') +
      kpi('日活', d.activeUsers24h, '占总用户 <strong>' + activePct + '%</strong>', 'online', 'green', 'DAU') +
      kpi('消息总数', s.totalMessages, '<strong>' + fmtNumber(s.totalGroups) + '</strong> 个群聊 · <strong>' + fmtNumber(s.totalChats) + '</strong> 个会话', 'message', 'blue', 'MSG') +
      kpi('待审举报', d.pendingReports, '共 <strong>' + fmtNumber(d.totalReports) + '</strong> 条举报', 'flag', d.pendingReports > 0 ? 'red' : 'green', 'REPORT') +
      kpi('动态', d.totalPosts, '<strong>' + fmtNumber(s.totalComments) + '</strong> 条评论', 'content', '', 'POST') +
      kpi('附件存储', fmtBytes(s.attachmentStorageBytes), '<strong>' + fmtNumber(s.totalAttachments) + '</strong> 个文件', 'storage', 'orange', 'MEDIA') +
      kpi('风控规则', d.activeModerationRules, '<strong>' + fmtNumber(s.pendingRiskEvents) + '</strong> 个待处理事件', 'moderation', '', 'RISK') +
      kpi('当前在线', s.onlineUsers, '<strong>' + fmtNumber(s.totalPushTokens) + '</strong> 个推送令牌', 'online', 'green', 'LIVE') +
      '</div>';

    var trend = '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">近 7 日趋势</h2>' +
      '<p class="card-sub">新增用户 / 消息量 / 动态量，Canvas 手绘，无外部图表库。</p></div>' +
      '<div class="card-tools"><span class="badge badge-blue">7 DAYS</span></div></div>' +
      '<div class="card-body"><div class="chart-grid">' +
      chartCard('ch-users', '新增用户', t.newUsers, '#4f63f6') +
      chartCard('ch-messages', '消息量', t.newMessages, '#12a56a') +
      chartCard('ch-posts', '动态量', t.newPosts, '#d97706') +
      '</div></div></section>';

    var auditRows = asList(audit).slice(0, 7).map(function (r) {
      return '<div class="audit-row" style="display:flex;gap:12px;align-items:flex-start;padding:10px 0;border-bottom:1px solid var(--border)">' +
        '<span class="badge badge-purple">' + esc(auditLabel(r.action)) + '</span>' +
        '<div style="min-width:0;flex:1"><div class="cell-main" style="font-size:.8rem">' + esc(r.detail || '—') + '</div>' +
        '<div class="cell-sub">' + esc(r.actorId || '—') + (r.targetUserId ? ' → ' + esc(r.targetUserId) : '') + '</div></div>' +
        '<span class="cell-id" style="white-space:nowrap">' + esc(timeAgo(r.createdAt)) + '</span></div>';
    }).join('');
    if (!auditRows) auditRows = UI.empty('暂无审计记录', '管理动作会写入这里。', 'audit');

    var recent = '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">最近审计</h2>' +
      '<p class="card-sub">最近 7 条管理动作</p></div><div class="card-tools"><button class="btn btn-ghost btn-sm" type="button" id="dash-audit-more">查看全部' + icon('arrow-right') + '</button></div></div>' +
      '<div class="card-body tight">' + auditRows + '</div></section>';

    var flags = sec && sec.flags ? sec.flags : null;
    var limits = sec && sec.limits ? sec.limits : {};
    var healthHtml = '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">通道与安全</h2>' +
      '<p class="card-sub">只显示配置状态与掩码</p></div></div><div class="card-body">' +
      '<div class="health-grid">' +
      healthCard('OpenAI', !!(health && health.openaiConfigured), health ? (health.openaiConfigured ? (health.openaiModel || '模型已配置') : '未配置') : '探测失败') +
      healthCard('TURN', !!(health && health.turnConfigured), health ? (health.turnConfigured ? ((health.turnUrlCount || 0) + ' 个 relay') : '未配置') : '探测失败') +
      healthCard('SMTP', !!(health && health.smtpConfigured), health ? (health.smtpConfigured ? (health.smtpHostMasked || '已配置') : '未配置') : '探测失败') +
      healthCard('JWT', !!(health && health.jwtConfigured), health ? (health.jwtConfigured ? 'secret ≥ 32' : '未配置') : '探测失败') +
      (flags ? healthCard('AI 入口', !!flags.aiEnabled, '客户端运行时开关') : '') +
      (flags ? healthCard('机器人平台', !!flags.botsAllowed, 'allow_bots') : '') +
      (flags ? healthCard('密封发送者', !!flags.sealedSenderEnabled, 'certificates') : '') +
      (flags ? healthCard('维护模式', !flags.maintenanceMode, flags.registrationOpen ? '开放注册' : '关闭注册') : '') +
      '</div>' +
      (ops ? '<div class="stat-strip" style="margin-top:14px">' +
        '<div><div class="label">机器人</div><div class="value">' + fmtNumber(ops.botsEnabled) + '/' + fmtNumber(ops.botsTotal) + '</div></div>' +
        '<div><div class="label">Webhook</div><div class="value">' + fmtNumber(ops.botsWithWebhook) + '</div></div>' +
        '<div><div class="label">开放投票</div><div class="value">' + fmtNumber(ops.pollsOpen) + '/' + fmtNumber(ops.pollsTotal) + '</div></div>' +
        '<div><div class="label">投票参与</div><div class="value">' + fmtNumber(ops.pollVotes) + '</div></div>' +
        '</div>' : '') +
      (limits.maxBotsPerUser != null ? '<p class="card-sub" style="margin-top:10px">每用户机器人上限 ' + esc(limits.maxBotsPerUser) + ' · 待审风控 ' + esc((sec && sec.openRiskEvents) || 0) + '</p>' : '') +
      '</div></section>';

    var system = '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">系统健康</h2>' +
      '<p class="card-sub">JVM、线程与累计计数</p></div><div class="card-tools"><span class="badge ' + (memPct > 85 ? 'badge-red' : 'badge-green') + '">MEM ' + memPct + '%</span></div></div>' +
      '<div class="card-body"><div class="detail-grid">' +
      '<div class="detail-item"><span class="label">服务器运行时间</span><span class="value">' + esc(fmtDuration(s.serverUptimeMs)) + '</span></div>' +
      '<div class="detail-item"><span class="label">JVM 内存</span><span class="value mono">' + esc(fmtBytes(s.jvmUsedMemoryBytes)) + ' / ' + esc(fmtBytes(s.jvmMaxMemoryBytes)) + '</span></div>' +
      '<div class="detail-item"><span class="label">活跃线程</span><span class="value mono">' + fmtNumber(s.activeThreads) + '</span></div>' +
      '<div class="detail-item"><span class="label">AI 调用</span><span class="value mono">' + fmtNumber(s.totalAiCalls) + (s.aiErrorCount > 0 ? ' · ' + fmtNumber(s.aiErrorCount) + ' 错误' : '') + '</span></div>' +
      '<div class="detail-item"><span class="label">风控事件</span><span class="value mono">' + fmtNumber(s.totalRiskEvents) + (s.pendingRiskEvents > 0 ? ' · ' + fmtNumber(s.pendingRiskEvents) + ' 待处理' : '') + '</span></div>' +
      '<div class="detail-item"><span class="label">推送令牌</span><span class="value mono">' + fmtNumber(s.totalPushTokens) + '</span></div>' +
      '<div class="detail-item"><span class="label">点赞总数</span><span class="value mono">' + fmtNumber(s.totalPostLikes) + '</span></div>' +
      '<div class="detail-item"><span class="label">已注销用户</span><span class="value mono">' + fmtNumber(d.deactivatedUsers) + '</span></div>' +
      '</div><div class="mem-bar"><div class="mem-bar-fill" style="width:' + Math.min(100, memPct) + '%"></div></div></div></section>';

    var html = pageHead('运营概览', '站点关键指标、近 7 日趋势与最近管理动作。',
      '<button class="btn btn-primary" type="button" id="dash-broadcast">' + icon('megaphone') + '广播给在线用户</button>' +
      '<button class="btn" type="button" id="dash-refresh">' + icon('refresh') + '刷新数据</button>') +
      kpis + trend +
      '<div class="grid-2">' + recent + healthHtml + '</div>' +
      system;

    if (!setContent(seq, html)) return;
    queueChart(el('ch-users'), t.newUsers, '#4f63f6', '新增用户');
    queueChart(el('ch-messages'), t.newMessages, '#12a56a', '消息量');
    queueChart(el('ch-posts'), t.newPosts, '#d97706', '动态量');
    flushCharts();
    var broadcast = el('dash-broadcast');
    if (broadcast) broadcast.onclick = adminBroadcast;
    var refresh = el('dash-refresh');
    if (refresh) refresh.onclick = function () { render(); loadNavBadges(); };
    var more = el('dash-audit-more');
    if (more) more.onclick = function () { navigate('audit'); };
  }

  /* ─── 用户 ───────────────────────────────────────────────────────── */
  var dispositionTemplates = {
    banReasons: [
      { code: 'spam', labelZh: '垃圾广告 / 引流', defaultDays: 7, requiresCustomNote: false },
      { code: 'harassment', labelZh: '骚扰 / 辱骂', defaultDays: 14, requiresCustomNote: false },
      { code: 'scam', labelZh: '诈骗 / 欺诈', defaultDays: 30, requiresCustomNote: false },
      { code: 'illegal', labelZh: '违法违规内容', defaultDays: 90, requiresCustomNote: false },
      { code: 'impersonation', labelZh: '冒充他人 / 仿冒', defaultDays: 30, requiresCustomNote: false },
      { code: 'abuse_api', labelZh: '滥用接口 / 自动化', defaultDays: 7, requiresCustomNote: false },
      { code: 'other', labelZh: '其他（须填写备注）', defaultDays: 1, requiresCustomNote: true }
    ],
    postRestrictReasons: [
      { code: 'spam_feed', labelZh: '垃圾动态 / 刷屏发帖', defaultDays: 1, requiresCustomNote: false },
      { code: 'harassment_feed', labelZh: '骚扰 / 不当内容', defaultDays: 3, requiresCustomNote: false },
      { code: 'scam_feed', labelZh: '引流 / 诈骗宣传', defaultDays: 7, requiresCustomNote: false },
      { code: 'illegal_feed', labelZh: '违法违规动态', defaultDays: 14, requiresCustomNote: false },
      { code: 'impersonation_feed', labelZh: '冒充 / 仿冒形象', defaultDays: 7, requiresCustomNote: false },
      { code: 'other', labelZh: '其他（须填写备注）', defaultDays: 1, requiresCustomNote: true }
    ],
    messageRestrictReasons: [
      { code: 'spam_chat', labelZh: 'spam / flood', defaultDays: 1, requiresCustomNote: false },
      { code: 'harassment_chat', labelZh: 'harassment in chat', defaultDays: 3, requiresCustomNote: false },
      { code: 'scam_chat', labelZh: 'scam / fraud chat', defaultDays: 7, requiresCustomNote: false },
      { code: 'illegal_chat', labelZh: 'illegal content chat', defaultDays: 14, requiresCustomNote: false },
      { code: 'abuse_api', labelZh: 'api / bot abuse', defaultDays: 3, requiresCustomNote: false },
      { code: 'other', labelZh: 'other (note required)', defaultDays: 1, requiresCustomNote: true }
    ],
    unbanReasonCode: 'unban',
    unrestrictPostsReasonCode: 'unrestrict_posts',
    unrestrictMessagesReasonCode: 'unrestrict_messages',
    appealNoticeZh: '申诉说明：用户可通过应用内「帮助与反馈」提交申诉；运营在审计日志中检索 reasonCode / note 后复核。当前版本不提供自动解封工单。',
    maxBanDays: 3650,
    maxPostRestrictDays: 90,
    maxMessageRestrictDays: 90
  };
  var dispositionLoaded = false;

  async function ensureDispositionTemplates() {
    if (dispositionLoaded || !session.token) return;
    try {
      var d = await api('/api/admin/disposition-templates');
      if (d && d.banReasons && d.banReasons.length) {
        dispositionTemplates = d;
        dispositionLoaded = true;
      }
    } catch (e) { /* 保留内置模板 */ }
  }

  function userStatusBadge(u) {
    var now = Date.now();
    if (u.deletedAt) return '<span class="badge badge-red">已注销</span>';
    if (u.suspendedUntil > now) return '<span class="badge badge-red">封禁至 ' + esc(dateShort(u.suspendedUntil)) + '</span>';
    if (u.postRestrictedUntil > now) return '<span class="badge badge-orange">禁动态至 ' + esc(dateShort(u.postRestrictedUntil)) + '</span>';
    if (u.messageRestrictedUntil > now) return '<span class="badge badge-orange">禁言至 ' + esc(dateShort(u.messageRestrictedUntil)) + '</span>';
    if (u.isModerator) return '<span class="badge badge-purple">审核员</span>';
    return '<span class="badge badge-green">正常</span>';
  }

  async function loadUsers(seq) {
    var q = searches.users || '';
    var st = filters.users || '';
    var offset = pageOf('users') * PAGE_SIZE;
    var url = '/api/admin/users?limit=' + PAGE_SIZE + '&offset=' + offset;
    if (q) url += '&q=' + encodeURIComponent(q);
    if (st) url += '&status=' + encodeURIComponent(st);
    var rows = asList(await api(url));

    var statusChips = chipRow('filter-users', [
      { value: '', label: '全部（不含已注销）' },
      { value: 'active', label: '正常' },
      { value: 'banned', label: '已封禁' },
      { value: 'online', label: '在线' },
      { value: 'deleted', label: '已注销' }
    ], st);

    var body = rows.map(function (u) {
      var actions = '<button class="btn btn-ghost btn-sm" type="button" data-user-detail="' + esc(u.id) + '">' + icon('eye') + '详情</button>';
      if (!u.deletedAt) {
        actions += '<button class="btn btn-ghost btn-sm" type="button" data-user-ban="' + esc(u.id) + '">' + icon('ban') + '封禁</button>';
        actions += '<button class="btn btn-ghost btn-sm" type="button" data-user-post="' + esc(u.id) + '">禁动态</button>';
        actions += '<button class="btn btn-ghost btn-sm" type="button" data-user-mute="' + esc(u.id) + '">禁言</button>';
        actions += '<button class="btn btn-danger btn-sm" type="button" data-user-deactivate="' + esc(u.id) + '">停用</button>';
      }
      return '<tr><td><div class="user-cell"><span class="avatar-placeholder">' + esc((u.name || '?').slice(0, 1).toUpperCase()) + '</span>' +
        '<div style="min-width:0"><div class="cell-main">' + esc(u.name) + '</div><div class="cell-id">' + esc(u.id) + '</div></div></div></td>' +
        '<td>' + esc(u.email) + '</td><td>' + userStatusBadge(u) + '</td>' +
        '<td>' + esc(timeAgo(u.lastActiveAt)) + '</td><td class="cell-actions"><div class="btn-row">' + actions + '</div></td></tr>';
    }).join('');
    if (!body) body = emptyRow(5, '没有匹配的用户', '换一个关键词或筛选条件试试。', 'users');

    var html = pageHead('用户管理', '搜索、查看与处置账号。默认列表不包含已注销用户。',
      '<button class="btn" type="button" id="users-export">' + icon('download') + '导出 CSV</button>') +
      '<section class="card"><div class="card-head">' + searchBar('users', '搜索用户名或邮箱…') + '</div>' +
      '<div class="filter-row">' + statusChips + '<span class="muted" style="font-size:.72rem">停用不可逆；审计日志会保留。</span></div>' +
      '<div class="card-body flush">' + table(['用户', '邮箱', ['状态', 'th-status'], '最近活跃', ['操作', 'th-actions']], body) + '</div>' +
      '<div class="card-body">' + pager('users', rows.length) + '</div></section>';

    if (!setContent(seq, html)) return;
    bindSearch('users', render);
    bindChips('filter-users', render, 'users');
    bindPager('users', rows.length, render);
    bindUserActions();
    var exportBtn = el('users-export');
    if (exportBtn) exportBtn.onclick = function () {
      A.download('/api/admin/users-export?limit=5000', 'maodouchat-users-' + Date.now() + '.csv')
        .then(function () { toast('用户 CSV 已导出'); })
        .catch(function (e) { toast('导出失败：' + errText(e), 'error'); });
    };
  }

  function bindUserActions() {
    document.querySelectorAll('[data-user-detail]').forEach(function (b) {
      b.onclick = function () { showUserDetail(b.getAttribute('data-user-detail')).catch(function (e) { toast('加载详情失败：' + errText(e), 'error'); }); };
    });
    document.querySelectorAll('[data-user-deactivate]').forEach(function (b) {
      b.onclick = function () {
        var id = b.getAttribute('data-user-deactivate');
        showConfirm('停用账号', '停用后账号将被匿名化，所有登录凭据撤销，此操作不可逆。确认停用账号 ' + id + '？', 'danger', async function () {
          await api('/api/admin/users/' + encodeURIComponent(id), { method: 'DELETE' });
          toast('账号已停用');
          render();
          loadNavBadges();
        });
      };
    });
    document.querySelectorAll('[data-user-ban]').forEach(function (b) {
      b.onclick = function () { openBanFlow(b.getAttribute('data-user-ban')); };
    });
    document.querySelectorAll('[data-user-post]').forEach(function (b) {
      b.onclick = function () { openPostRestrictFlow(b.getAttribute('data-user-post')); };
    });
    document.querySelectorAll('[data-user-mute]').forEach(function (b) {
      b.onclick = function () { openMessageRestrictFlow(b.getAttribute('data-user-mute')); };
    });
  }

  async function openBanFlow(userId) {
    await ensureDispositionTemplates();
    var maxDays = dispositionTemplates.maxBanDays || 3650;
    var appeal = dispositionTemplates.appealNoticeZh || '';
    showSelect('用户处置', '选择操作（封禁须选原因模板；解封可选备注）\n' + appeal,
      [{ value: 'unban', label: '解封' }].concat((dispositionTemplates.banReasons || []).map(function (r) {
        return { value: r.code, label: r.labelZh + '（默认 ' + r.defaultDays + ' 天）' };
      })), 'spam', async function (reasonCode) {
        if (reasonCode === 'unban' || reasonCode === dispositionTemplates.unbanReasonCode) {
          showPrompt('解封用户', '可选备注（写入审计，最多 400 字）', '', '备注', async function (note) {
            await api('/api/admin/users/' + encodeURIComponent(userId) + '/status', {
              method: 'PUT',
              body: JSON.stringify({ bannedUntil: 0, reasonCode: dispositionTemplates.unbanReasonCode || 'unban', note: note || null })
            });
            toast('已解封');
            render();
            return true;
          });
          return true;
        }
        var tpl = (dispositionTemplates.banReasons || []).find(function (r) { return r.code === reasonCode; });
        showPrompt('封禁天数', '原因：' + (tpl ? tpl.labelZh : reasonCode) + '（1–' + maxDays + ' 天）\n' + appeal,
          String(tpl ? tpl.defaultDays : 7), '天数', async function (val) {
            var n = Number(val);
            if (!Number.isFinite(n) || n < 1 || n > maxDays) { toast('天数无效', 'error'); return false; }
            var until = Date.now() + Math.round(n * 86400000);
            var finish = async function (note) {
              if (tpl && tpl.requiresCustomNote && !(note && String(note).trim())) { toast('该原因须填写备注', 'error'); return false; }
              await api('/api/admin/users/' + encodeURIComponent(userId) + '/status', {
                method: 'PUT',
                body: JSON.stringify({ bannedUntil: until, reasonCode: reasonCode, note: note ? String(note).trim() : null })
              });
              toast('已封禁 ' + n + ' 天（' + reasonCode + '）');
              render();
              return true;
            };
            if (tpl && tpl.requiresCustomNote) {
              showPrompt('处置备注', '该原因须填写备注（审计元数据，无聊天正文）', '', '备注', finish);
              return true;
            }
            return finish(null);
          });
        return true;
      });
  }

  async function openPostRestrictFlow(userId) {
    await ensureDispositionTemplates();
    var maxDays = dispositionTemplates.maxPostRestrictDays || 90;
    var appeal = dispositionTemplates.appealNoticeZh || '';
    var reasons = dispositionTemplates.postRestrictReasons || [];
    showSelect('禁动态处置', '限制发布动态（不封禁登录）\n' + appeal,
      [{ value: 'unrestrict_posts', label: '解除禁动态' }].concat(reasons.map(function (r) {
        return { value: r.code, label: r.labelZh + '（默认 ' + r.defaultDays + ' 天）' };
      })), 'spam_feed', async function (reasonCode) {
        if (reasonCode === 'unrestrict_posts' || reasonCode === dispositionTemplates.unrestrictPostsReasonCode) {
          showPrompt('解除禁动态', '可选备注（写入审计，最多 400 字）', '', '备注', async function (note) {
            await api('/api/admin/users/' + encodeURIComponent(userId) + '/post-restriction', {
              method: 'PUT',
              body: JSON.stringify({ postRestrictedUntil: 0, reasonCode: dispositionTemplates.unrestrictPostsReasonCode || 'unrestrict_posts', note: note || null })
            });
            toast('已解除禁动态');
            render();
            return true;
          });
          return true;
        }
        var tpl = reasons.find(function (r) { return r.code === reasonCode; });
        showPrompt('禁动态天数', '原因：' + (tpl ? tpl.labelZh : reasonCode) + '（1–' + maxDays + ' 天）\n' + appeal,
          String(tpl ? tpl.defaultDays : 1), '天数', async function (val) {
            var n = Number(val);
            if (!Number.isFinite(n) || n < 1 || n > maxDays) { toast('天数无效', 'error'); return false; }
            var until = Date.now() + Math.round(n * 86400000);
            var finish = async function (note) {
              if (tpl && tpl.requiresCustomNote && !(note && String(note).trim())) { toast('该原因须填写备注', 'error'); return false; }
              await api('/api/admin/users/' + encodeURIComponent(userId) + '/post-restriction', {
                method: 'PUT',
                body: JSON.stringify({ postRestrictedUntil: until, reasonCode: reasonCode, note: note ? String(note).trim() : null })
              });
              toast('已禁动态 ' + n + ' 天（' + reasonCode + '）');
              render();
              return true;
            };
            if (tpl && tpl.requiresCustomNote) {
              showPrompt('处置备注', '该原因须填写备注', '', '备注', finish);
              return true;
            }
            return finish(null);
          });
        return true;
      });
  }

  async function openMessageRestrictFlow(userId) {
    await ensureDispositionTemplates();
    var maxDays = dispositionTemplates.maxMessageRestrictDays || 90;
    var appeal = dispositionTemplates.appealNoticeZh || '';
    var reasons = dispositionTemplates.messageRestrictReasons || [];
    showSelect('Message restriction', '限制发送消息（enforced by rejectIfMessageRestricted）。\n' + appeal,
      [{ value: 'unrestrict_messages', label: '解除禁言' }].concat(reasons.map(function (r) {
        return { value: r.code, label: (r.labelZh || r.code) + '（默认 ' + r.defaultDays + ' 天）' };
      })), 'spam_chat', async function (reasonCode) {
        if (reasonCode === 'unrestrict_messages' || reasonCode === dispositionTemplates.unrestrictMessagesReasonCode) {
          showPrompt('解除禁言', '可选备注（最多 400 字）', '', '备注', async function (note) {
            await api('/api/admin/users/' + encodeURIComponent(userId) + '/message-restriction', {
              method: 'PUT',
              body: JSON.stringify({ messageRestrictedUntil: 0, reasonCode: dispositionTemplates.unrestrictMessagesReasonCode || 'unrestrict_messages', note: note || null })
            });
            toast('已解除禁言');
            render();
            return true;
          });
          return true;
        }
        var tpl = reasons.find(function (r) { return r.code === reasonCode; });
        showPrompt('禁言天数', '原因：' + (tpl ? tpl.labelZh : reasonCode) + '（1–' + maxDays + ' 天）\n' + appeal,
          String(tpl ? tpl.defaultDays : 1), '天数', async function (val) {
            var n = Number(val);
            if (!Number.isFinite(n) || n < 1 || n > maxDays) { toast('天数无效', 'error'); return false; }
            var until = Date.now() + Math.round(n * 86400000);
            var finish = async function (note) {
              if (tpl && tpl.requiresCustomNote && !(note && String(note).trim())) { toast('该原因须填写备注', 'error'); return false; }
              await api('/api/admin/users/' + encodeURIComponent(userId) + '/message-restriction', {
                method: 'PUT',
                body: JSON.stringify({ messageRestrictedUntil: until, reasonCode: reasonCode, note: note ? String(note).trim() : null })
              });
              toast('已禁言 ' + n + ' 天（' + reasonCode + '）');
              render();
              return true;
            };
            if (tpl && tpl.requiresCustomNote) {
              showPrompt('处置备注', '该原因须填写备注', '', '备注', finish);
              return true;
            }
            return finish(null);
          });
        return true;
      });
  }

  async function showUserDetail(id) {
    var d = await api('/api/admin/users/' + encodeURIComponent(id) + '/detail');
    el('drawer-title').textContent = d.name || '用户详情';
    var status = userStatusBadge(d);
    var deleted = !!d.deletedAt;
    var html = '<div class="detail-section"><div style="display:flex;align-items:center;gap:14px">' +
      '<span class="avatar-placeholder" style="width:54px;height:54px;font-size:1.2rem">' + esc((d.name || '?').slice(0, 1).toUpperCase()) + '</span>' +
      '<div style="min-width:0"><div style="font-size:1.1rem;font-weight:750">' + esc(d.name) + '</div>' +
      '<div class="cell-sub">' + esc(d.email) + '</div></div></div></div>' +
      '<div class="detail-section"><h4>账号状态</h4><div class="detail-grid">' +
      '<div class="detail-item"><span class="label">用户 ID</span><span class="value mono">' + esc(d.id) + '</span></div>' +
      '<div class="detail-item"><span class="label">状态</span><span class="value">' + status + '</span></div>' +
      '<div class="detail-item"><span class="label">禁动态至</span><span class="value">' + (d.postRestrictedUntil > Date.now() ? esc(date(d.postRestrictedUntil)) : '无') + '</span></div>' +
      '<div class="detail-item"><span class="label">禁消息至</span><span class="value">' + (d.messageRestrictedUntil > Date.now() ? esc(date(d.messageRestrictedUntil)) : '无') + '</span></div>' +
      '<div class="detail-item"><span class="label">最近活跃</span><span class="value">' + esc(date(d.lastActiveAt)) + '</span></div>' +
      '<div class="detail-item"><span class="label">审核员</span><span class="value">' + (d.isModerator ? '是（App 内审批）' : '否') + '</span></div>' +
      '</div></div>' +
      '<div class="detail-section"><h4>活动统计</h4><div class="detail-grid">' +
      '<div class="detail-item"><span class="label">消息数</span><span class="value mono">' + fmtNumber(d.messageCount) + '</span></div>' +
      '<div class="detail-item"><span class="label">动态数</span><span class="value mono">' + fmtNumber(d.postCount) + '</span></div>' +
      '<div class="detail-item"><span class="label">评论数</span><span class="value mono">' + fmtNumber(d.commentCount) + '</span></div>' +
      '<div class="detail-item"><span class="label">群聊数</span><span class="value mono">' + fmtNumber(d.chatCount) + '</span></div>' +
      '<div class="detail-item"><span class="label">推送令牌</span><span class="value mono">' + fmtNumber(d.pushTokenCount) + '</span></div>' +
      '<div class="detail-item"><span class="label">相关举报</span><span class="value mono">' + fmtNumber(d.reportCount) + '</span></div>' +
      '</div></div>';

    if (deleted) {
      html += '<div class="detail-section"><h4>注销与数据保留</h4><div class="detail-note">' +
        '注销时间：' + esc(date(d.deletedAt)) + '。资料已匿名化，登录会话、推送令牌、好友关系、动态与 Signal 密钥已删除；' +
        '其他会话中的消息仍为密文，后台不可解密。此操作不可恢复。</div></div>';
    } else {
      html += '<div class="detail-section"><h4>角色与处置</h4>' +
        '<div class="btn-row" style="margin-top:8px">' +
        (d.isModerator
          ? '<button class="btn btn-ghost btn-sm" type="button" data-ua="revoke-mod" data-user-id="' + esc(d.id) + '">撤销审核员</button>'
          : '<button class="btn btn-soft btn-sm" type="button" data-ua="grant-mod" data-user-id="' + esc(d.id) + '">授予审核员</button>') +
        '<button class="btn btn-ghost btn-sm" type="button" data-ua="ban" data-user-id="' + esc(d.id) + '">封禁 / 解封</button>' +
        '<button class="btn btn-ghost btn-sm" type="button" data-ua="post" data-user-id="' + esc(d.id) + '">禁动态</button>' +
        '<button class="btn btn-ghost btn-sm" type="button" data-ua="mute" data-user-id="' + esc(d.id) + '">禁言</button>' +
        '</div></div>' +
        '<div class="detail-section"><h4>安全操作</h4><div class="btn-row" style="margin-top:8px">' +
        '<button class="btn btn-danger btn-sm" type="button" data-ua="force-logout" data-user-id="' + esc(d.id) + '">强制下线</button>' +
        '<button class="btn btn-sm" type="button" data-ua="sessions" data-user-id="' + esc(d.id) + '">会话与设备</button>' +
        '<button class="btn btn-sm" type="button" data-ua="disable-totp" data-user-id="' + esc(d.id) + '">关闭 TOTP</button>' +
        '</div></div>';
    }
    el('drawer-body').innerHTML = html;
    el('drawer-body').onclick = function (ev) {
      var btn = ev.target.closest ? ev.target.closest('button[data-ua]') : null;
      if (!btn) return;
      var uid = btn.getAttribute('data-user-id');
      switch (btn.getAttribute('data-ua')) {
        case 'force-logout': adminForceLogout(uid); break;
        case 'sessions': adminLoadUserSessions(uid); break;
        case 'mute': openMessageRestrictFlow(uid); break;
        case 'ban': openBanFlow(uid); break;
        case 'post': openPostRestrictFlow(uid); break;
        case 'grant-mod': adminSetModerator(uid, true); break;
        case 'revoke-mod': adminSetModerator(uid, false); break;
        case 'disable-totp': adminDisableTotp(uid); break;
      }
    };
    el('drawer-overlay').classList.remove('hidden');
  }

  async function adminForceLogout(userId) {
    showConfirm('强制下线', '强制下线用户 ' + userId + ' 的所有设备？', 'warn', async function () {
      await api('/api/admin/users/' + encodeURIComponent(userId) + '/force-logout', { method: 'POST', body: '{}' });
      toast('已强制下线');
    });
  }

  async function adminLoadUserSessions(userId) {
    var data = await api('/api/admin/users/' + encodeURIComponent(userId) + '/sessions?includeRevoked=1');
    var lines = [];
    lines.push('有效刷新会话：' + (data.activeRefreshCount || 0));
    (data.refreshSessions || []).slice(0, 20).forEach(function (s) {
      lines.push((s.active ? '[active] ' : '[revoked] ') + s.tokenHashPrefix + ' · exp ' + date(s.expiresAt));
    });
    lines.push('Signal 设备：' + ((data.signalDevices || []).length));
    (data.signalDevices || []).slice(0, 12).forEach(function (d) {
      lines.push('#' + d.deviceId + ' ' + (d.deviceName || '') + ' ' + (d.status || '') + ' · ' + date(d.lastSeenAt));
    });
    lines.push('推送令牌：' + ((data.pushTokens || []).length));
    showPrompt('用户会话', (lines.join('\n') || '无会话') + '\n\n输入 session prefix 撤销一条，或 ALL 强制下线全部', '', 'prefix 或 ALL', async function (action) {
      action = String(action || '').trim();
      if (!action) return false;
      if (action.toUpperCase() === 'ALL') {
        await api('/api/admin/users/' + encodeURIComponent(userId) + '/sessions/revoke', { method: 'POST', body: JSON.stringify({ all: true }) });
        toast('已撤销全部会话');
      } else {
        await api('/api/admin/users/' + encodeURIComponent(userId) + '/sessions/revoke', { method: 'POST', body: JSON.stringify({ tokenHashPrefix: action }) });
        toast('已撤销前缀 ' + action);
      }
      return true;
    });
  }

  async function adminSetModerator(userId, enabled) {
    showConfirm(enabled ? '授予审核员' : '撤销审核员',
      enabled ? '对方不会进入网页后台。用 App 登录后，设置里会出现「审核与风控」，用于处理举报和风控队列。' : '撤销后，对方 App 设置里不再出现「审核与风控」。',
      enabled ? 'info' : 'warn', async function () {
        await api('/api/admin/users/' + encodeURIComponent(userId) + '/moderator', {
          method: 'PUT', body: JSON.stringify({ enabled: !!enabled })
        });
        toast(enabled ? '已授予审核员' : '已撤销审核员');
        A.closeDrawer();
        render();
      });
  }

  async function adminDisableTotp(userId) {
    showConfirm('关闭 TOTP', '关闭用户 ' + userId + ' 的动态验证码？', 'warn', async function () {
      await api('/api/admin/users/' + encodeURIComponent(userId) + '/disable-totp', { method: 'POST', body: '{}' });
      toast('已关闭 TOTP');
    });
  }

  /* ─── 内容：动态 / 评论 / 群组 / 消息 ────────────────────────────── */
  function contentTabs() {
    var defs = [
      { id: 'posts', label: '动态' },
      { id: 'comments', label: '评论' },
      { id: 'chats', label: '群聊' },
      { id: 'messages', label: '消息检索' }
    ];
    return '<div class="subtabs">' + defs.map(function (d) {
      return '<button type="button" class="subtab' + (activeSub === d.id ? ' active' : '') + '" data-goto-page="content" data-goto-sub="' + d.id + '">' + d.label + '</button>';
    }).join('') + '</div>';
  }

  function bindSubtabs(root) {
    (root || document).querySelectorAll('[data-goto-page]').forEach(function (b) {
      b.onclick = function () { navigate(b.getAttribute('data-goto-page'), b.getAttribute('data-goto-sub') || ''); };
    });
  }

  async function loadPosts(seq) {
    var q = searches.posts || '';
    var st = filters.posts || '';
    var offset = pageOf('posts') * PAGE_SIZE;
    var url = '/api/admin/posts?limit=' + PAGE_SIZE + '&offset=' + offset;
    if (q) url += '&q=' + encodeURIComponent(q);
    if (st) url += '&status=' + encodeURIComponent(st);
    var rows = asList(await api(url));

    var statusChips = chipRow('filter-posts', [
      { value: '', label: '全部状态' },
      { value: 'PUBLISHED', label: '已发布' },
      { value: 'HELD', label: '已暂扣' },
      { value: 'DELETED', label: '已删除' }
    ], st);

    var body = rows.map(function (p) {
      var badge = p.status === 'PUBLISHED' ? '<span class="badge badge-green">已发布</span>'
        : p.status === 'HELD' ? '<span class="badge badge-orange">已暂扣</span>'
          : '<span class="badge badge-red">已删除</span>';
      return '<tr><td><div class="user-cell"><span class="avatar-placeholder">' + esc((p.authorName || '?').slice(0, 1).toUpperCase()) + '</span>' +
        '<div style="min-width:0"><div class="cell-main">' + esc(p.authorName) + '</div><div class="cell-id">' + esc(p.authorId) + '</div></div></div></td>' +
        '<td><span class="cell-clip" title="' + esc(p.content) + '">' + esc(String(p.content || '').slice(0, 200)) + (String(p.content || '').length > 200 ? '…' : '') + '</span></td>' +
        '<td>' + badge + '</td><td>' + esc(date(p.createdAt)) + '</td>' +
        '<td class="cell-actions"><button class="btn btn-danger btn-sm" type="button" data-post-delete="' + esc(p.id) + '">' + icon('trash') + '删除</button></td></tr>';
    }).join('');
    if (!body) body = emptyRow(5, '暂无动态', '当前筛选条件下没有动态。', 'content');

    var html = pageHead('内容管理', '审核公开动态，必要时删除内容。', '') + contentTabs() +
      '<section class="card"><div class="card-head">' + searchBar('posts', '搜索动态内容…') + '</div>' +
      '<div class="filter-row">' + statusChips + '<span class="muted" style="font-size:.72rem">聊天密文不在这里展示。</span></div>' +
      '<div class="card-body flush">' + table(['作者', '内容', ['状态', 'th-status'], '发布时间', ['操作', 'th-actions']], body) + '</div>' +
      '<div class="card-body">' + pager('posts', rows.length) + '</div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    bindSearch('posts', render);
    bindChips('filter-posts', render, 'posts');
    bindPager('posts', rows.length, render);
    document.querySelectorAll('[data-post-delete]').forEach(function (b) {
      b.onclick = function () {
        showConfirm('删除动态', '确认删除这条动态？此操作不可逆。', 'danger', async function () {
          await api('/api/admin/posts/' + encodeURIComponent(b.getAttribute('data-post-delete')), { method: 'DELETE' });
          toast('动态已删除');
          render();
          loadNavBadges();
        });
      };
    });
  }

  async function loadComments(seq) {
    var q = searches.comments || '';
    var offset = pageOf('comments') * PAGE_SIZE;
    var url = '/api/admin/comments?limit=' + PAGE_SIZE + '&offset=' + offset;
    if (q) url += '&q=' + encodeURIComponent(q);
    var rows = asList(await api(url));
    var body = rows.map(function (c) {
      return '<tr><td><div class="user-cell"><span class="avatar-placeholder">' + esc((c.authorName || '?').slice(0, 1).toUpperCase()) + '</span>' +
        '<div style="min-width:0"><div class="cell-main">' + esc(c.authorName) + '</div><div class="cell-id">' + esc(c.authorId) + '</div></div></div></td>' +
        '<td><span class="cell-clip" title="' + esc(c.content) + '">' + esc(String(c.content || '').slice(0, 200)) + (String(c.content || '').length > 200 ? '…' : '') + '</span></td>' +
        '<td><span class="cell-id">' + esc(c.postId) + '</span></td><td>' + esc(date(c.createdAt)) + '</td>' +
        '<td class="cell-actions"><button class="btn btn-danger btn-sm" type="button" data-comment-delete="' + esc(c.id) + '">' + icon('trash') + '删除</button></td></tr>';
    }).join('');
    if (!body) body = emptyRow(5, '暂无评论', '当前筛选条件下没有评论。', 'content');
    var html = pageHead('内容管理', '审核公开动态，必要时删除内容。', '') + contentTabs() +
      '<section class="card"><div class="card-head">' + searchBar('comments', '搜索评论内容或作者…') + '</div>' +
      '<div class="card-body flush">' + table(['作者', ['评论内容', 'th-message'], '动态 ID', '时间', ['操作', 'th-actions']], body) + '</div>' +
      '<div class="card-body">' + pager('comments', rows.length) + '</div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    bindSearch('comments', render);
    bindPager('comments', rows.length, render);
    document.querySelectorAll('[data-comment-delete]').forEach(function (b) {
      b.onclick = function () {
        showConfirm('删除评论', '确认删除这条评论？', 'danger', async function () {
          await api('/api/admin/comments/' + encodeURIComponent(b.getAttribute('data-comment-delete')), { method: 'DELETE' });
          toast('评论已删除');
          render();
        });
      };
    });
  }

  async function loadChats(seq) {
    var q = searches.chats || '';
    var offset = pageOf('chats') * PAGE_SIZE;
    var url = '/api/admin/chats?groupOnly=true&limit=' + PAGE_SIZE + '&offset=' + offset;
    if (q) url += '&q=' + encodeURIComponent(q);
    var rows = asList(await api(url));
    var body = rows.map(function (c) {
      var typeBadge = c.chatType === 'CHANNEL' ? '<span class="badge badge-purple">频道</span>' : '<span class="badge badge-blue">群聊</span>';
      return '<tr><td><div class="cell-main">' + esc(c.groupName || '(未命名)') + '</div><div class="cell-id">' + esc(c.id) + '</div></td>' +
        '<td>' + typeBadge + '</td><td class="num">' + fmtNumber(c.memberCount) + ' 人</td>' +
        '<td>' + esc(c.lastActivity ? timeAgo(c.lastActivity) : '—') + '</td>' +
        '<td class="cell-actions">' + (c.isGroup ? '<button class="btn btn-danger btn-sm" type="button" data-chat-dissolve="' + esc(c.id) + '">' + icon('trash') + '解散</button>' : '—') + '</td></tr>';
    }).join('');
    if (!body) body = emptyRow(5, '暂无群聊', '当前没有匹配的群聊。', 'group');
    var html = pageHead('内容管理', '审核公开动态，必要时删除内容。', '') + contentTabs() +
      '<section class="card"><div class="card-head">' + searchBar('chats', '搜索群名称…') + '</div>' +
      '<div class="card-body flush">' + table(['群名称', '类型', '成员数', '最后活动', ['操作', 'th-actions']], body) + '</div>' +
      '<div class="card-body">' + pager('chats', rows.length) + '</div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    bindSearch('chats', render);
    bindPager('chats', rows.length, render);
    document.querySelectorAll('[data-chat-dissolve]').forEach(function (b) {
      b.onclick = function () {
        var id = b.getAttribute('data-chat-dissolve');
        showConfirm('解散群聊', '解散后所有成员将被移除，聊天记录将被删除，此操作不可逆。确认解散群聊 ' + id + '？', 'danger', async function () {
          await api('/api/admin/chats/' + encodeURIComponent(id), { method: 'DELETE' });
          toast('群聊已解散');
          render();
        });
      };
    });
  }

  async function loadMessages(seq) {
    var q = searches.messages || '';
    var html = pageHead('内容管理', '审核公开动态，必要时删除内容。', '') + contentTabs() +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">消息元数据检索</h2>' +
      '<p class="card-sub">端到端加密载荷不可读。可按消息 ID、类型、系统/拍一拍文本、会话 ID 或发送者 ID 检索元数据。</p></div></div>' +
      '<div class="card-body">' +
      '<div class="toolbar" style="margin-bottom:14px">' +
      '<label class="search-field"><span style="position:absolute;left:11px;color:var(--text-3)">' + icon('search') + '</span><input id="msg-q" value="' + esc(q) + '" placeholder="关键词 / ID / 类型"/></label>' +
      '<input id="msg-chat" placeholder="会话 ID" style="max-width:180px"/>' +
      '<input id="msg-user" placeholder="发送者 ID" style="max-width:180px"/>' +
      '<button class="btn btn-primary btn-sm" type="button" id="msg-search-btn">搜索</button>' +
      '</div><div id="msg-results">' + UI.empty('输入筛选条件后搜索', '至少填写关键词、会话 ID 或发送者 ID 之一。', 'search') + '</div>' +
      '</div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));

    async function run() {
      var qq = (el('msg-q').value || '').trim();
      var chatId = (el('msg-chat').value || '').trim();
      var userId = (el('msg-user').value || '').trim();
      searches.messages = qq;
      if (!qq && !chatId && !userId) { toast('请填写关键词、会话 ID 或发送者 ID', 'error'); return; }
      var url = '/api/admin/messages/search?limit=50&offset=0';
      if (qq) url += '&q=' + encodeURIComponent(qq);
      if (chatId) url += '&chatId=' + encodeURIComponent(chatId);
      if (userId) url += '&userId=' + encodeURIComponent(userId);
      el('msg-results').innerHTML = '<div class="loading-state" style="min-height:160px"><div class="spinner"></div><span>检索中…</span></div>';
      try {
        var data = await api(url);
        var items = asList(data);
        var rows = items.map(function (m) {
          var flags = [];
          if (m.sealedSender) flags.push('sealed');
          if (m.e2eeLikely) flags.push('e2ee?');
          return '<tr><td>' + esc(date(m.timestamp)) + '</td><td><span class="cell-id">' + esc(m.chatId) + '</span></td>' +
            '<td><span class="cell-id">' + esc(m.senderId) + '</span></td><td>' + esc(m.type) + '</td>' +
            '<td><span class="cell-clip" style="max-width:300px;white-space:normal;word-break:break-all">' + esc(m.contentPreview || '—') + '</span></td>' +
            '<td>' + esc(flags.join(', ') || '—') + '</td></tr>';
        }).join('');
        if (!rows) rows = emptyRow(6, '没有命中', '换一个关键词或缩小筛选范围。', 'search');
        var out = table(['时间', '会话', '发送者', '类型', '预览', '标记'], rows);
        if (data && data.count >= 50) out += '<p class="card-sub" style="margin-top:10px">结果可能被截断（仅显示前 50 条），请细化筛选条件后重试。</p>';
        el('msg-results').innerHTML = out;
      } catch (e) {
        el('msg-results').innerHTML = UI.errorBanner(e);
        UI.bindRetry(el('msg-results'), run);
      }
    }
    el('msg-search-btn').onclick = run;
    el('msg-q').onkeydown = function (e) { if (e.key === 'Enter') run(); };
    if (q) run();
  }

  /* ─── 举报 ───────────────────────────────────────────────────────── */
  var reportReasonLabels = {
    SPAM: '垃圾信息', HARASSMENT: '骚扰', HATE_SPEECH: '仇恨言论', VIOLENCE: '暴力',
    ILLEGAL_CONTENT: '违法内容', INAPPROPRIATE: '不当内容', OTHER: '其他'
  };
  function reportReasonLabel(r) { return reportReasonLabels[r] || r; }

  async function loadReports(seq) {
    var st = filters.reports || 'OPEN';
    var offset = pageOf('reports') * PAGE_SIZE;
    var url = '/api/admin/reports?limit=' + PAGE_SIZE + '&offset=' + offset;
    if (st) url += '&status=' + encodeURIComponent(st);
    var rows = asList(await api(url));

    var statusChips = '<div class="chips" id="filter-reports">' + chipButtons([
      { value: 'OPEN', label: '待处理' },
      { value: 'RESOLVED', label: '已处置' },
      { value: 'REJECTED', label: '已驳回' },
      { value: '', label: '全部' }
    ], st) + '</div>';

    var body = rows.map(function (r) {
      var statusBadge = r.status === 'OPEN' ? '<span class="badge badge-red">待处理</span>'
        : r.status === 'RESOLVED' ? '<span class="badge badge-green">已处置</span>'
          : '<span class="badge">已驳回</span>';
      var typeLabel = { MESSAGE: '消息', POST: '动态', COMMENT: '评论', USER: '用户' }[r.targetType] || r.targetType;
      var actionSelect = '<select class="filter-select" data-action-select="' + esc(r.id) + '" style="font-size:.74rem;min-width:148px">' +
        '<option value="NO_ACTION">仅关闭</option><option value="DELETE_CONTENT">删除内容</option>' +
        '<option value="RESTRICT_MESSAGES_24H">禁发消息 24h</option><option value="RESTRICT_POSTS_7D">禁发动态 7d</option>' +
        '<option value="SUSPEND_24H">停用 24h</option></select>';
      return '<tr><td><div class="cell-main">' + esc(typeLabel) + '</div><div class="cell-id">' + esc(r.targetId) + '</div></td>' +
        '<td><div class="cell-main">' + esc(reportReasonLabel(r.reason)) + '</div><div class="cell-sub">' + esc(r.description || '—') + '</div></td>' +
        '<td>' + statusBadge + (r.actionTaken ? '<div class="cell-sub">' + esc(r.actionTaken) + '</div>' : '') + '</td>' +
        '<td>' + esc(date(r.createdAt)) + '</td>' +
        '<td class="cell-actions"><div class="stack-sm">' + actionSelect +
        (r.status === 'OPEN' ? '<div class="btn-row"><button class="btn btn-primary btn-sm" type="button" data-report-action="' + esc(r.id) + '">执行</button>' +
          '<button class="btn btn-ghost btn-sm" type="button" data-report-reject="' + esc(r.id) + '">驳回</button></div>' : '<span class="muted">—</span>') +
        '</div></td></tr>';
    }).join('');
    if (!body) body = emptyRow(5, '暂无举报', '当前状态下没有举报记录。', 'flag');

    var html = pageHead('举报审核', '处理用户举报。消息类举报请让审核员在 App 内处理。', '') +
      '<section class="card"><div class="filter-row" style="padding-top:16px">' + statusChips +
      '<span class="muted" style="font-size:.72rem">聊天密文后台不可见；消息举报应在 App「审核与风控」处理。</span></div>' +
      '<div class="card-body flush">' + table(['目标', ['原因', 'th-message'], ['状态', 'th-status'], '时间', ['操作', 'th-actions']], body) + '</div>' +
      '<div class="card-body">' + pager('reports', rows.length) + '</div></section>';
    if (!setContent(seq, html)) return;
    bindChips('filter-reports', render, 'reports');
    bindPager('reports', rows.length, render);
    document.querySelectorAll('[data-report-action]').forEach(function (b) {
      b.onclick = function () {
        var id = b.getAttribute('data-report-action');
        var select = document.querySelector('[data-action-select="' + id + '"]');
        showPrompt('处置举报', '处置备注（可留空）', '', '备注', async function (note) {
          showConfirm('执行处置', '确认执行 ' + select.value + '？', 'warn', async function () {
            await api('/api/admin/reports/' + encodeURIComponent(id) + '/action', {
              method: 'POST', body: JSON.stringify({ action: select.value, resolutionNote: note })
            });
            toast('举报处置已执行');
            render();
            loadNavBadges();
          });
          return true;
        });
      };
    });
    document.querySelectorAll('[data-report-reject]').forEach(function (b) {
      b.onclick = function () {
        var id = b.getAttribute('data-report-reject');
        showPrompt('驳回举报', '驳回原因', '', '原因', async function (note) {
          await api('/api/admin/reports/' + encodeURIComponent(id) + '/status', {
            method: 'PUT', body: JSON.stringify({ status: 'REJECTED', resolutionNote: note })
          });
          toast('举报已驳回');
          render();
          loadNavBadges();
          return true;
        });
      };
    });
  }

  /* ─── 风控：事件 / 规则 ──────────────────────────────────────────── */
  function riskTabs() {
    return '<div class="subtabs">' +
      '<button type="button" class="subtab' + (activeSub === 'events' ? ' active' : '') + '" data-goto-page="risk" data-goto-sub="events">待处理事件</button>' +
      '<button type="button" class="subtab' + (activeSub === 'rules' ? ' active' : '') + '" data-goto-page="risk" data-goto-sub="rules">匹配规则</button>' +
      '</div>';
  }

  async function loadRisk(seq) {
    if (activeSub === 'rules') return loadRiskRules(seq);
    return loadRiskEvents(seq);
  }

  async function loadRiskEvents(seq) {
    var pendingOnly = filters['risk-events'] === 'true';
    var offset = pageOf('risk-events') * PAGE_SIZE;
    var url = '/api/admin/risk-events?limit=' + PAGE_SIZE + '&offset=' + offset;
    if (pendingOnly) url += '&pending=true';
    var rows = asList(await api(url));

    var statusChips = '<div class="chips" id="filter-risk-events">' + chipButtons([
      { value: 'true', label: '仅待处理' },
      { value: '', label: '全部事件' }
    ], filters['risk-events']) + '</div>';

    var body = rows.map(function (r) {
      var statusBadge = r.needsReview ? '<span class="badge badge-red">待处理</span>' : '<span class="badge badge-green">已处理</span>';
      var sourceBadge = { POST: '<span class="badge badge-blue">动态</span>', COMMENT: '<span class="badge badge-purple">评论</span>', MESSAGE: '<span class="badge">消息</span>' }[r.source] || '<span class="badge">' + esc(r.source) + '</span>';
      var aiBadge = r.ruleId === 'rule_ai_content' ? ' <span class="badge badge-orange">AI</span>' : '';
      var actions = r.needsReview ?
        '<div class="btn-row">' +
        '<button class="btn btn-primary btn-sm" type="button" data-risk-resolve="' + esc(r.id) + '">已处理</button>' +
        '<button class="btn btn-danger btn-sm" type="button" data-risk-ban="' + esc(r.userId) + '">封禁 7d</button>' +
        '<button class="btn btn-ghost btn-sm" type="button" data-risk-mute="' + esc(r.userId) + '">禁言 1d</button>' +
        (r.source === 'POST' && r.referenceId ? '<button class="btn btn-ghost btn-sm" type="button" data-risk-del-post="' + esc(r.referenceId) + '">删动态</button>' : '') +
        (r.source === 'COMMENT' && r.referenceId ? '<button class="btn btn-ghost btn-sm" type="button" data-risk-del-comment="' + esc(r.referenceId) + '">删评论</button>' : '') +
        '</div>' : '<span class="muted">—</span>';
      return '<tr><td><span class="cell-id">' + esc(r.userId) + '</span></td>' +
        '<td>' + sourceBadge + aiBadge + '</td><td><span class="badge badge-orange">' + esc(r.action) + '</span></td>' +
        '<td><span class="cell-clip" style="max-width:200px">' + esc(r.matched || '—') + '</span></td>' +
        '<td>' + statusBadge + '</td><td>' + esc(date(r.createdAt)) + '</td>' +
        '<td class="cell-actions">' + actions + '</td></tr>';
    }).join('');
    if (!body) body = emptyRow(7, '暂无风控事件', '当前筛选条件下没有事件。', 'moderation');

    var html = pageHead('风控中心', '规则命中后的待处理队列，可直接封禁、禁言或删除内容。', '') + riskTabs() +
      '<section class="card"><div class="filter-row" style="padding-top:16px">' + statusChips +
      '<span class="muted" style="font-size:.72rem">封禁 7 天 / 禁言 1 天会立即生效。</span></div>' +
      '<div class="card-body flush">' + table(['用户', '来源', '动作', ['匹配', 'th-message'], ['状态', 'th-status'], '时间', ['操作', 'th-actions']], body) + '</div>' +
      '<div class="card-body">' + pager('risk-events', rows.length) + '</div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    bindChips('filter-risk-events', render, 'risk-events');
    bindPager('risk-events', rows.length, render);

    document.querySelectorAll('[data-risk-resolve]').forEach(function (b) {
      b.onclick = async function () {
        try {
          await api('/api/admin/risk-events/' + encodeURIComponent(b.getAttribute('data-risk-resolve')) + '/resolve', { method: 'PUT' });
          toast('事件已标记为已处理');
          render();
          loadNavBadges();
        } catch (e) { toast('操作失败：' + errText(e), 'error'); }
      };
    });
    document.querySelectorAll('[data-risk-ban]').forEach(function (b) {
      b.onclick = function () {
        var uid = b.getAttribute('data-risk-ban');
        showConfirm('封禁 7 天', '对用户 ' + uid + ' 执行站点封禁（原因：垃圾广告）。会立刻踢下线。', 'danger', async function () {
          var until = Date.now() + 7 * 24 * 60 * 60 * 1000;
          await api('/api/admin/users/' + encodeURIComponent(uid) + '/status', {
            method: 'PUT', body: JSON.stringify({ bannedUntil: until, reasonCode: 'spam', note: '风控事件处置' })
          });
          toast('已封禁 7 天');
          render();
        });
      };
    });
    document.querySelectorAll('[data-risk-mute]').forEach(function (b) {
      b.onclick = function () {
        var uid = b.getAttribute('data-risk-mute');
        showConfirm('禁言 1 天', '限制用户 ' + uid + ' 发消息 1 天（原因：刷屏）。', 'warn', async function () {
          var until = Date.now() + 24 * 60 * 60 * 1000;
          await api('/api/admin/users/' + encodeURIComponent(uid) + '/message-restriction', {
            method: 'PUT', body: JSON.stringify({ messageRestrictedUntil: until, reasonCode: 'spam_chat', note: '风控事件处置' })
          });
          toast('已禁言 1 天');
          render();
        });
      };
    });
    document.querySelectorAll('[data-risk-del-post]').forEach(function (b) {
      b.onclick = async function () {
        try {
          await api('/api/admin/posts/' + encodeURIComponent(b.getAttribute('data-risk-del-post')), { method: 'DELETE' });
          toast('动态已删除');
          render();
        } catch (e) { toast('删除失败：' + errText(e), 'error'); }
      };
    });
    document.querySelectorAll('[data-risk-del-comment]').forEach(function (b) {
      b.onclick = async function () {
        try {
          await api('/api/admin/comments/' + encodeURIComponent(b.getAttribute('data-risk-del-comment')), { method: 'DELETE' });
          toast('评论已删除');
          render();
        } catch (e) { toast('删除失败：' + errText(e), 'error'); }
      };
    });
  }

  async function loadRiskRules(seq) {
    var rows = asList(await api('/api/admin/moderation-rules'));
    var byId = {};
    rows.forEach(function (r) { byId[r.id] = r; });

    var body = rows.map(function (r) {
      return '<tr><td><div class="cell-main">' + esc(r.name) + '</div><div class="cell-id">' + esc(r.id) + '</div></td>' +
        '<td><span class="badge">' + esc(r.scope) + '</span></td>' +
        '<td><div class="cell-main">' + esc(r.matchType) + '</div><div class="cell-id">' + esc(r.pattern || '') + '</div></td>' +
        '<td><span class="badge badge-purple">' + esc(r.action) + '</span></td>' +
        '<td>' + (r.enabled ? '<span class="badge badge-green">启用</span>' : '<span class="badge">停用</span>') + '</td>' +
        '<td class="cell-actions"><div class="btn-row">' +
        '<button class="btn btn-ghost btn-sm" type="button" data-rule-edit="' + esc(r.id) + '">' + icon('edit') + '编辑</button>' +
        '<button class="btn btn-ghost btn-sm" type="button" data-rule-toggle="' + esc(r.id) + '">' + (r.enabled ? '停用' : '启用') + '</button>' +
        '<button class="btn btn-danger btn-sm" type="button" data-rule-delete="' + esc(r.id) + '">' + icon('trash') + '删除</button>' +
        '</div></td></tr>';
    }).join('');
    if (!body) body = emptyRow(6, '暂无风控规则', '创建第一条规则来扫描动态与评论。', 'moderation');

    var form = '<form id="rule-form" class="stack-sm">' +
      '<div class="grid-3">' +
      '<div class="field"><label>规则名称</label><input id="rule-name" placeholder="如：广告引流" required/></div>' +
      '<div class="field"><label>范围</label><select id="rule-scope"><option value="ALL">动态 + 评论</option><option value="POST">仅动态</option><option value="COMMENT">仅评论</option></select></div>' +
      '<div class="field"><label>怎么匹配</label><select id="rule-type"><option value="KEYWORD">关键词</option><option value="URL">链接</option><option value="REGEX">正则</option><option value="FREQUENCY">刷屏次数</option></select></div>' +
      '</div><div class="grid-3">' +
      '<div class="field"><label>匹配内容</label><input id="rule-pattern" placeholder="关键词、URL 或正则" required/></div>' +
      '<div class="field"><label>命中后</label><select id="rule-action"><option value="WARN_MOD">进待审队列</option><option value="AUTO_HOLD">扣留内容</option><option value="AUTO_DELETE">自动删除</option><option value="AUTO_RATE_LIMIT">自动限流</option></select></div>' +
      '<div class="field"><label>优先级（越小越先）</label><input id="rule-priority" type="number" value="100" min="0" max="10000"/></div>' +
      '</div><div class="btn-row"><button id="rule-submit" class="btn btn-primary btn-sm" type="submit">' + icon('plus') + '新增规则</button>' +
      '<button id="rule-cancel" class="btn btn-ghost btn-sm hidden" type="button">取消编辑</button></div></form>';

    var html = pageHead('风控中心', '规则只扫描动态与评论，不扫描聊天密文。', '') + riskTabs() +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">新建 / 编辑规则</h2>' +
      '<p class="card-sub">命中后会出现在「风控事件」，可封禁 / 禁言 / 删内容。</p></div></div>' +
      '<div class="card-body">' + form + '</div></section>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">全部规则</h2></div>' +
      '<div class="card-tools"><span class="badge badge-blue">' + rows.length + ' RULES</span></div></div>' +
      '<div class="card-body flush">' + table(['名称', '范围', ['匹配', 'th-message'], ['状态', 'th-status'], ['操作', 'th-actions']], body) + '</div></section>';

    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));

    var editing = '';
    function clearRuleForm() {
      editing = '';
      el('rule-form').reset();
      el('rule-priority').value = '100';
      el('rule-submit').textContent = '新增规则';
      el('rule-cancel').classList.add('hidden');
    }
    el('rule-cancel').onclick = clearRuleForm;
    el('rule-form').onsubmit = function (e) {
      e.preventDefault();
      var bodyObj = {
        name: el('rule-name').value,
        scope: el('rule-scope').value,
        matchType: el('rule-type').value,
        pattern: el('rule-pattern').value,
        action: el('rule-action').value,
        priority: Number(el('rule-priority').value)
      };
      var summary = (editing ? '更新' : '创建') + '规则「' + bodyObj.name + '」\n范围 ' + bodyObj.scope + ' · ' + bodyObj.matchType + ' · 动作 ' + bodyObj.action +
        (bodyObj.action === 'AUTO_DELETE' || bodyObj.action === 'AUTO_RATE_LIMIT' ? '\n该动作为自动处置，请二次确认。' : '');
      showConfirm(editing ? '确认更新规则' : '确认创建规则', summary, bodyObj.action === 'AUTO_DELETE' ? 'danger' : 'warn', async function () {
        try {
          if (editing) {
            await api('/api/admin/moderation-rules/' + encodeURIComponent(editing), { method: 'PUT', body: JSON.stringify(bodyObj) });
            toast('规则已更新');
          } else {
            await api('/api/admin/moderation-rules', { method: 'POST', body: JSON.stringify(bodyObj) });
            toast('规则已创建');
          }
          render();
          loadNavBadges();
        } catch (err) { toast(errText(err), 'error'); }
      });
    };
    document.querySelectorAll('[data-rule-edit]').forEach(function (b) {
      b.onclick = function () {
        var r = byId[b.getAttribute('data-rule-edit')];
        editing = r.id;
        el('rule-name').value = r.name;
        el('rule-scope').value = r.scope;
        el('rule-type').value = r.matchType;
        el('rule-pattern').value = r.pattern || '';
        el('rule-action').value = r.action;
        el('rule-priority').value = r.priority;
        el('rule-submit').textContent = '保存修改';
        el('rule-cancel').classList.remove('hidden');
        el('rule-name').focus();
      };
    });
    document.querySelectorAll('[data-rule-toggle]').forEach(function (b) {
      b.onclick = function () {
        var r = byId[b.getAttribute('data-rule-toggle')];
        var enabling = !r.enabled;
        showConfirm(enabling ? '确认启用规则' : '确认停用规则',
          (enabling ? '启用' : '停用') + '「' + r.name + '」（' + r.action + '）？' +
          (enabling && (r.action === 'AUTO_DELETE' || r.action === 'AUTO_RATE_LIMIT') ? '\n启用后将自动处置匹配内容，请确认已评估误伤。' : ''),
          enabling ? 'warn' : 'info', async function () {
            try {
              await api('/api/admin/moderation-rules/' + encodeURIComponent(r.id), { method: 'PUT', body: JSON.stringify({ enabled: enabling }) });
              toast(enabling ? '规则已启用' : '规则已停用');
              render();
              loadNavBadges();
            } catch (e) { toast(errText(e), 'error'); }
          });
      };
    });
    document.querySelectorAll('[data-rule-delete]').forEach(function (b) {
      b.onclick = function () {
        var id = b.getAttribute('data-rule-delete');
        showConfirm('删除规则', '确认删除风控规则 ' + id + '？', 'danger', async function () {
          await api('/api/admin/moderation-rules/' + encodeURIComponent(id), { method: 'DELETE' });
          toast('规则已删除');
          render();
          loadNavBadges();
        });
      };
    });
  }

  /* ─── AI 使用审计 ────────────────────────────────────────────────── */
  async function loadAiUsage(seq) {
    var q = searches['ai-usage'] || '';
    var offset = pageOf('ai-usage') * PAGE_SIZE;
    var url = '/api/admin/ai-usage?limit=' + PAGE_SIZE + '&offset=' + offset;
    if (q) url += '&userId=' + encodeURIComponent(q);
    var rows = asList(await api(url));

    var body = rows.map(function (r) {
      var ok = r.status === 'success' || r.status === 'SUCCESS' || r.status === 'OK';
      var tokens = typeof r.estimatedTokens === 'number' ? r.estimatedTokens : Math.ceil((r.inputChars || 0) / 4);
      return '<tr><td><span class="cell-id">' + esc(r.userId) + '</span></td>' +
        '<td><span class="badge badge-purple">' + esc(r.feature) + '</span></td>' +
        '<td>' + esc(r.model || '—') + '</td>' +
        '<td><span class="badge ' + (ok ? 'badge-green' : 'badge-red') + '">' + esc(r.status) + '</span></td>' +
        '<td class="num">' + fmtNumber(r.inputChars) + '</td><td class="num">' + fmtNumber(tokens) + '</td>' +
        '<td class="num">' + fmtNumber(r.contextMessages) + '</td>' +
        '<td class="num">' + (r.durationMs ? fmtNumber(r.durationMs) + ' ms' : '—') + '</td>' +
        '<td>' + esc(date(r.createdAt)) + '</td>' +
        '<td><span class="cell-clip" style="max-width:200px;white-space:normal">' + esc(r.error || '—') + '</span></td></tr>';
    }).join('');
    if (!body) body = emptyRow(10, '暂无 AI 调用记录', '当前筛选条件下没有审计记录。', 'ai');

    var html = pageHead('AI 使用审计', '只有模型、token、延迟与状态等元数据，不展示 prompt 或正文。', '') + diagnosticsTabs() +
      '<section class="card"><div class="card-head">' +
      '<div class="toolbar"><label class="search-field">' + icon('search') +
      '<input id="ai-usage-search" type="search" value="' + esc(q) + '" placeholder="按用户 ID 筛选"/></label>' +
      '<button class="btn btn-primary btn-sm" type="button" id="ai-usage-search-btn">筛选</button></div></div>' +
      '<div class="card-body flush">' + table(['用户', '功能', '模型', ['状态', 'th-status'], '输入字符', '估算 tokens', '上下文', '耗时', '时间', '错误'], body) + '</div>' +
      '<div class="card-body">' + pager('ai-usage', rows.length) + '</div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    bindPager('ai-usage', rows.length, render);
    var input = el('ai-usage-search');
    var btn = el('ai-usage-search-btn');
    function run() {
      searches['ai-usage'] = (input.value || '').trim();
      pages['ai-usage'] = 0;
      render();
    }
    btn.onclick = run;
    input.onkeydown = function (e) { if (e.key === 'Enter') { e.preventDefault(); run(); } };
  }

  /* ─── AI 设置 ────────────────────────────────────────────────────── */
  async function loadAiSettings(seq) {
    var data = await api('/api/admin/settings');
    var health = await optional(api('/api/admin/channel-health'));
    var s = data.settings || {};
    var def = data.defaults || {};
    function valOf(k) { return s[k] != null ? s[k] : def[k]; }
    function on(k) {
      var v = valOf(k);
      return String(v).toLowerCase() === 'true' || v === 1 || v === true;
    }

    function switchRow(key, title, hint) {
      return '<label class="setting-row"><span class="setting-copy"><span class="setting-name">' + esc(title) + '</span>' +
        '<span class="setting-key">' + esc(key) + '</span><span class="setting-key" style="display:block;font-family:var(--font);margin-top:3px">' + esc(hint || '') + '</span></span>' +
        '<span class="switch"><input type="checkbox" data-setting="' + esc(key) + '"' + (on(key) ? ' checked' : '') + '/><i></i></span></label>';
    }
    var budget = valOf('ai_daily_token_budget_per_user');
    var html = pageHead('AI 设置', 'AI 入口、审帖开关、重试与每日 token 预算。',
      '<button class="btn btn-primary" type="button" id="ai-settings-save">' + icon('check') + '保存 AI 设置</button>') +
      '<div class="grid-2"><section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">客户端 AI 入口</h2>' +
      '<p class="card-sub">关闭后用户无法在 App 打开助手 / 翻译 / 摘要。聊天密文不进毛豆云，模型由用户在设置里自配。</p></div></div>' +
      '<div class="card-body stack-sm">' + switchRow('ai_enabled', '客户端 AI 入口', '运行时 kill switch') + '</div></section>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">AI 审帖</h2>' +
      '<p class="card-sub">只审动态与评论明文；聊天密文永远不送。未配 API Key 时不拦截。</p></div></div>' +
      '<div class="card-body stack-sm">' + switchRow('ai_content_moderation_enabled', 'AI 审帖（动态 / 评论）', '命中后进入风控待审队列') +
      switchRow('ai_retry_enabled', '审帖上游重试', '上游 5xx / 超时重试一次') +
      '</div></section></div>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">预算与通道</h2></div>' +
      '<div class="card-tools"><span class="badge ' + (health && health.openaiConfigured ? 'badge-green' : 'badge-red') + '">' +
      (health && health.openaiConfigured ? 'OPENAI 已配置' : 'OPENAI 未配置') + '</span></div></div>' +
      '<div class="card-body"><label class="setting-row wide"><span class="setting-copy"><span class="setting-name">审帖每日 token 预算 / 用户</span>' +
      '<span class="setting-key">ai_daily_token_budget_per_user</span></span>' +
      '<input type="number" min="0" data-setting="ai_daily_token_budget_per_user" value="' + esc(budget == null ? '' : budget) + '"/></label>' +
      '<div class="detail-grid" style="margin-top:14px">' +
      '<div class="detail-item"><span class="label">模型</span><span class="value">' + esc((health && health.openaiModel) || '—') + '</span></div>' +
      '<div class="detail-item"><span class="label">AI 调用总数</span><span class="value mono">见概览 / 系统健康</span></div>' +
      '</div></div></section>';
    if (!setContent(seq, html)) return;
    var save = el('ai-settings-save');
    save.onclick = async function () {
      var updates = {};
      document.querySelectorAll('#content [data-setting]').forEach(function (node) {
        var key = node.getAttribute('data-setting');
        updates[key] = node.type === 'checkbox' ? (node.checked ? 'true' : 'false') : node.value;
      });
      try {
        await putSettings(updates, 'AI 设置已保存');
      } catch (e) { toast('保存失败：' + errText(e), 'error'); }
    };
  }

  /* ─── 活跃排行 ───────────────────────────────────────────────────── */
  function rankRows(entries, valueFmt) {
    if (!entries || !entries.length) return emptyRow(4, '暂无数据', '还没有可以排行的记录。', 'ranking');
    return entries.map(function (e, i) {
      var medal = i < 3 ? '<span class="rank-medal ' + ['gold', 'silver', 'bronze'][i] + '">' + (i + 1) + '</span>'
        : '<span class="rank-medal">' + (i + 1) + '</span>';
      var avatar = e.avatar
        ? '<img class="avatar-sm" src="' + esc(e.avatar) + '" alt=""/>'
        : '<span class="avatar-placeholder">' + esc((e.userName || '?').slice(0, 1).toUpperCase()) + '</span>';
      return '<tr><td style="width:48px">' + medal + '</td>' +
        '<td><div class="user-cell">' + avatar + '<div style="min-width:0"><div class="cell-main">' + esc(e.userName) + '</div>' +
        '<div class="cell-id">' + esc(e.userId) + '</div></div></div></td>' +
        '<td class="num" style="text-align:right;font-weight:650">' + (valueFmt ? valueFmt(e.value) : fmtNumber(e.value)) + '</td></tr>';
    }).join('');
  }

  async function loadRanking(seq) {
    var r = await api('/api/admin/ranking?limit=20');
    var rt = await optional(api('/api/admin/rich-trends'));
    var chartDefs = rt ? [
      { key: 'active', title: '活跃用户', points: rt.activeUsers, color: '#4f63f6' },
      { key: 'messages', title: '消息量', points: rt.newMessages, color: '#12a56a' },
      { key: 'attachments', title: '新增附件', points: rt.newAttachments, color: '#d97706' },
      { key: 'reports', title: '新增举报', points: rt.newReports, color: '#e0484f' },
      { key: 'ai', title: 'AI 调用', points: rt.newAiCalls, color: '#7c4dff' }
    ] : [];
    var charts = chartDefs.length ? '<div class="chart-grid" style="grid-template-columns:repeat(3,minmax(0,1fr))">' +
      chartDefs.slice(0, 3).map(function (d) { return chartCard('rk-' + d.key, d.title, d.points, d.color); }).join('') +
      '</div><div class="chart-grid" style="grid-template-columns:repeat(2,minmax(0,1fr));margin-top:14px">' +
      chartDefs.slice(3).map(function (d) { return chartCard('rk-' + d.key, d.title, d.points, d.color); }).join('') +
      '</div>' : '';

    var html = pageHead('活跃排行', '消息、动态、存储与群活跃 Top 20，以及近 7 日趋势。', '') +
      '<div class="kpi-grid">' +
      kpi('消息排行', (r.topMessagers || []).length, 'Top 20 发消息用户', 'message', 'blue', 'TOP') +
      kpi('动态排行', (r.topPosters || []).length, 'Top 20 发动态用户', 'content', 'green', 'TOP') +
      kpi('存储排行', (r.topStorageUsers || []).length, 'Top 20 存储用户', 'storage', 'orange', 'TOP') +
      kpi('群活跃', (r.mostActiveGroups || []).length, 'Top 20 活跃群', 'group', '', 'TOP') +
      '</div>' +
      (charts ? '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">近 7 日趋势</h2>' +
        '<p class="card-sub">活跃用户 / 消息 / 附件 / 举报 / AI 调用。</p></div></div><div class="card-body">' + charts + '</div></section>' : '') +
      '<div class="grid-2">' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">消息发送排行</h2></div></div><div class="card-body flush">' +
      table(['#', '用户', '数值'], rankRows(r.topMessagers)) + '</div></section>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">动态发布排行</h2></div></div><div class="card-body flush">' +
      table(['#', '用户', '数值'], rankRows(r.topPosters)) + '</div></section>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">存储用量排行</h2></div></div><div class="card-body flush">' +
      table(['#', '用户', '数值'], rankRows(r.topStorageUsers, fmtBytes)) + '</div></section>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">群活跃排行</h2></div></div><div class="card-body flush">' +
      table(['#', '群组', '数值'], rankRows(r.mostActiveGroups)) + '</div></section>' +
      '</div>';
    if (!setContent(seq, html)) return;
    chartDefs.forEach(function (d) { queueChart(el('rk-' + d.key), d.points, d.color, d.title); });
    flushCharts();
  }

  /* ─── 在线用户 ───────────────────────────────────────────────────── */
  async function loadOnline(seq) {
    var users = asList(await api('/api/admin/online?limit=500'));
    var body = users.map(function (u) {
      var avatar = u.avatar
        ? '<img class="avatar-sm" src="' + esc(u.avatar) + '" alt=""/>'
        : '<span class="avatar-placeholder">' + esc((u.name || '?').slice(0, 1).toUpperCase()) + '</span>';
      return '<tr><td><div class="user-cell">' + avatar + '<span class="cell-main">' + esc(u.name) + '</span><span class="online-dot"></span></div></td>' +
        '<td><span class="cell-id">' + esc(u.id) + '</span></td><td>' + esc(u.email) + '</td>' +
        '<td>' + esc(timeAgo(u.lastSeen)) + '</td>' +
        '<td>' + (u.isModerator ? '<span class="badge badge-purple">审核员</span>' : '<span class="muted">普通用户</span>') + '</td></tr>';
    }).join('');
    if (!body) body = emptyRow(5, '当前无在线用户', '没有活跃的 WebSocket 会话。', 'online');
    var html = pageHead('在线用户', '当前 WebSocket 在线会话对应的账号快照。',
      '<span class="badge badge-green">' + users.length + ' 在线</span>' +
      '<button class="btn" type="button" id="online-refresh">' + icon('refresh') + '刷新</button>') +
      '<section class="card"><div class="card-body flush">' + table(['用户', 'ID', '邮箱', '最后活跃', ['状态', 'th-status']], body) + '</div></section>';
    if (!setContent(seq, html)) return;
    el('online-refresh').onclick = render;
  }

  /* ─── 运营开关 ───────────────────────────────────────────────────── */
  var SETTING_GROUPS = [
    { title: '接入与注册', keys: [
      ['maintenance_mode', '维护模式', 'bool'], ['maintenance_message', '维护提示文案', 'textarea'],
      ['allow_registration', '允许注册', 'bool'], ['invite_only_hint', '关闭注册时的提示', 'textarea'],
      ['global_banner', '全局横幅', 'textarea'], ['public_announcement', '公开公告', 'textarea'],
      ['min_app_version', '最低客户端版本号', 'text'], ['ip_blocklist', 'IP 黑名单（逗号或换行）', 'textarea']
    ]},
    { title: '群与机器人', keys: [
      ['max_group_size', '群人数上限', 'text'], ['allow_bots', '开放机器人平台', 'bool'],
      ['max_bots_per_user', '每用户机器人上限', 'text'], ['group_play_enabled', '群玩法', 'bool'],
      ['group_invites_enabled', '群邀请', 'bool']
    ]},
    { title: '消息与媒体', keys: [
      ['sealed_sender_enabled', '密封发送者证书', 'bool'], ['force_e2ee_banner', '强制端到端横幅文案', 'textarea'],
      ['max_message_per_min', '每用户每分钟消息上限', 'text'], ['media_upload_enabled', '允许媒体上传', 'bool'],
      ['image_send_enabled', '发图', 'bool'], ['video_send_enabled', '发视频', 'bool'],
      ['gif_send_enabled', '发 GIF', 'bool'], ['voice_messages_enabled', '语音消息', 'bool'],
      ['file_share_enabled', '文件分享', 'bool'], ['link_preview_enabled', '链接预览', 'bool'],
      ['reactions_enabled', '消息反应', 'bool'], ['stickers_enabled', '贴纸', 'bool'],
      ['silent_send_enabled', '静默发送', 'bool'], ['scheduled_messages_enabled', '定时消息', 'bool'],
      ['view_once_enabled', '阅后即焚媒体', 'bool'], ['live_location_enabled', '实时位置', 'bool'],
      ['static_location_enabled', '静态位置', 'bool'], ['spoiler_media_enabled', '剧透媒体', 'bool'],
      ['auto_download_enabled', '自动下载', 'bool'], ['markdown_enabled', 'Markdown 渲染', 'bool'],
      ['polls_enabled', '投票', 'bool'], ['mentions_enabled', '@ 提及', 'bool'],
      ['nudge_enabled', '拍一拍', 'bool'], ['message_edit_enabled', '编辑消息', 'bool'],
      ['message_pin_enabled', '置顶消息', 'bool'], ['message_revoke_enabled', '撤回 / 删除消息', 'bool'],
      ['message_forwarding_enabled', '转发消息', 'bool'], ['message_starring_enabled', '收藏消息', 'bool'],
      ['disappearing_messages_enabled', '限时消息', 'bool'], ['contact_card_enabled', '名片', 'bool']
    ]},
    { title: '客户端功能', keys: [
      ['calls_enabled', '音视频通话总开关', 'bool'], ['voice_call_enabled', '语音通话', 'bool'],
      ['video_call_enabled', '视频通话', 'bool'], ['typing_indicators_enabled', '正在输入', 'bool'],
      ['read_receipts_enabled', '已读回执', 'bool'], ['presence_enabled', '在线状态', 'bool'],
      ['chat_export_enabled', '导出聊天', 'bool'], ['global_search_enabled', '全局搜索', 'bool'],
      ['friend_requests_enabled', '好友请求', 'bool'], ['chat_folders_enabled', '会话文件夹', 'bool'],
      ['posts_enabled', '动态 / 朋友圈', 'bool'], ['block_report_enabled', '拉黑与举报', 'bool'],
      ['chat_archive_enabled', '归档会话', 'bool'], ['nearby_enabled', '附近的人', 'bool'],
      ['chat_pin_enabled', '置顶会话', 'bool'], ['marked_unread_enabled', '标为未读', 'bool'],
      ['chat_mute_enabled', '会话免打扰', 'bool'], ['chat_lock_enabled', '会话锁', 'bool'],
      ['app_lock_enabled', '应用锁', 'bool'], ['chat_drafts_enabled', '会话草稿', 'bool'],
      ['safety_code_enabled', '安全码', 'bool'], ['qr_code_enabled', '二维码', 'bool'],
      ['chat_wallpaper_enabled', '聊天壁纸', 'bool'], ['chat_font_scale_enabled', '聊天字号', 'bool'],
      ['unread_priority_enabled', '未读优先', 'bool'], ['pqxdh_preview', 'PQXDH 预览开关', 'bool']
    ]},
    { title: 'AI', keys: [
      ['ai_enabled', '客户端 AI 入口（不是云端聊天推理）', 'bool'],
      ['ai_content_moderation_enabled', 'AI 审帖（动态 / 评论明文）', 'bool'],
      ['ai_retry_enabled', '审帖上游重试', 'bool'],
      ['ai_daily_token_budget_per_user', '审帖每日 token 预算', 'number']
    ]},
    { title: '密聊与安全', keys: [
      ['secret_chat_enabled', '密聊（关：不能新建密聊会话）', 'bool'], ['capture_alert_enabled', '对端截屏提醒', 'bool'],
      ['screen_secure_runtime_enabled', '运行时防截屏', 'bool'], ['screenshot_detect_enabled', '截屏检测', 'bool'],
      ['recents_exclusion_enabled', '从最近任务排除', 'bool'], ['blind_watermark_enabled', '盲水印', 'bool'],
      ['secret_copy_block_enabled', '密聊禁止复制', 'bool'], ['secret_media_export_block_enabled', '密聊禁止导出媒体', 'bool'],
      ['secret_forward_block_enabled', '密聊禁止转发', 'bool'], ['secret_chat_export_block_enabled', '密聊禁止导出历史', 'bool'],
      ['secret_auto_disappear_enabled', '密聊 24 小时自动消失', 'bool'], ['secret_link_preview_block_enabled', '密聊禁止链接预览', 'bool'],
      ['secret_external_link_block_enabled', '密聊禁止打开外链', 'bool'], ['secret_notif_preview_block_enabled', '密聊通知不展示预览', 'bool'],
      ['secret_list_preview_block_enabled', '密聊列表不展示预览', 'bool'], ['secret_reaction_block_enabled', '密聊禁止反应', 'bool'],
      ['secret_star_block_enabled', '密聊禁止收藏', 'bool'], ['secret_typing_block_enabled', '密聊隐藏正在输入', 'bool'],
      ['secret_read_receipt_block_enabled', '密聊隐藏已读', 'bool'], ['secret_presence_block_enabled', '密聊隐藏在线', 'bool'],
      ['secret_last_seen_block_enabled', '密聊隐藏最后上线', 'bool']
    ]},
    { title: '通知与体验', keys: [
      ['push_notifications_enabled', '推送总开关', 'bool'], ['notification_sound_enabled', '通知声音', 'bool'],
      ['notification_preview_enabled', '通知预览', 'bool'], ['ringtone_enabled', '铃声设置', 'bool'],
      ['task_reminders_enabled', '任务提醒', 'bool'], ['dnd_enabled', '免打扰时段', 'bool'],
      ['in_app_sounds_enabled', '应用内音效', 'bool'], ['haptics_enabled', '触感反馈', 'bool'],
      ['chat_animations_enabled', '聊天动画', 'bool'], ['nav_transitions_enabled', '导航转场', 'bool']
    ]},
    { title: '密聊防泄漏（B2 · Surface #71–#78）', keys: [
      ['secret_screenshot_burn_enabled', '密聊截屏后烧毁', 'bool', true],
      ['secret_auto_destroy_enabled', '密聊会话到期自动销毁', 'bool', true],
      ['secret_forward_whitelist_enabled', '密聊转发白名单', 'bool', true],
      ['secret_sim_change_protection_enabled', '密聊 SIM 更换防护', 'bool', true],
      ['secret_2fa_gate_enabled', '密聊二次验证门槛', 'bool', false],
      ['secret_new_device_risk_enabled', '密聊新设备风险提示', 'bool', true],
      ['secret_device_verify_enabled', '密聊设备核验', 'bool', true],
      ['secret_session_notice_enabled', '密聊双向会话通知', 'bool', true]
    ]}
  ];

  function settingsRow(key, label, type, defVal, val) {
    var raw = val != null ? val : (defVal != null ? String(defVal) : '');
    if (type === 'bool') {
      var on = String(raw).toLowerCase() === 'true' || raw === true || raw === 1;
      return '<label class="setting-row"><span class="setting-copy"><span class="setting-name">' + esc(label) + '</span>' +
        '<span class="setting-key">' + esc(key) + '</span></span>' +
        '<span class="switch"><input type="checkbox" data-setting="' + esc(key) + '"' + (on ? ' checked' : '') + '/><i></i></span></label>';
    }
    if (type === 'textarea') {
      return '<label class="setting-row wide"><span class="setting-copy"><span class="setting-name">' + esc(label) + '</span>' +
        '<span class="setting-key">' + esc(key) + '</span></span>' +
        '<textarea data-setting="' + esc(key) + '" rows="2">' + esc(raw) + '</textarea></label>';
    }
    return '<label class="setting-row wide"><span class="setting-copy"><span class="setting-name">' + esc(label) + '</span>' +
      '<span class="setting-key">' + esc(key) + '</span></span>' +
      '<input type="' + (type === 'number' ? 'number' : 'text') + '" data-setting="' + esc(key) + '" value="' + esc(raw) + '"/></label>';
  }

  function opsCard(key, title, hint, on) {
    return '<div class="ops-card ' + (on ? 'on' : 'off') + '"><div class="ops-card-copy">' +
      '<div class="ops-card-title">' + esc(title) + '</div><div class="ops-card-hint">' + esc(hint) + '</div>' +
      '<div class="ops-card-state">当前：' + (on ? '开' : '关') + '</div></div>' +
      '<button class="btn ' + (on ? 'btn-danger' : 'btn-primary') + ' btn-sm" type="button" data-ops-toggle="' + esc(key) + '" data-ops-on="' + (on ? '1' : '0') + '">' +
      (on ? '关闭' : '开启') + '</button></div>';
  }

  async function putSettings(updates, okMsg) {
    await api('/api/admin/settings', { method: 'PUT', body: JSON.stringify({ settings: updates }) });
    toast(okMsg || '已保存');
    render();
  }

  async function loadSettings(seq) {
    var data = await api('/api/admin/settings');
    var s = data.settings || {};
    var def = data.defaults || {};
    function valOf(k) { return s[k] != null ? s[k] : def[k]; }
    function isOn(k) {
      var v = valOf(k);
      return String(v).toLowerCase() === 'true' || v === '1' || v === true;
    }

    var opsKeys = [
      ['maintenance_mode', '维护模式', '开：客户端拒绝登录 / 注册，只显示维护文案'],
      ['allow_registration', '开放注册', '关：只允许已有账号登录'],
      ['media_upload_enabled', '媒体上传', '关：不能发图 / 视频 / 文件'],
      ['calls_enabled', '音视频通话', '关：不能发起通话'],
      ['posts_enabled', '动态 / 朋友圈', '关：发现页发帖入口关闭'],
      ['ai_enabled', '客户端 AI 入口', '关：用户无法打开助手 / 翻译 / 摘要'],
      ['ai_content_moderation_enabled', 'AI 审帖（动态 / 评论）', '开：公开内容再过一遍模型，聊天密文不送'],
      ['secret_chat_enabled', '密聊', '关：不能新建密聊会话'],
      ['allow_bots', '机器人平台', '关：不能创建 / 调用机器人']
    ];

    var html = pageHead('运营开关', '常用开关一键切换；高级运行时 key 收纳在折叠区。',
      '<span class="badge badge-blue">env allowRegistration: ' + esc(String(data.envAllowRegistration)) + '</span>') + systemTabs() +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">常用开关</h2>' +
      '<p class="card-sub">点卡片上的按钮立刻改一项，约 5 秒生效。</p></div></div>' +
      '<div class="card-body"><div class="ops-grid">' + opsKeys.map(function (k) { return opsCard(k[0], k[1], k[2], isOn(k[0])); }).join('') + '</div>' +
      '<div class="ops-copy">' +
      '<label class="field"><span class="label">维护提示</span><textarea data-ops-text="maintenance_message" rows="2">' + esc(valOf('maintenance_message') || '') + '</textarea></label>' +
      '<label class="field"><span class="label">全局横幅（登录后会话列表顶栏）</span><textarea data-ops-text="global_banner" rows="2">' + esc(valOf('global_banner') || '') + '</textarea></label>' +
      '<div><button class="btn btn-primary btn-sm" id="ops-copy-save" type="button">' + icon('check') + '保存文案</button></div>' +
      '</div></div></section>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">高级运行时设置</h2>' +
      '<p class="card-sub">覆盖环境默认值。勾选 = 开。搜不到表示当前页没有这项。</p></div>' +
      '<div class="card-tools"><button class="btn btn-primary btn-sm" id="settings-save" type="button">' + icon('check') + '保存全部</button></div></div>' +
      '<div class="card-body">' +
      '<label class="search-field" style="max-width:none;margin-bottom:12px">' + icon('search') +
      '<input class="search-input" id="settings-filter" placeholder="搜索开关名称或 key…"/></label>' +
      '<details class="settings-advanced"><summary>全部运行时 key（开发 / 排障用，日常不要动）</summary>' +
      '<div class="settings-body">' +
      SETTING_GROUPS.map(function (group, gi) {
        return '<details class="settings-group"' + (gi === 0 ? ' open' : '') + '><summary>' + esc(group.title) + '</summary>' +
          '<div class="settings-group-body">' + group.keys.map(function (k) {
            var key = k[0], label = k[1], type = k[2], fallback = k[3];
            var raw = valOf(key);
            if (raw == null && fallback != null) raw = String(fallback);
            return settingsRow(key, label, type, fallback, raw);
          }).join('') + '</div></details>';
      }).join('') + '</div></details>' +
      '</div></section>';

    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    document.querySelectorAll('[data-ops-toggle]').forEach(function (b) {
      b.onclick = async function () {
        var key = b.getAttribute('data-ops-toggle');
        var next = b.getAttribute('data-ops-on') === '1' ? 'false' : 'true';
        var patch = {};
        patch[key] = next;
        try { await putSettings(patch, (next === 'true' ? '已开启 ' : '已关闭 ') + key); }
        catch (e) { toast('切换失败：' + errText(e), 'error'); }
      };
    });
    var copyBtn = el('ops-copy-save');
    if (copyBtn) copyBtn.onclick = async function () {
      var updates = {};
      document.querySelectorAll('[data-ops-text]').forEach(function (n) { updates[n.getAttribute('data-ops-text')] = n.value; });
      try { await putSettings(updates, '文案已保存'); }
      catch (e) { toast('保存失败：' + errText(e), 'error'); }
    };
    var saveAll = el('settings-save');
    if (saveAll) saveAll.onclick = async function () {
      var updates = {};
      document.querySelectorAll('[data-setting]').forEach(function (node) {
        var key = node.getAttribute('data-setting');
        updates[key] = node.type === 'checkbox' ? (node.checked ? 'true' : 'false') : node.value;
      });
      try { await putSettings(updates, '高级设置已保存'); }
      catch (e) { toast('保存失败：' + errText(e), 'error'); }
    };
    var filter = el('settings-filter');
    if (filter) filter.oninput = function () {
      var q = String(filter.value || '').trim().toLowerCase();
      var advanced = document.querySelector('#content .settings-advanced');
      if (q && advanced) advanced.open = true;
      document.querySelectorAll('#content .settings-group').forEach(function (g) {
        var hit = 0;
        g.querySelectorAll('.setting-row').forEach(function (row) {
          var text = (row.textContent || '').toLowerCase();
          var show = !q || text.indexOf(q) >= 0;
          row.style.display = show ? '' : 'none';
          if (show) hit++;
        });
        g.style.display = hit ? '' : 'none';
        if (q && hit) g.open = true;
      });
    };
  }

  /* ─── 内容 / 诊断 / 系统 分发 ────────────────────────────────────── */
  function loadContent(seq) {
    if (activeSub === 'comments') return loadComments(seq);
    if (activeSub === 'chats') return loadChats(seq);
    if (activeSub === 'messages') return loadMessages(seq);
    return loadPosts(seq);
  }

  function loadDiagnostics(seq) {
    if (activeSub === 'push-tokens') return loadPushTokens(seq);
    if (activeSub === 'storage') return loadStorage(seq);
    if (activeSub === 'watermark') return loadWatermark(seq);
    return loadAiUsage(seq);
  }

  function systemTabs() {
    var defs = [
      { id: 'settings', label: '运营开关' },
      { id: 'bots', label: '机器人' },
      { id: 'channels', label: '密钥与通道' },
      { id: 'device', label: '设备一致性' },
      { id: 'exports', label: '数据导出' }
    ];
    return '<div class="subtabs">' + defs.map(function (d) {
      return '<button type="button" class="subtab' + (activeSub === d.id ? ' active' : '') + '" data-goto-page="system" data-goto-sub="' + d.id + '">' + d.label + '</button>';
    }).join('') + '</div>';
  }

  function diagnosticsTabs() {
    var defs = [
      { id: 'ai-usage', label: 'AI 审计' },
      { id: 'push-tokens', label: '推送令牌' },
      { id: 'storage', label: '存储' },
      { id: 'watermark', label: '水印取证' }
    ];
    return '<div class="subtabs">' + defs.map(function (d) {
      return '<button type="button" class="subtab' + (activeSub === d.id ? ' active' : '') + '" data-goto-page="diagnostics" data-goto-sub="' + d.id + '">' + d.label + '</button>';
    }).join('') + '</div>';
  }

  function loadSystem(seq) {
    if (activeSub === 'bots') return loadBots(seq);
    if (activeSub === 'channels') return loadChannels(seq);
    if (activeSub === 'exports') return loadExports(seq);
    if (activeSub === 'device') return loadOpsPage('device-consistency', seq);
    return loadSettings(seq);
  }

  async function loadOpsPage(name, seq) {
    if (!window.AdminOps || !window.AdminOps.pages || !window.AdminOps.pages[name]) {
      throw new Error('运维模块尚未加载，请刷新页面后重试');
    }
    var result = await window.AdminOps.pages[name]({ seq: seq, refresh: render, navigate: navigate, stale: stale });
    if (!result || stale(seq)) return;
    var html = result.html;
    if (name === 'device-consistency') html = systemTabs() + html;
    el('content').innerHTML = html;
    bindSubtabs(el('content'));
    if (result.bind) result.bind(el('content'));
  }

  /* ─── 存储用量 ───────────────────────────────────────────────────── */
  async function loadStorage(seq) {
    var s = await api('/api/admin/storage');
    var maxBytes = Math.max.apply(null, (s.byCategory || []).map(function (c) { return c.totalBytes; }).concat([1]));
    var colors = { image: '#4f63f6', video: '#12a56a', file: '#d97706', voice: '#e0484f', other: '#7c4dff', orphan: '#8b93a3' };
    var catRows = (s.byCategory || []).map(function (c) {
      var pct = Math.round(c.totalBytes / maxBytes * 100);
      var col = colors[c.category] || '#8b93a3';
      return '<tr><td><span class="badge" style="background:' + col + '20;color:' + col + '">' + esc(c.category) + '</span></td>' +
        '<td class="num" style="text-align:right">' + fmtNumber(c.fileCount) + '</td>' +
        '<td class="num" style="text-align:right;font-weight:650">' + esc(fmtBytes(c.totalBytes)) + '</td>' +
        '<td style="width:34%"><div class="mem-bar" style="margin:0"><div class="mem-bar-fill" style="width:' + pct + '%;background:' + col + '"></div></div></td></tr>';
    }).join('');
    if (!catRows) catRows = emptyRow(4, '暂无附件', '还没有上传任何附件。', 'storage');
    var html = pageHead('存储用量', '附件总占用、配额与分类明细。', '') + diagnosticsTabs() +
      '<div class="kpi-grid">' +
      kpi('总存储', fmtBytes(s.totalBytes), '<strong>' + fmtNumber(s.totalFiles) + '</strong> 个文件', 'storage', 'blue', 'TOTAL') +
      kpi('用户配额', fmtBytes(s.quotaPerUserBytes), '每用户上限', 'users', '', 'QUOTA') +
      kpi('接近配额', s.usersNearQuota, '使用 ≥ 80% 配额', 'alert', s.usersNearQuota > 0 ? 'orange' : 'green', 'NEAR') +
      '</div>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">分类明细</h2></div></div>' +
      '<div class="card-body flush">' + table(['类别', '文件数', '占用', '占比'], catRows) + '</div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
  }

  /* ─── 推送令牌 ───────────────────────────────────────────────────── */
  async function loadPushTokens(seq) {
    var q = searches['push-tokens'] || '';
    var offset = pageOf('push-tokens') * PAGE_SIZE;
    var url = '/api/admin/push-tokens?limit=' + PAGE_SIZE + '&offset=' + offset;
    if (q) url += '&q=' + encodeURIComponent(q);
    var rows = asList(await api(url));
    var body = rows.map(function (r) {
      var platform = r.platform === 'ANDROID' ? '<span class="badge badge-green">Android</span>'
        : r.platform === 'IOS' ? '<span class="badge badge-blue">iOS</span>'
          : '<span class="badge">' + esc(r.platform) + '</span>';
      var tz = r.timezoneOffsetMinutes !== 0 ? 'UTC' + (r.timezoneOffsetMinutes > 0 ? '+' : '') + (r.timezoneOffsetMinutes / 60) : 'UTC';
      return '<tr><td><span class="cell-id">' + esc(r.userId) + '</span></td>' +
        '<td><span class="cell-id">' + esc(r.deviceId) + '</span></td><td>' + platform + '</td>' +
        '<td class="mono">' + esc(tz) + '</td><td>' + esc(date(r.updatedAt)) + '</td></tr>';
    }).join('');
    if (!body) body = emptyRow(5, '暂无推送令牌', '还没有设备登记推送。', 'push');
    var html = pageHead('推送令牌', '设备推送登记快照，可按用户 ID 检索。', '') + diagnosticsTabs() +
      '<section class="card"><div class="card-head">' + searchBar('push-tokens', '按用户 ID 搜索…') + '</div>' +
      '<div class="card-body flush">' + table(['用户 ID', '设备 ID', '平台', '时区偏移', '更新时间'], body) + '</div>' +
      '<div class="card-body">' + pager('push-tokens', rows.length) + '</div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    bindSearch('push-tokens', render);
    bindPager('push-tokens', rows.length, render);
  }

  /* ─── 水印取证 ───────────────────────────────────────────────────── */
  function fileToBase64(file) {
    return new Promise(function (resolve, reject) {
      var reader = new FileReader();
      reader.onload = function () {
        var s = String(reader.result || '');
        resolve(s.indexOf('base64,') >= 0 ? s.split('base64,')[1] : s);
      };
      reader.onerror = reject;
      reader.readAsDataURL(file);
    });
  }

  async function loadWatermark(seq) {
    var html = pageHead('水印取证', '从疑似密聊截图提取 DCT-QIM 盲水印。',
      '<button class="btn" type="button" id="wm-selftest">' + icon('activity') + '算法自检</button>') +
      diagnosticsTabs() +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">上传截图</h2>' +
      '<p class="card-sub">服务端与客户端使用同一套 DCT-QIM 算法（48-bit 用户 / 会话 / 设备哈希）。屏幕水印还会带用户 id 与时间戳。</p></div></div>' +
      '<div class="card-body"><div class="toolbar" style="margin-bottom:12px">' +
      '<input type="file" id="wm-file" accept="image/*"/>' +
      '<button class="btn btn-primary" type="button" id="wm-extract">' + icon('watermark') + '提取水印</button>' +
      '</div><div id="wm-preview" class="muted" style="font-size:.78rem">暂无图片</div>' +
      '<pre id="wm-result" class="code-block" style="margin-top:12px;white-space:pre-wrap">等待操作…</pre></div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    var fileInput = el('wm-file');
    var result = el('wm-result');
    var preview = el('wm-preview');
    fileInput.onchange = function () {
      var f = fileInput.files && fileInput.files[0];
      preview.textContent = f ? (f.name + ' · ' + fmtBytes(f.size)) : '暂无图片';
    };
    el('wm-extract').onclick = async function () {
      var f = fileInput.files && fileInput.files[0];
      if (!f) { toast('请先选择图片', 'error'); return; }
      result.textContent = '提取中…';
      try {
        var b64 = await fileToBase64(f);
        var data = await api('/api/admin/watermark/extract', {
          method: 'POST', body: JSON.stringify({ imageBase64: b64 })
        });
        result.textContent = JSON.stringify(data, null, 2);
        toast(data.found ? '已找到水印' : '未检测到水印', data.found ? '' : 'error');
      } catch (e) {
        result.textContent = errText(e);
        toast('提取失败：' + errText(e), 'error');
      }
    };
    el('wm-selftest').onclick = async function () {
      result.textContent = '自检中…';
      try {
        var data = await api('/api/admin/watermark/self-test');
        result.textContent = JSON.stringify({
          found: data.found, payloadHex: data.payloadHex, message: data.message,
          sampleLen: (data.samplePngBase64 || '').length
        }, null, 2);
        toast(data.found ? '自检通过' : '自检失败', data.found ? '' : 'error');
      } catch (e) {
        result.textContent = errText(e);
        toast('自检失败：' + errText(e), 'error');
      }
    };
  }

  /* ─── 机器人 ─────────────────────────────────────────────────────── */
  async function loadBots(seq) {
    var rows = asList(await api('/api/admin/bots?limit=100'));
    var list = Array.isArray(rows) ? rows : [];
    var body = list.map(function (b) {
      return '<tr><td><div class="user-cell"><span class="avatar-placeholder" style="background:var(--info-soft);color:var(--info)">' + icon('bot') + '</span>' +
        '<div style="min-width:0"><div class="cell-main">' + esc(b.name) + '</div><div class="cell-id">@' + esc(b.username) + '</div></div></div></td>' +
        '<td><span class="cell-id">' + esc(b.ownerUserId) + '</span></td>' +
        '<td><span class="cell-id">' + esc(b.tokenPrefix || '—') + '</span></td>' +
        '<td><span class="cell-clip" style="max-width:200px">' + esc(b.webhookUrl || '—') + '</span></td>' +
        '<td>' + (b.enabled ? '<span class="badge badge-green">启用</span>' : '<span class="badge">停用</span>') + '</td>' +
        '<td>' + esc(date(b.createdAt)) + '</td>' +
        '<td class="cell-actions"><div class="btn-row">' +
        '<button class="btn btn-ghost btn-sm" type="button" data-bot-enable="' + esc(b.id) + '" data-enabled="' + (b.enabled ? '0' : '1') + '">' +
        (b.enabled ? '停用' : '启用') + '</button>' +
        '<button class="btn btn-ghost btn-sm" type="button" data-bot-logs="' + esc(b.id) + '">' + icon('audit') + '日志</button>' +
        '</div></td></tr>';
    }).join('');
    if (!body) body = emptyRow(7, '还没有机器人', '开发者可在客户端开发者中心创建，或调用 POST /api/bots。', 'bot');
    var html = pageHead('机器人', '查看机器人、启停与最近指令日志。',
      '<button class="btn" type="button" id="bots-exports">' + icon('export') + '去导出中心</button>') + systemTabs() +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">全部机器人</h2>' +
      '<p class="card-sub">管理后台不另开创建接口。</p></div><div class="card-tools"><span class="badge badge-blue">' + list.length + ' BOTS</span></div></div>' +
      '<div class="card-body flush">' + table(['名称', '所有者', '令牌前缀', 'Webhook', ['状态', 'th-status'], '创建时间', ['操作', 'th-actions']], body) + '</div>' +
      '<div class="card-body"><h3 class="card-title" style="font-size:.82rem;margin-bottom:8px">最近指令日志</h3>' +
      '<pre id="bot-logs-view" class="code-block" style="max-height:280px">选择「日志」查看最近 80 条指令。</pre></div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    el('bots-exports').onclick = function () { navigate('system', 'exports'); };
    document.querySelectorAll('[data-bot-enable]').forEach(function (btn) {
      btn.onclick = async function () {
        var id = btn.getAttribute('data-bot-enable');
        var en = btn.getAttribute('data-enabled') === '1';
        try {
          await api('/api/admin/bots/' + encodeURIComponent(id) + '/enabled', {
            method: 'PUT', body: JSON.stringify({ enabled: en })
          });
          toast(en ? '已启用机器人' : '已停用机器人');
          render();
        } catch (e) { toast(errText(e), 'error'); }
      };
    });
    document.querySelectorAll('[data-bot-logs]').forEach(function (btn) {
      btn.onclick = async function () {
        var view = el('bot-logs-view');
        view.textContent = '加载日志…';
        try {
          var data = await api('/api/admin/bots/' + encodeURIComponent(btn.getAttribute('data-bot-logs')) + '/command-logs?limit=80');
          var lines = (data.logs || []).map(function (r) {
            return date(r.createdAt) + '  ' + (r.command || '') + '  chat=' + (r.chatId || '-') + ' user=' + (r.userId || '-');
          });
          view.textContent = lines.length ? lines.join('\n') : '（暂无指令日志）';
        } catch (e) {
          view.textContent = errText(e);
        }
      };
    });
  }

  /* ─── 密钥与通道 ─────────────────────────────────────────────────── */
  async function loadChannels(seq) {
    var health = await api('/api/admin/channel-health');
    function lamp(on) {
      return '<span class="health-dot ' + (on ? 'on' : 'off') + '"></span><span>' + (on ? '已配置' : '未配置') + '</span>';
    }
    var html = pageHead('密钥与通道', '只显示是否配置与掩码，绝不返回密钥明文。', '') + systemTabs() +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">通道状态</h2>' +
      '<p class="card-sub">探测失败只会显示未配置，不影响其余管理功能。</p></div></div>' +
      '<div class="card-body"><div class="health-grid">' +
      '<div class="health-card">' + lamp(!!health.openaiConfigured) + '<div class="health-copy"><div class="health-name">OpenAI</div><div class="health-sub">' + esc(health.openaiModel || '—') + '</div></div></div>' +
      '<div class="health-card">' + lamp(!!health.turnConfigured) + '<div class="health-copy"><div class="health-name">TURN</div><div class="health-sub">' + (health.turnUrlCount || 0) + ' 个 relay URL</div></div></div>' +
      '<div class="health-card">' + lamp(!!health.smtpConfigured) + '<div class="health-copy"><div class="health-name">SMTP</div><div class="health-sub">' + esc(health.smtpHostMasked || '—') + '</div></div></div>' +
      '<div class="health-card">' + lamp(!!health.jwtConfigured) + '<div class="health-copy"><div class="health-name">JWT</div><div class="health-sub">secret ≥ 32 字符</div></div></div>' +
      '</div></div></section>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
  }

  /* ─── 数据导出 ───────────────────────────────────────────────────── */
  var EXPORT_GROUPS = [
    { title: '用户与身份', items: [
      ['users-export?limit=5000', '用户 CSV'],
      ['identity-users-export?limit=5000', '身份密钥 CSV'],
      ['totp-users-export?limit=5000', 'TOTP 用户 CSV'],
      ['privacy-flags-export?limit=5000', '隐私开关 CSV'],
      ['online-presence-export?limit=5000', '在线状态 CSV'],
      ['sessions-summary-export?limit=5000', '会话汇总 CSV'],
      ['push-tokens-export?limit=5000', '推送令牌 CSV']
    ]},
    { title: '社交与内容', items: [
      ['chats-export?limit=2000', '群聊 CSV'],
      ['chat-settings-export?limit=5000', '会话设置 CSV'],
      ['disappearing-chats-export?limit=5000', '阅后即焚 CSV'],
      ['muted-chats-export?limit=5000', '免打扰 CSV'],
      ['pinned-messages-export?limit=5000', '置顶消息 CSV'],
      ['polls-export?limit=2000', '投票 CSV'],
      ['poll-votes-export?limit=5000', '投票明细 CSV'],
      ['friends-export?limit=5000', '好友 CSV'],
      ['blocks-export?limit=5000', '拉黑 CSV'],
      ['group-invites-export?limit=5000', '群邀请 CSV']
    ]},
    { title: '审核与运营', items: [
      ['reports-export?limit=2000', '举报 CSV'],
      ['reports-meta-export?limit=5000', '举报元数据 CSV'],
      ['risk-events-export?limit=2000', '风控事件 CSV'],
      ['restricted-users-export?limit=5000', '受限用户 CSV'],
      ['moderation-audit-export?limit=2000', '审核审计 CSV'],
      ['message-stats-export', '消息统计 CSV'],
      ['bot-command-stats-export?limit=5000', 'Bot 指令 CSV'],
      ['bots-export?limit=2000', '机器人 CSV'],
      ['ai-usage-export?limit=2000', 'AI 用量 CSV'],
      ['ai-feature-flags-export', 'AI 功能开关 CSV'],
      ['online-export', '在线用户 CSV']
    ]},
    { title: '运行时', items: [
      ['runtime-export', '运行时 JSON']
    ]}
  ];

  async function loadExports(seq) {
    var html = pageHead('数据导出', '按域导出 CSV / JSON。导出含敏感元数据，仅主管理员可用。',
      '<span class="badge badge-orange">敏感数据</span>') +
      systemTabs() +
      '<div class="grid-2">' + EXPORT_GROUPS.map(function (g) {
        return '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">' + esc(g.title) + '</h2></div></div>' +
          '<div class="card-body"><div class="stack-sm">' + g.items.map(function (it) {
            return '<button class="btn" style="justify-content:space-between" type="button" data-export-url="/api/admin/' + esc(it[0]) + '" data-export-name="' + esc(it[1]) + '">' +
              '<span>' + esc(it[1]) + '</span>' + icon('download') + '</button>';
          }).join('') + '</div></div></section>';
      }).join('') + '</div>';
    if (!setContent(seq, html)) return;
    bindSubtabs(el('content'));
    document.querySelectorAll('[data-export-url]').forEach(function (b) {
      b.onclick = function () {
        var url = b.getAttribute('data-export-url');
        var name = b.getAttribute('data-export-name');
        var isJson = url.indexOf('runtime-export') >= 0;
        var filename = 'maodouchat-' + (name || 'export').replace(/\s+/g, '-').toLowerCase() + '-' + Date.now() + (isJson ? '.json' : '.csv');
        b.disabled = true;
        var done = function () { b.disabled = false; };
        if (isJson) {
          api(url).then(function (data) {
            var blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' });
            var a = document.createElement('a');
            a.href = URL.createObjectURL(blob);
            a.download = filename;
            document.body.appendChild(a); a.click(); a.remove();
            setTimeout(function () { URL.revokeObjectURL(a.href); }, 1200);
            toast('已导出运行时 JSON');
          }).catch(function (e) { toast('导出失败：' + errText(e), 'error'); }).then(done);
        } else {
          A.download(url, filename).then(function () { toast('已导出 ' + name); done(); })
            .catch(function (e) { toast('导出失败：' + errText(e), 'error'); done(); });
        }
      };
    });
  }

  /* ─── 操作审计 ───────────────────────────────────────────────────── */
  async function loadAudit(seq) {
    var offset = pageOf('audit') * PAGE_SIZE;
    var actionF = filters.audit || '';
    var q = searches.audit || '';
    var url = '/api/admin/audit-logs?limit=' + PAGE_SIZE + '&offset=' + offset;
    if (actionF) url += '&action=' + encodeURIComponent(actionF);
    if (q) url += '&q=' + encodeURIComponent(q);
    var rows = asList(await api(url));

    var chips = [{ value: '', label: '全部动作' }].concat(Object.keys(auditLabels).map(function (k) {
      return { value: k, label: auditLabels[k] };
    }));
    var body = rows.map(function (r) {
      return '<tr><td>' + esc(date(r.createdAt)) + '</td>' +
        '<td><span class="cell-id">' + esc(r.actorId || '—') + '</span></td>' +
        '<td><span class="cell-id">' + esc(r.targetUserId || '—') + '</span></td>' +
        '<td><span class="badge badge-purple">' + esc(auditLabel(r.action)) + '</span></td>' +
        '<td><span class="cell-clip mono" style="max-width:340px;white-space:normal">' + esc(r.detail || '—') + '</span></td></tr>';
    }).join('');
    if (!body) body = emptyRow(5, '暂无审计日志', '管理动作会写入这里。', 'audit');
    var html = pageHead('操作审计', '管理动作的不可变流水，可按动作与关键词筛选。',
      '<button class="btn" type="button" id="audit-export">' + icon('download') + '导出 CSV</button>') +
      '<section class="card"><div class="card-head">' + searchBar('audit', '搜索操作者、目标、动作或详情…') + '</div>' +
      '<div class="filter-row"><div class="chips" id="filter-audit">' + chips.map(function (c) {
        return '<button type="button" class="chip' + (String(c.value) === String(actionF) ? ' active' : '') + '" data-chip-value="' + esc(c.value) + '">' + esc(c.label) + '</button>';
      }).join('') + '</div></div>' +
      '<div class="card-body flush">' + table(['时间', '操作者', '目标用户', '动作', '详情'], body) + '</div>' +
      '<div class="card-body">' + pager('audit', rows.length) + '</div></section>';
    if (!setContent(seq, html)) return;
    bindSearch('audit', render);
    bindChips('filter-audit', render, 'audit');
    bindPager('audit', rows.length, render);
    el('audit-export').onclick = function () {
      A.download('/api/admin/audit-logs/export', 'maodouchat-admin-audit-' + Date.now() + '.csv')
        .then(function () { toast('审计日志已导出'); })
        .catch(function (e) { toast('导出失败：' + errText(e), 'error'); });
    };
  }

  /* ─── 在线广播 ───────────────────────────────────────────────────── */
  function adminBroadcast() {
    showPrompt('广播给在线用户', '只推当前 WebSocket 在线会话，会在客户端弹出对话框。离线用户收不到，也不是公告页那套可回看的系统公告。', '', '广播正文', async function (text) {
      if (!text || !String(text).trim()) { toast('消息不能为空', 'error'); return false; }
      try {
        var res = await api('/api/admin/broadcast', {
          method: 'POST', body: JSON.stringify({ text: String(text).trim(), title: '系统通知' })
        });
        toast('已推给 ' + (res.delivered || 0) + ' / ' + (res.onlineTargets || 0) + ' 个在线会话');
      } catch (e) {
        toast('广播失败：' + errText(e), 'error');
      }
    });
  }

  /* ─── 加载器注册 ─────────────────────────────────────────────────── */
  var LOADERS = {
    dashboard: loadDashboard,
    users: loadUsers,
    online: loadOnline,
    ranking: loadRanking,
    content: loadContent,
    moderation: loadReports,
    risk: loadRisk,
    announcements: function (seq) { return loadOpsPage('announcements', seq); },
    system: loadSystem,
    diagnostics: loadDiagnostics,
    audit: loadAudit,
    'user-tags': function (seq) { return loadOpsPage('user-tags', seq); },
    'ai-settings': loadAiSettings,
    'rate-limit': function (seq) { return loadOpsPage('rate-limit', seq); }
  };

  /* ─── 框架事件 ───────────────────────────────────────────────────── */
  function bindChrome() {
    el('menu-toggle').onclick = function () {
      el('sidebar').classList.toggle('open');
      el('sidebar-overlay').classList.toggle('hidden');
    };
    el('sidebar-close').onclick = A.closeSidebar;
    el('sidebar-overlay').onclick = A.closeSidebar;
    el('logout').onclick = function () {
      session.token = '';
      location.reload();
    };
    el('refresh-btn').onclick = function () {
      render();
      toast('已刷新');
    };
    window.addEventListener('hashchange', function () {
      if (el('app').classList.contains('hidden')) return;
      if (hashLock) return;
      var route = routeFromHash();
      if (route.page === activePage && normalizeSub(route.page, route.sub) === activeSub) return;
      navigate(route.page, route.sub, true);
    });
    window.addEventListener('resize', function () {
      clearTimeout(chartResizeTimer);
      chartResizeTimer = setTimeout(redrawCharts, 120);
    });
    try {
      new MutationObserver(function () { redrawCharts(); }).observe(document.documentElement, {
        attributes: true, attributeFilter: ['data-theme', 'data-accent', 'data-radius']
      });
    } catch (e) { /* MutationObserver 不可用时图表仍可正常绘制 */ }
  }

  function init() {
    buildNav();
    bindChrome();
    updateAccount();
    loadServerInfo();
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();

})();
