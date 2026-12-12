# -*- coding: utf-8 -*-
import os
import shutil
import sqlite3
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")))
from server import server  # noqa: E402


class TestPartA(unittest.TestCase):
    def setUp(self):
        self.tmpdir = tempfile.mkdtemp(prefix="badminton_test_a_")
        self.db_path = os.path.join(self.tmpdir, "test.db")
        server.DB = self.db_path
        server._clock_fn = None

    def tearDown(self):
        shutil.rmtree(self.tmpdir, ignore_errors=True)

    def _create_legacy_v0_db(self, path):
        c = sqlite3.connect(path)
        c.executescript("""
        CREATE TABLE users(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            student_id TEXT UNIQUE NOT NULL,
            full_name TEXT NOT NULL,
            email TEXT DEFAULT '',
            phone TEXT DEFAULT '',
            avatar TEXT DEFAULT '',
            password TEXT NOT NULL,
            role TEXT DEFAULT 'student');
        CREATE TABLE tokens(token TEXT PRIMARY KEY, user_id INTEGER NOT NULL, expires_at REAL NOT NULL);
        CREATE TABLE otp_codes(phone TEXT PRIMARY KEY, code TEXT NOT NULL, expires_at REAL NOT NULL, sent_at REAL NOT NULL DEFAULT 0, attempts INTEGER NOT NULL DEFAULT 0);
        CREATE TABLE courts(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, location TEXT DEFAULT '', price_per_hour REAL DEFAULT 0, description TEXT DEFAULT '', image_url TEXT DEFAULT '', hidden INTEGER DEFAULT 0);
        CREATE TABLE slots(id INTEGER PRIMARY KEY AUTOINCREMENT, court_id INTEGER NOT NULL, start_time TEXT NOT NULL, end_time TEXT NOT NULL);
        CREATE TABLE bookings(id INTEGER PRIMARY KEY AUTOINCREMENT, booking_code TEXT, user_id INTEGER, court_id INTEGER, court_name TEXT, date TEXT, slot_ids TEXT, slots_text TEXT, start_time TEXT, end_time TEXT, total_price REAL, status TEXT DEFAULT 'pending', qr_code TEXT, valid_until TEXT, created_at TEXT, payment_status TEXT DEFAULT 'UNPAID');
        CREATE TABLE payments(id INTEGER PRIMARY KEY AUTOINCREMENT, booking_id INTEGER NOT NULL, txn_ref TEXT UNIQUE NOT NULL, amount INTEGER NOT NULL, status TEXT DEFAULT 'PENDING', vnp_transaction_no TEXT DEFAULT '', vnp_response_code TEXT DEFAULT '', created_at TEXT, paid_at TEXT);
        CREATE TABLE posts(id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER, author TEXT, content TEXT, created_at TEXT);
        """)
        c.execute("INSERT INTO users(id,student_id,full_name,email,phone,password,role) VALUES(?,?,?,?,?,?,?)",
                  (1, "admin", "Admin", "admin@haui.edu.vn", "", server.hash_password("admin123"), "admin"))
        c.execute("INSERT INTO users(id,student_id,full_name,email,phone,password,role) VALUES(?,?,?,?,?,?,?)",
                  (2, "2021600001", "SV Cu", "a@haui.edu.vn", "0912345678", server.hash_password("123456"), "student"))
        c.execute("INSERT INTO courts(id,name,price_per_hour,hidden) VALUES(1,'San 1',80000,0)")
        c.execute("INSERT INTO courts(id,name,price_per_hour,hidden) VALUES(2,'San An',100000,1)")
        c.execute("INSERT INTO slots(id,court_id,start_time,end_time) VALUES(1,1,'08:00','09:00')")
        c.execute("INSERT INTO slots(id,court_id,start_time,end_time) VALUES(2,2,'08:00','09:00')")
        c.execute("INSERT INTO bookings(id,booking_code,user_id,court_id,court_name,date,slot_ids,slots_text,start_time,end_time,total_price,status,qr_code,valid_until) "
                  "VALUES(10,'BK000010',2,2,'San An','2030-05-20','[2]','08:00 - 09:00','08:00','09:00',100000,'success','BK000010','09:00 2030-05-20')")
        c.commit()
        c.close()

    def test_migration_idempotent_and_preserves_legacy_data(self):
        self._create_legacy_v0_db(self.db_path)
        server.init_db(self.db_path, backup=True)
        # Running twice must be safe
        server.init_db(self.db_path, backup=False)

        c = server.conn(self.db_path)
        try:
            self.assertGreaterEqual(c.execute("PRAGMA user_version").fetchone()[0], 1)
            # Legacy user still logs in via legacy_login and has no automatic discount
            code, res = server.login(c, {}, {"student_id": "2021600001", "password": "123456"}, None)
            self.assertEqual(code, 200)
            self.assertEqual(res["id"], 2)
            self.assertEqual(res["student_status"], "unanswered")
            self.assertEqual(res["discount_percent"], 0)
            self.assertEqual(res["student_id"], "")

            # Admin does not get student prompt
            code_a, res_a = server.login(c, {}, {"identifier": "admin", "password": "admin123"}, None)
            self.assertEqual(code_a, 200)
            self.assertEqual(res_a["student_status"], "declined")
            self.assertTrue(res_a["is_admin"])

            # Existing booking on a now-hidden court is still readable by owner
            code_b, b = server.get_booking(c, {}, {}, {"id": 2, "role": "student"}, 10)
            self.assertEqual(code_b, 200)
            self.assertEqual(b["total_price"], 100000)
        finally:
            c.close()

    def test_access_control_bookings_and_hidden_courts(self):
        self._create_legacy_v0_db(self.db_path)
        server.init_db(self.db_path, backup=False)
        c = server.conn(self.db_path)
        try:
            # Other user cannot read booking 10
            with self.assertRaises(server.HttpError) as ctx:
                server.get_booking(c, {}, {}, {"id": 999, "role": "user"}, 10)
            self.assertEqual(ctx.exception.code, 403)

            # Admin can read booking 10
            code, _ = server.get_booking(c, {}, {}, {"id": 1, "role": "admin"}, 10)
            self.assertEqual(code, 200)

            # Customer cannot see hidden court in list/detail/slots or book it
            _, courts_user = server.list_courts(c, {}, {}, {"id": 2, "role": "user"})
            self.assertEqual([ct["id"] for ct in courts_user], [1])

            _, courts_admin = server.list_courts(c, {}, {}, {"id": 1, "role": "admin"})
            self.assertEqual([ct["id"] for ct in courts_admin], [1, 2])

            with self.assertRaises(server.HttpError) as ctx:
                server.court_detail(c, {}, {}, {"id": 2, "role": "user"}, 2)
            self.assertEqual(ctx.exception.code, 404)

            with self.assertRaises(server.HttpError) as ctx:
                server.create_booking(c, {}, {"court_id": 2, "date": "2030-05-21", "slot_ids": [2]}, {"id": 2, "role": "user"})
            self.assertEqual(ctx.exception.code, 403)

            # update_user cannot escalate role or student_status
            code, updated = server.update_user(
                c, {}, {"full_name": "SV Moi", "role": "admin", "student_status": "verified", "student_id": "2021600001"},
                {"id": 2, "role": "user"}, 2)
            self.assertEqual(code, 200)
            self.assertEqual(updated["full_name"], "SV Moi")
            self.assertFalse(updated["is_admin"])
            self.assertEqual(updated["student_status"], "unanswered")
            self.assertEqual(updated["discount_percent"], 0)
        finally:
            c.close()


if __name__ == "__main__":
    unittest.main()
