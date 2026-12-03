"""Pengubah warna suara OpenVoice V2 (ekspor ONNX) — implementasi 9droid sendiri.

Hanya memakai file bobot ONNX (ref_encoder.onnx & converter.onnx); tidak menjalankan kode pihak ketiga.
Antarmuka graf (dari kartu model moonbox-dev/OpenVoiceV2-ONNX):
  ref_encoder : spec [1, T, 513]                                   -> se  [1, 256]
  converter   : spec [1, 513, T], noise [1, 192, T], src_se/tgt_se [1, 256, 1] -> wav [1, 1, 256*T]
Spektrogram: magnitudo STFT 22.05 kHz, n_fft 1024, hop 256, jendela Hann periodik, center=False dengan pad reflect.
"""
from pathlib import Path

import numpy as np

SR = 22050
N_FFT = 1024
HOP = 256


def _resample(wav: np.ndarray, sr: int) -> np.ndarray:
    wav = np.asarray(wav, dtype=np.float32)
    if wav.ndim > 1:
        wav = wav.mean(axis=1)
    if sr == SR:
        return wav
    import soxr
    return soxr.resample(wav, sr, SR).astype(np.float32)


def spectrogram(wav: np.ndarray) -> np.ndarray:
    """[513, T] seperti spectrogram_torch(center=False) di OpenVoice."""
    pad = (N_FFT - HOP) // 2
    y = np.pad(wav, (pad, pad), mode="reflect")
    window = 0.5 - 0.5 * np.cos(2 * np.pi * np.arange(N_FFT) / N_FFT)  # Hann periodik
    n = 1 + (len(y) - N_FFT) // HOP
    if n < 1:
        raise ValueError("audio terlalu pendek")
    idx = np.arange(N_FFT)[None, :] + HOP * np.arange(n)[:, None]
    frames = y[idx] * window[None, :]
    spec = np.fft.rfft(frames, n=N_FFT, axis=1)
    return np.sqrt(spec.real ** 2 + spec.imag ** 2 + 1e-6).T.astype(np.float32)


class OpenVoiceONNX:
    def __init__(self, folder: str):
        import onnxruntime as ort
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = 4
        f = Path(folder)
        self.ref = ort.InferenceSession(str(f / "ref_encoder.onnx"), opts, providers=["CPUExecutionProvider"])
        self.conv = ort.InferenceSession(str(f / "converter.onnx"), opts, providers=["CPUExecutionProvider"])
        names = [i.name for i in self.conv.get_inputs()]
        pick = lambda key, i: next((n for n in names if key in n.lower()), names[i])
        self.n_spec, self.n_noise = pick("spec", 0), pick("noise", 1)
        self.n_src, self.n_tgt = pick("src", 2), pick("tgt", 3)
        self._cache: dict = {}

    def embed(self, wav22: np.ndarray) -> np.ndarray:
        spec = spectrogram(wav22)[None].transpose(0, 2, 1)  # [1, T, 513]
        se = self.ref.run(None, {self.ref.get_inputs()[0].name: spec})[0]
        return se.reshape(1, -1, 1).astype(np.float32)  # [1, 256, 1]

    def embed_cached(self, key: str, wav: np.ndarray, sr: int) -> np.ndarray:
        if key not in self._cache:
            self._cache[key] = self.embed(_resample(wav, sr))
        return self._cache[key]

    def convert(self, src: np.ndarray, src_sr: int, tgt_se: np.ndarray, seed: int = 0):
        wav = _resample(src, src_sr)
        spec = spectrogram(wav)[None]  # [1, 513, T]
        src_se = self.embed(wav)
        noise = np.random.default_rng(seed).standard_normal((1, 192, spec.shape[2])).astype(np.float32)
        out = self.conv.run(None, {self.n_spec: spec, self.n_noise: noise, self.n_src: src_se, self.n_tgt: tgt_se})[0]
        return out.reshape(-1).astype(np.float32), SR
