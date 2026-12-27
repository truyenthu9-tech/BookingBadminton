package vn.sinhvien.haui.bookingbadminton.ui.auth;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.data.api.ApiClient;
import vn.sinhvien.haui.bookingbadminton.data.model.User;
import vn.sinhvien.haui.bookingbadminton.databinding.ActivityStudentPromptBinding;
import vn.sinhvien.haui.bookingbadminton.utils.AuthRouter;
import vn.sinhvien.haui.bookingbadminton.utils.SessionStore;

import java.util.HashMap;
import java.util.Map;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/** Màn hỏi sinh viên sau lần tạo tài khoản đầu tiên (không hỏi lại khi đã lưu trên server). */
public class StudentPromptActivity extends AppCompatActivity {
    private ActivityStudentPromptBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityStudentPromptBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        // Gợi ý mã cũ nếu là tài khoản chuyển đổi từ bản trước
        String legacy = SessionStore.legacyLogin(this);
        if (!legacy.isEmpty() && !"admin".equalsIgnoreCase(legacy)) {
            binding.etStudentId.setText(legacy);
        }

        binding.btnYesStudent.setOnClickListener(v -> {
            binding.layoutChoice.setVisibility(View.GONE);
            binding.layoutStudentForm.setVisibility(View.VISIBLE);
            binding.etStudentId.requestFocus();
        });

        binding.btnNoStudent.setOnClickListener(v -> submitChoice(false, null));

        binding.tvBackToRegular.setOnClickListener(v -> {
            binding.layoutStudentForm.setVisibility(View.GONE);
            binding.layoutChoice.setVisibility(View.VISIBLE);
            binding.tilStudentId.setError(null);
        });

        binding.btnSubmitStudent.setOnClickListener(v -> {
            String sid = binding.etStudentId.getText() == null
                    ? "" : binding.etStudentId.getText().toString().trim();
            if (sid.isEmpty()) {
                binding.tilStudentId.setError(getString(R.string.err_required));
                return;
            }
            binding.tilStudentId.setError(null);
            submitChoice(true, sid);
        });
    }

    private void submitChoice(boolean isStudent, String studentId) {
        setLoading(true);
        Map<String, Object> body = new HashMap<>();
        body.put("is_student", isStudent);
        if (isStudent && studentId != null) {
            body.put("student_id", studentId);
        }
        ApiClient.getService().updateStudentStatus(body).enqueue(new Callback<User>() {
            @Override
            public void onResponse(@NonNull Call<User> call, @NonNull Response<User> response) {
                setLoading(false);
                if (response.isSuccessful() && response.body() != null) {
                    SessionStore.saveUser(StudentPromptActivity.this, response.body());
                    AuthRouter.navigateAndClear(StudentPromptActivity.this);
                } else {
                    Toast.makeText(StudentPromptActivity.this,
                            "Không lưu được lựa chọn (" + response.code() + ")", Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<User> call, @NonNull Throwable t) {
                setLoading(false);
                Toast.makeText(StudentPromptActivity.this,
                        "Lỗi kết nối, vui lòng thử lại: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void setLoading(boolean loading) {
        binding.progressBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        binding.btnYesStudent.setEnabled(!loading);
        binding.btnNoStudent.setEnabled(!loading);
        binding.btnSubmitStudent.setEnabled(!loading);
        binding.tvBackToRegular.setEnabled(!loading);
    }
}
