import json
import shutil
import tempfile
import unittest
from pathlib import Path

import compatibility as policy
import ledger


class CompatibilityTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name) / "candidate"
        shutil.copytree(ledger.ROOT / "spec", self.root)

    def edit(self, name, edit):
        path = self.root / name
        data = policy.read(path)
        edit(data)
        path.write_text(ledger.canonical(data))

    def test_independent_fixture_selection(self):
        rows = list(policy.matrix(self.root))
        ids = {r["id"] for r in rows}
        self.assertEqual(len(rows), len(ids))
        self.assertTrue(all(not r["play"] and not r["production"] for r in rows))
        selected = ["v1/method/clientMethods/mcp/message", "v2/variant/SessionUpdate/session_rewound"]
        probe = list(policy.matrix(self.root, selected))
        self.assertEqual({r["id"] for r in probe if r["play"]}, set(selected))
        self.assertFalse(any(r["production"] for r in probe))
        fixtures = {r["id"]: r["input"] for r in probe if r["input"]}
        self.assertEqual("mcp/message", fixtures[selected[0]]["frame"]["method"])
        self.assertEqual("session_rewound", fixtures[selected[1]]["value"])
        self.assertTrue(all(policy.sample(k) for k in ids))
        with self.assertRaises(ValueError):
            list(policy.matrix(self.root, ["v3/gate/agent.run"]))

    def test_future_major_and_rollback(self):
        original = (self.root / "v2/meta.json").read_bytes()
        self.edit("v2/meta.json", lambda table: table.update(version=3))
        self.assertEqual(["unsupported major"], [r["category"] for r in policy.compare(self.root)])
        (self.root / "v2/meta.json").write_bytes(original)
        self.assertFalse(list(policy.compare(self.root)))

    def test_retired_draft_added_capability_and_option_kind(self):
        self.edit("v2/meta.unstable.json", lambda m: m["agentMethods"].pop("session_rewind"))
        self.edit("v1/schema.json", lambda s: s["$defs"]["AgentCapabilities"]["properties"].update(future={"type": "boolean"}))
        self.edit("v2/schema.unstable.json", lambda s: s["$defs"]["SessionConfigOption"]["anyOf"].append(
            {"properties": {"type": {"const": "future"}}}))
        changes = list(policy.compare(self.root))
        self.assertIn({"category": "schema", "id": "experimental/v2/method/agentMethods/session/rewind",
                       "change": "retired"}, changes)
        self.assertIn({"category": "schema", "id": "v1/gate/agent.future", "change": "added"}, changes)
        with self.assertRaisesRegex(ValueError, "SessionConfigOption/future"):
            list(policy.matrix(self.root))

    def test_prose_only(self):
        self.edit("v2/schema.json", lambda s: s["$defs"]["SessionUpdate"].update(description="new wording"))
        (self.root / "obligations.json").write_text(json.dumps(ledger.RULES[:-1]))
        rows = list(policy.compare(self.root))
        self.assertTrue(any(r["category"] == "prose" for r in rows))
        self.assertTrue(any(r["category"] == "obligation" and "W16" in r["id"] for r in rows))


if __name__ == "__main__":
    unittest.main()
