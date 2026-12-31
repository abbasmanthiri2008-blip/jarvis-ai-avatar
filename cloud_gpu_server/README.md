# JARVIS Mode B — Optional Cloud GPU Server (MuseTalk + LivePortrait)

## Why Cloud GPU? (Hardware Verification Summary)
| Engine | Key Weights | Minimum GPU | Typical 30 fps GPU | Android 8 GB Phone? |
| --- | --- | --- | --- | --- |
| **MuseTalk v1.5** | `unet.pth` (~3.4 GB) + VAE + Whisper | NVIDIA CUDA ≥ 4–8 GB VRAM (fp16) | V100 / RTX 4090 / L4 | **No** (no CUDA, shares RAM with Gemma 2) |
| **LivePortrait** | Appearance + Motion + Warping + SPADE | NVIDIA CUDA ≥ 4 GB VRAM (fp16) | RTX 3090 / 4090 / L4 | **No** (thermal throttling & OOM) |
| **Mode A (Local)** | MediaPipe FaceLandmarker (`3.6 MB`) + OpenGL ES 3.0 mesh | OpenGL ES 3.0+ mobile GPU | Any modern Android | **Yes** (< 50 MB RAM, 30–60 fps) |

## Cost Estimate (Self-Hosted On-Demand GPU)
- **NVIDIA T4 / L4 (16–24 GB VRAM)**: ~\$0.35–\$0.75/hr while active; configure idle **scale-to-zero** (e.g., Cloud Run GPU, Modal, RunPod Serverless) so idle cost is ~\$0.
- **NVIDIA RTX 4090 (24 GB VRAM)**: ~\$0.35–\$0.65/hr community GPU clouds.
- Example: 20 minutes of active Mode B video calls per day costs roughly **\$0.12–\$0.25/day**.

## Privacy & Security
- **Opt-in only**: Portraits and audio never leave your phone unless you switch to Mode B AND accept the in-app privacy consent dialog.
- **TLS/HTTPS enforced**: `CloudAvatarClient` refuses plain HTTP endpoints.
- **Encrypted API token**: Saved via AndroidX `EncryptedSharedPreferences` backed by Android Keystore (AES-256-GCM).
- **Ephemeral files**: Uploaded WAV audio is deleted immediately after rendering; delete cached portraits anytime with `DELETE /api/v1/avatars/{id}`.
- **No fake fallbacks**: Without CUDA + weights installed, `/api/v1/render` returns HTTP `503 MODEL_WEIGHTS_NOT_INSTALLED`.

## Quick Start (CUDA Linux Host)
```bash
export JARVIS_API_TOKEN="$(openssl rand -hex 32)"
export MUSETALK_DIR=/opt/MuseTalk
export LIVEPORTRAIT_DIR=/opt/LivePortrait
pip install -r requirements.txt
uvicorn server:app --host 0.0.0.0 --port 8443 --ssl-keyfile key.pem --ssl-certfile cert.pem
```
Then enter `https://<your-gpu-host>:8443` and your `JARVIS_API_TOKEN` inside **Avatar Studio → Mode B**.
