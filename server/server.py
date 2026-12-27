# -*- coding: utf-8 -*-
"""
Backend cho app đặt sân cầu lông (khớp BadmintonApiService).
Chỉ dùng thư viện chuẩn của Python 3.8+, database là file badminton.db (SQLite)
nằm cùng thư mục với file này (server/).
Chạy:  python server.py      (mặc định cổng 8000)

Bảo mật:
- Mật khẩu băm PBKDF2 (tài khoản cũ để plaintext sẽ tự nâng cấp khi đăng nhập).
- Đăng nhập trả về token; endpoint yêu cầu token qua header "Authorization: Bearer <token>".
- Endpoint admin yêu cầu tài khoản có role = admin.
"""
import base64, csv, hashlib, hmac, io, json, os, random, re, secrets, shutil, sqlite3, sys, threading, time, unicodedata, urllib.request
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs, urlencode, quote_plus

# Tránh lỗi UnicodeEncodeError khi console Windows dùng codepage cp1252
if hasattr(sys.stdout, "reconfigure"):
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except Exception:
        pass

DB = os.path.join(os.path.dirname(os.path.abspath(__file__)), "badminton.db")
AVATAR_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "avatars")
HOST = os.environ.get("HOST", "0.0.0.0")
PORT = int(os.environ.get("PORT", 8000))
LOCK = threading.Lock()

# ---------- Cấu hình OTP / SMS ----------
# Để gửi SMS thật bằng Twilio, đặt 3 biến môi trường:
#   TWILIO_SID / TWILIO_TOKEN / TWILIO_FROM
# Nếu chưa đặt, server sẽ ghi mã OTP ra console. DEBUG_OTP=1 sẽ trả thêm mã
# trong response (khóa "debug_code") - CHỈ dùng khi phát triển, mặc định tắt.
DEBUG_OTP = int(os.environ.get("DEBUG_OTP", "0")) == 1
OTP_TTL = 120            # mã OTP có hiệu lực 2 phút
OTP_RESEND = 10          # mỗi số chỉ được gửi lại sau 10 giây
OTP_MAX_ATTEMPTS = 5     # tối đa 5 lần nhập sai
TOKEN_TTL = 30 * 24 * 3600  # token sống 30 ngày

# ---------- Cấu hình VNPay (SANDBOX) ----------
# BẮT BUỘC đặt 2 biến môi trường này trước khi chạy (không ghi vào code):
#   VNP_TMN_CODE   (Mã website / Terminal ID)
#   VNP_HASH_SECRET (Chuỗi bí mật tạo checksum)
# Tùy chọn: VNP_RETURN_URL (mặc định tự sinh từ Host header của request).
VNP_URL = "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html"
VNP_TMN_CODE = os.environ.get("VNP_TMN_CODE", "")
VNP_HASH_SECRET = os.environ.get("VNP_HASH_SECRET", "")
VNP_RETURN_URL = os.environ.get("VNP_RETURN_URL", "")
VNP_EXPIRE_MINUTES = 15  # link thanh toán hết hạn sau 15 phút


def conn(db_path=None):
    c = sqlite3.connect(db_path or DB)
    c.row_factory = sqlite3.Row
    c.execute("PRAGMA foreign_keys = ON")
    return c


TARGET_SCHEMA_VERSION = 2

# Đồng hồ có thể giả lập khi chạy unit test (trả về datetime theo GMT+7)
_clock_fn = None


def vn_now():
    """Giờ Việt Nam GMT+7, không có giờ mùa hè."""
    if _clock_fn is not None:
        return _clock_fn()
    return datetime.now(timezone(timedelta(hours=7)))


def now_ts():
    return vn_now().timestamp()


def normalize_phone(phone):
    if not phone:
        return ""
    s = re.sub(r"[\s\-\.\(\)]", "", str(phone).strip())
    if s.startswith("+84"):
        s = "0" + s[3:]
    elif s.startswith("84") and len(s) >= 11:
        s = "0" + s[2:]
    return s


def normalize_student_id(sid):
    if sid is None:
        return ""
    return re.sub(r"\s+", "", str(sid).strip())


def backup_db_file(db_path):
    if not db_path or db_path == ":memory:" or not os.path.isfile(db_path):
        return None
    ts = datetime.now().strftime("%Y%m%d_%H%M%S")
    bak_path = "%s.bak.%s" % (db_path, ts)
    src = sqlite3.connect(db_path)
    dst = sqlite3.connect(bak_path)
    try:
        src.backup(dst)
    finally:
        dst.close()
        src.close()
    return bak_path


def _migrate_to_v1(c):
    # Tạo các bảng cơ bản nếu là DB mới tinh
    c.executescript("""
    CREATE TABLE IF NOT EXISTS users(
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        legacy_login TEXT UNIQUE,
        student_id TEXT,
        full_name TEXT NOT NULL,
        email TEXT DEFAULT '',
        phone TEXT DEFAULT '',
        phone_verified INTEGER NOT NULL DEFAULT 0,
        avatar TEXT DEFAULT '',
        password TEXT,
        role TEXT DEFAULT 'user',
        google_sub TEXT UNIQUE,
        student_status TEXT NOT NULL DEFAULT 'unanswered',
        student_verified_at TEXT,
        student_verified_by INTEGER,
        student_valid_until TEXT,
        student_reject_reason TEXT DEFAULT '',
        created_at TEXT);
    CREATE TABLE IF NOT EXISTS tokens(
        token TEXT PRIMARY KEY,
        user_id INTEGER NOT NULL,
        expires_at REAL NOT NULL);
    CREATE TABLE IF NOT EXISTS otp_codes(
        phone TEXT NOT NULL,
        purpose TEXT NOT NULL DEFAULT 'register',
        code TEXT NOT NULL,
        expires_at REAL NOT NULL,
        sent_at REAL NOT NULL DEFAULT 0,
        attempts INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (phone, purpose));
    CREATE TABLE IF NOT EXISTS courts(
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        name TEXT NOT NULL, location TEXT DEFAULT '',
        price_per_hour REAL DEFAULT 0, description TEXT DEFAULT '',
        image_url TEXT DEFAULT '', hidden INTEGER DEFAULT 0);
    CREATE TABLE IF NOT EXISTS slots(
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        court_id INTEGER NOT NULL, start_time TEXT NOT NULL, end_time TEXT NOT NULL);
    CREATE TABLE IF NOT EXISTS bookings(
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        booking_code TEXT, user_id INTEGER, court_id INTEGER, court_name TEXT,
        date TEXT, slot_ids TEXT, slots_text TEXT, start_time TEXT, end_time TEXT,
        total_price REAL, status TEXT DEFAULT 'pending', qr_code TEXT, valid_until TEXT,
        created_at TEXT, payment_status TEXT DEFAULT 'UNPAID');
    CREATE TABLE IF NOT EXISTS payments(
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        booking_id INTEGER NOT NULL,
        txn_ref TEXT UNIQUE NOT NULL,
        amount INTEGER NOT NULL,
        status TEXT DEFAULT 'PENDING',
        vnp_transaction_no TEXT DEFAULT '',
        vnp_response_code TEXT DEFAULT '',
        created_at TEXT,
        paid_at TEXT);
    CREATE TABLE IF NOT EXISTS posts(
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        user_id INTEGER, author TEXT, content TEXT, created_at TEXT);
    """)

    # Nếu là DB cũ (users chưa có cột legacy_login), tạo lại bảng users an toàn
    user_cols = [r["name"] for r in c.execute("PRAGMA table_info(users)")]
    if "legacy_login" not in user_cols:
        old_rows = c.execute("SELECT * FROM users ORDER BY id").fetchall()
        old_count = len(old_rows)
        old_ids = [r["id"] for r in old_rows]
        c.execute("ALTER TABLE users RENAME TO users_old_v0")
        c.execute("""
        CREATE TABLE users(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            legacy_login TEXT UNIQUE,
            student_id TEXT,
            full_name TEXT NOT NULL,
            email TEXT DEFAULT '',
            phone TEXT DEFAULT '',
            phone_verified INTEGER NOT NULL DEFAULT 0,
            avatar TEXT DEFAULT '',
            password TEXT,
            role TEXT DEFAULT 'user',
            google_sub TEXT UNIQUE,
            student_status TEXT NOT NULL DEFAULT 'unanswered',
            student_verified_at TEXT,
            student_verified_by INTEGER,
            student_valid_until TEXT,
            student_reject_reason TEXT DEFAULT '',
            created_at TEXT)
        """)
        for r in old_rows:
            old_sid = col(r, "student_id", "")
            old_phone = normalize_phone(col(r, "phone", ""))
            old_role = col(r, "role", "user") or "user"
            st_status = "declined" if old_role == "admin" else "unanswered"
            c.execute(
                "INSERT INTO users(id, legacy_login, student_id, full_name, email, phone, "
                "phone_verified, avatar, password, role, google_sub, student_status, created_at) "
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                (r["id"], old_sid or None, None, col(r, "full_name", ""),
                 col(r, "email", ""), old_phone, 1 if old_phone else 0,
                 col(r, "avatar", ""), col(r, "password", None), old_role,
                 None, st_status, now()))
        new_rows = c.execute("SELECT id FROM users ORDER BY id").fetchall()
        if len(new_rows) != old_count or [r["id"] for r in new_rows] != old_ids:
            raise RuntimeError("Migration users thất bại: lệch số dòng hoặc ID")
        c.execute("DROP TABLE users_old_v0")

    # Nâng cấp bảng otp_codes nếu thiếu cột purpose (không xóa OTP còn hạn)
    otp_cols = [r["name"] for r in c.execute("PRAGMA table_info(otp_codes)")]
    if "purpose" not in otp_cols:
        now_t = now_ts()
        valid_otps = c.execute(
            "SELECT phone, code, expires_at, sent_at, attempts FROM otp_codes WHERE expires_at > ?",
            (now_t,)).fetchall()
        c.execute("DROP TABLE otp_codes")
        c.execute("""
        CREATE TABLE otp_codes(
            phone TEXT NOT NULL,
            purpose TEXT NOT NULL DEFAULT 'register',
            code TEXT NOT NULL,
            expires_at REAL NOT NULL,
            sent_at REAL NOT NULL DEFAULT 0,
            attempts INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY (phone, purpose))
        """)
        for o in valid_otps:
            c.execute(
                "INSERT OR IGNORE INTO otp_codes(phone, purpose, code, expires_at, sent_at, attempts) "
                "VALUES(?,?,?,?,?,?)",
                (normalize_phone(o["phone"]), "register", o["code"],
                 o["expires_at"], o["sent_at"], o["attempts"]))

    # Đảm bảo bookings có cột payment_status
    cols_b = [r["name"] for r in c.execute("PRAGMA table_info(bookings)")]
    if "payment_status" not in cols_b:
        c.execute("ALTER TABLE bookings ADD COLUMN payment_status TEXT DEFAULT 'UNPAID'")

    # Chỉ mục duy nhất có điều kiện cho MSSV đã duyệt
    c.execute("""
    CREATE UNIQUE INDEX IF NOT EXISTS idx_users_student_verified
    ON users(student_id)
    WHERE student_status = 'verified' AND student_id IS NOT NULL AND student_id != ''
    """)

    # Kiểm tra trùng SĐT sau chuẩn hóa trước khi tạo chỉ mục duy nhất
    conflicts = c.execute("""
    SELECT phone, COUNT(*) AS cnt FROM users
    WHERE phone_verified = 1 AND phone IS NOT NULL AND phone != ''
    GROUP BY phone HAVING cnt > 1
    """).fetchall()
    if conflicts:
        print("[MIGRATION] CẢNH BÁO: Phát hiện SĐT trùng lặp, bỏ qua tạo chỉ mục duy nhất phone:",
              [(r["phone"], r["cnt"]) for r in conflicts])
    else:
        c.execute("""
        CREATE UNIQUE INDEX IF NOT EXISTS idx_users_phone_verified
        ON users(phone)
        WHERE phone_verified = 1 AND phone IS NOT NULL AND phone != ''
        """)


def _migrate_to_v2(c):
    cols_b = [r["name"] for r in c.execute("PRAGMA table_info(bookings)")]
    add_cols = [
        ("subtotal", "INTEGER DEFAULT 0"),
        ("discount_percent", "INTEGER DEFAULT 0"),
        ("discount_amount", "INTEGER DEFAULT 0"),
        ("payment_method", "TEXT DEFAULT 'at_court'"),
        ("hold_expires_at", "REAL"),
        ("client_request_id", "TEXT"),
        ("qr_token", "TEXT"),
        ("checked_in_at", "TEXT"),
        ("checked_in_by", "INTEGER"),
        ("paid_at", "TEXT"),
        ("paid_by", "INTEGER"),
        ("paid_amount", "INTEGER DEFAULT 0"),
        ("cancel_requested", "INTEGER DEFAULT 0"),
        ("cancel_reason", "TEXT DEFAULT ''"),
        ("needs_reconciliation", "INTEGER DEFAULT 0"),
        ("reconcile_note", "TEXT DEFAULT ''"),
        ("guest_name", "TEXT DEFAULT ''"),
        ("guest_phone", "TEXT DEFAULT ''"),
    ]
    for name, ddl in add_cols:
        if name not in cols_b:
            c.execute("ALTER TABLE bookings ADD COLUMN %s %s" % (name, ddl))

    c.execute("""
    UPDATE bookings
    SET subtotal = CAST(ROUND(COALESCE(total_price, 0)) AS INTEGER)
    WHERE COALESCE(subtotal, 0) = 0 AND COALESCE(total_price, 0) > 0
    """)

    c.executescript("""
    CREATE TABLE IF NOT EXISTS active_booking_slots(
        court_id INTEGER NOT NULL,
        date TEXT NOT NULL,
        slot_id INTEGER NOT NULL,
        booking_id INTEGER NOT NULL,
        PRIMARY KEY (court_id, date, slot_id));
    CREATE TABLE IF NOT EXISTS court_slot_blocks(
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        court_id INTEGER NOT NULL,
        date TEXT NOT NULL,
        slot_id INTEGER NOT NULL,
        reason TEXT DEFAULT '',
        created_by INTEGER,
        created_at TEXT,
        UNIQUE(court_id, date, slot_id));
    CREATE UNIQUE INDEX IF NOT EXISTS idx_bookings_client_req
        ON bookings(user_id, client_request_id)
        WHERE client_request_id IS NOT NULL AND client_request_id != '';
    """)

    # Khôi phục active_booking_slots từ các đơn đang chiếm sân
    active_rows = c.execute(
        "SELECT id, court_id, date, slot_ids FROM bookings "
        "WHERE status NOT IN ('cancelled','expired')"
    ).fetchall()
    for r in active_rows:
        try:
            sids = json.loads(r["slot_ids"] or "[]")
        except Exception:
            sids = []
        for sid in sids:
            try:
                c.execute(
                    "INSERT INTO active_booking_slots(court_id, date, slot_id, booking_id) VALUES(?,?,?,?)",
                    (r["court_id"], r["date"], int(sid), r["id"]))
            except sqlite3.IntegrityError:
                print("[MIGRATION] CẢNH BÁO: Xung đột ca cũ booking=%s court=%s date=%s slot=%s"
                      % (r["id"], r["court_id"], r["date"], sid))


def init_db(db_path=None, backup=True):
    target = db_path or DB
    c = conn(target)
    try:
        ver = c.execute("PRAGMA user_version").fetchone()[0]
        if ver < TARGET_SCHEMA_VERSION:
            if backup and os.path.isfile(target) and os.path.getsize(target) > 0:
                c.close()
                backup_db_file(target)
                c = conn(target)
            c.execute("BEGIN IMMEDIATE")
            if ver < 1:
                _migrate_to_v1(c)
                c.execute("PRAGMA user_version = 1")
            if ver < 2:
                _migrate_to_v2(c)
                c.execute("PRAGMA user_version = 2")
            c.commit()

        # Dọn OTP đã hết hạn theo thời gian (không DROP TABLE)
        c.execute("DELETE FROM otp_codes WHERE expires_at < ?", (now_ts(),))

        if c.execute("SELECT COUNT(*) FROM users").fetchone()[0] == 0:
            c.execute(
                "INSERT INTO users(legacy_login,student_id,full_name,email,phone,phone_verified,"
                "password,role,student_status,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                ("admin", None, "Quản trị viên", "admin@haui.edu.vn", "", 0,
                 hash_password("admin123"), "admin", "declined", now()))
            c.execute(
                "INSERT INTO users(legacy_login,student_id,full_name,email,phone,phone_verified,"
                "password,role,student_status,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                ("2021600001", None, "Nguyễn Văn A", "a@haui.edu.vn", "", 0,
                 hash_password("123456"), "user", "unanswered", now()))
        if c.execute("SELECT COUNT(*) FROM courts").fetchone()[0] == 0:
            courts = [("Sân 1", "Nhà thi đấu HaUI - Khu A", 80000, "Sân tiêu chuẩn, sàn gỗ, đèn LED"),
                      ("Sân 2", "Nhà thi đấu HaUI - Khu A", 80000, "Sân tiêu chuẩn, có điều hòa"),
                      ("Sân 3", "Nhà thi đấu HaUI - Khu B", 100000, "Sân VIP, sàn PU chuyên dụng"),
                      ("Sân 4", "Nhà thi đấu HaUI - Khu B", 100000, "Sân VIP, có khán đài nhỏ")]
            for name, loc, price, desc in courts:
                cur = c.execute("INSERT INTO courts(name,location,price_per_hour,description) VALUES(?,?,?,?)",
                                (name, loc, price, desc))
                for h in range(6, 22):  # 06:00 -> 22:00, mỗi ca 1 giờ
                    c.execute("INSERT INTO slots(court_id,start_time,end_time) VALUES(?,?,?)",
                              (cur.lastrowid, "%02d:00" % h, "%02d:00" % (h + 1)))
        c.commit()
    except Exception:
        c.rollback()
        raise
    finally:
        c.close()


# ---------------- helpers ----------------
def now():
    return vn_now().strftime("%Y-%m-%d %H:%M:%S")


def hash_password(pw):
    salt = secrets.token_hex(16)
    digest = hashlib.pbkdf2_hmac("sha256", pw.encode("utf-8"), bytes.fromhex(salt), 120_000).hex()
    return "pbkdf2_sha256$120000$%s$%s" % (salt, digest)


def verify_password(pw, stored):
    """Trả về (đúng/sai, có cần nâng cấp từ plaintext hay không)."""
    if not stored:
        return False, False
    if stored.startswith("pbkdf2_sha256$"):
        try:
            _, iters, salt, digest = stored.split("$")
            calc = hashlib.pbkdf2_hmac("sha256", pw.encode("utf-8"),
                                       bytes.fromhex(salt), int(iters)).hex()
            return hmac.compare_digest(calc, digest), False
        except Exception:
            return False, False
    return hmac.compare_digest(pw, stored), True  # mật khẩu cũ còn để plaintext


def issue_token(c, uid):
    tok = secrets.token_hex(24)
    c.execute("INSERT INTO tokens(token,user_id,expires_at) VALUES(?,?,?)",
              (tok, uid, now_ts() + TOKEN_TTL))
    return tok


def expire_stale(c):
    """Chỉ hết hạn đơn chờ chưa trả tiền khi đến hạn giữ và giải phóng active_booking_slots."""
    now_t = now_ts()
    now_dt = vn_now().replace(tzinfo=None)
    rows = c.execute(
        "SELECT id, valid_until, hold_expires_at, payment_status FROM bookings WHERE status='pending'"
    ).fetchall()
    for r in rows:
        if (col(r, "payment_status", "UNPAID") or "").upper() == "PAID":
            continue
        hold_exp = col(r, "hold_expires_at", None)
        expired = False
        if hold_exp is not None:
            expired = float(hold_exp) < now_t
        else:
            try:
                t = datetime.strptime(r["valid_until"] or "", "%H:%M %Y-%m-%d")
                expired = t < now_dt
            except ValueError:
                expired = False
        if expired:
            c.execute("UPDATE bookings SET status='expired' WHERE id=?", (r["id"],))
            c.execute("DELETE FROM active_booking_slots WHERE booking_id=?", (r["id"],))


def booked_slot_ids(c, court_id, date):
    ids = set()
    for r in c.execute("SELECT slot_id FROM active_booking_slots WHERE court_id=? AND date=?", (court_id, date)):
        ids.add(r["slot_id"])
    return ids


def locked_slot_ids(c, court_id, date):
    ids = set()
    for r in c.execute("SELECT slot_id FROM court_slot_blocks WHERE court_id=? AND date=?", (court_id, date)):
        ids.add(r["slot_id"])
    return ids


def validate_iso_date(date_str):
    if not date_str or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", str(date_str)):
        raise HttpError(400, "Ngày đặt không đúng định dạng YYYY-MM-DD")
    try:
        datetime.strptime(date_str, "%Y-%m-%d")
    except ValueError:
        raise HttpError(400, "Ngày đặt không hợp lệ")
    return date_str


def slot_start_dt(date_str, start_time):
    dt = datetime.strptime("%s %s" % (date_str, start_time), "%Y-%m-%d %H:%M")
    return dt.replace(tzinfo=timezone(timedelta(hours=7)))


def is_slot_past(date_str, start_time):
    try:
        return slot_start_dt(date_str, start_time) <= vn_now()
    except ValueError:
        return True


def court_json(c, r, date=None):
    d = {"id": r["id"], "name": r["name"], "location": r["location"],
         "price_per_hour": r["price_per_hour"], "description": r["description"],
         "image_url": r["image_url"], "hidden": bool(r["hidden"])}
    total = c.execute("SELECT COUNT(*) FROM slots WHERE court_id=?", (r["id"],)).fetchone()[0]
    used = len(booked_slot_ids(c, r["id"], date)) if date else 0
    d["status"] = "booked" if total and used >= total else "available"
    return d


def booking_json(r):
    total = int(round(r["total_price"] or 0))
    subtotal = int(col(r, "subtotal", 0) or total)
    disc_pct = int(col(r, "discount_percent", 0) or 0)
    disc_amt = int(col(r, "discount_amount", 0) or 0)
    status = r["status"]
    qr_tok = col(r, "qr_token", "") or ""
    # Chỉ trả QR hợp lệ cho vé đã xác nhận
    qr_val = (qr_tok or r["qr_code"] or "") if status == "success" else ""
    return {"id": r["id"], "booking_code": r["booking_code"], "user_id": r["user_id"],
            "court_id": r["court_id"], "court_name": r["court_name"], "date": r["date"],
            "slot_ids": json.loads(r["slot_ids"] or "[]"), "slots_text": r["slots_text"],
            "start_time": r["start_time"], "end_time": r["end_time"],
            "subtotal": subtotal, "discount_percent": disc_pct,
            "discount_amount": disc_amt, "total_price": total,
            "payment_method": col(r, "payment_method", "at_court"),
            "hold_expires_at": col(r, "hold_expires_at", None),
            "status": status,
            "payment_status": col(r, "payment_status", "UNPAID"),
            "qr_code": qr_val, "valid_until": r["valid_until"],
            "checked_in_at": col(r, "checked_in_at", ""),
            "paid_at": col(r, "paid_at", ""),
            "cancel_requested": bool(col(r, "cancel_requested", 0)),
            "cancel_reason": col(r, "cancel_reason", ""),
            "needs_reconciliation": bool(col(r, "needs_reconciliation", 0)),
            "guest_name": col(r, "guest_name", ""),
            "guest_phone": col(r, "guest_phone", "")}


def col(r, name, default=""):
    try:
        v = r[name]
        return default if v is None else v
    except (IndexError, KeyError):
        return default


def avatar_payload(avatar):
    """avatar trong DB có thể là: rỗng | data URI (DB cũ) | đường dẫn file (mới).
    Trả về (base64 cho app hiển thị, avatar_url)."""
    if not avatar:
        return "", ""
    if avatar.startswith("data:"):
        return avatar, avatar
    if avatar.startswith("/api/uploads/"):
        fpath = os.path.join(AVATAR_DIR, os.path.basename(avatar))
        if os.path.isfile(fpath):
            try:
                with open(fpath, "rb") as f:
                    return "data:image/jpeg;base64," + base64.b64encode(f.read()).decode(), avatar
            except Exception:
                pass
        return "", avatar
    return avatar, avatar


def user_json(r):
    av_b64, av_url = avatar_payload(col(r, "avatar"))
    sid = col(r, "student_id") or ""
    legacy = col(r, "legacy_login") or ""
    st_status = col(r, "student_status", "unanswered") or "unanswered"
    is_admin = r["role"] == "admin"
    return {"id": r["id"], "user_id": r["id"], "userId": r["id"],
            "legacy_login": legacy,
            "student_id": sid, "studentId": sid,
            "full_name": r["full_name"], "fullName": r["full_name"], "name": r["full_name"],
            "email": col(r, "email"), "phone": col(r, "phone"),
            "phone_verified": bool(col(r, "phone_verified", 0)),
            "has_password": bool(col(r, "password")),
            "google_linked": bool(col(r, "google_sub")),
            "student_status": st_status,
            "student_reject_reason": col(r, "student_reject_reason", ""),
            "student_verified_at": col(r, "student_verified_at", ""),
            "student_valid_until": col(r, "student_valid_until", ""),
            "discount_percent": 15 if (st_status == "verified" and not is_admin) else 0,
            "avatar": av_b64, "avatar_url": av_url,
            "role": r["role"], "is_admin": is_admin, "isAdmin": is_admin}


def pick(d, *keys, default=""):
    for k in keys:
        if d.get(k) not in (None, ""):
            return d[k]
    return default


class HttpError(Exception):
    def __init__(self, code, msg):
        self.code, self.msg = code, msg


# ---------------- OTP / SMS ----------------
def send_sms(phone, code):
    sid = os.environ.get("TWILIO_SID", "")
    token = os.environ.get("TWILIO_TOKEN", "")
    frm = os.environ.get("TWILIO_FROM", "")
    if sid and token and frm:
        try:
            data = urlencode({"To": phone, "From": frm,
                              "Body": "Ma OTP dat san cau long cua ban: %s (hieu luc 2 phut)" % code}).encode()
            req = urllib.request.Request(
                "https://api.twilio.com/2010-04-01/Accounts/%s/Messages.json" % sid,
                data=data, method="POST")
            auth = base64.b64encode(("%s:%s" % (sid, token)).encode()).decode()
            req.add_header("Authorization", "Basic " + auth)
            req.add_header("Content-Type", "application/x-www-form-urlencoded")
            urllib.request.urlopen(req, timeout=10).read()
            print("[SMS] Đã gửi SMS tới %s" % phone)
            return True
        except Exception as e:  # noqa
            print("[SMS] Gửi SMS thất bại:", e)
            return False
    print("[OTP] Gửi mã OTP tới %s: %s" % (phone, code))
    return False


def verify_otp(c, phone, code, purpose="register"):
    phone = normalize_phone(phone)
    # Ghi chú: các thay đổi ở đây phải commit ngay, vì nếu register thất bại
    # sau đó, transaction sẽ bị rollback và số lần sai sẽ không được tính.
    r = c.execute("SELECT code, expires_at, attempts FROM otp_codes WHERE phone=? AND purpose=?",
                  (phone, purpose)).fetchone()
    if not r:
        raise HttpError(400, "Chưa gửi mã OTP cho số điện thoại này")
    if r["expires_at"] < now_ts():
        c.execute("DELETE FROM otp_codes WHERE phone=? AND purpose=?", (phone, purpose))
        c.commit()
        raise HttpError(400, "Mã OTP đã hết hạn, vui lòng gửi lại")
    if str(code).strip() != r["code"]:
        attempts = (r["attempts"] or 0) + 1
        if attempts >= OTP_MAX_ATTEMPTS:
            c.execute("DELETE FROM otp_codes WHERE phone=? AND purpose=?", (phone, purpose))
            c.commit()
            raise HttpError(400, "Sai mã OTP quá %d lần, vui lòng gửi mã mới" % OTP_MAX_ATTEMPTS)
        c.execute("UPDATE otp_codes SET attempts=? WHERE phone=? AND purpose=?", (attempts, phone, purpose))
        c.commit()
        raise HttpError(400, "Mã OTP không đúng (còn %d lần thử)" % (OTP_MAX_ATTEMPTS - attempts))
    c.execute("DELETE FROM otp_codes WHERE phone=? AND purpose=?", (phone, purpose))
    c.commit()


def send_otp(c, q, body, auth):
    phone = normalize_phone(pick(body, "phone", "phone_number", "mobile", "tel", "sdt"))
    purpose = str(body.get("purpose") or "register").strip().lower()
    if purpose not in ("register", "reset_password", "verify_phone", "change_phone"):
        raise HttpError(400, "Mục đích OTP không hợp lệ")
    if not re.fullmatch(r"\+?\d{9,15}", phone):
        raise HttpError(400, "Số điện thoại không hợp lệ")
    now_t = now_ts()
    existing = c.execute("SELECT sent_at FROM otp_codes WHERE phone=? AND purpose=?",
                         (phone, purpose)).fetchone()
    if existing and existing["sent_at"] and now_t - existing["sent_at"] < OTP_RESEND:
        wait = int(OTP_RESEND - (now_t - existing["sent_at"])) + 1
        raise HttpError(429, "Vui lòng đợi %d giây rồi gửi lại" % wait)
    code = "%06d" % random.randint(0, 999999)
    expires = now_t + OTP_TTL
    c.execute("INSERT INTO otp_codes(phone,purpose,code,expires_at,sent_at,attempts) VALUES(?,?,?,?,?,0) "
              "ON CONFLICT(phone,purpose) DO UPDATE SET code=excluded.code, expires_at=excluded.expires_at, "
              "sent_at=excluded.sent_at, attempts=0",
              (phone, purpose, code, expires, now_t))
    sent = send_sms(phone, code)
    resp = {"message": "Đã gửi mã OTP", "phone": phone, "purpose": purpose, "expires_in": OTP_TTL, "sent": sent}
    if DEBUG_OTP and not sent:
        resp["debug_code"] = code
    return 200, resp


# ---------------- handlers ----------------
def login(c, q, body, auth):
    ident = str(pick(body, "identifier", "student_id", "studentId", "username", "code", "phone", "mssv")).strip()
    login_type = str(body.get("login_type") or "").strip().lower()  # optional: "phone" | "legacy"
    pw = str(pick(body, "password", "pass"))
    if not ident or not pw:
        raise HttpError(400, "Thiếu thông tin đăng nhập")
    norm_phone = normalize_phone(ident)
    r_phone = c.execute("SELECT * FROM users WHERE phone=? AND phone_verified=1", (norm_phone,)).fetchone() if norm_phone else None
    r_legacy = c.execute("SELECT * FROM users WHERE legacy_login=?", (ident,)).fetchone()
    if login_type == "phone":
        r = r_phone
    elif login_type == "legacy":
        r = r_legacy
    else:
        if r_phone and r_legacy and r_phone["id"] != r_legacy["id"]:
            raise HttpError(409, "Thông tin đăng nhập trùng cả SĐT và mã cũ, vui lòng chọn phương thức đăng nhập")
        r = r_phone or r_legacy
    if not r:
        raise HttpError(401, "Sai thông tin đăng nhập hoặc mật khẩu")
    if not col(r, "password"):
        raise HttpError(401, "Tài khoản này chưa thiết lập mật khẩu, vui lòng đăng nhập bằng Google")
    ok, upgrade = verify_password(pw, r["password"])
    if not ok:
        raise HttpError(401, "Sai thông tin đăng nhập hoặc mật khẩu")
    if upgrade:
        c.execute("UPDATE users SET password=? WHERE id=?", (hash_password(pw), r["id"]))
    token = issue_token(c, r["id"])
    return 200, {**user_json(r), "token": token}


def register(c, q, body, auth):
    name = str(pick(body, "full_name", "fullName", "name")).strip()
    pw = str(pick(body, "password", "pass"))
    phone = normalize_phone(pick(body, "phone", "phone_number", "mobile", "tel", "sdt"))
    otp = str(pick(body, "otp", "otp_code", "verify_code", "code_otp")).strip()
    email = str(pick(body, "email")).strip()
    if not name or not pw:
        raise HttpError(400, "Thiếu thông tin đăng ký")
    if len(pw) < 6:
        raise HttpError(400, "Mật khẩu phải có ít nhất 6 ký tự")
    if not phone or not otp:
        raise HttpError(400, "Cần xác thực số điện thoại bằng mã OTP")
    verify_otp(c, phone, otp, purpose="register")
    if c.execute("SELECT 1 FROM users WHERE phone=? AND phone_verified=1", (phone,)).fetchone():
        raise HttpError(409, "Số điện thoại đã được sử dụng")
    cur = c.execute(
        "INSERT INTO users(legacy_login,student_id,full_name,email,phone,phone_verified,"
        "password,role,student_status,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
        (None, None, name, email, phone, 1, hash_password(pw), "user", "unanswered", now()))
    r = c.execute("SELECT * FROM users WHERE id=?", (cur.lastrowid,)).fetchone()
    return 201, {**user_json(r), "token": issue_token(c, r["id"])}


# ---------- Cấu hình Google Sign-In ----------
# Đặt biến môi trường GOOGLE_WEB_CLIENT_ID (Web Client ID từ Google Cloud Console)
GOOGLE_WEB_CLIENT_ID = os.environ.get("GOOGLE_WEB_CLIENT_ID", "")
GOOGLE_CERTS_URL = "https://www.googleapis.com/oauth2/v1/certs"
GOOGLE_CERTS_TTL = 3600  # Cache public certs trong RAM 1 giờ
GOOGLE_CERTS_TIMEOUT = 8
_google_verifier = None  # cho phép giả lập trong unit test
_google_certs_lock = threading.Lock()
_google_certs_cache = {"data": b"", "fetched_at": 0.0}


def _fetch_google_certs(force=False):
    now_mono = time.monotonic()
    data = _google_certs_cache["data"]
    fetched_at = _google_certs_cache["fetched_at"]
    if not force and data and (now_mono - fetched_at) < GOOGLE_CERTS_TTL:
        return data
    with _google_certs_lock:
        now_mono = time.monotonic()
        data = _google_certs_cache["data"]
        fetched_at = _google_certs_cache["fetched_at"]
        if not force and data and (now_mono - fetched_at) < GOOGLE_CERTS_TTL:
            return data
        req = urllib.request.Request(GOOGLE_CERTS_URL, method="GET")
        with urllib.request.urlopen(req, timeout=GOOGLE_CERTS_TIMEOUT) as resp:
            raw = resp.read()
        # Kiểm tra JSON hợp lệ trước khi lưu cache
        parsed = json.loads(raw.decode("utf-8"))
        if not isinstance(parsed, dict) or not parsed:
            raise ValueError("Google certs không hợp lệ")
        _google_certs_cache["data"] = raw
        _google_certs_cache["fetched_at"] = time.monotonic()
        return raw


def preload_google_certs():
    if not GOOGLE_WEB_CLIENT_ID:
        return
    try:
        raw = _fetch_google_certs(force=True)
        print("[GOOGLE] Đã tải trước %d public certs." % len(json.loads(raw.decode("utf-8"))))
    except Exception as e:
        print("[GOOGLE] CẢNH BÁO: chưa tải trước được certs (%s), sẽ thử lại khi có request." % e)


class _CachedGoogleCertsResponse:
    def __init__(self, data):
        self.status = 200
        self.data = data
        self.headers = {"content-type": "application/json; charset=UTF-8"}


def _make_google_request(force_refresh=False):
    def _request(url, method="GET", body=None, headers=None, timeout=None, **kwargs):
        if url == GOOGLE_CERTS_URL and method.upper() == "GET":
            return _CachedGoogleCertsResponse(_fetch_google_certs(force=force_refresh))
        req = urllib.request.Request(url, data=body, headers=headers or {}, method=method)
        with urllib.request.urlopen(req, timeout=timeout or GOOGLE_CERTS_TIMEOUT) as resp:
            return _CachedGoogleCertsResponse(resp.read())
    return _request


def verify_google_id_token(token_str):
    if _google_verifier is not None:
        return _google_verifier(token_str)
    if not GOOGLE_WEB_CLIENT_ID:
        raise HttpError(503, "Server chưa cấu hình đăng nhập Google (thiếu GOOGLE_WEB_CLIENT_ID)")
    try:
        from google.oauth2 import id_token as google_id_token
    except ImportError:
        raise HttpError(503, "Server chưa cài thư viện google-auth (pip install google-auth)")
    try:
        info = google_id_token.verify_oauth2_token(
            token_str, _make_google_request(force_refresh=False), GOOGLE_WEB_CLIENT_ID)
    except ValueError as e:
        msg = str(e)
        if "Certificate" in msg or "certificate" in msg or "kid" in msg:
            try:
                info = google_id_token.verify_oauth2_token(
                    token_str, _make_google_request(force_refresh=True), GOOGLE_WEB_CLIENT_ID)
            except Exception:
                raise HttpError(401, "Token Google không hợp lệ hoặc đã hết hạn")
        else:
            raise HttpError(401, "Token Google không hợp lệ hoặc đã hết hạn")
    except Exception:
        raise HttpError(401, "Token Google không hợp lệ hoặc đã hết hạn")
    if info.get("iss") not in ("accounts.google.com", "https://accounts.google.com"):
        raise HttpError(401, "Nguồn cấp token Google không hợp lệ")
    if not info.get("sub"):
        raise HttpError(401, "Thiếu định danh tài khoản Google")
    return info


def auth_me(c, q, body, auth):
    r = c.execute("SELECT * FROM users WHERE id=?", (auth["id"],)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy tài khoản")
    return 200, user_json(r)


def auth_logout(c, q, body, auth):
    tok = auth.get("token", "")
    if tok:
        c.execute("DELETE FROM tokens WHERE token=?", (tok,))
    return 200, {"message": "Đã đăng xuất"}


def auth_forgot_password(c, q, body, auth):
    phone = normalize_phone(pick(body, "phone", "phone_number", "mobile", "sdt"))
    otp = str(pick(body, "otp", "otp_code")).strip()
    new_pw = str(pick(body, "new_password", "password"))
    if not phone or not otp or not new_pw:
        raise HttpError(400, "Thiếu số điện thoại, mã OTP hoặc mật khẩu mới")
    if len(new_pw) < 6:
        raise HttpError(400, "Mật khẩu mới phải có ít nhất 6 ký tự")
    r = c.execute("SELECT * FROM users WHERE phone=? AND phone_verified=1", (phone,)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy tài khoản với số điện thoại này")
    if not col(r, "password"):
        raise HttpError(400, "Tài khoản này đăng nhập bằng Google, chưa thiết lập mật khẩu")
    verify_otp(c, phone, otp, purpose="reset_password")
    c.execute("UPDATE users SET password=? WHERE id=?", (hash_password(new_pw), r["id"]))
    c.execute("DELETE FROM tokens WHERE user_id=?", (r["id"],))
    return 200, {"message": "Đặt lại mật khẩu thành công, vui lòng đăng nhập lại"}


def auth_google(c, q, body, auth):
    id_tok = str(body.get("id_token") or "").strip()
    if not id_tok:
        raise HttpError(400, "Thiếu id_token từ Google")
    info = verify_google_id_token(id_tok)
    sub = str(info["sub"]).strip()
    email = str(info.get("email") or "").strip().lower()
    email_verified = bool(info.get("email_verified", False))
    name = str(info.get("name") or email or "Người dùng Google").strip()
    picture = str(info.get("picture") or "").strip()

    r = c.execute("SELECT * FROM users WHERE google_sub=?", (sub,)).fetchone()
    if r:
        token = issue_token(c, r["id"])
        return 200, {**user_json(r), "token": token}

    if email and email_verified:
        existing = c.execute("SELECT * FROM users WHERE LOWER(email)=?", (email,)).fetchone()
        if existing:
            raise HttpError(409, "Email này đã gắn với một tài khoản khác. Vui lòng đăng nhập tài khoản đó rồi liên kết Google.")

    cur = c.execute(
        "INSERT INTO users(legacy_login,student_id,full_name,email,phone,phone_verified,"
        "avatar,password,role,google_sub,student_status,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
        (None, None, name, email if email_verified else "", "", 0,
         picture, None, "user", sub, "unanswered", now()))
    r = c.execute("SELECT * FROM users WHERE id=?", (cur.lastrowid,)).fetchone()
    return 201, {**user_json(r), "token": issue_token(c, r["id"])}


def auth_google_link(c, q, body, auth):
    id_tok = str(body.get("id_token") or "").strip()
    if not id_tok:
        raise HttpError(400, "Thiếu id_token từ Google")
    info = verify_google_id_token(id_tok)
    sub = str(info["sub"]).strip()
    other = c.execute("SELECT id FROM users WHERE google_sub=? AND id!=?", (sub, auth["id"])).fetchone()
    if other:
        raise HttpError(409, "Tài khoản Google này đã được liên kết với người dùng khác")
    c.execute("UPDATE users SET google_sub=? WHERE id=?", (sub, auth["id"]))
    return 200, user_json(c.execute("SELECT * FROM users WHERE id=?", (auth["id"],)).fetchone())


def me_verify_phone(c, q, body, auth):
    phone = normalize_phone(pick(body, "phone", "phone_number", "mobile", "sdt"))
    otp = str(pick(body, "otp", "otp_code")).strip()
    if not phone or not otp:
        raise HttpError(400, "Thiếu số điện thoại hoặc mã OTP")
    verify_otp(c, phone, otp, purpose="verify_phone")
    if c.execute("SELECT 1 FROM users WHERE phone=? AND phone_verified=1 AND id!=?", (phone, auth["id"])).fetchone():
        raise HttpError(409, "Số điện thoại đã được sử dụng bởi tài khoản khác")
    c.execute("UPDATE users SET phone=?, phone_verified=1 WHERE id=?", (phone, auth["id"]))
    return 200, user_json(c.execute("SELECT * FROM users WHERE id=?", (auth["id"],)).fetchone())


def me_student(c, q, body, auth):
    r = c.execute("SELECT * FROM users WHERE id=?", (auth["id"],)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy tài khoản")
    if r["role"] == "admin":
        raise HttpError(400, "Tài khoản quản trị không dùng luồng xác thực sinh viên")
    is_student = body.get("is_student")
    if is_student is False:
        if col(r, "student_status") != "verified":
            c.execute("UPDATE users SET student_status='declined', student_reject_reason='' WHERE id=?", (auth["id"],))
        return 200, user_json(c.execute("SELECT * FROM users WHERE id=?", (auth["id"],)).fetchone())
    if is_student is True:
        sid = normalize_student_id(body.get("student_id"))
        if not sid:
            raise HttpError(400, "Vui lòng nhập mã sinh viên")
        if col(r, "student_status") == "verified" and col(r, "student_id") == sid:
            return 200, user_json(r)
        c.execute(
            "UPDATE users SET student_id=?, student_status='pending', student_reject_reason='', "
            "student_verified_at=NULL, student_verified_by=NULL WHERE id=?",
            (sid, auth["id"]))
        return 200, user_json(c.execute("SELECT * FROM users WHERE id=?", (auth["id"],)).fetchone())
    raise HttpError(400, "Thiếu lựa chọn is_student (true/false)")


def admin_student_requests(c, q, body, auth):
    st = q.get("status", ["pending"])[0]
    if st == "all":
        rows = c.execute("SELECT * FROM users WHERE role!='admin' AND student_status IN ('pending','verified','rejected') ORDER BY id DESC")
    else:
        rows = c.execute("SELECT * FROM users WHERE role!='admin' AND student_status=? ORDER BY id DESC", (st,))
    return 200, [user_json(r) for r in rows]


def admin_review_student(c, q, body, auth, uid):
    r = c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy tài khoản")
    if col(r, "student_status") != "pending":
        raise HttpError(409, "Hồ sơ sinh viên không còn ở trạng thái chờ duyệt")
    action = str(body.get("action") or "").strip().lower()
    expected_sid = normalize_student_id(body.get("student_id")) if body.get("student_id") is not None else ""
    cur_sid = normalize_student_id(col(r, "student_id"))
    if expected_sid and expected_sid != cur_sid:
        raise HttpError(409, "Mã sinh viên của hồ sơ đã thay đổi, vui lòng tải lại danh sách")
    if action == "approve":
        if not cur_sid:
            raise HttpError(400, "Hồ sơ chưa có mã sinh viên")
        dup = c.execute(
            "SELECT id FROM users WHERE student_id=? AND student_status='verified' AND id!=?",
            (cur_sid, uid)).fetchone()
        if dup:
            raise HttpError(409, "Mã sinh viên này đã được xác thực cho một tài khoản khác")
        c.execute(
            "UPDATE users SET student_status='verified', student_verified_at=?, "
            "student_verified_by=?, student_reject_reason='' WHERE id=?",
            (now(), auth["id"], uid))
        return 200, user_json(c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone())
    if action == "reject":
        reason = str(body.get("reason") or "Thông tin sinh viên chưa hợp lệ").strip()
        c.execute(
            "UPDATE users SET student_status='rejected', student_reject_reason=?, "
            "student_verified_at=NULL, student_verified_by=NULL WHERE id=?",
            (reason, uid))
        return 200, user_json(c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone())
    raise HttpError(400, "Hành động không hợp lệ (chọn approve hoặc reject)")


def update_user(c, q, body, auth, uid):
    if auth["role"] != "admin" and auth["id"] != uid:
        raise HttpError(403, "Không có quyền sửa tài khoản này")
    r = c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy tài khoản")
    # Chỉ cho phép sửa các trường hồ sơ an toàn; bỏ qua role/student_id/student_status/google_sub
    name = str(pick(body, "full_name", "fullName", "name", default=col(r, "full_name"))).strip()
    email = str(pick(body, "email", default=col(r, "email"))).strip()
    new_phone = normalize_phone(pick(body, "phone", "phone_number", "mobile", "tel", "sdt", default=col(r, "phone")))
    pw = str(pick(body, "password", "pass", default=""))
    otp = str(pick(body, "otp", "otp_code", default="")).strip()
    if not name:
        raise HttpError(400, "Họ tên không được để trống")
    cur_phone = col(r, "phone")
    phone_verified = int(col(r, "phone_verified", 0))
    if new_phone != cur_phone:
        if not new_phone:
            raise HttpError(400, "Không thể xóa số điện thoại đã xác thực")
        if auth["role"] != "admin":
            if not otp:
                raise HttpError(400, "Đổi số điện thoại cần mã OTP xác thực số mới")
            verify_otp(c, new_phone, otp, purpose="change_phone")
        if c.execute("SELECT 1 FROM users WHERE phone=? AND phone_verified=1 AND id!=?", (new_phone, uid)).fetchone():
            raise HttpError(409, "Số điện thoại đã được sử dụng")
        phone_verified = 1
    if pw:
        if len(pw) < 6:
            raise HttpError(400, "Mật khẩu phải có ít nhất 6 ký tự")
        c.execute("UPDATE users SET full_name=?,email=?,phone=?,phone_verified=?,password=? WHERE id=?",
                  (name, email, new_phone, phone_verified, hash_password(pw), uid))
    else:
        c.execute("UPDATE users SET full_name=?,email=?,phone=?,phone_verified=? WHERE id=?",
                  (name, email, new_phone, phone_verified, uid))
    return 200, user_json(c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone())


def update_avatar(c, q, body, auth, uid):
    if auth["role"] != "admin" and auth["id"] != uid:
        raise HttpError(403, "Không có quyền sửa tài khoản này")
    r = c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy tài khoản")
    b64 = str(pick(body, "image_base64", "avatar_base64", "avatar", "image")).strip()
    if not b64:
        raise HttpError(400, "Thiếu dữ liệu ảnh")
    if "," in b64 and b64.lower().startswith("data:"):
        b64 = b64.split(",", 1)[1]
    try:
        raw = base64.b64decode(b64)
    except Exception:
        raise HttpError(400, "Ảnh không hợp lệ")
    if len(raw) > 2 * 1024 * 1024:
        raise HttpError(400, "Ảnh quá lớn (tối đa 2MB)")
    os.makedirs(AVATAR_DIR, exist_ok=True)
    fname = "avatar_%d.jpg" % uid
    with open(os.path.join(AVATAR_DIR, fname), "wb") as f:
        f.write(raw)
    # DB chỉ lưu đường dẫn, file ảnh nằm trên đĩa (không làm phình DB)
    avatar_url = "/api/uploads/avatars/" + fname
    c.execute("UPDATE users SET avatar=? WHERE id=?", (avatar_url, uid))
    return 200, user_json(c.execute("SELECT * FROM users WHERE id=?", (uid,)).fetchone())


def list_courts(c, q, body, auth):
    expire_stale(c)
    date = q.get("date", [None])[0]
    is_admin = bool(auth and auth["role"] == "admin")
    sql = "SELECT * FROM courts ORDER BY id" if is_admin else "SELECT * FROM courts WHERE hidden=0 ORDER BY id"
    return 200, [court_json(c, r, date) for r in c.execute(sql)]


def court_detail(c, q, body, auth, cid):
    expire_stale(c)
    r = c.execute("SELECT * FROM courts WHERE id=?", (cid,)).fetchone()
    if not r or (r["hidden"] and not (auth and auth["role"] == "admin")):
        raise HttpError(404, "Không tìm thấy sân")
    return 200, court_json(c, r)


def court_slots(c, q, body, auth, cid):
    expire_stale(c)
    r = c.execute("SELECT * FROM courts WHERE id=?", (cid,)).fetchone()
    if not r or (r["hidden"] and not (auth and auth["role"] == "admin")):
        raise HttpError(404, "Không tìm thấy sân")
    date = validate_iso_date(q.get("date", [vn_now().strftime("%Y-%m-%d")])[0])
    used = booked_slot_ids(c, cid, date)
    locked = locked_slot_ids(c, cid, date)
    out = []
    for s in c.execute("SELECT * FROM slots WHERE court_id=? ORDER BY start_time", (cid,)):
        reason = ""
        if s["id"] in used:
            reason = "booked"
        elif s["id"] in locked:
            reason = "locked"
        elif is_slot_past(date, s["start_time"]):
            reason = "past"
        out.append({"id": s["id"], "court_id": s["court_id"], "start_time": s["start_time"],
                    "end_time": s["end_time"], "booked": bool(reason), "unavailable_reason": reason})
    return 200, out


def compute_quote(c, user_id, court_id, date_str, raw_slot_ids, apply_user_discount=True):
    date = validate_iso_date(date_str)
    court = c.execute("SELECT * FROM courts WHERE id=?", (court_id,)).fetchone()
    if not court:
        raise HttpError(400, "Sân không tồn tại")
    if court["hidden"]:
        raise HttpError(403, "Sân hiện đang tạm ẩn, không thể đặt mới")
    if not isinstance(raw_slot_ids, list) or not raw_slot_ids:
        raise HttpError(400, "Chưa chọn ca giờ")
    ids = [int(i) for i in raw_slot_ids]
    if len(ids) != len(set(ids)):
        raise HttpError(400, "Danh sách ca giờ bị trùng lặp")
    slots = [c.execute("SELECT * FROM slots WHERE id=? AND court_id=?", (i, court["id"])).fetchone() for i in ids]
    if any(s is None for s in slots):
        raise HttpError(400, "Ca giờ không hợp lệ hoặc không thuộc sân này")
    slots.sort(key=lambda s: s["start_time"])
    for a, b in zip(slots, slots[1:]):
        if a["end_time"] != b["start_time"]:
            raise HttpError(400, "Các ca giờ phải liền kề nhau")
    for s in slots:
        if is_slot_past(date, s["start_time"]):
            raise HttpError(400, "Không thể đặt ca giờ đã bắt đầu hoặc đã qua")
    used = booked_slot_ids(c, court["id"], date)
    locked = locked_slot_ids(c, court["id"], date)
    conflict_ids = [s["id"] for s in slots if s["id"] in used or s["id"] in locked]
    if conflict_ids:
        raise HttpError(409, "Ca giờ đã có người giữ hoặc bị khóa, vui lòng chọn lại")

    discount_percent = 0
    if apply_user_discount and user_id:
        u = c.execute("SELECT role, student_status FROM users WHERE id=?", (user_id,)).fetchone()
        if u and u["role"] != "admin" and col(u, "student_status") == "verified":
            discount_percent = 15

    subtotal = int(round(court["price_per_hour"] or 0)) * len(slots)
    discount_amount = (subtotal * discount_percent + 50) // 100
    total_price = subtotal - discount_amount
    text = ", ".join("%s - %s" % (s["start_time"], s["end_time"]) for s in slots)
    quote = {
        "court_id": court["id"],
        "date": date,
        "slot_ids": [s["id"] for s in slots],
        "slots_text": text,
        "start_time": slots[0]["start_time"],
        "end_time": slots[-1]["end_time"],
        "subtotal": subtotal,
        "discount_percent": discount_percent,
        "discount_amount": discount_amount,
        "total_price": total_price,
    }
    return court, slots, quote


def quote_booking(c, q, body, auth):
    expire_stale(c)
    _, _, quote = compute_quote(c, auth["id"], body.get("court_id"), body.get("date"), body.get("slot_ids"))
    return 200, quote


def create_booking(c, q, body, auth):
    expire_stale(c)
    client_req_id = str(body.get("client_request_id") or "").strip()
    if client_req_id:
        existing = c.execute(
            "SELECT * FROM bookings WHERE user_id=? AND client_request_id=?",
            (auth["id"], client_req_id)).fetchone()
        if existing:
            req_sids = sorted([int(i) for i in (body.get("slot_ids") or [])])
            old_sids = sorted(json.loads(existing["slot_ids"] or "[]"))
            if (int(body.get("court_id") or 0) == existing["court_id"]
                    and str(body.get("date") or "") == existing["date"]
                    and req_sids == old_sids):
                return 200, booking_json(existing)
            raise HttpError(409, "Mã yêu cầu trùng nhưng thông tin đặt sân khác nhau")

    # Khách Google chưa xác thực SĐT phải xác thực trước khi tạo đơn đầu tiên
    u = c.execute("SELECT phone_verified, role FROM users WHERE id=?", (auth["id"],)).fetchone()
    if u and u["role"] != "admin" and not col(u, "phone_verified", 0):
        raise HttpError(400, "Vui lòng xác thực số điện thoại trước khi đặt sân")

    pay_method = str(body.get("payment_method") or "at_court").strip().lower()
    if pay_method not in ("vnpay", "at_court"):
        raise HttpError(400, "Phương thức thanh toán không hợp lệ (chọn vnpay hoặc at_court)")

    court, slots, quote = compute_quote(c, auth["id"], body.get("court_id"), body.get("date"), body.get("slot_ids"))

    expected_total = body.get("expected_total_price")
    if expected_total is not None and int(round(float(expected_total))) != quote["total_price"]:
        return 409, {"message": "Giá đơn đã thay đổi, vui lòng xác nhận lại", "quote": quote}

    start_ts = slot_start_dt(quote["date"], quote["start_time"]).timestamp()
    hold_secs = 15 * 60 if pay_method == "vnpay" else 30 * 60
    hold_expires_at = min(now_ts() + hold_secs, start_ts)
    if hold_expires_at <= now_ts():
        raise HttpError(400, "Ca giờ đã bắt đầu, không thể đặt")

    cur = c.execute(
        "INSERT INTO bookings(user_id,court_id,court_name,date,slot_ids,slots_text,start_time,end_time,"
        "subtotal,discount_percent,discount_amount,total_price,payment_method,hold_expires_at,"
        "client_request_id,status,payment_status,created_at) "
        "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        (auth["id"], court["id"], court["name"], quote["date"], json.dumps(quote["slot_ids"]),
         quote["slots_text"], quote["start_time"], quote["end_time"],
         quote["subtotal"], quote["discount_percent"], quote["discount_amount"], quote["total_price"],
         pay_method, hold_expires_at, client_req_id or None, "pending", "UNPAID", now()))
    bid = cur.lastrowid
    code = "BK%06d" % bid
    qr_tok = "QR-" + secrets.token_urlsafe(18)
    c.execute("UPDATE bookings SET booking_code=?, qr_code=?, qr_token=?, valid_until=? WHERE id=?",
              (code, code, qr_tok, "%s %s" % (quote["end_time"], quote["date"]), bid))
    try:
        for sid in quote["slot_ids"]:
            c.execute(
                "INSERT INTO active_booking_slots(court_id, date, slot_id, booking_id) VALUES(?,?,?,?)",
                (court["id"], quote["date"], sid, bid))
    except sqlite3.IntegrityError:
        raise HttpError(409, "Ca giờ vừa có người đặt, vui lòng chọn lại")
    return 201, booking_json(c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone())


def cancel_my_booking(c, q, body, auth, bid):
    expire_stale(c)
    r = c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy đơn đặt sân")
    if auth["role"] != "admin" and r["user_id"] != auth["id"]:
        raise HttpError(403, "Không có quyền hủy đơn của người khác")
    if col(r, "checked_in_at"):
        raise HttpError(409, "Vé đã check-in tại sân, không thể hủy")
    if r["status"] in ("cancelled", "expired"):
        raise HttpError(409, "Đơn đã hủy hoặc hết hạn")
    reason = str(body.get("reason") or "").strip()
    if r["status"] == "pending" and col(r, "payment_status", "UNPAID") != "PAID":
        c.execute("UPDATE bookings SET status='cancelled', cancel_requested=0, cancel_reason=? WHERE id=?",
                  (reason, bid))
        c.execute("DELETE FROM active_booking_slots WHERE booking_id=?", (bid,))
    else:
        c.execute("UPDATE bookings SET cancel_requested=1, cancel_reason=? WHERE id=?", (reason, bid))
    return 200, booking_json(c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone())


def admin_checkin(c, q, body, auth):
    expire_stale(c)
    tok = str(pick(body, "qr_token", "qr_code", "token")).strip()
    code = str(pick(body, "booking_code", "code")).strip().upper()
    if not tok and not code:
        raise HttpError(400, "Vui lòng quét mã QR hoặc nhập mã đơn")
    r = None
    if tok:
        r = c.execute("SELECT * FROM bookings WHERE qr_token=? OR booking_code=?", (tok, tok.upper())).fetchone()
    if not r and code:
        r = c.execute("SELECT * FROM bookings WHERE booking_code=?", (code,)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy vé hợp lệ")
    if r["status"] != "success":
        raise HttpError(409, "Vé chưa được xác nhận hoặc đã hủy/hết hạn (%s)" % r["status"])
    if col(r, "checked_in_at"):
        return 200, {"already_checked_in": True, "checked_in_at": col(r, "checked_in_at"), "booking": booking_json(r)}
    if col(r, "payment_status", "UNPAID") != "PAID":
        return 402, {
            "message": "Vé chưa thanh toán, vui lòng thu tiền tại quầy trước khi check-in",
            "amount_due": int(round(r["total_price"] or 0)),
            "booking": booking_json(r),
        }
    ts = now()
    c.execute("UPDATE bookings SET checked_in_at=?, checked_in_by=? WHERE id=? AND checked_in_at IS NULL",
              (ts, auth["id"], r["id"]))
    updated = c.execute("SELECT * FROM bookings WHERE id=?", (r["id"],)).fetchone()
    return 200, {"already_checked_in": False, "checked_in_at": ts, "booking": booking_json(updated)}


def admin_schedule(c, q, body, auth):
    expire_stale(c)
    date = validate_iso_date(q.get("date", [vn_now().strftime("%Y-%m-%d")])[0])
    courts_out = []
    for ct in c.execute("SELECT * FROM courts ORDER BY id"):
        slots_out = []
        for s in c.execute("SELECT * FROM slots WHERE court_id=? ORDER BY start_time", (ct["id"],)):
            act = c.execute(
                "SELECT b.id, b.booking_code, b.status, b.guest_name, u.full_name "
                "FROM active_booking_slots a JOIN bookings b ON b.id=a.booking_id "
                "LEFT JOIN users u ON u.id=b.user_id "
                "WHERE a.court_id=? AND a.date=? AND a.slot_id=?",
                (ct["id"], date, s["id"])).fetchone()
            blk = c.execute(
                "SELECT reason FROM court_slot_blocks WHERE court_id=? AND date=? AND slot_id=?",
                (ct["id"], date, s["id"])).fetchone()
            if act:
                st = "booked" if act["status"] == "success" else "holding"
                label = act["guest_name"] or act["full_name"] or act["booking_code"]
                slots_out.append({"slot_id": s["id"], "start_time": s["start_time"], "end_time": s["end_time"],
                                  "status": st, "booking_id": act["id"], "booking_code": act["booking_code"], "label": label})
            elif blk:
                slots_out.append({"slot_id": s["id"], "start_time": s["start_time"], "end_time": s["end_time"],
                                  "status": "locked", "label": blk["reason"] or "Đã khóa"})
            elif is_slot_past(date, s["start_time"]):
                slots_out.append({"slot_id": s["id"], "start_time": s["start_time"], "end_time": s["end_time"],
                                  "status": "past", "label": "Đã qua"})
            else:
                slots_out.append({"slot_id": s["id"], "start_time": s["start_time"], "end_time": s["end_time"],
                                  "status": "available", "label": "Trống"})
        courts_out.append({"court_id": ct["id"], "court_name": ct["name"], "hidden": bool(ct["hidden"]), "slots": slots_out})
    return 200, {"date": date, "courts": courts_out}


def admin_walkin_booking(c, q, body, auth):
    expire_stale(c)
    guest_name = str(body.get("guest_name") or "").strip()
    guest_phone = normalize_phone(body.get("guest_phone") or "")
    if not guest_name:
        raise HttpError(400, "Vui lòng nhập tên khách vãng lai")
    paid_now = bool(body.get("paid_now", False))
    court, slots, quote = compute_quote(
        c, None, body.get("court_id"), body.get("date"), body.get("slot_ids"), apply_user_discount=False)
    cur = c.execute(
        "INSERT INTO bookings(user_id,court_id,court_name,date,slot_ids,slots_text,start_time,end_time,"
        "subtotal,discount_percent,discount_amount,total_price,payment_method,status,payment_status,"
        "paid_at,paid_by,paid_amount,guest_name,guest_phone,created_at) "
        "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        (auth["id"], court["id"], court["name"], quote["date"], json.dumps(quote["slot_ids"]),
         quote["slots_text"], quote["start_time"], quote["end_time"],
         quote["subtotal"], 0, 0, quote["total_price"], "at_court", "success",
         "PAID" if paid_now else "UNPAID",
         now() if paid_now else None, auth["id"] if paid_now else None,
         quote["total_price"] if paid_now else 0,
         guest_name, guest_phone, now()))
    bid = cur.lastrowid
    code = "BK%06d" % bid
    qr_tok = "QR-" + secrets.token_urlsafe(18)
    c.execute("UPDATE bookings SET booking_code=?, qr_code=?, qr_token=?, valid_until=? WHERE id=?",
              (code, code, qr_tok, "%s %s" % (quote["end_time"], quote["date"]), bid))
    try:
        for sid in quote["slot_ids"]:
            c.execute("INSERT INTO active_booking_slots(court_id, date, slot_id, booking_id) VALUES(?,?,?,?)",
                      (court["id"], quote["date"], sid, bid))
    except sqlite3.IntegrityError:
        raise HttpError(409, "Ca giờ đã có người đặt")
    return 201, booking_json(c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone())


def admin_lock_slot(c, q, body, auth):
    expire_stale(c)
    cid = int(body.get("court_id") or 0)
    date = validate_iso_date(body.get("date"))
    sid = int(body.get("slot_id") or 0)
    reason = str(body.get("reason") or "Bảo trì / Sự kiện").strip()
    if sid in booked_slot_ids(c, cid, date):
        raise HttpError(409, "Ca giờ đang có đơn đặt, không thể khóa đè")
    try:
        c.execute(
            "INSERT INTO court_slot_blocks(court_id, date, slot_id, reason, created_by, created_at) VALUES(?,?,?,?,?,?)",
            (cid, date, sid, reason, auth["id"], now()))
    except sqlite3.IntegrityError:
        raise HttpError(409, "Ca giờ này đã bị khóa trước đó")
    return 201, {"court_id": cid, "date": date, "slot_id": sid, "reason": reason}


def admin_unlock_slot(c, q, body, auth):
    cid = int(body.get("court_id") or 0)
    date = validate_iso_date(body.get("date"))
    sid = int(body.get("slot_id") or 0)
    c.execute("DELETE FROM court_slot_blocks WHERE court_id=? AND date=? AND slot_id=?", (cid, date, sid))
    return 200, {"message": "Đã mở khóa ca giờ"}


def get_booking(c, q, body, auth, bid):
    expire_stale(c)
    r = c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy vé")
    if auth["role"] != "admin" and r["user_id"] != auth["id"]:
        raise HttpError(403, "Không có quyền xem vé của người khác")
    return 200, booking_json(r)


def user_bookings(c, q, body, auth, uid):
    if auth["role"] != "admin" and auth["id"] != uid:
        raise HttpError(403, "Không có quyền xem vé của người khác")
    expire_stale(c)
    return 200, [booking_json(r) for r in
                 c.execute("SELECT * FROM bookings WHERE user_id=? ORDER BY id DESC", (uid,))]


def list_posts(c, q, body, auth):
    return 200, [post_json(r) for r in c.execute("SELECT * FROM posts ORDER BY id DESC")]


def post_json(r):
    return {"id": r["id"], "user_id": r["user_id"], "user_name": r["author"], "userName": r["author"],
            "author": r["author"], "author_name": r["author"], "authorName": r["author"],
            "content": r["content"], "created_at": r["created_at"], "createdAt": r["created_at"]}


def create_post(c, q, body, auth):
    content = str(pick(body, "content", "message", "text"))
    if not content:
        raise HttpError(400, "Nội dung trống")
    uid = auth["id"]
    author = str(pick(body, "user_name", "userName", "author", "author_name", "authorName"))
    if not author:
        u = c.execute("SELECT full_name FROM users WHERE id=?", (uid,)).fetchone()
        author = u["full_name"] if u else ""
    cur = c.execute("INSERT INTO posts(user_id,author,content,created_at) VALUES(?,?,?,?)",
                    (uid, author, content, now()))
    return 201, post_json(c.execute("SELECT * FROM posts WHERE id=?", (cur.lastrowid,)).fetchone())


def admin_create_court(c, q, body, auth):
    cur = c.execute("INSERT INTO courts(name,location,price_per_hour,description,image_url,hidden) VALUES(?,?,?,?,?,?)",
                    (body.get("name", ""), body.get("location", ""), body.get("price_per_hour", 0),
                     body.get("description", ""), body.get("image_url", ""), int(bool(body.get("hidden")))))
    for h in range(6, 22):
        c.execute("INSERT INTO slots(court_id,start_time,end_time) VALUES(?,?,?)",
                  (cur.lastrowid, "%02d:00" % h, "%02d:00" % (h + 1)))
    return 201, court_json(c, c.execute("SELECT * FROM courts WHERE id=?", (cur.lastrowid,)).fetchone())


def admin_update_court(c, q, body, auth, cid):
    r = c.execute("SELECT * FROM courts WHERE id=?", (cid,)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy sân")
    c.execute("UPDATE courts SET name=?,location=?,price_per_hour=?,description=?,image_url=?,hidden=? WHERE id=?",
              (body.get("name", r["name"]), body.get("location", r["location"]),
               body.get("price_per_hour", r["price_per_hour"]), body.get("description", r["description"]),
               body.get("image_url", r["image_url"]), int(body.get("hidden", r["hidden"])), cid))
    return 200, court_json(c, c.execute("SELECT * FROM courts WHERE id=?", (cid,)).fetchone())


def admin_visibility(c, q, body, auth, cid):
    hidden = q.get("hidden", ["false"])[0].lower() == "true"
    c.execute("UPDATE courts SET hidden=? WHERE id=?", (int(hidden), cid))
    return 200, court_json(c, c.execute("SELECT * FROM courts WHERE id=?", (cid,)).fetchone())


def admin_bookings(c, q, body, auth):
    expire_stale(c)
    st = q.get("status", [None])[0]
    rows = c.execute("SELECT * FROM bookings WHERE status=? ORDER BY id DESC", (st,)) if st \
        else c.execute("SELECT * FROM bookings ORDER BY id DESC")
    return 200, [booking_json(r) for r in rows]


def set_status(status):
    def h(c, q, body, auth, bid):
        expire_stale(c)
        r = c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone()
        if not r:
            raise HttpError(404, "Không tìm thấy vé")
        if status == "success":
            if r["status"] != "pending":
                raise HttpError(409, "Vé không còn ở trạng thái chờ duyệt")
            if col(r, "payment_method", "at_court") == "vnpay" and col(r, "payment_status") != "PAID":
                raise HttpError(409, "Không thể duyệt thủ công đơn VNPay chưa thanh toán")
            c.execute("UPDATE bookings SET status='success' WHERE id=?", (bid,))
        elif status == "cancelled":
            if col(r, "checked_in_at"):
                raise HttpError(409, "Vé đã check-in tại sân, không thể hủy thông thường")
            if r["status"] in ("cancelled", "expired"):
                raise HttpError(409, "Vé đã hủy hoặc hết hạn")
            c.execute("UPDATE bookings SET status='cancelled', cancel_requested=0 WHERE id=?", (bid,))
            c.execute("DELETE FROM active_booking_slots WHERE booking_id=?", (bid,))
        else:
            c.execute("UPDATE bookings SET status=? WHERE id=?", (status, bid))
        return 200, booking_json(c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone())
    return h


def admin_collect_at_court(c, q, body, auth, bid):
    expire_stale(c)
    r = c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone()
    if not r:
        raise HttpError(404, "Không tìm thấy đơn đặt sân")
    if r["status"] in ("cancelled", "expired"):
        raise HttpError(409, "Đơn đã hủy hoặc hết hạn, không thể ghi nhận thu tiền")
    if col(r, "payment_status", "UNPAID") == "PAID":
        raise HttpError(409, "Đơn này đã được ghi nhận thanh toán trước đó")
    amt = int(round(r["total_price"] or 0))
    c.execute(
        "UPDATE bookings SET status='success', payment_status='PAID', paid_at=?, paid_by=?, paid_amount=? "
        "WHERE id=? AND payment_status!='PAID'",
        (now(), auth["id"], amt, bid))
    return 200, booking_json(c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone())


def admin_report(c, q, body, auth):
    expire_stale(c)
    out = io.StringIO()
    w = csv.writer(out)
    w.writerow(["Mã đơn", "Sân", "Ngày chơi", "Ca giờ", "Ngày thu", "Giá gốc", "Giảm giá",
                "Phải trả", "Phương thức", "Trạng thái đơn", "Trạng thái tiền", "Cần đối soát"])
    for r in c.execute("SELECT * FROM bookings ORDER BY id"):
        b = booking_json(r)
        w.writerow([b["booking_code"], b["court_name"], b["date"], b["slots_text"],
                    b["paid_at"], b["subtotal"], b["discount_amount"], b["total_price"],
                    b["payment_method"], b["status"], b["payment_status"],
                    "CÓ" if b["needs_reconciliation"] else ""])
    return 200, ("\ufeff" + out.getvalue()).encode("utf-8"), "text/csv; charset=utf-8"


# ---------------- Thống kê cho Dashboard ----------------
def admin_stats_revenue(c, q, body, auth):
    expire_stale(c)
    period = q.get("period", ["week"])[0]
    today = vn_now().date()
    items = []
    # Chỉ tính doanh thu thực thu (payment_status='PAID' và có paid_at, không bị hủy/hết hạn)
    paid_cond = "payment_status='PAID' AND status='success' AND COALESCE(paid_at,'')!=''"
    if period == "month":
        y, m = today.year, today.month
        day = 1
        week_no = 0
        while day <= 31:
            week_no += 1
            start, end = day, min(day + 6, 31)
            total = 0.0
            for d in range(start, end + 1):
                iso = "%04d-%02d-%02d" % (y, m, d)
                total += float(c.execute(
                    "SELECT COALESCE(SUM(CASE WHEN paid_amount>0 THEN paid_amount ELSE total_price END),0) "
                    "FROM bookings WHERE substr(paid_at,1,10)=? AND " + paid_cond,
                    (iso,)).fetchone()[0] or 0)
            items.append({"label": "Tuần %d" % week_no, "value": total})
            day = end + 1
    elif period == "year":
        y = today.year
        for m in range(1, 13):
            total = float(c.execute(
                "SELECT COALESCE(SUM(CASE WHEN paid_amount>0 THEN paid_amount ELSE total_price END),0) "
                "FROM bookings WHERE substr(paid_at,1,7)=? AND " + paid_cond,
                ("%04d-%02d" % (y, m),)).fetchone()[0] or 0)
            items.append({"label": "T%d" % m, "value": total})
    else:  # week: 7 ngày gần nhất theo ngày thu tại VN
        for i in range(6, -1, -1):
            d = today - timedelta(days=i)
            iso = d.strftime("%Y-%m-%d")
            total = float(c.execute(
                "SELECT COALESCE(SUM(CASE WHEN paid_amount>0 THEN paid_amount ELSE total_price END),0) "
                "FROM bookings WHERE substr(paid_at,1,10)=? AND " + paid_cond,
                (iso,)).fetchone()[0] or 0)
            items.append({"label": d.strftime("%d/%m"), "value": total})
    return 200, {"items": items}


def admin_stats_courts(c, q, body, auth):
    expire_stale(c)
    items = []
    for r in c.execute("SELECT * FROM courts ORDER BY id"):
        total = c.execute("SELECT COUNT(*) FROM bookings WHERE court_id=?", (r["id"],)).fetchone()[0]
        success = c.execute("SELECT COUNT(*) FROM bookings WHERE court_id=? AND status='success'",
                            (r["id"],)).fetchone()[0]
        rate = (success * 100.0 / total) if total else 0.0
        items.append({"label": r["name"], "value": round(rate, 1),
                      "extra": "%d/%d" % (success, total)})
    return 200, {"items": items}


# ---------------- Thanh toán VNPay (sandbox) ----------------
def vnpay_params_to_query(params):
    return "&".join("%s=%s" % (k, quote_plus(str(v)))
                    for k, v in sorted(params.items(), key=lambda kv: kv[0]))


def vnpay_sign(params):
    """Ký HMAC-SHA512 trên query string đã sắp xếp a-z và mã hóa URL."""
    return hmac.new(VNP_HASH_SECRET.encode("utf-8"),
                    vnpay_params_to_query(params).encode("utf-8"),
                    hashlib.sha512).hexdigest().upper()


def vnpay_verify(params, secure_hash):
    """Kiểm tra chữ ký trả về (không phân biệt hoa/thường hex). Thử cả 2 cách: bỏ tham số rỗng
    và giữ nguyên mọi tham số để tương thích nhiều phiên bản VNPay."""
    if not secure_hash:
        return False
    target = str(secure_hash).strip().lower()
    filtered = {k: v for k, v in params.items()
                if k not in ("vnp_SecureHash", "vnp_SecureHashType") and v != ""}
    calc = vnpay_sign(filtered).lower()
    if hmac.compare_digest(calc, target):
        return True
    calc_all = vnpay_sign({k: v for k, v in params.items()
                           if k not in ("vnp_SecureHash", "vnp_SecureHashType")}).lower()
    return hmac.compare_digest(calc_all, target)


def strip_vietnamese(text):
    s = unicodedata.normalize("NFD", text or "")
    s = s.encode("ascii", "ignore").decode("ascii")
    s = re.sub(r"[^0-9A-Za-z ]", " ", s)
    return re.sub(r"\s+", " ", s).strip()


def default_return_url(headers):
    host = headers.get("X-Forwarded-Host") or headers.get("Host", "127.0.0.1:%d" % PORT)
    host = host.split(",")[0].strip()
    fwd_proto = (headers.get("X-Forwarded-Proto") or "").split(",")[0].strip().lower()
    if fwd_proto in ("http", "https"):
        scheme = fwd_proto
    elif any(d in host for d in (".ngrok", ".loca.lt", ".trycloudflare.com")):
        scheme = "https"
    else:
        scheme = "http"
    return "%s://%s/api/payments/vnpay/return" % (scheme, host)


def mask_vnpay_hash(url):
    """Che bớt vnp_SecureHash khi in log (không in toàn bộ chữ ký)."""
    marker = "vnp_SecureHash="
    idx = url.find(marker)
    if idx < 0:
        return url
    head = url[:idx + len(marker)]
    tail = url[idx + len(marker):].split("&")[0]
    masked = (tail[:6] + "..." + tail[-4:]) if len(tail) > 14 else "***"
    return head + masked


def vnpay_create(c, q, body, auth):
    expire_stale(c)
    if not VNP_TMN_CODE or not VNP_HASH_SECRET:
        raise HttpError(503, "Server chưa cấu hình thanh toán VNPay "
                             "(thiếu biến môi trường VNP_TMN_CODE / VNP_HASH_SECRET)")
    bid = int(body.get("booking_id") or 0)
    b = c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone()
    if not b:
        raise HttpError(404, "Không tìm thấy đơn đặt sân")
    if auth["role"] != "admin" and b["user_id"] != auth["id"]:
        raise HttpError(403, "Đơn không thuộc tài khoản này")
    if b["status"] in ("cancelled", "expired"):
        raise HttpError(409, "Đơn đã hủy hoặc hết hạn, không thể thanh toán")
    if col(b, "payment_status", "UNPAID") == "PAID":
        raise HttpError(409, "Đơn đã được thanh toán")
    if col(b, "payment_method", "at_court") != "vnpay":
        raise HttpError(409, "Đơn này không dùng phương thức thanh toán VNPay")
    # Số tiền lấy từ DB, không tin số tiền app gửi lên
    amount_vnd = int(round(b["total_price"] or 0))
    if amount_vnd <= 0:
        raise HttpError(400, "Số tiền đơn không hợp lệ")

    now_dt = vn_now()
    hold_exp = col(b, "hold_expires_at", None)
    max_exp_dt = now_dt + timedelta(minutes=VNP_EXPIRE_MINUTES)
    if hold_exp is not None:
        hold_dt = datetime.fromtimestamp(float(hold_exp), tz=timezone(timedelta(hours=7)))
        if (hold_dt - now_dt).total_seconds() < 60:
            raise HttpError(409, "Thời gian giữ sân sắp hết, vui lòng chọn khung giờ khác")
        if hold_dt < max_exp_dt:
            max_exp_dt = hold_dt
    create_date = now_dt.strftime("%Y%m%d%H%M%S")
    expire_date = max_exp_dt.strftime("%Y%m%d%H%M%S")
    code = b["booking_code"] or ("BK%06d" % b["id"])
    txn_ref = re.sub(r"[^0-9A-Za-z]", "", "%s%s%06d" % (code, create_date, random.randint(0, 999999)))
    return_url = VNP_RETURN_URL or q.get("__return_url",
                                         ["http://127.0.0.1:%d/api/payments/vnpay/return" % PORT])[0]
    client_ip = q.get("__client_ip", ["127.0.0.1"])[0]

    params = {
        "vnp_Version": "2.1.0",
        "vnp_Command": "pay",
        "vnp_TmnCode": VNP_TMN_CODE,
        "vnp_Amount": str(amount_vnd * 100),
        "vnp_CurrCode": "VND",
        "vnp_TxnRef": txn_ref,
        "vnp_OrderInfo": strip_vietnamese("Thanh toan don %s" % code),
        "vnp_OrderType": "other",
        "vnp_Locale": "vn",
        "vnp_ReturnUrl": return_url,
        "vnp_IpAddr": client_ip,
        "vnp_CreateDate": create_date,
        "vnp_ExpireDate": expire_date,
    }
    secure = vnpay_sign(params)
    url = "%s?%s&vnp_SecureHash=%s" % (VNP_URL, vnpay_params_to_query(params), secure)
    # In URL ra console để dễ kiểm tra. Hash bị che bớt theo mặc định.
    print("[VNPAY] payment_url (da che vnp_SecureHash): %s" % mask_vnpay_hash(url))
    if os.environ.get("VNP_LOG_FULL_URL") == "1":
        print("[VNPAY] payment_url day du (chi de test tren trinh duyet, link het han sau %d phut): %s"
              % (VNP_EXPIRE_MINUTES, url))
    try:
        c.execute("INSERT INTO payments(booking_id,txn_ref,amount,status,created_at) VALUES(?,?,?,?,?)",
                  (bid, txn_ref, amount_vnd * 100, "PENDING", now()))
    except sqlite3.IntegrityError:
        raise HttpError(409, "Mã giao dịch bị trùng, vui lòng thử lại")
    c.execute("UPDATE bookings SET payment_status='PENDING' WHERE id=?", (bid,))
    print("[VNPAY] Tạo giao dịch %s cho đơn %s (%d VND), link hết hạn lúc %s"
          % (txn_ref, code, amount_vnd, expire_date))
    return 200, {"payment_url": url, "txn_ref": txn_ref}


def vnpay_process(c, q):
    """Xử lý chung cho trang return (web) và IPN (server-to-server).
    Trả về dict: {ok, code, msg, already}."""
    expire_stale(c)
    params = {k: (v[0] if isinstance(v, list) else v)
              for k, v in q.items() if k.startswith("vnp_")}
    txn_ref = params.get("vnp_TxnRef", "")
    pay = c.execute("SELECT * FROM payments WHERE txn_ref=?", (txn_ref,)).fetchone() if txn_ref else None
    if not pay:
        return {"ok": False, "code": "01", "msg": "Không tìm thấy giao dịch", "already": False}
    if pay["status"] == "PAID":
        return {"ok": True, "code": "02", "msg": "Giao dịch đã được xác nhận trước đó", "already": True, "booking_id": pay["booking_id"]}

    tmn = params.get("vnp_TmnCode", "")
    if tmn and VNP_TMN_CODE and tmn != VNP_TMN_CODE:
        return {"ok": False, "code": "97", "msg": "Mã đơn vị không khớp", "already": False, "booking_id": pay["booking_id"]}

    secure_hash = q.get("vnp_SecureHash", [""])[0]
    if not vnpay_verify(params, secure_hash):
        return {"ok": False, "code": "97", "msg": "Chữ ký không hợp lệ", "already": False, "booking_id": pay["booking_id"]}

    amount = params.get("vnp_Amount", "")
    if str(pay["amount"]) != str(amount):
        c.execute("UPDATE payments SET status='FAILED', vnp_response_code=? WHERE id=? AND status!='PAID'",
                  (params.get("vnp_ResponseCode", ""), pay["id"]))
        c.execute("UPDATE bookings SET payment_status='FAILED' WHERE id=? AND payment_status!='PAID'", (pay["booking_id"],))
        return {"ok": False, "code": "04", "msg": "Số tiền không khớp", "already": False, "booking_id": pay["booking_id"]}

    resp_code = params.get("vnp_ResponseCode", "")
    txn_status = params.get("vnp_TransactionStatus", "")
    b = c.execute("SELECT * FROM bookings WHERE id=?", (pay["booking_id"],)).fetchone()
    if resp_code == "00" and txn_status in ("", "00"):
        c.execute("UPDATE payments SET status='PAID', vnp_transaction_no=?, vnp_response_code=?, paid_at=? "
                  "WHERE id=? AND status!='PAID'",
                  (params.get("vnp_TransactionNo", ""), resp_code, now(), pay["id"]))
        if not b:
            return {"ok": False, "code": "01", "msg": "Không tìm thấy đơn", "already": False, "booking_id": pay["booking_id"]}
        if col(b, "payment_status") == "PAID":
            # Thu trùng từ 2 txn_ref khác nhau trên cùng một đơn -> đánh dấu đối soát
            c.execute("UPDATE bookings SET needs_reconciliation=1, reconcile_note=? WHERE id=?",
                      ("Thu trùng giao dịch VNPay (%s)" % txn_ref, b["id"]))
            return {"ok": True, "code": "00", "msg": "Confirm Success", "already": False, "booking_id": b["id"]}
        if b["status"] in ("cancelled", "expired"):
            # Tiền đến sau khi đơn đã hủy hoặc hết hạn -> giữ nguyên trạng thái đơn, không chiếm lại ca
            c.execute("UPDATE bookings SET needs_reconciliation=1, reconcile_note=? WHERE id=?",
                      ("Tiền VNPay đến muộn sau khi đơn %s (%s)" % (b["status"], txn_ref), b["id"]))
            return {"ok": True, "code": "00", "msg": "Confirm Success", "already": False, "booking_id": b["id"]}
        # Thanh toán hợp lệ đúng hạn -> xác nhận vé ngay
        c.execute(
            "UPDATE bookings SET status='success', payment_status='PAID', paid_at=?, paid_amount=? WHERE id=?",
            (now(), int(pay["amount"] // 100), b["id"]))
        return {"ok": True, "code": "00", "msg": "Confirm Success", "already": False, "booking_id": b["id"]}

    # Giao dịch thất bại: không bao giờ ghi đè đơn đã PAID
    c.execute("UPDATE payments SET status='FAILED', vnp_transaction_no=?, vnp_response_code=? "
              "WHERE id=? AND status!='PAID'",
              (params.get("vnp_TransactionNo", ""), resp_code, pay["id"]))
    c.execute("UPDATE bookings SET payment_status='FAILED' WHERE id=? AND payment_status!='PAID'", (pay["booking_id"],))
    return {"ok": False, "code": "00", "msg": "Đã ghi nhận giao dịch thất bại", "already": False, "booking_id": pay["booking_id"]}


def _html_result(title, color, icon, detail, deep_link=""):
    btn_html = ""
    script_html = ""
    if deep_link:
        btn_html = (
            "<a href='%s' style='display:inline-block;margin-top:16px;padding:12px 24px;"
            "background:#2E7D32;color:#fff;text-decoration:none;border-radius:10px;font-weight:bold'>"
            "Quay lại ứng dụng</a>" % deep_link
        )
        script_html = (
            "<script>setTimeout(function(){ window.location.href = %s; }, 350);</script>"
            % json.dumps(deep_link)
        )
    return ("<!DOCTYPE html><html lang='vi'><head><meta charset='utf-8'>"
            "<meta name='viewport' content='width=device-width, initial-scale=1'>"
            "<title>%s</title></head>"
            "<body style='font-family:sans-serif;background:#F5F7F5;margin:0;display:flex;"
            "align-items:center;justify-content:center;min-height:100vh'>"
            "<div style='text-align:center;background:#fff;padding:32px 40px;border-radius:16px;"
            "box-shadow:0 2px 8px rgba(0,0,0,.15);max-width:90%%'>"
            "<div style='font-size:48px'>%s</div>"
            "<h2 style='color:%s;margin:8px 0'>%s</h2>"
            "<p style='color:#555'>%s</p>"
            "%s</div>%s</body></html>"
            % (title, icon, color, title, detail, btn_html, script_html))


def vnpay_return(c, q, body, auth):
    res = vnpay_process(c, q)
    bid = res.get("booking_id", 0) or 0
    deep_link = "badminton://vnpay-return?booking_id=%d&ok=%d" % (bid, 1 if res["ok"] else 0)
    if res["ok"]:
        html = _html_result("Thanh toán thành công", "#2E7D32", "&#9989;",
                            "Đang tự động quay lại ứng dụng...", deep_link)
    else:
        reason = {"97": "Chữ ký xác thực không hợp lệ.",
                  "04": "Số tiền không khớp với đơn hàng.",
                  "01": "Không tìm thấy giao dịch."}.get(res["code"], "Giao dịch không thành công.")
        html = _html_result("Thanh toán thất bại", "#C62828", "&#10060;", reason, deep_link)
    return 200, html.encode("utf-8"), "text/html; charset=utf-8"


def vnpay_ipn(c, q, body, auth):
    res = vnpay_process(c, q)
    if res["already"]:
        return 200, {"RspCode": "02", "Message": "Order already confirmed"}
    if res["ok"] or res["code"] == "00":
        # Thành công, hoặc đã ghi nhận giao dịch thất bại -> xác nhận để VNPay không gửi lại
        return 200, {"RspCode": "00", "Message": "Confirm Success"}
    return 200, {"RspCode": res["code"], "Message": res["msg"]}


def payment_status(c, q, body, auth):
    bid = int(q.get("booking_id", ["0"])[0] or 0)
    b = c.execute("SELECT * FROM bookings WHERE id=?", (bid,)).fetchone()
    if not b:
        raise HttpError(404, "Không tìm thấy đơn đặt sân")
    if auth["role"] != "admin" and b["user_id"] != auth["id"]:
        raise HttpError(403, "Không có quyền xem đơn này")
    return 200, {"booking_id": bid, "payment_status": col(b, "payment_status", "UNPAID")}


def health_check(c, q, body, auth):
    return 200, {"status": "ok", "time": now()}


# (method, pattern, handler, cần đăng nhập, chỉ dành cho admin)
ROUTES = [
    ("GET", r"health", health_check, False, False),
    ("POST", r"auth/login", login, False, False),
    ("POST", r"auth/register", register, False, False),
    ("POST", r"auth/send-otp", send_otp, False, False),
    ("GET", r"auth/me", auth_me, True, False),
    ("POST", r"auth/logout", auth_logout, True, False),
    ("POST", r"auth/forgot-password", auth_forgot_password, False, False),
    ("POST", r"auth/google", auth_google, False, False),
    ("POST", r"auth/google/link", auth_google_link, True, False),
    ("POST", r"me/verify-phone", me_verify_phone, True, False),
    ("POST", r"me/student", me_student, True, False),
    ("GET", r"admin/student-requests", admin_student_requests, True, True),
    ("PATCH", r"admin/student-requests/(\d+)", admin_review_student, True, True),
    ("PATCH", r"users/(\d+)", update_user, True, False),
    ("POST", r"users/(\d+)/avatar", update_avatar, True, False),
    ("GET", r"courts", list_courts, False, False),
    ("GET", r"courts/(\d+)", court_detail, False, False),
    ("GET", r"courts/(\d+)/slots", court_slots, False, False),
    ("POST", r"bookings/quote", quote_booking, True, False),
    ("POST", r"bookings", create_booking, True, False),
    ("POST", r"bookings/(\d+)/cancel", cancel_my_booking, True, False),
    ("GET", r"bookings/(\d+)", get_booking, True, False),
    ("GET", r"users/(\d+)/bookings", user_bookings, True, False),
    ("GET", r"admin/schedule", admin_schedule, True, True),
    ("POST", r"admin/walkin-bookings", admin_walkin_booking, True, True),
    ("POST", r"admin/slots/lock", admin_lock_slot, True, True),
    ("POST", r"admin/slots/unlock", admin_unlock_slot, True, True),
    ("POST", r"admin/bookings/check-in", admin_checkin, True, True),
    ("GET", r"posts", list_posts, False, False),
    ("POST", r"posts", create_post, True, False),
    ("POST", r"admin/courts", admin_create_court, True, True),
    ("PUT", r"admin/courts/(\d+)", admin_update_court, True, True),
    ("PATCH", r"admin/courts/(\d+)/visibility", admin_visibility, True, True),
    ("GET", r"admin/bookings", admin_bookings, True, True),
    ("PATCH", r"admin/bookings/(\d+)/approve", set_status("success"), True, True),
    ("PATCH", r"admin/bookings/(\d+)/cancel", set_status("cancelled"), True, True),
    ("POST", r"admin/bookings/(\d+)/collect", admin_collect_at_court, True, True),
    ("GET", r"admin/report", admin_report, True, True),
    ("GET", r"admin/stats/revenue", admin_stats_revenue, True, True),
    ("GET", r"admin/stats/courts", admin_stats_courts, True, True),
    ("POST", r"payments/vnpay/create", vnpay_create, True, False),
    ("GET", r"payments/vnpay/return", vnpay_return, False, False),
    ("GET", r"payments/vnpay/ipn", vnpay_ipn, False, False),
    ("GET", r"payments/status", payment_status, True, False),
]


class Handler(BaseHTTPRequestHandler):
    def _handle(self, method):
        u = urlparse(self.path)
        path = u.path.strip("/")
        if path.startswith("api/"):
            path = path[4:]
        q = parse_qs(u.query)
        # Cung cấp thông tin request cho handler VNPay (hỗ trợ X-Real-IP / X-Forwarded-For từ Nginx)
        xff = (self.headers.get("X-Forwarded-For") or "").split(",")[0].strip()
        real_ip = (self.headers.get("X-Real-IP") or "").strip()
        direct_ip = self.client_address[0] if self.client_address else "127.0.0.1"
        q["__client_ip"] = [xff or real_ip or direct_ip]
        q["__return_url"] = [default_return_url(self.headers)]

        # Ảnh đại diện được phục vụ trực tiếp từ thư mục avatars/
        if method == "GET" and path.startswith("uploads/avatars/"):
            return self._serve_avatar(path[len("uploads/avatars/"):])

        auth_header = self.headers.get("Authorization", "")
        token = auth_header[7:].strip() if auth_header.lower().startswith("bearer ") else ""

        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b""
        try:
            body = json.loads(raw.decode("utf-8")) if raw else {}
        except ValueError:
            return self._send(400, {"message": "JSON không hợp lệ"})
        for m, pat, fn, need_auth, need_admin in ROUTES:
            mt = re.fullmatch(pat, path)
            if m == method and mt:
                with LOCK:
                    c = conn()
                    try:
                        auth = None
                        if token:
                            row = c.execute(
                                "SELECT u.id, u.role, t.expires_at FROM tokens t "
                                "JOIN users u ON u.id = t.user_id WHERE t.token=?", (token,)).fetchone()
                            if row and row["expires_at"] > now_ts():
                                auth = {"id": row["id"], "role": row["role"], "token": token}
                        if need_auth and auth is None:
                            raise HttpError(401, "Cần đăng nhập để thực hiện thao tác này")
                        if need_admin and (auth is None or auth["role"] != "admin"):
                            raise HttpError(403, "Chỉ quản trị viên mới được dùng chức năng này")
                        res = fn(c, q, body, auth, *[int(g) for g in mt.groups()])
                        c.commit()
                    except HttpError as e:
                        c.rollback()
                        return self._send(e.code, {"message": e.msg})
                    except Exception:  # noqa
                        c.rollback()
                        return self._send(500, {"message": "Lỗi hệ thống, vui lòng thử lại sau"})
                    finally:
                        c.close()
                return self._send(*res)
        self._send(404, {"message": "Không có endpoint " + method + " /" + path})

    def _serve_avatar(self, fname):
        fname = os.path.basename(fname)
        fpath = os.path.join(AVATAR_DIR, fname)
        if not os.path.isfile(fpath):
            return self._send(404, {"message": "Không tìm thấy ảnh"})
        with open(fpath, "rb") as f:
            data = f.read()
        return self._send(200, data, "image/jpeg")

    def _send(self, code, data, ctype="application/json; charset=utf-8"):
        payload = data if isinstance(data, bytes) else json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def do_GET(self): self._handle("GET")
    def do_POST(self): self._handle("POST")
    def do_PUT(self): self._handle("PUT")
    def do_PATCH(self): self._handle("PATCH")

    def log_message(self, fmt, *args):
        print("%s %s" % (self.command, self.path), "->", args[1] if len(args) > 1 else "")


if __name__ == "__main__":
    init_db()
    preload_google_certs()
    print("Server chạy tại http://%s:%d  (emulator dùng http://10.0.2.2:%d/api/)" % (HOST, PORT, PORT))
    print("Tài khoản mẫu: admin / admin123   |   2021600001 / 123456")
    if not VNP_TMN_CODE or not VNP_HASH_SECRET:
        print("[VNPAY] CẢNH BÁO: chưa đặt biến môi trường VNP_TMN_CODE / VNP_HASH_SECRET, "
              "thanh toán VNPay sẽ báo lỗi cấu hình (HTTP 503).")
    else:
        print("[VNPAY] Đã nạp cấu hình VNPay cho website %s" % VNP_TMN_CODE)
    ThreadingHTTPServer((HOST, PORT), Handler).serve_forever()
