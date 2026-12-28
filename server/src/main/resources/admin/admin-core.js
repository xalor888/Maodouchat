/*
   毛豆聊天管理后台：共享框架层（admin-core）

   会话态、DOM 与格式化工具、toast、API 客户端、会话时钟、
   模态框（confirm、prompt、select、form）、抽屉与基础 UI 片段。

   对外只暴露 window.Admin；admin.js 和 admin-ops.js 都从这里取能力。
*/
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
    var keys = ['items', 'rows', 'users', 'reports', 'events', 'rules', 'posts', 'comments', 'chats', 'channels', 'messages',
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
    t.setAttribute('role', type === 'error' ? 'alert' : 'status');
    t.setAttribute('aria-live', type === 'error' ? 'assertive' : 'polite');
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
      if (text && text.length < 160 && text.indexOf('<') < 0) msg += ' ' + text.trim();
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

  /* 模态框 */
  var modalCallback = null;
  var modalReturnFocus = null;
  var drawerReturnFocus = null;

  function captureFocus() {
    var active = document.activeElement;
    return active && typeof active.focus === 'function' ? active : null;
  }

  function restoreFocus(node) {
    if (!node || !node.isConnected || typeof node.focus !== 'function') return;
    try { node.focus(); } catch (e) { /* 元素不可聚焦时忽略 */ }
  }

  function setModalError(msg) {
    var errEl = el('modal-error');
    if (!errEl) return;
    if (!msg) {
      errEl.textContent = '';
      errEl.classList.add('hidden');
      return;
    }
    errEl.textContent = msg;
    errEl.classList.remove('hidden');
  }

  function formatModalError(e) {
    var msg = e && e.message ? e.message : '操作失败';
    if (e && e.code && msg.indexOf(e.code) < 0) msg += '（' + e.code + '）';
    return msg;
  }

  function focusablesIn(root) {
    if (!root || !root.querySelectorAll) return [];
    var selector = 'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';
    var list = [];
    root.querySelectorAll(selector).forEach(function (node) {
      if (node.closest && node.closest('.hidden')) return;
      list.push(node);
    });
    return list;
  }

  function trapFocus(e, container) {
    if (e.key !== 'Tab' || !container) return;
    var items = focusablesIn(container);
    if (!items.length) return;
    var first = items[0];
    var last = items[items.length - 1];
    var active = document.activeElement;
    if (e.shiftKey) {
      if (active === first || !container.contains(active)) {
        e.preventDefault();
        last.focus();
      }
    } else if (active === last || !container.contains(active)) {
      e.preventDefault();
      first.focus();
    }
  }

  function focusWhenModalOpen(getTarget) {
    setTimeout(function () {
      if (el('modal-overlay').classList.contains('hidden')) return;
      var target = getTarget();
      if (target && typeof target.focus === 'function') {
        target.focus();
        if (target.id === 'modal-input' && typeof target.select === 'function') target.select();
      }
    }, 80);
  }

  function resetModalChrome() {
    var box = el('modal-box');
    box.classList.remove('wide');
    el('modal-input-wrap').classList.add('hidden');
    el('modal-select-wrap').classList.add('hidden');
    var formWrap = el('modal-form-wrap');
    formWrap.classList.add('hidden');
    formWrap.innerHTML = '';
    el('modal-input-hint').textContent = '';
    setModalError('');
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
    if (el('modal-overlay').classList.contains('hidden')) modalReturnFocus = captureFocus();
    modalCallback = callback;
    el('modal-title').textContent = title;
    el('modal-body').textContent = body;
    resetModalChrome();
    setModalIcon(type || 'info');
    el('modal-confirm').textContent = type === 'danger' ? '确认执行' : '确认';
    el('modal-confirm').className = 'btn ' + (type === 'danger' ? 'btn-danger' : 'btn-primary');
    el('modal-overlay').classList.remove('hidden');
    focusWhenModalOpen(function () {
      return type === 'danger' ? el('modal-cancel') : el('modal-confirm');
    });
  }

  function showPrompt(title, body, defaultVal, placeholder, callback) {
    if (el('modal-overlay').classList.contains('hidden')) modalReturnFocus = captureFocus();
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
    focusWhenModalOpen(function () { return input; });
  }

  /** options: [{value, label}] */
  function showSelect(title, body, options, defaultValue, callback) {
    if (el('modal-overlay').classList.contains('hidden')) modalReturnFocus = captureFocus();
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
    focusWhenModalOpen(function () { return el('modal-select'); });
  }

  /** fields: [{name,label,type,value,placeholder,options,hint,maxLength,required}] */
  function showForm(title, body, fields, callback) {
    if (el('modal-overlay').classList.contains('hidden')) modalReturnFocus = captureFocus();
    modalCallback = callback;
    el('modal-title').textContent = title;
    el('modal-body').textContent = body || '';
    resetModalChrome();
    el('modal-box').classList.add('wide');
    var wrap = el('modal-form-wrap');
    wrap.classList.remove('hidden');
    wrap.innerHTML = (fields || []).map(function (f) {
      var id = 'modal-field-' + esc(f.name);
      var maxLenAttr = f.maxLength != null ? ' maxlength="' + Number(f.maxLength) + '"' : '';
      var reqAttr = f.required ? ' aria-required="true"' : '';
      var html = '<div class="form-field"><label class="label" for="' + id + '">' + esc(f.label || f.name) + '</label>';
      if (f.type === 'select') {
        html += '<select class="modal-select" id="' + id + '" data-field="' + esc(f.name) + '"' + reqAttr + '>' +
          (f.options || []).map(function (opt) {
            return '<option value="' + esc(opt.value) + '"' + (String(opt.value) === String(f.value) ? ' selected' : '') + '>' + esc(opt.label) + '</option>';
          }).join('') + '</select>';
      } else if (f.type === 'textarea') {
        html += '<textarea id="' + id + '" data-field="' + esc(f.name) + '" placeholder="' + esc(f.placeholder || '') + '"' + maxLenAttr + reqAttr + '>' + esc(f.value || '') + '</textarea>';
      } else {
        html += '<input type="' + esc(f.type || 'text') + '" id="' + id + '" data-field="' + esc(f.name) +
          '" value="' + esc(f.value || '') + '" placeholder="' + esc(f.placeholder || '') + '"' + maxLenAttr + reqAttr + '/>';
      }
      if (f.hint) html += '<div class="modal-input-hint">' + esc(f.hint) + '</div>';
      html += '</div>';
      return html;
    }).join('');
    el('modal-confirm').textContent = '确认';
    el('modal-confirm').className = 'btn btn-primary';
    setModalIcon('info');
    el('modal-overlay').classList.remove('hidden');
    focusWhenModalOpen(function () {
      return wrap.querySelector('input, textarea, select');
    });
  }

  function closeModal() {
    var target = modalReturnFocus;
    modalReturnFocus = null;
    el('modal-overlay').classList.add('hidden');
    setModalError('');
    modalCallback = null;
    restoreFocus(target);
  }

  /* 模态框事件接线 */
  el('modal-cancel').onclick = closeModal;
  el('modal-overlay').onclick = function (e) { if (e.target === el('modal-overlay')) closeModal(); };
  el('modal-confirm').onclick = async function () {
    if (!modalCallback) { el('modal-overlay').classList.add('hidden'); return; }
    if (el('modal-confirm').disabled) return;
    el('modal-confirm').disabled = true;
    setModalError('');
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
      var msg = formatModalError(e);
      setModalError(msg);
      toast(msg, 'error');
      return;
    }
    if (modalCallback === cb) closeModal();
  };
  el('modal-input').onkeydown = function (e) {
    if (e.key === 'Enter') { e.preventDefault(); el('modal-confirm').click(); }
  };

  /* 抽屉 */
  function openDrawer(title, bodyHtml) {
    var overlay = el('drawer-overlay');
    if (overlay.classList.contains('hidden')) drawerReturnFocus = captureFocus();
    el('drawer-title').textContent = title || '详情';
    el('drawer-body').innerHTML = bodyHtml || '';
    overlay.classList.remove('hidden');
    setTimeout(function () {
      if (overlay.classList.contains('hidden')) return;
      var closeBtn = el('drawer-close');
      if (closeBtn && typeof closeBtn.focus === 'function') closeBtn.focus();
    }, 40);
  }

  function closeDrawer() {
    var target = drawerReturnFocus;
    drawerReturnFocus = null;
    el('drawer-overlay').classList.add('hidden');
    restoreFocus(target);
  }
  el('drawer-close').onclick = closeDrawer;
  el('drawer-overlay').onclick = function (e) { if (e.target === el('drawer-overlay')) closeDrawer(); };

  function closeSidebar() {
    el('sidebar').classList.remove('open');
    el('sidebar-overlay').classList.add('hidden');
  }

  document.addEventListener('keydown', function (e) {
    if (e.key === 'Tab') {
      if (!el('modal-overlay').classList.contains('hidden')) {
        trapFocus(e, el('modal-box'));
        return;
      }
      if (!el('drawer-overlay').classList.contains('hidden')) {
        trapFocus(e, el('drawer-box'));
        return;
      }
    }
    if (e.key !== 'Escape') return;
    if (!el('modal-overlay').classList.contains('hidden')) { closeModal(); return; }
    if (!el('drawer-overlay').classList.contains('hidden')) { closeDrawer(); return; }
    closeSidebar();
  });

  /* 基础 UI 片段 */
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
    var code = err && err.code ? '（' + err.code + '）' : '';
    var msg = err && err.message ? err.message : String(err || '未知错误');
    return '<div class="error-banner" role="alert">' +
      '<span class="error-icon">' + icon('alert') + '</span>' +
      '<div class="error-copy"><strong>请求失败</strong><p>' + esc(msg) + '</p>' +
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
    setModalError: setModalError,
    closeModal: closeModal,
    openDrawer: openDrawer,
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
