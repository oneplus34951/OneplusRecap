#!/usr/bin/env python3
"""Export the CineCut voice-clone model pack (tts_model_pack.zip).

Runs anywhere with CPU PyTorch (GitHub Actions, a laptop, ...) -- no Colab
and no user voice needed. The pack contains only model files:

    text_part.onnx    x, x_lengths, c        -> mu_x, logw
    decoder_step.onnx t, x, mask, mu, c, cfg -> out   (CFG adjustable in app)
    vocoder.onnx      mel                    -> wav
    ref_encoder.onnx  mel [1, 128, T]        -> c [1, 256]  (voice cloning)
    symbols.txt
    manifest.json     pack version, mel config, per-file sha256 + size

The app downloads this pack once, then clones the user's voice on-device
with ref_encoder.onnx; the resulting voice profile (ref_c.bin) is created
and kept on the phone only.

The text/decoder/vocoder export logic is the same as the old Colab flow
(colab/export_onnx.py + Recap_TTS_Colab.ipynb), including the vocoder's
ISTFT-as-conv-transpose trick. A dummy voice vector derived from the
myanmartts sample reference audio is used only to give the exports the
right shapes; it is NOT included in the pack.

Usage:
    pip install torch torchaudio --index-url https://download.pytorch.org/whl/cpu
    pip install myanmartts==1.0.2 onnx onnxruntime
    python export_model_pack.py --out dist/tts_model_pack.zip
"""

import argparse
import hashlib
import json
import pathlib
import tempfile
import zipfile
from dataclasses import asdict

import numpy as np
import onnx
import onnxruntime as ort
import torch
import torch.nn.functional as F

from myanmar_tts import MyanmarTTS
from myanmar_tts.datas.dataset import intersperse
from myanmar_tts.text import cleaned_text_to_sequence, symbols
from myanmar_tts.text.burmese import burmese_to_ipa2
from myanmar_tts.utils.audio import load_and_resample_audio

PACK_NAME = "tts_model_pack"
PACK_VERSION = 1
CFG = 3.0
MAX_DIFF = 1e-2


def export_onnx(module, args, path, **kwargs):
    try:
        torch.onnx.export(
            module, args, str(path), opset_version=17, dynamo=False, **kwargs
        )
    except TypeError:
        torch.onnx.export(module, args, str(path), opset_version=17, **kwargs)
    onnx.checker.check_model(onnx.load(str(path)))
    print(f"exported {path.name}: {path.stat().st_size // 1024} KB")


def check(name, torch_out, onnx_out):
    diff = float(np.abs(np.asarray(torch_out) - np.asarray(onnx_out)).max())
    print(f"verify {name}: max diff {diff:.3e}")
    assert diff < MAX_DIFF, f"{name} ONNX output does not match PyTorch ({diff})"


def ort_session(path):
    return ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])


class TextPart(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.m = model

    def forward(self, x, x_lengths, c):
        x, mu_x, x_mask = self.m.encoder(x, c, x_lengths)
        logw = self.m.dp(x, x_mask, c)
        return mu_x, logw


class DecoderStep(torch.nn.Module):
    """One flow-matching decoder step; CFG is an input so the app can
    trade voice similarity against quality with a slider (default 3.0)."""

    def __init__(self, model):
        super().__init__()
        self.est = model.decoder.estimator
        self.register_buffer("fs", model.fake_speaker.detach().clone())
        self.register_buffer("fc", model.fake_content.detach().clone())

    def forward(self, t, x, mask, mu, c, cfg):
        cond = self.est(t, x, mask, mu, c)
        fc = self.fc.repeat(x.size(0), 1, x.size(-1))
        fs = self.fs.repeat(x.size(0), 1)
        unc = self.est(t, x, mask, fc, fs)
        return unc + cfg * (cond - unc)


class RefEncoder(torch.nn.Module):
    """Reference mel [1, 128, T] -> voice vector c [1, 256].

    Same math as model.ref_encoder (MelStyleEncoder), but the
    nn.MultiheadAttention is spelled out by hand: tracing the stock module
    bakes the dummy sequence length into its reshapes, so the exported
    ONNX then rejects every other length (the app feeds 8-10 s chunks,
    not the 200-frame dummy). Here every reshape uses -1 for T, so the
    length stays dynamic. main() verifies this module against the
    original before exporting.
    """

    def __init__(self, model, scale_input=False):
        super().__init__()
        self.ref_encoder = model.ref_encoder
        self.scale_input = scale_input

    def forward(self, mel):
        enc = self.ref_encoder
        x = mel.transpose(1, 2)                # [1, T, 128]
        x = enc.spectral(x)
        x = enc.temporal(x.transpose(1, 2)).transpose(1, 2)  # [1, T, 128]

        attn = enc.slf_attn
        heads = attn.num_heads                 # 2
        embed = attn.embed_dim                 # 128
        head_dim = embed // heads              # 64
        src = x / (head_dim ** 0.5) if self.scale_input else x
        qkv = F.linear(src, attn.in_proj_weight, attn.in_proj_bias)
        q, k, v = qkv.chunk(3, dim=-1)         # each [1, T, 128]
        q = q.view(1, -1, heads, head_dim).transpose(1, 2)  # [1, heads, T, 64]
        k = k.view(1, -1, heads, head_dim).transpose(1, 2)
        v = v.view(1, -1, heads, head_dim).transpose(1, 2)
        scores = torch.matmul(q, k.transpose(-2, -1))
        if not self.scale_input:
            scores = scores / (head_dim ** 0.5)
        weights = torch.softmax(scores, dim=-1)
        out = torch.matmul(weights, v)         # [1, heads, T, 64]
        out = out.transpose(1, 2).reshape(1, -1, embed)
        x = attn.out_proj(out)

        x = enc.fc(x)                          # [1, T, 256]
        return torch.mean(x, dim=1)            # [1, 256]


class Vocoder(torch.nn.Module):
    """Vocos vocoder with the ISTFT expressed as a transposed convolution.

    This is exactly the construction the Colab notebook used: the Vocos head
    outputs log-magnitude + phase, and the inverse STFT (Hann window,
    n_fft=2048, hop=512) is folded into a fixed conv_transpose1d basis so it
    exports cleanly to ONNX. `pad` is chosen by comparing against the real
    vocoder output (see find_vocoder_pad).
    """

    def __init__(self, vocoder, pad):
        super().__init__()
        self.voc = vocoder
        self.pad = pad
        n_fft, hop, bins = 2048, 512, 1025
        self.hop = hop
        self.bins = bins
        win = torch.hann_window(n_fft, dtype=torch.float64)
        ang = 2 * np.pi * torch.outer(
            torch.arange(bins, dtype=torch.float64),
            torch.arange(n_fft, dtype=torch.float64),
        ) / n_fft
        w = torch.ones(bins, 1, dtype=torch.float64) * 2
        w[0] = 1
        w[-1] = 1
        basis = (torch.cat([w * torch.cos(ang), -w * torch.sin(ang)]) / n_fft * win)
        self.register_buffer("basis", basis.float().unsqueeze(1))
        self.register_buffer("win2", (win * win).float().view(1, 1, n_fft))

    def forward(self, mel):
        h = self.voc.head.out(self.voc.backbone(mel)).transpose(1, 2)
        mag = torch.clamp(torch.exp(h[:, : self.bins]), max=100.0)
        stft = torch.cat(
            [mag * torch.cos(h[:, self.bins :]), mag * torch.sin(h[:, self.bins :])], 1
        )
        wave = F.conv_transpose1d(stft, self.basis, stride=self.hop)
        norm = F.conv_transpose1d(
            torch.ones_like(mel[:, :1]), self.win2, stride=self.hop
        ).clamp(min=1e-11)
        pad = self.pad
        return (wave[:, :, pad:-pad] / norm[:, :, pad:-pad]).squeeze(1)


def find_vocoder_pad(vocoder, test_mel):
    """Pick the ISTFT pad (768 or 1024) matching the real vocoder output."""
    with torch.inference_mode():
        orig = vocoder(test_mel).squeeze().numpy()
    errors = {}
    for pad in (768, 1024):
        with torch.inference_mode():
            out = Vocoder(vocoder, pad).eval()(test_mel).squeeze().numpy()
        if out.shape == orig.shape:
            errors[pad] = float(np.abs(out - orig).max())
    print("vocoder pad errors:", errors)
    assert errors and min(errors.values()) < MAX_DIFF, "vocoder ISTFT trick does not match"
    return min(errors, key=errors.get)


def tokens(text):
    ids = intersperse(cleaned_text_to_sequence(burmese_to_ipa2(text)), item=0)
    return torch.tensor(ids, dtype=torch.long).unsqueeze(0)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", default="dist/tts_model_pack.zip")
    args = parser.parse_args()
    out_path = pathlib.Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)

    torch.manual_seed(0)
    print("torch", torch.__version__)

    tts = MyanmarTTS(device="cpu")
    tts._load()
    api = tts._model.to("cpu").eval()
    model = api.tts_model.eval()
    vocoder = api.vocoder_model.eval()
    print("mel config:", api.mel_config)

    # Dummy voice vector from the package's sample reference audio, used
    # only for export shapes / verification. Not shipped in the pack.
    wav = load_and_resample_audio(tts._ref, api.mel_config.sample_rate)
    mel = api.mel_extractor(wav)
    # no_grad, not inference_mode: c is fed into later ONNX exports, and
    # tracing rejects inference tensors ("cannot be saved for backward").
    with torch.no_grad():
        c = model.ref_encoder(mel, None).detach().clone()
    print("sample mel shape:", tuple(mel.shape), "c shape:", tuple(c.shape))
    assert c.shape == (1, 256), f"unexpected voice vector shape {tuple(c.shape)}"

    with tempfile.TemporaryDirectory() as tmp:
        work = pathlib.Path(tmp)

        # ---- ref_encoder.onnx: mel [1, 128, T] -> c [1, 256] ----
        dummy_mel = mel[:, :, :200]
        # Pick the attention-scaling variant that matches the stock
        # nn.MultiheadAttention exactly, so the hand-written version is
        # proven equivalent before it is exported.
        with torch.inference_mode():
            ref_orig = model.ref_encoder(dummy_mel, None).numpy()
        ref_encoder = None
        for scale_input in (False, True):
            candidate = RefEncoder(model, scale_input=scale_input).eval()
            with torch.inference_mode():
                diff = float(
                    np.abs(candidate(dummy_mel).numpy() - ref_orig).max()
                )
            print(f"ref_encoder manual (scale_input={scale_input}): diff {diff:.3e}")
            if diff < MAX_DIFF:
                ref_encoder = candidate
                break
        assert ref_encoder is not None, "manual ref_encoder does not match original"
        export_onnx(
            ref_encoder,
            (dummy_mel,),
            work / "ref_encoder.onnx",
            input_names=["mel"],
            output_names=["c"],
            dynamic_axes={"mel": {2: "T"}},
        )
        # Verify on a different length than the export dummy.
        verify_mel = mel[:, :, 7:180] if mel.size(2) > 180 else mel
        with torch.inference_mode():
            ref_torch = ref_encoder(verify_mel).numpy()
        ref_onnx = ort_session(work / "ref_encoder.onnx").run(
            None, {"mel": verify_mel.numpy()}
        )[0]
        check("ref_encoder", ref_torch, ref_onnx)

        # ---- text_part.onnx ----
        text_part = TextPart(model).eval()
        short = tokens("ဒီနေ့ ရာသီဥတု အရမ်းကောင်းပါတယ်")
        export_onnx(
            text_part,
            (short, torch.tensor([short.size(1)]), c),
            work / "text_part.onnx",
            input_names=["x", "x_lengths", "c"],
            output_names=["mu_x", "logw"],
            dynamic_axes={"x": {1: "N"}, "mu_x": {2: "N"}, "logw": {2: "N"}},
        )
        long = tokens(
            "မြန်မာလူမျိုးများဟာ အလွန် ယဥ်ကျေးသိမ်မွေ့ပြီး ဧည့်သည်များကို "
            "ပျူပျူငှာငှာ လှိုက်လှိုက်လှဲလှဲနဲ့ ကြိုဆိုကြပါတယ်"
        )
        with torch.inference_mode():
            mu_torch, logw_torch = text_part(long, torch.tensor([long.size(1)]), c)
        mu_onnx, logw_onnx = ort_session(work / "text_part.onnx").run(
            None,
            {
                "x": long.numpy(),
                "x_lengths": np.array([long.size(1)], dtype=np.int64),
                "c": c.numpy(),
                "cfg": np.array(CFG, dtype=np.float32),
            },
        )
        check("text_part mu_x", mu_torch.numpy(), mu_onnx)
        check("text_part logw", logw_torch.numpy(), logw_onnx)

        # ---- decoder_step.onnx ----
        step = DecoderStep(model).eval()
        n_mels = model.fake_content.shape[1]

        def decoder_sample(frames, seed):
            gen = torch.Generator().manual_seed(seed)
            return (
                torch.tensor(0.3),
                torch.randn(1, n_mels, frames, generator=gen),
                torch.ones(1, 1, frames),
                torch.randn(1, n_mels, frames, generator=gen),
                c,
                torch.tensor(CFG),
            )

        export_onnx(
            step,
            decoder_sample(100, seed=1),
            work / "decoder_step.onnx",
            input_names=["t", "x", "mask", "mu", "c", "cfg"],
            output_names=["out"],
            dynamic_axes={"x": {2: "T"}, "mask": {2: "T"}, "mu": {2: "T"}, "out": {2: "T"}},
        )
        sample = decoder_sample(137, seed=2)
        with torch.inference_mode():
            dec_torch = step(*sample).numpy()
        dec_onnx = ort_session(work / "decoder_step.onnx").run(
            None,
            {
                "t": np.array(0.3, dtype=np.float32),
                "x": sample[1].numpy(),
                "mask": sample[2].numpy(),
                "mu": sample[3].numpy(),
                "c": c.numpy(),
                "cfg": np.array(CFG, dtype=np.float32),
            },
        )[0]
        check("decoder_step", dec_torch, dec_onnx)

        # ---- vocoder.onnx ----
        test_mel = mel[:, :, :200]
        pad = find_vocoder_pad(vocoder, test_mel)
        voc = Vocoder(vocoder, pad).eval()
        export_onnx(
            voc,
            (test_mel[:, :, :100],),
            work / "vocoder.onnx",
            input_names=["mel"],
            output_names=["wav"],
            dynamic_axes={"mel": {2: "T"}, "wav": {1: "L"}},
        )
        verify_mel_voc = test_mel[:, :, :137]
        with torch.inference_mode():
            voc_torch = voc(verify_mel_voc).numpy()
        voc_onnx = ort_session(work / "vocoder.onnx").run(
            None, {"mel": verify_mel_voc.numpy()}
        )[0]
        check("vocoder", voc_torch, voc_onnx)

        # ---- symbols.txt + manifest.json ----
        (work / "symbols.txt").write_text("\n".join(symbols), encoding="utf-8")

        pack_files = [
            "text_part.onnx",
            "decoder_step.onnx",
            "vocoder.onnx",
            "ref_encoder.onnx",
            "symbols.txt",
        ]
        manifest = {
            "name": PACK_NAME,
            "version": PACK_VERSION,
            "source_model": "freococo/MyanmarTTS (myanmartts, CC0)",
            "mel": asdict(api.mel_config),
            "voice_dim": 256,
            "files": {},
        }
        for name in pack_files:
            data = (work / name).read_bytes()
            manifest["files"][name] = {
                "sha256": hashlib.sha256(data).hexdigest(),
                "size": len(data),
            }
            print(f"{name}: {len(data) // 1024} KB sha256={manifest['files'][name]['sha256']}")
        (work / "manifest.json").write_text(
            json.dumps(manifest, indent=2, ensure_ascii=False), encoding="utf-8"
        )

        with zipfile.ZipFile(out_path, "w", zipfile.ZIP_DEFLATED) as zf:
            for name in pack_files + ["manifest.json"]:
                info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                zf.writestr(info, (work / name).read_bytes())

    size = out_path.stat().st_size
    digest = hashlib.sha256(out_path.read_bytes()).hexdigest()
    print(f"wrote {out_path}: {size // 1024} KB sha256={digest}")


if __name__ == "__main__":
    main()
