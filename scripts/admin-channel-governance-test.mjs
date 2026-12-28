import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import path from "node:path";
import vm from "node:vm";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const adminDir = path.join(root, "server", "src", "main", "resources", "admin");

class ClassList {
  constructor(el) {
    this.el = el;
    this.set = new Set();
  }
  syncFromString(str) {
    this.set = new Set(String(str || "").split(/\s+/).filter(Boolean));
  }
  syncToAttr() {
    this.el.attrs.set("class", Array.from(this.set).join(" "));
  }
  add(...names) {
    names.forEach(n => n && this.set.add(n));
    this.syncToAttr();
  }
  remove(...names) {
    names.forEach(n => this.set.delete(n));
    this.syncToAttr();
  }
  toggle(name, force) {
    const on = force === undefined ? !this.set.has(name) : Boolean(force);
    if (on) this.set.add(name);
    else this.set.delete(name);
    this.syncToAttr();
    return on;
  }
  contains(name) {
    return this.set.has(name);
  }
}

function decodeEntities(value) {
  return String(value)
    .replace(/&quot;/g, "\"")
    .replace(/&#39;/g, "'")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&amp;/g, "&");
}

class FakeElement {
  constructor(tagName, doc, attrs = {}) {
    this.tagName = String(tagName || "div").toUpperCase();
    this.doc = doc;
    this.attrs = new Map();
    this.children = [];
    this.parentNode = null;
    this.classList = new ClassList(this);
    this._html = "";
    this._text = "";
    this.value = "";
    this.checked = false;
    this.disabled = false;
    this.listeners = new Map();
    Object.entries(attrs).forEach(([k, v]) => this.setAttribute(k, v));
  }
  get id() { return this.attrs.get("id") || ""; }
  set id(v) { this.setAttribute("id", v); }
  get className() { return this.attrs.get("class") || ""; }
  set className(v) { this.classList.syncFromString(v); this.classList.syncToAttr(); }
  get isConnected() {
    let cur = this;
    while (cur) {
      if (cur === this.doc.body) return true;
      cur = cur.parentNode;
    }
    return false;
  }
  setAttribute(name, value) {
    const key = String(name).toLowerCase();
    const val = String(value);
    this.attrs.set(key, val);
    if (key === "class") this.classList.syncFromString(val);
    if (key === "value") this.value = decodeEntities(val);
    if (key === "checked") this.checked = true;
    if (key === "disabled") this.disabled = true;
  }
  getAttribute(name) {
    const key = String(name).toLowerCase();
    return this.attrs.has(key) ? this.attrs.get(key) : null;
  }
  hasAttribute(name) { return this.attrs.has(String(name).toLowerCase()); }
  removeAttribute(name) {
    const key = String(name).toLowerCase();
    this.attrs.delete(key);
    if (key === "disabled") this.disabled = false;
    if (key === "checked") this.checked = false;
  }
  appendChild(child) {
    child.parentNode = this;
    this.children.push(child);
    return child;
  }
  insertBefore(child, ref) {
    child.parentNode = this;
    const idx = ref ? this.children.indexOf(ref) : -1;
    if (idx < 0) this.children.push(child);
    else this.children.splice(idx, 0, child);
    return child;
  }
  removeChild(child) {
    const idx = this.children.indexOf(child);
    if (idx >= 0) this.children.splice(idx, 1);
    child.parentNode = null;
    return child;
  }
  remove() {
    if (this.parentNode) this.parentNode.removeChild(this);
  }
  get nextSibling() {
    if (!this.parentNode) return null;
    const idx = this.parentNode.children.indexOf(this);
    return idx >= 0 && idx + 1 < this.parentNode.children.length ? this.parentNode.children[idx + 1] : null;
  }
  get innerHTML() { return this._html; }
  set innerHTML(markup) {
    this._html = String(markup || "");
    this.children = [];
    parseHtmlInto(this._html, this, this.doc);
  }
  get textContent() {
    if (this.children.length) return this.children.map(c => c.textContent).join("");
    return this._text || this._html.replace(/<[^>]+>/g, "");
  }
  set textContent(v) {
    this._text = String(v == null ? "" : v);
    this._html = this._text;
    this.children = [];
  }
  focus() {
    this.doc.activeElement = this;
  }
  select() {}
  contains(other) {
    let cur = other;
    while (cur) {
      if (cur === this) return true;
      cur = cur.parentNode;
    }
    return false;
  }
  matches(selector) {
    return String(selector).split(",").some(part => matchesSingle(this, part.trim()));
  }
  closest(selector) {
    let cur = this;
    while (cur) {
      if (cur.matches(selector)) return cur;
      cur = cur.parentNode;
    }
    return null;
  }
  querySelectorAll(selector) {
    const out = [];
    const walk = node => {
      for (const child of node.children) {
        if (child.matches(selector)) out.push(child);
        walk(child);
      }
    };
    walk(this);
    return out;
  }
  querySelector(selector) { return this.querySelectorAll(selector)[0] || null; }
  addEventListener(type, fn) {
    if (!this.listeners.has(type)) this.listeners.set(type, []);
    this.listeners.get(type).push(fn);
  }
  dispatch(type, event = {}) {
    const evt = Object.assign({
      type,
      target: this,
      defaultPrevented: false,
      preventDefault() { this.defaultPrevented = true; }
    }, event);
    const prop = this["on" + type];
    if (typeof prop === "function") prop.call(this, evt);
    (this.listeners.get(type) || []).forEach(fn => fn.call(this, evt));
    return evt;
  }
  click() {
    return this.dispatch("click");
  }
}

function matchesSingle(el, sel) {
  if (!sel) return false;
  let rest = sel;
  const negations = [];
  rest = rest.replace(/:not\(([^)]+)\)/g, (_, inner) => {
    negations.push(inner.trim());
    return "";
  });
  for (const neg of negations) {
    if (neg === "[disabled]" && el.disabled) return false;
    if (neg.startsWith("[") && neg.endsWith("]")) {
      const [k, rawV] = neg.slice(1, -1).split("=");
      const actual = el.getAttribute(k);
      if (rawV === undefined ? actual !== null : actual === rawV.replace(/^["']|["']$/g, "")) return false;
    }
  }
  const tagMatch = rest.match(/^[a-zA-Z0-9-]+/);
  if (tagMatch && el.tagName !== tagMatch[0].toUpperCase()) return false;
  for (const m of rest.matchAll(/#([a-zA-Z0-9_-]+)/g)) {
    if (el.id !== m[1]) return false;
  }
  for (const m of rest.matchAll(/\.([a-zA-Z0-9_-]+)/g)) {
    if (!el.classList.contains(m[1])) return false;
  }
  for (const m of rest.matchAll(/\[([^\]=]+)(?:=(?:"([^"]*)"|'([^']*)'|([^\]]*)))?\]/g)) {
    const key = m[1].trim().toLowerCase();
    const expected = m[2] ?? m[3] ?? m[4];
    if (expected === undefined) {
      if (!el.hasAttribute(key)) return false;
    } else if (el.getAttribute(key) !== expected) {
      return false;
    }
  }
  return true;
}

const VOID_TAGS = new Set(["input", "br", "hr", "img", "meta", "link"]);

function parseHtmlInto(html, root, doc) {
  const stack = [root];
  const tokenRe = /<!--[\s\S]*?-->|<\/([a-zA-Z0-9-]+)\s*>|<([a-zA-Z0-9-]+)([^>]*)>|([^<]+)/g;
  let match;
  while ((match = tokenRe.exec(html)) !== null) {
    if (match[1]) {
      const closeTag = match[1].toUpperCase();
      while (stack.length > 1 && stack[stack.length - 1].tagName !== closeTag) stack.pop();
      if (stack.length > 1) stack.pop();
    } else if (match[2]) {
      const tag = match[2];
      const attrStr = match[3] || "";
      const selfClose = /\/\s*$/.test(attrStr) || VOID_TAGS.has(tag.toLowerCase());
      const attrs = {};
      const attrRe = /([a-zA-Z0-9:_-]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+)))?/g;
      let am;
      while ((am = attrRe.exec(attrStr)) !== null) {
        if (am[1] === "/") continue;
        attrs[am[1]] = am[2] ?? am[3] ?? am[4] ?? "";
      }
      const node = new FakeElement(tag, doc, attrs);
      stack[stack.length - 1].appendChild(node);
      if (node.tagName === "OPTION") {
        const parent = stack[stack.length - 1];
        if (parent.tagName === "SELECT" && (node.hasAttribute("selected") || !parent.value)) {
          parent.value = node.value;
        }
      }
      if (!selfClose) stack.push(node);
    } else if (match[4]) {
      const parent = stack[stack.length - 1];
      if (parent.tagName === "TEXTAREA") parent.value += decodeEntities(match[4]);
      else parent._text += decodeEntities(match[4]);
    }
  }
}

function createSandbox(fetchImpl) {
  const doc = {
    body: null,
    activeElement: null,
    listeners: new Map(),
    createElement(tag) { return new FakeElement(tag, doc); },
    getElementById(id) { return doc.body.querySelector("#" + id); },
    querySelector(sel) { return doc.body.querySelector(sel); },
    querySelectorAll(sel) { return doc.body.querySelectorAll(sel); },
    addEventListener(type, fn) {
      if (!doc.listeners.has(type)) doc.listeners.set(type, []);
      doc.listeners.get(type).push(fn);
    },
    dispatch(type, event = {}) {
      const evt = Object.assign({
        type,
        defaultPrevented: false,
        preventDefault() { this.defaultPrevented = true; }
      }, event);
      (doc.listeners.get(type) || []).forEach(fn => fn(evt));
      return evt;
    }
  };
  doc.body = new FakeElement("body", doc);
  doc.body.innerHTML = [
    '<div id="content"></div>',
    '<div id="sidebar"></div>',
    '<div id="sidebar-overlay" class="hidden"></div>',
    '<div id="toast" class="toast hidden" role="status" aria-live="polite"><span class="toast-icon"></span><span class="toast-text"></span></div>',
    '<div id="modal-overlay" class="hidden"><div id="modal-box" role="dialog"><div id="modal-icon-wrap"></div><h3 id="modal-title"></h3><p id="modal-body"></p><div id="modal-input-wrap" class="hidden"><input id="modal-input"/><div id="modal-input-hint"></div></div><div id="modal-select-wrap" class="hidden"><select id="modal-select"></select></div><div id="modal-form-wrap" class="hidden"></div><div id="modal-error" class="modal-error hidden" role="alert"></div><button id="modal-cancel" type="button">取消</button><button id="modal-confirm" type="button">确认</button></div></div>',
    '<div id="drawer-overlay" class="hidden"><div id="drawer-box" role="dialog"><h3 id="drawer-title"></h3><button id="drawer-close" type="button">关闭</button><div id="drawer-body"></div></div></div>'
  ].join("");

  const timers = [];
  const context = {
    document: doc,
    window: null,
    fetch: fetchImpl,
    setTimeout(fn) { timers.push(fn); return timers.length; },
    clearTimeout() {},
    setInterval() { return 1; },
    clearInterval() {},
    Date,
    Number,
    String,
    Boolean,
    Object,
    Array,
    JSON,
    Math,
    RegExp,
    Error,
    Promise,
    encodeURIComponent,
    URL: { createObjectURL: () => "blob:test", revokeObjectURL() {} }
  };
  context.window = context;
  vm.createContext(context);
  vm.runInContext(readFileSync(path.join(adminDir, "admin-core.js"), "utf8"), context, { filename: "admin-core.js" });
  vm.runInContext(readFileSync(path.join(adminDir, "admin-ops.js"), "utf8"), context, { filename: "admin-ops.js" });

  const flushTimers = () => {
    while (timers.length) {
      const fn = timers.shift();
      fn();
    }
  };
  return { doc, window: context, flushTimers };
}

function jsonResp(status, body) {
  return {
    ok: status >= 200 && status < 300,
    status,
    statusText: String(status),
    async text() { return JSON.stringify(body); }
  };
}

async function flushMicrotasks(times = 20) {
  for (let i = 0; i < times; i++) await Promise.resolve();
}

async function main() {
  const requests = [];
  const auditHandlers = [];
  let putMode = "ok";
  let listFailOnce = false;
  let listPayload = {
    ok: true,
    total: 30,
    limit: 25,
    offset: 0,
    channels: [
      {
        id: "ch1",
        username: "alpha_news",
        name: "Alpha <img src=x onerror=alert(1)>",
        description: "Desc <b>bold</b>",
        subscriberCount: 42,
        visibility: "PUBLIC",
        effectivePublic: true,
        ownerSuspended: false,
        reason: null,
        updatedAt: 0,
        updatedBy: null
      },
      {
        id: "ch2",
        username: "corrupt_ch",
        name: "Corrupt Channel",
        description: null,
        subscriberCount: 3,
        visibility: "BANNED",
        effectivePublic: false,
        ownerSuspended: true,
        reason: "CORRUPTED_GOVERNANCE_STATE",
        updatedAt: 1700000000000,
        updatedBy: "admin-1"
      }
    ]
  };

  const sandbox = createSandbox(async (url, opt = {}) => {
    requests.push({ url, method: opt.method || "GET", headers: opt.headers || {}, body: opt.body || null });
    assert.equal(opt.headers.Authorization, "Bearer admin-jwt");

    if (url.startsWith("/api/admin/channels?")) {
      if (listFailOnce) {
        listFailOnce = false;
        return jsonResp(500, { error: "服务暂时不可用", code: "TEMP_ERROR" });
      }
      return jsonResp(200, listPayload);
    }
    if (url === "/api/admin/channels/ch1/governance" && opt.method === "PUT") {
      if (putMode === "not_found") return jsonResp(404, { error: "频道不存在", code: "CHANNEL_NOT_FOUND" });
      if (putMode === "invalid") return jsonResp(400, { error: "治理状态仅支持 PUBLIC / HIDDEN / BANNED", code: "INVALID_VISIBILITY_STATE" });
      const parsed = JSON.parse(opt.body);
      return jsonResp(200, {
        ok: true,
        channel: Object.assign({}, listPayload.channels[0], {
          visibility: parsed.state,
          effectivePublic: parsed.state === "PUBLIC",
          reason: parsed.state === "PUBLIC" ? null : parsed.reason,
          updatedAt: parsed.state === "PUBLIC" ? 0 : 1700000001234,
          updatedBy: parsed.state === "PUBLIC" ? null : "admin-1"
        })
      });
    }
    if (url.startsWith("/api/admin/audit-logs?action=CHANNEL_GOV_UPDATED")) {
      const handler = auditHandlers.shift();
      if (handler) return handler(url);
      return jsonResp(200, [
        {
          id: "a1",
          actorId: "admin-1",
          targetUserId: null,
          action: "CHANNEL_GOV_UPDATED",
          detail: "chatId=ch1; username=alpha_news; before=PUBLIC; after=BANNED; reason=<script>x</script>",
          createdAt: 1700000001234
        },
        {
          id: "a2",
          actorId: "admin-1",
          targetUserId: null,
          action: "CHANNEL_GOV_UPDATED",
          detail: "chatId=ch10; username=other; before=PUBLIC; after=HIDDEN",
          createdAt: 1700000001000
        }
      ]);
    }
    throw new Error("Unexpected fetch: " + url);
  });

  const { doc, window, flushTimers } = sandbox;
  window.Admin.session.token = "admin-jwt";
  window.Admin.session.email = "admin@example.com";

  const openedAudits = [];
  let refreshCount = 0;
  let pendingRender = Promise.resolve();
  const render = () => {
    refreshCount += 1;
    const seq = refreshCount;
    pendingRender = (async () => {
      const res = await window.AdminOps.pages["channel-governance"]({
        seq,
        refresh: render,
        tabsHtml: '<div class="subtabs"><button type="button" class="subtab active">频道治理</button></div>',
        openAudit: opts => openedAudits.push(opts)
      });
      doc.getElementById("content").innerHTML = res.html;
      res.bind(doc.getElementById("content"));
      flushTimers();
    })();
    return pendingRender;
  };

  // 1. Initial load & XSS escaping & metadata rendering
  await render();
  assert.equal(requests[0].url, "/api/admin/channels?limit=25&offset=0");
  const html1 = doc.getElementById("content").innerHTML;
  assert.ok(html1.includes("&lt;img src=x onerror=alert(1)&gt;"));
  assert.ok(!html1.includes("<img src=x onerror=alert(1)>"));
  assert.ok(html1.includes("/ch/alpha_news"));
  assert.ok(html1.includes("频道主停权"));
  assert.ok(html1.includes("治理记录损坏，请重新保存状态修复"));
  assert.ok(html1.includes("共 <strong>30</strong> 个"));
  assert.equal(doc.querySelector('[data-ch-state=""]').getAttribute("aria-pressed"), "true");
  assert.equal(doc.querySelector('[data-ch-state="BANNED"]').getAttribute("aria-pressed"), "false");
  assert.equal(doc.querySelector('[data-ch-page="prev"]').disabled, true);
  assert.equal(doc.querySelector('[data-ch-page="next"]').disabled, false);

  // 2. Search validation (> 64 chars & control char) + valid Enter search
  const qInput = doc.getElementById("ch-gov-q");
  qInput.value = "a".repeat(65);
  qInput.dispatch("keydown", { key: "Enter" });
  assert.ok(doc.getElementById("ch-gov-search-error").textContent.includes("64"));
  assert.equal(requests.length, 1);

  qInput.value = "bad\u0007query";
  doc.getElementById("ch-gov-search").click();
  assert.ok(doc.getElementById("ch-gov-search-error").textContent.includes("控制字符"));
  assert.equal(requests.length, 1);

  qInput.value = "alpha";
  qInput.dispatch("keydown", { key: "Enter" });
  await pendingRender;
  assert.equal(requests.at(-1).url, "/api/admin/channels?limit=25&offset=0&q=alpha");

  // 3. State chip + publicOnly + pager + reset
  doc.querySelector('[data-ch-state="BANNED"]').click();
  await pendingRender;
  assert.equal(requests.at(-1).url, "/api/admin/channels?limit=25&offset=0&q=alpha&state=BANNED");
  assert.equal(doc.querySelector('[data-ch-state="BANNED"]').getAttribute("aria-pressed"), "true");

  const pubOnly = doc.getElementById("ch-gov-public-only");
  pubOnly.checked = true;
  pubOnly.dispatch("change");
  await pendingRender;
  assert.equal(requests.at(-1).url, "/api/admin/channels?limit=25&offset=0&q=alpha&state=BANNED&publicOnly=true");

  doc.querySelector('[data-ch-page="next"]').click();
  await pendingRender;
  assert.equal(requests.at(-1).url, "/api/admin/channels?limit=25&offset=25&q=alpha&state=BANNED&publicOnly=true");

  doc.getElementById("ch-gov-reset").click();
  await pendingRender;
  assert.equal(requests.at(-1).url, "/api/admin/channels?limit=25&offset=0");

  // 4. List error banner preserves tabs and supports retry
  listFailOnce = true;
  await render();
  assert.ok(doc.getElementById("content").innerHTML.includes("subtabs"));
  assert.ok(doc.getElementById("content").innerHTML.includes("TEMP_ERROR"));
  doc.querySelector("[data-retry]").click();
  await flushMicrotasks();
  assert.ok(doc.querySelector('[data-ch-govern="ch1"]'));

  // 5. Corrupted reason is cleared when opening modal & Escape restores focus
  const corruptBtn = doc.querySelector('[data-ch-govern="ch2"]');
  corruptBtn.focus();
  corruptBtn.click();
  flushTimers();
  assert.equal(doc.getElementById("modal-overlay").classList.contains("hidden"), false);
  assert.equal(doc.getElementById("modal-field-reason").value, "");
  doc.dispatch("keydown", { key: "Escape" });
  assert.equal(doc.getElementById("modal-overlay").classList.contains("hidden"), true);
  assert.equal(doc.activeElement, corruptBtn);

  // 6. Governance modal: Tab trap, no-op rejection, 404/400 errors keep modal open, success updates audit feedback
  const govBtn = doc.querySelector('[data-ch-govern="ch1"]');
  govBtn.focus();
  govBtn.click();
  flushTimers();
  assert.equal(doc.activeElement, doc.getElementById("modal-field-state"));

  // Shift+Tab from first control wraps to modal-confirm
  const wrapEvt = doc.dispatch("keydown", { key: "Tab", shiftKey: true });
  assert.equal(wrapEvt.defaultPrevented, true);
  assert.equal(doc.activeElement, doc.getElementById("modal-confirm"));

  // No-op PUBLIC -> PUBLIC with empty reason
  assert.equal(doc.getElementById("modal-field-state").value, "PUBLIC");
  doc.getElementById("modal-confirm").click();
  await flushMicrotasks();
  assert.equal(doc.getElementById("modal-overlay").classList.contains("hidden"), false);
  assert.ok(doc.getElementById("modal-error").textContent.includes("当前已是公开状态"));
  assert.equal(doc.getElementById("toast").getAttribute("role"), "alert");

  // Client-side invalid state guard
  doc.getElementById("modal-field-state").value = "UNKNOWN";
  doc.getElementById("modal-confirm").click();
  await flushMicrotasks();
  assert.ok(doc.getElementById("modal-error").textContent.includes("PUBLIC / HIDDEN / BANNED"));

  // 404 CHANNEL_NOT_FOUND
  putMode = "not_found";
  doc.getElementById("modal-field-state").value = "BANNED";
  doc.getElementById("modal-field-reason").value = "spam wave";
  doc.getElementById("modal-confirm").click();
  await flushMicrotasks();
  assert.equal(doc.getElementById("modal-overlay").classList.contains("hidden"), false);
  assert.ok(doc.getElementById("modal-error").textContent.includes("CHANNEL_NOT_FOUND"));
  assert.equal(doc.getElementById("modal-confirm").disabled, false);

  // 400 INVALID_VISIBILITY_STATE
  putMode = "invalid";
  doc.getElementById("modal-confirm").click();
  await flushMicrotasks();
  assert.ok(doc.getElementById("modal-error").textContent.includes("INVALID_VISIBILITY_STATE"));

  // Success -> inline feedback focused with role="status" and audit actions
  putMode = "ok";
  doc.getElementById("modal-confirm").click();
  await flushMicrotasks(12);
  await pendingRender;
  flushTimers();
  assert.equal(doc.getElementById("modal-overlay").classList.contains("hidden"), true);
  const feedback = doc.getElementById("ch-gov-feedback");
  assert.ok(feedback);
  assert.equal(feedback.getAttribute("role"), "status");
  assert.ok(feedback.textContent.includes("公开 → 已封禁"));
  assert.ok(feedback.textContent.includes("spam wave"));
  assert.equal(doc.activeElement, feedback);

  // 7. Audit drawer exact chatId matching, XSS escape, stale response guard, error+retry, and jump to audit
  let resolveStale;
  auditHandlers.push(() => new Promise(resolve => { resolveStale = resolve; }));
  auditHandlers.push(async () => jsonResp(502, { error: "上游超时", code: "UPSTREAM_ERR" }));

  const auditBtn1 = doc.querySelector('[data-ch-audit="ch1"]');
  const auditBtn2 = doc.querySelector('[data-ch-audit="ch2"]');
  auditBtn1.click();
  auditBtn2.click();
  await flushMicrotasks();
  resolveStale(jsonResp(200, [{
    id: "stale", actorId: "old", action: "CHANNEL_GOV_UPDATED", detail: "chatId=ch1; before=PUBLIC; after=HIDDEN", createdAt: 1
  }]));
  await flushMicrotasks();
  assert.ok(doc.getElementById("drawer-body").innerHTML.includes("UPSTREAM_ERR"));

  // Retry succeeds (uses default handler returning ch1 + ch10; ch2 has none -> empty state)
  doc.getElementById("drawer-body").querySelector("[data-retry]").click();
  await flushMicrotasks();
  assert.ok(doc.getElementById("drawer-body").innerHTML.includes("暂无治理审计记录"));

  // Open ch1 drawer: only ch1 (escaped), NOT ch10
  auditBtn1.click();
  await flushMicrotasks();
  const drawerHtml = doc.getElementById("drawer-body").innerHTML;
  assert.ok(drawerHtml.includes("chatId=ch1;"));
  assert.ok(!drawerHtml.includes("chatId=ch10;"));
  assert.ok(drawerHtml.includes("&lt;script&gt;x&lt;/script&gt;"));
  assert.ok(!drawerHtml.includes("<script>x</script>"));

  doc.getElementById("ch-audit-open-full").click();
  assert.equal(doc.getElementById("drawer-overlay").classList.contains("hidden"), true);
  assert.equal(JSON.stringify(openedAudits), JSON.stringify([{ action: "CHANNEL_GOV_UPDATED", q: "ch1" }]));

  // 8. Danger confirm defaults focus to cancel
  window.Admin.showConfirm("危险操作", "确认？", "danger", () => {});
  flushTimers();
  assert.equal(doc.activeElement, doc.getElementById("modal-cancel"));
  doc.dispatch("keydown", { key: "Escape" });

  // 9. Dismissing feedback returns focus to search box
  doc.getElementById("ch-gov-feedback-close").click();
  assert.equal(doc.getElementById("ch-gov-feedback"), null);
  assert.equal(doc.activeElement, doc.getElementById("ch-gov-q"));

  // 10. Restore BANNED -> PUBLIC clears governance reason and announces cleared note
  listPayload = Object.assign({}, listPayload, {
    channels: [
      Object.assign({}, listPayload.channels[0], {
        visibility: "BANNED",
        effectivePublic: false,
        reason: "spam wave",
        updatedAt: 1700000001234,
        updatedBy: "admin-1"
      })
    ]
  });
  await render();
  doc.querySelector('[data-ch-govern="ch1"]').click();
  flushTimers();
  doc.getElementById("modal-field-state").value = "PUBLIC";
  doc.getElementById("modal-field-reason").value = "";
  doc.getElementById("modal-confirm").click();
  await flushMicrotasks(12);
  await pendingRender;
  flushTimers();
  const restoreFeedback = doc.getElementById("ch-gov-feedback");
  assert.ok(restoreFeedback.textContent.includes("已封禁 → 公开"));
  assert.ok(restoreFeedback.textContent.includes("已清除当前治理原因"));

  process.stdout.write("Admin channel governance UI tests passed\n");
}

main().catch(err => {
  console.error(err);
  process.exit(1);
});
