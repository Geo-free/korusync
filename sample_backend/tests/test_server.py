import os
import tempfile
import unittest
from unittest.mock import patch

from sample_backend import server


class DeltaTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.patch = patch.object(server, "DB_PATH", os.path.join(self.temp.name, "cache.sqlite3"))
        self.patch.start()

    def tearDown(self):
        self.patch.stop()
        self.temp.cleanup()

    def test_only_changes_after_cursor_are_returned(self):
        with server.connect() as db:
            server.put_record(db, "alice", "notes", "a", {"title": "One"})
            first = server.delta(db, "alice", "notes", 0)
            server.put_record(db, "alice", "notes", "a", {"title": "Two"})
            second = server.delta(db, "alice", "notes", int(first["next_cursor"]))
        self.assertEqual([x["record"]["title"] for x in first["changes"]], ["One"])
        self.assertEqual([x["record"]["title"] for x in second["changes"]], ["Two"])

    def test_deletes_and_account_isolation(self):
        with server.connect() as db:
            server.put_record(db, "alice", "notes", "a", {"title": "Private"})
            server.delete_record(db, "alice", "notes", "a")
            alice = server.delta(db, "alice", "notes", 0)
            bob = server.delta(db, "bob", "notes", 0)
        self.assertEqual(alice["changes"][-1]["kind"], "DELETE")
        self.assertEqual(bob["changes"], [])

    def test_pagination_advances_cursor(self):
        with server.connect() as db:
            for number in range(3):
                server.put_record(db, "alice", "notes", str(number), {"n": number})
            first = server.delta(db, "alice", "notes", 0, limit=2)
            second = server.delta(db, "alice", "notes", int(first["next_cursor"]), limit=2)
        self.assertTrue(first["has_more"])
        self.assertFalse(second["has_more"])
        self.assertEqual(len(first["changes"]), 2)
        self.assertEqual(len(second["changes"]), 1)
