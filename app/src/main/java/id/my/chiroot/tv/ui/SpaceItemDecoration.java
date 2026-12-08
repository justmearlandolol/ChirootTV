package id.my.chiroot.tv.ui;

import android.graphics.Rect;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Consistent card spacing for TV grids and rows (12–16dp band, no wasted
 * edge space): grid mode spaces cells apart on both axes; linear mode adds a
 * gap after every item except the last.
 */
public class SpaceItemDecoration extends RecyclerView.ItemDecoration {

    private final int gapPx;
    private final int spanCount; // >0 → grid mode

    private SpaceItemDecoration(int gapPx, int spanCount) {
        this.gapPx = gapPx;
        this.spanCount = spanCount;
    }

    public static SpaceItemDecoration grid(int gapPx, int spanCount) {
        return new SpaceItemDecoration(gapPx, Math.max(1, spanCount));
    }

    public static SpaceItemDecoration linear(int gapPx) {
        return new SpaceItemDecoration(gapPx, 0);
    }

    @Override
    public void getItemOffsets(@NonNull Rect outRect, @NonNull View view,
                               @NonNull RecyclerView parent,
                               @NonNull RecyclerView.State state) {
        if (gapPx <= 0) {
            return;
        }
        RecyclerView.Adapter<?> adapter = parent.getAdapter();
        int position = parent.getChildAdapterPosition(view);
        if (position == RecyclerView.NO_POSITION) {
            return;
        }
        if (spanCount > 1) {
            int column = position % spanCount;
            int row = position / spanCount;
            outRect.left = column * gapPx / spanCount;
            outRect.right = gapPx - (column + 1) * gapPx / spanCount;
            outRect.top = row == 0 ? 0 : gapPx;
            outRect.bottom = 0;
        } else {
            int count = adapter == null ? 0 : adapter.getItemCount();
            boolean horizontal = parent.getLayoutManager() != null
                    && ((androidx.recyclerview.widget.LinearLayoutManager)
                    parent.getLayoutManager()).getOrientation()
                    == RecyclerView.HORIZONTAL;
            if (horizontal) {
                outRect.right = position < count - 1 ? gapPx : 0;
            } else {
                outRect.bottom = position < count - 1 ? gapPx : 0;
            }
        }
    }
}
