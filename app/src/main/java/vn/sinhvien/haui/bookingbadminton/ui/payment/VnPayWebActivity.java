package vn.sinhvien.haui.bookingbadminton.ui.payment;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.browser.customtabs.CustomTabsIntent;
import androidx.core.content.ContextCompat;

import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.databinding.ActivityVnpayWebBinding;

/**
 * Mở trang thanh toán VNPay bằng Chrome Custom Tabs (tránh lỗi SSL của WebView).
 *
 * - Khi thanh toán xong, trang return gọi Deep Link badminton://vnpay-return -> onNewIntent()
 *   đóng màn này và trả RESULT_OK để màn trước gọi GET /bookings/{id} xác nhận từ server.
 * - Dự phòng: nếu người dùng tự quay lại ứng dụng bằng tay (không qua Deep Link),
 *   onResume() cũng tự trả RESULT_OK để màn trước tải lại trạng thái mới nhất từ server.
 */
public class VnPayWebActivity extends AppCompatActivity {

    public static final String EXTRA_URL = "payment_url";
    private static final String DEEP_LINK_SCHEME = "badminton";

    private ActivityVnpayWebBinding binding;
    private boolean finished = false;
    private boolean launchedBrowser = false;
    private boolean hasPausedAfterLaunch = false;
    private String paymentUrl;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (handleDeepLink(getIntent())) return;

        binding = ActivityVnpayWebBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        paymentUrl = getIntent().getStringExtra(EXTRA_URL);
        if (paymentUrl == null || paymentUrl.isEmpty()) {
            Toast.makeText(this, R.string.msg_vnpay_url_missing, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        binding.webView.setVisibility(View.GONE);
        binding.progressBar.setVisibility(View.VISIBLE);
        binding.tvError.setVisibility(View.VISIBLE);
        binding.tvError.setText("Đang mở cổng thanh toán VNPay...\nSau khi thanh toán xong, ứng dụng sẽ tự động cập nhật vé.");

        binding.btnClose.setOnClickListener(v -> finishWithResult(RESULT_OK));
        binding.btnBrowser.setOnClickListener(v -> launchPaymentBrowser());

        launchPaymentBrowser();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleDeepLink(intent);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (launchedBrowser) {
            hasPausedAfterLaunch = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Lưới dự phòng: chỉ chạy sau khi người dùng đã thực sự sang Custom Tab rồi quay lại app
        if (launchedBrowser && hasPausedAfterLaunch && !finished) {
            finishWithResult(RESULT_OK);
        }
    }

    private boolean handleDeepLink(Intent intent) {
        if (intent == null || intent.getData() == null) return false;
        Uri data = intent.getData();
        if (DEEP_LINK_SCHEME.equalsIgnoreCase(data.getScheme())) {
            finishWithResult(RESULT_OK);
            return true;
        }
        return false;
    }

    private void launchPaymentBrowser() {
        if (paymentUrl == null || paymentUrl.isEmpty()) return;
        launchedBrowser = true;
        Uri uri = Uri.parse(paymentUrl);
        try {
            CustomTabsIntent customTabs = new CustomTabsIntent.Builder()
                    .setToolbarColor(ContextCompat.getColor(this, R.color.primary))
                    .setShowTitle(true)
                    .build();
            customTabs.launchUrl(this, uri);
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (ActivityNotFoundException ex) {
                launchedBrowser = false;
                Toast.makeText(this, R.string.msg_no_browser, Toast.LENGTH_LONG).show();
            }
        }
    }

    private void finishWithResult(int resultCode) {
        if (finished) return;
        finished = true;
        setResult(resultCode);
        finish();
    }

    @Override
    public void onBackPressed() {
        finishWithResult(RESULT_OK);
    }
}
