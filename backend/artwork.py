"""Bounded, HTTPS-only artwork fetching and validation.

Hostnames must be explicitly trusted, DNS answers must be public, and the
connection uses a checked IP while TLS verifies the original hostname. Redirects
and ambient proxy settings are deliberately disabled. No URL supplied by a TV
or XMLTV feed is allowed to contact arbitrary hosts on the server's network.
"""
import asyncio
import hashlib
import io
import ipaddress
import os
import re
import socket
import tempfile
from pathlib import Path
from urllib.parse import quote

import httpx
from PIL import Image, UnidentifiedImageError

from config import DATA_DIR, IMAGE_HOSTS

MAX_IMAGE_BYTES = 5 * 1024 * 1024
MAX_IMAGE_PIXELS = 12_000_000
MAX_CACHE_BYTES = 128 * 1024 * 1024
MAX_ARTWORK_REQUESTS = 16
MAX_URL_LENGTH = 2048
IMAGE_TYPES = {
    "JPEG": "image/jpeg",
    "PNG": "image/png",
    "WEBP": "image/webp",
    "GIF": "image/gif",
}
ALLOWED_IMAGE_FORMATS = tuple(IMAGE_TYPES)
MEDIA_EXTENSIONS = {
    "image/jpeg": ".jpg",
    "image/png": ".png",
    "image/webp": ".webp",
    "image/gif": ".gif",
}
CACHE_DIR = Path(DATA_DIR) / "image-cache-v2"


class ArtworkError(Exception):
    def __init__(self, message: str, status_code: int = 400):
        super().__init__(message)
        self.status_code = status_code


def validate_url(value: str) -> httpx.URL:
    if not value or len(value) > MAX_URL_LENGTH or any(ord(c) < 32 or ord(c) == 127 for c in value):
        raise ArtworkError("Invalid artwork URL")
    try:
        url = httpx.URL(value)
    except (httpx.InvalidURL, ValueError):
        raise ArtworkError("Invalid artwork URL") from None
    # Accept DNS names only, even if an operator adds an IP literal.
    try:
        ipaddress.ip_address(url.host)
    except ValueError:
        pass
    else:
        raise ArtworkError("Artwork origin must be a DNS name")
    if (
        url.scheme != "https"
        or not url.host
        or url.host.lower() not in IMAGE_HOSTS
        or url.userinfo
        or url.port not in (None, 443)
        or url.fragment
    ):
        raise ArtworkError("Artwork origin is not allowed")
    return url


def is_public_ip(value: str) -> bool:
    try:
        ip = ipaddress.ip_address(value)
    except ValueError:
        return False
    if isinstance(ip, ipaddress.IPv6Address):
        # Do not admit mapped addresses or transition mechanisms with
        # embedded addresses; the connection must be to a public endpoint.
        if (
            ip.ipv4_mapped or ip.sixtofour or ip.teredo or ip.scope_id
            or ip in ipaddress.ip_network("64:ff9b::/96")
            or ip in ipaddress.ip_network("64:ff9b:1::/48")
        ):
            return False
    return ip.is_global and not (ip.is_multicast or ip.is_reserved or ip.is_loopback or ip.is_link_local)


async def resolve_public_address(host: str) -> str:
    try:
        results = await asyncio.get_running_loop().getaddrinfo(
            host, 443, type=socket.SOCK_STREAM
        )
    except OSError:
        raise ArtworkError("Artwork hostname could not be resolved", 502) from None
    addresses = {entry[4][0] for entry in results}
    if not addresses or not all(is_public_ip(address) for address in addresses):
        raise ArtworkError("Artwork hostname resolved to a disallowed address")
    # Prefer IPv4 on dual-stack home networks. Every answer is checked above.
    return sorted(addresses, key=lambda address: (":" in address, address))[0]


def inspect_image(data: bytes) -> str:
    """Restrict decoder selection and check dimensions before full decoding."""
    if not data or len(data) > MAX_IMAGE_BYTES:
        raise ArtworkError("Artwork is empty or too large", 413)
    try:
        with Image.open(io.BytesIO(data), formats=ALLOWED_IMAGE_FORMATS) as image:
            media_type = IMAGE_TYPES.get(image.format or "")
            if media_type is None:
                raise ArtworkError("Unsupported image format", 415)
            if image.width * image.height > MAX_IMAGE_PIXELS:
                raise ArtworkError("Image dimensions exceed the limit", 413)
            image.verify()
            return media_type
    except (UnidentifiedImageError, OSError, ValueError, SyntaxError, Image.DecompressionBombError):
        raise ArtworkError("Invalid or corrupt image", 415) from None


def normalize_logo(data: bytes) -> bytes:
    """Re-encode the first frame as a PNG, stripping embedded metadata."""
    inspect_image(data)
    try:
        with Image.open(io.BytesIO(data), formats=ALLOWED_IMAGE_FORMATS) as image:
            image.thumbnail((1024, 1024))
            # Paste into a fresh image so Pillow does not preserve input info.
            clean = Image.new("RGBA", image.size)
            clean.paste(image.convert("RGBA"))
            output = io.BytesIO()
            clean.save(output, format="PNG")
    except (OSError, ValueError, SyntaxError, Image.DecompressionBombError):
        raise ArtworkError("Invalid or corrupt logo", 415) from None
    result = output.getvalue()
    if len(result) > MAX_IMAGE_BYTES:
        raise ArtworkError("Encoded logo exceeds the size limit", 413)
    return result


async def fetch_image(url: httpx.URL) -> tuple[bytes, str]:
    """Download from a validated address; preserve SNI and certificate checks."""
    try:
        async with asyncio.timeout(20):
            address = await resolve_public_address(url.host)
            pinned_url = url.copy_with(host=address)
            async with httpx.AsyncClient(
                timeout=httpx.Timeout(10.0),
                follow_redirects=False,
                trust_env=False,
                verify=True,
            ) as client:
                async with client.stream(
                    "GET",
                    pinned_url,
                    headers={"Host": url.host, "Accept": "image/png,image/jpeg,image/webp,image/gif",
                             "Accept-Encoding": "identity"},
                    extensions={"sni_hostname": url.host},
                ) as response:
                    if response.status_code != 200:
                        raise ArtworkError("Artwork origin returned an unsupported response", 502)
                    declared_type = response.headers.get("content-type", "").split(";")[0].strip().lower()
                    if declared_type not in MEDIA_EXTENSIONS:
                        raise ArtworkError("Unsupported remote content type", 415)
                    if response.headers.get("content-encoding", "identity").lower() != "identity":
                        raise ArtworkError("Unexpected content encoding", 415)
                    length = response.headers.get("content-length")
                    if length is not None and (not length.isascii() or not length.isdecimal() or len(length) > 10 or int(length) > MAX_IMAGE_BYTES):
                        raise ArtworkError("Remote image exceeds the size limit", 413)
                    data = bytearray()
                    async for chunk in response.aiter_raw():
                        if len(data) + len(chunk) > MAX_IMAGE_BYTES:
                            raise ArtworkError("Remote image exceeds the size limit", 413)
                        data.extend(chunk)
            content = bytes(data)
            actual_type = await asyncio.to_thread(inspect_image, content)
            if actual_type != declared_type:
                raise ArtworkError("Remote content type does not match image", 415)
            return content, actual_type
    except (httpx.HTTPError, TimeoutError):
        raise ArtworkError("Artwork download failed", 502) from None


def atomic_write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as handle:
        temporary = Path(handle.name)
        try:
            handle.write(data)
            handle.close()
            os.replace(temporary, path)
        finally:
            temporary.unlink(missing_ok=True)


class ArtworkCache:
    """Small disk-backed cache with bounded concurrent downloads and total size."""
    def __init__(self, directory: Path = CACHE_DIR):
        self.directory = directory
        self._downloads = asyncio.Semaphore(4)
        self._cache_lock = asyncio.Lock()
        self._pending = 0
        self._keys = {}

    def _read(self, key: str) -> tuple[bytes, str] | None:
        for media_type, extension in MEDIA_EXTENSIONS.items():
            path = self.directory / f"{key}{extension}"
            if path.is_file() and not path.is_symlink():
                with path.open("rb") as handle:
                    data = handle.read(MAX_IMAGE_BYTES + 1)
                if 0 < len(data) <= MAX_IMAGE_BYTES:
                    return data, media_type
                path.unlink(missing_ok=True)
        return None

    def _store(self, key: str, data: bytes, media_type: str) -> None:
        self.directory.mkdir(parents=True, exist_ok=True)
        # Oldest cached images are evicted first. We never delete XMLTV or
        # database files: this is an isolated directory for disposable art.
        files = sorted(
            (p for p in self.directory.iterdir() if p.is_file() and not p.is_symlink()),
            key=lambda p: p.stat().st_mtime,
        )
        total = sum(p.stat().st_size for p in files)
        for path in files:
            if total + len(data) <= MAX_CACHE_BYTES:
                break
            total -= path.stat().st_size
            path.unlink()
        atomic_write(self.directory / f"{key}{MEDIA_EXTENSIONS[media_type]}", data)

    async def get(self, value: str) -> tuple[bytes, str]:
        url = validate_url(value)
        key = hashlib.sha256(str(url).encode()).hexdigest()
        if self._pending >= MAX_ARTWORK_REQUESTS:
            raise ArtworkError("Artwork service is busy", 503)
        self._pending += 1
        # A wave of requests for one uncached logo performs one download.
        lock, count = self._keys.get(key, (asyncio.Lock(), 0))
        self._keys[key] = (lock, count + 1)
        try:
            async with lock, self._downloads:
                async with self._cache_lock:
                    cached = await asyncio.to_thread(self._read, key)
                if cached is not None:
                    return cached
                data, media_type = await fetch_image(url)
                async with self._cache_lock:
                    await asyncio.to_thread(self._store, key, data, media_type)
                return data, media_type
        finally:
            self._pending -= 1
            _, count = self._keys[key]
            if count == 1:
                del self._keys[key]
            else:
                self._keys[key] = (lock, count - 1)


def local_image_url(value: str | None, base: str) -> str | None:
    """Give clients same-server image URLs, never an arbitrary remote URL."""
    if not value:
        return None
    if re.fullmatch(r"/static/logos/[a-zA-Z0-9_.-]+\.(?:png|jpe?g|webp|gif)", value, re.IGNORECASE):
        return base + value
    try:
        url = validate_url(value)
    except ArtworkError:
        return None
    return base + "/img?u=" + quote(str(url), safe="")
