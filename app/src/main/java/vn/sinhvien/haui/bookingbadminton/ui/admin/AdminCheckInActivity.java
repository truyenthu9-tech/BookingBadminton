package vn.sinhvien.haui.bookingbadminton.ui.admin;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.hardware.Camera;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.text.NumberFormat;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.data.api.ApiClient;
import vn.sinhvien.haui.bookingbadminton.data.model.Booking;
import vn.sinhvien.haui.bookingbadminton.databinding.ActivityAdminCheckinBinding;
import vn.sinhvien.haui.bookingbadminton.utils.UiUtils;

@SuppressWarnings("deprecation")
public class AdminCheckInActivity extends AppCompatActivity implements SurfaceHolder.Callback {

    private ActivityAdminCheckinBinding binding;
    private Camera camera;
    private boolean surfaceReady = false;
    private boolean torchOn = false;
    private final AtomicBoolean scanningActive = new AtomicBoolean(true);
    private final AtomicBoolean decodingFrame = new AtomicBoolean(false);
    private ExecutorService decodeExecutor;
    private MultiFormatReader qrReader;
    private ObjectAnimator scanLineAnimator;

    private String lastSubmittedCode = "";
    private int unpaidBookingId = -1;

    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    binding.layoutCameraPermission.setVisibility(View.GONE);
                    startCameraIfReady();
                } else {
                    binding.layoutCameraPermission.setVisibility(View.VISIBLE);
                    Toast.makeText(this, "Chưa cấp quyền Camera. Bạn có thể nhập mã thủ công.", Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminCheckinBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        decodeExecutor = Executors.newSingleThreadExecutor();
        qrReader = new MultiFormatReader();
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        qrReader.setHints(hints);

        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnTorch.setOnClickListener(v -> toggleTorch());
        binding.btnRequestCamera.setOnClickListener(v ->
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA));

        binding.btnCheckIn.setOnClickListener(v -> {
            String code = binding.etCode.getText() == null ? "" : binding.etCode.getText().toString().trim();
            if (code.isEmpty()) {
                binding.tilCode.setError("Vui lòng nhập mã QR hoặc mã đơn");
                return;
            }
            binding.tilCode.setError(null);
            pauseScanning("Đang kiểm tra mã: " + code);
            submitCheckIn(code);
        });

        binding.etCode.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                binding.btnCheckIn.performClick();
                return true;
            }
            return false;
        });

        binding.btnScanNext.setOnClickListener(v -> resetForNextScan());
        binding.btnCloseResult.setOnClickListener(v -> resetForNextScan());
        binding.btnCollectAndCheckIn.setOnClickListener(v -> collectAndRetryCheckIn());

        binding.cameraPreview.getHolder().addCallback(this);
        setupScanLineAnimation();
        checkCameraPermission();
    }

    private void setupScanLineAnimation() {
        scanLineAnimator = ObjectAnimator.ofFloat(binding.scanLine, "translationY",
                0f, UiUtils.dp(this, 156));
        scanLineAnimator.setDuration(1800);
        scanLineAnimator.setRepeatCount(ValueAnimator.INFINITE);
        scanLineAnimator.setRepeatMode(ValueAnimator.REVERSE);
        scanLineAnimator.setInterpolator(new LinearInterpolator());
    }

    private void checkCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            binding.layoutCameraPermission.setVisibility(View.GONE);
        } else {
            binding.layoutCameraPermission.setVisibility(View.VISIBLE);
        }
    }

    private void pauseScanning(String statusText) {
        scanningActive.set(false);
        if (statusText != null && !statusText.isEmpty()) {
            binding.tvScannerStatus.setText(statusText);
        }
        if (scanLineAnimator != null && scanLineAnimator.isRunning()) {
            scanLineAnimator.pause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            binding.layoutCameraPermission.setVisibility(View.GONE);
            startCameraIfReady();
        }
    }

    @Override
    protected void onPause() {
        stopCamera();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopCamera();
        if (decodeExecutor != null) decodeExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void surfaceCreated(@NonNull SurfaceHolder holder) {
        surfaceReady = true;
        startCameraIfReady();
    }

    @Override
    public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
        // Giữ preview ổn định
    }

    @Override
    public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
        surfaceReady = false;
        stopCamera();
    }

    private void startCameraIfReady() {
        if (!surfaceReady) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        if (camera != null) return;
        try {
            camera = Camera.open();
            if (camera == null) {
                binding.layoutCameraPermission.setVisibility(View.VISIBLE);
                return;
            }
            camera.setDisplayOrientation(90);
            Camera.Parameters params = camera.getParameters();
            if (params.getSupportedFocusModes() != null
                    && params.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            }
            // Chọn độ phân giải preview vừa phải để giải mã QR nhanh và nét
            if (params.getSupportedPreviewSizes() != null) {
                Camera.Size best = null;
                int targetDiff = Integer.MAX_VALUE;
                for (Camera.Size s : params.getSupportedPreviewSizes()) {
                    if (s.width >= 640 && s.width <= 1280) {
                        int diff = Math.abs(s.width - 960);
                        if (diff < targetDiff) {
                            targetDiff = diff;
                            best = s;
                        }
                    }
                }
                if (best != null) {
                    params.setPreviewSize(best.width, best.height);
                }
            }
            camera.setParameters(params);
            camera.setPreviewDisplay(binding.cameraPreview.getHolder());
            camera.setPreviewCallback(this::onPreviewFrame);
            camera.startPreview();
            if (scanningActive.get() && scanLineAnimator != null && !scanLineAnimator.isStarted()) {
                scanLineAnimator.start();
            }
        } catch (Exception e) {
            binding.layoutCameraPermission.setVisibility(View.VISIBLE);
        }
    }

    private void stopCamera() {
        if (scanLineAnimator != null && scanLineAnimator.isRunning()) {
            scanLineAnimator.cancel();
        }
        if (camera != null) {
            try {
                camera.setPreviewCallback(null);
                camera.stopPreview();
                camera.release();
            } catch (Exception ignored) {
            }
            camera = null;
            torchOn = false;
            updateTorchTint();
        }
    }

    private void toggleTorch() {
        if (camera == null) {
            Toast.makeText(this, "Camera chưa sẵn sàng", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Camera.Parameters params = camera.getParameters();
            if (params.getSupportedFlashModes() == null
                    || !params.getSupportedFlashModes().contains(Camera.Parameters.FLASH_MODE_TORCH)) {
                Toast.makeText(this, "Thiết bị không hỗ trợ đèn flash", Toast.LENGTH_SHORT).show();
                return;
            }
            torchOn = !torchOn;
            params.setFlashMode(torchOn ? Camera.Parameters.FLASH_MODE_TORCH : Camera.Parameters.FLASH_MODE_OFF);
            camera.setParameters(params);
            updateTorchTint();
        } catch (Exception ignored) {
        }
    }

    private void updateTorchTint() {
        int color = ContextCompat.getColor(this, torchOn ? R.color.admin_emerald_500 : R.color.white);
        binding.btnTorch.setImageTintList(ColorStateList.valueOf(color));
    }

    private void onPreviewFrame(byte[] data, Camera cam) {
        if (!scanningActive.get() || !decodingFrame.compareAndSet(false, true)) return;
        final Camera.Size size;
        try {
            size = cam.getParameters().getPreviewSize();
        } catch (Exception e) {
            decodingFrame.set(false);
            return;
        }
        if (size == null) {
            decodingFrame.set(false);
            return;
        }
        final byte[] copy = data.clone();
        decodeExecutor.execute(() -> {
            try {
                PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(
                        copy, size.width, size.height, 0, 0, size.width, size.height, false);
                BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
                Result result = qrReader.decodeWithState(bitmap);
                if (result != null && result.getText() != null && !result.getText().trim().isEmpty()) {
                    String decoded = result.getText().trim();
                    scanningActive.set(false);
                    runOnUiThread(() -> {
                        binding.cameraPreview.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                        binding.etCode.setText(decoded);
                        pauseScanning("Đã nhận diện mã: " + decoded);
                        submitCheckIn(decoded);
                    });
                }
            } catch (Exception ignored) {
                // Không có QR trong khung hình hiện tại
            } finally {
                qrReader.reset();
                decodingFrame.set(false);
            }
        });
    }

    private void submitCheckIn(String val) {
        lastSubmittedCode = val;
        unpaidBookingId = -1;
        setSubmitting(true);

        Map<String, String> body = new HashMap<>();
        body.put("qr_token", val);
        body.put("booking_code", val);

        ApiClient.getService().checkInBooking(body).enqueue(new Callback<JsonObject>() {
            @Override
            public void onResponse(@NonNull Call<JsonObject> call, @NonNull Response<JsonObject> r) {
                setSubmitting(false);
                if (r.isSuccessful() && r.body() != null) {
                    JsonObject res = r.body();
                    boolean dup = res.has("already_checked_in") && res.get("already_checked_in").getAsBoolean();
                    String ts = getStr(res, "checked_in_at");
                    JsonObject booking = res.has("booking") && res.get("booking").isJsonObject()
                            ? res.getAsJsonObject("booking") : null;

                    if (dup) {
                        showResult(
                                ResultType.WARNING,
                                "Vé đã check-in trước đó",
                                ts.isEmpty() ? "Vé này đã được check-in trước đó." : "Vé đã check-in lúc " + ts,
                                formatBookingDetails(booking, ts, null),
                                false
                        );
                    } else {
                        binding.getRoot().performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                        showResult(
                                ResultType.SUCCESS,
                                getString(R.string.msg_checkin_success),
                                "Khách hợp lệ — có thể vào sân ngay",
                                formatBookingDetails(booking, ts, null),
                                false
                        );
                    }
                } else if (r.code() == 402) {
                    JsonObject err = parseErrorJson(r);
                    String msg = err != null && !getStr(err, "message").isEmpty()
                            ? getStr(err, "message")
                            : "Vé chưa thanh toán, vui lòng thu tiền tại quầy trước khi check-in.";
                    JsonObject booking = err != null && err.has("booking") && err.get("booking").isJsonObject()
                            ? err.getAsJsonObject("booking") : null;
                    Integer amountDue = (err != null && err.has("amount_due") && !err.get("amount_due").isJsonNull())
                            ? err.get("amount_due").getAsInt() : null;
                    if (booking != null && booking.has("id") && !booking.get("id").isJsonNull()) {
                        unpaidBookingId = booking.get("id").getAsInt();
                    }
                    showResult(
                            ResultType.WARNING,
                            "Vé chưa thanh toán",
                            msg,
                            formatBookingDetails(booking, "", amountDue),
                            unpaidBookingId > 0
                    );
                } else {
                    JsonObject err = parseErrorJson(r);
                    String msg = err != null && !getStr(err, "message").isEmpty()
                            ? getStr(err, "message")
                            : (err != null && !getStr(err, "error").isEmpty()
                            ? getStr(err, "error")
                            : "Check-in thất bại (" + r.code() + ")");
                    showResult(ResultType.ERROR, "Không thể check-in", msg, "", false);
                }
            }

            @Override
            public void onFailure(@NonNull Call<JsonObject> call, @NonNull Throwable t) {
                setSubmitting(false);
                showResult(ResultType.ERROR, "Lỗi kết nối",
                        t.getMessage() == null ? "Không kết nối được tới máy chủ" : t.getMessage(),
                        "", false);
            }
        });
    }

    private void collectAndRetryCheckIn() {
        if (unpaidBookingId <= 0) return;
        binding.btnCollectAndCheckIn.setEnabled(false);
        binding.btnCollectAndCheckIn.setText("Đang ghi nhận thu tiền…");
        ApiClient.getService().collectBookingAtCourt(unpaidBookingId).enqueue(new Callback<Booking>() {
            @Override
            public void onResponse(@NonNull Call<Booking> call, @NonNull Response<Booking> response) {
                binding.btnCollectAndCheckIn.setEnabled(true);
                binding.btnCollectAndCheckIn.setText(R.string.admin_checkin_btn_collect_and_checkin);
                if (response.isSuccessful()) {
                    Toast.makeText(AdminCheckInActivity.this, R.string.msg_collected_success, Toast.LENGTH_SHORT).show();
                    if (!lastSubmittedCode.isEmpty()) {
                        submitCheckIn(lastSubmittedCode);
                    }
                } else {
                    Toast.makeText(AdminCheckInActivity.this,
                            "Ghi nhận thu thất bại (" + response.code() + ")", Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onFailure(@NonNull Call<Booking> call, @NonNull Throwable t) {
                binding.btnCollectAndCheckIn.setEnabled(true);
                binding.btnCollectAndCheckIn.setText(R.string.admin_checkin_btn_collect_and_checkin);
                Toast.makeText(AdminCheckInActivity.this,
                        "Lỗi kết nối: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void setSubmitting(boolean busy) {
        binding.btnCheckIn.setEnabled(!busy);
        binding.btnCheckIn.setText(busy ? "Đang kiểm tra vé…" : getString(R.string.admin_checkin_btn_submit));
    }

    private void resetForNextScan() {
        binding.cardResult.setVisibility(View.GONE);
        binding.etCode.setText("");
        binding.tilCode.setError(null);
        binding.tvScannerStatus.setText(R.string.admin_checkin_camera_hint);
        unpaidBookingId = -1;
        scanningActive.set(true);
        if (scanLineAnimator != null) {
            if (scanLineAnimator.isPaused()) scanLineAnimator.resume();
            else if (!scanLineAnimator.isStarted()) scanLineAnimator.start();
        }
        binding.scrollContent.post(() -> binding.scrollContent.smoothScrollTo(0, 0));
    }

    private enum ResultType { SUCCESS, WARNING, ERROR }

    private void showResult(ResultType type, String title, String subtitle, String details, boolean showCollectBtn) {
        int bgTint;
        int fgColor;
        int strokeColor;
        int iconRes;
        if (type == ResultType.SUCCESS) {
            bgTint = ContextCompat.getColor(this, R.color.admin_emerald_50);
            fgColor = ContextCompat.getColor(this, R.color.admin_emerald_700);
            strokeColor = ContextCompat.getColor(this, R.color.admin_emerald_500);
            iconRes = R.drawable.ic_check_circle;
        } else if (type == ResultType.WARNING) {
            bgTint = ContextCompat.getColor(this, R.color.admin_amber_50);
            fgColor = ContextCompat.getColor(this, R.color.admin_amber_700);
            strokeColor = ContextCompat.getColor(this, R.color.accent_orange);
            iconRes = R.drawable.ic_warning_circle;
        } else {
            bgTint = ContextCompat.getColor(this, R.color.admin_red_50);
            fgColor = ContextCompat.getColor(this, R.color.admin_red_700);
            strokeColor = ContextCompat.getColor(this, R.color.error);
            iconRes = R.drawable.ic_warning_circle;
        }

        binding.cardResult.setStrokeColor(strokeColor);
        binding.resultIconBg.setBackgroundTintList(ColorStateList.valueOf(bgTint));
        binding.ivResultIcon.setImageResource(iconRes);
        binding.ivResultIcon.setImageTintList(ColorStateList.valueOf(fgColor));
        binding.tvResultTitle.setText(title);
        binding.tvResultTitle.setTextColor(fgColor);
        binding.tvResultSubtitle.setText(subtitle);
        binding.tvScannerStatus.setText("Đã tạm dừng quét • Bấm Đóng để quét người tiếp theo");

        if (details != null && !details.isEmpty()) {
            binding.tvResultDetails.setVisibility(View.VISIBLE);
            binding.tvResultDetails.setText(details);
        } else {
            binding.tvResultDetails.setVisibility(View.GONE);
        }

        binding.btnCollectAndCheckIn.setVisibility(showCollectBtn ? View.VISIBLE : View.GONE);
        binding.cardResult.setVisibility(View.VISIBLE);
        binding.scrollContent.post(() -> binding.scrollContent.smoothScrollTo(0, binding.cardResult.getBottom()));
    }

    private String formatBookingDetails(JsonObject b, String checkedInAt, Integer amountDue) {
        if (b == null && amountDue == null && (checkedInAt == null || checkedInAt.isEmpty())) return "";
        StringBuilder sb = new StringBuilder();
        if (b != null) {
            String court = getStr(b, "court_name");
            String startTime = getStr(b, "start_time");
            String endTime = getStr(b, "end_time");
            String slotsText = getStr(b, "slots_text");
            String date = getStr(b, "date");
            String code = getStr(b, "booking_code");
            if (code.isEmpty()) code = getStr(b, "code");
            String checkedAt = (checkedInAt != null && !checkedInAt.isEmpty())
                    ? checkedInAt : getStr(b, "checked_in_at");

            String timeRange;
            if (!startTime.isEmpty() && !endTime.isEmpty()) {
                timeRange = startTime + " - " + endTime;
            } else {
                timeRange = slotsText;
            }

            if (!court.isEmpty()) {
                sb.append("Tên sân    : ").append(court).append("\n");
            }
            if (!timeRange.isEmpty() || !date.isEmpty()) {
                sb.append("Thời gian  : ");
                if (!timeRange.isEmpty()) sb.append(timeRange);
                if (!timeRange.isEmpty() && !date.isEmpty()) sb.append(" • ");
                if (!date.isEmpty()) sb.append("Ngày ").append(date);
                sb.append("\n");
            }
            if (!slotsText.isEmpty() && !slotsText.equals(timeRange)) {
                sb.append("Khung ca   : ").append(slotsText).append("\n");
            }
            if (!code.isEmpty()) {
                sb.append("Mã đơn     : ").append(code).append("\n");
            }
            if (!checkedAt.isEmpty()) {
                sb.append("Giờ check-in: ").append(checkedAt).append("\n");
            }
        } else if (checkedInAt != null && !checkedInAt.isEmpty()) {
            sb.append("Giờ check-in: ").append(checkedInAt).append("\n");
        }
        if (amountDue != null) {
            sb.append("Cần thu    : ").append(formatVnd(amountDue));
        }
        return sb.toString().trim();
    }

    private String formatVnd(long amount) {
        return NumberFormat.getInstance(new Locale("vi", "VN")).format(amount) + " đ";
    }

    private JsonObject parseErrorJson(Response<?> r) {
        try {
            if (r.errorBody() == null) return null;
            String raw = r.errorBody().string();
            JsonElement el = JsonParser.parseString(raw);
            return el.isJsonObject() ? el.getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String getStr(JsonObject o, String key) {
        if (o == null || !o.has(key) || o.get(key).isJsonNull()) return "";
        try {
            return o.get(key).getAsString().trim();
        } catch (Exception e) {
            return "";
        }
    }
}
