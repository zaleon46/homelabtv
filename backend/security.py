"""Authentication and request protection for the management API.

TV guide and image endpoints are deliberately read-only and remain compatible
with existing APKs. Admin credentials belong on the server, never in the APK.
"""
import secrets

from fastapi import Depends, HTTPException, Request
from fastapi.security import HTTPBasic, HTTPBasicCredentials

from config import ADMIN_PASSWORD

ADMIN_USERNAME = "admin"
MIN_PASSWORD_LENGTH = 16
ADMIN_CHALLENGE = {"WWW-Authenticate": 'Basic realm="HomelabTV admin", charset="UTF-8"'}
basic_auth = HTTPBasic(auto_error=False)

# Upper bounds include multipart framing. Reject unbounded/chunked uploads
# before Starlette reads their bodies; ordinary browser and curl requests
# provide Content-Length, as does every supported administrative client.
MAX_LOGO_BYTES = 5 * 1024 * 1024
MAX_ADMIN_JSON_BYTES = 64 * 1024
MAX_UPLOAD_REQUEST_BYTES = MAX_LOGO_BYTES + 64 * 1024
ADMIN_WRITE_HEADER = "X-HomelabTV-Admin"


def require_admin(
    request: Request,
    credentials: HTTPBasicCredentials | None = Depends(basic_auth),
) -> None:
    if len(ADMIN_PASSWORD) < MIN_PASSWORD_LENGTH:
        raise HTTPException(
            status_code=503,
            detail="Administration is disabled. Configure HOMELABTV_ADMIN_PASSWORD on the server.",
        )

    if credentials is None:
        raise HTTPException(401, "Authentication required", headers=ADMIN_CHALLENGE)

    valid_user = secrets.compare_digest(credentials.username.encode(), ADMIN_USERNAME.encode())
    valid_password = secrets.compare_digest(credentials.password.encode(), ADMIN_PASSWORD.encode())
    if not (valid_user and valid_password):
        raise HTTPException(401, "Authentication required", headers=ADMIN_CHALLENGE)

    if request.headers.get("sec-fetch-site") == "cross-site":
        raise HTTPException(403, "Cross-site administration is not allowed")


def require_admin_write(
    request: Request, _: None = Depends(require_admin)
) -> None:
    # Basic credentials may be sent automatically by browsers. Requiring a
    # non-simple header prevents cross-origin form posts, including multipart
    # logo uploads. Do not enable cross-origin access to the management API.
    if request.headers.get(ADMIN_WRITE_HEADER) != "1":
        raise HTTPException(403, f"Missing {ADMIN_WRITE_HEADER} header")


class RequestBodyLimitMiddleware:
    """Enforce both declared and actual bytes before JSON/multipart parsing."""
    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http" or scope["method"] not in {"POST", "PUT", "PATCH"}:
            return await self.app(scope, receive, send)

        from starlette.responses import JSONResponse

        headers = scope.get("headers", [])
        lengths = [value for name, value in headers if name == b"content-length"]
        transfer = any(name == b"transfer-encoding" for name, _ in headers)
        encoding = [value.lower() for name, value in headers if name == b"content-encoding"]
        limit = MAX_UPLOAD_REQUEST_BYTES if scope["path"].startswith("/api/logo/") else MAX_ADMIN_JSON_BYTES
        if transfer or len(lengths) != 1 or not lengths[0].isdigit():
            response = JSONResponse({"detail": "A single Content-Length is required"}, status_code=411)
            return await response(scope, receive, send)
        if len(lengths[0]) > 10 or int(lengths[0]) > limit:
            response = JSONResponse({"detail": "Request exceeds size limit"}, status_code=413)
            return await response(scope, receive, send)
        if encoding and encoding != [b"identity"]:
            response = JSONResponse({"detail": "Unsupported request encoding"}, status_code=415)
            return await response(scope, receive, send)

        declared = int(lengths[0])
        seen = 0

        async def bounded_receive():
            nonlocal seen
            message = await receive()
            if message["type"] == "http.request":
                seen += len(message.get("body", b""))
                if seen > limit or seen > declared:
                    raise HTTPException(413, "Request exceeds size limit")
            return message

        return await self.app(scope, bounded_receive, send)
