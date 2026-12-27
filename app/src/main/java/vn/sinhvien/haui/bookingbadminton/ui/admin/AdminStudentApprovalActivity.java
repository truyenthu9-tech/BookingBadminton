package vn.sinhvien.haui.bookingbadminton.ui.admin;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.data.api.ApiClient;
import vn.sinhvien.haui.bookingbadminton.data.model.User;
import vn.sinhvien.haui.bookingbadminton.databinding.ActivityAdminStudentApprovalBinding;
import vn.sinhvien.haui.bookingbadminton.databinding.ItemStudentRequestBinding;
import vn.sinhvien.haui.bookingbadminton.utils.UiUtils;

public class AdminStudentApprovalActivity extends AppCompatActivity {

    private ActivityAdminStudentApprovalBinding binding;
    private StudentRequestAdapter adapter;
    private final List<User> allItems = new ArrayList<>();
    private String currentStatus = "pending";
    private String searchQuery = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminStudentApprovalBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnRefresh.setOnClickListener(v -> loadRequests());
        binding.btnEmptyReload.setOnClickListener(v -> loadRequests());

        adapter = new StudentRequestAdapter();
        binding.rvStudents.setAdapter(adapter);

        binding.chipGroupFilter.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            if (id == R.id.chipPending) currentStatus = "pending";
            else if (id == R.id.chipVerified) currentStatus = "verified";
            else if (id == R.id.chipRejected) currentStatus = "rejected";
            else currentStatus = "all";
            loadRequests();
        });

        binding.etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                applyFilter();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        loadRequests();
    }

    private void loadRequests() {
        showLoading(true);
        ApiClient.getService().getStudentRequests(currentStatus).enqueue(new Callback<List<User>>() {
            @Override
            public void onResponse(@NonNull Call<List<User>> call, @NonNull Response<List<User>> response) {
                showLoading(false);
                if (!response.isSuccessful() || response.body() == null) {
                    Toast.makeText(AdminStudentApprovalActivity.this,
                            "Không tải được danh sách (" + response.code() + ")", Toast.LENGTH_LONG).show();
                    allItems.clear();
                    applyFilter();
                    return;
                }
                allItems.clear();
                allItems.addAll(response.body());
                applyFilter();
            }

            @Override
            public void onFailure(@NonNull Call<List<User>> call, @NonNull Throwable t) {
                showLoading(false);
                Toast.makeText(AdminStudentApprovalActivity.this,
                        "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
                allItems.clear();
                applyFilter();
            }
        });
    }

    private void applyFilter() {
        List<User> filtered = new ArrayList<>();
        for (User u : allItems) {
            if (searchQuery.isEmpty()) {
                filtered.add(u);
                continue;
            }
            String name = safe(u.getFullName()).toLowerCase(Locale.ROOT);
            String sid = safe(u.getStudentId()).toLowerCase(Locale.ROOT);
            String phone = safe(u.getPhone()).toLowerCase(Locale.ROOT);
            String email = safe(u.getEmail()).toLowerCase(Locale.ROOT);
            if (name.contains(searchQuery) || sid.contains(searchQuery)
                    || phone.contains(searchQuery) || email.contains(searchQuery)) {
                filtered.add(u);
            }
        }
        binding.tvCountBadge.setText(String.valueOf(filtered.size()));
        adapter.submitList(filtered);
        binding.layoutEmpty.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
        binding.rvStudents.setVisibility(filtered.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void showLoading(boolean loading) {
        binding.layoutLoading.setVisibility(loading ? View.VISIBLE : View.GONE);
        binding.btnRefresh.setEnabled(!loading);
        if (loading) {
            binding.layoutEmpty.setVisibility(View.GONE);
            binding.rvStudents.setVisibility(View.GONE);
        }
    }

    private void confirmApprove(User u, View triggerView) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Xác nhận duyệt sinh viên?")
                .setMessage("Họ tên: " + safe(u.getFullName())
                        + "\nMSSV: " + safe(u.getStudentId())
                        + "\nSĐT: " + safe(u.getPhone())
                        + "\n\nTài khoản sẽ được kích hoạt ưu đãi giảm 15% cho các đơn đặt sân.")
                .setPositiveButton(R.string.admin_student_btn_approve, (d, w) ->
                        sendStudentDecision(u, "approve", "", triggerView))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openRejectDialog(User u, View triggerView) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = UiUtils.dp(this, 20);
        container.setPadding(pad, UiUtils.dp(this, 8), pad, 0);

        ChipGroup presets = new ChipGroup(this);
        presets.setSingleSelection(true);
        String[] reasons = {
                getString(R.string.admin_student_reject_default),
                "MSSV không khớp thông tin",
                "Chưa xuất trình thẻ SV tại quầy"
        };

        TextInputLayout til = new TextInputLayout(this, null,
                com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint(getString(R.string.admin_student_reject_hint));
        TextInputEditText etReason = new TextInputEditText(til.getContext());
        etReason.setText(reasons[0]);
        etReason.setMinHeight(UiUtils.dp(this, 48));
        til.addView(etReason);

        for (String r : reasons) {
            Chip chip = new Chip(this);
            chip.setText(r);
            chip.setCheckable(true);
            chip.setOnClickListener(v -> {
                etReason.setText(r);
                etReason.setSelection(r.length());
            });
            presets.addView(chip);
        }

        LinearLayout.LayoutParams tilLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tilLp.topMargin = UiUtils.dp(this, 10);
        container.addView(presets);
        container.addView(til, tilLp);

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.admin_student_reject_title)
                .setMessage(safe(u.getFullName()) + " • MSSV: " + safe(u.getStudentId()))
                .setView(container)
                .setPositiveButton(R.string.admin_student_btn_reject, (d, w) -> {
                    String reason = etReason.getText() == null ? "" : etReason.getText().toString().trim();
                    if (reason.isEmpty()) reason = getString(R.string.admin_student_reject_default);
                    sendStudentDecision(u, "reject", reason, triggerView);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void sendStudentDecision(User u, String action, String reason, View triggerView) {
        adapter.setBusyUserId(u.getId());
        Map<String, String> body = new HashMap<>();
        body.put("action", action);
        body.put("student_id", safe(u.getStudentId()));
        if (!reason.isEmpty()) body.put("reason", reason);

        ApiClient.getService().reviewStudentRequest(u.getId(), body).enqueue(new Callback<User>() {
            @Override
            public void onResponse(@NonNull Call<User> call, @NonNull Response<User> response) {
                adapter.setBusyUserId(-1);
                if (response.isSuccessful()) {
                    if (triggerView != null) {
                        triggerView.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                    }
                    Toast.makeText(AdminStudentApprovalActivity.this,
                            "approve".equals(action)
                                    ? "Đã duyệt ưu đãi sinh viên (-15%)"
                                    : "Đã từ chối hồ sơ sinh viên",
                            Toast.LENGTH_SHORT).show();
                    loadRequests();
                } else {
                    Toast.makeText(AdminStudentApprovalActivity.this,
                            "Thao tác thất bại (" + response.code() + ")", Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<User> call, @NonNull Throwable t) {
                adapter.setBusyUserId(-1);
                Toast.makeText(AdminStudentApprovalActivity.this,
                        "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private String initialsOf(String fullName) {
        String s = safe(fullName);
        if (s.isEmpty()) return "SV";
        String[] parts = s.split("\\s+");
        if (parts.length == 1) return parts[0].substring(0, Math.min(2, parts[0].length())).toUpperCase(Locale.ROOT);
        return ("" + parts[0].charAt(0) + parts[parts.length - 1].charAt(0)).toUpperCase(Locale.ROOT);
    }

    private class StudentRequestAdapter extends RecyclerView.Adapter<StudentRequestAdapter.VH> {
        private final List<User> items = new ArrayList<>();
        private int busyUserId = -1;

        void submitList(List<User> list) {
            items.clear();
            items.addAll(list);
            notifyDataSetChanged();
        }

        void setBusyUserId(int userId) {
            this.busyUserId = userId;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemStudentRequestBinding b = ItemStudentRequestBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new VH(b);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            User u = items.get(position);
            String status = u.getStudentStatus();
            boolean isBusy = (u.getId() == busyUserId);

            h.b.tvAvatarInitials.setText(initialsOf(u.getFullName()));
            h.b.tvFullName.setText(safe(u.getFullName()).isEmpty() ? "Sinh viên HaUI" : safe(u.getFullName()));

            String email = safe(u.getEmail());
            h.b.tvEmail.setText(email.isEmpty() ? "Tài khoản học viên / sinh viên" : email);

            h.b.tvStudentId.setText(safe(u.getStudentId()).isEmpty() ? "—" : safe(u.getStudentId()));
            h.b.tvPhone.setText(safe(u.getPhone()).isEmpty() ? "—" : safe(u.getPhone()));

            // Status pill styling (color + text for accessibility)
            if ("verified".equalsIgnoreCase(status)) {
                h.b.tvStatusBadge.setText("Đã duyệt • -15%");
                h.b.tvStatusBadge.setBackgroundTintList(ColorStateList.valueOf(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_emerald_50)));
                h.b.tvStatusBadge.setTextColor(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_emerald_700));
                h.b.tvAvatarInitials.setBackgroundTintList(ColorStateList.valueOf(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_emerald_50)));
                h.b.tvAvatarInitials.setTextColor(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_emerald_700));
            } else if ("rejected".equalsIgnoreCase(status)) {
                h.b.tvStatusBadge.setText("Từ chối");
                h.b.tvStatusBadge.setBackgroundTintList(ColorStateList.valueOf(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_red_50)));
                h.b.tvStatusBadge.setTextColor(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_red_700));
                h.b.tvAvatarInitials.setBackgroundTintList(ColorStateList.valueOf(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_red_50)));
                h.b.tvAvatarInitials.setTextColor(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_red_700));
            } else {
                h.b.tvStatusBadge.setText("Chờ duyệt");
                h.b.tvStatusBadge.setBackgroundTintList(ColorStateList.valueOf(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_amber_50)));
                h.b.tvStatusBadge.setTextColor(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_amber_700));
                h.b.tvAvatarInitials.setBackgroundTintList(ColorStateList.valueOf(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_amber_50)));
                h.b.tvAvatarInitials.setTextColor(
                        ContextCompat.getColor(AdminStudentApprovalActivity.this, R.color.admin_amber_700));
            }

            // Reject reason
            String rejectReason = safe(u.getStudentRejectReason());
            if ("rejected".equalsIgnoreCase(status) && !rejectReason.isEmpty()) {
                h.b.tvRejectReason.setVisibility(View.VISIBLE);
                h.b.tvRejectReason.setText("Lý do từ chối: " + rejectReason);
            } else {
                h.b.tvRejectReason.setVisibility(View.GONE);
            }

            // Actions only for pending requests
            boolean isPending = "pending".equalsIgnoreCase(status);
            h.b.layoutActions.setVisibility(isPending ? View.VISIBLE : View.GONE);
            if (isPending) {
                h.b.btnApprove.setEnabled(!isBusy);
                h.b.btnReject.setEnabled(!isBusy);
                h.b.btnApprove.setText(isBusy ? "Đang xử lý…" : getString(R.string.admin_student_btn_approve));
                h.b.btnApprove.setOnClickListener(v -> confirmApprove(u, v));
                h.b.btnReject.setOnClickListener(v -> openRejectDialog(u, v));
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        class VH extends RecyclerView.ViewHolder {
            final ItemStudentRequestBinding b;
            VH(ItemStudentRequestBinding b) {
                super(b.getRoot());
                this.b = b;
            }
        }
    }
}
