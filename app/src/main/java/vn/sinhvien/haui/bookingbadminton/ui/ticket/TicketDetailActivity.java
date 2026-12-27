package vn.sinhvien.haui.bookingbadminton.ui.ticket;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.data.api.ApiClient;
import vn.sinhvien.haui.bookingbadminton.data.model.Booking;
import vn.sinhvien.haui.bookingbadminton.data.model.PaymentInfo;
import vn.sinhvien.haui.bookingbadminton.data.model.PaymentStatus;
import vn.sinhvien.haui.bookingbadminton.databinding.ActivityTicketDetailBinding;
import vn.sinhvien.haui.bookingbadminton.ui.components.QRCodeView;
import vn.sinhvien.haui.bookingbadminton.ui.components.StatusBadge;
import vn.sinhvien.haui.bookingbadminton.ui.payment.VnPayWebActivity;
import vn.sinhvien.haui.bookingbadminton.utils.SessionStore;
import vn.sinhvien.haui.bookingbadminton.utils.UiUtils;

import java.util.HashMap;
import java.util.Map;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class TicketDetailActivity extends AppCompatActivity {
    private static final String EXTRA_ID = "id";
    private static final String EXTRA_CODE = "code";
    private static final String EXTRA_COURT = "court";
    private static final String EXTRA_DATE = "date"; // yyyy-MM-dd
    private static final String EXTRA_START = "start";
    private static final String EXTRA_END = "end";
    private static final String EXTRA_STATUS = "status";
    private static final String EXTRA_PAYMENT = "payment";
    private static final String EXTRA_QR = "qr_code";
    private static final String EXTRA_TOTAL = "total_price";

    /** Mở màn chi tiết vé từ một Booking (không cần Booking implement Serializable). */
    public static void start(Context ctx, Booking b) {
        Intent i = new Intent(ctx, TicketDetailActivity.class);
        i.putExtra(EXTRA_ID, b.getId());
        i.putExtra(EXTRA_CODE, b.getCode());
        i.putExtra(EXTRA_COURT, b.getCourtName());
        i.putExtra(EXTRA_DATE, b.getDate());
        i.putExtra(EXTRA_START, b.getStartTime());
        i.putExtra(EXTRA_END, b.getEndTime());
        i.putExtra(EXTRA_STATUS, b.getStatus());
        i.putExtra(EXTRA_PAYMENT, b.getPaymentStatus());
        i.putExtra(EXTRA_QR, b.getQrCode());
        i.putExtra(EXTRA_TOTAL, b.getTotalPrice());
        ctx.startActivity(i);
    }

    private ActivityTicketDetailBinding binding;
    private int bookingId;
    private String bookingStatus;
    private int payingBookingId = 0;

    private final ActivityResultLauncher<Intent> payLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (payingBookingId == 0) return;
                if (result.getResultCode() == RESULT_OK) {
                    checkStatus(payingBookingId);
                } else {
                    binding.btnPayVnPay.setEnabled(true);
                    Toast.makeText(this, R.string.msg_payment_cancelled, Toast.LENGTH_LONG).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityTicketDetailBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.btnBackHome.setOnClickListener(v ->
                vn.sinhvien.haui.bookingbadminton.utils.AuthRouter.navigateAndClear(this));

        Intent in = getIntent();
        bookingId = in.getIntExtra(EXTRA_ID, 0);
        String code = in.getStringExtra(EXTRA_CODE);
        bookingStatus = in.getStringExtra(EXTRA_STATUS);
        String date = UiUtils.toDisplayDate(in.getStringExtra(EXTRA_DATE));
        String start = in.getStringExtra(EXTRA_START);
        String end = in.getStringExtra(EXTRA_END);

        binding.tvBookingCode.setText(code);
        binding.tvCourtName.setText(in.getStringExtra(EXTRA_COURT));
        binding.tvDateSlot.setText(getString(R.string.ticket_date_slot, date, start, end));
        binding.tvValidUntil.setText(end + " " + date);
        StatusBadge.apply(binding.chipStatus, bookingStatus);
        String qrContent = in.getStringExtra(EXTRA_QR);
        if (Booking.STATUS_SUCCESS.equalsIgnoreCase(bookingStatus) && qrContent != null && !qrContent.isEmpty()) {
            binding.ivQrCode.setVisibility(View.VISIBLE);
            QRCodeView.bind(binding.ivQrCode, qrContent);
        } else {
            binding.ivQrCode.setVisibility(View.GONE);
        }

        renderPayment(in.getStringExtra(EXTRA_PAYMENT));

        // Cho phép chủ đơn hủy đơn (khi chưa hủy/hết hạn)
        if (!SessionStore.isAdmin(this) && bookingId > 0
                && (Booking.STATUS_PENDING.equalsIgnoreCase(bookingStatus)
                    || Booking.STATUS_SUCCESS.equalsIgnoreCase(bookingStatus))) {
            addCancelButton(in.getStringExtra(EXTRA_COURT), date + " " + start + " - " + end,
                    in.getDoubleExtra(EXTRA_TOTAL, 0));
        }
    }

    private void addCancelButton(String courtName, String timeInfo, double total) {
        android.widget.Button btnCancel = new android.widget.Button(this);
        btnCancel.setText(R.string.btn_cancel_booking);
        btnCancel.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.error));
        btnCancel.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        if (binding.getRoot() instanceof android.view.ViewGroup) {
            android.view.ViewGroup root = (android.view.ViewGroup) binding.getRoot();
            if (root.getChildCount() > 0 && root.getChildAt(0) instanceof android.widget.LinearLayout) {
                ((android.widget.LinearLayout) root.getChildAt(0)).addView(btnCancel);
            }
        }
        btnCancel.setOnClickListener(v -> new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(R.string.confirm_cancel_title)
                .setMessage(courtName + "\n" + timeInfo + "\nSố tiền: " + UiUtils.formatPrice(total))
                .setPositiveButton(R.string.btn_cancel_booking, (d, w) -> {
                    btnCancel.setEnabled(false);
                    Map<String, String> body = new HashMap<>();
                    body.put("reason", "Khách yêu cầu hủy");
                    ApiClient.getService().cancelMyBooking(bookingId, body).enqueue(new Callback<Booking>() {
                        @Override
                        public void onResponse(@NonNull Call<Booking> call, @NonNull Response<Booking> response) {
                            if (response.isSuccessful() && response.body() != null) {
                                Booking b = response.body();
                                toast(b.isCancelled() ? getString(R.string.msg_cancel_success)
                                        : getString(R.string.msg_cancel_requested));
                                finish();
                            } else {
                                btnCancel.setEnabled(true);
                                toast("Không thể hủy đơn (" + response.code() + ")");
                            }
                        }
                        @Override
                        public void onFailure(@NonNull Call<Booking> call, @NonNull Throwable t) {
                            btnCancel.setEnabled(true);
                            toast("Lỗi kết nối: " + t.getMessage());
                        }
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());
    }

    /** Cập nhật dòng trạng thái thanh toán + nút Thanh toán VNPay. */
    private void renderPayment(String payment) {
        binding.tvPaymentStatus.setText(paymentStatusLabel(payment));
        boolean payable = bookingId > 0
                && !"PAID".equalsIgnoreCase(payment)
                && ("pending".equalsIgnoreCase(bookingStatus) || "success".equalsIgnoreCase(bookingStatus))
                && !SessionStore.isAdmin(this); // admin xem vé thì không thanh toán ở màn này
        binding.btnPayVnPay.setVisibility(payable ? View.VISIBLE : View.GONE);
        binding.btnPayVnPay.setEnabled(payable);
        if (payable) {
            binding.btnPayVnPay.setOnClickListener(v -> startVnPay(bookingId));
        }
    }

    private String paymentStatusLabel(String payment) {
        if (payment == null) return getString(R.string.payment_status_unpaid);
        switch (payment.toUpperCase(java.util.Locale.ROOT)) {
            case "PAID":
                return getString(R.string.payment_status_paid);
            case "PENDING":
                return getString(R.string.payment_status_pending);
            case "FAILED":
                return getString(R.string.payment_status_failed);
            default:
                return getString(R.string.payment_status_unpaid);
        }
    }

    // ---------- Thanh toán VNPay ----------
    private void startVnPay(int bid) {
        binding.btnPayVnPay.setEnabled(false);
        Map<String, Object> body = new HashMap<>();
        body.put("booking_id", bid);
        ApiClient.getService().createVnPayPayment(body).enqueue(new Callback<PaymentInfo>() {
            @Override
            public void onResponse(@NonNull Call<PaymentInfo> call, @NonNull Response<PaymentInfo> response) {
                PaymentInfo info = response.body();
                if (response.isSuccessful() && info != null
                        && info.getPaymentUrl() != null && !info.getPaymentUrl().isEmpty()) {
                    payingBookingId = bid;
                    Intent i = new Intent(TicketDetailActivity.this, VnPayWebActivity.class);
                    i.putExtra(VnPayWebActivity.EXTRA_URL, info.getPaymentUrl());
                    payLauncher.launch(i);
                } else {
                    binding.btnPayVnPay.setEnabled(true);
                    toast("Tạo giao dịch thanh toán thất bại (" + response.code() + ")");
                }
            }

            @Override
            public void onFailure(@NonNull Call<PaymentInfo> call, @NonNull Throwable t) {
                binding.btnPayVnPay.setEnabled(true);
                toast("Lỗi kết nối: " + t.getMessage());
            }
        });
    }

    private void checkStatus(int bid) {
        ApiClient.getService().getBooking(bid).enqueue(new Callback<Booking>() {
            @Override
            public void onResponse(@NonNull Call<Booking> call, @NonNull Response<Booking> response) {
                if (response.isSuccessful() && response.body() != null) {
                    Booking b = response.body();
                    bookingStatus = b.getStatus();
                    StatusBadge.apply(binding.chipStatus, bookingStatus);
                    if (b.isSuccess() && b.getQrCode() != null && !b.getQrCode().isEmpty()) {
                        binding.ivQrCode.setVisibility(View.VISIBLE);
                        QRCodeView.bind(binding.ivQrCode, b.getQrCode());
                    }
                    renderPayment(b.getPaymentStatus());
                    if (b.isPaid()) {
                        Toast.makeText(TicketDetailActivity.this, R.string.msg_payment_success, Toast.LENGTH_LONG).show();
                    } else if (PaymentStatus.PENDING.equalsIgnoreCase(b.getPaymentStatus())) {
                        Toast.makeText(TicketDetailActivity.this, R.string.msg_payment_pending, Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(TicketDetailActivity.this, R.string.msg_payment_failed, Toast.LENGTH_LONG).show();
                    }
                } else {
                    binding.btnPayVnPay.setEnabled(true);
                    toast("Không kiểm tra được trạng thái thanh toán (" + response.code() + ")");
                }
            }

            @Override
            public void onFailure(@NonNull Call<Booking> call, @NonNull Throwable t) {
                binding.btnPayVnPay.setEnabled(true);
                toast("Lỗi kết nối: " + t.getMessage());
            }
        });
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }
}
