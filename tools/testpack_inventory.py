"""Check exact Fabric mod identities at the packaging boundary."""
from __future__ import annotations

import hashlib
import io
import json
import re
from pathlib import Path
from zipfile import ZipFile


def identify_mod(name: str, data: bytes) -> dict:
    with ZipFile(io.BytesIO(data)) as jar:
        metadata = json.loads(jar.read('fabric.mod.json'))
    if not isinstance(metadata.get('id'), str) or not isinstance(metadata.get('version'), str):
        raise ValueError(f'Missing Fabric id/version: {name}')
    return {'id': metadata['id'], 'version': metadata['version'],
            'filename': Path(name).name, 'sha256': hashlib.sha256(data).hexdigest()}


def by_id(records: list[dict]) -> dict[str, dict]:
    indexed = {}
    for record in records:
        mod_id = record['id']
        if mod_id in indexed:
            raise ValueError(f'Duplicate Fabric mod id: {mod_id}')
        indexed[mod_id] = record
    return indexed


def expected_inventory(lock: dict, profile: str) -> list[dict]:
    if lock.get('schema') != 1:
        raise ValueError('Unsupported testpack lock schema')
    expected = lock['common'] + lock['profiles'][profile]
    by_id(expected)
    return expected


def validate_inventory(actual: list[dict], expected: list[dict]) -> None:
    observed, required = by_id(actual), by_id(expected)
    missing, extra = required.keys() - observed.keys(), observed.keys() - required.keys()
    if missing or extra:
        raise ValueError(f'Mod inventory mismatch: missing={sorted(missing)}, extra={sorted(extra)}')
    for mod_id, record in required.items():
        for field in ('version', 'filename', 'sha256'):
            if observed[mod_id][field] != record[field]:
                raise ValueError(f'{mod_id}: locked {field} mismatch; expected {record[field]}, '
                                 f'got {observed[mod_id][field]}')


def validate_platform(manifest: dict, lock: dict) -> None:
    if manifest.get('manifestType') != 'minecraftModpack' or manifest.get('manifestVersion') != 1:
        raise ValueError('Unsupported CurseForge manifest schema')
    platform = manifest.get('minecraft', {})
    if platform.get('version') != lock['minecraft']:
        raise ValueError('Minecraft version differs from lock')
    loaders = platform.get('modLoaders', [])
    if loaders != [{'id': lock['loader'], 'primary': True}]:
        raise ValueError('Fabric loader differs from lock')
    if manifest.get('files'):
        raise ValueError('Unpinned CurseForge downloads are not supported by this local profile')


def raid_overworld_rate(text: str) -> int:
    section = re.search(r'"dimension_spawn_rate"\s*:\s*\{([^{}]*)\}', text, re.S)
    if section is None:
        raise ValueError('Raid Den dimension_spawn_rate is missing or malformed')
    matches = re.findall(r'"minecraft:overworld"\s*:\s*(\d+)', section.group(1))
    if len(matches) != 1:
        raise ValueError('Raid Den Overworld rate is missing or duplicated')
    return int(matches[0])


def set_raid_overworld_rate(text: str, rate: int) -> str:
    if rate < 1:
        raise ValueError('Raid Den rate must be positive')
    raid_overworld_rate(text)
    pattern = r'("dimension_spawn_rate"\s*:\s*\{)([^{}]*)(\})'
    def replace_section(match):
        body, count = re.subn(r'("minecraft:overworld"\s*:\s*)\d+',
                              lambda entry: f'{entry.group(1)}{rate}', match.group(2))
        if count != 1:
            raise ValueError('Raid Den Overworld rate is missing or duplicated')
        return match.group(1) + body + match.group(3)
    result, count = re.subn(pattern, replace_section, text, count=1, flags=re.S)
    if count != 1:
        raise ValueError('Raid Den dimension_spawn_rate is missing or malformed')
    return result


def validate_structure_rates(addon_jar: bytes, expected: dict) -> None:
    with ZipFile(io.BytesIO(addon_jar)) as jar:
        for structure_id, rates in expected.items():
            namespace, path = structure_id.split(':', 1)
            member = f'data/{namespace}/worldgen/structure_set/{path}.json'
            try:
                placement = json.loads(jar.read(member))['placement']
            except (KeyError, ValueError) as error:
                raise ValueError(f'Missing or invalid structure set {structure_id}') from error
            actual = {key: placement.get(key) for key in ('spacing', 'separation')}
            if actual != rates:
                raise ValueError(f'{structure_id}: worldgen rate differs from lock: {actual}, expected {rates}')


def validate_pack(path: Path, lock: dict, profile: str) -> list[dict]:
    with ZipFile(path) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError('Duplicate ZIP entry')
        validate_platform(json.loads(archive.read('manifest.json')), lock)
        records = [identify_mod(name, archive.read(name)) for name in names
                   if name.startswith('overrides/mods/') and name.lower().endswith('.jar')]
        validate_inventory(records, expected_inventory(lock, profile))
        if 'worldgen' in lock:
            actual = raid_overworld_rate(archive.read('overrides/config/cobblemonraiddens/common.json5').decode('utf-8-sig'))
            if actual != lock['worldgen']['raid_dens_overworld']:
                raise ValueError(f'Raid Den rate differs from lock: {actual}')
            if 'structures' in lock['worldgen']:
                addon_filename = next(r['filename'] for r in records if r['id'] == 'aventura_pilot')
                addon = next((name for name in names if name.startswith('overrides/mods/')
                              and Path(name).name == addon_filename), None)
                if addon is None:
                    raise ValueError('Aventura JAR is missing from the test profile')
                validate_structure_rates(archive.read(addon), lock['worldgen']['structures'])
        if archive.testzip() is not None:
            raise ValueError('Corrupt ZIP entry')
    return sorted(records, key=lambda record: record['id'])
