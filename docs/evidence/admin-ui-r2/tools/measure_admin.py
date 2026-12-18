#!/usr/bin/env python3
"""Capture and measure the Maodouchat admin console in a real Chromium browser."""

import argparse
import json
import re
import sys
from pathlib import Path

from playwright.sync_api import sync_playwright


BASE = "http://127.0.0.1:18080"
WIDTHS = (390, 768, 1440)
VIEWPORTS = {390: (390, 844), 768: (768, 1024), 1440: (1440, 900)}


def contrast(rgb1, rgb2):
    def channel(v):
        v = v / 255
        return v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4

    def lum(rgb):
        r, g, b = rgb
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)

    a, b = lum(rgb1), lum(rgb2)
    return (max(a, b) + 0.05) / (min(a, b) + 0.05)


def parse_rgb(value):
    nums = [int(float(x)) for x in re.findall(r"[\d.]+", value)[:3]]
    return tuple(nums) if len(nums) == 3 else (0, 0, 0)


def effective_background(loc):
    return loc.evaluate(
        """el => {
          let n = el;
          while (n) {
            const bg = getComputedStyle(n).backgroundColor;
            if (bg && bg !== 'rgba(0, 0, 0, 0)' && bg !== 'transparent') return bg;
            n = n.parentElement;
          }
          return getComputedStyle(document.body).backgroundColor;
        }"""
    )


def login(page):
    page.goto(BASE + "/admin", wait_until="networkidle")
    page.fill("#email", "alex@example.com")
    page.fill("#password", "password123")
    page.click("#login-form button[type=submit]")
    page.wait_for_selector("#app:not(.hidden)", timeout=15000)
    page.wait_for_timeout(1200)


def measure_page(page, width, theme, route, label):
    page.evaluate(
        """([theme, route]) => {
          localStorage.setItem('admin-theme', theme);
          localStorage.setItem('admin-accent', 'indigo');
          localStorage.setItem('admin-density', 'cozy');
          location.hash = route;
          if (document.documentElement.getAttribute('data-theme') !== theme) {
            document.documentElement.setAttribute('data-theme', theme);
          }
        }""",
        [theme, route],
    )
    page.wait_for_timeout(1300)
    data = page.evaluate(
        """() => {
          const doc = document.documentElement;
          const vw = window.innerWidth;
          const overflow = [];
          document.querySelectorAll('body *').forEach(el => {
            const r = el.getBoundingClientRect();
            if (r.width > 0 && (r.right > vw + 0.5 || r.left < -0.5)) {
              const s = getComputedStyle(el);
              if (s.position === 'fixed' && (s.transform !== 'none' || s.opacity === '0')) return;
              overflow.push({
                tag: el.tagName.toLowerCase(),
                id: el.id || '',
                cls: typeof el.className === 'string' ? el.className.slice(0, 90) : '',
                left: Math.round(r.left),
                right: Math.round(r.right),
                width: Math.round(r.width),
                text: (el.textContent || '').trim().slice(0, 60)
              });
            }
          });
          const tables = [...document.querySelectorAll('.table-wrap')].map(w => {
            const table = w.querySelector('table');
            const row = w.querySelector('tbody tr');
            return {
              clientWidth: w.clientWidth,
              scrollWidth: w.scrollWidth,
              innerWidth: table?.scrollWidth || 0,
              tableDisplay: table ? getComputedStyle(table).display : '',
              rowWidth: row ? Math.round(row.getBoundingClientRect().width) : 0,
              minWidth: table ? getComputedStyle(table).minWidth : ''
            };
          });
          const main = document.querySelector('.main-area');
          return {
            innerWidth: vw,
            docScrollWidth: doc.scrollWidth,
            bodyScrollWidth: document.body.scrollWidth,
            overflow: overflow.slice(0, 20),
            overflowCount: overflow.length,
            /* 用于证明 390px 用户表按卡片行渲染：每行第一格是“用户”，
               且 td 的 display 是 grid（而不是 table-cell）。 */
            rowCells: [...document.querySelectorAll('.table tbody tr')].slice(0, 2).map(tr => {
              const td = tr.querySelector('td');
              return {
                cells: tr.children.length,
                firstLabel: td ? td.getAttribute('data-label') : null,
                display: td ? getComputedStyle(td).display : null,
                rowWidth: Math.round(tr.getBoundingClientRect().width)
              };
            }),
            tables,
            sidebarTransform: getComputedStyle(document.querySelector('.sidebar')).transform,
            mainLeft: main ? Math.round(main.getBoundingClientRect().left) : null,
            contentWidth: document.querySelector('.content')?.getBoundingClientRect().width || 0
          };
        }"""
    )
    contrast_samples = page.evaluate(
        """() => {
          const selectors = ['.page-head-copy p', '.card-sub', '.kpi-label', '.kpi-sub',
            '.table th', '.table td .cell-sub', '.muted', '.login-hint', '.sidebar-brand-copy small',
            '.nav-group-label', '.pager-info', '.empty-state p', '.badge-neutral'];
          const out = [];
          for (const sel of selectors) {
            const node = document.querySelector(sel);
            if (!node) continue;
            out.push({selector: sel, color: getComputedStyle(node).color,
              background: getComputedStyle(node).backgroundColor,
              text: (node.textContent || '').trim().slice(0, 40)});
          }
          return out;
        }"""
    )
    for item in contrast_samples:
        node = page.locator(item["selector"]).first
        bg = effective_background(node)
        item["effectiveBackground"] = bg
        item["ratio"] = round(contrast(parse_rgb(item["color"]), parse_rgb(bg)), 2)

    page.screenshot(
        path=str(OUT / f"{label}-{theme}-{width}.png"),
        full_page=True,
        animations="disabled",
    )
    data["width"] = width
    data["theme"] = theme
    data["route"] = route
    data["contrast"] = contrast_samples
    return data


def main():
    global OUT
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", required=True)
    args = parser.parse_args()
    OUT = Path(args.out)
    OUT.mkdir(parents=True, exist_ok=True)
    results = {"browser": "Chromium (Playwright)", "base": BASE, "runs": []}

    with sync_playwright() as p:
        browser = p.chromium.launch(headless=True)
        context = browser.new_context(
            viewport={"width": VIEWPORTS[1440][0], "height": VIEWPORTS[1440][1]}
        )
        page = context.new_page()
        login(page)

        for width in WIDTHS:
            page.set_viewport_size({"width": VIEWPORTS[width][0], "height": VIEWPORTS[width][1]})
            page.wait_for_timeout(400)
            for theme in ("light", "dark"):
                for route, label in (
                    ("#/dashboard", "dashboard"),
                    ("#/users", "users"),
                    ("#/content/posts", "posts"),
                    ("#/system/device", "device"),
                ):
                    if not page.locator("#app:not(.hidden)").count():
                        login(page)
                    results["runs"].append(measure_page(page, width, theme, route, label))

        # Sidebar drawer at 390 and 768.
        for width in (390, 768):
            page.set_viewport_size({"width": VIEWPORTS[width][0], "height": VIEWPORTS[width][1]})
            page.evaluate("location.hash = '#/dashboard'")
            page.wait_for_timeout(500)
            page.click("#menu-toggle")
            page.wait_for_timeout(400)
            open_state = page.evaluate(
                """() => {
                  const s = document.querySelector('.sidebar');
                  const r = s.getBoundingClientRect();
                  return {left: Math.round(r.left), width: Math.round(r.width),
                    open: s.classList.contains('open'),
                    overlay: !document.querySelector('#sidebar-overlay').classList.contains('hidden'),
                    firstFocusable: document.activeElement?.tagName + ':' + (document.activeElement?.id || '')};
                }"""
            )
            results[f"sidebar-{width}"] = open_state
            page.screenshot(path=str(OUT / f"sidebar-{width}.png"), full_page=False)
            page.keyboard.press("Escape")
            page.wait_for_timeout(300)
            results[f"sidebar-{width}-escaped"] = page.evaluate(
                "() => ({open: document.querySelector('.sidebar').classList.contains('open')})"
            )

        # Keyboard focus visibility at 1440.
        page.set_viewport_size({"width": 1440, "height": 900})
        page.evaluate("location.hash = '#/users'")
        page.wait_for_timeout(800)
        page.click("#page-title")
        focus_steps = []
        for _ in range(8):
            page.keyboard.press("Tab")
            focus_steps.append(
                page.evaluate(
                    """() => {
                      const a = document.activeElement;
                      const s = getComputedStyle(a);
                      const r = a.getBoundingClientRect();
                      return {tag: a.tagName.toLowerCase(), id: a.id || '',
                        cls: typeof a.className === 'string' ? a.className.slice(0, 60) : '',
                        outline: s.outline, outlineColor: s.outlineColor,
                        outlineWidth: s.outlineWidth, visible: r.width > 0 && r.height > 0};
                    }"""
                )
            )
        results["focus"] = focus_steps

        # Loading state: intercept dashboard API and leave it pending briefly.
        page.route("**/api/admin/dashboard", lambda route: None)
        page.evaluate("location.hash = '#/dashboard'")
        page.wait_for_timeout(700)
        page.screenshot(path=str(OUT / "state-loading.png"))
        results["loading"] = page.evaluate(
            "() => ({loading: !!document.querySelector('.loading-state, .skeleton'), text: document.querySelector('#content')?.textContent.trim().slice(0,80)})"
        )
        page.unroute("**/api/admin/dashboard")

        # Error state: force a 500 for the dashboard data request.
        page.route(
            "**/api/admin/dashboard",
            lambda route: route.fulfill(status=500, content_type="application/json", body='{"error":"simulated"}'),
        )
        page.evaluate("location.hash = '#/users'")
        page.wait_for_timeout(300)
        page.evaluate("location.hash = '#/dashboard'")
        page.wait_for_timeout(1200)
        page.screenshot(path=str(OUT / "state-error.png"))
        results["error"] = page.evaluate(
            "() => ({banner: !!document.querySelector('.error-banner'), retry: !!document.querySelector('[data-retry]'), text: document.querySelector('#content')?.textContent.trim().slice(0,160)})"
        )
        page.unroute("**/api/admin/dashboard")

        # Empty state: users search with a term that cannot match.
        page.evaluate("location.hash = '#/users'")
        page.wait_for_timeout(1200)
        page.fill("#search-users", "__no_matching_user__")
        page.click("#search-btn-users")
        page.wait_for_timeout(1600)
        page.screenshot(path=str(OUT / "state-empty.png"))
        results["empty"] = page.evaluate(
            "() => ({empty: !!document.querySelector('.empty-state'), text: document.querySelector('#content')?.textContent.trim().slice(0,160)})"
        )

        browser.close()

    (OUT / "measure.json").write_text(json.dumps(results, indent=2, ensure_ascii=False))
    print(json.dumps(results, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
