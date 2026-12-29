import io
import unittest

import study


def report(*rows):
    text = ",".join(study.FIELDS) + "\n" + "\n".join(rows)
    return study.tally(io.StringIO(text))


class StudyTests(unittest.TestCase):
    first = "1,first,android,setup,v1,no,no,unaided,60,1,-,none"
    second = "2,first,android,setup,v2,yes,yes,assisted,600,2,R27,none"

    def test_no_results_do_not_mean_success(self):
        results = report()
        self.assertEqual(56, results["unfilled"])
        self.assertTrue(all(c["rate"] is None for c in results["cells"]))
        self.assertEqual("withhold", results["release"])

    def test_keep_failures_and_unavailable_separate(self):
        results = report(self.first, self.second)
        self.assertEqual(.5, results["cells"][0]["rate"])
        self.assertEqual(1, results["repairs"]["R27"])
        for outcome in ("failed", "abandoned", "assisted"):
            row = report(self.first, self.second.replace("assisted", outcome))
            self.assertEqual(.5, row["cells"][0]["rate"])
        gap = report(self.first, self.second.replace("assisted", "unavailable"))
        self.assertEqual(2, gap["attempts"])
        self.assertEqual(1, gap["cells"][0]["eligible"])
        self.assertEqual(1, gap["cells"][0]["unavailable"])

    def test_reject_repeats_and_extra_data(self):
        for row in (self.first, self.second+",private", self.second.replace("R27", "secret"),
                    self.second.replace("2,first", "01,first"), self.second.replace("2,first", "999,first")):
            with self.assertRaises(ValueError):
                report(self.first, row)

    def test_unsafe_or_late_outcomes_never_pass(self):
        row = report(self.first.replace(",60,", ",1201,"),
                     self.second.replace("assisted", "unaided").replace("none", "disclosure"))
        self.assertEqual(0, row["cells"][0]["rate"])
        self.assertEqual(1, row["hazards"]["disclosure"])
        self.assertEqual("withhold", row["release"])


if __name__ == "__main__":
    unittest.main()
