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


class TestPartE(unittest.TestCase):
    def setUp(self):
        self.tmpdir = tempfile.mkdtemp(prefix="badminton_test_e_")
        self.db_path = os.path.join(self.tmpdir, "test.db")
        server.DB = self.db_path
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

    def test_cancel_releases_slot_and_other_user_blocked(self):
        c = server.conn(self.db_path)
        try:
            sid = self._slot_id(c, "14:00")
            _, b = server.create_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": [sid], "payment_method": "at_court"
            }, {"id": 2, "role": "user"})
            # Another user cannot cancel
            with self.assertRaises(server.HttpError) as ctx:
                server.cancel_my_booking(c, {}, {"reason": "test"}, {"id": 999, "role": "user"}, b["id"])
            self.assertEqual(ctx.exception.code, 403)

            # Owner cancels unpaid pending booking -> cancelled immediately & slot freed
            code, b_after = server.cancel_my_booking(c, {}, {"reason": "ban dot xuat"}, {"id": 2, "role": "user"}, b["id"])
            self.assertEqual(code, 200)
            self.assertEqual(b_after["status"], "cancelled")
            self.assertNotIn(sid, server.booked_slot_ids(c, 1, "2030-05-20"))
        finally:
            c.close()

    def test_checkin_idempotent_unpaid_guard_and_lock_slot(self):
        c = server.conn(self.db_path)
        try:
            sid = self._slot_id(c, "15:00")
            _, b = server.create_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": [sid], "payment_method": "at_court"
            }, {"id": 2, "role": "user"})
            server.set_status("success")(c, {}, {}, {"id": 1, "role": "admin"}, b["id"])
            _, b_ok = server.get_booking(c, {}, {}, {"id": 1, "role": "admin"}, b["id"])
            qr = b_ok["qr_code"]
            self.assertTrue(qr.startswith("QR-"))

            # Unpaid check-in returns 402 asking to collect at counter first
            code_unpaid, res_unpaid = server.admin_checkin(c, {}, {"qr_token": qr}, {"id": 1, "role": "admin"})
            self.assertEqual(code_unpaid, 402)
            self.assertEqual(res_unpaid["amount_due"], b_ok["total_price"])

            # Collect then check-in
            server.admin_collect_at_court(c, {}, {}, {"id": 1, "role": "admin"}, b["id"])
            code1, ci1 = server.admin_checkin(c, {}, {"qr_token": qr}, {"id": 1, "role": "admin"})
            self.assertEqual(code1, 200)
            self.assertFalse(ci1["already_checked_in"])

            # Second scan reports already_checked_in=True
            code2, ci2 = server.admin_checkin(c, {}, {"qr_token": qr}, {"id": 1, "role": "admin"})
            self.assertEqual(code2, 200)
            self.assertTrue(ci2["already_checked_in"])

            # Cannot cancel after check-in
            with self.assertRaises(server.HttpError) as ctx:
                server.set_status("cancelled")(c, {}, {}, {"id": 1, "role": "admin"}, b["id"])
            self.assertEqual(ctx.exception.code, 409)

            # Admin locks another slot -> customer cannot book it
            sid2 = self._slot_id(c, "16:00")
            server.admin_lock_slot(c, {}, {"court_id": 1, "date": "2030-05-20", "slot_id": sid2, "reason": "Thi dau"}, {"id": 1, "role": "admin"})
            with self.assertRaises(server.HttpError) as ctx:
                server.create_booking(c, {}, {
                    "court_id": 1, "date": "2030-05-20", "slot_ids": [sid2], "payment_method": "at_court"
                }, {"id": 2, "role": "user"})
            self.assertEqual(ctx.exception.code, 409)

            # Admin walk-in booking does not apply discount and blocks customer
            sid3 = self._slot_id(c, "17:00")
            code_w, bw = server.admin_walkin_booking(c, {}, {
                "court_id": 1, "date": "2030-05-20", "slot_ids": [sid3],
                "guest_name": "Khach Vang Lai", "guest_phone": "0912345678", "paid_now": True
            }, {"id": 1, "role": "admin"})
            self.assertEqual(code_w, 201)
            self.assertEqual(bw["discount_percent"], 0)
            self.assertEqual(bw["guest_name"], "Khach Vang Lai")
        finally:
            c.close()


if __name__ == "__main__":
    unittest.main()
