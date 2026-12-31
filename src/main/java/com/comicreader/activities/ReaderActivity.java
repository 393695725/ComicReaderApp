package com.comicreader.activities;

import android.net.Uri;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;
import android.os.StrictMode;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.*;
import android.util.TypedValue;
import android.util.Log;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.widget.*;
import android.app.Dialog;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.core.content.ContextCompat;
import java.io.File;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import android.content.res.ColorStateList;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.target.Target;
import com.comicreader.R;
import com.comicreader.models.Comic;
import com.comicreader.models.BookShelf;
import com.comicreader.models.BrowseEntry;
import com.comicreader.models.EbookContent;
import com.comicreader.models.PageFavorite;
import com.comicreader.utils.BrowseScanner;
import com.comicreader.utils.ComicStorage;
import com.comicreader.utils.ColorPickerDialog;
import com.comicreader.utils.EpubParser;
import com.comicreader.utils.FileUtils;
import com.comicreader.utils.MobiParser;
import com.comicreader.utils.PdfUtils;
import com.comicreader.utils.GlassDialogs;
import com.comicreader.utils.MaterialDialogs;
import com.comicreader.utils.ZipComicExtractor;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import android.graphics.pdf.PdfRenderer;
import android.graphics.pdf.PdfRenderer.Page;
import com.github.chrisbanes.photoview.PhotoView;
import com.comicreader.adapters.BrowseAdapter;
import com.comicreader.adapters.ReaderPagerAdapter;
import com.comicreader.adapters.ThumbnailGridAdapter;
import com.comicreader.utils.GridSpacingItemDecoration;
import androidx.viewpager2.widget.ViewPager2;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.GridLayoutManager;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ReaderActivity extends AppCompatActivity {

    private static final String TAG = "ReaderActivity";
    public static final String EXTRA_COMIC_PATH = "comic_path";
    // 同书架（按名称正序）的漫画路径列表，用于"边界翻页提示打开上下章"
    public static final String EXTRA_SIBLING_COMIC_PATHS = "sibling_comic_paths";
    // 进入阅读器时所属的原始书架 ID（用于返回主界面后定位到该漫画所在书架/位置）
    public static final String EXTRA_SOURCE_SHELF_ID = "source_shelf_id";
    // 从「收藏列表」进入时携带的起始页（0-based），优先于续读进度
    public static final String EXTRA_START_PAGE = "start_page";
    // 阅读对比：互换后要作为「对比悬浮窗」显示的那本漫画（原主画面）的路径。
    // 非空且不等于当前漫画路径时，ReaderActivity 启动即进入对比态并加载缩略图。
    public static final String EXTRA_COMPARE_PATH = "compare_comic_path";

    private PhotoView comicImageView;
    // 进入阅读器时所属的原始书架 ID
    private String sourceShelfId;
    private PhotoView comicImageLeftView;
    private PhotoView comicImageRightView;
    private TextView comicTitleTextView;
    private TextView comicTitleSubTextView;
    private SeekBar pageSeekBar;
    private View topNavigation;
    private View leftTouchArea;
    private View centerTouchArea;
    private View rightTouchArea;
    private View bottomMenu;
    private View pageInfoDisplay;
    private View bottomPageInfoDisplay;
    private TextView bottomMenuPageInfoTextView;
    private TextView bottomPageInfoText;
    private RelativeLayout mainContainer; // 主容器布局
    private Button jumpFirstButton;
    private Button jumpLastButton;
    private Button pageModeClassicButton;
    private Button pageModeFullButton;
    private Button pageModeLeftRightButton;
    private View helpOverlay;
    private View gridHintOverlay;
    private LinearLayout doublePageLayout;
    private WebView ebookWebView; // 电子书 WebView
    private EbookContent ebookContent; // 电子书内容
    private View settingsMenu; // 设置菜单
    private View moreMenu; // 更多菜单

    // 预览宫格总览（图片漫画）——入口为页码行左侧半透明图标（顶部/底部页码行各一个）
    private ImageButton thumbnailButton;
    private ImageButton thumbnailButtonBottom;
    private RelativeLayout thumbnailOverlay;
    private ImageButton thumbnailClose;
    private RecyclerView thumbnailRecycler;
    private LinearLayout thumbnailPanel;
    private HorizontalScrollView thumbnailColScroll; // 列数/方向/名称按钮行的横向滚动容器（窄屏用）
    private Button thumbCol3;
    private Button thumbCol4;
    private Button thumbCol5;
    private GridLayoutManager thumbnailGridManager;
    private GridSpacingItemDecoration thumbnailGridDecoration;
    private int currentThumbColumns = 3;
    private boolean currentThumbVertical = true;
    private boolean currentThumbShowName = true;
    private Button thumbOrient;
    private Button thumbName;
    private boolean thumbnailOverlayVisible = false;
    private ThumbnailGridAdapter thumbnailAdapter;
    // 预览宫格自定义可拖拽滚动条（原生 scrollbars 不可拖拽，故自绘轨道+滑块）
    private View thumbnailScrollTrack;
    private View thumbnailScrollThumb;
    private boolean thumbnailScrollDragging = false;

    private Button catalogButton; // 目录按钮
    private Button themeButton; // 夜间/日间按钮
    private Button settingsButton; // 设置按钮
    private Button moreButton; // 更多按钮
    private Button singlePageModeButton; // 单页模式按钮
    private Button doublePageModeButton; // 多页模式按钮
    private Button leftToRightButton; // 左右顺序按钮
    private Button rightToLeftButton; // 右左顺序按钮
    private Button rotateAutoButton;   // 旋转-自动（跟随传感器）
    private Button rotateOffButton;    // 旋转-关闭（锁定竖屏）
    private Button rotateManualButton; // 旋转-手动（点一次在当前实际朝向上再转 90°）
    private Button statusBarButton;  // 系统状态栏显隐开关（仅作用于阅读画面）
    private Button operationTipsButton; // 操作提示按钮
    private Button bgColorButton; // 背景颜色按钮（更多菜单）
    private Button useHabitButton; // 使用习惯按钮（更多菜单）
    private Button deletePageButton; // 删除当前页按钮（更多菜单，仅图片漫画可用）
    private Button fileInfoButton; // 文件信息按钮（更多菜单）
    // 使用习惯：0=左手(默认) / 1=右手。右手时三处左右摆位一起换：
    // ① 底栏「上一页 / 下一页」②「上下章」提示框「是 / 否」③ 弹框「主操作 / 取消」（删除当前页、目录）
    private int handHabit = 0;
    private Button pageNumberTopButton; // 页码位置-上边按钮
    private Button pageNumberBottomButton; // 页码位置-下边按钮
    private Button pageNumberOffButton; // 页码位置-关闭按钮
    private Button displayModeVerticalButton; // 显示模式-左右按钮
    private Button displayModeHorizontalButton; // 显示模式-上下按钮
    private int doublePageFlipCount = 0; // 双页模式翻页数量：0=翻1页(默认)，1=翻2页
    private Button flipCountOneButton; // 双页翻页数量-1页按钮
    private Button flipCountTwoButton; // 双页翻页数量-2页按钮
    private LinearLayout flipCountLayout; // 翻页数量设置项布局（双页模式才显示）
    private LinearLayout displayModeLayout; // 显示模式设置项布局（双页模式才显示）
    private LinearLayout readingOrderLayout; // 阅读顺序设置项布局（双页模式才显示）
    private LinearLayout pageModeLayout; // 分页模式（单页/多页）设置行（连续滚动模式隐藏）
    private SeekBar brightnessSeekBar; // 亮度调节进度条
    private SeekBar topOffsetSeekBar;  // 顶部位置补偿滑块（设置菜单）
    private TextView topOffsetValue;   // 顶部位置当前值显示
    private View brightnessIndicator; // 亮度指示器
    private TextView brightnessText; // 亮度文字
    private ProgressBar brightnessProgressBar; // 亮度进度条
    private TextView brightnessIcon; // 亮度图标
    private Button brightnessFollowSystemButton; // 亮度-跟随系统按钮
    private Handler brightnessHideHandler = new Handler(Looper.getMainLooper()); // 亮度指示器自动隐藏

    // ViewPager2 相关（单页模式滑动翻页）
    private ViewPager2 comicViewPager;
    private ReaderPagerAdapter readerPagerAdapter;

    // ===== 平滑翻页闸门（★不要删，删了「翻页卡在中间」就会回来）=====
    /**
     * 平滑翻页动画的截止时刻（{@link SystemClock#uptimeMillis()}）；0 = 当前没有翻页动作。
     *
     * <p><b>为什么必须挡住动画期间的点击：</b>单页图片模式用
     * {@code comicViewPager.setCurrentItem(x, true)} 翻页，而 ViewPager2 是在
     * <b>动画刚起步时就同步回调 {@code onPageSelected}</b> 的 ——
     * viewpager2-1.0.0 的 {@code ScrollEventAdapter.notifyProgrammaticScroll()} 里先
     * {@code dispatchStateChanged(SETTLING)}、紧接着 {@code dispatchSelected(target)}。
     * 于是 {@code currentPageIndex} 立刻变成目标页：动画没跑完时再点一下，就会算出「再下一页」
     * 并第二次调 {@code setCurrentItem(..., true)}。RecyclerView 会在半路停掉旧滚动、从
     * <b>当前不足一整页的偏移</b>重新起滚；而 ViewPager2 只在
     * {@code findFirstVisibleItemPosition() == mTarget && 偏移像素 == 0} 时才派发 IDLE，
     * 这次滚动一旦没能正好落到整页上就再也不回 IDLE —— 表现就是「翻页卡在两页中间」，
     * 此后 {@code setCurrentItem(item == mCurrentItem, true)} 还会被直接 return（救不回来）。</p>
     *
     * <p><b>而且光在这里早退是不够的：</b>动画期间任何一次「按下」只要被转给 ViewPager2，
     * RecyclerView 的 {@code onInterceptTouchEvent(ACTION_DOWN)} 就会命中
     * {@code mScrollState == SCROLL_STATE_SETTLING} 分支 → {@code setScrollState(DRAGGING)}，
     * 而 {@code setScrollState()} 对「新状态 != SETTLING」会调 {@code stopScrollersInternal()}
     * （= {@code mViewFlinger.stop()}）—— <b>正在跑的翻页动画被就地掐断</b>，页面停在两页中间。
     * 所以动画期间的事件必须在 {@link #dispatchTouchEvent} 里就整段拦下，见
     * {@link #gestureSwallowedByPageGuard}。</p>
     */
    private long pageTurnGuardUntil = 0L;

    /**
     * 闸门兜底时长：正常一页动画约 250ms，这里给足余量。
     * <p>它同时是<b>自愈</b>手段 —— 万一 pager 真没回到 IDLE，超过这个时间也一定放开点击，
     * 不会让「点击翻页」永久失效。</p>
     */
    private static final long PAGE_TURN_GUARD_MS = 700L;

    /**
     * 本次手势是否被翻页闸门<b>整段</b>吞掉：在 ACTION_DOWN 时定死（与 {@code gestureConsumedByPanel}
     * 同一套路），UP / CANCEL 时复位。
     * <p><b>为什么必须整段吞、而不是逐事件判：</b>若只在 DOWN 那一刻判（DOWN 被吞），
     * 而抬手的 UP 来到时闸门刚好超时过期，这次 UP 就会漏进 tap / swipe 判定里去排队一次单击
     * —— 动画跑完后「补」翻一页，正是「动画期间点了一下却真的翻了页」。
     * 反过来若只吞 DOWN 不吞 MOVE，还会把半截手势（无 DOWN 的 MOVE）漏给 RecyclerView。</p>
     */
    private boolean gestureSwallowedByPageGuard = false;

    private boolean isSettingsMenuVisible = false; // 设置菜单是否可见
    private boolean isMoreMenuVisible = false; // 更多菜单是否可见
    private int pageNumberPosition = 0; // 页码位置：0=上边, 1=下边, 2=关闭
    private int pageMode = 0; // 0: 经典模式, 1: 全屏模式, 2: 左右模式

    // PDF渲染相关
    private PdfRenderer pdfRenderer;
    private PdfRenderer.Page currentPdfPage;
    private Bitmap reusableBitmap; // 复用Bitmap，减少内存分配

    // PDF页面缓存
    private android.util.LruCache<Integer, Bitmap> pdfPageCache;

    // PDF 渲染质量倍率：原代码用 screenWidth/2 渲染导致画面模糊。
    // 现单页按全屏宽、双页按半屏宽渲染，并再乘此倍率提升清晰度、留缩放余量。
    private static final float PDF_RENDER_QUALITY = 1.5f;
    // 连续滚动模式：渲染位图单条边的最大像素。硬性低于绝大多数设备 GPU 纹理上限(通常 8192)，
    // 防止放大时生成超大位图触发 Canvas: trying to draw too large 崩溃。
    private static final int MAX_RENDER_DIM = 4096;
    // 缩放下限：漫画可缩小到原始显示尺寸的 80%（长宽各 80%），松手后保持、点击复原（分页 PhotoView 与连续滚动通用）
    private static final float MIN_READER_SCALE = 0.8f;
    // 连续滚动模式统一缩放的上限（倍数）。避免放大到纯模糊上采样。
    private static final float PDF_MAX_ZOOM = 3.0f;

    // PDF 连续滚动阅读模式相关
    private int pdfViewMode = 0; // 0=分页阅读（单页/双页），1=连续滚动阅读（仅 PDF）
    private boolean isContinuousScrollMode = false; // 当前是否处于连续滚动模式
    private boolean isImageContinuousMode = false; // 图片漫画是否处于 Webtoon 连续滚动模式
    private RecyclerView pdfScrollRecycler;
    private LinearLayoutManager pdfScrollLayoutManager;
    // 放大后横向平移（整体平移 RecyclerView），避免 HorizontalScrollView 嵌套导致垂直滚动失效
    private float pdfPanOffset = 0f;
    private float pdfPanStartX = 0f;
    private float pdfPanStartY = 0f;
    private float pdfPanLastX = 0f;
    private boolean pdfPanMode = false;
    private static final float PDF_PAN_SLOP = 10f;
    private PdfContinuousAdapter pdfAdapter;
    private WebtoonContinuousAdapter webtoonAdapter;
    private float pdfZoomScale = 1.0f; // 连续滚动模式的统一缩放比例
    private ScaleGestureDetector pdfScaleDetector;
    private GestureDetector swipeGestureDetector; // 用于检测左/右/上/下滑动并打印日志
    private ExecutorService pdfRenderExecutor; // 单线程串行渲染（PdfRenderer 非线程安全）
    private static final int PDF_SCROLL_GAP_DP = 8; // 页面间统一留白（dp）

    // 连续滚动模式设置项视图
    private Button continuousModeButton; // 「连续」按钮（阅读模式行：PDF/图片漫画生效，电子书提示不支持）

    // 手势检测相关
    private boolean isZoomed = false;   // 标记是否处于放大状态（scale > 1.0）
    // 缩小状态（MIN_READER_SCALE <= scale < 1.0）：捏合缩小松手后保持，单击/双击复原到原始大小
    private boolean isZoomedOut = false;
    // 本次手势是否出现过多指（双指捏合缩放）：多指结束后剩下的那一下抬手不算单击、不触发横滑翻页
    private boolean touchGestureMulti = false;

    // 单击/双击区分：双击放大 1 倍（×2），单击走九宫格/区域逻辑。
    // 双击窗口 300ms，口径 =「第一击抬起 → 第二击按下」，与系统默认双击窗口
    // （ViewConfiguration.getDoubleTapTimeout()）及 PhotoView 内置 GestureDetector 完全一致；
    // 窗口偏小或口径错位时同一手势会被判成两次单击（先误翻一页 / 刚放大就被「单击还原」弹回）。
    private static final long DOUBLE_TAP_TIMEOUT_MS = 300;
    /** 上一次「第一击」的抬手时刻（判双击的起点）；0 = 没有待配对的第一击。 */
    private long firstTapUpTime = 0;
    private float pendingTapX, pendingTapY;
    private final Handler tapHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingSingleTapRunnable;
    private boolean isDarkMode;         // 标记是否处于深色模式
    // 阅读页屏幕旋转档位：ComicStorage.ROTATE_MODE_AUTO / _OFF / _MANUAL
    private int rotateMode = ComicStorage.ROTATE_MODE_OFF;
    private boolean immersiveApplied;   // edge-to-edge（内容铺满全屏）是否已应用，只需初始化一次
    private boolean statusBarVisible = true; // 阅读画面是否显示系统状态栏（设置项，仅阅读页生效）
    private int topOffsetDp = 0;       // 阅读画面顶部位置补偿（dp，0=贴顶）
    
    // WebView 缩放检测相关
    private Handler zoomCheckHandler = new Handler(Looper.getMainLooper());
    private Runnable zoomCheckRunnable;
    private float lastDetectedScale = 1.0f; // 记录上次检测到的缩放比例


    // 滑动检测相关
    private float startX = 0;           // 滑动起始X坐标
    private float startY = 0;           // 滑动起始Y坐标
    private static final int SWIPE_THRESHOLD = 50; // 滑动阈值

    // 双页模式相关
    private boolean isDoublePageMode = false; // 是否启用双页模式
    private boolean isLeftToRightOrder = true; // 页面顺序：true=左到右，false=右到左
    private int displayMode = 0; // 0: 左右模式, 1: 上下模式

    private Comic comic;
    private ComicStorage comicStorage;
    // 边界翻页提示打开上下章
    private boolean autoNextChapterEnabled = true;
    /**
     * 本轮阅读是否已判定「读完」（末页点了「打开下一章」，或停在末页直接返回）。
     * <p>读完的落盘值必须是 {@code totalPages - 1}（显示层按此算 100%），
     * 由 {@link #progressToPersist()} 统一兜住，见该方法的注释。</p>
     */
    private boolean currentComicFinished = false;
    private java.util.ArrayList<String> siblingComicPaths = null;
    private Button autoNextChapterButton;
    private int currentPageIndex;
    // 单页收藏星标（顶部/底部页码行各一个，状态同步）
    private ImageButton favoriteStarTop;
    private ImageButton favoriteStarBottom;
    // 页码区文字色（昼夜/自定义色），用于未收藏星标描边色，使其始终清晰
    private int pageInfoTextColor = Color.WHITE;
    private boolean isNavigationVisible = false;
    private Handler hideNavigationHandler = new Handler(Looper.getMainLooper());

    // ===== 阅读对比（漫画对比）：右上角悬浮窗 =====
    // 空态：只显示空态图标（点击 → 选另一本漫画）
    // 对比态：显示对比漫画当前页缩略图 + 关闭按钮（点缩略图/窗口 → 主画面与悬浮窗互换）
    // 作用域：仅漫画（图片漫画目录 + PDF）；电子书（isEbook()）整体 GONE
    private FrameLayout compareWindow;
    private ImageView compareWindowImage;
    private ImageView compareWindowEmptyIcon;
    private ImageButton compareWindowClose;
    /** 对比悬浮窗顶部状态栏（仅对比态显示，空态 GONE）：左边「全屏」按钮 + 右边关闭按钮，整排居中。 */
    private LinearLayout compareStatusBar;
    /** 顶栏「全屏」按钮：点击进入同步比较分屏（等价原「同步比较」的进入逻辑）。 */
    private TextView compareFullscreenButton;
    /** 对比漫画路径；null 表示空态。只活在本次 Activity 会话里，不落盘持久化。 */
    private String compareComicPath;
    /** 对比漫画对象（后台创建后回填），互换时用于取 shelfId / 标题；可为 null。 */
    private Comic compareComic;
    /** 缩略图准备专用单线程：createComicFromPath / 扫目录 / PDF 渲染都放这里，绝不占主线程。 */
    private ExecutorService compareExecutor;
    /** 令牌：每次进入/退出对比态与销毁时自增，过期回调据此丢弃，避免旧图覆盖新图。 */
    private int compareGeneration = 0;
    /** 对比缩略图解码尺寸（像素）：只是预览，小尺寸解码省内存。 */
    private static final int COMPARE_THUMB_WIDTH = 240;
    private static final int COMPARE_THUMB_HEIGHT = 320;
    /** 对比悬浮窗基准尺寸（dp）：对应布局里的 88×118dp，即缩放 1 倍。 */
    private static final float COMPARE_WINDOW_BASE_WIDTH_DP = 88f;
    private static final float COMPARE_WINDOW_BASE_HEIGHT_DP = 118f;
    /** 对比悬浮窗缩放比例范围（宽高各自独立）：最小 1 倍（88×118dp）、最大 2 倍（宽 176dp / 高 236dp）。 */
    private static final float COMPARE_WINDOW_MIN_SCALE = 1f;
    private static final float COMPARE_WINDOW_MAX_SCALE = 2f;
    /** 边框拖拽命中带（dp）：按下点距窗口任一条边 ≤ 该值即进入缩放模式（四角同时命中两条边）。 */
    private static final float COMPARE_RESIZE_BORDER_DP = 16f;
    /** 当前这段手势是否起始于对比悬浮窗内（按下判定一次，抬起/取消时清掉）。 */
    private boolean compareWindowTouchActive = false;
    /** 页码行「显示/隐藏对比窗」按钮（顶部/底部页码行各一个，位于预览缩略图左侧）。 */
    private ImageButton compareToggleButton;
    private ImageButton compareToggleButtonBottom;
    /** 对比悬浮窗是否被收起（只收起窗口，保留空态/对比态；默认收起，点页码行切换按钮才显示）。 */
    private boolean compareWindowHidden = true;
    /** 对比悬浮窗是否已被用户拖动过（或已恢复保存位置）：拖过之后不再让 topMargin 校正覆盖用户位置。 */
    private boolean compareWindowDragged = false;
    /** 对比悬浮窗位置恢复用的常驻 layout 监听（只注册一次；尺寸就绪/变化时把窗口贴回保存的归一化中心）。 */
    private View.OnLayoutChangeListener comparePositionLayoutListener;
    /** 对比悬浮窗宽度比例（1f~2f；持久化在 ComicStorage，冷启动/互换重建/重启后恢复）。 */
    private float compareWindowScaleX = COMPARE_WINDOW_MIN_SCALE;
    /** 对比悬浮窗高度比例（1f~2f）；宽高各自缩放到 1×~2×，不强制等比例。 */
    private float compareWindowScaleY = COMPARE_WINDOW_MIN_SCALE;
    /** 是否正在边框拖拽缩放：期间位置由手势自己控制，常驻 layout 监听不要插手（否则每帧被旧中心拽回去）。 */
    private boolean compareResizeInProgress = false;
    /** 拖动判定阈值（像素）。 */
    private int compareDragSlop = 0;
    /** 「选择对比漫画」目录浏览对话框及其扫描器/适配器（打开期间存在，关闭即清理）。 */
    private Dialog comparePickerDialog;
    private BrowseScanner comparePickerScanner;
    private BrowseAdapter comparePickerAdapter;
    private File comparePickerCurrentDir;
    /** 选择对比漫画界面的排序方式（与首页浏览模式共用同一组持久化偏好）。 */
    private int comparePickerSortMode = BrowseScanner.SORT_NAME;
    /** 选择对比漫画界面的排序方向：true=正序 / false=倒序。 */
    private boolean comparePickerSortAsc = true;

    // ===== 同步比较：分屏同时看「原漫画」与「对比漫画」当前页 =====
    // 作用域与阅读对比一致：仅漫画（图片漫画目录 / zip / PDF），电子书整体不可用。
    /** 是否处于同步比较态（false=普通阅读）。 */
    private boolean syncCompareEnabled = false;
    /** 分割比例：竖屏=上方面板高度占比，横屏=左侧面板宽度占比，夹在 0.2f~0.8f。 */
    private float syncSplitRatio = 0.5f;
    /** 面板内容是否互换：false=原漫画在上/左，true=对比漫画在上/左。 */
    private boolean syncCompareSwapped = false;
    /** 适配档位：0=按长度（整页 FIT_CENTER 适配面板），1=按宽度（基准倍率让图片宽度铺满面板，可上下拖）。 */
    private int syncFitMode = 0;
    /**
     * 「同步翻页」开关（默认开）：开=两窗一起翻（锚点式同步——开启瞬间记下两窗各自所在页，
     * 之后 对比页 = 锚点对比页 + (主漫画当前页 - 锚点主漫画页)，页码差恒定，不再把对比页对齐成主漫画页号）；
     * 关=点/滑哪个窗口就只翻哪个窗口的漫画（对比页走自己的独立页码）。
     */
    private boolean syncPagingEnabled = true;
    /**
     * 对比漫画面板的页码：开关关时=它自己的独立页码；开关开时=最近一次算出的对比页，
     * 也用作重新开启时的定锚基准。-1=未初始化（按主漫画当前页兜底）。
     */
    private int syncComparePageIndex = -1;
    /** 「同步翻页」锚点：开启那一刻主漫画所在页；-1=未建锚（缺失时按当前页就地建锚）。 */
    private int syncPagingAnchorMain = -1;
    /** 「同步翻页」锚点：开启那一刻对比漫画所在页；-1=未建锚。 */
    private int syncPagingAnchorCompare = -1;
    /**
     * 本次手势起点是否落在对比漫画面板上（DOWN 时按落点定一次）。
     * <p>「同步翻页」关闭时横滑翻页据此决定翻哪个窗口；★不能在 UP 时清掉——横滑判定发生在
     * 同步手势块之后，清了就翻回主漫画。</p>
     */
    private boolean syncGestureInComparePanel = false;
    /** 控制条位置重排是否已排队（post 兜底用：同一时刻只排一个，绝不自我链式排队）。 */
    private boolean syncControlsPositionPosted = false;
    /** 控制条自身的布局监听（只注册一次，onDestroy 解绑）：按钮宽度一变就重新贴回分割线中点。 */
    private View.OnLayoutChangeListener syncControlsLayoutListener;
    private FrameLayout syncCompareOverlay;
    private FrameLayout syncCompareOriginalPanel;
    private PhotoView syncCompareOriginalImage;
    private FrameLayout syncCompareComparePanel;
    private PhotoView syncCompareCompareImage;
    private FrameLayout syncCompareDivider;
    /** 分割线画成两段 1dp 线：中间给「贴着分割线中点的控制条组」让位（竖屏=左右两段横线、横屏=上下两段竖线）。 */
    private View syncDividerLineA;
    private View syncDividerLineB;
    private LinearLayout syncCompareControls;
    /** 控制条最左侧互换按钮：竖屏叫「上下交换」、横屏叫「左右交换」，与轻点分割线等价。 */
    private TextView syncSwapButton;
    /** 控制条「同步翻页」开关（默认开）。 */
    private TextView syncPagingButton;
    private TextView syncFitModeButton;
    private TextView syncCompareToggleButton;
    /**
     * 分屏时的两个页码标签（"当前页/总页数"，1 基）：{@link #syncPageLabelFirst} = 上面板（横屏=左面板）位置，
     * {@link #syncPageLabelSecond} = 下面板（横屏=右面板）位置。两项都跟「位置」走、不跟漫画走
     * （互换 {@link #syncCompareSwapped} 后文本对调，见 updateSyncPageLabels()）。
     */
    private TextView syncPageLabelFirst;
    private TextView syncPageLabelSecond;
    /** 覆盖层尺寸缓存（分割线拖动按长边换算比例；也用作 PDF 渲染 / Glide 的目标宽度）。 */
    private int syncOverlayW = 0;
    private int syncOverlayH = 0;
    /** 覆盖层布局监听（只注册一次，onDestroy 解绑）。 */
    private View.OnLayoutChangeListener syncOverlayLayoutListener;
    /** 两个面板各自的布局监听：面板尺寸真正变化时只重算该面板的适配尺寸（不重置滚动位置）。 */
    private View.OnLayoutChangeListener syncOriginalPanelLayoutListener;
    private View.OnLayoutChangeListener syncComparePanelLayoutListener;
    // 分割线手势状态（按下时定死 syncDividerTouchActive，整段消费）
    private boolean syncDividerTouchActive = false;
    /**
     * 本次手势起点是否落在分屏页码标签上（DOWN 时定一次）。
     * <p>标签贴着分割线摆（距线 2dp），会与 36dp 分割线触摸带重叠：起点在标签上就整段吞掉事件，
     * 既不触发「轻点分割线互换两窗」，也不让事件穿透到九宫格翻页 / 面板单击。</p>
     */
    private boolean syncLabelTouchActive = false;
    private boolean syncDividerDragging = false;
    private float syncDividerDownX = 0f;
    private float syncDividerDownY = 0f;
    private float syncDividerDownSplit = 0.5f;
    /** 两个面板的「原始大小」基准倍率（按长度适配 = 1.0；按宽度适配 = 计算值），缩小/复原以此为准。 */
    private float syncOriginalBaseScale = 1f;
    private float syncCompareBaseScale = 1f;
    // 面板手势状态：本次手势起点落在哪个面板 PhotoView 上 / 起点时是否已缩放 / 本次手势是否出现多指
    private PhotoView syncTouchPhoto = null;
    private boolean syncTouchZoomed = false;
    private boolean syncTouchMulti = false;
    // 内容加载令牌：每次发起加载自增，切页 / 退出 / 销毁都使旧回调失效
    private int syncOriginalRequestSeq = 0;
    private int syncCompareRequestSeq = 0;
    /** 已加载内容指纹（path@pageIndex），相同则跳过重复加载。 */
    private String syncOriginalKey = "";
    private String syncCompareKey = "";
    /** 对比漫画对象是否已有一笔在途的后台加载（避免每次翻页重复提交）。 */
    private boolean syncCompareLoadPending = false;
    // 旋转重建（Activity 重建，Manifest 无 configChanges）：onCreate 读 saved state，applyCompareFeatureState 消费
    private String restoredComparePath = null;
    private boolean restoredSyncEnabled = false;
    private float restoredSyncSplitRatio = 0.5f;
    private boolean restoredSyncSwapped = false;
    private int restoredSyncFitMode = 0;
    /** 旋转前「同步翻页」开关状态（默认开；applyCompareFeatureState 开头无条件消费一次）。 */
    private boolean restoredSyncPaging = true;
    /**
     * 旋转前「同步翻页」的两个锚点（-1=无）。
     * <p>★必须随 Bundle 一起转生：转屏后 {@code syncComparePageIndex} 会被复位成 -1，
     * 锚点若丢失就退回「按当前页重新定锚」→ 两窗页码差被抹平（用户会看到转屏后又对齐了）。</p>
     */
    private int restoredSyncAnchorMain = -1;
    private int restoredSyncAnchorCompare = -1;
    /** 旋转恢复同步比较期间为 true：这段时间对比悬浮窗先不显示，避免首帧闪一下再被分屏盖住。 */
    private boolean restoringSyncCompare = false;
    private static final String STATE_COMPARE_PATH = "reader_state_compare_path";
    private static final String STATE_SYNC_ENABLED = "reader_state_sync_enabled";
    private static final String STATE_SYNC_SPLIT = "reader_state_sync_split";
    private static final String STATE_SYNC_SWAPPED = "reader_state_sync_swapped";
    private static final String STATE_SYNC_FIT_MODE = "reader_state_sync_fit_mode";
    private static final String STATE_SYNC_PAGING = "reader_state_sync_paging";
    private static final String STATE_SYNC_ANCHOR_MAIN = "reader_state_sync_anchor_main";
    private static final String STATE_SYNC_ANCHOR_COMPARE = "reader_state_sync_anchor_compare";
    // 同步比较相关按钮的蓝 / 灰不再写死十六进制：统一在 syncBtnBlue() / syncBtnGray() 里读
    // 「设置弹框按钮」同一组颜色资源（@color/dialog_btn_blue 确定=蓝、@color/dialog_btn_gray 取消/中性=灰），
    // 改设置按钮配色时这里自动跟着变。

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_reader);

        // 初始化滑动手势检测器（左/右/上/下滑动时打印日志）
        swipeGestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            private static final int SWIPE_THRESHOLD = 50;
            private static final int SWIPE_VELOCITY_THRESHOLD = 50;

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null) {
                    return false;
                }
                float diffX = e2.getX() - e1.getX();
                float diffY = e2.getY() - e1.getY();
                Log.d(TAG, "滑动距离：" + diffX + ", " + diffY);
                if (Math.abs(diffX) > Math.abs(diffY)) {
                    // 水平滑动
                    if (Math.abs(diffX) > SWIPE_THRESHOLD && Math.abs(velocityX) > SWIPE_VELOCITY_THRESHOLD) {
                        if (diffX > 0) {
                            Log.d(TAG, "滑动操作：向右滑动 (RIGHT)");
                        } else {
                            Log.d(TAG, "滑动操作：向左滑动 (LEFT)");
                        }
                    }
                } else {
                    // 垂直滑动
                    if (Math.abs(diffY) > SWIPE_THRESHOLD && Math.abs(velocityY) > SWIPE_VELOCITY_THRESHOLD) {
                        if (diffY > 0) {
                            Log.d(TAG, "滑动操作：向下滑动 (DOWN)");
                        } else {
                            Log.d(TAG, "滑动操作：向上滑动 (UP)");
                        }
                    }
                }
                return false;
            }
        });

        // 获取根布局容器
        mainContainer = findViewById(R.id.main_container);

        // 初始化完成后应用背景模式
        mainContainer.post(new Runnable() {
            @Override
            public void run() {
                applyBackgroundMode(isDarkMode);
            }
        });
        // 初始化视图
        comicImageView = findViewById(R.id.comic_image);
        comicTitleTextView = findViewById(R.id.comic_title);
        comicTitleSubTextView = findViewById(R.id.comic_title_sub);
        pageSeekBar = findViewById(R.id.page_seek_bar);
        topNavigation = findViewById(R.id.top_navigation);
        leftTouchArea = findViewById(R.id.left_touch_area);
        centerTouchArea = findViewById(R.id.center_touch_area);
        rightTouchArea = findViewById(R.id.right_touch_area);
        bottomMenu = findViewById(R.id.bottom_menu);
        pageInfoDisplay = findViewById(R.id.page_info_display);
        bottomPageInfoDisplay = findViewById(R.id.bottom_page_info_display);
        bottomMenuPageInfoTextView = findViewById(R.id.bottom_menu_page_info);
        bottomPageInfoText = findViewById(R.id.bottom_page_info_text);
        jumpFirstButton = findViewById(R.id.jump_first_button);
        jumpLastButton = findViewById(R.id.jump_last_button);
        pageModeClassicButton = findViewById(R.id.page_mode_classic_button);
        pageModeFullButton = findViewById(R.id.page_mode_full_button);
        pageModeLeftRightButton = findViewById(R.id.page_mode_leftright_button);
        helpOverlay = findViewById(R.id.help_overlay);
        gridHintOverlay = findViewById(R.id.grid_hint_overlay);
        doublePageLayout = findViewById(R.id.double_page_layout);
        comicImageLeftView = findViewById(R.id.comic_image_left);
        comicImageRightView = findViewById(R.id.comic_image_right);
        settingsMenu = findViewById(R.id.settings_menu);
        moreMenu = findViewById(R.id.more_menu);
        catalogButton = findViewById(R.id.catalog_button);
        themeButton = findViewById(R.id.theme_button);
        settingsButton = findViewById(R.id.settings_button);
        moreButton = findViewById(R.id.more_button);
        thumbnailButton = findViewById(R.id.thumbnail_fab);
        thumbnailButtonBottom = findViewById(R.id.thumbnail_fab_bottom);
        favoriteStarTop = findViewById(R.id.favorite_star);
        favoriteStarBottom = findViewById(R.id.favorite_star_bottom);
        View.OnClickListener favStarListener = v -> togglePageFavorite();
        if (favoriteStarTop != null) favoriteStarTop.setOnClickListener(favStarListener);
        if (favoriteStarBottom != null) favoriteStarBottom.setOnClickListener(favStarListener);
        // 顶部/底部页码行「图标 + 页码」整块均可点击打开缩略图（图标本身已有监听，
        // 这里把页码文字那一侧也接进来，点击整块 chip 都会触发 showThumbnailOverlay）
        View topPageInfoChip = findViewById(R.id.top_page_info_chip);
        View bottomPageInfoChip = findViewById(R.id.bottom_page_info_chip);
        View.OnClickListener openThumbListener = v -> showThumbnailOverlay();
        if (topPageInfoChip != null) topPageInfoChip.setOnClickListener(openThumbListener);
        if (bottomPageInfoChip != null) bottomPageInfoChip.setOnClickListener(openThumbListener);
        thumbnailOverlay = findViewById(R.id.thumbnail_overlay);
        thumbnailClose = findViewById(R.id.thumbnail_close);
        thumbnailRecycler = findViewById(R.id.thumbnail_recycler);
        thumbnailPanel = findViewById(R.id.thumbnail_panel);
        thumbnailScrollTrack = findViewById(R.id.thumbnail_scroll_track);
        thumbnailScrollThumb = findViewById(R.id.thumbnail_scroll_thumb);
        setupThumbnailScrollbar();
        thumbnailColScroll = findViewById(R.id.thumbnail_col_scroll);
        thumbCol3 = findViewById(R.id.thumb_col_3);
        thumbCol4 = findViewById(R.id.thumb_col_4);
        thumbCol5 = findViewById(R.id.thumb_col_5);
        thumbOrient = findViewById(R.id.thumb_orient);
        thumbName = findViewById(R.id.thumb_name);
        singlePageModeButton = findViewById(R.id.single_page_mode_button);
        doublePageModeButton = findViewById(R.id.double_page_mode_button);
        continuousModeButton = findViewById(R.id.continuous_mode_button);
        leftToRightButton = findViewById(R.id.left_to_right_button);
        rightToLeftButton = findViewById(R.id.right_to_left_button);
        rotateAutoButton = findViewById(R.id.rotate_auto_button);
        rotateOffButton = findViewById(R.id.rotate_off_button);
        rotateManualButton = findViewById(R.id.rotate_manual_button);
        statusBarButton = findViewById(R.id.status_bar_button);
        operationTipsButton = findViewById(R.id.operation_tips_button);
        bgColorButton = findViewById(R.id.bg_color_button);
        useHabitButton = findViewById(R.id.use_habit_button);
        deletePageButton = findViewById(R.id.delete_page_button);
        fileInfoButton = findViewById(R.id.file_info_button);
        // 统一更多菜单内各按钮左侧图标大小，避免「操作提示」图标比「背景颜色」偏大
        setLeftIconSize(operationTipsButton, 22);
        setLeftIconSize(bgColorButton, 22);
        setLeftIconSize(useHabitButton, 22);
        setLeftIconSize(deletePageButton, 22);
        setLeftIconSize(fileInfoButton, 22);
        pageNumberTopButton = findViewById(R.id.page_number_top_button);
        pageNumberBottomButton = findViewById(R.id.page_number_bottom_button);
        pageNumberOffButton = findViewById(R.id.page_number_off_button);
        displayModeVerticalButton = findViewById(R.id.display_mode_vertical_button);
        displayModeHorizontalButton = findViewById(R.id.display_mode_horizontal_button);
        flipCountOneButton = findViewById(R.id.flip_count_one_button);
        flipCountTwoButton = findViewById(R.id.flip_count_two_button);
        flipCountLayout = findViewById(R.id.flip_count_layout);
        displayModeLayout = findViewById(R.id.display_mode_layout);
        readingOrderLayout = findViewById(R.id.reading_order_layout);
        pageModeLayout = findViewById(R.id.page_mode_layout);
        brightnessSeekBar = findViewById(R.id.brightness_seek_bar);
        brightnessIndicator = findViewById(R.id.brightness_indicator);
        brightnessText = findViewById(R.id.brightness_text);
        brightnessProgressBar = findViewById(R.id.brightness_progress_bar);
        brightnessIcon = findViewById(R.id.brightness_icon);
        brightnessFollowSystemButton = findViewById(R.id.brightness_follow_system_button);
        ebookWebView = findViewById(R.id.ebook_webview);
        comicViewPager = findViewById(R.id.comic_view_pager);
        topOffsetSeekBar = findViewById(R.id.top_offset_seek_bar);
        topOffsetValue = findViewById(R.id.top_offset_value);

        // PDF 连续滚动阅读模式相关视图
        pdfScrollRecycler = findViewById(R.id.pdf_scroll_recycler);
        autoNextChapterButton = findViewById(R.id.auto_next_chapter_button);

        // 阅读对比悬浮窗（右上角）：图片漫画 / PDF 显示，电子书整体隐藏
        compareWindow = findViewById(R.id.compare_window);
        compareWindowImage = findViewById(R.id.compare_window_image);
        compareWindowEmptyIcon = findViewById(R.id.compare_window_empty_icon);
        compareWindowClose = findViewById(R.id.compare_window_close);
        compareStatusBar = findViewById(R.id.compare_status_bar);
        compareFullscreenButton = findViewById(R.id.compare_fullscreen_button);
        compareToggleButton = findViewById(R.id.compare_toggle_button);
        compareToggleButtonBottom = findViewById(R.id.compare_toggle_button_bottom);
        compareDragSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        // 同步比较（分屏同时看原漫画与对比漫画）：覆盖层 / 分割成两段的分割线 / 贴分割线中点的控制条
        syncCompareOverlay = findViewById(R.id.sync_compare_overlay);
        syncCompareOriginalPanel = findViewById(R.id.sync_compare_original_panel);
        syncCompareOriginalImage = findViewById(R.id.sync_compare_original_image);
        syncCompareComparePanel = findViewById(R.id.sync_compare_compare_panel);
        syncCompareCompareImage = findViewById(R.id.sync_compare_compare_image);
        syncCompareDivider = findViewById(R.id.sync_compare_divider);
        syncDividerLineA = findViewById(R.id.sync_compare_divider_line_a);
        syncDividerLineB = findViewById(R.id.sync_compare_divider_line_b);
        // 分屏页码标签（覆盖层直接子级，位置由 layoutSyncPageLabels 按横竖屏摆）
        syncPageLabelFirst = findViewById(R.id.sync_page_label_first);
        syncPageLabelSecond = findViewById(R.id.sync_page_label_second);
        syncCompareControls = findViewById(R.id.sync_compare_controls);
        syncSwapButton = findViewById(R.id.sync_swap_position_button);
        syncPagingButton = findViewById(R.id.sync_paging_toggle_button);
        syncFitModeButton = findViewById(R.id.sync_fit_mode_button);
        syncCompareToggleButton = findViewById(R.id.sync_compare_toggle_button);
        // 悬浮窗顶栏「全屏」→ 进分屏（等价原「同步比较」的进入逻辑）；
        // 控制条「上下交换/左右交换」→ 互换上下/左右；控制条「同步翻页」→ 开关
        if (compareFullscreenButton != null) {
            compareFullscreenButton.setOnClickListener(v -> enterSyncCompare());
        }
        if (syncSwapButton != null) {
            syncSwapButton.setOnClickListener(v -> {
                if (syncCompareEnabled) toggleSyncCompareSwapped();
            });
        }
        if (syncPagingButton != null) {
            syncPagingButton.setOnClickListener(v -> setSyncPagingEnabled(!syncPagingEnabled));
        }
        setupSyncCompareUi();

        // 初始化图片位置，将图片向上移动
        initializeImagePosition();

        // 根据屏幕方向设置设置菜单高度
        setSettingsMenuHeightByOrientation();

        // 设置PhotoView的缩放限制和监听器
        setupPhotoViewScaleSettings();

        // 设置帮助遮罩层点击事件，点击任意位置关闭
        helpOverlay.setOnClickListener(v -> hideHelpOverlay());

        // 获取传入的漫画路径
        String comicPath = getIntent().getStringExtra(EXTRA_COMIC_PATH);
        if (comicPath == null) {
            finish();
            return;
        }

        // 初始化存储
        comicStorage = new ComicStorage(this);

        // 预览宫格设置全局通用：从存储加载上次选择的列数/比例方向/是否显示名称（所有图片漫画共享）
        currentThumbColumns = comicStorage.loadThumbColumns();
        currentThumbVertical = comicStorage.loadThumbOrientation();
        currentThumbShowName = comicStorage.loadThumbShowName();

        // 旋转重建：先读回上次保存的「对比漫画 / 同步比较」状态，供 initReaderFromPath 的
        // applyCompareFeatureState 消费（此时 comic 还没创建，故只暂存字段）
        if (savedInstanceState != null) {
            restoredComparePath = savedInstanceState.getString(STATE_COMPARE_PATH);
            restoredSyncEnabled = savedInstanceState.getBoolean(STATE_SYNC_ENABLED, false);
            restoredSyncSplitRatio = savedInstanceState.getFloat(STATE_SYNC_SPLIT, 0.5f);
            restoredSyncSwapped = savedInstanceState.getBoolean(STATE_SYNC_SWAPPED, false);
            restoredSyncFitMode = savedInstanceState.getInt(STATE_SYNC_FIT_MODE, 0);
            restoredSyncPaging = savedInstanceState.getBoolean(STATE_SYNC_PAGING, true);
            restoredSyncAnchorMain = savedInstanceState.getInt(STATE_SYNC_ANCHOR_MAIN, -1);
            restoredSyncAnchorCompare = savedInstanceState.getInt(STATE_SYNC_ANCHOR_COMPARE, -1);
        }

        // ★压缩包漫画是重 IO：绝不在主线程同步解压整包。
        //   缓存已就绪时直接初始化；否则显示等待层，后台解压完成后回主线程继续。
        if (ZipComicExtractor.isZipComicFile(comicPath)
                && ZipComicExtractor.cachedDir(getApplicationContext(), comicPath) == null) {
            View zipOverlay = showZipExtractingOverlay();
            new Thread(() -> {
                File dir = ZipComicExtractor.extract(getApplicationContext(), comicPath);
                if (dir != null) {
                    ZipComicExtractor.prune(getApplicationContext());
                }
                final boolean ok = dir != null;
                runOnUiThread(() -> {
                    hideZipExtractingOverlay(zipOverlay);
                    if (isFinishing() || isDestroyed()) return;
                    if (!ok) {
                        FileUtils.makeText(this,
                                "压缩包解压失败，请确认是有效的 zip/cbz 图片漫画");
                        finish();
                        return;
                    }
                    initReaderFromPath(comicPath);
                });
            }, "zip-comic-extract").start();
        } else {
            initReaderFromPath(comicPath);
        }
    }

    /** 后台解压期间显示等待遮罩，避免主线程卡死或用户看到空白阅读器 */
    private View showZipExtractingOverlay() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xE6000000);
        overlay.setClickable(true);
        ProgressBar progress = new ProgressBar(this);
        FrameLayout.LayoutParams pbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pbLp.gravity = Gravity.CENTER;
        overlay.addView(progress, pbLp);
        TextView label = new TextView(this);
        label.setText("正在解压压缩包漫画…");
        label.setTextColor(Color.WHITE);
        label.setTextSize(15f);
        label.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams tvLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvLp.gravity = Gravity.CENTER;
        tvLp.topMargin = Math.round(36 * getResources().getDisplayMetrics().density);
        overlay.addView(label, tvLp);
        FrameLayout root = findViewById(android.R.id.content);
        if (root != null) root.addView(overlay);
        return overlay;
    }

    private void hideZipExtractingOverlay(View overlay) {
        if (overlay == null) return;
        ViewGroup parent = (overlay.getParent() instanceof ViewGroup)
                ? (ViewGroup) overlay.getParent() : null;
        if (parent != null) parent.removeView(overlay);
    }

    /** 创建 Comic 并完成阅读器初始化（调用方已保证 zip 在后台解压就绪） */
    private void initReaderFromPath(final String comicPath) {
        // 使用ComicStorage创建漫画对象，确保加载已保存的数据
        comic = comicStorage.createComicFromPath(comicPath, this);

        // 预览宫格仅图片漫画可用：页码行左侧显示半透明图标；PDF / 电子书隐藏
        // 顶部与底部页码行各一个图标，需同步显隐
        if (comic.isPdf() || comic.isEbook()) {
            thumbnailButton.setVisibility(View.GONE);
            thumbnailButtonBottom.setVisibility(View.GONE);
        } else {
            thumbnailButton.setVisibility(View.VISIBLE);
            thumbnailButtonBottom.setVisibility(View.VISIBLE);
        }
        // 页码行显示/隐藏对比窗按钮：绑事件（显隐由 applyCompareFeatureState 统一决定：电子书整体隐藏）
        setupCompareToggleButtons();

        // 初始化「阅读对比」：绑事件 + 对比窗默认收起（带 EXTRA_COMPARE_PATH 进来则直接进对比态且可见）
        setupCompareWindow();

        // 记录进入阅读器时所属的原始书架（续读/书架进入都会带上），供返回后定位
        sourceShelfId = getIntent().getStringExtra(EXTRA_SOURCE_SHELF_ID);
        comicStorage.saveReturnContext(sourceShelfId, comicPath);

        // 边界翻页提示：读取同书架（名称正序）漫画列表与开关状态
        siblingComicPaths = getIntent().getStringArrayListExtra(EXTRA_SIBLING_COMIC_PATHS);
        autoNextChapterEnabled = comicStorage.loadAutoNextChapter();
        setupAutoNextChapterSwitch();
        handHabit = comicStorage.loadHandHabit(); // 0=左手 / 1=右手

        Log.i(TAG, "ReaderActivity: 打开漫画 - 标题: " + comic.getTitle() +
                ", 收藏状态: " + comic.isFavorite() +
                ", 书架ID: " + comic.getShelfId() +
                ", 阅读进度: " + comic.getLastReadPage());

        // 检查是否首次打开应用，如果是则显示帮助遮罩层
        if (!comicStorage.isHelpShown()) {
            showHelpOverlay();
            // 标记帮助已显示
            comicStorage.setHelpShown(true);
        }

        // 加载上次阅读的页面
        // EPUB/MOBI 的 totalPages 在解析前为 0，需要延迟校验
        currentPageIndex = comicStorage.loadReadingProgress(comicPath);
        if (!comic.isEbook() && currentPageIndex >= comic.getTotalPages()) {
            currentPageIndex = 0;
        }
        // 若从「收藏列表」进入并指定了起始页，则跳转到该页（优先于续读进度）
        int startPage = getIntent().getIntExtra(EXTRA_START_PAGE, -1);
        if (startPage >= 0 && comic.getTotalPages() > 0 && startPage < comic.getTotalPages()) {
            currentPageIndex = startPage;
        }

        // 设置标题并启动跑马灯效果
        // 显示文件夹名称+文件名称格式
        updateTitleDisplay();

        // 设置进度条
        if (pageSeekBar != null) {
            Log.i(TAG, "ReaderActivity: 进度条初始化成功，设置监听器");

            // 添加进度条监听器
            pageSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    Log.i(TAG, "ReaderActivity: 进度条进度改变 - 进度: " + progress + ", fromUser: " + fromUser);
                    if (fromUser) {
                        Log.i(TAG, "ReaderActivity: 用户拖动进度条，跳转到页面: " + progress);
                        // 用户拖动时，延迟跳转，避免频繁加载
                        goToPage(progress);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                    Log.i(TAG, "ReaderActivity: 用户开始触摸进度条");
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    Log.i(TAG, "ReaderActivity: 用户停止触摸进度条");
                    // 不再自动隐藏导航栏，保持导航栏可见
                    // 移除了startHideNavigationTimer()调用
                    Log.i(TAG, "ReaderActivity: 导航栏将保持可见，不再自动隐藏");
                }
            });

            // 设置进度条属性
            pageSeekBar.setClickable(true);
            pageSeekBar.setFocusable(true);
            pageSeekBar.setFocusableInTouchMode(true);
            // 双页模式下最大值为 totalPages - 2（确保右页存在）
            int seekBarMax = isDoublePageMode ? Math.max(0, comic.getTotalPages() - 2) : comic.getTotalPages() - 1;
            pageSeekBar.setMax(seekBarMax);
            pageSeekBar.setProgress(currentPageIndex);
            Log.i(TAG, "ReaderActivity: 进度条属性设置完成 - 最大值: " + pageSeekBar.getMax() + ", 当前进度: " + pageSeekBar.getProgress());
        } else {
            Log.i(TAG, "ReaderActivity: 警告 - 进度条为null");
        }

        // 设置亮度 SeekBar 监听
        if (brightnessSeekBar != null) {
            brightnessSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        float brightness = Math.max(0.01f, progress / 100f);
                        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
                        lp.screenBrightness = brightness;
                        getWindow().setAttributes(lp);
                        showBrightnessIndicator(brightness);
                        // 用户手动调节亮度时，取消"跟随系统"选中状态
                        updateBrightnessFollowSystemButton();
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {}

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    float brightness = Math.max(0.01f, seekBar.getProgress() / 100f);
                    comicStorage.saveBrightnessValue(brightness);
                    hideBrightnessIndicatorDelayed();
                    updateBrightnessFollowSystemButton();
                }
            });
        }

        // 顶部位置 SeekBar 监听：拖动过程中实时预览（改的是内容视图的上内边距）
        if (topOffsetSeekBar != null) {
            topOffsetSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (fromUser) {
                        topOffsetDp = progress;
                        if (topOffsetValue != null) {
                            topOffsetValue.setText(topOffsetDp + "dp");
                        }
                        applyContentTopInset();
                        comicStorage.saveReaderTopOffsetDp(topOffsetDp);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {}

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }

        // 亮度-跟随系统按钮
        if (brightnessFollowSystemButton != null) {
            brightnessFollowSystemButton.setOnClickListener(v -> {
                // 设置为跟随系统（screenBrightness = -1）
                android.view.WindowManager.LayoutParams attrs = getWindow().getAttributes();
                attrs.screenBrightness = -1f;
                getWindow().setAttributes(attrs);
                // 保存 -1 表示跟随系统
                comicStorage.saveBrightnessValue(-1f);
                // 更新按钮状态
                updateBrightnessFollowSystemButton();
                // 显示提示
                FileUtils.makeText(ReaderActivity.this, "已设为跟随系统亮度");
            });
        }

        // 设置返回按钮
        ImageButton backButton = findViewById(R.id.back_button);
        backButton.setOnClickListener(v -> {
            v.setClickable(true); // 确保消费点击事件
            // ★停在末页直接返回 ＝ 这一本读完了：先按 100% 落盘（与「打开下一章」同一口径）。
            //   isAtBookEnd() 判「是否停在末页」（连续滚动看能不能再往下滚），途中返回不会命中。
            if (isAtBookEnd()) markCurrentComicFinished();
            // 保存阅读进度
            comicStorage.saveReadingProgress(comic.getPath(), progressToPersist());
            comicStorage.saveLastReadTime(comic.getPath(), System.currentTimeMillis());
            // 结束当前活动，返回书架页面
            finish();
        });
        // 确保按钮可点击
        backButton.setClickable(true);
        backButton.setFocusable(true);

        // 顶部导航栏返回按钮已在布局中定义并绑定

        // 设置触摸区域点击事件（保留但可能不会被触发，因为主要逻辑在dispatchTouchEvent中）
        leftTouchArea.setOnClickListener(v -> showPreviousPage());
        centerTouchArea.setOnClickListener(v -> toggleBottomMenu());
        rightTouchArea.setOnClickListener(v -> showNextPage());

        // 设置新的功能按钮点击事件
        catalogButton.setOnClickListener(v -> {
            v.setClickable(true);
            showJumpPageDialog(); // 目录按钮使用跳转页码功能
        });

        themeButton.setOnClickListener(v -> {
            v.setClickable(true);
            toggleDarkMode(); // 切换深色/浅色模式
        });

        settingsButton.setOnClickListener(v -> {
            v.setClickable(true);
            toggleSettingsMenu(); // 显示/隐藏设置菜单
        });

        moreButton.setOnClickListener(v -> {
            v.setClickable(true);
            toggleMoreMenu(); // 更多按钮显示更多菜单
        });

        // 预览宫格总览（仅图片漫画）：打开总览；点击背景关闭，点击面板内部不关闭
        thumbnailButton.setOnClickListener(v -> {
            v.setClickable(true);
            showThumbnailOverlay();
        });
        // 底部页码行的预览图标：与顶部图标同入口
        thumbnailButtonBottom.setOnClickListener(v -> {
            v.setClickable(true);
            showThumbnailOverlay();
        });
        thumbnailClose.setOnClickListener(v -> hideThumbnailOverlay());
        thumbnailOverlay.setOnClickListener(v -> hideThumbnailOverlay());
        thumbnailPanel.setOnClickListener(v -> { /* 点击面板内部不关闭总览 */ });
        // 预览一列 3/4/5 切换：改变列数并等比缩放格子高度
        thumbCol3.setOnClickListener(v -> setThumbColumns(3));
        thumbCol4.setOnClickListener(v -> setThumbColumns(4));
        thumbCol5.setOnClickListener(v -> setThumbColumns(5));
        thumbOrient.setOnClickListener(v -> toggleThumbOrientation());
        thumbName.setOnClickListener(v -> toggleThumbName());

        // 设置菜单中的按钮点击事件
        singlePageModeButton.setOnClickListener(v -> {
            v.setClickable(true);
            exitImageContinuousMode(); // 若处于 Webtoon 连续模式则先退出
            if (comic.isPdf() && pdfViewMode == 1) {
                setPdfViewMode(0); // 退出 PDF 连续滚动
            }
            setDoublePageMode(false);
            updateSettingsMenuButtons();
        });

        // 单页 / 多页 按钮：退出任意连续模式（图片 Webtoon 或 PDF 连续）后，再切换双页状态
        doublePageModeButton.setOnClickListener(v -> {
            v.setClickable(true);
            exitImageContinuousMode(); // 若处于 Webtoon 连续模式则先退出
            if (comic.isPdf() && pdfViewMode == 1) {
                setPdfViewMode(0); // 退出 PDF 连续滚动
            }
            setDoublePageMode(true);
            updateSettingsMenuButtons();
        });

        // 新增：连续（Webtoon）模式
        // - PDF：复用原有 pdfViewMode=1 连续滚动
        // - 图片漫画：进入 Webtoon 竖向连续滚动
        // - 电子书：提示不支持
        continuousModeButton.setOnClickListener(v -> {
            v.setClickable(true);
            if (comic.isEbook()) {
                FileUtils.makeText(ReaderActivity.this, "EPUB/MOBI 电子书格式不支持连续模式");
                return;
            }
            if (comic.isPdf()) {
                setPdfViewMode(1);
            } else {
                enterImageContinuousMode();
            }
            updateSettingsMenuButtons();
        });

        leftToRightButton.setOnClickListener(v -> {
            v.setClickable(true);
            setPageOrder(true);
            updateSettingsMenuButtons();
        });

        rightToLeftButton.setOnClickListener(v -> {
            v.setClickable(true);
            setPageOrder(false);
            updateSettingsMenuButtons();
        });

        rotateAutoButton.setOnClickListener(v -> {
            v.setClickable(true);
            setRotateMode(ComicStorage.ROTATE_MODE_AUTO);
        });
        rotateOffButton.setOnClickListener(v -> {
            v.setClickable(true);
            setRotateMode(ComicStorage.ROTATE_MODE_OFF);
        });
        // 「手动」不是切档位，而是「现在就转 90°」，所以单独走 rotateManually()
        rotateManualButton.setOnClickListener(v -> {
            v.setClickable(true);
            rotateManually();
        });

        statusBarButton.setOnClickListener(v -> {
            v.setClickable(true);
            toggleStatusBarVisible();
        });

        pageModeClassicButton.setOnClickListener(v -> {
            v.setClickable(true);
            setPageMode(0);
            updateSettingsMenuButtons();
        });

        pageModeFullButton.setOnClickListener(v -> {
            v.setClickable(true);
            setPageMode(1);
            updateSettingsMenuButtons();
        });

        pageModeLeftRightButton.setOnClickListener(v -> {
            v.setClickable(true);
            setPageMode(2);
            updateSettingsMenuButtons();
        });

        pageNumberTopButton.setOnClickListener(v -> {
            v.setClickable(true);
            setPageNumberPosition(0);
            updateSettingsMenuButtons();
        });
        pageNumberBottomButton.setOnClickListener(v -> {
            v.setClickable(true);
            setPageNumberPosition(1);
            updateSettingsMenuButtons();
        });
        pageNumberOffButton.setOnClickListener(v -> {
            v.setClickable(true);
            setPageNumberPosition(2);
            updateSettingsMenuButtons();
        });

        operationTipsButton.setOnClickListener(v -> {
            v.setClickable(true);
            hideMoreMenu();
            showHelpOverlay(); // 操作提示按钮显示操作提示
        });
        bgColorButton.setOnClickListener(v -> {
            v.setClickable(true);
            hideMoreMenu();
            openColorPicker(); // 打开背景颜色调色盘（与主页一致）
        });
        useHabitButton.setOnClickListener(v -> {
            v.setClickable(true);
            hideMoreMenu();
            showHandHabitDialog(); // 选择左手/右手使用习惯
        });
        deletePageButton.setOnClickListener(v -> {
            v.setClickable(true);
            hideMoreMenu();
            confirmDeleteCurrentPage(); // 删除当前阅读的这一页（二次确认后从本地文件删除）
        });
        fileInfoButton.setOnClickListener(v -> {
            v.setClickable(true);
            hideMoreMenu();
            showFileInfo(); // 文件信息：目录名称 / 总页数 / 所在目录位置 + 用其他应用打开
        });
        displayModeVerticalButton.setOnClickListener(v -> {
            v.setClickable(true);
            setDisplayMode(0);
            updateSettingsMenuButtons();
        });
        displayModeHorizontalButton.setOnClickListener(v -> {
            v.setClickable(true);
            setDisplayMode(1);
            updateSettingsMenuButtons();
        });
        flipCountOneButton.setOnClickListener(v -> {
            v.setClickable(true);
            setDoublePageFlipCount(0);
        });
        flipCountTwoButton.setOnClickListener(v -> {
            v.setClickable(true);
            setDoublePageFlipCount(1);
        });
        // ★底栏这两个按钮的**左右摆位**由「使用习惯」决定（见 applyHandHabitButtons）：
        //   左手（默认）→ 左 = 下一页、右 = 上一页；右手 → 左 = 上一页、右 = 下一页。
        // 翻页动作本身仍复用与左右点击区（leftTouchArea/rightTouchArea）、音量键、手势翻页
        // **同一套**入口，保证任何阅读模式（单页/双页/PDF/电子书）下的翻页与边界提示
        // （已到首/末页 → 询问上下章）完全一致。
        // 注：连续滚动模式（PDF 连续 / Webtoon）下这两处与左右点击区一样不翻页 —— 该模式设计上只允许上下滑动。
        applyHandHabitButtons();



        // 底部菜单默认隐藏
        bottomMenu.setVisibility(View.GONE);

        // 加载保存的设置
        isDarkMode = comicStorage.loadDarkModeSetting();
        rotateMode = comicStorage.loadReaderRotateMode();
        // 系统状态栏显隐（仅阅读画面生效）：必须在下方 setupImmersiveMode() 之前加载
        statusBarVisible = comicStorage.loadReaderStatusBarVisible();
        // 顶部位置补偿（dp）：在下方内容视图初始化后立即应用
        topOffsetDp = comicStorage.loadReaderTopOffsetDp();
        // EPUB/MOBI 不支持双页模式，强制单页
        isDoublePageMode = comic.isEbook() ? false : comicStorage.loadReadingMode();
        pageMode = comicStorage.loadPageMode();
        isLeftToRightOrder = !comicStorage.loadReadingOrder(displayMode);
        pageNumberPosition = comicStorage.loadPageNumberPosition();
        displayMode = comicStorage.loadDisplayMode(); // 加载显示模式设置
        doublePageFlipCount = comicStorage.loadDoublePageFlipCount(); // 加载双页翻页数量设置
        // PDF 专属：连续滚动阅读模式（仅 PDF 生效，EPUB/图片漫画忽略）
        pdfViewMode = comic.isPdf() ? comicStorage.loadPdfViewMode() : 0;
        // 图片漫画专属：Webtoon 连续滚动模式（仅图片漫画生效，PDF 用 pdfViewMode，电子书不支持）
        isImageContinuousMode = (!comic.isPdf() && !comic.isEbook()) ? comicStorage.loadImageContinuousMode() : false;
        // 根据加载的显示模式初始化阅读顺序按钮文案
        updateReadingOrderButtonTexts();

        // 初始化亮度：从存储读取并应用
        float savedBrightness = comicStorage.loadBrightnessValue();
        android.view.WindowManager.LayoutParams attrs = getWindow().getAttributes();
        if (savedBrightness > 0f) {
            attrs.screenBrightness = savedBrightness;
            getWindow().setAttributes(attrs);
            if (brightnessSeekBar != null) {
                brightnessSeekBar.setProgress(Math.round(savedBrightness * 100));
            }
        } else {
            // 跟随系统：显式设置 screenBrightness = -1
            attrs.screenBrightness = -1f;
            getWindow().setAttributes(attrs);
            // seekbar 显示当前系统亮度（近似值）
            float sysBrightness = attrs.screenBrightness;
            if (sysBrightness < 0) sysBrightness = 0.5f;
            if (brightnessSeekBar != null) {
                brightnessSeekBar.setProgress(Math.round(sysBrightness * 100));
            }
        }
        // 更新跟随系统按钮状态
        updateBrightnessFollowSystemButton();

        // 应用顶部位置补偿（同步滑块与读数，立即生效）
        if (topOffsetSeekBar != null) {
            topOffsetSeekBar.setProgress(topOffsetDp);
        }
        if (topOffsetValue != null) {
            topOffsetValue.setText(topOffsetDp + "dp");
        }
        applyContentTopInset();

        // 应用初始设置
        applyBackgroundMode(isDarkMode);
        updateThemeButtonText();

        // 应用显示模式设置
        applyDisplayModeSettings();

        // 应用阅读模式设置
        if (isDoublePageMode) {
            comicImageView.setVisibility(View.GONE);
            doublePageLayout.setVisibility(View.VISIBLE);
        } else {
            comicImageView.setVisibility(View.VISIBLE);
            doublePageLayout.setVisibility(View.GONE);
        }
        
        // 应用显示模式设置
        if (displayMode == 0) {
            // 左右模式
            doublePageLayout.setOrientation(LinearLayout.HORIZONTAL);
        } else {
            // 上下模式
            doublePageLayout.setOrientation(LinearLayout.VERTICAL);
        }

        // 应用页码显示设置
        applyPageNumberPosition();
        // 页码行确定显隐后立即填充文字，避免「图标显示但页码空白」（预览图标位于页码行内）
        updatePageInfo();

        updateSettingsMenuButtons();

        // 初始加载第一页（在所有设置应用之后）
        if (comic.isPdf()) {
            loadPdfFile();
        } else if (comic.isEbook()) {
            loadEbookFile();
        } else {
            if (isImageContinuousMode) {
                // 图片漫画：直接进入 Webtoon 连续滚动模式（复用 pdfScrollRecycler 竖向容器）
                enterContinuousScrollMode();
            } else {
                // 初始化 ViewPager2（单页模式滑动翻页）
                setupViewPager2();
                loadCurrentPage();

                // 预加载前几页图片
                for (int i = 1; i < Math.min(3, comic.getTotalPages()); i++) {
                    preloadImage(comic.getImagePaths().get(i));
                }
            }
        }


        // 确保进度条正确显示
        updateProgressBar();

        // 初始隐藏底部手势提示线，提供沉浸式体验
        setupImmersiveMode();

        // 对比悬浮窗上边距按「状态栏 + 操作栏」实际高度纠正（作业在设置加载之后，此处才准确）
        updateCompareWindowTopMargin();
        // 同步比较控制条：显隐/位置同样等设置加载完之后才准确
        updateSyncControlsVisibility();
        updateSyncControlsPosition();

        // 首先应用屏幕方向设置，确保启动时就锁定竖屏
        applyRotateSetting();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 重新声明沉浸式状态（状态栏常驻可见、底部系统导航栏隐藏）。
        // 内容已 edge-to-edge、与系统栏 inset 解耦，这里只做幂等声明，不会引起主体重排。
        setupImmersiveMode();
        // 使用习惯：每次回到前台（弹框关闭、从后台切回、从其它页面返回）都以 SP 为准重应用一次，
        // 保证底栏左右摆位与设置永远一致（幂等，不重建视图）
        applyHandHabitButtons();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // 焦点恢复（弹窗/权限框关闭、从后台返回等）后再次声明，
        // 防止系统栏可见性被系统改动后滞留在异常状态
        if (hasFocus) setupImmersiveMode();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // zip 后台解压未完成时 comic 尚未创建，此时直接返回，避免空指针
        if (comic == null || comicStorage == null) return;
        // ★停在末页就算读完：切后台 / 上划退出（从最近任务划掉）都不会走返回键，
        //   但一定会先回调 onPause，这里补上这道判定（返回键 / 末页弹框「打开下一章」两条路径已标过）。
        //   必须在取 progressToPersist() 之前标记，否则本轮写出去的还是末屏页码（9x%）。
        if (!currentComicFinished && isAtBookEnd()) markCurrentComicFinished();
        // ★落盘用 progressToPersist()：本轮已判定「读完」时必须写 totalPages - 1。
        //   跳下一章时 onPause 紧接着 finish() 执行，若仍按 currentPageIndex 写，
        //   会把刚才标好的 100% 又冲回 9x%（双页 / 连续滚动的末屏本来就到不了 total-1）。
        final int progressToSave = progressToPersist();
        // 保存阅读进度
        comicStorage.saveReadingProgress(comic.getPath(), progressToSave);
        // 保存最后阅读时间
        long currentTime = System.currentTimeMillis();
        comicStorage.saveLastReadTime(comic.getPath(), currentTime);
        Log.i(TAG, "ReaderActivity: 保存阅读进度 - 路径: " + comic.getPath() + ", 页码: " + progressToSave + ", 时间: " + currentTime);

        // 同时更新Comic对象中的数据，但保留原有的收藏状态和书架信息
        boolean originalFavoriteStatus = comic.isFavorite();
        String originalShelfId = comic.getShelfId();

        comic.setLastReadPage(progressToSave);
        comic.setLastReadTime(currentTime);

        // 确保收藏状态和书架信息不变
        comic.setFavorite(originalFavoriteStatus);
        comic.setShelfId(originalShelfId);

        comicStorage.saveComic(comic);
        Log.i(TAG, "ReaderActivity: 保存漫画信息 - 标题: " + comic.getTitle() +
                ", 收藏状态: " + originalFavoriteStatus +
                ", 书架ID: " + originalShelfId +
                ", 阅读进度: " + progressToSave +
                ", 最后阅读时间: " + currentTime);

        // 停止自动隐藏导航栏
        hideNavigationHandler.removeCallbacks(hideNavigationRunnable);
    }

    /**
     * 旋转 / 系统回收前保存「对比漫画 + 同步比较」状态。
     * <p>Manifest 未声明 configChanges，旋转会重建 Activity：只有落进 Bundle，
     * 重建后 applyCompareFeatureState 才能把对比态与同步比较原样恢复回来。</p>
     */
    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (comic == null) return;
        if (compareComicPath != null && !compareComicPath.isEmpty()) {
            outState.putString(STATE_COMPARE_PATH, compareComicPath);
        }
        outState.putBoolean(STATE_SYNC_ENABLED, syncCompareEnabled);
        outState.putFloat(STATE_SYNC_SPLIT, syncSplitRatio);
        outState.putBoolean(STATE_SYNC_SWAPPED, syncCompareSwapped);
        outState.putInt(STATE_SYNC_FIT_MODE, syncFitMode);
        outState.putBoolean(STATE_SYNC_PAGING, syncPagingEnabled);
        // 「同步翻页」的页码差靠这两个锚点转生：转屏后 syncComparePageIndex 会复位成 -1，
        // 锚点不落盘就只能按当前页重新定锚 → 页码差被抹平
        outState.putInt(STATE_SYNC_ANCHOR_MAIN, syncPagingAnchorMain);
        outState.putInt(STATE_SYNC_ANCHOR_COMPARE, syncPagingAnchorCompare);
    }

    private void loadCurrentPage() {
        // 单页模式：图片漫画使用 ViewPager2，页面加载由 Adapter 处理，直接返回
        // PDF 需要手动调用 renderPdfPage，不能提前返回
        if (!isDoublePageMode && !comic.isEbook() && !comic.isPdf() && readerPagerAdapter != null) {
            return;
        }

        if (comic.isPdf()) {
            if (isDoublePageMode) {
                renderPdfDoublePage(currentPageIndex);
            } else {
                renderPdfPage(currentPageIndex);
            }
            return;
        }

        if (isDoublePageMode) {
            loadDoublePage();
        } else {
            if (currentPageIndex >= 0 && currentPageIndex < comic.getTotalPages()) {
                String imagePath = comic.getImagePaths().get(currentPageIndex);

                // 使用Glide加载图片：按屏幕宽度上限解码（约2x屏幕，兼顾缩放清晰度与内存）
                Glide.with(this)
                        .load(imagePath)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .override((int) (getResources().getDisplayMetrics().widthPixels * 2f), Target.SIZE_ORIGINAL)
                        .into(comicImageView);

                // 重置缩放状态（切换页面时应该重置缩放）
                resetZoom();

                // 预加载前后各一页
                if (currentPageIndex > 0) {
                    preloadImage(comic.getImagePaths().get(currentPageIndex - 1));
                }
                if (currentPageIndex + 1 < comic.getTotalPages()) {
                    preloadImage(comic.getImagePaths().get(currentPageIndex + 1));
                }
            }
        }

        // 更新页面信息
        updatePageInfo();

        // 更新进度条
        updateProgressBar();

        // 更新标题显示（文件夹名称+文件名称）
        updateTitleDisplay();

        // 确保应用正确的背景模式
        applyBackgroundMode(isDarkMode);
    }

    private void loadPdfFile() {
        // 根据双页模式设置视图可见性
        if (isDoublePageMode) {
            comicImageView.setVisibility(View.GONE);
            doublePageLayout.setVisibility(View.VISIBLE);
        } else {
            comicImageView.setVisibility(View.VISIBLE);
            doublePageLayout.setVisibility(View.GONE);
        }

        try {
            String pdfPath = comic.getImagePaths().get(0);
            Log.i(TAG, "ReaderActivity: 加载PDF文件: " + pdfPath);

            File pdfFile = new File(pdfPath);

            if (!pdfFile.exists() || !pdfFile.isFile()) {
                throw new Exception("PDF文件不存在或不是有效文件");
            }

            // 打开PDF文件
            ParcelFileDescriptor fileDescriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);

            // 创建PdfRenderer
            pdfRenderer = new PdfRenderer(fileDescriptor);

            // 设置总页数
            int totalPages = pdfRenderer.getPageCount();
            comic.setTotalPages(totalPages);

            // 双页模式：确保 currentPageIndex 在有效范围内（左侧页存在即可，右侧可以空白）
            if (isDoublePageMode) {
                if (currentPageIndex >= totalPages) {
                    currentPageIndex = Math.max(0, totalPages - 1);
                }
                // 不再强制 currentPageIndex 为偶数
            }

            // 立即设置进度条的最大值和当前进度
            if (pageSeekBar != null) {
            // 双页模式下最大值为 totalPages - 2（确保右页存在）
            int seekBarMax2 = isDoublePageMode ? Math.max(0, totalPages - 2) : totalPages - 1;
            pageSeekBar.setMax(seekBarMax2);
            pageSeekBar.setProgress(currentPageIndex);
            pageSeekBar.invalidate(); // 强制刷新
            }

            // 加载当前页面（根据单页/双页模式自动选择）
            if (pdfViewMode == 1) {
                // 连续滚动阅读模式：初始化竖向长卷轴，跳到当前进度页（顶部对齐）
                enterContinuousScrollMode();
            } else {
                loadCurrentPage();
            }

            // 显示成功消息
            FileUtils.makeText(this, "PDF文件加载成功，共" + totalPages + "页");

        } catch (Exception e) {
            Log.e(TAG, "PDF加载错误", e);

            // 显示错误信息（使用随昼夜切换的 Material 主题，日间白底黑字）
            MaterialAlertDialogBuilder builder = MaterialDialogs.builder(this, isDarkMode);
            builder.setTitle("错误");
            builder.setMessage("无法加载PDF文件：" + e.getMessage() + "\n\n请确保文件存在且格式正确。");
            builder.setPositiveButton("确定", (dialog, which) -> finish());
            builder.show();
        }
    }

    // ===================== 连续滚动阅读模式（PDF 连续 / 图片 Webtoon 共用） =====================

    /**
     * 进入连续滚动阅读模式：整份内容竖向拼接为长卷轴，仅上下滑动浏览。
     * - PDF：原有连续滚动（PdfContinuousAdapter，串行渲染 + 缩放/平移）。
     * - 图片漫画：Webtoon 竖向连续滚动（WebtoonContinuousAdapter，Glide 加载原图）。
     * 二者复用同一竖向 RecyclerView 容器与手势/进度条逻辑，互不污染。
     * 点击/横滑不翻页，跳转页面时目标页置顶。
     */
    private void enterContinuousScrollMode() {
        if (isFinishing() || isDestroyed()) return;
        // 连续滚动模式下主视图被 RecyclerView 接管、无法分屏：进入前先退出同步比较
        if (syncCompareEnabled) exitSyncCompare();
        isContinuousScrollMode = true;
        pdfZoomScale = 1.0f; // 进入连续模式统一从基准倍数(1.0)开始，避免带入其它模式残留缩放
        pdfPanOffset = 0f;

        // 隐藏其它阅读视图
        comicImageView.setVisibility(View.GONE);
        doublePageLayout.setVisibility(View.GONE);
        if (comicViewPager != null) comicViewPager.setVisibility(View.GONE);
        ebookWebView.setVisibility(View.GONE);
        pdfScrollRecycler.setVisibility(View.VISIBLE);

        // 连续模式：进度条按"每页=一项"映射（不受双页模式影响）
        if (pageSeekBar != null) {
            pageSeekBar.setMax(Math.max(0, comic.getTotalPages() - 1));
            pageSeekBar.setProgress(currentPageIndex);
        }

        int screenWidth = getResources().getDisplayMetrics().widthPixels;

        pdfScrollLayoutManager = new LinearLayoutManager(this, LinearLayoutManager.VERTICAL, false);
        pdfScrollRecycler.setLayoutManager(pdfScrollLayoutManager);
        // 关闭裁剪：放大后 ImageView 宽于 RecyclerView 时，整体平移才能露出右侧页面。
        // 必须同时关闭整条父链的 clipChildren，否则祖先 ViewGroup（如 main_container RelativeLayout）
        // 会把超出屏幕宽度的内容裁掉，表现为右侧大面积黑色。
        pdfScrollRecycler.setClipChildren(false);
        pdfScrollRecycler.setClipToPadding(false);
        disableClippingOnAncestors(pdfScrollRecycler);
        // 每次进入前清空旧监听器，避免重复叠加
        pdfScrollRecycler.clearOnScrollListeners();

        // 滚动联动页码与进度条（消除"翻页感"，页码随滚动连续变化）
        pdfScrollRecycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
                if (pdfScrollLayoutManager == null) return;
                int first = pdfScrollLayoutManager.findFirstVisibleItemPosition();
                if (first >= 0 && first != currentPageIndex) {
                    currentPageIndex = first;
                    if (pageSeekBar != null) pageSeekBar.setProgress(first);
                    updatePageInfo();
                    // 图片 Webtoon 模式实时保存进度（PDF 由其它路径处理，行为保持原样）
                    if (!comic.isPdf()) {
                        comicStorage.saveReadingProgress(comic.getPath(), first);
                    }
                }
            }
        });

        if (comic.isPdf()) {
            // ===== 原有 PDF 连续滚动：串行渲染 + 统一缩放/横向平移 =====
            // 单线程串行渲染（PdfRenderer 非线程安全）
            if (pdfRenderExecutor == null || pdfRenderExecutor.isShutdown()) {
                pdfRenderExecutor = Executors.newSingleThreadExecutor();
            }

            // 复用 LRU 缓存（不存在则创建）
            // 注意：此处【不】在 entryRemoved 中 recycle。连续滚动/双页模式下缓存的 Bitmap
            // 与 ImageView 正在显示的 Bitmap 是同一对象，若淘汰时回收会导致
            // "使用已回收 Bitmap"崩溃。onViewRecycled 也只释放 ImageView 引用、不 recycle
            // （recycle 会让缓存里留下已回收位图，trimToSize 时 sizeOf 返回 0 不一致而崩溃）。
            // 故所有 put/get 必须 synchronized(pdfPageCache) 串行化（LruCache 非线程安全），
            // 内存回收交由 LruCache 自然淘汰 + GC 处理。
            if (pdfPageCache == null) {
                int cacheSize = (int) (Runtime.getRuntime().maxMemory() / 16);
                pdfPageCache = new android.util.LruCache<Integer, Bitmap>(cacheSize) {
                    @Override
                    protected int sizeOf(Integer key, Bitmap bitmap) {
                        return bitmap.getAllocationByteCount();
                    }
                };
            }

            pdfAdapter = new PdfContinuousAdapter(pdfRenderer, comic.getTotalPages(), screenWidth, pdfZoomScale);
            pdfScrollRecycler.setAdapter(pdfAdapter);
            // 预读所有页面宽高比（不渲染，便宜），让每个条目立即拿到真实高度，RecyclerView 立即可滚动
            pdfAdapter.preloadRatios();
        } else {
            // ===== 图片漫画 Webtoon 连续滚动：Glide 加载原图，复用同一套双指缩放/平移监听 =====
            if (webtoonAdapter != null) webtoonAdapter.release();
            webtoonAdapter = new WebtoonContinuousAdapter(comic.getImagePaths(), screenWidth);
            pdfScrollRecycler.setAdapter(webtoonAdapter);
            // 后台预读每张图宽高比 → 固定条目高度，消除快速滚动时的重布局闪烁
            webtoonAdapter.preloadHeights();
        }

        // ===== 双指缩放 + 平移：PDF 连续 与 图片 Webtoon 共用同一套手势（不改变"只能上下滚动"的交互） =====
        pdfScaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float newScale = pdfZoomScale * detector.getScaleFactor();
                newScale = Math.max(MIN_READER_SCALE, Math.min(newScale, PDF_MAX_ZOOM));
                if (Math.abs(newScale - pdfZoomScale) > 0.01f) {
                    pdfZoomScale = newScale;
                    // 捏合过程中只做轻量 reflow（图片用已加载位图缩放预览，PDF 复用缓存位图），避免每帧重渲染
                    reflowContinuousZoomLight();
                }
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                // 缩放手势结束后再按新尺寸精确重载，保证清晰度
                applyContinuousZoom();
            }
        });
        // 触摸：双指缩放；单指时纵向交给 RecyclerView 滚动，放大后横向拖动则整体平移
        pdfPanOffset = 0f;
        pdfScrollRecycler.setTranslationX(0f);
        pdfScrollRecycler.setOnTouchListener((v, event) -> {
            // 双指：交给缩放识别器，消费事件避免滚动/平移
            if (event.getPointerCount() >= 2) {
                pdfScaleDetector.onTouchEvent(event);
                return true;
            }
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int pageW = (int) (screenW * pdfZoomScale);
            boolean canPan = pageW > screenW + 2; // 页面宽于屏幕才需要横向平移
            switch (event.getAction() & MotionEvent.ACTION_MASK) {
                case MotionEvent.ACTION_DOWN:
                    pdfPanStartX = event.getX();
                    pdfPanStartY = event.getY();
                    pdfPanLastX = event.getX();
                    pdfPanMode = false;
                    break;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getX() - pdfPanLastX;
                    float totalDx = event.getX() - pdfPanStartX;
                    float totalDy = event.getY() - pdfPanStartY;
                    if (!pdfPanMode && canPan
                            && Math.abs(totalDx) > Math.abs(totalDy)
                            && Math.abs(totalDx) > PDF_PAN_SLOP) {
                        pdfPanMode = true;
                    }
                    if (pdfPanMode) {
                        pdfPanOffset += dx;
                        float min = screenW - pageW;
                        if (pdfPanOffset > 0) pdfPanOffset = 0;
                        if (pdfPanOffset < min) pdfPanOffset = min;
                        pdfScrollRecycler.setTranslationX(pdfPanOffset);
                        pdfPanLastX = event.getX();
                        return true; // 消费横向拖动，避免 RecyclerView 误判为纵向滚动
                    }
                    pdfPanLastX = event.getX();
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    pdfPanMode = false;
                    break;
            }
            return false; // 纵向滑动交给 RecyclerView 处理
        });

        // 跳到当前进度页（顶部对齐）
        pdfScrollLayoutManager.scrollToPositionWithOffset(currentPageIndex, 0);
        updatePageInfo();
        updateProgressBar();
    }

    /** 退出连续滚动模式，清理资源（不关闭 pdfRenderer，由 Activity 统一管理） */
    private void exitContinuousScrollMode() {
        isContinuousScrollMode = false;
        if (pdfScrollRecycler != null) {
            pdfScrollRecycler.setVisibility(View.GONE);
            pdfScrollRecycler.setTranslationX(0f);
            pdfScrollRecycler.setOnTouchListener(null);
            // 恢复父链裁剪（仅影响连续模式期间关闭的，其他子 View 不受影响）
            restoreClippingOnAncestors(pdfScrollRecycler);
        }
        if (pdfAdapter != null) {
            pdfAdapter.release();
            pdfAdapter = null;
        }
        if (webtoonAdapter != null) {
            webtoonAdapter.release();
            webtoonAdapter = null;
        }
        pdfRenderExecutor = null; // release() 已 shutdown
        pdfScaleDetector = null;
        // 清除连续模式产生的全宽位图，避免污染分页模式缓存
        if (pdfPageCache != null) pdfPageCache.evictAll();
    }

    /** 当前是否处于连续滚动模式（PDF 连续滚动 或 图片 Webtoon 连续滚动） */
    private boolean isContinuousMode() {
        return pdfViewMode == 1 || isImageContinuousMode;
    }

    /** 图片漫画：进入 Webtoon 连续滚动模式（复用连续滚动容器与手势/进度条逻辑） */
    private void enterImageContinuousMode() {
        if (comic.isPdf() || comic.isEbook()) return;
        isImageContinuousMode = true;
        comicStorage.saveImageContinuousMode(true);
        enterContinuousScrollMode();
    }

    /** 图片漫画：退出 Webtoon 连续滚动模式，恢复分页（单页/双页） */
    private void exitImageContinuousMode() {
        if (!isImageContinuousMode) return;
        isImageContinuousMode = false;
        comicStorage.saveImageContinuousMode(false);
        exitContinuousScrollMode();
        // 若此前未初始化 ViewPager2（如启动即进入连续模式），先补全适配器与视图
        if (readerPagerAdapter == null) {
            setupViewPager2();
        } else {
            // 恢复分页视图可见性（按当前双页开关）
            if (isDoublePageMode) {
                comicImageView.setVisibility(View.GONE);
                doublePageLayout.setVisibility(View.VISIBLE);
                if (comicViewPager != null) comicViewPager.setVisibility(View.GONE);
            } else {
                comicImageView.setVisibility(View.GONE);
                doublePageLayout.setVisibility(View.GONE);
                if (comicViewPager != null) comicViewPager.setVisibility(View.VISIBLE);
            }
        }
        if (!isDoublePageMode && comicViewPager != null && readerPagerAdapter != null) {
            comicViewPager.setCurrentItem(currentPageIndex, false);
        }
        loadCurrentPage();
        updateProgressBar();
    }

    /**
     * 从给定 View 向上遍历整条父链，逐层关闭 clipChildren。
     * 放大时 RecyclerView 内部 ImageView 宽于屏幕 + translationX 平移，
     * 若任一祖先 ViewGroup 裁剪子 View，右侧内容就会变黑。
     * 仅在 enterContinuousScrollMode() 中调用，退出时用 restoreClippingOnAncestors 恢复。
     */
    private void disableClippingOnAncestors(View view) {
        ViewParent parent = view.getParent();
        while (parent instanceof ViewGroup) {
            ((ViewGroup) parent).setClipChildren(false);
            parent = parent.getParent();
        }
    }

    /** 恢复父链 clipChildren 为默认值 true（与 disableClippingOnAncestors 配对） */
    private void restoreClippingOnAncestors(View view) {
        ViewParent parent = view.getParent();
        while (parent instanceof ViewGroup) {
            ((ViewGroup) parent).setClipChildren(true);
            parent = parent.getParent();
        }
    }

    /** 设置 PDF 视图模式：0=分页阅读，1=连续滚动阅读 */
    private void setPdfViewMode(int mode) {
        if (!comic.isPdf()) return;
        if (pdfViewMode == mode) {
            // 已是该模式：连续模式确保重新排版（如缩放后重进）
            if (mode == 1) enterContinuousScrollMode();
            return;
        }
        pdfViewMode = mode;
        comicStorage.savePdfViewMode(mode);

        if (mode == 1) {
            enterContinuousScrollMode();
        } else {
            exitContinuousScrollMode();
            loadCurrentPage();
            // 恢复分页模式的进度条最大值（双页模式需 -2 以确保右页存在）
            if (pageSeekBar != null) {
                int seekMax = isDoublePageMode ? Math.max(0, comic.getTotalPages() - 2)
                                               : comic.getTotalPages() - 1;
                pageSeekBar.setMax(seekMax);
                pageSeekBar.setProgress(currentPageIndex);
            }
            updateProgressBar();
            updatePageInfo();
        }
    }

    /** 缩放过程中的轻量 reflow：仅调整可见项显示宽度与高度并整体平移，复用已缓存位图（FIT_CENTER 缩放），不触发重渲染 */
    private void reflowContinuousZoomLight() {
        if (isImageContinuousMode && webtoonAdapter != null) {
            // 图片 Webtoon：直接调整可见 ImageView 宽度（已有位图会被 ImageView 按新宽度缩放预览），高度保持原比例
            webtoonAdapter.setZoom(pdfZoomScale);
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int dw = (int) (screenW * pdfZoomScale);
            if (pdfScrollRecycler != null) {
                for (int i = 0; i < pdfScrollRecycler.getChildCount(); i++) {
                    View child = pdfScrollRecycler.getChildAt(i);
                    if (child instanceof ImageView) {
                        RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) child.getLayoutParams();
                        if (lp != null && (lp.width != dw)) {
                            lp.width = dw;
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                            child.setLayoutParams(lp);
                        }
                    }
                }
            }
            // 重新居中横向平移：放大(页宽>屏)与缩小(页宽<屏)都左右居中
            pdfPanOffset = (screenW - dw) / 2f;
            if (pdfScrollRecycler != null) pdfScrollRecycler.setTranslationX(pdfPanOffset);
            return;
        }
        if (pdfAdapter != null) pdfAdapter.setZoom(pdfZoomScale);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int dw = (int) (screenW * pdfZoomScale);
        if (pdfScrollRecycler != null) {
            for (int i = 0; i < pdfScrollRecycler.getChildCount(); i++) {
                View child = pdfScrollRecycler.getChildAt(i);
                if (child instanceof ImageView) {
                    int pos = pdfScrollRecycler.getChildAdapterPosition(child);
                    int dh = Math.max(1, (int) (dw * (pdfAdapter != null ? pdfAdapter.ratioAt(pos) : 1.4142f)));
                    RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) child.getLayoutParams();
                    if (lp != null && (lp.width != dw || lp.height != dh)) {
                        lp.width = dw;
                        lp.height = dh;
                        child.setLayoutParams(lp);
                    }
                }
            }
        }
        // 重新居中横向平移：放大(页宽>屏)与缩小(页宽<屏)都左右居中，不再左对齐留黑边
        int pageW = dw;
        pdfPanOffset = (screenW - pageW) / 2f;
        if (pdfScrollRecycler != null) pdfScrollRecycler.setTranslationX(pdfPanOffset);
    }

    /** 应用连续滚动模式的统一缩放：按新尺寸精确重载（图片重新以新宽度解码；PDF 重新渲染），并整体居中平移 */
    private void applyContinuousZoom() {
        if (isImageContinuousMode && webtoonAdapter != null) {
            // 图片 Webtoon：以新宽度清晰重载可见项（Glide 走磁盘缓存，已有图秒出），后续滚动的新项由 onBind 按 zoomScale 加载
            webtoonAdapter.setZoom(pdfZoomScale);
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int dw = (int) (screenW * pdfZoomScale);
            if (pdfScrollLayoutManager != null && pdfScrollRecycler != null) {
                int first = pdfScrollLayoutManager.findFirstVisibleItemPosition();
                int last = pdfScrollLayoutManager.findLastVisibleItemPosition();
                for (int i = first; i <= last; i++) {
                    RecyclerView.ViewHolder vh = pdfScrollRecycler.findViewHolderForAdapterPosition(i);
                    if (vh instanceof WebtoonContinuousAdapter.ImgHolder) {
                        webtoonAdapter.reloadItem((WebtoonContinuousAdapter.ImgHolder) vh, i);
                    }
                }
            }
            // 重新居中横向平移
            pdfPanOffset = (screenW - dw) / 2f;
            if (pdfScrollRecycler != null) pdfScrollRecycler.setTranslationX(pdfPanOffset);
            return;
        }
        if (pdfAdapter != null) {
            pdfAdapter.setZoom(pdfZoomScale);
            pdfAdapter.notifyDataSetChanged();
        }
        // 缩放后重新居中横向平移：放大(页宽>屏)与缩小(页宽<屏)都左右居中，不再左对齐留黑边
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int pageW = (int) (screenW * pdfZoomScale);
        pdfPanOffset = (screenW - pageW) / 2f;
        if (pdfScrollRecycler != null) pdfScrollRecycler.setTranslationX(pdfPanOffset);
        // 缩放后保持当前页大致位置（顶部对齐）
        if (pdfScrollLayoutManager != null) {
            pdfScrollLayoutManager.scrollToPositionWithOffset(currentPageIndex, 0);
        }
    }

    /** 连续滚动模式：将缩放复位到基准倍数(1.0)并重新居中排版；已是基准倍数则跳过 */
    private void resetContinuousZoom() {
        if (Math.abs(pdfZoomScale - 1.0f) < 0.01f) return;
        pdfZoomScale = 1.0f;
        applyContinuousZoom();
    }

    /** 连续滚动适配器：每页一个 ImageView，按统一宽度渲染、页面间留白拼接 */
    private class PdfContinuousAdapter extends RecyclerView.Adapter<PdfContinuousAdapter.PageHolder> {
        private final PdfRenderer renderer;
        private final int pageCount;
        private final int screenWidth;
        private float zoom;
        private final android.util.LruCache<Integer, Bitmap> cache;
        private final ExecutorService executor;
        private final Handler mainHandler = new Handler(Looper.getMainLooper());
        // 每页宽高比（height/width）。预读完成前用默认 1.414(A4) 兜底，
        // 保证 RecyclerView 一进来就知道总内容高度、立即可滚动（不依赖异步位图）。
        private final float[] ratios;
        private static final float DEFAULT_RATIO = 1.4142f;

        PdfContinuousAdapter(PdfRenderer renderer, int pageCount, int screenWidth, float zoom) {
            this.renderer = renderer;
            this.pageCount = pageCount;
            this.screenWidth = screenWidth;
            this.zoom = zoom;
            this.cache = pdfPageCache;
            this.executor = pdfRenderExecutor;
            this.ratios = new float[pageCount];
            java.util.Arrays.fill(this.ratios, DEFAULT_RATIO);
        }

        /** 在渲染线程上串行预读所有页面宽高比（openPage 取元数据，不渲染，很便宜），完成后刷新列表 */
        void preloadRatios() {
            if (executor == null || executor.isShutdown() || renderer == null) return;
            executor.execute(() -> {
                for (int i = 0; i < pageCount; i++) {
                    try {
                        PdfRenderer.Page p = renderer.openPage(i);
                        if (p != null) {
                            if (p.getWidth() > 0) {
                                ratios[i] = p.getHeight() / (float) p.getWidth();
                            }
                            p.close();
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "预读页面宽高比失败 page=" + i, e);
                    }
                }
                mainHandler.post(() -> {
                    if (pdfScrollRecycler != null) notifyDataSetChanged();
                });
            });
        }

        float ratioAt(int pos) {
            if (pos < 0 || pos >= ratios.length) return DEFAULT_RATIO;
            return ratios[pos];
        }

        void release() {
            if (executor != null) executor.shutdownNow();
        }

        void setZoom(float z) { this.zoom = z; }

        @Override
        public int getItemCount() { return pageCount; }

        // 显示宽度：屏幕宽 × 缩放（默认缩放=1 时刚好铺满屏宽，无需横向平移）
        private int displayWidth() { return (int) (screenWidth * zoom); }
        // 渲染宽度：屏幕宽 × 质量倍率 × 缩放（超采样，保证清晰）；位图按此尺寸生成。
        // 宽度上限钳制到 MAX_RENDER_DIM，避免放大时生成超过 GPU 纹理/Canvas 上限的超大位图。
        private int renderWidth() {
            int w = (int) (screenWidth * PDF_RENDER_QUALITY * zoom);
            if (w > MAX_RENDER_DIM) w = MAX_RENDER_DIM;
            return w;
        }
        // 计算指定页的有效渲染尺寸，统一交 PdfUtils.fitPageBitmapSize 按「字节预算」钳制。
        // ★不再用 MAX_RENDER_DIM(4096) 把高度钳死：长条页 1:20+ 时高度被压到 4096、
        //   宽度只剩 ~180px，显示时拉宽到屏宽就是 6 倍拉伸 —— 这就是长条 PDF 模糊的根源。
        // 仍保证 bitmap 宽度 ≥ displayWidth（预算允许时），使 FIT_CENTER 缩小而非放大，避免黑边。
        // 返回 int[]{width, height}，onBindViewHolder 与 renderPage 共用（算式确定性 ⇒ 缓存命中可靠）。
        private int[] renderSize(int position) {
            int dw = displayWidth();
            // 取质量渲染宽度与显示宽度中的较大者，确保位图不会小于 ImageView
            int w = Math.max(renderWidth(), dw);
            float r = ratioAt(position);
            int h = Math.max(1, (int) (w * r));
            // 以 (w, h) 为期望尺寸、w 为目标宽过一遍钳制（scale=1，只做单边/字节预算收缩）
            return PdfUtils.fitPageBitmapSize(w, h, w);
        }

        @Override
        public PageHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            ImageView iv = new ImageView(parent.getContext());
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackgroundColor(Color.WHITE); // PDF 白底，避免透明区域
            int dw = displayWidth();
            int gap = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, PDF_SCROLL_GAP_DP,
                    parent.getResources().getDisplayMetrics());
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(dw, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, gap, 0, 0); // 仅页面间统一留白，无边框/阴影/分割线
            iv.setLayoutParams(lp);
            return new PageHolder(iv);
        }

        @Override
        public void onBindViewHolder(PageHolder holder, int position) {
            int dw = displayWidth();
            // 同步设置 ImageView 显示宽度与高度（高度=显示宽度×页面宽高比）。
            // 关键：高度在位图异步渲染前就确定，RecyclerView 立即知道整份文档总高度 → 可滚动。
            int dh = Math.max(1, (int) (dw * ratioAt(position)));
            RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) holder.imageView.getLayoutParams();
            if (lp == null) {
                lp = new RecyclerView.LayoutParams(dw, dh);
            } else if (lp.width != dw || lp.height != dh) {
                lp.width = dw;
                lp.height = dh;
                holder.imageView.setLayoutParams(lp);
            }
            // 渲染尺寸受 MAX_RENDER_DIM 限制，缓存命中需同时校验宽高
            int[] rs = renderSize(position);
            int rw = rs[0];
            int rh = rs[1];
            Bitmap bmp;
            synchronized (cache) {
                bmp = cache.get(position);
            }
            if (bmp != null && !bmp.isRecycled() && bmp.getWidth() == rw && bmp.getHeight() == rh) {
                holder.imageView.setImageBitmap(bmp);
            } else {
                holder.imageView.setImageBitmap(null);
                renderPage(position, rw, rh, holder);
            }
        }

        /**
         * 页面滑出视口、ViewHolder 被回收时，仅释放 ImageView 对 Bitmap 的引用。
         * 注意：此处【不能】recycle Bitmap。pdfPageCache 中与 ImageView 显示的是同一对象，
         * 若在此 recycle，缓存里会留下已回收的位图；后续任何 put 触发 trimToSize 时，
         * sizeOf 对它的 getAllocationByteCount() 返回 0，与存入时的字节数不一致，
         * 会抛 IllegalStateException("sizeOf() is reporting inconsistent results!")。
         * 因此回收交由 LruCache 自然淘汰 + GC 处理（ImageView 释放引用后即不可达）。
         */
        @Override
        public void onViewRecycled(PageHolder holder) {
            holder.imageView.setImageBitmap(null);
        }

        private void renderPage(int position, int renderW, int renderH, PageHolder holder) {
            if (executor == null || executor.isShutdown()) return; // 已退出连续模式，避免 RejectedExecutionException
            executor.execute(() -> {
                try {
                    PdfRenderer.Page page = renderer.openPage(position);
                    if (page == null) return;
                    // renderW/renderH 已确保均不超过 MAX_RENDER_DIM（见 renderSize），杜绝超大型位图崩溃
                    Bitmap bmp = Bitmap.createBitmap(renderW, renderH, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(bmp);
                    canvas.drawColor(Color.WHITE);
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    page.close();
                    synchronized (cache) {
                        cache.put(position, bmp);
                    }
                    Bitmap finalBmp = bmp;
                    mainHandler.post(() -> {
                        if (holder.getAdapterPosition() == position) {
                            holder.imageView.setImageBitmap(finalBmp);
                        }
                    });
                } catch (Exception e) {
                    Log.e(TAG, "连续滚动渲染失败 page=" + position, e);
                }
            });
        }

        class PageHolder extends RecyclerView.ViewHolder {
            ImageView imageView;
            PageHolder(View v) {
                super(v);
                imageView = (ImageView) v;
            }
        }
    }

    /**
     * 图片漫画 Webtoon 连续滚动适配器：竖向长卷轴，逐页用 Glide 加载原图。
     * 与 PdfContinuousAdapter 共用同一个竖向 RecyclerView 容器与手势/进度条逻辑，互不污染。
     */
    private class WebtoonContinuousAdapter extends RecyclerView.Adapter<WebtoonContinuousAdapter.ImgHolder> {
        private final List<String> paths;
        private final int screenWidth;
        private final int gapPx;
        private float zoomScale = 1.0f; // 连续模式缩放倍数（与 pdfZoomScale 同步）
        // 每页在“基准宽度(screenWidth)”下的高度缓存；0 表示尚未测量。
        // 用它把条目高度固定下来，避免 Glide 异步加载完成后 WRAP_CONTENT 高度变化
        // 触发 RecyclerView 重布局级联（翻页/快速滚动时多图狂闪的根源）。
        private final int[] baseHeights;

        WebtoonContinuousAdapter(List<String> paths, int screenWidth) {
            this.paths = paths;
            this.screenWidth = screenWidth;
            this.gapPx = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, PDF_SCROLL_GAP_DP,
                    getResources().getDisplayMetrics());
            this.baseHeights = new int[paths == null ? 0 : paths.size()];
        }

        /** 设置缩放倍数（由 ReaderActivity 的 pdfZoomScale 同步驱动） */
        void setZoom(float z) {
            this.zoomScale = z;
        }

        private int zoomedWidth() {
            return (int) (screenWidth * zoomScale);
        }

        /** 后台预读每张图片的宽高比，算出基准高度（屏宽下），让所有条目立即可用固定高度排版 */
        void preloadHeights() {
            if (paths == null || paths.isEmpty()) return;
            new Thread(() -> {
                for (int i = 0; i < paths.size(); i++) {
                    if (baseHeights[i] != 0) continue;
                    try {
                        BitmapFactory.Options opt = new BitmapFactory.Options();
                        opt.inJustDecodeBounds = true; // 只读取头部，不解码像素，开销极小
                        BitmapFactory.decodeFile(paths.get(i), opt);
                        if (opt.outWidth > 0 && opt.outHeight > 0) {
                            baseHeights[i] = (int) (screenWidth * ((float) opt.outHeight / opt.outWidth));
                        }
                    } catch (Exception ignored) {
                        // 读取失败保持 0，回退到 WRAP_CONTENT
                    }
                }
            }).start();
        }

        /** 返回该 position 在“当前缩放”下的固定高度；未知则返回 WRAP_CONTENT */
        private int itemHeight(int position) {
            int base = (position >= 0 && position < baseHeights.length) ? baseHeights[position] : 0;
            if (base <= 0) return ViewGroup.LayoutParams.WRAP_CONTENT;
            return (int) (base * zoomScale);
        }

        @Override
        public int getItemCount() {
            return paths == null ? 0 : paths.size();
        }

        @Override
        public ImgHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            ImageView iv = new ImageView(parent.getContext());
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackgroundColor(Color.BLACK); // 漫画黑底，避免透明区域发白
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(zoomedWidth(), ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, gapPx, 0, 0); // 仅页面间统一留白
            iv.setLayoutParams(lp);
            return new ImgHolder(iv);
        }

        @Override
        public void onBindViewHolder(ImgHolder holder, int position) {
            if (paths == null || position < 0 || position >= paths.size()) return;
            loadInto(holder, position);
        }

        /** 以当前 zoomScale 把指定页加载进 holder：宽度 = 屏宽 × 缩放，高度保持原比例（优先用预读的固定高度） */
        private void loadInto(ImgHolder holder, int position) {
            String path = paths.get(position);
            int w = zoomedWidth();
            RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) holder.imageView.getLayoutParams();
            if (lp != null) {
                lp.width = w;
                lp.height = itemHeight(position); // 固定高度（未知时回退 WRAP_CONTENT，避免重布局级联闪烁）
                lp.setMargins(0, gapPx, 0, 0);
                holder.imageView.setLayoutParams(lp);
            }
            Glide.with(holder.imageView.getContext())
                    .load(path)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .override(w, Target.SIZE_ORIGINAL) // 宽度铺满（屏宽×缩放），高度保持原比例
                    .dontAnimate() // 关闭默认交叉淡入，避免快速滚动时多图闪
                    .into(holder.imageView);
        }

        /** 供 ReaderActivity 在缩放结束时精确重载单个可见项（清晰化） */
        void reloadItem(ImgHolder holder, int position) {
            loadInto(holder, position);
        }

        void release() {
            // Glide 自动管理内存，无需特殊处理
        }

        class ImgHolder extends RecyclerView.ViewHolder {
            ImageView imageView;
            ImgHolder(View v) {
                super(v);
                this.imageView = (ImageView) v;
            }
        }
    }

    private void loadEbookFile() {
        // 隐藏图片视图，显示 WebView
        comicImageView.setVisibility(View.GONE);
        doublePageLayout.setVisibility(View.GONE);
        ebookWebView.setVisibility(View.VISIBLE);

        // 配置 WebView
        ebookWebView.getSettings().setJavaScriptEnabled(false);
        ebookWebView.getSettings().setBuiltInZoomControls(true);
        ebookWebView.getSettings().setDisplayZoomControls(false);
        ebookWebView.getSettings().setSupportZoom(true);
        ebookWebView.getSettings().setLoadWithOverviewMode(true);
        ebookWebView.getSettings().setUseWideViewPort(true);
        ebookWebView.getSettings().setDefaultFontSize(18);
        // 允许加载 file:// 图片（EPUB 图片提取到缓存目录后使用 file:// 引用）
        ebookWebView.getSettings().setAllowFileAccess(true);
        // 允许 file:// 页面加载其他 file:// 资源（CSS、图片等）
        ebookWebView.getSettings().setAllowFileAccessFromFileURLs(true);
        ebookWebView.getSettings().setAllowUniversalAccessFromFileURLs(true);
        ebookWebView.setWebViewClient(new WebViewClient(){
            // 等价PhotoView缩放变化，但只有scale，无滚动偏移
            @Override
            public void onScaleChanged(WebView view, float oldScale, float newScale) {
                super.onScaleChanged(view, oldScale, newScale);
                // newScale = 当前缩放倍数，对应Matrix.MSCALE_X
                float scale = view.getScale(); // 和newScale一致
                Log.d("Zoom", "缩放比例：" + scale);
                // 记录最新的缩放比例
                lastDetectedScale = scale;
                // 取消之前的检测任务
                if (zoomCheckRunnable != null) {
                    zoomCheckHandler.removeCallbacks(zoomCheckRunnable);
                }
                // 延迟 500ms 后检测缩放状态（等待用户停止缩放手势）
                zoomCheckRunnable = new Runnable() {
                    @Override
                    public void run() {
                        // 此时用户已经停止缩放，检查最终缩放比例
                        isZoomed = lastDetectedScale > 1.0f + 0.01f; // 与图片/双页 PhotoView 阈值一致
                    }
                };
                zoomCheckHandler.postDelayed(zoomCheckRunnable, 500);
            }
        });

        // 显示加载提示
//        String typeName = comic.isEpub() ? "EPUB" : "MOBI";
//        FileUtils.makeText(this, "正在解析" + typeName + "文件...");
        String ebookPath = comic.getImagePaths().get(0);

        // 在后台线程解析电子书，避免主线程 ANR
        new AsyncTask<String, Void, EbookContent>() {
            private Exception parseError;

            @Override
            protected EbookContent doInBackground(String... params) {
                try {
                    if (comic.isEpub()) {
                        return EpubParser.parse(ReaderActivity.this, params[0]);
                    } else {
                        return MobiParser.parse(ReaderActivity.this, params[0]);
                    }
                } catch (Exception e) {
                    parseError = e;
                    return null;
                }
            }

            @Override
            protected void onPostExecute(EbookContent result) {
                if (parseError != null) {
                    Log.e(TAG, "电子书解析失败: " + comic.getPath(), parseError);
                    showEbookError("无法加载电子书：" + parseError.getMessage());
                    return;
                }

                if (result == null || result.isEmpty()) {
                    showEbookError("该电子书没有可读取的内容");
                    return;
                }

                // 检查 Activity 是否仍然有效且 WebView 是否存在
                if (ebookWebView == null || isFinishing() || isDestroyed()) {
                    android.util.Log.w(TAG, "Activity destroyed or WebView null before ebook loaded");
                    return;
                }

                ebookContent = result;

                // 设置章节数
                int chapterCount = ebookContent.getChapterCount();
                comic.setTotalPages(chapterCount);
                
                // 恢复并校验保存的阅读进度
                if (currentPageIndex >= chapterCount || currentPageIndex < 0) {
                    currentPageIndex = 0;
                }
                android.util.Log.d("ReaderActivity", "Ebook loaded: chapters=" + chapterCount
                        + " restoredPage=" + currentPageIndex);
                
                if (pageSeekBar != null) {
                    pageSeekBar.setMax(chapterCount - 1);
                    pageSeekBar.setProgress(currentPageIndex);
                }

                // 使用提取的封面
                if (ebookContent.getCoverPath() != null) {
                    comic.setCoverPath(ebookContent.getCoverPath());
                }

                // 加载当前章节
                loadEbookChapter(currentPageIndex);

//                String typeName = comic.isEpub() ? "EPUB" : "MOBI";
//                FileUtils.makeText(ReaderActivity.this, typeName + "电子书加载成功，共" + chapterCount + "章");
            }
        }.execute(ebookPath);
    }

    private void loadEbookChapter(int chapterIndex) {
        if (ebookContent == null || chapterIndex < 0 || chapterIndex >= ebookContent.getChapterCount()) {
            return;
        }

        // 检查 WebView 是否已初始化且 Activity 未被销毁
        if (ebookWebView == null || isFinishing() || isDestroyed()) {
            android.util.Log.w(TAG, "Cannot load chapter: WebView is null or Activity destroyed");
            return;
        }

        EbookContent.Chapter chapter = ebookContent.getChapter(chapterIndex);
        if (chapter == null) return;

        String chapterTitle = chapter.getTitle();
        if (chapterTitle.isEmpty()) {
            chapterTitle = "第" + (chapterIndex + 1) + "章";
        }

        // 构建完整的 HTML 页面
        String html = buildEbookHtml(chapter.getHtmlContent(), chapterTitle, chapterIndex + 1,
                ebookContent.getChapterCount());

        // 调试：打印章节信息和HTML前300字符
        Log.i(TAG, "EbookChapter: index=" + chapterIndex + " title=" + chapterTitle
                + " htmlLen=" + (html != null ? html.length() : 0));
        if (html != null) {
            String preview = html.substring(0, Math.min(300, html.length()))
                    .replace("\n", "\\n").replace("\r", "\\r");
            Log.i(TAG, "EbookChapter HTML preview: " + preview);
        }

        // 使用 "file://" base URL，允许 WebView 加载 file:// 协议的资源
        try {
            ebookWebView.loadDataWithBaseURL("file://" + getCacheDir().getAbsolutePath() + "/", html, "text/html", "UTF-8", null);
            currentPageIndex = chapterIndex;
            updatePageInfo();
            updateProgressBar();
        } catch (Exception e) {
            android.util.Log.e(TAG, "Error loading ebook chapter", e);
            showEbookError("加载章节失败：" + e.getMessage());
        }
    }

    private String buildEbookHtml(String content, String title, int current, int total) {
        // 检测是否包含图片（漫画 EPUB/MOBI 页面）
        boolean hasImages = content != null && content.toLowerCase().contains("<img");

        // 检测是否为 fixed-layout 页面（漫画 EPUB 通常使用固定布局）
        boolean isFixedLayout = isFixedLayoutPage(content);

        if (hasImages || isFixedLayout) {
            // 包含图片的页面：提取 img 标签，重建简洁的全屏 HTML
            // 原始 CSS（position:absolute 等）会导致图片无法撑满/居中
            // MOBI 漫画内容通常包含封面和页码，也需要走重建逻辑
            return rebuildFixedLayoutHtml(content, title, current, total);
        }

        // 纯文字 EPUB：构建带样式的 HTML
        String bgColor = isDarkMode ? "#1a1a1a" : "#ffffff";
        String textColor = isDarkMode ? "#cccccc" : "#333333";
        String pageInfo = "第 " + current + " / " + total + " 章";

        return "<!DOCTYPE html><html><head>"
                + "<meta name='viewport' content='width=device-width, initial-scale=1.0'>"
                + "<style>"
                + "body { background:" + bgColor + "; color:" + textColor
                + "; font-size:18px; line-height:1.8; padding:16px 12px; margin:0; "
                + "word-wrap:break-word; font-family:sans-serif; }"
                + "h1,h2,h3 { color:" + (isDarkMode ? "#e0e0e0" : "#222222") + "; }"
                + "img { max-width:100%; height:auto; display:block; margin:8px auto; }"
                + ".chapter-title { text-align:center; font-size:22px; font-weight:bold; "
                + "margin-bottom:24px; padding-bottom:16px; border-bottom:1px solid "
                + (isDarkMode ? "#444" : "#ddd") + "; }"
                + ".page-info { text-align:center; font-size:12px; color:"
                + (isDarkMode ? "#888" : "#999") + "; margin-top:32px; padding-top:16px; "
                + "border-top:1px solid " + (isDarkMode ? "#444" : "#ddd") + "; }"
                + "</style></head><body>"
                + "<div class='chapter-title'>" + escapeHtml(title) + "</div>"
                + extractBodyContent(content)
                + "<div class='page-info'>" + pageInfo + "</div>"
                + "</body></html>";
    }

    /**
     * 检测 HTML 页面是否为 fixed-layout（固定布局）格式。
     * 漫画 EPUB 通常使用 fixed-layout，图片通过 CSS/SVG 定位而非流式布局。
     */
    private boolean isFixedLayoutPage(String html) {
        if (html == null || html.isEmpty()) return false;
        // 防止 OOM：如果 HTML 异常大（>1MB），跳过 toLowerCase() 处理
        // 正常 fixed-layout 页面通常 <100KB，大 HTML 说明解压已损坏
        if (html.length() > 1024 * 1024) return false;
        String lower = html.toLowerCase();
        // 检测 fixed-layout 特征
        // 1. body 标签包含 style 属性（固定尺寸定位）
        int bodyStart = lower.indexOf("<body");
        if (bodyStart >= 0) {
            int bodyTagEnd = html.indexOf(">", bodyStart);
            if (bodyTagEnd > bodyStart) {
                String bodyTag = html.substring(bodyStart, bodyTagEnd);
                if (bodyTag.contains("style=") && (bodyTag.contains("width") || bodyTag.contains("height"))) {
                    return true;
                }
            }
        }
        // 2. CSS 中包含 fixed-layout 相关样式
        if (lower.contains("fixed-layout") || lower.contains("page-template")) {
            return true;
        }
        // 3. 包含 SVG 标签（漫画封面常用）
        if (lower.contains("<svg") && lower.contains("<image")) {
            return true;
        }
        // 4. 内容很短但包含大量 CSS（典型的漫画 fixed-layout 页面）
        if (html.length() < 2000 && lower.contains("<style") && lower.contains("position")) {
            return true;
        }
        return false;
    }

    /**
     * 重建 fixed-layout 页面：提取所有 img 标签，用简洁的 HTML 包装。
     * 解决原始 fixed-layout CSS 导致图片不撑满、不能缩放的问题。
     */
    private String rebuildFixedLayoutHtml(String content, String title, int current, int total) {
        android.util.Log.d("ReaderActivity", "rebuildFixedLayoutHtml: title=" + title
                + " contentLen=" + (content != null ? content.length() : 0));

        // 提取所有 <img> 标签的 src
        java.util.List<String> imgTags = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<img[^>]+src=[\"']([^\"']+)[\"'][^>]*>",
                java.util.regex.Pattern.CASE_INSENSITIVE
        ).matcher(content);
        while (m.find()) {
            imgTags.add(m.group(1)); // src 属性值
        }
        android.util.Log.d("ReaderActivity", "rebuildFixedLayoutHtml: found " + imgTags.size() + " img tags");

        // 也提取 SVG 中的 image 标签
        java.util.regex.Matcher svgM = java.util.regex.Pattern.compile(
                "<image[^>]+(?:xlink:)?href=[\"']([^\"']+)[\"'][^>]*>",
                java.util.regex.Pattern.CASE_INSENSITIVE
        ).matcher(content);
        while (svgM.find()) {
            imgTags.add(svgM.group(1));
        }

        String bgColor = isDarkMode ? "#000000" : "#ffffff";

        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html><head>");
        sb.append("<meta name='viewport' content='width=device-width, initial-scale=1.0'>");
        sb.append("<style>");
        sb.append("html,body { margin:0; padding:0; width:100%; ");
        sb.append("background:").append(bgColor).append("; }");
        sb.append(".img-wrapper { width:100%; }");
        sb.append("img { width:100%; height:auto; display:block; }");
        sb.append("</style></head><body>");
        sb.append("<div class='img-wrapper'>");

        for (String src : imgTags) {
            sb.append("<img src='").append(escapeHtml(src)).append("' />");
        }

        // 如果没找到 img，显示原始 body 内容
        if (imgTags.isEmpty()) {
            String bodyContent = extractBodyContent(content);
            sb.append("<div style='color:#ccc; padding:16px;'>")
                    .append(bodyContent).append("</div>");
        }

        sb.append("</div>"); // close img-wrapper
        sb.append("</body></html>");

        String result = sb.toString();
        android.util.Log.d("ReaderActivity", "rebuildFixedLayoutHtml: resultLen=" + result.length()
                + " preview=" + result.substring(0, Math.min(200, result.length())));
        return result;
    }

    private String escapeHtml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    /**
     * 从完整的 HTML/XHTML 文档中提取 body 内容和 head 中的样式。
     * EPUB/MOBI 章节通常是完整的 HTML 文档（含 html/head/body 标签），
     * 直接嵌套会导致 WebView 渲染失败。
     * 此方法同时提取 head 中的 &lt;style&gt; 标签，确保漫画图片的 CSS 样式不丢失。
     */
    private String extractBodyContent(String html) {
        if (html == null || html.isEmpty()) return "";

        String lower = html.toLowerCase();
        int bodyStart = lower.indexOf("<body");
        if (bodyStart < 0) {
            // 没有 body 标签，可能是纯文本片段，直接返回
            return html;
        }

        // 提取 head 中的 &lt;style&gt; 标签（保留原始 CSS 样式）
        StringBuilder headStyles = new StringBuilder();
        int headStart = lower.indexOf("<head");
        int headEnd = lower.indexOf("</head>");
        if (headStart >= 0 && headEnd > headStart) {
            int pos = headStart;
            while (pos < headEnd) {
                int styleStart = lower.indexOf("<style", pos);
                if (styleStart < 0 || styleStart >= headEnd) break;
                int styleTagEnd = html.indexOf(">", styleStart);
                if (styleTagEnd < 0) break;
                int styleEnd = lower.indexOf("</style>", styleTagEnd);
                if (styleEnd < 0) break;
                headStyles.append(html, styleTagEnd + 1, styleEnd);
                pos = styleEnd + 8;
            }
        }

        // 跳过 <body ...> 到 >
        int bodyTagEnd = html.indexOf(">", bodyStart);
        if (bodyTagEnd < 0) return html;
        int contentStartIdx = bodyTagEnd + 1;

        // 查找 </body>
        int bodyEnd = lower.indexOf("</body>", contentStartIdx);
        if (bodyEnd < 0) {
            return html.substring(contentStartIdx);
        }

        String bodyContent = html.substring(contentStartIdx, bodyEnd).trim();

        // 如果有原始样式，包裹在 style 标签中返回
        if (headStyles.length() > 0) {
            return "<style>" + headStyles.toString() + "</style>" + bodyContent;
        }
        return bodyContent;
    }

    private void showEbookError(String message) {
        ebookWebView.loadData("<html><body style='padding:20px;font-size:16px;text-align:center;'>"
                + "<p style='color:#999;margin-top:100px;'>" + message + "</p>"
                + "</body></html>", "text/html", "UTF-8");
    }

    private void renderPdfPage(int pageIndex) {
        try {
            // 确保单页 PDF 视图可见，双页布局隐藏
            comicImageView.setVisibility(View.VISIBLE);
            doublePageLayout.setVisibility(View.GONE);
            if (comicViewPager != null) {
                comicViewPager.setVisibility(View.GONE);
            }

            // 检查缓存
            Bitmap cachedBitmap = null;
            if (pdfPageCache != null) {
                synchronized (pdfPageCache) {
                    cachedBitmap = pdfPageCache.get(pageIndex);
                }
            }
            if (cachedBitmap != null && !cachedBitmap.isRecycled()) {
                comicImageView.setImageBitmap(cachedBitmap);
                currentPageIndex = pageIndex;
                updatePageInfo();
                updateProgressBar();
                updateTitleDisplay();
                applyBackgroundMode(isDarkMode);
                return;
            }

            // 关闭当前页面
            if (currentPdfPage != null) {
                currentPdfPage.close();
            }

            // 打开新页面
            currentPdfPage = pdfRenderer.openPage(pageIndex);

            // 按全屏物理宽度渲染（乘质量倍率），保证清晰不再模糊。
            // ★尺寸必须过 PdfUtils.fitPageBitmapSize 钳制：PDF 页的宽高比由文件决定，长条页
            //   （扫描件 / 条漫导出的 PDF，1:20 以上很常见）按「屏宽 × 倍率」当宽度、高度按比例算，
            //   高度会到几万像素、位图字节数超过框架的绘制硬上限（RecordingCanvas.MAX_BITMAP_SIZE
            //   = max(ro.hwui.max_texture_allocation_size, 100MB)），一 setImageBitmap 就在 draw
            //   阶段抛 RuntimeException 崩溃，而且那是在框架里抛的、这里的 try/catch 包不住。
            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            int[] renderSize = PdfUtils.fitPageBitmapSize(currentPdfPage.getWidth(),
                    currentPdfPage.getHeight(), (int) (screenWidth * PDF_RENDER_QUALITY));
            int width = renderSize[0];
            int height = renderSize[1];

            // 复用或创建 Bitmap
            if (reusableBitmap != null && !reusableBitmap.isRecycled()
                    && reusableBitmap.getWidth() == width && reusableBitmap.getHeight() == height
                    && reusableBitmap.getConfig() == Bitmap.Config.ARGB_8888) {
                reusableBitmap.eraseColor(0); // 清空内容复用
            } else {
                if (reusableBitmap != null && !reusableBitmap.isRecycled()) {
                    reusableBitmap.recycle();
                }
                reusableBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            }

            // 渲染页面到位图
            currentPdfPage.render(reusableBitmap, null, null, Page.RENDER_MODE_FOR_DISPLAY);

            // 缓存渲染结果
            // 注意：pdfPageCache 为单页/双页/连续滚动/预渲染共享的同一实例，
            // 任何创建点都不能在 entryRemoved 中 recycle（见 975 处说明），
            // 否则连续滚动模式下会回收正在显示的位图导致崩溃。
            if (pdfPageCache == null) {
                int cacheSize = (int) (Runtime.getRuntime().maxMemory() / 16); // 1/16 内存用于缓存
                pdfPageCache = new android.util.LruCache<Integer, Bitmap>(cacheSize) {
                    @Override
                    protected int sizeOf(Integer key, Bitmap bitmap) {
                        return bitmap.getAllocationByteCount();
                    }
                };
            }

            // 创建缓存副本（Bitmap 会被复用）。
            // ★超大页（长条 PDF，位图接近堆/4、远超缓存容量=堆/16）不写缓存：
            //   put 进 LruCache 会被立刻挤出去，白复制一份大内存还制造 GC 抖动，
            //   而且缓存命中永远轮不到它 —— 直接跳过，当前页靠 reusableBitmap 显示。
            if (reusableBitmap.getAllocationByteCount() <= pdfPageCache.maxSize()) {
                Bitmap cacheCopy = reusableBitmap.copy(Bitmap.Config.ARGB_8888, false);
                synchronized (pdfPageCache) {
                    pdfPageCache.put(pageIndex, cacheCopy);
                }
            }

            // 显示位图
            comicImageView.setImageBitmap(reusableBitmap);

            // 更新当前页码
            currentPageIndex = pageIndex;

            // 更新页面信息
            updatePageInfo();

            // 更新进度条
            updateProgressBar();

            // 更新标题显示
            updateTitleDisplay();

            // 确保应用正确的背景模式
            applyBackgroundMode(isDarkMode);

            // 预渲染下一页
            preRenderPdfPage(pageIndex + 1);

        } catch (Exception e) {
            Log.e(TAG, "PDF页面渲染错误", e);
        }
    }

    // PDF双页模式渲染
    private void renderPdfDoublePage(int pageIndex) {
        try {
            int totalPages = comic.getTotalPages();

            // 安全网：确保 pageIndex 在有效范围内
            if (pageIndex < 0) pageIndex = 0;
            if (pageIndex >= totalPages) pageIndex = totalPages - 1;
            // 双页模式：确保右页存在（pageIndex + 1 < totalPages）
            if (pageIndex + 1 >= totalPages) {
                pageIndex = Math.max(0, totalPages - 2);
            }

            comicImageView.setVisibility(View.GONE);
            doublePageLayout.setVisibility(View.VISIBLE);

            // 渲染左页
            renderPdfPageToView(pageIndex, true);

            // 渲染右页（如果存在）
            if (pageIndex + 1 < totalPages) {
                renderPdfPageToView(pageIndex + 1, false);
            } else {
                // 右页不存在，显示空白
                if (isLeftToRightOrder) {
                    comicImageRightView.setImageDrawable(null);
                } else {
                    comicImageLeftView.setImageDrawable(null);
                }
            }

            currentPageIndex = pageIndex;
            updatePageInfo();
            updateProgressBar();
            updateTitleDisplay();
            applyBackgroundMode(isDarkMode);

            // 预渲染下一页
            if (pageIndex + 2 < totalPages) {
                preRenderPdfPage(pageIndex + 2);
                preRenderPdfPage(pageIndex + 3);
            }

        } catch (Exception e) {
            Log.e(TAG, "PDF双页渲染错误", e);
        }
    }

    // 将PDF页面渲染到指定的PhotoView（左或右）
    private void renderPdfPageToView(int pageIndex, boolean isLeftSide) throws Exception {
        // 检查缓存
        Bitmap cachedBitmap = null;
        if (pdfPageCache != null) {
            synchronized (pdfPageCache) {
                cachedBitmap = pdfPageCache.get(pageIndex);
            }
        }
        PhotoView targetView;
        if (isLeftToRightOrder) {
            targetView = isLeftSide ? comicImageLeftView : comicImageRightView;
        } else {
            targetView = isLeftSide ? comicImageRightView : comicImageLeftView;
        }

        if (cachedBitmap != null && !cachedBitmap.isRecycled()) {
            targetView.setImageBitmap(cachedBitmap);
            return;
        }

        // 打开并渲染PDF页面
        PdfRenderer.Page page = pdfRenderer.openPage(pageIndex);
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        // 双页模式下每页仅占半屏宽，按半屏宽乘质量倍率渲染，保证清晰；
        // 长条页同样要过尺寸钳制（见 PdfUtils.fitPageBitmapSize），否则一样崩。
        int[] renderSize = PdfUtils.fitPageBitmapSize(page.getWidth(), page.getHeight(),
                (int) (screenWidth / 2f * PDF_RENDER_QUALITY));
        int width = renderSize[0];
        int height = renderSize[1];

        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        page.render(bitmap, null, null, Page.RENDER_MODE_FOR_DISPLAY);
        page.close();

        // 缓存
        // 注意：pdfPageCache 共享实例，不可在 entryRemoved 中 recycle（见 975 处说明）
        if (pdfPageCache == null) {
            int cacheSize = (int) (Runtime.getRuntime().maxMemory() / 16);
            pdfPageCache = new android.util.LruCache<Integer, Bitmap>(cacheSize) {
                @Override
                protected int sizeOf(Integer key, Bitmap bmp) {
                    return bmp.getAllocationByteCount();
                }
            };
        }
        synchronized (pdfPageCache) {
            pdfPageCache.put(pageIndex, bitmap);
        }

        targetView.setImageBitmap(bitmap);
    }

    // 后台预渲染PDF页面
    private void preRenderPdfPage(final int pageIndex) {
        if (pdfRenderer == null || pageIndex < 0 || pageIndex >= pdfRenderer.getPageCount()) return;
        if (pdfPageCache != null) {
            synchronized (pdfPageCache) {
                if (pdfPageCache.get(pageIndex) != null) return;
            }
        }

        new Thread(() -> {
            try {
                PdfRenderer.Page page = pdfRenderer.openPage(pageIndex);
                int screenWidth = getResources().getDisplayMetrics().widthPixels;
                // 与双页渲染保持一致：半屏宽乘质量倍率。
                // ★必须与 renderPdfPageToView 用同一个算式得出完全一样的尺寸，
                //   否则预渲染写进缓存的位图尺寸与前台要的不符，缓存永远不命中（白渲染）。
                int[] renderSize = PdfUtils.fitPageBitmapSize(page.getWidth(), page.getHeight(),
                        (int) (screenWidth / 2f * PDF_RENDER_QUALITY));
                int width = renderSize[0];
                int height = renderSize[1];
                // ★超大页不预渲染：位图远超缓存容量（缓存=堆/16），put 进去立刻被挤出，
                //   纯白占一份大内存，还和当前页的大位图叠加出 OOM 风险 —— 翻到时再现渲。
                //   注意：长条页的高度预算钳制后宽度与目标宽无关，半屏宽的预渲染页照样是大位图，
                //   所以不能只按「半屏所以很小」的直觉放行。
                if ((long) width * height * 4L > Runtime.getRuntime().maxMemory() / 16) {
                    page.close();
                    return;
                }
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                page.render(bitmap, null, null, Page.RENDER_MODE_FOR_DISPLAY);
                page.close();

                if (pdfPageCache == null) {
                    pdfPageCache = new android.util.LruCache<Integer, Bitmap>(
                            (int) (Runtime.getRuntime().maxMemory() / 16)) {
                        @Override
                        protected int sizeOf(Integer key, Bitmap bmp) {
                            return bmp.getAllocationByteCount();
                        }
                    };
                }
                synchronized (pdfPageCache) {
                    pdfPageCache.put(pageIndex, bitmap);
                }
            } catch (Exception e) {
                // 预渲染失败不影响主流程
            }
        }).start();
    }



    @Override
    protected void onDestroy() {
        super.onDestroy();

        // 销毁后不该再跑「延迟单击」：它会在 300ms 后回调 executeSingleTapAction 去动
        // 即将被置空的视图 / 触发翻页
        cancelPendingSingleTap();
        firstTapUpTime = 0;

        // 阅读对比：关掉选择器对话框 / 作废在途缩略图回调 / 关专用后台线程 / 放掉窗口引用
        if (comparePickerDialog != null) {
            try {
                comparePickerDialog.dismiss();
            } catch (Exception e) {
                Log.e(TAG, "ReaderActivity: 关闭对比漫画选择界面失败", e);
            }
            comparePickerDialog = null;
        }
        if (comparePickerScanner != null) {
            comparePickerScanner.shutdown();
            comparePickerScanner = null;
        }
        comparePickerAdapter = null;
        comparePickerCurrentDir = null;
        compareToggleButton = null;
        compareToggleButtonBottom = null;
        if (compareWindow != null && comparePositionLayoutListener != null) {
            compareWindow.removeOnLayoutChangeListener(comparePositionLayoutListener);
        }
        comparePositionLayoutListener = null;
        compareGeneration++;
        if (compareExecutor != null) {
            compareExecutor.shutdownNow();
            compareExecutor = null;
        }
        compareWindow = null;
        compareWindowImage = null;
        compareWindowEmptyIcon = null;
        compareWindowClose = null;
        compareStatusBar = null;
        compareFullscreenButton = null;

        // 同步比较：作废在途回调 / 清掉两图 Glide 请求 / 解绑布局监听 / 放掉视图引用
        syncCompareEnabled = false;
        restoringSyncCompare = false;
        syncOriginalRequestSeq++;
        syncCompareRequestSeq++;
        syncTouchPhoto = null;
        syncTouchZoomed = false;
        syncTouchMulti = false;
        syncDividerTouchActive = false;
        syncDividerDragging = false;
        syncLabelTouchActive = false;
        clearSyncImage(syncCompareOriginalImage);
        clearSyncImage(syncCompareCompareImage);
        if (syncCompareOverlay != null && syncOverlayLayoutListener != null) {
            syncCompareOverlay.removeOnLayoutChangeListener(syncOverlayLayoutListener);
        }
        syncOverlayLayoutListener = null;
        if (syncCompareOriginalPanel != null && syncOriginalPanelLayoutListener != null) {
            syncCompareOriginalPanel.removeOnLayoutChangeListener(syncOriginalPanelLayoutListener);
        }
        if (syncCompareComparePanel != null && syncComparePanelLayoutListener != null) {
            syncCompareComparePanel.removeOnLayoutChangeListener(syncComparePanelLayoutListener);
        }
        syncOriginalPanelLayoutListener = null;
        syncComparePanelLayoutListener = null;
        syncCompareOverlay = null;
        syncCompareOriginalPanel = null;
        syncCompareOriginalImage = null;
        syncCompareComparePanel = null;
        syncCompareCompareImage = null;
        if (syncCompareControls != null && syncControlsLayoutListener != null) {
            syncCompareControls.removeOnLayoutChangeListener(syncControlsLayoutListener);
        }
        syncControlsLayoutListener = null;
        syncCompareDivider = null;
        syncDividerLineA = null;
        syncDividerLineB = null;
        syncCompareControls = null;
        syncSwapButton = null;
        syncPagingButton = null;
        syncFitModeButton = null;
        syncCompareToggleButton = null;
        syncPageLabelFirst = null;
        syncPageLabelSecond = null;
        syncGestureInComparePanel = false;
        syncControlsPositionPosted = false;
        syncComparePageIndex = -1;
        syncPagingAnchorMain = -1;
        syncPagingAnchorCompare = -1;

        // 清理 WebView 资源
        if (ebookWebView != null) {
            ebookWebView.loadUrl("about:blank");
            ebookWebView.clearHistory();
            ebookWebView.destroy();
            ebookWebView = null;
        }

        // 清理PDF资源
        try {
            // 先释放连续滚动适配器（关闭串行渲染线程）
            if (pdfAdapter != null) {
                pdfAdapter.release();
                pdfAdapter = null;
            }
            if (currentPdfPage != null) {
                currentPdfPage.close();
            }
            if (pdfRenderer != null) {
                pdfRenderer.close();
            }
            if (reusableBitmap != null && !reusableBitmap.isRecycled()) {
                reusableBitmap.recycle();
            }
            if (pdfPageCache != null) {
                pdfPageCache.evictAll();
            }
        } catch (Exception e) {
            // 释放阶段：部分资源可能已关闭或未初始化，不影响退出，仅记录
            Log.e(TAG, "释放 PDF 资源失败", e);
        }
    }

    private void loadDoublePage() {
        int totalPages = comic.getTotalPages();

        // 安全网：确保 currentPageIndex 在有效范围内
        if (currentPageIndex < 0) currentPageIndex = 0;
        if (currentPageIndex >= totalPages) currentPageIndex = totalPages - 1;
        // 双页模式：确保右页存在（currentPageIndex + 1 < totalPages）
        if (currentPageIndex + 1 >= totalPages) {
            currentPageIndex = Math.max(0, totalPages - 2);
        }

        // 隐藏单页视图，显示双页视图
        comicImageView.setVisibility(View.GONE);
        doublePageLayout.setVisibility(View.VISIBLE);

        // 加载左侧页面
        if (currentPageIndex >= 0 && currentPageIndex < totalPages) {
            String leftImagePath = comic.getImagePaths().get(currentPageIndex);
            if (isLeftToRightOrder) {
                loadImage(leftImagePath, comicImageLeftView);
            } else {
                loadImage(leftImagePath, comicImageRightView);
            }
        } else {
            // 如果没有图片，清空对应视图
            if (isLeftToRightOrder) {
                comicImageLeftView.setImageDrawable(null);
            } else {
                comicImageRightView.setImageDrawable(null);
            }
        }

        // 加载右侧页面
        if (currentPageIndex + 1 >= 0 && currentPageIndex + 1 < totalPages) {
            String rightImagePath = comic.getImagePaths().get(currentPageIndex + 1);
            if (isLeftToRightOrder) {
                loadImage(rightImagePath, comicImageRightView);
            } else {
                loadImage(rightImagePath, comicImageLeftView);
            }
        } else {
            // 如果没有下一张图片，清空右侧视图
            if (isLeftToRightOrder) {
                comicImageRightView.setImageDrawable(null);
            } else {
                comicImageLeftView.setImageDrawable(null);
            }
        }

        // 确保应用正确的背景模式
        applyBackgroundMode(isDarkMode);

        // 双页翻页后同步顶部标题（文件名+文件夹名）
        updateTitleDisplay();
    }

    private void loadImage(String imagePath, PhotoView imageView) {
        // 添加淡入动画
        Animation fadeIn = new AlphaAnimation(0.0f, 1.0f);
        fadeIn.setDuration(300); // 300毫秒淡入

        // 先清除之前的图片，避免闪烁
        imageView.setImageDrawable(null);

        Glide.with(this)
                .load(imagePath)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                // 双页模式下单图占半屏宽，按整屏宽上限解码即可，避免加载原图撑爆内存
                .override(getResources().getDisplayMetrics().widthPixels, Target.SIZE_ORIGINAL)
                .dontAnimate() // 禁用Glide默认动画，使用自定义动画
                .listener(new com.bumptech.glide.request.RequestListener<android.graphics.drawable.Drawable>() {
                    @Override
                    public boolean onLoadFailed(@androidx.annotation.Nullable com.bumptech.glide.load.engine.GlideException e, Object model, com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target, boolean isFirstResource) {
                        return false;
                    }

                    @Override
                    public boolean onResourceReady(android.graphics.drawable.Drawable resource, Object model, com.bumptech.glide.request.target.Target<android.graphics.drawable.Drawable> target, com.bumptech.glide.load.DataSource dataSource, boolean isFirstResource) {
                        // 图片加载完成后执行淡入动画
                        imageView.startAnimation(fadeIn);
                        return false;
                    }
                })
                .into(imageView);
    }

    // 预加载图片方法
    private void preloadImage(String imagePath) {
        if (imagePath != null) {
            Glide.with(this)
                    .load(imagePath)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .override((int) (getResources().getDisplayMetrics().widthPixels * 2f), Target.SIZE_ORIGINAL)
                    .preload();
        }
    }

    private void toggleDarkMode() {
        isDarkMode = !isDarkMode;
        // 切换日/夜间：清空阅读区自定义主题色（背景+文字），恢复默认
        comicStorage.saveReaderBgColor(-1);
        comicStorage.saveReaderTextColor(-1);
        applyBackgroundMode(isDarkMode);
        comicStorage.saveDarkModeSetting(isDarkMode);
        updateThemeButtonText();
        // EPUB/MOBI 需要刷新 WebView 内容以应用新的背景色
        if (ebookContent != null) {
            loadEbookChapter(currentPageIndex);
        }
    }

    private void toggleSettingsMenu() {
        isSettingsMenuVisible = !isSettingsMenuVisible;
        if (isSettingsMenuVisible) {
            // 隐藏其他菜单
            hideMoreMenu();
            // 确保设置菜单显示在最前面
            settingsMenu.bringToFront();
            settingsMenu.setVisibility(View.VISIBLE);
            // 强制测量布局以获取实际高度
            settingsMenu.measure(View.MeasureSpec.makeMeasureSpec(settingsMenu.getWidth(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            final int menuHeight = settingsMenu.getMeasuredHeight();
            settingsMenu.animate()
                    .translationY(0)
                    .setDuration(300)
                    .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                    .start();
        } else {
            // 强制测量布局以获取实际高度
            settingsMenu.measure(View.MeasureSpec.makeMeasureSpec(settingsMenu.getWidth(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            final int menuHeight = settingsMenu.getMeasuredHeight();
            settingsMenu.animate()
                    .translationY(menuHeight)
                    .setDuration(300)
                    .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                    .withEndAction(() -> {
                        settingsMenu.setVisibility(View.GONE);
                    })
                    .start();
        }
    }

    private void toggleMoreMenu() {
        isMoreMenuVisible = !isMoreMenuVisible;
        if (isMoreMenuVisible) {
            // 隐藏其他菜单
            hideSettingsMenu();
            // 确保更多菜单显示在最前面
            moreMenu.bringToFront();
            moreMenu.setVisibility(View.VISIBLE);
            moreMenu.setAlpha(0f);
            moreMenu.animate()
                    .alpha(1f)
                    .setDuration(200)
                    .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                    .start();
        } else {
            hideMoreMenu();
        }
    }

    private void hideSettingsMenu() {
        if (isSettingsMenuVisible) {
            isSettingsMenuVisible = false;
            // 确保设置菜单在动画过程中也显示在最前面
            settingsMenu.bringToFront();
            settingsMenu.animate()
                    .translationY(320)
                    .setDuration(300)
                    .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                    .withEndAction(() -> {
                        settingsMenu.setVisibility(View.GONE);
                    })
                    .start();
        }
    }

    private void hideMoreMenu() {
        if (isMoreMenuVisible) {
            isMoreMenuVisible = false;
            moreMenu.animate()
                    .alpha(0f)
                    .setDuration(200)
                    .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                    .withEndAction(() -> {
                        moreMenu.setVisibility(View.GONE);
                    })
                    .start();
        }
    }

    private void setDoublePageMode(boolean doublePageMode) {
        // EPUB/MOBI 使用 WebView 加载，不支持双页模式
        if (doublePageMode && comic.isEbook()) {
            FileUtils.makeText(this, "EPUB/MOBI 电子书格式不支持双页模式");
            return;
        }

        isDoublePageMode = doublePageMode;

        if (isDoublePageMode) {
            // 不再强制 currentPageIndex 为偶数（允许奇数页作为左页，右页可空白）
        }

        // 根据显示模式设置布局方向和参数
        applyDisplayModeSettings();

        // 确保正确更新视图可见性
        if (isDoublePageMode) {
            // 双页模式：隐藏 ViewPager2，显示双页布局
            if (comicViewPager != null) {
                comicViewPager.setVisibility(View.GONE);
            }
            comicImageView.setVisibility(View.GONE);
            doublePageLayout.setVisibility(View.VISIBLE);
        } else {
            // 单页模式：显示 ViewPager2，隐藏其他
            if (comicViewPager != null && readerPagerAdapter != null) {
                comicViewPager.setVisibility(View.VISIBLE);
                doublePageLayout.setVisibility(View.GONE);
                ebookWebView.setVisibility(View.GONE);
                comicViewPager.setCurrentItem(currentPageIndex, false);
            } else {
                // ViewPager2 未初始化时，用原来的单页视图
                comicImageView.setVisibility(View.VISIBLE);
                doublePageLayout.setVisibility(View.GONE);
            }
        }

        // 双页模式才需要 loadCurrentPage（单页由 ViewPager2 Adapter 处理）
        if (isDoublePageMode) {
            loadCurrentPage();
        } else {
            // 单页模式：更新页码显示
            updatePageInfo();
            updateProgressBar();
        }

        // 保存设置
        comicStorage.saveReadingMode(isDoublePageMode);
    }

    private void applyDisplayModeSettings() {
        // 根据显示模式设置布局方向和参数
        if (displayMode == 0) {
            // 左右模式
            doublePageLayout.setOrientation(LinearLayout.HORIZONTAL);
            // 设置左右模式下两个 PhotoView 的布局参数
            LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            comicImageLeftView.setLayoutParams(leftParams);
            comicImageRightView.setLayoutParams(rightParams);
        } else {
            // 上下模式
            doublePageLayout.setOrientation(LinearLayout.VERTICAL);
            // 设置上下模式下两个 PhotoView 的布局参数
            LinearLayout.LayoutParams topParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
            LinearLayout.LayoutParams bottomParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
            comicImageLeftView.setLayoutParams(topParams);
            comicImageRightView.setLayoutParams(bottomParams);
        }
    }

    private void setDisplayMode(int mode) {
        displayMode = mode;
        
        // 根据显示模式设置布局方向
        if (displayMode == 0) {
            // 左右模式
            doublePageLayout.setOrientation(LinearLayout.HORIZONTAL);
            // 设置左右模式下两个 PhotoView 的布局参数
            LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            comicImageLeftView.setLayoutParams(leftParams);
            comicImageRightView.setLayoutParams(rightParams);
        } else {
            // 上下模式
            doublePageLayout.setOrientation(LinearLayout.VERTICAL);
            // 设置上下模式下两个 PhotoView 的布局参数
            LinearLayout.LayoutParams topParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
            LinearLayout.LayoutParams bottomParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1);
            comicImageLeftView.setLayoutParams(topParams);
            comicImageRightView.setLayoutParams(bottomParams);
        }
        
        // 如果当前是双页模式，重新加载页面
        if (isDoublePageMode) {
            loadCurrentPage();
        }
        
        // 保存设置
        comicStorage.saveDisplayMode(displayMode);

        // 切换显示模式时，重新加载该模式对应的阅读顺序
        isLeftToRightOrder = !comicStorage.loadReadingOrder(displayMode);

        // 显示模式改变时，同步更新阅读顺序按钮文案
        updateReadingOrderButtonTexts();
    }

    private void setDoublePageFlipCount(int flipCount) {
        doublePageFlipCount = flipCount;
        updateFlipCountButtons();
        comicStorage.saveDoublePageFlipCount(flipCount);
    }

    private void applySegState(Button button, boolean selected) {
        button.setBackgroundResource(selected ? R.drawable.seg_active : R.drawable.seg_inactive);
    }

    private void updateFlipCountButtons() {
        applySegState(flipCountOneButton, doublePageFlipCount == 0);
        applySegState(flipCountTwoButton, doublePageFlipCount == 1);
    }

    // 边界翻页提示上下章：单按钮开关（开启/关闭），沿用原「自动旋转」单按钮的样式
    private void setupAutoNextChapterSwitch() {
        if (autoNextChapterButton == null) return;
        autoNextChapterButton.setOnClickListener(v -> {
            autoNextChapterEnabled = !autoNextChapterEnabled;
            comicStorage.saveAutoNextChapter(autoNextChapterEnabled);
            updateSettingsMenuButtons();
        });
    }

    private void setPageOrder(boolean leftToRight) {
        isLeftToRightOrder = leftToRight;
        if (isDoublePageMode) {
            loadCurrentPage();
        }

        // 保存设置
        comicStorage.saveReadingOrder(!isLeftToRightOrder, displayMode);
    }

    private void setPageNumberPosition(int position) {
        pageNumberPosition = position;
        applyPageNumberPosition();
        comicStorage.savePageNumberPosition(pageNumberPosition);
    }

    private void applyPageNumberPosition() {
        // 上边：显示顶部页码，隐藏底部页码
        // 下边：显示底部页码，隐藏顶部页码
        // 关闭：全部隐藏
        boolean navVisible = isNavigationVisible;

        // 顶部页码：动态调整锚点，防止导航栏隐藏后 RelativeLayout 回退到顶部
        pageInfoDisplay.setVisibility(pageNumberPosition == 0 ? View.VISIBLE : View.GONE);
        RelativeLayout.LayoutParams topLp = (RelativeLayout.LayoutParams) pageInfoDisplay.getLayoutParams();
        topLp.removeRule(RelativeLayout.BELOW);
        topLp.removeRule(RelativeLayout.ALIGN_PARENT_TOP);
        if (navVisible) {
            topLp.addRule(RelativeLayout.BELOW, R.id.top_navigation);
            // 顶栏自身已含状态栏让位（applyTopNavigationStatusBarInset），这里不再叠加边距
            topLp.topMargin = 0;
        } else {
            topLp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            // ★顶栏隐藏时页码行贴屏幕顶，但它必须让开系统状态栏 —— 让位量取**状态栏高度**，
            //   而不是「顶部位置」补偿值：顶部位置只推正文，页码行始终原地可见。
            topLp.topMargin = statusBarVisible ? getStatusBarHeight() : 0;
        }
        pageInfoDisplay.setLayoutParams(topLp);

        // 底部页码：动态调整锚点
        // ★底部页码行不参与「顶部位置」补偿（贴的是屏幕底部 / 底栏上沿），任何情况下都完整可见
        if (bottomPageInfoDisplay != null) {
            bottomPageInfoDisplay.setVisibility(pageNumberPosition == 1 ? View.VISIBLE : View.GONE);
            RelativeLayout.LayoutParams bottomLp = (RelativeLayout.LayoutParams) bottomPageInfoDisplay.getLayoutParams();
            bottomLp.removeRule(RelativeLayout.ABOVE);
            bottomLp.removeRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            if (navVisible) {
                bottomLp.addRule(RelativeLayout.ABOVE, R.id.bottom_menu);
            } else {
                bottomLp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
            }
            bottomPageInfoDisplay.setLayoutParams(bottomLp);
        }
        // 页码行锚点/状态栏让位都变了：同步比较控制条跟着重算位置
        updateSyncControlsPosition();
    }

    private void updateThemeButtonText() {
        themeButton.setText(isDarkMode ? "日间" : "夜间");
        // 按钮背景统一蓝底（与主页多选底部按钮样式一致），不随夜间模式变黑
        themeButton.setBackgroundResource(R.drawable.batch_button_bg);
        // 太阳（切到日间）用白色，月亮（切到夜间）用浅黄；均不随昼夜变黑
        int themeIconRes = isDarkMode ? R.drawable.ic_sun : R.drawable.ic_night;
        int themeIconColor = isDarkMode ? Color.WHITE : Color.parseColor("#FFE082");
        Drawable themeIcon = ContextCompat.getDrawable(this, themeIconRes);
        if (themeIcon != null) {
            themeIcon.mutate();
            themeIcon.setColorFilter(themeIconColor, PorterDuff.Mode.SRC_IN);
            themeButton.setCompoundDrawablesWithIntrinsicBounds(null, themeIcon, null, null);
        }
    }

    private void updateSettingsMenuButtons() {
        applySegState(singlePageModeButton, !isDoublePageMode);
        applySegState(doublePageModeButton, isDoublePageMode);

        // 根据显示模式更新阅读顺序按钮文案
        updateReadingOrderButtonTexts();

        applySegState(leftToRightButton, isLeftToRightOrder);
        applySegState(rightToLeftButton, !isLeftToRightOrder);

        // 边界翻页提示上下章：单按钮开关状态同步（沿用原「自动旋转」单按钮的样式）
        applySegState(autoNextChapterButton, autoNextChapterEnabled);
        autoNextChapterButton.setText(autoNextChapterEnabled ? "开启" : "关闭");

        // 旋转：自动 / 关闭 / 手动 —— 三选一高亮，当前档位置亮、其余置灰
        if (rotateAutoButton != null && rotateOffButton != null && rotateManualButton != null) {
            applySegState(rotateAutoButton, rotateMode == ComicStorage.ROTATE_MODE_AUTO);
            applySegState(rotateOffButton, rotateMode == ComicStorage.ROTATE_MODE_OFF);
            applySegState(rotateManualButton, rotateMode == ComicStorage.ROTATE_MODE_MANUAL);
            // 「手动」按钮文案随档位变：没选中它就是个档位名「手动」；
            // 选中后改成当前朝向（「竖屏」/「横屏」）—— 与「系统状态栏」按钮同口径，
            // 按钮显示的是**当前状态**而不是「点了会变成什么」，再点一次就切到另一边。
            rotateManualButton.setText(rotateMode != ComicStorage.ROTATE_MODE_MANUAL ? "手动"
                    : (comicStorage.loadReaderManualOrientation()
                            == ComicStorage.ROTATE_ORIENTATION_LANDSCAPE ? "横屏" : "竖屏"));
        }

        // 系统状态栏显隐
        if (statusBarButton != null) {
            applySegState(statusBarButton, statusBarVisible);
            statusBarButton.setText(statusBarVisible ? "显示" : "隐藏");
        }

        // 显示模式：当前选中按钮高亮，其余置灰
        applySegState(displayModeVerticalButton, displayMode == 0);
        applySegState(displayModeHorizontalButton, displayMode == 1);

        // 页码位置：当前选中按钮高亮，其余置灰
        applySegState(pageNumberTopButton, pageNumberPosition == 0);
        applySegState(pageNumberBottomButton, pageNumberPosition == 1);
        applySegState(pageNumberOffButton, pageNumberPosition == 2);

        // 亮度-跟随系统按钮状态
        updateBrightnessFollowSystemButton();

        // 更新翻页模式按钮状态
        if (pageModeClassicButton != null && pageModeFullButton != null && pageModeLeftRightButton != null) {
            applySegState(pageModeClassicButton, pageMode == 0);
            applySegState(pageModeFullButton, pageMode == 1);
            applySegState(pageModeLeftRightButton, pageMode == 2);
        }

        // 更新双页翻页数量按钮状态
        updateFlipCountButtons();

        // 以下设置项只在双页模式下显示
        int visibility = isDoublePageMode ? View.VISIBLE : View.GONE;
        if (flipCountLayout != null) flipCountLayout.setVisibility(visibility);
        if (displayModeLayout != null) displayModeLayout.setVisibility(visibility);
        if (readingOrderLayout != null) readingOrderLayout.setVisibility(visibility);

        // 阅读模式行（单页/多页/连续）始终可见：
        // - PDF 连续滚动时仍显示此行，由「单页/多页」按钮负责切换回分页（PDF 连续功能已并入「连续」按钮）
        // - 图片漫画 / 电子书 始终显示（图片漫画连续模式下仍需保留此行以切回分页；电子书点击连续会提示不支持）
        if (pageModeLayout != null) pageModeLayout.setVisibility(View.VISIBLE);
        // 连续滚动模式（PDF 连续 或 图片 Webtoon）下，隐藏双页专属子项
        if (isContinuousMode()) {
            if (flipCountLayout != null) flipCountLayout.setVisibility(View.GONE);
            if (displayModeLayout != null) displayModeLayout.setVisibility(View.GONE);
            if (readingOrderLayout != null) readingOrderLayout.setVisibility(View.GONE);
        }
        // 阅读模式行三按钮高亮：单页 / 多页 / 连续
        if (singlePageModeButton != null && doublePageModeButton != null && continuousModeButton != null) {
            applySegState(singlePageModeButton, !isContinuousMode() && !isDoublePageMode);
            applySegState(doublePageModeButton, !isContinuousMode() && isDoublePageMode);
            applySegState(continuousModeButton, isContinuousMode());
        }
    }

    private void updateReadingOrderButtonTexts() {
        // 根据显示模式设置阅读顺序按钮的文案
        // 左右模式：左→右 / 右→左
        // 上下模式：上→下 / 下→上
        boolean isVertical = (displayMode == 1);
        if (isVertical) {
            leftToRightButton.setText("从上往下 ↓");
            rightToLeftButton.setText("从下往上 ↑");
        } else {
            leftToRightButton.setText("从左往右 →");
            rightToLeftButton.setText("从右往左 ←");
        }
    }

    private void updateBrightnessFollowSystemButton() {
        if (brightnessFollowSystemButton == null) return;
        float saved = comicStorage.loadBrightnessValue();
        boolean isFollowSystem = (saved <= 0f);
        brightnessFollowSystemButton.setBackgroundResource(
                isFollowSystem ? R.drawable.seg_active : R.drawable.seg_inactive);
    }

    private void toggleDoublePageMode() {
        isDoublePageMode = !isDoublePageMode;

        // 切换视图可见性（无论PDF还是图片都要处理）
        if (isDoublePageMode) {
            // 切换到双页模式：显示双页布局，隐藏单页视图
            comicImageView.setVisibility(View.GONE);
            doublePageLayout.setVisibility(View.VISIBLE);
            // 如果当前是最后一页（右页不存在），回退一页
            if (currentPageIndex + 1 >= comic.getTotalPages()) {
                currentPageIndex = Math.max(0, currentPageIndex - 1);
            }
        } else {
            // 切换回单页模式：显示单页视图，隐藏双页布局
            comicImageView.setVisibility(View.VISIBLE);
            doublePageLayout.setVisibility(View.GONE);
            // 确保当前页在有效范围内
            if (currentPageIndex >= comic.getTotalPages()) {
                currentPageIndex = comic.getTotalPages() - 1;
            }
        }

        loadCurrentPage();
    }

    private void togglePageOrder() {
        isLeftToRightOrder = !isLeftToRightOrder;
        if (isDoublePageMode) {
            loadCurrentPage();
        }
    }

    private void updatePageInfo() {
        if (isDoublePageMode) {
            // 多页模式：根据阅读顺序调整页码显示，但保持"左"和"右"标签不变
            int firstPage = currentPageIndex + 1;
            int secondPage = currentPageIndex + 2;
            if (secondPage > comic.getTotalPages()) {
                secondPage = firstPage; // 如果没有下一页，两边都显示同一页
            }

            // 根据显示模式决定文案：左右模式用"左/右"，上下模式用"上/下"
            boolean isVerticalDisplay = (displayMode == 1);
            String firstLabel = isVerticalDisplay ? "上" : "左";
            String secondLabel = isVerticalDisplay ? "下" : "右";

            String doublePageInfo;
            if (isLeftToRightOrder) {
                // 从左往右：第一页在前，第二页在后
                doublePageInfo = String.format("%s：第%d页 / %s：第%d页 / 共%d页",
                        firstLabel, firstPage, secondLabel, secondPage, comic.getTotalPages());
            } else {
                // 从右往左：第二页在前，第一页在后
                doublePageInfo = String.format("%s：第%d页 / %s：第%d页 / 共%d页",
                        firstLabel, secondPage, secondLabel, firstPage, comic.getTotalPages());
            }

            // 更新顶部和底部页码显示
            if (bottomMenuPageInfoTextView != null) {
                bottomMenuPageInfoTextView.setText(doublePageInfo);
            }
            if (bottomPageInfoText != null) {
                bottomPageInfoText.setText(doublePageInfo);
            }
        } else {
            // 单页模式：统一显示"第 X/Y 页"
            String pageInfo = "第" + (currentPageIndex + 1) + "/" + comic.getTotalPages() + "页";
            if (bottomMenuPageInfoTextView != null) {
                bottomMenuPageInfoTextView.setText(pageInfo);
            }
            if (bottomPageInfoText != null) {
                bottomPageInfoText.setText(pageInfo);
            }
        }
        updateFavoriteStar();
        // 同步比较：页码一变（点击 / 横滑 / 进度条 / 目录 / 缩略图总览）两窗内容一起换
        if (syncCompareEnabled) {
            updateSyncComparePages();
            // 页码标签跟「位置」走：即使对比漫画对象还没就绪（updateSyncComparePages 早退），
            // 主漫画这一侧的标签也必须跟着翻页刷新
            updateSyncPageLabels();
        }
    }

    /** 同步顶部/底部页码行收藏星标状态：实心金黄=已收藏，描边（随昼夜文字色）=未收藏；电子书隐藏。 */
    private void updateFavoriteStar() {
        if (comic == null) return;
        boolean isEbook = comic.isEbook();
        boolean fav = !isEbook && comicStorage.isPageFavorited(comic.getPath(), currentPageIndex);
        int borderColor = pageInfoTextColor; // 未收藏：与页码文字同色（昼夜/自定义色均清晰）
        int fillColor = 0xFFFFD700;          // 已收藏：实心金黄
        ImageButton[] stars = {favoriteStarTop, favoriteStarBottom};
        for (ImageButton star : stars) {
            if (star == null) continue;
            star.setVisibility(isEbook ? View.GONE : View.VISIBLE);
            if (fav) {
                star.setImageResource(R.drawable.ic_star);
                star.setColorFilter(fillColor);
            } else {
                star.setImageResource(R.drawable.ic_star_border);
                star.setColorFilter(borderColor);
            }
        }
    }

    /** 切换当前页的收藏状态（电子书不提供单页收藏）。 */
    private void togglePageFavorite() {
        if (comic == null || comic.isEbook()) return;
        String path = comic.getPath();
        if (comicStorage.isPageFavorited(path, currentPageIndex)) {
            comicStorage.removePageFavorite(path, currentPageIndex);
        } else {
            String name = comic.getTitle();
            if (name == null || name.isEmpty()) name = getImageNameFromPath(path);
            String shelfName = resolveShelfName(sourceShelfId);
            comicStorage.addPageFavorite(new PageFavorite(path, currentPageIndex, name, shelfName, System.currentTimeMillis()));
        }
        updateFavoriteStar();
    }

    /** 由来源书架 id 解析书架展示名；首页/全部漫画（id 为空）或找不到时返回「首页」。 */
    private String resolveShelfName(String shelfId) {
        if (shelfId == null || shelfId.isEmpty()) return "首页";
        try {
            for (BookShelf s : comicStorage.loadBookshelves()) {
                if (shelfId.equals(s.getId())) {
                    String n = s.getName();
                    return (n == null || n.isEmpty()) ? "首页" : n;
                }
            }
        } catch (Exception ignored) {
        }
        return "首页";
    }

    // 从路径中提取图片名称
    private String getImageNameFromPath(String path) {
        File file = new File(path);
        return file.getName();
    }

    // ==================== 边界翻页提示打开上下章 ====================

    /** 是否已处于最后一页（无法再向下翻） —— 与 showNextPage 各分支判定保持一致 */
    private boolean isAtLastPage() {
        int total = comic.getTotalPages();
        if (total <= 0) return true;
        if (isDoublePageMode && !comic.isPdf() && !comic.isEbook()) {
            int flipCount = doublePageFlipCount == 0 ? 1 : 2;
            int nextIndex = currentPageIndex + flipCount;
            return nextIndex + 1 >= total; // 双页模式：右页不存在则已到末页
        }
        return currentPageIndex >= total - 1;
    }

    /**
     * 是否「停在末页」—— 读完与否的判定口径。
     *
     * <p>比 {@link #isAtLastPage()} 宽一层：后者只答「还能不能再向下一页」，是给翻页边界提示用的；
     * 而连续滚动模式的末尾整屏会一次显示最后 2~3 页，页码（首格可见项）停在 {@code total-3}，
     * {@code isAtLastPage()} 恒为 false。这里按「视口是否还能继续向下滚」判定：
     * 滚不动了就是停在末页。分页 / 双页模式与 {@code isAtLastPage()} 完全等价。</p>
     */
    private boolean isAtBookEnd() {
        if (comic == null) return false;
        int total = comic.getTotalPages();
        if (total <= 0) return false;
        if (isContinuousMode() && pdfScrollRecycler != null) {
            // 还能向下滚 ⇒ 后面还有内容，没到末页
            if (pdfScrollRecycler.canScrollVertically(1)) return false;
            // 内容不足一屏时 canScrollVertically(1) 恒 false，不能只靠它判「到底」，
            // 再要求「最后一项已可见」（尚未布局完时 findLastVisible 会是 -1，不会误判）
            return pdfScrollLayoutManager == null
                    || pdfScrollLayoutManager.findLastVisibleItemPosition() >= total - 1;
        }
        return isAtLastPage();
    }

    /** 是否已处于第一页（无法再向上翻） —— 与 showPreviousPage 各分支判定保持一致 */
    private boolean isAtFirstPage() {
        if (isDoublePageMode && !comic.isPdf() && !comic.isEbook()) {
            int flipCount = doublePageFlipCount == 0 ? 1 : 2;
            int target = currentPageIndex - flipCount;
            return target < 0; // 双页模式：上翻会越界则已到首页
        }
        return currentPageIndex <= 0;
    }

    // ==================== 文件信息（更多菜单入口） ====================

    /**
     * 「更多 → 文件信息」：列出目录名称、总页数与漫画所在目录位置，并提供「用其他应用打开」入口。
     * <p>图片漫画的 path 本身就是目录；PDF / EPUB / MOBI 是单个文件，取它所在的父目录作为「漫画所在目录」。</p>
     */
    private void showFileInfo() {
        if (comic == null) return;
        File src = new File(comic.getPath());
        File dir = src.isDirectory() ? src : src.getParentFile();
        final String dirPath = dir != null ? dir.getAbsolutePath() : comic.getPath();
        String dirName = dir != null ? dir.getName() : "";
        if (dirName == null || dirName.isEmpty()) dirName = dirPath;
        int total = comic.getTotalPages();
        boolean ebook = comic.isEbook();
        String countText = total > 0 ? (total + (ebook ? " 章" : " 页")) : "未知";

        float density = getResources().getDisplayMetrics().density;
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(18 * density);
        int padV = Math.round(4 * density);
        body.setPadding(padH, padV, padH, padV);
        addFileInfoRow(body, "目录名称", dirName, density);
        addFileInfoRow(body, ebook ? "章节数" : "总页数", countText, density);
        addFileInfoRow(body, "目录位置", dirPath, density);

        GlassDialogs.show(this, isDarkMode, "文件信息", body,
                "在文件管理器中打开", () -> openInFileManager(),
                "用其他应用打开", () -> openWithOtherApp());
    }

    /** 文件信息弹框里的一行「标签 + 值」；值可长按选中复制（目录位置常需要拷出去用） */
    private void addFileInfoRow(LinearLayout parent, String label, String value, float density) {
        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTextSize(12);
        labelView.setTextColor(isDarkMode ? 0xFF9E9E9E : 0xFF757575);
        labelView.setPadding(0, Math.round(8 * density), 0, 0);
        parent.addView(labelView);

        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setTextSize(15);
        valueView.setTextColor(isDarkMode ? 0xFFEDEDED : 0xFF333333);
        valueView.setLineSpacing(4, 1);
        valueView.setTextIsSelectable(true);
        parent.addView(valueView);
    }

    /**
     * 「选择打开方式」兜底列出的文件管理器包名 —— 只要装了就会出现在列表里（最后一个来源）。
     * <p>★这里的每个包都必须同时写进 AndroidManifest 的 &lt;queries&gt;，否则 targetSdk 33 的
     * 包可见性会把它们藏起来（getLaunchIntentForPackage 直接返回 null），
     * 表现就是「明明装了 MT 管理器，列表里却没有」。</p>
     */
    private static final String[] KNOWN_FILE_MANAGER_PACKAGES = {
            "bin.mt.plus",                        // MT 管理器
            "bin.mt.plus.canary",                 // MT 管理器（共存版）
            "com.estrongs.android.pop",           // ES 文件浏览器
            "com.rhmsoft.fm",                     // 文件管理器+
            "com.mixplorer",                      // MiXplorer
            "me.zhanghai.android.files",          // 质感文件
            "com.lonelycatgames.Xplore",          // X-plore
            "com.speedsoftware.rootexplorer",     // Root Explorer
            "com.ghisler.android.TotalCommander", // Total Commander
            "com.android.documentsui",            // 系统「文件」
            "com.android.fileexplorer",           // 小米 / 红米
            "com.mi.android.globalFileexplorer",  // 小米国际版
            "com.huawei.hidisk",                  // 华为
            "com.hihonor.filemanager",            // 荣耀
            "com.coloros.filemanager",            // OPPO / 一加 / realme
            "com.oplus.filemanager",              // 一加 / realme（新版）
            "com.vivo.filemanager",               // vivo
            "com.sec.android.app.myfiles",        // 三星
            "com.mediatek.filemanager"            // 部分 MTK 机型
    };

    /**
     * <b>系统自带</b>文件管理器的包名，按优先级排列（不含 MT / ES 这类第三方）。
     * <p>「在文件管理器中打开」直接拿这张表逐个试 —— 显式包名 + 桌面入口，
     * 一次只启动一个应用，<b>不弹任何选择界面</b>。</p>
     * <p>★新增条目时同样要同步写进 AndroidManifest 的 &lt;queries&gt;。</p>
     */
    private static final String[] SYSTEM_FILE_MANAGER_PACKAGES = {
            "com.android.fileexplorer",           // 小米 / 红米（MIUI、HyperOS）
            "com.mi.android.globalFileexplorer",  // 小米国际版
            "com.android.documentsui",            // AOSP「文件」
            "com.huawei.hidisk",                  // 华为
            "com.hihonor.filemanager",            // 荣耀
            "com.coloros.filemanager",            // OPPO / 一加 / realme（ColorOS）
            "com.oplus.filemanager",              // OPPO / 一加 / realme（新版）
            "com.vivo.filemanager",               // vivo
            "com.sec.android.app.myfiles",        // 三星「我的文件」
            "com.mediatek.filemanager"            // 部分 MTK 机型
    };

    /**
     * 启动系统文件管理器的结果。值越大越好 —— 调用方据此决定要不要把路径塞给用户兜底。
     */
    private static final int START_FILE_MANAGER_NONE = 0;   // 一个都没拉起来
    private static final int START_FILE_MANAGER_HOME = 1;   // 起来了，但只能到它自己的首页
    private static final int START_FILE_MANAGER_EXACT = 2;  // 带着目录起来的

    /** 「选择打开方式」里的一项：一个能打开目录的应用 + 它的启动 intent 链 */
    private static class DirAppEntry {
        final String label;
        final Drawable icon;
        /**
         * 依次尝试的启动 intent（<b>显式组件</b>，不会弹系统选择框）。
         * <p>为什么是链：类名可能因版本 / 共存版 / 精简版而不一样，第一条抛
         * ActivityNotFoundException 就自动退到下一条；最后一条通常是「只开首页」的兜底。</p>
         */
        final List<Intent> intents;
        /** true = 能直接定位到该目录；false = 只能打开该应用，之后要用户自己进目录 */
        final boolean exact;

        DirAppEntry(String label, Drawable icon, List<Intent> intents, boolean exact) {
            this.label = label;
            this.icon = icon;
            this.intents = intents;
            this.exact = exact;
        }
    }

    /**
     * 「在文件管理器中打开」：<b>直接启动系统自带的文件管理器</b>，不走任何选择界面。
     *
     * <p>目标是「漫画所在目录」：图片漫画的 path 本身就是目录，PDF / EPUB / MOBI 取父目录。
     * 启动顺序：系统文件管理器（见 {@link #SYSTEM_FILE_MANAGER_PACKAGES}）→ 系统「文件」应用
     * → 都找不到才退到选择器 / 自绘列表。</p>
     */
    private void openInFileManager() {
        if (comic == null) return;
        File src = new File(comic.getPath());
        if (!src.exists()) {
            FileUtils.makeText(this, "文件不存在，可能已被移动或删除");
            return;
        }
        // PDF / EPUB / MOBI 是单个文件 → 用它所在的父目录；图片漫画本身是目录
        File dir = src.isDirectory() ? src : src.getParentFile();
        if (dir == null || !dir.exists() || !dir.isDirectory()) dir = src;

        String safUri = buildSafDirectoryUriString(dir);
        Uri dirUri = safUri != null ? Uri.parse(safUri) : null;
        // ★EXTRA_INITIAL_URI 要的是 **tree uri**（content://…/tree/primary%3Axxx），
        //   不是 document uri（…/document/…）—— 前者才是 SAF 里「初始浏览位置」的正式写法，
        //   DocumentsUI 系才认；厂商文件管理器则根本不读这个 extra，见 startSystemFileManager。
        Uri treeUri = buildSafTreeUri(dir);

        // ① 直接启动系统自带的文件管理器（显式包名，一次只开一个，不弹选择器）
        if (startSystemFileManager(dir, treeUri) != START_FILE_MANAGER_NONE) return;
        // ② 系统「文件」应用的标准入口（少数 ROM 只认 MAIN + CATEGORY_APP_FILES）
        if (startAppFilesEntry(treeUri)) return;

        // ③ 这台机器一个系统文件管理器都没有（极罕见）—— 才退到选择器 / 自绘列表
        Intent target = new Intent(Intent.ACTION_VIEW);
        target.setDataAndType(Uri.fromFile(dir), "resource/folder");
        if (startSystemOpenChooser(target, dir)) return;
        List<DirAppEntry> apps = collectDirApps(dir, dirUri, null);
        if (!apps.isEmpty()) {
            showDirAppPicker(apps);
            return;
        }
        if (openWithDocumentTree(treeUri)) return;
        FileUtils.makeText(this, "没有找到文件管理器，可长按位置复制路径");
    }

    /**
     * 直接启动<b>系统自带</b>的文件管理器。
     *
     * <p>★为什么先用 {@code getLaunchIntentForPackage} 拿到<b>入口组件</b>、而不是直接发隐式的
     * {@code ACTION_VIEW + resource/folder}：后者在同一个包里常常命中多个 activity，系统会先弹一张
     * 「在 XX 内选择应用」的选择器 —— 而这里要的是<b>点一下就直接进文件管理器</b>。桌面入口是唯一、
     * 必然存在的，不会出现任何中间界面；拿到它的组件之后，再用<b>同一个组件</b>发一次带 data 的
     * VIEW —— 既不弹选择器，又有机会真的落到目标目录（见下一条）。</p>
     *
     * <p>★「打开」与「定位」在这条路上是矛盾的，这里做了两级退让：</p>
     * <ol>
     *   <li><b>先敲带目录的门</b>（{@link #tryStartWithDirectory}）：拿同一个 launcher 组件，
     *       再发一次带目录 data 的 {@code ACTION_VIEW}。系统文件管理器<b>几乎都不声明</b>
     *       {@code resource/folder} / 目录 mime 的 filter —— 所以隐式查询永远发现不了它们有这能力，
     *       但 Activity 内部常常仍会读 {@code getIntent().getData()} 当初始目录。
     *       认，就真的定位到了；不认，等同没发过、落在首页，<b>不会比原来更差</b>；</li>
     *   <li>再退桌面入口 + {@code EXTRA_INITIAL_URI}：只有 DocumentsUI 系读这个 extra，
     *       厂商 ROM 的文件管理器一律忽略；</li>
     *   <li>确认它「不声明目录 data」时，额外把路径放进剪贴板 + 一条短提示 —— 这是这种机型上
     *       唯一还能帮上忙的做法（在文件管理器里粘贴路径即可定位）。</li>
     * </ol>
     *
     * @param dir     漫画所在目录（生成带 data 的 intent 用）
     * @param treeUri SAF tree uri（可能为 null）。认 {@code EXTRA_INITIAL_URI} 的机型会直接落到该目录
     * @return {@link #START_FILE_MANAGER_NONE} / {@link #START_FILE_MANAGER_HOME} /
     * {@link #START_FILE_MANAGER_EXACT}
     */
    private int startSystemFileManager(File dir, Uri treeUri) {
        PackageManager pm = getPackageManager();
        for (String pkg : SYSTEM_FILE_MANAGER_PACKAGES) {
            Intent launch;
            try {
                launch = pm.getLaunchIntentForPackage(pkg);
            } catch (Exception e) {
                Log.e(TAG, "读取系统文件管理器入口失败: " + pkg, e);
                continue;
            }
            if (launch == null) continue;   // 没装，或 <queries> 里漏了该包
            ComponentName entry = launch.getComponent();
            // 它自己不声明「接收目录 data」，就说明「定位」这件事多半指望不上它 ——
            // 先把路径复制好，等下面真启动成功再提示（没启动成功就不提示，免得多余）
            boolean canLocate = declaresDirectoryData(entry, dir, treeUri);

            // ① 敲带目录的门
            if (dir != null && tryStartWithDirectory(entry, dir, treeUri)) {
                if (!canLocate) copyPathForLocate(dir);
                return START_FILE_MANAGER_EXACT;
            }
            // ② 退回桌面入口 + EXTRA_INITIAL_URI
            putInitialDirectory(launch, treeUri);
            if (startActivityQuietly(launch, "启动系统文件管理器失败: " + pkg)) {
                if (!canLocate) copyPathForLocate(dir);
                return START_FILE_MANAGER_HOME;
            }
        }
        return START_FILE_MANAGER_NONE;
    }

    /**
     * 用<b>同一个入口组件</b>再发一次「带目录」的 {@code ACTION_VIEW}，试着让它直接定位。
     *
     * <p>两条 data 依次试：{@code file://} + {@code resource/folder}（MT / ES / Solid / X-plore
     * 的通用约定，给的是真实路径）→ {@code content://} tree + 目录 mime（DocumentsUI 系）。
     * 这里<b>不能</b>因为「该组件没声明这些 filter」就跳过：显式组件的 data 是照传的，
     * 很多文件管理器的入口 Activity 内部会读它。</p>
     *
     * @return true = 已经用带目录的方式拉起来了（至于它是否真用了 data，应用侧无从得知）
     */
    private boolean tryStartWithDirectory(ComponentName entry, File dir, Uri treeUri) {
        if (entry == null) return false;

        Intent viaPath = new Intent(Intent.ACTION_VIEW);
        viaPath.setComponent(entry);
        viaPath.setDataAndType(Uri.fromFile(dir), "resource/folder");
        if (startActivityWithFileUri(viaPath,
                "带目录启动文件管理器失败(路径): " + entry.flattenToShortString())) {
            return true;
        }

        if (treeUri != null) {
            Intent viaSaf = new Intent(Intent.ACTION_VIEW);
            viaSaf.setComponent(entry);
            viaSaf.setDataAndType(treeUri,
                    android.provider.DocumentsContract.Document.MIME_TYPE_DIR);
            viaSaf.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (startActivityQuietly(viaSaf,
                    "带目录启动文件管理器失败(SAF): " + entry.flattenToShortString())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 这个入口自己<b>声明过</b>「接收目录 data」吗（{@code resource/folder} 或 SAF 目录 mime）。
     *
     * <p>没有声明不代表它不读 data，但意味着我们不能指望它 —— 于是额外把路径复制给用户兜底
     * （见 {@link #copyPathForLocate(File)}）。</p>
     */
    private boolean declaresDirectoryData(ComponentName entry, File dir, Uri treeUri) {
        if (entry == null) return false;
        PackageManager pm = getPackageManager();
        if (dir != null) {
            Intent byPath = new Intent(Intent.ACTION_VIEW);
            byPath.setDataAndType(Uri.fromFile(dir), "resource/folder");
            if (containsComponent(pm, byPath, entry)) return true;
        }
        if (treeUri != null) {
            Intent bySaf = new Intent(Intent.ACTION_VIEW);
            bySaf.setDataAndType(treeUri, android.provider.DocumentsContract.Document.MIME_TYPE_DIR);
            if (containsComponent(pm, bySaf, entry)) return true;
        }
        return false;
    }

    /** {@code prototype} 的接收方里有没有 {@code entry} 这个组件（查询期间关掉 file uri 检测） */
    private boolean containsComponent(PackageManager pm, Intent prototype, ComponentName entry) {
        final boolean[] found = {false};
        runWithoutFileUriExposureCheck(() -> {
            List<ResolveInfo> resolved = null;
            try {
                resolved = pm.queryIntentActivities(prototype, 0);
            } catch (Exception e) {
                Log.e(TAG, "查询可打开目录的应用失败", e);
            }
            if (resolved == null) return;
            for (ResolveInfo ri : resolved) {
                if (ri == null || ri.activityInfo == null) continue;
                if (entry.getPackageName().equals(ri.activityInfo.packageName)
                        && entry.getClassName().equals(ri.activityInfo.name)) {
                    found[0] = true;
                    return;
                }
            }
        });
        return found[0];
    }

    /**
     * 定位指望不上时的兜底：把目录路径放进剪贴板并提示一句。
     * <p>多数厂商文件管理器的地址栏 / 搜索框都认粘贴进来的绝对路径，比让用户自己一层层翻要快。</p>
     */
    private void copyPathForLocate(File dir) {
        if (dir == null) return;
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            cm.setPrimaryClip(android.content.ClipData.newPlainText("path", dir.getAbsolutePath()));
            FileUtils.makeText(this, "该文件管理器不支持定位，路径已复制，可粘贴跳转");
        } catch (Exception e) {
            Log.e(TAG, "复制目录路径失败", e);
        }
    }

    /** 系统「文件」应用的标准入口 {@code MAIN + CATEGORY_APP_FILES}：少数 ROM 只认这个 */
    private boolean startAppFilesEntry(Uri treeUri) {
        Intent files = new Intent(Intent.ACTION_MAIN);
        files.addCategory("android.intent.category.APP_FILES");
        // ★这条 filter 不带 data，绝不能 setData（带了反而不匹配），只能靠 EXTRA_INITIAL_URI
        putInitialDirectory(files, treeUri);
        return startActivityQuietly(files, "启动系统「文件」应用失败");
    }

    /**
     * 「用其他应用打开」：按<b>内容本身</b>交给别的应用（PDF → WPS / 阅读器，图片 → 看图软件…）。
     *
     * <p>★与 {@link #openInFileManager()} 的分工：那一个<b>直接启动系统自带的文件管理器</b>，
     * 不弹任何选择界面；这一个弹系统选择器，列出「能读这类文件的应用」。
     * 两个入口都留着，按需要点。</p>
     *
     * <p>弹的同样是<b>系统</b>的打开方式选择器，选中后系统直接把目标应用拉到前台，
     * 本应用退到后台 —— 不是「在本应用窗口里再读一遍」。</p>
     */
    private void openWithOtherApp() {
        if (comic == null) return;
        File src = new File(comic.getPath());
        if (!src.exists()) {
            FileUtils.makeText(this, "文件不存在，可能已被移动或删除");
            return;
        }
        boolean isDir = src.isDirectory();
        Intent target = new Intent(Intent.ACTION_VIEW);
        if (isDir) {
            // resource/folder：MT 管理器 / ES / Solid / Total Commander 这类文件管理器的通用协议，
            // 带真实路径，接手的应用能直接定位到这个目录
            target.setDataAndType(Uri.fromFile(src), "resource/folder");
        } else {
            target.setDataAndType(Uri.fromFile(src), guessShareMimeType(src));
        }
        // 补充候选用的目录：文件场景取父目录 —— 系统「文件」这类应用不响应 VIEW + mime，
        // 不补的话「用其他应用打开 PDF」时它根本不会出现在列表里
        File supplementDir = isDir ? src : src.getParentFile();
        if (startSystemOpenChooser(target, supplementDir)) return;

        // 系统选择器拉不起来（极罕见）：退回自绘列表 / 系统目录选择器，至少还能把目录交出去
        if (isDir) {
            String safUri = buildSafDirectoryUriString(src);
            Uri dirUri = safUri != null ? Uri.parse(safUri) : null;
            List<DirAppEntry> apps = collectDirApps(src, dirUri, null);
            if (!apps.isEmpty()) {
                showDirAppPicker(apps);
                return;
            }
            if (openWithDocumentTree(dirUri)) return;
        }
        FileUtils.makeText(this, "没有找到可以打开它的应用，可长按位置复制路径");
    }

    /**
     * 按扩展名推断「交给别的应用」用的 mime。
     * <p>只要能筛出「能处理这类内容」的应用就够，不必精确到厂商私有格式，
     * 所以 PDF / 电子书 / 图片之外一律给 {@code *}{@code /*}（让文件管理器也能被选到）。</p>
     */
    private String guessShareMimeType(File file) {
        String name = file != null ? file.getName() : null;
        if (name == null) return "*/*";
        if (FileUtils.isPdfFile(name)) return "application/pdf";
        if (FileUtils.isEpubFile(name)) return "application/epub+zip";
        if (FileUtils.isMobiFile(name)) return "application/x-mobipocket-ebook";
        if (FileUtils.isImageFile(name)) return "image/*";
        return "*/*";
    }

    /**
     * 弹<b>系统</b>的「用其他应用打开」选择器，让用户挑一个别的应用接手。
     *
     * <p>为什么必须走系统 chooser，而不是本应用自绘列表：</p>
     * <ul>
     *   <li>接收方由 system_server 解析，<b>不受本进程的包可见性限制</b> ——
     *       没写进清单 &lt;queries&gt; 的文件管理器，只要它能处理 target 也会出现在列表里；</li>
     *   <li>选中后是系统把目标应用拉到前台，不在本应用窗口里再套一层 ——
     *       这正是「要直接打开别的应用」。</li>
     * </ul>
     *
     * <p>★两个必须处理的坑：</p>
     * <ol>
     *   <li><b>排除本应用自己</b>：当前清单只声明了 MAIN + LAUNCHER、阅读器还是
     *       {@code exported=false}，理论上不会被解析到；但一旦以后给阅读器加了 VIEW 入口，
     *       不排除就会「点了『用其他应用打开』→ 列表第一项是 ComicReader → 又转回本应用」。
     *       用 {@code EXTRA_EXCLUDE_COMPONENTS}（API 24+）把本应用能匹配 target 的组件全排掉；</li>
     *   <li><b>补齐只认 MAIN + CATEGORY_APP_FILES 的应用</b>（系统「文件」、各 ROM 文件管理器）：
     *       它们不响应 {@code resource/folder}，光靠 target 解析列不出来，
     *       得通过 {@code EXTRA_INITIAL_INTENTS} 塞进去（只在打开目录时才有意义）。</li>
     * </ol>
     *
     * @param dirForSupplement 非 null 表示 target 打开的是目录，需要补文件管理器候选
     * @return true = 选择器已经弹出
     */
    private boolean startSystemOpenChooser(Intent target, File dirForSupplement) {
        // ★target 必须在 createChooser 之前就带上 NEW_TASK：用户在选择器里点中的「主候选」
        //   就是 target 本身，flag 只有留在它自己身上才算数
        if (target != null) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Intent chooser = Intent.createChooser(target, "用其他应用打开");
        // ★chooser 自己也补一遍：API 30+ 的 createChooser 只给 target 自动补 NEW_TASK，
        //   不会碰 EXTRA_INITIAL_INTENTS —— 那批「补充候选」得在下面逐条自己加
        if (chooser != null) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        // ① 先算出「target 自己就能解析到的包」：这些应用由系统直接列出来，
        //    不必再作为补充项（补了会出现同名的两行）
        Set<String> resolvablePackages = new HashSet<>();
        List<ResolveInfo> primary = null;
        try {
            primary = getPackageManager().queryIntentActivities(target, 0);
        } catch (Exception e) {
            Log.e(TAG, "查询可处理该内容的应用失败", e);
        }
        if (primary != null) {
            for (ResolveInfo ri : primary) {
                if (ri == null || ri.activityInfo == null) continue;
                String pk = ri.activityInfo.packageName;
                if (pk == null) continue;
                resolvablePackages.add(pk);
            }
        }

        // ② 收集「target 解析不到、需要额外补进去」的应用。
        //    ★系统 resolver 会丢弃 component 解析不到的补充项（该应用整行消失），
        //    所以下面逐条验证组件是否真的存在，挑第一条真能拉起来的；
        //    候选链最后一条是「桌面入口」，它必然有效。
        List<Intent> initial = new ArrayList<>();
        Set<String> initialPackages = new HashSet<>();
        Set<ComponentName> initialComponents = new HashSet<>();
        if (dirForSupplement != null) {
            String safUri = buildSafDirectoryUriString(dirForSupplement);
            List<DirAppEntry> apps = collectDirApps(
                    dirForSupplement, safUri != null ? Uri.parse(safUri) : null, resolvablePackages);
            for (DirAppEntry app : apps) {
                Intent pick = pickResolvableIntent(app);
                if (pick == null) continue;
                ComponentName cn = pick.getComponent();
                if (cn == null) continue;
                // ★每条补充候选都必须自己带 NEW_TASK：系统只给 target 补，绝不碰这里。
                //   少了它，用户从这批候选里挑中的应用就会落到本应用的任务栈上 ——
                //   返回时先退回任务栈里的上一页（就是「要一步一步后退」），
                //   部分 ROM 还会把它当成内嵌页用小窗呈现。补上之后它是独立任务，
                //   返回一次直接回漫画。
                pick.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                initial.add(pick);
                initialPackages.add(cn.getPackageName());
                initialComponents.add(cn);
            }
        }

        // ③ 排除表：本应用的全部入口 + 已经在②补进去的那些应用在 target 里的其它入口。
        //    ★必须按包名整包排除：同一个包往往有多个 activity 声明了 resource/folder，
        //    只排具体组件的话，chooser 会同时出现「能定位的」和「只开首页的」两行，
        //    用户点到后者就又是「打开后得自己进目录」。
        List<ComponentName> exclude = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                List<ResolveInfo> resolved = getPackageManager().queryIntentActivities(target, 0);
                if (resolved != null) {
                    for (ResolveInfo ri : resolved) {
                        if (ri == null || ri.activityInfo == null) continue;
                        String pk = ri.activityInfo.packageName;
                        if (pk == null) continue;
                        ComponentName cn = new ComponentName(pk, ri.activityInfo.name);
                        if (getPackageName().equals(pk)) {
                            exclude.add(cn);            // 本应用一律排除：转了圈又回到自己
                        } else if (initialPackages.contains(pk) && !initialComponents.contains(cn)) {
                            // 只排同包的「其它」入口，②要显示的那个组件本身绝不能排 ——
                            // 个别 ROM 的 chooser 会把排除表应用到 EXTRA_INITIAL_INTENTS 上，
                            // 排了它这个应用就整行消失了
                            exclude.add(cn);
                        }
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "查询可打开该内容的入口失败", e);
            }
        }

        // ★主候选与补充候选都为空 ⇒ 别弹一张「没有应用能执行此操作」的空选择器，
        //   交回调用方走自绘列表 / 系统目录选择器，至少还能把目录交出去
        if (initial.isEmpty() && (primary == null || primary.isEmpty())) {
            return false;
        }

        if (!initial.isEmpty()) {
            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, initial.toArray(new Parcelable[0]));
        }
        if (Build.VERSION.SDK_INT >= 24 && !exclude.isEmpty()) {
            chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, exclude.toArray(new ComponentName[0]));
        }

        // target 的 data 是 file://，启动这一刻会撞 StrictMode 的「file uri 暴露」检测
        return startActivityWithFileUri(chooser, "启动系统打开方式选择器失败");
    }

    /**
     * 收集「能打开这个目录」的应用，按<b>包名</b>去重（同一个应用只留一项，先到先得）。
     *
     * <p>★四条路的顺序是有讲究的，而且 <b>data scheme 必须和目标 filter 对得上</b>：</p>
     * <ol>
     *   <li>{@code file://} + {@code resource/folder} —— MT 管理器 / ES 文件浏览器 / Solid Explorer
     *       这类文件管理器只认<b>真实路径</b>，它们的 filter 写的是
     *       data(android:scheme="file" android:mimeType="resource/folder")。之前这里只 setType 不 setData，
     *       根本匹配不到它们，全靠最后的 launch 兜底打开 ⇒ <b>这就是「列表里有 MT、点了却只打开首页」的根因</b>。
     *       放在第一位，它们就能排到列表最上面，且给的是真实路径、能真正定位；</li>
     *   <li>{@code content://} + {@code vnd.android.document/directory} —— SAF 目录 mime，DocumentsUI 系；</li>
     *   <li>{@code MAIN + CATEGORY_APP_FILES} —— 系统「文件」应用，filter 不带 data（不能 setData），
     *       只能靠 {@code EXTRA_INITIAL_URI} 尽量定位，不认就落在首页；</li>
     *   <li>{@link #KNOWN_FILE_MANAGER_PACKAGES} 里已安装的 —— 兜住「不响应上面三条但确实装了」的应用，
     *       只能打开它自己的首页。</li>
     * </ol>
     */
    private List<DirAppEntry> collectDirApps(File dir, Uri dirUri, Set<String> skipPackages) {
        PackageManager pm = getPackageManager();
        List<DirAppEntry> apps = new ArrayList<>();
        // ★预填「target 自己就能解析到的包」：它们会被系统选择器直接列出来，
        //   这里不再作为补充项，否则同一个应用会出现两行
        Set<String> usedPackages = new HashSet<>();
        if (skipPackages != null) usedPackages.addAll(skipPackages);

        // ① file:// + resource/folder：MT 管理器 / ES 文件浏览器 / Solid Explorer，给真实路径，能定位
        // ★查询阶段也要关掉检测 —— queryIntentActivities 要经系统 binder，
        //   部分 ROM 会在服务端对 file:// 的 intent 做同样的暴露检查
        Intent viewFolder = new Intent(Intent.ACTION_VIEW);
        viewFolder.setDataAndType(Uri.fromFile(dir), "resource/folder");
        runWithoutFileUriExposureCheck(() ->
                addResolvedApps(pm, apps, usedPackages, viewFolder, dir, null));

        // ② content:// + SAF 目录 mime：DocumentsUI 系（非主存储拿不到 content uri 时这路跳过）
        if (dirUri != null) {
            Intent viewSaf = new Intent(Intent.ACTION_VIEW);
            viewSaf.setDataAndType(dirUri, android.provider.DocumentsContract.Document.MIME_TYPE_DIR);
            addResolvedApps(pm, apps, usedPackages, viewSaf, dir, null);
        }

        // ③ 系统「文件」应用：该 filter 不带 data，只能靠 EXTRA_INITIAL_URI 尽量定位
        Intent appFiles = new Intent(Intent.ACTION_MAIN);
        appFiles.addCategory("android.intent.category.APP_FILES");
        addResolvedApps(pm, apps, usedPackages, appFiles, dir, dirUri);

        // ④ 已安装的已知文件管理器：只能打开它自己的首页
        for (String pkg : KNOWN_FILE_MANAGER_PACKAGES) {
            if (usedPackages.contains(pkg)) continue;
            Intent launch;
            try {
                launch = pm.getLaunchIntentForPackage(pkg);
            } catch (Exception e) {
                Log.e(TAG, "读取应用启动入口失败: " + pkg, e);
                continue;
            }
            if (launch == null) continue;   // 没装，或 <queries> 里漏了该包
            String label = pkg;
            Drawable icon = null;
            try {
                label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
                icon = pm.getApplicationIcon(pkg);
            } catch (Exception e) {
                Log.e(TAG, "读取应用信息失败: " + pkg, e);
            }
            usedPackages.add(pkg);
            List<Intent> chain = buildVendorDirIntents(pkg, dir);
            boolean exact = !chain.isEmpty();
            // 没有专属适配 ⇒ 这条就是唯一候选（只能开首页）；有 ⇒ 排在专属链最后兜底
            chain.add(launch);
            apps.add(new DirAppEntry(label, icon, chain, exact));
        }

        // ⑤ 桌面入口兜底：按应用名筛「文件管理」类（不少国产 ROM 只挂普通桌面入口）
        addLauncherAppsByLabel(pm, apps, usedPackages, dir);

        return apps;
    }

    /**
     * 第⑤路兜底：按<b>应用名</b>从桌面入口里筛「文件管理」类应用。
     *
     * <p>★为什么还需要这一路：不少国产 ROM 的文件管理器既不声明 {@code resource/folder}，
     * 也不声明 {@code MAIN + CATEGORY_APP_FILES}，只挂一个普通桌面的 LAUNCHER 入口 ——
     * 前四路全都查不到它，用户看到的就是「列表里没有系统自带的文件管理器」。
     * 这里把桌面应用全捞出来，再按名字筛（见 {@link #looksLikeFileManager(String)}）。</p>
     *
     * <p>★需要清单 &lt;queries&gt; 里声明 {@code MAIN + CATEGORY_LAUNCHER}，
     * 否则 targetSdk 33 的包可见性会让 {@code queryIntentActivities} 直接返回空。</p>
     *
     * <p>这一路查到的应用都<b>只能打开它自己的首页</b>（拿不到目录参数），
     * 所以 exact = false，除非它是 MT / ES 这类有专属适配的包。</p>
     */
    private void addLauncherAppsByLabel(PackageManager pm, List<DirAppEntry> out,
                                        Set<String> usedPackages, File dir) {
        Intent launcher = new Intent(Intent.ACTION_MAIN);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved;
        try {
            resolved = pm.queryIntentActivities(launcher, 0);
        } catch (Exception e) {
            Log.e(TAG, "查询桌面应用失败", e);
            return;
        }
        if (resolved == null) return;
        for (ResolveInfo ri : resolved) {
            if (ri == null || ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg == null || pkg.equals(getPackageName())) continue;
            if (usedPackages.contains(pkg)) continue;

            CharSequence labelCs = null;
            Drawable icon = null;
            try {
                labelCs = ri.loadLabel(pm);
                icon = ri.loadIcon(pm);
            } catch (Exception e) {
                Log.e(TAG, "读取应用信息失败: " + pkg, e);
            }
            String label = labelCs != null ? labelCs.toString() : pkg;
            if (!looksLikeFileManager(label)) continue;

            usedPackages.add(pkg);
            List<Intent> chain = buildVendorDirIntents(pkg, dir);
            boolean exact = !chain.isEmpty();
            Intent open = new Intent(launcher);
            open.setComponent(new ComponentName(pkg, ri.activityInfo.name));
            chain.add(open);
            out.add(new DirAppEntry(label, icon, chain, exact));
        }
    }

    /**
     * 应用名是否像「文件管理器」。
     *
     * <p>中文只要含这几个词就算；<b>英文必须整体等于</b>常见写法 ——
     * 用 {@code contains("file")} 会把 Profile / FileZilla / Firefox 之类全误判进来。</p>
     */
    private static boolean looksLikeFileManager(String label) {
        if (label == null) return false;
        String name = label.trim();
        if (name.isEmpty()) return false;
        if (name.contains("文件") || name.contains("檔案") || name.contains("档案")
                || name.contains("文档") || name.contains("資源管理") || name.contains("资源管理")) {
            return true;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.equals("files") || lower.equals("file manager") || lower.equals("file explorer")
                || lower.equals("my files") || lower.equals("documents")
                || lower.equals("file manager +") || lower.equals("files by google")
                || lower.equals("files: file manager");
    }

    /**
     * 把 {@code prototype} 能匹配到的应用逐个变成<b>显式 intent</b> 加进候选（按包名去重）。
     * <p>data / type 直接继承 prototype —— 查询用的就是真实的文件路径或目录 uri，
     * 目标应用拿到的 data 才是有意义的（换成 null 或别的 uri 它就跳不到目录）。</p>
     *
     * <p>★按包名去重时只留第一个，而同一个包里<b>常常有多个</b> activity 都声明了
     * {@code resource/folder} 的 filter —— 万一第一个是「只开首页、不处理 data」的入口，
     * 就会出现「点了 MT，打开后还得自己进目录」。所以命中有专属适配的包（见
     * {@link #buildVendorDirIntents(String, File)}）时，整条链换成专属的。</p>
     *
     * @param dir         目标目录（生成专属 intent 用）
     * @param initialHint 只在 prototype 没有 data 时（MAIN + APP_FILES）挂 EXTRA_INITIAL_URI，
     *                    认得这个 extra 的应用才能定位，不认就落首页
     */
    private void addResolvedApps(PackageManager pm, List<DirAppEntry> out, Set<String> usedPackages,
                                 Intent prototype, File dir, Uri initialHint) {
        List<ResolveInfo> resolved;
        try {
            resolved = pm.queryIntentActivities(prototype, 0);
        } catch (Exception e) {
            Log.e(TAG, "查询可打开目录的应用失败: " + prototype, e);
            return;
        }
        if (resolved == null) return;
        for (ResolveInfo ri : resolved) {
            if (ri == null || ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg == null || pkg.equals(getPackageName())) continue;
            if (!usedPackages.add(pkg)) continue;

            List<Intent> chain = buildVendorDirIntents(pkg, dir);
            boolean exact;
            if (!chain.isEmpty()) {
                // 有专属适配：用它替掉 query 到的那个入口（那个不保证定位），末尾补一条开首页兜底
                exact = true;
                appendLaunchFallback(pm, chain, pkg);
            } else {
                Intent intent = new Intent(prototype);
                intent.setComponent(new ComponentName(pkg, ri.activityInfo.name));
                Uri data = intent.getData();
                exact = data != null;   // 带 data 的才算「能定位到该目录」
                if (data != null) {
                    if ("content".equals(data.getScheme())) {
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    }
                } else {
                    putInitialDirectory(intent, initialHint);
                }
                chain.add(intent);
            }

            CharSequence label = null;
            Drawable icon = null;
            try {
                label = ri.loadLabel(pm);
                icon = ri.loadIcon(pm);
            } catch (Exception e) {
                Log.e(TAG, "读取应用信息失败: " + pkg, e);
            }
            out.add(new DirAppEntry(
                    label == null || label.length() == 0 ? pkg : label.toString(),
                    icon, chain, exact));
        }
    }

    /**
     * 给<b>特定文件管理器</b>生成「能直接定位到目录」的专属 intent 链；没有专属适配的应用返回空 list。
     *
     * <p>★为什么光靠 {@code ACTION_VIEW + file:// + resource/folder} 不够：
     * {@code queryIntentActivities} 返回的是这个 filter 的<b>全部</b>接收方，
     * 而 MT 管理器这个包里就有多个入口声明了它，我们按包名去重只留第一个 ——
     * 一旦留下的是「只开首页」的那个，就是用户看到的「打开后得自己进目录」。</p>
     *
     * <p>两个适配对象：</p>
     * <ul>
     *   <li><b>MT 管理器</b>（bin.mt.plus / bin.mt.plus.canary）：标准外部调用是
     *       {@code ACTION_VIEW + file:// + resource/folder}，组件必须明确指到 {@code .Main}；
     *       另外 MT 的「创建快捷方式」走的是自己的 {@code bin.mt.plus.ACTION_SHORTCUT} 协议，
     *       extras 里 {@code path}（目录，末尾带斜杠）+ {@code operation=goto}，作为第二备选；</li>
     *   <li><b>ES 文件浏览器</b>（com.estrongs.android.pop）：它的 VIEW 入口不处理
     *       {@code resource/folder}，必须显式进 {@code FileExplorerActivity} 并把目录放在 data 里。</li>
     * </ul>
     *
     * @return 非空 = 有专属适配，调用方应把整条链替换成它；空 = 走通用逻辑
     */
    private List<Intent> buildVendorDirIntents(String pkg, File dir) {
        List<Intent> chain = new ArrayList<>();
        if (pkg == null || dir == null) return chain;
        String abs = dir.getAbsolutePath();

        if ("bin.mt.plus".equals(pkg) || "bin.mt.plus.canary".equals(pkg)) {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setComponent(new ComponentName(pkg, pkg + ".Main"));
            view.setDataAndType(Uri.fromFile(dir), "resource/folder");
            chain.add(view);
            if (!"bin.mt.plus".equals(pkg)) {
                // 共存版多数只改包名、组件名沿用原包名
                Intent shared = new Intent(Intent.ACTION_VIEW);
                shared.setComponent(new ComponentName(pkg, "bin.mt.plus.Main"));
                shared.setDataAndType(Uri.fromFile(dir), "resource/folder");
                chain.add(shared);
            }
            // MT 自己的「创建快捷方式」协议：path（目录，末尾带斜杠）+ operation。
            // locate 是实测能进入目录的那个值，goto 留给只认它的版本
            for (String op : new String[]{"locate", "goto"}) {
                Intent shortcut = new Intent("bin.mt.plus.ACTION_SHORTCUT");
                shortcut.setComponent(new ComponentName(pkg, pkg + ".ShortcutActivity"));
                shortcut.putExtra("path", abs.endsWith("/") ? abs : abs + "/");
                shortcut.putExtra("operation", op);
                shortcut.putExtra("folderColorIcon", "ic_folder");
                chain.add(shortcut);
            }
            return chain;
        }

        if ("com.estrongs.android.pop".equals(pkg)) {
            for (String cls : new String[]{
                    "com.estrongs.android.pop.view.FileExplorerActivity",
                    "com.estrongs.android.pop.app.FileExplorerActivity"}) {
                Intent view = new Intent();
                view.setComponent(new ComponentName(pkg, cls));
                view.setData(Uri.fromFile(dir));
                chain.add(view);
            }
            return chain;
        }

        return chain;
    }

    /**
     * 从候选链里挑一条<b>系统一定能解析到</b>的 intent，用于放进 chooser 的补充列表。
     *
     * <p>★为什么必须验证：系统 resolver 拿到 {@code EXTRA_INITIAL_INTENTS} 后会对每条
     * intent 重新做一次 {@code queryIntentActivities}，<b>解析不到就整条丢弃</b>（不报错）。
     * 而 MT / ES 的专属入口是写死的类名，版本一变、共存版一改就可能对不上 ——
     * 那时整个应用就从列表里消失了。这里逐条 {@code getActivityInfo} 验证，
     * 全都对不上就退到候选链末尾的「只打开它」的桌面入口（那条必然有效）。</p>
     *
     * @return null = 这条链一条都解析不到（理论上不会，链尾一定有桌面入口）
     */
    private Intent pickResolvableIntent(DirAppEntry app) {
        if (app == null || app.intents.isEmpty()) return null;
        PackageManager pm = getPackageManager();
        for (Intent it : app.intents) {
            if (it == null) continue;
            ComponentName cn = it.getComponent();
            if (cn == null) continue;
            try {
                pm.getActivityInfo(cn, 0);
                return it;
            } catch (Exception ignored) {
                // 该组件在这个版本上不存在，试下一条
            }
        }
        return null;
    }

    /** 专属链后面补一条「只把它打开」的兜底：类名对不上时至少还能进这个应用 */
    private void appendLaunchFallback(PackageManager pm, List<Intent> chain, String pkg) {
        if (chain.isEmpty()) return;
        Intent launch;
        try {
            launch = pm.getLaunchIntentForPackage(pkg);
        } catch (Exception e) {
            Log.e(TAG, "读取应用启动入口失败: " + pkg, e);
            return;
        }
        if (launch != null) chain.add(launch);
    }

    /**
     * 本应用自绘的兜底列表：每行一个应用（图标 + 名称 + 能否定位），点谁就用谁打开。
     * <p>正常情况下走 {@link #startSystemOpenChooser(Intent, File)}（系统选择器，
     * 选中即切到别的应用）；只有系统选择器本身拉不起来时才退到这里。</p>
     */
    private void showDirAppPicker(List<DirAppEntry> apps) {
        LayoutInflater inflater = LayoutInflater.from(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int nameColor = isDarkMode ? 0xFFEDEDED : 0xFF333333;
        int descColor = isDarkMode ? 0xFF9E9E9E : 0xFF757575;

        // 行点击要先关弹框，而弹框引用要等 show() 之后才有 → 用长度 1 的数组接一下
        final androidx.appcompat.app.AlertDialog[] dialogRef = new androidx.appcompat.app.AlertDialog[1];
        for (final DirAppEntry app : apps) {
            View row = inflater.inflate(R.layout.dialog_dir_app_item, list, false);
            ImageView iconView = row.findViewById(R.id.dir_app_icon);
            if (app.icon != null) {
                iconView.setImageDrawable(app.icon);
            } else {
                iconView.setVisibility(View.GONE);
            }
            TextView nameView = row.findViewById(R.id.dir_app_name);
            nameView.setText(app.label);
            nameView.setTextColor(nameColor);
            TextView descView = row.findViewById(R.id.dir_app_desc);
            descView.setText(app.exact ? "打开并定位到该目录" : "打开后需自行进入该目录");
            descView.setTextColor(descColor);
            row.setOnClickListener(v -> {
                if (dialogRef[0] != null) dialogRef[0].dismiss();
                if (!startDirApp(app)) FileUtils.makeText(this, "打不开「" + app.label + "」");
            });
            list.addView(row);
        }

        View body = GlassDialogs.scrollableBody(this, list);
        dialogRef[0] = GlassDialogs.show(this, isDarkMode, "选择打开方式", body,
                null, null, "取消", null);
    }

    /**
     * 依次尝试这项的候选 intent，第一个启动成功的就用它。
     * <p>链里后面几条是给「类名对不上（版本不同 / 共存版 / 精简版）」用的：
     * startActivity 找不到组件会抛 ActivityNotFoundException，天然可以继续往下退。</p>
     */
    private boolean startDirApp(DirAppEntry app) {
        for (Intent intent : app.intents) {
            Uri data = intent.getData();
            boolean fileUri = data != null && "file".equals(data.getScheme());
            boolean started = fileUri
                    ? startActivityWithFileUri(intent, "按 file:// 打开目录失败: " + app.label)
                    : startActivityQuietly(intent, "打开目录失败: " + app.label);
            if (started) return true;
        }
        return false;
    }

    /** 兜底：系统目录选择器，让用户自己点进去（候选一个都没有时才会走到） */
    private boolean openWithDocumentTree(Uri dirUri) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        putInitialDirectory(intent, dirUri);
        if (startActivityQuietly(intent, "OPEN_DOCUMENT_TREE 打开目录失败")) {
            FileUtils.makeText(this, "请在弹出的文件选择器里进入该目录");
            return true;
        }
        return false;
    }

    /** 给 intent 挂上「在这个目录打开」的提示（API 26+ 才有 EXTRA_INITIAL_URI，低版本直接忽略） */
    private void putInitialDirectory(android.content.Intent intent, Uri dirUri) {
        if (intent == null || dirUri == null || Build.VERSION.SDK_INT < 26) return;
        intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, dirUri);
    }

    /**
     * startActivity 的静默版：拉不起来就返回 false 继续退让，不崩。
     *
     * <p>★一律补 {@code FLAG_ACTIVITY_NEW_TASK}：本方法拉起的都是<b>别的应用</b>（文件管理器、
     * 系统「文件」、打开方式选择器）。不带这个 flag 时，目标会被压进本应用的<b>同一个任务栈</b>，
     * 于是「返回」不是回到漫画，而是先退回本应用任务栈里的上一页；
     * MIUI / HyperOS 这类 ROM 更会直接把它做成小窗 / 内嵌在本应用窗口里。
     * 补上之后目标跑在<b>独立任务</b>里，按一次返回就回漫画。</p>
     *
     * <p>注意这不是在「强制全屏」—— 全屏与否是 ROM 自己的策略，我们只负责让目标<b>不跟本应用共栈</b>；
     * 重复添加是幂等的，调用方已经加过也没关系。</p>
     */
    private boolean startActivityQuietly(android.content.Intent intent, String logMessage) {
        try {
            if (intent != null) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            return true;
        } catch (Exception e) {
            Log.e(TAG, logMessage, e);
            return false;
        }
    }

    /**
     * 临时关掉 StrictMode 的「file uri 暴露」检测跑一段。
     * <p>VmPolicy 是 thread-local，只影响当前线程这一瞬间，跑完立刻恢复；
     * API 28 以下拿不到原策略（那几代系统本来也不开这个检测）。</p>
     */
    private void runWithoutFileUriExposureCheck(Runnable action) {
        StrictMode.VmPolicy origin = Build.VERSION.SDK_INT >= 28 ? StrictMode.getVmPolicy() : null;
        try {
            StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());
            action.run();
        } catch (Exception e) {
            Log.e(TAG, "临时关闭 file uri 暴露检测时出错", e);
        } finally {
            if (origin != null) StrictMode.setVmPolicy(origin);
        }
    }

    /**
     * 发带 file:// 的 intent（专给只认真实路径的文件管理器用）。
     *
     * <p>★targetSdk &gt;= 24 的进程默认开着 StrictMode 的「file uri 暴露」检测：
     * startActivity 在 Intent.prepareToLeaveProcess 里看到 ACTION_VIEW + file:// 就抛
     * FileUriExposedException。而 MT 管理器 / ES 文件浏览器这类只认真实路径，
     * content:// 它们跳不到目录 —— 所以这里在调用前后临时把 VmPolicy 换成空策略
     * （VmPolicy 是 thread-local，只在主线程这一瞬间生效，发完立刻恢复原策略）。</p>
     */
    private boolean startActivityWithFileUri(Intent intent, String logMessage) {
        final boolean[] started = {false};
        runWithoutFileUriExposureCheck(() -> started[0] = startActivityQuietly(intent, logMessage));
        return started[0];
    }

    /**
     * 把主存储下的绝对路径转成 externalstorage provider 的 <b>tree uri</b>
     * （{@code content://com.android.externalstorage.documents/tree/primary%3Axxx}）。
     * <p>这是 {@code EXTRA_INITIAL_URI} / {@code OPEN_DOCUMENT_TREE} 的正式写法；
     * 与 {@link #buildSafDirectoryUriString(File)} 的 document uri 不是一回事，别混用。</p>
     */
    private Uri buildSafTreeUri(File dir) {
        String docId = safDocumentId(dir);
        if (docId == null) return null;
        try {
            return android.provider.DocumentsContract
                    .buildTreeDocumentUri("com.android.externalstorage.documents", docId);
        } catch (Exception e) {
            Log.e(TAG, "构造 SAF tree uri 失败", e);
            return null;
        }
    }

    /** 绝对路径 → externalstorage provider 的 documentId（{@code primary:xxx}）；非主存储返回 null */
    private String safDocumentId(File dir) {
        if (dir == null) return null;
        String abs = dir.getAbsolutePath();
        String primary = android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
        if (abs.equals(primary)) return "primary:";
        if (abs.startsWith(primary + "/")) return "primary:" + abs.substring(primary.length() + 1);
        return null;
    }

    /** 把主存储下的绝对路径转成 externalstorage provider 的目录 document uri；非主存储返回 null */
    private String buildSafDirectoryUriString(File dir) {
        if (dir == null) return null;
        String abs = dir.getAbsolutePath();
        String primary = android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
        String docId;
        if (abs.equals(primary)) {
            docId = "primary:";
        } else if (abs.startsWith(primary + "/")) {
            docId = "primary:" + abs.substring(primary.length() + 1);
        } else {
            return null;
        }
        return android.provider.DocumentsContract
                .buildDocumentUri("com.android.externalstorage.documents", docId).toString();
    }

    // ==================== 删除当前页（仅图片漫画，更多菜单入口） ====================

    /**
     * 「更多 → 删除当前页」入口：校验可用性后弹二次确认框。
     * <p>只对「图片漫画文件夹」开放 —— 图片漫画的一页就是磁盘上的一个图片文件，删掉文件即可。
     * PDF 的页在 PDF 文件内部、EPUB/MOBI 的章节在电子书容器内部，单页删除需要重写整个文件，
     * 而平台自带的 PdfRenderer 是只读的、项目也没有可写的 PDF 库，故这两种格式明确不支持。</p>
     */
    private void confirmDeleteCurrentPage() {
        if (comic == null) return;
        if (comic.isZip()) {
            FileUtils.makeText(this, "压缩包内页面不支持删除");
            return;
        }
        if (comic.isPdf()) {
            FileUtils.makeText(this, "PDF 不支持删除单页");
            return;
        }
        if (comic.isEbook()) {
            FileUtils.makeText(this, "EPUB/MOBI 电子书不支持删除单页");
            return;
        }
        final List<String> paths = comic.getImagePaths();
        if (paths == null || paths.isEmpty()) {
            FileUtils.makeText(this, "没有可删除的页面");
            return;
        }
        if (paths.size() <= 1) {
            FileUtils.makeText(this, "只剩一页，无法删除");
            return;
        }
        final int index = currentPageIndex;
        if (index < 0 || index >= paths.size()) return;
        final String pagePath = paths.get(index);
        final String fileName = new File(pagePath).getName();

        // 二次确认：明确告知会动本地文件且不可恢复
        androidx.appcompat.app.AlertDialog dlg = GlassDialogs.message(this, isDarkMode, "删除当前页",
                "是否从本地文件中删除第 " + (index + 1) + " 页？\n\n" + fileName + "\n\n删除后不可恢复。",
                "确定", () -> deleteCurrentPage(index, pagePath),
                "取消", null);
        // 「确定 / 取消」的左右摆位跟随使用习惯（右手 → 确定在右，见 applyHandHabitPrimarySide）
        applyHandHabitPrimarySide(dlg);
    }

    /** 真正执行删除：删前先释放当前页的图片显示引用（华为/鸿蒙等 ROM 常因图片正被占用而删除失败），
     *  磁盘 I/O 放子线程，完成后回主线程重建阅读状态 */
    private void deleteCurrentPage(final int index, final String pagePath) {
        // 压缩包的页是内部缓存文件，绝不删除（改删会破坏解压缓存与真 zip 无关）
        if (comic == null || comic.isZip()) {
            FileUtils.makeText(this, "压缩包内页面不支持删除");
            return;
        }
        // 主线程释放当前页视图引用，避免系统仍占用该文件导致后续 File.delete 失败
        releaseCurrentPageView(index);
        new Thread(() -> {
            boolean ok;
            try {
                ok = deletePageFile(new File(pagePath));
            } catch (Exception e) {
                Log.e(TAG, "删除漫画页面失败: " + pagePath, e);
                ok = false;
            }
            final boolean success = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!success) {
                    FileUtils.makeText(ReaderActivity.this, "删除失败，请检查文件是否被占用或权限不足");
                    // 删前已清空当前页视图，删除失败需把当前页重新加载回来，避免空白
                    reloadCurrentPageView();
                    return;
                }
                onPageDeleted(index);
            });
        }).start();
    }

    /**
     * 删除当前页图片文件，带多重兜底：
     * <ol>
     *   <li>先 {@code File.delete()} 并小间隔重试 3 次 —— 华为/鸿蒙 ROM 偶发因句柄释放延迟导致首删返回 false；</li>
     *   <li>仍失败且 Android 10+ 时，走 {@link MediaStore} 删除兜底 —— 作用域存储下直接 {@code File.delete}
     *       可能被系统拦截（即便已授予「所有文件访问」权限）。</li>
     * </ol>
     */
    private boolean deletePageFile(File file) {
        if (file == null) return false;
        if (!file.exists()) return true; // 文件已不存在，视为删除成功
        // 1) 普通删除 + 重试
        for (int i = 0; i < 3; i++) {
            if (file.delete()) return true;
            if (!file.exists()) return true;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        // 2) Android 10+ 作用域存储兜底
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (deleteViaMediaStore(file)) return true;
        }
        return false;
    }

    /** 通过 MediaStore 删除图片文件，兼容作用域存储下直接 File.delete 被拦截的场景 */
    private boolean deleteViaMediaStore(File file) {
        try {
            Uri collection = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                    : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            String where = MediaStore.Images.Media.DATA + "=?";
            String[] args = new String[]{file.getAbsolutePath()};
            int rows = getContentResolver().delete(collection, where, args);
            if (rows > 0) return true;
            // 个别 ROM（含华为）DATA 列查询受限，最后再补一次 File.delete
            return file.delete() || !file.exists();
        } catch (Exception e) {
            Log.e(TAG, "MediaStore 删除失败: " + file.getAbsolutePath(), e);
            return file.delete() || !file.exists();
        }
    }

    /**
     * 删除前释放「正在显示的那一页」的图片引用，避免系统仍占用文件导致删除失败。
     * 单页模式（ViewPager2）下当前页会被完整解码并显示，EMUI/鸿蒙最可能在此卡住，
     * 故显式清掉它的 Glide 请求与 ImageView 内容；多页/Webtoon 模式由重试与 MediaStore 兜底覆盖。
     */
    private void releaseCurrentPageView(int index) {
        try {
            if (!isImageContinuousMode && !isDoublePageMode && comicViewPager != null) {
                Object child = comicViewPager.getChildAt(0);
                if (child instanceof RecyclerView) {
                    RecyclerView.ViewHolder vh =
                            ((RecyclerView) child).findViewHolderForAdapterPosition(index);
                    if (vh != null && vh.itemView instanceof PhotoView) {
                        PhotoView pv = (PhotoView) vh.itemView;
                        Glide.with(this).clear(pv);
                        pv.setImageDrawable(null);
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "释放当前页视图引用失败", e);
        }
    }

    /**
     * 删除失败时把当前页重新加载回来（删前已清空当前页视图引用）。
     * 按当前阅读模式分别强制重绑：单页走 ViewPager2 的 notifyItemChanged，
     * 多页走 loadDoublePage，Webtoon 走适配器 notifyDataSetChanged。
     */
    private void reloadCurrentPageView() {
        try {
            if (isImageContinuousMode) {
                if (webtoonAdapter != null) webtoonAdapter.notifyDataSetChanged();
            } else if (isDoublePageMode) {
                loadDoublePage();
            } else if (readerPagerAdapter != null && comicViewPager != null) {
                readerPagerAdapter.notifyItemChanged(currentPageIndex);
            } else {
                loadCurrentPage();
            }
        } catch (Exception e) {
            Log.e(TAG, "删除失败后重载当前页失败", e);
        }
    }

    /**
     * 页面文件已从磁盘删除后重建阅读状态。
     * <p>关键点：被删页之后的所有页索引整体前移 1，所以 currentPageIndex 原地不动，
     * 显示的就正好是原来的「下一页」—— 这就是需求里的「自动跳转到下一页」；
     * 若删的是最后一页，当前索引会越界，回退到新的末页。</p>
     */
    private void onPageDeleted(int deletedIndex) {
        List<String> paths = comic.getImagePaths();
        if (deletedIndex < 0 || deletedIndex >= paths.size()) return;
        final int deletedPageNo = deletedIndex + 1;
        paths.remove(deletedIndex);
        comic.invalidateImageListCache(); // 目录内容已变，清掉图片列表缓存

        int total = comic.getTotalPages();
        if (total <= 0) {
            FileUtils.makeText(this, "已删除最后一页，该漫画没有内容了");
            finish();
            return;
        }

        // 删掉的若是第一页，封面要指向新的第一页，否则书架封面会指向已删除的文件
        if (deletedIndex == 0) {
            comic.setCoverPath(paths.get(0));
        }

        // 索引修正：删除的是末页时当前页越界，回退到新的末页
        if (currentPageIndex >= total) currentPageIndex = total - 1;
        if (currentPageIndex < 0) currentPageIndex = 0;

        refreshAfterPageDeleted();

        // 阅读进度按新索引落盘（旧值可能已越界）
        comic.setLastReadPage(currentPageIndex);
        comicStorage.saveReadingProgress(comic.getPath(), currentPageIndex);
        comicStorage.saveLastReadTime(comic.getPath(), System.currentTimeMillis());

        FileUtils.makeText(this, "已删除第 " + deletedPageNo + " 页");
    }

    /** 删除页面后按当前阅读模式刷新各视图，并同步页码、进度条、标题与预览宫格 */
    private void refreshAfterPageDeleted() {
        final List<String> paths = comic.getImagePaths();

        if (isImageContinuousMode) {
            // Webtoon 连续滚动：适配器按页数固定分配了页宽高缓存数组，必须整体重建
            int screenWidth = getResources().getDisplayMetrics().widthPixels;
            if (webtoonAdapter != null) webtoonAdapter.release();
            webtoonAdapter = new WebtoonContinuousAdapter(paths, screenWidth);
            pdfScrollRecycler.setAdapter(webtoonAdapter);
            webtoonAdapter.preloadHeights();
            final int target = currentPageIndex;
            pdfScrollRecycler.post(() -> {
                if (pdfScrollLayoutManager != null) {
                    pdfScrollLayoutManager.scrollToPositionWithOffset(target, 0);
                }
            });
        } else if (isDoublePageMode) {
            // 多页模式：左右两页都要按新索引重取，loadDoublePage() 内部会做越界修正
            loadDoublePage();
        } else if (readerPagerAdapter != null && comicViewPager != null) {
            // 单页模式（ViewPager2）：重绑数据集后停在「原索引」，即原来的下一页
            readerPagerAdapter.refreshPages();
            comicViewPager.setCurrentItem(currentPageIndex, false);
        } else {
            // 兜底：ViewPager2 尚未建立时走通用加载
            loadCurrentPage();
        }

        updatePageInfo();
        updateProgressBar();
        updateTitleDisplay();

        // 预览宫格与阅读页共用同一个图片路径 List，内容已变，通知重绘即可
        if (thumbnailAdapter != null) {
            thumbnailAdapter.setCurrentPosition(currentPageIndex);
            thumbnailAdapter.notifyDataSetChanged();
            updateThumbnailScrollThumb();
        }
    }

    /**
     * 使用习惯选择：左手 / 右手。
     * <p>同时影响两处：
     * <ul>
     *   <li>底栏「上一页 / 下一页」的左右摆位 —— 见 {@link #applyHandHabitButtons()}；</li>
     *   <li>边界翻页提示框「是 / 否」的左右摆位（右手时对调位置，文字与功能不变）。</li>
     * </ul>
     */
    private void showHandHabitDialog() {
        String[] items = {"左手", "右手"};
        GlassDialogs.singleChoice(this, isDarkMode, "使用习惯", items, handHabit,
                (which) -> {
                    try {
                        handHabit = (which == 1) ? 1 : 0; // 0=左手 / 1=右手
                        comicStorage.saveHandHabit(handHabit);
                        // 立即生效：底栏翻页按钮、菜单行文案一起换（本方法内部以 SP 为准重读）
                        applyHandHabitButtons();
                        // 明确告诉用户切换后的左右分别是什么，避免「看着没变」的错觉
                        FileUtils.makeText(this, handHabit == 0
                                ? "已切换为左手：左下角为「下一页」"
                                : "已切换为右手：右下角为「下一页」");
                    } catch (Exception e) {
                        android.util.Log.e(TAG, "保存使用习惯失败", e);
                    }
                }, "取消", null);
    }

    /**
     * 底栏「上一页 / 下一页」按使用习惯摆位（2026-11-02）：
     * <ul>
     *   <li>左手（{@code handHabit == 0}，默认）：左 = 下一页、右 = 上一页；</li>
     *   <li>右手（{@code handHabit == 1}）：左 = 上一页、右 = 下一页。</li>
     * </ul>
     * <p>★文案与点击动作必须**一起**换：只换动作不换字，用户看到的还是「上一页」却往后翻。
     * 中间进度条的相对位置不用管 —— 它锚的是两个按钮的 id（{@code layout_toRightOf / toLeftOf}），
     * 谁在左谁在右都由本方法改文案来决定，进度条永远夹在两者之间。
     * <p>★唯一真源是 SharedPreferences：每次调用都重新读一次
     * {@link ComicStorage#loadHandHabit()}，内存字段 {@code handHabit} 只作缓存。
     * 这样切换习惯、从后台回来、Activity 重建等任何路径都不会出现
     * 「存了却没应用」的错位，也不需要关心 save 与 apply 的先后。
     * <p>顺带把「更多 → 使用习惯」这一行的文案刷成「使用习惯（左手 / 右手）」，
     * 当前生效值在菜单里即可确认，不用靠底栏按钮的左右去猜。
     * <p>幂等：重复调用只重设文案、监听与菜单行文案，不改变其它状态。
     */
    private void applyHandHabitButtons() {
        // ★先以 SP 为准重读：字段只是缓存，不能当真源（否则一旦某条路径漏赋值/漏调用，
        // 就会出现「切换了但界面不动」，且不报错、难查）
        if (comicStorage != null) {
            handHabit = comicStorage.loadHandHabit();
        }
        // 字段为 null 时补一次查找，避免「静默 return」导致整个功能失效
        if (jumpFirstButton == null) jumpFirstButton = findViewById(R.id.jump_first_button);
        if (jumpLastButton == null) jumpLastButton = findViewById(R.id.jump_last_button);
        if (jumpFirstButton == null || jumpLastButton == null) {
            Log.e(TAG, "底栏翻页按钮未找到，使用习惯未应用");
            return;
        }
        final boolean leftIsNext = (handHabit == 0);
        jumpFirstButton.setText(leftIsNext ? "下一页" : "上一页");
        jumpLastButton.setText(leftIsNext ? "上一页" : "下一页");
        jumpFirstButton.setOnClickListener(v -> {
            v.setClickable(true);
            if (leftIsNext) {
                showNextPage();
            } else {
                showPreviousPage();
            }
        });
        jumpLastButton.setOnClickListener(v -> {
            v.setClickable(true);
            if (leftIsNext) {
                showPreviousPage();
            } else {
                showNextPage();
            }
        });
        // 菜单行同步显示当前生效值（该按钮宽度 match_parent，加后缀不会被截断）
        if (useHabitButton == null) useHabitButton = findViewById(R.id.use_habit_button);
        if (useHabitButton != null) {
            useHabitButton.setText(handHabit == 0 ? "使用习惯（左手）" : "使用习惯（右手）");
        }
    }

    /**
     * 弹框「主按钮 / 次按钮」按使用习惯摆位（2026-11-02）。
     * <p>玻璃弹框（{@code dialog_glass_common}）默认顺序是「主按钮在左、取消在右」——
     * 正好就是左手习惯，所以左手一律不动；右手把主按钮挪到右侧、取消挪到左侧，
     * 让持机手的拇指更容易够到主操作，与底栏「下一页在右」同口径。
     * <p>适用对象：所有 {@link com.comicreader.utils.GlassDialogs} 弹框（主按钮落在
     * {@code glass_confirm}、次按钮落在 {@code glass_cancel}）。目前已接入：
     * 「删除当前页」确认框（确定 / 取消）、「目录（选择页码）」弹框（预览 / 取消）。
     * <p>幂等：若「取消」已经排在「确定」之前（说明换过了）直接返回。</p>
     */
    private void applyHandHabitPrimarySide(androidx.appcompat.app.AlertDialog dlg) {
        if (dlg == null || handHabit != 1) return; // 左手 = 布局默认顺序，无需改动
        android.view.Window win = dlg.getWindow();
        android.view.View decor = (win == null) ? null : win.getDecorView();
        if (decor == null) return;
        // 延后一帧：弹框 show() 返回时内容可能还没完成首次布局，
        // 此时去 remove/add 子 View 会被随后的布局覆盖掉；幂等，已对调过会直接返回
        decor.post(() -> {
            if (!dlg.isShowing() || handHabit != 1) return;
            android.view.View barView = decor.findViewById(R.id.glass_button_bar);
            if (!(barView instanceof LinearLayout)) return;
            LinearLayout bar = (LinearLayout) barView;
            Button primary = decor.findViewById(R.id.glass_confirm);
            Button secondary = decor.findViewById(R.id.glass_cancel);
            if (primary == null || secondary == null) return;
            // 只有一个按钮时不折腾：换位置没有意义，还会把外边距弄乱
            if (primary.getVisibility() != View.VISIBLE || secondary.getVisibility() != View.VISIBLE) return;
            if (bar.indexOfChild(secondary) < bar.indexOfChild(primary)) return; // 已经对调过
            bar.removeView(primary);
            bar.removeView(secondary);
            bar.addView(secondary); // 取消 在左
            bar.addView(primary);   // 主操作 在右
            // 对调后原有的单边外边距会跑到屏幕外沿（原主按钮 marginEnd / 原取消 marginStart 都在内边），
            // 统一改成左右各 7dp：中间留 14dp 间隙、两侧各 7dp 外边距，与对调前的视觉基本一致
            int m = Math.round(7 * getResources().getDisplayMetrics().density);
            for (Button b : new Button[]{secondary, primary}) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) b.getLayoutParams();
                lp.setMarginStart(m);
                lp.setMarginEnd(m);
                b.setLayoutParams(lp);
            }
        });
    }

    /** 边界翻页提示：打开上一章/下一章（按书架名称正序） */
    private void promptAdjacentChapter(boolean isNext) {
        if (siblingComicPaths == null || siblingComicPaths.isEmpty()) return;
        String curPath = comic.getPath();
        int idx = siblingComicPaths.indexOf(curPath);
        if (idx < 0) return; // 当前漫画不在列表内，无法定位
        int targetIdx = isNext ? idx + 1 : idx - 1;
        if (targetIdx < 0 || targetIdx >= siblingComicPaths.size()) {
            // 已是书架的第一本/最后一本
            FileUtils.makeText(this,
                    isNext ? "已是书架最后一章" : "已是书架第一章");
            return;
        }
        String targetPath = siblingComicPaths.get(targetIdx);
        String targetName = new java.io.File(targetPath).getName();
                String msg = isNext
                ? "已到本章最后一页，是否打开下一章\n《" + targetName + "》？"
                : "已到本章第一页，是否打开上一章\n《" + targetName + "》？";
                android.view.View dv = android.view.LayoutInflater.from(this)
                .inflate(R.layout.dialog_adjacent_chapter, null);
        android.widget.TextView dacMsg = dv.findViewById(R.id.dac_message);
        android.widget.Button dacConfirm = dv.findViewById(R.id.dac_confirm);
        android.widget.Button dacCancel = dv.findViewById(R.id.dac_cancel);
        dacMsg.setText(msg);

        // 右手使用习惯：将「是/否」按钮位置对调（是→右、否→左），文字与功能保持不变
        if (handHabit == 1) {
            android.view.ViewGroup btnRow = (android.view.ViewGroup) dacConfirm.getParent();
            btnRow.removeView(dacConfirm);
            btnRow.removeView(dacCancel);
            btnRow.addView(dacCancel); // 否 在左
            btnRow.addView(dacConfirm); // 是 在右
            // 重新设置左右外边距，使两个按钮间距与外侧对称（对调前确认在左/取消在右各有单边外边距）
            int m = (int) (7 * getResources().getDisplayMetrics().density + 0.5f);
            for (android.widget.Button b : new android.widget.Button[]{dacCancel, dacConfirm}) {
                android.widget.LinearLayout.LayoutParams lp =
                        (android.widget.LinearLayout.LayoutParams) b.getLayoutParams();
                lp.setMarginStart(m);
                lp.setMarginEnd(m);
                b.setLayoutParams(lp);
            }
        }
        // 随昼夜切换玻璃风格：日间浅色玻璃+深色文字，夜间深色玻璃+白色文字（保持“漫画透出”观感）
        dv.setBackgroundResource(isDarkMode ? R.drawable.bg_dialog_glass : R.drawable.bg_dialog_glass_light);
        dacMsg.setTextColor(isDarkMode ? 0xD6FFFFFF : 0xFF1C1B1F);
        dacCancel.setTextColor(isDarkMode ? 0xFFFFFFFF : 0xFF000000);
        // 日间：取消按钮改用浅灰底+黑描边，避免白玻璃上看不见边框
        dacCancel.setBackgroundResource(isDarkMode ? R.drawable.bg_btn_cancel : R.drawable.bg_btn_cancel_light);
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this)
                .setView(dv)
                .setCancelable(true)
                .create();
        dacConfirm.setOnClickListener(v -> {
            dlg.dismiss();
            // ★「已到本章最后一页 → 打开下一章」＝ 本章读完：先按 100% 落盘，再打开下一本。
            //   跳下一章不会回到书架，不在这里落盘，书架上的进度就停在 9x%。
            if (isNext) markCurrentComicFinished();
            openAdjacentChapter(targetPath);
        });
        dacCancel.setOnClickListener(v -> dlg.dismiss());
        dlg.show();
        android.view.Window dlgWin = dlg.getWindow();
        if (dlgWin != null) {
            dlgWin.setBackgroundDrawableResource(android.R.color.transparent);
            dlgWin.setDimAmount(0.3f); // 仅轻微压暗，不整体暗淡
        }
    }

    /**
     * 本次要落盘的阅读进度（0-based 页码）。
     *
     * <p>★为什么不能直接用 {@code currentPageIndex}：显示层（{@code Comic.getProgressText()} 与
     * {@code ComicAdapter.buildListSubtitle()}）都按 {@code page / (totalPages - 1)} 算百分比，
     * <b>只有落到 {@code totalPages - 1} 才是 100%</b>。而双页模式末屏可能停在 {@code total - 2}、
     * 连续滚动末屏的首格可见项可能停在 {@code total - 3} —— 整本读完也只显示 9x%。
     * 所以「读完」由 {@link #currentComicFinished} 显式记一笔，这里统一兜底：
     * 只要标记过，之后无论返回按钮、{@code onPause} 还是跳章前那次落盘，写出去的都是 100%。</p>
     */
    private int progressToPersist() {
        if (currentComicFinished && comic != null) {
            int total = comic.getTotalPages();
            if (total > 0) return Math.max(currentPageIndex, total - 1);
        }
        return currentPageIndex;
    }

    /**
     * 标记「当前这本已读完」并按 100% 立即落盘。
     *
     * <p>三个调用点，语义都是「最后一页已经看完」：
     * ① 末页弹框里点了「打开下一章」；② 停在末页时直接按返回键；
     * ③ 停在末页时切后台 / 从最近任务上划退出（走 {@code onPause}，由 {@link #isAtBookEnd()} 判定）。</p>
     */
    private void markCurrentComicFinished() {
        if (comic == null) return;
        int total = comic.getTotalPages();
        if (total <= 0) return;   // 页数未知（解析未完成 / 空漫画）不乱标
        currentComicFinished = true;
        int page = total - 1;
        long now = System.currentTimeMillis();
        comic.setLastReadPage(page);
        comic.setLastReadTime(now);
        comicStorage.saveReadingProgress(comic.getPath(), page);
        comicStorage.saveLastReadTime(comic.getPath(), now);
        // 同步刷新 comic_<id> 里的进度字段（书架下次读到的是 100%，不是旧页码）
        comicStorage.saveComic(comic);
        Log.i(TAG, "ReaderActivity: 已标记读完 - 路径: " + comic.getPath()
                + ", 进度: " + (page + 1) + "/" + total);
    }

    /** 打开指定章节（沿用同一书架列表，支持连续翻章）并关闭当前章 */
    private void openAdjacentChapter(String path) {
        android.content.Intent intent = new android.content.Intent(this, ReaderActivity.class);
        intent.putExtra(EXTRA_COMIC_PATH, path);
        intent.putExtra(EXTRA_SOURCE_SHELF_ID, sourceShelfId);
        if (siblingComicPaths != null) {
            intent.putStringArrayListExtra(EXTRA_SIBLING_COMIC_PATHS, siblingComicPaths);
        }
        startActivity(intent);
        finish(); // 关闭当前章，避免返回栈堆积
    }

    /**
     * 翻页动画进行中：本次手势整段吞掉（返回 true 表示已消费，不再往下走）。
     * <p>在 ACTION_DOWN 时决定，UP / CANCEL 复位，理由见 {@link #gestureSwallowedByPageGuard}。
     * 调用点必须在「把事件转给 comicViewPager」之前、也在 tap / swipe 判定之前。</p>
     */
    private boolean consumeGestureIfPageTurnInFlight(MotionEvent event) {
        int action = event.getAction();
        if (action == MotionEvent.ACTION_DOWN) {
            gestureSwallowedByPageGuard = isPageTurnInFlight();
        }
        if (!gestureSwallowedByPageGuard) {
            return false;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            gestureSwallowedByPageGuard = false;
        }
        return true;
    }

    /** 平滑翻页还没跑完（动画进行中）—— 期间的点击一律不生效 */
    private boolean isPageTurnInFlight() {
        if (pageTurnGuardUntil == 0L) return false;
        if (SystemClock.uptimeMillis() >= pageTurnGuardUntil) {
            pageTurnGuardUntil = 0L;   // 兜底：超时即放行（正常情况下早被 IDLE 清掉了）
            return false;
        }
        return true;
    }

    /**
     * 发起一次平滑翻页：先把闸门立起来再滚，保证紧接着来的点击无效。
     * <p>只给「点击 / 音量键 / 底栏上一页下一页」这类<b>整页翻页</b>用。跳页（目录、进度条拖动、宫格）
     * 不经过这里 —— 进度条拖动本来就要连续调 {@code goToPage()}，不能被闸门拦住。</p>
     */
    private void startSmoothPageTurn(int target) {
        pageTurnGuardUntil = SystemClock.uptimeMillis() + PAGE_TURN_GUARD_MS;
        comicViewPager.setCurrentItem(target, true);
    }

    private void showPreviousPage() {
        // 如果设置菜单可见，不执行翻页
        if (isSettingsMenuVisible) {
            return;
        }

        // ★上一页的翻页动画还没跑完（页面没完整落位）→ 本次点击不生效
        if (isPageTurnInFlight()) {
            return;
        }

        // 连续滚动模式：点击/横滑不翻页，只能上下滑动浏览
        if (isContinuousMode()) {
            return;
        }

        // 边界：已到第一页，且开关开启 → 提示打开上一章
        if (isAtFirstPage()) {
            if (autoNextChapterEnabled) {
                promptAdjacentChapter(false);
            }
            return;
        }

        // 单页模式使用 ViewPager2 滑动翻页（★走 startSmoothPageTurn：它会先立起翻页闸门）
        if (!isDoublePageMode && !comic.isEbook() && comicViewPager != null && readerPagerAdapter != null) {
            if (currentPageIndex > 0) {
                startSmoothPageTurn(currentPageIndex - 1);
            }
            return;
        }

        if (comic.isPdf()) {
            if (isDoublePageMode) {
                // 双页模式：翻页前目标页必须 >= 0
                int flipCount = doublePageFlipCount == 0 ? 1 : 2;
                int target = currentPageIndex - flipCount;
                if (target >= 0) {
                    currentPageIndex = target;
                    // 不再强制 currentPageIndex 为偶数
                    renderPdfDoublePage(currentPageIndex);
                    updateProgressBar();
                }
            } else if (currentPageIndex > 0) {
                renderPdfPage(currentPageIndex - 1);
                updateProgressBar();
            }
        } else if (comic.isEbook()) {
            if (currentPageIndex > 0) {
                loadEbookChapter(currentPageIndex - 1);
            }
        } else {
            // 图片漫画（单页或双页模式）
            if (isDoublePageMode) {
                // 双页模式：翻页前目标页必须 >= 0
                int flipCount = doublePageFlipCount == 0 ? 1 : 2;
                int target = currentPageIndex - flipCount;
                if (target >= 0) {
                    currentPageIndex = target;
                    // 不再强制 currentPageIndex 为偶数
                    loadCurrentPage();
                    updateProgressBar();
                    if (currentPageIndex > 0) {
                        preloadImage(comic.getImagePaths().get(currentPageIndex - 1));
                    }
                }
            } else {
                if (currentPageIndex >= 1) {
                    currentPageIndex -= 1;
                    loadCurrentPage();
                    updateProgressBar();
                    if (currentPageIndex > 0) {
                        preloadImage(comic.getImagePaths().get(currentPageIndex - 1));
                    }
                }
            }
        }
    }

    private void showNextPage() {
        // 如果设置菜单可见，不执行翻页
        if (isSettingsMenuVisible) {
            return;
        }

        // ★下一页的翻页动画还没跑完（页面没完整落位）→ 本次点击不生效
        if (isPageTurnInFlight()) {
            return;
        }

        // 连续滚动模式：点击/横滑不翻页，只能上下滑动浏览
        if (isContinuousMode()) {
            return;
        }

        // 边界：已到最后一页，且开关开启 → 提示打开下一章
        if (isAtLastPage()) {
            if (autoNextChapterEnabled) {
                promptAdjacentChapter(true);
            }
            return;
        }

        // 单页模式使用 ViewPager2 滑动翻页（★走 startSmoothPageTurn：它会先立起翻页闸门）
        if (!isDoublePageMode && !comic.isEbook() && comicViewPager != null && readerPagerAdapter != null) {
            if (currentPageIndex < comic.getTotalPages() - 1) {
                startSmoothPageTurn(currentPageIndex + 1);
            }
            return;
        }

        if (comic.isPdf()) {
            if (isDoublePageMode) {
                // 双页模式：翻页后必须左右两侧都有图（不能出现一侧空白）
                int flipCount = doublePageFlipCount == 0 ? 1 : 2;
                int nextStart = currentPageIndex + flipCount;
                // 翻转后的起始页 +1 必须 < 总页数（确保右页存在，不能等于）
                if (nextStart + 1 < comic.getTotalPages()) {
                    currentPageIndex = nextStart;
                    renderPdfDoublePage(currentPageIndex);
                    updateProgressBar();
                }
            } else if (currentPageIndex < comic.getTotalPages() - 1) {
                renderPdfPage(currentPageIndex + 1);
                updateProgressBar();
            }
        } else if (comic.isEbook()) {
            if (currentPageIndex < comic.getTotalPages() - 1) {
                loadEbookChapter(currentPageIndex + 1);
            }
        } else {
            // 图片漫画（单页或双页模式）
            if (isDoublePageMode) {
                // 双页模式：翻页后必须左右两侧都有图（不能出现一侧空白）
                int flipCount = doublePageFlipCount == 0 ? 1 : 2;
                int nextIndex = currentPageIndex + flipCount;
                //   必须 < 总页数（确保右页存在，不能等于）
                if (nextIndex + 1 < comic.getTotalPages()) {
                    currentPageIndex = nextIndex;
                    loadCurrentPage();
                    updateProgressBar();
                    if (currentPageIndex + 1 < comic.getTotalPages()) {
                        preloadImage(comic.getImagePaths().get(currentPageIndex + 1));
                    }
                }
            } else {
                if (currentPageIndex + 1 < comic.getTotalPages()) {
                    currentPageIndex += 1;
                    loadCurrentPage();
                    updateProgressBar();
                    if (currentPageIndex < comic.getTotalPages() - 1) {
                        preloadImage(comic.getImagePaths().get(currentPageIndex + 1));
                    }
                }
            }
        }
    }

    // 跳转到指定页面
    private void goToPage(int pageIndex) {
        if (pageIndex >= 0 && pageIndex < comic.getTotalPages()) {
            Log.i(TAG, "ReaderActivity: 跳转到页面 " + pageIndex);

            // 连续滚动模式：直接滚动到目标页并置顶显示
            if (isContinuousMode() && pdfScrollLayoutManager != null) {
                currentPageIndex = pageIndex;
                pdfScrollLayoutManager.scrollToPositionWithOffset(pageIndex, 0);
                if (pageSeekBar != null) pageSeekBar.setProgress(pageIndex);
                updatePageInfo();
                return;
            }

            // 单页模式使用 ViewPager2 时，直接翻页
            if (!isDoublePageMode && !comic.isEbook() && comicViewPager != null && readerPagerAdapter != null) {
                comicViewPager.setCurrentItem(pageIndex, true);
                return;
            }

            // 更新当前页码
            currentPageIndex = pageIndex;

            // 加载对应页面
            if (comic.isPdf()) {
                if (isDoublePageMode) {
                    // 双页模式：确保左右两侧都有图（右页必须存在）
                    int totalPages = comic.getTotalPages();
                    // 确保 pageIndex 在有效范围内
                    if (pageIndex < 0) pageIndex = 0;
                    if (pageIndex >= totalPages) pageIndex = totalPages - 1;
                    // 确保右页存在（pageIndex + 1 < totalPages）
                    if (pageIndex + 1 >= totalPages) {
                        pageIndex = Math.max(0, totalPages - 2);
                    }
                    currentPageIndex = pageIndex;
                    renderPdfDoublePage(pageIndex);
                } else {
                    renderPdfPage(pageIndex);
                }
            } else if (comic.isEbook()) {
                loadEbookChapter(pageIndex);
            } else {
                loadCurrentPage();
                // 预加载前后页面
                if (currentPageIndex > 0) {
                    preloadImage(comic.getImagePaths().get(currentPageIndex - 1));
                }
                if (currentPageIndex < comic.getTotalPages() - 1) {
                    preloadImage(comic.getImagePaths().get(currentPageIndex + 1));
                }
            }

            // 进度条会在页面加载完成后自动更新，这里不需要重复更新
        } else {
            Log.i(TAG, "ReaderActivity: 无效的页面索引 " + pageIndex + "，总页数: " + comic.getTotalPages());
        }
    }



    private void zoomOut() {
        isZoomed = false;
        isZoomedOut = false;

        // 电子书 WebView 放大态还原：把 WebView 缩回 1 倍（内联判断，不引用 dispatchTouchEvent 局部变量）
        boolean ebookModeActive = comic != null && comic.isEbook() && ebookWebView != null
                && ebookWebView.getVisibility() == View.VISIBLE;
        if (ebookModeActive) {
            for (int i = 0; i < 8; i++) {
                if (!ebookWebView.canZoomOut()) break;
                if (!ebookWebView.zoomOut()) break;
            }
            return;
        }

        if (!isDoublePageMode) {
            // [E.1] 单页图片模式（非 PDF/非电子书）：用当前页真实 PhotoView 还原
            if (comic != null && !comic.isPdf() && !comic.isEbook()
                    && comicViewPager != null && readerPagerAdapter != null) {
                PhotoView active = getActiveSinglePagePhotoView();
                if (active != null) {
                    active.setScale(1.0f, true); // 还原到1倍，带动画
                    return;
                }
            }
            comicImageView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            comicImageView.setScale(1.0f, true); // 还原到1倍，带动画
        } else {
            // 双页模式下也需要还原缩放
            comicImageLeftView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            comicImageRightView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            comicImageLeftView.setScale(1.0f, true);
            comicImageRightView.setScale(1.0f, true);
        }
    }

    // 设置PhotoView的缩放限制和监听器
    // 初始化图片位置，让图片填满整个容器，内容由fitCenter居中
    private void initializeImagePosition() {
        RelativeLayout.LayoutParams imageParams = (RelativeLayout.LayoutParams) comicImageView.getLayoutParams();
        if (imageParams != null) {
            // 移除所有对齐规则，match_parent 自然填充父容器
            for (int rule : new int[]{
                    RelativeLayout.ALIGN_PARENT_TOP, RelativeLayout.ALIGN_PARENT_BOTTOM,
                    RelativeLayout.ALIGN_PARENT_LEFT, RelativeLayout.ALIGN_PARENT_RIGHT,
                    RelativeLayout.ALIGN_PARENT_START, RelativeLayout.ALIGN_PARENT_END,
                    RelativeLayout.CENTER_IN_PARENT, RelativeLayout.CENTER_HORIZONTAL,
                    RelativeLayout.CENTER_VERTICAL,
                    RelativeLayout.ABOVE, RelativeLayout.BELOW,
                    RelativeLayout.LEFT_OF, RelativeLayout.RIGHT_OF,
                    RelativeLayout.START_OF, RelativeLayout.END_OF,
                    RelativeLayout.ALIGN_TOP, RelativeLayout.ALIGN_BOTTOM,
                    RelativeLayout.ALIGN_LEFT, RelativeLayout.ALIGN_RIGHT,
                    RelativeLayout.ALIGN_START, RelativeLayout.ALIGN_END,
                    RelativeLayout.ALIGN_BASELINE}) {
                imageParams.removeRule(rule);
            }
            imageParams.topMargin = 0;
            imageParams.bottomMargin = 0;
            imageParams.leftMargin = 0;
            imageParams.rightMargin = 0;
            comicImageView.setLayoutParams(imageParams);
        }

        RelativeLayout.LayoutParams doublePageParams = (RelativeLayout.LayoutParams) doublePageLayout.getLayoutParams();
        if (doublePageParams != null) {
            for (int rule : new int[]{
                    RelativeLayout.ALIGN_PARENT_TOP, RelativeLayout.ALIGN_PARENT_BOTTOM,
                    RelativeLayout.ALIGN_PARENT_LEFT, RelativeLayout.ALIGN_PARENT_RIGHT,
                    RelativeLayout.CENTER_IN_PARENT, RelativeLayout.CENTER_HORIZONTAL,
                    RelativeLayout.CENTER_VERTICAL}) {
                doublePageParams.removeRule(rule);
            }
            doublePageParams.topMargin = 0;
            doublePageParams.bottomMargin = 0;
            doublePageParams.leftMargin = 0;
            doublePageParams.rightMargin = 0;
            doublePageLayout.setLayoutParams(doublePageParams);
        }

        // 强制刷新布局确保更改生效
        mainContainer.requestLayout();
    }

    private void setupPhotoViewScaleSettings() {
        // 设置缩放限制（默认最大3倍，这里设置为5倍以提供更大的缩放范围）
        float minScale = MIN_READER_SCALE;    // 最小缩放比例（可缩小到原始显示尺寸的 80%）
        float maxScale = 5.0f;    // 最大缩放比例（5倍放大）
        float midScale = 2.5f;    // 中间缩放比例

        // 单页模式的缩放设置
        comicImageView.setMinimumScale(minScale);
        comicImageView.setMaximumScale(maxScale);
        comicImageView.setMediumScale(midScale);
        comicImageView.setOnDoubleTapListener(null); // [G] 禁用内置双击缩放，避免与双击放大逻辑叠加

        // 双页模式的缩放设置
        comicImageLeftView.setMinimumScale(minScale);
        comicImageLeftView.setMaximumScale(maxScale);
        comicImageLeftView.setMediumScale(midScale);
        comicImageLeftView.setOnDoubleTapListener(null);

        comicImageRightView.setMinimumScale(minScale);
        comicImageRightView.setMaximumScale(maxScale);
        comicImageRightView.setMediumScale(midScale);
        comicImageRightView.setOnDoubleTapListener(null);

        // 单页模式的缩放监听器
        comicImageView.setOnMatrixChangeListener(matrix -> {
            float currentScale = comicImageView.getScale();
            isZoomed = currentScale > 1.0f;
            isZoomedOut = currentScale < 1.0f - 0.01f;
        });

        // 双页模式的缩放监听器
        comicImageLeftView.setOnMatrixChangeListener(matrix -> {
            float leftScale = comicImageLeftView.getScale();
            float rightScale = comicImageRightView.getScale();
            isZoomed = leftScale > 1.0f || rightScale > 1.0f;
            isZoomedOut = leftScale < 1.0f - 0.01f || rightScale < 1.0f - 0.01f;
        });

        comicImageRightView.setOnMatrixChangeListener(matrix -> {
            float leftScale = comicImageLeftView.getScale();
            float rightScale = comicImageRightView.getScale();
            isZoomed = leftScale > 1.0f || rightScale > 1.0f;
            isZoomedOut = leftScale < 1.0f - 0.01f || rightScale < 1.0f - 0.01f;
        });
    }

    /** 取当前窗口屏幕尺寸（与 dispatchTouchEvent 内计算一致） */
    private float[] getScreenSize() {
        float width;
        float height;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.view.WindowMetrics windowMetrics = getWindowManager().getCurrentWindowMetrics();
            android.graphics.Rect bounds = windowMetrics.getBounds();
            width = bounds.width();
            height = bounds.height();
        } else {
            width = getWindowManager().getDefaultDisplay().getWidth();
            height = getWindowManager().getDefaultDisplay().getHeight();
        }
        return new float[]{width, height};
    }

    /**
     * [E.2] 单页图片模式（ViewPager2）下，取当前页真实显示的 PhotoView 实例。
     * ViewPager2 内部是 RecyclerView，通过 ViewHolder 取出当前页的 photoView。
     */
    private PhotoView getActiveSinglePagePhotoView() {
        if (comicViewPager == null || readerPagerAdapter == null) return null;
        View child = comicViewPager.getChildAt(0);
        if (!(child instanceof RecyclerView)) return null;
        RecyclerView inner = (RecyclerView) child;
        RecyclerView.ViewHolder vh = inner.findViewHolderForAdapterPosition(currentPageIndex);
        if (vh instanceof ReaderPagerAdapter.PageViewHolder) {
            return ((ReaderPagerAdapter.PageViewHolder) vh).photoView;
        }
        return null;
    }

    // ============ [G] 双击放大 / 单击区域分派 ============

    /**
     * 统一入口：区分单击与双击。
     * 双击（第二击按下 − 第一击抬起 <= DOUBLE_TAP_TIMEOUT_MS，与 PhotoView / GestureDetector 同口径）
     * → 取消待执行单击并执行双击放大；否则记下本次抬手时刻并延迟执行单击动作（等可能的第二击）。
     */
    private void handleTapGesture(float x, float y, long downTime) {
        long now = SystemClock.uptimeMillis();
        if (firstTapUpTime != 0 && downTime - firstTapUpTime >= 0
                && downTime - firstTapUpTime <= DOUBLE_TAP_TIMEOUT_MS) {
            cancelPendingSingleTap();
            firstTapUpTime = 0;
            performDoubleTapZoom(x, y);
        } else {
            firstTapUpTime = now;
            scheduleSingleTap(x, y);
        }
    }

    private void scheduleSingleTap(float x, float y) {
        pendingTapX = x;
        pendingTapY = y;
        cancelPendingSingleTap();
        pendingSingleTapRunnable = new Runnable() {
            @Override
            public void run() {
                executeSingleTapAction(pendingTapX, pendingTapY);
            }
        };
        tapHandler.postDelayed(pendingSingleTapRunnable, DOUBLE_TAP_TIMEOUT_MS);
    }

    private void cancelPendingSingleTap() {
        if (pendingSingleTapRunnable != null) {
            tapHandler.removeCallbacks(pendingSingleTapRunnable);
            pendingSingleTapRunnable = null;
        }
    }

    /**
     * 以「当前真正显示的 PhotoView」的 scale 刷新放大/缩小标记。
     * <p>★必须兜这一手：isZoomed/isZoomedOut 平时靠矩阵回调维护，而 PhotoView 预绑定邻页、
     * 动画收尾等都会回调到同一个监听，可能把当前页的缩小标记冲掉；单击判定直接读实际缩放，
     * 保证「缩到 80% 停住后点一下必复原」不依赖回调时序。</p>
     */
    private void syncZoomFlagsFromActiveView() {
        if (syncCompareEnabled || isContinuousMode()) return;
        if (comic != null && comic.isEbook()) return;
        if (isDoublePageMode) {
            if (comicImageLeftView == null || comicImageRightView == null) return;
            float leftScale = comicImageLeftView.getScale();
            float rightScale = comicImageRightView.getScale();
            isZoomed = leftScale > 1.0f || rightScale > 1.0f;
            isZoomedOut = leftScale < 1.0f - 0.01f || rightScale < 1.0f - 0.01f;
            return;
        }
        if (comic != null && !comic.isPdf() && comicViewPager != null && readerPagerAdapter != null) {
            // 单页图片（ViewPager2）：取当前页真实 PhotoView；取不到就保留现有标记，别误清
            PhotoView active = getActiveSinglePagePhotoView();
            if (active != null) {
                float scale = active.getScale();
                isZoomed = scale > 1.0f;
                isZoomedOut = scale < 1.0f - 0.01f;
            }
            return;
        }
        // PDF / 兜底：comicImageView
        if (comicImageView != null) {
            float scale = comicImageView.getScale();
            isZoomed = scale > 1.0f;
            isZoomedOut = scale < 1.0f - 0.01f;
        }
    }

    /**
     * 单击动作：按当前模式/缩放状态分派（放大/缩小态还原优先）。
     */
    private void executeSingleTapAction(float x, float y) {
        // 先用当前显示视图的真实缩放校正标记，再判断是否属于缩放态
        syncZoomFlagsFromActiveView();
        // 缩放态（放大或缩小）：单击只还原到原始大小，不触发其它逻辑（同步比较中忽略底层缩放态）
        if ((isZoomed || isZoomedOut) && !syncCompareEnabled) {
            if (isContinuousMode()) {
                resetContinuousZoom();
            } else {
                zoomOut();
            }
            return;
        }

        // 同步比较：单击放大中的面板 = 还原缩放；未放大照常走下面九宫格翻页
        if (syncCompareEnabled) {
            PhotoView p = findSyncPhotoAt(x, y);
            if (isSyncPhotoZoomed(p)) {
                resetSyncPhotoZoom(p);
                return;
            }
        }

        // 连续滚动模式区域逻辑（仅未放大时）
        if (isContinuousMode()) {
            // [B] 放大态已在上面处理；此处为未放大时的区域行为
            float[] size = getScreenSize();
            float width = size[0];
            float centerStart = width * 0.33f;
            float centerEnd = width * 0.67f;
            if (x > centerStart && x < centerEnd) {
                toggleNavigationVisibility();
            } else if (Math.abs(pdfZoomScale - 1.0f) > 0.01f) {
                resetContinuousZoom(); // 放大或缩小状态：点击两侧还原到原始大小
            } else if (autoNextChapterEnabled) {
                boolean atTop = (pdfScrollRecycler == null) || !pdfScrollRecycler.canScrollVertically(-1);
                boolean atBottom = (pdfScrollRecycler == null) || !pdfScrollRecycler.canScrollVertically(1);
                boolean isPrevSide = x <= centerStart;
                boolean isNextSide = x >= centerEnd;
                if (atTop && isPrevSide) {
                    promptAdjacentChapter(false);
                } else if (atBottom && isNextSide) {
                    promptAdjacentChapter(true);
                } else {
                    resetContinuousZoom(); // 非边界保持原行为（未缩放时为无操作）
                }
            } else {
                resetContinuousZoom();
            }
            return;
        }

        // 普通/双页/电子书九宫格区域逻辑（未放大、非连续模式）
        float[] size = getScreenSize();
        float width = size[0];
        float height = size[1];
        // 同步比较 + 「同步翻页」关闭：点哪个面板就只翻哪个窗口的漫画。
        // 落在对比面板 → 只翻对比漫画（syncComparePrevPage / syncCompareNextPage）；
        // 落在原漫画面板 / 「同步翻页」开着 → 照旧翻主漫画（两窗联动）。蓝区仍是切导航栏。
        boolean comparePanelTap = syncCompareEnabled && !syncPagingEnabled
                && isSyncPointInComparePanel(x, y);
        if (isPrevPageArea(x, y, width, height)) {
            if (comparePanelTap) {
                syncComparePrevPage();
            } else {
                showPreviousPage();
            }
        } else if (isNextPageArea(x, y, width, height)) {
            if (comparePanelTap) {
                syncCompareNextPage();
            } else {
                showNextPage();
            }
        } else if (isMiddleLeftArea(x, y, width, height)) {
            if (comparePanelTap) {
                syncComparePrevPage();
            } else {
                showPreviousPage();
            }
        } else if (isMiddleRightArea(x, y, width, height)) {
            if (comparePanelTap) {
                syncCompareNextPage();
            } else {
                showNextPage();
            }
        } else if (isBlueArea(x, y, width, height)) {
            toggleNavigationVisibility();
        }
    }

    /**
     * [G] 双击缩放：缩小态（80%~100%）点一下直接复原到原始大小；否则放大 1 倍（固定 ×2）。
     * 仅单/双页图片与 PDF 模式生效。用视图自身的 min/max scale 兜底 clamp，杜绝 Scale 越界异常。
     */
    private void performDoubleTapZoom(float x, float y) {
        // 仅单/双页图片与 PDF 模式生效（连续滚动/电子书不双击放大）
        boolean ebookActive = comic != null && comic.isEbook() && ebookWebView != null
                && ebookWebView.getVisibility() == View.VISIBLE;
        if (isContinuousMode() || ebookActive) {
            return;
        }
        // 同步比较：分屏里不做放大（底层阅读视图已被覆盖层盖住，放大看不见也没意义）
        if (syncCompareEnabled) {
            return;
        }

        float[] size = getScreenSize();
        float screenWidth = size[0];

        if (isDoublePageMode) {
            // 点中哪一侧就放大那一侧的 PhotoView
            PhotoView targetView = (x <= screenWidth / 2f) ? comicImageLeftView : comicImageRightView;
            if (targetView == null) return;
            float cur = targetView.getScale();
            float minScale = targetView.getMinimumScale();
            float maxScale = targetView.getMaximumScale();
            float target = getDoubleTapTargetScale(cur, minScale, maxScale);
            if (target <= cur + 0.01f) return; // 已达上限不重复放大
            targetView.setScale(target, true);
        } else if (comic != null && !comic.isPdf() && comicViewPager != null && readerPagerAdapter != null) {
            // 单页图片：取当前页真实 PhotoView 放大
            PhotoView active = getActiveSinglePagePhotoView();
            if (active == null) {
                float cur = comicImageView.getScale();
                float minScale = comicImageView.getMinimumScale();
                float maxScale = comicImageView.getMaximumScale();
                float target = getDoubleTapTargetScale(cur, minScale, maxScale);
                if (target <= cur + 0.01f) return;
                comicImageView.setScale(target, true);
                return;
            }
            float cur = active.getScale();
            float minScale = active.getMinimumScale();
            float maxScale = active.getMaximumScale();
            float target = getDoubleTapTargetScale(cur, minScale, maxScale);
            if (target <= cur + 0.01f) return;
            active.setScale(target, true);
        } else {
            // PDF / 兜底：comicImageView
            if (comicImageView == null) return;
            float cur = comicImageView.getScale();
            float minScale = comicImageView.getMinimumScale();
            float maxScale = comicImageView.getMaximumScale();
            float target = getDoubleTapTargetScale(cur, minScale, maxScale);
            if (target <= cur + 0.01f) return;
            comicImageView.setScale(target, true);
        }
    }

    /**
     * 双击目标倍率：缩小态（scale < 1）直接回原始大小 1.0；
     * 其余按 ×2 放大并夹在视图的 [min, max] 之间（用视图自身范围兜底，杜绝越界异常）。
     */
    private float getDoubleTapTargetScale(float cur, float minScale, float maxScale) {
        if (cur < 1.0f - 0.01f) {
            return 1.0f;
        }
        return Math.min(Math.max(cur * 2.0f, minScale), maxScale);
    }

    /**
     * 初始化 ViewPager2（单页模式滑动翻页）
     * 在漫画加载完成后调用
     */
    private void setupViewPager2() {
        if (comicViewPager == null || comic == null) return;
        if (comic.isEbook() || comic.isPdf()) return;

        readerPagerAdapter = new ReaderPagerAdapter(this, comic, pdfRenderer);
        comicViewPager.setAdapter(readerPagerAdapter);

        comicViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageScrollStateChanged(int state) {
                // IDLE = 整页已落位 → 立刻放开点击翻页。
                // ★只把 SETTLING（平滑翻页动画 / 甩完的惯性收尾）算作「翻页未完成」，
                //   **绝不能把 DRAGGING 算进来**：手指按下 RecyclerView 就先进入 DRAGGING，
                //   而横滑翻页是「按下 → 拖 → 抬手时由本 Activity 调 showNextPage()」，
                //   在 DRAGGING 立闸等于把抬手那一次翻页自己挡掉 ——
                //   表现就是「横滑翻不了页、要一直滑，还停在两页之间」。
                if (state == ViewPager2.SCROLL_STATE_SETTLING) {
                    long cap = SystemClock.uptimeMillis() + PAGE_TURN_GUARD_MS;
                    if (cap > pageTurnGuardUntil) pageTurnGuardUntil = cap;
                } else if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    pageTurnGuardUntil = 0L;
                }
            }

            @Override
            public void onPageSelected(int position) {
                // 新页恒以原始大小显示：清掉上一页遗留的放大/缩小状态（缩到 80% 后仍可横滑翻页）
                isZoomed = false;
                isZoomedOut = false;
                comicViewPager.setUserInputEnabled(true);
                // 双页模式下不更新 currentPageIndex（由 loadDoublePage() 处理）
                if (isDoublePageMode) {
                    return;
                }
                currentPageIndex = position;
                updatePageInfo();
                updateProgressBar();
                updateTitleDisplay();
                if (!comic.isPdf()) {
                    if (currentPageIndex > 0) {
                        preloadImage(comic.getImagePaths().get(currentPageIndex - 1));
                    }
                    if (currentPageIndex + 1 < comic.getTotalPages()) {
                        preloadImage(comic.getImagePaths().get(currentPageIndex + 1));
                    }
                }
                comicStorage.saveReadingProgress(comic.getPath(), currentPageIndex);
            }
        });

        readerPagerAdapter.setOnScaleChangedListener(new ReaderPagerAdapter.OnScaleChangedListener() {
            @Override
            public void onScaleChanged(float scale) {
                comicViewPager.setUserInputEnabled(scale <= 1.0f);
                isZoomed = (scale > 1.0f);
                isZoomedOut = (scale < 1.0f - 0.01f);
            }
        });

        comicViewPager.setCurrentItem(currentPageIndex, false);
        // 根据双页模式设置可见性
        if (isDoublePageMode) {
            comicViewPager.setVisibility(View.GONE);
            doublePageLayout.setVisibility(View.VISIBLE);
            comicImageView.setVisibility(View.GONE);
        } else {
            comicViewPager.setVisibility(View.VISIBLE);
            comicImageView.setVisibility(View.GONE);
            doublePageLayout.setVisibility(View.GONE);
        }
        ebookWebView.setVisibility(View.GONE);
    }

    private void resetZoom() {
        isZoomed = false;
        isZoomedOut = false;
        if (!isDoublePageMode) {
            comicImageView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            comicImageView.setScale(1.0f, false);
        } else {
            comicImageLeftView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            comicImageRightView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            comicImageLeftView.setScale(1.0f, false);
            comicImageRightView.setScale(1.0f, false);
        }
    }

    private void toggleNavigationVisibility() {
        if (isNavigationVisible) {
            hideNavigation();
        } else {
            showNavigation();
        }
    }

    // 切换底部菜单的显示状态
    private void toggleBottomMenu() {
        if (bottomMenu.getVisibility() == View.VISIBLE) {
            hideNavigation();
        } else {
            showBottomMenu();
        }
    }

    // 显示底部菜单
    private void showBottomMenu() {
        // 导航栏作为覆盖层，不改变图片位置
        int bottomMenuHeight = bottomMenu.getHeight();
        if (bottomMenuHeight <= 0) {
            bottomMenu.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            bottomMenuHeight = bottomMenu.getMeasuredHeight();
        }
        final int finalHeight = bottomMenuHeight > 0 ? bottomMenuHeight : 200;

        bottomMenu.setTranslationY(finalHeight);
        bottomMenu.setVisibility(View.VISIBLE);
        bottomMenu.animate()
                .translationY(0)
                .setDuration(300)
                .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                .start();

        bottomMenu.bringToFront();
        updatePageInfo();
        hideSettingsMenu();
        hideMoreMenu();
    }

    // 显示跳转页码对话框（目录按钮）
    private void showJumpPageDialog() {
        // 创建页码数组
        String[] pages = new String[comic.getTotalPages()];
        for (int i = 0; i < comic.getTotalPages(); i++) {
            pages[i] = "第 " + (i + 1) + " 页";
        }

        // 预览宫格只对图片漫画开放（PDF / 电子书隐藏该入口），与页码行左侧预览图标保持同一判据；
        // 点击「预览」会关闭本弹框并走与缩略图图标完全相同的入口 showThumbnailOverlay()
        boolean previewable = !(comic.isPdf() || comic.isEbook());

        // 统一为玻璃弹框（仿 promptAdjacentChapter 观感），点选即跳页并关闭；
        // 「预览」放在「取消」左边（主按钮栏左槽位），不可预览时传 null 自动隐藏
        // ★目录行用紧凑版（singleChoiceCompact）：上下内边距 14dp→6dp，弹框限高不变，
        //   同一屏能多显示约三分之一的页码
        androidx.appcompat.app.AlertDialog dlg = GlassDialogs.singleChoiceCompact(this, isDarkMode, "选择页码", pages, currentPageIndex,
                (which) -> goToPage(which),
                previewable ? "预览" : null,
                previewable ? (() -> showThumbnailOverlay()) : null,
                "取消", null);
        // 「预览 / 取消」的左右摆位跟随使用习惯（右手 → 预览在右，见 applyHandHabitPrimarySide）
        applyHandHabitPrimarySide(dlg);
    }

    // 显示帮助遮罩层
    private void showHelpOverlay() {
        // 先显示gridHintOverlay，再显示helpOverlay
        gridHintOverlay.setVisibility(View.VISIBLE);
        helpOverlay.setVisibility(View.VISIBLE);
        // 确保点击事件正确绑定
        helpOverlay.setOnClickListener(v -> hideHelpOverlay());
    }

    // 判断是否点击了上一页区域
    private boolean isPrevPageArea(float x, float y, float width, float height) {
        float thirdWidth = width / 3;
        float thirdHeight = height / 3;

        // 首先检查是否点击了中中区域（所有模式下都显示/隐藏导航栏）
        if (isBlueArea(x, y, width, height)) {
            return false;
        }

        switch (pageMode) {
            case 1: // 全屏模式：除中中区域外，所有区域都是下一页，没有上一页区域
                return false;
            case 2: // 左右模式：左侧区域（左上、左中、左下）是上一页
                return x < thirdWidth;
            default: // 经典模式：上半部分区域（左上、中上、右上）是上一页
                return y < thirdHeight;
        }
    }

    // 判断是否点击了下一页区域
    private boolean isNextPageArea(float x, float y, float width, float height) {
        float thirdWidth = width / 3;
        float thirdHeight = height / 3;

        // 首先检查是否点击了中中区域（所有模式下都显示/隐藏导航栏）
        if (isBlueArea(x, y, width, height)) {
            return false;
        }



        switch (pageMode) {
            case 1: // 全屏模式：除中中区域外，所有区域都是下一页
                return true;
            case 2: // 左右模式：右侧区域（右上、右中、右下）是下一页
                return x > thirdWidth * 2;
            default: // 经典模式：下半部分区域（左下、中下、右下）是下一页
                return y > thirdHeight * 2;
        }
    }

    // 判断是否点击了中左区域（左中）
    private boolean isMiddleLeftArea(float x, float y, float width, float height) {
        float thirdWidth = width / 3;
        float thirdHeight = height / 3;
        // 中左区域：x < 1/3宽度 且 y在1/3-2/3高度之间
        return x < thirdWidth && y >= thirdHeight && y <= thirdHeight * 2;
    }

    // 判断是否点击了中右区域（右中）
    private boolean isMiddleRightArea(float x, float y, float width, float height) {
        float thirdWidth = width / 3;
        float thirdHeight = height / 3;
        // 中右区域：x > 2/3宽度 且 y在1/3-2/3高度之间
        return x > thirdWidth * 2 && y >= thirdHeight && y <= thirdHeight * 2;
    }

    // 判断是否点击了蓝色区域（中间区域）
    private boolean isBlueArea(float x, float y, float width, float height) {
        float thirdWidth = width / 3;
        float thirdHeight = height / 3;

        // 左右模式下，中间一整列（中上、中中、中下）都显示/隐藏导航栏
        if (pageMode == 2) {
            return x >= thirdWidth && x <= thirdWidth * 2;
        }

        // 其他模式下，只有中中区域显示/隐藏导航栏
        return x >= thirdWidth && x <= thirdWidth * 2 &&
                y >= thirdHeight && y <= thirdHeight * 2;
    }

    // 隐藏帮助遮罩层
    private void hideHelpOverlay() {
        helpOverlay.setVisibility(View.GONE);
        gridHintOverlay.setVisibility(View.GONE);
    }

    // 预览宫格总览：仅支持图片漫画。点击宫格中的某张预览跳转到对应页。
    private void showThumbnailOverlay() {
        if (comic == null) return;
        // 按需求仅对图片漫画开放，PDF / 电子书暂不走此入口
        if (comic.isPdf() || comic.isEbook()) {
            FileUtils.makeText(ReaderActivity.this, "预览功能仅支持图片漫画");
            return;
        }
        List<String> paths = comic.getImagePaths();
        if (paths == null || paths.isEmpty()) {
            FileUtils.makeText(ReaderActivity.this, "没有可显示的图片");
            return;
        }
        // 先收起更多菜单，避免遮挡
        hideMoreMenu();
        if (thumbnailAdapter == null) {
            thumbnailGridManager = new GridLayoutManager(this, currentThumbColumns);
            thumbnailRecycler.setLayoutManager(thumbnailGridManager);
            thumbnailGridDecoration = new GridSpacingItemDecoration(currentThumbColumns, 8, true);
            thumbnailRecycler.addItemDecoration(thumbnailGridDecoration);
            thumbnailAdapter = new ThumbnailGridAdapter(this, paths, currentThumbColumns);
            thumbnailAdapter.setOnThumbClickListener(position -> {
                if (thumbnailAdapter != null) {
                    thumbnailAdapter.setCurrentPosition(position);
                }
                hideThumbnailOverlay();
                goToPage(position);
            });
            thumbnailRecycler.setAdapter(thumbnailAdapter);
        }
        // 应用当前列数并高亮对应按钮
        thumbnailGridManager.setSpanCount(currentThumbColumns);
        thumbnailAdapter.setColumnCount(currentThumbColumns);
        thumbnailAdapter.setOrientation(currentThumbVertical);
        // 应用是否显示文件名（全局通用设置）
        thumbnailAdapter.setShowName(currentThumbShowName);
        // 高亮当前所在页
        thumbnailAdapter.setCurrentPosition(currentPageIndex);
        thumbnailAdapter.notifyDataSetChanged();
        updateColButtons(currentThumbColumns);
        updateOrientButton();
        updateNameButton();
        thumbnailOverlayVisible = true;
        // 内容 edge-to-edge：浮层顶边在屏幕 y=0（状态栏之后），须自行让开状态栏高度，
        // 否则顶部标题栏（预览 / 列数 / 方向 / 显示 / 关闭）会顶进系统状态栏。
        applyThumbnailOverlayStatusBarInset();
        thumbnailOverlay.setVisibility(View.VISIBLE);
        // 半透明黑遮罩盖住了状态栏下方内容，状态栏图标亮暗需按遮罩底色重判（恒为白色）
        updateStatusBarIconTone();
        // 按钮行回到最左：窄屏上用户上次可能滑到了「隐藏名称」一侧，
        // 若保留该位置，重开预览时最常用的「3列/4列/5列」会被滚出视野
        if (thumbnailColScroll != null) thumbnailColScroll.scrollTo(0, 0);
        // 定位到当前页：用一次性布局监听，待宫格完成布局（含列数/方向变化、GONE→VISIBLE 重开后）
        // 再 scrollToPosition，避免待滚动位置被后续布局 pass 清掉而停在首页。post 作为兜底补一次。
        scrollThumbnailToCurrentOnce();
    }

    // 打开预览时可靠地滚到当前页：布局监听 + post 双保险，覆盖首次打开与切换阅读模式后重开
    private void scrollThumbnailToCurrentOnce() {
        final int target = currentPageIndex;
        thumbnailRecycler.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                        int oldLeft, int oldTop, int oldRight, int oldBottom) {
                thumbnailRecycler.removeOnLayoutChangeListener(this);
                thumbnailRecycler.scrollToPosition(target);
                updateThumbnailScrollThumb();
            }
        });
        thumbnailRecycler.post(() -> {
            thumbnailRecycler.scrollToPosition(target);
            updateThumbnailScrollThumb();
        });
    }

    // 预览列数切换（3/4/5）：同步 GridLayoutManager、间距装饰与适配器尺寸
    private void setThumbColumns(int col) {
        if (col == currentThumbColumns) return;
        currentThumbColumns = col;
        // 全局通用：记住这次选择的列数，下次所有图片漫画都沿用
        comicStorage.saveThumbColumns(col);
        thumbnailGridManager.setSpanCount(col);
        thumbnailAdapter.setColumnCount(col);
        // 间距装饰按新列数重建，保证首行/列边距正确
        thumbnailRecycler.removeItemDecoration(thumbnailGridDecoration);
        thumbnailGridDecoration = new GridSpacingItemDecoration(col, 8, true);
        thumbnailRecycler.addItemDecoration(thumbnailGridDecoration);
        thumbnailAdapter.notifyDataSetChanged();
        updateColButtons(col);
        thumbnailRecycler.post(this::updateThumbnailScrollThumb);
    }

    // 高亮当前选中的列数按钮（选中态用强调色描边+文字，底色保持透明，不与标题栏同色）
    private void updateColButtons(int col) {
        int accent = getResources().getColor(R.color.colorAccent);
        int white = getResources().getColor(android.R.color.white);
        thumbCol3.setBackgroundResource(col == 3 ? R.drawable.thumb_btn_bg_sel : R.drawable.thumb_btn_bg);
        thumbCol4.setBackgroundResource(col == 4 ? R.drawable.thumb_btn_bg_sel : R.drawable.thumb_btn_bg);
        thumbCol5.setBackgroundResource(col == 5 ? R.drawable.thumb_btn_bg_sel : R.drawable.thumb_btn_bg);
        thumbCol3.setTextColor(col == 3 ? accent : white);
        thumbCol4.setTextColor(col == 4 ? accent : white);
        thumbCol5.setTextColor(col == 5 ? accent : white);
    }

    // 预览比例方向切换（竖/横）：同步适配器尺寸与按钮文字
    private void toggleThumbOrientation() {
        currentThumbVertical = !currentThumbVertical;
        // 全局通用：记住这次选择的方向，下次所有图片漫画都沿用
        comicStorage.saveThumbOrientation(currentThumbVertical);
        if (thumbnailAdapter != null) {
            thumbnailAdapter.setOrientation(currentThumbVertical);
            thumbnailAdapter.notifyDataSetChanged();
        }
        updateOrientButton();
        thumbnailRecycler.post(this::updateThumbnailScrollThumb);
    }

    // 同步竖/横按钮：文字显示当前比例方向；不加粉红色选中边框（普通白描边即可，文字本身已表状态）
    private void updateOrientButton() {
        if (thumbOrient == null) return;
        int white = getResources().getColor(android.R.color.white);
        thumbOrient.setText(currentThumbVertical ? "竖向" : "横向");
        thumbOrient.setBackgroundResource(R.drawable.thumb_btn_bg);
        thumbOrient.setTextColor(white);
    }

    // 预览是否显示文件名：切换全局通用设置并即时生效
    private void toggleThumbName() {
        currentThumbShowName = !currentThumbShowName;
        // 全局通用：记住这次选择，下次所有图片漫画都沿用
        comicStorage.saveThumbShowName(currentThumbShowName);
        if (thumbnailAdapter != null) {
            thumbnailAdapter.setShowName(currentThumbShowName);
            thumbnailAdapter.notifyDataSetChanged();
        }
        updateNameButton();
        thumbnailRecycler.post(this::updateThumbnailScrollThumb);
    }

    // 同步名称按钮：文字直接反映当前状态（显示中→「显示名称」，隐藏中→「隐藏名称」）；
    // 不加粉红色选中边框，普通白描边即可。
    private void updateNameButton() {
        if (thumbName == null) return;
        int white = getResources().getColor(android.R.color.white);
        thumbName.setText(currentThumbShowName ? "显示" : "隐藏");
        thumbName.setBackgroundResource(R.drawable.thumb_btn_bg);
        thumbName.setTextColor(white);
    }

    private void hideThumbnailOverlay() {
        thumbnailOverlayVisible = false;
        thumbnailOverlay.setVisibility(View.GONE);
        // 遮罩撤掉后，状态栏下方恢复为阅读画面背景 / 顶栏底色，图标亮暗需重判
        updateStatusBarIconTone();
    }

    // 自定义可拖拽滚动条：把右侧滑块/轨道的拖动映射到宫格 RecyclerView 的滚动位置，实现拖拽跳页
    private void setupThumbnailScrollbar() {
        View.OnTouchListener dragListener = (v, event) -> handleScrollbarTouch(event);
        thumbnailScrollThumb.setOnTouchListener(dragListener);
        // 轨道点击/拖动也跳转，便于直接定位
        thumbnailScrollTrack.setOnTouchListener((v, event) -> handleScrollbarTouch(event));
        thumbnailRecycler.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
                if (!thumbnailScrollDragging) {
                    updateThumbnailScrollThumb();
                }
            }
        });
    }

    private boolean handleScrollbarTouch(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            thumbnailScrollDragging = true;
            thumbnailRecycler.stopScroll();
            dragScrollbarTo(event.getRawY());
            return true;
        } else if (action == MotionEvent.ACTION_MOVE) {
            dragScrollbarTo(event.getRawY());
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            thumbnailScrollDragging = false;
            return true;
        }
        return false;
    }

    // 根据手指在轨道上的 Y 坐标（屏幕绝对坐标）更新滑块位置并滚动宫格
    private void dragScrollbarTo(float rawY) {
        if (thumbnailScrollTrack == null || thumbnailScrollThumb == null) return;
        int[] trackLoc = new int[2];
        thumbnailScrollTrack.getLocationOnScreen(trackLoc);
        int trackTop = trackLoc[1];
        int trackH = thumbnailScrollTrack.getHeight();
        int range = thumbnailRecycler.computeVerticalScrollRange();
        int extent = thumbnailRecycler.computeVerticalScrollExtent();
        if (trackH <= 0 || range <= extent) {
            updateThumbnailScrollThumb();
            return;
        }
        int thumbH = Math.max(40, (int) (extent * 1f / range * trackH));
        int maxThumbTop = trackH - thumbH;
        int yInTrack = (int) (rawY - trackTop);
        int thumbTop = Math.min(Math.max(yInTrack - thumbH / 2, 0), maxThumbTop);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) thumbnailScrollThumb.getLayoutParams();
        lp.height = thumbH;
        lp.topMargin = thumbTop;
        thumbnailScrollThumb.setLayoutParams(lp);
        // 滑块位置 -> 宫格滚动偏移，scrollBy 以像素为单位，与 computeVerticalScroll* 同量纲
        float fraction = maxThumbTop > 0 ? (thumbTop * 1f / maxThumbTop) : 0f;
        int targetOffset = (int) (fraction * (range - extent));
        int currentOffset = thumbnailRecycler.computeVerticalScrollOffset();
        int dy = targetOffset - currentOffset;
        if (dy != 0) {
            thumbnailRecycler.scrollBy(0, dy);
        }
    }

    // 依据宫格当前滚动位置刷新滑块高度与位置（内容放不下时才显示）
    private void updateThumbnailScrollThumb() {
        if (thumbnailScrollTrack == null || thumbnailScrollThumb == null) return;
        int trackH = thumbnailScrollTrack.getHeight();
        int range = thumbnailRecycler.computeVerticalScrollRange();
        int extent = thumbnailRecycler.computeVerticalScrollExtent();
        int offset = thumbnailRecycler.computeVerticalScrollOffset();
        if (trackH <= 0 || range <= extent) {
            thumbnailScrollThumb.setVisibility(View.GONE);
            return;
        }
        thumbnailScrollThumb.setVisibility(View.VISIBLE);
        int thumbH = Math.max(40, (int) (extent * 1f / range * trackH));
        int maxThumbTop = trackH - thumbH;
        int thumbTop = (int) (offset * 1f / (range - extent) * maxThumbTop);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) thumbnailScrollThumb.getLayoutParams();
        lp.height = thumbH;
        lp.topMargin = thumbTop;
        thumbnailScrollThumb.setLayoutParams(lp);
    }

    @Override
    public void onBackPressed() {
        if (thumbnailOverlayVisible) {
            hideThumbnailOverlay();
            return;
        }
        // 同步态返回键：菜单在前台时先收菜单（hideSettingsMenu/hideMoreMenu 只关浮层，
        // 不碰同步比较状态），否则退出同步比较
        if (syncCompareEnabled) {
            if (isSettingsMenuVisible) {
                hideSettingsMenu();
                return;
            }
            if (isMoreMenuVisible) {
                hideMoreMenu();
                return;
            }
            exitSyncCompare();
            return;
        }
        super.onBackPressed();
    }

    // 判断点击坐标是否在指定视图内（使用相对坐标）
    private boolean isPointInView(float x, float y, View view) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return false;
        }

        // 获取视图的边界
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        int viewLeft = location[0];
        int viewTop = location[1];
        int viewRight = viewLeft + view.getWidth();
        int viewBottom = viewTop + view.getHeight();

        // 获取当前窗口的位置
        int[] windowLocation = new int[2];
        getWindow().getDecorView().getLocationOnScreen(windowLocation);
        int windowLeft = windowLocation[0];
        int windowTop = windowLocation[1];

        // 将触摸坐标转换为屏幕坐标
        float screenX = x + windowLeft;
        float screenY = y + windowTop;

        boolean isInView = screenX >= viewLeft && screenX <= viewRight && screenY >= viewTop && screenY <= viewBottom;
        Log.i(TAG, "ReaderActivity: 检查视图内点击 - 视图: " + view.getId() +
                ", 触摸坐标: (" + x + "," + y + ") -> 屏幕坐标: (" + screenX + "," + screenY + ")" +
                ", 视图范围: [" + viewLeft + "," + viewTop + "] - [" + viewRight + "," + viewBottom + "]" +
                ", 结果: " + isInView);

        return isInView;
    }


    // 切换屏幕旋转档位：自动 / 关闭。手动档不在这里切（它靠「手动」按钮「点一次转 90°」进入）。
    private void setRotateMode(int mode) {
        if (rotateMode == mode) return; // 点当前已选中的档位：不做任何事
        rotateMode = mode;
        comicStorage.saveReaderRotateMode(mode);
        applyRotateSetting();
        updateSettingsMenuButtons();
    }

    // 「手动」按钮：不管当前停在哪一档，按下去就在**当前实际朝向**上再转 90°（竖屏 ↔ 横屏）。
    // ★第一次点会顺带把档位切成「手动」：否则点完还留在自动档，传感器会立刻按重力把屏幕转回去，
    //   看着就像「点了没反应」。之后再点，就在竖屏 / 横屏之间来回切。
    // ★目标朝向必须落盘：旋转会让阅读页重建（Manifest 没有声明 orientation 的 configChanges），
    //   重建后 onCreate → applyRotateSetting() 靠它把方向重新设回来，不记就转不动。
    private void rotateManually() {
        int current = (rotateMode == ComicStorage.ROTATE_MODE_MANUAL)
                ? comicStorage.loadReaderManualOrientation()
                : (currentOrientationIsLandscape()
                        ? ComicStorage.ROTATE_ORIENTATION_LANDSCAPE
                        : ComicStorage.ROTATE_ORIENTATION_PORTRAIT);
        int next = (current == ComicStorage.ROTATE_ORIENTATION_PORTRAIT)
                ? ComicStorage.ROTATE_ORIENTATION_LANDSCAPE
                : ComicStorage.ROTATE_ORIENTATION_PORTRAIT;
        comicStorage.saveReaderManualOrientation(next);
        rotateMode = ComicStorage.ROTATE_MODE_MANUAL;
        comicStorage.saveReaderRotateMode(ComicStorage.ROTATE_MODE_MANUAL);
        applyRotateSetting();
        updateSettingsMenuButtons();
    }

    // 屏幕当前实际是否为横屏：算「再转 90°」的起点要用真实朝向，不能用落盘值
    // （两者平时一致，但自动档下重力转过屏、之后才点「手动」时，落盘值还没同步，用它会转错方向）
    private boolean currentOrientationIsLandscape() {
        Configuration cfg = getResources().getConfiguration();
        return cfg != null && cfg.orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    // 切换「系统状态栏」显隐（仅阅读画面生效）。
    // 内容已是 edge-to-edge（布局与系统栏 inset 解耦），所以显隐状态栏不会引起主体画面重排；
    // 需要同步变化的只有顶栏让位高度（状态栏隐藏后顶栏应贴到屏幕顶部）。
    private void toggleStatusBarVisible() {
        statusBarVisible = !statusBarVisible;
        comicStorage.saveReaderStatusBarVisible(statusBarVisible);
        // 重新声明系统栏可见性并调整顶栏让位（幂等，不会触发内容区重排）
        immersiveApplied = false;
        setupImmersiveMode();
        // 页码浮层的位置两项都受状态栏影响：顶栏可见 → 锚点在顶栏下方（顶栏高度含状态栏）；
        // 顶栏隐藏 → 改用 topMargin 让开状态栏。所以这里**无条件**重算（幂等，不在导航可见时才跑）。
        applyPageNumberPosition();
        // 预览浮层的让位高度同样跟随状态栏可见性（幂等，未打开时只改一个 padding）
        applyThumbnailOverlayStatusBarInset();
        // 对比悬浮窗的顶边距也跟随状态栏显隐（幂等，只改一个 topMargin）
        updateCompareWindowTopMargin();
        updateSettingsMenuButtons();
    }

    // 顶栏让位高度：显示状态栏时 = 状态栏 + 操作栏；隐藏时仅操作栏
    private int getTopNavigationTotalHeight() {
        return (statusBarVisible ? getStatusBarHeight() : 0) + getActionBarHeight();
    }

    // 阅读画面「顶部位置」补偿：给内容视图统一补上内边距，把正文整体推离屏幕顶部，
    // 用于系统状态栏显示时避开它的遮挡（0=贴顶，即旧行为；设置项见设置菜单「顶部位置」）。
    // ★只作用于**阅读内容**（ViewPager2 / PhotoView / 双页 / 电子书 WebView / 连续滚动 RecyclerView）。
    //   顶部/底部页码行（40dp 固定高的浮层）**不在其中**：它们的位置由 applyPageNumberPosition()
    //   的锚点（BELOW 顶栏 / ABOVE 底栏，或贴屏幕上下 + 状态栏让位）决定，与「顶部位置」无关。
    //   —— 早先这里给顶部页码行也加了同值 paddingTop，而它的高度是固定的 40dp、内部 chip 是
    //   match_parent：paddingTop 一超过 40dp 内部 chip 就被挤成 0 高，表现为「页码选上边框后
    //   一调顶部位置，页码就看不见了」（滑块上限 120dp，必然踩到）。
    private void applyContentTopInset() {
        int px = Math.round(topOffsetDp * getResources().getDisplayMetrics().density);
        if (comicViewPager != null) {
            comicViewPager.setPadding(0, px, 0, 0);
        }
        if (comicImageView != null) {
            comicImageView.setPadding(0, px, 0, 0);
            // PhotoView 的基矩阵只在视图边界变化时重算，改内边距不触发 → 手动重算，
            // 否则 PDF 单页等走 comicImageView 的画面会保持旧矩阵（图仍贴在状态栏底下）。
            if (comicImageView.getAttacher() != null) {
                comicImageView.getAttacher().update();
            }
        }
        if (doublePageLayout != null) {
            doublePageLayout.setPadding(0, px, 0, 0);
        }
        if (ebookWebView != null) {
            // ★WebView 的正文位置既不吃 padding、也不稳吃父级给的 LayoutParams 边距：
            //   AOSP 的 WebView 继承 AbsoluteLayout，网页内容子 View 由 native 侧按自身
            //   (0,0) 全尺寸布局（WebView.java 通篇不引用 padding）；边距虽能把 WebView
            //   摆低，但 Chromium 会按新的视口重算初始缩放（useWideViewPort +
            //   loadWithOverviewMode），画面看起来仍旧「贴顶」。改用绘制期变换
            //   translationY：纯平移、不触发重排与重缩放，任何情况下都能把
            //   EPUB/MOBI 正文整体推下去（底部超出部分由父容器裁掉，与内边距语义一致）。
            ebookWebView.setTranslationY(px);
        }
        if (pdfScrollRecycler != null) {
            pdfScrollRecycler.setPadding(0, px, 0, 0);
        }
        // ★顶部页码行（pageInfoDisplay）刻意**不**跟这里走：它的高度固定 40dp、内部 chip 是
        //   match_parent，加 paddingTop 会把 chip 挤扁甚至挤没（>40dp 即完全不可见）；
        //   而且它本来就不该随「顶部位置」移动 —— 位置统一由 applyPageNumberPosition() 定。
    }

    /**
     * 显示亮度指示器
     */
    private void showBrightnessIndicator(float brightness) {
        // 取消之前的隐藏任务
        brightnessHideHandler.removeCallbacksAndMessages(null);

        if (brightnessIndicator.getVisibility() != View.VISIBLE) {
            brightnessIndicator.setAlpha(0f);
            brightnessIndicator.setVisibility(View.VISIBLE);
            brightnessIndicator.animate()
                    .alpha(1f)
                    .setDuration(150)
                    .start();
        }

        int percent = Math.round(brightness * 100);
        brightnessText.setText("亮度 " + percent + "%");
        brightnessProgressBar.setProgress(percent);

        // 根据亮度值改变图标透明度（模拟亮度变化）
        brightnessIcon.setAlpha(Math.max(0.12f, percent / 100f));

        // 几秒后自动隐藏
        hideBrightnessIndicatorDelayed();
    }

    /**
     * 延迟隐藏亮度指示器
     */
    private void hideBrightnessIndicatorDelayed() {
        brightnessHideHandler.removeCallbacksAndMessages(null);
        brightnessHideHandler.postDelayed(() -> {
            if (brightnessIndicator.getVisibility() == View.VISIBLE) {
                brightnessIndicator.animate()
                        .alpha(0f)
                        .setDuration(500)
                        .withEndAction(() -> brightnessIndicator.setVisibility(View.GONE))
                        .start();
            }
        }, 1000);
    }

    // 设置翻页模式
    private void setPageMode(int mode) {
        pageMode = mode;
        // 保存设置
        comicStorage.savePageMode(pageMode);
    }

    // 重构后的进度条更新方法
    private void updateProgressBar() {
        if (pageSeekBar != null && comic != null && comic.getTotalPages() > 0) {
            Log.i(TAG, "ReaderActivity: 更新进度条 - 总页数: " + comic.getTotalPages() + ", 当前页: " + currentPageIndex + ", 双页模式: " + isDoublePageMode);

            // 确保在UI线程中更新
            runOnUiThread(() -> {
                try {
                    // 双页模式下最大值为 totalPages - 2（确保右页存在）
                    int correctMax = isDoublePageMode ? Math.max(0, comic.getTotalPages() - 2) : comic.getTotalPages() - 1;

                    // 先更新最大值
                    if (pageSeekBar.getMax() != correctMax) {
                        Log.i(TAG, "ReaderActivity: 更新进度条最大值 - 从 " + pageSeekBar.getMax() + " 到 " + correctMax);
                        pageSeekBar.setMax(correctMax);
                    }

                    // 再更新当前进度（确保在有效范围内）
                    int clampedProgress = Math.min(currentPageIndex, correctMax);
                    if (pageSeekBar.getProgress() != clampedProgress) {
                        Log.i(TAG, "ReaderActivity: 更新进度条进度 - 从 " + pageSeekBar.getProgress() + " 到 " + clampedProgress);
                        pageSeekBar.setProgress(clampedProgress);
                    }

                    // 强制刷新
                    pageSeekBar.invalidate();
                    pageSeekBar.requestLayout();

                } catch (Exception e) {
                    Log.e(TAG, "更新进度条时出错", e);
                }
            });
        }
    }

    // 沉浸式模式（兼容 API 30+ 的 WindowInsetsController）
    //
    // 【为什么这样设计】主体画面必须做到「顶/底导航栏滑入滑出时零位移」。
    // 位移的唯一来源是「系统栏可见性变化 → 窗口 inset 变化 → 内容区重新 layout」。
    // 因此这里不再是「隐藏系统栏」，而是：
    //   1) 让内容铺满全屏且布局与 inset 完全解耦（edge-to-edge），
    //      主体永远从屏幕 y=0 开始、尺寸恒为全屏 —— 任何系统栏显隐都不再重排画面；
    //   2) 状态栏常驻可见（透明，画面延伸到它后面），满足「需要看到系统状态栏」；
    //   3) 底部系统导航栏常驻隐藏（沉浸）。
    // 顶栏此时不再自动位于状态栏下方，需由 applyTopNavigationStatusBarInset() 自行让开。
    private void setupImmersiveMode() {
        Window window = getWindow();

        // edge-to-edge / 状态栏透明只需应用一次，避免 onResume、onWindowFocusChanged 反复触发窗口重排
        if (!immersiveApplied) {
            immersiveApplied = true;
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            // 状态栏透明：阅读画面直接铺到状态栏后面
            window.setStatusBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Android 11+：内容不再自动避让系统栏（即不参与 inset 布局）
                window.setDecorFitsSystemWindows(false);
            }
            // 顶栏需自行让开状态栏高度（内容已铺满全屏）
            applyTopNavigationStatusBarInset();
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+ 使用 WindowInsetsController
            android.view.WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                // 状态栏按设置项显隐（该调用是幂等的，重复执行不产生 inset 变化，主体不重排）；
                // 底部系统导航栏始终沉浸隐藏
                if (statusBarVisible) {
                    controller.show(android.view.WindowInsets.Type.statusBars());
                } else {
                    controller.hide(android.view.WindowInsets.Type.statusBars());
                }
                controller.hide(android.view.WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            // Android 10 及以下使用旧 API：
            // LAYOUT_STABLE + LAYOUT_FULLSCREEN 让内容延伸到状态栏下方且布局稳定（inset 变化不重排），
            // HIDE_NAVIGATION + IMMERSIVE_STICKY 隐藏底部导航栏；
            // 状态栏按设置项显隐：关闭时补上 FLAG_FULLSCREEN。
            View decorView = window.getDecorView();
            int uiOptions = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            if (statusBarVisible) {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            } else {
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
                uiOptions |= View.SYSTEM_UI_FLAG_FULLSCREEN;
            }
            decorView.setSystemUiVisibility(uiOptions);
        }

        // 状态栏透明，图标亮暗需跟随其下方内容（顶栏深蓝 / 阅读画面底色）
        updateStatusBarIconTone();
    }

    // 沉浸式下顶栏不再自动位于状态栏下方，需自行补上状态栏高度的上内边距，
    // 并把高度扩为「状态栏 + 操作栏」——这与 showNavigation()/hideNavigation() 中按
    // (statusBarHeight + actionBarHeight) 计算的滑入偏移完全吻合，滑入后恰好让开状态栏。
    private void applyTopNavigationStatusBarInset() {
        if (topNavigation == null) return;
        // 关闭系统状态栏时顶栏无需让位（贴屏幕顶部）
        int statusBarHeight = statusBarVisible ? getStatusBarHeight() : 0;
        int actionBarHeight = getActionBarHeight();
        if (actionBarHeight <= 0) return; // 主题未解析出操作栏高度时不改动，避免顶栏被压扁

        int wantHeight = statusBarHeight + actionBarHeight;
        ViewGroup.LayoutParams lp = topNavigation.getLayoutParams();
        if (lp != null && lp.height != wantHeight) {
            lp.height = wantHeight;
            topNavigation.setLayoutParams(lp);
        }
        if (topNavigation.getPaddingTop() != statusBarHeight) {
            topNavigation.setPadding(topNavigation.getPaddingLeft(), statusBarHeight,
                    topNavigation.getPaddingRight(), topNavigation.getPaddingBottom());
        }
    }

    // 预览宫格浮层是覆盖全屏的「主体 + 覆盖层」，内容 edge-to-edge 时它的顶边位于屏幕 y=0
    // （即系统状态栏之后），必须自行补上状态栏高度的上内边距；否则顶部的标题栏
    // （预览 / 3列 / 4列 / 5列 / 方向 / 显示 / 关闭）会顶进系统状态栏。
    // 口径与 applyTopNavigationStatusBarInset() 完全一致：关闭系统状态栏时不让位（贴屏幕顶部）。
    private void applyThumbnailOverlayStatusBarInset() {
        if (thumbnailOverlay == null) return;
        int statusBarHeight = statusBarVisible ? getStatusBarHeight() : 0;
        if (thumbnailOverlay.getPaddingTop() != statusBarHeight) {
            thumbnailOverlay.setPadding(thumbnailOverlay.getPaddingLeft(), statusBarHeight,
                    thumbnailOverlay.getPaddingRight(), thumbnailOverlay.getPaddingBottom());
        }
    }

    // 状态栏图标亮暗：浅色背景 → 深色图标；深色背景 → 白色图标
    private void applyStatusBarIconTone(boolean lightBackground) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.view.WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
                controller.setSystemBarsAppearance(lightBackground ? mask : 0, mask);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // API 23 起才有深色状态栏图标标志
            View decorView = getWindow().getDecorView();
            int flags = decorView.getSystemUiVisibility();
            if (lightBackground) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            decorView.setSystemUiVisibility(flags);
        }
        // API 21/22 无法切换状态栏图标颜色，保持默认白色图标
    }

    // 状态栏是透明的，其下方内容决定图标该用白色还是深色：
    // 顶栏显示时下方是顶栏底色（colorPrimary 深蓝 → 白图标）；
    // 顶栏隐藏时下方是阅读画面背景（跟随昼夜 / 自定义阅读背景色）。
    private void updateStatusBarIconTone() {
        // 状态栏被关闭时不存在图标，无需判定
        if (!statusBarVisible) return;
        boolean lightBackground;
        if (thumbnailOverlayVisible) {
            // 预览宫格浮层是覆盖全屏的半透明黑遮罩，状态栏下方恒为暗色 → 用白色图标
            lightBackground = false;
        } else if (isNavigationVisible && topNavigation != null) {
            lightBackground = isLightColor(ContextCompat.getColor(this, R.color.colorPrimary));
        } else {
            lightBackground = isReaderBackgroundLight();
        }
        applyStatusBarIconTone(lightBackground);
    }

    // 阅读区当前底色是否偏亮：自定义阅读背景色优先，其次昼夜默认（夜间黑 / 日间白）
    private boolean isReaderBackgroundLight() {
        int readerBg = comicStorage.loadReaderBgColor();
        if (readerBg != -1) return isLightColor(readerBg);
        return !isDarkMode;
    }

    // 应用屏幕旋转设置：自动＝跟随传感器；关闭＝锁定竖屏；手动＝按落盘的目标朝向（竖 / 横）
    private void applyRotateSetting() {
        switch (rotateMode) {
            case ComicStorage.ROTATE_MODE_AUTO:
                // 跟随传感器：四个方向都跟（竖 / 横 / 反向竖 / 反向横）
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR);
                break;
            case ComicStorage.ROTATE_MODE_MANUAL:
                // 手动态固定到落盘的朝向：只用「竖屏 / 横屏」两档，不用 REVERSE_* ——
                // 部分机型 / ROM 会忽略反向请求，点了会「没反应」，反而不如两档可靠
                setRequestedOrientation(comicStorage.loadReaderManualOrientation()
                        == ComicStorage.ROTATE_ORIENTATION_LANDSCAPE
                        ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                break;
            case ComicStorage.ROTATE_MODE_OFF:
            default:
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                break;
        }
    }

    // 应用背景模式设置
    private void applyBackgroundMode(boolean darkMode) {
        // 设置主容器背景颜色
        if (darkMode) {
            // 深色模式：黑色背景
            mainContainer.setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));
            comicImageView.setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));
            doublePageLayout.setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));
            comicImageLeftView.setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));
            comicImageRightView.setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));
            if (ebookWebView != null) ebookWebView.setBackgroundColor(ContextCompat.getColor(this, android.R.color.black));
        } else {
            // 浅色模式：白色背景
            mainContainer.setBackgroundColor(ContextCompat.getColor(this, android.R.color.white));
            comicImageView.setBackgroundColor(ContextCompat.getColor(this, android.R.color.white));
            doublePageLayout.setBackgroundColor(ContextCompat.getColor(this, android.R.color.white));
            comicImageLeftView.setBackgroundColor(ContextCompat.getColor(this, android.R.color.white));
            comicImageRightView.setBackgroundColor(ContextCompat.getColor(this, android.R.color.white));
            if (ebookWebView != null) ebookWebView.setBackgroundColor(ContextCompat.getColor(this, android.R.color.white));
        }
        // 底部菜单浮层背景跟随日/夜间
        if (bottomMenu != null) {
            bottomMenu.setBackgroundColor(ContextCompat.getColor(this,
                    darkMode ? R.color.reader_bottom_bg_dark : R.color.reader_bottom_bg_light));
        }
        // 进度条横线颜色：日间黑色，夜间白色
        if (pageSeekBar != null) {
            int lineColor = darkMode ? Color.WHITE : Color.BLACK;
            ColorStateList csl = ColorStateList.valueOf(lineColor);
            // 1. 进度条填充区域（已滑动部分）着色
//            pageSeekBar.setProgressTintList(csl);
            // 2. 进度条背景区域（未滑动空白部分）着色
            pageSeekBar.setProgressBackgroundTintList(csl);
            // 3. 拖动滑块（thumb圆点）着色
//            pageSeekBar.setThumbTintList(csl);
        }
        // 自定义漫画背景色：用户设置过（-1 表示未设置，跟随昼夜）时，覆盖所有阅读视图背景
        int readerBg = comicStorage.loadReaderBgColor();
        if (readerBg != -1) {
            mainContainer.setBackgroundColor(readerBg);
            comicImageView.setBackgroundColor(readerBg);
            doublePageLayout.setBackgroundColor(readerBg);
            comicImageLeftView.setBackgroundColor(readerBg);
            comicImageRightView.setBackgroundColor(readerBg);
            if (ebookWebView != null) ebookWebView.setBackgroundColor(readerBg);
        }
        // 阅读区自定义文字色：覆盖阅读区浮层文字（标题 / 页码 / 亮度标签）
        applyReaderTextColor();
        // 状态栏透明，其图标亮暗须跟随阅读背景底色（昼夜切换 / 自定义背景色都要同步）
        updateStatusBarIconTone();
        // 同步比较覆盖层背景：与阅读背景同一口径（暗→黑、亮→白、自定义色优先）
        applySyncOverlayBackground();
    }

    // 应用阅读区自定义文字色：未设置（-1）时回落昼夜默认（夜间白/日间黑）
    private void applyReaderTextColor() {
        int c = comicStorage.loadReaderTextColor();
        int color = (c == -1) ? (isDarkMode ? Color.WHITE : Color.BLACK) : c;
        if (comicTitleTextView != null) comicTitleTextView.setTextColor(color);
        if (comicTitleSubTextView != null) comicTitleSubTextView.setTextColor(color);
        if (pageInfoDisplay instanceof TextView) ((TextView) pageInfoDisplay).setTextColor(color);
        if (bottomMenuPageInfoTextView != null) bottomMenuPageInfoTextView.setTextColor(color);
        if (bottomPageInfoText != null) bottomPageInfoText.setTextColor(color);
        if (brightnessText != null) brightnessText.setTextColor(color);
        applyPageInfoChipStyle(color);
    }

    /**
     * 应用页码区「预览图标 + 页码」的底色阴影与图标色。
     * 底色阴影取文字色的反色 —— 浅色文字配半透明黑底、深色文字配半透明白底，
     * 因而默认昼夜即「白天：白底 / 黑字 / 黑图标；夜晚：黑底 / 白字 / 白图标」，
     * 用户自定义阅读区文字色时也能保持可读。
     */
    private void applyPageInfoChipStyle(int textColor) {
        pageInfoTextColor = textColor;
        boolean lightText = isLightColor(textColor);
        // 夜晚（浅色文字）用半透明黑底，白天（深色文字）用半透明白底；
        // 白色底比黑色底略不透明，避免黑色文字压在漫画的深色画格上时看不清
        int chipBg = lightText ? 0x80000000 : 0xCCFFFFFF;
        int chipDrawable = lightText ? R.drawable.reader_icon_chip_bg
                : R.drawable.reader_icon_chip_bg_light;
        if (bottomMenuPageInfoTextView != null) {
            bottomMenuPageInfoTextView.setBackgroundColor(chipBg);
        }
        if (bottomPageInfoText != null) {
            bottomPageInfoText.setBackgroundColor(chipBg);
        }
        // 图标色与页码文字同色，底色随昼夜切换（ImageButton 的底色是 ripple，只能换资源不能着色）
        ImageButton[] thumbButtons = {thumbnailButton, thumbnailButtonBottom,
                compareToggleButton, compareToggleButtonBottom};
        ColorStateList iconTint = ColorStateList.valueOf(textColor);
        for (ImageButton btn : thumbButtons) {
            if (btn == null) continue;
            btn.setBackgroundResource(chipDrawable);
            btn.setImageTintList(iconTint);
        }
        // 收藏星标：底色（ripple）随昼夜切换，但与预览图标不同——其图标色由 updateFavoriteStar()
        // 用 setColorFilter 单独控制（未收藏描边色=页码文字色、已收藏实心金），故这里只换底色，
        // 不覆盖 tint（避免与 colorFilter 冲突导致描边/实心色不对）
        if (favoriteStarTop != null) favoriteStarTop.setBackgroundResource(chipDrawable);
        if (favoriteStarBottom != null) favoriteStarBottom.setBackgroundResource(chipDrawable);
        // 仅当星标处于「未收藏」态时，底色切换后需同步描边色为当前文字色（已收藏金不受影响）
        updateFavoriteStar();
        // 同步比较：控制条底色/文字色、分割线颜色都跟页码文字色同口径刷新
        applySyncControlsStyle();
        applySyncDividerStyle();
    }

    /** 颜色是否偏亮（用于决定页码区底色阴影取深色还是浅色） */
    private static boolean isLightColor(int color) {
        double luminance = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color);
        return luminance >= 128;
    }

    // 打开调色盘：与主页设置一致的背景颜色功能（书架区 / 漫画区 / 阅读区三 Tab）
    // 阅读区在选择后立即生效（applyBackgroundMode 应用自定义色）；书架区/漫画区保存到存储，返回主页时生效
    private void openColorPicker() {
        ColorPickerDialog dialog = new ColorPickerDialog(
                this,
                comicStorage.loadBookshelfBgColor(), comicStorage.loadBookshelfTextColor(),
                comicStorage.loadComicBgColor(), comicStorage.loadComicTextColor(),
                comicStorage.loadReaderBgColor(), comicStorage.loadReaderTextColor(),
                (target, mode, color) -> {
                    switch (target) {
                        case ColorPickerDialog.TARGET_BOOKSHELF:
                            if (mode == ColorPickerDialog.MODE_TEXT) comicStorage.saveBookshelfTextColor(color);
                            else comicStorage.saveBookshelfBgColor(color);
                            break;
                        case ColorPickerDialog.TARGET_COMIC:
                            if (mode == ColorPickerDialog.MODE_TEXT) comicStorage.saveComicTextColor(color);
                            else comicStorage.saveComicBgColor(color);
                            break;
                        case ColorPickerDialog.TARGET_READER:
                            if (mode == ColorPickerDialog.MODE_TEXT) comicStorage.saveReaderTextColor(color);
                            else comicStorage.saveReaderBgColor(color);
                            applyBackgroundMode(isDarkMode); // 阅读区（背景/文字）立即生效
                            break;
                    }
                });
        // 从阅读页入口打开时，默认选中「阅读区 / 背景」
        dialog.setInitialSelection(ColorPickerDialog.TARGET_READER, ColorPickerDialog.MODE_BG);
        dialog.show();
    }

    // 统一设置按钮左侧图标大小（dp），保证更多菜单内各按钮（操作提示 / 主题颜色）图标大小一致
    private void setLeftIconSize(Button button, int dp) {
        Drawable[] drawables = button.getCompoundDrawables();
        Drawable left = drawables[0];
        if (left != null) {
            int size = (int) (dp * getResources().getDisplayMetrics().density + 0.5f);
            left.setBounds(0, 0, size, size);
            button.setCompoundDrawables(left, drawables[1], drawables[2], drawables[3]);
        }
    }

    private void showNavigation() {
        // 顶/底导航栏作为纯覆盖层滑入显示，阅读区域（主体）不重排、不抖动。
        // 此处不做任何系统栏可见性切换（见 setupImmersiveMode：内容已 edge-to-edge、与 inset 解耦），
        // 否则窗口 inset 变化会触发一次真正的内容区重新布局，导致主体画面位置偏移。


        // 获取顶部导航栏高度（用于滑入动画起始偏移），与 applyTopNavigationStatusBarInset()
        // 设置的实际高度保持一致（关闭系统状态栏时不含状态栏高度）
        final int topBarHeight = getTopNavigationTotalHeight();

        // 获取底部菜单高度
        int bottomMenuHeight = bottomMenu.getHeight();
        if (bottomMenuHeight <= 0) {
            bottomMenu.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            bottomMenuHeight = bottomMenu.getMeasuredHeight();
        }

        // 滑入动画：顶部导航栏从上方滑入
        topNavigation.setTranslationY(-topBarHeight);
        topNavigation.setVisibility(View.VISIBLE);
        topNavigation.animate()
                .translationY(0)
                .setDuration(300)
                .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                .start();

        // 底部菜单从下方滑入（如有高度则使用该高度偏移）
        final int finalBottomHeight = bottomMenuHeight > 0 ? bottomMenuHeight : 200;
        bottomMenu.setTranslationY(finalBottomHeight);
        bottomMenu.setVisibility(View.VISIBLE);
        bottomMenu.animate()
                .translationY(0)
                .setDuration(300)
                .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                .start();

        // 先更新导航可见状态，再应用页码位置（否则 applyPageNumberPosition 使用旧值导致页码被导航栏遮挡）
        isNavigationVisible = true;

        // 顶栏滑入后，状态栏(透明)下方变成顶栏底色，重新判定状态栏图标亮暗
        updateStatusBarIconTone();

        // 显示页码信息
        applyPageNumberPosition();
        updatePageInfo();

        // 确保导航栏覆盖在图片上层
        topNavigation.bringToFront();
        bottomMenu.bringToFront();

        // 确保按钮可响应点击
        ImageButton backButton = findViewById(R.id.back_button);
        if (backButton != null) {
            backButton.setClickable(true);
            backButton.setFocusable(true);
        }
        if (catalogButton != null) catalogButton.setClickable(true);
        if (themeButton != null) themeButton.setClickable(true);
        if (settingsButton != null) settingsButton.setClickable(true);
        if (moreButton != null) moreButton.setClickable(true);
        if (jumpFirstButton != null) jumpFirstButton.setClickable(true);
        if (jumpLastButton != null) jumpLastButton.setClickable(true);
    }

    // 说明：原 showSystemBars() / hideSystemBars() 已移除。
    // 阅读页在 setupImmersiveMode() 中把内容设为 edge-to-edge（布局与系统栏 inset 解耦）、
    // 状态栏透明且常驻可见、底部系统导航栏常驻隐藏；顶/底导航栏改为纯覆盖层（translationY 滑入滑出），
    // 全程不切换系统栏，以保证主体画面在导航栏显隐时零重排、零偏移。



    // 获取系统状态栏高度
    private int getStatusBarHeight() {
        int result = 0;
        int resourceId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resourceId > 0) {
            result = getResources().getDimensionPixelSize(resourceId);
        }
        return result;
    }

    // 获取ActionBar高度
    private int getActionBarHeight() {
        int actionBarHeight = 0;
        TypedValue tv = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.actionBarSize, tv, true)) {
            actionBarHeight = TypedValue.complexToDimensionPixelSize(tv.data, getResources().getDisplayMetrics());
        }
        return actionBarHeight;
    }

    private void hideNavigation() {
        // 顶/底导航栏作为纯覆盖层滑出，阅读区域（主体）不重排、不抖动。
        // 不做任何系统栏可见性切换（避免主体画面重新布局）。

        // 先更新状态，确保后续回调中 isNavigationVisible 已正确
        isNavigationVisible = false;

        // 顶栏滑出后，状态栏(透明)下方恢复为阅读画面背景，重新判定状态栏图标亮暗
        updateStatusBarIconTone();

        // 与顶栏实际高度一致（关闭系统状态栏时不含状态栏高度）
        final int topBarHeight = getTopNavigationTotalHeight();

        int bottomMenuHeight = bottomMenu.getHeight();
        if (bottomMenuHeight <= 0) {
            bottomMenu.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            bottomMenuHeight = bottomMenu.getMeasuredHeight();
        }
        final int finalBottomHeight = bottomMenuHeight > 0 ? bottomMenuHeight : 200;

        // 两个动画都完成后才重新应用页码设置
        final boolean[] hidden = {false};
        Runnable onBothHidden = () -> {
            if (!hidden[0]) {
                hidden[0] = true;
                onNavigationHidden();
            }
        };

        // 顶部导航栏向上滑出
        topNavigation.animate()
                .translationY(-topBarHeight)
                .setDuration(300)
                .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                .withEndAction(() -> {
                    topNavigation.setVisibility(View.GONE);
                    topNavigation.setTranslationY(0);
                    onBothHidden.run();
                })
                .start();

        // 底部菜单向下滑出
        bottomMenu.animate()
                .translationY(finalBottomHeight)
                .setDuration(300)
                .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                .withEndAction(() -> {
                    bottomMenu.setVisibility(View.GONE);
                    bottomMenu.setTranslationY(0);
                    onBothHidden.run();
                })
                .start();
    }

    /**
     * 导航栏隐藏完成后的回调：更新页面信息显示状态
     */
    private void onNavigationHidden() {
        // 根据用户设置重新应用页码位置和文本
        applyPageNumberPosition();
        updatePageInfo();
    }

    /**
     * 从文件路径中提取文件夹名称
     * @param path 文件路径
     * @return 文件夹名称
     */
    private String getFolderNameFromPath(String path) {
        if (path == null) {
            return "未知文件夹";
        }

        // 处理不同平台的路径分隔符
        String separator = File.separator;
        if (path.contains("/") && !path.contains(separator)) {
            separator = "/";
        }

        // 移除末尾的分隔符
        if (path.endsWith(separator)) {
            path = path.substring(0, path.length() - 1);
        }

        // 提取最后一个分隔符后的部分作为文件夹名称
        int lastSeparatorIndex = path.lastIndexOf(separator);
        if (lastSeparatorIndex != -1 && lastSeparatorIndex < path.length() - 1) {
            return path.substring(lastSeparatorIndex + 1);
        }

        return path; // 如果没有分隔符，返回整个路径
    }

    /**
     * 根据屏幕方向设置设置菜单高度
     * 横屏：250dp
     * 竖屏：300dp
     */
    private void setSettingsMenuHeightByOrientation() {
        if (settingsMenu != null) {
            int orientation = getResources().getConfiguration().orientation;
            int newHeight = orientation == Configuration.ORIENTATION_LANDSCAPE ? 250 : 300;

            RelativeLayout.LayoutParams params = (RelativeLayout.LayoutParams) settingsMenu.getLayoutParams();
            params.height = (int) (newHeight * getResources().getDisplayMetrics().density);
            settingsMenu.setLayoutParams(params);
        }
    }

    /**
     * 更新标题显示
     */
    private void updateTitleDisplay() {
        if (comicTitleTextView != null && comicTitleSubTextView != null && comic != null) {
            // 从漫画路径中提取文件夹名称
            String folderName = getFolderNameFromPath(comic.getPath());

            // 获取当前显示的文件名
            String fileName = "";
            if (currentPageIndex >= 0 && currentPageIndex < comic.getImagePaths().size()) {
                String imagePath = comic.getImagePaths().get(currentPageIndex);
                File imageFile = new File(imagePath);
                fileName = imageFile.getName();
            }

            if (comic.isEbook() || comic.isPdf() || comic.isZip()) {
                // 电子书/PDF/ZIP：单行显示文件名（zip 页名是缓存内部名，不展示）
                comicTitleTextView.setText(folderName);
                comicTitleTextView.setSelected(true); // 启动跑马灯效果
                comicTitleSubTextView.setVisibility(View.GONE);
            } else {
                // 图片漫画：分两行，文件名 + 文件目录，均跑马灯
                comicTitleTextView.setText(fileName);
                comicTitleTextView.setSelected(true);
                comicTitleSubTextView.setText(folderName);
                comicTitleSubTextView.setVisibility(View.VISIBLE);
                comicTitleSubTextView.setSelected(true);
            }
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 根据新的屏幕方向调整设置菜单高度
        setSettingsMenuHeightByOrientation();
        // 旋转后状态栏高度可能变化：重新让开状态栏，并刷新状态栏图标亮暗
        applyTopNavigationStatusBarInset();
        updateStatusBarIconTone();
        updateCompareWindowTopMargin();
        restoreCompareWindowPosition();
        // 同步比较：控制条位置与分屏几何都跟屏幕方向/尺寸走
        updateSyncControlsPosition();
        if (syncCompareEnabled) {
            applySyncCompareLayout();
            applySyncFitLayout();
        }
    }

    private void startHideNavigationTimer() {
        hideNavigationHandler.removeCallbacks(hideNavigationRunnable);
        hideNavigationHandler.postDelayed(hideNavigationRunnable, 3000); // 3秒后隐藏
    }

    private Runnable hideNavigationRunnable = new Runnable() {
        @Override
        public void run() {
            hideNavigation();
        }
    };

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return super.onTouchEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        // 将触摸事件交给滑动手势检测器，用于打印左/右/上/下滑动日志
        if (swipeGestureDetector != null) {
            swipeGestureDetector.onTouchEvent(event);
        }

        // 同步比较分割线优先：手势起点落在分割线触摸带上时，DOWN/MOVE/UP(CANCEL) 整段由这里消费
        // （拖动改分割比例 / 轻点互换两本漫画位置）。按「起点」定死，避免从分割线拖出去后
        // 后半段掉进翻页逻辑。
        int syncAction = event.getActionMasked();
        // 多指手势标记：每次按下清零，过程中出现 ≥2 指即记下（捏合缩小松手后不把抬手当单击/翻页）
        if (syncAction == MotionEvent.ACTION_DOWN) {
            touchGestureMulti = false;
        } else if (event.getPointerCount() >= 2) {
            touchGestureMulti = true;
        }
        // 页码标签不参与任何手势：整段吞掉（避免标签与 36dp 分割线触摸带重叠时，
        // 点标签被当作轻点分割线互换两窗；也不让事件穿透触发翻页/面板单击）
        // ★必须排在下面的分割线判定之前 return：只把标签排除出分割线判断是不够的，
        //   那样事件会继续往下走，落进九宫格翻页 / 面板单击。
        if (syncAction == MotionEvent.ACTION_DOWN) {
            syncLabelTouchActive = isTouchOnSyncPageLabel(event.getX(), event.getY());
            if (syncLabelTouchActive) {
                cancelPendingSingleTap();
                return true;
            }
        } else if (syncLabelTouchActive) {
            if (syncAction == MotionEvent.ACTION_UP || syncAction == MotionEvent.ACTION_CANCEL) {
                syncLabelTouchActive = false;
            }
            return true;
        }
        if (syncAction == MotionEvent.ACTION_DOWN) {
            // ★前台浮层优先：帮助遮罩 / 预览宫格总览 / 设置菜单 / 更多菜单在前台时，
            //   分割线不再抢走拖拽与点击（浮层外点击照常收菜单）。
            // ★控制条优先：比例拖到 0.2/0.8 极值时分割线触摸带会与控制条纵向重叠，
            //   命中控制条就让给按钮，避免按钮点击被分割线吞掉。
            syncDividerTouchActive = syncCompareEnabled
                    && !isSettingsMenuVisible && !isMoreMenuVisible
                    && !thumbnailOverlayVisible
                    && (helpOverlay == null || helpOverlay.getVisibility() != View.VISIBLE)
                    && !isTouchInSyncControls(event.getX(), event.getY())
                    // ★分割线触摸带 36dp，比例拖到 0.2 / 0.8 极值时会压住顶栏 / 底栏 / 页码行 / 进度条：
                    //   这些区域的点击优先（否则按钮点不动）。isPointInView 内部已判 null 与可见性。
                    && !(topNavigation != null
                            && isPointInView(event.getX(), event.getY(), topNavigation))
                    && !(bottomMenu != null
                            && isPointInView(event.getX(), event.getY(), bottomMenu))
                    && !(pageInfoDisplay != null
                            && isPointInView(event.getX(), event.getY(), pageInfoDisplay))
                    && !(bottomPageInfoDisplay != null
                            && isPointInView(event.getX(), event.getY(), bottomPageInfoDisplay))
                    && !(pageSeekBar != null
                            && isPointInView(event.getX(), event.getY(), pageSeekBar))
                    && isTouchInSyncDivider(event.getX(), event.getY());
            if (syncDividerTouchActive) {
                syncDividerDragging = false;
                syncDividerDownX = event.getX();
                syncDividerDownY = event.getY();
                syncDividerDownSplit = syncSplitRatio;
                cancelPendingSingleTap();
                return true;
            }
        }
        if (syncDividerTouchActive) {
            if (syncAction == MotionEvent.ACTION_MOVE) {
                float sdx = event.getX() - syncDividerDownX;
                float sdy = event.getY() - syncDividerDownY;
                int dividerSlop = compareDragSlop > 0 ? compareDragSlop : compareDpToPx(8);
                if (!syncDividerDragging
                        && (Math.abs(sdx) > dividerSlop || Math.abs(sdy) > dividerSlop)) {
                    syncDividerDragging = true;
                }
                if (syncDividerDragging) {
                    boolean landscape = syncOverlayW > syncOverlayH;
                    float delta = landscape
                            ? sdx / (float) Math.max(1, syncOverlayW)
                            : sdy / (float) Math.max(1, syncOverlayH);
                    syncSplitRatio = clampSyncSplitRatio(syncDividerDownSplit + delta);
                    applySyncCompareLayout();
                }
                return true;
            }
            if (syncAction == MotionEvent.ACTION_UP) {
                boolean dividerDragged = syncDividerDragging;
                syncDividerTouchActive = false;
                syncDividerDragging = false;
                if (!dividerDragged) {
                    // 轻点分割线：上下（左右）两本互换位置，分割比例保持不变
                    toggleSyncCompareSwapped();
                }
                return true;
            }
            if (syncAction == MotionEvent.ACTION_CANCEL) {
                syncDividerTouchActive = false;
                syncDividerDragging = false;
                return true;
            }
            return true;
        }

        // 阅读对比悬浮窗优先：手势起点落在窗口内时，DOWN/MOVE/UP(CANCEL) 整段都交回系统正常派发，
        // 让悬浮窗自身的点击生效，不被后面的九宫格翻页 / 菜单隐藏逻辑抢走。
        // ★按「手势起点」判定而不是逐事件判定：否则从窗口内拖到窗口外松手时，
        //   后半段事件会掉进翻页逻辑（此时 startX/startY 也没记，容易误翻页）。
        int compareAction = event.getActionMasked();
        if (compareAction == MotionEvent.ACTION_DOWN) {
            compareWindowTouchActive = isTouchInCompareWindow(event.getX(), event.getY());
            if (compareWindowTouchActive) {
                // 与「待执行单击」互斥：别让上一击的单击动作在这次点击里补跑
                cancelPendingSingleTap();
                // 与「点菜单外区域收起菜单」的既有手感保持一致：点对比窗同样收起浮层菜单
                hideSettingsMenu();
                hideMoreMenu();
            }
        }
        if (compareWindowTouchActive) {
            if (compareAction == MotionEvent.ACTION_UP || compareAction == MotionEvent.ACTION_CANCEL) {
                boolean compareHandled = super.dispatchTouchEvent(event);
                compareWindowTouchActive = false;
                return compareHandled;
            }
            return super.dispatchTouchEvent(event);
        }

        // 电子书 fixed-layout 漫画模式：复用图片阅读的九宫格翻页逻辑
        // 不再跳过触摸处理，让滑动翻页和点击导航栏正常工作
        boolean isEbookMode = comic != null && comic.isEbook() && ebookWebView != null
                && ebookWebView.getVisibility() == View.VISIBLE;

        // 记录按下坐标（所有模式共用）：用于单击判定。
        // 连续滚动模式（含图片 Webtoon）依赖它计算单指点击位移，否则 startX/startY 恒为 0
        // 会导致「点击非中间区域还原缩放」永远不触发。
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            startX = event.getX();
            startY = event.getY();
            // [G] 第二击到达时取消待执行单击，避免第一击单击动作抢先执行
            cancelPendingSingleTap();
        }

        // 如果帮助遮罩层可见，让它处理事件
        if (helpOverlay.getVisibility() == View.VISIBLE) {
            return super.dispatchTouchEvent(event);
        }

        // 预览宫格总览可见时，所有触摸交给宫格自身处理（不触发翻页 / 手势 / 单指点击逻辑）
        if (thumbnailOverlayVisible) {
            return super.dispatchTouchEvent(event);
        }

        // 检查是否点击了设置菜单区域
        boolean isTouchInSettingsMenu = isSettingsMenuVisible && isPointInView(event.getX(), event.getY(), settingsMenu);
        boolean isTouchInMoreMenu = isMoreMenuVisible && isPointInView(event.getX(), event.getY(), moreMenu);
        boolean isTouchInBottomMenu = bottomMenu.getVisibility() == View.VISIBLE && isPointInView(event.getX(), event.getY(), bottomMenu);

        // 当设置菜单可见时的特殊处理
        if (isSettingsMenuVisible) {
            // 对于ACTION_DOWN事件，检查是否点击了菜单区域
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                if (isTouchInSettingsMenu) {
                    // 点击了设置菜单内的区域，让系统正常处理（按钮点击等）
                    return super.dispatchTouchEvent(event);
                } else {
                    // 点击了设置菜单外的区域，只隐藏设置菜单，不执行其他操作
                    hideSettingsMenu();
                    return true; // 消费事件，不继续传递，防止触发翻页
                }
            }

            // 对于其他事件类型（ACTION_MOVE, ACTION_UP等）
            // 如果是在菜单区域内，交给系统处理；否则直接消费
            if (isTouchInSettingsMenu) {
                return super.dispatchTouchEvent(event);
            } else {
                return true;
            }
        }

        // 当更多菜单可见时的特殊处理
        if (isMoreMenuVisible) {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                // 如果点击了更多菜单外的区域，只隐藏更多菜单，不执行其他操作
                if (!isTouchInMoreMenu) {
                    hideMoreMenu();
                    return true; // 消费事件，不继续传递
                }
                // 如果点击了更多菜单内的区域，让系统正常处理
                return super.dispatchTouchEvent(event);
            }
            // 更多菜单可见时，所有事件都交给系统处理
            return super.dispatchTouchEvent(event);
        }

        // 点击其他区域时隐藏所有菜单
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            // 如果点击了非菜单区域，隐藏所有菜单
            if (!isTouchInSettingsMenu && !isTouchInMoreMenu && !isTouchInBottomMenu) {
                hideSettingsMenu();
                hideMoreMenu();
            }
        }

        // [A] 双指缩放覆盖九宫格任意格：双指时绕过九宫格/翻页判定，直接按当前模式派发
        if (!isSettingsMenuVisible && !isMoreMenuVisible && !isContinuousMode() && !isEbookMode
                && !syncCompareEnabled
                && event.getPointerCount() >= 2) {
            // 翻页动画期间同样不把双指手势转给 ViewPager2（理由同 gestureSwallowedByPageGuard）
            if (consumeGestureIfPageTurnInFlight(event)) {
                return true;
            }
            if (isDoublePageMode || (doublePageLayout != null && doublePageLayout.getVisibility() == View.VISIBLE)) {
                doublePageLayout.requestDisallowInterceptTouchEvent(true);
                doublePageLayout.dispatchTouchEvent(event);
            } else if (comicViewPager != null && comicViewPager.getVisibility() == View.VISIBLE) {
                comicViewPager.requestDisallowInterceptTouchEvent(true);
                comicViewPager.dispatchTouchEvent(event);
            } else if (comicImageView != null && comicImageView.getVisibility() == View.VISIBLE) {
                // comicImageView 是第三方 PhotoView，通过父容器禁用父级拦截
                ViewParent comicParent = comicImageView.getParent();
                if (comicParent != null) comicParent.requestDisallowInterceptTouchEvent(true);
                comicImageView.dispatchTouchEvent(event);
            } else {
                return super.dispatchTouchEvent(event);
            }
            return true;
        }

        // 获取屏幕尺寸和触摸位置
        float width;
        float height;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.view.WindowMetrics windowMetrics = getWindowManager().getCurrentWindowMetrics();
            android.graphics.Rect bounds = windowMetrics.getBounds();
            width = bounds.width();
            height = bounds.height();
        } else {
            width = getWindowManager().getDefaultDisplay().getWidth();
            height = getWindowManager().getDefaultDisplay().getHeight();
        }
        float y = event.getY();

        // 检查是否点击了顶部导航栏区域（顶部20%区域）
        boolean isTouchInTopNavigationArea = topNavigation.getVisibility() == View.VISIBLE && y < height * 0.2;

        // 检查是否点击了顶部页码行（含预览图标）。该行的预览按钮点击依赖 super 派发，
        // 当导航栏隐藏后 top_navigation 不可见、isTouchInTopNavigationArea 失效，事件会漏到 ViewPager 导致图标点不动，
        // 故此处单独命中页码行、无论导航栏是否可见都交给 super 处理。
        boolean isTouchInPageInfoDisplay = pageInfoDisplay.getVisibility() == View.VISIBLE
                && isPointInView(event.getX(), event.getY(), pageInfoDisplay);

        // 检查是否点击了底部页码行（含底部预览图标）。与顶部页码行同理：
        // 预览按钮点击依赖 super 派发，否则事件漏到 ViewPager 导致底部图标点不动。
        boolean isTouchInBottomPageInfoDisplay = bottomPageInfoDisplay != null
                && bottomPageInfoDisplay.getVisibility() == View.VISIBLE
                && isPointInView(event.getX(), event.getY(), bottomPageInfoDisplay);

        // 检查是否点击了底部菜单区域
        boolean isTouchInMenuArea = bottomMenu.getVisibility() == View.VISIBLE &&
                isPointInView(event.getX(), event.getY(), bottomMenu);

        // 检查是否点击了进度条区域
        boolean isTouchInSeekBarArea = false;
        if (pageSeekBar != null && pageSeekBar.getVisibility() == View.VISIBLE && bottomMenu.getVisibility() == View.VISIBLE) {
            // 直接检查触摸点是否在进度条上
            isTouchInSeekBarArea = isPointInView(event.getX(), event.getY(), pageSeekBar);
        }

        // 同步比较控制条（贴分割线中点的一组小按钮）：命中时同样交给系统派发，
        // 让「上下交换·左右交换 / 同步翻页 / 按长度适配·按宽度适配 / 退出全屏」四个按钮的点击生效
        boolean isTouchInSyncControls = isTouchInSyncControls(event.getX(), event.getY());

        // 如果点击了导航栏或菜单区域，直接交给系统处理
        // [D.1] 放大态下不提前 return，落到下方 isZoomed 块走 zoomOut 还原
        // ★控制条不受 isZoomed 约束（单独一条支路）：底图被双击/捏合放大时（isZoomed=true 且
        //   syncCompareEnabled=false），若把它塞进 (!isZoomed || ...) 里，点「同步比较」会掉进
        //   放大态分支被当成单击 → 只做一次 zoomOut，用户要点第二次才进得去。
        // ★同步比较中忽略底层放大态：若进同步前底图被放大（isZoomed），这道闸门会把
        //   页码行 / 底栏的点击全部跳过，直接落到下面的 tap 逻辑（点「退出全屏」没反应）。
        boolean isTouchInControlBar = isTouchInSyncControls;
        if (isTouchInControlBar
                || ((!isZoomed || syncCompareEnabled)
                    && (isTouchInTopNavigationArea || isTouchInMenuArea || isTouchInMoreMenu
                        || isTouchInSeekBarArea || isTouchInPageInfoDisplay
                        || isTouchInBottomPageInfoDisplay))) {
            // 对于进度条区域的触摸，确保进度条获得焦点
            if (isTouchInSeekBarArea) {
                pageSeekBar.requestFocus();
            }
            return super.dispatchTouchEvent(event);
        }

        // ===== 同步比较：分屏面板手势 =====
        // 面板由各自 PhotoView 处理（双指捏合 / 双击放大 / 放大后拖动）；
        // Activity 继续负责：未放大时单击九宫格翻页、横滑翻页；放大态单击还原缩放。
        if (syncCompareEnabled) {
            int syncAct = event.getActionMasked();
            if (syncAct == MotionEvent.ACTION_DOWN) {
                syncTouchPhoto = findSyncPhotoAt(event.getX(), event.getY());
                syncTouchZoomed = isSyncPhotoZoomed(syncTouchPhoto);
                syncTouchMulti = false;
                // 手势起点落在哪个面板：「同步翻页」关闭时横滑据此决定翻哪个窗口。
                // ★这里只定不清（UP 时横滑判定还在后面，清了就会翻回主漫画）
                syncGestureInComparePanel = isSyncPointInComparePanel(event.getX(), event.getY());
            } else if (event.getPointerCount() > 1) {
                syncTouchMulti = true;
            }
            // 事件转发给面板 PhotoView（含多指、UP、CANCEL）：保证双击 / 捏合 / 拖动完整。
            // ★必须先把 Activity 坐标转成面板局部坐标：第二块面板原点不在 (0,0)，
            //   直接用原事件派发会让捏合 / 双击的焦点整体偏移一个分屏尺寸（放大锚点跑偏）。
            dispatchSyncTouchToPhoto(syncTouchPhoto, event);
            if (syncTouchZoomed || syncTouchMulti) {
                // 放大态或本次手势出现多指：不走九宫格 / 横滑翻页
                if (syncAct == MotionEvent.ACTION_UP || syncAct == MotionEvent.ACTION_CANCEL) {
                    boolean tap = syncAct == MotionEvent.ACTION_UP && !syncTouchMulti
                            && (event.getEventTime() - event.getDownTime()) < 300
                            && Math.abs(event.getX() - startX) < 20
                            && Math.abs(event.getY() - startY) < 20;
                    // ★还原要「等一个双击窗口」再动手：这里若直接 resetSyncPhotoZoom，放大后
                    //   想再双击放大一档时，第一击抬手就把画面弹回基准（2×→4× 永远到不了）。
                    //   统一交给 handleTapGesture 的单击/双击分流：真·单击 → 300ms 后由
                    //   executeSingleTapAction 的同步分支还原；真·双击 → 只放大、不还原。
                    if (tap) handleTapGesture(event.getX(), event.getY(), event.getDownTime());
                    syncTouchPhoto = null;
                    syncTouchZoomed = false;
                    syncTouchMulti = false;
                }
                return true;
            }
            if (syncAct == MotionEvent.ACTION_UP || syncAct == MotionEvent.ACTION_CANCEL) {
                syncTouchPhoto = null;
            }
        }

        // ★翻页动画还没落位：本次手势整段吞掉，既不往下传给 ViewPager2（传下去会让
        //   RecyclerView 从 SETTLING 切到 DRAGGING 并 stopScrollersInternal()，把正在跑的
        //   翻页动画掐断、页面停在两页中间），也不进下面的 tap / swipe 判定
        //   （进去会在动画跑完后补翻一页）。上面的菜单 / 工具栏 / 页码行 / 进度条已各自 return，
        //   它们的点击不受影响。
        if (consumeGestureIfPageTurnInFlight(event)) {
            return true;
        }

        // 连续滚动模式：单击（几乎不移动）按区域分派
        // - 中间区域：切换顶部+底部导航（与分页模式一致，顶部状态栏也一起显隐）
        // - 左/右区域：还原缩放倍数（pdfZoomScale 复位到基准 1.0 并重新居中排版）
        // 滑动交给 RecyclerView（点击不翻页、不移动页面）
        if (isContinuousMode() && event.getAction() == MotionEvent.ACTION_UP && !touchGestureMulti) {
            long dur = event.getEventTime() - event.getDownTime();
            float dx = event.getX() - startX;
            float dy = event.getY() - startY;
            if (dur < 300 && Math.abs(dx) < 20 && Math.abs(dy) < 20) {
                // [B] 放大态任意区域单击复位、[G] 统一单击/双击分派（区域逻辑在 executeSingleTapAction 内）
                handleTapGesture(event.getX(), event.getY(), event.getDownTime());
                return true;
            }
            // 非单击：交给下方连续模式派发（RecyclerView 处理滚动）
        }

        // 放大状态下的处理 - 完全禁用翻页功能（连续滚动模式不使用此逻辑）
        if (isZoomed && pdfViewMode != 1 && !syncCompareEnabled) {
            // 处理单击缩小 - 只有在真正的单击时才缩小，避免滑动后误触
            if (event.getAction() == MotionEvent.ACTION_UP) {
                // 更精确的单击检测：时间短且移动距离小
                long tapDuration = event.getEventTime() - event.getDownTime();
                float endX = event.getX();
                float endY = event.getY();
                float diffX = endX - startX;
                float diffY = endY - startY;

                // 只有当触摸时间短且移动距离小时才认为是单击
                // [C] 阈值 <20 与九宫格/连续模式一致；[G] 统一单击分派（单击→zoomOut，双击→放大）
                if (!touchGestureMulti && tapDuration < 300 && Math.abs(diffX) < 20 && Math.abs(diffY) < 20) {
                    handleTapGesture(endX, endY, event.getDownTime());
                    return true;
                }
            }

            // 对于ACTION_DOWN事件，记录起始坐标用于判断是否为单击
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                startX = event.getX();
                startY = event.getY();
            }

            // 放大状态下，所有触摸事件都交给PhotoView处理，让PhotoView完全控制缩放和拖动
            if (isEbookMode) {
                // 将触摸事件传给 WebView，让 WebView 处理滚动和双指缩放
                // 翻页操作（单击/滑动）已在上方 UP 事件处理中完成
                // 注意：如果 WebView 处于放大状态，会在上面的 isEbookMode 块中被拦截
                ebookWebView.dispatchTouchEvent(event);
            } else if (isDoublePageMode) {
                doublePageLayout.dispatchTouchEvent(event);
            } else {
                // 单页模式：优先用 ViewPager2 分发事件
                if (comicViewPager != null && readerPagerAdapter != null) {
                    comicViewPager.dispatchTouchEvent(event);
                } else {
                    comicImageView.dispatchTouchEvent(event);
                }
            }

            // 确保不触发翻页，直接返回true表示事件已处理
            return true;
        }

        // 获取触摸X坐标
        float x = event.getX();

        // 处理触摸事件
        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                // 记录滑动起始坐标
                startX = event.getX();
                startY = event.getY();
                break;

            case MotionEvent.ACTION_MOVE:
                break;

            case MotionEvent.ACTION_UP:
                // 本次手势出现过多指（双指捏合缩小）：缩放已由 PhotoView 处理完，
                // 剩下的这一下抬手既不算单击（不触发还原/翻页）也不算横滑翻页，只把 UP 继续派发下去收尾
                if (touchGestureMulti) {
                    touchGestureMulti = false;
                    cancelPendingSingleTap();
                    firstTapUpTime = 0;
                    break;
                }
                // 计算按下到抬起的时间
                long tapDuration = event.getEventTime() - event.getDownTime();
                float endX = event.getX();
                float endY = event.getY();
                float diffX = endX - startX;
                float diffY = endY - startY;

                // 检查是否是滑动（水平滑动距离大于阈值且大于垂直滑动距离）
                if (Math.abs(diffX) > SWIPE_THRESHOLD && Math.abs(diffX) > Math.abs(diffY)) {
                    // 滑动不是单击：取消待执行单击
                    cancelPendingSingleTap();
                    firstTapUpTime = 0;
                    // 连续滚动模式：横滑默认不翻页，直接消费掉（交给 RecyclerView 处理上下滚动）
                    if (isContinuousMode()) {
                        // 连续滚动模式横滑默认不翻页，直接消费（上下滑到边界才提示前后章）
                        return true;
                    }
                    // 如果设置菜单可见，不执行翻页
                    if (isSettingsMenuVisible) {
                        return true;
                    }

                    // 同步比较 + 「同步翻页」关闭 + 手势起点在对比漫画面板：只翻对比漫画
                    // （不调 showPreviousPage / showNextPage，主漫画的页码 / ViewPager2 一概不动）
                    if (syncCompareEnabled && !syncPagingEnabled && syncGestureInComparePanel) {
                        if (diffX > 0) {
                            // 向右滑动 - 对比漫画上一页
                            syncComparePrevPage();
                        } else {
                            // 向左滑动 - 对比漫画下一页
                            syncCompareNextPage();
                        }
                        return true;
                    }
                    // 左右滑动翻页
                    if (diffX > 0) {
                        // 向右滑动 - 上一页
                        showPreviousPage();
                    } else {
                        // 向左滑动 - 下一页
                        showNextPage();
                    }
                    return true;
                }

                // 连续滚动模式：上下滑到边界时提示跳转前后章（取代横滑）
                if (isContinuousMode() && autoNextChapterEnabled && pdfScrollRecycler != null) {
                    boolean isVertSwipe = Math.abs(diffY) > SWIPE_THRESHOLD && Math.abs(diffY) > Math.abs(diffX);
                    if (isVertSwipe) {
                        cancelPendingSingleTap();
                        firstTapUpTime = 0;
                        boolean atTop = !pdfScrollRecycler.canScrollVertically(-1);
                        boolean atBottom = !pdfScrollRecycler.canScrollVertically(1);
                        if (atTop && diffY > 0) {          // 已在顶部且向下滑 → 上一章
                            promptAdjacentChapter(false);
                            return true;
                        } else if (atBottom && diffY < 0) { // 已在底部且向上滑 → 下一章
                            promptAdjacentChapter(true);
                            return true;
                        }
                        // 非边界的纵向滑动交给 RecyclerView 正常滚动（不拦截）
                    }
                }

                // 检查是否是单击（时间短且位置变化小）
                // [G] 统一单击/双击分派（区域逻辑在 executeSingleTapAction 内）
                if (tapDuration < 300 && Math.abs(diffX) < 20 && Math.abs(diffY) < 20) {
                    // 如果设置菜单可见，不执行翻页操作
                    if (isSettingsMenuVisible) {
                        return true;
                    }
                    handleTapGesture(x, y, event.getDownTime());
                    return true;
                }
                break;
        }

        // 根据模式让对应的视图处理其他事件
        // 连续滚动模式优先判定：进入连续模式时其它阅读视图（双页/单页/WebView）均已隐藏，
        // 必须先在此把事件派发给 pdfScrollRecycler。若先判 isDoublePageMode，当用户曾开启双页/多页模式
        // （该状态会被持久化）时，事件会被误派发给已 GONE 的 doublePageLayout，导致连续滚动完全无法上下滑动。
        // 同步比较：面板事件已在上方同步块转发给对应面板 PhotoView，不再派发给底层阅读视图
        if (syncCompareEnabled) {
            return true;
        }
        if (isContinuousMode()) {
            // 连续滚动模式：手动派发给 RecyclerView，由其处理上下滑动；
            // 放大后的横向平移由 OnTouchListener 整体平移 RecyclerView 实现，
            // 手动派发可绕过任何父级/覆盖层拦截，与分页模式派发给 ViewPager2 写法一致
            if (pdfScrollRecycler != null) {
                return pdfScrollRecycler.dispatchTouchEvent(event);
            }
            return super.dispatchTouchEvent(event);
        } else if (isEbookMode) {
            // 将触摸事件传给 WebView，让 WebView 处理滚动和双指缩放
            // 翻页操作（单击/滑动）已在上方 UP 事件处理中完成
            // 注意：如果 WebView 处于放大状态，会在上面的 isEbookMode 块中被拦截
            return ebookWebView.dispatchTouchEvent(event);
        } else if (isDoublePageMode) {
            // 双页模式下，让双页布局处理事件
            return doublePageLayout.dispatchTouchEvent(event);
        } else {
            // 单页模式：优先用 ViewPager2 分发事件
            if (comicViewPager != null && readerPagerAdapter != null) {
                return comicViewPager.dispatchTouchEvent(event);
            } else {
                return comicImageView.dispatchTouchEvent(event);
            }
        }
    }

    // ==================== 阅读对比（漫画对比）悬浮窗 ====================

    /**
     * 初始化「阅读对比」：绑事件 + 按继承参数决定初始状态。
     *
     * <p>对比悬浮窗默认收起（{@link #compareWindowHidden} 默认 true）：打开漫画只看得到页码行上的
     * 半透明切换按钮，点一下才显示悬浮窗（空态图标 → 点窗口选另一本漫画）。</p>
     *
     * <p>仅漫画（图片漫画目录 / PDF）可用；电子书（{@code isEbook()}，EPUB/MOBI）整体隐藏。
     * 若本次启动携带 {@link #EXTRA_COMPARE_PATH}（由「主画面 ↔ 悬浮窗互换」产生）且与当前漫画
     * 不同，则直接进入对比态并显示对比窗 —— 那本漫画的阅读进度已在切换前落盘，
     * 这里读到的就是「刚才那一页」。</p>
     */
    private void setupCompareWindow() {
        if (compareWindow == null) {
            // 布局里没有这个窗口（兜底）：放弃该功能，不影响正常阅读
            return;
        }
        // 加载并应用对比悬浮窗宽高比例（各自 1~2 倍）：冷启动、互换重建、重启后保持上次大小
        compareWindowScaleX = (comicStorage != null)
                ? comicStorage.loadCompareWindowScaleX() : COMPARE_WINDOW_MIN_SCALE;
        compareWindowScaleY = (comicStorage != null)
                ? comicStorage.loadCompareWindowScaleY() : COMPARE_WINDOW_MIN_SCALE;
        applyCompareWindowSize();
        applyCompareFullscreenButtonStyle();
        if (comic != null && !comic.isEbook()) {
            if (compareExecutor == null) {
                compareExecutor = Executors.newSingleThreadExecutor();
            }
            compareWindow.setOnClickListener(v -> onCompareWindowClicked());
            setupCompareWindowDrag();
            if (compareWindowClose != null) {
                compareWindowClose.setOnClickListener(v -> exitCompareState());
            }
        }
        applyCompareFeatureState();
    }

    /**
     * 回到「空态」：窗口只显示空态图标（点击可选另一本漫画），并清空对比漫画状态。
     */
    private void showCompareEmptyState() {
        // 回到空态 = 没有对比漫画：同步比较必须一起退出，否则分屏会卡在一半
        if (syncCompareEnabled) exitSyncCompare();
        syncCompareSwapped = false;
        syncCompareLoadPending = false;
        compareComicPath = null;
        compareComic = null;
        // 空态：同步翻页开关回默认（开）、独立对比页码清空；顶栏「全屏」状态栏一并收起
        syncPagingEnabled = true;
        syncComparePageIndex = -1;
        // 「同步翻页」锚点一并清空：没有对比漫画就不该留着上一本的页码差
        syncPagingAnchorMain = -1;
        syncPagingAnchorCompare = -1;
        syncGestureInComparePanel = false;
        updateCompareStatusBarVisibility();
        compareGeneration++;   // 作废在途的缩略图加载，避免旧图回写
        if (compareWindow == null) {
            updateSyncControlsVisibility();
            return;
        }
        if (comic == null || comic.isEbook()) {
            compareWindow.setVisibility(View.GONE);
            updateSyncControlsVisibility();
            return;
        }
        // 清掉在途 Glide 请求并清空图上内容：避免退出对比态后旧回调把旧图刷回来
        clearCompareThumbnailRequest();
        if (compareWindowEmptyIcon != null) {
            compareWindowEmptyIcon.setVisibility(View.VISIBLE);
        }
        if (compareWindowClose != null) {
            compareWindowClose.setVisibility(View.GONE);
        }
        applyCompareWindowVisibility();
        updateSyncControlsVisibility();
    }

    /**
     * 进入「对比态」：显示对比漫画的当前页缩略图 + 关闭按钮（缩略图在后台准备，期间用空态图标占位）。
     *
     * @param path 对比漫画路径（图片漫画目录或 PDF 文件）
     */
    private void enterCompareState(String path) {
        if (path == null || path.isEmpty()) {
            return;
        }
        // 换了对比对象：旧的分屏内容不再有效，先退出同步比较（比例保留，等用户再点开关）
        if (syncCompareEnabled) exitSyncCompare();
        syncCompareSwapped = false;
        syncCompareLoadPending = false;
        compareComicPath = path;
        compareComic = null;
        // 换了对比对象：独立对比页码清空（下次按当前「同步翻页」开关重算起点）
        syncComparePageIndex = -1;
        // 换了对比对象：「同步翻页」锚点必须一起清（旧漫画的页码差对新漫画毫无意义）
        syncPagingAnchorMain = -1;
        syncPagingAnchorCompare = -1;
        syncGestureInComparePanel = false;
        final int generation = ++compareGeneration;
        if (compareWindow == null) {
            updateSyncControlsVisibility();
            return;
        }
        if (comic == null || comic.isEbook()) {
            compareWindow.setVisibility(View.GONE);
            updateSyncControlsVisibility();
            return;
        }
        // 换对比对象：先清掉上一张的图与在途 Glide 请求
        clearCompareThumbnailRequest();
        // 缩略图尚未就绪：先保留空态图标占位，窗口不会出现一块空白
        if (compareWindowEmptyIcon != null) {
            compareWindowEmptyIcon.setVisibility(View.VISIBLE);
        }
        if (compareWindowClose != null) {
            compareWindowClose.setVisibility(View.VISIBLE);
        }
        // 进入对比态：对比窗必须可见（用户之前可能点切换按钮把它收起过）
        compareWindowHidden = false;
        applyCompareWindowVisibility();
        // 对比态：悬浮窗顶部显出「全屏」状态栏（空态时它整条 GONE）
        updateCompareStatusBarVisibility();
        // 记一笔「已有在途加载」：同步比较据此去重，不会对同一个对比对象重复 createComicFromPath
        syncCompareLoadPending = (compareExecutor != null);
        loadCompareThumbnail(path, generation);
        updateSyncControlsVisibility();
    }

    /** 关闭按钮：退出对比态（同时清掉在途缩略图请求），回到空态（悬浮窗本身保留） */
    private void exitCompareState() {
        clearCompareThumbnailRequest();
        showCompareEmptyState();
    }

    /**
     * 清掉对比缩略图的在途 Glide 请求并清空图上内容（缩略图视图一并隐藏）。
     * <p>退出对比态 / 换对比对象 / 销毁前都要清，否则在途请求的 onResourceReady 还会回写视图。</p>
     */
    private void clearCompareThumbnailRequest() {
        if (compareWindowImage == null) return;
        try {
            Glide.with(this).clear(compareWindowImage);
        } catch (Exception e) {
            Log.e(TAG, "ReaderActivity: 清理对比缩略图请求失败", e);
        }
        compareWindowImage.setImageDrawable(null);
        compareWindowImage.setVisibility(View.GONE);
    }

    /**
     * 缩略图/回调是否仍然有效：Activity 未结束、令牌没变、对比路径没变。
     * <p>主线程更新视图前（含 Glide 的成功/失败回调）统一走这道闸。</p>
     */
    private boolean isCompareThumbnailStillValid(String path, int generation) {
        if (isFinishing() || isDestroyed()) return false;
        if (generation != compareGeneration) return false;              // 已切换 / 已退出 / 已销毁
        return compareComicPath != null && compareComicPath.equals(path);
    }

    /**
     * 按顶部实际让位高度设置对比悬浮窗的上边距：状态栏（可见时）+ 操作栏 + 8dp。
     * <p>布局里的 88dp 只是默认值（常见机型的近似值）；状态栏显隐切换、主题 actionBarSize
     * 不同的机型都靠这里动态纠正，避免压住顶栏标题或离顶栏太远。</p>
     */
    private void updateCompareWindowTopMargin() {
        if (compareWindow == null || compareWindowDragged) return;
        ViewGroup.LayoutParams rawLp = compareWindow.getLayoutParams();
        if (!(rawLp instanceof RelativeLayout.LayoutParams)) return;
        RelativeLayout.LayoutParams lp = (RelativeLayout.LayoutParams) rawLp;
        int gap = Math.round(8 * getResources().getDisplayMetrics().density);
        // 控制条已改挂到分割线中点上（分屏中才显示，而分屏时悬浮窗本来就隐藏），这里不再为它让位
        int top = getTopNavigationTotalHeight() + gap;
        if (lp.topMargin == top) return;
        lp.topMargin = top;
        compareWindow.setLayoutParams(lp);
    }

    /** 悬浮窗点击：空态 → 选另一本漫画；对比态 → 主画面与悬浮窗互换 */
    private void onCompareWindowClicked() {
        if (compareComicPath == null || compareComicPath.isEmpty()) {
            chooseCompareComic();
        } else {
            swapMainAndCompare();
        }
    }

    /**
     * 打开「选择对比漫画」界面：复用浏览模式的目录浏览（目录名 + 绝对路径 + 文件夹/漫画宫格），
     * 让用户看清文件位置后点选另一本漫画（图片漫画目录 / 本目录漫画 / PDF / ZIP 文件）。
     * 不再弹只列标题的列表；电子书文件不参与对比，当前正在阅读的这本不能选。
     */
    private void chooseCompareComic() {
        if (comparePickerDialog != null && comparePickerDialog.isShowing()) {
            return;
        }
        File startDir = resolveComparePickerStartDir();
        if (startDir == null) {
            FileUtils.makeText(this, "无法读取漫画所在目录");
            return;
        }
        final boolean dark = isDarkMode;
        // 排序偏好与首页浏览模式共用同一组持久化键（默认：名称 + 正序）
        comparePickerSortMode = comicStorage.loadBrowseSortMode();
        comparePickerSortAsc = comicStorage.loadBrowseSortAsc();
        // 底部抽屉：与首页「所有书架 / 移动到书架」弹出窗同款 Material BottomSheet 样式
        // —— 贴底升起、左右两边占满、顶部 20dp 大圆角、顶部拖拽手柄、主题跟随昼夜。
        final BottomSheetDialog dialog = MaterialDialogs.bottomSheet(this, dark);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        // ★根容器必须保持透明（不设背景色）：表面色与顶部大圆角由 BottomSheet 容器按主题绘制，
        //   这里一旦铺一层不透明直角背景就会把圆角盖掉。底部留 12dp 兼容手势栏 / 圆角区。
        root.setPadding(0, 0, 0, compareDpToPx(12));

        int primary = ContextCompat.getColor(this, dark ? android.R.color.white : android.R.color.black);
        int secondary = ContextCompat.getColor(this,
                dark ? R.color.textSecondary : R.color.dialog_text_secondary_light);

        // 顶部拖拽手柄：尺寸 / 间距与 dialog_move_sheet 的 36dp x 4dp 手柄一致
        View sheetHandle = new View(this);
        sheetHandle.setBackgroundColor(ContextCompat.getColor(this, R.color.sheet_handle));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(
                compareDpToPx(36), compareDpToPx(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.topMargin = compareDpToPx(10);
        handleLp.bottomMargin = compareDpToPx(6);
        root.addView(sheetHandle, handleLp);

        // 标题行：左右 20dp、底部 10dp，与 dialog_move_sheet 的 sheet_title 视觉对齐
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(compareDpToPx(20), 0, compareDpToPx(20), compareDpToPx(10));

        TextView title = new TextView(this);
        title.setText("选择对比漫画");
        title.setTextSize(16);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(primary);
        titleRow.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextSize(14);
        cancel.setTextColor(secondary);
        // 点击区放大到 40dp 高（原 padding 只有 ~25dp 高，不好点）；视觉仍是 14sp 次级文字。
        cancel.setGravity(Gravity.CENTER);
        cancel.setMinHeight(compareDpToPx(40));
        cancel.setPadding(compareDpToPx(12), compareDpToPx(8),
                compareDpToPx(8), compareDpToPx(8));
        cancel.setOnClickListener(v -> dialog.dismiss());
        titleRow.addView(cancel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(titleRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View browseView = LayoutInflater.from(this).inflate(R.layout.browse_view, root, false);
        root.addView(browseView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 抽屉高度：屏幕 90% 的高抽屉（竖屏 / 横屏 / 分屏统一用比例，不再设 360dp 下限，
        // 否则矮屏上 360dp 已等于整屏高，顶部 20dp 圆角与 10% 遮罩会被系统栏裁掉）。
        // 宽度 MATCH_PARENT —— 抽屉左右两边占满，不再像旧弹框那样只占 92% 屏宽。
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int sheetHeight = Math.max(1, Math.round(screenHeight * 0.90f));
        dialog.setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, sheetHeight));

        RecyclerView recycler = dialog.findViewById(R.id.browse_recycler);
        View upButton = dialog.findViewById(R.id.browse_up_button);
        View header = dialog.findViewById(R.id.browse_header);
        View sortButton = dialog.findViewById(R.id.browse_sort_button);
        TextView dirNameView = dialog.findViewById(R.id.browse_dir_name);
        TextView pathView = dialog.findViewById(R.id.browse_path);
        TextView statsView = dialog.findViewById(R.id.browse_stats);
        TextView emptyView = dialog.findViewById(R.id.browse_empty);
        if (sortButton != null) {
            // 排序按钮与首页浏览模式同款：点击弹出排序菜单，排序立即重扫当前目录
            sortButton.setVisibility(View.VISIBLE);
            sortButton.setOnClickListener(v -> showComparePickerSortMenu(dialog, v));
            updateComparePickerSortIcon(sortButton);
        }

        if (dirNameView != null) dirNameView.setTextColor(primary);
        if (pathView != null) pathView.setTextColor(secondary);
        if (statsView != null) statsView.setTextColor(secondary);
        if (emptyView != null) emptyView.setTextColor(secondary);

        final BrowseScanner scanner = new BrowseScanner(getApplicationContext());
        final BrowseAdapter adapter = new BrowseAdapter(this);
        adapter.setDarkMode(dark);
        final boolean listMode = comicStorage.loadGridViewSize() == 3;
        adapter.setListMode(listMode);
        adapter.setEbookMode(false);
        adapter.setCoverLoader((entry, max, cb) ->
                scanner.requestFolderCovers(entry, max, cb::onCoversReady));
        adapter.setZipCoverRequester(entry -> scanner.requestZipCover(entry,
                (e, covers) -> {
                    if (covers == null || covers.isEmpty()) return;
                    e.setCoverPaths(covers);
                    int pos = comparePickerAdapter != null
                            ? comparePickerAdapter.indexOfEntry(e) : RecyclerView.NO_POSITION;
                    if (pos != RecyclerView.NO_POSITION) {
                        comparePickerAdapter.notifyItemChanged(pos);
                    }
                }));
        adapter.setOnEntryClickListener(entry -> onComparePickerEntryClicked(dialog, entry));
        if (recycler != null) {
            recycler.setAdapter(adapter);
            if (listMode) {
                recycler.setLayoutManager(new LinearLayoutManager(this));
            } else {
                int columns = resolveComparePickerColumns();
                int spacing = getResources().getDimensionPixelSize(R.dimen.comic_item_spacing);
                int rowSpacing = getResources().getDimensionPixelSize(R.dimen.comic_row_spacing);
                recycler.setLayoutManager(new GridLayoutManager(this, columns));
                recycler.addItemDecoration(new GridSpacingItemDecoration(columns, spacing, rowSpacing, true));
            }
        }
        if (header != null) {
            header.setOnClickListener(v -> navigateComparePickerUp(dialog));
        }
        if (upButton != null) {
            upButton.setOnClickListener(v -> navigateComparePickerUp(dialog));
        }

        comparePickerDialog = dialog;
        comparePickerScanner = scanner;
        comparePickerAdapter = adapter;
        dialog.setOnDismissListener(d -> {
            if (comparePickerScanner == scanner) {
                scanner.shutdown();
            }
            adapter.setCoverLoader(null);
            adapter.setOnEntryClickListener(null);
            if (comparePickerDialog == dialog) {
                comparePickerDialog = null;
                comparePickerScanner = null;
                comparePickerAdapter = null;
                comparePickerCurrentDir = null;
            }
        });
        // 系统返回（返回键 / 全面屏边缘左右滑返回）：先退回上一级目录，已在根目录才关闭抽屉
        dialog.getOnBackPressedDispatcher().addCallback(new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (comparePickerDialog != dialog) return;
                handleComparePickerBack(dialog);
            }
        });
        dialog.show();
        // 高抽屉：禁用折叠 / 半展开，保证一弹出就是完整展开态（否则可能只露出半截）。
        BottomSheetBehavior<FrameLayout> behavior = dialog.getBehavior();
        if (behavior != null) {
            behavior.setSkipCollapsed(true);
            behavior.setFitToContents(true);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        }
        scanComparePickerDir(startDir, dialog);
    }

    /** 选择对比漫画时起始目录：当前漫画所在目录的上一级（能看到它和同级文件/文件夹） */
    private File resolveComparePickerStartDir() {
        try {
            String currentPath = (comic != null) ? comic.getPath() : null;
            if (currentPath != null && !currentPath.isEmpty()) {
                File current = new File(currentPath);
                File parent = current.getParentFile();
                if (parent != null && parent.isDirectory() && parent.canRead()) {
                    return parent;
                }
            }
            String root = comicStorage.loadBrowseRoot();
            if (root != null && !root.isEmpty()) {
                File rootDir = new File(root);
                if (rootDir.isDirectory() && rootDir.canRead()) {
                    return rootDir;
                }
            }
            File ext = android.os.Environment.getExternalStorageDirectory();
            if (ext != null && ext.isDirectory()) {
                return ext;
            }
        } catch (Exception e) {
            Log.e(TAG, "ReaderActivity: 解析对比漫画选择起始目录失败", e);
        }
        return null;
    }

    /** 选择界面的列数：跟首页「视图大小」同一口径（小=4 / 中=3 / 大=2） */
    private int resolveComparePickerColumns() {
        int size = comicStorage.loadGridViewSize();
        if (size == 0) return 4;
        if (size == 2) return 2;
        return 3;
    }

    private int compareDpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    /** 扫描并显示指定目录（结果回主线程；过期结果由扫描器丢弃） */
    private void scanComparePickerDir(final File dir, final Dialog dialog) {
        if (dir == null || dialog == null || !dialog.isShowing()) return;
        if (comparePickerScanner == null || comparePickerAdapter == null) return;
        comparePickerCurrentDir = dir;
        View loading = dialog.findViewById(R.id.browse_loading);
        TextView empty = dialog.findViewById(R.id.browse_empty);
        if (loading != null) loading.setVisibility(View.VISIBLE);
        if (empty != null) empty.setVisibility(View.GONE);
        updateComparePickerHeader(dialog, dir, -1, -1);
        comparePickerScanner.scan(dir, comparePickerSortMode, comparePickerSortAsc,
                BrowseScanner.MODE_COMIC, result -> onComparePickerScanned(dialog, result));
    }

    private void updateComparePickerHeader(Dialog dialog, File dir, int folderCount, int comicCount) {
        if (dialog == null || dir == null) return;
        TextView dirName = dialog.findViewById(R.id.browse_dir_name);
        TextView path = dialog.findViewById(R.id.browse_path);
        TextView stats = dialog.findViewById(R.id.browse_stats);
        if (dirName != null) {
            String name = dir.getName();
            if (name == null || name.isEmpty()) name = dir.getAbsolutePath();
            dirName.setText(name);
        }
        if (path != null) path.setText(dir.getAbsolutePath());
        if (stats != null) {
            if (folderCount < 0) {
                stats.setText("正在读取…");
            } else {
                stats.setText(folderCount + " 个文件夹 · " + comicCount + " 本漫画");
            }
        }
        View up = dialog.findViewById(R.id.browse_up_button);
        if (up != null) {
            File parent = dir.getParentFile();
            boolean atRoot = parent == null || !parent.isDirectory() || !parent.canRead();
            up.setAlpha(atRoot ? 0.35f : 1f);
        }
    }

    private void onComparePickerScanned(Dialog dialog, BrowseScanner.BrowseResult result) {
        if (dialog == null || !dialog.isShowing() || dialog != comparePickerDialog) return;
        if (comparePickerAdapter == null) return;
        View loading = dialog.findViewById(R.id.browse_loading);
        TextView empty = dialog.findViewById(R.id.browse_empty);
        if (loading != null) loading.setVisibility(View.GONE);
        if (result == null || result.dir == null) {
            comparePickerAdapter.setEntries(new ArrayList<>());
            if (empty != null) {
                empty.setText("无法读取该文件夹");
                empty.setVisibility(View.VISIBLE);
            }
            return;
        }
        // 电子书（EPUB / MOBI / TXT）不参与阅读对比：列表里直接过滤掉，避免误点
        List<BrowseEntry> shown = new ArrayList<>();
        if (result.entries != null) {
            for (BrowseEntry entry : result.entries) {
                if (entry == null) continue;
                if (entry.getType() != BrowseEntry.TYPE_FOLDER && entry.isEbook()) continue;
                shown.add(entry);
            }
        }
        comparePickerAdapter.setEntries(shown);
        comparePickerCurrentDir = result.dir;
        updateComparePickerHeader(dialog, result.dir, result.folderCount, result.comicCount);
        if (result.readFailed) {
            if (empty != null) {
                empty.setText("无法读取该文件夹");
                empty.setVisibility(View.VISIBLE);
            }
        } else if (shown.isEmpty()) {
            if (empty != null) {
                empty.setText("此文件夹没有可显示的漫画");
                empty.setVisibility(View.VISIBLE);
            }
        } else if (empty != null) {
            empty.setVisibility(View.GONE);
        }
        RecyclerView recycler = dialog.findViewById(R.id.browse_recycler);
        if (recycler != null) recycler.scrollToPosition(0);
    }

    private void navigateComparePickerUp(Dialog dialog) {
        if (dialog == null || !dialog.isShowing()) return;
        File cur = comparePickerCurrentDir;
        if (cur == null) return;
        File parent = cur.getParentFile();
        if (parent == null || !parent.isDirectory() || !parent.canRead()) {
            FileUtils.makeText(this, "已经是根目录");
            return;
        }
        scanComparePickerDir(parent, dialog);
    }

    /**
     * 「选择对比漫画」抽屉的系统返回处理：有可读父目录就退回上一级目录（与 ↑ 按钮等效），
     * 已在根目录（或父目录不可读）才关闭抽屉 —— 否则用户没有别的办法退出抽屉。
     */
    private void handleComparePickerBack(Dialog dialog) {
        if (dialog == null || !dialog.isShowing()) return;
        File cur = comparePickerCurrentDir;
        if (cur == null) {
            // 目录未知（刚 show、首扫还没回）：没法退回上一级，直接关抽屉，不要吞掉返回键
            dialog.dismiss();
            return;
        }
        File parent = cur.getParentFile();
        if (parent != null && parent.isDirectory() && parent.canRead()) {
            scanComparePickerDir(parent, dialog);
            return;
        }
        dialog.dismiss();
    }

    /**
     * 选择对比漫画界面顶栏排序按钮的图标：正序 / 倒序各一枚（三角位置不同），
     * 矢量是纯白，浅色底上会消失，所以每次换图都按当前昼夜重新着色。
     */
    private void updateComparePickerSortIcon(View sortButton) {
        if (!(sortButton instanceof ImageView)) return;
        int primary = ContextCompat.getColor(this,
                isDarkMode ? android.R.color.white : android.R.color.black);
        ImageView icon = (ImageView) sortButton;
        icon.setImageResource(comparePickerSortAsc
                ? R.drawable.ic_browse_sort_asc : R.drawable.ic_browse_sort_desc);
        icon.setColorFilter(primary, PorterDuff.Mode.SRC_IN);
    }

    /**
     * 选择对比漫画界面的排序菜单：与首页浏览模式同款 —— 三个选项（时间 / 名称 / 大小），
     * 当前项文字高亮加粗 + 右侧正序 ↑ / 倒序 ↓ 图标；点当前项切正倒序，点其它项换方式并回正序，
     * 排序结果立即落盘并重扫当前目录。
     *
     * <p>Context 用 {@code dialog.getContext()} 创建，只为与 Dialog 保持同一套 Context
     * （{@code MaterialDialogs.bottomSheet(this, dark)} 传进去的就是 Activity，这里拿到的仍是它）。
     * 真正决定弹窗挂在哪个窗口的是 anchor：PopupWindow 的 token 取自 anchor 所在窗口
     * （{@code anchor.getApplicationWindowToken()}），anchor 是抽屉里的排序按钮，归属 Dialog 窗口，
     * 所以菜单能正常覆盖在抽屉之上；不要换成 Activity 里的视图作 anchor，否则会被抽屉盖住。</p>
     */
    private void showComparePickerSortMenu(final Dialog dialog, View anchor) {
        if (dialog == null || anchor == null) return;
        final boolean dark = isDarkMode;
        final int[] modes = {
                BrowseScanner.SORT_TIME, BrowseScanner.SORT_NAME, BrowseScanner.SORT_SIZE
        };
        final String[] labels = {
                getString(R.string.sort_time), getString(R.string.sort_name), getString(R.string.sort_size)
        };

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                dialog.getContext(), R.layout.popup_scope_item, R.id.text, labels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                TextView tv = row.findViewById(R.id.text);
                ImageView icon = row.findViewById(R.id.sort_icon);
                if (modes[position] == comparePickerSortMode) {
                    tv.setTextColor(ContextCompat.getColor(dialog.getContext(), R.color.colorAccent));
                    tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.BOLD);
                    // 只有当前项带方向图标：正序 ↑ / 倒序 ↓（复用 convertView 时也重新设一遍）
                    icon.setImageResource(comparePickerSortAsc
                            ? R.drawable.ic_sort_asc : R.drawable.ic_sort_desc);
                    icon.setVisibility(View.VISIBLE);
                } else {
                    tv.setTextColor(ContextCompat.getColor(dialog.getContext(),
                            dark ? android.R.color.white : android.R.color.black));
                    tv.setTypeface(tv.getTypeface(), android.graphics.Typeface.NORMAL);
                    icon.setVisibility(View.GONE);
                }
                return row;
            }
        };

        ListPopupWindow popup = new ListPopupWindow(dialog.getContext());
        popup.setAnchorView(anchor);
        popup.setDropDownGravity(Gravity.END);
        popup.setModal(true);
        popup.setBackgroundDrawable(ContextCompat.getDrawable(dialog.getContext(),
                dark ? R.drawable.material_menu_bg_dark : R.drawable.material_menu_bg));
        popup.setAdapter(adapter);

        // 按最宽项测量内容宽度，限制不超过屏幕宽度的一半（与首页浏览 / 文件浏览器同一套算法）
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        int hPad = (int) (14 * density * 2);
        int iconSpace = (int) ((18 + 6) * density);
        android.text.TextPaint paint = new android.text.TextPaint();
        paint.setTextSize(16 * scaled);
        int textMax = 0;
        for (int i = 0; i < labels.length; i++) {
            int w = (int) Math.ceil(paint.measureText(labels[i]));
            if (modes[i] == comparePickerSortMode) w += iconSpace;
            textMax = Math.max(textMax, w);
        }
        popup.setContentWidth(Math.min(textMax + hPad,
                getResources().getDisplayMetrics().widthPixels / 2));

        popup.setOnItemClickListener((parent, view, position, id) -> {
            popup.dismiss();
            int mode = modes[position];
            if (mode == comparePickerSortMode) {
                comparePickerSortAsc = !comparePickerSortAsc; // 再点当前排序方式：正序 ⇄ 倒序
            } else {
                comparePickerSortMode = mode;
                comparePickerSortAsc = true;                  // 换排序方式：回到该方式的默认顺序
            }
            if (comicStorage != null) {
                comicStorage.saveBrowseSortMode(comparePickerSortMode);
                comicStorage.saveBrowseSortAsc(comparePickerSortAsc);
            }
            // 排序按钮的方向图标立刻跟随正序/倒序变化
            updateComparePickerSortIcon(dialog.findViewById(R.id.browse_sort_button));
            File dir = comparePickerCurrentDir;
            if (dir != null) scanComparePickerDir(dir, dialog);
        });
        popup.show();
    }

    private void onComparePickerEntryClicked(Dialog dialog, BrowseEntry entry) {
        if (dialog == null || !dialog.isShowing() || entry == null) return;
        if (entry.getType() == BrowseEntry.TYPE_FOLDER) {
            scanComparePickerDir(new File(entry.getPath()), dialog);
            return;
        }
        if (entry.isEbook() || entry.isTxt()) {
            FileUtils.makeText(this, "电子书不支持阅读对比");
            return;
        }
        String path = entry.getPath();
        if (path == null || path.isEmpty()) return;
        String currentPath = (comic != null) ? comic.getPath() : null;
        if (currentPath != null && currentPath.equals(path)) {
            FileUtils.makeText(this, "当前正在阅读这本漫画，请选择另一本");
            return;
        }
        if (!new File(path).exists()) {
            FileUtils.makeText(this, "文件不存在或已被移除");
            return;
        }
        dialog.dismiss();
        enterCompareState(path);
    }

    /**
     * 按可用性刷新「阅读对比」：页码行两个切换按钮 + 右上角悬浮窗 + 对比状态。
     *
     * <p>仅漫画（图片漫画目录 / PDF）可用；电子书（{@code isEbook()}）整体隐藏：两个切换按钮与对比
     * 悬浮窗一并 GONE，对比态清空。</p>
     *
     * <p>打开漫画时对比悬浮窗默认收起（{@link #compareWindowHidden}）：只有用户点页码行的切换按钮
     * 才显示；若本次启动携带 {@link #EXTRA_COMPARE_PATH}（由「主画面 ↔ 悬浮窗互换」产生）且与当前
     * 漫画不同，则直接进入对比态且对比窗可见 —— 那本漫画的阅读进度已在切换前落盘，
     * 这里读到的就是「刚才那一页」。</p>
     */
    private void applyCompareFeatureState() {
        boolean canShow = comic != null && !comic.isEbook();
        // 页码行的「显示/隐藏对比窗」按钮：同步比较进行中也整体隐藏（避免与分屏互相打架）
        updateCompareToggleButtonsVisibility();
        if (!canShow) {
            // 电子书（或没有漫画对象）：清空对比态并隐藏悬浮窗，同时清掉在途缩略图请求
            compareComicPath = null;
            compareComic = null;
            compareGeneration++;
            clearCompareThumbnailRequest();
            // 同步比较同样不可用：强制退出并清掉在途回调/位图，避免残留分屏
            syncCompareEnabled = false;
            syncCompareSwapped = false;
            syncCompareLoadPending = false;
            // 「同步翻页」开关回默认（开）、独立对比页码清空、手势归属复位；
            // 旋转带进来的开关值一并消费掉，别留成「读过却没清零」的脏状态
            syncPagingEnabled = true;
            restoredSyncPaging = true;
            syncComparePageIndex = -1;
            // 旋转带进来的「同步翻页」锚点也一并消费掉，别留成「读过却没清零」的脏状态
            restoredSyncAnchorMain = -1;
            restoredSyncAnchorCompare = -1;
            syncPagingAnchorMain = -1;
            syncPagingAnchorCompare = -1;
            syncGestureInComparePanel = false;
            syncOriginalRequestSeq++;
            syncCompareRequestSeq++;
            syncOriginalKey = "";
            syncCompareKey = "";
            syncDividerTouchActive = false;
            syncDividerDragging = false;
            syncTouchPhoto = null;
            syncTouchZoomed = false;
            syncTouchMulti = false;
            clearSyncImage(syncCompareOriginalImage);
            clearSyncImage(syncCompareCompareImage);
            if (syncCompareOverlay != null) syncCompareOverlay.setVisibility(View.GONE);
            if (syncCompareControls != null) syncCompareControls.setVisibility(View.GONE);
            if (compareWindow != null) compareWindow.setVisibility(View.GONE);
            // 按钮虽已 GONE，但隐藏状态可能已复位：同步一次 alpha，避免再显示时还半透明
            updateCompareToggleAppearance();
            updateCompareStatusBarVisibility();
            updateSyncControlsVisibility();
            return;
        }
        String inheritedPath = null;
        try {
            inheritedPath = getIntent().getStringExtra(EXTRA_COMPARE_PATH);
        } catch (Exception e) {
            Log.e(TAG, "ReaderActivity: 读取对比漫画路径失败", e);
        }
        // 旋转重建（Manifest 无 configChanges，新实例不带 EXTRA_COMPARE_PATH）：
        // 用 onSaveInstanceState 落下的对比漫画路径补上，对比态与同步比较才能原样恢复
        if (inheritedPath == null || inheritedPath.isEmpty()) {
            if (restoredComparePath != null && !restoredComparePath.isEmpty()) {
                inheritedPath = restoredComparePath;
            }
        }
        restoredComparePath = null;
        final boolean restoreSyncEnabled = restoredSyncEnabled;
        restoredSyncEnabled = false;
        // ★「同步翻页」开关与「旋转前是否在分屏里」无关：退出同步后开关仍保留用户选择
        //   （exitSyncCompare 不动它），旋转重建时也必须还原回来，否则再点「全屏」开关会变回开。
        //   所以这里（早于 enterCompareState / enterSyncCompare）无条件消费一次。
        syncPagingEnabled = restoredSyncPaging;
        restoredSyncPaging = true;
        // 旋转带进来的「同步翻页」锚点：先取成局部变量并清零 restored 字段，
        // 只有真的恢复到分屏态（restoreSyncEnabled）时才赋回实例字段，否则保持 -1 按当前页重新定锚
        final int anchorMainToRestore = restoredSyncAnchorMain;
        final int anchorCompareToRestore = restoredSyncAnchorCompare;
        restoredSyncAnchorMain = -1;
        restoredSyncAnchorCompare = -1;
        // 继承进来的对比漫画：文件/目录已不存在时按空态处理，不留一个无效对比态
        if (inheritedPath != null && !inheritedPath.isEmpty()
                && !inheritedPath.equals(comic.getPath())
                && new File(inheritedPath).exists()) {
            // 互换重建 / 旋转恢复：对比窗必须可见，否则互换后对比对象直接消失
            compareWindowHidden = false;
            // 恢复同步态期间先压住悬浮窗：否则首帧会闪一下，随后又被分屏覆盖层盖住
            if (restoreSyncEnabled) restoringSyncCompare = true;
            enterCompareState(inheritedPath);
            if (restoreSyncEnabled) {
                // 旋转前正处于同步比较：先还原比例 / 互换 / 适配模式（开关已在方法开头还原），
                // 等主线程布局完成后再进同步态
                // （enterCompareState 会把 syncCompareSwapped 复位，故这里的赋值必须放在它之后）
                syncSplitRatio = clampSyncSplitRatio(restoredSyncSplitRatio);
                syncCompareSwapped = restoredSyncSwapped;
                syncFitMode = (restoredSyncFitMode == 1) ? 1 : 0;
                // 独立对比页码复位（「同步翻页」开关已在本方法开头还原，进分屏时按它算对比页起点）
                syncComparePageIndex = -1;
                // 转屏前的「同步翻页」页码差靠这两个锚点原样带回来：之后 post 的 enterSyncCompare()
                // 刻意不动锚点，resolveSyncComparePage() 才能按锚点算出正确的对比页
                // （两个锚点都有效才恢复：只有一个有效时宁可重新定锚，也不要半个锚算出错页码）
                if (anchorMainToRestore >= 0 && anchorCompareToRestore >= 0) {
                    syncPagingAnchorMain = anchorMainToRestore;
                    syncPagingAnchorCompare = anchorCompareToRestore;
                }
                if (mainContainer != null) {
                    mainContainer.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                restoringSyncCompare = false;
                                return;
                            }
                            if (comic == null || comic.isEbook()) {
                                restoringSyncCompare = false;
                                return;
                            }
                            if (!syncCompareEnabled) enterSyncCompare();
                            if (!syncCompareEnabled) {
                                // enterSyncCompare 被守卫拒绝（连续滚动模式 / 对比文件缺失等）：
                                // 上一世恢复进来的「同步翻页」锚点必须立刻丢掉，
                                // 否则残留到下次手动进全屏，会按旧漫画的页码差定锚
                                syncPagingAnchorMain = -1;
                                syncPagingAnchorCompare = -1;
                            }
                            // 解除压制并按正常规则刷新悬浮窗显隐：
                            // 若 enterSyncCompare 被守卫拒绝（如连续滚动模式），悬浮窗会照常显示出来
                            restoringSyncCompare = false;
                            applyCompareWindowVisibility();
                        }
                    });
                } else {
                    restoringSyncCompare = false;
                }
            }
        } else {
            // 打开漫画默认收起对比窗：只有用户点页码行的切换按钮才显示
            compareWindowHidden = true;
            showCompareEmptyState();
        }
        // 顶边距兜底（无保存位置时按状态栏+操作栏纠正）+ 恢复已保存的悬浮窗位置（互换/重建后仍落在原处）
        updateCompareWindowTopMargin();
        restoreCompareWindowPosition();
        // 隐藏状态刚复位过：把按钮的透明度同步回来
        updateCompareToggleAppearance();
        // 同步比较控制条的显隐/样式/位置（无对比漫画时整体 GONE）
        updateSyncControlsVisibility();
        updateSyncControlsPosition();
    }

    /** 保存对比悬浮窗当前位置：以主容器宽高归一化的中心点落盘（跨互换重建/重启保持同一位置） */
    private void saveCompareWindowPosition() {
        if (comicStorage == null || compareWindow == null) return;
        if (!(compareWindow.getParent() instanceof View)) return;
        View parent = (View) compareWindow.getParent();
        int parentW = parent.getWidth();
        int parentH = parent.getHeight();
        int w = compareWindow.getWidth();
        int h = compareWindow.getHeight();
        if (parentW <= 0 || parentH <= 0 || w <= 0 || h <= 0) return;
        float absLeft = compareWindow.getLeft() + compareWindow.getTranslationX();
        float absTop = compareWindow.getTop() + compareWindow.getTranslationY();
        float nx = (absLeft + w / 2f) / parentW;
        float ny = (absTop + h / 2f) / parentH;
        comicStorage.saveCompareWindowPosition(nx, ny);
    }

    /** 按归一化中心点把对比悬浮窗贴到主容器内的对应位置（尺寸未就绪时直接返回，等 layout 回调再贴） */
    private void applyCompareWindowNormalizedCenter(float nx, float ny) {
        if (compareWindow == null || !(compareWindow.getParent() instanceof View)) return;
        View parent = (View) compareWindow.getParent();
        int parentW = parent.getWidth();
        int parentH = parent.getHeight();
        int w = compareWindow.getWidth();
        int h = compareWindow.getHeight();
        if (parentW <= 0 || parentH <= 0 || w <= 0 || h <= 0) return;
        float maxLeft = Math.max(0, parentW - w);
        float maxTop = Math.max(0, parentH - h);
        float absLeft = nx * parentW - w / 2f;
        float absTop = ny * parentH - h / 2f;
        absLeft = Math.max(0f, Math.min(absLeft, maxLeft));
        absTop = Math.max(0f, Math.min(absTop, maxTop));
        compareWindow.setTranslationX(absLeft - compareWindow.getLeft());
        compareWindow.setTranslationY(absTop - compareWindow.getTop());
    }

    /**
     * 恢复已保存的对比悬浮窗位置：注册常驻 layout 监听（只注册一次）+ 立即尝试贴位。
     * <p>互换（startActivity 重建 ReaderActivity）/ 旋转 / 隐藏后再显示，都会按保存的归一化中心
     * 重新贴到同一屏幕位置，不再回到默认右上角。</p>
     */
    private void restoreCompareWindowPosition() {
        if (comicStorage == null || compareWindow == null) return;
        if (!comicStorage.hasCompareWindowPosition()) return;
        // 已有保存位置：不再让默认顶边距校正覆盖用户位置
        compareWindowDragged = true;
        ensureComparePositionLayoutListener();
        applyCompareWindowNormalizedCenter(comicStorage.getCompareWindowPosX(), comicStorage.getCompareWindowPosY());
    }

    /**
     * 注册常驻 layout 监听（只注册一次）：窗口每次 layout（尺寸变化 / 旋转 / 互换重建）后，
     * 若已有保存中心且用户调整过位置，就按归一化中心把窗口贴回同一屏幕位置。
     * <p>拖拽缩放进行中（{@link #compareResizeInProgress}）时跳过：那段时间窗口位置由手势逐帧控制，
     * 否则 MOVE 里每次 setLayoutParams 触发的 layout 都会把窗口按旧中心拽回去。</p>
     */
    private void ensureComparePositionLayoutListener() {
        if (compareWindow == null) return;
        if (comparePositionLayoutListener != null) return;
        comparePositionLayoutListener = (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (compareWindow == null || comicStorage == null) return;
            if (compareResizeInProgress) return;
            if (!compareWindowDragged || !comicStorage.hasCompareWindowPosition()) return;
            applyCompareWindowNormalizedCenter(comicStorage.getCompareWindowPosX(), comicStorage.getCompareWindowPosY());
        };
        compareWindow.addOnLayoutChangeListener(comparePositionLayoutListener);
    }

    /** 绑定页码行「显示/隐藏对比窗」按钮（顶部/底部各一个）：单击立即切换对比窗显示/隐藏 */
    private void setupCompareToggleButtons() {
        if (compareToggleButton != null) {
            compareToggleButton.setOnClickListener(v -> toggleCompareWindowVisibility());
        }
        if (compareToggleButtonBottom != null) {
            compareToggleButtonBottom.setOnClickListener(v -> toggleCompareWindowVisibility());
        }
        updateCompareToggleAppearance();
    }

    /**
     * 把当前宽高比例（各自 1f~2f）应用到对比悬浮窗：只改 layout_width / layout_height。
     * <p>基准 88×118dp（1 倍），宽最多 176dp、高最多 236dp，宽高各自独立（不强制等比）。
     * 原地改 LayoutParams 的 width/height 再 setLayoutParams：RelativeLayout 的规则与 margin 全部保留。
     * 内部缩略图是 match_parent + fitCenter 自动适配；空态图标与关闭按钮保持固定 dp 不缩放。</p>
     */
    private void applyCompareWindowSize() {
        if (compareWindow == null) return;
        float density = getResources().getDisplayMetrics().density;
        int width = Math.round(COMPARE_WINDOW_BASE_WIDTH_DP * density
                * clampCompareWindowScale(compareWindowScaleX));
        // ★总高 = 缩略图区（118dp × 高度比例）+ 顶部状态栏（对比态才占 28dp）：
        //   状态栏出现/收起都要重算一次，缩略图区高由 LinearLayout 的 weight 吃掉剩下的份额
        int height = Math.round(COMPARE_WINDOW_BASE_HEIGHT_DP * density
                * clampCompareWindowScale(compareWindowScaleY)) + compareStatusBarHeightPx();
        ViewGroup.LayoutParams lp = compareWindow.getLayoutParams();
        if (lp == null) return;
        if (lp.width == width && lp.height == height) return;
        lp.width = width;
        lp.height = height;
        compareWindow.setLayoutParams(lp);
    }

    /**
     * 对比悬浮窗顶部状态栏当前占用的高度（px）：空态收起为 0，对比态为 28dp。
     * <p>★未布局时 {@code getHeight()} 还是 0，按 28dp 兜底，否则窗口高度会算少一格。</p>
     */
    private int compareStatusBarHeightPx() {
        if (compareStatusBar == null || compareStatusBar.getVisibility() != View.VISIBLE) return 0;
        int h = compareStatusBar.getHeight();
        return (h > 0) ? h : compareDpToPx(28);
    }

    /**
     * 悬浮窗顶部状态栏显隐：只有对比态（已选对比漫画）才显示，空态（只有图标）不显示。
     * <p>状态栏显隐会改变悬浮窗总高，所以跟着重算一次窗口尺寸（缩略图区高度保持不变）。</p>
     */
    private void updateCompareStatusBarVisibility() {
        if (compareStatusBar == null) return;
        boolean show = compareComicPath != null && !compareComicPath.isEmpty();
        int v = show ? View.VISIBLE : View.GONE;
        if (compareStatusBar.getVisibility() == v) return;
        compareStatusBar.setVisibility(v);
        applyCompareWindowSize();
    }

    /**
     * 顶栏「全屏」按钮样式：与设置弹框「确定」按钮同款蓝底 + 白字 + 圆角 11dp（按钮高 22dp 取一半）+ 加粗。
     * <p>★每次 setBackground 后都要重设 padding / gravity：Drawable 背景会把 View 的内边距重置成
     * 它自己的 padding，不重设按钮就会被文字撑得忽宽忽窄（与 applySyncControlButtonStyle 同一个坑）。</p>
     */
    private void applyCompareFullscreenButtonStyle() {
        if (compareFullscreenButton == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(compareDpToPx(11));
        bg.setColor(syncBtnBlue());
        compareFullscreenButton.setBackground(bg);
        compareFullscreenButton.setTextColor(Color.WHITE);
        compareFullscreenButton.setTypeface(null, Typeface.BOLD);
        compareFullscreenButton.setPadding(compareDpToPx(10), 0, compareDpToPx(10), 0);
        compareFullscreenButton.setGravity(Gravity.CENTER);
    }

    /** 缩放比例兜底：夹在 1 倍 ~ 2 倍之间（NaN / 非正数按 1 倍处理） */
    private float clampCompareWindowScale(float scale) {
        if (Float.isNaN(scale) || scale <= 0f) return COMPARE_WINDOW_MIN_SCALE;
        return Math.max(COMPARE_WINDOW_MIN_SCALE, Math.min(COMPARE_WINDOW_MAX_SCALE, scale));
    }

    /** 点击按钮：仅收起/恢复对比悬浮窗显示，不改变空态/对比态与对比对象 */
    private void toggleCompareWindowVisibility() {
        if (comic == null || comic.isEbook() || compareWindow == null) return;
        compareWindowHidden = !compareWindowHidden;
        applyCompareWindowVisibility();
        updateCompareToggleAppearance();
    }

    /** 对比窗是否该显示（电子书/无窗口恒隐藏；用户手动收起时也不显示） */
    private void applyCompareWindowVisibility() {
        if (compareWindow == null) return;
        // 同步比较中：分屏已同时显示两本漫画，悬浮窗必须让位（否则会压在分屏上）；
        // 旋转恢复同步态的过程中（restoringSyncCompare）也先不显示，避免首帧闪一下
        boolean show = comic != null && !comic.isEbook() && !compareWindowHidden
                && !syncCompareEnabled && !restoringSyncCompare;
        compareWindow.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    /** 按钮半透明表示对比窗当前被隐藏，不透明表示显示中 */
    private void updateCompareToggleAppearance() {
        float alpha = compareWindowHidden ? 0.45f : 1f;
        if (compareToggleButton != null) compareToggleButton.setAlpha(alpha);
        if (compareToggleButtonBottom != null) compareToggleButtonBottom.setAlpha(alpha);
    }

    /**
     * 对比悬浮窗的触摸处理：窗口拖动 + 边框拖拽缩放 + 点击，合并到同一个 OnTouchListener。
     *
     * <p>按下时按事件在窗口内的本地坐标判定落点：距任一条边 ≤ {@link #COMPARE_RESIZE_BORDER_DP} dp
     * 算「边框」，其余算「窗体」。</p>
     * <ul>
     *   <li><b>边框</b>：进入缩放模式（DOWN 就消费，不触发点击、也不拖动窗口）。左/右边只改宽、
     *       上/下边只改高，四角同时命中两条边所以宽高一起变；位移超过阈值才真的改尺寸。
     *       宽 clamp 在 [88dp, 176dp]、高 clamp 在 [118dp, 236dp]（宽高各自 1×~2×，不强制等比）；
     *       位置优先固定对边，拖动的边顶到容器边时改为整体平移窗口继续放大。
     *       轻点边框不移动则不改尺寸、不落盘，抬手等同轻点窗口（空态选漫画 / 对比态互换）。</li>
     *   <li><b>窗体</b>：保持原行为 —— 按下不消费（点击照常生效），位移超过阈值才算拖动窗口，
     *       抬手落盘归一化中心。窗口限制在主容器范围内。</li>
     * </ul>
     */
    private void setupCompareWindowDrag() {
        if (compareWindow == null) return;
        final View window = compareWindow;
        window.setOnTouchListener(new View.OnTouchListener() {
            /** 窗体拖动：按下时的原始坐标与起始 translation。 */
            private float downRawX;
            private float downRawY;
            private float startTransX;
            private float startTransY;
            private boolean dragging;

            /** 边框缩放：是否处于缩放模式、按下命中的四条边、是否真的拖动过。 */
            private boolean resizing;
            private boolean resizeLeft;
            private boolean resizeRight;
            private boolean resizeTop;
            private boolean resizeBottom;
            private boolean resizeMoved;
            private float resizeDownRawX;
            private float resizeDownRawY;
            /** 按下时的几何基准（父容器坐标系 / px）。 */
            private float startAbsLeft;
            private float startAbsTop;
            private int startW;
            private int startH;
            private int startLayoutLeft;
            private int startLayoutTop;
            private int parentW;
            private int parentH;
            /** 本次缩放手势最终应用的宽高与视觉左上角（抬手时据此落盘尺寸比例与中心）。 */
            private int appliedW;
            private int appliedH;
            private float appliedAbsLeft;
            private float appliedAbsTop;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startTransX = v.getTranslationX();
                        startTransY = v.getTranslationY();
                        dragging = false;
                        if (beginResizeIfOnBorder(v, event)) {
                            return true; // 边框按下：消费，不走点击、也不拖动窗口
                        }
                        return false; // 窗体按下：不消费，View 自己的点击照常生效
                    }
                    case MotionEvent.ACTION_MOVE: {
                        if (resizing) {
                            handleResizeMove(v, event);
                            return true; // 缩放中消费
                        }
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (!dragging && (Math.abs(dx) > compareDragSlop || Math.abs(dy) > compareDragSlop)) {
                            dragging = true;
                        }
                        if (dragging) {
                            moveCompareWindowTo(v, startTransX + dx, startTransY + dy);
                            return true; // 拖动中消费，抬手不会误触点击
                        }
                        return false;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        if (resizing) {
                            boolean isUp = event.getActionMasked() == MotionEvent.ACTION_UP;
                            finishResize();
                            // 轻点边框但没拖动：等同轻点窗口（空态选漫画 / 对比态互换），
                            // 消除 16dp 边框带的「点了没反应」死区；手势被取消或真的拖过都不触发
                            if (isUp && !resizeMoved) {
                                v.performClick();
                            }
                            return true;
                        }
                        boolean wasDragging = dragging;
                        dragging = false;
                        if (wasDragging) {
                            compareWindowDragged = true; // 拖过之后保留用户位置，不再被顶栏边距校正覆盖
                            saveCompareWindowPosition(); // 落盘归一化中心：互换重建/重启后仍恢复到此位置
                        }
                        return wasDragging;
                    }
                    default:
                        return dragging || resizing;
                }
            }

            /**
             * 按下若落在边框（距任一条边 ≤ 16dp）：记录基准并进入缩放模式返回 true；否则返回 false。
             */
            private boolean beginResizeIfOnBorder(View v, MotionEvent event) {
                resizing = false;
                resizeMoved = false;
                if (!(v.getParent() instanceof View)) return false;
                int w = v.getWidth();
                int h = v.getHeight();
                if (w <= 0 || h <= 0) return false;
                float border = COMPARE_RESIZE_BORDER_DP * getResources().getDisplayMetrics().density;
                boolean left = event.getX() <= border;
                boolean right = event.getX() >= w - border;
                boolean top = event.getY() <= border;
                boolean bottom = event.getY() >= h - border;
                if (!left && !right && !top && !bottom) return false;
                View parent = (View) v.getParent();
                parentW = parent.getWidth();
                parentH = parent.getHeight();
                if (parentW <= 0 || parentH <= 0) return false;
                resizeLeft = left;
                resizeRight = right;
                resizeTop = top;
                resizeBottom = bottom;
                resizeDownRawX = event.getRawX();
                resizeDownRawY = event.getRawY();
                startW = w;
                startH = h;
                startLayoutLeft = v.getLeft();
                startLayoutTop = v.getTop();
                startAbsLeft = startLayoutLeft + v.getTranslationX();
                startAbsTop = startLayoutTop + v.getTranslationY();
                appliedW = startW;
                appliedH = startH;
                appliedAbsLeft = startAbsLeft;
                appliedAbsTop = startAbsTop;
                resizing = true;
                compareResizeInProgress = true; // 缩放期间位置由手势控制：常驻 layout 监听别用旧中心拽回去
                return true;
            }

            /**
             * 边框拖动：按命中的边改宽/改高，尺寸夹在 1×~2× 基准之间。
             * <p>位置策略：优先固定对边（拖右边固定左边、拖左边固定右边，上下同理）；当拖动的边顶到
             * 容器边时改成「整体平移窗口让那条边贴住容器边」，窗口得以继续放大 —— 否则默认贴右
             * （marginEnd 10dp）时拖右边框最多只能放大 10dp，看着像拖不动。</p>
             * <p>布局是 alignParentEnd（右边固定）：变宽只会带动布局 left 左移，而 setLayoutParams 后
             * 本次 layout 还没发生、{@code getLeft()} 仍是旧值，所以用「旧 left - 增宽量」预估新布局 left，
             * 再补 translation，避免窗口先跳一下。</p>
             */
            private void handleResizeMove(View v, MotionEvent event) {
                if (parentW <= 0 || parentH <= 0) return;
                float dx = event.getRawX() - resizeDownRawX;
                float dy = event.getRawY() - resizeDownRawY;
                if (!resizeMoved && Math.abs(dx) <= compareDragSlop && Math.abs(dy) <= compareDragSlop) {
                    return; // 还没超过阈值：先不动，避免手抖改尺寸
                }
                resizeMoved = true;
                float density = getResources().getDisplayMetrics().density;
                float baseWpx = COMPARE_WINDOW_BASE_WIDTH_DP * density;
                float baseHpx = COMPARE_WINDOW_BASE_HEIGHT_DP * density;
                if (baseWpx <= 0f || baseHpx <= 0f) return;
                float minW = baseWpx * COMPARE_WINDOW_MIN_SCALE;
                float maxW = baseWpx * COMPARE_WINDOW_MAX_SCALE;
                // ★纵向基准要加上顶栏状态栏占的高度：窗口总高 = 缩略图区 + 顶栏，
                //   不加就会在缩放时把顶栏那 28dp 算成缩略图的一部分，越缩越扁
                float barPx = compareStatusBarHeightPx();
                float minH = baseHpx * COMPARE_WINDOW_MIN_SCALE + barPx;
                float maxH = baseHpx * COMPARE_WINDOW_MAX_SCALE + barPx;

                // 横向：先按位移算目标宽度（夹在 1×~2×），再定左边位置。
                // 优先固定对边；拖动的边顶到容器边时整体平移窗口让该边贴住容器边、窗口继续变大。
                int newW = startW;
                float newLeft = startAbsLeft;
                if (resizeRight) {
                    newW = Math.max(1, Math.round(clampRange(startW + dx, minW, maxW)));
                    newLeft = startAbsLeft; // 左边缘起点不变
                    // 右边超出容器右缘：整体左移让右边贴住容器右缘，窗口继续放大
                    if (newLeft + newW > parentW) newLeft = parentW - newW;
                    newLeft = Math.max(0f, Math.min(newLeft, Math.max(0f, parentW - newW)));
                } else if (resizeLeft) {
                    newW = Math.max(1, Math.round(clampRange(startW - dx, minW, maxW)));
                    newLeft = startAbsLeft + startW - newW; // 右边缘保持不动
                    // 左边超出容器左缘：整体右移让左边贴 0，窗口继续放大
                    if (newLeft < 0f) newLeft = 0f;
                    if (newLeft + newW > parentW) newLeft = Math.max(0f, parentW - newW);
                }

                // 纵向：同理（上/下边）
                int newH = startH;
                float newTop = startAbsTop;
                if (resizeBottom) {
                    newH = Math.max(1, Math.round(clampRange(startH + dy, minH, maxH)));
                    newTop = startAbsTop; // 上边缘起点不变
                    // 下边超出容器底缘：整体上移让下边贴住容器底缘，窗口继续变高
                    if (newTop + newH > parentH) newTop = parentH - newH;
                    newTop = Math.max(0f, Math.min(newTop, Math.max(0f, parentH - newH)));
                } else if (resizeTop) {
                    newH = Math.max(1, Math.round(clampRange(startH - dy, minH, maxH)));
                    newTop = startAbsTop + startH - newH; // 下边缘保持不动
                    // 上边超出容器顶缘：整体下移让上边贴 0，窗口继续变高
                    if (newTop < 0f) newTop = 0f;
                    if (newTop + newH > parentH) newTop = Math.max(0f, parentH - newH);
                }

                ViewGroup.LayoutParams lp = v.getLayoutParams();
                if (lp != null && (lp.width != newW || lp.height != newH)) {
                    lp.width = newW;
                    lp.height = newH;
                    v.setLayoutParams(lp);
                }
                // 布局 top 不变（topMargin 不变），只有布局 left 会因 alignParentEnd 随宽度变化左移
                int newLayoutLeft = startLayoutLeft - (newW - startW);
                v.setTranslationX(newLeft - newLayoutLeft);
                v.setTranslationY(newTop - startLayoutTop);
                appliedW = newW;
                appliedH = newH;
                appliedAbsLeft = newLeft;
                appliedAbsTop = newTop;
            }

            /** 抬手/取消：真的拖动过才落盘（宽高比例 + 归一化中心）；轻点边框这里不改尺寸、不落盘（抬手由 onTouch 触发 performClick 当作轻点窗口） */
            private void finishResize() {
                resizing = false;
                compareResizeInProgress = false;
                if (!resizeMoved) return;
                float density = getResources().getDisplayMetrics().density;
                float baseWpx = COMPARE_WINDOW_BASE_WIDTH_DP * density;
                float baseHpx = COMPARE_WINDOW_BASE_HEIGHT_DP * density;
                if (baseWpx <= 0f || baseHpx <= 0f) return;
                // 用最终宽高反算比例（各自夹 1f~2f）：重启/互换重建后按同一比例还原，取整误差 ≤1px
                // ★纵向先扣掉顶栏状态栏占的高度：比例只描述缩略图区（基准 118dp）
                compareWindowScaleX = clampCompareWindowScale(appliedW / baseWpx);
                compareWindowScaleY = clampCompareWindowScale(
                        (appliedH - compareStatusBarHeightPx()) / baseHpx);
                if (comicStorage != null) {
                    // 只在抬手时落盘：拖动过程零 SharedPreferences 写入
                    comicStorage.saveCompareWindowScale(compareWindowScaleX, compareWindowScaleY);
                    if (parentW > 0 && parentH > 0) {
                        float nx = (appliedAbsLeft + appliedW / 2f) / parentW;
                        float ny = (appliedAbsTop + appliedH / 2f) / parentH;
                        comicStorage.saveCompareWindowPosition(nx, ny);
                    }
                }
                // 用户明确调整过位置/大小：之后不再让默认 topMargin 校正覆盖
                compareWindowDragged = true;
                // 只注册常驻 layout 监听（此刻不立即 restore：本次 layout 还没发生，用旧宽高会算错位），
                // 等 layout 跑完后监听里按新尺寸 + 保存的归一化中心重贴
                ensureComparePositionLayoutListener();
            }

            /** 夹取 [lo, hi]（hi < lo 时以 lo 为准），供边框拖拽的边界计算用 */
            private float clampRange(float value, float lo, float hi) {
                float upper = Math.max(lo, hi);
                return Math.max(lo, Math.min(value, upper));
            }
        });
    }

    /** 把对比窗平移到指定 translation 位置（换算为主容器内绝对坐标并夹在边界内） */
    private void moveCompareWindowTo(View window, float desiredTransX, float desiredTransY) {
        if (window == null || !(window.getParent() instanceof View)) return;
        View parent = (View) window.getParent();
        int parentW = parent.getWidth();
        int parentH = parent.getHeight();
        if (parentW <= 0 || parentH <= 0 || window.getWidth() <= 0 || window.getHeight() <= 0) return;
        float maxLeft = Math.max(0, parentW - window.getWidth());
        float maxTop = Math.max(0, parentH - window.getHeight());
        float absLeft = Math.max(0f, Math.min(window.getLeft() + desiredTransX, maxLeft));
        float absTop = Math.max(0f, Math.min(window.getTop() + desiredTransY, maxTop));
        window.setTranslationX(absLeft - window.getLeft());
        window.setTranslationY(absTop - window.getTop());
    }

    /**
     * 后台准备对比漫画的当前页缩略图，完成后回主线程更新。
     *
     * <p>为什么必须放后台：{@code createComicFromPath} / {@code getImagePaths()} 会扫描目录或读
     * 图片列表缓存（文件 I/O），PDF 还要整页渲染——放在主线程会在点击瞬间掉帧甚至卡死。</p>
     *
     * @param path       对比漫画路径
     * @param generation 本次加载令牌；期间若切换/关闭/销毁则丢弃结果
     */
    private void loadCompareThumbnail(final String path, final int generation) {
        if (compareExecutor == null) {
            return;
        }
        try {
            compareExecutor.execute(() -> {
                Comic loaded = null;
                String imagePath = null;
                Bitmap pdfBitmap = null;
                try {
                    loaded = comicStorage.createComicFromPath(path, getApplicationContext());
                    if (loaded != null) {
                        // 对比漫画的「当前页」= 它自己的续读进度，裁剪到有效范围
                        int page = comicStorage.loadReadingProgress(path);
                        if (page <= 0 && loaded.getLastReadPage() > 0) {
                            page = loaded.getLastReadPage();
                        }
                        List<String> paths = loaded.getImagePaths();
                        if (paths != null && !paths.isEmpty()) {
                            if (loaded.isPdf()) {
                                // PDF：imagePaths 的第 0 项就是 PDF 文件本身
                                pdfBitmap = renderPdfThumbnail(paths.get(0), page);
                            } else {
                                int index = Math.max(0, Math.min(page, paths.size() - 1));
                                imagePath = paths.get(index);
                            }
                        }
                    }
                } catch (Exception e) {
                    Log.e(TAG, "ReaderActivity: 准备对比漫画缩略图失败 - 路径: " + path, e);
                }
                final Comic resultComic = loaded;
                final String resultImagePath = imagePath;
                final Bitmap resultBitmap = pdfBitmap;
                runOnUiThread(() -> onCompareThumbnailReady(path, generation, resultComic,
                        resultImagePath, resultBitmap));
            });
        } catch (Exception e) {
            // 线程池已关闭（Activity 正在销毁）：忽略即可
            Log.e(TAG, "ReaderActivity: 提交对比缩略图任务失败", e);
        }
    }

    /**
     * 缩略图准备完成（主线程）：校验令牌/路径未变后更新悬浮窗。
     * 失败或取不到页面时保持窗口 + 空态图标占位，不崩也不显示半张图。
     */
    private void onCompareThumbnailReady(String path, int generation, Comic loaded,
                                         String imagePath, Bitmap pdfBitmap) {
        if (!isCompareThumbnailStillValid(path, generation)) return;
        syncCompareLoadPending = false;
        compareComic = loaded;
        // 对比漫画对象就绪：同步比较下立刻把它的当前页装进分屏。
        // ★loaded == null（路径失效 / 解析失败）时绝不能再来一次 updateSyncComparePages：
        //   那里看到 compareComic == null 又会去 loadCompareThumbnail，失败→回调→再加载，死循环。
        if (loaded != null && syncCompareEnabled) {
            updateSyncComparePages();
            // 对比漫画对象就绪：页码标签里那一侧从「--」变成真实页码
            updateSyncPageLabels();
        }
        updateSyncControlsVisibility();
        if (compareWindowImage == null) return;
        if (pdfBitmap != null) {
            compareWindowImage.setImageBitmap(pdfBitmap);
            compareWindowImage.setVisibility(View.VISIBLE);
            if (compareWindowEmptyIcon != null) {
                compareWindowEmptyIcon.setVisibility(View.GONE);
            }
            return;
        }
        if (imagePath == null || imagePath.isEmpty()) {
            Log.i(TAG, "ReaderActivity: 对比漫画没有可显示的页面 - 路径: " + path);
            return;
        }
        Glide.with(this)
                .load(imagePath)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .override(COMPARE_THUMB_WIDTH, COMPARE_THUMB_HEIGHT)
                .fitCenter()
                .listener(new com.bumptech.glide.request.RequestListener<Drawable>() {
                    @Override
                    public boolean onLoadFailed(
                            com.bumptech.glide.load.engine.GlideException e, Object model,
                            com.bumptech.glide.request.target.Target<Drawable> target,
                            boolean isFirstResource) {
                        // 已退出对比态 / 已换对比对象 / 已销毁：什么都不改，别把空态又翻成缩略图态。
                        // ★return true = 已消费，Glide 不再更新 Target（false 会让它继续 setImageDrawable）
                        if (!isCompareThumbnailStillValid(path, generation)) return true;
                        // 加载失败：不显示半张图，退回空态图标占位
                        if (compareWindowImage != null) {
                            compareWindowImage.setVisibility(View.GONE);
                        }
                        if (compareWindowEmptyIcon != null) {
                            compareWindowEmptyIcon.setVisibility(View.VISIBLE);
                        }
                        return false;
                    }

                    @Override
                    public boolean onResourceReady(Drawable resource, Object model,
                                                   com.bumptech.glide.request.target.Target<Drawable> target,
                                                   com.bumptech.glide.load.DataSource dataSource,
                                                   boolean isFirstResource) {
                        // 同 onLoadFailed：令牌/路径对不上就丢弃（return true = 已消费，不再更新 Target），
                        // 避免过期回调把旧图写进新状态
                        if (!isCompareThumbnailStillValid(path, generation)) return true;
                        if (compareWindowImage != null) {
                            compareWindowImage.setVisibility(View.VISIBLE);
                        }
                        if (compareWindowEmptyIcon != null) {
                            compareWindowEmptyIcon.setVisibility(View.GONE);
                        }
                        return false;
                    }
                })
                .into(compareWindowImage);
    }

    /**
     * 主画面 ↔ 对比悬浮窗互换：以「对比漫画」为新主画面重建本 Activity，
     * 原主画面通过 {@link #EXTRA_COMPARE_PATH} 变成新悬浮窗里的对比漫画。
     *
     * <p>互换前先把当前主漫画的进度落盘（含「已读完 = totalPages-1」口径），
     * 这样新悬浮窗显示的缩略图正好是「刚才看着的那一页」。</p>
     */
    private void swapMainAndCompare() {
        if (comic == null) return;
        final String newMainPath = compareComicPath;
        final String oldMainPath = comic.getPath();
        if (newMainPath == null || newMainPath.isEmpty()) return;
        if (oldMainPath == null || oldMainPath.isEmpty() || oldMainPath.equals(newMainPath)) {
            showCompareEmptyState();
            return;
        }
        // 1) 保存当前主漫画进度（走 progressToPersist，避免末页 100% 口径丢失）
        try {
            comicStorage.saveReadingProgress(oldMainPath, progressToPersist());
            comicStorage.saveLastReadTime(oldMainPath, System.currentTimeMillis());
        } catch (Exception e) {
            Log.e(TAG, "ReaderActivity: 互换前保存阅读进度失败 - 路径: " + oldMainPath, e);
        }
        // 2) 以对比漫画为新主画面重建阅读器；原主漫画作为新对比窗
        Intent intent = new Intent(this, ReaderActivity.class);
        intent.putExtra(EXTRA_COMIC_PATH, newMainPath);
        intent.putExtra(EXTRA_COMPARE_PATH, oldMainPath);
        // 新主画面所属书架：优先用已加载好的对比漫画对象；若缩略图还在后台准备
        // （compareComic 尚未回填），只读一次元数据兜底，保证返回书架时还能定位到它
        Comic newMain = compareComic;
        if (newMain == null) {
            try {
                newMain = comicStorage.createComicFromPath(newMainPath, this);
            } catch (Exception e) {
                Log.e(TAG, "ReaderActivity: 读取新主画面元数据失败 - 路径: " + newMainPath, e);
            }
        }
        String newShelfId = (newMain != null) ? newMain.getShelfId() : null;
        if (newShelfId != null) {
            intent.putExtra(EXTRA_SOURCE_SHELF_ID, newShelfId);
        }
        // 不带 EXTRA_START_PAGE：新主画面走自己的续读进度。
        // 仅当对比对象也在原「同书架排序列表」里时，才把这份 sibling 列表透传过去，
        // 否则新主画面末页的「打开下一章」提示会丢（跨书架场景不处理）
        if (siblingComicPaths != null && siblingComicPaths.contains(newMainPath)) {
            intent.putStringArrayListExtra(EXTRA_SIBLING_COMIC_PATHS, siblingComicPaths);
        }
        startActivity(intent);
        finish();
        overridePendingTransition(0, 0);
    }

    /**
     * 触摸点是否落在对比悬浮窗内（用于 dispatchTouchEvent 的最优先拦截）。
     *
     * <p>这里用 {@code getLocationInWindow} 而不是 {@link #isPointInView}：{@code dispatchTouchEvent}
     * 拿到的坐标本身就是本 Activity 窗口坐标系，两者同基准可直接比较；同时避免
     * {@code isPointInView} 每个 MOVE 都打一条日志。</p>
     */
    private boolean isTouchInCompareWindow(float x, float y) {
        final View window = compareWindow;
        if (window == null || window.getVisibility() != View.VISIBLE) return false;
        if (window.getWidth() <= 0 || window.getHeight() <= 0) return false;
        int[] location = new int[2];
        window.getLocationInWindow(location);
        return x >= location[0] && x <= location[0] + window.getWidth()
                && y >= location[1] && y <= location[1] + window.getHeight();
    }

    /**
     * 用 {@link PdfRenderer} 把 PDF 指定页渲染成缩略位图（白纸底色）。
     *
     * @param pdfPath   PDF 文件路径
     * @param pageIndex 目标页（0-based，越界自动裁剪）
     * @return 缩略位图；文件不存在 / 渲染失败返回 null（调用方保持空态图标占位）
     */
    private Bitmap renderPdfThumbnail(String pdfPath, int pageIndex) {
        ParcelFileDescriptor descriptor = null;
        PdfRenderer renderer = null;
        PdfRenderer.Page page = null;
        try {
            File file = new File(pdfPath);
            if (!file.isFile()) return null;
            descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(descriptor);
            int pageCount = renderer.getPageCount();
            if (pageCount <= 0) return null;
            int index = Math.max(0, Math.min(pageIndex, pageCount - 1));
            page = renderer.openPage(index);
            if (page.getWidth() <= 0) return null;
            int width = COMPARE_THUMB_WIDTH;
            int height = (int) Math.ceil(page.getHeight() * (width / (float) page.getWidth()));
            if (height <= 0) height = 1;
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            // PDF 是白纸：先擦成白色，避免透明像素在深色悬浮窗上变成黑底
            bitmap.eraseColor(Color.WHITE);
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bitmap;
        } catch (Exception e) {
            Log.e(TAG, "ReaderActivity: 渲染对比 PDF 缩略图失败 - 路径: " + pdfPath, e);
            return null;
        } finally {
            if (page != null) {
                try {
                    page.close();
                } catch (Exception e) {
                    Log.e(TAG, "ReaderActivity: 关闭对比 PDF 页面失败", e);
                }
            }
            if (renderer != null) {
                try {
                    renderer.close();
                } catch (Exception e) {
                    Log.e(TAG, "ReaderActivity: 关闭对比 PDF 渲染器失败", e);
                }
            }
            if (descriptor != null) {
                try {
                    descriptor.close();
                } catch (Exception e) {
                    Log.e(TAG, "ReaderActivity: 关闭对比 PDF 文件描述符失败", e);
                }
            }
        }
    }

    // ==================== 同步比较（分屏同时看原漫画与对比漫画） ====================

    /**
     * 绑定同步比较的视图事件与覆盖层布局监听（findViewById 之后调用一次）。
     *
     * <p>分割线不设 OnTouchListener：拖动 / 轻点互换统一由 {@link #dispatchTouchEvent} 处理，
     * 这样「按下即定死整段手势」的判断与悬浮窗、九宫格翻页等既有逻辑同处一地，不会互相抢事件。</p>
     */
    private void setupSyncCompareUi() {
        if (syncCompareOverlay != null) {
            syncOverlayLayoutListener = new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    int w = right - left;
                    int h = bottom - top;
                    if (w <= 0 || h <= 0) return;
                    boolean sizeChanged = (w != syncOverlayW || h != syncOverlayH);
                    syncOverlayW = w;
                    syncOverlayH = h;
                    // 只有尺寸真变了才重排（避免布局回调里自增改动引起反复 layout）
                    if (syncCompareEnabled && sizeChanged) {
                        applySyncCompareLayout();
                    }
                }
            };
            syncCompareOverlay.addOnLayoutChangeListener(syncOverlayLayoutListener);
        }
        // 面板自身的尺寸监听：applySyncCompareLayout() 里 setLayoutParams 之后，panel 的
        // getWidth()/getHeight() 还是旧值（首次为 0），「按宽度」的图高必须等真正 layout 完
        // 再算一次，否则首帧/拖动分割线的每一帧都会用上一帧的宽度算错高度。
        if (syncCompareOriginalPanel != null) {
            syncOriginalPanelLayoutListener = new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    onSyncPanelBoundsChanged(syncCompareOriginalPanel,
                            syncCompareOriginalImage, right - left, bottom - top,
                            oldRight - oldLeft, oldBottom - oldTop);
                }
            };
            syncCompareOriginalPanel.addOnLayoutChangeListener(syncOriginalPanelLayoutListener);
        }
        if (syncCompareComparePanel != null) {
            syncComparePanelLayoutListener = new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    onSyncPanelBoundsChanged(syncCompareComparePanel,
                            syncCompareCompareImage, right - left, bottom - top,
                            oldRight - oldLeft, oldBottom - oldTop);
                }
            };
            syncCompareComparePanel.addOnLayoutChangeListener(syncComparePanelLayoutListener);
        }
        if (syncCompareToggleButton != null) {
            syncCompareToggleButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // 控制条只在分屏中显示（updateSyncControlsVisibility）、文案恒为「退出全屏」，
                    // 所以这里只可能是退出；要再进分屏走悬浮窗顶栏的「全屏」
                    exitSyncCompare();
                }
            });
        }
        if (syncFitModeButton != null) {
            syncFitModeButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // 单键来回切：按长度适配 <-> 按宽度适配（文案/底色由 applySyncControlsStyle 刷新）
                    setSyncFitMode(syncFitMode == 1 ? 0 : 1);
                }
            });
        }
        // 控制条尺寸一变（刚显示 / 文案从「按长度适配」换成「按宽度适配」）就重新贴回分割线中点，
        // 并重排分割线两段线的让位空隙。★只在宽高真的变化时才动：位置变化引出的下一轮布局
        //   尺寸不变 → 直接 return，不会自我循环。
        if (syncCompareControls != null) {
            syncControlsLayoutListener = new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    int w = right - left;
                    int h = bottom - top;
                    if (w <= 0 || h <= 0) return;
                    if (w == oldRight - oldLeft && h == oldBottom - oldTop) return;
                    if (!syncCompareEnabled) return;
                    updateSyncControlsPosition();
                    layoutSyncDividerLines();
                }
            };
            syncCompareControls.addOnLayoutChangeListener(syncControlsLayoutListener);
        }
        // 面板 PhotoView 显式开启缩放（默认即 true）：双指捏合 / 双击 / 放大后拖动都由 PhotoView 自己处理
        if (syncCompareOriginalImage != null) syncCompareOriginalImage.setZoomable(true);
        if (syncCompareCompareImage != null) syncCompareCompareImage.setZoomable(true);
        // 双击口径与主阅读器一致：缩小态双击复原到基准大小；否则 ×2 放大并夹在上限内
        applySyncPhotoDoubleTapListener(syncCompareOriginalImage);
        applySyncPhotoDoubleTapListener(syncCompareCompareImage);
        applySyncControlsStyle();
        applySyncDividerStyle();
        applySyncPageLabelStyle();
    }

    /** 分割比例兜底：夹在 0.2f ~ 0.8f（NaN 按 0.5 处理）。 */
    private float clampSyncSplitRatio(float ratio) {
        if (Float.isNaN(ratio)) return 0.5f;
        return Math.max(0.2f, Math.min(0.8f, ratio));
    }

    /**
     * 把控制条贴到屏幕中央分割线的中点：竖屏=水平居中、垂直居中于水平分割线；
     * 横屏=垂直居中、水平居中于垂直分割线。
     *
     * <p>★控制条宽高由文字决定，刚显示 / 旋转 / 文案变化的那一帧还没测量到（getWidth()<=0）：
     * 这里量不到就直接返回，不去 post 追下一帧（post 常常跑在 layout 之前，链式排队会空转几百次）。
     * 真正兜底的是 setupSyncCompareUi() 里注册的布局监听（syncControlsLayoutListener）——
     * 按钮宽度一变就回调重排。</p>
     */
    private void updateSyncControlsPosition() {
        if (syncCompareControls == null || syncCompareOverlay == null) return;
        if (syncCompareControls.getVisibility() != View.VISIBLE) return;
        positionSyncControls();
    }

    /**
     * 真正按「分割线中点」摆放控制条：控件尺寸已就绪返回 true；还没测量出宽高返回 false（由调用方补位）。
     *
     * <p>中点算法：面板一占 [0, splitPx)、面板二从 splitPx + gap 开始，所以分割线带（1dp 间隙）的
     * 中点 = splitPx + gap/2；竖屏取 y、横屏取 x，另一轴取屏幕正中。最后加上覆盖层的 left/top
     * 换成主容器（RelativeLayout）坐标系，再减去控制条自身的半宽/半高即为左/上边距。</p>
     */
    private boolean positionSyncControls() {
        if (syncCompareControls == null || syncCompareOverlay == null) return true;
        ViewGroup.LayoutParams rawLp = syncCompareControls.getLayoutParams();
        if (!(rawLp instanceof RelativeLayout.LayoutParams)) return true;
        int w = syncOverlayW;
        int h = syncOverlayH;
        if (w <= 0 || h <= 0) {
            // 覆盖层还没量到尺寸：等它 layout 后由 applySyncCompareLayout() 补位，这里不排队
            return true;
        }
        int controlsW = syncCompareControls.getWidth();
        int controlsH = syncCompareControls.getHeight();
        if (controlsW <= 0 || controlsH <= 0) return false;
        boolean landscape = w > h;
        int gap = Math.max(1, compareDpToPx(1));
        int splitPx = Math.round((landscape ? w : h) * clampSyncSplitRatio(syncSplitRatio));
        float centerX = landscape ? splitPx + gap / 2f : w / 2f;
        float centerY = landscape ? h / 2f : splitPx + gap / 2f;
        centerX += syncCompareOverlay.getLeft();
        centerY += syncCompareOverlay.getTop();
        int left = Math.max(0, Math.round(centerX - controlsW / 2f));
        int top = Math.max(0, Math.round(centerY - controlsH / 2f));
        RelativeLayout.LayoutParams lp = (RelativeLayout.LayoutParams) rawLp;
        boolean changed = false;
        if (lp.getRule(RelativeLayout.ALIGN_PARENT_START) != RelativeLayout.TRUE) {
            lp.addRule(RelativeLayout.ALIGN_PARENT_START);
            changed = true;
        }
        if (lp.getRule(RelativeLayout.ALIGN_PARENT_TOP) != RelativeLayout.TRUE) {
            lp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
            changed = true;
        }
        if (lp.leftMargin != left) {
            lp.leftMargin = left;
            changed = true;
        }
        if (lp.topMargin != top) {
            lp.topMargin = top;
            changed = true;
        }
        if (changed) syncCompareControls.setLayoutParams(lp);
        return true;
    }

    /**
     * 同步比较控制条的显隐 / 文案 / 样式 / 位置统一刷新。
     *
     * <p>控制条已改成「贴着分割线中点的一组小按钮」：只在分屏中（{@link #syncCompareEnabled}）
     * 显示，未进分屏整条 GONE；四个按钮文案恒定（上下交换·左右交换 / 同步翻页 / 按长度适配·按宽度适配 / 退出全屏），
     * 不再出现「同步比较」字样。</p>
     */
    private void updateSyncControlsVisibility() {
        boolean canSync = comic != null && !comic.isEbook()
                && compareComicPath != null && !compareComicPath.isEmpty();
        boolean show = syncCompareEnabled;
        if (syncCompareControls != null) {
            syncCompareControls.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (!canSync && syncCompareEnabled) {
            // 对比漫画没了却还在同步：退出同步态（exitSyncCompare 内部会再调回本方法）
            exitSyncCompare();
            return;
        }
        if (syncCompareToggleButton != null) {
            syncCompareToggleButton.setText("退出全屏");
        }
        applySyncControlsStyle();
        updateSyncControlsPosition();
        updateCompareWindowTopMargin();
    }

    /**
     * 切换「同步翻页」开关。
     *
     * <p>开：两窗一起翻（<b>锚点式</b>）——此刻分别记下两窗各自所在页作为锚点，之后
     * 对比页 = clamp(锚点对比页 + (主漫画当前页 - 锚点主漫画页), 0, 对比总页-1)，
     * 即<b>页码差恒定</b>；开启瞬间不再把对比页改写成主漫画页号（两个窗口各自停在原来那一页）。
     * 关闭后再开启会用「当时的当前页」重新定锚。</p>
     * <p>关：丢弃锚点，对比页停在当前显示的这一页（画面不动），之后点/滑哪个窗口就只翻哪个窗口。</p>
     */
    private void setSyncPagingEnabled(boolean on) {
        syncPagingEnabled = on;
        if (syncCompareEnabled && compareComic != null) {
            int totalCompare = compareComic.getTotalPages();
            if (totalCompare <= 0) {
                syncComparePageIndex = -1;
                syncPagingAnchorMain = -1;
                syncPagingAnchorCompare = -1;
            } else if (on) {
                // 开启瞬间定锚：两窗各自停在当前页，只记住「页码差」
                int mainPage = currentClampedMainPage();
                int base = (syncComparePageIndex >= 0)
                        ? syncComparePageIndex
                        : Math.min(mainPage, totalCompare - 1);
                syncPagingAnchorMain = mainPage;
                syncPagingAnchorCompare = Math.max(0, Math.min(base, totalCompare - 1));
                syncComparePageIndex = syncPagingAnchorCompare;
                updateSyncComparePages();
            } else {
                // 断开联动：丢锚（下次开启重新取当前页），对比页保持当前显示的那一页，画面先不动
                syncPagingAnchorMain = -1;
                syncPagingAnchorCompare = -1;
                if (syncComparePageIndex < 0) {
                    syncComparePageIndex = Math.max(0,
                            Math.min(currentClampedMainPage(), totalCompare - 1));
                }
            }
        } else {
            // 不在分屏 / 对比漫画未就绪：锚点一律丢弃
            syncPagingAnchorMain = -1;
            syncPagingAnchorCompare = -1;
        }
        applySyncControlsStyle();
        updateSyncPageLabels();
    }

    /** 主漫画当前页（已 clamp 到 [0, 总页数-1]，总页数未知时按 0 兜底）——锚点与标签共用的取数口径。 */
    private int currentClampedMainPage() {
        int totalMain = (comic != null) ? comic.getTotalPages() : 0;
        return Math.max(0, Math.min(currentPageIndex, Math.max(0, totalMain - 1)));
    }

    /** 控制条样式：四个按钮一律白字，底色与设置弹框按钮同款（蓝 = 确定键色、灰 = 取消/中性键色）。 */
    private void applySyncControlsStyle() {
        if (syncCompareControls == null) return;
        // 最左：互换键（与轻点分割线等价）= 蓝；竖屏「上下交换」/ 横屏「左右交换」
        if (syncSwapButton != null) {
            syncSwapButton.setText(syncCompareControls.getOrientation() == LinearLayout.VERTICAL
                    ? "左右交换" : "上下交换");
            applySyncControlButtonStyle(syncSwapButton, syncBtnBlue(), false);
        }
        if (syncFitModeButton != null) {
            syncFitModeButton.setText(syncFitMode == 1 ? "按宽度适配" : "按长度适配");
        }
        // 同步翻页开关：选中=蓝（加粗），未选中=灰；文案恒为「同步翻页」
        if (syncPagingButton != null) {
            syncPagingButton.setText("同步翻页");
            applySyncControlButtonStyle(syncPagingButton,
                    syncPagingEnabled ? syncBtnBlue() : syncBtnGray(), syncPagingEnabled);
        }
        // 适配键：蓝（当前档位由文案体现：按长度适配 / 按宽度适配）
        applySyncControlButtonStyle(syncFitModeButton, syncBtnBlue(), false);
        // 退出全屏键：蓝
        applySyncControlButtonStyle(syncCompareToggleButton, syncBtnBlue(), false);
        // ★文案/字号变化会改按钮宽度：控制条变宽后，贴中点的位置与两段线的让位空隙都得重算
        if (syncCompareEnabled) {
            syncCompareControls.post(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    updateSyncControlsPosition();
                    layoutSyncDividerLines();
                }
            });
        }
    }

    /** 控制按钮蓝：直接取设置弹框「确定」按钮同色（@color/dialog_btn_blue）。 */
    private int syncBtnBlue() {
        return ContextCompat.getColor(this, R.color.dialog_btn_blue);
    }

    /** 控制按钮灰（开关未选中态）：直接取设置弹框「取消/中性」按钮同色（@color/dialog_btn_gray）。 */
    private int syncBtnGray() {
        return ContextCompat.getColor(this, R.color.dialog_btn_gray);
    }

    /**
     * 单个控制按钮样式：白字、10sp、圆角（横排 9dp；竖排按按钮宽度取一半，避免胶囊过圆）。
     * <ul>
     *   <li>竖屏（横排）：高 18dp、文字横排一行、左右内边距 6dp；</li>
     *   <li>横屏（竖排）：每个按钮的文字改成<b>从上到下一列</b>（宽度压到刚好一个汉字，
     *       四五个字自动折成四五行），高度随字数自适应，按钮列整体骑在竖直分割线上。</li>
     * </ul>
     * <p>★每次 setBackground 后都要重设 padding / gravity / 字号：Drawable 背景会把 View 的内边距
     * 重置成它自己的 padding，不重设按钮就会被文字撑得忽宽忽窄。</p>
     */
    private void applySyncControlButtonStyle(TextView button, int bgColor, boolean bold) {
        if (button == null) return;
        boolean vertical = syncCompareControls != null
                && syncCompareControls.getOrientation() == LinearLayout.VERTICAL;
        button.setTextColor(Color.WHITE);
        button.setTextSize(10f);
        button.setTypeface(null, bold ? Typeface.BOLD : Typeface.NORMAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(bgColor);
        ViewGroup.LayoutParams rawLp = button.getLayoutParams();
        if (vertical) {
            // 一字一行：宽度 = 一个汉字宽 + 左右各 2dp，文字自动往下折行（10sp 下 4~5 个字 = 4~5 行）
            float charWidth = button.getPaint().measureText("按");
            int w = Math.max(compareDpToPx(14), Math.round(charWidth) + compareDpToPx(4));
            bg.setCornerRadius(Math.min(compareDpToPx(9), w / 2f));
            button.setBackground(bg);
            button.setSingleLine(false);
            button.setMaxLines(6);
            button.setPadding(compareDpToPx(2), compareDpToPx(2), compareDpToPx(2), compareDpToPx(2));
            button.setGravity(Gravity.CENTER);
            if (rawLp != null) {
                rawLp.width = w;
                rawLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                button.setLayoutParams(rawLp);
            }
        } else {
            bg.setCornerRadius(compareDpToPx(9));
            button.setBackground(bg);
            button.setSingleLine(true);
            button.setPadding(compareDpToPx(6), 0, compareDpToPx(6), 0);
            button.setGravity(Gravity.CENTER);
            if (rawLp != null) {
                rawLp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                rawLp.height = compareDpToPx(18);
                button.setLayoutParams(rawLp);
            }
        }
    }

    /** 分割线样式：两段线都用中性灰实色（不再跟随页码文字色 + 半透明：白底白页上根本看不见）。 */
    private void applySyncDividerStyle() {
        int dividerColor = 0xFF808080;
        if (syncDividerLineA != null) {
            syncDividerLineA.setBackgroundColor(dividerColor);
        }
        if (syncDividerLineB != null) {
            syncDividerLineB.setBackgroundColor(dividerColor);
        }
    }

    /**
     * 页码标签样式：与分割线按钮同款小字（10sp 白字 / 左右 6dp 内边距 / 9dp 圆角），
     * 底色取灰（{@link #syncBtnGray()}，与未选中的「同步翻页」按钮同色），高 18dp。
     * <p>★setBackground 会把 View 的内边距重置成背景自己的 padding，所以 setPadding 必须写在
     * setBackground 之后（与 {@link #applySyncControlButtonStyle} 同一个坑）。</p>
     */
    private void applySyncPageLabelStyle() {
        TextView[] labels = {syncPageLabelFirst, syncPageLabelSecond};
        for (TextView label : labels) {
            if (label == null) continue;
            label.setTextColor(Color.WHITE);
            label.setTextSize(10f);
            label.setTypeface(null, Typeface.NORMAL);
            label.setSingleLine(true);
            label.setIncludeFontPadding(false);
            label.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(syncBtnGray());
            bg.setCornerRadius(compareDpToPx(9));
            label.setBackground(bg);
            label.setPadding(compareDpToPx(6), 0, compareDpToPx(6), 0);
        }
    }

    /**
     * 摆两个页码标签：贴分割线两侧、跟面板位置走（first=上面板/左面板，second=下面板/右面板）。
     * <ul>
     *   <li>竖屏（分割线水平，{@code splitPx} 是 y 坐标，线在
     *       {@code [splitPx, splitPx+gap]}）：两个都贴屏幕左侧——
     *       first 在上窗左下角（{@code y = splitPx - 18dp - 2dp}），
     *       second 在下窗左上角（{@code y = splitPx + gap + 2dp}）；</li>
     *   <li>横屏（分割线竖直，{@code splitPx} 是 x 坐标，线在
     *       {@code [splitPx, splitPx+gap]}）：两个都贴屏幕底部——
     *       first 在左窗右下角（右边缘落在分割线左侧 2dp），
     *       second 在右窗左下角（左边缘落在分割线右侧 {@code gap + 2dp}）。</li>
     * </ul>
     * <p>★{@code lineGap} 恒为 2dp：标签必须<b>紧贴分割线</b>（贴角），不为了避开 36dp 触摸带往外挪。
     * 落在标签上的手势由 {@link #dispatchTouchEvent} 用 {@link #isTouchOnSyncPageLabel} 整段吞掉，
     * 因此<b>点标签不会触发「轻点分割线互换两窗」，也不会穿透成翻页 / 面板单击</b>。</p>
     * <p>★四个 margin 与 gravity 每次全部显式赋值，只有真变了才 setLayoutParams（避免无谓重排）。</p>
     */
    private void layoutSyncPageLabels(boolean landscape, int w, int h, int splitPx, int gap) {
        if (syncPageLabelFirst == null || syncPageLabelSecond == null) return;
        int labelH = compareDpToPx(18);
        int edge = compareDpToPx(4);      // 贴边内缩 4dp：靠近屏幕边而不死贴
        int lineGap = compareDpToPx(2);   // 与分割线之间留 2dp：紧贴分割线（误触由 dispatchTouchEvent 吞掉）
        if (!landscape) {
            // 竖屏：上窗左下角 / 下窗左上角，都贴屏幕左侧
            applySyncPageLabelLayout(syncPageLabelFirst, Gravity.START | Gravity.TOP,
                    edge, Math.max(0, splitPx - labelH - lineGap), 0, 0, labelH);
            applySyncPageLabelLayout(syncPageLabelSecond, Gravity.START | Gravity.TOP,
                    edge, Math.min(Math.max(0, h - labelH), splitPx + gap + lineGap), 0, 0, labelH);
        } else {
            // 横屏：左窗右下角 / 右窗左下角，都贴屏幕底部
            applySyncPageLabelLayout(syncPageLabelFirst, Gravity.END | Gravity.BOTTOM,
                    0, 0, Math.max(0, w - splitPx + lineGap), edge, labelH);
            applySyncPageLabelLayout(syncPageLabelSecond, Gravity.START | Gravity.BOTTOM,
                    splitPx + gap + lineGap, 0, 0, edge, labelH);
        }
    }

    /** 给一个页码标签设 FrameLayout 的 gravity + 四个 margin + 高度（值都没变就跳过 setLayoutParams）。 */
    private void applySyncPageLabelLayout(View view, int gravity, int leftMargin, int topMargin,
                                          int rightMargin, int bottomMargin, int height) {
        if (view == null) return;
        ViewGroup.LayoutParams rawLp = view.getLayoutParams();
        FrameLayout.LayoutParams lp;
        if (rawLp instanceof FrameLayout.LayoutParams) {
            lp = (FrameLayout.LayoutParams) rawLp;
        } else {
            lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, height);
        }
        if (lp.gravity == gravity
                && lp.leftMargin == leftMargin && lp.topMargin == topMargin
                && lp.rightMargin == rightMargin && lp.bottomMargin == bottomMargin
                && lp.width == ViewGroup.LayoutParams.WRAP_CONTENT
                && lp.height == height) {
            return;
        }
        lp.gravity = gravity;
        lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.height = height;
        lp.leftMargin = leftMargin;
        lp.topMargin = topMargin;
        lp.rightMargin = rightMargin;
        lp.bottomMargin = bottomMargin;
        view.setLayoutParams(lp);
    }

    /**
     * 刷新两个页码标签（{@code 当前页/总页数}，1 基）：文字跟「位置」走——
     * {@link #syncPageLabelFirst} 永远是上面板（横屏=左面板）的页码，
     * 互换（{@link #syncCompareSwapped}）后两个文本对调。
     * <p>★绝不在这里调 updateSyncComparePages()：会互相触发成环。覆盖层 GONE 时标签随父容器隐藏，
     * 所以非分屏态直接返回，不做额外显隐管理。</p>
     */
    private void updateSyncPageLabels() {
        if (!syncCompareEnabled) return;
        if (syncPageLabelFirst == null || syncPageLabelSecond == null) return;
        int totalMain = (comic != null) ? comic.getTotalPages() : 0;
        String mainText = "--";
        if (totalMain > 0) {
            int mainPage = Math.max(0, Math.min(currentPageIndex, totalMain - 1));
            mainText = (mainPage + 1) + "/" + totalMain;
        }
        int totalCompare = (compareComic != null) ? compareComic.getTotalPages() : 0;
        int compareIdx = resolveSyncComparePage();
        String compareText = (totalCompare > 0 && compareIdx >= 0)
                ? (compareIdx + 1) + "/" + totalCompare : "--";
        String firstText = syncCompareSwapped ? compareText : mainText;
        String secondText = syncCompareSwapped ? mainText : compareText;
        if (!firstText.equals(String.valueOf(syncPageLabelFirst.getText()))) {
            syncPageLabelFirst.setText(firstText);
        }
        if (!secondText.equals(String.valueOf(syncPageLabelSecond.getText()))) {
            syncPageLabelSecond.setText(secondText);
        }
    }

    /** 覆盖层背景：与 applyBackgroundMode 同一口径（暗→黑 / 亮→白 / 自定义阅读背景色优先）。 */
    private void applySyncOverlayBackground() {
        if (syncCompareOverlay == null) return;
        int bgColor;
        int readerBg = (comicStorage != null) ? comicStorage.loadReaderBgColor() : -1;
        if (readerBg != -1) {
            bgColor = readerBg;
        } else {
            bgColor = isDarkMode ? Color.BLACK : Color.WHITE;
        }
        syncCompareOverlay.setBackgroundColor(bgColor);
    }

    /** 页码行的「显示/隐藏对比窗」按钮显隐：电子书隐藏；同步比较中也隐藏（分屏已接管对比展示）。 */
    private void updateCompareToggleButtonsVisibility() {
        boolean visible = comic != null && !comic.isEbook() && !syncCompareEnabled;
        int v = visible ? View.VISIBLE : View.GONE;
        if (compareToggleButton != null) compareToggleButton.setVisibility(v);
        if (compareToggleButtonBottom != null) compareToggleButtonBottom.setVisibility(v);
    }

    /** 清掉单个同步比较视图的 Glide 请求并清空内容（Activity 已销毁时 Glide 会抛异常，吞掉即可）。 */
    private void clearSyncImage(ImageView view) {
        if (view == null) return;
        try {
            Glide.with(this).clear(view);
        } catch (Exception e) {
            Log.e(TAG, "ReaderActivity: 清理同步比较图片请求失败", e);
        }
        view.setImageDrawable(null);
    }

    /**
     * 进入同步比较：把原漫画与对比漫画当前页并排（竖屏上下 / 横屏左右）显示。
     *
     * <p>守卫：仅漫画可用、对比漫画路径必须存在、连续滚动模式不支持（主视图被 RecyclerView 接管）。</p>
     */
    private void enterSyncCompare() {
        if (comic == null || comic.isEbook()) return;
        if (compareComicPath == null || compareComicPath.isEmpty()) return;
        if (!new File(compareComicPath).exists()) {
            FileUtils.makeText(this, "对比漫画文件不存在");
            return;
        }
        if (isContinuousMode()) {
            FileUtils.makeText(this, "连续滚动模式暂不支持同步比较");
            return;
        }
        if (syncCompareEnabled) return;
        syncCompareEnabled = true;
        // 对比漫画对象还没建出来：借对比缩略图那条后台链路把它建出来，
        // 建好后 onCompareThumbnailReady 会再触发 updateSyncComparePages()
        if (compareComic == null && compareExecutor != null && !syncCompareLoadPending) {
            syncCompareLoadPending = true;
            loadCompareThumbnail(compareComicPath, compareGeneration);
        }
        // 作废上一轮在途内容加载 + 清掉旧内容，避免上一本的图回写
        syncOriginalKey = "";
        syncCompareKey = "";
        syncOriginalRequestSeq++;
        syncCompareRequestSeq++;
        clearSyncImage(syncCompareOriginalImage);
        clearSyncImage(syncCompareCompareImage);
        // 面板手势状态复位（避免上一次同步残留的手势归属把新一次点击吞掉）
        syncTouchPhoto = null;
        syncTouchZoomed = false;
        syncTouchMulti = false;
        syncGestureInComparePanel = false;
        // 页码标签触摸归属复位（避免上一次同步残留把新一次点击吞掉）
        syncLabelTouchActive = false;
        // 独立对比页码复位：进入时按当前「同步翻页」开关重算起点
        // ★这里刻意不清「同步翻页」锚点：旋转恢复流程先赋回锚点、再 post 调本方法，
        //   在这里清掉就会把转屏前的页码差抹平（清锚点由 exitSyncCompare / 换对比对象 / 空态负责）
        syncComparePageIndex = -1;
        if (syncCompareOverlay != null) syncCompareOverlay.setVisibility(View.VISIBLE);
        applySyncOverlayBackground();
        applySyncDividerStyle();
        applySyncCompareLayout();
        // 两个面板按当前适配档位重设基准倍率（进入时都回到基准/整页视角）
        applySyncFitLayout();
        // 悬浮窗与页码行对比开关让位
        applyCompareWindowVisibility();
        updateCompareToggleButtonsVisibility();
        updateSyncControlsVisibility();
        updateSyncComparePages();
        // 页码标签：进分屏即显示两窗各自的页码（对比漫画未就绪时那一侧为「--」）
        updateSyncPageLabels();
    }

    /** 退出同步比较：收起覆盖层、清掉两图与在途回调，恢复悬浮窗/页码行按钮。 */
    private void exitSyncCompare() {
        if (!syncCompareEnabled) return;
        // 退出同步要摘掉「面板单击排队的延迟还原」并清掉双击基准：放大态单击面板会排队 300ms 后
        // 跑 executeSingleTapAction，若这段时间内退出同步，pending 会以 syncCompareEnabled=false
        // 掉进九宫格误翻一页；firstTapUpTime 残留也会让退出后 300ms 内的下一次点击被当成双击。
        cancelPendingSingleTap();
        firstTapUpTime = 0;
        syncCompareEnabled = false;
        syncCompareSwapped = false;
        syncOriginalRequestSeq++;
        syncCompareRequestSeq++;
        syncOriginalKey = "";
        syncCompareKey = "";
        syncTouchPhoto = null;
        syncTouchZoomed = false;
        syncTouchMulti = false;
        syncGestureInComparePanel = false;
        syncDividerTouchActive = false;
        syncDividerDragging = false;
        syncLabelTouchActive = false;
        // 「同步翻页」开关保持不变（下次进入按它重算）；独立对比页码清空
        syncComparePageIndex = -1;
        // 退出分屏： 「同步翻页」锚点一并丢弃（下次进分屏按当时的当前页重新定锚）
        syncPagingAnchorMain = -1;
        syncPagingAnchorCompare = -1;
        clearSyncImage(syncCompareOriginalImage);
        clearSyncImage(syncCompareCompareImage);
        if (syncCompareOverlay != null) syncCompareOverlay.setVisibility(View.GONE);
        updateCompareToggleButtonsVisibility();
        applyCompareWindowVisibility();
        updateCompareWindowTopMargin();
        updateSyncControlsVisibility();
    }

    /** 上下/左右互换原漫画与对比漫画的位置（轻点分割线与控制条互换按钮共用）。 */
    private void toggleSyncCompareSwapped() {
        syncCompareSwapped = !syncCompareSwapped;
        applySyncCompareLayout();
    }

    /**
     * 控制条方向跟随分屏方向：竖屏（上下分屏、分割线水平）= 横排一排，互换键叫「上下交换」；
     * 横屏（左右分屏、分割线竖直）= 竖排一列，互换键叫「左右交换」，整列和竖直分割线贴在一起。
     * <p>按钮间距方向一并切换：横排用 marginStart（第一个按钮无间距），竖排用 marginTop，
     * 竖排时子按钮水平居中（各按钮宽度不同也不会左对齐成锯齿）。</p>
     */
    private void applySyncControlsOrientation(boolean landscape) {
        if (syncCompareControls == null) return;
        int target = landscape ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL;
        boolean orientationChanged = syncCompareControls.getOrientation() != target;
        if (orientationChanged) {
            syncCompareControls.setOrientation(target);
        }
        int gap = compareDpToPx(3);
        int count = syncCompareControls.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = syncCompareControls.getChildAt(i);
            if (child == null) continue;
            ViewGroup.LayoutParams rawLp = child.getLayoutParams();
            if (!(rawLp instanceof LinearLayout.LayoutParams)) continue;
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) rawLp;
            int wantStart = (!landscape && i > 0) ? gap : 0;
            int wantTop = (landscape && i > 0) ? gap : 0;
            int wantGravity = landscape ? Gravity.CENTER_HORIZONTAL : Gravity.NO_GRAVITY;
            if (lp.getMarginStart() == wantStart && lp.topMargin == wantTop
                    && lp.gravity == wantGravity) {
                continue;
            }
            lp.setMarginStart(wantStart);
            lp.topMargin = wantTop;
            lp.gravity = wantGravity;
            child.setLayoutParams(lp);
        }
        if (syncSwapButton != null) {
            syncSwapButton.setText(landscape ? "左右交换" : "上下交换");
        }
        // 方向真变了：按钮样式要跟着重刷（横排=文字横排一行、竖排=文字从上到下一列）
        if (orientationChanged) {
            applySyncControlsStyle();
        }
    }

    /**
     * 按当前比例 / 互换状态重排两个面板与分割线（主线程）。
     *
     * <p>竖屏（高 > 宽）上下分屏，横屏左右分屏；长边按 {@link #syncSplitRatio} 切分。
     * 覆盖层尺寸还没就绪（宽高 ≤ 0）时直接返回，由覆盖层的布局监听在 layout 后补调。</p>
     */
    private void applySyncCompareLayout() {
        if (syncCompareOverlay == null) return;
        int w = syncCompareOverlay.getWidth();
        int h = syncCompareOverlay.getHeight();
        if (w <= 0 || h <= 0) return;
        syncOverlayW = w;
        syncOverlayH = h;
        boolean landscape = w > h;
        // 控制条跟着分屏方向转：竖屏横排、横屏竖排（并更新互换键文案「上下交换/左右交换」）
        applySyncControlsOrientation(landscape);
        int splitPx = Math.round((landscape ? w : h) * clampSyncSplitRatio(syncSplitRatio));
        int touchHalf = compareDpToPx(18); // 分割线触摸带 36dp，上下各伸出 18dp
        // 两侧面板之间留 1dp 真间隙，间隙由一条 1dp 实色线填满（白底 / 白页上也看得清）
        int gap = Math.max(1, compareDpToPx(1));

        FrameLayout firstPanel = syncCompareSwapped ? syncCompareComparePanel : syncCompareOriginalPanel;
        FrameLayout secondPanel = syncCompareSwapped ? syncCompareOriginalPanel : syncCompareComparePanel;
        int match = ViewGroup.LayoutParams.MATCH_PARENT;
        if (!landscape) {
            applySyncPanelLayout(firstPanel, match, splitPx, 0, 0);
            applySyncPanelLayout(secondPanel, match, Math.max(1, h - splitPx - gap), 0, splitPx + gap);
            applySyncPanelLayout(syncCompareDivider, match, compareDpToPx(36), 0, splitPx - touchHalf + gap / 2);
        } else {
            applySyncPanelLayout(firstPanel, splitPx, match, 0, 0);
            applySyncPanelLayout(secondPanel, Math.max(1, w - splitPx - gap), match, splitPx + gap, 0);
            applySyncPanelLayout(syncCompareDivider, compareDpToPx(36), match, splitPx - touchHalf + gap / 2, 0);
        }
        // 分割线画成两段（中间给控制条组让位）+ 控制条贴到分割线中点
        layoutSyncDividerLines();
        if (syncCompareEnabled) updateSyncControlsPosition();
        // 页码标签贴着分割线两侧摆（竖屏贴屏幕左侧、横屏贴屏幕底部），跟着面板位置走不跟漫画走
        layoutSyncPageLabels(landscape, w, h, splitPx, gap);
        // 面板尺寸变了：按当前适配档位重设基准倍率（此刻 panel 还是旧尺寸，
        // 紧随其后的面板 layout 监听会按新尺寸再算一次，属预期）
        applySyncFitLayout();
        // ★按钮组宽高由文字决定：首帧 / 旋转 / 文案变化的这一帧还没测量到（getWidth()<=0），
        //   隔一帧按量到的宽高把两段线与控制条位置再摆一次（同一时刻只排一个，不会自我循环）
        if (syncCompareEnabled && syncCompareControls != null
                && syncCompareControls.getVisibility() == View.VISIBLE
                && !syncControlsPositionPosted) {
            syncControlsPositionPosted = true;
            syncCompareControls.post(new Runnable() {
                @Override
                public void run() {
                    syncControlsPositionPosted = false;
                    if (isFinishing() || isDestroyed()) return;
                    updateSyncControlsPosition();
                    layoutSyncDividerLines();
                }
            });
        }
        // 标签文字跟位置走：首帧 / 旋转重建 / 互换（toggleSyncCompareSwapped 会调本方法）/ 拖动比例都在这里刷一遍
        updateSyncPageLabels();
    }

    /**
     * 分割线让位给控制条：把线画成两段 1dp 线，中间留出「按钮组半宽/半高 + 8dp」的空隙。
     * 竖屏=左右两段横线（垂直居中于 36dp 触摸带）；横屏=上下两段竖线（水平居中于触摸带）。
     *
     * <p>★线长必须按覆盖层尺寸（{@link #syncOverlayW}/{@link #syncOverlayH}）算，不能读
     * {@code syncCompareDivider.getWidth()}：applySyncCompareLayout 刚 setLayoutParams 时分割线
     * 还是上一帧的尺寸（旋转后更明显），读旧值会把线画到带宽之外。</p>
     */
    private void layoutSyncDividerLines() {
        if (syncCompareDivider == null || syncDividerLineA == null || syncDividerLineB == null) return;
        int w = syncOverlayW;
        int h = syncOverlayH;
        if (w <= 0 || h <= 0) return;
        int gap = Math.max(1, compareDpToPx(1));            // 线粗沿用面板之间的 1dp 间隙
        int reserve = compareDpToPx(8);                     // 空隙半宽在按钮组半边之外再留 8dp
        int controlsW = (syncCompareControls != null) ? syncCompareControls.getWidth() : 0;
        int controlsH = (syncCompareControls != null) ? syncCompareControls.getHeight() : 0;
        int touchHalfBand = compareDpToPx(36);              // 分割线触摸带（短边）尺寸
        boolean landscape = w > h;
        if (!landscape) {
            // 竖屏：横向两段（A 在左、B 在右），垂直居中于 36dp 触摸带 = 居中于分割线
            float gapHalf = Math.max(0, controlsW / 2f) + reserve;
            int aWidth = Math.max(0, Math.round(w / 2f - gapHalf));
            int bStart = Math.max(0, Math.min(w, Math.round(w / 2f + gapHalf)));
            int bWidth = Math.max(0, w - bStart);
            int top = Math.max(0, (touchHalfBand - gap) / 2);
            applySyncDividerChildLayout(syncDividerLineA, aWidth, gap,
                    Gravity.START | Gravity.TOP, 0, top);
            applySyncDividerChildLayout(syncDividerLineB, bWidth, gap,
                    Gravity.START | Gravity.TOP, bStart, top);
        } else {
            // 横屏：纵向两段（A 在上、B 在下），水平居中于 36dp 触摸带 = 居中于分割线
            float gapHalf = Math.max(0, controlsH / 2f) + reserve;
            int aHeight = Math.max(0, Math.round(h / 2f - gapHalf));
            int bStart = Math.max(0, Math.min(h, Math.round(h / 2f + gapHalf)));
            int bHeight = Math.max(0, h - bStart);
            int left = Math.max(0, (touchHalfBand - gap) / 2);
            applySyncDividerChildLayout(syncDividerLineA, gap, aHeight,
                    Gravity.START | Gravity.TOP, left, 0);
            applySyncDividerChildLayout(syncDividerLineB, gap, bHeight,
                    Gravity.START | Gravity.TOP, left, bStart);
        }
    }

    /** 设置一个覆盖层子视图（面板 / 分割线）的 FrameLayout 尺寸与左边距、上边距。 */
    private void applySyncPanelLayout(View view, int width, int height, int leftMargin, int topMargin) {
        if (view == null) return;
        ViewGroup.LayoutParams rawLp = view.getLayoutParams();
        FrameLayout.LayoutParams lp;
        if (rawLp instanceof FrameLayout.LayoutParams) {
            lp = (FrameLayout.LayoutParams) rawLp;
        } else {
            lp = new FrameLayout.LayoutParams(width, height);
        }
        lp.width = width;
        lp.height = height;
        lp.leftMargin = leftMargin;
        lp.topMargin = topMargin;
        lp.rightMargin = 0;
        lp.bottomMargin = 0;
        view.setLayoutParams(lp);
    }

    /** 设置分割线内部一段线的尺寸、重力与到触摸带左上角的偏移（竖屏横向、横屏纵向）。 */
    private void applySyncDividerChildLayout(View view, int width, int height, int gravity,
                                             int leftMargin, int topMargin) {
        if (view == null) return;
        ViewGroup.LayoutParams rawLp = view.getLayoutParams();
        FrameLayout.LayoutParams lp;
        if (rawLp instanceof FrameLayout.LayoutParams) {
            lp = (FrameLayout.LayoutParams) rawLp;
        } else {
            lp = new FrameLayout.LayoutParams(width, height);
        }
        // ★尺寸/位置没变就别 setLayoutParams：按帧补位的那两次调用会白触发一轮 requestLayout
        if (lp.width == width && lp.height == height && lp.gravity == gravity
                && lp.leftMargin == leftMargin && lp.topMargin == topMargin) {
            return;
        }
        lp.width = width;
        lp.height = height;
        lp.gravity = gravity;
        lp.leftMargin = leftMargin;
        lp.topMargin = topMargin;
        view.setLayoutParams(lp);
    }

    /**
     * 应用当前适配档位到两个面板（两个窗口同时适配：各自按自身图片宽高比计算基准倍率）。
     * <p>PhotoView 的 {@code getScale()} 是相对 FIT_CENTER 基准的倍率，所以两档差别直接落成基准倍率。</p>
     */
    private void applySyncFitLayout() {
        applySyncPanelScale(syncCompareOriginalPanel, syncCompareOriginalImage);
        applySyncPanelScale(syncCompareComparePanel, syncCompareCompareImage);
    }

    /**
     * 单面板基准倍率：
     * <ul>
     *   <li>按长度适配（0）：基准 1.0，PhotoView 默认 FIT_CENTER 把整页完整显示在面板内；</li>
     *   <li>按宽度适配（1）：基准 = max(1, 面板宽×图高/(面板高×图宽))，图片宽度正好铺满面板宽，
     *       高度超出面板的部分可上下拖动查看。</li>
     * </ul>
     * <p>同时把 [base×0.8, base×2, base×4] 设为缩放三档（下限可缩小到基准的 80%、双击放大到中档），
     * 并复位到基准倍率（即取消已缩放状态）。★{@code setScale} 的入参必须落在 [min, max] 内，
     * 所以一定先 {@code setScaleLevels} 再 {@code setScale}。</p>
     */
    private void applySyncPanelScale(FrameLayout panel, PhotoView photo) {
        if (panel == null || photo == null) return;
        int pw = panel.getWidth();
        int ph = panel.getHeight();
        if (pw <= 0 || ph <= 0) return;
        float base = 1f;
        if (syncFitMode == 1) {
            Drawable d = photo.getDrawable();
            if (d != null) {
                int iw = d.getIntrinsicWidth();
                int ih = d.getIntrinsicHeight();
                if (iw > 0 && ih > 0) {
                    base = Math.max(1f, (pw * (float) ih) / (ph * (float) iw));
                }
            }
        }
        if (photo == syncCompareOriginalImage) {
            syncOriginalBaseScale = base;
        } else {
            syncCompareBaseScale = base;
        }
        // 三档：下限 = 基准 × 0.8（捏合可缩小到原始大小的 80% 并保持），中档 2×、上限 4×
        photo.setScaleLevels(base * MIN_READER_SCALE, base * 2f, base * 4f);
        // 焦点显式给「面板局部中心」：setScale(scale, animate) 内部取的是 getRight()/2、getBottom()/2
        // （等价，因为 PhotoView 在面板内 left/top 恒为 0），但要偏不写清就会被误读成「按父坐标算错了」
        photo.setScale(base, photo.getWidth() / 2f, photo.getHeight() / 2f, false);
    }

    /**
     * 面板尺寸真正变化（>0 且与旧值不同）时按当前档位重设该面板基准倍率。
     * <p>★拖分割线 / 旋转会让面板尺寸变化，PhotoView 自身 onLayoutChange 会 resetMatrix()
     * 把额外缩放归 1，必须由这里按当前档位补回来，否则「按宽度」会瞬间退回 FIT_CENTER。</p>
     */
    private void onSyncPanelBoundsChanged(FrameLayout panel, PhotoView photo,
                                          int w, int h, int oldW, int oldH) {
        if (!syncCompareEnabled) return;
        if (w <= 0 || h <= 0) return;
        if (w == oldW && h == oldH) return;
        applySyncPanelScale(panel, photo);
    }

    /** 该 PhotoView 是否偏离当前档位基准倍率（放大、或缩小到 80% 都算，单击即还原到基准大小）。 */
    private boolean isSyncPhotoZoomed(PhotoView photo) {
        return photo != null && Math.abs(photo.getScale() - getSyncPhotoBaseScale(photo)) > 0.01f;
    }

    /**
     * 面板双击：缩小态（scale < 基准）直接复原到基准大小；其余 ×2 放大并夹在上限内。
     * <p>★必须自定义：PhotoView 默认双击是「<中档→中档 / <上限→上限 / 否则回下限」，
     * 下限改成基准×0.8 后会在 4× 时双击缩到 80% 而不是回到基准。</p>
     */
    private void applySyncPhotoDoubleTapListener(final PhotoView photo) {
        if (photo == null) return;
        photo.setOnDoubleTapListener(new GestureDetector.OnDoubleTapListener() {
            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                return false;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                float cur = photo.getScale();
                float base = getSyncPhotoBaseScale(photo);
                float target = (cur < base - 0.01f) ? base
                        : Math.min(cur * 2f, photo.getMaximumScale());
                if (target > cur + 0.01f) {
                    photo.setScale(target, e.getX(), e.getY(), true);
                }
                return true;
            }

            @Override
            public boolean onDoubleTapEvent(MotionEvent e) {
                return false;
            }
        });
    }

    /** 该面板的「原始大小」基准倍率（按长度适配 = 1.0；按宽度适配 = applySyncPanelScale 算出的 base）。 */
    private float getSyncPhotoBaseScale(PhotoView photo) {
        return (photo == syncCompareOriginalImage) ? syncOriginalBaseScale : syncCompareBaseScale;
    }

    /** 单击还原：把该面板缩放动画恢复到当前档位基准倍率（原始大小）。 */
    private void resetSyncPhotoZoom(PhotoView photo) {
        if (photo == null) return;
        photo.setScale(getSyncPhotoBaseScale(photo),
                photo.getWidth() / 2f, photo.getHeight() / 2f, true);
    }

    /** 切换适配档位（0=按长度 / 1=按宽度）：两个面板一起重设基准倍率 + 刷新控制条文案/底色。 */
    private void setSyncFitMode(int mode) {
        syncFitMode = (mode == 1) ? 1 : 0;
        applySyncFitLayout();
        applySyncControlsStyle();
    }

    /**
     * 触摸点是否落在同步比较控制条（贴分割线中点的一组小按钮）内。
     * <p>抽成方法是因为两处都要用：① dispatchTouchEvent 里「命中控制条就交给系统派发」；
     * ② 分割线 DOWN 判定里要排除控制条，否则比例到极值时按钮点击会被分割线吞掉。</p>
     */
    private boolean isTouchInSyncControls(float x, float y) {
        return syncCompareControls != null
                && syncCompareControls.getVisibility() == View.VISIBLE
                && isPointInView(x, y, syncCompareControls);
    }

    /** 触摸点是否落在分割线触摸带上（窗口坐标系，与 dispatchTouchEvent 的坐标同基准）。 */
    private boolean isTouchInSyncDivider(float x, float y) {
        View divider = syncCompareDivider;
        if (divider == null || divider.getVisibility() != View.VISIBLE) return false;
        if (divider.getWidth() <= 0 || divider.getHeight() <= 0) return false;
        int[] location = new int[2];
        divider.getLocationInWindow(location);
        return x >= location[0] && x <= location[0] + divider.getWidth()
                && y >= location[1] && y <= location[1] + divider.getHeight();
    }

    /**
     * 触摸点是否落在分屏页码标签上（窗口坐标系，与 dispatchTouchEvent 的坐标同基准）。
     * <p>标签紧贴分割线（距线 2dp）会压进 36dp 分割线触摸带，dispatchTouchEvent 用它把
     * 落在标签上的整段手势吞掉：不触发「轻点分割线互换」，也不穿透成翻页 / 面板单击。</p>
     * <p>★{@code !isTouchInSyncControls(x, y)}：分割比例到 0.2/0.8 极值时标签可能与贴分割线的
     * 控制条按钮组重叠，命中控制条就不把这一下算作「落在标签上」，按钮点击优先（标签不吞按钮触摸）。</p>
     */
    private boolean isTouchOnSyncPageLabel(float x, float y) {
        return syncCompareEnabled
                && !isTouchInSyncControls(x, y)
                && (isPointInView(x, y, syncPageLabelFirst)
                || isPointInView(x, y, syncPageLabelSecond));
    }

    /**
     * 把 Activity 坐标系的事件转成「面板局部坐标」后再派发给该面板的 PhotoView。
     *
     * <p>★直接 {@code photo.dispatchTouchEvent(event)} 虽然能让双击 / 捏合 / 拖动跑起来，但
     * PhotoView 用的是事件自身的 x/y 做缩放焦点，而第二块面板的原点在 (0, splitPx) 或
     * (splitPx, 0)，焦点会被整体平移一个分屏尺寸，放大锚点就跑偏了。这里用一份拷贝做偏移，
     * 原事件保持不动（Activity 自己的九宫格 / 横滑翻页判定仍用窗口坐标）。</p>
     */
    private void dispatchSyncTouchToPhoto(PhotoView photo, MotionEvent event) {
        if (photo == null || event == null) return;
        View panel = (photo == syncCompareOriginalImage)
                ? syncCompareOriginalPanel : syncCompareComparePanel;
        float dx = 0f;
        float dy = 0f;
        if (panel != null) {
            int[] loc = new int[2];
            panel.getLocationInWindow(loc);
            dx = loc[0];
            dy = loc[1];
        }
        if (dx == 0f && dy == 0f) {
            photo.dispatchTouchEvent(event);
            return;
        }
        MotionEvent local = MotionEvent.obtain(event);
        local.offsetLocation(-dx, -dy);
        photo.dispatchTouchEvent(local);
        local.recycle();
    }

    /** 同步比较：按窗口坐标找落点所在面板的 PhotoView（不在两个面板内返回 null）。 */
    private PhotoView findSyncPhotoAt(float x, float y) {
        if (syncCompareOriginalPanel != null
                && isPointInView(x, y, syncCompareOriginalPanel)) {
            return syncCompareOriginalImage;
        }
        if (syncCompareComparePanel != null
                && isPointInView(x, y, syncCompareComparePanel)) {
            return syncCompareCompareImage;
        }
        return null;
    }

    /** 窗口坐标是否落在同步比较的「对比漫画」面板上（未分屏 / 面板为空时恒 false）。 */
    private boolean isSyncPointInComparePanel(float x, float y) {
        return syncCompareComparePanel != null
                && isPointInView(x, y, syncCompareComparePanel);
    }

    /** 对比漫画翻下一页（仅「同步翻页」关闭时由对比面板的手势触发）。 */
    private void syncCompareNextPage() {
        syncCompareStepPage(1);
    }

    /** 对比漫画翻上一页（仅「同步翻页」关闭时由对比面板的手势触发）。 */
    private void syncComparePrevPage() {
        syncCompareStepPage(-1);
    }

    /**
     * 只翻对比漫画面板：改独立页码 {@link #syncComparePageIndex} 后重刷内容
     * （loadSyncImageInto / renderSyncPdfAsync 只重载对比面板）。
     * <p>★绝不碰主漫画：currentPageIndex / ViewPager2 / 页码信息 / 进度条全部保持原样。</p>
     */
    private void syncCompareStepPage(int delta) {
        if (!syncCompareEnabled || syncPagingEnabled) return;
        if (compareComic == null) return;
        int total = compareComic.getTotalPages();
        if (total <= 0) return;
        int cur = (syncComparePageIndex < 0)
                ? Math.max(0, Math.min(currentPageIndex, total - 1))
                : syncComparePageIndex;
        int target = cur + delta;
        if (target < 0 || target >= total) return;   // 到头了：不循环，也不动主漫画
        syncComparePageIndex = Math.max(0, Math.min(target, total - 1));
        updateSyncComparePages();
        // 只翻对比面板这条路径不经过 updatePageInfo()，标签必须在这里单独刷一次，
        // 否则对比图已换页、对比侧标签还停在旧页号
        updateSyncPageLabels();
    }

    /**
     * 解析「对比面板当前应显示的页」——两窗共用的唯一出页口径。
     *
     * <p>「同步翻页」开 = <b>锚点式同步</b>：页码差恒定
     * （{@code 对比页 = 锚点对比页 + (主漫画当前页 - 锚点主漫画页)}，再夹到对比漫画页数内）；
     * 锚点缺失时就地按当前两窗页码建锚（只在无锚可依时发生一次）。</p>
     * <p>「同步翻页」关 = 用对比海报自己的独立页码 {@link #syncComparePageIndex}。</p>
     *
     * @return 目标页（已 clamp 到对比漫画页数内）；-1=对比漫画无有效页（未就绪 / 页数为 0）。
     */
    private int resolveSyncComparePage() {
        // ★必须留在建锚之前：对比漫画对象还没就绪时直接返回 -1，
        //   否则会把「还没真正显示过的对比页」当成锚点记下来
        if (compareComic == null) return -1;
        int totalCompare = compareComic.getTotalPages();
        if (totalCompare <= 0) return -1;
        int cur = currentClampedMainPage();
        if (!syncPagingEnabled) {
            if (syncComparePageIndex < 0) {
                syncComparePageIndex = Math.min(cur, totalCompare - 1);
            }
            return Math.max(0, Math.min(syncComparePageIndex, totalCompare - 1));
        }
        if (syncPagingAnchorMain < 0) {
            syncPagingAnchorMain = cur;
        }
        if (syncPagingAnchorCompare < 0) {
            // 锚点对比页缺失：已有的独立页码优先（关开关期间可能单独翻过对比面板），否则按主漫画当前页兜底
            int base = (syncComparePageIndex >= 0)
                    ? syncComparePageIndex
                    : Math.min(cur, totalCompare - 1);
            syncPagingAnchorCompare = Math.max(0, Math.min(base, totalCompare - 1));
        }
        int target = syncPagingAnchorCompare + (cur - syncPagingAnchorMain);
        return Math.max(0, Math.min(target, totalCompare - 1));
    }

    /**
     * 按当前页码刷新同步比较两个面板的内容（主线程）。
     *
     * <p>入口：进入同步比较、翻页（{@link #updatePageInfo}）、对比漫画对象就绪
     * （{@link #onCompareThumbnailReady}）。内容指纹（path@pageIndex）相同则跳过重复加载。</p>
     */
    private void updateSyncComparePages() {
        if (!syncCompareEnabled || comic == null
                || syncCompareOverlay == null || syncCompareOriginalImage == null) {
            return;
        }
        int total = comic.getTotalPages();
        int page = Math.max(0, Math.min(currentPageIndex, Math.max(0, total - 1)));
        // 解码目标宽：取两块面板宽度的较大者（横屏时面板宽只有 overlayW 的一半，
        // 用 overlayW 会按 2 倍宽解码，纯属浪费内存与解码时间）；面板还没布局时退回 overlayW / 屏幕宽。
        int targetWidth = 0;
        if (syncCompareOriginalPanel != null) {
            targetWidth = Math.max(targetWidth, syncCompareOriginalPanel.getWidth());
        }
        if (syncCompareComparePanel != null) {
            targetWidth = Math.max(targetWidth, syncCompareComparePanel.getWidth());
        }
        if (targetWidth <= 0) {
            targetWidth = (syncOverlayW > 0)
                    ? syncOverlayW : getResources().getDisplayMetrics().widthPixels;
        }
        if (targetWidth < 1) targetWidth = 1;

        // ---------- 原漫画面板 ----------
        // 先取图片列表：key 里带上「当前索引对应的路径」。图片漫画删除当前页后，同一索引
        // 指向的文件已经变了 → key 变化 → 面板会重刷（否则会一直显示被删掉的那一页）。
        // PDF 时该项是 PDF 文件路径（非 0 页取不到则为空串），仍靠 page 区分页。
        List<String> paths = comic.getImagePaths();
        final String pageItem = (paths != null && page >= 0 && page < paths.size())
                ? paths.get(page) : "";
        final String originalKey = comic.getPath() + "@" + page + "@" + pageItem;
        if (!originalKey.equals(syncOriginalKey)) {
            syncOriginalKey = originalKey;
            // 换页：新图就绪后由 loadSyncImageInto / renderSyncPdfAsync 按当前档位重设基准倍率
            // （PhotoView 换图会 resetMatrix()，缩放自然回到基准，这里不再手工滚动面板）
            final int seq = ++syncOriginalRequestSeq;
            if (comic.isPdf()) {
                // PDF：imagePaths 的第 0 项就是 PDF 文件本身，后台渲染成位图
                String pdfPath = (paths != null && !paths.isEmpty()) ? paths.get(0) : null;
                if (pdfPath == null || pdfPath.isEmpty()) {
                    clearSyncImage(syncCompareOriginalImage);
                } else {
                    renderSyncPdfAsync(pdfPath, page, targetWidth, seq, originalKey, true);
                }
            } else {
                String imagePath = (paths != null && page >= 0 && page < paths.size())
                        ? paths.get(page) : null;
                if (imagePath == null || imagePath.isEmpty()) {
                    clearSyncImage(syncCompareOriginalImage);
                } else {
                    loadSyncImageInto(syncCompareOriginalImage,
                            true, originalKey, imagePath, targetWidth);
                }
            }
        }

        // ---------- 对比漫画面板 ----------
        if (syncCompareCompareImage == null) return;
        if (compareComic == null) {
            // 对比漫画对象还没建出来：触发一次后台加载后先清空，就绪后会自动回来
            clearSyncImage(syncCompareCompareImage);
            syncCompareKey = "";
            if (compareComicPath != null && !compareComicPath.isEmpty()
                    && compareExecutor != null && !syncCompareLoadPending) {
                syncCompareLoadPending = true;
                loadCompareThumbnail(compareComicPath, compareGeneration);
            }
            return;
        }
        // 对比面板页码：统一由 resolveSyncComparePage() 出页 ——
        // 开关开=锚点式同步（两窗页码差恒定，不再把对比页对齐成主漫画页号）；
        // 开关关=对比漫画自己的独立页码（点/滑对比面板只翻它，主漫画页码一概不动）
        int comparePage = resolveSyncComparePage();
        if (comparePage < 0) {
            // 对比漫画没有有效页（未就绪 / 页数为 0）
            clearSyncImage(syncCompareCompareImage);
            syncCompareKey = "";
            return;
        }
        // 开关开 / 关两种状态都写回：关开关时画面停在当前这一页，再开启时以它为定锚基准
        syncComparePageIndex = comparePage;
        final String compareKey = compareComicPath + "@" + comparePage;
        if (compareKey.equals(syncCompareKey)) return;
        syncCompareKey = compareKey;
        // 换页：对比面板的缩放复位同样由装载回调按当前档位负责（原漫画面板不动）
        final int compareSeq = ++syncCompareRequestSeq;
        List<String> comparePaths = compareComic.getImagePaths();
        if (compareComic.isPdf()) {
            String pdfPath = (comparePaths != null && !comparePaths.isEmpty()) ? comparePaths.get(0) : null;
            if (pdfPath == null || pdfPath.isEmpty()) {
                clearSyncImage(syncCompareCompareImage);
            } else {
                renderSyncPdfAsync(pdfPath, comparePage, targetWidth, compareSeq, compareKey, false);
            }
        } else {
            String imagePath = (comparePaths != null && comparePage >= 0 && comparePage < comparePaths.size())
                    ? comparePaths.get(comparePage) : null;
            if (imagePath == null || imagePath.isEmpty()) {
                clearSyncImage(syncCompareCompareImage);
            } else {
                loadSyncImageInto(syncCompareCompareImage,
                        false, compareKey, imagePath, targetWidth);
            }
        }
    }

    /**
     * 把一张图片装进同步比较面板（Glide，目标宽度按分屏宽度解码以省内存）。
     * <p>★图片就绪后必须按当前档位重设本面板基准倍率：{@code PhotoView.setImageDrawable} 会
     * resetMatrix() 把额外缩放归 1，不补这一次「按宽度适配」就看不出来。</p>
     */
    private void loadSyncImageInto(final PhotoView target, final boolean original,
                                   final String key, String path, int targetWidth) {
        if (target == null || path == null || path.isEmpty()) return;
        // 换页先清掉上一页的图：否则新图加载期间还显示旧页，看起来像「闪错页」
        target.setImageDrawable(null);
        try {
            Glide.with(this)
                    .load(path)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .override(Math.max(1, targetWidth), Target.SIZE_ORIGINAL)
                    .listener(new com.bumptech.glide.request.RequestListener<Drawable>() {
                        @Override
                        public boolean onLoadFailed(
                                com.bumptech.glide.load.engine.GlideException e, Object model,
                                com.bumptech.glide.request.target.Target<Drawable> t,
                                boolean isFirstResource) {
                            return false;
                        }

                        @Override
                        public boolean onResourceReady(Drawable resource, Object model,
                                                       com.bumptech.glide.request.target.Target<Drawable> t,
                                                       com.bumptech.glide.load.DataSource dataSource,
                                                       boolean isFirstResource) {
                            // ★post 一拍：此刻 Glide 还没把 drawable 写进 ImageView，
                            //   直接重算基准倍率会读到上一张图的尺寸
                            target.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (isFinishing() || isDestroyed()) return;
                                    if (!syncCompareEnabled) return;
                                    // 与 PDF 分支同口径：过期回调不得误改面板
                                    if (original) {
                                        if (key == null || !key.equals(syncOriginalKey)
                                                || target != syncCompareOriginalImage) {
                                            return;
                                        }
                                    } else {
                                        if (key == null || !key.equals(syncCompareKey)
                                                || target != syncCompareCompareImage) {
                                            return;
                                        }
                                    }
                                    // 只重设「这张图所属」的面板：换图后 PhotoView 已把额外缩放归 1，
                                    // 这里按当前档位把基准倍率补回来（视觉上回到基准视角）
                                    if (original) {
                                        applySyncPanelScale(syncCompareOriginalPanel, syncCompareOriginalImage);
                                    } else {
                                        applySyncPanelScale(syncCompareComparePanel, syncCompareCompareImage);
                                    }
                                }
                            });
                            return false;
                        }
                    })
                    .into(target);
        } catch (Exception e) {
            Log.e(TAG, "ReaderActivity: 加载同步比较图片失败 - 路径: " + path, e);
        }
    }

    /**
     * 后台渲染同步比较用的 PDF 页面位图，回主线程贴到对应面板。
     *
     * @param pdfPath     PDF 文件路径
     * @param pageIndex   目标页（0-based）
     * @param targetWidth 期望渲染宽度（分屏宽度）
     * @param seq         本次加载令牌（过期回调据此丢弃）
     * @param key         内容指纹（与当前 key 不一致即丢弃）
     * @param original    true=原漫画面板，false=对比漫画面板
     */
    private void renderSyncPdfAsync(final String pdfPath, final int pageIndex, final int targetWidth,
                                    final int seq, final String key, final boolean original) {
        ExecutorService executor = compareExecutor;
        if (executor == null) {
            executor = Executors.newSingleThreadExecutor();
            compareExecutor = executor;
        }
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    Bitmap rendered = null;
                    try {
                        rendered = renderPdfSyncPage(pdfPath, pageIndex, targetWidth);
                    } catch (Exception e) {
                        Log.e(TAG, "ReaderActivity: 渲染同步比较 PDF 页面失败 - 路径: " + pdfPath, e);
                    }
                    final Bitmap result = rendered;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            if (!syncCompareEnabled) return;
                            PhotoView target;
                            if (original) {
                                if (seq != syncOriginalRequestSeq) return;
                                if (!key.equals(syncOriginalKey)) return;
                                target = syncCompareOriginalImage;
                            } else {
                                if (seq != syncCompareRequestSeq) return;
                                if (!key.equals(syncCompareKey)) return;
                                target = syncCompareCompareImage;
                            }
                            if (target == null) return;
                            if (result == null) {
                                target.setImageDrawable(null);
                                return;
                            }
                            // ★PhotoView.setImageBitmap 会 resetMatrix() 把额外缩放归 1，
                            //   所以必须贴图之后再按当前档位重设本面板基准倍率
                            target.setImageBitmap(result);
                            if (original) {
                                applySyncPanelScale(syncCompareOriginalPanel, syncCompareOriginalImage);
                            } else {
                                applySyncPanelScale(syncCompareComparePanel, syncCompareCompareImage);
                            }
                        }
                    });
                }
            });
        } catch (Exception e) {
            // 线程池已关闭（Activity 正在销毁）：忽略即可
            Log.e(TAG, "ReaderActivity: 提交同步比较 PDF 渲染任务失败", e);
        }
    }

    /**
     * 用 {@link PdfRenderer} 把 PDF 指定页渲染成同步比较用的位图（白纸底色）。
     *
     * @param pdfPath     PDF 文件路径
     * @param pageIndex   目标页（0-based，越界自动裁剪）
     * @param targetWidth 期望渲染宽度（像素）
     * @return 位图；文件不存在 / 渲染失败返回 null（调用方清空面板）
     */
    private Bitmap renderPdfSyncPage(String pdfPath, int pageIndex, int targetWidth) {
        ParcelFileDescriptor descriptor = null;
        PdfRenderer renderer = null;
        PdfRenderer.Page page = null;
        try {
            File file = new File(pdfPath);
            if (!file.isFile()) return null;
            descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(descriptor);
            int pageCount = renderer.getPageCount();
            if (pageCount <= 0) return null;
            int index = Math.max(0, Math.min(pageIndex, pageCount - 1));
            page = renderer.openPage(index);
            if (page.getWidth() <= 0 || page.getHeight() <= 0) return null;
            int[] size = PdfUtils.fitPageBitmapSize(page.getWidth(), page.getHeight(),
                    Math.max(1, targetWidth));
            if (size == null || size.length < 2 || size[0] <= 0 || size[1] <= 0) return null;
            Bitmap bitmap = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
            // PDF 是白纸：先擦成白色，避免透明像素在深色背景上变成黑底
            bitmap.eraseColor(Color.WHITE);
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bitmap;
        } catch (Exception e) {
            Log.e(TAG, "ReaderActivity: 渲染同步比较 PDF 页面失败 - 路径: " + pdfPath, e);
            return null;
        } finally {
            if (page != null) {
                try {
                    page.close();
                } catch (Exception e) {
                    Log.e(TAG, "ReaderActivity: 关闭同步比较 PDF 页面失败", e);
                }
            }
            if (renderer != null) {
                try {
                    renderer.close();
                } catch (Exception e) {
                    Log.e(TAG, "ReaderActivity: 关闭同步比较 PDF 渲染器失败", e);
                }
            }
            if (descriptor != null) {
                try {
                    descriptor.close();
                } catch (Exception e) {
                    Log.e(TAG, "ReaderActivity: 关闭同步比较 PDF 文件描述符失败", e);
                }
            }
        }
    }
}