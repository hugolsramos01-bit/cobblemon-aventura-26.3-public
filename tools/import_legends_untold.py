"""Import the pinned Legends Untold 2.2 datapack into the 26.3 addon.

The upstream datapack is CC0-1.0. This importer verifies the exact upstream
archive before adapting its data. It removes the optional Waystones blocks
without a teleport replacement and translates TSF Item Core's three items to
vanilla item stacks carrying namespaced custom data; no world is modified.

Requires nbtlib==2.0.4 (and numpy). Install it in the isolated build/research
environment; ordinary builds use the checked-in converted files.
"""
from __future__ import annotations

from pathlib import Path
import copy
import gzip
import hashlib
import io
import json
import sys
import urllib.request
import zipfile
from worldgen_policy import apply as apply_worldgen_policy

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "build/research/python"))
import nbtlib as n

URL = "https://cdn.modrinth.com/data/FuRL3fNw/versions/C38ko2j2/Legends%20Untold%20v2.2.zip"
SHA512 = "e19c403c355d29c8ecaac31adb07165122e8aa0122d1aa8d5a61533ee81e3e2b70b59b27749907fe2a2363ca116649b6b15cd7bdcd5ea73e295b750340d153f3"
ARCHIVE = ROOT / "build/legends-untold-v2.2-source.zip"
DEST = ROOT / "content"
REPORT = ROOT / "docs/research/legends-untold-v2.2-import.json"

ITEMS = {
    "jade_orb": ("minecraft:echo_shard", "Jade Orb"),
    "mew_dna": ("minecraft:paper", "Mew DNA"),
    "comet_shard": ("minecraft:nether_star", "Comet Shard"),
}

# One persistent encounter anchor per imported structure. Coordinates are
# relative to each structure template. The dens keep their original lit
# centerpiece; the other three receive a visible crying-obsidian pedestal.
ENCOUNTER_ALTARS = {
    "mew_ruins": ((15, 3, 13), "mew", True),
    "xerneas_tree": ((16, 4, 18), "xerneas", True),
    "water_den": ((13, 1, 13), "walkingwake", False),
    "psychic_den": ((13, 1, 13), "ironleaves", False),
    "sky_pillar": ((6, 29, 8), "rayquaza", True),
}


def download_source() -> bytes:
    if not ARCHIVE.is_file():
        ARCHIVE.parent.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen(URL) as response:
            ARCHIVE.write_bytes(response.read())
    raw = ARCHIVE.read_bytes()
    digest = hashlib.sha512(raw).hexdigest()
    if digest != SHA512:
        raise ValueError(f"Pinned Legends Untold source hash mismatch: {digest}")
    return raw


def item_components(key: str) -> dict[str, object]:
    _, display = ITEMS[key]
    return {
        "minecraft:custom_data": {"aventura": {"legends_untold_item": key}},
        "minecraft:item_name": {"text": display, "color": "aqua"},
        "minecraft:item_model": f"legends_untold:{key}",
        "minecraft:max_stack_size": 1,
    }


def item_command(key: str) -> str:
    _, display = ITEMS[key]
    return (
        "minecraft:custom_data={aventura:{legends_untold_item:\"" + key + "\"}},"
        "minecraft:item_name={text:\"" + display + "\",color:\"aqua\"},"
        'minecraft:item_model="legends_untold:' + key + '",'
        "minecraft:max_stack_size=1"
    )


def convert_loot(value: object) -> object:
    """Replace the unavailable TSF Item Core registry items with tagged items."""
    if isinstance(value, list):
        return [convert_loot(v) for v in value]
    if not isinstance(value, dict):
        return value
    result = {key: convert_loot(item) for key, item in value.items()}
    components = result.get("components")
    if isinstance(components, dict) and "minecraft:custom_model_data" in components:
        # This source's old integer component only selected a legacy model
        # override. Its 26.3 item_model component is supplied by the port.
        components.pop("minecraft:custom_model_data")
        components.setdefault("minecraft:item_model", "legends_untold:comet_shard")
    name = result.get("name")
    if isinstance(name, str) and name.startswith("tsfitemcore:"):
        key = name.split(":", 1)[1]
        if key not in ITEMS:
            raise ValueError(f"Unmapped TSF Item Core item {name}")
        result["name"] = ITEMS[key][0]
        functions = result.setdefault("functions", [])
        if not isinstance(functions, list):
            raise ValueError(f"Unexpected loot functions for {name}")
        functions.append({"function": "minecraft:set_components", "components": item_components(key)})
    return result


def upgrade_loot_26_3(value: object, parent_key: str = "") -> object:
    """Translate legacy loot-table/condition shorthand to the 26.3 codecs."""
    if isinstance(value, list):
        return [upgrade_loot_26_3(child, parent_key) for child in value]
    if not isinstance(value, dict):
        return value

    result = dict(value)
    # 26.3 uses explicit context number-provider types. The old {min,max}
    # shorthand is no longer accepted for context-sensitive rolls/counts.
    if parent_key in {"rolls", "bonus_rolls", "count", "levels", "amount"} \
            and "min" in result and "max" in result and "type" not in result:
        result["type"] = "minecraft:uniform"

    if "conditions" in result:
        if "condition" not in result:
            result["condition"] = result.pop("conditions")
        else:
            raise ValueError("Loot resource has both legacy conditions and condition fields")
    if "function" in result:
        if "type" in result:
            raise ValueError("Loot function has both legacy function and type fields")
        result["type"] = result.pop("function")

    # Entry modifiers were renamed. `functions` remains the field used by an
    # explicit minecraft:sequence modifier, so only rewrite it on loot entries.
    entry_type = result.get("type")
    if entry_type in {"minecraft:item", "minecraft:loot_table", "minecraft:tag",
                      "minecraft:empty", "minecraft:dynamic", "minecraft:alternatives",
                      "minecraft:sequence", "minecraft:group"} and "functions" in result:
        if "modifier" not in result:
            result["modifier"] = result.pop("functions")
        elif entry_type != "minecraft:sequence":
            raise ValueError("Loot entry has both legacy functions and modifier fields")

    # In 26.3 loot-table entries use `value`; item tag entries use `items`.
    if entry_type == "minecraft:loot_table" and "name" in result and "value" not in result:
        result["value"] = result.pop("name")
    if entry_type == "minecraft:tag" and "name" in result and "items" not in result:
        result["items"] = result.pop("name")

    # Old set_loot_table used `name`; the new function calls it loot_table_id.
    if entry_type == "minecraft:set_loot_table" and "name" in result:
        result["loot_table_id"] = result.pop("name")

    # Conditions and predicates now require an explicit `type` discriminator.
    if "condition" in result and isinstance(result["condition"], str):
        result["type"] = result.pop("condition")

    return {key: upgrade_loot_26_3(child, key) for key, child in result.items()}


def upgrade_entity_predicate_26_3(value: object) -> object:
    if isinstance(value, list):
        return [upgrade_entity_predicate_26_3(child) for child in value]
    if not isinstance(value, dict):
        return value
    keys = {
        "location": "minecraft:location",
        "stepping_on": "minecraft:stepping_on",
        "equipment": "minecraft:equipment",
    }
    result = {}
    for key, child in value.items():
        result[keys.get(key, key)] = upgrade_entity_predicate_26_3(child)
    return result


def upgrade_advancement_26_3(value: object) -> object:
    if isinstance(value, list):
        return [upgrade_advancement_26_3(child) for child in value]
    if not isinstance(value, dict):
        return value
    result = {}
    for key, child in value.items():
        if key == "player" and isinstance(child, list):
            terms = [upgrade_advancement_26_3(upgrade_loot_26_3(term)) for term in child]
            result[key] = terms[0] if len(terms) == 1 else {
                "type": "minecraft:all_of", "terms": terms,
            }
        elif key == "predicate":
            result[key] = upgrade_entity_predicate_26_3(child)
        else:
            result[key] = upgrade_advancement_26_3(child)
    return result


def convert_json(path: str, raw: bytes) -> bytes:
    value = json.loads(raw)
    if "/worldgen/structure_set/" in path:
        structure_id = f"legends_untold:{Path(path).stem}"
        if isinstance(value.get("placement"), dict):
            apply_worldgen_policy(value["placement"], structure_id)
    if path.endswith(("worldgen/structure/water_den.json",
                      "worldgen/structure/psychic_den.json")):
        # These source templates are single enclosed rooms with no jigsaw
        # entrance. Underground placement at Y=1 buries the entire room and
        # makes the structure impossible to reach naturally. Put the intact
        # den at the surface and cut its doorway into the converted template.
        value["step"] = "surface_structures"
        value["terrain_adaptation"] = "beard_thin"
        value["start_height"] = {"absolute": 0}
        value["project_start_to_heightmap"] = "WORLD_SURFACE_WG"
    if "/worldgen/processor_list/" in path:
        # 26.3's BlockState codec reads the block id from `id`; the 1.21.1
        # datapack serialized the same field as `Name`. Keep properties intact.
        def upgrade_block_states(node: object) -> None:
            if isinstance(node, dict):
                output_state = node.get("output_state")
                if isinstance(output_state, dict) and "Name" in output_state:
                    output_state["id"] = output_state.pop("Name")
                for child in node.values():
                    upgrade_block_states(child)
            elif isinstance(node, list):
                for child in node:
                    upgrade_block_states(child)
        upgrade_block_states(value)
    species = None
    if path.endswith("spawn_pool_world/0144_articuno.json"):
        species = "articuno"
        path = path.replace("0144_articuno.json", "aventura_lu_0144_articuno.json")
    elif path.endswith("spawn_pool_world/0145_zapdos.json"):
        species = "zapdos"
        path = path.replace("0145_zapdos.json", "aventura_lu_0145_zapdos.json")
    elif path.endswith("spawn_pool_world/0146_moltres.json"):
        species = "moltres"
        path = path.replace("0146_moltres.json", "aventura_lu_0146_moltres.json")
    if species and isinstance(value, dict):
        for spawn in value.get("spawns", []):
            if isinstance(spawn, dict):
                spawn["id"] = f"legends-untold-{species}"

    if "/loot_table/" in path:
        value = upgrade_loot_26_3(convert_loot(value))
    if "/advancement/" in path:
        value = upgrade_advancement_26_3(value)
    if path.endswith("loot_table/sets/legendary_items.json"):
        def map_tera_den_tag(node: object) -> None:
            if isinstance(node, dict):
                if node.get("type", node.get("function")) == "minecraft:exploration_map" \
                        and node.get("destination") == "legends_untold:tera_den":
                    node["destination"] = "#legends_untold:tera_den"
                if node.get("type", node.get("function")) == "minecraft:exploration_map" \
                        and node.get("destination") == "legends_untold:sky_pillar":
                    node["destination"] = "aventura:sky_pillar"
                for child in node.values():
                    map_tera_den_tag(child)
            elif isinstance(node, list):
                for child in node:
                    map_tera_den_tag(child)
        map_tera_den_tag(value)
    if path.endswith("tags/worldgen/structure/legendary_structure.json"):
        value["values"] = [
            "aventura:sky_pillar" if entry == "legends_untold:sky_pillar" else entry
            for entry in value.get("values", [])
        ]
    # Preserve namespaced IDs while ensuring file-backed block processors use
    # the matching loot-table namespace instead of the pre-rebrand namespace.
    text = json.dumps(value, ensure_ascii=False, indent=2) + "\n"
    text = text.replace("legendary_structures:", "legends_untold:")
    return text.encode("utf-8")


def convert_function(path: str, raw: bytes) -> bytes:
    # The original pack warns that external mods may be needed. This port
    # replaces those dependencies, so keep the one-time join notice accurate.
    if path.endswith("/function/reminder.mcfunction"):
        return (
            'tellraw @s {"text":"Aventura: legendary structures and encounters are active.","color":"gold"}\n'
            "tag @s add DependencyRemind\n"
        ).encode("utf-8")
    # Keep upstream function IDs as compatibility wrappers, but route every
    # reward through the persistent server-side encounter ledger.
    for species in ("mew", "xerneas", "walkingwake", "ironleaves", "rayquaza"):
        if path.endswith(f"/function/spawn_{species}.mcfunction"):
            return f"function aventura:legends_untold/trigger_{species}\n".encode("utf-8")
        if path.endswith(f"/function/spawn_{species}_fallback.mcfunction"):
            return b"# Legacy retry path disabled; the persistent encounter handler reports spawn failures.\n"
    text = raw.decode("utf-8-sig")
    lines = []
    for line in text.splitlines():
        # Source loot tables already emit the tagged Jade Orb directly, and
        # the Mew addition below emits tagged Mew DNA. The source converts any
        # command block found in any player's inventory every tick, which is
        # both redundant and an item-generation exploit; remove both routes.
        if path.endswith("/function/tick.mcfunction") and (
                "minecraft:command_block" in line or "minecraft:repeating_command_block" in line):
            continue
        if " run reload" in line:
            continue
        line = line.replace("pokespawnat ", "spawnpokemonat ")
        line = line.replace("pokespawn ", "spawnpokemonat ~ ~ ~ ")
        if line.startswith("give @s tsfitemcore:"):
            key = line.split("tsfitemcore:", 1)[1].split()[0]
            if key not in ITEMS:
                raise ValueError(f"Unmapped TSF Item Core function item {key}")
            item_id, _ = ITEMS[key]
            line = f"give @s {item_id}[{item_command(key)}] 1"
        if line.startswith("give @p nether_star["):
            line = f"give @p minecraft:nether_star[{item_command('comet_shard')}] 1"
        line = line.replace("tag @a[tag=RayFall] remove RayFal", "tag @a[tag=RayFal] remove RayFal")
        if line.strip():
            lines.append(line)
    return ("\n".join(lines) + "\n").encode("utf-8")


def convert_advancement(path: str, raw: bytes) -> bytes:
    value = json.loads(raw)
    filename = Path(path).stem

    def visit(node: object) -> None:
        if isinstance(node, dict):
            icon_id = node.get("id")
            if isinstance(icon_id, str) and icon_id.startswith("tsfitemcore:"):
                key = icon_id.split(":", 1)[1]
                if key not in ITEMS:
                    raise ValueError(f"Unmapped TSF Item Core advancement icon {icon_id}")
                node["id"] = ITEMS[key][0]
                node["components"] = {"minecraft:item_model": f"legends_untold:{key}"}
            item_ids = node.get("items")
            if isinstance(item_ids, list):
                for index, item_id in enumerate(item_ids):
                    if isinstance(item_id, str) and item_id.startswith("tsfitemcore:"):
                        key = item_id.split(":", 1)[1]
                        if key not in ITEMS:
                            raise ValueError(f"Unmapped TSF Item Core advancement predicate {item_id}")
                        item_ids[index] = ITEMS[key][0]
                        node["components"] = {"minecraft:custom_data": {"aventura": {"legends_untold_item": key}}}
            for item in node.values():
                visit(item)
        elif isinstance(node, list):
            for item in node:
                visit(item)

    visit(value)
    if filename in {"sky_pillar", "spawn_rayquaza", "find_legendary"}:
        # Both imported story milestones now refer to the single natural
        # LegendaryStructures Sky Pillar retained by the port.
        def retarget_structure(node: object) -> None:
            if isinstance(node, dict):
                if node.get("structures") == "legends_untold:sky_pillar":
                    node["structures"] = "aventura:sky_pillar"
                for item in node.values():
                    retarget_structure(item)
            elif isinstance(node, list):
                for item in node:
                    retarget_structure(item)
        retarget_structure(value)
    if filename == "spawn_rayquaza":
        # The reusable proximity encounter owns spawning and retry behavior;
        # the advancement records discovery without launching a second path.
        value.pop("rewards", None)
        player = value.get("criteria", {}).get("sky_pillar", {}).get("conditions", {}).get("player", {})
        terms = player if isinstance(player, list) else player.get("terms", [])
        for term in terms:
            if term.get("type", term.get("condition")) != "minecraft:entity_properties":
                continue
            predicate = term.get("predicate", {})
            stepping = predicate.get("minecraft:stepping_on", predicate.get("stepping_on", {}))
            blocks = stepping.get("block", {}).get("blocks", [])
            for block in ("minecraft:granite", "minecraft:polished_granite"):
                if block not in blocks:
                    blocks.append(block)
    rewards = value.get("rewards")
    if isinstance(rewards, dict):
        function_id = rewards.get("function")
        if isinstance(function_id, str) and function_id.startswith("legends_untold:spawn_"):
            species = function_id.rsplit("_", 1)[-1]
            if species in {"mew", "xerneas", "walkingwake", "ironleaves", "rayquaza"}:
                rewards["function"] = f"aventura:legends_untold/trigger_{species}"
    # Cobblemon stores this advancement below `catching/`; the upstream
    # datapack referred to the pre-1.21.1 shorthand ID, which has no parent in
    # the current Cobblemon data pack. A missing parent prevents the entire
    # descendant tree from loading, even when each criterion is valid.
    if value.get("parent") == "cobblemon:first_catch":
        value["parent"] = "cobblemon:catching/first_catch"
    value = upgrade_advancement_26_3(value)
    return (json.dumps(value, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def validate_advancement_trigger(path: str, raw: bytes) -> dict[str, object] | None:
    """Guard the gameplay predicates that the port must preserve from v2.2."""
    value = json.loads(raw)
    filename = Path(path).stem
    criteria = value.get("criteria", {})

    if filename == "spawn_rayquaza":
        player = criteria["sky_pillar"]["conditions"]["player"]
        if player.get("type") != "minecraft:all_of":
            raise ValueError("Rayquaza advancement lost its combined weather and player predicates")
        terms = player.get("terms", [])
        weather = next((term for term in terms if term.get("type") == "minecraft:weather_check"), None)
        entity = next((term for term in terms if term.get("type") == "minecraft:entity_properties"), None)
        if weather != {"raining": False, "thundering": False, "type": "minecraft:weather_check"}:
            raise ValueError("Rayquaza Jade Orb advancement no longer requires clear weather")
        if entity is None:
            raise ValueError("Rayquaza Jade Orb advancement lost its player location predicate")
        predicate = entity.get("predicate", {})
        location = predicate.get("minecraft:location", {})
        if location.get("structures") != "aventura:sky_pillar" or location.get("light") != {"light": 15}:
            raise ValueError("Rayquaza Jade Orb advancement changed its Sky Pillar or light-15 requirement")
        stepping_blocks = predicate.get("minecraft:stepping_on", {}).get("block", {}).get("blocks", [])
        expected_blocks = {
            "minecraft:andesite", "minecraft:cobblestone", "minecraft:gravel",
            "minecraft:andesite_stairs", "minecraft:suspicious_gravel",
            "minecraft:granite", "minecraft:polished_granite",
        }
        if set(stepping_blocks) != expected_blocks:
            raise ValueError("Rayquaza Jade Orb advancement changed the allowed pedestal blocks")
        mainhand = predicate.get("minecraft:equipment", {}).get("mainhand", {})
        if mainhand.get("items") != ["minecraft:echo_shard"] or mainhand.get("components", {}).get(
                "minecraft:custom_data") != {"aventura": {"legends_untold_item": "jade_orb"}}:
            raise ValueError("Rayquaza Jade Orb advancement lost its tagged held-item predicate")
        return {
            "advancement": filename,
            "preserved": ["clear_weather", "sky_pillar", "light_15", "source_stepping_blocks", "tagged_jade_orb"],
        }

    if filename in {"walkingwake", "ironleaves"}:
        criterion_name, structure_id, blocks = (
            ("water_den", "legends_untold:water_den", {"minecraft:crying_obsidian", "minecraft:sea_lantern"})
            if filename == "walkingwake" else
            ("psychic_den", "legends_untold:psychic_den", {"minecraft:crying_obsidian", "minecraft:pearlescent_froglight"})
        )
        predicate = criteria[criterion_name]["conditions"]["player"]["predicate"]
        if predicate.get("minecraft:location", {}).get("structures") != structure_id:
            raise ValueError(f"{filename} advancement changed its source structure requirement")
        actual_blocks = set(predicate.get("minecraft:stepping_on", {}).get("block", {}).get("blocks", []))
        if actual_blocks != blocks:
            raise ValueError(f"{filename} advancement changed its source stepping-block requirements")
        return {"advancement": filename, "structure": structure_id, "stepping_blocks": sorted(actual_blocks)}

    if filename == "obtain_mew_dna":
        items = criteria["check_inv"]["conditions"]["items"]
        expected_item = {
            "items": ["minecraft:paper"],
            "components": {"minecraft:custom_data": {"aventura": {"legends_untold_item": "mew_dna"}}},
        }
        if items != [expected_item]:
            raise ValueError("Mew DNA advancement no longer checks for the tagged imported item")
        return {"advancement": filename, "preserved": ["tagged_mew_dna_inventory_predicate"]}

    return None


def convert_fossil(path: str, raw: bytes) -> bytes:
    """Map TSF Item Core ingredients to exact vanilla custom-data predicates."""
    value = json.loads(raw)
    converted = []
    for ingredient in value.get("fossils", []):
        if ingredient == "tsfitemcore:mew_dna":
            converted.append({
                "item": "minecraft:paper",
                "nbt": {"aventura": {"legends_untold_item": "mew_dna"}},
            })
        else:
            converted.append(ingredient)
    if not converted:
        raise ValueError(f"Fossil definition has no ingredients: {path}")
    value["fossils"] = converted
    return (json.dumps(value, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def convert_structure(raw: bytes, source_name: str) -> tuple[bytes, dict[str, object]]:
    template = n.File.parse(io.BytesIO(gzip.decompress(raw)))
    palette = template["palette"]
    substitutions = {
        "waystones:waystone": "minecraft:air",
        "waystones:mossy_waystone": "minecraft:air",
    }
    changed = 0
    waystone_states = {i for i, state in enumerate(palette)
                       if str(state["Name"]) in substitutions}
    for state in palette:
        name = str(state["Name"])
        if name in substitutions:
            state["Name"] = n.String(substitutions[name])
            # Modded waystone state properties are not valid on the vanilla block.
            state.pop("Properties", None)
            changed += 1
    for block in template["blocks"]:
        if "nbt" not in block:
            continue
        state_name = str(palette[int(block["state"])]["Name"])
        if int(block["state"]) in waystone_states:
            block.pop("nbt", None)
        elif "LootTable" in block["nbt"]:
            table = str(block["nbt"]["LootTable"])
            if table.startswith("legendary_structures:"):
                block["nbt"]["LootTable"] = n.String(table.replace("legendary_structures:", "legends_untold:", 1))
    structure_key = Path(source_name).stem
    if structure_key in {"water_den", "psychic_den"}:
        # Both source dens are sealed on all four sides. Create a three-wide,
        # three-high opening at the north wall so the surface placement is
        # actually enterable. StructureTemplate rotation also rotates it.
        air_state = n.Compound({"Name": n.String("minecraft:air")})
        air_index = next((i for i, state in enumerate(palette) if state == air_state), None)
        if air_index is None:
            palette.append(air_state)
            air_index = len(palette) - 1
        by_pos = {tuple(map(int, block["pos"])): block for block in template["blocks"]}
        for x in (12, 13, 14):
            for y in (1, 2, 3):
                pos = (x, y, 0)
                by_pos[pos] = n.Compound({"pos": n.List[n.Int](pos), "state": n.Int(air_index)})
        template["blocks"] = n.List[n.Compound](list(by_pos.values()))
    altar = ENCOUNTER_ALTARS.get(structure_key)
    if altar:
        (x, y, z), species, visible_pedestal = altar
        if visible_pedestal:
            pedestal_state = n.Compound({"Name": n.String("minecraft:crying_obsidian")})
            pedestal_index = next((i for i, state in enumerate(palette) if state == pedestal_state), None)
            if pedestal_index is None:
                palette.append(pedestal_state)
                pedestal_index = len(palette) - 1
            blocks = [block for block in template["blocks"]
                      if tuple(map(int, block["pos"])) != (x, y, z)]
            blocks.append(n.Compound({"pos": n.List[n.Int]([x, y, z]),
                                       "state": n.Int(pedestal_index)}))
            template["blocks"] = n.List[n.Compound](blocks)
        tags = ["aventura.altar", "aventura.legends_untold", f"aventura.lu.{species}"]
        entities = list(template["entities"])
        entities.append(n.Compound({
            "pos": n.List[n.Double]([x + .5, y + 1.0, z + .5]),
            "blockPos": n.List[n.Int]([x, y + 1, z]),
            "nbt": n.Compound({
                "id": n.String("minecraft:interaction"),
                "Tags": n.List[n.String](tags),
                "width": n.Float(1.5), "height": n.Float(1.3), "response": n.Byte(1),
            }),
        }))
        template["entities"] = n.List[n.Compound](entities)
    buffer = io.BytesIO()
    template.write(buffer)
    output = gzip.compress(buffer.getvalue(), mtime=0)
    return output, {
        "sha256": hashlib.sha256(raw).hexdigest(),
        "output_sha256": hashlib.sha256(output).hexdigest(),
        "source_data_version": int(template["DataVersion"]),
        "size": [int(x) for x in template["size"]],
        "blocks": len(template["blocks"]),
        "waystone_palette_states_replaced": changed,
        "encounter_altar": ({"species": altar[1], "position": list(altar[0]),
                             "visible_pedestal": altar[2]} if altar else None),
    }


def main() -> None:
    raw = download_source()
    digest = hashlib.sha512(raw).hexdigest()
    imported: list[str] = []
    source_file_audit: list[dict[str, object]] = []
    structures: dict[str, object] = {}
    natural_spawn_audit: list[dict[str, object]] = []
    advancement_trigger_audit: list[dict[str, object]] = []

    def account_source(member: str, disposition: str, reason: str,
                       outputs: list[str] | None = None) -> None:
        source_file_audit.append({
            "source": member,
            "disposition": disposition,
            "reason": reason,
            "outputs": outputs or [],
        })

    with zipfile.ZipFile(io.BytesIO(raw)) as archive:
        for member in archive.namelist():
            if member.endswith("/"):
                continue
            if member in {
                    "data/legends_untold/function/replace_jade_orb.mcfunction",
                    "data/legends_untold/function/replace_mew_dna.mcfunction"}:
                # Both helpers only serve the removed inventory-wide placeholder conversion.
                account_source(member, "removed", "Inventory-wide placeholder conversion is replaced by tagged loot and a direct Mew species drop.")
                continue
            if (member.startswith("assets/legends_untold/textures/item/")
                    or member.startswith("assets/cobblemon/bedrock/fossils/")
                    or member.startswith("assets/cobblemon/textures/fossils/")
                    or member.startswith("assets/cobblemon/sounds/pokemon/rayquaza/")):
                output_member = member
                output_bytes = archive.read(member)
                adapted_reason = None
                # Cobblemon shares the variation/poser resolver namespace
                # between living Pokémon and fossils. Keep these fossil-only
                # assets under the identifiers Cobblemon's tank expects so
                # they cannot override the live Mew/Mewtwo model.
                fossil_parts = member.split("/")
                if (member.startswith("assets/cobblemon/bedrock/fossils/variations/")
                        and fossil_parts[-1] in {"mew.json", "mewtwo.json"}):
                    species = fossil_parts[-1][:-5]
                    output_member = member[:-5] + "_fetus.json"
                    variation = json.loads(output_bytes)
                    variation["name"] = f"cobblemon:{species}_fetus"
                    for entry in variation.get("variations", []):
                        if entry.get("poser") == f"cobblemon:{species}":
                            entry["poser"] = f"cobblemon:{species}_fetus"
                    output_bytes = (json.dumps(variation, indent=2, ensure_ascii=False) + "\n").encode()
                    adapted_reason = "Renamed fossil-only variation and poser IDs to avoid overriding the living Pokémon resolver."
                elif (member.startswith("assets/cobblemon/bedrock/fossils/posers/")
                      and fossil_parts[-1] in {"mew.json", "mewtwo.json"}):
                    output_member = member[:-5] + "_fetus.json"
                    adapted_reason = "Renamed fossil-only poser ID to avoid colliding with the living Pokémon poser."
                output = DEST / output_member
                output.parent.mkdir(parents=True, exist_ok=True)
                output.write_bytes(output_bytes)
                imported.append(member)
                if adapted_reason:
                    account_source(member, "adapted", adapted_reason, [output_member])
                else:
                    account_source(member, "copied", "Source asset retained byte-for-byte.", [output_member])
                continue
            if (member.startswith("data/legends_untold/")
                    or member.startswith("data/cobblemon/loot_table/")
                    or member.startswith("data/cobblemon/spawn_pool_world/")
                    or member.startswith("data/cobblemon/fossils/")):
                if member.endswith(".nbt"):
                    converted, structures[member] = convert_structure(archive.read(member), member)
                    output_bytes = converted
                elif "/function/" in member:
                    output_bytes = convert_function(member, archive.read(member))
                elif "/advancement/" in member:
                    output_bytes = convert_advancement(member, archive.read(member))
                    trigger_audit = validate_advancement_trigger(member, output_bytes)
                    if trigger_audit is not None:
                        advancement_trigger_audit.append(trigger_audit)
                elif member.startswith("data/cobblemon/fossils/") and member.endswith(".json"):
                    output_bytes = convert_fossil(member, archive.read(member))
                elif member.endswith(".json"):
                    output_bytes = convert_json(member, archive.read(member))
                else:
                    output_bytes = archive.read(member)
                if member == "data/legends_untold/worldgen/processor_list/sky_pillar.json":
                    converted_processors = json.loads(output_bytes).get("processors", [])
                    if [len(processor.get("rules", [])) for processor in converted_processors] != [5, 2]:
                        raise ValueError("Legends Untold Sky Pillar processor passes changed; expected 5 source rules then 2 weathering rules")
                    weathering_outputs = {
                        rule.get("output_state", {}).get("id")
                        for rule in converted_processors[1]["rules"]
                    }
                    if weathering_outputs != {"minecraft:packed_mud", "minecraft:terracotta"}:
                        raise ValueError(f"Legends Untold Sky Pillar weathering outputs changed: {weathering_outputs}")
                if member in {
                        "data/cobblemon/spawn_pool_world/0144_articuno.json",
                        "data/cobblemon/spawn_pool_world/0145_zapdos.json",
                        "data/cobblemon/spawn_pool_world/0146_moltres.json"}:
                    original_spawn = json.loads(archive.read(member))
                    expected_spawn = copy.deepcopy(original_spawn)
                    converted_spawn = json.loads(output_bytes)
                    for spawn in expected_spawn.get("spawns", []):
                        spawn["id"] = f"legends-untold-{spawn['pokemon']}"
                    if converted_spawn != expected_spawn:
                        raise ValueError(f"Natural legendary spawn changed fields beyond its namespaced id: {member}")
                    for spawn in converted_spawn.get("spawns", []):
                        natural_spawn_audit.append({
                            "source": member,
                            "id": spawn["id"],
                            "pokemon": spawn.get("pokemon"),
                            "weight": spawn.get("weight"),
                            "bucket": spawn.get("bucket"),
                            "level": spawn.get("level"),
                            "context": spawn.get("context"),
                            "condition": spawn.get("condition"),
                            "all_source_fields_preserved_except_id": True,
                        })
                output = DEST / member
                if member.endswith("spawn_pool_world/0144_articuno.json"):
                    output = DEST / member.replace("0144_articuno.json", "aventura_lu_0144_articuno.json")
                elif member.endswith("spawn_pool_world/0145_zapdos.json"):
                    output = DEST / member.replace("0145_zapdos.json", "aventura_lu_0145_zapdos.json")
                elif member.endswith("spawn_pool_world/0146_moltres.json"):
                    output = DEST / member.replace("0146_moltres.json", "aventura_lu_0146_moltres.json")
                output.parent.mkdir(parents=True, exist_ok=True)
                output.write_bytes(output_bytes)
                output_member = output.relative_to(DEST).as_posix()
                imported.append(output_member)
                account_source(member, "converted", "Data resource converted for Minecraft 26.3/Cobblemon 1.8.2.", [output_member])
                continue

            if member.startswith("assets/legends_untold/items/"):
                output_member = member
                account_source(member, "regenerated", "Legacy item definition replaced by a 26.3 item definition with the same item model ID.", [output_member])
                continue
            if member.startswith("assets/legends_untold/models/item/"):
                output_member = member
                account_source(member, "regenerated", "Legacy custom-model-data model converted to the direct item_model path.", [output_member])
                continue
            if member == "assets/minecraft/lang/en_us.json":
                account_source(member, "adapted", "Names formerly assigned to placeholder command blocks are stored as item_name components on Jade Orb and Mew DNA.")
                continue
            if member.startswith("assets/minecraft/models/item/"):
                legacy_model = Path(member).stem
                item_key = {
                    "command_block": "jade_orb",
                    "repeating_command_block": "mew_dna",
                    "nether_star": "comet_shard",
                }.get(legacy_model)
                if item_key is None:
                    raise ValueError(f"Unmapped legacy vanilla item model: {member}")
                outputs = [f"assets/legends_untold/items/{item_key}.json",
                           f"assets/legends_untold/models/item/{item_key}.json"]
                account_source(member, "adapted", "Legacy vanilla-item model override replaced by the corresponding tagged item_model.", outputs)
                continue
            if member == "data/cobblemon/species/generation1/mew.json":
                output_member = "data/cobblemon/species_additions/legends_untold_mew.json"
                account_source(member, "adapted", "The source overrides the whole Mew species; only its effective Mew DNA drop is merged into the current Cobblemon species, preserving current moves, behavior, hitbox, and riding data.", [output_member])
                continue
            if member == "data/minecraft/tags/function/tick.json":
                output_member = "data/minecraft/tags/function/tick.json"
                account_source(member, "merged", "The source tick tag is merged with the addon tick function by the pack builder.", [output_member])
                continue
            if member == "pack.mcmeta":
                account_source(member, "replaced", "The addon pack metadata in build_pack.py supplies the 26.3 format and combined description.", ["pack.mcmeta"])
                continue
            if member == "pack.png":
                account_source(member, "omitted", "The original icon only labels the standalone datapack; this content is embedded in the addon JAR.")
                continue

            raise ValueError(f"Unaccounted Legends Untold source file: {member}")

    # Port the effective Mew reward without importing the upstream species
    # override, which would replace current Cobblemon movement, moves, and
    # riding data. Its repeating command block is only a placeholder that the
    # source tick function converts into Mew DNA.
    mew_addition = {
        "target": "cobblemon:mew",
        "drops": {
            "amount": "1",
            "entries": [{
                "item": "minecraft:paper",
                "components": {
                    "minecraft:custom_data": {"aventura": {"legends_untold_item": "mew_dna"}},
                    "minecraft:item_name": {"text": "Mew DNA", "color": "aqua"},
                    "minecraft:item_model": "legends_untold:mew_dna",
                    "minecraft:max_stack_size": 1,
                },
            }],
        },
    }
    addition_path = DEST / "data/cobblemon/species_additions/legends_untold_mew.json"
    addition_path.parent.mkdir(parents=True, exist_ok=True)
    addition_path.write_text(json.dumps(mew_addition, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    imported.append(addition_path.relative_to(DEST).as_posix())
    # Avoid leaving a stale generated copy from an earlier importer run.
    for stale_conversion in ("replace_jade_orb", "replace_mew_dna"):
        (DEST / f"data/legends_untold/function/{stale_conversion}.mcfunction").unlink(missing_ok=True)

    notice = DEST / "LICENSES/Legends-Untold-CC0-1.0.txt"
    notice.parent.mkdir(parents=True, exist_ok=True)
    notice.write_text(
        "Cobblemon: Legends Untold v2.2 datapack\n"
        "Source: https://modrinth.com/datapack/cobblemon-legendary-structures/version/C38ko2j2\n"
        "License declared in Modrinth API: CC0-1.0\n"
        "Source archive SHA-512: " + digest + "\n"
        "Changes for this port: Waystones decorations become vanilla mossy stone bricks;\n"
        "TSF Item Core items are represented by vanilla items with aventura custom data.\n"
        "Fossil textures and encounter anchors were added for Cobblemon 1.8.2/26.3.\n"
        "The Mew species override was adapted as a tagged Mew DNA drop without replacing Cobblemon species behavior.\n",
        encoding="utf-8",
    )
    # Rebuild the old custom-model-data overrides as 1.21.4+ item definitions.
    for key in ITEMS:
        item_definition = DEST / f"assets/legends_untold/items/{key}.json"
        item_definition.parent.mkdir(parents=True, exist_ok=True)
        item_definition.write_text(json.dumps({"model": {"type": "minecraft:model",
            "model": f"legends_untold:item/{key}"}}, indent=2) + "\n", encoding="utf-8")
        model = DEST / f"assets/legends_untold/models/item/{key}.json"
        model.parent.mkdir(parents=True, exist_ok=True)
        model.write_text(json.dumps({"parent": "minecraft:item/generated",
            "textures": {"layer0": f"legends_untold:item/{key}"}}, indent=2) + "\n", encoding="utf-8")
        imported.extend([
            item_definition.relative_to(DEST).as_posix(),
            model.relative_to(DEST).as_posix(),
        ])
    report = {
        "project": "https://modrinth.com/datapack/cobblemon-legendary-structures",
        "title": "Cobblemon: Legends Untold",
        "version_id": "C38ko2j2",
        "version_number": "2.2",
        "url": URL,
        "upstream_sha512": digest,
        "license": "CC0-1.0 (Modrinth API metadata)",
        "source_file_audit": sorted(source_file_audit, key=lambda entry: str(entry["source"])),
        "source_file_counts": {
            disposition: sum(entry["disposition"] == disposition for entry in source_file_audit)
            for disposition in sorted({str(entry["disposition"]) for entry in source_file_audit})
        },
        "imported_files": sorted(set(imported)),
        "structures": structures,
        "natural_spawn_audit": natural_spawn_audit,
        "advancement_trigger_audit": advancement_trigger_audit,
        "adaptations": {
            "waystones_blocks": "removed to air; no teleport replacement; source inventories were empty",
            "tsfitemcore:jade_orb": "minecraft:echo_shard with aventura:legends_untold_item=jade_orb",
            "tsfitemcore:mew_dna": "minecraft:paper with aventura:legends_untold_item=mew_dna",
            "tsfitemcore:comet_shard": "minecraft:nether_star with aventura:legends_untold_item=comet_shard",
            "spawn_pools": "renamed with aventura_lu_ prefix to avoid replacing Cobblemon entries",
        "spawn_pool_ids": "renamed to legends-untold-<species> to avoid ID collisions",
        "item_models": "ported to the modern item_model component and item definition format",
            "pokespawn_commands": "translated to Cobblemon 1.8.x spawnpokemonat command",
            "loot_tables": "imported with TSF items translated to tagged vanilla stacks",
            "fossil_textures": "Mew and Mewtwo fossil textures imported from the source archive",
            "fossils": "imported with the Mew DNA predicate matched against aventura custom_data; upstream mew.json result is preserved as mewtwo level=1",
            "upstream_fossil_anomaly": "data/cobblemon/fossils/mew.json is named mew but its original result is mewtwo level=1; preserved literally; Cobblemon registry and ingredient matching are covered by GameTest, while use in the in-game fossil analyzer remains pending",
            "item_placeholder_functions": "inventory-wide conversion of command_block and repeating_command_block to Jade Orb/Mew DNA removed; actual loot tables and the species addition emit tagged items directly",
            "mew_species_override": "not imported wholesale: its effective repeating_command_block placeholder drop is translated into a direct tagged Mew DNA drop through species_additions, preserving current Cobblemon behavior, moves, and riding data",
            "tree_tick_trigger": "source gamerules tick references a marker tag not present in the pinned structures, but the generic Dawn Stone mainhand plus Totem of Undying offhand marker trigger is preserved for compatible markers supplied by other structures and is covered by GameTest",
        },
        "runtime_validation": "Historical evidence before the 2026-10-24 circuit cleanup; runtime revalidation pending. Minecraft 26.3 validation on 2026-10-22: sixteen required Gradle GameTests passed; a GameTest also loads all eleven structure templates and verifies that the three embedded chest loot references resolve to registered tables; the actual Mew ItemDropEntry was executed and its tagged result matched Cobblemon's fossil ingredient predicate, while Mew's current moves, riding and shoulder-mount properties remained present; all five Legends Untold advancement reward routes were exercised; all 22 imported Legends Untold/Cobblemon loot tables registered and executed, with required non-empty checks for the Sky Pillar chest, Mew archaeology and jungle-temple injection; natural structure starts for all five Legends Untold IDs were found in saved chunks in seed 3865057237163594794. Runtime checks compare decoded biome sets/tags and all source worldgen parameters for all ten structures. Source import checks retain both Sky Pillar processor passes and compare all fields of the three converted natural bird spawns to their pinned source except collision-safe IDs. Runtime GameTests query Cobblemon WORLD_SPAWN_POOL under open-sky Overworld conditions, reject underground positions, and verify source weather weight multipliers for rainy Articuno, stormy Zapdos, and clear-sky/light-15 Moltres. Source import checks guard the exact Rayquaza weather/light/block/Jade Orb, Tera Den stepping-block, and tagged Mew DNA advancement conditions. Team Rocket guardians trigger in their original 20-block radius, source room-entry and torch effects, both HQ teleport buttons and Mewtwo's chamber release are covered; four-point original Cobblemon stone offerings for the three LegendaryStructures birds and the source tree-marker trigger are also GameTest-covered. The actual Minecraft location trigger awards Rayquaza only after the original structure, weather, light, stepping-block and Jade Orb predicates pass. A new GameTest confirms the Mew, Xerneas, Walking Wake and Iron Leaves encounters can each be retried from their own pedestal after the advancement is awarded but the initial attempt is blocked. verifyPersistence, runGameTest and jar passed together. Visual review, real survival loot collection and full survival progression remain pending; see docs/VALIDACAO-0.6.0-dev.md.",
    }
    REPORT.parent.mkdir(parents=True, exist_ok=True)
    REPORT.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"source_sha512": digest, "files": len(imported), "structures": structures}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
