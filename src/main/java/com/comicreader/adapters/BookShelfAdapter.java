package com.comicreader.adapters;

import android.content.Context;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.google.android.material.card.MaterialCardView;

import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.comicreader.R;
import com.comicreader.models.BookShelf;
import com.comicreader.utils.BlurTransformation;
import com.comicreader.utils.ComicStorage;

import java.io.File;
import java.util.List;
import java.util.Map;


public class BookShelfAdapter extends RecyclerView.Adapter<BookShelfAdapter.BookShelfViewHolder> {

    private static final String TAG = "BookShelfAdapter";

    private Context context;
    private List<BookShelf> bookShelves;
    private OnBookShelfClickListener listener;
    private String selectedShelfId = null; // 默认没有选中的书架
    private boolean isDarkMode = false; // 深色模式状态
    private String style = ComicStorage.BOOKSHELF_STYLE_NATIVE; // 书架展示样式
    private Map<String, String> shelfCovers = null; // 书架 id -> 首本漫画封面路径（卡片墙用）
    private int customTextColor = -1; // 自定义文字色：-1 表示跟随主题默认
    private int blurLevel = 0; // 书架封面缩略图模糊档位：0=关 1=轻度 2=重度

    // 卡片墙封面色块调色板（现代化同色系，稳定按书架 id 取色）
    private static final int[] COVER_PALETTE = {
            Color.parseColor("#534AB7"), // 靛紫
            Color.parseColor("#0F6E56"), // 青
            Color.parseColor("#993C1D"), // 珊瑚棕
            Color.parseColor("#185FA5"), // 蓝
            Color.parseColor("#993556"), // 玫红
            Color.parseColor("#3B6D11"), // 绿
            Color.parseColor("#854F0B"), // 琥珀
            Color.parseColor("#3C3489")  // 深紫
    };

    public interface OnBookShelfClickListener {
        void onBookShelfClick(BookShelf bookShelf);
        void onBookShelfLongClick(BookShelf bookShelf);
        void onFavoriteClick(BookShelf bookShelf);
    }

    // 视图类型与样式对应
    private static final int VIEW_TYPE_NATIVE = 0;
    private static final int VIEW_TYPE_CARDWALL = 1;
    private static final int VIEW_TYPE_BOTTOMTAB = 2;

    public BookShelfAdapter(Context context, List<BookShelf> bookShelves, OnBookShelfClickListener listener) {
        this.context = context;
        this.bookShelves = bookShelves;
        this.listener = listener;
    }

    @Override
    public int getItemViewType(int position) {
        if (ComicStorage.BOOKSHELF_STYLE_CARDWALL.equals(style)) {
            return VIEW_TYPE_CARDWALL;
        } else if (ComicStorage.BOOKSHELF_STYLE_BOTTOMTAB.equals(style)) {
            return VIEW_TYPE_BOTTOMTAB;
        }
        return VIEW_TYPE_NATIVE;
    }

    @Override
    public BookShelfViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        int layoutRes;
        switch (viewType) {
            case VIEW_TYPE_CARDWALL:
                layoutRes = R.layout.bookshelf_item_card;
                break;
            case VIEW_TYPE_BOTTOMTAB:
                layoutRes = R.layout.bookshelf_item_tab;
                break;
            default:
                layoutRes = R.layout.bookshelf_item;
                break;
        }
        View view = LayoutInflater.from(context).inflate(layoutRes, parent, false);
        return new BookShelfViewHolder(view);
    }

    @Override
    public void onBindViewHolder(BookShelfViewHolder holder, int position) {
        BookShelf bookShelf = bookShelves.get(position);
        boolean selected = selectedShelfId != null && selectedShelfId.equals(bookShelf.getId());

        // 名称
        if (holder.shelfName != null) {
            holder.shelfName.setText(bookShelf.getName());
        }
        // 数量
        if (holder.shelfCount != null) {
            holder.shelfCount.setText(bookShelf.getComicCount() + " 本漫画");
        }
        // 收藏星标按主题分别处理（见各 bind* 方法），此处不再统一设置

        if (ComicStorage.BOOKSHELF_STYLE_CARDWALL.equals(style)) {
            bindCardWall(holder, bookShelf, selected);
        } else if (ComicStorage.BOOKSHELF_STYLE_BOTTOMTAB.equals(style)) {
            bindBottomTab(holder, bookShelf, selected);
        } else {
            bindNative(holder, bookShelf, selected);
        }

        // 通用点击事件
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onBookShelfClick(bookShelf);
        });
        holder.itemView.setOnLongClickListener(v -> {
            if (listener != null) {
                listener.onBookShelfLongClick(bookShelf);
                return true;
            }
            return false;
        });
        if (holder.favoriteButton != null) {
            holder.favoriteButton.setOnClickListener(v -> {
                if (listener != null) listener.onFavoriteClick(bookShelf);
            });
        }
    }

    // 原生样式：虚线框 + 绿色选中态（保持原有观感）
    private void bindNative(BookShelfViewHolder holder, BookShelf bookShelf, boolean selected) {
        if (holder.shelfName != null) {
            holder.shelfName.setTextColor(ContextCompat.getColor(context,
                    isDarkMode ? android.R.color.white : android.R.color.black));
        }
        if (holder.shelfCount != null) {
            holder.shelfCount.setTextColor(ContextCompat.getColor(context,
                    isDarkMode ? android.R.color.white : android.R.color.black));
        }
        // 原生主题：仅收藏时显示金色实心星，未收藏不显示（不用 ic_star_empty）
        if (holder.favoriteButton != null) {
            if (bookShelf.isFavorite()) {
                holder.favoriteButton.setVisibility(View.VISIBLE);
                holder.favoriteButton.setImageResource(R.drawable.ic_star_filled);
                holder.favoriteButton.clearColorFilter(); // 用 drawable 自带金色 tint
            } else {
                holder.favoriteButton.setVisibility(View.GONE);
            }
        }
        if (selected) {
            holder.itemView.setBackgroundResource(isDarkMode
                    ? R.drawable.selected_bookshelf_background
                    : R.drawable.selected_comic_background);
        } else {
            holder.itemView.setBackgroundResource(
                    isDarkMode ? R.drawable.dashed_border_white : R.drawable.dashed_border_black);
        }
        applyCustomText(holder);
    }

    // 卡片墙样式：优先显示书架首本漫画真实封面，无封面时回退品牌色 + 首字
    private void bindCardWall(BookShelfViewHolder holder, BookShelf bookShelf, boolean selected) {
        int coverColor = COVER_PALETTE[Math.abs(bookShelf.getId().hashCode()) % COVER_PALETTE.length];
        if (holder.shelfCover != null) {
            holder.shelfCover.setBackgroundColor(coverColor);
        }

        // 解析该书架的封面路径
        String coverPath = (shelfCovers != null) ? shelfCovers.get(bookShelf.getId()) : null;
        boolean hasCover = coverPath != null && new File(coverPath).exists();

        if (holder.shelfCoverImage != null) {
            if (hasCover) {
                holder.shelfCoverImage.setVisibility(View.VISIBLE);
                com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> rb =
                        Glide.with(context).load(coverPath);
                // 模糊档位：1=轻度 BlurTransformation(50,10)，2=重度 BlurTransformation(10,5)
                if (blurLevel == 1) {
                    // 模糊缩略图无需原图细节，先以小尺寸解码，解码与变换都更快
                    rb.override(160, 213).transform(new CenterCrop(), BlurTransformation.LIGHT);
                } else if (blurLevel == 2) {
                    rb.override(160, 213).transform(new CenterCrop(), BlurTransformation.HEAVY);
                } else {
                    rb.centerCrop();
                }
                rb.into(holder.shelfCoverImage);
            } else {
                holder.shelfCoverImage.setVisibility(View.GONE);
                Glide.with(context).clear(holder.shelfCoverImage);
                holder.shelfCoverImage.setImageDrawable(null);
            }
        }

        // 有封面时隐藏首字，无封面回退首字占位
        if (holder.shelfInitial != null) {
            if (hasCover) {
                holder.shelfInitial.setVisibility(View.GONE);
            } else {
                holder.shelfInitial.setVisibility(View.VISIBLE);
                String name = bookShelf.getName();
                holder.shelfInitial.setText(
                        (name != null && !name.isEmpty()) ? name.substring(0, 1) : "书");
            }
        }

        if (holder.shelfName != null) {
            holder.shelfName.setTextColor(ContextCompat.getColor(context,
                    isDarkMode ? android.R.color.white : android.R.color.black));
        }
        if (holder.shelfCount != null) {
            holder.shelfCount.setTextColor(ContextCompat.getColor(context,
                    isDarkMode ? R.color.shelfTabUnselectedText : android.R.color.black));
        }
        // 收藏星标：收藏时显示黄色实心星，未收藏不显示（不用空心星 ic_star_empty）
        if (holder.favoriteButton != null) {
            if (bookShelf.isFavorite()) {
                holder.favoriteButton.setVisibility(View.VISIBLE);
                holder.favoriteButton.setImageResource(R.drawable.ic_star_filled);
                holder.favoriteButton.setColorFilter(
                        ContextCompat.getColor(context, R.color.star_yellow));
            } else {
                holder.favoriteButton.setVisibility(View.GONE);
            }
        }
        if (holder.selectedOverlay != null) {
            holder.selectedOverlay.setVisibility(selected ? View.VISIBLE : View.GONE);
        }
        if (holder.selectedCheck != null) {
            holder.selectedCheck.setVisibility(selected ? View.VISIBLE : View.GONE);
        }
        // 选中态在卡片本身加一圈醒目的主题色描边（不依赖覆盖层 z 序，确保一定可见）
        if (holder.shelfCard != null) {
            float density = context.getResources().getDisplayMetrics().density;
            // 底色随昼夜：夜间用深色 shelfCardBg，日间用白色（与黑字搭配，保证对比度）
            int cardBg = ContextCompat.getColor(context,
                    isDarkMode ? R.color.shelfCardBg : android.R.color.white);
            holder.shelfCard.setCardBackgroundColor(cardBg);
            if (selected) {
                int stroke = ContextCompat.getColor(context, R.color.shelfCardSelectedStroke);
                holder.shelfCard.setStrokeColor(stroke);
                holder.shelfCard.setStrokeWidth((int) (4 * density));
            } else {
                holder.shelfCard.setStrokeWidth(0);
            }
        }
        applyCustomText(holder);
    }

    // 底部 Tab（胶囊导航）样式：胶囊选中态 + 已收藏小星标指示
    private void bindBottomTab(BookShelfViewHolder holder, BookShelf bookShelf, boolean selected) {
        int textColor = ContextCompat.getColor(context,
                selected ? R.color.shelfTabSelectedText : R.color.shelfTabUnselectedText);
        holder.itemView.setBackgroundResource(
                selected ? R.drawable.shelf_tab_selected : R.drawable.shelf_tab_unselected);
        if (holder.shelfName != null) {
            holder.shelfName.setTextColor(textColor);
        }
        if (holder.shelfCount != null) {
            holder.shelfCount.setTextColor(textColor);
        }
        if (holder.shelfIcon != null) {
            holder.shelfIcon.setColorFilter(textColor);
        }
        // 胶囊内空间有限，仅对已收藏书架显示小星标作为状态指示；收藏切换走长按菜单
        if (holder.favoriteButton != null) {
            if (bookShelf.isFavorite()) {
                holder.favoriteButton.setVisibility(View.VISIBLE);
                holder.favoriteButton.setImageResource(R.drawable.ic_star_filled);
                holder.favoriteButton.setColorFilter(textColor);
            } else {
                holder.favoriteButton.setVisibility(View.GONE);
            }
        }
        applyCustomText(holder);
    }

    @Override
    public int getItemCount() {
        return bookShelves != null ? bookShelves.size() : 0;
    }

    public static class BookShelfViewHolder extends RecyclerView.ViewHolder {
        TextView shelfName;
        TextView shelfCount;
        ImageView favoriteButton;
        ImageView shelfIcon;
        FrameLayout shelfCover;
        ImageView shelfCoverImage;
        TextView shelfInitial;
        View selectedOverlay;
        ImageView selectedCheck;
        MaterialCardView shelfCard;

        public BookShelfViewHolder(View itemView) {
            super(itemView);
            shelfName = itemView.findViewById(R.id.shelf_name);
            shelfCount = itemView.findViewById(R.id.shelf_count);
            favoriteButton = itemView.findViewById(R.id.favorite_button);
            shelfIcon = itemView.findViewById(R.id.shelf_icon);
            shelfCover = itemView.findViewById(R.id.shelf_cover);
            shelfCoverImage = itemView.findViewById(R.id.shelf_cover_image);
            shelfInitial = itemView.findViewById(R.id.shelf_initial);
            selectedOverlay = itemView.findViewById(R.id.shelf_selected_overlay);
            selectedCheck = itemView.findViewById(R.id.shelf_selected_check);
            shelfCard = itemView.findViewById(R.id.shelf_card);
        }
    }

    // 更新数据
    public void updateData(List<BookShelf> newBookShelves) {
        this.bookShelves = newBookShelves;
        notifyDataSetChanged();
    }

    // 获取书架列表
    public List<BookShelf> getBookShelves() {
        return bookShelves;
    }

    // 设置选中的书架ID
    public void setSelectedShelfId(String shelfId) {
        this.selectedShelfId = shelfId;
        notifyDataSetChanged();
    }

    /**
     * 切换选中书架，<b>只重绑「原选中 + 新选中」两个条目</b>。
     * <p><b>为什么需要它</b>：原先切书架页时调用的是 {@code setSelectedShelfId} + 无脑
     * {@code notifyDataSetChanged()}，等于把整条书架栏（每张卡片都是一组封面拼贴）全部重绑一遍。
     * 高亮只是两个条目的背景色差异，为它白刷一整条纯属浪费 —— 实测这就是「切一次书架卡一下」
     * 的主要来源之一。用 {@code notifyItemChanged} 只刷真正变了背景的那两个。</p>
     */
    public void selectShelf(String shelfId) {
        String old = selectedShelfId;
        boolean oldNull = (old == null);
        boolean newNull = (shelfId == null);
        if (oldNull && newNull) return;
        if (!oldNull && !newNull && old.equals(shelfId)) return;
        selectedShelfId = shelfId;
        int oldPos = indexOfShelf(old);
        int newPos = indexOfShelf(shelfId);
        if (oldPos >= 0) notifyItemChanged(oldPos);
        if (newPos >= 0 && newPos != oldPos) notifyItemChanged(newPos);
    }

    // 书架 id -> 当前列表下标（找不到返回 -1）
    private int indexOfShelf(String shelfId) {
        if (shelfId == null || bookShelves == null) return -1;
        for (int i = 0; i < bookShelves.size(); i++) {
            BookShelf s = bookShelves.get(i);
            if (s != null && shelfId.equals(s.getId())) return i;
        }
        return -1;
    }

    // 清除选中状态
    public void clearSelection() {
        this.selectedShelfId = null;
        notifyDataSetChanged();
    }

    public void setDarkMode(boolean darkMode) {
        this.isDarkMode = darkMode;
        notifyDataSetChanged();
    }

    // 设置书架封面缩略图模糊档位：0=关 1=轻度 2=重度，并立即刷新
    public void setBlurLevel(int level) {
        this.blurLevel = level;
        notifyDataSetChanged();
    }

    // 设置书架区自定义文字颜色（-1 表示跟随主题默认），并立即刷新
    public void setCustomTextColor(int color) {
        this.customTextColor = color;
        notifyDataSetChanged();
    }

    // 应用自定义文字色（书架区三个样式共用）：覆盖书名、数量
    // 注意：原生主题（native）的文件夹图标不随文字色变更，保持默认色
    private void applyCustomText(BookShelfViewHolder holder) {
        if (customTextColor == -1) return;
        if (holder.shelfName != null) holder.shelfName.setTextColor(customTextColor);
        if (holder.shelfCount != null) holder.shelfCount.setTextColor(customTextColor);
        if (holder.shelfIcon != null
                && !ComicStorage.BOOKSHELF_STYLE_NATIVE.equals(style)) {
            holder.shelfIcon.setColorFilter(customTextColor);
        }
    }

    public boolean isDarkMode() {
        return isDarkMode;
    }

    // 设置书架展示样式（native/cardwall/bottomtab）
    public void setStyle(String style) {
        if (style == null) style = ComicStorage.BOOKSHELF_STYLE_NATIVE;
        if (!style.equals(this.style)) {
            this.style = style;
            notifyDataSetChanged();
        }
    }

    public String getStyle() {
        return style;
    }

    // 设置书架封面映射（书架 id -> 首本漫画封面路径），卡片墙样式使用
    public void setShelfCovers(Map<String, String> covers) {
        this.shelfCovers = covers;
        notifyDataSetChanged();
    }
}
