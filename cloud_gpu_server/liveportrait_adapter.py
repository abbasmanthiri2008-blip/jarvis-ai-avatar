"""Real LivePortrait adapter for expressive facial animation & head movement."""

from __future__ import annotations

import os
import subprocess
from pathlib import Path


class LivePortraitAdapter:
    def __init__(self) -> None:
        self.repo_dir = Path(os.environ.get("LIVEPORTRAIT_DIR", "/opt/LivePortrait"))
        self.weights_dir = self.repo_dir / "pretrained_weights" / "liveportrait"
        self.driving_dir = Path(os.environ.get("LIVEPORTRAIT_DRIVING_DIR", "/opt/LivePortrait/assets/driving"))

    def check_ready(self) -> tuple[bool, str]:
        try:
            import torch

            if not torch.cuda.is_available():
                return False, "No NVIDIA CUDA GPU"
        except ImportError:
            return False, "PyTorch CUDA not installed"

        if not self.weights_dir.exists():
            return False, f"Missing LivePortrait weights in {self.weights_dir}"
        return True, "Ready"

    def apply_emotion(
        self,
        portrait_path: Path,
        emotion: str,
        intensity: float,
        output_path: Path,
    ) -> Path:
        driving_clip = self.driving_dir / f"{emotion.lower()}.pkl"
        if not driving_clip.exists():
            # Keep base portrait cleanly if emotion driving template wasn't installed
            return portrait_path
        cmd = [
            "python3",
            str(self.repo_dir / "inference.py"),
            "-s",
            str(portrait_path),
            "-d",
            str(driving_clip),
            "-o",
            str(output_path.parent),
            "--driving_multiplier",
            f"{intensity:.2f}",
        ]
        subprocess.run(cmd, check=True, cwd=str(self.repo_dir))
        return output_path if output_path.exists() else portrait_path
