package vn.sinhvien.haui.bookingbadminton.ui.booking;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.data.api.ApiClient;
import vn.sinhvien.haui.bookingbadminton.data.model.Booking;
import vn.sinhvien.haui.bookingbadminton.data.model.User;
import vn.sinhvien.haui.bookingbadminton.databinding.ActivityPaymentBinding;
import vn.sinhvien.haui.bookingbadminton.ui.payment.VnPayWebActivity;
import vn.sinhvien.haui.bookingbadminton.ui.ticket.TicketDetailActivity;
import vn.sinhvien.haui.bookingbadminton.utils.SessionStore;
import vn.sinhvien.haui.bookingbadminton.utils.UiUtils;
import vn.sinhvien.haui.bookingbadminton.viewmodel.BookingViewModel;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class PaymentActivity extends AppCompatActivity {
    public static final String EXTRA_COURT_ID = "court_id";
    public static final String EXTRA_COURT_NAME = "court_name";
    public static final String EXTRA_DATE = "date"; // yyyy-MM-dd
    public static final String EXTRA_SLOT_ID = "slot_id";
    public static final String EXTRA_SLOT_IDS = "slot_ids";
    public static final String EXTRA_SLOT_LABEL = "slot_label";
    public static final String EXTRA_TOTAL = "total";

    private ActivityPaymentBinding binding;
    private BookingViewModel viewModel;

    private int courtId;
    private String date;
    private ArrayList<Integer> slotIds;
    private String clientRequestId;
    private Double quotedTotalPrice;
    private Booking createdBooking;
    private boolean vnPayFlow = false;
    private boolean launchedWebView = false;

    private final ActivityResultLauncher<Intent> vnpayLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (createdBooking == null) {
                    finish();
                    return;
                }
                // Luôn tải lại đơn mới nhất từ server (không dùng createdBooking cũ)
                reloadAndOpenTicket(createdBooking.getId());
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityPaymentBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        courtId = getIntent().getIntExtra(EXTRA_COURT_ID, -1);
        date = getIntent().getStringExtra(EXTRA_DATE);
        slotIds = getIntent().getIntegerArrayListExtra(EXTRA_SLOT_IDS);
        if (slotIds == null || slotIds.isEmpty()) {
            slotIds = new ArrayList<>();
            int singleId = getIntent().getIntExtra(EXTRA_SLOT_ID, -1);
            if (singleId > 0) slotIds.add(singleId);
        }
        clientRequestId = savedInstanceState != null
                ? savedInstanceState.getString("client_request_id", UUID.randomUUID().toString())
                : UUID.randomUUID().toString();

        binding.tvCourtName.setText(getIntent().getStringExtra(EXTRA_COURT_NAME));
        binding.tvDate.setText(UiUtils.toDisplayDate(date));
        binding.tvSlot.setText(getIntent().getStringExtra(EXTRA_SLOT_LABEL));
        double fallbackTotal = getIntent().getDoubleExtra(EXTRA_TOTAL, 0);
        binding.tvTotal.setText(UiUtils.formatPrice(fallbackTotal));

        viewModel = new ViewModelProvider(this).get(BookingViewModel.class);
        viewModel.getLoading().observe(this, loading -> {
            boolean l = Boolean.TRUE.equals(loading);
            binding.progressBar.setVisibility(l ? View.VISIBLE : View.GONE);
            binding.btnPay.setEnabled(!l);
            binding.btnPayVnPay.setEnabled(!l);
        });
        viewModel.getError().observe(this, msg -> {
            if (msg != null && !msg.isEmpty()) Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        });

        viewModel.getBooking().observe(this, booking -> {
            if (booking == null) return;
            createdBooking = booking;
            if (vnPayFlow) {
                startVnPay(booking);
            } else {
                Toast.makeText(this, R.string.msg_booking_success, Toast.LENGTH_LONG).show();
                TicketDetailActivity.start(this, booking);
                finish();
            }
        });

        viewModel.getPaymentUrl().observe(this, url -> {
            if (url == null || url.isEmpty() || launchedWebView) return;
            launchedWebView = true;
            Intent i = new Intent(this, VnPayWebActivity.class);
            i.putExtra(VnPayWebActivity.EXTRA_URL, url);
            vnpayLauncher.launch(i);
        });

        binding.btnPay.setOnClickListener(v -> startBookingFlow(false));
        binding.btnPayVnPay.setOnClickListener(v -> startBookingFlow(true));

        fetchServerQuote();
    }

    private void fetchServerQuote() {
        Map<String, Object> body = new HashMap<>();
        body.put("court_id", courtId);
        body.put("date", date);
        body.put("slot_ids", slotIds);
        ApiClient.getService().quoteBooking(body).enqueue(new Callback<JsonObject>() {
            @Override
            public void onResponse(@NonNull Call<JsonObject> call, @NonNull Response<JsonObject> response) {
                if (response.isSuccessful() && response.body() != null) {
                    JsonObject q = response.body();
                    long subtotal = q.get("subtotal").getAsLong();
                    int discPct = q.get("discount_percent").getAsInt();
                    long discAmt = q.get("discount_amount").getAsLong();
                    long total = q.get("total_price").getAsLong();
                    quotedTotalPrice = (double) total;
                    if (discPct > 0) {
                        binding.tvTotal.setText(
                                getString(R.string.label_subtotal) + ": " + UiUtils.formatPrice(subtotal)
                                        + "\n" + getString(R.string.label_discount, discPct) + ": -" + UiUtils.formatPrice(discAmt)
                                        + "\n" + getString(R.string.label_payable) + ": " + UiUtils.formatPrice(total));
                    } else {
                        binding.tvTotal.setText(UiUtils.formatPrice(total));
                    }
                }
            }

            @Override
            public void onFailure(@NonNull Call<JsonObject> call, @NonNull Throwable t) {}
        });
    }

    private void startBookingFlow(boolean useVnPay) {
        if (!SessionStore.isPhoneVerified(this) && !SessionStore.isAdmin(this)) {
            showVerifyPhoneDialog(() -> startBookingFlow(useVnPay));
            return;
        }
        vnPayFlow = useVnPay;
        launchedWebView = false;
        binding.btnPay.setEnabled(false);
        binding.btnPayVnPay.setEnabled(false);
        if (useVnPay && createdBooking != null) {
            startVnPay(createdBooking);
        } else {
            viewModel.submitBooking(buildDraft(useVnPay ? "vnpay" : "at_court"));
        }
    }

    private Booking buildDraft(String paymentMethod) {
        Booking draft = new Booking();
        draft.setUserId(SessionStore.userId(this));
        draft.setCourtId(courtId);
        draft.setCourtName(getIntent().getStringExtra(EXTRA_COURT_NAME));
        draft.setDate(date);
        draft.setSlotIds(new ArrayList<>(slotIds));
        draft.setSlotsText(getIntent().getStringExtra(EXTRA_SLOT_LABEL));
        draft.setPaymentMethod(paymentMethod);
        draft.setClientRequestId(clientRequestId);
        if (quotedTotalPrice != null) {
            draft.setExpectedTotalPrice(quotedTotalPrice);
            draft.setTotalPrice(quotedTotalPrice);
        } else {
            draft.setTotalPrice(getIntent().getDoubleExtra(EXTRA_TOTAL, 0));
        }
        draft.setStatus(Booking.STATUS_PENDING);
        return draft;
    }

    private void startVnPay(Booking booking) {
        binding.btnPay.setEnabled(false);
        binding.btnPayVnPay.setEnabled(false);
        viewModel.createVnPayPayment(booking.getId());
    }

    private void reloadAndOpenTicket(int bookingId) {
        binding.progressBar.setVisibility(View.VISIBLE);
        ApiClient.getService().getBooking(bookingId).enqueue(new Callback<Booking>() {
            @Override
            public void onResponse(@NonNull Call<Booking> call, @NonNull Response<Booking> response) {
                binding.progressBar.setVisibility(View.GONE);
                Booking latest = (response.isSuccessful() && response.body() != null)
                        ? response.body() : createdBooking;
                if (latest != null) {
                    if (latest.isPaid()) {
                        Toast.makeText(PaymentActivity.this, R.string.msg_payment_success, Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(PaymentActivity.this, R.string.msg_payment_confirming, Toast.LENGTH_LONG).show();
                    }
                    TicketDetailActivity.start(PaymentActivity.this, latest);
                }
                finish();
            }

            @Override
            public void onFailure(@NonNull Call<Booking> call, @NonNull Throwable t) {
                binding.progressBar.setVisibility(View.GONE);
                if (createdBooking != null) TicketDetailActivity.start(PaymentActivity.this, createdBooking);
                finish();
            }
        });
    }

    private void showVerifyPhoneDialog(Runnable onVerified) {
        vn.sinhvien.haui.bookingbadminton.databinding.DialogVerifyPhoneBinding db =
                vn.sinhvien.haui.bookingbadminton.databinding.DialogVerifyPhoneBinding.inflate(getLayoutInflater());

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setView(db.getRoot())
                .create();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        dlg.show();

        final android.os.CountDownTimer[] resendTimer = new android.os.CountDownTimer[1];
        dlg.setOnDismissListener(d -> {
            if (resendTimer[0] != null) resendTimer[0].cancel();
        });

        db.btnClose.setOnClickListener(v -> dlg.dismiss());
        db.btnCancel.setOnClickListener(v -> dlg.dismiss());

        db.btnSendOtp.setOnClickListener(v -> {
            String phone = db.etPhone.getText() == null ? "" : db.etPhone.getText().toString().trim();
            if (phone.isEmpty()) {
                db.tilPhone.setError(getString(R.string.err_required));
                return;
            }
            db.tilPhone.setError(null);
            db.btnSendOtp.setEnabled(false);
            db.btnSendOtp.setText("Đang gửi…");

            Map<String, String> body = new HashMap<>();
            body.put("phone", phone);
            body.put("purpose", "verify_phone");
            ApiClient.getService().sendOtp(body).enqueue(new Callback<JsonObject>() {
                @Override
                public void onResponse(@NonNull Call<JsonObject> c, @NonNull Response<JsonObject> r) {
                    if (r.isSuccessful()) {
                        Toast.makeText(PaymentActivity.this, getString(R.string.msg_otp_sent), Toast.LENGTH_LONG).show();
                        db.etOtp.requestFocus();
                        if (resendTimer[0] != null) resendTimer[0].cancel();
                        resendTimer[0] = new android.os.CountDownTimer(10000, 1000) {
                            @Override
                            public void onTick(long millisUntilFinished) {
                                db.btnSendOtp.setEnabled(false);
                                db.btnSendOtp.setText((millisUntilFinished / 1000 + 1) + "s");
                            }
                            @Override
                            public void onFinish() {
                                db.btnSendOtp.setEnabled(true);
                                db.btnSendOtp.setText(R.string.btn_resend_otp);
                            }
                        }.start();
                    } else {
                        db.btnSendOtp.setEnabled(true);
                        db.btnSendOtp.setText(R.string.btn_send_otp);
                        db.tilPhone.setError(extractMessage(r));
                    }
                }
                @Override
                public void onFailure(@NonNull Call<JsonObject> c, @NonNull Throwable t) {
                    db.btnSendOtp.setEnabled(true);
                    db.btnSendOtp.setText(R.string.btn_send_otp);
                    Toast.makeText(PaymentActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        });

        db.btnSave.setOnClickListener(v -> {
            String phone = db.etPhone.getText() == null ? "" : db.etPhone.getText().toString().trim();
            String otp = db.etOtp.getText() == null ? "" : db.etOtp.getText().toString().trim();
            boolean valid = true;
            if (phone.isEmpty()) {
                db.tilPhone.setError(getString(R.string.err_required));
                valid = false;
            } else {
                db.tilPhone.setError(null);
            }
            if (otp.isEmpty()) {
                db.tilOtp.setError(getString(R.string.err_required));
                valid = false;
            } else {
                db.tilOtp.setError(null);
            }
            if (!valid) return;

            db.btnSave.setEnabled(false);
            db.btnSave.setText("Đang xác thực…");
            Map<String, String> body = new HashMap<>();
            body.put("phone", phone);
            body.put("otp", otp);
            ApiClient.getService().verifyPhone(body).enqueue(new Callback<User>() {
                @Override
                public void onResponse(@NonNull Call<User> c, @NonNull Response<User> r) {
                    db.btnSave.setEnabled(true);
                    db.btnSave.setText(R.string.btn_save);
                    if (r.isSuccessful() && r.body() != null) {
                        SessionStore.saveUser(PaymentActivity.this, r.body());
                        dlg.dismiss();
                        onVerified.run();
                    } else {
                        db.tilOtp.setError(extractMessage(r));
                    }
                }
                @Override
                public void onFailure(@NonNull Call<User> c, @NonNull Throwable t) {
                    db.btnSave.setEnabled(true);
                    db.btnSave.setText(R.string.btn_save);
                    Toast.makeText(PaymentActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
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

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("client_request_id", clientRequestId);
    }
}
