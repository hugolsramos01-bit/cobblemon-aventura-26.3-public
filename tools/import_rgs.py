"""Import Radical Gyms & Structures 0.7 into Aventura 26.3.

The pinned MIT datapack is verified before conversion. CobbleFurnies resources
are not copied; its block palette is mapped to vanilla 26.3 placeholders until
the furniture pass is selected. Command blocks follow the approved coordinate-specific migration plan;
server-side basis markers implement RCT challenges and elevators.

Requires the isolated nbtlib==2.0.4 tool environment used by other importers.
"""
from __future__ import annotations

from pathlib import Path
import gzip
import hashlib
import io
import json
import sys
import urllib.request
import zipfile
from collections import Counter
from rgs_plan import load_plan, runtime_arenas
from worldgen_policy import apply as apply_worldgen_policy

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "build/research/python"))
import nbtlib as n

SOURCE_URL = "https://cdn.modrinth.com/data/3sLJoaQH/versions/TWiuaa3o/Radical%20Gyms%20%20Structures%20-%20RGS.jar"
SOURCE_SHA256 = "44bde94c720a30390aa1f7474f3909c4195ae50818c7143fdb8c8ab70e62429c"
SOURCE = ROOT / "build/rgs-0.7-source.jar"
DEST = ROOT / "content/data/aventura"
REPORT = ROOT / "docs/research/rgs-0.7-import.json"

GYMS = {
    "pewter_gym": {"leader": "leader_brock_019e", "gem": "rock_gem", "name": "Pewter"},
    "cerulean_gym": {"leader": "leader_misty_019f", "gem": "water_gem", "name": "Cerulean"},
    "vermilion_gym": {"leader": "leader_lt_surge_01a0", "gem": "electric_gem", "name": "Vermilion"},
    "celadon_gym": {"leader": "leader_erika_01a1", "gem": "grass_gem", "name": "Celadon"},
    "fuchsia_gym": {"leader": "leader_koga_01a2", "gem": "poison_gem", "name": "Fuchsia"},
    "cinnabar_gym": {"leader": "leader_blaine_01a3", "gem": "fire_gem", "name": "Cinnabar"},
    "saffron_gym": {"leader": "leader_sabrina_01a4", "gem": "psychic_gem", "name": "Saffron"},
    "blackthorn_gym": {"leader": "leader_clair_004a", "gem": "dragon_gem", "name": "Blackthorn"},
}
LEAGUE = [
    {"id": "lorelei", "initial": "elite_four_lorelei_004e", "rematch": "elite_four_lorelei_004e", "gem": "ice_gem", "entry": (36, 29, 61), "rematch_pos": (36, 27, 33), "spawn": (36, 26, 36), "rematch_spawn": (36, 27, 34), "elevator": None},
    {"id": "bruno", "initial": "elite_four_bruno_0051", "rematch": "elite_four_bruno_0051", "gem": "fighting_gem", "entry": (36, 57, 61), "rematch_pos": (36, 57, 34), "spawn": (36, 54, 36), "rematch_spawn": (36, 57, 35), "elevator": (36, 37, 61, 20)},
    {"id": "agatha", "initial": "elite_four_agatha_0053", "rematch": "elite_four_agatha_0054", "gem": "poison_gem", "entry": (36, 85, 61), "rematch_pos": (36, 84, 34), "spawn": (36, 82, 36), "rematch_spawn": (36, 84, 35), "elevator": (36, 65, 61, 20)},
    {"id": "lance", "initial": "elite_four_lance_0057", "rematch": "elite_four_lance_0057", "gem": "dragon_gem", "entry": (36, 113, 61), "rematch_pos": (36, 112, 34), "spawn": (36, 110, 36), "rematch_spawn": (36, 112, 35), "elevator": (36, 93, 61, 20)},
    {"id": "champion", "initial": "champion_terry_01b8", "rematch": "champion_terry_01b8", "gem": "normal_gem", "entry": (36, 137, 61), "rematch_pos": (36, 136, 34), "spawn": (36, 134, 36), "rematch_spawn": (36, 136, 35), "elevator": (36, 121, 61, 16)},
]
ELEVATORS = [(36, 9, 61, 20)] + [entry["elevator"] for entry in LEAGUE if entry["elevator"]]

COLORS = {"light_gray": "light_gray", "light_blue": "light_blue"}
VANILLA_FURNITURE_MAP = {
    "vanilla_mosaic": "minecraft:polished_tuff",
    "spruce_wall_support": "minecraft:stripped_spruce_log",
    "statue_ancient": "minecraft:chiseled_stone_bricks",
    "tv": "minecraft:black_concrete",
        "bonsai_plant": "minecraft:azalea_leaves",
    "mini_topiary": "minecraft:azalea_leaves",
    "potted_pothos": "minecraft:potted_azalea_bush",
}


def pinned_source() -> bytes:
    if not SOURCE.exists():
        SOURCE.parent.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen(SOURCE_URL) as response:
            SOURCE.write_bytes(response.read())
    raw = SOURCE.read_bytes()
    digest = hashlib.sha256(raw).hexdigest()
    if digest != SOURCE_SHA256:
        raise ValueError(f"RGS 0.7 source hash mismatch: {digest}")
    return raw


def vanilla_state(source_state):
    """Return a valid vanilla 26.3 blockstate for an RGS source block."""
    block_id = str(source_state["Name"])
    if block_id in {"minecraft:command_block", "minecraft:chain_command_block",
                    "minecraft:repeating_command_block"}:
        raise ValueError("Command blocks require the approved coordinate-specific migration plan")
    if block_id.startswith("cobblefurnies:"):
        name = block_id.split(":", 1)[1]
        if name in {"bonsai_plant", "mini_topiary"}:
            return "minecraft:azalea_leaves", {"distance": "7", "persistent": "true", "waterlogged": "false"}
        if name in VANILLA_FURNITURE_MAP:
            return VANILLA_FURNITURE_MAP[name], {}
        color = next((candidate for candidate in (
            "black", "cyan", "green", "light_blue", "light_gray", "pink",
            "purple", "red", "white", "yellow") if name.startswith(candidate + "_")), None)
        if color:
            suffix = name[len(color) + 1:]
            if suffix in {"poke_wool", "poke_wool_carpet", "curtain"}:
                return (f"minecraft:{color}_{'carpet' if suffix == 'poke_wool_carpet' else 'wool'}", {})
            if suffix in {"sofa", "dark_chair", "dark_stool", "stool"}:
                props = source_state.get("Properties", {})
                facing = str(props.get("facing", "north"))
                return f"minecraft:{color}_wool_stairs", {
                    "facing": facing, "half": "bottom", "shape": "straight", "waterlogged": "false"
                }
            if suffix == "dark_table":
                return f"minecraft:{color}_wool_slab", {"type": "bottom", "waterlogged": "false"}
            if suffix in {"cabinetry"}:
                return ("minecraft:light_gray_concrete" if color == "light_gray"
                        else f"minecraft:{color}_concrete", {})
            if suffix == "lamp":
                return "minecraft:sea_lantern", {}
        raise ValueError(f"No vanilla mapping for CobbleFurnies block {block_id}")
    return block_id, {str(key): str(value) for key, value in source_state.get("Properties", {}).items()}


def put_marker(entities, pos, tag: str, entity_id: str = "minecraft:marker") -> None:
    x, y, z = pos
    entities.append(n.Compound({
        "pos": n.List[n.Double]([n.Double(x + 0.5), n.Double(y + 0.5), n.Double(z + 0.5)]),
        "blockPos": n.List[n.Int]([n.Int(x), n.Int(y), n.Int(z)]),
        "nbt": n.Compound({
            "id": n.String(entity_id),
            "Tags": n.List[n.String]([n.String(tag)]),
        }),
    }))


def macaw_state(source_state):
    """Map the furniture subset to registered states from Macaw's Furniture 26.3."""
    block_id = str(source_state["Name"])
    if not block_id.startswith("cobblefurnies:"):
        return vanilla_state(source_state)

    name = block_id.split(":", 1)[1]
    props = {str(key): str(value) for key, value in source_state.get("Properties", {}).items()}
    color = next((candidate for candidate in (
        "black", "cyan", "green", "light_blue", "light_gray", "pink",
        "purple", "red", "white", "yellow") if name.startswith(candidate + "_")), None)
    if color:
        suffix = name[len(color) + 1:]
        if suffix == "sofa":
            # Macaw's couch models have a different unrotated direction.
            # Rotate the previous conversion clockwise while preserving the row.
            source_facing = props.get("facing", "north")
            facing = {"north": "west", "east": "north", "south": "east", "west": "south"}[source_facing]
            shape = props.get("type", "single")
            return f"mcwfurnitures:{color}_couch", {
                "facing": facing,
                "shape": shape,
            }
        if suffix in {"stool", "dark_stool"}:
            return "mcwfurnitures:oak_stool_chair", {}

    if name == "purple_dark_chair":
        # Macaw's chair model has a different unrotated facing from the source:
        # both use the same backrest geometry, but CobbleFurnies north and
        # Macaw west select the unrotated model. Preserve the physical bearing.
        facing = props.get("facing", "north")
        facing = {"north": "west", "east": "north", "south": "east", "west": "south"}[facing]
        return "mcwfurnitures:dark_oak_chair", {"facing": facing}
    if name == "purple_dark_table":
        return "mcwfurnitures:dark_oak_end_table", {
            direction: props.get(direction, "false")
            for direction in ("north", "east", "south", "west")
        }
    if name == "red_cabinetry":
        return "mcwfurnitures:dark_oak_kitchen_cabinet", {
            "facing": props.get("facing", "north"),
            "hinge": "left" if props.get("shape") == "outer_corner_left" else "right",
        }
    if name == "light_gray_cabinetry":
        return "mcwfurnitures:birch_kitchen_cabinet", {
            "facing": props.get("facing", "north"),
            "hinge": "left" if props.get("shape") == "outer_corner_left" else "right",
        }

    return vanilla_state(source_state)


def convert_template(raw: bytes, template_id: str, state_mapper=vanilla_state):
    template = n.File.parse(io.BytesIO(gzip.decompress(raw)))
    source_palette = template["palette"]
    plan = load_plan()
    if plan['source']['sha256'] != SOURCE_SHA256:
        raise ValueError('RGS migration plan targets a different source archive')
    commands = {tuple(v['local_pos']): v for v in plan['cases'] if v['template'] == template_id}
    wires = {tuple(v['pos']): v for v in plan['auxiliary_wiring'] if v['template'] == template_id}
    target_palette = n.List[n.Compound]()
    state_lookup = {}
    replacement_histogram = Counter()
    source_blocks = len(template['blocks'])
    blocks = []
    seen_commands, seen_wires = set(), set()
    command_block_nbt_removed = 0

    def plain_state(state):
        return {'Name': str(state['Name']), 'Properties': {
            str(key): str(value) for key, value in state.get('Properties', {}).items()}}

    for block in template['blocks']:
        pos = tuple(map(int, block['pos']))
        source_state = source_palette[int(block['state'])]
        original = plain_state(source_state)
        source_id = original['Name']
        if pos in commands:
            expected = commands[pos]
            if (original != expected['source_blockstate']
                    or str(block.get('nbt', {}).get('Command', '')) != expected['source_command']
                    or int(block.get('nbt', {}).get('auto', 0)) != expected['source_auto']):
                raise ValueError(f'RGS command source changed at {template_id} {pos}')
            target = expected['planned_blockstate']
            seen_commands.add(pos)
            if 'nbt' in block:
                block.pop('nbt')
                command_block_nbt_removed += 1
        elif pos in wires:
            expected = wires[pos]
            if original != expected['source_blockstate']:
                raise ValueError(f'RGS wiring source changed at {template_id} {pos}')
            target = expected['planned_blockstate']
            seen_wires.add(pos)
        else:
            if 'command_block' in source_id or source_id == 'minecraft:redstone_wire':
                raise ValueError(f'Unplanned RGS circuit block at {template_id} {pos}')
            name, props = state_mapper(source_state)
            target = {'Name': name, 'Properties': props}
        if source_id.startswith('cobblefurnies:') and 'nbt' in block:
            block.pop('nbt')
        name = target['Name']
        props = target.get('Properties', {})
        key = json.dumps({'Name': name, 'Properties': props}, sort_keys=True)
        if key not in state_lookup:
            state_lookup[key] = len(target_palette)
            state = n.Compound({'Name': n.String(name)})
            if props:
                state['Properties'] = n.Compound({k: n.String(v) for k, v in sorted(props.items())})
            target_palette.append(state)
        block['state'] = n.Int(state_lookup[key])
        replacement_histogram[name] += 1
        blocks.append(block)
    if seen_commands != commands.keys() or seen_wires != wires.keys():
        raise ValueError(f'Incomplete RGS migration coverage for {template_id}')
    template['palette'] = target_palette
    template['blocks'] = n.List[n.Compound](blocks)
    entities = list(template.get('entities', []))
    # Three labeled points give the complete rotation/mirror basis. No fixed
    # world-X/Z offsets, proximity pairing of unrelated arenas or resettable UUIDs.
    for arena in runtime_arenas()['arenas']:
        if arena['template'] != template_id:
            continue
        x, y, z = arena['origin']
        for role, pos in [('root', (x,y,z)), ('axis_x', (x+1,y,z)), ('axis_z', (x,y,z+1))]:
            put_marker(entities, pos, f"aventura.rgs.v1.{role}.{arena['key']}")
    template['entities'] = n.List[n.Compound](entities)
    buffer = io.BytesIO()
    template.write(buffer)
    output = gzip.compress(buffer.getvalue(), mtime=0)
    return output, {
        "id": template_id,
        "dimensions": list(map(int, template["size"])),
        "source_blocks": source_blocks,
        "output_blocks": len(template["blocks"]),
        "entities": len(entities),
        "command_blocks_converted": len(seen_commands),
        "command_block_nbt_removed": command_block_nbt_removed,
        "redstone_circuit_slots_replaced": sum(v["circuit"] is not None for v in wires.values()),
        "isolated_redstone_wires_preserved": sum(v["circuit"] is None for v in wires.values()),
        "runtime_arena_markers": sum(a["template"] == template_id for a in runtime_arenas()["arenas"]) * 3,
        "replacement_blocks": replacement_histogram,
        "output_sha256": hashlib.sha256(output).hexdigest(),
    }


def main() -> None:
    raw = pinned_source()
    definitions = DEST / "rgs/arenas-v1.json"
    definitions.parent.mkdir(parents=True, exist_ok=True)
    definitions.write_text(json.dumps(runtime_arenas(), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    template_reports = []
    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        names = set(archive.namelist())
        for template_id in [*GYMS, "kanto_league"]:
            member = f"data/rgs/structure/{template_id}.nbt"
            converted, report = convert_template(archive.read(member), template_id)
            out = DEST / "structure/rgs" / f"{template_id}.nbt"
            out.parent.mkdir(parents=True, exist_ok=True)
            out.write_bytes(converted)
            template_reports.append(report)

        for name in [*GYMS, "kanto_league"]:
            for kind in ("structure", "structure_set", "template_pool"):
                member = f"data/rgs/worldgen/{kind}/{name}.json"
                value = json.loads(archive.read(member))
                serialized = json.dumps(value, ensure_ascii=False)
                serialized = serialized.replace("rgs:", "aventura:")
                value = json.loads(serialized)
                if kind == "template_pool":
                    value["name"] = f"aventura:rgs/{name}"
                    value["elements"][0]["element"]["location"] = f"aventura:rgs/{name}"
                elif kind == "structure":
                    value["biomes"] = f"#aventura:rgs/{name}"
                    value["start_pool"] = f"aventura:rgs/{name}"
                elif kind == "structure_set":
                    value["structures"][0]["structure"] = f"aventura:rgs/{name}"
                    apply_worldgen_policy(value["placement"], f"aventura:rgs/{name}")
                path = DEST / "worldgen" / kind / "rgs" / f"{name}.json"
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

            biome_member = f"data/rgs/tags/worldgen/biome/{name}.json"
            if biome_member in names:
                path = DEST / "tags/worldgen/biome/rgs" / f"{name}.json"
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(archive.read(biome_member))

        structure_tag = {"replace": False, "values": [f"aventura:rgs/{name}" for name in [*GYMS, "kanto_league"]]}
        tag_path = DEST / "tags/worldgen/structure/rgs_gyms.json"
        tag_path.parent.mkdir(parents=True, exist_ok=True)
        tag_path.write_text(json.dumps(structure_tag, indent=2) + "\n", encoding="utf-8")

    report = {
        "source": {"project": "Radical Gyms & Structures", "version": "0.7", "modrinth_version_id": "TWiuaa3o", "url": SOURCE_URL, "sha256": SOURCE_SHA256, "license": "MIT (as declared by Modrinth)"},
        "migration": "worldgen namespace rgs -> aventura; 288 command positions and 27 wire positions migrated by approved manifest; arena controllers use rotation/mirror basis markers; furniture uses the selected profile",
        "templates": template_reports,
        "structures": len(GYMS) + 1,
        "worldgen_source_resources": 37,
        "trainer_configs_not_copied": 8,
        "notes": ["RCT trainer settings are left to the RCT 26.3 port.", "Furniture replacements are temporary and documented separately; no CobbleFurnies assets are copied.", "The 649,936-block Kanto League template remains intact apart from command circuitry and palette migration."],
    }
    REPORT.parent.mkdir(parents=True, exist_ok=True)
    REPORT.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Imported {report['structures']} RGS structures from verified {SOURCE.name}")
    for entry in template_reports:
        print(f"  {entry['id']}: {entry['output_blocks']} blocks; {entry['entities']} markers; SHA256 {entry['output_sha256']}")
    print(f"Report: {REPORT}")


if __name__ == "__main__":
    main()
