package com.example.myapplication.ui.admin;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;

import com.example.myapplication.R;
import com.example.myapplication.data.api.ApiClient;
import com.example.myapplication.data.model.Booking;
import com.example.myapplication.databinding.ActivityAdminDashboardBinding;
import com.example.myapplication.ui.adapter.TicketAdapter;
import com.example.myapplication.ui.auth.LoginActivity;
import com.example.myapplication.ui.ticket.TicketDetailActivity;
import com.example.myapplication.utils.FileSaver;
import com.example.myapplication.utils.SessionStore;
import com.example.myapplication.utils.UiUtils;
import com.example.myapplication.viewmodel.BookingViewModel;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class AdminDashboardActivity extends AppCompatActivity {
    private BookingViewModel viewModel;
    private ActivityAdminDashboardBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminDashboardBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.cardManageCourts.setOnClickListener(v ->
                startActivity(new Intent(this, ManageCourtsActivity.class)));
        binding.cardDashboard.setOnClickListener(v ->
                startActivity(new Intent(this, DashboardActivity.class)));
        binding.btnExportReport.setOnClickListener(v -> exportReport());

        // Hóa đơn chờ kiểm duyệt: bấm vào để xem / duyệt / hủy
        TicketAdapter adapter = new TicketAdapter(this::showInvoiceActions);
        binding.rvInvoices.setAdapter(adapter);

        viewModel = new ViewModelProvider(this).get(BookingViewModel.class);
        viewModel.getPendingBookings().observe(this, adapter::submit);
        viewModel.getError().observe(this, msg -> {
            if (msg != null && !msg.isEmpty()) Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        });

        addAdminExtraButtons();
        addLogoutButton();
    }

    @Override
    protected void onResume() {
        super.onResume();
        viewModel.loadPendingBookings();
    }

    // ---------- Duyệt / thu tiền / hủy hóa đơn ----------
    private void showInvoiceActions(Booking b) {
        String[] items = {
                getString(R.string.invoice_view_ticket),
                getString(R.string.invoice_approve),
                getString(R.string.btn_collect_at_court),
                getString(R.string.invoice_cancel)};
        new AlertDialog.Builder(this)
                .setTitle(b.getCode() + " - " + b.getCourtName())
                .setItems(items, (d, which) -> {
                    if (which == 0) TicketDetailActivity.start(this, b);
                    else if (which == 1) changeStatus(b, true);
                    else if (which == 2) collectAtCourt(b.getId());
                    else changeStatus(b, false);
                })
                .show();
    }

    private void collectAtCourt(int bookingId) {
        ApiClient.getService().collectBookingAtCourt(bookingId).enqueue(new Callback<Booking>() {
            @Override
            public void onResponse(@NonNull Call<Booking> call, @NonNull Response<Booking> response) {
                if (response.isSuccessful()) {
                    Toast.makeText(AdminDashboardActivity.this, R.string.msg_collected_success, Toast.LENGTH_SHORT).show();
                    viewModel.loadPendingBookings();
                } else {
                    Toast.makeText(AdminDashboardActivity.this, "Ghi nhận thu thất bại (" + response.code() + ")", Toast.LENGTH_LONG).show();
                }
            }
            @Override
            public void onFailure(@NonNull Call<Booking> call, @NonNull Throwable t) {
                Toast.makeText(AdminDashboardActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void addAdminExtraButtons() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = UiUtils.dp(this, 8);

        Button btnStudents = makeMiniBtn(R.string.admin_student_requests);
        btnStudents.setOnClickListener(v -> openStudentRequests());
        Button btnCheckIn = makeMiniBtn(R.string.admin_scan_qr);
        btnCheckIn.setOnClickListener(v -> openCheckInDialog());

        row.addView(btnStudents, new LinearLayout.LayoutParams(0, UiUtils.dp(this, 48), 1f));
        row.addView(btnCheckIn, new LinearLayout.LayoutParams(0, UiUtils.dp(this, 48), 1f));
        ((LinearLayout) binding.getRoot()).addView(row, rlp);
    }

    private Button makeMiniBtn(int textRes) {
        Button b = new Button(this);
        b.setText(textRes);
        b.setTextSize(12);
        b.setTextColor(ContextCompat.getColor(this, R.color.white));
        b.setBackgroundResource(R.drawable.bg_button_primary);
        return b;
    }

    private void openStudentRequests() {
        ApiClient.getService().getStudentRequests("pending").enqueue(new Callback<java.util.List<com.example.myapplication.data.model.User>>() {
            @Override
            public void onResponse(@NonNull Call<java.util.List<com.example.myapplication.data.model.User>> call,
                                   @NonNull Response<java.util.List<com.example.myapplication.data.model.User>> r) {
                java.util.List<com.example.myapplication.data.model.User> list = r.body();
                if (!r.isSuccessful() || list == null || list.isEmpty()) {
                    Toast.makeText(AdminDashboardActivity.this, "Không có hồ sơ sinh viên chờ duyệt", Toast.LENGTH_SHORT).show();
                    return;
                }
                String[] labels = new String[list.size()];
                for (int i = 0; i < list.size(); i++) {
                    com.example.myapplication.data.model.User u = list.get(i);
                    labels[i] = u.getFullName() + " • MSSV: " + u.getStudentId();
                }
                new AlertDialog.Builder(AdminDashboardActivity.this)
                        .setTitle(R.string.admin_student_requests)
                        .setItems(labels, (d, idx) -> reviewStudent(list.get(idx)))
                        .show();
            }
            @Override
            public void onFailure(@NonNull Call<java.util.List<com.example.myapplication.data.model.User>> call, @NonNull Throwable t) {
                Toast.makeText(AdminDashboardActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void reviewStudent(com.example.myapplication.data.model.User u) {
        new AlertDialog.Builder(this)
                .setTitle(u.getFullName())
                .setMessage("MSSV: " + u.getStudentId() + "\nSĐT: " + u.getPhone())
                .setPositiveButton("Duyệt (-15%)", (d, w) -> sendStudentDecision(u, "approve", ""))
                .setNegativeButton("Từ chối", (d, w) -> sendStudentDecision(u, "reject", "Thẻ sinh viên chưa hợp lệ"))
                .show();
    }

    private void sendStudentDecision(com.example.myapplication.data.model.User u, String action, String reason) {
        java.util.Map<String, String> body = new java.util.HashMap<>();
        body.put("action", action);
        body.put("student_id", u.getStudentId());
        if (!reason.isEmpty()) body.put("reason", reason);
        ApiClient.getService().reviewStudentRequest(u.getId(), body).enqueue(new Callback<com.example.myapplication.data.model.User>() {
            @Override
            public void onResponse(@NonNull Call<com.example.myapplication.data.model.User> c,
                                   @NonNull Response<com.example.myapplication.data.model.User> r) {
                Toast.makeText(AdminDashboardActivity.this,
                        r.isSuccessful() ? "Đã cập nhật hồ sơ sinh viên" : "Thao tác thất bại (" + r.code() + ")",
                        Toast.LENGTH_SHORT).show();
            }
            @Override
            public void onFailure(@NonNull Call<com.example.myapplication.data.model.User> c, @NonNull Throwable t) {
                Toast.makeText(AdminDashboardActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void openCheckInDialog() {
        android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("Nhập mã QR hoặc mã đơn (VD: BK000001)");
        new AlertDialog.Builder(this)
                .setTitle(R.string.admin_scan_qr)
                .setView(et)
                .setPositiveButton("Check-in", (d, w) -> {
                    String val = et.getText().toString().trim();
                    if (val.isEmpty()) return;
                    java.util.Map<String, String> body = new java.util.HashMap<>();
                    body.put("qr_token", val);
                    body.put("booking_code", val);
                    ApiClient.getService().checkInBooking(body).enqueue(new Callback<com.google.gson.JsonObject>() {
                        @Override
                        public void onResponse(@NonNull Call<com.google.gson.JsonObject> c,
                                               @NonNull Response<com.google.gson.JsonObject> r) {
                            if (r.isSuccessful() && r.body() != null) {
                                boolean dup = r.body().has("already_checked_in") && r.body().get("already_checked_in").getAsBoolean();
                                String ts = r.body().has("checked_in_at") ? r.body().get("checked_in_at").getAsString() : "";
                                Toast.makeText(AdminDashboardActivity.this,
                                        dup ? "Vé đã check-in lúc " + ts : getString(R.string.msg_checkin_success),
                                        Toast.LENGTH_LONG).show();
                            } else if (r.code() == 402) {
                                Toast.makeText(AdminDashboardActivity.this,
                                        "Vé chưa thanh toán! Vui lòng ghi nhận thu tiền tại quầy trước.", Toast.LENGTH_LONG).show();
                            } else {
                                Toast.makeText(AdminDashboardActivity.this, "Check-in thất bại (" + r.code() + ")", Toast.LENGTH_LONG).show();
                            }
                        }
                        @Override
                        public void onFailure(@NonNull Call<com.google.gson.JsonObject> c, @NonNull Throwable t) {
                            Toast.makeText(AdminDashboardActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void changeStatus(Booking b, boolean approve) {
        Call<Booking> call = approve
                ? ApiClient.getService().approveBooking(b.getId())
                : ApiClient.getService().cancelBooking(b.getId());
        call.enqueue(new Callback<Booking>() {
            @Override
            public void onResponse(@NonNull Call<Booking> c, @NonNull Response<Booking> r) {
                if (r.isSuccessful()) {
                    Toast.makeText(AdminDashboardActivity.this,
                            approve ? R.string.msg_invoice_approved : R.string.msg_invoice_cancelled,
                            Toast.LENGTH_SHORT).show();
                    viewModel.loadPendingBookings(); // danh sách chờ duyệt cập nhật lại
                } else {
                    Toast.makeText(AdminDashboardActivity.this,
                            "Thao tác thất bại (" + r.code() + ")", Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<Booking> c, @NonNull Throwable t) {
                Toast.makeText(AdminDashboardActivity.this,
                        "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    // ---------- Xuất báo cáo (CSV, mở được bằng Excel) ----------
    private void exportReport() {
        binding.btnExportReport.setEnabled(false);
        ApiClient.getService().exportReport().enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(@NonNull Call<ResponseBody> c, @NonNull Response<ResponseBody> r) {
                binding.btnExportReport.setEnabled(true);
                if (!r.isSuccessful() || r.body() == null) {
                    Toast.makeText(AdminDashboardActivity.this,
                            "Xuất báo cáo thất bại (" + r.code() + ")", Toast.LENGTH_LONG).show();
                    return;
                }
                try {
                    String name = "bao_cao_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                            .format(new Date()) + ".csv";
                    String where = FileSaver.saveToDownloads(AdminDashboardActivity.this,
                            name, "text/csv", r.body().bytes());
                    Toast.makeText(AdminDashboardActivity.this,
                            getString(R.string.msg_report_saved, where), Toast.LENGTH_LONG).show();
                } catch (IOException e) {
                    Toast.makeText(AdminDashboardActivity.this,
                            "Không lưu được file: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<ResponseBody> c, @NonNull Throwable t) {
                binding.btnExportReport.setEnabled(true);
                Toast.makeText(AdminDashboardActivity.this,
                        "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    // ---------- Đăng xuất (layout chưa có nút nên thêm bằng code) ----------
    private void addLogoutButton() {
        Button logout = new Button(this);
        logout.setText(R.string.btn_logout);
        logout.setTextColor(ContextCompat.getColor(this, R.color.white));
        logout.setBackgroundResource(R.drawable.bg_button_primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiUtils.dp(this, 48));
        lp.topMargin = UiUtils.dp(this, 8);
        ((LinearLayout) binding.getRoot()).addView(logout, lp);
        logout.setOnClickListener(v -> {
            SessionStore.clear(this);
            Intent i = new Intent(this, LoginActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
        });
    }
}
