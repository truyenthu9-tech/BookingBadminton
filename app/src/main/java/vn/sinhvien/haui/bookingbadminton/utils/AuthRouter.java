package vn.sinhvien.haui.bookingbadminton.utils;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import vn.sinhvien.haui.bookingbadminton.MainActivity;
import vn.sinhvien.haui.bookingbadminton.ui.admin.AdminDashboardActivity;
import vn.sinhvien.haui.bookingbadminton.ui.auth.LoginActivity;
import vn.sinhvien.haui.bookingbadminton.ui.auth.StudentPromptActivity;

/** Điều hướng thống nhất sau đăng nhập, đăng ký và khi mở lại ứng dụng. */
public final class AuthRouter {
    private AuthRouter() {}

    public static Class<?> resolveDestination(boolean loggedIn, boolean isAdmin, String studentStatus) {
        if (!loggedIn) return LoginActivity.class;
        if (isAdmin) return AdminDashboardActivity.class;
        if ("unanswered".equalsIgnoreCase(studentStatus)) return StudentPromptActivity.class;
        return MainActivity.class;
    }

    public static Class<?> resolveDestination(Context c) {
        return resolveDestination(
                SessionStore.isLoggedIn(c),
                SessionStore.isAdmin(c),
                SessionStore.studentStatus(c));
    }

    public static void navigateAndClear(Activity activity) {
        Class<?> target = resolveDestination(activity);
        if (activity.getClass().equals(target)) return;
        Intent i = new Intent(activity, target);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        activity.startActivity(i);
        activity.finish();
    }
}
