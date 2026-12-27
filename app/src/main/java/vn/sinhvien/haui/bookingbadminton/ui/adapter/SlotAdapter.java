package vn.sinhvien.haui.bookingbadminton.ui.adapter;

import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import vn.sinhvien.haui.bookingbadminton.data.model.Slot;
import vn.sinhvien.haui.bookingbadminton.ui.components.TimeSlotChip;
import vn.sinhvien.haui.bookingbadminton.utils.UiUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Lưới ca giờ (3 cột). Cho phép chọn nhiều ca liền kề nhau theo thời gian. */
public class SlotAdapter extends RecyclerView.Adapter<SlotAdapter.VH> {

    public interface OnSlotsChangedListener {
        void onSlotsChanged(@NonNull List<Slot> selectedSlots);
        void onInvalidGap();
    }

    private final List<Slot> slots = new ArrayList<>();
    private final Set<Integer> selectedIds = new HashSet<>();
    private final OnSlotsChangedListener listener;

    public SlotAdapter(OnSlotsChangedListener listener) {
        this.listener = listener;
    }

    public void submit(List<Slot> list) {
        slots.clear();
        if (list != null) {
            slots.addAll(list);
            Collections.sort(slots, Comparator.comparing(Slot::getStartTime));
        }
        // Giữ lại các ca đã chọn vẫn còn khả dụng (hữu ích khi xoay màn hình)
        Set<Integer> valid = new HashSet<>();
        for (Slot s : slots) {
            if (!s.isBooked() && selectedIds.contains(s.getId())) {
                valid.add(s.getId());
            }
        }
        selectedIds.clear();
        selectedIds.addAll(valid);
        notifyDataSetChanged();
        notifyListener();
    }

    public void restoreSelectedIds(List<Integer> ids) {
        selectedIds.clear();
        if (ids != null) selectedIds.addAll(ids);
        notifyDataSetChanged();
        notifyListener();
    }

    public void clearSelection() {
        selectedIds.clear();
        notifyDataSetChanged();
        notifyListener();
    }

    public List<Slot> getSelectedSlots() {
        List<Slot> chosen = new ArrayList<>();
        for (Slot s : slots) {
            if (selectedIds.contains(s.getId())) chosen.add(s);
        }
        Collections.sort(chosen, Comparator.comparing(Slot::getStartTime));
        return chosen;
    }

    /** Kiểm tra tập ca chọn có liền kề nhau theo giờ bắt đầu/kết thúc hay không. */
    public static boolean areContiguous(List<Slot> chosen) {
        if (chosen.size() <= 1) return true;
        List<Slot> sorted = new ArrayList<>(chosen);
        Collections.sort(sorted, Comparator.comparing(Slot::getStartTime));
        for (int i = 0; i < sorted.size() - 1; i++) {
            if (!sorted.get(i).getEndTime().equals(sorted.get(i + 1).getStartTime())) {
                return false;
            }
        }
        return true;
    }

    @NonNull @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        TimeSlotChip chip = new TimeSlotChip(parent.getContext());
        ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiUtils.dp(parent.getContext(), 48));
        int m = UiUtils.dp(parent.getContext(), 4);
        lp.setMargins(m, m, m, m);
        chip.setLayoutParams(lp);
        return new VH(chip);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Slot s = slots.get(position);
        boolean isSel = selectedIds.contains(s.getId());
        TimeSlotChip.State state = s.isBooked() ? TimeSlotChip.State.BOOKED
                : isSel ? TimeSlotChip.State.SELECTED : TimeSlotChip.State.AVAILABLE;
        h.chip.setSlot(s.getStartTime() + " - " + s.getEndTime(), state);

        h.chip.setOnClickListener(v -> {
            int pos = h.getBindingAdapterPosition();
            if (pos == RecyclerView.NO_POSITION) return;
            Slot clicked = slots.get(pos);
            if (clicked.isBooked()) return;

            boolean currentlySelected = selectedIds.contains(clicked.getId());
            if (currentlySelected) {
                selectedIds.remove(clicked.getId());
                if (!areContiguous(getSelectedSlots())) {
                    // Bấm bỏ ca ở giữa gây hở khoảng -> hoàn tác và thông báo
                    selectedIds.add(clicked.getId());
                    if (listener != null) listener.onInvalidGap();
                    return;
                }
            } else {
                selectedIds.add(clicked.getId());
                if (!areContiguous(getSelectedSlots())) {
                    // Chọn ca cách quãng -> hoàn tác và thông báo
                    selectedIds.remove(clicked.getId());
                    if (listener != null) listener.onInvalidGap();
                    return;
                }
            }
            notifyItemChanged(pos);
            notifyListener();
        });
    }

    private void notifyListener() {
        if (listener != null) listener.onSlotsChanged(getSelectedSlots());
    }

    @Override public int getItemCount() { return slots.size(); }

    static class VH extends RecyclerView.ViewHolder {
        final TimeSlotChip chip;
        VH(TimeSlotChip chip) { super(chip); this.chip = chip; }
    }
}
