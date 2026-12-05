#!/usr/bin/env python3
"""Unduh aset desain bebas-lisensi untuk agent 9droid (data saja — SVG, font, palet; tidak ada program yang dijalankan).

  ikon UI : Lucide (ISC), Tabler (MIT), Material Symbols (Apache-2.0)
  font    : Inter, Plus Jakarta Sans, Poppins, Nunito, DM Sans, Space Grotesk, JetBrains Mono (OFL) — file TTF
  palet   : Open Color (MIT), Radix Colors (MIT)

Pemakaian: python3 fetch_assets.py /srv/9runner/assets   (aman diulang; dilewati bila revisi sama)
"""
import io
import json
import re
import shutil
import sys
import tarfile
import urllib.request
from pathlib import Path

REV = "1"
REG = "https://registry.npmjs.org/"
ICONS = {"lucide": "lucide-static", "tabler": "@tabler/icons", "material": "@material-symbols/svg-400"}
FONTS = {"Inter": "inter", "Plus Jakarta Sans": "plus-jakarta-sans", "Poppins": "poppins", "Nunito": "nunito",
         "DM Sans": "dm-sans", "Space Grotesk": "space-grotesk", "JetBrains Mono": "jetbrains-mono"}
WEIGHTS = ("400Regular", "500Medium", "600SemiBold", "700Bold", "800ExtraBold")


def get(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "9droid-runner"})
    with urllib.request.urlopen(req, timeout=180) as r:
        return r.read()


def tarball(pkg: str) -> tarfile.TarFile:
    meta = json.loads(get(REG + pkg.replace("/", "%2F") + "/latest"))
    return tarfile.open(fileobj=io.BytesIO(get(meta["dist"]["tarball"])), mode="r:gz"), meta["version"]


def members(tf, prefix: str, suffix: str):
    for m in tf.getmembers():
        if m.isfile() and m.name.startswith(prefix) and m.name.endswith(suffix) and ".." not in m.name:
            yield m


def save(tf, m, dest: Path):
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_bytes(tf.extractfile(m).read())


def main(root: Path) -> None:
    root.mkdir(parents=True, exist_ok=True)
    rev = root / ".rev"
    if rev.exists() and rev.read_text().strip() == REV:
        print("aset sudah terbaru")
        return
    tmp = root.with_name(root.name + ".tmp")
    shutil.rmtree(tmp, ignore_errors=True)
    tmp.mkdir(parents=True)
    index, licenses = [], []

    # --- Ikon
    tf, v = tarball(ICONS["lucide"])
    tags = json.loads(tf.extractfile("package/tags.json").read()) if "package/tags.json" in tf.getnames() else {}
    for m in members(tf, "package/icons/", ".svg"):
        name = Path(m.name).stem
        save(tf, m, tmp / "icons/lucide" / f"{name}.svg")
        index.append({"lib": "lucide", "style": "outline", "name": name, "tags": tags.get(name, [])})
    licenses.append(f"Lucide {v} — ISC — https://lucide.dev")

    tf, v = tarball(ICONS["tabler"])
    meta = json.loads(tf.extractfile("package/icons.json").read()) if "package/icons.json" in tf.getnames() else {}
    for style in ("outline", "filled"):
        for m in members(tf, f"package/icons/{style}/", ".svg"):
            name = Path(m.name).stem
            save(tf, m, tmp / f"icons/tabler/{style}" / f"{name}.svg")
            info = meta.get(name, {}) if isinstance(meta, dict) else {}
            t = info.get("tags", []) if isinstance(info, dict) else []
            index.append({"lib": "tabler", "style": style, "name": name, "tags": [str(x) for x in t][:12],
                          "cat": info.get("category", "") if isinstance(info, dict) else ""})
    licenses.append(f"Tabler Icons {v} — MIT — https://tabler.io/icons")

    tf, v = tarball(ICONS["material"])
    for style in ("outlined", "rounded"):
        for m in members(tf, f"package/{style}/", ".svg"):
            name = Path(m.name).stem
            save(tf, m, tmp / f"icons/material/{style}" / f"{name}.svg")
            if not name.endswith("-fill"):
                index.append({"lib": "material", "style": style, "name": name, "tags": name.replace("_", " ").split()})
    licenses.append(f"Material Symbols {v} — Apache-2.0 — https://fonts.google.com/icons")
    (tmp / "icons/index.json").write_text(json.dumps(index, separators=(",", ":")))

    # --- Font (TTF, bisa dipakai di Android res/font, web, dan render ikon)
    for family, slug in FONTS.items():
        tf, v = tarball(f"@expo-google-fonts/{slug}")
        n = 0
        for m in members(tf, "package/", ".ttf"):
            folder = m.name.split("/")[1]
            if folder in WEIGHTS:
                w = folder[3:]
                save(tf, m, tmp / "fonts" / family.replace(" ", "") / f"{family.replace(' ', '')}-{w}.ttf")
                n += 1
        licenses.append(f"{family} ({n} ketebalan) — SIL Open Font License 1.1 — Google Fonts")

    # --- Palet warna
    tf, v = tarball("open-color")
    for m in members(tf, "package/", "open-color.json"):
        save(tf, m, tmp / "palettes/open-color.json")
    licenses.append(f"Open Color {v} — MIT — https://yeun.github.io/open-color")
    tf, v = tarball("@radix-ui/colors")
    radix = {}
    for m in members(tf, "package/", ".css"):
        name = Path(m.name).stem
        if name.endswith("-alpha") or "-p3" in name:
            continue
        css = tf.extractfile(m).read().decode()
        vals = re.findall(r"--([a-z]+)-(\d+):\s*(#[0-9a-fA-F]{6})", css)
        if vals:
            radix[name] = [c for _, _, c in sorted(vals, key=lambda x: int(x[1]))]
    (tmp / "palettes/radix.json").write_text(json.dumps(radix, indent=0))
    licenses.append(f"Radix Colors {v} — MIT — https://www.radix-ui.com/colors")

    (tmp / "LICENSES.md").write_text("# Aset desain bebas lisensi\n\n" + "\n".join(f"- {x}" for x in licenses) + "\n")
    (tmp / ".rev").write_text(REV)
    # Font yang diunduh sesuai permintaan (di luar daftar bawaan) dipertahankan.
    old_fonts = root / "fonts"
    if old_fonts.is_dir():
        for d in old_fonts.iterdir():
            if d.is_dir() and not (tmp / "fonts" / d.name).exists():
                shutil.copytree(d, tmp / "fonts" / d.name)
    shutil.rmtree(root, ignore_errors=True)
    tmp.rename(root)
    print(f"aset siap: {len(index)} ikon, {len(FONTS)} keluarga font, 2 palet")


if __name__ == "__main__":
    main(Path(sys.argv[1] if len(sys.argv) > 1 else "/srv/9runner/assets"))
