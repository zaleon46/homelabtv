import unittest
from xml.etree import ElementTree as ET

from airing_status import parse_flag


class AiringStatusTest(unittest.TestCase):
    def badge(self, title="Example", tags="", categories=(), episode=True):
        node = ET.Element("programme", start="20261220191500 -0600")
        ET.SubElement(node, "title").text = title
        for category in categories:
            ET.SubElement(node, "category").text = category
        if episode:
            ET.SubElement(node, "episode-num", system="xmltv_ns").text = "25.1219."
        for tag in ET.fromstring("<tags>" + tags + "</tags>"):
            node.append(tag)
        return parse_flag(node)

    def test_titantv_sports_false_rerun(self):
        for title in ("Sunday Night Football", "NHL Hockey"):
            with self.subTest(title=title):
                self.assertIsNone(self.badge(title, "<previously-shown/>", ("Series", "Sports")))

    def test_named_sports_replay_is_still_a_rerun(self):
        self.assertEqual(self.badge("NHL Hockey: Replay", "<previously-shown/>", ("Sports",)), "Rerun")
        self.assertEqual(self.badge("NHL Hockey (Replay)", "<previously-shown/>", ("Sports",)), "Rerun")

    def test_sports_repeat_with_real_earlier_date(self):
        for start in ("20261219", "20261220180000 -0600", "20261220230000 +0000"):
            with self.subTest(start=start):
                self.assertEqual(self.badge("NHL Hockey", f'<previously-shown start="{start}"/>', ("Sports",)), "Rerun")

    def test_invalid_future_and_ambiguous_repeat_dates(self):
        for start in ("", "unknown", "20260230", "20261220", "20261221", "20261220200000 -0600", "20261220191500 -0600"):
            with self.subTest(start=start):
                self.assertIsNone(self.badge("NHL Hockey", f'<previously-shown start="{start}"/>', ("Sports",)))

    def test_newscast_new_does_not_mean_live(self):
        for title in ("FOX 17 News at 9:00", "FOX 17 News at 10:00", "Good Morning America"):
            with self.subTest(title=title):
                for tags in ("<new/>", "<previously-shown/>", ""):
                    self.assertEqual(self.badge(title, tags), "News")

    def test_news_category_and_dated_repeat(self):
        self.assertEqual(self.badge("60 Minutes", "<new/>", ("News",)), "News")
        self.assertEqual(self.badge("FOX 17 News at Nine", '<previously-shown start="20261219"/>'), "Rerun")

    def test_only_explicit_live_marker_produces_live_badge(self):
        for title, categories in (("NHL Hockey", ("Sports",)), ("FOX 17 News at Nine", ("News",)), ("Concert", ())):
            with self.subTest(title=title):
                self.assertEqual(self.badge(title, "<live/>", categories), "Live")
                self.assertEqual(self.badge(title, "<new/><live/>", categories), "Live")

    def test_normal_series_respect_explicit_status(self):
        self.assertEqual(self.badge(tags="<new/>"), "New")
        self.assertEqual(self.badge(tags="<previously-shown/>"), "Rerun")
        self.assertEqual(self.badge(tags="<premiere/>"), "Premiere")
        self.assertEqual(self.badge(tags="<premiere>Season premiere</premiere>", episode=False), "Premiere")
        self.assertIsNone(self.badge(tags="<premiere/>", episode=False))

    def test_no_inferred_rerun_from_episode_or_subtitle(self):
        self.assertIsNone(self.badge())
        self.assertIsNone(self.badge(tags="<sub-title>Distinct episode</sub-title>", episode=False))
        self.assertIsNone(self.badge(episode=False))

    def test_contradictory_flags_are_not_resolved_by_guessing(self):
        for tags in ("<new/><previously-shown/>", "<live/><previously-shown/>", "<premiere/><previously-shown/>"):
            with self.subTest(tags=tags):
                self.assertIsNone(self.badge(tags=tags))
                self.assertEqual(self.badge("Local News", tags), "News")

    def test_paid_programming_unbadged(self):
        self.assertIsNone(self.badge("Paid Program", "<new/>"))
        self.assertIsNone(self.badge("Paid Programming", "<previously-shown/>"))


if __name__ == "__main__":
    unittest.main()
