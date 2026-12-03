"""Inventory the League template without modifying structures or worlds."""
from __future__ import annotations

import collections
import gzip
import hashlib
import io
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "build/research/python"))
import nbtlib

TEMPLATE = ROOT / "content/data/aventura/structure/rgs/kanto_league.nbt"
REPORT = ROOT / "docs/research/rgs-league-profile-2026-11-01.json"


def main() -> None:
    compressed = TEMPLATE.read_bytes()
    raw = gzip.decompress(compressed)
    template = nbtlib.File.parse(io.BytesIO(raw))
    palette = template["palette"]
    size = list(map(int, template["size"]))
    states: collections.Counter[str] = collections.Counter()
    bands: collections.Counter[str] = collections.Counter()
    slices: collections.Counter[str] = collections.Counter()
    block_entities: collections.Counter[str] = collections.Counter()
    for block in template["blocks"]:
        x, y, z = map(int, block["pos"])
        name = str(palette[int(block["state"])]["Name"])
        states[name] += 1
        bands[f"{y // 16 * 16}-{y // 16 * 16 + 15}"] += 1
        # Matches the benchmark origin at x=5000,z=5000 (8 mod 16).
        slices[f"{(x + 8) // 16},{(z + 8) // 16}"] += 1
        if "nbt" in block:
            block_entities[str(block["nbt"].get("id", "<unknown>"))] += 1
    entities = collections.Counter(str(entry["nbt"].get("id", "<unknown>"))
                                   for entry in template.get("entities", []))
    total = len(template["blocks"])
    report = {
        "template": str(TEMPLATE.relative_to(ROOT)),
        "sha256": hashlib.sha256(compressed).hexdigest(),
        "compressed_bytes": len(compressed), "uncompressed_nbt_bytes": len(raw),
        "size": size, "bounding_volume": size[0] * size[1] * size[2],
        "explicit_positions": total,
        "unspecified_positions": size[0] * size[1] * size[2] - total,
        "air_positions": states["minecraft:air"],
        "block_counts": dict(states.most_common()),
        "block_entity_counts": dict(block_entities), "entity_counts": dict(entities),
        "positions_by_vertical_band": dict(bands),
        "positions_by_chunk_slice_for_origin_mod_16_8_8": dict(slices),
        "note": "Explicit air can carve rooms; unspecified positions do not imply air. Counts are not tick timings.",
    }
    REPORT.parent.mkdir(parents=True, exist_ok=True)
    REPORT.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"{REPORT}: {total} positions, {states['minecraft:air']} explicit air, {len(slices)} chunk slices")


if __name__ == "__main__":
    main()
