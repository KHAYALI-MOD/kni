#!/usr/bin/env python3
"""Execute the exact Room TrafficDao search/retention SQL against SQLite."""

from pathlib import Path
import re
import sqlite3
import textwrap

dao_path = Path("app/src/main/java/com/khayali/kni/db/TrafficDao.kt")
source = dao_path.read_text(encoding="utf-8")

search_match = re.search(
    r'@Query\(\s*"""(.*?)"""\s*\)\s*fun\s+search\s*\(',
    source,
    re.DOTALL,
)
trim_match = re.search(
    r'@Query\(\s*"([^"]+)"\s*\)\s*fun\s+trimTo\s*\(',
    source,
    re.DOTALL,
)
if not search_match:
    raise SystemExit("Could not extract TrafficDao.search SQL")
if not trim_match:
    raise SystemExit("Could not extract TrafficDao.trimTo SQL")

search_sql = textwrap.dedent(search_match.group(1)).strip()
trim_sql = trim_match.group(1).strip()

db = sqlite3.connect(":memory:")
db.execute(
    """
    CREATE TABLE traffic (
        id INTEGER PRIMARY KEY,
        createdAt INTEGER NOT NULL,
        method TEXT NOT NULL,
        url TEXT NOT NULL,
        hostname TEXT NOT NULL,
        port INTEGER NOT NULL,
        connectedIp TEXT,
        protocol TEXT NOT NULL,
        favorite INTEGER NOT NULL DEFAULT 0,
        remark TEXT
    )
    """
)
db.executemany(
    """
    INSERT INTO traffic
      (id, createdAt, method, url, hostname, port, connectedIp, protocol, favorite, remark)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    """,
    [
        (1, 100, "GET", "http://old.example/", "old.example", 80, None, "HTTP/1.1", 0, None),
        (2, 200, "GET", "http://fav.example/", "fav.example", 80, None, "HTTP/1.1", 1, "pinned"),
        (3, 300, "POST", "http://api.example/", "api.example", 80, "192.0.2.3", "HTTP/1.1", 0, None),
        (4, 400, "GET", "http://other.example/", "other.example", 80, None, "HTTP/1.1", 0, None),
        (5, 500, "GET", "http://favorite-api.example/", "favorite-api.example", 80, None, "HTTP/1.1", 1, "pinned"),
    ],
)

db.execute(trim_sql, {"maxRows": 2})
remaining = [row[0] for row in db.execute("SELECT id FROM traffic ORDER BY id")]
assert remaining == [2, 3, 4, 5], f"Retention removed a Favorite or retained old history: {remaining}"

def search_ids(query: str, favorites_only: bool) -> list[int]:
    rows = db.execute(
        search_sql,
        {"query": query, "favoritesOnly": int(favorites_only), "limit": 100},
    ).fetchall()
    return [row[0] for row in rows]

assert search_ids("api", False) == [5, 3], "Search by hostname/URL returned incorrect records"
assert search_ids("api", True) == [5], "Favorites-only search leaked a non-favorite record"
assert search_ids("", True) == [5, 2], "Favorites view returned incorrect records"

print("TrafficDao SQLite query contract: PASS")
print("Favorite retention: PASS")
print("Hostname/URL search and favorites-only filter: PASS")

# Execute the exact additive Room 4 -> 5 migration against a populated v4 table.
database_path = Path("app/src/main/java/com/khayali/kni/db/KniDatabase.kt")
database_source = database_path.read_text(encoding="utf-8")
migration_match = re.search(
    r"val MIGRATION_4_5: Migration.*?override fun migrate\(database: SupportSQLiteDatabase\)\s*\{(.*?)\n\s*\}\n\s*\}",
    database_source,
    re.DOTALL,
)
if not migration_match:
    raise SystemExit("Could not extract Room MIGRATION_4_5")
migration_sql = re.findall(r'database\.execSQL\("([^"]+)"\)', migration_match.group(1))
expected_columns = {
    "tlsVersion", "tlsSni", "tlsAlpn", "tlsCipherSuites", "tlsHandshakeStatus",
}
if len(migration_sql) != len(expected_columns):
    raise SystemExit(f"Expected {len(expected_columns)} TLS migration statements, found {len(migration_sql)}")
for statement in migration_sql:
    db.execute(statement)

columns = {row[1] for row in db.execute("PRAGMA table_info(traffic)")}
assert expected_columns.issubset(columns), f"TLS columns missing after migration: {expected_columns-columns}"
preserved = db.execute(
    "SELECT id, hostname, tlsVersion, tlsSni, tlsAlpn, tlsCipherSuites, tlsHandshakeStatus FROM traffic ORDER BY id"
).fetchall()
assert len(preserved) == 4, f"Room migration lost traffic rows: {len(preserved)}"
assert all(row[2:] == (None, None, None, None, None) for row in preserved), \
    "Existing v4 records must receive nullable TLS metadata, not invented values"

print("Room 4 -> 5 TLS metadata migration: PASS")
print("Existing traffic rows preserved: PASS")

# Execute the exact additive Room 5 -> 6 WebSocket migration.
migration_ws_match = re.search(
    r"val MIGRATION_5_6: Migration.*?override fun migrate\(database: SupportSQLiteDatabase\)\s*\{(.*?)\n\s*\}\n\s*\}",
    database_source,
    re.DOTALL,
)
if not migration_ws_match:
    raise SystemExit("Could not extract Room MIGRATION_5_6")
ws_migration_sql = re.findall(
    r'database\.execSQL\("([^"]+)"\)',
    migration_ws_match.group(1),
)
if len(ws_migration_sql) != 1 or "webSocketDataJson" not in ws_migration_sql[0]:
    raise SystemExit("Expected one additive webSocketDataJson migration")
for statement in ws_migration_sql:
    db.execute(statement)

columns = {row[1] for row in db.execute("PRAGMA table_info(traffic)")}
assert "webSocketDataJson" in columns, "WebSocket metadata column missing after v5 -> v6"
preserved_ws = db.execute(
    "SELECT id, webSocketDataJson FROM traffic ORDER BY id"
).fetchall()
assert len(preserved_ws) == 4, f"WebSocket migration lost traffic rows: {len(preserved_ws)}"
assert all(row[1] is None for row in preserved_ws), \
    "Existing v5 records must receive NULL WebSocket JSON until a real WebSocket is parsed"

print("Room 5 -> 6 WebSocket metadata migration: PASS")
print("Existing traffic rows preserved through v6: PASS")

# Execute the exact additive Room 5 -> 6 WebSocket migration.
migration_ws_match = re.search(
    r"val MIGRATION_5_6: Migration.*?override fun migrate\(database: SupportSQLiteDatabase\)\s*\{(.*?)\n\s*\}\n\s*\}",
    database_source,
    re.DOTALL,
)
if not migration_ws_match:
    raise SystemExit("Could not extract Room MIGRATION_5_6")
ws_migration_sql = re.findall(
    r'database\.execSQL\("([^"]+)"\)',
    migration_ws_match.group(1),
)
if len(ws_migration_sql) != 1 or "webSocketDataJson" not in ws_migration_sql[0]:
    raise SystemExit("Expected one additive webSocketDataJson migration")
for statement in ws_migration_sql:
    db.execute(statement)

columns = {row[1] for row in db.execute("PRAGMA table_info(traffic)")}
assert "webSocketDataJson" in columns, "WebSocket metadata column missing after v5 -> v6"
preserved_ws = db.execute(
    "SELECT id, webSocketDataJson FROM traffic ORDER BY id"
).fetchall()
assert len(preserved_ws) == 4, f"WebSocket migration lost traffic rows: {len(preserved_ws)}"
assert all(row[1] is None for row in preserved_ws), \
    "Existing v5 records must receive NULL WebSocket JSON until a real WebSocket is parsed"

print("Room 5 -> 6 WebSocket metadata migration: PASS")
print("Existing traffic rows preserved through v6: PASS")
