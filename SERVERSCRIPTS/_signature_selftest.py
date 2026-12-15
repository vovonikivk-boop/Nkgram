import importlib.util
import os
import sqlite3
import sys
import tempfile

tmp = tempfile.mkdtemp()
os.environ["NKGRAM_OTA_DIR"] = tmp
os.environ["NKGRAM_OTA_XACCEL"] = "0"

here = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("ota_app", os.path.join(here, "app.py"))
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)

signer = "a" * 64
canonical = mod.release_manifest(73039, "13.2.2", 123456789, "ABCDEF", signer)
print("canonical:", repr(canonical))
sig = mod.release_signature(73039, "13.2.2", 123456789, "ABCDEF", signer)
print("signature:", sig)
print("stable:", sig == mod.release_signature(73039, "13.2.2", 123456789, "abcdef", signer.upper()))
print("key_id:", mod.SIGN_KEY_ID, "manifest:", mod.MANIFEST_VERSION)

expected = "nkgram-ota-v1\n73039\n13.2.2\n123456789\nabcdef\n" + signer
print("format matches java:", canonical == expected)

conn = sqlite3.connect(os.path.join(tmp, "old.sqlite3"))
conn.execute(
    "CREATE TABLE releases (id INTEGER PRIMARY KEY, version_name TEXT, version_code INTEGER,"
    " description TEXT, apk_name TEXT, apk_size INTEGER, md5 TEXT, wave_size INTEGER,"
    " wave_interval_min INTEGER, first_wave_at INTEGER, created_at INTEGER, active INTEGER)"
)
conn.commit()
mod.migrate_columns(conn)
cols = [row[1] for row in conn.execute("PRAGMA table_info(releases)")]
print("migrated:", "apk_signer" in cols and "signature" in cols)
mod.migrate_columns(conn)
print("idempotent:", True)

print("normalize ok:", mod.normalize_signer("A" * 64)[:4])
print("normalize empty:", repr(mod.normalize_signer("")))
try:
    mod.normalize_signer("zz")
except ValueError as error:
    print("normalize reject:", error)

# --- сквозная проверка API -------------------------------------------------
import hashlib
from io import BytesIO

client = mod.app.test_client()
headers = {"X-Admin-Password": mod.ADMIN_PASSWORD}
apk_bytes = b"PK\x03\x04" + b"nkgram-test" * 256
apk_md5 = hashlib.md5(apk_bytes).hexdigest()
apk_signer = "b" * 64
response = client.post(
    "/api/admin/release",
    data={
        "version_name": "13.2.2",
        "version_code": "73039",
        "description": "подпись",
        "apk_signer": apk_signer,
        "apk": (BytesIO(apk_bytes), "nkgram-test.apk"),
    },
    headers=headers,
    content_type="multipart/form-data",
)
print("publish:", response.status_code)
body = response.get_json()
expected = mod.release_signature(73039, "13.2.2", len(apk_bytes), apk_md5, apk_signer)
print("server signature correct:", body.get("signature") == expected)

update = client.get("/api/v1/update?device=device12345&vc=1").get_json()
print("update fields:", update.get("update"), update.get("apk_signer") == apk_signer,
      update.get("signature") == expected)
manifest = client.get("/api/v1/manifest").get_json()
print("manifest:", manifest.get("update"), manifest.get("signature") == expected,
      manifest.get("sign_key_id") == mod.SIGN_KEY_ID)

# невалидный отпечаток должен отклоняться
bad = client.post(
    "/api/admin/release",
    data={"version_name": "1", "version_code": "2", "apk_signer": "zz",
          "apk": (BytesIO(apk_bytes), "bad.apk")},
    headers=headers,
    content_type="multipart/form-data",
)
print("bad signer rejected:", bad.status_code == 400)

sys.exit(0)
