# Backend hardening and performance

The read-only guide and image API remain compatible with existing TV clients.
The admin password and cross-site request protection still apply to management
endpoints. Use an SSH tunnel or HTTPS reverse proxy for administrative access:
HTTP Basic authentication by itself does not encrypt credentials. Expose port
30060 only to the intended trusted LAN clients, not the public internet.

## Guide cache

A single process shares one guide snapshot. The snapshot is invalidated by
XMLTV file identity/size/timestamp changes or a changed database mapping;
unchanged snapshots expire after an hour to refresh cached artwork metadata.
The expensive parse and serialization run off the event loop. One XMLTV pass
retains mapped records and discards completed XML tree elements. Only one
origin's plain JSON and gzip response is retained; alternate Host values
cannot change another client's absolute artwork URLs. Gzip and uncompressed
responses have the same schema. Invalid or temporarily missing XMLTV sources
return 503 rather than an empty successful schedule. TV clients keep their
previous offline guide.

Resource ceilings per process: 16 XMLTV files, 128 MiB combined XMLTV file
size, 32 XML nesting levels, 10,000 channel declarations and 100,000 programme
entries per source, 100,000 expanded mapped programs, 2,000 mappings, 32 MiB
serialized JSON, 12 pending guide requests, and 16 pending artwork requests
with at most four active artwork cache/download operations. Oversized or busy
requests fail rather than exhausting the server. These are deliberate limits
for a home-LAN installation; larger lineups need sizing and testing.

## Container

The bundled Compose configuration builds an immutable image instead of
mounting the source tree or installing packages at startup. The application
root is read-only; the two existing writable paths are /data (XMLTV,
SQLite and artwork cache) and /app/static/logos (uploaded logos). The
container has a 512 MiB memory limit, 128 PID limit, 32 MiB /tmp tmpfs,
all Linux capabilities dropped, and no-new-privileges. The Uvicorn command
limits concurrency to 48 and keeps idle HTTP connections for at most 5 seconds.

These settings are not a non-root migration. Existing deployments using a
different Compose directory must preserve their actual data/logo mount paths,
environment file, timezone, and image rollback. Test the restrictions with
a copied database, XMLTV and logos on a different loopback port first.
Do not remove the production container or alter ownership on its files during
testing. The application dependencies are pinned to the audited production inventory;
the container build updates pip and setuptools separately. Review and rescan
these pins before future releases, and scan the base image's OS packages too.
Version pins improve repeatability but are not artifact hashes and do not pin
the mutable base image tag. Do not upgrade packages inside a running container.
