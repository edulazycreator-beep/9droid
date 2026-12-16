"""Penjaga anti-kedip layar chat (lihat kasus video 6 Des 2026).

Kedipan terjadi saat daftar chat "lompat ke item" (scrollToItem) tiap baris baru sambil tiap pesan memakai
animasi fade-in: semua pesan dianggap baru muncul lalu memudar dari hitam. Skrip ini gagal bila pola itu kembali.
"""
import re
import sys
from pathlib import Path

src = Path("app/src/main/java/com/ninedroid/app/ui/screens/chat/ChatScreen.kt").read_text(encoding="utf-8")
errors = []

for m in re.finditer(r"animateItem\(([^)]*)\)", src):
    args = m.group(1)
    if "fadeInSpec = null" not in args:
        line = src.count("\n", 0, m.start()) + 1
        errors.append(f"baris {line}: animateItem tanpa fadeInSpec = null (pesan bisa memudar/berkedip)")

follow = re.search(r"snapshotFlow \{ follow.*?\n(.*?)\n", src, re.S)
if not follow:
    errors.append("logika ikuti-ujung (snapshotFlow { follow … }) tidak ditemukan")
elif re.search(r"scrollToItem|animateScrollToItem", follow.group(0) + follow.group(1)):
    errors.append("gulir ikuti-ujung memakai scrollToItem — pakai scrollBy (stickToEnd) supaya tidak berkedip")

if "LinearProgressIndicator" in src:
    errors.append("bilah progres linear kembali di layar chat (sumber 'refresh linear')")

if errors:
    print("Pemeriksaan anti-kedip GAGAL:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("Anti-kedip OK")
