# Kế hoạch sửa ứng dụng đặt sân cầu lông

## 1. Chỉ dẫn cho agent nhận việc

Thực hiện lần lượt A → B → C → D → E. Mỗi phần phải chạy được từ Android đến Python và SQLite, có kiểm thử và báo cáo kết quả. Đọc lại mã hiện tại trước khi sửa vì dự án có thể đã thay đổi. Giữ Java, XML, ViewBinding, ViewModel, Retrofit và backend Python hiện có. Giữ giao diện tiếng Việt, đưa chuỗi mới vào `res/values/strings.xml`. Không viết lại toàn bộ dự án.

**Yêu cầu chính của chủ dự án**

- Cho khách ngoài trường đăng ký và đặt sân với giá hiện tại. Bỏ ô MSSV bắt buộc trên màn đăng ký.
- Sau lần tạo tài khoản đầu tiên, kể cả bằng Google, hỏi “Bạn có phải là sinh viên của trường không?”. Chọn **Có** thì bắt buộc nhập MSSV để gửi xác thực. Chọn **Không** thì vào danh sách sân ngay. Không hỏi lại khi đổi máy hoặc đăng nhập lại.
- Sinh viên trường đủ điều kiện được giảm **15%**. Bổ sung đăng nhập Google và giữ đường đăng nhập cho người dùng cũ.

**Các mặc định đề xuất để lập trình và thử nghiệm**, có thể thay đổi mà không sửa nhiều nơi

| Nội dung | Mặc định đề xuất |
|---|---|
| Xác thực sinh viên | Admin đối chiếu thẻ trực tiếp một lần rồi duyệt. Không cần tải ảnh thẻ lên. Nếu trường có danh sách hoặc email dành riêng cho sinh viên đang học, có thể thay bằng xác thực tự động. |
| Trong lúc chờ duyệt | Vẫn đặt được theo giá thường. Thông báo rõ trước khi khách xác nhận. Chỉ đơn mới sau khi duyệt được giảm. |
| Phạm vi ưu đãi | 15% trên tổng tiền thuê sân, tính một lần cho cả đơn. Không cộng dồn với ưu đãi khác khi chưa có quy định. |
| Giữ sân online | Tối đa 15 phút, không vượt thời điểm bắt đầu ca đầu tiên. |
| Thanh toán tại sân | Giữ luồng Admin duyệt hiện có, có hạn chờ duyệt riêng. Đề xuất 30 phút và không vượt giờ bắt đầu. |
| Hủy đơn | Cho tự hủy đơn chưa thanh toán còn chờ. Đơn đã xác nhận hoặc đã thu tiền chỉ gửi yêu cầu xử lý cho đến khi chốt chính sách. |

Không tự đặt tên miền trường, độ dài MSSV, thời hạn tư cách sinh viên, mức cọc hay phí hủy làm quy định chính thức. Mục F là phần mở rộng, tách khỏi đợt sửa chính.

**Quy ước đường dẫn**. Các đường dẫn Java dưới đây tính từ `app/src/main/java/com/example/myapplication/`. Tất cả API tính từ `/api`. Tên endpoint mới là đề xuất. Khi bổ sung API, cập nhật đồng thời `server/server.py` (ROUTES và handler), `data/api/BadmintonApiService.java`, model, `data/repository/CourtRepository.java`, ViewModel, giao diện và kiểm thử tương ứng.

## A. Bảo toàn dữ liệu và sửa quyền truy cập

### A1. Nâng cấp SQLite an toàn

- [x] Kiểm tra `init_db()`, `conn()`, hàm khởi tạo dữ liệu mẫu và các câu truy vấn trong `server/server.py`. Thực hiện trên bản sao hoặc DB tạm. Không xóa, thay thế, đưa vào commit hay chạy test ghi trực tiếp lên `server/badminton.db` và ảnh người dùng.
- [x] Viết migration có phiên bản, chạy trong giao dịch, sao lưu nhất quán trước khi áp dụng lên dữ liệu thật. Dùng `PRAGMA user_version` hoặc bảng phiên bản. Chạy lại hai lần phải an toàn. Không dùng `DROP TABLE IF EXISTS otp_codes` mỗi lần khởi động. Dọn OTP hết hạn theo thời gian.
- [x] Hiện `users.student_id` là `UNIQUE NOT NULL`, dùng cả để đăng nhập. Đề xuất chuyển giá trị cũ sang `legacy_login` duy nhất, giữ nguyên `users.id`, hash mật khẩu, role, avatar, token và liên kết vé. Cho `student_id` mới nhận NULL. Với khách cũ có mã, có thể gợi ý mã cũ để xác thực lại. Không tự cấp ưu đãi theo mã cũ hoặc role mặc định `student`. Admin không đi qua màn hỏi sinh viên.
- [x] Nếu SQLite cần tạo lại bảng, sao chép cột tường minh, khôi phục chỉ mục, kiểm tra số dòng, ID, tính toàn vẹn và liên kết trước khi commit. Sửa cả lệnh tạo tài khoản mẫu cho DB mới. Không tự sinh mật khẩu chung cho tài khoản Google. Cho phép hash mật khẩu NULL và chặn đăng nhập mật khẩu khi chưa thiết lập.
- [x] Rà soát số điện thoại sau chuẩn hóa trước khi tạo chỉ mục duy nhất cho số đã xác thực, bỏ qua NULL và chuỗi rỗng. Báo cáo xung đột để xử lý, không tự gộp tài khoản. Thử cả DB trống lẫn bản sao DB cũ.

### A2. Giới hạn quyền và dữ liệu trả về

- [x] `GET /bookings/{id}` đang khai báo `False, False`. Đổi thành yêu cầu đăng nhập, kiểm tra chủ vé hoặc Admin trong `get_booking`. Áp dụng cùng điều kiện cho lịch sử, trạng thái thanh toán và thao tác hủy. Trả 401 khi thiếu phiên, 403 hoặc 404 khi sai quyền. Không gửi QR của người khác.
- [x] `list_courts`, `court_detail`, `court_slots`, báo giá và `create_booking` phải nhất quán về sân ẩn. Khách không thấy và không đặt mới được. Admin vẫn quản lý được sân ẩn qua API có quyền. Vé đã mua vẫn xem được khi sân bị ẩn sau đó.
- [x] `update_user` chỉ nhận trường hồ sơ được phép. Không cho sửa role, MSSV đã duyệt, trạng thái xác thực, Google ID hoặc giảm giá qua API hồ sơ. Thay số điện thoại đăng nhập phải xác thực số mới. Không trả lỗi nội bộ, OTP, khóa bí mật hoặc token trong log.

**Nghiệm thu A**. Sau hai lần khởi động, tài khoản cũ vẫn đăng nhập được, số vé và số tiền cũ giữ nguyên. Khách A không đọc được vé khách B. Sân ẩn không nhận đơn mới dù gọi API trực tiếp.

## B. Đăng ký, Google và ưu đãi sinh viên

**Tệp chính** — `MainActivity.java`, `ui/auth/LoginActivity.java`, `ui/auth/RegisterActivity.java`, `ui/home/AccountFragment.java`, `utils/SessionStore.java`, `data/api/ApiClient.java`, `data/model/User.java`, `app/build.gradle.kts` và các layout tương ứng.

### B1. Một luồng vào ứng dụng cho mọi cách đăng nhập

- [x] Đăng ký thường gồm họ tên, SĐT, OTP, mật khẩu và xác nhận mật khẩu. Bỏ kiểm tra MSSV ở Android lẫn `register()`. Giữ kiểm tra OTP, giới hạn gửi lại và số lần thử. Mật khẩu xác nhận chỉ kiểm tra trên app.
- [x] `POST /auth/login` nhận `identifier` và `password`. Hỗ trợ SĐT đã xác thực hoặc mã đăng nhập cũ, vẫn đọc khóa cũ từ Android khi chuyển phiên bản. Nếu mã cũ trùng SĐT của người khác, cho chọn rõ phương thức, không tự chọn nhầm tài khoản. Rà lại `user_json()` đang gán username và code bằng student_id.
- [x] Dùng token cùng user mà `POST /auth/register` đã trả để lưu phiên ngay. Tạo chung hàm điều hướng sau đăng ký, đăng nhập và khi mở lại app. Thứ tự là thiếu phiên → Login, Admin → AdminDashboardActivity, khách chưa trả lời → màn hỏi sinh viên, còn lại → Home. Xóa màn đăng nhập khỏi ngăn xếp sau thành công.
- [x] Thêm `GET /auth/me` để tải trạng thái mới, `POST /auth/logout` để thu hồi token hiện tại. Gặp 401 của API cần phiên thì xóa phiên và về Login một lần. Không đăng xuất vì mất mạng. Khi offline và logout, vẫn xóa phiên cục bộ và báo chưa thu hồi được trên máy chủ.
- [x] Quên mật khẩu cho tài khoản mật khẩu qua OTP gửi tới SĐT đã xác thực. Tách mục đích OTP đăng ký và đặt lại mật khẩu, giới hạn thử, hết hạn, dùng một lần, thu hồi phiên cũ sau khi đổi. Không cho dùng email hồ sơ chưa xác thực để nhận mã khôi phục.

### B2. Nút “Tiếp tục với Google”

- [x] Dùng Android Credential Manager với Google ID, cấu hình Android OAuth client đúng package và chứng chỉ, Web Client ID dùng làm audience. Gửi `POST /auth/google` với `{"id_token":"…"}`. Hủy chọn tài khoản thì ở lại màn đăng nhập và cho thử lại.
- [x] Python dùng thư viện `google-auth` xác minh ID token, chữ ký, issuer, audience và hạn dùng. Định danh bằng `sub` lưu ở `google_sub UNIQUE`. Lấy tên, email đã xác minh và ảnh nếu có. Trả cùng định dạng user và token nội bộ như đăng nhập thường. Không tin email do app tự gửi.
- [x] Nếu email trùng tài khoản có sẵn nhưng chưa liên kết, yêu cầu đăng nhập tài khoản đó rồi liên kết Google trong phiên đã xác thực. Không gộp theo email. Không cho liên kết một Google ID vào hai tài khoản.
- [x] Khách Google chưa có SĐT vẫn xem sân được. Trước khi tạo đơn đầu tiên, yêu cầu nhập và xác thực SĐT, rồi quay lại lựa chọn cũ và kiểm tra ca còn trống. Không bắt xác thực lại mỗi lần đặt.
- [x] Ghi rõ biến môi trường, phụ thuộc Python, cách cấu hình OAuth cho debug/release. Thiếu cấu hình thì vô hiệu hóa riêng Google kèm thông báo, vẫn chạy đăng nhập thường. Không đưa bí mật vào Git.

### B3. Màn hỏi và xác thực sinh viên

Lưu trạng thái trên máy chủ. Dùng một trường `student_status` như bảng dưới để phân biệt chưa trả lời với đã chọn Không. Có thể lưu thêm `student_verified_at`, `student_verified_by`, `student_valid_until` và lý do từ chối.

| Trạng thái | Hành vi |
|---|---|
| `unanswered` | Hiện câu hỏi sau khi đăng ký. Nếu đóng app giữa chừng, tiếp tục khi mở lại. |
| `declined` | Vào Home, giá thường, có nút xác thực trong Tài khoản. |
| `pending` | Hiện “Đang chờ xác thực”, giá thường, hướng dẫn xuất trình thẻ. |
| `verified` | Hiện “Sinh viên • Giảm 15%”, áp dụng khi còn hiệu lực. |
| `rejected` / `expired` | Hiện lý do hoặc thông báo hết hạn, cho gửi lại, giá thường. |

- [x] Màn hỏi có hai nút **Tôi là sinh viên** và **Tiếp tục với giá thông thường**. Chọn Có mở form MSSV, cho quay lại chọn Không. Chỉ rời màn sau khi server lưu thành công. Nếu mất mạng, giữ dữ liệu và cho thử lại.
- [x] `POST /me/student` nhận `{"is_student":false}` hoặc `{"is_student":true,"student_id":"…"}`. Giữ MSSV dạng chuỗi để không mất số 0 đầu. Loại khoảng trắng thừa, chuẩn hóa nhất quán. Từ chối mã trống. Không kiểm tra theo mẫu trường tự đoán.
- [x] `GET /admin/student-requests` và `PATCH /admin/student-requests/{user_id}` để Admin xem, duyệt hoặc từ chối kèm lý do. Đối chiếu họ tên, MSSV và thẻ còn hiệu lực. Chỉ duyệt hồ sơ đang chờ, kiểm tra mã vẫn khớp hồ sơ đã xem. Ghi người duyệt và thời gian.
- [x] Bảo đảm một MSSV chỉ có một tài khoản được duyệt bằng chỉ mục duy nhất có điều kiện trên mã đã chuẩn hóa khi `student_status='verified'`. Hồ sơ chờ không được khóa vĩnh viễn mã của sinh viên thật. Từ chối trùng khi duyệt trong cùng giao dịch. Không để người dùng tự đổi mã mà giữ quyền giảm.
- [x] Hiển thị trong Tài khoản và tải lại khi quay về app. Nếu áp dụng mặc định duyệt trực tiếp, thông báo rõ “Hãy xuất trình thẻ tại quầy trước khi đặt để được giảm ngay từ đơn đầu tiên”. Không thu ảnh thẻ trong phương án này.

**Nghiệm thu B**. Thử đăng ký thường và Google với cả hai lựa chọn. Chọn Không, đăng xuất, đổi máy vẫn vào thẳng Home. Đăng ký xong không nhập lại mật khẩu. Tài khoản cũ không bị tự cấp ưu đãi. Admin mở lại app vào đúng dashboard. Google bị hủy hoặc token sai không tạo user.

## C. Chọn nhiều ca, tính giá và giữ sân

**Tệp chính** — `ui/booking/CourtDetailActivity.java`, `ui/adapter/SlotAdapter.java`, `ui/booking/PaymentActivity.java`, `viewmodel/BookingViewModel.java`, `data/model/Slot.java`, `data/model/Booking.java`, `ui/home/HomeFragment.java` và backend.

### C1. Chọn ca liên tiếp

- [x] Thay `selectedSlot` và `EXTRA_SLOT_ID` đơn bằng danh sách ID. Truyền toàn bộ danh sách tới `buildDraft()`, ViewModel và API. Sắp theo giờ, không suy ra liền kề từ số ID. Chọn hai đầu liền kề để mở rộng, bấm lại đầu hoặc cuối để bỏ. Nếu bấm giữa làm hở khoảng, giải thích và giữ nguyên lựa chọn. Có nút bỏ chọn tất cả.
- [x] Đổi sân hoặc ngày thì xóa lựa chọn cũ. Tránh phản hồi tải lịch của ngày cũ ghi đè ngày mới. Hiện giờ bắt đầu, giờ kết thúc, số ca, tạm tính và nút tiếp tục. Khôi phục lựa chọn hợp lệ khi xoay màn hình.
- [x] Dùng cùng quy tắc ở `court_slots`, `court_json`, báo giá và `create_booking`. Ngày dạng YYYY-MM-DD, giờ theo Việt Nam, dùng chung `vn_now()`. Từ chối ngày sai, ca đã bắt đầu, ca trùng ID, sai sân, không liền nhau, sân ẩn, ca bị khóa hoặc đã có người giữ. Không dựa vào giờ điện thoại. Giữ trường `booked` tương thích và thêm lý do ca không khả dụng.

### C2. Báo giá tại máy chủ

- [x] Tạo hàm tính giá chung cho `POST /bookings/quote` và `POST /bookings`. Báo giá không giữ sân. Lấy user từ token và giá từ DB. Tính trên các ca một giờ hiện tại. Nếu cho phép ca có độ dài khác, tính theo thời lượng hoặc bảng giá rõ ràng.
- [x] Dùng số nguyên VND. Ví dụ làm tròn đến đồng gần nhất bằng `discount_amount = (subtotal * discount_percent + 50) // 100`. Chỉ đặt `discount_percent = 15` khi đủ điều kiện, còn lại 0. `total_price = subtotal - discount_amount`. Không làm tròn nghìn.
- [ ] Ví dụ yêu cầu báo giá và kết quả cho hai ca liền nhau, mỗi ca 90.000đ

~~~json
{"court_id":2,"date":"2030-05-20","slot_ids":[21,22]}
~~~

~~~json
{"subtotal":180000,"discount_percent":15,"discount_amount":27000,"total_price":153000}
~~~

- [x] Khi tạo đơn, tính lại trong giao dịch. Nếu giá khác báo giá khách đã xem, trả 409 kèm giá mới để xác nhận lại trước khi tạo. Tổng khách gửi chỉ dùng để so sánh. Lưu bốn trường tiền trên đơn, giữ nguyên giá đơn cũ khi đổi giá hoặc tư cách. Với đơn lịch sử, tạm lấy tổng cũ làm giá gốc, giảm 0 nếu không có dữ liệu giảm.
- [x] Hiển thị ba dòng giá gốc, giảm sinh viên và phải trả ở màn chọn giờ, thanh toán, chi tiết vé và báo cáo. VNPay phải lấy đúng `total_price` của đơn từ DB.

### C3. Chống trùng và hết hạn

- [x] Khi tạo đơn bổ sung `payment_method` gồm `vnpay` hoặc `at_court`. Tách `hold_expires_at` khỏi `valid_until` vốn là giờ kết thúc vé. Lưu thời điểm hết hạn có múi giờ hoặc Unix timestamp. Đồng hồ đếm ngược dùng hạn từ server. Thử thanh toán lại không được kéo dài hạn.
- [x] Trong giao dịch SQLite `BEGIN IMMEDIATE`, dọn giữ chỗ hết hạn, kiểm tra lại ca, tính giá, ghi đơn và chiếm ca. Hiện có LOCK trong tiến trình, cần bảo đảm tính đúng cả khi có nhiều kết nối. Đề xuất bảng `active_booking_slots(court_id, date, slot_id, booking_id)` với UNIQUE trên ba cột đầu. Khôi phục dữ liệu từ các đơn đang chiếm sân khi migration, báo xung đột cũ thay vì tự xóa. Giải phóng khi hủy hoặc hết hạn trong cùng giao dịch. Giữ `slot_ids` cho lịch sử.
- [x] Thêm mã yêu cầu duy nhất theo user cho thao tác tạo đơn. Khi app gửi lại cùng yêu cầu do mất mạng, trả đơn cũ. Nếu cùng mã mà nội dung khác, từ chối. Trên Android khóa cả hai nút trong lúc gửi. Khi ca bị chiếm, trả 409, tải lịch lại và chỉ rõ ca cần chọn lại.
- [x] Sửa `expire_stale()` để chỉ hết hạn đơn chờ chưa trả tiền khi đến hạn giữ. Kiểm tra trước khi xem lịch, đặt, duyệt và tạo link. Đơn cũ thiếu phương thức hoặc hạn giữ phải có quy tắc chuyển đổi riêng, không tự hủy hàng loạt. Liệt kê đơn đã PAID nhưng pending, expired hoặc cancelled để đối soát trước khi chuyển trạng thái.

**Nghiệm thu C**. Thử 1, 2 và 3 ca, ca cách quãng, ca đã qua và hai người cùng đặt một ca. Chỉ một đơn chiếm được ca. Đơn hai giờ giá 90.000đ/giờ phải là 180.000đ cho khách và 153.000đ cho sinh viên đã duyệt. Khi quyền giảm thay đổi giữa hai bước phải báo lại giá.

## D. VNPay, vé và báo cáo

**Tệp chính** — `server/server.py` tại `vnpay_create`, `vnpay_process`, `vnpay_return`, `vnpay_ipn`, `payment_status`, `set_status`, `admin_stats_revenue`, `admin_report`. Android gồm `ui/payment/VnPayWebActivity.java`, `ui/booking/PaymentActivity.java`, `ui/ticket/TicketDetailActivity.java`, `TicketHistoryFragment.java`, `ui/adapter/TicketAdapter.java` và các model tương ứng.

### D1. Chuyển trạng thái

| Sự kiện | Trạng thái đơn | Trạng thái tiền | Xử lý ca |
|---|---|---|---|
| Khởi tạo VNPay | pending | UNPAID → PENDING | Giữ đến hạn |
| VNPay xác nhận hợp lệ đúng hạn | success | PAID | Xác nhận ngay |
| Thử trả thất bại, còn hạn | pending | FAILED | Cho thử lại trên cùng đơn |
| Hết hạn chưa thu | expired | UNPAID hoặc FAILED | Giải phóng |
| Tại sân, Admin duyệt | success | UNPAID | Xác nhận, chưa tính doanh thu |
| Admin ghi nhận thu tại quầy | success | PAID | Ghi thời điểm, người thu và số tiền |
| Tiền đến sau khi hủy hay hết hạn | Giữ cancelled hoặc expired | Ghi giao dịch đã thu, đánh dấu cần đối soát | Không chiếm lại ca |

- [x] Tách trạng thái đơn, thanh toán và check-in. Giữ tên hiện có để giảm thay đổi. Không cho Admin duyệt đơn online chưa trả hay xác nhận đơn hết hạn. Thêm thao tác ghi nhận thu tiền tại sân có quyền Admin, chống ghi hai lần.
- [x] Không tạo link khi đơn đã trả, hết hạn, sai phương thức hoặc không thuộc người gọi. Hạn link không vượt hạn giữ. Nếu thời gian còn lại không đủ để tạo giao dịch hợp lệ thì báo khách chọn khung giờ khác.
- [x] Dùng chung xử lý kết quả đã xác minh. Kiểm tra chữ ký, mã giao dịch, mã đơn vị, số tiền đúng đơn vị VNPay và trạng thái thành công. IPN hoặc truy vấn đối soát đã xác thực là căn cứ chốt. Return chỉ điều hướng và yêu cầu tải lại trạng thái. Không lấy tín hiệu thành công từ WebView để cấp vé.
- [x] Cập nhật giao dịch và đơn trong cùng transaction. Callback lặp chỉ ghi nhận một lần. Một lần thử thất bại đến sau không được đổi đơn đã PAID thành FAILED. Hai giao dịch khác nhau cùng thu thành công cho một đơn phải báo thu trùng để xử lý, không cấp hai vé. Với tiền đến muộn, lưu bằng chứng giao dịch và hiển thị hàng đợi đối soát cho Admin.
- [x] Khi thoát WebView, kể cả bấm Back, tải lại `GET /bookings/{id}`. Không mở chi tiết bằng `createdBooking` cũ. Nếu đang chờ, hiển thị “Đang xác nhận thanh toán”, cho làm mới và kiểm tra lại có giới hạn. Mất mạng không đồng nghĩa với thất bại. Lưu ID đơn để tiếp tục khi mở lại app. Tránh tự mở lại WebView do LiveData phát lại sau xoay màn hình.

### D2. Doanh thu

- [x] Hiện truy vấn dùng `status='success'` theo ngày chơi. Đổi báo cáo thực thu sang tiền đã nhận theo ngày thu tại Việt Nam, tách online và tại quầy. Phân biệt giá trị đặt sân, tiền giảm, tiền thực nhận, tiền hoàn và khoản chờ đối soát. Không cộng cả bản ghi đơn và giao dịch cho cùng khoản thu.
- [x] CSV và biểu đồ dùng cùng nguồn. Bổ sung mã đơn, ngày chơi, ngày thu, giá gốc, giảm, phải trả, phương thức, trạng thái đơn và tiền. Đơn cũ thiếu bằng chứng thu không tự đánh dấu PAID. Nêu rõ dữ liệu chưa đối soát.

**Nghiệm thu D**. Mô phỏng IPN trước/sau Return, IPN lặp, sai tiền, trả muộn, hai lần thử và mất mạng. Đơn trả đủ đúng hạn có vé ngay và không hết hạn theo đồng hồ giữ chỗ. Duyệt đơn tại sân chưa thu không làm tăng doanh thu. Thu một lần chỉ cộng một lần.

## E. Hủy đơn, quét vé và vận hành tại sân

- [x] Thêm `POST /bookings/{id}/cancel` cho chủ đơn. Hiển thị xác nhận có sân, giờ và số tiền liên quan. Đơn chờ chưa thu được hủy ngay. Đơn đã xác nhận hoặc đã trả ghi yêu cầu cho Admin, chưa giải phóng ca đến khi có quyết định. Thống nhất kiểm tra trạng thái với API hủy Admin. Không tự ghi “đã hoàn tiền” khi chưa có bằng chứng hoàn.
- [x] Tại `ui/admin/AdminDashboardActivity.java` thêm màn danh sách yêu cầu, duyệt sinh viên, ghi nhận thu tại quầy và nút quét QR. Dùng `utils/QRCodeHelper.java`, rà lại thư viện quét camera và quyền runtime. Có cách nhập mã tra cứu thủ công khi camera bị từ chối.
- [x] Hiện QR trùng mã đơn. Tách mã tra cứu khỏi token QR ngẫu nhiên riêng cho vé. Chỉ hiển thị QR hợp lệ cho vé đã xác nhận. Không nhúng SĐT, MSSV hay token đăng nhập. Vé cũ cần tải lại mã mới, giữ mã đơn để tra cứu.
- [x] `POST /admin/bookings/check-in` kiểm tra Admin, vé hợp lệ, khung giờ cho phép, trạng thái thu và chưa check-in. Nếu chưa thu, hiện số phải thu và yêu cầu xác nhận thu riêng. Ghi `checked_in_at`, `checked_in_by` một lần. Quét lại hiển thị thời gian đã vào. Không cho hủy thông thường sau check-in.
- [x] Lịch Admin theo ngày với cột là sân, hàng là giờ. Phân biệt trống, đang giữ, đã đặt, khóa, đã qua bằng chữ hoặc biểu tượng kèm màu. Cho đặt hộ khách tại quầy và khóa ca vì học, thi đấu, bảo trì. Dùng chung cơ chế chiếm ca ở C3. Không ghi đè đơn đang có. Tách thông tin khách vãng lai khỏi tài khoản Admin, không cấp giảm giá theo người thao tác.

**Nghiệm thu E**. Hủy hợp lệ làm ca trống lại, người khác không hủy được đơn. Quét hai lần chỉ ghi một lượt. Vé hủy không vào được sân. Ca Admin khóa hoặc đặt hộ không thể đặt lại trên app khách.

## F. Phần mở rộng sau khi luồng chính ổn định

| Tính năng | Hướng triển khai | Kiểm tra tối thiểu |
|---|---|---|
| Lưới lịch khách | Dùng dữ liệu lịch ngày đã lọc thông tin riêng tư, chọn nhiều ca cùng sân theo C1 | Lịch lưới và chi tiết sân cùng trạng thái |
| Giá giờ cao điểm | Bảng giá theo sân, thứ, giờ và ngày hiệu lực. Tính từng ca rồi giảm trên tổng | Đơn đi qua hai mức giá vẫn đúng |
| Đặt cọc và hoàn tiền | Chốt tỷ lệ, hạn hủy, phí và quy trình hoàn trước khi bật. Lưu từng khoản thu, khoản hoàn và số dư | Tiền cọc không bị tính hai lần khi thu phần còn lại |
| Đổi lịch | Kiểm tra và giữ ca mới trước khi nhả ca cũ trong cùng giao dịch, hiển thị chênh lệch | Đổi thất bại vẫn giữ vé gốc |
| Đặt lịch tuần/tháng | Xem trước từng ngày, liệt kê ca xung đột và xác nhận danh sách thực đặt | Không âm thầm bỏ ngày hoặc ghi trùng |
| Ảnh, tiện ích, bản đồ | Cập nhật ManageCourtsActivity, CourtAdapter và chi tiết sân. Có ảnh dự phòng | Thiếu ảnh vẫn xem và đặt được |
| Nhắc lịch, chờ sân | Cho đăng ký nhận tin khi sân trống, báo duyệt và nhắc trước giờ chơi | Không nhắc vé đã hủy hoặc gửi trùng |
| Tìm hội chơi | Tạo bài từ vé hợp lệ trong MatchFinderFragment, số chỗ, trình độ, chi phí dự kiến và tham gia | Không vượt số chỗ, hủy vé thì đóng bài |
| Phụ kiện, đánh giá | Tách dòng dịch vụ khỏi tiền sân, chỉ cho đánh giá sau khi chơi | Không giảm 15% lên phụ kiện, một đánh giá mỗi vé |

## G. Kiểm thử và bàn giao

1. Trước khi sửa, ghi nhận trạng thái build và lỗi sẵn có. Dùng dữ liệu giả, đồng hồ kiểm soát được, DB tạm và giả lập dịch vụ ngoài. Không gửi OTP thật hay thu tiền thật khi chạy test tự động.
2. Viết test backend bằng `unittest` trong `server/tests/` cho từng mục nghiệm thu A–E. Tách việc khởi động HTTP khỏi import để test không tác động DB thật. Kiểm tra thêm cùng thời điểm hai yêu cầu đặt, thanh toán và hết hạn, hủy và check-in.
3. Viết unit test Android cho chọn ca, điều hướng, ánh xạ JSON, định dạng VND. Chạy từ thư mục gốc bằng PowerShell sau khi bổ sung test.

~~~powershell
python -m unittest discover -s server/tests -p "test_*.py" -v
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
~~~

4. Trên emulator hoặc máy thử, chạy trọn ba hành trình sau.
   - Khách ngoài → đăng ký OTP → Không → chọn hai ca → thanh toán tại sân → Admin duyệt, thu tiền và quét vé.
   - Sinh viên → Google → Có → nhập MSSV → chờ duyệt giá thường → Admin duyệt → báo giá giảm 15% → VNPay sandbox → xem lại vé và doanh thu.
   - Người dùng cũ → đăng nhập bằng mã cũ → xem lịch sử → xác thực bổ sung → đăng xuất → đăng nhập lại. Thử riêng Admin đóng/mở app.
5. Bàn giao danh sách file đã đổi, lệnh chạy, cấu hình mẫu không chứa bí mật, cách nâng cấp và khôi phục DB từ bản sao, kết quả test thực tế và phần còn thiếu. Nếu chưa có OAuth, OTP, IPN công khai hoặc thiết bị thử, ghi rõ phần nào chỉ được giả lập. Không đánh dấu đã chạy thật khi mới build thành công.
