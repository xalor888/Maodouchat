/* ═══════════════════════════════════════════════════════════════════════
   毛豆聊天管理后台 — 运维增强页

   公告广播 / 用户标签 / 限流仪表盘 / 设备事件一致性。
   只调用既有 /api/admin 接口，页面组件与主应用保持一致。
   ═══════════════════════════════════════════════════════════════════════ */
(function () {
  'use strict';

  var A = window.Admin;
  var el = A.el, esc = A.esc, api = A.api, toast = A.toast, icon = A.icon;
  var date = A.date, timeAgo = A.timeAgo;
  var fmtNumber = A.fmtNumber, asList = A.asList;
  var showConfirm = A.showConfirm, showPrompt = A.showPrompt, showForm = A.showForm, showSelect = A.showSelect;
  var UI = A.ui;
  var PAGE_SIZE = 25;

  var state = {
    annPage: 0,
    annQ: '',
    annStatus: '',
    tagUsersTagId: '',
    tagUsersPage: 0,
    devicePage: 0,
    rateRange: '24h'
  };

  var LEVELS = ['INFO', 'WARNING', 'MAINTENANCE', 'EMERGENCY'];
  var RISK = ['NONE', 'LOW', 'MEDIUM', 'HIGH', 'CRITICAL'];
  var ANN_STATUS = [
    { value: '', label: '全部状态' },
    { value: 'ACTIVE', label: '生效中' },
    { value: 'SCHEDULED', label: '待生效' },
    { value: 'DRAFT', label: '草稿' },
    { value: 'EXPIRED', label: '已过期' },
    { value: 'CANCELLED', label: '已取消' }
  ];
  var ANN_STATUS_TONE = { ACTIVE: 'badge-green', SCHEDULED: 'badge-blue', DRAFT: '', EXPIRED: '', CANCELLED: 'badge-red' };

  function pageHead(title, desc, actions) {
    return '<div class="page-head"><div class="page-head-copy"><h2>' + esc(title) + '</h2>' +
      (desc ? '<p>' + esc(desc) + '</p>' : '') + '</div>' +
      (actions ? '<div class="page-head-actions">' + actions + '</div>' : '') + '</div>';
  }

  function kpi(label, value, sub, iconName, tone, flag) {
    return '<article class="kpi"><div class="kpi-icon ' + (tone || '') + '">' + icon(iconName || 'chart') + '</div>' +
      '<div class="kpi-meta"><span class="kpi-label">' + esc(label) + '</span>' +
      '<strong class="kpi-value">' + esc(typeof value === 'number' ? fmtNumber(value) : value) + '</strong>' +
      '<span class="kpi-sub">' + sub + '</span></div>' +
      (flag ? '<span class="kpi-flag">' + esc(flag) + '</span>' : '') + '</article>';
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

  function pager(attrs, page, count) {
    return '<div class="pager"><span class="pager-info">第 <strong>' + (page + 1) + '</strong> 页 · 本页 <strong>' + count + '</strong> 条</span>' +
      '<div class="pager-btns">' +
      '<button class="btn btn-ghost btn-sm" type="button" ' + attrs + '="prev"' + (page === 0 ? ' disabled' : '') + '>' + icon('arrow-left') + '上一页</button>' +
      '<button class="btn btn-ghost btn-sm" type="button" ' + attrs + '="next"' + (count < PAGE_SIZE ? ' disabled' : '') + '>下一页' + icon('arrow-right') + '</button>' +
      '</div></div>';
  }

  function bindPager(root, attrs, page, count, loader) {
    var prev = root.querySelector('[' + attrs + '="prev"]');
    var next = root.querySelector('[' + attrs + '="next"]');
    if (prev) prev.onclick = function () { if (page > 0) loader(page - 1); };
    if (next) next.onclick = function () { if (count === PAGE_SIZE) loader(page + 1); };
  }

  function badge(text, tone) {
    return '<span class="badge' + (tone ? ' ' + tone : '') + '">' + esc(text) + '</span>';
  }

  /* ═════════════════════════════════════════════════════════════════════
     公告广播
     ═════════════════════════════════════════════════════════════════════ */
  async function announcements(ctx) {
    var offset = state.annPage * PAGE_SIZE;
    var url = '/api/admin/announcements?limit=' + PAGE_SIZE + '&offset=' + offset;
    if (state.annStatus) url += '&status=' + encodeURIComponent(state.annStatus);
    if (state.annQ) url += '&q=' + encodeURIComponent(state.annQ);
    var rows = asList(await api(url));

    var body = rows.map(function (r) {
      var actions = '';
      if (r.status === 'DRAFT' || r.status === 'SCHEDULED') actions += '<button class="btn btn-primary btn-sm" type="button" data-ann-publish="' + esc(r.id) + '">' + icon('play') + '发布</button>';
      if (r.status === 'ACTIVE' || r.status === 'SCHEDULED') actions += '<button class="btn btn-ghost btn-sm" type="button" data-ann-cancel="' + esc(r.id) + '">' + icon('pause') + '取消</button>';
      if (r.status === 'DRAFT') actions += '<button class="btn btn-danger btn-sm" type="button" data-ann-delete="' + esc(r.id) + '">' + icon('trash') + '删除</button>';
      actions += '<button class="btn btn-ghost btn-sm" type="button" data-ann-stats="' + esc(r.id) + '">' + icon('chart') + '统计</button>';
      return '<tr><td><div class="cell-main">' + esc(r.title) + '</div><div class="cell-sub">' + esc(String(r.content || '').slice(0, 60)) + '</div></td>' +
        '<td>' + badge(r.level, 'badge-purple') + '</td>' +
        '<td class="nowrap">' + esc(r.audience === 'TAGGED' ? '标签 ' + (r.tagId || '?') : '全员') + '</td>' +
        '<td class="nowrap">' + esc(r.startsAt ? date(r.startsAt) : '立即') + '</td>' +
        '<td class="nowrap">' + esc(r.expiresAt ? date(r.expiresAt) : '—') + '</td>' +
        '<td>' + badge(r.status, ANN_STATUS_TONE[r.status] || '') + '</td>' +
        '<td class="cell-actions"><div class="btn-row">' + actions + '</div></td></tr>';
    }).join('');
    if (!body) body = emptyRow(7, '暂无公告', '创建第一条系统公告，或调整搜索与状态筛选。', 'megaphone');

    var chips = '<div class="chips" id="b6-ann-status-chips">' + ANN_STATUS.map(function (s) {
      return '<button type="button" class="chip' + (s.value === state.annStatus ? ' active' : '') + '" data-ann-status="' + esc(s.value) + '">' + esc(s.label) + '</button>';
    }).join('') + '</div>';

    var html = pageHead('公告广播', '可回看的系统公告（含已读确认），区别于在线 WebSocket 广播。',
      '<button class="btn btn-primary" type="button" id="b6-ann-create">' + icon('plus') + '新建公告</button>') +
      '<section class="card"><div class="card-head"><div class="toolbar">' +
      '<label class="search-field">' + icon('search') +
      '<input id="b6-ann-q" type="search" value="' + esc(state.annQ) + '" placeholder="搜索标题 / 内容…"/></label>' +
      '<button class="btn btn-primary btn-sm" type="button" id="b6-ann-search">搜索</button>' +
      '</div></div>' +
      '<div class="filter-row">' + chips + '<span class="muted" style="font-size:.72rem">公告不含会话正文，可被用户回看并确认已读。</span></div>' +
      '<div class="card-body flush">' + table(['标题', '级别', '受众', '生效', '失效', '状态', '操作'], body) + '</div>' +
      '<div class="card-body">' + pager('data-ann-page', state.annPage, rows.length) + '</div></section>';

    function bind(root) {
      function reload(page) {
        if (page != null) state.annPage = page;
        ctx.refresh();
      }
      var q = root.querySelector('#b6-ann-q');
      var search = root.querySelector('#b6-ann-search');
      function doSearch() {
        state.annQ = (q.value || '').trim();
        state.annPage = 0;
        ctx.refresh();
      }
      if (search) search.onclick = doSearch;
      if (q) q.onkeydown = function (e) { if (e.key === 'Enter') { e.preventDefault(); doSearch(); } };
      root.querySelectorAll('[data-ann-status]').forEach(function (b) {
        b.onclick = function () {
          state.annStatus = b.getAttribute('data-ann-status');
          state.annPage = 0;
          ctx.refresh();
        };
      });
      bindPager(root, 'data-ann-page', state.annPage, rows.length, reload);

      root.querySelectorAll('[data-ann-publish]').forEach(function (b) {
        b.onclick = function () {
          api('/api/admin/announcements/' + encodeURIComponent(b.getAttribute('data-ann-publish')) + '/publish', { method: 'POST', body: '{}' })
            .then(function () { toast('已发布'); ctx.refresh(); })
            .catch(function (e) { toast('发布失败：' + (e.message || e), 'error'); });
        };
      });
      root.querySelectorAll('[data-ann-cancel]').forEach(function (b) {
        b.onclick = function () {
          var id = b.getAttribute('data-ann-cancel');
          showConfirm('取消公告', '确认取消公告 ' + id + '？', 'warn', function () {
            return api('/api/admin/announcements/' + encodeURIComponent(id) + '/cancel', { method: 'POST', body: '{}' })
              .then(function () { toast('已取消'); ctx.refresh(); });
          });
        };
      });
      root.querySelectorAll('[data-ann-delete]').forEach(function (b) {
        b.onclick = function () {
          var id = b.getAttribute('data-ann-delete');
          showConfirm('删除草稿', '确认删除草稿 ' + id + '？仅未发布草稿可删除。', 'danger', function () {
            return api('/api/admin/announcements/' + encodeURIComponent(id), { method: 'DELETE' })
              .then(function () { toast('已删除'); ctx.refresh(); });
          });
        };
      });
      root.querySelectorAll('[data-ann-stats]').forEach(function (b) {
        b.onclick = function () {
          var id = b.getAttribute('data-ann-stats');
          api('/api/admin/announcements/' + encodeURIComponent(id) + '/stats').then(function (s) {
            function item(label, value) {
              return '<div class="detail-item"><span class="label">' + esc(label) + '</span><span class="value">' + esc(value) + '</span></div>';
            }
            el('drawer-title').textContent = '公告统计';
            el('drawer-body').innerHTML = '<div class="detail-section"><h4>投递与已读</h4><div class="detail-grid">' +
              item('公告 ID', s.id || id) +
              item('受众', s.audience === 'TAGGED' ? ('标签 ' + (s.targetTagId || '—')) : '全员') +
              item('目标人数', s.recipientCount) +
              item('已读确认', s.ackedCount) +
              item('创建', date(s.createdAt)) +
              item('发布时间', s.publishedAt ? date(s.publishedAt) : '未发布') +
              item('取消时间', s.cancelledAt ? date(s.cancelledAt) : '—') +
              '</div><p class="detail-note" style="margin-top:12px">这是公告已读确认，不是「广播给在线用户」的 WS 横幅。总览那颗按钮走 WebSocket，只推当前在线会话。</p></div>';
            el('drawer-overlay').classList.remove('hidden');
          }).catch(function (e) { toast('统计失败：' + (e.message || e), 'error'); });
        };
      });

      root.querySelector('#b6-ann-create').onclick = function () {
        showForm('新建公告', '平台明文广播，不含会话正文。', [
          { name: 'title', label: '标题', type: 'text', required: true, placeholder: '公告标题' },
          { name: 'content', label: '内容', type: 'textarea', required: true, placeholder: '公告内容' },
          { name: 'level', label: '级别', type: 'select', value: 'INFO', options: LEVELS.map(function (lv) { return { value: lv, label: lv }; }) },
          { name: 'audience', label: '受众', type: 'select', value: 'ALL', options: [{ value: 'ALL', label: '全员' }, { value: 'TAGGED', label: '按标签' }] },
          { name: 'draft', label: '创建后状态', type: 'select', value: 'false', options: [{ value: 'false', label: '立即生效' }, { value: 'true', label: '存为草稿' }] },
          { name: 'tagId', label: '定向标签 ID', type: 'text', placeholder: '受众为「按标签」时必填', hint: '先在「用户标签」页创建标签' },
          { name: 'startsAt', label: '生效时间戳（毫秒）', type: 'text', placeholder: '留空立即生效' },
          { name: 'expiresAt', label: '失效时间戳（毫秒）', type: 'text', placeholder: '留空默认 7 天' }
        ], async function (values) {
          var title = String(values.title || '').trim();
          var content = String(values.content || '').trim();
          if (!title) { toast('请填写标题', 'error'); return false; }
          if (!content) { toast('请填写内容', 'error'); return false; }
          var level = LEVELS.indexOf(String(values.level || 'INFO').toUpperCase()) >= 0 ? String(values.level).toUpperCase() : 'INFO';
          var audience = String(values.audience || 'ALL').toUpperCase() === 'TAGGED' ? 'TAGGED' : 'ALL';
          var tagId = String(values.tagId || '').trim() || null;
          if (audience === 'TAGGED' && !tagId) { toast('按标签公告必须指定 tagId', 'error'); return false; }
          var startsAt = String(values.startsAt || '').trim();
          var expiresAt = String(values.expiresAt || '').trim();
          await api('/api/admin/announcements', {
            method: 'POST',
            body: JSON.stringify({
              title: title, content: content, level: level, audience: audience, tagId: tagId,
              startsAt: startsAt && Number.isFinite(Number(startsAt)) ? Number(startsAt) : null,
              expiresAt: expiresAt && Number.isFinite(Number(expiresAt)) ? Number(expiresAt) : null,
              draft: String(values.draft || 'false') === 'true'
            })
          });
          toast('公告已创建');
          state.annPage = 0;
          ctx.refresh();
        });
      };
    }

    return { html: html, bind: bind };
  }

  /* ═════════════════════════════════════════════════════════════════════
     用户标签
     ═════════════════════════════════════════════════════════════════════ */
  async function userTags(ctx) {
    if (state.tagUsersTagId) return tagUsersPage(ctx, state.tagUsersTagId);
    var tags = asList(await api('/api/admin/user-tags'));
    var risk = null;
    try { risk = await api('/api/admin/tags/risk-summary'); } catch (e) { /* 可选 */ }

    var riskCards = risk && risk.tags && risk.tags.length ? '<div class="kpi-grid" style="margin-bottom:2px;grid-template-columns:repeat(auto-fit,minmax(200px,1fr))">' +
      risk.tags.slice(0, 4).map(function (t) {
        return kpi(t.name, t.userCount, '风控级别 ' + t.riskLevel, 'tag', t.riskLevel === 'HIGH' || t.riskLevel === 'CRITICAL' ? 'red' : 'orange', 'RISK');
      }).join('') + '</div>' : '';

    var body = tags.map(function (t) {
      var tone = t.riskLevel === 'HIGH' || t.riskLevel === 'CRITICAL' ? 'badge-red' : (t.riskLevel === 'MEDIUM' ? 'badge-orange' : '');
      var actions = '<button class="btn btn-ghost btn-sm" type="button" data-tag-users="' + esc(t.id) + '">' + icon('users') + '用户</button>';
      if (!t.isSystem) {
        actions += '<button class="btn btn-ghost btn-sm" type="button" data-tag-edit="' + esc(t.id) + '">' + icon('edit') + '编辑</button>';
        actions += '<button class="btn btn-danger btn-sm" type="button" data-tag-delete="' + esc(t.id) + '">' + icon('trash') + '删除</button>';
      }
      return '<tr><td><span class="tag-pill" style="background:' + esc(t.color || '#64748b') + '">' + esc(t.name) + '</span></td>' +
        '<td>' + badge(t.riskLevel, tone) + '</td><td>' + esc(t.description || '—') + '</td>' +
        '<td class="num">' + fmtNumber(t.userCount) + '</td>' +
        '<td>' + (t.isSystem ? badge('系统', 'badge-blue') : '自定义') + '</td>' +
        '<td class="cell-actions"><div class="btn-row">' + actions + '</div></td></tr>';
    }).join('');
    if (!body) body = emptyRow(6, '暂无标签', '创建自定义标签，用于定向公告与风控。', 'tag');

    var html = pageHead('用户标签', '自定义标签与风控级别，可按标签查看归属用户。',
      '<button class="btn btn-primary" type="button" id="b6-tag-create">' + icon('plus') + '新建标签</button>') +
      riskCards +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">全部标签</h2>' +
      '<p class="card-sub">系统标签不可删除；自定义标签会联动风控摘要。</p></div>' +
      '<div class="card-tools"><span class="badge badge-blue">' + tags.length + ' TAGS</span></div></div>' +
      '<div class="card-body flush">' + table(['名称', '风控级别', '描述', '用户数', '类型', '操作'], body) + '</div></section>';

    function bind(root) {
      root.querySelector('#b6-tag-create').onclick = function () {
        showForm('新建标签', '自定义用户标签，可联动风控。', [
          { name: 'name', label: '名称', type: 'text', required: true, placeholder: '标签名称' },
          { name: 'riskLevel', label: '风控级别', type: 'select', value: 'LOW', options: RISK.map(function (lv) { return { value: lv, label: lv }; }) },
          { name: 'color', label: '颜色', type: 'text', value: '#64748b', placeholder: '#64748b' },
          { name: 'description', label: '描述', type: 'textarea', placeholder: '可留空' }
        ], async function (values) {
          var name = String(values.name || '').trim();
          if (!name) { toast('请填写标签名称', 'error'); return false; }
          var riskLevel = RISK.indexOf(String(values.riskLevel || 'LOW').toUpperCase()) >= 0 ? String(values.riskLevel).toUpperCase() : 'LOW';
          await api('/api/admin/user-tags', {
            method: 'POST',
            body: JSON.stringify({ name: name, riskLevel: riskLevel, color: String(values.color || '').trim() || '#64748b', description: String(values.description || '').trim() || null })
          });
          toast('标签已创建');
          ctx.refresh();
        });
      };
      root.querySelectorAll('[data-tag-edit]').forEach(function (b) {
        b.onclick = function () {
          var id = b.getAttribute('data-tag-edit');
          showSelect('修改风控级别', '标签 ' + id, RISK.map(function (lv) { return { value: lv, label: lv }; }), 'MEDIUM', async function (newRisk) {
            newRisk = RISK.indexOf(String(newRisk || 'MEDIUM').toUpperCase()) >= 0 ? String(newRisk).toUpperCase() : 'MEDIUM';
            await api('/api/admin/user-tags/' + encodeURIComponent(id), { method: 'PUT', body: JSON.stringify({ riskLevel: newRisk }) });
            toast('标签已更新');
            ctx.refresh();
          });
        };
      });
      root.querySelectorAll('[data-tag-delete]').forEach(function (b) {
        b.onclick = function () {
          var id = b.getAttribute('data-tag-delete');
          showConfirm('删除标签', '确认删除标签 ' + id + '？会移除所有用户上的该标签。', 'danger', function () {
            return api('/api/admin/user-tags/' + encodeURIComponent(id), { method: 'DELETE' })
              .then(function () { toast('标签已删除'); ctx.refresh(); });
          });
        };
      });
      root.querySelectorAll('[data-tag-users]').forEach(function (b) {
        b.onclick = function () {
          state.tagUsersTagId = b.getAttribute('data-tag-users');
          state.tagUsersPage = 0;
          ctx.refresh();
        };
      });
    }

    return { html: html, bind: bind };
  }

  async function tagUsersPage(ctx, tagId) {
    var offset = state.tagUsersPage * PAGE_SIZE;
    var rows = asList(await api('/api/admin/user-tags/' + encodeURIComponent(tagId) + '/users?limit=' + PAGE_SIZE + '&offset=' + offset));
    var body = rows.map(function (a) {
      return '<tr><td><span class="cell-id">' + esc(a.userId) + '</span></td>' +
        '<td>' + esc(a.source || '—') + '</td><td>' + esc(a.assignedBy || '—') + '</td>' +
        '<td>' + esc(date(a.createdAt)) + '</td>' +
        '<td class="cell-actions"><button class="btn btn-danger btn-sm" type="button" data-tag-unassign="' + esc(a.userId) + '">' + icon('close') + '移除</button></td></tr>';
    }).join('');
    if (!body) body = emptyRow(5, '该标签下暂无用户', '点击「添加用户」把标签打到指定账号。', 'users');

    var html = pageHead('标签用户', '标签 #' + tagId + ' 下的用户归属。',
      '<button class="btn btn-ghost" type="button" id="b6-tag-users-back">' + icon('arrow-left') + '返回</button>' +
      '<button class="btn btn-primary" type="button" id="b6-tag-users-add">' + icon('plus') + '添加用户</button>') +
      '<section class="card"><div class="card-body flush">' + table(['用户 ID', '来源', '打标人', '时间', '操作'], body) + '</div>' +
      '<div class="card-body">' + pager('data-tag-page', state.tagUsersPage, rows.length) + '</div></section>';

    function bind(root) {
      root.querySelector('#b6-tag-users-back').onclick = function () {
        state.tagUsersTagId = '';
        state.tagUsersPage = 0;
        ctx.refresh();
      };
      bindPager(root, 'data-tag-page', state.tagUsersPage, rows.length, function (page) {
        state.tagUsersPage = page;
        ctx.refresh();
      });
      root.querySelector('#b6-tag-users-add').onclick = function () {
        showPrompt('添加用户', '将该标签打到指定用户。', '', '用户 ID', async function (userId) {
          if (!userId || !String(userId).trim()) { toast('请填写用户 ID', 'error'); return false; }
          await api('/api/admin/users/' + encodeURIComponent(String(userId).trim()) + '/tags', {
            method: 'POST', body: JSON.stringify({ tagIds: [tagId] })
          });
          toast('已打标');
          ctx.refresh();
          return true;
        });
      };
      root.querySelectorAll('[data-tag-unassign]').forEach(function (b) {
        b.onclick = function () {
          var uid = b.getAttribute('data-tag-unassign');
          showConfirm('移除标签', '移除用户 ' + uid + ' 的该标签？', 'warn', function () {
            return api('/api/admin/users/' + encodeURIComponent(uid) + '/tags/' + encodeURIComponent(tagId), { method: 'DELETE' })
              .then(function () { toast('已移除'); ctx.refresh(); });
          });
        };
      });
    }
    return { html: html, bind: bind };
  }

  /* ═════════════════════════════════════════════════════════════════════
     限流仪表盘
     ═════════════════════════════════════════════════════════════════════ */
  async function rateLimit(ctx) {
    var d = await api('/api/admin/rate-limit/dashboard?range=' + encodeURIComponent(state.rateRange));
    var points = d.points || [];
    var maxR = 1;
    points.forEach(function (p) { if (p.rejected > maxR) maxR = p.rejected; });
    var bars = points.slice(-48).map(function (p) {
      var h = Math.max(2, Math.round(p.rejected / maxR * 100));
      return '<div class="rl-bar" title="' + esc(date(p.bucketStartMs)) + ' 拒绝 ' + esc(p.rejected) + ' / 放行 ' + esc(p.allowed) + '" style="height:' + h + '%"></div>';
    }).join('');
    if (!bars) bars = '<div class="empty-state" style="width:100%"><div class="empty-icon">' + icon('activity') + '</div><strong>暂无采样数据</strong><p>采样器每分钟写入，最多保留 31 天。</p></div>';

    var html = pageHead('限流仪表盘', '全局 IP 限流的分钟桶、实时桶占用与拒绝峰值。',
      '<select class="filter-select" id="b6-rl-range" style="min-width:132px">' +
      '<option value="1h"' + (state.rateRange === '1h' ? ' selected' : '') + '>近 1 小时</option>' +
      '<option value="24h"' + (state.rateRange === '24h' ? ' selected' : '') + '>近 24 小时</option>' +
      '<option value="7d"' + (state.rateRange === '7d' ? ' selected' : '') + '>近 7 天</option></select>' +
      '<button class="btn" type="button" id="b6-rl-sample">' + icon('play') + '立即采样</button>' +
      '<button class="btn btn-ghost btn-icon" type="button" id="b6-rl-refresh" aria-label="刷新">' + icon('refresh') + '</button>') +
      '<div class="kpi-grid">' +
      kpi('放行请求', d.totalAllowed, state.rateRange + ' 累计', 'check', 'green', 'ALLOW') +
      kpi('拒绝请求', d.totalRejected, state.rateRange + ' 累计', 'ban', d.totalRejected > 0 ? 'red' : '', 'DENY') +
      kpi('拒绝峰值', d.peakRejectionsPerMinute, '每分钟', 'activity', 'orange', 'PEAK') +
      kpi('实时 IP 桶', d.live.totalBuckets + ' / ' + d.live.maxBuckets, '每 IP 每分钟 ' + d.live.maxPerMinute, 'server', 'blue', 'LIVE') +
      '</div>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">拒绝趋势</h2>' +
      '<p class="card-sub">最近 48 个分钟桶 · 保留 ' + esc(d.retentionDays) + ' 天 · 最近采样 ' + esc(d.lastSnapshotAt ? date(d.lastSnapshotAt) : '—') + '</p></div></div>' +
      '<div class="card-body"><div class="rl-chart"><div class="rl-bars">' + bars + '</div></div>' +
      '<p class="card-sub" style="margin-top:10px">实时累计：放行 ' + fmtNumber(d.live.allowed) + ' · 拒绝 ' + fmtNumber(d.live.rejected) + '</p></div></section>';

    function bind(root) {
      var range = root.querySelector('#b6-rl-range');
      if (range) range.onchange = function () { state.rateRange = range.value; ctx.refresh(); };
      root.querySelector('#b6-rl-refresh').onclick = function () { ctx.refresh(); };
      root.querySelector('#b6-rl-sample').onclick = async function () {
        try {
          await api('/api/admin/rate-limit/sample', { method: 'POST', body: '{}' });
          toast('已手动采样');
          ctx.refresh();
        } catch (e) { toast('采样失败：' + (e.message || e), 'error'); }
      };
    }
    return { html: html, bind: bind };
  }

  /* ═════════════════════════════════════════════════════════════════════
     设备事件一致性
     ═════════════════════════════════════════════════════════════════════ */
  async function deviceConsistency(ctx) {
    var offset = state.devicePage * PAGE_SIZE;
    var sum = await api('/api/admin/device-consistency/summary');
    var evs = asList(await api('/api/admin/device-consistency/events?limit=' + PAGE_SIZE + '&offset=' + offset));

    var seqRows = (sum.sequences || []).slice(0, 50).map(function (s) {
      return '<tr><td><span class="cell-id">' + esc(s.userId) + '</span></td><td>#' + esc(s.deviceId) + '</td>' +
        '<td>' + esc(s.eventType) + '</td><td class="num">' + esc(s.lastAppliedSeq) + '</td>' +
        '<td>' + esc(date(s.lastEventAt)) + '</td></tr>';
    }).join('');
    if (!seqRows) seqRows = emptyRow(5, '暂无设备事件序列', '还没有设备事件记录。', 'device');

    var evRows = evs.map(function (e) {
      var tone = e.status === 'OUT_OF_ORDER' ? 'badge-orange' : 'badge-red';
      return '<tr><td>' + esc(date(e.lastSeenAt)) + '</td><td><span class="cell-id">' + esc(e.userId) + '</span></td>' +
        '<td>#' + esc(e.deviceId) + '</td><td>' + esc(e.eventType) + '</td><td class="num">' + esc(e.seq) + '</td>' +
        '<td>' + badge(e.status, tone) + '</td>' +
        '<td><span class="cell-clip" style="max-width:240px;white-space:normal">' + esc(e.detail || '—') + '</span></td></tr>';
    }).join('');
    if (!evRows) evRows = emptyRow(7, '暂无异常事件', '设备事件一致性正常。', 'check');

    var html = pageHead('设备一致性', '设备事件序列与 STALE / DUPLICATE / OUT_OF_ORDER 异常。',
      '<span class="badge ' + (sum.anomalyCount > 0 ? 'badge-red' : 'badge-green') + '">异常事件 ' + esc(sum.anomalyCount) + '</span>') +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">设备事件序列</h2>' +
      '<p class="card-sub">幂等应用点，最多展示 50 条</p></div></div>' +
      '<div class="card-body flush">' + table(['用户', '设备', '事件类型', '已应用 seq', '最近事件'], seqRows) + '</div></section>' +
      '<section class="card"><div class="card-head"><div class="card-head-copy"><h2 class="card-title">一致性异常</h2>' +
      '<p class="card-sub">STALE / DUPLICATE / OUT_OF_ORDER</p></div></div>' +
      '<div class="card-body flush">' + table(['时间', '用户', '设备', '类型', 'seq', '状态', '详情'], evRows) + '</div>' +
      '<div class="card-body">' + pager('data-device-page', state.devicePage, evs.length) + '</div></section>';

    function bind(root) {
      bindPager(root, 'data-device-page', state.devicePage, evs.length, function (page) {
        state.devicePage = page;
        ctx.refresh();
      });
    }
    return { html: html, bind: bind };
  }

  window.AdminOps = {
    pages: {
      announcements: announcements,
      'user-tags': userTags,
      'rate-limit': rateLimit,
      'device-consistency': deviceConsistency
    },
    state: state
  };
})();
