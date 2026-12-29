import json
import tempfile
import unittest
from pathlib import Path

import catalog
import ledger
import qualification as q
import workload


class QualificationTest(unittest.TestCase):
    def test_every_obligation_preserves_its_status(self):
        rows = list(q.protocol(ledger.ROOT / "spec", {"TestNegotiation": {"pass"}}))
        self.assertEqual(11393, len({r["id"] for r in rows}))
        self.assertEqual(3173, sum(r["status"] == "disabled" for r in rows))
        self.assertEqual(8220, sum(r["status"] == "unverified" for r in rows))
        tests = "\n".join(p.read_text() for p in q.BRIDGE.glob("*_test.go"))
        for version, count in (("v1", 29), ("v2", 22)):
            methods = [r for r in rows if r["id"].startswith(version + "/method/")]
            self.assertEqual(count, len(methods))
            for item in methods:
                self.assertEqual(1, len(item["methods"]))
                self.assertTrue((q.BRIDGE / item["handlers"][0]).is_file())
                self.assertIn("func " + next(iter(item["relatedChecks"])) + "(", tests)
                self.assertEqual(item["status"], "unverified")
                self.assertEqual([], item["directionCheck"]["outcomes"])
        self.assertFalse(any(row["relatedChecks"] for row in rows if row["status"] == "disabled"))

    def test_preserve_population_and_do_not_guess_provider_support(self):
        agents = list(q.inventory(catalog.BUNDLE / "registry.json"))
        self.assertEqual(107, len(agents))
        self.assertEqual(107, len({(a["source"], a["id"]) for a in agents}))
        combinations = list(q.combinations(agents))
        self.assertEqual(348, len(combinations))
        self.assertTrue(all(r["result"] == "untested" for r in combinations))
        self.assertEqual(74, sum(r["digest"] == "missing" for r in combinations))

    def test_failed_or_unfinished_package_does_not_prove_a_pass(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "run.json"
            base = {"Package": "gemini-server/pkg/acp"}
            output = json.dumps(dict(base, Test="A", Action="pass")) + "\n"
            for state in ("fail", "start", "skip"):
                path.write_text(output + json.dumps(dict(base, Action=state)))
                with self.assertRaises(ValueError):
                    q.go_evidence([path])
            path.write_text(output + json.dumps(dict(base, Action="pass")))
            self.assertEqual(q.go_evidence([path])["A"], {"pass"})

    def test_bad_candidate_does_not_replace_original(self):
        seed = catalog.BUNDLE / "registry.json"
        before = seed.read_bytes()
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "candidate"
            for change in ("unknown", "duplicate", "bad-link", "preview"):
                data = json.loads(before)
                first = data["agents"][0]
                if change == "unknown":
                    first["distribution"]["run"] = {"script": "canary"}
                elif change == "duplicate":
                    data["agents"].append(first)
                elif change == "bad-link":
                    first["license_url"] = "file:///private"
                else:
                    first["preview"] = {"version": "unsupported"}
                path.write_text(json.dumps(data))
                with self.assertRaises(ValueError):
                    list(q.inventory(path))
            self.assertEqual(before, seed.read_bytes())

    def test_incomplete_or_leaked_worker_is_rejected(self):
        idle = dict(phase="idle", size=4, bridgeKiB=12, children=0)
        marks = [dict(phase=name, bridgeKiB=14, childKiB=3, children=1, wallMs=22)
                 for name in ("ready", "reattached", "allow_once", "reject_once", "cancel")]
        rows = [idle] + [dict(phase="cycle", index=i, dialect=i+1, marks=marks, children=0)
                         for i in range(2)]
        with self.assertRaises(ValueError):
            workload.summary(rows)
        rows.append(dict(phase="finished", bridgeKiB=15, elapsedMs=1000, children=0))
        self.assertEqual(22, workload.summary(rows)["v1"]["readyP95Ms"])
        for item in (rows[0], rows[1], rows[-1]):
            item["children"] = 1
            with self.assertRaises(ValueError):
                workload.summary(rows)
            item["children"] = 0
        marks[2]["wallMs"] = 1
        with self.assertRaises(ValueError):
            workload.summary(rows)


if __name__ == "__main__":
    unittest.main()
