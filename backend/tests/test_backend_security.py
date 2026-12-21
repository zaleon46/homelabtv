import io
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient
from PIL import Image

import database
import main
import security
from xmltv_parser import parse_xmltv, parse_xmltv_programs


TEST_PASSWORD = "test-only-password-123"
AUTH = ("admin", TEST_PASSWORD)
WRITE = {"X-HomelabTV-Admin": "1"}


class BackendSecurityTest(unittest.TestCase):
    def setUp(self):
        temp = self.enterContext(tempfile.TemporaryDirectory())
        self.root = Path(temp)
        self.enterContext(patch.object(database, "DB_PATH", str(self.root / "test.db")))
        self.enterContext(patch.object(main, "DATA_DIR", str(self.root)))
        self.enterContext(patch.object(main, "LOGO_DIR", self.root / "logos"))
        self.enterContext(patch.object(security, "ADMIN_PASSWORD", TEST_PASSWORD))
        self.client = self.enterContext(TestClient(main.app))
        (self.root / "guide.xml").write_text(
            '<tv><channel id="test"><display-name>Test station</display-name>'
            '<icon src="https://cdn2.titantv.com/logo.png"/></channel>'
            '<programme channel="test" start="20261219120000 +0000" stop="20261219130000 +0000">'
            '<title>Test show</title><category>Sports</category>'
            '<rating system="VCHIP"><value>TV-PG</value></rating>'
            '<video><quality>HDTV</quality></video>'
            '<audio><stereo>stereo</stereo></audio></programme></tv>',
            encoding="utf-8",
        )

    def create_mapping(self):
        return self.client.post("/api/mappings", auth=AUTH, headers=WRITE,
                                json={"physical_channel": "2.1", "xmltv_id": "test"})

    def test_default_denies_admin_but_guide_works(self):
        with patch.object(security, "ADMIN_PASSWORD", ""):
            self.assertEqual(self.client.get("/").status_code, 503)
            self.assertEqual(self.client.get("/api/guide").json(), [])

    def test_management_endpoints_require_credentials(self):
        for path in ["/", "/api/xmltv/raw", "/api/xmltv/raw?file=guide.xml",
                     "/api/xmltv/channels", "/api/mappings",
                     "/static/admin.js", "/static/admin.css"]:
            with self.subTest(path=path):
                response = self.client.get(path)
                self.assertEqual(response.status_code, 401)
                self.assertIn("Basic", response.headers["WWW-Authenticate"])
                self.assertEqual(self.client.get(path, auth=AUTH).status_code, 200)
        self.assertEqual(self.client.get("/", auth=("admin", "incorrect")).status_code, 401)
        self.assertEqual(self.client.get("/docs").status_code, 404)
        self.assertEqual(self.client.get("/openapi.json").status_code, 404)

    def test_write_requires_auth_and_csrf_header(self):
        payload = {"physical_channel": "2.1", "xmltv_id": "test"}
        self.assertEqual(self.client.post("/api/mappings", json=payload, headers=WRITE).status_code, 401)
        self.assertEqual(self.client.post("/api/mappings", json=payload, auth=AUTH).status_code, 403)
        cross_site = {**WRITE, "Sec-Fetch-Site": "cross-site"}
        self.assertEqual(self.client.post("/api/mappings", json=payload, auth=AUTH, headers=cross_site).status_code, 403)
        self.assertEqual(self.create_mapping().status_code, 200)
        self.assertEqual(self.client.delete("/api/mappings/2.1", auth=AUTH).status_code, 403)

    def test_read_only_guide_compatibility(self):
        self.assertEqual(self.create_mapping().status_code, 200)
        response = self.client.get("/api/guide")
        self.assertEqual(response.status_code, 200)
        channel = response.json()[0]
        self.assertEqual(channel["physical_channel"], "2.1")
        self.assertEqual(channel["programs"][0]["categories"], ["Sports"])
        self.assertEqual(channel["programs"][0]["ratings"], ["TV-PG"])
        self.assertEqual(channel["programs"][0]["video_quality"], "HDTV")
        self.assertEqual(channel["programs"][0]["audio_format"], "stereo")
        self.assertTrue(channel["logo_url"].startswith("http://testserver/img?u="))
        self.assertEqual(response.headers["X-Content-Type-Options"], "nosniff")

    def test_invalid_mapping_and_artwork_url_are_rejected(self):
        for number, url, code in [("../bad", None, 422),
                                  ("2.1", "http://127.0.0.1/private", 400),
                                  ("2.1", "https://cdn2.titantv.com.evil.invalid/logo", 400)]:
            response = self.client.post("/api/mappings", auth=AUTH, headers=WRITE,
                json={"physical_channel": number, "xmltv_id": "test", "custom_image": url})
            self.assertEqual(response.status_code, code)
        self.assertEqual(self.client.get("/img", params={"u": "https://127.0.0.1/"}).status_code, 400)

    def test_logo_upload_validates_content_and_preserves_mapping(self):
        self.assertEqual(self.create_mapping().status_code, 200)
        logo = io.BytesIO()
        Image.new("RGB", (4, 4), "blue").save(logo, format="PNG")
        files = {"file": ("not-a-safe-filename.svg", logo.getvalue(), "image/png")}
        self.assertEqual(self.client.post("/api/logo/2.1", files=files, headers=WRITE).status_code, 401)
        self.assertEqual(self.client.post("/api/logo/2.1", files=files, auth=AUTH).status_code, 403)
        response = self.client.post("/api/logo/2.1", files=files, auth=AUTH, headers=WRITE)
        self.assertEqual(response.status_code, 200, response.text)
        self.assertTrue((self.root / "logos" / "2.1.png").is_file())
        bad = {"file": ("bad.png", b"<svg>not an image</svg>", "image/png")}
        self.assertEqual(self.client.post("/api/logo/2.1", files=bad, auth=AUTH, headers=WRITE).status_code, 415)
        self.assertEqual(self.create_mapping().status_code, 200)
        self.assertEqual(self.client.get("/api/mappings", auth=AUTH).json()[0]["custom_logo"], "/static/logos/2.1.png")

    def test_request_limit(self):
        response = self.client.post("/api/mappings", auth=AUTH, headers=WRITE,
                                    content=b"x" * (security.MAX_ADMIN_JSON_BYTES + 1))
        self.assertEqual(response.status_code, 413)

    def test_xml_source_cannot_read_arbitrary_file(self):
        response = self.client.get("/api/xmltv/raw", auth=AUTH, params={"file": "../test.db"})
        self.assertEqual(response.status_code, 404)

    def test_admin_has_no_remote_javascript(self):
        response = self.client.get("/", auth=AUTH)
        self.assertNotIn("https://", response.text)
        self.assertIn("script-src 'self'", response.headers["Content-Security-Policy"])
        self.assertEqual(response.headers["Cache-Control"], "no-store")

    def test_xml_entities_are_rejected(self):
        unsafe = self.root / "unsafe.xml"
        unsafe.write_text('<!DOCTYPE tv [<!ENTITY x "unexpected">]><tv>'
                          '<channel id="test"><display-name>&x;</display-name></channel>'
                          '<programme><title>&x;</title></programme></tv>')
        self.assertEqual(parse_xmltv(unsafe), [])
        self.assertEqual(parse_xmltv_programs(unsafe), [])


if __name__ == "__main__":
    unittest.main()
