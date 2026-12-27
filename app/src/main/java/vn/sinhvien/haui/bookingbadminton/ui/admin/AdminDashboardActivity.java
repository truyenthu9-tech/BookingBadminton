package vn.sinhvien.haui.bookingbadminton.ui.admin;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.data.api.ApiClient;
import vn.sinhvien.haui.bookingbadminton.data.model.Booking;
import vn.sinhvien.haui.bookingbadminton.data.model.User;
import vn.sinhvien.haui.bookingbadminton.databinding.ActivityAdminDashboardBinding;
import vn.sinhvien.haui.bookingbadminton.ui.adapter.TicketAdapter;
import vn.sinhvien.haui.bookingbadminton.ui.auth.LoginActivity;
import vn.sinhvien.haui.bookingbadminton.ui.ticket.TicketDetailActivity;
import vn.sinhvien.haui.bookingbadminton.utils.FileSaver;
import vn.sinhvien.haui.bookingbadminton.utils.SessionStore;
import vn.sinhvien.haui.bookingbadminton.viewmodel.BookingViewModel;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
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

        binding.cardStudentRequests.setOnClickListener(v ->
                startActivity(new Intent(this, AdminStudentApprovalActivity.class)));
        binding.cardScanQr.setOnClickListener(v ->
                startActivity(new Intent(this, AdminCheckInActivity.class)));
        binding.cardManageCourts.setOnClickListener(v ->
                startActivity(new Intent(this, ManageCourtsActivity.class)));
        binding.cardDashboard.setOnClickListener(v ->
                startActivity(new Intent(this, DashboardActivity.class)));
        binding.btnExportReport.setOnClickListener(v -> exportReport());
        binding.btnLogout.setOnClickListener(v -> logout());

        // Hóa đơn chờ kiểm duyệt: bấm vào để xem / duyệt / thu tiền / hủy
        TicketAdapter adapter = new TicketAdapter(this::showInvoiceActions);
        binding.rvInvoices.setAdapter(adapter);

        viewModel = new ViewModelProvider(this).get(BookingViewModel.class);
        viewModel.getPendingBookings().observe(this, adapter::submit);
        viewModel.getError().observe(this, msg -> {
            if (msg != null && !msg.isEmpty()) Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        viewModel.loadPendingBookings();
        refreshPendingStudentCount();
    }

    private void refreshPendingStudentCount() {
        ApiClient.getService().getStudentRequests("pending").enqueue(new Callback<List<User>>() {
            @Override
            public void onResponse(@NonNull Call<List<User>> call, @NonNull Response<List<User>> response) {
                int count = (response.isSuccessful() && response.body() != null) ? response.body().size() : 0;
                if (count > 0) {
                    binding.tvPendingStudentsBadge.setText(count + " chờ");
                    binding.tvPendingStudentsBadge.setVisibility(View.VISIBLE);
                } else {
                    binding.tvPendingStudentsBadge.setVisibility(View.GONE);
                }
            }

            @Override
            public void onFailure(@NonNull Call<List<User>> call, @NonNull Throwable t) {
                // Không làm gián đoạn dashboard khi kiểm tra badge
            }
        });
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
                    viewModel.loadPendingBookings();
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

    private void logout() {
        SessionStore.clear(this);
        Intent i = new Intent(this, LoginActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i);
    }
}
