"""Import Cobblemon - Legendary 1.3 Regi structures for the 26.3 addon.

The source is pinned by SHA-512. The checked-in output contains adapted
structure NBT and worldgen JSON; this tool is only needed to reproduce it.
Requires the isolated nbtlib 2.0.4 environment used by the other importers.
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

URL = "https://cdn.modrinth.com/data/1F6zfYqY/versions/AZELD7v7/Legendary%201.3.zip"
SHA512 = "a1655b9622eac67c548bac84fbbd786c583a2c8b266c5655de3a18b1f4af61c9714a6bae475a6198baf827a261b17d49a336307a45d3fcdd783b54d1d7031b20"
ARCHIVE = ROOT / "build/research-regis-source/Legendary-1.3.zip"
CONTENT = ROOT / "content"
REPORT = ROOT / "docs/research/regis-import.json"

# Five Mysterious Mounds retain their source habitats. The temple is rarer
# because it is the capstone encounter and shares its source habitat with Regice.
MOUNDS = {
    "regice_cave": ("#cobblemon:is_snowy_taiga", 967314372, 10),
    "regirock_cave": ("#cobblemon:is_badlands", 457824363, 1),
    "registeel_cave": ("#cobblemon:is_mountain", 403181828, 1),
    # The source reused Regice's salt here; assign a dedicated deterministic salt.
    "regieleki_cave": ("#cobblemon:is_desert", 326419807, 1),
    "regidrago_cave": ("#cobblemon:is_jungle", 409684838, 1),
}
TEMPLE = ("snowpoint_temple", "#cobblemon:is_snowy_taiga", 950820913, 10)
TEMPLATES = [*MOUNDS, "snowpoint_temple_top", "snowpoint_temple_bottom",
             "pokemon/regice", "pokemon/regirock", "pokemon/registeel",
             "pokemon/regieleki", "pokemon/regidrago", "pokemon/regigigas"]
SPECIES = {
    "regice_cave": "regice", "regirock_cave": "regirock",
    "registeel_cave": "registeel", "regieleki_cave": "regieleki",
    "regidrago_cave": "regidrago", "snowpoint_temple_bottom": "regigigas",
}


def source_zip() -> zipfile.ZipFile:
    if not ARCHIVE.exists():
        ARCHIVE.parent.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen(URL) as response:
            ARCHIVE.write_bytes(response.read())
    raw = ARCHIVE.read_bytes()
    digest = hashlib.sha512(raw).hexdigest()
    if digest != SHA512:
        raise ValueError(f"Pinned Cobblemon - Legendary source hash mismatch: {digest}")
    return zipfile.ZipFile(io.BytesIO(raw))


def read_template(archive: zipfile.ZipFile, name: str):
    source = f"data/legendary/structure/{name}.nbt"
    return n.File.parse(io.BytesIO(gzip.decompress(archive.read(source))))


def convert_pokemon(template, species: str) -> dict:
    entities = template.get("entities", [])
    pokemon_entities = [e for e in entities
                        if str(e.get("nbt", {}).get("id", "")) == "cobblemon:pokemon"]
    if len(pokemon_entities) != 1:
        raise ValueError(f"Expected one source {species} entity, found {len(pokemon_entities)}")
    entity = pokemon_entities[0]["nbt"]
    pokemon = entity["Pokemon"]

    # Remove source-loader metadata that Fabric 26.3 cannot deserialize. Keep
    # Cobblemon's required Pokemon UUID and the entity UUID from the pinned
    # source; its native structure templates use those identities on placement.
    for key in list(entity):
        if key.startswith(("neoforge:", "forge:")):
            del entity[key]

    # Preserve the source encounter's level, moves, shiny pool, and NoAI behavior
    # while normalizing the legacy Cobblemon data to the current split codecs.
    old_ivs = pokemon.get("IVs", n.Compound())
    if "Base" not in old_ivs:
        base_ivs = n.Compound()
        for stat, value in old_ivs.items():
            base_ivs[f"cobblemon:{stat}"] = value
        pokemon["IVs"] = n.Compound({"Base": base_ivs, "HyperTrained": n.Compound()})
    old_evs = pokemon.get("EVs", n.Compound())
    pokemon["EVs"] = n.Compound({
        (stat if str(stat).startswith("cobblemon:") else f"cobblemon:{stat}"): value
        for stat, value in old_evs.items()
    })
    pokemon.setdefault("PersistentData", n.Compound())
    pokemon.setdefault("TeraType", n.String("cobblemon:normal"))
    pokemon.setdefault("DmaxLevel", n.Int(0))
    pokemon.setdefault("GmaxFactor", n.Byte(0))
    pokemon.setdefault("Tradeable", n.Byte(1))
    pokemon["cobblemon:data_version"] = n.Int(2)
    entity["NoAI"] = n.Byte(1)
    entity["PersistenceRequired"] = n.Byte(1)
    entity["CustomNameVisible"] = n.Byte(1)
    tags = [str(tag) for tag in entity.get("Tags", [])]
    tags.extend(["aventura.regis.pokemon", f"aventura.regis.{species}"])
    entity["Tags"] = n.List[n.String](list(dict.fromkeys(tags)))

    removed_attributes = 0
    attribute_renames = {
        "minecraft:generic.armor": "minecraft:armor",
        "minecraft:generic.follow_range": "minecraft:follow_range",
        "minecraft:generic.oxygen_bonus": "minecraft:oxygen_bonus",
        "minecraft:generic.armor_toughness": "minecraft:armor_toughness",
        "minecraft:generic.max_health": "minecraft:max_health",
        "minecraft:generic.attack_damage": "minecraft:attack_damage",
        "minecraft:generic.movement_speed": "minecraft:movement_speed",
    }
    for key in ("Attributes", "attributes"):
        attributes = entity.get(key)
        if attributes is not None:
            kept = []
            for attribute in attributes:
                attribute_id = str(attribute.get("id", attribute.get("Name", "")))
                if attribute_id.startswith(("forge:", "neoforge:")):
                    removed_attributes += 1
                else:
                    if "id" in attribute and attribute_id in attribute_renames:
                        attribute["id"] = n.String(attribute_renames[attribute_id])
                    if "Name" in attribute and attribute_id in attribute_renames:
                        attribute["Name"] = n.String(attribute_renames[attribute_id])
                    kept.append(attribute)
            entity[key] = n.List[n.Compound](kept)
    return {"species": species, "level": int(pokemon["Level"]),
            "no_ai": int(entity["NoAI"]), "removed_attributes": removed_attributes}


def renamespace_jigsaws(template) -> int:
    count = 0
    for block in template.get("blocks", []):
        block_nbt = block.get("nbt")
        if not block_nbt or str(block_nbt.get("id", "")) != "minecraft:jigsaw":
            continue
        for field in ("pool", "name", "target"):
            value = block_nbt.get(field)
            if value is not None and str(value).startswith("legendary:"):
                block_nbt[field] = n.String(str(value).replace("legendary:", "aventura:regis/", 1))
        count += 1
    return count


def write_nbt(template, name: str) -> str:
    output = CONTENT / f"data/aventura/structure/regis/{name}.nbt"
    output.parent.mkdir(parents=True, exist_ok=True)
    buffer = io.BytesIO()
    template.write(buffer)
    output.write_bytes(gzip.compress(buffer.getvalue(), mtime=0))
    return hashlib.sha256(output.read_bytes()).hexdigest()


def write_json(path: Path, value: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def source_json(archive: zipfile.ZipFile, path: str) -> dict:
    return json.loads(archive.read(path))


def rewrite_ids(value):
    if isinstance(value, dict):
        return {key: rewrite_ids(child) for key, child in value.items()}
    if isinstance(value, list):
        return [rewrite_ids(child) for child in value]
    if isinstance(value, str) and value.startswith("legendary:"):
        return value.replace("legendary:", "aventura:regis/", 1)
    return value


def main() -> None:
    archive = source_zip()
    report = {"source": URL, "source_sha512": SHA512, "license": "MIT",
              "templates": {}, "structures": {}}

    for name in TEMPLATES:
        template = read_template(archive, name)
        converted = None
        if name.startswith("pokemon/"):
            converted = convert_pokemon(template, name.split("/", 1)[1])
        jigsaws = renamespace_jigsaws(template)
        digest = write_nbt(template, name)
        report["templates"][name] = {
            "sha256": digest, "size": [int(v) for v in template["size"]],
            "blocks": len(template["blocks"]), "entities": len(template.get("entities", [])),
            "jigsaws": jigsaws, "pokemon": converted,
        }

    for name, (biome_tag, salt, weight) in MOUNDS.items():
        structure = source_json(archive, f"data/legendary/worldgen/structure/{name}.json")
        structure["biomes"] = biome_tag
        # The source's thin terrain beard left the imported mound visibly
        # pasted onto the surface. Box adaptation blends its larger footprint
        # into the local slope without moving or burying the entrance anchor.
        structure["terrain_adaptation"] = "beard_box"
        structure["start_pool"] = f"aventura:regis/{name}"
        write_json(CONTENT / f"data/aventura/worldgen/structure/regis/{name}.json", structure)
        placement = source_json(archive, f"data/legendary/worldgen/structure_set/{name}.json")
        placement["structures"][0]["structure"] = f"aventura:regis/{name}"
        placement["structures"][0]["weight"] = weight
        apply_worldgen_policy(placement["placement"], f"aventura:regis/{name}")
        placement["placement"]["salt"] = salt
        write_json(CONTENT / f"data/aventura/worldgen/structure_set/regis/{name}.json", placement)
        report["structures"][name] = {"biomes": biome_tag,
                                       **{k: placement["placement"][k] for k in ("spacing", "separation")},
                                       "salt": salt}

    temple_name, biome_tag, salt, weight = TEMPLE
    structure = source_json(archive, f"data/legendary/worldgen/structure/{temple_name}.json")
    structure["biomes"] = biome_tag
    structure["start_pool"] = "aventura:regis/snowpoint_temple_top"
    write_json(CONTENT / f"data/aventura/worldgen/structure/regis/{temple_name}.json", structure)
    placement = source_json(archive, f"data/legendary/worldgen/structure_set/{temple_name}.json")
    placement["structures"][0]["structure"] = f"aventura:regis/{temple_name}"
    placement["structures"][0]["weight"] = weight
    apply_worldgen_policy(placement["placement"], "aventura:regis/snowpoint_temple")
    placement["placement"]["salt"] = salt
    write_json(CONTENT / f"data/aventura/worldgen/structure_set/regis/{temple_name}.json", placement)
    report["structures"][temple_name] = {"biomes": biome_tag,
                                         **{k: placement["placement"][k] for k in ("spacing", "separation")},
                                         "salt": salt}

    pools = ["regice_cave", "regirock_cave", "registeel_cave", "regieleki_cave",
             "regidrago_cave", "snowpoint_temple_top", "snowpoint_temple_bottom"]
    pools += [f"pokemon/{species}" for species in ("regice", "regirock", "registeel",
                                                        "regieleki", "regidrago", "regigigas")]
    for name in pools:
        pool = source_json(archive, f"data/legendary/worldgen/template_pool/{name}.json")
        pool = rewrite_ids(pool)
        write_json(CONTENT / f"data/aventura/worldgen/template_pool/regis/{name}.json", pool)

    report_path = REPORT
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
