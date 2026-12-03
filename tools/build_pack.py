"""Build the embedded adventure datapack for the Minecraft 26.3 server addon.

The pack adds rare legendary structures and does not replace trainer, wild
spawn-pool, biome, or gamerule data. The playable deliverable is the addon JAR.
The ZIP is an inspectable snapshot of its embedded content and requires the
addon commands.
"""
from pathlib import Path
import argparse
import hashlib
import json
import re
import zipfile
from worldgen_policy import rates

ROOT = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument('--output-root', type=Path, default=ROOT / 'build')
parser.add_argument('--furniture-profile', choices=['vanilla', 'macaw'], default='vanilla')
options = parser.parse_args()
OUTPUT_ROOT = options.output_root.resolve()
if ROOT not in OUTPUT_ROOT.parents:
    raise ValueError('Generated pack output must stay inside this project directory')
PACK = OUTPUT_ROOT / 'datapack'
DIST = OUTPUT_ROOT / 'dist'
NS = "aventura"
FILES: dict[str, str | bytes] = {}


def data(path: str, value: object) -> None:
    FILES[path] = json.dumps(value, ensure_ascii=False, indent=2) + "\n"


def function(path: str, lines: str | list[str]) -> None:
    if isinstance(lines, str):
        lines = lines.strip().splitlines()
    FILES[f"data/{NS}/function/{path}.mcfunction"] = "\n".join(lines) + "\n"


def message(text: str, color: str = "gold") -> str:
    return "tellraw @s " + json.dumps({"text": text, "color": color}, ensure_ascii=False)


def _json_file(path: str) -> object:
    raw = FILES[path]
    return json.loads(raw.decode("utf-8") if isinstance(raw, bytes) else raw)


def _resource_path(resource: str, folder: str, suffix: str) -> str:
    namespace, separator, path = resource.partition(":")
    if not separator:
        namespace, path = "minecraft", resource
    return f"assets/{namespace}/{folder}/{path}.{suffix}"


def validate_item_model_assets() -> int:
    """Fail the package build if any custom item model reference is incomplete."""
    references: set[str] = set()

    def visit(value: object) -> None:
        if isinstance(value, dict):
            for key, child in value.items():
                if key in ("minecraft:item_model", "item_model") and isinstance(child, str):
                    references.add(child)
                visit(child)
        elif isinstance(value, list):
            for child in value:
                visit(child)

    for path in tuple(FILES):
        if path.endswith(".json"):
            try:
                visit(_json_file(path))
            except (UnicodeDecodeError, json.JSONDecodeError) as error:
                raise ValueError(f"Invalid JSON while validating item models: {path}") from error

    for item_model in sorted(references):
        definition_path = _resource_path(item_model, "items", "json")
        if definition_path not in FILES:
            raise ValueError(f"Missing item definition for minecraft:item_model {item_model}: {definition_path}")
        definition = _json_file(definition_path)
        model_ref = definition.get("model", {}).get("model") if isinstance(definition, dict) else None
        if not isinstance(model_ref, str):
            raise ValueError(f"Unsupported item model definition for {item_model}: {definition_path}")
        model_path = _resource_path(model_ref, "models", "json")
        if model_path not in FILES:
            raise ValueError(f"Missing model {model_ref} referenced by item model {item_model}")
        model = _json_file(model_path)
        textures = model.get("textures", {}) if isinstance(model, dict) else {}
        for texture in textures.values():
            if not isinstance(texture, str) or texture.startswith("#"):
                continue
            texture_path = _resource_path(texture, "textures", "png")
            if texture_path not in FILES:
                raise ValueError(f"Missing texture {texture} referenced by model {model_ref}")
    return len(references)


RELIC = 'minecraft:blaze_powder[minecraft:custom_data~{aventura:{relic:"ember"}}]'
JADE_ORB = 'minecraft:echo_shard[minecraft:custom_data~{aventura:{legends_untold_item:"jade_orb"}}]'
data("pack.mcmeta", {"pack": {"min_format": 121, "max_format": 121,
     "description": "Aventura: Santuários, ginásios e Liga — port 0.7.0-dev (26.3)"}})
data("data/minecraft/tags/function/load.json", {"values": ["aventura:load"]})
data("data/minecraft/tags/function/tick.json", {"values": ["aventura:tick", "legends_untold:tick"]})
data("data/aventura/tags/block/pilot_ground.json", {"values": [
    "minecraft:air", "minecraft:dirt", "minecraft:grass_block", "minecraft:stone",
    "minecraft:deepslate", "minecraft:sand", "minecraft:sandstone", "minecraft:moss_block"]})
data("data/aventura/tags/block/pilot_clearance.json", {"values": [
    "minecraft:air", "minecraft:short_grass", "minecraft:tall_grass", "minecraft:fern"]})
def single_pool(pool: str, template: str) -> None:
    data(f"data/aventura/worldgen/template_pool/{pool}.json", {
        "name": f"aventura:{pool}", "fallback": "minecraft:empty",
        "elements": [{"weight": 1, "element": {
            "element_type": "minecraft:single_pool_element",
            "location": f"aventura:{template}", "projection": "rigid",
            "processors": "minecraft:empty"
        }}]
    })


def structure(name: str, biomes: list[str], step: str, adaptation: str,
              height: dict, heightmap: str | None, size: int, salt: int,
              spacing: int = 50, separation: int = 25,
              use_expansion_hack: bool = False) -> None:
    selected_rates = rates(f"aventura:{name}")
    if selected_rates is not None:
        spacing, separation = selected_rates
    value = {
        "type": "minecraft:jigsaw", "biomes": biomes, "step": step,
        "spawn_overrides": {}, "terrain_adaptation": adaptation,
        "start_pool": f"aventura:{name}", "size": size,
        "start_height": height, "max_distance_from_center": 80,
        "use_expansion_hack": use_expansion_hack,
    }
    if heightmap:
        value["project_start_to_heightmap"] = heightmap
    data(f"data/aventura/worldgen/structure/{name}.json", value)
    data(f"data/aventura/worldgen/structure_set/{name}.json", {
        "structures": [{"structure": f"aventura:{name}", "weight": 1}],
        "placement": {"type": "minecraft:random_spread", "spacing": spacing,
                      "separation": separation, "salt": salt}
    })


single_pool("sky_pillar", "sky_pillar")
structure("sky_pillar", ["minecraft:desert"], "surface_structures", "beard_thin",
          {"absolute": 0}, "WORLD_SURFACE_WG", 2, 10, spacing=100, separation=50)
single_pool("ice_cave", "ice_cave")
structure("ice_cave", [f"minecraft:{biome}" for biome in (
    "snowy_plains", "ice_spikes", "snowy_taiga", "grove", "snowy_slopes",
    "frozen_peaks", "jagged_peaks", "frozen_river")], "underground_structures", "bury",
          {"type": "minecraft:uniform", "min_inclusive": {"absolute": -100},
           "max_inclusive": {"absolute": -60}}, "WORLD_SURFACE_WG", 2, 13,
          spacing=120, separation=50)
single_pool("mesa_peak", "mesa_peak")
structure("mesa_peak", ["minecraft:badlands"], "surface_structures", "beard_box",
          {"type": "minecraft:uniform", "min_inclusive": {"absolute": 62},
           "max_inclusive": {"absolute": 66}}, None, 2, 12,
          spacing=120, separation=50)
single_pool("power_plant", "power_plant_upper")
single_pool("power_plant_lower", "power_plant_lower")
structure("power_plant", ["minecraft:swamp", "minecraft:mangrove_swamp"],
          "surface_structures", "beard_thin", {"absolute": 0}, "WORLD_SURFACE_WG", 3, 11,
          spacing=120, separation=50, use_expansion_hack=True)
single_pool("team_rocket_hq", "team_rocket_hq")
structure("team_rocket_hq", ["minecraft:plains"], "underground_structures", "bury",
          {"type": "minecraft:uniform", "min_inclusive": {"absolute": -100},
           "max_inclusive": {"absolute": -60}}, "WORLD_SURFACE_WG", 1, 15,
          spacing=200, separation=80)

function("load", """
# Add objectives without resetting any persisted player/altar state on reload.
scoreboard objectives add av.cooldown dummy
scoreboard objectives add av.busy dummy
scoreboard objectives add av.result dummy
scoreboard objectives add av.puzzle dummy
scoreboard objectives add av.trigger dummy
scoreboard objectives add av.notice dummy
scoreboard objectives add av.lastcode dummy
scoreboard objectives add av.auto dummy
scoreboard objectives add av.rgs dummy
scoreboard players set #pulse av.puzzle 0
execute unless data storage aventura:config pilot_extension run data modify storage aventura:config pilot_extension set value 0b
execute store result score #pilot_enabled av.puzzle run data get storage aventura:config pilot_extension
""")
function("tick", """
# Loaded entities only. No chunk forcing and no edits to NPC spawning.
execute as @a[scores={av.cooldown=1..}] run scoreboard players remove @s av.cooldown 1
execute as @a[scores={av.notice=1..}] run scoreboard players remove @s av.notice 1
execute as @e[type=minecraft:interaction,tag=aventura.altar] unless score @s av.busy matches -2147483648..2147483647 run scoreboard players set @s av.busy 0
execute as @e[type=minecraft:interaction,tag=aventura.altar,scores={av.busy=1..}] run scoreboard players remove @s av.busy 1
execute as @e[type=minecraft:interaction,tag=aventura.guardian,tag=!aventura.guardian.floor_v2] at @s run function aventura:guardian/migrate_floor
execute as @e[type=minecraft:interaction,tag=aventura.guardian,scores={av.busy=0}] at @s if entity @a[distance=..20] run function aventura:guardian/proximity_dispatch
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.pillar] unless score @s av.puzzle matches -2147483648..2147483647 run scoreboard players set @s av.puzzle 0
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.pillar] unless score @s av.busy matches -2147483648..2147483647 run scoreboard players set @s av.busy 0
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.pillar,scores={av.puzzle=1}] at @s if entity @a[distance=..10] run function aventura:sky_pillar/reconcile_stale_marker
execute as @e[type=minecraft:interaction,tag=aventura.altar,tag=aventura.sky,tag=!aventura.sky.altar_v1] at @s if block ~ ~ ~ minecraft:polished_granite run function aventura:sky_pillar/migrate_altar
execute as @e[type=minecraft:interaction,tag=aventura.altar,tag=aventura.sky,tag=!aventura.sky.altar_v1] unless block ~ ~ ~ minecraft:polished_granite run tag @s add aventura.sky.altar_v1
execute as @e[type=minecraft:interaction,tag=aventura.moltres,tag=!aventura.moltres.surface_v1] at @s run function aventura:moltres/migrate_surface
execute as @e[type=minecraft:interaction,tag=aventura.zapdos,tag=!aventura.zapdos.access_v1] at @s run function aventura:zapdos/migrate_access
execute as @e[type=minecraft:interaction,tag=aventura.moltres,tag=!aventura.bird.natural_v1] at @s run function aventura:birds/migrate_moltres
execute as @e[type=minecraft:interaction,tag=aventura.zapdos,tag=!aventura.bird.natural_v1] at @s run function aventura:birds/migrate_zapdos
execute as @e[type=minecraft:interaction,tag=aventura.bird.natural_v1] unless score @s av.auto matches -2147483648..2147483647 run scoreboard players set @s av.auto 0
execute as @e[type=minecraft:interaction,tag=aventura.bird.natural_v1,scores={av.auto=1..}] run scoreboard players remove @s av.auto 1
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.pillar,scores={av.busy=1..}] run scoreboard players remove @s av.busy 1
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.pillar,scores={av.puzzle=0,av.busy=0}] at @s if entity @a[distance=..10] run function aventura:sky_pillar/proximity_dispatch
# Preserve the source datapack's dropped-stone interactions as well as the
# explicit socket clicks. A socket is handled only once after a valid stone
# enters its original marker radius.
execute as @e[type=minecraft:interaction,tag=aventura.puzzle.ice_stone,scores={av.puzzle=0}] at @s if entity @a[distance=..10] if entity @e[type=minecraft:item,distance=..4,nbt={Item:{id:"cobblemon:ice_stone"}}] run function aventura:puzzle/drop_dispatch
execute as @e[type=minecraft:interaction,tag=aventura.puzzle.fire_stone,scores={av.puzzle=0}] at @s if entity @a[distance=..10] if entity @e[type=minecraft:item,distance=..4,nbt={Item:{id:"cobblemon:fire_stone"}}] run function aventura:puzzle/drop_dispatch
execute as @e[type=minecraft:interaction,tag=aventura.puzzle.thunder_stone,scores={av.puzzle=0}] at @s if entity @a[distance=..10] if entity @e[type=minecraft:item,distance=..5,nbt={Item:{id:"cobblemon:thunder_stone"}}] run function aventura:puzzle/drop_dispatch
# Source marker effects used outside the offering sockets.
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.hq] unless score @s av.puzzle matches -2147483648..2147483647 run scoreboard players set @s av.puzzle 0
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.hq] at @s if entity @a[distance=..18] run setblock ~ ~1 ~ minecraft:redstone_torch
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.hq,scores={av.puzzle=0}] at @s if entity @a[distance=..18] run function aventura:source_marker/hq_enter
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.netherite] at @s run kill @e[type=minecraft:item,distance=..100,nbt={Item:{id:"minecraft:netherite_block"}}]
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.beacon] at @s run kill @e[type=minecraft:item,distance=..50,nbt={Item:{id:"minecraft:beacon"}}]
execute as @e[type=minecraft:interaction,tag=aventura.source_marker.emerald] at @s run kill @e[type=minecraft:item,distance=..50,nbt={Item:{id:"minecraft:emerald_block"}}]
# Preserve the source datapack's tree trigger for compatible markers supplied by other structures.
execute as @e[type=minecraft:marker,tag=tree] at @s as @a[distance=..20] if items entity @s weapon.mainhand cobblemon:dawn_stone if items entity @s weapon.offhand minecraft:totem_of_undying run setblock ~ ~1 ~ minecraft:redstone_torch
scoreboard players add #pulse av.puzzle 1
execute if score #pulse av.puzzle matches 5.. run scoreboard players set #pulse av.puzzle 0
execute as @e[type=minecraft:interaction,tag=aventura.puzzle] unless score @s av.puzzle matches -2147483648..2147483647 run scoreboard players set @s av.puzzle 0
execute if score #pulse av.puzzle matches 0 as @e[type=minecraft:interaction,tag=aventura.puzzle,tag=!aventura.puzzle.ice_stone,tag=!aventura.puzzle.fire_stone,scores={av.puzzle=0}] at @s if entity @a[distance=..24] run particle minecraft:enchant ~ ~0.8 ~ 0.2 0.35 0.2 0.02 2 force @a[distance=..24]
# Ice source markers are three blocks below their campfires; render above the fire.
execute if score #pulse av.puzzle matches 0 as @e[type=minecraft:interaction,tag=aventura.puzzle.ice_stone,scores={av.puzzle=0}] at @s if entity @a[distance=..12] run particle minecraft:snowflake ~ ~4 ~ 0.15 0.2 0.15 0.005 1 force @a[distance=..12]
execute if score #pulse av.puzzle matches 0 as @e[type=minecraft:interaction,tag=aventura.puzzle.fire_stone,scores={av.puzzle=0}] at @s if entity @a[distance=..12] run particle minecraft:small_flame ~ ~4 ~ 0.15 0.2 0.15 0.005 1 force @a[distance=..12]
execute as @e[type=minecraft:interaction,tag=aventura.moltres,scores={av.puzzle=4..,av.auto=0,av.busy=0}] at @s run function aventura:birds/proximity_moltres
execute as @e[type=minecraft:interaction,tag=aventura.zapdos,scores={av.puzzle=4..,av.auto=0,av.busy=0}] at @s run function aventura:birds/proximity_zapdos
execute as @e[type=minecraft:interaction,tag=aventura.altar] at @s if data entity @s interaction run function aventura:altar/dispatch
""")
function("zapdos/migrate_access", [
    "execute unless block ~ ~1 ~ minecraft:smooth_stone unless block ~ ~1 ~ minecraft:crying_obsidian run return 0",
    "tp @s ~ ~2 ~",
    "execute at @s run setblock ~ ~-1 ~ minecraft:crying_obsidian",
    "tag @s add aventura.zapdos.access_v1",
])
function("moltres/migrate_surface", [
    # Old worlds retain the exact altar UUID, offering score, cooldown and encounter identity.
    "execute unless block ~ ~64 ~ minecraft:terracotta unless block ~ ~64 ~ minecraft:crying_obsidian run return 0",
    "tp @s ~ ~65 ~",
    "execute at @s run setblock ~ ~-1 ~ minecraft:crying_obsidian",
    "tag @s add aventura.moltres.surface_v1",
])
# Keep the exact ledger anchor/UUID and its completed offerings from r3-r8.
# Only remove our known pedestal; never overwrite a player's replacement.
for bird, floor in (("moltres", "terracotta"), ("zapdos", "smooth_stone")):
    function(f"birds/migrate_{bird}", [
        f"execute if block ~ ~-1 ~ minecraft:crying_obsidian run setblock ~ ~-1 ~ minecraft:{floor}",
        "data merge entity @s {width:0.1f,height:0.1f,response:0b}",
        "tag @s add aventura.bird.natural_v1",
    ])
    # Source Moltres: player within 10 blocks of (67.5,79,84.5).
    # Source Zapdos: upper-floor AABB from lower (7,16,-4), size 33x6x33.
    # Local offsets rotate with the root's StructureTemplate yaw.
    selector = ("rotated as @s positioned ^2 ^0 ^-2 as @a[distance=..10,sort=nearest]"
                if bird == "moltres" else
                "rotated as @s positioned ^0 ^9 ^4 positioned ~-16 ~ ~-16 as @a[dx=32,dy=5,dz=32,sort=nearest]")
    function(f"birds/proximity_{bird}", [
        "scoreboard players set @s av.auto 20",
        "tag @s add aventura.handling",
        f"execute {selector} run function aventura:birds/player_{bird}",
        "tag @s remove aventura.handling",
    ])
    spawn_context = "rotated as @e[tag=aventura.handling,limit=1] positioned ^1 ^0 ^0 " if bird == "moltres" else ""
    function(f"birds/player_{bird}", [
        "scoreboard players set #available av.result 0",
        "execute store result score #available av.result run aventura can_begin @e[type=minecraft:interaction,tag=aventura.handling,limit=1]",
        "execute unless score #available av.result matches 1 run return 0",
        "scoreboard players operation #altar av.busy = @e[type=minecraft:interaction,tag=aventura.handling,limit=1] av.busy",
        "tag @s add aventura.proximity",
        f"execute at @e[type=minecraft:interaction,tag=aventura.handling,limit=1] {spawn_context}run function aventura:ritual/{bird}_attempt",
        "tag @s remove aventura.proximity",
    ])
    function(f"birds/hint_{bird}", [
        "title @s actionbar " + json.dumps({"text": "O vento responde lá no alto." if bird == "moltres" else
                                           "Um trovão ressoa sobre o telhado.", "color": "gray"}, ensure_ascii=False),
    ])
function("sky_pillar/reconcile_stale_marker", [
    "tag @s add aventura.pillar_handling",
    "scoreboard players set #available av.result 0",
    "execute as @a[distance=..10,sort=nearest] run function aventura:sky_pillar/reconcile_player",
    "execute if score #available av.result matches 1 run scoreboard players set @s av.puzzle 0",
    "tag @s remove aventura.pillar_handling",
])
function("sky_pillar/migrate_altar", [
    # Migrate only the known old anchor embedded in the summit's granite.
    # Teleporting the entity preserves its UUID and the persistent encounter ledger.
    "execute unless block ~ ~ ~ minecraft:polished_granite run return 0",
    "setblock ~ ~ ~ minecraft:chiseled_polished_blackstone",
    "tp @s ~ ~1 ~",
    "tag @s add aventura.sky.altar_v1",
])
function("sky_pillar/reconcile_player", [
    "scoreboard players set #candidate av.result 0",
    "execute store result score #candidate av.result run aventura can_begin @e[type=minecraft:interaction,tag=aventura.altar,tag=aventura.sky,distance=..18,sort=nearest,limit=1]",
    "execute if score #candidate av.result matches 1 run scoreboard players set #available av.result 1",
])
function("sky_pillar/proximity_dispatch", [
    "scoreboard players set @s av.busy 20",
    "tag @s add aventura.pillar_handling",
    "execute as @a[distance=..10,sort=nearest] at @s run function aventura:sky_pillar/proximity_player",
    "tag @e[type=minecraft:interaction,tag=aventura.pillar_handling,limit=1] remove aventura.pillar_handling",
])
function("sky_pillar/proximity_player", [
    "scoreboard players set @s av.result 0",
    "tag @e[type=minecraft:interaction,tag=aventura.altar,tag=aventura.sky,distance=..18,sort=nearest,limit=1] add aventura.handling",
    "execute unless entity @e[type=minecraft:interaction,tag=aventura.handling,limit=1] run return 0",
    "scoreboard players operation #altar av.busy = @e[type=minecraft:interaction,tag=aventura.handling,limit=1] av.busy",
    "tag @s add aventura.proximity",
    "execute at @e[type=minecraft:interaction,tag=aventura.handling,limit=1] run function aventura:ritual/sky_attempt",
    "tag @s remove aventura.proximity",
    "tag @e[type=minecraft:interaction,tag=aventura.handling] remove aventura.handling",
    "execute if score @s av.result matches 1 run scoreboard players set @e[type=minecraft:interaction,tag=aventura.pillar_handling,limit=1] av.puzzle 1",
    "execute if score @s av.result matches 1 at @s run playsound cobblemon:pokemon.rayquaza.ambient block @a[distance=..100] ~ ~ ~ 100",
])
function("source_marker/hq_enter", [
    "scoreboard players set @s av.puzzle 1",
])
function("admin/relic", [
    'give @s minecraft:blaze_powder[minecraft:custom_data={aventura:{relic:"ember"}},minecraft:item_name={text:"Relíquia das Brasas",color:"gold"},minecraft:lore=[{text:"Ofereça no centro do altar piloto.",color:"gray"}],minecraft:max_stack_size=1] 1',
    message("Piloto: segure a Relíquia das Brasas na mão principal e clique no centro do altar.")])
function("admin/enable_pilot_extension", [
    "data modify storage aventura:config pilot_extension set value 1b",
    "scoreboard players set #pilot_enabled av.puzzle 1",
    message("A extensão opcional do altar piloto foi ativada neste mundo.", "aqua")])
function("admin/disable_pilot_extension", [
    "data modify storage aventura:config pilot_extension set value 0b",
    "scoreboard players set #pilot_enabled av.puzzle 0",
    message("A extensão opcional do altar piloto foi desativada neste mundo.", "yellow")])
function("admin/pilot_extension_status", [
    "execute if score #pilot_enabled av.puzzle matches 1 run return run tellraw @s {\"text\":\"Extensão do altar piloto: ativa.\",\"color\":\"aqua\"}",
    "tellraw @s {\"text\":\"Extensão do altar piloto: desativada.\",\"color\":\"gray\"}"])
function("admin/jade_orb", [
    'give @s minecraft:echo_shard[minecraft:custom_data={aventura:{legends_untold_item:"jade_orb"}},minecraft:item_name={text:"Jade Orb",color:"aqua"},minecraft:item_model="legends_untold:jade_orb",minecraft:max_stack_size=1] 1',
    message("Segure o Jade Orb na mão principal e suba ao topo do Sky Pillar para despertar Rayquaza.", "aqua")])
RELICS = {
    "articuno": ("blue_ice", "Fragmento Glacial", "ice"),
    "moltres": ("fire_charge", "Relíquia Vulcânica", "fire"),
    "zapdos": ("lightning_rod", "Relíquia da Tempestade", "storm"),
    "mewtwo": ("amethyst_shard", "Relíquia Psíquica", "rocket"),
}
for species, (item, display, relic_key) in RELICS.items():
    native_puzzle_items = {"articuno": "cobblemon:ice_stone", "moltres": "cobblemon:fire_stone",
                           "zapdos": "cobblemon:thunder_stone"}
    if species in native_puzzle_items:
        item_name = native_puzzle_items[species].split(":", 1)[1].replace("_", " ").title()
        function(f"admin/{species}_relic", [
            f"give @s {native_puzzle_items[species]} 4",
            message(f"Recebeu quatro {item_name}s. Ofereça uma em cada ponto marcado da estrutura e "
                    + ("depois clique no altar principal." if species == "articuno" else
                       "suba ao cume para despertar Moltres." if species == "moltres" else
                       "suba ao telhado para despertar Zapdos."), "aqua")
        ])
    else:
        function(f"admin/{species}_relic", [
            message("Mewtwo não exige item na progressão original: vença ou capture os três guardiões da Team Rocket HQ.", "aqua")
        ])
function("admin/encounter_relics", [
    f"function aventura:admin/{species}_relic" for species in RELICS if species != "mewtwo"
] + ["function aventura:admin/jade_orb"])
function("admin/place_altar", """
# Operator-only function. Requires a clear 9x9 patch; does not run automatically.
execute unless entity @s[type=minecraft:player] run return 0
execute align xyz positioned ~0.5 ~ ~0.5 run function aventura:admin/place_aligned
""")

place = ["# Refuse unknown blocks/containers before changing any block."]
for x in range(-4, 5):
    for z in range(-4, 5):
        place.append(f"execute unless block ~{x} ~-1 ~{z} #aventura:pilot_ground run return run function aventura:admin/placement_blocked")
        for y in range(0, 7):
            place.append(f"execute unless block ~{x} ~{y} ~{z} #aventura:pilot_clearance run return run function aventura:admin/placement_blocked")
place += [
    "execute if entity @e[type=minecraft:interaction,tag=aventura.altar,distance=..10] run return run function aventura:admin/placement_blocked",
    "fill ~-4 ~-1 ~-4 ~4 ~-1 ~4 minecraft:stone_bricks",
    "fill ~-2 ~-1 ~-2 ~2 ~-1 ~2 minecraft:polished_basalt[axis=y]",
    "setblock ~ ~ ~ minecraft:crying_obsidian",
]
for x in (-3, 3):
    for z in (-3, 3):
        place += [f"fill ~{x} ~ ~{z} ~{x} ~1 ~{z} minecraft:chiseled_stone_bricks",
                  f"setblock ~{x} ~2 ~{z} minecraft:lantern"]
place += [
    'summon minecraft:interaction ~ ~1 ~ {Tags:["aventura.altar"],width:1.5f,height:1.3f,response:1b}',
    "scoreboard players set @e[type=minecraft:interaction,tag=aventura.altar,distance=..2,sort=nearest,limit=1] av.busy 0",
    "tp @s ~ ~ ~3",
    message("Altar piloto criado. Você foi movido para a frente do pedestal. Use /function aventura:admin/relic."),
]
function("admin/place_aligned", place)
function("admin/placement_blocked", [message("Área recusada: use um local plano e livre de 9×9 blocos e 7 de altura, longe de outros altares. Nenhum bloco foi alterado.", "red"), "return 0"])

function("altar/dispatch", """
# Runs synchronously as the exact clicked altar, at its position.
# The handling tag exists only during this call (no scheduled continuations).
tag @s add aventura.handling
scoreboard players operation #altar av.busy = @s av.busy
execute if entity @s[tag=aventura.sky] on target run function aventura:ritual/sky_attempt
execute if entity @s[tag=aventura.articuno] on target run function aventura:ritual/articuno_attempt
execute if entity @s[tag=aventura.moltres] on target run function aventura:birds/hint_moltres
execute if entity @s[tag=aventura.zapdos] on target run function aventura:birds/hint_zapdos
execute if entity @s[tag=aventura.puzzle.ice_stone] on target run function aventura:puzzle/ice_stone
execute if entity @s[tag=aventura.puzzle.fire_stone] on target run function aventura:puzzle/fire_stone
execute if entity @s[tag=aventura.puzzle.thunder_stone] on target run function aventura:puzzle/thunder_stone
execute if entity @s[tag=aventura.guardian.blastoise] on target run function aventura:guardian/blastoise
execute if entity @s[tag=aventura.guardian.charizard] on target run function aventura:guardian/charizard
execute if entity @s[tag=aventura.guardian.venusaur] on target run function aventura:guardian/venusaur
execute if entity @s[tag=aventura.mewtwo] on target run function aventura:ritual/mewtwo_attempt
execute if entity @s[tag=aventura.teleport.up] on target run function aventura:team_rocket/teleport_up
execute if entity @s[tag=aventura.teleport.down] on target run function aventura:team_rocket/teleport_down
execute if entity @s[tag=aventura.lu.mew] on target run function aventura:legends_untold/click_mew
execute if entity @s[tag=aventura.lu.xerneas] on target run function aventura:legends_untold/click_xerneas
execute if entity @s[tag=aventura.lu.walkingwake] on target run function aventura:legends_untold/click_walkingwake
execute if entity @s[tag=aventura.lu.ironleaves] on target run function aventura:legends_untold/click_ironleaves
execute if entity @s[tag=aventura.lu.rayquaza] on target run function aventura:legends_untold/click_rayquaza
execute unless entity @s[tag=aventura.sky] unless entity @s[tag=aventura.articuno] unless entity @s[tag=aventura.moltres] unless entity @s[tag=aventura.zapdos] unless entity @s[tag=aventura.mewtwo] unless entity @s[tag=aventura.guardian] unless entity @s[tag=aventura.teleport] unless entity @s[tag=aventura.legends_untold] unless entity @s[tag=aventura.puzzle] on target run function aventura:ritual/attempt
data remove entity @s interaction
tag @s remove aventura.handling
""")
function("team_rocket/teleport_up", [
    "execute unless entity @s[type=minecraft:player] run return 0",
    "execute at @e[type=minecraft:interaction,tag=aventura.handling,limit=1] run tp @s ~ ~7.5 ~2",
    'tellraw @s {"text":"O mecanismo o transportou para o nível superior da base.","color":"gray"}',
])
function("team_rocket/teleport_down", [
    "execute unless entity @s[type=minecraft:player] run return 0",
    "execute at @e[type=minecraft:interaction,tag=aventura.handling,limit=1] run tp @s ~ ~-10.5 ~2",
    'tellraw @s {"text":"O mecanismo o transportou para o nível inferior da base.","color":"gray"}',
])
function("guardian/proximity_dispatch", """
# Keep the source's 20-block chamber trigger. A per-altar cooldown prevents
# repeated spawn checks while the player stays inside the chamber.
tag @s add aventura.handling
execute as @a[distance=..20,sort=nearest,limit=1] if entity @e[type=minecraft:interaction,tag=aventura.guardian.blastoise,tag=aventura.handling,limit=1] run function aventura:guardian/proximity_blastoise
execute as @a[distance=..20,sort=nearest,limit=1] if entity @e[type=minecraft:interaction,tag=aventura.guardian.charizard,tag=aventura.handling,limit=1] run function aventura:guardian/proximity_charizard
execute as @a[distance=..20,sort=nearest,limit=1] if entity @e[type=minecraft:interaction,tag=aventura.guardian.venusaur,tag=aventura.handling,limit=1] run function aventura:guardian/proximity_venusaur
tag @s remove aventura.handling
""")
function("guardian/migrate_floor", [
    "# Repair only the known HQ pattern; preserve player-modified floors.",
    "execute if block ~ ~1 ~ minecraft:red_terracotta if block ~ ~-1 ~ minecraft:crying_obsidian run setblock ~ ~-1 ~ minecraft:air",
    "execute if block ~ ~1 ~ minecraft:red_terracotta if block ~ ~-1 ~ minecraft:air run setblock ~ ~1 ~ minecraft:crying_obsidian",
    "data merge entity @s {height:3.0f}",
    "tag @s add aventura.guardian.floor_v2",
])
attempt = [
    "execute unless entity @s[type=minecraft:player] run return 0",
    "execute if score #altar av.busy matches 1.. run return run function aventura:ritual/busy",
    "execute if score @s av.cooldown matches 1.. run return run function aventura:ritual/cooldown",
    f"execute unless items entity @s weapon.mainhand {RELIC} run return run function aventura:ritual/wrong_item",
    "scoreboard players set #available av.result 0",
    "execute store result score #available av.result run aventura can_begin @e[type=minecraft:interaction,tag=aventura.handling,limit=1]",
    "execute unless score #available av.result matches 1 run return run function aventura:ritual/active",
    "execute positioned ~ ~3 ~ if entity @e[type=cobblemon:pokemon,distance=..0.75] run return run function aventura:ritual/occupied",
    "# Verify the full spawn clearance before invoking the privileged command.",
]
for x in range(-2, 3):
    for z in range(-2, 3):
        for y in range(2, 7):
            attempt.append(f"execute unless block ~{x} ~{y} ~{z} minecraft:air run return run function aventura:ritual/blocked")
attempt += [
    "scoreboard players set #spawn av.result 0",
    'execute store result score #spawn av.result run function aventura:ritual/spawn {species:"moltres",level:70,height:3}',
    "execute unless score #spawn av.result matches 1 run return run function aventura:ritual/failed",
    "execute positioned ~ ~3 ~ run tag @e[type=cobblemon:pokemon,distance=..0.05,limit=1,sort=nearest] add aventura.pilot",
    "scoreboard players set #record av.result 0",
    "execute positioned ~ ~3 ~ store result score #record av.result run aventura begin @e[type=minecraft:interaction,tag=aventura.handling,limit=1] @e[type=cobblemon:pokemon,tag=aventura.pilot,distance=..0.05,sort=nearest,limit=1]",
    "execute unless score #record av.result matches 1 run return run function aventura:ritual/failed",
    f"clear @s {RELIC} 1",
    "scoreboard players set @s av.result 1",
    "scoreboard players set @s av.cooldown 1200",
    "scoreboard players set @e[type=minecraft:interaction,tag=aventura.handling,limit=1] av.busy 1200",
    "playsound cobblemon:pokemon.moltres.cry master @a[distance=..48] ~ ~ ~ 1 1",
    "particle minecraft:flame ~ ~1 ~ 0.5 0.6 0.5 0.02 50",
    message("O item oferecido despertou Moltres! Inicie a batalha pelos controles normais do Cobblemon. Altar em recarga por 60 segundos."),
    "return 1",
]
function("ritual/attempt", [
    "execute unless score #pilot_enabled av.puzzle matches 1 run return run function aventura:ritual/extension_disabled",
    *attempt,
])
function("ritual/extension_disabled", [
    "scoreboard players set @s av.result -9",
    message("O altar piloto é uma extensão opcional e está desativado. Um operador pode ativá-lo com /function aventura:admin/enable_pilot_extension.", "yellow"),
    "return 0",
])
sky_attempt = [line.replace('ritual/wrong_item', 'ritual/sky_wrong_item')
    .replace('species:"moltres",level:70', 'species:"rayquaza",level:70')
               .replace(f"weapon.mainhand {RELIC}", f"weapon.mainhand {JADE_ORB}")
               .replace(f"clear @s {RELIC}", f"clear @s {JADE_ORB}")
               .replace('cobblemon:pokemon.moltres.cry', 'cobblemon:pokemon.rayquaza.ambient')
               .replace('minecraft:flame', 'minecraft:end_rod')
               .replace('O item oferecido despertou Moltres', 'A aproximação ao topo despertou Rayquaza')
               for line in attempt]
# Both source encounters are consolidated here: keep the LegendaryStructures
# summit/trigger and require the Legends Untold Jade Orb.
sky_attempt = [line for line in sky_attempt if not line.startswith(
    "playsound cobblemon:pokemon.rayquaza.ambient master ")]


def relocate_spawn(lines: list[str], height: int) -> list[str]:
    """Keep clearance checks and encounter tracking centered on the source spawn point."""
    # The legacy pilot checks start one block below its spawn. Imported encounters
    # must check from their feet upward, preserving the floor underneath.
    shift = height - 2
    result = []
    for line in lines:
        line = line.replace("height:3}", f"height:{height}}}")
        line = line.replace("~ ~3 ~", f"~ ~{height} ~")
        if line.startswith("execute unless block ~"):
            # Preserve the original 5x5x5 clearance volume around the encounter.
            line = re.sub(r"(execute unless block ~-?\d+ ~)(-?\d+)( ~-?\d+ minecraft:air)",
                          lambda match: f"{match.group(1)}{int(match.group(2)) + shift}{match.group(3)}",
                          line, count=1)
        result.append(line)
    return result


# The imported click targets sit one block above the original command blocks.
# Articuno uses the cleared column above its raised pad; other offsets preserve source Y.
SOURCE_SPAWN_OFFSETS = {
    "articuno": 2,
    "moltres": 0,
    "zapdos": 11,
    # The HQ interaction now sits just above the visible floor dais; spawn at
    # the same level instead of four blocks above the old buried command block.
    "mewtwo": 0,
    "rayquaza": 1,
    "blastoise": 2,
    "charizard": 2,
    "venusaur": 2,
}
sky_attempt = relocate_spawn(sky_attempt, SOURCE_SPAWN_OFFSETS["rayquaza"])
# relocate_spawn already excludes the solid floor from the native spawn volume.


def accept_native_item(lines: list[str], source_item: str, relic_match: str) -> list[str]:
    """Allow the original survival item, while retaining the admin-test relic."""
    result = []
    for line in lines:
        if line.startswith("execute unless items entity @s weapon.mainhand "):
            wrong_function = line.split("run return run function ", 1)[1]
            result.extend([
                "scoreboard players set #input av.result 0",
                f"execute if items entity @s weapon.mainhand {source_item} run scoreboard players set #input av.result 1",
                f"execute if score #input av.result matches 0 if items entity @s weapon.mainhand {relic_match} run scoreboard players set #input av.result 2",
                f"execute unless score #input av.result matches 1.. run return run function {wrong_function}",
            ])
        elif line.startswith("clear @s "):
            result.extend([
                f"execute if score #input av.result matches 1 run clear @s {source_item} 1",
                f"execute if score #input av.result matches 2 run clear @s {relic_match} 1",
            ])
        else:
            result.append(line)
    return result


function("ritual/sky_attempt", sky_attempt)
function("ritual/sky_wrong_item", [
    "scoreboard players set @s av.result -3",
    message("Segure o Jade Orb na mão principal para despertar Rayquaza no Sky Pillar.", "yellow"),
    "return 0"])

# The source datapack used dropped items near four markers for each bird. These
# sockets preserve the four offerings as direct clicks and keep each point's
# visible block effects in the source template.
PUZZLE_SOCKETS = {
    "ice_stone": ("articuno", "Articuno", "cobblemon:ice_stone", 4, 5, [
        f"execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.ice_stone.{i},limit=1] run setblock ~ ~3 ~ minecraft:soul_campfire[lit=true]"
        for i in range(1, 5)
    ], "cobblemon:pokemon.articuno.ambient"),
    "fire_stone": ("moltres", "Moltres", "cobblemon:fire_stone", 4, 5, [
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.1,limit=1] run setblock ~-2 ~5 ~-1 minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.1,limit=1] run setblock ~-2 ~5 ~1 minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.1,limit=1] run setblock ~-2 ~6 ~ minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.1,limit=1] run summon minecraft:lightning_bolt ~-2 ~6 ~",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.2,limit=1] run setblock ~-1 ~5 ~-1 minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.2,limit=1] run setblock ~1 ~5 ~-1 minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.2,limit=1] run setblock ~ ~6 ~-1 minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.2,limit=1] run summon minecraft:lightning_bolt ~ ~6 ~-1",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.3,limit=1] run setblock ~2 ~5 ~-1 minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.3,limit=1] run setblock ~2 ~5 ~1 minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.3,limit=1] run setblock ~2 ~6 ~ minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.3,limit=1] run summon minecraft:lightning_bolt ~2 ~6 ~",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.4,limit=1] run setblock ~-1 ~5 ~-1 minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.4,limit=1] run setblock ~-1 ~5 ~1 minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.4,limit=1] run setblock ~-1 ~6 ~ minecraft:fire",
        "execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone.4,limit=1] run summon minecraft:lightning_bolt ~-1 ~6 ~",
    ], "cobblemon:pokemon.moltres.ambient"),
    "thunder_stone": ("zapdos", "Zapdos", "cobblemon:thunder_stone", 5, 3, [
        line for i in range(4) for line in (
            f"execute at @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.thunder_stone.{i + 1},limit=1] run setblock ~1 ~4 ~4 minecraft:air",
        )
    ] + ["execute if score #progress av.result matches 4.. run weather thunder"],
      "cobblemon:pokemon.zapdos.ambient"),
}
for socket_type, (root, display, native_item, drop_radius, torch_depth, outputs, cue) in PUZZLE_SOCKETS.items():
    root_tag = f"aventura.{root}"
    function(f"puzzle/{socket_type}", [
        "execute unless entity @s[type=minecraft:player] run return 0",
        "execute if score #altar av.busy matches 1.. run return run function aventura:ritual/busy",
        "execute if score @e[type=minecraft:interaction,tag=aventura.handling,limit=1] av.puzzle matches 1.. run return run function aventura:puzzle/already",
        f"execute unless entity @e[type=minecraft:interaction,tag={root_tag},distance=..128,sort=nearest,limit=1] run return run function aventura:puzzle/missing_root",
        f"execute if score @s av.trigger matches 1 unless entity @e[type=minecraft:item,distance=..{drop_radius},nbt={{Item:{{id:\"{native_item}\"}}}}] run return run function aventura:puzzle/wrong_{socket_type}",
        f"execute unless score @s av.trigger matches 1 unless items entity @s weapon.mainhand {native_item} run return run function aventura:puzzle/wrong_{socket_type}",
        f"execute if score @s av.trigger matches 1 run kill @e[type=minecraft:item,distance=..{drop_radius},nbt={{Item:{{id:\"{native_item}\"}}}}]",
        f"execute unless score @s av.trigger matches 1 run clear @s {native_item} 1",
        "scoreboard players set @e[type=minecraft:interaction,tag=aventura.handling,limit=1] av.puzzle 1",
        f"scoreboard players add @e[type=minecraft:interaction,tag={root_tag},distance=..128,sort=nearest,limit=1] av.puzzle 1",
        "scoreboard players set #progress av.result 0",
        f"execute store result score #progress av.result run scoreboard players get @e[type=minecraft:interaction,tag={root_tag},distance=..128,sort=nearest,limit=1] av.puzzle",
        *outputs,
        f"playsound {cue} master @a[distance=..48] ~ ~ ~ 0.7 1",
        "execute if score #progress av.result matches 4.. run " + message(
            "O calor sobe pela montanha. Algo desperta onde o céu toca a pedra."
            if root == "moltres" else
            "A corrente se recompõe. Um trovão responde sobre o telhado."
            if root == "zapdos" else f"As quatro oferendas foram aceitas. O altar de {display} está ativo.", "gold"),
        f"execute unless score #progress av.result matches 4.. run tellraw @s {{\"text\":\"Oferenda aceita. Continue nos demais pontos de {display}.\",\"color\":\"aqua\"}}",
        "return 1",
    ])
    function(f"puzzle/wrong_{socket_type}", [
        f"tellraw @s {{\"text\":\"Este ponto exige {native_item.split(':',1)[1].replace('_',' ').title()}.\",\"color\":\"yellow\"}}",
        "return 0",
    ])
    function(f"puzzle/locked_{root}", [
        message(("Quatro chamas aguardam o frio de uma pedra. Quando todas mudarem, retorne ao coração do gelo."
                 if root == "articuno" else
                 "Quatro recipientes vazios guardam a lembrança do fogo. O cume responderá quando todos despertarem."
                 if root == "moltres" else f"Ative os quatro pontos de oferenda ao redor antes de despertar {display}."), "yellow"),
        "return 0",
    ])
function("puzzle/drop_dispatch", [
    "tag @s add aventura.handling",
    "scoreboard players operation #altar av.busy = @s av.busy",
    "execute as @a[distance=..10,sort=nearest,limit=1] run function aventura:puzzle/drop_caller",
    "tag @s remove aventura.handling",
])
function("puzzle/drop_caller", [
    "scoreboard players set @s av.trigger 1",
    "execute if entity @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.ice_stone] run function aventura:puzzle/ice_stone",
    "execute if entity @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.fire_stone] run function aventura:puzzle/fire_stone",
    "execute if entity @e[type=minecraft:interaction,tag=aventura.handling,tag=aventura.puzzle.thunder_stone] run function aventura:puzzle/thunder_stone",
    "scoreboard players set @s av.trigger 0",
])
function("puzzle/already", [
    'tellraw @s {"text":"Esta oferenda já foi ativada. Procure os outros três pontos.","color":"yellow"}',
    "return 0",
])
function("puzzle/missing_root", [
    'tellraw @s {"text":"Não encontrei o altar principal desta estrutura. Gere a estrutura em chunks novos após atualizar.","color":"red"}',
    "return 0",
])
# Delay the mod property parser until species registries are ready at execution.
for species, level in (("articuno", 50), ("moltres", 50), ("zapdos", 50), ("mewtwo", 80)):
    item, display, relic_key = RELICS[species]
    relic_match = f'minecraft:{item}[minecraft:custom_data~{{aventura:{{relic:"{relic_key}"}}}}]'
    lines = [line.replace(RELIC, relic_match)
             .replace("ritual/wrong_item", f"ritual/{species}_wrong_item")
             .replace('species:"moltres",level:70', f'species:"{species}",level:{level}')
             .replace("cobblemon:pokemon.moltres.cry", f"cobblemon:pokemon.{species}.ambient")
             .replace("minecraft:flame", {"articuno": "minecraft:snowflake", "moltres": "minecraft:flame",
                                           "zapdos": "minecraft:electric_spark", "mewtwo": "minecraft:portal"}[species])
             .replace("despertou Moltres", f"despertou {species.title()}")
             for line in attempt]
    lines = relocate_spawn(lines, SOURCE_SPAWN_OFFSETS[species])
    if species in {"moltres", "zapdos"}:
        # Match each species' native collision footprint instead of rejecting
        # decorative branches/walls outside it. Moltres moves one block along
        # local X on the summit, not ten blocks into the air.
        lines = [line for line in lines if not line.startswith("execute unless block ~")]
        insert_at = lines.index("scoreboard players set #spawn av.result 0")
        lines[insert_at:insert_at] = [
            f"execute unless block ~{x} ~{y} ~{z} minecraft:air run return run function aventura:ritual/blocked"
            for x in range(-1, 2) for z in range(-1, 2)
            for y in range(SOURCE_SPAWN_OFFSETS[species], SOURCE_SPAWN_OFFSETS[species] + (4 if species == "moltres" else 3))
        ]
        lines = [line for line in lines if not line.startswith("playsound cobblemon:")
                 and "O item oferecido despertou" not in line]
        success_at = lines.index("scoreboard players set @s av.result 1")
        lines[success_at + 1:success_at + 1] = [
            f"execute positioned ~ ~{SOURCE_SPAWN_OFFSETS[species]} ~ run playsound cobblemon:pokemon.{species}.ambient master @a[distance=..100] ~ ~ ~ 1 1",
            message("Algo pousou sobre o telhado." if species == "zapdos" else
                    "Um grito ecoa do cume. Moltres despertou!", "gold"),
        ]
    if species == "mewtwo":
        # The source has no item cost for Mewtwo: the three guardian encounters
        # are its actual gate. Keep the legacy Mewtwo relic command available,
        # but don't require or consume it in the natural structure progression.
        lines = [line for line in lines if not line.startswith(
            ("execute unless items entity @s weapon.mainhand ", "clear @s "))]
        lines = [line.replace("aventura:ritual/spawn ", "aventura:ritual/spawn_canonical ") for line in lines]
        lines = [line.replace("O item oferecido despertou Mewtwo", "A câmara se abriu e Mewtwo apareceu")
                 for line in lines]
    if species == "mewtwo":
        gate = []
        for guardian in ("blastoise", "charizard", "venusaur"):
            selector = ("@e[type=minecraft:interaction,tag=aventura.guardian."
                        f"{guardian},distance=..120,limit=1]")
            gate.extend([
                f"scoreboard players set #done_{guardian} av.result 0",
                f"execute if entity {selector} store result score #done_{guardian} av.result run aventura resolved {selector}",
                f"execute unless score #done_{guardian} av.result matches 1 run return run function aventura:ritual/mewtwo_guardians",
            ])
        insert_at = next(index for index, line in enumerate(lines)
                         if line.startswith("scoreboard players set #available "))
        lines[insert_at:insert_at] = gate
        # The source frees Mewtwo's glass chamber, breaks a nearby pane and
        # plays the release cue when the encounter starts.
        release_effects = [
            "fill ~-2 ~1 ~-13 ~2 ~8 ~-9 minecraft:air",
            "fill ~-1 ~3 ~-8 ~-1 ~6 ~-8 minecraft:air",
            "fill ~ ~4 ~-7 ~ ~7 ~-7 minecraft:air",
            "fill ~1 ~4 ~-7 ~1 ~6 ~-7 minecraft:air",
            "setblock ~4 ~-4 ~ minecraft:air destroy",
            "execute positioned ~4 ~-5 ~4 run playsound cobblemon:pokemon.mewtwo.ambient master @a[distance=..100] ~ ~ ~ 100 1",
            "execute positioned ~6 ~-5 ~-3 run playsound cobblemon:pokemon.mewtwo.ambient master @a[distance=..100] ~ ~ ~ 100 1",
            'execute positioned ~6 ~-5 ~2 run tellraw @a {"text":"*Claash!*… Um som de vidro se quebrando ecoa pela base.","color":"gray"}',
        ]
        success_at = next(index for index, line in enumerate(lines)
                          if line == "scoreboard players set @s av.result 1")
        lines[success_at + 1:success_at + 1] = release_effects
    native_items = {"articuno": "cobblemon:ice_stone", "moltres": "cobblemon:fire_stone",
                    "zapdos": "cobblemon:thunder_stone"}
    if species in native_items:
        lines = [line for line in lines if not line.startswith(
            ("execute unless items entity @s weapon.mainhand ", "clear @s "))]
        lines.insert(1, f"execute unless score @e[type=minecraft:interaction,tag=aventura.{species},distance=..128,sort=nearest,limit=1] av.puzzle matches 4.. run return run function aventura:puzzle/locked_{species}")
        lines = [line.replace(f"O item oferecido despertou {species.title()}",
                              f"As quatro oferendas despertaram {species.title()}") for line in lines]
    function(f"ritual/{species}_attempt", lines)
    function(f"ritual/{species}_wrong_item", [
        "scoreboard players set @s av.result -3",
        message({"articuno": "Use uma Pedra de Gelo no altar de Articuno; a relíquia de teste também funciona.",
                 "moltres": "Use uma Pedra de Fogo no altar de Moltres; a relíquia de teste também funciona.",
                 "zapdos": "Use uma Pedra do Trovão no altar de Zapdos; a relíquia de teste também funciona.",
                 "mewtwo": f"Segure a {display} na mão principal; o item comum não serve."}[species], "yellow"),
        "return 0"])

GUARDIAN_SOURCE_DOORS = {
    # Relative block outputs translated from the original HQ command blocks.
    # Each tuple stores the no-guardian torch, player-entry air block, and
    # torches enabled while the guardian is active.
    "blastoise": ((2, 0, -2), (1, 0, 0), [(-1, 0, -2), (-1, 0, 0)]),
    "charizard": ((2, 0, -2), (0, 0, -1), [(0, 0, 1), (2, 0, 1)]),
    "venusaur": ((-2, 0, -2), (-1, 0, 0), [(1, 0, -2), (1, 0, 0)]),
}


for guardian, level in (("blastoise", 65), ("charizard", 65), ("venusaur", 65)):
    idle_torch, entry_air, active_torches = GUARDIAN_SOURCE_DOORS[guardian]
    function(f"guardian/proximity_{guardian}", [
        "execute unless entity @s[type=minecraft:player] run return 0",
        "scoreboard players set #altar av.busy 0",
        "scoreboard players operation #altar av.busy = @e[type=minecraft:interaction,tag=aventura.handling,limit=1] av.busy",
        "execute if score #altar av.busy matches 1.. run return 0",
        "scoreboard players set #resolved av.result 0",
        f"execute store result score #resolved av.result run aventura resolved @e[type=minecraft:interaction,tag=aventura.handling,limit=1]",
        "execute if score #resolved av.result matches 1 run return 0",
        "scoreboard players set #available av.result 0",
        "execute store result score #available av.result run aventura can_begin @e[type=minecraft:interaction,tag=aventura.handling,limit=1]",
        "execute unless score #available av.result matches 1 run return 0",
        f"setblock ~{idle_torch[0]} ~{idle_torch[1]} ~{idle_torch[2]} minecraft:redstone_torch",
        f"setblock ~{entry_air[0]} ~{entry_air[1]} ~{entry_air[2]} minecraft:cave_air",
        "scoreboard players set @e[type=minecraft:interaction,tag=aventura.handling,limit=1] av.busy 40",
        f"function aventura:guardian/{guardian}",
        "return 1",
    ])
    function(f"guardian/{guardian}", [
        "execute unless entity @s[type=minecraft:player] run return 0",
        "execute if score #altar av.busy matches 1.. run return run function aventura:ritual/busy",
        "scoreboard players set #resolved av.result 0",
        f"execute store result score #resolved av.result run aventura resolved @e[type=minecraft:interaction,tag=aventura.handling,limit=1]",
        f"execute if score #resolved av.result matches 1 run return run function aventura:guardian/{guardian}_done",
        "scoreboard players set #available av.result 0",
        "execute store result score #available av.result run aventura can_begin @e[type=minecraft:interaction,tag=aventura.handling,limit=1]",
        "execute unless score #available av.result matches 1 run return run function aventura:ritual/active",
        f"execute positioned ~ ~{SOURCE_SPAWN_OFFSETS[guardian]} ~ if entity @e[type=cobblemon:pokemon,distance=..0.75] run return run function aventura:ritual/occupied",
        *[f"execute unless block ~{x} ~{y + SOURCE_SPAWN_OFFSETS[guardian] - 3} ~{z} minecraft:air "
          + (f"unless block ~{x} ~{y + SOURCE_SPAWN_OFFSETS[guardian] - 3} ~{z} minecraft:water "
             if guardian == "blastoise" and y == 3 else "")
          + "run return run function aventura:ritual/blocked"
          for x in range(-2, 3) for z in range(-2, 3) for y in range(3, 8)],
        "scoreboard players set #spawn av.result 0",
        f'execute store result score #spawn av.result run function aventura:ritual/spawn {{species:"{guardian}",level:{level},height:{SOURCE_SPAWN_OFFSETS[guardian]}}}',
        "execute unless score #spawn av.result matches 1 run return run function aventura:ritual/failed",
        f"execute positioned ~ ~{SOURCE_SPAWN_OFFSETS[guardian]} ~ run tag @e[type=cobblemon:pokemon,distance=..0.05,limit=1,sort=nearest] add aventura.pilot",
        "scoreboard players set #record av.result 0",
        f"execute positioned ~ ~{SOURCE_SPAWN_OFFSETS[guardian]} ~ store result score #record av.result run aventura begin @e[type=minecraft:interaction,tag=aventura.handling,limit=1] @e[type=cobblemon:pokemon,tag=aventura.pilot,distance=..0.05,sort=nearest,limit=1]",
        "execute unless score #record av.result matches 1 run return run function aventura:ritual/failed",
        "scoreboard players set @s av.result 1",
        *[f"setblock ~{x} ~{y} ~{z} minecraft:redstone_torch" for x, y, z in active_torches],
        f"playsound cobblemon:pokemon.{guardian}.ambient master @a[distance=..48] ~ ~ ~ 1 1",
        f"tellraw @s {json.dumps({'text': f'Guardião {guardian.title()} despertou! Vença ou capture para abrir a câmara de Mewtwo.', 'color': 'gold'}, ensure_ascii=False)}",
        "return 1",
    ])
    function(f"guardian/{guardian}_done", [
        "scoreboard players set @s av.result -8",
        message(f"O guardião {guardian.title()} desta câmara já foi vencido ou capturado." , "yellow"),
        "return 0",
    ])

function("ritual/mewtwo_guardians", [
    "scoreboard players set @s av.result -9",
    message("A câmara permanece selada. Vença ou capture Blastoise, Charizard e Venusaur nos três altares da base." , "yellow"),
    "return 0",
])
function("ritual/spawn", '$return run spawnpokemonat ~ ~$(height) ~ $(species) level=$(level)')
function("ritual/spawn_canonical", '$return run spawnpokemonat ~ ~$(height) ~ $(species) level=$(level)')

# RGS v1 uses the server arena controller and the imported arenas-v1.json contract.
# Do not also run the legacy pressure/button polling functions: it would summon
# trainers and charge gems a second time, without a player/arena transaction.

LEGENDS_UNTOLD_ENCOUNTERS = {
    "mew": ("mew_ruins", 30, 3, "Faraway Ruins"),
    "xerneas": ("xerneas_tree", 50, 3, "Tree of Life"),
    "walkingwake": ("water_den", 75, 3, "Water Tera Den"),
    "ironleaves": ("psychic_den", 75, 3, "Psychic Tera Den"),
}
function("legends_untold/click_rayquaza", [
    "execute unless entity @s[type=minecraft:player] run return 0",
    "function aventura:legends_untold/trigger_rayquaza",
])
function("legends_untold/trigger_rayquaza", [
    "execute unless entity @s[type=minecraft:player] run return 0",
    message("O encontro de Rayquaza foi reunido ao Sky Pillar de LegendaryStructures. Segure o Jade Orb e aproxime-se do marcador no topo.", "aqua"),
    "return 0",
])
for species in ("mew", "xerneas", "walkingwake", "ironleaves"):
    function(f"legends_untold/click_{species}", [
        "execute unless entity @s[type=minecraft:player] run return 0",
        f"function aventura:legends_untold/trigger_{species}",
    ])
function("legends_untold/need_jade_orb", [
    'tellraw @s {"text":"Segure o Jade Orb na mão principal e aproxime-se do marcador no topo do Sky Pillar.","color":"aqua"}',
    "return 0",
])
for species, (_, level, height, display) in LEGENDS_UNTOLD_ENCOUNTERS.items():
    altar_tag = f"aventura.lu.{species}"
    function(f"legends_untold/trigger_{species}", [
        "execute unless entity @s[type=minecraft:player] run return 0",
        "tag @s add aventura.lu_caller",
        f"execute as @e[type=minecraft:interaction,tag=aventura.altar,tag=aventura.legends_untold,tag={altar_tag},distance=..128,sort=nearest,limit=1] at @s run function aventura:legends_untold/start_{species}",
        f"execute unless entity @e[type=minecraft:interaction,tag=aventura.altar,tag=aventura.legends_untold,tag={altar_tag},distance=..128,limit=1] run tellraw @s {{\"text\":\"Não encontrei o pedestal de encontro nesta estrutura. Se ela já existia antes da atualização, gere uma nova estrutura em chunks novos.\",\"color\":\"red\"}}",
        "tag @s remove aventura.lu_caller",
    ])
    function(f"legends_untold/start_{species}", [
        "scoreboard players set #available av.result 0",
        f"execute as @a[tag=aventura.lu_caller,distance=..128,sort=nearest,limit=1] store result score #available av.result run aventura can_begin @e[type=minecraft:interaction,tag={altar_tag},distance=..128,sort=nearest,limit=1]",
        f"execute unless score #available av.result matches 1 run return run function aventura:legends_untold/active_{species}",
        f"execute positioned ~ ~{height} ~ if entity @e[type=cobblemon:pokemon,distance=..0.75] run return run function aventura:legends_untold/occupied",
        f'scoreboard players set #spawn av.result 0',
        f'execute store result score #spawn av.result run function aventura:ritual/{"spawn_canonical" if species == "mew" else "spawn"} {{species:"{species}",level:{level},height:{height}}}',
        "execute unless score #spawn av.result matches 1 run return run function aventura:legends_untold/failed",
        f"execute positioned ~ ~{height} ~ run tag @e[type=cobblemon:pokemon,distance=..0.05,sort=nearest,limit=1,nbt={{Pokemon:{{Species:\"cobblemon:{species}\"}}}}] add aventura.pilot",
        f"execute positioned ~ ~{height} ~ run tag @e[type=cobblemon:pokemon,tag=aventura.pilot,distance=..0.05,sort=nearest,limit=1,nbt={{Pokemon:{{Species:\"cobblemon:{species}\"}}}}] add aventura.lu_target",
        f"execute unless entity @e[type=cobblemon:pokemon,tag=aventura.lu_target,distance=..128,limit=1] run return run function aventura:legends_untold/failed",
        "scoreboard players set #record av.result 0",
        f"execute as @a[tag=aventura.lu_caller,distance=..128,sort=nearest,limit=1] store result score #record av.result run aventura begin @e[type=minecraft:interaction,tag={altar_tag},distance=..128,sort=nearest,limit=1] @e[type=cobblemon:pokemon,tag=aventura.lu_target,distance=..128,limit=1]",
        "tag @e[type=cobblemon:pokemon,tag=aventura.lu_target] remove aventura.lu_target",
        "execute unless score #record av.result matches 1 run return run function aventura:legends_untold/failed",
        "playsound minecraft:block.beacon.activate master @a[distance=..48] ~ ~ ~ 0.8 1.4",
        f"execute as @a[tag=aventura.lu_caller,distance=..128,sort=nearest,limit=1] run tellraw @s {{\"text\":\"{display}: encontro iniciado. Você pode capturar, derrotar ou usar /aventura abandonar depois de sair da batalha.\",\"color\":\"gold\"}}",
        "return 1",
    ])
    function(f"legends_untold/done_{species}", [
        f"execute as @a[tag=aventura.lu_caller,distance=..128,sort=nearest,limit=1] run tellraw @s {{\"text\":\"O encontro desta estrutura já foi concluído.\",\"color\":\"yellow\"}}",
        "return 0",
    ])
    function(f"legends_untold/active_{species}", [
        f"execute as @a[tag=aventura.lu_caller,distance=..128,sort=nearest,limit=1] run tellraw @s {{\"text\":\"Há um encontro ativo ou uma recarga neste santuário. Consulte /aventura encontro.\",\"color\":\"yellow\"}}",
        "return 0",
    ])
function("legends_untold/occupied", [
    "execute as @a[tag=aventura.lu_caller,distance=..128,sort=nearest,limit=1] run tellraw @s {\"text\":\"Há um Pokémon exatamente no ponto de aparição. Afaste-o e tente novamente.\",\"color\":\"yellow\"}",
    "return 0",
])
function("legends_untold/failed", [
    "execute as @a[tag=aventura.lu_caller,distance=..128,sort=nearest,limit=1] run tellraw @s {\"text\":\"A invocação falhou e não foi registrada. Corrija o espaço ao redor e clique no pedestal para tentar novamente.\",\"color\":\"red\"}",
    "return 0",
])
for code, (name, text) in enumerate({
    "busy": "O altar está em recarga. A relíquia não foi consumida.",
    "cooldown": "Você precisa aguardar sua recarga. A relíquia não foi consumida.",
    "wrong_item": "Segure a Relíquia das Brasas na mão principal; pó de blaze comum não serve.",
    "sky_wrong_item": "Segure o Jade Orb na mão principal para despertar Rayquaza no Sky Pillar.",
    "occupied": "Já existe um Pokémon perto do altar. Afaste-o antes de tentar; nenhum item foi consumido.",
    "blocked": "O espaço acima do altar está obstruído. Nenhum item foi consumido.",
    "failed": "A invocação foi recusada pelo jogo. Sua relíquia foi preservada.",
    "active": "Há um encontro ativo ou uma recarga neste santuário. Consulte /aventura encontro. Seu item foi preservado.",
}.items(), start=1):
    payload = json.dumps({"text": text, "color": "yellow"}, ensure_ascii=False)
    function("ritual/" + name, [
        f"scoreboard players set @s av.result {-code}",
        "execute unless entity @s[tag=aventura.proximity] run " + message(text, "yellow"),
        "execute if entity @s[tag=aventura.proximity] unless score @s av.lastcode = @s av.result run scoreboard players set @s av.notice 0",
        f"execute if entity @s[tag=aventura.proximity] unless score @s av.notice matches 1.. run title @s actionbar {payload}",
        "execute if entity @s[tag=aventura.proximity] unless score @s av.notice matches 1.. run scoreboard players set @s av.notice 600",
        "execute if entity @s[tag=aventura.proximity] run scoreboard players operation @s av.lastcode = @s av.result",
        "return 0"])


def main() -> None:
    for required in (
            "data/aventura/structure/sky_pillar.nbt",
            "data/aventura/structure/ice_cave.nbt",
            "data/aventura/structure/mesa_peak.nbt",
            "data/aventura/structure/power_plant_lower.nbt",
            "data/aventura/structure/power_plant_upper.nbt",
            "data/aventura/structure/team_rocket_hq.nbt",
            "LICENSES/LegendaryStructures-MIT.txt",
            "LICENSES/Legends-Untold-CC0-1.0.txt",
            "LICENSES/Radical-Gyms-MIT.txt",
            "data/aventura/structure/rgs/pewter_gym.nbt",
            "data/aventura/structure/rgs/kanto_league.nbt",
            "data/legends_untold/structure/mew_ruins.nbt",
            "data/legends_untold/structure/psychic_den.nbt",
            "data/legends_untold/structure/sky_pillar.nbt",
            "data/legends_untold/structure/water_den.nbt",
            "data/legends_untold/structure/xerneas_tree.nbt",
            "data/cobblemon/fossils/mew.json",
            "data/cobblemon/fossils/mewtwo.json"):
        if not (ROOT / "content" / required).is_file():
            raise FileNotFoundError(f"Required imported content missing: {required}")
    # Curated binary templates and third-party notices are embedded unchanged.
    for source in sorted((ROOT / "content").rglob("*")):
        if source.is_file():
            relative = source.relative_to(ROOT / "content").as_posix()
            # Keep one natural Sky Pillar: LegendaryStructures' desert tower.
            # Preserve Legends Untold loot/advancements, but omit its duplicate
            # mountain structure, template, and worldgen registrations.
            if relative in {
                "data/legends_untold/structure/sky_pillar.nbt",
                "data/legends_untold/worldgen/processor_list/sky_pillar.json",
                "data/legends_untold/worldgen/structure/sky_pillar.json",
                "data/legends_untold/worldgen/structure_set/sky_pillar.json",
                "data/legends_untold/worldgen/template_pool/sky_pillar.json",
                "data/legends_untold/tags/worldgen/structure/sky_pillar.json",
            }:
                continue
            FILES[relative] = source.read_bytes()
    if options.furniture_profile == 'macaw':
        from build_macaw_variant import template_overrides
        overrides, _, _, _ = template_overrides()
        FILES.update(overrides)
    checked_item_models = validate_item_model_assets()
    # Remove stale generated files only within this known build/datapack tree.
    PACK.mkdir(parents=True, exist_ok=True)
    expected = set(FILES)
    for old in PACK.rglob("*"):
        if old.is_file() and old.relative_to(PACK).as_posix() not in expected:
            old.unlink()
    for name, content in FILES.items():
        dest = PACK / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(content if isinstance(content, bytes) else content.encode("utf-8"))
    DIST.mkdir(parents=True, exist_ok=True)
    archive = DIST / "aventura-piloto-0.7.0-dev-mc26.3.zip"
    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED) as z:
        for name, content in sorted(FILES.items()):
            info = zipfile.ZipInfo(name, date_time=(2026, 10, 18, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, content if isinstance(content, bytes) else content.encode("utf-8"))
    print(f"Validated {checked_item_models} referenced custom item models and their textures")
    print(f"Built {archive} ({len(FILES)} files)")
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    archive.with_suffix(".zip.sha256").write_text(f"{digest}  {archive.name}\n", encoding="utf-8")
    print("SHA256", digest)


if __name__ == "__main__":
    main()
