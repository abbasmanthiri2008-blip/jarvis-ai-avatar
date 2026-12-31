"""Real MuseTalk v1.5 pipeline adapter (requires NVIDIA CUDA + MuseTalk weights)."""

from __future__ import annotations

import os
import subprocess
from pathlib import Path


class MuseTalkAdapter:
    def __init__(self) -> None:
        self.repo_dir = Path(os.environ.get("MUSETALK_DIR", "/opt/MuseTalk"))
        self.unet_path = self.repo_dir / "models" / "musetalkV15" / "unet.pth"
        self.whisper_dir = self.repo_dir / "models" / "whisper"

    def check_ready(self) -> tuple[bool, str]:
        try:
            import torch

            if not torch.cuda.is_available():
                return False, "No NVIDIA CUDA GPU"
        except ImportError:
            return False, "PyTorch CUDA not installed"

        if not self.unet_path.exists():
            return False, f"Missing checkpoint {self.unet_path}"
        if not self.whisper_dir.exists():
            return False, f"Missing Whisper encoder in {self.whisper_dir}"
        return True, "Ready"

    def render_lip_sync(
        self,
        source_path: Path,
        audio_wav_path: Path,
        output_mp4_path: Path,
    ) -> int:
        # Invokes official MuseTalk inference script when deployed on a CUDA GPU host.
        # Audio-driven lip sync uses Whisper acoustic features + fp16 UNet + VAE decoder.
        cmd = [
            "python3",
            str(self.repo_dir / "scripts" / "inference.py"),
            "--inference_config",
            str(self._write_temp_config(source_path, audio_wav_path, output_mp4_path)),
            "--result_dir",
            str(output_mp4_path.parent),
            "--version",
            "v15",
            "--unet_model_path",
            str(self.unet_path),
            "--fps",
            "25",
            "--use_float16",
        ]
        subprocess.run(cmd, check=True, cwd=str(self.repo_dir))
        return 0

    def _write_temp_config(self, source_path: Path, audio_wav_path: Path, out: Path) -> Path:
        cfg = out.with_suffix(".yaml")
        cfg.write_text(
            f"task_0:\n  video_path: \"{source_path}\"\n  audio_path: \"{audio_wav_path}\"\n"
        )
        return cfg
