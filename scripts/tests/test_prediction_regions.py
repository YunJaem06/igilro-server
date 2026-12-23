import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest
import hashlib

sys.path.insert(0, str(Path(__file__).parents[1]))
spec = importlib.util.spec_from_file_location('prediction_regions', Path(__file__).parents[1]/'prepare-prediction-regions.py')
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


class RegionCatalogTest(unittest.TestCase):
    def scene(self, folder, identifier='alpha', bounds=(127.03, 37.54, 127.066, 37.55)):
        folder.mkdir(parents=True, exist_ok=True)
        (folder/'roads.osm').write_bytes(b'<osm/>')
        doc = {'schemaVersion': 3, 'scope': 'CONNECTED_REGION', 'kind': 'PUBLIC_3D_MODEL_PREDICTION_ONLY', 'graph': {'areaId': identifier,
               'areaName': identifier, 'bounds': bounds, 'roadsFile': 'roads.osm',
               'roadsSha256': hashlib.sha256(b'<osm/>').hexdigest()}}
        path = folder/'scene.json'
        path.write_text(json.dumps(doc), encoding='utf-8')
        return path

    def test_catalog_retains_region_bounds_source_identity_and_relative_paths(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            scene = self.scene(root/'region')
            result = module.build_catalog([scene], 'alpha', root)
            self.assertEqual('region/scene.json', result['regions'][0]['sceneFile'])
            self.assertEqual(hashlib.sha256(scene.read_bytes()).hexdigest(), result['regions'][0]['sha256'])
            self.assertEqual(.036, round(result['regions'][0]['bounds'][2]-127.03, 3))

    def test_invalid_default_duplicate_region_external_file_and_changed_roads_fail(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp); scene = self.scene(root/'region')
            for scenes, default, directory in [([scene], 'missing', root), ([scene, scene], 'alpha', root), ([scene], 'alpha', root/'other')]:
                with self.assertRaises(ValueError): module.build_catalog(scenes, default, directory)
            (scene.parent/'roads.osm').write_text('changed')
            with self.assertRaises(ValueError): module.build_catalog([scene], 'alpha', root)

    def test_regional_bounds_are_explicit_and_pilot_limits_stay_strict(self):
        from vworld_spatial import korean_bounds, tile_indices
        bounds = (127.0305, 37.5385, 127.0665, 37.5565)
        with self.assertRaises(ValueError): korean_bounds(bounds)
        self.assertEqual(bounds, korean_bounds(bounds, max_span=.05))
        self.assertGreater(len(tile_indices(bounds, limit=2048, max_span=.05)), 512)
        with self.assertRaises(ValueError): korean_bounds((127, 37, 128, 38), max_span=1)


if __name__ == '__main__':
    unittest.main()
