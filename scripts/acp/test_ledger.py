import copy
import json
import unittest

import ledger


class InventoryTest(unittest.TestCase):
    def test_reviewed_inputs(self):
        rows, lock = ledger.load(ledger.ROOT / 'spec')
        self.assertEqual(lock, json.loads((ledger.ROOT / 'lock.json').read_bytes()))
        for v, methods in [('v1', 29), ('v2', 22)]:
            self.assertEqual(sum(key.startswith(v+'/method/') for key in rows), methods)
            self.assertIn(v+'/gate/agent.auth.status', rows)
            self.assertIn(v+'/gate/client.elicitation.form', rows)
            self.assertTrue(any(key.startswith(v+'/prose/') for key in rows))
        self.assertIn('v1/gate/client.fs.readTextFile', rows)
        self.assertNotIn('v2/gate/client.fs.readTextFile', rows)
        self.assertIn('v2/gate/agent.session.systemPrompt.mode.override', rows)
        self.assertIn('experimental/v2/method/agentMethods/session/rewind', rows)
        for key, row in rows.items():
            self.assertTrue(row['owner'] and row['fixture'], key)
            self.assertEqual(row['status'], 'disabled' if key.startswith('experimental/') else 'pending')

    def test_drift(self):
        for version in (1, 2):
            for full in (False, True):
                with self.subTest(version=version, full=full):
                    v = f'v{version}'
                    source = ledger.ROOT / 'spec' / v
                    schema = json.loads((source/'schema.json').read_bytes()) if full else {'$defs': {}}
                    meta = json.loads((source/'meta.json').read_bytes()) if full else {'version':version,'clientMethods':{}}
                    schema['$defs']['Probe'] = {'properties':{'nested':{'default': True,'enum':['one']}}}
                    before = ledger.inventory(v, schema, meta)
                    changed = copy.deepcopy(schema)
                    p = changed['$defs']['Probe']['properties']['nested']
                    p.update(default=False,properties={'new':{'type':'number'}},enum=['one','two'])
                    meta['clientMethods']['test'] = '_example/test'
                    diff = list(ledger.delta(before, ledger.inventory(v, changed, meta)))
                    self.assertEqual(len(diff), 4)
                    for suffix in ('/default','/properties/new/type','/enum/1','/_example/test'):
                        self.assertTrue(any(key.endswith(suffix) for key, _, _ in diff), suffix)
                    self.assertEqual(before[v+'/definition/Probe/properties/nested/default']['rule'], True)

    def test_broken_reference(self):
        with self.assertRaises(ValueError):
            ledger.inventory("v1", {"$defs":{"A":{"$ref":"#/$defs/B"}}}, {"version":1})
        with self.assertRaises(ValueError):
            ledger.inventory("v1", {"$defs":{}}, {"version":2})

    def test_json_type_change_and_duplicate_field(self):
        self.assertEqual(len(list(ledger.delta({"x": True}, {"x": 1}))), 1)
        with self.assertRaises(ValueError):
            json.loads('{"k": 1, "k": 2}', object_pairs_hook=ledger.unique_object)


if __name__ == '__main__':
    unittest.main()
