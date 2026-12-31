# JARVIS AI v0.3 — Realistic Human Avatar Engine

Upgrades `JARVIS_Android_Starter_v0.1` + `JARVIS_Core_v0.2_Gemma2_Tamil` by replacing the legacy 2D photo animation concept with a **real dual-mode avatar architecture**, while preserving Gemma 2 AI, Tamil offline voice, persistent memory, wake-word service, and safe Android automation.

## Key Capabilities
1. **Mode A — Local Lightweight Mode (On-Device, 8 GB RAM Optimized)**
   - **Bundled offline MediaPipe Face Landmarker** (`assets/face_landmarker.task`, 3.6 MB) detects **478 3D facial landmarks** on any uploaded portrait photograph — preserving identity, facial proportions, skin texture, hair, and eyes.
   - **Official 898-triangle canonical face mesh** (`assets/face_mesh_tris.bin`) stitched seamlessly with an outer halo & image-border ring (540 total vertices) so hair, neck, and shoulders deform cleanly with zero floating mask seams.
   - **OpenGL ES 3.0 real-time deformable mesh renderer**:
     - Audio-driven Tamil lip-sync using `TamilPhonemeMapper` (all Tamil vowels, vowel signs, consonants, bilabial `ப`/`ம` closure, pulli clusters, diphthongs `ஐ`/`ஔ`) + **real PCM WAV RMS energy** extracted from `TamilTts.synthesizeToFile()` via `AudioEnvelopeAnalyzer`.
     - Physically feathered inner oral cavity with soft upper-teeth/tongue hint rendered strictly inside the displaced inner lip polygon.
     - Natural eyelid blinking (variable intervals + occasional double blink), eye gaze tracking (iris UV displacement inside eye sockets following the user's front-camera face), eyebrows, Duchenne smiling, laughing, sad, angry, surprised, thinking expressions, and subtle 2.5D head motion + breathing.
     - **Toggleable Mesh Overlay** in Avatar Studio & Call screen so you can inspect the real 478 landmarks moving in real time.

2. **Mode B — Advanced Realistic Mode (Optional Cloud GPU: MuseTalk + LivePortrait)**
   - MuseTalk v1.5 (`unet.pth` ~3.4 GB + VAE + Whisper) and LivePortrait require NVIDIA CUDA GPUs (≥ 4–8 GB VRAM) and cannot run smoothly on an 8 GB mobile GPU alongside Gemma 2.
   - Full reference backend included in [`cloud_gpu_server/`](cloud_gpu_server/README.md) with TLS/HTTPS, Bearer API token authentication, Android Keystore (`EncryptedSharedPreferences`) storage, explicit privacy consent dialog, and honest `503 MODEL_WEIGHTS_NOT_INSTALLED` responses if run without CUDA/weights.

3. **Real-Time AI Video Call (Explicit Camera Permission)**
   - CameraX front/rear preview PiP with throttled (~6–8 fps) MediaPipe user face/emotion tracking (`UserVisualContext`) so JARVIS maintains eye gaze toward the user and reacts empathetically.

4. **Avatar Studio & System Modules**
   - Upload / replace portrait (EXIF-safe), live expression & Tamil lip-sync tester, animation quality (30/60 fps), emotion intensity, lip-sync sensitivity, A/V sync offset (ms), offline Tamil voice selector, hardware compatibility report, persistent SQLite memory, wake-word foreground service (`WakeWordService`), and confirmed safe Android automation (`AutomationManager`).

## Building
```bash
gradle testDebugUnitTest assembleDebug
```
Output APK: `app/build/outputs/apk/debug/app-debug.apk`

### Enabling On-Device Gemma 2 Native Inference (`libjarvis_llama.so`)
Clone `llama.cpp` before building with Android NDK + CMake 3.22.1:
```bash
git clone https://github.com/ggml-org/llama.cpp app/src/main/cpp/llama.cpp
gradle assembleDebug
```
When `app/src/main/cpp/llama.cpp` is absent, Gradle automatically skips native compilation and sets `BuildConfig.HAS_NATIVE_LLAMA = false` so the APK compiles and runs cleanly without `UnsatisfiedLinkError`.
