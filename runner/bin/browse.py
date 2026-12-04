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
    if want_shot:
        stamp = time.strftime("%Y%m%d-%H%M%S")
        full = f"{out_dir}/{stamp}-{device}.png"
        page.screenshot(path=full, full_page=full_page)
        result["screenshot"] = full
        # Versi kecil untuk dilihat model (viewport saja, JPEG).
        small = f"{out_dir}/{stamp}-{device}-preview.jpg"
        page.screenshot(path=small, full_page=False, type="jpeg", quality=70)
        result["preview"] = small
    browser.close()
print(json.dumps(result, ensure_ascii=False))
