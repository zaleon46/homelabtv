# HomelabTV Enhanced

An independent, MIT-licensed fork of [HomelabTV by TheGav179](https://github.com/TheGav179/homelabtv). The original author and contributors are credited in the project history and license.

<p align="center">
  <img src="docs/logo.svg" alt="HomelabTV logo" width="400">
</p>

<p align="center">
  <a href="https://github.com/zaleon46/homelabtv/actions/workflows/ci.yml"><img src="https://github.com/zaleon46/homelabtv/actions/workflows/ci.yml/badge.svg?branch=enhanced-next-release" alt="CI"></a>
  <a href="https://github.com/zaleon46/homelabtv/releases"><img src="https://img.shields.io/github/v/release/zaleon46/homelabtv?include_prereleases&label=release" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="MIT License"></a>
</p>

An open-source live TV app for Android TV that uses your TV's **built-in tuner** for video and your **homelab server** for guide data — and keeps working when the server is down.

It provides an alternative to the manufacturer's TV app (Sony's, in particular), with a Jellyfin-style UI and a real timeline guide, without adding app telemetry.

<p align="center">
  <img src="docs/guide-mock.svg" alt="Timeline guide" width="760">
</p>
<p align="center"><sub>Original upstream guide illustration. The Enhanced guide adds genre colors, compact layouts, category filtering and a navigation legend.</sub></p>

## Why it's different

Most self-hosted live TV setups (Plex, Jellyfin, Emby, Channels DVR, Tvheadend) put the **server in the video path**: a network tuner feeds the server, the server streams to the app, and if the server is down there's no TV.

HomelabTV splits the jobs:

```
┌─────────────────────────┐          ┌──────────────────────────────┐
│       Android TV        │          │   Homelab server (Docker)    │
│                         │   HTTP   │                              │
│  Antenna → TV tuner ────┼────╳─────┤  XMLTV files (WebGrab+Plus,  │
│  (video never leaves    │   guide  │  zap2xml, ...)               │
│   the TV)               │   data   │  + TMDB artwork cache        │
│                         │   only   │  + channel mapping web UI    │
└─────────────────────────┘          └──────────────────────────────┘
```

- **Video** comes from the TV's own ATSC tuner via Android's TV Input Framework. The server is never in the video path.
- **Guide data** (schedules, posters, backdrops, logos) comes from the server and is cached on the TV. Server offline? Everything keeps working — the guide just shows how old its data is.

## Built for WAN-blocked TVs

This app assumes a mindset where the smart TV **never touches the internet**. A common way to get there: give the TV a static IP with a bogus (or empty) gateway, or deny its WAN access with firewall rules while permitting access to the LAN guide server. This limits internet access by the TV and its other apps.

> **⚠️ Mind IPv6.** An empty or incorrect IPv4 gateway does not prevent IPv6 internet access. Apply WAN-deny firewall rules for both protocols, preferably by device or isolated TV network rather than a single IPv6 privacy address. Check the firewall configuration and logs; a failed ping alone does not prove that internet access is blocked.

HomelabTV is proof that the TV doesn't need WAN for any of this: live video comes off the antenna, and everything that *does* need the internet — XMLTV scraping, TMDB artwork — happens **server-side**. HomelabTV requests the guide and artwork from your configured LAN server. Cached listings remain available when the server is unavailable. Broadcaster-provided NEXTGEN TV interactive applications are separate from HomelabTV and some of their features may need internet access.

## Features

- Jellyfin-style dark UI with backdrop art from TMDB
- Full-screen timeline guide (EPG) with a live mini-player, "now" line, and time-anchored D-pad navigation (long program blocks don't fling your cursor sideways)
- Guide opens on the channel you're watching
- Channel zapper bar with progress and "next up"
- Numeric channel selection with a scrollable live-TV prefix picker; direct numeric jumps inside the guide
- Detailed info banner (Info / Options tabs) with audio track and closed-caption selection
- XMLTV content ratings and conservative airing-status badges (New / Rerun / Premiere / Live / News), plus reported broadcast and audio details where available
- Offline-first: last guide sync is cached on the TV as JSON
- All artwork (TMDB posters/backdrops, remote channel logos) is cached and served by the server, so the TV loads images over the LAN and never needs internet access
- Resumes on the channel you were last watching
- Channel rescan integration: launch the tuner's scan wizard from Settings; the channel list reloads automatically when you return
- Server web UI for mapping physical channels to XMLTV IDs, uploading channel logos, and overriding names/posters

## Enhanced guide improvements

- Cache-first guide startup: when cached listings cover the current time and at least the next three hours, refresh in the background after five minutes; subsequent successful refreshes are scheduled every 30 minutes. A missing or insufficient cache triggers an earlier fetch. The manual Refresh Guide action is still available.
- Faster guide navigation through cached time/genre/schedule indexes, whole-row rendering, and reduced redundant layout work.
- Whole-row scrolling with channel-page navigation; the guide opens on the tuned channel.
- Three per-TV layouts (Settings → Guide layout): Large (about 4–5 channels), Standard (about 7, default) and Compact (about 9). Actual row counts depend on the display's logical size.
- Compact live preview and readable program descriptions.
- Category filtering over the visible timeline (default) or a 6-, 12- or 24-hour look-ahead, with the range adjustable independently of the category.
- Program category colors, including movies, sports, news, comedy, religious, paid programming, games, reality and talk shows. Broad or conflicting XMLTV tags are normalized; categorization depends on available source metadata and can still be imperfect.
- Browse the available guide data (including historic listings if supplied) with 12-hour jumps and shortcuts back to the first or last channel at the current time.
- Persistent on-screen remote-control legend.
- ATSC 1.0 and 3.0 tuner preference: show both or prefer either standard when the same virtual channel exists on both. Channels available on only one standard remain visible.
- NEXTGEN TV interactive control handoff, improved tuner cleanup on Exit/Restart and recovery when returning from the TV home screen on the tested Sony model.

See the [v0.4.0 release notes](docs/release-notes-0.4.0.md) for the full changes and known limitations.

The release package `dev.homelabtv.enhanced` is separate from upstream HomelabTV and the development package `dev.homelabtv.dev`. Configure the backend URL and layout on first launch; settings do not migrate automatically between these apps.

## Requirements

- **TV**: Android TV with a built-in tuner exposed through the TV Input Framework (tested on Sony Bravia XR-55X90J running Android 12 with ATSC 1.0 and 3.0; compatibility with other tuner implementations varies — reports welcome). Streaming boxes without tuners will only show the guide.
- **Server**: anything that runs Docker. Use the backend from this fork for full metadata and server-side guide caching support (it passes XMLTV categories, content ratings and available media metadata to the TV). The app can still display guide data without categories.
- **Guide source**: one or more XMLTV files (WebGrab+Plus, [zap2xml](https://github.com/jef/zap2xml), or any XMLTV producer). Every `.xml` file in the data directory is parsed. Configure your own XMLTV producer and lineup on the server; no provider credentials or listings are included in the app.
- Optional: a free [TMDB API key](https://www.themoviedb.org/settings/api) for posters and backdrops.

## Setup

### 1. Backend

```bash
cd backend
# put your XMLTV files in ./data (or edit docker-compose.yml to mount your existing directory)
# For a new installation only; do not overwrite an existing .env.
cp -n .env.example .env
chmod 600 .env
# Set HOMELABTV_ADMIN_PASSWORD and optional TMDB_API_KEY in .env.
docker compose up -d --build
```

Open `http://<server>:30060` on your trusted management network and sign in as
`admin` with your configured password. Map each XMLTV channel to its physical
channel number (e.g. `7.1`). You can also upload channel logos and delete/override
mappings there.

#### Backend security and migration

- Generate a unique random ASCII password of at least 16 characters (for example
  using a password manager). Never commit the real `.env` file. If the password
  is absent or too short, management is disabled; existing TV guide access works.
- After changing the environment, recreate the backend container. Existing XMLTV
  files, channel mappings and uploaded logos are retained. The installed TV app
  does not need the management password or an APK update.
- The guide and artwork endpoints are intentionally unauthenticated for existing
  clients. Keep port 30060 on a trusted LAN and restrict it with firewall rules.
  Do not publish it directly on the internet. HTTP Basic credentials are not
  encrypted over HTTP; use an HTTPS reverse proxy for administration over any
  untrusted network.
- The administration page uses bundled JavaScript and CSS. Administration APIs
  require credentials; writes also require the `X-HomelabTV-Admin: 1` header.
  The browser UI sets it automatically. For existing mapping scripts, for example:

  ```bash
  curl -u admin -H 'X-HomelabTV-Admin: 1' \
    -H 'Content-Type: application/json' \
    -d '{"physical_channel":"7.1","xmltv_id":"example-channel"}' \
    http://localhost:30060/api/mappings
  ```

  Curl prompts for the password rather than including it in command history.
  Read-only management calls also require authentication.
- Remote artwork is restricted to exact approved HTTPS hostnames, public IP
  destinations, no redirects, verified image formats and bounded downloads/cache.
  Defaults are `image.tmdb.org` and `cdn2.titantv.com`. If a different XMLTV
  provider uses another legitimate image hostname, add that exact hostname to
  `HOMELABTV_IMAGE_HOSTS` in `.env` and recreate the container. Unknown hosts
  and HTTP-only logo sources intentionally produce no artwork. The new artwork
  cache is separate from the old cache; existing logos may briefly reload.
- New uploads are limited to 5 MiB and normalized to PNG. Image decoding is restricted to supported JPEG, PNG, WebP and GIF formats. XMLTV parsing rejects external entities and applies aggregate limits (16 files, 128 MiB combined).
- The supplied Compose configuration uses a read-only container root, writable data and logo mounts, no-new-privileges, dropped Linux capabilities and bounded memory/PID limits. Back up your existing SQLite database and preserve the data/logo paths and environment when upgrading a custom deployment. See [backend hardening and migration](backend/HARDENING.md) for details.
- The backend caches guide responses and supports gzip. Python dependencies are version-pinned; rebuild with a freshly pulled supported base image and review dependency and OS vulnerability findings before upgrading.
- This is LAN-oriented hardening, not a guarantee of complete security. Keep the
  operating system, container runtime and dependencies updated, and use network
  isolation. The TV's ADB service is separate from the guide; turn off network
  debugging when it is no longer needed.

Run backend regression tests from the backend directory after installing
requirements: `python -m unittest discover -s tests -v`.

Example zap2xml companion container (6-hour refresh, 3 days of data):

```yaml
services:
  zap2xml:
    image: ghcr.io/jef/zap2xml:latest
    environment:
      - POSTAL_CODE=YOUR_ZIP
      - COUNTRY=USA
      - LINEUP_ID=USA-OTA-YOUR_ZIP
      - OUTPUT_FILE=/data/xmltv.xml
      - TIMESPAN=72
      - SLEEP_TIME=21600
    volumes:
      - ./data:/data
    restart: unless-stopped
```

> **Tip:** if a guide scraper starts getting IP-blocked, route just that container through a VPN with [gluetun](https://github.com/qmcgaw/gluetun) (`network_mode: "service:gluetun"` on the scraper). The HomelabTV backend itself has no reason to go through it — only the scrapers talk to the outside world.

### 2. App

**Option A — prebuilt APK**: download the latest `homelabtv-enhanced-*.apk` from [Releases](https://github.com/zaleon46/homelabtv/releases) and sideload it:

```bash
adb connect <tv-ip>:5555
adb install -r homelabtv-enhanced-0.4.0.apk
```

(Or use any sideloading method you like — "Downloader"-style apps on the TV work too.)

**Option B — build it yourself**:

```bash
cd android-app
./gradlew assembleDebug
adb connect <tv-ip>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On first launch the app asks for the `READ_TV_LISTINGS` permission (required to see the TV's scanned channels), then set your server URL in **Menu (Back button) → Settings**.

### Release builds

Public release APKs are built and signed locally with a persistent release key. The automatic upstream tag-release workflow is intentionally disabled in this fork to avoid publishing debug-signed builds. Keep the keystore and its passwords outside the repository. Set `HOMELABTV_KEYSTORE`, `HOMELABTV_KEYSTORE_PASSWORD`, `HOMELABTV_KEY_ALIAS` and `HOMELABTV_KEY_PASSWORD` in your local environment, then run `./gradlew assembleRelease --no-configuration-cache` from `android-app`. Without the release key, the output is unsigned. Verify signing before distributing the APK. A self-built APK must be signed with the same key as its installed predecessor to update it in place.

## Remote controls

| Key | Action |
|---|---|
| D-pad Up/Down, CH +/- | Change channel |
| Last-channel key, D-pad Left | Jump back to the previously watched channel |
| Number keys | Open live channel picker; type a prefix or full number, scroll with Up/Down, confirm with OK |
| D-pad Right (while watching live TV) | Hand navigation controls to available NEXTGEN TV interactive app |
| OK | Toggle channel info bar |
| OK (long press) | Detailed banner: show/episode info, audio + subtitle tracks |
| OK (long press, in guide) | Set/remove a reminder on a future program |
| GUIDE | Open/close the timeline guide (opens on the current channel) |
| INFO | Info bar with clock; quick second press → detailed banner |
| BACK | Close current overlay / open the side menu; broadcaster gets first chance when watching live TV |
| BACK (hold) | Restore HomelabTV controls from interactive mode; hold again to open the menu if needed |

### In the guide

| Key | Action |
|---|---|
| D-pad Up / Down | Move one channel |
| D-pad Left / Right | Browse programs in time |
| CH + / − | Page up / down |
| Red / Green | Back / forward 12 hours within the available guide |
| Blue / Yellow | First / last channel at the current time |
| INFO / DISPLAY (or Menu) | Open category/range selector |
| Number keys | Jump to a channel in the guide without tuning it |
| OK | Select the focused program |
| BACK | Exit the guide |

When a reminded program starts, a banner appears: OK tunes to it, BACK dismisses.

## Caveats

- Channel-number entry uses ATSC-style `major.minor` numbering with three modes (**Settings → Number Entry**): Auto, Leading Zero and Quick (configurable threshold). The live picker lists matching scanned channels, including duplicate virtual numbers when both broadcast versions are shown. Use the decimal/dash key to enter an explicit subchannel, Up/Down to choose and OK to tune. A unique complete subchannel may tune automatically; ambiguous entries remain selectable.
- Manufacturer firmware quirks vary. Example: Sony shows its own system InfoBar on the ⓘ key at firmware level, which no app can suppress — that's why everything is also reachable via OK.
- ATSC 3.0 tuning speed and interactive-app availability depend on broadcast conditions and manufacturer firmware. Short Back is forwarded to the tuner first; automatic overlay-close detection is limited, so hold Back to regain local controls if necessary.
- Resolution, codec, audio layout and captions are displayed only when reported by the tuner or supplied as program metadata. Sony firmware may expose information to its own TV app that is unavailable to third-party apps. An ATSC 3.0 label is not proof of 4K quality.
- Ratings, category and airing badges depend on XMLTV data quality. Unknown or contradictory airing status may be omitted; News is not a claim that a newscast is live.
- The first guide request after new XMLTV data or mappings land can take longer, especially with optional TMDB enrichment. Subsequent requests reuse the server cache. Offline listings can become stale.

## License

[MIT](LICENSE)
