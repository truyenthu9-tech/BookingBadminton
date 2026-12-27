package vn.sinhvien.haui.bookingbadminton;

import android.app.Application;

import vn.sinhvien.haui.bookingbadminton.data.api.ApiClient;
import vn.sinhvien.haui.bookingbadminton.utils.SessionStore;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        ApiClient.init(this);
        // Mỗi lần app khởi động lại thì yêu cầu đăng nhập lại
        SessionStore.clear(this);
    }
}
