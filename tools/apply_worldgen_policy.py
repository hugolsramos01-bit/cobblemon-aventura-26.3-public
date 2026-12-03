"""Apply the integrated frequency profile to checked-in structure-set JSON."""
from __future__ import annotations

import json
from pathlib import Path

from worldgen_policy import ROOT, apply


def main() -> None:
    data_root = ROOT / "content" / "data"
    changed = []
    for path in sorted(data_root.glob("*/worldgen/structure_set/**/*.json")):
        parts = path.relative_to(data_root).parts
        namespace = parts[0]
        relative = Path(*parts[3:]).with_suffix("")
        structure_id = f"{namespace}:{relative.as_posix()}"
        value = json.loads(path.read_text(encoding="utf-8"))
        placement = value.get("placement")
        if not isinstance(placement, dict):
            continue
        before = (placement.get("spacing"), placement.get("separation"))
        apply(placement, structure_id)
        after = (placement.get("spacing"), placement.get("separation"))
        if before != after:
            path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            changed.append((structure_id, before, after))
    for structure_id, before, after in changed:
        print(f"{structure_id}: {before[0]}/{before[1]} -> {after[0]}/{after[1]}")
    print(f"Applied centralized rates to {len(changed)} structure sets.")


if __name__ == "__main__":
    main()
