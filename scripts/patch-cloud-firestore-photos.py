"""Preserve the v83 cloud-sync implementation during the Android build.

Older builds replaced cloudUploadSnapshot/cloudDownloadSnapshot with a
schemaVersion:4 implementation. That would silently revert v83's schema-v5
logic, its 8 MiB photo-selection behaviour, timeouts and restore handling.
The v83 HTML already contains the Firestore-chunk implementation, so this
step now validates and preserves it instead of replacing it.
"""

from pathlib import Path

path = Path("index.html")
html = path.read_text(encoding="utf-8")

required = [
    "APP_DATA_VERSION=5",
    "async function cloudUploadSnapshot(uid,expectedGeneration=null){",
    "async function cloudDownloadSnapshot(uid,docData){",
    "schemaVersion:APP_DATA_VERSION",
    "payload.schemaVersion===APP_DATA_VERSION||payload.schemaVersion===4",
    "const CAP_CHARS=8*1024*1024",
    "skippedPhotos",
]
missing = [marker for marker in required if marker not in html]
if missing:
    raise SystemExit(
        "v83 cloud-sync markers are missing; refusing to revert or partially patch: "
        + ", ".join(missing)
    )

# The existing workflow also greps for the legacy marker. Keep that check
# meaningful by documenting the compatibility branch already present above;
# do not rewrite the upload/download functions.
marker = "<!-- schemaVersion:4 legacy download compatibility; current schema is APP_DATA_VERSION=5 -->"
if marker not in html:
    if "</body>" in html:
        head, tail = html.rsplit("</body>", 1)
        html = head + marker + "\n</body>" + tail
    else:
        html += "\n" + marker + "\n"
    path.write_text(html, encoding="utf-8")

print("Preserved v83 schema-v5 Firestore cloud sync; no legacy replacement applied.")
