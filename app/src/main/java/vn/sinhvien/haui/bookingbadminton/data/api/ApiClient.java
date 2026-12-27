package vn.sinhvien.haui.bookingbadminton.data.api;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;

import vn.sinhvien.haui.bookingbadminton.BuildConfig;
import vn.sinhvien.haui.bookingbadminton.ui.auth.LoginActivity;
import vn.sinhvien.haui.bookingbadminton.utils.SessionStore;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public class ApiClient {

    // URL lấy từ BuildConfig (ghi đè bằng -PapiBaseUrl=... khi build)
    private static final String BASE_URL = BuildConfig.API_BASE_URL;

    private static Context appContext;
    private static Retrofit retrofit;
    private static final AtomicBoolean redirectingToLogin = new AtomicBoolean(false);

    private ApiClient() {
    }

    /** Gọi 1 lần từ Application.onCreate để interceptor đọc được token. */
    public static void init(Context context) {
        appContext = context.getApplicationContext();
    }

    private static Retrofit getRetrofit() {
        if (retrofit == null) {
            OkHttpClient client = new OkHttpClient.Builder()
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .writeTimeout(20, TimeUnit.SECONDS)
                    .addInterceptor(ApiClient::authInterceptor)
                    .build();
            retrofit = new Retrofit.Builder()
                    .baseUrl(BASE_URL)
                    .client(client)
                    .addConverterFactory(GsonConverterFactory.create())
                    .build();
        }
        return retrofit;
    }

    /** Tự động gắn header bỏ qua cảnh báo Ngrok và "Authorization: Bearer <token>" khi đã đăng nhập. */
    @NonNull
    private static Response authInterceptor(@NonNull Interceptor.Chain chain) throws IOException {
        Request original = chain.request();
        Request.Builder rb = original.newBuilder()
                .header("ngrok-skip-browser-warning", "true");
        String token = appContext == null ? "" : SessionStore.token(appContext);
        if (!token.isEmpty()) {
            rb.header("Authorization", "Bearer " + token);
        }
        Response resp = chain.proceed(rb.build());
        if (!token.isEmpty() && resp.code() == 401 && appContext != null
                && !original.url().encodedPath().contains("/auth/login")
                && redirectingToLogin.compareAndSet(false, true)) {
            SessionStore.clear(appContext);
            new Handler(Looper.getMainLooper()).post(() -> {
                Intent i = new Intent(appContext, LoginActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                appContext.startActivity(i);
                redirectingToLogin.set(false);
            });
        }
        return resp;
    }

    public static BadmintonApiService getService() {
        return getRetrofit().create(BadmintonApiService.class);
    }
}
