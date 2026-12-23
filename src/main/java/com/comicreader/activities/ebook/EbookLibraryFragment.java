package com.comicreader.activities.ebook;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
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
import android.graphics.drawable.RippleDrawable;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import androidx.appcompat.view.ContextThemeWrapper;
import android.widget.*;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.comicreader.R;
import com.comicreader.activities.FileBrowserActivity;
import com.comicreader.adapters.ebook.EbookBookAdapter;
import com.comicreader.models.ebook.EbookGroup;
import com.comicreader.models.ebook.EbookShelf;
import com.comicreader.models.ebook.TxtBook;
import com.comicreader.utils.ebook.EbookSettings;
import com.comicreader.utils.ebook.TxtLibraryManager;
import com.comicreader.utils.FileUtils;
import com.comicreader.utils.GlassDialogs;
import com.comicreader.utils.MaterialDialogs;
import com.comicreader.utils.ColorPickerDialog;
import com.comicreader.utils.ComicStorage;
import com.comicreader.utils.OverlayScrollbar;
import androidx.core.content.ContextCompat;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.Comparator;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 电子书库（书架）。独立于漫画书架，使用 TxtLibraryManager 存取。
 * 书架以 ViewPager2 + TabLayout 左右滑动切换；长按进入多选，底栏提供 全选/移动/删除/取消。
 */
public class EbookLibraryFragment extends Fragment
        implements EbookBookAdapter.BookActionListener {

    /** 书架页（标签）描述 */
    private static class ShelfPage {
        final String id;   // "all" | "unshelved" | 书架 id
        final String name;
        final boolean favorite;

        ShelfPage(String id, String name) {
            this(id, name, false);
        }

        ShelfPage(String id, String name, boolean favorite) {
            this.id = id;
            this.name = name;
            this.favorite = favorite;
        }
    }

    /** 供 MainActivity 实现：多选模式变化时隐藏/恢复悬浮球、并在左上角标题栏显示「已选 N 本」；
     *  同时提供应用全局昼夜状态给弹窗统一样式 */
    public interface Host {
        /** @param active 是否处于多选；@param selectedCount 已选本数（active=false 时忽略） */
        void onEbookSelectionModeChanged(boolean active, int selectedCount);
        boolean isAppDarkMode();
        /** 设置应用全局昼夜（漫画与电子书共用），切换即生效并持久化 */
        void setAppDarkMode(boolean night);
    }

    private ViewPager2 pager;
    private TabLayout tabs;
    private ImageButton shelfArrowLeft;   // 书架标签「可左右滑」提示箭头（仅标签溢出时显示）
    private ImageButton shelfArrowRight;
    private ImageButton searchClose;
    private LinearLayout searchBar;
    private EditText searchEdit;
    private String searchQuery = "";
    private boolean ebookSearchAll = false; // 搜索范围：true=所有书架；false=当前书架
    private LinearLayout actionBar;
    private Button btnAll, btnMove, btnDelete, btnCancel; // 多选底栏四按钮（圆角实底；底色/文字色见 applyActionBarStyle）

    private TxtLibraryManager lib;
    private final List<ShelfPage> pages = new ArrayList<>();
    private ShelfPagerAdapter pagerAdapter;
    private TabLayoutMediator mediator;
    private final EbookBookAdapter.SelectionState sel = new EbookBookAdapter.SelectionState();
    private final List<ShelfPageHolder> holders = new ArrayList<>();
    private Host host;
    private EbookSettings ebookSettings;
    private View rootView;
    private static final int REQ_PICK_TXT = 7001;

    // ==================== 批量导入（后台执行 + 非模态进度提示） ====================
    /** ★书库 I/O 专用执行器：批量导入（复制文件 + 落库）与批量删除都在后台单线程跑，
     *  绝不占用主线程（否则几百本会黑屏 / 卡住）。单线程也天然把这些「整表读写」串行化，
     *  避免导入与删除并发写坏同一份数据。 */
    private final ExecutorService ebookIoExecutor = Executors.newSingleThreadExecutor();
    /** 主线程 Handler：后台线程只通过它回调、刷新底部胶囊与界面 */
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    /** 正在导入（防重入：导入期间再点添加只提示一句，不并发跑第二份） */
    private volatile boolean importBusy;
    /** 导入跑完时本页若不在前台（用户切走 / 视图已销毁）→ 置此标记，等 onResume 补一次刷新 */
    private boolean importRefreshPending;
    /** 正在批量删除（与导入共用底部胶囊，两者靠 isEbookBusy() 互斥） */
    private volatile boolean deleteBusy;
    /** 删除跑完时本页若不在前台 → 等 onResume 补刷一次 */
    private boolean deleteRefreshPending;
    /** 底部「正在添加中… / 正在删除中…」胶囊与它的文字（非模态，不拦截触摸） */
    private View importBusyView;
    private TextView importBusyText;
    /** 胶囊最近一次显示的文字（视图重建后按它恢复显示） */
    private CharSequence busyShownText;

    // ==================== 分组（书架 -> 分组 -> 单本电子书） ====================
    /** 全部分组：<b>唯一数据源</b>。各页绑定时按归属过滤出引用列表交给适配器，
     *  派生数据（拼贴书名 / 排序键）也一律写回这些实例，绝不另建副本。 */
    private final List<EbookGroup> allGroupList = new ArrayList<>();
    /** 书库「路径 → 书名」索引（在 {@link #refreshGroups()} 里随分组一起重建）：
     *  搜索态判定「组内有没有书命中关键字」要用它（见 {@link #groupMatchesSearch}）。
     *  <p>★绝不能现算成 {@code lib.get(path)} 循环 —— 那是每本一次整表解析，
     *  组内几十本就把主线程拖住（2026-10-13「分组打不开」的同源问题）。</p> */
    private final Map<String, String> bookTitleByPath = new HashMap<>();
    /** 当前打开的分组浮层对应的分组（null = 浮层未打开） */
    private EbookGroup currentGroup;
    private View groupOverlay;
    private View groupOverlayScrim;
    private View groupPanel;
    private View groupTopBar;
    private View groupSearchRow;
    /** 搜索框本体（外层 search_row 只负责留白，圆角底画在这一层，见布局注释） */
    private View groupSearchBox;
    private ImageView groupSearchIcon;
    private View groupTitleArea;
    private TextView groupOverlayTitle;
    private TextView groupOverlayCount;
    private TextView groupEmptyView;
    private EditText groupSearchEdit;
    /**
     * 分组浮层里搜索框的监听器。★浮层（@id/ebook_group_overlay）是 <b>Activity 布局的一部分</b>
     * （activity_main.xml 里的 include），不随本 Fragment 的视图销毁 —— 所以这个监听器必须自己摘。
     * 不摘的后果：本实例被换掉（Activity 重建时 MainActivity 会 new 一个新的把旧的 replace 掉）后，
     * 监听器仍挂在 Activity 的搜索框上，Activity 恢复视图状态（onRestoreInstanceState → EditText.setText）
     * 会把它回调起来，而此时本 Fragment 已不在宿主上 → requireContext() 抛
     * IllegalStateException: Fragment ... not attached to a context，直接崩。
     */
    private TextWatcher groupSearchWatcher;
    private ImageButton groupFavoriteButton;
    private ImageButton groupRenameButton;
    private RecyclerView groupRecycler;
    private OverlayScrollbar groupScrollbar;   // 分组浮层里的垂直滚动条（与书架那条同一套，见 utils/OverlayScrollbar）
    private EbookBookAdapter groupAdapter;
    // ===== 组内多选（长按组内电子书 -> 面板底栏：全选 / 移出分组 / 删除 / 取消）=====
    // ★与书架底栏（@id/ebook_action_bar）是**两套**：书架底栏在本 Fragment 布局里、被分组浮层盖住，
    //   组内用面板自带的 @id/ebook_group_batch_bar，计数显示在面板顶栏的数量行上（「已选 N 本」）。
    private View groupBatchBar;
    private Button groupSelAllButton;
    private Button groupSelMoveButton;
    private Button groupSelDeleteButton;
    private Button groupSelCancelButton;
    private boolean groupSelectionActive = false;
    /** 分组浮层里显示的组内电子书（与 groupAdapter 共享的列表实例） */
    private final List<TxtBook> groupBookList = new ArrayList<>();
    /** 面板高度（px），由 {@link #applyGroupPanelHeight()} 算出；0 = 还没算过（动画走兜底比例） */
    private int groupPanelHeight;
    /** 浮层列表上一次套用的布局参数，只有真的变了才重建 LayoutManager（避免间距被叠加） */
    private boolean groupListMode = false;
    private int groupColumnCount = -1;
    private boolean groupOverlayClosing = false;
    private int groupOverlayExitToken = 0;
    private static final long GROUP_OVERLAY_ENTER_MS = 220L;
    private static final long GROUP_OVERLAY_EXIT_MS = 180L;
    /** 分组浮层面板要完整显示的行数（与漫画分组浮层一致：3 行） */
    private static final int GROUP_PANEL_ROWS = 3;
    /** 面板高度上限占屏幕比例（大视图 2 列时 3 行可能超过整屏，要留一点书架可见） */
    private static final float GROUP_PANEL_MAX_RATIO = 0.92f;
    /** 面板还没算过高度时的兜底比例（只用于滑入/滑出动画的起始/结束位移） */
    private static final float GROUP_PANEL_FALLBACK_RATIO = 0.6f;
    /** 书架页 RecyclerView 的内边距（dp），分组浮层与「视图大小」列宽计算共用同一口径 */
    private static final int PAGE_RV_PADDING_DP = 8;
    /** 分组卡片拼贴最多画几本（2×2 四格）—— 必须与 EbookBookAdapter.GROUP_COVER_MAX 一致 */
    private static final int GROUP_COVER_MAX_TITLES = 4;

    public void setHost(Host h) {
        this.host = h;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.ebook_fragment_library, container, false);
        pager = root.findViewById(R.id.ebook_pager);
        tabs = root.findViewById(R.id.ebook_shelf_tabs);
        // 收藏的书架标签显示金色星标（与「所有书架」抽屉一致）；星标与文字同行显示
        tabs.setInlineLabel(true);
        searchBar = root.findViewById(R.id.ebook_search_bar);
        searchEdit = root.findViewById(R.id.ebook_search_edit);
        searchClose = root.findViewById(R.id.ebook_search_close);
        actionBar = root.findViewById(R.id.ebook_action_bar);
        importBusyView = root.findViewById(R.id.ebook_import_busy);
        importBusyText = root.findViewById(R.id.ebook_import_busy_text);
        lib = new TxtLibraryManager(requireContext());
        ebookSettings = EbookSettings.loadGlobal(requireContext());
        rootView = root;

        setupGroupOverlay(root);

        setupSearch();
        setupActionBar();
        buildPages();
        setupPager();
        setupShelfArrows(root);
        applyEbookTheme();
        applyViewSize();
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        // 阅读进度 / 最近阅读时间可能在阅读器里变化，回到本页刷新内容。
        // 书架级「最近阅读」排序需在 buildPages 中重算书架顺序，仅 notifyDataSetChanged 只能重排书架「内部」的书，
        // 无法让「刚读过的书架」跳到最前；故该模式下重建页签顺序（保留当前所在书架）。
        if (ebookSettings != null && (ebookSettings.shelfSort == 2 || ebookSettings.shelfSort == 3)) {
            rebuildShelves(-1); // 内部含 buildPages(重算顺序) + 重建 pager + 保留当前书架
        } else if (pagerAdapter != null) {
            // ★这里必须先 refreshGroups()：分组的排序键是「组内最后阅读时间」的<b>折算值</b>（瞬态、不持久化），
            //   阅读器里改了组内某本的 lastOpenTime 之后，只有重算才会传导到分组 ——
            //   否则「页内按最近阅读排序、书架按名称排序」这种组合下，读了组内的书，整组仍不会前移。
            //   上面的 rebuildShelves 分支内部已含 buildPages() → refreshGroups()，这里补的是其它排序模式。
            refreshGroups();
            pagerAdapter.notifyDataSetChanged();
        }
        // 后台导入 / 删除还在跑时本页被重建（切页签回来）：把底部胶囊按原文字恢复出来
        if (isEbookBusy() && busyShownText != null) showBusy(busyShownText);
        // 导入 / 删除在后台跑完时本页可能不在前台（用户切走了）：数据已落库，这里补一次刷新兜底
        if (importRefreshPending || deleteRefreshPending) {
            importRefreshPending = false;
            deleteRefreshPending = false;
            if (pagerAdapter != null) {
                refreshGroups();
                pagerAdapter.notifyDataSetChanged();
                refreshTabCounts();
            }
        }
        // 分组浮层可能正开着：从阅读器回来时组内某本的进度/最近阅读时间已变，重读一次（顺序与角标一起更新）
        if (isGroupOverlayOpen()) reloadGroupComics();
    }

    @Override
    public void onDestroyView() {
        // ★浮层搜索框是 Activity 的视图、本 Fragment 只是「借」来挂监听：视图销毁时必须把监听摘掉。
        //  （Fragment 被 remove / replace 时同样会走这里 —— 正是这一步兜住了状态恢复时的那次崩溃。）
        if (groupSearchWatcher != null && groupSearchEdit != null) {
            groupSearchEdit.removeTextChangedListener(groupSearchWatcher);
        }
        groupSearchWatcher = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        // 后台任务池随 Fragment 释放：正在跑的那一批会跑完再退出（数据已落库不会丢），
        // 但不再接受新任务，避免 Fragment 销毁后还挂着一个闲置线程。
        ebookIoExecutor.shutdown();
    }

    // ==================== 书架页构建 ====================

    private void buildPages() {
        // 分组数据（含拼贴书名 / 排序键折算）先刷新好，各页绑定时直接取用
        refreshGroups();
        pages.clear();
        pages.add(new ShelfPage("all", getString(R.string.ebook_shelf_all)));
        pages.add(new ShelfPage("unshelved", getString(R.string.ebook_shelf_unshelved)));
        List<EbookShelf> shelves = lib.getShelves();
        if (ebookSettings != null) {
            final int mode = ebookSettings.shelfSort;
            // 组内排序比较器：按书架排序设置（名称/最近阅读/数量）排序
            Comparator<EbookShelf> c = (a, b) -> {
                switch (mode) {
                    case 1: return b.getName().compareToIgnoreCase(a.getName());                     // 按书架名称倒序
                    case 2: return Long.compare(shelfLastOpen(b.getId()), shelfLastOpen(a.getId()));   // 最近阅读在前
                    case 3: return Long.compare(shelfLastOpen(a.getId()), shelfLastOpen(b.getId()));   // 最近阅读在后
                    case 4: return Integer.compare(countFor(a.getId()), countFor(b.getId()));         // 按数量从小到大
                    case 5: return Integer.compare(countFor(b.getId()), countFor(a.getId()));         // 按数量从大到小
                    default: return a.getName().compareToIgnoreCase(b.getName());                     // 按书架名称正序
                }
            };
            // 照搬漫画书架：收藏组置顶，组内再按排序设置排序
            List<EbookShelf> fav = new ArrayList<>();
            List<EbookShelf> normal = new ArrayList<>();
            for (EbookShelf s : shelves) {
                if (s.isFavorite()) fav.add(s);
                else normal.add(s);
            }
            fav.sort(c);
            normal.sort(c);
            shelves.clear();
            shelves.addAll(fav);
            shelves.addAll(normal);
        }
        for (EbookShelf s : shelves) {
            pages.add(new ShelfPage(s.getId(), s.getName(), s.isFavorite()));
        }
    }

    /** 书架的「最近阅读」时间：取该书架内所有书的最后打开时间最大值 */
    private long shelfLastOpen(String id) {
        long max = 0;
        for (TxtBook b : lib.getByShelf(id)) {
            if (b.getLastOpenTime() > max) max = b.getLastOpenTime();
        }
        return max;
    }

    // ==================== 书架标签左右滚动箭头 ====================

    /**
     * 书架标签（TabLayout，scrollable）总宽超出屏宽、可左右滑时，两端显示箭头提示；点击滚动约一屏。
     * 标签全部放得下（不需要左右滑）时两个箭头都隐藏。
     */
    private void setupShelfArrows(View root) {
        if (root == null || tabs == null) return;
        shelfArrowLeft = root.findViewById(R.id.ebook_shelf_arrow_left);
        shelfArrowRight = root.findViewById(R.id.ebook_shelf_arrow_right);
        if (shelfArrowLeft != null) {
            shelfArrowLeft.setOnClickListener(v -> {
                int step = shelfArrowStep();
                if (step > 0) tabs.smoothScrollBy(-step, 0);
            });
        }
        if (shelfArrowRight != null) {
            shelfArrowRight.setOnClickListener(v -> {
                int step = shelfArrowStep();
                if (step > 0) tabs.smoothScrollBy(step, 0);
            });
        }
        // 等挂到窗口后再挂监听（TabLayout 是 HorizontalScrollView 子类，其滚动会回到 OnScrollChanged）
        tabs.post(() -> {
            if (tabs == null) return;
            tabs.getViewTreeObserver().addOnScrollChangedListener(this::updateShelfArrows);
            tabs.getViewTreeObserver().addOnGlobalLayoutListener(
                    () -> tabs.post(this::updateShelfArrows));
            updateShelfArrows();
        });
    }

    /** 点一次箭头的滚动距离：约一屏（留一点重叠） */
    private int shelfArrowStep() {
        if (tabs == null) return 0;
        int w = tabs.getWidth();
        if (w <= 0) return 0;
        return Math.max(1, (int) (w * 0.85f));
    }

    /** 按「当前能否左右滑」刷新两侧箭头显隐；标签全部放得下时两个都隐藏 */
    private void updateShelfArrows() {
        if (tabs == null || shelfArrowLeft == null || shelfArrowRight == null) return;
        if (tabs.getWidth() <= 0) return;
        boolean canLeft = tabs.canScrollHorizontally(-1);
        boolean canRight = tabs.canScrollHorizontally(1);
        shelfArrowLeft.setVisibility(canLeft ? View.VISIBLE : View.GONE);
        shelfArrowRight.setVisibility(canRight ? View.VISIBLE : View.GONE);
    }

    private void setupPager() {
        holders.clear();
        pager.setOffscreenPageLimit(Math.max(1, pages.size()));
        pagerAdapter = new ShelfPagerAdapter();
        pager.setAdapter(pagerAdapter);
        if (mediator != null) mediator.detach();
        mediator = new TabLayoutMediator(tabs, pager,
                (tab, position) -> configureTab(tab, position));
        mediator.attach();
        setupTabLongPress();
    }

    /** 书架集合变化（增/删/改书架）后重建 ViewPager 与标签。
     *  focusIndex >= 0：定位到该页；focusIndex < 0：保持当前正在查看的书架不变（收藏/重命名后用）。 */
    private void rebuildShelves(int focusIndex) {
        String keepId = null;
        if (focusIndex < 0 && pager != null) {
            int cur = pager.getCurrentItem();
            if (cur >= 0 && cur < pages.size()) keepId = pages.get(cur).id;
        }
        buildPages();
        holders.clear();
        pager.setOffscreenPageLimit(Math.max(1, pages.size()));
        pagerAdapter = new ShelfPagerAdapter();
        pager.setAdapter(pagerAdapter);
        if (mediator != null) mediator.detach();
        mediator = new TabLayoutMediator(tabs, pager,
                (tab, position) -> configureTab(tab, position));
        mediator.attach();
        setupTabLongPress();
        int target = focusIndex;
        if (focusIndex < 0 && keepId != null) {
            for (int i = 0; i < pages.size(); i++) {
                if (pages.get(i).id.equals(keepId)) { target = i; break; }
            }
        }
        if (target >= 0 && target < pages.size()) {
            pager.setCurrentItem(target, false);
        }
    }

    /** 某书架的书籍数量（不含搜索过滤，反映真实藏书量） */
    private int countFor(String id) {
        if ("all".equals(id)) return lib.getAll().size();
        if ("unshelved".equals(id)) return lib.getByShelf("").size();
        return lib.getByShelf(id).size();
    }

    /** 标签文案：名称 + 数量 */
    private String tabLabel(ShelfPage p) {
        return p.name + " (" + countFor(p.id) + ")";
    }

    /** 书库数据变化后刷新标签上的数量 */
    private void refreshTabCounts() {
        for (int i = 0; i < tabs.getTabCount() && i < pages.size(); i++) {
            TabLayout.Tab t = tabs.getTabAt(i);
            if (t != null) t.setText(tabLabel(pages.get(i)));
        }
    }

    /** 配置单个书架标签：名称 + 数量文案；收藏的书架在文字左侧显示金色星标 */
    private void configureTab(TabLayout.Tab tab, int position) {
        if (tab == null || position < 0 || position >= pages.size()) return;
        ShelfPage p = pages.get(position);
        tab.setText(tabLabel(p));
        if (p.favorite) {
            // 收藏书架显示金色星标（与「所有书架」抽屉一致）。当前 Material 版本的
            // TabLayout 无 setTabIconTintList，故在 drawable 上直接 setTint 保证恒为金色。
            Drawable star = ContextCompat.getDrawable(requireContext(), R.drawable.ic_star_filled);
            if (star != null) {
                star = star.mutate();
                star.setTint(ContextCompat.getColor(requireContext(), R.color.star_yellow));
                tab.setIcon(star);
            } else {
                tab.setIcon(R.drawable.ic_star_filled);
            }
        } else {
            tab.setIcon(null);
        }
    }

    /** 当前显示的页对应的真实书架（position 0=全部 / 1=未分类 非真实书架，返回 null）。
     *  供顶部「书架操作」按钮使用。 */
    @Nullable
    public EbookShelf getCurrentShelf() {
        if (pager == null || pages == null) return null;
        int cur = pager.getCurrentItem();
        if (cur < 2 || cur >= pages.size()) return null;
        return getShelfById(pages.get(cur).id);
    }

    /** 顶部「书架操作」按钮（与漫画书架操作按钮一致）：对当前显示的书架执行 收藏/重命名/删除。
     *  若当前在「全部 / 未分类」页（不是真实书架），提示先选择书架。 */
    public void showCurrentShelfOperations() {
        EbookShelf s = getCurrentShelf();
        if (s == null) {
            FileUtils.makeText(requireContext(),
                    getString(R.string.ebook_shelf_select_first));
            return;
        }
        showShelfOperationsSheet(s, null);
    }

    /** 按 id 从书架列表中查找真实书架 */
    private EbookShelf getShelfById(String id) {
        if (id == null) return null;
        for (EbookShelf s : lib.getShelves()) {
            if (id.equals(s.getId())) return s;
        }
        return null;
    }

    /** 给书架标签（Tab）设置长按：长按真实书架弹出操作菜单，「全部 / 未分类」页不响应。
     *  每次重建 pager/mediator（增删改书架、排序、rebuildShelves）后需重新绑定。 */
    private void setupTabLongPress() {
        if (tabs == null) return;
        tabs.post(() -> {
            ViewGroup strip = (ViewGroup) tabs.getChildAt(0);
            if (strip == null) return;
            for (int i = 0; i < strip.getChildCount(); i++) {
                final int pos = i;
                View tabView = strip.getChildAt(i);
                tabView.setOnLongClickListener(v -> {
                    if (pos < 2 || pos >= pages.size()) {
                        FileUtils.makeText(requireContext(),
                                getString(R.string.ebook_shelf_tab_not_shelf));
                        return true;
                    }
                    EbookShelf sh = getShelfById(pages.get(pos).id);
                    if (sh != null) showShelfOperationsSheet(sh, null);
                    return true;
                });
            }
        });
    }

    private List<TxtBook> computeBooks(int position) {
        List<TxtBook> list;
        if (ebookSearchAll) {
            // 搜索范围=所有书架：跨全部书架（含未分类）合并搜索
            list = lib.getAll();
        } else {
            ShelfPage p = pages.get(position);
            if ("all".equals(p.id)) list = lib.getAll();
            else if ("unshelved".equals(p.id)) list = lib.getByShelf("");
            else list = lib.getByShelf(p.id);
        }

        if (searchQuery != null && !searchQuery.isEmpty()) {
            String q = searchQuery.toLowerCase();
            List<TxtBook> filtered = new ArrayList<>();
            for (TxtBook b : list) {
                if (b.getTitle() != null && b.getTitle().toLowerCase().contains(q)) filtered.add(b);
            }
            list = filtered;
        }

        // 组内电子书从书架的扁平列表里剔除（改由点开分组查看）。
        // 「分组只有一层、不能二次建组」也由此自然达成 —— 组内书在书架上根本选不到。
        // ★★搜索态**照样剔除**（2026-10-16 用户反馈修正）：组内书的归属只在分组里，
        //   临时以扁平项冒出来是**点不开**的（「搜索分组内的电子书，显示了但是打不开」）。
        //   搜组内的书改由「把所在分组显示出来」承接（见 {@link #groupsForPage(int)} 里的
        //   {@link #groupMatchesSearch}）—— 用户口径：「是分组的就显示分组」，与漫画搜索一致。
        if (showsGroupsOnPage(position) && !allGroupList.isEmpty()) {
            Set<String> grouped = lib.getGroupedBookPaths();
            if (!grouped.isEmpty()) {
                List<TxtBook> flat = new ArrayList<>();
                for (TxtBook b : list) {
                    if (!grouped.contains(b.getPath())) flat.add(b);
                }
                list = flat;
            }
        }
        // 排序交给适配器（分组与电子书混排、按同一套规则现排），这里不再排一次
        return list;
    }

    /**
     * 该页是否展示分组：<b>每一页都展示</b>，包括「全部」。
     * <p>★「全部」页必须展示：它列出<b>全库</b>的电子书（含各书架、含未分类），
     * 组内电子书又要从扁平列表里剔除，若这页不展示分组，那些书就会在「全部」里凭空消失。
     * 而且用户在「全部」页拖动建组时分组归属就是「无书架」，不展示就会「建完看不见、跑到未分类去了」。</p>
     */
    private boolean showsGroupsOnPage(int position) {
        return position >= 0 && position < pages.size();
    }

    /**
     * 某页要展示的分组。
     * <p><b>非搜索态</b>：「全部」页 = 全库视图，展示<b>全部分组</b>（与它列出所有电子书同一口径）；
     * 其余页按分组的书架归属过滤（「未分类」页对应归属为空串的分组）。</p>
     * <p><b>搜索态</b>：命中条件见 {@link #groupMatchesSearch}（<b>组名命中或组内书名命中</b>）。
     * 搜索范围是「所有书架」时跨全部书架取分组（与它列出全库电子书同一口径），否则按当前页归属取。
     * ★搜索态必须过滤分组（与漫画侧 {@code ComicAdapter.rebuildDisplayCodes} 同一口径）：
     * 否则「一本书都没搜到」时会把当前页所有分组原样铺出来，看着像搜索没生效。
     * 而「组内书名命中也要显示该分组」是 2026-10-16 用户要求的口径 —— 组内书不再扁平显示
     * （见 {@link #computeBooks(int)}），搜索分组内的书必须让所在分组冒出来，点开分组才能打开它。</p>
     * 返回的是 {@link #allGroupList} 里实例的<b>引用</b>，派生数据已写回原实例，绑定只读。
     */
    private List<EbookGroup> groupsForPage(int position) {
        List<EbookGroup> out = new ArrayList<>();
        if (!showsGroupsOnPage(position)) return out;
        if (isSearchActive() && ebookSearchAll) {
            // 搜索范围=所有书架：跨全部书架检索，搜索态才有意义。
            // ★非搜索态该标志可能残留（关搜索不重置范围），必须按当前页归属走，
            //   否则「退出搜索后每个书架页都铺出全部分组」。
            out.addAll(allGroupList);
        } else {
            ShelfPage p = pages.get(position);
            if ("all".equals(p.id)) {
                out.addAll(allGroupList);
            } else {
                String shelfId = "unshelved".equals(p.id) ? "" : p.id;
                for (EbookGroup g : allGroupList) {
                    if (g.getShelfId().equals(shelfId)) out.add(g);
                }
            }
        }
        if (isSearchActive()) {
            String q = searchQuery.toLowerCase();
            List<EbookGroup> matched = new ArrayList<>();
            for (EbookGroup g : out) {
                if (groupMatchesSearch(g, q)) matched.add(g);
            }
            out = matched;
        }
        return out;
    }

    /**
     * 搜索态：这个分组是否命中当前关键字 —— <b>组名命中 或 组内任一本电子书书名命中</b>。
     * <p>★为什么要看组内书名：组内书在书架上（含搜索态）都不扁平显示，搜组内的书就得让所在
     * 分组冒出来，用户点开分组才能打开那本书。用户口径（2026-10-16）：「是分组的就显示分组」，
     * 与漫画搜索一致。</p>
     * <p>★只查 {@link #bookTitleByPath} 索引，绝不在这里 {@code lib.get(path)}：那是每本一次
     * 整表解析，组内几十本就把主线程拖住（2026-10-13「分组打不开」的同源问题）。</p>
     * @param q 已转小写的搜索关键字（空 = 不过滤，恒命中）
     */
    private boolean groupMatchesSearch(EbookGroup g, String q) {
        if (g == null) return false;
        if (q == null || q.isEmpty()) return true;
        if (g.getName() != null && g.getName().toLowerCase().contains(q)) return true;
        for (String path : g.getBookPaths()) {
            String title = bookTitleByPath.get(path);
            if (title != null && title.toLowerCase().contains(q)) return true;
        }
        return false;
    }

    /**
     * 重新加载分组，并把派生数据折算好写回同一批实例：
     * ① 拼贴书名（组内最前面最多 4 本的标题）；② 排序键（组内最后打开时间的最大值 / 文件大小之和）。
     * <p>电子书数据只有标题与大小（没有需要解码的封面图），折算纯内存计算，故同步做即可。</p>
     */
    private void refreshGroups() {
        allGroupList.clear();
        allGroupList.addAll(lib.getGroups());
        if (allGroupList.isEmpty()) return;
        Map<String, TxtBook> byPath = new HashMap<>();
        // ★顺手重建「路径 → 书名」索引：搜索态要判「这个分组里有没有书命中关键字」
        //   （见 groupMatchesSearch），每页每绑一次都现算就是纯浪费。
        bookTitleByPath.clear();
        for (TxtBook b : lib.getAll()) {
            byPath.put(b.getPath(), b);
            bookTitleByPath.put(b.getPath(), b.getTitle());
        }
        for (EbookGroup g : allGroupList) {
            long lastOpen = 0L;
            long totalSize = 0L;
            List<TxtBook> members = new ArrayList<>();
            for (String path : g.getBookPaths()) {
                TxtBook b = byPath.get(path);
                if (b == null) continue;   // 书已被删除：不计入统计，也不出现在拼贴里
                if (b.getLastOpenTime() > lastOpen) lastOpen = b.getLastOpenTime();
                totalSize += b.getSize();
                members.add(b);
            }
            // 拼贴顺序 = 组内「最近阅读」在前：读完组内一本再回到书架，分组缩略图的顺序要跟着变。
            // ★必须是稳定排序（Collections.sort 即 TimSort）—— 都没读过时 lastOpenTime 同为 0，
            //   稳定排序才能保持组内原有顺序，否则每次刷新拼贴都会莫名其妙换位。
            // ★只重排派生出来的拼贴，绝不动 g.getBookPaths()：那才是组内成员与手动拖动的唯一真相。
            Collections.sort(members, (x, y) -> Long.compare(y.getLastOpenTime(), x.getLastOpenTime()));
            List<String> titles = new ArrayList<>();
            // 只取前 4 个（GROUP_COVER_MAX_TITLES）—— 与 EbookBookAdapter.GROUP_COVER_MAX 是同一个数，改要一起改
            for (int i = 0; i < members.size() && titles.size() < GROUP_COVER_MAX_TITLES; i++) {
                titles.add(members.get(i).getTitle());
            }
            g.setSortStats(lastOpen, totalSize);
            g.setCoverTitles(titles);
        }
    }

    private EbookGroup findGroupById(String id) {
        if (id == null) return null;
        for (EbookGroup g : allGroupList) {
            if (id.equals(g.getId())) return g;
        }
        return lib.findGroup(id);
    }

    /** 数据改动后的统一收尾：重载分组 → 重绑各页 → 刷新标签计数。 */
    private void refreshAfterDataChange() {
        if (groupSelectionActive) exitGroupSelectionMode();
        else if (sel.active) exitSelectionMode();
        refreshGroups();
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
        refreshTabCounts();
    }

    /** 当前视图大小下的列数（列表模式返回 1）。 */
    private int gridSpan() {
        if (ebookSettings != null && ebookSettings.listMode) return 1;
        int span = (ebookSettings != null && ebookSettings.viewSize >= 2) ? ebookSettings.viewSize : 3;
        return Math.max(1, span);
    }

    /**
     * 当前「视图大小」下的网格列宽（px）：只由<b>屏幕宽 / 列数 / 页面内边距</b>决定，
     * 与任何 View 的实测宽度无关。书架页网格与分组浮层宫格统一用它，保证两处卡片同宽。
     */
    private int gridColumnWidthPx() {
        int span = Math.max(1, gridSpan());
        float density = getResources().getDisplayMetrics().density;
        int rvPadding = Math.round(PAGE_RV_PADDING_DP * density) * 2;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        return Math.max(1, (screenW - rvPadding) / span);
    }

    // ==================== ViewPager2 适配（每页一个书架网格） ====================

    private class ShelfPageHolder extends RecyclerView.ViewHolder {
        RecyclerView recycler;
        TextView empty;
        EbookBookAdapter adapter;
        int pageIndex = -1;
        // 本页的分组混排列表（与适配器共享同一实例，每次绑定 clear + addAll）
        final List<EbookGroup> groupList = new ArrayList<>();
        // 本页的长按拖动（每页一个，只作用于本页 RecyclerView —— 天然满足「拖动区域只能在当前书架内」）
        ItemTouchHelper dragHelper;
        EbookPageDragCallback dragCallback;
        RecyclerView dragAttachedRecyclerView;

        ShelfPageHolder(View v) {
            super(v);
            recycler = v.findViewById(R.id.ebook_page_recycler);
            empty = v.findViewById(R.id.ebook_page_empty);
            boolean listMode = ebookSettings != null && ebookSettings.listMode;
            if (listMode) {
                recycler.setLayoutManager(new LinearLayoutManager(requireContext()));
            } else {
                int span = (ebookSettings != null && ebookSettings.viewSize >= 2) ? ebookSettings.viewSize : 3;
                recycler.setLayoutManager(new GridLayoutManager(requireContext(), span));
            }
            adapter = new EbookBookAdapter(requireContext(), new ArrayList<TxtBook>(),
                    EbookLibraryFragment.this, sel, ebookSettings);
            adapter.setListMode(listMode);
            recycler.setAdapter(adapter);
        }

        /** 当前「视图大小」下的网格列宽（px）：只由屏幕宽 / 列数 / RecyclerView 的 8dp 内边距决定。 */
        int gridColumnWidthPx() {
            if (ebookSettings != null && ebookSettings.listMode) return 0;   // 列表模式不固定尺寸
            return EbookLibraryFragment.this.gridColumnWidthPx();
        }
    }

    private class ShelfPagerAdapter extends RecyclerView.Adapter<ShelfPageHolder> {
        @NonNull
        @Override
        public ShelfPageHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.ebook_pager_page, parent, false);
            return new ShelfPageHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull ShelfPageHolder h, int position) {
            while (holders.size() <= position) holders.add(null);
            holders.set(position, h);
            h.pageIndex = position;

            List<TxtBook> list = computeBooks(position);
            h.adapter.setSortType(ebookSettings != null ? ebookSettings.ebookSort : 0);
            // 分组与电子书混排：先给分组列表（同一批实例的引用），再给电子书列表
            h.groupList.clear();
            h.groupList.addAll(groupsForPage(position));
            h.adapter.setGroups(h.groupList);
            h.adapter.setBooks(list);
            // ★网格条目尺寸只由「视图大小」算出的固定列宽决定（不随实测尺寸漂移）
            h.adapter.setFixedItemWidth(h.gridColumnWidthPx());
            // ★每页 RecyclerView 的底色在「每次绑定」重申一遍：它原先只在 applyEbookTheme 里
            //   遍历 holders 时设一次，ViewHolder 一旦被重建（新 inflate 的页面），新 RecyclerView
            //   的背景是空的 —— 书架空白区就会透出布局里那层深色兜底，表现为「点几下之后整片变黑」。
            h.recycler.setBackgroundColor(currentListBg());
            setupItemDrag(h);

            boolean empty = h.adapter.getDisplayedCount() == 0;
            h.empty.setVisibility(empty ? View.VISIBLE : View.GONE);
            h.empty.setText(searchQuery.isEmpty()
                    ? getString(R.string.ebook_empty_shelf)
                    : getString(R.string.ebook_empty_search));
        }

        @Override
        public int getItemCount() {
            return pages.size();
        }
    }

    private ShelfPageHolder currentHolder() {
        int i = pager.getCurrentItem();
        if (i >= 0 && i < holders.size()) return holders.get(i);
        return null;
    }

    // ==================== 多选：BookActionListener ====================

    @Override
    public void onOpen(TxtBook book) {
        openReader(book.getPath());
    }

    @Override
    public void onSelectionModeEnter() {
        // 分组浮层开着时，能触发这个回调的一定是组内列表（书架上那几页被浮层盖住、点不到）：
        // 走「组内多选」（底栏在分组面板里），否则是书架页多选（底栏在屏幕底部）。
        if (isGroupOverlayOpen()) {
            enterGroupSelectionMode();
            return;
        }
        enterSelectionMode();
        // ★与 onGroupLongClickEnterSelection 对称：长按单本电子书进入多选同样要重绑一次，
        // 让同页的分组条目把收藏星标一并置为禁用态，
        // 否则分组身上留着的还是「点一下打开分组」的普通态监听器。
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
    }

    @Override
    public void onSelectionChanged() {
        if (groupSelectionActive) updateGroupSelCount();
        else updateSelCount();
    }

    /** 点击分组卡片 = 打开分组浮层 */
    @Override
    public void onGroupClick(EbookGroup group) {
        openGroupOverlay(group);
    }

    /**
     * 普通态长按分组卡片 = 只进多选（适配器已把该分组加进选择集）。
     * <p>★这里<b>不能</b>写 {@code if (sel.active) return;} 早退：{@code sel} 就是适配器持有的那个
     * 选择状态实例，适配器在回调前已经把它置为 active，判一下就恒为 true ——
     * 结果底栏永远不会出现（表现为「长按分组没有任何多选菜单、底部按钮没出来」），
     * 而选择态又已经是 active，之后长按单本电子书也只会去走「升级拖动」分支，
     * 像是长按电子书失效了。{@link #enterSelectionMode()} 本身是幂等的，直接调即可。</p>
     */
    @Override
    public void onGroupLongClickEnterSelection(EbookGroup group) {
        enterSelectionMode();
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
    }

    /** 点击分组卡片上的收藏星标 */
    @Override
    public void onGroupFavoriteClick(EbookGroup group) {
        toggleGroupFavorite(group);
    }

    /** 点击单本电子书封面右下角的收藏星标（与漫画卡片同一套逻辑） */
    @Override
    public void onBookFavoriteClick(TxtBook book) {
        toggleBookFavorite(book);
    }

    private void enterSelectionMode() {
        sel.active = true;
        if (actionBar != null) actionBar.setVisibility(View.VISIBLE);
        // 左上角标题栏一次到位（长按进入时适配器已把该条加进选择集，count 直接取真实值）
        if (host != null) host.onEbookSelectionModeChanged(true, sel.selected.size());
    }

    private void exitSelectionMode() {
        sel.active = false;
        sel.selected.clear();
        if (actionBar != null) actionBar.setVisibility(View.GONE);
        if (host != null) host.onEbookSelectionModeChanged(false, 0);
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
    }

    /** 供外部（MainActivity 切换标签时）取消多选，避免状态残留 */
    public void cancelSelection() {
        if (groupSelectionActive) exitGroupSelectionMode();
        else if (sel.active) exitSelectionMode();
    }

    /** 电子书搜索是否激活（供 MainActivity 返回键判断） */
    public boolean isSearchActive() {
        return searchQuery != null && !searchQuery.isEmpty();
    }

    /** 电子书自身搜索栏（悬浮球「搜索电子书」入口）是否可见，供 MainActivity 判定返回键/叉叉关闭 */
    public boolean isSearchBarVisible() {
        return searchBar != null && searchBar.getVisibility() == View.VISIBLE;
    }

    /** 应用全局昼夜状态：弹窗统一样式与漫画一致（跟随 ComicStorage 的 darkMode） */
    private boolean isAppDark() {
        return host != null ? host.isAppDarkMode() : true;
    }

    /** 多选计数变化：同步左上角标题栏的「已选 N 本」（由 MainActivity 的批量操作标题栏显示） */
    private void updateSelCount() {
        if (host != null && sel.active) host.onEbookSelectionModeChanged(true, sel.selected.size());
    }

    // ==================== 底栏按钮 ====================

    private void setupActionBar() {
        btnAll = actionBar.findViewById(R.id.ebook_sel_all);
        btnMove = actionBar.findViewById(R.id.ebook_sel_move);
        btnDelete = actionBar.findViewById(R.id.ebook_sel_delete);
        btnCancel = actionBar.findViewById(R.id.ebook_sel_cancel);
        btnAll.setOnClickListener(v -> selectAllOnCurrentPage());
        btnMove.setOnClickListener(v -> moveSelected());
        btnDelete.setOnClickListener(v -> deleteSelected());
        btnCancel.setOnClickListener(v -> exitSelectionMode());
    }

    /**
     * 多选底栏按钮样式：与漫画底栏同形（10dp 圆角、等宽、40dp 高），
     * 底色取电子书主题色 accent，文字色按 accent 的深浅自动取「白 / 近黑」——
     * 同时满足「按钮色与页面背景有区分」与「文字色与按钮色配套」。
     * 切换日/夜或改主题色（{@link #pickAccent}）时由 {@link #applyEbookTheme()} 统一刷新。
     */
    private void applyActionBarStyle(int accent) {
        boolean darkFill = isColorDark(accent);
        int textColor = darkFill ? 0xFFFFFFFF : 0xFF1B1B1B;    // 深底配白字、浅底配近黑字
        int rippleColor = darkFill ? 0x40FFFFFF : 0x40000000; // 按下反馈：同底色的反色，40% 透明度
        styleActionButton(btnAll, accent, textColor, rippleColor);
        styleActionButton(btnMove, accent, textColor, rippleColor);
        styleActionButton(btnDelete, accent, textColor, rippleColor);
        styleActionButton(btnCancel, accent, textColor, rippleColor);
    }

    /** 给一个底栏按钮套上「圆角实底 + 配套文字色」 */
    private void styleActionButton(Button btn, int fill, int textColor, int rippleColor) {
        if (btn == null) return;
        btn.setTextColor(textColor);
        // ★每个按钮各建一个 Drawable：Drawable 带 bounds/callback，四个按钮共用一个会互相踩
        btn.setBackground(roundedButtonBg(fill, rippleColor));
    }

    /**
     * 圆角实底按钮背景：10dp 圆角（与漫画 {@code batch_button_bg} 同形）+ 按下水波纹。
     * mask 用同圆角的白色实心，把波纹限制在圆角内（否则四角会溢出成方角波纹）。
     */
    private Drawable roundedButtonBg(int fill, int rippleColor) {
        float radius = 10 * getResources().getDisplayMetrics().density;
        return new RippleDrawable(ColorStateList.valueOf(rippleColor),
                roundedAllDrawable(fill, radius),
                roundedAllDrawable(0xFFFFFFFF, radius));
    }

    private void selectAllOnCurrentPage() {
        ShelfPageHolder h = currentHolder();
        if (h == null) return;
        h.adapter.selectAll();   // 分组与电子书同权，都算一项
        updateSelCount();
    }

    /** 当前选择集里的电子书路径（不含分组） */
    private List<String> selectedBookPaths() {
        List<String> out = new ArrayList<>();
        for (String key : sel.selected) {
            if (key != null && !EbookBookAdapter.isGroupKey(key)) out.add(key);
        }
        return out;
    }

    /** 当前选择集里的分组（不含电子书） */
    private List<EbookGroup> selectedGroups() {
        List<EbookGroup> out = new ArrayList<>();
        for (String key : sel.selected) {
            String id = EbookBookAdapter.groupIdOf(key);
            if (id == null || id.isEmpty()) continue;
            EbookGroup g = findGroupById(id);
            if (g != null) out.add(g);
        }
        return out;
    }

    /** 当前页对应的真实书架 id（「全部 / 未分类」返回空串 = 未分类）。 */
    private String currentShelfIdOrEmpty() {
        if (pager == null || pages == null) return "";
        int cur = pager.getCurrentItem();
        if (cur < 0 || cur >= pages.size()) return "";
        String id = pages.get(cur).id;
        if (id == null || "all".equals(id) || "unshelved".equals(id)) return "";
        return id;
    }

    /** 当前页对应的书架名（用于文案：「移动到 XXX」） */
    private String currentShelfDisplayName() {
        if (pager == null || pages == null) return getString(R.string.ebook_shelf_unshelved);
        int cur = pager.getCurrentItem();
        if (cur < 0 || cur >= pages.size()) return getString(R.string.ebook_shelf_unshelved);
        ShelfPage p = pages.get(cur);
        if ("all".equals(p.id) || "unshelved".equals(p.id)) return getString(R.string.ebook_shelf_unshelved);
        return p.name;
    }

    private void deleteSelected() {
        if (sel.selected.isEmpty()) {
            exitSelectionMode();
            return;
        }
        List<String> bookPaths = selectedBookPaths();
        List<EbookGroup> groups = selectedGroups();
        if (groups.isEmpty()) {
            // 没有分组：一条「同时删除本地文件」复选框 + 二次确认，
            // 与漫画 handleBatchDelete 的「纯漫画」分支完全同口径
            //（默认不勾 = 仅从书库移除、磁盘文件保留；勾了先弹不可恢复警告再删）。
            // ★复选框下方不输出任何说明文字（2026-10-10 用户要求，与漫画侧同口径）。
            final int n = bookPaths.size();
            GlassDialogs.showCheckable(requireContext(), isAppDark(), "确认删除",
                    buildBatchDeleteMessage(n, null),
                    "同时删除本地文件", false,
                    "删除", (deleteLocal) -> {
                        if (deleteLocal) {
                            // 勾选了「删除本地文件」→ 二次确认（本地删除不可恢复）
                            // 提示语与漫画 handleBatchDelete 纯漫画分支**逐字一致**
                            warnBeforeLocalDelete("你勾选了「同时删除本地文件」，这些文件将从磁盘永久删除且不可恢复。\n确定要继续吗？",
                                    () -> performBatchDelete(bookPaths, null, true, false));
                        } else {
                            // 未勾选 → 仅移除书库记录，直接执行
                            performBatchDelete(bookPaths, null, false, false);
                        }
                    }, "取消", null);
            return;
        }
        showBatchDeleteWithGroupChoice(bookPaths, groups);
    }

    /**
     * 删除选中项（<b>含分组时</b>）：两个互斥单选 + 一个复选。
     * <p>单选①【默认】删除分组以及组内电子书（保留文件）；单选②仅删除分组，组内电子书移动到当前书架。
     * 复选「同时删除本地文件」管的是「本次从书库移除掉的电子书」的磁盘文件（①下同时覆盖组内书；
     * ②下组内书只是移到书架、并未移除，故只作用于另外勾选的单本）。</p>
     * <p>⚠️ 用的是 {@link GlassDialogs#showCheckable} 的「自定义选项视图」重载：回调里那个 boolean 是
     * 内建复选框的状态（槽位已被自定义视图替换，恒为 false），真实选择必须在闭包里直接读
     * {@code keepMembersOption.isChecked()} / {@code deleteLocalBox.isChecked()}。</p>
     */
    private void showBatchDeleteWithGroupChoice(final List<String> bookPaths, final List<EbookGroup> groups) {
        final int selectedBookCount = bookPaths.size();
        final boolean dark = isAppDark();
        final String targetShelf = currentShelfDisplayName();

        RadioButton deleteAllOption = GlassDialogs.radioOption(requireContext(), dark,
                "删除分组以及组内电子书");
        RadioButton keepMembersOption = GlassDialogs.radioOption(requireContext(), dark,
                "仅删除分组，组内电子书移动到「" + targetShelf + "」");
        deleteAllOption.setChecked(true);   // ★默认项
        RadioGroup options = GlassDialogs.radioGroup(requireContext(), deleteAllOption, keepMembersOption);

        final CheckBox deleteLocalBox = new CheckBox(requireContext());
        deleteLocalBox.setText("同时删除本地文件");
        deleteLocalBox.setTextColor(dark ? 0xE6FFFFFF : 0xFF1C1B1F);
        deleteLocalBox.setTextSize(15);
        deleteLocalBox.setButtonTintList(android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(requireContext(), R.color.dialog_btn_blue)));

        // ★复选框下方不再输出任何说明文字（2026-10-10 用户要求，与漫画侧同口径）。
        //   但可用性联动必须保留：②「仅删除分组」下组内电子书是「移到书架」而不是移除，
        //   若一本单本都没选，勾它无事可做 → 置灰并清掉勾选。
        final Runnable refreshScope = () -> {
            boolean keepMembers = keepMembersOption.isChecked();
            if (keepMembers) {
                boolean usable = selectedBookCount > 0;
                deleteLocalBox.setEnabled(usable);
                deleteLocalBox.setAlpha(usable ? 1f : 0.4f);
                if (!usable) deleteLocalBox.setChecked(false);
            } else {
                deleteLocalBox.setEnabled(true);
                deleteLocalBox.setAlpha(1f);
            }
        };
        options.setOnCheckedChangeListener((rg, checkedId) -> refreshScope.run());

        LinearLayout choice = new LinearLayout(requireContext());
        choice.setOrientation(LinearLayout.VERTICAL);
        choice.addView(options, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        float density = getResources().getDisplayMetrics().density;
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = (int) (10 * density);
        choice.addView(deleteLocalBox, boxLp);
        refreshScope.run();   // 应用初始状态（默认选中第一项）

        GlassDialogs.showCheckable(requireContext(), dark, "确认删除",
                buildBatchDeleteMessage(bookPaths.size(), groups), choice,
                "删除", (checked) -> {
                    boolean keepMembers = keepMembersOption.isChecked();
                    boolean deleteLocal = deleteLocalBox.isChecked();
                    if (!deleteLocal) {
                        performBatchDelete(bookPaths, groups, false, !keepMembers);
                    } else if (keepMembers) {
                        warnBeforeLocalDelete("你勾选了「同时删除本地文件」，选中的 "
                                        + selectedBookCount + " 本电子书的文件将从磁盘永久删除且不可恢复。\n确定要继续吗？",
                                () -> performBatchDelete(bookPaths, groups, true, false));
                    } else {
                        warnBeforeLocalDelete("你选择了「删除分组以及组内电子书」并勾选了「同时删除本地文件」，"
                                        + "这些文件将从磁盘永久删除且不可恢复。\n确定要继续吗？",
                                () -> performBatchDelete(bookPaths, groups, true, true));
                    }
                }, "取消", null);
    }

    // 删除本地文件前的二次确认（不可恢复）
    private void warnBeforeLocalDelete(String text, GlassDialogs.Action onConfirm) {
        GlassDialogs.message(requireContext(), isAppDark(), "警告", text,
                "仍要删除", onConfirm, "取消", null);
    }

    // 批量删除确认框的正文：分组怎么处理由单选问，正文只说清「选中了什么」
    private TextView buildBatchDeleteMessage(int bookCount, List<EbookGroup> groups) {
        boolean hasGroups = groups != null && !groups.isEmpty();
        String body;
        if (!hasGroups) {
            body = "确定要删除选中的 " + bookCount + " 本电子书吗？";
        } else {
            int memberCount = 0;
            for (EbookGroup g : groups) memberCount += g.getBookCount();
            StringBuilder sb = new StringBuilder();
            if (bookCount > 0) {
                sb.append("选中的 ").append(bookCount).append(" 本电子书将被移除。\n");
            }
            sb.append("选中的 ").append(groups.size()).append(" 个分组（组内共 ")
                    .append(memberCount).append(" 本电子书），请选择处理方式：");
            body = sb.toString();
        }
        TextView msg = new TextView(requireContext());
        msg.setText(body);
        msg.setTextColor(isAppDark() ? 0xFFFFFFFF : 0xFF333333);
        msg.setTextSize(15);
        msg.setLineSpacing(6, 1);
        return msg;
    }

    /**
     * 执行批量删除（★后台执行，立即返回）。
     * <p>为什么要后台：删除要「读整表 + 写整表」（书库表 + 分组表）并逐个删本地文件，
     * 几百本跑在主线程就是「卡着不动、连返回都点不了」。现在主线程只显示底部非模态的
     * 「正在删除中…」胶囊，用户可以照常操作别的功能，删完再刷新列表并弹结果提示。</p>
     *
     * @param deleteLocal        是否同时删除本地文件，作用于本次从书库移除的<b>所有</b>电子书：
     *                           用户磁盘上的原文件会先写一份删除记录再删（与漫画同口径、不可恢复），
     *                           应用自己复制的私有副本直接删
     * @param deleteGroupMembers true = 分组连同组内电子书一起从书库移除；false = 仅解散分组，组内书落到当前书架
     */
    private void performBatchDelete(final List<String> bookPaths, final List<EbookGroup> groups,
                                    final boolean deleteLocal, final boolean deleteGroupMembers) {
        if (isEbookBusy()) {
            // 上一批（导入 / 删除）还在跑：不并发、也不阻塞，只提示一句
            FileUtils.makeText(requireContext(), getString(R.string.ebook_busy_wait));
            return;
        }
        // ★这些必须先在主线程取好快照，后台只吃纯数据：
        //   currentShelfIdOrEmpty() 读的是当前页签（ViewPager 状态）；groups 的成员列表也可能随时被改。
        final String targetShelfId = currentShelfIdOrEmpty();
        final List<String> groupIds = new ArrayList<>();
        final List<String> memberPaths = new ArrayList<>();
        if (groups != null) {
            for (EbookGroup g : groups) {
                groupIds.add(g.getId());
                memberPaths.addAll(g.getBookPaths());
            }
        }
        final int bookCount = (bookPaths == null) ? 0 : bookPaths.size();
        if (bookCount == 0 && groupIds.isEmpty()) return;

        deleteBusy = true;
        deleteRefreshPending = false;
        showBusy(getString(R.string.ebook_deleting));
        final Context appCtx = requireContext().getApplicationContext();
        ebookIoExecutor.execute(() -> {
            // ★整个后台删除必须包 try-catch（漫画侧 performBatchDelete 就是这么写的）：
            //   否则任何一步抛异常都会静默吞在 executor 线程里 —— 界面不刷新、也不弹结果提示，
            //   用户看到的只是「点了删除，什么反应都没有」，极难排查。
            String tip;
            try {
                tip = doBatchDeleteInBackground(appCtx, bookPaths, groupIds, memberPaths,
                        deleteLocal, deleteGroupMembers, targetShelfId);
            } catch (Exception e) {
                android.util.Log.e("EbookLibraryFragment", "批量删除失败", e);
                tip = "删除失败：" + e.getMessage();
            }
            final String finalTip = tip;
            uiHandler.post(() -> onBatchDeleteFinished(finalTip));
        });
    }

    /** 后台线程执行：删书（可选连文件）→ 处理分组 → 拼结果提示。只碰数据，绝不碰 View。 */
    private String doBatchDeleteInBackground(Context ctx, List<String> bookPaths, List<String> groupIds,
                                             List<String> memberPaths, boolean deleteLocal,
                                             boolean deleteGroupMembers, String targetShelfId) {
        // 后台用一份自己的库管理实例（TxtLibraryManager 无内存缓存，每次直接读写 SP，故与主线程实例等价）
        TxtLibraryManager bg = new TxtLibraryManager(ctx);
        final int bookCount = (bookPaths == null) ? 0 : bookPaths.size();
        // ★收集「本地文件没删掉」的清单：deleteBooks 会返回删不掉的文件路径（空 = 全删成功），
        //   以前这个结果被丢掉，失败时用户只看到「已删除（含本地文件）」的假象。
        List<String> failedLocal = new ArrayList<>();
        // 1) 选中的单本：批量移除（只「读整表 + 写整表」各一次，并顺手从分组里摘掉）
        if (bookCount > 0) failedLocal.addAll(bg.deleteBooks(bookPaths, deleteLocal));
        // 2) 选中的分组
        if (!groupIds.isEmpty()) {
            if (deleteGroupMembers) {
                // 「删除分组以及组内电子书」：组内成员同样走批量移除，最后删分组记录
                if (!memberPaths.isEmpty()) failedLocal.addAll(bg.deleteBooks(memberPaths, deleteLocal));
            } else {
                // 「仅解散分组」：只删分组记录，组内电子书显式对齐归属到当前书架（未分类页 → 未分类），
                // 否则首页/跨书架建组留下的成员会落到别的书架，用户看到的就不是「移动到书架」
                if (!memberPaths.isEmpty()) bg.setBooksShelf(memberPaths, targetShelfId);
            }
            for (String id : groupIds) bg.deleteGroup(id);
        }
        return buildDeleteTip(bookCount, groupIds.size(), deleteLocal, deleteGroupMembers,
                failedLocal.size());
    }

    /** 删除收尾（主线程）：刷新界面 + 结果提示。界面若已不在 → 置标记，等 onResume 补刷。 */
    private void onBatchDeleteFinished(String tip) {
        deleteBusy = false;
        if (!isAdded() || getView() == null) {
            deleteRefreshPending = true;
            return;
        }
        hideBusy();
        refreshAfterDataChange();
        if (tip != null && !tip.isEmpty()) FileUtils.makeText(requireContext(), tip);
    }

    /** 删除结果提示（口径与改造前一致）。只在后台拼字面量与已算好的数字，不碰资源与 View。 */
    private static String buildDeleteTip(int bookCount, int groupCount,
                                         boolean deleteLocal, boolean deleteGroupMembers,
                                         int failedLocalCount) {
        StringBuilder tip = new StringBuilder();
        if (bookCount > 0) {
            tip.append("已删除 ").append(bookCount).append(" 本电子书")
                    .append(deleteLocal ? "（含本地文件）" : "");
        }
        if (groupCount > 0) {
            if (tip.length() > 0) tip.append("，");
            if (deleteGroupMembers) {
                tip.append("已删除 ").append(groupCount).append(" 个分组（含组内电子书")
                        .append(deleteLocal ? "及本地文件" : "，本地文件已保留").append("）");
            } else {
                tip.append("已解散 ").append(groupCount).append(" 个分组（电子书已移至书架）");
            }
        }
        // ★删不掉的文件要如实说出来：Android 11+ 上没有「所有文件访问」权限时
        //   File.delete() 会静默失败，只提示「已删除（含本地文件）」会让用户以为磁盘上也没了。
        if (failedLocalCount > 0) {
            if (tip.length() > 0) tip.append("；");
            tip.append(failedLocalCount)
                    .append(" 个文件未能删除（请检查是否已开启「所有文件访问」权限）");
        }
        return tip.toString();
    }

    private void moveSelected() {
        if (sel.selected.isEmpty()) {
            exitSelectionMode();
            return;
        }
        // 与漫画「移动到书架」同款：底部抽屉（dialog_move_sheet + 搜索 + 收藏星标），点击即移动
        showMoveToShelfSheet();
    }

    /**
     * 移动到书架：底部抽屉，与漫画「移动到书架」完全同款样式与功能——
     * 复用 dialog_move_sheet / item_sheet_shelf 布局，标题、搜索框、列表一致；
     * 首位「未分类」等同漫画「首页」（取消上架），其余为各书架（收藏显示金色星标 + 书籍数）；
     * 点选条目即把选中的书移动到对应书架并退出多选。
     */
    private void showMoveToShelfSheet() {
        final List<EbookShelf> allShelves = new ArrayList<>(lib.getShelves());
        final List<EbookShelf> display = new ArrayList<>();
        final List<String> targetIds = new ArrayList<>();   // null 表示「未分类」（等同漫画「首页」）

        BottomSheetDialog sheet = MaterialDialogs.bottomSheet(
                (AppCompatActivity) requireActivity(), isAppDark());
        Context themed = new ContextThemeWrapper(requireContext(),
                isAppDark() ? R.style.ThemeOverlay_App_BottomSheet : R.style.ThemeOverlay_App_BottomSheet_Light);
        View content = LayoutInflater.from(themed).inflate(R.layout.dialog_move_sheet, null);
        ((TextView) content.findViewById(R.id.sheet_title)).setText(R.string.ebook_move_to_shelf);
        EditText searchEdit = content.findViewById(R.id.search_edit);
        RecyclerView listView = content.findViewById(R.id.bookshelf_list);

        // 列表高度上限：内容过多时固定为屏幕 55% 可滚动，数据少时抽屉自然贴合
        int maxListHeight = (int) (getResources().getDisplayMetrics().heightPixels * 0.55f);
        ViewGroup.LayoutParams lp = listView.getLayoutParams();
        listView.setLayoutManager(new LinearLayoutManager(requireContext()));

        final RecyclerView.Adapter<RecyclerView.ViewHolder> adapter =
                new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override
            public int getItemCount() { return display.size(); }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int vt) {
                View v = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_sheet_shelf, parent, false);
                return new RecyclerView.ViewHolder(v) {};
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder h, int pos) {
                EbookShelf s = display.get(pos);
                ImageView icon = h.itemView.findViewById(R.id.row_icon);
                TextView text = h.itemView.findViewById(R.id.row_text);
                String targetId = targetIds.get(pos);
                if (targetId == null) {
                    // 未分类（等同漫画「首页」）
                    icon.setVisibility(View.GONE);
                    text.setText(getString(R.string.ebook_shelf_unshelved) + " (" + countFor("unshelved") + ")");
                } else {
                    if (s != null && s.isFavorite()) {
                        icon.setVisibility(View.VISIBLE);
                        icon.setImageResource(R.drawable.ic_star_filled);
                        icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                                ContextCompat.getColor(requireContext(), R.color.star_yellow)));
                    } else {
                        icon.setVisibility(View.GONE);
                    }
                    text.setText(s.getName() + " (" + countFor(s.getId()) + ")");
                }
                h.itemView.setOnClickListener(v -> {
                    int p = h.getAdapterPosition();
                    if (p < 0 || p >= display.size()) return;
                    String t = targetIds.get(p);
                    String label = (t == null) ? getString(R.string.ebook_shelf_unshelved) : display.get(p).getName();
                    String targetShelf = (t == null) ? "" : t;
                    // 单本电子书：直接改归属
                    for (String path : new HashSet<>(selectedBookPaths())) {
                        lib.setBookShelf(path, targetShelf);
                    }
                    // 分组：改分组归属，并把组内成员逐个对齐（与漫画「移动分组」同一套规则，
                    // 否则解散分组后成员会落到别的书架）
                    List<EbookGroup> groups = selectedGroups();
                    for (EbookGroup g : groups) {
                        g.setShelfId(targetShelf);
                        lib.updateGroup(g);
                        for (String path : new ArrayList<>(g.getBookPaths())) {
                            lib.setBookShelf(path, targetShelf);
                        }
                    }
                    sheet.dismiss();
                    refreshAfterDataChange();
                    FileUtils.makeText(requireContext(), getString(R.string.ebook_moved, label));
                });
            }
        };
        listView.setAdapter(adapter);

        Runnable fill = () -> {
            String q = searchEdit.getText().toString().trim().toLowerCase();
            display.clear();
            targetIds.clear();
            // 未分类（等同漫画「首页」）始终置顶
            display.add(null);
            targetIds.add(null);
            for (EbookShelf s : allShelves) {
                if (q.isEmpty() || s.getName().toLowerCase().contains(q)) {
                    display.add(s);
                    targetIds.add(s.getId());
                }
            }
            adapter.notifyDataSetChanged();
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            listView.setLayoutParams(lp);
            listView.post(() -> {
                int contentH = listView.getHeight();
                if (contentH > maxListHeight) {
                    lp.height = maxListHeight;
                    listView.setLayoutParams(lp);
                }
            });
        };
        fill.run();

        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { fill.run(); }
            @Override public void afterTextChanged(Editable s) { }
        });

        sheet.setContentView(content);
        sheet.show();
    }

    // ==================== 分组浮层（书架 -> 分组 -> 单本电子书） ====================
    //
    // 说明：分组不是独立 Activity / Fragment，而是 activity_main.xml 里 <include> 进来的浮层
    //（@id/ebook_group_overlay，声明在最后 = z 序最高；顶边约束在工具栏下沿 = 覆盖整块书架区，
    //  工具栏仍可见）。所以「进入分组 / 退回书架」都没有页面跳转，返回键与返回按钮都只是隐藏浮层；
    // 组内列表只上下滚动，不会左右滑动切换。
    // 组内不提供「添加电子书」「再建分组」入口 —— 分组只有一层，往分组加书请回书架把书拖到分组卡片上。

    /** 初始化浮层：找视图 + 绑事件 + 建组内适配器。由 onCreateView 调用一次。 */
    private void setupGroupOverlay(View root) {
        if (root == null) return;
        // 浮层已上移到 Activity 视图树（工具栏下沿 → 屏幕底），从 Activity 里找，不再从本 Fragment 的 root 找。
        groupOverlay = requireActivity().findViewById(R.id.ebook_group_overlay);
        if (groupOverlay == null) {
            // 布局里还没 include 浮层：分组功能不可用，但不影响书架本身
            return;
        }
        groupOverlayScrim = groupOverlay.findViewById(R.id.ebook_group_overlay_scrim);
        groupPanel = groupOverlay.findViewById(R.id.ebook_group_panel);
        groupTopBar = groupOverlay.findViewById(R.id.ebook_group_top_bar);
        groupSearchRow = groupOverlay.findViewById(R.id.ebook_group_search_row);
        groupSearchBox = groupOverlay.findViewById(R.id.ebook_group_search_box);
        groupSearchIcon = groupOverlay.findViewById(R.id.ebook_group_search_icon);
        groupTitleArea = groupOverlay.findViewById(R.id.ebook_group_title_area);
        groupOverlayTitle = groupOverlay.findViewById(R.id.ebook_group_overlay_title);
        groupOverlayCount = groupOverlay.findViewById(R.id.ebook_group_overlay_count);
        groupEmptyView = groupOverlay.findViewById(R.id.ebook_group_empty);
        groupSearchEdit = groupOverlay.findViewById(R.id.ebook_group_search);
        groupFavoriteButton = groupOverlay.findViewById(R.id.ebook_group_overlay_favorite);
        groupRenameButton = groupOverlay.findViewById(R.id.ebook_group_overlay_rename);
        groupRecycler = groupOverlay.findViewById(R.id.ebook_group_recycler);
        groupBatchBar = groupOverlay.findViewById(R.id.ebook_group_batch_bar);
        groupSelAllButton = groupOverlay.findViewById(R.id.ebook_group_sel_all);
        groupSelMoveButton = groupOverlay.findViewById(R.id.ebook_group_sel_move);
        groupSelDeleteButton = groupOverlay.findViewById(R.id.ebook_group_sel_delete);
        groupSelCancelButton = groupOverlay.findViewById(R.id.ebook_group_sel_cancel);

        // 分组浮层里的垂直滚动条：与书架那条同一套外观与交互（首/末页按钮 + 拖动滑杆 + 左右切换 +
        // 列表滚动停止 3 秒自动隐藏），浮在组内列表区之上。
        // ★左右位置与书架那条共用同一份偏好：ComicStorage 存的就是默认 SharedPreferences。
        final ComicStorage scrollbarPrefs = new ComicStorage(requireContext());
        groupScrollbar = OverlayScrollbar.create(groupOverlay,
                () -> groupRecycler,
                new OverlayScrollbar.SidePrefs() {
                    @Override
                    public boolean isOnRight() {
                        return scrollbarPrefs.loadScrollbarOnRight();
                    }

                    @Override
                    public void save(boolean onRight) {
                        scrollbarPrefs.saveScrollbarOnRight(onRight);
                    }
                });

        // 点面板之外的遮罩 = 退回书架
        if (groupOverlayScrim != null) {
            groupOverlayScrim.setOnClickListener(v -> closeGroupOverlay());
        }
        ImageButton back = groupOverlay.findViewById(R.id.ebook_group_back);
        if (back != null) back.setOnClickListener(v -> closeGroupOverlay());
        // 标题区整体可点：顶栏既要显示分组名，也要能直接改名
        if (groupTitleArea != null) {
            groupTitleArea.setOnClickListener(v -> {
                if (currentGroup == null) return;
                if (groupSelectionActive) return;   // 组内多选中：标题区不再改名
                renameGroup(currentGroup);
            });
        }
        if (groupRenameButton != null) {
            groupRenameButton.setOnClickListener(v -> {
                if (currentGroup == null) return;
                if (groupSelectionActive) return;   // 组内多选中：重命名按钮已收起，这里兜底
                renameGroup(currentGroup);
            });
        }
        // 顶栏收藏星标：分组与单本电子书一样可收藏
        if (groupFavoriteButton != null) {
            groupFavoriteButton.setOnClickListener(v -> {
                if (currentGroup == null) return;
                if (groupSelectionActive) return;   // 组内多选中：收藏按钮已收起，这里兜底
                toggleGroupFavorite(currentGroup);
            });
        }
        // 搜索：按书名实时过滤组内电子书
        if (groupSearchEdit != null) {
            // ★先摘掉上一次注册的那一个：浮层视图归 Activity 所有，本方法在 Fragment 视图每次重建
            //  （切页签 = replace 自身）都会跑一遍，不摘就会越积越多，且旧的会指向已销毁的实例。
            if (groupSearchWatcher != null) {
                groupSearchEdit.removeTextChangedListener(groupSearchWatcher);
            }
            groupSearchWatcher = new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                    // 状态恢复时系统会用保存的文本回调一次 setText，那时本 Fragment 可能已不在宿主上
                    if (!isAdded()) return;
                    String q = (s == null) ? "" : s.toString().trim();
                    if (groupAdapter != null) groupAdapter.setSearchQuery(q);
                    updateGroupEmptyState();
                }
                @Override public void afterTextChanged(Editable s) { }
            };
            groupSearchEdit.addTextChangedListener(groupSearchWatcher);
        }

        // 组内列表：与书架页共用同一套设置与「多选状态」实例，长按同样直接进入多选
        //（底栏换成面板自带的 @id/ebook_group_batch_bar，见 onSelectionModeEnter）。
        groupAdapter = new EbookBookAdapter(requireContext(), groupBookList, this, sel, ebookSettings);
        // ★必须同步排序方式：适配器内部会按自己的 sortType 重排显示顺序（列表为空时也一样），
        //  不设的话组内列表就永远按默认「名称正序」显示，不跟着书架的排序方式走。
        groupAdapter.setSortType(ebookSettings != null ? ebookSettings.ebookSort : 0);
        if (groupRecycler != null) groupRecycler.setAdapter(groupAdapter);
        // 组内多选底栏四按钮：全选 / 移出分组 / 删除 / 取消。
        // 「移出分组」把选中的电子书退回书架（分组只有一层，没有别的去处），点它先弹确认框。
        if (groupSelAllButton != null) {
            groupSelAllButton.setOnClickListener(v -> {
                if (groupAdapter != null) groupAdapter.selectAll();
            });
        }
        if (groupSelMoveButton != null) groupSelMoveButton.setOnClickListener(v -> moveSelectedOutOfGroup());
        if (groupSelDeleteButton != null) groupSelDeleteButton.setOnClickListener(v -> deleteSelectedInGroup());
        if (groupSelCancelButton != null) groupSelCancelButton.setOnClickListener(v -> exitGroupSelectionMode());
        setupGroupRecyclerView();
        applyGroupPanelHeight();
        applyGroupOverlayTheme();
    }

    /**
     * 浮层列表样式与书架页保持一致（列数 / 列表模式 / 固定尺寸都取自同一套设置）。
     * 每次打开分组前调用；只有布局参数真的变了才重建 LayoutManager，避免重复设置。
     */
    private void setupGroupRecyclerView() {
        if (groupRecycler == null || groupAdapter == null) return;
        boolean listMode = ebookSettings != null && ebookSettings.listMode;
        int span = gridSpan();
        if (groupRecycler.getLayoutManager() != null
                && listMode == groupListMode && span == groupColumnCount) {
            // 布局参数没变，只重申随设置变化的部分（尺寸必须每次重申，见适配器 applyFixedGridSize）
            groupAdapter.setListMode(listMode);
            groupAdapter.setFixedItemWidth(listMode ? 0 : gridColumnWidthPx());
            return;
        }
        groupListMode = listMode;
        groupColumnCount = span;
        if (listMode) {
            groupRecycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        } else {
            groupRecycler.setLayoutManager(new GridLayoutManager(requireContext(), span));
        }
        float density = getResources().getDisplayMetrics().density;
        int p = Math.round(PAGE_RV_PADDING_DP * density);
        groupRecycler.setPadding(p, p, p, p);
        groupRecycler.setClipToPadding(false);
        groupAdapter.setListMode(listMode);
        // 宫格：宽高钉死成「视图大小」算出的列宽（与书架页网格同宽）；列表：0 = 不固定，行式撑满
        groupAdapter.setFixedItemWidth(listMode ? 0 : gridColumnWidthPx());
    }

    /**
     * 浮层配色：面板沿用电子书书架的底色口径（自定义背景色优先，否则跟随昼夜），顶栏用主题色 + 白字；
     * 面板与顶栏都做「上圆角」，形成从底部升起的卡片（与漫画分组浮层、「所有书架」抽屉一致）。
     */
    private void applyGroupOverlayTheme() {
        if (groupOverlay == null || ebookSettings == null) return;
        boolean night = isAppDark();
        int panelColor = (ebookSettings.bgColor != -1)
                ? ebookSettings.bgColor
                : (night ? 0xFF1E1E1E : 0xFFFFFFFF);
        float density = getResources().getDisplayMetrics().density;
        // 面板顶边停在应用顶部蓝色工具栏的「下沿」（浮层顶约束 = top_toBottomOf=@id/toolbar），
        // 上面就是工具栏、不是屏幕边缘 —— 所以上圆角照常做 20dp，呈现「从底部升起的卡片」。
        float topRadius = 20 * density;

        if (groupPanel != null) {
            groupPanel.setBackground(roundedTopDrawable(panelColor, topRadius));
        }
        if (groupTopBar != null) {
            groupTopBar.setBackground(roundedTopDrawable(
                    ContextCompat.getColor(requireContext(), R.color.colorPrimary), topRadius));
        }
        // 搜索框：深色面板用半透明白底 + 浅文字，浅色面板用浅灰底 + 深文字。
        // ★底画在 box 上（不是外层 row）：row 只留白，这样搜索框与顶栏之间有一条真实间隙。
        boolean darkPanel = isColorDark(panelColor);
        if (groupSearchBox != null) {
            groupSearchBox.setBackground(roundedAllDrawable(
                    darkPanel ? 0x33FFFFFF : 0x14000000, 10 * density));
        }
        if (groupSearchIcon != null) {
            // 放大镜也跟着面板明暗走，否则浅色面板上是「白图标压白底」等于看不见
            groupSearchIcon.setColorFilter(darkPanel ? 0x99FFFFFF : 0x99000000);
        }
        if (groupSearchEdit != null) {
            groupSearchEdit.setTextColor(darkPanel ? Color.WHITE : 0xFF1C1B1F);
            groupSearchEdit.setHintTextColor(darkPanel ? 0x99FFFFFF : 0x99000000);
        }
        if (groupEmptyView != null) {
            groupEmptyView.setTextColor(darkPanel ? 0x99FFFFFF : 0x99000000);
        }
        updateGroupFavoriteIcon();
        // 列表背景/文字色也要跟着切（浮层可能正开着）
        if (groupAdapter != null) {
            // 与书架页同一口径：0 = 昼夜内置文字色；只有用户自定义过文字色才用它
            // （自定义文字色单独存在 shelfTextColor，不能拿 accent 顶替 —— 默认是主题亮红）
            groupAdapter.listTextColor =
                    (ebookSettings.shelfTextColor != -1) ? ebookSettings.shelfTextColor : 0;
            groupAdapter.notifyDataSetChanged();
        }
        // 组内多选底栏的按钮底色 = 电子书主题色（与书架底栏同一套现算规则）
        applyGroupActionBarStyle(ebookSettings.accent);
    }

    /**
     * 组内多选底栏按钮样式：与书架底栏**完全同一套**（10dp 圆角实底 + accent 底色 +
     * 按 accent 深浅自动配白/近黑字，见 {@link #applyActionBarStyle}）。
     * <p>★底栏本身是 transparent 底（面板会按昼夜/自定义背景上色，这一条要跟面板融为一体），
     * 所以按钮必须自己画实底，否则会「只有文字、没有按钮」。</p>
     */
    private void applyGroupActionBarStyle(int accent) {
        if (groupBatchBar == null) return;
        boolean darkFill = isColorDark(accent);
        int textColor = darkFill ? 0xFFFFFFFF : 0xFF1B1B1B;    // 深底配白字、浅底配近黑字
        int rippleColor = darkFill ? 0x40FFFFFF : 0x40000000; // 按下反馈：同底色的反色，40% 透明度
        styleActionButton(groupSelAllButton, accent, textColor, rippleColor);
        styleActionButton(groupSelMoveButton, accent, textColor, rippleColor);
        styleActionButton(groupSelDeleteButton, accent, textColor, rippleColor);
        styleActionButton(groupSelCancelButton, accent, textColor, rippleColor);
    }

    /** 上圆角矩形背景（面板 / 顶栏用；下方两角为直角，与屏幕底部贴合）。 */
    private GradientDrawable roundedTopDrawable(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadii(new float[]{radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f});
        return d;
    }

    /** 四角圆角矩形背景（搜索行底用）。 */
    private GradientDrawable roundedAllDrawable(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    /**
     * 书架背景虚化：把分组浮层以外的书架内容（标签页 + 书库列表 + 多选操作栏）做模糊
     * （API 31+ 的 RenderEffect）。低版本没有该 API，只靠面板外的遮罩压暗，效果降级但不影响功能。
     * 与漫画分组浮层 {@code MainActivity.applyBackgroundBlur} 同一套做法，让电子书分组弹窗
     * 看起来「盖到书架顶部、背后书架被毛玻璃糊掉」，与漫画一致。
     */
    private void applyBackgroundBlur(boolean on) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        ViewGroup root = (ViewGroup) getView();
        if (root == null) return;
        RenderEffect effect = null;
        if (on) {
            try {
                // 半径按密度换算成 px（12 左右在手机上有明显「毛玻璃」感且不太吃性能）
                float radius = 12 * getResources().getDisplayMetrics().density;
                effect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.MIRROR);
            } catch (Throwable t) {
                android.util.Log.w("EbookLibraryFragment", "创建背景模糊效果失败，仅使用遮罩", t);
                return;
            }
        }
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child == null || child == groupOverlay) continue; // 面板自身不模糊
            try {
                child.setRenderEffect(effect);
            } catch (Throwable t) {
                android.util.Log.w("EbookLibraryFragment", "应用背景模糊失败", t);
            }
        }
        // 顶部应用工具栏属于 Activity（不在本 Fragment 视图树里），单独对它设/清 RenderEffect，
        // 让电子书分组弹出时工具栏也「和漫画一样模糊」
        View appToolbar = requireActivity().findViewById(R.id.toolbar);
        if (appToolbar != null) {
            try {
                appToolbar.setRenderEffect(effect);
            } catch (Throwable t) {
                android.util.Log.w("EbookLibraryFragment", "应用工具栏模糊失败", t);
            }
        }
    }

    /** 分组浮层是否正打开着（供 MainActivity 的返回键判定） */
    public boolean isGroupOverlayOpen() {
        return groupOverlay != null && groupOverlay.getVisibility() == View.VISIBLE;
    }

    /**
     * 分组弹出时的「外围 chrome」开关：工具栏护栏显隐 + 隐藏添加悬浮球。
     *
     * <p>两样东西都属于 Activity（{@code toolbar} / {@code group_toolbar_guard} / {@code add_comic_button}
     * 都不在本 Fragment 的视图树里），所以统一转给
     * {@link com.comicreader.activities.MainActivity#setGroupToolbarGuardVisible(boolean)} 处理，
     * 漫画与电子书共用同一套逻辑，不会各漏一半。</p>
     */
    private void applyGroupOverlayChrome(boolean visible) {
        if (getActivity() instanceof com.comicreader.activities.MainActivity) {
            ((com.comicreader.activities.MainActivity) getActivity()).setGroupToolbarGuardVisible(visible);
        }
    }

    /** 打开分组浮层：载入组内电子书并滑入底部面板。 */
    private void openGroupOverlay(EbookGroup group) {
        if (groupOverlay == null || group == null) return;
        // 已经开着别的分组：先收起（避免两层面板叠着），收起完成前不打开新的
        if (groupOverlayClosing) return;
        currentGroup = group;
        // 每次打开都从干净的搜索状态开始，否则上一次的关键字会把新分组的列表过滤成空
        if (groupSearchEdit != null) groupSearchEdit.setText("");
        if (groupAdapter != null) groupAdapter.setSearchQuery("");
        // 上一次的组内多选若还残留（例如中途被收起过），先清干净再打开新的分组
        if (groupSelectionActive) exitGroupSelectionMode();
        setupGroupRecyclerView();   // 视图大小可能刚被改过，重新对齐布局
        updateGroupHeader();
        reloadGroupComics();
        // ★从书架搜索里点开的分组：把当前关键字带进组内搜索框 —— 用户搜的就是组内那本书，
        //   进面板就该直接看到它（否则要在几十本里再翻一遍）。
        //   只在这个分组「确实有书命中」时才带：组名命中但组内没有书命中就留空，
        //   否则面板会变成一个空列表（看着像「分组打不开」）。
        if (isSearchActive() && groupSearchEdit != null
                && groupMatchesSearch(group, searchQuery.toLowerCase())) {
            groupSearchEdit.setText(searchQuery);
        }
        // ★放在标题/数量都填好之后：顶栏高度这时才是最终值（面板按 wrap_content 定高，
        //   顶栏少算几 dp 会让动画起点的面板露出一条边）
        applyGroupPanelHeight();
        applyGroupOverlayTheme();
        showGroupOverlay();
    }

    /** 重新从存储读一次分组（名称/收藏/成员可能已变），再刷新浮层内容。 */
    private void refreshGroupOverlay() {
        if (currentGroup == null) return;
        EbookGroup latest = findGroupById(currentGroup.getId());
        if (latest == null) {
            FileUtils.makeText(requireContext(), getString(R.string.ebook_group_missing));
            closeGroupOverlay();
            return;
        }
        currentGroup = latest;
        updateGroupHeader();
        reloadGroupComics();
    }

    private void updateGroupHeader() {
        if (currentGroup == null) return;
        if (groupOverlayTitle != null) groupOverlayTitle.setText(currentGroup.getName());
        // 组内多选进行中：数量行让给「已选 N 本」，不能被「共 N 本」覆盖掉
        if (groupSelectionActive) {
            updateGroupSelCount();
        } else if (groupOverlayCount != null) {
            groupOverlayCount.setText(getString(R.string.ebook_group_count, currentGroup.getBookCount()));
        }
        updateGroupFavoriteIcon();
    }

    /** 顶栏收藏星标：已收藏 = 金色实心，未收藏 = 白色空心（顶栏是主题色底，两种颜色都清晰） */
    private void updateGroupFavoriteIcon() {
        if (groupFavoriteButton == null) return;
        boolean favorite = (currentGroup != null) && currentGroup.isFavorite();
        groupFavoriteButton.setImageResource(favorite
                ? R.drawable.ic_star_filled : R.drawable.ic_star_empty);
        groupFavoriteButton.setImageTintList(android.content.res.ColorStateList.valueOf(
                favorite ? ContextCompat.getColor(requireContext(), R.color.star_yellow) : Color.WHITE));
    }

    /** 空状态提示：区分「分组为空」「搜索无结果」 */
    private void updateGroupEmptyState() {
        // ★浮层是 Activity 的视图，可能在 Fragment 已经脱离宿主（被换掉 / 视图已销毁）时因状态恢复回调进来；
        //   一律先判宿主，避免 getString() → requireContext() 抛「not attached to a context」。
        if (!isAdded()) return;
        if (groupEmptyView == null) return;
        if (groupAdapter == null) {
            groupEmptyView.setVisibility(View.GONE);
            return;
        }
        if (groupAdapter.getDisplayedCount() > 0) {
            groupEmptyView.setVisibility(View.GONE);
            return;
        }
        String query = (groupSearchEdit == null || groupSearchEdit.getText() == null)
                ? "" : groupSearchEdit.getText().toString().trim();
        groupEmptyView.setText(query.isEmpty()
                ? getString(R.string.ebook_group_empty)
                : getString(R.string.ebook_empty_search));
        groupEmptyView.setVisibility(View.VISIBLE);
    }

    /**
     * 读取分组内的电子书（分组只存文件路径，这里还原成 TxtBook）。
     * <p>组内顺序交给适配器（收藏优先 + 当前排序方式），所以「按最近阅读在前」时读完组内某本再回来，
     * 它会排到组内第一。电子书没有需要解码的封面图，整表解析结果也已按「原始 JSON 串」缓存
     * （见 {@code TxtLibraryManager.parsedBooks}），所以同步做即可 ——
     * 但取书<b>必须一次性批量取</b>（{@code lib.getBooks}），理由见下面那行注释。</p>
     */
    private void reloadGroupComics() {
        if (currentGroup == null) return;
        EbookGroup fresh = findGroupById(currentGroup.getId());
        if (fresh != null) currentGroup = fresh;
        groupBookList.clear();
        // ★必须一次性批量取：lib.getBooks 内部「读一次整表 + 建一次索引」；
        //   原来写成循环里逐个 lib.get(path)，而 lib.get 每次都要把整张书库表重新过一遍
        //   —— 组内几百本时就是几百次整表解析，主线程直接卡死（「电子书分组打不开」的元凶）。
        groupBookList.addAll(lib.getBooks(new ArrayList<>(currentGroup.getBookPaths())));
        if (groupAdapter != null) {
            // ★排序方式必须连同内容一起同步：适配器是按自己的 sortType 重排显示顺序的，
            //  只换列表内容而不改 sortType，列表仍会按旧规则显示。
            groupAdapter.setSortType(ebookSettings != null ? ebookSettings.ebookSort : 0);
            groupAdapter.setBooks(groupBookList);
            groupAdapter.refreshMixedOrder();
        }
        updateGroupEmptyState();
        updateGroupHeader();
    }

    /** 切换分组收藏状态：收藏的分组与收藏的电子书一起排到最前，所以刷完存储要重排书架。 */
    private void toggleGroupFavorite(EbookGroup group) {
        if (group == null) return;
        boolean favorite = !group.isFavorite();
        group.setFavorite(favorite);
        lib.updateGroup(group);
        FileUtils.makeText(requireContext(),
                favorite ? getString(R.string.ebook_group_favorited)
                        : getString(R.string.ebook_group_unfavorited));
        refreshGroups();
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
        // 浮层正开着这个分组时，同步顶栏星标与面板内的数据。
        // refreshGroups() 已重建实例，currentGroup 要按 id 取回新的那个（旧实例已脱离列表）。
        if (isCurrentGroup(group)) {
            EbookGroup latest = findGroupById(group.getId());
            if (latest != null) {
                currentGroup = latest;
                updateGroupFavoriteIcon();
            }
        }
        if (isGroupOverlayOpen()) reloadGroupComics();
    }

    /**
     * 切换单本电子书的收藏状态：口径与漫画一致 —— 收藏的电子书与收藏的分组一起排到最前，
     * 所以写回存储后必须让各页重排重绑（{@code notifyDataSetChanged} 会触发各页重新 setBooks → 重排）。
     */
    private void toggleBookFavorite(TxtBook book) {
        if (book == null) return;
        boolean favorite = !book.isFavorite();
        lib.setBookFavorite(book.getPath(), favorite);
        FileUtils.makeText(requireContext(),
                favorite ? getString(R.string.ebook_book_favorited)
                        : getString(R.string.ebook_book_unfavorited));
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
        // 浮层正开着这个分组时，组内列表用的是另一套列表/适配器，也要重读并重排
        if (isGroupOverlayOpen()) reloadGroupComics();
    }

    /** 判断某个分组是否就是浮层里正打开着的分组（按 id 比对，避免拿着不同实例判断失败） */
    private boolean isCurrentGroup(EbookGroup group) {
        return currentGroup != null && group != null && currentGroup.getId().equals(group.getId());
    }

    private void renameGroup(EbookGroup group) {
        if (group == null) return;
        GlassDialogs.input(requireContext(), isAppDark(),
                getString(R.string.ebook_group_rename_title),
                getString(R.string.ebook_group_name_hint), group.getName(),
                getString(android.R.string.ok), (newName) -> {
                    if (newName == null || newName.trim().isEmpty()) {
                        FileUtils.makeText(requireContext(),
                                getString(R.string.ebook_group_name_empty));
                        return;
                    }
                    String name = newName.trim();
                    EbookGroup fresh = findGroupById(group.getId());
                    if (fresh == null) return;
                    fresh.setName(name);
                    lib.updateGroup(fresh);
                    FileUtils.makeText(requireContext(),
                            getString(R.string.ebook_group_renamed, name));
                    refreshGroups();
                    if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
                    // 浮层正开着这个分组时，顶部标题同步刷新。
                    // ★refreshGroups() 会按存储重建 allGroupList（新实例），所以这里必须按 id 取回新的那个，
                    //   否则 currentGroup 会停在已脱离列表的旧实例上（标题能对，但后续操作会拿它去比 id）。
                    if (isCurrentGroup(fresh)) {
                        EbookGroup latest = findGroupById(fresh.getId());
                        if (latest != null) currentGroup = latest;
                        updateGroupHeader();
                    }
                }, "取消", null);
    }

    // ---------------- 组内电子书：多选批量操作（全选 / 移出分组 / 删除 / 取消） ----------------

    /** 进入组内多选（适配器在回调前已把长按那一本加进选择集） */
    private void enterGroupSelectionMode() {
        groupSelectionActive = true;
        sel.active = true;
        if (groupBatchBar != null) groupBatchBar.setVisibility(View.VISIBLE);
        // 顶栏的收藏 / 重命名在多选期间收起：避免误触，也把宽度让给计数
        setGroupHeaderActionsVisible(false);
        updateGroupSelCount();
    }

    /** 退出组内多选：收底栏、清选择集、复位顶栏（不改任何数据） */
    private void exitGroupSelectionMode() {
        groupSelectionActive = false;
        sel.active = false;
        sel.selected.clear();
        if (groupBatchBar != null) groupBatchBar.setVisibility(View.GONE);
        setGroupHeaderActionsVisible(true);
        if (groupAdapter != null) groupAdapter.notifyDataSetChanged();
        updateGroupHeader();
    }

    /** 顶栏右侧操作按钮（收藏 / 重命名）显隐 —— 组内多选期间收起 */
    private void setGroupHeaderActionsVisible(boolean visible) {
        int v = visible ? View.VISIBLE : View.GONE;
        if (groupFavoriteButton != null) groupFavoriteButton.setVisibility(v);
        if (groupRenameButton != null) groupRenameButton.setVisibility(v);
    }

    /** 组内多选的计数与按钮可用性：顶栏数量行改成「已选 N 本」 */
    private void updateGroupSelCount() {
        if (!groupSelectionActive) return;
        if (groupOverlayCount != null) {
            groupOverlayCount.setText(getString(R.string.ebook_selected_count, sel.selected.size()));
        }
        boolean has = !sel.selected.isEmpty();
        if (groupSelMoveButton != null) groupSelMoveButton.setEnabled(has);
        if (groupSelDeleteButton != null) groupSelDeleteButton.setEnabled(has);
    }

    /**
     * 组内多选「移出分组」：把选中的电子书退回书架（仍留在原书架，只是变成书架上的单本）。
     *
     * <p>★确认框期间<b>不退出多选</b>：点「取消」要原样停在多选态，所以
     * {@code exitGroupSelectionMode()} 只放在「确定」回调里（与 {@link #deleteSelectedInGroup()}
     * 同一写法）。组内条目的键就是文件路径，点击时先拷出来（退出多选会清空选择集）。</p>
     */
    private void moveSelectedOutOfGroup() {
        if (currentGroup == null) return;
        final List<String> paths = selectedBookPaths();
        if (paths.isEmpty()) {
            exitGroupSelectionMode();
            return;
        }
        // 移出分组会改动分组归属 → 先确认再执行。
        // ★提示语（标题 / 正文 / 结果）直接写在 Java 里，不再建 string 资源条目（与漫画侧同口径）。
        GlassDialogs.message(requireContext(), isAppDark(),
                "移出分组",
                "确定把选中的 " + paths.size() + " 本电子书移出分组吗？",
                "确定", () -> {
                    exitGroupSelectionMode();
                    moveBooksOutOfGroup(paths);
                }, "取消", null);
    }

    /** 组内多选「删除」：从分组移除 + 从书库移除（与单本删除同口径，不删本地文件） */
    private void deleteSelectedInGroup() {
        if (currentGroup == null) return;
        final List<String> paths = selectedBookPaths();
        if (paths.isEmpty()) {
            exitGroupSelectionMode();
            return;
        }
        GlassDialogs.message(requireContext(), isAppDark(),
                "删除",
                "确定删除选中的 " + paths.size() + " 本电子书吗？",
                "确定", () -> {
                    exitGroupSelectionMode();
                    deleteBooksInGroup(paths);
                }, "取消", null);
    }

    /** 移出分组（单本 / 批量共用）：仅从分组里移除，电子书仍留在原书架（作为单本显示）。 */
    /**
     * 取一个分组「在书架上的时间」= 组内成员最后打开时间的最大值（被手动拖放摆过位的分组取摆位时间），
     * 至少不早于建组时间 —— 与 {@code refreshGroups()} 里折算 {@code EbookGroup.setSortStats} 的口径完全一致。
     *
     * <p>★必须在**移除成员之前**调用：成员一变折算值就变，而移出分组的那几本要继承的，
     * 正是它离开时这个分组所处的时间。</p>
     *
     * <p>为什么不直接读 {@code g.getSortTime()}：{@code allGroupList} 里的实例虽已折算过，
     * 但 {@code findGroupById()} 在列表未命中时会回落到 {@code lib.findGroup(id)} —— 那个实例的
     * 派生键 {@code sortTime} 是 transient、反序列化后恒为 0，直接读会静默退化成「建组时间」。
     * 现场按成员重算一次，两种来源都能拿到正确值。</p>
     *
     * @param byPath 一次性读表建好的「路径 → 电子书」索引（见调用处），避免逐本读整表
     */
    private long groupSortTime(EbookGroup g, Map<String, TxtBook> byPath) {
        if (g == null) return 0L;
        if (g.getManualSortTime() != 0) return g.getManualSortTime();
        long lastOpen = 0L;
        for (String path : g.getBookPaths()) {
            TxtBook b = (byPath != null) ? byPath.get(path) : lib.get(path);
            if (b != null && b.getLastOpenTime() > lastOpen) lastOpen = b.getLastOpenTime();
        }
        return Math.max(lastOpen, g.getCreatedAt());
    }

    private void moveBooksOutOfGroup(List<String> paths) {
        if (currentGroup == null || paths == null || paths.isEmpty()) return;
        EbookGroup fresh = findGroupById(currentGroup.getId());
        if (fresh == null) return;

        // 一次读表建索引：既用来算分组的排序时间，也用来给移出的每本改写「最后打开时间」
        //（逐个 lib.get(path) 是每本都读整表 + 写整表，几十本时是 O(N²) 次 JSON 解析）。
        Map<String, TxtBook> byPath = new HashMap<>();
        for (TxtBook b : lib.getAll()) byPath.put(b.getPath(), b);

        // ★先把分组的排序时间取好再动成员：移出之后成员变了、折算值会变，
        //   而移出的这几本要「继承分组的时间」—— 分组自己没有「最后打开时间」，
        //   它在书架上的时间只能用分组的排序键表达（适配器把分组与单本放在同一条时间轴上排）。
        final long groupTime = groupSortTime(fresh, byPath);

        List<TxtBook> touched = new ArrayList<>();
        for (String p : paths) {
            fresh.removeBookPath(p);
            // 移出的这一本把「最后打开时间」抬到分组的排序时间（取两者较大值，
            // 绝不把已有时间改小）：否则它自己的进度可能还停在很早 / 从未打开过，
            // 一离开分组就掉到书架最后，而不是停在原来分组所在的位置。
            TxtBook b = byPath.get(p);
            if (b == null) continue;
            long t = Math.max(b.getLastOpenTime(), groupTime);
            if (t > 0 && t != b.getLastOpenTime()) {
                b.setLastOpenTime(t);
                touched.add(b);
            }
        }
        if (!touched.isEmpty()) lib.addBooks(touched);   // 一次性写回，不再逐本 add

        if (fresh.getBookPaths().isEmpty()) {
            // ★组内电子书被全部移走 → 分组名存实亡，自动删除（与漫画侧 moveComicsOutOfGroup 同一口径），
            //   否则书架上会留下一个点不开的空分组。浮层正开着它，走正常收起流程
            //   （收尾里 refreshAfterDataChange() 重读分组 → 卡片自然消失）。
            //   ★closeGroupOverlay() 开头有「组内多选进行中先退多选」的早退；确认回调里已先调过
            //     exitGroupSelectionMode()，所以能直接进入收起流程。不可见时兜底刷新一次。
            lib.deleteGroup(fresh.getId());
            FileUtils.makeText(requireContext(), "已移出分组");
            if (groupOverlay != null && groupOverlay.getVisibility() == View.VISIBLE) {
                closeGroupOverlay();
            } else {
                refreshAfterDataChange();
            }
            return;
        }
        lib.updateGroup(fresh);
        currentGroup = fresh;
        FileUtils.makeText(requireContext(), "已移出分组，已回到书架");
        // 书架上的分组卡片数量与拼贴随之变化，同步刷新；组内列表也要重读
        refreshGroups();
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
        reloadGroupComics();
    }

    /**
     * 删除电子书（单本 / 批量共用：从分组移除 + 从书库移除）。
     * 与书架上多选删除的默认口径一致：<b>只移除书库记录</b>，不删本地文件，所以不需要二次警告。
     */
    private void deleteBooksInGroup(List<String> paths) {
        if (currentGroup == null || paths == null || paths.isEmpty()) return;
        EbookGroup fresh = findGroupById(currentGroup.getId());
        boolean emptied = false;
        if (fresh != null) {
            for (String p : paths) fresh.removeBookPath(p);
            if (fresh.getBookPaths().isEmpty()) {
                // ★组内电子书被删光 → 分组名存实亡，直接删掉分组记录
                //（与漫画侧 deleteComicsInGroup 同一口径；不必先落一次空成员表）
                lib.deleteGroup(fresh.getId());
                emptied = true;
            } else {
                lib.updateGroup(fresh);
                currentGroup = fresh;
            }
        }
        for (String p : paths) lib.remove(p);
        if (emptied) {
            FileUtils.makeText(requireContext(), "已删除");
            if (groupOverlay != null && groupOverlay.getVisibility() == View.VISIBLE) {
                closeGroupOverlay();
            } else {
                refreshAfterDataChange();
            }
            return;
        }
        FileUtils.makeText(requireContext(), "已删除");
        // 书架上的分组卡片数量与拼贴随之变化，同步刷新；组内列表也要重读
        refreshGroups();
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
        reloadGroupComics();
    }

    // ---------------- 浮层入场 / 收起动画 ----------------

    private void showGroupOverlay() {
        if (groupOverlay == null || groupOverlay.getVisibility() == View.VISIBLE) return;
        // 收起动画还没收尾就被重新打开：作废那个「待隐藏」，否则它到点后会把刚打开的浮层又设成 GONE
        groupOverlayExitToken++;
        groupOverlayClosing = false;
        groupOverlay.setVisibility(View.VISIBLE);
        if (groupScrollbar != null) groupScrollbar.setActive(true);   // 滚动条跟着浮层启用
        // 压住顶部工具栏：点工具栏任意处改走缩回分组（与漫画一致），不再触发下拉/搜索/设置等原功能
        // 压住顶部工具栏（点它改走缩回分组）+ 隐藏添加悬浮球，统一交给 MainActivity 收口，
        // 免得电子书这边只藏护栏、把悬浮球漏在遮罩上。
        applyGroupOverlayChrome(true);
        float panelHeight = groupPanelHeightPx();
        if (groupPanel != null) {
            groupPanel.setTranslationY(panelHeight);
            groupPanel.animate().translationY(0f).setDuration(GROUP_OVERLAY_ENTER_MS).start();
        }
        if (groupOverlayScrim != null) {
            groupOverlayScrim.setAlpha(0f);
            groupOverlayScrim.animate().alpha(1f).setDuration(GROUP_OVERLAY_ENTER_MS).start();
        }
        // 书架背景虚化（API 31+ 真模糊，低版本只靠遮罩压暗）——与漫画分组浮层一致
        applyBackgroundBlur(true);
    }

    /**
     * 关闭分组浮层：面板滑出 + 遮罩淡出，动画结束后才隐藏浮层并重载书架数据。
     * <p>★ 为什么重活必须排在动画之后：{@code refreshAfterDataChange()} 会重读分组 JSON 并重绑各页
     * 适配器（主线程同步 I/O）。原先紧跟 {@code animate().start()} 同步执行时，动画首帧被 I/O 顶掉，
     * 重载结果又落在动画末尾那几帧，表现为「收起时最后一下特别卡」。现在整块挪到面板消失之后再跑。</p>
     */
    public void closeGroupOverlay() {
        if (groupOverlay == null || groupOverlay.getVisibility() != View.VISIBLE) return;
        if (groupOverlayClosing) return;   // 收起动画进行中：忽略重复请求（连按返回 / 连点遮罩）
        // 组内多选进行中：返回键 / 点遮罩 / 点顶栏返回都只退出多选，不收起浮层
        if (groupSelectionActive) {
            exitGroupSelectionMode();
            return;
        }
        groupOverlayClosing = true;
        final int exitToken = ++groupOverlayExitToken;
        currentGroup = null;
        hideGroupKeyboard();
        // 收起时立即放开工具栏并恢复悬浮球（与去掉模糊同步）：恢复下拉/搜索/设置等原功能
        applyGroupOverlayChrome(false);
        applyBackgroundBlur(false); // 先去掉模糊，滑出过程每帧都更轻（低版本本就是空操作）
        float panelHeight = groupPanelHeightPx();
        if (groupPanel != null) {
            groupPanel.animate().translationY(panelHeight).setDuration(GROUP_OVERLAY_EXIT_MS).start();
        }
        if (groupOverlayScrim != null) {
            groupOverlayScrim.animate().alpha(0f).setDuration(GROUP_OVERLAY_EXIT_MS).start();
        }
        // 收尾排在动画之后，多留一帧余量（设备慢时动画可能晚一两帧才开始）
        groupOverlay.postDelayed(() -> finishClosingGroupOverlay(exitToken), GROUP_OVERLAY_EXIT_MS + 40);
    }

    /** 收起动画结束后的收尾：隐藏浮层、复位动画属性，最后才做重活。 */
    private void finishClosingGroupOverlay(int token) {
        if (token != groupOverlayExitToken) return;   // 已被新的打开/关闭取代，放弃这次收尾
        groupOverlayClosing = false;
        if (groupOverlay == null || groupOverlay.getVisibility() != View.VISIBLE) return;
        // 期间若又打开了分组，则不要隐藏（仅复位状态）
        if (currentGroup != null) {
            if (groupPanel != null) groupPanel.setTranslationY(0f);
            if (groupOverlayScrim != null) groupOverlayScrim.setAlpha(1f);
            return;
        }
        groupOverlay.setVisibility(View.GONE);
        if (groupScrollbar != null) groupScrollbar.setActive(false);  // 浮层已隐藏：摘掉列表监听并收起滚动条
        if (groupPanel != null) groupPanel.setTranslationY(0f);
        if (groupOverlayScrim != null) groupOverlayScrim.setAlpha(1f);
        // 组内电子书的归属 / 数量可能已变化，回书架时重载分组与当前页；再等一点时间，
        // 让「面板已消失」这一帧先呈现出来，重活不与收尾抢同一帧。
        groupOverlay.postDelayed(this::refreshAfterDataChange, 120);
    }

    /** 面板高度（px）：滑入/滑出动画的位移。面板 match_parent 撑满浮层，故位移 = 浮层高度（书架区高度）。 */
    private float groupPanelHeightPx() {
        if (groupPanel != null && groupPanel.getHeight() > 0) return groupPanel.getHeight();
        if (groupOverlay != null && groupOverlay.getHeight() > 0) return groupOverlay.getHeight();
        return getResources().getDisplayMetrics().heightPixels;
    }

    /**
     * 面板高度现在由 XML 决定：面板 {@code match_parent} 撑满浮层（浮层顶 = 工具栏下沿），
     * 列表区用 {@code weight=1} 撑满「顶栏 + 搜索行」之外的剩余高度（列表内部滚动）。
     * 不再按「N 行」算死高度，这样面板从底部升起时顶边正好停在工具栏下沿 —— 工具栏始终露出。
     * 这里仅把当前实际高度记到 {@code groupPanelHeight}，供动画位移参考。
     */
    private void applyGroupPanelHeight() {
        if (groupPanel != null && groupPanel.getHeight() > 0) {
            groupPanelHeight = groupPanel.getHeight();
        } else if (groupOverlay != null && groupOverlay.getHeight() > 0) {
            groupPanelHeight = groupOverlay.getHeight();
        } else {
            groupPanelHeight = getResources().getDisplayMetrics().heightPixels;
        }
    }

    /** 列表区高度：想要 N 行，但不超过「区域高度 − 顶栏 − 搜索行 − 内边距」。 */
    private int groupListHeightPx(int rvPadding) {
        int desired = groupListContentHeightPx(rvPadding);
        int max = Math.round(availablePanelHeightPx() * GROUP_PANEL_MAX_RATIO)
                - measuredHeightWithMargin(groupTopBar)
                - measuredHeightWithMargin(groupSearchRow)
                - rvPadding;
        if (max < 0) max = 0;
        return Math.min(desired, max);
    }

    /** 面板可用的最大高度 = 浮层的实测高度（工具栏下沿 → 屏幕底；量不到时退回屏幕高度）。 */
    private int availablePanelHeightPx() {
        if (groupOverlay != null && groupOverlay.getHeight() > 0) return groupOverlay.getHeight();
        return getResources().getDisplayMetrics().heightPixels;
    }

    /** 列表区高度：与 setupGroupRecyclerView 里设置的 padding 一一对应。 */
    private int groupListContentHeightPx(int rvPadding) {
        int rowHeight = 0;
        if (groupAdapter != null && groupRecycler != null) {
            rowHeight = groupAdapter.measureItemHeightPx(groupRecycler, gridColumnWidthPx());
        }
        if (rowHeight <= 0) {
            // 兜底（适配器还没建好）：列表 = 56dp 缩略图 + 上下 8dp；宫格 = 3:4 封面 + 标题行
            float density = getResources().getDisplayMetrics().density;
            rowHeight = (ebookSettings != null && ebookSettings.listMode)
                    ? Math.round(72 * density)
                    : Math.round(gridColumnWidthPx() * 1.4f + 30 * density);
        }
        return GROUP_PANEL_ROWS * rowHeight + rvPadding * 2;
    }

    /** 视图自身高度 + 下外边距：浮层还没显示过时 getHeight() 为 0，先按屏宽量一次。 */
    private int measuredHeightWithMargin(View view) {
        if (view == null) return 0;
        int height = view.getHeight();
        if (height <= 0) {
            int widthSpec = View.MeasureSpec.makeMeasureSpec(
                    getResources().getDisplayMetrics().widthPixels, View.MeasureSpec.EXACTLY);
            view.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            height = view.getMeasuredHeight();
        }
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            height += ((ViewGroup.MarginLayoutParams) lp).bottomMargin;
        }
        return height;
    }

    /** 收起搜索键盘（关闭浮层时用，避免键盘留在屏幕上） */
    private void hideGroupKeyboard() {
        if (groupSearchEdit == null) return;
        InputMethodManager imm =
                (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(groupSearchEdit.getWindowToken(), 0);
        groupSearchEdit.clearFocus();
    }

    // ==================== 长按拖动（与漫画书架同一套机制） ====================

    // 拖动中被拖条目整体缩到这个比例（用户 2026-10-26 口径：**不要放大**，要「缩小一点点」，
    // 一开始那版就是这个手感；v9 学番茄改成 1.12 放大已被否掉，别再改回放大）。
    // 缩小 + 投影 = 「手里拿着这张卡」的观感；松手后由 finishDrag 还原。
    private static final float DRAG_ITEM_SCALE = 0.8f;
    // 拖动中压一层半透明：能隐约透出下面那张书，一眼看出是「盖在上面」而不是「已经落位」
    private static final float DRAG_ITEM_ALPHA = 0.9f;
    // 多选整批拖动：垫在下面的旋转底图倾斜角度（选 2 本 → 右旋 8°；选 3 本及以上 → 再加一张左旋）
    private static final float STACK_TILT_DEG = 8f;
    // 停够多久才糊白高亮（只管视觉；能不能合并由 mergeCandidateKey 决定）
    private static final long DRAG_HOVER_DELAY_MS = 300L;
    // ★整批的悬停延迟只负责视觉，不决定能否合并（原因见漫画书架同名常量）
    private static final long STACK_HOVER_DELAY_MS = 140L;
    // ★边缘驻留确认（与漫画书架同一口径、同一数值，2026-10-27 用户指定）：手指压在目标卡的
    //   左 / 右窄带里不立刻算「移动排序」—— 先给这段观察期，期间滑回中部就按分组 / 合并处理；
    //   一直在窄带里待够才认作要排序。原话：「要判断移动到边缘时，不要直接判定为移动排序，
    //   要等会看是否继续移动到中间要分组，要一直在边上才判定为移动排序。」
    //   ★只对**可组合的一对**生效（电子书↔电子书 / 电子书↔分组），不可组合的立即换位。
    private static final long SIDE_DWELL_MS = 480L;
    // ★整批拖动时的「补位动画」时长（与漫画书架同口径）：单本拖动靠条目动画器 animateMove，
    //   整批拖动为了不跟被拖条目的 translation 打架把动画器挂起了（见 suspendItemAnimator），
    //   于是被挤动的条目变成瞬移。这里用手绘位移补上，观感与单本一致。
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
    // 合并落地时目标卡的「吸入」脉冲（与漫画书架同口径；260ms，跟随 520ms 的收缩段）
    private static final long MERGE_PULSE_MS = 260L;
    private static final float MERGE_PULSE_SCALE = 0.06f;
    // 两段式长按的第二段：先长按进多选，手指继续按住再撑过这段时间才升级为拖动
    private static final long DRAG_ARM_DELAY_MS = 400L;
    // 升级为拖动时按稳定键重新定位条目：同一帧取不到 ViewHolder，按帧重试几次
    private static final long DRAG_ARM_RETRY_MS = 16L;
    private static final int DRAG_ARM_RETRY_MAX = 6;
    // 拖动动画结束后 clearView 才回调；万一没来，用这个守护时限强制收尾
    private static final long DRAG_FINISH_GUARD_MS = 500L;
    // 高亮描边颜色（与分组缩略图彩框同一支紫色）
    private static final int DRAG_HIGHLIGHT_STROKE = 0xFF7C6CFF;
    private static final int DRAG_HIGHLIGHT_FILL = 0x337C6CFF;
    // 落点提示框（松手就换到这一格）：细框、只描边不填充，与合并预览的粗框 + 糊白区分
    private static final int SWAP_HINT_STROKE = 0xCC7C6CFF;
    // 合并预览：目标条目换成实线加粗描边，与被拖条目的虚线框区分开
    private static final int MERGE_FRAME_STROKE = 0xFF7C6CFF;
    private static final int MERGE_FRAME_FILL = 0x407C6CFF;
    // 合并预览：把目标条目整个糊掉 + 发白（缩到 1/N 再放大回来 = 一次廉价模糊，任何 API 都能用）
    private static final int MERGE_VEIL_DOWNSCALE = 12;
    private static final int MERGE_VEIL_WHITEN = 0x59FFFFFF;

    /**
     * 本页是否<b>受理</b>拖动：分组浮层打开时、以及搜索过滤中不受理
     * （搜索过滤下显示顺序与顺序表不一致，下标对不上）。排序方式不参与这个判断。
     */
    private boolean isDragSortEnabled() {
        if (isGroupOverlayOpen()) return false;
        return searchQuery == null || searchQuery.isEmpty();
    }

    /** 是否允许「拖动换位改序」：只有「最近打开在前 / 在后」可改序（名称、大小是固定规则）。 */
    private boolean isDragReorderEnabled() {
        if (ebookSettings == null) return false;
        return ebookSettings.ebookSort == 2 || ebookSettings.ebookSort == 3;
    }

    /** 组合规则：分组只能拖到分组（合并）；电子书可拖到电子书（新建分组）或分组（移入）。 */
    private boolean canCombineOn(String draggedKey, String targetKey) {
        if (draggedKey == null || targetKey == null) return false;
        boolean draggedIsGroup = EbookBookAdapter.isGroupKey(draggedKey);
        boolean targetIsGroup = EbookBookAdapter.isGroupKey(targetKey);
        if (draggedIsGroup) return targetIsGroup;
        return true;
    }

    /** 装配本页的长按拖动：ItemTouchHelper + 条目长按接管。 */
    private void setupItemDrag(final ShelfPageHolder h) {
        if (h == null || h.adapter == null || h.recycler == null) return;
        if (h.dragHelper == null) {
            h.dragCallback = new EbookPageDragCallback(h);
            h.dragHelper = new ItemTouchHelper(h.dragCallback);
            h.dragCallback.attachHelper(h.dragHelper);
        }
        h.dragCallback.attach(h.recycler);
        // ★每次重绑都核对一次 ItemTouchHelper 是否还挂在装饰列表里：它靠 addItemDecoration(this)
        // 参与 onDraw（进而 onChildDraw），一旦被误删，跟手位移 / 绿底 / 80% 缩小 / 合并高亮会
        // 全部失效，但排序仍然正常（onMove 走另一条事件链），症状极隐蔽。
        ensureDragHelperDecoration(h.recycler, h.dragHelper);
        if (h.dragAttachedRecyclerView != h.recycler) {
            h.dragHelper.attachToRecyclerView(h.recycler);
            h.dragAttachedRecyclerView = h.recycler;
            // 手指抬起 / 手势被取消 → 作废「待升级为拖动」的计时。必须挂在 RecyclerView 上：
            // 长按会立刻进入多选并重绑列表，挂在 itemView 上的监听可能随重绑丢失。
            h.recycler.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
                @Override
                public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
                    int action = e.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        // 记下长按那一刻手指在 RecyclerView 局部坐标系里的位置。
                        // ★必须用 getX/getY 而不是 getRawX/getRawY：判定要和 child 的 getLeft()/dX
                        // 相加比较，那两个都是 RecyclerView 局部坐标。
                        if (h.dragCallback != null) h.dragCallback.onFingerDown(e.getX(), e.getY());
                    } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        if (h.dragCallback != null) h.dragCallback.onTouchEnded();
                    }
                    return false; // 纯旁听，不拦截，不影响点击 / 滚动
                }
            });
        }
        h.adapter.setDragPressHandler((dragKey, isGroup) -> {
            // 任何排序方式都受理拖动（名称 / 大小排序下只是不允许换位改序，仍可拖出分组）
            if (!isDragSortEnabled()) return false;
            if (dragKey == null || h.dragCallback == null) return false;
            // 「只能在长按（多选）模式下拖动」：适配器那边已保证只在多选态回调，这里再兜一道
            if (!h.adapter.isSelectionMode()) return false;
            // 本方法是在「长按已经发生」之后被调用的，所以只排一个「继续按住就升级」的计时
            return h.dragCallback.armDrag(dragKey);
        });
    }

    private static void ensureDragHelperDecoration(RecyclerView rv, ItemTouchHelper helper) {
        if (rv == null || helper == null) return;
        for (int i = 0, n = rv.getItemDecorationCount(); i < n; i++) {
            if (rv.getItemDecorationAt(i) == helper) return; // 还在，别重复 add
        }
        rv.addItemDecoration(helper);
    }

    /** 某页的适配器（拖动相关的回调都是按页给的）。 */
    private EbookBookAdapter adapterForPage(int pageIndex) {
        if (pageIndex < 0 || pageIndex >= holders.size()) return null;
        ShelfPageHolder h = holders.get(pageIndex);
        return (h != null) ? h.adapter : null;
    }

    /**
     * 还原<b>所有页</b>上「拖动期间临时隐藏」的键。
     * <p>合并收尾（松手就并进分组 / 新建分组）时那一批是故意保持隐藏的：动画一结束就得还原，
     * 否则这些键会永久留在隐藏集里 —— 它们以后被移出分组再次出现在列表上时会「隐身」。</p>
     * <p>★只 rebuild、不单独 notify：调用方紧接着都会整表刷新（{@code refreshAfterDataChange}），
     * 这里再 notify 只会多一帧全量重绑。</p>
     */
    /** 建组确认后把弹窗期间保留的空位收进新分组卡（与拖进已有分组同一套动画）。 */
    private void playPendingGroupLanding(String groupKey) {
        for (int i = 0; i < holders.size(); i++) {
            ShelfPageHolder h = holders.get(i);
            if (h != null && h.dragCallback != null && h.dragCallback.hasLandingSource()) {
                h.dragCallback.playLanding(groupKey, 0);
                return;
            }
        }
    }

    /** 弹窗被取消 / 建组失败：回收待播素材（截图为原生内存，必须回收）。 */
    private void discardPendingGroupLanding() {
        for (int i = 0; i < holders.size(); i++) {
            ShelfPageHolder h = holders.get(i);
            if (h != null && h.dragCallback != null) h.dragCallback.discardLandingSource();
        }
    }

    private void clearDragHiddenKeysOnAllPages() {
        for (int i = 0; i < holders.size(); i++) {
            EbookBookAdapter a = adapterForPage(i);
            if (a != null) a.clearDragHiddenKeys();
        }
    }

    /**
     * 单页的拖动回调。所有 position 都是「本页适配器的显示位置」。
     * <p>与漫画侧 {@code BookShelfPagerAdapter.PageDragCallback} 同一套机制：
     * 两段式长按升级 → 实时换位（插入语义）→ 落点逐帧按「手指所在那一格」现算 →
     * 压在中部且可组合才算合并候选（压在左右两侧 = 换位）→ 松手在下一帧交给宿主处理。</p>
     */
    private class EbookPageDragCallback extends ItemTouchHelper.Callback {

        private final ShelfPageHolder holder;
        private RecyclerView recyclerView;

        private RecyclerView.ViewHolder draggedHolder; // 正在拖的条目
        private String draggedKey;                     // 被拖项的稳定键（路径 / "g:"+id）
        private boolean moved;                         // 本次拖动手指有没有真的挪开过
        private boolean swapped;                       // 本次拖动有没有真的换过位
        private boolean elevationApplied;
        private float originalElevation;
        private boolean backgroundApplied;             // 是否铺了「长按选中」的临时底色
        private Drawable originalBackground;
        private int pendingDropPosition = RecyclerView.NO_POSITION;

        private String hoverKey;                       // 已确认「停在它上面」的目标（高亮中）
        private String pendingHoverKey;                // 正在计时中的目标
        private String hoveredKey;                     // 手指此刻真正压着的那一条
        private String mergeCandidateKey;              // 手指压在它身上（未推到远端）的目标
        // ★松手即合并的一次性开关：置 true 后 releaseStackDrag 不把这一批放回列表
        // （放回去就是「先弹回原位、再弹窗」），交给宿主刷新时统一还原。
        private boolean keepStackHiddenOnRelease;
        // ★落点是「另一本书」→ 松手只弹「新建分组」输入框，用户确认后才真合并。
        //   这段等待期要保留空位（条目留在原位、只是看不见），不能从列表里剔除 ——
        //   剔除会让后面的书立刻前移把洞填掉，弹窗刚出现背景就「瞬间合并」了。
        private boolean holdGapOnRelease;

        // 弹窗等待期的「放入」动画素材：洞里那本书的截图 + 它当时的视觉矩形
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
        private float grabX, grabY;                    // 手指落点相对被拖条目左/上边的偏移
        private float fingerX, fingerY;                // 手指此刻的绝对位置（每帧刷新）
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
        private View veilHost;
        private Drawable veilMark;
        private Bitmap veilBitmap;
        // 落点提示框（松手换到这一格）的覆盖层素材；与合并预览互斥
        private View hintHost;
        private Drawable hintMark;

        // ★「左 / 右窄带里驻留」状态机（与漫画书架同构，原因见 SIDE_DWELL_MS）：
        //   窄带 ≠ 排序 —— 先记下目标键并开始观察，滑回中部立刻作废（按分组处理），
        //   一直在窄带里待够才置 ready（这时才放行实时换位、才把合并预览换成「换到这一格」细框）。
        private String sideDwellKey;                   // 正在窄带里驻留的目标键（null = 没有）
        private boolean sideDwellReady;                // 该次驻留已够 SIDE_DWELL_MS（= 确认要排序）
        // 驻留到点：标记确认 + 立刻重画一帧（手指停着不动时 onChildDraw 不会自己跑，
        // 靠这一下把提示从合并预览切成「换到这一格」细框）。
        private final Runnable sideDwellRunnable = new Runnable() {
            @Override
            public void run() {
                if (sideDwellKey == null || draggedKey == null) return;
                sideDwellReady = true;
                if (recyclerView != null) recyclerView.invalidate();
            }
        };

        // ===== 多选整批拖动：把整套选中项叠成一摞跟着手指走（与漫画书架同一套机制） =====
        // stackDrag 在拖动开始那一刻判定一次并**快照**选中键：拖动中会 notifyItemMoved
        // 重排、ViewHolder 也会被复用，之后再读选中集会漂。
        private boolean stackDrag;
        private final List<String> stackKeys = new ArrayList<>();
        private final List<Bitmap> stackTiltBitmaps = new ArrayList<>(); // 旋转底图（0=右旋层，1=左旋层）
        private final Set<String> stackHiddenKeys = new HashSet<>();     // 本轮被临时隐去绘制的键（收尾还原）
        // ★「长按那一刻手指按住的那一格」的布局位置，以及据此算出的绘制补偿量。
        // 整批拖动只把其余选中项隐去绘制、列表不重排，正常情况下被按的那本不会挪格；但宿主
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

        // ===== 长按模式里「继续按住 → 升级为拖动」 =====
        private ItemTouchHelper itemTouchHelper;
        private String pendingDragKey;
        private String armingKey;
        private boolean touchEnded;

        private final Runnable hoverRunnable = new Runnable() {
            @Override
            public void run() {
                if (pendingHoverKey == null || draggedKey == null) return;
                if (!canCombineOn(draggedKey, pendingHoverKey)) return;
                hoverKey = pendingHoverKey;
                applyHighlight();
            }
        };

        private final Runnable dropGuard = new Runnable() {
            @Override
            public void run() {
                finishDrag(pendingDropPosition);
            }
        };

        private final Runnable armDragRunnable = new Runnable() {
            @Override
            public void run() {
                final String key = pendingDragKey;
                pendingDragKey = null;
                if (key == null || recyclerView == null || itemTouchHelper == null) return;
                if (touchEnded) return; // 已经松手：停在长按模式，不升级
                armingKey = key;
                // ★再抓一次「手指按住的那一格」：下面的隐去 / 重绑仍可能改动布局，
                // 锚点必须在这之前定住（armDrag 里已抓过一次，这里覆盖成更接近起拖的一次）。
                captureStackAnchor(key);
                // 长按态不收回去：多选样式（绿底）正是拖动要沿用的外观
                // ★多选态下的拖动分两种：
                //   ① 普通情况（拖分组 / 选中集里混了分组 / 只选了一条）→ 把选择集收窄成
                //      「正在拖的这一条」，拖动只作用于它。否则拖完之后批量栏还挂着别的选中项，
                //      随后按删除 / 移动时会把「本来没打算一起动的那几条」也卷进去。
                //   ② 多本电子书一起拖（isMultiDrag）→ 保留整套选择集，宿主在松手落地时
                //      把这批一起加入目标分组 / 一起建成新分组（见 onDragDrop）。
                // 收窄必须放在 startDrag 之前 —— 拖动中重绑会把正在拖的 ViewHolder 冲掉。
                EbookBookAdapter ad = adapterOf();
                final boolean multiDrag = (ad != null) && ad.isMultiDrag(key);
                if (ad != null && !multiDrag) ad.keepOnlySelection(key);
                // 整批拖动：先抓旋转底图、再把其余选中项临时隐去绘制（原位留空、列表不重排）。
                // 必须赶在 startDrag 之前 —— 那时各条的 ViewHolder 都还在，抓得到真实卡片。
                if (ad != null && multiDrag) prepareStackDrag(ad, key);
                android.util.Log.i("EbookShelfDrag", "升级为拖动 key=" + key + " pos="
                        + (ad != null ? String.valueOf(ad.indexOfDragKey(key)) : "?")
                        + (multiDrag ? " 多选整批拖动=" + ad.getSelectedCount() + " 本" : ""));
                startDragByKey(key, 0);
            }
        };

        EbookPageDragCallback(ShelfPageHolder holder) {
            this.holder = holder;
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
            // 升级为拖动后列表不再重排，这里记的位置就是「原地跟手」的锚点。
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

        /** 手指抬起 / 手势被取消：作废升级计时 */
        void onTouchEnded() {
            touchEnded = true;
            cancelArmDrag();
            // 已经做过整批准备（抓了底图 / 剔了条目）但拖动没能起来时，松手就立刻还原，
            // 否则那几条会一直从列表里消失。
            releaseStackDrag();
        }

        void onFingerDown(float x, float y) {
            downX = x;
            downY = y;
        }

        private void cancelArmDrag() {
            pendingDragKey = null;
            if (recyclerView != null) recyclerView.removeCallbacks(armDragRunnable);
        }

        /** 按稳定键重新定位条目并开始拖动（宿主可能刚改过布局，故按帧重试几次）。 */
        private void startDragByKey(final String key, final int attempt) {
            if (recyclerView == null || itemTouchHelper == null || key == null) return;
            if (touchEnded) return;
            EbookBookAdapter adapter = adapterOf();
            if (adapter != null) {
                int pos = adapter.indexOfDragKey(key);
                if (pos >= 0) {
                    RecyclerView.ViewHolder vh = recyclerView.findViewHolderForAdapterPosition(pos);
                    if (vh != null) {
                        itemTouchHelper.startDrag(vh);
                        return;
                    }
                }
            }
            if (attempt >= DRAG_ARM_RETRY_MAX) {
                // 一直拿不到 ViewHolder：这次拖动起不来，把已经做好的整批准备原样还原
                releaseStackDrag();
                return;
            }
            recyclerView.postDelayed(new Runnable() {
                @Override
                public void run() {
                    startDragByKey(key, attempt + 1);
                }
            }, DRAG_ARM_RETRY_MS);
        }

        private EbookBookAdapter adapterOf() {
            return holder != null ? holder.adapter : null;
        }

        /** 给条目铺上「长按选中」的底色，并把铺之前真正的背景记下来，收尾时原样还原。 */
        private void applyDragStyleBackground(View itemView) {
            if (itemView == null) return;
            if (!backgroundApplied) {
                originalBackground = itemView.getBackground();
                backgroundApplied = true;
            }
            itemView.setBackgroundResource(isAppDark()
                    ? R.drawable.selected_bookshelf_background
                    : R.drawable.selected_comic_background);
        }

        @Override
        public void onChildDraw(@NonNull Canvas c, @NonNull RecyclerView recyclerView,
                                @NonNull RecyclerView.ViewHolder viewHolder,
                                float dX, float dY, int actionState, boolean isCurrentlyActive) {
            // 背景要在 super 之前钉：onBindViewHolder 会按选中状态重刷背景，拖动中一旦重绑
            // （notifyItemMoved 触发的布局、滚进来的复用条目），底色就被抹掉。
            if (backgroundApplied && viewHolder != null && viewHolder == draggedHolder
                    && actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                applyDragStyleBackground(viewHolder.itemView);
            }
            super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive);
            // ★整批拖动：把跟手位移补偿回「手指按住的那一格」（推导见 captureStackAnchor）。
            // 必须排在 super 之后 —— 位移正是 super 里写进去的，这里覆盖成补偿后的值。
            // 也只在这里动：下面判定读的是框架给的 dX（换算出来就是手指的绝对位置），
            // 与卡片画在哪里无关，不能跟着偏移，否则判定会整体错一格。
            // ★X 轴只在宫格模式补：列表模式的 getMovementFlags 只给 UP|DOWN，框架的
            // getSelectedDxDy 会走 else 分支、把 dX 原样返回成「当前的 translationX」
            // （不是跟手位移，且 mDx 被夹成 0）—— 在那根轴上叠加补偿会逐帧累加，卡片横向飞走。
            // Y 轴两种模式都含 UP|DOWN，走的是正常跟手公式，可放心补。
            // ★合并区判定必须逐帧做，且必须排在 super 之后：跟手位移（setTranslationX/Y）
            // 是 super 里才写进去的。用框架传进来的 dX/dY，**不读 getTranslationX/Y**
            // （notifyItemMoved 的 move 动画正是改 translation，读到的是动画位移）。
            if (viewHolder != null && viewHolder == draggedHolder
                    && actionState == ItemTouchHelper.ACTION_STATE_DRAG && isCurrentlyActive) {
                if (stackShiftX != 0f && !(ebookSettings != null && ebookSettings.listMode)) {
                    viewHolder.itemView.setTranslationX(dX + stackShiftX);
                }
                if (stackShiftY != 0f) {
                    viewHolder.itemView.setTranslationY(dY + stackShiftY);
                }
                applyDragScale(viewHolder.itemView);
                // ★整批拖动：其余选中项只在原位临时隐去（见 prepareStackDrag），列表不做任何重排，
                // 被拖那一条自己让出的格子也**保持空着** —— 用户才看得清「从哪一格拿起、要放到哪」。
                // （早先是逐帧给后面的条目补前移一格把洞填满，实机反馈「完全不留空，看不清」。）
                refreshHoverState(dX, dY);
            }
        }

        /**
         * 记下「手指按住的那一格」的布局位置（整批拖动专用）。
         * <p><b>为什么需要它</b>：升级为拖动时宿主 / 重绑都可能让整个列表整体位移（例如
         * {@code onDragArm} 改了布局），被按的那本因此可能挪到<b>新格子</b>；而框架的
         * 跟手位移（{@code ItemTouchHelper.getSelectedDxDy()} 里
         * {@code mSelectedStartX + mDx - getLeft()}）是在 {@code startDrag} 那一刻用
         * {@code getLeft()/getTop()} 做一次<b>快照</b>、之后不再更新的，所以起拖瞬间
         * （{@code mDx = 0}）卡片会被画在<b>新格子</b>上。</p>
         * <p>表现就是：多选后长按右下角那本，图标出现在左上角第一个格子里；而落点判定用的
         * {@code getLeft() + dX + grabX} 正好把这个差值抵消掉、仍等于手指位置 ——
         * 即「图标显示在第一个位置，但判定点是手指的位置」。与漫画书架同一处、同一修法。</p>
         * <p>把「长按那一刻的格子」记下来，拖动期间补回绘制坐标即可原地起跟
         * （见 {@link #onChildDraw}）。拿不到 ViewHolder（布局还没跑完）时<b>保留上一次的
         * 有效值</b>：宁可沿用旧锚点，也不要清成 0。</p>
         */
        private void captureStackAnchor(String key) {
            if (recyclerView == null || key == null) return;
            EbookBookAdapter ad = adapterOf();
            if (ad == null) return;
            final int pos = ad.indexOfDragKey(key);
            if (pos < 0) return;
            RecyclerView.ViewHolder vh = recyclerView.findViewHolderForAdapterPosition(pos);
            if (vh == null || vh.itemView == null) return;
            stackAnchorLeft = vh.itemView.getLeft();
            stackAnchorTop = vh.itemView.getTop();
        }

        /**
         * 「多选整批拖动」的开工准备：抓 1~2 张旋转底图 + 把其余选中项从显示序列里剔除。
         * <p><b>必须赶在 startDrag 之前做完</b>：① 此刻各条的 ViewHolder 都还在，抓得到真实卡片的
         * Bitmap（剔除之后它们会被复用 / 回收，就抓不到了）；② 拖动中重绑是已知会冲掉正在拖的
         * ViewHolder 的反模式。</p>
         * <p>★其余选中项是<b>剔除</b>的（不是置 INVISIBLE）：它们腾出的格子由后面的条目顺移填补，
         * 整片网格只留「手指按住的那一格」是空的 —— 与漫画侧同一套口径（2026-10-26 用户要求）。</p>
         * <p>底图数量按「重叠」样式：选 2 本 → 一张右旋底图；选 3 本及以上 → 再加一张左旋底图
         * （见 {@link #onChildDrawOver}）。没有屏幕内的条目可抓时该层就空缺，不影响拖动本身。</p>
         */
        private void prepareStackDrag(EbookBookAdapter adapter, String dragKey) {
            // 先清掉可能残留的上一轮产物（只清图片，不碰列表：剔除状态由下面直接覆盖）
            recycleStackTiltBitmaps();
            stackKeys.clear();
            stackHiddenKeys.clear();
            if (recyclerView == null) return;
            // ★整批的成员按「拖动前的显示顺序」拍下来（含被拖的那一本）：松手时这一批要连续排在
            // 一起，成员彼此的先后必须沿用拖动前的顺序；而 getSelectedKeys() 是无序集合，不能拿它
            // 当批次顺序。此刻其余选中项还在显示序列里，取到的就是真实先后。
            for (int i = 0, n = adapter.getItemCount(); i < n; i++) {
                String k = adapter.getDragKeyAt(i);
                if (k == null || EbookBookAdapter.isGroupKey(k)) continue;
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
            // ★被拖那一本剔除前的显示下标（剔除之后它会往前挪几格，下面要把它挪回这个下标，
            // 它的布局格子才仍然是「手指按住的那一格」）。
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
            // ★其余选中项从显示序列里剔除（见 EbookBookAdapter.setDragHiddenKeys）：它们腾出的格子
            // 由后面的条目顺移填补，只留「手指按住的那一格」是空的。
            stackHiddenKeys.addAll(others);
            // ★先拍下各本此刻的位置，再让列表收拢：这样「这一批被拿走、其余卡片补上来」是滑过去的，
            //   而不是一下子跳到位（见 captureSiblingOrigins）。被拖那本不参与（它要留在手指底下）。
            captureSiblingOrigins(dragKey);
            adapter.setDragHiddenKeys(stackHiddenKeys);
            // ★把被拖那一本挪回原来的下标：洞就落在手指按住那一格，其余条目把别的空位填满，
            // 卡片（缩到 80%）正好浮在这个洞上，也不会压住旁边的条目。与漫画侧同一套做法。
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
                android.util.Log.e("EbookLibraryFragment", "整批拖动抓底图 OOM", e);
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
            final EbookBookAdapter adapter = adapterOf();
            // ★松手即合并：这一批（含被拖的那本）马上要并进目标，收尾动画由 finishDrag 负责播。
            // 此刻绝不能把它们放回列表 —— 否则用户看到的是「先弹回原位，然后才合并 / 才弹窗」。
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
                // ★弹窗等待期：保持松手那一刻的样子（整批成员继续补位显示、被拖那本留在原位但透明）。
                // 既不还原也不新增隐藏，背景因此完全不动。
                return;
            }
            if (adapter == null) return;
            if (keepHidden) {
                // ★单本拖动也必须藏（与漫画书架同因）：早先要求 hadHidden 直接 return，
                // 单本时 stackHiddenKeys 为空 → 什么都不藏 → 复位位移后卡片在原格闪一帧，
                // 看起来就是「先弹回原位，再飞进分组」。
                if (hiddenSnapshot != null && !hiddenSnapshot.isEmpty()) {
                    if (recyclerView != null) {
                        // 下一帧再刷：clearView 内部同步 notify 是已知反模式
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
            final EbookBookAdapter ad = adapterOf();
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
            final EbookBookAdapter ad = adapterOf();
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
         * 做成「几本叠在一起」的样子（与漫画书架完全一致）。
         * <ul>
         *   <li>选 2 本 → 垫 1 张<b>右旋</b>底图（{@link #STACK_TILT_DEG} 度）；</li>
         *   <li>选 3 本及以上 → 再往下垫 1 张<b>左旋</b>底图。</li>
         * </ul>
         * <p>底图是拖动开始那一刻从其它选中项的卡片上抓下来的 Bitmap（见 {@link #prepareStackDrag}）——
         * 那些条目紧接着就被隐去绘制了，只有提前抓图才画得出来。</p>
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
            //    只旋转、不偏移 —— 转 8° 后四角自然露在外面，就是「几本叠在一起」的样子。
            for (int i = stackTiltBitmaps.size() - 1; i >= 0; i--) {
                Bitmap bmp = stackTiltBitmaps.get(i);
                if (bmp == null || bmp.isRecycled()) continue;
                final float deg = (i == 0) ? STACK_TILT_DEG : -STACK_TILT_DEG;
                c.save();
                c.translate(centerX, centerY);
                c.rotate(deg);
                c.scale(DRAG_ITEM_SCALE, DRAG_ITEM_SCALE);
                c.translate(-bmp.getWidth() / 2f, -bmp.getHeight() / 2f);
                // 底图与最上层同透明度（否则叠起来发脏）
                c.drawBitmap(bmp, 0f, 0f, stackAlphaPaint());
                c.restore();
            }
            // ② 被拖条目重画一次：它才是「手里最上面那张」（见方法头注释）
            c.save();
            c.translate(centerX, centerY);
            c.scale(DRAG_ITEM_SCALE, DRAG_ITEM_SCALE);
            // ★View.draw(Canvas) 画在「自身局部坐标系」里（原点 = 视图左上角）：既不吃 mLeft/mTop，
            // 也不吃自身的 scale —— 那些都是父容器 drawChild 时才施加的。所以这里只需把原点挪到卡片正中；
            // 写成 -(getLeft() + w/2) 会让副本整体偏移「缩放比 × (left, top)」，表现为网格里凭空多出一张卡片。
            c.translate(-dw / 2f, -dh / 2f);
            // ★这条重画路径不经过父容器，View 自己的 alpha 不会被施加 —— 需要半透明时自己开一层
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

        /** 拖动中被拖条目缩小到 {@link #DRAG_ITEM_SCALE}（每帧重申一次，防中途被重绑重置），松手时还原。 */
        private void applyDragScale(View itemView) {
            if (itemView == null) return;
            itemView.setPivotX(itemView.getWidth() / 2f);
            itemView.setPivotY(itemView.getHeight() / 2f);
            itemView.setScaleX(DRAG_ITEM_SCALE);
            itemView.setScaleY(DRAG_ITEM_SCALE);
            // 半透明（0.9）+ 缩小，既透出下面那张书、又不会让书封糊成一团
            itemView.setAlpha(DRAG_ITEM_ALPHA);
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
            int dragFlags = (ebookSettings != null && ebookSettings.listMode)
                    ? (ItemTouchHelper.UP | ItemTouchHelper.DOWN)
                    : (ItemTouchHelper.UP | ItemTouchHelper.DOWN
                            | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT);
            return makeMovementFlags(dragFlags, 0);
        }

        @Override
        public boolean onMove(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder viewHolder,
                              @NonNull RecyclerView.ViewHolder target) {
            // ★非「最近打开」排序下不允许换位改序：拒绝换位后条目停在原格、只跟着手指平移，
            // 合并预览照常出，松手即建组 / 移入。
            if (!isDragReorderEnabled()) return false;
            EbookBookAdapter adapter = adapterOf();
            if (adapter == null || !adapter.isDragOrderActive()) return false;
            int from = viewHolder.getBindingAdapterPosition();
            int to = target.getBindingAdapterPosition();
            if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION || from == to) return false;
            // 换位（插入语义）。★这里不记「刚被挤走的是谁」当落点 —— 它已被挤到手指前一格，
            // 记它必然让判定落后手指整整一格；落点改为逐帧按「手指此刻落在哪一格」现算。
            // ★整批也不再拿「被挤走的那条」当合并目标（语义同漫画书架）：压在卡上不换位，
            // 手指格里就是那一格真正的主人，不需要顶替。
            // ★整批拖动：条目动画器是挂起的（见 suspendItemAnimator），换位在观感上就成了「瞬移」。
            //   先把各本此刻的位置拍下来，布局跑完再手动滑过去（见 captureSiblingOrigins）。
            if (stackDrag) captureSiblingOrigins(draggedKey);
            adapter.moveInDragOrder(from, to);
            moved = true;
            swapped = true;
            hoveredKey = null;
            if (recyclerView != null) recyclerView.removeCallbacks(hoverRunnable);
            clearHighlight();
            hoverKey = null;
            pendingHoverKey = null;
            mergeCandidateKey = null;
            // 换位成功 = 这一格已经换人（现在是拖动的条目自己），边缘驻留全部作废：
            // 下一次压到别的格边缘要重新计时，否则会在新格上「秒换位」。
            cancelSideDwell();
            return true;
        }

        @Override
        public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            // 未启用滑动
        }

        /**
         * 换位落点：把被拖条目插到<b>手指所在的那一格</b>。
         * <p>默认实现是拿被拖卡片的矩形去撞目标格，要求卡片推出目标格整整一格才算数 ——
         * 于是换位总比手指慢一拍。这里改成按手指位置判定，并且对<b>可组合</b>的目标格外小心：
         * 手指压在它<b>中部</b>时不换位（返回 null），让它待在原地 —— 合并预览才画得在手指底下那一格；
         * 只有压在它的<b>左 / 右两侧</b>（{@link #pressedOnCellSide}，各占格宽
         * {@link #cellSideZone()} ≈22%）<b>并且已经在那儿待够 {@link #SIDE_DWELL_MS}</b>
         * （{@link #isSideReorderReady}）时才放行换位 —— 边缘带只是「想排序」的入场券，
         * 不是判决书：压上去立刻松手 / 滑回中部都仍然是分组；
         * <b>目标是分组时无条件不换位</b>。</p>
         */
        @Override
        public RecyclerView.ViewHolder chooseDropTarget(@NonNull RecyclerView.ViewHolder selected,
                                                        @NonNull List<RecyclerView.ViewHolder> dropTargets,
                                                        int curX, int curY) {
            if (recyclerView == null || draggedKey == null) return null;
            if (!isDragReorderEnabled()) return null;   // 非「最近打开」排序：只建组 / 合并，不换位
            EbookBookAdapter adapter = adapterOf();
            if (adapter == null) return null;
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
            // 手指还在自己那一格、或压在「整叠里跟着一起走的自己人」身上 → 都不是落点
            if (targetKey == null || targetKey.equals(draggedKey) || isStackMember(targetKey)) return null;
            // ★整批与单本同一条规则：压在可组合目标的<b>中部</b>**不换位**（高亮才画在手指那一格），
            // 压在<b>左 / 右两侧</b>（各占格宽 ≈22%）也只是「候选」，还要在那儿待够 SIDE_DWELL_MS
            // 才算真要排序（见 isSideReorderReady；纵向不参与判定）。
            final boolean combinable = canCombineOn(draggedKey, targetKey);
            // ★目标是分组：拖过来一定是「移入分组」，把分组挤到别处没有任何使用场景 ——
            //   直接冻结换位，整格都算合并区，手指落在哪儿都命中（分组卡更需要好选中）。
            if (EbookBookAdapter.isGroupKey(targetKey)) return null;
            // ★边缘驻留状态的主推进点在 refreshHoverState；这里只在「目标格还不是当前计时格」时
            //   补启动一次，绝不重置同一格已有计时（两个写入点互相覆盖会把计时反复清零 →
            //   边缘永远等不到确认 → 不能排序）。
            final boolean onSide = pressedOnCellSide(cell, fx, cellSideZone());
            if (combinable && onSide && !targetKey.equals(sideDwellKey)) {
                updateSideDwell(targetKey, true);
            }
            if (combinable && (!onSide || !isSideReorderReady(targetKey))) {
                // ★压在中部 = 分组区；窄带里还没待够 SIDE_DWELL_MS = 先别动（等用户表态）。
                // 两种都不换位，让它留在手指底下 —— 松手即分组。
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
         * 手指是否压在格子的<b>左侧或右侧</b>窄带里（= 「移动」区）。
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
         *       这就是「滑回中部 / 离开这一格」，下一次压上窄带要重新计时 ——
         *       用户要的就是「回中间就分组」。</li>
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
         * 命中「格子」：遍历当前布局里的 child，用它的<b>布局矩形</b>（getLeft/getTop，不含跟手位移）判断。
         * <p>不能用 findChildViewUnder：那个会把 translation 算进去，而跟手位移正是加在被拖条目身上的，
         * 于是永远命中被拖条目自己。</p>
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
            // ★手指压在格子缝隙里 → 退回最近的一格（不做的话压缝就等于「没有落点」）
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
            final float tol = Math.max(best.getWidth(), best.getHeight()) * 0.45f;
            return (bestDist <= tol * tol) ? best : null;
        }

        /** 这一格能不能当落点（不能是「自己」、也不能是整叠里跟着走的自己人）。 */
        private boolean isUsableTargetCell(RecyclerView rv, EbookBookAdapter adapter, View cell) {
            if (rv == null || adapter == null || cell == null) return false;
            int pos = rv.getChildAdapterPosition(cell);
            if (pos == RecyclerView.NO_POSITION) return false;
            String k = adapter.getDragKeyAt(pos);
            return k != null && !k.equals(draggedKey) && !isStackMember(k);
        }

        /**
         * 落点格：先看手指命中的那一格；是「自己 / 自己人」时退回
         * 「被拖卡片视觉矩形覆盖面积最大、且能当落点」的那一格（用户看的是卡片，不是指尖）。
         */
        private View resolveTargetCell(RecyclerView rv, float fx, float fy, View self) {
            if (rv == null) return null;
            EbookBookAdapter adapter = adapterOf();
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
                EbookBookAdapter adapter = adapterOf();
                draggedHolder = viewHolder;
                draggedKey = (adapter != null)
                        ? adapter.getDragKeyAt(viewHolder.getBindingAdapterPosition()) : null;
                // 从两段式长按升级上来时 bindingPosition 可能短暂失效，用升级时记下的键兜底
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
                fingerX = downX;
                fingerY = downY;
                dragVisualRectValid = false;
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
                    // 兜底：没走过 prepareStackDrag 时按当前显示顺序补一次。正常路径下 stackKeys
                    // 已经在 prepareStackDrag 里拍好 —— 这里不能再重拍：此刻其余选中项已被剔出
                    // 显示序列，取不到它们的真实先后了。
                    for (int i = 0, n = adapter.getItemCount(); i < n; i++) {
                        String k = adapter.getDragKeyAt(i);
                        if (k == null || EbookBookAdapter.isGroupKey(k)) continue;
                        if (k.equals(draggedKey) || adapter.getSelectedKeys().contains(k)) stackKeys.add(k);
                    }
                }
                // ★整批拖动：把绘制锚回「手指按住的那一格」。
                // 框架的跟手位移以 startDrag 这一刻的 getLeft()/getTop() 为原点（内部
                // mSelectedStartX/Y 快照，之后不再更新），而此刻条目可能已经被重排过（宿主改
                // 布局 / 重绑，它自己挪到了新格子）—— 于是卡片一上来就被
                // 画在新格子上。补回绘制坐标即可原地起跟（见 onChildDraw）。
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
                if (viewHolder.itemView != null) {
                    // 抓取偏移：长按那一刻手指落点相对条目左/上边的距离（RecyclerView 局部系）
                    grabX = downX - viewHolder.itemView.getLeft();
                    grabY = downY - viewHolder.itemView.getTop();
                    originalElevation = viewHolder.itemView.getElevation();
                    // 抬起感：略微缩小 + 轻阴影（用户 2026-10-26 口径：不要放大，要「缩小一点点」）
                    viewHolder.itemView.setElevation(dp(12));
                    elevationApplied = true;
                    applyDragStyleBackground(viewHolder.itemView);
                    applyDragScale(viewHolder.itemView);
                }
                if (pager != null) pager.setUserInputEnabled(false);   // 拖动只在本页内，别翻页
            } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                if (pager != null) pager.setUserInputEnabled(true);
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
            finishDrag(finalPosition);
        }

        /**
         * 「两本重合」收尾动画的素材：手里那本书的截图 + 它此刻的视觉矩形 + 目标条的矩形。
         * <p>★必须在 {@code restoreDragAppearance()} <b>之前</b>调用（之后 translation / scale 已复位）。</p>
         * <p>坐标系一律用 RecyclerView 的局部坐标系（拖动落点判定用的也是这一套，换算只需加法）。</p>
         */
        /** 弹窗等待期备料：记住「洞里那本书」的样子与位置（确认后从这里收进分组卡）。 */
        private void captureLandingSource(RecyclerView rv, String targetKey) {
            discardLandingSource();
            if (rv == null || draggedHolder == null || targetKey == null) return;
            View v = draggedHolder.itemView;
            if (v == null || v.getWidth() <= 0 || v.getHeight() <= 0) return;
            landingShot = snapshotItemView(v);
            if (landingShot == null) return;
            // ★起点取「布局矩形」= 空位所在的那一格（translation 已被框架复位），
            // 从空位飞进新分组卡才有真实位移。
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
         * 建组确认之后播「收进分组」：从空位那本书的位置收进新分组卡（真实位移 + 缩小 + 化掉），
         * 落地时分组卡脉冲一下 —— 与「拖进已有分组」完全同一套收尾动画。
         */
        private void playLanding(String groupKey, int attempt) {
            if (!hasLandingSource()) {
                discardLandingSource();
                return;
            }
            EbookBookAdapter adapter = adapterOf();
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
            landingShot = null;            // 所有权交给动画，由它结束时回收
            landingTargetKey = null;
            new MergeCollapse(recyclerView, null, shot, new Rect(landingFrom), to,
                    groupKey, false, true).start();
        }

        private MergeCollapse buildMergeCollapse(RecyclerView rv, String targetKey,
                                                 boolean restoreAlpha, boolean pulseOnEnd) {
            if (rv == null || draggedHolder == null || targetKey == null) return null;
            final View dragView = draggedHolder.itemView;
            if (dragView == null || dragView.getWidth() <= 0 || dragView.getHeight() <= 0) return null;
            EbookBookAdapter adapter = adapterOf();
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
         * 松手即合并的「两本重合」动画：把手里那本书按<b>当前的视觉位置</b>画到 RecyclerView 的
         * <b>覆盖层</b>上，再平移到目标、缩到同样大小并化掉 —— 观感就是两张合到一起。
         * <p>用覆盖层（{@code ViewOverlay}）而不是往父容器加 View：不参与测量与布局
         * （不挤压网格、不被 LinearLayout 之类重排），坐标系还正好是 RecyclerView 的局部坐标；
         * 挂在 RecyclerView 上，宿主随后刷新列表也冲不掉它。</p>
         */
        private final class MergeCollapse {
            private final RecyclerView rv;
            private final View dragView;
            private final Bitmap shot;
            private final Rect from;
            private final Rect to;
            private final String targetKey;
            // 动画结束时是否把「原卡」的透明度复原。
            // ★弹窗等待期为 false：那本书要一直透明占位（把空位留着），复原就会让洞显形。
            private final boolean restoreAlpha;
            // 落地时是否让目标卡脉冲一下；弹窗还在等用户输入名字时不能脉冲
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
                        // ★弹窗等待期例外（restoreAlpha=false）：保持透明占位，洞不能显形
                        if (dragView != null && restoreAlpha) dragView.setAlpha(1f);
                        recycle();
                        if (pulseOnEnd) pulseTarget();
                    }
                });
                anim.start();
                // ★原卡只藏一帧：隐藏通知一到它就被移出列表了，之后 ViewHolder 会被复用给别的书，
                // 必须马上把 alpha 复原，否则别的书会跟着透明。
                rv.post(() -> {
                    if (dragView != null && restoreAlpha) dragView.setAlpha(1f);
                });
                // 这一批被移出列表后目标会前移 → 下一帧布局完成后校正一次终点
                rv.post(() -> rv.post(this::resyncTarget));
            }

            /** 重排之后校正终点矩形（原因见漫画侧同名方法）。 */
            private void resyncTarget() {
                if (rv == null || targetKey == null || shot == null || shot.isRecycled()) return;
                EbookBookAdapter adapter = adapterOf();
                if (adapter == null) return;
                int pos = adapter.indexOfDragKey(targetKey);
                if (pos < 0) return;
                RecyclerView.ViewHolder h = rv.findViewHolderForAdapterPosition(pos);
                if (h == null || h.itemView == null) return;
                View tv = h.itemView;
                to.set(tv.getLeft(), tv.getTop(), tv.getRight(), tv.getBottom());
            }

            private void recycle() {
                if (shot != null && !shot.isRecycled()) shot.recycle();
            }

            /**
             * 目标卡的「吸入」脉冲：合并动画落地时放大一点再回弹（正弦包络，260ms）。
             * 取不到目标（已复用 / 滚出屏幕）就跳过；结束时必须把 scale 复位到 1。
             */
            private void pulseTarget() {
                if (rv == null || targetKey == null) return;
                EbookBookAdapter adapter = adapterOf();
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
         * 无条件还原被拖条目在拖动期间套上的一层临时样式（底色 / 抬升 / 80% 缩小 / 合并高亮）。
         * 必须由 {@link #finishDrag} 在最前面调用：任何结束路径都不会把样式留在条目上
         * （重绑不会重置 scale，而 ViewHolder 会被复用，漏还原会带到下一次拖动）。
         */
        private void restoreDragAppearance() {
            RecyclerView.ViewHolder h = draggedHolder;
            View v = (h != null) ? h.itemView : null;
            if (v != null) {
                if (elevationApplied) v.setElevation(originalElevation);
                if (backgroundApplied) v.setBackground(originalBackground);
                v.setScaleX(1f);
                v.setScaleY(1f);
                // ★位移也必须复位：ItemTouchHelper 拖动期间逐帧写 setTranslationX/Y
                // （整批拖动还额外补了锚点偏移），而本方法（兜底守护路径）不一定经过它的
                // clearView 复位 —— 漏掉就会把翻译量留在条目上，被 RecyclerView 复用到别的书。
                v.setTranslationX(0f);
                v.setTranslationY(0f);
                // ★拖动期间的透明度必须复位（ViewHolder 会被复用）；合并收尾那一帧例外
                // ★两个例外：keepHidden（合并收尾，复原交给 MergeCollapse）与 holdGap
                // （弹窗等待期，这本书要保持透明把空位留着）
                if (!keepStackHiddenOnRelease && !holdGapOnRelease) v.setAlpha(1f);
            }
            // ★整批拖动期间被隐去的条目要恢复显示 + 回收旋转底图（它们不是 draggedHolder，上面管不到）
            releaseStackDrag();
            elevationApplied = false;
            backgroundApplied = false;
            originalBackground = null;
            clearHighlight();
        }

        /** 拖动收尾（只执行一次：clearView 正常回调走这里，兜底守护也走这里）。 */
        private void finishDrag(int finalPosition) {
            // ★「整批拖动」的标记要在 restoreDragAppearance 之前取值：它会把 stackDrag 复位，
            // 之后再读就恒为 false（下面「不做落点对齐搬位」的判断会因此失效）。
            final boolean wasStackDrag = stackDrag;
            // ★落点格与「逐帧落点提示框」用同一套判定（原因见漫画书架同名处）：
            // 必须在 restoreDragAppearance 之前算，那一步会把 draggedHolder 清掉。
            int dropCellPos = RecyclerView.NO_POSITION;
            if (!wasStackDrag && recyclerView != null && draggedHolder != null) {
                View dropCell = resolveTargetCell(recyclerView, fingerX, fingerY,
                        draggedHolder.itemView);
                // resolveTargetCell 可能返回 null → 不能直接喂 getChildAdapterPosition（NPE）
                if (dropCell != null) dropCellPos = recyclerView.getChildAdapterPosition(dropCell);
            }
            final int resolvedDropPos = dropCellPos;
            // ★整批的成员键必须在 restoreDragAppearance 之前快照：它内部的 releaseStackDrag 会把
            // stackKeys 清空（松手时这一批要连续排在一起，而不是各回原位）。
            final List<String> batchKeys = wasStackDrag ? new ArrayList<>(stackKeys) : null;
            // ★落点目标必须在还原样式**之前**算出来：合并要在这一帧就「飞过去重合」，而
            // restoreDragAppearance 会把跟手位移 / 80% 缩放复位 —— 之后就算不出用户看到的那本在哪。
            String resolvedTarget = hoverKey;
            // ★整批与单本一致：优先「已出高亮」的目标，没有就退回「松手时手指仍压着」的候选
            if (resolvedTarget == null) resolvedTarget = mergeCandidateKey;
            final String target = resolvedTarget;
            // 合并收尾动画素材（截图 + 起终点矩形）。抓不到就退化成原来的直接收尾。
            // ★落点是「另一本书」（不是分组）时，松手只是弹「新建分组」输入框，用户确认后才真合并。
            //   这段等待期要保留空位（见 holdGapOnRelease）：条目留在原位、只是看不见。
            final boolean promptPending = (target != null)
                    && !EbookBookAdapter.isGroupKey(target);
            // restoreAlpha：弹窗等待期这本书是「故意透明占位」的，动画结束绝不能复原，否则洞会显形。
            final MergeCollapse collapse = (target != null && recyclerView != null)
                    ? buildMergeCollapse(recyclerView, target, !promptPending, !promptPending) : null;
            // ★只要落点是可合并目标就藏 —— **不依赖收尾动画能否建成**（截图失败 / 目标取不到时
            // 动画会退化成 null，但「不许弹回原位」这条必须无条件成立）。
            keepStackHiddenOnRelease = (target != null) && !promptPending;
            holdGapOnRelease = promptPending;
            // 弹窗等待期另存一份「洞里那本」的快照：确认建组后从这里收进新分组卡
            if (promptPending) captureLandingSource(recyclerView, target);
            // ★合并收尾 / 弹窗等待：先藏卡再复位位移，否则会闪一帧「弹回原位」。
            final View alphaHost = ((keepStackHiddenOnRelease || promptPending) && draggedHolder != null)
                    ? draggedHolder.itemView : null;
            if (alphaHost != null) alphaHost.setAlpha(0f);
            restoreDragAppearance();
            keepStackHiddenOnRelease = false;
            holdGapOnRelease = false;
            // 样式复位之后再起动画：原卡这时已回到布局位置（且马上会被隐藏），由覆盖层上的
            // 「替身」从手指处飞向目标卡，两张叠到一起后化掉。
            if (collapse != null) collapse.start();
            // 没有收尾动画可播时也要把 alpha 复原：ViewHolder 会被回收复用，留在 0 会让之后
            // 某张卡凭空透明。双 post 是等「这一批被移出列表」的布局跑完，否则会在原格闪一帧。
            // ★promptPending 时不能复原：那本书要一直透明占位（空位留着）
            if (collapse == null && alphaHost != null && recyclerView != null && !promptPending) {
                final View alphaView = alphaHost;
                recyclerView.post(new Runnable() {
                    @Override
                    public void run() {
                        recyclerView.post(new Runnable() {
                            @Override
                            public void run() {
                                alphaView.setAlpha(1f);
                            }
                        });
                    }
                });
            }
            if (draggedKey == null) return; // 已经收尾过
            EbookBookAdapter adapter = adapterOf();
            final String key = draggedKey;
            final String overKey = hoveredKey;
            final boolean wasMoved = moved;
            final boolean wasSwapped = swapped;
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
            if (recyclerView != null) {
                recyclerView.removeCallbacks(hoverRunnable);
                recyclerView.removeCallbacks(dropGuard);
                recyclerView.removeCallbacks(armDragRunnable);
            }
            if (adapter == null) return;
            if (!wasMoved) {
                // 长按之后一次都没移动 → 这就是原来的「长按」手势，交回去（本项目里什么都不做）
                adapter.endDragOrder();
                return;
            }
            if (finalPosition == RecyclerView.NO_POSITION) {
                adapter.endDragOrder();
                return;
            }
            // 落点槽位 = 手指松手时所在的那一格；取不到才回落到布局位置
            int fingerSlot = (resolvedDropPos != RecyclerView.NO_POSITION)
                    ? resolvedDropPos : cellIndexAt(recyclerView, fingerX, fingerY);
            final int dropSlotFinal = (fingerSlot != RecyclerView.NO_POSITION) ? fingerSlot : finalPosition;
            // ★整批拖动：这一批要连续排在一起，先把落点两侧邻居的排序键取出来。
            // 必须**此刻**取 —— 下面 post 到下一帧时 releaseStackDrag 已经把剔除的条目放回来了，
            // 那会儿的列表下标与用户看到的落点不再对应。
            boolean batchHasPrev = false;
            boolean batchHasNext = false;
            long batchPrevTime = 0L;
            long batchNextTime = 0L;
            String batchNextKey = null;
            if (batchKeys != null && target == null && !batchKeys.isEmpty()) {
                final int total = adapter.getDisplayedCount();
                if (total > 0) {
                    final int slot = Math.max(0, Math.min(dropSlotFinal, total - 1));
                    final boolean fav = adapter.isFavoriteAtPosition(slot);
                    for (int i = 0; i < total; i++) {
                        String k = adapter.getDragKeyAt(i);
                        if (k == null || k.equals(key)) continue;
                        if (adapter.isFavoriteAtPosition(i) != fav) continue;
                        long time = adapter.getSortTimeAtPosition(i);
                        if (i < dropSlotFinal) {
                            batchPrevTime = time;
                            batchHasPrev = true;
                        } else if (!batchHasNext) {
                            batchNextTime = time;
                            batchNextKey = k;
                            batchHasNext = true;
                        }
                    }
                }
            }
            final boolean bHasPrev = batchHasPrev;
            final boolean bHasNext = batchHasNext;
            final long bPrevTime = batchPrevTime;
            final long bNextTime = batchNextTime;
            final String bNextKey = batchNextKey;
            // ★「手指挪开过」不等于「顺序变了」：既没换过位、落点又还在自己那一格时，
            // 这次拖动没有改变任何顺序 —— 直接解冻收工。绝不能照常报给宿主：
            // 宿主会为落点写一个新的排序键（要落盘），会把没被读过的书的时间改掉。
            // ★宿主明确说了「这种排序下不允许改序」时，只要没有合并目标，也一律走这条早退。
            final boolean reorderEnabled = isDragReorderEnabled();
            // ★整批拖动例外：即使落点就是自己那一格、一次都没换过位，也必须把这一批重新排成
            // 连续的一段（其余成员已经不在原位了），所以不能走这条早退。
            if (target == null && (!reorderEnabled
                    || (!wasStackDrag && !wasSwapped && dropSlotFinal == finalPosition))) {
                adapter.endDragOrder();
                return;
            }
            // 若落点格不是被拖条目**当前**的布局位置，说明这整段拖动里它一次都没被换位过
            // （悬停在可组合目标上时是刻意不换位的）。这时必须把数据也搬到落点格对齐，
            // 否则宿主算落点时用的是「它还留在旧位置」，结果会整整差一格。
            // ★整批拖动时不做「落点对齐搬位」：这一批是「整批移入分组 / 整批建成新组」的语义，
            // 本来就不改这批的排列顺序，硬搬只会把顺序搬乱。
            final int realignFrom = (target == null && !wasStackDrag && reorderEnabled
                    && dropSlotFinal != finalPosition
                    && adapter.isDragOrderActive()) ? finalPosition : RecyclerView.NO_POSITION;
            // ★落点数据刷新必须延后到 clearView 返回之后的下一帧：在 clearView 内部同步 notify
            // 是已知反模式（框架仍在消化拖动结束的布局/动画过渡，此刻刷新会让落点 ViewHolder
            // 用陈旧身份重绑，表现为「拖动后单击无法取消选中」）。
            final int dropPage = (holder != null) ? holder.pageIndex : -1;
            final String dropKey = key;
            final String dropTarget = target;
            if (recyclerView != null) {
                recyclerView.post(() -> {
                    if (realignFrom != RecyclerView.NO_POSITION) {
                        adapter.moveInDragOrder(realignFrom, dropSlotFinal);
                    }
                    if (batchKeys != null && target == null) {
                        onBatchDragDrop(dropPage, dropSlotFinal, batchKeys,
                                bHasPrev, bPrevTime, bHasNext, bNextTime, bNextKey);
                    } else {
                        onDragDrop(dropPage, dropSlotFinal, dropKey, dropTarget);
                    }
                });
            } else {
                if (realignFrom != RecyclerView.NO_POSITION) {
                    adapter.moveInDragOrder(realignFrom, dropSlotFinal);
                }
                if (batchKeys != null && target == null) {
                    onBatchDragDrop(dropPage, dropSlotFinal, batchKeys,
                            bHasPrev, bPrevTime, bHasNext, bNextTime, bNextKey);
                } else {
                    onDragDrop(dropPage, dropSlotFinal, key, target);
                }
            }
        }

        // 旋转底图绘制用的画笔：只用来压 alpha
        private final Paint stackBitmapPaint = new Paint();

        private Paint stackAlphaPaint() {
            stackBitmapPaint.setAlpha((int) (255 * DRAG_ITEM_ALPHA));
            return stackBitmapPaint;
        }

        /**
         * 落点提示框：手指压着一格、松手会**换到这一格**时，给它描一圈细紫框
         * （与合并预览的粗框 + 糊白区分开）。ViewOverlay 叠加，不参与布局、移除即还原。
         */
        private void showSwapHint(View cell) {
            if (cell == null) {
                clearSwapHint();
                return;
            }
            if (cell == hintHost) return; // 还是同一格：已经画着了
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
         * 逐帧刷新「手指此刻压在谁身上 / 有没有对准它」——对准 = 还在<b>合并区</b>
         * （中部，或左右窄带里但还没待够 {@link #SIDE_DWELL_MS}，见 {@link #isSideReorderReady}）。
         * <p>判定基准 = 手指此刻的绝对位置落在哪一格、以及那一格里当前摆着的是谁：
         * {@code 被拖卡片的布局位置 + 跟手位移(dX/dY) + 抓取偏移(grabX/grabY)}，三者同属 RecyclerView 局部系。</p>
         * <p>绝不能记「onMove 里刚被挤走的那一条」当落点：实时换位下那个键代表的位置永远比手指慢一整格。</p>
         */
        private void refreshHoverState(float dX, float dY) {
            if (recyclerView == null || draggedKey == null) return;
            View self = (draggedHolder != null) ? draggedHolder.itemView : null;
            if (self == null) return;
            final int w = self.getWidth();
            final int h = self.getHeight();
            if (w <= 0 || h <= 0) return; // 尺寸还没量出来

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
            // 「有没有真的拖动过」不能只看 onMove：悬停在可组合目标上时是刻意不换位的
            if (!moved && (Math.abs(fingerX - downX) > dp(8) || Math.abs(fingerY - downY) > dp(8))) {
                moved = true;
            }

            String key = null;
            boolean inZone = false;
            boolean combinable = false;
            // 「最近打开」排序下才允许换位（其它排序拖动只用于建组 / 合并）
            final boolean reorderEnabled = isDragReorderEnabled();
            View cell = resolveTargetCell(recyclerView, fingerX, fingerY, self);
            if (cell != null) {
                EbookBookAdapter adapter = adapterOf();
                int cellPos = recyclerView.getChildAdapterPosition(cell);
                if (adapter != null && cellPos != RecyclerView.NO_POSITION) {
                    // 整批拖动时列表不重排（其余选中项只在原位留空），布局位置即视觉位置。
                    key = adapter.getDragKeyAt(cellPos);
                    // ★整批也不需要顶替：压在卡上不换位，手指格里就是这一格真正的主人
                    // （早先取「刚被挤走的那条」，目标被挤到洞里 → 高亮画在洞上）
                    // 自己那一格、以及「整叠里跟着一起走的自己人」都不算落点
                    if (key != null && (key.equals(draggedKey) || isStackMember(key))) key = null;
                }
                if (key != null) {
                    // ★整批也要认「书→书」这一对，否则拖到另一本上建不了组
                    combinable = canCombineOn(draggedKey, key);
                }
            }
            // ★边缘驻留状态机就在这里推进（chooseDropTarget 里另有一次「换格时补启动」的兜底）。
            //   只有「可组合的一对」需要区分「合并」还是「排序」，所以也只有它需要等：
            //   不可组合（分组 → 电子书）传 false，顺手清掉旧状态 —— 那边立即换位，不必等。
            //   ★目标是**分组卡**时也一律传 false：分组卡整格都是合并区、永不换位
            //     （chooseDropTarget 里就冻结了），给它算边缘驻留只会让「拖到分组上」白等一整段驻留期。
            final boolean onSide = key != null && combinable && !EbookBookAdapter.isGroupKey(key)
                    && pressedOnCellSide(cell, fingerX, cellSideZone());
            updateSideDwell(key, onSide);
            // 「窄带里还没待够」= 用户还没表态。
            final boolean sidePending = onSide && !isSideReorderReady(key);
            if (key != null) {
                // ★非「最近打开」排序下压根不换位（chooseDropTarget 恒返回 null），
                // 这个分界不存在 —— 整格都算合并区，一压上去就能合。
                // ★目标是分组时 chooseDropTarget 无条件冻结换位 → 同样整格都算合并区。
                // ★与 chooseDropTarget 共用同一套判据（pressedOnCellSide + isSideReorderReady）：
                //   压在左右窄带里只是「进候车室」，待够 SIDE_DWELL_MS 才算要排序；
                //   在那之前它仍然算合并区（高亮 / 糊白照常出、松手仍然分组）。
                inZone = !reorderEnabled || EbookBookAdapter.isGroupKey(key)
                        || !isSideReorderReady(key);
            }

            // 落点兜底：手指还压在**合并区**里（中部，或窄带但还没待够 SIDE_DWELL_MS）
            // **且这一对可组合**，就立刻记候选，不等悬停计时 ——
            // 否则「移过去马上松手」拿不到目标，落点退化成纯换位，表现就是「怎么拖都触发不了分组」。
            // ★「可组合」必须在这里一起过滤：否则把分组拖到电子书上时会记下不可组合的目标，
            // 松手后既不合并也不换位（表现为「往一个方向拖有效、往另一个方向完全没反应」）。
            hoveredKey = key;
            // ★松手落地口径（与漫画书架同口径）：手指压在可组合目标的**合并区**就算合并，
            // 不等悬停计时（番茄：拖到另一本书上松手立刻弹新建分组）。
            // 「合并区」= 中部 + 窄带但还没待够 SIDE_DWELL_MS：想排序却落点偏了、顺手松手，
            // 仍然走分组；一直在窄带里待够 → inZone=false → 走换位（见 isSideReorderReady）。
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
            // 还没进入合并态、但松手确实会换到这一格 → 描一圈细框提示
            // ★补上 isSideReorderReady 分支：窄带里待够后 inZone 已变 false，不补的话确认排序的
            //   那一瞬间框会直接消失。
            if (mergeCandidateKey == null && reorderEnabled
                    && (inZone || isSideReorderReady(key))) {
                showSwapHint(cell);
            } else {
                clearSwapHint();
            }
            if (!inZone || !combinable) {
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
            if (key.equals(pendingHoverKey)) return; // 目标没换：保留已累计的计时 / 高亮
            pendingHoverKey = key;
            clearHighlight();
            hoverKey = null;
            // ★这里不补画落点细框：能走到这里的一对必然是「可组合 + inZone」= 合并态，
            //   提示归合并预览（紫框 + 糊白）负责；细框只在「松手真会换位」时出现
            //   （不可组合的一对，或窄带里已经待够见 isSideReorderReady）。
            recyclerView.removeCallbacks(hoverRunnable);
            recyclerView.postDelayed(hoverRunnable,
                    stackDrag ? STACK_HOVER_DELAY_MS : DRAG_HOVER_DELAY_MS);
        }

        // 合并预览：被拖项用「虚线紫框」、落点目标用「实线加粗紫框 + 糊白封面」
        private void applyHighlight() {
            clearHighlight();
            EbookBookAdapter adapter = adapterOf();
            if (adapter == null || hoverKey == null) return;
            int targetPosition = adapter.indexOfDragKey(hoverKey);
            if (targetPosition < 0) {
                hoverKey = null;
                return;
            }
            RecyclerView.ViewHolder targetHolder =
                    recyclerView.findViewHolderForAdapterPosition(targetPosition);
            if (targetHolder != null) {
                applyMergeVeil(targetHolder.itemView);
                addHighlight(targetHolder.itemView, true);
            }
            if (draggedHolder != null) addHighlight(draggedHolder.itemView, false);
        }

        /**
         * 描边完全画在条目内部（不放大、不溢出），所以拖动不会盖住相邻缩略图。
         * 用条目的 ViewOverlay 叠 Drawable，而不是加子 View（列表条目根是 LinearLayout，
         * 塞一个 MATCH_PARENT 子 View 会把内容挤变形；覆盖层不参与测量/布局）。
         */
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
                frame.setStroke(dp(3), DRAG_HIGHLIGHT_STROKE, dp(6), dp(6)); // 虚线框
            }
            frame.setCornerRadius(dp(12));
            InsetDrawable mark = new InsetDrawable(frame, dp(2));
            // ★必须自己设 bounds，而且是「相对宿主 View」的坐标：ViewOverlay 的 dispatchDraw
            // 只逐个 draw(canvas)，从不去设 bounds。漏了不会崩，但 bounds 恒 0×0 —— 高亮看不见。
            mark.setBounds(0, 0, w, h);
            itemView.getOverlay().add(mark);
            highlightHosts.add(itemView);
            highlightMarks.add(mark);
        }

        private void clearHighlight() {
            // ★落点提示框与合并预览同生共死（原因见漫画书架同名方法）
            clearSwapHint();
            for (int i = 0; i < highlightMarks.size(); i++) {
                View host = highlightHosts.get(i);
                if (host != null) host.getOverlay().remove(highlightMarks.get(i));
            }
            highlightHosts.clear();
            highlightMarks.clear();
            clearMergeVeil();
        }

        /** 合并预览：把目标条目整个糊掉 + 发白（缩到 1/N 再放大回来 = 一次廉价模糊）。 */
        private void applyMergeVeil(View itemView) {
            if (itemView == null) return;
            int w = itemView.getWidth();
            int h = itemView.getHeight();
            if (w <= 0 || h <= 0) return;
            Bitmap shot;
            try {
                shot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                itemView.draw(new Canvas(shot));
            } catch (OutOfMemoryError e) {
                android.util.Log.e("EbookLibraryFragment", "applyMergeVeil createBitmap OOM", e);
                return;
            }
            int smallW = Math.max(1, w / MERGE_VEIL_DOWNSCALE);
            int smallH = Math.max(1, h / MERGE_VEIL_DOWNSCALE);
            Bitmap small = Bitmap.createScaledBitmap(shot, smallW, smallH, true);
            Bitmap blurred = Bitmap.createScaledBitmap(small, w, h, true);
            if (small != shot) small.recycle();
            shot.recycle();
            BitmapDrawable blurredDrawable = new BitmapDrawable(getResources(), blurred);
            blurredDrawable.setBounds(0, 0, w, h);
            ColorDrawable white = new ColorDrawable(MERGE_VEIL_WHITEN);
            white.setBounds(0, 0, w, h);
            LayerDrawable veil = new LayerDrawable(new Drawable[]{blurredDrawable, white});
            itemView.getOverlay().add(veil);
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

        private int dp(int value) {
            return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
        }
    }

    // ==================== 拖动落点（宿主侧） ====================

    private void onDragDrop(int pageIndex, int finalPosition, String draggedKey, String targetKey) {
        if (draggedKey == null) return;
        if (targetKey != null) {
            handleDragCombine(pageIndex, finalPosition, draggedKey, targetKey);
        } else if (isDragReorderEnabled()) {
            handleDragReorder(pageIndex, finalPosition, draggedKey);
        } else {
            // 非「最近打开」排序：拖动不允许改序 —— 落在空白处什么都不做，
            // 只把拖动期间冻结的顺序交回排序规则
            refreshAfterDrag(pageIndex);
        }
    }

    /** 纯换位置：给被拖项写一个新的排序键，让它按当前排序落在第 finalPosition 位。 */
    private void handleDragReorder(int pageIndex, int finalPosition, String draggedKey) {
        EbookBookAdapter adapter = adapterForPage(pageIndex);
        if (adapter == null) return;
        long newTime = computeDropSortTime(adapter, finalPosition, draggedKey,
                adapter.isFavoriteAtPosition(finalPosition));
        applyDragSortTime(pageIndex, draggedKey, newTime);
        refreshAfterDrag(pageIndex);
    }

    /**
     * 算出「落在第 finalPosition 格」对应的排序键。
     * <p><b>取落点「上一个」和「下一个」之间的时间（中点法）</b>：前后都有取中点；没有上一个（段首）
     * 取最新时间；没有下一个（段尾）取最后那个的时间再往排序方向退一格。</p>
     * <p><b>为什么不能用「比上一名早/晚 1 秒」</b>：书架上常有一整段完全相同的排序时间
     * （典型：一批从未打开过的电子书 lastOpenTime 全是 0），旧算法会给被拖项「上一名 ± 1s」，
     * 它就比那一整段都「新」→ 被顶到那一段之前，位置直接冲出去。
     * 两邻居时间相同时中点无效 → 见 {@link #spreadEqualTimeRun}。</p>
     */
    private long computeDropSortTime(EbookBookAdapter adapter, int finalPosition,
                                     String skipKey, boolean favorite) {
        final boolean asc = (ebookSettings != null && ebookSettings.ebookSort == 3);
        int count = adapter.getDisplayedCount();
        long prevTime = 0L;
        boolean hasPrev = false;
        long nextTime = 0L;
        boolean hasNext = false;
        long minTime = Long.MAX_VALUE;
        long maxTime = Long.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            String key = adapter.getDragKeyAt(i);
            if (key == null || key.equals(skipKey)) continue;
            if (adapter.isFavoriteAtPosition(i) != favorite) continue;
            long t = adapter.getSortTimeAtPosition(i);
            if (i < finalPosition) {
                prevTime = t;   // 顺序遍历，结束时拿到的就是紧邻落点的那一条
                hasPrev = true;
            } else if (!hasNext) {
                nextTime = t;
                hasNext = true;
            }
            if (t < minTime) minTime = t;
            if (t > maxTime) maxTime = t;
        }
        long now = System.currentTimeMillis();
        if (hasPrev && hasNext) {
            long mid = prevTime + (nextTime - prevTime) / 2;   // 这样写不会像 (a+b)/2 那样溢出
            if (prevTime != nextTime && mid != prevTime && mid != nextTime) {
                return mid;
            }
            if (prevTime == nextTime) {
                spreadEqualTimeRun(adapter, finalPosition, prevTime, skipKey, favorite, asc);
                return prevTime;
            }
            return asc ? prevTime + 1L : prevTime - 1L;   // 只差 1ms：没有可插的中间值
        }
        if (hasPrev) {
            if (asc) return (maxTime == Long.MIN_VALUE) ? now : maxTime + 1L;
            return (minTime == Long.MAX_VALUE) ? now : minTime - 1L;
        }
        if (asc) return (minTime == Long.MAX_VALUE) ? now : minTime - 1L;
        return Math.max(now, (maxTime == Long.MIN_VALUE) ? 0L : maxTime + 1L);
    }

    /**
     * 同值兜底：落点两侧时间相同（无法用中点区分）时，把「落点之后、与 baseTime 同时间」的
     * 紧邻若干条依次退一格，给被拖项腾出位置。递减顺序正好与「时间大的在前」一致，
     * 所以这批条目彼此的相对顺序不会被破坏；遇到第一个时间不同的条目即停。
     */
    private void spreadEqualTimeRun(EbookBookAdapter adapter, int finalPosition, long baseTime,
                                    String skipKey, boolean favorite, boolean asc) {
        if (adapter == null) return;
        int count = adapter.getDisplayedCount();
        long t = baseTime;
        for (int i = finalPosition; i < count; i++) {
            String key = adapter.getDragKeyAt(i);
            if (key == null || key.equals(skipKey)) continue;
            if (adapter.isFavoriteAtPosition(i) != favorite) continue;
            if (adapter.getSortTimeAtPosition(i) != baseTime) break; // 只处理紧邻的同值段
            t = asc ? (t + 1L) : (t - 1L);
            applyDragSortTime(-1, key, t);
        }
    }

    /** 把排序键写到条目上：电子书 = 最后打开时间（可持久化），分组 = 手工排序键。 */
    private void applyDragSortTime(int pageIndex, String key, long time) {
        if (key == null) return;
        if (EbookBookAdapter.isGroupKey(key)) {
            EbookGroup g = findGroupById(EbookBookAdapter.groupIdOf(key));
            if (g == null) return;
            g.setManualSortTime(time);
            lib.updateGroup(g);
        } else {
            TxtBook b = lib.get(key);
            if (b == null) return;
            b.setLastOpenTime(time);
            lib.add(b);
        }
    }

    /** 拖动（含取消）后的统一收尾：丢掉冻结顺序，按刚改过的时间重新排序。 */
    /**
     * 整批（多选）拖动松手落地：把这一批<b>连续</b>排到落点处。
     * <p>成员彼此的先后沿用拖动前的显示顺序，整批合成一段插在落点 —— 不再各自回到原来的位置。
     * 与漫画侧 {@code MainActivity#onDragBatchDrop} 同一套口径。</p>
     */
    private void onBatchDragDrop(int pageIndex, int dropSlot, List<String> keys,
                                 boolean hasPrev, long prevTime, boolean hasNext, long nextTime,
                                 String nextAnchorKey) {
        if (keys == null || keys.isEmpty()) return;
        if (!isDragReorderEnabled()) {
            // 名称 / 页数排序没有可写的顺序键 → 拖动不改序，整批回到原位（也只能如此）
            refreshAfterDrag(pageIndex);
            return;
        }
        applyBatchDropTimes(pageIndex, keys, hasPrev, prevTime, hasNext, nextTime, nextAnchorKey);
        refreshAfterDrag(pageIndex);
    }

    /**
     * 给整批 N 条算出一串<b>严格递增</b>的排序键，让它们连续落在落点处。
     * <p>单条的中点法只能给出一个值；这一批需要 N 个互不相同的值 —— 值一旦重复，稳定排序只会
     * 沿用原顺序，这一批就会散回原位。做法：先把时间归一到「列表方向」的键（值越大越靠后，
     * 倒序取 −t），正序倒序就变成同一道题：在 prevKey 与 nextKey 之间均分 N 个位置。</p>
     */
    private void applyBatchDropTimes(int pageIndex, List<String> keys,
                                     boolean hasPrev, long prevTime,
                                     boolean hasNext, long nextTime, String nextAnchorKey) {
        final int n = keys.size();
        final boolean asc = (ebookSettings != null && ebookSettings.ebookSort == 3);
        final long prevKey = asc ? prevTime : -prevTime;
        final long nextKey = asc ? nextTime : -nextTime;
        final long[] result = new long[n];
        if (hasPrev && hasNext) {
            final long gap = nextKey - prevKey;
            if (gap >= n + 1) {
                final long step = gap / (n + 1);
                for (int i = 0; i < n; i++) result[i] = prevKey + step * (i + 1);
            } else {
                // 空间不够（最常见：整段从未打开过的书时间都是 0）→ 把落点之后的同值段整体
                // 往后推 n+1 个刻度，给这一批腾出连续位置
                long push = prevKey + (n + 1) - nextKey;
                pushRunAfter(pageIndex, nextAnchorKey, nextTime, push, asc);
                for (int i = 0; i < n; i++) result[i] = prevKey + (i + 1);
            }
        } else if (hasPrev) {
            for (int i = 0; i < n; i++) result[i] = prevKey + (i + 1);
        } else if (hasNext) {
            for (int i = 0; i < n; i++) result[i] = nextKey - (n - i);
        } else {
            for (int i = 0; i < n; i++) result[i] = i;
        }
        for (int i = 0; i < n; i++) {
            applyDragSortTime(pageIndex, keys.get(i), asc ? result[i] : -result[i]);
        }
    }

    /**
     * 把「落点之后、与 baseTime 同值」的紧邻一段整体往后推 push 个刻度（倒序即时间 −push）。
     * <p>整段一起平移，彼此的相对顺序不变；遇到第一个时间不同的条目就停，改动范围只落在
     * 真正需要让位的那一小段里，不会重写整个书架的时间戳。</p>
     */
    private void pushRunAfter(int pageIndex, String anchorKey, long baseTime, long push, boolean asc) {
        EbookBookAdapter adapter = adapterForPage(pageIndex);
        if (adapter == null || anchorKey == null) return;
        final int start = adapter.indexOfDragKey(anchorKey);
        if (start < 0) return;
        final int total = adapter.getDisplayedCount();
        for (int i = start; i < total; i++) {
            String k = adapter.getDragKeyAt(i);
            if (k == null) continue;
            if (adapter.getSortTimeAtPosition(i) != baseTime) break; // 只推紧邻的同值段
            applyDragSortTime(pageIndex, k, asc ? baseTime + push : baseTime - push);
        }
    }

    private void refreshAfterDrag(int pageIndex) {
        // 走到这里 = 这次拖动没有确认建组（取消 / 换位 / 合并失败）→ 弹窗期留下的素材作废
        discardPendingGroupLanding();
        EbookBookAdapter adapter = adapterForPage(pageIndex);
        if (adapter != null) {
            // ★松手即合并时这一批是故意不回列表的（见 keepStackHiddenOnRelease）：
            // 收尾动画期间它们不该出现。真正要显示时（建组完成 / 用户取消 / 合并后的重排）
            // 一律走这里还原，紧接着的 refreshMixedOrder 会把顺序刷新出去。
            adapter.clearDragHiddenKeys();
            adapter.endDragOrder();
            adapter.refreshMixedOrder();
        }
    }

    /** 松手时落在另一个条目上：书→书 新建分组；书→分组 移入；分组→分组 合并（选择名称）。 */
    private void handleDragCombine(int pageIndex, int finalPosition, String draggedKey, String targetKey) {
        EbookBookAdapter adapter = adapterForPage(pageIndex);
        boolean draggedIsGroup = EbookBookAdapter.isGroupKey(draggedKey);
        boolean targetIsGroup = EbookBookAdapter.isGroupKey(targetKey);
        String targetShelfId = null;
        if (pageIndex >= 0 && pageIndex < pages.size()) {
            String id = pages.get(pageIndex).id;
            targetShelfId = ("all".equals(id) || "unshelved".equals(id)) ? "" : id;
        }
        if (draggedIsGroup && !targetIsGroup) {
            // 分组不能并入电子书（电子书不是容器）→ 落点退化为「换位」（仅可改序时）
            if (adapter != null && isDragReorderEnabled()) {
                int fromPos = adapter.indexOfDragKey(draggedKey);
                int toPos = adapter.indexOfDragKey(targetKey);
                if (fromPos >= 0 && toPos >= 0 && fromPos != toPos) {
                    adapter.moveInDragOrder(fromPos, toPos);
                }
            }
            refreshAfterDrag(pageIndex);
            return;
        }
        // 只解冻顺序、不刷新：位置数据后面算落点还要用
        if (adapter != null) adapter.endDragOrder();
        if (draggedIsGroup) {
            EbookGroup source = findGroupById(EbookBookAdapter.groupIdOf(draggedKey));
            EbookGroup target = findGroupById(EbookBookAdapter.groupIdOf(targetKey));
            if (source == null || target == null) {
                refreshAfterDrag(pageIndex);
                return;
            }
            promptMergeGroups(source, target, pageIndex, finalPosition);
            return;
        }
        if (targetIsGroup) {
            EbookGroup target = findGroupById(EbookBookAdapter.groupIdOf(targetKey));
            if (target == null) {
                refreshAfterDrag(pageIndex);
                return;
            }
            // ★多选「多本一起拖」：落地对象是整套选中项（被拖的那一本必在其中），
            //   否则只作用于被拖的这一本 —— 两种情况由 dragMemberPaths 统一给出。
            //   ★成员列表必须在 exitSelectionMode() 之前取好（下面两个方法内都会退出多选）。
            addBooksIntoGroupByDrag(target, dragMemberPaths(pageIndex, draggedKey), false);
        } else {
            if (draggedKey.equals(targetKey)) {
                refreshAfterDrag(pageIndex);
                return;
            }
            promptCreateGroupByDrag(dragMemberPaths(pageIndex, draggedKey), draggedKey,
                    targetKey, targetShelfId);
        }
    }

    /**
     * 本次拖动要一起落地的电子书路径。
     * <p>多选态「多本一起拖」（{@link EbookBookAdapter#isMultiDrag}）返回<b>整套选中项</b>
     * （被拖的那一本必在其中）；否则只返回被拖的这一本。</p>
     * <p>★必须在 {@code exitSelectionMode()} <b>之前</b>调用：退出多选会清空选择集。</p>
     */
    private List<String> dragMemberPaths(int pageIndex, String draggedKey) {
        List<String> members = new ArrayList<>();
        EbookBookAdapter adapter = adapterForPage(pageIndex);
        if (adapter != null && adapter.isMultiDrag(draggedKey)) {
            for (String p : adapter.getSelectedBookPaths()) {
                if (p != null && !members.contains(p)) members.add(p);
            }
        }
        if (draggedKey != null && !EbookBookAdapter.isGroupKey(draggedKey)
                && !members.contains(draggedKey)) {
            members.add(draggedKey);
        }
        return members;
    }

    /**
     * 拖动建组的默认名：取被拖那一本的**书名**（{@link TxtBook#getTitle()} 默认就是
     * 去掉扩展名的文件名，与卡片上显示的一致）。
     * <p>存储里查不到（理论上不会）就用文件名兜底，剥离规则与 {@code TxtBook} 的构造保持一致
     * （去掉最后一个「.后缀」），保证弹框里始终有个可直接改的默认值、不会退回空串。</p>
     */
    private String defaultGroupNameOf(String path) {
        TxtBook b = (lib != null && path != null) ? lib.get(path) : null;
        if (b != null && b.getTitle() != null && !b.getTitle().trim().isEmpty()) {
            return b.getTitle().trim();
        }
        if (path == null) return "";
        return new File(path).getName().replaceAll("(?i)\\.[^.]+$", "").trim();
    }

    /**
     * 电子书拖到电子书上 → 新建分组（名字可改，默认名取被拖那一本的书名）。
     * <p>{@code members} 是本次要一起入组的整套电子书：多选「多本一起拖」时是全部选中项，
     * 否则只有被拖的那一本。★成员列表必须由调用方<b>在退出多选之前</b>取好（见 dragMemberPaths）。</p>
     */
    private void promptCreateGroupByDrag(final List<String> members, final String draggedPath,
                                         final String otherPath, final String shelfId) {
        androidx.appcompat.app.AlertDialog dlg =
                GlassDialogs.input(requireContext(), isAppDark(), "新建分组", "请输入分组名称",
                        defaultGroupNameOf(draggedPath),
                        "确定", (name) -> {
                            if (name == null || name.trim().isEmpty()) {
                                FileUtils.makeText(requireContext(), "分组名称不能为空");
                                refreshAfterDataChange();
                                return;
                            }
                            createGroupByDrag(name.trim(), members, otherPath, shelfId);
                        }, "取消", () -> {
                            // 取消 = 不建组 → 空位要还回去，弹窗期存的素材作废
                            discardPendingGroupLanding();
                            refreshAfterDataChange();
                        });
        // ★返回键 / 点弹窗外关掉时「取消」回调不会走，而这批书在合并收尾期间是**故意隐藏**的
        // （见 keepStackHiddenOnRelease）—— 不还原就会一直不显示。
        if (dlg != null) dlg.setOnCancelListener(d -> {
            discardPendingGroupLanding();
            refreshAfterDataChange();
        });
    }

    /**
     * 用拖到一起的电子书建分组（归属跟随当前书架），建完这些书都不再以单本形式出现在书架上。
     * <p>{@code members} 是整套要入组的书（多选一起拖时就是全部选中项），{@code otherPath} 是
     * 松手时压着的那一本；两者都由 {@link EbookGroup#addBookPath} 按路径去重。</p>
     */
    private void createGroupByDrag(String name, List<String> members, String otherPath, String shelfId) {
        if (sel.active) exitSelectionMode();   // 这些书马上从扁平列表消失，别让底栏停在假状态上
        String shelf = (shelfId == null) ? "" : shelfId;
        EbookGroup g = new EbookGroup(name, shelf);
        List<String> all = new ArrayList<>();
        if (members != null) {
            for (String p : members) {
                if (p != null && !p.isEmpty() && !all.contains(p)) all.add(p);
            }
        }
        if (otherPath != null && !otherPath.isEmpty() && !all.contains(otherPath)) all.add(otherPath);
        for (String p : all) {
            g.addBookPath(p);
            // 归属对齐：分组挂在某书架下时，组内书的 shelfId 必须一致（电子书只有这一个归属字段）
            lib.setBookShelf(p, shelf);
        }
        // 「新建分组排在最前」由 EbookGroup.getSortTime() 的 createdAt 兜底达成
        // （max(组内最后阅读时间, 建组时间)），★不要再写 manualSortTime=now ——
        // 那会把分组永久钉在建组那一刻，之后组内书被阅读时整组不再前移。
        lib.addGroup(g);
        // ★还原「合并收尾期间故意隐藏」的这批（与漫画书架同口径）：只 rebuild，不单独 notify
        clearDragHiddenKeysOnAllPages();
        refreshAfterDataChange();
        // ★确认之后要有「收进分组」的动画（用户口径：和拖进已有分组一样），
        // 而不是空位被填、分组卡凭空出现。素材来自弹窗期间保留的那块空位。
        playPendingGroupLanding(EbookBookAdapter.KEY_PREFIX_GROUP + g.getId());
        FileUtils.makeText(requireContext(),
                "已创建分组：" + name + "（" + g.getBookCount() + " 本）");
    }

    /** 电子书拖到分组上 → 移入该分组（多选「多本一起拖」时整批一起移入）。 */
    private void addBooksIntoGroupByDrag(EbookGroup group, List<String> paths, boolean silent) {
        if (group == null || paths == null || paths.isEmpty()) return;
        if (sel.active) exitSelectionMode();
        EbookGroup fresh = findGroupById(group.getId());
        if (fresh == null) return;
        for (String path : paths) {
            if (path == null || path.isEmpty()) continue;
            fresh.addBookPath(path);
            lib.setBookShelf(path, fresh.getShelfId());   // 归属对齐到分组所属书架
        }
        lib.updateGroup(fresh);
        clearDragHiddenKeysOnAllPages();
        refreshAfterDataChange();
        if (!silent) {
            FileUtils.makeText(requireContext(),
                    "已移入「" + fresh.getName() + "」（共 " + fresh.getBookCount() + " 本）");
        }
    }

    /** 分组拖到分组上 → 合并成一个分组，名称由用户在这两个名字里选。 */
    private void promptMergeGroups(final EbookGroup source, final EbookGroup target,
                                   final int pageIndex, final int finalPosition) {
        String[] names = {target.getName(), source.getName()};
        androidx.appcompat.app.AlertDialog dlg =
                GlassDialogs.singleChoice(requireContext(), isAppDark(), "合并分组：用哪个名称？", names, 0,
                        (which) -> mergeGroups(source, target,
                                (which == 0) ? target.getName() : source.getName(), pageIndex, finalPosition),
                        "取消", () -> refreshAfterDrag(pageIndex));
        // ★返回键 / 点弹窗外关掉时也要还原「合并收尾期间故意隐藏」的那几本（原因同
        // promptCreateGroupByDrag）
        if (dlg != null) dlg.setOnCancelListener(d -> refreshAfterDrag(pageIndex));
    }

    private void mergeGroups(EbookGroup source, EbookGroup target, String name,
                             int pageIndex, int finalPosition) {
        if (source == null || target == null) {
            refreshAfterDrag(pageIndex);
            return;
        }
        if (sel.active) exitSelectionMode();
        EbookBookAdapter adapter = adapterForPage(pageIndex);
        // 合并后的分组留在你拖到的位置上：与普通拖动同一套算法（跳过合并后的这个分组自己）
        long newTime = (adapter != null)
                ? computeDropSortTime(adapter, finalPosition,
                        EbookBookAdapter.KEY_PREFIX_GROUP + target.getId(), target.isFavorite())
                : System.currentTimeMillis();
        EbookGroup freshTarget = findGroupById(target.getId());
        EbookGroup freshSource = findGroupById(source.getId());
        if (freshTarget == null || freshSource == null) {
            refreshAfterDataChange();
            return;
        }
        freshTarget.setName(name);
        for (String path : new ArrayList<>(freshSource.getBookPaths())) {
            freshTarget.addBookPath(path);   // addBookPath 内部已去重
        }
        freshTarget.setManualSortTime(newTime);
        lib.updateGroup(freshTarget);
        lib.deleteGroup(freshSource.getId());
        refreshAfterDataChange();
        FileUtils.makeText(requireContext(),
                "已合并为「" + name + "」（共 " + freshTarget.getBookCount() + " 本）");
    }

    // ==================== 搜索（悬浮球「搜索电子书」） ====================

    private void setupSearch() {
        if (searchEdit != null) {
            searchEdit.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int st, int b, int c) {}

                @Override public void onTextChanged(CharSequence s, int st, int b, int c) {
                    searchQuery = s.toString().trim();
                    if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
                }

                @Override public void afterTextChanged(Editable s) {}
            });
        }
        if (searchClose != null) searchClose.setOnClickListener(v -> stopSearch());
    }

    public void startSearch() {
        if (searchBar != null) searchBar.setVisibility(View.VISIBLE);
        if (searchEdit != null) {
            searchEdit.setText("");
            searchEdit.requestFocus();
            InputMethodManager imm = (InputMethodManager) requireContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(searchEdit, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    public void stopSearch() {
        searchQuery = "";
        if (searchEdit != null) {
            searchEdit.setText("");
            InputMethodManager imm = (InputMethodManager) requireContext()
                    .getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(searchEdit.getWindowToken(), 0);
        }
        if (searchBar != null) searchBar.setVisibility(View.GONE);
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
    }

    /** 供 MainWindow 顶部搜索栏输入时调用（电子书模式） */
    public void applySearch(String query) {
        searchQuery = query == null ? "" : query.trim();
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
    }

    /** 设置搜索范围（true=所有书架；false=当前书架） */
    public void setSearchAll(boolean all) {
        ebookSearchAll = all;
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
    }

    /** 当前搜索范围是否为「所有书架」 */
    public boolean isSearchAll() {
        return ebookSearchAll;
    }

    /** 复位搜索范围到「当前书架」（每次打开电子书搜索时由 MainActivity 调用） */
    public void resetSearchScope() {
        setSearchAll(false);
    }

    // ==================== 书架管理 ====================

    public void addEbookShelf() {
        showAddShelfDialog();
    }

    private void showAddShelfDialog() {
        // 使用与漫画一致的「玻璃弹框」统一样式
        GlassDialogs.input(requireContext(), isAppDark(),
                getString(R.string.ebook_shelf_add_title),
                getString(R.string.ebook_shelf_name_hint), null,
                getString(android.R.string.ok), (name) -> {
                    if (name == null || name.isEmpty()) return;
                    EbookShelf s = lib.addShelf(name);
                    if (s != null) {
                        FileUtils.makeText(requireContext(),
                                getString(R.string.ebook_shelf_added, name));
                        rebuildShelves(pages.size()); // 新书架追加在末尾
                    }
                },
                getString(android.R.string.cancel), null);
    }

    private void confirmDeleteShelf(final EbookShelf shelf, final Runnable onChanged) {
        // 与漫画删除书架一致：互斥单选（同时删除书架内的电子书 / 电子书移动到首页），默认同时删除
        final boolean dark = isAppDark();
        TextView msg = new TextView(requireContext());
        msg.setText(getString(R.string.ebook_shelf_delete_confirm, shelf.getName()));
        msg.setTextColor(dark ? 0xE6FFFFFF : 0xFF1C1B1F);
        msg.setTextSize(15);
        msg.setLineSpacing(6, 1);

        final RadioButton rbDelete = GlassDialogs.radioOption(requireContext(), dark,
                getString(R.string.ebook_shelf_delete_with_books));
        final RadioButton rbMoveHome = GlassDialogs.radioOption(requireContext(), dark,
                getString(R.string.ebook_shelf_delete_unshelve));
        rbDelete.setChecked(true);
        RadioGroup shelfOptions = GlassDialogs.radioGroup(requireContext(), rbDelete, rbMoveHome);

        GlassDialogs.showCheckable(requireContext(), dark,
                getString(R.string.ebook_shelf_delete_title), msg, shelfOptions,
                getString(android.R.string.ok), (checked) -> {
                    // 先收集该书架内的电子书路径，再按选中项决定：一并删除 or 移动到首页
                    List<String> paths = new ArrayList<>();
                    for (TxtBook b : lib.getByShelf(shelf.getId())) {
                        paths.add(b.getPath());
                    }
                    startShelfDelete(shelf, paths, rbDelete.isChecked(), onChanged);
                },
                getString(android.R.string.cancel), null);
    }

    /**
     * 删除书架（含其电子书）：书多时同样把「先处理书、再删书架」整段挪到后台，
     * 过程只显示底部非模态的「正在删除中…」胶囊，期间可正常操作别的功能。
     *
     * @param deleteBooks true = 同时删除书架内电子书；false = 电子书移动到首页（未分类）
     */
    private void startShelfDelete(final EbookShelf shelf, final List<String> paths,
                                  final boolean deleteBooks, final Runnable onChanged) {
        if (isEbookBusy()) {
            FileUtils.makeText(requireContext(), getString(R.string.ebook_busy_wait));
            return;
        }
        final int n = (paths == null) ? 0 : paths.size();
        if (n == 0) {
            // 空书架：没有书要处理，直接删记录（无需后台）
            lib.removeShelf(shelf.getId());
            rebuildShelves(0);
            FileUtils.makeText(requireContext(),
                    getString(R.string.ebook_shelf_deleted_unshelved, 0));
            if (onChanged != null) onChanged.run();
            return;
        }
        final String shelfId = shelf.getId();
        deleteBusy = true;
        deleteRefreshPending = false;
        showBusy(getString(R.string.ebook_deleting));
        final Context appCtx = requireContext().getApplicationContext();
        ebookIoExecutor.execute(() -> {
            TxtLibraryManager bg = new TxtLibraryManager(appCtx);
            // ★必须传 false：本流程是「书架连同其中的电子书一起移出书库」，**不删磁盘文件** ——
            //   与漫画侧 deleteBookShelf 完全一致（那边也只 removeComicPath，一个文件都不动）。
            //   而 deleteBooks 的 deleteLocal = true 现在会删**用户磁盘上的原文件**（见 TxtLibraryManager），
            //   删书架这里没有「删除本地文件」的二次确认，绝不能带上它。
            if (deleteBooks) bg.deleteBooks(paths, false);
            else bg.setBooksShelf(paths, "");
            bg.removeShelf(shelfId);
            // 后台不能调 Fragment.getString：用 ApplicationContext 取文案
            final String tip = deleteBooks
                    ? appCtx.getString(R.string.ebook_shelf_deleted_with_books, n)
                    : appCtx.getString(R.string.ebook_shelf_deleted_unshelved, n);
            uiHandler.post(() -> {
                deleteBusy = false;
                if (!isAdded() || getView() == null) {
                    deleteRefreshPending = true;
                    return;
                }
                hideBusy();
                rebuildShelves(0);
                if (onChanged != null) onChanged.run();
                FileUtils.makeText(requireContext(), tip);
            });
        });
    }

    /** 书架操作菜单（照搬漫画 onBookShelfLongClick）：收藏/取消收藏、重命名、删除。
     *  onChanged 在任一操作成功后回调，用于刷新外层「所有书架」抽屉。 */
    private void showShelfOperationsSheet(final EbookShelf shelf, final Runnable onChanged) {
        final boolean isFavorite = shelf != null && shelf.isFavorite();
        BottomSheetDialog sheet = MaterialDialogs.bottomSheet(
                (AppCompatActivity) requireActivity(), isAppDark());
        Context themed = new ContextThemeWrapper(requireContext(),
                isAppDark() ? R.style.ThemeOverlay_App_BottomSheet : R.style.ThemeOverlay_App_BottomSheet_Light);
        View content = LayoutInflater.from(themed).inflate(R.layout.dialog_operations_sheet, null);
        TextView sheetTitle = content.findViewById(R.id.sheet_title);
        if (sheetTitle != null) {
            sheetTitle.setText(getString(R.string.ebook_shelf_ops_title, shelf != null ? shelf.getName() : ""));
        }
        ListView listView = content.findViewById(R.id.actions_list);

        final String[] labels = {
                isFavorite ? getString(R.string.ebook_shelf_unfavorite) : getString(R.string.ebook_shelf_favorite),
                getString(R.string.ebook_shelf_rename),
                getString(R.string.ebook_delete)
        };
        final int[] icons = {
                isFavorite ? R.drawable.ic_star_empty : R.drawable.ic_star_filled,
                R.drawable.ic_sheet_edit,
                R.drawable.ic_sheet_delete
        };
        final boolean[] danger = {false, false, true};

        listView.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() { return labels.length; }
            @Override
            public Object getItem(int i) { return labels[i]; }
            @Override
            public long getItemId(int i) { return i; }
            @Override
            public View getView(int i, View cv, ViewGroup p) {
                if (cv == null) cv = LayoutInflater.from(p.getContext())
                        .inflate(R.layout.item_sheet_action, p, false);
                ImageView icon = cv.findViewById(R.id.action_icon);
                TextView text = cv.findViewById(R.id.action_text);
                icon.setImageResource(icons[i]);
                int tint;
                if (i == 0) {
                    tint = isFavorite ? R.color.dialog_btn_blue : R.color.star_yellow;
                } else if (danger[i]) {
                    tint = R.color.dialog_danger;
                } else {
                    tint = R.color.dialog_btn_blue;
                }
                icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                        ContextCompat.getColor(p.getContext(), tint)));
                text.setText(labels[i]);
                text.setTextColor(ContextCompat.getColor(p.getContext(),
                        danger[i] ? R.color.dialog_danger
                                : (isAppDark() ? android.R.color.white : R.color.dialog_text_primary_light)));
                return cv;
            }
        });

        listView.setOnItemClickListener((parent, view, position, id) -> {
            switch (position) {
                case 0:
                    toggleShelfFavorite(shelf, onChanged);
                    break;
                case 1:
                    renameEbookShelf(shelf, onChanged);
                    break;
                case 2:
                    confirmDeleteShelf(shelf, onChanged);
                    break;
            }
            sheet.dismiss();
        });

        sheet.setContentView(content);
        sheet.show();
    }

    private void toggleShelfFavorite(final EbookShelf shelf, final Runnable onChanged) {
        if (shelf == null) return;
        boolean newFav = !shelf.isFavorite();
        shelf.setFavorite(newFav);
        lib.setShelfFavorite(shelf.getId(), newFav);
        FileUtils.makeText(requireContext(),
                getString(newFav ? R.string.ebook_shelf_favorited : R.string.ebook_shelf_unfavorited, shelf.getName()));
        rebuildShelves(-1);
        if (onChanged != null) onChanged.run();
    }

    private void renameEbookShelf(final EbookShelf shelf, final Runnable onChanged) {
        if (shelf == null) return;
        GlassDialogs.input(requireContext(), isAppDark(),
                getString(R.string.ebook_shelf_rename_title),
                getString(R.string.ebook_shelf_name_hint), shelf.getName(),
                getString(android.R.string.ok), (newName) -> {
                    if (newName == null || newName.trim().isEmpty()) {
                        FileUtils.makeText(requireContext(),
                                getString(R.string.ebook_shelf_name_empty));
                        return;
                    }
                    String name = newName.trim();
                    lib.renameShelf(shelf.getId(), name);
                    FileUtils.makeText(requireContext(),
                            getString(R.string.ebook_shelf_renamed, name));
                    rebuildShelves(-1);
                    if (onChanged != null) onChanged.run();
                },
                getString(android.R.string.cancel), null);
    }

    /** 所有书架：底部抽屉（与漫画所有书架同款样式，带搜索过滤），点击跳转到对应书架页 */
    public void showAllShelves() {
        final List<EbookShelf> allShelves = new ArrayList<>(lib.getShelves());
        final List<EbookShelf> display = new ArrayList<>();
        final List<Integer> pageIndex = new ArrayList<>();

        BottomSheetDialog sheet = MaterialDialogs.bottomSheet(
                (AppCompatActivity) requireActivity(), isAppDark());
        Context themed = new ContextThemeWrapper(requireContext(),
                isAppDark() ? R.style.ThemeOverlay_App_BottomSheet : R.style.ThemeOverlay_App_BottomSheet_Light);
        View content = LayoutInflater.from(themed).inflate(R.layout.dialog_move_sheet, null);
        ((TextView) content.findViewById(R.id.sheet_title)).setText(R.string.ebook_shelf_list_title);
        EditText searchEdit = content.findViewById(R.id.search_edit);
        RecyclerView listView = content.findViewById(R.id.bookshelf_list);

        // 列表高度上限：仅当内容过多时才固定为屏幕 55%，数据少时保持贴合内容
        int maxListHeight = (int) (getResources().getDisplayMetrics().heightPixels * 0.55f);
        ViewGroup.LayoutParams lp = listView.getLayoutParams();
        listView.setLayoutManager(new LinearLayoutManager(requireContext()));

        // 用单元素数组持有 fill：避免 blank-final 被 lambda 捕获时的"可能未初始化"报错
        // （fill 的赋值在适配器创建之后，适配器内长按回调仍需引用它）
        final Runnable[] fill = {null};

        final RecyclerView.Adapter<RecyclerView.ViewHolder> adapter =
                new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override
            public int getItemCount() { return display.size(); }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int vt) {
                View v = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_sheet_shelf, parent, false);
                return new RecyclerView.ViewHolder(v) {};
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder h, int pos) {
                int page = pageIndex.get(pos);
                ImageView icon = h.itemView.findViewById(R.id.row_icon);
                TextView text = h.itemView.findViewById(R.id.row_text);
                EbookShelf s = display.get(pos);
                if (s == null) {
                    // 虚拟页（全部 / 未分类）不显示收藏星标，也不响应长按操作
                    icon.setVisibility(View.GONE);
                    if (page == 0) {
                        text.setText(getString(R.string.ebook_shelf_all) + " (" + countFor("all") + ")");
                    } else {
                        text.setText(getString(R.string.ebook_shelf_unshelved) + " (" + countFor("unshelved") + ")");
                    }
                } else {
                    // 真实书架：收藏时显示金色星标（与漫画所有书架抽屉一致）
                    if (s.isFavorite()) {
                        icon.setVisibility(View.VISIBLE);
                        icon.setImageResource(R.drawable.ic_star_filled);
                        icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                                ContextCompat.getColor(requireContext(), R.color.star_yellow)));
                    } else {
                        icon.setVisibility(View.GONE);
                    }
                    text.setText(s.getName() + " (" + countFor(s.getId()) + ")");
                }
                h.itemView.setOnClickListener(v -> {
                    int p = h.getAdapterPosition();
                    if (p < 0 || p >= pageIndex.size()) return;
                    pager.setCurrentItem(pageIndex.get(p), true);
                    sheet.dismiss();
                });
                // 真实书架长按照搬漫画：弹出 收藏/取消收藏、重命名、删除 操作菜单
                h.itemView.setOnLongClickListener(v -> {
                    int p = h.getAdapterPosition();
                    if (p < 0 || p >= display.size()) return false;
                    EbookShelf sh = display.get(p);
                    if (sh == null) return false;
                    showShelfOperationsSheet(sh, () -> {
                        allShelves.clear();
                        allShelves.addAll(lib.getShelves());
                        fill[0].run();
                    });
                    return true;
                });
            }
        };
        listView.setAdapter(adapter);

        fill[0] = () -> {
            String q = searchEdit.getText().toString().trim().toLowerCase();
            display.clear();
            pageIndex.clear();
            display.add(null); pageIndex.add(0);           // 所有书架（首页）
            display.add(null); pageIndex.add(1);           // 未上架
            for (int i = 0; i < allShelves.size(); i++) {
                EbookShelf s = allShelves.get(i);
                if (q.isEmpty() || s.getName().toLowerCase().contains(q)) {
                    display.add(s);
                    pageIndex.add(i + 2);                 // 真实书架从 ViewPager2 第 2 页起
                }
            }
            adapter.notifyDataSetChanged();
            // 高度贴合数据量：先把高度还原为 wrap_content，待布局完成后实测内容高度，
            // 仅当超过上限（屏幕 55%）才固定为可滚动高度；数据少时抽屉自然变矮。
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            listView.setLayoutParams(lp);
            listView.post(() -> {
                int contentH = listView.getHeight();
                if (contentH > maxListHeight) {
                    lp.height = maxListHeight;
                    listView.setLayoutParams(lp);
                }
            });
        };
        fill[0].run();

        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { fill[0].run(); }
            @Override public void afterTextChanged(Editable s) { }
        });

        sheet.setContentView(content);
        sheet.show();
    }

    // ==================== 导入（支持多选） ====================

    public void importEbooks() {
        // 改用本应用文件浏览器（纯选择器模式，自带全选），仅显示 .txt 文件；
        // 允许勾选文件夹（整目录导入）与“同时创建书架”：确认选择时弹“是否添加电子书”框，
        // 选项与漫画添加**完全一致**（互斥单选：在当前书架添加【默认】/ 同时创建书架：X /
        // 在当前书架新建分组：Y；勾选里有文件夹时另有「将所选文件夹创建为分组」勾选框）。
        Intent intent = new Intent(requireActivity(), FileBrowserActivity.class);
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_MODE, FileBrowserActivity.PICK_MODE_TXT);
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_TITLE, "选择电子书");
        intent.putExtra(FileBrowserActivity.EXTRA_ALLOW_CREATE_SHELF, true);
        // 允许勾选文件夹：勾中文件夹＝把其中（含各级子目录）的全部 .txt 一并导入，
        // 与漫画「添加漫画」里勾选文件夹的用法一致；文件夹是否「已添加」也按同一口径判定
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_FOLDERS, true);
        // 两步式选择：先自由浏览目录（底部＝取消 / 宫格或列表 / 选择），点「选择」后才进多选
        // —— 与漫画「添加漫画」的走法完全一致（原先一进来就常驻多选态，没法先看目录）
        intent.putExtra(FileBrowserActivity.EXTRA_STEP_SELECT, true);
        // 已导入电子书的**绝对路径**传给浏览器：列表里给这些 TXT 打五角星并禁止再勾选
        // （与漫画侧「已添加的项打星且禁选」完全对齐 —— 同一把尺，见 FileUtils.pathKey）
        intent.putStringArrayListExtra(FileBrowserActivity.EXTRA_ADDED_BOOK_PATHS,
                new ArrayList<>(lib.getAddedBookPaths()));
        // 传入「当前书架名」，口径与 currentShelfDisplayName() 完全一致：站在真实书架页 → 该书架名；
        // 「全部 / 未分类」页 → 「未分类」（其 shelfId 为空串，见 currentShelfIdOrEmpty）。
        // ★必须**无条件**传：选择页只按「书架名是否为空」决定要不要给出第三项
        //   「在当前书架新建分组：Y」。原先只在真实书架页才传，而电子书 Tab 默认就停在「全部」页，
        //   于是确认框常年只有两项，与漫画添加不一致（用户要求两端选项完全一样）。
        intent.putExtra(FileBrowserActivity.EXTRA_CURRENT_SHELF_NAME, currentShelfDisplayName());
        startActivityForResult(intent, REQ_PICK_TXT);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_TXT || resultCode != requireActivity().RESULT_OK || data == null) return;

        // 从文件浏览器（纯选择器模式）回传的绝对路径列表，转为 Uri 逐个导入
        ArrayList<String> paths = data.getStringArrayListExtra(FileBrowserActivity.EXTRA_SELECTED_PATHS);
        if (paths == null || paths.isEmpty()) return;

        // “同时创建书架 / 在当前书架新建分组”的回传状态 + 当前浏览目录名（用于新书架/新分组命名）
        boolean createShelf = data.getBooleanExtra(FileBrowserActivity.EXTRA_CREATE_SHELF, false);
        boolean createGroup = data.getBooleanExtra(FileBrowserActivity.EXTRA_CREATE_GROUP, false);
        String groupName = data.getStringExtra(FileBrowserActivity.EXTRA_GROUP_NAME);
        String dirName = data.getStringExtra(FileBrowserActivity.EXTRA_CURRENT_DIR_NAME);
        // 新建书架的名称（勾选单个文件夹时 = 该目录名 / 父目录名；多选时 = 当前浏览目录名）
        String shelfName = data.getStringExtra(FileBrowserActivity.EXTRA_SHELF_NAME);
        // 「将所选文件夹创建为分组」：勾选的文件夹清单（各自建成一个分组，组内＝该目录下本次导入的电子书）
        boolean groupPerFolder = data.getBooleanExtra(
                FileBrowserActivity.EXTRA_GROUP_PER_FOLDER, false);
        ArrayList<String> groupFolderDirs = data.getStringArrayListExtra(
                FileBrowserActivity.EXTRA_GROUP_FOLDER_DIRS);

        // 2) ★整段导入（复制文件 + 落库 + 归属书架/分组）挪到后台单线程执行。
        //    原先这里同步跑：每本复制一份文件（重 I/O）+ 每本 lib.add 一次（每次都「读整表 + 写整表」，
        //    几百本 = O(N²) 次 JSON 解析/序列化）→ 主线程被占满，界面黑屏、连返回都点不动。
        //    现在主线程只负责在底部显示非模态的「正在添加中… N/M」，用户可照常切页签、翻书架，
        //    添加完成后再弹结果提示（见 onImportFinished）。
        startEbookImport(paths, createShelf, createGroup, groupName, dirName,
                shelfName, groupPerFolder, groupFolderDirs);
    }

    // ==================== 批量导入（后台执行，不阻塞界面） ====================

    /** 后台导入的结果，供主线程刷新界面用。 */
    private static class ImportResult {
        int imported;        // 成功导入本数
        int failed;          // 无法读取（跳过）的本数
        String lastPath;     // 最后一本导入成功的路径（只导一本时直接打开阅读器）
        String newShelfId;   // 勾了「同时创建书架」→ 新书架 id（null = 没建）
        String newShelfName; // 同上，新书架名
        String newGroupName; // 勾了「在当前书架新建分组」→ 新分组名（null = 没建）
        List<String> newGroupNames = new ArrayList<>(); // 勾了「将所选文件夹创建为分组」→ 各新分组名
    }

    /**
     * 启动一次批量导入（立即返回，耗时工作全在后台）。
     * <p>★为什么要后台：复制文件是重 I/O、落库是整表 JSON 读写；跑在主线程就是「导入多了黑屏」。</p>
     * <p>★为什么要非模态：用户要求「能正常退到书架操作，等着添加成功」，所以期间只在底部显示一条
     * 「正在添加中… N/M」胶囊（不 clickable / 不 focusable，触摸穿透、不挡任何操作），
     * 完成后才弹结果提示。</p>
     */
    private void startEbookImport(final List<String> paths, final boolean createShelf,
                                  final boolean createGroup, final String groupName,
                                  final String dirName, final String shelfName,
                                  final boolean groupPerFolder,
                                  final List<String> groupFolderDirs) {
        if (paths == null || paths.isEmpty()) return;
        if (isEbookBusy()) {
            // 上一批（导入 / 删除）还在跑：不并发、也不阻塞，只提示一句
            FileUtils.makeText(requireContext(), getString(R.string.ebook_importing_wait));
            return;
        }
        // 归属书架必须先在主线程算好：currentShelfIdOrEmpty() 读的是当前页签（ViewPager 状态）
        final String curShelfId = currentShelfIdOrEmpty();
        importBusy = true;
        importRefreshPending = false;
        showBusy(getString(R.string.ebook_importing, 0, paths.size()));
        // 后台线程不能碰 Fragment 的 requireContext()：先取出 ApplicationContext
        final Context appCtx = requireContext().getApplicationContext();
        final List<Uri> uris = new ArrayList<>();
        for (String p : paths) uris.add(Uri.fromFile(new File(p)));

        ebookIoExecutor.execute(() -> {
            final ImportResult r = doImportInBackground(appCtx, uris, createShelf,
                    createGroup, groupName, dirName, shelfName, groupPerFolder,
                    groupFolderDirs, curShelfId);
            uiHandler.post(() -> onImportFinished(r));
        });
    }

    /** 后台线程执行：逐本登记 → 批量落库 → 归属书架/分组。只碰数据，绝不碰 View。 */
    private ImportResult doImportInBackground(Context ctx, List<Uri> uris, boolean createShelf,
                                              boolean createGroup, String groupName,
                                              String dirName, String shelfName,
                                              boolean groupPerFolder, List<String> groupFolderDirs,
                                              String curShelfId) {
        ImportResult r = new ImportResult();
        // 后台用一份自己的库管理实例（只持有 ApplicationContext；TxtLibraryManager 本身没有内存缓存，
        // 每次读写都直接落 SP），避免在非主线程碰 Activity 上下文
        TxtLibraryManager bgLib = new TxtLibraryManager(ctx);
        List<TxtBook> batch = new ArrayList<>();
        List<String> importedPaths = new ArrayList<>();
        int done = 0;
        for (Uri uri : uris) {
            // ★与漫画同口径：书库里记的就是**磁盘上的原文件路径**，绝不复制副本。
            //   好处：① 不占额外空间；② 原文件不搬家就一直可读；③ 「导出 → 清除数据 → 导入」天然打得开
            //   （清除数据只清记录、不动任何文件）。代价：原文件被删除 / 移动后这本书就读不了
            //   —— 漫画本来就是这个口径。拿不到真实路径（content:// 等）一律判为导入失败，
            //   宁可少导一本，也不要往书库里塞一条应用私有副本路径（历史教训见 2026-10-16 那轮）。
            String path = uri.getPath();
            if (path != null) path = path.replace("\\", "/");
            done++;
            postImportProgress(done, uris.size());
            if (path == null || path.isEmpty() || !isReadableFile(path)) {
                r.failed++;
                continue;
            }
            TxtBook book = new TxtBook(path);
            batch.add(book);
            importedPaths.add(path);
            // 每 25 本先落一次库：既避免一次性写太大，也避免中途进程被杀就一本不剩
            if (batch.size() % 25 == 0) bgLib.addBooks(batch);
        }
        r.imported = importedPaths.size();
        if (importedPaths.isEmpty()) return r;
        bgLib.addBooks(batch);   // 收尾一次（不足 25 本的余数）：批量方法只「读整表 + 写整表」各一次
        r.lastPath = importedPaths.get(importedPaths.size() - 1);

        // 归入书架：勾了「同时创建书架」→ 先建书架再归入（保证书架非空；导入失败也不会留下空书架）；
        // 否则归入当前页对应的书架；「全部 / 未分类」页 = 未分类（空串，见 EbookGroup.shelfId 注释）
        String assignedShelfId = curShelfId == null ? "" : curShelfId;
        if (createShelf) {
            // 书架名优先级：选择页指定的名字（勾选单个文件夹时 = 该目录名 / 父目录名）
            // → 当前浏览目录名 → 「新建书架」
            String resolvedName = (shelfName != null && !shelfName.trim().isEmpty())
                    ? shelfName.trim()
                    : ((dirName != null && !dirName.isEmpty()) ? dirName : "新建书架");
            EbookShelf s = bgLib.addShelf(resolvedName);
            if (s != null) {
                r.newShelfId = s.getId();
                r.newShelfName = s.getName();
                assignedShelfId = s.getId();
            }
        }
        if (!assignedShelfId.isEmpty()) bgLib.setBooksShelf(importedPaths, assignedShelfId);

        // 「在当前书架新建分组」：整组装进新建分组（组名取当前浏览目录名，为空回落「新建分组」）
        if (createGroup) {
            String gName = (groupName != null && !groupName.trim().isEmpty())
                    ? groupName.trim() : "新建分组";
            EbookGroup g = new EbookGroup(gName, assignedShelfId);
            for (String p : importedPaths) g.addBookPath(p);
            bgLib.addGroup(g);
            r.newGroupName = g.getName();
        }

        // 「将所选文件夹创建为分组」：勾选的每个文件夹各建一个分组（组名＝该文件夹名），
        // 组内＝来源路径落在该文件夹下（含子目录）的本批电子书。
        // 与「在当前书架新建分组」（整批一个组）互斥，选择页已保证不会同时为 true；
        // 可与「同时创建书架」并存（分组同样挂在新建的书架下）。
        if (groupPerFolder && !importedPaths.isEmpty()
                && groupFolderDirs != null && !groupFolderDirs.isEmpty()) {
            for (String dir : groupFolderDirs) {
                if (dir == null || dir.isEmpty()) continue;
                String folderKey = dir.replace("\\", "/");
                String prefix = folderKey.endsWith("/") ? folderKey : folderKey + "/";
                EbookGroup g = new EbookGroup(new File(folderKey).getName(), assignedShelfId);
                for (String p : importedPaths) {
                    if (p.equals(folderKey) || p.startsWith(prefix)) g.addBookPath(p);
                }
                if (g.getBookCount() > 0) {
                    bgLib.addGroup(g);
                    r.newGroupNames.add(g.getName());
                }
            }
        }
        return r;
    }

    /** 把分组名列表拼成「A、B、C」（跳过空名）。 */
    private static String joinNames(List<String> names) {
        StringBuilder sb = new StringBuilder();
        if (names != null) {
            for (String n : names) {
                if (n == null || n.isEmpty()) continue;
                if (sb.length() > 0) sb.append("、");
                sb.append(n);
            }
        }
        return sb.toString();
    }

    /** 后台 → 主线程的导入进度回调（只改胶囊上的文字）。 */
    private void postImportProgress(final int done, final int total) {
        uiHandler.post(() -> showBusy(getString(R.string.ebook_importing, done, total)));
    }

    /** 书库是否正忙（批量导入 / 批量删除共用一条胶囊，两者互斥）。 */
    private boolean isEbookBusy() {
        return importBusy || deleteBusy;
    }

    /**
     * 显示/更新底部忙碌胶囊（「正在添加中… N/M」/「正在删除中…」）。
     * <p>★非模态：不 setClickable / 不 focusable —— 触摸分发时子 View 返回 false 会继续往下一个
     * 子 View 找，手势自动穿透到书架，所以忙碌期间用户能照常翻书架、切页签、返回、进设置。</p>
     */
    private void showBusy(CharSequence text) {
        busyShownText = text;
        if (importBusyText != null && text != null) importBusyText.setText(text);
        if (importBusyView != null && importBusyView.getVisibility() != View.VISIBLE) {
            importBusyView.setVisibility(View.VISIBLE);
        }
    }

    private void hideBusy() {
        if (importBusyView != null) importBusyView.setVisibility(View.GONE);
    }

    /** 导入收尾（主线程）：刷新界面 + 结果提示。界面若已不在（用户切走 / 视图已销毁）→ 数据已落库，
     *  只置标记，等 onResume 补刷一次。 */
    private void onImportFinished(ImportResult r) {
        importBusy = false;
        if (!isAdded() || getView() == null) {
            importRefreshPending = true;
            return;
        }
        hideBusy();
        if (r.imported == 0) {
            FileUtils.makeText(requireContext(), "导入失败：无法读取文件");
            return;
        }
        // 有跳过的文件就在提示里说明，避免「选了 50 本只出来 48 本」让人以为丢书
        String tail = r.failed > 0
                ? "\n" + getString(R.string.ebook_import_partial_fail, r.failed) : "";
        // 「将所选文件夹创建为分组」新建的各分组名（可能多个），有则拼进结果提示
        String groupTail = r.newGroupNames.isEmpty() ? ""
                : "\n已创建 " + r.newGroupNames.size() + " 个分组：" + joinNames(r.newGroupNames);
        if (r.newShelfId != null) {
            // 新建书架时按 id 定位到新书架，避免在「最近阅读/数量」等排序下索引漂移跳错页
            rebuildShelves(-1);
            int jumpIdx = -1;
            for (int i = 0; i < pages.size(); i++) {
                if (pages.get(i).id.equals(r.newShelfId)) { jumpIdx = i; break; }
            }
            if (jumpIdx >= 0 && jumpIdx < pages.size()) pager.setCurrentItem(jumpIdx, false);
            if (!r.newGroupNames.isEmpty()) refreshGroups();
            FileUtils.makeText(requireContext(),
                    getString(R.string.ebook_shelf_added, r.newShelfName)
                            + "\n" + getString(R.string.ebook_imported_multi, r.imported)
                            + groupTail + tail);
        } else {
            if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
            refreshTabCounts();
            if (!r.newGroupNames.isEmpty()) {
                refreshGroups();
                FileUtils.makeText(requireContext(),
                        getString(R.string.ebook_imported_multi, r.imported) + groupTail + tail);
            } else if (r.newGroupName != null) {
                refreshGroups();
                FileUtils.makeText(requireContext(),
                        "已创建分组：" + r.newGroupName + "（" + r.imported + " 本）" + tail);
            } else if (r.imported == 1 && r.lastPath != null) {
                openReader(r.lastPath);
            } else {
                FileUtils.makeText(requireContext(),
                        getString(R.string.ebook_imported_multi, r.imported) + tail);
            }
        }
    }

    /** 路径能不能直接当书读：存在 + 是普通文件 + 可读（读不了 ⇒ 这本书判为导入失败，不再复制兜底）。 */
    private boolean isReadableFile(String path) {
        File f = new File(path);
        return f.isFile() && f.canRead();
    }

    private void openReader(String path) {
        Intent i = new Intent(requireContext(), EbookReaderActivity.class);
        i.putExtra(EbookReaderActivity.EXTRA_PATH, path);
        startActivity(i);
    }

    // ==================== 电子书库设置（仅作用于电子书数据） ====================

    /** 应用夜间/日间与主题色到书架列表界面：主题色派生主页/书架/列表的背景与文字色。
     *  昼夜状态与漫画共用应用全局值（isAppDark），确保两侧「一起变化」。 */
    public void applyEbookTheme() {
        if (ebookSettings == null || rootView == null || tabs == null) return;
        int accent = ebookSettings.accent;
        boolean night = isAppDark();
        // ★书架页的昼夜只有「全局 ComicStorage.darkMode」这一个来源（isAppDark）。
        //   而适配器 EbookBookAdapter 内部判昼夜读的是 settings.night（EbookSettings 的字段），
        //   从漫画侧 / 全局设置里切昼夜时那个字段不会跟着变 —— 会出现「页面底色已经翻成白的、
        //   列表卡片却仍按夜里那条分支取深色 cardBackground」的错配（白天模式下列表整片发黑）。
        //   这里每次应用主题都把它拉齐，保证两处口径永远一致。
        ebookSettings.night = night;
        // 背景主色：自定义背景色优先；否则用中性色（不受文字/主题色影响）
        int bg = currentListBg();
        // 列表书名/副文字色：默认传 0 = 由适配器按昼夜取内置主/次文字色（深色=白、浅色=近黑），
        // 与漫画列表、以及宫格视图里压在封面上的白字保持一致。
        // ★绝不能再默认塞 accent —— accent 默认是主题亮红（EBK_ACCENT_RED，滑动条 / 百分比
        //   徽标 / Tab 指示器 / 选中描边用），塞进去会让列表视图的书名与分组名整片变红
        //   （用户明确不要）。只有用户真的在「主题颜色 → 文字」里选过自定义色时才用它；
        //   切日/夜会清空自定义（见 ebookToggleNight），届时回落到昼夜内置文字色。
        int textColor = (ebookSettings.shelfTextColor != -1) ? ebookSettings.shelfTextColor : 0;
        int unsel = isColorDark(bg) ? 0x99FFFFFF : 0x99000000;
        rootView.setBackgroundColor(bg);
        tabs.setBackgroundColor(bg);
        // ★ViewPager2 也铺一层主题色：布局里内容容器写死的深色兜底一旦透出来就是纯黑，
        //   这里让「页面级底色」覆盖到列表区，任何子层透明/新建都有正确底色可透。
        if (pager != null) pager.setBackgroundColor(bg);
        tabs.setTabTextColors(unsel, accent); // 选中标签用主题色强调
        tabs.setSelectedTabIndicatorColor(accent);
        if (actionBar != null) actionBar.setBackgroundColor(bg);
        // 多选底栏：四个按钮改成漫画同款「圆角实底」按钮（底色 = accent，文字色按 accent
        // 深浅自动配白/近黑，见 applyActionBarStyle）—— 原先是「无底色的纯文字按钮 + accent 文字」，
        // 按钮跟页面背景糊在一起、根本不像按钮。
        // ★与列表条目文字色是两回事：条目文字色走 shelfTextColor（见上），不能用 accent 顶替。
        // ★「已选 N 本」已移到屏幕左上角的批量操作标题栏（与漫画一致），本处不再管它。
        applyActionBarStyle(accent);
        // 列表区：每页背景随主题（bg），条目文字色下发自定义文字色（0 = 昼夜内置）
        for (ShelfPageHolder h : holders) {
            if (h != null) {
                if (h.recycler != null) h.recycler.setBackgroundColor(bg);
                if (h.adapter != null) {
                    h.adapter.listTextColor = textColor;
                    h.adapter.notifyDataSetChanged();
                }
            }
        }
        // 分组浮层可能正开着：配色也要跟着一起切（面板底色 / 顶栏 / 搜索行 / 列表文字色）
        applyGroupOverlayTheme();
    }

    /**
     * 书架页当前底色：自定义背景色优先，否则按昼夜取中性色（白天白 / 夜间深灰）。
     * <p>★昼夜这里读 {@code ebookSettings.night} —— 它在 {@link #applyEbookTheme()} 里每次都会被
     * 同步成全局昼夜值；本方法会在「每个条目的每一次绑定」里被调用，所以要避免每次都去读
     * SharedPreferences（isAppDark 最终会落到 preferences.getBoolean）。</p>
     */
    private int currentListBg() {
        if (ebookSettings == null) return 0xFFFFFFFF;
        if (ebookSettings.bgColor != -1) return ebookSettings.bgColor;
        return ebookSettings.night ? 0xFF1E1E1E : 0xFFFFFFFF;
    }

    /** 两色按比例混合，ratio 为 c2 的权重（0..1） */
    private static int mixColor(int c1, int c2, float ratio) {
        int r = Math.round(Color.red(c1) * (1 - ratio) + Color.red(c2) * ratio);
        int g = Math.round(Color.green(c1) * (1 - ratio) + Color.green(c2) * ratio);
        int b = Math.round(Color.blue(c1) * (1 - ratio) + Color.blue(c2) * ratio);
        return Color.rgb(r, g, b);
    }

    /** 估算颜色明暗：亮度低于阈值视为深色 */
    private static boolean isColorDark(int c) {
        return (Color.red(c) * 0.299 + Color.green(c) * 0.587 + Color.blue(c) * 0.114) < 140;
    }

    /** 刷新各页网格列数 / 列表模式（视图大小） */
    private void applyViewSize() {
        if (ebookSettings == null) return;
        boolean listMode = ebookSettings.listMode;
        int span = (ebookSettings.viewSize >= 2) ? ebookSettings.viewSize : 3;
        for (ShelfPageHolder h : holders) {
            if (h == null || h.adapter == null) continue;
            if (listMode) {
                if (!(h.recycler.getLayoutManager() instanceof LinearLayoutManager)
                        || h.recycler.getLayoutManager() instanceof GridLayoutManager) {
                    h.recycler.setLayoutManager(new LinearLayoutManager(requireContext()));
                }
                h.adapter.setListMode(true);
                // ★切到列表必须把固定列宽清 0：否则适配器还留着上一档宫格的固定宽高，
                //   行式条目会被钉成方块（而且 setListMode 会让 applyFixedGridSize 直接跳过，
                //   再切回宫格时也会复用到这组陈旧值）。
                h.adapter.setFixedItemWidth(0);
                h.adapter.notifyDataSetChanged();
                h.recycler.getLayoutManager().requestLayout();
            } else {
                if (!(h.recycler.getLayoutManager() instanceof GridLayoutManager)) {
                    h.recycler.setLayoutManager(new GridLayoutManager(requireContext(), span));
                } else {
                    ((GridLayoutManager) h.recycler.getLayoutManager()).setSpanCount(span);
                }
                h.adapter.setListMode(false);
                // ★★关键：必须在这里就把<b>新列宽</b>推给适配器，再去重绑。
                //   条目宽高与封面色块高度、以及文字字号都是由这个列宽推导的，而
                //   setFixedItemWidth 会顺带作废「条目高度」缓存、换掉文字缩放档位。
                //   只依赖后面 pagerAdapter.notifyDataSetChanged() 那次重绑是不够的 ——
                //   本方法先用 setListMode/notify 以<b>旧列宽</b>重绑过一遍，旧高度就被写进了
                //   条目的 LayoutParams；表现为「换了视图大小只有宽度跟着变了（宽度是
                //   GridLayoutManager 按跨度给的），高度/封面/字号还停在上一档」。
                h.adapter.setFixedItemWidth(h.gridColumnWidthPx());
                h.adapter.notifyDataSetChanged();
                h.recycler.getLayoutManager().requestLayout();
            }
        }
        // 分组浮层的列数 / 列表模式 / 固定尺寸与面板高度同样要跟着「视图大小」重算
        setupGroupRecyclerView();
        applyGroupPanelHeight();
    }

    // ==================== 供 MainActivity 右上角「设置」直接调用（样式统一用漫画设置弹窗） ====================

    /** 当前是否处于电子书夜间模式（与漫画共用应用全局昼夜值） */
    public boolean ebookIsNight() {
        return isAppDark();
    }

    /** 切换电子书夜间/日间：与漫画设置共用同一全局昼夜值，点击即生效、一起变化 */
    public void ebookToggleNight() {
        if (ebookSettings == null) return;
        boolean newNight = !(host != null ? host.isAppDarkMode() : ebookSettings.night);
        // 切换日/夜时清空书架列表的自定义背景色与文字色，还原为对应日/夜内置配色
        // （与漫画切昼夜 resetAllThemeColors 行为一致：放弃自定义主题色）
        ebookSettings.bgColor = -1;
        ebookSettings.accent = EbookSettings.EBK_ACCENT_RED;
        ebookSettings.shelfTextColor = -1;
        ebookSettings.night = newNight;
        ebookSettings.saveGlobal(requireContext());
        // 同步应用全局昼夜（漫画与电子书共享同一值，一起变化）
        if (host != null) host.setAppDarkMode(newNight);
        applyEbookTheme();
        if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
    }

    public void ebookShowSort() { pickEbookSort(null); }

    public void ebookShowShelfSort() { pickShelfSort(null); }

    public void ebookShowViewSize() { pickViewSize(null); }

    public void ebookShowColor() { pickAccent(null); }

    public void ebookShowAbout() { showAbout(); }

    public void ebookConfirmClear() { confirmClearData(); }

    /** 导入数据后由 MainActivity 调用：重建书架页签与列表（含按排序重算顺序）。 */
    public void ebookReload() {
        if (pagerAdapter != null || lib != null) {
            rebuildShelves(-1);
        }
    }

    // 排序菜单「展示顺序 → 排序编码」映射。编码即持久化值（0 名称正序 / 1 名称倒序 /
    // 2 最近阅读在前 / 3 最近阅读在后 / 4 小→大 / 5 大→小），**务必与展示顺序解耦**：
    // 拖动/比较器都按编码走，这里只调整菜单里看到的先后。
    // 2026-10-08 用户要求：电子书排序、电子书书架排序都按「最近阅读在前/在后」排在第 1、2 项。
    private static final int[] SORT_DISPLAY_ORDER = { 2, 3, 0, 1, 4, 5 };

    /** 把持久化的排序编码换算成菜单下标（编码异常时回退到第 1 项「最近阅读在前」）。 */
    private static int sortDisplayIndex(int code) {
        for (int i = 0; i < SORT_DISPLAY_ORDER.length; i++) {
            if (SORT_DISPLAY_ORDER[i] == code) return i;
        }
        return 0;
    }

    private void pickEbookSort(final TextView val) {
        String[] items = {
                "最近阅读在前", "最近阅读在后", "按文件名称正序", "按文件名称倒序",
                "按文件从小到大", "按文件从大到小"
        };
        GlassDialogs.singleChoice(requireContext(), isAppDark(), "电子书排序方式", items,
                sortDisplayIndex(ebookSettings.ebookSort), (which) -> {
                    if (which < 0 || which >= SORT_DISPLAY_ORDER.length) return;
                    ebookSettings.ebookSort = SORT_DISPLAY_ORDER[which];
                    ebookSettings.saveGlobal(requireContext());
                    if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
                }, "取消", null);
    }

    private void pickShelfSort(final TextView val) {
        String[] items = {
                "最近阅读在前", "最近阅读在后", "按书架名称正序", "按书架名称倒序",
                "按数量从小到大", "按数量从大到小"
        };
        GlassDialogs.singleChoice(requireContext(), isAppDark(), "书架排序方式", items,
                sortDisplayIndex(ebookSettings.shelfSort), (which) -> {
                    if (which < 0 || which >= SORT_DISPLAY_ORDER.length) return;
                    ebookSettings.shelfSort = SORT_DISPLAY_ORDER[which];
                    ebookSettings.saveGlobal(requireContext());
                    buildPages();
                    if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
                    refreshTabCounts();
                }, "取消", null);
    }

    private void pickViewSize(final TextView val) {
        // 选项文字与漫画设置完全一致：小（每行 4 个）/ 中（每行 3 个）/ 大（每行 2 个）/ 列表
        final int[] cols = {4, 3, 2};
        String[] items = {
                "小（每行 4 个）",
                "中（每行 3 个）",
                "大（每行 2 个）",
                "列表"
        };
        // ★列表模式必须直接选中「列表」：不能先写 cur=3 再让下面的 for 无条件跑一遍 ——
        //   那个循环会把 cur 覆盖成 viewSize（2/3/4）对应的宫格档位，于是「切到列表后再打开
        //   视图大小，选中的却是宫格」，用户只能再点一次「列表」才发现。
        int cur;
        if (ebookSettings.listMode) {
            cur = 3;
        } else {
            cur = 1;
            for (int i = 0; i < cols.length; i++) if (cols[i] == ebookSettings.viewSize) cur = i;
        }
        GlassDialogs.singleChoice(requireContext(), isAppDark(), "视图大小", items, cur,
                (which) -> {
                    if (which == 3) {
                        ebookSettings.listMode = true;
                    } else {
                        ebookSettings.listMode = false;
                        ebookSettings.viewSize = cols[which];
                    }
                    ebookSettings.saveGlobal(requireContext());
                    applyViewSize();
                    // 重新绑定各页，使列表/宫格即时生效
                    if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
                }, "取消", null);
    }

    private void pickAccent(final View preview) {
        // 直接打开调色盘：背景 = 书架列表背景色(bgColor)；文字 = 主题色 accent
        // （控制滑动条 / 百分比 / Tab 标签高亮）+ 书架列表自定义文字色 shelfTextColor
        int curBg = ebookSettings.bgColor;   // -1 表示未自定义（跟随主题派生）
        // 文字色回显：优先自定义文字色；未设置时回显主题色（两者默认一起变）
        int curText = (ebookSettings.shelfTextColor != -1) ? ebookSettings.shelfTextColor
                : ebookSettings.accent;
        ColorPickerDialog dialog = new ColorPickerDialog(
                requireContext(),
                curBg, curText,   // 书架区：背景 / 文字
                0, 0,             // 漫画区（电子书不用）
                0, 0,             // 阅读区（电子书不用）
                (target, mode, color) -> {
                    if (mode == ColorPickerDialog.MODE_BG) {
                        // 背景 → 电子书主页（书架列表）背景色
                        ebookSettings.bgColor = color;
                    } else {
                        // 文字 → 主题色（滑动条、右下角百分比、Tab 选中指示器等）
                        ebookSettings.accent = color;
                        // ★同时记下「书架列表自定义文字色」：列表视图的书名 / 分组名用它着色
                        //   （见 applyEbookTheme）。-1（恢复默认）表示回归昼夜主/次文字色 ——
                        //   不要拿 accent 当列表文字色，它的默认值是主题亮红，会让列表整片变红。
                        ebookSettings.shelfTextColor = color;
                    }
                    ebookSettings.saveGlobal(requireContext());
                    applyEbookTheme();
                    if (pagerAdapter != null) pagerAdapter.notifyDataSetChanged();
                });
        dialog.setInitialSelection(ColorPickerDialog.TARGET_BOOKSHELF, ColorPickerDialog.MODE_BG);
        dialog.show();
        // 隐藏「书架区/漫画区/阅读区」目标切换行，只保留「背景/文字」两个选项
        dialog.hideTargetTabs();
    }

    private void showAbout() {
        String ver = "";
        try {
            ver = requireContext().getPackageManager()
                    .getPackageInfo(requireContext().getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            ver = "1.0.0";
        }
        GlassDialogs.message(requireContext(), isAppDark(),
                getString(R.string.ebook_set_about_label),
                loadEbookAboutText(ver),
                "确定", null, null, null);
    }

    /** 从 res/raw/ebook_about.txt 读取「关于」正文（%VERSION% 占位符替换为当前版本号） */
    private String loadEbookAboutText(String ver) {
        try {
            InputStream is = getResources().openRawResource(R.raw.ebook_about);
            BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
            reader.close();
            is.close();
            String text = sb.toString().replace("%VERSION%", ver == null ? "" : ver);
            return text.trim().isEmpty() ? "暂无关于信息" : text.trim();
        } catch (Exception e) {
            return "暂无关于信息";
        }
    }

    private void confirmClearData() {
        GlassDialogs.message(requireContext(), isAppDark(),
                getString(R.string.ebook_clear_title),
                getString(R.string.ebook_clear_confirm),
                "清除", () -> clearEbookData(),
                "取消", null);
    }

    /** 清除数据：仅删除电子书与电子书书架（含私有副本、书签、统计），不影响漫画 */
    private void clearEbookData() {
        lib.clearAll();
        if (sel.active) exitSelectionMode();
        buildPages();
        holders.clear();
        pagerAdapter = new ShelfPagerAdapter();
        pager.setAdapter(pagerAdapter);
        if (mediator != null) mediator.detach();
        mediator = new TabLayoutMediator(tabs, pager,
                (tab, position) -> configureTab(tab, position));
        mediator.attach();
        refreshTabCounts();
        FileUtils.makeText(requireContext(), getString(R.string.ebook_cleared));
    }
}
