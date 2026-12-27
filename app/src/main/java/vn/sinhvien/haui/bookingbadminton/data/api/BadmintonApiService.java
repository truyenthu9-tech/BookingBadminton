package vn.sinhvien.haui.bookingbadminton.data.api;

import vn.sinhvien.haui.bookingbadminton.data.model.Booking;
import vn.sinhvien.haui.bookingbadminton.data.model.Court;
import vn.sinhvien.haui.bookingbadminton.data.model.PaymentInfo;
import vn.sinhvien.haui.bookingbadminton.data.model.PaymentStatus;
import vn.sinhvien.haui.bookingbadminton.data.model.Post;
import vn.sinhvien.haui.bookingbadminton.data.model.Slot;
import vn.sinhvien.haui.bookingbadminton.data.model.StatsResponse;
import vn.sinhvien.haui.bookingbadminton.data.model.User;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.Map;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.PATCH;
import retrofit2.http.POST;
import retrofit2.http.PUT;
import retrofit2.http.Path;
import retrofit2.http.Query;

public interface BadmintonApiService {

    // ---------- Auth (đăng nhập bằng mã SV/GV + mật khẩu) ----------
    @POST("auth/login")
    Call<User> login(@Body User credentials);

    @POST("auth/register")
    Call<User> register(@Body User user);

    @POST("auth/send-otp")
    Call<JsonObject> sendOtp(@Body Map<String, String> body);

    @GET("auth/me")
    Call<User> getMe();

    @POST("auth/logout")
    Call<JsonObject> logout();

    @POST("auth/forgot-password")
    Call<JsonObject> forgotPassword(@Body Map<String, String> body);

    @POST("auth/google")
    Call<User> googleLogin(@Body Map<String, String> body);

    @POST("auth/google/link")
    Call<User> googleLink(@Body Map<String, String> body);

    @POST("me/verify-phone")
    Call<User> verifyPhone(@Body Map<String, String> body);

    @POST("me/student")
    Call<User> updateStudentStatus(@Body Map<String, Object> body);

    @GET("admin/student-requests")
    Call<List<User>> getStudentRequests(@Query("status") String status);

    @PATCH("admin/student-requests/{userId}")
    Call<User> reviewStudentRequest(@Path("userId") int userId, @Body Map<String, String> body);

    // ---------- Tài khoản ----------
    @PATCH("users/{id}")
    Call<User> updateUser(@Path("id") int userId, @Body User user);

    @POST("users/{id}/avatar")
    Call<User> uploadAvatar(@Path("id") int userId, @Body Map<String, String> body);

    // ---------- Court ----------
    @GET("courts")
    Call<List<Court>> getCourts(@Query("date") String date);

    @GET("courts/{id}")
    Call<Court> getCourtDetail(@Path("id") int courtId);

    @GET("courts/{id}/slots")
    Call<List<Slot>> getSlots(@Path("id") int courtId, @Query("date") String date);

    // ---------- Booking / Ticket ----------
    @POST("bookings/quote")
    Call<JsonObject> quoteBooking(@Body Map<String, Object> body);

    // Gửi yêu cầu thanh toán -> booking ở trạng thái "pending"
    @POST("bookings")
    Call<Booking> createBooking(@Body Booking booking);

    @POST("bookings/{id}/cancel")
    Call<Booking> cancelMyBooking(@Path("id") int bookingId, @Body Map<String, String> body);

    @GET("bookings/{id}")
    Call<Booking> getBooking(@Path("id") int bookingId);

    @GET("users/{id}/bookings")
    Call<List<Booking>> getBookingsByUser(@Path("id") int userId);

    // ---------- Community (Tìm hội chơi) ----------
    @GET("posts")
    Call<List<Post>> getPosts();

    @POST("posts")
    Call<Post> createPost(@Body Post post);

    // ---------- Admin ----------
    @POST("admin/courts")
    Call<Court> createCourt(@Body Court court);

    @PUT("admin/courts/{id}")
    Call<Court> updateCourt(@Path("id") int courtId, @Body Court court);

    // Ẩn / hiện sân
    @PATCH("admin/courts/{id}/visibility")
    Call<Court> setCourtHidden(@Path("id") int courtId, @Query("hidden") boolean hidden);

    // Hóa đơn chờ kiểm duyệt
    @GET("admin/bookings")
    Call<List<Booking>> getBookingsByStatus(@Query("status") String status);

    @PATCH("admin/bookings/{id}/approve")
    Call<Booking> approveBooking(@Path("id") int bookingId);

    @PATCH("admin/bookings/{id}/cancel")
    Call<Booking> cancelBooking(@Path("id") int bookingId);

    @POST("admin/bookings/{id}/collect")
    Call<Booking> collectBookingAtCourt(@Path("id") int bookingId);

    @POST("admin/bookings/check-in")
    Call<JsonObject> checkInBooking(@Body Map<String, String> body);

    @GET("admin/schedule")
    Call<JsonObject> getAdminSchedule(@Query("date") String date);

    @POST("admin/walkin-bookings")
    Call<Booking> createWalkinBooking(@Body Map<String, Object> body);

    @POST("admin/slots/lock")
    Call<JsonObject> lockSlot(@Body Map<String, Object> body);

    @POST("admin/slots/unlock")
    Call<JsonObject> unlockSlot(@Body Map<String, Object> body);

    // Xuất báo cáo
    @GET("admin/report")
    Call<ResponseBody> exportReport();

    // ---------- Thống kê Dashboard ----------
    @GET("admin/stats/revenue")
    Call<StatsResponse> getRevenueStats(@Query("period") String period);

    @GET("admin/stats/courts")
    Call<StatsResponse> getCourtStats();

    // ---------- Thanh toán VNPay ----------
    @POST("payments/vnpay/create")
    Call<PaymentInfo> createVnPayPayment(@Body Map<String, Object> body);

    @GET("payments/status")
    Call<PaymentStatus> getPaymentStatus(@Query("booking_id") int bookingId);
}
