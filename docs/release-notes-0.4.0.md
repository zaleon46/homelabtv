# HomelabTV Enhanced 0.4.0

A major update focused on native Sony tuner compatibility, remote navigation,
guide responsiveness, metadata accuracy and backend hardening.

## Android TV

- NEXTGEN TV (ATSC 3.0) interactive-app navigation: Right hands control to the
  broadcaster; Back supports interactive navigation and a deliberate hold
  restores HomelabTV controls if the broadcaster does not release them.
- Improved tuner lifecycle handling for Home/return, Exit App and Restart App.
  Restart is readily accessible from the main menu.
- Choose Show both, Prefer ATSC 1.0 or Prefer ATSC 3.0 for duplicate virtual
  channel numbers, without hiding channels unique to either standard.
- Scrollable numeric channel picker while watching; decimal/dash subchannel
  entry and numeric jumps within the guide.
- Category filtering with visible-screen, 6-hour, 12-hour and 24-hour ranges;
  category and range can be selected independently.
- XMLTV audience ratings and available media information in guide/details
  views, with explicit broadcast standard and audio labels.
- Lower guide preparation and rendering overhead through cached indexes,
  whole-row paging and reduced redundant work. A useful disk cache is shown
  first, with a delayed background refresh; cached listings survive failed
  requests. Reuse prepared data across in-process activity relaunches.
- Validate artwork against the configured server origin, bound network/cache
  payload sizes and disable Android backup of app data.

## Backend

- Preserve XMLTV categories, content ratings and available video/audio
  metadata in the guide API. Avoid guessing Live, New or Rerun when the feed
  is ambiguous, including undated repeat markers on sports and newscasts.
- Stream and bound XMLTV processing, share an invalidatable guide snapshot
  between concurrent clients, serve gzip responses and preserve working client
  caches on temporary feed or backend errors.
- Require authentication and explicit write headers for management, bundle
  admin assets locally, validate mappings and uploads, and restrict remote
  artwork URLs, redirects, IP destinations, image decoders and resource use.
- Default Compose configuration uses an immutable image, read-only container
  root, writable data/logo mounts, dropped Linux capabilities, no-new-privileges
  and memory/PID limits.
- Pin Python dependencies and update installer/build tooling.

## Upgrade

- Android release package remains `dev.homelabtv.enhanced`; versionName is
  `0.4.0` and versionCode is `5`. Use the same signing key for an in-place
  update from the previous Enhanced release. The development package
  `dev.homelabtv.dev` remains separate.
- Back up the SQLite database and preserve XMLTV, logo and .env locations.
  For full features, rebuild the backend from this release. Custom Compose
  deployments must adopt the hardened settings explicitly. See the
  [backend setup](../README.md#1-backend) and [hardening guide](../backend/HARDENING.md).
- Guide and artwork access remain read-only and unauthenticated for existing
  TV clients; management requires a configured admin password. Keep the
  server on a trusted LAN; use a protected channel for administration.

## Validation and known limitations

- Tested the development app on a Sony Bravia XR-55X90J (Android 12) with
  ATSC 1.0 and ATSC 3.0. Other models and tuner implementations are not
  guaranteed. NEXTGEN TV tuning latency and broadcaster interactivity remain
  firmware- and signal-dependent. Use long Back if broadcaster navigation
  gets stuck.
- Some Sony tuner metadata (including resolution and audio layout) is not
  exposed through the available Android interfaces. Missing source metadata
  is not filled with guessed HD/4K, audio or rating labels.
- Airing and category information is limited by the source XMLTV listing.
  A News badge describes the program, not necessarily a live broadcast.
- 49 backend unit tests passed on Python 3.11 in the rebuilt image; the
  hardened production configuration served the guide successfully. The
  development APK was tested on-device before release versioning.
- December 22, 2026 dependency review: no matching OSV advisories for the
  129 resolved Android release dependencies; the Trivy scan of the tested
  backend image reported no critical findings. Outstanding reported issues
  include Debian base-image advisories without available distribution fixes,
  a Pillow ImageMath issue outside the application's supported decode path,
  and advisories for a setuptools subset bundled inside pip. These scans
  are point-in-time checks, not proof of complete security. Rebuild and
  rescan periodically; maintain trusted-LAN and container isolation.

Licensed under MIT. This is an independent fork of HomelabTV by TheGav179.
