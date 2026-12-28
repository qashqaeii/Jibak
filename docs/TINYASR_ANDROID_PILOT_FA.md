# TinyASR v10 – Jibik native Android pilot

Jibik tests the **official Telegram Persian TinyASR** model on the transaction form.
The microphone uses Android `AudioRecord` (16 kHz mono PCM16), the recognizer is
**native Rust/JNI**, and audio is only ever held in RAM. There is no Android
SpeechRecognizer, Google speech service or WebView in this pilot.

## Source pinning

- Rust engine: `dkaraush/tinyasr@39021c5372df3d311c9968583c60331e03ab097b` (API v10).
- Persian weights: `models/fa.tzf.gz`, 35,815,700 bytes,
  Git blob `548616f1c77cf1bc24e23b851b1d4f83310f2871`.
- VAD: `models/silero_vad.onnx.gz`, 1,936,861 bytes,
  Git blob `a7c248644718ed29544de783889463a292995045`.
- Both fetched over HTTPS from that exact commit, checked byte-by-byte against
  their Git blob hashes before decompression, and stored in private no-backup app files.
- The model is NOT downloaded during the APK build. Initial use needs internet; later uses work offline.
- Model and library carry GPL-3.0-or-later obligations; review distribution compliance before release.

## How to test

1. Build Android with Rust stable, `cargo-ndk`, Android SDK 36 / NDK:
   `cargo install cargo-ndk --locked`, `rustup target add aarch64-linux-android armv7-linux-androideabi`.
2. `gradle :app:testDebugUnitTest :app:assembleDebug`. Gradle builds ARM64 and ARMv7 native libraries automatically.
3. Open **ثبت هزینه** or **ثبت درآمد**; tap **ورود صوتی آزمایشی** and permit microphone.
4. On first use, allow downloading and verification; inspect the percentage indicator.
5. Say «ثبت هزینه دویست و پنجاه هزار تومان بابت ناهار». Stop explicitly or let the 30-second cap stop recording.
6. Confirm amount and note in the *existing* transaction form, choose an account/category, then tap the existing Save button.
7. Repeat with no network. Test microphone denied, interruption, silence, a long recording, corrupted download and app rotation.

The pilot does not silently post transactions. It preserves the full transcript as the editable note
(up to the existing 180-character limit). Number extraction is intentionally conservative.
It loads the model per transcription to simplify lifecycle/crash isolation; optimize model reuse
only after verifying successful operation on low-end phones.

## Promotion gate

Do not port to DivarFiling until physical-device tests pass: Galaxy A14 and another
ARM64 device; 16-kHz input support, memory use, inference latency, noisy speech,
permission rejection, no-network second run, and 20+ Persian financial utterances.
The CI checks compilation and parser tests, not real microphone accuracy.
