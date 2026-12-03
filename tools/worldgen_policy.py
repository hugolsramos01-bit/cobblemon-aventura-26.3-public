"""Shared world-generation rates for the integrated test profile."""
from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
POLICY_PATH = ROOT / "packaging" / "worldgen-policy.json"


def rates(structure_id: str) -> tuple[int, int] | None:
    values = json.loads(POLICY_PATH.read_text(encoding="utf-8"))["structures"].get(structure_id)
    if values is None:
        return None
    spacing, separation = int(values["spacing"]), int(values["separation"])
    if spacing < 2 or separation < 1 or separation >= spacing:
        raise ValueError(f"Invalid random-spread policy for {structure_id}: {values}")
    return spacing, separation


def apply(placement: dict, structure_id: str) -> dict:
    selected = rates(structure_id)
    if selected is not None:
        placement["spacing"], placement["separation"] = selected
    return placement
