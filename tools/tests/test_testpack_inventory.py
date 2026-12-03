import io
import json
import unittest
from zipfile import ZipFile

from tools.testpack_inventory import (expected_inventory, identify_mod,
                                      validate_inventory, validate_platform, raid_overworld_rate, set_raid_overworld_rate,
                                      validate_structure_rates)


def mod_bytes(mod_id='example', version='2.0', payload=b'fixed renderer'):
    buffer = io.BytesIO()
    with ZipFile(buffer, 'w') as jar:
        jar.writestr('fabric.mod.json', json.dumps({'id': mod_id, 'version': version}))
        jar.writestr('renderer.class', payload)
    return buffer.getvalue()


class InventoryRegressionTests(unittest.TestCase):
    def test_raid_rate_only_changes_spawn_rate_section(self):
        source = '{"other": {"minecraft:overworld": 42}, "dimension_spawn_rate": {"minecraft:overworld": 8192}}'
        result = set_raid_overworld_rate(source, 16384)
        self.assertEqual(raid_overworld_rate(result), 16384)
        self.assertEqual(json.loads(result)['other']['minecraft:overworld'], 42)

    def test_raid_rate_rejects_duplicate_overworld_entries(self):
        with self.assertRaises(ValueError):
            raid_overworld_rate('{"dimension_spawn_rate":{"minecraft:overworld":1,"minecraft:overworld":2}}')

    def test_structure_rates_are_checked_inside_the_jar(self):
        jar = io.BytesIO()
        with ZipFile(jar, 'w') as archive:
            archive.writestr('data/aventura/worldgen/structure_set/regis/regice_cave.json',
                             json.dumps({'placement': {'spacing': 256, 'separation': 80}}))
        rates = {'aventura:regis/regice_cave': {'spacing': 256, 'separation': 80}}
        validate_structure_rates(jar.getvalue(), rates)
        rates['aventura:regis/regice_cave']['spacing'] = 128
        with self.assertRaisesRegex(ValueError, 'worldgen rate differs'):
            validate_structure_rates(jar.getvalue(), rates)
    def setUp(self):
        self.jar = mod_bytes()
        self.accepted = identify_mod('example.jar', self.jar)

    def test_identical_artifact_is_accepted(self):
        validate_inventory([identify_mod('example.jar', self.jar)], [self.accepted])

    def test_old_binary_with_same_filename_and_version_is_rejected(self):
        old = identify_mod('example.jar', mod_bytes(payload=b'old broken renderer'))
        with self.assertRaisesRegex(ValueError, 'sha256 mismatch'):
            validate_inventory([old], [self.accepted])

    def test_downgraded_version_is_rejected(self):
        old = identify_mod('example.jar', mod_bytes(version='1.0'))
        with self.assertRaisesRegex(ValueError, 'version mismatch'):
            validate_inventory([old], [self.accepted])

    def test_duplicate_mod_cannot_hide_under_another_filename(self):
        renamed = identify_mod('unrelated-name.jar', self.jar)
        with self.assertRaisesRegex(ValueError, 'Duplicate Fabric mod id'):
            validate_inventory([self.accepted, renamed], [self.accepted])

    def test_missing_mod_is_rejected(self):
        with self.assertRaisesRegex(ValueError, 'missing=.*example'):
            validate_inventory([], [self.accepted])

    def test_unrecorded_mod_is_rejected(self):
        extra = identify_mod('unexpected.jar', mod_bytes(mod_id='unexpected'))
        with self.assertRaisesRegex(ValueError, 'extra=.*unexpected'):
            validate_inventory([self.accepted, extra], [self.accepted])

    def test_conflicting_lock_records_are_rejected(self):
        lock = {'schema': 1, 'common': [self.accepted], 'profiles': {'vanilla': [self.accepted]}}
        with self.assertRaisesRegex(ValueError, 'Duplicate Fabric mod id'):
            expected_inventory(lock, 'vanilla')

    def test_fabric_loader_change_is_rejected(self):
        lock = {'minecraft': '26.3', 'loader': 'fabric-0.19.5'}
        manifest = {'manifestType': 'minecraftModpack', 'manifestVersion': 1, 'files': [],
                    'minecraft': {'version': '26.3', 'modLoaders': [{'id': 'fabric-0.18.0', 'primary': True}]}}
        with self.assertRaisesRegex(ValueError, 'Fabric loader'):
            validate_platform(manifest, lock)


if __name__ == '__main__':
    unittest.main()
