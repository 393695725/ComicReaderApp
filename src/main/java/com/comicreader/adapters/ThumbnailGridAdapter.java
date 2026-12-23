package com.comicreader.adapters;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.target.Target;
import com.comicreader.R;

import java.util.List;

/**
 * 图片漫画预览宫格适配器。
 * 每个格子加载对应页的图片（小尺寸解码，避免大图 OOM），下方显示页码作为名称。
 * 支持动态列数（3/4/5）与竖/横比例方向，图片高度按列数等比缩放，保持固定宽高比。
 */
public class ThumbnailGridAdapter extends RecyclerView.Adapter<ThumbnailGridAdapter.ThumbViewHolder> {

    public interface OnThumbClickListener {
        void onThumbClick(int position);
    }

    // 预览固定宽高比（高 = 宽 * 此系数），列数变化时整体等比缩放
    private static final float ASPECT = 1.4f;

    private final Context context;
    private final List<String> imagePaths;
    private int columnCount;
    private boolean vertical = true; // 预览比例方向：true=竖向(高>宽) false=横向(宽>高)
    private boolean showName = true; // 是否显示文件名（全局通用设置）
    private int thumbWidth;
    private int thumbHeight;
    private int currentPosition = -1; // 当前所在页（高亮显示，-1 表示不高亮）
    private OnThumbClickListener listener;

    public ThumbnailGridAdapter(Context context, List<String> imagePaths) {
        this(context, imagePaths, 3);
    }

    public ThumbnailGridAdapter(Context context, List<String> imagePaths, int columnCount) {
        this.context = context;
        this.imagePaths = imagePaths;
        this.columnCount = columnCount;
        recomputeSizes();
    }

    public void setColumnCount(int columnCount) {
        this.columnCount = columnCount;
        recomputeSizes();
    }

    // 根据列数重新计算单格宽高（宽度约=屏宽/列数，高度按比例）
    private void recomputeSizes() {
        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        // 减去宫格左右内边距（panel/RecyclerView 各约 4dp）留点余量，下限 80px 防极端窄屏
        this.thumbWidth = Math.max(80, screenWidth / columnCount);
        // 竖向：高 = 宽 * ASPECT（高>宽）；横向：高 = 宽 / ASPECT（宽>高）
        this.thumbHeight = vertical
                ? (int) (thumbWidth * ASPECT)
                : (int) (thumbWidth / ASPECT);
    }

    // 设置预览比例方向：true=竖向，false=横向
    public void setOrientation(boolean vertical) {
        this.vertical = vertical;
        recomputeSizes();
    }

    public boolean isVertical() {
        return vertical;
    }

    // 设置是否显示文件名（预览宫格全局通用）
    public void setShowName(boolean show) {
        this.showName = show;
    }

    // 设置当前所在页（在宫格中高亮显示，便于回跳定位）；传 -1 取消高亮
    public void setCurrentPosition(int pos) {
        this.currentPosition = pos;
    }

    public void setOnThumbClickListener(OnThumbClickListener l) {
        this.listener = l;
    }

    @NonNull
    @Override
    public ThumbViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(context).inflate(R.layout.thumbnail_grid_item, parent, false);
        return new ThumbViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ThumbViewHolder holder, int position) {
        String path = imagePaths.get(position);
        // 小尺寸解码，复用以 Glide 磁盘缓存
        Glide.with(context)
                .load(path)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .override(thumbWidth, thumbHeight)
                .placeholder(android.R.color.darker_gray)
                .into(holder.image);

        // 显式设置预览高度（按比例），让不同列数下格子高度等比变化
        ViewGroup.LayoutParams lp = holder.image.getLayoutParams();
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
        lp.height = thumbHeight;
        holder.image.setLayoutParams(lp);

        // 名称直接用文件名（取路径最后一段，去掉可能的 query 参数）
        String name = path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
        int q = name.indexOf('?');
        if (q >= 0) name = name.substring(0, q);
        holder.label.setText(name);
        // 全局开关：不显示名称时直接隐藏文件名文字
        holder.label.setVisibility(showName ? View.VISIBLE : View.GONE);

        // 当前所在页高亮：强调色描边边框，其余保持常规卡片背景
        boolean isCurrent = (position == currentPosition);
        holder.card.setBackgroundResource(
                isCurrent ? R.drawable.thumb_highlight_bg : R.drawable.batch_button_bg);
        holder.label.setTextColor(isCurrent
                ? context.getResources().getColor(R.color.colorAccent)
                : context.getResources().getColor(android.R.color.white));

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onThumbClick(position);
            }
        });
    }

    @Override
    public int getItemCount() {
        return imagePaths.size();
    }

    static class ThumbViewHolder extends RecyclerView.ViewHolder {
        ImageView image;
        TextView label;
        View card;

        ThumbViewHolder(@NonNull View itemView) {
            super(itemView);
            image = itemView.findViewById(R.id.thumb_image);
            label = itemView.findViewById(R.id.thumb_label);
            card = itemView.findViewById(R.id.thumb_card);
        }
    }
}
