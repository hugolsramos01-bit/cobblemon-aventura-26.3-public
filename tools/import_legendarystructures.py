"""Import pinned LegendaryStructures templates; does not edit a Minecraft world.

Requires nbtlib==2.0.4 (and its numpy dependency). The normal JAR build uses the
already converted content/ file and does not require these Python packages.
"""
from pathlib import Path
import collections
import copy
import gzip
import hashlib
import io
import json
import sys
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
# Optional isolated tooling location used during the initial import.
sys.path.insert(0, str(ROOT / "build/research/python"))
import nbtlib as n

URL = "https://cdn.modrinth.com/data/2NfPx3S1/versions/V87eg5k6/legendarystructures-S-1.21_1.zip"
SHA512 = "e2ab3e73959afa1a69b54f3329ddaec3f73102ef540cb03630c7a6dfd38c52fa1572157e5ffe0e9b2014a44ed736814a342c59aee842ac7f8a3b85f811bdd642"
SUPPLEMENT_URL = "https://cdn.modrinth.com/data/2NfPx3S1/versions/r6Vw0BFY/legendarystructures-S-1.21_1.zip"
SUPPLEMENT_SHA256 = "41568237c337db0f24f2b06d43ea470c18632d0eb3ba32e20c08d8386a85b7d3"
CURSEFORGE_URL = "https://www.curseforge.com/api/v1/mods/1246299/files/6437832/download"
CURSEFORGE_SHA512 = SHA512
RESEARCH = ROOT / "build/research/legendarystructures-1.1.0"
ARCHIVE = ROOT / "build/legendarystructures-source.zip"
CURSEFORGE_ARCHIVE = ROOT / "build/legendarystructures-curseforge-1.1.0.zip"
SUPPLEMENT_ARCHIVE = ROOT / "build/research/legendarystructures-1.0.2.zip"
DEST = ROOT / "content/data/aventura/structure"
POOL_DEST = ROOT / "content/data/aventura/worldgen/template_pool"

# Original trigger coordinates were read from the pinned 1.1.0 NBT templates.
# Command blocks are removed; the pedestal and interaction entity replace the
# boss trigger block. Jigsaw connectors for internal encounter pools are kept.
ALTARS = {
    # The original trigger sat below a solid ice roof and spawned Articuno
    # seven blocks above it. Put the interactable altar on that upper pad.
    "ice_cave": ((50, 16, 49), "articuno"),
    "mesa_peak": ((65, 78, 86), "moltres"),
    "power_plant_upper": ((23, 0, 8), "zapdos"),
    # The source command block was hidden below the boss chamber. Put the
    # player-facing Mewtwo trigger on the visible coal-block dais instead.
    "team_rocket_hq": ((74, 6, 18), "mewtwo"),
}
GUARDIAN_ALTARS = {
    # The original command blocks spawned these guardians when a player entered
    # within 20 blocks. The interactions preserve their source locations and
    # provide persistent encounter identities for that proximity trigger.
    "team_rocket_hq": {
        (10, 1, 43): "blastoise",
        (23, 11, 63): "charizard",
        (96, 2, 63): "venusaur",
    },
}
HQ_TELEPORTS = {
    # Source buttons wired to the removed command blocks at (53, 3, 61) and
    # (53, 12, 61). Preserve the visible button locations as click targets.
    (53, 6, 59): "up",
    (53, 15, 59): "down",
}
PUZZLE_MARKER_TAGS = {
    "ice_cave": ("ice", "ice_stone"),
    "mesa_peak": ("fire", "fire_stone"),
    "power_plant_lower": ("power", "thunder_stone"),
}
TEMPLATES = {
    "ice_cave": "ice_cave",
    "mesa_peak": "mesa_peak",
    "power_plant_lower": "power_plant_lower",
    "power_plant_upper": "power_plant_upper",
    "sky_pillar": "sky_pillar",
    "team_rocket_hq": "team_rocket_hq",
}
POWER_ROOT_CONNECTOR = (22, 0, 24)
POWER_LOWER_CONNECTOR = (22, 5, 24)
SPAWN_POOLS = (
    "ice_cave_spawns", "mesa_peak_spawns", "power_plant_spawns", "sky_pillar_spawns",
)


def download_pinned(path, url, digest, algorithm):
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen(url) as response:
            path.write_bytes(response.read())
    raw = path.read_bytes()
    if hashlib.new(algorithm, raw).hexdigest() != digest:
        raise ValueError(f"Upstream ZIP does not match its pinned {algorithm} hash: {path.name}")
    return raw


def resource_id(value):
    return value.replace("legendarystructures:", "aventura:")


def remove_forge_attributes(template):
    removed = 0
    for entity in template.get("entities", []):
        entity_nbt = entity.get("nbt", {})
        attributes = entity_nbt.get("Attributes", [])
        kept = []
        for attribute in attributes:
            if str(attribute.get("Name", "")).startswith("forge:"):
                removed += 1
            else:
                kept.append(attribute)
        if attributes:
            entity_nbt["Attributes"] = n.List[n.Compound](kept)
    return removed


def restore_sky_pillar_jigsaws(source_raw: bytes) -> dict:
    """Merge the pinned source's encounter connectors into the adapted Sky Pillar."""
    source_zip = zipfile.ZipFile(io.BytesIO(source_raw))
    source = n.File.parse(io.BytesIO(gzip.decompress(
        source_zip.read("data/legendarystructures/structure/sky_pillar.nbt"))))
    output_path = DEST / "sky_pillar.nbt"
    target = n.File.parse(io.BytesIO(gzip.decompress(output_path.read_bytes())))
    target_palette = target["palette"]
    target_blocks = [block for block in target["blocks"]
                     if str(target_palette[int(block["state"])]["Name"]) != "minecraft:jigsaw"]
    source_palette = source["palette"]
    connectors = []
    for block in source["blocks"]:
        source_state = source_palette[int(block["state"])]
        if str(source_state["Name"]) != "minecraft:jigsaw":
            continue
        palette_index = next((index for index, state in enumerate(target_palette)
                              if state == source_state), None)
        if palette_index is None:
            target_palette.append(copy.deepcopy(source_state))
            palette_index = len(target_palette) - 1
        restored = copy.deepcopy(block)
        restored["state"] = n.Int(palette_index)
        block_nbt = restored.get("nbt")
        if block_nbt is None or str(block_nbt.get("pool", "")) != "legendarystructures:sky_pillar_spawns":
            continue
        block_nbt["pool"] = n.String("aventura:sky_pillar_spawns")
        block_nbt["target"] = n.String("aventura:pillar_pokemon_connector")
        target_blocks.append(restored)
        connectors.append(list(map(int, restored["pos"])))
    target["blocks"] = n.List[n.Compound](target_blocks)
    buffer = io.BytesIO()
    target.write(buffer)
    output_path.write_bytes(gzip.compress(buffer.getvalue(), mtime=0))
    return {
        "source": "LegendaryStructures 1.1.0",
        "positions": connectors,
        "count": len(connectors),
        "pool": "aventura:sky_pillar_spawns",
        "target": "aventura:pillar_pokemon_connector",
        "output_sha256": hashlib.sha256(output_path.read_bytes()).hexdigest(),
    }


def convert_spawn_piece(raw, name):
    template = n.File.parse(io.BytesIO(gzip.decompress(raw)))
    pokemon = template["entities"][0]["nbt"]["Pokemon"]

    # Cobblemon 1.8 uses split Pokemon codecs. The old 1.3.1 tags already have
    # the core values, while IVs gained Base/HyperTrained wrappers and the
    # current codec requires persistent/tera/dynamax fields. Convert the legacy
    # fields explicitly, then mark the result current to bypass obsolete fixes.
    old_ivs = pokemon["IVs"]
    base_ivs = n.Compound()
    for stat, value in old_ivs.items():
        base_ivs[f"cobblemon:{stat}"] = value
    pokemon["IVs"] = n.Compound({"Base": base_ivs, "HyperTrained": n.Compound()})
    old_evs = pokemon.get("EVs", n.Compound())
    pokemon["EVs"] = n.Compound({f"cobblemon:{stat}": value for stat, value in old_evs.items()})
    pokemon["PersistentData"] = n.Compound()
    pokemon["TeraType"] = n.String("cobblemon:normal")
    pokemon["DmaxLevel"] = n.Int(0)
    pokemon["GmaxFactor"] = n.Byte(0)
    pokemon["Tradeable"] = n.Byte(1)
    pokemon["cobblemon:data_version"] = n.Int(2)

    evolutions = pokemon.get("Evolutions")
    if evolutions and "Pending" in evolutions:
        pending = evolutions["Pending"]
        pokemon["Evolutions"] = n.Compound({
            "pending": pending.get("pending", n.List[n.Compound]([])),
            "progress": pending.get("progress", n.List[n.Compound]([])),
        })

    if "snake_pattern" in pokemon:
        pattern = pokemon["snake_pattern"]
        pokemon["Features"] = n.List[n.Compound]([n.Compound({
            "cobblemon:feature_id": n.String("snake_pattern"),
            "snake_pattern": n.String(str(pattern)),
        })])

    remove_forge_attributes(template)

    for block in template["blocks"]:
        block_nbt = block.get("nbt")
        if block_nbt and str(block_nbt.get("id")) == "minecraft:jigsaw":
            for field in ("name", "pool", "target"):
                if field in block_nbt:
                    block_nbt[field] = n.String(resource_id(str(block_nbt[field])))

    buffer = io.BytesIO()
    template.write(buffer)
    return gzip.compress(buffer.getvalue(), mtime=0)


def main():
    RESEARCH.mkdir(parents=True, exist_ok=True)
    raw = download_pinned(ARCHIVE, URL, SHA512, "sha512")
    curseforge_raw = download_pinned(CURSEFORGE_ARCHIVE, CURSEFORGE_URL,
                                     CURSEFORGE_SHA512, "sha512")
    if curseforge_raw != raw:
        raise ValueError("CurseForge 1.1.0 archive is not byte-identical to the pinned Modrinth archive")
    supplement_raw = download_pinned(SUPPLEMENT_ARCHIVE, SUPPLEMENT_URL,
                                     SUPPLEMENT_SHA256, "sha256")
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        source_names = set(z.namelist())
        pool_sources = {}
        piece_sources = {}
        source_files = {
            key: z.read(f"data/legendarystructures/structure/{upstream_name}.nbt")
            for key, upstream_name in TEMPLATES.items()
        }
        source_file_audit = []
        for member in sorted(name for name in source_names if not name.endswith("/")):
            output = []
            disposition = "converted"
            reason = "Source resource is migrated into the addon data pack."
            if member == "pack.mcmeta":
                output = ["pack.mcmeta"]
                disposition = "replaced"
                reason = "The addon supplies the Minecraft 26.3 pack metadata."
            elif member == "pack.png":
                disposition = "omitted"
                reason = "The standalone datapack selection icon is not used by the embedded addon data pack."
            elif member == "data/gamerules/function/load.mcfunction":
                disposition = "partially_migrated"
                reason = "The global commandBlockOutput gamerule is intentionally omitted to preserve each world's command feedback setting."
            elif member == "data/gamerules/function/tick.mcfunction":
                output = ["data/aventura/function/tick.mcfunction"]
                disposition = "adapted"
                reason = "Loaded-marker effects are ported; the Dawn Stone plus offhand Totem tree-marker trigger is preserved for compatible markers from other structures. The global commandBlockOutput gamerule is intentionally omitted."
            elif member.startswith("data/legendarystructures/structure/") and member.endswith(".nbt"):
                name = Path(member).stem
                if name == "power_plant_lower":
                    output = ["data/aventura/structure/power_plant_lower.nbt"]
                elif name == "power_plant_upper":
                    output = ["data/aventura/structure/power_plant_upper.nbt"]
                else:
                    output = [f"data/aventura/structure/{name}.nbt"]
            elif "/worldgen/" in member and member.endswith(".json"):
                output = [member.replace("data/legendarystructures/", "data/aventura/")]
                disposition = "namespace_migrated"
                reason = "The corresponding worldgen definition is regenerated by tools/build_pack.py with the source settings and aventura namespace."
            elif member == "data/minecraft/tags/function/load.json":
                output = ["data/minecraft/tags/function/load.json"]
                disposition = "merged"
                reason = "The source load tag resolves through the addon's combined load function."
            elif member == "data/minecraft/tags/function/tick.json":
                output = ["data/minecraft/tags/function/tick.json"]
                disposition = "merged"
                reason = "The source tick tag resolves through the addon's combined tick function."
            else:
                raise ValueError(f"Unaccounted LegendaryStructures source file: {member}")
            source_file_audit.append({
                "source": member,
                "disposition": disposition,
                "reason": reason,
                "outputs": output,
            })
        license_files = [x for x in z.namelist() if "license" in x.lower() or "copying" in x.lower()]
        with zipfile.ZipFile(io.BytesIO(supplement_raw)) as old:
            supplement_names = set(old.namelist())
            for pool_name in SPAWN_POOLS:
                member = f"data/legendarystructures/worldgen/template_pool/{pool_name}.json"
                if member not in source_names:
                    raise ValueError(f"Pinned 1.1.0 source is missing expected template pool: {pool_name}")
                source_pool = json.loads(z.read(member))
                pool_sources[pool_name] = source_pool
                for entry in source_pool.get("elements", []):
                    element = entry.get("element", {})
                    if element.get("element_type") != "minecraft:single_pool_element":
                        continue
                    location = element.get("location", "")
                    namespace, _, path = location.partition(":")
                    template_path = f"data/{namespace or 'minecraft'}/structure/{path}.nbt"
                    if template_path in source_names:
                        data = z.read(template_path)
                        source_version = "1.1.0"
                    elif template_path in supplement_names:
                        data = old.read(template_path)
                        source_version = "1.0.2"
                    else:
                        raise ValueError(f"Neither pinned archive contains required spawn template: {location}")
                    piece_sources[path] = (data, source_version)
    report = {
        "project": "https://modrinth.com/datapack/legendarystructures",
        "version_id": "V87eg5k6", "url": URL, "upstream_sha512": SHA512,
        "curseforge_source": {
            "project_id": 1246299, "file_id": 6437832, "url": CURSEFORGE_URL,
            "sha512": CURSEFORGE_SHA512, "byte_identical_to_modrinth": True,
            "license_declared_by_publisher": "All Rights Reserved",
        },
        "supplement_version_id": "r6Vw0BFY", "supplement_url": SUPPLEMENT_URL,
        "supplement_sha256": SUPPLEMENT_SHA256,
        "license_declarations": {
            "modrinth": "MIT License", "curseforge": "All Rights Reserved",
            "license_files_in_zip": license_files,
            "status": "conflicting publisher metadata; no license file in the byte-identical archives; redistribution rights remain unresolved",
        },
        "missing_template_pool_elements": [],
        "source_file_audit": source_file_audit,
        "source_file_counts": {
            disposition: sum(entry["disposition"] == disposition for entry in source_file_audit)
            for disposition in sorted({entry["disposition"] for entry in source_file_audit})
        },
        "restored_template_pool_elements": [],
        "spawn_pools": {},
        "templates": {},
        "source_trigger_inventory": {},
        "runtime_validation": "Historical evidence before the 2026-10-24 circuit cleanup; runtime revalidation pending. Minecraft 26.3 validation on 2026-10-22: sixteen required Gradle GameTests passed. A GameTest also loads all eleven structure templates and verifies that the three embedded chest loot references resolve to registered tables. Tests verify the pinned Sky Pillar source template, its duplicate pillar markers coalesced into one proximity trigger, exact torch and ambient-sound effects, Rayquaza level 70 at the source spawn position, persisted encounter identity, one-shot activation, all 42 barriers, all 11 redstone wires, the piston and all 16 jigsaws. Runtime checks compare the decoded biome sets/tags, generation steps, terrain adaptation, start-height providers, heightmaps, jigsaw pools/depth/expansion/distance, and random-spread spacing, separation, salt and type for all ten ported structures. The Legends Untold importer checks that the Sky Pillar processor list retains both source passes and their weathering outputs, and the actual Minecraft location trigger verifies the original Rayquaza structure/weather/light/stepping-block/Jade Orb predicate and reward. A separate test preserves the source tree-marker trigger requiring Dawn Stone in main hand and Totem of Undying in offhand. A new GameTest confirms all four Legends Untold encounters blocked after their advancements are awarded can be retried by clicking their pedestals after clearing the area. Forge-only entity attributes are removed. Visual placement and full survival progression remain pending. This importer itself does not launch Minecraft.",
    }
    DEST.mkdir(parents=True, exist_ok=True)
    POOL_DEST.mkdir(parents=True, exist_ok=True)
    for pool_name, pool in pool_sources.items():
        converted = dict(pool)
        converted["name"] = resource_id(converted["name"])
        converted["fallback"] = resource_id(converted["fallback"])
        for entry in converted.get("elements", []):
            element = entry.get("element", {})
            if "location" in element:
                element["location"] = resource_id(element["location"])
        pool_path = POOL_DEST / f"{pool_name}.json"
        pool_path.write_text(json.dumps(converted, indent=2) + "\n", encoding="utf-8")
        report["spawn_pools"][pool_name] = {
            "source": "LegendaryStructures 1.1.0",
            "entries": len(converted.get("elements", [])),
            "output_sha256": hashlib.sha256(pool_path.read_bytes()).hexdigest(),
        }
    for template_path, (source, source_version) in sorted(piece_sources.items()):
        output = convert_spawn_piece(source, template_path)
        relative = template_path.split(":", 1)[-1]
        output_path = DEST / f"{relative}.nbt"
        output_path.parent.mkdir(parents=True, exist_ok=True)
        output_path.write_bytes(output)
        report["restored_template_pool_elements"].append({
            "template": f"aventura:{relative}", "source_version": source_version,
            "source_sha256": hashlib.sha256(source).hexdigest(),
            "output_sha256": hashlib.sha256(output).hexdigest(),
        })
    for key, upstream_name in TEMPLATES.items():
        source = source_files[key]
        template = n.File.parse(io.BytesIO(gzip.decompress(source)))
        original_version = int(template["DataVersion"])
        original_size = list(map(int, template["size"]))
        removed_forge_attributes = remove_forge_attributes(template)
        palette = template["palette"]
        source_barrier_positions = [
            tuple(map(int, block["pos"])) for block in template["blocks"]
            if str(palette[int(block["state"])]["Name"]) == "minecraft:barrier"
        ]
        source_commands = []
        for source_block in template["blocks"]:
            source_block_name = str(palette[int(source_block["state"])]["Name"])
            if "command_block" in source_block_name:
                block_nbt = source_block.get("nbt", {})
                block_properties = palette[int(source_block["state"])].get("Properties", {})
                source_commands.append({
                    "position": list(map(int, source_block["pos"])),
                    "block": source_block_name,
                    "command": str(block_nbt.get("Command", "")),
                    "auto": bool(block_nbt.get("auto", 0)),
                    "conditional": str(block_properties.get("conditional", "false")) == "true",
                })
        source_markers = []
        for source_entity in template.get("entities", []):
            entity_nbt = source_entity.get("nbt", {})
            if str(entity_nbt.get("id", "")) == "minecraft:marker":
                source_markers.append({
                    "position": [float(value) for value in source_entity["pos"]],
                    "tags": [str(tag) for tag in entity_nbt.get("Tags", [])],
                })
        report["source_trigger_inventory"][key] = {
            "markers": source_markers,
            "command_blocks": source_commands,
        }

        def state(name):
            value = n.Compound({"Name": n.String(name)})
            for i, old in enumerate(palette):
                if old == value:
                    return i
            palette.append(value)
            return len(palette) - 1

        air = state("minecraft:air")
        pedestal = state("minecraft:crying_obsidian")
        removed = collections.Counter()
        altar = ALTARS.get(key)
        altar_pos, species = altar if altar else (None, None)
        guardians = GUARDIAN_ALTARS.get(key, {})
        kept_blocks = []
        for block in template["blocks"]:
            pos = tuple(map(int, block["pos"]))
            block_name = str(palette[int(block["state"])]["Name"])
            if altar_pos and pos == altar_pos:
                if species not in {"moltres", "zapdos"}:
                    block["state"] = n.Int(pedestal)
                block.pop("nbt", None)
                kept_blocks.append(block)
            elif pos in guardians:
                block["state"] = n.Int(pedestal)
                block.pop("nbt", None)
                kept_blocks.append(block)
            elif "command_block" in block_name or block_name in {
                    "minecraft:redstone_wire", "minecraft:repeater", "minecraft:piston"}:
                removed[block_name] += 1
                # Only the two embedded command blocks complete the pillar wall.
                # The disconnected circuit occupied a technical air cavity.
                block["state"] = n.Int(state("minecraft:mud_bricks")
                    if key == "sky_pillar" and "command_block" in block_name else air)
                block.pop("nbt", None)
                kept_blocks.append(block)
            elif block_name == "minecraft:jigsaw":
                block_nbt = block.get("nbt", {})
                pool = str(block_nbt.get("pool", ""))
                is_power_floor_connector = (
                    (key == "power_plant_upper" and pos == POWER_ROOT_CONNECTOR)
                    or (key == "power_plant_lower" and pos == POWER_LOWER_CONNECTOR)
                )
                if is_power_floor_connector:
                    if key == "power_plant_upper":
                        block_nbt["pool"] = n.String("aventura:power_plant_lower")
                    kept_blocks.append(block)
                elif pool.startswith("legendarystructures:") and pool.split(":", 1)[1] in SPAWN_POOLS:
                    for field in ("pool", "name", "target"):
                        if field in block_nbt:
                            block_nbt[field] = n.String(resource_id(str(block_nbt[field])))
                    kept_blocks.append(block)
                else:
                    removed[block_name] += 1
                    block["state"] = n.Int(air)
                    block.pop("nbt", None)
                    kept_blocks.append(block)
            else:
                kept_blocks.append(block)
        template["blocks"] = n.List[n.Compound](kept_blocks)

        if key == "team_rocket_hq":
            # Guardian triggers remain at their source offsets, while Mewtwo's
            # main trigger is moved onto the visible dais above its old command
            # block. Validate both ends so the altar cannot regress underground.
            by_pos = {tuple(map(int, block["pos"])): block for block in template["blocks"]}
            hidden_mewtwo = by_pos[(74, 2, 18)]
            visible_mewtwo = by_pos[(74, 6, 18)]
            if str(palette[int(hidden_mewtwo["state"])]["Name"]) != "minecraft:air":
                raise ValueError("HQ's old buried Mewtwo command block was not removed")
            if str(palette[int(visible_mewtwo["state"])]["Name"]) != "minecraft:crying_obsidian":
                raise ValueError("HQ's visible Mewtwo dais is missing its crying-obsidian pedestal")
            for x, y, z in guardians:
                hidden = by_pos[(x, y, z)]
                hidden["state"] = n.Int(air)
                visible = by_pos[(x, y + 2, z)]
                if str(palette[int(visible["state"])]["Name"]) != "minecraft:red_terracotta":
                    raise ValueError(f"HQ guardian floor changed at {(x, y + 2, z)}")
                visible["state"] = n.Int(pedestal)

        if key == "sky_pillar":
            # Merge the Legends Untold Jade Orb loot into one summit chest on
            # the canonical Sky Pillar, so the key item remains obtainable
            # after its duplicate structure stops generating naturally.
            summit_chest = next((block for block in template["blocks"]
                                 if tuple(map(int, block["pos"])) == (17, 67, 4)), None)
            if summit_chest is None or str(palette[int(summit_chest["state"])]["Name"]) != "minecraft:chest":
                raise ValueError("Canonical Sky Pillar summit chest moved; cannot merge Jade Orb loot")
            summit_chest["nbt"] = n.Compound({
                "id": n.String("minecraft:chest"),
                "LootTable": n.String("legends_untold:chests/sky_pillar"),
            })

        # Preserve every invisible barrier in the exact source location.
        output_barriers = [
            tuple(map(int, block["pos"])) for block in template["blocks"]
            if str(template["palette"][int(block["state"])]["Name"]) == "minecraft:barrier"
        ]
        if output_barriers != source_barrier_positions:
            raise ValueError(f"{key} must retain every source barrier at its original position")

        source_pillar_markers = [entity for entity in template.get("entities", [])
                                 if str(entity.get("nbt", {}).get("id", "")) == "minecraft:marker"
                                 and "pillar" in [str(tag) for tag in entity.get("nbt", {}).get("Tags", [])]]
        if key == "sky_pillar":
            actual = [[float(value) for value in entity["pos"]] for entity in source_pillar_markers]
            expected = [[17.5, 67.0, 16.5], [17.5, 67.0, 16.5]]
            if actual != expected:
                raise ValueError(f"Sky Pillar source marker inventory changed: {actual}")
            wires = [block for block in template["blocks"]
                     if str(template["palette"][int(block["state"])]["Name"]) == "minecraft:redstone_wire"]
            pistons = [block for block in template["blocks"]
                       if str(template["palette"][int(block["state"])]["Name"]) == "minecraft:piston"]
            if wires or pistons:
                raise ValueError("Sky Pillar must not retain its migrated command-block circuit")

        if key == "ice_cave":
            # Make the interaction obvious in the dark cave and leave the
            # original Articuno spawn volume open above the raised ice pad.
            by_pos = {tuple(map(int, block["pos"])): block for block in template["blocks"]}
            for x in range(47, 54):
                for z in range(46, 53):
                    pos = (x, 16, z)
                    block_name = ("minecraft:crying_obsidian" if pos == altar_pos else
                                  "minecraft:blue_ice" if x in (47, 53) or z in (46, 52) else
                                  "minecraft:packed_ice")
                    by_pos[pos] = n.Compound({"pos": n.List[n.Int](pos), "state": n.Int(state(block_name))})
            for pos in ((48, 17, 47), (52, 17, 47), (48, 17, 51), (52, 17, 51)):
                by_pos[pos] = n.Compound({"pos": n.List[n.Int](pos), "state": n.Int(state("minecraft:sea_lantern"))})
            # The encounter is deliberately above the altar; clear only its
            # five-by-five spawn column so roof blocks cannot reject it.
            for x in range(48, 53):
                for z in range(47, 52):
                    for y in range(18, 24):
                        pos = (x, y, z)
                        by_pos[pos] = n.Compound({"pos": n.List[n.Int](pos), "state": n.Int(air)})
            template["blocks"] = n.List[n.Compound](list(by_pos.values()))

        old_entities = list(template["entities"])
        # StructureTemplate drops vanilla marker entities while loading in
        # 26.3. Convert them to invisible, source-tagged interactions so the
        # imported tick logic can still find their positions and run effects.
        template["entities"] = n.List[n.Compound]([
            e for e in old_entities if str(e.get("nbt", {}).get("id")) != "minecraft:marker"
        ])
        added_entities = []
        interactions = []
        if altar_pos:
            version = {"moltres": "aventura.moltres.surface_v1", "zapdos": "aventura.zapdos.access_v1"}.get(species)
            interactions.append((altar_pos, ["aventura.altar", f"aventura.{species}"] + ([version] if version else [])
                                 + (["aventura.bird.natural_v1"] if species in {"moltres", "zapdos"} else [])))
        interactions.extend((pos, ["aventura.altar", "aventura.guardian",
                                   f"aventura.guardian.{guardian}"])
                            for pos, guardian in guardians.items())
        if key == "team_rocket_hq":
            interactions.extend((pos, ["aventura.altar", "aventura.teleport",
                                       f"aventura.teleport.{direction}"])
                                for pos, direction in HQ_TELEPORTS.items())
        puzzle_marker = PUZZLE_MARKER_TAGS.get(key)
        puzzle_point = 0
        if puzzle_marker:
            marker_tag, item_name = puzzle_marker
            for old_entity in old_entities:
                entity_nbt = old_entity.get("nbt", {})
                tags = [str(tag) for tag in entity_nbt.get("Tags", [])]
                if str(entity_nbt.get("id", "")) != "minecraft:marker" or marker_tag not in tags:
                    continue
                puzzle_point += 1
                marker_pos = [float(value) for value in old_entity["pos"]]
                template["entities"].append(n.Compound({
                    "pos": n.List[n.Double](marker_pos),
                    "blockPos": n.List[n.Int]([int(marker_pos[0] // 1), int(marker_pos[1] // 1),
                                                int(marker_pos[2] // 1)]),
                    "nbt": n.Compound({
                        "id": n.String("minecraft:interaction"),
                        "Tags": n.List[n.String]([
                            "aventura.altar", "aventura.puzzle", f"aventura.puzzle.{item_name}",
                            f"aventura.puzzle.{item_name}.{puzzle_point}",
                            f"aventura.source_marker.{marker_tag}",
                        ]),
                        "width": n.Float(1.2), "height": n.Float(1.0), "response": n.Byte(1),
                    }),
                }))
                added_entities.append("minecraft:interaction")
        converted_source_tags = set()
        coalesced_marker_count = 0
        for old_entity in old_entities:
            entity_nbt = old_entity.get("nbt", {})
            tags = [str(tag) for tag in entity_nbt.get("Tags", [])]
            if str(entity_nbt.get("id", "")) != "minecraft:marker":
                continue
            if puzzle_marker and puzzle_marker[0] in tags:
                continue
            marker_pos = [float(value) for value in old_entity["pos"]]
            for source_tag in tags:
                if key == "sky_pillar" and source_tag == "pillar":
                    if source_tag in converted_source_tags:
                        coalesced_marker_count += 1
                        continue
                    converted_source_tags.add(source_tag)
                    marker_tags = ["aventura.source_marker", "aventura.source_marker.pillar"]
                else:
                    marker_tags = ["aventura.source_marker", f"aventura.source_marker.{source_tag}"]
                template["entities"].append(n.Compound({
                    "pos": n.List[n.Double](marker_pos),
                    "blockPos": n.List[n.Int]([int(marker_pos[0] // 1), int(marker_pos[1] // 1),
                                                int(marker_pos[2] // 1)]),
                    "nbt": n.Compound({
                        "id": n.String("minecraft:interaction"),
                        "Tags": n.List[n.String](marker_tags),
                        "width": n.Float(0.1), "height": n.Float(0.1), "response": n.Byte(0),
                    }),
                }))
                added_entities.append("minecraft:interaction")
        if key == "sky_pillar":
            # The source pokespawnat command was at block (17,70,12). This
            # raised summit block was visually indistinguishable from its
            # granite platform, so turn it into a clear altar pedestal.
            # Keep the persistent interaction above the pedestal, clear of
            # the block, while preserving the original spawn height at y=73.
            altar_pos = (17, 71, 12)
            by_pos = {tuple(map(int, block["pos"])): block for block in template["blocks"]}
            if str(palette[int(by_pos[altar_pos]["state"])]["Name"]) != "minecraft:polished_granite":
                raise ValueError("Sky Pillar summit altar support changed; refusing to overwrite an unexpected block")
            by_pos[altar_pos] = n.Compound({"pos": n.List[n.Int](altar_pos),
                                            "state": n.Int(state("minecraft:chiseled_polished_blackstone"))})
            template["blocks"] = n.List[n.Compound](list(by_pos.values()))
            template["entities"].append(n.Compound({
                "pos": n.List[n.Double]([17.5, 72.0, 12.5]),
                "blockPos": n.List[n.Int]([17, 72, 12]),
                "nbt": n.Compound({
                    "id": n.String("minecraft:interaction"),
                    "Tags": n.List[n.String](["aventura.altar", "aventura.sky", "aventura.sky.altar_v1"]),
                    "width": n.Float(0.1), "height": n.Float(0.1), "response": n.Byte(0),
                }),
            }))
            added_entities.append("minecraft:interaction")
        for interaction_pos, tags in interactions:
            is_teleport = "aventura.teleport" in tags
            is_natural_bird = "aventura.bird.natural_v1" in tags
            entity_y_offset = .5 if is_teleport else 1.0
            entity_pos = [interaction_pos[0] + .5, interaction_pos[1] + entity_y_offset,
                          interaction_pos[2] + .5]
            template["entities"].append(n.Compound({
                "pos": n.List[n.Double](entity_pos),
                "blockPos": n.List[n.Int]([interaction_pos[0], interaction_pos[1] + (0 if is_teleport else 1),
                                            interaction_pos[2]]),
                "nbt": n.Compound({
                    "id": n.String("minecraft:interaction"),
                    "Tags": n.List[n.String](tags),
                    "width": n.Float(.1 if is_natural_bird else 1.0 if is_teleport else 1.5),
                    "height": n.Float(.1 if is_natural_bird else .9 if is_teleport else 3.0 if "aventura.guardian" in tags else 1.3),
                    "response": n.Byte(0 if is_natural_bird else 1),
                }),
            }))
            added_entities.append("minecraft:interaction")
        expected_points = 4 if puzzle_marker else 0
        if puzzle_point != expected_points:
            raise ValueError(f"Expected {expected_points} {puzzle_marker[0] if puzzle_marker else ''} puzzle markers in {key}, found {puzzle_point}")

        used = sorted({int(b["state"]) for b in template["blocks"]})
        remap = {old: i for i, old in enumerate(used)}
        template["palette"] = n.List[n.Compound]([palette[i] for i in used])
        for block in template["blocks"]:
            block["state"] = n.Int(remap[int(block["state"])])
        buffer = io.BytesIO()
        template.write(buffer)
        output_path = DEST / f"{key}.nbt"
        output_path.write_bytes(gzip.compress(buffer.getvalue(), mtime=0))
        report["templates"][key] = {
            "source_sha256": hashlib.sha256(source).hexdigest(),
            "output_sha256": hashlib.sha256(output_path.read_bytes()).hexdigest(),
            "original_size": original_size, "output_size": list(map(int, template["size"])),
            "retained_data_version": original_version,
            "removed_forge_attributes": removed_forge_attributes,
            "removed_blocks": dict(removed),
            "retained_barriers": [list(pos) for pos in output_barriers],
            "retained_redstone_wires": sum(
                str(template["palette"][int(block["state"])]["Name"]) == "minecraft:redstone_wire"
                for block in template["blocks"]) if key == "sky_pillar" else 0,
            "retained_pistons": sum(
                str(template["palette"][int(block["state"])]["Name"]) == "minecraft:piston"
                for block in template["blocks"]) if key == "sky_pillar" else 0,
            "coalesced_source_markers": coalesced_marker_count,
            "removed_markers": sum(
                str(e.get("nbt", {}).get("id")) == "minecraft:marker" for e in old_entities
            ),
            "converted_source_markers": sum(
                str(e.get("nbt", {}).get("id")) == "minecraft:marker" for e in old_entities
            ) - coalesced_marker_count,
            "added_entities": added_entities,
        }
        if key == "team_rocket_hq":
            report["templates"][key]["mewtwo_altar"] = {
                "old_trigger_removed": [74, 2, 18],
                "visible_pedestal": [74, 6, 18],
                "interaction_center": [74.5, 7.0, 18.5],
            }
    report["sky_pillar_jigsaw_connectors"] = restore_sky_pillar_jigsaws(raw)
    report_path = ROOT / "docs/research/legendarystructures-import.json"
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
