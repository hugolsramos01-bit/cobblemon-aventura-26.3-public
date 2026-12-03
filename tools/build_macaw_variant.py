"""Build a separate RGS Macaw's Furniture variant without copying Macaw assets."""
from __future__ import annotations

from collections import Counter
import hashlib
import io
import json
from pathlib import Path
import sys
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "build/research/python"))
sys.path.insert(0, str(ROOT / "tools"))
import nbtlib
import import_rgs

MACAW_URL = "https://cdn.modrinth.com/data/dtWC90iB/versions/8Z6HSCVW/mcw-furniture-3.4.2-mc26.3fabric.jar"
MACAW_JAR = ROOT / "build/dependencies/mcw-furniture-3.4.2-mc26.3fabric.jar"
MACAW_SHA256 = "cf5cd30cb19976260803427b6ff47a8dfbf770bab2fd15863bdf29a3fc1a36af"
BASE_JAR = ROOT / "build/libs/aventura-pilot-0.7.0-dev.jar"
BASE_PACK = ROOT / "build/dist/aventura-piloto-0.7.0-dev-mc26.3.zip"
VARIANT_JAR = ROOT / "build/libs/aventura-pilot-0.7.0-dev-macaw.jar"
VARIANT_PACK = ROOT / "build/dist/aventura-piloto-0.7.0-dev-mc26.3-macaw.zip"
OVERRIDES = ROOT / "build/macaw-variant"
REPORT = ROOT / "docs/research/rgs-macaw-0.7.0-dev.json"
TEMPLATE_IDS = [*import_rgs.GYMS, "kanto_league"]


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def parse_variant_key(key: str) -> dict[str, str]:
    return dict(part.split("=", 1) for part in key.split(",") if part)


def validate_states(macaw_archive: zipfile.ZipFile, palette_states: set[tuple[str, tuple[tuple[str, str], ...]]]) -> None:
    for block_id, property_items in sorted(palette_states):
        namespace, block = block_id.split(":", 1)
        if namespace != "mcwfurnitures":
            continue
        member = f"assets/{namespace}/blockstates/{block}.json"
        try:
            variants = json.loads(macaw_archive.read(member)).get("variants", {})
        except KeyError as error:
            raise ValueError(f"Macaw block is absent from pinned JAR: {block_id}") from error
        desired = dict(property_items)
        allowed = [parse_variant_key(key) for key in variants]
        if desired not in allowed:
            raise ValueError(f"Invalid Macaw state for {block_id}: {desired}; available state keys: {list(variants)[:8]}")


def validate_gym_sofa_orientation(source_archive: zipfile.ZipFile) -> None:
    """Check couch orientation, positions, and shape against the source."""
    for template_id in import_rgs.GYMS:
        raw = source_archive.read(f"data/rgs/structure/{template_id}.nbt")
        source_template = nbtlib.File.parse(io.BytesIO(__import__("gzip").decompress(raw)))
        source_palette = source_template["palette"]
        source_sofas = {
            tuple(map(int, block["pos"])): source_palette[int(block["state"])]
            for block in source_template["blocks"]
            if str(source_palette[int(block["state"])]["Name"]).endswith("_sofa")
        }
        converted, _ = import_rgs.convert_template(
            raw, template_id, import_rgs.macaw_state
        )
        template = nbtlib.File.parse(io.BytesIO(__import__("gzip").decompress(converted)))
        palette = template["palette"]
        source_positions = {tuple(map(int, block["pos"])) for block in source_template["blocks"]}
        target_positions = {tuple(map(int, block["pos"])) for block in template["blocks"]}
        if target_positions != source_positions:
            raise ValueError(f"Block coordinates changed in gym {template_id}")
        target_sofas = {
            tuple(map(int, block["pos"])): palette[int(block["state"])]
            for block in template["blocks"]
            if str(palette[int(block["state"])]["Name"]).endswith("_couch")
        }
        if set(target_sofas) != set(source_sofas):
            raise ValueError(f"Sofa coordinates changed in {template_id}")
        corrected_facing = {"north": "west", "east": "north", "south": "east", "west": "south"}
        for pos, source_state in source_sofas.items():
            source_properties = {str(key): str(value) for key, value in source_state.get("Properties", {}).items()}
            target_state = target_sofas[pos]
            target_properties = {str(key): str(value) for key, value in target_state.get("Properties", {}).items()}
            if target_properties.get("facing") != corrected_facing[source_properties.get("facing", "north")]:
                raise ValueError(f"Sofa at {template_id} {pos} has incorrect Macaw facing")
            if target_properties.get("shape") != source_properties.get("type", "single"):
                raise ValueError(f"Sofa segment changed at {template_id} {pos}")
        sofa_rows: dict[tuple[int, int], list[tuple[int, str, dict[str, str]]]] = {}
        for block in template["blocks"]:
            state = palette[int(block["state"])]
            block_id = str(state["Name"])
            if not block_id.startswith("mcwfurnitures:") or not block_id.endswith("_couch"):
                continue
            props = {str(key): str(value) for key, value in state.get("Properties", {}).items()}
            x, y, z = map(int, block["pos"])
            sofa_rows.setdefault((y, z), []).append((x, block_id, props))
        if len(sofa_rows) != 1:
            raise ValueError(f"Expected exactly one converted couch row in {template_id}, found {len(sofa_rows)}")
        row = next(iter(sofa_rows.values()))
        row.sort()
        if len(row) != 7 or [entry[0] for entry in row] != list(range(row[0][0], row[0][0] + 7)):
            raise ValueError(f"Converted couch row in {template_id} is not seven contiguous blocks")
        if any(props.get("facing") != "west" for _, _, props in row):
            raise ValueError(f"Converted couch row in {template_id} has incorrect Macaw facing")
        shapes = [props.get("shape") for _, _, props in row]
        if shapes != ["right", "middle", "middle", "middle", "middle", "middle", "left"]:
            raise ValueError(f"Converted couch end caps are misordered in {template_id}: {shapes}")


def write_variant_zip(base: Path, destination: Path, replacements: dict[str, bytes], transform=None) -> None:
    if not base.is_file():
        raise FileNotFoundError(f"Build the default RGS artifact first: {base}")
    destination.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(base, "r") as source, zipfile.ZipFile(destination, "w", zipfile.ZIP_DEFLATED) as target:
        for info in source.infolist():
            if info.filename in replacements:
                continue
            content = source.read(info.filename)
            if transform is not None:
                content = transform(info.filename, content)
            target.writestr(info, content)
        for member, content in replacements.items():
            info = zipfile.ZipInfo(member, date_time=(2026, 10, 22, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            target.writestr(info, content)


def template_overrides():
    if not MACAW_JAR.is_file():
        MACAW_JAR.parent.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen(MACAW_URL) as response:
            MACAW_JAR.write_bytes(response.read())
    macaw_bytes = MACAW_JAR.read_bytes()
    if sha256(macaw_bytes) != MACAW_SHA256:
        raise ValueError("Pinned Macaw's Furniture JAR hash mismatch")

    replacements: dict[str, bytes] = {}
    converted_reports = []
    all_states = set()
    source_bytes = import_rgs.pinned_source()
    with zipfile.ZipFile(io.BytesIO(source_bytes)) as source_archive, zipfile.ZipFile(io.BytesIO(macaw_bytes)) as macaw_archive:
        validate_gym_sofa_orientation(source_archive)
        for template_id in TEMPLATE_IDS:
            source_member = f"data/rgs/structure/{template_id}.nbt"
            converted, report = import_rgs.convert_template(
                source_archive.read(source_member), template_id, import_rgs.macaw_state
            )
            parsed = nbtlib.File.parse(io.BytesIO(__import__("gzip").decompress(converted)))
            for state in parsed["palette"]:
                props = tuple(sorted((str(key), str(value)) for key, value in state.get("Properties", {}).items()))
                all_states.add((str(state["Name"]), props))
            member = f"data/aventura/structure/rgs/{template_id}.nbt"
            replacements[member] = converted
            converted_reports.append(report)
        validate_states(macaw_archive, all_states)
        metadata = json.loads(macaw_archive.read("fabric.mod.json"))
        macaw_version = metadata["version"]
        if metadata["id"] != "mcwfurnitures" or macaw_version != "3.4.1":
            raise ValueError(f"Unexpected Macaw metadata: {metadata.get('id')} {macaw_version}")

    return replacements, converted_reports, all_states, macaw_version


def main(build_root=ROOT / 'build') -> None:
    base_jar = build_root / 'libs/aventura-pilot-0.7.0-dev.jar'
    base_pack = build_root / 'dist/aventura-piloto-0.7.0-dev-mc26.3.zip'
    variant_jar = build_root / 'libs/aventura-pilot-0.7.0-dev-macaw.jar'
    variant_pack = build_root / 'dist/aventura-piloto-0.7.0-dev-mc26.3-macaw.zip'
    replacements, converted_reports, all_states, macaw_version = template_overrides()

    def change_metadata(member: str, content: bytes) -> bytes:
        if member == "fabric.mod.json":
            data = json.loads(content)
            data["version"] = "0.7.0-dev-macaw"
            data["name"] = "Aventura — RGS (Macaw's Furniture)"
            data["depends"]["mcwfurnitures"] = ">=3.4.1"
            return (json.dumps(data, ensure_ascii=False, indent=2) + "\n").encode()
        return content

    write_variant_zip(base_jar, variant_jar, replacements, change_metadata)

    def change_pack(member: str, content: bytes) -> bytes:
        if member == "pack.mcmeta":
            data = json.loads(content)
            data["pack"]["description"] = "Aventura: RGS 0.7.0-dev — variante Macaw's Furniture (26.3)"
            return (json.dumps(data, ensure_ascii=False, indent=2) + "\n").encode()
        return content

    write_variant_zip(base_pack, variant_pack, replacements, change_pack)

    converted_totals = Counter()
    for item in converted_reports:
        converted_totals.update(item["replacement_blocks"])
    macaw_blocks = {name: count for name, count in converted_totals.items() if name.startswith("mcwfurnitures:")}
    report = {
        "variant": "macaw",
        "base": "Aventura 0.7.0-dev / Radical Gyms & Structures 0.7",
        "scope": "Static conversion and blockstate verification; no Minecraft client/server runtime test.",
        "placement_review": {
            "gym_couches": "Rotated each couch 90 degrees clockwise from the previous Macaw conversion, preserving positions and end-cap order.",
            "chairs_tables_cabinets": "Kept source coordinates and physical cardinal orientation; chair facing values are remapped to Macaw's model convention. Table connections and cabinet facing/hinges are preserved.",
            "runtime_visual_review": "Pending in a loaded Minecraft world.",
        },
        "dependency": {
            "project": "Macaw's Furniture",
            "modrinth_project_id": "dtWC90iB",
            "modrinth_version_id": "8Z6HSCVW",
            "filename": MACAW_JAR.name,
            "mod_id": "mcwfurnitures",
            "fabric_metadata_version": macaw_version,
            "sha256": MACAW_SHA256,
            "license": "All Rights Reserved; original JAR remains an external modpack dependency; no assets copied",
            "attribution": "https://modrinth.com/mod/macaws-furniture",
        },
        "converted_blocks": sum(macaw_blocks.values()),
        "converted_block_palette_counts": dict(sorted(macaw_blocks.items())),
        "source_curtains": "Remain vanilla in this variant. Macaw's Windows is not a required dependency.",
        "fallback": "Default vanilla artifact remains installable without Macaw. Skniro's Furniture is documented as an undeveloped future option.",
        "registered_states_checked": len(all_states),
        "templates": converted_reports,
        "artifacts": {
            "jar": {"path": str(variant_jar.relative_to(ROOT)), "sha256": sha256(variant_jar.read_bytes())},
            "datapack": {"path": str(variant_pack.relative_to(ROOT)), "sha256": sha256(variant_pack.read_bytes())},
        },
    }
    REPORT.parent.mkdir(parents=True, exist_ok=True)
    REPORT.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    for artifact in (variant_jar, variant_pack):
        digest = sha256(artifact.read_bytes())
        artifact.with_suffix(artifact.suffix + ".sha256").write_text(f"{digest}  {artifact.name}\n", encoding="utf-8")
        print(f"{artifact} SHA256 {digest}")
    print(f"Validated {len(all_states)} palette states against Macaw 3.4.2 file metadata 3.4.1")
    print(f"Converted {sum(macaw_blocks.values())} furniture blocks; report: {REPORT}")


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser()
    parser.add_argument('--build-root', type=Path, default=ROOT / 'build')
    main(parser.parse_args().build_root.resolve())
