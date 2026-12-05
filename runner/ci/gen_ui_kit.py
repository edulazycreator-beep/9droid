#!/usr/bin/env python3
"""CI: hasilkan komponen & template layar ui_kit (brand 9droid) lalu salin ke modul aplikasi 9droid
supaya ikut dikompilasi Gradle — memastikan template yang dipakai agent benar-benar terkompilasi.

  python3 runner/ci/gen_ui_kit.py <repo_root>
"""
import importlib.util
import io
import json
import os
import shutil
import sys
import tarfile
import tempfile
import urllib.request
from pathlib import Path

repo = Path(sys.argv[1]).resolve()
tmp = Path(tempfile.mkdtemp())
os.environ.update(RUNNER_DATA=str(tmp / "data"), RUNNER_NO_DOCKER="1", RUNNER_TOKEN="ci", RUNNER_PORT="0")
spec = importlib.util.spec_from_file_location("srv", repo / "runner" / "server.py")
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)

# Ikon: cukup Lucide (pustaka brand 9droid) + Tabler & Material untuk menguji ketiga gaya.
def npm(pkg):
    meta = json.loads(urllib.request.urlopen(f"https://registry.npmjs.org/{pkg.replace('/', '%2F')}/latest", timeout=60).read())
    return tarfile.open(fileobj=io.BytesIO(urllib.request.urlopen(meta["dist"]["tarball"], timeout=180).read()), mode="r:gz")

icons = m.ASSETS_DIR / "icons"
for pkg, prefix, dest in (("lucide-static", "package/icons/", "lucide"), ("@tabler/icons", "package/icons/outline/", "tabler/outline"),
                          ("@material-symbols/svg-400", "package/rounded/", "material/rounded")):
    tf = npm(pkg)
    for mem in tf.getmembers():
        if mem.isfile() and mem.name.startswith(prefix) and mem.name.endswith(".svg") and "/" not in mem.name[len(prefix):]:
            out = icons / dest / Path(mem.name).name
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_bytes(tf.extractfile(mem).read())

ok = True
for kit, sub in (("9droid", "tplcheck"), ("material-baseline", "tplcheck2"), ("fintech", "tplcheck3")):
    ws = f"ci-{sub}"
    base = m.ws_path(ws)
    app = base / "proj" / "app"
    (app / "src/main/res/values").mkdir(parents=True, exist_ok=True)
    (app / "build.gradle.kts").write_text(f'android {{ namespace = "com.ninedroid.app.{sub}" }}')
    (app / "src/main/AndroidManifest.xml").write_text("<manifest/>")
    print(m.tool_brand_kit({"workspace": ws, "action": "apply", "id": kit, "project": "proj"})["text"][:160])
    print(m.tool_ui_kit({"workspace": ws, "action": "screens", "project": "proj", "names": ["all"]})[:120])
    src = app / "src/main/java/com/ninedroid/app" / sub
    th = src / "ui/theme/BrandTheme.kt"
    th.write_text(th.read_text().replace(f"import com.ninedroid.app.{sub}.R", "import com.ninedroid.app.R"))
    dst = repo / "app/src/main/java/com/ninedroid/app" / sub
    shutil.rmtree(dst, ignore_errors=True)
    shutil.copytree(src, dst)
    fdir = repo / "app/src/main/res/font"
    fdir.mkdir(parents=True, exist_ok=True)
    for f in (app / "src/main/res/font").glob("*.ttf"):
        shutil.copy2(f, fdir / f.name)
print("template siap dikompilasi")
