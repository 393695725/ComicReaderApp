package com.comicreader.adapters;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.comicreader.R;
import com.comicreader.models.BrowseEntry;
import com.comicreader.utils.EbookTxtCoverDrawable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 浏览模式的列表适配器（宫格 / 列表 × 漫画 / 文件夹，共 4 个 viewType）。
 *
 * <p><b>复用现有布局，不新建条目布局</b>：漫画卡走 {@code comic_item.xml} /
 * {@code comic_item_list.xml}，文件夹卡走 {@code comic_group_item.xml} /
 * {@code comic_group_item_list.xml} —— 观感与书架完全一致（同样的卡片圆角、3:4 封面、
 * 38dp 标题、2×2 四格拼贴与紫色外框）。</p>
 *
 * <p>★<b>绑定过程里绝不碰磁盘</b>：只读 {@link BrowseEntry} 的字段。文件夹的 2×2 封面由
 * {@link CoverLoader} 异步请求，回调后只 {@code notifyItemChanged} 刷新那一条
 * （先判 {@code getBindingAdapterPosition() != NO_POSITION}，否则复用中的条目会刷到别人身上）。</p>
 *
 * <p>★<b>只读语义</b>：不显示收藏星标、不显示阅读进度角标、不提供长按（无多选 / 拖动 / 删除 /
 * 重命名 / 移动）。列表模式的第二行（{@code comic_progress} / {@code group_count}）改当副标题用。</p>
 */
public class BrowseAdapter extends RecyclerView.Adapter<BrowseAdapter.EntryViewHolder> {

    private static final int VIEW_COMIC_GRID = 0;
    private static final int VIEW_FOLDER_GRID = 1;
    private static final int VIEW_COMIC_LIST = 2;
    private static final int VIEW_FOLDER_LIST = 3;

    /** 文件夹卡 2×2 拼贴的槽位数（与 ComicAdapter 的分组卡片同口径） */
    private static final int GROUP_COVER_MAX = 4;

    /** 文件夹封面异步加载器（实现在宿主，内部一定是「后台算 + 主线程回调」） */
    public interface CoverLoader {
        /**
         * @param entry 目标文件夹条目
         * @param max   最多要几张（恒为 {@link #GROUP_COVER_MAX}）
         * @param cb    结果回调（主线程）
         */
        void requestFolderCovers(BrowseEntry entry, int max, FolderCoverCallback cb);
    }

    /** 文件夹封面回调 */
    public interface FolderCoverCallback {
        void onCoversReady(BrowseEntry entry, List<String> covers);
    }

    /** 压缩包漫画（.zip / .cbz）首图封面异步请求（后台只取首张图，不整包解压） */
    public interface ZipCoverRequester {
        void requestZipCover(BrowseEntry entry);
    }

    /** 条目点击 */
    public interface OnEntryClickListener {
        void onEntryClick(BrowseEntry entry);
    }

    private final Context context;
    private final List<BrowseEntry> entries = new ArrayList<>();
    private boolean listMode = false;
    private boolean darkMode = true;
    private boolean ebookMode = false;
    private CoverLoader coverLoader;
    private ZipCoverRequester zipCoverRequester;
    private OnEntryClickListener listener;

    public BrowseAdapter(Context context) {
        this.context = context;
    }

    public void setEntries(List<BrowseEntry> newEntries) {
        entries.clear();
        if (newEntries != null) entries.addAll(newEntries);
        notifyDataSetChanged();
    }

    /** 宫格 / 列表切换（调用方负责随后 notifyDataSetChanged） */
    public void setListMode(boolean listMode) {
        this.listMode = listMode;
    }

    public boolean isListMode() {
        return listMode;
    }

    public void setDarkMode(boolean darkMode) {
        this.darkMode = darkMode;
    }

    /** 电子书浏览模式：TXT 用 ic_file，文件夹不请求图片拼贴封面（只显示默认文件夹图标） */
    public void setEbookMode(boolean ebookMode) {
        this.ebookMode = ebookMode;
    }

    public boolean isEbookMode() {
        return ebookMode;
    }

    public void setCoverLoader(CoverLoader coverLoader) {
        this.coverLoader = coverLoader;
    }

    /** 可选：null 时 zip 卡片只显示压缩包图标，不异步取封面 */
    public void setZipCoverRequester(ZipCoverRequester zipCoverRequester) {
        this.zipCoverRequester = zipCoverRequester;
    }

    /** 查找条目当前位置（异步封面回调精确刷新用；找不到返回 NO_POSITION） */
    public int indexOfEntry(BrowseEntry entry) {
        if (entry == null) return RecyclerView.NO_POSITION;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i) == entry) return i;
        }
        return RecyclerView.NO_POSITION;
    }

    public void setOnEntryClickListener(OnEntryClickListener listener) {
        this.listener = listener;
    }

    // ==================== RecyclerView.Adapter ====================

    @Override
    public int getItemViewType(int position) {
        BrowseEntry entry = entries.get(position);
        boolean folder = (entry.getType() == BrowseEntry.TYPE_FOLDER);
        if (listMode) return folder ? VIEW_FOLDER_LIST : VIEW_COMIC_LIST;
        return folder ? VIEW_FOLDER_GRID : VIEW_COMIC_GRID;
    }

    @NonNull
    @Override
    public EntryViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(context);
        int layoutRes;
        boolean folder;
        switch (viewType) {
            case VIEW_FOLDER_GRID:
                layoutRes = R.layout.comic_group_item;
                folder = true;
                break;
            case VIEW_FOLDER_LIST:
                layoutRes = R.layout.comic_group_item_list;
                folder = true;
                break;
            case VIEW_COMIC_LIST:
                layoutRes = R.layout.comic_item_list;
                folder = false;
                break;
            case VIEW_COMIC_GRID:
            default:
                layoutRes = R.layout.comic_item;
                folder = false;
                break;
        }
        View item = inflater.inflate(layoutRes, parent, false);
        return new EntryViewHolder(item, folder, listMode);
    }

    @Override
    public void onBindViewHolder(@NonNull EntryViewHolder holder, int position) {
        if (position < 0 || position >= entries.size()) return;
        BrowseEntry entry = entries.get(position);
        // ★ViewHold 复用的每一处外观状态都在 bind 开头无条件重置（早退之前），
        //   否则上一个条目的星标 / 底色 / 拼贴会残留到这一条上。
        resetAppearance(holder);
        if (entry.getType() == BrowseEntry.TYPE_FOLDER) {
            bindFolder(holder, entry);
        } else {
            bindComic(holder, entry);
        }
    }

    @Override
    public int getItemCount() {
        return entries.size();
    }

    // ==================== 绑定 ====================

    /** 无条件重置所有随条目变化的外观（复用防护，必须排在一切早退之前） */
    private void resetAppearance(EntryViewHolder holder) {
        if (holder.favorite != null) holder.favorite.setVisibility(View.GONE);
        if (holder.cover != null) {
            holder.cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            holder.cover.setPadding(0, 0, 0, 0);
            holder.cover.setVisibility(View.VISIBLE);
        }
        // 复用防护：上一个条目可能是 TXT（封面位置画了书名书封），这一条不能残留
        if (holder.coverText != null) {
            holder.coverText.setVisibility(View.GONE);
            holder.coverText.setBackground(null);
        }
        if (holder.subtitle != null) {
            holder.subtitle.setVisibility(View.GONE);
            holder.subtitle.setBackgroundColor(Color.TRANSPARENT);
        }
        if (holder.coverGrid != null) holder.coverGrid.setBackgroundResource(0);
        // ★条目底色 / 背景，与书库 ComicAdapter.applyItemBackground 完全同口径：
        //   列表（根是 LinearLayout）→ 按昼夜铺行底色；
        //   宫格（根是 CardView）→ 必须 setBackgroundResource(0) 清成透明。
        // 为什么宫格非清不可：两个条目布局只在 XML 写了 android:background，而 CardView
        // 在构造末尾会用自身的 RoundRectDrawable 覆盖它（CardView 没有重写
        // setBackgroundDrawable），未声明 app:cardBackgroundColor 时回落 ?attr/colorBackground
        // —— 本项目是浅色父主题（无 values-night），于是宫格条目恒为白底；深色模式下标题
        // 取白色 ⇒ 白字压白底，直接不可读。清成透明后由浏览容器底色（昼夜黑/白）托底，
        // 文字色按昼夜（深白 / 浅黑）即可读。
        // 本方法在 onBindViewHolder 开头调用、无条件执行，因此 ViewHolder 复用也安全。
        if (listMode) {
            holder.itemView.setBackgroundColor(ContextCompat.getColor(context,
                    darkMode ? R.color.cardBackground : R.color.file_item_bg_light));
        } else {
            holder.itemView.setBackgroundResource(0);
        }
    }

    /** 浏览模式宫格标题显示 3 行；书架共用同一布局，只在运行时改本 Adapter 的 ViewHolder。 */
    private void applyBrowseTitleLines(TextView title) {
        if (title == null || listMode) return;
        if (title.getMaxLines() != 3) title.setMaxLines(3);
        ViewGroup.LayoutParams lp = title.getLayoutParams();
        int target = dp(54);
        if (lp != null && lp.height != target) {
            lp.height = target;
            title.setLayoutParams(lp);
        }
    }

    private void bindComic(EntryViewHolder holder, BrowseEntry entry) {
        applyBrowseTitleLines(holder.title);
        if (holder.title != null) holder.title.setText(displayTitle(entry));

        int titleColor;
        int subColor;
        if (listMode) {
            titleColor = darkMode
                    ? ContextCompat.getColor(context, android.R.color.white)
                    : ContextCompat.getColor(context, R.color.dialog_text_primary_light);
            subColor = darkMode
                    ? ContextCompat.getColor(context, R.color.textSecondary)
                    : ContextCompat.getColor(context, R.color.dialog_text_secondary_light);
        } else {
            // 宫格：深色底=白字、浅色底=黑字（与 ComicAdapter 完全一致）
            titleColor = subColor = darkMode
                    ? ContextCompat.getColor(context, android.R.color.white)
                    : ContextCompat.getColor(context, android.R.color.black);
        }
        if (holder.title != null) holder.title.setTextColor(titleColor);

        if (listMode && holder.subtitle != null) {
            // 列表模式把 comic_progress 当副标题用（浏览态没有阅读进度）
            holder.subtitle.setText(buildComicSubtitle(entry));
            holder.subtitle.setTextColor(subColor);
            holder.subtitle.setVisibility(View.VISIBLE);
        }

        ImageView cover = holder.cover;
        if (cover != null) {
            // PDF / EPUB / MOBI 都用「添加文件浏览器」同款图标（ic_pdf / ic_epub / ic_mobi）；
            // zip / cbz 先用 ic_zip 占位，后台取到包内首图后再精确刷新切回缩略图。
            boolean zipHasCover = entry.isZip() && entry.getCoverPath() != null;
            int fileIcon = 0;
            if (entry.isPdf()) fileIcon = R.drawable.ic_pdf;
            else if (entry.isEpub()) fileIcon = R.drawable.ic_epub;
            else if (entry.isMobi()) fileIcon = R.drawable.ic_mobi;
            else if (entry.isTxt()) fileIcon = R.drawable.ic_txt;
            else if (entry.isZip() && !zipHasCover) fileIcon = R.drawable.ic_zip;
            if (ebookMode && entry.isTxt()) {
                // 电子书浏览模式：TXT 卡封面画成「橙黄折角文件 + 底部 TXT 色带 + 中间书名」，
                // 版式与 PDF/EPUB/MOBI 三张图片图标同一支（见 EbookTxtCoverDrawable）。
                Glide.with(context).clear(cover);
                bindTxtCover(cover, entry);
            } else if (fileIcon != 0) {
                Glide.with(context).clear(cover);
                cover.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                // 与默认文件夹图标同口径（宫格 4dp / 列表 6dp）：图标随封面宽度一起缩放，
                // 不再用写死的 18dp —— 4 列时封面窄，18dp 会把图标挤得很小，比例和 3 列不一致。
                int pad = dp(listMode ? 6 : 4);
                cover.setPadding(pad, pad, pad, pad);
                cover.setImageResource(fileIcon);
            } else {
                String coverPath = entry.getCoverPath();
                if (coverPath != null) {
                    Glide.with(context)
                            .load(coverPath)
                            .placeholder(R.drawable.cover_placeholder)
                            .error(R.drawable.cover_placeholder)
                            .into(cover);
                } else {
                    // 清掉可能仍在排队的旧请求（复用 ViewHolder 时旧回调会落到这块视图上）
                    Glide.with(context).clear(cover);
                    cover.setImageResource(R.drawable.cover_placeholder);
                }
            }
            // zip 无封面时异步请求首图：coversRequested 保证同一条目只请求一次，
            // 回调为空时也不会「请求 → notifyItemChanged → 再请求」死循环
            if (entry.isZip() && !zipHasCover && zipCoverRequester != null
                    && !entry.isCoversRequested()) {
                entry.setCoversRequested(true);
                zipCoverRequester.requestZipCover(entry);
            }
        }

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onEntryClick(entry);
        });
        // 只读：不提供长按（无多选 / 拖动 / 删除 / 重命名 / 移动）
        holder.itemView.setOnLongClickListener(null);
    }

    private void bindFolder(EntryViewHolder holder, BrowseEntry entry) {
        applyBrowseTitleLines(holder.title);
        if (holder.title != null) holder.title.setText(entry.getName());

        int titleColor;
        int subColor;
        if (listMode) {
            titleColor = darkMode
                    ? ContextCompat.getColor(context, android.R.color.white)
                    : ContextCompat.getColor(context, R.color.dialog_text_primary_light);
            subColor = darkMode
                    ? ContextCompat.getColor(context, R.color.textSecondary)
                    : ContextCompat.getColor(context, R.color.dialog_text_secondary_light);
        } else {
            titleColor = darkMode
                    ? ContextCompat.getColor(context, android.R.color.white)
                    : ContextCompat.getColor(context, android.R.color.black);
            subColor = Color.WHITE;
        }
        if (holder.title != null) holder.title.setTextColor(titleColor);

        if (holder.subtitle != null) {
            // 宫格 = 压在封面左上角的半透明角标「N 项」；列表 = 行内副标题「文件夹 · N 项」
            holder.subtitle.setText(listMode
                    ? ("文件夹 · " + entry.getItemCount() + " 项")
                    : (entry.getItemCount() + " 项"));
            holder.subtitle.setTextColor(subColor);
            holder.subtitle.setBackgroundColor(listMode ? Color.TRANSPARENT : 0x80000000);
            holder.subtitle.setVisibility(View.VISIBLE);
        }

        bindFolderCovers(holder, entry);

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onEntryClick(entry);
        });
        holder.itemView.setOnLongClickListener(null);
    }

    /**
     * 文件夹封面。两种形态，一眼区分「有缩略图 / 没有缩略图」：
     * <ul>
     *   <li><b>有封面</b>：固定 2×2 四格（与 ComicAdapter.bindGroupCovers 同口径），两行恒
     *       {@code VISIBLE}、4 个槽恒 {@code VISIBLE}，不足的张数放中性占位块；紫色外框
     *       （{@code bg_group_cover_frame[_small]}）只在此时挂上；</li>
     *   <li><b>没有封面</b>：不再摆 4 个灰色空块，改成淡底 + 一枚居中的蓝色立体文件夹图标
     *       （{@code browse_folder_icon} PNG，自带配色不加 tint），角标「N 项」照旧压在左上角。</li>
     * </ul>
     * 没封面时仍发一次异步请求，同一个 {@link BrowseEntry} 只请求一次
     * （{@code coversRequested} 一旦置 true 不再复位，否则会「请求→重绑→再请求」死循环）；
     * 后台真找到了封面会回调 {@code notifyItemChanged}，这里再切回四格形态。
     */
    private void bindFolderCovers(EntryViewHolder holder, BrowseEntry entry) {
        List<String> covers = entry.getCoverPaths();
        int count = (covers == null) ? 0 : Math.min(covers.size(), GROUP_COVER_MAX);
        boolean hasCovers = count > 0;

        if (holder.coverGrid != null) {
            if (hasCovers) {
                holder.coverGrid.setBackgroundResource(listMode
                        ? R.drawable.bg_group_cover_frame_small
                        : R.drawable.bg_group_cover_frame);
                if (!listMode) holder.coverGrid.setPadding(dp(6), dp(6), dp(6), dp(6));
            } else {
                // 没有缩略图：给一个和卡片底色略有区分的淡底，衬托中间的文件夹图标，
                // 同时不挂紫框（紫框是「封面已就绪」的专用标志，别和默认样式混淆）。
                holder.coverGrid.setBackgroundColor(ContextCompat.getColor(context,
                        darkMode ? R.color.cardBackground : R.color.file_item_bg_light));
                // 宫格（尤其 4 列）槽位很窄，把外层 6dp 让出来给图标；列表模式保留原样。
                if (!listMode) holder.coverGrid.setPadding(0, 0, 0, 0);
            }
        }

        if (holder.covers != null) {
            if (hasCovers) {
                if (holder.row2 != null) holder.row2.setVisibility(View.VISIBLE);
                setRowWeight(holder.row1, 1f);
                setRowWeight(holder.row2, 1f);
                for (int i = 0; i < GROUP_COVER_MAX; i++) {
                    ImageView iv = holder.covers[i];
                    if (iv == null) continue;
                    iv.setVisibility(View.VISIBLE);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setPadding(0, 0, 0, 0);
                    // 槽位可能刚被「默认文件夹图标」用过，必须清 tint，否则 Glide 加载的
                    // 缩略图会被上一层颜色滤镜整张染色。
                    iv.setImageTintList(null);
                    String path = (i < count && covers != null) ? covers.get(i) : null;
                    if (path == null) {
                        Glide.with(context).clear(iv);
                        iv.setImageResource(R.drawable.cover_placeholder);
                    } else {
                        Glide.with(context)
                                .load(path)
                                .placeholder(R.drawable.cover_placeholder)
                                .error(R.drawable.cover_placeholder)
                                .into(iv);
                    }
                }
            } else {
                // 没有缩略图：隐藏下面一行和三个副槽，让第一个槽独占整个封面区，
                // 居中放一枚文件夹图标。复用 ViewHolder 时这里必须逐个恢复可见性/缩放/颜色，
                // 上一个条目的四格拼贴才不会残留。
                if (holder.row2 != null) holder.row2.setVisibility(View.GONE);
                setRowWeight(holder.row1, 1f);
                for (int i = 0; i < GROUP_COVER_MAX; i++) {
                    ImageView iv = holder.covers[i];
                    if (iv == null) continue;
                    Glide.with(context).clear(iv);   // 挡掉复用时仍在排队的旧缩略图回调
                    iv.setImageTintList(null);
                    if (i == 0) {
                        iv.setVisibility(View.VISIBLE);
                        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                        int pad = dp(listMode ? 6 : 4);
                        iv.setPadding(pad, pad, pad, pad);
                        // 彩色 PNG 自带蓝色立体样式，不再套 tint（tint 会把它染成单色灰）。
                        iv.setImageTintList(null);
                        iv.setImageResource(R.drawable.browse_folder_icon);
                    } else {
                        iv.setVisibility(View.GONE);
                    }
                }
            }
        }

        if (count == 0 && coverLoader != null && !ebookMode && !entry.isCoversRequested()) {
            entry.setCoversRequested(true);
            coverLoader.requestFolderCovers(entry, GROUP_COVER_MAX, (e, loaded) -> {
                if (loaded == null || loaded.isEmpty()) return; // 没有封面：保持占位块，不再触发重绑
                e.setCoverPaths(loaded);
                int pos = holder.getBindingAdapterPosition();
                // ★必须判 NO_POSITION 并核对同一条目：条目可能已被复用成别的文件夹
                if (pos != RecyclerView.NO_POSITION && pos < entries.size() && entries.get(pos) == e) {
                    notifyItemChanged(pos);
                }
            });
        }
    }

    // ==================== 小工具 ====================

    /**
     * 电子书浏览模式：TXT 卡封面 = 橙黄色折角文件图形 + 底部 TXT 色带 + 中间书名。
     *
     * <p>用 {@link EbookTxtCoverDrawable} 现画（文件名长度不定，需要按卡片实际尺寸换行），
     * 所以这里把封面 ImageView 设成 {@code FIT_XY}：Drawable 的 bounds 就是封面尺寸。</p>
     */
    private void bindTxtCover(ImageView cover, BrowseEntry entry) {
        if (cover == null) return;
        cover.setScaleType(ImageView.ScaleType.FIT_XY);
        cover.setPadding(0, 0, 0, 0);
        EbookTxtCoverDrawable drawable = new EbookTxtCoverDrawable(
                context.getResources().getDisplayMetrics().density, darkMode);
        drawable.setFileName(coverTextName(entry.getName()));
        cover.setImageDrawable(drawable);
    }

    /** 封面上的书名：去掉 .txt 后缀（书架上显示的书名同样不带扩展名） */
    private static String coverTextName(String fileName) {
        if (fileName == null) return "";
        if (fileName.toLowerCase(Locale.US).endsWith(".txt")) {
            return fileName.substring(0, fileName.length() - 4);
        }
        return fileName;
    }

    /** 宫格里「本目录漫画」把张数写进标题；其它条目就用名字 */
    private String displayTitle(BrowseEntry entry) {
        if (entry.getType() == BrowseEntry.TYPE_CURRENT_DIR_COMIC) {
            return "本目录漫画（" + entry.getItemCount() + " 张）";
        }
        return entry.getName();
    }

    /** 列表模式副标题：「N 张图片」/「PDF · 12.3 MB」/「ZIP · …」/「EPUB · …」/「MOBI · …」 */
    private String buildComicSubtitle(BrowseEntry entry) {
        if (entry.isZip()) {
            String ext = entry.getName().toLowerCase(Locale.US).endsWith(".cbz")
                    ? "CBZ" : "ZIP";
            return ext + " · " + formatSize(entry.getSize());
        }
        if (entry.isPdf()) {
            return "PDF · " + formatSize(entry.getSize());
        }
        if (entry.isEpub()) {
            return "EPUB · " + formatSize(entry.getSize());
        }
        if (entry.isMobi()) {
            return "MOBI · " + formatSize(entry.getSize());
        }
        if (entry.isTxt()) {
            return "TXT · " + formatSize(entry.getSize());
        }
        return entry.getItemCount() + " 张图片";
    }

    private static String formatSize(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    private void setRowWeight(LinearLayout row, float weight) {
        if (row == null) return;
        ViewGroup.LayoutParams lp = row.getLayoutParams();
        if (lp instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams rowLp = (LinearLayout.LayoutParams) lp;
            if (rowLp.weight != weight) {
                rowLp.weight = weight;
                row.setLayoutParams(rowLp);
            }
        }
    }

    private int dp(int value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    // ==================== ViewHolder ====================

    /**
     * 两类布局的共用 ViewHolder：漫画布局里只有 cover / title / subtitle / favorite，
     * 文件夹布局里另有 2×2 拼贴的容器、两行与 4 个槽（漫画布局中这些字段全为 null）。
     */
    static class EntryViewHolder extends RecyclerView.ViewHolder {
        final ImageView cover;
        final TextView title;
        /** 漫画布局 = comic_progress；文件夹布局 = group_count */
        final TextView subtitle;
        final ImageView favorite;
        final View coverGrid;
        final LinearLayout row1;
        final LinearLayout row2;
        final ImageView[] covers;
        /** 电子书浏览模式的「书名书封」文字层（只有漫画布局有；文件夹布局为 null） */
        final TextView coverText;

        EntryViewHolder(@NonNull View itemView, boolean folder, boolean list) {
            super(itemView);
            if (folder) {
                title = itemView.findViewById(R.id.group_label);
                subtitle = itemView.findViewById(R.id.group_count);
                favorite = itemView.findViewById(R.id.favorite_button);
                coverGrid = itemView.findViewById(R.id.group_cover_grid);
                row1 = itemView.findViewById(R.id.group_cover_row1);
                row2 = itemView.findViewById(R.id.group_cover_row2);
                covers = new ImageView[]{
                        itemView.findViewById(R.id.group_cover_1),
                        itemView.findViewById(R.id.group_cover_2),
                        itemView.findViewById(R.id.group_cover_3),
                        itemView.findViewById(R.id.group_cover_4)
                };
                cover = null;
                coverText = null;
            } else {
                title = itemView.findViewById(R.id.comic_title);
                subtitle = itemView.findViewById(R.id.comic_progress);
                favorite = itemView.findViewById(R.id.favorite_button);
                cover = itemView.findViewById(R.id.comic_cover);
                coverText = addCoverText(cover, list);
                coverGrid = null;
                row1 = null;
                row2 = null;
                covers = null;
            }
        }

        /**
         * 在封面位置叠一块用于画书名的 TextView。
         * <ul>
         *   <li>宫格（ConstraintLayout 根）：四边对齐 {@code comic_cover}，浮在封面之上，
         *       不改动卡片结构与高度；</li>
         *   <li>列表（LinearLayout 根）：插在 56dp 小封面的同一格里，显示时把封面让出去。</li>
         * </ul>
         * 只建一次（每个 ViewHolder 一次），绑定阶段只改文字和背景，不产生额外布局开销。
         */
        private static TextView addCoverText(ImageView cover, boolean list) {
            if (cover == null) return null;
            ViewGroup parent = (cover.getParent() instanceof ViewGroup)
                    ? (ViewGroup) cover.getParent() : null;
            if (parent == null) return null;
            float density = cover.getResources().getDisplayMetrics().density;
            TextView tv = new TextView(cover.getContext());
            tv.setTextColor(Color.WHITE);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setMaxLines(list ? 3 : 4);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setIncludeFontPadding(false);
            tv.setLineSpacing(0f, 1.05f);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, list ? 9f : 13f);
            int pad = (int) ((list ? 3 : 6) * density + 0.5f);
            tv.setPadding(pad, pad, pad, pad);
            tv.setClickable(false);
            tv.setFocusable(false);
            tv.setVisibility(View.GONE);

            if (parent instanceof ConstraintLayout) {
                ConstraintLayout.LayoutParams lp = new ConstraintLayout.LayoutParams(0, 0);
                lp.startToStart = R.id.comic_cover;
                lp.endToEnd = R.id.comic_cover;
                lp.topToTop = R.id.comic_cover;
                lp.bottomToBottom = R.id.comic_cover;
                parent.addView(tv, lp);
            } else {
                ViewGroup.LayoutParams src = cover.getLayoutParams();
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        src != null ? src.width : 0, src != null ? src.height : 0);
                parent.addView(tv, parent.indexOfChild(cover), lp);
            }
            return tv;
        }
    }
}
