# -*- coding: utf-8 -*-
import os
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")))
from server import server  # noqa: E402


class TestPartB(unittest.TestCase):
    def setUp(self):
        self.tmpdir = tempfile.mkdtemp(prefix="badminton_test_b_")
        self.db_path = os.path.join(self.tmpdir, "test.db")
        server.DB = self.db_path
        server._clock_fn = None
        server._google_verifier = None
        server.DEBUG_OTP = True
        server.init_db(self.db_path, backup=False)

    def tearDown(self):
        server._google_verifier = None
        server.DEBUG_OTP = False
        shutil.rmtree(self.tmpdir, ignore_errors=True)

    def test_register_without_student_id_and_student_prompt_flow(self):
        c = server.conn(self.db_path)
        try:
            _, otp_res = server.send_otp(c, {}, {"phone": "0987654321", "purpose": "register"}, None)
            code, u = server.register(c, {}, {
                "full_name": "Khach Ngoai",
                "phone": "0987654321",
                "otp": otp_res["debug_code"],
                "password": "password123"
            }, None)
            self.assertEqual(code, 201)
            self.assertTrue(u["token"])
            self.assertEqual(u["student_status"], "unanswered")
            self.assertEqual(u["discount_percent"], 0)

            # Choose No -> declined
            auth = {"id": u["id"], "role": "user", "token": u["token"]}
            code2, u2 = server.me_student(c, {}, {"is_student": False}, auth)
            self.assertEqual(code2, 200)
            self.assertEqual(u2["student_status"], "declined")

            # Later submit student_id with leading zero -> pending
            code3, u3 = server.me_student(c, {}, {"is_student": True, "student_id": "00123456"}, auth)
            self.assertEqual(code3, 200)
            self.assertEqual(u3["student_status"], "pending")
            self.assertEqual(u3["student_id"], "00123456")
            self.assertEqual(u3["discount_percent"], 0)

            # Admin approves
            admin_auth = {"id": 1, "role": "admin"}
            code4, u4 = server.admin_review_student(
                c, {}, {"action": "approve", "student_id": "00123456"}, admin_auth, u["id"])
            self.assertEqual(code4, 200)
            self.assertEqual(u4["student_status"], "verified")
            self.assertEqual(u4["discount_percent"], 15)
        finally:
            c.close()

    def test_google_auth_and_duplicate_student_id_block(self):
        c = server.conn(self.db_path)
        try:
            server._google_verifier = lambda tok: {
                "sub": "google-sub-1",
                "email": "sv1@gmail.com",
                "email_verified": True,
                "name": "Google User 1",
                "picture": "https://example.com/pic.jpg",
            }
            code, g1 = server.auth_google(c, {}, {"id_token": "fake-token"}, None)
            self.assertEqual(code, 201)
            self.assertFalse(g1["has_password"])
            self.assertFalse(g1["phone_verified"])
            self.assertEqual(g1["student_status"], "unanswered")

            # Password login blocked for Google user without password
            with self.assertRaises(server.HttpError) as ctx:
                server.login(c, {}, {"identifier": "sv1@gmail.com", "password": "any"}, None)
            self.assertEqual(ctx.exception.code, 401)

            # Existing email conflict must NOT auto-merge
            server._google_verifier = lambda tok: {
                "sub": "google-sub-conflict",
                "email": "a@haui.edu.vn",
                "email_verified": True,
                "name": "Conflict User",
            }
            with self.assertRaises(server.HttpError) as ctx:
                server.auth_google(c, {}, {"id_token": "fake-conflict"}, None)
            self.assertEqual(ctx.exception.code, 409)

            # Duplicate verified student_id blocked on admin approve
            g1_auth = {"id": g1["id"], "role": "user"}
            server.me_student(c, {}, {"is_student": True, "student_id": "2021609999"}, g1_auth)
            server.admin_review_student(c, {}, {"action": "approve"}, {"id": 1, "role": "admin"}, g1["id"])

            u2_auth = {"id": 2, "role": "user"}
            server.me_student(c, {}, {"is_student": True, "student_id": "2021609999"}, u2_auth)
            with self.assertRaises(server.HttpError) as ctx:
                server.admin_review_student(c, {}, {"action": "approve"}, {"id": 1, "role": "admin"}, 2)
            self.assertEqual(ctx.exception.code, 409)
        finally:
            c.close()

    def test_forgot_password_revokes_tokens(self):
        c = server.conn(self.db_path)
        try:
            _, otp1 = server.send_otp(c, {}, {"phone": "0911222333", "purpose": "register"}, None)
            _, u = server.register(c, {}, {
                "full_name": "Test Reset",
                "phone": "0911222333",
                "otp": otp1["debug_code"],
                "password": "oldpassword"
            }, None)
            old_token = u["token"]
            _, otp2 = server.send_otp(c, {}, {"phone": "0911222333", "purpose": "reset_password"}, None)
            code, _ = server.auth_forgot_password(c, {}, {
                "phone": "0911222333",
                "otp": otp2["debug_code"],
                "new_password": "newpassword123"
            }, None)
            self.assertEqual(code, 200)
            # Old token must be revoked
            row = c.execute("SELECT 1 FROM tokens WHERE token=?", (old_token,)).fetchone()
            self.assertIsNone(row)
            # New password works
            code_l, _ = server.login(c, {}, {"identifier": "0911222333", "password": "newpassword123"}, None)
            self.assertEqual(code_l, 200)
        finally:
            c.close()


if __name__ == "__main__":
    unittest.main()
