"""Conservative program badges based on XMLTV airing metadata.

The guide feed is a schedule, not a live signal monitor. A newscast marked
new may be a rebroadcast, and some feeds mark live sports as previously shown
without supplying the earlier broadcast's date.
"""

import re
from datetime import datetime

NEWSCAST_TITLE_PREFIXES = ("good day ", "good morning ")
NEWSCAST_EXACT_TITLES = ("today", "early today", "cbs mornings")
UNBADGED_TITLES = ("paid programming", "paid program")

SPORTS_CATEGORY = re.compile(r"\b(?:sports?|motorsports?)\b")
REPLAY_TITLE = re.compile(r"(?:[:–—-]\s*replay|\(\s*replay\s*\))$")


def _is_newscast(title, categories):
    return (
        any("news" in category for category in categories)
        or re.search(r"\bnews\b", title) is not None
        or title in NEWSCAST_EXACT_TITLES
        or any(title.startswith(prefix) for prefix in NEWSCAST_TITLE_PREFIXES)
    )


def _has_episode_identity(prog, title):
    # Only used to validate an explicit premiere marker, never to infer a repeat.
    if prog.find("episode-num") is not None:
        return True
    subtitle = (prog.findtext("sub-title") or "").strip().casefold()
    return bool(subtitle and subtitle != title)


def _has_earlier_airing_date(prog, previous):
    """Require a credible earlier date or timestamp for an ambiguous repeat."""
    original = (previous.get("start") or "").strip()
    scheduled = (prog.get("start") or "").strip()

    # Full timestamps can establish a repeat even on the same day. Compare
    # timezone-aware instants rather than the local hour strings.
    try:
        earlier = datetime.strptime(original, "%Y%m%d%H%M%S %z")
        current = datetime.strptime(scheduled, "%Y%m%d%H%M%S %z")
        return earlier < current
    except ValueError:
        pass

    # Date-only previous-showing metadata establishes repeats on earlier
    # calendar days, but cannot distinguish two airings on the same day.
    if not re.fullmatch(r"[0-9]{8}", original) or not re.match(r"^[0-9]{8}", scheduled):
        return False
    try:
        return datetime.strptime(original, "%Y%m%d").date() < datetime.strptime(
            scheduled[:8], "%Y%m%d"
        ).date()
    except ValueError:
        return False


def parse_flag(prog):
    """Return a supported badge, or None when an airing status is uncertain."""
    title = (prog.findtext("title") or "").strip().casefold()
    if title in UNBADGED_TITLES:
        return None

    categories = [(node.text or "").strip().casefold() for node in prog.findall("category")]
    is_news = _is_newscast(title, categories)
    is_sports = any(SPORTS_CATEGORY.search(category) for category in categories)
    news_badge = "News" if is_news else None
    is_new = prog.find("new") is not None
    is_live = prog.find("live") is not None
    premiere = prog.find("premiere")
    previous = prog.find("previously-shown")

    # A repeat marker conflicts with new, live, and premiere markers.
    # Do not choose an arbitrary status when the feed disagrees with itself.
    if previous is not None and (is_new or is_live or premiere is not None):
        return news_badge

    if is_live:
        return "Live"

    if previous is not None:
        # TitanTV supplies undated repeat markers even for first-run games.
        # Require a dated previous showing or explicitly named sports replay.
        if is_news or is_sports:
            if _has_earlier_airing_date(prog, previous):
                return "Rerun"
            if is_sports and REPLAY_TITLE.search(title):
                return "Rerun"
            return news_badge
        return "Rerun"

    # Newscasts do not prove a live broadcast, even with <new/>. Use a
    # descriptive genre badge unless explicit airing evidence exists.
    if is_news:
        return "News"

    if premiere is not None and (
        _has_episode_identity(prog, title) or is_new or (premiere.text or "").strip()
    ):
        return "Premiere"
    if is_new:
        return "New"

    # Series/episode numbers and subtitles are not proof of a rerun.
    return None
