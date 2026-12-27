package vn.sinhvien.haui.bookingbadminton.ui.booking;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import vn.sinhvien.haui.bookingbadminton.R;
import vn.sinhvien.haui.bookingbadminton.data.model.Court;
import vn.sinhvien.haui.bookingbadminton.data.model.Slot;
import vn.sinhvien.haui.bookingbadminton.databinding.ActivityCourtDetailBinding;
import vn.sinhvien.haui.bookingbadminton.ui.adapter.SlotAdapter;
import vn.sinhvien.haui.bookingbadminton.utils.SessionStore;
import vn.sinhvien.haui.bookingbadminton.utils.UiUtils;
import vn.sinhvien.haui.bookingbadminton.viewmodel.BookingViewModel;

import java.util.ArrayList;
import java.util.List;

public class CourtDetailActivity extends AppCompatActivity {
    public static final String EXTRA_COURT_ID = "court_id";
    public static final String EXTRA_DATE = "date"; // yyyy-MM-dd
    private static final String STATE_SELECTED_IDS = "selected_slot_ids";

    private ActivityCourtDetailBinding binding;
    private BookingViewModel viewModel;
    private SlotAdapter slotAdapter;

    private Court court;
    private List<Slot> selectedSlots = new ArrayList<>();
    private String date;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityCourtDetailBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        int courtId = getIntent().getIntExtra(EXTRA_COURT_ID, -1);
        date = getIntent().getStringExtra(EXTRA_DATE);

        slotAdapter = new SlotAdapter(new SlotAdapter.OnSlotsChangedListener() {
            @Override
            public void onSlotsChanged(@NonNull List<Slot> chosen) {
                selectedSlots = chosen;
                updateContinueButton();
            }

            @Override
            public void onInvalidGap() {
                Toast.makeText(CourtDetailActivity.this, R.string.err_slot_gap, Toast.LENGTH_SHORT).show();
            }
        });
        if (savedInstanceState != null) {
            ArrayList<Integer> restored = savedInstanceState.getIntegerArrayList(STATE_SELECTED_IDS);
            if (restored != null) slotAdapter.restoreSelectedIds(restored);
        }
        binding.rvSlots.setAdapter(slotAdapter);

        viewModel = new ViewModelProvider(this).get(BookingViewModel.class);
        viewModel.getCourt().observe(this, c -> {
            court = c;
            if (c == null) return;
            binding.tvCourtName.setText(c.getName());
            binding.tvCourtLocation.setText(c.getLocation());
            binding.tvCourtPrice.setText(getString(R.string.price_per_slot, UiUtils.formatPrice(c.getPrice())));
            binding.tvCourtDescription.setText(c.getDescription());
            updateContinueButton();
        });
        viewModel.getSlots().observe(this, slotAdapter::submit);
        viewModel.getLoading().observe(this, loading ->
                binding.progressBar.setVisibility(Boolean.TRUE.equals(loading) ? View.VISIBLE : View.GONE));
        viewModel.getError().observe(this, msg -> {
            if (msg != null && !msg.isEmpty()) Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        });

        binding.btnContinue.setOnClickListener(v -> {
            if (court == null || selectedSlots.isEmpty()) return;
            binding.btnContinue.setEnabled(false);
            ArrayList<Integer> ids = new ArrayList<>();
            StringBuilder label = new StringBuilder();
            for (Slot s : selectedSlots) {
                ids.add(s.getId());
                if (label.length() > 0) label.append(", ");
                label.append(s.getStartTime()).append(" - ").append(s.getEndTime());
            }
            long subtotal = Math.round(court.getPrice()) * selectedSlots.size();
            int discPct = SessionStore.discountPercent(this);
            long discAmt = (subtotal * discPct + 50L) / 100L;
            long total = subtotal - discAmt;

            Intent i = new Intent(this, PaymentActivity.class);
            i.putExtra(PaymentActivity.EXTRA_COURT_ID, court.getId());
            i.putExtra(PaymentActivity.EXTRA_COURT_NAME, court.getName());
            i.putExtra(PaymentActivity.EXTRA_DATE, date);
            i.putIntegerArrayListExtra(PaymentActivity.EXTRA_SLOT_IDS, ids);
            i.putExtra(PaymentActivity.EXTRA_SLOT_ID, ids.get(0));
            i.putExtra(PaymentActivity.EXTRA_SLOT_LABEL, label.toString());
            i.putExtra(PaymentActivity.EXTRA_TOTAL, (double) total);
            startActivity(i);
        });

        viewModel.loadCourtDetail(courtId, date);
    }

    private void updateContinueButton() {
        boolean hasSel = !selectedSlots.isEmpty();
        binding.btnContinue.setEnabled(hasSel);
        if (!hasSel || court == null) {
            binding.btnContinue.setText(R.string.btn_continue);
            return;
        }
        long subtotal = Math.round(court.getPrice()) * selectedSlots.size();
        int discPct = SessionStore.discountPercent(this);
        long total = subtotal - ((subtotal * discPct + 50L) / 100L);
        String range = selectedSlots.get(0).getStartTime() + "–" + selectedSlots.get(selectedSlots.size() - 1).getEndTime();
        binding.btnContinue.setText(getString(R.string.btn_continue) + " (" + selectedSlots.size()
                + " ca • " + range + " • " + UiUtils.formatPrice(total) + ")");
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        ArrayList<Integer> ids = new ArrayList<>();
        for (Slot s : selectedSlots) ids.add(s.getId());
        outState.putIntegerArrayList(STATE_SELECTED_IDS, ids);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (binding != null && !selectedSlots.isEmpty()) binding.btnContinue.setEnabled(true);
    }
}
