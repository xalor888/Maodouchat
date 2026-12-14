/* ═══════════════════════════════════════════════════════════════════════
   毛豆聊天管理后台 — 共享框架层（admin-core）

   会话态 / DOM 与格式化工具 / toast / API 客户端 / 会话时钟 /
   模态框（confirm · prompt · select · form）/ 抽屉 / 基础 UI 片段。

   对外只暴露 window.Admin。admin.js 与 admin-ops.js 都从这里取能力。
   ═══════════════════════════════════════════════════════════════════════ */
(function () {
  'use strict';

  var session = { token: '', expiresAt: 0, email: '', userId: '' };
  var sessionTimer = 0;

  function el(id) { return document.getElementById(id); }

  function esc(v) {
    return String(v == null ? '' : v).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }

  function pad(n) { return String(n).padStart(2, '0'); }

  function date(v) {
    if (!v) return '—';
    var d = new Date(Number(v));
    if (Number.isNaN(d.getTime())) return '—';
    return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate()) + ' ' + pad(d.getHours()) + ':' + pad(d.getMinutes());
  }

  function dateShort(v) {
    if (!v) return '—';
    var d = new Date(Number(v));
    if (Number.isNaN(d.getTime())) return '—';
    return pad(d.getMonth() + 1) + '/' + pad(d.getDate()) + ' ' + pad(d.getHours()) + ':' + pad(d.getMinutes());
  }

  function timeAgo(v) {
    if (!v) return '—';
    var diff = Date.now() - Number(v);
    if (!Number.isFinite(diff)) return '—';
    if (diff < 0) return '刚刚';
    if (diff < 60000) return Math.max(1, Math.floor(diff / 1000)) + ' 秒前';
    if (diff < 3600000) return Math.floor(diff / 60000) + ' 分钟前';
    if (diff < 86400000) return Math.floor(diff / 3600000) + ' 小时前';
    if (diff < 2592000000) return Math.floor(diff / 86400000) + ' 天前';
    return date(v);
  }

  function fmtBytes(v) {
    var n = Number(v) || 0;
    if (n < 1024) return n + ' B';
    if (n < 1048576) return (n / 1024).toFixed(1) + ' KB';
    if (n < 1073741824) return (n / 1048576).toFixed(1) + ' MB';
    if (n < 1099511627776) return (n / 1073741824).toFixed(2) + ' GB';
    return (n / 1099511627776).toFixed(2) + ' TB';
  }

  function fmtDuration(ms) {
    var n = Number(ms) || 0;
    if (!n) return '—';
    var s = Math.floor(n / 1000);
    var d = Math.floor(s / 86400);
    var h = Math.floor((s % 86400) / 3600);
    var m = Math.floor((s % 3600) / 60);
    if (d > 0) return d + ' 天 ' + h + ' 小时';
    if (h > 0) return h + ' 小时 ' + m + ' 分';
    return m + ' 分 ' + (s % 60) + ' 秒';
  }

  function fmtNumber(v) {
    var n = Number(v);
    if (!Number.isFinite(n)) return esc(v);
    return n.toLocaleString('zh-CN');
  }

  function asList(data) {
    if (Array.isArray(data)) return data;
    if (!data || typeof data !== 'object') return [];
    var keys = ['items', 'rows', 'users', 'reports', 'events', 'rules', 'posts', 'comments', 'chats', 'messages',
      'announcements', 'logs', 'tokens', 'bots', 'tags', 'refreshSessions', 'signalDevices', 'pushTokens'];
    for (var i = 0; i < keys.length; i++) {
      if (Array.isArray(data[keys[i]])) return data[keys[i]];
    }
    return [];
  }

  function icon(name, cls) {
    return '<svg class="icon' + (cls ? ' ' + cls : '') + '" aria-hidden="true"><use href="#i-' + esc(name) + '"/></svg>';
  }

  function toast(msg, type) {
    var t = el('toast');
    if (!t) return;
    t.className = 'toast' + (type ? ' toast-' + type : '');
    var iconWrap = t.querySelector('.toast-icon');
    if (iconWrap) iconWrap.innerHTML = icon(type === 'error' ? 'alert' : 'check');
    t.querySelector('.toast-text').textContent = msg;
    t.classList.remove('hidden');
    clearTimeout(toast._timer);
    toast._timer = setTimeout(function () { t.classList.add('hidden'); }, type === 'error' ? 4800 : 3000);
  }

  function requestError(r, data, text) {
    var body = data && typeof data === 'object' ? data : null;
    var msg = body && (body.error || body.message);
    var code = body && (body.code || body.errorCode);
    if (!msg) {
      msg = '请求失败 ' + r.status + (r.statusText ? ' ' + r.statusText : '');
      if (text && text.length < 160 && text.indexOf('<') < 0) msg += ' · ' + text.trim();
    }
    var err = new Error(msg);
    err.status = r.status;
    err.code = code || '';
    err.data = body;
    err.retryable = r.status >= 500 || r.status === 429;
    return err;
  }

  async function api(path, opt) {
    opt = opt || {};
    var headers = Object.assign({}, opt.headers || {});
    if (session.token) headers.Authorization = 'Bearer ' + session.token;
    if (opt.body && !headers['Content-Type']) headers['Content-Type'] = 'application/json';
    var r = await fetch(path, Object.assign({}, opt, { headers: headers }));
    var text = await r.text();
    var data = null;
    if (text) {
      try { data = JSON.parse(text); } catch (e) { data = null; }
    }
    if (!r.ok) throw requestError(r, data, text);
    return data;
  }

  async function download(path, filename) {
    var headers = {};
    if (session.token) headers.Authorization = 'Bearer ' + session.token;
    var r = await fetch(path, { headers: headers });
    if (!r.ok) {
      var text = await r.text();
      var data = null;
      if (text) { try { data = JSON.parse(text); } catch (e) { data = null; } }
      throw requestError(r, data, text);
    }
    var blob = await r.blob();
    var url = URL.createObjectURL(blob);
    var a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(function () { URL.revokeObjectURL(url); }, 1200);
  }

  function startSessionClock() {
    clearInterval(sessionTimer);
    var info = el('session-info');
    if (!info) return;
    function tick() {
      var left = Math.max(0, Math.ceil((session.expiresAt - Date.now()) / 1000));
      var m = Math.floor(left / 60);
      var s = left % 60;
      var label = info.querySelector('span') || info;
      label.textContent = m + ':' + pad(s);
      info.classList.toggle('danger', left <= 30);
      if (left === 0) {
        clearInterval(sessionTimer);
        session.token = '';
        toast('管理员会话已到期，请重新登录', 'error');
        setTimeout(function () { location.reload(); }, 1500);
      }
    }
    tick();
    sessionTimer = setInterval(tick, 1000);
  }

  /* ─── 模态框 ─────────────────────────────────────────────────────── */
  var modalCallback = null;

  function resetModalChrome() {
    var box = el('modal-box');
    box.classList.remove('wide');
    el('modal-input-wrap').classList.add('hidden');
    el('modal-select-wrap').classList.add('hidden');
    var formWrap = el('modal-form-wrap');
    formWrap.classList.add('hidden');
    formWrap.innerHTML = '';
    el('modal-input-hint').textContent = '';
  }

  var ICON = {
    warn: icon('alert'),
    danger: icon('close'),
    info: icon('info')
  };

  function setModalIcon(type) {
    var wrap = el('modal-icon-wrap');
    wrap.className = 'modal-icon ' + (type || 'info');
    wrap.innerHTML = ICON[type] || ICON.info;
  }

  function showConfirm(title, body, type, callback) {
    modalCallback = callback;
    el('modal-title').textContent = title;
    el('modal-body').textContent = body;
    resetModalChrome();
    setModalIcon(type || 'info');
    el('modal-confirm').textContent = type === 'danger' ? '确认执行' : '确认';
    el('modal-confirm').className = 'btn ' + (type === 'danger' ? 'btn-danger' : 'btn-primary');
    el('modal-overlay').classList.remove('hidden');
  }

  function showPrompt(title, body, defaultVal, placeholder, callback) {
    modalCallback = callback;
    el('modal-title').textContent = title;
    el('modal-body').textContent = body;
    resetModalChrome();
    el('modal-input-wrap').classList.remove('hidden');
    var input = el('modal-input');
    input.type = 'text';
    input.value = defaultVal || '';
    input.placeholder = placeholder || '';
    el('modal-confirm').textContent = '确认';
    el('modal-confirm').className = 'btn btn-primary';
    setModalIcon('info');
    el('modal-overlay').classList.remove('hidden');
    setTimeout(function () { input.focus(); input.select(); }, 80);
  }

  /** options: [{value, label}] */
  function showSelect(title, body, options, defaultValue, callback) {
    modalCallback = callback;
    el('modal-title').textContent = title;
    el('modal-body').textContent = body;
    resetModalChrome();
    el('modal-select-wrap').classList.remove('hidden');
    el('modal-select').innerHTML = (options || []).map(function (opt) {
      return '<option value="' + esc(opt.value) + '"' +
        (String(opt.value) === String(defaultValue) ? ' selected' : '') + '>' + esc(opt.label) + '</option>';
    }).join('');
    el('modal-confirm').textContent = '下一步';
    el('modal-confirm').className = 'btn btn-primary';
    setModalIcon('warn');
    el('modal-overlay').classList.remove('hidden');
  }

  /** fields: [{name,label,type,value,placeholder,options,hint}] */
  function showForm(title, body, fields, callback) {
    modalCallback = callback;
    el('modal-title').textContent = title;
    el('modal-body').textContent = body || '';
    resetModalChrome();
    el('modal-box').classList.add('wide');
    var wrap = el('modal-form-wrap');
    wrap.classList.remove('hidden');
    wrap.innerHTML = (fields || []).map(function (f) {
      var id = 'modal-field-' + esc(f.name);
      var html = '<div class="form-field"><label class="label" for="' + id + '">' + esc(f.label || f.name) + '</label>';
      if (f.type === 'select') {
        html += '<select class="modal-select" id="' + id + '" data-field="' + esc(f.name) + '">' +
          (f.options || []).map(function (opt) {
            return '<option value="' + esc(opt.value) + '"' + (String(opt.value) === String(f.value) ? ' selected' : '') + '>' + esc(opt.label) + '</option>';
          }).join('') + '</select>';
      } else if (f.type === 'textarea') {
        html += '<textarea id="' + id + '" data-field="' + esc(f.name) + '" placeholder="' + esc(f.placeholder || '') + '">' + esc(f.value || '') + '</textarea>';
      } else {
        html += '<input type="' + esc(f.type || 'text') + '" id="' + id + '" data-field="' + esc(f.name) +
          '" value="' + esc(f.value || '') + '" placeholder="' + esc(f.placeholder || '') + '"/>';
      }
      if (f.hint) html += '<div class="modal-input-hint">' + esc(f.hint) + '</div>';
      html += '</div>';
      return html;
    }).join('');
    el('modal-confirm').textContent = '确认';
    el('modal-confirm').className = 'btn btn-primary';
    setModalIcon('info');
    el('modal-overlay').classList.remove('hidden');
    setTimeout(function () {
      var first = wrap.querySelector('input, textarea, select');
      if (first) first.focus();
    }, 80);
  }

  function closeModal() {
    el('modal-overlay').classList.add('hidden');
    modalCallback = null;
  }

  /* ─── 模态框事件接线 ─────────────────────────────────────────────── */
  el('modal-cancel').onclick = closeModal;
  el('modal-overlay').onclick = function (e) { if (e.target === el('modal-overlay')) closeModal(); };
  el('modal-confirm').onclick = async function () {
    if (!modalCallback) { el('modal-overlay').classList.add('hidden'); return; }
    if (el('modal-confirm').disabled) return;
    el('modal-confirm').disabled = true;
    var cb = modalCallback;
    try {
      var result;
      var formWrap = el('modal-form-wrap');
      if (!formWrap.classList.contains('hidden')) {
        var values = {};
        formWrap.querySelectorAll('[data-field]').forEach(function (node) {
          values[node.getAttribute('data-field')] = node.value;
        });
        result = await cb(values);
      } else if (!el('modal-input-wrap').classList.contains('hidden')) {
        result = await cb(el('modal-input').value);
      } else if (!el('modal-select-wrap').classList.contains('hidden')) {
        result = await cb(el('modal-select').value);
      } else {
        result = await cb();
      }
      el('modal-confirm').disabled = false;
      if (result === false) return;
    } catch (e) {
      el('modal-confirm').disabled = false;
      var msg = e && e.message ? e.message : '操作失败';
      if (e && e.code && msg.indexOf(e.code) < 0) msg += '（' + e.code + '）';
      toast(msg, 'error');
      return;
    }
    if (modalCallback === cb) closeModal();
  };
  el('modal-input').onkeydown = function (e) {
    if (e.key === 'Enter') { e.preventDefault(); el('modal-confirm').click(); }
  };

  /* ─── 抽屉 ───────────────────────────────────────────────────────── */
  function closeDrawer() { el('drawer-overlay').classList.add('hidden'); }
  el('drawer-close').onclick = closeDrawer;
  el('drawer-overlay').onclick = function (e) { if (e.target === el('drawer-overlay')) closeDrawer(); };

  function closeSidebar() {
    el('sidebar').classList.remove('open');
    el('sidebar-overlay').classList.add('hidden');
  }

  document.addEventListener('keydown', function (e) {
    if (e.key !== 'Escape') return;
    if (!el('modal-overlay').classList.contains('hidden')) { closeModal(); return; }
    if (!el('drawer-overlay').classList.contains('hidden')) { closeDrawer(); return; }
    closeSidebar();
  });

  /* ─── 基础 UI 片段 ───────────────────────────────────────────────── */
  function badge(text, tone) {
    return '<span class="badge' + (tone ? ' badge-' + tone : '') + '">' + esc(text) + '</span>';
  }

  function emptyState(title, desc, iconName) {
    return '<div class="empty-state"><div class="empty-icon">' + icon(iconName || 'info') + '</div>' +
      (title ? '<strong>' + esc(title) + '</strong>' : '') +
      (desc ? '<p>' + esc(desc) + '</p>' : '') + '</div>';
  }

  function skeletonTable(rows) {
    var html = '<div class="skeleton-table" aria-hidden="true">';
    for (var i = 0; i < (rows || 6); i++) {
      html += '<div class="skeleton-row">' +
        '<div><div class="skeleton skeleton-line w60"></div><div class="skeleton skeleton-line w40" style="height:8px"></div></div>' +
        '<div class="skeleton skeleton-line"></div>' +
        '<div class="skeleton skeleton-line w80"></div>' +
        '<div class="skeleton skeleton-line w40"></div>' +
        '</div>';
    }
    return html + '</div>';
  }

  function skeletonKpis(count) {
    var html = '<div class="kpi-grid" aria-hidden="true">';
    for (var i = 0; i < (count || 4); i++) html += '<div class="skeleton skeleton-kpi"></div>';
    return html + '</div>';
  }

  function errorBanner(err) {
    var status = err && err.status ? 'HTTP ' + err.status : 'NETWORK';
    var code = err && err.code ? ' · ' + err.code : '';
    var msg = err && err.message ? err.message : String(err || '未知错误');
    return '<div class="error-banner" role="alert">' +
      '<span class="error-icon">' + icon('alert') + '</span>' +
      '<div class="error-copy"><strong>请求没有完成</strong><p>' + esc(msg) + '</p>' +
      '<div class="error-meta">' + esc(status) + esc(code) + '</div></div>' +
      '<div class="error-actions"><button class="btn btn-sm" type="button" data-retry="1">' + icon('refresh') + '重试</button></div>' +
      '</div>';
  }

  function bindRetry(root, retry) {
    var btn = root && root.querySelector ? root.querySelector('[data-retry]') : null;
    if (btn) btn.onclick = retry;
  }

  window.Admin = {
    session: session,
    el: el,
    esc: esc,
    date: date,
    dateShort: dateShort,
    timeAgo: timeAgo,
    fmtBytes: fmtBytes,
    fmtDuration: fmtDuration,
    fmtNumber: fmtNumber,
    asList: asList,
    icon: icon,
    toast: toast,
    api: api,
    download: download,
    startSessionClock: startSessionClock,
    showConfirm: showConfirm,
    showPrompt: showPrompt,
    showSelect: showSelect,
    showForm: showForm,
    closeModal: closeModal,
    closeDrawer: closeDrawer,
    closeSidebar: closeSidebar,
    ui: {
      icon: icon,
      badge: badge,
      empty: emptyState,
      skeletonTable: skeletonTable,
      skeletonKpis: skeletonKpis,
      errorBanner: errorBanner,
      bindRetry: bindRetry
    }
  };
})();
