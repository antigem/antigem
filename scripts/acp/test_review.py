import json
from html.parser import HTMLParser
import unittest

import render_review


class ReviewParser(HTMLParser):
    def __init__(self):
        super().__init__()
        self.ids = set()
        self.data = ""
        self.reading = False
        self.views = set()

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if "src" in attrs or "href" in attrs or tag in {"iframe", "object", "form", "img", "embed", "link"}:
            raise AssertionError("unexpected external content")
        if "id" in attrs:
            if attrs["id"] in self.ids:
                raise AssertionError("duplicate id")
            self.ids.add(attrs["id"])
        if "data-view" in attrs:
            self.views.add(attrs["data-view"])
        if tag == "script" and attrs.get("id") == "data":
            self.reading = True

    def handle_data(self, data):
        if self.reading:
            self.data += data

    def handle_endtag(self, tag):
        if tag == "script":
            self.reading = False


class LocalReviewTest(unittest.TestCase):
    def test_ledger_and_discovery_counts(self):
        rows = render_review.collect()
        self.assertEqual(51, len(rows["methods"]))
        self.assertEqual(107, len(rows["sources"]))
        self.assertEqual(3, sum("Changed releases" in r["filters"] for r in rows["sources"]))
        self.assertEqual(15, len(rows["targets"]))
        self.assertGreaterEqual(len(rows["runs"]), 4)

    def test_text_only_data_and_no_external_dependencies(self):
        data = render_review.collect()
        data["sources"][0]["name"] = "</script><img src='https://example.invalid'>"
        parser = ReviewParser()
        html = render_review.render(data)
        self.assertNotIn("innerHTML", html)
        parser.feed(html)
        self.assertEqual({"methods", "sources", "targets", "runs"}, parser.views)
        self.assertTrue({"acp-review", "count", "headers", "results", "query", "scope"} <= parser.ids)
        self.assertEqual(json.loads(parser.data), data)


if __name__ == "__main__":
    unittest.main()
