"""A bounded, single-flight guide snapshot, independent of the request Host."""
import asyncio
import gzip
import json
import os
import stat
import time
from dataclasses import dataclass

from artwork import local_image_url
from database import get_db_connection, get_cached_tmdb_many, set_cached_tmdb
from xmltv_parser import read_xmltv, MAX_XMLTV_BYTES, MAX_XMLTV_PROGRAMS, XmltvLimitError
import tmdb

MAX_SOURCES = 16
MAX_MAPPINGS = 2000
MAX_GUIDE_BYTES = 32 * 1024 * 1024
MAX_GUIDE_WAITERS = 12
# At most one origin's serialized response is retained. Changing Host only
# triggers rendering, not another XML parse or TMDB lookup.
METADATA_REFRESH_SECONDS = 3600
FAILED_SOURCE_RETRY_SECONDS = 5


class GuideUnavailable(Exception):
    pass


def source_signature(paths):
    signatures = []
    if len(paths) > MAX_SOURCES:
        raise XmltvLimitError("Too many XMLTV sources")
    for path in paths:
        info = os.stat(path, follow_symlinks=False)
        if not stat.S_ISREG(info.st_mode):
            raise XmltvLimitError("Not a regular XMLTV file")
        signatures.append((path, info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns, info.st_ctime_ns))
    if sum(entry[3] for entry in signatures) > MAX_XMLTV_BYTES:
        raise XmltvLimitError("Combined XMLTV sources exceed the size limit")
    return tuple(signatures)


async def mapping_snapshot():
    db = await get_db_connection()
    try:
        cursor = await db.execute(
            """SELECT physical_channel, xmltv_id, custom_name, custom_image, xml_source, custom_logo
               FROM channel_mappings ORDER BY rowid LIMIT ?""",
            (MAX_MAPPINGS + 1,),
        )
        rows = tuple(await cursor.fetchall())
        if len(rows) > MAX_MAPPINGS:
            raise XmltvLimitError("Too many channel mappings")
        return rows
    finally:
        await db.close()


def read_mapped_sources(sources, mappings):
    ids = {row[1] for row in mappings}
    channels = {}
    by_channel = {}
    total = 0
    for path, *_ in sources:
        channel_rows, programmes = read_xmltv(path, mapped_ids=ids)
        channels.update((channel["id"], channel) for channel in channel_rows)
        total += len(programmes)
        if total > MAX_XMLTV_PROGRAMS:
            raise XmltvLimitError("Combined mapped schedules exceed the limit")
        for programme in programmes:
            by_channel.setdefault(programme["channel_id"], []).append(programme)
    mapped_count = sum(len(by_channel.get(row[1], ())) for row in mappings)
    if mapped_count > MAX_XMLTV_PROGRAMS:
        raise XmltvLimitError("Expanded mapped schedules exceed the limit")
    for schedule in by_channel.values():
        schedule.sort(key=lambda programme: programme["start"] or "")
    return channels, by_channel


async def title_metadata(titles):
    """Bulk-read cached metadata; with no key, do not generate negative writes."""
    if not titles:
        return {}
    db = await get_db_connection()
    try:
        cached = await get_cached_tmdb_many(db, titles)
    finally:
        await db.close()
    if not tmdb.TMDB_API_KEY:
        return cached

    # Avoid holding a SQLite write transaction while waiting on the internet.
    missing = {}
    for title in titles:
        if title not in cached:
            missing[title] = await tmdb.search_tmdb(title)
    if missing:
        db = await get_db_connection()
        try:
            for title, meta in missing.items():
                await set_cached_tmdb(db, title, meta)
            await db.commit()
        finally:
            await db.close()
    # Negative results remain cached, but are never rendered as artwork.
    cached.update(missing)
    return cached


def make_guide(mappings, channels, by_channel, metadata):
    guide = []
    for number, xml_id, custom_name, custom_image, source, custom_logo in mappings:
        channel = channels.get(xml_id, {})
        programmes = []
        for programme in by_channel.get(xml_id, ()):
            meta = metadata.get(programme["title"])
            data = {key: value for key, value in programme.items() if key != "channel_id"}
            data.update(
                poster_url=local_image_url(custom_image or meta.get("poster_url"), "") if meta else None,
                backdrop_url=local_image_url(meta.get("backdrop_url"), "") if meta else None,
            )
            programmes.append(data)
        guide.append({
            "physical_channel": number,
            "xmltv_id": xml_id,
            "name": custom_name or channel.get("name") or number,
            "logo_url": local_image_url(custom_logo or custom_image or channel.get("icon"), ""),
            "xml_source": source,
            "programs": programmes,
        })
    return guide


@dataclass(frozen=True)
class RenderedGuide:
    json: bytes
    gzip: bytes


def render_guide(guide, base):
    """Only rebase trusted image fields, never arbitrary programme text."""
    def image(value):
        return base + value if value else None

    # Encode per record, limiting expansion even if many mappings point at
    # the same XMLTV schedule. Do not allocate a second complete JSON tree.
    payload = bytearray(b"[")
    def append(data):
        if len(payload) + len(data) > MAX_GUIDE_BYTES:
            raise XmltvLimitError("Serialized guide exceeds the size limit")
        payload.extend(data)

    def encode(value):
        return json.dumps(value, ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode("utf-8")

    for idx, channel in enumerate(guide):
        if idx:
            append(b",")
        header = {key: value for key, value in channel.items() if key != "programs"}
        header["logo_url"] = image(header["logo_url"])
        append(encode(header)[:-1])
        append(b',"programs":[')
        for program_idx, program in enumerate(channel["programs"]):
            if program_idx:
                append(b",")
            append(encode({
                **program,
                "poster_url": image(program["poster_url"]),
                "backdrop_url": image(program["backdrop_url"]),
            }))
        append(b"]}")
    append(b"]")
    body = bytes(payload)
    return RenderedGuide(body, gzip.compress(body, compresslevel=3, mtime=0))


def accepts_gzip(header):
    """Honor an explicit gzip refusal even if a wildcard is present."""
    qualities = {}
    for item in header.lower().split(","):
        encoding, *parameters = item.strip().split(";")
        quality = 1.0
        for parameter in parameters:
            key, _, value = parameter.strip().partition("=")
            if key == "q":
                try:
                    quality = float(value)
                except ValueError:
                    quality = 0.0
        if not 0 <= quality <= 1:
            quality = 0.0
        qualities[encoding.strip()] = quality
    return qualities.get("gzip", qualities.get("*", 0)) > 0


class GuideCache:
    def __init__(self):
        self._lock = asyncio.Lock()
        self._pending = 0
        self._key = None
        self._guide = None
        self._rendered = {}
        self._expires = 0.0
        self._failed_key = None
        self._retry_at = 0.0

    async def get(self, discover_sources, base):
        if self._pending >= MAX_GUIDE_WAITERS:
            raise GuideUnavailable("Guide is busy; retry shortly")
        self._pending += 1
        try:
            async with self._lock:
                sources = await asyncio.to_thread(lambda: source_signature(discover_sources()))
                mappings = await mapping_snapshot()
                if mappings and not sources:
                    raise GuideUnavailable("No XMLTV sources available; retry shortly")
                key = (sources, mappings)
                if key == self._failed_key and time.monotonic() < self._retry_at:
                    raise GuideUnavailable("Guide refresh failed recently; retry shortly")
                if key != self._key or time.monotonic() >= self._expires:
                    # Do not keep two full guide snapshots in memory during a rebuild.
                    self._key = None
                    self._guide = None
                    self._rendered.clear()
                    try:
                        channels, by_channel = await asyncio.to_thread(read_mapped_sources, sources, mappings)
                        titles = sorted({p["title"] for schedule in by_channel.values() for p in schedule})
                        metadata = await title_metadata(titles)
                        guide = await asyncio.to_thread(make_guide, mappings, channels, by_channel, metadata)
                        # A feed writer may still be replacing or modifying its files.
                        # Never cache a mixed snapshot; the TV retains its previous guide.
                        if sources != await asyncio.to_thread(lambda: source_signature(discover_sources())):
                            raise GuideUnavailable("Guide sources changed during refresh; retry shortly")
                    except Exception:
                        self._failed_key = key
                        self._retry_at = time.monotonic() + FAILED_SOURCE_RETRY_SECONDS
                        raise
                    self._failed_key = None
                    self._guide = guide
                    self._key = key
                    self._expires = time.monotonic() + METADATA_REFRESH_SECONDS
                if base not in self._rendered:
                    self._rendered.clear()
                    self._rendered[base] = await asyncio.to_thread(render_guide, self._guide, base)
                return self._rendered[base]
        finally:
            self._pending -= 1
