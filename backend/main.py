import asyncio
import os
import re
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import Depends, FastAPI, HTTPException, Request
from starlette.datastructures import UploadFile
from fastapi.responses import FileResponse, JSONResponse, Response
from pydantic import BaseModel, Field

from artwork import (
    ArtworkCache, ArtworkError, atomic_write, local_image_url,
    normalize_logo, validate_url,
)
from config import DATA_DIR
from database import get_db_connection, init_db
from security import (
    MAX_LOGO_BYTES,
    require_admin, require_admin_write, RequestBodyLimitMiddleware,
)
from xmltv_parser import parse_xmltv, XmltvLimitError
from defusedxml import ElementTree as ET
from defusedxml.common import DefusedXmlException
from guide_cache import GuideCache, GuideUnavailable, accepts_gzip


@asynccontextmanager
async def lifespan(application: FastAPI):
    await init_db()
    application.state.guide_cache = GuideCache()
    application.state.artwork_cache = ArtworkCache()
    yield


app = FastAPI(
    title="HomelabTV Backend",
    lifespan=lifespan,
    docs_url=None,
    redoc_url=None,
    openapi_url=None,
)
app.add_middleware(RequestBodyLimitMiddleware)

# Existing uploaded logos remain at their original location. Only the logo
# directory and the two bundled UI assets are served, not the full /app tree.
ROOT_DIR = Path(__file__).resolve().parent
LOGO_DIR = ROOT_DIR / "static" / "logos"
LOGO_DIR.mkdir(parents=True, exist_ok=True)
@app.get("/static/logos/{filename}")
async def serve_logo(filename: str):
    # Keep legacy image filenames, but never expose arbitrary files or links.
    if not re.fullmatch(r"[a-zA-Z0-9_.-]+\.(?:png|jpe?g|webp|gif)", filename, re.IGNORECASE) or filename.startswith("."):
        raise HTTPException(404, "Logo not found")
    path = LOGO_DIR / filename
    if not path.is_file() or path.is_symlink() or path.stat().st_size > MAX_LOGO_BYTES:
        raise HTTPException(404, "Logo not found")
    return FileResponse(path)



@app.middleware("http")
async def apply_security_headers(request: Request, call_next):
    response = await call_next(request)

    response.headers["X-Content-Type-Options"] = "nosniff"
    response.headers["X-Frame-Options"] = "DENY"
    response.headers["Referrer-Policy"] = "no-referrer"
    response.headers["Content-Security-Policy"] = (
        "default-src 'none'; script-src 'self'; style-src 'self'; "
        "img-src 'self'; connect-src 'self'; base-uri 'none'; "
        "frame-ancestors 'none'; form-action 'self'"
    )
    if request.url.path not in {"/api/guide", "/img"} and not request.url.path.startswith("/static/logos/"):
        response.headers["Cache-Control"] = "no-store"
    return response


@app.get("/img")
async def image_proxy(u: str, request: Request):
    """Read-only, allowlisted HTTPS image cache for TV clients."""
    try:
        data, media_type = await request.app.state.artwork_cache.get(u)
    except ArtworkError as error:
        raise HTTPException(error.status_code, str(error)) from None
    return Response(data, media_type=media_type, headers={"Cache-Control": "public, max-age=3600"})


@app.get("/static/admin.js", dependencies=[Depends(require_admin)])
async def admin_script():
    return FileResponse(ROOT_DIR / "static" / "admin.js", media_type="text/javascript")


@app.get("/static/admin.css", dependencies=[Depends(require_admin)])
async def admin_style():
    return FileResponse(ROOT_DIR / "static" / "admin.css", media_type="text/css")


@app.get("/", dependencies=[Depends(require_admin)])
async def ui_home():
    """Serve the local-only Web UI for channel mapping."""
    return FileResponse(ROOT_DIR / "templates" / "index.html", media_type="text/html")

def xmltv_files(*, strict=False):
    """Every .xml file in the data directory counts as an XMLTV source.
    Files that aren't valid XMLTV simply contribute no channels/programs."""
    try:
        return sorted(
            os.path.join(DATA_DIR, name)
            for name in os.listdir(DATA_DIR)
            if name.lower().endswith(".xml")
            and os.path.isfile(os.path.join(DATA_DIR, name))
            and not os.path.islink(os.path.join(DATA_DIR, name))
        )
    except OSError:
        if strict:
            raise
        return []

@app.get("/api/xmltv/raw", dependencies=[Depends(require_admin)])
async def get_raw_xmltv(file: str | None = None):
    """Debug helper: list the XMLTV source files, or download one raw.
    Only files already discovered by xmltv_files() can be fetched, so this
    can't be used to read arbitrary paths."""
    files = xmltv_files()
    if file is None:
        return [os.path.basename(p) for p in files]
    for path in files:
        if os.path.basename(path) == file:
            return FileResponse(path, media_type="application/xml")
    raise HTTPException(status_code=404, detail=f"No XMLTV file named '{file}'")

@app.get("/api/xmltv/channels", dependencies=[Depends(require_admin)])
async def get_xmltv_channels(request: Request):
    """Reads every XMLTV file in the data directory and returns the available channels."""
    channels = []
    for path in xmltv_files():
        channels.extend(await asyncio.to_thread(parse_xmltv, path))

    # Deduplicate
    unique_channels = {c["id"]: c for c in channels}
    base = str(request.base_url).rstrip("/")
    return [
        {**channel, "icon": local_image_url(channel.get("icon"), base)}
        for channel in unique_channels.values()
    ]

class MappingRequest(BaseModel):
    physical_channel: str = Field(pattern=r"^[0-9]{1,3}(?:[.-][0-9]{1,3})?$")
    xmltv_id: str = Field(min_length=1, max_length=256)
    custom_name: str | None = Field(default=None, max_length=256)
    custom_image: str | None = Field(default=None, max_length=2048)
    xml_source: str | None = Field(default=None, max_length=2048)

@app.post("/api/mappings", dependencies=[Depends(require_admin_write)])
async def save_mapping(mapping: MappingRequest):
    """Saves a mapping from physical ATSC channel to XMLTV ID with custom overrides."""
    if mapping.custom_image:
        try:
            validate_url(mapping.custom_image)
        except ArtworkError as error:
            raise HTTPException(error.status_code, str(error)) from None
    db = await get_db_connection()
    try:
        await db.execute(
            """
            INSERT INTO channel_mappings
                (physical_channel, xmltv_id, custom_name, custom_image, xml_source)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(physical_channel) DO UPDATE SET
                xmltv_id = excluded.xmltv_id,
                custom_name = excluded.custom_name,
                custom_image = excluded.custom_image,
                xml_source = excluded.xml_source
            """,
            (mapping.physical_channel, mapping.xmltv_id, mapping.custom_name, mapping.custom_image, mapping.xml_source)
        )
        await db.commit()
    finally:
        await db.close()
    return {"status": "success"}

@app.get("/api/mappings", dependencies=[Depends(require_admin)])
async def get_mappings():
    """Gets all current channel mappings and custom overrides."""
    db = await get_db_connection()
    try:
        cursor = await db.execute("SELECT physical_channel, xmltv_id, custom_name, custom_image, xml_source, custom_logo FROM channel_mappings")
        rows = await cursor.fetchall()
    finally:
        await db.close()
    return [{
        "physical_channel": row[0],
        "xmltv_id": row[1],
        "custom_name": row[2],
        "custom_image": row[3],
        "xml_source": row[4],
        "custom_logo": row[5]
    } for row in rows]

@app.delete("/api/mappings/{physical_channel}", dependencies=[Depends(require_admin_write)])
async def delete_mapping(physical_channel: str):
    """Removes a physical-to-XMLTV channel mapping."""
    db = await get_db_connection()
    try:
        cursor = await db.execute("DELETE FROM channel_mappings WHERE physical_channel = ?", (physical_channel,))
        await db.commit()
        deleted = cursor.rowcount
    finally:
        await db.close()
    if deleted == 0:
        raise HTTPException(status_code=404, detail=f"No mapping exists for physical channel '{physical_channel}'")
    return {"status": "success"}

@app.post("/api/logo/{physical_channel}", dependencies=[Depends(require_admin_write)])
async def upload_logo(physical_channel: str, request: Request):
    """Validate the uploaded image and store a clean, bounded PNG."""
    if not re.fullmatch(r"[0-9]{1,3}(?:[.-][0-9]{1,3})?", physical_channel):
        raise HTTPException(400, "Invalid physical channel number")
    # Parse multipart only after the administrator dependency has passed.
    async with request.form(max_files=1, max_fields=0) as form:
        file = form.get("file")
        if not isinstance(file, UploadFile):
            raise HTTPException(400, "A logo file is required")
        try:
            content = await file.read(MAX_LOGO_BYTES + 1)
            if len(content) > MAX_LOGO_BYTES:
                raise HTTPException(413, "Logo exceeds the size limit")
            png = await asyncio.to_thread(normalize_logo, content)
        except ArtworkError as error:
            raise HTTPException(error.status_code, str(error)) from None

    db = await get_db_connection()
    try:
        cursor = await db.execute(
            "SELECT 1 FROM channel_mappings WHERE physical_channel = ?", (physical_channel,)
        )
        if await cursor.fetchone() is None:
            raise HTTPException(404, "No mapping exists for this channel")
        # Generated filename, never the supplied upload filename.
        safe_name = physical_channel
        logo_path = f"/static/logos/{safe_name}.png"
        await asyncio.to_thread(atomic_write, LOGO_DIR / f"{safe_name}.png", png)
        await db.execute(
            "UPDATE channel_mappings SET custom_logo = ? WHERE physical_channel = ?",
            (logo_path, physical_channel),
        )
        await db.commit()
        return {"status": "success", "logo_url": logo_path}
    finally:
        await db.close()


@app.get("/api/guide")
async def get_enriched_guide(request: Request):
    """Preserve the guide schema; share a bounded snapshot between TV clients."""
    base = str(request.base_url).rstrip("/")
    if len(base) > 512:
        raise HTTPException(400, "Invalid request origin")
    try:
        rendered = await request.app.state.guide_cache.get(lambda: xmltv_files(strict=True), base)
    except (GuideUnavailable, XmltvLimitError, OSError, ET.ParseError, DefusedXmlException, ValueError) as error:
        # Do not return a partial/empty successful guide when a source is unsafe
        # or mid-update, because the TV would overwrite its offline cache.
        print(f"Guide unavailable: {type(error).__name__}")
        raise HTTPException(503, "Guide is temporarily unavailable", headers={"Retry-After": "10"}) from None
    headers = {"Vary": "Accept-Encoding", "Cache-Control": "no-cache"}
    if accepts_gzip(request.headers.get("accept-encoding", "")):
        headers["Content-Encoding"] = "gzip"
        body = rendered.gzip
    else:
        body = rendered.json
    return Response(body, media_type="application/json", headers=headers)
