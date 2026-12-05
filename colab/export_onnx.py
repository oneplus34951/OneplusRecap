import os, subprocess, traceback
import numpy as np
import torch

print("torch", torch.__version__)

if not os.path.exists("ref10.wav"):
    from google.colab import files
    up = files.upload()
    src = list(up.keys())[0]
    subprocess.run(["ffmpeg", "-y", "-i", src, "-ar", "44100", "-ac", "1", "ref.wav"], check=True)
    subprocess.run(["ffmpeg", "-y", "-i", "ref.wav", "-t", "10", "ref10.wav"], check=True)

import onnxruntime as ort
from myanmar_tts import MyanmarTTS
from myanmar_tts.utils.audio import load_and_resample_audio
from myanmar_tts.text.burmese import burmese_to_ipa2
from myanmar_tts.text import cleaned_text_to_sequence
from myanmar_tts.datas.dataset import intersperse

tts = MyanmarTTS(device="cpu")
tts._load()
api = tts._model.to("cpu").eval()
m = api.tts_model.eval()


def tokens(text):
    ids = intersperse(cleaned_text_to_sequence(burmese_to_ipa2(text)), item=0)
    return torch.tensor(ids, dtype=torch.long).unsqueeze(0)


def export(mod, args, path, **kw):
    try:
        torch.onnx.export(mod, args, path, opset_version=17, dynamo=False, **kw)
    except TypeError:
        torch.onnx.export(mod, args, path, opset_version=17, **kw)


def compare(name, a, b):
    print(name, "max diff:", float(np.abs(a - b).max()))


# 1) ကိုယ့်အသံ vector
wav = load_and_resample_audio("ref10.wav", api.mel_config.sample_rate)
mel = api.mel_extractor(wav)
with torch.inference_mode():
    c = m.ref_encoder(mel, None)
c = c.detach().clone()
c.numpy().astype(np.float32).tofile("ref_c.bin")
print("ref c shape:", tuple(c.shape))


# 2) စာသား အပိုင်း
class TextPart(torch.nn.Module):
    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, x, x_lengths, c):
        x, mu_x, x_mask = self.m.encoder(x, c, x_lengths)
        logw = self.m.dp(x, x_mask, c)
        return mu_x, logw


try:
    tp = TextPart(m).eval()
    short = "ဒီနေ့ ရာသီဥတု အရမ်းကောင်းပါတယ်"
    long = "မြန်မာလူမျိုးများဟာ အလွန် ယဥ်ကျေးသိမ်မွေ့ပြီး ဧည့်သည်များကို ပျူပျူငှာငှာ လှိုက်လှိုက်လှဲလှဲနဲ့ ကြိုဆိုကြပါတယ်"
    x1 = tokens(short)
    export(tp, (x1, torch.tensor([x1.size(1)]), c), "text_part.onnx",
           input_names=["x", "x_lengths", "c"], output_names=["mu_x", "logw"],
           dynamic_axes={"x": {1: "N"}, "mu_x": {2: "N"}, "logw": {2: "N"}})
    x2 = tokens(long)
    with torch.inference_mode():
        r_mu, r_lw = tp(x2, torch.tensor([x2.size(1)]), c)
    s = ort.InferenceSession("text_part.onnx", providers=["CPUExecutionProvider"])
    o_mu, o_lw = s.run(None, {"x": x2.numpy(), "x_lengths": np.array([x2.size(1)], dtype=np.int64), "c": c.numpy()})
    compare("TEXT mu_x", r_mu.numpy(), o_mu)
    compare("TEXT logw", r_lw.numpy(), o_lw)
except Exception:
    print("TEXT PART FAILED")
    traceback.print_exc(limit=-3)


# 3) decoder တစ်ဆင့်စာ (CFG ပါ)
class Step(torch.nn.Module):
    def __init__(self, m, cfg=3.0):
        super().__init__()
        self.est = m.decoder.estimator
        self.fs = m.fake_speaker.detach().clone()
        self.fc = m.fake_content.detach().clone()
        self.cfg = cfg

    def forward(self, t, x, mask, mu, c):
        cond = self.est(t, x, mask, mu, c)
        fc = self.fc.repeat(x.size(0), 1, x.size(-1))
        fs = self.fs.repeat(x.size(0), 1)
        unc = self.est(t, x, mask, fc, fs)
        return unc + self.cfg * (cond - unc)


try:
    st = Step(m).eval()
    n = m.fake_content.shape[1]

    def sample(T):
        return (torch.tensor(0.3), torch.randn(1, n, T), torch.ones(1, 1, T), torch.randn(1, n, T), c)

    export(st, sample(100), "decoder_step.onnx",
           input_names=["t", "x", "mask", "mu", "c"], output_names=["out"],
           dynamic_axes={"x": {2: "T"}, "mask": {2: "T"}, "mu": {2: "T"}, "out": {2: "T"}})
    a = sample(137)
    with torch.inference_mode():
        r = st(*a)
    s2 = ort.InferenceSession("decoder_step.onnx", providers=["CPUExecutionProvider"])
    o = s2.run(None, {"t": np.array(0.3, dtype=np.float32), "x": a[1].numpy(), "mask": a[2].numpy(), "mu": a[3].numpy(), "c": c.numpy()})[0]
    compare("DECODER", r.numpy(), o)
except Exception:
    print("DECODER FAILED")
    traceback.print_exc(limit=-3)


# 4) Vocoder အချက်အလက်
print("MEL:", api.mel_config)
print("VOCOS:", [(k, type(v).__name__) for k, v in api.vocoder_model.named_children()])
for f in ["text_part.onnx", "decoder_step.onnx", "ref_c.bin"]:
    if os.path.exists(f):
        print(f, os.path.getsize(f) // 1024, "KB")
