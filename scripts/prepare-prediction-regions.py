#!/usr/bin/env python3
"""Publish a checksummed local region catalog without copying raw data into Git."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import tempfile

from vworld_spatial import korean_bounds


def build_catalog(scenes, default_region, directory):
    root = directory.resolve()
    entries = []
    for scene in scenes:
        scene = scene.resolve(strict=True)
        relative = scene.relative_to(root)  # Reject external paths and symlink escapes.
        if not 0 < scene.stat().st_size <= 96_000_000:
            raise ValueError('Scene file exceeds the bounded region budget')
        payload = scene.read_bytes()
        doc = json.loads(payload)
        if doc.get('schemaVersion') not in (1, 2, 3) or doc.get('kind') != 'PUBLIC_3D_MODEL_PREDICTION_ONLY':
            raise ValueError('Expected a public-model prediction scene')
        if doc['schemaVersion'] == 3 and doc.get('scope') != 'CONNECTED_REGION':
            raise ValueError('Regional scenes require explicit CONNECTED_REGION scope')
        if doc['schemaVersion'] != 3 and len(payload) > 32_000_000:
            raise ValueError('Pilot scene exceeds 32 MB')
        graph = doc['graph']
        identifier = graph['areaId']
        if not re.fullmatch(r'[a-z0-9][a-z0-9-]{0,63}', identifier):
            raise ValueError('Invalid region ID')
        roads = scene.parent / 'roads.osm'
        if graph['roadsFile'] != 'roads.osm' or hashlib.sha256(roads.read_bytes()).hexdigest() != graph['roadsSha256']:
            raise ValueError('Region road checksum mismatch')
        bounds = korean_bounds(graph['bounds'], max_span=.05 if doc['schemaVersion'] == 3 else .02)
        entries.append({'areaId': identifier, 'name': graph.get('areaName', 'Public-model pilot'),
                        'bounds': bounds, 'sceneFile': relative.as_posix(), 'sha256': hashlib.sha256(payload).hexdigest()})
    if not 1 <= len(entries) <= 32 or len({e['areaId'] for e in entries}) != len(entries) or len({e['sha256'] for e in entries}) != len(entries):
        raise ValueError('Expected 1..32 distinct region scenes')
    if default_region not in {e['areaId'] for e in entries}:
        raise ValueError('Default region is missing')
    return {'schemaVersion': 1, 'kind': 'PUBLIC_3D_MODEL_REGION_CATALOG', 'defaultRegionId': default_region,
            'regions': sorted(entries, key=lambda e: e['areaId'])}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--scene', type=Path, action='append', required=True)
    p.add_argument('--default-region', required=True)
    p.add_argument('--output', type=Path, required=True)
    args = p.parse_args()
    args.output.parent.mkdir(parents=True, exist_ok=True)
    result = build_catalog(args.scene, args.default_region, args.output.parent)
    with tempfile.TemporaryDirectory(prefix='.prediction-regions-', dir=args.output.parent) as staging:
        path = Path(staging) / 'catalog.json'
        path.write_text(json.dumps(result, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
        os.link(path, args.output)  # Existing release catalogs are never overwritten.
    print(json.dumps({'regions': len(result['regions']), 'defaultRegionId': result['defaultRegionId']}))


if __name__ == '__main__':
    main()
