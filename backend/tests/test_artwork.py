import asyncio
import io
import socket
import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, patch

import httpx
from PIL import Image

import artwork


def png_bytes():
    output = io.BytesIO()
    Image.new("RGB", (4, 4), "blue").save(output, format="PNG")
    return output.getvalue()


class ArtworkURLTest(unittest.TestCase):
    def test_exact_https_origin(self):
        for url in [
            "http://cdn2.titantv.com/logo.png",
            "https://cdn2.titantv.com.evil.invalid/logo.png",
            "https://cdn2.titantv.com@127.0.0.1/logo.png",
            "https://user:pass@cdn2.titantv.com/logo.png",
            "https://cdn2.titantv.com:444/logo.png",
            "https://[::1]/logo.png",
            "https://127.0.0.1/logo.png",
            "https://cdn2.titantv.com/logo.png#fragment",
            "file:///etc/passwd",
        ]:
            with self.subTest(url=url), self.assertRaises(artwork.ArtworkError):
                artwork.validate_url(url)
        for host in ["cdn2.titantv.com", "image.tmdb.org"]:
            self.assertEqual(artwork.validate_url("https://" + host + "/logo.png").host, host)

    def test_private_and_special_address_rejection(self):
        for address in ["127.0.0.1", "10.0.0.1", "192.168.0.1", "172.16.0.1",
                        "169.254.169.254", "100.64.0.1", "0.0.0.0", "224.0.0.1",
                        "::1", "fc00::1", "fe80::1", "ff02::1", "::ffff:127.0.0.1",
                        "64:ff9b::a00:1", "2002:a00:1::1"]:
            self.assertFalse(artwork.is_public_ip(address), address)
        self.assertTrue(artwork.is_public_ip("93.184.216.34"))
        self.assertTrue(artwork.is_public_ip("2606:4700::1111"))

    def test_untrusted_links_not_sent_to_tv(self):
        base = "http://server:30060"
        self.assertIsNone(artwork.local_image_url("https://untrusted.invalid/a", base))
        self.assertIsNone(artwork.local_image_url("/static/logos/..%2fprivate.png", base))
        self.assertEqual(artwork.local_image_url("/static/logos/2_1.png", base),
                         base + "/static/logos/2_1.png")

    def test_real_image_required_and_pixel_limit(self):
        self.assertEqual(artwork.inspect_image(png_bytes()), "image/png")
        with patch.object(artwork, "MAX_IMAGE_PIXELS", 1), self.assertRaises(artwork.ArtworkError):
            artwork.inspect_image(png_bytes())
        with self.assertRaises(artwork.ArtworkError):
            artwork.inspect_image(b"<svg/>")


    def test_only_supported_decoders_are_invoked(self):
        expected = ("JPEG", "PNG", "WEBP", "GIF")
        for fmt in expected:
            with self.subTest(format=fmt):
                output = io.BytesIO()
                Image.new("RGB", (4, 4), "blue").save(output, format=fmt)
                data = output.getvalue()
                with patch.object(Image, "open", wraps=Image.open) as opened:
                    self.assertEqual(artwork.inspect_image(data), artwork.IMAGE_TYPES[fmt])
                    normalized = artwork.normalize_logo(data)
                    self.assertEqual(opened.call_count, 3)
                    for call in opened.call_args_list:
                        self.assertEqual(call.kwargs["formats"], expected)
                self.assertEqual(artwork.inspect_image(normalized), "image/png")

        output = io.BytesIO()
        Image.new("RGB", (4, 4), "blue").save(output, format="TIFF")
        with self.assertRaises(artwork.ArtworkError) as rejected:
            artwork.inspect_image(output.getvalue())
        self.assertEqual(rejected.exception.status_code, 415)


class ArtworkDownloadTest(unittest.IsolatedAsyncioTestCase):
    async def test_dns_rejects_mixed_answers(self):
        records = [(socket.AF_INET, socket.SOCK_STREAM, 6, "", (ip, 443))
                   for ip in ("93.184.216.34", "10.0.0.1")]
        with patch.object(asyncio.get_running_loop(), "getaddrinfo", AsyncMock(return_value=records)):
            with self.assertRaises(artwork.ArtworkError):
                await artwork.resolve_public_address("image.tmdb.org")

    async def download(self, status=200, headers=None, data=None):
        url = artwork.validate_url("https://image.tmdb.org/t/p/logo.png")
        original_client = httpx.AsyncClient
        data = png_bytes() if data is None else data
        headers = {"Content-Type": "image/png"} if headers is None else headers

        def mock_response(request):
            self.assertEqual(request.url.host, "93.184.216.34")
            self.assertEqual(request.headers["Host"], "image.tmdb.org")
            self.assertEqual(request.extensions["sni_hostname"], "image.tmdb.org")
            return httpx.Response(status, headers=headers, stream=httpx.ByteStream(data))

        def client_factory(**kwargs):
            self.assertFalse(kwargs["follow_redirects"])
            self.assertFalse(kwargs["trust_env"])
            self.assertTrue(kwargs["verify"])
            return original_client(transport=httpx.MockTransport(mock_response), **kwargs)

        with patch.object(artwork, "resolve_public_address", AsyncMock(return_value="93.184.216.34")), \
             patch.object(artwork.httpx, "AsyncClient", side_effect=client_factory):
            return await artwork.fetch_image(url)

    async def test_pinned_connection(self):
        self.assertEqual(await self.download(), (png_bytes(), "image/png"))

    async def test_refuses_redirect(self):
        with self.assertRaises(artwork.ArtworkError):
            await self.download(status=302, headers={"Location": "http://127.0.0.1/private"})

    async def test_refuses_mislabeled_and_oversized_images(self):
        for headers, data in [
            ({"Content-Type": "image/jpeg"}, png_bytes()),
            ({"Content-Type": "image/png"}, b"<html>not an image</html>"),
            ({"Content-Type": "image/png", "Content-Length": str(artwork.MAX_IMAGE_BYTES + 1)}, b""),
            ({"Content-Type": "image/png", "Content-Encoding": "gzip"}, png_bytes()),
            ({"Content-Type": "image/png"}, b"x" * (artwork.MAX_IMAGE_BYTES + 1)),
        ]:
            with self.subTest(headers=headers), self.assertRaises(artwork.ArtworkError):
                await self.download(headers=headers, data=data)

    async def test_cache_reuses_image_and_bounds_total_size(self):
        with tempfile.TemporaryDirectory() as directory:
            cache = artwork.ArtworkCache(Path(directory))
            data = png_bytes()
            with patch.object(artwork, "MAX_CACHE_BYTES", len(data)), \
                 patch.object(artwork, "fetch_image", AsyncMock(return_value=(data, "image/png"))) as fetch:
                a = "https://image.tmdb.org/a.png"
                b = "https://image.tmdb.org/b.png"
                self.assertEqual(await cache.get(a), (data, "image/png"))
                self.assertEqual(await cache.get(a), (data, "image/png"))
                self.assertEqual(fetch.await_count, 1)
                await cache.get(b)
                self.assertLessEqual(sum(p.stat().st_size for p in Path(directory).iterdir()), len(data))


if __name__ == "__main__":
    unittest.main()
