"""Create a private CurseForge-importable test profile from the integrated pack."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile
from testpack_inventory import (by_id, expected_inventory, identify_mod,
                                validate_inventory, validate_pack, validate_platform, raid_overworld_rate, set_raid_overworld_rate)
from worldgen_policy import POLICY_PATH

ROOT = Path(__file__).resolve().parents[1]
RAID_CONFIG = ROOT.parent / 'cobblemon-raid-dens-26.3-port' / 'packaging' / 'overrides' / 'config' / 'cobblemonraiddens' / 'common.json5'
parser = argparse.ArgumentParser()
parser.add_argument('--base-pack', type=Path,
                    help='Existing CurseForge profile ZIP with the integration dependencies')
parser.add_argument('--lock', type=Path, default=ROOT / 'packaging' / 'integrated-testpack.lock.json')
parser.add_argument('--verify-only', action='store_true', help='Check an existing output without rebuilding it')
parser.add_argument('--build-root', type=Path, default=ROOT / 'build' / 'rgs-final')
parser.add_argument('--profile', choices=['vanilla', 'macaw'], default='macaw')
parser.add_argument('--aventura-jar', type=Path,
                    help='Optional Aventura JAR to package; otherwise read it from --build-root')
parser.add_argument('--macaw-jar', type=Path,
                    default=ROOT / 'build' / 'dependencies' / 'mcw-furniture-3.4.2-mc26.3fabric.jar')
parser.add_argument('--raid-dens-jar', type=Path,
                    default=ROOT.parent / 'cobblemon-raid-dens-26.3-port' / 'fabric' / 'build' / 'libs' /
                    'cobblemonraiddens-fabric-0.13.3+1.8.2+26.3-private-renderfix4-spawnrate2.jar',
                    help='Pinned Raid Dens build; replaces the base pack copy')
parser.add_argument('--mega-showdown-jar', type=Path,
                    default=ROOT.parent / 'cobblemon-mega-showdown-26.3-port' / 'fabric' / 'build' / 'libs' /
                    'mega_showdown-fabric-1.3.1+1.8.2+26.3-private-itemfix1.jar',
                    help='Pinned Mega Showdown build with current client item definitions')
parser.add_argument('--cobblemon-jar', type=Path,
                    help='Optional replacement Cobblemon JAR, identified and checked against the lock')
parser.add_argument('--rctmod-jar', type=Path,
                    help='Optional replacement RCT trainer JAR, identified and checked against the lock')
parser.add_argument('--asymmetric-jar', type=Path,
                    help='Optional Asymmetric Battles API JAR, required by Raid Dens 0.14.3')
parser.add_argument('--raid-config', type=Path, default=RAID_CONFIG,
                    help='Raid Dens common.json5 to include in the profile')
parser.add_argument('--jei-jar', type=Path,
                    default=ROOT.parent / 'cobblemon-26.3-port' / 'fabric' / 'build' /
                    'multiplayerDistribution' / 'runtime-mods' / 'jei-26.3-fabric-31.9.0.58.jar')
parser.add_argument('--modmenu-jar', type=Path,
                    default=ROOT.parent / 'cobblemon-26.3-port' / 'fabric' / 'build' /
                    'multiplayerDistribution' / 'runtime-mods' / 'modmenu-21.0.0.jar')
parser.add_argument('--output', type=Path, help='Optional output path; otherwise selected by profile')
args = parser.parse_args()

lock = json.loads(args.lock.read_text(encoding='utf-8'))
worldgen_policy = json.loads(POLICY_PATH.read_text(encoding='utf-8'))
expected = expected_inventory(lock, args.profile)
base_pack = args.base_pack.resolve() if args.base_pack else None
build_root = args.build_root.resolve()
macaw_jar = args.macaw_jar.resolve()
raid_dens_jar = args.raid_dens_jar.resolve()
mega_showdown_jar = args.mega_showdown_jar.resolve()
cobblemon_jar = args.cobblemon_jar.resolve() if args.cobblemon_jar else None
rctmod_jar = args.rctmod_jar.resolve() if args.rctmod_jar else None
asymmetric_jar = args.asymmetric_jar.resolve() if args.asymmetric_jar else None
raid_config = args.raid_config.resolve()
jei_jar = args.jei_jar.resolve()
modmenu_jar = args.modmenu_jar.resolve()
addon_jar = (args.aventura_jar.resolve() if args.aventura_jar else build_root / 'libs' / (
    'aventura-pilot-0.7.0-dev-macaw.jar' if args.profile == 'macaw'
    else 'aventura-pilot-0.7.0-dev.jar'
))
output = (args.output.resolve() if args.output else ROOT / 'build' / 'rgs-final' / 'dist' /
          f'aventura-0.7.0-dev-{args.profile}-{lock["revision"]}-curseforge.zip')

if args.verify_only:
    records = validate_pack(output, lock, args.profile)
    checksum = output.with_suffix(output.suffix + '.sha256')
    digest = hashlib.sha256(output.read_bytes()).hexdigest()
    if not checksum.is_file() or checksum.read_text(encoding='ascii').split()[0] != digest:
        raise ValueError('Package checksum differs from its release sidecar or is missing')
    print(f'Verified {output}: {len(records)} exact mod identities; SHA-256 {digest}')
    raise SystemExit(0)
if lock.get('worldgen', {}).get('structures') != worldgen_policy['structures']:
    raise ValueError('Worldgen policy and locked structure rates differ')
if base_pack is None:
    parser.error('--base-pack is required when building')

required_files = [base_pack, addon_jar, raid_dens_jar, mega_showdown_jar, jei_jar, modmenu_jar, raid_config]
if args.profile == 'macaw':
    required_files.append(macaw_jar)
if cobblemon_jar:
    required_files.append(cobblemon_jar)
if rctmod_jar:
    required_files.append(rctmod_jar)
if asymmetric_jar:
    required_files.append(asymmetric_jar)
for required in required_files:
    if not required.is_file():
        raise FileNotFoundError(required)
if output == base_pack:
    raise ValueError('Output must not overwrite the base profile')
if hashlib.sha256(base_pack.read_bytes()).hexdigest() != lock['base_pack_sha256']:
    raise ValueError('Base pack differs from the locked input; review its changes before updating the lock')

with ZipFile(base_pack) as base:
    names = set(base.namelist())
    if 'manifest.json' not in names or 'overrides' not in base.read('manifest.json').decode('utf-8-sig'):
        raise ValueError('Base ZIP is not a CurseForge modpack with an overrides directory')
    manifest = json.loads(base.read('manifest.json'))
    validate_platform(manifest, lock)

    sources = {'aventura_pilot': addon_jar, 'cobblemonraiddens': raid_dens_jar, 'mega_showdown': mega_showdown_jar}
    sources['jei'] = jei_jar
    sources['modmenu'] = modmenu_jar
    if cobblemon_jar:
        sources['cobblemon'] = cobblemon_jar
    if rctmod_jar:
        sources['rctmod'] = rctmod_jar
    if asymmetric_jar:
        sources['asymmetricbattles'] = asymmetric_jar
    if args.profile == 'macaw':
        sources['mcwfurnitures'] = macaw_jar
    overrides = {}
    for mod_id, path in sources.items():
        data = path.read_bytes()
        if identify_mod(path.name, data)['id'] != mod_id:
            raise ValueError(f'Wrong mod supplied for {mod_id}: {path}')
        overrides[mod_id] = ('overrides/mods/' + path.name, data)
    base_mods = [(name, base.read(name)) for name in base.namelist()
                 if name.startswith('overrides/mods/') and name.lower().endswith('.jar')]
    # Identify by Fabric id so a renamed stale JAR cannot survive replacement.
    base_records = [identify_mod(name, data) for name, data in base_mods]
    by_id(base_records)
    selected = {name: data for (name, data), record in zip(base_mods, base_records)
                if record['id'] not in {*overrides, 'mcwfurnitures'}}
    selected.update(dict(overrides.values()))
    validate_inventory([identify_mod(name, data) for name, data in selected.items()], expected)
    if output.exists():
        raise FileExistsError(f'Release already exists: {output}. Use --verify-only, or choose a new revision/output.')

    manifest['name'] = f'Cobblemon 26.3 Integrated Test Pack - Aventura 0.7.0-dev {args.profile.title()} {lock["revision"]}'
    manifest['version'] = f'{lock["date"]}-rgs-{args.profile}-{lock["revision"]}'
    manifest['files'] = []

    raid_rate = int(worldgen_policy['raid_dens']['minecraft:overworld'])
    if raid_rate != lock.get('worldgen', {}).get('raid_dens_overworld'):
        raise ValueError('Worldgen policy and locked Raid Den rate differ')
    raid_config_text = raid_config.read_text(encoding='utf-8')
    raid_config_text = set_raid_overworld_rate(raid_config_text, raid_rate)
    if raid_overworld_rate(raid_config_text) != raid_rate:
        raise ValueError('The generated Raid Den configuration did not receive the locked rate')

    output.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(output, 'x', compression=ZIP_DEFLATED, compresslevel=8) as target:
        target.writestr('manifest.json', json.dumps(manifest, ensure_ascii=False, indent=2) + '\n')
        for name in base.namelist():
            if (name == 'manifest.json' or name == 'overrides/README.txt'
                    or name == 'overrides/config/cobblemonraiddens/common.json5'):
                continue
            if name.startswith('overrides/mods/') and name.lower().endswith('.jar'):
                continue
            target.writestr(name, base.read(name))
        for name, data in sorted(selected.items()):
            target.writestr(name, data)
        target.writestr('overrides/config/cobblemonraiddens/common.json5', raid_config_text)
        locked_mods = by_id(expected)
        cobblemon_version = locked_mods['cobblemon']['version']
        raid_version = locked_mods['cobblemonraiddens']['version']
        mega_version = locked_mods['mega_showdown']['version']
        asymmetric_version = locked_mods.get('asymmetricbattles', {}).get('version')
        readme_lines = [
            'Private development profile for Minecraft 26.3 / Fabric Loader 0.19.5.',
            'Import this ZIP with CurseForge. Java 25 is required.',
            f'Includes the Aventura 0.7.0-dev {args.profile.title()} test JAR.',
            f'Revision {lock["revision"]}: Cobblemon {cobblemon_version}; Raid Dens {raid_version}.',
        ]
        if asymmetric_version:
            readme_lines.append(f'Includes required Asymmetric Battles API {asymmetric_version}.')
        readme_lines.append(f'Includes Mega Showdown {mega_version} from the base profile.')
        if cobblemon_version.startswith('1.8.4') and mega_version.startswith('1.3.1+1.8.2'):
            readme_lines.append(
                'Mega Showdown declares a Cobblemon 1.8.2 minimum; Mega battle compatibility with Cobblemon 1.8.4 has not been tested.')
        readme_lines.extend([
            'Includes JEI for recipe lookup and Mod Menu for mod settings.',
            f'Raid Den world-generation rate: 1 in {raid_rate} eligible Overworld chunks.',
            'Legendary encounters: /aventura encontro and /aventura abandonar (after leaving battle).',
            'Default cooldown: 24 accumulated online hours per player and sanctuary; configurable on the server.',
            'AFK policy: countAfkTime=true includes AFK (default); false pauses after afkTimeoutSeconds (default 300).',
            'Configure config/aventura-encounters.json and restart the server.',
            'Includes Macaw Furniture 3.4.2; the Macaw JAR replaces the vanilla variant.'
            if args.profile == 'macaw' else 'Uses vanilla furniture; Macaw is not required.',
            'This test profile contains no world saves and is not a public release.',
        ])
        readme = '\n'.join(readme_lines) + '\n'
        target.writestr('overrides/README.txt', readme)

records = validate_pack(output, lock, args.profile)
digest = hashlib.sha256(output.read_bytes()).hexdigest()
output.with_suffix(output.suffix + '.sha256').write_text(f'{digest}  {output.name}\n', encoding='ascii')
output.with_suffix(output.suffix + '.inventory.json').write_text(json.dumps(
    {'profile': args.profile, 'revision': lock['revision'], 'sha256': digest,
     'runtime_validation': lock['baseline'], 'mods': records}, indent=2) + '\n', encoding='utf-8')
print(f"CurseForge pack: {output}")
print(f"Manifest: {manifest['name']} / Minecraft {manifest['minecraft']['version']}")
print(f"Mod JARs in overrides: {len(records)}")
print(f"SHA-256: {digest}")
