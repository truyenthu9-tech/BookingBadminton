package vn.sinhvien.haui.bookingbadminton.ui.auth;

import android.content.Intent;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.exceptions.NoCredentialException;

import vn.sinhvien.haui.bookingbadminton.BuildConfig;
import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.data.api.ApiClient;
import vn.sinhvien.haui.bookingbadminton.data.model.User;
import vn.sinhvien.haui.bookingbadminton.databinding.ActivityLoginBinding;
import vn.sinhvien.haui.bookingbadminton.utils.AuthRouter;
import vn.sinhvien.haui.bookingbadminton.utils.SessionStore;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.HashMap;
import java.util.Map;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class LoginActivity extends AppCompatActivity {
    private ActivityLoginBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (SessionStore.isLoggedIn(this)) {
            AuthRouter.navigateAndClear(this);
            return;
        }

        binding = ActivityLoginBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.btnLogin.setOnClickListener(v -> attemptLogin());
        binding.tvGoToRegister.setOnClickListener(v ->
                startActivity(new Intent(this, RegisterActivity.class)));
        binding.tvForgotPassword.setOnClickListener(v -> showForgotPasswordDialog());

        boolean googleReady = BuildConfig.GOOGLE_WEB_CLIENT_ID != null
                && !BuildConfig.GOOGLE_WEB_CLIENT_ID.trim().isEmpty();
        if (!googleReady) {
            binding.btnGoogleSignIn.setAlpha(0.5f);
        }
        binding.btnGoogleSignIn.setOnClickListener(v -> {
            if (!googleReady) {
                Toast.makeText(this, R.string.msg_google_not_configured, Toast.LENGTH_LONG).show();
                return;
            }
            startGoogleSignIn();
        });
    }

    private void attemptLogin() {
        String id = text(binding.etStudentId.getText());
        String pw = text(binding.etPassword.getText());

        binding.tilStudentId.setError(id.isEmpty() ? getString(R.string.err_required) : null);
        binding.tilPassword.setError(pw.isEmpty() ? getString(R.string.err_required) : null);
        if (id.isEmpty() || pw.isEmpty()) return;

        binding.btnLogin.setEnabled(false);
        ApiClient.getService().login(new User(id, pw)).enqueue(new Callback<User>() {
            @Override
            public void onResponse(@NonNull Call<User> call, @NonNull Response<User> response) {
                binding.btnLogin.setEnabled(true);
                User u = response.body();
                if (response.isSuccessful() && u != null) {
                    SessionStore.saveUser(LoginActivity.this, u);
                    AuthRouter.navigateAndClear(LoginActivity.this);
                } else {
                    Toast.makeText(LoginActivity.this, extractMessage(response), Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<User> call, @NonNull Throwable t) {
                binding.btnLogin.setEnabled(true);
                Toast.makeText(LoginActivity.this, "Không kết nối được server: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void startGoogleSignIn() {
        binding.btnGoogleSignIn.setEnabled(false);
        // Dùng GetSignInWithGoogleOption chuẩn cho nút bấm tường minh "Tiếp tục với Google"
        GetSignInWithGoogleOption signInOption =
                new GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                        .build();
        GetCredentialRequest request = new GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build();
        CredentialManager cm = CredentialManager.create(this);
        cm.getCredentialAsync(this, request, new CancellationSignal(),
                ContextCompat.getMainExecutor(this),
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(GetCredentialResponse result) {
                        Credential cred = result.getCredential();
                        if (cred instanceof CustomCredential
                                && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(cred.getType())) {
                            GoogleIdTokenCredential gCred = GoogleIdTokenCredential.createFrom(cred.getData());
                            sendGoogleTokenToServer(gCred.getIdToken());
                        } else {
                            binding.btnGoogleSignIn.setEnabled(true);
                            Toast.makeText(LoginActivity.this, R.string.error_generic, Toast.LENGTH_LONG).show();
                        }
                    }

                    @Override
                    public void onError(@NonNull GetCredentialException e) {
                        binding.btnGoogleSignIn.setEnabled(true);
                        android.util.Log.e("GoogleSignIn", "type=" + e.getType() + " msg=" + e.getMessage(), e);
                        String detail = e.getMessage() == null ? "" : e.getMessage();
                        if (e instanceof GetCredentialCancellationException) {
                            String msg = detail.isEmpty()
                                    ? getString(R.string.msg_google_cancelled)
                                    : getString(R.string.msg_google_cancelled) + " (" + detail + ")";
                            Toast.makeText(LoginActivity.this, msg, Toast.LENGTH_LONG).show();
                        } else if (e instanceof NoCredentialException) {
                            Toast.makeText(LoginActivity.this,
                                    "Không có tài khoản Google khả dụng (" + detail + ")",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(LoginActivity.this, "Google Sign-In lỗi: " + detail, Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    private void sendGoogleTokenToServer(String idToken) {
        binding.btnGoogleSignIn.setText("Đang đăng nhập...");
        Map<String, String> body = new HashMap<>();
        body.put("id_token", idToken);
        ApiClient.getService().googleLogin(body).enqueue(new Callback<User>() {
            @Override
            public void onResponse(@NonNull Call<User> call, @NonNull Response<User> response) {
                binding.btnGoogleSignIn.setText(R.string.btn_google_sign_in);
                binding.btnGoogleSignIn.setEnabled(true);
                if (response.isSuccessful() && response.body() != null) {
                    SessionStore.saveUser(LoginActivity.this, response.body());
                    AuthRouter.navigateAndClear(LoginActivity.this);
                } else {
                    Toast.makeText(LoginActivity.this, extractMessage(response), Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<User> call, @NonNull Throwable t) {
                binding.btnGoogleSignIn.setText(R.string.btn_google_sign_in);
                binding.btnGoogleSignIn.setEnabled(true);
                Toast.makeText(LoginActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showForgotPasswordDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad / 2, pad, 0);

        EditText etPhone = new EditText(this);
        etPhone.setHint(R.string.hint_phone);
        etPhone.setInputType(InputType.TYPE_CLASS_PHONE);
        form.addView(etPhone);

        EditText etOtp = new EditText(this);
        etOtp.setHint(R.string.hint_otp);
        etOtp.setInputType(InputType.TYPE_CLASS_NUMBER);
        form.addView(etOtp);

        EditText etNewPw = new EditText(this);
        etNewPw.setHint(R.string.hint_password);
        etNewPw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(etNewPw);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.forgot_password_title)
                .setView(form)
                .setNeutralButton(R.string.btn_send_otp, null)
                .setPositiveButton(R.string.btn_save, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dlg.show();

        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            String phone = text(etPhone.getText());
            if (phone.isEmpty()) { etPhone.setError(getString(R.string.err_required)); return; }
            Map<String, String> body = new HashMap<>();
            body.put("phone", phone);
            body.put("purpose", "reset_password");
            ApiClient.getService().sendOtp(body).enqueue(new Callback<JsonObject>() {
                @Override
                public void onResponse(@NonNull Call<JsonObject> c, @NonNull Response<JsonObject> r) {
                    Toast.makeText(LoginActivity.this,
                            r.isSuccessful() ? getString(R.string.msg_otp_sent) : extractMessage(r),
                            Toast.LENGTH_LONG).show();
                }
                @Override
                public void onFailure(@NonNull Call<JsonObject> c, @NonNull Throwable t) {
                    Toast.makeText(LoginActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        });

        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String phone = text(etPhone.getText());
            String otp = text(etOtp.getText());
            String pw = text(etNewPw.getText());
            if (phone.isEmpty() || otp.isEmpty() || pw.length() < 6) {
                Toast.makeText(this, "Vui lòng nhập SĐT, OTP và mật khẩu mới (>= 6 ký tự)", Toast.LENGTH_LONG).show();
                return;
            }
            Map<String, String> body = new HashMap<>();
            body.put("phone", phone);
            body.put("otp", otp);
            body.put("new_password", pw);
            ApiClient.getService().forgotPassword(body).enqueue(new Callback<JsonObject>() {
                @Override
                public void onResponse(@NonNull Call<JsonObject> c, @NonNull Response<JsonObject> r) {
                    if (r.isSuccessful()) {
                        dlg.dismiss();
                        Toast.makeText(LoginActivity.this, R.string.msg_forgot_password_success, Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(LoginActivity.this, extractMessage(r), Toast.LENGTH_LONG).show();
                    }
                }
                @Override
                public void onFailure(@NonNull Call<JsonObject> c, @NonNull Throwable t) {
                    Toast.makeText(LoginActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private String extractMessage(Response<?> response) {
        try {
            if (response.errorBody() != null) {
                JsonObject obj = JsonParser.parseString(response.errorBody().string()).getAsJsonObject();
                if (obj.has("message")) return obj.get("message").getAsString();
            }
        } catch (Exception ignored) {}
        return "Yêu cầu thất bại (" + response.code() + ")";
    }

    private static String text(CharSequence cs) { return cs == null ? "" : cs.toString().trim(); }
}
