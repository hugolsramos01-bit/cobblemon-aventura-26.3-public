"""Approved, coordinate-specific RGS migration contract and runtime definitions."""
from functools import lru_cache
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PLAN = ROOT / 'docs/research/rgs-command-replacement-plan-2026-10-24.json'


@lru_cache
def load_plan():
    plan = json.loads(PLAN.read_text(encoding='utf-8'))
    cases = plan['cases']
    keys = {(v['template'], tuple(v['local_pos'])) for v in cases}
    if len(cases) != 288 or len(keys) != 288 or len(plan['circuits']) != 31:
        raise ValueError('RGS plan must cover exactly 288 distinct command positions and 31 circuits')
    supports = {(v['template'], tuple(v['support_pos'])) for v in plan['control_supports']}
    wiring = {(v['template'], tuple(v['pos'])) for v in plan['auxiliary_wiring']}
    if len(plan['control_supports']) != 47 or supports & (keys | wiring):
        raise ValueError('RGS plan would overwrite a control support')
    return plan


def runtime_arenas():
    plan = load_plan()
    circuits = {v['id']: v for v in plan['circuits']}
    output = []
    for initial in plan['circuits']:
        if not initial['id'].endswith('.initial'):
            continue
        key = initial['id'].removesuffix('.initial')
        rematch = circuits[key + '.rematch']
        league = key.startswith('league.')
        origin = [36, initial['trigger_block_local'][1] - 3, 41] if league else [12, 1, 13]

        def circuit(value):
            return {
                'trigger': value['trigger_block_local'],
                'block': 'minecraft:' + value['trigger_kind'],
                'trainer': value['trainer_id'],
                'spawn': value['spawn_block_local'],
                'gem': 'cobblemon:' + value['gem'] if 'gem' in value else None,
                'hideParticles': not (league and key in ('league.agatha', 'league.lance')
                                      and value['id'].endswith('.initial')),
            }

        elevator = None
        if league:
            index = ['lorelei', 'bruno', 'agatha', 'lance', 'champion'].index(key.split('.')[1])
            lift = circuits[f'league.elevator.{index}']
            elevator = {'trigger': lift['trigger_block_local'],
                        'block': 'minecraft:' + lift['trigger_kind'],
                        'destination': lift['target_position_local']}
        output.append({'key': key, 'template': initial['template'], 'origin': origin,
                       'initial': circuit(initial), 'rematch': circuit(rematch), 'elevator': elevator})
    if len(output) != 13:
        raise ValueError('RGS plan must define 13 arena instances')
    return {'schema': 1, 'sourceSha256': plan['source']['sha256'], 'arenas': output}
