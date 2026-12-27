package vn.sinhvien.haui.bookingbadminton.ui.home;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.Patterns;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.gson.JsonObject;

import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.data.api.ApiClient;
import vn.sinhvien.haui.bookingbadminton.data.model.User;
import vn.sinhvien.haui.bookingbadminton.databinding.FragmentAccountBinding;
import vn.sinhvien.haui.bookingbadminton.ui.auth.LoginActivity;
import vn.sinhvien.haui.bookingbadminton.utils.SessionStore;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/** Tab "Tài khoản": xem/sửa thông tin cá nhân và đổi ảnh đại diện. */
public class AccountFragment extends Fragment {

    private static final Pattern PHONE = Pattern.compile("^(\\+?84|0)\\d{9,10}$");

    private FragmentAccountBinding binding;
    private boolean uploadingAvatar = false; // chống gửi 2 yêu cầu tải ảnh cùng lúc

    private final ActivityResultLauncher<PickVisualMediaRequest> pickAvatar =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) onAvatarPicked(uri);
            });

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle state) {
        binding = FragmentAccountBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context c = requireContext();

        renderProfile(c);

        View.OnClickListener picker = v -> pickAvatar.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build());
        binding.ivAvatar.setOnClickListener(picker);
        binding.btnChangeAvatar.setOnClickListener(picker);

        binding.btnVerifyStudent.setOnClickListener(v -> openStudentVerification());
        binding.promoStudentBadge.setOnClickListener(v -> openStudentVerification());
        binding.btnEdit.setOnClickListener(v -> showEditDialog(c));
        binding.tvStudentId.setOnClickListener(v -> openStudentVerification());
        binding.btnLogout.setOnClickListener(v -> performLogout());
    }

    private void openStudentVerification() {
        Context c = requireContext();
        String st = SessionStore.studentStatus(c);
        if ("verified".equalsIgnoreCase(st)) {
            Toast.makeText(c, R.string.msg_student_already_verified, Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(new Intent(c, vn.sinhvien.haui.bookingbadminton.ui.auth.StudentPromptActivity.class));
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshMe();
    }

    private void refreshMe() {
        ApiClient.getService().getMe().enqueue(new Callback<User>() {
            @Override
            public void onResponse(@NonNull Call<User> call, @NonNull Response<User> response) {
                if (!isAdded() || binding == null) return;
                if (response.isSuccessful() && response.body() != null) {
                    SessionStore.saveUser(requireContext(), response.body());
                    renderProfile(requireContext());
                }
            }
            @Override
            public void onFailure(@NonNull Call<User> call, @NonNull Throwable t) {}
        });
    }

    private void performLogout() {
        Context c = requireContext();
        ApiClient.getService().logout().enqueue(new Callback<com.google.gson.JsonObject>() {
            @Override
            public void onResponse(@NonNull Call<com.google.gson.JsonObject> call, @NonNull Response<com.google.gson.JsonObject> r) {
                finishLogout(c, false);
            }
            @Override
            public void onFailure(@NonNull Call<com.google.gson.JsonObject> call, @NonNull Throwable t) {
                finishLogout(c, true);
            }
        });
    }

    private void finishLogout(Context c, boolean offline) {
        SessionStore.clear(c);
        if (offline) {
            Toast.makeText(c, R.string.msg_logout_offline, Toast.LENGTH_LONG).show();
        }
        Intent i = new Intent(c, LoginActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i);
    }

    private void renderProfile(Context c) {
        binding.tvName.setText(SessionStore.fullName(c));
        String st = SessionStore.studentStatus(c);
        String sid = SessionStore.studentId(c);
        String stLabel;
        if ("verified".equalsIgnoreCase(st)) {
            stLabel = getString(R.string.student_status_verified) + " (" + sid + ")";
            binding.tvStudentId.setTextColor(ContextCompat.getColor(c, R.color.primary));
            binding.btnVerifyStudent.setText(R.string.account_verify_student_verified);
            binding.btnVerifyStudent.setIconResource(R.drawable.ic_check_circle);
            binding.btnVerifyStudent.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.primary_light)));
            binding.btnVerifyStudent.setTextColor(ContextCompat.getColor(c, R.color.primary_dark));
            binding.btnVerifyStudent.setIconTint(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.primary_dark)));
        } else if ("pending".equalsIgnoreCase(st)) {
            stLabel = getString(R.string.student_status_pending) + " • " + sid;
            binding.tvStudentId.setTextColor(ContextCompat.getColor(c, R.color.promo_amber_text));
            binding.btnVerifyStudent.setText(R.string.account_verify_student_pending);
            binding.btnVerifyStudent.setIconResource(R.drawable.ic_school);
            binding.btnVerifyStudent.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.promo_amber_bg)));
            binding.btnVerifyStudent.setTextColor(ContextCompat.getColor(c, R.color.promo_amber_text));
            binding.btnVerifyStudent.setIconTint(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.promo_amber_text)));
        } else if ("rejected".equalsIgnoreCase(st)) {
            String reason = SessionStore.studentRejectReason(c);
            stLabel = getString(R.string.student_status_rejected)
                    + (reason.isEmpty() ? "" : ": " + reason) + " (chạm để gửi lại)";
            binding.tvStudentId.setTextColor(ContextCompat.getColor(c, R.color.error));
            binding.btnVerifyStudent.setText(R.string.account_verify_student_resubmit);
            binding.btnVerifyStudent.setIconResource(R.drawable.ic_school);
            binding.btnVerifyStudent.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.promo_red)));
            binding.btnVerifyStudent.setTextColor(ContextCompat.getColor(c, R.color.white));
            binding.btnVerifyStudent.setIconTint(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.white)));
        } else {
            stLabel = getString(R.string.student_status_declined);
            binding.tvStudentId.setTextColor(ContextCompat.getColor(c, R.color.text_secondary));
            binding.btnVerifyStudent.setText(R.string.account_verify_student);
            binding.btnVerifyStudent.setIconResource(R.drawable.ic_school);
            binding.btnVerifyStudent.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.promo_red)));
            binding.btnVerifyStudent.setTextColor(ContextCompat.getColor(c, R.color.white));
            binding.btnVerifyStudent.setIconTint(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.white)));
        }
        binding.tvStudentId.setText(stLabel);
        binding.tvEmail.setText(SessionStore.email(c));
        String phone = SessionStore.phone(c);
        binding.tvPhone.setText(phone.isEmpty() ? getString(R.string.hint_phone) + ": -"
                : getString(R.string.hint_phone) + ": " + phone);

        Bitmap bmp = decodeAvatar(SessionStore.avatar(c));
        if (bmp != null) {
            binding.ivAvatar.setImageBitmap(bmp);
        } else {
            binding.ivAvatar.setImageResource(R.drawable.ic_badminton_court);
        }
    }

    // ---------- Ảnh đại diện ----------
    private void onAvatarPicked(Uri uri) {
        if (uploadingAvatar) return;
        Bitmap bmp = readScaledBitmap(uri, 512);
        if (bmp == null) {
            Toast.makeText(requireContext(), R.string.err_avatar_pick, Toast.LENGTH_LONG).show();
            return;
        }
        byte[] jpeg = toJpeg(bmp, 256);
        if (jpeg == null) {
            Toast.makeText(requireContext(), R.string.err_avatar_pick, Toast.LENGTH_LONG).show();
            return;
        }
        Map<String, String> body = new HashMap<>();
        body.put("image_base64", Base64.encodeToString(jpeg, Base64.NO_WRAP));

        uploadingAvatar = true;
        ApiClient.getService().uploadAvatar(SessionStore.userId(requireContext()), body)
                .enqueue(new Callback<User>() {
                    @Override
                    public void onResponse(@NonNull Call<User> call, @NonNull Response<User> response) {
                        uploadingAvatar = false;
                        if (response.isSuccessful() && response.body() != null) {
                            String avatar = response.body().getAvatar();
                            SessionStore.updateAvatar(requireContext(), avatar);
                            Bitmap b = decodeAvatar(avatar);
                            if (b != null) binding.ivAvatar.setImageBitmap(b);
                            Toast.makeText(requireContext(), R.string.msg_avatar_uploaded, Toast.LENGTH_SHORT).show();
                        } else {
                            toast("Tải ảnh lên thất bại (" + response.code() + ")");
                        }
                    }

                    @Override
                    public void onFailure(@NonNull Call<User> call, @NonNull Throwable t) {
                        uploadingAvatar = false;
                        toast("Lỗi kết nối: " + t.getMessage());
                    }
                });
    }

    // ---------- Sửa thông tin ----------
    private void showEditDialog(Context c) {
        View view = LayoutInflater.from(c).inflate(R.layout.dialog_edit_profile, null);

        TextInputLayout tilFullName = view.findViewById(R.id.tilFullName);
        TextInputLayout tilEmail = view.findViewById(R.id.tilEmail);
        TextInputLayout tilPhone = view.findViewById(R.id.tilPhone);
        TextInputLayout tilPassword = view.findViewById(R.id.tilPassword);

        TextInputEditText etName = view.findViewById(R.id.etFullName);
        TextInputEditText etEmail = view.findViewById(R.id.etEmail);
        TextInputEditText etPhone = view.findViewById(R.id.etPhone);
        TextInputEditText etPw = view.findViewById(R.id.etPassword);

        MaterialButton btnCancel = view.findViewById(R.id.btnCancel);
        MaterialButton btnSave = view.findViewById(R.id.btnSave);

        etName.setText(SessionStore.fullName(c));
        etEmail.setText(SessionStore.email(c));
        etPhone.setText(SessionStore.phone(c));

        clearErrorOnType(etName, tilFullName);
        clearErrorOnType(etEmail, tilEmail);
        clearErrorOnType(etPw, tilPassword);

        AlertDialog dlg = new MaterialAlertDialogBuilder(c)
                .setView(view)
                .create();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        // Chạm vào ô Số điện thoại -> mở cửa sổ nhỏ nhập SĐT + OTP
        View.OnClickListener openPhoneOtp = v -> showPhoneOtpDialog(c, etName, etEmail, etPhone);
        etPhone.setOnClickListener(openPhoneOtp);
        tilPhone.setOnClickListener(openPhoneOtp);

        btnCancel.setOnClickListener(v -> dlg.dismiss());

        btnSave.setOnClickListener(v -> {
            String name = textOf(etName).trim();
            String email = textOf(etEmail).trim();
            String phone = textOf(etPhone).trim();
            String pw = textOf(etPw);

            boolean valid = true;
            if (name.isEmpty()) {
                tilFullName.setError(getString(R.string.err_required));
                valid = false;
            }
            if (!email.isEmpty() && !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                tilEmail.setError(getString(R.string.err_email_invalid));
                valid = false;
            }
            if (!pw.isEmpty() && pw.length() < 6) {
                tilPassword.setError(getString(R.string.err_password_short));
                valid = false;
            }
            if (!valid) return;

            User u = new User();
            u.setFullName(name);
            u.setEmail(email);
            u.setPhone(phone);
            if (!pw.isEmpty()) u.setPassword(pw);

            btnSave.setEnabled(false); // chống bấm Lưu 2 lần
            ApiClient.getService().updateUser(SessionStore.userId(c), u).enqueue(new Callback<User>() {
                @Override
                public void onResponse(@NonNull Call<User> call, @NonNull Response<User> response) {
                    btnSave.setEnabled(true);
                    if (!isAdded()) return;
                    if (response.isSuccessful()) {
                        SessionStore.updateProfile(c, name, phone, email);
                        renderProfile(c);
                        dlg.dismiss();
                        Toast.makeText(c, R.string.msg_account_saved, Toast.LENGTH_SHORT).show();
                    } else {
                        toast(extractMessage(response) + " (" + response.code() + ")");
                    }
                }

                @Override
                public void onFailure(@NonNull Call<User> call, @NonNull Throwable t) {
                    btnSave.setEnabled(true);
                    if (!isAdded()) return;
                    toast("Lỗi kết nối: " + t.getMessage());
                }
            });
        });

        dlg.show();
    }

    /** Cửa sổ nhỏ đổi/xác thực số điện thoại kèm OTP và nút Gửi lại đếm ngược 10 giây. */
    private void showPhoneOtpDialog(Context c,
                                    TextInputEditText parentName,
                                    TextInputEditText parentEmail,
                                    TextInputEditText parentPhone) {
        View view = LayoutInflater.from(c).inflate(R.layout.dialog_phone_otp, null);

        TextInputLayout tilOtpPhone = view.findViewById(R.id.tilOtpPhone);
        TextInputLayout tilOtpCode = view.findViewById(R.id.tilOtpCode);
        TextInputEditText etOtpPhone = view.findViewById(R.id.etOtpPhone);
        TextInputEditText etOtpCode = view.findViewById(R.id.etOtpCode);
        MaterialButton btnResend = view.findViewById(R.id.btnResendOtp);
        MaterialButton btnCancel = view.findViewById(R.id.btnOtpCancel);
        MaterialButton btnSave = view.findViewById(R.id.btnOtpSave);

        etOtpPhone.setText(textOf(parentPhone).trim());
        etOtpPhone.setSelection(textOf(etOtpPhone).length());

        clearErrorOnType(etOtpPhone, tilOtpPhone);
        clearErrorOnType(etOtpCode, tilOtpCode);

        AlertDialog otpDlg = new MaterialAlertDialogBuilder(c)
                .setView(view)
                .create();
        if (otpDlg.getWindow() != null) {
            otpDlg.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        final CountDownTimer[] timerHolder = new CountDownTimer[1];

        Runnable setResendReady = () -> {
            btnResend.setEnabled(true);
            btnResend.setText(R.string.btn_resend_otp);
            btnResend.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.primary)));
            btnResend.setTextColor(ContextCompat.getColor(c, R.color.white));
        };

        Runnable startCooldown = () -> {
            if (timerHolder[0] != null) timerHolder[0].cancel();
            btnResend.setEnabled(false);
            btnResend.setBackgroundTintList(
                    ColorStateList.valueOf(ContextCompat.getColor(c, R.color.otp_disabled_bg)));
            btnResend.setTextColor(ContextCompat.getColor(c, R.color.otp_disabled_text));
            timerHolder[0] = new CountDownTimer(10_000L, 1_000L) {
                @Override
                public void onTick(long millisUntilFinished) {
                    long sec = (millisUntilFinished + 999L) / 1000L;
                    btnResend.setText(getString(R.string.btn_resend_countdown, (int) sec));
                }

                @Override
                public void onFinish() {
                    setResendReady.run();
                }
            }.start();
        };

        // Trạng thái ban đầu: chưa bấm -> màu xanh
        setResendReady.run();

        btnResend.setOnClickListener(v -> {
            String phone = textOf(etOtpPhone).trim();
            if (!validatePhoneInput(phone, tilOtpPhone)) return;

            startCooldown.run();
            Map<String, String> body = new HashMap<>();
            body.put("phone", phone);
            body.put("purpose", "change_phone");

            ApiClient.getService().sendOtp(body).enqueue(new Callback<JsonObject>() {
                @Override
                public void onResponse(@NonNull Call<JsonObject> call, @NonNull Response<JsonObject> response) {
                    if (!isAdded()) return;
                    if (response.isSuccessful()) {
                        Toast.makeText(c, R.string.msg_otp_sent, Toast.LENGTH_SHORT).show();
                        etOtpCode.requestFocus();
                    } else {
                        String msg = extractMessage(response);
                        if (response.code() != 429) {
                            if (timerHolder[0] != null) timerHolder[0].cancel();
                            setResendReady.run();
                        }
                        tilOtpPhone.setError(msg);
                    }
                }

                @Override
                public void onFailure(@NonNull Call<JsonObject> call, @NonNull Throwable t) {
                    if (!isAdded()) return;
                    if (timerHolder[0] != null) timerHolder[0].cancel();
                    setResendReady.run();
                    toast("Lỗi kết nối: " + t.getMessage());
                }
            });
        });

        btnCancel.setOnClickListener(v -> otpDlg.dismiss());

        btnSave.setOnClickListener(v -> {
            String phone = textOf(etOtpPhone).trim();
            String otp = textOf(etOtpCode).trim();

            boolean ok = validatePhoneInput(phone, tilOtpPhone);
            if (otp.isEmpty()) {
                tilOtpCode.setError(getString(R.string.err_otp_required));
                ok = false;
            } else if (otp.length() != 6) {
                tilOtpCode.setError(getString(R.string.err_otp_length));
                ok = false;
            }
            if (!ok) return;

            String name = textOf(parentName).trim();
            if (name.isEmpty()) name = SessionStore.fullName(c);
            String email = textOf(parentEmail).trim();

            User u = new User();
            u.setFullName(name);
            u.setEmail(email);
            u.setPhone(phone);
            u.setOtp(otp);

            final String finalName = name;
            btnSave.setEnabled(false);
            ApiClient.getService().updateUser(SessionStore.userId(c), u).enqueue(new Callback<User>() {
                @Override
                public void onResponse(@NonNull Call<User> call, @NonNull Response<User> response) {
                    btnSave.setEnabled(true);
                    if (!isAdded()) return;
                    if (response.isSuccessful()) {
                        SessionStore.updateProfile(c, finalName, phone, email);
                        parentPhone.setText(phone);
                        renderProfile(c);
                        otpDlg.dismiss();
                        Toast.makeText(c, R.string.msg_phone_updated, Toast.LENGTH_SHORT).show();
                    } else {
                        String msg = extractMessage(response);
                        if (response.code() == 409) {
                            tilOtpPhone.setError(msg);
                        } else {
                            tilOtpCode.setError(msg);
                        }
                    }
                }

                @Override
                public void onFailure(@NonNull Call<User> call, @NonNull Throwable t) {
                    btnSave.setEnabled(true);
                    if (!isAdded()) return;
                    toast("Lỗi kết nối: " + t.getMessage());
                }
            });
        });

        otpDlg.setOnDismissListener(d -> {
            if (timerHolder[0] != null) timerHolder[0].cancel();
        });

        otpDlg.show();
    }

    private boolean validatePhoneInput(String phone, TextInputLayout til) {
        if (phone.isEmpty()) {
            til.setError(getString(R.string.err_phone_empty));
            return false;
        }
        if (!PHONE.matcher(phone).matches()) {
            til.setError(getString(R.string.err_phone_format));
            return false;
        }
        til.setError(null);
        return true;
    }

    private String textOf(TextInputEditText et) {
        return et.getText() == null ? "" : et.getText().toString();
    }

    private void clearErrorOnType(TextInputEditText et, TextInputLayout til) {
        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (til.getError() != null) til.setError(null);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
    }

    // ---------- Xử lý ảnh ----------
    private Bitmap readScaledBitmap(Uri uri, int maxSize) {
        try (InputStream in = requireContext().getContentResolver().openInputStream(uri)) {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in, null, opts);
            int sample = 1;
            while (opts.outWidth / sample > maxSize || opts.outHeight / sample > maxSize) {
                sample *= 2;
            }
            BitmapFactory.Options decode = new BitmapFactory.Options();
            decode.inSampleSize = sample;
            try (InputStream in2 = requireContext().getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(in2, null, decode);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] toJpeg(Bitmap bmp, int maxSize) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        float scale = Math.min(1f, (float) maxSize / Math.max(w, h));
        Bitmap scaled = (scale < 1f)
                ? Bitmap.createScaledBitmap(bmp, Math.round(w * scale), Math.round(h * scale), true)
                : bmp;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out);
        return out.toByteArray();
    }

    /** Hỗ trợ cả data URI ("data:image/...;base64,...") lẫn base64 thuần. */
    private Bitmap decodeAvatar(String avatar) {
        if (avatar == null || avatar.isEmpty()) return null;
        String b64 = avatar;
        int comma = avatar.indexOf(',');
        if (avatar.startsWith("data:") && comma >= 0) {
            b64 = avatar.substring(comma + 1);
        }
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Exception e) {
            return null;
        }
    }

    private String extractMessage(Response<?> response) {
        try {
            if (response.errorBody() != null) {
                String raw = response.errorBody().string();
                com.google.gson.JsonObject obj =
                        com.google.gson.JsonParser.parseString(raw).getAsJsonObject();
                if (obj.has("message")) return obj.get("message").getAsString();
            }
        } catch (Exception ignored) {
        }
        return "Thao tác thất bại";
    }

    private void toast(String msg) {
        Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
