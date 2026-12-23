package com.comicreader.utils;

import android.graphics.Rect;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

/**
 * 网格间距装饰：<b>列间距与行间距分开</b>。
 * <p>为什么必须两个参数：{@code comic_item_spacing}（列间）与 {@code comic_row_spacing}（行间）
 * 是两个独立的 dimens，共用一个值会同时牵动两者 —— 想单独把行距收窄就无解。</p>
 * <p>语义：<ul>
 *   <li>左右各取 {@code columnSpacing / 2} → 相邻两列的缝隙正好 = columnSpacing；</li>
 *   <li>首行顶部与每行底部各取 {@code rowSpacing} → 相邻两行的缝隙 = rowSpacing
 *       （后面每行的 top 都是 0，缝隙完全由上一行的 bottom 提供）。</li>
 * </ul></p>
 */
public class GridSpacingItemDecoration extends RecyclerView.ItemDecoration {
    private final int spanCount;
    /** 相邻两列的左右空隙（每个条目左右各让一半） */
    private final int columnSpacing;
    /** 相邻两行的上下空隙（首行顶部、每行底部各取这个值） */
    private final int rowSpacing;
    private final boolean includeEdge;

    /** 行列同值时用这个（拖动缩略图网格等场景） */
    public GridSpacingItemDecoration(int spanCount, int spacing, boolean includeEdge) {
        this(spanCount, spacing, spacing, includeEdge);
    }

    public GridSpacingItemDecoration(int spanCount, int columnSpacing, int rowSpacing,
                                     boolean includeEdge) {
        this.spanCount = spanCount;
        this.columnSpacing = columnSpacing;
        this.rowSpacing = rowSpacing;
        this.includeEdge = includeEdge;
    }

    @Override
    public void getItemOffsets(Rect outRect, View view, RecyclerView parent, RecyclerView.State state) {
        int position = parent.getChildAdapterPosition(view);
        int column = position % spanCount;

        if (includeEdge) {
            // 左右对称：首列左边缘 = columnSpacing/2，末列右边缘由 RecyclerView 的 padding 补齐；
            // 列间总间距 = 左item的right半 + 右item的left半 = columnSpacing
            outRect.left = columnSpacing / 2;
            outRect.right = columnSpacing / 2;

            // 首行顶部留白（用行间距，与行间保持一致）
            if (position < spanCount) {
                outRect.top = rowSpacing;
            }
            // 每行底部留白 → 两行之间的缝隙 = rowSpacing
            outRect.bottom = rowSpacing;
        } else {
            outRect.left = column * columnSpacing / spanCount;
            outRect.right = columnSpacing - (column + 1) * columnSpacing / spanCount;

            if (position >= spanCount) {
                outRect.top = rowSpacing;
            }
        }
    }
}
