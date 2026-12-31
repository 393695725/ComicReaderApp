package com.comicreader.activities;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.SparseArray;
import android.view.*;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.*;
import android.text.Editable;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.graphics.Paint;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import androidx.annotation.NonNull;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import com.comicreader.utils.*;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.viewpager2.widget.ViewPager2;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.view.ContextThemeWrapper;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.InputMethodManager;
import com.comicreader.R;
import com.comicreader.adapters.BookShelfAdapter;
import com.comicreader.adapters.BookShelfPagerAdapter;
import com.comicreader.adapters.BrowseAdapter;
import com.comicreader.adapters.ComicAdapter;
import com.comicreader.models.BookShelf;
import com.comicreader.models.BrowseEntry;
import com.comicreader.models.Comic;
import com.comicreader.models.ComicGroup;
import com.comicreader.models.PageFavorite;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.graphics.Color;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.shape.MaterialShapeDrawable;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.comicreader.activities.ebook.EbookLibraryFragment;
import com.comicreader.utils.ebook.TxtLibraryManager;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import java.io.File;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements BookShelfAdapter.OnBookShelfClickListener, BookShelfPagerAdapter.PageCallback, EbookLibraryFragment.Host {

    private static final String TAG = "MainActivity";
    private static final int REQUEST_STORAGE_PERMISSION = 1;
    private static final int REQUEST_ADD_COMIC = 2;
    private static final int REQUEST_IMPORT_BOOKSHELF = 3;
    private static final int REQUEST_IMPORT_DATA = 4;
    private static final int REQUEST_IMPORT_EBOOK_DATA = 5;
    /** 浏览模式：选择 / 重新选择浏览根目录 */
    private static final int REQUEST_BROWSE_ROOT = 6;

    // 新增：排序类型枚举
    private enum SortType {
        NAME_ASC,    // 名称正序
        NAME_DESC,   // 名称倒序
        TIME_ASC,    // 时间正序（最早阅读在前）
        TIME_DESC,   // 时间倒序（最近阅读在前）
        COUNT_ASC,   // 数量正序（漫画=页数；书架=漫画数）
        COUNT_DESC   // 数量倒序（漫画=页数；书架=漫画数）
    }

    // 自然排序比较器：统一走 FileUtils.compareNameNatural——
    // 数字段按数值比较（1<2<10，而非字典序 1<10<2），且同前缀系列聚在一起
    private static final Comparator<String> NATURAL_NAME_COMPARATOR = FileUtils::compareNameNatural;
    // 排序键相同时的确定性次键（说明见 sortComics）：先比名称自然序，名称也一样就按 id 定序。
    // ★同一秒导入、又都没读过的一批漫画 lastReadTime 完全相同，只比时间的话它们彼此是相等元素，
    //   先后由装载顺序决定 —— 重启 / 刷新 / 批量拖动之后就会换位。
    private static final Comparator<Comic> COMIC_NAME_TIE_BREAK =
            (c1, c2) -> NATURAL_NAME_COMPARATOR.compare(c1.getTitle(), c2.getTitle());
    private static final Comparator<Comic> COMIC_ID_TIE_BREAK =
            (c1, c2) -> {
                String id1 = (c1.getId() == null) ? "" : c1.getId();
                String id2 = (c2.getId() == null) ? "" : c2.getId();
                return id1.compareTo(id2);
            };

    private RecyclerView bookShelfRecyclerView;
    private BookShelfAdapter bookShelfAdapter;
    private LinearLayoutManager bookShelfLayoutManager; // 书架水平布局管理器
    private List<BookShelf> bookShelfList;

    private RecyclerView comicRecyclerView;       // 动态指向 ViewPager2 当前页的 RecyclerView
    private ComicAdapter comicAdapter;            // 动态指向 ViewPager2 当前页的 ComicAdapter
    private List<Comic> comicList;                // 动态指向 ViewPager2 当前页的漫画列表
    private SwipeRefreshLayout swipeRefreshLayout; // 动态指向 ViewPager2 当前页的下拉刷新布局

    private ViewPager2 comicViewPager;            // 漫画区域 ViewPager2
    private View bookshelfDivider;                // 书架区/漫画区分隔线（仅卡片墙、胶囊样式显示）
    private BookShelfPagerAdapter comicPagerAdapter; // ViewPager2 适配器
    private boolean isViewPagerInitialized = false; // 标记 ViewPager2 是否已初始化完成

    // ===== 目录浏览状态保存/恢复（修复华为后台回收/返回目录跳首页） =====
    private int savedPagerPosition = 0;                         // 进入阅读器/被系统回收前的 ViewPager 页（仅作兜底）
    private String savedSelectedShelfId = null;                 // 当前选中书架 ID（优先于索引恢复，书架重排后仍可定位同一书架）
    private final SparseArray<int[]> savedPageScroll = new SparseArray<>(); // 每页滚动：position -> {firstVisible, offset}
    private boolean browseStateRestored = false;                // 当前生命周期内是否已恢复过一次
    private boolean suppressAutoLoad = false;                   // 初始化期抑制自动 loadComics，待恢复完成后统一加载
    private boolean restoringBrowseState = false;              // 恢复/初始化期间为 true：禁止 savePageScroll 用"顶部"覆盖已保存的浏览进度
    private int lastSelectedPagerPosition = 0;                  // 上一选中的 pager 页，用于切页前保存其滚动
    // 上次停留的模式（0=漫画页, 1=电子书页）。本 Activity 被系统回收后，会由系统按任务记录重建
    // （典型：在电子书阅读器里点返回，此时进程/Activity 已被回收 → 触发重建），不记住它就会一律落回漫画页。
    private int savedTab = 0;
    // 每页 RecyclerView.LayoutManager 的完整滚动状态（Parcelable），比手动 firstVisible+offset 更可靠
    private final SparseArray<Parcelable> savedLayoutStates = new SparseArray<>();
    // 是否正在阅读器内（用于 onResume 区分“从阅读器返回”与“从后台/其它界面返回”）
    private boolean isInReader = false;
    // 从阅读器返回后，待滚动定位到的漫画路径（由 handlePageSelected 在切到目标页后消费）
    private String pendingReturnScrollPath = null;
    private static final String KEY_PAGER_POSITION = "browse_pager_position";
    private static final String KEY_SHELF_ID = "browse_shelf_id";
    private static final String KEY_SCROLL_COUNT = "browse_scroll_count";
    private static final String KEY_SCROLL_IDX_PREFIX = "browse_scroll_idx_";   // 索引 -> 页 position
    private static final String KEY_SCROLL_DATA_PREFIX = "browse_scroll_data_"; // 页 position -> {first, offset}
    private static final String KEY_TAB = "browse_tab";                          // 上次停留的模式（0=漫画, 1=电子书）
    private Handler scrollbarHideHandler;
    private Runnable scrollbarHideRunnable;
    private ComicStorage comicStorage;
    private TextView emptyStateText;
    private ImageButton settingsButton; // 设置按钮
    private ImageButton allBookshelvesButton; // 所有书架按钮（顶部工具栏，位于设置左侧）
    private ImageButton bookshelfActionButton; // 书架操作按钮（顶部工具栏，搜索左侧）
    private ImageButton favoritesButton; // 我的收藏按钮（顶部工具栏）；★只属于漫画模式，电子书模式隐藏
    private ImageButton browseModeButton; // 顶部最左侧：浏览模式切换（常驻；漫画/电子书两侧共用）
    // 排序默认值（2026-10-08 用户要求）：默认「最近阅读在前」，且它是排序菜单的第 1 项
    private SortType currentSortType = SortType.TIME_DESC; // 默认最近阅读在前（漫画）
    private SortType currentBookShelfSortType = SortType.TIME_DESC; // 默认最近阅读在前（书架）
    private boolean isLoading = false; // 加载状态标志，防止重复加载
    // ===== 漫画列表加载的「代次」机制（2026-10-09） =====
    // 背景：原先只用一个 isLoading 布尔去重，加载中再来的请求被直接丢弃；而「进文件浏览器前
    // onStart 那次加载」读的是添加之前的数据、却可能后写回 UI。两者叠加 → 添加完漫画后书架上
    // 的数量已经变了、列表却还是「没添加」的样子，必须手动下拉刷新。
    // loadSeq：每次真正开始加载自增，只有「最新一次」的结果允许写回 UI（过期结果丢弃）。
    // loadPending：加载被占用时记下的补跑请求，当前这次结束后立刻重跑（请求永不静默丢失）。
    private int loadSeq = 0;
    private boolean loadPending = false;

    private BookShelf selectedBookShelf = null; // 当前选中的书架，null表示显示所有漫画
    // 全部漫画分组（书架 -> 分组 -> 单本漫画）：由 loadBookShelves 统一加载，
    // 各页通过 getGroupsForPage(position) 按归属筛选，保证相邻页绑定分组时都有数据
    private final List<ComicGroup> allGroupList = new ArrayList<>();

    // ===== 书架页内容缓存 + 相邻页预取（2026-10-27「先显示分组、再显示全」+ 切页卡顿）=====
    // 症状：切书架 / 冷启动时，页面先只画出「分组卡」，随后几百本漫画才一次性补上来（两段式渲染），
    //       中间还夹一次全量重新解析（库里 2000+ 本 → 每次切页都把整库读一遍），既闪又卡。
    // 做法：
    //   ① 每个书架页的显示内容（漫画 + 分组卡片数据）构建一次就缓存，切回来直接用；
    //   ② 当前页稳定后，在后台把相邻页（±1）提前构建好，切过去时内容已经在内存里；
    //   ③ 页面内容带「数据版本」（comicDataRev），版本没变就不重建 —— 纯切页不再触发任何读盘；
    //   ④ 内容还没到位的页显示「正在加载…」，绝不先把分组卡画出来再补漫画。
    /** 数据版本：任何可能改变漫画内容 / 阅读进度的操作都会 +1（见 markComicDataChanged） */
    private int comicDataRev = 0;
    /** 书架页内容缓存：key = shelfId（首页用 ""）。数据版本变化时整表作废 */
    private final Map<String, PageContent> pageContentCache = new ConcurrentHashMap<>();
    /** 预取串行池：一次只构建一页，避免与当前页抢 I/O */
    private ExecutorService prefetchExecutor;
    private final Handler prefetchHandler = new Handler(Looper.getMainLooper());
    /** 正在构建中的 key，防止同一页被重复预取 */
    private final Set<String> prefetchingKeys = new HashSet<>();
    /** 页面稳定后再预取，别和首帧抢（ms） */
    private static final long PREFETCH_DELAY_MS = 320L;
    /** 上一次的书架顺序：书架一重排，「索引 -> 书架」的映射就变了，各页内容必须作废 */
    private List<String> lastShelfOrder = new ArrayList<>();
    /**
     * 分组卡片数据（封面拼贴 + 排序派生键）的<b>全库快照</b>，与数据版本绑定。
     * <p>原先每构建一页都要把全部 60+ 个分组重算一遍（每组都要读成员排序键 + stat 封面文件）。
     * 现在一页一页预取时如果还这么干，同一批分组会被算上好几遍 —— 按数据版本缓存一份共用。</p>
     */
    private volatile Map<String, GroupCardData> groupCardDataSnapshot;
    private volatile int groupCardDataSnapshotRev = -1;

    // ===== 分组弹窗页（书架 -> 分组 -> 单本漫画）=====
    // 点击书架上的分组后，在书架上打开的浮层页面（不是独立 Activity，故不涉及页面跳转）。
    // 内部只有纵向 RecyclerView、没有 ViewPager2，因此不会左右滑动切换，只上下滚动。
    private View groupOverlay;                 // 浮层根视图（遮罩 + 底部面板 + 列表）
    private View groupOverlayScrim;            // 面板之外的遮罩：压暗书架（点击退回书架）
    private View groupToolbarGuard;            // 分组弹出时压在工具栏之上的透明护栏：拦截工具栏触摸，改为缩回分组
    private boolean fabVisibleBeforeGroupOverlay; // 分组弹出前悬浮球是否可见（收起时据此原样还原）
    private LinearLayout groupPanel;           // 底部面板：撑满浮层（顶边 = 工具栏下沿），顶部圆角
    private LinearLayout groupTopBar;          // 面板顶栏（主题色 + 白字，随面板上圆角）
    private LinearLayout groupSearchRow;       // 搜索行容器（底色随昼夜/自定义配色）
    private EditText groupSearchEdit;          // 搜索分组内漫画
    private ImageButton groupSearchClear;      // 清空搜索关键字
    private ImageButton groupFavoriteButton;   // 顶栏收藏星标（分组与漫画一样可收藏）
    private ImageButton groupCloseButton;      // 顶栏关闭按钮
    private RecyclerView groupRecyclerView;
    private OverlayScrollbar groupScrollbar;  // 分组浮层里的垂直滚动条（与书架那条同一套，见 utils/OverlayScrollbar）
    private ComicAdapter groupAdapter;         // 独立适配器，与书架页的 comicAdapter 互不影响
    private TextView groupNameText;
    private TextView groupCountText;
    private TextView groupEmptyText;
    private RecyclerView.ItemDecoration groupItemDecoration; // 记录已加的间距装饰，重建布局时先移除避免叠加
    private int groupColumnCount = -1;         // 当前浮层列表的列数（-1=尚未建立布局）
    private boolean groupListMode = false;
    private ComicGroup currentGroup;           // 当前打开的分组，null 表示浮层未打开
    private final List<Comic> groupComicList = new ArrayList<>(); // 浮层内展示的漫画（按名称正序）

    // ===== 分组内多选（长按组内漫画 -> 面板底栏：全选 / 移出分组 / 删除 / 取消）=====
    // ★刻意**不复用**书架的 batch_toolbar / batch_buttons_layout：它们是 Activity 级视图，
    //   进入多选时会隐藏主工具栏并重排书架 / 漫画区的约束 —— 分组浮层正压在这一整块之上，
    //   两者会打架（标题栏被浮层盖住看不见、底部按钮栏与浮层抢 z 序）。
    //   组内改成用面板自带的 @id/group_batch_bar，计数显示在面板顶栏的数量行上。
    private View groupBatchBar;                  // 组内多选底栏（@id/group_batch_bar）
    private Button groupSelAllButton;
    private Button groupSelMoveButton;
    private Button groupSelDeleteButton;
    private Button groupSelCancelButton;
    private boolean groupSelectionActive = false; // 组内多选是否激活（与书架多选互不影响）

    // 顶栏操作按钮：收藏 / 重命名（标题本身也可点改名）
    private ImageButton groupRenameButton;    // 顶栏改名入口（图标按钮，标题本身也可点）
    // 收起动画进行中（true 时忽略重复的关闭请求；动画结束后由收尾方法复位）
    private boolean groupOverlayClosing = false;
    // 浮层出入场令牌：每次「打开 / 关闭」自增，挂起的收尾动作只认自己那一枚令牌，
    // 被新的打开或关闭覆盖后就直接放弃（避免「关→立刻重开→再关」时旧收尾把新浮层设成隐藏）
    private int groupOverlayExitToken = 0;

    // 浮层列表的监听：MainActivity 实现的是 BookShelfPagerAdapter.PageCallback（不含 ComicAdapter 的
    // OnComicClickListener），所以这里单独接一个，把事件转给 MainActivity 内已按 currentGroup 分流的方法。
    private final ComicAdapter.OnComicClickListener groupOverlayListener =
            new ComicAdapter.OnComicClickListener() {
                @Override
                public void onComicClick(Comic comic) {
                    MainActivity.this.onComicClick(comic);
                }

                @Override
                public void onComicLongClick(Comic comic) {
                    MainActivity.this.onComicLongClick(comic);
                }

                @Override
                public void onFavoriteClick(Comic comic) {
                    MainActivity.this.onFavoriteClick(comic);
                }

                @Override
                public void onSelectionChanged(int selectedCount) {
                    // 组内多选：刷新面板顶栏的「已选择 N 项」，并联动手「移出分组 / 删除」的可用性
                    if (groupSelectionActive) updateGroupSelectionTitle(selectedCount);
                }

                @Override
                public void onGroupClick(ComicGroup group) {
                    // 弹窗页内不再嵌套分组（分组只有一层，不能二次创建分组）
                }

                @Override
                public void onGroupLongClickEnterSelection(ComicGroup group) {
                    // 同上
                }

                @Override
                public void onGroupFavoriteClick(ComicGroup group) {
                    // 弹窗页内不展示分组卡片，这里不会被触发
                }
            };

    private boolean keepShelfListScroll = false; // 点击当前书架返回首页时，保持书架列表滚动位置不回弹
    private Handler refreshHandler; // 用于管理刷新任务的Handler

    // 批量操作相关
    private androidx.appcompat.widget.Toolbar batchToolbar;
    private LinearLayout batchButtonsLayout;
    private Button moveButton;
    private Button deleteButton;
    private Button cancelButton;
    private Button selectAllButton;

    // 新增：弹出菜单相关视图
    private View addComicOption;
    private View addBookshelfOption;
    private View searchComicOption;
    private View allBookshelvesOption;
    private View favoritesOption;
    private View menuOverlay;

    // 悬浮球（添加漫画按钮）拖拽与位置记忆相关
    private float fabDragStartX = 0f;   // 拖拽起始 translationX
    private float fabDragStartY = 0f;   // 拖拽起始 translationY
    private float fabDragTouchX = 0f;   // 拖拽起始触摸点 X（raw）
    private float fabDragTouchY = 0f;   // 拖拽起始触摸点 Y（raw）
    private boolean fabDragMoved = false; // 本次触摸是否发生了移动（用于区分点击）
    private Rect fabDragRect = new Rect(); // 当前可视区域（用于边缘夹紧）
    private float lastMenuPivotX = 0f;  // 菜单入场动画 pivot（根据悬浮球方位计算）
    private float lastMenuPivotY = 0f;
    private boolean fabPositionApplied = false; // 悬浮球初始位置是否已应用（仅首次）
    private int lastFabAreaWidth = -1;   // 上一次漫画区尺寸（变了就按记忆位置重算一次）
    private int lastFabAreaHeight = -1;
    private boolean fabAreaWatchInstalled = false; // 漫画区尺寸监听是否已装（幂等）
    private boolean fabTouchActive = false;        // 手指正按在悬浮球上（拖拽中不要重算，会打断）
    private boolean fabWaitingForLayout = false;   // 已挂一次性布局监听：等悬浮球可见且量出尺寸后再按记忆位置落位

    // 工具栏与漫画搜索相关视图
    private Toolbar toolbar;

    // 电子书入口（左上角标题下拉切换，独立于漫画，承载 EbookLibraryFragment）
    private View titleDropdown;
    private TextView titleText;
    private View ebookContainer;
    private int currentTab = 0;
    private EbookLibraryFragment ebookFragment;
    private View toolbarActions;
    private View toolbarContent;   // 工具栏「标题 + 按钮组」整块（@id/toolbar_content）：展开内联搜索时必须整块隐藏
    private ImageView toolbarScrollHint;
    private ImageView toolbarScrollHintLeft;   // 左端「可向左滑」提示，与右端同为浮层
    private ImageButton searchButton;
    private LinearLayout searchContainer;
    private EditText searchEditText;
    private ImageButton searchCloseButton;
    private TextView searchScopeButton;       // 搜索范围按钮：点击弹出 PopupMenu 选择 当前书架 / 所有书架
    private boolean searchAllShelves = false;  // true=搜索所有书架内的漫画；false=仅当前书架
    private boolean isSearchActive = false;
    private boolean ebookSelectionActive = false;  // 电子书多选模式激活时记一笔，返回键先退出多选

    // 跳转后高亮反馈
    private String pendingHighlightShelfId = null;

    // 滚动条相关
    private LinearLayout scrollbarContainer;
    private Button firstPageButton;
    private Button lastPageButton;
    private ImageButton scrollbarSwapButton; // 切换滚动条左右位置（圆形按钮）
    private View verticalScrollbar;
    private View scrollbarThumb; // 滚动位置标记
    private boolean scrollbarOnRight = true; // 滚动条在屏幕右侧（默认）

    // 书架水平滚动条相关
    private LinearLayout bookShelfScrollbarContainer;
    private FrameLayout bookShelfScrollbarTrack;
    private View bookShelfScrollbarThumb;
    private View bookShelfScrollbarTouch;
    private Button bookShelfScrollbarLeft;
    private Button bookShelfScrollbarRight;
    private ImageButton bookShelfArrowLeft;   // 书架条「可左右滑」提示箭头（仅书架溢出时显示）
    private ImageButton bookShelfArrowRight;

    // ===== 批量添加 / 删除漫画：后台执行 + 底部非模态进度胶囊 =====
    /** 后台单线程池：复制文件 / 落库 / 删文件都是重 I/O 与整表 JSON 读写，绝不能占主线程。
     *  单线程也天然把「添加」与「删除」串行化，避免两者并发写坏同一份数据。 */
    private final ExecutorService comicIoExecutor = Executors.newSingleThreadExecutor();
    /** 主线程 Handler：后台线程只通过它回调、刷新底部胶囊与界面 */
    private final Handler comicBusyHandler = new Handler(Looper.getMainLooper());
    /** 正在批量添加（防重入：忙碌期间再点添加只提示一句，不并发跑第二份） */
    private volatile boolean comicAddBusy;
    /** 正在批量删除（与添加共用同一条底部胶囊，两者靠 isComicBusy() 互斥） */
    private volatile boolean comicDeleteBusy;
    /** 正在导入 / 导出数据（设置里的数据备份）。与添加 / 删除共用同一条底部胶囊，三者靠 isComicBusy() 互斥 */
    private volatile boolean comicBackupBusy;
    /** 底部「正在添加中… N/M / 正在删除中…」胶囊与它的文字（非模态，不拦截触摸） */
    private View comicBusyView;
    private TextView comicBusyText;
    /** 胶囊最近一次显示的文字（界面重建后按它恢复显示） */
    private CharSequence comicBusyShownText;

    // ===== 浏览模式 v1（顶部最左侧图标按钮切换）：不导入书库，直接读磁盘目录 =====
    // ★书库数据（comic_paths / book_shelves / comic_groups）在浏览态下**零写入**；
    //   所有新增分支都以 browseMode 为前提，浏览关闭时原有书架 / 分组 / 拖动 / 多选 / 搜索行为不变。
    private boolean browseMode = false;                    // 漫画侧是否处于浏览模式
    // 电子书侧浏览模式：与漫画侧同一套 UI / 扫描器 / 适配器，但根目录 / 路径 / 排序 / 滚动位置独立
    private boolean ebookBrowseMode = false;
    private String ebookBrowseRoot = null;
    private String ebookBrowsePath = null;
    private int ebookBrowseSortMode = BrowseScanner.SORT_NAME;
    private boolean ebookBrowseSortAsc = true;
    private String ebookBrowseShownPath = null;
    private final Map<String, Parcelable> ebookBrowseScrollPositions = new HashMap<>();
    private BrowseScanner.BrowseResult lastEbookBrowseResult;
    private boolean ebookBrowseReturnPending = false;
    // 漫画侧备份：切到电子书 tab 时把「视图状态」存这里，切回来时还原
    private boolean comicBrowseSavedMode = false;
    private String comicBrowseSavedRoot = null;
    private String comicBrowseSavedPath = null;
    private int comicBrowseSavedSortMode = BrowseScanner.SORT_NAME;
    private boolean comicBrowseSavedSortAsc = true;
    private String comicBrowseSavedShownPath = null;
    private final Map<String, Parcelable> comicBrowseSavedScroll = new HashMap<>();
    private boolean comicBrowseSavedReturnPending = false;
    private BrowseScanner.BrowseResult comicBrowseSavedResult;
    private String browseRoot = null;                      // 浏览根目录（绝对路径，统一正斜杠）
    private String browsePath = null;                      // 当前所在目录（绝对路径，统一正斜杠）
    private int browseSortMode = BrowseScanner.SORT_NAME;   // 0=时间 1=名称（默认） 2=大小
    private boolean browseSortAsc = true;                   // 正序＝各排序方式的默认方向
    private View browseContainer;                           // 浏览模式容器（盖住书架条 / 滚动条 / ViewPager）
    private RecyclerView browseRecycler;
    private View browseUp;                                  // 「↑」按钮（回上一级）
    private View browseSort;                                // 排序按钮
    private TextView browseDirName;                         // 目录名（主标题）
    private TextView browsePathView;                        // 路径副行
    private TextView browseStats;                           // 「N 个文件夹 · M 本漫画」
    private TextView browseEmpty;                           // 空态 / 读取失败提示
    private ProgressBar browseLoading;                      // 加载中
    private BrowseAdapter browseAdapter;
    private BrowseScanner browseScanner;
    /** 最近一次扫描结果：供「相邻漫画（边界翻章）」与排序复用 */
    private BrowseScanner.BrowseResult lastBrowseResult;
    /** 已挂的间距装饰：重建布局时按<b>实例</b>精确移除（绝不用 removeItemDecorationAt(0)） */
    private RecyclerView.ItemDecoration browseItemDecoration;
    private boolean browseAtRoot = true;                    // 当前是否已在根目录
    private long lastBackTime = 0L;                         // 返回键「再按一次退出」的时间戳
    private boolean browseReturnPending = false;            // 刚从阅读器返回：待静默重扫当前目录
    /** 当前列表正在显示哪个目录 —— 只有「真的换了目录」才决定回滚到哪里 */
    private String browseShownPath = null;
    /**
     * 每个目录各自的滚动位置（key = 目录 pathKey，value = LayoutManager 的滚动状态）。
     * 从子文件夹退回上级时，恢复到「当初从这个位置点进去」的那一条；
     * 首次进入某目录则滚到顶部。只记浏览态的滚动，不碰书库。
     * 用 LayoutManager 自带的状态而不是「首个可见项 + 偏移」：切宫格/列表后列数会变，
     * 状态里的锚点会按新布局重算，不会把用户丢到完全不相干的一屏。
     */
    private final Map<String, Parcelable> browseScrollPositions = new HashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Log.v("onCreate", "========= 异世界 启动! =========" );
        Log.d("onCreate", "========= 异世界 启动! =========" );
        Log.i("onCreate", "========= 异世界 启动! =========" );
        Log.w("onCreate", "========= 异世界 启动! =========" );
        Log.e("onCreate", "========= 异世界 启动! =========" );

        // 提前解析已保存的浏览状态（Bundle 优先）；磁盘恢复待 comicStorage 初始化后补充
        if (savedInstanceState != null) {
            restoreBrowseStateFromBundle(savedInstanceState);
        }

        // 注册返回键回调，替代已废弃的 onBackPressed()
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                // ★浏览模式最优先：非根目录回上一级，根目录「再按一次退出浏览模式」。
                //   放在最前面是因为浏览态下分组浮层 / FAB 菜单 / 多选 / 搜索都打不开
                //   （对应按钮已隐藏），不可能有比它更该先响应的状态。
                if (isBrowseActive() && browseContainer != null
                        && browseContainer.getVisibility() == View.VISIBLE) {
                    handleBrowseBack();
                    return;
                }
                // 分组弹窗页打开时，返回先关闭弹窗（退回书架）
                if (isGroupOverlayVisible()) {
                    closeGroupOverlay();
                // 悬浮球菜单（添加漫画/电子书菜单）打开时，返回先关闭该菜单
                } else if (isAddMenuOpen()) {
                    hideAddMenu();
                // 漫画多选模式：返回先退出多选，不直接退出应用
                } else if (comicAdapter != null && comicAdapter.isSelectionMode()) {
                    exitSelectionMode();
                // 电子书分组浮层打开时：返回先关闭浮层（退回书架）
                } else if (ebookFragment != null && ebookFragment.isGroupOverlayOpen()) {
                    ebookFragment.closeGroupOverlay();
                // 电子书多选模式：返回先退出多选
                } else if (ebookSelectionActive && ebookFragment != null) {
                    ebookFragment.cancelSelection();
                // 漫画/电子书搜索激活：返回先收起搜索框
                } else if (isSearchUiActive()) {
                    closeSearch();
                // 漫画首页 / 电子书首页：返回都弹「是否退出应用」确认框
                } else {
                    showExitAppConfirm();
                }
            }
        });

        // 应用夜间模式设置
        comicStorage = new ComicStorage(this);
        boolean isDarkMode = comicStorage.loadDarkModeSetting();
        applyDarkMode(isDarkMode);

        // 冷启动/进程被杀时无 Bundle，从磁盘恢复上次浏览位置
        if (savedInstanceState == null) {
            loadBrowseStateFromDisk();
        }

        setContentView(R.layout.activity_main);

        // 禁止书架页面屏幕旋转，保持竖向屏幕
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

        // 书架页面不隐藏系统状态栏和手势线，保持默认显示模式

        bookShelfRecyclerView = findViewById(R.id.bookshelf_recycler_view);
        comicViewPager = findViewById(R.id.comic_view_pager);
        bookshelfDivider = findViewById(R.id.bookshelf_divider);
        FloatingActionButton addComicButton = findViewById(R.id.add_comic_button);
        applyFabBorder(addComicButton); // 悬浮球加白色描边（FAB 不支持 app:strokeColor，需在代码中设置）
        settingsButton = findViewById(R.id.settings_button); // 初始化设置按钮
        allBookshelvesButton = findViewById(R.id.all_bookshelves_button); // 所有书架按钮
        bookshelfActionButton = findViewById(R.id.bookshelf_action_button); // 书架操作按钮
        browseModeButton = findViewById(R.id.browse_mode_button); // 顶部最左侧浏览模式切换按钮

        // 初始化批量操作相关UI
        batchToolbar = findViewById(R.id.batch_toolbar);
        batchButtonsLayout = findViewById(R.id.batch_buttons_layout);
        selectAllButton = findViewById(R.id.select_all_button);
        moveButton = findViewById(R.id.move_button);

        // ★必须在 setupGroupOverlay() 之前加载排序方式：浮层适配器（ComicAdapter）创建时就要拿到
        // `currentSortType` —— 它内部会按自己的 sortType 重排显示顺序，不设或设错都会让
        // 「组内排序」整套逻辑白费。本字段默认值是 TIME_DESC，原先这段代码写在 setupGroupOverlay()
        // 之后，于是浮层适配器一直停在「名称正序」：读完组内第 2 本退出，组内顺序看起来「没变」。
        // 一次性迁移：排序默认值由「按名称正序」改为「最近阅读在前」（2026-10-08 用户要求）。
        // 只在存的是旧默认值(0)时跟随新默认，用户自己选过的其它排序不动；带标记只跑一次。
        comicStorage.migrateSortDefaultOnce(SortType.NAME_ASC.ordinal(), SortType.TIME_DESC.ordinal());

        // 加载保存的排序类型（漫画），存储值为 SortType 序号，与展示顺序无关
        int savedSortType = comicStorage.loadSortType();
        SortType[] allSorts = SortType.values();
        currentSortType = (savedSortType >= 0 && savedSortType < allSorts.length)
                ? allSorts[savedSortType] : SortType.TIME_DESC;

        // 加载保存的排序类型（书架，独立设置）
        int savedBookShelfSortType = comicStorage.loadBookshelfSortType();
        currentBookShelfSortType = (savedBookShelfSortType >= 0 && savedBookShelfSortType < allSorts.length)
                ? allSorts[savedBookShelfSortType] : SortType.TIME_DESC;

        // 分组弹窗页（浮在书架之上的分组内容浮层，默认隐藏）
        setupGroupOverlay();
        deleteButton = findViewById(R.id.delete_button);
        cancelButton = findViewById(R.id.cancel_button);

        // 初始化弹出菜单相关视图
        addComicOption = findViewById(R.id.add_comic_option);
        addBookshelfOption = findViewById(R.id.add_bookshelf_option);
        searchComicOption = findViewById(R.id.search_comic_option);
        allBookshelvesOption = findViewById(R.id.all_bookshelves_option);
        favoritesOption = findViewById(R.id.favorites_option);
        menuOverlay = findViewById(R.id.menu_overlay);

        // 初始化工具栏与搜索相关视图
        toolbar = findViewById(R.id.toolbar);
        toolbarActions = findViewById(R.id.toolbar_actions);
        toolbarContent = findViewById(R.id.toolbar_content);
        toolbarScrollHint = findViewById(R.id.toolbar_scroll_hint);
        toolbarScrollHintLeft = findViewById(R.id.toolbar_scroll_hint_left);
        if (toolbarActions instanceof android.widget.HorizontalScrollView) {
            ((android.widget.HorizontalScrollView) toolbarActions).getViewTreeObserver()
                    .addOnScrollChangedListener(this::updateToolbarScrollHint);
        }
        searchButton = findViewById(R.id.search_button);
        searchContainer = findViewById(R.id.search_container);
        searchEditText = findViewById(R.id.search_edit_text);
        searchCloseButton = findViewById(R.id.search_close_button);
        searchScopeButton = findViewById(R.id.search_scope_button);

        // 初始化滚动条相关视图
        scrollbarContainer = findViewById(R.id.scrollbar_container);
        firstPageButton = findViewById(R.id.first_page_button);
        lastPageButton = findViewById(R.id.last_page_button);
        verticalScrollbar = findViewById(R.id.vertical_scrollbar);
        scrollbarThumb = findViewById(R.id.scrollbar_thumb);
        scrollbarSwapButton = findViewById(R.id.scrollbar_swap_button);

        // 恢复滚动条左右位置偏好
        scrollbarOnRight = comicStorage.loadScrollbarOnRight();
        applyScrollbarSide();

        // 初始化滚动条自动隐藏 Handler（必须在 scrollbarContainer 初始化之后）
        scrollbarHideHandler = new Handler();
        scrollbarHideRunnable = () -> {
            if (scrollbarContainer != null && scrollbarContainer.getVisibility() != View.GONE) {
                scrollbarContainer.setVisibility(View.INVISIBLE);
            }
        };

        // 初始化书架水平滚动条相关视图
        bookShelfScrollbarContainer = (LinearLayout) findViewById(R.id.bookshelf_scrollbar_container);
        bookShelfScrollbarTrack = (FrameLayout) findViewById(R.id.bookshelf_scrollbar_track);
        bookShelfScrollbarThumb = findViewById(R.id.bookshelf_scrollbar_thumb);
        bookShelfScrollbarTouch = findViewById(R.id.bookshelf_scrollbar_touch);
        bookShelfScrollbarLeft = findViewById(R.id.bookshelf_scrollbar_left);
        bookShelfScrollbarRight = findViewById(R.id.bookshelf_scrollbar_right);
        // 书架条左右滚动提示箭头
        bookShelfArrowLeft = findViewById(R.id.bookshelf_arrow_left);
        bookShelfArrowRight = findViewById(R.id.bookshelf_arrow_right);
        // 批量添加 / 删除期间的底部进度胶囊
        comicBusyView = findViewById(R.id.comic_busy);
        comicBusyText = findViewById(R.id.comic_busy_text);

        bookShelfList = new ArrayList<>();
        comicList = new ArrayList<>();

        // 设置书架RecyclerView（水平滚动）
        bookShelfLayoutManager = new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false);
        bookShelfRecyclerView.setLayoutManager(bookShelfLayoutManager);
        bookShelfAdapter = new BookShelfAdapter(this, bookShelfList, this);
        bookShelfRecyclerView.setAdapter(bookShelfAdapter);
        // 应用持久化的书架样式（重启后保留用户选择）
        String savedShelfStyle = comicStorage.getBookshelfStyle();
        bookShelfAdapter.setStyle(savedShelfStyle);
        // 同步持久化的缩略图模糊档位（重启后保留）
        bookShelfAdapter.setBlurLevel(comicStorage.loadBlurLevel());
        updateBookshelfLayoutForStyle(savedShelfStyle);
        setupShelfArrows();

        // 设置漫画 ViewPager2（每页一个书架，左右滑动翻页）
        comicPagerAdapter = new BookShelfPagerAdapter(this, this);
        comicViewPager.setAdapter(comicPagerAdapter);
        // 初始化时应用「阅读进度」开关到各页漫画适配器（含首页与「最近阅读」头部）
        comicPagerAdapter.setShowReadProgress(comicStorage.loadShowReadProgress());
        // 初始位置设为首页（position 0）
        comicViewPager.setCurrentItem(0, false);
        comicViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                // position 是真实 position（非循环模式）
                handlePageSelected(position);
            }
        });

        // 添加漫画按钮：拖拽悬浮球 + 点击打开菜单
        setupDraggableFab(addComicButton);
        // 启动后根据保存的位置放置悬浮球（布局完成后才能拿到尺寸）
        addComicButton.post(() -> {
            applyFabSavedPosition();
            installFabAreaWatcher();
        });

        // 添加漫画选项（合并"添加漫画"与"导入书架"）点击事件
        // 电子书模式下改为「添加电子书」，复用同一悬浮球，不额外做图标
        addComicOption.setOnClickListener(v -> {
            hideAddMenu();
            if (currentTab == 1 && ebookFragment != null) ebookFragment.importEbooks();
            else openUnifiedPicker();
        });

        // 增加书架选项点击事件（电子书模式 → 新增电子书书架）
        addBookshelfOption.setOnClickListener(v -> {
            hideAddMenu();
            if (currentTab == 1 && ebookFragment != null) ebookFragment.addEbookShelf();
            else showAddBookShelfDialog();
        });

        // 搜索漫画选项：展开顶部内联搜索框（电子书模式 → 搜索电子书）
        searchComicOption.setOnClickListener(v -> {
            hideAddMenu();
            if (currentTab == 1 && ebookFragment != null) ebookFragment.startSearch();
            else openSearch();
        });

        // 所有书架选项：打开书架列表对话框（电子书模式 → 电子书所有书架）
        allBookshelvesOption.setOnClickListener(v -> {
            hideAddMenu();
            if (currentTab == 1 && ebookFragment != null) ebookFragment.showAllShelves();
            else showAllBookShelvesDialog();
        });

        // 我的收藏选项：打开漫画整页收藏列表（PageFavorite，只含漫画；电子书没有整页收藏）
        favoritesOption.setOnClickListener(v -> {
            hideAddMenu();
            showFavoritesDialog();
        });

        // 点击遮罩层关闭菜单
        menuOverlay.setOnClickListener(v -> hideAddMenu());

        // 设置滚动条功能（onCreate 里只调用一次，onResume 里每次也调用确保刷新）
        setupScrollbar();

        // 顶部工具栏：书架操作 + 所有书架 + 设置
        // 若悬浮球菜单（FAB 菜单）正处于打开状态，点击这些按钮时需先将其关闭，
        // 否则遮罩层（menu_overlay）在 Z 轴上位于工具栏按钮之下，收不到点击，
        // 会导致悬浮球菜单与设置/所有书架菜单同时共存。
        bookshelfActionButton.setOnClickListener(v -> {
            if (findViewById(R.id.add_menu_layout).getVisibility() == View.VISIBLE) hideAddMenu();
            if (currentTab == 1 && ebookFragment != null) {
                // 电子书模式：对当前显示的书架执行 收藏/重命名/删除 操作
                ebookFragment.showCurrentShelfOperations();
            } else if (selectedBookShelf != null) {
                onBookShelfLongClick(selectedBookShelf);
            } else {
                FileUtils.makeText(this, "当前在首页，请先选择书架");
            }
        });
        allBookshelvesButton.setOnClickListener(v -> {
            if (findViewById(R.id.add_menu_layout).getVisibility() == View.VISIBLE) hideAddMenu();
            if (currentTab == 1 && ebookFragment != null) {
                ebookFragment.showAllShelves();
            } else {
                showAllBookShelvesDialog();
            }
        });
        settingsButton.setOnClickListener(v -> {
            if (findViewById(R.id.add_menu_layout).getVisibility() == View.VISIBLE) hideAddMenu();
            if (currentTab == 1) showEbookSettingsMenu(v);
            else showSettingsMenu(v);
        });

        // 顶部最左侧：浏览模式开关（漫画 / 电子书各切各的，状态互不串）
        browseModeButton.setOnClickListener(v -> toggleBrowseMode());

        // 漫画/电子书搜索：统一展开顶部内联搜索框（电子书复用同一搜索栏）
        searchButton.setOnClickListener(v -> openSearch());
        searchCloseButton.setOnClickListener(v -> closeSearch());

        // 我的收藏（★只含漫画整页收藏）：打开单页收藏列表（按收藏时间倒序；点击跳转，长按取消收藏）
        favoritesButton = findViewById(R.id.favorites_button);
        favoritesButton.setOnClickListener(v -> showFavoritesDialog());

        // 搜索范围按钮：点击弹出 PopupMenu（与设置菜单同款圆角卡片样式）
        searchScopeButton.setText(searchAllShelves ? "所有书架" : "当前书架");
        searchScopeButton.setOnClickListener(v -> {
            if (currentTab == 1 && ebookFragment != null) showEbookSearchScopePopup();
            else showSearchScopePopup();
        });

        searchEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (currentTab == 1 && ebookFragment != null) {
                    ebookFragment.applySearch(s.toString());
                } else {
                    applyComicSearch(s.toString());
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        // 批量操作按钮点击事件
        selectAllButton.setOnClickListener(v -> handleSelectAll());
        moveButton.setOnClickListener(v -> handleBatchMove());
        deleteButton.setOnClickListener(v -> handleBatchDelete());
        cancelButton.setOnClickListener(v -> exitSelectionMode());

        // 排序方式（漫画/书架）已在 setupGroupOverlay() 之前加载，此处不再重复读取

        // 检查存储权限
        if (checkStoragePermission()) {
            suppressAutoLoad = true;
            loadBookShelves();
            // 初始化 ViewPager2 当前页引用
            isViewPagerInitialized = true;
            // 恢复到上次浏览的页面与滚动位置（修复华为后台回收/返回目录跳首页）
            restorePagerPosition();
        } else {
            requestStoragePermission();
        }

        // ★浏览模式的视图 / 适配器 / 扫描器必须在 setupTitleDropdown() **之前**建好：
        //   它内部会走 switchToComicTab() → applyBrowseChrome()，那里要用到 browseContainer。
        setupBrowseContainer();
        setupTitleDropdown();
        // 恢复上次的浏览模式（关闭状态下零副作用：不建扫描、不碰书库）
        restoreBrowseModeOnCreate();
    }

    // ==================== 电子书入口（左上角标题下拉切换，独立于漫画） ====================

    private void setupTitleDropdown() {
        titleDropdown = findViewById(R.id.title_dropdown);
        titleText = findViewById(R.id.title_text);
        ebookContainer = findViewById(R.id.ebook_container);
        titleDropdown.setOnClickListener(v -> showModeMenu());
        // ★恢复到「上次停留的模式」，而不是无条件回漫画页。
        //   本 Activity 可能是被系统按任务记录重建的 —— 最典型的就是在电子书阅读器里点返回：
        //   此时若进程/本 Activity 已被系统回收（MIUI/大文件阅读内存吃紧时常见），返回触发的就是
        //   一次重建。一律 switchToComicTab() 的话，用户看到的就是「退出阅读器变成重新打开应用，
        //   而且落在漫画页，不是刚才那个电子书书架」。savedTab 同时来自 Bundle（进程存活）与
        //   磁盘（冷启动/进程被杀），两者都在上面恢复。
        Log.i(TAG, "恢复模式 -> tab=" + savedTab + " (0=漫画, 1=电子书)");
        if (savedTab == 1) {
            switchToEbookTab();
        } else {
            switchToComicTab();
        }
    }

    // 当前界面生效的昼夜状态：电子书 Tab 用其自身夜间开关(ebookSettings.night)，
    // 漫画 Tab 用应用全局夜间；确保左上角下拉菜单/右上角设置菜单背景随电子书日/夜切换。
    private boolean effectiveDark() {
        if (currentTab == 1 && ebookFragment != null) return ebookFragment.ebookIsNight();
        return isDarkMode();
    }

    private void showModeMenu() {
        final boolean dark = effectiveDark();
        final int textColor = ContextCompat.getColor(this,
                dark ? android.R.color.white : android.R.color.black);
        final int accent = ContextCompat.getColor(this, R.color.colorAccent);
        final float density = getResources().getDisplayMetrics().density;
        final float fontScale = getResources().getConfiguration().fontScale;

        final String[] items = { getString(R.string.comic_tab), getString(R.string.ebook_tab) };
        final int checked = currentTab;

        // 测量内容宽度（pad + 文字 + pad），让弹窗宽度贴合文字（不再留对钩图标位）
        Paint paint = new Paint();
        paint.setTextSize(16 * density * fontScale);
        int pad = (int) (16 * density);
        int maxText = 0;
        for (String t : items) {
            maxText = Math.max(maxText, (int) (paint.measureText(t) + 0.5f));
        }
        final int contentWidth = pad + maxText + pad;

        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return items.length; }
            @Override public Object getItem(int position) { return items[position]; }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                View v = getLayoutInflater().inflate(R.layout.popup_menu_row, parent, false);
                ImageView icon = v.findViewById(R.id.row_icon);
                TextView title = v.findViewById(R.id.row_title);
                title.setText(items[position]);
                icon.setVisibility(View.GONE); // 不再用对钩，选中改用背景高亮
                if (position == checked) {
                    v.setBackgroundResource(R.drawable.popup_row_selected);
                    title.setTextColor(accent); // 选中行文字用强调色，更醒目
                } else {
                    v.setBackgroundResource(android.R.color.transparent);
                    title.setTextColor(textColor);
                }
                return v;
            }
        };

        ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setSelector(android.R.color.transparent);

        final PopupWindow popup = new PopupWindow(this);
        popup.setContentView(listView);
        popup.setWidth(contentWidth);
        popup.setBackgroundDrawable(ContextCompat.getDrawable(this,
                dark ? R.drawable.material_menu_bg_dark : R.drawable.material_menu_bg));
        popup.setOutsideTouchable(true);
        popup.setFocusable(true);

        listView.setOnItemClickListener((parent, view, position, id) -> {
            popup.dismiss();
            if (position == 1) switchToEbookTab();
            else switchToComicTab();
        });

        popup.showAsDropDown(titleDropdown);
    }

    private void switchToEbookTab() {
        int fromTab = currentTab;
        currentTab = 1; // ★先切 tab：switchBrowseStateForTab 里的重扫要按新侧模式（TXT/漫画）走
        if (fromTab != 1) switchBrowseStateForTab(fromTab, 1);
        // 切换 Tab 前彻底复位搜索状态，避免漫画/电子书搜索串台残留
        resetSearchAcrossModes();
        ebookContainer.setVisibility(View.VISIBLE);
        if (ebookFragment == null) {
            // ★Activity 被重建时（后台被回收 / 配置变化 / 从阅读器回来时进程重起）系统会把 Fragment
            //   一起恢复回来。这里若仍无脑 new 一个新的去 replace，被顶掉的那个实例虽然会走 onDestroy，
            //   但它挂在 Activity 浮层（@id/ebook_group_overlay 属于 Activity 布局，不随 Fragment 销毁）
            //   上的搜索框监听器会残留，随后 onRestoreInstanceState 恢复输入框内容时被回调 →
            //   requireContext() 抛「not attached to a context」直接崩。所以优先复用恢复回来的那个实例。
            androidx.fragment.app.Fragment restored =
                    getSupportFragmentManager().findFragmentById(R.id.ebook_container);
            ebookFragment = (restored instanceof EbookLibraryFragment)
                    ? (EbookLibraryFragment) restored
                    : new EbookLibraryFragment();
        }
        ebookFragment.setHost(this);
        ebookFragment.cancelSelection();
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.ebook_container, ebookFragment)
                .commitAllowingStateLoss();
        // 电子书模式：显示 书架操作 / 所有书架 / 搜索 三个工具栏按钮
        if (bookshelfActionButton != null) bookshelfActionButton.setVisibility(View.VISIBLE);
        if (allBookshelvesButton != null) allBookshelvesButton.setVisibility(View.VISIBLE);
        if (searchButton != null) searchButton.setVisibility(View.VISIBLE);
        // ★「我的收藏」只属于漫画模式：它打开的是漫画整页收藏（PageFavorite：书架·文件名·第几页），
        //   电子书里没有对应内容，留在顶部只会弹出一份漫画收藏列表 —— 电子书模式下隐藏该按钮。
        if (favoritesButton != null) favoritesButton.setVisibility(View.GONE);
        if (titleText != null) titleText.setText(getString(R.string.ebook_library_title));
        // 电子书模式：悬浮球始终可见，并切换菜单文案为电子书版
        findViewById(R.id.add_comic_button).setVisibility(View.VISIBLE);
        updateFabMenuLabels();
        // 工具栏少了一个按钮，按钮栏可能由「可横滑」变成「放得下」，重新评估右端滑动提示
        if (toolbarActions != null) toolbarActions.post(this::updateToolbarScrollHint);
        // 浏览模式容器只在漫画页显示（电子书页不看浏览目录）
        applyBrowseChrome();
    }

    @Override
    public void onEbookSelectionModeChanged(boolean active, int selectedCount) {
        // 电子书多选模式下隐藏悬浮球，避免与底栏操作冲突
        ebookSelectionActive = active;
        View fab = findViewById(R.id.add_comic_button);
        if (fab != null) fab.setVisibility(active ? View.GONE : View.VISIBLE);
        // 「已选 N 本」显示在左上角：复用与漫画多选同一枚批量操作标题栏（蓝底白字、覆盖主工具栏）。
        // ★只切它自己的可见性，不动主工具栏 —— 主工具栏被 @id/bookshelf_recycler_view 等按
        //   layout_constraintTop_toBottomOf 引用，置 GONE 会让内容上移被标题栏遮住。
        if (batchToolbar != null) {
            if (active) {
                batchToolbar.setTitle(getString(R.string.ebook_selected_count, selectedCount));
                batchToolbar.setVisibility(View.VISIBLE);
            } else {
                batchToolbar.setVisibility(View.GONE);
            }
        }
    }

    @Override
    public boolean isAppDarkMode() {
        // 电子书弹窗与漫画统一：跟随应用全局昼夜（ComicStorage.darkMode）
        return isDarkMode();
    }

    private void switchToComicTab() {
        int fromTab = currentTab;
        currentTab = 0; // ★先切 tab：switchBrowseStateForTab 里的重扫要按新侧模式（漫画/TXT）走
        if (fromTab != 0) switchBrowseStateForTab(fromTab, 0);
        // 切换 Tab 前彻底复位搜索状态，避免漫画/电子书搜索串台残留
        resetSearchAcrossModes();
        ebookContainer.setVisibility(View.GONE);
        if (bookshelfActionButton != null) bookshelfActionButton.setVisibility(View.VISIBLE);
        if (allBookshelvesButton != null) allBookshelvesButton.setVisibility(View.VISIBLE);
        if (searchButton != null) searchButton.setVisibility(View.VISIBLE);
        // 收藏是漫画模式专属，切回漫画模式时恢复显示（见 switchToEbookTab）
        if (favoritesButton != null) favoritesButton.setVisibility(View.VISIBLE);
        if (titleText != null) titleText.setText(getString(R.string.comic_tab));
        if (ebookFragment != null) ebookFragment.cancelSelection();
        findViewById(R.id.add_comic_button).setVisibility(View.VISIBLE);
        updateFabMenuLabels();
        // 工具栏多了一个按钮，按钮栏可能重新变成「可横滑」，重新评估右端滑动提示
        if (toolbarActions != null) toolbarActions.post(this::updateToolbarScrollHint);
        // ★浏览模式与「普通漫画页」的工具栏 / 悬浮球 / 容器显隐差别较大，统一由这里裁决
        applyBrowseChrome();
    }

    // 切换 Tab 前彻底复位搜索状态（漫画/电子书都可能残留），避免切换后状态串台
    private void resetSearchAcrossModes() {
        if (ebookFragment != null) ebookFragment.stopSearch();
        if (isSearchActive) {
            isSearchActive = false;
            searchAllShelves = false;
        }
        if (searchContainer != null) searchContainer.setVisibility(View.GONE);
        // 展开搜索时整块隐藏的工具栏内容，这里一并复位（见 openSearch 的说明）
        if (toolbarContent != null) toolbarContent.setVisibility(View.VISIBLE);
        if (toolbarActions != null) toolbarActions.setVisibility(View.VISIBLE);
        if (titleDropdown != null) titleDropdown.setVisibility(View.VISIBLE);
    }

    // 漫画首页 / 电子书首页按返回键：弹「是否退出应用」确认框（应用统一玻璃弹框样式）
    private void showExitAppConfirm() {
        GlassDialogs.message(this, isDarkMode(),
                getString(R.string.exit_app_title), getString(R.string.exit_app_confirm),
                getString(R.string.exit_app_ok), this::finish,
                getString(android.R.string.cancel), null);
    }

    // 按当前模式刷新悬浮球菜单文案（添加漫画↔添加电子书、搜索漫画↔搜索电子书）
    private void updateFabMenuLabels() {
        TextView tc = findViewById(R.id.add_comic_text);
        TextView ts = findViewById(R.id.search_comic_text);
        if (currentTab == 1) {
            if (tc != null) tc.setText(R.string.ebook_add_book);
            if (ts != null) ts.setText(R.string.ebook_search_book);
        } else {
            if (tc != null) tc.setText(R.string.add_comic);
            if (ts != null) ts.setText(R.string.search_comic);
        }
        // 我的收藏：漫画/电子书模式文案一致
        TextView tf = findViewById(R.id.favorites_text);
        if (tf != null) tf.setText(R.string.favorites_title);
    }

    private boolean dataInitialized = false; // 标记数据是否已初始化

    // ==================== ViewPager2 页面切换处理 ====================

    private void handlePageSelected(int position) {
        // 切页前保存上一页的滚动位置（此时 currentItem 仍是上一页）
        int previousPagerPosition = lastSelectedPagerPosition;
        savePageScroll(previousPagerPosition);
        saveLayoutState(previousPagerPosition);  // 同时保存 LayoutManager 完整状态
        lastSelectedPagerPosition = position;

        // 切页时若处于搜索状态，先收起搜索框
        if (isSearchActive) {
            closeSearch();
        }

        // 更新当前选中的书架
        selectedBookShelf = getBookShelfForPage(position);

        // 更新当前页的引用（comicList, comicAdapter 等指向当前页）
        BookShelfPagerAdapter.PageData data = comicPagerAdapter.getPageData(position);
        if (data != null) {
            comicList = data.comicList;
            comicAdapter = data.adapter;
            comicRecyclerView = data.recyclerView;
            // 空状态提示视图现随页 fragment 提供（置于「最近阅读」+ 分割线下方），
            // 与 recyclerView 同步经 PageData 暴露，需切页时一并更新引用
            emptyStateText = data.emptyStateText;
            // 仅当视图已绑定时才更新刷新布局引用，避免初始化竞态把字段置为 null
            if (data.swipeRefreshLayout != null) {
                swipeRefreshLayout = data.swipeRefreshLayout;
            }
            // 切页后按当前页数据刷新空状态（引用刚更新，确保首屏/切页时空状态正确）
            updateEmptyState();
        }

        if (!isViewPagerInitialized) {
            return;
        }

        Log.i(TAG, "ViewPager2 页面切换 -> position=" + position +
                ", 书架=" + (selectedBookShelf != null ? selectedBookShelf.getName() : "首页"));

        // 是否真正切换到另一页。注意：ViewPager2 在重布局（例如进入多选模式改了
        // comicViewPager 的约束）时会向【同一页】重复派发 onPageSelected，这种“伪翻页”
        // 不应清掉刚进入的多选模式，也不应触发无谓的漫画重载（重载会重建 Comic 对象，
        // 而 selectedComics 按引用持有，会导致已选项高亮丢失）。
        boolean pageReallyChanged = (position != previousPagerPosition);

        // 退出多选模式：仅当真正切到另一页/书架时才退出
        if (pageReallyChanged && comicAdapter != null && comicAdapter.isSelectionMode()) {
            exitSelectionMode();
        }

        // 加载当前页漫画（初始化期由 restorePagerPosition 统一加载，避免错误页先加载）
        // 搜索“所有书架”范围时，翻页也按全部漫画加载
        if (pageReallyChanged && !suppressAutoLoad && comicList != null) {
            // ★纯切页不重载：内容已是当前数据版本的快照（预取或上次加载装好的），直接复用。
            //   原实现每次切页都把整库（2000+ 本）重新解析一遍 —— 那是切书架卡顿的主因，
            //   也是「先画分组卡、解析完再补漫画」那段中间态的起点。
            if (isPageContentFresh(data)) {
                updateEmptyState();
            } else {
                loadComics(searchAllShelves);
            }
        }

        // 更新书架高亮
        if (bookShelfAdapter != null) {
            // ★只重绑「原选中 + 新选中」两个条目：原先 setSelectedShelfId + notifyDataSetChanged
            //   会把整条书架栏（每张卡片都是一组封面拼贴）全部重绑一遍，切一次书架就白刷一整条，
            //   是切页卡顿的来源之一。
            bookShelfAdapter.selectShelf((selectedBookShelf != null) ? selectedBookShelf.getId() : null);
        }

        // 滚动书架列表，让选中项显示在屏幕上
        if (bookShelfRecyclerView != null) {
            if (selectedBookShelf != null) {
                int shelfPos = findBookShelfPosition(selectedBookShelf.getId());
                if (shelfPos >= 0) {
                    bookShelfRecyclerView.scrollToPosition(shelfPos);
                    // 跳转后高亮反馈：命中待高亮书架时做一次脉冲动画（等滚动布局完成后再执行）
                    if (pendingHighlightShelfId != null && pendingHighlightShelfId.equals(selectedBookShelf.getId())) {
                        final int pos = shelfPos;
                        bookShelfRecyclerView.post(() -> highlightShelf(pos));
                        pendingHighlightShelfId = null;
                    }
                }
            } else {
                // 首页（selectedBookShelf == null）：默认滚回第一个书架
                // 但若是从“点击当前书架返回首页”而来（keepShelfListScroll），则保持当前滚动位置
                if (!keepShelfListScroll) {
                    bookShelfRecyclerView.scrollToPosition(0);
                }
            }
        }

        // 更新书架水平滚动条
        updateBookShelfScrollbar();

        // 切换页面时隐藏左侧滚动条（等用户滚动时再显示）
        scrollbarHideHandler.removeCallbacks(scrollbarHideRunnable);
        if (scrollbarContainer != null) {
            scrollbarContainer.setVisibility(View.INVISIBLE);
        }

        // ★这里原本是 selectedBookShelf.updateLastAccessTime() + comicStorage.updateBookshelf()，
        //   即「切到哪个书架 tab，哪个书架的排序键就变成现在」，后果有两个：
        //   ① 书架顺序被浏览行为污染 —— 点开 / 滑过一个书架就等于「最近读过」，用户反馈
        //      「新读的书架排第一没问题，但旁边那个只是被切到过的书架永远占着第二位，
        //      其他书架永远往后不动」；而排序菜单写的却是「最近阅读在前」，名不副实。
        //   ② 每次切页都把书架（含全部漫画 ID）整份重写一遍 SharedPreferences，纯白写盘。
        //   ★书架排序键现在改成了「书架里最近一次阅读的时间」（见 sortBookShelves /
        //   buildShelfReadTimes），lastAccessTime 已不参与任何排序；这次写入留着只会白写盘，
        //   故一并删除（字段本身保留，供「增删漫画」等场景继续记录最后操作时间）。

        // 显示提示
        if (selectedBookShelf != null) {
            String name = selectedBookShelf.getName();
            if (name.length() > 100) {
                name = name.substring(0, 100) + "…";
            }
//            FileUtils.makeText(this, name);
        } else {
            FileUtils.makeText(this, "已返回首页");
            // 切到主页：输出「最近阅读」列表（调试用）
            List<Comic> crList = (comicPagerAdapter != null) ? comicPagerAdapter.getContinueReadingList() : null;
            StringBuilder sb = new StringBuilder("最近阅读列表(" + (crList != null ? crList.size() : 0) + "): ");
            if (crList != null && !crList.isEmpty()) {
                for (Comic c : crList) {
                    sb.append("[").append(c.getTitle()).append(",page=").append(c.getLastReadPage()).append("] ");
                }
            } else {
                sb.append("空");
            }
            Log.i(TAG, sb.toString());
        }

        // 消费一次性标记：本次翻页结束，恢复“返回首页时滚回第一个书架”的默认行为
        keepShelfListScroll = false;

        // 从阅读器返回后：切到目标书架页时滚动定位到指定漫画
        if (pendingReturnScrollPath != null) {
            String p = pendingReturnScrollPath;
            pendingReturnScrollPath = null;
            scrollComicIntoView(position, p, true);
        }

        // 当前页稳定后，把左右相邻页的内容在后台先构建好：下次切过去一次绑定就是完整的一屏
        schedulePrefetch(position);
    }

    // ==================== 目录浏览状态保存/恢复 ====================

    /** 从 Bundle 恢复 pager 页与每页滚动位置（系统回收但进程存活场景） */
    private void restoreBrowseStateFromBundle(Bundle state) {
        savedPagerPosition = state.getInt(KEY_PAGER_POSITION, 0);
        savedSelectedShelfId = state.getString(KEY_SHELF_ID, null);
        savedTab = state.getInt(KEY_TAB, 0);
        savedPageScroll.clear();
        int n = state.getInt(KEY_SCROLL_COUNT, 0);
        for (int i = 0; i < n; i++) {
            int pos = state.getInt(KEY_SCROLL_IDX_PREFIX + i, -1);
            if (pos < 0) continue;
            int[] v = state.getIntArray(KEY_SCROLL_DATA_PREFIX + pos);
            if (v != null && v.length == 2) {
                savedPageScroll.put(pos, v);
            }
        }
    }

    /** 从磁盘（ComicStorage）恢复上次浏览的 pager 页与当前页滚动（冷启动/进程被杀场景） */
    private void loadBrowseStateFromDisk() {
        if (comicStorage == null) return;
        savedPagerPosition = comicStorage.loadBrowsePagerPosition(0);
        savedSelectedShelfId = comicStorage.loadBrowseShelfId();
        savedTab = comicStorage.loadBrowseTab();
        int first = comicStorage.loadBrowseScrollPos(0);
        int off = comicStorage.loadBrowseScrollOff(0);
        if (first != 0 || off != 0) {
            savedPageScroll.put(savedPagerPosition, new int[]{first, off});
        }
    }

    /** 恢复到保存的 pager 页并加载该页数据（每生命周期只执行一次） */
    private void restorePagerPosition() {
        if (browseStateRestored) return;
        browseStateRestored = true;
        restoringBrowseState = true;
        try {
            int count = (comicPagerAdapter != null) ? comicPagerAdapter.getItemCount() : 0;
            // 优先按“选中书架 ID”定位：书架列表每次启动都会按排序重排，
            // 用索引恢复会因顺序变化而落到错误书架（典型：按最近访问排序时选中项被顶到最前）。
            int target;
            if (savedSelectedShelfId != null) {
                int idx = findBookShelfPosition(savedSelectedShelfId); // 书架列表中的位置（0 基）
                if (idx >= 0) {
                    target = idx + 1; // +1：page 0 是首页，书架页 = 列表索引 + 1
                } else {
                    target = 0; // 该书架已不存在（被删），回首页
                }
            } else {
                target = (savedPagerPosition >= 0 && savedPagerPosition < count) ? savedPagerPosition : 0;
            }
            // 书架因重排导致索引变化时，把保存的“卷内滚动位置/LayoutManager 状态”从旧索引重映射到新索引，
            // 否则恢复后会在错误的页上应用偏移（典型：按最近访问排序时选中项顶到最前）
            if (savedSelectedShelfId != null && target != savedPagerPosition) {
                int[] sc = savedPageScroll.get(savedPagerPosition);
                if (sc != null) {
                    savedPageScroll.put(target, sc);
                    savedPageScroll.remove(savedPagerPosition);
                }
                Parcelable ls = savedLayoutStates.get(savedPagerPosition);
                if (ls != null) {
                    savedLayoutStates.put(target, ls);
                    savedLayoutStates.remove(savedPagerPosition);
                }
            }
            Log.i(TAG, "恢复浏览位置 -> pager=" + target
                    + " (shelfId=" + savedSelectedShelfId + ", savedIndex=" + savedPagerPosition + ", count=" + count + ")");
            comicViewPager.setCurrentItem(target, false);
            handlePageSelected(target);
            // 初始化期抑制了自动加载，这里统一加载目标页
            suppressAutoLoad = false;
            lastSelectedPagerPosition = target;
            if (comicList != null) {
                loadComics();
            }
        } finally {
            restoringBrowseState = false;
        }
    }

    /** 保存指定页的滚动位置（首个可见项 position + 顶部偏移） */
    private void savePageScroll(int pos) {
        if (restoringBrowseState) return; // 恢复/初始化期间不保存，避免用刚绑定的"顶部"位置覆盖已恢复的浏览进度
        if (pos < 0 || comicPagerAdapter == null) return;
        BookShelfPagerAdapter.PageData d = comicPagerAdapter.getPageData(pos);
        if (d != null && d.recyclerView != null
                && d.recyclerView.getLayoutManager() instanceof LinearLayoutManager) {
            LinearLayoutManager lm = (LinearLayoutManager) d.recyclerView.getLayoutManager();
            int first = lm.findFirstVisibleItemPosition();
            if (first != RecyclerView.NO_POSITION) {
                View v = lm.findViewByPosition(first);
                int off = (v != null) ? v.getTop() : 0;
                savedPageScroll.put(pos, new int[]{first, off});
            }
        }
    }

    /** 保存指定页 RecyclerView.LayoutManager 的完整滚动状态（Parcelable） */
    private void saveLayoutState(int pos) {
        if (pos < 0 || comicPagerAdapter == null) return;
        BookShelfPagerAdapter.PageData d = comicPagerAdapter.getPageData(pos);
        if (d != null && d.recyclerView != null && d.recyclerView.getLayoutManager() != null) {
            Parcelable state = d.recyclerView.getLayoutManager().onSaveInstanceState();
            if (state != null) {
                savedLayoutStates.put(pos, state);
            }
        }
    }

    /** 恢复指定页的 LayoutManager 滚动状态（在 notifyDataSetChanged 之后调用） */
    private void restoreLayoutState(int pos) {
        if (pos < 0 || comicPagerAdapter == null) return;
        Parcelable state = savedLayoutStates.get(pos);
        if (state == null) return;
        BookShelfPagerAdapter.PageData d = comicPagerAdapter.getPageData(pos);
        if (d != null && d.recyclerView != null && d.recyclerView.getLayoutManager() != null) {
            d.recyclerView.getLayoutManager().onRestoreInstanceState(state);
        }
    }

    /** 保存当前激活页的 LayoutManager 状态 */
    private void saveCurrentLayoutState() {
        if (comicViewPager == null) return;
        saveLayoutState(comicViewPager.getCurrentItem());
    }

    /** 恢复当前激活页的 LayoutManager 状态 */
    private void restoreCurrentLayoutState() {
        if (comicViewPager == null) return;
        restoreLayoutState(comicViewPager.getCurrentItem());
    }

    /** 遍历所有已绑定页面，收集当前滚动位置到内存（供 onSaveInstanceState/磁盘持久化使用） */
    private void collectBrowseState() {
        if (comicViewPager == null || comicPagerAdapter == null) return;
        savedPagerPosition = comicViewPager.getCurrentItem();
        savedSelectedShelfId = (selectedBookShelf != null) ? selectedBookShelf.getId() : null;
        int n = comicPagerAdapter.getPageDataSize();
        for (int i = 0; i < n; i++) {
            int pos = comicPagerAdapter.getPageDataKeyAt(i);
            BookShelfPagerAdapter.PageData d = comicPagerAdapter.getPageData(pos);
            if (d != null && d.recyclerView != null
                    && d.recyclerView.getLayoutManager() instanceof LinearLayoutManager) {
                LinearLayoutManager lm = (LinearLayoutManager) d.recyclerView.getLayoutManager();
                int first = lm.findFirstVisibleItemPosition();
                if (first != RecyclerView.NO_POSITION) {
                    View v = lm.findViewByPosition(first);
                    int off = (v != null) ? v.getTop() : 0;
                    savedPageScroll.put(pos, new int[]{first, off});
                }
                // 同时保存 LayoutManager 的 Parcelable 状态（更精确，用于同页数据刷新后恢复）
                Parcelable ls = d.recyclerView.getLayoutManager().onSaveInstanceState();
                if (ls != null) savedLayoutStates.put(pos, ls);
            }
        }
    }

    /** 将当前激活页的浏览状态写入磁盘（应对进程被杀/冷启动） */
    private void saveBrowseStateToDisk() {
        if (comicStorage == null) return;
        int cur = savedPagerPosition;
        int[] s = savedPageScroll.get(cur);
        int first = (s != null) ? s[0] : 0;
        int off = (s != null) ? s[1] : 0;
        comicStorage.saveBrowseState(cur, first, off);
        comicStorage.saveBrowseShelfId(savedSelectedShelfId);
        comicStorage.saveBrowseTab(currentTab);
    }

    /** 动态获取当前 ViewPager 页(书架)实际已绑定的漫画列表 RecyclerView。
     *  关键：不能依赖 comicRecyclerView 字段——该字段在 handlePageSelected 中赋值，
     *  但此时目标页的 onBindViewHolder 可能尚未执行（recyclerView 为 null 或指向旧页），
     *  会导致①返回目录后位置无法恢复（restoreCurrentPageScroll 直接 return）②首开书架时
     *  右侧滚动条拖动失效（setupScrollbar 触摸监听读到 null）。改为按当前页实时取已绑定视图。 */
    private RecyclerView getActiveComicRecyclerView() {
        if (comicViewPager == null || comicPagerAdapter == null) return null;
        BookShelfPagerAdapter.PageData d = comicPagerAdapter.getPageData(comicViewPager.getCurrentItem());
        return (d != null) ? d.recyclerView : null;
    }

    private ComicAdapter getActiveComicAdapter() {
        if (comicViewPager == null || comicPagerAdapter == null) return null;
        BookShelfPagerAdapter.PageData d = comicPagerAdapter.getPageData(comicViewPager.getCurrentItem());
        return (d != null) ? d.adapter : null;
    }

    /** loadComics 数据更新后，把当前页恢复到保存的滚动位置 */
    private void restoreCurrentPageScroll() {
        if (comicViewPager == null) return;
        int curPos = comicViewPager.getCurrentItem();
        // 若已通过更精确的 LayoutManager Parcelable 状态恢复（正常刷新/重排场景），
        // 则不再用可能陈旧的 savedPageScroll 覆盖，避免重排后滚动位置跳回旧位置
        // （例如按「最近阅读」排序时，刚读的漫画从末尾置顶，刷新后视图却停在底部）。
        if (savedLayoutStates.get(curPos) != null) return;
        RecyclerView rv = getActiveComicRecyclerView();
        if (rv == null) return;
        int[] s = savedPageScroll.get(curPos);
        if (s == null) return;
        if (rv.getLayoutManager() instanceof LinearLayoutManager) {
            LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
            final int fp = s[0];
            final int offset = s[1];
            rv.post(() -> lm.scrollToPositionWithOffset(fp, offset));
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // 首次获得焦点且悬浮球位置尚未应用时，再尝试一次（兜底布局时序问题）
        if (hasFocus && !fabPositionApplied) {
            applyFabSavedPosition();
        }
        if (hasFocus) {
            installFabAreaWatcher();   // 幂等：onCreate 时 comicViewPager 可能还没就绪
        }
        // 布局完成后再按漫画区高度调整竖向滚动条长度（80% 居中）
        updateScrollbarHeight();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        collectBrowseState();
        saveBrowseStateToDisk();
        outState.putInt(KEY_PAGER_POSITION, savedPagerPosition);
        outState.putString(KEY_SHELF_ID, savedSelectedShelfId);
        outState.putInt(KEY_TAB, currentTab);
        int n = savedPageScroll.size();
        outState.putInt(KEY_SCROLL_COUNT, n);
        for (int i = 0; i < n; i++) {
            int pos = savedPageScroll.keyAt(i);
            outState.putInt(KEY_SCROLL_IDX_PREFIX + i, pos);
            outState.putIntArray(KEY_SCROLL_DATA_PREFIX + pos, savedPageScroll.valueAt(i));
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 进入阅读器/切到后台前保存当前浏览位置，华为等机型后台回收时据此恢复
        collectBrowseState();
        saveBrowseStateToDisk();
    }

    // ==================== BookShelfPagerAdapter.PageCallback 实现 ====================

    @Override
    public int getPageCount() {
        return bookShelfList.size() + 1; // 页面数 = 书架数 + 首页
    }

    @Override
    public BookShelf getBookShelfForPage(int position) {
        if (position == 0) {
            return null; // 首页
        }
        int index = position - 1;
        if (index >= 0 && index < bookShelfList.size()) {
            return bookShelfList.get(index);
        }
        return null;
    }

    // 某页（首页 / 某书架）下要显示的分组：分组只有一层，直接按归属过滤
    @Override
    public List<ComicGroup> getGroupsForPage(int position) {
        List<ComicGroup> result = new ArrayList<>();
        // 搜索「所有书架」时按扁平列表展示全部漫画（分组内的漫画也要能被搜到），不显示分组卡片
        if (isSearchActive && searchAllShelves) return result;
        BookShelf shelf = getBookShelfForPage(position);
        String shelfId = (shelf != null) ? shelf.getId() : null;
        for (ComicGroup g : allGroupList) {
            if (shelfId == null) {
                if (g.getShelfId() == null) result.add(g);
            } else if (shelfId.equals(g.getShelfId())) {
                result.add(g);
            }
        }
        return result;
    }

    // 首页「最近阅读」头部：展开 / 收起状态存 ComicStorage（抽拉式，默认展开、跨重启保留）
    @Override
    public boolean isRecentHeaderCollapsed() {
        return comicStorage != null && comicStorage.loadRecentHeaderCollapsed();
    }

    @Override
    public void onRecentHeaderCollapsedChanged(boolean collapsed) {
        if (comicStorage != null) comicStorage.saveRecentHeaderCollapsed(collapsed);
        // 只影响首页 header 自身高度，不涉及书库数据 → 不刷新列表、不重扫目录
    }

    // ==================== 长按拖动（书架内排序 / 拖到分组或漫画上组合） ====================
    // 机制：拖动**不记顺序表**，而是给被拖项改写一个「排序时间」——漫画写 lastReadTime（等价于"刚读过一次"），
    //       分组写自己的手工排序键（ComicGroup.manualSortTime）。这样按当前「阅读时间」排序就会自然
    //       落在你松手的位置上（见 isDragReorderEnabled）。
    //
    // ★拖动受理与「能否改序」是两件事（2026-10-09 用户口径）：
    //   · 受理拖动（isDragSortEnabled）——**任何排序方式都受理**；
    //   · 只允许建组 / 合并（isDragReorderEnabled）——只有「阅读时间」排序下才允许换位改序。
    //   名称 / 页数是固定规则、没有可写的顺序键，所以那两种排序下拖动只能新建分组 / 移入分组 /
    //   合并分组，松手落在空白处不改动任何顺序。

    @Override
    public boolean isDragSortEnabled() {
        if (currentGroup != null) return false; // 分组弹窗页内不做拖动（它自己就是一层容器）
        if (isSearchActive) return false;        // 搜索是过滤视图，位置与真实列表对不上
        // 「是否处于长按模式」不在这里判：只能从多选（长按）态发起拖动这条，由
        // BookShelfPagerAdapter + ComicAdapter 把关（普通态的长按只进多选、不受理拖动）。
        // 这里只回答「当前这个页面受不受理拖动」——排序方式不参与这个判断。
        return true;
    }

    @Override
    public boolean isDragReorderEnabled() {
        // 「换位改序」靠改写排序时间来落地，只有按时间排序时才读这个键；
        // 名称 / 页数是固定规则，改时间键也没有意义 → 那两种排序下拖动只用于建组 / 合并。
        return currentSortType == SortType.TIME_ASC || currentSortType == SortType.TIME_DESC;
    }

    @Override
    public void onDragArm(int pagePosition) {
        // 拖动要「用长按后的样式来拖动」，所以**不退出多选模式** —— 拖动全程保持多选
        // （绿色选中底 + 批量标题栏），松手后也仍停在这个模式里，
        // 退出依旧由批量标题栏的「取消」按钮 / 返回键 / 切书架负责。
        // 早先这里还要收掉「分组长按弹出的浮层菜单」（它悬浮在列表上会挡住拖动），
        // 但多选态长按分组已改为**只升级为拖动、不弹菜单**，故此处不再需要任何收尾动作。
    }

    @Override
    public void onDragBegin(int pagePosition) {
        // 拖动区域只在当前书架内：拖动期间禁止左右翻页；下拉刷新也不能来抢手势
        if (comicViewPager != null) comicViewPager.setUserInputEnabled(false);
        if (swipeRefreshLayout != null) swipeRefreshLayout.setEnabled(false);
    }

    @Override
    public void onDragEnd(int pagePosition) {
        if (comicViewPager != null) comicViewPager.setUserInputEnabled(true);
        if (swipeRefreshLayout != null) swipeRefreshLayout.setEnabled(true);
    }

    @Override
    public boolean canCombineOn(int pagePosition, String draggedKey, String targetKey) {
        if (draggedKey == null || targetKey == null || draggedKey.equals(targetKey)) return false;
        boolean draggedIsGroup = draggedKey.startsWith(ComicAdapter.KEY_PREFIX_GROUP);
        boolean targetIsGroup = targetKey.startsWith(ComicAdapter.KEY_PREFIX_GROUP);
        // 分组只能拖到分组上（合并分组）；漫画可以拖到漫画上（新建分组）或分组上（移入分组）。
        // 「分组不能拖动到漫画上」= 这一对不允许组合，落点按普通换位置处理。
        if (draggedIsGroup) return targetIsGroup;
        return true;
    }

    @Override
    public void onDragLongPressNoMove(int pagePosition, String itemKey) {
        // 长按之后一次都没移动就松手 → 这次手势等价于「原地长按」，保持长按模式不变
        if (itemKey == null) return;
        // 漫画与分组一视同仁：多选态在本手势之前就已经是当前状态，全程原样保留，
        // 这里**什么都不要做**。
        // 早先这里还有一个「分组」分支 —— 拖起来又没移动就把长按弹出的操作菜单补回来；
        // 但多选态长按分组已改为**只升级为拖动、不弹菜单**，故该分支一并移除。
        // （也绝不能再调 onComicLongClick，那会把长按模式退掉。）
    }

    @Override
    public void onDragDrop(int pagePosition, int finalPosition, String draggedKey, String targetKey) {
        if (comicAdapter == null || draggedKey == null) return;
        if (targetKey != null) {
            handleDragCombine(finalPosition, draggedKey, targetKey);
        } else if (isDragReorderEnabled()) {
            handleDragReorder(finalPosition, draggedKey);
        } else {
            // 非「阅读时间」排序：拖动不允许改序 —— 落在空白处就什么都不做，
            // 只把拖动期间冻结的顺序交回排序规则（否则视图会停在被冻住的那一版上）。
            refreshAfterDrag();
        }
    }

    /**
     * 整批（多选）拖动松手落地：把这一批<b>连续</b>排到落点处。
     * <p>语义见 {@link BookShelfPagerAdapter.PageCallback#onDragBatchDrop}：成员彼此的先后沿用
     * 拖动前的显示顺序，整批合成一段插在落点，不再各自回到原来的位置（用户 2026-10-26 口径）。</p>
     */
    @Override
    public void onDragBatchDrop(BookShelfPagerAdapter.BatchDrop drop) {
        if (comicAdapter == null || drop == null || drop.keys.isEmpty()) return;
        if (!isDragReorderEnabled()) {
            // 名称 / 页数排序没有可写的顺序键 → 拖动不改序，整批回到原位（也只能如此）
            refreshAfterDrag();
            return;
        }
        applyBatchDropTimes(drop);
        Log.i(TAG, "整批拖动排序: " + drop.keys.size() + " 本连续排到第 " + drop.dropSlot
                + " 位, keys=" + drop.keys);
        refreshAfterDrag();
    }

    // 纯换位置：给被拖项写一个新的排序时间，让它按时间排序落在第 finalPosition 位
    private void handleDragReorder(int finalPosition, String draggedKey) {
        long newTime = computeDropSortTime(finalPosition, draggedKey,
                comicAdapter.isFavoriteAtPosition(finalPosition));
        applyDragSortTime(draggedKey, newTime);
        Log.i(TAG, "拖动排序: " + draggedKey + " → 第 " + finalPosition + " 位, 排序时间=" + newTime);
        refreshAfterDrag();
    }

    /**
     * 算出「落在第 finalPosition 格」对应的排序时间。
     * skipKey 是本次要被摆位的条目（拖动 = 被拖项本身；合并分组 = 合并后的那个分组）。
     * 收藏优先是既定规则（收藏项恒排在未收藏项之前），所以只能在同收藏状态的那一段里排位。
     *
     * <p><b>算法（用户口径：取落点「上一个」和「下一个」之间的时间）</b>：
     * <ul>
     *   <li>前后都有 → 取两者的<b>中点</b>，这才是「插在两者之间」的正确做法。</li>
     *   <li>没有上一个（落点在该段最前）→ 取「最新时间」：{@code max(now, maxTime + 1)}。</li>
     *   <li>没有下一个（落点在该段最后）→ 取「最后那个的时间」再往排序方向退一格，
     *       保证严格排在它之后（{@code minTime - 1} / {@code maxTime + 1}）。</li>
     * </ul>
     *
     * <p><b>为什么不能用「比上一名早/晚 1 秒」</b>（旧实现，2026-10-08 修真 bug）：
     * 用户报「想排到第 3 个，结果跑到第 11 个」。因为书架上常有一整段<b>完全相同</b>的排序时间
     * （典型：一批从未读过的新漫画 lastReadTime 全是 0），旧算法给被拖条目「上一名 −1s」，
     * 它就比那一整段都「新」→ 被顶到那 10 条<b>之前</b>，位置直接冲出去。
     * 中点法在两邻居时间不同时永远正确；<b>两邻居时间相同</b>时中点无效 → 见下方同值兜底。</p>
     */
    private long computeDropSortTime(int finalPosition, String skipKey, boolean favorite) {
        int count = comicAdapter.getDisplayedCount();
        final boolean asc = (currentSortType == SortType.TIME_ASC);
        long prevTime = 0L;      // 落点前一条的排序时间（「上一个」）
        boolean hasPrev = false;
        long nextTime = 0L;      // 落点后一条的排序时间（「下一个」）
        boolean hasNext = false;
        long minTime = Long.MAX_VALUE;
        long maxTime = Long.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            String key = comicAdapter.getDragKeyAt(i);
            if (key == null || key.equals(skipKey)) continue;
            if (comicAdapter.isFavoriteAtPosition(i) != favorite) continue;
            long t = comicAdapter.getSortTimeAtPosition(i);
            if (i < finalPosition) {
                prevTime = t;   // 顺序遍历，循环结束时拿到的就是紧邻落点的那一条
                hasPrev = true;
            } else if (!hasNext) {
                nextTime = t;   // 第一个排在落点之后的
                hasNext = true;
            }
            if (t < minTime) minTime = t;
            if (t > maxTime) maxTime = t;
        }
        long now = System.currentTimeMillis();
        if (hasPrev && hasNext) {
            // 落点两侧都有 → 取中点（严格落在两者之间）
            long mid = prevTime + (nextTime - prevTime) / 2;   // 这样写不会像 (a+b)/2 那样溢出
            if (prevTime != nextTime && mid != prevTime && mid != nextTime) {
                return mid;
            }
            // ⚠️ 两邻居时间**相同**（或只差 1ms，整数除法会舍到端点）：中点法在这里无效 ——
            // 给一个与它们相同的值，稳定排序只会保持被拖条目原有的相对位置（仍停在第 11 位）。
            // 解法：让紧跟在落点之后、且与 prev 同时间的那几条依次退一格，被拖条目就真落在 prev 之后第一位。
            if (prevTime == nextTime) {
                spreadEqualTimeRun(finalPosition, prevTime, skipKey, favorite, asc);
                return prevTime;
            }
            return asc ? prevTime + 1L : prevTime - 1L;   // 只差 1ms：没有可插的中间值
        }
        if (hasPrev) {
            // 没有下一个（落点在该段最后）→ 取「最后那个的时间」并往排序方向退一格
            if (asc) return (maxTime == Long.MIN_VALUE) ? now : maxTime + 1L;
            return (minTime == Long.MAX_VALUE) ? now : minTime - 1L;
        }
        // 没有上一个（落点在该段最前）→ 取「最新时间」
        if (asc) return (minTime == Long.MAX_VALUE) ? now : minTime - 1L;
        return Math.max(now, (maxTime == Long.MIN_VALUE) ? 0L : maxTime + 1L);
    }

    /**
     * 同值兜底：落点两侧时间相同（无法用中点区分）时，把「落点之后、与 baseTime 同时间」的
     * 紧邻若干条<b>依次退一格</b>（{@code baseTime-1, baseTime-2, …}），给被拖条目腾出位置。
     * <p>递减顺序正好与「时间大的在前」一致，所以这批条目彼此的相对顺序不会被破坏；
     * 被拖条目取 {@code baseTime}，稳定排序后落在它们之前 → 正是用户想放的那个位置。</p>
     * <p>遇到第一个时间不同的条目就停，改动范围被限制在真正需要让位的那一小段里。</p>
     */
    private void spreadEqualTimeRun(int finalPosition, long baseTime, String skipKey,
                                    boolean favorite, boolean asc) {
        if (comicAdapter == null) return;
        int count = comicAdapter.getDisplayedCount();
        long t = baseTime;
        for (int i = finalPosition; i < count; i++) {
            String key = comicAdapter.getDragKeyAt(i);
            if (key == null || key.equals(skipKey)) continue;
            if (comicAdapter.isFavoriteAtPosition(i) != favorite) continue;
            if (comicAdapter.getSortTimeAtPosition(i) != baseTime) break; // 只处理紧邻的同值段
            t = asc ? (t + 1L) : (t - 1L);
            applyDragSortTime(key, t);
        }
    }

    /**
     * 给整批 N 条算出一串<b>严格递增</b>的排序键，让它们连续落在落点处。
     *
     * <p><b>为什么不能直接套单条的中点法</b>：单条只需要一个落在 (prev, next) 之间的值，
     * 而这一批需要 N 个<b>互不相同</b>的值 —— 值一旦重复，稳定排序只会沿用原顺序，
     * 这一批就会散回原来的位置（正是用户报的现象）。</p>
     *
     * <p><b>做法</b>：先把时间归一到「列表方向」的键（值越大 = 在列表里越靠后，倒序时取 −t），
     * 于是不管正序倒序都变成同一道题：在 prevKey 与 nextKey 之间均分 N 个位置。</p>
     * <ul>
     *   <li>两侧都有且区间够宽（{@code gap >= n+1}）→ 均分成 {@code n+1} 段，每段取一个值；</li>
     *   <li>两侧都有但区间不够（最常见：整段从未读过的漫画时间都是 0，gap=0）→ 先把落点之后
     *       同值的那一段整体往后推 {@code n+1} 个刻度腾出位置，再逐格赋值；</li>
     *   <li>落到段首 / 段尾 → 顺着邻居往外逐格排。</li>
     * </ul>
     */
    private void applyBatchDropTimes(BookShelfPagerAdapter.BatchDrop drop) {
        final int n = drop.keys.size();
        final boolean asc = (currentSortType == SortType.TIME_ASC);
        final long prevKey = asc ? drop.prevTime : -drop.prevTime;
        final long nextKey = asc ? drop.nextTime : -drop.nextTime;
        final long[] keys = new long[n];
        if (drop.hasPrev && drop.hasNext) {
            final long gap = nextKey - prevKey;
            if (gap >= n + 1) {
                final long step = gap / (n + 1);
                for (int i = 0; i < n; i++) keys[i] = prevKey + step * (i + 1);
            } else {
                // 空间不够 → 把落点之后的同值段整体往后推，给这一批腾出连续位置
                long push = prevKey + (n + 1) - nextKey;
                pushRunAfter(drop.nextKey, drop.nextTime, push, asc);
                for (int i = 0; i < n; i++) keys[i] = prevKey + (i + 1);
            }
        } else if (drop.hasPrev) {
            // 落到该段最后：从 prev 往后逐格排
            for (int i = 0; i < n; i++) keys[i] = prevKey + (i + 1);
        } else if (drop.hasNext) {
            // 落到该段最前：从 next 往前逐格排
            for (int i = 0; i < n; i++) keys[i] = nextKey - (n - i);
        } else {
            // 整段就这一批（罕见）：按 0,1,2… 排
            for (int i = 0; i < n; i++) keys[i] = i;
        }
        for (int i = 0; i < n; i++) {
            applyDragSortTime(drop.keys.get(i), asc ? keys[i] : -keys[i]);
        }
    }

    /**
     * 把「落点之后、与 baseTime 同值」的紧邻一段整体往后再推 push 个刻度（倒序即时间 −push）。
     * <p>一整段一起平移，彼此的相对顺序不变（稳定排序沿用原顺序）；只处理紧邻的这一段，
     * 遇到第一个时间不同的条目就停 —— 改动范围被限制在真正需要让位的那一小段里，
     * 不会去重写整个书架的时间戳。</p>
     */
    private void pushRunAfter(String anchorKey, long baseTime, long push, boolean asc) {
        if (comicAdapter == null || anchorKey == null) return;
        final int start = comicAdapter.indexOfDragKey(anchorKey);
        if (start < 0) return;
        final int count = comicAdapter.getDisplayedCount();
        for (int i = start; i < count; i++) {
            final String key = comicAdapter.getDragKeyAt(i);
            if (key == null) continue;
            if (comicAdapter.getSortTimeAtPosition(i) != baseTime) break; // 只推紧邻的同值段
            applyDragSortTime(key, asc ? baseTime + push : baseTime - push);
        }
    }

    // 把排序时间写到条目上：漫画 = lastReadTime（与读过一次等价），分组 = 手工排序键（可持久化）
    private void applyDragSortTime(String key, long time) {
        if (key.startsWith(ComicAdapter.KEY_PREFIX_GROUP)) {
            ComicGroup group = findPageGroupByKey(key);
            if (group == null) return;
            group.setManualSortTime(time);
            comicStorage.updateComicGroup(group);
            forgetGroupCaches(group.getId());
        } else {
            Comic comic = findPageComicByKey(key);
            if (comic == null) return;
            comic.setLastReadTime(time);
            comicStorage.saveComic(comic);
        }
    }

    // 拖动（含取消）后的统一收尾：丢掉拖动期间的冻结顺序，按刚改过的时间重新排序
    private void refreshAfterDrag() {
        // 走到这里说明这次拖动没有确认建组（取消 / 换位 / 合并失败）→ 弹窗期留下的素材作废。
        // 截图是原生内存，不回收会一直占着。
        if (comicPagerAdapter != null) comicPagerAdapter.discardGroupLanding();
        // ★松手即合并时这一批是故意不回列表的（见 BookShelfPagerAdapter 的 keepStackHiddenOnRelease）：
        // 收尾动画期间它们不该出现。真正要显示时（建组完成 / 用户取消 / 合并进分组后的重排）
        // 一律走这里还原，后面的 refreshMixedOrder 会把这个顺序刷新出去。
        if (comicAdapter != null) comicAdapter.clearDragHiddenKeys();
        if (comicAdapter != null) comicAdapter.endDragOrder();
        sortComics(comicList, currentSortType);
        if (comicAdapter != null) comicAdapter.refreshMixedOrder();
        // lastReadTime 变了，首页「继续阅读」的顺序也要跟着更新
        refreshContinueReading();
    }

    // 松手时落在另一个条目上：漫画→漫画 新建分组；漫画→分组 移入；分组→分组 合并（选择名称）
    private void handleDragCombine(int finalPosition, String draggedKey, String targetKey) {
        boolean draggedIsGroup = draggedKey.startsWith(ComicAdapter.KEY_PREFIX_GROUP);
        boolean targetIsGroup = targetKey.startsWith(ComicAdapter.KEY_PREFIX_GROUP);
        if (draggedIsGroup && !targetIsGroup) {
            // 分组不能并入漫画（漫画不是容器）→ 落点退化为「换位」：把分组挪到这本漫画所在的位置。
            // 绝不能像以前那样 refreshAfterDrag() 直接 return —— 那会既不合并也不换位，
            // 用户看到的就是「往一个方向拖有反应、往另一个方向拖完全没反应」。
            // （正常路径下 BookShelfPagerAdapter 已在 refreshHoverState 里用 canCombineOn 把这一对
            //   过滤掉了，这里是防御性兜底，保证任何情况下都不会出现「无效果」。）
            // ★非「阅读时间」排序下不能改序：这时这一对就是「什么也不做」（拖分组到漫画上没有语义）。
            int fromPos = (comicAdapter != null) ? comicAdapter.indexOfDragKey(draggedKey) : -1;
            int toPos = (comicAdapter != null) ? comicAdapter.indexOfDragKey(targetKey) : -1;
            if (isDragReorderEnabled() && fromPos >= 0 && toPos >= 0 && fromPos != toPos) {
                comicAdapter.moveInDragOrder(fromPos, toPos);
                Log.i(TAG, "分组拖到漫画上不合并，落点退化为换位: " + draggedKey + " → 第 " + toPos + " 位");
            }
            refreshAfterDrag();
            return;
        }
        // 只解冻顺序、不刷新：位置数据后面算落点还要用
        if (comicAdapter != null) comicAdapter.endDragOrder();
        if (draggedIsGroup) {
            ComicGroup source = findPageGroupByKey(draggedKey);
            ComicGroup target = findPageGroupByKey(targetKey);
            if (source == null || target == null) {
                refreshAfterDrag();
                return;
            }
            promptMergeComicGroups(source, target, finalPosition);
            return;
        }
        Comic dragged = findPageComicByKey(draggedKey);
        if (dragged == null) {
            refreshAfterDrag();
            return;
        }
        // ★多选态「多本一起拖」：落地对象是整套选中项（被拖的那一本必在其中），
        //   否则只作用于被拖的这一本 —— 两种情况的成员列表由 dragMemberComics 统一给出。
        final List<Comic> members = dragMemberComics(draggedKey, dragged);
        if (targetIsGroup) {
            ComicGroup target = findPageGroupByKey(targetKey);
            if (target == null) {
                refreshAfterDrag();
                return;
            }
            addComicsIntoGroupByDrag(target, members);
        } else {
            Comic other = findPageComicByKey(targetKey);
            if (other == null || other == dragged) {
                refreshAfterDrag();
                return;
            }
            promptCreateGroupByDrag(members, dragged, other);
        }
    }

    /**
     * 本次拖动要一起落地的漫画。
     * <p>多选态「多本一起拖」（{@code ComicAdapter#isMultiDrag}）返回<b>整套选中项</b>
     * （被拖的那一本必在其中）；否则只返回被拖的这一本。</p>
     * <p>★必须在 {@code exitSelectionMode()} <b>之前</b>调用：退出多选会清空选择集。</p>
     */
    private List<Comic> dragMemberComics(String draggedKey, Comic dragged) {
        List<Comic> members = new ArrayList<>();
        if (comicAdapter != null && comicAdapter.isMultiDrag(draggedKey)) {
            for (Comic c : comicAdapter.getSelectedComics()) {
                if (c != null && !containsComicId(members, c.getId())) members.add(c);
            }
        }
        if (dragged != null && !containsComicId(members, dragged.getId())) members.add(dragged);
        return members;
    }

    /** 按 id 判重（Comic 未重写 equals，用引用比较在跨列表场景下不可靠）。 */
    private static boolean containsComicId(List<Comic> list, String id) {
        if (list == null) return false;
        for (Comic c : list) {
            if (c != null && c.getId() != null && c.getId().equals(id)) return true;
        }
        return false;
    }

    // 拖动建组时的默认分组名。
    // ★只剥「白名单后缀」而不是「最后一个点之后」：漫画名里带点的太常见
    //   （「Vol.1 第01-10话」「1.5 特别篇」），按最后一个点截断会削掉大半个名字。
    private static final String[] COMIC_NAME_STRIP_EXT = {
            ".cbz", ".cbr", ".cb7", ".zip", ".rar", ".7z",
            ".pdf", ".epub", ".mobi", ".azw", ".azw3", ".txt"};

    /**
     * 拖动建组的默认名：优先用条目卡片上显示的标题（标题默认就是文件名 / 文件夹名，
     * 用户改过名就跟着改后的走），标题以常见压缩包 / 电子书后缀结尾时去掉后缀
     * （「火影忍者.cbz」→「火影忍者」）；标题为空时回落到路径里的文件名。
     */
    private static String defaultGroupNameFrom(String title, String path) {
        String name = (title != null) ? title.trim() : "";
        if (name.isEmpty() && path != null) {
            String fileName = new File(path).getName();
            name = (fileName != null) ? fileName.trim() : "";
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String ext : COMIC_NAME_STRIP_EXT) {
            if (lower.endsWith(ext) && name.length() > ext.length()) {
                return name.substring(0, name.length() - ext.length()).trim();
            }
        }
        return name;
    }

    // 漫画拖到漫画上 → 新建分组（名字可改）
    // ★默认名取「被拖的那一本」的名称，不再是空串：用户大多直接回车，
    //   默认值必须是他一眼认得出的那本漫画的名字。
    // ★多选「多本一起拖」时 draggedComics 是整套选中项，anchor 是手指下面那一本（默认名取它）。
    private void promptCreateGroupByDrag(List<Comic> draggedComics, Comic anchor, Comic other) {
        String defName = (anchor != null) ? defaultGroupNameFrom(anchor.getTitle(), anchor.getPath()) : "";
        AlertDialog dlg = GlassDialogs.input(this, isDarkMode(), "新建分组", "请输入分组名称",
                defName,
                "确定", (name) -> {
                    if (name == null || name.isEmpty()) {
                        FileUtils.makeText(this, "分组名称不能为空");
                        refreshAfterDrag(); // 没建组：把冻结的拖动顺序交回排序规则
                        return;
                    }
                    createComicGroupByDrag(name, draggedComics, other);
                }, "取消", () -> refreshAfterDrag());
        // ★返回键 / 点弹窗外关掉时「取消」回调不会走，而这批漫画在合并收尾期间是**故意隐藏**的
        // （见 BookShelfPagerAdapter 的 keepStackHiddenOnRelease）—— 不还原就会一直不显示。
        if (dlg != null) dlg.setOnCancelListener(d -> refreshAfterDrag());
    }

    /**
     * 「移动 → 移动到分组」抽屉里的「新建分组（用所选 N 本）」入口。
     *
     * <p>与「把一本拖到另一本上建组」共用 {@link #createComicGroupByDrag}，差别只是没有落点那本
     * （other 传 null），成员就是整批选中项；分组归属仍跟随当前书架（首页 = shelfId null，
     * 与分组抽屉列出的范围一致）。</p>
     *
     * <p>默认名取所选第一本的名称（去掉扩展名）—— 用户多数直接回车，默认值要一眼认得出。</p>
     */
    private void promptCreateGroupForSelection(final List<Comic> comics) {
        if (comics == null || comics.isEmpty()) {
            FileUtils.makeText(this, "请先选择漫画");
            return;
        }
        Comic first = comics.get(0);
        String defName = (first != null)
                ? defaultGroupNameFrom(first.getTitle(), first.getPath()) : "";
        GlassDialogs.input(this, isDarkMode(), "新建分组（用所选 " + comics.size() + " 本）",
                "请输入分组名称", defName,
                "确定", (name) -> {
                    if (name == null || name.isEmpty()) {
                        FileUtils.makeText(this, "分组名称不能为空");
                        return;
                    }
                    createComicGroupByDrag(name, comics, null);
                }, "取消", null);
    }

    // 用拖到一起的两本漫画建分组（归属跟随当前书架），建完两本都不再以单本形式出现在书架上
    private void createComicGroupByDrag(String name, List<Comic> draggedComics, Comic other) {
        // 这些漫画都不再以单本形式出现在书架上，且紧接着会整表重载（Comic 对象会重建，
        // 而选中集是按引用持有的）：先退出多选，免得批量按钮栏停在一个
        // 「选中了已消失条目」的假状态上。
        if (comicAdapter != null && comicAdapter.isSelectionMode()) exitSelectionMode();
        String shelfId = (selectedBookShelf != null) ? selectedBookShelf.getId() : null;
        ComicGroup group = new ComicGroup(name, shelfId);
        List<Comic> members = new ArrayList<>();
        if (draggedComics != null) members.addAll(draggedComics);
        // 落点那本也算成员（多选整批拖动时它可能已经在 draggedComics 里，按 id 去重）
        if (other != null && !containsComicId(members, other.getId())) members.add(other);
        if (members.isEmpty()) {
            refreshAfterDrag();
            return;
        }
        for (Comic c : members) {
            group.addComicId(c.getId());
            // 归属对齐：分组挂在某书架下时，组内漫画的 shelfId 必须一致，否则退出分组后会落到首页
            if (shelfId != null && !shelfId.equals(c.getShelfId())) {
                c.setShelfId(shelfId);
                comicStorage.saveComic(c);
            }
        }
        // ★刻意【不】写 manualSortTime=now：分组的排序键 getSortTime() =
        //   max(组内成员最后阅读时间, 建组时间)，建组时成员时间≈此刻，
        //   天然排在最前；写死一个 now 只会把分组永久钉在建组那一刻，
        //   之后组内漫画读了整组名次也不动（与电子书侧 EbookGroup#getSortTime 同一口径）。
        comicStorage.addComicGroup(group);
        // 立刻从当前页扁平列表里摘掉这些漫画，不必等后台重载才消失
        if (comicList != null) {
            for (Comic c : members) comicList.remove(c);
        }
        // ★合并收尾期间这批是被「故意隐藏」的（见 BookShelfPagerAdapter#keepStackHiddenOnRelease），
        // 这里必须先还原再刷 —— 只 rebuild 不 notify，随后 refreshMixedOrder 一次刷出去，
        // 既不会闪回原位，也不会把这批的键永久留在隐藏集里（否则它们以后被移出分组时会不可见）。
        if (comicAdapter != null) comicAdapter.clearDragHiddenKeys();
        if (comicAdapter != null) comicAdapter.refreshMixedOrder();
        // ★确认之后要有「收进分组」的动画（用户口径：和拖进已有分组一样），
        // 而不是弹窗期保留的空位被填、分组卡凭空出现。素材来自弹窗期间存下的截图 + 那块空位。
        if (comicPagerAdapter != null) {
            comicPagerAdapter.playGroupLanding(ComicAdapter.KEY_PREFIX_GROUP + group.getId());
        }
        FileUtils.makeText(this, "已创建分组: " + name + "（" + members.size() + " 本）");
        Log.i(TAG, "拖动建组: " + name + " ← " + members.size() + " 本");
        loadBookShelves();
        new Handler(Looper.getMainLooper()).postDelayed(() -> loadComicsAfterDataChange(), 100);
    }

    // 漫画拖到分组上 → 移入该分组（与批量「加入已有分组」同一套归属对齐规则）
    // ★支持多本一起拖入（多选态「多本一起拖」时 comics 是整套选中项）：
    //   只在组内没有时才加，避免重复；结果提示按实际本数分流。
    private void addComicsIntoGroupByDrag(ComicGroup group, List<Comic> comics) {
        if (group == null || comics == null || comics.isEmpty()) return;
        // 这些漫画从扁平列表消失且随后整表重载（选中集按引用持有会失效）：先退出多选
        if (comicAdapter != null && comicAdapter.isSelectionMode()) exitSelectionMode();
        int added = 0;
        for (Comic c : comics) {
            if (c == null || group.containsComic(c.getId())) continue;   // 已在组内不重复加
            group.addComicId(c.getId());
            if (group.getShelfId() != null && !group.getShelfId().equals(c.getShelfId())) {
                c.setShelfId(group.getShelfId());
                comicStorage.saveComic(c);
            }
            added++;
        }
        comicStorage.updateComicGroup(group);
        forgetGroupCaches(group.getId());
        if (comicList != null) {
            for (Comic c : comics) comicList.remove(c);
        }
        // ★同 createComicGroupByDrag：先还原「合并收尾期间故意隐藏」的这批，再统一刷
        if (comicAdapter != null) comicAdapter.clearDragHiddenKeys();
        if (comicAdapter != null) comicAdapter.refreshMixedOrder();
        FileUtils.makeText(this, (comics.size() <= 1)
                ? ("已移入「" + group.getName() + "」（共 " + group.getComicCount() + " 本）")
                : ("已将 " + comics.size() + " 本移入「" + group.getName() + "」（共 " + group.getComicCount() + " 本）"));
        Log.i(TAG, "拖入分组: " + group.getName() + " 新增 " + added + " 本（本次拖入 " + comics.size() + " 本）");
        loadBookShelves();
        new Handler(Looper.getMainLooper()).postDelayed(() -> loadComicsAfterDataChange(), 100);
    }

    // 分组拖到分组上 → 合并成一个分组，名称由用户在这两个名字里选
    private void promptMergeComicGroups(ComicGroup source, ComicGroup target, int finalPosition) {
        String[] names = {target.getName(), source.getName()};
        AlertDialog dlg = GlassDialogs.singleChoice(this, isDarkMode(), "合并分组：用哪个名称？", names, 0,
                (which) -> mergeComicGroups(source, target,
                        (which == 0) ? target.getName() : source.getName(), finalPosition),
                "取消", () -> refreshAfterDrag());
        // ★返回键 / 点弹窗外关掉时也要还原「合并收尾期间故意隐藏」的那几张（原因同
        // promptCreateGroupByDrag）
        if (dlg != null) dlg.setOnCancelListener(d -> refreshAfterDrag());
    }

    private void mergeComicGroups(ComicGroup source, ComicGroup target, String name, int finalPosition) {
        if (source == null || target == null) {
            refreshAfterDrag();
            return;
        }
        // 合并后整表重载（Comic 对象会重建，选中集按引用持有会失效）：先退出多选
        if (comicAdapter != null && comicAdapter.isSelectionMode()) exitSelectionMode();
        // 合并后的分组留在你拖到的位置上：与普通拖动同一套算法（跳过合并后的这个分组自己）
        long newTime = computeDropSortTime(finalPosition,
                ComicAdapter.KEY_PREFIX_GROUP + target.getId(), target.isFavorite());
        target.setName(name);
        for (String comicId : new ArrayList<>(source.getComicIds())) {
            target.addComicId(comicId); // addComicId 内部已去重
        }
        target.setManualSortTime(newTime);
        comicStorage.updateComicGroup(target);
        comicStorage.deleteComicGroup(source.getId());
        forgetGroupCaches(target.getId());
        forgetGroupCaches(source.getId());
        FileUtils.makeText(this, "已合并为「" + name + "」（共 " + target.getComicCount() + " 本）");
        Log.i(TAG, "合并分组: " + source.getName() + " → " + name
                + ", 共 " + target.getComicCount() + " 本, 排序时间=" + newTime);
        loadBookShelves();
        new Handler(Looper.getMainLooper()).postDelayed(() -> loadComicsAfterDataChange(), 100);
    }

    // 拖动键 → 当前页条目。**只在本页内存列表里找**：拖动的一定是当前页显示着的条目，
    // 若去找存储会拿到另一个实例，改了时间也影响不到列表里那份（拖动会"看起来没生效"）。
    private Comic findPageComicByKey(String key) {
        if (key == null || !key.startsWith(ComicAdapter.KEY_PREFIX_COMIC) || comicList == null) return null;
        String comicId = key.substring(ComicAdapter.KEY_PREFIX_COMIC.length());
        for (Comic c : comicList) {
            if (c != null && comicId.equals(c.getId())) return c;
        }
        return null;
    }

    private ComicGroup findPageGroupByKey(String key) {
        if (key == null || !key.startsWith(ComicAdapter.KEY_PREFIX_GROUP)) return null;
        String groupId = key.substring(ComicAdapter.KEY_PREFIX_GROUP.length());
        for (ComicGroup g : allGroupList) {
            if (g != null && groupId.equals(g.getId())) return g;
        }
        return comicStorage.findComicGroup(groupId);
    }

    // 分组成员变了 → 该分组的封面拼贴 / 排序派生键 / 组内列表缓存全部作废，等后台重算
    private void forgetGroupCaches(String groupId) {
        if (groupId == null) return;
        // 封面路径缓存按「分组id → (漫画id → 封面路径)」分层，失效时整组移除即可
        groupCoverPathCache.remove(groupId);
        groupStatsCache.remove(groupId);
        groupComicCache.remove(groupId);
        groupComicSignatureCache.remove(groupId);
    }

    @Override
    public int getColumnCount() {
        return calculateOptimalColumnCount();
    }

    // 当前漫画排序方式（分组被当成一本漫画，按同一规则参与混排，见 ComicAdapter.rebuildOrder）
    @Override
    public int getSortType() {
        return currentSortType.ordinal();
    }

    @Override
    public boolean isListMode() {
        return comicStorage != null && comicStorage.loadGridViewSize() == 3;
    }

    @Override
    public int getSpacing() {
        return getResources().getDimensionPixelSize(R.dimen.comic_item_spacing);
    }

    /** 网格行间距（与列间距是两个独立 dimens：列 comic_item_spacing / 行 comic_row_spacing） */
    @Override
    public int getRowSpacing() {
        return getResources().getDimensionPixelSize(R.dimen.comic_row_spacing);
    }

    /** 网格外侧边距（与列间距分开配置：列间距 comic_item_spacing / 外侧 comic_grid_edge） */
    @Override
    public int getGridEdge() {
        return getResources().getDimensionPixelSize(R.dimen.comic_grid_edge);
    }

    @Override
    public boolean isDarkMode() {
        return comicStorage != null && comicStorage.loadDarkModeSetting();
    }

    @Override
    public int getBlurLevel() {
        return comicStorage != null ? comicStorage.loadBlurLevel() : 0;
    }

    @Override
    public void onPageSelected(int position) {
        handlePageSelected(position);
    }

    @Override
    public void onComicClick(Comic comic) {
        // 分组弹窗页打开时，点击的是组内漫画：相邻漫画取组内全部漫画，来源归属取分组所属书架
        if (currentGroup != null) {
            openComic(comic, groupComicList, currentGroup.getShelfId());
            return;
        }
        // 普通漫画网格：以当前页漫画列表作为相邻漫画（供边界翻页打开上下章）
        // 来源书架 = 当前选中的书架（首页时为 null）
        String shelfId = (selectedBookShelf != null) ? selectedBookShelf.getId() : null;
        openComic(comic, comicList, shelfId);
    }

    // 打开阅读界面。siblings 为相邻漫画列表（用于边界翻页提示打开上下章），可为 null。
    // sourceShelfId 为进入阅读器时所属的原始书架（可为 null，表示首页全部漫画），用于返回后定位。
    private void openComic(Comic comic, List<Comic> siblings, String sourceShelfId) {
        // 打开阅读器前保存当前页滚动状态，确保返回后能恢复
        saveCurrentLayoutState();
        Intent intent = new Intent(this, ReaderActivity.class);
        intent.putExtra(ReaderActivity.EXTRA_COMIC_PATH, comic.getPath());
        intent.putExtra(ReaderActivity.EXTRA_SOURCE_SHELF_ID, sourceShelfId);
        // 记录返回上下文（来源书架 + 当前漫画），供返回主界面后定位
        isInReader = true;
        comicStorage.saveReturnContext(sourceShelfId, comic.getPath());
        // 按名称正序收集相邻漫画路径，供"边界翻页提示打开上下章"使用
        if (siblings != null && !siblings.isEmpty()) {
            java.util.ArrayList<String> siblingPaths = new java.util.ArrayList<>();
            java.util.List<Comic> sorted = new java.util.ArrayList<>(siblings);
            sorted.sort(java.util.Comparator.comparing(Comic::getTitle, NATURAL_NAME_COMPARATOR));
            for (Comic c : sorted) {
                siblingPaths.add(c.getPath());
            }
            intent.putStringArrayListExtra(ReaderActivity.EXTRA_SIBLING_COMIC_PATHS, siblingPaths);
        }
        startActivity(intent);
    }

    // 打开「我的收藏」列表：按收藏时间倒序，显示漫画名/页码/收藏时间；点击跳转，长按取消收藏
    private void showFavoritesDialog() {
        boolean dark = isDarkMode();
        List<PageFavorite> favorites = comicStorage.getAllPageFavorites();
        // 正文：复用 dialog_favorites 布局（空提示 + 限高 ListView），由统一玻璃外壳包裹。
        // 用按昼夜切换的 ContextThemeWrapper inflate，使 ListView 的 ?attr/scrollbarThumb
        // 解析到对应 drawable（浅色玻璃=黑色滑块、深色玻璃=白色滑块）。
        android.view.ContextThemeWrapper themedCtx = new android.view.ContextThemeWrapper(this,
                dark ? R.style.ThemeOverlay_App_FavDialog_Dark : R.style.ThemeOverlay_App_FavDialog_Light);
        View body = LayoutInflater.from(themedCtx).inflate(R.layout.dialog_favorites, null);
        ListView listView = body.findViewById(R.id.favorites_list);
        TextView emptyView = body.findViewById(R.id.favorites_empty);

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        ArrayAdapter<PageFavorite> adapter = new ArrayAdapter<PageFavorite>(
                this, R.layout.item_page_favorite, R.id.fav_main, favorites) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                PageFavorite f = getItem(position);
                if (f != null) {
                    TextView main = v.findViewById(R.id.fav_main);
                    TextView sub = v.findViewById(R.id.fav_sub);
                    // 第一行：书架名 · 文件名（书架名缺失时回退「首页」）
                    String shelf = (f.shelfName == null || f.shelfName.isEmpty()) ? "首页" : f.shelfName;
                    main.setText(getString(R.string.favorite_page_label, shelf, f.comicName));
                    // 文字色随昼夜，保证在玻璃背景上清晰
                    main.setTextColor(dark ? 0xE6FFFFFF : 0xFF1C1B1F);
                    // 第二行：第几页 · 收藏时间
                    sub.setText(getString(R.string.favorite_line2_label, f.pageIndex + 1, sdf.format(new Date(f.favoriteTime))));
                    sub.setTextColor(dark ? 0x9EFFFFFF : 0xFF888888);
                }
                return v;
            }
        };
        listView.setAdapter(adapter);
        listView.setEmptyView(emptyView);
        // 空状态文字色与分割线色随昼夜：保证在玻璃背景上清晰
        emptyView.setTextColor(dark ? 0x9EFFFFFF : 0xFF666666);
        listView.setDivider(new ColorDrawable(dark ? 0x33FFFFFF : 0x1A000000));

        AlertDialog dialog = GlassDialogs.show(this, dark, getString(R.string.favorites_title), body,
                getString(R.string.confirm), null, null, null);

        listView.setOnItemClickListener((parent, v, position, id) -> {
            PageFavorite f = (PageFavorite) parent.getItemAtPosition(position);
            if (f == null) return;
            dialog.dismiss();
            Intent intent = new Intent(MainActivity.this, ReaderActivity.class);
            intent.putExtra(ReaderActivity.EXTRA_COMIC_PATH, f.pagePath);
            intent.putExtra(ReaderActivity.EXTRA_START_PAGE, f.pageIndex);
            startActivity(intent);
        });

        listView.setOnItemLongClickListener((parent, v, position, id) -> {
            PageFavorite f = (PageFavorite) parent.getItemAtPosition(position);
            if (f == null) return true;
            // 取消收藏确认：统一玻璃弹窗 + 统一蓝/灰按钮
            GlassDialogs.message(MainActivity.this, isDarkMode(), getString(R.string.favorites_title),
                    getString(R.string.favorite_remove_confirm),
                    getString(R.string.confirm), () -> {
                        comicStorage.removePageFavorite(f.pagePath, f.pageIndex);
                        adapter.remove(f);
                    },
                    getString(R.string.cancel), null);
            return true;
        });
    }

    // 刷新首页「最近阅读」数据，推送给 ViewPager2 首页头部
    // 数量 = 当前视图列数 + 5：小(4列)=9 / 中(3列)=8 / 大(2列)=7 / 列表(按3列算)=8
    private void refreshContinueReading() {
        if (comicPagerAdapter == null) return;
        List<Comic> list = comicStorage.getContinueReadingList(getColumnCount() + 5, this);
        Log.i(TAG, "refreshContinueReading -> 获取到最近阅读 " + list.size() + " 条");
        boolean needRebind = comicPagerAdapter.setContinueReadingList(list);
        // 若头部视图引用已失效（holder 被回收），强制重绑首页以恢复续读区域
        if (needRebind) {
            Log.i(TAG, "refreshContinueReading -> 头部引用失效，notifyItemChanged(0) 重绑首页");
            comicPagerAdapter.notifyItemChanged(0);
        }
    }

    // 首页「继续阅读」卡片点击：以漫画所属原始书架的漫画列表作为相邻漫画，
    // 使边界翻页能在原书架内上下章切换；来源书架 = 该漫画的 shelfId（可能为 null）。
    @Override
    public void onContinueReadingClick(Comic comic) {
        List<Comic> siblings = buildContinueReadingSiblings(comic);
        openComic(comic, siblings, comic.getShelfId());
    }

    // 为「最近阅读」入口构造相邻漫画列表：优先取漫画所属书架的全部漫画，
    // 使边界翻页在原书架内上下章切换；若不在书架则用全部漫画（与首页进入一致）。
    private List<Comic> buildContinueReadingSiblings(Comic comic) {
        String shelfId = comic.getShelfId();
        if (shelfId != null) {
            List<Comic> inShelf = comicStorage.getShelfComics(shelfId, this);
            if (!inShelf.isEmpty()) return inShelf;
        }
        // 不在书架或书架为空：用全部漫画（首页进入场景）
        return comicStorage.loadAllComics();
    }

    @Override
    public void onComicLongClick(Comic comic) {
        // 分组弹窗页内：与书架完全一致 —— 普通态长按只进入多选（底栏出现在分组面板底部），
        // 已在多选态再长按一次则退出多选。不再直接弹「移出分组 / 删除」玻璃菜单
        //（那两个动作现在是底栏里的「移动 / 删除」按钮，可批量）。
        if (currentGroup != null) {
            if (groupAdapter != null && groupAdapter.isSelectionMode()) {
                exitGroupSelectionMode();
            } else {
                enterGroupSelectionMode(ComicAdapter.KEY_PREFIX_COMIC + comic.getId(), comic.getTitle());
            }
            return;
        }
        if (comicAdapter != null && comicAdapter.isSelectionMode()) {
            exitSelectionMode();
        } else {
            enterSelectionMode(comic);
        }
    }

    @Override
    public void onFavoriteClick(Comic comic) {
        boolean newFavoriteStatus = !comic.isFavorite();
        comic.setFavorite(newFavoriteStatus);
        Log.i(TAG, "切换漫画收藏状态 - 标题: " + comic.getTitle() + ", 新状态: " + newFavoriteStatus);
        if (newFavoriteStatus) {
            FileUtils.makeText(this, "已收藏");
        } else {
            FileUtils.makeText(this, "已取消收藏");
        }
        comicStorage.saveFavoriteStatus(comic.getPath(), newFavoriteStatus);
        comicStorage.saveComic(comic);
        sortComics(currentSortType); // 内部会刷新适配器（分组与漫画一起重排）
        // 分组弹窗页可能正开着（同一本漫画也可能在组内）：收藏会改变排序（收藏优先），
        // 必须 refreshMixedOrder 重算下标映射，只 notify 的话顺序不会变。
        if (groupAdapter != null) {
            groupAdapter.refreshMixedOrder();
        }
    }

    @Override
    public void onSelectionChanged(int selectedCount) {
        String title = "已选择 " + selectedCount + " 项";
        batchToolbar.setTitle(title);
        moveButton.setEnabled(selectedCount > 0);
        deleteButton.setEnabled(selectedCount > 0);
    }

    @Override
    public void onPageRefresh(int position) {
        Log.i(TAG, "用户触发下拉刷新，重新加载当前书架漫画");
        FileUtils.makeText(this, "正在刷新...");
        if (isLoading) {
            Log.i(TAG, "正在加载中，取消重复的下拉刷新");
            stopRefresh(position);
            FileUtils.makeText(this, "正在加载中，请稍候");
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                if (refreshHandler != null) {
                    refreshHandler.removeCallbacksAndMessages(null);
                }
                // ★必须走「数据已改动」这条路：loadComics 会命中页面内容缓存（数据版本没变的
                //   时候它直接复用上次的结果），下拉刷新就变成了空操作。这里先把版本抬起来、
                //   作废缓存，再真正读一遍盘 —— 用户手动下拉要的正是「重新读一遍」。
                loadComicsAfterDataChange();
                refreshHandler = new Handler(Looper.getMainLooper());
                refreshHandler.postDelayed(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        // 停止【触发刷新的那一页】的 spinner（取当前绑定的布局，避免全局引用过期）
                        stopRefresh(position);
                        String refreshMessage = "刷新完成";
                        if (selectedBookShelf != null) {
                            refreshMessage += " - " + selectedBookShelf.getName();
                        }
                        FileUtils.makeText(this, refreshMessage);
                    }
                }, 500);
            } catch (Exception e) {
                Log.i(TAG, "下拉刷新时发生错误: " + e.getMessage());
                if (!isFinishing() && !isDestroyed()) {
                    stopRefresh(position);
                    FileUtils.makeText(this, "刷新失败，请重试");
                }
            }
        }, 300);
    }

    /**
     * 停止指定页的下拉刷新动画。
     * 关键：Spinner 由「该页当前绑定的 SwipeRefreshLayout」展示，
     * 必须停在这个实例上，不能用可能过期/为 null 的全局字段 swipeRefreshLayout。
     */
    private void stopRefresh(int position) {
        SwipeRefreshLayout target = null;
        if (comicPagerAdapter != null) {
            BookShelfPagerAdapter.PageData data = comicPagerAdapter.getPageData(position);
            if (data != null) {
                target = data.swipeRefreshLayout;
            }
        }
        if (target == null) {
            target = swipeRefreshLayout; // 兜底：仍用全局引用
        }
        if (target != null) {
            target.setRefreshing(false);
        }
    }

    @Override
    public void onPageScrolled(float scrollRatio) {
        updateScrollbarThumbPosition(scrollRatio);
    }

    @Override
    public void onPageScrollStateChanged(int state) {
        if (scrollbarContainer == null) return;
        if (state == RecyclerView.SCROLL_STATE_DRAGGING) {
            // 用户正在拖动，立即显示滚动条
            scrollbarHideHandler.removeCallbacks(scrollbarHideRunnable);
            scrollbarContainer.setVisibility(View.VISIBLE);
        } else if (state == RecyclerView.SCROLL_STATE_IDLE) {
            // 停止滚动，3秒后隐藏
            scrollbarHideHandler.removeCallbacks(scrollbarHideRunnable);
            scrollbarHideHandler.postDelayed(scrollbarHideRunnable, 3000);
        }
        // SCROLL_STATE_SETTLING（惯性滑动中）保持当前显示状态
    }

    @Override
    protected void onDestroy() {
        // 后台任务池随 Activity 释放：正在跑的那一批会跑完再退出（数据已落盘不会丢），
        // 但不再接受新任务，避免 Activity 销毁后还挂着一个闲置线程。
        comicIoExecutor.shutdown();
        prefetchHandler.removeCallbacksAndMessages(null);
        if (prefetchExecutor != null) prefetchExecutor.shutdown();
        // 浏览模式扫描器（后台单线程 + 主线程 Handler）：不关掉会在 Activity 销毁后继续挂着
        if (browseScanner != null) browseScanner.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onStart() {
        super.onStart();
        // ★浏览模式：书库数据与浏览无关 —— 从阅读器返回只重扫当前目录（在 onResume 里），
        //   不做任何书架重载，既省一次整库读盘，也保证「不刷新书库」这条产品口径。
        if (browseMode) return;
        // 从其他 Activity 返回时重新加载数据（如阅读页返回后需要刷新进度）
        if (dataInitialized && checkStoragePermission()) {
            // ★书架排序键 = 「书架里最近一次阅读的时间」，由 sortBookShelves 现场折算
            //   （读存储里每本漫画的 lastReadTime，不依赖任何「最近点开过书架」的时间戳），
            //   所以这里不必再为「刚读过哪个书架」单独打点 —— 加载完自动就是新顺序。
            //   注意 loadBookShelves() 内部会重排书架列表并重建各分页，tab 与 ViewPager 页
            //   的顺序由它一次性对齐，别在它之后再单独重排书架。
            loadBookShelves();
            // 从阅读器返回且需要跳转到具体书架时，跳过首页 loadComics：
            // 避免它与 handleReaderReturn 触发的该书架 loadComics 竞争全局 isLoading 锁，
            // 导致书架列表不刷新（普通切书架无此竞争，照常加载首页）。
            String returnShelfId = comicStorage.loadReturnShelfId();
            boolean jumpingToShelf = returnShelfId != null && findBookShelfPosition(returnShelfId) >= 0;
            // ★内容已是当前数据版本就不必再读一遍盘：回前台 / 切页不再触发整库重解析。
            //   阅读进度变化由 handleReaderReturn 处理（它会就地更新进度、必要时 markComicDataChanged）。
            if (!jumpingToShelf && comicList != null && !isPageContentFresh(currentPageData())) {
                loadComics();
            }
        }
    }

    // 顶部按钮栏的滑动提示：内容可横向滚动时，未停最左端显示向左箭头、未滚到最右端显示向右箭头
    // ★两端都要判（此前只有右端）：按钮变多后左侧会滚出按钮而没有任何提示，用户不知道还能往回滑
    private void updateToolbarScrollHint() {
        if (toolbarScrollHint == null && toolbarScrollHintLeft == null) return;
        if (toolbarActions == null || toolbarActions.getVisibility() != View.VISIBLE
                || !(toolbarActions instanceof android.widget.HorizontalScrollView)) {
            hideToolbarScrollHints();
            return;
        }
        android.widget.HorizontalScrollView hsv = (android.widget.HorizontalScrollView) toolbarActions;
        View child = hsv.getChildAt(0);
        if (child == null) {
            hideToolbarScrollHints();
            return;
        }
        int contentW = child.getWidth();
        int viewW = hsv.getWidth();
        int maxScroll = Math.max(0, contentW - viewW);
        boolean canScroll = maxScroll > 4;
        int scrollX = hsv.getScrollX();
        boolean atStart = scrollX <= 4;
        boolean atEnd = scrollX >= maxScroll - 4;
        if (toolbarScrollHint != null) {
            toolbarScrollHint.setVisibility(canScroll && !atEnd ? View.VISIBLE : View.GONE);
        }
        if (toolbarScrollHintLeft != null) {
            toolbarScrollHintLeft.setVisibility(canScroll && !atStart ? View.VISIBLE : View.GONE);
        }
    }

    // 两枚提示箭头一起收起（搜索框展开 / 按钮栏隐藏时用）
    private void hideToolbarScrollHints() {
        if (toolbarScrollHint != null) toolbarScrollHint.setVisibility(View.GONE);
        if (toolbarScrollHintLeft != null) toolbarScrollHintLeft.setVisibility(View.GONE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 重新应用夜间模式设置
        boolean isDarkMode = comicStorage.loadDarkModeSetting();
        applyDarkMode(isDarkMode);

        // ★浏览模式：只刷新自己的配色，并在「从阅读器返回」时静默重扫当前目录
        //   （更新封面 / 条目），然后**直接 return** —— 后面的 setupScrollbar /
        //   refreshContinueReading / handleReaderReturn 全是书库逻辑，浏览态一律不该跑。
        if (isBrowseActive()) {
            refreshBrowseTheme();
            if (browseReturnPending) {
                browseReturnPending = false;
                File dir = currentBrowseDir();
                if (dir != null) scanBrowseDir(dir);
            }
            return;
        }

        // 每次 onResume 都重新设置滚动条，确保 comicRecyclerView 已初始化
        setupScrollbar();

        // ★分组浮层里的滚动条与书架这条共用同一份左右偏好（见 OverlayScrollbar.SidePrefs）：
        //   电子书侧的分组浮层改了它，这里重新对齐一次，否则要等下次冷启动才生效。
        scrollbarOnRight = comicStorage.loadScrollbarOnRight();
        applyScrollbarSide();

        // 按漫画区高度重算竖向滚动条长度（80% 居中）
        updateScrollbarHeight();

        // 刷新「继续阅读」区域（阅读进度/时间可能已变化）
        refreshContinueReading();

        // 首次初始化
        if (!dataInitialized && checkStoragePermission()) {
            if (!isViewPagerInitialized) {
                isViewPagerInitialized = true;
                loadBookShelves();
                restorePagerPosition();
            }
            dataInitialized = true;
        }

        // 从阅读器返回：根据进入时所属原始书架定位到该漫画。
        // 若是从「分组弹窗页」里点开的阅读页，弹窗仍盖在书架上，只需刷新组内进度，
        // 不能再去切换书架页（否则书架会在弹窗下面跟着翻页）。
        if (isInReader) {
            isInReader = false;
            if (currentGroup != null) {
                // ★从「分组弹窗页」里点开阅读页、读完返回：分组仍盖在书架上，不能走 handleReaderReturn()
                //   （它会切换书架页，书架会在弹窗下面跟着翻页）。但分组的排序键**只有那条链路会更新**
                //   —— bumpGroupStatsForComic 在全工程唯一的调用点就在 handleReaderReturn 内 ——
                //   所以这里必须自己补一次，否则「在分组里读完一本，书架上这个分组的名次永远不动」。
                String comicPath = comicStorage.loadReturnComicPath();
                comicStorage.clearReturnContext();
                if (comicPath != null) {
                    Comic fresh = comicStorage.createComicFromPath(comicPath, this);
                    if (fresh != null) {
                        bumpGroupStatsForComic(fresh);
                        // 分组排序键已变：让书架上已绑定的各页按新键重算混排顺序，
                        // 这样收起分组回到书架时名次立刻就是最新的（无需再手动下拉刷新）。
                        reorderGroupCardsOnAllPages();
                    }
                }
            } else {
                handleReaderReturn();
            }
        }

        // 分组弹窗页开着（从阅读页/设置页返回、切昼夜等）：重刷组内漫画与顶部信息，
        // 组内漫画可能已被移出分组或删除，分组名也可能被改过。
        if (currentGroup != null) {
            refreshGroupOverlay();
        }

        // 后台批量添加 / 删除还在跑（本页可能被重建过）：把底部胶囊按原文字恢复出来，
        // 让用户知道「刚才那批还在处理，而界面是可以照常操作的」。
        if (isComicBusy() && comicBusyShownText != null) showComicBusy(comicBusyShownText);

        // 重新评估顶部按钮栏的滑动提示（此时布局尺寸已确定）
        if (toolbarActions != null) toolbarActions.post(this::updateToolbarScrollHint);
    }

    // 从阅读器返回后，切换到漫画所属的原始书架（若当前不在），并滚动定位到该漫画
    private void handleReaderReturn() {
        String shelfId = comicStorage.loadReturnShelfId();
        String comicPath = comicStorage.loadReturnComicPath();
        comicStorage.clearReturnContext();
        if (comicPath == null || comicViewPager == null || comicPagerAdapter == null) return;
        int targetPos;
        if (shelfId != null) {
            int shelfPos = findBookShelfPosition(shelfId);
            if (shelfPos < 0) return; // 书架已删除，无法定位
            targetPos = shelfPos + 1; // +1：page 0 为首页
        } else {
            targetPos = 0; // 首页（全部漫画）
        }
        int currentPos = comicViewPager.getCurrentItem();
        final boolean switched = targetPos != currentPos;
        if (switched) {
            // 标记待滚动定位，待 handlePageSelected 切到目标页后执行
            pendingReturnScrollPath = comicPath;
            comicViewPager.setCurrentItem(targetPos, false);
        }
        // 页面完全绑定后，强制刷新目标书架列表并定位到该漫画。
        // 双保险：即使 handlePageSelected 在页面绑定前被触发、把全局引用指向了错误的页，
        // 这里也会把全局引用重设到目标页 PageData 后重新加载，确保书架列表正确刷新。
        if (comicViewPager != null) {
            final int finalTarget = targetPos;
            comicViewPager.post(() -> {
                BookShelfPagerAdapter.PageData d = comicPagerAdapter.getPageData(finalTarget);
                if (d == null) return;
                // 重设全局引用到目标页，确保 loadComics 写的是该书架的 PageData
                comicList = d.comicList;
                comicAdapter = d.adapter;
                comicRecyclerView = d.recyclerView;
                selectedBookShelf = getBookShelfForPage(finalTarget);
                if (switched) {
                    // 切到不同书架页：整页重新加载（会按最新阅读时间重排）
                    loadComicsForce(searchAllShelves);
                } else {
                    // 未切书架（最常见场景：在首页/同一书架阅读后返回）：
                    // 用最新阅读时间对当前列表做轻量重排，让刚读的漫画立即置顶，
                    // 无需再手动下拉刷新（这是返回后的显式置顶动作，与当前配置的默认排序无关）。
                    if (comicList != null && !comicList.isEmpty()) {
                        // ★整页都按存储里的最新进度刷一遍，而不是只刷「最后打开的那一本」。
                        //   末页弹框「打开下一章」会再起一个 ReaderActivity，它的 onCreate 会用新章节的
                        //   路径覆盖返回上下文（saveReturnContext），所以这里读到的 comicPath 是**最后**
                        //   那一本：只刷它的话，上一本刚被 markCurrentComicFinished() 标成 100%，
                        //   返回书架时列表里仍停在 9x%，非得手动下拉刷新才更新。
                        //   走批量 API：一次 SP 全表快照 + 每本一次 split，不 new Comic（整页上百条也扛得住）。
                        List<String> paths = new ArrayList<>(comicList.size());
                        for (Comic c : comicList) paths.add(c.getPath());
                        Map<String, long[]> progressMap = comicStorage.loadReadingProgressBatch(paths);
                        for (Comic c : comicList) {
                            long[] kv = progressMap.get(c.getPath());
                            if (kv == null) continue; // 存储里没有这本的记录：保持原值，别用 0 覆盖
                            c.setLastReadPage((int) kv[0]);
                            c.setLastReadTime(kv[1]);
                        }
                        // 返回的这本若属于某个分组：分组的排序键也抬到这次阅读时间。
                        // 分组内漫画不在 comicList 里，上面的循环找不到它，必须单独处理，
                        // 否则「读了分组里的漫画，书架上的分组名次不动」。
                        if (comicPath != null) {
                            Comic fresh = comicStorage.createComicFromPath(comicPath, MainActivity.this);
                            if (fresh != null) bumpGroupStatsForComic(fresh);
                        }
                    }
                    sortComics(currentSortType);
                    if (comicAdapter != null) comicAdapter.notifyDataSetChanged();
                }
                if (comicPath != null) {
                    scrollComicIntoView(finalTarget, comicPath, true);
                }
            });
        }
    }

    /**
     * 让书架上已绑定的各页按当前排序方式重算「分组 + 漫画」的混排顺序。
     * <p>只用于「分组的排序派生键在浮层里被改过」之后（例如在分组内读完一本返回）：
     * 分组与漫画的显示顺序由各页自己的适配器算，键变了必须逐页 {@code refreshMixedOrder}，
     * 只 notifyDataSetChanged 的话长度没变、顺序不会重排。</p>
     */
    private void reorderGroupCardsOnAllPages() {
        if (comicPagerAdapter == null) return;
        int n = comicPagerAdapter.getPageDataSize();
        for (int i = 0; i < n; i++) {
            int pos = comicPagerAdapter.getPageDataKeyAt(i);
            BookShelfPagerAdapter.PageData d = comicPagerAdapter.getPageData(pos);
            if (d != null && d.adapter != null) {
                d.adapter.setSortType(currentSortType.ordinal());
                d.adapter.refreshMixedOrder();
            }
        }
    }

    // 将指定页的 RecyclerView 滚动到指定漫画路径所在位置（用于阅读器返回后定位）
    private void scrollComicIntoView(int pos, String comicPath, boolean allowRetry) {
        BookShelfPagerAdapter.PageData d = comicPagerAdapter.getPageData(pos);
        if (d == null || d.recyclerView == null || d.comicList == null
                || d.recyclerView.getLayoutManager() == null) {
            // 页面尚未绑定，稍后重试一次
            if (allowRetry && comicViewPager != null) {
                final int p = pos;
                comicViewPager.post(() -> scrollComicIntoView(p, comicPath, false));
            }
            return;
        }
        int idx = -1;
        for (int i = 0; i < d.comicList.size(); i++) {
            if (comicPath.equals(d.comicList.get(i).getPath())) { idx = i; break; }
        }
        if (idx >= 0) {
            final int target = idx;
            d.recyclerView.post(() -> {
                RecyclerView.LayoutManager lm = d.recyclerView.getLayoutManager();
                if (lm instanceof GridLayoutManager) {
                    // 把刚阅读的漫画对齐到列表顶部（排在前面），便于醒目定位并继续向下浏览；
                    // 不用 scrollToPosition（目标在下方时会停在屏幕底部）。
                    ((GridLayoutManager) lm).scrollToPositionWithOffset(target, 0);
                } else if (lm instanceof LinearLayoutManager) {
                    ((LinearLayoutManager) lm).scrollToPositionWithOffset(target, 0);
                } else if (lm != null) {
                    lm.scrollToPosition(target);
                }
            });
        }
    }

    private boolean checkStoragePermission() {
        return FileUtils.checkStoragePermission(this);
    }

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+：运行时申请媒体读取权限（READ_MEDIA_*），最可靠
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                            Manifest.permission.READ_MEDIA_VIDEO},
                    REQUEST_STORAGE_PERMISSION);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11/12
            if (FileUtils.isHarmonyOS()) {
                // 鸿蒙/EMUI：直接申请运行时 READ（WRITE 在 API29+ 不可授予，
                // 且"管理所有文件"设置页在鸿蒙上常不可达，故优先运行时权限）
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                        REQUEST_STORAGE_PERMISSION);
                return;
            }
            // 非鸿蒙：优先"管理所有文件"设置页；设置页不可达时退回运行时 READ
            try {
                Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.addCategory("android.intent.category.DEFAULT");
                intent.setData(android.net.Uri.parse("package:" + getPackageName()));
                if (intent.resolveActivity(getPackageManager()) != null) {
                    startActivityForResult(intent, REQUEST_STORAGE_PERMISSION);
                    return;
                }
            } catch (Exception ignored) {
                // 继续走下方的运行时权限兜底
            }
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                    REQUEST_STORAGE_PERMISSION);
            return;
        }

        // Android 10 及以下版本，请求 READ + WRITE
        ActivityCompat.requestPermissions(this,
                new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE},
                REQUEST_STORAGE_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_STORAGE_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                loadBookShelves();
                if (!isViewPagerInitialized) {
                    isViewPagerInitialized = true;
                    restorePagerPosition();
                } else {
                    loadComics();
                }
                // 授权成功后立即弹出添加菜单，避免用户以为"点了没反应"
                toggleAddMenu();
            } else {
                showPermissionDeniedDialog();
            }
        }
    }

    private void showPermissionDeniedDialog() {
        MaterialDialogs.builder(this, isDarkMode())
                .setTitle(R.string.storage_permission_denied)
                .setMessage("需要存储权限才能访问漫画文件。\n" +
                        "Android 11及以上版本需要授予\"管理所有文件\"权限。")
                .setPositiveButton(R.string.grant_permission, (dialog, which) -> requestStoragePermission())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void loadComics() {
        loadComics(false);
    }

    // ==================== 书架页内容：缓存 / 构建 / 预取 ====================

    /** 一页要显示的内容。后台构建，主线程只做一次引用拷贝 + 混排重算 */
    private static final class PageContent {
        final List<Comic> comics = new ArrayList<>();
        final Map<String, GroupCardData> groupCardData = new HashMap<>();
    }

    private static String shelfKeyOf(BookShelf shelf) {
        return (shelf != null && shelf.getId() != null) ? shelf.getId() : "";
    }

    /**
     * 数据可能变了（增删漫画 / 分组改动 / 从阅读器返回 …）→ 数据版本 +1 并作废全部页面内容缓存。
     * <p>作废之后，各页在下次被显示（或被预取）时按新数据重建一次；纯切页不受影响。</p>
     */
    private void markComicDataChanged() {
        comicDataRev++;
        pageContentCache.clear();
    }

    /**
     * 这一页的内容是否已经是「当前数据版本」的快照 —— 是的话切过去直接复用，一次读盘都不做。
     * <p>「搜索所有书架」的集合与普通视图不同，必须一起比，否则搜索前后会互相串内容。</p>
     */
    private boolean isPageContentFresh(BookShelfPagerAdapter.PageData data) {
        if (data == null) return false;
        return data.contentReady
                && data.contentRev == comicDataRev
                && data.contentAllShelves == searchAllShelves;
    }

    /** 当前显示页的 PageData（页不存在时返回 null） */
    private BookShelfPagerAdapter.PageData currentPageData() {
        if (comicPagerAdapter == null || comicViewPager == null) return null;
        int pos = comicViewPager.getCurrentItem();
        if (pos < 0 || pos >= comicPagerAdapter.getItemCount()) return null;
        return comicPagerAdapter.getPageData(pos);
    }

    /**
     * 后台构建某书架页的显示内容（读盘 + 预热，<b>绝不能在主线程调用</b>）。
     * <p>这就是原 loadComicsInBackground 的主体，抽出来是为了让「切页加载」和「相邻页预取」共用一套
     * 逻辑：解析全量漫画 → 按书架过滤 → 剔除已进分组的 → 预热内容（封面 / 页数）→ 排序，
     * 外加分组卡片数据（封面拼贴 + 排序派生键）。</p>
     */
    private PageContent buildPageContent(BookShelf shelf, boolean allShelves) {
        PageContent content = new PageContent();
        Set<String> seenIds = new HashSet<>();
        Set<String> seenPaths = new HashSet<>();
        final String shelfId = (shelf != null) ? shelf.getId() : null;
        List<String> comicPaths = comicStorage.loadComicPaths();
        Log.i(TAG, "开始构建书架页内容 - 书架: " + (shelf != null ? shelf.getName() : "首页")
                + ", 漫画总数: " + comicPaths.size());
        for (String path : comicPaths) {
            if (!seenPaths.add(path)) continue;   // 跳过重复路径
            try {
                Comic comic = comicStorage.createComicFromPath(path, this);
                if (comic == null) continue;
                if (!seenIds.add(comic.getId())) continue;  // 基于 ID 去重
                boolean shouldAdd;
                if (allShelves) {
                    shouldAdd = true;                       // 搜索「所有书架」：不过滤
                } else if (shelfId == null) {
                    shouldAdd = comic.getShelfId() == null; // 首页：所有不在书架里的
                } else {
                    shouldAdd = shelfId.equals(comic.getShelfId());
                }
                if (!shouldAdd) continue;
                // ★在后台把这一条的懒加载内容一次做完：getTotalPages() → ensureContentLoaded()
                //   里既有「目录扫描 / 图片列表缓存读写」这些重 I/O，也顺带填好封面。
                //   漏掉这一步，主线程稍后 rebuildOrder → MixedEntry 取排序键、以及卡片绑定取封面时
                //   会逐本现场扫盘，2000+ 本压不住（历史实测：AppScout 3.4s、丢 487 帧、切书架卡死）。
                comic.getTotalPages();
                content.comics.add(comic);
            } catch (Exception e) {
                Log.i(TAG, "加载漫画失败: " + path + ", 错误: " + e.getMessage());
            }
        }
        if (!allShelves) {
            // 已进入分组的漫画不再以单本形式出现在书架上，改由点开分组查看
            List<ComicGroup> pageGroups = comicStorage.loadComicGroupsForShelf(shelfId);
            Set<String> groupedIds = new HashSet<>();
            for (ComicGroup g : pageGroups) groupedIds.addAll(g.getComicIds());
            if (!groupedIds.isEmpty()) content.comics.removeIf(c -> groupedIds.contains(c.getId()));
            // 分组卡片数据：覆盖<b>全部</b>分组（不只当前页）—— 相邻页只在绑定那一刻读一次
            // 分组列表，之后不会重绑，缓存里没有它的封面/排序键就会一直错下去。
            // 走「按数据版本缓存的全库快照」，一页一页预取时不会把同一批分组反复重算。
            content.groupCardData.putAll(resolveAllGroupCardData());
        }
        sortComics(content.comics, currentSortType);
        return content;
    }

    /**
     * 解析全部分组的卡片数据（后台线程调用）。按数据版本缓存：同一版本只算一次。
     * <p>注意「排序键每次都要重算」的老规矩仍然成立 —— 只是它的有效期为「数据版本」：
     * 任何会改变阅读时间的操作都会 {@link #markComicDataChanged()} 抬高版本号。</p>
     */
    private Map<String, GroupCardData> resolveAllGroupCardData() {
        int rev = comicDataRev;
        Map<String, GroupCardData> snapshot = groupCardDataSnapshot;
        if (snapshot != null && groupCardDataSnapshotRev == rev) return snapshot;
        Map<String, GroupCardData> map = new HashMap<>();
        for (ComicGroup g : comicStorage.loadComicGroups()) {
            map.put(g.getId(), resolveGroupCardData(g));
        }
        groupCardDataSnapshot = map;
        groupCardDataSnapshotRev = rev;
        return map;
    }

    /** 把构建好的内容装进某一页（主线程）。只动数据和显示顺序，不碰滚动位置、不读盘 */
    private void applyPageContent(BookShelfPagerAdapter.PageData data, PageContent content,
                                  int rev, boolean allShelves) {
        if (data == null || content == null) return;
        data.comicList.clear();
        data.comicList.addAll(content.comics);
        data.contentReady = true;
        data.contentRev = rev;
        data.contentAllShelves = allShelves;
        data.loading = false;
        // 分组卡片数据必须赶在 refreshMixedOrder 之前写回 allGroupList 的实例，
        // 否则本次刷新的卡片读不到封面，分组名次也还是旧排序键算出来的
        applyGroupCardData(content.groupCardData);
        if (data.adapter != null) data.adapter.refreshMixedOrder();
    }

    /**
     * 预取相邻页：当前页稳定之后，在后台把 ±1 页的内容先构建好。
     * <p>这是「先显示分组、随后才显示全」的根治手段 —— 用户到达那一页之前，内容就已经在内存里，
     * 绑定那一刻就是完整的一屏，不存在「先画出分组卡、再补几百本漫画」的中间态。</p>
     */
    private void schedulePrefetch(int centerPosition) {
        if (comicPagerAdapter == null || comicViewPager == null) return;
        if (isSearchActive || searchAllShelves) return;
        prefetchHandler.removeCallbacksAndMessages(null);
        final int count = comicPagerAdapter.getItemCount();
        // 先左右邻居（最常见的手势方向），再按「离当前页多远」把其余页慢慢补上：
        // 全部补齐之后，本次会话里再切任何书架都是直接命中缓存、一次绑定就完整显示。
        postPrefetch(centerPosition + 1, PREFETCH_DELAY_MS, count);
        postPrefetch(centerPosition - 1, PREFETCH_DELAY_MS * 2, count);
        for (int i = 0; i < count; i++) {
            int distance = Math.abs(i - centerPosition);
            if (distance <= 1) continue;
            postPrefetch(i, PREFETCH_DELAY_MS * 2 + 1000L + 700L * distance, count);
        }
    }

    private void postPrefetch(final int position, long delay, final int pageCount) {
        if (position < 0 || position >= pageCount) return;
        prefetchHandler.postDelayed(() -> prefetchPage(position), delay);
    }

    private void prefetchPage(final int position) {
        if (isFinishing() || isDestroyed()) return;
        if (comicPagerAdapter == null || comicViewPager == null) return;
        if (isSearchActive || searchAllShelves) return;
        if (position < 0 || position >= comicPagerAdapter.getItemCount()) return;
        if (isLoading) return;   // 当前页还在加载：让出 I/O，等这一轮结束后的调度再来
        final BookShelfPagerAdapter.PageData data = comicPagerAdapter.getPageData(position);
        if (data == null || data.loading || isPageContentFresh(data)) return;
        final BookShelf shelf = getBookShelfForPage(position);
        final String key = shelfKeyOf(shelf);
        if (prefetchingKeys.contains(key)) return;
        final int rev = comicDataRev;
        data.loading = true;
        prefetchingKeys.add(key);
        try {
            if (prefetchExecutor == null) prefetchExecutor = Executors.newSingleThreadExecutor();
            prefetchExecutor.execute(() -> {
                PageContent built = null;
                try {
                    built = pageContentCache.get(key);
                    if (built == null) {
                        built = buildPageContent(shelf, false);
                        if (rev == comicDataRev) pageContentCache.put(key, built);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "预取书架页失败: " + key, e);
                }
                final PageContent content = built;
                runOnUiThread(() -> {
                    prefetchingKeys.remove(key);
                    data.loading = false;
                    if (content == null || isFinishing() || isDestroyed()) return;
                    if (rev != comicDataRev) return;        // 期间数据变了：这份内容作废
                    if (isPageContentFresh(data)) return;   // 已被别的路径装好
                    // 这一页正在长按拖动：绝不能整表替换（displayCodes 会被重建，拖动位置全乱）。
                    // 直接放弃这次预取 —— 也不能标记成「已就绪」，否则那一页会一直空着没人再填。
                    if (data.adapter != null && data.adapter.isDragOrderActive()) return;
                    applyPageContent(data, content, rev, false);
                    // 预取的页可能正好是当前页（用户已经切过来了）：补一次空态/内容刷新
                    if (comicViewPager != null && comicViewPager.getCurrentItem() == position) {
                        updateEmptyState();
                    }
                });
            });
        } catch (Exception e) {
            prefetchingKeys.remove(key);
            data.loading = false;
            Log.e(TAG, "提交预取任务失败: " + key, e);
        }
    }

    // 显示或隐藏空状态提示（按当前页 comicList / 过滤后数量判断；搜索时按过滤结果）。
    // 视图引用经 PageData 由页 fragment 提供，可能短暂为 null，需做空保护避免初始化竞态 NPE。
    /**
     * 重新拉取当前 ViewPager 页的实时视图/数据引用。
     * 防止 fragment 因重绑（如刷新「最近阅读」触发 notifyItemChanged）后，
     * MainActivity 缓存的 emptyStateText / comicRecyclerView 等仍指向已被回收的旧视图，
     * 导致空状态提示被设到不可见的旧控件上（典型表现：有最近阅读但主页无漫画时提示语不显示）。
     */
    private BookShelfPagerAdapter.PageData syncCurrentPageData() {
        if (comicPagerAdapter == null || comicViewPager == null) return null;
        BookShelfPagerAdapter.PageData data = comicPagerAdapter.getPageData(comicViewPager.getCurrentItem());
        if (data == null) return null;
        emptyStateText = data.emptyStateText;
        comicRecyclerView = data.recyclerView;
        comicAdapter = data.adapter;
        comicList = data.comicList;
        return data;
    }

    private void updateEmptyState() {
        BookShelfPagerAdapter.PageData data = syncCurrentPageData();
        if (data == null) return;
        TextView target = data.emptyStateText;
        if (target == null) return;
        // ★本页内容还没装好（冷启动首屏 / 刚切到还没预取到的页）：显示「正在加载…」并先隐藏列表。
        //   绝不能先把「分组卡」画出来等漫画补上来 —— 那正是「先显示分组的，然后才显示全」的观感来源。
        if (!data.contentReady) {
            target.setVisibility(View.VISIBLE);
            target.setText("正在加载…");
            if (comicRecyclerView != null) comicRecyclerView.setVisibility(View.GONE);
            return;
        }
        // 空状态判据用适配器最终显示的条目数：分组被算作条目，
        // 所以「只有分组、没有单本漫画」的页面不会再误显示「暂无漫画」。
        // 适配器还没建（页面尚未绑定）时用数据本身判断：否则会在内容已就绪、只是还没绑定的一瞬间
        // 误显示「暂无漫画」，等绑定完成又没有回调来纠正它。
        int displayedCount = (comicAdapter != null)
                ? comicAdapter.getDisplayedCount()
                : (data.comicList.isEmpty() ? 0 : 1);
        boolean showEmpty = (displayedCount == 0);
        if (showEmpty) {
            target.setVisibility(View.VISIBLE);
            if (comicRecyclerView != null) comicRecyclerView.setVisibility(View.GONE);
            if (isSearchActive && searchEditText != null
                    && !searchEditText.getText().toString().trim().isEmpty()) {
                target.setText("未找到匹配的漫画");
            } else {
                target.setText(getString(R.string.no_comics));
            }
        } else {
            target.setVisibility(View.GONE);
            if (comicRecyclerView != null) comicRecyclerView.setVisibility(View.VISIBLE);
        }
    }

    // allShelves=true 时加载所有书架内的漫画（搜索“所有书架”范围用），忽略书架过滤
    private void loadComics(boolean allShelves) {
        // 确保引用已初始化
        // ★只要求 comicList：内容一律写进 PageData（见 loadComicsInBackground），
        //   而 PageData 的适配器要等页面被绑定（onBindViewHolder）才有。
        //   原先这里连 comicAdapter 一起判，冷启动时页面还没绑定 → 整次加载被静默跳过，
        //   表现为「首屏一直空着，直到某次切页/回前台才突然出现」。
        if (comicList == null) {
            Log.w(TAG, "comicList 为 null，跳过加载");
            return;
        }

        // 加载中再来请求：★不能静默丢弃。被丢掉的正是「添加 / 删除 / 移动后立刻请求的那次刷新」，
        // 用户看到的就是「数量已经变了，列表还是旧的样子，得手动下拉刷新」——
        // 详见 loadComicsAfterDataChange() 的说明。这里记下来，当前这次结束后补跑一遍。
        if (isLoading) {
            loadPending = true;
            Log.i(TAG, "加载已在进行中，记为待补跑（本请求不丢弃）");
            return;
        }

        isLoading = true;          // ★必须在 UI 线程置位：原先放在子线程里，spawn 与置位之间有窗口，
                                   //   紧随其后的那次请求也会各起一个线程并发加载。
        final int seq = ++loadSeq; // 本次加载的序号；只有「最新一次」的结果才允许写回 UI
        // ★「这次加载写哪一页」在发起时就钉死：切页是异步派发的，等后台跑完再去取当前页，
        //   可能已经把 A 页的内容写进了 B 页（所以下面一律按 PageData 写，不认全局引用）。
        final int pagePosition = (comicViewPager != null) ? comicViewPager.getCurrentItem() : 0;
        final int rev = comicDataRev;

        // 在子线程中处理耗时的加载操作
        new Thread(() -> {
            try {
                Log.i(TAG, "开始加载漫画列表 - 当前书架: " + (selectedBookShelf != null ? selectedBookShelf.getName() : "首页")
                        + (allShelves ? "（搜索所有书架）" : ""));
                loadComicsInBackground(allShelves, seq, pagePosition, rev);
            } catch (Exception e) {
                Log.e(TAG, "加载漫画失败", e);
                runOnUiThread(() -> {
                    FileUtils.makeText(this, "加载漫画失败");
                    finishComicsLoad(seq);
                });
            }
        }).start();
    }

    /**
     * 一次加载的收尾：只有「最新一次」加载负责复位 {@code isLoading} 并消费补跑请求。
     * <p>过期加载（seq 已被更晚的加载顶掉）绝不能去复位 {@code isLoading}——那会把正在跑的
     * 最新加载的状态一起清掉，又被绕回「刷新请求被吃掉」的老毛病。</p>
     */
    private void finishComicsLoad(int seq) {
        if (seq != loadSeq) {
            Log.i(TAG, "过期加载(seq=" + seq + ")结束，结果已作废");
            return;
        }
        isLoading = false;
        if (loadPending) {
            loadPending = false;
            Log.i(TAG, "存在待补跑的加载请求，立即重跑");
            loadComics(searchAllShelves);
        }
    }

    // 阅读器返回定位专用：强制重新加载当前（目标）页，绕过全局 isLoading 去重，
    // 确保从阅读器返回后书架空列表一定刷新（可能覆盖 onStart 仍在进行中的首页加载）。
    private void loadComicsForce(boolean allShelves) {
        if (comicList == null) return;
        // ★数据已改动：数据版本 +1、作废所有页面内容缓存。之后各页在下次显示/预取时按新数据重建，
        //   而「纯切页」不再走这条路（见 handlePageSelected / isPageContentFresh）。
        markComicDataChanged();
        loadSeq++;           // ★作废在跑的加载：它读的是「本次改动之前」的数据，写回 UI 就是旧列表
        loadPending = false;
        isLoading = false;   // 放过这次新加载；被作废的那次收尾时不会再碰这个标志
        loadComics(allShelves);
    }

    /**
     * 「数据源刚被改动」后的强制刷新：添加 / 删除 / 移动漫画、增删改分组与书架之后都走它。
     * <p>为什么不直接用 {@link #loadComics()}：它只是一次「请求」，有两个坑都会让用户看到旧列表——
     * ① 请求到达时若有加载在跑，旧实现直接 return 把请求丢掉；
     * ② 就算请求被受理，它也可能与「进文件浏览器前 onStart 那次加载」并发，而后者读的是改动前的
     * 数据、却可能后写回 UI，把新数据盖掉。典型症状：从文件浏览器添加完漫画，书架上的数量已经变了、
     * 列表却还是「没添加」的样子，只有手动下拉刷新才出现。
     * <p>这里先自增 {@code loadSeq} 把在跑的加载作废（其结果不再写回 UI），再立刻发起一次全新加载。</p>
     */
    private void loadComicsAfterDataChange() {
        loadComicsForce(searchAllShelves);
    }

    /**
     * 「数据已改动」后刷新**用户此刻真正在看的那一页**：等一帧让翻页 / 绑定落定，先把 MainActivity
     * 缓存的页级引用（comicList / comicAdapter / comicRecyclerView / emptyStateText）重新对齐到
     * {@code comicViewPager.getCurrentItem()}，再强制重新加载。
     * <p>为什么不直接调 {@link #loadComicsAfterDataChange()}：切页时 ViewPager2 是**异步**派发
     * {@code onPageSelected} 的，如果本次加载抢在它之前就结束，新数据会被写进**上一页**的 comicList，
     * 用户正看着的那一页永远拿不到 —— 症状和「刷新请求被丢掉」几乎一样：书架上的数量变了、
     * 列表还是「没添加」的样子，必须手动下拉刷新。显式对齐引用后，写回的一定是当前显示的那一页。</p>
     * <p>与 {@code handleReaderReturn} 里的「双保险」是同一套做法。</p>
     */
    private void refreshCurrentPageAfterDataChange() {
        if (comicViewPager == null || comicPagerAdapter == null) {
            loadComicsAfterDataChange(); // 未初始化时退化为普通强制刷新
            return;
        }
        comicViewPager.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            // syncCurrentPageData 会把 comicList/comicAdapter/comicRecyclerView/emptyStateText
            // 重新指向当前页；selectedBookShelf 不在其中，需按当前页显式对齐
            syncCurrentPageData();
            selectedBookShelf = getBookShelfForPage(comicViewPager.getCurrentItem());
            loadComicsAfterDataChange();
        });
    }

    /**
     * 一次加载的后台部分：<b>优先复用页面内容缓存</b>，缓存没有才真的读盘构建。
     * <p>数据没变时（纯切页 / 回前台）这里几乎零耗时：缓存命中 → 主线程只做一次引用拷贝 + 混排重算，
     * 不再把整库几千本重新解析一遍。</p>
     */
    private void loadComicsInBackground(boolean allShelves, int seq, int pagePosition, int rev) {
        try {
            final BookShelf shelf = getBookShelfForPage(pagePosition);
            final String key = shelfKeyOf(shelf);
            PageContent content = allShelves ? null : pageContentCache.get(key);
            if (content == null) {
                content = buildPageContent(shelf, allShelves);
                if (!allShelves && rev == comicDataRev) pageContentCache.put(key, content);
            }
            final PageContent built = content;
            Log.i(TAG, "加载漫画完成 - 当前书架: " + (shelf != null ? shelf.getName() : "首页")
                    + ", 漫画数量: " + built.comics.size());

            // 在主线程更新UI
            runOnUiThread(() -> {
                try {
                    // ★过期结果直接丢弃：本次加载已被更晚的加载（或「数据已改动」的强制刷新）顶掉，
                    //   它拿的是改动前的旧快照，写回 UI 会让列表「倒退回没添加的样子」。
                    if (seq != loadSeq) {
                        Log.i(TAG, "加载结果已过期(seq=" + seq + "，最新=" + loadSeq + ")，丢弃不写回 UI");
                        return;
                    }
                    if (isFinishing() || isDestroyed()) return;
                    BookShelfPagerAdapter.PageData data = (comicPagerAdapter == null) ? null
                            : comicPagerAdapter.getPageData(pagePosition);
                    if (data == null) return;
                    boolean onCurrentPage = (comicViewPager == null)
                            || (comicViewPager.getCurrentItem() == pagePosition);
                    // 【关键】在清空数据前先保存当前页 LayoutManager 的完整滚动状态
                    if (onCurrentPage) saveCurrentLayoutState();

                    applyPageContent(data, built, rev, allShelves);

                    if (onCurrentPage) {
                        // 优先恢复 LayoutManager Parcelable 状态（精确恢复，即使数据排序微调也准）
                        restoreCurrentLayoutState();
                        // 兜底：如果 LayoutManager 状态恢复失败（如冷启动无状态），用手动位置恢复
                        restoreCurrentPageScroll();
                        // 首页才需要「继续阅读」头部；书架页跳过，省掉一次整库扫描（它在主线程）
                        if (pagePosition == 0) refreshContinueReading();
                    }

                    // 显示或隐藏空状态提示（搜索时按过滤后数量判断，避免“所有书架”搜索 0 结果仍误显列表）
                    updateEmptyState();

                    // 当前页内容到位了：立刻把相邻页的内容在后台排上（切页前就准备好）
                    if (onCurrentPage) schedulePrefetch(pagePosition);
                } catch (Exception e) {
                    Log.e(TAG, "更新UI时出错", e);
                } finally {
                    finishComicsLoad(seq); // 复位加载状态；有补跑请求则立即重跑
                }
            });

        } catch (Exception e) {
            Log.e(TAG, "加载漫画数据时出错", e);
            runOnUiThread(() -> finishComicsLoad(seq));
        }
    }

    // 设置菜单：分组 + 可折叠二级菜单。
    // 默认全部收起，只显示分组标题；点击分组标题向下展开/收起其下的子项。
    // 用 ListPopupWindow 并按文字宽度测量内容宽度，规避 MIUI 等 ROM 强制固定宽度的问题；
    // 图标着紫（colorAccent）、文字昼夜色，背景沿用圆角卡片 material_menu_bg(_dark)。
    private void showSettingsMenu(View anchorView) {
        showSettingsMenu(anchorView, new HashSet<Integer>());
    }

    private void showSettingsMenu(View anchorView, Set<Integer> expanded) {
        final boolean dark = isDarkMode();
        final int textColor = ContextCompat.getColor(this,
                dark ? android.R.color.white : android.R.color.black);
        final int iconTint = ContextCompat.getColor(this, R.color.colorAccent);
        final float density = getResources().getDisplayMetrics().density;
        final float fontScale = getResources().getConfiguration().fontScale;

        // 行模型：分组行（isGroup=true）或子项行（isGroup=false）
        class Row {
            boolean isGroup;
            String title;
            int icon;
            int actionId;   // 子项的菜单 action id；分组行为 -1
            int groupIndex; // 分组行：对应分组索引；子项行：所属分组索引
            Row(boolean g, String t, int ic, int act, int gi) {
                isGroup = g; title = t; icon = ic; actionId = act; groupIndex = gi;
            }
        }

        // 预解析动态子项（日间/夜间、模糊档位）的标题与图标
        String darkTitle = dark ? "切换日间模式" : "切换夜间模式";
        int darkIcon = dark ? R.drawable.ic_day : R.drawable.ic_night;
        int blurLevel = comicStorage.loadBlurLevel();
        String blurTitle;
        switch (blurLevel) {
            case 1: blurTitle = "强力模糊效果"; break; // 当前轻度 -> 点击切到重度
            case 2: blurTitle = "关闭模糊效果"; break; // 当前重度 -> 点击关闭
            default: blurTitle = "开启模糊效果"; break; // 当前未开启 -> 点击开启为轻度
        }
        // 阅读进度/封面信息开关：当前开启 -> 点击关闭；当前关闭 -> 点击开启
        boolean showReadProgress = comicStorage.loadShowReadProgress();
        String progressTitle = showReadProgress ? "隐藏封面信息" : "显示封面信息";

        // 构建可见行：分组恒显示；子项仅在其所属分组展开时显示。
        // 封装为 RowBuilder，便于点击分组时就地重建可见行（无需关闭外层弹窗）。
        class RowBuilder {
            void fill(List<Row> target) {
                // 1) 排序设置
                // ★浏览模式的排序走顶部目录栏右侧那枚排序按钮；这里的书库排序对浏览列表不起作用，
                //   在浏览态整组隐藏，免得用户点完发现没反应。
                if (!isBrowseActive()) {
                    target.add(new Row(true, "排序", 0, -1, 0));
                    if (expanded.contains(0)) {
                        target.add(new Row(false, "漫画排序", R.drawable.ic_sort, R.id.action_sort, 0));
                        target.add(new Row(false, "书架排序", R.drawable.ic_sort, R.id.action_sort_bookshelf, 0));
                    }
                }
                // 2) 显示效果设置
                target.add(new Row(true, "显示效果", 0, -1, 1));
                if (expanded.contains(1)) {
                    target.add(new Row(false, darkTitle, darkIcon, R.id.action_toggle_dark, 1));
                    target.add(new Row(false, blurTitle, R.drawable.ic_blur, R.id.action_blur_effect, 1));
                    target.add(new Row(false, progressTitle, R.drawable.ic_image, R.id.action_toggle_read_progress, 1));
                    target.add(new Row(false, "视图大小", android.R.drawable.ic_menu_gallery, R.id.action_grid_size, 1));
                }
                // 3) 主题设置
                target.add(new Row(true, "主题", 0, -1, 2));
                if (expanded.contains(2)) {
                    target.add(new Row(false, "主题切换", R.drawable.ic_bookshelves, R.id.action_bookshelf_style, 2));
                    target.add(new Row(false, "主题颜色", R.drawable.ic_color_palette, R.id.action_bg_color, 2));
                }
                // 4) 其他设置
                target.add(new Row(true, "其他", 0, -1, 3));
                if (expanded.contains(3)) {
                    target.add(new Row(false, "导入数据", R.drawable.ic_import_bookshelf, R.id.action_import_data, 3));
                    target.add(new Row(false, "导出数据", R.drawable.ic_export, R.id.action_export_data, 3));
                    target.add(new Row(false, "关于", android.R.drawable.ic_menu_info_details, R.id.action_about, 3));
                    target.add(new Row(false, "PDF 工具", R.drawable.ic_pdf_tools, R.id.action_pdf_tools, 3));
                    target.add(new Row(false, "清除数据", R.drawable.ic_clear_data, R.id.action_clear_data, 3));
                }
            }
        }
        RowBuilder rowBuilder = new RowBuilder();
        final List<Row> rows = new ArrayList<>();
        rowBuilder.fill(rows);

        // 按文字宽度测量内容宽度：分组行无图标、右侧箭头（padStart+padEnd+箭头+间隙）；
        // 子项行含图标列 + 缩进（indent+padEnd+图标+间隙）。考虑系统字体缩放避免截断。
        Paint paint = new Paint();
        paint.setTextSize(16 * density * fontScale);
        int groupExtra = (int) (16 * density) + (int) (16 * density) + (int) (24 * density) + (int) (8 * density);
        int childExtra = (int) (32 * density) + (int) (16 * density) + (int) (24 * density) + (int) (16 * density);
        int maxContent = 0;
        String[] groupTitles = {"排序", "显示效果", "主题", "其他"};
        for (String t : groupTitles) {
            maxContent = Math.max(maxContent, (int) (paint.measureText(t) + 0.5f) + groupExtra);
        }
        String[] childTitles = {"漫画排序", "书架排序", darkTitle, blurTitle, progressTitle, "视图大小", "主题切换", "主题颜色", "导入数据", "导出数据", "关于", "PDF 工具", "清除数据"};
        for (String t : childTitles) {
            maxContent = Math.max(maxContent, (int) (paint.measureText(t) + 0.5f) + childExtra);
        }
        final int contentWidth = maxContent + (int) (4 * density); // 4dp 安全余量

        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int position) { return rows.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public int getViewTypeCount() { return 2; }
            @Override public int getItemViewType(int position) { return rows.get(position).isGroup ? 0 : 1; }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                Row row = rows.get(position);
                if (row.isGroup) {
                    View v = getLayoutInflater().inflate(R.layout.popup_menu_group, parent, false);
                    TextView title = v.findViewById(R.id.group_title);
                    ImageView chevron = v.findViewById(R.id.group_chevron);
                    title.setText(row.title);
                    title.setTextColor(textColor);
                    Drawable cd = DrawableCompat.wrap(
                            ContextCompat.getDrawable(MainActivity.this, R.drawable.ic_arrow_drop_down).mutate());
                    DrawableCompat.setTint(cd, iconTint);
                    chevron.setImageDrawable(cd);
                    // 收起时箭头朝右（▸），展开时朝下（▾）
                    chevron.setRotation(expanded.contains(row.groupIndex) ? 0f : -90f);
                    return v;
                } else {
                    View v = getLayoutInflater().inflate(R.layout.popup_menu_row, parent, false);
                    ImageView icon = v.findViewById(R.id.row_icon);
                    TextView title = v.findViewById(R.id.row_title);
                    // 子项向右缩进，体现二级菜单层级
                    v.setPadding((int) (32 * density), v.getPaddingTop(), (int) (16 * density), v.getPaddingBottom());
                    Drawable d = DrawableCompat.wrap(
                            ContextCompat.getDrawable(MainActivity.this, row.icon).mutate());
                    DrawableCompat.setTint(d, iconTint);
                    icon.setImageDrawable(d);
                    title.setText(row.title);
                    title.setTextColor(textColor);
                    return v;
                }
            }
        };

        // 用 PopupWindow + ListView（而非 ListPopupWindow）：展开二级菜单时只需
        // popup.update(...) 就地调整高度，避免整窗关闭重启的动画，实现「在当前弹窗内向下展开」。
        final int rowH = (int) (48 * density);
        final int screenH = getResources().getDisplayMetrics().heightPixels;
        final int maxH = Math.max(rowH, screenH - (int) (48 * density));

        final ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setSelector(android.R.color.transparent);
        listView.setScrollbarFadingEnabled(true);

        final PopupWindow popup = new PopupWindow(this);
        popup.setContentView(listView);
        popup.setWidth(contentWidth);
        popup.setBackgroundDrawable(ContextCompat.getDrawable(this,
                dark ? R.drawable.material_menu_bg_dark : R.drawable.material_menu_bg));
        popup.setOutsideTouchable(true);
        popup.setFocusable(true);
        popup.setHeight(Math.min(rows.size() * rowH, maxH));

        listView.setOnItemClickListener((parent, view, position, id) -> {
            Row row = rows.get(position);
            if (row.isGroup) {
                // 就地展开/收起：切换 expanded 后重建可见行、刷新适配器，并就地调整弹窗高度（不关闭、无重启动画）
                if (expanded.contains(row.groupIndex)) expanded.remove(row.groupIndex);
                else expanded.add(row.groupIndex);
                rows.clear();
                rowBuilder.fill(rows);
                adapter.notifyDataSetChanged();
                popup.update(contentWidth, Math.min(rows.size() * rowH, maxH));
            } else {
                int actionId = row.actionId;
                popup.dismiss();
                handleSettingsItem(actionId);
            }
        });

        popup.showAsDropDown(anchorView);
    }

    // 设置菜单各项点击处理（与原 PopupMenu 点击逻辑一致）
    private void handleSettingsItem(int itemId) {
        switch (itemId) {
            case R.id.action_toggle_dark:
                toggleDarkModeFromSettings();
                return;
            case R.id.action_sort:
                showSortDialog();
                return;
            case R.id.action_sort_bookshelf:
                showBookshelfSortDialog();
                return;
            case R.id.action_bookshelf_style:
                showBookshelfStyleDialog();
                return;
            case R.id.action_grid_size:
                showGridViewSizeDialog();
                return;
            case R.id.action_bg_color:
                openColorPicker();
                return;
            case R.id.action_blur_effect: {
                // 缩略图模糊三档循环：未开启(0) -> 轻度(1) -> 重度(2) -> 未开启(0)
                int lv = comicStorage.loadBlurLevel();
                lv = (lv + 1) % 3;
                comicStorage.saveBlurLevel(lv);
                if (bookShelfAdapter != null) {
                    bookShelfAdapter.setBlurLevel(lv);
                    bookShelfAdapter.notifyDataSetChanged();
                }
                if (comicPagerAdapter != null) {
                    // 仅更新内部漫画适配器并就地刷新（setBlurLevel 内已 notify 内部适配器），
                    // 不调用 comicPagerAdapter.notifyDataSetChanged()，以免 ViewPager2 重绑当前页导致列表位置跳动
                    comicPagerAdapter.setBlurLevel(lv);
                }
                return;
            }
            case R.id.action_toggle_read_progress: {
                // 缩略图阅读进度（左上角进度总页数 + 右下角收藏）开关
                boolean show = !comicStorage.loadShowReadProgress();
                comicStorage.saveShowReadProgress(show);
                if (comicPagerAdapter != null) {
                    comicPagerAdapter.setShowReadProgress(show);
                }
                // 分组弹窗页的列表跟随同一开关
                if (groupAdapter != null) {
                    groupAdapter.setShowReadProgress(show);
                    groupAdapter.notifyDataSetChanged();
                }
                return;
            }
            case R.id.action_about:
                showAboutDialog();
                return;
            case R.id.action_clear_data:
                showClearDataDialog();
                return;
            case R.id.action_pdf_tools:
                startActivity(new Intent(MainActivity.this, PdfToolsActivity.class));
                return;
            case R.id.action_import_data:
                showImportDataDialog();
                return;
            case R.id.action_export_data:
                exportComicData();
                return;
            default:
        }
    }

    // ==================== 电子书设置菜单（复用漫画设置弹窗样式，功能走电子书） ====================
    private static final int ACTION_EBOOK_TOGGLE_NIGHT = 2001;
    private static final int ACTION_EBOOK_SORT = 2002;
    private static final int ACTION_EBOOK_SHELF_SORT = 2003;
    private static final int ACTION_EBOOK_VIEW_SIZE = 2004;
    private static final int ACTION_EBOOK_COLOR = 2005;
    private static final int ACTION_EBOOK_ABOUT = 2006;
    private static final int ACTION_EBOOK_CLEAR = 2007;
    private static final int ACTION_EBOOK_IMPORT_DATA = 2008;
    private static final int ACTION_EBOOK_EXPORT_DATA = 2009;

    /** 电子书设置：入口样式与漫画设置完全统一（material_menu_bg 圆角卡片 + 分组展开）；功能走 EbookLibraryFragment */
    private void showEbookSettingsMenu(View anchorView) {
        if (ebookFragment == null) return;
        final boolean dark = effectiveDark();
        final int textColor = ContextCompat.getColor(this,
                dark ? android.R.color.white : android.R.color.black);
        final int iconTint = ContextCompat.getColor(this, R.color.colorAccent);
        final float density = getResources().getDisplayMetrics().density;
        final float fontScale = getResources().getConfiguration().fontScale;

        // 行模型：分组行（isGroup=true）或子项行（isGroup=false）
        class Row {
            boolean isGroup;
            String title;
            int icon;
            int actionId;
            int groupIndex;
            Row(boolean g, String t, int ic, int act, int gi) {
                isGroup = g; title = t; icon = ic; actionId = act; groupIndex = gi;
            }
        }

        // 显示效果分组内的「切换日间/夜间」标题与图标随电子书当前昼夜动态变化
        boolean ebookNight = ebookFragment.ebookIsNight();
        String nightTitle = ebookNight ? "切换日间模式" : "切换夜间模式";
        int nightIcon = ebookNight ? R.drawable.ic_day : R.drawable.ic_night;

        final Set<Integer> expanded = new HashSet<>();
        class RowBuilder {
            void fill(List<Row> target) {
                // 1) 排序（浏览模式同样改走顶部目录栏的排序按钮，这里隐藏）
                if (!isBrowseActive()) {
                    target.add(new Row(true, "排序", 0, -1, 0));
                    if (expanded.contains(0)) {
                        target.add(new Row(false, "电子书排序", R.drawable.ic_sort, ACTION_EBOOK_SORT, 0));
                        target.add(new Row(false, "书架排序", R.drawable.ic_sort, ACTION_EBOOK_SHELF_SORT, 0));
                    }
                }
                // 2) 显示效果
                target.add(new Row(true, "显示效果", 0, -1, 1));
                if (expanded.contains(1)) {
                    target.add(new Row(false, nightTitle, nightIcon, ACTION_EBOOK_TOGGLE_NIGHT, 1));
                    target.add(new Row(false, "视图大小", android.R.drawable.ic_menu_gallery, ACTION_EBOOK_VIEW_SIZE, 1));
                }
                // 3) 主题
                target.add(new Row(true, "主题", 0, -1, 2));
                if (expanded.contains(2)) {
                    target.add(new Row(false, "主题颜色", R.drawable.ic_color_palette, ACTION_EBOOK_COLOR, 2));
                }
                // 4) 其他
                target.add(new Row(true, "其他", 0, -1, 3));
                if (expanded.contains(3)) {
                    target.add(new Row(false, "导入数据", R.drawable.ic_import_bookshelf, ACTION_EBOOK_IMPORT_DATA, 3));
                    target.add(new Row(false, "导出数据", R.drawable.ic_export, ACTION_EBOOK_EXPORT_DATA, 3));
                    target.add(new Row(false, "关于", android.R.drawable.ic_menu_info_details, ACTION_EBOOK_ABOUT, 3));
                    target.add(new Row(false, "清除数据", R.drawable.ic_clear_data, ACTION_EBOOK_CLEAR, 3));
                }
            }
        }
        RowBuilder rowBuilder = new RowBuilder();
        final List<Row> rows = new ArrayList<>();
        rowBuilder.fill(rows);

        // 按文字宽度测量内容宽度（与漫画设置一致：分组行/子项行各自的内边距与图标开销）
        Paint paint = new Paint();
        paint.setTextSize(16 * density * fontScale);
        int groupExtra = (int) (16 * density) + (int) (16 * density) + (int) (24 * density) + (int) (8 * density);
        int childExtra = (int) (32 * density) + (int) (16 * density) + (int) (24 * density) + (int) (16 * density);
        int maxContent = 0;
        String[] groupTitles = {"排序", "显示效果", "主题", "其他"};
        for (String t : groupTitles) {
            maxContent = Math.max(maxContent, (int) (paint.measureText(t) + 0.5f) + groupExtra);
        }
        String[] childTitles = {"电子书排序", "书架排序", nightTitle, "视图大小", "主题颜色", "导入数据", "导出数据", "关于", "清除数据"};
        for (String t : childTitles) {
            maxContent = Math.max(maxContent, (int) (paint.measureText(t) + 0.5f) + childExtra);
        }
        final int contentWidth = maxContent + (int) (4 * density);

        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int position) { return rows.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public int getViewTypeCount() { return 2; }
            @Override public int getItemViewType(int position) { return rows.get(position).isGroup ? 0 : 1; }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                Row row = rows.get(position);
                if (row.isGroup) {
                    View v = getLayoutInflater().inflate(R.layout.popup_menu_group, parent, false);
                    TextView title = v.findViewById(R.id.group_title);
                    ImageView chevron = v.findViewById(R.id.group_chevron);
                    title.setText(row.title);
                    title.setTextColor(textColor);
                    Drawable cd = DrawableCompat.wrap(
                            ContextCompat.getDrawable(MainActivity.this, R.drawable.ic_arrow_drop_down).mutate());
                    DrawableCompat.setTint(cd, iconTint);
                    chevron.setImageDrawable(cd);
                    chevron.setRotation(expanded.contains(row.groupIndex) ? 0f : -90f);
                    return v;
                } else {
                    View v = getLayoutInflater().inflate(R.layout.popup_menu_row, parent, false);
                    ImageView icon = v.findViewById(R.id.row_icon);
                    TextView title = v.findViewById(R.id.row_title);
                    v.setPadding((int) (32 * density), v.getPaddingTop(), (int) (16 * density), v.getPaddingBottom());
                    Drawable d = DrawableCompat.wrap(
                            ContextCompat.getDrawable(MainActivity.this, row.icon).mutate());
                    DrawableCompat.setTint(d, iconTint);
                    icon.setImageDrawable(d);
                    title.setText(row.title);
                    title.setTextColor(textColor);
                    return v;
                }
            }
        };

        final int rowH = (int) (48 * density);
        final int screenH = getResources().getDisplayMetrics().heightPixels;
        final int maxH = Math.max(rowH, screenH - (int) (48 * density));

        final ListView listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setSelector(android.R.color.transparent);
        listView.setScrollbarFadingEnabled(true);

        final PopupWindow popup = new PopupWindow(this);
        popup.setContentView(listView);
        popup.setWidth(contentWidth);
        popup.setBackgroundDrawable(ContextCompat.getDrawable(this,
                dark ? R.drawable.material_menu_bg_dark : R.drawable.material_menu_bg));
        popup.setOutsideTouchable(true);
        popup.setFocusable(true);
        popup.setHeight(Math.min(rows.size() * rowH, maxH));

        listView.setOnItemClickListener((parent, view, position, id) -> {
            Row row = rows.get(position);
            if (row.isGroup) {
                if (expanded.contains(row.groupIndex)) expanded.remove(row.groupIndex);
                else expanded.add(row.groupIndex);
                rows.clear();
                rowBuilder.fill(rows);
                adapter.notifyDataSetChanged();
                popup.update(contentWidth, Math.min(rows.size() * rowH, maxH));
            } else {
                int actionId = row.actionId;
                popup.dismiss();
                handleEbookSettingsItem(actionId);
            }
        });

        popup.showAsDropDown(anchorView);
    }

    // 电子书设置各项点击处理：委托给 EbookLibraryFragment 执行（仅作用于电子书数据）
    private void handleEbookSettingsItem(int itemId) {
        if (ebookFragment == null) return;
        switch (itemId) {
            case ACTION_EBOOK_TOGGLE_NIGHT:
                ebookFragment.ebookToggleNight();
                return;
            case ACTION_EBOOK_SORT:
                ebookFragment.ebookShowSort();
                return;
            case ACTION_EBOOK_SHELF_SORT:
                ebookFragment.ebookShowShelfSort();
                return;
            case ACTION_EBOOK_VIEW_SIZE:
                ebookFragment.ebookShowViewSize();
                return;
            case ACTION_EBOOK_COLOR:
                ebookFragment.ebookShowColor();
                return;
            case ACTION_EBOOK_ABOUT:
                ebookFragment.ebookShowAbout();
                return;
            case ACTION_EBOOK_CLEAR:
                ebookFragment.ebookConfirmClear();
                return;
            case ACTION_EBOOK_IMPORT_DATA:
                showEbookImportDataDialog();
                return;
            case ACTION_EBOOK_EXPORT_DATA:
                exportEbookData();
                return;
            default:
        }
    }

    // 设置菜单「导出数据」：把书架与漫画（含进度/收藏）导出为 txt 到下载目录
    private void exportComicData() {
        if (isComicBusy()) {
            FileUtils.makeText(this, getString(R.string.comic_busy_wait));
            return;
        }
        File dl = PdfUtils.getOutputDir(this);
        if (dl == null) {
            FileUtils.makeText(this, "无法访问下载目录");
            return;
        }
        final File outFile = new File(dl, "ComicReader_备份漫画_" +
                new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date()) + ".txt");
        // ★与「添加 / 删除」同一套做法：主线程只显示底部非模态胶囊（带 N/M 进度），
        //   耗时的活儿（逐本 createComicFromPath 是重 I/O）全丢后台单线程，
        //   期间用户能照常翻书架、切页签、进设置；导出完再弹结果提示。
        comicBackupBusy = true;
        showComicBusy("正在导出中…");
        comicIoExecutor.execute(() -> {
            ComicDataBackup.ExportResult r = ComicDataBackup.exportData(MainActivity.this, comicStorage, outFile,
                    (done, total) -> postComicBusyProgress("正在导出中…", done, total));
            comicBusyHandler.post(() -> {
                comicBackupBusy = false;
                if (isFinishing() || isDestroyed()) return;
                hideComicBusy();
                if (r.error != null) {
                    FileUtils.makeText(MainActivity.this, "导出失败：" + r.error);
                } else {
                    FileUtils.makeText(MainActivity.this,
                            "已导出 " + r.comicCount + " 本漫画、" + r.shelfCount + " 个书架、"
                                    + r.groupCount + " 个分组\n" + outFile.getAbsolutePath());
                }
            });
        });
    }

    // 设置菜单「导入数据」：打开文件选择器挑选备份 txt
    private void showImportDataDialog() {
        Intent intent = new Intent(this, FileBrowserActivity.class);
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_MODE, FileBrowserActivity.PICK_MODE_TXT);
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_TITLE, "选择备份文件");
        // 默认进入下载目录（导出文件所在位置），方便直接选中
        File dl = PdfUtils.getOutputDir(this);
        if (dl != null) {
            intent.putExtra(FileBrowserActivity.EXTRA_DEFAULT_FOLDER_PATH, dl.getAbsolutePath());
        }
        startActivityForResult(intent, REQUEST_IMPORT_DATA);
    }

    // 处理导入结果：解析 txt 并把书架/漫画还原进软件（已存在的跳过）
    private void handleImportDataResult(Intent data) {
        if (data == null) return;
        ArrayList<String> paths = data.getStringArrayListExtra(FileBrowserActivity.EXTRA_SELECTED_PATHS);
        if (paths == null || paths.isEmpty()) return;
        final String picked = paths.get(0);
        if (!picked.toLowerCase().endsWith(".txt")) {
            FileUtils.makeText(this, "请选择有效的备份 txt 文件");
            return;
        }
        final File f = new File(picked);
        if (!f.exists()) {
            FileUtils.makeText(this, "文件不存在：" + picked);
            return;
        }
        // 格式校验：必须是漫画备份（TYPE=漫画 或旧版无标记但含备份标识），否则拒绝导入
        if (!ComicDataBackup.isBackupFor(f, ComicDataBackup.CATEGORY)) {
            FileUtils.makeText(this, "文件格式不正确，无法导入（这不是漫画备份）");
            return;
        }
        // ★与「添加 / 删除」同一套做法：主线程只显示底部非模态胶囊（带 N/M 进度），
        //   解析备份文件与逐本落库全丢后台单线程，期间用户能照常翻书架、切页签、进设置；
        //   导入完再刷新列表并弹结果提示。
        comicBackupBusy = true;
        showComicBusy("正在导入中…");
        comicIoExecutor.execute(() -> {
            ComicDataBackup.ImportResult r = ComicDataBackup.importData(MainActivity.this, comicStorage, f,
                    (done, total) -> postComicBusyProgress("正在导入中…", done, total));
            comicBusyHandler.post(() -> {
                comicBackupBusy = false;
                if (isFinishing() || isDestroyed()) return;
                hideComicBusy();
                if (r.error != null) {
                    FileUtils.makeText(MainActivity.this, "导入失败：" + r.error);
                    return;
                }
                if (r.newComics == 0 && r.newShelves == 0 && r.newGroups == 0) {
                    FileUtils.makeText(MainActivity.this, "没有可导入的新数据（书架、漫画与分组均已存在）");
                    return;
                }
                // 刷新书架与漫画列表
                loadBookShelves();
                loadComicsForce(false);
                StringBuilder msg = new StringBuilder();
                msg.append("导入完成：新增 ").append(r.newComics).append(" 本漫画");
                if (r.newShelves > 0) msg.append("、").append(r.newShelves).append(" 个书架");
                if (r.newGroups > 0) msg.append("、").append(r.newGroups).append(" 个分组");
                if (r.skippedComics > 0) msg.append("，").append(r.skippedComics).append(" 本已存在已忽略");
                FileUtils.makeText(MainActivity.this, msg.toString());
            });
        });
    }

    // ==================== 电子书：导入/导出数据 ====================

    // 设置菜单「导出数据（电子书）」：把书架与电子书（含进度/元数据）导出为 txt 到下载目录
    private void exportEbookData() {
        if (isComicBusy()) {
            FileUtils.makeText(this, getString(R.string.comic_busy_wait));
            return;
        }
        File dl = PdfUtils.getOutputDir(this);
        if (dl == null) {
            FileUtils.makeText(this, "无法访问下载目录");
            return;
        }
        final File outFile = new File(dl, "ComicReader_备份电子书_" +
                new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date()) + ".txt");
        // 与漫画侧「导出数据」同一套做法：底部非模态胶囊（带 N/M 进度）+ 后台单线程
        comicBackupBusy = true;
        showComicBusy("正在导出中…");
        comicIoExecutor.execute(() -> {
            EbookDataBackup.ExportResult r = EbookDataBackup.exportData(
                    MainActivity.this, new TxtLibraryManager(MainActivity.this), outFile,
                    (done, total) -> postComicBusyProgress("正在导出中…", done, total));
            comicBusyHandler.post(() -> {
                comicBackupBusy = false;
                if (isFinishing() || isDestroyed()) return;
                hideComicBusy();
                if (r.error != null) {
                    FileUtils.makeText(MainActivity.this, "导出失败：" + r.error);
                } else {
                    FileUtils.makeText(MainActivity.this,
                            "已导出 " + r.bookCount + " 本电子书、" + r.shelfCount + " 个书架、"
                                    + r.groupCount + " 个分组\n" + outFile.getAbsolutePath());
                }
            });
        });
    }

    // 设置菜单「导入数据（电子书）」：打开文件选择器挑选电子书备份 txt
    private void showEbookImportDataDialog() {
        Intent intent = new Intent(this, FileBrowserActivity.class);
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_MODE, FileBrowserActivity.PICK_MODE_TXT);
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_TITLE, "选择电子书备份文件");
        // 默认进入下载目录（导出文件所在位置），方便直接选中
        File dl = PdfUtils.getOutputDir(this);
        if (dl != null) {
            intent.putExtra(FileBrowserActivity.EXTRA_DEFAULT_FOLDER_PATH, dl.getAbsolutePath());
        }
        startActivityForResult(intent, REQUEST_IMPORT_EBOOK_DATA);
    }

    // 处理电子书导入结果：解析 txt 并把书架/电子书还原进软件（已存在的跳过）。
    // 先校验类别，不是电子书备份直接拒绝，避免误导入漫画备份等错误格式。
    private void handleEbookImportDataResult(Intent data) {
        if (data == null) return;
        ArrayList<String> paths = data.getStringArrayListExtra(FileBrowserActivity.EXTRA_SELECTED_PATHS);
        if (paths == null || paths.isEmpty()) return;
        final String picked = paths.get(0);
        if (!picked.toLowerCase().endsWith(".txt")) {
            FileUtils.makeText(this, "请选择有效的备份 txt 文件");
            return;
        }
        final File f = new File(picked);
        if (!f.exists()) {
            FileUtils.makeText(this, "文件不存在：" + picked);
            return;
        }
        // 格式校验：必须是电子书备份，否则拒绝导入
        if (!EbookDataBackup.isBackupFor(f, EbookDataBackup.CATEGORY)) {
            FileUtils.makeText(this, "文件格式不正确，无法导入（这不是电子书备份）");
            return;
        }
        // 与漫画侧「导入数据」同一套做法：底部非模态胶囊（带 N/M 进度）+ 后台单线程
        comicBackupBusy = true;
        showComicBusy("正在导入中…");
        comicIoExecutor.execute(() -> {
            EbookDataBackup.ImportResult r = EbookDataBackup.importData(
                    MainActivity.this, new TxtLibraryManager(MainActivity.this), f,
                    (done, total) -> postComicBusyProgress("正在导入中…", done, total));
            comicBusyHandler.post(() -> {
                comicBackupBusy = false;
                if (isFinishing() || isDestroyed()) return;
                hideComicBusy();
                if (r.error != null) {
                    FileUtils.makeText(MainActivity.this, "导入失败：" + r.error);
                    return;
                }
                if (r.newBooks == 0 && r.newShelves == 0 && r.newGroups == 0) {
                    FileUtils.makeText(MainActivity.this, r.missingBooks > 0
                            ? "没有可导入的新数据（书架、电子书与分组均已存在；另有 " + r.missingBooks
                                    + " 本原始文件已找不到，未能恢复）"
                            : "没有可导入的新数据（书架、电子书与分组均已存在）");
                    return;
                }
                // 刷新电子书书架与列表
                if (ebookFragment != null) ebookFragment.ebookReload();
                StringBuilder msg = new StringBuilder();
                msg.append("导入完成：新增 ").append(r.newBooks).append(" 本电子书");
                if (r.newShelves > 0) msg.append("、").append(r.newShelves).append(" 个书架");
                if (r.newGroups > 0) msg.append("、").append(r.newGroups).append(" 个分组");
                if (r.skippedBooks > 0) msg.append("，").append(r.skippedBooks).append(" 本已存在已忽略");
                if (r.missingBooks > 0) {
                    msg.append("\n").append(r.missingBooks)
                            .append(" 本原始文件已找不到、未能恢复（移动或删除了原文件？）");
                }
                FileUtils.makeText(MainActivity.this, msg.toString());
            });
        });
    }

    // 设置菜单「清除数据」：二次确认后清空全部书架与漫画数据，并刷新当前界面
    private void showClearDataDialog() {
        GlassDialogs.message(this, isDarkMode(), "清除数据",
                "将清空所有书架和漫画数据（含阅读进度、收藏等），此操作不可恢复。确定继续吗？",
                "清除", () -> {
                    comicStorage.clearAllData();
                    // 清空后回到首页（取消当前选中书架），并刷新书架与漫画列表
                    selectedBookShelf = null;
                    loadBookShelves();
                    loadComicsForce(false);
                    FileUtils.makeText(this, "已清除所有书架和漫画数据");
                }, "取消", null);
    }

    /** 设置应用全局昼夜（漫画与电子书共用同一值）。切换时清空漫画侧自定义主题色并立即生效、持久化 */
    public void setAppDarkMode(boolean newMode) {
        // 切换日/夜间：清空全部自定义主题色（背景+文字），恢复默认
        comicStorage.resetAllThemeColors();
        comicStorage.saveDarkModeSetting(newMode);
        applyDarkMode(newMode);
    }

    // 设置菜单中的日间/夜间切换：复用 setAppDarkMode（与电子书侧切换共用同一存储键）
    private void toggleDarkModeFromSettings() {
        setAppDarkMode(!isDarkMode());
    }

    // 记录「关于」弹框正文的测量高度，供「版本记录」弹框对齐高度使用
    private int aboutBodyHeight = 0;

    private void showAboutDialog() {
        boolean dark = isDarkMode();
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        TextView msgTv = new TextView(this);
        msgTv.setText(loadAboutText());
        msgTv.setTextColor(dark ? 0xE6FFFFFF : 0xFF1C1B1F);
        msgTv.setTextSize(15);
        msgTv.setLineSpacing(6, 1);
        body.addView(msgTv);

        // 版本记录：蓝色加粗 + 下划线，明确可点击
        TextView versionLink = new TextView(this);
        String linkText = "版本记录";
        android.text.SpannableString spannable = new android.text.SpannableString(linkText);
        spannable.setSpan(new android.text.style.UnderlineSpan(), 0, linkText.length(), android.text.Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        versionLink.setText(spannable);
        versionLink.setTextColor(dark ? 0x9EFFFFFF : 0xFF1565C0);
        versionLink.setTextSize(15);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (10 * getResources().getDisplayMetrics().density);
        versionLink.setLayoutParams(lp);
        versionLink.setOnClickListener(v -> showVersionHistoryDialog());
        body.addView(versionLink);

        AlertDialog aboutDlg = GlassDialogs.show(this, dark, "关于", body, "确定", null, null, null);
        // 弹框真正布局完成后，记录其正文(body)实际高度，供「版本记录」弹框对齐高度使用
        aboutDlg.setOnShowListener(d -> {
            FrameLayout bc = aboutDlg.findViewById(R.id.glass_body);
            if (bc != null && bc.getChildCount() > 0) {
                aboutBodyHeight = bc.getChildAt(0).getHeight();
            }
        });
    }

    // 显示版本记录弹窗（内容由 res/raw/version_history.txt 维护）
    // 正文用 ScrollView 包裹，高度与「关于」弹框对齐；超出则内部滚动。
    // 底部「确定」按钮改为蓝色超链接样式。
    private void showVersionHistoryDialog() {
        boolean dark = isDarkMode();

        // 目标正文区高度：与「关于」弹框正文一致；未测得时回退为屏高 50%
        final int targetH = aboutBodyHeight > 0
                ? aboutBodyHeight
                : (int) (getResources().getDisplayMetrics().heightPixels * 0.5f);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        TextView tv = new TextView(this);
        tv.setText(loadVersionHistory());
        tv.setTextColor(dark ? 0xE6FFFFFF : 0xFF1C1B1F);
        tv.setTextSize(15);
        tv.setLineSpacing(6, 1);
        tv.setPadding(4, 4, 4, 4);
        scroll.addView(tv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 注意：GlassDialogs 会以 WRAP_CONTENT 重新包裹 body，故 ScrollView 初始按正文全高展开。
        // 必须在 show 之后、onShow 中再将其高度固定为 targetH，使弹框整体高度与「关于」一致；
        // 正文超出 targetH 时在 ScrollView 内部滚动。
        AlertDialog dlg = GlassDialogs.show(this, dark, "版本记录", scroll, "确定", null, null, null);
        dlg.setOnShowListener(dialog -> {
            FrameLayout bc = dlg.findViewById(R.id.glass_body);
            if (bc != null && bc.getChildCount() > 0) {
                View content = bc.getChildAt(0); // 即 ScrollView
                ViewGroup.LayoutParams lp = content.getLayoutParams();
                lp.height = targetH;
                content.setLayoutParams(lp);
            }
            // 正文高度变化后强制窗口按 WRAP_CONTENT 重新测量，确保弹框收缩到与「关于」同高
            Window w = dlg.getWindow();
            if (w != null) {
                WindowManager.LayoutParams attr = w.getAttributes();
                attr.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                w.setAttributes(attr);
            }
            // 「确定」按钮改为超链接蓝色（透明背景 + 蓝色下划线文字）
            Button confirm = dlg.findViewById(R.id.glass_confirm);
            if (confirm != null) {
                confirm.setBackgroundResource(android.R.color.transparent);
                confirm.setTextColor(dark ? 0x9EFFFFFF : 0xFF1565C0);
                confirm.setPaintFlags(confirm.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
            }
        });
    }

    // 从 res/raw/version_history.txt 读取版本记录文本
    private String loadVersionHistory() {
        try {
            InputStream is = getResources().openRawResource(R.raw.version_history);
            BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
            reader.close();
            is.close();
            String text = sb.toString().trim();
            return text.isEmpty() ? "暂无版本记录" : text;
        } catch (Exception e) {
            return "版本记录加载失败";
        }
    }

    // 从 res/raw/about.txt 读取「关于」正文（%VERSION% 占位符替换为当前版本号，与电子书关于一致）
    private String loadAboutText() {
        String ver = "";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            ver = "1.0.0";
        }
        try {
            InputStream is = getResources().openRawResource(R.raw.about);
            BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
            reader.close();
            is.close();
            String text = sb.toString().replace("%VERSION%", ver == null ? "" : ver).trim();
            return text.isEmpty() ? "暂无关于信息" : text;
        } catch (Exception e) {
            return "暂无关于信息";
        }
    }

    private void showSortDialog() {
        // 排序选项展示顺序（2026-10-08 用户要求）：最近阅读在前 / 最近阅读在后 固定为第 1、2 项
        SortType[] options = {
                SortType.TIME_DESC,   // 第 1 项：最近阅读在前（默认）
                SortType.TIME_ASC,    // 第 2 项：最近阅读在后
                SortType.NAME_ASC,    // 按文件名称正序
                SortType.NAME_DESC,   // 按文件名称倒序
                SortType.COUNT_ASC,   // 按页数正序
                SortType.COUNT_DESC   // 按页数倒序
        };
        String[] sortOptions = {
                "最近阅读在前",
                "最近阅读在后",
                "按文件名称正序",
                "按文件名称倒序",
                "按页数从小到大",
                "按页数从大到小"
        };

        // 默认选中当前排序类型（按展示顺序定位，与存储序号解耦）
        int selectedIndex = 0;
        for (int i = 0; i < options.length; i++) {
            if (options[i] == currentSortType) { selectedIndex = i; break; }
        }

        GlassDialogs.singleChoice(this, isDarkMode(), "漫画排序方式", sortOptions, selectedIndex,
                (which) -> {
                    try {
                        // 根据选择更新排序类型
                        currentSortType = options[which];
                        // 保存排序类型（以 SortType 序号为稳定存储值，与展示顺序无关）
                        comicStorage.saveSortType(currentSortType.ordinal());

                        // 执行排序并刷新列表。
                        // 不按 comicList 是否为空做前置判断：分组弹窗可能正开着（组内列表也要跟着重排），
                        // 而且该页可能只有分组没有单本漫画。sortComics 内部对空列表本就是安全的。
                        sortComics(currentSortType);
                        if (comicAdapter != null) comicAdapter.notifyDataSetChanged();
                        // 卡片墙封面依赖于漫画排序，排序变化后同步刷新封面
                        if (ComicStorage.BOOKSHELF_STYLE_CARDWALL.equals(
                                comicStorage.getBookshelfStyle())) {
                            loadShelfCoversInBackground();
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "排序时发生错误", e);
                        FileUtils.makeText(this, "排序失败，请重试");
                    }
                }, "取消", null);
    }

    // 书架排序对话框：按书架名称/观看时间 正序/倒序，收藏的书架始终优先
    private void showBookshelfSortDialog() {
        // 排序选项展示顺序（2026-10-08 用户要求）：与「漫画排序」一致，最近阅读在前/在后 为第 1、2 项
        SortType[] options = {
                SortType.TIME_DESC,   // 第 1 项：最近阅读在前（默认）
                SortType.TIME_ASC,    // 第 2 项：最近阅读在后
                SortType.NAME_ASC,    // 按书架名称正序
                SortType.NAME_DESC,   // 按书架名称倒序
                SortType.COUNT_ASC,   // 按漫画数量正序
                SortType.COUNT_DESC   // 按漫画数量倒序
        };
        String[] sortOptions = {
                "最近阅读在前",
                "最近阅读在后",
                "按书架名称正序",
                "按书架名称倒序",
                "按漫画数量从小到大",
                "按漫画数量从大到小"
        };

        // 默认选中当前书架排序类型（按展示顺序定位，与存储序号解耦）
        int selectedIndex = 0;
        for (int i = 0; i < options.length; i++) {
            if (options[i] == currentBookShelfSortType) { selectedIndex = i; break; }
        }

        GlassDialogs.singleChoice(this, isDarkMode(), "书架排序方式", sortOptions, selectedIndex,
                (which) -> {
                    try {
                        currentBookShelfSortType = options[which];
                        // 保存书架排序设置（以 SortType 序号为稳定存储值，与展示顺序无关）
                        comicStorage.saveBookshelfSortType(currentBookShelfSortType.ordinal());

                        // 立即按新设置重排书架并刷新
                        sortBookShelves(bookShelfList);
                        if (bookShelfAdapter != null) {
                            bookShelfAdapter.notifyDataSetChanged();
                        }
                        // 若当前选中某书架，保持高亮与滚动位置
                        if (selectedBookShelf != null) {
                            bookShelfAdapter.setSelectedShelfId(selectedBookShelf.getId());
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "书架排序时发生错误", e);
                        FileUtils.makeText(this, "书架排序失败，请重试");
                    }
                }, "取消", null);
    }

    // 书架样式选择对话框：原生 / 卡片墙 / 底部Tab，每项带示意图与选中勾
    private void showBookshelfStyleDialog() {
        View content = LayoutInflater.from(getDialogThemedContext(isDarkMode(), false))
                .inflate(R.layout.dialog_bookshelf_style, null);

        View optNative = content.findViewById(R.id.style_option_native);
        View optCardwall = content.findViewById(R.id.style_option_cardwall);
        View optBottomtab = content.findViewById(R.id.style_option_bottomtab);
        RadioButton radioNative = content.findViewById(R.id.style_radio_native);
        RadioButton radioCardwall = content.findViewById(R.id.style_radio_cardwall);
        RadioButton radioBottomtab = content.findViewById(R.id.style_radio_bottomtab);

        // 选中项用左侧蓝色单选圆点标记（原右侧对勾已改为左侧圆点，与「添加漫画」弹框样式一致）
        String current = comicStorage.getBookshelfStyle();
        radioNative.setChecked(ComicStorage.BOOKSHELF_STYLE_NATIVE.equals(current));
        radioCardwall.setChecked(ComicStorage.BOOKSHELF_STYLE_CARDWALL.equals(current));
        radioBottomtab.setChecked(ComicStorage.BOOKSHELF_STYLE_BOTTOMTAB.equals(current));

        AlertDialog dialog = GlassDialogs.show(this, isDarkMode(), "主题", content, null, null, "取消", null);

        optNative.setOnClickListener(v -> {
            applyBookshelfStyle(ComicStorage.BOOKSHELF_STYLE_NATIVE);
            dialog.dismiss();
        });
        optCardwall.setOnClickListener(v -> {
            applyBookshelfStyle(ComicStorage.BOOKSHELF_STYLE_CARDWALL);
            dialog.dismiss();
        });
        optBottomtab.setOnClickListener(v -> {
            applyBookshelfStyle(ComicStorage.BOOKSHELF_STYLE_BOTTOMTAB);
            dialog.dismiss();
        });
    }

    // 视图大小对话框：小(每行4个) / 中(每行3个) / 大(每行2个) / 列表(纵向行式)
    // 与漫画排序对话框同款 GlassDialogs.singleChoice，选项顺序与存储值(0/1/2/3)一一对应
    private void showGridViewSizeDialog() {
        String[] options = {
                "小（每行 4 个）",
                "中（每行 3 个）",
                "大（每行 2 个）",
                "列表"
        };

        int current = comicStorage.loadGridViewSize(); // 0/1/2/3
        int selectedIndex = (current >= 0 && current <= 3) ? current : 1;

        GlassDialogs.singleChoice(this, isDarkMode(), "视图大小", options, selectedIndex,
                (which) -> {
                    try {
                        // which ∈ {0,1,2,3} 直接对应存储值（小/中/大/列表）
                        comicStorage.saveGridViewSize(which);
                        boolean listMode = (which == 3);

                        int newColumnCount = calculateOptimalColumnCount();

                        // 立即刷新当前可见页（与 onConfigurationChanged 同款逻辑，确保即时生效）
                        if (comicRecyclerView != null) {
                            int spacing = getResources().getDimensionPixelSize(R.dimen.comic_item_spacing);
                            int rowSpacing =
                                    getResources().getDimensionPixelSize(R.dimen.comic_row_spacing);
                            if (listMode) {
                                // 列表模式：纵向行式，去掉宫格装饰
                                comicRecyclerView.setLayoutManager(new LinearLayoutManager(MainActivity.this));
                                while (comicRecyclerView.getItemDecorationCount() > 0) {
                                    comicRecyclerView.removeItemDecorationAt(0);
                                }
                                comicRecyclerView.addItemDecoration(new RecyclerView.ItemDecoration() {
                                    @Override
                                    public void getItemOffsets(Rect outRect, View view, RecyclerView parent, RecyclerView.State state) {
                                        outRect.top = rowSpacing / 2;
                                        outRect.bottom = rowSpacing / 2;
                                    }
                                });
                            } else {
                                // 从列表切回宫格时 LayoutManager 仍是 LinearLayoutManager，直接强转会 ClassCastException
                                RecyclerView.LayoutManager lm = comicRecyclerView.getLayoutManager();
                                if (lm instanceof GridLayoutManager) {
                                    ((GridLayoutManager) lm).setSpanCount(newColumnCount);
                                } else {
                                    comicRecyclerView.setLayoutManager(
                                            new GridLayoutManager(MainActivity.this, newColumnCount));
                                }
                                while (comicRecyclerView.getItemDecorationCount() > 0) {
                                    comicRecyclerView.removeItemDecorationAt(0);
                                }
                                comicRecyclerView.addItemDecoration(
                                        new GridSpacingItemDecoration(newColumnCount, spacing, rowSpacing, true));
                            }
                            RecyclerView.Adapter<?> adapter = comicRecyclerView.getAdapter();
                            if (adapter instanceof ComicAdapter) {
                                ((ComicAdapter) adapter).setListMode(listMode);
                                adapter.notifyDataSetChanged();
                            }
                        }

                        // 重绑其余已缓存页面（列数变化会令 BookShelfPagerAdapter 重建 GridLayoutManager）
                        if (comicPagerAdapter != null) {
                            comicPagerAdapter.notifyDataSetChanged();
                        }

                        // 列数变化导致卡片高度变化，重算竖向滚动条长度（与 onConfigurationChanged 一致）
                        updateScrollbarHeight();

                        // 视图大小变化会改变「最近阅读」显示条数（小4/中3/大2），重新拉取续读列表
                        refreshContinueReading();

                        // 浏览模式自己的列表也要跟着换布局（宫格列数 / 列表行距）
                        applyBrowseLayoutMode();
                    } catch (Exception e) {
                        Log.e(TAG, "切换视图大小失败", e);
                    }
                }, "取消", null);
    }

    // 应用书架样式：保存偏好 + 切换适配器样式 + 调整布局约束/高度/滚动条显隐
    private void applyBookshelfStyle(String style) {
        if (style == null) style = ComicStorage.BOOKSHELF_STYLE_NATIVE;
        comicStorage.saveBookshelfStyle(style);
        // 切换主题（书架样式）：清空全部自定义主题色（背景+文字），恢复默认
        comicStorage.resetAllThemeColors();
        if (bookShelfAdapter != null) {
            bookShelfAdapter.setStyle(style);
        }
        updateBookshelfLayoutForStyle(style);
        // updateBookshelfLayoutForStyle 已重置书架条背景为样式默认；此处重铺自定义色（已 resetAll 故回落默认）
        applyCustomComicBackground();
        applyCustomShelfBackground();
        applyCustomComicText();
        applyCustomShelfText();
        // 保持选中态高亮
        if (bookShelfAdapter != null && selectedBookShelf != null) {
            bookShelfAdapter.setSelectedShelfId(selectedBookShelf.getId());
        }
        // 切换到卡片墙时确保封面已加载
        if (ComicStorage.BOOKSHELF_STYLE_CARDWALL.equals(style)) {
            loadShelfCoversInBackground();
        }
        // 切换样式后刷新继续阅读区域（ViewPager2 尺寸变化可能导致首页 holder 回收重建，
        // 续读头部引用失效需重新恢复）
        refreshContinueReading();
    }

    // 根据样式调整书架 RecyclerView / 滚动条 / ViewPager 的约束与尺寸
    private void updateBookshelfLayoutForStyle(String style) {
        if (bookShelfRecyclerView == null || comicViewPager == null) return;
        float density = getResources().getDisplayMetrics().density;

        ConstraintLayout.LayoutParams rvParams =
                (ConstraintLayout.LayoutParams) bookShelfRecyclerView.getLayoutParams();
        ConstraintLayout.LayoutParams vpParams =
                (ConstraintLayout.LayoutParams) comicViewPager.getLayoutParams();

        boolean cardwall = ComicStorage.BOOKSHELF_STYLE_CARDWALL.equals(style);
        boolean bottomtab = ComicStorage.BOOKSHELF_STYLE_BOTTOMTAB.equals(style);

        // 注：悬浮球（添加漫画按钮）位置由拖拽逻辑自由控制，不再随样式改变约束位置。

        // 默认（非底部Tab）：清除胶囊导航条容器样式
        bookShelfRecyclerView.setBackgroundResource(0);
        // 同步清除滚动条容器背景（自定义书架色曾染到此处，切主题/样式时必须回落默认）
        if (bookShelfScrollbarContainer != null) bookShelfScrollbarContainer.setBackgroundResource(0);
        bookShelfRecyclerView.setPadding((int) (8 * density), 0, (int) (8 * density), 0);
        rvParams.leftMargin = 0;
        rvParams.rightMargin = 0;
        rvParams.bottomMargin = 0;

        if (bottomtab) {
            // 书架移到底部，漫画区顶到工具栏下方
            // 胶囊导航条：悬浮容器背景 + 左右内缩 + 上下内边距让药丸居中
            if (bookShelfScrollbarContainer != null) {
                bookShelfScrollbarContainer.setVisibility(View.GONE);
            }
            rvParams.height = (int) (55 * density);
            rvParams.topToTop = ConstraintLayout.LayoutParams.UNSET;
            rvParams.topToBottom = ConstraintLayout.LayoutParams.UNSET;
            rvParams.bottomToTop = ConstraintLayout.LayoutParams.UNSET;
            rvParams.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID;
            rvParams.leftMargin = (int) (12 * density);
            rvParams.rightMargin = (int) (12 * density);
            // 底部留出 margin，让胶囊条浮在系统底部导航栏上方，避免误触
            rvParams.bottomMargin = (int) (3 * density);
            bookShelfRecyclerView.setLayoutParams(rvParams);
            // 胶囊导航条容器外观：悬浮背景（日间白底 / 夜间深底）+ 上下内边距让药丸居中
            bookShelfRecyclerView.setBackgroundResource(isDarkMode()
                    ? R.drawable.shelf_capsule_bar_bg : R.drawable.shelf_capsule_bar_bg_light);
            bookShelfRecyclerView.setPadding((int) (12 * density), (int) (6 * density),
                    (int) (12 * density), (int) (6 * density));

            // 关键修复：ViewPager2 的 bottom 必须锚到【不依赖自身的视图】(此处为底部固定高度的书架)，
            // 绝不能锚到 bookshelf_divider —— 因 showShelfDivider 会把 divider.top 设为
            // comic_view_pager.bottom，二者形成循环依赖，ConstraintLayout 求解出偏小的高度，
            // 且每次重布局(弹菜单/切昼夜)误差累积，表现就是"列表区高度越来越小"。
            // divider 仍夹在 ViewPager2 与书架之间即可。
            vpParams.topToBottom = R.id.toolbar;
            vpParams.bottomToTop = R.id.bookshelf_recycler_view;
            vpParams.bottomToBottom = ConstraintLayout.LayoutParams.UNSET;
            comicViewPager.setLayoutParams(vpParams);

            // 分隔线：放在漫画区底部与胶囊条顶部之间
            showShelfDivider(R.id.comic_view_pager, R.id.bookshelf_recycler_view);
        } else if (cardwall) {
            // 书架在顶部（更高），隐藏自定义滚动条，漫画区顶到书架下方
            if (bookShelfScrollbarContainer != null) {
                bookShelfScrollbarContainer.setVisibility(View.GONE);
            }
            rvParams.height = (int) (120 * density);
            rvParams.topToTop = ConstraintLayout.LayoutParams.UNSET;
            rvParams.topToBottom = R.id.toolbar;
            rvParams.bottomToTop = ConstraintLayout.LayoutParams.UNSET;
            rvParams.bottomToBottom = ConstraintLayout.LayoutParams.UNSET;
            bookShelfRecyclerView.setLayoutParams(rvParams);

            vpParams.topToBottom = R.id.bookshelf_divider;
            vpParams.bottomToTop = ConstraintLayout.LayoutParams.UNSET;
            vpParams.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID;
            comicViewPager.setLayoutParams(vpParams);

            // 分隔线：放在书架条底部与漫画区顶部之间
            showShelfDivider(R.id.bookshelf_recycler_view, R.id.comic_view_pager);
        } else {
            // 原生：书架在顶部（70dp），显示滚动条，漫画区顶到滚动条下方
            if (bookShelfScrollbarContainer != null) {
                bookShelfScrollbarContainer.setVisibility(View.VISIBLE);
            }
            rvParams.height = (int) (70 * density);
            rvParams.topToTop = ConstraintLayout.LayoutParams.UNSET;
            rvParams.topToBottom = R.id.toolbar;
            rvParams.bottomToTop = R.id.bookshelf_scrollbar_container;
            rvParams.bottomToBottom = ConstraintLayout.LayoutParams.UNSET;
            bookShelfRecyclerView.setLayoutParams(rvParams);

            vpParams.topToBottom = R.id.bookshelf_scrollbar_container;
            vpParams.bottomToTop = ConstraintLayout.LayoutParams.UNSET;
            vpParams.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID;
            comicViewPager.setLayoutParams(vpParams);

            // 原生样式：在滚动条容器与漫画区之间加一条分隔线，区分两个区域
            showShelfDivider(R.id.bookshelf_scrollbar_container, R.id.comic_view_pager);
        }

        // 切换书架样式后，把悬浮球夹紧回漫画区域（避免留在书架 / 胶囊区域）
        clampFabToComicArea();
    }

    // 返回随昼夜切换的 Material 主题上下文，用于 inflate 弹框自定义视图。
    // 关键：自定义视图若用 Activity 上下文 inflate，?attr/textColorPrimary 会解析为
    // AppCompat 浅色默认值（白），在日间白底弹框上变成“白底白字”不可见；用此上下文可让
    // 文字/图标颜色随弹框明暗主题正确解析。
    private Context getDialogThemedContext(boolean dark, boolean bottomSheet) {
        int theme = bottomSheet
                ? (dark ? R.style.ThemeOverlay_App_BottomSheet : R.style.ThemeOverlay_App_BottomSheet_Light)
                : (dark ? R.style.ThemeOverlay_App_MaterialDialog : R.style.ThemeOverlay_App_MaterialDialog_Light);
        return new ContextThemeWrapper(this, theme);
    }

    // 在书架区与漫画区之间显示一条 1dp 分隔线，topAnchor 为分隔线上方视图、bottomAnchor 为下方视图
    private void showShelfDivider(int topAnchor, int bottomAnchor) {
        if (bookshelfDivider == null) return;
        ConstraintLayout.LayoutParams dp =
                (ConstraintLayout.LayoutParams) bookshelfDivider.getLayoutParams();
        dp.topToTop = ConstraintLayout.LayoutParams.UNSET;
        dp.bottomToBottom = ConstraintLayout.LayoutParams.UNSET;
        dp.topToBottom = topAnchor;
        dp.bottomToTop = bottomAnchor;
        dp.leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID;
        dp.rightToRight = ConstraintLayout.LayoutParams.PARENT_ID;
        bookshelfDivider.setLayoutParams(dp);
        // 分隔线颜色随昼夜自适应：夜间用偏亮灰、日间用偏暗灰，保证在黑/白背景上都清晰
        int dividerColor = ContextCompat.getColor(this,
                isDarkMode() ? R.color.regionDividerDark : R.color.regionDividerLight);
        bookshelfDivider.setBackgroundColor(dividerColor);
        bookshelfDivider.setVisibility(View.VISIBLE);
    }

    // 核心排序逻辑 - 支持传入列表参数
    private void sortComics(List<Comic> comicsToSort, SortType sortType) {
        if (comicsToSort == null || comicsToSort.isEmpty()) return;

        // 先按收藏状态排序，收藏的排在前面
        List<Comic> favoriteComics = new ArrayList<>();
        List<Comic> normalComics = new ArrayList<>();

        for (Comic comic : comicsToSort) {
            if (comic.isFavorite()) {
                favoriteComics.add(comic);
            } else {
                normalComics.add(comic);
            }
        }

        // 对收藏的漫画和普通漫画分别排序
        // ★每个分支都追加「确定性次键」（COMIC_NAME_TIE_BREAK / COMIC_ID_TIE_BREAK）：
        //   排序主键完全相同的条目必须有固定先后，否则谁在前取决于当前的装载顺序 ——
        //   同一秒导入、又都没读过的一批漫画（lastReadTime 一模一样）在重启 / 刷新 / 批量拖动
        //   之后就可能换位（2026-10-26 用户反馈）。次键只在主键相等时生效，不影响正常排序。
        Comparator<Comic> comparator;
        switch (sortType) {
            case NAME_ASC:
                // 按名称正序（自然排序：数字按数值大小，10<11<99<100）
                comparator = (c1, c2) -> NATURAL_NAME_COMPARATOR.compare(c1.getTitle(), c2.getTitle());
                comparator = comparator.thenComparing(COMIC_ID_TIE_BREAK);
                break;

            case NAME_DESC:
                // 按名称倒序（自然排序的反向）
                comparator = (c1, c2) -> NATURAL_NAME_COMPARATOR.compare(c2.getTitle(), c1.getTitle());
                comparator = comparator.thenComparing(COMIC_ID_TIE_BREAK);
                break;

            case TIME_ASC:
                // 按观看时间正序（最早阅读在前）；时间相同 → 名称自然序
                comparator = (c1, c2) -> Long.compare(c1.getLastReadTime(), c2.getLastReadTime());
                comparator = comparator.thenComparing(COMIC_NAME_TIE_BREAK)
                        .thenComparing(COMIC_ID_TIE_BREAK);
                break;

            case TIME_DESC:
                // 按观看时间倒序（最近阅读在前）；时间相同 → 名称自然序
                comparator = (c1, c2) -> Long.compare(c2.getLastReadTime(), c1.getLastReadTime());
                comparator = comparator.thenComparing(COMIC_NAME_TIE_BREAK)
                        .thenComparing(COMIC_ID_TIE_BREAK);
                break;

            case COUNT_ASC:
                // 按页数正序（页数少的在前）；页数相同 → 名称自然序
                comparator = (c1, c2) -> Integer.compare(c1.getTotalPages(), c2.getTotalPages());
                comparator = comparator.thenComparing(COMIC_NAME_TIE_BREAK)
                        .thenComparing(COMIC_ID_TIE_BREAK);
                break;

            case COUNT_DESC:
                // 按页数倒序（页数多的在前）；页数相同 → 名称自然序
                comparator = (c1, c2) -> Integer.compare(c2.getTotalPages(), c1.getTotalPages());
                comparator = comparator.thenComparing(COMIC_NAME_TIE_BREAK)
                        .thenComparing(COMIC_ID_TIE_BREAK);
                break;

            default:
                comparator = (c1, c2) -> NATURAL_NAME_COMPARATOR.compare(c1.getTitle(), c2.getTitle());
                comparator = comparator.thenComparing(COMIC_ID_TIE_BREAK);
                break;
        }
        Collections.sort(favoriteComics, comparator);
        Collections.sort(normalComics, comparator);

        // 清空原列表，先添加收藏的漫画，再添加普通漫画
        comicsToSort.clear();
        comicsToSort.addAll(favoriteComics);
        comicsToSort.addAll(normalComics);
    }

    // 重载方法，用于直接排序当前显示的列表。
    // 分组与漫画按同一规则混排，所以排序方式要同步给适配器并让它重算显示顺序（收藏切换也走这里）。
    private void sortComics(SortType sortType) {
        sortComics(comicList, sortType);
        if (comicAdapter != null) {
            comicAdapter.setSortType(sortType.ordinal()); // 内部按需 invalidate
            comicAdapter.refreshMixedOrder();
        }
        // 分组弹窗正开着时，组内列表也按同一规则重排（分组内排序与书架保持一致）。
        // 注意适配器内部会按自己的 sortType 重排显示顺序，所以这里必须先同步 sortType，
        // 否则无论 groupComicList 怎么排，列表仍按适配器的旧 sortType（默认名称正序）显示。
        if (groupAdapter != null) {
            groupAdapter.setSortType(sortType.ordinal());
        }
        if (currentGroup != null && groupAdapter != null) {
            sortComics(groupComicList, sortType);
            groupAdapter.refreshMixedOrder();
            updateGroupHeader();
        }
    }

    // 设置全屏模式，隐藏状态栏和底部手势提示线
    private void updateScrollbarThumbPosition(float scrollRatio) {
        if (scrollbarThumb != null && verticalScrollbar != null) {
            // 确保在UI线程中执行
            runOnUiThread(() -> {
                // 使用post确保在布局完成后获取准确的高度
                verticalScrollbar.post(() -> {
                    try {
                        // 获取滚动条容器的实际高度
                        int scrollbarHeight = verticalScrollbar.getHeight();
                        if (scrollbarHeight <= 0) return;

                        // 获取滚动位置标记的高度
                        int thumbHeight = scrollbarThumb.getHeight();
                        if (thumbHeight <= 0) return;

                        // 计算可用轨道高度（减去标记高度的一半作为边界调整）
                        int trackHeight = scrollbarHeight - thumbHeight;

                        if (trackHeight > 0) {
                            // 确保滚动比例在有效范围内
                            float safeScrollRatio = Math.max(0.0f, Math.min(1.0f, scrollRatio));

                            // 计算并设置标记位置
                            float thumbPosition = safeScrollRatio * trackHeight;
                            scrollbarThumb.setTranslationY(thumbPosition);

                            // 调试信息
                            Log.i(TAG, "滚动条更新 - 比例: " + safeScrollRatio +
                                    ", 轨道高度: " + trackHeight +
                                    ", 标记位置: " + thumbPosition);
                        }
                    } catch (Exception e) {
                        Log.i(TAG, "更新滚动条位置时出错: " + e.getMessage());
                    }
                });
            });
        }
    }

    // 根据 scrollbarOnRight 设置滚动条贴屏幕左侧还是右侧
    private void applyScrollbarSide() {
        if (scrollbarContainer == null) return;
        ConstraintLayout.LayoutParams lp =
                (ConstraintLayout.LayoutParams) scrollbarContainer.getLayoutParams();
        if (scrollbarOnRight) {
            lp.leftToLeft = ConstraintLayout.LayoutParams.UNSET;
            lp.rightToRight = ConstraintLayout.LayoutParams.PARENT_ID;
        } else {
            lp.rightToRight = ConstraintLayout.LayoutParams.UNSET;
            lp.leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID;
        }
        scrollbarContainer.setLayoutParams(lp);
    }

    // 按漫画区（comic_view_pager）实际高度，将垂直滚动条高度设为 80% 并居中。
    // 说明：ConstraintLayout 的 layout_constraintHeight_percent 锚点必须是 parent（全高，会含
    // toolbar+书架），无法基于漫画区高度取 80%；故用代码动态设固定高度，配合 top/bottom 约束
    // + verticalBias=0.5 实现「占漫画区 80% 高度、居中」。
    private void updateScrollbarHeight() {
        if (scrollbarContainer == null || comicViewPager == null) return;
        scrollbarContainer.post(() -> {
            int totalH = comicViewPager.getHeight();
            if (totalH <= 0) return;
            int targetH = (int) (totalH * 0.8f);
            ConstraintLayout.LayoutParams lp =
                    (ConstraintLayout.LayoutParams) scrollbarContainer.getLayoutParams();
            if (lp.height != targetH) {
                lp.height = targetH;
                lp.verticalBias = 0.5f;
                scrollbarContainer.setLayoutParams(lp);
            }
        });
    }

    private void setupScrollbar() {
        // 首页按钮点击事件
        firstPageButton.setOnClickListener(v -> {
            RecyclerView rv = getActiveComicRecyclerView();
            if (rv != null) {
                rv.scrollToPosition(0);
            }
            // 按钮点击后保持滚动条可见 3 秒
            scrollbarHideHandler.removeCallbacks(scrollbarHideRunnable);
            scrollbarContainer.setVisibility(View.VISIBLE);
            scrollbarHideHandler.postDelayed(scrollbarHideRunnable, 3000);
            Log.i(TAG, "滚动到首页");
        });

        // 底部按钮点击事件
        lastPageButton.setOnClickListener(v -> {
            RecyclerView rv = getActiveComicRecyclerView();
            ComicAdapter adapter = getActiveComicAdapter();
            if (rv != null && adapter != null && adapter.getItemCount() > 0) {
                rv.scrollToPosition(adapter.getItemCount() - 1);
            }
            // 按钮点击后保持滚动条可见 3 秒
            scrollbarHideHandler.removeCallbacks(scrollbarHideRunnable);
            scrollbarContainer.setVisibility(View.VISIBLE);
            scrollbarHideHandler.postDelayed(scrollbarHideRunnable, 3000);
            Log.i(TAG, "滚动到底部");
        });

        // 切换滚动条在屏幕左右位置的按钮
        scrollbarSwapButton.setOnClickListener(v -> {
            scrollbarOnRight = !scrollbarOnRight;
            applyScrollbarSide();
            comicStorage.saveScrollbarOnRight(scrollbarOnRight);
            // 保持滚动条可见 3 秒
            scrollbarHideHandler.removeCallbacks(scrollbarHideRunnable);
            scrollbarContainer.setVisibility(View.VISIBLE);
            scrollbarHideHandler.postDelayed(scrollbarHideRunnable, 3000);
            Log.i(TAG, "滚动条切换到" + (scrollbarOnRight ? "右侧" : "左侧"));
        });

        // 设置滚动条的触摸监听器
        verticalScrollbar.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN || event.getAction() == MotionEvent.ACTION_MOVE) {
                // 动态获取当前页已绑定的 RecyclerView/Adapter，避免依赖可能为 null 的字段
                RecyclerView rv = getActiveComicRecyclerView();
                ComicAdapter adapter = getActiveComicAdapter();
                if (rv == null || adapter == null) return false;
                // 触摸时保持滚动条可见
                scrollbarHideHandler.removeCallbacks(scrollbarHideRunnable);
                scrollbarContainer.setVisibility(View.VISIBLE);
                // 计算触摸位置相对于滚动条的比例
                float scrollY = event.getY();
                float scrollHeight = verticalScrollbar.getHeight();
                float scrollRatio = scrollY / scrollHeight;

                // 根据比例滚动RecyclerView
                int itemCount = adapter.getItemCount();
                if (itemCount > 0) {
                    int targetPosition = (int) (scrollRatio * itemCount);
                    // 确保不超出范围
                    targetPosition = Math.max(0, Math.min(targetPosition, itemCount - 1));
                    rv.scrollToPosition(targetPosition);

                    // 同时更新滚动位置标记
                    updateScrollbarThumbPosition(scrollRatio);
                }
                return true;
            } else if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                // 松手后 3 秒隐藏
                scrollbarHideHandler.removeCallbacks(scrollbarHideRunnable);
                scrollbarHideHandler.postDelayed(scrollbarHideRunnable, 3000);
            }
            return false;
        });

        // 注意：RecyclerView 的滚动监听由 BookShelfPagerAdapter 在每页设置，
        // 通过 onPageScrolled 回调同步滚动条位置。

        Log.i(TAG, "滚动条功能已设置完成");
    }

    // ==================== 书架条左右滚动提示箭头 ====================

    /**
     * 书架条内容超出屏宽（书架放不下、可左右滑）时在两端显示箭头提示；点击滚动约一屏。
     * 箭头叠在书架条之上（XML 里声明在 bookshelf_recycler_view 之后），上下端约束到书架条本身，
     * 三种书架样式（原生 / 卡片墙 / 底部胶囊）的高度与位置变化都会自动跟随。
     */
    private void setupShelfArrows() {
        if (bookShelfRecyclerView == null) return;
        // 滑动过程中随时评估（滚到两端时对应箭头消失、反向箭头出现）
        bookShelfRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                updateShelfArrows();
            }
        });
        // 书架增删只引起布局、不触发 onScrolled：用全局布局回调兜底（post 出去，避免在布局过程中改可见性）
        bookShelfRecyclerView.getViewTreeObserver().addOnGlobalLayoutListener(
                () -> bookShelfRecyclerView.post(this::updateShelfArrows));
        if (bookShelfArrowLeft != null) {
            bookShelfArrowLeft.setOnClickListener(v -> {
                int step = shelfArrowStep();
                if (step > 0) bookShelfRecyclerView.smoothScrollBy(-step, 0);
            });
        }
        if (bookShelfArrowRight != null) {
            bookShelfArrowRight.setOnClickListener(v -> {
                int step = shelfArrowStep();
                if (step > 0) bookShelfRecyclerView.smoothScrollBy(step, 0);
            });
        }
        bookShelfRecyclerView.post(this::updateShelfArrows);
    }

    /** 点一次箭头的滚动距离：约一屏（留一点重叠，便于对照位置） */
    private int shelfArrowStep() {
        if (bookShelfRecyclerView == null) return 0;
        int w = bookShelfRecyclerView.getWidth();
        if (w <= 0) return 0;
        return Math.max(1, (int) (w * 0.85f));
    }

    /** 按「当前能否左右滑」刷新两侧箭头显隐；书架全部放得下时两个都隐藏 */
    private void updateShelfArrows() {
        if (bookShelfArrowLeft == null || bookShelfArrowRight == null) return;
        if (bookShelfRecyclerView == null || bookShelfRecyclerView.getLayoutManager() == null) return;
        boolean canLeft = bookShelfRecyclerView.canScrollHorizontally(-1);
        boolean canRight = bookShelfRecyclerView.canScrollHorizontally(1);
        bookShelfArrowLeft.setVisibility(canLeft ? View.VISIBLE : View.GONE);
        bookShelfArrowRight.setVisibility(canRight ? View.VISIBLE : View.GONE);
    }

    // 书架水平滚动条：设置
    private void setupBookShelfScrollbar() {
        if (bookShelfScrollbarTrack == null || bookShelfList == null) return;

        bookShelfScrollbarTrack.post(() -> {
            try {
                int trackWidth = bookShelfScrollbarTrack.getWidth();
                if (trackWidth <= 0) return;

                int shelfCount = bookShelfList.size();
                if (shelfCount == 0) {
                    bookShelfScrollbarThumb.setVisibility(View.GONE);
                    return;
                }
                bookShelfScrollbarThumb.setVisibility(View.VISIBLE);

                // 设置滑块固定宽度 32dp
                int thumbW = (int) (getResources().getDisplayMetrics().density * 32);
                ViewGroup.LayoutParams lp = bookShelfScrollbarThumb.getLayoutParams();
                if (lp != null) {
                    lp.width = thumbW;
                    bookShelfScrollbarThumb.setLayoutParams(lp);
                }

                // 更新滑块位置
                updateBookShelfScrollbar();

                // 箭头按钮：跳到首尾（立即定位，不用平滑动画）
                bookShelfScrollbarLeft.setOnClickListener(v -> {
                    bookShelfLayoutManager.scrollToPositionWithOffset(0, 0);
                    Log.i(TAG, "书架滚动条：跳到第一个书架");
                });
                bookShelfScrollbarRight.setOnClickListener(v -> {
                    if (bookShelfAdapter.getItemCount() > 0) {
                        int lastPos = bookShelfAdapter.getItemCount() - 1;
                        bookShelfLayoutManager.scrollToPositionWithOffset(lastPos, 0);
                    }
                    Log.i(TAG, "书架滚动条：跳到最后一个书架");
                });

                // 拖动节流：50ms 最多执行一次，避免事件过于频繁
                final int[] lastTargetPos = {-1};
                final long[] lastScrollTime = {0L};
                final int SCROLL_THROTTLE_MS = 50;

                // 触摸层：拖动滑块 + 点击轨道跳转
                bookShelfScrollbarTouch.setOnTouchListener((v, event) -> {
                    try {
                        int action = event.getAction();
                        float x = event.getX();

                        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                            float ratio = Math.max(0f, Math.min(1f, x / trackWidth));
                            int targetPos = (int) (ratio * Math.max(1, shelfCount - 1));
                            bookShelfRecyclerView.smoothScrollToPosition(targetPos);

                            // 更新滑块位置
                            int maxTransX = trackWidth - thumbW;
                            float transX = ratio * maxTransX;
                            bookShelfScrollbarThumb.setTranslationX(transX);
                            return true;
                        }
                    } catch (Exception e) {
                        Log.i(TAG, "书架滚动条触摸出错: " + e.getMessage());
                    }
                    return false;
                });

                // 监听书架RecyclerView滚动，同步滑块位置
                bookShelfRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                    @Override
                    public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                        super.onScrolled(rv, dx, dy);
                        updateBookShelfScrollbar();
                    }
                });

                Log.i(TAG, "书架水平滚动条设置完成，书架数: " + shelfCount);
            } catch (Exception e) {
                Log.i(TAG, "setupBookShelfScrollbar 出错: " + e.getMessage());
            }
        });
    }

    // 书架水平滚动条：更新滑块位置
    private void updateBookShelfScrollbar() {
        try {
            if (bookShelfScrollbarTrack == null || bookShelfScrollbarThumb == null) return;
            int trackWidth = bookShelfScrollbarTrack.getWidth();
            int thumbWidth = bookShelfScrollbarThumb.getWidth();
            if (trackWidth <= 0 || thumbWidth <= 0) return;

            RecyclerView.LayoutManager lm = bookShelfRecyclerView.getLayoutManager();
            if (!(lm instanceof LinearLayoutManager)) return;
            LinearLayoutManager ll = (LinearLayoutManager) lm;

            int first = ll.findFirstVisibleItemPosition();
            int last = ll.findLastVisibleItemPosition();
            if (first < 0) first = 0;
            int itemCount = bookShelfAdapter.getItemCount();
            if (itemCount <= 0) return;

            // 用中间位置计算比例
            int center = (first + Math.min(last, itemCount - 1)) / 2;
            float ratio = (float) center / Math.max(1, itemCount - 1);

            int maxTransX = trackWidth - thumbWidth;
            float transX = ratio * maxTransX;
            bookShelfScrollbarThumb.setTranslationX(transX);
        } catch (Exception e) {
            Log.i(TAG, "updateBookShelfScrollbar 出错: " + e.getMessage());
        }
    }

    private void applyDarkMode(boolean darkMode) {
        if (darkMode) {
            // 应用深色模式
            getWindow().getDecorView().setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));

            // 设置容器背景色
            ConstraintLayout container = findViewById(R.id.container);
            if (container != null) {
                container.setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));
            }

            // 设置下拉刷新布局背景色
            if (swipeRefreshLayout != null) {
                swipeRefreshLayout.setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));
            }

            // 设置书架RecyclerView背景色（胶囊导航随昼夜用悬浮 drawable，其余铺纯色）
            applyBookshelfBarBackground(true);

            // 设置书架适配器深色模式
            if (bookShelfAdapter != null) {
                bookShelfAdapter.setDarkMode(true);
                bookShelfAdapter.notifyDataSetChanged();
            }

            // 设置漫画适配器深色模式（通过 adapter 更新所有页面）
            if (comicPagerAdapter != null) {
                comicPagerAdapter.applyDarkModeToAll(true);
            }
        } else {
            // 应用浅色模式
            getWindow().getDecorView().setBackgroundColor(ContextCompat.getColor(this, android.R.color.white));

            // 设置容器背景色
            ConstraintLayout container = findViewById(R.id.container);
            if (container != null) {
                container.setBackgroundColor(ContextCompat.getColor(this, android.R.color.white));
            }

            // 设置下拉刷新布局背景色
            if (swipeRefreshLayout != null) {
                swipeRefreshLayout.setBackgroundColor(ContextCompat.getColor(this, android.R.color.white));
            }

            // 设置书架RecyclerView背景色（胶囊导航随昼夜用悬浮 drawable，其余铺纯色）
            applyBookshelfBarBackground(false);

            // 设置书架适配器浅色模式
            if (bookShelfAdapter != null) {
                bookShelfAdapter.setDarkMode(false);
                bookShelfAdapter.notifyDataSetChanged();
            }

            // 设置漫画适配器浅色模式（通过 adapter 更新所有页面）
            if (comicPagerAdapter != null) {
                comicPagerAdapter.applyDarkModeToAll(false);
            }
        }
        // 重新应用自定义漫画区/书架区背景与文字色（切昼夜后回落默认，按需覆盖）
        applyCustomComicBackground();
        applyCustomShelfBackground();
        applyCustomComicText();
        applyCustomShelfText();
        // 分组弹窗页背景跟随漫画区底色（未自定义时按昼夜黑/白）
        applyGroupOverlayBackground();
        // 切昼夜后刷新「最近阅读」头部（防止切换日/夜间时续读区丢失）
        refreshContinueReading();
        // 电子书 Tab 与漫画共用同一昼夜值：全局变化时同步刷新书架主题，保持「一起变化」
        if (ebookFragment != null) {
            ebookFragment.applyEbookTheme();
        }
        // 浏览模式：容器背景 / 顶部文字色 / 条目配色（项目无 values-night，昼夜只能代码切）
        if (browseMode) refreshBrowseTheme();
    }

    // 按昼夜与当前书架样式设置书架容器（bookShelfRecyclerView）背景：
    // - 胶囊导航（bottomtab）：使用悬浮胶囊 drawable，日间白底浅灰描边、夜间深底描边，
    //   与首开（applyDarkMode 纯白偶然覆盖）观感一致，且不再因 setBackgroundResource(0)/纯色被改回夜间深色。
    // - 其余样式（原生/卡片墙）：铺满页面的纯色（黑/白），由容器背景统一托底。
    private void applyBookshelfBarBackground(boolean darkMode) {
        if (bookShelfRecyclerView == null) return;
        boolean bottomtab = bookShelfAdapter != null
                && ComicStorage.BOOKSHELF_STYLE_BOTTOMTAB.equals(bookShelfAdapter.getStyle());
        if (bottomtab) {
            bookShelfRecyclerView.setBackgroundResource(darkMode
                    ? R.drawable.shelf_capsule_bar_bg : R.drawable.shelf_capsule_bar_bg_light);
        } else {
            bookShelfRecyclerView.setBackgroundColor(ContextCompat.getColor(this,
                    darkMode ? android.R.color.black : android.R.color.white));
        }
        // 用户自定义书架区背景色优先级最高：覆盖书架列表背景
        applyCustomShelfBackground();
    }

    // 自定义书架区背景色：用户设置过（-1 表示未设置，跟随昼夜）时，仅覆盖书架列表区域，
    // 不改变横向滚动条容器（原生主题下滚动条保持默认昼夜底色，不随书架色变化）
    private void applyCustomShelfBackground() {
        int c = comicStorage.loadBookshelfBgColor();
        if (c == -1) return;
        if (bookShelfRecyclerView != null) bookShelfRecyclerView.setBackgroundColor(c);
    }

    // 自定义漫画区背景色：用户设置过（-1 表示未设置，跟随昼夜）时，覆盖漫画列表（ViewPager）各页背景。
    // 注意：ViewPager 的碎片（swipeRefreshLayout）会盖住 comicViewPager 自身背景，故需逐页设置。
    private void applyCustomComicBackground() {
        int c = comicStorage.loadComicBgColor();
        if (comicViewPager != null) {
            // 同时给 ViewPager 自身设色（碎片未铺满时兜底）
            if (c == -1) comicViewPager.setBackgroundResource(0);
            else comicViewPager.setBackgroundColor(c);
        }
        if (comicPagerAdapter != null) {
            comicPagerAdapter.setCustomComicBackground(c);
        }
    }

    // 自定义书架区文字色：用户设置过（-1 表示未设置，跟随主题）时，覆盖书架列表文字
    private void applyCustomShelfText() {
        int c = comicStorage.loadBookshelfTextColor();
        if (bookShelfAdapter != null) {
            bookShelfAdapter.setCustomTextColor(c);
        }
    }

    // 自定义漫画区文字色：用户设置过（-1 表示未设置，跟随主题）时，覆盖漫画列表文字
    private void applyCustomComicText() {
        int c = comicStorage.loadComicTextColor();
        if (comicPagerAdapter != null) {
            comicPagerAdapter.setCustomComicText(c);
        }
    }

    // 打开调色盘：分别设置「书架区 / 漫画区 / 阅读区」三处背景颜色
    // 书架区与漫画区立即生效；阅读区在进入阅读页（或切昼夜）时由 applyBackgroundMode 应用
    private void openColorPicker() {
        ColorPickerDialog dialog = new ColorPickerDialog(
                this,
                comicStorage.loadBookshelfBgColor(), comicStorage.loadBookshelfTextColor(),
                comicStorage.loadComicBgColor(), comicStorage.loadComicTextColor(),
                comicStorage.loadReaderBgColor(), comicStorage.loadReaderTextColor(),
                (target, mode, color) -> {
                    switch (target) {
                        case ColorPickerDialog.TARGET_BOOKSHELF:
                            if (mode == ColorPickerDialog.MODE_TEXT) {
                                comicStorage.saveBookshelfTextColor(color);
                                applyCustomShelfText();
                            } else {
                                comicStorage.saveBookshelfBgColor(color);
                                applyCustomShelfBackground();
                            }
                            if (bookShelfAdapter != null) bookShelfAdapter.notifyDataSetChanged();
                            break;
                        case ColorPickerDialog.TARGET_COMIC:
                            if (mode == ColorPickerDialog.MODE_TEXT) {
                                comicStorage.saveComicTextColor(color);
                                applyCustomComicText();
                            } else {
                                comicStorage.saveComicBgColor(color);
                                applyCustomComicBackground();
                            }
                            break;
                        case ColorPickerDialog.TARGET_READER:
                            // 阅读区背景/文字在下次打开或切昼夜时由 ReaderActivity.applyBackgroundMode 应用
                            if (mode == ColorPickerDialog.MODE_TEXT) {
                                comicStorage.saveReaderTextColor(color);
                            } else {
                                comicStorage.saveReaderBgColor(color);
                            }
                            break;
                    }
                });
        dialog.show();
    }

    /**
     * 统一选择器入口：合并"添加漫画"与"导入书架"。
     * 用户在 FileBrowserActivity 中长按/点选条目，并选择"添加为漫画"或"导入为新书架"。
     */
    private void openUnifiedPicker() {
        // 注意：此处不再用 hasFullFileAccess 拦截。原“添加漫画”（openFileBrowser）本就
        // 无条件打开浏览器，合并后不应把“导入书架”的“管理所有文件”门槛套到整个选择器上，
        // 否则未授予该权限的设备点“添加漫画”会变成走权限流程、文件浏览器根本打不开。
        // 浏览/选择阶段无需该权限；真正需要枚举全部文件类型时由浏览器内部按需提示。
        Intent intent = new Intent(this, FileBrowserActivity.class);

        // 优先使用智能推荐的目录路径（记住上次添加/导入位置）
        String recommendedPath = comicStorage.getSmartRecommendedPath();
        if (recommendedPath != null) {
            intent.putExtra(FileBrowserActivity.EXTRA_DEFAULT_FOLDER_PATH, recommendedPath);
        } else {
            String defaultFolderPath = comicStorage.getDefaultFolderPath();
            if (defaultFolderPath != null) {
                intent.putExtra(FileBrowserActivity.EXTRA_DEFAULT_FOLDER_PATH, defaultFolderPath);
            }
        }

        // 统一使用 REQUEST_ADD_COMIC 作为回传请求码
        intent.putExtra("REQUEST_CODE", REQUEST_ADD_COMIC);
        // 当前所在书架名：选择页据此在确认框里提供「同时新建分组：Y」选项（★选项文案本身不显示书架名）；
        // 首页（selectedBookShelf == null）不传，选择页也就不会显示该选项（没有书架可挂）。
        if (selectedBookShelf != null && !TextUtils.isEmpty(selectedBookShelf.getName())) {
            intent.putExtra(FileBrowserActivity.EXTRA_CURRENT_SHELF_NAME, selectedBookShelf.getName());
        }
        startActivityForResult(intent, REQUEST_ADD_COMIC);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if ((requestCode == REQUEST_ADD_COMIC || requestCode == REQUEST_IMPORT_BOOKSHELF)
                && resultCode == RESULT_OK) {
            handleUnifiedPickerResult(data);
        } else if (requestCode == REQUEST_STORAGE_PERMISSION) {
            // 检查权限是否被授予
            if (checkStoragePermission()) {
                loadBookShelves();
                if (!isViewPagerInitialized) {
                    isViewPagerInitialized = true;
                    restorePagerPosition();
                } else {
                    loadComics();
                }
            } else {
                showPermissionDeniedDialog();
            }
        } else if (requestCode == REQUEST_IMPORT_DATA && resultCode == RESULT_OK) {
            handleImportDataResult(data);
        } else if (requestCode == REQUEST_IMPORT_EBOOK_DATA && resultCode == RESULT_OK) {
            handleEbookImportDataResult(data);
        } else if (requestCode == REQUEST_BROWSE_ROOT) {
            handleBrowseRootPicked(resultCode, data);
        }
    }

    /**
     * 处理统一选择器的回传结果：FileBrowserActivity 已在选择页弹出"是否添加漫画"确认框
     * 并附带书架选项，此处整批统一添加，只弹一次结果提示。
     * <p>书架名与书架对应的源目录以选择页回传的 shelfName/shelfDir 为准：
     * 仅选中一个文件夹时用户可二选一（父目录名 / 选中的文件夹名）。</p>
     */
    private void handleUnifiedPickerResult(Intent data) {
        if (data == null) return;
        ArrayList<String> paths = data.getStringArrayListExtra(FileBrowserActivity.EXTRA_SELECTED_PATHS);
        if (paths == null || paths.isEmpty()) return;
        String dirName = data.getStringExtra(FileBrowserActivity.EXTRA_CURRENT_DIR_NAME);
        boolean createShelf = data.getBooleanExtra(FileBrowserActivity.EXTRA_CREATE_SHELF, false);
        String currentDirPath = data.getStringExtra(FileBrowserActivity.EXTRA_CURRENT_DIR_PATH);
        // 书架名覆盖值（单文件夹时可为"选中的文件夹名"）；为空则回退用当前浏览目录名
        String shelfNameOverride = data.getStringExtra(FileBrowserActivity.EXTRA_SHELF_NAME);
        // 书架对应的源目录：删除该书架时据此清除文件浏览器的"已添加"标记
        String shelfDirOverride = data.getStringExtra(FileBrowserActivity.EXTRA_SHELF_DIR);
        // 「在当前书架新建分组」：与建书架互斥；为 true 时把本批漫画整组装进新建的分组
        boolean createGroup = data.getBooleanExtra(FileBrowserActivity.EXTRA_CREATE_GROUP, false);
        String groupNameOverride = data.getStringExtra(FileBrowserActivity.EXTRA_GROUP_NAME);
        // 「将所选文件夹创建为分组」：把本次在文件浏览器里勾选的每个文件夹各自建成一个分组
        // （组名取该文件夹名），文件夹里被一并加入的子文件夹就是该分组内的漫画。
        // 独立勾选项，可与 createShelf 并存；与 createGroup（整批一个组）互斥，选择页已保证不并存。
        boolean groupPerFolder = data.getBooleanExtra(
                FileBrowserActivity.EXTRA_GROUP_PER_FOLDER, false);
        ArrayList<String> groupFolderDirs = data.getStringArrayListExtra(
                FileBrowserActivity.EXTRA_GROUP_FOLDER_DIRS);
        if (groupPerFolder) createGroup = false;
        addComicsBatch(paths, createShelf, dirName, currentDirPath, shelfNameOverride, shelfDirOverride,
                createGroup, groupNameOverride, groupPerFolder, groupFolderDirs);
    }

    /**
     * 记录文件浏览器上次停留/添加的目录（与 FileBrowserActivity 中 last_accessed_path 同一份存储），
     * 下次打开目录选择器时直接进入该目录。
     */
    private void saveLastBrowserPath(String path) {
        getSharedPreferences("comic_reader_prefs", MODE_PRIVATE)
                .edit().putString("last_accessed_path", path).apply();
    }

    /**
     * 批量添加漫画（统一入口）：每路径各成一本漫画（文件夹=1本，PDF/电子书文件=1本）；
     * 文件夹若无直接可读内容（图片/PDF/电子书）则跳过，仅其子文件夹（已在 paths 中展开）参与添加。
     * 整批只弹一次提示："已成功添加 N 本漫画"；若 createShelf 则上方加 "已添加书架：name"，
     * 若 createGroup 则加 "已创建分组：name"。
     *
     * @param shelfNameOverride 新建书架的名称（选择页指定，如"选中的文件夹名"）；为空则用 dirName
     * @param shelfDirOverride  新建书架对应的源目录（用于删除书架时清"已添加"标记）；为空则用 currentDirPath
     * @param createGroup       是否在「当前书架」下新建一个分组，把本批漫画整组装进去（与 createShelf 互斥）
     * @param groupNameOverride 新建分组的名称（选择页指定）；为空则回退用 dirName
     * @param groupPerFolder   是否把本次勾选的每个文件夹各建一个分组（组名取该文件夹名，
     *                          组内＝该文件夹下被一并加入的子文件夹）；可与 createShelf 并存
     *                          （分组挂在新书架下），与 createGroup 互斥
     * @param groupFolderDirs   本次勾选的文件夹绝对路径（仅 groupPerFolder 时有意义；顺序＝勾选顺序）
     */
    private void addComicsBatch(ArrayList<String> paths, boolean createShelf, String dirName,
                                String currentDirPath, String shelfNameOverride, String shelfDirOverride,
                                boolean createGroup, String groupNameOverride,
                                boolean groupPerFolder, List<String> groupFolderDirs) {
        if (isComicBusy()) {
            // 上一批（添加 / 删除）还在跑：不并发、也不阻塞，只提示一句
            FileUtils.makeText(this, getString(R.string.comic_busy_wait));
            return;
        }
        // ★整批添加挪到后台单线程执行，主线程只负责在底部显示非模态的「正在添加中… N/M」：
        //   复制文件是重 I/O，落库是整表 JSON 读写，跑在主线程就是「添加多了黑屏、连返回都点不动」。
        //   期间用户可以照常翻书架、切页签、进设置，添加完成后再弹结果提示（见下面的 runOnUiThread）。
        comicAddBusy = true;
        showComicBusy(getString(R.string.comic_adding, 0, paths.size()));
        comicIoExecutor.execute(() -> {
            try {
                // 记住本次添加所在的目录，供下次打开文件浏览器时直接定位（满足「添加成功时记住目录」）
                if (currentDirPath != null && !currentDirPath.isEmpty()) {
                    saveLastBrowserPath(currentDirPath);
                }

                // 目标书架：勾选"同时创建书架"则新建；书架名与源目录优先用选择页指定的值：
                // 只选中一个文件夹时可二选一「父目录名 / 选中的文件夹名」
                BookShelf targetShelf = null;
                if (createShelf) {
                    String bookShelfName;
                    if (!TextUtils.isEmpty(shelfNameOverride)) {
                        bookShelfName = shelfNameOverride;
                    } else {
                        bookShelfName = !TextUtils.isEmpty(dirName) ? dirName : "新建书架";
                    }
                    String shelfSourceDir = !TextUtils.isEmpty(shelfDirOverride)
                            ? shelfDirOverride : currentDirPath;
                    targetShelf = new BookShelf(bookShelfName);
                    // 记录来源目录：删除书架时据此联动清除目录“已添加”标记
                    targetShelf.setSourceDir(shelfSourceDir);
                    comicStorage.addBookshelf(targetShelf);
                    // 记录该目录已“整体纳入书架”，供文件浏览器 O(1) 标记“已添加”
                    if (shelfSourceDir != null && !shelfSourceDir.isEmpty()) {
                        comicStorage.addShelfDir(shelfSourceDir);
                    }
                } else if (selectedBookShelf != null) {
                    targetShelf = selectedBookShelf;
                }

                int addedCount = 0;
                int done = 0;   // 已处理路径数：底部胶囊的「N/M」进度
                long currentTime = System.currentTimeMillis();
                List<String> newPaths = new ArrayList<>();
                // 本批成功加入的漫画：用于「在当前书架新建分组」时把整批装进同一个分组
                List<Comic> batchComics = new ArrayList<>();

                for (String path : paths) {
                    // 每处理完一个路径就刷一次底部胶囊（只改文字，界面照常可操作）
                    postComicBusyProgress(++done, paths.size());
                    File f = new File(path);
                    if (!f.exists()) continue;

                    if (f.isDirectory()) {
                        // 文件夹：仅当本体含直接可读内容才参与添加；
                        // 无内容则跳过（其有内容的子文件夹已在 paths 中单独列出并会各自加入）
                        if (!FileUtils.hasReadableComicContent(f)) continue;
                        if (FileUtils.hasImageContent(f)) {
                            // 含图片 → 视为「图片漫画文件夹」，整本作为一本漫画加入
                            if (comicStorage.isComicAdded(path)) continue;
                            comicStorage.addComicPath(path);
                            Comic comic = comicStorage.createComicFromPath(path, this);
                            comic.setLastReadTime(currentTime);
                            comic.setLastReadPage(0);
                            assignComicToShelf(comic, targetShelf);
                            batchComics.add(comic);
                            addedCount++;
                            newPaths.add(path);
                        } else {
                            // 不含图片（仅 PDF / 电子书）→ 不添加文件夹本身，
                            // 将其内部每个 PDF / 电子书作为一本漫画逐一加入
                            File[] children = f.listFiles();
                            if (children != null) {
                                for (File child : children) {
                                    if (child.isFile()
                                            && (FileUtils.isPdfFile(child.getName())
                                                || FileUtils.isEbookFile(child.getName()))) {
                                        String childPath = child.getAbsolutePath();
                                        if (comicStorage.isComicAdded(childPath)) continue;
                                        comicStorage.addComicPath(childPath);
                                        Comic comic = comicStorage.createComicFromPath(childPath, this);
                                        comic.setLastReadTime(currentTime);
                                        comic.setLastReadPage(0);
                                        assignComicToShelf(comic, targetShelf);
                                        batchComics.add(comic);
                                        addedCount++;
                                        newPaths.add(childPath);
                                    }
                                }
                            }
                        }
                    } else {
                        // 单文件：仅 PDF / 电子书算一本漫画（图片不可选，保险跳过）
                        if (!(FileUtils.isPdfFile(f.getName()) || FileUtils.isEbookFile(f.getName()))) continue;
                        if (comicStorage.isComicAdded(path)) continue;
                        comicStorage.addComicPath(path);
                        Comic comic = comicStorage.createComicFromPath(path, this);
                        comic.setLastReadTime(currentTime);
                        comic.setLastReadPage(0);
                        assignComicToShelf(comic, targetShelf);
                        batchComics.add(comic);
                        addedCount++;
                        newPaths.add(path);
                    }
                }

                if (!newPaths.isEmpty()) {
                    comicStorage.addComicPaths(newPaths);
                }
                if (targetShelf != null) {
                    comicStorage.updateBookshelf(targetShelf);
                }

                // 「在当前书架新建分组」：不新建书架，而是在目标书架下建一个分组，把本批漫画整组装进去。
                // 归属跟随添加目标书架（首页添加时挂首页）；漫画的 shelfId 已由 assignComicToShelf 对齐，
                // 分组与组内漫画必须挂在同一个书架下，否则退出分组后漫画会落到首页。
                ComicGroup createdGroup = null;
                if (createGroup && !batchComics.isEmpty()) {
                    String gName = !TextUtils.isEmpty(groupNameOverride) ? groupNameOverride
                            : (!TextUtils.isEmpty(dirName) ? dirName : "新建分组");
                    String gShelfId = (targetShelf != null) ? targetShelf.getId() : null;
                    createdGroup = new ComicGroup(gName, gShelfId);
                    for (Comic c : batchComics) {
                        createdGroup.addComicId(c.getId());
                    }
                    // ★刻意【不】写 manualSortTime=now：getSortTime() = max(组内成员最后阅读时间, 建组时间)，
                    //   建组时成员时间≈此刻，天然排在最前；写死 now 会把分组永久钉在这刻（见 ComicGroup#getSortTime）
                    comicStorage.addComicGroup(createdGroup);
                    Log.i(TAG, "添加漫画时创建分组: " + gName + ", 漫画数: " + batchComics.size()
                            + ", 书架: " + gShelfId);
                }

                // 「将所选文件夹创建为分组」：本次在文件浏览器里勾选的每个文件夹各建一个分组
                // （组名 = 该文件夹名），把「属于它」的本批漫画装进去 —— 归属 = 从漫画来源路径
                // 逐级上溯遇到的第一个勾选的文件夹。可与「同时创建书架」并存（分组同样挂在
                // targetShelf（新书架）下）；与「同时新建分组」互斥（那个是整批一个组，选择页已保证）。
                List<ComicGroup> folderGroups = new ArrayList<>();
                if (groupPerFolder && !batchComics.isEmpty()
                        && groupFolderDirs != null && !groupFolderDirs.isEmpty()) {
                    String gShelfId = (targetShelf != null) ? targetShelf.getId() : null;
                    // 归一化路径键集合：文件浏览器传的是 File.getAbsolutePath()（反斜杠分隔）；
                    // 漫画路径可能已是 "/" 分隔，两边统一成 "/" 再比对，避免分隔符不同而漏配。
                    Set<String> folderKeySet = new HashSet<>();
                    for (String d : groupFolderDirs) {
                        if (d != null) folderKeySet.add(normalizePathKey(d));
                    }
                    // LinkedHashMap 保序：分组顺序 = 所选文件夹在本次选择里的出现顺序
                    LinkedHashMap<String, List<Comic>> membersByFolder = new LinkedHashMap<>();
                    for (Comic c : batchComics) {
                        String owner = matchGroupFolder(c.getPath(), folderKeySet);
                        if (owner == null) continue; // 不属于任何勾选的文件夹（如单独勾的压缩包）
                        List<Comic> members = membersByFolder.get(owner);
                        if (members == null) {
                            members = new ArrayList<>();
                            membersByFolder.put(owner, members);
                        }
                        members.add(c);
                    }
                    for (Map.Entry<String, List<Comic>> e : membersByFolder.entrySet()) {
                        String gName = new File(e.getKey()).getName();
                        if (TextUtils.isEmpty(gName)) continue;
                        ComicGroup g = new ComicGroup(gName, gShelfId);
                        for (Comic c : e.getValue()) {
                            g.addComicId(c.getId());
                        }
                        // 同上：刻意不写 manualSortTime，让分组按成员阅读时间自然排序
                        folderGroups.add(g);
                    }
                    if (!folderGroups.isEmpty()) {
                        // 一次写完（逐个 addComicGroup 会「每建一个组都读写一遍整表」）
                        comicStorage.addComicGroups(folderGroups);
                    }
                    Log.i(TAG, "添加漫画时按所选文件夹创建分组: " + folderGroups.size()
                            + " 个（勾选文件夹 " + folderKeySet.size() + " 个）, 书架: " + gShelfId);
                }

                // 记录父目录，下次进入选择器时停在其上一层（保持浏览目录，而非钻进所选文件夹）
                String parentDir = new File(paths.get(0)).getParent();
                if (parentDir != null) {
                    comicStorage.setDefaultFolderPath(parentDir);
                    comicStorage.setLastAddedPath(parentDir, false);
                }

                final int finalCount = addedCount;
                final String shelfName = (targetShelf != null) ? targetShelf.getName() : null;
                 final boolean createdShelf = createShelf;
                final ComicGroup finalCreatedGroup = createdGroup;
                final List<ComicGroup> finalFolderGroups = folderGroups;
                final BookShelf finalTargetShelf = targetShelf;
                runOnUiThread(() -> {
                    comicAddBusy = false;
                    hideComicBusy();
                    if (isFinishing() || isDestroyed()) return;
                    if (createdShelf && finalTargetShelf != null) {
                        selectedBookShelf = finalTargetShelf;
                    }
                    loadBookShelves();
                    if (selectedBookShelf != null && bookShelfAdapter != null) {
                        bookShelfAdapter.setSelectedShelfId(selectedBookShelf.getId());
                        switchToCurrentBookShelfPage();
                    }
                    // ★必须「先切页、后刷新」：切页是异步派发 onPageSelected 的，紧接着 loadComics
                    // 很可能把新数据写进上一页的列表 —— 那就会出现「书架上的数量已经变了、列表却还是
                    // 没添加的样子，得手动下拉刷新」。这里统一走「对齐当前页引用再强制刷新」。
                    refreshCurrentPageAfterDataChange();
                    // 整批只提示一次
                    String msg;
                    if (finalCount > 0) {
                        StringBuilder sb = new StringBuilder();
                        if (shelfName != null) {
                            sb.append("已添加书架：").append(shelfName).append("\n");
                        }
                        if (finalCreatedGroup != null) {
                            sb.append("已创建分组：").append(finalCreatedGroup.getName()).append("\n");
                        }
                        if (!finalFolderGroups.isEmpty()) {
                            sb.append("已创建 ").append(finalFolderGroups.size())
                                    .append(" 个分组：")
                                    .append(joinGroupNames(finalFolderGroups)).append("\n");
                        }
                        sb.append("已成功添加 ").append(finalCount).append(" 本漫画");
                        msg = sb.toString();
                    } else {
                        msg = shelfName != null
                                ? ("已添加书架：" + shelfName + "\n没有可添加的漫画")
                                : "没有可添加的漫画";
                    }
                    FileUtils.makeText(this, msg);
                });
            } catch (Exception e) {
                Log.e(TAG, "添加漫画失败", e);
                runOnUiThread(() -> {
                    comicAddBusy = false;
                    hideComicBusy();
                    if (isFinishing() || isDestroyed()) return;
                    FileUtils.makeText(this, "添加失败: " + e.getMessage());
                });
            }
        });
    }

    /** 路径归一化：统一成 "/" 分隔，用于「勾选的文件夹」与漫画路径的比对 */
    private static String normalizePathKey(String path) {
        return path == null ? null : path.replace("\\", "/");
    }

    /**
     * 找出这本漫画归属的「所选文件夹」（供「将所选文件夹创建为分组」用）：
     * 从漫画来源路径**自身开始逐级上溯**，返回第一个命中「勾选的文件夹」的那一级（归一化路径）。
     * <p>之所以要逐级上溯而不是只看一层：勾选的文件夹 → 它的子文件夹（各自是一本漫画，
     * 子文件夹里直接是图片时漫画路径就是该子文件夹；子文件夹里是若干 PDF/电子书时，
     * 一本漫画只是里面一个文件，得再上一级才到该子文件夹），三种深度都要能落到同一组。</p>
     *
     * @param dirKeySet 勾选的文件夹的归一化路径集合（见 {@link #normalizePathKey}）
     * @return 命中的文件夹归一化路径；不属于任何勾选文件夹时返回 null
     */
    private static String matchGroupFolder(String comicPath, Set<String> dirKeySet) {
        if (comicPath == null || dirKeySet == null || dirKeySet.isEmpty()) return null;
        File cur = new File(comicPath);
        while (cur != null) {
            String key = normalizePathKey(cur.getAbsolutePath());
            if (key != null && dirKeySet.contains(key)) return key;
            cur = cur.getParentFile();
        }
        return null;
    }

    /** 把「按子项目创建的分组」名字拼成一行提示：最多列 3 个，更多则接「等 N 个」 */
    private static String joinGroupNames(List<ComicGroup> groups) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(groups.size(), 3);
        for (int i = 0; i < shown; i++) {
            if (i > 0) sb.append("、");
            sb.append(groups.get(i).getName());
        }
        if (groups.size() > shown) {
            sb.append(" 等 ").append(groups.size()).append(" 个");
        }
        return sb.toString();
    }

    /** 把漫画归入目标书架（无目标书架时仅保存元信息），并持久化漫画数据 */
    private void assignComicToShelf(Comic comic, BookShelf targetShelf) {
        if (targetShelf != null) {
            comic.setShelfId(targetShelf.getId());
            targetShelf.addComicId(comic.getId());
        }
        comicStorage.saveComic(comic);
        if (targetShelf == null) {
            comicStorage.saveReadingProgress(comic.getPath(), comic.getLastReadPage());
            comicStorage.saveLastReadTime(comic.getPath(), comic.getLastReadTime());
        }
    }

    /** 普通态长按单本漫画：进入多选并选中它 */
    private void enterSelectionMode(Comic initialComic) {
        if (initialComic == null) return;
        enterSelectionModeByKey(ComicAdapter.KEY_PREFIX_COMIC + initialComic.getId(),
                initialComic.getTitle());
    }

    /**
     * 进入多选模式并选中初始条目。<b>漫画 / 分组都走这里</b>，靠稳定键区分
     * （分组是 "g:&lt;id&gt;"），这样「普通态长按任何条目都直接进多选」这条规则对两者完全一致。
     * label 只用于日志。
     */
    private void enterSelectionModeByKey(String initialKey, String label) {
        // 优先使用当前可见页的 adapter，避免字段未及时同步导致选择模式加错实例
        ComicAdapter adapter = getActiveComicAdapter();
        if (adapter == null) adapter = comicAdapter;
        if (adapter == null) {
            Log.w(TAG, "enterSelectionMode: adapter 为 null，跳过");
            return;
        }
        comicAdapter = adapter; // 同步字段，保证后续退出/批量判断一致
        adapter.setSelectionMode(true);
        adapter.toggleItemSelection(initialKey);

        // 显示批量操作标题栏和按钮栏，隐藏主工具栏
        batchToolbar.setVisibility(View.VISIBLE);
        batchButtonsLayout.setVisibility(View.VISIBLE);
        findViewById(R.id.toolbar).setVisibility(View.GONE);
        findViewById(R.id.add_comic_button).setVisibility(View.GONE);
        batchToolbar.setTitle("已选择 1 项");

        // 获取工具栏的标题视图并设置自动滚动
        TextView titleTextView = batchToolbar.findViewById(androidx.appcompat.R.id.action_bar_title);
        if (titleTextView != null) {
            // 1. 强制单行显示（必须）
            titleTextView.setSingleLine(true);
            // 2. 设置跑马灯截断模式（必须）
            titleTextView.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            // 3. 无限循环滚动
            titleTextView.setMarqueeRepeatLimit(-1);
            // 4. 开启水平滚动（必须）
            titleTextView.setHorizontallyScrolling(true);
            // 5. 设置可聚焦（跑马灯核心前提）
            titleTextView.setFocusable(true);
            titleTextView.setFocusableInTouchMode(true);
            // 6. 选中状态（触发跑马灯）
            titleTextView.setSelected(true);
            // 7. 强制获取焦点（兜底保证生效）
            titleTextView.requestFocus();
        }

        findViewById(R.id.toolbar).setVisibility(View.GONE);

        // 隐藏添加按钮
        findViewById(R.id.add_comic_button).setVisibility(View.GONE);

        // 隐藏弹出菜单（如果显示）
        hideAddMenu();

        // 保持书架可见，只隐藏书架的点击功能
        bookShelfRecyclerView.setEnabled(false);

        // 多选模式会重新排布书架区与漫画区，分隔线约束会与新布局冲突，先隐藏（退出时由
        // updateBookshelfLayoutForStyle 按当前样式重新恢复）
        if (bookshelfDivider != null) {
            bookshelfDivider.setVisibility(View.GONE);
        }

        // 调整书架与漫画区的约束。
        // 关键点：胶囊导航（书架贴底）样式下，进入多选模式时书架条必须【保持在底部】，
        // 仅上移一点让出底部批量按钮栏的空间；绝不能把它挪到顶部，否则与用户预期相悖。
        float selDensity = getResources().getDisplayMetrics().density;
        String curStyle = (bookShelfAdapter != null) ? bookShelfAdapter.getStyle()
                : ComicStorage.BOOKSHELF_STYLE_NATIVE;

        ConstraintLayout.LayoutParams params = (ConstraintLayout.LayoutParams) bookShelfRecyclerView.getLayoutParams();
        params.topToTop = ConstraintLayout.LayoutParams.UNSET;
        params.topToBottom = ConstraintLayout.LayoutParams.UNSET;
        params.bottomToBottom = ConstraintLayout.LayoutParams.UNSET;
        params.bottomToTop = ConstraintLayout.LayoutParams.UNSET;
        params.leftMargin = 0;
        params.rightMargin = 0;

        ConstraintLayout.LayoutParams vpParams = (ConstraintLayout.LayoutParams) comicViewPager.getLayoutParams();
        vpParams.topToTop = ConstraintLayout.LayoutParams.UNSET;
        vpParams.topToBottom = ConstraintLayout.LayoutParams.UNSET;
        vpParams.bottomToBottom = ConstraintLayout.LayoutParams.UNSET;
        vpParams.bottomToTop = ConstraintLayout.LayoutParams.UNSET;

        if (ComicStorage.BOOKSHELF_STYLE_BOTTOMTAB.equals(curStyle)) {
            // 胶囊导航：书架保持在底部，贴着批量按钮栏上方（保留胶囊悬浮外观）
            params.height = (int) (55 * selDensity);
            params.bottomToTop = R.id.batch_buttons_layout;
            // 缩小与底部批量按钮栏之间的空隙，避免悬浮条与按钮栏间距过大
            params.bottomMargin = (int) (4 * selDensity);
            params.leftMargin = (int) (12 * selDensity);
            params.rightMargin = (int) (12 * selDensity);
            bookShelfRecyclerView.setBackgroundResource(isDarkMode()
                    ? R.drawable.shelf_capsule_bar_bg : R.drawable.shelf_capsule_bar_bg_light);
            bookShelfRecyclerView.setPadding((int) (12 * selDensity), (int) (6 * selDensity),
                    (int) (12 * selDensity), (int) (6 * selDensity));

            // 漫画区：从批量标题栏下沿一直延伸到书架（底部）上沿
            vpParams.topToBottom = R.id.batch_toolbar;
            vpParams.bottomToTop = R.id.bookshelf_recycler_view;
        } else {
            // 原生 / 卡片墙：书架移到批量标题栏下方（顶部），收回胶囊背景
            bookShelfRecyclerView.setBackgroundResource(0);
            bookShelfRecyclerView.setPadding((int) (8 * selDensity), 0, (int) (8 * selDensity), 0);
            params.topToBottom = R.id.batch_toolbar;
            if (ComicStorage.BOOKSHELF_STYLE_CARDWALL.equals(curStyle)) {
                params.height = (int) (120 * selDensity);
            } else {
                params.height = (int) (70 * selDensity);
            }

            // 漫画区：从书架水平滚动条（进度条）下方一直延伸到底部。注意【不能】让书架
            // bottomToTop 反向依赖漫画区，否则两者形成循环约束导致漫画区高度塌缩为 0（黑屏）。
            // 关键：top 必须绑定到 scrollbar_container 而非书架本身，否则漫画区会顶到书架底部，
            // 把位于书架与漫画区之间的水平滚动条（进度条）整体盖住（原生/卡片墙样式下可见）。
            vpParams.topToBottom = R.id.bookshelf_scrollbar_container;
            vpParams.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID;
        }
        bookShelfRecyclerView.setLayoutParams(params);
        comicViewPager.setLayoutParams(vpParams);

        // 多选模式：原生/卡片墙样式的漫画列表最后一行会被底部批量按钮栏遮挡，
        // 给漫画列表底部加留白（不改漫画区高度、无黑边），让最后一行滚到底时停在按钮栏上方。
        // 胶囊样式本身不遮挡，无需留白。
        if (comicPagerAdapter != null) {
            comicPagerAdapter.setBatchBottomInset(0); // 先清零，避免残留
            boolean isBottomTab = ComicStorage.BOOKSHELF_STYLE_BOTTOMTAB.equals(curStyle);
            if (!isBottomTab) {
                // 按钮栏高度取 actionBarSize，回退 56dp
                int barH = (int) (56 * selDensity);
                TypedValue outValue = new TypedValue();
                if (getTheme().resolveAttribute(android.R.attr.actionBarSize, outValue, true)) {
                    barH = TypedValue.complexToDimensionPixelSize(outValue.data,
                            getResources().getDisplayMetrics());
                }
                comicPagerAdapter.setBatchBottomInset(barH + (int) (8 * selDensity));
            }
        }

        // 强制根 ConstraintLayout 重新测量/布局，确保约束变更立即生效
        android.view.ViewParent rootParent = bookShelfRecyclerView.getParent();
        if (rootParent instanceof ConstraintLayout) {
            ((ConstraintLayout) rootParent).requestLayout();
        }

        // 多选布局下漫画区变了，把悬浮球夹紧回新的漫画区域
        clampFabToComicArea();

        // 关键：notifyDataSetChanged 必须在所有约束/可见性变更之后调用，
        // 否则 RecyclerView 以旧容器尺寸重绑项，约束改变后项不再重新测量，
        // 导致漫画区看起来全黑/空。用 post 延迟到本帧布局完成后再重绘。
        adapter.notifyDataSetChanged();
        comicViewPager.post(() -> {
            // 引用类字段 comicAdapter（不受局部变量 effectively final 限制），
            // 兜底：本帧布局完成后再重绘一次，确保漫画项尺寸正确
            if (comicAdapter != null && comicAdapter.isSelectionMode()) {
                comicAdapter.notifyDataSetChanged();
            }
        });

        Log.i(TAG, "进入多选模式，初始选择: " + label);
    }

    private void exitSelectionMode() {
        // 优先使用当前可见页的 adapter，保持与进入时一致
        ComicAdapter adapter = getActiveComicAdapter();
        if (adapter == null) adapter = comicAdapter;
        if (adapter == null) {
            Log.w(TAG, "exitSelectionMode: adapter 为 null，跳过");
            return;
        }
        comicAdapter = adapter; // 同步字段，保证后续进入判断一致
        adapter.setSelectionMode(false);

        // 隐藏批量操作标题栏和按钮栏，显示主工具栏和添加按钮
        batchToolbar.setVisibility(View.GONE);
        batchButtonsLayout.setVisibility(View.GONE);
        findViewById(R.id.toolbar).setVisibility(View.VISIBLE);
        findViewById(R.id.add_comic_button).setVisibility(View.VISIBLE);

        // 显示添加按钮
        findViewById(R.id.add_comic_button).setVisibility(View.VISIBLE);

        // 恢复书架的点击功能
        bookShelfRecyclerView.setEnabled(true);

        // 恢复书架与漫画区的布局（按当前样式重新应用：胶囊导航会重新贴底并使用容器背景，
        // 普通/卡片墙样式恢复为顶部书架条）
        if (bookShelfAdapter != null) {
            updateBookshelfLayoutForStyle(bookShelfAdapter.getStyle());
        }

        // 清除多选模式给漫画列表底部加的留白，恢复默认内边距
        if (comicPagerAdapter != null) {
            comicPagerAdapter.setBatchBottomInset(0);
        }

        // 关键：notifyDataSetChanged 必须在布局恢复之后调用，确保项以正确的容器尺寸重绑
        adapter.notifyDataSetChanged();

        Log.i(TAG, "退出多选模式");
    }

    private void handleSelectAll() {
        if (comicAdapter == null) {
            Log.w(TAG, "handleSelectAll: comicAdapter 为 null，跳过");
            return;
        }
        comicAdapter.selectAll();
    }

    private void handleBatchMove() {
        if (comicAdapter == null) {
            Log.w(TAG, "handleBatchMove: comicAdapter 为 null，跳过");
            return;
        }
        List<Comic> selectedComics = comicAdapter.getSelectedComics();
        List<ComicGroup> selectedGroups = comicAdapter.getSelectedGroups();
        if (selectedComics.isEmpty() && selectedGroups.isEmpty()) return;

        // 显示书架选择对话框（漫画与分组一起移动；分组的成员漫画随分组一起搬到目标书架）
        showBookShelfSelectionDialog(selectedComics, selectedGroups);
    }

    // 将给定漫画从当前书架移动到首页（shelfId 置空），不包含提示与刷新
    private void moveComicsToHomePage(List<Comic> comics) {
        for (Comic comic : comics) {
            if (comic.getShelfId() != null) {
                BookShelf shelf = findBookShelfById(comic.getShelfId());
                if (shelf != null) {
                    shelf.removeComicId(comic.getId());
                    comicStorage.updateBookshelf(shelf);
                }
                comic.setShelfId(null);
                comicStorage.saveComic(comic);
                Log.i(TAG, "移动到首页: " + comic.getTitle());
            }
        }
    }

    private void handleBatchDelete() {
        if (comicAdapter == null) {
            Log.w(TAG, "handleBatchDelete: comicAdapter 为 null，跳过");
            return;
        }
        List<Comic> selectedComics = comicAdapter.getSelectedComics();
        List<ComicGroup> selectedGroups = comicAdapter.getSelectedGroups();
        if (selectedComics.isEmpty() && selectedGroups.isEmpty()) return;

        // ★选中集里含分组 → 弹框里多一组互斥单选，决定这些分组怎么处理（2026-10-09 用户要求）：
        //   ①【默认】删除分组以及组内漫画（保留本地文件）—— 分组与组内漫画都从应用里移除，磁盘文件保留
        //   ② 仅删除分组，组内漫画移动到书架（保留本地文件、可逆）
        // 另有一个「同时删除本地文件」复选框，管的是「本次从应用里移除掉的漫画」的磁盘文件（不可恢复）；
        // 选中的「单本」漫画一定会被移除，不受这个单选影响。
        if (!selectedGroups.isEmpty()) {
            showBatchDeleteWithGroupChoice(selectedComics, selectedGroups);
            return;
        }

        // 纯漫画：沿用原有确认框（复选框默认不勾 → 只移除应用内记录，文件保留、可恢复）
        GlassDialogs.showCheckable(this, isDarkMode(), "确认删除",
                buildBatchDeleteMessage(selectedComics, selectedGroups),
                "同时删除本地文件", false,
                "删除", (deleteLocal) -> {
                    if (deleteLocal) {
                        // 勾选了「删除本地文件」→ 二次确认（本地删除不可恢复）
                        warnBeforeLocalDelete("你勾选了「同时删除本地文件」，这些文件将从磁盘永久删除且不可恢复。\n确定要继续吗？",
                                () -> performBatchDelete(selectedComics, selectedGroups, true, false));
                    } else {
                        // 未勾选 → 仅移除应用内记录，直接执行
                        performBatchDelete(selectedComics, selectedGroups, false, false);
                    }
                }, "取消", null);
    }

    /**
     * 选中集含分组时的确认框：正文说明选中内容 + 一组互斥单选（分组怎么处理）
     * + 一个「同时删除本地文件」复选框。
     * <p>互斥单选（默认第一项）：</p>
     * <ul>
     *   <li>①【默认】删除分组以及组内漫画（保留本地文件）—— 分组与组内漫画都从应用里移除，磁盘文件保留</li>
     *   <li>② 仅删除分组，组内漫画移动到书架 —— 只删分组记录，组内漫画变成单本落到当前书架</li>
     * </ul>
     * <p>复选「同时删除本地文件」管的是「本次从应用里移除掉的漫画」的磁盘文件（不可恢复）：
     * ①下它同时覆盖组内漫画；②下组内漫画是「移到书架」而不是移除，所以它只作用于另外勾选的单本，
     * 若一本单本都没选就直接禁用 —— 否则用户会误以为「移动到书架」也把文件删了。</p>
     * <p>⚠️ 这里用的是 {@link GlassDialogs#showCheckable} 的「自定义选项视图」重载，
     * 框架回调里那个 boolean 是**内建复选框**的状态（槽位已被自定义视图替换，恒为 false），
     * 真实选择必须在闭包里直接读 {@code keepMembersOption.isChecked()} /
     * {@code deleteLocalBox.isChecked()}，不要用回调参数。</p>
     */
    private void showBatchDeleteWithGroupChoice(final List<Comic> comics, final List<ComicGroup> groups) {
        final int selectedComicCount = comics.size();

        // 互斥单选：默认「删除分组以及组内漫画（保留本地文件）」
        RadioButton deleteAllOption = GlassDialogs.radioOption(this, isDarkMode(),
                "删除分组以及组内漫画");
        RadioButton keepMembersOption = GlassDialogs.radioOption(this, isDarkMode(),
                (selectedBookShelf != null)
                        ? "仅删除分组，组内漫画移动到书架"
                        : "仅删除分组，组内漫画保留在首页");
        deleteAllOption.setChecked(true);   // ★默认项
        RadioGroup options = GlassDialogs.radioGroup(this, deleteAllOption, keepMembersOption);

        // 复选：同时删除本地文件（默认不勾）
        final CheckBox deleteLocalBox = new CheckBox(this);
        deleteLocalBox.setText("同时删除本地文件");
        deleteLocalBox.setTextColor(isDarkMode() ? 0xE6FFFFFF : 0xFF1C1B1F);
        deleteLocalBox.setTextSize(15);
        deleteLocalBox.setButtonTintList(ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.dialog_btn_blue)));

        // ★复选框下方不再输出任何说明文字（2026-10-10 用户要求去掉「组内 N 本漫画一并删除，本地文件保留」那行）。
        //   但可用性联动必须保留：②「仅删除分组」下组内漫画是「移到书架」而不是移除，
        //   若一本单本都没选，勾它无事可做 → 置灰并清掉勾选，避免误以为「移到书架」也把文件删了。
        final Runnable refreshScope = () -> {
            boolean keepMembers = keepMembersOption.isChecked();
            if (keepMembers) {
                boolean usable = selectedComicCount > 0;
                deleteLocalBox.setEnabled(usable);
                deleteLocalBox.setAlpha(usable ? 1f : 0.4f);
                if (!usable) deleteLocalBox.setChecked(false);
            } else {
                deleteLocalBox.setEnabled(true);
                deleteLocalBox.setAlpha(1f);
            }
        };
        options.setOnCheckedChangeListener((rg, checkedId) -> refreshScope.run());

        LinearLayout choice = new LinearLayout(this);
        choice.setOrientation(LinearLayout.VERTICAL);
        choice.addView(options, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        float density = getResources().getDisplayMetrics().density;
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = (int) (10 * density);
        choice.addView(deleteLocalBox, boxLp);
        refreshScope.run();   // 应用初始状态（默认选中第一项）

        GlassDialogs.showCheckable(this, isDarkMode(), "确认删除",
                buildBatchDeleteMessage(comics, groups), choice,
                "删除", (checked) -> {
                    boolean keepMembers = keepMembersOption.isChecked();
                    boolean deleteLocal = deleteLocalBox.isChecked();
                    if (!deleteLocal) {
                        // 保留本地文件 → 可逆，直接执行（keepMembers 时只解散分组）
                        performBatchDelete(comics, groups, false, !keepMembers);
                    } else if (keepMembers) {
                        // ② + 复选：只删「另外选中的单本」的本地文件，组内漫画移到书架、文件保留
                        warnBeforeLocalDelete("你勾选了「同时删除本地文件」，选中的 "
                                        + selectedComicCount + " 本漫画的文件将从磁盘永久删除且不可恢复。\n确定要继续吗？",
                                () -> performBatchDelete(comics, groups, true, false));
                    } else {
                        // ① + 复选：组内漫画连同本地文件一起删 → 二次确认（不可恢复）
                        warnBeforeLocalDelete("你选择了「删除分组以及组内漫画」并勾选了「同时删除本地文件」，"
                                        + "这些文件将从磁盘永久删除且不可恢复。\n确定要继续吗？",
                                () -> performBatchDelete(comics, groups, true, true));
                    }
                }, "取消", null);
    }

    // 删除本地文件前的二次确认（不可恢复）
    private void warnBeforeLocalDelete(String text, GlassDialogs.Action onConfirm) {
        GlassDialogs.message(this, isDarkMode(), "警告", text,
                "仍要删除", onConfirm, "取消", null);
    }

    // 批量删除确认框的正文：分组怎么处理由单选问，正文只说清「选中了什么」
    private TextView buildBatchDeleteMessage(List<Comic> comics, List<ComicGroup> groups) {
        boolean hasGroups = groups != null && !groups.isEmpty();
        String body;
        if (!hasGroups) {
            body = "确定要删除选中的 " + comics.size() + " 个漫画吗？";
        } else {
            int memberCount = 0;
            for (ComicGroup g : groups) memberCount += g.getComicCount();
            StringBuilder sb = new StringBuilder();
            if (!comics.isEmpty()) {
                sb.append("选中的 ").append(comics.size()).append(" 本漫画将被删除。\n");
            }
            sb.append("选中的 ").append(groups.size()).append(" 个分组（组内共 ")
                    .append(memberCount).append(" 本漫画），请选择处理方式：");
            body = sb.toString();
        }
        TextView msg = new TextView(this);
        msg.setText(body);
        msg.setTextColor(isDarkMode() ? 0xFFFFFFFF : 0xFF333333);
        msg.setTextSize(15);
        msg.setLineSpacing(6, 1);
        return msg;
    }

    // ==================== 批量添加 / 删除的底部非模态胶囊 ====================

    /** 漫画区是否正忙（批量添加 / 批量删除共用一条底部胶囊，两者互斥）。 */
    private boolean isComicBusy() {
        return comicAddBusy || comicDeleteBusy || comicBackupBusy;
    }

    /**
     * 显示 / 更新底部忙碌胶囊（「正在添加中… N/M」/「正在删除中…」）。
     * <p>★非模态：不 setClickable / 不 focusable —— 触摸分发时子 View 返回 false 会继续往下一个
     * 子 View 找，手势自动穿透到书架，所以忙碌期间用户能照常翻书架、切页签、返回、进设置。</p>
     */
    private void showComicBusy(CharSequence text) {
        comicBusyShownText = text;
        if (comicBusyText != null && text != null) comicBusyText.setText(text);
        if (comicBusyView != null && comicBusyView.getVisibility() != View.VISIBLE) {
            comicBusyView.setVisibility(View.VISIBLE);
        }
    }

    private void hideComicBusy() {
        if (comicBusyView != null) comicBusyView.setVisibility(View.GONE);
    }

    /** 后台 → 主线程的添加进度回调（只改胶囊上的文字）。 */
    private void postComicBusyProgress(final int done, final int total) {
        comicBusyHandler.post(() -> showComicBusy(getString(R.string.comic_adding, done, total)));
    }

    /**
     * 后台 → 主线程的备份（导入 / 导出数据）进度回调：文案形如「正在导出中… 3/128」。
     * <p>{@code action} 传前缀文案（含省略号与空格，如「正在导入中… 」）。</p>
     */
    private void postComicBusyProgress(final String action, final int done, final int total) {
        comicBusyHandler.post(() -> showComicBusy(action + " " + done + "/" + total));
    }

    /**
     * 执行批量删除（★后台执行，立即返回）。
     * <p>为什么要后台：删除要「读整表 + 写整表」（书架表 + 分组表 + 漫画表）并逐个删本地文件，
     * 几百本跑在主线程就是「卡着不动、连返回都点不了」。现在主线程只显示底部非模态的
     * 「正在删除中…」胶囊，用户可以照常翻书架、切页签、进设置，删完再刷新列表并弹结果提示
     * —— 与电子书侧 {@code performBatchDelete} 同一套做法。</p>
     *
     * @param deleteLocal        是否同时删除本地文件，作用于本次从应用里移除的**所有**漫画：
     *                           选中的单本 + {@code deleteGroupMembers} 为 true 时的组内漫画
     * @param deleteGroupMembers true = 分组连同组内漫画一起从应用里删掉（本地文件删不删看 deleteLocal）；
     *                           false = 仅解散分组，组内漫画作为单本落到当前书架（文件一律保留、可逆）
     */
    private void performBatchDelete(List<Comic> comics, List<ComicGroup> groups,
                                    boolean deleteLocal, boolean deleteGroupMembers) {
        if (isComicBusy()) {
            // 上一批（添加 / 删除）还在跑：不并发、也不阻塞，只提示一句
            FileUtils.makeText(this, getString(R.string.comic_busy_wait));
            return;
        }
        // ★主线程先取快照：选中的单本直接拿现成的 Comic 实例（后台只读，不再改它们），
        //   分组的成员列表随时可能被改，所以只带分组 id，成员在后台现读。
        final List<Comic> comicSnapshot = (comics == null) ? new ArrayList<>() : new ArrayList<>(comics);
        final List<String> groupIds = new ArrayList<>();
        if (groups != null) {
            for (ComicGroup g : groups) groupIds.add(g.getId());
        }
        final int comicCount = comicSnapshot.size();
        final int groupCount = groupIds.size();
        if (comicCount == 0 && groupCount == 0) return;
        // 「仅解散分组」时组内漫画要落到**当前页的书架**：这是页状态（由 ViewPager 决定），
        // 必须现在取好 —— 后台线程读 selectedBookShelf 会与刷新整表重建竞争。
        final String targetShelfId = (selectedBookShelf != null) ? selectedBookShelf.getId() : null;

        // 先退多选（UI 立刻恢复原样），再把数据改动整批交给后台
        exitSelectionMode();

        final String tip = buildDeleteTip(comicCount, groupCount, deleteLocal, deleteGroupMembers);
        comicDeleteBusy = true;
        showComicBusy(getString(R.string.comic_deleting));
        comicIoExecutor.execute(() -> {
            final List<String> forgottenGroupIds = new ArrayList<>();
            try {
                // 顺序不能反：先删漫画（它依赖书架登记来收尾），再删分组记录
                if (!comicSnapshot.isEmpty()) batchDeleteComics(comicSnapshot, deleteLocal);
                batchProcessGroups(groupIds, deleteGroupMembers, deleteLocal, targetShelfId, forgottenGroupIds);
                comicBusyHandler.post(() -> onComicBatchFinished(tip, forgottenGroupIds));
            } catch (Exception e) {
                Log.e(TAG, "批量删除失败", e);
                comicBusyHandler.post(() -> onComicBatchFinished(
                        "删除失败：" + e.getMessage(), forgottenGroupIds));
            }
        });
    }

    /**
     * 批量操作收尾（主线程）：作废分组内存缓存 → 重建书架 → 刷新当前页 → 弹结果提示。
     * <p>界面若已销毁（用户退出了应用）就直接返回 —— 数据已落盘，无需也无法再刷新。</p>
     */
    private void onComicBatchFinished(String tip, List<String> forgottenGroupIds) {
        comicAddBusy = false;
        comicDeleteBusy = false;
        if (isFinishing() || isDestroyed()) return;
        hideComicBusy();
        if (forgottenGroupIds != null) {
            // 封面拼贴 / 排序派生键 / 组内列表这几份缓存都是**内存态、只许主线程动**，
            // 所以后台只把要作废的分组 id 带回来，在这里统一清掉。
            for (String gid : forgottenGroupIds) forgetGroupCaches(gid);
        }
        loadBookShelves();
        refreshCurrentPageAfterDataChange();
        if (tip != null && !tip.isEmpty()) FileUtils.makeText(this, tip);
    }

    /** 批量删除的结果提示（口径与改造前完全一致）。只在后台拼字面量，不碰 View / 资源。 */
    private static String buildDeleteTip(int comicCount, int groupCount,
                                         boolean deleteLocal, boolean deleteGroupMembers) {
        StringBuilder tip = new StringBuilder();
        if (comicCount > 0) {
            tip.append("已删除 ").append(comicCount).append(" 个漫画")
                    .append(deleteLocal ? "（含本地文件）" : "");
        }
        if (groupCount > 0) {
            if (tip.length() > 0) tip.append("，");
            if (deleteGroupMembers) {
                tip.append("已删除 ").append(groupCount).append(" 个分组（含组内漫画")
                        .append(deleteLocal ? "及本地文件" : "，本地文件已保留").append("）");
            } else {
                tip.append("已解散 ").append(groupCount).append(" 个分组（漫画已移至书架）");
            }
        }
        return tip.toString();
    }

    /**
     * 批量处理选中的分组（后台线程，纯数据）：
     * <ul>
     *   <li>{@code deleteGroupMembers} = true：组内漫画按普通漫画走同一套删除（可选连本地文件），
     *       最后删分组记录；</li>
     *   <li>false：「仅解散分组」—— 组内漫画作为单本落到 {@code targetShelfId} 对应的书架
     *       （首页则回首页），文件一律保留、可逆。</li>
     * </ul>
     * <p>★必须先删漫画再删分组：漫画的删除路径依赖书架登记（{@code BookShelf.comicIds}）来收尾，
     * 而分组记录删掉后主线程的 {@code forgetGroupCaches} 才会作废封面/统计缓存，顺序反了会留下脏缓存。</p>
     * <p>要作废缓存的分组 id 通过 {@code forgottenGroupIds} 带回主线程（缓存是内存态，不能在这里动）。</p>
     */
    private void batchProcessGroups(List<String> groupIds, boolean deleteGroupMembers, boolean deleteLocal,
                                    String targetShelfId, List<String> forgottenGroupIds) {
        if (groupIds == null || groupIds.isEmpty()) return;
        for (String groupId : groupIds) {
            ComicGroup g = comicStorage.findComicGroup(groupId);
            List<Comic> members = new ArrayList<>();
            if (g != null) {
                // 一次快照批量还原整组成员（原来逐本 loadComic = 成员数 × 查表 + 加锁）
                members.addAll(comicStorage.loadComics(g.getComicIds(), this));
            }
            if (deleteGroupMembers) {
                if (!members.isEmpty()) batchDeleteComics(members, deleteLocal);
            } else {
                moveGroupMembersToShelfInBackground(members, targetShelfId);
            }
            comicStorage.deleteComicGroup(groupId);
            forgottenGroupIds.add(groupId);
        }
    }

    /**
     * 「仅解散分组」的纯数据部分（后台线程）：把组内漫画对齐到目标书架。
     * <p>分组只是「显示形态」，成员漫画通常仍登记在书架 {@code comicIds} 里，所以解散后本来就会出现；
     * 但成员的 {@code shelfId} 可能与分组不一致（首页建的组、跨书架的遗留数据等），
     * 这里显式把 {@code shelfId} 与书架登记都对齐到目标页 —— 否则解散后漫画会落到别的书架，
     * 用户看到的就不是「移动到书架」。</p>
     * <p>★书架整表只读一次、只写改动过的：原实现每本都 {@code loadBookshelves()} +
     * {@code updateBookshelf()} 各读写一遍整表，几百本 = O(N²) 次 JSON 解析/序列化。</p>
     */
    private void moveGroupMembersToShelfInBackground(List<Comic> members, String targetShelfId) {
        if (members.isEmpty()) return;
        // 后台一律从存储现读书架：bookShelfList / selectedBookShelf 是 UI 线程的内存态，
        // 在后台读它们会与「刷新时整表重建」竞争，拿到半截数据。
        List<BookShelf> shelves = comicStorage.loadBookshelves();
        Map<String, BookShelf> shelfById = new HashMap<>();
        for (BookShelf s : shelves) shelfById.put(s.getId(), s);
        BookShelf target = (targetShelfId != null) ? shelfById.get(targetShelfId) : null;
        boolean targetTouched = false;
        for (Comic c : members) {
            boolean shelfChanged = (targetShelfId == null)
                    ? (c.getShelfId() != null)
                    : !targetShelfId.equals(c.getShelfId());
            if (shelfChanged) {
                if (c.getShelfId() != null) {
                    BookShelf old = shelfById.get(c.getShelfId());
                    if (old != null) {
                        old.removeComicId(c.getId());
                        comicStorage.updateBookshelf(old);
                    }
                }
                c.setShelfId(targetShelfId);
                comicStorage.saveComic(c);
            }
            if (target != null && !target.containsComic(c.getId())) {
                target.addComicId(c.getId());   // 内部已去重
                targetTouched = true;
            }
        }
        if (targetTouched) comicStorage.updateBookshelf(target);
    }

    /**
     * 批量删除的**纯数据部分**（后台线程执行）：① 可选先写删除记录再删本地文件；
     * ② 把漫画从各自书架的登记里摘掉；③ 清掉应用内的漫画记录。
     * <p>★不碰任何 View，也不读 Activity 的内存字段：书架一律从存储现读现写
     * （{@code bookShelfList} / {@code selectedBookShelf} 是 UI 线程的内存态）。</p>
     * <p>★书架整表只读一次、只写改动过的：原实现每本都读一遍再写一遍整表，几百本 = O(N²)
     * 次 JSON 解析/序列化，是「删除时卡住」的另一半原因。界面刷新不在这里做，
     * 统一由 {@link #onComicBatchFinished} 在主线程收尾。</p>
     */
    private void batchDeleteComics(List<Comic> comics, boolean deleteLocal) {
        if (comics == null || comics.isEmpty()) return;

        // 1) 本地文件（不可恢复）：按父目录分组（一个父目录可能含多个待删项），
        //    先写删除记录（名称 + 原路径）再实际删除 —— 与改造前的顺序、口径完全一致
        if (deleteLocal) {
            Map<String, List<Comic>> byParent = new LinkedHashMap<>();
            for (Comic comic : comics) {
                String p = comic.getPath();
                if (p == null) continue;
                File parent = new File(p).getParentFile();
                if (parent == null) continue;
                byParent.computeIfAbsent(parent.getAbsolutePath(), k -> new ArrayList<>()).add(comic);
            }
            for (Map.Entry<String, List<Comic>> en : byParent.entrySet()) {
                List<String> entries = new ArrayList<>();
                for (Comic c : en.getValue()) {
                    File f = new File(c.getPath());
                    entries.add("名称: " + f.getName() + "\n原路径: " + f.getAbsolutePath());
                }
                FileUtils.writeDeletionLog(new File(en.getKey()), entries);
                for (Comic c : en.getValue()) FileUtils.deleteRecursive(new File(c.getPath()));
            }
        }

        // 2) 书架登记：按书架归组，每个书架只写一次（原始实现是每本都读+写整表）
        Map<String, List<String>> idsByShelf = new LinkedHashMap<>();
        for (Comic comic : comics) {
            if (comic.getShelfId() == null) continue;
            idsByShelf.computeIfAbsent(comic.getShelfId(), k -> new ArrayList<>()).add(comic.getId());
        }
        if (!idsByShelf.isEmpty()) {
            for (BookShelf shelf : comicStorage.loadBookshelves()) {
                List<String> ids = idsByShelf.get(shelf.getId());
                if (ids == null) continue;
                for (String id : ids) shelf.removeComicId(id);
                comicStorage.updateBookshelf(shelf);
            }
        }

        // 3) 清掉应用内的漫画记录（内部会自动清除相关数据）
        for (Comic comic : comics) {
            comicStorage.removeComicPath(comic.getPath());
            Log.i(TAG, "批量删除漫画: " + comic.getTitle() + ", 路径: " + comic.getPath());
        }
    }

    // 批量移动到书架对话框（底部抽屉形式）：漫画与分组一起移动，
    // 分组的成员漫画跟随分组一起搬到目标书架
    private void showBookShelfSelectionDialog(List<Comic> comicsToMove, List<ComicGroup> groupsToMove) {
        // 书架/分组两个标签共用同一个抽屉：有没有书架、能不能移进分组都由它自己判断
        showBatchMoveSheet(comicsToMove, groupsToMove, (targetShelf, sheet) -> {
            String shelfName = (targetShelf != null) ? targetShelf.getName() : "首页";
            // 1) 单本漫画直接搬
            if (targetShelf == null) {
                moveComicsToHomePage(comicsToMove);
            } else {
                for (Comic comic : comicsToMove) {
                    moveComicToBookShelfNoToast(comic, targetShelf);
                }
            }
            // 2) 分组：分组本身 + 其成员漫画一起搬到目标书架
            for (ComicGroup group : groupsToMove) {
                moveGroupToShelf(group, targetShelf);
            }
            exitSelectionMode();

            StringBuilder tip = new StringBuilder("已移动");
            if (!comicsToMove.isEmpty()) {
                tip.append(" ").append(comicsToMove.size()).append(" 个漫画");
            }
            if (!groupsToMove.isEmpty()) {
                if (!comicsToMove.isEmpty()) tip.append("、");
                tip.append(" ").append(groupsToMove.size()).append(" 个分组（含其成员）");
            }
            tip.append("到").append(shelfName);
            FileUtils.makeText(this, tip.toString());

            loadBookShelves();
            new Handler(Looper.getMainLooper()).postDelayed(() -> loadComicsAfterDataChange(), 100);
            sheet.dismiss();
        });
    }

    // 把分组移动到目标书架（targetShelf 为 null 表示首页）；组内漫画的 shelfId 跟随分组对齐，
    // 避免退出分组后落到错误的书架（逻辑与单选「移动分组」一致）
    private void moveGroupToShelf(ComicGroup group, BookShelf targetShelf) {
        if (group == null) return;
        String targetId = (targetShelf != null) ? targetShelf.getId() : null;
        group.setShelfId(targetId);
        comicStorage.updateComicGroup(group);
        // 一次快照还原整组（原来逐本 loadComic），只对书架归属确实要变的成员落盘
        for (Comic c : comicStorage.loadComics(group.getComicIds(), this)) {
            if (targetId == null ? c.getShelfId() != null : !targetId.equals(c.getShelfId())) {
                c.setShelfId(targetId);
                comicStorage.saveComic(c);
            }
        }
    }

    // 从书架中移出漫画
    private void moveComicOutOfBookShelf(Comic comic) {
        if (selectedBookShelf != null) {
            // 从当前书架移除漫画
            selectedBookShelf.removeComicId(comic.getId());
            comic.setShelfId(null);

            // 保存更改
            comicStorage.updateBookshelf(selectedBookShelf);
            comicStorage.saveComic(comic);

            FileUtils.makeText(this, "已从书架移出");

            // 重新加载数据
            loadBookShelves();
            loadComicsAfterDataChange();
        }
    }

    // 删除漫画
    private void deleteComic(Comic comic) {
        MaterialDialogs.builder(this, isDarkMode())
                .setTitle(R.string.remove_comic)
                .setMessage(R.string.confirm_remove)
                .setPositiveButton(R.string.confirm, (dialog, which) -> {
                    // 如果漫画在书架中，先从书架移除
                    if (comic.getShelfId() != null) {
                        BookShelf shelf = findBookShelfById(comic.getShelfId());
                        if (shelf != null) {
                            shelf.removeComicId(comic.getId());
                            comicStorage.updateBookshelf(shelf);
                        }
                    }

                    // 删除漫画路径（会自动清除相关数据）
                    comicStorage.removeComicPath(comic.getPath());

                    // 重新加载数据
                    loadBookShelves();
                    loadComicsAfterDataChange();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ========== 漫画分组（书架 -> 分组 -> 单本漫画） ==========
    // 分组的建立与改动**只用拖拽**：漫画→漫画 新建分组、漫画→分组 移入、分组→分组 合并。
    // 原先批量按钮栏的「分组」按钮（点开是「新建合并分组 / 加入已有分组」的弹窗页）已整体移除。

    // 点击分组卡片：在书架上打开「分组弹窗页」（纵向滚动，可重命名、可退回书架，顶部显示分组名）
    @Override
    public void onGroupClick(ComicGroup group) {
        if (group == null) return;
        if (comicAdapter != null && comicAdapter.isSelectionMode()) return; // 多选模式下不响应
        openGroupOverlay(group);
    }

    // 普通态长按分组卡片：与长按单本漫画一致 —— 只进入多选并选中它，**不弹任何菜单**。
    // 多选态里再长按分组＝升级为拖动（同样不弹菜单），见 ComicAdapter 的分组长按分支。
    @Override
    public void onGroupLongClickEnterSelection(ComicGroup group) {
        if (group == null) return;
        if (comicAdapter != null && comicAdapter.isSelectionMode()) return;
        enterSelectionModeByKey(ComicAdapter.KEY_PREFIX_GROUP + group.getId(),
                group.getName());
    }


    // 重命名分组
    private void renameComicGroup(ComicGroup group) {
        GlassDialogs.input(this, isDarkMode(), "重命名分组", null, group.getName(),
                "确定", (newName) -> {
                    if (newName == null || newName.isEmpty()) {
                        FileUtils.makeText(this, "分组名称不能为空");
                        return;
                    }
                    group.setName(newName);
                    comicStorage.updateComicGroup(group);
                    FileUtils.makeText(this, "分组已重命名为: " + newName);
                    loadBookShelves();
                    loadComicsAfterDataChange();
                    // 弹窗页正开着这个分组时，顶部标题同步刷新
                    if (isCurrentGroup(group)) {
                        currentGroup.setName(newName);
                        updateGroupHeader();
                    }
                }, "取消", null);
    }

    // ========== 分组弹窗页（在书架上打开的分组内容浮层） ==========
    // 说明：分组不再用独立 Activity，而是 activity_main.xml 里 include 进来的一层浮层
    // （约束在工具栏下沿 → 屏幕底，面板 match_parent 撑满、工具栏保持可见，与电子书侧完全一致）。
    // 因此没有页面跳转，返回键/返回按钮都只是隐藏浮层。

    // 分组卡片封面最多拼贴的缩略图张数（与 ComicAdapter.GROUP_COVER_MAX 对应）
    private static final int GROUP_COVER_MAX = 4;

    // ★分组面板高度不在这里算：group_panel 的 layout_height = match_parent，撑满浮层
    //   （浮层顶 = 工具栏下沿），高度完全由 XML 决定（group_overlay_panel.xml）。
    //   这样小/中/大宫格与**列表**视图打开分组时面板一样高，也与电子书分组浮层完全一致。
    //   原先那套「按行数与屏高比例反解面板高度」的算法（就是列表下矮一截的来源）已整体废弃。

    // 分组浮层入场 / 收起动画时长（ms）。下画的收尾动作（隐藏浮层 → 重载书架数据）
    // 全部排在退出时长之后，绝不能和动画重叠——否则重活会抢掉动画末尾的帧，表现为「最后一下卡」。
    private static final int GROUP_OVERLAY_ENTER_MS = 220;
    private static final int GROUP_OVERLAY_EXIT_MS = 180;

    // 初始化浮层：底部面板（遮罩 + 顶栏 + 搜索 + 纵向列表）
    private void setupGroupOverlay() {
        groupOverlay = findViewById(R.id.group_overlay);
        if (groupOverlay == null) {
            Log.w(TAG, "setupGroupOverlay: 未找到 group_overlay，分组弹窗不可用");
            return;
        }
        groupOverlayScrim = groupOverlay.findViewById(R.id.group_overlay_scrim);
        groupPanel = groupOverlay.findViewById(R.id.group_panel);
        groupTopBar = groupOverlay.findViewById(R.id.group_top_bar);
        groupSearchRow = groupOverlay.findViewById(R.id.group_search_row);
        groupSearchEdit = groupOverlay.findViewById(R.id.group_search_edit);
        groupSearchClear = groupOverlay.findViewById(R.id.group_search_clear);
        groupFavoriteButton = groupOverlay.findViewById(R.id.group_favorite_button);
        groupCloseButton = groupOverlay.findViewById(R.id.group_close_button);
        groupRecyclerView = groupOverlay.findViewById(R.id.group_recycler_view);
        groupNameText = groupOverlay.findViewById(R.id.group_name_text);
        groupCountText = groupOverlay.findViewById(R.id.group_count_text);
        groupEmptyText = groupOverlay.findViewById(R.id.group_empty_text);
        groupBatchBar = groupOverlay.findViewById(R.id.group_batch_bar);
        groupSelAllButton = groupOverlay.findViewById(R.id.group_sel_all);
        groupSelMoveButton = groupOverlay.findViewById(R.id.group_sel_move);
        groupSelDeleteButton = groupOverlay.findViewById(R.id.group_sel_delete);
        groupSelCancelButton = groupOverlay.findViewById(R.id.group_sel_cancel);

        // 分组浮层里的垂直滚动条：与书架那条（@id/scrollbar_container）同一套外观与交互 ——
        // 首/末页按钮 + 拖动滑杆 + 左右切换 + 列表滚动停止 3 秒自动隐藏，浮在组内列表区之上。
        // ★左右位置与书架那条共用同一份偏好：在这里点「切换」时同步把书架那条也挪过去。
        groupScrollbar = OverlayScrollbar.create(groupOverlay,
                () -> groupRecyclerView,
                new OverlayScrollbar.SidePrefs() {
                    @Override
                    public boolean isOnRight() {
                        return comicStorage.loadScrollbarOnRight();
                    }

                    @Override
                    public void save(boolean onRight) {
                        comicStorage.saveScrollbarOnRight(onRight);
                        scrollbarOnRight = onRight;
                        applyScrollbarSide();
                    }
                });

        // 面板高度由 XML 决定（match_parent 撑满浮层），这里不需要算

        // 点面板之外（遮罩）退回书架
        if (groupOverlayScrim != null) {
            groupOverlayScrim.setOnClickListener(v -> closeGroupOverlay());
        }

        // 顶部工具栏护栏（透明，elevation 高于工具栏）：分组弹出时显示，拦截工具栏区域的触摸，
        // 改为缩回分组（而不是触发下拉/搜索/设置等原功能）。点它统一走 closeAnyGroupOverlay()。
        groupToolbarGuard = findViewById(R.id.group_toolbar_guard);
        if (groupToolbarGuard != null) {
            groupToolbarGuard.setOnClickListener(v -> closeAnyGroupOverlay());
        }

        ImageButton backButton = groupOverlay.findViewById(R.id.group_back_button);
        if (backButton != null) {
            backButton.setOnClickListener(v -> closeGroupOverlay());
        }

        if (groupCloseButton != null) groupCloseButton.setOnClickListener(v -> closeGroupOverlay());

        // 顶栏收藏星标：分组与单本漫画一样可收藏
        if (groupFavoriteButton != null) {
            groupFavoriteButton.setOnClickListener(v -> {
                if (currentGroup == null) return;
                if (groupSelectionActive) return;   // 组内多选中：收藏按钮已收起，这里兜底
                toggleGroupFavorite(currentGroup);
            });
        }

        // 标题区整体可点：顶部既要显示分组名，也要能直接改名
        LinearLayout titleArea = groupOverlay.findViewById(R.id.group_title_area);
        if (titleArea != null) {
            titleArea.setOnClickListener(v -> {
                if (currentGroup == null) return;
                if (groupSelectionActive) return;   // 组内多选中：标题区不再改名
                renameComicGroup(currentGroup);
            });
        }

        // 搜索框：实时过滤分组内漫画
        if (groupSearchEdit != null) {
            groupSearchEdit.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    String q = (s == null) ? "" : s.toString().trim();
                    if (groupAdapter != null) groupAdapter.setSearchQuery(q);
                    if (groupSearchClear != null) {
                        groupSearchClear.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                    }
                    updateGroupEmptyState();
                }

                @Override
                public void afterTextChanged(Editable s) { }
            });
        }
        if (groupSearchClear != null) {
            groupSearchClear.setOnClickListener(v -> {
                if (groupSearchEdit != null) groupSearchEdit.setText("");
            });
        }

        groupRenameButton = groupOverlay.findViewById(R.id.group_rename_button);
        if (groupRenameButton != null) {
            groupRenameButton.setOnClickListener(v -> {
                if (currentGroup == null) return;
                if (groupSelectionActive) return;   // 组内多选中：重命名按钮已收起，这里兜底
                renameComicGroup(currentGroup);
            });
        }

        groupAdapter = new ComicAdapter(this, groupComicList, groupOverlayListener);
        // 与书架页共用同一个「缩略图阅读进度」开关
        groupAdapter.setShowReadProgress(comicStorage.loadShowReadProgress());
        // ★必须同步排序方式：ComicAdapter 内部会按自己的 sortType 重排显示顺序（分组列表为空时也一样），
        // 不设的话会一直用默认「名称正序」，组内列表就永远不跟着书架的排序方式走。
        groupAdapter.setSortType(currentSortType.ordinal());
        groupRecyclerView.setAdapter(groupAdapter);
        // 组内多选底栏四按钮：全选 / 移出分组 / 删除 / 取消。
        // 「移出分组」把选中的漫画退回书架（分组只有一层，没有别的去处），点它先弹确认框。
        if (groupSelAllButton != null) {
            groupSelAllButton.setOnClickListener(v -> {
                if (groupAdapter != null) groupAdapter.selectAll();
            });
        }
        if (groupSelMoveButton != null) groupSelMoveButton.setOnClickListener(v -> handleGroupBatchMoveOut());
        if (groupSelDeleteButton != null) groupSelDeleteButton.setOnClickListener(v -> handleGroupBatchDelete());
        if (groupSelCancelButton != null) groupSelCancelButton.setOnClickListener(v -> exitGroupSelectionMode());
        setupGroupRecyclerView();
        applyGroupOverlayBackground();
    }

    // 空状态提示：区分「分组为空」「搜索无结果」
    private void updateGroupEmptyState() {
        if (groupEmptyText == null) return;
        if (groupAdapter == null) {
            groupEmptyText.setVisibility(View.GONE);
            return;
        }
        String query = (groupSearchEdit == null || groupSearchEdit.getText() == null)
                ? "" : groupSearchEdit.getText().toString().trim();
        if (groupAdapter.getDisplayedCount() > 0) {
            groupEmptyText.setVisibility(View.GONE);
            return;
        }
        if (!query.isEmpty()) {
            groupEmptyText.setText("没有匹配的漫画");
        } else {
            groupEmptyText.setText("分组内暂无漫画");
        }
        groupEmptyText.setVisibility(View.VISIBLE);
    }

    // 浮层列表样式与书架页保持一致（列数 / 列表模式 / 模糊 / 文字色都取自同一套设置）。
    // 每次打开前调用；只有布局参数真的变了才重建 LayoutManager 与间距装饰，避免装饰被叠加两次。
    private void setupGroupRecyclerView() {
        if (groupRecyclerView == null || groupAdapter == null) return;
        final int columnCount = getColumnCount();
        final boolean listMode = isListMode();
        final int spacing = getSpacing();
        final int rowSpacing = getRowSpacing();
        final int edge = getGridEdge();
        final int edgePad = Math.max(0, edge - spacing / 2);

        if (groupRecyclerView.getLayoutManager() != null
                && listMode == groupListMode && columnCount == groupColumnCount) {
            groupAdapter.setListMode(listMode);
            // 尺寸同样要每次重申：宽高固定成「视图大小」算出的列宽，不随 RecyclerView 实测尺寸漂移
            groupAdapter.setFixedItemWidth(listMode ? 0 : computeGridItemWidthPx());
            groupAdapter.setDarkMode(isDarkMode());
            groupAdapter.setBlurLevel(getBlurLevel());
            groupAdapter.setCustomTextColor(comicStorage.loadComicTextColor());
            return;
        }
        groupColumnCount = columnCount;
        groupListMode = listMode;

        if (groupItemDecoration != null) {
            groupRecyclerView.removeItemDecoration(groupItemDecoration);
            groupItemDecoration = null;
        }
        if (listMode) {
            groupRecyclerView.setLayoutManager(new LinearLayoutManager(this));
            groupItemDecoration = new RecyclerView.ItemDecoration() {
                @Override
                public void getItemOffsets(@NonNull Rect outRect, @NonNull View view,
                                           @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                    // 列表行间距 = rowSpacing/2（宫格的行间距用在行式列表上会过于稀疏，与书架页一致）
                    outRect.top = rowSpacing / 4;
                    outRect.bottom = rowSpacing / 4;
                }
            };
            groupRecyclerView.setPadding(edge, rowSpacing / 2, edge, rowSpacing / 2);
        } else {
            groupRecyclerView.setLayoutManager(new GridLayoutManager(this, columnCount));
            groupItemDecoration = new GridSpacingItemDecoration(columnCount, spacing, rowSpacing, true);
            groupRecyclerView.setPadding(edgePad, 0, edgePad, rowSpacing);
        }
        groupRecyclerView.addItemDecoration(groupItemDecoration);
        groupRecyclerView.setClipToPadding(false);

        groupAdapter.setListMode(listMode);
        // 宫格：宽高固定成「视图大小」算出的列宽（与书架页网格同宽，且不随实测尺寸变化）；
        // 列表模式传 0 = 不固定（行式撑满宽度、高度按内容自适应）。
        groupAdapter.setFixedItemWidth(listMode ? 0 : computeGridItemWidthPx());
        groupAdapter.setDarkMode(isDarkMode());
        groupAdapter.setBlurLevel(getBlurLevel());
        groupAdapter.setCustomTextColor(comicStorage.loadComicTextColor());
    }

    // 浮层配色：面板用漫画区底色（自定义优先，未设置则跟随昼夜黑/白），顶栏沿用主题色 + 白字。
    // 面板与顶栏都做「上圆角」，形成从底部升起的卡片（样式与「所有书架」抽屉一致）。
    private void applyGroupOverlayBackground() {
        if (groupOverlay == null) return;
        int comicBg = comicStorage.loadComicBgColor();
        int panelColor = comicBg != -1 ? comicBg : (isDarkMode() ? Color.BLACK : Color.WHITE);
        float density = getResources().getDisplayMetrics().density;
        float topRadius = 20 * density;

        if (groupPanel != null) {
            groupPanel.setBackground(roundedTopDrawable(panelColor, topRadius));
        }
        if (groupTopBar != null) {
            groupTopBar.setBackground(roundedTopDrawable(
                    ContextCompat.getColor(this, R.color.colorPrimary), topRadius));
        }

        // 搜索框：深色面板用半透明白底 + 浅文字，浅色面板用浅灰底 + 深文字
        boolean darkPanel = isDarkColor(panelColor);
        int panelTextColor = darkPanel ? Color.WHITE : 0xFF1C1B1F;
        if (groupSearchRow != null) {
            groupSearchRow.setBackground(roundedAllDrawable(
                    darkPanel ? 0x33FFFFFF : 0x14000000, 10 * density));
        }
        if (groupSearchEdit != null) {
            groupSearchEdit.setTextColor(panelTextColor);
            groupSearchEdit.setHintTextColor(darkPanel ? 0x99FFFFFF : 0x99000000);
        }
        if (groupEmptyText != null) {
            groupEmptyText.setTextColor(darkPanel ? 0x99FFFFFF : 0x99000000);
        }

        // 列表本身的昼夜/文字色也要跟着切（浮层可能正开着），并同步顶部收藏星标
        if (groupAdapter != null) {
            groupAdapter.setDarkMode(isDarkMode());
            groupAdapter.setCustomTextColor(comicStorage.loadComicTextColor());
            groupAdapter.notifyDataSetChanged();
        }
        updateGroupFavoriteIcon();
    }

    // 顶部圆角的矩形背景（面板 / 顶栏用；下方两角为直角，与屏幕底部贴合）
    private GradientDrawable roundedTopDrawable(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadii(new float[]{radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f});
        return d;
    }

    // 四角圆角的矩形背景（搜索框底用）
    private GradientDrawable roundedAllDrawable(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    // 颜色是否偏暗（与项目其它地方的判据一致：按感知亮度而非 isDarkMode，自定义底色才准）
    private boolean isDarkColor(int color) {
        return (Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114) < 140;
    }

    private boolean isGroupOverlayVisible() {
        return groupOverlay != null && groupOverlay.getVisibility() == View.VISIBLE;
    }

    // 判断某个分组是否就是当前弹窗页里打开着的分组（按 id 比对，避免拿着不同实例判断失败）
    private boolean isCurrentGroup(ComicGroup group) {
        return currentGroup != null && group != null && currentGroup.getId().equals(group.getId());
    }

    // 打开分组弹窗页：载入组内漫画并滑入底部面板
    private void openGroupOverlay(ComicGroup group) {
        if (groupOverlay == null) return;
        currentGroup = group;
        // 每次打开都从干净的搜索状态开始，否则上一次的关键字会把新分组的列表过滤成空
        if (groupSearchEdit != null) groupSearchEdit.setText("");
        if (groupAdapter != null) groupAdapter.setSearchQuery("");
        if (groupSearchClear != null) groupSearchClear.setVisibility(View.GONE);
        // 上一次的组内多选若还残留（例如中途被收起过），先清干净再打开新的分组
        if (groupSelectionActive) exitGroupSelectionMode();
        setupGroupRecyclerView(); // 视图大小可能刚被改过，重新对齐布局（面板高度由 XML 决定，与行高无关）
        updateGroupHeader();
        groupComicList.clear();
        // 先用缓存把列表铺上（同一分组、成员没变时）：否则开窗首帧是空列表 + 一排占位块，
        // 等后台读完才出封面 —— 就是「每次打开分组缩略图闪一下」的来源之一。
        List<Comic> cachedComics = findCachedGroupComics(group);
        if (cachedComics != null) groupComicList.addAll(cachedComics);
        // 列表内容被替换过，必须重算显示顺序（refreshMixedOrder 会 invalidateOrder），
        // 只 notifyDataSetChanged 的话，新旧列表长度相同时会沿用上一次的下标映射，顺序是错的。
        // ★重算之前先把当前排序方式同步给适配器：它内部会按自己的 sortType 重排显示顺序，
        //   适配器若停在别的排序方式（例如上次打开时还是名称正序），这里排得再对也不显示出来。
        if (groupAdapter != null) {
            groupAdapter.setSortType(currentSortType.ordinal());
            groupAdapter.refreshMixedOrder();
        }
        updateGroupEmptyState();
        // 后台仍照常重读一次纠正内容（缓存只管首帧观感，不管正确性）
        reloadGroupComics();
        showGroupOverlay();
    }

    // 重新从存储读一次分组（名称/成员可能已变），再刷新浮层内容
    private void refreshGroupOverlay() {
        if (currentGroup == null) return;
        ComicGroup latest = comicStorage.findComicGroup(currentGroup.getId());
        if (latest != null) {
            currentGroup = latest;
        } else {
            // 分组已被删除
            FileUtils.makeText(this, "该分组已不存在");
            closeGroupOverlay();
            return;
        }
        updateGroupHeader();
        reloadGroupComics();
    }

    private void updateGroupHeader() {
        if (currentGroup == null) return;
        updateGroupFavoriteIcon();
        if (groupNameText != null) groupNameText.setText(currentGroup.getName());
        // 组内多选进行中：数量行让给「已选择 N 项」，不能被「共 N 本」覆盖掉
        if (groupSelectionActive) {
            if (groupAdapter != null) updateGroupSelectionTitle(groupAdapter.getSelectedCount());
            return;
        }
        if (groupCountText != null) groupCountText.setText("共 " + currentGroup.getComicCount() + " 本");
    }

    // 顶部收藏星标：已收藏=金色实心、未收藏=白色空心（顶栏是主题色底，两种颜色都清晰）
    private void updateGroupFavoriteIcon() {
        if (groupFavoriteButton == null) return;
        boolean favorite = (currentGroup != null) && currentGroup.isFavorite();
        groupFavoriteButton.setImageResource(favorite
                ? R.drawable.ic_star_filled : R.drawable.ic_star_empty);
        groupFavoriteButton.setImageTintList(ColorStateList.valueOf(
                favorite ? ContextCompat.getColor(this, R.color.star_yellow) : Color.WHITE));
    }

    // 点击分组卡片上的收藏星标（分组被当成一本漫画，和漫画一样可收藏）
    @Override
    public void onGroupFavoriteClick(ComicGroup group) {
        toggleGroupFavorite(group);
    }

    // 切换分组收藏状态：收藏的分组与收藏的漫画一起排到最前，所以刷完存储要重排书架
    private void toggleGroupFavorite(ComicGroup group) {
        if (group == null) return;
        boolean favorite = !group.isFavorite();
        group.setFavorite(favorite);
        comicStorage.updateComicGroup(group);
        FileUtils.makeText(this, favorite ? "已收藏分组" : "已取消收藏分组");
        loadBookShelves();
        loadComicsAfterDataChange();
        // 浮层正开着这个分组时，同步顶栏星标
        if (isCurrentGroup(group)) {
            currentGroup.setFavorite(favorite);
            updateGroupFavoriteIcon();
        }
    }

    // 归属比较：null 表示首页
    private static boolean sameShelfId(String a, String b) {
        return (a == null) ? (b == null) : a.equals(b);
    }

    // 读取分组内的漫画（分组只存漫画 ID，这里还原成 Comic 对象）。
    // ★ 顺序与书架完全一致：收藏优先 + 当前排序方式（currentSortType），
    //   所以「按最近阅读在前」时，读完组内某一本再回来，这本就会排到组内第一。
    //   顺带刷新卡片用的封面拼贴缓存与排序派生键缓存。
    private void reloadGroupComics() {
        if (currentGroup == null) return;
        final String groupId = currentGroup.getId();
        final ComicGroup group = currentGroup;
        final List<String> ids = new ArrayList<>(group.getComicIds());
        final SortType sortType = currentSortType;
        new Thread(() -> {
            // 一次 SP 全表快照批量还原整组成员（原来逐本 loadComic = 成员数 × 查表 + 加锁）
            final List<Comic> loaded = comicStorage.loadComics(ids, this);
            // 与书架同一套排序规则（收藏优先 + 当前排序方式），分组内也是这个顺序
            sortComics(loaded, sortType);
            // 分组在书架上的排序派生键：组内最近阅读时间 = 成员 lastReadTime 最大值，
            // 组内总页数 = 成员 totalPages 之和。刚读完的一本会立刻抬高这个值，
            // 于是退出分组回书架时，这个分组会按新键重新排名次（原来取的是创建时间，永远不动）。
            long latest = 0L;
            long totalPages = 0L;
            for (Comic c : loaded) {
                if (c.getLastReadTime() > latest) latest = c.getLastReadTime();
                totalPages += c.getTotalPages();
            }
            final long finalLatest = latest;
            final int finalTotalPages = (totalPages > Integer.MAX_VALUE)
                    ? Integer.MAX_VALUE : (int) totalPages;
            // 只有当「组内确实没有成员」或「成员都读到了」时才写这份键：否则某次读盘整体失败会把
            // 分组的排序键覆盖成 0，分组会莫名其妙掉到书架最后。
            final boolean statsUsable = ids.isEmpty() || !loaded.isEmpty();
            if (statsUsable) rememberGroupStats(group, finalLatest, finalTotalPages);
            // 封面拼贴：直接取载入的组内漫画（已按当前排序排好），不必重新读封面文件，也避免卡片先闪占位图。
            // 顺手把「漫画id→封面路径」写进内存缓存，供书架首帧 / 关闭浮层后按阅读时间重排拼贴时复用（不再读文件）。
            final List<String> covers = new ArrayList<>();
            for (Comic c : loaded) {
                if (covers.size() >= GROUP_COVER_MAX) break;
                if (c.getCoverPath() != null) covers.add(c.getCoverPath());
            }
            rememberGroupCoverPaths(group, loaded);
            // 列表内容也缓存一份（签名=成员 id）：下次打开同一分组可先用它铺列表，不必等这次后台读盘
            rememberGroupComics(group, loaded);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                // 期间可能已经关闭弹窗或换成了别的分组，丢弃这次结果
                if (currentGroup == null || !currentGroup.getId().equals(groupId)) return;
                group.setCoverPaths(covers);
                if (statsUsable) group.setSortStats(finalLatest, finalTotalPages);
                groupComicList.clear();
                groupComicList.addAll(loaded);
                // 内容整批换了，重算显示顺序（只 notify 会在长度相同时沿用旧的下标映射）。
                // ★必须连同排序方式一起同步：适配器是按自己的 sortType 重排显示顺序的，
                //   只重排 groupComicList 而不改适配器的 sortType，列表仍按旧规则显示
                //   （这正是「读完组内第 2 本退出，组内顺序依然是原来的」的直接原因）。
                if (groupAdapter != null) {
                    groupAdapter.setSortType(currentSortType.ordinal());
                    groupAdapter.refreshMixedOrder();
                }
                updateGroupEmptyState();
                updateGroupHeader();
            });
        }).start();
    }

    // 弹窗式入场：面板从底部滑入 + 遮罩淡入，同时把书架压暗/模糊
    private void showGroupOverlay() {
        if (groupOverlay == null || groupOverlay.getVisibility() == View.VISIBLE) return;
        // 收起动画还没收尾就被重新打开：作废那个「待隐藏」，
        // 否则它到点后会把刚打开的浮层又设成 GONE
        groupOverlayExitToken++;
        groupOverlayClosing = false;
        groupOverlay.setVisibility(View.VISIBLE);
        if (groupScrollbar != null) groupScrollbar.setActive(true);   // 滚动条跟着浮层启用
        setGroupToolbarGuardVisible(true);   // 压住工具栏：点工具栏任意处改走缩回分组
        float panelHeight = groupPanelHeightPx();
        if (groupPanel != null) {
            groupPanel.setTranslationY(panelHeight);
            groupPanel.animate().translationY(0f).setDuration(GROUP_OVERLAY_ENTER_MS).start();
        }
        if (groupOverlayScrim != null) {
            groupOverlayScrim.setAlpha(0f);
            groupOverlayScrim.animate().alpha(1f).setDuration(GROUP_OVERLAY_ENTER_MS).start();
        }
        // 书架背景虚化（API 31+ 真模糊，低版本只靠遮罩压暗）
        applyBackgroundBlur(true);
    }

    /**
     * 关闭分组弹窗页：面板滑出 + 遮罩淡出，动画结束后再隐藏浮层、最后才重载书架数据。
     *
     * ★ 为什么重活必须排在动画之后（「向下消失的最后一下特别卡」的根因）：
     *   `loadBookShelves()` 是主线程同步 I/O（读书架/分组 JSON）＋ `notifyDataSetChanged()` 重绑
     *   各页适配器，`loadComics()` 的结果回调也在这个量级。原先这两句紧跟在 `animate().start()`
     *   后面同步执行：动画首帧被 I/O 顶掉（面板先「愣」一下），而重载的结果又恰好落在动画末尾那几帧，
     *   于是收起动画的最后一下必然掉帧甚至跳一下。现在整块重活挪到面板已经消失之后再跑。
     */
    private void closeGroupOverlay() {
        if (groupOverlay == null || groupOverlay.getVisibility() != View.VISIBLE) return;
        if (groupOverlayClosing) return; // 收起动画进行中：忽略重复请求（连按返回/连点遮罩）
        // 组内多选进行中：返回键 / 点遮罩 / 点工具栏护栏 / 点顶栏返回都只退出多选，不收起浮层
        if (groupSelectionActive) {
            exitGroupSelectionMode();
            return;
        }
        groupOverlayClosing = true;
        final int exitToken = ++groupOverlayExitToken;
        currentGroup = null;
        hideGroupKeyboard();
        setGroupToolbarGuardVisible(false);  // 收起时立即放开工具栏（与去掉模糊同步）
        applyBackgroundBlur(false); // 先去掉模糊，滑出过程每帧都更轻（低版本本就是空操作）
        float panelHeight = groupPanelHeightPx();
        if (groupPanel != null) {
            groupPanel.animate().translationY(panelHeight).setDuration(GROUP_OVERLAY_EXIT_MS).start();
        }
        if (groupOverlayScrim != null) {
            groupOverlayScrim.animate().alpha(0f).setDuration(GROUP_OVERLAY_EXIT_MS).start();
        }
        // 收尾排在动画之后，多留一帧余量（设备慢时动画可能晚一两帧才开始）
        final int token = exitToken;
        final int finishDelay = GROUP_OVERLAY_EXIT_MS + 40;
        groupOverlay.postDelayed(() -> finishClosingGroupOverlay(token), finishDelay);
    }

    // 收起动画结束后的收尾：隐藏浮层、复位动画属性，最后才做重活
    private void finishClosingGroupOverlay(int token) {
        if (token != groupOverlayExitToken) return; // 已被新的打开/关闭取代，放弃这次收尾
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
        // 组内漫画的归属 / 数量 / 封面可能已变化，回书架时重载分组与当前页漫画。
        // 再等两帧，让「面板已消失」这一帧先呈现出来，重活不与收尾抢同一帧。
        groupOverlay.postDelayed(this::reloadShelfAfterGroupClosed, 120);
    }

    // 分组浮层收起之后的书架重载。读盘 + 重绑适配器都很重（必须在主线程做 UI 部分），
    // 但绝不能与收起动画重叠，所以只从这里、且在面板消失之后调用。
    private void reloadShelfAfterGroupClosed() {
        if (isFinishing() || isDestroyed()) return;
        loadBookShelves();
        loadComicsAfterDataChange();
    }

    /**
     * 工具栏护栏的点击统一入口：缩回「当前打开着」的分组浮层（漫画或电子书，二选一）。
     * 工具栏本身 elevation=4dp 比分组浮层(scrim elevation 0)更靠上、原本仍可点，
     * 护栏(elevation 8dp)压在它之上拦截触摸，点工具栏任意处就走这里。
     */
    private void closeAnyGroupOverlay() {
        if (groupOverlay != null && groupOverlay.getVisibility() == View.VISIBLE) {
            closeGroupOverlay();
        } else if (ebookFragment != null && ebookFragment.isGroupOverlayOpen()) {
            ebookFragment.closeGroupOverlay();
        }
    }

    /**
     * 分组弹出时同步「工具栏护栏」与「添加悬浮球」的显隐（漫画 / 电子书共用一套入口）。
     *
     * <p>悬浮球在这里**直接隐藏**而不是只靠模糊：分组里本来就不提供「添加漫画/电子书」入口
     * （往分组加内容请回书架拖拽），留一个糊在遮罩上的球既没用又容易误点。
     * 隐藏前先记住它当时的可见性，收起时原样还原 —— 因为多选模式也会隐藏悬浮球，
     * 无脑设回 VISIBLE 会把多选态的悬浮球顶出来。</p>
     */
    public void setGroupToolbarGuardVisible(boolean visible) {
        if (groupToolbarGuard != null) {
            groupToolbarGuard.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
        View fab = findViewById(R.id.add_comic_button);
        if (fab != null) {
            if (visible) {
                if (fab.getVisibility() == View.VISIBLE) {
                    fabVisibleBeforeGroupOverlay = true;
                }
                fab.setVisibility(View.GONE);
                hideAddMenu();
            } else if (fabVisibleBeforeGroupOverlay) {
                fabVisibleBeforeGroupOverlay = false;
                fab.setVisibility(View.VISIBLE);
            }
        }
    }

    /**
     * 面板高度（px）：滑入/滑出动画的位移。面板 {@code match_parent} 撑满浮层，
     * 故位移 = 浮层实测高度（工具栏下沿 → 屏幕底）；浮层还没量出来时退回屏幕高度
     * （只影响首帧动画的起点，多滑一点不会露馅，少滑一点会看到面板「跳」一下）。
     */
    private float groupPanelHeightPx() {
        if (groupPanel != null && groupPanel.getHeight() > 0) return groupPanel.getHeight();
        if (groupOverlay != null && groupOverlay.getHeight() > 0) return groupOverlay.getHeight();
        return getResources().getDisplayMetrics().heightPixels;
    }

    /**
     * 当前「视图大小」下的网格列宽（px）：只由 <b>屏幕宽 / 列数 / 间距</b> 决定，
     * 与任何 View 的实测宽度无关。书架页网格、分组浮层宫格两处统一用它，
     * 保证三处卡片同宽，且切书架 / 重绑 / ViewHolder 复用时缩略图尺寸恒定不变。
     * （书架页那一份在 BookShelfPagerAdapter.gridColumnWidthPx()，公式完全一致。）
     */
    private int computeGridItemWidthPx() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int spacing = getResources().getDimensionPixelSize(R.dimen.comic_item_spacing);
        int edge = getResources().getDimensionPixelSize(R.dimen.comic_grid_edge);
        int columns = Math.max(1, getColumnCount());
        // 与 BookShelfPagerAdapter.gridColumnWidthPx() 同一公式：左右各 edge、列间 spacing
        return Math.max(1, (screenW - 2 * edge - (columns - 1) * spacing) / columns);
    }

    // 收起搜索键盘（关闭面板 / 返回书架时用，避免键盘留在屏幕上）
    private void hideGroupKeyboard() {
        if (groupSearchEdit == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(groupSearchEdit.getWindowToken(), 0);
        groupSearchEdit.clearFocus();
    }

    /**
     * 书架背景虚化：把除分组面板以外的所有顶层视图做模糊（API 31+ 的 RenderEffect）。
     * 低版本没有该 API，只靠面板外的遮罩压暗，效果降级但不影响功能。
     */
    private void applyBackgroundBlur(boolean on) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return;
        ViewGroup root = findViewById(R.id.container);
        if (root == null) return;
        RenderEffect effect = null;
        if (on) {
            try {
                // 半径按密度换算成 px（24 左右在手机上有明显「毛玻璃」感且不太吃性能）
                float radius = 12 * getResources().getDisplayMetrics().density;
                effect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.MIRROR);
            } catch (Throwable t) {
                Log.w(TAG, "创建背景模糊效果失败，仅使用遮罩", t);
                return;
            }
        }
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child == null || child == groupOverlay) continue; // 面板自身不模糊
            try {
                child.setRenderEffect(effect);
            } catch (Throwable t) {
                Log.w(TAG, "应用背景模糊失败", t);
            }
        }
    }

    // ==================== 分组内多选（长按组内漫画进入） ====================
    //
    // 与书架多选同一套交互（普通态长按任一条目 = 进入多选并选中它，已在多选态再长按 = 退出多选），
    // 但底栏第二枚按钮**不叫「移动」而叫「移出分组」**：分组只有一层、没有别的去处，
    // 把它退回书架就是唯一的动作，叫「移动」会让人以为还要再选一个目标书架。
    // 底栏是「全选 / 移出分组 / 删除 / 取消」四枚等宽按钮，与书架底栏同形（圆角实底 + 白字 + 40dp）。
    // ★「移出分组」：漫画仍留在原书架、只是变成书架上的单本，所以**不能**动 BookShelf.comicIds，
    //   也**不能**删本地文件。它是破坏性操作（组被清空时分组还会被自动删除）→ 必须先弹确认框。
    // ★「删除」：从分组移除 + 从漫画库移除（保留本地文件），同样走确认框。
    // ★底栏用面板自带的 @id/group_batch_bar（见上面字段注释），不复用书架那两枚 Activity 级视图。

    /** 组内多选的计数与按钮可用性：顶栏数量行改成「已选择 N 项」 */
    private void updateGroupSelectionTitle(int count) {
        if (groupCountText != null) {
            groupCountText.setText("已选择 " + count + " 项");
        }
        boolean has = count > 0;
        if (groupSelMoveButton != null) groupSelMoveButton.setEnabled(has);
        if (groupSelDeleteButton != null) groupSelDeleteButton.setEnabled(has);
    }

    /** 进入组内多选并选中初始条目（适配器在回调前已把该条加进选择集） */
    private void enterGroupSelectionMode(String initialKey, String label) {
        if (groupAdapter == null) return;
        groupSelectionActive = true;
        groupAdapter.setSelectionMode(true);
        if (initialKey != null) groupAdapter.toggleItemSelection(initialKey);
        if (groupBatchBar != null) groupBatchBar.setVisibility(View.VISIBLE);
        // 顶栏的收藏 / 重命名在多选期间收起：避免误触，也把宽度让给计数
        setGroupHeaderActionsVisible(false);
        updateGroupSelectionTitle(groupAdapter.getSelectedCount());
        Log.i(TAG, "进入分组内多选模式，初始选择: " + label);
    }

    /** 退出组内多选：只收底栏 / 复位顶栏与选择集，不改任何数据 */
    private void exitGroupSelectionMode() {
        if (!groupSelectionActive) {
            // 兜底：状态可能被外部复位过，这里仍把底栏收掉，避免残留
            if (groupBatchBar != null) groupBatchBar.setVisibility(View.GONE);
            return;
        }
        groupSelectionActive = false;
        if (groupBatchBar != null) groupBatchBar.setVisibility(View.GONE);
        setGroupHeaderActionsVisible(true);
        if (groupAdapter != null) groupAdapter.setSelectionMode(false);
        updateGroupHeader();
    }

    /** 顶栏右侧操作按钮（收藏 / 重命名）显隐 —— 组内多选期间收起 */
    private void setGroupHeaderActionsVisible(boolean visible) {
        int v = visible ? View.VISIBLE : View.GONE;
        if (groupFavoriteButton != null) groupFavoriteButton.setVisibility(v);
        if (groupRenameButton != null) groupRenameButton.setVisibility(v);
    }

    /**
     * 组内多选「移出分组」：把选中的漫画退回书架（仍留在原书架，只是变成书架上的单本）。
     *
     * <p>★确认框期间<b>不退出多选</b>：点「取消」要原样停在多选态（选择集与底栏都保留），
     * 所以 {@code exitGroupSelectionMode()} 只能放在「确定」回调里 —— 与
     * {@link #handleGroupBatchDelete()} 同一写法。选中集合在点击时就拷好
     * （{@code getSelectedComics()} 返回拷贝，{@code exitGroupSelectionMode} 会清空原选择集）。</p>
     */
    private void handleGroupBatchMoveOut() {
        if (groupAdapter == null || currentGroup == null) return;
        final List<Comic> selected = groupAdapter.getSelectedComics();
        if (selected.isEmpty()) {
            exitGroupSelectionMode();
            return;
        }
        // 移出分组会改动分组归属（组被清空时分组还会被自动删除）→ 先确认再执行
        GlassDialogs.message(this, isDarkMode(), "移出分组",
                "确定要把选中的 " + selected.size() + " 本漫画移出分组吗？",
                "确定", () -> {
                    exitGroupSelectionMode();
                    moveComicsOutOfGroup(selected);
                }, "取消", null);
    }

    /** 组内多选「删除」：从分组移除 + 从漫画库移除（与单本删除同口径，不删本地文件） */
    private void handleGroupBatchDelete() {
        if (groupAdapter == null || currentGroup == null) return;
        final List<Comic> selected = groupAdapter.getSelectedComics();
        if (selected.isEmpty()) {
            exitGroupSelectionMode();
            return;
        }
        // 正文写明「不删本地文件」：与电子书侧 ebook_delete_multi_confirm 同口径。
        // 组内删除框没有「同时删除本地文件」选项，光写「确定要删除吗」
        // 会让人以为磁盘上的原文件也一并没了。
        GlassDialogs.message(this, isDarkMode(), "删除",
                "确定要删除选中的 " + selected.size() + " 本漫画吗？",
                "确定", () -> {
                    exitGroupSelectionMode();
                    deleteComicsInGroup(selected);
                }, "取消", null);
    }

    // 移出分组（单本 / 批量共用）：仅从分组中移除，漫画仍留在原书架（作为单本漫画显示）。
    // ★刻意不动 BookShelf.comicIds 与本地文件：这一本仍在书架上，计数与文件都应保持不变。
    private void moveComicsOutOfGroup(List<Comic> comics) {
        if (currentGroup == null || comics == null || comics.isEmpty()) return;
        final ComicGroup group = currentGroup;
        // ★先把分组的排序键取好再动成员：移出之后成员变了、折算值会变，
        //   而移出的这一本要「继承分组的时间」——分组自己没有 lastReadTime，
        //   它在书架上的时间只能用分组的排序键（getSortTime）表达。
        final long groupTime = group.getSortTime();
        for (Comic c : comics) {
            group.removeComicId(c.getId());
            // 移出的这一本把 lastReadTime 抬到分组的排序时间（取两者较大值，
            // 绝不把已有时间改小）：否则它自己的进度可能还停在很早 / 从未读过，
            // 一离开分组就掉到书架最后。
            long t = Math.max(c.getLastReadTime(), groupTime);
            if (t > 0 && t != c.getLastReadTime()) {
                c.setLastReadTime(t);
                comicStorage.saveComic(c);
                comicStorage.saveLastReadTime(c.getPath(), t);
            }
        }
        if (group.getComicCount() == 0) {
            // ★组内漫画被全部移走 → 这个分组名存实亡，自动删除（否则书架上留一个点不开的空分组）
            comicStorage.deleteComicGroup(group.getId());
            forgetGroupCaches(group.getId());
            FileUtils.makeText(this, "已移出分组");
            // 浮层正开着一个刚被删掉的分组：走正常收起流程
            //（它内部会在动画结束后重载书架，卡片随之消失）
            closeGroupOverlay();
            return;
        }
        comicStorage.updateComicGroup(group);
        FileUtils.makeText(this, "已移出分组，已回到书架");
        updateGroupHeader();
        reloadGroupComics();
        // 书架上的分组卡片数量与封面拼贴随之变化，同步刷新
        loadBookShelves();
        loadComicsAfterDataChange();
    }

    // 删除漫画（单本 / 批量共用）：从分组移除 + 从漫画库移除 + 同步摘掉所属书架的成员登记。
    private void deleteComicsInGroup(List<Comic> comics) {
        if (currentGroup == null || comics == null || comics.isEmpty()) return;
        final ComicGroup group = currentGroup;
        for (Comic c : comics) group.removeComicId(c.getId());
        final boolean emptied = group.getComicCount() == 0;
        if (emptied) {
            // ★组内漫画被删光 → 分组名存实亡，直接删掉分组记录
            //（与「全部移出」同一口径；不必先落一次空成员表）
            comicStorage.deleteComicGroup(group.getId());
            forgetGroupCaches(group.getId());
        } else {
            comicStorage.updateComicGroup(group);
        }
        for (Comic c : comics) {
            comicStorage.removeComicPath(c.getPath());
            // ★同步把它所属书架的成员列表也去掉，否则书架标签上的计数不会减少
            //（分组只是「显示形态」，漫画本身仍然登记在 BookShelf.comicIds 里；
            //  只从分组移除会让书架计数虚高）。移出分组则**不能**这么做 —— 那一本仍然留在书架上。
            if (c.getShelfId() != null) {
                BookShelf ownerShelf = findBookShelfById(c.getShelfId());
                if (ownerShelf != null) {
                    ownerShelf.removeComicId(c.getId());
                    comicStorage.updateBookshelf(ownerShelf);
                }
            }
        }
        if (emptied) {
            FileUtils.makeText(this, "已删除");
            // 浮层正开着一个刚被删掉的分组：走正常收起流程
            //（它内部会在动画结束后重载书架）
            closeGroupOverlay();
            return;
        }
        FileUtils.makeText(this, "已删除");
        updateGroupHeader();
        reloadGroupComics();
        loadBookShelves();
        loadComicsAfterDataChange();
    }

    // ===== 分组卡片数据（封面拼贴 + 排序派生键）的内存缓存 =====
    // 为什么要缓存：退出分组弹窗会 loadBookShelves() + loadComics()，前者按存储重建 allGroupList
    // （新实例的 coverPaths 为 null、排序键也是默认值），后者才在后台线程重新解析。没有缓存时
    // 卡片会先渲染成占位图、分组名次也会先按旧键排一次 —— 用户看到的就是「缩略图闪一下」「分组位置跳一下」。
    // 用 ConcurrentHashMap：算数据在后台线程、写回在 UI 线程，两边都会碰这几个 map。
    //
    // 封面路径缓存：<分组id, <漫画id, 封面路径>>。
    // ★不再缓存「4 张封面路径的数组」：拼贴顺序要跟着阅读更新（组内最近阅读在前），
    //   而成员签名（comicIds 拼接）在「组内某本被读过」时并不变 —— 按签名复用数组会让拼贴顺序
    //   永远停在第一次解析的结果（用户口径：分组缩略图里的顺序要跟着阅读变）。
    //   改成按漫画 id 缓存单张封面路径后，重排顺序只需重排 id + 取路径，一步文件解析都不用做。
    private final Map<String, Map<String, String>> groupCoverPathCache = new ConcurrentHashMap<>();
    // 排序派生键缓存：<分组id, long[]{最近阅读时间, 总页数}>。
    // ★ 这里【不能】只看成员签名：组内某本被读过之后 lastReadTime 变了、签名却没变，
    // 只按签名判断会让分组在书架上的名次永远停在旧顺序（这正是「读完组内第 2 本分组不动」的原因之一）。
    // 所以凡是拿到新数据的地方（后台解析、分组弹窗重载）都必须立刻覆盖写入本缓存。
    private final Map<String, long[]> groupStatsCache = new ConcurrentHashMap<>();

    // 分组卡片数据：封面拼贴（最多 4 张）+ 排序派生键（组内最近阅读时间 / 总页数）。
    // 两者都要遍历组内成员才能得到，所以一次后台遍历一起算好，不读两遍。
    private static final class GroupCardData {
        final List<String> covers = new ArrayList<>();
        long lastReadTime;
        int totalPages;
    }

    // 成员签名：分组内漫画 id 顺序拼接（组内漫画列表缓存的失效判据）
    private String groupCoverSignature(ComicGroup group) {
        List<String> ids = (group == null) ? null : group.getComicIds();
        return (ids == null || ids.isEmpty()) ? "" : TextUtils.join(",", ids);
    }

    // 组内成员 id：按「最近阅读时间」降序、稳定排序（与组内列表、分组名次同一口径）。
    // 调用方若已经读过一遍排序键，用带 times 的重载，别再读一次 —— 这条链每次刷新书架都会对
    // 每个分组跑一遍，重复读盘累积起来不小。
    private List<String> orderComicIdsByLastRead(List<String> ids) {
        Map<String, Long> times = new HashMap<>();
        if (ids != null && !ids.isEmpty()) {
            // 批量取（一次 SP 全表快照），别逐本查表：本方法每次刷新书架都会对每个分组跑一遍
            Map<String, long[]> keys = comicStorage.loadComicSortKeysBatch(ids);
            for (String id : ids) {
                if (id == null) continue;
                long[] k = keys.get(id);
                times.put(id, (k != null) ? k[0] : 0L);
            }
        }
        return orderComicIdsByLastRead(ids, times);
    }

    private List<String> orderComicIdsByLastRead(List<String> ids, Map<String, Long> times) {
        List<String> ordered = new ArrayList<>();
        if (ids == null || ids.isEmpty()) return ordered;
        ordered.addAll(ids);
        // Collections.sort 是 TimSort（稳定）：都没读过时时间同为 0，保持录入顺序，拼贴不会莫名换位
        Collections.sort(ordered, (a, b) -> {
            long ta = (a != null && times.get(a) != null) ? times.get(a) : 0L;
            long tb = (b != null && times.get(b) != null) ? times.get(b) : 0L;
            return Long.compare(tb, ta); // 最近阅读在前
        });
        return ordered;
    }

    // 记下「成员 -> 封面路径」（调用方已持有 Comic 对象，路径现成，不产生额外 I/O）。
    // 只记非空路径：没有封面的成员再解析也变不出封面，记了反而让「文件是否还在」的判断失效。
    // 只增不删：id 由路径哈希得来，同一个 id 永远指同一本漫画，遗留条目不会张冠李戴。
    private void rememberGroupCoverPaths(ComicGroup group, List<Comic> comics) {
        if (group == null || comics == null || comics.isEmpty()) return;
        Map<String, String> paths = groupCoverPathCache.get(group.getId());
        if (paths == null) {
            paths = new ConcurrentHashMap<>();
            groupCoverPathCache.put(group.getId(), paths);
        }
        for (Comic c : comics) {
            if (c == null) continue;
            String cover = c.getCoverPath();
            if (cover != null) paths.put(c.getId(), cover);
        }
    }

    // 按给定顺序取分组的封面路径（最多 GROUP_COVER_MAX 张，跳过没有封面的成员）。
    // ★只能在后台线程调用：路径缓存里没有的成员要用 comicStorage.loadComic 解析封面（会扫文件系统）。
    // 解析结果写回路径缓存 —— 阅读顺序变化时只重排 id，不再重复解析。
    private List<String> resolveGroupCoverPaths(ComicGroup group, List<String> orderedIds) {
        List<String> covers = new ArrayList<>();
        if (group == null || orderedIds == null) return covers;
        Map<String, String> paths = groupCoverPathCache.get(group.getId());
        if (paths == null) {
            paths = new ConcurrentHashMap<>();
            groupCoverPathCache.put(group.getId(), paths);
        }
        for (String comicId : orderedIds) {
            if (covers.size() >= GROUP_COVER_MAX) break;
            if (comicId == null) continue;
            String path = paths.get(comicId);
            // 缓存命中也要核对封面文件是否还在（用户可能删了图 / 整个目录），这步放在后台线程做
            if (path != null && !new File(path).exists()) path = null;
            if (path == null) {
                try {
                    Comic c = comicStorage.loadComic(comicId, this);
                    path = (c != null) ? c.getCoverPath() : null;
                } catch (Exception e) {
                    Log.e(TAG, "解析分组封面失败: " + group.getName(), e);
                }
                if (path != null) paths.put(comicId, path);
            }
            if (path != null) covers.add(path);
        }
        return covers;
    }

    // 主线程首帧用：只用内存里的路径缓存拼封面，一步文件 I/O 都不做。
    // 「封面文件是否还在」不在这里核对（那要 stat 文件系统）—— 首帧宁可先显示已缓存的旧图，
    // 随后那次后台重算会纠正；缺路径的成员在本方法里直接跳过，槽位留占位块。
    private List<String> buildGroupCoversFromCache(ComicGroup group) {
        List<String> covers = new ArrayList<>();
        if (group == null) return covers;
        Map<String, String> paths = groupCoverPathCache.get(group.getId());
        if (paths == null || paths.isEmpty()) return covers;
        for (String comicId : orderComicIdsByLastRead(group.getComicIds())) {
            if (covers.size() >= GROUP_COVER_MAX) break;
            String path = (comicId != null) ? paths.get(comicId) : null;
            if (path != null) covers.add(path);
        }
        return covers;
    }

    // 记下排序派生键（后台线程算完、或分组弹窗重载完都可以调）
    private void rememberGroupStats(ComicGroup group, long lastReadTime, int totalPages) {
        if (group == null) return;
        groupStatsCache.put(group.getId(), new long[]{lastReadTime, totalPages});
    }

    // 某本漫画刚被读过（从阅读页返回）时调用：如果它属于某个分组，就把该分组的排序派生键
    // 抬高到这本的阅读时间，并写回 allGroupList 里的实例。
    // 为什么需要：分组内的漫画已经从书架扁平列表里剔除，上面按 path 匹配 comicList 的那段找不到它，
    // 于是分组的排序键会一直停在旧值 —— 表现就是「读了分组里的漫画，书架上的分组名次不动」。
    // 注意只在「有分组」时才反查，避免无分组用户白白解析一次分组 JSON。
    private void bumpGroupStatsForComic(Comic fresh) {
        if (fresh == null || allGroupList.isEmpty()) return;
        ComicGroup owner = comicStorage.findGroupContainingComic(fresh.getId());
        if (owner == null) return;
        // 组内顺序同步：那份组内列表缓存会被 openGroupOverlay 当首帧直接铺上，
        // 只更正分组的派生键而不动它，重新打开分组时首帧仍是旧顺序（要等后台读盘才纠正）。
        refreshCachedGroupComicOrder(owner, fresh);
        long[] stats = groupStatsCache.get(owner.getId());
        long time = (stats != null) ? stats[0] : 0L;
        int pages = (stats != null) ? (int) stats[1] : owner.getComicCount();
        if (fresh.getLastReadTime() <= time) return; // 不是更近的一次阅读，不用动
        long newTime = fresh.getLastReadTime();
        rememberGroupStats(owner, newTime, pages);
        // ★分组的排序键优先取 manualSortTime（建组 / 拖动写下的显式摆位），
        //   只更新折算值 sortTime 分组名次永远不会变 —— 这正是「读了组内的漫画，书架上的分组不提前」的根因。
        //   阅读就等价于「把这个分组按这次阅读时间重新摆位」，所以读毕把显式摆位清掉，
        //   排序键回落到折算值（= 刚读这本的时间），分组立刻跟着这次阅读前移。
        //   （只清 manualSortTime，不动 favorite / name / shelfId / 成员；本来为 0 时不落盘。
        //     与电子书侧 TxtLibraryManager.touchGroupForBook 同一套做法。）
        comicStorage.clearGroupManualSortTime(fresh.getId());
        for (ComicGroup g : allGroupList) {
            if (g.getId().equals(owner.getId())) {
                g.setSortStats(newTime, pages);
                g.setManualSortTime(0);
                break;
            }
        }
    }

    // 把「刚读过的那本」的最新进度/时间同步进组内列表缓存，并按当前排序方式重排它。
    // 这样重开分组时首帧就是正确顺序（收藏优先 + 当前排序方式），不必等后台 reloadGroupComics。
    private void refreshCachedGroupComicOrder(ComicGroup group, Comic fresh) {
        if (group == null || fresh == null) return;
        List<Comic> cached = groupComicCache.get(group.getId());
        if (cached == null || cached.isEmpty()) return;
        boolean changed = false;
        for (Comic c : cached) {
            if (c != null && fresh.getId().equals(c.getId())) {
                c.setLastReadTime(fresh.getLastReadTime());
                c.setLastReadPage(fresh.getLastReadPage());
                changed = true;
                break;
            }
        }
        if (!changed) return;
        // 与书架、组内真实加载同一套规则，避免缓存首帧和随后的真实结果顺序不一致
        sortComics(cached, currentSortType);
    }

    // 主线程：把缓存里的封面与排序键直接写回刚加载出来的分组实例（不查文件，避免主线程 I/O；
    // 万一封面文件真没了，后台那一次重算会再纠正）。必须在通知适配器之前调用，
    // 卡片首帧才有图，分组名次也才是最新一次的排序键算出来的。
    private void applyCachedGroupCardData(List<ComicGroup> groups) {
        if (groups == null || groups.isEmpty()) return;
        for (ComicGroup g : groups) {
            // 封面：优先用内存里的「漫画id→封面路径」缓存现拼（buildGroupCoversFromCache 内部按阅读时间排序、
            // 一步文件解析都不做），卡片首帧就有正确顺序的图；等后台那次 resolveGroupCardData 再用真实结果覆盖。
            Map<String, String> paths = groupCoverPathCache.get(g.getId());
            if (paths != null && !paths.isEmpty()) {
                g.setCoverPaths(buildGroupCoversFromCache(g));
            }
            // 排序键不受成员签名约束：读没读过不会改签名，只要缓存里有就用最新的
            long[] stats = groupStatsCache.get(g.getId());
            if (stats != null) g.setSortStats(stats[0], (int) stats[1]);
        }
    }

    // 后台解析分组卡片数据：封面缩略图（最多 4 张）+ 排序派生键（组内最近阅读时间 / 总页数）。
    // 必须在后台线程调用——会读存储。
    // 封面优先用缓存（命中就不再逐本 loadComic）；排序键【每次都要重算】：
    // 组内某本被读过之后 lastReadTime 就变了，而成员签名（comicIds）并没有变，
    // 用签名给排序键做缓存会让分组在书架上的名次永远停在旧的顺序上。
    private GroupCardData resolveGroupCardData(ComicGroup group) {
        GroupCardData data = new GroupCardData();
        if (group == null) return data;
        long latest = 0L;
        long totalPages = 0L;
        // 排序派生键：遍历成员（轻量读法，不构造 Comic 对象，分组大时差别明显），
        // 同时把每个成员的阅读时间备进 times，供下面拼封面时按「最近阅读」排序。
        Map<String, Long> times = new HashMap<>();
        // 一次拿全组排序键：原来逐本 loadComicSortKeys（每个成员一次 SP 查表 + 一次 split），
        // 而这条链每次刷新书架都要对【每个分组】跑一遍，总成员数上千时累积明显
        Map<String, long[]> batchKeys = comicStorage.loadComicSortKeysBatch(group.getComicIds());
        for (String comicId : group.getComicIds()) {
            long[] keys = (comicId != null) ? batchKeys.get(comicId) : null;
            if (keys == null) keys = new long[]{0L, 0};
            times.put(comicId, keys[0]);
            if (keys[0] > latest) latest = keys[0];
            totalPages += keys[1];
        }
        data.lastReadTime = latest;
        data.totalPages = (totalPages > Integer.MAX_VALUE) ? Integer.MAX_VALUE : (int) totalPages;
        // 封面拼贴按「最近阅读」排序：读完组内某本，它的封面立即顶到第一格
        // （这正是「读完分组内漫画、书架上分组缩略图不跟着重排」的根因）。
        // 排序键在上方的循环里已备好，这里只现排一次；resolveGroupCoverPaths 内部用
        // groupCoverPathCache 命中即跳过解析封面、只 stat 一次文件，没命中才 loadComic，
        // 所以每轮刷新只是几次轻量查表，不会重复读盘；它同时把封面路径写回该缓存，
        // 让首帧（applyCachedGroupCardData）与分组浮层（reloadGroupComics）也能取到。
        List<String> orderedIds = orderComicIdsByLastRead(group.getComicIds(), times);
        data.covers.addAll(resolveGroupCoverPaths(group, orderedIds));
        rememberGroupStats(group, data.lastReadTime, data.totalPages);
        return data;
    }

    // 把后台解析好的分组卡片数据写回 allGroupList 持有的分组实例（只能在主线程调用）
    private void applyGroupCardData(Map<String, GroupCardData> dataMap) {
        if (dataMap == null || dataMap.isEmpty() || allGroupList.isEmpty()) return;
        for (ComicGroup g : allGroupList) {
            GroupCardData data = dataMap.get(g.getId());
            if (data == null) continue;
            g.setCoverPaths(data.covers);
            g.setSortStats(data.lastReadTime, data.totalPages);
        }
    }

    // ===== 分组内漫画列表的内存缓存 =====
    // 与封面缓存同理：重新打开同一个分组时，若必须先等后台 loadComic 读完才出列表，
    // 用户会先看到一屏占位块。签名（成员 id 拼接）未变时先用缓存铺上，卡片首帧就有图；
    // 紧接着那次 reloadGroupComics 仍会照常跑，用真实结果覆盖（缓存只负责首帧观感，不负责正确性）。
    private final Map<String, List<Comic>> groupComicCache = new ConcurrentHashMap<>();
    private final Map<String, String> groupComicSignatureCache = new ConcurrentHashMap<>();

    private List<Comic> findCachedGroupComics(ComicGroup group) {
        if (group == null) return null;
        List<Comic> cached = groupComicCache.get(group.getId());
        if (cached == null) return null;
        if (!groupCoverSignature(group).equals(groupComicSignatureCache.get(group.getId()))) return null;
        return new ArrayList<>(cached);
    }

    private void rememberGroupComics(ComicGroup group, List<Comic> comics) {
        if (group == null || comics == null) return;
        groupComicCache.put(group.getId(), new ArrayList<>(comics));
        groupComicSignatureCache.put(group.getId(), groupCoverSignature(group));
    }

    // ========== 书架相关方法实现 ==========

    @Override
    public void onBookShelfClick(BookShelf bookShelf) {
        try {
            // 如果当前在多选模式，先退出多选模式
            if (comicAdapter != null && comicAdapter.isSelectionMode()) {
                exitSelectionMode();
            }

            // 处理null书架的情况（返回首页）
            if (bookShelf == null) {
                comicViewPager.setCurrentItem(0, true);
                return;
            }

            // 检查是否点击的是当前已选中的书架
            if (selectedBookShelf != null && selectedBookShelf.getId().equals(bookShelf.getId())) {
                // 如果点击的是当前已选中的书架，返回首页
                // 标记保持书架列表当前滚动位置，避免回弹到第一个书架
                keepShelfListScroll = true;
                comicViewPager.setCurrentItem(0, true);
            } else {
                // 点击的是其他书架：立即高亮，并切换到该书架对应的 ViewPager2 页面
                if (bookShelfAdapter != null) {
                    bookShelfAdapter.setSelectedShelfId(bookShelf.getId());
                }
                int position = findBookShelfPosition(bookShelf.getId()) + 1; // +1 因为 page 0 是首页
                comicViewPager.setCurrentItem(position, true);
            }
        } catch (Exception e) {
            Log.e(TAG, "切换书架时发生错误", e);
            FileUtils.makeText(this, "切换书架时发生错误");
        }
    }

    @Override
    public void onBookShelfLongClick(BookShelf bookShelf) {
        // 漫画多选模式下屏蔽书架操作菜单，避免与选择手势冲突
        if (comicAdapter != null && comicAdapter.isSelectionMode()) {
            return;
        }
        // 书架操作改为底部抽屉，更现代且便于单手操作
        final boolean isFavorite = bookShelf != null && bookShelf.isFavorite();
        BottomSheetDialog sheet = MaterialDialogs.bottomSheet(this, isDarkMode());
        View content = LayoutInflater.from(getDialogThemedContext(isDarkMode(), true))
                .inflate(R.layout.dialog_operations_sheet, null);
        ListView listView = content.findViewById(R.id.actions_list);

        // 标题动态加上书架名称
        TextView sheetTitle = content.findViewById(R.id.sheet_title);
        if (sheetTitle != null) {
            sheetTitle.setText(bookShelf != null
                    ? "书架操作（" + bookShelf.getName() + "）"
                    : "书架操作");
        }

        final String[] labels = {isFavorite ? "取消收藏" : "收藏", "重命名", "删除"};
        // 收藏=实心星、取消收藏=空心星
        final int[] icons = {isFavorite ? R.drawable.ic_star_empty : R.drawable.ic_star_filled,
                R.drawable.ic_sheet_edit, R.drawable.ic_sheet_delete};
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
                // 收藏/取消收藏图标不再用紫色：收藏=实心黄星，取消收藏=空心蓝星（夜间清晰）
                int tint;
                if (i == 0) {
                    tint = isFavorite ? R.color.dialog_btn_blue : R.color.star_yellow;
                } else if (danger[i]) {
                    tint = R.color.dialog_danger;
                } else {
                    tint = R.color.dialog_btn_blue; // 重命名用蓝色（不再紫色 shelfStyleAccent）
                }
                icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                        ContextCompat.getColor(p.getContext(), tint)));
                text.setText(labels[i]);
                text.setTextColor(ContextCompat.getColor(p.getContext(),
                        danger[i] ? R.color.dialog_danger
                                : (isDarkMode() ? android.R.color.white : R.color.dialog_text_primary_light)));
                return cv;
            }
        });

        listView.setOnItemClickListener((parent, view, position, id) -> {
            switch (position) {
                case 0:
                    onFavoriteClick(bookShelf);
                    break;
                case 1:
                    renameBookShelf(bookShelf);
                    break;
                case 2:
                    deleteBookShelf(bookShelf);
                    break;
            }
            sheet.dismiss();
        });

        sheet.setContentView(content);
        sheet.show();
    }

    @Override
    public void onFavoriteClick(BookShelf bookShelf) {
        // 切换书架收藏状态
        boolean newFavoriteStatus = !bookShelf.isFavorite();
        bookShelf.setFavorite(newFavoriteStatus);

        // 显示收藏状态变化提示
        if (newFavoriteStatus) {
            FileUtils.makeText(this, "书架已收藏");
        } else {
            FileUtils.makeText(this, "已取消书架收藏");
        }

        // 保存收藏状态到存储
        comicStorage.updateBookshelf(bookShelf);

        // 重新排序并刷新书架列表
        sortBookShelves();
        bookShelfAdapter.notifyDataSetChanged();
    }

    // 展示所有书架（底部抽屉，带搜索过滤），点击某项跳转到对应书架
    private void showAllBookShelvesDialog() {
        if (bookShelfList == null || bookShelfList.isEmpty()) {
            FileUtils.makeText(this, "暂无书架");
            return;
        }
        showShelfPickerSheet("所有书架", true, (shelf, sheet) -> {
            // 首页（shelf == null）跳转到第 0 页；否则跳到对应书架（page 0 是首页，所以 +1）
            int target = (shelf == null) ? 0 : findBookShelfPosition(shelf.getId()) + 1;
            // 记录待高亮书架（首页不高亮），跳转后触发高亮反馈
            pendingHighlightShelfId = (shelf == null) ? null : shelf.getId();
            comicViewPager.setCurrentItem(target, true);
            sheet.dismiss();
        });
    }

    // 书架选择底部抽屉（移动到书架 / 所有书架共用）
    private interface ShelfPickCallback {
        void onPick(BookShelf shelf, BottomSheetDialog sheet);
    }

    private void fillShelfSheet(List<BookShelf> displayShelves, List<String> labels,
                                List<BookShelf> allShelves, boolean showHome, String query) {
        displayShelves.clear();
        labels.clear();
        if (showHome) {
            displayShelves.add(null);
            labels.add("首页");
        }
        String q = (query == null) ? "" : query.trim().toLowerCase();
        for (BookShelf sh : allShelves) {
            if (q.isEmpty() || sh.getName().toLowerCase().contains(q)) {
                displayShelves.add(sh);
                labels.add((sh.isFavorite() ? "★ " : "") + sh.getName() + "（" + sh.getComicCount() + "）");
            }
        }
    }

    private void showShelfPickerSheet(String title, boolean showHome, ShelfPickCallback cb) {
        if (bookShelfList == null || bookShelfList.isEmpty()) {
            FileUtils.makeText(this, "请先创建书架");
            return;
        }
        final List<BookShelf> allShelves = new ArrayList<>(bookShelfList);
        final List<BookShelf> displayShelves = new ArrayList<>();
        final List<String> labels = new ArrayList<>();

        BottomSheetDialog sheet = MaterialDialogs.bottomSheet(this, isDarkMode());
        View content = LayoutInflater.from(getDialogThemedContext(isDarkMode(), true))
                .inflate(R.layout.dialog_move_sheet, null);
        ((TextView) content.findViewById(R.id.sheet_title)).setText(title);
        EditText searchEdit = content.findViewById(R.id.search_edit);
        RecyclerView listView = content.findViewById(R.id.bookshelf_list);

        // 限制列表最大高度，避免内容把整个 BottomSheet 拉满全屏；
        // RecyclerView 支持嵌套滚动协调，列表内滑动滚列表、到边界才拖拽 Sheet。
        int maxListHeight = (int) (getResources().getDisplayMetrics().heightPixels * 0.55f);
        ViewGroup.LayoutParams lp = listView.getLayoutParams();
        lp.height = maxListHeight;
        listView.setLayoutParams(lp);
        listView.setLayoutManager(new LinearLayoutManager(this));

        final RecyclerView.Adapter<RecyclerView.ViewHolder> adapter =
                new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override
            public int getItemCount() { return displayShelves.size(); }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
                View v = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_sheet_shelf, parent, false);
                return new RecyclerView.ViewHolder(v) {};
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                BookShelf s = displayShelves.get(position);
                ImageView icon = holder.itemView.findViewById(R.id.row_icon);
                TextView text = holder.itemView.findViewById(R.id.row_text);
                if (s == null) {
                    icon.setVisibility(View.GONE);
                    text.setText("首页");
                } else {
                    if (s.isFavorite()) {
                        icon.setVisibility(View.VISIBLE);
                        icon.setImageResource(R.drawable.ic_star_filled);
                        // 收藏星标：夜间用黄色（暗紫在深色背景对比度低），日间保持主题紫
                        int starColor = isDarkMode() ? R.color.star_yellow : R.color.shelfStyleAccent;
                        icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                                ContextCompat.getColor(MainActivity.this, starColor)));
                    } else {
                        icon.setVisibility(View.GONE);
                    }
                    text.setText(s.getName() + "（" + s.getComicCount() + "）");
                }
                holder.itemView.setOnClickListener(v -> {
                    int pos = holder.getAdapterPosition();
                    if (pos < 0 || pos >= displayShelves.size()) return;
                    cb.onPick(displayShelves.get(pos), sheet);
                });
            }
        };
        listView.setAdapter(adapter);
        fillShelfSheet(displayShelves, labels, allShelves, showHome, "");
        adapter.notifyDataSetChanged();

        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                fillShelfSheet(displayShelves, labels, allShelves, showHome, s.toString());
                adapter.notifyDataSetChanged();
            }
            @Override
            public void afterTextChanged(Editable s) { }
        });

        sheet.setContentView(content);
        sheet.show();
    }

    /**
     * 批量移动抽屉（「移动到书架 / 移动到分组」两个标签共用 dialog_move_sheet）。
     * <p>书架页：把选中的漫画与分组搬到目标书架 —— 具体怎么搬交给调用方的 onPickShelf。</p>
     * <p>分组页：只列**当前书架**内的分组，点选即把选中的漫画移进该分组。走的是
     * {@link #addComicsIntoGroupByDrag}，与「把漫画拖到分组上」完全同一套逻辑
     * （归属对齐、缓存失效、从扁平列表摘除、退出多选都在里面）。</p>
     * <p>两种情况不显示标签行：① 选中的是分组（分组不能移进分组）；② 一个书架都没有 ——
     * 那时直接以分组页打开，让「只在首页」的用户也能把漫画归组。</p>
     */
    private void showBatchMoveSheet(final List<Comic> comicsToMove, final List<ComicGroup> groupsToMove,
                                    final ShelfPickCallback onPickShelf) {
        final boolean hasShelves = bookShelfList != null && !bookShelfList.isEmpty();
        final boolean canMoveIntoGroup = (groupsToMove == null || groupsToMove.isEmpty())
                && comicsToMove != null && !comicsToMove.isEmpty();
        if (!hasShelves && !canMoveIntoGroup) {
            FileUtils.makeText(this, "请先创建书架");
            return;
        }

        final List<BookShelf> allShelves = hasShelves ? new ArrayList<>(bookShelfList) : new ArrayList<>();
        final List<BookShelf> displayShelves = new ArrayList<>();
        final List<String> shelfLabels = new ArrayList<>();
        final List<ComicGroup> displayGroups = new ArrayList<>();
        final String curShelfId = (selectedBookShelf != null) ? selectedBookShelf.getId() : null;
        final boolean showHome = (selectedBookShelf != null);

        final BottomSheetDialog sheet = MaterialDialogs.bottomSheet(this, isDarkMode());
        View content = LayoutInflater.from(getDialogThemedContext(isDarkMode(), true))
                .inflate(R.layout.dialog_move_sheet, null);
        final TextView titleView = content.findViewById(R.id.sheet_title);
        final EditText searchEdit = content.findViewById(R.id.search_edit);
        final com.google.android.material.textfield.TextInputLayout searchLayout =
                content.findViewById(R.id.search_layout);
        final View tabsRow = content.findViewById(R.id.sheet_tabs);
        final TextView tabShelf = content.findViewById(R.id.sheet_tab_shelf);
        final TextView tabGroup = content.findViewById(R.id.sheet_tab_group);
        final RecyclerView shelfListView = content.findViewById(R.id.bookshelf_list);
        final RecyclerView groupListView = content.findViewById(R.id.group_list);
        final TextView groupEmpty = content.findViewById(R.id.group_empty);
        final View groupCreateRow = content.findViewById(R.id.group_create_row);
        final View groupCreateDivider = content.findViewById(R.id.group_create_divider);
        final ImageView groupCreateIcon = content.findViewById(R.id.group_create_icon);
        final TextView groupCreateText = content.findViewById(R.id.group_create_text);

        // 「新建分组（用所选 N 本）」：只有「手上真有选中的漫画」时才有意义
        // （从「所有书架」进这个抽屉时 canMoveIntoGroup=false，那一行整个不出现）
        final int newGroupCount = (comicsToMove != null) ? comicsToMove.size() : 0;
        final boolean canCreateGroupHere = canMoveIntoGroup && newGroupCount > 0;
        if (canCreateGroupHere) {
            groupCreateText.setText("新建分组（用所选 " + newGroupCount + " 本）");
            int createAccent = ContextCompat.getColor(this,
                    isDarkMode() ? R.color.shelfCardSelectedStroke : R.color.shelfStyleAccent);
            groupCreateText.setTextColor(createAccent);
            groupCreateIcon.setImageTintList(
                    android.content.res.ColorStateList.valueOf(createAccent));
        }

        // 两个列表同一个高度上限：避免内容把整个抽屉拉满全屏；
        // RecyclerView 支持嵌套滚动协调，列表内滑动滚列表、到边界才拖拽抽屉。
        int maxListHeight = (int) (getResources().getDisplayMetrics().heightPixels * 0.55f);
        for (RecyclerView rv : new RecyclerView[]{shelfListView, groupListView}) {
            ViewGroup.LayoutParams lp = rv.getLayoutParams();
            lp.height = maxListHeight;
            rv.setLayoutParams(lp);
            rv.setLayoutManager(new LinearLayoutManager(this));
        }

        final RecyclerView.Adapter<RecyclerView.ViewHolder> shelfAdapter =
                new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override
            public int getItemCount() { return displayShelves.size(); }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
                View v = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_sheet_shelf, parent, false);
                return new RecyclerView.ViewHolder(v) {};
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                BookShelf s = displayShelves.get(position);
                ImageView icon = holder.itemView.findViewById(R.id.row_icon);
                TextView text = holder.itemView.findViewById(R.id.row_text);
                if (s == null) {
                    icon.setVisibility(View.GONE);
                    text.setText("首页");
                } else {
                    if (s.isFavorite()) {
                        icon.setVisibility(View.VISIBLE);
                        icon.setImageResource(R.drawable.ic_star_filled);
                        int starColor = isDarkMode() ? R.color.star_yellow : R.color.shelfStyleAccent;
                        icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                                ContextCompat.getColor(MainActivity.this, starColor)));
                    } else {
                        icon.setVisibility(View.GONE);
                    }
                    text.setText(s.getName() + "（" + s.getComicCount() + "）");
                }
                holder.itemView.setOnClickListener(v -> {
                    int pos = holder.getAdapterPosition();
                    if (pos < 0 || pos >= displayShelves.size()) return;
                    if (onPickShelf != null) onPickShelf.onPick(displayShelves.get(pos), sheet);
                });
            }
        };

        final RecyclerView.Adapter<RecyclerView.ViewHolder> groupAdapter =
                new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override
            public int getItemCount() { return displayGroups.size(); }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
                View v = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_sheet_shelf, parent, false);
                return new RecyclerView.ViewHolder(v) {};
            }

            @Override
            public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
                ComicGroup g = displayGroups.get(position);
                ImageView icon = holder.itemView.findViewById(R.id.row_icon);
                TextView text = holder.itemView.findViewById(R.id.row_text);
                if (g.isFavorite()) {
                    icon.setVisibility(View.VISIBLE);
                    icon.setImageResource(R.drawable.ic_star_filled);
                    int starColor = isDarkMode() ? R.color.star_yellow : R.color.shelfStyleAccent;
                    icon.setImageTintList(android.content.res.ColorStateList.valueOf(
                            ContextCompat.getColor(MainActivity.this, starColor)));
                } else {
                    icon.setVisibility(View.GONE);
                }
                text.setText(g.getName() + "（" + g.getComicCount() + " 本）");
                holder.itemView.setOnClickListener(v -> {
                    int pos = holder.getAdapterPosition();
                    if (pos < 0 || pos >= displayGroups.size()) return;
                    ComicGroup target = displayGroups.get(pos);
                    sheet.dismiss();
                    if (comicsToMove == null || comicsToMove.isEmpty()) return;
                    addComicsIntoGroupByDrag(target, comicsToMove);
                });
            }
        };

        shelfListView.setAdapter(shelfAdapter);
        groupListView.setAdapter(groupAdapter);
        fillShelfSheet(displayShelves, shelfLabels, allShelves, showHome, "");
        fillGroupSheet(displayGroups, curShelfId, "");
        shelfAdapter.notifyDataSetChanged();
        groupAdapter.notifyDataSetChanged();

        // 初始标签：能移进分组时默认书架页；没有书架时直接分组页
        final boolean[] groupMode = {!hasShelves};
        // 「新建分组」那一行只属于分组页：切标签时跟着显隐（搜索过滤不影响它，它不受名称搜索约束）
        final Runnable syncGroupCreateRow = () -> {
            boolean show = canCreateGroupHere && groupMode[0];
            groupCreateRow.setVisibility(show ? View.VISIBLE : View.GONE);
            groupCreateDivider.setVisibility(show ? View.VISIBLE : View.GONE);
        };
        if (canMoveIntoGroup) {
            tabsRow.setVisibility(View.VISIBLE);
            tabShelf.setOnClickListener(v -> {
                if (!groupMode[0]) return;
                groupMode[0] = false;
                applyMoveSheetTabs(tabShelf, tabGroup, false);
                searchLayout.setHint("搜索书架名称");
                shelfListView.setVisibility(View.VISIBLE);
                groupListView.setVisibility(View.GONE);
                groupEmpty.setVisibility(View.GONE);
                syncGroupCreateRow.run();
            });
            tabGroup.setOnClickListener(v -> {
                if (groupMode[0]) return;
                groupMode[0] = true;
                applyMoveSheetTabs(tabShelf, tabGroup, true);
                searchLayout.setHint("搜索分组名称");
                shelfListView.setVisibility(View.GONE);
                boolean empty = displayGroups.isEmpty();
                groupListView.setVisibility(empty ? View.GONE : View.VISIBLE);
                groupEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
                syncGroupCreateRow.run();
            });
        } else {
            tabsRow.setVisibility(View.GONE);
            groupMode[0] = false;
        }
        applyMoveSheetTabs(tabShelf, tabGroup, groupMode[0]);
        syncMoveSheetTabUi(titleView, searchLayout, shelfListView, groupListView, groupEmpty,
                displayGroups, groupMode[0]);
        syncGroupCreateRow.run();

        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (groupMode[0]) {
                    fillGroupSheet(displayGroups, curShelfId, s.toString());
                    groupAdapter.notifyDataSetChanged();
                    boolean empty = displayGroups.isEmpty();
                    groupListView.setVisibility(empty ? View.GONE : View.VISIBLE);
                    groupEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
                } else {
                    fillShelfSheet(displayShelves, shelfLabels, allShelves, showHome, s.toString());
                    shelfAdapter.notifyDataSetChanged();
                }
            }
            @Override
            public void afterTextChanged(Editable s) { }
        });

        groupCreateRow.setOnClickListener(v -> {
            if (!canCreateGroupHere) return;
            final List<Comic> pickedComics = new ArrayList<>(comicsToMove);
            // ★等抽屉收起动画结束（onDismiss 在动画之后）再弹输入框：
            // 同时弹会让 BottomSheet 的退出动画和 Dialog 抢窗口，视觉上闪一下。
            sheet.setOnDismissListener(d -> promptCreateGroupForSelection(pickedComics));
            sheet.dismiss();
        });

        sheet.setContentView(content);
        sheet.show();
    }

    /** 分组列表填充：只留当前书架（curShelfId 为 null = 首页）的分组，按搜索词过滤 */
    private void fillGroupSheet(List<ComicGroup> displayGroups, String curShelfId, String query) {
        displayGroups.clear();
        String q = (query == null) ? "" : query.trim().toLowerCase();
        if (allGroupList == null) return;
        for (ComicGroup g : allGroupList) {
            if (g == null) continue;
            if (curShelfId == null ? g.getShelfId() != null : !curShelfId.equals(g.getShelfId())) continue;
            if (!q.isEmpty() && (g.getName() == null || !g.getName().toLowerCase().contains(q))) continue;
            displayGroups.add(g);
        }
    }

    /** 标签选中态：选中项实心强调色 + 加粗，未选中项描边 + 次级文字色（跟随昼夜） */
    private void applyMoveSheetTabs(TextView shelfTab, TextView groupTab, boolean groupMode) {
        TextView on = groupMode ? groupTab : shelfTab;
        TextView off = groupMode ? shelfTab : groupTab;
        if (on != null) {
            on.setBackgroundResource(R.drawable.ebook_chip_selected);
            on.setTextColor(0xFFFFFFFF);
            on.setTypeface(null, android.graphics.Typeface.BOLD);
        }
        if (off != null) {
            off.setBackgroundResource(R.drawable.ebook_chip_bg);
            off.setTextColor(ContextCompat.getColor(this,
                    isDarkMode() ? R.color.dialog_text_secondary_dark : R.color.dialog_text_secondary_light));
            off.setTypeface(null, android.graphics.Typeface.NORMAL);
        }
    }

    /** 按当前标签同步标题、搜索提示与两个列表的可见性（含分组空态） */
    private void syncMoveSheetTabUi(TextView titleView,
                                    com.google.android.material.textfield.TextInputLayout searchLayout,
                                    RecyclerView shelfListView, RecyclerView groupListView,
                                    TextView groupEmpty, List<ComicGroup> displayGroups,
                                    boolean groupMode) {
        if (titleView != null) titleView.setText(groupMode ? "移动到分组" : "移动到书架");
        if (searchLayout != null) searchLayout.setHint(groupMode ? "搜索分组名称" : "搜索书架名称");
        boolean empty = displayGroups == null || displayGroups.isEmpty();
        shelfListView.setVisibility(groupMode ? View.GONE : View.VISIBLE);
        groupListView.setVisibility(!groupMode || empty ? View.GONE : View.VISIBLE);
        groupEmpty.setVisibility(groupMode && empty ? View.VISIBLE : View.GONE);
    }

    // ========== 书架管理相关方法 ==========

    // 加载书架列表
    private void loadBookShelves() {
        // 恢复/初始化期间标记：内部 setCurrentItem 会触发 handlePageSelected→savePageScroll，
        // 此刻页面刚绑定仍在顶部，若允许保存会用 {0,0} 覆盖掉已保存的浏览进度，导致返回目录跳回第1个。
        restoringBrowseState = true;
        try {
        bookShelfList.clear();

        // 加载所有书架
        List<BookShelf> shelves = comicStorage.loadBookshelves();

        // 排序：收藏的书架在前，然后按名称正序排序
        sortBookShelves(shelves);

        bookShelfList.addAll(shelves);
        bookShelfAdapter.notifyDataSetChanged();

        // 同步加载全部分组：各页绑定时通过 getGroupsForPage 取用（分组数据量很小，读 JSON 开销可忽略）
        allGroupList.clear();
        allGroupList.addAll(comicStorage.loadComicGroups());
        // 立刻把封面缓存与排序派生键写回这批新实例：
        // 封面 —— 否则卡片会先按「无封面」渲染（占位图），等 loadComics() 在后台算完才补上，
        //         表现为每次退出分组回书架时缩略图闪一下；
        // 排序键 —— 否则分组会先用默认键（0 时间 / 组内漫画数）排一次名次，闪现到错误的位置。
        applyCachedGroupCardData(allGroupList);

        // 后台加载书架封面（卡片墙样式用）
        loadShelfCoversInBackground();

        // 更新选中状态
        if (selectedBookShelf != null) {
            // 当前在某个书架，高亮对应的书架
            Log.i(TAG, "loadBookShelves: 设置选中书架: " + selectedBookShelf.getName() + ", ID: " + selectedBookShelf.getId());
            bookShelfAdapter.setSelectedShelfId(selectedBookShelf.getId());

            // 滚动到选中的书架位置
            int position = findBookShelfPosition(selectedBookShelf.getId());
            if (position != -1) {
                bookShelfRecyclerView.scrollToPosition(position);
            }
        } else {
            // 在首页，不高亮任何书架
            Log.i(TAG, "loadBookShelves: 显示首页，清除选中状态");
            bookShelfAdapter.clearSelection();
        }

        // 如果有书架，显示书架区域
        if (bookShelfList.isEmpty()) {
            bookShelfRecyclerView.setVisibility(View.GONE);
        } else {
            bookShelfRecyclerView.setVisibility(View.VISIBLE);
        }

        // 设置书架水平滚动条
        setupBookShelfScrollbar();

        // 通知 ViewPager2 适配器页面数可能已变化
        if (comicPagerAdapter != null) {
            comicPagerAdapter.notifyDataSetChanged();
        }

        // 恢复 ViewPager2 到当前选中书架对应的页面
        int realPos = (selectedBookShelf == null) ? 0 : findBookShelfPosition(selectedBookShelf.getId()) + 1;
        comicViewPager.setCurrentItem(realPos, false);

        // 书架顺序变了 ⇒「页索引 → 书架」整体位移，各页已装好的内容就不属于当前页了，必须作废
        syncPageShelfMapping();
        } finally {
            restoringBrowseState = false;
        }
    }

    /**
     * 书架顺序变动后校验「页 → 书架」映射：变了就把各页内容作废（含预取缓存）。
     * <p>页面内容是按 shelfId 归属构建的，但页是按索引取的；书架一重排（比如排序键变了），
     * 索引 N 指向的书架就换了人 —— 不作废的话，切过去会看到<b>别的书架</b>的漫画。</p>
     */
    private void syncPageShelfMapping() {
        List<String> order = new ArrayList<>(bookShelfList.size());
        for (BookShelf s : bookShelfList) order.add(shelfKeyOf(s));
        if (order.equals(lastShelfOrder)) return;
        lastShelfOrder = order;
        if (comicPagerAdapter == null) return;
        int n = comicPagerAdapter.getPageDataSize();
        for (int i = 0; i < n; i++) {
            BookShelfPagerAdapter.PageData d =
                    comicPagerAdapter.getPageData(comicPagerAdapter.getPageDataKeyAt(i));
            if (d == null) continue;
            d.contentReady = false;
            d.contentRev = -1;
        }
    }

    // 查找书架在列表中的位置
    private int findBookShelfPosition(String shelfId) {
        for (int i = 0; i < bookShelfList.size(); i++) {
            if (bookShelfList.get(i).getId().equals(shelfId)) {
                return i;
            }
        }
        return -1;
    }

    // 后台构建 书架id -> 首本漫画封面路径 映射（卡片墙样式使用），每个书架仅解析一本，避免全量 I/O
    private void loadShelfCoversInBackground() {
        new Thread(() -> {
            try {
                // 先按当前漫画排序方式构建并排序全部漫画，使封面取“排序后第一本”
                List<Comic> allComics = new ArrayList<>();
                List<String> comicPaths = comicStorage.loadComicPaths();
                for (String path : comicPaths) {
                    try {
                        Comic comic = comicStorage.createComicFromPath(path, this);
                        if (comic != null) allComics.add(comic);
                    } catch (Exception ignored) {
                    }
                }
                sortComics(allComics, currentSortType);

                Map<String, String> covers = new HashMap<>();
                for (Comic comic : allComics) {
                    String shelfId = comic.getShelfId();
                    // 只取每个书架排序后的第一本漫画作为封面来源
                    if (shelfId != null && !covers.containsKey(shelfId)) {
                        String cover = comic.getCoverPath(); // 触发懒加载（后台线程可做 I/O）
                        if (cover != null) {
                            covers.put(shelfId, cover);
                        }
                    }
                }
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && bookShelfAdapter != null) {
                        bookShelfAdapter.setShelfCovers(covers);
                    }
                });
            } catch (Exception e) {
                Log.i(TAG, "构建书架封面映射失败: " + e.getMessage());
            }
        }).start();
    }

    // 书架排序：收藏的书架始终优先排在前面，组内按书架排序设置排序
    private void sortBookShelves(List<BookShelf> shelves) {
        if (shelves == null || shelves.isEmpty()) return;

        // 排序键（最近阅读时间）先折算好，收藏组 / 普通组共用同一份，避免算两遍
        Map<String, Long> readTimes = buildShelfReadTimes(shelves);

        // 先按收藏状态分组，收藏的排在前面
        List<BookShelf> favoriteShelves = new ArrayList<>();
        List<BookShelf> normalShelves = new ArrayList<>();

        for (BookShelf shelf : shelves) {
            if (shelf.isFavorite()) {
                favoriteShelves.add(shelf);
            } else {
                normalShelves.add(shelf);
            }
        }

        // 收藏组与普通组分别按当前书架排序设置排序
        sortBookShelfGroup(favoriteShelves, readTimes);
        sortBookShelfGroup(normalShelves, readTimes);

        // 清空原列表，先添加收藏的书架，再添加普通书架
        shelves.clear();
        shelves.addAll(favoriteShelves);
        shelves.addAll(normalShelves);
    }

    /**
     * 折算每个书架的排序键：<b>书架里最近一次阅读的时间</b>
     * = 组内所有漫画 {@code lastReadTime} 的最大值，且<b>不早于建架时间</b>。
     *
     * <p>★为什么不再用 {@code BookShelf.getLastAccessTime()}（2026-10-27 用户报
     * 「新读的书架排第一没问题，但『[0]精品』一直占着第二位，其他书架永远往后不动」）：
     * 那个字段原先在书架页切换（{@code handlePageSelected}）里被写成 now ——
     * <b>点开 / 滑过一个书架 tab 就等于「最近读过」</b>。于是排序实际排的是「最近被浏览」，
     * 而排序菜单写的却是「最近阅读在前」；一个只是路过点到的书架会永远压在真正读过书的
     * 书架前面，历史值一旦写高还无法自动回落。</p>
     *
     * <p>改用「组内最近阅读时间」后：① 读过的书架自然前移，没读过的保持原位往后排；
     * ② 旧的「浏览时间」脏数据不再参与排序，无需迁移即可生效（与
     * {@code ComicGroup#getSortTime()} 同一口径：{@code max(组内最新阅读, 建组时间)}，
     * 保证空书架 / 从没读过的书架不会因为键为 0 而乱序抖动）。</p>
     *
     * <p>开销：一次 SharedPreferences 全表快照 + 每个成员一次 split（走
     * {@link ComicStorage#loadComicSortKeysBatch}），不构造 Comic，主线程可用。</p>
     */
    private Map<String, Long> buildShelfReadTimes(List<BookShelf> shelves) {
        Map<String, Long> out = new HashMap<>();
        if (shelves == null || shelves.isEmpty()) return out;
        List<String> ids = new ArrayList<>();
        for (BookShelf shelf : shelves) {
            ids.addAll(shelf.getComicIds());
        }
        Map<String, long[]> keys = comicStorage.loadComicSortKeysBatch(ids);
        for (BookShelf shelf : shelves) {
            long best = 0L;
            for (String comicId : shelf.getComicIds()) {
                long[] kv = keys.get(comicId);
                if (kv != null && kv[0] > best) best = kv[0];
            }
            out.put(shelf.getId(), Math.max(best, shelf.getCreatedAt()));
        }
        return out;
    }

    // 书架的排序时间：优先用折算好的组内最近阅读时间，缺失时退回建架时间（保证比较有值）
    private long shelfReadTimeOf(BookShelf shelf, Map<String, Long> readTimes) {
        Long t = (readTimes == null) ? null : readTimes.get(shelf.getId());
        return (t != null) ? t : shelf.getCreatedAt();
    }

    // 时间 / 数量都相等时（典型：一批书架同一秒建出来、又都没读过）按名称兜底。
    // ★必须有：Collections.sort 是稳定排序，键全相等时会沿用【输入顺序】，而输入顺序来自
    //   loadBookshelves() 遍历 StringSet（HashSet，每次启动的迭代顺序都可能不同）
    //   —— 没有次键的话书架顺序会在每次冷启动后随机换位。
    private int compareShelfName(BookShelf s1, BookShelf s2) {
        int byName = FileUtils.compareNameNatural(s1.getName(), s2.getName());
        if (byName != 0) return byName;
        String i1 = (s1.getId() == null) ? "" : s1.getId();
        String i2 = (s2.getId() == null) ? "" : s2.getId();
        return i1.compareTo(i2);
    }

    // 按照 currentBookShelfSortType 对一组书架排序（收藏/普通组的内部排序）
    private void sortBookShelfGroup(List<BookShelf> group, Map<String, Long> readTimes) {
        if (group == null || group.isEmpty()) return;
        switch (currentBookShelfSortType) {
            case NAME_ASC:
                // 按书架名称正序（A-Z）
                group.sort((s1, s2) -> {
                    int byName = FileUtils.compareNameNatural(s1.getName(), s2.getName());
                    return byName != 0 ? byName : compareShelfName(s1, s2);
                });
                break;
            case NAME_DESC:
                // 按书架名称倒序（Z-A）
                group.sort((s1, s2) -> {
                    int byName = FileUtils.compareNameNatural(s2.getName(), s1.getName());
                    return byName != 0 ? byName : compareShelfName(s1, s2);
                });
                break;
            case TIME_ASC:
                // 按最近阅读时间正序（读得最久的在前）
                group.sort((s1, s2) -> {
                    int byTime = Long.compare(shelfReadTimeOf(s1, readTimes), shelfReadTimeOf(s2, readTimes));
                    return byTime != 0 ? byTime : compareShelfName(s1, s2);
                });
                break;
            case TIME_DESC:
                // 按最近阅读时间倒序（最近读过的在前）
                group.sort((s1, s2) -> {
                    int byTime = Long.compare(shelfReadTimeOf(s2, readTimes), shelfReadTimeOf(s1, readTimes));
                    return byTime != 0 ? byTime : compareShelfName(s1, s2);
                });
                break;
            case COUNT_ASC:
                // 按书架内漫画数量正序（数量少的在前）
                group.sort((s1, s2) -> {
                    int byCount = Integer.compare(s1.getComicCount(), s2.getComicCount());
                    return byCount != 0 ? byCount : compareShelfName(s1, s2);
                });
                break;
            case COUNT_DESC:
                // 按书架内漫画数量倒序（数量多的在前）
                group.sort((s1, s2) -> {
                    int byCount = Integer.compare(s2.getComicCount(), s1.getComicCount());
                    return byCount != 0 ? byCount : compareShelfName(s1, s2);
                });
                break;
        }
    }

    // 书架排序（使用当前列表）
    private void sortBookShelves() {
        sortBookShelves(bookShelfList);
    }

    // ============== 悬浮球（添加漫画按钮）拖拽与位置记忆 ==============

    // 为悬浮球设置拖拽 + 点击逻辑：拖动改变位置并夹紧在可视区域内，轻点打开菜单
    private void setupDraggableFab(FloatingActionButton fab) {
        fab.setOnTouchListener((v, event) -> {
            FloatingActionButton f = (FloatingActionButton) v;
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    // 若菜单正处于打开状态，开始触摸即收起（避免拖拽时菜单残留）
                    View openMenu = findViewById(R.id.add_menu_layout);
                    if (openMenu != null && openMenu.getVisibility() == View.VISIBLE) {
                        hideAddMenu();
                    }
                    // 记录本次触摸的起点（translation 与 触摸坐标）
                    fabDragRect.set(getFabBoundsRect());
                    fabDragStartX = f.getTranslationX();
                    fabDragStartY = f.getTranslationY();
                    fabDragTouchX = event.getRawX();
                    fabDragTouchY = event.getRawY();
                    fabDragMoved = false;
                    fabTouchActive = true;  // 拖拽期间不要让尺寸监听重算，否则会打断
                    return true; // 自行处理后续事件（点击在 UP 里判断）
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - fabDragTouchX;
                    float dy = event.getRawY() - fabDragTouchY;
                    if (Math.abs(dx) > 8 || Math.abs(dy) > 8) {
                        fabDragMoved = true;
                    }
                    int w = f.getWidth();
                    int h = f.getHeight();
                    float nx = clamp(fabDragStartX + dx,
                            fabDragRect.left, fabDragRect.right - w);
                    float ny = clamp(fabDragStartY + dy,
                            fabDragRect.top, fabDragRect.bottom - h);
                    f.setTranslationX(nx);
                    f.setTranslationY(ny);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    fabTouchActive = false;
                    if (fabDragMoved) {
                        // 发生了拖动 → 持久化位置，不触发菜单
                        persistFabPosition();
                        return true;
                    }
                    // 仅轻点 → 与原点击行为一致
                    if (checkStoragePermission()) {
                        toggleAddMenu();
                    } else {
                        requestStoragePermission();
                    }
                    return true;
            }
            return false;
        });
    }

    // 给悬浮球加白色描边：FloatingActionButton 不读取 app:strokeColor，
    // 其背景本质是一个 MaterialShapeDrawable，直接对其设置 stroke 即可。
    private void applyFabBorder(FloatingActionButton fab) {
        if (fab == null) return;
        Drawable bg = fab.getBackground();
        if (bg instanceof MaterialShapeDrawable) {
            MaterialShapeDrawable shape = (MaterialShapeDrawable) bg;
            float density = getResources().getDisplayMetrics().density;
            shape.setStrokeWidth(2 * density); // 2dp
            shape.setStrokeColor(ColorStateList.valueOf(Color.WHITE));
        }
    }

    /**
     * 显示悬浮球并按记忆位置摆放。
     *
     * <p>★为什么显示时必须补摆一次：若 App 启动时恢复了「浏览模式」，悬浮球在首次布局前就被
     * 置 GONE（onCreate 末尾 restoreBrowseModeOnCreate），{@link #applyFabSavedPosition()}
     * 首次调用时量到宽高为 0 直接返回、fabPositionApplied 一直为 false；之后退出浏览模式把
     * 悬浮球设回 VISIBLE 时，既不会触发 onWindowFocusChanged，漫画区尺寸也没变，尺寸监听不重算，
     * 悬浮球就停在 translation (0,0) —— 表现就是「回到书架后悬浮球跑到屏幕顶部左上角」。
     * 所以恢复显示必须补摆一次；此时还没量过尺寸则由 {@code applyFabSavedPosition()} 等布局完成再摆。</p>
     */
    private void showFabWithSavedPosition() {
        FloatingActionButton fab = findViewById(R.id.add_comic_button);
        if (fab == null) return;
        fab.setVisibility(View.VISIBLE);
        applyFabSavedPosition();
    }

    /**
     * 悬浮球当前隐藏或还没量出尺寸时，挂一个一次性布局监听，等它真正可见并完成布局后再落位。
     * <p>避免「还没布局就返回 → 没人再触发落位 → 悬浮球停在 (0,0) 顶部左上角」。</p>
     */
    private void waitForFabVisibleLayout(final FloatingActionButton fab) {
        if (fab == null || fabWaitingForLayout) return;
        fabWaitingForLayout = true;
        fab.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (v.getVisibility() != View.VISIBLE) return;
                if (right - left <= 0 || bottom - top <= 0) return;
                fab.removeOnLayoutChangeListener(this);
                fabWaitingForLayout = false;
                applyFabSavedPosition();
            }
        });
    }

    // 将悬浮球移动到保存的位置（归一化中心坐标 → 像素并夹紧）
    private void applyFabSavedPosition() {
        final FloatingActionButton fab = findViewById(R.id.add_comic_button);
        if (fab == null) return;
        // 键盘弹着时窗口被压矮，按这个矮矩形换算会把球摆到中部；
        // 等收起、漫画区尺寸变化时 installFabAreaWatcher 会自动重算
        if (isImeVisible()) return;
        int w = fab.getWidth();
        int h = fab.getHeight();
        if (fab.getVisibility() != View.VISIBLE || w <= 0 || h <= 0) {
            // 当前隐藏（如浏览模式中）或尚未完成首次布局：不能直接返回就完事，
            // 否则等它可见时没人再落位，会停在 translation (0,0) 顶部左上角
            waitForFabVisibleLayout(fab);
            return;
        }
        Rect rect = getFabBoundsRect();
        fabPositionApplied = true;
        float cx = rect.left + comicStorage.getFabPosX() * (rect.right - rect.left);
        float cy = rect.top + comicStorage.getFabPosY() * (rect.bottom - rect.top);
        float tx = clamp(cx - w / 2f, rect.left, rect.right - w);
        float ty = clamp(cy - h / 2f, rect.top, rect.bottom - h);
        fab.setTranslationX(tx);
        fab.setTranslationY(ty);
    }

    // 将当前悬浮球位置以归一化中心坐标持久化
    private void persistFabPosition() {
        FloatingActionButton fab = findViewById(R.id.add_comic_button);
        if (fab == null) return;
        Rect rect = getFabBoundsRect();
        if (rect.right - rect.left <= 0 || rect.bottom - rect.top <= 0) return;
        float cx = fab.getTranslationX() + fab.getWidth() / 2f;
        float cy = fab.getTranslationY() + fab.getHeight() / 2f;
        float fx = (cx - rect.left) / (rect.right - rect.left);
        float fy = (cy - rect.top) / (rect.bottom - rect.top);
        comicStorage.saveFabPosition(fx, fy);
    }

    /**
     * 监听漫画区尺寸变化，每次变化都按<b>记忆的归一化位置</b>重新摆放悬浮球。
     *
     * <p>★这是「悬浮球自己跑到屏幕中部」的根治点。{@code clampFabToComicArea()} 的边界是按
     * {@code comicViewPager} 的<b>当前</b>高度算的，而它的调用点
     * （{@code updateBookshelfLayoutForStyle}、多选布局）总是在「刚改完 LayoutParams、
     * 还没重新布局」的瞬间 —— 那一刻量到的是<b>多选态的矮矩形</b>，
     * 夹完就把球顶到了矮区域的底部（看起来就是屏幕中部）；
     * 而 LayoutParams 恢复、真正的重新布局完成后，<b>没有任何地方再修正过位置</b>。</p>
     *
     * <p>所以这里不依赖「某一刻的矩形」，而是等尺寸真的变了以后按归一化坐标重算：
     * 记忆值永远落在 [0,1]，天然适应任何尺寸，反复调用也幂等
     * （只改 translation，不改存储、不会再触发布局）。</p>
     */
    private void installFabAreaWatcher() {
        if (comicViewPager == null || fabAreaWatchInstalled) return;
        fabAreaWatchInstalled = true;
        comicViewPager.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int w = r - l;
            int h = b - t;
            boolean changed = (w != lastFabAreaWidth || h != lastFabAreaHeight);
            lastFabAreaWidth = w;
            lastFabAreaHeight = h;
            if (!changed || w <= 0 || h <= 0) return;
            if (fabTouchActive) return;   // 正在拖：别打断
            applyFabSavedPosition();
        });
    }

    /** 输入法是否正弹着：窗口可见底边比根视图矮 15% 以上就算键盘展开 */
    private boolean isImeVisible() {
        View decor = getWindow() == null ? null : getWindow().getDecorView();
        if (decor == null) return false;
        Rect visible = new Rect();
        decor.getWindowVisibleDisplayFrame(visible);
        int rootHeight = decor.getRootView().getHeight();
        if (rootHeight <= 0) return false;
        return (rootHeight - visible.bottom) > rootHeight * 0.15f;
    }

    // 计算悬浮球可移动区域的矩形（漫画区域，translation 坐标系）。
    // 这样悬浮球只能在漫画区域内拖动：不会进入书架区域（卡片墙书架在顶部 /
    // 原生书架在顶部），也不会压住底部胶囊导航条里的圆形图标（胶囊书架在底部）。
    private Rect getFabBoundsRect() {
        Rect frame = new Rect();
        getWindow().getDecorView().getWindowVisibleDisplayFrame(frame);
        Rect r = new Rect();
        if (comicViewPager != null
                && comicViewPager.getWidth() > 0 && comicViewPager.getHeight() > 0) {
            int[] loc = new int[2];
            comicViewPager.getLocationOnScreen(loc);
            r.left = loc[0];
            r.top = loc[1];
            r.right = loc[0] + comicViewPager.getWidth();
            r.bottom = loc[1] + comicViewPager.getHeight();
        }
        if (r.isEmpty()) {
            r.set(frame); // 漫画区尚未布局时退化为整个可视窗口
        }
        // 转换到悬浮球 translation 坐标系（原点 = 窗口可视区左上角）
        r.offset(-frame.left, -frame.top);
        return r;
    }

    // 把悬浮球当前位置夹紧回漫画区域内（切换书架样式 / 进入多选时调用），
    // 仍保证整个圆形图标完整可见（底部按 r.bottom - h 夹紧）。
    private void clampFabToComicArea() {
        FloatingActionButton fab = findViewById(R.id.add_comic_button);
        if (fab == null) return;
        // 键盘弹着时漫画区 rect 会临时缩到屏幕中部 —— 这时夹紧会把球永久顶到中间。
        // 等键盘收起、区域尺寸变化时由 installFabAreaWatcher 重新摆放。
        if (isImeVisible()) return;
        int w = fab.getWidth();
        int h = fab.getHeight();
        if (w == 0 || h == 0) return; // 尚未完成布局，稍后再试
        Rect r = getFabBoundsRect();
        float nx = clamp(fab.getTranslationX(), r.left, r.right - w);
        float ny = clamp(fab.getTranslationY(), r.top, r.bottom - h);
        fab.setTranslationX(nx);
        fab.setTranslationY(ny);
    }

    // 根据悬浮球在屏幕中的方位，将弹出菜单定位到其正上/正下方（水平居中对齐悬浮球），
    // 并保证完整可见；同时计算菜单入场动画的 pivot（水平居中、垂直贴近悬浮球所在侧）
    private void positionAddMenu() {
        FloatingActionButton fab = findViewById(R.id.add_comic_button);
        View menu = findViewById(R.id.add_menu_layout);
        if (fab == null || menu == null) return;

        Rect rect = new Rect();
        getWindow().getDecorView().getWindowVisibleDisplayFrame(rect);
        float density = getResources().getDisplayMetrics().density;

        int fabW = fab.getWidth();
        int fabH = fab.getHeight();
        float fabLeft = fab.getTranslationX();
        float fabTop = fab.getTranslationY();
        float fabCenterX = fabLeft + fabW / 2f;
        float fabCenterY = fabTop + fabH / 2f;

        // 菜单尺寸（可能尚未布局完成，使用测量值兜底）
        menu.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int menuW = menu.getMeasuredWidth();
        int menuH = menu.getMeasuredHeight();
        if (menuW <= 0) menuW = menu.getWidth();
        if (menuH <= 0) menuH = menu.getHeight();
        if (menuW <= 0 || menuH <= 0) return;

        int gap = (int) (8 * density); // 与悬浮球留一点间隙，避免贴太紧
        float screenCx = (rect.left + rect.right) / 2f;
        float screenCy = (rect.top + rect.bottom) / 2f;

        // 菜单只在悬浮球【正上/正下方】弹出，不在左右展开：
        // 悬浮球在上半屏 → 菜单开在下方；在下半屏 → 开在上方。
        boolean openBelow = fabCenterY < screenCy;

        // 水平居中对齐悬浮球中心
        float menuLeft = fabCenterX - menuW / 2f;
        // 垂直：向下展开贴悬浮球下侧，向上展开贴悬浮球上侧
        float menuTop = openBelow ? (fabTop + fabH + gap) : (fabTop - menuH - gap);

        // 夹紧到可视区域，保证菜单完整显示
        float minX = rect.left;
        float maxX = Math.max(minX, rect.right - menuW);
        float minY = rect.top;
        float maxY = Math.max(minY, rect.bottom - menuH);
        menuLeft = clamp(menuLeft, minX, maxX);
        menuTop = clamp(menuTop, minY, maxY);

        menu.setTranslationX(menuLeft);
        menu.setTranslationY(menuTop);

        // pivot：水平居中、垂直贴近悬浮球所在侧（用于入场缩放/旋转动画）
        lastMenuPivotX = menuW / 2f;
        lastMenuPivotY = openBelow ? 0 : menuH;
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    // 显示/隐藏添加菜单
    private void toggleAddMenu() {
        View addMenuLayout = findViewById(R.id.add_menu_layout);
        View menuOverlay = findViewById(R.id.menu_overlay);

        if (addMenuLayout.getVisibility() == View.VISIBLE) {
            hideAddMenu();
        } else {
            // 深色/浅色自适应背景
            addMenuLayout.setBackgroundResource(isDarkMode() ? R.drawable.material_menu_bg_dark : R.drawable.material_menu_bg);
            // 文字颜色自适应（日间黑、夜间白），覆盖菜单内全部选项文字
            int textColor = ContextCompat.getColor(this, isDarkMode() ? android.R.color.white : android.R.color.black);
            TextView tc = findViewById(R.id.add_comic_text);
            TextView tb = findViewById(R.id.add_bookshelf_text);
            TextView ts = findViewById(R.id.search_comic_text);
            TextView ta = findViewById(R.id.all_bookshelves_text);
            TextView tf = findViewById(R.id.favorites_text);
            if (tc != null) tc.setTextColor(textColor);
            if (tb != null) tb.setTextColor(textColor);
            if (ts != null) ts.setTextColor(textColor);
            if (ta != null) ta.setTextColor(textColor);
            if (tf != null) tf.setTextColor(textColor);

            // 按当前模式刷新菜单文案（漫画 / 电子书）
            updateFabMenuLabels();

            // 显示菜单
            addMenuLayout.setVisibility(View.VISIBLE);
            menuOverlay.setVisibility(View.VISIBLE);
            addMenuLayout.setAlpha(0f);

            // 依据悬浮球位置定位菜单（左/右、上/下），并计算入场动画 pivot
            addMenuLayout.post(() -> {
                positionAddMenu();
                // Material 风格入场动画：从靠近悬浮球的一角缩放 + 淡入（带轻微回弹）
                addMenuLayout.setPivotX(lastMenuPivotX);
                addMenuLayout.setPivotY(lastMenuPivotY);
                addMenuLayout.setScaleX(0.85f);
                addMenuLayout.setScaleY(0.85f);
                addMenuLayout.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220)
                        .setInterpolator(new OvershootInterpolator(1.1f))
                        .start();
            });
        }
    }

    // 隐藏添加菜单
    private void hideAddMenu() {
        View addMenuLayout = findViewById(R.id.add_menu_layout);
        View menuOverlay = findViewById(R.id.menu_overlay);

        // Material 风格退场动画：从入场时同一角缩放 + 淡出
        addMenuLayout.setPivotX(lastMenuPivotX);
        addMenuLayout.setPivotY(lastMenuPivotY);
        addMenuLayout.animate()
                .alpha(0f)
                .scaleX(0.85f)
                .scaleY(0.85f)
                .setDuration(160)
                .setInterpolator(new AccelerateDecelerateInterpolator())
                .withEndAction(() -> {
                    addMenuLayout.setVisibility(View.GONE);
                    menuOverlay.setVisibility(View.GONE);
                    addMenuLayout.setScaleX(1f);
                    addMenuLayout.setScaleY(1f);
                })
                .start();
    }

    // 悬浮球菜单（添加漫画/电子书菜单）是否处于打开状态
    private boolean isAddMenuOpen() {
        View menu = findViewById(R.id.add_menu_layout);
        return menu != null && menu.getVisibility() == View.VISIBLE;
    }

    // ============== 漫画内搜索 ==============

    // 搜索栏（顶部内联）是否处于激活状态（漫画/电子书统一判定）
    // 以搜索栏实际可见为准，避免"已展开但还没输入文字"时返回键/叉叉无法关闭
    private boolean isSearchUiActive() {
        boolean containerVisible = searchContainer != null
                && searchContainer.getVisibility() == View.VISIBLE;
        boolean ebookBarVisible = currentTab == 1 && ebookFragment != null
                && ebookFragment.isSearchBarVisible();
        return containerVisible || ebookBarVisible;
    }

    // 展开内联搜索框（漫画/电子书共用，按当前模式分流）
    private void openSearch() {
        boolean ebook = currentTab == 1 && ebookFragment != null;
        boolean active = ebook ? ebookFragment.isSearchActive() : isSearchActive;
        if (active) return;
        if (!ebook) isSearchActive = true;
        // ★ 必须把「标题 + 按钮组」整块隐藏，而不仅是里面的 title_dropdown / toolbar_actions：
        // Toolbar 按声明顺序累计已用宽度来量子 View，toolbar_content 是 match_parent 会吃满整个宽度，
        // 排在它后面的 search_container（同为 match_parent）就只剩 0 宽 —— 表现就是「搜索范围下拉和
        // 输入框都没了」（工具栏一片空白）。整块 GONE 后 search_container 成为唯一可见子 View，量到满宽。
        if (toolbarContent != null) toolbarContent.setVisibility(View.GONE);
        if (titleDropdown != null) titleDropdown.setVisibility(View.GONE);
        if (toolbarActions != null) toolbarActions.setVisibility(View.GONE);
        hideToolbarScrollHints();
        searchContainer.setVisibility(View.VISIBLE);
        searchEditText.setText("");
        // 电子书搜索复用同一内联搜索框，提示文案随模式切换
        searchEditText.setHint(ebook ? getString(R.string.ebook_search_book_hint) : "搜索漫画");
        if (ebook) {
            // 先收起电子书自身搜索栏（悬浮球入口），避免与顶部内联搜索栏并存
            ebookFragment.stopSearch();
            // 每次打开电子书搜索重置范围为「当前书架」
            ebookFragment.resetSearchScope();
            if (searchScopeButton != null) searchScopeButton.setText("当前书架");
        } else {
            searchScopeButton.setText(searchAllShelves ? "所有书架" : "当前书架");
        }
        searchEditText.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(searchEditText, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    // 收起内联搜索框（漫画/电子书共用，按当前模式分流）
    private void closeSearch() {
        boolean ebook = currentTab == 1 && ebookFragment != null;
        // 以搜索栏实际可见为准（顶部内联栏 或 电子书自身搜索栏），不依赖是否有查询文字
        boolean uiVisible = (searchContainer != null
                && searchContainer.getVisibility() == View.VISIBLE)
                || (ebook && ebookFragment != null && ebookFragment.isSearchBarVisible());
        if (!uiVisible) return;
        if (ebook) {
            // 电子书：交还 Fragment 复位搜索状态并恢复列表
            ebookFragment.stopSearch();
            if (searchScopeButton != null) searchScopeButton.setText("当前书架");
        } else {
            isSearchActive = false;
            // 重置搜索范围为"当前书架"并恢复当前页正常列表
            searchAllShelves = false;
            if (searchScopeButton != null) searchScopeButton.setText("当前书架");
            searchEditText.setText("");
            applyComicSearch("");
            loadComics(false);
        }
        searchContainer.setVisibility(View.GONE);
        if (toolbarContent != null) toolbarContent.setVisibility(View.VISIBLE);
        if (toolbarActions != null) toolbarActions.setVisibility(View.VISIBLE);
        if (toolbarActions != null) toolbarActions.post(this::updateToolbarScrollHint);
        if (titleDropdown != null) titleDropdown.setVisibility(View.VISIBLE);
        if (titleText != null) titleText.setText(currentTab == 1 ? getString(R.string.ebook_library_title) : getString(R.string.comic_tab));
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchEditText.getWindowToken(), 0);
        }
    }

    // 搜索范围弹出菜单（窄弹框：宽度按文字实测，不留大片空白）
    private void showSearchScopePopup() {
        final String[] items = {"当前书架", "所有书架"};
        final ListPopupWindow popup = new ListPopupWindow(this);
        popup.setAnchorView(searchScopeButton);
        popup.setDropDownGravity(Gravity.START);
        popup.setModal(true);
        popup.setBackgroundDrawable(AppCompatResources.getDrawable(this,
                isDarkMode() ? R.drawable.material_menu_bg_dark : R.drawable.material_menu_bg));

        popup.setAdapter(new ArrayAdapter<String>(this, R.layout.popup_scope_item, R.id.text, items) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                TextView tv = v.findViewById(R.id.text);
                tv.setTextColor(ContextCompat.getColor(MainActivity.this,
                        isDarkMode() ? android.R.color.white : android.R.color.black));
                return v;
            }
        });

        // 手动测量最宽项宽度：文字宽 + 左右各 14dp 内边距（与 popup_scope_item.xml 一致）
        float density = getResources().getDisplayMetrics().density;
        int hPadding = (int) (14 * density * 2);
        android.text.TextPaint paint = new android.text.TextPaint();
        paint.setTextSize(16 * getResources().getDisplayMetrics().scaledDensity);
        int textMax = 0;
        for (String s : items) {
            textMax = Math.max(textMax, (int) Math.ceil(paint.measureText(s)));
        }
        popup.setContentWidth(textMax + hPadding);

        popup.setOnItemClickListener((parent, view, position, id) -> {
            boolean all = (position == 1);
            popup.dismiss();
            if (all == searchAllShelves) return; // 范围未变化
            searchAllShelves = all;
            searchScopeButton.setText(all ? "所有书架" : "当前书架");
            // 按新范围重新加载并套用当前关键字
            if (isSearchActive && comicAdapter != null) {
                String q = searchEditText.getText().toString();
                comicAdapter.setSearchQuery(q);
                loadComics(searchAllShelves);
            }
        });
        popup.show();
    }

    // 电子书搜索范围弹出菜单（当前书架 / 所有书架），样式与漫画一致
    private void showEbookSearchScopePopup() {
        final String[] items = {"当前书架", "所有书架"};
        final ListPopupWindow popup = new ListPopupWindow(this);
        popup.setAnchorView(searchScopeButton);
        popup.setDropDownGravity(Gravity.START);
        popup.setModal(true);
        popup.setBackgroundDrawable(AppCompatResources.getDrawable(this,
                isDarkMode() ? R.drawable.material_menu_bg_dark : R.drawable.material_menu_bg));

        popup.setAdapter(new ArrayAdapter<String>(this, R.layout.popup_scope_item, R.id.text, items) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                TextView tv = v.findViewById(R.id.text);
                tv.setTextColor(ContextCompat.getColor(MainActivity.this,
                        isDarkMode() ? android.R.color.white : android.R.color.black));
                return v;
            }
        });

        float density = getResources().getDisplayMetrics().density;
        int hPadding = (int) (14 * density * 2);
        android.text.TextPaint paint = new android.text.TextPaint();
        paint.setTextSize(16 * getResources().getDisplayMetrics().scaledDensity);
        int textMax = 0;
        for (String s : items) {
            textMax = Math.max(textMax, (int) Math.ceil(paint.measureText(s)));
        }
        popup.setContentWidth(textMax + hPadding);

        popup.setOnItemClickListener((parent, view, position, id) -> {
            boolean all = (position == 1);
            popup.dismiss();
            if (ebookFragment != null) ebookFragment.setSearchAll(all);
            if (searchScopeButton != null) searchScopeButton.setText(all ? "所有书架" : "当前书架");
        });
        popup.show();
    }

    // 应用搜索过滤到当前页漫画适配器
    private void applyComicSearch(String query) {
        BookShelfPagerAdapter.PageData data = syncCurrentPageData();
        if (data == null) return;
        ComicAdapter adapter = data.adapter;
        TextView target = data.emptyStateText;
        if (adapter != null) {
            adapter.setSearchQuery(query);
            // 搜索“所有书架”范围：重新加载全部漫画，adapter 已设置 searchQuery，
            // 加载完成后按关键字过滤显示（异步加载期间 getDisplayedCount 为旧值，加载完会刷新）
            if (searchAllShelves) {
                loadComics(true);
            }
            boolean empty = adapter.getDisplayedCount() == 0;
            if (target != null) {
                target.setVisibility(empty ? View.VISIBLE : View.GONE);
                if (empty) {
                    target.setText(query.isEmpty() ? getString(R.string.no_comics) : "未找到匹配的漫画");
                }
            }
        }
    }

    // ============== 跳转后高亮反馈 ==============

    // 对指定位置的书架项执行脉冲高亮动画
    private void  highlightShelf(int position) {
        if (bookShelfRecyclerView == null) return;
        RecyclerView.ViewHolder vh = bookShelfRecyclerView.findViewHolderForAdapterPosition(position);
        if (vh == null) return;
        View v = vh.itemView;
        v.setPivotX(v.getWidth() / 2f);
        v.setPivotY(v.getHeight() / 2f);
        v.animate()
                .scaleX(1.18f)
                .scaleY(1.18f)
                .setDuration(500)
                .setInterpolator(new OvershootInterpolator())
                .withEndAction(() -> v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(500)
                        .start())
                .start();
    }

    // 显示添加书架对话框（统一玻璃弹框样式，与重命名/删除书架一致）
    private void showAddBookShelfDialog() {
        GlassDialogs.input(this, isDarkMode(), "添加书架", "请输入书架名称", null,
                "确定", (name) -> {
                    if (!name.isEmpty()) {
                        addBookShelf(name);
                    } else {
                        FileUtils.makeText(this, "书架名称不能为空");
                    }
                }, "取消", null);
    }

    // 添加书架
    private void addBookShelf(String name) {
        BookShelf newShelf = new BookShelf(name);
        comicStorage.addBookshelf(newShelf);

        FileUtils.makeText(this, "书架 '" + name + "' 已创建");

        // 保存当前选中的书架ID
        String currentSelectedShelfId = (selectedBookShelf != null) ? selectedBookShelf.getId() : null;

        // 重新加载书架列表
        loadBookShelves();

        // 恢复之前选中的书架状态
        if (currentSelectedShelfId != null && bookShelfAdapter != null) {
            bookShelfAdapter.setSelectedShelfId(currentSelectedShelfId);
            bookShelfAdapter.notifyDataSetChanged();
        }
    }

    // 重命名书架
    private void renameBookShelf(BookShelf bookShelf) {
         GlassDialogs.input(this, isDarkMode(), "重命名书架", null, bookShelf.getName(),
                "确定", (newName) -> {
                    if (!newName.isEmpty()) {
                        bookShelf.setName(newName);
                        comicStorage.updateBookshelf(bookShelf);

                        FileUtils.makeText(this, "书架已重命名为: " + newName);
                        loadBookShelves();
                    } else {
                        FileUtils.makeText(this, "书架名称不能为空");
                    }
                }, "取消", null);
    }

    // 删除书架
    private void deleteBookShelf(BookShelf bookShelf) {
        TextView msg = new TextView(this);
        msg.setText("确定要删除书架 '" + bookShelf.getName() + "' 吗？");
        msg.setTextColor(isDarkMode() ? 0xE6FFFFFF : 0xFF1C1B1F);
        msg.setTextSize(15);
        msg.setLineSpacing(6, 1);

        // 互斥单选：同时删除书架中的漫画（默认）/ 漫画移动到首页（保留漫画，仅取消书架归类）
        boolean dark = isDarkMode();
        final RadioButton rbDelete = GlassDialogs.radioOption(this, dark, "同时删除书架中的漫画");
        final RadioButton rbMoveHome = GlassDialogs.radioOption(this, dark, "漫画移动到首页");
        rbDelete.setChecked(true);
        RadioGroup shelfOptions = GlassDialogs.radioGroup(this, rbDelete, rbMoveHome);

        GlassDialogs.showCheckable(this, dark, "删除书架", msg, shelfOptions,
                "确定", (checked) -> {
                    List<String> comicIds = bookShelf.getComicIds();
                    if (rbDelete.isChecked()) {
                        // 同时删除：将书架中的漫画一并删除（从书架取出并移除）
                        for (String comicId : comicIds) {
                            Comic comic = comicStorage.loadComic(comicId, this);
                            if (comic != null) {
                                comicStorage.removeComicPath(comic.getPath());
                            }
                        }
                        FileUtils.makeText(this, "书架及其中的漫画已删除");
                    } else {
                        // 移动到首页：仅删除书架，漫画取消书架归类后回首页
                        for (String comicId : comicIds) {
                            Comic comic = comicStorage.loadComic(comicId, this);
                            if (comic != null) {
                                comic.setShelfId(null);
                                comicStorage.saveComic(comic);
                            }
                        }
                        FileUtils.makeText(this, "书架已删除，漫画已移回首页");
                    }

                    // 删除书架
                    comicStorage.deleteBookshelf(bookShelf.getId());

                    // 联动清除该书架来源目录的“已添加”标记（无论是否同时删除漫画都需清除，
                    // 否则目录列表仍会残留已添加标记）
                    comicStorage.removeShelfDir(bookShelf.getSourceDir());

                    // 如果当前正在查看这个书架，返回到首页
                    if (selectedBookShelf != null && selectedBookShelf.getId().equals(bookShelf.getId())) {
                        selectedBookShelf = null;
                    }

                    loadBookShelves();
                    // 切换到正确的 ViewPager2 页面
                    switchToCurrentBookShelfPage();
                    // 显式刷新当前页漫画列表：删除书架后（尤其是删除其他书架、
                    // 或在首页删除时漫画移回首页/被清空）当前页位置可能未变化，
                    // onPageSelected 不会触发 loadComics，需主动刷新避免列表残留旧数据。
                    // 且刚刚才 setCurrentItem，必须等页引用对齐后再刷新（见该方法注释）
                    refreshCurrentPageAfterDataChange();
                },
                "取消", null);
    }

    // 根据当前 selectedBookShelf 切换 ViewPager2 到正确页面
    private void switchToCurrentBookShelfPage() {
        if (comicViewPager == null) return;
        int targetPosition = 0;
        if (selectedBookShelf != null) {
            int pos = findBookShelfPosition(selectedBookShelf.getId()) + 1;
            if (pos > 0) targetPosition = pos;
        }
        comicViewPager.setCurrentItem(targetPosition, false);
    }

    // 显示移动到书架对话框（样式与「所有书架」一致）
    private void showMoveToBookShelfDialog(Comic comic) {
        if (bookShelfList == null || bookShelfList.isEmpty()) {
            FileUtils.makeText(this, "请先创建书架");
            return;
        }
        showShelfPickerSheet("移动到书架", false, (targetShelf, sheet) -> {
            if (targetShelf == null) { sheet.dismiss(); return; }
            Log.i(TAG, "用户选择书架: " + targetShelf.getName() + ", ID: " + targetShelf.getId());
            moveComicToBookShelf(comic, targetShelf);
            // 移动完成后切换到目标书架页面
            int target = findBookShelfPosition(targetShelf.getId()) + 1;
            if (target > 0 && comicViewPager != null) {
                comicViewPager.setCurrentItem(target, true);
            }
            sheet.dismiss();
        });
    }

    // 移动漫画到书架（带Toast提示）
    private void moveComicToBookShelf(Comic comic, BookShelf targetShelf) {
        moveComicToBookShelfNoToast(comic, targetShelf);
        FileUtils.makeText(this, "已移动到书架: " + targetShelf.getName());
    }

    // 移动漫画到书架（不带Toast提示，用于批量操作）
    private void moveComicToBookShelfNoToast(Comic comic, BookShelf targetShelf) {
        // 如果漫画已经在其他书架中，先从原书架移除
        if (comic.getShelfId() != null) {
            BookShelf oldShelf = findBookShelfById(comic.getShelfId());
            if (oldShelf != null) {
                oldShelf.removeComicId(comic.getId());
                comicStorage.updateBookshelf(oldShelf);
            }
        }

        // 将漫画添加到目标书架
        targetShelf.addComicId(comic.getId());
        comic.setShelfId(targetShelf.getId());

        // 确保漫画有正确的最后阅读时间
        if (comic.getLastReadTime() == 0) {
            long currentTime = System.currentTimeMillis();
            comic.setLastReadTime(currentTime);
            comic.setLastReadPage(0);
            Log.i(TAG, "移动漫画到书架时设置最后阅读时间: " + currentTime);
        }

        // 保存更改
        comicStorage.updateBookshelf(targetShelf);
        comicStorage.saveComic(comic);
        // 同时保存阅读进度和最后阅读时间
        comicStorage.saveReadingProgress(comic.getPath(), comic.getLastReadPage());
        comicStorage.saveLastReadTime(comic.getPath(), comic.getLastReadTime());

        // 重新加载书架列表（漫画列表由调用方统一刷新）。
        // 本方法可能在后台线程（批量添加漫画 addComicsBatch）中被调用，
        // 书架 UI 刷新必须切回主线程，否则会触发 CalledFromWrongThreadException
        // 以及 “RecyclerView 正在计算布局” 的崩溃。
        // （loadBookShelves 内部已根据 selectedBookShelf 处理选中态高亮，下方冗余刷新可去除）
        if (Looper.myLooper() == Looper.getMainLooper()) {
            loadBookShelves();
        } else {
            runOnUiThread(this::loadBookShelves);
        }
    }

    // 根据ID查找书架
    private BookShelf findBookShelfById(String shelfId) {
        for (BookShelf shelf : bookShelfList) {
            if (shelf.getId().equals(shelfId)) {
                return shelf;
            }
        }
        return null;
    }

    /**
     * 计算最佳的列数：由「视图大小」设置决定（小=4列 / 中=3列 / 大=2列）。
     * 不再按屏幕宽度自适应，以尊重用户在设置中选择的视图密度。
     * @return 列数（2/3/4）
     */
    private int calculateOptimalColumnCount() {
        // 0=小(4列) 1=中(3列) 2=大(2列) 3=列表（纵向行式，不用列数；仍返回 3 供续读头部宽度计算）
        int size = comicStorage.loadGridViewSize();
        Log.i(TAG, "视图大小设置: " + size + "，列数: " + (size == 0 ? 4 : (size == 2 ? 2 : 3)));
        switch (size) {
            case 0:
                return 4; // 小
            case 2:
                return 2; // 大
            default:
                return 3; // 中（默认）
        }
    }


    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 屏幕方向改变时重新计算列数
        int newColumnCount = calculateOptimalColumnCount();

        // 更新当前页的布局管理器
        if (comicRecyclerView != null) {
            int spacingInPixels = getResources().getDimensionPixelSize(R.dimen.comic_item_spacing);
            int rowSpacingPixels = getResources().getDimensionPixelSize(R.dimen.comic_row_spacing);
            if (isListMode()) {
                // 列表模式：纵向行式，去掉宫格装饰
                if (!(comicRecyclerView.getLayoutManager() instanceof LinearLayoutManager)
                        || comicRecyclerView.getLayoutManager() instanceof GridLayoutManager) {
                    comicRecyclerView.setLayoutManager(new LinearLayoutManager(MainActivity.this));
                }
                while (comicRecyclerView.getItemDecorationCount() > 0) {
                    comicRecyclerView.removeItemDecorationAt(0);
                }
                comicRecyclerView.addItemDecoration(new RecyclerView.ItemDecoration() {
                    @Override
                    public void getItemOffsets(Rect outRect, View view, RecyclerView parent, RecyclerView.State state) {
                        outRect.top = rowSpacingPixels / 2;
                        outRect.bottom = rowSpacingPixels / 2;
                    }
                });
            } else {
                // 从列表切回宫格时 LayoutManager 可能仍是 LinearLayoutManager，需判类型后再设置列数
                RecyclerView.LayoutManager layoutManager = comicRecyclerView.getLayoutManager();
                if (layoutManager instanceof GridLayoutManager) {
                    ((GridLayoutManager) layoutManager).setSpanCount(newColumnCount);
                } else {
                    comicRecyclerView.setLayoutManager(
                            new GridLayoutManager(MainActivity.this, newColumnCount));
                }

                // 更新ItemDecoration
                while (comicRecyclerView.getItemDecorationCount() > 0) {
                    comicRecyclerView.removeItemDecorationAt(0);
                }
                comicRecyclerView.addItemDecoration(new GridSpacingItemDecoration(
                        newColumnCount, spacingInPixels, rowSpacingPixels, true));
            }
        }

        // 刷新适配器
        if (comicAdapter != null) {
            comicAdapter.setListMode(isListMode());
            comicAdapter.notifyDataSetChanged();
        }

        // 屏幕方向改变后漫画区高度变化，重算竖向滚动条长度（80% 居中）
        updateScrollbarHeight();

        // 旋转后重新评估顶部按钮栏的滑动提示
        if (toolbarActions != null) toolbarActions.post(this::updateToolbarScrollHint);

        // 屏幕方向变化会改宫格列数：浏览模式的 RecyclerView 也得重建布局，否则列数停在旧值
        if (browseMode) applyBrowseLayoutMode();
    }

    // ==================== 浏览模式 v1（不导入书库，直接读磁盘目录） ====================
    // 产品口径（用户已拍板，不要改）：
    //   · 入口＝顶部最左侧文件夹图标按钮（漫画/电子书两侧共用）；开启后不导入书库，直接读磁盘目录，
    //     书库数据（comic_paths / book_shelves / comic_groups）零改动；
    //   · 当前目录：子目录「有子目录 / 有 PDF / 图片+其它混合」→ 文件夹卡，只有图片 → 漫画卡；
    //     直接的 PDF 文件 → 漫画卡；当前目录直接含图片时最前插一条「本目录漫画（N 张）」；
    //   · 排序：「本目录漫画」恒最前，文件夹永远在漫画前，组内按 时间 / 文件名 / 大小
    //     （语义与文件浏览器完全一致，见 BrowseScanner）；
    //   · 只读：无收藏星标、无阅读进度角标、无长按 / 多选 / 拖动 / 删除 / 重命名 / 移动。

    /** 当前 tab 是否处于浏览模式（视图状态 browseXxx 永远代表当前 tab，切 tab 时已互换） */
    private boolean isBrowseActive() {
        return browseMode;
    }

    /** 当前 tab 的浏览根目录（同上：只读视图状态，不读侧备份） */
    private String activeBrowseRoot() {
        return browseRoot;
    }

    /** 当前 tab 的浏览扫描模式（漫画 / 电子书） */
    private int activeBrowseModeKind() {
        return currentTab == 1 ? BrowseScanner.MODE_EBOOK : BrowseScanner.MODE_COMIC;
    }

    /** 把当前「视图状态」（browseXxx）存到指定侧；切 tab 时调用，另一侧状态不会串 */
    private void saveBrowseViewToSide(boolean ebookSide) {
        if (ebookSide) {
            ebookBrowseMode = browseMode;
            ebookBrowseRoot = browseRoot;
            ebookBrowsePath = browsePath;
            ebookBrowseSortMode = browseSortMode;
            ebookBrowseSortAsc = browseSortAsc;
            ebookBrowseShownPath = browseShownPath;
            ebookBrowseScrollPositions.clear();
            ebookBrowseScrollPositions.putAll(browseScrollPositions);
            ebookBrowseReturnPending = browseReturnPending;
            lastEbookBrowseResult = lastBrowseResult;
        } else {
            comicBrowseSavedMode = browseMode;
            comicBrowseSavedRoot = browseRoot;
            comicBrowseSavedPath = browsePath;
            comicBrowseSavedSortMode = browseSortMode;
            comicBrowseSavedSortAsc = browseSortAsc;
            comicBrowseSavedShownPath = browseShownPath;
            comicBrowseSavedScroll.clear();
            comicBrowseSavedScroll.putAll(browseScrollPositions);
            comicBrowseSavedReturnPending = browseReturnPending;
            comicBrowseSavedResult = lastBrowseResult;
        }
    }

    /** 把指定侧的状态载入「视图状态」；切 tab 时调用 */
    private void loadBrowseSideToView(boolean ebookSide) {
        if (ebookSide) {
            browseMode = ebookBrowseMode;
            browseRoot = ebookBrowseRoot;
            browsePath = ebookBrowsePath;
            browseSortMode = ebookBrowseSortMode;
            browseSortAsc = ebookBrowseSortAsc;
            browseShownPath = ebookBrowseShownPath;
            browseScrollPositions.clear();
            browseScrollPositions.putAll(ebookBrowseScrollPositions);
            browseReturnPending = ebookBrowseReturnPending;
            lastBrowseResult = lastEbookBrowseResult;
        } else {
            browseMode = comicBrowseSavedMode;
            browseRoot = comicBrowseSavedRoot;
            browsePath = comicBrowseSavedPath;
            browseSortMode = comicBrowseSavedSortMode;
            browseSortAsc = comicBrowseSavedSortAsc;
            browseShownPath = comicBrowseSavedShownPath;
            browseScrollPositions.clear();
            browseScrollPositions.putAll(comicBrowseSavedScroll);
            browseReturnPending = comicBrowseSavedReturnPending;
            lastBrowseResult = comicBrowseSavedResult;
        }
    }

    /** 切 tab 时：存旧侧 → 载新侧 → 若新侧仍在浏览则重扫它的目录 */
    private void switchBrowseStateForTab(int fromTab, int toTab) {
        saveBrowseViewToSide(fromTab == 1);
        loadBrowseSideToView(toTab == 1);
        browseAdapter.setEbookMode(toTab == 1);
        if (browseMode) {
            File dir = currentBrowseDir();
            if (dir != null) scanBrowseDir(dir);
        }
    }

    /** 建浏览模式的视图 / 适配器 / 扫描器（必须在 setupTitleDropdown() 之前调用） */
    private void setupBrowseContainer() {
        browseContainer = findViewById(R.id.browse_container);
        if (browseContainer == null) {
            Log.e(TAG, "浏览模式容器缺失：browse_container 未找到");
            return;
        }
        browseRecycler = browseContainer.findViewById(R.id.browse_recycler);
        browseUp = browseContainer.findViewById(R.id.browse_up_button);
        browseSort = browseContainer.findViewById(R.id.browse_sort_button);
        browseDirName = browseContainer.findViewById(R.id.browse_dir_name);
        browsePathView = browseContainer.findViewById(R.id.browse_path);
        browseStats = browseContainer.findViewById(R.id.browse_stats);
        browseEmpty = browseContainer.findViewById(R.id.browse_empty);
        browseLoading = browseContainer.findViewById(R.id.browse_loading);
        View header = browseContainer.findViewById(R.id.browse_header);

        browseSortMode = comicStorage.loadBrowseSortMode();
        browseSortAsc = comicStorage.loadBrowseSortAsc();
        browseScanner = new BrowseScanner(this);

        browseAdapter = new BrowseAdapter(this);
        browseAdapter.setDarkMode(isDarkMode());
        browseAdapter.setListMode(isListMode());
        browseAdapter.setOnEntryClickListener(this::openBrowseEntry);
        // ★绑定期间绝不碰磁盘：文件夹封面一律交给扫描器的后台队列（同一代内去重、按 path#lastModified 缓存）
        browseAdapter.setCoverLoader((entry, max, cb) ->
                browseScanner.requestFolderCovers(entry, max, cb::onCoversReady));
        // zip 首图封面：后台只取包内第一张图，回调后精确刷新那一条（代际 token 在 scanner 内）
        browseAdapter.setZipCoverRequester(entry -> browseScanner.requestZipCover(entry,
                (e, covers) -> {
                    if (covers == null || covers.isEmpty()) return;
                    e.setCoverPaths(covers);
                    int idx = browseAdapter.indexOfEntry(e);
                    if (idx != RecyclerView.NO_POSITION) {
                        browseAdapter.notifyItemChanged(idx);
                    }
                }));
        if (browseRecycler != null) browseRecycler.setAdapter(browseAdapter);
        applyBrowseLayoutMode();

        if (header != null) {
            // 点标题区 / ↑ = 回上一级；长按标题区 = 重新选择根目录
            header.setOnClickListener(v -> navigateBrowseUp());
            header.setOnLongClickListener(v -> {
                startBrowseRootPicker();
                return true;
            });
        }
        if (browseUp != null) browseUp.setOnClickListener(v -> navigateBrowseUp());
        if (browseSort != null) browseSort.setOnClickListener(this::showBrowseSortMenu);
    }

    /** onCreate 末尾恢复上次的浏览模式；根目录已不可访问时直接退出（含提示） */
    private void restoreBrowseModeOnCreate() {
        // 两侧状态各自从磁盘读进备份；视图状态随后由 savedTab 决定载入哪一侧
        comicBrowseSavedMode = comicStorage.loadBrowseMode();
        comicBrowseSavedRoot = comicStorage.loadBrowseRoot();
        comicBrowseSavedPath = comicStorage.loadBrowseLastPath();
        comicBrowseSavedSortMode = comicStorage.loadBrowseSortMode();
        comicBrowseSavedSortAsc = comicStorage.loadBrowseSortAsc();
        ebookBrowseMode = comicStorage.loadEbookBrowseMode();
        ebookBrowseRoot = comicStorage.loadEbookBrowseRoot();
        ebookBrowsePath = comicStorage.loadEbookBrowseLastPath();
        ebookBrowseSortMode = comicStorage.loadEbookBrowseSortMode();
        ebookBrowseSortAsc = comicStorage.loadEbookBrowseSortAsc();
        // 根目录已不可访问就退回该侧的书架（SD 卡拔出 / 权限收回）
        if (comicBrowseSavedMode && !browseRootAccessible(comicBrowseSavedRoot)) {
            comicBrowseSavedMode = false;
            comicStorage.saveBrowseMode(false);
            FileUtils.makeText(this, "漫画浏览根目录已不可访问，已退出浏览模式");
        }
        if (ebookBrowseMode && !browseRootAccessible(ebookBrowseRoot)) {
            ebookBrowseMode = false;
            comicStorage.saveEbookBrowseMode(false);
            FileUtils.makeText(this, "电子书浏览根目录已不可访问，已退出浏览模式");
        }
        loadBrowseSideToView(savedTab == 1);
        if (browseMode) enterBrowseMode(false);
    }

    /** 根目录是否仍可用（只看 isDirectory，不额外触碰文件） */
    private boolean browseRootAccessible(String root) {
        return root != null && !root.isEmpty() && new File(root).isDirectory();
    }

    /** 顶部左侧图标按钮：当前页的浏览模式开关（开＝有根目录直接进/没有就选目录；关＝回书架） */
    private void toggleBrowseMode() {
        if (findViewById(R.id.add_menu_layout).getVisibility() == View.VISIBLE) hideAddMenu();
        if (isBrowseActive()) exitBrowseMode();
        else enableBrowseMode();
    }

    /** 设置里的「浏览模式」：有根目录直接进，没有就先让用户选一个（取消则保持关闭） */
    private void enableBrowseMode() {
        String root = currentTab == 1 ? comicStorage.loadEbookBrowseRoot() : comicStorage.loadBrowseRoot();
        File rootDir = (root != null && !root.isEmpty()) ? new File(root) : null;
        if (rootDir != null && rootDir.isDirectory()) {
            // ★只写视图状态：ebookBrowseXxx / comicBrowseSavedXxx 是切 tab 时的快照，
            // 直接写快照不会反映到当前 UI（曾导致电子书选完根目录仍显示漫画目录）。
            browseRoot = FileUtils.pathKey(rootDir);
            browsePath = browseRoot;
            enterBrowseMode(true);
            return;
        }
        startBrowseRootPicker();
    }

    private void enterBrowseMode(boolean persist) {
        browseMode = true;
        saveBrowseViewToSide(currentTab == 1); // 立即同步该侧快照（含根目录/路径），切 tab 与再点退出才一致
        lastBackTime = 0L; // 重新进入浏览模式时复位「再按一次退出」的计时
        if (persist) {
            if (currentTab == 1) comicStorage.saveEbookBrowseMode(true);
            else comicStorage.saveBrowseMode(true);
        }
        if (browseAdapter != null) browseAdapter.setEbookMode(currentTab == 1);
        if (browseContainer != null) browseContainer.setVisibility(View.VISIBLE);
        applyBrowseChrome();
        refreshBrowseTheme();
        scanBrowseDir(currentBrowseDir());
    }

    private void exitBrowseMode() {
        if (!browseMode) return;
        browseMode = false;
        saveBrowseViewToSide(currentTab == 1); // 同步快照：否则 isBrowseActive 仍读 true，再点无法回书架
        if (currentTab == 1) comicStorage.saveEbookBrowseMode(false);
        else comicStorage.saveBrowseMode(false);
        if (browseScanner != null) browseScanner.cancelPending();
        if (browseContainer != null) browseContainer.setVisibility(View.GONE);
        // 防御性收尾：浏览态下这些入口本来就打不开，万一状态残留一并复位
        if (findViewById(R.id.add_menu_layout).getVisibility() == View.VISIBLE) hideAddMenu();
        if (comicAdapter != null && comicAdapter.isSelectionMode()) exitSelectionMode();
        if (isSearchActive) closeSearch();
        // 退出后复位「书库已初始化」标记：浏览态从不写书库，但回到书架时应重新走一遍标准
        // 判定流程（首次回前台不再被浏览态的早退跳过）；续读区则立即刷新。
        dataInitialized = false;
        refreshContinueReading();
        applyBrowseChrome();
    }

    /** 顶部 ↑ / 标题区：回上一级；已在根目录则只给提示（不退出浏览模式） */
    private void navigateBrowseUp() {
        File cur = currentBrowseDir();
        if (cur == null) {
            exitBrowseMode();
            return;
        }
        if (isBrowseRoot(cur)) {
            FileUtils.makeText(this, "已经是根目录");
            return;
        }
        File parent = cur.getParentFile();
        if (parent == null) {
            exitBrowseMode();
            return;
        }
        scanBrowseDir(parent);
    }

    /** 返回键：非根目录回上一级；根目录「再按一次退出浏览模式」（2 秒内二次返回才真退出） */
    private void handleBrowseBack() {
        File cur = currentBrowseDir();
        if (cur == null) {
            exitBrowseMode();
            return;
        }
        if (!isBrowseRoot(cur)) {
            File parent = cur.getParentFile();
            if (parent != null) {
                scanBrowseDir(parent);
                return;
            }
        }
        long now = System.currentTimeMillis();
        if (now - lastBackTime < 2000L) {
            lastBackTime = 0L;
            exitBrowseMode();
        } else {
            lastBackTime = now;
            FileUtils.makeText(this, "再按一次退出浏览模式");
        }
    }

    private boolean isBrowseRoot(File dir) {
        return dir != null && browseRoot != null && FileUtils.pathKey(dir).equals(browseRoot);
    }

    private File currentBrowseDir() {
        if (browsePath == null || browsePath.isEmpty()) {
            return (browseRoot == null || browseRoot.isEmpty()) ? null : new File(browseRoot);
        }
        return new File(browsePath);
    }

    /** 扫一个目录（结果回主线程，过期结果由扫描器按代际丢弃） */
    private void scanBrowseDir(File dir) {
        if (browseScanner == null || browseAdapter == null || dir == null) return;
        browsePath = FileUtils.pathKey(dir);
        if (browseLoading != null) browseLoading.setVisibility(View.VISIBLE);
        if (browseEmpty != null) browseEmpty.setVisibility(View.GONE);
        updateBrowseHeader(dir, -1, -1);
        browseScanner.scan(dir, browseSortMode, browseSortAsc,
                activeBrowseModeKind(), this::onBrowseScanned);
    }

    /** 扫描结果落地（主线程）：只更新浏览视图，绝不刷新书库 */
    private void onBrowseScanned(BrowseScanner.BrowseResult result) {
        if (!browseMode) return;
        if (browseLoading != null) browseLoading.setVisibility(View.GONE);
        if (result == null || result.dir == null) {
            lastBrowseResult = null;
            if (browseAdapter != null) browseAdapter.setEntries(new ArrayList<>());
            showBrowseEmpty("无法读取该文件夹，长按顶部重新选择根目录");
            return;
        }
        lastBrowseResult = result;
        browsePath = FileUtils.pathKey(result.dir);
        browseAtRoot = isBrowseRoot(result.dir);
        // 已在根目录时 ↑ 变淡（点了只给「已经是根目录」提示，不会跳转）
        if (browseUp != null) browseUp.setAlpha(browseAtRoot ? 0.35f : 1.0f);
        // 只记「上次停留的目录」，不碰书库任何一份数据
        if (currentTab == 1) comicStorage.saveEbookBrowseLastPath(browsePath);
        else comicStorage.saveBrowseLastPath(browsePath);
        // ★只有「真的换了目录」才处理滚动：从阅读器返回 / 改排序都是重扫同一个目录，
        //   这时动滚动位置等于把用户刚滚到的地方弄丢。
        String shownPath = FileUtils.pathKey(result.dir);
        boolean dirChanged = !shownPath.equals(browseShownPath);
        if (dirChanged) {
            // 离开旧目录前存下「点进子文件夹时」的位置；退回上级时按这个位置还原。
            saveBrowseScroll(browseShownPath);
            browseShownPath = shownPath;
        }
        if (browseAdapter != null) browseAdapter.setEntries(result.entries);
        if (dirChanged) restoreBrowseScroll(shownPath);
        updateBrowseHeader(result.dir, result.folderCount, result.comicCount);
        if (result.readFailed) {
            showBrowseEmpty("无法读取该文件夹，长按顶部重新选择根目录");
        } else if (result.entries == null || result.entries.isEmpty()) {
            showBrowseEmpty(currentTab == 1
                    ? "此文件夹没有可显示的 TXT 文件" : "此文件夹没有可显示的漫画");
        } else if (browseEmpty != null) {
            browseEmpty.setVisibility(View.GONE);
        }
    }

    /** 离开某个目录前，把它当前的滚动状态存起来（null / 无 LayoutManager 时静默跳过） */
    private void saveBrowseScroll(String path) {
        if (path == null || path.isEmpty() || browseRecycler == null) return;
        RecyclerView.LayoutManager lm = browseRecycler.getLayoutManager();
        if (lm == null) return;
        Parcelable state = lm.onSaveInstanceState();
        if (state != null) browseScrollPositions.put(path, state);
    }

    /**
     * 进入某个目录后恢复上次的滚动位置；没来过就回顶部。
     * ★必须在 {@code setEntries} <b>之后</b>调：LayoutManager 要按新条目数才能正确还原锚点。
     */
    private void restoreBrowseScroll(String path) {
        if (browseRecycler == null) return;
        RecyclerView.LayoutManager lm = browseRecycler.getLayoutManager();
        if (lm == null) return;
        Parcelable state = (path == null) ? null : browseScrollPositions.get(path);
        if (state != null) {
            try {
                lm.onRestoreInstanceState(state);
                return;
            } catch (Exception e) {
                // 目录内容变了（条目数变少等）导致旧锚点越界：退回顶部，别让列表崩掉
                Log.e(TAG, "恢复浏览滚动位置失败", e);
            }
        }
        browseRecycler.scrollToPosition(0);
    }

    private void showBrowseEmpty(String message) {
        if (browseEmpty == null) return;
        browseEmpty.setText(message);
        browseEmpty.setVisibility(View.VISIBLE);
    }

    /** 顶部标题区：目录名 + 路径副行 + 统计（folderCount &lt; 0 表示扫着呢） */
    private void updateBrowseHeader(File dir, int folderCount, int comicCount) {
        if (dir == null) return;
        String name = dir.getName();
        if (name == null || name.isEmpty()) name = dir.getAbsolutePath();
        if (browseDirName != null) browseDirName.setText(name);
        if (browsePathView != null) browsePathView.setText(dir.getAbsolutePath());
        if (browseStats != null) {
            if (folderCount < 0) {
                browseStats.setText("正在读取…");
            } else {
                browseStats.setText(folderCount + " 个文件夹 · " + comicCount
                        + (currentTab == 1 ? " 本 TXT" : " 本漫画"));
            }
        }
    }

    /**
     * 「tab × 浏览模式」联合决定的工具栏 / 悬浮球 / 容器显隐 —— <b>唯一裁决点</b>。
     * <p>原实现散在 switchToComicTab / switchToEbookTab 里各自 setVisibility，加了浏览模式后
     * 会把「谁该看见什么」拆成两份互相覆盖的逻辑，所以统一收敛到这里，两个 switch 末尾各调一次。</p>
     */
    private void applyBrowseChrome() {
        if (browseContainer == null) return;
        // 顶部左侧开关：文件夹图标＝书架；书架图标 + 黄色＝浏览中（两侧共用同一枚按钮）
        if (browseModeButton != null) {
            browseModeButton.setImageResource(browseMode ? R.drawable.ic_bookshelves : R.drawable.ic_folder);
            browseModeButton.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(this,
                    browseMode ? R.color.star_yellow : R.color.white)));
            browseModeButton.setContentDescription(browseMode ? "退出浏览模式" : "浏览模式");
        }
        View fab = findViewById(R.id.add_comic_button);
        if (currentTab == 1 && !browseMode) {
            // 电子书页 + 非浏览：一切按原有可见性
            if (fab != null && !ebookSelectionActive) showFabWithSavedPosition();
            if (bookshelfActionButton != null) bookshelfActionButton.setVisibility(View.VISIBLE);
            if (allBookshelvesButton != null) allBookshelvesButton.setVisibility(View.VISIBLE);
            if (searchButton != null) searchButton.setVisibility(View.VISIBLE);
            if (favoritesButton != null) favoritesButton.setVisibility(View.GONE);
            if (titleText != null) titleText.setText(getString(R.string.ebook_library_title));
            browseContainer.setVisibility(View.GONE);
        } else if (currentTab == 0 && !browseMode) {
            // 普通漫画页：完全恢复原有可见性
            if (fab != null) showFabWithSavedPosition();
            if (bookshelfActionButton != null) bookshelfActionButton.setVisibility(View.VISIBLE);
            if (allBookshelvesButton != null) allBookshelvesButton.setVisibility(View.VISIBLE);
            if (searchButton != null) searchButton.setVisibility(View.VISIBLE);
            if (favoritesButton != null) favoritesButton.setVisibility(View.VISIBLE);
            if (titleText != null) titleText.setText(getString(R.string.comic_tab));
            browseContainer.setVisibility(View.GONE);
        } else {
            // 漫画页 + 浏览模式：只留「标题 + 设置」，添加 / 书架操作 / 所有书架 / 搜索 / 收藏全部收起
            if (fab != null) fab.setVisibility(View.GONE);
            if (bookshelfActionButton != null) bookshelfActionButton.setVisibility(View.GONE);
            if (allBookshelvesButton != null) allBookshelvesButton.setVisibility(View.GONE);
            if (searchButton != null) searchButton.setVisibility(View.GONE);
            if (favoritesButton != null) favoritesButton.setVisibility(View.GONE);
            if (titleText != null) titleText.setText(currentTab == 1
                    ? getString(R.string.ebook_library_title) : getString(R.string.comic_tab));
            browseContainer.setVisibility(View.VISIBLE);
            refreshBrowseTheme();
        }
        // 工具栏按钮数量变了 ⇒ 右端「→ 可横滑」提示必须重新评估（否则进出浏览模式后会残留 / 漏显）。
        // 三条分支都会走到这里 —— 刻意不写多处 return，就是为了不漏这一句。
        if (toolbarActions != null) toolbarActions.post(this::updateToolbarScrollHint);
    }

    /** 浏览模式的配色：容器背景 / 顶部三行文字 / 适配器条目（项目无 values-night，昼夜只能代码切） */
    private void refreshBrowseTheme() {
        if (browseContainer == null) return;
        boolean dark = isDarkMode();
        browseContainer.setBackgroundColor(ContextCompat.getColor(this,
                dark ? android.R.color.black : android.R.color.white));
        int primary = ContextCompat.getColor(this,
                dark ? android.R.color.white : android.R.color.black);
        int secondary = ContextCompat.getColor(this,
                dark ? R.color.textSecondary : R.color.dialog_text_secondary_light);
        if (browseDirName != null) browseDirName.setTextColor(primary);
        if (browsePathView != null) browsePathView.setTextColor(secondary);
        if (browseStats != null) browseStats.setTextColor(secondary);
        if (browseEmpty != null) browseEmpty.setTextColor(secondary);
        // 排序图标按当前正序/倒序换图，并按昼夜着色（纯白矢量在浅色底上会消失）
        updateBrowseSortIcon();
        if (browseAdapter != null) {
            browseAdapter.setDarkMode(dark);
            browseAdapter.notifyDataSetChanged();
        }
    }

    /**
     * 浏览模式顶部目录栏的排序按钮图标：三条横线固定，右侧只留一个朝右三角——
     * 正序时三角在顶部、倒序时在底部（与用户标注的示例一致）。图标本身是纯白矢量，
     * 浅色底上会消失，所以每次换图都按当前昼夜重新 tint。
     */
    private void updateBrowseSortIcon() {
        if (!(browseSort instanceof ImageView)) return;
        int primary = ContextCompat.getColor(this,
                isDarkMode() ? android.R.color.white : android.R.color.black);
        Drawable sortIcon = ContextCompat.getDrawable(this,
                browseSortAsc ? R.drawable.ic_browse_sort_asc : R.drawable.ic_browse_sort_desc);
        if (sortIcon == null) return;
        Drawable tinted = DrawableCompat.wrap(sortIcon.mutate());
        DrawableCompat.setTint(tinted, primary);
        ((ImageView) browseSort).setImageDrawable(tinted);
    }

    /** 浏览列表的布局：宫格（列数跟「视图大小」）/ 列表；装饰按实例精确移除后再加 */
    private void applyBrowseLayoutMode() {
        if (browseRecycler == null || browseAdapter == null) return;
        boolean listMode = isListMode();
        int columns = Math.max(1, getColumnCount());
        int spacing = getResources().getDimensionPixelSize(R.dimen.comic_item_spacing);
        int rowSpacing = getResources().getDimensionPixelSize(R.dimen.comic_row_spacing);
        // ★按实例精确移除上次挂的装饰（绝不用 removeItemDecorationAt(0) 扫索引：
        //   ItemTouchHelper 本身也是装饰，扫索引会把不该摘的东西摘掉且无法自愈）
        if (browseItemDecoration != null) {
            browseRecycler.removeItemDecoration(browseItemDecoration);
            browseItemDecoration = null;
        }
        if (listMode) {
            browseRecycler.setLayoutManager(new LinearLayoutManager(this));
            browseItemDecoration = new BrowseRowSpacingDecoration(rowSpacing);
        } else {
            browseRecycler.setLayoutManager(new GridLayoutManager(this, columns));
            browseItemDecoration = new GridSpacingItemDecoration(columns, spacing, rowSpacing, true);
        }
        browseRecycler.addItemDecoration(browseItemDecoration);
        browseAdapter.setListMode(listMode);
        browseAdapter.notifyDataSetChanged();
    }

    /**
     * 浏览模式「列表」视图的上下行距装饰。
     * <p>★必须是<b>有名字的类</b>：匿名内部类没法按类型识别，将来要精确移除时只剩下
     * 「按实例移除」这一条路，而按实例移除在 ViewHolder 复用场景会出问题（见项目踩坑清单）。</p>
     */
    private static class BrowseRowSpacingDecoration extends RecyclerView.ItemDecoration {
        private final int halfRowSpacing;

        BrowseRowSpacingDecoration(int rowSpacing) {
            this.halfRowSpacing = rowSpacing / 2;
        }

        @Override
        public void getItemOffsets(Rect outRect, View view, RecyclerView parent, RecyclerView.State state) {
            outRect.top = halfRowSpacing;
            outRect.bottom = halfRowSpacing;
        }
    }

    /**
     * 排序菜单：与 FileBrowserActivity.showSortPopup 同款样式 —— 三个选项（时间 / 名称 / 大小），
     * 当前项文字高亮加粗、右侧带正序 ↑ / 倒序 ↓ 方向图标；点非当前项换方式并回正序，点当前项切正反序。
     */
    private void showBrowseSortMenu(View anchor) {
        if (anchor == null) return;
        boolean dark = isDarkMode();
        final int[] modes = {
                BrowseScanner.SORT_TIME, BrowseScanner.SORT_NAME, BrowseScanner.SORT_SIZE
        };
        final String[] labels = {
                getString(R.string.sort_time), getString(R.string.sort_name), getString(R.string.sort_size)
        };

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, R.layout.popup_scope_item, R.id.text, labels) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                TextView tv = row.findViewById(R.id.text);
                ImageView icon = row.findViewById(R.id.sort_icon);
                if (modes[position] == browseSortMode) {
                    tv.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.colorAccent));
                    tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
                    // 只有当前项带方向图标：正序 ↑ / 倒序 ↓（复用 convertView 时也重新设一遍）
                    icon.setImageResource(browseSortAsc ? R.drawable.ic_sort_asc : R.drawable.ic_sort_desc);
                    icon.setVisibility(View.VISIBLE);
                } else {
                    tv.setTextColor(ContextCompat.getColor(MainActivity.this,
                            dark ? android.R.color.white : android.R.color.black));
                    tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.NORMAL);
                    icon.setVisibility(View.GONE);
                }
                return row;
            }
        };

        ListPopupWindow popup = new ListPopupWindow(this);
        popup.setAnchorView(anchor);
        popup.setDropDownGravity(Gravity.END);
        popup.setModal(true);
        popup.setBackgroundDrawable(AppCompatResources.getDrawable(this,
                dark ? R.drawable.material_menu_bg_dark : R.drawable.material_menu_bg));
        popup.setAdapter(adapter);

        // 按最宽项测量内容宽度，限制不超过屏幕宽度的一半（与文件浏览器同一套算法）
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        int hPad = (int) (14 * density * 2);
        int iconSpace = (int) ((18 + 6) * density);
        android.text.TextPaint paint = new android.text.TextPaint();
        paint.setTextSize(16 * scaled);
        int textMax = 0;
        for (int i = 0; i < labels.length; i++) {
            int w = (int) Math.ceil(paint.measureText(labels[i]));
            if (modes[i] == browseSortMode) w += iconSpace;
            textMax = Math.max(textMax, w);
        }
        popup.setContentWidth(Math.min(textMax + hPad, getResources().getDisplayMetrics().widthPixels / 2));

        popup.setOnItemClickListener((parent, view, position, id) -> {
            popup.dismiss();
            int mode = modes[position];
            if (mode == browseSortMode) {
                browseSortAsc = !browseSortAsc; // 再点当前排序方式：正序 ⇄ 倒序
            } else {
                browseSortMode = mode;
                browseSortAsc = true;           // 换排序方式：回到该方式的默认顺序
            }
            if (currentTab == 1) {
                comicStorage.saveEbookBrowseSortMode(browseSortMode);
                comicStorage.saveEbookBrowseSortAsc(browseSortAsc);
            } else {
                comicStorage.saveBrowseSortMode(browseSortMode);
                comicStorage.saveBrowseSortAsc(browseSortAsc);
            }
            updateBrowseSortIcon(); // 三角位置立刻跟随正序/倒序变化
            File dir = currentBrowseDir();
            if (dir != null) scanBrowseDir(dir);
        });
        popup.show();
    }

    /** 点条目：文件夹进目录，其余直接开阅读器 */
    private void openBrowseEntry(BrowseEntry entry) {
        if (entry == null) return;
        if (entry.getType() == BrowseEntry.TYPE_FOLDER) {
            scanBrowseDir(new File(entry.getPath()));
            return;
        }
        // ★电子书浏览模式：TXT 走原来 TXT 电子书的阅读器（EbookReaderActivity + EXTRA_PATH），
        //   只读磁盘原文件，不写 ebook_library / ebook_stats 等任何书库数据。
        if (currentTab == 1 && entry.isTxt()) {
            Intent ebookIntent = new Intent(this,
                    com.comicreader.activities.ebook.EbookReaderActivity.class);
            ebookIntent.putExtra(
                    com.comicreader.activities.ebook.EbookReaderActivity.EXTRA_PATH, entry.getPath());
            ebookBrowseReturnPending = true;
            browseReturnPending = true;
            startActivity(ebookIntent);
            return;
        }
        // EPUB / MOBI / PDF / ZIP / 图片都走漫画阅读器 ReaderActivity：
        // ZIP / CBZ 由 ReaderActivity 后台自动解压到内部缓存，用户无需手动解压；
        // 书库里打开 epub/mobi 用的就是它（Comic.isEpub()/isMobi() → EpubParser/MobiParser）。
        // EbookReaderActivity 是纯 TXT 阅读器（TxtParser 按文本解析），
        // 用它打开 epub/mobi 二进制会解析失败报错，别再走那条路。
        Intent intent = new Intent(this, ReaderActivity.class);
        intent.putExtra(ReaderActivity.EXTRA_COMIC_PATH, entry.getPath());
        // 把当前目录所有漫画（本目录漫画 + 图片目录 + PDF）按名称自然序带上，供边界翻章
        ArrayList<String> siblings = buildBrowseSiblings();
        if (!siblings.isEmpty()) {
            intent.putStringArrayListExtra(ReaderActivity.EXTRA_SIBLING_COMIC_PATHS, siblings);
        }
        // ★刻意<b>不走</b> openComic()：它会写 returnContext / isInReader，污染书库的
        //   「从阅读器返回后定位到哪本书架」逻辑（书架上会莫名其妙跳页）。
        //   浏览态自己 new Intent，返回后只静默重扫原目录（见 onResume）。
        browseReturnPending = true;
        startActivity(intent);
    }

    /** 当前目录里所有漫画条目（本目录漫画 + 图片目录 + PDF + ZIP）的路径，按名称自然序。EPUB/MOBI 单独打开、不进漫画兄弟翻章列表。 */
    private ArrayList<String> buildBrowseSiblings() {
        ArrayList<String> siblings = new ArrayList<>();
        if (lastBrowseResult == null || lastBrowseResult.entries == null) return siblings;
        List<BrowseEntry> comics = new ArrayList<>();
        for (BrowseEntry e : lastBrowseResult.entries) {
            // 电子书不能混进漫画的边界翻章列表：那边ReaderActivity只认图片/PDF目录
            if (e != null && e.isReadableComic() && !e.isEbook()) comics.add(e);
        }
        // 按「路径末段名」排（「本目录漫画」的路径就是当前目录，取目录名才有意义）
        comics.sort((a, b) -> FileUtils.compareNameNatural(
                new File(a.getPath()).getName(), new File(b.getPath()).getName()));
        for (BrowseEntry e : comics) siblings.add(e.getPath());
        return siblings;
    }

    /** 选择 / 重新选择浏览根目录：复用文件浏览器的目录导航，只回传「当前目录」这一个值 */
    private void startBrowseRootPicker() {
        Intent intent = new Intent(this, FileBrowserActivity.class);
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_ROOT_DIR, true);
        String def = activeBrowseRoot();
        if (def == null || def.isEmpty()) {
            def = currentTab == 1 ? comicStorage.loadEbookBrowseRoot() : comicStorage.loadBrowseRoot();
        }
        if (def == null || def.isEmpty()) def = comicStorage.getSmartRecommendedPath();
        if (def != null && !def.isEmpty()) {
            intent.putExtra(FileBrowserActivity.EXTRA_DEFAULT_FOLDER_PATH, def);
        }
        startActivityForResult(intent, REQUEST_BROWSE_ROOT);
    }

    /** 根目录选择回传：取消则保持原状（第一次开启时就是「保持关闭」） */
    private void handleBrowseRootPicked(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) return;
        String root = data.getStringExtra(FileBrowserActivity.EXTRA_CURRENT_DIR_PATH);
        if (root == null || root.isEmpty()) return;
        File rootDir = new File(root);
        if (!rootDir.isDirectory()) {
            FileUtils.makeText(this, "该目录无法访问，请重新选择");
            return;
        }
        browseRoot = FileUtils.pathKey(rootDir);
        browsePath = browseRoot;
        if (currentTab == 1) {
            comicStorage.saveEbookBrowseRoot(browseRoot);
            comicStorage.saveEbookBrowseLastPath(browsePath);
        } else {
            comicStorage.saveBrowseRoot(browseRoot);
            comicStorage.saveBrowseLastPath(browsePath);
        }
        enterBrowseMode(true);
    }

}