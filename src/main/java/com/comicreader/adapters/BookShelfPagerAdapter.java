package com.comicreader.adapters;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.SparseArray;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;

import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.comicreader.R;
import com.comicreader.models.BookShelf;
import com.comicreader.models.Comic;
import com.comicreader.models.ComicGroup;
import com.comicreader.utils.GridSpacingItemDecoration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ViewPager2 适配器，每页展示一个书架的漫画列表。
 * 不支持循环翻页（避免虚拟页导致的显示异常）。
 *
 * 页面映射：
 *   position 0       -> 首页（无书架，显示所有漫画）
 *   position 1..N   -> 书架 page 0..N-1
 */
public class BookShelfPagerAdapter extends RecyclerView.Adapter<BookShelfPagerAdapter.PageViewHolder>
        implements ComicAdapter.OnComicClickListener {

    public interface PageCallback {
        int getPageCount();
        BookShelf getBookShelfForPage(int position);
        /** 该页所属归属下的分组列表（与漫画一起按同一规则排序）；无分组返回空列表 */
        List<ComicGroup> getGroupsForPage(int position);
        /** 当前漫画排序方式（取值同 MainActivity.SortType 序号），分组按同一规则参与排序 */
        int getSortType();
        int getColumnCount();
        /** 列间距（相邻两列的左右空隙），px；见 comic_item_spacing */
        int getSpacing();
        /** 行间距（相邻两行的上下空隙），px；见 comic_row_spacing。★与列间距是两个独立值 */
        int getRowSpacing();
        /** 网格外侧边距（首末列左右、首行上方的留白），px；与列间距分开配置（见 comic_grid_edge） */
        int getGridEdge();
        /** 是否处于「列表」视图大小（纵向行式，区别于小/中/大宫格） */
        boolean isListMode();
        boolean isDarkMode();
        int getBlurLevel(); // 缩略图模糊档位：0=关 1=轻度 2=重度
        void onPageSelected(int position);
        void onComicClick(Comic comic);
        void onComicLongClick(Comic comic);
        void onFavoriteClick(Comic comic);
        void onSelectionChanged(int selectedCount);
        void onPageRefresh(int position);
        void onPageScrolled(float scrollRatio);
        void onPageScrollStateChanged(int state);
        // 首页「继续阅读」卡片点击（续读，不传相邻漫画）
        void onContinueReadingClick(Comic comic);

        /** 首页「最近阅读」头部是否处于收起状态（抽拉式；持久化在 ComicStorage） */
        boolean isRecentHeaderCollapsed();

        /** 用户点了「最近阅读」标题行：把新的展开 / 收起状态写回偏好 */
        void onRecentHeaderCollapsedChanged(boolean collapsed);
        // 分组卡片点击 / 长按 / 收藏
        void onGroupClick(ComicGroup group);
        /**
         * 普通态长按分组：只进入多选并选中它，不弹菜单（与长按单本漫画同一条规则）。
         * 进入多选后再长按一次即升级为拖动（见 DragPressHandler）。
         */
        void onGroupLongClickEnterSelection(ComicGroup group);
        void onGroupFavoriteClick(ComicGroup group);

        // ===== 长按拖动（书架内排序 / 拖到分组或漫画上组合）=====
        /** 当前页面是否受理长按拖动（**任何排序方式都受理**；分组弹窗页 / 搜索视图不受理） */
        boolean isDragSortEnabled();
        /**
         * 拖动能否<b>换位改序</b>。只有按「阅读时间」排序时为 true —— 换位靠改写排序时间落地，
         * 名称 / 页数是固定规则、没有可写的顺序键。
         * <p>为 false 时拖动仍然受理，但<b>只</b>能新建分组 / 移入分组 / 合并分组，
         * 松手落在空白处不改动任何顺序。</p>
         */
        boolean isDragReorderEnabled();
        /**
         * 长按模式里「继续按住」的这一刻：即将开始拖动。
         * 此时长按态已经建立（条目已在多选模式、是绿色选中底），宿主在这里
         * 决定要不要把它收回去。多选绿色选中样式正是拖动要沿用的外观，**不要**退掉它。
         * <p>（早先还要在这里收掉「分组长按弹出的浮层菜单」，现已改为多选态长按分组
         * 只升级为拖动、不弹菜单，故无需任何收尾。）</p>
         */
        void onDragArm(int pagePosition);
        /** 拖动开始（宿主用它暂停左右翻页 / 下拉刷新） */
        void onDragBegin(int pagePosition);
        /** 手指抬起（无论有没有移动过），宿主恢复翻页 / 刷新 */
        void onDragEnd(int pagePosition);
        /** 悬停判定：被拖项与落点目标能否组合（true 才会高亮提示，松手才会执行分组 / 移入 / 合并） */
        boolean canCombineOn(int pagePosition, String draggedKey, String targetKey);
        /**
         * 松手落地。draggedKey / targetKey 均为 "c:&lt;id&gt;" / "g:&lt;id&gt;" 形式的拖动键；
         * targetKey 非 null 表示落在它上面（新建分组 / 移入分组 / 合并分组），
         * 为 null 表示只是换位置 —— 但仅当 {@link #isDragReorderEnabled()} 为 true 时才真的重排。
         */
        void onDragDrop(int pagePosition, int finalPosition, String draggedKey, String targetKey);
        /** 长按之后一次都没移动就松手 → 保持长按模式不变（不退出多选，宿主不做任何收尾） */
        void onDragLongPressNoMove(int pagePosition, String itemKey);

        /**
         * 整批（多选）拖动松手落地：这一批要<b>连续</b>排在一起。
         * <p>与 {@link #onDragDrop} 的分工：那个说「一条挪到某个位置」，这个说「这一批合成一段插到
         * 落点」（成员彼此的先后沿用拖动前的显示顺序）。落点两侧的邻居已经按「其余选中项还处于
         * 剔除状态」的列表算好（见 {@link BatchDrop}），宿主据此给整批算一串连续的排序键即可。</p>
         * <p>默认实现退化成一个单条落位（只摆被拖的那一本），只在宿主明确支持整批时覆盖。</p>
         */
        default void onDragBatchDrop(BatchDrop drop) {
            if (drop == null || drop.keys.isEmpty()) return;
            onDragDrop(drop.pagePosition, drop.dropSlot, drop.draggedKey, null);
        }
    }

    /**
     * 「多选整批拖动」的落点上下文（见 {@link PageCallback#onDragBatchDrop}）。
     * <p>所有字段都是落点那一刻的定值：{@link #keys} 按拖动前的显示先后排列，
     * {@link #prevTime} / {@link #nextTime} 是落点两侧邻居的排序键（已按同收藏状态过滤）。</p>
     */
    public static final class BatchDrop {
        public int pagePosition;
        /** 落点在「其余选中项已剔除」的列表里的适配器下标 */
        public int dropSlot;
        /** 被手指按住的那一条（整批里它是拖动的载体，不一定排在整批最前） */
        public String draggedKey;
        /** 整批的拖动键，按拖动前的显示先后排列（含被拖的那一条） */
        public final List<String> keys = new ArrayList<>();
        /** 落点所在的收藏分段（收藏项恒排在未收藏项之前，整批只能落在同一段里） */
        public boolean favorite;
        public boolean hasPrev;
        public long prevTime;
        public String prevKey;
        public boolean hasNext;
        public long nextTime;
        public String nextKey;
    }

    private final Context context;
    private final PageCallback callback;
    private final SparseArray<PageData> pageDataMap = new SparseArray<>();
    // 漫画区自定义背景色：-1 表示跟随昼夜默认（黑/白）
    private int customComicBg = -1;
    // 漫画区自定义文字色：-1 表示跟随昼夜默认
    private int customComicText = -1;
    // 多选模式下给漫画列表底部额外留白（px），避免最后一行被底部批量按钮栏遮挡；不改变漫画区整体高度
    private int batchBottomInset = 0;
    // 是否显示缩略图阅读进度（左上角进度总页数 + 右下角收藏），默认开启
    private boolean showReadProgress = true;

    // 首页「继续阅读」头部数据（仅 position 0 显示，跟随首页一起滚动/消失）
    private List<Comic> continueReadingList = new ArrayList<>();
    // 首页头部的横向续读适配器（null 表示尚未装配）
    private ComicAdapter continueReadingAdapter;
    // 首页头部根视图（position 0 绑定时记录，便于数据变化时即时切换显隐）
    private View continueReadingHeaderView;
    // 续读卡片点击监听：转发给回调的 onContinueReadingClick（续读、不传相邻漫画）
    private final ComicAdapter.OnComicClickListener continueReadingListener =
            new ComicAdapter.OnComicClickListener() {
                @Override
                public void onComicClick(Comic comic) {
                    if (callback != null) callback.onContinueReadingClick(comic);
                }
                @Override
                public void onComicLongClick(Comic comic) { /* 续读卡片不进入多选 */ }
                @Override
                public void onFavoriteClick(Comic comic) { /* 续读卡片不处理收藏 */ }
                @Override
                public void onSelectionChanged(int selectedCount) { }
                @Override
                public void onGroupClick(ComicGroup group) { /* 续读头部不显示分组 */ }
                @Override
                public void onGroupLongClickEnterSelection(ComicGroup group) { /* 续读头部不显示分组 */ }
                @Override
                public void onGroupFavoriteClick(ComicGroup group) { /* 续读头部不显示分组 */ }
            };

    // ==================== PageData ====================

    public static class PageData {
        public List<Comic> comicList = new ArrayList<>();
        public List<ComicGroup> groupList = new ArrayList<>();
        public ComicAdapter adapter;
        public RecyclerView recyclerView;
        public SwipeRefreshLayout swipeRefreshLayout;
        public TextView emptyStateText;
        /**
         * 本页内容是否已按「当前数据版本」装载完成（版本号见 MainActivity.comicDataRev）。
         * <p>★有了它，切页才能分辨「这一页已经是最新内容」和「这一页还空着只是分组先到了」：
         * 后者原本会先把分组卡画出来、等几百本漫画解析完再补上来（用户看到的
         * 「先显示分组的，然后才显示全」）。{@code contentReady == false} 时页面显示
         * 「正在加载…」，等内容一次到位再整页显示。</p>
         */
        public boolean contentReady = false;
        /** 装载时对应的数据版本；与 MainActivity.comicDataRev 不等就说明内容已过期 */
        public int contentRev = -1;
        /** 装载时是否处于「搜索所有书架」模式（两种模式的内容集合不同，不能互相复用） */
        public boolean contentAllShelves = false;
        /** 正在后台装载（加载 / 预取），避免同一页被重复发起 */
        public boolean loading = false;
        // 本页的长按拖动（每页一个，只作用于本页 RecyclerView —— 天然满足「拖动区域只能在当前书架内」）
        ItemTouchHelper dragHelper;
        PageDragCallback dragCallback;
        RecyclerView dragAttachedRecyclerView;
    }

    static class PageViewHolder extends RecyclerView.ViewHolder {
        final SwipeRefreshLayout swipeRefreshLayout;
        final RecyclerView recyclerView;
        final View pageHeader;
        /** 「最近阅读」标题行（整行可点：展开 / 收起） */
        final View pageHeaderBar;
        /** 可抽拉的正文（续读横向列表 + 分割线） */
        final View pageHeaderBody;
        /** 展开 / 收起三角箭头 */
        final ImageView pageHeaderArrow;
        /** 最近阅读横向列表的左右箭头（与书架条同款：可点击、点击滚动约一屏） */
        final ImageButton pageHeaderScrollLeft;
        final ImageButton pageHeaderScrollRight;
        final RecyclerView pageHeaderRecycler;
        RecyclerView.OnScrollListener headerScrollListener;
        RecyclerView.OnItemTouchListener headerTouchGuard;
        final TextView emptyStateText;
        RecyclerView.OnScrollListener scrollListener;

        PageViewHolder(@NonNull View itemView) {
            super(itemView);
            swipeRefreshLayout = itemView.findViewById(R.id.page_swipe_refresh);
            recyclerView = itemView.findViewById(R.id.page_recycler_view);
            pageHeader = itemView.findViewById(R.id.page_header);
            pageHeaderBar = itemView.findViewById(R.id.page_header_bar);
            pageHeaderBody = itemView.findViewById(R.id.page_header_body);
            pageHeaderArrow = itemView.findViewById(R.id.page_header_arrow);
            pageHeaderScrollLeft = itemView.findViewById(R.id.page_header_scroll_hint_left);
            pageHeaderScrollRight = itemView.findViewById(R.id.page_header_scroll_hint_right);
            pageHeaderRecycler = itemView.findViewById(R.id.page_header_recycler);
            emptyStateText = itemView.findViewById(R.id.empty_state_text);
        }
    }

    // ==================== Constructor ====================

    public BookShelfPagerAdapter(Context context, PageCallback callback) {
        this.context = context;
        this.callback = callback;
    }

    // ==================== Adapter overrides ====================

    @NonNull
    @Override
    public PageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.fragment_comic_list, parent, false);
        PageViewHolder holder = new PageViewHolder(view);
        // 「最近阅读」标题行：整行点击即展开 / 收起（非首页时整块 header 是 GONE，点不到，无需额外判断）
        if (holder.pageHeaderBar != null) {
            holder.pageHeaderBar.setOnClickListener(v -> toggleRecentHeader(holder));
        }
        return holder;
    }

    /**
     * 列表模式的行间距装饰（上下各 spacing/2）。
     * <p>★必须是有名字的类：{@link #removePageSpacingDecorations} 靠 {@code instanceof} 判断
     * 「哪些装饰是本适配器加的」，匿名内部类判不出来。</p>
     */
    static class PageVerticalSpacingDecoration extends RecyclerView.ItemDecoration {
        private final int spacing;

        PageVerticalSpacingDecoration(int spacing) {
            this.spacing = spacing;
        }

        @Override
        public void getItemOffsets(Rect outRect, View view, RecyclerView parent, RecyclerView.State state) {
            outRect.top = spacing / 2;
            outRect.bottom = spacing / 2;
        }
    }

    /**
     * 清掉某个页面 RecyclerView 上**本适配器加过的全部间距装饰**（宫格 / 列表两种都算）。
     *
     * <p>★★为什么不能「记住本页那个装饰实例、重绑时按实例移除」（这正是「切换书架后
     * 缩略图位置与边距发生变化」的根因）：{@link PageData} 是**按 position** 缓存的
     * （见 {@code getOrCreatePageData(position)} 里的 {@code pageDataMap}），
     * 而 {@code holder.recyclerView} 是**按 ViewHolder** 的 —— ViewPager2 会把同一个页面
     * ViewHolder 复用给另一个 position。换绑时手里的 {@code data} 已经是新 position 的，
     * 其中「本页装饰实例」字段还是 null，按实例移除那一步直接 return，
     * <b>旧 position 的装饰就留在了同一个 RV 上</b>，紧接着又 add 一个新的。
     * 于是装饰个数随「这个 RV 被换绑过几次」线性增长，每多一个就多一份偏移：
     * 左边距 +spacing/2、右边距 +spacing/2、首行顶部 +spacing、每行底部 +spacing。
     * 症状：每切一次书架，网格就整体向内缩一圈 —— 左边距变大、右边距变小、行距变大，
     * 且不同书架缩进的圈数不同（取决于它被换绑过几次）。</p>
     *
     * <p>★绝不能写成 {@code while (rv.getItemDecorationCount() > 0) rv.removeItemDecorationAt(0);}
     * —— 那会把 {@link ItemTouchHelper} 一起摘掉。它本身就是一个 ItemDecoration，
     * 靠 {@code attachToRecyclerView} 里的 {@code addItemDecoration(this)} 挂上去，
     * 一旦被移除，{@code onDraw → onChildDraw} 整条链就断了（拖动时没有绿底、没有 80% 缩小、
     * 没有合并高亮），而 {@code onMove} 走的是 {@code onTouchEvent → moveIfNecessary} 另一条链，
     * 排序仍然正常 —— 症状极隐蔽。所以这里**按类型精确匹配**，只摘本适配器加的这两种装饰。</p>
     */
    private static void removePageSpacingDecorations(RecyclerView rv) {
        if (rv == null) return;
        for (int i = rv.getItemDecorationCount() - 1; i >= 0; i--) {
            RecyclerView.ItemDecoration d = rv.getItemDecorationAt(i);
            if (d instanceof GridSpacingItemDecoration || d instanceof PageVerticalSpacingDecoration) {
                rv.removeItemDecorationAt(i);
            }
        }
    }

    /**
     * 自愈：确认 {@link ItemTouchHelper} 仍在该 RecyclerView 的装饰列表里，不在就补挂一次。
     * <p><b>必须有这道兜底</b>：ItemTouchHelper 是靠 {@code addItemDecoration(this)} 参与
     * {@code onDraw}（进而 {@code onChildDraw}）的，一旦被外部移除，拖动的跟手位移、绿底、
     * 缩小与合并高亮会全部失效，但排序仍然正常（{@code onMove} 走另一条事件链），
     * 症状极隐蔽。这里每次重绑都核对一次，代价只是几次 equals 级别的比较。</p>
     * <p>注意不能直接调 {@code attachToRecyclerView}：它开头有
     * {@code if (mRecyclerView == recyclerView) return;} 的短路，RV 没换时会被直接跳过。
     * 所以这里显式 {@code addItemDecoration} 补回装饰身份（其余 touch 监听仍在，不必重挂）。</p>
     */
    private static void ensureDragHelperDecoration(RecyclerView rv, ItemTouchHelper helper) {
        if (rv == null || helper == null) return;
        for (int i = 0, n = rv.getItemDecorationCount(); i < n; i++) {
            if (rv.getItemDecorationAt(i) == helper) return; // 还在，别重复 add
        }
        rv.addItemDecoration(helper);
    }

    @Override
    public void onBindViewHolder(@NonNull PageViewHolder holder, int position) {
        PageData data = getOrCreatePageData(position);
        data.recyclerView = holder.recyclerView;
        data.swipeRefreshLayout = holder.swipeRefreshLayout;
        data.emptyStateText = holder.emptyStateText;

        int columnCount = callback.getColumnCount();
        int spacing = callback.getSpacing();
        int rowSpacing = callback.getRowSpacing();
        // 外侧边距 edge 与列间距 spacing 分开：ItemDecoration 只给列间的 spacing（左右各 spacing/2），
        // RecyclerView 的左右 padding 补「edge - spacing/2」，于是首末列的左/右缘正好落在 edge 上。
        // 这样所有列等宽：列宽 = (屏宽 - 2*edge) / 列数，卡片宽 = 列宽 - spacing（与 gridColumnWidthPx 一致）。
        int edge = callback.getGridEdge();
        int edgePad = Math.max(0, edge - spacing / 2);
        boolean listMode = callback.isListMode();

        // --- RecyclerView setup ---
        if (listMode) {
            // 列表模式：纵向行式（文件预览样式），不再使用宫格
            if (!(holder.recyclerView.getLayoutManager() instanceof LinearLayoutManager)
                    || holder.recyclerView.getLayoutManager() instanceof GridLayoutManager) {
                holder.recyclerView.setLayoutManager(new LinearLayoutManager(context));
            }
            // ★先清掉本 RV 上**所有**属于本适配器的间距装饰（可能是别的 position 的 PageData 留下的，
            // 见 removePageSpacingDecorations 的说明），再挂当前这一个 —— 绝不「清空所有装饰」，
            // 那会把 ItemTouchHelper 一起摘掉且再也挂不回来。
            removePageSpacingDecorations(holder.recyclerView);
            // 纵向间距：装饰上下各 rowSpacing/4 → 行间距 = rowSpacing/2
            // （列表行本身较高，直接套宫格的行间距会过于稀疏）
            holder.recyclerView.addItemDecoration(new PageVerticalSpacingDecoration(rowSpacing / 2));
            // 整行左右留白 edge，底部额外叠加批量按钮栏让位
            holder.recyclerView.setPadding(edge, rowSpacing / 2, edge, rowSpacing / 2 + batchBottomInset);
            holder.recyclerView.setClipToPadding(false);
        } else {
            if (!(holder.recyclerView.getLayoutManager() instanceof GridLayoutManager)
                    || ((GridLayoutManager) holder.recyclerView.getLayoutManager()).getSpanCount() != columnCount) {
                holder.recyclerView.setLayoutManager(new GridLayoutManager(context, columnCount));
            }
            // ★先清掉本 RV 上所有属于本适配器的间距装饰，再挂当前这一个
            // —— 同一个 RV 会被换绑到别的 position，按实例移除会漏掉旧 position 留下的装饰（见下方说明）。
            removePageSpacingDecorations(holder.recyclerView);
            holder.recyclerView.addItemDecoration(
                    new GridSpacingItemDecoration(columnCount, spacing, rowSpacing, true));
            // 左右 = edgePad（= edge - spacing/2）：与 ItemDecoration 的 spacing/2 合起来正好等于外侧边距 edge；
            // 上下不设 padding —— 首行上方 / 末行下方的留白由 ItemDecoration 的 rowSpacing 提供。
            // 底部额外叠加 batchBottomInset（多选模式给底部按钮栏让位，不改漫画区高度、无黑边）
            holder.recyclerView.setPadding(edgePad, 0, edgePad, batchBottomInset);
            holder.recyclerView.setClipToPadding(false);
        }

        if (data.adapter == null) {
            data.adapter = new ComicAdapter(context, data.comicList, this);
        }
        data.adapter.setDarkMode(callback.isDarkMode());
        data.adapter.setBlurLevel(callback.getBlurLevel());
        data.adapter.setShowReadProgress(showReadProgress);
        data.adapter.setCustomTextColor(customComicText);
        data.adapter.setListMode(listMode);
        // ★网格条目的宽高固定成「由视图大小算出的列宽」——不随 RecyclerView 的实测宽度/高度漂移，
        // 于是切书架、切视图大小、ViewHolder 复用都不会让缩略图变大变小
        // （判据与实现见 ComicAdapter.applyFixedGridSize）。
        // 列表模式不需要（行式撑满宽度、高度按内容自适应），传 0 表示「不固定」。
        data.adapter.setFixedItemWidth(listMode ? 0 : gridColumnWidthPx());
        // 排序方式：分组与漫画按同一规则混排（收藏优先 + 名称/时间/页数）
        data.adapter.setSortType(callback.getSortType());
        // 分组卡片（与漫画混排）：页归属下的分组。data.groupList 与页数据同生命周期，
        // 这样 MainActivity 通过 PageData 也能拿到本页分组（与 comicList 一致）。
        List<ComicGroup> pageGroups = callback.getGroupsForPage(position);
        data.groupList.clear();
        if (pageGroups != null) data.groupList.addAll(pageGroups);
        data.adapter.setGroups(data.groupList);
        // 列表/宫格切换必须通知内层适配器重绑：getItemViewType 据此切换布局，否则视图不重绘
        data.adapter.notifyDataSetChanged();
        holder.recyclerView.setAdapter(data.adapter);

        // 长按拖动：本页一个 ItemTouchHelper（长按由条目的长按监听手动 startDrag，见下面的 DragPressHandler）。
        // 拖动只在本页 RecyclerView 内进行，因此「拖动区域只能在当前书架内」是天然成立的。
        setupItemDrag(data, holder, position);

        // 首页（position 0）拼接「继续阅读」头部；其余页隐藏
        setupContinueReadingHeader(holder, position);

        // Scroll listener
        if (holder.scrollListener != null) {
            holder.recyclerView.removeOnScrollListener(holder.scrollListener);
        }
        holder.scrollListener = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                super.onScrolled(rv, dx, dy);
                LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
                if (lm != null) {
                    int firstVisible = lm.findFirstVisibleItemPosition();
                    int lastVisible = lm.findLastVisibleItemPosition();
                    int total = lm.getItemCount();
                    if (total > 0 && firstVisible != RecyclerView.NO_POSITION) {
                        float visibleRange = lastVisible - firstVisible + 1;
                        float scrollPosition = firstVisible + (visibleRange / 2f);
                        float scrollRatio = scrollPosition / total;
                        callback.onPageScrolled(scrollRatio);
                    }
                }
            }

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                super.onScrollStateChanged(rv, newState);
                callback.onPageScrollStateChanged(newState);
            }
        };
        holder.recyclerView.addOnScrollListener(holder.scrollListener);

        // --- SwipeRefreshLayout setup ---
        holder.swipeRefreshLayout.setOnRefreshListener(() -> callback.onPageRefresh(position));
        holder.swipeRefreshLayout.setColorSchemeResources(
                android.R.color.holo_blue_light,
                android.R.color.holo_green_light,
                android.R.color.holo_orange_light,
                android.R.color.holo_red_light
        );
        // 背景：优先用漫画区自定义色，否则跟随昼夜默认
        applyPageBackground(data);
    }

    // 应用单页背景：自定义色优先，未设置时跟随昼夜（黑/白）
    private void applyPageBackground(PageData data) {
        if (data == null || data.swipeRefreshLayout == null) return;
        int bg = customComicBg != -1 ? customComicBg : ContextCompat.getColor(context,
                callback.isDarkMode() ? android.R.color.black : android.R.color.white);
        data.swipeRefreshLayout.setBackgroundColor(bg);
        // ★首页上方「最近阅读」标题区在 SwipeRefreshLayout 之外（根 ConstraintLayout），
        //   只刷 SwipeRefreshLayout 会留下一条白底 ⇒ 根布局同步刷同色。
        //   其余书架页 header GONE、列表铺满，根色被 SwipeRefreshLayout 盖住，不受影响。
        if (data.swipeRefreshLayout.getParent() instanceof View) {
            ((View) data.swipeRefreshLayout.getParent()).setBackgroundColor(bg);
        }
    }

    // 设置首页「继续阅读」数据，供头部展示（数量由调用方决定）
    // 返回 true 表示头部视图引用失效（holder 被回收），调用方需 notifyItemChanged(0) 重绑恢复
    public boolean setContinueReadingList(List<Comic> list) {
        this.continueReadingList = new ArrayList<>(list);
        if (continueReadingAdapter != null) {
            continueReadingAdapter.setComicList(this.continueReadingList);
        }
        if (continueReadingHeaderView != null) {
            boolean empty = this.continueReadingList.isEmpty();
            continueReadingHeaderView.setVisibility(empty ? View.GONE : View.VISIBLE);
            // 从「空」变「有数据」时 header 才第一次真正露出来：这里按偏好补一次展开 / 收起落位，
            // 否则箭头会停在默认朝下（与实际的展开状态不符）。
            if (!empty && recentHeaderHolder != null
                    && recentHeaderHolder.pageHeader == continueReadingHeaderView) {
                applyRecentHeaderState(recentHeaderHolder, false);
                // 条数变了 ⇒ 可滑动范围也变了，下一帧重算两端箭头
                recentHeaderHolder.pageHeaderRecycler.post(() -> updateRecentScrollHints(recentHeaderHolder));
            }
            return false; // 头部引用有效，已直接生效
        }
        // 头部引用失效（holder 被回收/尚未绑定），且数据非空 → 需要外部触发 rebind
        return !this.continueReadingList.isEmpty();
    }

    // 供外部（如日志）读取当前「最近阅读」列表
    public List<Comic> getContinueReadingList() {
        return new ArrayList<>(continueReadingList);
    }

    // 装配/隐藏首页「继续阅读」头部（仅 position 0）
    private void setupContinueReadingHeader(PageViewHolder holder, int position) {
        if (position != 0) {
            // 非首页：确保头部隐藏并清空，避免复用时残留
            if (holder.pageHeader != null) holder.pageHeader.setVisibility(View.GONE);
            continueReadingHeaderView = null;
            return;
        }
        if (holder.pageHeader == null || holder.pageHeaderRecycler == null) return;

        if (continueReadingList.isEmpty()) {
            holder.pageHeader.setVisibility(View.GONE);
            continueReadingHeaderView = null;
            return;
        }
        holder.pageHeader.setVisibility(View.VISIBLE);
        continueReadingHeaderView = holder.pageHeader;
        // 按偏好落位（收起状态跨重启保留）；首次绑定不播动画，避免进首页时自己「抽」一下
        applyRecentHeaderState(holder, false);

        // 续读 adapter 首次创建时构造一次（跨 holder 复用），之后只更新数据；
        // 但每次装配（含 ViewPager2 回收首页 holder 后重建）都必须把 adapter 重新
        // setAdapter 到【当前】holder 的横向 RecyclerView，否则重建后的新 RecyclerView
        // 实例无 adapter，续读横向列表空白/「最近阅读」整块消失。
        if (continueReadingAdapter == null) {
            continueReadingAdapter = new ComicAdapter(context, continueReadingList, continueReadingListener);
            // 「最近阅读」头部跟随网格视图大小：使用网格模式（高度按 3:4 比例），并通过固定列宽与网格列宽对齐
            continueReadingAdapter.setGridMode(true);
            continueReadingAdapter.setDarkMode(callback.isDarkMode());
            continueReadingAdapter.setBlurLevel(callback.getBlurLevel());
            continueReadingAdapter.setCustomTextColor(customComicText);
        }
        continueReadingAdapter.setComicList(continueReadingList);
        continueReadingAdapter.setShowReadProgress(showReadProgress);

        // 「最近阅读」头部与下方网格同宽（列宽统一由 gridColumnWidthPx() 按视图大小算出）
        int spacing = callback.getSpacing();
        continueReadingAdapter.setFixedItemWidth(gridColumnWidthPx());

        holder.pageHeaderRecycler.setLayoutManager(
                new LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false));
        holder.pageHeaderRecycler.setNestedScrollingEnabled(false);
        holder.pageHeaderRecycler.setAdapter(continueReadingAdapter);

        // 头部首张卡片左边缘与网格首列对齐：
        // 网格首列左边缘 = paddingLeft(edgePad = edge - spacing/2) + ItemDecoration.left(spacing/2) = edge
        // 头部 RecyclerView 左侧同样留 edgePad，加上下方横向间距装饰的 spacing/2，合计 edge，与网格一致
        int headEdgePad = Math.max(0, callback.getGridEdge() - spacing / 2);
        holder.pageHeaderRecycler.setPadding(headEdgePad, 0, headEdgePad, 0);
        while (holder.pageHeaderRecycler.getItemDecorationCount() > 0) {
            holder.pageHeaderRecycler.removeItemDecorationAt(0);
        }
        // 卡片间横向间距 = spacing（与网格列间距一致）；仅加横向偏移，避免纵向撑高头部
        holder.pageHeaderRecycler.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(Rect outRect, View view, RecyclerView parent, RecyclerView.State state) {
                outRect.left = spacing / 2;
                outRect.right = spacing / 2;
            }
        });

        // ★横向手势归属：最近阅读卡片区（含左右箭头）的横滑必须留给这段横向列表，
        //   不能让外层 ViewPager2 的 onInterceptTouchEvent 抢走 —— 否则在这块左右滑会变成切书架。
        //   ★ViewGroup 自己设的 OnTouchListener 不会被 dispatchTouchEvent 调用，所以列表用
        //   RecyclerView.OnItemTouchListener（分发前钩子），两个箭头是叶子 View 用 OnTouchListener。
        //   都在 DOWN 时向父链声明「不要拦截」，返回 false 不影响列表滚动与箭头点击。
        if (holder.headerTouchGuard != null) {
            holder.pageHeaderRecycler.removeOnItemTouchListener(holder.headerTouchGuard);
        }
        holder.headerTouchGuard = new RecyclerView.SimpleOnItemTouchListener() {
            @Override
            public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && rv.getParent() instanceof ViewGroup) {
                    ((ViewGroup) rv.getParent()).requestDisallowInterceptTouchEvent(true);
                }
                return false;
            }
        };
        holder.pageHeaderRecycler.addOnItemTouchListener(holder.headerTouchGuard);
        View.OnTouchListener arrowTouchGuard = (v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && v.getParent() instanceof ViewGroup) {
                ((ViewGroup) v.getParent()).requestDisallowInterceptTouchEvent(true);
            }
            return false;
        };
        if (holder.pageHeaderScrollLeft != null) holder.pageHeaderScrollLeft.setOnTouchListener(arrowTouchGuard);
        if (holder.pageHeaderScrollRight != null) holder.pageHeaderScrollRight.setOnTouchListener(arrowTouchGuard);

        // 左右滑动提示：复用时先摘掉旧监听，避免同一 RecyclerView 上叠加多个（holder 会被复用）
        if (holder.headerScrollListener != null) {
            holder.pageHeaderRecycler.removeOnScrollListener(holder.headerScrollListener);
        }
        holder.headerScrollListener = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                updateRecentScrollHints(holder);
            }
        };
        holder.pageHeaderRecycler.addOnScrollListener(holder.headerScrollListener);
        // 与书架条同款：点箭头滚动约一屏（85%），连点可继续翻
        if (holder.pageHeaderScrollLeft != null) {
            holder.pageHeaderScrollLeft.setOnClickListener(v -> {
                int step = recentHeaderArrowStep(holder.pageHeaderRecycler);
                if (step > 0) holder.pageHeaderRecycler.smoothScrollBy(-step, 0);
            });
        }
        if (holder.pageHeaderScrollRight != null) {
            holder.pageHeaderScrollRight.setOnClickListener(v -> {
                int step = recentHeaderArrowStep(holder.pageHeaderRecycler);
                if (step > 0) holder.pageHeaderRecycler.smoothScrollBy(step, 0);
            });
        }
        // 此时列表刚装配完还没布局，post 到下一帧才能拿到正确的可滑动范围
        holder.pageHeaderRecycler.post(() -> updateRecentScrollHints(holder));
    }

    /** 最近阅读箭头一次滚动的距离：约一屏（与 MainActivity.shelfArrowStep 同口径） */
    private int recentHeaderArrowStep(RecyclerView rv) {
        if (rv == null || rv.getWidth() <= 0) return 0;
        return Math.max(1, (int) (rv.getWidth() * 0.85f));
    }

    /** 最近阅读横滑箭头：能往左滑显示左箭头，还能往右滑显示右箭头（与书架条 updateShelfArrows 同口径）。 */
    private void updateRecentScrollHints(PageViewHolder holder) {
        if (holder == null || holder.pageHeaderRecycler == null) return;
        RecyclerView rv = holder.pageHeaderRecycler;
        if (holder.pageHeaderScrollLeft != null) {
            holder.pageHeaderScrollLeft.setVisibility(
                    rv.canScrollHorizontally(-1) ? View.VISIBLE : View.GONE);
        }
        if (holder.pageHeaderScrollRight != null) {
            holder.pageHeaderScrollRight.setVisibility(
                    rv.canScrollHorizontally(1) ? View.VISIBLE : View.GONE);
        }
    }

    // ==================== 首页「最近阅读」抽拉（展开 / 收起） ====================

    /** 最近一次装配的首页 holder：昼夜切换时就地刷新标题 / 箭头颜色（header 只有首页一份）。 */
    private PageViewHolder recentHeaderHolder;
    /** 高度动画进行中：期间忽略重复点击，避免 status 与视图互相打架。 */
    private boolean recentHeaderAnimating;

    private boolean isRecentHeaderCollapsed() {
        return callback != null && callback.isRecentHeaderCollapsed();
    }

    /** 点标题行：状态取反 → 写回偏好 → 就地播放展开 / 收起动画 */
    private void toggleRecentHeader(PageViewHolder holder) {
        if (recentHeaderAnimating) return;
        boolean collapsed = !isRecentHeaderCollapsed();
        if (callback != null) callback.onRecentHeaderCollapsedChanged(collapsed);
        applyRecentHeaderState(holder, true);
    }

    /**
     * 把「偏好里的收起状态」应用到这一页的 header。
     *
     * @param animate true=播放高度动画（抽拉）；false=直接落位（首次绑定 / 页面复用重建）
     */
    private void applyRecentHeaderState(PageViewHolder holder, boolean animate) {
        if (holder == null || holder.pageHeader == null || holder.pageHeaderBody == null) return;
        recentHeaderHolder = holder;
        final boolean collapsed = isRecentHeaderCollapsed();
        applyRecentHeaderColors(holder.pageHeader);

        final View body = holder.pageHeaderBody;
        final ImageView arrow = holder.pageHeaderArrow;
        // 展开时箭头朝上（提示「点一下收起」），收起时朝下（提示「点一下展开」）
        final float arrowTarget = collapsed ? 0f : 180f;

        if (!animate) {
            body.clearAnimation();
            arrowDismissAnim(arrow);
            ViewGroup.LayoutParams lp = body.getLayoutParams();
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            body.setVisibility(collapsed ? View.GONE : View.VISIBLE);
            body.requestLayout();
            if (arrow != null) arrow.setRotation(arrowTarget);
            return;
        }

        // 展开：先量出内容高度作为动画终点（横向 RecyclerView 在 UNSPECIFIED 下会自己量出内容高度）
        int targetHeight;
        if (collapsed) {
            if (body.getVisibility() != View.VISIBLE) { // 已经是收起态，nothing to do
                if (arrow != null) arrow.setRotation(arrowTarget);
                return;
            }
            targetHeight = 0;
        } else {
            body.setVisibility(View.VISIBLE);
            int width = body.getWidth() > 0 ? body.getWidth() : holder.pageHeader.getWidth();
            body.measure(View.MeasureSpec.makeMeasureSpec(Math.max(0, width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            targetHeight = body.getMeasuredHeight();
            if (targetHeight <= 0) {
                // 量不到高度（尚未布局 / 列表为空）：直接落位，别让内容被动画「抹掉」
                ViewGroup.LayoutParams lp = body.getLayoutParams();
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                body.requestLayout();
                if (arrow != null) arrow.setRotation(arrowTarget);
                return;
            }
        }

        final int startHeight = collapsed ? body.getHeight() : 0;
        final ViewGroup.LayoutParams lp = body.getLayoutParams();
        lp.height = startHeight;
        body.requestLayout();
        recentHeaderAnimating = true;

        ValueAnimator anim = ValueAnimator.ofInt(startHeight, targetHeight);
        anim.setDuration(180L);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            ViewGroup.LayoutParams p = body.getLayoutParams();
            p.height = (int) a.getAnimatedValue();
            body.requestLayout();
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                recentHeaderAnimating = false;
                ViewGroup.LayoutParams p = body.getLayoutParams();
                p.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                body.setVisibility(collapsed ? View.GONE : View.VISIBLE);
                body.requestLayout();
                if (!collapsed) updateRecentScrollHints(holder);
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                recentHeaderAnimating = false;
            }
        });
        anim.start();

        if (arrow != null) {
            arrow.animate().rotation(arrowTarget).setDuration(180L).start();
        }
    }

    /** 首帧落位时把箭头身上可能残留的旋转动画停掉（holder 复用场景），角度由调用方设定 */
    private void arrowDismissAnim(ImageView arrow) {
        if (arrow == null) return;
        arrow.animate().cancel();
    }

    /**
     * 标题 / 箭头颜色：夜间浅灰、日间深灰。
     * <p>原布局把标题写死 {@code #E0E0E0}、箭头图标自带白色 tint —— 日间是白底，
     * 两者都几乎看不见。加箭头后必须让这行「可见」，所以按昼夜一起调。</p>
     */
    private void applyRecentHeaderColors(View pageHeader) {
        if (pageHeader == null) return;
        boolean dark = callback != null && callback.isDarkMode();
        int color = dark ? 0xFFE0E0E0 : 0xFF333333;
        TextView title = pageHeader.findViewById(R.id.page_header_title);
        if (title != null) title.setTextColor(color);
        ImageView arrow = pageHeader.findViewById(R.id.page_header_arrow);
        if (arrow != null) arrow.setImageTintList(ColorStateList.valueOf(color));
    }

    /**
     * 当前「视图大小」下的网格列宽（px）。
     * <p>只由 <b>屏幕宽 / 列数 / 间距</b> 决定，<b>与 RecyclerView 的实测宽度无关</b> ——
     * 这正是「缩略图大小固定」的依据：网格条目与「最近阅读」头部都用它，
     * 所以两处卡片永远同宽，且切书架 / 重绑 / ViewHolder 复用都不会让尺寸变。</p>
     * <p>推导：网格 RecyclerView 左右 padding 各 spacing/2，每个条目的 ItemDecoration 左右各
     * spacing/2 → 内容宽 = 屏宽 - spacing，每列再扣掉自己的左右间距（合计 spacing），
     * 于是列宽 = (屏宽 - spacing - 列数×spacing) / 列数。</p>
     */
    private int gridColumnWidthPx() {
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int colCount = Math.max(1, callback.getColumnCount());
        int spacing = callback.getSpacing();
        int edge = callback.getGridEdge();
        // 左右各留 edge，列间 spacing → 列宽 = (屏宽 - 2*edge - (列数-1)*spacing) / 列数
        return Math.max(1, (screenW - 2 * edge - (colCount - 1) * spacing) / colCount);
    }

    // ==================== 长按拖动 ====================

    // 拖动中被拖条目整体缩到这个比例（用户 2026-10-26 口径：**不要放大**，要「缩小一点点」，
    // 一开始那版就是这个手感；v9 学番茄改成 1.12 放大已被否掉，别再改回放大）。
    // 缩小 + 投影 = 「手里拿着这张卡」的观感；松手后由 finishDrag 还原。
    private static final float DRAG_ITEM_SCALE = 0.8f;
    // 拖动中压一层半透明：能隐约透出下面那张卡，一眼看出是「盖在上面」而不是「已经落位」
    private static final float DRAG_ITEM_ALPHA = 0.9f;
    // 多选整批拖动：手指上那摞卡片里，垫在被拖卡片下面的「底图」各自的旋转角度（度）。
    // 选 2 本 → 垫一张右旋底图；选 3 本及以上 → 再往下垫一张左旋底图（用户指定的重叠样式）。
    // 只旋转、不偏移：转 8° 后四角自然露在外面，看起来就是「两个长方形叠在一起」。
    private static final float STACK_TILT_DEG = 8f;
    // 悬停多久才糊白高亮（**只管视觉**：糊白 + 描边什么时候出来；能不能合并由 mergeCandidateKey 决定）
    private static final long DRAG_HOVER_DELAY_MS = 300L;
    // ★整批的悬停延迟只负责**视觉**（糊白 + 描边什么时候出来），不再决定能不能合并：
    // 合并用 mergeCandidateKey（松手那一格可组合就合）。压在可组合目标的**中部**时列表不换位
    // （见 chooseDropTarget；压在左右两侧才是换位），「扫过就误合并」的顾虑已经不存在，所以收到 140ms ——
    // 够挡住快速划过时的闪烁，又不会让用户觉得「按住了也不亮」。
    private static final long STACK_HOVER_DELAY_MS = 140L;
    // ★边缘驻留确认（2026-10-27 用户口径）：手指压在目标卡的**左 / 右窄带**里，不立刻算「移动排序」——
    //   先给这么长一段观察期，期间把手指滑回中部就按「分组 / 合并」处理；一直在窄带里待够才认作
    //   「要移动排序」。原话：「要判断移动到边缘时，不要直接判定为移动排序，要等会看是否继续移动到
    //   中间要分组，要是一直在边上才判定为移动排序。」
    //   ★只对**可组合的一对**（漫画↔漫画 / 漫画↔分组）生效：分组拖到漫画上本来就没有合并语义，
    //     立即换位、不等待（见 refreshHoverState 的 updateSideDwell 调用）。
    //   ★为什么不是纯时间阈值而要有「回中部就作废」：窄带只占格宽 22%（网格 ≈21dp），手指落点偏一点
    //     就进去了；没有这段观察期时，想合并的人一旦落偏就被判成排序 —— 这正是用户报的「分组的不行」。
    private static final long SIDE_DWELL_MS = 480L;
    // ★整批拖动时的「补位动画」时长（2026-10-27 用户口径：「单本拖拽时，空缺补位是有一个动画移动过去
    //   的效果，多选后直接变成跳跃顺便排序了，要求这里也要动画移动」）。
    //   单本拖动靠条目动画器的 animateMove，整批拖动为了不跟被拖条目的 translation 打架把动画器挂起了
    //   （见 suspendItemAnimator），于是那些被挤动的条目变成瞬移。这里用一份手绘位移补上。
    //   取 200ms：DefaultItemAnimator 的位移动画默认 250ms，这里略快一点 —— 连续跨格时不会追不上手指。
    private static final long SIBLING_SLIDE_MS = 200L;
    // 松手即合并的「两本重合」动画时长：够看清「两张叠到一起」，又不至于让用户等结果
    // ★松手收尾的「放入分组」动画节奏（2026-10-26 用户口径：一是不能硬生生没有变化效果，
    //   二是「慢一点，现在太快了看不清楚」）：
    //   先停 90ms（卡片在手上顿一下）→ 520ms 把它收到目标卡位置、缩到 34% 再淡出。
    //   演进：200（纯淡出，看不出变化）→ 300（收缩+淡出挤在 200ms 内，实机仍嫌快）→ 520。
    //   ★改这个值要连着看 MERGE_PULSE_MS：收缩变慢而脉冲仍 180ms，落地那下会显得跟不上。
    private static final long MERGE_COLLAPSE_MS = 520L;
    private static final long MERGE_COLLAPSE_DELAY_MS = 90L;
    // 收尾时卡片最终缩到目标卡的多少倍（继续往下缩 = 「钻进去」，替代单纯淡出）。
    // ★跟 DRAG_ITEM_SCALE 联动：起点是 0.8 倍，收到 0.34 ≈ 再缩掉 57%，变化量才够看
    //   （v11 起点 1.12 时取 0.42；改成缩小起手之后必须一起下调，否则「放入」几乎看不出来）。
    private static final float MERGE_SHRINK_TO = 0.34f;
    // 合并落地时目标卡的「吸入」脉冲：动画结束后轻轻放大再回弹（时长 / 最大放大比例）
    // ★260ms（原 180）：收缩段拉到 520ms 之后，180 的脉冲一闪就过，接住的反馈看不出来
    private static final long MERGE_PULSE_MS = 260L;
    private static final float MERGE_PULSE_SCALE = 0.06f;
    // 两段式长按的第二段：系统长按（约 500ms）先执行原行为（漫画进多选 / 分组弹菜单），
    // 之后手指继续按住，再撑过这段时间才升级为拖动；在此之前松手 = 只保留原行为。
    private static final long DRAG_ARM_DELAY_MS = 400L;
    // 升级为拖动时要按稳定键重新定位条目：收回多选会刷新列表，同一帧取不到 ViewHolder，
    // 按帧重试几次（16ms × 6 ≈ 100ms，跨过一次布局足够）
    private static final long DRAG_ARM_RETRY_MS = 16L;
    private static final int DRAG_ARM_RETRY_MAX = 6;
    // 拖动动画结束后 clearView 才会回调；万一没来，用这个守护时限强制收尾，避免卡在「冻结顺序」
    private static final long DRAG_FINISH_GUARD_MS = 500L;
    // 高亮描边颜色（与分组缩略图彩框同一支紫色）
    private static final int DRAG_HIGHLIGHT_STROKE = 0xFF7C6CFF;
    private static final int DRAG_HIGHLIGHT_FILL = 0x337C6CFF;
    // 落点提示框（松手就换到这一格）：同色系细框、只描边不填充 ——
    // 和合并预览的「粗框 + 糊白」一眼就能分开，用户才知道这一次是换位置还是建分组。
    private static final int SWAP_HINT_STROKE = 0xCC7C6CFF;
    // 合并预览（停够时间、即将并成一组）时，目标条目换成实线加粗描边，与被拖条目的虚线框区分开
    private static final int MERGE_FRAME_STROKE = 0xFF7C6CFF;
    private static final int MERGE_FRAME_FILL = 0x407C6CFF;
    // 合并预览：把「被压住的那本」（目标条目）封面糊掉 —— 先缩到 1/N 再放大回来，
    // 双线性插值就是一次廉价模糊（不需要 RenderScript / RenderEffect，任何 API 都能用）；
    // 倍率越大越糊。糊完再叠一层白，得到参考图里那种「发白 + 发虚」的观感。
    private static final int MERGE_VEIL_DOWNSCALE = 12;
    private static final int MERGE_VEIL_WHITEN = 0x59FFFFFF;

    /**
     * 装配本页的长按拖动：ItemTouchHelper + 条目长按接管。
     * <p><b>只在长按（多选）模式下受理</b>：漫画必须先长按进入多选（条目变绿），
     * 之后在多选态里再长按这一条、继续按住，才升级为拖动。普通态的长按只进多选，
     * 绝不会「直接在原生书架上拖动」。分组长按弹出的浮层菜单同样收起，但菜单本身
     * 就是它的长按态，故不受此限。</p>
     * <p>拖动只在本页 RecyclerView 内，天然不会跨书架；拖动期间条目按插入语义实时让位
     * （动画交给 RecyclerView 的 ItemAnimator）；拖到另一个可组合的条目上停住 0.7 秒 →
     * 双方描边高亮，此时松手才组合；停在空档松手 = 换位置。</p>
     */
    private void setupItemDrag(PageData data, PageViewHolder holder, int position) {
        if (data.adapter == null || holder.recyclerView == null) return;
        if (data.dragHelper == null) {
            data.dragCallback = new PageDragCallback(position);
            data.dragHelper = new ItemTouchHelper(data.dragCallback);
            data.dragCallback.attachHelper(data.dragHelper);
        }
        data.dragCallback.attach(holder.recyclerView);
        // ★每次重绑都核对一次：ItemTouchHelper 作为 ItemDecoration 是否还在（可能被上面的
        // 装饰清理误伤）。缺失会静默丢掉跟手位移 / 绿底 / 80% 缩小 / 合并高亮，只有排序还活着。
        ensureDragHelperDecoration(holder.recyclerView, data.dragHelper);
        if (data.dragAttachedRecyclerView != holder.recyclerView) {
            data.dragHelper.attachToRecyclerView(holder.recyclerView);
            data.dragAttachedRecyclerView = holder.recyclerView;
            // 手指抬起 / 手势被取消 → 作废「待升级为拖动」的计时：长按之后松手就停在原行为。
            // 必须挂在 RecyclerView 上：长按会立刻进入多选模式并重绑列表，挂在 itemView 上的
            // touch 监听有可能随重绑丢失，而 RecyclerView 的这一层始终在事件链上。
            holder.recyclerView.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
                @Override
                public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
                    int action = e.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        // 记下长按那一刻手指在 RecyclerView 局部坐标系里的位置：拖动期间手指相对
                        // 条目的落点不变（与 ItemTouchHelper 自己用 ACTION_DOWN 作基准一致），
                        // 后续据此换算「手指落在哪一格」来判断是否落在合并区。
                        // ★必须用 getX/getY 而不是 getRawX/getRawY：下面判定要和 child 的
                        // getLeft()/dX 相加比较，那两个都是 RecyclerView 局部坐标，
                        // 混用屏幕坐标会整体错位一个 RecyclerView 的屏幕偏移量。
                        if (data.dragCallback != null) data.dragCallback.onFingerDown(e.getX(), e.getY());
                    } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        if (data.dragCallback != null) data.dragCallback.onTouchEnded();
                    }
                    return false; // 纯旁听，不拦截，不影响点击 / 滚动
                }
            });
        }
        data.adapter.setDragPressHandler(new ComicAdapter.DragPressHandler() {
            @Override
            public boolean onDragPress(String dragKey, boolean isGroup) {
                // 任何排序方式都受理拖动（名称 / 页数排序下只是不允许换位改序，仍可拖出分组）
                if (callback == null || !callback.isDragSortEnabled()) return false;
                if (dragKey == null || data.dragCallback == null) return false;
                // ★「只能在长按模式下拖动」：必须已经处在长按（多选）态 —— 漫画与分组一视同仁。
                // 适配器那边已经保证只在多选态才回调本方法，这里再兜一道，防止将来新增调用点绕过。
                if (!data.adapter.isSelectionMode()) return false;
                // 注意：本方法是在「长按已经发生（已进入多选）」之后被调用的，所以这里不直接
                // startDrag，只是排一个「继续按住就升级为拖动」的计时（松手会把它作废）。
                return data.dragCallback.armDrag(dragKey);
            }
        });
    }

    /**
     * 单页的拖动回调。所有 position 都是「本页适配器的显示位置」。
     * 拖动期间的显示顺序由 ComicAdapter.moveInDragOrder 直接驱动（插入语义 + notifyItemMoved），
     * 拖完后位置的落定交给宿主（MainActivity）：它不是记一份顺序表，而是改写被拖项的排序时间。
     */
    private class PageDragCallback extends ItemTouchHelper.Callback {

        private final int pagePosition;
        private RecyclerView recyclerView;

        private RecyclerView.ViewHolder draggedHolder; // 正在拖的条目
        private String draggedKey;                     // 被拖项的稳定键（"c:" / "g:"）
        private boolean moved;                         // 本次拖动手指有没有真的挪开过
        private boolean swapped;                       // 本次拖动有没有真的换过位（onMove 被调用过）
        private boolean elevationApplied;              // 是否改过条目 elevation（收尾时要还原）
        private float originalElevation;
        private boolean backgroundApplied;             // 是否把被拖条目临时铺成「长按选中」样式的绿底
        private Drawable originalBackground;           // 拖动前的条目背景（null / 颜色 / drawable 都原样留存）
        private boolean dragScaleApplied;              // 是否把被拖条目缩放过（收尾时要还原）
        private boolean drawLogged;                    // 诊断：onChildDraw 首帧是否已打印
        private String lastLoggedUnder;                // 诊断：上一次打印过的命中目标
        private int pendingDropPosition = RecyclerView.NO_POSITION;

        // ===== 多选整批拖动：把整套选中项叠成一摞跟着手指走 =====
        // stackDrag 在拖动开始那一刻判定一次并**快照**选中键：拖动中会 notifyItemMoved
        // 重排、ViewHolder 也会被复用，之后再读选中集会漂。
        private boolean stackDrag;
        private final List<String> stackKeys = new ArrayList<>();
        private final List<Bitmap> stackTiltBitmaps = new ArrayList<>(); // 旋转底图（0=右旋层，1=左旋层）
        private final Set<String> stackHiddenKeys = new HashSet<>();     // 本轮被临时隐去绘制的键（收尾还原）
        // ★「长按那一刻手指按住的那一格」的布局位置，以及据此算出的绘制补偿量。
        // 整批拖动只把其余选中项隐去绘制、列表不重排，正常情况下被按的那张不会挪格；但宿主
        // （onDragArm 改布局）或重绑仍可能让它整体位移，而框架的跟手位移是拿 startDrag 那一刻的
        // getLeft()/getTop() 做一次快照就不动的 —— 不补偿就会一上来画在新格子上（见 captureStackAnchor）。
        private float stackAnchorLeft = -1f;   // <0 表示没抓到（此时不补偿）
        private float stackAnchorTop = -1f;
        private float stackShiftX;             // = 长按格 − startDrag 格
        private float stackShiftY;

        // ★整批拖动期间挂起的条目动画器（见 suspendItemAnimator）：实时换位走 notifyItemMoved，
        // 有动画时动画器会逐帧改写被换位条目的 translation，把「后面整体前移一格」的补偿顶掉。
        private RecyclerView.ItemAnimator savedItemAnimator;
        private boolean itemAnimatorSuspended;

        private String hoverKey;                       // 已确认「停在它上面」的目标（高亮中）
        private String pendingHoverKey;                // 正在计时中的目标
        private String hoveredKey;                     // 手指此刻真正压着的那一条（按当前排列逐帧现算）
        private String mergeCandidateKey;              // 手指此刻压在它身上（未推到远端）的目标，不等悬停计时
        // ★松手即合并的一次性开关：置 true 后 releaseStackDrag 不把这一批放回列表
        // （放回去就是用户看到的「先弹回原位、再弹窗」），交给宿主刷新时统一还原。
        private boolean keepStackHiddenOnRelease;
        // ★落点是「另一本书」→ 松手后只弹「新建分组」输入框，用户确认后才真的合并。
        //   这段等待期必须<b>保留空位</b>：条目留在原位、只是看不见（alpha=0），
        //   不像「移入已有分组」那样从列表里剔除。剔除会让后面的卡立刻前移把洞填掉 ——
        //   弹窗刚出现背景就「瞬间合并」了，收尾动画的终点也跟着错位一格。
        private boolean holdGapOnRelease;

        // 弹窗等待期的「放入」动画素材：洞里那张卡的截图 + 它当时的视觉矩形。
        // 用户确认建组后，从这块空位把卡收进新生成的分组卡（与拖进已有分组同一套动画）。
        private Bitmap landingShot;
        private final Rect landingFrom = new Rect();
        private String landingTargetKey;

        // ★手里那张卡在最后一帧的视觉矩形（RecyclerView 局部系、已按缩放收缩）。
        // <b>为什么必须逐帧缓存</b>：松手时框架先把 translation 复位成 0（回落动画 / super.clearView），
        // 之后再拿 getTranslationX 算「卡片现在在哪」算出来的就是<b>原格</b> —— 收尾动画从原位起飞，
        // 用户看到的还是「弹回原来位置再飞过去」。
        private final Rect dragVisualRect = new Rect();
        private boolean dragVisualRectValid;
        private float downX, downY;                    // 长按那一刻手指的 RecyclerView 局部坐标
        private float grabX, grabY;                    // 手指落点相对被拖条目左边 / 上边的偏移（局部系）
        private float fingerX, fingerY;                // 手指此刻在 RecyclerView 局部系里的绝对位置（每帧刷新）
        private final List<View> highlightHosts = new ArrayList<>();
        private final List<Drawable> highlightMarks = new ArrayList<>();

        // ===== 整批拖动时的「补位动画」（见 captureSiblingOrigins / applySiblingSlide）=====
        // 键 → 该条<b>此刻的视觉位置</b> {left + translationX, top + translationY}，RecyclerView 局部系。
        private final Map<String, float[]> slideOrigins = new HashMap<>();
        private String slideExcludeKey;      // 不参与补位的键（整批拖动里手里那张）
        private boolean slideHookRegistered; // OnPreDraw 监听是否已挂上
        private boolean siblingSlideUsed;    // 本轮拖动有没有真的播过补位动画（收尾只在播过时才抹位移）
        private final DecelerateInterpolator siblingSlideInterp = new DecelerateInterpolator(1.4f);

        /** 布局完成、本帧 draw 之前把被挤动的条目滑回新格（见 {@link #applySiblingSlide}） */
        private final ViewTreeObserver.OnPreDrawListener slideListener =
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        removeSlideHook();
                        applySiblingSlide();
                        return true;
                    }
                };
        // 合并预览的「糊封面」遮罩（同一时刻只会有一个目标，所以不必用列表）
        private View veilHost;
        private Drawable veilMark;
        private Bitmap veilBitmap;
        // 落点提示框（松手换到这一格）的覆盖层素材；与合并预览互斥，同一时刻只会有一个
        private View hintHost;
        private Drawable hintMark;

        // ★「左 / 右窄带里驻留」状态机（见 {@link #SIDE_DWELL_MS}）：
        //   窄带 ≠ 排序 —— 先记下目标格并开始观察，滑回中部立刻作废（按分组处理），
        //   一直在窄带里待够才置 ready（这时才放行实时换位、才把合并预览换成「换到这一格」细框）。
        private String sideDwellKey;                   // 正在窄带里驻留的目标键（null = 没有）
        private boolean sideDwellReady;                // 该次驻留已够 SIDE_DWELL_MS（= 确认要排序）
        // 驻留到点：标记确认 + 立刻重画一帧，让提示从合并预览切成「换到这一格」细框，
        // 不必等手指再动一下（手指停着不动时 onChildDraw 不会自己跑）。
        private final Runnable sideDwellRunnable = new Runnable() {
            @Override
            public void run() {
                if (sideDwellKey == null || draggedKey == null) return;
                sideDwellReady = true;
                if (recyclerView != null) recyclerView.invalidate();
            }
        };

        private final Runnable hoverRunnable = new Runnable() {
            @Override
            public void run() {
                if (pendingHoverKey == null || callback == null || draggedKey == null) return;
                // 停够时间：只有「可以组合的一对」才高亮（漫画→漫画/分组，分组→分组）
                if (!callback.canCombineOn(pagePosition, draggedKey, pendingHoverKey)) return;
                hoverKey = pendingHoverKey;
                applyHighlight();
            }
        };

        // 兜底收尾（见 DRAG_FINISH_GUARD_MS 注释）
        private final Runnable dropGuard = new Runnable() {
            @Override
            public void run() {
                finishDrag(recyclerView, pendingDropPosition);
            }
        };

        // ===== 长按模式里「继续按住 → 升级为拖动」 =====
        private ItemTouchHelper itemTouchHelper;
        private String pendingDragKey;  // 长按后正等待「继续按住」升级为拖动的那一条（稳定键）
        private String armingKey;       // 升级瞬间记下的键：onSelectedChanged 时位置刚刷新过，用它兜底取身份
        private boolean touchEnded;     // 本轮手势是否已抬起 / 被取消（抢在升级之前拦住它）

        private final Runnable armDragRunnable = new Runnable() {
            @Override
            public void run() {
                final String key = pendingDragKey;
                pendingDragKey = null;
                if (key == null || recyclerView == null || itemTouchHelper == null) return;
                if (touchEnded) return; // 已经松手：停在长按模式，不升级
                armingKey = key;
                // ★再抓一次「手指按住的那一格」：下面的 onDragArm / 剔除列表都会改动布局，
                // 锚点必须在这之前定住（armDrag 里已抓过一次，这里覆盖成更接近起拖的一次）。
                captureStackAnchor(key);
                // 长按态在这里**不收回去**：漫画 / 分组的多选样式（绿色选中底）正是拖动要
                // 沿用的外观，全程保留，收尾一律交给宿主（见 PageCallback#onDragArm）。
                if (callback != null) callback.onDragArm(pagePosition);
                // ★多选态下的拖动分两种：
                //   ① 普通情况（拖的是分组 / 选中集里混了分组 / 只选了一条）→ 把选择集收窄成
                //      「正在拖的这一条」。否则拖完之后批量栏还挂着别的选中项，随后按删除 / 移动时
                //      会把「本来没打算一起动的那几条」也卷进去，操作对象与用户预期不符。
                //   ② 多本漫画一起拖（isMultiDrag）→ **保留整套选择集**，宿主在松手落地时
                //      把这批一起加入目标分组 / 一起建成新分组（见 PageCallback#onDragDrop）。
                // 收窄必须放在 startDrag 之前 —— 拖动中重绑会把正在拖的 ViewHolder 冲掉。
                ComicAdapter ad = adapterOf(recyclerView);
                final boolean multiDrag = (ad != null) && ad.isMultiDrag(key);
                if (ad != null && !multiDrag) ad.keepOnlySelection(key);
                // 整批拖动：先抓旋转底图、再把其余选中项临时隐去绘制（原位留空、列表不重排）。
                // 必须赶在 startDrag 之前 —— 那时各条的 ViewHolder 都还在，抓得到真实卡片。
                if (ad != null && multiDrag) prepareStackDrag(ad, key);
                android.util.Log.i("BookShelfDrag", "升级为拖动 key=" + key + " pos="
                        + (ad != null ? String.valueOf(ad.indexOfDragKey(key)) : "?")
                        + (multiDrag ? " 多选整批拖动=" + ad.getSelectedCount() + " 本" : ""));
                // 若宿主在 onDragArm 里改动了布局 / 重绑了列表，当帧可能拿不到 ViewHolder，
                // 所以按下标取不到时还会按帧重试（见 startDragByKey）。
                startDragByKey(key, 0);
            }
        };

        /**
         * 按稳定键重新定位条目并开始拖动。
         * <p>宿主在 {@code onDragArm} 里可能刚调整过布局 / 重绑过列表，同一帧内
         * {@code findViewHolderForAdapterPosition} 可能返回 null（布局还没跑），所以按帧重试几次；
         * 手指已经抬起就立刻放弃（此时应停在原长按行为上，不能再凭空开始一次拖动）。</p>
         */
        private void startDragByKey(final String key, final int attempt) {
            if (recyclerView == null || itemTouchHelper == null || key == null) return;
            if (touchEnded) return;
            ComicAdapter adapter = adapterOf(recyclerView);
            if (adapter != null) {
                int pos = adapter.indexOfDragKey(key);
                if (pos >= 0) {
                    RecyclerView.ViewHolder vh = recyclerView.findViewHolderForAdapterPosition(pos);
                    if (vh != null) {
                        itemTouchHelper.startDrag(vh); // 之后走 onSelectedChanged / onMove / clearView
                        return;
                    }
                }
            }
            if (attempt >= DRAG_ARM_RETRY_MAX) {
                // 一直拿不到 ViewHolder：这次拖动起不来，把已经做好的整批准备原样还原
                releaseStackDrag();
                return;
            }
            if (attempt < DRAG_ARM_RETRY_MAX) {
                recyclerView.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        startDragByKey(key, attempt + 1);
                    }
                }, DRAG_ARM_RETRY_MS);
            }
        }

        PageDragCallback(int pagePosition) {
            this.pagePosition = pagePosition;
        }

        void attach(RecyclerView rv) {
            this.recyclerView = rv;
        }

        void attachHelper(ItemTouchHelper helper) {
            this.itemTouchHelper = helper;
        }

        /** 长按之后调用：排一个「继续按住 → 升级为拖动」的计时；返回是否已受理 */
        boolean armDrag(String dragKey) {
            if (recyclerView == null) return false;
            // ★长按这一刻列表还没有被动过：记下卡片真实所在的格子（就是手指按下的那一格）。
            // 升级为拖动后它会被顺移重排，这里记的位置就是「原地跟手」的锚点。
            stackAnchorLeft = -1f;
            stackAnchorTop = -1f;
            stackShiftX = 0f;
            stackShiftY = 0f;
            // 上一轮若留下没播完的补位动画，这里一并收掉（幂等）
            stopSiblingSlide();
            captureStackAnchor(dragKey);
            pendingDragKey = dragKey;
            touchEnded = false;
            recyclerView.removeCallbacks(armDragRunnable);
            recyclerView.postDelayed(armDragRunnable, DRAG_ARM_DELAY_MS);
            return true;
        }

        /** 手指抬起 / 手势被取消：作废升级计时（长按后松手 = 只保留长按模式） */
        void onTouchEnded() {
            touchEnded = true;
            cancelArmDrag();
            // 已经做过整批准备（抓了底图 / 剔了条目）但拖动没能起来时，松手就立刻还原，
            // 否则那几条会一直从列表里消失。
            releaseStackDrag();
        }

        /** ACTION_DOWN：记下手指的 RecyclerView 局部坐标，供 onSelectedChanged 换算抓取偏移 */
        void onFingerDown(float x, float y) {
            downX = x;
            downY = y;
        }

        /**
         * 给条目铺上「长按选中」的绿底，并把铺之前真正的背景记下来，收尾时原样还原。
         * <p>会被 {@link #onChildDraw} 每帧调用 —— 见那里的说明。重复调用是幂等的：
         * 背景一旦铺成绿底，{@code originalBackground} 就不再被覆盖。</p>
         */
        private void applyDragStyleBackground(View itemView) {
            if (itemView == null) return;
            if (!backgroundApplied) {
                originalBackground = itemView.getBackground();
                backgroundApplied = true;
            }
            itemView.setBackgroundResource((callback != null && callback.isDarkMode())
                    ? R.drawable.selected_bookshelf_background
                    : R.drawable.selected_comic_background);
        }

        /**
         * 拖动期间每帧被调用一次（被拖条目 + 正在归位动画的条目都会走这里）。
         * <p><b>这里是「用长按后的样式拖动」+「缩略图跟着光标走」两个观感的关键</b>：
         * androidx RecyclerView 1.3.0 的 {@code ItemTouchHelper} <b>没有</b>拖影（Shadow）机制
         * （{@code ItemTouchUIUtilImpl.onDrawOver} 是空实现），它只是在 {@code onDraw} 里对条目
         * {@code setTranslation(dX, dY)} 后照常画原 View —— <b>跟手指走的那个东西就是条目本身</b>，
         * 且靠 elevation 提到所有兄弟之上（看起来就像悬浮球）。所以：</p>
         * <ul>
         *   <li><b>位移交给 super</b>，不要自己再算一遍。框架的
         *       {@code dX = mSelectedStartX + mDx - getLeft()}（mSelectedStartX 在 startDrag 时
         *       记一次就不动）天然等价于「手指的绝对位置」：条目被 notifyItemMoved 挪到新格子后
         *       getLeft() 变了，这个减法正好把差值补掉。若再按
         *       {@code dX + getLeft() - startLeft} 补一次，跨格时就会多偏一个格子。</li>
         *   <li><b>背景要在 super 之前钉</b>：{@code onBindViewHolder} 里的 {@code applyItemBackground}
         *       会按选中状态重刷背景，拖动中一旦重绑（notifyItemMoved 触发的布局、滚进来的复用条目），
         *       绿底就被抹掉、退回「原生书架」的普通外观。必须在子 View 绘制之前重新铺好。</li>
         * </ul>
         */
        @Override
        public void onChildDraw(@NonNull Canvas c, @NonNull RecyclerView recyclerView,
                                @NonNull RecyclerView.ViewHolder viewHolder,
                                float dX, float dY, int actionState, boolean isCurrentlyActive) {
            if (backgroundApplied && viewHolder != null && viewHolder == draggedHolder
                    && actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                applyDragStyleBackground(viewHolder.itemView);
            }
            super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive);
            // ★整批拖动：把跟手位移补偿回「手指按住的那一格」（推导见 onSelectedChanged）。
            // 必须排在 super 之后 —— 位移正是 super 里写进去的，这里覆盖成补偿后的值。
            // 也只在这里动：再往下的判定读的是框架给的 dX（换算出来就是手指的绝对位置），
            // 与卡片画在哪里无关，不能跟着偏移，否则判定会整体错一格。
            if (viewHolder != null && viewHolder == draggedHolder
                    && actionState == ItemTouchHelper.ACTION_STATE_DRAG && isCurrentlyActive) {
                // ★X 轴只在宫格模式补：列表模式的 getMovementFlags 只给 UP|DOWN，框架的
                // getSelectedDxDy 会走 else 分支、把 dX 原样返回成「当前的 translationX」
                // （不是跟手位移，且 mDx 被夹成 0）—— 在那根轴上叠加补偿会逐帧累加，卡片横向飞走。
                // Y 轴两种模式都含 UP|DOWN，走的是正常跟手公式，可放心补。
                if (stackShiftX != 0f && !(callback != null && callback.isListMode())) {
                    viewHolder.itemView.setTranslationX(dX + stackShiftX);
                }
                if (stackShiftY != 0f) {
                    viewHolder.itemView.setTranslationY(dY + stackShiftY);
                }
            }
            // ★合并区判定必须逐帧做，且必须排在 super 之后：跟手的位移（setTranslationX/Y）
            // 是 super 里才写进去的，只有之后读到的是本帧最终的可视位置。
            // 少了这一句，判定就只剩「跨格那一瞬」，表现为移到目标上却完全不出合并样式。
            // ★这里用框架传进来的 dX/dY，**不读 getTranslationX/Y**（原因见上方注释第三条）。
            if (viewHolder != null && viewHolder == draggedHolder
                    && actionState == ItemTouchHelper.ACTION_STATE_DRAG && isCurrentlyActive) {
                applyDragScale(viewHolder.itemView);
                // ★整批拖动：其余选中项只在原位临时隐去（见 prepareStackDrag），列表不做任何重排，
                // 被拖那一条自己让出的格子也**保持空着** —— 用户才看得清「从哪一格拿起来、要放到哪」。
                // （早先是逐帧给后面的条目补前移一格把洞填满，实机反馈「完全不留空，看不清」。）
                refreshHoverState(dX, dY);
                // 只打第一帧，确认 onChildDraw 是否真的在跑、dX 是否有效
                if (!drawLogged) {
                    drawLogged = true;
                    android.util.Log.i("BookShelfDrag", "onChildDraw 首帧: dX=" + dX + " dY=" + dY
                            + " left=" + viewHolder.itemView.getLeft()
                            + " top=" + viewHolder.itemView.getTop()
                            + " w=" + viewHolder.itemView.getWidth()
                            + " h=" + viewHolder.itemView.getHeight()
                            + " grabX=" + grabX + " grabY=" + grabY
                            + " anchorLeft=" + stackAnchorLeft + " shiftX=" + stackShiftX
                            + " shiftY=" + stackShiftY
                            + " pos=" + viewHolder.getBindingAdapterPosition());
                }
            }
        }

        /**
         * 记下「手指按住的那一格」的布局位置（整批拖动专用）。
         * <p><b>为什么需要它</b>：升级为拖动时宿主 / 重绑都可能让整个列表整体位移（例如
         * {@code onDragArm} 改了布局），被按的那张因此可能挪到<b>新格子</b>；而框架的
         * 跟手位移（{@code ItemTouchHelper.getSelectedDxDy()} 里
         * {@code mSelectedStartX + mDx - getLeft()}）是在 {@code startDrag} 那一刻用
         * {@code getLeft()/getTop()} 做一次<b>快照</b>、之后不再更新的，所以起拖瞬间
         * （{@code mDx = 0}）卡片会被画在<b>新格子</b>上。</p>
         * <p>表现就是：多选后长按右下角那张，图标出现在左上角第一个格子里；而落点判定用的
         * {@code getLeft() + dX + grabX} 正好把这个差值抵消掉、仍等于手指位置 ——
         * 即用户报的「图标显示在第一个位置，但判定点是手指的位置」。</p>
         * <p>把「长按那一刻的格子」记下来，拖动期间补回绘制坐标即可原地起跟
         * （见 {@link #onChildDraw}）。拿不到 ViewHolder（布局还没跑完）时<b>保留上一次的
         * 有效值</b>：宁可沿用旧锚点，也不要清成 0。</p>
         */
        private void captureStackAnchor(String key) {
            if (recyclerView == null || key == null) return;
            ComicAdapter ad = adapterOf(recyclerView);
            if (ad == null) return;
            final int pos = ad.indexOfDragKey(key);
            if (pos < 0) return;
            RecyclerView.ViewHolder vh = recyclerView.findViewHolderForAdapterPosition(pos);
            if (vh == null || vh.itemView == null) return;
            stackAnchorLeft = vh.itemView.getLeft();
            stackAnchorTop = vh.itemView.getTop();
        }

        /**
         * 「多选整批拖动」的开工准备：抓 1~2 张旋转底图 + 把其余选中项临时隐去绘制。
         * <p><b>必须赶在 startDrag 之前做完</b>：① 此刻各条的 ViewHolder 都还在，抓得到真实卡片的
         * Bitmap（隐去之后不必再依赖它们的 View）；② 拖动中重绑是已知会冲掉正在拖的
         * ViewHolder 的反模式。</p>
         * <p>★注意只调 {@code setDragHiddenKeys}（置 INVISIBLE），<b>绝不能</b>把这几条从显示序列里
         * 删掉 —— 一删后面的条目就会顺移填补，整个列表在长按那一瞬重排，用户看不清是从哪一格拿起来的。</p>
         * <p>底图数量按「重叠」样式：选 2 本 → 一张右旋底图；选 3 本及以上 → 再加一张左旋底图
         * （见 {@link #onChildDrawOver}）。没有屏幕内的条目可抓时该层就空缺，不影响拖动本身。</p>
         */
        private void prepareStackDrag(ComicAdapter adapter, String dragKey) {
            // 先清掉可能残留的上一轮产物（只清图片，不碰列表：剔除状态由下面直接覆盖）
            recycleStackTiltBitmaps();
            stackKeys.clear();
            stackHiddenKeys.clear();
            if (recyclerView == null) return;
            // ★整批的成员按「拖动前的显示顺序」拍下来（含被拖的那一条）：松手时这一批要连续排在
            // 一起，成员彼此的先后必须沿用拖动前的顺序；而 getSelectedKeys() 是 HashSet，顺序
            // 随机，绝不能拿它当批次顺序。此刻其余选中项还在显示序列里，取到的就是真实先后。
            for (int i = 0, n = adapter.getItemCount(); i < n; i++) {
                String k = adapter.getDragKeyAt(i);
                if (k == null) continue;
                if (!k.startsWith(ComicAdapter.KEY_PREFIX_COMIC)) continue;
                if (k.equals(dragKey) || adapter.getSelectedKeys().contains(k)) stackKeys.add(k);
            }
            List<String> others = new ArrayList<>();
            for (String k : stackKeys) {
                if (!k.equals(dragKey)) others.add(k);
            }
            if (others.isEmpty()) {
                stackKeys.clear();
                return;
            }
            // ★被拖那一条剔除前的显示下标：剔除之后它会往前挪几格，下面要把它挪回这个下标，
            // 它的布局格子才仍然是「手指按住的那一格」（洞落在手指下面，卡片压住的就是这个洞）。
            final int anchorIndex = adapter.indexOfDragKey(dragKey);
            // 抓底图：0 号 = 右旋层（选 2 本就有），1 号 = 左旋层（选 3 本及以上才有）
            final int want = Math.min(others.size(), 2);
            for (int i = 0; i < want; i++) {
                int pos = adapter.indexOfDragKey(others.get(i));
                if (pos < 0) {
                    stackTiltBitmaps.add(null);
                    continue;
                }
                RecyclerView.ViewHolder vh = recyclerView.findViewHolderForAdapterPosition(pos);
                stackTiltBitmaps.add(snapshotItemView(vh == null ? null : vh.itemView));
            }
            // ★其余选中项从显示序列里剔除（见 ComicAdapter.setDragHiddenKeys）：它们腾出的格子由
            // 后面的条目顺移填补，整片网格只留「手指按住的那一格」是空的 —— 用户才看清从哪拿起来、
            // 要放哪去（2026-10-26 用户口径）。
            stackHiddenKeys.addAll(others);
            // ★先拍下各条此刻的位置，再让列表收拢：这样「这一批被拿走、其余卡片补上来」是滑过去的，
            //   而不是一下子跳到位（见 captureSiblingOrigins）。被拖那张不参与（它要留在手指底下）。
            captureSiblingOrigins(dragKey);
            adapter.setDragHiddenKeys(stackHiddenKeys);
            // ★把被拖那一条挪回原来的下标。不挪的话它会往前挪几格 —— 洞跑到别处、卡片还压住
            // 一个邻居，看起来像「拿走的那张跳了位」。挪回来之后：洞就在手指按住那一格，
            // 其余条目把别的空位填满，卡片（缩到 80%）正好浮在这个洞上。
            // 动画器先挂起再挪：否则 notifyItemMoved 会播一段位移动画，而紧接着的 startDrag
            // 抓的是一个正在播动画的 ViewHolder（translation 被逐帧改写），起手就会抖一下。
            suspendItemAnimator();
            final int movedIndex = adapter.indexOfDragKey(dragKey);
            if (movedIndex >= 0 && anchorIndex >= 0) {
                final int targetIndex = Math.min(anchorIndex, adapter.getItemCount() - 1);
                if (movedIndex != targetIndex) adapter.moveDisplayItem(movedIndex, targetIndex);
            }
        }

        /** 把条目当前的样子抓成一张 Bitmap（抓不到 / OOM 返回 null，调用方按「没有这一层」处理） */
        private Bitmap snapshotItemView(View v) {
            if (v == null) return null;
            final int w = v.getWidth();
            final int h = v.getHeight();
            if (w <= 0 || h <= 0) return null;
            try {
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                v.draw(new Canvas(bmp));
                return bmp;
            } catch (OutOfMemoryError e) {
                android.util.Log.e("BookShelfPagerAdapter", "整批拖动抓底图 OOM", e);
                return null;
            }
        }

        private void recycleStackTiltBitmaps() {
            for (int i = 0; i < stackTiltBitmaps.size(); i++) {
                Bitmap bmp = stackTiltBitmaps.get(i);
                if (bmp != null && !bmp.isRecycled()) bmp.recycle();
            }
            stackTiltBitmaps.clear();
        }

        /**
         * 收尾：把「整批拖动」期间隐去的条目恢复显示，并回收旋转底图、清空本轮快照。
         * <p>由 {@link #restoreDragAppearance} 无条件调用（排在 {@code finishDrag} 所有早退之前），
         * 所以任何结束路径都不会把条目留在「已隐去」状态。</p>
         * <p>★还原列表用 {@code post} 延后一帧：在 {@code clearView} 内部同步 notify 是已知反模式
         * （框架还在消化拖动结束的布局 / 动画过渡，此刻刷新会让落点 ViewHolder 用陈旧 / 瞬态身份重绑，
         * 表现为「拖动后单击无法取消选中」）。晚一帧肉眼不可见。</p>
         */
        private void releaseStackDrag() {
            final ComicAdapter adapter = adapterOf(recyclerView);
            // ★松手即合并（停在某一本 / 某个分组上松手）：这一批马上要并进目标，收尾动画由
            // {@link #finishDrag} 负责播。此刻<b>绝不能</b>把它们放回列表 —— 放回去用户看到的就是
            // 「这一批先弹回原位，然后才弹窗 / 才合并」。全部保持隐藏，等宿主刷新数据时统一还原
            // （见 MainActivity#refreshAfterDrag → ComicAdapter#clearDragHiddenKeys）。
            // 连被拖的那一张也要一起藏：它在换位后位于手指那一格，不藏就会在别人飞走之后原地显形。
            final boolean keepHidden = keepStackHiddenOnRelease;
            if (keepHidden && draggedKey != null) stackHiddenKeys.add(draggedKey);
            final Set<String> hiddenSnapshot = keepHidden ? new HashSet<>(stackHiddenKeys) : null;
            final boolean hadHidden = !stackHiddenKeys.isEmpty();
            stackHiddenKeys.clear();
            recycleStackTiltBitmaps();
            stackKeys.clear();
            stackDrag = false;
            stackAnchorLeft = -1f;
            stackAnchorTop = -1f;
            stackShiftX = 0f;
            stackShiftY = 0f;
            // ★把「后面整体前移一格」的补偿从兄弟条目上撑掉，并还原条目动画器。
            // 必须排在下面的早退（!hadHidden 直接 return）之前：拖动没走完的路径也要还原。
            clearSiblingShifts();
            resumeItemAnimator();
            if (holdGapOnRelease) {
                // ★弹窗等待期：保持松手那一刻的样子 —— 整批成员继续按拖动期间的补位显示、
                // 被拖那张留在原位但透明。既不还原也不新增隐藏，背景因此<strong>完全不动</strong>。
                return;
            }
            if (adapter == null) return;
            if (keepHidden) {
                // ★单本拖动也必须藏起来：早先这里要求 hadHidden（「有其它成员被隐去」）才往下走，
                // 单本拖动 stackHiddenKeys 本来就是空的 → 直接 return → 什么都不藏；
                // 紧接着 restoreDragAppearance 把 translation / scale 复位，那张卡就在**原格**
                // 显形一帧 —— 用户看到的就是「先弹回原位，然后才飞进分组」。
                if (hiddenSnapshot != null && !hiddenSnapshot.isEmpty()) {
                    if (recyclerView != null) {
                        // 下一帧再刷：clearView 内部同步 notify 是已知反模式（见方法头注释）
                        recyclerView.post(new Runnable() {
                            @Override
                            public void run() {
                                adapter.setDragHiddenKeys(hiddenSnapshot);
                            }
                        });
                    } else {
                        adapter.setDragHiddenKeys(hiddenSnapshot);
                    }
                }
                return;
            }
            if (!hadHidden) return;
            if (recyclerView != null) {
                recyclerView.post(new Runnable() {
                    @Override
                    public void run() {
                        adapter.setDragHiddenKeys(null);
                    }
                });
            } else {
                adapter.setDragHiddenKeys(null);
            }
        }

        /**
         * 该键是不是本次「整叠拖动」里跟着一起走的那几条之一。
         * <p>被拖的那条返回 false —— 它由框架自己绘制 / 定位，不算「替身」。</p>
         */
        private boolean isStackMember(String key) {
            if (!stackDrag || key == null || key.equals(draggedKey)) return false;
            return stackKeys.contains(key);
        }

        // ===== 整批拖动：其余选中项只隐去绘制、列表不重排（原位留空） =====

        /**
         * 整批拖动期间挂起 {@link RecyclerView} 的条目动画器。
         * <p><b>为什么必须挂起</b>：拖动中的实时换位走 {@code notifyItemMoved}，
         * {@code DefaultItemAnimator} 会给被换位的条目做位移动画 —— 而动画正是逐帧改写
         * {@code translationX/Y} 的，会和跟手位移、以及「原位留空」的空白格互相打架，
         * 表现为换位瞬间整片网格抖一下。拖动期间本来也不需要条目动画（跟手位移由框架自己画）。</p>
         * <p>★挂起不等于「不要动画」：被挤动的条目由我们自己滑过去
         * （{@link #captureSiblingOrigins} → {@link #applySiblingSlide}），观感与单本拖动一致。</p>
         * <p>恢复见 {@link #resumeItemAnimator}，由 {@link #releaseStackDrag} 无条件调用。</p>
         */
        private void suspendItemAnimator() {
            if (itemAnimatorSuspended || recyclerView == null) return;
            RecyclerView.ItemAnimator animator = recyclerView.getItemAnimator();
            if (animator == null) return;
            savedItemAnimator = animator;
            recyclerView.setItemAnimator(null);
            itemAnimatorSuspended = true;
        }

        /** 还原被 {@link #suspendItemAnimator} 挂起的条目动画器（幂等，重复调用无副作用）。 */
        private void resumeItemAnimator() {
            if (!itemAnimatorSuspended) return;
            itemAnimatorSuspended = false;
            RecyclerView.ItemAnimator animator = savedItemAnimator;
            savedItemAnimator = null;
            if (recyclerView != null && animator != null) recyclerView.setItemAnimator(animator);
        }

        /**
         * 把兄弟条目上残留的任何位移撑掉。
         * <p>由 {@link #releaseStackDrag} 无条件调用：拖动收尾 / 取消的路径上若有位移没复位，
         * 会带着 {@code translationX/Y} 留在屏幕上，而且 RecyclerView 复用 ViewHolder 时会把它带到别的条目上。</p>
         */
        private void clearSiblingShifts() {
            stopSiblingSlide();
            if (recyclerView == null) return;
            final View self = (draggedHolder != null) ? draggedHolder.itemView : null;
            for (int i = 0, n = recyclerView.getChildCount(); i < n; i++) {
                View c = recyclerView.getChildAt(i);
                if (c == null || c == self) continue;
                if (c.getTranslationX() != 0f) c.setTranslationX(0f);
                if (c.getTranslationY() != 0f) c.setTranslationY(0f);
            }
        }

        // ==================== 整批拖动：被挤动的条目要做「补位动画」 ====================

        /**
         * 在数据 / 布局变化<b>之前</b>，记下每个可见条目此刻的<b>视觉位置</b>（布局位置 + 位移补偿）。
         * <p><b>为什么需要它</b>：单本拖动走的是条目动画器（{@code notifyItemMoved → animateMove}），
         * 被挤动的条目会滑过去；整批拖动为了不让动画器改写被拖条目的 {@code translation}，把动画器
         * 挂起了（见 {@link #suspendItemAnimator}）—— 于是那些条目变成<b>瞬移</b>。用户口径：
         * 「单本拖拽时空缺补位是有一个动画移动过去的效果，多选后直接变成跳跃顺便排序了」。
         * 这里自己记一份起点，布局跑完再由 {@link #applySiblingSlide} 滑过去，观感与单本一致。</p>
         * <p>★记的是<b>视觉位置</b>而不是布局位置：连续换位时上一段补位往往还没滑完，
         * 用视觉位置当起点能无缝接上，不会先跳回上一个格子再滑。</p>
         *
         * @param excludeKey 不参与补位的键（手里那张；{@code prepareStackDrag} 阶段 {@code draggedKey}
         *                   还没确定，所以由调用方显式传入）
         */
        private void captureSiblingOrigins(String excludeKey) {
            slideOrigins.clear();
            slideExcludeKey = excludeKey;
            if (recyclerView == null) return;
            final ComicAdapter ad = adapterOf(recyclerView);
            if (ad == null) return;
            for (int i = 0, n = recyclerView.getChildCount(); i < n; i++) {
                final View c = recyclerView.getChildAt(i);
                if (c == null) continue;
                final int pos = recyclerView.getChildAdapterPosition(c);
                if (pos == RecyclerView.NO_POSITION) continue;
                final String k = ad.getDragKeyAt(pos);
                if (k == null || k.equals(excludeKey)) continue;
                slideOrigins.put(k, new float[]{c.getLeft() + c.getTranslationX(),
                        c.getTop() + c.getTranslationY()});
            }
            if (slideOrigins.isEmpty() || slideHookRegistered) return;
            final ViewTreeObserver vto = recyclerView.getViewTreeObserver();
            if (vto.isAlive()) {
                vto.addOnPreDrawListener(slideListener);
                slideHookRegistered = true;
            }
        }

        private void removeSlideHook() {
            if (!slideHookRegistered) return;
            slideHookRegistered = false;
            if (recyclerView == null) return;
            final ViewTreeObserver vto = recyclerView.getViewTreeObserver();
            if (vto.isAlive()) vto.removeOnPreDrawListener(slideListener);
        }

        /**
         * 布局跑完之后、这一帧真正画出来之前，把被挤动的条目偏回原位再滑到新格。
         * <p><b>为什么挂在 {@code OnPreDraw}</b>：那时布局已经完成（新格子已知）、还没 draw
         * （偏移来得及生效），所以上一帧看到的旧位置能无缝接上 —— 不会「先闪一下新位置再滑」。</p>
         * <p>手里那张（{@link #slideExcludeKey}）必须排除：它的 {@code translation} 由
         * ItemTouchHelper 逐帧写，这里再改一次会让卡片抖。</p>
         */
        private void applySiblingSlide() {
            if (recyclerView == null || slideOrigins.isEmpty()) {
                slideOrigins.clear();
                return;
            }
            final ComicAdapter ad = adapterOf(recyclerView);
            if (ad == null) {
                slideOrigins.clear();
                return;
            }
            final String exclude = slideExcludeKey;
            for (int i = 0, n = recyclerView.getChildCount(); i < n; i++) {
                final View c = recyclerView.getChildAt(i);
                if (c == null) continue;
                final int pos = recyclerView.getChildAdapterPosition(c);
                if (pos == RecyclerView.NO_POSITION) continue;
                final String k = ad.getDragKeyAt(pos);
                if (k == null || (exclude != null && k.equals(exclude))) continue;
                final float[] from = slideOrigins.get(k);
                if (from == null) continue;
                final float dx = from[0] - c.getLeft();
                final float dy = from[1] - c.getTop();
                if (dx == 0f && dy == 0f) continue;
                // 上一段补位还没滑完：先掐掉，接着「此刻画着的位置」重新起算
                c.animate().cancel();
                c.setTranslationX(dx);
                c.setTranslationY(dy);
                c.animate().translationX(0f).translationY(0f)
                        .setDuration(SIBLING_SLIDE_MS)
                        .setInterpolator(siblingSlideInterp)
                        .start();
                siblingSlideUsed = true;
            }
            slideOrigins.clear();
        }

        /**
         * 收尾：撤掉挂起的补位动画、清快照，并抹掉还在滑的位移。
         * <p>只在<b>本轮真的播过</b>补位动画时才抹位移 —— 否则会把单本拖动那边条目动画器
         * 正在跑的 {@code animateMove} 也一起掐掉（两者共用 {@code ViewPropertyAnimator}）。</p>
         */
        private void stopSiblingSlide() {
            removeSlideHook();
            slideOrigins.clear();
            if (!siblingSlideUsed) return;
            siblingSlideUsed = false;
            if (recyclerView == null) return;
            for (int i = 0, n = recyclerView.getChildCount(); i < n; i++) {
                final View c = recyclerView.getChildAt(i);
                if (c == null) continue;
                c.animate().cancel();
                if (c.getTranslationX() != 0f) c.setTranslationX(0f);
                if (c.getTranslationY() != 0f) c.setTranslationY(0f);
            }
        }

        /**
         * 多选整批拖动时，在手指按住的那张卡片下面垫 1~2 张<b>旋转的底图</b>，
         * 做成「几张长方形叠在一起」的样子。
         * <ul>
         *   <li>选 2 本 → 垫 1 张<b>右旋</b>底图（{@link #STACK_TILT_DEG} 度）；</li>
         *   <li>选 3 本及以上 → 再往下垫 1 张<b>左旋</b>底图。</li>
         * </ul>
         * <p>底图是拖动开始那一刻从其它选中项的卡片上抓下来的 Bitmap（见 {@link #prepareStackDrag}）——
         * 那些条目紧接着就被剔出列表了（ViewHolder 会被回收），只有提前抓图才画得出来。</p>
         * <p>最后把被拖卡片<b>自己再画一遍</b>压在底图之上：它才是手里最上面那张。
         * 这一步不能省 —— 底图画在 {@code onDrawOver} 阶段，晚于 child 的常规绘制，
         * 不重画就会被底图盖住。</p>
         * <p><b>为什么挂在 {@code onChildDrawOver} 而不是 {@code onDrawOver}</b>：框架的
         * {@code Callback.onDrawOver(Canvas, RecyclerView, ViewHolder, List<RecoverAnimation>, int, float, float)}
         * 是<b>包级</b>方法（参数里带着包级的 RecoverAnimation），子类根本覆盖不了；而框架在
         * {@code onDrawOver} 阶段回调的正是这个 public 的 {@code onChildDrawOver} —— 时机一模一样。</p>
         */
        @Override
        public void onChildDrawOver(@NonNull Canvas c, @NonNull RecyclerView recyclerView,
                                    RecyclerView.ViewHolder viewHolder, float dX, float dY,
                                    int actionState, boolean isCurrentlyActive) {
            super.onChildDrawOver(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive);
            if (!stackDrag || draggedKey == null || draggedHolder == null) return;
            if (viewHolder != draggedHolder) return;   // 只认「手里那张」这一帧（归位动画的条目也会走这里）
            if (actionState != ItemTouchHelper.ACTION_STATE_DRAG || !isCurrentlyActive) return;
            if (stackTiltBitmaps.isEmpty()) return;
            View dragView = draggedHolder.itemView;
            if (dragView == null) return;
            final int dw = dragView.getWidth();
            final int dh = dragView.getHeight();
            if (dw <= 0 || dh <= 0) return;
            // 被拖条目的可视中心 = 布局位置 + 跟手位移（下面的缩放 / 旋转都以它为中心）
            final float centerX = dragView.getLeft() + dragView.getTranslationX() + dw / 2f;
            final float centerY = dragView.getTop() + dragView.getTranslationY() + dh / 2f;
            // ① 先画底图，从最底一层往上：左旋那张在最底（i=1），右旋那张压在它上面（i=0）。
            //    只旋转、不偏移 —— 转 8° 后四角自然露在外面，就是「几个长方形叠在一起」的样子。
            for (int i = stackTiltBitmaps.size() - 1; i >= 0; i--) {
                Bitmap bmp = stackTiltBitmaps.get(i);
                if (bmp == null || bmp.isRecycled()) continue;
                final float deg = (i == 0) ? STACK_TILT_DEG : -STACK_TILT_DEG;
                c.save();
                c.translate(centerX, centerY);
                c.rotate(deg);
                c.scale(DRAG_ITEM_SCALE, DRAG_ITEM_SCALE);
                c.translate(-bmp.getWidth() / 2f, -bmp.getHeight() / 2f);
                // 底图与手里那张共用同一支 alpha 画笔（否则上下层透明度不一致，叠起来发脏）
                c.drawBitmap(bmp, 0f, 0f, stackAlphaPaint());
                c.restore();
            }
            // 被拖条目重画一次：它才是「手里最上面那张」（见方法头注释最后一段）
            c.save();
            c.translate(centerX, centerY);
            c.scale(DRAG_ITEM_SCALE, DRAG_ITEM_SCALE);
            // ★View.draw(Canvas) 画在「自身局部坐标系」里（原点 = 视图左上角）：既不吃 mLeft/mTop，
            // 也不吃自身的 scale —— 那些都是父容器 drawChild 时才施加的。所以这里只需把原点挪到卡片正中；
            // 写成 -(getLeft() + w/2) 会让副本整体偏移「缩放比 × (left, top)」，表现为网格里凭空多出一张卡片。
            c.translate(-dw / 2f, -dh / 2f);
            // ★这条重画路径不经过父容器，View 自己的 alpha 不会被施加 —— 需要半透明时必须自己开一层。
            if (DRAG_ITEM_ALPHA >= 1f) {
                dragView.draw(c);
            } else {
                final int halfAlpha = (int) (255 * DRAG_ITEM_ALPHA);
                final int layer = c.saveLayerAlpha(0f, 0f, dw, dh, halfAlpha);
                dragView.draw(c);
                c.restoreToCount(layer);
            }
            c.restore();
        }

        /**
         * 拖动中被拖条目整体缩小到 {@link #DRAG_ITEM_SCALE}（松手时由 finishDrag 还原）。
         * <p><b>每帧都重申一次</b>（而不是只设一次）：拖动过程中 RecyclerView 可能重绑 / 重绘被拖条目，
         * 一旦 scale / alpha 被重置就会露出「和别的卡片一样」的瞬间。被 View 的 setter 内部判重
         * （值没变不触发 invalidate），所以每帧调用没有额外开销。</p>
         * <p>pivot 固定在中心：缩放以卡片中心为基准，跟手位移（translation）完全不受影响 ——
         * 手指落点判定用的是 {@code getLeft()+dX+grabX}，与 scale 无关。</p>
         */
        private void applyDragScale(View itemView) {
            if (itemView == null) return;
            itemView.setPivotX(itemView.getWidth() / 2f);
            itemView.setPivotY(itemView.getHeight() / 2f);
            itemView.setScaleX(DRAG_ITEM_SCALE);
            itemView.setScaleY(DRAG_ITEM_SCALE);
            // 半透明（0.9）+ 缩小，既透出下面那张卡、又不会让卡面糊成一团
            itemView.setAlpha(DRAG_ITEM_ALPHA);
            dragScaleApplied = true;
        }

        private void cancelArmDrag() {
            pendingDragKey = null;
            if (recyclerView != null) recyclerView.removeCallbacks(armDragRunnable);
        }

        // 长按由条目自己的长按监听处理（要区分「拖动」与「长按没动」），这里不再重复接管
        @Override
        public boolean isLongPressDragEnabled() {
            return false;
        }

        @Override
        public boolean isItemViewSwipeEnabled() {
            return false;
        }

        @Override
        public int getMovementFlags(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder viewHolder) {
            // 列表模式只有纵向；宫格四向都要能拖到任意格子
            int dragFlags = (callback != null && callback.isListMode())
                    ? (ItemTouchHelper.UP | ItemTouchHelper.DOWN)
                    : (ItemTouchHelper.UP | ItemTouchHelper.DOWN
                            | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT);
            return makeMovementFlags(dragFlags, 0);
        }

        @Override
        public boolean onMove(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder viewHolder,
                              @NonNull RecyclerView.ViewHolder target) {
            // ★非「阅读时间」排序下不允许换位改序（宿主口径，见 isDragReorderEnabled）：
            // 拒绝换位后条目就停在原格、只跟着手指平移，合并预览照常出，松手即建组 / 移入。
            if (callback == null || !callback.isDragReorderEnabled()) return false;
            ComicAdapter adapter = adapterOf(rv);
            if (adapter == null || !adapter.isDragOrderActive()) return false;
            int from = viewHolder.getBindingAdapterPosition();
            int to = target.getBindingAdapterPosition();
            if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION || from == to) return false;
            // 换位（插入语义）：被拖条目搬到手指那一格，那一格原本的条目被挤到被拖条目的旧格。
            // ★这里**不记**「刚被挤走的是谁」当落点 —— 它已经被挤到手指**前一格**去了，
            // 记它必然让判定落后手指整整一格（2026-10-09 实机报的就是这个）。
            // 落点改为逐帧按「手指此刻落在哪一格」现算，见 refreshHoverState。
            // ★整批也不再拿「被挤走的那条」当合并目标（2026-10-26 第三轮反馈：只有移到空洞
            // 才会合并、空洞原来的图被挤到一边去了）。整批现在与单本同一条规则 —— 压在卡上
            // 不换位，手指格里就是那一格真正的主人，不需要任何顶替。
            // ★整批拖动：条目动画器是挂起的（见 suspendItemAnimator），换位在观感上就成了「瞬移」。
            //   先把各条此刻的位置拍下来，布局跑完再手动滑过去（见 captureSiblingOrigins）。
            if (stackDrag) captureSiblingOrigins(draggedKey);
            adapter.moveInDragOrder(from, to);
            moved = true;
            swapped = true;
            hoveredKey = null;
            // 跨格 = 目标换人，旧的合并高亮与停留计时立即作废。
            // 判定本身不在这里做：此刻 notifyItemMoved 的新布局还没跑，下一帧 onChildDraw 才准。
            if (recyclerView != null) recyclerView.removeCallbacks(hoverRunnable);
            clearHighlight();
            hoverKey = null;
            pendingHoverKey = null;
            mergeCandidateKey = null;
            // 换位成功 = 目标格已经换人（这一格现在是拖动的条目自己），边缘驻留全部作废：
            // 下一次压到别的格边缘要重新计时，否则会在新格上「秒换位」。
            cancelSideDwell();
            return true;
        }

        @Override
        public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            // 未启用滑动，不会走到这里
        }

        /**
         * 换位落点：把被拖条目插到**手指所在的那一格**。
         * <p><b>必须覆盖默认实现</b>。默认实现是拿「被拖卡片的矩形」去撞目标格，要求卡片推出目标格
         * 整整一格才算数 —— 于是换位总比手指慢一拍，判定停在手指刚离开的那一格，用户看到的就是
         * 「拖到另一张图上没反应，非要拖到那张图原来的、已经空出来的位置才认」。</p>
         * <p>这里改成<b>按手指位置判定</b>，并且对<b>可组合</b>的目标格外小心：手指压在它<b>中部</b>时
         * <b>不换位</b>（返回 null），让它老老实实待在原地 —— 合并预览才画得在手指底下那一格；
         * 只有压在它的<b>左 / 右两侧</b>（{@link #pressedOnCellSide}，各占格宽
         * {@link #cellSideZone()} ≈22%）<b>并且已经在那儿待够 {@link #SIDE_DWELL_MS}</b>
         * （{@link #isSideReorderReady}）时才放行换位 —— 边缘带只是「想排序」的入场券，
         * 不是判决书：压上去立刻松手 / 滑回中部都仍然是分组；
         * <b>目标是分组时无条件不换位</b>。
         * 不可组合的一对（分组 → 漫画）没有合并语义，直接换位。</p>
         * <p>★非「阅读时间」排序下拖动只用于建组 / 合并，<b>一律不换位</b>（返回 null）：</p>
         * 条目留在原格只跟手指平移，合并预览照常画，松手即执行分组。
         */
        @Override
        public RecyclerView.ViewHolder chooseDropTarget(@NonNull RecyclerView.ViewHolder selected,
                                                        @NonNull List<RecyclerView.ViewHolder> dropTargets,
                                                        int curX, int curY) {
            if (recyclerView == null || draggedKey == null) return null;
            // 非「阅读时间」排序：拖动只用于建组 / 合并，不做换位
            if (callback == null || !callback.isDragReorderEnabled()) return null;
            ComicAdapter adapter = adapterOf(recyclerView);
            if (adapter == null) return null;
            // curX/curY = 被拖卡片跟手后的左上角（不含 ItemDecoration 的间距），加抓取偏移即手指位置
            final float fx = curX + grabX;
            final float fy = curY + grabY;
            View cell = resolveTargetCell(recyclerView, fx, fy,
                    (draggedHolder != null) ? draggedHolder.itemView : null);
            if (cell == null) return null;
            int pos = recyclerView.getChildAdapterPosition(cell);
            if (pos == RecyclerView.NO_POSITION) return null;
            // 整批拖动时列表不重排（其余选中项只在原位留空），布局位置就是视觉位置。
            final int visualPos = pos;
            String targetKey = adapter.getDragKeyAt(visualPos);
            // 「自己那一格」与「整叠里跟着走的自己人」都不作为换位目标：那些格子要么是空的
            // （条目正被隐去、跟着手指走），要么换位毫无意义，放行只会让排列无谓抖动。
            if (targetKey == null || targetKey.equals(draggedKey) || isStackMember(targetKey)) return null;
            boolean combinable = callback != null
                    && callback.canCombineOn(pagePosition, draggedKey, targetKey);
            // ★目标是分组：拖过来一定是「移入分组」，把分组挤到别处没有任何使用场景 ——
            //   直接冻结换位，整格都算合并区，手指落在哪儿都命中（分组卡比漫画卡更需要好选中）。
            if (isGroupKey(targetKey)) return null;
            // ★整批与单本同一条规则：压在可组合目标的<b>中部</b>**不换位**，让它留在手指底下 ——
            // 高亮 / 糊白才画在手指那一格；压在<b>左 / 右两侧</b>（各占格宽 ≈22%）也只是「候选」，
            // 还要在那儿待够 SIDE_DWELL_MS 才算真要排序（见 isSideReorderReady）。
            // 早先给整批特判「漫画不阻止换位」，结果目标卡立刻被挤到洞里、高亮画在洞上，
            // 用户看到的就是「只有移到空洞才会合并」。
            //
            // ★边缘驻留状态的主推进点在 refreshHoverState（每帧、视野最全）。这里只在「目标格还不是
            //   当前计时格」时补启动一次 —— 绝不重置**同一格**已有的计时：两个写入点互相覆盖会在
            //   「两边算出的格子短暂不一致」时把计时反复清零，结果边缘永远等不到确认、永远不能排序。
            final boolean onSide = pressedOnCellSide(cell, fx, cellSideZone());
            if (combinable && onSide && !targetKey.equals(sideDwellKey)) {
                updateSideDwell(targetKey, true);
            }
            if (combinable && (!onSide || !isSideReorderReady(targetKey))) {
                // ★压在中部 = 分组区；压在窄带里但还没待够 SIDE_DWELL_MS = 先别动（等用户表态是
                // 要继续滑回中间去分组，还是一直留在边上要排序）。两种都不换位，让它留在手指底下 ——
                // 松手即分组。
                // 这里「不换位」是关键：一旦换位，目标就被挤到手指前一格，
                // 合并预览会画到那一格去，用户看到的就是「判定还在那个空出来的地方」。
                return null;
            }
            // 换位目标是「视觉上占着这一格」的那一条，而不是布局在这一格的那一条
            return recyclerView.findViewHolderForAdapterPosition(visualPos);
        }

        /**
         * 「压在这一格的哪个位置才算合并」——压在<b>左右两侧</b>的窄带里 = <b>移动（换位）</b>；
         * 其余（中部）= <b>分组 / 合并</b>。本值 = 窄带占<b>格宽</b>的比例（0.22 ⇒ 左右各 22%）。
         * <p><b>口径来源（2026-10-27 用户指定，对齐番茄小说）</b>：拖到书上 / 分组上 = 分组 /
         * 移入分组；拖到书和分组的<b>两边</b> = 移动。判定因此只看<b>横向</b> —— 压在格子中部就是
         * 合并，贴左 / 右边缘才是换位；<b>纵向完全不设阈值</b>。</p>
         * <p>★为什么删掉「纵向要从进入边往里推够 N dp」那一套（曾是 52dp / 行高的 3/4）：
         * 格子是竖长的（≈95×165dp），纵向推进量能不能达到与<b>抓取点</b>强相关 ——
         * 抓封面下半部往下一拖，手指进目标行那一刻早就越过阈值了，只能换位；抓上半部才勉强能合并。
         * 表现正是用户报的「跨行很难触发分组 / 一直触发移动排序」。横向边带只跟手指的左右位置有关，
         * 与抓取点无关，所以好命中、好复现。</p>
         * <p>★<b>窄带 ≠ 排序</b>：本方法只给出「哪块区域算想排序」的几何范围，真正放行还要
         * {@link #isSideReorderReady}（在同一格的窄带里待够 {@link #SIDE_DWELL_MS}）。
         * 压上去立刻松手、或滑回中部，都仍然按分组处理 —— 窄带只有 ≈21dp 宽，想合并的人落点偏
         * 一点就会被判去排序（这正是用户报的「分组的不行」）。</p>
         * <p>★{@code chooseDropTarget}（换不换位）与 {@code refreshHoverState}（算不算合并区）
         * 必须用同一套判定（{@code pressedOnCellSide} + {@code isSideReorderReady}）：
         * 两边口径不一致就会出现「高亮着却换位 / 换位了却还高亮」。</p>
         */
        private float cellSideZone() {
            return 0.22f;
        }

        /**
         * 手指是否压在格子的<b>左侧或右侧</b>窄带里（= 「移动」区的<b>几何</b>范围）。
         * <p><b>注意：它只是入场券，不是判决书。</b>落在窄带里还必须满足
         * {@link #isSideReorderReady}（在同一格窄带里待够 {@link #SIDE_DWELL_MS}）才算真要排序；
         * 这段时间内滑回中部 = 分组 / 合并，立刻松手也仍然是分组 / 合并。</p>
         * <p>窄带宽度 = 格宽 × {@code zone}，左右各一条；中部返回 false，即「合并」区。
         * 网格 ≈95dp 宽 ⇒ 每侧 ≈21dp、中间 ≈53dp；列表 ≈332dp 宽 ⇒ 每侧 ≈73dp、中间 ≈186dp ——
         * 两种格型的中间合并区都够宽。</p>
         * <p>★纵向刻意不参与判定：跨行拖动时手指在目标行里的<b>高度完全由抓取点决定</b>，
         * 按纵向距离判定必然「有时准、有时不准」（2026-10-27 前一版就是这么翻车的）。</p>
         * <p>★与旧版的口径差异：旧版量的是「从<b>进入边</b>往里推进了多远」，所以必须给进入侧留
         * 豁免带（否则一进格就换位）；现在量的是「手指的<b>左右位置</b>」，压中间就是合并，
         * 沿纵向跨行进来时手指本来就在中间 ⇒ 天然命中，不需要任何豁免带。</p>
         */
        private boolean pressedOnCellSide(View cell, float fx, float zone) {
            if (cell == null) return false;
            final int cw = Math.max(1, cell.getWidth());
            final float band = cw * zone;
            return (fx - cell.getLeft() < band) || (cell.getRight() - fx < band);
        }

        /**
         * 推进「边缘驻留」状态机（见 {@link #SIDE_DWELL_MS}）。<b>只由
         * {@link #refreshHoverState} 与 {@link #chooseDropTarget} 调用</b>，两处口径一致、重复调用幂等。
         * <p>规则：</p>
         * <ul>
         *   <li>{@code key == null} 或不在窄带里（{@code onSide=false}）→ 立即作废：
         *       这就是「滑回中部 / 离开这一格」，下一次压上窄带要重新计时。
         *       用户的说法是「要等会看是否继续移动到中间要分组」—— 回中部要能立刻变回分组。</li>
         *   <li>窄带里但换了目标格 → 重新计时（新目标也要给一次「回中部」的机会）。</li>
         *   <li>同一格窄带里持续 {@link #SIDE_DWELL_MS} → {@code sideDwellReady = true}
         *       （由 {@link #sideDwellRunnable} 到点置位，手指停着不动也算数）。</li>
         * </ul>
         */
        private void updateSideDwell(String key, boolean onSide) {
            if (key == null || !onSide) {
                cancelSideDwell();
                return;
            }
            if (key.equals(sideDwellKey)) return; // 同一格：计时继续，ready 保持
            sideDwellKey = key;
            sideDwellReady = false;
            if (recyclerView != null) {
                recyclerView.removeCallbacks(sideDwellRunnable);
                recyclerView.postDelayed(sideDwellRunnable, SIDE_DWELL_MS);
            }
        }

        /** 清掉边缘驻留状态（手指离开窄带 / 换目标 / 换位发生 / 拖动结束）。 */
        private void cancelSideDwell() {
            if (sideDwellKey == null && !sideDwellReady) return;
            sideDwellKey = null;
            sideDwellReady = false;
            if (recyclerView != null) recyclerView.removeCallbacks(sideDwellRunnable);
        }

        /**
         * 手指此刻是否已经「确认要排序」：还压在同一格的窄带里，且已驻留够 {@link #SIDE_DWELL_MS}。
         * <p>这是「换不换位」的唯一放行条件（{@link #chooseDropTarget} 与
         * {@link #refreshHoverState} 共用），所以不会出现「高亮着却换位 / 换位了却还高亮」。</p>
         */
        private boolean isSideReorderReady(String key) {
            return sideDwellReady && key != null && key.equals(sideDwellKey);
        }

        /**
         * 命中「格子」：遍历 RecyclerView 当前布局里的 child，用它的**布局矩形**
         * （getLeft()/getTop()，不含跟手位移）判断点是否落在里面。
         * <p>不能用 {@code findChildViewUnder}：那个会把 translation 算进去，而跟手位移正是加在
         * 被拖条目身上的，于是永远命中被拖条目自己，排除自己后只能退回旧格子 → 判定整体偏一格。</p>
         */
        private View findCellViewAt(RecyclerView rv, float x, float y) {
            if (rv == null) return null;
            final int count = rv.getChildCount();
            for (int i = 0; i < count; i++) {
                View c = rv.getChildAt(i);
                if (c == null) continue;
                if (x >= c.getLeft() && x <= c.getRight() && y >= c.getTop() && y <= c.getBottom()) {
                    return c;
                }
            }
            // ★手指停在格子之间的缝隙里（列间距 16dp、行间距 14dp，很容易正好压缝上）：
            // 退回「最近的那一格」。没有这层兜底时，压缝 = 一格都命中不了 = 合并候选恒为空，
            // 用户感觉就是「怎么都选不中目标」（2026-10-26 实机反馈）。
            View best = null;
            float bestDist = Float.MAX_VALUE;
            for (int i = 0; i < count; i++) {
                View c = rv.getChildAt(i);
                if (c == null) continue;
                final float dx = Math.max(0f, Math.max(c.getLeft() - x, x - c.getRight()));
                final float dy = Math.max(0f, Math.max(c.getTop() - y, y - c.getBottom()));
                final float d = dx * dx + dy * dy;
                if (d < bestDist) {
                    bestDist = d;
                    best = c;
                }
            }
            if (best == null) return null;
            // 手指已经拖出列表很远就不认，否则会命中一个老远的格子
            final float tol = Math.max(best.getWidth(), best.getHeight()) * 0.45f;
            return (bestDist <= tol * tol) ? best : null;
        }

        /** 这一格能不能当落点（不能是「自己」、也不能是整叠里跟着走的自己人）。 */
        private boolean isUsableTargetCell(RecyclerView rv, ComicAdapter adapter, View cell) {
            if (rv == null || adapter == null || cell == null) return false;
            int pos = rv.getChildAdapterPosition(cell);
            if (pos == RecyclerView.NO_POSITION) return false;
            String k = adapter.getDragKeyAt(pos);
            return k != null && !k.equals(draggedKey) && !isStackMember(k);
        }

        /**
         * 落点格：先看手指命中的那一格；那一格是「自己 / 自己人」时，再退一步取
         * <b>被拖卡片视觉矩形覆盖面积最大、且能当落点</b>的那一格。
         * <p><b>为什么需要第二步</b>：用户是「拿卡片去盖目标」的，眼睛看的是卡片，不是指尖。
         * 整批拖动时卡片缩到 80%、又带跟手位移，指尖常常压在缝隙或自己那一格上，
         * 而卡片明明已经盖住了旁边那个分组 —— 只认指尖就会「怎么都选不中分组」。</p>
         */
        private View resolveTargetCell(RecyclerView rv, float fx, float fy, View self) {
            if (rv == null) return null;
            ComicAdapter adapter = adapterOf(rv);
            View fingerCell = findCellViewAt(rv, fx, fy);
            if (adapter == null) return fingerCell;
            if (isUsableTargetCell(rv, adapter, fingerCell)) return fingerCell;
            if (self == null || self.getWidth() <= 0 || self.getHeight() <= 0) return fingerCell;
            final float scale = (self.getScaleX() > 0f) ? self.getScaleX() : 1f;
            final float cx = self.getLeft() + self.getWidth() / 2f + self.getTranslationX();
            final float cy = self.getTop() + self.getHeight() / 2f + self.getTranslationY();
            final float halfW = self.getWidth() * scale / 2f;
            final float halfH = self.getHeight() * scale / 2f;
            final float l = cx - halfW;
            final float r = cx + halfW;
            final float t = cy - halfH;
            final float b = cy + halfH;
            View best = null;
            float bestArea = 0f;
            for (int i = 0; i < rv.getChildCount(); i++) {
                View c = rv.getChildAt(i);
                if (!isUsableTargetCell(rv, adapter, c)) continue;
                final float ow = Math.min(r, c.getRight()) - Math.max(l, c.getLeft());
                final float oh = Math.min(b, c.getBottom()) - Math.max(t, c.getTop());
                if (ow <= 0f || oh <= 0f) continue;
                final float area = ow * oh;
                if (area > bestArea) {
                    bestArea = area;
                    best = c;
                }
            }
            // 覆盖到卡片自身面积的约 1/5 才算「盖在它身上」，太少就是擦边，不算
            if (best != null && bestArea >= halfW * halfH * 0.8f) return best;
            return fingerCell;
        }

        /** 落点槽位：手指所在那一格在当前排列里的适配器下标；落在间距 / 空白处返回 NO_POSITION。 */
        private int cellIndexAt(RecyclerView rv, float x, float y) {
            if (rv == null) return RecyclerView.NO_POSITION;
            View cell = findCellViewAt(rv, x, y);
            if (cell == null) return RecyclerView.NO_POSITION;
            final int pos = rv.getChildAdapterPosition(cell);
            return pos;
        }

        @Override
        public void onSelectedChanged(RecyclerView.ViewHolder viewHolder, int actionState) {
            super.onSelectedChanged(viewHolder, actionState);
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                ComicAdapter adapter = adapterOf(recyclerView);
                draggedHolder = viewHolder;
                draggedKey = (adapter != null)
                        ? adapter.getDragKeyAt(viewHolder.getBindingAdapterPosition()) : null;
                // 从两段式长按升级上来时，bindingPosition 可能因为 onDragArm 里的布局调整而短暂失效：
                // 用升级时记下的键兜底取身份，否则 draggedKey 为 null 会让 finishDrag 直接 return，
                // 整次拖动的落位 / 复位逻辑全丢。
                if (draggedKey == null) draggedKey = armingKey;
                armingKey = null;
                pendingDragKey = null;
                touchEnded = false;
                moved = false;
                swapped = false;
                hoverKey = null;
                pendingHoverKey = null;
                hoveredKey = null;
                mergeCandidateKey = null;
                // 新一轮拖动从零开始：上一轮残留的「边缘已驻留够」必须清掉，
                // 否则起手压到某格边缘就会立刻换位（用户会觉得「一碰就跳」）。
                cancelSideDwell();
                // 手指位置先按「按下那一刻」初始化：拖动还没产生任何 onChildDraw 帧时，
                // 落点槽位也要有个合法值（否则松手那一刻会误用上一次拖动残留的坐标）。
                fingerX = downX;
                fingerY = downY;
                dragScaleApplied = false;
                dragVisualRectValid = false;
                drawLogged = false;
                lastLoggedUnder = null;
                pendingDropPosition = RecyclerView.NO_POSITION;
                if (recyclerView != null) {
                    recyclerView.removeCallbacks(hoverRunnable);
                    recyclerView.removeCallbacks(dropGuard);
                    recyclerView.removeCallbacks(armDragRunnable);
                }
                // ★是否「多选整批拖」在这一刻定死并快照选中键（见上方字段说明）。
                stackDrag = (adapter != null) && adapter.isMultiDrag(draggedKey);
                if (!stackDrag) {
                    stackKeys.clear();
                } else if (stackKeys.isEmpty() && adapter != null) {
                    // 兜底：没走过 prepareStackDrag（例如宿主直接 startDrag）时按当前显示顺序补一次。
                    // 正常路径下 stackKeys 已经在 prepareStackDrag 里拍好 —— 这里不能再重拍：
                    // 此刻其余选中项已被剔出显示序列，取不到它们的真实先后了。
                    for (int i = 0, n = adapter.getItemCount(); i < n; i++) {
                        String k = adapter.getDragKeyAt(i);
                        if (k == null || !k.startsWith(ComicAdapter.KEY_PREFIX_COMIC)) continue;
                        if (k.equals(draggedKey) || adapter.getSelectedKeys().contains(k)) stackKeys.add(k);
                    }
                }
                // ★整批拖动：把绘制锚回「手指按住的那一格」。
                // 框架的跟手位移以 startDrag 这一刻的 getLeft()/getTop() 为原点（内部
                // mSelectedStartX/Y 快照，之后不再更新），而此刻条目可能已经被重排过（宿主改
                // 布局 / 重绑，它自己挪到了新格子）—— 于是卡片一上来就被
                // 画在新格子上：长按右下角那张，图标闪到左上角第一格。而落点判定用的
                // getLeft()+dX+grabX 恰好把这个差值抵消掉、仍等于手指位置 —— 用户看到的正是
                // 「图标显示在第一个位置，但判定点是手指的位置」。补回绘制坐标即可原地起跟。
                stackShiftX = 0f;
                stackShiftY = 0f;
                if (stackDrag && stackAnchorLeft >= 0f && viewHolder.itemView != null) {
                    stackShiftX = stackAnchorLeft - viewHolder.itemView.getLeft();
                    stackShiftY = stackAnchorTop - viewHolder.itemView.getTop();
                }
                if (adapter != null) adapter.beginDragOrder();
                // ★整批拖动：后续换位走 notifyItemMoved，条目动画器会给被换位的条目做位移动画，
                // 把「后面整体前移一格」的补偿顶掉（见 suspendItemAnimator）。一开始就挂起，收尾统一恢复。
                // ★挂起之后「补位」的动画由我们自己画（captureSiblingOrigins / applySiblingSlide），
                // 否则整批拖动时被挤动的条目会瞬移，而单本是滑过去的。
                if (stackDrag) suspendItemAnimator();
                // 抬起感：略微缩小 + 轻阴影（用户 2026-10-26 口径：不要放大，要「缩小一点点」）
                if (viewHolder.itemView != null) {
                    // 抓取偏移：长按那一刻的手指落点相对条目左边 / 上边的距离（RecyclerView 局部系，
                    // 与 getLeft()/dX 同一坐标系，可直接相加）。此刻条目还没被位移，getLeft() 就是布局位置。
                    grabX = downX - viewHolder.itemView.getLeft();
                    grabY = downY - viewHolder.itemView.getTop();
                    originalElevation = viewHolder.itemView.getElevation();
                    viewHolder.itemView.setElevation(dp(12));
                    elevationApplied = true;
                    // ★拖动全程沿用「长按后的样式」：铺上多选模式的绿色选中底。
                    // 多选态里拖一条【未选中】的漫画、或拖分组（分组不进多选）时尤其重要。
                    // 这里先铺一次，之后 onChildDraw 每帧还会重新钉死（见 applyDragStyleBackground）。
                    // 只是临时铺垫、不动选中数据，收尾时按原背景原样还原（见 finishDrag）。
                    applyDragStyleBackground(viewHolder.itemView);
                    // ★拖动一开始就缩到 80%（不等第一帧绘制）：长宽各缩到 80%，位置不变。
                    // 之后 onChildDraw 每帧还会重申（防中途被重绑重置），松手时 finishDrag 还原为 1。
                    applyDragScale(viewHolder.itemView);
                }
                if (callback != null) callback.onDragBegin(pagePosition);
            } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                if (callback != null) callback.onDragEnd(pagePosition);
                // clearView 要等拖动动画结束才回调，先记下落点并布置兜底
                if (draggedHolder != null) {
                    pendingDropPosition = draggedHolder.getBindingAdapterPosition();
                }
                if (recyclerView != null) {
                    recyclerView.postDelayed(dropGuard, DRAG_FINISH_GUARD_MS);
                }
            }
        }

        /**
         * ★松手落在可合并目标上时，<b>不要</b> ItemTouchHelper 那段「把卡片滑回原位」的回落动画。
         * <p><b>为什么</b>（这是「松手后弹回原来位置再出现弹窗」的真正成因）：ACTION_UP 时框架
         * 并不会立刻回调 {@link #clearView}，而是先起一个 {@code RecoverAnimation} 把 translation
         * 从手指处插值回 0（默认 {@code itemAnimator.getMoveDuration()} = 250ms，没有动画器时
         * 200ms），<b>动画结束</b>才 clearView → 那时才轮到我们弹「新建分组」。所以不管收尾动画
         * 怎么写，用户先看到的永远是「卡片滑回原格」这 200 多毫秒，然后才弹窗。</p>
         * <p>落点不是合并目标时（纯换位）保留框架的回落动画：那一段是「滑进新格子」的手感。</p>
         */
        @Override
        public long getAnimationDuration(@NonNull RecyclerView rv, int animationType,
                                         float animateDx, float animateDy) {
            if (animationType == ItemTouchHelper.ANIMATION_TYPE_DRAG
                    && mergeTargetAtRelease() != null) {
                return 0L;
            }
            return super.getAnimationDuration(rv, animationType, animateDx, animateDy);
        }

        /** 松手那一刻要并进去的目标键（已确认的 hoverKey 优先，其次手指仍压着的候选）。 */
        private String mergeTargetAtRelease() {
            return (hoverKey != null) ? hoverKey : mergeCandidateKey;
        }

        @Override
        public void clearView(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder viewHolder) {
            super.clearView(rv, viewHolder);
            int finalPosition = (viewHolder != null)
                    ? viewHolder.getBindingAdapterPosition() : RecyclerView.NO_POSITION;
            finishDrag(rv, finalPosition);
        }

        /**
         * 「两本重合」收尾动画的素材：手里那张卡的截图 + 它此刻的视觉矩形 + 目标卡的矩形。
         * <p>★必须在 {@code restoreDragAppearance()} <b>之前</b>调用 —— 那一步会把跟手位移
         * （translationX/Y）与 80% 缩放复位，之后就再也算不出「用户看到的那张卡在哪」。</p>
         * <p>坐标系一律用 RecyclerView 的局部坐标系：拖动落点判定用的也是这一套，换算只需加法。</p>
         */
        /** 落点是不是「分组」（分组是容器，压上就是移入，不需要弹窗确认）。 */
        private boolean isGroupKey(String key) {
            return key != null && key.startsWith(ComicAdapter.KEY_PREFIX_GROUP);
        }

        /**
         * 弹窗等待期备料：记住「洞里那张卡」的样子与位置。
         * <p>确认建组后 {@link #playLanding} 用这份素材把卡从空位收进新分组卡；
         * 用户取消则 {@link #discardLandingSource} 回收。</p>
         */
        private void captureLandingSource(RecyclerView rv, String targetKey) {
            discardLandingSource();
            if (rv == null || draggedHolder == null || targetKey == null) return;
            View v = draggedHolder.itemView;
            if (v == null || v.getWidth() <= 0 || v.getHeight() <= 0) return;
            landingShot = snapshotItemView(v);
            if (landingShot == null) return;
            // ★起点取「布局矩形」= 空位所在的那一格（此时框架已把 translation 复位），
            // 不能取跟手时的视觉矩形 —— 那个位置就压在目标卡上，确认后的动画又会变成
            // 「from≈to 只缩不飞」。从空位飞进新分组卡才有「收进去」的真实位移。
            landingFrom.set(v.getLeft(), v.getTop(), v.getRight(), v.getBottom());
            landingTargetKey = targetKey;
        }

        private void discardLandingSource() {
            if (landingShot != null && !landingShot.isRecycled()) landingShot.recycle();
            landingShot = null;
            landingTargetKey = null;
            landingFrom.setEmpty();
        }

        private boolean hasLandingSource() {
            return landingShot != null && !landingShot.isRecycled()
                    && recyclerView != null && landingTargetKey != null;
        }

        /**
         * 建组确认之后播「收进分组」：从空位那张卡的位置收进新分组卡（真实位移 + 缩到
         * {@link #MERGE_SHRINK_TO} 再化掉），落地时分组卡脉冲一下 —— 与「拖进已有分组」
         * 完全同一套收尾动画，所以确认之后不会是「卡片凭空变成分组卡」。
         * <p>刚刷新完列表时分组卡可能还没绑定出来 → 按帧重试几次（约 130ms 上限）。</p>
         */
        private void playLanding(String groupKey, int attempt) {
            if (!hasLandingSource()) {
                discardLandingSource();
                return;
            }
            ComicAdapter adapter = adapterOf(recyclerView);
            if (adapter == null) {
                discardLandingSource();
                return;
            }
            int pos = adapter.indexOfDragKey(groupKey);
            RecyclerView.ViewHolder h = (pos >= 0)
                    ? recyclerView.findViewHolderForAdapterPosition(pos) : null;
            if (h == null || h.itemView == null) {
                if (attempt < 8) {
                    final int next = attempt + 1;
                    recyclerView.post(() -> playLanding(groupKey, next));
                } else {
                    discardLandingSource();
                }
                return;
            }
            View tv = h.itemView;
            final Rect to = new Rect(tv.getLeft(), tv.getTop(), tv.getRight(), tv.getBottom());
            final Bitmap shot = landingShot;
            landingShot = null;            // 所有权交给动画，由它在结束时回收
            landingTargetKey = null;
            // dragView = null：这次没有「原卡」需要藏，纯覆盖层动画
            new MergeCollapse(recyclerView, null, shot, new Rect(landingFrom), to,
                    groupKey, false, true).start();
        }

        private MergeCollapse buildMergeCollapse(RecyclerView rv, String targetKey,
                                                 boolean restoreAlpha, boolean pulseOnEnd) {
            if (rv == null || draggedHolder == null || targetKey == null) return null;
            final View dragView = draggedHolder.itemView;
            if (dragView == null || dragView.getWidth() <= 0 || dragView.getHeight() <= 0) return null;
            ComicAdapter adapter = adapterOf(rv);
            if (adapter == null) return null;
            Bitmap shot = snapshotItemView(dragView);
            if (shot == null) return null;
            // ★目标那一条的 View：先按适配器下标找；取不到（列表刚动过 / 位置映射失效）就退回到
            // 「手指此刻压着的那一格」—— 那正是用户要放进去的那张，收尾动画必须飞向它。
            View targetView = null;
            final int targetPos = adapter.indexOfDragKey(targetKey);
            if (targetPos >= 0) {
                RecyclerView.ViewHolder targetHolder = rv.findViewHolderForAdapterPosition(targetPos);
                if (targetHolder != null) targetView = targetHolder.itemView;
            }
            if (targetView == null) targetView = resolveTargetCell(rv, fingerX, fingerY, dragView);
            if (targetView == null) return null;
            // ★起点用逐帧缓存的视觉矩形，**不能**在这里读 getTranslationX：clearView 之前框架
            // 已经把 translation 复位成 0，算出来的就是「原格」。
            final Rect from = dragVisualRectValid
                    ? new Rect(dragVisualRect)
                    : new Rect(dragView.getLeft(), dragView.getTop(),
                            dragView.getRight(), dragView.getBottom());
            final Rect to = new Rect(targetView.getLeft(), targetView.getTop(),
                    targetView.getRight(), targetView.getBottom());
            return new MergeCollapse(rv, dragView, shot, from, to, targetKey,
                    restoreAlpha, pulseOnEnd);
        }

        /**
         * 松手即合并的「两本重合」动画：把手里那张卡按它<b>当前的视觉位置</b>画到 RecyclerView 的
         * <b>覆盖层</b>上，然后平移到目标卡、缩到与目标卡同样大小，最后化掉 —— 观感就是两张卡合到一起。
         * <p><b>为什么用覆盖层</b>（{@code ViewOverlay}）而不是往父容器里加一个 View：覆盖层不参与
         * 测量与布局（不会挤压网格、不会被 LinearLayout / FrameLayout 之类重排），坐标系还正好是
         * RecyclerView 的局部坐标；而且它挂在 RecyclerView 上，宿主随后刷新列表也不会把它冲掉。</p>
         * <p>原卡在动画期间 {@code alpha=0}：它已经被 restore 复位到布局位置，不藏就会在别处闪一下；
         * 动画结束再复原（列表这时早已重排，那张卡已不在原位）。</p>
         */
        private final class MergeCollapse {
            private final RecyclerView rv;
            private final View dragView;
            private final Bitmap shot;
            private final Rect from;
            private final Rect to;
            private final String targetKey;
            // 动画结束时是否把「原卡」的透明度复原。
            // ★弹窗等待期为 false：那张卡要一直透明占位（把空位留着），复原就会让洞显形。
            private final boolean restoreAlpha;
            // 落地时是否让目标卡脉冲一下（「接住了」的反馈）。
            // ★弹窗还在等用户输入名字时不能脉冲 —— 那会让人以为已经合并完了。
            private final boolean pulseOnEnd;

            MergeCollapse(RecyclerView rv, View dragView, Bitmap shot, Rect from, Rect to,
                          String targetKey, boolean restoreAlpha, boolean pulseOnEnd) {
                this.rv = rv;
                this.dragView = dragView;
                this.shot = shot;
                this.from = from;
                this.to = to;
                this.targetKey = targetKey;
                this.restoreAlpha = restoreAlpha;
                this.pulseOnEnd = pulseOnEnd;
            }

            /**
             * 重排之后校正终点矩形。
             * <p><b>为什么需要</b>：合并收尾时这一批会被移出列表（见 {@code releaseStackDrag} 的
             * keepHidden 分支），后面的条目整体前移 —— 目标卡的位置随之变化。动画是按「当时算出来的
             * 矩形」飞的，不校正就会落到旁边一格去。刷新在通知之后的两帧执行（那一帧布局才完成），
             * 动画只跑了开头一小段，插值转向看不出来。</p>
             */
            private void resyncTarget() {
                if (rv == null || targetKey == null || shot == null || shot.isRecycled()) return;
                ComicAdapter adapter = adapterOf(rv);
                if (adapter == null) return;
                int pos = adapter.indexOfDragKey(targetKey);
                if (pos < 0) return;
                RecyclerView.ViewHolder h = rv.findViewHolderForAdapterPosition(pos);
                if (h == null || h.itemView == null) return;
                View tv = h.itemView;
                to.set(tv.getLeft(), tv.getTop(), tv.getRight(), tv.getBottom());
            }

            void start() {
                if (rv == null || shot == null || shot.isRecycled()) {
                    recycle();
                    return;
                }
                final Ghost ghost = new Ghost();
                ghost.setBounds(0, 0, rv.getWidth(), rv.getHeight());
                rv.getOverlay().add(ghost);
                if (dragView != null) dragView.setAlpha(0f);
                ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
                anim.setDuration(MERGE_COLLAPSE_MS);
                // ★先停顿再动：progress 停在 0，替身原地不动 = 用户看到「卡在手上一顿」，
                // 之后才开始收缩钻入。没有这段停顿，松手瞬间就像被硬切掉。
                anim.setStartDelay(MERGE_COLLAPSE_DELAY_MS);
                anim.setInterpolator(new DecelerateInterpolator(1.6f));
                anim.addUpdateListener(a -> {
                    ghost.progress = (Float) a.getAnimatedValue();
                    rv.invalidate();
                });
                anim.addListener(new AnimatorListenerAdapter() {
                    private boolean ended;

                    @Override
                    public void onAnimationEnd(Animator a) {
                        if (ended) return;
                        ended = true;
                        rv.getOverlay().remove(ghost);
                        rv.invalidate();
                        // 原卡复原：它可能已被 RecyclerView 复用给别的条目，不能把 alpha 留在 0
                        // ★弹窗等待期例外（restoreAlpha=false）：保持透明占位，洞不能显形
                        if (dragView != null && restoreAlpha) dragView.setAlpha(1f);
                        recycle();
                        // 「吸入」反馈：目标卡轻轻放大再回弹，一眼看出这批进了它
                        if (pulseOnEnd) pulseTarget();
                    }
                });
                anim.start();
                // ★原卡只藏一帧：下面的 setDragHiddenKeys 通知一到，它就（连同整批）被移出列表了，
                // 之后这个 ViewHolder 会被复用给别的条目 —— 必须马上把 alpha 复原，否则别的漫画
                // 会跟着透明。
                rv.post(() -> {
                    if (dragView != null && restoreAlpha) dragView.setAlpha(1f);
                });
                // 列表重排（这一批被移出）会改变目标卡的位置 → 下一帧布局完成后校正一次终点
                rv.post(() -> rv.post(this::resyncTarget));
            }

            private void recycle() {
                if (shot != null && !shot.isRecycled()) shot.recycle();
            }

            /**
             * 目标卡的「吸入」脉冲：合并动画落地时放大一点再回弹（正弦包络，260ms）。
             * <p>只在动画结束时跑一次；目标可能已被复用 / 滚出屏幕，取不到就跳过。
             * 结束时必须把 scale 复位到 1 —— ViewHolder 会被复用给别的条目。</p>
             */
            private void pulseTarget() {
                if (rv == null || targetKey == null) return;
                ComicAdapter adapter = adapterOf(rv);
                if (adapter == null) return;
                int pos = adapter.indexOfDragKey(targetKey);
                if (pos < 0) return;
                RecyclerView.ViewHolder h = rv.findViewHolderForAdapterPosition(pos);
                if (h == null || h.itemView == null) return;
                final View tv = h.itemView;
                ValueAnimator pulse = ValueAnimator.ofFloat(0f, 1f);
                pulse.setDuration(MERGE_PULSE_MS);
                pulse.addUpdateListener(a -> {
                    float p = (Float) a.getAnimatedValue();
                    float s = 1f + MERGE_PULSE_SCALE * (float) Math.sin(Math.PI * p);
                    tv.setScaleX(s);
                    tv.setScaleY(s);
                });
                pulse.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator a) {
                        tv.setScaleX(1f);
                        tv.setScaleY(1f);
                    }
                });
                pulse.start();
            }

            /** 覆盖层里的「替身」：按进度把截图从起点矩形插值到终点矩形，后半段渐隐。 */
            private final class Ghost extends Drawable {
                private final Rect dst = new Rect();
                private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
                /** 目标位置的「接收波纹」（强调色光晕）：画在同一张覆盖层上，不依赖目标 View */
                private final android.graphics.RectF glowRect = new android.graphics.RectF();
                private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
                private float glowRadius;
                private float glowStroke;
                private boolean glowReady;
                float progress;

                @Override
                public void setAlpha(int alpha) {
                    paint.setAlpha(alpha);
                }

                @Override
                public void setColorFilter(ColorFilter cf) {
                    // 不需要
                }

                @Override
                public int getOpacity() {
                    return PixelFormat.TRANSLUCENT;
                }

                @Override
                public void draw(@NonNull Canvas canvas) {
                    if (shot == null || shot.isRecycled()) return;
                    final float p = progress;
                    // ① 前 55%：从手指处「归位」到目标卡 —— 位置与尺寸都插到目标矩形（easeOut）。
                    final float place = Math.min(1f, p / 0.55f);
                    final float ease = 1f - (1f - place) * (1f - place);
                    float l = from.left + (to.left - from.left) * ease;
                    float t = from.top + (to.top - from.top) * ease;
                    float w = from.width() + (to.width() - from.width()) * ease;
                    float h = from.height() + (to.height() - from.height()) * ease;
                    // ② 后 45%：绕目标中心继续收缩到 MERGE_SHRINK_TO —— 这才是「放进分组」的那一下。
                    //    ★必须做这一步：拖到目标上松手时 from 与 to 本来就几乎重合（手指就压在那格上），
                    //    只靠淡出的话用户看到的就是「卡片忽然没了」（反馈里的「硬生生没有变化」）。
                    final float shrink = (p <= 0.55f) ? 1f
                            : 1f - (1f - MERGE_SHRINK_TO) * ((p - 0.55f) / 0.45f);
                    final float ccx = l + w / 2f;
                    final float ccy = t + h / 2f;
                    w *= shrink;
                    h *= shrink;
                    l = ccx - w / 2f;
                    t = ccy - h / 2f;
                    dst.set(Math.round(l), Math.round(t), Math.round(l + w), Math.round(t + h));
                    // ③ 透明度：前 72% 不透明（先让用户看清它在缩），之后淡出 —— 别从第一帧就开始淡，
                    //    否则「缩小」这个主要的视觉变化量会被冲淡。
                    //    ★原来是 0.65，实机上「看不清在缩」有一半是这个造成的：p=0.65 时尺寸还有 85%，
                    //    从那时起就一路半透明，等于缩小过程的一半是虚的。推到 0.72（尺寸约 75%）才开始淡。
                    final float fade = (p <= 0.72f) ? 1f : 1f - (p - 0.72f) / 0.28f;
                    paint.setAlpha((int) (255 * Math.max(0f, Math.min(1f, fade))));
                    canvas.drawBitmap(shot, null, dst, paint);
                    // ④ 目标位置扩散一圈强调色光晕 = 「收下这批」的反馈。
                    //    画在 RecyclerView 的覆盖层上而不是目标 View 的 overlay 上：这次收尾之后列表
                    //    马上刷新，目标 ViewHolder 会被复用，挂在它身上的东西会跟着跑到别的条目上。
                    if (p > 0.3f) {
                        if (!glowReady) {
                            glowReady = true;
                            glowRadius = dp(12);
                            glowStroke = dp(2);
                        }
                        final float g = Math.min(1f, (p - 0.3f) / 0.7f);
                        final float gw = to.width() * (1f + 0.18f * g);
                        final float gh = to.height() * (1f + 0.18f * g);
                        final float gcx = to.left + to.width() / 2f;
                        final float gcy = to.top + to.height() / 2f;
                        glowRect.set(gcx - gw / 2f, gcy - gh / 2f,
                                gcx + gw / 2f, gcy + gh / 2f);
                        glow.setColor(DRAG_HIGHLIGHT_FILL);
                        glow.setStyle(Paint.Style.FILL);
                        canvas.drawRoundRect(glowRect, glowRadius, glowRadius, glow);
                        glow.setColor(DRAG_HIGHLIGHT_STROKE);
                        glow.setStyle(Paint.Style.STROKE);
                        glow.setStrokeWidth(glowStroke);
                        glow.setAlpha((int) (150 * (1f - g)));
                        canvas.drawRoundRect(glowRect, glowRadius, glowRadius, glow);
                    }
                }
            }
        }

        /**
         * 无条件还原被拖条目在拖动期间套上的一层临时样式：长按绿底、抬升阴影、80% 缩小、合并高亮。
         * <p>由 {@link #finishDrag} 在最前面调用（先于任何早退分支），因此任何结束路径
         * ——包括「拖动根本没起来」「被提前打断」——都不会把样式留在条目上。</p>
         * <p>还原必须同步做完，不能指望之后的 notifyDataSetChanged 重绑：重绑不会重置
         * scale，而且 RecyclerView 会复用 ViewHolder，漏还原会带到下一次拖动。</p>
         */
        private void restoreDragAppearance() {
            RecyclerView.ViewHolder holder = draggedHolder;
            View v = (holder != null) ? holder.itemView : null;
            if (v != null) {
                if (elevationApplied) v.setElevation(originalElevation);
                if (backgroundApplied) v.setBackground(originalBackground);
                // 缩放必须无条件复位：即使 dragScaleApplied 因异常路径没置上，
                // 对一个正在显示的条目设回 1 是幂等且无害的。
                v.setScaleX(1f);
                v.setScaleY(1f);
                // ★位移也必须复位：ItemTouchHelper 拖动期间逐帧写
                // setTranslationX/Y，而本方法（兜底守护路径）不一定经过它的 clearView 复位 ——
                // 漏掉就会把翻译量留在条目上，被 RecyclerView 复用到别的漫画。
                v.setTranslationX(0f);
                v.setTranslationY(0f);
                // ★拖动期间为了让下面那张卡透出来压过一层透明度 → 必须复位，否则 ViewHolder
                // 复用给别的条目时还是半透明。两个例外：keepHidden（合并收尾，复原交给
                // MergeCollapse）与 holdGap（弹窗等待期，这张卡要保持透明把空位留着）。
                if (!keepStackHiddenOnRelease && !holdGapOnRelease) v.setAlpha(1f);
            }
            // ★整批拖动期间被隐去的条目要恢复显示 + 回收旋转底图（它们不是 draggedHolder，上面管不到）
            releaseStackDrag();
            elevationApplied = false;
            backgroundApplied = false;
            originalBackground = null;
            dragScaleApplied = false;
            clearHighlight();
        }

        /**
         * 拖动收尾（只执行一次：clearView 正常回调走这里，兜底守护也走这里）。
         * finalPosition 为落点槽位；targetKey 非空表示「停在某个条目上面」松手。
         */
        private void finishDrag(RecyclerView rv, int finalPosition) {
            // ★「整批拖动」的标记要在 restoreDragAppearance 之前取值：它会把 stackDrag 复位，
            // 之后再读就恒为 false（下面「不做落点对齐搬位」的判断会因此失效）。
            final boolean wasStackDrag = stackDrag;
            // ★落点格必须用与「逐帧落点提示框」完全相同的判定（resolveTargetCell）现算一格：
            // 提示框画在哪一格，松手就该换到哪一格。只认指尖（cellIndexAt）会出现
            // 「框在 A 格、结果换到 B 格」—— 尤其指尖压在格间缝隙 / 压在自己那一格时。
            // 必须在 restoreDragAppearance 之前算：那一步会把 draggedHolder 清掉。
            int dropCellPos = RecyclerView.NO_POSITION;
            if (!wasStackDrag && rv != null && draggedHolder != null) {
                View dropCell = resolveTargetCell(rv, fingerX, fingerY, draggedHolder.itemView);
                // resolveTargetCell 可能返回 null（手指已经拖出列表很远）→ 不能直接喂给
                // getChildAdapterPosition，那里面会 NPE
                if (dropCell != null) dropCellPos = rv.getChildAdapterPosition(dropCell);
            }
            final int resolvedDropPos = dropCellPos;
            // ★整批的成员键必须在 restoreDragAppearance 之前快照：它内部的 releaseStackDrag 会把
            // stackKeys 清空，之后再读就没了（松手时要把这一批连续排在一起，而不是各回原位）。
            final List<String> batchKeys = wasStackDrag ? new ArrayList<>(stackKeys) : null;
            // ★落点目标必须在还原样式**之前**算出来：合并要在这一帧就「飞过去重合」，而
            // restoreDragAppearance 会把跟手位移 / 80% 缩放复位 —— 之后就算不出用户看到的那张卡在哪。
            // 落点目标：优先用「已确认（停够时间、已高亮）」的目标；没有则退回「此刻手指仍压在
            // 目标中部」的候选，保证「移过去立刻松手」也能触发分组。两者的组合关系都由宿主
            // canCombineOn 兜底把关，这里不重复判断。
            // ★整批与单本一致：优先用「已确认（出高亮）」的目标，没有就退回「松手时手指仍压着」的候选
            String resolvedTarget = hoverKey;
            if (resolvedTarget == null) resolvedTarget = mergeCandidateKey;
            final String target = resolvedTarget;
            // ★落点是「另一本书」（不是分组）时，松手只是弹「新建分组」输入框，用户确认后才真合并。
            //   这段等待期要保留空位（见 holdGapOnRelease）：条目留在原位、只是看不见。
            final boolean promptPending = (target != null) && !isGroupKey(target);
            // 合并收尾动画素材（截图 + 起终点矩形）。抓不到就退化成原来的直接收尾。
            // restoreAlpha：弹窗等待期这张卡是「故意透明占位」的，动画结束绝不能复原，否则洞会显形。
            final MergeCollapse collapse = (target != null && rv != null)
                    ? buildMergeCollapse(rv, target, !promptPending, !promptPending) : null;
            // ★松手即合并：这一批（含被拖的那张）这一帧不许放回列表 —— 否则就是
            // 「先弹回原位，再弹窗」。见 releaseStackDrag 的 keepHidden 分支。
            // ★只要落点是可合并目标就藏 —— **不依赖收尾动画能否建成**（截图失败 / 目标取不到时
            // 动画会退化成 null，但「不许弹回原位」这条必须无条件成立）。
            keepStackHiddenOnRelease = (target != null) && !promptPending;
            holdGapOnRelease = promptPending;
            // 弹窗等待期另存一份「洞里那张」的快照：确认建组后从这里收进新分组卡
            // （否则确认之后卡片就是凭空变成分组卡，用户要的「和移动一样的动画」就没了）。
            if (promptPending) captureLandingSource(rv, target);
            // ★合并收尾 / 弹窗等待：先藏卡再复位位移，否则会闪一帧「弹回原位」。
            final View alphaHost = ((keepStackHiddenOnRelease || promptPending) && draggedHolder != null)
                    ? draggedHolder.itemView : null;
            if (alphaHost != null) alphaHost.setAlpha(0f);
            // ★无条件还原拖动期间的样式（绿底 / 抬升 / 缩放 / 合并高亮），必须排在下面那句早退
            // **之前**：draggedKey 为空时直接 return，若还原写在后面，条目就会永久留在缩放状态 ——
            // 而 RecyclerView 还会复用这个 ViewHolder，会一路带到下一次拖动、甚至带到别的漫画上。
            restoreDragAppearance();
            keepStackHiddenOnRelease = false;
            holdGapOnRelease = false;
            // 样式复位之后再起动画：原卡这时已回到布局位置（且马上会被隐藏），由覆盖层上的
            // 「替身」从手指处飞向目标卡，两张叠到一起后化掉。
            if (collapse != null) collapse.start();
            // 没有收尾动画可播时也要把 alpha 复原：ViewHolder 会被回收复用，留在 0 会让之后
            // 某张卡凭空透明。双 post 是等「这一批被移出列表」的布局跑完，否则会在原格闪一帧。
            // ★promptPending 时不能复原：那张卡要一直透明占位（空位留着），
            // 复原就会在弹窗出现的同时把洞填上 —— 正是用户说的「瞬间合并」。
            if (collapse == null && alphaHost != null && rv != null && !promptPending) {
                final View alphaView = alphaHost;
                rv.post(new Runnable() {
                    @Override
                    public void run() {
                        rv.post(new Runnable() {
                            @Override
                            public void run() {
                                alphaView.setAlpha(1f);
                            }
                        });
                    }
                });
            }
            if (draggedKey == null) return; // 已经收尾过
            ComicAdapter adapter = adapterOf(rv);
            final String key = draggedKey;
            // 手指此刻压着的那一条（可能已压到左右两侧 → 只换位不合并）
            final String overKey = hoveredKey;
            final boolean wasMoved = moved;
            // ★必须在下面那批复位**之前**取值：复位会把 moved/swapped 清掉，
            // 之后再用就读到恒为 false（曾因此让「顺序没变」的判断恒成立、换位永不落盘）。
            final boolean wasSwapped = swapped;
            // 先复位自身状态：回调里可能立刻刷新数据（会重绑 ViewHolder）
            draggedHolder = null;
            draggedKey = null;
            moved = false;
            swapped = false;
            hoverKey = null;
            pendingHoverKey = null;
            hoveredKey = null;
            mergeCandidateKey = null;
            // 边缘驻留状态必须一起清：它挂着 postDelayed，留着会让下一次拖动的第一帧就「已就绪」。
            cancelSideDwell();
            pendingDropPosition = RecyclerView.NO_POSITION;
            armingKey = null;
            pendingDragKey = null;
            touchEnded = false;
            if (rv != null) {
                rv.removeCallbacks(hoverRunnable);
                rv.removeCallbacks(dropGuard);
                rv.removeCallbacks(armDragRunnable);
            }
            if (adapter == null) return;
            if (!wasMoved) {
                // 长按之后一次都没移动 → 这就是原来的「长按」手势，交回去执行原有行为
                adapter.endDragOrder();
                android.util.Log.i("BookShelfDrag", "松手: 未移动 → 长按回落 key=" + key);
                if (callback != null) callback.onDragLongPressNoMove(pagePosition, key);
                return;
            }
            if (finalPosition == RecyclerView.NO_POSITION || callback == null) {
                // 合并收尾动画可能已经起播（keepHidden 分支已经把这批移出列表）→ 这里必须还原，
                // 否则它们永久不显示。post 到下一帧：clearView 内部同步 notify 是已知反模式。
                final ComicAdapter fallbackAdapter = adapter;
                if (rv != null) rv.post(() -> fallbackAdapter.setDragHiddenKeys(null));
                adapter.endDragOrder();
                return;
            }
            // 落点槽位 = **手指松手时所在的那一格**，而不是「被拖条目此刻的布局位置」：
            // 手指那一格才是用户真正指着的位置，取不到格子（手指落在卡片间距里 / 已脱离列表）
            // 才回落到布局位置。
            // 拖动中的换位是实时的（onMove 里 moveInDragOrder + notifyItemMoved），所以多数情况下
            // 落点格本来就等于被拖条目的布局位置，**不需要再改顺序**；下面只处理兜底的对齐（见 realignFrom）。
            int fingerSlot = (resolvedDropPos != RecyclerView.NO_POSITION)
                    ? resolvedDropPos : cellIndexAt(rv, fingerX, fingerY);
            final int dropSlotFinal = (fingerSlot != RecyclerView.NO_POSITION)
                    ? fingerSlot : finalPosition;
            // ★整批拖动：这一批要连续排在一起，先把落点两侧邻居的排序键取出来。
            // 必须**此刻**取 —— 下面 post 到下一帧时 releaseStackDrag 已经把剔除的条目放回来了，
            // 那会儿的列表下标与用户看到的落点不再对应。
            final BatchDrop batchDrop = (batchKeys != null && target == null && !batchKeys.isEmpty())
                    ? buildBatchDrop(dropSlotFinal, key, batchKeys, adapter) : null;
            // ★若落点格不是被拖条目**当前**的布局位置，说明这整段拖动里它一次都没被换位过
            // （悬停在可组合目标上时是刻意不换位的）。这时必须把数据也搬到落点格对齐，
            // 否则宿主的 computeDropSortTime 会按「它还留在旧位置」去挑左右邻居，
            // 落点会整整差一格。
            // 搬运放在下面的 post 里做：在 clearView 内部同步 notifyItemMoved 是已知反模式
            // （原因见下方关于「拖动后单击无法取消选中」的那段说明）。
            // ★「手指挪开过」不等于「顺序变了」：既没换过位、落点又还在自己那一格时，
            // 这次拖动没有改变任何顺序 —— 直接解冻收工。绝不能照常报给宿主：
            // 宿主会为落点写一个新的排序时间（漫画 = lastReadTime），而那是要落盘的，
            // 会把一本没读过的漫画的时间改掉，它可能因此挤进首页「继续阅读」。
            // ★另外：宿主明确说了「这种排序下拖动不允许改序」（isDragReorderEnabled=false）时，
            // 只要没有合并目标，这次拖动就绝不能改动任何顺序 —— 一律走这条早退。
            final boolean reorderEnabled = (callback != null) && callback.isDragReorderEnabled();
            // ★整批拖动例外：即使落点就是自己那一格、一次都没换过位，也必须把这一批重新排成
            // 连续的一段（其余成员已经不在原位了），所以不能走这条早退。
            if (target == null && (!reorderEnabled
                    || (!wasStackDrag && !wasSwapped && dropSlotFinal == finalPosition))) {
                adapter.endDragOrder();
                android.util.Log.i("BookShelfDrag", "松手: 顺序未变（无合并目标且不允许/未发生换位）→ 仅解冻");
                return;
            }
            // ★整批拖动时不做「落点对齐搬位」：这一批是「整批移入分组 / 整批建成新组」的语义，
            // 本来就不改这批的排列顺序，硬搬只会把顺序搬乱。
            final int realignFrom = (target == null && !wasStackDrag && reorderEnabled
                    && dropSlotFinal != finalPosition
                    && adapter.isDragOrderActive()) ? finalPosition : RecyclerView.NO_POSITION;
            android.util.Log.i("BookShelfDrag", "松手: overKey=" + overKey + " target=" + target
                    + " dropSlot=" + dropSlotFinal + " dragKey=" + key);
            // ★落点数据刷新（onDragDrop → refreshAfterDrag → notifyDataSetChanged）必须延后到
            // clearView 返回之后的下一帧再执行。在 clearView 内部同步 notify 是已知反模式：
            // 框架仍在消化拖动结束的布局/动画过渡，此刻刷新会让落点 ViewHolder 用陈旧/瞬态身份重绑，
            // 表现为「拖动后单击无法取消选中、标题一直显示已选择 1 项」（只有退出多选重进才行）。
            // post 到下一帧可让本次布局/动画彻底落定后再统一刷新，彻底规避该竞态。
            final int dropPage = pagePosition;
            final String dropKey = key;
            final String dropTarget = target;
            if (rv != null) {
                rv.post(() -> {
                    if (realignFrom != RecyclerView.NO_POSITION) {
                        adapter.moveInDragOrder(realignFrom, dropSlotFinal);
                    }
                    if (batchDrop != null) {
                        if (callback != null) callback.onDragBatchDrop(batchDrop);
                    } else if (callback != null) {
                        callback.onDragDrop(dropPage, dropSlotFinal, dropKey, dropTarget);
                    }
                });
            } else {
                // 没有 RecyclerView 兜底：直接同步执行（异常情况，行为不变）
                if (realignFrom != RecyclerView.NO_POSITION) {
                    adapter.moveInDragOrder(realignFrom, dropSlotFinal);
                }
                if (batchDrop != null) {
                    if (callback != null) callback.onDragBatchDrop(batchDrop);
                } else {
                    callback.onDragDrop(pagePosition, dropSlotFinal, key, target);
                }
            }
        }

        /**
         * 组装整批落点的上下文：落点两侧邻居的排序键。
         * <p>扫法与宿主 {@code computeDropSortTime} 同口径（同收藏状态、跳过被拖的那一条）：
         * 下标 &lt; 落点的最后一个 = 前邻居，下标 ≥ 落点的第一个 = 后邻居。这样整批算出来的
         * 排序键正好落在两者之间，稳定排序后就是「连续插在落点」。</p>
         */
        private BatchDrop buildBatchDrop(int dropSlot, String dragKey, List<String> keys,
                                         ComicAdapter adapter) {
            BatchDrop drop = new BatchDrop();
            drop.pagePosition = pagePosition;
            drop.dropSlot = dropSlot;
            drop.draggedKey = dragKey;
            drop.keys.addAll(keys);
            if (adapter == null) return drop;
            final int count = adapter.getDisplayedCount();
            if (count <= 0) return drop;
            final int slot = Math.max(0, Math.min(dropSlot, count - 1));
            drop.favorite = adapter.isFavoriteAtPosition(slot);
            for (int i = 0; i < count; i++) {
                String k = adapter.getDragKeyAt(i);
                if (k == null || k.equals(dragKey)) continue;
                if (adapter.isFavoriteAtPosition(i) != drop.favorite) continue;
                long time = adapter.getSortTimeAtPosition(i);
                if (i < dropSlot) {
                    drop.prevTime = time;
                    drop.prevKey = k;
                    drop.hasPrev = true;
                } else if (!drop.hasNext) {
                    drop.nextTime = time;
                    drop.nextKey = k;
                    drop.hasNext = true;
                }
            }
            return drop;
        }

        // 旋转底图绘制用的画笔：只用来压 alpha，其它全默认
        private final Paint stackBitmapPaint = new Paint();

        private Paint stackAlphaPaint() {
            stackBitmapPaint.setAlpha((int) (255 * DRAG_ITEM_ALPHA));
            return stackBitmapPaint;
        }

        /**
         * 落点提示框：手指压着一格、松手会**换到这一格**时，给它描一圈细紫框。
         * <p>和合并预览（粗框 + 糊白）区分开，用户才知道这一次是「换位置」还是「建分组」。</p>
         * <p>和合并描边同一套机制（ViewOverlay 叠加）：不参与布局、不碰原背景，移除即还原；
         * 复用同一批 RecyclerView 的 ViewHolder 也不会串味 —— 每一帧按当前格重画。</p>
         */
        private void showSwapHint(View cell) {
            if (cell == null) {
                clearSwapHint();
                return;
            }
            if (cell == hintHost) return; // 还是同一格：已经画着了，别每帧重加
            clearSwapHint();
            final int w = cell.getWidth();
            final int h = cell.getHeight();
            if (w <= 0 || h <= 0) return;
            GradientDrawable frame = new GradientDrawable();
            frame.setColor(0x00000000);
            frame.setStroke(dp(2), SWAP_HINT_STROKE);
            frame.setCornerRadius(dp(12));
            InsetDrawable mark = new InsetDrawable(frame, dp(2));
            mark.setBounds(0, 0, w, h);
            cell.getOverlay().add(mark);
            hintHost = cell;
            hintMark = mark;
        }

        private void clearSwapHint() {
            if (hintHost != null && hintMark != null) hintHost.getOverlay().remove(hintMark);
            hintHost = null;
            hintMark = null;
        }

        /**
         * 逐帧刷新「手指此刻压在谁身上 / 有没有对准它（压在它的中部、没压到左右两侧窄带）」（由 onChildDraw 每帧调用）。
         * <p><b>判定基准 = 手指此刻的绝对位置落在哪一格，以及那一格里当前摆着的是谁</b>。
         * 换算：{@code 被拖卡片的布局位置 + 跟手位移(dX/dY) + 抓取偏移(grabX/grabY)} ——
         * 三者同属 RecyclerView 局部坐标系，可直接相加（推导见 onChildDraw 的注释）。
         * 再拿它去命中当前布局里的那一格 child，用 child 的适配器下标取键。</p>
         *
         * <p>★<b>为什么必须「按当前排列现算」</b>（2026-10-09 实机修）：
         * 早先的写法是「拿 onMove 里刚被挤走的那一条当落点」，而实时换位是把被拖条目搬到
         * <b>手指那一格</b>、被挤走的条目落到<b>被拖条目的旧格</b> —— 那个键代表的位置永远
         * 比手指慢一整格。表现就是用户报的：「移到另一张图上没分组效果，得拖到那张图原来的
         * （已经空出来的）位置才认」。改成按手指现算后，落点恒等于手指压着的那一条。</p>
         *
         * <p>「对准」的判据：手指进到了它这一格、且<b>还没被确认要排序</b>
         * （{@link #pressedOnCellSide} + {@link #isSideReorderReady}）——
         * 中部一律算对准；压在左右窄带（各占格宽 {@link #cellSideZone()} ≈22%）里要
         * <b>待够 {@link #SIDE_DWELL_MS} 才算「推过去」</b>，在那之前仍然算对准（合并区），
         * 这就是「到边上先等一下，滑回中部就分组，一直留在边上才转成移动排序」。
         * <b>纵向不参与判定</b>，所以跨行时手指落在目标行的任何高度都算对准。
         * 目标是分组时整格都算对准。
         * 此时那一格的主人糊白发亮，松手即执行分组 —— 两本漫画 → 新建分组，
         * 漫画 + 分组 → 移入分组。</p>
         *
         * <p>目标键没换时<b>不重置</b>已累计的停留计时（否则手指微动就会让计时无限重来、
         * 永远等不到高亮）；一旦手指离开它那一格、或窄带里待够确认排序，立刻收掉合并样式。</p>
         */
        private void refreshHoverState(float dX, float dY) {
            if (recyclerView == null || draggedKey == null) return;
            View self = (draggedHolder != null) ? draggedHolder.itemView : null;
            if (self == null) return;
            final int w = self.getWidth();
            final int h = self.getHeight();
            if (w <= 0 || h <= 0) return; // 尺寸还没量出来

            // 手指的绝对位置（RecyclerView 局部系）：卡片布局位置 + 跟手位移 + 抓取偏移
            fingerX = self.getLeft() + dX + grabX;
            fingerY = self.getTop() + dY + grabY;
            // ★同一帧把「手里那张此刻画在哪」存下来：松手时框架会先把 translation 清零，
            // 那时再算就只剩原格了（收尾动画会从原位起飞，看着就是弹回原位）。
            {
                final float sc = (self.getScaleX() > 0f) ? self.getScaleX() : 1f;
                final float cx = self.getLeft() + self.getTranslationX() + w / 2f;
                final float cy = self.getTop() + self.getTranslationY() + h / 2f;
                final float hw = w * sc / 2f;
                final float hh = h * sc / 2f;
                dragVisualRect.set(Math.round(cx - hw), Math.round(cy - hh),
                        Math.round(cx + hw), Math.round(cy + hh));
                dragVisualRectValid = true;
            }
            // ★「有没有真的拖动过」不能只看 onMove 有没有被调用：悬停在可组合目标上时是
            // 刻意不换位的（见 chooseDropTarget），那种情况下一整次拖动可能一次 onMove 都没有。
            // 只认 onMove 的话，松手会被误判成「长按原地没动」，这次合并就被丢掉了。
            if (!moved && (Math.abs(fingerX - downX) > dp(8) || Math.abs(fingerY - downY) > dp(8))) {
                moved = true;
            }

            String key = null;
            boolean inZone = false;
            boolean combinable = false;
            // 「阅读时间」排序下才允许换位（其它排序拖动只用于建组 / 合并）
            final boolean reorderEnabled = (callback != null) && callback.isDragReorderEnabled();
            float relX = 0f;
            float relY = 0f;
            View cell = resolveTargetCell(recyclerView, fingerX, fingerY, self);
            if (cell != null) {
                final int cw = Math.max(1, cell.getWidth());
                final int chh = Math.max(1, cell.getHeight());
                relX = (fingerX - cell.getLeft()) / cw;
                relY = (fingerY - cell.getTop()) / chh;
                ComicAdapter adapter = adapterOf(recyclerView);
                int cellPos = recyclerView.getChildAdapterPosition(cell);
                if (adapter != null && cellPos != RecyclerView.NO_POSITION) {
                    // 整批拖动时列表不重排（其余选中项只在原位留空），布局位置即视觉位置。
                    key = adapter.getDragKeyAt(cellPos);
                    // ★整批也不需要顶替：压在卡上不换位（见 chooseDropTarget），手指格里就是
                    // 这一格真正的主人。早先取「刚被挤走的那条」，目标被挤到洞里 → 高亮画在洞上。
                    // 自己那一格、以及「整叠里跟着一起走的自己人」都不算落点
                    if (key != null && (key.equals(draggedKey) || isStackMember(key))) key = null;
                }
                if (key != null) {
                    // 这一对能不能组合（规则在 MainActivity.canCombineOn：漫画→漫画 / 漫画→分组 /
                    // 分组→分组可以，**分组→漫画不行**；不可组合的一对退化为「只换位」）
                    // ★整批也要认「漫画→漫画」这一对，否则拖到另一本上建不了组。
                    combinable = callback != null
                            && callback.canCombineOn(pagePosition, draggedKey, key);
                }
            }
            // ★边缘驻留状态机就在这里推进（chooseDropTarget 里另有一次「换格时补启动」的兜底）。
            //   只有「可组合的一对」需要区分「合并」还是「排序」，所以也只有它需要等：
            //   不可组合（分组 → 漫画）传 false，顺手清掉旧状态 —— 那边立即换位，不必等。
            //   ★目标是**分组卡**时也一律传 false：分组卡整格都是合并区、永不换位（上面 chooseDropTarget
            //     就冻结了），给它算「边缘驻留」只会让「拖到分组上」白等一整段驻留期才出高亮。
            final boolean onSide = key != null && combinable && !isGroupKey(key)
                    && pressedOnCellSide(cell, fingerX, cellSideZone());
            updateSideDwell(key, onSide);
            // 「窄带里还没待够」= 用户还没表态。
            final boolean sidePending = onSide && !isSideReorderReady(key);
            if (key != null) {
                // 「对准」= 手指进了这一格、且**还没被确认要排序**（{@link #isSideReorderReady}）。
                // 压在左右窄带里只是「进候车室」：待够 SIDE_DWELL_MS 才算真要排序，在那之前
                // 它仍然是合并区 —— 高亮 / 糊白照常出、松手仍然分组。用户要的就是
                // 「到边上先别急着判移动，等一下看是不是要继续移到中间去分组，一直在边上才转排序」。
                // 判据与 chooseDropTarget 的放行条件**完全同源**（isSideReorderReady），保证
                // 「判定说能合、框架就真的不换位」以及反过来 —— 两边口径一旦不一致，就会出现
                // 「高亮着却换位 / 换位了却还高亮」。
                // ★非「阅读时间」排序下压根不换位（chooseDropTarget 恒返回 null），所以这个
                //   分界不存在了 —— 整格都算合并区，一压上去就能合。
                // ★目标是分组时 chooseDropTarget 无条件冻结换位 → 同样整格都算合并区。
                inZone = !reorderEnabled || isGroupKey(key)
                        || !isSideReorderReady(key);
            }

            // 落点兜底：只要此刻手指还压在**合并区**里（中部，或边缘还没待够 SIDE_DWELL_MS）
            // **且这一对可组合**，就立刻记下候选，不等悬停计时。
            // 否则「移过去马上松手」会因为计时没跑满而拿不到目标，落点退化成纯换位置 ——
            // 表现就是「怎么拖都触发不了分组」。悬停计时只管视觉（变淡 + 描边）的快慢。
            //
            // ★「可组合」这一条必须在这里过滤掉：否则把分组拖到漫画上时，松手会把漫画当成合并目标
            // 传下去，命中 handleDragCombine 里「分组拖到漫画不组合」的兜底分支直接 return ——
            // 结果既不合并也不换位，表现为「往一个方向拖有效、往另一个方向拖完全没反应」。
            // 过滤掉之后，这一对自然落回「只换位」分支（分组挪到那本漫画所在的位置），符合直觉。
            hoveredKey = key;
            // ★松手落地口径（对齐番茄小说）：**手指压在可组合目标的合并区就算合并**，
            // 不等悬停计时 —— 番茄就是「拖到另一本书上、一松手立刻弹新建分组」。
            // 「合并区」= 中部 + 左右窄带但还没待够 SIDE_DWELL_MS：所以「想排序却落点偏了一点、
            // 顺手就松手」不会变成误换位，而是照旧走分组（用户明确要这个方向）。
            // 反过来，一直在窄带里待够 → inZone=false、候选为空 → 松手走换位（见 isSideReorderReady）。
            // 悬停计时只剩视觉（糊白 + 描边什么时候出来），与能不能合并无关。
            mergeCandidateKey = (inZone && combinable) ? key : null;
            // ★窄带里还没待够（用户还没表态）：候选照记（松手即分组），但**一点提示都不出** ——
            //   合并预览也不能起：驻留期一到就转成排序、得立刻收掉，用户看到的是紫框糊白闪一下；
            //   换位细框更不能出（那时松手是分组，画「松手就换到这里」就是骗人）。
            //   静默等这段驻留期，滑回中部 → 合并预览立刻亮；一直留着 → 细框接管（= 排序）。
            if (sidePending) {
                if (pendingHoverKey != null || hoverKey != null) {
                    recyclerView.removeCallbacks(hoverRunnable);
                    clearHighlight();
                    hoverKey = null;
                    pendingHoverKey = null;
                }
                clearSwapHint();
                return;
            }
            // 还没进入合并态、但松手确实会换到这一格 → 描一圈细框提示「松手就换到这里」
            // ★两个来源：不可组合的一对（分组拖漫画，inZone 恒真）、以及「窄带里待够了」（inZone 已变
            //   false 但 isSideReorderReady 为真）—— 后者若不补上，确认排序的瞬间框会直接消失。
            if (mergeCandidateKey == null && reorderEnabled
                    && (inZone || isSideReorderReady(key))) {
                showSwapHint(cell);
            } else {
                clearSwapHint();
            }
            // 命中目标 / 对准状态变化时才打一行（每帧打会刷屏）。
            // ⚠️ 必须做 null 安全比较：还没跨格时 key 就是 null，
            // 直接 key.equals(...) 会在拖动第一帧必崩，异常中断 RecyclerView.onDraw，
            // 表现为「卡片变小了但拖不动」（2026-10-08 实机 FATAL）。
            String logFlag = key + "@" + inZone + "@" + combinable + "@" + isSideReorderReady(key);
            if (!logFlag.equals(lastLoggedUnder)) {
                lastLoggedUnder = logFlag;
                android.util.Log.i("BookShelfDrag", "判定: relX=" + relX + " relY=" + relY
                        + " key=" + key + " inZone=" + inZone + " combinable=" + combinable
                        + " sideReady=" + isSideReorderReady(key));
            }
            if (!inZone || !combinable) {
                // 没对准 / 没压住任何条目 / 压在自己身上 / 这一对不可组合 /
                // 窄带里已经待够（转成排序了）：立刻收掉合并样式与停留计时
                if (pendingHoverKey != null || hoverKey != null) {
                    recyclerView.removeCallbacks(hoverRunnable);
                    clearHighlight();
                    hoverKey = null;
                    pendingHoverKey = null;
                }
                // ★clearHighlight 会顺手把落点细框一起收掉 —— 「刚确认排序」这一刻必须补回来，
                //   否则「松手就换到这里」的提示会在最需要它的那一帧消失。
                if (mergeCandidateKey == null && reorderEnabled
                        && (inZone || isSideReorderReady(key))) {
                    showSwapHint(cell);
                } else {
                    clearSwapHint();
                }
                return;
            }
            if (key.equals(pendingHoverKey)) return; // 目标没换：保留已累计的计时 / 已显示的高亮
            pendingHoverKey = key;
            clearHighlight();
            hoverKey = null;
            // ★这里不补画落点细框：能走到这里的一对必然是「可组合 + inZone」= 合并态，
            //   提示归合并预览（紫框 + 糊白）负责；细框只在「松手真会换位」时出现
            //   （不可组合的一对，或窄带里已经待够见 isSideReorderReady）。
            //   早先这里无条件补画，结果每个新目标都会先闪一圈「松手换到这里」，再被紫框盖掉。
            recyclerView.removeCallbacks(hoverRunnable);
            recyclerView.postDelayed(hoverRunnable,
                    stackDrag ? STACK_HOVER_DELAY_MS : DRAG_HOVER_DELAY_MS);
        }

        // 合并预览：被拖项用「虚线紫框」、落点目标用「实线加粗紫框 + 糊白封面」，
        // 一眼可辨「这一对即将并成一组」。先糊封面再描边，保证紫框压在最上层不被遮住。
        private void applyHighlight() {
            clearHighlight();
            ComicAdapter adapter = adapterOf(recyclerView);
            if (adapter == null || hoverKey == null) return;
            int targetPosition = adapter.indexOfDragKey(hoverKey);
            if (targetPosition < 0) {
                hoverKey = null;
                return;
            }
            // 目标条目先糊封面，再叠实线描边（描边加在后面，画在糊图之上，不会被糊层盖住）
            RecyclerView.ViewHolder targetHolder =
                    recyclerView.findViewHolderForAdapterPosition(targetPosition);
            if (targetHolder != null) {
                applyMergeVeil(targetHolder.itemView);
                addHighlight(targetHolder.itemView, true);
            }
            // 被拖条目保持虚线紫框
            if (draggedHolder != null) addHighlight(draggedHolder.itemView, false);
        }

        // 描边完全画在条目内部（不放大、不溢出），所以拖动的上下左右都不会盖住相邻缩略图。
        // 实现用条目的「覆盖层」（ViewOverlay）叠一个 Drawable，而不是往里加子 View：
        //   · 覆盖层不参与测量 / 布局 —— 列表模式的条目根容器是 LinearLayout，塞一个 MATCH_PARENT
        //     的子 View 会把原有内容挤变形；
        //   · 不碰条目原有的 background / foreground（宫格卡片的描边、列表行的分隔底色都在用），
        //     拖动结束后移除即可，互相不干扰；
        //   · 覆盖层不是可点击视图，触摸事件照旧落到条目上（拖动期间本来也由 ItemTouchHelper 接管）。
        // @param isMergeTarget true=落点目标（实线、加粗，一眼区分「即将并入此组」）；
        //                      false=被拖条目自身（虚线，提示正在拖它）。
        private void addHighlight(View itemView, boolean isMergeTarget) {
            if (itemView == null) return;
            int w = itemView.getWidth();
            int h = itemView.getHeight();
            if (w <= 0 || h <= 0) return; // 尺寸还没量出来，画不了
            GradientDrawable frame = new GradientDrawable();
            if (isMergeTarget) {
                frame.setColor(MERGE_FRAME_FILL);
                frame.setStroke(dp(4), MERGE_FRAME_STROKE); // 实线、加粗
            } else {
                frame.setColor(DRAG_HIGHLIGHT_FILL);
                // 虚线框：dashWidth 与 dashGap 同值，断点均匀
                frame.setStroke(dp(3), DRAG_HIGHLIGHT_STROKE, dp(6), dp(6));
            }
            frame.setCornerRadius(dp(12));
            // 描边以边界线为中心画，不内缩一半会被裁掉；内缩 2dp 刚好完整可见。
            // 注意不要用 View 当覆盖层：那是子 View，同样会把 LinearLayout 挤变形。
            InsetDrawable mark = new InsetDrawable(frame, dp(2));
            // ★必须自己设 bounds，而且必须是「相对宿主 View」的坐标：ViewOverlay 的 dispatchDraw
            // 只逐个 draw(canvas)，从不去设 bounds（AOSP 里 add(Drawable) 的 javadoc 原话是
            // "The bounds of the drawable should be relative to the host view"）。
            // 漏了这一步不会崩，但 bounds 恒为 0×0 —— 高亮完全看不见。
            mark.setBounds(0, 0, w, h);
            itemView.getOverlay().add(mark);
            highlightHosts.add(itemView);
            highlightMarks.add(mark);
        }

        private void clearHighlight() {
            // ★落点提示框与合并预览同生共死：清高亮的每一处都要把它一起收掉，
            // 否则换格时会留下一圈框停在已经被复用的条目上。
            clearSwapHint();
            for (int i = 0; i < highlightMarks.size(); i++) {
                View host = highlightHosts.get(i);
                if (host != null) host.getOverlay().remove(highlightMarks.get(i));
            }
            highlightHosts.clear();
            highlightMarks.clear();
            clearMergeVeil();
        }

        // 合并预览：把「被压住的那本」（目标条目）整个 cell 糊掉 + 发白。
        // 做法：先把目标条目整体画进一张 Bitmap，缩到 1/N 再放大回来（双线性插值 = 一次廉价模糊，
        // 不需要 RenderScript / RenderEffect，任何 API 都能用）；再叠一层半透明白，得到参考图里
        // 那种「发白 + 发虚」的观感。直接糊整张 cell（封面占主体）比单独找 ImageView 更稳、更通用。
        // 用 ViewOverlay 叠加（和描边同一个机制），不挤变形、不碰原背景，移除即还原。
        private void applyMergeVeil(View itemView) {
            if (itemView == null) return;
            int w = itemView.getWidth();
            int h = itemView.getHeight();
            if (w <= 0 || h <= 0) return; // 尺寸还没量出来，画不了
            // 1) 把当前 cell 整体画进离屏 Bitmap
            Bitmap shot;
            try {
                shot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                itemView.draw(new Canvas(shot));
            } catch (OutOfMemoryError e) {
                android.util.Log.e("BookShelfPagerAdapter", "applyMergeVeil createBitmap OOM", e);
                return;
            }
            // 2) 降采样到 1/N，再放大回原尺寸 → 双线性插值 = 模糊
            int smallW = Math.max(1, w / MERGE_VEIL_DOWNSCALE);
            int smallH = Math.max(1, h / MERGE_VEIL_DOWNSCALE);
            Bitmap small = Bitmap.createScaledBitmap(shot, smallW, smallH, true);
            Bitmap blurred = Bitmap.createScaledBitmap(small, w, h, true);
            if (small != shot) small.recycle();
            shot.recycle();
            // 3) 糊图铺满整张 cell（相对宿主坐标），再叠一层半透明白
            BitmapDrawable blurredDrawable = new BitmapDrawable(context.getResources(), blurred);
            blurredDrawable.setBounds(0, 0, w, h);
            ColorDrawable white = new ColorDrawable(MERGE_VEIL_WHITEN);
            white.setBounds(0, 0, w, h);
            LayerDrawable veil = new LayerDrawable(new Drawable[]{ blurredDrawable, white });
            itemView.getOverlay().add(veil);
            // 记录，便于 clearHighlight 时一并移除 + 回收 Bitmap
            veilHost = itemView;
            veilMark = veil;
            veilBitmap = blurred;
        }

        private void clearMergeVeil() {
            if (veilHost != null && veilMark != null) {
                veilHost.getOverlay().remove(veilMark);
            }
            veilHost = null;
            veilMark = null;
            if (veilBitmap != null && !veilBitmap.isRecycled()) {
                veilBitmap.recycle();
                veilBitmap = null;
            }
        }

        private ComicAdapter adapterOf(RecyclerView rv) {
            if (rv == null) return null;
            RecyclerView.Adapter<?> a = rv.getAdapter();
            return (a instanceof ComicAdapter) ? (ComicAdapter) a : null;
        }

        private int dp(int value) {
            return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
        }
    }

    /**
     * 弹窗确认「新建分组」之后调用：把弹窗期间保留的那块空位收进新生成的分组卡。
     * <p>不这么做的话，用户确认后看到的是「空位被填 + 分组卡直接出现」，正是他说的
     * 「确认分组后要和移动一样的动画」没有兑现。</p>
     */
    public void playGroupLanding(String groupKey) {
        for (int i = 0; i < pageDataMap.size(); i++) {
            PageData d = pageDataMap.valueAt(i);
            if (d != null && d.dragCallback != null && d.dragCallback.hasLandingSource()) {
                d.dragCallback.playLanding(groupKey, 0);
                return;
            }
        }
    }

    /** 弹窗被取消 / 建组失败：丢掉待播素材（截图占的是原生内存，必须回收）。 */
    public void discardGroupLanding() {
        for (int i = 0; i < pageDataMap.size(); i++) {
            PageData d = pageDataMap.valueAt(i);
            if (d != null && d.dragCallback != null) d.dragCallback.discardLandingSource();
        }
    }

    private PageData getOrCreatePageData(int position) {
        PageData data = pageDataMap.get(position);
        if (data == null) {
            data = new PageData();
            data.adapter = new ComicAdapter(context, data.comicList, this);
            pageDataMap.put(position, data);
        }
        return data;
    }

    public PageData getPageData(int position) {
        return getOrCreatePageData(position);
    }

    // 供外部遍历已绑定的页面（用于提取每页 RecyclerView 的滚动位置以保存浏览状态）
    public int getPageDataSize() {
        return pageDataMap.size();
    }

    public int getPageDataKeyAt(int index) {
        return pageDataMap.keyAt(index);
    }

    @Override
    public int getItemCount() {
        return callback.getPageCount();
    }

    @Override
    public void onViewRecycled(@NonNull PageViewHolder holder) {
        super.onViewRecycled(holder);
        int position = holder.getBindingAdapterPosition();
        if (position != RecyclerView.NO_POSITION) {
            PageData data = pageDataMap.get(position);
            if (data != null) {
                data.recyclerView = null;
                data.swipeRefreshLayout = null;
                data.emptyStateText = null;
            }
        }
        // 若回收的是首页 holder，清除续读头部引用（避免指向已脱离视图树的旧视图，
        // 导致后续 setContinueReadingList / 切样式等操作对无效对象设 visibility 不生效）
        if (position == 0 && continueReadingHeaderView == holder.pageHeader) {
            continueReadingHeaderView = null;
        }
        // 抽拉状态里的 holder 引用同理：回收后不再持有，免得昼夜切换时去刷一棵已脱离的视图树
        if (recentHeaderHolder == holder) recentHeaderHolder = null;
        if (holder.scrollListener != null && holder.recyclerView != null) {
            holder.recyclerView.removeOnScrollListener(holder.scrollListener);
            holder.scrollListener = null;
        }
        if (holder.headerScrollListener != null && holder.pageHeaderRecycler != null) {
            holder.pageHeaderRecycler.removeOnScrollListener(holder.headerScrollListener);
            holder.headerScrollListener = null;
        }
        if (holder.headerTouchGuard != null && holder.pageHeaderRecycler != null) {
            holder.pageHeaderRecycler.removeOnItemTouchListener(holder.headerTouchGuard);
            holder.headerTouchGuard = null;
        }
    }

    // ==================== Public methods ====================

    public void resetPageData() {
        pageDataMap.clear();
    }

    /**
     * 设置多选模式下漫画列表底部的额外留白（px）。值为 0 表示无留白（普通/胶囊样式）。
     * 遍历所有已绑定页面实时改底部 padding，尚未绑定的页面在 onBindViewHolder 时
     * 会自动带上最新 inset，无需其它处理。
     */
    public void setBatchBottomInset(int insetPx) {
        this.batchBottomInset = insetPx;
        for (int i = 0; i < pageDataMap.size(); i++) {
            PageData data = pageDataMap.valueAt(i);
            if (data.recyclerView != null) {
                int colSpacing = callback.getSpacing();
                int rowSpacing = callback.getRowSpacing();
                int colEdge = callback.getGridEdge();
                if (callback.isListMode()) {
                    data.recyclerView.setPadding(colEdge, rowSpacing / 2,
                            colEdge, rowSpacing / 2 + batchBottomInset);
                } else {
                    int colEdgePad = Math.max(0, colEdge - colSpacing / 2);
                    data.recyclerView.setPadding(colEdgePad, 0, colEdgePad, batchBottomInset);
                }
                data.recyclerView.requestLayout();
            }
        }
    }

    public void applyDarkModeToAll(boolean darkMode) {
        for (int i = 0; i < pageDataMap.size(); i++) {
            PageData data = pageDataMap.valueAt(i);
            if (data.adapter != null) {
                data.adapter.setDarkMode(darkMode);
            }
            // 切昼夜时仍尊重漫画区自定义色；未设置则回落昼夜默认
            applyPageBackground(data);
        }
        if (continueReadingAdapter != null) continueReadingAdapter.setDarkMode(darkMode);
        if (recentHeaderHolder != null) applyRecentHeaderColors(recentHeaderHolder.pageHeader);
    }

    // 设置缩略图模糊档位，并立即应用到所有已绑定页面的漫画适配器（含「最近阅读」头部）。
    // 注意：仅就地刷新【内部】漫画适配器（notifyDataSetChanged 会保留其自身滚动位置），
    // 不触发 ViewPager2 整体重绑，从而避免切换模糊时当前页面列表位置跳动。
    public void setBlurLevel(int level) {
        for (int i = 0; i < pageDataMap.size(); i++) {
            PageData data = pageDataMap.valueAt(i);
            if (data.adapter != null) {
                data.adapter.setBlurLevel(level);
                data.adapter.notifyDataSetChanged();
            }
        }
        if (continueReadingAdapter != null) {
            continueReadingAdapter.setBlurLevel(level);
            continueReadingAdapter.notifyDataSetChanged();
        }
    }

    // 设置是否显示缩略图阅读进度（左上角进度总页数 + 右下角收藏），并立即应用到所有已绑定页面。
    // 仅就地刷新【内部】漫画适配器，不触发 ViewPager2 整体重绑，避免当前页列表位置跳动。
    public void setShowReadProgress(boolean show) {
        this.showReadProgress = show;
        for (int i = 0; i < pageDataMap.size(); i++) {
            PageData data = pageDataMap.valueAt(i);
            if (data.adapter != null) {
                data.adapter.setShowReadProgress(show);
                data.adapter.notifyDataSetChanged();
            }
        }
        if (continueReadingAdapter != null) {
            continueReadingAdapter.setShowReadProgress(show);
            continueReadingAdapter.notifyDataSetChanged();
        }
    }

    // 设置漫画区自定义背景色（-1 清除，跟随昼夜），并立即应用到所有已绑定页面
    public void setCustomComicBackground(int color) {
        this.customComicBg = color;
        for (int i = 0; i < pageDataMap.size(); i++) {
            applyPageBackground(pageDataMap.valueAt(i));
        }
    }

    // 设置漫画区自定义文字色（-1 清除，跟随昼夜），并立即应用到所有已绑定页面
    public void setCustomComicText(int color) {
        this.customComicText = color;
        for (int i = 0; i < pageDataMap.size(); i++) {
            PageData data = pageDataMap.valueAt(i);
            if (data.adapter != null) data.adapter.setCustomTextColor(color);
        }
        if (continueReadingAdapter != null) continueReadingAdapter.setCustomTextColor(color);
    }

    public void stopAllRefresh() {
        for (int i = 0; i < pageDataMap.size(); i++) {
            PageData data = pageDataMap.valueAt(i);
            if (data.swipeRefreshLayout != null) {
                data.swipeRefreshLayout.setRefreshing(false);
            }
        }
    }

    // ==================== ComicAdapter.OnComicClickListener ====================

    @Override
    public void onComicClick(Comic comic) {
        if (callback != null) callback.onComicClick(comic);
    }

    @Override
    public void onComicLongClick(Comic comic) {
        if (callback != null) callback.onComicLongClick(comic);
    }

    @Override
    public void onFavoriteClick(Comic comic) {
        if (callback != null) callback.onFavoriteClick(comic);
    }

    @Override
    public void onSelectionChanged(int selectedCount) {
        if (callback != null) callback.onSelectionChanged(selectedCount);
    }

    @Override
    public void onGroupClick(ComicGroup group) {
        if (callback != null) callback.onGroupClick(group);
    }

    @Override
    public void onGroupLongClickEnterSelection(ComicGroup group) {
        if (callback != null) callback.onGroupLongClickEnterSelection(group);
    }

    @Override
    public void onGroupFavoriteClick(ComicGroup group) {
        if (callback != null) callback.onGroupFavoriteClick(group);
    }
}
