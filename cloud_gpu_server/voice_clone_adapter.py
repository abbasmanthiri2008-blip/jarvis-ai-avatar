"""
Honest optional adapter for zero-shot reference voice cloning on a Cloud GPU server
(e.g. Coqui XTTS-v2, F5-TTS, or CosyVoice).

Returns structured unavailable status when CUDA/model weights are not installed,
never fabricating cloned speech audio.
"""

from pathlib import Path
from typing import Optional


class VoiceCloneAdapter:
    def __init__(self, backend: str = "xtts-v2", model_dir: Optional[str] = None):
        self.backend = backend
        self.model_dir = Path(model_dir) if model_dir else None
        self.ready = False
        self.reason = "Zero-shot voice cloning weights not loaded (install XTTS-v2 / F5-TTS / CosyVoice on CUDA GPU)."

    def status(self) -> dict:
        return {
            "backend": self.backend,
            "ready": self.ready,
            "message": "Ready" if self.ready else self.reason,
        }

    def synthesize(self, text: str, reference_wav_path: str, language: str = "ta") -> bytes:
        raise RuntimeError(self.reason)
