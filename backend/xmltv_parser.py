from defusedxml import ElementTree as ET
from defusedxml.common import DefusedXmlException
import os
import stat
from airing_status import parse_flag

MAX_XMLTV_BYTES = 128 * 1024 * 1024
MAX_XMLTV_DEPTH = 32
MAX_XMLTV_CHANNELS = 10_000
MAX_XMLTV_PROGRAMS = 100_000


class XmltvLimitError(ValueError):
    pass


class BoundedXmlReader:
    """Cap bytes actually read, including a file that grows during parsing."""
    def __init__(self, source):
        self.source = source
        self.remaining = MAX_XMLTV_BYTES

    def read(self, size):
        data = self.source.read(min(size, self.remaining + 1))
        self.remaining -= len(data)
        if self.remaining < 0:
            raise XmltvLimitError("XMLTV source exceeds the size limit")
        return data


def _channel_data(node, file_path):
    channel_id = node.get("id")
    return {
        "id": channel_id,
        "name": node.findtext("display-name") or channel_id,
        "icon": node.find("icon").get("src") if node.find("icon") is not None else "",
        "source_file": os.path.basename(file_path),
    }


def read_xmltv(file_path, *, channels=True, programs=True, mapped_ids=None):
    """Parse channel definitions and listings in one streaming pass.

    Retain only the requested records; remove completed top-level elements
    from the root so the XML tree itself never accumulates an entire feed.
    Return nothing on a failed parse (callers handle the exception).
    """
    flags = os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0) | getattr(os, "O_NONBLOCK", 0)
    with os.fdopen(os.open(file_path, flags), "rb") as source:
        info = os.fstat(source.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_size > MAX_XMLTV_BYTES:
            raise XmltvLimitError("XMLTV source is not a bounded regular file")
        channel_rows, program_rows = [], []
        channel_count = program_count = depth = 0
        root = None
        for event, node in ET.iterparse(BoundedXmlReader(source), events=("start", "end")):
            if event == "start":
                depth += 1
                if depth > MAX_XMLTV_DEPTH:
                    raise XmltvLimitError("XMLTV nesting exceeds the limit")
                if depth == 1:
                    if node.tag != "tv":
                        raise ValueError("Not an XMLTV document")
                    root = node
                continue
            if depth == 2:
                if node.tag == "channel":
                    channel_count += 1
                    if channel_count > MAX_XMLTV_CHANNELS:
                        raise XmltvLimitError("Too many XMLTV channels")
                    if channels and (mapped_ids is None or node.get("id") in mapped_ids):
                        channel_rows.append(_channel_data(node, file_path))
                elif node.tag == "programme":
                    program_count += 1
                    if program_count > MAX_XMLTV_PROGRAMS:
                        raise XmltvLimitError("Too many XMLTV programmes")
                    if programs and (mapped_ids is None or node.get("channel") in mapped_ids):
                        program_rows.append(_program_data(node))
                root.remove(node)
                node.clear()
            depth -= 1
        return channel_rows, program_rows


def parse_xmltv(file_path):
    """Compatibility helper for administration and existing callers."""
    try:
        return read_xmltv(file_path, programs=False)[0]
    except (OSError, ValueError, ET.ParseError, DefusedXmlException) as error:
        print(f"Unable to parse XMLTV channels: {type(error).__name__}")
        return []


def parse_episode(prog):
    """Extracts a human-readable season/episode string ("S2 E6") from the
    programme's <episode-num> tags. Prefers the machine-readable xmltv_ns
    system (zero-based "season.episode.part"), falling back to whatever the
    onscreen system provides (usually already "S02E06" style)."""
    onscreen = None
    for ep in prog.findall('episode-num'):
        system = ep.get('system', '')
        text = (ep.text or "").strip()
        if not text:
            continue
        if system == 'xmltv_ns':
            parts = text.split('.')
            def _num(idx):
                if idx >= len(parts):
                    return None
                token = parts[idx].split('/')[0].strip()
                try:
                    return int(token) + 1  # xmltv_ns is zero-based
                except ValueError:
                    return None
            season, episode = _num(0), _num(1)
            if season and episode:
                return f"S{season} E{episode}"
            if episode:
                return f"E{episode}"
        elif system == 'onscreen':
            onscreen = text
    return onscreen

def parse_categories(prog):
    """Keep XMLTV categories in feed order, removing empty and duplicate tags."""
    categories = []
    seen = set()
    for node in prog.findall('category'):
        label = (node.text or '').strip()
        key = label.casefold()
        if label and key not in seen:
            categories.append(label)
            seen.add(key)
    return categories

def _metadata_text(node):
    """Only display bounded, non-empty values explicitly supplied by XMLTV."""
    if node is None:
        return None
    value = " ".join((node.text or "").split())
    if not value or len(value) > 64 or value.casefold() in {"unknown", "n/a", "none"}:
        return None
    return value


def parse_program_metadata(prog):
    """Content classifications, not review scores; preserve supplied A/V info."""
    ratings = []
    seen = set()
    for node in prog.findall("rating/value"):
        value = _metadata_text(node)
        if value and value.casefold() not in seen:
            ratings.append(value)
            seen.add(value.casefold())
        if len(ratings) >= 3:
            break

    def media_value(kind, field):
        media = prog.find(kind)
        if media is None or (media.findtext("present") or "").strip().casefold() == "no":
            return None
        return _metadata_text(media.find(field))

    return {
        "ratings": ratings,
        "video_quality": media_value("video", "quality"),
        "audio_format": media_value("audio", "stereo"),
    }


def _program_data(prog):
    sub_node = prog.find("sub-title")
    return {
        "channel_id": prog.get("channel"),
        "start": prog.get("start"),
        "stop": prog.get("stop"),
        "title": prog.findtext("title") or "Unknown Program",
        "description": prog.findtext("desc") or "",
        "episode": parse_episode(prog),
        "episode_title": sub_node.text.strip() if sub_node is not None and sub_node.text else None,
        "flag": parse_flag(prog),
        "categories": parse_categories(prog),
        **parse_program_metadata(prog),
    }


def parse_xmltv_programs(file_path):
    """Compatibility helper; malformed sources never return partial results."""
    try:
        return read_xmltv(file_path, channels=False)[1]
    except (OSError, ValueError, ET.ParseError, DefusedXmlException) as error:
        print(f"Unable to parse XMLTV programmes: {type(error).__name__}")
        return []
