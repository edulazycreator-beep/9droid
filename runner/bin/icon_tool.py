#!/usr/bin/env python3
"""Generator aset 9droid (berjalan di container: Python + Pillow + Chromium/Playwright + potrace).

Dipanggil runner: python3 icon_tool.py /work/.9droid-tmp/job.json  → mencetak satu baris JSON hasil.
Aksi:
  build     ikon aplikasi Android dari SVG (lapisan adaptif + legacy + Play Store + lembar pratinjau + pemeriksaan)
  concepts  2–4 konsep ikon → lembar perbandingan + gambar kecil tiap konsep
  sheet     lembar kontak ikon UI (SVG) supaya bisa dilihat
  vectorize gambar bitmap → SVG (potrace, 1–6 warna)
  board     papan brand kit (palet, font, contoh komponen)
  render    SVG → PNG
"""
import base64
import io
import json
import math
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont, ImageOps, ImageStat

DENS = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}
M = 1024  # ukuran render induk (layer 108dp)
INK = (243, 243, 245)
BG = (20, 20, 24)
ASSETS = Path("/opt/9r-assets")


# ----------------------------------------------------------------------------- util
def font_path(family, weight="Regular"):
    """TTF dari aset (nama keluarga tidak peka huruf besar/kecil & spasi); ketebalan terdekat bila tidak ada."""
    root = ASSETS / "fonts"
    key = re.sub(r"[^a-z0-9]", "", str(family).lower())
    d = next((x for x in root.iterdir() if x.is_dir() and x.name.lower() == key), None) if root.is_dir() else None
    if d is None:
        return None
    order = ["Regular", "Medium", "SemiBold", "Bold", "ExtraBold", "Black", "Light"]
    want = [weight] + ([w for w in ("SemiBold", "Bold", "Medium", "ExtraBold") if w != weight] if weight in ("SemiBold", "Bold", "ExtraBold", "Black") else order)
    for w in want:
        f = d / f"{d.name}-{w}.ttf"
        if f.exists():
            return f
    fs = sorted(d.glob("*.ttf"))
    return fs[0] if fs else None


def font(size, weight="SemiBold", family="Inter"):
    fp = font_path(family, weight)
    for p in ((fp,) if fp else ()) + (ASSETS / "fonts" / "Inter" / f"Inter-{weight}.ttf",
              Path("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf" if weight in ("SemiBold", "Bold") else
                   "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf")):
        if p.exists():
            return ImageFont.truetype(str(p), size)
    return ImageFont.load_default()


def setup_fonts():
    """Font aset dipasang untuk Chromium (SVG boleh memakai font-family: Inter, Poppins, …)."""
    src = ASSETS / "fonts"
    dst = Path.home() / ".local/share/fonts/9r"
    if src.is_dir() and not dst.exists():
        dst.parent.mkdir(parents=True, exist_ok=True)
        try:
            dst.symlink_to(src)
            subprocess.run(["fc-cache", "-f"], capture_output=True, timeout=60)
        except OSError:
            pass


def hex_rgb(h, default=(255, 255, 255)):
    h = str(h or "").strip().lstrip("#")
    if len(h) == 3:
        h = "".join(c * 2 for c in h)
    try:
        return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))
    except ValueError:
        return default


def lum(rgb):
    c = [v / 255 for v in rgb[:3]]
    c = [v / 12.92 if v <= 0.03928 else ((v + 0.055) / 1.055) ** 2.4 for v in c]
    return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]


def contrast(a, b):
    x, y = sorted([lum(a), lum(b)], reverse=True)
    return (x + 0.05) / (y + 0.05)


def b64png(img, size=None):
    if size:
        img = img.resize((size, size), Image.LANCZOS)
    buf = io.BytesIO()
    img.save(buf, "PNG", optimize=True)
    return base64.b64encode(buf.getvalue()).decode()


def is_svg(s):
    return isinstance(s, str) and "<svg" in s[:2000].lower()


def clean_svg(svg):
    svg = re.sub(r"<\?xml[^>]*\?>|<!DOCTYPE[^>]*>", "", svg).strip()
    m = re.search(r"<svg\b[^>]*>", svg, re.I)
    if m and "viewbox" not in m.group(0).lower():
        w = re.search(r'\bwidth="([\d.]+)', m.group(0))
        h = re.search(r'\bheight="([\d.]+)', m.group(0))
        if w and h:
            svg = svg.replace(m.group(0), m.group(0)[:-1] + f' viewBox="0 0 {w.group(1)} {h.group(1)}">', 1)
    return svg


# ----------------------------------------------------------------------------- render (Chromium)
class Renderer:
    def __init__(self):
        from playwright.sync_api import sync_playwright
        setup_fonts()
        self.pw = sync_playwright().start()
        self.browser = self.pw.chromium.launch(args=["--no-sandbox", "--disable-gpu"])
        self.page = self.browser.new_page()

    def svg(self, svg, size=M, color="#000000"):
        svg = clean_svg(svg)
        self.page.set_viewport_size({"width": size, "height": size})
        self.page.set_content(f"""<html><head><style>html,body{{margin:0;padding:0;background:transparent;overflow:hidden;color:{color}}}
#w{{width:{size}px;height:{size}px}}#w>svg{{width:100%;height:100%;display:block}}</style></head><body><div id=w>{svg}</div></body></html>""")
        self.page.evaluate("document.fonts.ready")
        png = self.page.screenshot(clip={"x": 0, "y": 0, "width": size, "height": size}, omit_background=True)
        return Image.open(io.BytesIO(png)).convert("RGBA")

    def html(self, html, width, height=None):
        self.page.set_viewport_size({"width": width, "height": height or 600})
        self.page.set_content(html)
        self.page.evaluate("document.fonts.ready")
        png = self.page.screenshot(full_page=height is None)
        return Image.open(io.BytesIO(png)).convert("RGB")

    def close(self):
        try:
            self.browser.close()
            self.pw.stop()
        except Exception:
            pass


_R = None


def R():
    global _R
    if _R is None:
        _R = Renderer()
    return _R


def layer(src, size=M, fallback=None):
    """SVG (string) atau warna hex → gambar RGBA ukuran size."""
    if is_svg(src):
        return R().svg(src, size)
    if isinstance(src, str) and src.strip().startswith("#"):
        return Image.new("RGBA", (size, size), hex_rgb(src) + (255,))
    return fallback if fallback is not None else Image.new("RGBA", (size, size), (0, 0, 0, 0))


# ----------------------------------------------------------------------------- bentuk launcher
def mask(shape, s):
    m = Image.new("L", (s * 4, s * 4), 0)
    d = ImageDraw.Draw(m)
    S = s * 4
    if shape == "lingkaran":
        d.ellipse([0, 0, S - 1, S - 1], fill=255)
    elif shape == "squircle":
        pts = []
        for i in range(720):
            t = i / 720 * 2 * math.pi
            c, sn = math.cos(t), math.sin(t)
            x = abs(c) ** (2 / 4.5) * (1 if c >= 0 else -1)
            y = abs(sn) ** (2 / 4.5) * (1 if sn >= 0 else -1)
            pts.append((S / 2 + x * S / 2, S / 2 + y * S / 2))
        d.polygon(pts, fill=255)
    elif shape == "tetes":
        d.rounded_rectangle([0, 0, S - 1, S - 1], radius=S // 2, fill=255)
        d.rectangle([S // 2, S // 2, S - 1, S - 1], fill=255)
        d.rounded_rectangle([S // 2, S // 2, S - 1, S - 1], radius=S // 9, fill=255)
    else:  # kotak membulat
        d.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.22), fill=255)
    return m.resize((s, s), Image.LANCZOS)


def visible(full):
    """Area tampak ikon adaptif = 72dp tengah dari kanvas 108dp."""
    s = full.size[0]
    a = int(s * 18 / 108)
    return full.crop((a, a, s - a, s - a))


def shaped(full, shape, size):
    v = visible(full).resize((size, size), Image.LANCZOS)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(v, (0, 0), mask(shape, size))
    return out


def wallpaper(w, h, dark):
    img = Image.new("RGB", (w, h))
    d = ImageDraw.Draw(img)
    a, b = ((24, 26, 48), (70, 28, 60)) if dark else ((214, 228, 247), (246, 214, 226))
    for y in range(h):
        t = y / max(1, h - 1)
        d.line([(0, y), (w, y)], fill=tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3)))
    return img


# ----------------------------------------------------------------------------- pemeriksaan (lint)
def lint(fg, bg, full, svg_text=""):
    res = []
    s = fg.size[0]
    alpha = fg.split()[3]
    cx = cy = s / 2
    r_safe = s * 33 / 108
    px = alpha.load()
    tot = out = 0
    sx = sy = 0.0
    step = max(1, s // 256)
    for y in range(0, s, step):
        for x in range(0, s, step):
            a = px[x, y]
            if a > 24:
                tot += 1
                sx += x
                sy += y
                if (x - cx) ** 2 + (y - cy) ** 2 > r_safe ** 2:
                    out += 1
    if tot == 0:
        return [("error", "Lapisan depan kosong — tidak ada bentuk yang terlihat.")], {}
    pct_out = out / tot * 100
    if pct_out > 5:
        res.append(("error", f"{pct_out:.0f}% bentuk keluar zona aman (lingkaran 66dp) — akan terpotong di launcher berbentuk lingkaran."))
    elif pct_out > 0.8:
        res.append(("warn", f"{pct_out:.1f}% bentuk sedikit keluar zona aman — tepi bisa terpotong di sebagian launcher."))
    bbox = alpha.point(lambda a: 255 if a > 24 else 0).getbbox()
    bw = (bbox[2] - bbox[0]) / s * 108 if bbox else 0
    bh = (bbox[3] - bbox[1]) / s * 108 if bbox else 0
    if max(bw, bh) < 30:
        res.append(("warn", f"Simbol kecil ({max(bw, bh):.0f}dp dari 66dp zona aman) — perbesar supaya terbaca di layar utama (ideal 44–60dp)."))
    mx, my = sx / tot, sy / tot
    off = math.hypot(mx - cx, my - cy) / s * 108
    if off > 4:
        res.append(("warn", f"Titik berat simbol bergeser {off:.0f}dp dari tengah — tampak tidak seimbang."))
    # kontras simbol vs latar (rata-rata warna)
    # Kontras: bagian simbol yang cukup kontras terhadap latar di bawahnya (lebih adil untuk simbol berwarna lebih dari satu).
    sm_fg, sm_bg = fg.resize((96, 96), Image.LANCZOS), bg.convert("RGB").resize((96, 96), Image.LANCZOS)
    pf, pb = sm_fg.load(), sm_bg.load()
    ratios = sorted(contrast(pf[x, y][:3], pb[x, y]) for y in range(96) for x in range(96) if pf[x, y][3] > 200)
    cr = ratios[len(ratios) // 2] if ratios else 1.0
    good = sum(1 for r_ in ratios if r_ >= 3) / max(1, len(ratios))
    if good < 0.25:
        res.append(("error", f"Kontras simbol vs latar sangat rendah (median {cr:.1f}:1) — ikon akan tampak pudar."))
    elif good < 0.55:
        res.append(("warn", f"Sebagian besar simbol kurang kontras dengan latar (median {cr:.1f}:1) — usahakan ≥3:1."))
    # detail hilang di ukuran kecil
    v = visible(full).convert("L").resize((192, 192), Image.LANCZOS)
    back = v.resize((48, 48), Image.LANCZOS).resize((192, 192), Image.BICUBIC)
    detail = ImageStat.Stat(ImageChops.difference(v, back)).mean[0]
    if detail > 14:
        res.append(("warn", f"Detail terlalu halus (skor {detail:.0f}) — garis tipis/teks kecil akan hilang di ukuran 48px. Tebalkan garis, kurangi elemen."))
    # jumlah warna
    q = visible(full).convert("RGB").resize((128, 128)).quantize(16)
    counts = sorted(q.getcolors() or [], reverse=True)
    pal = q.getpalette()
    major = []
    for n, i in counts:
        if n / (128 * 128) < 0.03:
            continue
        rgb = tuple(pal[i * 3:i * 3 + 3])
        if all(sum(abs(rgb[k] - m[k]) for k in range(3)) > 60 for m in major):
            major.append(rgb)
    if len(major) > 4:
        res.append(("warn", f"{len(major)} warna dominan — ikon yang kuat biasanya 2–3 warna."))
    if re.search(r"<text\b", svg_text or ""):
        res.append(("warn", "Ada <text> di SVG — teks kecil sulit dibaca di 48px; pakai 1–2 huruf besar saja atau ubah teks jadi path."))
    if re.search(r"<image\b", svg_text or ""):
        res.append(("warn", "SVG memuat gambar bitmap — hasil bisa buram; gambar ulang sebagai vektor."))
    cover = tot * step * step / (math.pi * r_safe ** 2) * 100
    if cover > 85:
        res.append(("warn", "Simbol hampir memenuhi zona aman — versi monokrom (ikon bertema) akan jadi blok polos."))
    if not res:
        res.append(("ok", "Lolos semua pemeriksaan: zona aman, ukuran, keseimbangan, kontras, detail di 48px, jumlah warna."))
    return res, {"keluar_zona_%": round(pct_out, 1), "ukuran_dp": round(max(bw, bh)), "geser_dp": round(off, 1),
                 "kontras": round(cr, 1), "detail": round(detail, 1), "warna": len(major)}


# ----------------------------------------------------------------------------- lembar pratinjau
def preview_sheet(full, mono, lints, title):
    W, H = 1400, 1000
    img = Image.new("RGB", (W, H), BG)
    d = ImageDraw.Draw(img)
    f1, f2, f3 = font(30, "Bold"), font(20), font(16, "Regular")
    d.text((40, 28), title, font=f1, fill=INK)
    d.text((40, 70), "Pratinjau ikon — bentuk launcher, ukuran kecil, ikon bertema, zona aman", font=f3, fill=(150, 150, 160))
    # 1. bentuk di wallpaper terang & gelap
    shapes = ["lingkaran", "squircle", "kotak", "tetes"]
    for k, dark in enumerate((False, True)):
        x0 = 40 + k * 670
        wp = wallpaper(640, 250, dark)
        img.paste(wp, (x0, 110))
        for i, sh in enumerate(shapes):
            ic = shaped(full, sh, 120)
            img.paste(ic, (x0 + 30 + i * 152, 140), ic)
            d.text((x0 + 30 + i * 152 + 60, 272), sh, font=f3, fill=(255, 255, 255) if dark else (30, 30, 40), anchor="mt")
        d.text((x0 + 12, 330), "wallpaper gelap" if dark else "wallpaper terang", font=f3, fill=(255, 255, 255) if dark else (30, 30, 40))
    # 2. ukuran asli kecil
    y = 400
    d.text((40, y), "Ukuran sebenarnya (48 · 36 · 24 px) dan 48px diperbesar 4×", font=f2, fill=INK)
    for k, dark in enumerate((False, True)):
        bx = 40 + k * 330
        img.paste(wallpaper(300, 110, dark), (bx, y + 40))
        xx = bx + 24
        for sz in (48, 36, 24):
            ic = shaped(full, "squircle", sz)
            img.paste(ic, (xx, y + 40 + (110 - sz) // 2), ic)
            xx += sz + 30
    small = shaped(full, "squircle", 48).resize((192, 192), Image.NEAREST)
    img.paste(Image.new("RGB", (212, 212), (40, 40, 48)), (720, y + 30))
    img.paste(small, (730, y + 40), small)
    # Play Store
    play = visible(full).resize((150, 150), Image.LANCZOS)
    pm = Image.new("L", (150, 150), 0)
    ImageDraw.Draw(pm).rounded_rectangle([0, 0, 149, 149], radius=30, fill=255)
    img.paste(play, (990, y + 40), pm)
    d.text((1065, y + 200), "Play Store 512", font=f3, fill=(150, 150, 160), anchor="mt")
    # 3. ikon bertema (monokrom)
    y = 680
    d.text((40, y), "Ikon bertema Android 13+ (monokrom)", font=f2, fill=INK)
    for k, (bgc, tint) in enumerate((((232, 222, 248), (58, 46, 92)), ((43, 41, 48), (208, 188, 255)))):
        bx = 40 + k * 170
        base = Image.new("RGBA", (1024, 1024), bgc + (255,))
        tinted = Image.new("RGBA", (1024, 1024), tint + (255,))
        base.paste(tinted, (0, 0), mono.split()[3])
        ic = shaped(base, "lingkaran", 120)
        img.paste(ic, (bx + 10, y + 50), ic)
    # 4. zona aman
    dbg = full.resize((240, 240), Image.LANCZOS).convert("RGB")
    dd = ImageDraw.Draw(dbg)
    r = 240 * 33 / 108
    dd.ellipse([120 - r, 120 - r, 120 + r, 120 + r], outline=(60, 220, 120), width=2)
    a = 240 * 18 / 108
    dd.rectangle([a, a, 240 - a, 240 - a], outline=(242, 184, 75), width=2)
    img.paste(dbg, (400, y + 40))
    d.text((400, y + 290), "hijau = zona aman 66dp · kuning = area tampak 72dp", font=f3, fill=(150, 150, 160))
    # 5. hasil pemeriksaan
    d.text((700, y), "Pemeriksaan", font=f2, fill=INK)
    yy = y + 40
    for lvl, msg in lints[:6]:
        col = {"error": (255, 90, 93), "warn": (242, 184, 75), "ok": (60, 207, 122)}[lvl]
        d.ellipse([700, yy + 6, 712, yy + 18], fill=col)
        for line in wrap(msg, 62):
            d.text((722, yy), line, font=f3, fill=(210, 210, 216))
            yy += 22
        yy += 6
    return img


def wrap(t, n):
    out, cur = [], ""
    for w in t.split():
        if len(cur) + len(w) + 1 > n:
            out.append(cur)
            cur = w
        else:
            cur = (cur + " " + w).strip()
    return out + [cur] if cur else out


# ----------------------------------------------------------------------------- build ikon Android
def build(job, root):
    fg_src, bg_src = job.get("foreground"), job.get("background") or "#FFFFFF"
    if not is_svg(fg_src):
        raise ValueError("foreground harus berupa SVG (viewBox 0 0 108 108; simbol di dalam lingkaran tengah berdiameter 66)")
    fg = layer(fg_src)
    bg = layer(bg_src)
    mono = layer(job["monochrome"]) if is_svg(job.get("monochrome")) else None
    if mono is None:
        mono = Image.new("RGBA", fg.size, (255, 255, 255, 0))
        mono.putalpha(fg.split()[3])
    full = Image.alpha_composite(bg, fg)
    lints, metrics = lint(fg, bg, full, fg_src)
    out = root / (job.get("out") or "icon")
    res = out / "res"
    shutil.rmtree(res, ignore_errors=True)
    files = []

    def save(img, rel):
        p = res / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        img.save(p, "PNG", optimize=True)
        files.append(str(p.relative_to(root)))

    bg_color = bg_src.strip() if isinstance(bg_src, str) and bg_src.strip().startswith("#") else None
    for dn, k in DENS.items():
        L = round(108 * k)
        save(fg.resize((L, L), Image.LANCZOS), f"mipmap-{dn}/ic_launcher_foreground.png")
        save(mono.resize((L, L), Image.LANCZOS), f"mipmap-{dn}/ic_launcher_monochrome.png")
        if not bg_color:
            save(bg.resize((L, L), Image.LANCZOS), f"mipmap-{dn}/ic_launcher_background.png")
        n = round(48 * k)
        save(shaped(full, "kotak", n), f"mipmap-{dn}/ic_launcher.png")
        save(shaped(full, "lingkaran", n), f"mipmap-{dn}/ic_launcher_round.png")
    bg_ref = "@color/ic_launcher_background_9r" if bg_color else "@mipmap/ic_launcher_background"
    xml = ('<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
           f'    <background android:drawable="{bg_ref}" />\n    <foreground android:drawable="@mipmap/ic_launcher_foreground" />\n'
           '    <monochrome android:drawable="@mipmap/ic_launcher_monochrome" />\n</adaptive-icon>\n')
    for nm in ("ic_launcher.xml", "ic_launcher_round.xml"):
        p = res / "mipmap-anydpi-v26" / nm
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(xml)
        files.append(str(p.relative_to(root)))
    if bg_color:
        p = res / "values" / "ic_launcher_9r.xml"
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background_9r">{bg_color.upper()}</color>\n</resources>\n')
        files.append(str(p.relative_to(root)))
    play = visible(full).resize((512, 512), Image.LANCZOS).convert("RGB")
    play.save(out / "play_store_512.png", "PNG", optimize=True)
    (out / "foreground.svg").write_text(fg_src)
    if is_svg(bg_src):
        (out / "background.svg").write_text(bg_src)
    sheet = preview_sheet(full, mono, lints, job.get("title") or "Ikon aplikasi")
    sheet.save(out / "preview.png", "PNG", optimize=True)
    installed = None
    if job.get("project"):
        installed = install(root / job["project"], res)
    return {"lint": lints, "metrics": metrics, "files": files, "preview": str((out / "preview.png").relative_to(root)),
            "play": str((out / "play_store_512.png").relative_to(root)), "installed": installed, "bg_color": bg_color}


def install(project, res):
    """Salin ke modul aplikasi. Ikon lama (webp/png/xml dengan nama sama) dihapus supaya tidak 'Duplicate resources'."""
    cands = [project] if project.name == "res" else [project / "app/src/main/res", project / "src/main/res"]
    target = next((c for c in cands if c.is_dir()), None)
    if target is None:
        raise ValueError(f"Folder res Android tidak ditemukan di {project} (cari app/src/main/res)")
    for d in target.glob("mipmap-*"):
        for f in d.glob("ic_launcher*"):
            f.unlink()
    for f in res.rglob("*"):
        if f.is_file():
            dst = target / f.relative_to(res)
            dst.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(f, dst)
    return str(target)


# ----------------------------------------------------------------------------- konsep
def concepts(job, root):
    items = (job.get("concepts") or [])[:4]
    if len(items) < 2:
        raise ValueError("Kirim 2–4 konsep: [{name, foreground, background}]")
    W = 340 * len(items) + 40
    img = Image.new("RGB", (W, 640), BG)
    d = ImageDraw.Draw(img)
    out_dir = root / (job.get("out") or "icon/konsep")
    out_dir.mkdir(parents=True, exist_ok=True)
    result = []
    for i, c in enumerate(items):
        letter = "ABCD"[i]
        fg, bg = layer(c.get("foreground")), layer(c.get("background") or "#FFFFFF")
        full = Image.alpha_composite(bg, fg)
        lints, _ = lint(fg, bg, full, c.get("foreground") or "")
        x = 40 + i * 340
        img.paste(wallpaper(300, 300, i % 2 == 1), (x, 40))
        big = shaped(full, "squircle", 180)
        img.paste(big, (x + 60, 56), big)
        for j, sz in enumerate((48, 32)):
            sm = shaped(full, "squircle", sz)
            img.paste(sm, (x + 96 + j * 70, 262 + (48 - sz) // 2), sm)
        d.text((x, 360), f"{letter} · {c.get('name') or 'Konsep'}", font=font(22, "Bold"), fill=INK)
        yy = 396
        for lvl, msg in lints[:3]:
            col = {"error": (255, 90, 93), "warn": (242, 184, 75), "ok": (60, 207, 122)}[lvl]
            d.ellipse([x, yy + 5, x + 10, yy + 15], fill=col)
            for line in wrap(msg, 34)[:3]:
                d.text((x + 16, yy), line, font=font(14, "Regular"), fill=(200, 200, 206))
                yy += 19
            yy += 4
        pic = shaped(full, "squircle", 256)
        pic.save(out_dir / f"{letter}.png")
        (out_dir / f"{letter}-foreground.svg").write_text(c.get("foreground") or "")
        if is_svg(c.get("background")):
            (out_dir / f"{letter}-background.svg").write_text(c["background"])
        result.append({"id": letter, "name": c.get("name") or f"Konsep {letter}", "img": "data:image/png;base64," + b64png(pic),
                       "issues": [m for lv, m in lints if lv != "ok"][:3]})
    img.save(out_dir / "perbandingan.png", "PNG", optimize=True)
    return {"concepts": result, "preview": str((out_dir / "perbandingan.png").relative_to(root))}


# ----------------------------------------------------------------------------- lembar ikon UI
def sheet(job, root):
    icons = job.get("icons") or []
    cells = "".join(f'<div class=c><div class=i>{clean_svg(Path(p).read_text())}</div><span>{lbl}</span></div>' for p, lbl in icons[:60])
    html = f"""<html><head><style>body{{margin:0;background:#141418;color:#f3f3f5;font:12px Inter,sans-serif;padding:16px}}
.g{{display:grid;grid-template-columns:repeat(6,1fr);gap:14px}}.c{{text-align:center}}.i{{width:56px;height:56px;margin:0 auto 6px}}
.i svg{{width:56px;height:56px}}.i svg:not([fill]){{fill:currentColor}}span{{display:block;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:#b4b4bd}}</style></head>
<body><div class=g>{cells}</div></body></html>"""
    img = R().html(html, 900)
    out = root / (job.get("out") or ".9droid-tmp/ikon-ui.png")
    out.parent.mkdir(parents=True, exist_ok=True)
    img.save(out, "PNG", optimize=True)
    return {"preview": str(out.relative_to(root))}


# ----------------------------------------------------------------------------- vektorisasi (potrace)
def vectorize(job, root):
    if not shutil.which("potrace"):
        raise RuntimeError("potrace belum terpasang di container — jalankan 9runner update")
    src = root / job["path"]
    k = max(1, min(6, int(job.get("colors") or 2)))
    im = Image.open(src).convert("RGBA")
    if max(im.size) > 1200:
        im.thumbnail((1200, 1200), Image.LANCZOS)
    flat = Image.new("RGB", im.size, (255, 255, 255))
    flat.paste(im, mask=im.split()[3])
    flat = flat.filter(ImageFilter.MedianFilter(3))
    q = flat.quantize(k + 1, method=Image.Quantize.MEDIANCUT)
    pal = q.getpalette()
    w, h = im.size
    border = [q.getpixel((x, 0)) for x in range(0, w, 4)] + [q.getpixel((x, h - 1)) for x in range(0, w, 4)] + \
             [q.getpixel((0, y)) for y in range(0, h, 4)] + [q.getpixel((w - 1, y)) for y in range(0, h, 4)]
    bg_idx = max(set(border), key=border.count)
    counts = sorted(q.getcolors(), reverse=True)
    layers = []
    with tempfile.TemporaryDirectory() as td:
        for n, idx in counts:
            if (idx == bg_idx and not job.get("keep_background")) or n < w * h * 0.002:
                continue
            # PIL menulis bit PBM terbalik dari intuisi: warna terpilih = putih di sini = "tinta" bagi potrace.
            m = q.point(lambda v, idx=idx: 255 if v == idx else 0).convert("1")
            pbm, svg = Path(td) / f"{idx}.pbm", Path(td) / f"{idx}.svg"
            m.save(pbm)
            subprocess.run(["potrace", "-s", "--flat", "-t", "6", "-O", "0.4", "-o", str(svg), str(pbm)], check=True, timeout=120)
            txt = svg.read_text()
            g = re.search(r'<g transform="([^"]+)"[^>]*>(.*?)</g>', txt, re.S)
            if g:
                rgb = tuple(pal[idx * 3:idx * 3 + 3])
                layers.append((n, f'<g transform="{g.group(1)}" fill="#{rgb[0]:02x}{rgb[1]:02x}{rgb[2]:02x}" stroke="none">{g.group(2)}</g>'))
    layers.sort(key=lambda x: -x[0])
    out = root / (job.get("out") or str(Path(job["path"]).with_suffix(".svg")))
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}">\n' + "\n".join(l for _, l in layers) + "\n</svg>\n")
    prev = R().svg(out.read_text(), 512)
    pv = root / ".9droid-tmp" / (out.stem + "-vektor.png")
    pv.parent.mkdir(parents=True, exist_ok=True)
    canvas = Image.new("RGBA", (512, 512), (255, 255, 255, 255))
    canvas.alpha_composite(prev)
    canvas.convert("RGB").save(pv)
    return {"svg": str(out.relative_to(root)), "layers": len(layers), "bytes": out.stat().st_size, "preview": str(pv.relative_to(root))}


# ----------------------------------------------------------------------------- papan brand kit
def board(job, root):
    kit = job["kit"]
    W, H = 1400, 900
    img = Image.new("RGB", (W, H), (250, 250, 252))
    d = ImageDraw.Draw(img)
    fh = kit.get("fonts", {}).get("heading", "Inter")
    fb = kit.get("fonts", {}).get("body", "Inter")
    fm = kit.get("fonts", {}).get("mono", "JetBrains Mono")
    d.text((50, 40), kit.get("name", "Brand kit"), font=font(46, "Bold", fh), fill=(20, 20, 24))
    d.text((52, 104), kit.get("desc", ""), font=font(20, "Regular", fb), fill=(90, 90, 100))
    y = 160
    for mode in ("light", "dark"):
        cols = kit.get("colors", {}).get(mode, {})
        d.text((50, y), "Terang" if mode == "light" else "Gelap", font=font(18, "SemiBold", fb), fill=(60, 60, 70))
        x = 50
        for k in ("primary", "secondary", "accent", "background", "surface", "text", "muted", "border", "success", "warning", "error"):
            if k not in cols:
                continue
            rgb = hex_rgb(cols[k])
            d.rounded_rectangle([x, y + 30, x + 108, y + 118], radius=12, fill=rgb, outline=(220, 220, 226))
            fg = (255, 255, 255) if contrast(rgb, (255, 255, 255)) > contrast(rgb, (17, 17, 17)) else (17, 17, 17)
            d.text((x + 8, y + 38), k, font=font(13, "SemiBold", fb), fill=fg)
            d.text((x + 8, y + 96), cols[k].upper(), font=font(12, "Regular", fm), fill=fg)
            x += 116
        y += 150
    # contoh komponen gelap
    cd = kit.get("colors", {}).get("dark", {})
    rad = kit.get("radius", {}).get("md", 12)
    d.rounded_rectangle([50, y + 10, 690, y + 260], radius=rad + 6, fill=hex_rgb(cd.get("background", "#111111")))
    d.rounded_rectangle([80, y + 40, 660, y + 160], radius=rad, fill=hex_rgb(cd.get("surface", "#1c1c22")))
    d.text((104, y + 58), "Judul kartu", font=font(26, "Bold", fh), fill=hex_rgb(cd.get("text", "#ffffff")))
    d.text((104, y + 100), "Teks isi memakai font " + fb, font=font(18, "Regular", fb), fill=hex_rgb(cd.get("muted", "#aaaaaa")))
    d.rounded_rectangle([80, y + 180, 300, y + 236], radius=rad, fill=hex_rgb(cd.get("primary", "#e5383b")))
    d.text((190, y + 208), "Tombol utama", font=font(18, "SemiBold", fb), fill=hex_rgb(cd.get("onPrimary", "#ffffff")), anchor="mm")
    # tipografi
    tx = 740
    d.text((tx, y + 10), f"Judul · {fh}", font=font(34, "Bold", fh), fill=(20, 20, 24))
    d.text((tx, y + 62), f"Isi · {fb} — Cepat, rapi, dan mudah dibaca.", font=font(20, "Regular", fb), fill=(50, 50, 60))
    d.text((tx, y + 100), f"Kode · {fm}  val x = 9", font=font(18, "Regular", fm), fill=(50, 50, 60))
    ic = kit.get("icons", {})
    d.text((tx, y + 150), f"Ikon UI: {ic.get('lib', '-')} ({ic.get('style', '')}) — {ic.get('note', '')}", font=font(16, "Regular", fb), fill=(90, 90, 100))
    ai = kit.get("appIcon", {})
    d.text((tx, y + 180), f"Ikon aplikasi: {ai.get('shape', '')}, {ai.get('style', '')}", font=font(16, "Regular", fb), fill=(90, 90, 100))
    d.text((tx, y + 210), f"Sudut: {kit.get('radius', {})} · garis {kit.get('stroke', 2)}px", font=font(16, "Regular", fb), fill=(90, 90, 100))
    out = root / (job.get("out") or "brand/board.png")
    out.parent.mkdir(parents=True, exist_ok=True)
    img.save(out, "PNG", optimize=True)
    return {"preview": str(out.relative_to(root))}


def fontpairs(job, root):
    pairs = job.get("pairs") or []
    smp = job.get("sample") or {}
    title = smp.get("title") or "Belanja kue favoritmu"
    sub = smp.get("subtitle") or "Diantar hangat dalam 30 menit"
    body = smp.get("body") or ("Kami memanggang setiap pagi dengan bahan pilihan. Pesan sekarang dan nikmati "
                               "promo ongkir gratis untuk pesanan pertamamu.")
    W, H = 1200, 260 * len(pairs) + 40
    img = Image.new("RGB", (W, H), (250, 250, 252))
    d = ImageDraw.Draw(img)
    for i, p in enumerate(pairs):
        y = 20 + i * 260
        d.rounded_rectangle([20, y, W - 20, y + 240], radius=18, fill=(255, 255, 255), outline=(226, 226, 232))
        hf, bf = p.get("heading", "Inter"), p.get("body", "Inter")
        d.text((44, y + 18), f"{'ABCD'[i]} · {hf} + {bf}" + (f"  —  {p['note']}" if p.get("note") else ""), font=font(16, "SemiBold"), fill=(120, 120, 130))
        tf_ = font(46, "Bold", hf)
        d.text((44, y + 48), title, font=tf_, fill=(20, 20, 24))
        bottom = d.textbbox((44, y + 48), title, font=tf_)[3]
        d.text((46, max(y + 112, bottom + 10)), sub, font=font(24, "Medium", bf), fill=(70, 70, 80))
        yy = max(y + 152, bottom + 50)
        for line in wrap(body, 96)[:2]:
            d.text((46, yy), line, font=font(18, "Regular", bf), fill=(90, 90, 100))
            yy += 28
        d.rounded_rectangle([W - 250, y + 160, W - 44, y + 212], radius=12, fill=(20, 20, 24))
        d.text((W - 147, y + 186), "Pesan sekarang", font=font(18, "SemiBold", bf), fill=(255, 255, 255), anchor="mm")
        if not font_path(hf) or not font_path(bf):
            d.text((W - 360, y + 20), "⚠ font belum terpasang", font=font(14, "Regular"), fill=(200, 60, 60))
    out = root / (job.get("out") or ".9droid-tmp/pasangan-font.png")
    out.parent.mkdir(parents=True, exist_ok=True)
    img.save(out, "PNG", optimize=True)
    return {"preview": str(out.relative_to(root))}


LATIN = ("U+0020-007E,U+00A0-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+2000-206F,U+20A8,U+20AC,U+2122,"
         "U+2190-2193,U+2212,U+2215,U+FEFF,U+FFFD")


def subset(job, root):
    try:
        from fontTools import subset as fts
    except ImportError:
        raise RuntimeError("fonttools belum terpasang di container — jalankan 9runner update")
    files = []
    for p in job.get("paths") or []:
        t = root / p
        files += sorted(t.rglob("*.ttf")) + sorted(t.rglob("*.otf")) if t.is_dir() else [t]
    if not files:
        raise ValueError("Tidak ada file .ttf/.otf di path itu")
    text = job.get("text") or ""
    extra = "".join(sorted({c for c in text if ord(c) > 0x7E and not c.isspace()}))[:4000]
    backup = root / ".9droid-tmp" / "font-asli"
    backup.mkdir(parents=True, exist_ok=True)
    out = []
    for f in files:
        before = f.stat().st_size
        bk = backup / f.name
        if not bk.exists():
            shutil.copy2(f, bk)
        src = bk
        opts = fts.Options()
        opts.layout_features = ["kern", "liga", "calt", "ccmp", "locl", "mark", "mkmk", "tnum", "lnum"]
        opts.name_IDs = ["*"]
        opts.notdef_outline = True
        opts.glyph_names = False
        opts.hinting = False
        fnt = fts.load_font(str(src), opts)
        sub = fts.Subsetter(opts)
        uni = []
        for part in LATIN.split(","):
            a_, _, b_ = part[2:].partition("-")
            uni += list(range(int(a_, 16), int(b_ or a_, 16) + 1))
        sub.populate(unicodes=uni, text=extra)
        sub.subset(fnt)
        fts.save_font(fnt, str(f), opts)
        row = {"file": str(f.relative_to(root)), "before": before, "after": f.stat().st_size}
        if job.get("web"):
            opts.flavor = "woff2"
            w2 = f.with_suffix(".woff2")
            fnt2 = fts.load_font(str(f), opts)
            fts.save_font(fnt2, str(w2), opts)
            row["woff2"] = f"{w2.name} {w2.stat().st_size // 1024} KB"
        out.append(row)
    return {"files": out}


def render(job, root):
    img = layer(job["svg"], int(job.get("size") or 512))
    out = root / (job.get("out") or ".9droid-tmp/render.png")
    out.parent.mkdir(parents=True, exist_ok=True)
    img.save(out)
    return {"preview": str(out.relative_to(root))}


def main():
    global ASSETS
    job = json.loads(Path(sys.argv[1]).read_text())
    root = Path(job.get("root") or "/work")
    if job.get("assets"):
        ASSETS = Path(job["assets"])
    fn = {"build": build, "concepts": concepts, "sheet": sheet, "vectorize": vectorize, "board": board, "render": render,
          "fontpairs": fontpairs, "subset": subset}[job.get("action", "build")]
    try:
        out = {"ok": True, **fn(job, root)}
    except Exception as e:  # dilaporkan ke agent apa adanya
        out = {"ok": False, "error": f"{type(e).__name__}: {e}"}
    finally:
        if _R:
            _R.close()
    print(json.dumps(out))


if __name__ == "__main__":
    main()
