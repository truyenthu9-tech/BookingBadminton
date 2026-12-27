package vn.sinhvien.haui.bookingbadminton.data.model;

import com.google.gson.annotations.SerializedName;

import java.io.Serializable;

public class User implements Serializable {

    public static final String ROLE_USER = "user";
    public static final String ROLE_ADMIN = "admin";

    @SerializedName("id")
    private int id;

    @SerializedName("full_name")
    private String fullName;

    // Mã sinh viên (tùy chọn, dùng xác thực ưu đãi 15%)
    @SerializedName("student_id")
    private String studentId;

    @SerializedName("legacy_login")
    private String legacyLogin;

    // Dùng khi gửi yêu cầu đăng nhập (SĐT hoặc mã cũ)
    @SerializedName("identifier")
    private String identifier;

    @SerializedName("email")
    private String email;

    @SerializedName("phone")
    private String phone;

    @SerializedName("phone_verified")
    private boolean phoneVerified;

    @SerializedName("has_password")
    private boolean hasPassword;

    @SerializedName("google_linked")
    private boolean googleLinked;

    @SerializedName("student_status")
    private String studentStatus;

    @SerializedName("student_reject_reason")
    private String studentRejectReason;

    @SerializedName("discount_percent")
    private int discountPercent;

    // Chỉ gửi khi đăng ký (dùng xác thực OTP)
    @SerializedName("otp")
    private String otp;

    // Ảnh đại diện (data URI base64, do server trả về)
    @SerializedName("avatar")
    private String avatar;

    // Chỉ dùng khi gửi request đăng nhập / đăng ký
    @SerializedName("password")
    private String password;

    @SerializedName("role")
    private String role;

    @SerializedName("token")
    private String token;

    public User() {
    }

    // Dùng cho đăng nhập (SĐT hoặc mã cũ)
    public User(String identifier, String password) {
        this.identifier = identifier;
        this.studentId = identifier;
        this.password = password;
    }

    // Dùng cho đăng ký
    public User(String fullName, String studentId, String email, String password) {
        this.fullName = fullName;
        this.studentId = studentId;
        this.email = email;
        this.password = password;
    }

    // Dùng cho đăng ký (kèm số điện thoại + mã OTP)
    public User(String fullName, String studentId, String email, String phone,
                String password, String otp) {
        this.fullName = fullName;
        this.studentId = studentId;
        this.email = email;
        this.phone = phone;
        this.password = password;
        this.otp = otp;
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    public String getStudentId() { return studentId; }
    public void setStudentId(String studentId) { this.studentId = studentId; }

    public String getLegacyLogin() { return legacyLogin; }
    public void setLegacyLogin(String legacyLogin) { this.legacyLogin = legacyLogin; }

    public String getIdentifier() { return identifier; }
    public void setIdentifier(String identifier) { this.identifier = identifier; }

    public boolean isPhoneVerified() { return phoneVerified; }
    public void setPhoneVerified(boolean phoneVerified) { this.phoneVerified = phoneVerified; }

    public boolean hasPassword() { return hasPassword; }
    public void setHasPassword(boolean hasPassword) { this.hasPassword = hasPassword; }

    public boolean isGoogleLinked() { return googleLinked; }
    public void setGoogleLinked(boolean googleLinked) { this.googleLinked = googleLinked; }

    public String getStudentStatus() { return studentStatus == null ? "unanswered" : studentStatus; }
    public void setStudentStatus(String studentStatus) { this.studentStatus = studentStatus; }

    public String getStudentRejectReason() { return studentRejectReason == null ? "" : studentRejectReason; }
    public void setStudentRejectReason(String studentRejectReason) { this.studentRejectReason = studentRejectReason; }

    public int getDiscountPercent() { return discountPercent; }
    public void setDiscountPercent(int discountPercent) { this.discountPercent = discountPercent; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getOtp() { return otp; }
    public void setOtp(String otp) { this.otp = otp; }

    public String getAvatar() { return avatar; }
    public void setAvatar(String avatar) { this.avatar = avatar; }

    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }

    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }

    public boolean isAdmin() {
        return ROLE_ADMIN.equalsIgnoreCase(role);
    }
}
