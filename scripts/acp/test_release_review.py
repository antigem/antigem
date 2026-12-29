import copy
import csv
import notice_inventory
import json
from pathlib import Path
import tempfile
import unittest

import ledger
import release_review as release


class ReleaseReviewTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.current = release.snapshot()

    def test_targets_are_individually_withheld(self):
        current = self.current
        self.assertEqual(set(current["targets"]), set(release.TARGETS))
        for record in current["targets"].values():
            self.assertTrue(record["pending"])
            self.assertIsNone(record["reviewer"])
            self.assertIsNone(record["signature"])
            self.assertEqual(set(release.FEATURES), set(record["decision"]))
            self.assertEqual({"withhold"}, set(record["decision"].values()))
        self.assertEqual(set(current["protocol"]["tags"]), {"v1", "v2"})
        self.assertEqual(set(current["submodules"]), {"termux-am", "termux-terminal-emulator"})

    def test_current_inputs_and_notice_match_this_review(self):
        expected = json.loads((release.ROOT / "docs/acp_docs/release/inputs.json").read_bytes(),
                              object_pairs_hook=ledger.unique_object)
        self.assertEqual([], release.changes(expected, self.current))
        for item in ("docs/acp_docs/release/PRIVACY.md", "docs/acp_docs/release/OPERATIONS.md",
                     "app/src/main/resources/ai/antigem/acp/LICENSE-ACP-Registry",
                     "scripts/acp/spec/LICENSE", "agy_ide_bridge/go.sum", "gradle/libs.versions.toml"):
            self.assertIn(item, expected["dependenciesAndNotices"])

    def test_all_declared_go_modules_have_traceable_notice_files(self):
        with (release.ROOT / "docs/acp_docs/release/go-notices.tsv").open(encoding="utf-8") as f:
            rows = list(csv.reader(f, delimiter="\t"))[1:]
        for row in rows:
            self.assertEqual(7, len(row))
            self.assertRegex(row[-1], "^[a-f0-9]{64}$")
            self.assertFalse(Path(row[-2]).is_absolute())
        self.assertEqual(set(notice_inventory.declarations(release.ROOT)),
                         {tuple(row[:5]) for row in rows})

    def test_drift_and_forged_decisions_are_not_approval(self):
        expected = copy.deepcopy(self.current)
        expected["targets"]["macos-x86_64"]["decision"]["v1"] = "ship"
        expected["schemas"]["reports"] += 1
        expected["channel"] = "stable" if self.current["channel"] != "stable" else "beta"
        expected["dependenciesAndNotices"].pop("LICENSE")
        expected["sourceGroups"]["go-host"]["count"] -= 1
        self.assertEqual(["channel", "dependenciesAndNotices", "schemas", "sourceGroups", "targets"],
                         release.changes(expected, self.current))

    def test_adding_changing_and_removing_code_move_the_group(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            source = root / "demo.kt"
            source.write_text("test")
            before = release.sources(root, ("*.kt",))
            source.write_text("changed")
            self.assertNotEqual(before, release.sources(root, ("*.kt",)))
            source.write_text("test")
            extra = root / "extra.kt"
            extra.write_text("new")
            self.assertNotEqual(before, release.sources(root, ("*.kt",)))
            extra.unlink()
            self.assertEqual(before, release.sources(root, ("*.kt",)))


if __name__ == "__main__":
    unittest.main()
