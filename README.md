# OneplusRecap (CineCut)

Android app for making video recaps: Gemini writes timed narration segments
(JSON), the app speaks them (Myanmar in your own cloned voice, other languages
with the phone TTS), and burns subtitles / blur / logo / border / watermark
into the video.

## Voice cloning (no Colab)

The Myanmar voice is cloned **inside the app**:

1. Tap **“Voice clone engine download လုပ်မယ်”** once. The app downloads
   `tts_model_pack.zip` from this repo's `model-pack-v1` GitHub Release,
   verifies it against the pack's `manifest.json` (sha256 per file), and
   installs it.
2. Record yourself reading the guided Burmese script for **30–45 seconds**
   in a quiet place, in your recap voice — or pick a clean audio file of
   your voice.
3. The app trims silence, normalizes loudness, runs the reference encoder
   (`ref_encoder.onnx`) over several chunks of your speech, and saves the
   averaged voice profile on the phone. A short preview plays right away;
   re-record a longer sample if it does not sound like you yet.

**Privacy:** your recordings and voice profile (`ref_c.bin`) never leave the
phone. The model pack contains no voice; reinstalling/downloading the pack
does not delete your cloned voice. The old Colab `tts_onnx.zip` can still be
installed manually — its `ref_c.bin` becomes your voice profile.

## One-time setup (repo owner)

The model pack release does not exist until it is exported once:

1. GitHub → **Actions** → **Export model pack** → **Run workflow**.
   This runs `export_model_pack.py` on CPU (no Colab), verifies each
   ONNX part against PyTorch, and publishes `tts_model_pack.zip` to the
   `model-pack-v1` release that the app downloads from.
2. Build the APK with the normal **Build APK** workflow (runs on push) and
   install `app-debug` on the phone.

Re-run the export workflow only when the model pack itself changes.

## Project layout

- `app/src/main/java/MainActivity.kt` — UI and video workflow
- `app/src/main/java/TtsEngine.kt` — Myanmar TTS (ONNX text/decoder/vocoder)
- `app/src/main/java/VoiceClone.kt` — recording, audio decode, mel
  extraction, reference-encoder voice cloning
- `app/src/main/java/ModelPack.kt` — model pack download + verification
- `app/src/main/java/EnglishTts.kt` — phone TTS for other languages
- `app/src/main/java/SubtitleStyle.kt`, `VideoEdit.kt`, `VideoMerger.kt` —
  subtitle styling/preview and video rendering
- `export_model_pack.py` — exports the model pack (GitHub Actions)
- `colab/` + `Recap_TTS_Colab.ipynb` — the old Colab flow, kept for reference

The Myanmar TTS model is
[freococo/MyanmarTTS](https://huggingface.co/freococo/MyanmarTTS)
(`myanmartts`, CC0).
