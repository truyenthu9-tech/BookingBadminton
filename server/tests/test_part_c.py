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


class TestPartC(unittest.TestCase):
    def setUp(self):
        self.tmpdir = tempfile.mkdtemp(prefix="badminton_test_c_")
        self.db_path = os.path.join(self.tmpdir, "test.db")
        server.DB = self.db_path
        self.current_dt = datetime(2030, 5, 20, 10, 0, 0, tzinfo=VN_TZ)
        server._clock_fn = lambda: self.current_dt
        server.init_db(self.db_path, backup=False)

        c = server.conn(self.db_path)
        c.execute("UPDATE courts SET price_per_hour=90000 WHERE id=1")
        # User 2: regular verified phone
        c.execute("UPDATE users SET phone='0900000002', phone_verified=1, student_status='declined' WHERE id=2")
        # User 3: verified student
        c.execute(
            "INSERT INTO users(full_name,phone,phone_verified,password,role,student_id,student_status) "
            "VALUES('SV 3','0900000003',1,?,'user','2021600003','verified')",
            (server.hash_password("123456"),))
        c.commit()
        c.close()

    def tearDown(self):
        server._clock_fn = None
        shutil.rmtree(self.tmpdir, ignore_errors=True)

    def _slot_ids(self, c, times):
        out = []
        for t in times:
            r = c.execute("SELECT id FROM slots WHERE court_id=1 AND start_time=?", (t,)).fetchone()
            out.append(r["id"])
        return out

    def test_quote_and_student_15_percent_discount(self):
        c = server.conn(self.db_path)
        try:
            sids = self._slot_ids(c, ["14:00", "15:00"])
            # Regular customer: 2 * 90000 = 180000
            code, q_reg = server.quote_booking(
                c, {}, {"court_id": 1, "date": "2030-05-20", "slot_ids": sids}, {"id": 2, "role": "user"})
            self.assertEqual(code, 200)
            self.assertEqual(q_reg["subtotal"], 180000)
            self.assertEqual(q_reg["discount_percent"], 0)
            self.assertEqual(q_reg["total_price"], 180000)

            # Verified student: 180000 - 27000 = 153000
            code, q_sv = server.quote_booking(
                c, {}, {"court_id": 1, "date": "2030-05-20", "slot_ids": sids}, {"id": 3, "role": "user"})
            self.assertEqual(code, 200)
            self.assertEqual(q_sv["subtotal"], 180000)
            self.assertEqual(q_sv["discount_percent"], 15)
            self.assertEqual(q_sv["discount_amount"], 27000)
            self.assertEqual(q_sv["total_price"], 153000)

            # Non-contiguous slots rejected
            gap_sids = self._slot_ids(c, ["14:00", "16:00"])
            with self.assertRaises(server.HttpError) as ctx:
                server.quote_booking(c, {}, {"court_id": 1, "date": "2030-05-20", "slot_ids": gap_sids}, {"id": 2, "role": "user"})
            self.assertEqual(ctx.exception.code, 400)

            # Past slot rejected (current time is 10:00)
            past_sids = self._slot_ids(c, ["09:00"])
            with self.assertRaises(server.HttpError) as ctx:
                server.quote_booking(c, {}, {"court_id": 1, "date": "2030-05-20", "slot_ids": past_sids}, {"id": 2, "role": "user"})
            self.assertEqual(ctx.exception.code, 400)
        finally:
            c.close()

    def test_price_change_conflict_idempotency_and_hold_expiry(self):
        c = server.conn(self.db_path)
        try:
            sids = self._slot_ids(c, ["14:00", "15:00"])
            # Price mismatch returns 409 with new quote
            code, res = server.create_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": sids,
                "payment_method": "vnpay", "expected_total_price": 180000
            }, {"id": 3, "role": "user"})
            self.assertEqual(code, 409)
            self.assertEqual(res["quote"]["total_price"], 153000)

            # Create booking with client_request_id
            code, b1 = server.create_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": sids,
                "payment_method": "vnpay", "expected_total_price": 153000,
                "client_request_id": "req-abc-1"
            }, {"id": 3, "role": "user"})
            self.assertEqual(code, 201)
            self.assertEqual(b1["total_price"], 153000)
            c.commit()

            # Retry same client_request_id returns same booking
            code_r, b_retry = server.create_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": sids,
                "payment_method": "vnpay", "client_request_id": "req-abc-1"
            }, {"id": 3, "role": "user"})
            self.assertEqual(code_r, 200)
            self.assertEqual(b_retry["id"], b1["id"])

            # Another user cannot book the same slot
            with self.assertRaises(server.HttpError) as ctx:
                server.create_booking(c, {}, {
                    "court_id": 1, "date": "2030-05-20", "slot_ids": [sids[0]],
                    "payment_method": "at_court"
                }, {"id": 2, "role": "user"})
            self.assertEqual(ctx.exception.code, 409)

            # Advance clock 16 minutes -> vnpay hold (15 min) expires and releases slots
            self.current_dt = self.current_dt + timedelta(minutes=16)
            code2, b2 = server.create_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": [sids[0]],
                "payment_method": "at_court"
            }, {"id": 2, "role": "user"})
            self.assertEqual(code2, 201)
            old_status = c.execute("SELECT status FROM bookings WHERE id=?", (b1["id"],)).fetchone()["status"]
            self.assertEqual(old_status, "expired")
        finally:
            c.close()


if __name__ == "__main__":
    unittest.main()
