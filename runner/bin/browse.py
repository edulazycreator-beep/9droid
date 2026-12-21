#!/usr/bin/env python3
"""Buka halaman web dengan Chromium (Playwright) di dalam container runner.
Argumen: satu JSON. Keluaran: satu JSON di baris terakhir stdout."""
import json
import os
import sys
import time

from playwright.sync_api import sync_playwright

a = json.loads(sys.argv[1])
url = a["url"]
device = a.get("device", "mobile")
wait_ms = int(a.get("wait_ms") or 1200)
full_page = bool(a.get("full_page", False))
steps = a.get("steps") or []
out_dir = a.get("out_dir", "/work/_shots")
want_shot = bool(a.get("screenshot", True))
os.makedirs(out_dir, exist_ok=True)

# File lokal (/work/...): dilayani server HTTP sementara di container — tanpa menerbitkan apa pun.
# Akar server = folder file itu, jadi path absolut seperti /assets/app.js tetap jalan.
if url.startswith("file://"):
    url = url[len("file://"):]
if url.startswith("/"):
    import functools
    import http.server
    import threading
    import urllib.parse
    target = os.path.realpath(url)
    if os.path.isdir(target):
        target = os.path.join(target, "index.html")
    if not os.path.isfile(target):
        print(json.dumps({"error": f"File tidak ada: {url}"}))
        sys.exit(1)

    class _Quiet(http.server.SimpleHTTPRequestHandler):
        def log_message(self, *args):
            pass

    root = os.path.dirname(target)
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(_Quiet, directory=root))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    url = f"http://127.0.0.1:{srv.server_address[1]}/" + urllib.parse.quote(os.path.basename(target))

result = {"url": url, "console_errors": [], "steps": []}
with sync_playwright() as p:
    browser = p.chromium.launch(args=["--no-sandbox", "--disable-dev-shm-usage"])
    if device == "desktop":
        ctx = browser.new_context(viewport={"width": 1366, "height": 860}, locale="id-ID")
    else:
        ctx = browser.new_context(**p.devices["Pixel 7"], locale="id-ID")
    page = ctx.new_page()
    page.on("console", lambda m: result["console_errors"].append(m.text[:300]) if m.type == "error" else None)
    page.on("pageerror", lambda e: result["console_errors"].append(str(e)[:300]))
    try:
        page.goto(url, wait_until="networkidle", timeout=45000)
    except Exception:
        page.goto(url, wait_until="domcontentloaded", timeout=45000)
    for s in steps:
        try:
            if "click" in s:
                page.click(s["click"], timeout=10000)
            elif "click_text" in s:
                page.get_by_text(str(s["click_text"]), exact=False).first.click(timeout=10000)
            elif "select" in s:
                sel, val = s["select"]
                page.select_option(sel, str(val), timeout=10000)
            elif "check" in s:
                page.check(s["check"], timeout=10000)
            elif "hover" in s:
                page.hover(s["hover"], timeout=10000)
            elif "fill" in s:
                sel, val = s["fill"]
                page.fill(sel, str(val), timeout=10000)
            elif "press" in s:
                page.keyboard.press(s["press"])
            elif "wait" in s:
                page.wait_for_timeout(int(s["wait"]))
            elif "goto" in s:
                page.goto(s["goto"], wait_until="domcontentloaded", timeout=45000)
            elif "scroll" in s:
                page.mouse.wheel(0, int(s["scroll"]))
            result["steps"].append(f"ok: {json.dumps(s, ensure_ascii=False)}")
        except Exception as e:  # langkah gagal tidak menghentikan semuanya
            result["steps"].append(f"gagal: {json.dumps(s, ensure_ascii=False)} → {str(e)[:200]}")
    page.wait_for_timeout(wait_ms)
    result["final_url"] = page.url
    try:
        # Ringkasan elemen yang bisa diklik/diisi → agent tahu selector apa yang dipakai di langkah berikutnya.
        result["elements"] = page.evaluate("""() => Array.from(document.querySelectorAll(
            'a,button,input,select,textarea,[role=button],[onclick]')).filter(e => e.offsetParent !== null).slice(0, 60).map(e => {
              const t = (e.innerText || e.value || e.placeholder || e.getAttribute('aria-label') || '').trim().slice(0, 60);
              const id = e.id ? '#' + e.id : (e.name ? e.tagName.toLowerCase() + '[name="' + e.name + '"]' : '');
              return e.tagName.toLowerCase() + (e.type ? ':' + e.type : '') + (id ? ' ' + id : '') + (t ? ' "' + t + '"' : '');
            })""")
    except Exception:
        pass
    result["title"] = page.title()
    try:
        result["text"] = page.inner_text("body")[:20000]
    except Exception:
        result["text"] = ""
    if a.get("audit"):
        # Pemeriksaan desain otomatis: luapan horizontal, teks terpotong, kontras rendah, target sentuh kecil, gambar rusak.
        try:
            result["audit"] = page.evaluate("""() => {
              const out = [], W = window.innerWidth;
              if (document.documentElement.scrollWidth > W + 2) out.push('Halaman melebar ke samping (' + document.documentElement.scrollWidth + 'px > ' + W + 'px)');
              const lum = c => { const m = c.match(/[\\d.]+/g); if (!m) return null; const [r,g,b] = m.slice(0,3).map(v => { v/=255; return v <= .03928 ? v/12.92 : Math.pow((v+.055)/1.055, 2.4); }); return { L: .2126*r+.7152*g+.0722*b, a: m[3] === undefined ? 1 : +m[3] }; };
              const bgOf = el => { for (let e = el; e; e = e.parentElement) { const c = getComputedStyle(e).backgroundColor; const l = lum(c); if (l && l.a > .5) return l.L; if (getComputedStyle(e).backgroundImage !== 'none') return null; } return 1; };
              const name = e => (e.innerText || '').trim().replace(/\\s+/g, ' ').slice(0, 40);
              let low = 0, cut = 0, tiny = 0;
              for (const e of document.querySelectorAll('body *')) {
                const r = e.getBoundingClientRect(); if (!r.width || !r.height) continue;
                const cs = getComputedStyle(e);
                const own = [...e.childNodes].some(n => n.nodeType === 3 && n.textContent.trim());
                if (own && low < 4) { const f = lum(cs.color), b = bgOf(e); if (f && b !== null) { const ratio = (Math.max(f.L, b) + .05) / (Math.min(f.L, b) + .05); const big = parseFloat(cs.fontSize) >= 24 || (parseFloat(cs.fontSize) >= 18.6 && +cs.fontWeight >= 700); if (ratio < (big ? 3 : 4.5)) { low++; out.push('Kontras rendah ' + ratio.toFixed(1) + ':1 pada "' + name(e) + '"'); } } }
                if (own && cut < 4 && (e.scrollWidth > e.clientWidth + 2) && cs.overflow !== 'visible' && cs.overflowX !== 'auto' && cs.overflowX !== 'scroll') { cut++; out.push('Teks terpotong: "' + name(e) + '"'); }
                if (r.right > W + 2 && cs.position !== 'fixed' && cut < 6) { cut++; out.push('Elemen keluar layar: <' + e.tagName.toLowerCase() + '> "' + name(e) + '"'); }
                if (tiny < 4 && W < 600 && e.matches('a,button,[role=button],input,select') && (r.height < 36 || r.width < 36)) { tiny++; out.push('Target sentuh kecil (' + Math.round(r.width) + '×' + Math.round(r.height) + '): "' + (name(e) || e.tagName.toLowerCase()) + '"'); }
              }
              for (const im of document.images) if (im.complete && !im.naturalWidth) out.push('Gambar gagal dimuat: ' + (im.getAttribute('src') || '').slice(0, 60));
              return out.slice(0, 16);
            }""")
        except Exception as e:
            result["audit"] = ["Audit gagal: " + str(e)[:120]]
    if want_shot:
        stamp = time.strftime("%Y%m%d-%H%M%S") + "-" + str(int(time.time() * 1000) % 1000)
        full = f"{out_dir}/{stamp}-{device}.png"
        page.screenshot(path=full, full_page=full_page)
        result["screenshot"] = full
        # Versi kecil untuk dilihat model (viewport saja, JPEG).
        small = f"{out_dir}/{stamp}-{device}-preview.jpg"
        if a.get("preview_full"):
            # Desain: pratinjau setinggi halaman (maks. 2400px) supaya bagian bawah ikut diperiksa.
            h = min(page.evaluate("document.documentElement.scrollHeight"), 2400)
            vw = page.viewport_size["width"] if page.viewport_size else 412
            page.screenshot(path=small, full_page=True, type="jpeg", quality=62, clip={"x": 0, "y": 0, "width": vw, "height": h})
        else:
            page.screenshot(path=small, full_page=False, type="jpeg", quality=70)
        result["preview"] = small
    browser.close()
print(json.dumps(result, ensure_ascii=False))
