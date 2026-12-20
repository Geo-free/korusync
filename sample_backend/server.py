"""SQLite delta-feed demo server. Run: python3 -m sample_backend.server"""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlparse
import json
import os
import sqlite3

DB_PATH = os.environ.get("KORUSYNC_DB", "sample_backend/korusync.sqlite3")


def connect():
    db = sqlite3.connect(DB_PATH)
    db.row_factory = sqlite3.Row
    db.execute("CREATE TABLE IF NOT EXISTS records (account TEXT NOT NULL, collection TEXT NOT NULL, id TEXT NOT NULL, payload TEXT NOT NULL, version INTEGER NOT NULL, PRIMARY KEY(account, collection, id))")
    db.execute("CREATE TABLE IF NOT EXISTS changes (seq INTEGER PRIMARY KEY AUTOINCREMENT, account TEXT NOT NULL, collection TEXT NOT NULL, id TEXT NOT NULL, kind TEXT NOT NULL, payload TEXT, version INTEGER NOT NULL)")
    db.execute("CREATE INDEX IF NOT EXISTS changes_scope ON changes(account, collection, seq)")
    return db


def put_record(db, account, collection, record_id, payload):
    current = db.execute("SELECT version FROM records WHERE account=? AND collection=? AND id=?", (account, collection, record_id)).fetchone()
    version = (current["version"] if current else 0) + 1
    value = json.dumps(payload)
    db.execute("INSERT INTO records(account,collection,id,payload,version) VALUES(?,?,?,?,?) ON CONFLICT(account,collection,id) DO UPDATE SET payload=excluded.payload,version=excluded.version", (account, collection, record_id, value, version))
    db.execute("INSERT INTO changes(account,collection,id,kind,payload,version) VALUES(?,?,?,?,?,?)", (account, collection, record_id, "UPSERT", value, version))
    return version


def delete_record(db, account, collection, record_id):
    current = db.execute("SELECT version FROM records WHERE account=? AND collection=? AND id=?", (account, collection, record_id)).fetchone()
    version = (current["version"] if current else 0) + 1
    db.execute("DELETE FROM records WHERE account=? AND collection=? AND id=?", (account, collection, record_id))
    db.execute("INSERT INTO changes(account,collection,id,kind,payload,version) VALUES(?,?,?,?,?,?)", (account, collection, record_id, "DELETE", None, version))


def delta(db, account, collection, cursor, limit=50):
    rows = db.execute("SELECT seq,id,kind,payload,version FROM changes WHERE account=? AND collection=? AND seq>? ORDER BY seq LIMIT ?", (account, collection, cursor, limit + 1)).fetchall()
    page = rows[:limit]
    changes = []
    for row in page:
        change = {"id": row["id"], "kind": row["kind"], "version": str(row["version"])}
        if row["kind"] == "UPSERT":
            change["record"] = json.loads(row["payload"])
        changes.append(change)
    return {"changes": changes, "next_cursor": str(page[-1]["seq"] if page else cursor), "has_more": len(rows) > limit}


class Handler(BaseHTTPRequestHandler):
    def respond(self, status, value):
        body = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        url = urlparse(self.path)
        if not url.path.startswith("/delta/"):
            return self.respond(404, {"error": "Not found"})
        try:
            collection = unquote(url.path[len("/delta/"):])
            query = parse_qs(url.query)
            # Demo-only identity: bearer value is the account ID. Real servers must validate tokens.
            authorization = self.headers.get("Authorization", "")
            account = authorization.removeprefix("Bearer ") if authorization.startswith("Bearer ") else query["account"][0]
            cursor = int(query.get("cursor", ["0"])[0])
            if cursor < 0 or not collection or not account:
                raise ValueError("Invalid scope or cursor")
            with connect() as db:
                self.respond(200, delta(db, account, collection, cursor))
        except (KeyError, ValueError):
            self.respond(400, {"error": "Invalid scope or cursor"})

    def do_POST(self):
        if self.path not in ("/demo/put", "/demo/delete"):
            return self.respond(404, {"error": "Not found"})
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if size < 0 or size > 1024 * 1024:
                return self.respond(413, {"error": "Invalid size"})
            request = json.loads(self.rfile.read(size))
            account, collection, record_id = request["account"], request["collection"], request["id"]
            if not all(isinstance(x, str) and x for x in (account, collection, record_id)):
                raise ValueError("Invalid scope")
            with connect() as db:
                db.execute("BEGIN IMMEDIATE")
                if self.path == "/demo/put":
                    version = put_record(db, account, collection, record_id, request["record"])
                else:
                    delete_record(db, account, collection, record_id)
                    version = None
            self.respond(200, {"version": version})
        except (KeyError, TypeError, ValueError):
            self.respond(400, {"error": "Invalid request"})


if __name__ == "__main__":
    print("KoruSync delta server: http://127.0.0.1:8000")
    ThreadingHTTPServer(("127.0.0.1", 8000), Handler).serve_forever()
