package com.example.myapplication.ui.booking;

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

import com.example.myapplication.R;
import com.example.myapplication.data.api.ApiClient;
import com.example.myapplication.data.model.Booking;
import com.example.myapplication.data.model.User;
import com.example.myapplication.databinding.ActivityPaymentBinding;
import com.example.myapplication.ui.payment.VnPayWebActivity;
import com.example.myapplication.ui.ticket.TicketDetailActivity;
import com.example.myapplication.utils.SessionStore;
import com.example.myapplication.utils.UiUtils;
import com.example.myapplication.viewmodel.BookingViewModel;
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

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.verify_phone_title)
                .setMessage(R.string.verify_phone_desc)
                .setView(form)
                .setNeutralButton(R.string.btn_send_otp, null)
                .setPositiveButton(R.string.btn_save, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dlg.show();

        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            String phone = etPhone.getText().toString().trim();
            if (phone.isEmpty()) { etPhone.setError(getString(R.string.err_required)); return; }
            Map<String, String> body = new HashMap<>();
            body.put("phone", phone);
            body.put("purpose", "verify_phone");
            ApiClient.getService().sendOtp(body).enqueue(new Callback<JsonObject>() {
                @Override
                public void onResponse(@NonNull Call<JsonObject> c, @NonNull Response<JsonObject> r) {
                    Toast.makeText(PaymentActivity.this,
                            r.isSuccessful() ? getString(R.string.msg_otp_sent) : extractMessage(r),
                            Toast.LENGTH_LONG).show();
                }
                @Override
                public void onFailure(@NonNull Call<JsonObject> c, @NonNull Throwable t) {
                    Toast.makeText(PaymentActivity.this, "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
                }
            });
        });

        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String phone = etPhone.getText().toString().trim();
            String otp = etOtp.getText().toString().trim();
            if (phone.isEmpty() || otp.isEmpty()) {
                Toast.makeText(this, "Vui lòng nhập SĐT và mã OTP", Toast.LENGTH_SHORT).show();
                return;
            }
            Map<String, String> body = new HashMap<>();
            body.put("phone", phone);
            body.put("otp", otp);
            ApiClient.getService().verifyPhone(body).enqueue(new Callback<User>() {
                @Override
                public void onResponse(@NonNull Call<User> c, @NonNull Response<User> r) {
                    if (r.isSuccessful() && r.body() != null) {
                        SessionStore.saveUser(PaymentActivity.this, r.body());
                        dlg.dismiss();
                        onVerified.run();
                    } else {
                        Toast.makeText(PaymentActivity.this, extractMessage(r), Toast.LENGTH_LONG).show();
                    }
                }
                @Override
                public void onFailure(@NonNull Call<User> c, @NonNull Throwable t) {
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
