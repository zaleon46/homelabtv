import tempfile
import unittest
from pathlib import Path

from xmltv_parser import parse_xmltv_programs


class XmltvCategoryTest(unittest.TestCase):
    def test_categories_flow_through_parser_and_missing_tags_are_safe(self):
        xml = """<tv>
          <programme channel="1" start="20261218100000 -0600" stop="20261218110000 -0600">
            <title>Sample Movie</title>
            <category>Series</category>
            <category> Movie </category>
            <category>Comedy</category>
            <category>movie</category>
            <category/>
            <category> </category>
          </programme>
          <programme channel="1" start="20261218110000 -0600" stop="20261218120000 -0600">
            <title>Unknown Genre</title>
          </programme>
        </tv>"""
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "listings.xml"
            path.write_text(xml, encoding="utf-8")
            programs = parse_xmltv_programs(path)
        self.assertEqual(len(programs), 2)
        self.assertEqual(programs[0]["categories"], ["Series", "Movie", "Comedy"])
        self.assertEqual(programs[1]["categories"], [])
        self.assertIsNone(programs[0]["flag"])


if __name__ == "__main__":
    unittest.main()
