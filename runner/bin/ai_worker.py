#!/usr/bin/env python3
"""
9droid Runner — worker AI lokal (CPU).

Berjalan di venv terpisah (/opt/9runner-ai) sebagai proses tersendiri yang hanya mendengarkan di 127.0.0.1,
supaya runner tetap ringan. Model dimuat saat pertama dipakai, dilepas setelah menganggur, dan proses keluar
sendiri setelah lama tidak dipakai (runner menyalakannya lagi saat dibutuhkan).

Tugas: search (pencarian makna di folder), remove_bg, denoise, txt2img, hf_download, space_api, space_run.
"""
import json
import os
import pickle
import shutil
import sys
import threading
import time
import traceback
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

PORT = int(sys.argv[sys.argv.index("--port") + 1]) if "--port" in sys.argv else 8792
UNLOAD_AFTER = 600      # lepas model setelah 10 menit menganggur
EXIT_AFTER = 3600       # keluar setelah 1 jam menganggur
EMBED_MODEL = os.environ.get("AI_EMBED_MODEL", "intfloat/multilingual-e5-small")

_models: dict = {}
_heavy = threading.Lock()          # satu tugas berat (gambar/suara) sekaligus
_last = [time.time()]


def _touch():
    _last[0] = time.time()


def _threads():
    try:
        import torch
        torch.set_num_threads(max(2, (os.cpu_count() or 4) - 2))
    except Exception:
        pass


# --------------------------------------------------------------------------- pencarian makna

TEXT_EXT = {".kt", ".kts", ".java", ".xml", ".gradle", ".py", ".js", ".mjs", ".ts", ".tsx", ".jsx", ".html", ".css",
            ".scss", ".md", ".txt", ".json", ".yml", ".yaml", ".sh", ".go", ".rs", ".php", ".sql", ".swift", ".c", ".cc",
            ".cpp", ".h", ".dart", ".vue", ".svelte", ".toml", ".ini", ".properties", ".csv", ".rb", ".lua", ".env.example"}
SKIP_DIRS = {".git", "node_modules", "build", ".gradle", "dist", "out", ".idea", "venv", ".venv", "__pycache__",
             "_images", "audio", ".next", ".cache", "vendor", "target", ".dart_tool", "Pods"}


def _embedder():
    if "embed" not in _models:
        from sentence_transformers import SentenceTransformer
        _threads()
        _models["embed"] = SentenceTransformer(EMBED_MODEL, device="cpu")
    return _models["embed"]


def _chunks(text: str, size: int = 40, overlap: int = 10):
    lines = text.splitlines()
    if not lines:
        return []
    out, i = [], 0
    while i < len(lines):
        part = lines[i:i + size]
        body = "\n".join(part).strip()
        if body:
            out.append((i + 1, i + len(part), body[:2000]))
        if i + size >= len(lines):
            break
        i += size - overlap
    return out


def task_search(a):
    import numpy as np
    root = Path(a["root"])
    index_path = Path(a["index"])
    query = str(a.get("query") or "").strip()
    top_k = max(1, min(30, int(a.get("top_k") or 8)))
    if not root.exists():
        raise ValueError(f"Folder tidak ada: {root}")
    cache = {}
    if index_path.exists():
        try:
            cache = pickle.loads(index_path.read_bytes())
        except Exception:
            cache = {}
    files = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS and not d.startswith(".")]
        for fn in filenames:
            p = Path(dirpath) / fn
            if p.suffix.lower() in TEXT_EXT or fn in ("Dockerfile", "Makefile", "README", "CATATAN.md"):
                try:
                    st = p.stat()
                except OSError:
                    continue
                if st.st_size <= 300_000:
                    files.append((p, st.st_mtime))
        if len(files) >= 3000:
            break
    model = _embedder()
    fresh, todo = {}, []
    for p, mt in files:
        rel = str(p.relative_to(root))
        old = cache.get(rel)
        if old and old["mtime"] == mt:
            fresh[rel] = old
            continue
        try:
            text = p.read_text(errors="ignore")
        except Exception:
            continue
        ch = _chunks(text)
        if ch:
            fresh[rel] = {"mtime": mt, "chunks": ch, "emb": None}
            todo.append(rel)
    new_chunks = [(rel, c) for rel in todo for c in fresh[rel]["chunks"]][:30000]
    if new_chunks:
        emb = model.encode([f"passage: {rel}\n{c[2]}" for rel, c in new_chunks], batch_size=32,
                           normalize_embeddings=True, convert_to_numpy=True, show_progress_bar=False).astype("float16")
        pos = 0
        for rel in todo:
            n = len(fresh[rel]["chunks"])
            fresh[rel]["emb"] = emb[pos:pos + n]
            pos += n
    fresh = {k: v for k, v in fresh.items() if v.get("emb") is not None and len(v["emb"])}
    index_path.parent.mkdir(parents=True, exist_ok=True)
    index_path.write_bytes(pickle.dumps(fresh))
    if not query:
        return {"indexed_files": len(fresh), "new_files": len(todo)}
    q = model.encode([f"query: {query}"], normalize_embeddings=True, convert_to_numpy=True)[0]
    rows = []
    for rel, v in fresh.items():
        scores = v["emb"].astype("float32") @ q
        for (s, e, body), sc in zip(v["chunks"], scores):
            rows.append((float(sc), rel, s, e, body))
    rows.sort(key=lambda r: -r[0])
    hits, seen = [], set()
    for sc, rel, s, e, body in rows:
        key = (rel, s // 30)
        if key in seen:
            continue
        seen.add(key)
        hits.append({"path": rel, "start": s, "end": e, "score": round(sc, 3), "snippet": "\n".join(body.splitlines()[:14])})
        if len(hits) >= top_k:
            break
    return {"hits": hits, "indexed_files": len(fresh), "new_files": len(todo)}


# --------------------------------------------------------------------------- gambar

def task_remove_bg(a):
    from PIL import Image
    from rembg import new_session, remove
    name = str(a.get("model") or "birefnet-general-lite")
    key = "rembg:" + name
    with _heavy:
        if key not in _models:
            try:
                _models[key] = new_session(name)
            except Exception:
                name = "isnet-general-use"
                key = "rembg:" + name
                _models[key] = _models.get(key) or new_session(name)
        img = Image.open(a["input"]).convert("RGB")
        out = remove(img, session=_models[key])
        Path(a["output"]).parent.mkdir(parents=True, exist_ok=True)
        out.save(a["output"], "PNG")
    return {"output": a["output"], "model": name, "size": list(out.size)}


IMG_MODELS = {"sd-turbo": "stabilityai/sd-turbo", "sdxl-turbo": "stabilityai/sdxl-turbo"}


def _ov_pipe(repo: str):
    """SD lewat OpenVINO (lebih cepat di CPU). Diekspor sekali ke folder cache, berikutnya langsung dimuat."""
    from optimum.intel import OVPipelineForText2Image
    out = Path(os.environ.get("HF_HOME", "/tmp")).parent / "openvino" / repo.replace("/", "__")
    if (out / "model_index.json").exists():
        return OVPipelineForText2Image.from_pretrained(str(out), compile=True)
    pipe = OVPipelineForText2Image.from_pretrained(repo, export=True, compile=False)
    pipe.save_pretrained(str(out))
    pipe.compile()
    return pipe


def task_txt2img(a):
    import torch
    short = str(a.get("model") or "sd-turbo")
    repo = IMG_MODELS.get(short, short)
    engine = str(a.get("engine") or "auto")
    with _heavy:
        key = f"img:{repo}:{engine}"
        if key not in _models:
            for k in [k for k in _models if k.startswith("img:")]:
                _models.pop(k, None)  # satu model gambar di RAM
            _threads()
            pipe = None
            if engine in ("auto", "openvino"):
                try:
                    pipe = _ov_pipe(repo)
                    _models["_img_engine"] = "OpenVINO"
                except Exception as e:
                    print(f"OpenVINO tidak dipakai: {e}", flush=True)
            if pipe is None:
                from diffusers import AutoPipelineForText2Image
                try:
                    pipe = AutoPipelineForText2Image.from_pretrained(repo, torch_dtype=torch.float32, variant="fp16")
                except Exception:
                    pipe = AutoPipelineForText2Image.from_pretrained(repo, torch_dtype=torch.float32)
                _models["_img_engine"] = "PyTorch"
            try:
                pipe.set_progress_bar_config(disable=True)
            except Exception:
                pass
            _models[key] = pipe
        pipe = _models[key]
        default = 512
        w = int(a.get("width") or default)
        h = int(a.get("height") or default)
        w, h = max(256, min(1024, w // 64 * 64)), max(256, min(1024, h // 64 * 64))
        steps = max(1, min(8, int(a.get("steps") or (2 if "sdxl" in repo else 4))))
        seed = int(a.get("seed") or int(time.time()) % 2**31)
        t0 = time.time()
        kw = dict(prompt=str(a["prompt"])[:600], num_inference_steps=steps, guidance_scale=0.0, width=w, height=h)
        try:
            img = pipe(**kw, generator=torch.Generator("cpu").manual_seed(seed)).images[0]
        except TypeError:
            import numpy as np
            np.random.seed(seed)
            img = pipe(**kw).images[0]
        Path(a["output"]).parent.mkdir(parents=True, exist_ok=True)
        img.save(a["output"], "PNG")
    return {"output": a["output"], "model": repo, "seconds": round(time.time() - t0, 1), "seed": seed, "size": [w, h], "steps": steps,
            "engine": _models.get("_img_engine")}


# --------------------------------------------------------------------------- suara

def _read_audio(path: str):
    import numpy as np
    import soundfile as sf
    try:
        wav, sr = sf.read(path, dtype="float32", always_2d=True)
    except Exception:
        # format lain (m4a/mp4/aac): ubah dulu dengan ffmpeg bila ada
        ff = shutil.which("ffmpeg")
        if not ff:
            raise
        tmp = path + ".tmp.wav"
        import subprocess
        subprocess.run([ff, "-loglevel", "error", "-y", "-i", path, "-ac", "1", "-ar", "48000", tmp], check=True, timeout=300)
        wav, sr = sf.read(tmp, dtype="float32", always_2d=True)
        os.unlink(tmp)
    return wav.mean(axis=1).astype(np.float32), sr


def _deepfilter():
    if "df" in _models:
        return _models["df"]
    import types
    try:
        import torchaudio.backend.common  # noqa: F401
    except Exception:
        # DeepFilterNet masih mengimpor modul lama torchaudio yang sudah dihapus; cukup diganti tiruan kecil.
        for name in ("torchaudio.backend", "torchaudio.backend.common"):
            m = types.ModuleType(name)
            m.AudioMetaData = type("AudioMetaData", (), {})
            sys.modules[name] = m
    from df.enhance import enhance, init_df
    model, state, _ = init_df(log_level="ERROR")
    _models["df"] = (model, state, enhance)
    return _models["df"]


def task_denoise(a):
    import numpy as np
    import soundfile as sf
    with _heavy:
        wav, sr = _read_audio(a["input"])
        engine = "deepfilternet"
        try:
            import soxr
            import torch
            model, state, enhance = _deepfilter()
            dsr = state.sr()
            x = soxr.resample(wav, sr, dsr) if sr != dsr else wav
            y = enhance(model, state, torch.from_numpy(x).unsqueeze(0)).squeeze(0).detach().cpu().numpy()
            out, osr = y, dsr
        except Exception as e:
            engine = f"noisereduce (DeepFilterNet tidak tersedia: {str(e)[:80]})"
            import noisereduce as nr
            out, osr = nr.reduce_noise(y=wav, sr=sr, stationary=False, prop_decrease=0.9), sr
        peak = float(np.max(np.abs(out)) or 1.0)
        out = (out / peak * 0.95).astype("float32") if peak > 1.0 else out.astype("float32")
        Path(a["output"]).parent.mkdir(parents=True, exist_ok=True)
        sf.write(a["output"], out, osr)
    return {"output": a["output"], "engine": engine, "seconds": round(len(out) / osr, 1)}


# --------------------------------------------------------------------------- Hugging Face

def task_hf_download(a):
    from huggingface_hub import snapshot_download
    allow = a.get("patterns") or ["*.json", "*.safetensors", "*.onnx", "*.onnx_data", "*.txt", "*.model", "*.tiktoken",
                                  "tokenizer*", "*.md"]
    allow = [p for p in allow if not p.endswith(".py")]  # hanya bobot & konfigurasi, tanpa kode
    path = snapshot_download(a["repo"], local_dir=a["dest"], allow_patterns=allow, ignore_patterns=["*.py", "*.pyc"],
                             token=os.environ.get("HF_TOKEN") or None)
    size = sum(f.stat().st_size for f in Path(path).rglob("*") if f.is_file())
    return {"path": path, "bytes": size}


def _space(space):
    from gradio_client import Client
    key = "space:" + space
    if key not in _models:
        _models[key] = Client(space, hf_token=os.environ.get("HF_TOKEN") or None, verbose=False)
    return _models[key]


def task_space_api(a):
    api = _space(a["space"]).view_api(return_format="dict", print_info=False)
    return {"api": api}


def task_space_run(a):
    from gradio_client import handle_file
    outdir = Path(a["outdir"])
    outdir.mkdir(parents=True, exist_ok=True)

    def conv(v):
        if isinstance(v, dict) and set(v) == {"file"}:
            return handle_file(v["file"])
        if isinstance(v, list):
            return [conv(x) for x in v]
        return v

    res = _space(a["space"]).predict(*[conv(x) for x in (a.get("args") or [])], api_name=a.get("api_name") or "/predict")
    saved = []

    def walk(v):
        if isinstance(v, str) and len(v) < 1000 and os.path.isfile(v):
            dst = outdir / f"{int(time.time())}-{Path(v).name}"
            shutil.copy(v, dst)
            saved.append(str(dst))
            return str(dst)
        if isinstance(v, dict):
            return {k: walk(x) for k, x in v.items()}
        if isinstance(v, (list, tuple)):
            return [walk(x) for x in v]
        return v if isinstance(v, (int, float, bool, type(None))) else str(v)[:4000]

    return {"result": walk(res), "files": saved}


# --------------------------------------------------------------------------- server

def features():
    import importlib.util
    out = {}
    for name, mod in (("embed", "sentence_transformers"), ("remove_bg", "rembg"), ("txt2img", "diffusers"),
                      ("denoise", "noisereduce"), ("deepfilternet", "df"), ("spaces", "gradio_client"), ("hf", "huggingface_hub")):
        try:
            out[name] = importlib.util.find_spec(mod) is not None
        except Exception:
            out[name] = False
    out["deepfilternet"] = out["deepfilternet"] and importlib.util.find_spec("libdf") is not None
    return out


TASKS = {"search": task_search, "remove_bg": task_remove_bg, "txt2img": task_txt2img, "denoise": task_denoise,
         "hf_download": task_hf_download, "space_api": task_space_api, "space_run": task_space_run}
_FEATURES: dict = {}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _send(self, code, obj):
        body = json.dumps(obj, default=str).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == "/health":
            if not _FEATURES:
                _FEATURES.update(features())
            return self._send(200, {"ok": True, "loaded": sorted(_models), "features": _FEATURES, "pid": os.getpid()})
        self._send(404, {"error": "?"})

    def do_POST(self):
        if self.path != "/run":
            return self._send(404, {"error": "?"})
        _touch()
        try:
            req = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}")
            fn = TASKS.get(req.get("task"))
            if not fn:
                return self._send(400, {"error": f"tugas tidak dikenal: {req.get('task')}"})
            res = fn(req.get("args") or {})
            _touch()
            self._send(200, dict(res, ok=True))
        except Exception as e:
            traceback.print_exc()
            self._send(200, {"error": f"{type(e).__name__}: {e}"[:1500]})


def janitor():
    while True:
        time.sleep(30)
        idle = time.time() - _last[0]
        if idle > EXIT_AFTER:
            os._exit(0)
        if idle > UNLOAD_AFTER and _models and not _heavy.locked():
            _models.clear()
            import gc
            gc.collect()


if __name__ == "__main__":
    threading.Thread(target=janitor, daemon=True).start()
    ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
