import asyncio
import gzip
import json
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from unittest.mock import AsyncMock, patch

from fastapi.testclient import TestClient

import artwork
import database
import guide_cache
import main
import security
import tmdb
import xmltv_parser

AUTH = ("admin", "test-only-password-123")
WRITE = {"X-HomelabTV-Admin": "1"}


class CachedGuideTest(unittest.TestCase):
    def setUp(self):
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.enterContext(patch.object(database, "DB_PATH", str(self.root / "test.db")))
        self.enterContext(patch.object(main, "DATA_DIR", str(self.root)))
        self.enterContext(patch.object(main, "LOGO_DIR", self.root / "logos"))
        self.enterContext(patch.object(tmdb, "TMDB_API_KEY", ""))
        self.enterContext(patch.object(security, "ADMIN_PASSWORD", AUTH[1]))
        self.client = self.enterContext(TestClient(main.app))
        self.source = self.root / "guide.xml"
        self.write_guide()
        self.assertEqual(self.map_channel().status_code, 200)

    def write_guide(self, title="Sample show"):
        self.source.write_text(
            '<tv><channel id="mapped"><display-name>Test</display-name>'
            '<icon src="https://cdn2.titantv.com/logo.png"/></channel>'
            '<programme channel="mapped" start="20261220100000 -0600" stop="20261220110000 -0600">'
            f'<title>{title}</title><desc>http://literal.example/</desc>'
            '<rating><value>TV-PG</value></rating><new/></programme>'
            '<programme channel="unmapped"><title>Skip</title></programme></tv>',
            encoding="utf-8",
        )

    def map_channel(self, **overrides):
        return self.client.post("/api/mappings", auth=AUTH, headers=WRITE,
            json={"physical_channel": "2.1", "xmltv_id": "mapped", **overrides})

    def test_cache_reuses_build_and_invalidates_after_source_and_mapping_changes(self):
        with patch.object(guide_cache, "read_mapped_sources", wraps=guide_cache.read_mapped_sources) as read:
            first = self.client.get("/api/guide")
            self.assertEqual(first.status_code, 200)
            self.assertEqual(first.json()[0]["programs"][0]["ratings"], ["TV-PG"])
            self.assertEqual(first.json(), self.client.get("/api/guide").json())
            self.assertEqual(read.call_count, 1)
            self.write_guide("Updated")
            self.assertEqual(self.client.get("/api/guide").json()[0]["programs"][0]["title"], "Updated")
            self.assertEqual(read.call_count, 2)
            self.map_channel(custom_name="Override")
            self.assertEqual(self.client.get("/api/guide").json()[0]["name"], "Override")
            self.assertEqual(read.call_count, 3)
            self.assertEqual(self.client.delete("/api/mappings/2.1", auth=AUTH, headers=WRITE).status_code, 200)
            self.assertEqual(self.client.get("/api/guide").json(), [])

    def test_gzip_and_identity_are_equivalent(self):
        zipped = self.client.get("/api/guide", headers={"Accept-Encoding": "gzip"})
        plain = self.client.get("/api/guide", headers={"Accept-Encoding": "gzip;q=0, *;q=1"})
        self.assertEqual(zipped.headers["Content-Encoding"], "gzip")
        self.assertNotIn("Content-Encoding", plain.headers)
        self.assertIn("Accept-Encoding", zipped.headers["Vary"])
        self.assertEqual(zipped.json(), plain.json())
        with self.client.stream("GET", "/api/guide", headers={"Accept-Encoding": "gzip"}) as response:
            raw = b"".join(response.iter_raw())
        self.assertEqual(json.loads(gzip.decompress(raw)), plain.json())

    def test_alternate_host_does_not_poison_cache_or_trigger_parsing(self):
        with patch.object(guide_cache, "read_mapped_sources", wraps=guide_cache.read_mapped_sources) as read:
            self.client.get("/api/guide", headers={"Host": "alternate.local"})
            normal = self.client.get("/api/guide").json()[0]
            self.assertTrue(normal["logo_url"].startswith("http://testserver/img?"))
            self.assertEqual(normal["programs"][0]["description"], "http://literal.example/")
            self.assertEqual(read.call_count, 1)
            self.assertEqual(len(main.app.state.guide_cache._rendered), 1)

    def test_invalid_feed_never_replaces_good_cache_with_empty_success(self):
        self.assertEqual(self.client.get("/api/guide").status_code, 200)
        self.source.write_text("<tv><programme>")
        self.assertEqual(self.client.get("/api/guide").status_code, 503)
        self.assertEqual(self.client.get("/api/guide").status_code, 503)
        self.write_guide("Recovered")
        self.assertEqual(self.client.get("/api/guide").json()[0]["programs"][0]["title"], "Recovered")

    def test_disappearing_sources_do_not_publish_empty_schedules(self):
        self.assertEqual(self.client.get("/api/guide").status_code, 200)
        self.source.unlink()
        self.assertEqual(self.client.get("/api/guide").status_code, 503)
        self.write_guide()
        self.assertEqual(self.client.get("/api/guide").status_code, 200)

    def test_parallel_clients_share_one_build(self):
        with patch.object(guide_cache, "read_mapped_sources", wraps=guide_cache.read_mapped_sources) as read:
            with ThreadPoolExecutor(max_workers=6) as pool:
                responses = list(pool.map(lambda _: self.client.get("/api/guide"), range(6)))
            self.assertEqual([r.status_code for r in responses], [200] * 6)
            self.assertTrue(all(r.json() == responses[0].json() for r in responses))
            self.assertEqual(read.call_count, 1)

    def test_no_tmdb_key_does_not_create_negative_cache_rows(self):
        with patch.object(tmdb, "search_tmdb", new_callable=AsyncMock) as search, \
             patch.object(guide_cache, "set_cached_tmdb", new_callable=AsyncMock) as write:
            self.assertEqual(self.client.get("/api/guide").status_code, 200)
            search.assert_not_awaited()
            write.assert_not_awaited()

    def test_source_and_response_limits(self):
        with patch.object(guide_cache, "MAX_XMLTV_BYTES", 1):
            self.assertEqual(self.client.get("/api/guide").status_code, 503)
        with patch.object(guide_cache, "MAX_GUIDE_BYTES", 1):
            self.assertEqual(self.client.get("/api/guide").status_code, 503)

    def test_only_image_files_are_public_in_logo_directory(self):
        logos = main.LOGO_DIR
        logos.mkdir()
        (logos / "secret.txt").write_text("private")
        (logos / "legacy_2_1.png").write_bytes(b"png")
        (logos / ".hidden.png").write_bytes(b"private")
        (logos / "link.png").symlink_to(logos / "secret.txt")
        for name in ["secret.txt", ".hidden.png", "link.png"]:
            self.assertEqual(self.client.get("/static/logos/" + name).status_code, 404)
        self.assertEqual(self.client.get("/static/logos/legacy_2_1.png").status_code, 200)

    def test_actual_request_size_and_encoding(self):
        bad_payload = b"x" * (security.MAX_ADMIN_JSON_BYTES + 1)
        response = self.client.post("/api/mappings", content=bad_payload, auth=AUTH,
            headers={**WRITE, "Content-Type": "application/json", "Content-Length": "1"})
        self.assertEqual(response.status_code, 413)
        response = self.client.post("/api/mappings", json={}, auth=AUTH,
            headers={**WRITE, "Content-Encoding": "gzip"})
        self.assertEqual(response.status_code, 415)


class StreamingXmlTest(unittest.TestCase):
    def test_mapped_records_and_streaming_limits(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "test.xml"
            path.write_text('<tv><channel id="a"/><programme channel="a"/>'
                            '<programme channel="b"/></tv>')
            channels, programs = xmltv_parser.read_xmltv(path, mapped_ids={"a"})
            self.assertEqual([ch["id"] for ch in channels], ["a"])
            self.assertEqual([p["channel_id"] for p in programs], ["a"])
            with patch.object(xmltv_parser, "MAX_XMLTV_PROGRAMS", 1):
                with self.assertRaises(xmltv_parser.XmltvLimitError):
                    xmltv_parser.read_xmltv(path)
            with patch.object(xmltv_parser, "MAX_XMLTV_BYTES", 1):
                with self.assertRaises(xmltv_parser.XmltvLimitError):
                    xmltv_parser.read_xmltv(path)
            path.write_text("<tv>" + "<x>" * 40 + "</x>" * 40 + "</tv>")
            with self.assertRaises(xmltv_parser.XmltvLimitError):
                xmltv_parser.read_xmltv(path)

    def test_malformed_file_cannot_publish_partial_records(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "test.xml"
            path.write_text('<tv><programme channel="a"><title>First</title></programme><broken>')
            self.assertEqual(xmltv_parser.parse_xmltv_programs(path), [])


class ConcurrentArtworkTest(unittest.IsolatedAsyncioTestCase):
    async def test_same_image_downloaded_once_and_queue_bounded(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache = artwork.ArtworkCache(Path(tmp))
            started, release = asyncio.Event(), asyncio.Event()
            async def fetch(url):
                started.set()
                await release.wait()
                return b"test-image", "image/png"
            url = "https://image.tmdb.org/a.png"
            with patch.object(artwork, "MAX_ARTWORK_REQUESTS", 2), \
                 patch.object(artwork, "fetch_image", side_effect=fetch) as download:
                one = asyncio.create_task(cache.get(url))
                await started.wait()
                two = asyncio.create_task(cache.get(url))
                await asyncio.sleep(0)
                with self.assertRaises(artwork.ArtworkError) as busy:
                    await cache.get(url)
                self.assertEqual(busy.exception.status_code, 503)
                release.set()
                self.assertEqual(await one, await two)
                self.assertEqual(download.call_count, 1)
                self.assertEqual(cache._pending, 0)
                self.assertEqual(cache._keys, {})


if __name__ == "__main__":
    unittest.main()
