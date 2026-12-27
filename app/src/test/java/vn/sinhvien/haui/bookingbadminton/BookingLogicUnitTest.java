package vn.sinhvien.haui.bookingbadminton;

import vn.sinhvien.haui.bookingbadminton.data.model.Booking;
import vn.sinhvien.haui.bookingbadminton.data.model.Slot;
import vn.sinhvien.haui.bookingbadminton.ui.adapter.SlotAdapter;
import vn.sinhvien.haui.bookingbadminton.ui.admin.AdminDashboardActivity;
import vn.sinhvien.haui.bookingbadminton.ui.auth.LoginActivity;
import vn.sinhvien.haui.bookingbadminton.ui.auth.StudentPromptActivity;
import vn.sinhvien.haui.bookingbadminton.utils.AuthRouter;
import com.google.gson.Gson;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BookingLogicUnitTest {

    @Test
    public void authRouter_routesCorrectly() {
        assertEquals(LoginActivity.class, AuthRouter.resolveDestination(false, false, "unanswered"));
        assertEquals(AdminDashboardActivity.class, AuthRouter.resolveDestination(true, true, "unanswered"));
        assertEquals(StudentPromptActivity.class, AuthRouter.resolveDestination(true, false, "unanswered"));
        assertEquals(MainActivity.class, AuthRouter.resolveDestination(true, false, "declined"));
        assertEquals(MainActivity.class, AuthRouter.resolveDestination(true, false, "pending"));
        assertEquals(MainActivity.class, AuthRouter.resolveDestination(true, false, "verified"));
    }

    @Test
    public void slotContiguity_checksByTimeNotId() {
        Slot s1 = new Slot(10, 1, "08:00", "09:00", false);
        Slot s2 = new Slot(99, 1, "09:00", "10:00", false);
        Slot s3 = new Slot(5, 1, "10:00", "11:00", false);
        Slot sGap = new Slot(12, 1, "12:00", "13:00", false);

        assertTrue(SlotAdapter.areContiguous(Collections.singletonList(s1)));
        assertTrue(SlotAdapter.areContiguous(Arrays.asList(s2, s1)));
        assertTrue(SlotAdapter.areContiguous(Arrays.asList(s3, s1, s2)));
        assertFalse(SlotAdapter.areContiguous(Arrays.asList(s1, sGap)));
    }

    @Test
    public void bookingJson_mapsDiscountFields() {
        String json = "{\"id\":7,\"booking_code\":\"BK000007\",\"subtotal\":180000,"
                + "\"discount_percent\":15,\"discount_amount\":27000,\"total_price\":153000,"
                + "\"status\":\"success\",\"payment_status\":\"PAID\",\"qr_code\":\"QR-secret\"}";
        Booking b = new Gson().fromJson(json, Booking.class);
        assertEquals(180000, (long) b.getSubtotal());
        assertEquals(15, b.getDiscountPercent());
        assertEquals(27000, (long) b.getDiscountAmount());
        assertEquals(153000, (long) b.getTotalPrice());
        assertTrue(b.isPaid());
        assertEquals("QR-secret", b.getQrCode());
    }
}
