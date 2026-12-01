#!/usr/bin/env python3
"""Transkripsi audio/video dengan faster-whisper (CPU). Argumen: satu JSON."""
import json
import os
import sys

from faster_whisper import WhisperModel

a = json.loads(sys.argv[1])
path = a["path"]
size = a.get("model") or "small"
lang = a.get("language") or None
model = WhisperModel(size, device="cpu", compute_type="int8", cpu_threads=os.cpu_count() or 4)
segments, info = model.transcribe(path, language=lang, vad_filter=True, beam_size=5)


def ts(t):
    h, rem = divmod(t, 3600)
    m, s = divmod(rem, 60)
    return f"{int(h):02d}:{int(m):02d}:{int(s):02d},{int((s % 1) * 1000):03d}"


base = os.path.splitext(path)[0]
texts, srt = [], []
for i, seg in enumerate(segments, start=1):
    texts.append(seg.text.strip())
    srt.append(f"{i}\n{ts(seg.start)} --> {ts(seg.end)}\n{seg.text.strip()}\n")
text = "\n".join(texts)
with open(base + ".txt", "w") as f:
    f.write(text)
with open(base + ".srt", "w") as f:
    f.write("\n".join(srt))
print(json.dumps({"language": info.language, "duration": round(info.duration, 1), "text": text,
                  "txt": base + ".txt", "srt": base + ".srt"}, ensure_ascii=False))
