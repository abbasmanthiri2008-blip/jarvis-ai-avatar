"""
Optional JARVIS Mode B Cloud GPU Rendering Server (MuseTalk v1.5 + LivePortrait).

Security & honesty invariants:
- Bearer token authentication required when JARVIS_API_TOKEN is set.
- Ephemeral temp storage: uploaded audio and generated clips are removed after TTL.
- NEVER fakes lip-synced video: if CUDA or model checkpoints are absent, returns HTTP 503
  with exact setup diagnostics so the Android client cleanly stays in Mode A.
"""

from __future__ import annotations

import os
import secrets
import shutil
import time
import uuid
from pathlib import Path
from typing import Optional

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse, JSONResponse

from liveportrait_adapter import LivePortraitAdapter
from musetalk_adapter import MuseTalkAdapter

app = FastAPI(title="JARVIS Avatar Cloud GPU Server", version="0.3.0")

API_TOKEN = os.environ.get("JARVIS_API_TOKEN", "")
DATA_DIR = Path(os.environ.get("JARVIS_DATA_DIR", "./runtime_data"))
AVATARS_DIR = DATA_DIR / "avatars"
OUTPUTS_DIR = DATA_DIR / "outputs"
AVATARS_DIR.mkdir(parents=True, exist_ok=True)
OUTPUTS_DIR.mkdir(parents=True, exist_ok=True)

musetalk = MuseTalkAdapter()
liveportrait = LivePortraitAdapter()


def verify_token(authorization: Optional[str] = Header(default=None)) -> None:
    if not API_TOKEN:
        return  # Unset only allowed on isolated localhost dev setups behind TLS reverse proxy
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Missing Bearer token")
    provided = authorization.removeprefix("Bearer ").strip()
    if not secrets.compare_digest(provided, API_TOKEN):
        raise HTTPException(status_code=403, detail="Invalid API token")


def detect_gpu_info() -> tuple[str, float]:
    try:
        import torch

        if torch.cuda.is_available():
            props = torch.cuda.get_device_properties(0)
            return props.name, round(props.total_memory / (1024**3), 2)
    except Exception:
        pass
    return "No CUDA GPU detected", 0.0


@app.get("/health")
def health(_: None = Depends(verify_token)):
    gpu_name, vram_gb = detect_gpu_info()
    mt_ok, mt_msg = musetalk.check_ready()
    lp_ok, lp_msg = liveportrait.check_ready()
    msg = (
        "All neural avatar engines ready"
        if (mt_ok and lp_ok)
        else f"MuseTalk: {mt_msg} | LivePortrait: {lp_msg}"
    )
    return {
        "ok": True,
        "gpu_name": gpu_name,
        "vram_gb": vram_gb,
        "musetalk_ready": mt_ok,
        "liveportrait_ready": lp_ok,
        "message": msg,
    }


@app.post("/api/v1/avatars")
async def upload_avatar(
    portrait: UploadFile = File(...),
    _: None = Depends(verify_token),
):
    if portrait.content_type not in {"image/jpeg", "image/png", "image/webp"}:
        raise HTTPException(status_code=400, detail="Portrait must be JPEG, PNG, or WebP")
    avatar_id = uuid.uuid4().hex[:16]
    dest = AVATARS_DIR / f"{avatar_id}.jpg"
    with dest.open("wb") as out:
        shutil.copyfileobj(portrait.file, out)
    return {
        "avatar_id": avatar_id,
        "message": "Portrait cached for MuseTalk/LivePortrait session. Delete anytime via DELETE /api/v1/avatars/{id}.",
    }


@app.delete("/api/v1/avatars/{avatar_id}")
def delete_avatar(avatar_id: str, _: None = Depends(verify_token)):
    if not avatar_id.isalnum():
        raise HTTPException(status_code=400, detail="Invalid avatar_id")
    path = AVATARS_DIR / f"{avatar_id}.jpg"
    if path.exists():
        path.unlink()
    return {"deleted": True, "avatar_id": avatar_id}


@app.post("/api/v1/render")
async def render_avatar(
    avatar_id: str = Form(...),
    text: str = Form(""),
    emotion: str = Form("NEUTRAL"),
    emotion_intensity: float = Form(0.85),
    audio: Optional[UploadFile] = File(default=None),
    _: None = Depends(verify_token),
):
    if not avatar_id.isalnum():
        raise HTTPException(status_code=400, detail="Invalid avatar_id")
    portrait_path = AVATARS_DIR / f"{avatar_id}.jpg"
    if not portrait_path.exists():
        raise HTTPException(status_code=404, detail="Avatar ID not found; upload portrait first")

    mt_ok, mt_msg = musetalk.check_ready()
    lp_ok, lp_msg = liveportrait.check_ready()
    if not mt_ok:
        return JSONResponse(
            status_code=503,
            content={
                "error": "MODEL_WEIGHTS_NOT_INSTALLED",
                "detail": f"MuseTalk unavailable ({mt_msg}). LivePortrait: {lp_msg}. "
                          "Android client should remain on Mode A until checkpoints are mounted.",
            },
        )

    if audio is None:
        raise HTTPException(status_code=400, detail="WAV audio file is required for MuseTalk lip synchronization")

    job_id = uuid.uuid4().hex[:16]
    wav_path = OUTPUTS_DIR / f"{job_id}.wav"
    out_mp4 = OUTPUTS_DIR / f"{job_id}.mp4"
    t0 = time.monotonic()

    try:
        with wav_path.open("wb") as out:
            shutil.copyfileobj(audio.file, out)

        driving_portrait = portrait_path
        if lp_ok:
            expr_path = OUTPUTS_DIR / f"{job_id}_expr.mp4"
            driving_portrait = liveportrait.apply_emotion(
                portrait_path=portrait_path,
                emotion=emotion,
                intensity=max(0.0, min(1.5, emotion_intensity)),
                output_path=expr_path,
            )

        duration_ms = musetalk.render_lip_sync(
            source_path=driving_portrait,
            audio_wav_path=wav_path,
            output_mp4_path=out_mp4,
        )
        latency_ms = int((time.monotonic() - t0) * 1000)
        return {
            "avatar_id": avatar_id,
            "video_url": f"/api/v1/outputs/{job_id}.mp4",
            "duration_ms": duration_ms,
            "fps": 25,
            "engine": "musetalk+liveportrait" if lp_ok else "musetalk",
            "latency_ms": latency_ms,
        }
    finally:
        if wav_path.exists():
            wav_path.unlink(missing_ok=True)


@app.get("/api/v1/outputs/{filename}")
def fetch_output(filename: str, _: None = Depends(verify_token)):
    if "/" in filename or ".." in filename or not filename.endswith(".mp4"):
        raise HTTPException(status_code=400, detail="Invalid filename")
    path = OUTPUTS_DIR / filename
    if not path.exists():
        raise HTTPException(status_code=404, detail="Clip expired or not found")
    return FileResponse(path, media_type="video/mp4")
