import tempfile
import unittest
from pathlib import Path

from xmltv_parser import parse_xmltv_programs


class XmltvProgramMetadataTest(unittest.TestCase):
    def parse(self, entries):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "listings.xml"
            path.write_text(
                "<tv>" + "".join(
                    '<programme channel="1" start="20261218100000 -0600" stop="20261218110000 -0600">'
                    "<title>Test</title>" + entry + "</programme>" for entry in entries
                ) + "</tv>", encoding="utf-8"
            )
            return parse_xmltv_programs(path)

    def test_preserves_content_ratings_and_listed_formats(self):
        program, = self.parse([
            '<rating system="VCHIP"><value> TV-PG </value></rating>'
            '<rating system="MPAA"><value>PG</value></rating>'
            '<rating system="vchip"><value>tv-pg</value></rating>'
            '<star-rating><value>4/5</value></star-rating>'
            '<video><quality>HDTV</quality></video>'
            '<audio><stereo>dolby digital</stereo></audio>'
        ])
        self.assertEqual(program["ratings"], ["TV-PG", "PG"])
        self.assertEqual(program["video_quality"], "HDTV")
        self.assertEqual(program["audio_format"], "dolby digital")

    def test_missing_and_unknown_values_are_not_invented(self):
        for program in self.parse([
            "",
            '<rating><value/></rating><star-rating><value>5/5</value></star-rating>'
            '<video><quality>unknown</quality></video><audio><stereo>N/A</stereo></audio>',
            '<video><present>no</present><quality>HDTV</quality></video>'
            '<audio><present>no</present><stereo>stereo</stereo></audio>',
        ]):
            self.assertEqual(program["ratings"], [])
            self.assertIsNone(program["video_quality"])
            self.assertIsNone(program["audio_format"])

    def test_airing_status_flows_through_xmltv_parser(self):
        programs = self.parse([
            '<category>Sports</category><previously-shown/>',
            '<category>News</category><new/>',
            '<category>Series</category><new/>',
            '<category>Series</category><previously-shown/>',
            '<category>Sports</category><live/>',
            '<episode-num system="xmltv_ns">25.1219.</episode-num>',
        ])
        self.assertEqual([program["flag"] for program in programs],
                         [None, "News", "New", "Rerun", "Live", None])

    def test_explicit_unrated_and_bounded_values(self):
        program, = self.parse([
            '<rating><value>NR</value></rating>'
            '<rating><value>' + 'x' * 65 + '</value></rating>'
        ])
        self.assertEqual(program["ratings"], ["NR"])


if __name__ == "__main__":
    unittest.main()
