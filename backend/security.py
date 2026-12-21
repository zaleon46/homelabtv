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
