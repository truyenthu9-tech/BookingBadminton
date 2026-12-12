# -*- coding: utf-8 -*-
import os
import shutil
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")))
from server import server  # noqa: E402

VN_TZ = timezone(timedelta(hours=7))


class TestPartD(unittest.TestCase):
    def setUp(self):
        self.tmpdir = tempfile.mkdtemp(prefix="badminton_test_d_")
        self.db_path = os.path.join(self.tmpdir, "test.db")
        server.DB = self.db_path
        server.VNP_TMN_CODE = "TESTTMN"
        server.VNP_HASH_SECRET = "TESTSECRET1234567890"
        self.current_dt = datetime(2030, 5, 20, 10, 0, 0, tzinfo=VN_TZ)
        server._clock_fn = lambda: self.current_dt
        server.init_db(self.db_path, backup=False)

        c = server.conn(self.db_path)
        c.execute("UPDATE users SET phone='0900000002', phone_verified=1, student_status='declined' WHERE id=2")
        c.commit()
        c.close()

    def tearDown(self):
        server._clock_fn = None
        shutil.rmtree(self.tmpdir, ignore_errors=True)

    def _slot_id(self, c, start_time):
        return c.execute("SELECT id FROM slots WHERE court_id=1 AND start_time=?", (start_time,)).fetchone()["id"]

    def _signed_ipn(self, txn_ref, amount_x100, resp_code="00", txn_status="00"):
        params = {
            "vnp_TmnCode": server.VNP_TMN_CODE,
            "vnp_TxnRef": txn_ref,
            "vnp_Amount": str(amount_x100),
            "vnp_ResponseCode": resp_code,
            "vnp_TransactionStatus": txn_status,
            "vnp_TransactionNo": "12345678",
        }
        sig = server.vnpay_sign(params)
        q = {k: [v] for k, v in params.items()}
        q["vnp_SecureHash"] = [sig]
        return q

    def test_vnpay_ipn_success_idempotent_and_revenue(self):
        c = server.conn(self.db_path)
        try:
            sid = self._slot_id(c, "14:00")
            _, b = server.create_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": [sid], "payment_method": "vnpay"
            }, {"id": 2, "role": "user"})
            # Admin cannot manually approve unpaid VNPay booking
            with self.assertRaises(server.HttpError) as ctx:
                server.set_status("success")(c, {}, {}, {"id": 1, "role": "admin"}, b["id"])
            self.assertEqual(ctx.exception.code, 409)

            _, p = server.vnpay_create(c, {}, {"booking_id": b["id"]}, {"id": 2, "role": "user"})
            q = self._signed_ipn(p["txn_ref"], int(b["total_price"]) * 100)
            code1, r1 = server.vnpay_ipn(c, q, {}, None)
            self.assertEqual(code1, 200)
            self.assertEqual(r1["RspCode"], "00")

            # Duplicate IPN returns 02
            _, r2 = server.vnpay_ipn(c, q, {}, None)
            self.assertEqual(r2["RspCode"], "02")

            # Booking is now success + PAID and has QR token
            _, b_after = server.get_booking(c, {}, {}, {"id": 2, "role": "user"}, b["id"])
            self.assertEqual(b_after["status"], "success")
            self.assertEqual(b_after["payment_status"], "PAID")
            self.assertTrue(b_after["qr_code"].startswith("QR-"))

            # Revenue today equals total_price
            _, rev = server.admin_stats_revenue(c, {"period": ["week"]}, {}, {"id": 1, "role": "admin"})
            today_val = rev["items"][-1]["value"]
            self.assertEqual(today_val, b["total_price"])
        finally:
            c.close()

    def test_late_payment_marks_reconciliation_and_counter_collection(self):
        c = server.conn(self.db_path)
        try:
            # 1) Late VNPay payment after hold expires
            sid1 = self._slot_id(c, "15:00")
            _, b1 = server.create_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": [sid1], "payment_method": "vnpay"
            }, {"id": 2, "role": "user"})
            _, p1 = server.vnpay_create(c, {}, {"booking_id": b1["id"]}, {"id": 2, "role": "user"})
            self.current_dt = self.current_dt + timedelta(minutes=20)
            q = self._signed_ipn(p1["txn_ref"], int(b1["total_price"]) * 100)
            server.vnpay_ipn(c, q, {}, None)
            _, b1_after = server.get_booking(c, {}, {}, {"id": 1, "role": "admin"}, b1["id"])
            self.assertEqual(b1_after["status"], "expired")
            self.assertTrue(b1_after["needs_reconciliation"])

            # 2) At-court booking: approve does not add revenue; collect adds once
            sid2 = self._slot_id(c, "16:00")
            _, b2 = server.create_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": [sid2], "payment_method": "at_court"
            }, {"id": 2, "role": "user"})
            server.set_status("success")(c, {}, {}, {"id": 1, "role": "admin"}, b2["id"])
            _, rev_before = server.admin_stats_revenue(c, {"period": ["week"]}, {}, {"id": 1, "role": "admin"})
            self.assertEqual(rev_before["items"][-1]["value"], 0.0)

            server.admin_collect_at_court(c, {}, {}, {"id": 1, "role": "admin"}, b2["id"])
            _, rev_after = server.admin_stats_revenue(c, {"period": ["week"]}, {}, {"id": 1, "role": "admin"})
            self.assertEqual(rev_after["items"][-1]["value"], b2["total_price"])

            # Second collect rejected
            with self.assertRaises(server.HttpError) as ctx:
                server.admin_collect_at_court(c, {}, {}, {"id": 1, "role": "admin"}, b2["id"])
            self.assertEqual(ctx.exception.code, 409)
        finally:
            c.close()


if __name__ == "__main__":
    unittest.main()
