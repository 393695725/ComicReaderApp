package com.comicreader.activities.ebook;

import com.comicreader.R;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Build.VERSION;
import android.text.Editable;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.SpannableString;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.Layout.Alignment;
import android.text.style.LeadingMarginSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.View.MeasureSpec;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AbsListView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Filter;
import android.widget.Filterable;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import com.comicreader.models.ebook.EbookBookmark;
import com.comicreader.models.ebook.TxtBook;
import com.comicreader.utils.FileUtils;
import com.comicreader.utils.GlassDialogs;
import com.comicreader.utils.ebook.EbookSettings;
import com.comicreader.utils.ebook.TxtLibraryManager;
import com.comicreader.utils.ebook.TocRuleInfer;
import com.comicreader.utils.ebook.TocRuleStore;
import com.comicreader.utils.ebook.TxtParser;
import com.comicreader.utils.ebook.tts.TtsSession;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;

public class EbookReaderActivity extends AppCompatActivity {
   public static final String EXTRA_PATH = "ebook_path";
   private String bookPath;
   private TxtBook book;
   private TxtParser.TxtContent content;
   private EbookSettings settings;
   private TxtLibraryManager lib;
   private WebView webView;
   private ViewPager2 pager;
   private TextView titleView;
   private TextView statsView;
   private TextView progressText;
   private TextView pageText;
   private EbookMarqueeTextView chapterView;
   private SeekBar seek;
   private ImageButton prevChapterBtn;
   private ImageButton nextChapterBtn;
   private long totalChars;
   private long currentCharOffset;
   private float currentFrac;
   private boolean restoring;
   private float restoreTargetFrac;
   private long restoreTargetOffset = -1L;
   private boolean switchingMode;
   private Runnable pendingOffsetQuery;
   /** 上次向 DOM 精确问位的时刻（滚动中做「首沿节流」，惯性期间也能保持章节名跟手）。 */
   private long lastExactQueryMs = 0L;
   /** 该 chunk 的高度是否已由 DOM 真实 .ck 校准过；已校准的不再被 #measure 离屏估值覆盖。 */
   private boolean[] chunkCalibrated;
   /** 最近一次「上/下一章」跳到的章号；用于坐标仍有残差时也能保证每点一次必进一章。 */
   private int lastNavChapter = -1;
   /** 跳转落位冻结期：此刻之前不让插值粗估回写 currentCharOffset，避免顶部章节名闪错章。 */
   private long jumpSettleUntilMs = 0L;
   /** OFF_EXACT 日志节流（1s 一条），用于核对「DOM 精确值 vs 旧插值」的偏差。 */
   private long lastOffLogMs = 0L;
   /**
    * 最近一次由 DOM 精确问位得到的全局偏移；-1 表示暂无可信值。
    * 顶栏章节名 / 上下章按钮 / 目录高亮 / 书签 / 续读保存都只认它，**不认滚动插值**：
    * 插值稳定落后真实位置 200~400 字，正好够在章首附近把顶栏刷成上一章（拖动时闪一下又跳回来）。
    */
   private long exactCharOffset = -1L;
   /** DOM 精确值与插值粗估的固定偏差（dom - interp）；滚动中用它把粗估拉近真实值，进度条才不会跳。 */
   private long offsetBias = 0L;
   /** 连续问位失败次数：偶发失败保留旧精确值，连续 3 次才退回插值，避免单次抖动引起章节名闪跳。 */
   private int exactFailStreak = 0;
   private int webMaxScroll = 0;
   private int webScrollY = 0;
   private View contentView;
   /** 内容区最顶部常驻信息行：左「本章标题」右「当前页/总页数」（见 ebook_activity_reader.xml） */
   private View headerBar;
   private View bodyView;
   private TextView headerChapter;
   private TextView headerPage;
   /** 信息行最近一次真正 setText 的内容：滚动中每帧都会刷新，文本没变就不再 setText（省掉无谓重排） */
   private String lastHeaderChapterText;
   private String lastHeaderPageText;
   /** 顶部/底部栏（覆盖层，见 ebook_activity_reader.xml）：显隐不影响内容区尺寸 */
   private View topBar;
   private View bottomBar;
   /** 顶/底栏当前是否可见。默认 false（进入阅读只显示正文），点击内容区九宫格中间格唤出 */
   private boolean barsVisible = false;
   private List<Integer> pageStartChars = new ArrayList();
   private List<int[]> chapterHeadCache = new ArrayList();
   private static final int CHUNK_CHARS = 204800;
   private static final long LARGE_CHARS = 3145728L;
   private View loadingView;
   private TextView loadingText;
   /**
    * 加载遮罩里的「改用滚动模式打开」（布局里默认 gone）。
    * ★只服务一种情形：**几百万字的大书首开要整本排版**，几十秒里屏幕上只有一个转圈，
    * 用户分不清是在算还是已经死了。走够久就把这条出路亮出来，点了立刻能读。
    */
   private TextView loadingAction;
   /** 到点亮出兜底入口；hideLoading / 切模式时撤掉，避免书已经能读了还挂着按钮。 */
   private final Runnable loadingFallbackTask = () -> {
      // 加载态迟迟不撤＝要么在解析（首次打开的大书），要么在整本排版：把现场参数记下来，用户随手一贴就能定位
      Log.d("EbookPerf", "LOADING_SLOW pageMode=" + (this.settings == null ? -1 : this.settings.pageMode)
              + " paging=" + this.pagePaging + " pct=" + this.pagePagingPct + " chars=" + this.totalChars);
      if (this.loadingAction != null) {
         // ★两阶段两条出路，别让用户对着转圈干等：
         //   正文还没解析出来（content == null）→ 换滚动模式也没正文可显示，唯一有意义的是关掉这本书；
         //   正文已就绪、卡在整本排版 → 放弃排版改用只渲染可视窗口的滚动模式，几百万字也是秒开。
         boolean parsing = this.content == null;
         if (parsing && this.loadingText != null) {
            // 到这一步说明不是「一书千章的常规书」，而是真的在读一个很大的文件：把话说明白
            this.loadingText.setText(R.string.ebook_loading_parsing);
         }

         this.loadingAction.setText(parsing
                 ? "解析太慢？点此关闭本书"
                 : "点此改用滚动模式打开");
         this.loadingAction.setVisibility(0);
      }
   };
   private static final int CHANGE_WINDOW = 0;
   private static final int CHANGE_STYLE = 1;
   private static final int CHANGE_LAYOUT = 2;
   private static final int CHANGE_MODE = 3;
   private static final int TAP_FULL = 0;
   private static final int TAP_LR = 1;
   private static final int TAP_OFF = 2;
   private File kaiFontCacheFile;
   private Typeface kaiTypeface;
   private Handler applyHandler;
   private Runnable pendingApply;
   private Runnable pendingSave;
   private int pendingLevel = -1;
   private volatile int paginateToken;
   private int contentToken;
   private int paginateWaits;
   /**
    * 分页任务进行中 + 最近一次进度百分比（-1 = 无进度）。
    * 几 MB 书全文排版要数秒，这期间顶部信息行的页码槽显示「分页中 N%」，
    * 否则用户看到的是「改了字号半天没反应」（页表没换、页码还停在旧值）。
    */
   private boolean pagePaging = false;
   private int pagePagingPct = -1;
   private static final String TAG = "EbookPerf";
   /**
    * 性能/定位诊断日志总开关。
    * 编译期常量 false —— javac 会把 {@code if (PERF_LOG) ...} 整块判为死代码消除掉，
    * 连里面的字符串拼接都不会进 APK，线上零开销。排查窗口化渲染 / 章节定位问题时改成 true 即可全开，
    * 然后 {@code adb logcat -s EbookPerf}。
    */
   private static final boolean PERF_LOG = false;
   private long tLoadStartMs = 0L;
   private long tJumpStartMs = 0L;
   /** 解析开始时刻：只用于给 PARSE_DONE 报一个真实耗时（卡书诊断时看一眼就知道是解析慢还是排版慢）。 */
   private long tParseStartMs = 0L;
   // ===== 连续滚动「窗口化渲染」字段 =====
   // 单块 128K 字符 -> base64 后单次 evaluateJavascript 约 512KB，远低于 Binder 事务上限
   private static final int SCROLL_CHUNK = 131072;
   private static final int WIN_CHUNKS = 5;    // 窗口内常驻块数
   /** 章首吸附阈值（字符）：约屏幕上缘四分之一屏的文字量，见 navChapterIndex。 */
   private static final long CHAP_SNAP_CHARS = 150L;
   /**
    * 目标块前面预留的块数。
    * ★它是「打开耗时」的直接乘数：窗口块必须**按文档顺序逐块 append**，而首屏只要渲染到
    * 「包含续读位置的那一块」就能定位（见 {@code appendWindowChunk} 的 readyAt）——
    * 预留 1 块 = 首屏最多等 2 块 DOM 插入完成。预留越少打开越快，
    * 代价是向上滚动要靠 shiftWindow 现场补块（有缓冲，正常手感无感）。
    */
   private static final int WIN_LEAD = 1;
   private List<int[]> chunkRanges;
   private float[] chunkHeights;
   private float[] chunkTop;
   private int chunkCount = 0;
   private int winStart = 0;
   private int winEnd = 0;
   private long windowBaseOffset = 0L;
   private long windowEndOffset = 0L;
   private float windowPadTop = 0.0F;
   private float totalHeight = 0.0F;
   private int measureIdx = 0;
   private int measureToken = 0;
   private int winToken = 0;
   private boolean measuring = false;
   private boolean windowReady = false;
   private boolean windowShifting = false;
   private boolean windowRendered = false;
   private long lastUserScrollMs = 0L;
   private long tMeasureStartMs = 0L;
   private Handler uiHandler;
   private Runnable progressRunnable;
   private boolean running;
   private boolean seeking;
   private long readStart;
   private long readMsTotal;
   private boolean autoScrolling;
   private Handler autoHandler;
   private Runnable autoRunnable;
   private ImageButton autoScrollBtn;
   // ===== 听书（TTS）=====
   /** 底栏「听书」入口。 */
   private ImageButton ttsBtn;
   /** 右下角听书浮窗：左耳机＝打开面板（同底栏入口），右圆圈叉＝结束听书。只在听书进行中出现。 */
   private View ttsFloat;
   private ImageView ttsFloatOpen;
   private ImageView ttsFloatClose;
   /** 浮窗叉号的红：不用主题色，日夜都要一眼看出「这是结束」。 */
   // 浮窗关闭叉号原为警示红 #D8453C，用户要求阅读页内红色清零，改走与菜单一致的强调蓝
   /** 听书会话：全文 / 当前句 / 播放态都在它手里，Activity 只是观察者。 */
   private TtsSession ttsSession;
   private android.app.Dialog ttsDialog;
   private TextView ttsStatusView;
   /**
    * 当前句预览，**独立一行**。
    * ★与状态行分开是为了让面板高度恒定：两行文字挤在一个 TextView 里时，
    * 「1 行 ↔ 2 行」的切换会让底部弹层每点一次播放/暂停就上下跳一下。
    */
   private TextView ttsSentenceView;
   private TextView ttsPlayView;
   /** 「打开系统语音设置」：只在引擎不可用时出现，给用户一条自己修的路。 */
   private TextView ttsSysView;
   /** 六档语速胶囊，顺序与 {@link #TTS_RATES} 一一对应。 */
   private TextView[] ttsRateChips;
   private static final float[] TTS_RATES = {0.5F, 1.0F, 1.5F, 2.0F, 2.5F, 3.0F};
   /** 四档音色胶囊，顺序与 {@link #TTS_VOICES} 一一对应（原声 / 女声 / 男声 / 童声）。 */
   private TextView[] ttsVoiceChips;
   private static final int[] TTS_VOICES = {
           com.comicreader.utils.ebook.tts.TtsEngine.VOICE_DEFAULT,
           com.comicreader.utils.ebook.tts.TtsEngine.VOICE_FEMALE,
           com.comicreader.utils.ebook.tts.TtsEngine.VOICE_MALE,
           com.comicreader.utils.ebook.tts.TtsEngine.VOICE_CHILD};
   /** POST_NOTIFICATIONS 的请求码（Android 13+ 才有通知栏控制）。 */
   private static final int REQ_NOTIF = 7321;
   /** 面板「回到听书位置」。 */
   private TextView ttsGotoView;
   /** 当前正在念的句子在全文中的范围；start < 0 = 没有可高亮的句子（未开念 / 已结束）。 */
   private long ttsSentStart = -1L;
   private long ttsSentEnd = -1L;
   /** 用户手动翻页偏离听书位置后置真：此后不再自动拉回，由「回到听书位置」恢复。 */
   private boolean ttsDetached = false;
   /** 跟随 / 手动跳页的目标页与时刻：用来把「我们自己翻的」和「用户翻的」分开；-1 = 无。 */
   private int ttsJumpPage = -1;
   private long ttsJumpAtMs;
   /** 断点续听只做一次；分页表没就绪时会留到 bindPagerAdapter 再试。 */
   private boolean ttsResumeDone = false;
   /**
    * 听书回调：播放态 / 句子变化时画面板，并把分页视图跟到当前句所在页（见 applyTtsSentence）。
    */
   private final TtsSession.Callback ttsCallback = new TtsSession.Callback() {
      public void onTtsChanged() {
         // 停止 / 出错回到空闲：高亮必须跟着撤，否则页面上会一直挂着一块旧句子
         if (EbookReaderActivity.this.tts().getState() == TtsSession.STATE_IDLE) {
            EbookReaderActivity.this.clearTtsHighlight();
         }
         EbookReaderActivity.this.refreshTtsFloat();
         EbookReaderActivity.this.refreshTtsPanel();
      }

      public void onTtsSentence(long start, long end, String text) {
         EbookReaderActivity.this.applyTtsSentence(start, end);
         EbookReaderActivity.this.refreshTtsPanel();
      }

      public void onTtsError(String message) {
         EbookReaderActivity.this.refreshTtsPanel();
         FileUtils.makeText(EbookReaderActivity.this, message);
      }

      public void onTtsFinished() {
         EbookReaderActivity.this.refreshTtsPanel();
         FileUtils.makeText(EbookReaderActivity.this, "本书已听完");
      }
   };
   /**
    * 内容区最底部的提示行（**覆盖层**，仅自动滚屏开启期间可见；见布局注释为何不能占位）。
    * 分页模式＝「N 秒后翻页」的倒计时；连续滚动模式没有离散翻页点，只报「自动阅读中」。
    */
   private TextView footerCountdown;
   private TextView progBubble;
   /** 分页模式：下一次自动翻页的绝对时刻（倒计时据此递减）；0 = 尚未排期。 */
   private long autoNextAt;
   /** 倒计时的刷新句柄（只在自动滚屏期间存在，关闭/暂停即摘掉）。 */
   private Runnable countdownRunnable;
   /** 上一次写进倒计时行的文本：不变就不 setText（200ms 一跳，别做无谓重排）。 */
   private String lastCountdownText;
   /**
    * 自动滚屏「自己翻页」的时刻与目标页。用户翻页要重新计时，而自动翻页自身的 setCurrentItem 也会走到
    * onPageSelected —— 用这两个值把两种来源分开：**目标页相同且**时间落在
    * {@link #AUTO_TURN_SELF_WINDOW_MS} 之内的 onPageSelected 才算自动翻页的副作用
    * （它的计时在排期时已重置，不重复重置）。
    * 用「时刻 + 目标页」而不是一个布尔标记：标记万一没等到回调就会永久卡住、把下一次用户翻页也吞掉；
    * 时刻会自己过期、目标页会被下一次翻页改写，天然自愈。
    */
   private long autoTurnAtMs;
   private int autoTurnItem = -1;
   private List<EbookBookmark> bookmarks;
   private FrameLayout readerSettingsPanel;
   /** 设置面板展开时盖在正文上的遮罩（见 showSettingsScrim）：让阅读区「变淡」 */
   private View readerSettingsScrim;
   private TextView seekBubble;
   private boolean readerSettingsVisible = false;
   private SeekBar sbFont;
   private SeekBar sbLine;
   private SeekBar sbPara;
   private SeekBar sbIndent;
   private SeekBar sbMargin;
   private SeekBar sbTopOffset;
   private SeekBar sbBright;
   private SeekBar sbAutoSpeed;
   private TextView tvAutoSpeed;
   private TextView tvTopOffset;
   private SwitchCompat swFollow;
   private SwitchCompat swKeep;
   private LinearLayout segFont;
   private LinearLayout segTheme;
   private LinearLayout segPage;
   private LinearLayout segAlign;
   private LinearLayout segTap;
   private boolean syncingPanel;
   private View.OnTouchListener pageTouch;
   private float tapDownX;
   private float tapDownY;
   private long tapDownTime;
   private int tapSlop;
   /** 顶/底栏可见时的横滑「先收栏」是否已接管本次手势（DOWN 复位）—— 接管后本次手势一律不再翻页。 */
   private boolean swipeHidBars = false;
   /** 本次手势是否已对内容区父链禁用拦截（挡住 ViewPager2 中途把横滑偷去翻页），收尾时配对恢复。 */
   private boolean gestureDisallowedIntercept = false;
   /** 本次手势是否属于「点空白关设置面板」—— DOWN 时定死，避免中途状态翻转导致 MOVE/UP 漏进翻页分支。 */
   private boolean gestureConsumedByPanel = false;
   /**
    * 滚动模式：WebView 自绘选字是否进行中（SEL_JS 经 JavascriptInterface 通知）。
    * 为 true 期间 pageTouch 全程放行 —— 翻页 / 收栏 / 唤栏一律不响应，
    * 选字的扩展与取消全部由 SEL_JS 自理（touchmove 在那里 preventDefault）。
    */
   private volatile boolean webSelActive = false;
   /**
    * 浮动 UI 代际：{@link #hideWebSelUi} 每次自增。JS 桥的 showWebSelUi 是 post 到主线程的，
    * 与「输入事件里同步执行的回撤」存在竞态（输入派发不等消息队列排空）—— 不拦这一道，
    * 取消选中后放大镜会被队列里过期的 show 复活（「没有选中但是有放大镜」的根因之一）。
    */
   private int selGen = 0;
   /** 分页模式：DOWN 时该页 TextView 上是否已有自绘选区（有 = 已进入选字态）。 */
   private boolean selAtDown = false;
   /** 分页模式：本次手势是否正在「滑动扩展选区」（MOVE 超 slop 置位，UP/CANCEL 复位）。 */
   private boolean selDragging = false;
   /** 分页模式拖选的固定锚端：DOWN 点的文字 offset（-1 = 未取到）。 */
   private int selDownOffset = -1;
   /** 分页自绘选字：当前选中页的 TextView；null = 没有选区。 */
   private TextView pageSelTv;
   /** 分页自绘选字：选区在 pageSelTv 文本内的起止 offset（保证 start<=end；-1 = 无）。 */
   private int pageSelStart = -1;
   private int pageSelEnd = -1;
   /** 分页自绘选字：高亮 span 的引用（撤选区按引用摘除，不误伤页面自身样式 span）。 */
   private BackgroundColorSpan pageSelSpan;
   /** 分页长按选字：DOWN 时登记待检测的 TextView / 落点，越界/抬手/取消即撤单。 */
   private TextView pageLongPressTv;
   private float pageLongPressX;
   private float pageLongPressY;
   /** 分页长按选字：本次长按是否已落成选区（UP/CANCEL 据此保留选区而不是当轻点翻页）。 */
   private boolean pageLongPressFired = false;
   /** 边界手柄拖动中：看门狗自愈暂停（位置由 selHandleDrag 持续刷新，不插手）。 */
   private boolean selHandleTouching = false;
   /**
    * 看门狗本轮是否已试过 {@code __selKeep} 自愈：DOM 选区没了但 Java 侧仍认为选字进行中
    * （合成 click / 原生选区 / MIUI 浮窗抢手势等不通知 Java 的清选区路径）。救得回来就不收摊，
    * 救不回来下一轮再看没了才连工具栏/放大镜/手柄一起收。每次 showWebSelUi 复位。
    */
   private boolean selKeepTried = false;
   /** 分页长按选字到点的动作（400ms，与滚动模式 SEL_JS 的长按同款时长）。 */
   private final Runnable pageLongPress = new Runnable() {
      public void run() {
         TextView tv = EbookReaderActivity.this.pageLongPressTv;
         if (tv == null) {
            return;
         }

         EbookReaderActivity.this.pageLongPressTv = null;
         EbookReaderActivity.this.onPageLongPress(tv, EbookReaderActivity.this.pageLongPressX,
               EbookReaderActivity.this.pageLongPressY);
      }
   };
   private static final long AUTO_SCROLL_TICK_MS = 40L;
   private static final int AUTO_SCROLL_SPEED_BASE = 240;
   /**
    * 自动翻页发出 setCurrentItem 后，onPageSelected 多久之内算「自己翻的」。
    * 平滑翻页约 150~300ms 落位，800ms 足够宽裕；两种方向都只影响「要不要多重置一次计时」，
    * 而且还有个「目标页必须对得上」的条件兜着，所以宁可取宽一点。
    */
   private static final long AUTO_TURN_SELF_WINDOW_MS = 800L;
   /** 底部倒计时行的刷新周期：一秒一跳的显示用 200ms 足够跟手，也不至于每帧 setText。 */
   private static final long COUNTDOWN_TICK_MS = 200L;
   private static final float CHAPTER_HEAD_SCALE = 1.3F;

   protected void onCreate(Bundle savedInstanceState) {
      super.onCreate(savedInstanceState);
      this.setContentView(R.layout.ebook_activity_reader);
      this.bookPath = this.getIntent().getStringExtra("ebook_path");
      if (TextUtils.isEmpty(this.bookPath)) {
         this.finish();
      } else {
         this.lib = new TxtLibraryManager(this);
         this.book = this.lib.get(this.bookPath);
         if (this.book == null) {
            this.book = new TxtBook(this.bookPath);
            this.lib.add(this.book);
         }

         this.settings = EbookSettings.loadGlobal(this);
         this.currentCharOffset = this.book.getLastCharOffset();
         this.totalChars = this.book.getTotalChars();
         this.titleView = (TextView)this.findViewById(R.id.ebook_title);
         this.chapterView = (EbookMarqueeTextView)this.findViewById(R.id.ebook_chapter);
         this.statsView = (TextView)this.findViewById(R.id.ebook_stats);
         this.statsView.setOnClickListener((v) -> this.confirmClearReadTime());
         this.progressText = (TextView)this.findViewById(R.id.ebook_progress_text);
         this.pageText = (TextView)this.findViewById(R.id.ebook_page_text);
         this.seek = (SeekBar)this.findViewById(R.id.ebook_seek);
         this.prevChapterBtn = (ImageButton)this.findViewById(R.id.ebook_btn_prev_chapter);
         this.nextChapterBtn = (ImageButton)this.findViewById(R.id.ebook_btn_next_chapter);
         this.prevChapterBtn.setOnClickListener((v) -> this.gotoPrevChapter());
         this.nextChapterBtn.setOnClickListener((v) -> this.gotoNextChapter());
         this.webView = (WebView)this.findViewById(R.id.ebook_webview);
         // 长按选字：消费掉 View 层 long click —— 既挡住 MIUI「文本识别」抢弹，
         // 也禁掉 Chromium 自带选词，改走 SEL_JS 自绘（长按选词 / 滑动扩展 / 浮动复制条）。
         this.webView.setLongClickable(true);
         this.webView.setOnLongClickListener((v) -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            return true;
         });
         this.webView.addJavascriptInterface(new SelJs(), "AndroidSel");
         this.pager = (ViewPager2)this.findViewById(R.id.ebook_pager);
         this.contentView = this.findViewById(R.id.ebook_content);
      this.bodyView = this.findViewById(R.id.ebook_body);
         this.headerBar = this.findViewById(R.id.ebook_reading_header);
         this.headerChapter = (TextView)this.findViewById(R.id.ebook_header_chapter);
         this.headerPage = (TextView)this.findViewById(R.id.ebook_header_page);
         this.topBar = this.findViewById(R.id.ebook_top_bar);
         this.bottomBar = this.findViewById(R.id.ebook_bottom_bar);
         this.progBubble = (TextView)this.findViewById(R.id.ebook_progress_bubble);
         // 顶/底栏默认隐藏：进入阅读只看正文，点击内容区九宫格中间格唤出（与漫画阅读页一致）
         if (this.topBar != null) this.topBar.setVisibility(View.GONE);
         if (this.bottomBar != null) this.bottomBar.setVisibility(View.GONE);
         this.loadingView = this.findViewById(R.id.ebook_loading);
         this.loadingText = (TextView)this.findViewById(R.id.ebook_loading_text);
         this.loadingAction = (TextView)this.findViewById(R.id.ebook_loading_action);
         if (this.loadingAction != null) {
            this.loadingAction.setOnClickListener((v) -> this.onLoadingActionClick());
         }
         this.applyContentBackground();
         this.applyContentTopInset();
         this.showLoading();
         WebSettings ws = this.webView.getSettings();
         ws.setJavaScriptEnabled(true);
         ws.setAllowFileAccess(true);
         ws.setAllowFileAccessFromFileURLs(true);
         ws.setAllowUniversalAccessFromFileURLs(true);
         ws.setBuiltInZoomControls(false);
         ws.setDisplayZoomControls(false);
         ws.setUseWideViewPort(true);
         ws.setLoadWithOverviewMode(true);
         ws.setTextZoom(100);
         this.webView.setHorizontalScrollBarEnabled(false);
         this.webView.setOverScrollMode(2);
         this.webView.setImportantForAccessibility(4);
         this.webView.setWebViewClient(new WebViewClient() {
            public void onPageFinished(WebView view, String url) {
               super.onPageFinished(view, url);
               Log.d("EbookWin", "[WINDBG] PAGE_FINISHED pageMode=" + EbookReaderActivity.this.settings.pageMode
                     + " restoring=" + EbookReaderActivity.this.restoring + " totalChars=" + EbookReaderActivity.this.totalChars);
               if (EbookReaderActivity.this.settings.pageMode == 0) {
                  long loadMs = EbookReaderActivity.this.tLoadStartMs > 0L ? System.currentTimeMillis() - EbookReaderActivity.this.tLoadStartMs : -1L;
                  if (PERF_LOG) Log.d("EbookPerf", "PAGE_FINISHED shellLoadMs=" + loadMs + " restoreTarget=" + EbookReaderActivity.this.restoreTargetOffset + " totalChars=" + EbookReaderActivity.this.totalChars);
                  // 空壳载入完成 ≠ 有字可读：加载态留到首屏窗口真正画出来再撤（见 renderInitialWindow）
                  EbookReaderActivity.this.startWindowing();
               } else if (EbookReaderActivity.this.restoring) {
                  EbookReaderActivity.this.restoreScrollPosition();
               }

            }
         });
         this.webView.getViewTreeObserver().addOnScrollChangedListener(() -> {
            this.lastUserScrollMs = System.currentTimeMillis();
            if (this.settings.pageMode == 0 && this.content != null && this.totalChars > 0L) {
               if (this.chunkCount > 0) {
                  this.maybeShiftWindow();
               }

               if (!this.restoring && !this.switchingMode) {
                  if (this.webMaxScroll <= 0) {
                     this.refreshScrollMetrics((Runnable)null);
                  } else {
                     this.webScrollY = this.webView.getScrollY();
                     float f = this.currentWebFraction();
                     if (this.windowReady && this.windowRendered && this.chunkCount > 0) {
                        // 插值粗估只用于滚动中的进度条即时反馈；章节名一律走 exactCharOffset（见 readingOffset）。
                        // 叠加 offsetBias：插值系统性落后真实位置 200~400 字，不补偿的话进度条会比正文慢半拍。
                        if (System.currentTimeMillis() >= this.jumpSettleUntilMs) {
                           this.currentCharOffset = Math.max(0L, Math.min(this.totalChars,
                                   this.offsetForScrollY() + this.offsetBias));
                        }

                        f = (float)((double)this.currentCharOffset / (double)this.totalChars);
                     } else {
                        this.currentCharOffset = (long)(f * (float)this.totalChars);
                     }

                     this.currentFrac = f;
                     this.updateProgressUI(f);
                     this.scheduleOffsetQuery();
                  }
               }
            }

         });
         this.titleView.setText(this.book.getTitle());
         this.titleView.setSelected(true);
         this.seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
               if (fromUser) {
                  if (EbookReaderActivity.this.statsView != null) {
                     int mins = (int)((EbookReaderActivity.this.readMsTotal + (System.currentTimeMillis() - EbookReaderActivity.this.readStart)) / 60000L);
                     EbookReaderActivity.this.statsView.setText(EbookReaderActivity.this.getString(R.string.ebook_stats, new Object[]{p, mins}));
                  }

                  // 拖动中：悬浮气泡实时显示落点页数，并跟手拇指横向移动
                  EbookReaderActivity.this.updateProgBubble(p);
               }
            }

            public void onStartTrackingTouch(SeekBar s) {
               EbookReaderActivity.this.seeking = true;
               EbookReaderActivity.this.showProgBubble(s.getProgress());
            }

            public void onStopTrackingTouch(SeekBar s) {
               EbookReaderActivity.this.seeking = false;
               EbookReaderActivity.this.hideProgBubble();
               EbookReaderActivity.this.jumpToFraction((float)s.getProgress() / 100.0F);
            }
         });
         this.findViewById(R.id.ebook_back).setOnClickListener((v) -> this.finish());
         this.findViewById(R.id.ebook_btn_toc).setOnClickListener((v) -> this.openToc());
         this.findViewById(R.id.ebook_btn_bookmark).setOnClickListener((v) -> this.openBookmarks());
         this.findViewById(R.id.ebook_btn_search).setOnClickListener((v) -> this.openSearch());
         this.findViewById(R.id.ebook_btn_settings).setOnClickListener((v) -> this.toggleReaderSettings());
         this.autoScrollBtn = (ImageButton)this.findViewById(R.id.ebook_btn_autoscroll);
         this.autoScrollBtn.setOnClickListener((v) -> this.toggleAutoScroll());
         this.autoScrollBtn.setImageResource(R.drawable.ebook_ic_autoscroll);
         this.ttsBtn = (ImageButton)this.findViewById(R.id.ebook_btn_tts);
         if (this.ttsBtn != null) {
            this.ttsBtn.setOnClickListener((v) -> this.onTtsButtonClick());
         }
         // 听书浮窗：左键走**同一条**入口（onTtsButtonClick），右键直接结束整场听书；
         // 颜色在主题里刷，这里只接线 + 刷一次初始态（可能回到本页时后台正念着）。
         this.ttsFloat = this.findViewById(R.id.ebook_tts_float);
         this.ttsFloatOpen = (ImageView)this.findViewById(R.id.ebook_tts_float_open);
         this.ttsFloatClose = (ImageView)this.findViewById(R.id.ebook_tts_float_close);
         if (this.ttsFloatOpen != null) {
            this.ttsFloatOpen.setOnClickListener((v) -> this.onTtsButtonClick());
         }
         if (this.ttsFloatClose != null) {
            this.ttsFloatClose.setOnClickListener((v) -> this.stopTts());
         }
         // ★延后一帧再上色 / 定显隐：onCreate 里此刻还没布局完，插在首屏主链路上只是白占时间
         if (this.ttsFloat != null) {
            this.ttsFloat.post(() -> {
               this.applyTtsFloatTheme();
               this.refreshTtsFloat();
            });
         }
         // 会话回调挂在 Activity 上：Activity 销毁后听书继续，由服务与单例接着跑
         this.ttsSession = TtsSession.get(this);
         this.ttsSession.addCallback(this.ttsCallback);
         this.footerCountdown = (TextView)this.findViewById(R.id.ebook_footer_countdown);
         // 自动滚屏开着时，用户手动翻页（横滑 / 点击翻页 / 目录跳转 / 进度条跳转 / 章节按钮）必须
         // 重新计时。翻页在分页模式下只有 pager 这一个出口，所以只在这里注册一次监听即可
         // （ViewPager2.setAdapter 不会清掉已注册的回调，反复分页也不会叠加）。
         this.pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            public void onPageSelected(int position) {
               EbookReaderActivity.this.onPagerPageSelected(position);
            }
         });
         this.tapSlop = ViewConfiguration.get(this).getScaledTouchSlop();
         this.pageTouch = (v, event) -> {
            int act = event.getAction();
            if (act == 0) {
               // 手势归属在 DOWN 时一次定死：toggleReaderSettings() 会把 readerSettingsVisible 翻成 false，
               // 若每个事件都现查，同一次点击的 MOVE/UP 会漏进翻页分支 —— 关面板顺带翻一页。
               this.gestureConsumedByPanel = this.readerSettingsVisible;
            }

            if (this.gestureConsumedByPanel) {
               if (act == 0) {
                  this.toggleReaderSettings();
               } else if (act == 1 || act == 3) {
                  this.gestureConsumedByPanel = false;
               }

               return true;
            } else if (this.webSelActive && this.settings.pageMode == 0) {
               // 滚动模式自绘选字进行中：翻页 / 收栏 / 唤栏一律不响应，
               // 手势完整放行给 WebView —— 选字的扩展与取消全部由 SEL_JS 自理。
               // ★必须带 pageMode==0：showWebSelUi 是滚动/分页共用的，分页选区显示时
               // webSelActive 同样被置真；这里若不分模式，分页下选中过一次后所有手势都被
               // 放行成「什么都不做」——长按选字 / 滑动扩展 / 轻点撤选集体失效
               // （2026-10-21 第三十一轮实锤）。分页选字由下方 switch 自理。
               return false;
            } else {
               // 「点击翻页」是否开启。关闭时（tapPageTurn==2）边缘区域的手势必须**完整放行**给下游
               // （WebView 长按选词 / 链接、ViewPager2 横滑都依赖它），所以不单独开分支直接 return false，
               // 而是在每个返回值上保持原语义；顶/底栏的唤出/收起与这个开关无关，必须始终可用。
               boolean tapTurnOn = this.settings.tapPageTurn != 2;
               boolean scrollMode = this.settings.pageMode == 0;
               // 阅读区自身要跑长按逻辑（WebView=Chromium 长按选词，分页 TextView=可选中文本），
               // 手势必须完整放行给它；只有兜底落到 pager 上时才由监听器全程消费。
               boolean passDown = v != this.pager;
               switch (act) {
                  case 0:
                     this.tapDownX = event.getX();
                     this.tapDownY = event.getY();
                     this.tapDownTime = System.currentTimeMillis();
                     this.swipeHidBars = false;
                     // 分页选字态登记：DOWN 时该页已有选区 => 本次手势是「滑动扩展选区」而非翻页
                     this.selAtDown = v instanceof TextView && this.hasTextSelection(v);
                     this.selDragging = false;
                     this.selDownOffset = -1;

                     // 分页自绘选字：DOWN 时排一个 400ms 长按检测（越界/抬手/取消即撤单）。
                     // ★不判 selAtDown：已有选区时也登记 —— 与滚动模式 SEL_JS 的 touchstart
                     // 同语义（总登记，到点即替换选区）；想「滑动扩展」的用户会在超 slop 时
                     // 撤单（下方 case 2），不会误触。
                     this.cancelPageLongPress();
                     this.pageLongPressFired = false;
                     if (this.settings.pageMode == 1 && v instanceof TextView) {
                        this.pageLongPressTv = (TextView)v;
                        this.pageLongPressX = event.getX();
                        this.pageLongPressY = event.getY();
                        if (this.uiHandler != null) {
                           this.uiHandler.postDelayed(this.pageLongPress, 400L);
                        }
                     }

                     // 顶/底栏可见时，本次手势不允许 ViewPager2 中途把横滑偷去翻页：
                     // 语义是「横滑＝先收栏、本次不翻页」，收栏后要再滑一次才翻页（与单击收栏同一动画）。
                     // 只在分页模式做：滚动模式没有横滑翻页，且 WebView 还要靠父链拦截做文字选择。
                     if (this.barsVisible && !scrollMode) {
                        this.setDisallowIntercept(v, true);
                     }
                     return tapTurnOn && !passDown;
                  case 2:
                     // 长按检测未落定前越界（超过 slop）即撤单：这是普通翻页手势，不是选字
                     if (this.pageLongPressTv != null
                           && (Math.abs(event.getX() - this.tapDownX) >= (float)this.tapSlop
                               || Math.abs(event.getY() - this.tapDownY) >= (float)this.tapSlop)) {
                        this.cancelPageLongPress();
                     }

                     // ① 已处于选词态（DOWN 时该页已有选区）：任意方向的滑动都用于扩展选区，
                     //    全程消费本次手势 —— 一页都不翻（与滚动模式 SEL_JS 同语义）。
                     if (this.selAtDown && v instanceof TextView) {
                        float smx = Math.abs(event.getX() - this.tapDownX);
                        float smy = Math.abs(event.getY() - this.tapDownY);
                        if (!this.selDragging && (smx >= (float)this.tapSlop || smy >= (float)this.tapSlop)) {
                           this.selDragging = true;
                           this.selDownOffset = this.offsetForPoint((TextView)v, this.tapDownX, this.tapDownY);
                           this.setDisallowIntercept(v, true);
                        }

                        if (this.selDragging) {
                           int off = this.offsetForPoint((TextView)v, event.getX(), event.getY());
                           if (off >= 0) {
                              this.applyDragSelection((TextView)v, off);
                           }

                           return true;
                        }
                     }

                     // ①b 长按刚落成的自绘选区：同样以锚点单侧生长，全程消费不翻页
                     if (this.pageSelTv != null && v == this.pageSelTv) {
                        if (!this.selDragging) {
                           this.selDragging = true;
                           this.setDisallowIntercept(v, true);
                        }

                        int off2 = this.offsetForPoint((TextView)v, event.getX(), event.getY());
                        if (off2 >= 0) {
                           this.applyDragSelection((TextView)v, off2);
                        }

                        return true;
                     }

                     // ② 已被「横滑收栏」接管：吞掉剩余事件，保证本次手势一页都不翻
                     if (this.swipeHidBars) {
                        return true;
                     }

                     // ③ 顶/底栏可见 → 横滑（横向位移先过 slop 且横向占优）只负责收栏
                     if (this.barsVisible && !scrollMode) {
                        float mx = event.getX() - this.tapDownX;
                        float my = event.getY() - this.tapDownY;
                        if (Math.abs(mx) >= (float)this.tapSlop && Math.abs(mx) > Math.abs(my)) {
                           this.swipeHidBars = true;
                           // DOWN 是放行给下游的（WebView / 分页 TextView 要跑长按），中途改成消费
                           // 必须补 CANCEL 复位它的手势状态机，否则长按定时器无人取消会弹复制菜单。
                           if (passDown) {
                              this.cancelChildTouch(v, event);
                           }
                           // 与单击收栏共用同一入口：滑入滑出动画、时长、落点完全一致
                           this.setBarsVisible(false);
                           return true;
                        }
                     }

                     return tapTurnOn && !passDown;
                  case 1:
                     // 「滑动扩展选区」收尾：吞掉 UP 保留选区，绝不翻页
                     if (this.selDragging) {
                        this.selDragging = false;
                        this.selAtDown = false;
                        this.selDownOffset = -1;
                        this.pageLongPressFired = false;
                        this.setDisallowIntercept(v, false);
                        this.hideWebSelMag();
                        return true;
                     }

                     // ① 本次长按刚落成的自绘选区：抬手只保留选区与工具栏，绝不翻页
                     if (this.pageLongPressFired) {
                        this.pageLongPressFired = false;
                        this.selDownOffset = -1;
                        this.setDisallowIntercept(v, false);
                        this.hideWebSelMag();
                        return true;
                     }

                     this.cancelPageLongPress();

                     // ① 分页模式 DOWN 时已有选区、且没进入拖选 ⇒ 这一下撤选中。
                     //    不在此处 return：交给下方公共 tap 判定（686 行起）——轻点则
                     //    clearAllPageSelections + doTapTurn「先撤选再翻页」，与滚动模式
                     //    clearWebSelectionThenTap 完全一致；长按（dt>=400）不翻页。
                     //    （曾在这里 return true 只撤选不翻页，且整段被 528 行放行分支
                     //    挡住成了死代码 —— 2026-10-21 第三十一轮。）
                     this.selAtDown = false;
                     this.setDisallowIntercept(v, false);
                     // ② 滚动模式选字中 ⇒ 这一下只撤销选中（连同浮动工具栏/放大镜），绝不翻页
                     if (this.webSelActive && this.settings.pageMode == 0) {
                        this.exitWebSelection();
                        return true;
                     }

                     if (this.swipeHidBars) {
                        // 本次手势交给「横滑收栏」了：UP 也吞掉，绝不翻页
                        this.swipeHidBars = false;
                        return true;
                     }

                     float dx = Math.abs(event.getX() - this.tapDownX);
                     float dy = Math.abs(event.getY() - this.tapDownY);
                     long dt = System.currentTimeMillis() - this.tapDownTime;
                     if (dx < (float)this.tapSlop && dy < (float)this.tapSlop && dt < 400L) {
                        // ① 顶/底栏已显示 → 点击内容区**任何位置**都收起，且这一下不触发翻页。
                        if (this.barsVisible) {
                           if (passDown) {
                              this.cancelChildTouch(v, event);
                           }
                           this.setBarsVisible(false);
                           return true;
                        }

                        // ② 顶/底栏隐藏 → 只有落在九宫格**中间格**才唤出顶/底栏；其余八格照旧翻页。
                        if (this.isTapInCenterZone(v, event.getX(), event.getY())) {
                           if (passDown) {
                              this.cancelChildTouch(v, event);
                           }
                           this.setBarsVisible(true);
                           return true;
                        }

                        // ③ 其余位置：保持原有语义（关闭点击翻页时完整放行给下游）
                        if (!tapTurnOn) {
                           return false;
                        }

                        // DOWN 已经放行给了阅读区。这里若直接 return true 吞掉 UP，
                        // 下游（Chromium / View）的手势状态机会一直停在「按下中」，长按定时器无人取消，
                        // 约 500ms 后自行判定为长按 —— 表现就是「轻点正文却弹出 复制/分享/全选」。
                        // 必须补发一个 CANCEL 让它复位。
                        if (passDown) {
                           this.cancelChildTouch(v, event);
                        }

                        // 长按选中文字后再轻点：先撤掉选区连同浮动的复制/分享菜单，再执行这一下的翻页。
                        // 这一下**不再被吞掉** —— 取消选中只是前置动作，点击本身照常生效。
                        int dir = this.settings.tapPageTurn == 0 ? 1 : (event.getX() < (float)v.getWidth() / 2.0F ? -1 : 1);
                        if (scrollMode) {
                           this.clearWebSelectionThenTap(dir);   // 异步清完再翻，见方法注释
                        } else {
                           // Selection.removeSelection 是同步的：它触发 Editor 的 span 变化回调，
                           // 那里立刻 stopTextActionMode()，菜单先消失，doTapTurn 才跑。
                           this.clearAllPageSelections();
                           this.doTapTurn(dir);
                        }

                        return true;
                     }

                     return tapTurnOn && !passDown;
                  case 3:
                     // 手势被系统/父级取消：复位状态并恢复父链拦截，避免残留标记影响下一次手势
                     this.selAtDown = false;
                     this.selDragging = false;
                     this.selDownOffset = -1;
                     this.swipeHidBars = false;
                     this.setDisallowIntercept(v, false);
                     this.cancelPageLongPress();
                     this.pageLongPressFired = false;
                     // 自绘选字后系统的放大镜/拖选加速器已不存在，无需再补合成 UP

                     return tapTurnOn && !passDown;
                  default:
                     return tapTurnOn && !passDown;
               }
            }
         };
         this.webView.setOnTouchListener(this.pageTouch);
         this.pager.setOnTouchListener(this.pageTouch);
         this.bookmarks = this.loadBookmarks();
         this.prepareReaderSettingsPanel();
         this.applyWindow();
         this.startParse();
         this.uiHandler = new Handler(Looper.getMainLooper());
         this.autoHandler = new Handler(Looper.getMainLooper());
         this.applyHandler = new Handler(Looper.getMainLooper());
         this.readStart = System.currentTimeMillis();
         this.readMsTotal = this.loadReadMs();
      }
   }

   private void startParse() {
      // 文案沿用原来的「正在加载…」：小书解析是毫秒级，一闪而过，没必要让用户看到「解析」这种内部动作；
      // 只有真的等久了（见下面的 3s 兜底）才升级成「正在解析文本…」，那时用户需要知道卡在哪一步。
      this.setLoadingText(R.string.ebook_loading);
      // 解析是主线程之外的一整趟「读文件 → 探编码 → 解码 → 归行 → 切章」，几百万字的书能跑好几秒。
      // 期间屏幕上只有一个转圈，用户分不清是在算还是已经死了 —— 3 秒还没回来就把退出入口亮出来。
      this.armLoadingFallback(3000L);
      this.tParseStartMs = System.currentTimeMillis();
      (new Thread(() -> {
         try {
            String tocRule = TocRuleStore.load(this, this.bookPath);
            String tocEx = TocRuleStore.loadExclude(this, this.bookPath);
            TxtParser.TxtContent c = TxtParser.parse(new File(this.bookPath), tocRule, tocEx);
            this.runOnUiThread(() -> this.onParsed(c));
         } catch (Throwable t) {
            // ★必须接 Throwable：OOM 这类 Error 不是 Exception，漏掉它解析线程会静悄悄死掉，
            // 界面就永远停在「加载中」——用户看到的就是「书打不开」。
            Log.e(TAG, "解析电子书失败", t);
            final String msg = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            this.runOnUiThread(() -> {
               // 解析期间用户可能已经点「关闭本书」退出（这时解析失败是很可能的：正是它慢才点的）：
               // 别往已销毁的界面上收加载态、更别把"解析失败"弹到已经回到的书架页上。
               if (this.isFinishing() || this.isDestroyed()) {
                  return;
               }
               this.hideLoading();
               FileUtils.makeText(this, "解析失败：" + msg);
            });
         }

      }, "ebook-parse")).start();
   }

   private void onParsed(TxtParser.TxtContent c) {
      // 解析期间用户点了「关闭本书」：Activity 已 finish，别再往已销毁的视图上排内容
      if (this.isFinishing() || this.isDestroyed()) {
         return;
      }

      // ★撤掉解析阶段那条「关闭本书」：正文已就绪，它现在点下去会走 openAsScrollMode
      // （见 onLoadingActionClick 的 content 判空），**文案和行为就对不上了**。
      // 后续排版阶段的兜底由 repaginateAsync 重新 arm（那时文案才是「改用滚动模式」）。
      this.hideLoadingFallback();

      // 阶段日志：卡在加载时先看这一条有没有出现 —— 没有＝解析还没回来，有＝问题在排版/渲染
      Log.d("EbookPerf", "PARSE_DONE chars=" + c.totalChars() + " chapters=" + c.chapters.size()
              + " enc=" + c.encoding + " parseMs=" + (this.tParseStartMs <= 0L ? -1L
              : System.currentTimeMillis() - this.tParseStartMs));
      this.content = c;
      this.chapterHeadCache = chapterHeadsOf(this.content);
      this.totalChars = (long)c.totalChars();
      if (this.book.getChapterCount() == 0) {
         this.lib.updateMeta(this.bookPath, this.book.getTitle(), this.book.getAuthor(), c.encoding, c.chapters.size(), this.totalChars);
         this.book.setChapterCount(c.chapters.size());
         this.book.setEncoding(c.encoding);
         this.book.setTotalChars(this.totalChars);
      }

      this.currentFrac = this.totalChars > 0L ? (float)((double)this.currentCharOffset / (double)this.totalChars) : 0.0F;
      this.applyMode();
      this.startProgressLoop();
      this.updateStats();
      // 断点续听要等这一轮布局 / 分页跑完，稍后再试（分页表没就绪时方法内部会留给 bindPagerAdapter）
      if (this.uiHandler != null) {
         this.uiHandler.postDelayed(() -> this.maybeResumeTts(), 400L);
      }
   }

   private void applyMode() {
      // 模式切换先撤滚动模式的自绘选字：进分页 = 页面即将卸载；回滚动 = shell 整体重载，选区反正会丢
      this.webSelActive = false;
      this.cancelPageLongPress();
      this.pageLongPressFired = false;
      this.selHandleTouching = false;
      this.hideWebSelUi();
      // 分页侧同样要收摊：pager 即将隐藏，旧页 TextView 上的系统选区 / 放大镜不会随
      // visibility 自动消失（放大镜是窗口级 SurfaceControl），在这里统一清掉再切。
      this.clearAllPageSelections();
      if (this.settings.pageMode == 1 && this.webView != null) {
         this.webView.evaluateJavascript("if(window.__selReset&&window.__selHasSel&&window.__selHasSel())window.__selReset();", (ValueCallback)null);
      }

      if (this.content != null) {
         if (this.settings.pageMode == 1) {
            this.restoring = false;
            if (this.switchingMode) {
               this.webView.setVisibility(0);
               this.pager.setVisibility(4);
            } else {
               this.webView.setVisibility(8);
               this.pager.setVisibility(0);
            }

            this.pager.setOffscreenPageLimit(1);
            this.paginateWaits = 0;
            this.repaginateAsync();
         } else {
            if (this.switchingMode) {
               this.pager.setVisibility(0);
               this.webView.setVisibility(4);
            } else {
               this.pager.setVisibility(8);
               this.webView.setVisibility(0);
            }

            this.webView.setBackgroundColor(Color.parseColor(this.themeBg()));
            this.restoreTargetOffset = this.readingOffset();   // 用精确值，别把插值的 200~400 字误差带进重建
            this.restoreTargetFrac = this.totalChars > 0L ? Math.max(0.0F, Math.min(1.0F, (float)((double)this.restoreTargetOffset / (double)this.totalChars))) : 0.0F;
            this.currentFrac = this.restoreTargetFrac;
            this.restoring = true;
            this.webMaxScroll = 0;
            this.webScrollY = 0;
            this.applyContentBackground();
            String css = this.cssCommon();
            int token = ++this.contentToken;
            ++this.measureToken;
            ++this.winToken;
            this.windowReady = false;
            this.windowShifting = false;
            this.windowRendered = false;
            this.chunkCount = 0;
            (new Thread(() -> {
               try {
                  String shell = this.buildScrollShell(css);
                  this.runOnUiThread(() -> {
                     if (token == this.contentToken) {
                        String base = this.kaiFontFileUrl();
                        if (base != null) {
                           base = base.substring(0, base.lastIndexOf(47) + 1);
                        }

                        this.tLoadStartMs = System.currentTimeMillis();
                        this.webView.loadDataWithBaseURL(base, shell, "text/html", "utf-8", (String)null);
                     }
                  });
               } catch (Exception e) {
                  this.runOnUiThread(() -> {
                     this.hideLoading();
                     FileUtils.makeText(this, "加载失败：" + e.getMessage());
                  });
               }

            }, "ebook-html")).start();
            // 兜底撤加载态：首屏链路正常时几百毫秒内就撤了；留 8s 是「万一某环没回调也不把用户永久卡住」。
            // （原设 20s 太长 —— 真出问题时用户干等 20 秒会以为卡死，只能退出重进。）
            if (this.uiHandler != null) {
               this.uiHandler.postDelayed(this::hideLoading, 8000L);
            }
         }

      }
   }

   private String esc(String s) {
      return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
   }

   private Typeface resolveTypeface(int type) {
      if (type == 1) {
         return Typeface.SERIF;
      } else {
         return type == 2 ? this.getKaiTypeface() : Typeface.SANS_SERIF;
      }
   }

   private File ensureKaiFontFile() {
      if (this.kaiFontCacheFile != null && this.kaiFontCacheFile.exists()) {
         return this.kaiFontCacheFile;
      } else {
         File out = new File(this.getCacheDir(), "ebook_fonts/kaiti.ttf");

         try {
            out.getParentFile().mkdirs();
            InputStream in = this.getResources().openRawResource(R.font.kaiti);

            try {
               OutputStream os = new FileOutputStream(out);

               try {
                  byte[] buf = new byte[8192];

                  int n;
                  while((n = in.read(buf)) > 0) {
                     os.write(buf, 0, n);
                  }
               } catch (Throwable var8) {
                  try {
                     os.close();
                  } catch (Throwable var7) {
                     var8.addSuppressed(var7);
                  }

                  throw var8;
               }

               os.close();
            } catch (Throwable var9) {
               if (in != null) {
                  try {
                     in.close();
                  } catch (Throwable var6) {
                     var9.addSuppressed(var6);
                  }
               }

               throw var9;
            }

            if (in != null) {
               in.close();
            }

            this.kaiFontCacheFile = out;
         } catch (Exception var10) {
            this.kaiFontCacheFile = null;
         }

         return this.kaiFontCacheFile;
      }
   }

   private String kaiFontFileUrl() {
      File f = this.ensureKaiFontFile();
      return f != null && f.exists() ? "file://" + f.getAbsolutePath() : null;
   }

   private Typeface getKaiTypeface() {
      if (this.kaiTypeface == null) {
         try {
            this.kaiTypeface = ResourcesCompat.getFont(this, R.font.kaiti);
         } catch (Exception var2) {
            this.kaiTypeface = null;
         }

         if (this.kaiTypeface == null) {
            Typeface sys = Typeface.create("KaiTi", 0);
            this.kaiTypeface = sys != null ? sys : Typeface.SERIF;
         }
      }

      return this.kaiTypeface;
   }

   private String kaiFontFaceStyle() {
      String url = this.kaiFontFileUrl();
      return url != null && !url.isEmpty() ? "<style>@font-face{font-family:'KaiTiRead';src:url('" + url + "');font-display:swap;}</style>" : "";
   }

   private String cssCommon() {
      float density = this.getResources().getDisplayMetrics().density;
      TextPaint tp = new TextPaint(1);
      tp.setTextSize((float)this.settings.fontSize * density);
      tp.setTypeface(this.resolveTypeface(this.settings.fontType));
      Paint.FontMetrics fm = tp.getFontMetrics();
      float lineCssPx = ((fm.descent - fm.ascent) * this.settings.lineSpacing + this.settings.paragraphSpacing * (float)this.settings.fontSize * density) / density;
      String headColor = this.settings.theme == 1 ? "#FFFFFF" : "#000000";
      return "*{box-sizing:border-box;-webkit-box-sizing:border-box;}html{width:100%;}body{margin:0;width:100%;padding:" + this.settings.marginVertical + "px " + this.settings.marginHorizontal + "px;background:" + this.themeBg() + ";color:" + this.themeText() + ";font-family:" + (this.settings.fontType == 1 ? "serif" : (this.settings.fontType == 2 ? "'KaiTiRead','KaiTi','STKaiti',serif" : "sans-serif")) + ";font-size:" + this.settings.fontSize + "px;line-height:" + String.format(Locale.US, "%.2f", lineCssPx) + "px;text-align:" + (this.settings.textAlign == 1 ? "justify" : (this.settings.textAlign == 2 ? "right" : "left")) + ";-webkit-text-size-adjust:100%;word-break:break-word;overflow-wrap:break-word;}#book{white-space:pre-wrap;word-break:break-word;overflow-wrap:break-word;}.ck{overflow:hidden;white-space:pre-wrap;word-break:break-word;overflow-wrap:break-word;}.chap{display:block;font-size:" + String.format(Locale.US, "%.2f", 1.3F) + "em;font-weight:700;line-height:1.5;color:" + headColor + ";margin:" + String.format(Locale.US, "%.1f", (float)this.settings.fontSize * 1.4F) + "px 0 " + String.format(Locale.US, "%.1f", (float)this.settings.fontSize * 0.6F) + "px;}" + ";#book{-webkit-user-select:text;user-select:text;}::selection{background:#2196F3;color:#FFFFFF;}";
   }

   /**
    * 连续滚动模式的自绘选字脚本（随滚动壳 HTML 一起加载）。
    * <p>为什么不用 Chromium 自带长按选词：MIUI 会抢在它前面弹「文本识别」浮窗，
    * 且自带选词只能拖水滴手柄扩展。这里自绘：长按选词（按空白边界取词）→
    * 手指不抬手直接左右/上下滑动即从锚点单侧扩展选区。
    * <p>SEL_JS 只负责「选区本身」：每次创建/扩展/退出都通过 AndroidSel.onSelection /
    * onSelExit 通知 Java 侧，由 Java 在选区上方摆浮动工具栏（复制/取消）、
    * 在手指上方摆放大镜（边界字高亮）—— HTML 内绝对定位浮层在 Chromium 合成/滚动态下
    * 不可靠（实测出现过工具栏不显示），且翻页/切模式/窗口重建时的撤除要统一收口。
    * <p>两个必须项：① touchmove 用 passive:false 注册，否则 document 级默认 passive，
    * preventDefault 会被静默忽略（禁不掉 WebView 滚动）；② 窗口化渲染会整体重写
    * #book 的 DOM（__winClear/Append/Drop…），选区必丢，那些函数里都调了 __selReset。</p>
    *
    * <p>★「取消选中不许有残留」三道闸：① JS 侧 {@code selExit()} 一律通知 Java
    * （不再看 active 标志 —— 标志为假时的清选区路径曾让放大镜成孤儿），touchcancel /
    * 新手势的 touchstart 也走退出；② Java 侧 {@code selGen} 代际校验，丢弃 hide 之后
    * 排队的 show（输入派发不等消息队列排空，取消后放大镜会复活的竞态）；③
    * {@code selWatchdog} 每 400ms 核对 DOM 选区，没了就连工具栏/放大镜/手柄一起收
    * （兜底原生清除 / 页面重载等不通知 Java 的路径）。</p>
    */
   private static final String SEL_JS =          "(function(){ var book=null,timer=null,keepTimer=null,sx=0,sy=0,lx=0,ly=0,moved=false,fired=false,dragOn=false,active=false,cur=null,selScrollY=0; function keepLoop(){if(!active){keepTimer=null;return;}var ks=window.getSelection();var kok=ks&&ks.rangeCount&&selText();if(!kok&&cur&&!dragOn){try{applyRange(cur);notifySel(0,0,-1);}catch(e){}}keepTimer=setTimeout(keepLoop,250);} function keepStart(){if(keepTimer==null&&active)keepLoop();} function keepStop(){if(keepTimer!=null){clearTimeout(keepTimer);keepTimer=null;}} window.__selKeep=function(){if(!active||!cur)return '0';var s=window.getSelection();if(s&&s.rangeCount&&selText())return '1';try{applyRange(cur);}catch(e){return '0';}notifySel(0,0,-1);return '1';}; function B(){if(!book)bo"
         + "ok=document.getElementById('book');return book;} function selText(){var s=window.getSelection();return s&&!s.i"
         + "sCollapsed?s.toString():'';} function isSep(c){var k=c.charCodeAt(0);return k===32||k===9||k===10||k===13||k=="
         + "=12288;} function notifyExit(){if(window.AndroidSel&&window.AndroidSel.onSelExit)window.AndroidSel.onSelExit()"
         + ";} function cmp(n1,o1,n2,o2){if(n1===n2)return o1-o2;var c=n1.compareDocumentPosition(n2);if(c&Node.DOCUMENT_P"
         + "OSITION_FOLLOWING)return -1;if(c&Node.DOCUMENT_POSITION_PRECEDING)return 1;return 0;} function applyRange(rr){"
         + "var s=window.getSelection();s.removeAllRanges();s.addRange(rr);} function ctxOf(node,off){var before='',bound="
         + "'',after='';if(node&&node.nodeType===3){var t=node.nodeValue;var b=off>8?off-8:0;before=t.substring(b,off>0?of"
         + "f-1:0);bound=(off>0&&off<=t.length)?t.charAt(off-1):'';after=t.substring(off,off+8>t.length?t.length:off+8);}r"
         + "eturn [before,bound,after];} function notifySel(x,y,which){var s=window.getSelection();if(!s||!s.rangeCount||!selText()){n"
         + "otifyExit();return;}var rr=s.getRangeAt(0);cur=rr;var rects=rr.getClientRects();var rect=rr.getBoundingClientRect();v"
         + "ar r0=rects&&rects.length?rects[0]:rect;var r1=rects&&rects.length?rects[rects.length-1]:rect;var node=rr.endC"
         + "ontainer,off=rr.endOffset;if(which===0){node=rr.startContainer;off=rr.startOffset+1;}var c=ctxOf(node,off);if(wi"
         + "ndow.AndroidSel&&window.AndroidSel.onSelection)window.AndroidSel.onSelection(selText(),x,y,rect.left,rect.top,"
         + "rect.right,rect.bottom,c[0],c[1],c[2],r0.left,r0.bottom,r1.right,r1.bottom,which);} function selStart(x,y){var"
         + " r=__caret(x,y);if(!r){return false;}var n=r.startContainer;if(!n||n.nodeType!==3){return false;}var t=n.nodeValue"
         + ",L=t.length,o=r.startOffset,s=o,e=o;while(s>0&&!isSep(t.charAt(s-1)))s--;while(e<L&&!isSep(t.charAt(e)))e++;if"
         + "(e<=s)e=Math.min(L,s+1);var rr=document.createRange();rr.setStart(n,s);rr.setEnd(n,e);applyRange(rr);active=true;cur=rr;dragOn=false;selScrollY=window.scrollY||0;keepStart();"
         + "notifySel(x,y,-1);return true;} function moveBound(x,y,which){var s=window.getSelection();if(!s||!s.rangeCo"
         + "unt){return;}var rr=s.getRangeAt(0);var r=__caret(x,y);if(!r||!r.startContainer||r.startContainer.nodeType!==3){r"
         + "eturn;}var cn=r.startContainer,co=r.startOffset;var sn=rr.startContainer,so=rr.startOffset,en=rr.endContainer,e"
         + "o=rr.endOffset;if(which===0){sn=cn;so=co;}else{en=cn;eo=co;}if(cmp(sn,so,en,eo)>0){var tn=sn,to=so;sn=en;so=eo"
         + ";en=tn;eo=to;}var sl=sn.nodeValue?Math.min(sn.nodeValue.length,so):so;var el=en.nodeValue?Math.min(en.nodeValu"
         + "e.length,eo):eo;var nr=document.createRange();nr.setStart(sn,Math.max(0,sl));nr.setEnd(en,Math.max(0,el));appl"
         + "yRange(nr);notifySel(x,y,which);} function selDrag(x,y){var s=window.getSelection();if(!s||!s.rangeCount)retur"
         + "n;var rr=s.getRangeAt(0);var rects=rr.getClientRects();if(!rects||!rects.length)return;var r0=rects[0],r1=rect"
         + "s[rects.length-1];var dl=Math.abs(x-(r0.left+r0.right)/2)+Math.abs(y-(r0.top+r0.bottom)/2);var dr=Math.abs(x-("
         + "r1.left+r1.right)/2)+Math.abs(y-(r1.top+r1.bottom)/2);moveBound(x,y,dl<=dr?0:1);} function selExit(){var s=win"
         + "dow.getSelection();if(s)s.removeAllRanges();active=false;cur=null;dragOn=false;keepStop();notifyExit();} function selOff(){var s=wi"
         + "ndow.getSelection();if(!s||!s.rangeCount)return '';var rr=s.getRangeAt(0),n=rr.startContainer;if(!n||n.nodeTyp"
         + "e!==3)return '';var b=__book();if(!b)return '';var cs=b.children;if(!cs||!cs.length)return '';var ck=__ckOf(n)"
         + ";if(!ck)return '';var idx=-1;for(var i=0;i<cs.length;i++){if(cs[i]===ck){idx=i;break;}}if(idx<0)return '';var "
         + "w=document.createTreeWalker(ck,NodeFilter.SHOW_TEXT,null),t,acc=0;while((t=w.nextNode())){if(t===n){acc+=Math."
         + "max(0,Math.min(rr.startOffset,t.nodeValue.length));return idx+','+acc;}acc+=t.nodeValue.length;}return '';} wi"
         + "ndow.__selReset=function(){selExit();moved=false;fired=false;clearTimeout(timer);}; window.__selHasSel=function(){return active;}; window.__selExit=function("
         + "){selExit();}; window.__selMoveBound=function(x,y,w){moveBound(x,y,w);}; window.__selOff=function(){return sel"
         + "Off();}; document.addEventListener('touchstart',function(ev){if(ev.touches.length!==1){return;}var t=ev.touches["
         + "0];sx=t.clientX;sy=t.clientY;lx=sx;ly=sy;moved=false;fired=false;dragOn=false;clearTimeout(timer);if(!active&&window.AndroidSel&&window.AndroidSel.onSelExit)window.AndroidSel.onSelExit();timer=setTimeout(function(){if(moved)"
         + "{return;}fired=true;var sok=selStart(lx,ly);if(sok&&navigator.vibrate)navigator.vibrate(10);},400);},{passive:true}); docume"
         + "nt.addEventListener('touchmove',function(ev){var t=ev.touches[0];lx=t.clientX;ly=t.clientY;var dx=Math.abs(t.clientX-sx),dy=Math.abs(t.c"
         + "lientY-sy);if(!active){if(dx<24&&dy<24){ev.preventDefault();return;}moved=true;return;}ev.preventDefault();if(!dragOn&&dx<14&&dy<14){return;}dragOn=true;sel"
         + "Drag(t.clientX,t.clientY);},{passive:false}); document.addEventListener('touchend',function(ev){ev.preventDefault();clearTimeout(t"
         + "imer);dragOn=false;if(!active){return;}var t=ev.changedTouches[0];var tdx=Math.abs(t.clientX-sx),tdy=Math.abs(t.clientY-sy);if(tdx<10&&tdy<10&&!f"
         + "ired){selExit();}else{var ws=window.getSelection();if((!ws||!ws.rangeCount||!selText())&&cur){applyRange(cur);}notifySel(t.clientX,t.clientY,-1);}},{passive:false}); document.addEventListener('touchcance"
         + "l',function(){clearTimeout(timer);if(active&&selText()){/*keep*/}else{selExit();}},{passive:true}); document.addEventListener('contextmenu',function(ev){ev.p"
         + "reventDefault();}); window.addEventListener('scroll',function(){var cy=window.scrollY||0;var sd=Math.abs(cy-selScrollY);if(active&&window.__selReset&&sd>=24)window.__selReset();},{pa"
         + "ssive:true}); document.addEventListener('click',function(ev){if(active){ev.preventDefault();ev.stopPropagation();}},true); document.addEventListener('mousedown',function(ev){if(active){ev.preventDefault();ev.stopPropagation();}},true); })();";

   private String buildScrollShell(String css) {
      return "<html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'>"
           + this.kaiFontFaceStyle()
           + "<style id='rs'>" + css + "</style>"
           + "<style>#measure{position:absolute;left:-99999px;top:0;width:100%;padding:0 " + this.settings.marginHorizontal + "px;box-sizing:border-box;visibility:hidden;}</style>"
           + "<script>"
           + "var __B=null;function __book(){if(!__B){__B=document.getElementById('book');}return __B;}"
           + "function __b64dec(b){try{return decodeURIComponent(escape(atob(b)));}catch(e){return '';}}"
           + "function __at(o){var b=__book();if(!b)return null;var w=document.createTreeWalker(b,NodeFilter.SHOW_TEXT,null);var n,acc=0;while((n=w.nextNode())){var L=n.nodeValue.length;if(acc+L>=o){var r=document.createRange();r.setStart(n,Math.max(0,Math.min(L,o-acc)));r.collapse(true);return r;}acc+=L;}return null;}"
           + "function __winClear(){if(window.__selReset&&window.__selHasSel&&window.__selHasSel())window.__selReset();var b=__book();if(b){b.innerHTML='';}}"
           + "function __winAppend(s){if(window.__selReset&&window.__selHasSel&&window.__selHasSel())window.__selReset();var b=__book();if(b){b.insertAdjacentHTML('beforeend','<div class=\\'ck\\'>'+__b64dec(s)+'</div>');}}"
           + "function __winPrepend(s){if(window.__selReset&&window.__selHasSel&&window.__selHasSel())window.__selReset();var b=__book();if(b){b.insertAdjacentHTML('afterbegin','<div class=\\'ck\\'>'+__b64dec(s)+'</div>');}}"
           + "function __winDropHead(){if(window.__selReset&&window.__selHasSel&&window.__selHasSel())window.__selReset();var b=__book();if(b&&b.firstChild){b.removeChild(b.firstChild);}}"
           + "function __winDropTail(){if(window.__selReset&&window.__selHasSel&&window.__selHasSel())window.__selReset();var b=__book();if(b&&b.lastChild){b.removeChild(b.lastChild);}}"
           + "function __pad(t,b){var e=__book();if(e){e.style.paddingTop=t+'px';e.style.paddingBottom=b+'px';}}"
           + "function __measureOne(s){var m=document.getElementById('measure');if(!m)return -1;m.innerHTML='<div class=\\'ck\\'>'+__b64dec(s)+'</div>';var h=m.offsetHeight;m.innerHTML='';return h;}"
           + "function __measureCkHeights(){var b=__book();if(!b)return '';var cs=b.children,hs=[];for(var i=0;i<cs.length;i++){if(cs[i].className==='ck')hs.push(cs[i].offsetHeight);}return hs.join(',')}"
           // ---- 视口顶部所在字符：直接问 DOM，不做「块内字符比例插值」（一块 13 万字≈20~30 章，插值必错章）----
           + "function __caret(x,y){if(document.caretRangeFromPoint)return document.caretRangeFromPoint(x,y);"
           + "if(document.caretPositionFromPoint){var p=document.caretPositionFromPoint(x,y);if(p){var r=document.createRange();r.setStart(p.offsetNode,p.offset);return r;}}return null;}"
           + "function __ckOf(n){var b=__book();if(!b||!n)return null;var e=(n.nodeType===3)?n.parentNode:n;"
           + "while(e&&e.parentNode!==b)e=e.parentNode;return (e&&e.parentNode===b)?e:null;}"
           + "function __offTop(){var b=__book();if(!b)return '';var cs=b.children;if(!cs||!cs.length)return '';"
           + "var W=window.innerWidth||320,H=window.innerHeight||480;"
           + "var ys=[4,20,48,Math.floor(H/4),Math.floor(H/2)],xs=[1,Math.floor(W/2)];"
           + "for(var a=0;a<ys.length;a++){for(var c=0;c<xs.length;c++){"
           + "var r=__caret(xs[c],ys[a]);if(!r)continue;var node=r.startContainer;if(node.nodeType!==3)continue;"
           + "var ck=__ckOf(node);if(!ck)continue;var idx=-1;for(var i=0;i<cs.length;i++){if(cs[i]===ck){idx=i;break;}}"
           + "if(idx<0)continue;var w=document.createTreeWalker(ck,NodeFilter.SHOW_TEXT,null),n,acc=0;"
           + "while((n=w.nextNode())){if(n===node){acc+=Math.max(0,Math.min(r.startOffset,n.nodeValue.length));break;}acc+=n.nodeValue.length;}"
           + "return idx+','+acc;}}return '';}"
           + SEL_JS
           + "</script></head><body><div id='measure'></div><div id='book'></div></body></html>";
   }

   private String buildScrollChunk(int lo, int hi) {
      if (this.content != null && this.content.fullText != null) {
         String all = this.content.fullText;
         int len = all.length();
         lo = Math.max(0, Math.min(lo, len));
         hi = Math.max(lo, Math.min(hi, len));
         StringBuilder sb = new StringBuilder(hi - lo + 256);
         int p = lo;
         if (this.chapterHeadCache != null) {
            for(int[] h : this.chapterHeadCache) {
               int s = h[0];
               int e = h[1];
               if (e > p) {
                  if (s >= hi) {
                     break;
                  }

                  if (s < p) {
                     if (e > p) {
                        sb.append(this.esc(all.substring(p, e)));
                        p = e;
                     }
                  } else {
                     if (s > p) {
                        sb.append(this.esc(all.substring(p, s)));
                     }

                     sb.append("<span class='chap'>").append(this.esc(all.substring(s, e))).append("</span>");
                     p = e;
                  }
               }
            }
         }

         if (p < hi) {
            sb.append(this.esc(all.substring(p, hi)));
         }

         return sb.toString();
      } else {
         return "";
      }
   }

   private int nextChunkEnd(int from) {
      if (this.content != null && this.content.fullText != null) {
         String s = this.content.fullText;
         int len = s.length();
         int target = Math.min(len, from + 131072);
         if (target >= len) {
            return len;
         } else {
            int best = -1;
            if (this.content.chapters != null) {
               for(int i = 0; i < this.content.chapters.size(); ++i) {
                  int cs = ((TxtParser.Chapter)this.content.chapters.get(i)).start;
                  if (cs > from && cs <= target && cs > best) {
                     best = cs;
                  }
               }
            }

            if (best > from) {
               return best;
            } else {
               int limit = Math.max(from + 1, target - 8192);

               for(int p = target; p > limit; --p) {
                  if (s.charAt(p - 1) == '\n') {
                     return p;
                  }
               }

               return target;
            }
         }
      } else {
         return from;
      }
   }

   private static String base64Utf8(String s) {
      try {
         return Base64.encodeToString(s.getBytes("UTF-8"), 2);
      } catch (Exception var2) {
         return "";
      }
   }

    // ===================== 连续滚动「窗口化渲染」=====================
    // 只把当前视口附近的 WIN_CHUNKS 个 chunk 装进 #book，#book 用 padding-top/bottom 撑出整本书的绝对坐标。
    // 三条不变式：
    //   1) 绝对坐标：任意字符的文档 y = bodyPaddingTop(marginVertical) + chunkTop[k] + 块内偏移，与窗口位置无关；
    //   2) 平移零补偿：丢头时 padding-top 增加被丢块的高度，可视内容的绝对坐标不变，故不需要 scrollBy 补偿（补偿在惯性滚动中会被 WebView 内部 fling 覆盖，是抖动之源）；
    //   3) 先渲染后测量：打开即用「估算高度」铺 padding 并定位到续读处，后台再逐块量真高，只有 padding-top 变化才需要一次性补偿（且延到用户停手后做）。
    // 由此每次操作都是 O(窗口) 而非 O(全书)：不再有整本 DOM 的 O(n²) 重排，也不会触发无障碍 Binder 洪流。

    /** 空壳载入完成后启动窗口化渲染：切分 chunk -> 立刻渲染续读位置所在窗口 -> 后台逐 chunk 量高度。 */
    private void startWindowing() {
        if (content == null || content.fullText == null) {
            Log.d("EbookWin", "[WINDBG] WINDOW_SKIP content=" + (content == null ? "null" : "ok")
                  + " fullTextNull=" + (content != null && content.fullText == null));
            return;
        }

        final int mtok = ++measureToken;
        final int wtok = ++winToken;
        windowReady = false;
        windowShifting = false;
        chunkRanges = new ArrayList<>();
        final int len = content.fullText.length();
        int p = 0;
        while (p < len) {
            int e = nextChunkEnd(p);
            if (e <= p) e = Math.min(len, p + SCROLL_CHUNK); // 极端兜底：避免死循环
            chunkRanges.add(new int[]{p, e});
            p = e;
        }
        chunkCount = chunkRanges.size();
        chunkHeights = new float[chunkCount];
        chunkTop = new float[chunkCount + 1];
        chunkCalibrated = new boolean[chunkCount];
        chunkTop[0] = 0;
        totalHeight = 0;
        windowPadTop = 0;
        winStart = 0; winEnd = 0;
        measureIdx = 0;
        measuring = true;
        tMeasureStartMs = System.currentTimeMillis();
        if (PERF_LOG) Log.d(TAG, "WINDOW_START len=" + len + " chunks=" + chunkCount
                + " chunkSize=" + SCROLL_CHUNK + " restoreTarget=" + restoreTargetOffset);
        Log.d("EbookWin", "[WINDBG] WINDOW_START len=" + len + " chunks=" + chunkCount
              + " target=" + restoreTargetOffset + " wtok=" + wtok);
        renderInitialWindow(wtok, mtok);   // 不等测量：先按估算铺 padding、渲染窗口并定位，打开即可读
        // ★后台测量**不在这里启动**：它每次都会强制 WebView 对一整块（128K 字符）做 layout，
        //   与首屏 append 抢同一个渲染线程 —— 两件重活叠在一起，打开时间几乎翻倍。
        //   改由首屏落位后触发（见 renderInitialWindow），两段重活串行而不是并行。
        // 兜底：首屏渲染链任何一环没回调（WebView 被回收、eval 丢失等），也不能把用户永久卡在加载态
        if (uiHandler != null) uiHandler.postDelayed(this::hideLoading, 5000L);
    }

    /** 渲染续读位置所在窗口并精确定位，然后解冻进度写回；落位后才启动后台逐块测量。 */
    private void renderInitialWindow(final int wtok, final int mtok) {
        final long target = (restoreTargetOffset > 0 && restoreTargetOffset < totalChars) ? restoreTargetOffset : 0;
        windowReady = true;
        ensureWindowFor(target, wtok, () -> {
            if (wtok != winToken) {
                // 代际过期（期间又切了模式 / 重载了壳）：renderWindow 兜底也会调到这里，
                // 加载态必须撤（原来直接 return，只能靠 5s/8s postDelayed 兜底，用户干等）
                Log.d("EbookWin", "[WINDBG] READY_STALE wtok=" + wtok + " cur=" + winToken);
                hideLoading();
                return;
            }

            // 保险：定位链（scrollToCharExact → refreshScrollMetrics）任何一环丢回调，也不把用户
            // 永久卡在加载遮罩里（内容此刻已可读，露白风险可忽略；hideLoading 幂等）
            if (uiHandler != null) {
                uiHandler.postDelayed(() -> {
                    if (wtok == winToken) hideLoading();
                }, 3000L);
            }

            scrollToCharExact(target, () -> {
                currentCharOffset = target;
                exactCharOffset = target;
                exactFailStreak = 0;
                float f = totalChars > 0 ? (float) ((double) target / totalChars) : 0f;
                Log.d("EbookWin", "[WINDBG] SCROLL_EXACT off=" + target + " frac=" + f
                      + " win=[" + winStart + "," + winEnd + "]");
                refreshScrollMetrics(() -> {
                    if (PERF_LOG) Log.d(TAG, "WINDOW_FIRST_PAINT ms=" + (System.currentTimeMillis() - tMeasureStartMs)
                            + " off=" + target + " win=[" + winStart + "," + winEnd + "]");
                    // 黑屏定位快照：WebView 可见性/尺寸、pager、加载遮罩、窗口渲染态
                    Log.d("EbookWin", "[WINDBG] STATE webVis=" + (webView != null ? webView.getVisibility() : -1)
                          + " webW=" + (webView != null ? webView.getWidth() : -1)
                          + " webH=" + (webView != null ? webView.getHeight() : -1)
                          + " pagerVis=" + (pager != null ? pager.getVisibility() : -1)
                          + " loadVis=" + (loadingView != null ? loadingView.getVisibility() : -1)
                          + " winRendered=" + windowRendered + " chunks=" + chunkCount
                          + " maxScroll=" + webMaxScroll + " webScrollY=" + webScrollY);
                    hideLoading();   // 此刻窗口内容已落位，撤加载态不会露白
                    finishRestore(f);
                    // 首屏落位同样要冻结：刚 scrollTo 完 WebView 还没把位置反映给 JS，
                    // 立刻问位会拿到「窗口首块首字」的伪值（顶栏瞬间跳到几十章之前）。
                    freezeOffsetWrites(500L);
                    // 首屏已经画出来了，这才开始后台逐块量高度（此前抢渲染线程只会拖慢打开）
                    measureNext(mtok);
                });
            });
        });
    }

    /** 把窗口挪到「包含 globalOff」的位置并整窗重建（跳章/拖进度条/首次打开走这里；相邻平移走 shiftWindow）。 */
    private void ensureWindowFor(long globalOff, final int wtok, final Runnable onReady) {
        if (chunkCount <= 0 || webView == null) { if (onReady != null) onReady.run(); return; }
        int k = chunkIndexForOffset(globalOff);
        int maxStart = Math.max(0, chunkCount - WIN_CHUNKS);
        int ws = Math.max(0, Math.min(k - WIN_LEAD, maxStart));
        renderWindow(ws, wtok, globalOff, onReady);   // 目标位置一并带下去：首屏「可读点」按它算
    }

    /** 整窗重建 [ws, ws+WIN_CHUNKS)：清空 -> 逐块 append（每次 eval 只带一块，避免超大 IPC）-> 铺 padding。 */
    private void renderWindow(int ws, final int wtok, final long targetOff, final Runnable onReady) {
        if (chunkCount <= 0 || webView == null) { if (onReady != null) onReady.run(); return; }
        final int fws = Math.max(0, Math.min(ws, chunkCount - 1));
        final int fwe = Math.min(chunkCount - 1, fws + WIN_CHUNKS - 1);
        if (windowReady && fws == winStart && fwe == winEnd && windowRendered) {
            if (onReady != null) onReady.run();
            return;    // 已是同一窗口，不做无谓重建
        }
        winStart = fws;
        winEnd = fwe;
        windowBaseOffset = chunkRanges.get(fws)[0];
        windowEndOffset = chunkRanges.get(fwe)[1];
        final long t0 = System.currentTimeMillis();
        // 首屏「可读点」= 含目标位置（续读点 / 本次跳转点）的那一块在窗口内的下标：
        // 渲染到它就回调（见 appendWindowChunk），于是「打开」只等 1~2 块 DOM 插入而不是整窗 5 块，
        // 剩下的块后台继续补（滚动缓冲）。用传进来的目标值而不是全局 restoreTargetOffset，
        // 因为跳章时后者可能还是上一轮的值，算出的可读点会偏出视口。
        final long tgt = (targetOff > 0 && targetOff < totalChars) ? targetOff : 0L;
        final int readyAt = Math.max(0, Math.min(chunkIndexForOffset(tgt) - fws, fwe - fws));
        Log.d("EbookWin", "[WINDBG] RENDER win=[" + fws + "," + fwe + "] readyAt=" + readyAt
              + " wtok=" + wtok + " cur=" + winToken
              + " same=" + (windowReady && fws == winStart && fwe == winEnd && windowRendered));
        final boolean[] fired = new boolean[1];
        // 转义 + base64 在后台做（128K 字符 ×5 在主线程约十几毫秒，能省则省）
        new Thread(() -> {
            final String[] parts = new String[fwe - fws + 1];
            for (int k = fws; k <= fwe; k++) {
                parts[k - fws] = base64Utf8(buildScrollChunk(chunkRanges.get(k)[0], chunkRanges.get(k)[1]));
            }
            runOnUiThread(() -> {
                if (wtok != winToken || webView == null) {
                    Log.d("EbookWin", "[WINDBG] RENDER_STALE wtok=" + wtok + " cur=" + winToken
                          + " webViewNull=" + (webView == null));
                    if (onReady != null && !fired[0]) { fired[0] = true; onReady.run(); }
                    return;
                }
                webView.evaluateJavascript("__winClear()",
                        v -> appendWindowChunk(parts, 0, wtok, t0, readyAt, fired, onReady));
            });
        }, "ebook-win").start();
    }

    /**
     * renderWindow 的逐块 append 链：一块一次 evaluateJavascript，保证单次 IPC 字符串在 ~512KB 内。
     * <p>★块只能按文档顺序 append（{@code insertAdjacentHTML('beforeend')}，乱序会让正文错行），
     * 所以「打开快」只能靠<b>提前回调</b>：append 到 {@code readyAt}（含续读位置的那一块）就立刻
     * onReady —— 去定位、去撤加载态；此后每块照常往下补，用户已经在读了。</p>
     */
    private void appendWindowChunk(final String[] parts, final int i, final int wtok,
                                   final long t0, final int readyAt, final boolean[] fired, final Runnable onReady) {
        if (wtok != winToken || webView == null) {
            if (onReady != null && !fired[0]) { fired[0] = true; onReady.run(); }
            return;
        }
        if (i >= parts.length) {
            windowRendered = true;
            applyWindowPadding();
            // 关键校准：用 #book 内真实渲染的 .ck div 高度修正 chunkHeights，
            // 彻底消除 #measure 离线测量与实际渲染环境（父容器宽度/字体渲染/padding）之间可能的任何偏差。
            calibrateChunkHeightsFromDom(wtok);
            if (PERF_LOG) Log.d(TAG, "WINDOW_RENDER win=[" + winStart + "," + winEnd + "] ms=" + (System.currentTimeMillis() - t0)
                    + " base=" + windowBaseOffset + " padTop=" + windowPadTop);
            if (!fired[0]) { fired[0] = true; if (onReady != null) onReady.run(); }
            return;
        }
        webView.evaluateJavascript("__winAppend('" + parts[i] + "')", v -> {
            if (!fired[0] && i >= readyAt) {
                fired[0] = true;
                applyWindowPadding();   // 定位前先把 padding 铺上：窗口的绝对坐标系全靠它
                if (PERF_LOG) Log.d(TAG, "WINDOW_FIRST_READABLE chunks=" + (i + 1) + "/" + parts.length
                        + " ms=" + (System.currentTimeMillis() - t0));
                Log.d("EbookWin", "[WINDBG] FIRST_READY i=" + i + "/" + parts.length
                      + " win=[" + winStart + "," + winEnd + "] ms=" + (System.currentTimeMillis() - t0));
                if (onReady != null) onReady.run();
            }
            appendWindowChunk(parts, i + 1, wtok, t0, readyAt, fired, onReady);
        });
    }

    /** 读取 #book 内各 .ck 的真实 offsetHeight，写回 chunkHeights[] 并重建 chunkTop[]。 */
    private void calibrateChunkHeightsFromDom(final int wtok) {
        if (wtok != winToken || webView == null || chunkCount <= 0) return;
        if (winStart > winEnd || winStart < 0 || winEnd >= chunkCount) return;
        final float oldPadTop = windowPadTop;
        webView.evaluateJavascript("__measureCkHeights()", value -> {
            if (value == null || wtok != winToken || webView == null) return;
            String v = value.replace("\"", "").trim();
            if (v.isEmpty()) return;
            String[] hs = v.split(",");
            int count = Math.min(hs.length, winEnd - winStart + 1);
            boolean changed = false;
            for (int j = 0; j < count; j++) {
                float h = parseJsNumber(hs[j]);
                int k = winStart + j;
                if (k < chunkCount && h > 0) {
                    if (chunkCalibrated != null) chunkCalibrated[k] = true;   // 真值：后台 #measure 扫过时不得覆盖
                    if (Math.abs(h - chunkHeights[k]) > 0.5f) {
                        chunkHeights[k] = h;
                        changed = true;
                    }
                }
            }
            if (changed) {
                // 从 winStart 开始向后重建 chunkTop[]
                for (int k = winStart + 1; k <= chunkCount; k++) {
                    chunkTop[k] = chunkTop[k - 1] + (chunkHeights[k - 1] > 0 ? chunkHeights[k - 1] : 0);
                }
                totalHeight = chunkTop[chunkCount];
                // 用校准后的值刷新 padding
                float top = estimateChunkTop(winStart);
                float bottom = Math.max(0f, totalHeight - estimateChunkTop(winEnd + 1));
                float dTop = top - oldPadTop;
                windowPadTop = top;
                final float scale0 = webView.getScale() > 0f ? webView.getScale() : 1f;
                final int dy = Math.round(dTop * scale0);
                webView.evaluateJavascript("__pad(" + fmtPx(top) + "," + fmtPx(bottom) + ")", vv -> {
                    // padding-top 变化会整体下移窗口内容，scrollBy 同量补偿保持视图不动
                    if (webView != null && dy != 0 && wtok == winToken) webView.scrollBy(0, dy);
                });
                if (PERF_LOG) Log.d(TAG, "CALIBRATE win=[" + winStart + "," + winEnd + "] padTop " + oldPadTop + "->" + top
                        + " dy=" + dy + " firstH=" + chunkHeights[winStart] + " lastH=" + chunkHeights[Math.min(winEnd, chunkCount - 1)]);
            }
        });
    }

    /** 按当前（精确或估算的）chunk 坐标铺 #book 的上下 padding，使窗口落在整本书的绝对位置上。 */
    private void applyWindowPadding() {
        if (webView == null || chunkCount <= 0) return;
        float top = estimateChunkTop(winStart);
        float total = estimateChunkTop(chunkCount);
        float bottom = Math.max(0f, total - estimateChunkTop(winEnd + 1));
        windowPadTop = top;
        totalHeight = total;
        webView.evaluateJavascript("__pad(" + fmtPx(top) + "," + fmtPx(bottom) + ")", null);
    }

    /**
     * 测量推进后把 padding 从估算修正为精确值。
     * padding-bottom 变化不移动可视内容，随时可改；padding-top 变化会整体下移窗口内容，
     * 必须同量 scrollBy 补偿，且要等用户停手（惯性滚动中 scrollBy 会被 WebView 内部 fling 覆盖，导致跳动）。
     */
    private void syncWindowPadding(boolean force) {
        if (webView == null || !windowReady || !windowRendered || chunkCount <= 0) return;
        float top = estimateChunkTop(winStart);
        float total = estimateChunkTop(chunkCount);
        float bottom = Math.max(0f, total - estimateChunkTop(winEnd + 1));
        float dTop = top - windowPadTop;
        if (Math.abs(dTop) < 0.5f) {
            // 只有总高/尾部变化：不移动可视内容，攒够一屏或强制时才刷一次，避免每测一块就 eval 一次
            int vh = webView.getHeight();
            if (force || Math.abs(total - totalHeight) > Math.max(200f, vh * 0.5f)) {
                windowPadTop = top;
                totalHeight = total;
                webView.evaluateJavascript("__pad(" + fmtPx(top) + "," + fmtPx(bottom) + ")", null);
            }
            return;
        }
        if (!force && System.currentTimeMillis() - lastUserScrollMs < 350) return; // 滚动/惯性中，延后
        final float scale0 = webView.getScale() > 0f ? webView.getScale() : 1f;
        final int dy = Math.round(dTop * scale0);
        windowPadTop = top;
        totalHeight = total;
        webView.evaluateJavascript("__pad(" + fmtPx(top) + "," + fmtPx(bottom) + ")", v -> {
            if (webView != null && dy != 0) webView.scrollBy(0, dy);  // 窗口整体下移 dTop，滚动同量下移 => 视图不动
        });
    }

    private static String fmtPx(float v) {
        return String.format(Locale.US, "%.2f", v);
    }

    /**
     * 相邻平移：dir>0 尾部追加一块并丢头，dir<0 头部插入一块并丢尾。
     * 三步（append/drop/pad）必须在同一次 eval 内完成——分成两次会有一帧画出「已丢头但 padding 未补」的中间态，表现为内容瞬间上跳。
     */
    private void shiftWindow(final int dir) {
        if (webView == null || chunkCount <= 0 || windowShifting || !windowRendered) return;
        final int newK = dir > 0 ? winEnd + 1 : winStart - 1;
        if (newK < 0 || newK >= chunkCount) return;
        windowShifting = true;
        final int wtok = winToken;
        final int nws = dir > 0 ? winStart + 1 : winStart - 1;
        final int nwe = dir > 0 ? winEnd + 1 : winEnd - 1;
        final long t0 = System.currentTimeMillis();
        new Thread(() -> {
            final String b64 = base64Utf8(buildScrollChunk(chunkRanges.get(newK)[0], chunkRanges.get(newK)[1]));
            runOnUiThread(() -> {
                if (wtok != winToken || webView == null) { windowShifting = false; return; }
                float top = estimateChunkTop(nws);
                float total = estimateChunkTop(chunkCount);
                float bottom = Math.max(0f, total - estimateChunkTop(nwe + 1));
                final float fTop = top, fTotal = total;
                String js = (dir > 0)
                        ? "__winAppend('" + b64 + "');__winDropHead();"
                        : "__winPrepend('" + b64 + "');__winDropTail();";
                js += "__pad(" + fmtPx(top) + "," + fmtPx(bottom) + ");";
                webView.evaluateJavascript(js, v -> {
                    winStart = nws;
                    winEnd = nwe;
                    windowBaseOffset = chunkRanges.get(winStart)[0];
                    windowEndOffset = chunkRanges.get(winEnd)[1];
                    windowPadTop = fTop;
                    totalHeight = fTotal;
                    windowShifting = false;
                    if (PERF_LOG) Log.d(TAG, "WINDOW_SHIFT dir=" + dir + " win=[" + winStart + "," + winEnd + "] ms="
                            + (System.currentTimeMillis() - t0));
                    // 校准新加入块的真实高度（#measure 离线测量可能与实际渲染有偏差）
                    calibrateChunkHeightsFromDom(wtok);
                });
            });
        }, "ebook-shift").start();
    }

    /** 滚动时若视口逼近窗口边缘（剩不到 1 个 chunk 的缓冲），提前把相邻 chunk 换进来。 */
    private void maybeShiftWindow() {
        if (!windowReady || !windowRendered || settings.pageMode != 0 || webSelActive
                || webView == null || chunkCount <= 0 || windowShifting) return;
        int k = chunkIndexForY(currentScrollYCss());
        if (k >= winEnd - 1 && winEnd < chunkCount - 1) shiftWindow(1);
        else if (k <= winStart && winStart > 0) shiftWindow(-1);
    }

    /** 后台逐 chunk 量真实高度（隐藏 #measure 渲染读 offsetHeight）。用户滑动时暂停，避免抢渲染线程造成掉帧。 */
    private void measureNext(final int mtok) {
        if (mtok != measureToken || webView == null) return;
        if (measureIdx >= chunkCount) {
            measuring = false;
            totalHeight = chunkTop[chunkCount];
            if (PERF_LOG) Log.d(TAG, "MEASURE_DONE totalMs=" + (System.currentTimeMillis() - tMeasureStartMs)
                    + " totalHeight=" + totalHeight + " chunks=" + chunkCount);
            syncWindowPadding(true);
            return;
        }
        // 用户正在滑：让出渲染线程，200ms 后再测（测量会强制一次整块 layout，与滑动抢资源就是掉帧）
        if (System.currentTimeMillis() - lastUserScrollMs < 250) {
            webView.postDelayed(() -> measureNext(mtok), 200);
            return;
        }
        final int k = measureIdx;
        // 该块已被 DOM 真实 .ck 校准过：离屏 #measure 只是近似，绝不能拿它把真值改回去（否则坐标表来回抖）
        if (chunkCalibrated != null && chunkCalibrated[k] && chunkHeights[k] > 0) {
            chunkTop[k + 1] = chunkTop[k] + chunkHeights[k];
            measureIdx = k + 1;
            measureNext(mtok);
            return;
        }
        final int[] rng = chunkRanges.get(k);
        new Thread(() -> {
            final String b64 = base64Utf8(buildScrollChunk(rng[0], rng[1]));
            runOnUiThread(() -> {
                if (mtok != measureToken || webView == null) return;
                webView.evaluateJavascript("__measureOne('" + b64 + "')", value -> {
                    if (mtok != measureToken) return;
                    float h = parseJsNumber(value);
                    if (h <= 0) h = 1;
                    chunkHeights[k] = h;
                    chunkTop[k + 1] = chunkTop[k] + h;
                    measureIdx = k + 1;
                    syncWindowPadding(false);
                    measureNext(mtok);
                });
            });
        }, "ebook-measure").start();
    }

    /**
     * chunk k 顶部的绝对 y（CSS px，相对 #book 内容起点）。
     * k<=measureIdx 时是精确值；之后用「该块的上一次测量值」或「已测平均每字符高度」外推——
     * 这让「先渲染后测量」成立：打开/改字号后立刻能定位，坐标随测量推进逐步收敛到精确。
     */
    private float estimateChunkTop(int k) {
        if (chunkCount <= 0 || chunkTop == null) return 0f;
        int kk = Math.max(0, Math.min(k, chunkCount));
        if (kk <= measureIdx) return chunkTop[kk];
        float y = chunkTop[Math.min(measureIdx, chunkCount)];
        float hpc = -1f;
        for (int i = measureIdx; i < kk; i++) {
            float h = chunkHeights[i];
            if (h <= 0) {
                if (hpc < 0) hpc = heightPerChar();
                h = hpc * (chunkRanges.get(i)[1] - chunkRanges.get(i)[0]);
            }
            y += h;
        }
        return y;
    }

    /** 已测块的「平均每字符高度」；一块都没测过时按视口宽度 / 字号粗估（仅用于首帧铺 padding，随后会被真值取代）。 */
    private float heightPerChar() {
        float sumH = 0; long sumC = 0;
        for (int i = 0; i < chunkCount; i++) {
            if (chunkHeights[i] > 0) { sumH += chunkHeights[i]; sumC += chunkRanges.get(i)[1] - chunkRanges.get(i)[0]; }
        }
        if (sumC > 0) return sumH / sumC;
        float scale = (webView != null && webView.getScale() > 0f) ? webView.getScale() : 1f;
        float widthCss = (webView != null && webView.getWidth() > 0)
                ? (webView.getWidth() / scale - 2f * settings.marginHorizontal) : 320f;
        float cpl = Math.max(1f, widthCss / Math.max(1f, settings.fontSize));            // 中文约「1 字 = 1 字号宽」
        float lineH = settings.fontSize * Math.max(1f, settings.lineSpacing) * 1.2f;
        return lineH / cpl;
    }

    /** 二分：返回包含全局字符偏移 off 的 chunk 索引。 */
    private int chunkIndexForOffset(long off) {
        if (chunkCount <= 0) return 0;
        int o = (int) Math.max(0, Math.min(totalChars, off));
        int lo = 0, hi = chunkCount - 1, res = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (chunkRanges.get(mid)[0] <= o) { res = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return res;
    }

    /** 二分：返回绝对 y（CSS px，相对 #book 内容起点）所在的 chunk 索引。 */
    private int chunkIndexForY(float y) {
        if (chunkCount <= 0) return 0;
        int lo = 0, hi = chunkCount - 1, res = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (estimateChunkTop(mid) <= y) { res = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return res;
    }

    /** 当前滚动位置换算成「相对 #book 内容起点」的 CSS px（扣掉 body 的上内边距）。 */
    private float currentScrollYCss() {
        if (webView == null) return 0f;
        float scale = webView.getScale() > 0f ? webView.getScale() : 1f;
        return webView.getScrollY() / scale - settings.marginVertical;
    }

    /** 全局字符偏移 -> 绝对 y（CSS px，相对 #book 内容起点）。块内按字符比例插值，用作 JS 锚点失败时的兜底。 */
    private float estimateOffsetY(long off) {
        if (chunkCount <= 0) return 0f;
        int k = chunkIndexForOffset(off);
        int[] r = chunkRanges.get(k);
        float top = estimateChunkTop(k);
        float h = chunkHeights[k] > 0 ? chunkHeights[k] : Math.max(1f, estimateChunkTop(k + 1) - top);
        int span = Math.max(1, r[1] - r[0]);
        float frac = Math.max(0f, Math.min(1f, (float) (off - r[0]) / span));
        return top + h * frac;
    }

    /** 当前滚动位置 -> 全局字符偏移（chunk 坐标表 + 块内线性插值）。比「整本像素比例」准得多，供 onScrollChanged 同步使用。 */
    private long offsetForScrollY() {
        if (chunkCount <= 0 || totalChars <= 0) return currentCharOffset;
        float y = currentScrollYCss();
        int k = chunkIndexForY(y);
        int[] r = chunkRanges.get(k);
        float top = estimateChunkTop(k);
        float h = chunkHeights[k] > 0 ? chunkHeights[k] : Math.max(1f, estimateChunkTop(k + 1) - top);
        float frac = Math.max(0f, Math.min(1f, (y - top) / h));
        long off = (long) (r[0] + frac * (r[1] - r[0]));
        return Math.max(0L, Math.min(totalChars, off));
    }

    /**
     * CSS 变了（字号/行距/边距/对齐/字体）=> 所有块高度都变：DOM 内容不用动，只需重新测量 + 重铺 padding + 回到原字符处。
     * 注意不清空 chunkHeights：旧高度是新高度的良好初值，让 estimateChunkTop 在重测期间仍给出接近的坐标，避免 padding 大幅跳变。
     */
    private void remeasureAndRestore() {
        if (content == null || chunkCount <= 0 || webView == null) { applyMode(); return; }
        final long target = currentCharOffset;
        final int mtok = ++measureToken;
        final int wtok = ++winToken;
        chunkTop[0] = 0;
        measureIdx = 0;
        measuring = true;
        if (chunkCalibrated != null) java.util.Arrays.fill(chunkCalibrated, false); // CSS 变了，旧校准全部作废
        offsetBias = 0;                // 版式变了，旧的「插值 vs DOM」偏差不再成立
        restoreTargetOffset = target;
        restoring = true;
        applyWindowPadding();          // 先按「旧高度」铺一版，保证紧接着的定位有个自洽的坐标系
        webView.postDelayed(() -> {
            if (wtok != winToken) return;
            scrollToCharExact(target, () -> {
                currentCharOffset = target;
                exactCharOffset = target;
                exactFailStreak = 0;
                float f = totalChars > 0 ? (float) ((double) target / totalChars) : 0f;
                refreshScrollMetrics(() -> {
                    finishRestore(f);
                    freezeOffsetWrites(500L);
                });
            });
        }, 60);
        measureNext(mtok);
    }


   /**
    * 阅读画面「顶部位置」补偿：给正文整体（信息行 + 内容区）补上内边距，把正文推离屏幕顶部，
    * 用于系统状态栏显示时避开它的遮挡（0=贴顶，即旧行为；设置项见阅读设置面板「顶部位置」）。
    * 分页模式随内容区变矮重排页表（repaginateAsync 在松手后触发），滚动模式由 WebView 自行重排。
    */
   private void applyContentTopInset() {
      if (this.bodyView == null || this.settings == null) {
         return;
      }

      float density = this.getResources().getDisplayMetrics().density;
      int px = Math.round((float)this.settings.topOffset * density);
      this.bodyView.setPadding(0, px, 0, 0);
   }

   private int[] measurePageSize() {
      int w;
      int h;
      if (this.contentView != null && this.contentView.getWidth() > 0 && this.contentView.getHeight() > 0) {
         w = this.contentView.getWidth();
         h = this.contentView.getHeight();
      } else {
         DisplayMetrics dm = this.getResources().getDisplayMetrics();
         int density = (int)dm.density;
         w = dm.widthPixels;
         h = dm.heightPixels - 186 * density;
      }

      float density = this.getResources().getDisplayMetrics().density;
      int padX = (int)((float)this.settings.marginHorizontal * density);
      int padY = (int)((float)this.settings.marginVertical * density);
      int SAFE_MARGIN_PX = 2;
      int pageW = w - 2 * padX - 2;
      int pageH = h - 2 * padY;
      if (pageW <= 0) {
         pageW = w;
      }

      if (pageH <= 0) {
         pageH = h;
      }

      return new int[]{pageW, pageH, padX, padY};
   }

   private PageMetrics snapshotMetrics() {
      PageMetrics m = new PageMetrics();
      m.density = this.getResources().getDisplayMetrics().density;
      m.fontSize = this.settings.fontSize;
      m.fontType = this.settings.fontType;
      m.lineSpacing = this.settings.lineSpacing;
      m.paragraphSpacing = this.settings.paragraphSpacing;
      m.firstLineIndent = this.settings.firstLineIndent;
      m.textAlign = this.settings.textAlign;
      return m;
   }

   private void repaginateAsync() {
      if (this.content != null) {
         if (this.contentView != null && (this.contentView.getWidth() == 0 || this.contentView.getHeight() == 0)) {
            if (this.paginateWaits++ < 20) {
               this.contentView.post(this::repaginateAsync);
               return;
            }
         } else {
            this.paginateWaits = 0;
         }

         final int token = ++this.paginateToken;   // 每次请求换 token：旧任务在段落边界自行中止
         final int[] dim = this.measurePageSize();
         final PageMetrics m = this.snapshotMetrics();
         final String all = this.content.fullText;
         final String cacheKey = this.pageCacheKey(all.length(), dim, m);
         // ① 先查磁盘缓存：同书 + 同版式参数（字号/字体/行距/段距/缩进/对齐/页宽高）的分页结果直接复用。
         //    几 MB 书全文排版要数秒，而「再打开一次」「字号改回原值」都必然命中这里 —— 秒开。
         List<Integer> cached = this.readPageCache(cacheKey);
         if (cached != null && cached.size() > 1) {
            this.pagePaging = false;
            this.pagePagingPct = -1;
            this.pageStartChars = cached;
            this.bindPagerAdapter();
            this.updateReadingHeader();
            return;
         }

         this.pagePaging = true;
         this.pagePagingPct = 0;
         this.updateReadingHeader();
         // 走到这里＝没命中分页缓存，真要整本排一遍：给大书留一条「改用滚动模式」的出路
         this.armLoadingFallback();
         (new Thread(() -> {
            try {
               List<Integer> starts = this.computePages(all, dim[0], dim[1], m, token);
               if (starts == null) return;      // 已被更新的请求取代（token 失配），什么都不做
               this.runOnUiThread(() -> {
                  if (token == this.paginateToken) {
                     this.pagePaging = false;
                     this.pagePagingPct = -1;
                     this.pageStartChars = starts;
                     this.bindPagerAdapter();
                     this.updateReadingHeader();
                     this.writePageCacheAsync(cacheKey, starts);
                  }
               });
            } catch (Throwable e) {
               // ★必须接 Throwable：大书排版峰值内存很高，OOM 是 Error 不是 Exception，
               // 漏掉它分页线程会静悄悄死掉 —— 加载遮罩永远不撤，用户看到的就是「卡在加载中」，
               // 而且既没有 ANR 也没有崩溃日志，只能靠这条 catch 把话说明白。
               Log.e(TAG, "分页失败", e);
               this.runOnUiThread(() -> {
                  if (token != this.paginateToken) return;
                  this.pagePaging = false;
                  this.pagePagingPct = -1;
                  this.hideLoading();
                  FileUtils.makeText(this, "分页失败：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
               });
            }

         }, "ebook-paginate")).start();
      }
   }

   private List<Integer> computePages(String all, int pageW, int pageH, PageMetrics m, int token) {
      List<Integer> starts = new ArrayList();
      if (all != null && !all.isEmpty()) {
         TextPaint paint = new TextPaint(1);
         paint.setTextSize((float)m.fontSize * m.density);
         paint.setTypeface(this.resolveTypeface(m.fontType));
         float lineMult = m.lineSpacing;
         float lineExtra = m.paragraphSpacing * (float)m.fontSize * m.density;
         List<int[]> heads = this.chapterHeadCache;
         Set<Integer> chapterStarts = new HashSet();
         if (heads != null) {
            for(int[] h : heads) {
               chapterStarts.add(h[0]);
            }
         }

         int n = all.length();
         int cut = 0;
         int carryY = 0;
         int lastPct = 0;

         int carryPageStart;
         int segEnd;
         for(carryPageStart = 0; cut < n; cut = segEnd) {
            // ★改设置会连发多次分页请求：旧任务必须在段落边界及时收手，
            //   否则几个废弃任务并排跑满 CPU，用户看到的就是「拖了字号要等半天、还不如退出重进」。
            if (token != this.paginateToken) return null;
            segEnd = Math.min(n, cut + 204800);
            if (segEnd < n) {
               int nl = all.lastIndexOf(10, segEnd);
               if (nl > cut) {
                  segEnd = nl + 1;
               }
            }

            int[] st = this.paginateSegment(all, cut, segEnd, pageW, pageH, paint, m, heads, chapterStarts, starts, carryY, carryPageStart);
            carryY = st[0];
            carryPageStart = st[1];
            int pct = (int)((long)segEnd * 100L / (long)n);
            if (pct >= lastPct + 10) {
               lastPct = pct;
               this.postPaginateProgress(token, pct);
            }
         }

         if (!starts.isEmpty()) {
            starts.add(carryPageStart);
         } else {
            starts.add(0);
         }

         return starts;
      } else {
         starts.add(0);
         return starts;
      }
   }

   private int[] paginateSegment(String all, int segStart, int segEnd, int pageW, int pageH, TextPaint paint, PageMetrics m, List<int[]> heads, Set<Integer> chapterStarts, List<Integer> starts, int carryY, int carryPageStart) {
      int segLen = segEnd - segStart;
      if (segLen <= 0) {
         return new int[]{carryY, carryPageStart};
      } else {
         CharSequence src = applyChapterHeads(this.withIndent(all.substring(segStart, segEnd), 0, m.density, m.fontSize, m.textAlign == 2 ? 0.0F : m.firstLineIndent), segStart, heads);
         Layout.Alignment align = m.textAlign == 2 ? Alignment.ALIGN_OPPOSITE : Alignment.ALIGN_NORMAL;
         StaticLayout sl = new StaticLayout(src, 0, src.length(), paint, pageW, align, m.lineSpacing, m.paragraphSpacing * (float)m.fontSize * m.density, false);
         int lineCount = sl.getLineCount();
         if (lineCount == 0) {
            return new int[]{carryY, carryPageStart};
         } else {
            int y = carryY;
            int pageStartGlobal = carryPageStart;

            for(int i = 0; i < lineCount; ++i) {
               int lh = sl.getLineBottom(i) - sl.getLineTop(i);
               int lineGlobalStart = segStart + sl.getLineStart(i);
               boolean chapterStartLine = chapterStarts != null && chapterStarts.contains(lineGlobalStart);
               if ((y + lh <= pageH || lineGlobalStart <= pageStartGlobal) && (!chapterStartLine || lineGlobalStart <= pageStartGlobal)) {
                  y += lh;
               } else {
                  starts.add(pageStartGlobal);
                  pageStartGlobal = lineGlobalStart;
                  y = lh;
               }
            }

            return new int[]{y, pageStartGlobal};
         }
      }
   }

   // ===================== 分页进度 + 分页结果缓存 =====================
   // 几 MB 书的全文排版是数秒级操作（StaticLayout 要逐行测量整本），绕不开；
   // 能做的是两件事：① 让用户看到进度而不是干等；② 把结果缓存下来，同版式的第二次直接复用。

   /** 分页进度回显（后台线程调用）：顶部信息行的页码槽显示「分页中 N%」。 */
   private void postPaginateProgress(int token, int pct) {
      this.runOnUiThread(() -> {
         if (token != this.paginateToken) return;
         this.pagePaging = true;
         this.pagePagingPct = pct;
         this.updateReadingHeader();
         // 首屏加载态还挂着时，把同一个百分比也写到转圈下面：
         // 顶部信息行的「分页中 N%」字号太小，大书首开几十秒里用户基本注意不到。
         if (this.loadingView != null && this.loadingView.getVisibility() == 0 && this.loadingText != null) {
            this.loadingText.setText(this.getString(R.string.ebook_loading_paging, pct));
         }
      });
   }

   private static final String PAGE_CACHE_DIR = "ebook_pages";
   private static final int PAGE_CACHE_MAX_FILES = 24;   // 缓存文件上限，超出按最久未用淘汰

   /**
    * 分页缓存键：把**所有影响分页结果的量**都写进去 —— 书路径、正文长度（文件内容换了也要失效），
    * 以及 字号/字体/行距/段距/缩进/对齐/页宽/页高。任一改变即视为另一份结果，各存各的。
    */
   private String pageCacheKey(int textLen, int[] dim, PageMetrics m) {
      // ★章界指纹：自定义目录规则（TocRuleStore）会改变章首集合，而 computePages 内部读
      //   chapterHeadCache 按章首避开行中断 —— 章界变了页表必须重算，
      //   否则会命中按旧规则算出的页表（表现＝目录对了、分页断行位置不对）。
      String chapSig = "d";
      if (this.content != null && this.content.chapters != null && !this.content.chapters.isEmpty()) {
         List<TxtParser.Chapter> cs = this.content.chapters;
         chapSig = cs.size() + "-" + cs.get(0).start + "-" + cs.get(cs.size() - 1).start;
      }

      return this.bookPath + "|" + textLen + "|" + chapSig + "|" + m.fontSize + "|" + m.fontType + "|"
              + String.format(Locale.US, "%.2f", m.lineSpacing) + "|"
              + String.format(Locale.US, "%.2f", m.paragraphSpacing) + "|"
              + String.format(Locale.US, "%.2f", m.firstLineIndent) + "|"
              + m.textAlign + "|" + dim[0] + "|" + dim[1];
   }

   private File pageCacheFile(String key) {
      try {
         java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
         byte[] d = md.digest(key.getBytes("UTF-8"));
         StringBuilder sb = new StringBuilder(d.length * 2);
         for(int i = 0; i < d.length; ++i) {
            sb.append(String.format(Locale.US, "%02x", d[i]));
         }

         File dir = new File(this.getCacheDir(), PAGE_CACHE_DIR);
         if (!dir.exists() && !dir.mkdirs()) return null;
         return new File(dir, sb.toString() + ".pg");
      } catch (Exception e) {
         Log.e(TAG, "分页缓存路径生成失败", e);
         return null;
      }
   }

   /** 读分页缓存；无缓存 / 内容损坏一律返回 null（当作没命中，回退真分页）。 */
   private List<Integer> readPageCache(String key) {
      File f = this.pageCacheFile(key);
      if (f == null || !f.exists() || f.length() <= 0L) return null;
      java.io.BufferedReader r = null;
      try {
         r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
         String head = r.readLine();
         String body = r.readLine();
         if (head == null || !head.startsWith("v3") || body == null || body.isEmpty()) return null;
         String[] parts = body.split(",");
         List<Integer> out = new ArrayList(parts.length);
         for(int i = 0; i < parts.length; ++i) {
            String p = parts[i].trim();
            if (!p.isEmpty()) out.add(Integer.parseInt(p));
         }
         return out.isEmpty() ? null : out;
      } catch (Exception e) {
         Log.e(TAG, "读取分页缓存失败", e);
         return null;
      } finally {
         if (r != null) {
            try {
               r.close();
            } catch (Exception ignored) {
            }
         }
      }
   }

   /** 写分页缓存（后台线程）：只在分页真正跑完时调用，失败不影响阅读。 */
   private void writePageCacheAsync(final String key, final List<Integer> starts) {
      (new Thread(() -> {
         File f = this.pageCacheFile(key);
         if (f == null) return;
         try {
            java.io.BufferedWriter w = new java.io.BufferedWriter(new java.io.OutputStreamWriter(new java.io.FileOutputStream(f), "UTF-8"));
            try {
               // v3：章节识别再放宽到「===第一章===」这类章号前带装饰符号的写法，
               //     并且不再让「独占一行的章名」把下一行并进标题（TxtParser 的空白类不再含换行）；
               //     分页要按章首避开行中断（chapterStarts），识别集合变了页表就可能不同，
               //     升版本号让旧表整体失效，避免与新一轮识别结果不一致。
               w.write("v3");
               w.newLine();
               StringBuilder sb = new StringBuilder(starts.size() * 6);
               for(int i = 0; i < starts.size(); ++i) {
                  if (i > 0) sb.append(',');
                  sb.append(starts.get(i));
               }
               w.write(sb.toString());
            } finally {
               w.close();
            }
         } catch (Exception e) {
            Log.e(TAG, "写入分页缓存失败", e);
         }

         this.trimPageCache();
      }, "ebook-pagecache")).start();
   }

   /** 缓存文件数超上限时按最后修改时间淘汰最旧的（目录在 cacheDir，系统也可随时回收）。 */
   private void trimPageCache() {
      try {
         File dir = new File(this.getCacheDir(), PAGE_CACHE_DIR);
         File[] fs = dir.listFiles();
         if (fs == null || fs.length <= PAGE_CACHE_MAX_FILES) return;
         java.util.Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
         for(int i = 0; i < fs.length - PAGE_CACHE_MAX_FILES; ++i) {
            fs[i].delete();
         }
      } catch (Exception e) {
         Log.e(TAG, "清理分页缓存失败", e);
      }
   }

   private void bindPagerAdapter() {
      if (this.pageStartChars == null) {
         this.pageStartChars = new ArrayList();
      }

      this.pager.setAdapter(new PageAdapter());
      Log.d("EbookPerf", "PAGES_BOUND pages=" + this.pageStartChars.size() + " paging=" + this.pagePaging);
      final int idx = Math.max(0, Math.min(this.pageIndexForOffset(this.currentCharOffset), Math.max(0, this.pageStartChars.size() - 1)));
      this.pager.post(() -> {
         this.pager.setCurrentItem(idx, false);
         this.pager.setVisibility(0);
         this.webView.setVisibility(8);
         this.switchingMode = false;
         this.hideLoading();
         // 分页表此时才可用：断点续听在这一步补一次（onParsed 那次通常会因表还没好而让位）
         this.maybeResumeTts();
      });
      this.updateProgressUI(this.pageStartChars.isEmpty() ? 0.0F : ((float)idx + 0.5F) / (float)this.pageStartChars.size());
   }

   private CharSequence withIndent(String text, int spanStart) {
      if (text == null) {
         return "";
      } else {
         return (CharSequence)(this.settings.textAlign == 2 ? text : this.withIndent(text, spanStart, this.getResources().getDisplayMetrics().density, this.settings.fontSize, this.settings.firstLineIndent));
      }
   }

   private CharSequence withIndent(String text, int spanStart, float density, int fontSize, float indentEm) {
      if (text == null) {
         return "";
      } else {
         int indentPx = (int)(indentEm * (float)fontSize * density);
         if (indentPx > 0 && spanStart >= 0 && spanStart < text.length()) {
            SpannableString sp = new SpannableString(text);
            sp.setSpan(new LeadingMarginSpan.Standard(indentPx, 0), spanStart, text.length(), 18);
            return sp;
         } else {
            return text;
         }
      }
   }

   private static List<int[]> chapterHeadsOf(TxtParser.TxtContent c) {
      List<int[]> heads = new ArrayList();
      if (c != null && c.chapters != null && c.fullText != null) {
         String all = c.fullText;

         for(TxtParser.Chapter ch : c.chapters) {
            int s = ch.start;
            if (s >= 0 && s < all.length()) {
               int nl = all.indexOf(10, s);
               heads.add(new int[]{s, nl < 0 ? all.length() : nl});
            }
         }

         return heads;
      } else {
         return heads;
      }
   }

   private static SpannableString applyChapterHeads(CharSequence base, int offsetIntoAll, List<int[]> heads) {
      SpannableString sp = base instanceof SpannableString ? (SpannableString)base : new SpannableString(base);
      if (heads == null || heads.isEmpty()) return sp;
      int len = sp.length();
      if (len <= 0) return sp;
      // heads 按章首升序（chapterHeadsOf 就是顺着 chapters 生成的），且每章 [start,end) 首尾都递增
      // => 先用「章尾 > 段起点」折半定位第一个可能相交的章，再顺着往下扫到越过段尾为止。
      // ★原实现每段都全量遍历 heads：几 MB 书 ≈ 上万段 × 上千章 = 上千万次空转，
      //   是分页（打开 / 改字号）里最不该有的开销之一。
      int lo = 0;
      int hi = heads.size() - 1;
      int first = heads.size();
      while (lo <= hi) {
         int mid = (lo + hi) >>> 1;
         if (heads.get(mid)[1] > offsetIntoAll) {
            first = mid;
            hi = mid - 1;
         } else {
            lo = mid + 1;
         }
      }

      for(int i = first; i < heads.size(); ++i) {
         int[] h = heads.get(i);
         int s = h[0] - offsetIntoAll;
         if (s >= len) break;          // 之后的章首都在段尾之后，直接停
         int e = h[1] - offsetIntoAll;
         if (e > 0) {
            s = Math.max(0, s);
            e = Math.min(len, e);
            if (e > s) {
               sp.setSpan(new RelativeSizeSpan(1.3F), s, e, 33);
               sp.setSpan(new StyleSpan(1), s, e, 33);
            }
         }
      }

      return sp;
   }

   private int pageIndexForOffset(long off) {
      if (this.pageStartChars != null && !this.pageStartChars.isEmpty()) {
         int idx = 0;

         for(int i = 0; i < this.pageStartChars.size() && (long)(Integer)this.pageStartChars.get(i) <= off; idx = i++) {
         }

         return idx;
      } else {
         return 0;
      }
   }

   private String themeBg() {
      switch (this.settings.theme) {
         case 1:
            return "#121212";
         case 2:
            return "#E3F4E6";
         case 3:
            return this.settings.customBg != -1 ? String.format("#%06X", this.settings.customBg & 16777215) : "#FFFFFF";
         default:
            return "#FFFFFF";
      }
   }

   private String themeText() {
      switch (this.settings.theme) {
         case 1:
            return "#C8C8C8";
         case 2:
            return "#2E3B2E";
         case 3:
            return this.settings.customText != -1 ? String.format("#%06X", this.settings.customText & 16777215) : "#222222";
         default:
            return "#222222";
      }
   }

   // ===================== 弹层强调色（蓝） =====================
   // 阅读页里所有「选中态 / 主按钮 / 强调文字」原先都取 settings.accent，而它的默认值是亮红
   // #E53935 —— 一打开设置面板就是满屏红（分段选中、开关轨道、数值气泡、播放键、目录当前章）。
   // 用户要求换成蓝色、且与状态栏同色，@color/colorPrimary 就是 #2196F3，这里对齐同一个值。
   //
   // ★刻意不动 EbookSettings.accent：那个值是「电子书全局主题色」，书库列表（进度条 / Tab
   //   指示器 / 分组操作栏 / 书架选中描边）也在用它，改默认值会把整个书架刷蓝，超出
   //   「阅读页菜单」的范围。要全局换色请改 EbookSettings.EBK_ACCENT_RED 并做一次迁移。
   private static final int PANEL_ACCENT = 0xFF2196F3;

   /** 强调色实心版（按钮底 / 气泡底 / 开关轨道 / 分段选中）：与状态栏同色。 */
   private int panelAccent() {
      return PANEL_ACCENT;
   }

   /**
    * 强调色文字版：浅底直接用 #2196F3 当正文看对比度只有约 2.9:1（吃力），日间压深到
    * Blue 700 #1976D2，夜间提亮到 Blue 300 #64B5F6。与实心版同色系，观感统一。
    */
   private int panelAccentText() {
      return Color.parseColor(this.panelDark() ? "#64B5F6" : "#1976D2");
   }

   /**
    * 弹层统一底色（淡绿族）。设置面板 / 书签 / 搜索 / 阅读时间 / 听书 五个弹层全部从这里取色，
    * 避免各处各写一份色值，最后变成「有的淡绿、有的深灰」。
    *
    * <p>★为什么不直接复用 themeBg()：日间正文是纯白，弹层跟白底在浅色正文上分不出层次；
    * 夜间正文 #121212 又太黑。这里按主题给三档同色系的淡绿 / 墨绿，
    * 正文（themeBg）与弹层（panelBg）各走各的，互不影响。</p>
    */
   private int panelBg() {
      if (this.panelDark()) {
         return Color.parseColor("#1E2B22");     // 夜间：墨绿（亮绿在夜里刺眼）
      }
      if (this.settings != null && this.settings.theme == 2) {
         return Color.parseColor("#DCEFD9");     // 护眼：比正文 #E3F4E6 略深一档，形成层次
      }
      return Color.parseColor("#E8F5E9");        // 日间 / 自定义：淡绿
   }

   /** 是否夜间（弹层配色分支用；settings 还没加载时按日间处理）。 */
   private boolean panelDark() {
      return this.settings != null && this.settings.theme == 1;
   }

   /**
    * 弹层文字主色：浅绿底配深墨绿字，夜间反成浅绿白。
    * ★只换底不改字＝白字白底，整块面板会「隐身」，这是本套改动最容易翻车的点。
    */
   private int panelFg() {
      return this.panelDark() ? Color.parseColor("#DCE8DC") : Color.parseColor("#2E3B2E");
   }

   /** 主色按指定不透明度合成（次级文字 / 描边 / 填充都从它派生，保证同色系）。 */
   private int panelFgAlpha(int alpha) {
      int fg = this.panelFg();
      return Color.argb(alpha, Color.red(fg), Color.green(fg), Color.blue(fg));
   }

   /** 弹层次级文字色（说明 / 提示 / 数值）：主色 70%。 */
   private int panelFgSub() {
      return this.panelFgAlpha(0xB3);
   }

   /** 弹层描边 / 分隔色：主色 20%，低对比、不抢注意力。 */
   private int panelOutline() {
      return this.panelFgAlpha(0x33);
   }

   /** 弹层「再压一档」的填充色（分段组底 / 未选中轨道）：主色 8%。 */
   private int panelFill() {
      return this.panelFgAlpha(0x14);
   }

   /**
    * 弹层遮罩色：设置面板展开时盖在正文上，让阅读区「变淡」。
    * 浅色主题用弹层底色的 30% 半透明（正文被淡绿洗淡，与听书面板的 dim 观感一致）；
    * 夜间用 32% 黑（夜里再叠一层亮色反而更刺眼）。
    */
   private int panelScrim() {
      if (this.panelDark()) {
         return 0x52000000;
      }
      int bg = this.panelBg();
      return Color.argb(0x4D, Color.red(bg), Color.green(bg), Color.blue(bg));
   }

   /**
    * 弹层容器底：淡绿圆角 + 1dp 低对比描边。
    *
    * @param topOnly true＝只圆上面两角（从底部滑出的面板），false＝四角全圆（居中弹框）
    */
   private GradientDrawable panelShape(boolean topOnly) {
      float dp = this.getResources().getDisplayMetrics().density;
      GradientDrawable d = new GradientDrawable();
      d.setShape(GradientDrawable.RECTANGLE);
      float r = 16.0F * dp;
      if (topOnly) {
         d.setCornerRadii(new float[]{r, r, r, r, 0.0F, 0.0F, 0.0F, 0.0F});
      } else {
         d.setCornerRadius(r);
      }
      d.setColor(this.panelBg());
      d.setStroke(Math.max(1, Math.round(dp)), this.panelOutline());
      return d;
   }

   private int webScrollMax() {
      return this.webMaxScroll;
   }

   private float currentWebFraction() {
      if (this.webMaxScroll <= 0) {
         return 0.0F;
      } else {
         int y = this.webView != null ? this.webView.getScrollY() : this.webScrollY;
         float f = (float)y / (float)this.webMaxScroll;
         return Math.max(0.0F, Math.min(1.0F, f));
      }
   }

   private void scrollWebViewToFraction(float f) {
      f = Math.max(0.0F, Math.min(1.0F, f));
      int y = (int)(f * (float)this.webMaxScroll);
      if (this.webView != null) {
         this.webView.scrollTo(0, y);
      }

      this.webScrollY = y;
   }

   private int computeWebMaxScrollNative() {
      if (this.webView == null) {
         return 0;
      } else {
         float scale = this.webView.getScale();
         if (scale <= 0.0F) {
            scale = 1.0F;
         }

         int max = (int)((float)this.webView.getContentHeight() * scale) - this.webView.getHeight();
         return Math.max(0, max);
      }
   }

   private int resolveScrollY(float y, float f) {
      int max = this.webMaxScroll;
      int target = (int)y;
      if (max > 0) {
         if (target < 0 || target > max) {
            target = (int)(f * (float)max);
         }

         target = Math.max(0, Math.min(max, target));
      } else {
         target = Math.max(0, target);
      }

      return target;
   }

   private void scrollToCharExact(long off, Runnable done) {
      // 窗口化：#book 里只有窗口内的文本，目标偏移在窗口外时 __at 必然定位失败，先把窗口挪过去
      if (this.settings.pageMode == 0 && this.windowReady && this.windowRendered && this.chunkCount > 0
            && (off < this.windowBaseOffset || off >= this.windowEndOffset)) {
         this.ensureWindowFor(off, this.winToken, () -> this.scrollToCharExact(off, done));
         return;
      }

      if (this.webView == null) {
         if (done != null) {
            done.run();
         }

      } else {
         long o = Math.max(0L, Math.min(this.totalChars, off));
         float f = this.totalChars > 0L ? (float)((double)o / (double)this.totalChars) : 0.0F;
         // 窗口化后 #book 里只装了 [windowBaseOffset, windowEndOffset) 这段文本，
         // __at 数的是 DOM 内的局部偏移，必须把全局偏移换算成窗口相对偏移，否则锚点会落到窗口内的错误位置。
         boolean windowed = this.settings.pageMode == 0 && this.windowReady && this.windowRendered && this.chunkCount > 0;
         long jsOff = windowed ? Math.max(0L, o - this.windowBaseOffset) : o;
         String js = "(function(){var _t0=performance.now();var b=__book();if(!b)return '-1,0,0';var r=__at(" + jsOff + ");if(!r)return '-2,0,0';var rr=document.createRange();try{rr.setStart(r.startContainer,r.startOffset);rr.setEnd(r.startContainer,r.startOffset);}catch(e){return '-3,0,0';}var s=document.createElement('span');try{rr.insertNode(s);}catch(e){return '-4,0,0';}var t1=0,e=s;while(e){t1+=e.offsetTop;e=e.offsetParent;}var rect=s.getBoundingClientRect();var t2=rect.top+(window.pageYOffset||document.documentElement.scrollTop||0);if(s.parentNode)s.parentNode.removeChild(s);try{b.normalize();}catch(e){}var _dt=performance.now()-_t0;if(!(t1>=0))return '-5,0,0';return Math.round(t1)+','+Math.round(t2)+','+_dt.toFixed(1);})()";
         long evalStart = System.currentTimeMillis();
         this.webView.evaluateJavascript(js, (value) -> {
            float t1 = -1.0F;
            float t2 = -1.0F;
            float jsInner = -1.0F;
            if (value != null && value.contains(",")) {
               String[] p = value.replace("\"", "").split(",");
               t1 = this.parseJsNumber(p[0]);
               t2 = p.length > 1 ? this.parseJsNumber(p[1]) : -1.0F;
               jsInner = p.length > 2 ? this.parseJsNumber(p[2]) : -1.0F;
            }

            long javaMs = System.currentTimeMillis() - evalStart;
            float scale = this.webView != null ? this.webView.getScale() : 1.0F;
            if (scale <= 0.0F) {
               scale = 1.0F;
            }

            boolean fallback = t1 < 0.0F && t2 < 0.0F;
            if (fallback) {
               int approx;
               if (windowed) {
                  // 窗口化下用 chunk 坐标表插值，比「整本像素比例」准得多（章节标题行高与正文不同，比例法系统性偏移）
                  approx = this.resolveScrollY((float)Math.round((this.estimateOffsetY(o) + (float)this.settings.marginVertical) * scale), f);
               } else {
                  int vh = this.webView != null ? this.webView.getHeight() : 0;
                  approx = this.resolveScrollY((float)((int)(f * (float)(this.webMaxScroll + vh))), f);
               }

               if (this.webView != null) {
                  this.webView.scrollTo(0, approx);
               }
            } else {
               float yCss = t2 >= 0.0F ? t2 : t1;
               int target = this.resolveScrollY((float)Math.round(yCss * scale), f);
               if (this.webView != null) {
                  this.webView.scrollTo(0, target);
               }
            }

            if (PERF_LOG) Log.d("EbookPerf", "SCROLL_TO_CHAR off=" + o + " javaMs=" + javaMs + " jsInnerMs=" + jsInner + " t1=" + t1 + " t2=" + t2 + " fallback=" + fallback);
            if (done != null) {
               done.run();
            }

         });
      }
   }

   private void refreshScrollMetrics(Runnable after) {
      if (this.webView != null && this.settings.pageMode == 0) {
         int m = this.computeWebMaxScrollNative();
         if (m > 0) {
            this.webMaxScroll = m;
         }

         if (after != null) {
            after.run();
         }

      } else {
         if (after != null) {
            after.run();
         }

      }
   }

   private void restoreScrollPosition() {
      Runnable r = new Runnable() {
         int tries = 0;

         public void run() {
            if (EbookReaderActivity.this.restoring) {
               EbookReaderActivity.this.refreshScrollMetrics(() -> {
                  if (EbookReaderActivity.this.restoring) {
                     if (EbookReaderActivity.this.webMaxScroll > 0) {
                        EbookReaderActivity.this.applyRestoreTarget();
                     } else if (this.tries++ >= 25) {
                        EbookReaderActivity.this.finishRestore(EbookReaderActivity.this.currentFrac);
                     } else {
                        EbookReaderActivity.this.webView.postDelayed(this, 80L);
                     }

                  }
               });
            }
         }
      };
      this.webView.post(r);
   }

   private void applyRestoreTarget() {
      long off = this.restoreTargetOffset;
      if (off <= 0L) {
         this.restoreByFraction();
      } else if (this.restoring) {
         this.scrollToCharExact(off, () -> {
            this.currentCharOffset = off;
            this.exactCharOffset = off;
            this.exactFailStreak = 0;
            this.currentFrac = this.currentWebFraction();
            this.refreshScrollMetrics(() -> {
               this.finishRestore(this.currentFrac);
               this.freezeOffsetWrites(500L);
            });
         });
      }
   }

   private void restoreByFraction() {
      float f = Math.max(0.0F, Math.min(1.0F, this.restoreTargetFrac));
      this.scrollWebViewToFraction(f);
      if (this.totalChars > 0L) {
         this.currentCharOffset = (long)(f * (float)this.totalChars);
      }

      this.finishRestore(f);
   }

   private void finishRestore(float f) {
      this.currentFrac = f;
      this.restoring = false;
      this.switchingMode = false;
      if (this.tJumpStartMs > 0L) {
         if (PERF_LOG) Log.d("EbookPerf", "RESTORE_DONE jumpTotalMs=" + (System.currentTimeMillis() - this.tJumpStartMs) + " off=" + this.currentCharOffset + " win=[" + this.winStart + "," + this.winEnd + "]");
         this.tJumpStartMs = 0L;
      }

      this.webView.setVisibility(0);
      this.pager.setVisibility(8);
      this.hideLoading();
      this.updateProgressUI(f);
   }

   private void applyContentBackground() {
      if (this.contentView != null) {
         this.contentView.setBackgroundColor(Color.parseColor(this.themeBg()));
      }

      // 顶部信息行跟阅读主题走：背景同正文，文字取正文色的弱化版（小字号配淡色，不与正文抢注意力）
      if (this.headerBar != null) {
         this.headerBar.setBackgroundColor(Color.parseColor(this.themeBg()));
         int c = Color.parseColor(this.themeText());
         int sub = Color.argb(150, Color.red(c), Color.green(c), Color.blue(c));
         if (this.headerChapter != null) {
            this.headerChapter.setTextColor(sub);
         }

         if (this.headerPage != null) {
            this.headerPage.setTextColor(sub);
         }
      }

      // 底部倒计时**弹出框**：圆角 + 淡描边 + 轻阴影，悬浮在正文之上（见布局注释），不参与排版。
      // 底色用不透明主题底色 —— 半透明会把底下的正文透出来打成花屏。
      if (this.footerCountdown != null) {
         float dens = this.getResources().getDisplayMetrics().density;
         int bgc = Color.parseColor(this.themeBg());
         int fgc = Color.parseColor(this.themeText());
         GradientDrawable shape = new GradientDrawable();
         shape.setShape(0);
         shape.setCornerRadius(dens * 18.0F);
         shape.setColor(bgc);
         shape.setStroke((int)Math.max(1.0F, dens),
                 Color.argb(46, Color.red(fgc), Color.green(fgc), Color.blue(fgc)));
         this.footerCountdown.setBackground(shape);
         this.footerCountdown.setTextColor(Color.argb(170, Color.red(fgc), Color.green(fgc), Color.blue(fgc)));
         this.footerCountdown.setElevation(dens * 6.0F);
      }

      if (this.loadingView != null) {
         this.loadingView.setBackgroundColor(Color.parseColor(this.themeBg()));
         if (this.loadingText != null) {
            this.loadingText.setTextColor(Color.parseColor(this.themeText()));
         }

         // 「改用滚动模式」染强调色：它是个可点的出口，颜色要和普通说明文字区分开
         if (this.loadingAction != null) {
            this.loadingAction.setTextColor(this.panelAccentText());
         }
      }

      // 听书浮窗跟着日/夜主题走（在设置面板里切主题时本方法会被调到）
      this.applyTtsFloatTheme();
      // ★弹层也要一起刷：面板 / 分段组 / 滑块 / 开关 / 气泡全是运行时上色的，切主题后只刷正文，
      //   设置面板会停在旧主题的配色上（淡绿底配夜间浅字 = 一片白斑）。
      this.applySettingsPanelTheme();
      if (this.ttsDialog != null && this.ttsDialog.isShowing()) {
         this.applyTtsPanelTheme();
      }
   }

   private void showLoading() {
      if (this.loadingView != null) {
         this.loadingView.setVisibility(0);
      }

      if (this.loadingText != null) {
         this.loadingText.setText(R.string.ebook_loading);
      }

      this.hideLoadingFallback();
   }

   private void hideLoading() {
      if (this.loadingView != null && this.loadingView.getVisibility() == 0) {
         this.loadingView.setVisibility(8);
      }

      this.hideLoadingFallback();
   }

   /** 加载态文案：让用户看得出「在解析」还是「在排版 47%」，而不是对着一个转圈干等。 */
   private void setLoadingText(int resId) {
      if (this.loadingView != null && this.loadingView.getVisibility() == 0 && this.loadingText != null) {
         this.loadingText.setText(resId);
      }

   }

   /**
    * 亮出「改用滚动模式」的倒计时。只在**真的在整本排版**时挂上（见 repaginateAsync），
    * 命中分页缓存的秒开路径根本不会走到这里，所以正常书不会看到这个按钮。
    */
   private void armLoadingFallback() {
      this.armLoadingFallback(15000L);
   }

   /**
    * 同上，可指定等待时长（毫秒）。
    *
    * <p>★解析阶段用**短**超时（3s）：正常书解析是毫秒级，等满 3 秒还没回来＝这本确实大/确实慢，
    * 此时必须给一条出路，否则用户看到的就是「卡死在正在解析文本」。
    * 排版阶段仍用**长**超时（15s）：整本排版几十秒属正常，过早亮按钮反而打扰。
    */
   private void armLoadingFallback(long delayMs) {
      if (this.loadingAction == null || this.loadingView == null) {
         return;
      }

      this.loadingView.removeCallbacks(this.loadingFallbackTask);
      this.loadingView.postDelayed(this.loadingFallbackTask, delayMs);
   }

   private void hideLoadingFallback() {
      if (this.loadingAction != null) {
         this.loadingAction.setVisibility(8);
      }

      if (this.loadingView != null) {
         this.loadingView.removeCallbacks(this.loadingFallbackTask);
      }

   }

   /**
    * 加载遮罩上那条兜底的点击动作：按「卡在哪一阶段」分流。
    *
    * <p>★正文还没解析出来时**绝不能**走滚动模式 —— {@link #openAsScrollMode()} 第一行就判
    * {@code content == null} 直接 return，点了毫无反应，用户体感是「按钮是假的，而且还在卡着」。
    * 这一阶段唯一有意义的出路是关掉这本书（回书架换个来源/格式）。
    */
   private void onLoadingActionClick() {
      if (this.content == null) {
         this.finish();
         return;
      }

      this.openAsScrollMode();
   }

   /**
    * 从加载遮罩切到滚动模式 —— 给「大书整本排版太久」一条出路。
    *
    * <p>分页模式要先把 400 万字整本量一遍才有第一页；滚动模式只渲染可视窗口，
    * 同一本书秒开。这里只改模式，字号/主题/进度都不动，页表任务用 token 作废。
    */
   private void openAsScrollMode() {
      if (this.content == null || this.settings == null) {
         return;
      }

      ++this.paginateToken;          // 正在跑的分页任务在下一个段落边界自行收手
      this.pagePaging = false;
      this.pagePagingPct = -1;
      this.settings.pageMode = 0;
      this.scheduleSaveSettings();
      this.hideLoadingFallback();
      this.setLoadingText(R.string.ebook_loading);
      this.applyMode();              // 滚动模式自带 8s 兜底撤加载态
      FileUtils.makeText(this, "已改用滚动模式：本书较大，整本排版太慢");
   }

   private float parseJsNumber(String value) {
      if (value != null && !value.isEmpty() && !"null".equals(value) && !"undefined".equals(value)) {
         try {
            return Float.parseFloat(value.replace("\"", "").trim());
         } catch (NumberFormatException var3) {
            return -1.0F;
         }
      } else {
         return -1.0F;
      }
   }

   /**
    * 把 JS `__offTop()` 返回的 "窗口内块序号,块内字符数" 解码成全局字符偏移。
    * 解不出来返回 -1（调用方退回 offsetForScrollY 的插值估算）。
    */
   private long decodeWindowOffset(String value) {
      if (value == null || this.chunkRanges == null) return -1L;
      String v = value.replace("\"", "").trim();
      int c = v.indexOf(44);
      if (c <= 0) return -1L;
      try {
         int idx = Integer.parseInt(v.substring(0, c).trim());
         int acc = Integer.parseInt(v.substring(c + 1).trim());
         int k = this.winStart + idx;
         if (k < 0 || k >= this.chunkCount || k >= this.chunkRanges.size()) return -1L;
         long off = (long)((int[])this.chunkRanges.get(k))[0] + (long)Math.max(0, acc);
         return Math.max(0L, Math.min(this.totalChars, off));
      } catch (NumberFormatException var8) {
         return -1L;
      }
   }

   /**
    * 是否正好落在「当前窗口首块的第 0 个字符」。
    * WebView 还没把程序化滚动反映到 JS 布局时，caretRangeFromPoint 命中的就是这里；
    * 而阅读途中真停在窗口首块首字的概率极低（窗口是以当前位置为中心铺的），故可安全判为伪值。
    */
   private boolean isWindowHeadOffset(long off) {
      if (this.winStart <= 0 || this.chunkRanges == null || this.winStart >= this.chunkRanges.size()) return false;
      return off == (long)((int[])this.chunkRanges.get(this.winStart))[0];
   }

   /**
    * 当前阅读位置的最可信值：优先用 DOM 精确问位结果，没有才退回滚动插值。
    * 章节判定 / 书签 / 续读保存都走它 —— 插值稳定落后 200~400 字，直接拿去判章会在章首附近错一章。
    */
   private long readingOffset() {
      // 分页模式没有 DOM 问位来源，currentCharOffset 由 pageStartChars 驱动本身就是精确的；
      // 若仍读 exactCharOffset，会一直返回切模式前滚动模式留下的旧值 —— 顶栏章节名从此不动。
      if (this.settings == null || this.settings.pageMode != 0) return this.currentCharOffset;
      return this.exactCharOffset >= 0L ? this.exactCharOffset : this.currentCharOffset;
   }

   /**
    * 落位冻结 ms 毫秒：期间不让插值粗估、也不让滞后的 DOM 结果改写偏移（跳转目标本身即精确值），
    * 冻结结束后补一次精确问位确认真实落点。
    */
   private void freezeOffsetWrites(long ms) {
      this.jumpSettleUntilMs = System.currentTimeMillis() + ms;
      if (this.uiHandler != null) {
         this.uiHandler.postDelayed(() -> {
            this.lastExactQueryMs = 0L;
            this.scheduleOffsetQuery();
         }, ms + 30L);
      }
   }

   /**
    * 精确定位「视口顶部是全书第几个字符」。
    * 必须问 DOM：chunk 有 13 万字 / 约 19 万 CSS px（≈20~30 章），块内按字符比例线性插值的误差
    * 动辄上千字符（正文/对白/章节标题密度差异），足以让顶部章节名与正文差 1~3 章，
    * 并让「下一章」拿着偏前的 offset 反复跳回同一章（表现为点了没反应）。
    */
   private void queryOffsetAsync() {
      if (this.webView == null || this.settings.pageMode != 0 || this.restoring || this.switchingMode) return;
      if (this.windowReady && this.windowRendered && this.chunkCount > 0) {
         final int wtok = this.winToken;
         this.webView.evaluateJavascript("__offTop()", value -> {
            if (wtok != this.winToken || this.webView == null || this.restoring || this.switchingMode) return;
            // 落位冻结期直接丢弃：evaluateJavascript 是异步的，WebView 往往还没把新的滚动位置反映到 JS 布局，
            // 此时 caret 命中的仍是跳转前那一行（日志里 dom=451659 / 目标 458807 就是这么来的）。
            // 跳转目标本身就是精确值，冻结结束后 freezeOffsetWrites 会补一次问位确认真实落点。
            if (System.currentTimeMillis() < this.jumpSettleUntilMs) return;
            long interp = this.offsetForScrollY();
            long exact = this.decodeWindowOffset(value);
            if (exact >= 0L && this.isWindowHeadOffset(exact)) {
               exact = -1L;   // 窗口首块第 0 字：滚动尚未反映到 JS 时的典型伪值（dom=125874 那条）
            }

            if (exact >= 0L) {
               this.exactCharOffset = exact;
               this.exactFailStreak = 0;
               this.offsetBias = Math.max(-4000L, Math.min(4000L, exact - interp));
               this.currentCharOffset = exact;
            } else {
               if (++this.exactFailStreak >= 3) this.exactCharOffset = -1L;
               this.currentCharOffset = Math.max(0L, Math.min(this.totalChars, interp + this.offsetBias));
            }

            this.currentFrac = this.totalChars > 0L
                    ? (float)((double)this.currentCharOffset / (double)this.totalChars) : 0.0F;
            this.updateProgressUI(this.currentFrac);
            if (PERF_LOG) {
               // 整块受 PERF_LOG 保护：关掉时连 1s 节流的时间戳比较也一并被死代码消除
               long tl = System.currentTimeMillis();
               if (tl - this.lastOffLogMs >= 1000L) {
                  this.lastOffLogMs = tl;
                  Log.d("EbookPerf", "OFF_EXACT dom=" + exact + " interp=" + interp
                          + " d=" + (exact >= 0L ? exact - interp : 0L) + " bias=" + this.offsetBias
                          + " use=" + this.readingOffset()
                          + " ch=" + this.currentChapterIndex(this.readingOffset())
                          + " show=" + this.navChapterIndex()   // updateProgressUI 已跑过一次，此处取稳定值
                          + " nav=" + this.lastNavChapter + " miss=" + this.exactFailStreak);
               }
            }
         });
      } else if (this.totalChars > 0L) {
         float f = this.currentWebFraction();
         this.currentCharOffset = Math.max(0L, Math.min(this.totalChars, (long)(f * (float)this.totalChars)));
         // 小文件不走窗口化，没有 DOM 问位来源；不清掉的话 readingOffset 会一直卡在上次跳转的目标上
         if (this.chunkCount <= 0) this.exactCharOffset = -1L;
      }
   }

   /**
    * 滚动中「首沿节流 250ms」+「停手后 120ms 补一次」：
    * 惯性滚动期间只有 trailing 防抖的话永远不触发，章节名会一直停在起跳前的值。
    */
   private void scheduleOffsetQuery() {
      if (this.uiHandler == null) return;
      long now = System.currentTimeMillis();
      if (now - this.lastExactQueryMs >= 250L) {
         this.lastExactQueryMs = now;
         this.queryOffsetAsync();
      }

      if (this.pendingOffsetQuery != null) {
         this.uiHandler.removeCallbacks(this.pendingOffsetQuery);
      }

      this.pendingOffsetQuery = () -> {
         this.pendingOffsetQuery = null;
         this.lastExactQueryMs = System.currentTimeMillis();
         this.queryOffsetAsync();
      };
      this.uiHandler.postDelayed(this.pendingOffsetQuery, 120L);
   }

   private void beginModeSwitch() {
      if (this.settings.pageMode == 1 && !this.pageStartChars.isEmpty() && this.pager.getAdapter() != null) {
         int idx = Math.max(0, Math.min(this.pager.getCurrentItem(), this.pageStartChars.size() - 1));
         this.currentCharOffset = (long)(Integer)this.pageStartChars.get(idx);
      }

      this.switchingMode = true;
      if (this.uiHandler != null) {
         this.uiHandler.postDelayed(() -> this.switchingMode = false, 5000L);
      }

   }

   private void startProgressLoop() {
      this.running = true;
      this.progressRunnable = new Runnable() {
         public void run() {
            if (EbookReaderActivity.this.running) {
               if (EbookReaderActivity.this.settings.pageMode == 1) {
                  if (!EbookReaderActivity.this.switchingMode && !EbookReaderActivity.this.pageStartChars.isEmpty() && EbookReaderActivity.this.pager.getAdapter() != null && EbookReaderActivity.this.pager.getAdapter().getItemCount() == EbookReaderActivity.this.pageStartChars.size()) {
                     int idx = EbookReaderActivity.this.pager.getCurrentItem();
                     EbookReaderActivity.this.currentCharOffset = (long)(Integer)EbookReaderActivity.this.pageStartChars.get(Math.min(idx, EbookReaderActivity.this.pageStartChars.size() - 1));
                     EbookReaderActivity.this.updateProgressUI((float)((double)idx + (double)0.5F) / (float)EbookReaderActivity.this.pageStartChars.size());
                  }
               } else if (EbookReaderActivity.this.settings.pageMode == 0 && !EbookReaderActivity.this.restoring && !EbookReaderActivity.this.switchingMode) {
                  EbookReaderActivity.this.refreshScrollMetrics(() -> {
                     if (!EbookReaderActivity.this.restoring && !EbookReaderActivity.this.switchingMode) {
                        if (EbookReaderActivity.this.webMaxScroll > 0) {
                           // 先由 chunk 坐标表更新字符偏移，再据此算进度：与 onScrollChanged 用同一来源，
                           // 否则两条路径（像素比例 vs 字符比例）互相回写会让进度条来回抖
                           EbookReaderActivity.this.queryOffsetAsync();
                           float f;
                           if (EbookReaderActivity.this.windowReady && EbookReaderActivity.this.windowRendered
                                 && EbookReaderActivity.this.chunkCount > 0 && EbookReaderActivity.this.totalChars > 0L) {
                              f = (float)((double)EbookReaderActivity.this.currentCharOffset / (double)EbookReaderActivity.this.totalChars);
                           } else {
                              f = EbookReaderActivity.this.currentWebFraction();
                           }

                           EbookReaderActivity.this.currentFrac = f;
                           EbookReaderActivity.this.updateProgressUI(f);
                        }

                     }
                  });
               }

               EbookReaderActivity.this.uiHandler.postDelayed(this, 600L);
            }
         }
      };
      this.uiHandler.postDelayed(this.progressRunnable, 600L);
   }

   private void updateProgressUI(float frac) {
      int pct = (int)(frac * 100.0F);
      if (!this.seeking) {
         this.seek.setProgress(Math.min(100, Math.max(0, pct)));
      }

      this.progressText.setText(pct + "%");
      if (this.settings.pageMode == 1 && this.pageStartChars != null && !this.pageStartChars.isEmpty()) {
         this.pageText.setText(this.pager.getCurrentItem() + 1 + "/" + this.pageStartChars.size());
      } else {
         this.pageText.setText("");
      }

      this.updateStats();
      this.updateChapterButtons();
      this.updateChapterName();
      this.updateReadingHeader();
   }

   /** 拖动进度条：显示悬浮页数气泡（内容=落点页数，横向跟手拇指、竖在进度条上方）。 */
   private void showProgBubble(int progress) {
      if (this.progBubble == null || this.seek == null) {
         return;
      }

      this.progBubble.setText(this.progBubbleText(progress));
      this.progBubble.setVisibility(View.VISIBLE);
      this.positionProgBubble();
   }

   /** 拖动中刷新气泡内容与位置（onProgressChanged 每动一格都会走到）。 */
   private void updateProgBubble(int progress) {
      if (this.progBubble == null || this.progBubble.getVisibility() != View.VISIBLE) {
         return;
      }

      String text = this.progBubbleText(progress);
      if (!text.equals(this.progBubble.getText())) {
         this.progBubble.setText(text);
      }

      this.positionProgBubble();
   }

   private void hideProgBubble() {
      if (this.progBubble != null) {
         this.progBubble.setVisibility(View.GONE);
      }

   }

   /**
    * 把气泡摆到进度条**轨道正上方**、且**整体在底栏之上**（统一换算到根 FrameLayout 坐标）。
    *
    * <p>几何推导（三条，缺一条就会重现「页数跑到线下」）：</p>
    * <ol>
    *   <li><b>坐标系必须统一</b>：气泡是 {@code ebook_root} 的子 View，{@code setX/setY} 用的是
    *       <b>父容器</b>坐标；而 {@code getLocationInWindow} 给的是<b>窗口</b>坐标。原实现直接把
    *       窗口 y 当父容器 y 用，只要 root 在窗口里不是 (0,0)（状态栏 inset、分屏、多窗口、手势条
    *       适配任一情况），气泡就整体上下漂 —— 所以这里把 seek / 底栏 / root 的窗口坐标都取出来，
    *       一律减 rootLoc 换算成 root 内相对坐标。</li>
    *   <li><b>纵向基准取轨道中心，不是 SeekBar 顶边</b>：SeekBar 是 {@code wrap_content}（本体
    *       约 40~48dp，随 ROM 最小高度变化），可见轨道画在自身高度的<b>垂直中央</b>。用顶边当基准
    *       会凭空多出半条 SeekBar 的误差，且换个机型就变一次。</li>
    *   <li><b>底栏是硬边界</b>：进度条本身长在底栏内部（底栏第一行），所以「轨道中心往上让
    *       拇指半径 + 6dp」算出来的位置仍然落在底栏那条 colorPrimary 绿带里 —— 用户看到的就是
    *       「页数在线下面 / 埋在绿条里」。因此再 clamp 一次：气泡底边永远 ≤ 底栏顶边 - 4dp。</li>
    * </ol>
    *
    * <p>拇指横坐标优先取 thumb 实绘 bounds（{@code setThumbPos} 每次进度变化都会重算，是真值），
    * 换算回 SeekBar 坐标要加回 padding 并扣掉 mThumbOffset（stock 值 = thumb 宽/2）；
    * bounds 还没算出来（首帧）时退回标准公式 padL + scale*(w-padL-padR)，拇指半径退 12dp。</p>
    */
   private void positionProgBubble() {
      if (this.progBubble == null || this.seek == null
              || this.progBubble.getVisibility() != View.VISIBLE
              || this.seek.getWidth() <= 0) {
         return;
      }

      View root = this.findViewById(R.id.ebook_root);
      if (root == null || root.getWidth() <= 0) {
         return;
      }

      float dens = this.getResources().getDisplayMetrics().density;
      int sbw = this.seek.getWidth();
      int padL = this.seek.getPaddingLeft();
      int padR = this.seek.getPaddingRight();
      float scale = (float)this.seek.getProgress() / (float)Math.max(1, this.seek.getMax());
      int cx = padL + (int)(scale * (float)(sbw - padL - padR) + 0.5F);
      // 拇指半径：有实绘 bounds 就用它的高一半（各 ROM 拇指大小不一致），拿不到退 12dp
      int thumbRadius = (int)(dens * 12.0F);
      Drawable thumb = this.seek.getThumb();
      if (thumb != null) {
         Rect tb = thumb.getBounds();
         if (!tb.isEmpty()) {
            cx = tb.centerX() + padL - thumb.getIntrinsicWidth() / 2;
            thumbRadius = Math.max(1, tb.height() / 2);
         }
      }

      // ① 统一坐标系：窗口坐标 → root 相对坐标（见方法注释第 1 条）
      int[] seekLoc = new int[2];
      int[] rootLoc = new int[2];
      this.seek.getLocationInWindow(seekLoc);
      root.getLocationInWindow(rootLoc);

      // 气泡宽度随文本变（"9/99" vs "100/999"）：先手动量一次 wrap_content 尺寸再定位
      this.progBubble.measure(
              View.MeasureSpec.makeMeasureSpec(root.getWidth(), View.MeasureSpec.AT_MOST),
              View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
      int bw = this.progBubble.getMeasuredWidth();
      int bh = this.progBubble.getMeasuredHeight();
      int edge = (int)(dens * 8.0F);
      int gap = (int)(dens * 6.0F);

      // ② 横向：拇指中心换算到 root 坐标后以气泡中心对齐，再夹在左右各 8dp 内
      float bx = (float)(seekLoc[0] - rootLoc[0] + cx) - (float)bw / 2.0F;
      bx = Math.max((float)edge, Math.min(bx, (float)(root.getWidth() - bw - edge)));

      // ③ 纵向：轨道中心（seek 顶边 + 自身高度一半）→ 让开拇指半径 + 贴手间距 + 气泡高度
      int trackCy = seekLoc[1] - rootLoc[1] + this.seek.getHeight() / 2;
      float by = (float)(trackCy - thumbRadius - gap - bh);

      // ④ 硬保险：底栏可见时，气泡底边必须压在底栏顶边之上 4dp 以上
      //    ★底栏未显示 / 还没量出高度时**跳过**这条：那时 getLocationInWindow 给的是陈旧值，
      //      clamp 上去会把气泡顶到屏幕最上面（y 直接变成 0），比偏一点更难看。
      View bar = this.bottomBar;
      if (bar != null && bar.getVisibility() == View.VISIBLE && bar.getHeight() > 0) {
         int[] barLoc = new int[2];
         bar.getLocationInWindow(barLoc);
         int barTop = barLoc[1] - rootLoc[1];
         by = Math.min(by, (float)(barTop - bh - (int)(dens * 4.0F)));
      }
      // ⑤ 屏幕上沿兜底：宁可贴着顶部，也不要把 y 摆成负数（负值＝整块气泡跑出屏幕）
      by = Math.max(0.0F, by);

      this.progBubble.setX(bx);
      this.progBubble.setY(by);
   }

   /**
    * 气泡内容：分页模式按 pageStartChars 精确定位「落点页/总页」；
    * 滚动模式总屏数与顶栏页码同源（scrollTotalPages，保证两边总页数一致），
    * 落点屏按进度比例线性推算（正文行高均匀时与真实落点相差不超过 1 屏）；
    * 都算不出来（还没量完）退回百分比。
    */
   private String progBubbleText(int progress) {
      float frac = (float)progress / 100.0F;
      if (this.settings.pageMode == 1 && this.pageStartChars != null && !this.pageStartChars.isEmpty()) {
         long off = (long)(frac * (float)this.totalChars);
         int idx = 0;

         for (int i = 0; i < this.pageStartChars.size() && (long)(Integer)this.pageStartChars.get(i) <= off; idx = i++) {
         }

         return idx + 1 + "/" + this.pageStartChars.size();
      }

      int total = this.scrollTotalPages();
      if (total > 0) {
         int page = (int)Math.floor((double)(frac * (float)total)) + 1;
         return Math.max(1, Math.min(total, page)) + "/" + total;
      }

      return progress + "%";
   }

   private void updateChapterName() {
      if (this.chapterView != null && this.content != null) {
         // 用 navChapterIndex 而不是 currentChapterTitle(currentCharOffset)：
         // 跳章后落点可能比章首早几个像素（顶部第一行还是上一章的末行），顶栏就会倒退一章。
         int i = this.navChapterIndex();
         this.chapterView.setText(
                 i >= 0 && i < this.content.chapters.size()
                         ? ((TxtParser.Chapter)this.content.chapters.get(i)).title : "");
      }
   }

   /**
    * 内容区最顶部信息行：左侧本章标题、右侧「当前页/总页数」。
    * <p>页码口径按模式分开 —— 分页模式用真实页表（{@code pageStartChars} + pager 当前页）；
    * 滚动模式**没有页的概念**，用「一屏 = 一页」换算（正文总高 / 视口可视高），与滚动条位置天然自洽、
    * 不需要额外测量，且随 chunk 高度收敛自动变准。</p>
    * <p>分页任务进行中时页码槽改显进度：几 MB 书全文排版要数秒，这是这段时间里唯一的进度反馈出口
    * （不遮正文、不打断阅读），否则用户看到的就是「改了字号半天没反应」。</p>
    */
   private void updateReadingHeader() {
      if (this.headerChapter == null || this.headerPage == null) return;
      String title = "";
      String page = "";
      if (this.content != null) {
         int ci = this.navChapterIndex();
         title = ci >= 0 && ci < this.content.chapters.size()
                 ? ((TxtParser.Chapter)this.content.chapters.get(ci)).title : "";
         page = this.readingPageIndicator();
      }

      // 滚动中 onScrollChanged 每帧都会走到这里，而章节名/页码变化远没那么频繁：
      // 文本没变就不要再 setText —— 相同文本也会走一遍 TextView 的重排流程。
      if (!title.equals(this.lastHeaderChapterText)) {
         this.lastHeaderChapterText = title;
         this.headerChapter.setText(title);
      }

      if (!page.equals(this.lastHeaderPageText)) {
         this.lastHeaderPageText = page;
         this.headerPage.setText(page);
      }
   }

   /** 右侧页码文本；算不出来时给空串 —— 宁可空着，也别显示「0/0」这类假值。 */
   private String readingPageIndicator() {
      if (this.pagePaging) {
         return this.pagePagingPct >= 0 ? "分页中 " + this.pagePagingPct + "%" : "分页中…";
      }

      if (this.settings.pageMode == 1) {
         if (this.pageStartChars != null && !this.pageStartChars.isEmpty() && this.pager != null
                 && this.pager.getAdapter() != null) {
            int total = this.pageStartChars.size();
            int cur = Math.max(0, Math.min(this.pager.getCurrentItem(), total - 1)) + 1;
            return cur + "/" + total;
         }

         return "";
      }

      int total = this.scrollTotalPages();
      if (total <= 0) return "";
      return Math.max(1, Math.min(total, this.scrollCurrentPage())) + "/" + total;
   }

   /** 滚动模式总页数 = 正文总高 / 一屏可视高（向上取整）。测量未完成时用外推高度，随测量推进收敛。 */
   private int scrollTotalPages() {
      float vh = this.scrollViewportCss();
      if (vh <= 0.0F) return 0;
      float total = this.chunkCount > 0 ? this.estimateChunkTop(this.chunkCount) : this.totalHeight;
      if (total <= 0.0F) return 0;
      return Math.max(1, (int)Math.ceil((double)(total / vh)));
   }

   /** 滚动模式当前页 = 已滚过几屏 + 1。 */
   private int scrollCurrentPage() {
      float vh = this.scrollViewportCss();
      if (vh <= 0.0F) return 1;
      float y = Math.max(0.0F, this.currentScrollYCss());
      return (int)Math.floor((double)(y / vh)) + 1;
   }

   /** 一屏能容纳正文的 CSS 高度（扣掉正文上下外边距）；还没布局完返回 0 = 调用方放弃换算。 */
   private float scrollViewportCss() {
      if (this.webView == null || this.webView.getHeight() <= 0) return 0.0F;
      float scale = this.webView.getScale() > 0.0F ? this.webView.getScale() : 1.0F;
      float h = (float)this.webView.getHeight() / scale - 2.0F * (float)this.settings.marginVertical;
      return h > 0.0F ? h : 0.0F;
   }

   private void updateStats() {
      int pct = this.totalChars > 0L ? (int)(this.currentCharOffset * 100L / this.totalChars) : 0;
      int mins = (int)((this.readMsTotal + (System.currentTimeMillis() - this.readStart)) / 60000L);
      this.statsView.setText(this.getString(R.string.ebook_stats, new Object[]{pct, mins}));
   }

   /** 点击右上角阅读时间：弹统一样式确认框，确认后将累计阅读时间清零 */
   private void confirmClearReadTime() {
      boolean dark = this.isReaderDark();
      AlertDialog d = GlassDialogs.message(this, dark,
            "阅读时间",
            "确定要清空阅读时间吗？",
            "清空",
            () -> {
               this.readMsTotal = 0L;
               this.readStart = System.currentTimeMillis();   // 本段会话也归零，避免仍计入当前累计
               this.saveReadMs(0L);
               this.updateStats();
            },
            "取消", null);
      // 与书签 / 搜索同一套淡绿弹层（正文 TextView 由 themeEbookDialog 递归上色）
      this.themeEbookDialog(d);
   }

   private void jumpToFraction(float frac) {
      if (this.content != null) {
         long off = (long)(frac * (float)this.totalChars);
         this.jumpToOffset(off);
      }
   }

   private void jumpToOffset(long off) {
      // 进度条/目录/书签/上下章跳转：选字一律先撤（浮动工具栏、放大镜、选区都不残留到新位置）
      this.exitWebSelection();
      if (this.content != null) {
         this.currentCharOffset = off;
         this.exactCharOffset = off;   // 跳转目标就是精确位置，先直接采信，避免落位前顶栏用旧值
         this.exactFailStreak = 0;
         this.lastNavChapter = -1;   // 目录/进度条/书签跳转：上/下一章的连点记录作废（gotoNext/PrevChapter 会在其后重新置位）
         this.tJumpStartMs = System.currentTimeMillis();
         if (this.settings.pageMode == 1 && this.pageStartChars != null) {
            int idx = 0;

            for(int i = 0; i < this.pageStartChars.size() && (long)(Integer)this.pageStartChars.get(i) <= off; idx = i++) {
            }

            if (PERF_LOG) Log.d("EbookPerf", "JUMP_PAGINATED off=" + off + " -> page=" + idx);
            this.pager.setCurrentItem(Math.min(idx, this.pageStartChars.size() - 1), true);
            this.updateProgressUI((float)((double)idx + (double)0.5F) / (float)this.pageStartChars.size());
         } else {
            float f = this.totalChars > 0L ? (float)((double)off / (double)this.totalChars) : 0.0F;
            this.currentFrac = f;
            if (this.restoring) {
               // 还原冻结期：只改目标，落位由 restoreScrollPosition / renderInitialWindow 统一完成
               this.restoreTargetOffset = off;
               this.restoreTargetFrac = f;
            } else {
               if (PERF_LOG) Log.d("EbookPerf", "JUMP_DIRECT off=" + off + " webMaxScroll=" + this.webMaxScroll + " win=[" + this.winStart + "," + this.winEnd + "]");
               // 落位期冻结偏移回写：跳转目标本身就是精确值。
               // 这 500ms 内既不让插值粗估把它冲掉，也不采信滞后的 DOM 问位结果（异步 eval 常常还停在跳转前那一行），
               // 否则顶部章节名会先闪一下错的章。冻结结束后 freezeOffsetWrites 自动补一次问位。
               this.freezeOffsetWrites(500L);
               final Runnable settle = () -> this.refreshScrollMetrics(() -> {
                  this.currentFrac = this.totalChars > 0L ? (float)((double)off / (double)this.totalChars) : 0.0F;
                  this.updateProgressUI(this.currentFrac);
               });
               if (this.webMaxScroll <= 0) {
                  this.refreshScrollMetrics(() -> this.scrollToCharExact(off, settle));
               } else {
                  this.scrollToCharExact(off, settle);
               }
            }
         }

      }
   }

   private void jumpToChapter(int ci) {
      if (this.content != null && ci >= 0 && ci < this.content.chapters.size()) {
         this.jumpToOffset((long)((TxtParser.Chapter)this.content.chapters.get(ci)).start);
      }
   }

   /**
    * 全局唯一的「当前章」判定（顶栏标题 / 上下章按钮 / 目录高亮 / 章节跳转都用它）。
    * 三步：readingOffset()（DOM 精确值优先）→ 章首吸附 → 导航记录纠偏。
    * 其中导航纠偏：若实测值仍**落后**于上次导航目标且不足一章，
    * 判定为坐标残差而非用户回滚，以导航记录为准 —— 否则「下一章」会拿偏前的 offset 反复跳回同一章（点了没反应），
    * 顶栏也会在跳章后显示成上一章。
    * 三个分支对 lastNavChapter 的清除都是「记录已失效」的等价判断，从展示路径调用同样安全。
    */
   private int navChapterIndex() {
      if (this.content == null || this.content.chapters.isEmpty()) return 0;
      int n = this.content.chapters.size();
      long ref = this.readingOffset();
      int ci = this.currentChapterIndex(ref);
      // 章首吸附：__offTop() 问的是「视口最顶一行」，章节交界处顶部常只剩上一章的一丝残行
      // （实测差 10 个字符就让顶栏闪回上一章）。离下一章开头不足 CHAP_SNAP_CHARS 时，
      // 说明章节标题已在视口上缘附近、整屏主体已是下一章，按下一章显示才符合观感。
      if (ci + 1 < n) {
         long ns = (long)((TxtParser.Chapter)this.content.chapters.get(ci + 1)).start;
         if (ns > ref && ns - ref <= CHAP_SNAP_CHARS) ++ci;
      }

      if (this.lastNavChapter >= 0 && this.lastNavChapter < n) {
         if (ci > this.lastNavChapter) {
            this.lastNavChapter = -1;                 // 用户已往后读过该章，记录作废
         } else if (ci < this.lastNavChapter) {
            int s = ((TxtParser.Chapter)this.content.chapters.get(this.lastNavChapter)).start;
            int e = this.lastNavChapter + 1 < n
                    ? ((TxtParser.Chapter)this.content.chapters.get(this.lastNavChapter + 1)).start
                    : (int)this.totalChars;
            // 容差取「不足一章」与 1500 字的较小值：落点残差最多是「顶行还停在上一章末行」量级，
            // 用整章长度当容差会让用户主动回滚重读上一章时顶栏迟迟不更新。
            long tol = Math.min((long)Math.max(1, e - s), 1500L);
            if ((long)s - ref <= tol) return this.lastNavChapter;
            this.lastNavChapter = -1;                 // 回退超出容差：用户确实往回滚了
         } else {
            return this.lastNavChapter;
         }
      }

      return ci;
   }

   private void gotoPrevChapter() {
      if (this.content != null && !this.content.chapters.isEmpty()) {
         int ci = this.navChapterIndex();
         if (ci > 0) {
            this.jumpToChapter(ci - 1);
            this.lastNavChapter = ci - 1;             // 必须在 jumpToChapter 之后：jumpToOffset 会清空记录
         }

      }
   }

   private void gotoNextChapter() {
      if (this.content != null && !this.content.chapters.isEmpty()) {
         int ci = this.navChapterIndex();
         if (ci < this.content.chapters.size() - 1) {
            this.jumpToChapter(ci + 1);
            this.lastNavChapter = ci + 1;
         }

      }
   }

   /**
    * 给阅读区视图（WebView / 分页 TextView）补发一个 ACTION_CANCEL。
    * OnTouchListener 返回 true 时 View.dispatchTouchEvent 就不会再调它的 onTouchEvent，
    * 下游收得到 DOWN 却永远收不到 UP，长按定时器不会被取消 —— 必须显式复位手势状态机。
    * 通用规律：监听器在一次手势中途从「放行」改成「消费」，就得给下游补 CANCEL。
    */
   private void cancelChildTouch(View v, android.view.MotionEvent src) {
      if (v != null && src != null) {
         android.view.MotionEvent cancel = android.view.MotionEvent.obtain(src);
         cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);

         try {
            v.onTouchEvent(cancel);
         } catch (Throwable var5) {
         } finally {
            cancel.recycle();
         }

         // 自绘选字后系统放大镜/拖选加速器已不存在，无需再给分页 TextView 补合成 UP

      }
   }

   /**
    * 对内容区父链「禁止/恢复拦截」本次手势。
    * 用途：顶/底栏可见时，横滑必须只收栏、不翻页 —— 而翻页是 ViewPager2 内部的 RecyclerView
    * 在 MOVE 超过 touchSlop 时调 onInterceptTouchEvent 抢走手势实现的（子 View 拿不到拦截权）。
    * requestDisallowInterceptTouchEvent 会沿父链上传，使 ViewGroup.dispatchTouchEvent 跳过 onInterceptTouchEvent，
    * 于是本次手势谁都抢不走；DOWN 时框架会自行清掉该标志，所以只需在收尾（UP/CANCEL）配对恢复。
    */
   private void setDisallowIntercept(View v, boolean disallow) {
      if (this.gestureDisallowedIntercept == disallow) {
         return;
      }

      this.gestureDisallowedIntercept = disallow;
      android.view.ViewParent p = v != null ? v.getParent() : null;
      if (p != null) {
         p.requestDisallowInterceptTouchEvent(disallow);
      }
   }

   /**
    * 顶/底栏显隐（与漫画阅读页 activity_reader.xml 的做法一致）：
    * 顶/底栏是根 FrameLayout 的覆盖层，这里只做 translationY 滑入滑出，**从不改内容区尺寸**，
    * 所以显隐时内容区零重排、零抖动（WebView 不重新排版、分页 TextView 不重算）。
    * 注意不要 bringToFront()：XML 声明顺序已保证设置面板在最上层，改 z 序反而会盖住面板。
    */
   private void setBarsVisible(boolean visible) {
      if (this.barsVisible == visible) {
         return;
      }

      this.barsVisible = visible;
      // 栏收起时气泡必须一起收：拖进度条途中理论上不会收栏，这里是防残留兜底
      if (!visible) {
         this.hideProgBubble();
      }

      View top = this.topBar;
      View bottom = this.bottomBar;
      if (visible) {
         if (top != null) {
            top.setVisibility(View.VISIBLE);
            top.setTranslationY((float)(-this.viewHeight(top)));
            top.animate().translationY(0.0F).setDuration(240L)
                    .setInterpolator(new AccelerateDecelerateInterpolator()).start();
         }

         if (bottom != null) {
            bottom.setVisibility(View.VISIBLE);
            bottom.setTranslationY((float)this.viewHeight(bottom));
            bottom.animate().translationY(0.0F).setDuration(240L)
                    .setInterpolator(new AccelerateDecelerateInterpolator()).start();
         }
      } else {
         if (top != null) {
            top.animate().translationY((float)(-this.viewHeight(top))).setDuration(200L)
                    .setInterpolator(new AccelerateDecelerateInterpolator())
                    .withEndAction(() -> {
                       if (!EbookReaderActivity.this.barsVisible) {
                          top.setVisibility(View.GONE);
                       }
                    }).start();
         }

         if (bottom != null) {
            bottom.animate().translationY((float)this.viewHeight(bottom)).setDuration(200L)
                    .setInterpolator(new AccelerateDecelerateInterpolator())
                    .withEndAction(() -> {
                       if (!EbookReaderActivity.this.barsVisible) {
                          bottom.setVisibility(View.GONE);
                       }
                    }).start();
         }
      }
   }

   /**
    * 取视图高度，用于滑入/滑出的起始偏移。
    * 栏默认是 GONE，此时 getHeight() 返回 0，先按布局参数兜底（?attr/actionBarSize 已解析成 px），
    * 再退到手动测量（底部栏是 wrap_content，只能实测）。
    */
   private int viewHeight(View v) {
      if (v == null) {
         return 0;
      }

      int h = v.getHeight();
      if (h > 0) {
         return h;
      }

      ViewGroup.LayoutParams lp = v.getLayoutParams();
      if (lp != null && lp.height > 0) {
         return lp.height;
      }

      int w = v.getWidth() > 0 ? v.getWidth() : this.getResources().getDisplayMetrics().widthPixels;
      v.measure(MeasureSpec.makeMeasureSpec(w, 1073741824), MeasureSpec.makeMeasureSpec(0, 0));
      return v.getMeasuredHeight();
   }

   /**
    * 九宫格中间格判定：内容区按 3×3 划分，正中间那一格用于唤出顶/底栏，其余八格保持原有翻页行为。
    * 用触发视图自身的宽高做相对坐标 —— WebView / ViewPager2 / 分页 TextView 都铺满内容区，故与内容区坐标等价。
    */
   private boolean isTapInCenterZone(View v, float x, float y) {
      if (v == null) {
         return false;
      }

      int w = v.getWidth();
      int h = v.getHeight();
      if (w <= 0 || h <= 0) {
         return false;
      }

      return x >= (float)w / 3.0F && x < (float)w * 2.0F / 3.0F
              && y >= (float)h / 3.0F && y < (float)h * 2.0F / 3.0F;
   }

   /**
    * 清掉某个 TextView 上我们自绘的选区（分页模式 BackgroundColorSpan 高亮）。
    * 系统选字那套（Selection + Editor 放大镜）已整体弃用，这里只按引用摘 span，
    * 正的当前页时连浮动工具栏/手柄/放大镜一起收。
    * @return 调用前该页是否真有选区。
    */
   private boolean clearTextSelection(View v) {
      if (v instanceof TextView && v == this.pageSelTv) {
         this.clearPageSelection((TextView)v);
         return true;
      }

      return false;
   }

   /**
    * 清掉分页模式的自绘选区。
    * 自绘选字全局只可能有一份（pageSelTv），系统选区已弃用；
    * 翻页 / 切模式 / 轻点撤选 / 页面回收都走这里，浮动 UI 一起收。
    */
   private void clearAllPageSelections() {
      if (this.pageSelTv != null) {
         this.clearPageSelection(this.pageSelTv);
      }

   }

   /** 分页模式：该 TextView 上是否挂着我们的自绘选区。 */
   private boolean hasTextSelection(View v) {
      return v != null && v == this.pageSelTv
            && this.pageSelStart >= 0 && this.pageSelEnd > this.pageSelStart;
   }

   /**
    * 分页模式：把触摸坐标换算成 TextView 内的文字 offset（行钳制 + 行内水平插值）。
    * 视图未排版完时返回 -1。
    */
   private int offsetForPoint(TextView tv, float x, float y) {
      Layout layout = tv.getLayout();
      if (layout == null) {
         return -1;
      } else {
         int py = (int)(y - (float)tv.getTotalPaddingTop());
         int line = layout.getLineForVertical(py);
         if (line < 0) {
            line = 0;
         }

         if (line > layout.getLineCount() - 1) {
            line = layout.getLineCount() - 1;
         }

         int px = (int)(x - (float)tv.getTotalPaddingStart());
         return layout.getOffsetForHorizontal(line, (float)px);
      }
   }

   /**
    * 分页模式「滑动扩展选区」：以 selDownOffset（更近端）为固定锚，另一端延伸到当前
    * 手指位置 —— 从锚点单侧生长，符合阅读器选字直觉（向左滑从头扩、向右滑从尾扩）。
    * 「DOWN 时已有选区」与「长按刚落成」两种入口共用。
    */
   private void applyDragSelection(TextView tv, int off) {
      if (tv == null || off < 0 || tv != this.pageSelTv) {
         return;
      }

      int anchor = this.selDownOffset >= 0 ? this.selDownOffset : this.pageSelStart;
      if (anchor < 0) {
         return;
      }

      this.setPageSelRange(tv, Math.min(anchor, off), Math.max(anchor, off));
   }

   /**
    * JS 坐标（CSS px）→ 内容区坐标（设备 px）的换算因子：shell 的 viewport 是
    * width=device-width,initial-scale=1 ⇒ 1 CSS px = 1 dp，而布局坐标（leftMargin）
    * 是设备 px，必须乘页面缩放；getScale() 正是「CSS px → 设备 px」的页面缩放因子
    * （≈density），与 scrollViewportCss() 同一套约定。取不到时退 density。
    */
   private float webSelScale() {
      if (this.webView != null) {
         try {
            float s = this.webView.getScale();
            if (s > 0.0F) {
               return s;
            }
         } catch (Throwable ignore) {
         }
      }

      return this.getResources().getDisplayMetrics().density;
   }

   /**
    * 解析看门狗 JS 回传的八值（整体矩形 + 首行左/底 + 末行右/底）；空串/坏值返回 null。
    * evaluateJavascript 的字符串结果是 JSON 编码的，外层带引号，先剥掉。
    */
   private int[] parseSelRect(String v) {
      if (v == null) {
         return null;
      }

      String t = v.trim();
      if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
         t = t.substring(1, t.length() - 1);
      }

      if (t.isEmpty() || "null".equals(t) || "false".equals(t)) {
         return null;
      }

      String[] p = t.split(",");
      if (p.length != 8) {
         return null;
      }

      try {
         int[] r = new int[8];
         for (int k = 0; k < 8; ++k) {
            float f = Float.parseFloat(p[k].trim());
            if (Float.isNaN(f) || Float.isInfinite(f)) {
               return null;
            }

            r[k] = (int)f;
         }

         return r;
      } catch (NumberFormatException e) {
         return null;
      }
   }

   /** 撤掉分页长按检测（越界滑动 / 抬手 / 取消 / 暂停都走这里）。 */
   private void cancelPageLongPress() {
      if (this.uiHandler != null) {
         this.uiHandler.removeCallbacks(this.pageLongPress);
      }

      this.pageLongPressTv = null;
   }

   /** 分页长按到点：把落点所在「段」（前后到换行符止）整段选中。 */
   private void onPageLongPress(TextView tv, float x, float y) {
      if (tv == null || tv.getLayout() == null) {
         return;
      }

      int off = this.offsetForPoint(tv, x, y);
      if (off < 0) {
         return;
      }

      int[] rg = this.paragraphRange(tv.getText(), off);
      if (rg == null || rg[1] <= rg[0]) {
         return;
      }

      this.selDownOffset = off;
      this.setPageSelRange(tv, rg[0], rg[1]);
      this.pageLongPressFired = true;
      tv.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
   }

   /**
    * 段落范围：从 off 向前后各扩到最近的换行符（与滚动模式 SEL_JS 选「段」同语义），
    * 再剥掉首尾空白。整段全是空白（缩进 / 空行）时返回 null —— 没有可选的文字。
    */
   private int[] paragraphRange(CharSequence cs, int off) {
      if (cs == null || off < 0 || off > cs.length()) {
         return null;
      }

      int s = off;
      int e = off;
      while (s > 0 && cs.charAt(s - 1) != '\n' && cs.charAt(s - 1) != '\r') {
         --s;
      }

      while (e < cs.length() && cs.charAt(e) != '\n' && cs.charAt(e) != '\r') {
         ++e;
      }

      while (s < e && Character.isWhitespace(cs.charAt(s))) {
         ++s;
      }

      while (e > s && Character.isWhitespace(cs.charAt(e - 1))) {
         --e;
      }

      if (e <= s) {
         return null;
      }

      return new int[]{s, e};
   }

   /** 分页自绘选区文本（工具栏「复制文字 / 添加书签」用）。 */
   private String pageSelText() {
      if (this.pageSelTv == null || this.pageSelStart < 0 || this.pageSelEnd <= this.pageSelStart) {
         return "";
      }

      CharSequence cs = this.pageSelTv.getText();
      if (cs == null) {
         return "";
      }

      return cs.subSequence(this.pageSelStart, Math.min(this.pageSelEnd, cs.length())).toString();
   }

   /**
    * 分页自绘选字：给 [s,e) 盖上高亮 span 并刷新浮动 UI。
    * span 对象全局只一个（pageSelSpan）—— 撤选区时按引用摘除，绝不会误伤页面自身的
    * LeadingMarginSpan / 章节头 span。换页选字先摘旧页的 span（不走 clearPageSelection，
    * 免得浮动 UI 闪一下）。
    */
   private void setPageSelRange(TextView tv, int s, int e) {
      CharSequence cs = tv != null ? tv.getText() : null;
      if (!(cs instanceof Spannable)) {
         if (tv == null || cs == null) {
            return;
         }

         // 兜底自愈：以 SPANNABLE 缓冲重设再取（NORMAL 会把 Spannable 降级成
         // SpannedString，详见 onBindViewHolder 处注释），保证 span 挂得上。
         tv.setText(cs, android.widget.TextView.BufferType.SPANNABLE);
         cs = tv.getText();
         if (!(cs instanceof Spannable)) {
            return;
         }
      }

      int len = cs.length();
      s = Math.max(0, Math.min(s, len));
      e = Math.max(0, Math.min(e, len));
      if (e <= s) {
         this.clearPageSelection(tv);
         return;
      }

      if (this.pageSelTv != null && this.pageSelTv != tv && this.pageSelSpan != null) {
         CharSequence old = this.pageSelTv.getText();
         if (old instanceof Spannable) {
            ((Spannable)old).removeSpan(this.pageSelSpan);
         }
      }

      Spannable sp = (Spannable)cs;
      if (this.pageSelSpan != null) {
         sp.removeSpan(this.pageSelSpan);
      }

      if (this.pageSelSpan == null) {
         this.pageSelSpan = new BackgroundColorSpan(0x592196F3);
      }

      sp.setSpan(this.pageSelSpan, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      this.pageSelTv = tv;
      this.pageSelStart = s;
      this.pageSelEnd = e;
      this.showPageSelUi(-1);
   }

   /** 撤掉某个 TextView 上的自绘选区；正是当前页时连浮动 UI 一起收。 */
   private void clearPageSelection(TextView tv) {
      if (tv == null) {
         return;
      }

      boolean current = tv == this.pageSelTv;
      CharSequence cs = tv.getText();
      if (this.pageSelSpan != null && cs instanceof Spannable) {
         ((Spannable)cs).removeSpan(this.pageSelSpan);
      }

      if (current) {
         this.pageSelTv = null;
         this.pageSelStart = -1;
         this.pageSelEnd = -1;
         this.webSelActive = false;
         this.hideWebSelUi();
      }

   }

   /**
    * 按当前自绘选区重摆浮动 UI（工具栏 / 手柄 / 放大镜），坐标全部换算成内容区设备 px：
    * TextView 本地坐标 → 屏幕（getLocationOnScreen）→ 内容区（差 contentView 位置）。
    * 与滚动模式共用 showWebSelUi，只是不乘页面缩放（分页 TextView 本就是设备 px）。
    */
   private void showPageSelUi(int which) {
      TextView tv = this.pageSelTv;
      if (tv == null || tv.getLayout() == null || this.pageSelStart < 0
            || this.pageSelEnd <= this.pageSelStart || !(this.contentView instanceof ViewGroup)) {
         return;
      }

      Layout ly = tv.getLayout();
      int sl = ly.getLineForOffset(this.pageSelStart);
      int el = ly.getLineForOffset(this.pageSelEnd);
      if (sl < 0 || el < 0) {
         return;
      }

      int[] locTv = new int[2];
      int[] locBox = new int[2];
      tv.getLocationOnScreen(locTv);
      this.contentView.getLocationOnScreen(locBox);
      int dx = locTv[0] - locBox[0];
      int dy = locTv[1] - locBox[1];
      float hx0 = ly.getPrimaryHorizontal(this.pageSelStart);
      float hx1 = ly.getPrimaryHorizontal(this.pageSelEnd);
      if (Float.isNaN(hx0) || Float.isInfinite(hx0)) {
         hx0 = 0.0F;
      }

      if (Float.isNaN(hx1) || Float.isInfinite(hx1)) {
         hx1 = 0.0F;
      }

      int startX = (int)((float)dx + (float)tv.getTotalPaddingStart() + hx0 - (float)tv.getScrollX());
      int endX = (int)((float)dx + (float)tv.getTotalPaddingStart() + hx1 - (float)tv.getScrollX());
      int startTop = (int)((float)dy + (float)tv.getTotalPaddingTop() + (float)ly.getLineTop(sl) - (float)tv.getScrollY());
      int startBottom = (int)((float)dy + (float)tv.getTotalPaddingTop() + (float)ly.getLineBottom(sl) - (float)tv.getScrollY());
      int endBottom = (int)((float)dy + (float)tv.getTotalPaddingTop() + (float)ly.getLineBottom(el) - (float)tv.getScrollY());
      // 放大镜跟手：拖哪端照哪端
      int mx = which == 0 ? startX : endX;
      int my = which == 0 ? startBottom : endBottom;
      String[] ctx = this.pageSelCtx(which);
      this.showWebSelUi(this.pageSelText(), mx, my, startX, startTop, endX, endBottom,
            ctx[0], ctx[1], ctx[2], startX, startBottom, endX, endBottom, which);
   }

   /** 放大镜上下文（before/bound/after）：与滚动模式 SEL_JS 的 ctxOf 同规则，取边界字附近 8 字。 */
   private String[] pageSelCtx(int which) {
      if (this.pageSelTv == null) {
         return new String[]{"", "", ""};
      }

      CharSequence cs = this.pageSelTv.getText();
      if (cs == null) {
         return new String[]{"", "", ""};
      }

      int at = which == 0 ? this.pageSelStart : this.pageSelEnd;
      if (at < 0) {
         at = 0;
      }

      int b = at > 8 ? at - 8 : 0;
      String before = cs.subSequence(b, at > 0 ? at - 1 : 0).toString();
      String bound = at > 0 && at <= cs.length() ? String.valueOf(cs.charAt(at - 1)) : " ";
      String after = cs.subSequence(Math.min(cs.length(), at), Math.min(cs.length(), at + 8)).toString();
      return new String[]{before, bound, after};
   }

   /**
    * 分页模式拖边界手柄：手指（设备 px）→ TextView 本地坐标 → 文字 offset →
    * 改 span 区间 → 重摆 UI 并亮放大镜。与滚动模式喂 JS 的那套完全平行。
    */
   private void selHandleDragPage(int which, MotionEvent event) {
      TextView tv = this.pageSelTv;
      if (tv == null || tv.getLayout() == null || !(this.contentView instanceof ViewGroup)) {
         return;
      }

      int[] locTv = new int[2];
      tv.getLocationOnScreen(locTv);
      float lx = event.getRawX() - (float)locTv[0] + (float)tv.getScrollX();
      float ly = event.getRawY() - (float)locTv[1] + (float)tv.getScrollY();
      int off = this.offsetForPoint(tv, lx, ly);
      if (off < 0) {
         return;
      }

      int s = which == 0 ? off : this.pageSelStart;
      int e = which == 0 ? this.pageSelEnd : off;
      if (s < 0 || e < 0) {
         return;
      }

      if (s > e) {
         int t = s;
         s = e;
         e = t;
      }

      this.setPageSelRange(tv, s, e);
      this.showPageSelUi(which);
   }

   /** 分页选区「复制文字」：写系统剪贴板后撤选区。 */
   private void copyPageSelection() {
      String t = this.pageSelText();
      if (!t.isEmpty()) {
         ClipboardManager cm = (ClipboardManager)this.getSystemService(Context.CLIPBOARD_SERVICE);
         if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("txt", t));
         }

         if (VERSION.SDK_INT < 33) {
            // Android 13 起系统剪贴板自带「已复制」浮层，低版本才自己提示
            FileUtils.makeText(this, "已复制");
         }
      }

      this.clearPageSelection(this.pageSelTv);
   }

   /** 分页选区「添加书签」：书签 offset = 页起始 + 选区内偏移（页起点存的就是全文 offset）。 */
   private void addBookmarkFromPageSelection() {
      if (this.pageSelTv == null || this.pageSelStart < 0 || this.pageSelEnd <= this.pageSelStart) {
         return;
      }

      String sel = this.pageSelText().trim();
      if (sel.isEmpty()) {
         return;
      }

      int page = this.pager != null ? this.pager.getCurrentItem() : -1;
      if (page < 0 || this.pageStartChars == null || page >= this.pageStartChars.size()) {
         return;
      }

      long off = (long)(Integer)this.pageStartChars.get(page) + (long)this.pageSelStart;
      this.addBookmarkAt(off, sel);
   }

   /**
    * 滚动模式选字的浮动 UI：工具栏（复制文字 / 添加书签）+ 左右边界手柄 + 放大镜。
    * 为什么放在 Java 侧而不是 HTML 里：HTML 绝对定位浮层在 Chromium 合成/滚动态下不可靠
    * （实测出现过工具栏不显示），且翻页、切模式、窗口重建时的撤除都由 Java 统一收口。
    * 放大镜只在「拖动边界」时出现（JS 通知的 which>=0）；长按刚落定 / 抬手后一律不显示。
    */
   private LinearLayout webSelBar;
   private TextView webSelBarCopy;
   private TextView webSelBarBook;
   private TextView webSelMag;
   /** 选区左右边界的手柄：比圆大一圈的触摸区，圆由 SelHandleDrawable 画在底边内侧。 */
   private View webSelHandleL;
   private View webSelHandleR;
   /** 手柄圆的半径（px），layoutSelHandle 摆圆心要用。 */
   private int selHandleRadiusPx;
   /** 当前 WebView 选区文本（工具栏「复制文字 / 添加书签」用；JS 每次选区变化时刷新）。 */
   private String webSelText;
   /**
    * 选字浮动 UI 看门狗（仅滚动模式）：JS 侧任何「不通知 Java」的清选区路径（原生清除 /
    * 页面重载等）由它兜底 —— 每 400ms 问一次 DOM 选区，没了就连工具栏/放大镜/手柄一起收，
    * 保证「取消选中后不许有任何残留」；选区还在时按 DOM 实况**重摆** UI，
    * 治「选区变了但 notifySel 没到 Java」造成的手柄/工具栏位置过期。
    * 分页模式是自绘 span、位置由 setPageSelRange 同步重摆，没有 DOM 可核，直接不启动。
    */
   private final Runnable selWatchdog = new Runnable() {
      public void run() {
         if (EbookReaderActivity.this.settings.pageMode != 0) {
            return;
         }

         if (!EbookReaderActivity.this.webSelActive || EbookReaderActivity.this.webView == null
               || EbookReaderActivity.this.uiHandler == null) {
            return;
         }

         EbookReaderActivity.this.webView.evaluateJavascript(
               "(function(){var s=window.getSelection();if(!s||!s.rangeCount||!s.toString())return '';"
                     + "var rr=s.getRangeAt(0);var rects=rr.getClientRects();if(!rects||!rects.length)return '';"
                     + "var r0=rects[0],r1=rects[rects.length-1];var rect=rr.getBoundingClientRect();"
                     + "return [rect.left,rect.top,rect.right,rect.bottom,r0.left,r0.bottom,r1.right,r1.bottom].join(',');})()",
               (ValueCallback<String>)(v) -> EbookReaderActivity.this.runOnUiThread(() -> {
                  if (EbookReaderActivity.this.selHandleTouching) {
                     // 拖手柄中：位置/放大镜由 selHandleDrag 持续刷新，看门狗只顺延不插手
                     EbookReaderActivity.this.uiHandler.postDelayed(EbookReaderActivity.this.selWatchdog, 400L);
                     return;
                  }

                  int[] r = EbookReaderActivity.this.parseSelRect(v);
                  if (r == null) {
                     // Java 认为选区还在、DOM 却没了 ⇒ 有人背着我们清（合成 click / 原生选区 /
                     // MIUI 浮窗抢手势）。先给 JS 一次自愈：__selKeep 用 cur 恢复选区并重摆 UI，
                     // 下一轮再核；救不回来（节点已被窗口重建摘掉）才收摊。
                     if (EbookReaderActivity.this.webSelActive && !EbookReaderActivity.this.selKeepTried) {
                        EbookReaderActivity.this.selKeepTried = true;
                        if (EbookReaderActivity.this.webView != null) {
                           EbookReaderActivity.this.webView.evaluateJavascript(
                                 "window.__selKeep&&window.__selKeep()", (ValueCallback<String>)null);
                        }
                        EbookReaderActivity.this.uiHandler.postDelayed(EbookReaderActivity.this.selWatchdog, 400L);
                        return;
                     }
                     // DOM 选区没了：收全部浮动 UI 并停表（后续 showWebSelUi 会重新上路）
                     EbookReaderActivity.this.webSelActive = false;
                     EbookReaderActivity.this.hideWebSelUi();
                     return;
                  }

                  EbookReaderActivity.this.selKeepTried = false;

                  // 选区还在：按 DOM 实况重摆（which=-1 不亮放大镜）
                  EbookReaderActivity.this.showWebSelUi(EbookReaderActivity.this.webSelText,
                        0, 0, r[0], r[1], r[2], r[3], "", "", "", r[4], r[5], r[6], r[7], -1);
                  if (EbookReaderActivity.this.webSelActive && EbookReaderActivity.this.uiHandler != null) {
                     EbookReaderActivity.this.uiHandler.postDelayed(EbookReaderActivity.this.selWatchdog, 400L);
                  }
               }));
      }
   };

   private GradientDrawable roundRectDrawable(int color, int radius) {
      GradientDrawable gd = new GradientDrawable();
      gd.setColor(color);
      gd.setCornerRadius((float)radius);
      return gd;
   }

   /** 惰性创建浮动 UI（挂内容区 ebook_content 之上，代码创建不占布局文件）。 */
   private void ensureWebSelUi() {
      if (this.webSelBar != null || !(this.contentView instanceof FrameLayout)) {
         return;
      }

      float d = this.getResources().getDisplayMetrics().density;
      int pad = (int)(10.0F * d);
      FrameLayout box = (FrameLayout)this.contentView;
      this.webSelBar = new LinearLayout(this);
      this.webSelBar.setOrientation(LinearLayout.HORIZONTAL);
      // 夜间主题下面板近黑、轮廓发糊：描边取文字同色（白）1dp，黑底下才立得住
      GradientDrawable barBg = this.roundRectDrawable(0xF02B2B2B, (int)(6.0F * d));
      barBg.setStroke(Math.max(1, (int)(1.0F * d)), -1);
      this.webSelBar.setBackgroundDrawable(barBg);
      this.webSelBar.setElevation(8.0F * d);
      this.webSelBarCopy = new TextView(this);
      this.webSelBarCopy.setText("复制文字");
      this.webSelBarCopy.setTextColor(-1);
      this.webSelBarCopy.setTextSize(13.0F);
      this.webSelBarCopy.setPadding(pad, pad / 2, pad, pad / 2);
      this.webSelBarCopy.setOnClickListener((v) -> {
         if (this.settings.pageMode == 1) {
            this.copyPageSelection();
            return;
         }

         if (!TextUtils.isEmpty(this.webSelText)) {
            ClipboardManager cm = (ClipboardManager)this.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
               cm.setPrimaryClip(ClipData.newPlainText("txt", this.webSelText));
            }

            if (VERSION.SDK_INT < 33) {
               // Android 13 起系统剪贴板自带「已复制」浮层，低版本才自己提示
               FileUtils.makeText(this, "已复制");
            }
         }

         this.exitWebSelection();
      });
      this.webSelBarBook = new TextView(this);
      this.webSelBarBook.setText("添加书签");
      this.webSelBarBook.setTextColor(-1);
      this.webSelBarBook.setTextSize(13.0F);
      this.webSelBarBook.setPadding(pad, pad / 2, pad, pad / 2);
      this.webSelBarBook.setOnClickListener((v) -> {
         if (this.settings.pageMode == 1) {
            this.addBookmarkFromPageSelection();
         } else {
            this.addBookmarkFromSelection();
         }
      });
      this.webSelBar.addView(this.webSelBarCopy);
      View sep = new View(this);
      sep.setBackgroundColor(0x33FFFFFF);
      this.webSelBar.addView(sep, new LinearLayout.LayoutParams(1, (int)(20.0F * d)));
      this.webSelBar.addView(this.webSelBarBook);
      this.webSelBar.setVisibility(View.GONE);
      box.addView(this.webSelBar, new FrameLayout.LayoutParams(-2, -2));
      // 左右边界手柄（先于放大镜加入：放大镜要压在手柄上方）
      this.selHandleRadiusPx = (int)(10.0F * d);
      int hw = (int)(44.0F * d);
      int hh = (int)(50.0F * d);
      this.webSelHandleL = new View(this);
      this.webSelHandleL.setBackground(new SelHandleDrawable((float)this.selHandleRadiusPx, 0xFF2196F3));
      this.webSelHandleL.setVisibility(View.GONE);
      this.webSelHandleL.setOnTouchListener(this::onSelHandleTouch);
      box.addView(this.webSelHandleL, new FrameLayout.LayoutParams(hw, hh));
      this.webSelHandleR = new View(this);
      this.webSelHandleR.setBackground(new SelHandleDrawable((float)this.selHandleRadiusPx, 0xFF2196F3));
      this.webSelHandleR.setVisibility(View.GONE);
      this.webSelHandleR.setOnTouchListener(this::onSelHandleTouch);
      box.addView(this.webSelHandleR, new FrameLayout.LayoutParams(hw, hh));
      this.webSelMag = new TextView(this);
      this.webSelMag.setBackgroundDrawable(this.roundRectDrawable(0xFFFFFFFF, (int)(8.0F * d)));
      this.webSelMag.setElevation(8.0F * d);
      this.webSelMag.setTextColor(-16777216);
      this.webSelMag.setTextSize(20.0F);
      this.webSelMag.setMaxWidth((int)(240.0F * d));
      this.webSelMag.setSingleLine(true);
      this.webSelMag.setEllipsize(TextUtils.TruncateAt.END);
      int mp = (int)(8.0F * d);
      this.webSelMag.setPadding(mp * 2, mp, mp * 2, mp);
      this.webSelMag.setVisibility(View.GONE);
      box.addView(this.webSelMag, new FrameLayout.LayoutParams(-2, -2));
   }

   /**
    * 显示/刷新浮动 UI（JS 线程回调，已在 runOnUiThread 里）。
    * @param x,y 当前手指 viewport 坐标（放大镜跟随；滚动模式为 CSS px，方法内统一乘页面缩放）
    * @param left,top,right,bottom 选区整体矩形 viewport 坐标（工具栏摆放）
    * @param before,bound,after 放大镜上下文：边界字高亮
    * @param startLeft,startBottom 选区起点（首行左缘）；endRight,endBottom 终点（末行右缘）—— 摆左右手柄
    * @param which -1=长按刚落定/抬手刷新（不显示放大镜）；0/1=正在拖动左/右边界（显示放大镜）
    */
   private void showWebSelUi(String text, int x, int y, int left, int top, int right, int bottom,
                             String before, String bound, String after,
                             int startLeft, int startBottom, int endRight, int endBottom, int which) {
      this.ensureWebSelUi();
      if (this.webSelBar == null || this.webSelMag == null) {
         return;
      }

      this.webSelText = text;
      this.webSelActive = true;
      // 选区/浮动 UI 重新上路：看门狗的 __selKeep 自愈标记复位（新一轮核对从零开始）
      this.selKeepTried = false;
      // ★坐标换算：JS（getClientRects/getBoundingClientRect/clientX）送来的都是 CSS px，
      // shell 的 viewport 是 width=device-width,initial-scale=1 ⇒ 1 CSS px = 1 dp，
      // 而布局坐标（leftMargin）是设备 px —— 必须乘页面缩放（≈density）才是正确落点。
      // 分页模式自绘选字送来的本来就是设备 px，不乘。
      float sc = this.settings.pageMode == 1 ? 1.0F : this.webSelScale();
      x = (int)((float)x * sc);
      y = (int)((float)y * sc);
      left = (int)((float)left * sc);
      top = (int)((float)top * sc);
      right = (int)((float)right * sc);
      bottom = (int)((float)bottom * sc);
      startLeft = (int)((float)startLeft * sc);
      startBottom = (int)((float)startBottom * sc);
      endRight = (int)((float)endRight * sc);
      endBottom = (int)((float)endBottom * sc);
      float d = this.getResources().getDisplayMetrics().density;
      int bw = this.contentView.getWidth();
      int bh = this.contentView.getHeight();
      // 工具栏：选区正上方；贴顶则挪到选区下方
      this.webSelBar.setVisibility(View.VISIBLE);
      this.webSelBar.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                             View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
      int sw = this.webSelBar.getMeasuredWidth();
      int sh = this.webSelBar.getMeasuredHeight();
      int margin = (int)(8.0F * d);
      int bl = Math.max(margin, Math.min(left, bw - sw - margin));
      int bt = top - sh - margin;
      if (bt < 4) {
         bt = bottom + margin;
      }

      FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams)this.webSelBar.getLayoutParams();
      lp.leftMargin = bl;
      lp.topMargin = bt;
      lp.gravity = Gravity.TOP | Gravity.START;
      this.webSelBar.setLayoutParams(lp);
      // 左右边界手柄：明显的拖拽标志，圆心对准选区起/终点
      this.layoutSelHandle(this.webSelHandleL, startLeft, startBottom);
      this.layoutSelHandle(this.webSelHandleR, endRight, endBottom);
      this.webSelHandleL.setVisibility(View.VISIBLE);
      this.webSelHandleR.setVisibility(View.VISIBLE);
      // 看门狗上路：UI 可见期间持续核对 DOM 选区，防「不通知 Java」的清选区路径留下残留
      this.startSelWatchdog();
      // 放大镜：只在拖动边界时出现；长按刚落定 / 抬手后一律收起
      if (which < 0) {
         this.webSelMag.setVisibility(View.GONE);
         return;
      }

      SpannableStringBuilder sb = new SpannableStringBuilder();
      if (!TextUtils.isEmpty(before)) {
         int s0 = sb.length();
         sb.append(before);
         sb.setSpan(new ForegroundColorSpan(0xFF8A8A8A), s0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      }

      int b0 = sb.length();
      sb.append(TextUtils.isEmpty(bound) ? " " : bound);
      sb.setSpan(new BackgroundColorSpan(0xFF2196F3), b0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      sb.setSpan(new ForegroundColorSpan(0xFFFFFFFF), b0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      if (!TextUtils.isEmpty(after)) {
         int s1 = sb.length();
         sb.append(after);
         sb.setSpan(new ForegroundColorSpan(0xFF8A8A8A), s1, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      }

      this.webSelMag.setText(sb);
      this.webSelMag.setVisibility(View.VISIBLE);
      this.webSelMag.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                             View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
      int mw = this.webSelMag.getMeasuredWidth();
      int mh = this.webSelMag.getMeasuredHeight();
      int ml = Math.max(margin, Math.min(x - mw / 2, bw - mw - margin));
      int mt = y - (int)(88.0F * d);
      if (mt < 4) {
         mt = y + (int)(44.0F * d);
      }

      if (mt + mh > bh) {
         mt = Math.max(4, bh - mh - 4);
      }

      FrameLayout.LayoutParams lp2 = (FrameLayout.LayoutParams)this.webSelMag.getLayoutParams();
      lp2.leftMargin = ml;
      lp2.topMargin = mt;
      lp2.gravity = Gravity.TOP | Gravity.START;
      this.webSelMag.setLayoutParams(lp2);
   }

   /** 启动（重置）选字看门狗：浮动 UI 可见期间每 400ms 核对一次 DOM 选区是否还在。 */
   private void startSelWatchdog() {
      if (this.uiHandler == null || this.settings.pageMode != 0) {
         return;
      }

      this.uiHandler.removeCallbacks(this.selWatchdog);
      this.uiHandler.postDelayed(this.selWatchdog, 400L);
   }

   /** 选字浮动 UI（工具栏 / 放大镜 / 任一手柄）是否可见。 */
   private boolean isSelUiVisible() {
      return (this.webSelBar != null && this.webSelBar.getVisibility() == View.VISIBLE)
            || (this.webSelMag != null && this.webSelMag.getVisibility() == View.VISIBLE)
            || (this.webSelHandleL != null && this.webSelHandleL.getVisibility() == View.VISIBLE)
            || (this.webSelHandleR != null && this.webSelHandleR.getVisibility() == View.VISIBLE);
   }

   private void hideWebSelUi() {
      // 代际自增：丢弃在此之前排队的 showWebSelUi（取消后放大镜复活的竞态，见 selGen 注释）
      this.selGen++;
      if (this.uiHandler != null) {
         this.uiHandler.removeCallbacks(this.selWatchdog);
      }

      if (this.webSelBar != null) {
         this.webSelBar.setVisibility(View.GONE);
      }

      if (this.webSelMag != null) {
         this.webSelMag.setVisibility(View.GONE);
      }

      if (this.webSelHandleL != null) {
         this.webSelHandleL.setVisibility(View.GONE);
      }

      if (this.webSelHandleR != null) {
         this.webSelHandleR.setVisibility(View.GONE);
      }

   }

   /** 只收放大镜（拖动边界抬手时用）：选区、工具栏、手柄全部保留。 */
   private void hideWebSelMag() {
      if (this.webSelMag != null) {
         this.webSelMag.setVisibility(View.GONE);
      }

   }

   /**
    * 把边界手柄摆到 (cx, cy)（内容区坐标）：圆心对准边界点。
    * 手柄 View 比圆大一圈（触摸区），圆由 {@link SelHandleDrawable} 画在自身底边内侧
    * {@code r} 处，故 topMargin = cy - (height - r)。
    */
   private void layoutSelHandle(View h, int cx, int cy) {
      if (h == null) {
         return;
      }

      FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams)h.getLayoutParams();
      if (lp == null) {
         return;
      }

      lp.leftMargin = cx - lp.width / 2;
      lp.topMargin = cy - (lp.height - this.selHandleRadiusPx);
      lp.gravity = Gravity.TOP | Gravity.START;
      h.setLayoutParams(lp);
   }

   /**
    * 边界手柄的手势：DOWN / MOVE 把手指坐标喂给选字引擎移边界（滚动=JS，分页=span），
    * 并亮出放大镜；UP / CANCEL 只收放大镜，选区与工具栏保留。
    * 手柄是盖在阅读区上的独立 View，事件到不了 pageTouch，自然不会误翻页。
    */
   private boolean onSelHandleTouch(View v, MotionEvent event) {
      int which = v == this.webSelHandleL ? 0 : 1;
      switch (event.getActionMasked()) {
         case MotionEvent.ACTION_DOWN:
            this.selHandleTouching = true;
            this.selHandleDrag(which, event);
            return true;
         case MotionEvent.ACTION_MOVE:
            this.selHandleDrag(which, event);
            return true;
         case MotionEvent.ACTION_UP:
         case MotionEvent.ACTION_CANCEL:
            this.selHandleTouching = false;
            this.hideWebSelMag();
            return true;
         default:
            return false;
      }
   }

   private void selHandleDrag(int which, MotionEvent event) {
      if (this.settings.pageMode == 1) {
         this.selHandleDragPage(which, event);
         return;
      }

      if (this.webView == null || !(this.contentView instanceof ViewGroup)) {
         return;
      }

      int[] loc = new int[2];
      this.contentView.getLocationOnScreen(loc);
      // 手指是设备 px，JS 的 caretRangeFromPoint 要 CSS px —— 除掉页面缩放再喂
      float sc = this.webSelScale();
      int x = (int)((event.getRawX() - (float)loc[0]) / sc);
      int y = (int)((event.getRawY() - (float)loc[1]) / sc);
      this.webView.evaluateJavascript(
            "if(window.__selMoveBound)window.__selMoveBound(" + x + "," + y + "," + which + ")",
            (ValueCallback<String>)null);
   }

   private void addBookmarkFromSelection() {
      if (this.content == null || TextUtils.isEmpty(this.webSelText) || this.webView == null) {
         return;
      }

      final String sel = this.webSelText.trim();
      this.webView.evaluateJavascript("window.__selOff?window.__selOff():''", (ValueCallback<String>)(value) -> {
         long off = this.decodeWindowOffset(value);
         if (off < 0L) {
            off = this.readingOffset();
         }

         this.addBookmarkAt(off, sel);
      });
   }

   /**
    * 书签落地：位置取 off（拿不到精确 offset 时调用方传阅读位置兜底），书名就是选中文字。
    * 滚动 / 分页两种选字来源共用。
    */
   private void addBookmarkAt(long off, String sel) {
      if (off < 0L || TextUtils.isEmpty(sel)) {
         return;
      }

      EbookBookmark bm = new EbookBookmark();
      bm.name = sel.length() > 60 ? sel.substring(0, 60) + "…" : sel;
      bm.charOffset = off;
      bm.chapterTitle = this.currentChapterTitle(off);
      bm.note = "";
      bm.time = System.currentTimeMillis();
      this.bookmarks.add(0, bm);
      this.saveBookmarks();
      FileUtils.makeText(this, "已添加书签");
      this.exitWebSelection();
   }

   /**
    * 选区边界手柄的图形：带白描边的圆，圆心画在自身底边内侧 {@code r} 处
    * （配合 {@link #layoutSelHandle} 把圆心对准选区边界点）；View 比圆大一圈当触摸区。
    */
   private static final class SelHandleDrawable extends Drawable {
      private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
      private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
      private final float r;

      SelHandleDrawable(float r, int color) {
         this.r = r;
         this.fill.setColor(color);
         this.fill.setStyle(Paint.Style.FILL);
         this.stroke.setColor(0xFFFFFFFF);
         this.stroke.setStyle(Paint.Style.STROKE);
         this.stroke.setStrokeWidth(Math.max(2.0F, r * 0.2F));
      }

      public void draw(Canvas canvas) {
         Rect b = this.getBounds();
         float cx = b.exactCenterX();
         float cy = (float)b.bottom - this.r;
         canvas.drawCircle(cx, cy, this.r, this.fill);
         canvas.drawCircle(cx, cy, this.r - this.stroke.getStrokeWidth() / 2.0F, this.stroke);
      }

      public void setAlpha(int alpha) {
         this.fill.setAlpha(alpha);
         this.stroke.setAlpha(alpha);
      }

      public void setColorFilter(ColorFilter cf) {
         this.fill.setColorFilter(cf);
         this.stroke.setColorFilter(cf);
      }

      public int getOpacity() {
         return PixelFormat.TRANSLUCENT;
      }
   }

   /** 撤销选字（Java 主动）：撤浮动 UI、清标志、清选区。分页走自绘 span，滚动通知 JS。 */
   private void exitWebSelection() {
      this.webSelActive = false;
      this.hideWebSelUi();
      this.pageLongPressFired = false;
      if (this.settings.pageMode == 1) {
         this.clearPageSelection(this.pageSelTv);
         return;
      }

      if (this.webView != null) {
         this.webView.evaluateJavascript("__selExit()", (ValueCallback<String>)null);
      }

   }

   /** 滚动模式 WebView 选字脚本的 Java 侧出口（JS 线程回调，UI 操作必须 runOnUiThread）。 */
   private final class SelJs {
      private SelJs() {
      }

      @JavascriptInterface
      public void onSelection(final String selText, final int x, final int y, final int left, final int top,
                              final int right, final int bottom, final String before,
                              final String bound, final String after, final int startLeft,
                              final int startBottom, final int endRight, final int endBottom, final int which) {
         // ★标志在桥线程同步落：JS 选区已建立，Java 的手势逻辑必须马上知道。
         // 400ms 定时器到点与 runOnUiThread 投递之间有个空档，这期间一次快速「滑动+抬手」
         // 会被 pageTouch 判成翻页 ——「滑动选字有时变成翻页」的 race 就是这么来的。
         EbookReaderActivity.this.webSelActive = true;
         final int gen = EbookReaderActivity.this.selGen;
         EbookReaderActivity.this.runOnUiThread(() -> {
            // 代际校验：这期间若发生过回撤（hideWebSelUi 自增 selGen），这次 show 已过期，丢弃
            if (gen != EbookReaderActivity.this.selGen || !EbookReaderActivity.this.webSelActive) {
               return;
            }

            EbookReaderActivity.this.showWebSelUi(
                  selText, x, y, left, top, right, bottom, before, bound, after,
                  startLeft, startBottom, endRight, endBottom, which);
         });
      }

      @JavascriptInterface
      public void onSelExit() {
         EbookReaderActivity.this.runOnUiThread(() -> {
            // 本就无选区、浮动 UI 也未显示（首屏窗口化渲染的 __selReset / 无选区新手势兜底）：
            // 静默返回，别做无谓的界面操作
            if (!EbookReaderActivity.this.webSelActive && !EbookReaderActivity.this.isSelUiVisible()) {
               return;
            }

            EbookReaderActivity.this.webSelActive = false;
            EbookReaderActivity.this.hideWebSelUi();
         });
      }
   }

   /**
    * 滚动模式的「先清 WebView 选区、再翻页」。
    * <p>evaluateJavascript 是异步的，顺序写两行只保证发起顺序、不保证生效顺序 —— 高亮会拖着滚过去一帧。
    * 把翻页放进回调里才是真的先后。回调万一没回来（页面正在重载等），80ms 后兜底执行，
    * 绝不能把用户这一下点击吞掉；one-shot 标志保证只翻一次。
    * <p>不做「可能有选区才发 JS」的预判：双击选词那条路径按压时长一直 &lt; 400ms，
    * 任何基于时长的标志都会漏掉它；而无选区时 removeAllRanges 本就是空操作。
    */
   private void clearWebSelectionThenTap(int dir) {
      if (this.webView == null) {
         this.doTapTurn(dir);
      } else {
         final boolean[] done = new boolean[]{false};
         final Runnable turn = () -> {
            if (!done[0]) {
               done[0] = true;
               this.doTapTurn(dir);
            }
         };
         this.webView.evaluateJavascript(
                 "if(window.getSelection){window.getSelection().removeAllRanges();}if(window.__selReset){window.__selReset();}",
                 (ValueCallback<String>)(value) -> turn.run());
         this.webView.postDelayed(turn, 80L);
      }
   }

   private void doTapTurn(int dir) {
      if (this.settings.pageMode == 1) {
         this.turnPage(dir);
      } else {
         this.scrollByPage(dir);
      }

   }

   private void scrollByPage(int dir) {
      // 翻页即撤销选字：选区/工具栏/放大镜不残留到下一页
      this.exitWebSelection();
      if (this.webView != null) {
         if (PERF_LOG) Log.d("EbookPerf", "PAGE dir=" + dir + " win=[" + this.winStart + "," + this.winEnd + "]/" + this.chunkCount + " off=" + this.currentCharOffset + "/" + this.totalChars);
         if (dir > 0) {
            this.webView.pageDown(false);
         } else {
            this.webView.pageUp(false);
         }

      }
   }

   private void turnPage(int delta) {
      if (this.pager != null && this.pageStartChars != null && !this.pageStartChars.isEmpty()) {
         int target = this.pager.getCurrentItem() + delta;
         if (target >= 0 && target <= this.pageStartChars.size() - 1) {
            this.pager.setCurrentItem(target, true);
         }
      }
   }

   private void updateChapterButtons() {
      if (this.prevChapterBtn != null && this.nextChapterBtn != null) {
         if (this.content != null && !this.content.chapters.isEmpty()) {
            int ci = this.navChapterIndex();
            this.prevChapterBtn.setEnabled(ci > 0);
            this.nextChapterBtn.setEnabled(ci < this.content.chapters.size() - 1);
         } else {
            this.prevChapterBtn.setEnabled(false);
            this.nextChapterBtn.setEnabled(false);
         }
      }
   }

   private void openToc() {
      if (this.content != null) {
         View dv = this.getLayoutInflater().inflate(R.layout.ebook_dialog_toc, (ViewGroup)null);
         EditText filter = (EditText)dv.findViewById(R.id.ebook_dialog_filter);
         final ListView list = (ListView)dv.findViewById(R.id.ebook_dialog_list);
         final EbookTocScrollbar scroll = (EbookTocScrollbar)dv.findViewById(R.id.ebook_toc_scroll);
         final TextView bubble = (TextView)dv.findViewById(R.id.ebook_toc_bubble);
         FrameLayout scrollBox = (FrameLayout)dv.findViewById(R.id.ebook_toc_scroll_container);
         boolean dark = this.isReaderDark();
         List<String> titles = new ArrayList();
         List<Integer> idx = new ArrayList();
         List<TxtParser.Chapter> chapters = this.content.chapters;
         int size = this.content.chapters.size();
         if (PERF_LOG) Log.i("EbookReaderActivity", "获取目录: " + size + "章");

         for(int i = 0; i < size; ++i) {
            titles.add(((TxtParser.Chapter)chapters.get(i)).title);
            idx.add(i);
         }

         int curIdx = this.navChapterIndex();
         int listH = (int)((double)this.getResources().getDisplayMetrics().heightPixels * (double)0.5F);
         int sbW = (int)(28.0F * this.getResources().getDisplayMetrics().density);
         LinearLayout listParent = (LinearLayout)list.getParent();
         listParent.setLayoutParams(new LinearLayout.LayoutParams(0, listH, 1.0F));
         list.setLayoutParams(new LinearLayout.LayoutParams(-1, listH));
         scrollBox.setLayoutParams(new LinearLayout.LayoutParams(sbW, listH));
         scroll.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
         scroll.applyTheme(dark);
         final TocAdapter adapter = new TocAdapter(this, titles, curIdx);
         list.setAdapter(adapter);
         filter.setTextColor(this.panelFg());
         filter.setHintTextColor(this.panelFgSub());
         filter.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
               adapter.getFilter().filter(s);
            }

            public void afterTextChanged(Editable s) {
            }
         });
         AlertDialog d = GlassDialogs.show(this, dark, this.getString(R.string.ebook_toc), dv, (String)null, (GlassDialogs.Action)null, this.getString(17039360), (GlassDialogs.Action)null);
         // 与书签 / 搜索 / 阅读时间同一套淡绿弹层（含气泡与「自定义规则」入口）
         this.themeEbookDialog(d);
         this.applyTocDialogTheme(dv);
         final TextView ruleBtn = (TextView)dv.findViewById(R.id.ebook_toc_rule_btn);
         final TextView ruleState = (TextView)dv.findViewById(R.id.ebook_toc_rule_state);
         ruleState.setText(TocRuleStore.load(this, this.bookPath) != null
               || TocRuleStore.loadExclude(this, this.bookPath) != null
               ? this.getString(R.string.ebook_toc_rule_state_custom)
               : this.getString(R.string.ebook_toc_rule_state_default));
         ruleBtn.setOnClickListener((v) -> {
            d.dismiss();
            this.showTocRuleDialog();
         });
         adapter.setItemClickListener((position) -> {
            String item = adapter.getItem(position);
            int real = (Integer)idx.get(titles.indexOf(item));
            this.jumpToChapter(real);
            d.dismiss();
         });
         adapter.notifyDataSetChanged();
         scroll.setOnProgressListener(new EbookTocScrollbar.OnProgressListener() {
            public void onProgress(int p, boolean fromUser) {
               if (fromUser && adapter.getCount() != 0) {
                  int target = Math.round((float)p / 100.0F * (float)(adapter.getCount() - 1));
                  list.setSelection(target);
                  bubble.setText(target + 1 + " / " + adapter.getCount());
                  bubble.setVisibility(0);
               }
            }

            public void onRelease() {
               bubble.setVisibility(8);
            }
         });
         list.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view, int scrollState) {
            }

            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
               if (adapter.getCount() > 1) {
                  int p = Math.round((float)firstVisibleItem * 100.0F / (float)(adapter.getCount() - 1));
                  scroll.setProgress(p);
               }
            }
         });
         if (titles.size() > 1) {
            scroll.setProgress((int)((float)curIdx * 100.0F / (float)(titles.size() - 1)));
         }

         list.post(() -> list.setSelection(curIdx));
      }
   }

   /**
    * 自定义目录规则弹窗：用户每行输入一条章节标题（不带任何正则），
    * {@link TocRuleInfer} 据此推断出章节识别正则，并用当前全文实时预览匹配结果；
    * 「应用」落库并重新切章，「恢复默认」回到 TxtParser 内置规则。
    *
    * <p>★排除规则（勾选式，不用输入）：自定义正向规则常把正文里「1932年…」这种
    * 年月日开头的行误判成章节。点「排除规则」区的按钮弹出与「选择候选标题行」同构的
    * 勾选弹窗，列表是当前规则实时生成的<b>目录</b>（目录 b），按行首形态分组，用户
    * 直接勾选其中不要的条目 —— 勾 1 条 = 精确排除该行；勾 2 条以上同格式 =
    * {@link TocRuleInfer#inferExclusion} 推断行首格式、整类一并排除（勾 2~3 条样例
    * 就能排掉上千条同类误匹配）。弹窗内可「清空勾选」；确定时可以不选（= 不排除，
    * 只应用自定义规则），取消则还原打开时的勾选。再次打开弹窗按已存规则回显，且
    * 提供的选项始终是完整目录（不是排除后的），避免级联丢失。</p>
    */
   private void showTocRuleDialog() {
      if (this.content == null || this.content.fullText == null) {
         FileUtils.makeText(this, "书籍尚未加载完成，请稍候");
         return;
      }

      final boolean dark = this.isReaderDark();
      View dv = this.getLayoutInflater().inflate(R.layout.ebook_dialog_toc_rule, (ViewGroup)null);
      final EditText input = (EditText)dv.findViewById(R.id.ebook_toc_rule_input);
      final TextView preview = (TextView)dv.findViewById(R.id.ebook_toc_rule_preview);
      final TextView desc = (TextView)dv.findViewById(R.id.ebook_toc_rule_desc);
      final TextView exStat = (TextView)dv.findViewById(R.id.ebook_toc_rule_exclude_stat);
      final TextView exBtn = (TextView)dv.findViewById(R.id.ebook_toc_rule_exclude_btn);
      int mainColor = dark ? -1 : -14935265;
      int subColor = dark ? -1711276033 : -1728053248;
      desc.setTextColor(subColor);
      input.setTextColor(mainColor);
      input.setHintTextColor(subColor);
      preview.setTextColor(mainColor);
      exStat.setTextColor(subColor);
      exBtn.setTextColor(mainColor);
      // 预填当前目录前几条标题：用户改几个字就能得到新样例
      StringBuilder sb = new StringBuilder();
      int n = Math.min(5, this.content.chapters.size());

      for(int i = 0; i < n; ++i) {
         if (i > 0) sb.append('\n');
         sb.append(((TxtParser.Chapter)this.content.chapters.get(i)).title);
      }

      input.setText(sb.toString());
      final Handler previewHandler = new Handler(Looper.getMainLooper());
      final String fullText = this.content.fullText;
      final String curEx = TocRuleStore.loadExclude(this, this.bookPath);
      final String[] lastRegex = new String[]{null};
      final String[] lastExRegex = new String[]{null};
      final boolean[] booted = new boolean[]{false};
      final LinkedHashSet<String> checked = new LinkedHashSet<>();
      final Runnable[] refresh = new Runnable[1];
      final boolean[] busy = new boolean[]{false};
      final boolean[] dirty = new boolean[]{false};
      refresh[0] = new Runnable() {
         public void run() {
            // ★重活（resplit 对整本全文跑正则）放后台线程，算完回主线程刷 UI；
            //   busy/dirty 合并连续触发，避免输入停顿期多个后台线程叠跑。
            if (busy[0]) {
               dirty[0] = true;
               return;
            }

            busy[0] = true;
            final List<String> lines = readDialogLines(input.getText().toString());
            (new Thread(() -> {
               final TocRuleInfer.Result posRes;
               final String posRegex;
               if (lines.size() >= 2) {
                  TocRuleInfer.Result r = TocRuleInfer.infer(lines);
                  if (!r.ok) {
                     final String err = r.error;
                     EbookReaderActivity.this.runOnUiThread(() -> {
                        preview.setText("章节规则无法识别：" + err);
                        busy[0] = false;
                     });
                     return;
                  }

                  posRes = r;
                  posRegex = r.regex;
               } else {
                  posRes = null;
                  posRegex = null;
               }

               // 目录 b = 当前正向规则（自定义 ∪ 内置；未配则纯内置）切出的章节
               List<TxtParser.Chapter> base = TxtParser.resplit(fullText, posRegex, null);
               List<String> rawLines = new ArrayList<>(base.size());

               for(int i = 0; i < base.size(); ++i) {
                  rawLines.add(rawLineOf(fullText, ((TxtParser.Chapter)base.get(i)).start));
               }

               // 首次打开：按已保存的排除规则回显勾选（之后一律以用户勾选为准）
               if (!booted[0] && curEx != null) {
                  booted[0] = true;
                  Pattern exPat = null;
                  try {
                     exPat = Pattern.compile(curEx);
                  } catch (Exception ignored) {
                  }

                  if (exPat != null) {
                     for(int i = 0; i < base.size(); ++i) {
                        if (exPat.matcher(rawLines.get(i)).find()) {
                           checked.add(((TxtParser.Chapter)base.get(i)).title);
                        }
                     }
                  }
               }

               // 勾选项 → 章首整行（按行去重）：≥2 条推断格式整类排，1 条精确排
               LinkedHashSet<String> picked = new LinkedHashSet<>();

               for(int i = 0; i < base.size(); ++i) {
                  if (checked.contains(((TxtParser.Chapter)base.get(i)).title)) {
                     picked.add(rawLines.get(i));
                  }
               }

               List<String> pickedLines = new ArrayList<>(picked);
               String exRegex = TocRuleInfer.inferExclusion(pickedLines);
               final String exDesc;
               if (pickedLines.isEmpty()) {
                  exDesc = null;
               } else if (pickedLines.size() == 1) {
                  exDesc = "精确排除该行";
               } else {
                  TocRuleInfer.Result exr = TocRuleInfer.infer(pickedLines, true);
                  exDesc = exr.ok ? exr.desc : "精确排除 " + pickedLines.size() + " 行";
               }

               // 目录 c = 排除后的结果（章界重算，被剔章节内容并进上一章）
               List<TxtParser.Chapter> test = exRegex == null ? base
                     : TxtParser.resplit(fullText, posRegex, exRegex);
               final int excluded = Math.max(0, base.size() - test.size());
               final String pv = buildTocRulePreview(posRes, exDesc, test, excluded);
               EbookReaderActivity.this.runOnUiThread(() -> {
                  lastRegex[0] = posRegex;
                  lastExRegex[0] = exRegex;
                  exStat.setText(EbookReaderActivity.this.getString(R.string.ebook_toc_rule_exclude_stat,
                        base.size(), checked.size()));
                  preview.setText(pv);
                  busy[0] = false;
                  if (dirty[0]) {
                     dirty[0] = false;
                     refresh[0].run();
                  }
               });
            })).start();
         }
      };
      input.addTextChangedListener(new TextWatcher() {
         public void beforeTextChanged(CharSequence s, int a, int b, int c) {
         }

         public void onTextChanged(CharSequence s, int a, int b, int c) {
            // ★节流：预览里的 resplit 是对整本全文跑正则（几 MB 的书几十 ms），
            //   每次击键都跑会把输入拖卡。停手 400ms 后才算一次。
            previewHandler.removeCallbacks(refresh[0]);
            previewHandler.postDelayed(refresh[0], 400L);
         }

         public void afterTextChanged(Editable s) {
         }
      });
      exBtn.setOnClickListener((v) -> EbookReaderActivity.this.showTocExcludeDialog(input, checked, refresh[0]));
      refresh[0].run();
      final TextView scanBtn = (TextView)dv.findViewById(R.id.ebook_toc_rule_scan_btn);
      scanBtn.setTextColor(mainColor);
      scanBtn.setOnClickListener((v) -> EbookReaderActivity.this.scanTocCandidates((picked) -> {
         // 扫描结果整体替换输入框：预填的目录行带序号前缀本就是噪声，留着只会让推断失败
         input.setText(TextUtils.join("\n", picked));
         previewHandler.removeCallbacks(refresh[0]);
         refresh[0].run();
      }));
      String curRule = TocRuleStore.load(this, this.bookPath);
      GlassDialogs.show(this, dark, this.getString(R.string.ebook_toc_rule_title),
            GlassDialogs.scrollableBody(this, dv),
            this.getString(R.string.ebook_toc_rule_apply), () -> {
               if (lastRegex[0] == null && lastExRegex[0] == null) {
                  FileUtils.makeText(EbookReaderActivity.this,
                        EbookReaderActivity.this.getString(R.string.ebook_toc_rule_preview_none));
                  return;
               }

               TocRuleStore.save(EbookReaderActivity.this, EbookReaderActivity.this.bookPath,
                     lastRegex[0], lastExRegex[0]);
               EbookReaderActivity.this.applyCustomTocRule(lastRegex[0], lastExRegex[0]);
            },
            this.getString(R.string.ebook_cancel), (GlassDialogs.Action)null,
            curRule != null || curEx != null ? this.getString(R.string.ebook_toc_rule_reset) : null, () -> {
               TocRuleStore.clear(EbookReaderActivity.this, EbookReaderActivity.this.bookPath);
               EbookReaderActivity.this.applyCustomTocRule(null, null);
               checked.clear();
               StringBuilder sb2 = new StringBuilder();
               int n2 = Math.min(5, EbookReaderActivity.this.content.chapters.size());

               for(int i = 0; i < n2; ++i) {
                  if (i > 0) sb2.append('\n');
                  sb2.append(((TxtParser.Chapter)EbookReaderActivity.this.content.chapters.get(i)).title);
               }

               input.setText(sb2.toString());
               refresh[0].run();
            });
   }

   /** 弹窗预览用：按行拆分、trim、去空行（正向 / 排除样例共用）。 */
   /** 弹窗预览用：按行拆分、trim、去空行（正向 / 排除样例共用）。 */
   private static List<String> readDialogLines(String txt) {
      List<String> out = new ArrayList<>();
      if (txt == null) return out;

      for(String ln : txt.split("\n")) {
         String t = ln.trim();
         if (!t.isEmpty()) out.add(t);
      }

      return out;
   }

   /** 排除勾选列表每组封顶显示条数（书可能上千章，全铺会卡；组头一走就是整组，不影响功能）。 */
   private static final int TOC_EX_GROUP_CAP = 30;

   /** 组头样本：标题截 10 字，超长加省略号。 */
   private static String tocSample(String title) {
      if (title == null) return "";
      return title.length() <= 10 ? title : title.substring(0, 10) + "…";
   }

   /**
    * 重建「排除勾选列表」：把当前规则实时生成的目录（目录 b）按行首形态分组铺成
    * CheckBox 列表。组头勾 = 整组进/出 {@code checked}；单项勾 = 单条进/出。
    * 每次刷新全量重建（弹窗作用域，量受 {@link #TOC_EX_GROUP_CAP} 控制）。
    * 所有 CheckBox（组头 + 条目）都会加进 {@code allBoxes}，供「清空勾选」一键取消。
    */
   private void rebuildTocExList(LinearLayout box, boolean dark, List<TxtParser.Chapter> base,
         Set<String> checked, List<CheckBox> allBoxes, Runnable onChange) {
      box.removeAllViews();
      if (base == null || base.isEmpty()) return;
      int subColor = dark ? -1711276033 : -1728053248;
      float density = this.getResources().getDisplayMetrics().density;
      int pad = (int)(8.0F * density);
      LinkedHashMap<String, List<TxtParser.Chapter>> groups = new LinkedHashMap<>();

      for(TxtParser.Chapter ch : base) {
         String key = this.tocCandidateKey(ch.title);
         if (key == null) key = "其它格式";
         List<TxtParser.Chapter> g = groups.get(key);
         if (g == null) {
            g = new ArrayList<>();
            groups.put(key, g);
         }

         g.add(ch);
      }

      for(Map.Entry<String, List<TxtParser.Chapter>> e : groups.entrySet()) {
         final List<TxtParser.Chapter> items = e.getValue();
         boolean allIn = true;

         for(TxtParser.Chapter ch : items) {
            if (!checked.contains(ch.title)) {
               allIn = false;
               break;
            }
         }

         final List<CheckBox> itemBoxes = new ArrayList<>();
         CheckBox head = GlassDialogs.checkOption(this, dark,
               this.getString(R.string.ebook_toc_rule_exclude_group, e.getKey(), items.size(),
                     tocSample(items.get(0).title)));
         head.setTextSize(13.0F);
         head.setSingleLine(true);
         head.setEllipsize(TextUtils.TruncateAt.END);
         head.setChecked(allIn);
         head.setOnClickListener((v) -> {
            boolean on = ((CheckBox)v).isChecked();

            for(TxtParser.Chapter ch : items) {
               if (on) checked.add(ch.title);
               else checked.remove(ch.title);
            }

            for(CheckBox cb : itemBoxes) cb.setChecked(on);
            onChange.run();
         });
         allBoxes.add(head);
         box.addView(head);
         int cap = Math.min(items.size(), TOC_EX_GROUP_CAP);

         for(int i = 0; i < cap; ++i) {
            final String itemTitle = items.get(i).title;
            CheckBox cb = GlassDialogs.checkOption(this, dark, itemTitle);
            cb.setTextSize(14.0F);
            cb.setSingleLine(true);
            cb.setEllipsize(TextUtils.TruncateAt.END);
            cb.setChecked(checked.contains(itemTitle));
            cb.setOnClickListener((v) -> {
               if (cb.isChecked()) checked.add(itemTitle);
               else checked.remove(itemTitle);
               onChange.run();
            });
            itemBoxes.add(cb);
            allBoxes.add(cb);
            box.addView(cb);
         }

         if (items.size() > cap) {
            TextView more = new TextView(this);
            more.setText("…等共 " + items.size() + " 条，勾选上方组头可整组排除");
            more.setTextColor(subColor);
            more.setTextSize(11.0F);
            more.setPadding(pad, 0, 0, pad / 2);
            box.addView(more);
         }
      }
   }

   /** 章首所在整行（trim 后）：排除勾选/推断的输入口径，与 TxtParser.filterExcluded 一致。 */
   private static String rawLineOf(String text, int start) {
      if (text == null || start < 0 || start >= text.length()) return "";
      int e = text.indexOf('\n', start);
      if (e < 0) e = text.length();
      return text.substring(start, e).trim();
   }

   /** 弹窗预览文本：识别格式 / 排除格式 / 全书匹配 N 章（已排除 M 处）+ 前 5 条标题。 */
   private static String buildTocRulePreview(TocRuleInfer.Result pos, String exDesc,
         List<TxtParser.Chapter> test, int excluded) {
      StringBuilder pv = new StringBuilder();
      if (pos != null) {
         pv.append("识别格式：").append(pos.desc).append('\n');
      } else {
         pv.append("章节规则：未设置（仅用内置规则）\n");
      }

      if (exDesc != null) {
         pv.append("排除格式：").append(exDesc).append('\n');
      } else {
         pv.append("排除格式：未设置\n");
      }

      pv.append("全书匹配 ").append(test.size()).append(" 章");
      if (excluded > 0) {
         pv.append("（已排除 ").append(excluded).append(" 处）");
      }

      if (test.size() < 2) {
         pv.append("（过少，请检查样例是否选自行首）");
      }

      pv.append("：\n");
      int m = Math.min(5, test.size());

      for(int i = 0; i < m; ++i) {
         pv.append("· ").append(((TxtParser.Chapter)test.get(i)).title).append('\n');
      }

      return pv.toString().trim();
   }

   /**
    * 六类行首形态的预编译 Pattern。★必须预编译：扫描是对几 MB 全文逐行匹配，
    * 循环里用 String.matches 每次都会重新编译正则，几十万行直接卡死。
    */
   private static final Pattern TOC_CK_NUM = Pattern.compile("\\d{1,5}[ \\u3000\\t]+\\S.*");
   private static final Pattern TOC_CK_CN = Pattern.compile("第.{1,9}[章回节卷篇部].*");
   private static final Pattern TOC_CK_BR = Pattern.compile("[（(\\[【〔][^）)\\]】〕]{1,24}[）)\\]】〕].*");
   private static final Pattern TOC_CK_EN = Pattern.compile("(?i)chapter\\s+\\d+.*");
   private static final Pattern TOC_CK_SEP = Pattern.compile("\\d{1,5}[-、.．_—]+\\s*\\S.*");

   /**
    * 启发式扫描正文里的疑似章节标题行，按行首形态分组（主流格式排在前）后弹多选对话框。
    * <p>解决「目标格式的行不在目录里、没样例可喂」的死角：用户不用回正文找行、不用手打。
    * 在后台线程跑（split 几 MB 全文 + 几十万行匹配，主线程会掉帧）。
    */
   private void scanTocCandidates(final TocCandidatePick pick) {
      if (this.content == null || this.content.fullText == null) {
         FileUtils.makeText(this, "书籍尚未加载完成，请稍候");
         return;
      }

      FileUtils.makeText(this, "正在扫描正文…");
      final String text = this.content.fullText;
      (new Thread(() -> {
         final LinkedHashMap<String, List<String>> groups = EbookReaderActivity.this.buildTocCandidateGroups(text);
         EbookReaderActivity.this.runOnUiThread(() -> {
            if (groups.isEmpty()) {
               FileUtils.makeText(EbookReaderActivity.this, "正文里没扫描到疑似标题的行");
            } else {
               EbookReaderActivity.this.showTocCandidateDialog(groups, pick);
            }
         });
      })).start();
   }

   /** 行 trim 后长度 ≤ 30 且命中六类形态之一即入选；全局去重、每组封顶 60 条；按组大小降序（主流格式在前）。 */
   private LinkedHashMap<String, List<String>> buildTocCandidateGroups(String text) {
      LinkedHashMap<String, List<String>> map = new LinkedHashMap<>();
      HashSet<String> seen = new HashSet<>();
      String[] lines = text.split("\n");

      for (String raw : lines) {
         String ln = raw.trim();
         if (ln.isEmpty() || ln.length() > 30) {
            continue;
         }

         String key = this.tocCandidateKey(ln);
         if (key == null || !seen.add(ln)) {
            continue;
         }

         List<String> g = map.get(key);
         if (g == null) {
            g = new ArrayList<>();
            map.put(key, g);
         }

         if (g.size() < 60) {
            g.add(ln);
         }
      }

      List<Map.Entry<String, List<String>>> es = new ArrayList<>(map.entrySet());
      Collections.sort(es, (a, b) -> b.getValue().size() - a.getValue().size());
      LinkedHashMap<String, List<String>> out = new LinkedHashMap<>();
      for (Map.Entry<String, List<String>> e : es) {
         out.put(e.getKey(), e.getValue());
      }

      return out;
   }

   /** 行首形态分类；null = 不像标题行。 */
   private String tocCandidateKey(String ln) {
      if (TOC_CK_NUM.matcher(ln).matches()) {
         return "数字 + 空格 + 标题";
      } else if (TOC_CK_CN.matcher(ln).matches()) {
         return "第X章";
      } else if (TOC_CK_BR.matcher(ln).matches()) {
         return "括号标题";
      } else if (TOC_CK_EN.matcher(ln).matches()) {
         return "Chapter 数字";
      } else if (TOC_CK_SEP.matcher(ln).matches()) {
         return "数字 + 分隔符";
      } else {
         return null;
      }
   }

   /** 候选多选对话框：说明 + 形态段头 + CheckBox 列表，每组前 2 条默认勾选。 */
   private void showTocCandidateDialog(LinkedHashMap<String, List<String>> groups, final TocCandidatePick pick) {
      final boolean dark = this.isReaderDark();
      float density = this.getResources().getDisplayMetrics().density;
      int pad = (int)(12.0F * density);
      LinearLayout root = new LinearLayout(this);
      root.setOrientation(LinearLayout.VERTICAL);
      root.setPadding(pad, pad / 2, pad, pad / 2);
      TextView tip = new TextView(this);
      tip.setText(this.getString(R.string.ebook_toc_rule_scan_tip));
      tip.setTextColor(dark ? -1711276033 : -1728053248);
      tip.setTextSize(11.0F);
      tip.setLineSpacing(0.0F, 1.2F);
      tip.setPadding(0, 0, 0, pad / 4);
      root.addView(tip);
      final List<CheckBox> boxes = new ArrayList<>();
      final List<String> boxLines = new ArrayList<>();

      for (Map.Entry<String, List<String>> e : groups.entrySet()) {
         TextView head = new TextView(this);
         head.setText(this.getString(R.string.ebook_toc_rule_scan_group, e.getKey(), e.getValue().size()));
         head.setTextColor(dark ? -1711276033 : -1728053248);
         head.setTextSize(12.0F);
         head.setPadding(0, pad / 2, 0, pad / 6);
         root.addView(head);
         List<String> items = e.getValue();
         // 默认勾选等间隔 3 条（头/中/尾）：相邻章节标题套路往往雷同（「…之一/之二」），
         // 均匀取样让样例标题差异最大化，推断出的标题区泛化最可靠
         Set<Integer> defIdx = new HashSet<>();
         if (items.size() <= 3) {
            for (int i = 0; i < items.size(); ++i) defIdx.add(i);
         } else {
            defIdx.add(0);
            defIdx.add(items.size() / 2);
            defIdx.add(items.size() - 1);
         }

         for (int i = 0; i < items.size(); ++i) {
            CheckBox cb = GlassDialogs.checkOption(this, dark, items.get(i));
            cb.setChecked(defIdx.contains(i));
            root.addView(cb);
            boxes.add(cb);
            boxLines.add(items.get(i));
         }
      }

      GlassDialogs.show(this, dark, this.getString(R.string.ebook_toc_rule_scan_title),
            GlassDialogs.scrollableBody(this, root),
            this.getString(R.string.ebook_toc_rule_scan_fill), () -> {
               List<String> picked = new ArrayList<>();
               for (int i = 0; i < boxes.size(); ++i) {
                  if (boxes.get(i).isChecked()) {
                     picked.add(boxLines.get(i));
                  }
               }

               if (picked.isEmpty()) {
                  FileUtils.makeText(EbookReaderActivity.this, "还没有勾选任何一行");
               } else {
                  pick.onPick(picked);
               }
            },
            this.getString(R.string.ebook_cancel), (GlassDialogs.Action)null,
            this.getString(R.string.ebook_toc_rule_exclude_clear), () -> {
               for (CheckBox cb : boxes) {
                  cb.setChecked(false);
               }
            }, true);
   }

   /**
    * 排除条目选择弹窗（与「选择候选标题行」同构）：把当前正向规则实时生成的目录
    * （目录 b）按行首形态分组铺成勾选列表，用户勾选其中不要的条目。
    *
    * <p>勾选态直接反映到 {@code checked}（按标题记）。「确定」= 按当前勾选生效
    * —— 可以不选（= 不排除，只应用自定义规则）；「取消」= 还原成打开时的勾选；
    * 「清空勾选」= 全部取消。重活（resplit 对整本全文跑正则）放后台线程。</p>
    *
    * <p>★两种视图，顶部按钮切换：<b>简化</b>（默认）= 按行首形态分组、组头可整组勾
    * （每组封顶 {@link #TOC_EX_GROUP_CAP} 条显示）；<b>全部</b> = 逐条列出目录里每一章
    * （ListView 虚拟化渲染，上千章不卡），供一个一个精挑。</p>
    */
   private void showTocExcludeDialog(final EditText input, final Set<String> checked,
         final Runnable onChange) {
      if (this.content == null || this.content.fullText == null) {
         FileUtils.makeText(this, "书籍尚未加载完成，请稍候");
         return;
      }

      FileUtils.makeText(this, "正在生成目录…");
      final String fullText = this.content.fullText;
      final boolean dark = this.isReaderDark();
      final Set<String> snapshot = new LinkedHashSet<>(checked);
      final List<String> lines = readDialogLines(input.getText().toString());
      (new Thread(() -> {
         final String posRegex;
         if (lines.size() >= 2) {
            TocRuleInfer.Result r = TocRuleInfer.infer(lines);
            if (!r.ok) {
               final String err = r.error;
               EbookReaderActivity.this.runOnUiThread(() -> FileUtils.makeText(
                     EbookReaderActivity.this, "章节规则无法识别：" + err));
               return;
            }

            posRegex = r.regex;
         } else {
            posRegex = null;
         }

         final List<TxtParser.Chapter> base = TxtParser.resplit(fullText, posRegex, null);
         EbookReaderActivity.this.runOnUiThread(() -> {
            if (base == null || base.isEmpty()) {
               FileUtils.makeText(EbookReaderActivity.this, "目录为空，无法选择");
               return;
            }

            float density = EbookReaderActivity.this.getResources().getDisplayMetrics().density;
            int pad = (int)(12.0F * density);
            LinearLayout root = new LinearLayout(EbookReaderActivity.this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(pad, pad / 2, pad, pad / 2);
            TextView tip = new TextView(EbookReaderActivity.this);
            tip.setText(EbookReaderActivity.this.getString(R.string.ebook_toc_rule_exclude_tip));
            tip.setTextColor(dark ? -1711276033 : -1728053248);
            tip.setTextSize(11.0F);
            tip.setLineSpacing(0.0F, 1.2F);
            tip.setPadding(0, 0, 0, pad / 4);
            root.addView(tip);
            final int mainColor = dark ? -1 : -14935265;
            final List<CheckBox> allBoxes = new ArrayList<>();
            final boolean[] allMode = new boolean[]{false};
            final BaseAdapter[] allAdapter = new BaseAdapter[1];
            final TextView modeBtn = new TextView(EbookReaderActivity.this);
            modeBtn.setText(EbookReaderActivity.this.getString(
                  R.string.ebook_toc_rule_ex_mode_simple, base.size()));
            modeBtn.setTextColor(mainColor);
            modeBtn.setTextSize(13.0F);
            modeBtn.setGravity(Gravity.CENTER);
            modeBtn.setBackgroundResource(R.drawable.ebook_btn_flat);
            modeBtn.setPadding(pad, pad / 2, pad, pad / 2);
            root.addView(modeBtn);
            final LinearLayout modeBox = new LinearLayout(EbookReaderActivity.this);
            modeBox.setOrientation(LinearLayout.VERTICAL);
            root.addView(modeBox);
            final Runnable[] rebuild = new Runnable[1];
            rebuild[0] = () -> {
               modeBox.removeAllViews();
               if (allMode[0]) {
                  // 全部目录：ListView 虚拟化渲染（书可能上千章，全铺 CheckBox 会卡），逐条勾选
                  final List<String> titles = new ArrayList<>(base.size());

                  for(int i = 0; i < base.size(); ++i) {
                     titles.add(((TxtParser.Chapter)base.get(i)).title);
                  }

                  ListView lv = new ListView(EbookReaderActivity.this);
                  lv.setDivider(null);
                  lv.setDividerHeight(0);
                  lv.setBackgroundColor(Color.TRANSPARENT);
                  int maxH = (int)((float)EbookReaderActivity.this.getResources()
                        .getDisplayMetrics().heightPixels * 0.55F);
                  lv.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, maxH));
                  BaseAdapter ad = new BaseAdapter() {
                     public int getCount() {
                        return titles.size();
                     }

                     public Object getItem(int p) {
                        return titles.get(p);
                     }

                     public long getItemId(int p) {
                        return p;
                     }

                     public View getView(int p, View cv, ViewGroup parent) {
                        CheckBox cb = cv instanceof CheckBox ? (CheckBox)cv
                              : GlassDialogs.checkOption(EbookReaderActivity.this, dark, "");
                        final String t = titles.get(p);
                        cb.setText(t);
                        cb.setTextSize(14.0F);
                        cb.setSingleLine(true);
                        cb.setEllipsize(TextUtils.TruncateAt.END);
                        cb.setChecked(checked.contains(t));
                        cb.setOnClickListener((v) -> {
                           if (cb.isChecked()) checked.add(t);
                           else checked.remove(t);
                           onChange.run();
                        });
                        return cb;
                     }
                  };

                  allAdapter[0] = ad;
                  lv.setAdapter(ad);
                  modeBox.addView(lv);
               } else {
                  LinearLayout lb = new LinearLayout(EbookReaderActivity.this);
                  lb.setOrientation(LinearLayout.VERTICAL);
                  allBoxes.clear();
                  EbookReaderActivity.this.rebuildTocExList(lb, dark, base, checked, allBoxes, onChange);
                  modeBox.addView(GlassDialogs.scrollableBody(EbookReaderActivity.this, lb));
               }
            };
            modeBtn.setOnClickListener((v) -> {
               allMode[0] = !allMode[0];
               modeBtn.setText(allMode[0]
                     ? EbookReaderActivity.this.getString(R.string.ebook_toc_rule_ex_mode_all, base.size())
                     : EbookReaderActivity.this.getString(R.string.ebook_toc_rule_ex_mode_simple, base.size()));
               rebuild[0].run();
            });
            rebuild[0].run();
            GlassDialogs.show(EbookReaderActivity.this, dark,
                  EbookReaderActivity.this.getString(R.string.ebook_toc_rule_exclude_title),
                  root,
                  EbookReaderActivity.this.getString(R.string.ebook_toc_rule_exclude_ok), () -> {
                     if (checked.isEmpty()) {
                        FileUtils.makeText(EbookReaderActivity.this,
                              EbookReaderActivity.this.getString(R.string.ebook_toc_rule_exclude_none));
                     }

                     onChange.run();
                  },
                  EbookReaderActivity.this.getString(R.string.ebook_cancel), () -> {
                     checked.clear();
                     checked.addAll(snapshot);
                     onChange.run();
                  },
                  EbookReaderActivity.this.getString(R.string.ebook_toc_rule_exclude_clear), () -> {
                     if (allMode[0]) {
                        if (allAdapter[0] != null) allAdapter[0].notifyDataSetChanged();
                     } else {
                        for (CheckBox cb : allBoxes) {
                           cb.setChecked(false);
                        }
                     }

                     checked.clear();
                     onChange.run();
                  }, true);
         });
      })).start();
   }

   private void applyCustomTocRule(String regex) {
      applyCustomTocRule(regex, null);
   }

   /**
    * 应用 / 恢复自定义目录规则与排除规则：只重新切章（不重读文件、不重新识别编码），
    * 刷新章首缓存与书库章数；分页模式重算页表（缓存 key 已含章界指纹，不会命中旧规则的页表）。
    * regex 非空 = 内置规则 ∪ 自定义规则（叠加，见 TxtParser.splitChapters）；
    * excludeRegex 非空 = 命中章首所在整行的章节全部剔除（正文年月日误匹配场景）；
    * 两者都空 = 仅 TxtParser 内置规则（恢复默认）。
    */
   private void applyCustomTocRule(String regex, String excludeRegex) {
      if (this.content == null || this.content.fullText == null) return;
      List<TxtParser.Chapter> chapters = TxtParser.resplit(this.content.fullText, regex, excludeRegex);
      if (chapters == null || chapters.isEmpty()) {
         chapters = TxtParser.resplit(this.content.fullText, null, null);
      }

      this.content.chapters = chapters;
      this.chapterHeadCache = chapterHeadsOf(this.content);
      this.book.setChapterCount(chapters.size());
      this.lib.updateMeta(this.bookPath, this.book.getTitle(), this.book.getAuthor(), this.content.encoding, chapters.size(), this.totalChars);
      if (this.settings != null && this.settings.pageMode == 1) {
         this.repaginateAsync();
      } else {
         this.updateReadingHeader();
      }

      boolean hasPos = regex != null && !regex.trim().isEmpty();
      boolean hasEx = excludeRegex != null && !excludeRegex.trim().isEmpty();
      String toast;
      if (!hasPos && !hasEx) {
         toast = "已恢复默认目录规则，共 " + chapters.size() + " 章";
      } else if (!hasPos) {
         toast = "已应用排除规则，共 " + chapters.size() + " 章";
      } else if (!hasEx) {
         toast = "已叠加自定义目录规则，共 " + chapters.size() + " 章";
      } else {
         toast = "已应用自定义 + 排除规则，共 " + chapters.size() + " 章";
      }

      FileUtils.makeText(this, toast);
   }

   private int currentChapterIndex(long off) {
      if (this.content != null && !this.content.chapters.isEmpty()) {
         int idx = 0;

         for(int i = 0; i < this.content.chapters.size() && off >= (long)((TxtParser.Chapter)this.content.chapters.get(i)).start; idx = i++) {
         }

         return idx;
      } else {
         return 0;
      }
   }

   private void addBookmark() {
      this.addBookmark((Runnable)null);
   }

   private void addBookmark(Runnable onAdded) {
      if (this.content != null) {
         long off = this.currentPageStartOffset();
         EbookBookmark bm = new EbookBookmark();
         bm.name = this.firstLineAt(off);
         bm.charOffset = off;
         bm.chapterTitle = this.currentChapterTitle(off);
         bm.note = "";
         bm.time = System.currentTimeMillis();
         this.bookmarks.add(0, bm);
         this.saveBookmarks();
         FileUtils.makeText(this, "已添加书签");
         if (onAdded != null) {
            onAdded.run();
         }

      }
   }

   private long currentPageStartOffset() {
      if (this.settings.pageMode == 1 && this.pageStartChars != null && !this.pageStartChars.isEmpty() && this.pager.getAdapter() != null && !this.switchingMode) {
         int idx = this.pager.getCurrentItem();
         return (long)(Integer)this.pageStartChars.get(Math.min(idx, this.pageStartChars.size() - 1));
      } else {
         return this.readingOffset();   // 书签/预览取精确值，否则存下来的位置比看到的早两三行
      }
   }

   private String firstLineAt(long off) {
      if (this.content != null && this.content.fullText != null) {
         String all = this.content.fullText;
         if (off >= 0L && off < (long)all.length()) {
            int s = (int)off;
            int nl = all.indexOf(10, s);
            int e = nl < 0 ? all.length() : nl;
            if (e > s && all.charAt(e - 1) == '\r') {
               --e;
            }

            return all.substring(s, e).trim();
         } else {
            return "";
         }
      } else {
         return "";
      }
   }

   /**
    * 把通用玻璃弹框改造成电子书阅读器的淡绿弹层（书签 / 搜索 / 阅读时间共用）。
    *
    * <p>★为什么在调用侧改、不动 {@link GlassDialogs}：它是漫画端共用的全局组件
    * （书架、目录、各类确认框都走它），改它的默认外观会把漫画端一起带歪。这里在
    * {@code show()} 之后拿到 dialog，只覆盖根容器底色与各处配色，GlassDialogs 本体零改动。</p>
    *
    * <p>遮罩也统一到听书面板的 {@code dim 0.32}：原来的 0.3 在淡绿底上偏轻，
    * 换成 0.32 后与听书面板、设置面板遮罩观感一致。</p>
    */
   private void themeEbookDialog(AlertDialog dlg) {
      if (dlg == null) {
         return;
      }
      android.view.Window w = dlg.getWindow();
      if (w == null) {
         return;
      }
      w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
      w.setDimAmount(0.32F);

      View root = w.getDecorView().findViewById(R.id.glass_root);
      if (root == null) {
         return;
      }
      final int fg = this.panelFg();

      // ① 容器底：淡绿圆角 + 低对比描边（四角全圆，居中弹框）
      root.setBackground(this.panelShape(false));

      // ② 标题
      View title = root.findViewById(R.id.glass_title);
      if (title instanceof TextView) {
         ((TextView) title).setTextColor(fg);
      }

      // ③ 正文：说明文字 / 输入框 / 列表里已经画出来的行
      //    （列表后续新建的行由各适配器自己按 panelFg 上色）
      this.paintPanelTexts(root.findViewById(R.id.glass_body));

      // ④ 过滤输入框（书签 / 搜索）：深字 + 次级色提示语，原样式是给深色玻璃底配的浅字
      View filter = root.findViewById(R.id.ebook_dialog_filter);
      if (filter instanceof EditText) {
         ((EditText) filter).setTextColor(fg);
         ((EditText) filter).setHintTextColor(this.panelFgSub());
      }

      // ⑤ 按钮：主＝主题色实心白字，次＝透明 + 描边 + 主色字（与听书面板同款）
      View confirm = root.findViewById(R.id.glass_confirm);
      if (confirm instanceof Button) {
         ((Button) confirm).setTextColor(Color.WHITE);
         confirm.setBackground(this.panelButtonBg(true));
      }
      View cancel = root.findViewById(R.id.glass_cancel);
      if (cancel instanceof Button) {
         ((Button) cancel).setTextColor(fg);
         cancel.setBackground(this.panelButtonBg(false));
      }
      View neutral = root.findViewById(R.id.glass_neutral);
      if (neutral instanceof Button) {
         // 危险操作：浅底用深红，夜间用浅珊瑚红，两档都不与主色抢
         ((Button) neutral).setTextColor(this.panelAccentText());
      }

      // ⑥ 书签弹层自带的两个按钮长在正文里（不在 glass_button_bar 上），单独收口
      View bmAdd = root.findViewById(R.id.ebook_bm_add);
      if (bmAdd instanceof Button) {
         ((Button) bmAdd).setTextColor(Color.WHITE);
         bmAdd.setBackground(this.panelButtonBg(true));
      }
      View bmCancel = root.findViewById(R.id.ebook_bm_cancel);
      if (bmCancel instanceof Button) {
         ((Button) bmCancel).setTextColor(fg);
         bmCancel.setBackground(this.panelButtonBg(false));
      }
   }

   /**
    * 目录弹层里的附加控件配色：页码气泡（主题色实心 + 白字）与「自定义规则」入口
    * （次按钮造型：透明 + 描边 + 主色字），与淡绿弹层其余部分保持同款。
    */
   private void applyTocDialogTheme(View dv) {
      if (dv == null) {
         return;
      }
      final float dp = this.getResources().getDisplayMetrics().density;
      View bubble = dv.findViewById(R.id.ebook_toc_bubble);
      if (bubble instanceof TextView) {
         GradientDrawable b = new GradientDrawable();
         b.setShape(GradientDrawable.RECTANGLE);
         b.setCornerRadius(8.0F * dp);
         b.setColor(this.panelAccent());
         bubble.setBackground(b);
         ((TextView) bubble).setTextColor(Color.WHITE);
      }
      View ruleBtn = dv.findViewById(R.id.ebook_toc_rule_btn);
      if (ruleBtn instanceof TextView) {
         ((TextView) ruleBtn).setTextColor(this.panelFg());
         ruleBtn.setBackground(this.panelButtonBg(false));
      }
      View ruleState = dv.findViewById(R.id.ebook_toc_rule_state);
      if (ruleState instanceof TextView) {
         ((TextView) ruleState).setTextColor(this.panelFgSub());
      }
   }

   private void openBookmarks() {
      boolean dark = this.isReaderDark();
      View dv = this.getLayoutInflater().inflate(R.layout.ebook_dialog_bookmarks, (ViewGroup)null);
      EditText filter = (EditText)dv.findViewById(R.id.ebook_dialog_filter);
      final ListView list = (ListView)dv.findViewById(R.id.ebook_dialog_list);
      Button addBtn = (Button)dv.findViewById(R.id.ebook_bm_add);
      Button cancelBtn = (Button)dv.findViewById(R.id.ebook_bm_cancel);
      final EbookTocScrollbar scroll = (EbookTocScrollbar)dv.findViewById(R.id.ebook_bm_scroll);
      FrameLayout scrollBox = (FrameLayout)dv.findViewById(R.id.ebook_bm_scroll_container);
      LinearLayout listParent = (LinearLayout)dv.findViewById(R.id.ebook_bm_list_parent);
      // 按钮 / 过滤框 / 列表文字色统一交给 themeEbookDialog + 适配器按淡绿口径刷，
      // 这里不再按昼夜各写一套写死色值。
      int listH = (int)((double)this.getResources().getDisplayMetrics().heightPixels * (double)0.5F);
      int sbW = (int)(28.0F * this.getResources().getDisplayMetrics().density);
      listParent.setLayoutParams(new LinearLayout.LayoutParams(0, listH, 1.0F));
      list.setLayoutParams(new LinearLayout.LayoutParams(-1, listH));
      scrollBox.setLayoutParams(new LinearLayout.LayoutParams(sbW, listH));
      scroll.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
      scroll.applyTheme(dark);
      final BookmarkListAdapter adapter = new BookmarkListAdapter(this, this.bookmarks);
      list.setAdapter(adapter);
      filter.setTextColor(this.panelFg());
      filter.setHintTextColor(this.panelFgSub());
      if (this.bookmarks.isEmpty()) {
         filter.setHint(R.string.ebook_search_book_hint);
      }

      scroll.setOnProgressListener(new EbookTocScrollbar.OnProgressListener() {
         public void onProgress(int p, boolean fromUser) {
            if (fromUser && adapter.getCount() != 0) {
               int target = Math.round((float)p / 100.0F * (float)(adapter.getCount() - 1));
               list.setSelection(target);
            }
         }

         public void onRelease() {
         }
      });
      list.setOnScrollListener(new AbsListView.OnScrollListener() {
         public void onScrollStateChanged(AbsListView v, int s) {
         }

         public void onScroll(AbsListView v, int first, int vis, int total) {
            if (adapter.getCount() > 1) {
               int p = Math.round((float)first * 100.0F / (float)(adapter.getCount() - 1));
               scroll.setProgress(p);
            }
         }
      });
      filter.addTextChangedListener(new TextWatcher() {
         public void beforeTextChanged(CharSequence s, int a, int b, int c) {
         }

         public void onTextChanged(CharSequence s, int a, int b, int c) {
            adapter.getFilter().filter(s);
            scroll.setProgress(0);
         }

         public void afterTextChanged(Editable s) {
         }
      });
      AlertDialog d = GlassDialogs.show(this, dark, this.getString(R.string.ebook_bookmarks), dv, (String)null, (GlassDialogs.Action)null, (String)null, (GlassDialogs.Action)null);
      // ★玻璃壳只改外观不改行为：底色 / 文字 / 按钮全部覆盖成淡绿弹层（GlassDialogs 本体不动）
      this.themeEbookDialog(d);
      list.setOnItemClickListener((parent, view, position, id) -> {
         EbookBookmark b = adapter.getItem(position);
         if (b != null) {
            this.jumpToOffset(b.charOffset);
            d.dismiss();
         }

      });
      adapter.setOnDeleteListener((b) -> {
         this.bookmarks.remove(b);
         this.saveBookmarks();
         adapter.removeItem(b);
         if (this.bookmarks.isEmpty()) {
            filter.setHint(R.string.ebook_search_book_hint);
         }

      });
      addBtn.setOnClickListener((v) -> this.addBookmark(() -> {
            adapter.refresh();
            adapter.getFilter().filter(filter.getText());
         }));
      cancelBtn.setOnClickListener((v) -> d.dismiss());
   }

   private void openSearch() {
      if (this.content != null) {
         View dv = this.getLayoutInflater().inflate(R.layout.ebook_dialog_list, (ViewGroup)null);
         EditText filter = (EditText)dv.findViewById(R.id.ebook_dialog_filter);
         final ListView list = (ListView)dv.findViewById(R.id.ebook_dialog_list);
         final EbookTocScrollbar scroll = (EbookTocScrollbar)dv.findViewById(R.id.ebook_search_scroll);
         FrameLayout scrollBox = (FrameLayout)dv.findViewById(R.id.ebook_search_scroll_container);
         LinearLayout listParent = (LinearLayout)dv.findViewById(R.id.ebook_search_list_parent);
         boolean dark = this.isReaderDark();
         final List<String> titles = new ArrayList();
         final List<Long> offsets = new ArrayList();
         int listH = (int)((double)this.getResources().getDisplayMetrics().heightPixels * (double)0.5F);
         int sbW = (int)(28.0F * this.getResources().getDisplayMetrics().density);
         listParent.setLayoutParams(new LinearLayout.LayoutParams(0, listH, 1.0F));
         list.setLayoutParams(new LinearLayout.LayoutParams(-1, listH));
         scrollBox.setLayoutParams(new LinearLayout.LayoutParams(sbW, listH));
         scroll.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
         scroll.applyTheme(dark);
         final ArrayAdapter<String> adapter = this.glassListAdapter(titles);
         list.setAdapter(adapter);
         scroll.setOnProgressListener(new EbookTocScrollbar.OnProgressListener() {
            public void onProgress(int p, boolean fromUser) {
               if (fromUser && adapter.getCount() != 0) {
                  int target = Math.round((float)p / 100.0F * (float)(adapter.getCount() - 1));
                  list.setSelection(target);
               }
            }

            public void onRelease() {
            }
         });
         list.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView v, int s) {
            }

            public void onScroll(AbsListView v, int first, int vis, int total) {
               if (adapter.getCount() > 1) {
                  int p = Math.round((float)first * 100.0F / (float)(adapter.getCount() - 1));
                  scroll.setProgress(p);
               }
            }
         });
         filter.setTextColor(this.panelFg());
         filter.setHintTextColor(this.panelFgSub());
         AlertDialog d = GlassDialogs.show(this, dark, this.getString(R.string.ebook_search), dv, (String)null, (GlassDialogs.Action)null, this.getString(17039360), (GlassDialogs.Action)null);
         this.themeEbookDialog(d);
         filter.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
               adapter.clear();
               titles.clear();
               offsets.clear();
               String q = s.toString();
               if (q.length() < 1) {
                  adapter.notifyDataSetChanged();
               } else {
                  String text = EbookReaderActivity.this.content.fullText;
                  int from = 0;

                  int found;
                  for(found = 0; found < 200; ++found) {
                     int p = text.indexOf(q, from);
                     if (p < 0) {
                        break;
                     }

                     int s0 = Math.max(0, p - 12);
                     int e0 = Math.min(text.length(), p + q.length() + 12);
                     String snippet = text.substring(s0, e0).replace("\n", " ");
                     titles.add("…" + snippet + "…");
                     offsets.add((long)p);
                     from = p + q.length();
                  }

                  if (found == 0) {
                     adapter.add(EbookReaderActivity.this.getString(R.string.ebook_search_empty));
                  }

                  for(String t : titles) {
                     adapter.add(t);
                  }

                  adapter.notifyDataSetChanged();
                  scroll.setProgress(0);
               }
            }

            public void afterTextChanged(Editable s) {
            }
         });
         list.setOnItemClickListener((parent, view, position, id) -> {
            if (position < offsets.size()) {
               this.jumpToOffset((Long)offsets.get(position));
               d.dismiss();
            }

         });
      }
   }

   private String currentChapterTitle(long off) {
      if (this.content == null) {
         return "";
      } else {
         int i = this.currentChapterIndex(off);
         return i >= 0 && i < this.content.chapters.size() ? ((TxtParser.Chapter)this.content.chapters.get(i)).title : "";
      }
   }

   private String bookmarkKey() {
      return "ebook_bookmarks_" + Integer.toHexString(this.bookPath.hashCode());
   }

   private List<EbookBookmark> loadBookmarks() {
      List<EbookBookmark> list = new ArrayList();

      try {
         String json = this.getSharedPreferences("ebook_bookmarks", 0).getString(this.bookmarkKey(), "[]");
         JSONArray arr = new JSONArray(json);

         for(int i = 0; i < arr.length(); ++i) {
            EbookBookmark b = EbookBookmark.fromJson(arr.getJSONObject(i));
            if (b != null) {
               list.add(b);
            }
         }
      } catch (Exception var6) {
      }

      return list;
   }

   private void saveBookmarks() {
      try {
         JSONArray arr = new JSONArray();

         for(EbookBookmark b : this.bookmarks) {
            arr.put(b.toJson());
         }

         this.getSharedPreferences("ebook_bookmarks", 0).edit().putString(this.bookmarkKey(), arr.toString()).apply();
      } catch (Exception var4) {
      }

   }

   private boolean isReaderDark() {
      return this.settings.theme == 1;
   }

   private ArrayAdapter<String> glassListAdapter(List<String> src) {
      // 行文字色跟弹层的淡绿底走（浅底深字 / 夜间浅字），不再按昼夜各写一套写死色值
      final int color = this.panelFg();
      // 资源一律改用符号引用：原来写死的 2131492923(+布局) 与 2131296708 中，后者实际是
      // item_index 而不是本布局的 item_text，ArrayAdapter 取不到 TextView 会抛 IllegalStateException
      // ★用紧凑行（上下 6dp）：本适配器只服务「搜索」弹窗里的章节标题长列表，
      //   与同一弹窗体系下的「目录」列表保持同样的行高，一屏能多显示约三分之一
      return new ArrayAdapter<String>(this, R.layout.dialog_glass_list_item_compact, R.id.item_text,
            new ArrayList(src)) {
         @NonNull
         public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            View v = super.getView(position, convertView, parent);
            TextView t = (TextView)v.findViewById(R.id.item_text);
            if (t != null) {
               t.setTextColor(color);
            }
            // 该列表点选即跳转，不需要单选圆点，隐藏布局里的圆点以保持原观感
            View itemRadio = v.findViewById(R.id.item_radio);
            if (itemRadio != null) {
               itemRadio.setVisibility(View.GONE);
            }

            return v;
         }
      };
   }

   private void toggleReaderSettings() {
      if (this.readerSettingsPanel != null) {
         this.readerSettingsVisible = !this.readerSettingsVisible;
         if (this.readerSettingsVisible) {
            this.syncReaderSettingsPanel();
            // 每次展开都重刷一次配色：主题可能在别处被改过（听书面板 / 回到本页）
            this.applySettingsPanelTheme();
            this.readerSettingsPanel.setVisibility(0);
            this.readerSettingsPanel.animate().translationY(0.0F).setDuration(180L).setInterpolator(new AccelerateDecelerateInterpolator()).start();
            this.showSettingsScrim(true);
         } else {
            // 遮罩与面板同时收：留一层能点的遮罩会把翻页手势全吃掉
            this.showSettingsScrim(false);
            this.readerSettingsPanel.animate().translationY((float)this.readerSettingsPanel.getHeight()).setDuration(180L).setInterpolator(new AccelerateDecelerateInterpolator()).withEndAction(() -> this.readerSettingsPanel.setVisibility(8)).start();
         }

      }
   }

   private void prepareReaderSettingsPanel() {
      this.readerSettingsPanel = (FrameLayout)this.findViewById(R.id.ebook_settings_panel);
      // ★不要「先 setVisibility(0) 再靠 post 归位」：首屏解析 / 分页会把主线程占住几百毫秒甚至更久，
      // 那一帧里用户看到的就是「设置面板铺满屏幕、书打不开」——面板在被定位之前绝不能露脸。
      // 布局里这个 include 本来就是 gone，这里保持 gone，只把高度量出来备用。
      this.readerSettingsPanel.setVisibility(8);
      this.readerSettingsScrim = this.findViewById(R.id.ebook_settings_scrim);
      if (this.readerSettingsScrim != null) {
         // 点遮罩收起面板：与「点正文收面板」（pageTouch 里的 gestureConsumedByPanel）同一语义，
         // 只是遮罩把触摸截在正文之外，免得顺手翻一页
         this.readerSettingsScrim.setOnClickListener((v) -> {
            if (this.readerSettingsVisible) {
               this.toggleReaderSettings();
            }
         });
      }
      this.readerSettingsPanel.post(() -> {
         // gone 的 View 没走过布局，getWidth() 是 0：面板本身 match_parent，按屏宽量即可
         int w = this.readerSettingsPanel.getWidth();
         if (w <= 0) {
            w = this.getResources().getDisplayMetrics().widthPixels;
         }
         this.readerSettingsPanel.measure(MeasureSpec.makeMeasureSpec(w, 1073741824), MeasureSpec.makeMeasureSpec(0, 0));
         int h = this.readerSettingsPanel.getMeasuredHeight();
         int maxH = (int)((float)this.getResources().getDisplayMetrics().heightPixels * 0.5F);
         if (h > maxH) {
            ViewGroup.LayoutParams lp = this.readerSettingsPanel.getLayoutParams();
            lp.height = maxH;
            this.readerSettingsPanel.setLayoutParams(lp);
            this.readerSettingsPanel.measure(MeasureSpec.makeMeasureSpec(w, 1073741824), MeasureSpec.makeMeasureSpec(maxH, 1073741824));
            h = maxH;
         }

         this.readerSettingsPanel.setTranslationY((float)h);
         if (this.readerSettingsVisible) {
            this.readerSettingsPanel.setTranslationY(0.0F);
            this.readerSettingsPanel.setVisibility(0);
         }
      });
      this.setupReaderSettingsPanel();
   }

   private void applyReaderSettings(int level) {
      this.applyWindow();
      this.scheduleSaveSettings();
      if (level != 0) {
         this.pendingLevel = Math.max(this.pendingLevel, level);
         if (this.pendingApply != null) {
            this.applyHandler.removeCallbacks(this.pendingApply);
         }

         this.pendingApply = () -> {
            int lv = this.pendingLevel;
            this.pendingLevel = -1;
            this.pendingApply = null;
            this.dispatchApply(lv);
         };
         this.applyHandler.postDelayed(this.pendingApply, 120L);
      }
   }

   private void dispatchApply(int level) {
      if (this.content != null) {
         if (level == 1) {
            this.applyContentBackground();
         }

         if (level == 3) {
            this.applyMode();
         } else {
            if (this.settings.pageMode == 0) {
               this.injectCss();
            } else if (level == 1) {
               this.refreshPageColors();
            } else {
               // ★先把当前可见页的样式就地刷一遍（refreshPageColors 内部走 applyPageViewTheme，
               //   做的是字号/行距/段距/字体/缩进/颜色/内边距的全套样式）。
               //   分页模式换版式要重建整本页表（几 MB 书是秒级），在此之前屏幕上那几页还是旧字号 ——
               //   用户的原话就是「改了没效果，要等很久或者退出」。就地重刷让改动**立刻可见**，
               //   页表随后在 repaginateAsync 里补齐（或直接从磁盘缓存取回）。
               this.refreshPageColors();
               this.repaginateAsync();
            }

         }
      }
   }

   private void injectCss() {
      if (this.webView != null) {
         String css = this.cssCommon().replace("\\", "\\\\").replace("'", "\\'");
         this.restoreTargetOffset = this.currentCharOffset;
         this.restoreTargetFrac = Math.max(0.0F, Math.min(1.0F, this.currentFrac));
         this.restoring = true;
         this.webView.evaluateJavascript("(function(){var e=document.getElementById('rs');if(e){e.innerHTML='" + css + "';}})();", (ValueCallback)null);
         if (this.settings.pageMode == 0 && this.chunkCount > 0) {
            this.webView.postDelayed(this::remeasureAndRestore, 60L);
         } else {
            this.webView.postDelayed(() -> {
               this.restoring = true;
               this.restoreScrollPosition();
            }, 60L);
            this.webView.postDelayed(() -> {
               this.restoring = true;
               this.restoreScrollPosition();
            }, 400L);
         }

      }
   }

   private void refreshPageColors() {
      if (this.pager != null) {
         View child = this.pager.getChildAt(0);
         if (child instanceof RecyclerView) {
            RecyclerView rv = (RecyclerView)child;

            for(int i = 0; i < rv.getChildCount(); ++i) {
               View v = rv.getChildAt(i);
               if (v instanceof TextView) {
                  this.applyPageViewTheme((TextView)v);
               }
            }

         }
      }
   }

   private void scheduleSaveSettings() {
      if (this.applyHandler == null) {
         this.settings.saveGlobal(this);
      } else {
         if (this.pendingSave != null) {
            this.applyHandler.removeCallbacks(this.pendingSave);
         }

         this.pendingSave = () -> {
            this.pendingSave = null;
            this.settings.saveGlobal(this);
         };
         this.applyHandler.postDelayed(this.pendingSave, 300L);
      }
   }

   private void flushPendingSettings() {
      if (this.applyHandler != null && this.pendingSave != null) {
         this.applyHandler.removeCallbacks(this.pendingSave);
         this.pendingSave = null;
      }

      if (this.settings != null) {
         this.settings.saveGlobal(this);
      }

   }

   private SeekBar.OnSeekBarChangeListener liveSeek(final IntSetter apply, final SeekLabel label) {
      return new SeekBar.OnSeekBarChangeListener() {
         public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
            if (fromUser) {
               apply.set(p);
               EbookReaderActivity.this.showSeekBubble(s, label.fmt(p));
            }

         }

         public void onStartTrackingTouch(SeekBar s) {
            if (EbookReaderActivity.this.seekBubble != null) {
               EbookReaderActivity.this.seekBubble.setVisibility(0);
            }

            EbookReaderActivity.this.showSeekBubble(s, label.fmt(s.getProgress()));
         }

         public void onStopTrackingTouch(SeekBar s) {
            EbookReaderActivity.this.applyReaderSettings(2);
            EbookReaderActivity.this.hideSeekBubble();
         }
      };
   }

   private void showSeekBubble(SeekBar s, String text) {
      if (this.seekBubble != null && this.readerSettingsPanel != null) {
         this.seekBubble.setText(text);
         this.seekBubble.measure(MeasureSpec.makeMeasureSpec(0, 0), MeasureSpec.makeMeasureSpec(0, 0));
         int bw = this.seekBubble.getMeasuredWidth();
         int bh = this.seekBubble.getMeasuredHeight();
         int[] panelLoc = new int[2];
         this.readerSettingsPanel.getLocationInWindow(panelLoc);
         int[] sbLoc = new int[2];
         s.getLocationInWindow(sbLoc);
         int thumbX = sbLoc[0] - panelLoc[0];
         if (s.getThumb() != null) {
            thumbX += s.getThumb().getBounds().centerX();
         }

         float density = this.getResources().getDisplayMetrics().density;
         this.seekBubble.setX((float)thumbX - (float)bw / 2.0F);
         this.seekBubble.setY((float)(sbLoc[1] - panelLoc[1] - bh) - 6.0F * density);
      }
   }

   private void hideSeekBubble() {
      if (this.seekBubble != null) {
         this.seekBubble.setVisibility(8);
      }

   }

   /** 分段控件整组底：面板底上再压一档的填充 + 低对比描边，整组看起来像个凹槽。 */
   private GradientDrawable segGroupBg() {
      float dp = this.getResources().getDisplayMetrics().density;
      GradientDrawable d = new GradientDrawable();
      d.setShape(GradientDrawable.RECTANGLE);
      d.setCornerRadius(10.0F * dp);
      d.setColor(this.panelFill());
      d.setStroke(Math.max(1, Math.round(dp)), this.panelOutline());
      return d;
   }

   /** 分段控件单项底：选中＝主题色实心（配白字），未选中＝透明（边界由整组底给出）。 */
   private GradientDrawable segItemBg(boolean selected) {
      float dp = this.getResources().getDisplayMetrics().density;
      GradientDrawable d = new GradientDrawable();
      d.setShape(GradientDrawable.RECTANGLE);
      d.setCornerRadius(10.0F * dp);
      d.setColor(selected ? this.panelAccent() : Color.TRANSPARENT);
      return d;
   }

   /**
    * 分段控件的选中态：整组里只有一项是主题色实心 + 白字，其余透明 + 主色字。
    * ★必须连文字色一起刷：浅绿底上原来的白字在未选中项里等于看不见。
    */
   private void paintSeg(LinearLayout group, int sel) {
      if (group == null) {
         return;
      }
      int fg = this.panelFg();
      for (int j = 0; j < group.getChildCount(); ++j) {
         View child = group.getChildAt(j);
         child.setBackground(this.segItemBg(false));
         if (child instanceof TextView) {
            ((TextView) child).setTextColor(fg);
         }
      }

      if (sel >= 0 && sel < group.getChildCount()) {
         View child = group.getChildAt(sel);
         child.setBackground(this.segItemBg(true));
         if (child instanceof TextView) {
            ((TextView) child).setTextColor(Color.WHITE);
         }
      }
   }

   private void bindSeg(LinearLayout group, int initial, int level, SegPick cb) {
      for(int i = 0; i < group.getChildCount(); ++i) {
         View b = group.getChildAt(i);
         b.setTag(i);
         b.setOnClickListener((v) -> {
            int idx = (Integer)v.getTag();
            if (level == 3) {
               if (idx == this.settings.pageMode) {
                  return;
               }

               this.beginModeSwitch();
            }

            this.paintSeg(group, idx);
            cb.onPick(idx);
            this.applyReaderSettings(level);
         });
      }

      this.paintSeg(group, initial);
   }

   private void setupReaderSettingsPanel() {
      if (this.readerSettingsPanel != null) {
         this.seekBubble = (TextView)this.readerSettingsPanel.findViewById(R.id.ebook_seek_bubble);
         if (this.settings.theme < 0 || this.settings.theme > 2) {
            this.settings.theme = 0;
         }

         this.sbFont = (SeekBar)this.readerSettingsPanel.findViewById(R.id.ebook_seek_fontsize);
         this.sbLine = (SeekBar)this.readerSettingsPanel.findViewById(R.id.ebook_seek_linespacing);
         this.sbPara = (SeekBar)this.readerSettingsPanel.findViewById(R.id.ebook_seek_paraspacing);
         this.sbIndent = (SeekBar)this.readerSettingsPanel.findViewById(R.id.ebook_seek_indent);
         this.sbMargin = (SeekBar)this.readerSettingsPanel.findViewById(R.id.ebook_seek_margin);
         this.sbBright = (SeekBar)this.readerSettingsPanel.findViewById(R.id.ebook_seek_brightness);
         this.swFollow = (SwitchCompat)this.readerSettingsPanel.findViewById(R.id.ebook_switch_brightness_follow);
         this.swKeep = (SwitchCompat)this.readerSettingsPanel.findViewById(R.id.ebook_switch_keep);
         this.segFont = (LinearLayout)this.readerSettingsPanel.findViewById(R.id.ebook_seg_font);
         this.segTheme = (LinearLayout)this.readerSettingsPanel.findViewById(R.id.ebook_seg_theme);
         this.segPage = (LinearLayout)this.readerSettingsPanel.findViewById(R.id.ebook_seg_pagemode);
         this.segAlign = (LinearLayout)this.readerSettingsPanel.findViewById(R.id.ebook_seg_align);
         this.segTap = (LinearLayout)this.readerSettingsPanel.findViewById(R.id.ebook_seg_tap);
         this.sbAutoSpeed = (SeekBar)this.readerSettingsPanel.findViewById(R.id.ebook_seek_autoscroll_speed);
         this.tvAutoSpeed = (TextView)this.readerSettingsPanel.findViewById(R.id.ebook_auto_speed_value);
         this.sbAutoSpeed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
               int sec = 20 - p;
               if (EbookReaderActivity.this.tvAutoSpeed != null) {
                  EbookReaderActivity.this.tvAutoSpeed.setText(sec + "s/页");
               }

               if (fromUser) {
                  EbookReaderActivity.this.settings.autoScrollIntervalMs = sec * 1000;
                  EbookReaderActivity.this.showSeekBubble(s, sec + "s/页");
               }

            }

            public void onStartTrackingTouch(SeekBar s) {
               if (EbookReaderActivity.this.seekBubble != null) {
                  EbookReaderActivity.this.seekBubble.setVisibility(0);
               }

               EbookReaderActivity.this.showSeekBubble(s, 20 - s.getProgress() + "s/页");
            }

            public void onStopTrackingTouch(SeekBar s) {
               EbookReaderActivity.this.scheduleSaveSettings();
               EbookReaderActivity.this.hideSeekBubble();
            }
         });
         this.sbFont.setMax(20);
         this.sbFont.setOnSeekBarChangeListener(this.liveSeek((p) -> this.settings.fontSize = p + 12, (p) -> p + 12 + " sp"));
         this.sbLine.setMax(10);
         this.sbLine.setOnSeekBarChangeListener(this.liveSeek((p) -> this.settings.lineSpacing = 1.0F + (float)p / 10.0F, (p) -> String.format(Locale.US, "%.1f", 1.0F + (float)p / 10.0F)));
         this.sbPara.setMax(20);
         this.sbPara.setOnSeekBarChangeListener(this.liveSeek((p) -> this.settings.paragraphSpacing = (float)p / 10.0F, (p) -> String.format(Locale.US, "%.1f", (float)p / 10.0F)));
         this.sbIndent.setMax(8);
         this.sbIndent.setOnSeekBarChangeListener(this.liveSeek((p) -> this.settings.firstLineIndent = (float)p / 2.0F, (p) -> String.format(Locale.US, "%.1f 字", (float)p / 2.0F)));
         this.sbMargin.setMax(40);
         this.sbMargin.setOnSeekBarChangeListener(this.liveSeek((p) -> {
            this.settings.marginHorizontal = p;
            this.settings.marginVertical = p;
         }, (p) -> p + " dp"));
         this.sbTopOffset = (SeekBar)this.readerSettingsPanel.findViewById(R.id.ebook_seek_top_offset);
         this.tvTopOffset = (TextView)this.readerSettingsPanel.findViewById(R.id.ebook_top_offset_value);
         this.sbTopOffset.setMax(120);
         this.sbTopOffset.setOnSeekBarChangeListener(this.liveSeek((p) -> {
            this.settings.topOffset = p;
            this.applyContentTopInset();
            if (this.tvTopOffset != null) {
               this.tvTopOffset.setText(p + " dp");
            }

         }, (p) -> p + " dp"));
         this.sbBright.setMax(100);
         this.sbBright.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
               if (fromUser && EbookReaderActivity.this.settings.brightness >= 0.0F) {
                  EbookReaderActivity.this.settings.brightness = (float)p / 100.0F;
                  EbookReaderActivity.this.showSeekBubble(s, p + "%");
               }

            }

            public void onStartTrackingTouch(SeekBar s) {
               if (EbookReaderActivity.this.settings.brightness >= 0.0F && EbookReaderActivity.this.seekBubble != null) {
                  EbookReaderActivity.this.seekBubble.setVisibility(0);
               }

               if (EbookReaderActivity.this.settings.brightness >= 0.0F) {
                  EbookReaderActivity.this.showSeekBubble(s, s.getProgress() + "%");
               }

            }

            public void onStopTrackingTouch(SeekBar s) {
               EbookReaderActivity.this.applyReaderSettings(0);
               EbookReaderActivity.this.hideSeekBubble();
            }
         });
         this.swFollow.setOnCheckedChangeListener((v, c) -> {
            if (!this.syncingPanel) {
               if (c) {
                  this.settings.brightness = -1.0F;
               } else {
                  this.settings.brightness = (float)this.sbBright.getProgress() / 100.0F;
               }

               this.sbBright.setEnabled(!c);
               this.applyReaderSettings(0);
            }
         });
         this.swKeep.setOnCheckedChangeListener((v, c) -> {
            if (!this.syncingPanel) {
               this.settings.keepScreenOn = c;
               this.applyReaderSettings(0);
            }
         });
         this.bindSeg(this.segFont, this.settings.fontType, 2, (idx) -> this.settings.fontType = idx);
         this.bindSeg(this.segTheme, this.settings.theme, 1, (idx) -> this.settings.theme = idx);
         this.bindSeg(this.segPage, this.settings.pageMode, 3, (idx) -> this.settings.pageMode = idx);
         this.bindSeg(this.segAlign, this.settings.textAlign, 2, (idx) -> this.settings.textAlign = idx);
         this.bindSeg(this.segTap, this.settings.tapPageTurn, 0, (idx) -> this.settings.tapPageTurn = idx);
         // 面板首次构建即上色：布局里给的是深色兜底值，露脸前必须换成淡绿 + 深字
         this.applySettingsPanelTheme();
      }
   }

   /**
    * 阅读设置面板的配色（淡绿底 + 深字），随阅读主题重刷。
    *
    * <p>★面板在布局里是一堆写死 {@code @color/white} 的 TextView / Button（原先配深灰底），
    * 只把背景换成淡绿就成了「白字白底」。所以这里必须把文字、滑块、开关、分段组、
    * 数值气泡**一起**刷一遍，不能只改根容器背景。</p>
    */
   private void applySettingsPanelTheme() {
      if (this.readerSettingsPanel == null) {
         return;
      }
      final float dp = this.getResources().getDisplayMetrics().density;
      this.readerSettingsPanel.setBackground(this.panelShape(true));

      // ① 文字：整棵树递归刷成主色；随后「数值」与「选中态」再各自覆盖一档
      this.paintPanelTexts(this.readerSettingsPanel);

      // ② 顶部拖拽手柄
      View grip = this.readerSettingsPanel.findViewById(R.id.ebook_panel_grip);
      if (grip != null) {
         GradientDrawable g = new GradientDrawable();
         g.setShape(GradientDrawable.RECTANGLE);
         g.setCornerRadius(2.0F * dp);
         g.setColor(this.panelOutline());
         grip.setBackground(g);
      }

      // ③ 分段组：整组底 + 选中态（paintSeg 同时负责项底与文字色）
      for (LinearLayout seg : new LinearLayout[]{this.segFont, this.segTheme, this.segPage,
              this.segAlign, this.segTap}) {
         if (seg != null) {
            seg.setBackground(this.segGroupBg());
         }
      }
      this.paintSeg(this.segFont, this.settings.fontType);
      this.paintSeg(this.segTheme, this.settings.theme);
      this.paintSeg(this.segPage, this.settings.pageMode);
      this.paintSeg(this.segAlign, this.settings.textAlign);
      this.paintSeg(this.segTap, this.settings.tapPageTurn);

      // ④ 数值类文字弱化一档，不与左侧标签抢注意力
      if (this.tvTopOffset != null) {
         this.tvTopOffset.setTextColor(this.panelFgSub());
      }
      if (this.tvAutoSpeed != null) {
         this.tvAutoSpeed.setTextColor(this.panelFgSub());
      }

      // ⑤ 滑块 / 开关：白色拇指在淡绿底上等于消失，必须换深绿（夜间给浅绿）
      for (SeekBar sb : new SeekBar[]{this.sbFont, this.sbLine, this.sbPara, this.sbIndent,
              this.sbMargin, this.sbTopOffset, this.sbBright, this.sbAutoSpeed}) {
         this.applyPanelSeekTheme(sb);
      }
      this.applyPanelSwitchTheme(this.swFollow);
      this.applyPanelSwitchTheme(this.swKeep);

      // ⑥ 拖动数值气泡：主题色实心 + 白字（与听书面板的实心主按钮同款）
      if (this.seekBubble != null) {
         GradientDrawable bub = new GradientDrawable();
         bub.setShape(GradientDrawable.RECTANGLE);
         bub.setCornerRadius(8.0F * dp);
         bub.setColor(this.panelAccent());
         this.seekBubble.setBackground(bub);
         this.seekBubble.setTextColor(Color.WHITE);
      }

      // ⑦ 遮罩底色也要跟手：panelScrim() 原本只在 showSettingsScrim() 的展开分支取一次，
      //   面板开着切「日间→夜间」时面板立刻变墨绿、遮罩却还压着上一次展开时的「淡绿 30%」，
      //   要收起再展开才刷新（切自定义底色同理）。这里只补展开态，收起时遮罩是 GONE 且正在走
      //   淡出复位流程，不去动它。
      if (this.readerSettingsScrim != null && this.readerSettingsVisible) {
         this.readerSettingsScrim.setBackgroundColor(this.panelScrim());
      }
   }

   /** 递归把容器内所有 TextView（含 Button / SwitchCompat）的文字刷成弹层主色。 */
   private void paintPanelTexts(View root) {
      if (root == null) {
         return;
      }
      if (root instanceof TextView) {
         ((TextView) root).setTextColor(this.panelFg());
      }
      if (root instanceof ViewGroup) {
         ViewGroup g = (ViewGroup) root;
         for (int i = 0; i < g.getChildCount(); ++i) {
            this.paintPanelTexts(g.getChildAt(i));
         }
      }
   }

   /** 滑块配色：进度=主题绿，轨道/已滑过部分=低对比主色，拇指在浅底上给深绿、夜间给浅绿。 */
   private void applyPanelSeekTheme(SeekBar sb) {
      if (sb == null) {
         return;
      }
      boolean dark = this.panelDark();
      sb.setProgressTintList(ColorStateList.valueOf(
              Color.parseColor(dark ? "#66BB6A" : "#4CAF50")));
      sb.setProgressBackgroundTintList(ColorStateList.valueOf(this.panelOutline()));
      sb.setThumbTintList(ColorStateList.valueOf(
              Color.parseColor(dark ? "#DCE8DC" : "#2E7D32")));
   }

   /** 开关配色：与分段控件的选中态同一套——开＝主题色，关＝低对比主色。 */
   private void applyPanelSwitchTheme(SwitchCompat sw) {
      if (sw == null) {
         return;
      }
      boolean dark = this.panelDark();
      int[][] states = new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}};
      int[] thumbs = new int[]{Color.WHITE, Color.parseColor(dark ? "#7E8E7E" : "#F2F8F2")};
      int[] tracks = new int[]{this.panelAccent(), this.panelOutline()};
      sw.setThumbTintList(new ColorStateList(states, thumbs));
      sw.setTrackTintList(new ColorStateList(states, tracks));
   }

   /**
    * 设置面板的正文遮罩显隐。
    *
    * <p>面板是 Activity 内的覆盖层、不是 Dialog，拿不到系统的 dim，所以自己贴一层
    * 「可点即收」的半透明遮罩，视觉上与听书面板的 {@code dim 0.32} 一致。</p>
    *
    * <p>★必须与面板同时显隐：常驻的 clickable 遮罩会吃掉所有点击 / 横滑手势，
    * 翻页与唤出顶/底栏全部失效，看起来就是「阅读器卡死了」。</p>
    *
    * <p>★clickable 的时序也是显隐的一部分：收起时「先摘 clickable、再启动淡出」（不能等
    * {@code withEndAction}），否则 180ms 淡出期间遮罩仍在吃事件、监听器却已因
    * {@code readerSettingsVisible == false} 空转，用户「刚收面板就点正文翻页」的那一下会丢失；
    * 展开时则要先 {@code setClickable(true)} 再显示，保证展开态点遮罩仍能收起面板。</p>
    */
   private void showSettingsScrim(boolean show) {
      if (this.readerSettingsScrim == null) {
         return;
      }
      final View scrim = this.readerSettingsScrim;
      scrim.animate().cancel();
      if (show) {
         scrim.setBackgroundColor(this.panelScrim());
         scrim.setAlpha(0.0F);
         // 展开态恢复可点：点遮罩＝收起面板（淡出时被摘掉，这里必须补回来）
         scrim.setClickable(true);
         scrim.setVisibility(View.VISIBLE);
         scrim.animate().alpha(1.0F).setDuration(180L)
                 .setInterpolator(new AccelerateDecelerateInterpolator()).start();
      } else {
         // ★先摘 clickable、再启动淡出动画 —— 顺序不能反，也不能挪进 withEndAction：
         //   淡出这 180ms 里遮罩仍是 VISIBLE，此时 readerSettingsVisible 已经被 toggleReaderSettings()
         //   翻成 false，监听器里的 `if (readerSettingsVisible)` 会直接空转。用户「刚点收起、
         //   立刻点正文想翻页/唤栏」的那一下就会被一块「看得见已经不拦事、实际还在吃事件」的
         //   透明遮罩无声吃掉。setClickable(false) 后 View.onTouchEvent 直接返回 false，
         //   事件继续下发给正文，翻页照常。
         scrim.setClickable(false);
         scrim.animate().alpha(0.0F).setDuration(180L)
                 .setInterpolator(new AccelerateDecelerateInterpolator())
                 .withEndAction(() -> {
                    // 淡出途中又被展开（连点设置按钮）：alpha/cancel 由 show 分支接管，这里什么都不做
                    if (EbookReaderActivity.this.readerSettingsVisible) {
                       return;
                    }
                    // 回到干净初态：GONE + 全不透明 + 无位移 + 不可点，
                    // 下一次展开不会继承半透明 / 偏移 / 可点这些中间态
                    scrim.setVisibility(View.GONE);
                    scrim.setAlpha(1.0F);
                    scrim.setTranslationX(0.0F);
                    scrim.setTranslationY(0.0F);
                    scrim.setClickable(false);
                 }).start();
      }
   }

   private void syncReaderSettingsPanel() {
      if (this.readerSettingsPanel != null && this.sbFont != null) {
         if (this.settings.theme < 0 || this.settings.theme > 2) {
            this.settings.theme = 0;
         }

         this.syncingPanel = true;

         try {
            this.sbFont.setProgress(this.settings.fontSize - 12);
            this.sbLine.setProgress((int)((this.settings.lineSpacing - 1.0F) * 10.0F));
            this.sbPara.setProgress((int)(this.settings.paragraphSpacing * 10.0F));
            this.sbIndent.setProgress(Math.round(this.settings.firstLineIndent * 2.0F));
            this.sbMargin.setProgress(this.settings.marginHorizontal);
            this.sbTopOffset.setProgress(this.settings.topOffset);
            if (this.tvTopOffset != null) {
               this.tvTopOffset.setText(this.settings.topOffset + " dp");
            }

            this.sbBright.setProgress((int)(this.settings.brightness < 0.0F ? 80.0F : this.settings.brightness * 100.0F));
            this.swFollow.setChecked(this.settings.brightness < 0.0F);
            this.sbBright.setEnabled(this.settings.brightness >= 0.0F);
            this.swKeep.setChecked(this.settings.keepScreenOn);
            int sec = Math.max(1, Math.min(20, this.settings.autoScrollIntervalMs / 1000));
            this.sbAutoSpeed.setProgress(20 - sec);
            if (this.tvAutoSpeed != null) {
               this.tvAutoSpeed.setText(sec + "s/页");
            }
         } finally {
            this.syncingPanel = false;
         }

         this.paintSeg(this.segFont, this.settings.fontType);
         this.paintSeg(this.segTheme, this.settings.theme);
         this.paintSeg(this.segPage, this.settings.pageMode);
         this.paintSeg(this.segAlign, this.settings.textAlign);
         this.paintSeg(this.segTap, this.settings.tapPageTurn);
      }
   }

   private long autoInterval() {
      return (long)Math.max(1000, Math.min(20000, this.settings.autoScrollIntervalMs));
   }

   private void toggleAutoScroll() {
      this.autoScrolling = !this.autoScrolling;
      if (this.autoScrolling) {
         this.autoRunnable = new Runnable() {
            public void run() {
               if (EbookReaderActivity.this.autoScrolling) {
                  if (EbookReaderActivity.this.settings.pageMode == 1) {
                     // ★页表未就绪时既不能判「已到末页」（会把自动滚屏误关），也不能直接访问
                     //   pageStartChars（此时可能为 null → NPE）。等下一轮再看，期间倒计时照走。
                     List<Integer> starts = EbookReaderActivity.this.pageStartChars;
                     if (starts == null || starts.isEmpty() || EbookReaderActivity.this.pager == null) {
                        EbookReaderActivity.this.autoNextAt = System.currentTimeMillis() + EbookReaderActivity.this.autoInterval();
                        EbookReaderActivity.this.autoHandler.postDelayed(this, EbookReaderActivity.this.autoInterval());
                        return;
                     }

                     int next = EbookReaderActivity.this.pager.getCurrentItem() + 1;
                     if (next < starts.size()) {
                        // 先记下「这一翻是自动翻、翻到哪一页」，再翻：onPageSelected 会紧接着回调，
                        // 它靠这两个值认出「是自己翻的」而不去重复重置计时。
                        EbookReaderActivity.this.autoTurnAtMs = System.currentTimeMillis();
                        EbookReaderActivity.this.autoTurnItem = next;
                        EbookReaderActivity.this.pager.setCurrentItem(next, true);
                        // 翻页后倒计时从满格重新开始（倒计时弹框的数据源就是这个时刻）
                        EbookReaderActivity.this.autoNextAt = System.currentTimeMillis() + EbookReaderActivity.this.autoInterval();
                        EbookReaderActivity.this.autoHandler.postDelayed(this, EbookReaderActivity.this.autoInterval());
                     } else {
                        // 翻到末页：走统一收尾（图标 + 底部倒计时弹框一起复位）
                        EbookReaderActivity.this.stopAutoScroll();
                     }
                  } else {
                     // webView 为 null（applyMode 重建途中）时只续排、不滚动，视图回来即自动接上
                     if (EbookReaderActivity.this.webView != null) {
                        int speed = EbookReaderActivity.this.autoScrollTickPx();
                        EbookReaderActivity.this.webView.scrollBy(0, speed);
                     }

                     EbookReaderActivity.this.autoHandler.postDelayed(this, AUTO_SCROLL_TICK_MS);
                  }

               }
            }
         };
         // 分页模式：首屏也是「一个间隔之后」才翻，先把下次翻页时刻排上，倒计时才有起点
         this.autoNextAt = this.settings.pageMode == 1 ? System.currentTimeMillis() + this.autoInterval() : 0L;
         this.autoHandler.postDelayed(this.autoRunnable, this.settings.pageMode == 1 ? this.autoInterval() : AUTO_SCROLL_TICK_MS);
         this.setAutoScrollIcon(true);
         this.showCountdown();
         FileUtils.makeText(this, "自动滚屏开启");
      } else {
         this.stopAutoScroll();
         FileUtils.makeText(this, "自动滚屏关闭");
      }

   }

   /** 自动滚屏的统一收尾（手动关闭 / 翻到末页 / onPause 都走这里）：图标与底部倒计时行必须同步复位。 */
   private void stopAutoScroll() {
      this.autoScrolling = false;
      this.autoNextAt = 0L;
      this.autoTurnAtMs = 0L;
      this.autoTurnItem = -1;
      this.setAutoScrollIcon(false);
      this.hideCountdown();
   }

   /**
    * pager 翻到某一页。**只有分页模式**需要在这里做文章：自动翻页开着时，用户手动翻页
    * （横滑 / 点击左右 / 目录跳转 / 进度条拖到某页 / 上下一章）都得让倒计时重新从满格开始 ——
    * 否则刚翻完一页，倒计时还接着上一页的余量走，下一翻就贴着用户的手发生。
    * <p>滚动模式没有离散翻页点，倒计时是「按当前滚动位置算到下一屏边界」的派生值，
    * 用户手动滚完那一刻它就自己变成新的剩余量，不需要也不应该在这里重置。</p>
    */
   private void onPagerPageSelected(int position) {
      boolean selfTurn = this.autoTurnAtMs != 0L && position == this.autoTurnItem
              && System.currentTimeMillis() - this.autoTurnAtMs < AUTO_TURN_SELF_WINDOW_MS;
      this.autoTurnAtMs = 0L;
      this.autoTurnItem = -1;
      if (selfTurn) return;      // 自动翻页自身的回调：排期时已重置过计时
      this.clearAllPageSelections();   // 翻页后旧页选区一律失效（含自动翻页）
      this.restartAutoCountdown(position);
      this.onTtsPageTurnedByUser(position);
   }

   /**
    * 把「下一次自动翻页」整体推到 <b>一个完整间隔</b>之后：已排上的那次翻页必须撤掉重排，
    * 只改 {@link #autoNextAt} 是不够的 —— 翻页由 postDelayed 的 autoRunnable 驱动，
    * 不重排就会出现「倒计时刚回到满格、页面却按旧排期提前翻走」。
    */
   private void restartAutoCountdown(int position) {
      if (!this.autoScrolling || this.settings.pageMode != 1) return;
      if (this.autoHandler == null || this.autoRunnable == null) return;
      this.autoHandler.removeCallbacks(this.autoRunnable);
      this.autoNextAt = System.currentTimeMillis() + this.autoInterval();
      this.autoHandler.postDelayed(this.autoRunnable, this.autoInterval());
      // 强制下一跳（≤COUNTDOWN_TICK_MS）无条件重写文本：复位后的满格数字要立刻可见
      this.lastCountdownText = null;
      if (PERF_LOG) Log.d("EbookPerf", "AUTO_RESET page=" + position + " interval=" + this.autoInterval());
   }

   /**
    * 滚动模式每个 tick 滚过的**设备像素**（与原实现等价：240000/interval × 40/1000 = 9600/interval）。
    * 自动滚屏的推进与顶部页码（scrollCurrentPage）都按这一个步长推，别在别处各算一套 ——
    * 两套换算的整数取整误差会累积成「差半行」。
    */
   private int autoScrollTickPx() {
      return (int)Math.max(1L, (long)AUTO_SCROLL_SPEED_BASE * AUTO_SCROLL_TICK_MS / this.autoInterval());
   }

   /** 显示底部提示弹出框并启动刷新（重复调用只重启计时，不会叠出多个句柄）。 */
   private void showCountdown() {
      if (this.footerCountdown == null) return;
      this.hideCountdownTick();
      // 先填好文本再显示：否则会先弹出一个空框、200ms 后才出现数字
      String text = this.countdownText();
      this.lastCountdownText = text;
      this.footerCountdown.setText(text);
      this.footerCountdown.setVisibility(0);
      this.countdownRunnable = new Runnable() {
         public void run() {
            if (!EbookReaderActivity.this.autoScrolling) {
               EbookReaderActivity.this.hideCountdown();
               return;
            }

            String text = EbookReaderActivity.this.countdownText();
            // 200ms 一跳、而显示只到秒级：文本没变就别 setText（相同文本也要走一遍重排）
            if (EbookReaderActivity.this.footerCountdown != null && !text.equals(EbookReaderActivity.this.lastCountdownText)) {
               EbookReaderActivity.this.lastCountdownText = text;
               EbookReaderActivity.this.footerCountdown.setText(text);
            }

            if (EbookReaderActivity.this.autoHandler != null) {
               EbookReaderActivity.this.autoHandler.postDelayed(this, COUNTDOWN_TICK_MS);
            }
         }
      };
      this.autoHandler.post(this.countdownRunnable);
   }

   /** 隐藏底部倒计时行（摘掉刷新句柄 + 复位置空文本）。 */
   private void hideCountdown() {
      this.hideCountdownTick();
      this.lastCountdownText = null;
      if (this.footerCountdown != null) {
         this.footerCountdown.setVisibility(8);
      }
   }

   private void hideCountdownTick() {
      if (this.autoHandler != null && this.countdownRunnable != null) {
         this.autoHandler.removeCallbacks(this.countdownRunnable);
      }

      this.countdownRunnable = null;
   }

   /**
    * 底部提示行的文本。两种模式的「有没有下一页」这件事本身不一样，所以报的东西也不一样：
    * - 分页模式：有离散的翻页点，报「还差几秒翻页」（autoNextAt 由 toggleAutoScroll / autoRunnable 排期）。
    * - 连续滚动模式：内容是**连续滚**过去的，根本不存在「下一页」这个概念，
    *   也就没有倒计时可言，只报状态「自动阅读中」。
    *   （早先这里按「一屏 = 一页」折算出一个倒数，与用户看到的「一直在滚、并没有翻页」对不上，已去掉。）
    */
   private String countdownText() {
      if (this.settings.pageMode != 1) {
         return "自动阅读中";
      }

      if (this.autoNextAt == 0L) {
         // 自愈：自动滚屏途中切回分页模式时没人排过期，就地补一次
         this.autoNextAt = System.currentTimeMillis() + this.autoInterval();
      }

      long ms = this.autoNextAt - System.currentTimeMillis();
      if (ms < 0L) ms = 0L;
      int sec = (int)Math.ceil((double)ms / 1000.0);
      return sec + " 秒后翻页";
   }

   private void setAutoScrollIcon(boolean on) {
      if (this.autoScrollBtn != null) {
         this.autoScrollBtn.setImageResource(on ? R.drawable.ebook_ic_pause : R.drawable.ebook_ic_autoscroll);
      }

   }

   private void applyWindow() {
      WindowManager.LayoutParams lp = this.getWindow().getAttributes();
      lp.screenBrightness = this.settings.brightness < 0.0F ? -1.0F : this.settings.brightness;
      this.getWindow().setAttributes(lp);
      if (this.settings.keepScreenOn) {
         this.getWindow().addFlags(128);
      } else {
         this.getWindow().clearFlags(128);
      }

   }

   private long loadReadMs() {
      return this.getSharedPreferences("ebook_stats", 0).getLong("ms_" + this.bookPath.hashCode(), 0L);
   }

   private void saveReadMs(long ms) {
      this.getSharedPreferences("ebook_stats", 0).edit().putLong("ms_" + this.bookPath.hashCode(), ms).apply();
   }

   protected void onPause() {
      this.cancelPageLongPress();
      this.pageLongPressFired = false;
      this.clearAllPageSelections();
      super.onPause();
      this.running = false;
      this.stopAutoScroll();
      this.flushPendingSettings();
      this.readMsTotal += System.currentTimeMillis() - this.readStart;
      this.saveReadMs(this.readMsTotal);
      if (this.book != null) {
         this.lib.markOpened(this.bookPath);
         // ★这本书属于某个分组时，整组的排序键要跟着这条阅读时间走：
         //   建组/拖动会在分组上写下 manualSortTime（手动摆位），它会盖住组内阅读时间，
         //   导致「读了组内的书，分组仍然不动」。这里在读毕时把它清掉，分组即随阅读前移。
         this.lib.touchGroupForBook(this.bookPath);
         if (this.totalChars > 0L) {
            // 续读位置存精确值：插值稳定落后 200~400 字，存它会导致「退出再进来落在看到的那行之前/之后几行」
            this.lib.updateProgress(this.bookPath, this.currentPageStartOffset(), this.totalChars, this.content == null ? this.book.getChapterCount() : this.content.chapters.size());
         } else {
            // 还没解析出字数（大书解析中退出 / 解析失败）：进度无从存起，但「最后打开时间」别丢 ——
            // markOpened 现在只改内存，这里补一次落盘，免得冷启动后最近阅读排序退回旧值
            this.lib.flushOpened();
         }
      }

   }

   protected void onDestroy() {
      // ★只摘回调和关面板，**不停听书** —— 退出阅读页后还要在后台继续听
      if (this.ttsSession != null) {
         this.ttsSession.removeCallback(this.ttsCallback);
      }
      if (this.ttsDialog != null) {
         try {
            if (this.ttsDialog.isShowing()) this.ttsDialog.dismiss();
         } catch (Exception e) {
            Log.e(TAG, "关闭听书面板失败", e);
         }
         this.ttsDialog = null;
      }
      super.onDestroy();
   }

   protected void onResume() {
      super.onResume();
      this.readStart = System.currentTimeMillis();
      if (this.running) {
         this.startProgressLoop();
      }
      // 后台可能已经开念、也可能在通知栏里被结束了：回来时按会话真实状态重刷浮窗
      this.refreshTtsFloat();
   }

   public void onBackPressed() {
      if (this.readerSettingsVisible) {
         this.toggleReaderSettings();
      } else {
         super.onBackPressed();
      }
   }

   private void applyPageViewTheme(TextView tv) {
      float density = this.getResources().getDisplayMetrics().density;
      tv.setTextSize(0, (float)this.settings.fontSize * density);
      tv.setTypeface(this.resolveTypeface(this.settings.fontType));
      tv.setTextColor(Color.parseColor(this.themeText()));
      tv.setBackgroundColor(Color.parseColor(this.themeBg()));
      tv.setLineSpacing(this.settings.paragraphSpacing * (float)this.settings.fontSize * density, this.settings.lineSpacing);
      int padX = (int)((float)this.settings.marginHorizontal * density);
      int padY = (int)((float)this.settings.marginVertical * density);
      tv.setPadding(padX, padY, padX, padY);
      if (this.settings.textAlign == 2) {
         tv.setGravity(8388661);
         tv.setJustificationMode(0);
      } else {
         tv.setGravity(8388659);
         tv.setJustificationMode(this.settings.textAlign == 1 && VERSION.SDK_INT >= 26 ? 1 : 0);
      }

   }

   private static class PageMetrics {
      float density;
      int fontSize;
      int fontType;
      float lineSpacing;
      float paragraphSpacing;
      float firstLineIndent;
      int textAlign;

      private PageMetrics() {
      }
   }

   private class TocAdapter extends BaseAdapter implements Filterable {
      private final int cur;
      private final List<String> full;
      private List<String> shown;
      private TocItemClick onItem;

      TocAdapter(Context c, List<String> data, int curIdx) {
         this.cur = curIdx;
         this.full = data;
         this.shown = new ArrayList(data);
      }

      void setItemClickListener(TocItemClick l) {
         this.onItem = l;
      }

      public int getCount() {
         return this.shown.size();
      }

      public String getItem(int p) {
         return (String)this.shown.get(p);
      }

      public long getItemId(int p) {
         return (long)p;
      }

      public View getView(int position, View convertView, ViewGroup parent) {
         if (convertView == null) {
            convertView = EbookReaderActivity.this.getLayoutInflater().inflate(R.layout.dialog_glass_list_item_compact, parent, false);
         }

         // 正文 TextView 的 id 是 item_text；曾误写成 item_index（那是 item_reorder.xml 的 id，
         // 编译能过但运行时 findViewById 返回 null → setText 直接空指针）
         TextView t = (TextView)convertView.findViewById(R.id.item_text);
         int fullIndex = this.full.indexOf(this.shown.get(position));
         boolean isCur = fullIndex == this.cur;
         if (t != null) {
            t.setText((CharSequence)this.shown.get(position));
            t.setTextColor(isCur ? EbookReaderActivity.this.panelAccentText()
                    : EbookReaderActivity.this.panelFg());
            t.setTypeface(t.getTypeface(), isCur ? 1 : 0);
         }
         // 本列表用背景色标记当前章，不需要布局里的单选圆点，隐藏掉以保持原观感
         View itemRadio = convertView.findViewById(R.id.item_radio);
         if (itemRadio != null) {
            itemRadio.setVisibility(View.GONE);
         }
         // 当前章：用弹层的「压一档」填充色标记（浅底淡绿 / 夜间淡亮），不再按昼夜各写一套
         convertView.setBackgroundColor(isCur ? EbookReaderActivity.this.panelFill() : Color.TRANSPARENT);
         convertView.setOnClickListener((v) -> {
            if (this.onItem != null) {
               this.onItem.onItem(position);
            }

         });
         return convertView;
      }

      public Filter getFilter() {
         return new Filter() {
            protected Filter.FilterResults performFiltering(CharSequence constraint) {
               Filter.FilterResults r = new Filter.FilterResults();
               String q = constraint == null ? "" : constraint.toString().toLowerCase().trim();
               List<String> out;
               if (q.isEmpty()) {
                  out = new ArrayList(TocAdapter.this.full);
               } else {
                  out = new ArrayList();

                  for(String s : TocAdapter.this.full) {
                     if (s.toLowerCase().contains(q)) {
                        out.add(s);
                     }
                  }
               }

               r.values = out;
               r.count = out.size();
               return r;
            }

            protected void publishResults(CharSequence constraint, Filter.FilterResults results) {
               TocAdapter.this.shown = (List)results.values;
               TocAdapter.this.notifyDataSetChanged();
            }
         };
      }
   }

   private class BookmarkListAdapter extends BaseAdapter implements Filterable {
      private final Context ctx;
      private final List<EbookBookmark> full;
      private List<EbookBookmark> shown;
      private OnDeleteListener delListener;

      BookmarkListAdapter(Context c, List<EbookBookmark> data) {
         this.ctx = c;
         this.full = data;
         this.shown = new ArrayList(data);
      }

      void setOnDeleteListener(OnDeleteListener l) {
         this.delListener = l;
      }

      void removeItem(EbookBookmark b) {
         this.shown.remove(b);
         this.notifyDataSetChanged();
      }

      void refresh() {
         this.shown = new ArrayList(this.full);
         this.notifyDataSetChanged();
      }

      public int getCount() {
         return this.shown.size();
      }

      public EbookBookmark getItem(int p) {
         return (EbookBookmark)this.shown.get(p);
      }

      public long getItemId(int p) {
         return (long)p;
      }

      public View getView(int position, View convertView, ViewGroup parent) {
         if (convertView == null) {
            convertView = EbookReaderActivity.this.getLayoutInflater().inflate(R.layout.ebook_bookmark_row, parent, false);
         }

         EbookBookmark b = (EbookBookmark)this.shown.get(position);
         TextView title = (TextView)convertView.findViewById(R.id.ebook_bm_title);
         TextView note = (TextView)convertView.findViewById(R.id.ebook_bm_note);
         ImageButton del = (ImageButton)convertView.findViewById(R.id.ebook_bm_delete);
         String name = b.name != null && !b.name.isEmpty() ? b.name : (b.chapterTitle != null ? b.chapterTitle : "");
         title.setText(name);
         if (b.chapterTitle != null && !b.chapterTitle.isEmpty() && !b.chapterTitle.equals(name)) {
            note.setVisibility(0);
            note.setText(b.chapterTitle);
         } else {
            note.setVisibility(8);
         }

         // 行内文字跟弹层的淡绿底走（浅底深字 / 夜间浅字），删除图标同一次级色
         title.setTextColor(EbookReaderActivity.this.panelFg());
         note.setTextColor(EbookReaderActivity.this.panelFgSub());
         del.setColorFilter(EbookReaderActivity.this.panelFgSub());
         del.setOnClickListener((v) -> {
            if (this.delListener != null) {
               this.delListener.onDelete(b);
            }

         });
         return convertView;
      }

      public Filter getFilter() {
         return new Filter() {
            protected Filter.FilterResults performFiltering(CharSequence constraint) {
               Filter.FilterResults r = new Filter.FilterResults();
               String q = constraint == null ? "" : constraint.toString().toLowerCase().trim();
               List<EbookBookmark> out;
               if (q.isEmpty()) {
                  out = new ArrayList(BookmarkListAdapter.this.full);
               } else {
                  out = new ArrayList();

                  for(EbookBookmark b : BookmarkListAdapter.this.full) {
                     String t = (b.name == null ? "" : b.name) + (b.chapterTitle == null ? "" : b.chapterTitle) + (b.note == null ? "" : b.note);
                     if (t.toLowerCase().contains(q)) {
                        out.add(b);
                     }
                  }
               }

               r.values = out;
               r.count = out.size();
               return r;
            }

            protected void publishResults(CharSequence constraint, Filter.FilterResults results) {
               BookmarkListAdapter.this.shown = (List)results.values;
               BookmarkListAdapter.this.notifyDataSetChanged();
            }
         };
      }
   }

   /**
    * 把第 pos 页的正文写进 TextView，含章节头样式与听书高亮。
    *
    * <p>★为什么从 onBindViewHolder 里抽出来：听书每换一句都要重画「当前页」的高亮，
    * 走 notifyItemChanged 会触发 ItemAnimator 的 cross-fade（新旧 ViewHolder 各画一遍），
    * 一句一闪，看起来像整页在抖。直接对已绑定的 ViewHolder 重设文本没有动画，最稳。
    */
   private void bindPageText(TextView tv, int pos) {
      if (this.content == null || this.content.fullText == null
              || this.pageStartChars == null || pos < 0 || pos >= this.pageStartChars.size()) {
         tv.setText("");
         return;
      }
      int start = (Integer)this.pageStartChars.get(pos);
      int end = pos + 1 < this.pageStartChars.size()
              ? (Integer)this.pageStartChars.get(pos + 1) : this.content.fullText.length();
      end = Math.min(end, this.content.fullText.length());
      start = Math.max(0, Math.min(start, end));
      String pageText = this.content.fullText.substring(start, end);
      int spanStart = 0;
      if (start > 0 && this.content.fullText.charAt(start - 1) != '\n') {
         int nl = pageText.indexOf(10);
         spanStart = nl < 0 ? -1 : nl + 1;
      }

      CharSequence pageSrc = applyChapterHeads(this.withIndent(pageText, spanStart), start, this.chapterHeadCache);
      pageSrc = this.withTtsHighlight(pageSrc, start, end);
      // ★必须显式 BufferType.SPANNABLE：setText(CharSequence) 默认 NORMAL，AOSP 会把
      // SpannableString 经 TextUtils.stringOrSpannedString 降级成 SpannedString ——
      // 章节头 / 听书高亮 span 内容还在，但 setSpan/removeSpan 没了，setPageSelRange 的
      // Spannable 检查每次静默失败 => 长按选字全程无反应（2026-10-21 第三十二轮实锤）。
      tv.setText(pageSrc, android.widget.TextView.BufferType.SPANNABLE);
   }

   /** 本页与「正在念的句子」有交集时，把交集段染上底色；没有交集原样返回。 */
   private CharSequence withTtsHighlight(CharSequence src, int pageStart, int pageEnd) {
      if (src == null || this.ttsSentStart < 0L || this.ttsSentEnd <= this.ttsSentStart) {
         return src;
      }
      int s = (int)Math.max(this.ttsSentStart, (long)pageStart);
      int e = (int)Math.min(this.ttsSentEnd, (long)pageEnd);
      if (e <= s || s < pageStart) return src;
      SpannableString sp = src instanceof SpannableString ? (SpannableString)src : new SpannableString(src);
      int ls = s - pageStart;
      int le = Math.min(e - pageStart, sp.length());
      if (ls < 0 || le <= ls) return sp;
      sp.setSpan(new BackgroundColorSpan(this.ttsHighlightColor()), ls, le, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      return sp;
   }

   /** 高亮底色：主题强调色的 33% 透明版 —— 日夜主题下都不压字。 */
   private int ttsHighlightColor() {
      int accent = this.panelAccent();
      return (accent & 0x00FFFFFF) | 0x55000000;
   }

   private class PageAdapter extends RecyclerView.Adapter<PageAdapter.VH> {
      private PageAdapter() {
      }

      @NonNull
      public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
         TextView tv = new TextView(EbookReaderActivity.this);
         tv.setGravity(8388659);
         tv.setIncludeFontPadding(false);
         tv.setLayoutParams(new ViewGroup.LayoutParams(-1, -1));
         // 自绘选字：系统 setTextIsSelectable 那套（放大镜是 SurfaceControl 窗口、无公开 API
         // 可收，选区高亮还依赖焦点/按压态）已整体弃用 —— 高亮改用 BackgroundColorSpan 自画，
         // 长按由 pageTouch 的 400ms 检测驱动（onPageLongPress）。
         // clickable 是硬前提：onTouchEvent 必须返回 true 消费 DOWN，否则监听器一放行，
         // 后续 MOVE/UP 再也派发不到这个 View（长按与拖选全丢）。
         tv.setTextIsSelectable(false);
         tv.setClickable(true);
         tv.setOnTouchListener(EbookReaderActivity.this.pageTouch);
         return new VH(tv);
      }

      public void onBindViewHolder(@NonNull VH h, int pos) {
         // 重新绑定 = 文本整体换新：旧自绘选区连同 span 一起作废，先收摊再摆
         if (h.tv == EbookReaderActivity.this.pageSelTv) {
            EbookReaderActivity.this.clearPageSelection(h.tv);
         }

         EbookReaderActivity.this.applyPageViewTheme(h.tv);
         // 正文渲染（章节头样式 + 听书高亮）统一走 bindPageText：同一页重画高亮时也复用它，
         // 避免 notifyItemChanged 触发 ItemAnimator 的交叉淡入（每句一次就是满屏闪）
         EbookReaderActivity.this.bindPageText(h.tv, pos);
      }

      public void onViewDetachedFromWindow(@NonNull PageAdapter.VH h) {
         super.onViewDetachedFromWindow(h);
         // 页面被回收 / 滑出可视区 / RV 整体卸载：自绘 span 不随 detach 消失，
         // 当前页正挂着选区时收摊（浮动 UI 挂在内容区，更要一起收）。
         EbookReaderActivity.this.clearTextSelection(h.tv);
      }

      public int getItemCount() {
         return EbookReaderActivity.this.pageStartChars == null ? 0 : EbookReaderActivity.this.pageStartChars.size();
      }

      class VH extends RecyclerView.ViewHolder {
         final TextView tv;

         VH(TextView v) {
            super(v);
            this.tv = v;
         }
      }
   }

   // ===================== 听书（TTS） =====================

   /** 取听书会话（首次调用时创建进程内单例）。 */
   private TtsSession tts() {
      if (this.ttsSession == null) {
         this.ttsSession = TtsSession.get(this);
      }
      return this.ttsSession;
   }

   /**
    * 底栏「听书」入口。
    * 空闲态 → 以**当前阅读位置**为起点开始听书（「从当前页开始听书」）；
    * 播放 / 暂停态 → 只把控制面板调出来，不打断听书。
    */
   private void onTtsButtonClick() {
      TtsSession s = this.tts();
      boolean haveText = this.content != null && !TextUtils.isEmpty(this.content.fullText);
      if (haveText) {
         s.attach(this.bookPath, this.content.fullText,
                 this.book == null ? null : this.book.getTitle());
      }
      // ★点图标只弹面板，**不自动开念**：开始听书必须是用户按「播放」这个明确动作。
      // 「从当前页开始听书」也没有丢 —— 空闲态下播放键就是以当前阅读页为起点（见 onTtsPlayPauseClick）。
      // 正文没解析完时只提示一句；面板照样弹：后台念着回来时正文可能还没就绪，面板必须能控。
      if (s.getState() == TtsSession.STATE_IDLE && !haveText) {
         FileUtils.makeText(this, "正文还没有加载完成，请稍候再试");
      }
      this.showTtsPanel();
   }

   /**
    * Android 13+ 的通知权限。被拒绝**不影响听书** —— 前台服务照常跑，
    * 只是通知栏与锁屏上的播放控制不可见，所以这里不拦流程、也不解释。
    */
   private void requestNotificationPermission() {
      if (VERSION.SDK_INT < 33) return;
      try {
         if (this.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                 == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return;
         }
         this.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
      } catch (Exception e) {
         Log.e(TAG, "申请通知权限失败", e);
      }
   }

   /** 听书控制面板（底部小卡片）。重复调用只刷新内容，不会叠出多个面板。 */
   private void showTtsPanel() {
      if (this.isFinishing()) return;
      if (this.ttsDialog == null) {
         android.app.Dialog d = new android.app.Dialog(this);
         d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
         d.setContentView(R.layout.ebook_dialog_tts);
         android.view.Window w = d.getWindow();
         if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.32F);
            w.setGravity(Gravity.BOTTOM);
         }
         this.bindTtsPanel(d);
         // 兜底：show() 时再刷一次。refreshTtsPanel 有 isShowing() 守卫，
         // 只靠调用顺序容易被后来的改动打回原形，挂个监听更稳（幂等，只是重画）；
         this.ttsDialog = d;
         d.setOnShowListener((dlg) -> this.refreshTtsPanel());
      }
      this.applyTtsPanelTheme();
      if (!this.ttsDialog.isShowing()) {
         this.ttsDialog.show();
         android.view.Window w = this.ttsDialog.getWindow();
         if (w != null) {
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
         }
      }
      // ★刷新必须放在 show() **之后**：refreshTtsPanel() 首行有 isShowing() 守卫，
      // 放在 show() 之前会被直接 return —— 表现就是「第一次打开面板时六档语速一个都不高亮」，
      // 收起再打开也一样，因为每次都是先刷后显。
      this.refreshTtsPanel();
   }

   private void bindTtsPanel(android.app.Dialog d) {
      this.ttsStatusView = (TextView)d.findViewById(R.id.ebook_tts_status);
      this.ttsSentenceView = (TextView)d.findViewById(R.id.ebook_tts_sentence);
      // 引擎起不来时（没装引擎 / 默认引擎是坏的 / 缺中文包）显示直达系统设置的入口
      this.ttsSysView = (TextView)d.findViewById(R.id.ebook_tts_sys);
      if (this.ttsSysView != null) {
         this.ttsSysView.setOnClickListener((v) -> this.openSystemTtsSettings());
      }
      this.ttsPlayView = (TextView)d.findViewById(R.id.ebook_tts_play);
      this.ttsRateChips = new TextView[]{
              (TextView)d.findViewById(R.id.ebook_tts_rate_05),
              (TextView)d.findViewById(R.id.ebook_tts_rate_10),
              (TextView)d.findViewById(R.id.ebook_tts_rate_15),
              (TextView)d.findViewById(R.id.ebook_tts_rate_20),
              (TextView)d.findViewById(R.id.ebook_tts_rate_25),
              (TextView)d.findViewById(R.id.ebook_tts_rate_30)};
      this.ttsVoiceChips = new TextView[]{
              (TextView)d.findViewById(R.id.ebook_tts_voice_0),
              (TextView)d.findViewById(R.id.ebook_tts_voice_1),
              (TextView)d.findViewById(R.id.ebook_tts_voice_2),
              (TextView)d.findViewById(R.id.ebook_tts_voice_3)};

      TextView prev = (TextView)d.findViewById(R.id.ebook_tts_prev);
      if (prev != null) prev.setOnClickListener((v) -> this.tts().prev());
      TextView next = (TextView)d.findViewById(R.id.ebook_tts_next);
      if (next != null) next.setOnClickListener((v) -> this.tts().next());
      if (this.ttsPlayView != null) {
         this.ttsPlayView.setOnClickListener((v) -> this.onTtsPlayPauseClick());
      }
      this.ttsGotoView = (TextView)d.findViewById(R.id.ebook_tts_goto);
      if (this.ttsGotoView != null) {
         this.ttsGotoView.setOnClickListener((v) -> this.jumpToTtsSentence());
      }
      TextView restart = (TextView)d.findViewById(R.id.ebook_tts_restart);
      if (restart != null) {
         restart.setOnClickListener((v) -> this.restartTtsFromHere());
      }
      TextView stop = (TextView)d.findViewById(R.id.ebook_tts_stop);
      if (stop != null) {
         stop.setOnClickListener((v) -> this.stopTts());
      }
      for (int i = 0; i < this.ttsRateChips.length; i++) {
         TextView c = this.ttsRateChips[i];
         if (c == null) continue;
         final float r = TTS_RATES[i];
         c.setOnClickListener((v) -> this.tts().setRate(r));
      }
      // 音色：真正换声在 TtsSession 里做（在播时会重建引擎从当前句重念）
      for (int i = 0; i < this.ttsVoiceChips.length; i++) {
         TextView c = this.ttsVoiceChips[i];
         if (c == null) continue;
         final int p = TTS_VOICES[i];
         c.setOnClickListener((v) -> this.tts().setVoicePreset(p));
      }
   }

   /**
    * 听书面板配色：与设置面板 / 三类弹框同一套淡绿口径（panelBg / panelFg），
    * 卡片底只圆上两角，其它控件沿用统一的按钮 / chip 造型。
    */
   private void applyTtsPanelTheme() {
      if (this.ttsDialog == null) return;
      View root = this.ttsDialog.findViewById(R.id.ebook_tts_panel);
      if (root == null) return;
      final int fg = this.panelFg();
      final int sub = this.panelFgSub();
      final int outline = this.panelOutline();

      // 卡片底：淡绿 + 1dp 低对比描边，只圆上两角（从底部滑出）
      root.setBackground(this.panelShape(true));

      TextView title = (TextView)this.ttsDialog.findViewById(R.id.ebook_tts_title);
      if (title != null) title.setTextColor(fg);
      if (this.ttsStatusView != null) {
         this.ttsStatusView.setTextColor(sub);
      }
      if (this.ttsSentenceView != null) {
         // 句子预览比状态更淡一档，视觉上不抢主状态行
         this.ttsSentenceView.setTextColor(this.panelFgAlpha(0x99));
      }
      TextView stop = (TextView)this.ttsDialog.findViewById(R.id.ebook_tts_stop);
      if (stop != null) stop.setTextColor(this.panelFgAlpha(0xCC));
      if (this.ttsSysView != null) {
         this.ttsSysView.setTextColor(sub);
      }
      // ★「音色」「语速」这两行原来用的是布局里的固定白色，浅底上等于隐形，必须一起主题化
      TextView voiceLabel = (TextView)this.ttsDialog.findViewById(R.id.ebook_tts_voice_label);
      TextView speedLabel = (TextView)this.ttsDialog.findViewById(R.id.ebook_tts_speed_label);
      for (TextView l : new TextView[]{voiceLabel, speedLabel}) {
         if (l == null) continue;
         l.setTextColor(sub);
      }

      TextView prev = (TextView)this.ttsDialog.findViewById(R.id.ebook_tts_prev);
      TextView next = (TextView)this.ttsDialog.findViewById(R.id.ebook_tts_next);
      for (TextView b : new TextView[]{prev, next}) {
         if (b == null) continue;
         b.setTextColor(fg);
         b.setBackground(this.panelButtonBg(false, outline));
      }
      if (this.ttsPlayView != null) {
         this.ttsPlayView.setTextColor(Color.WHITE);
         this.ttsPlayView.setBackground(this.panelButtonBg(true, outline));
      }
      if (this.ttsRateChips != null) {
         for (TextView c : this.ttsRateChips) {
            if (c == null) continue;
            c.setTextColor(fg);
            c.setBackground(this.panelChipBg(false, outline));
         }
      }
      if (this.ttsVoiceChips != null) {
         for (TextView c : this.ttsVoiceChips) {
            if (c == null) continue;
            c.setTextColor(fg);
            c.setBackground(this.panelChipBg(false, outline));
         }
      }
      // 位置类两个按钮与「上/下一句」同一档视觉：描边 + 主题文字色
      TextView gotoBtn = (TextView)this.ttsDialog.findViewById(R.id.ebook_tts_goto);
      TextView restartBtn = (TextView)this.ttsDialog.findViewById(R.id.ebook_tts_restart);
      for (TextView b : new TextView[]{gotoBtn, restartBtn}) {
         if (b == null) continue;
         b.setTextColor(fg);
         b.setBackground(this.panelButtonBg(false, outline));
      }
   }

   /**
    * 弹层主/次按钮底（设置面板、听书、各弹框共用一套造型）。
    * 主按钮＝主题色实心 + 白字，次按钮＝透明 + 1dp 描边 + 主色字，圆角 10dp。
    */
   private GradientDrawable panelButtonBg(boolean primary) {
      return this.panelButtonBg(primary, this.panelOutline());
   }

   private GradientDrawable panelButtonBg(boolean primary, int outline) {
      GradientDrawable d = new GradientDrawable();
      float dp = this.getResources().getDisplayMetrics().density;
      d.setCornerRadius(10.0F * dp);
      if (primary) {
         d.setColor(this.panelAccent());
      } else {
         d.setColor(0);
         d.setStroke(Math.max(1, Math.round(dp)), outline);
      }
      return d;
   }

   /** 弹层胶囊 chip 底（听书语速档位等）：选中＝主题色实心 + 白字，未选中＝透明 + 描边，圆角 16dp。 */
   private GradientDrawable panelChipBg(boolean selected, int outline) {
      GradientDrawable d = new GradientDrawable();
      float dp = this.getResources().getDisplayMetrics().density;
      d.setCornerRadius(16.0F * dp);
      if (selected) {
         d.setColor(this.panelAccent());
      } else {
         d.setColor(0);
         d.setStroke(Math.max(1, Math.round(dp)), outline);
      }
      return d;
   }

   /** 兼容旧调用点：听书按钮底。实现已收敛到 {@link #panelButtonBg(boolean, int)}。 */
   private GradientDrawable ttsButtonBg(boolean primary, int outline) {
      return this.panelButtonBg(primary, outline);
   }

   /** 兼容旧调用点：听书语速 chip 底。实现已收敛到 {@link #panelChipBg(boolean, int)}。 */
   private GradientDrawable ttsChipBg(boolean selected, int outline) {
      return this.panelChipBg(selected, outline);
   }

   // ===================== 听书浮窗 =====================

   /**
    * 浮窗配色：半透明胶囊底 + 淡描边 + 轻阴影，图标随阅读主题染色（叉号用固定警示红）。
    *
    * <p>★底色取「主题底色 + 0xF0 不透明度」：全透明会让正文从图标缝里透出来显得糊，
    * 全不透明又像贴了块补丁；日间是近白、夜间是近黑，跟着正文走才不会在夜里刺眼。
    */
   private void applyTtsFloatTheme() {
      if (this.ttsFloat == null) return;
      final float dp = this.getResources().getDisplayMetrics().density;
      final int bg = Color.parseColor(this.themeBg());
      final int fg = Color.parseColor(this.themeText());
      GradientDrawable pill = new GradientDrawable();
      pill.setShape(GradientDrawable.RECTANGLE);
      // 高 40dp 的胶囊 → 圆角取半高
      pill.setCornerRadius(dp * 20.0F);
      pill.setColor(Color.argb(0xF0, Color.red(bg), Color.green(bg), Color.blue(bg)));
      pill.setStroke(Math.max(1, Math.round(dp * 1.5F)),
              Color.argb(0x4D, Color.red(fg), Color.green(fg), Color.blue(fg)));
      this.ttsFloat.setBackground(pill);
      this.ttsFloat.setElevation(dp * 6.0F);
      if (this.ttsFloatOpen != null) this.ttsFloatOpen.setColorFilter(fg);
      if (this.ttsFloatClose != null) this.ttsFloatClose.setColorFilter(this.panelAccentText());
   }

   /**
    * 浮窗显隐：一场听书里常驻（准备 / 播放 / 暂停都算），会话回到空闲（结束、读完、出错停掉）即收。
    *
    * <p>判据只用会话状态，不看面板是否显示 —— 面板关掉后用户更需要这个入口把面板叫回来。
    */
   private void refreshTtsFloat() {
      if (this.ttsFloat == null) return;
      int st = this.tts().getState();
      boolean show = st == TtsSession.STATE_PREPARING
              || st == TtsSession.STATE_PLAYING
              || st == TtsSession.STATE_PAUSED;
      this.ttsFloat.setVisibility(show ? 0 : 8);
   }

   /** 结束听书：停念 + 释放引擎 + 撤通知与前台服务，面板与浮窗一起收（面板按钮与浮窗叉共用此路）。 */
   private void stopTts() {
      this.tts().stopAll();
      if (this.ttsDialog != null && this.ttsDialog.isShowing()) {
         this.ttsDialog.dismiss();
      }
      this.refreshTtsFloat();
   }

   /** 把会话状态画到面板上：播放/暂停文案、六档语速高亮、当前句预览、按钮可用态。 */
   private void refreshTtsPanel() {
      if (this.ttsDialog == null || !this.ttsDialog.isShowing()) return;
      TtsSession s = this.tts();
      int st = s.getState();
      boolean active = st == TtsSession.STATE_PLAYING || st == TtsSession.STATE_PREPARING;
      if (this.ttsPlayView != null) {
         this.ttsPlayView.setText(active ? "暂停" : "播放");
      }

      final int fg = this.panelFg();
      final int outline = this.panelOutline();
      float rate = s.getRate();
      if (this.ttsRateChips != null) {
         for (int i = 0; i < this.ttsRateChips.length; i++) {
            TextView c = this.ttsRateChips[i];
            if (c == null) continue;
            boolean sel = Math.abs(rate - TTS_RATES[i]) < 0.01F;
            c.setBackground(this.ttsChipBg(sel, outline));
            c.setTextColor(sel ? Color.WHITE : fg);
         }
      }
      if (this.ttsVoiceChips != null) {
         int preset = s.getVoicePreset();
         for (int i = 0; i < this.ttsVoiceChips.length; i++) {
            TextView c = this.ttsVoiceChips[i];
            if (c == null) continue;
            boolean sel = preset == TTS_VOICES[i];
            c.setBackground(this.ttsChipBg(sel, outline));
            c.setTextColor(sel ? Color.WHITE : fg);
         }
      }

      if (this.ttsStatusView != null) {
         int pct = s.getPercent();
         String text;
         boolean errorLine = false;
         if (st == TtsSession.STATE_PREPARING) {
            text = "正在准备语音…";
         } else if (st == TtsSession.STATE_PLAYING) {
            text = "正在听书 · " + pct + "%";
         } else if (st == TtsSession.STATE_PAUSED) {
            text = "已暂停 · " + pct + "%";
         } else {
            // ★空闲态优先显示上一次的失败原因：否则引擎起不来时面板只会写「未开始」，
            // 用户看到的是一个「点了没反应」的卡片，完全不知道要去哪里修
            String err = s.getLastError();
            errorLine = !TextUtils.isEmpty(err);
            text = errorLine ? err : "未开始 · 点「播放」从当前位置听书";
         }
         // ★正常态锁死一行：只有失败原因（可能两三十字）才放开到 3 行。
         //   否则「1 行 ↔ 2 行」会让底部弹层每点一次播放/暂停就上下跳一下。
         //   ★setMaxLines 内部无等值判断，每次都 requestLayout —— 必须自己判，否则每次刷新
         //   都白触发一次布局（面板在底部，重排看起来就像「抖一下」）。
         int wantLines = errorLine ? 3 : 1;
         if (this.ttsStatusView.getMaxLines() != wantLines) {
            this.ttsStatusView.setMaxLines(wantLines);
         }
         if (!TextUtils.equals(this.ttsStatusView.getText(), text)) {
            this.ttsStatusView.setText(text);
         }
      }
      if (this.ttsSentenceView != null) {
         // 句子预览**恒占一行**：没句子就给空串（空 TextView 高度照样是一行），
         // 这样「状态行 + 句子行」的总高固定，播放/暂停/换句都不会改变面板高度。
         String sentence = s.getSentenceText();
         if (st == TtsSession.STATE_IDLE || TextUtils.isEmpty(sentence)) {
            sentence = "";
         } else if (sentence.length() > 30) {
            sentence = sentence.substring(0, 30) + "…";
         }
         if (!TextUtils.equals(this.ttsSentenceView.getText(), sentence)) {
            this.ttsSentenceView.setText(sentence);
         }
      }
      if (this.ttsSysView != null) {
         boolean showSys = st == TtsSession.STATE_IDLE && !TextUtils.isEmpty(s.getLastError());
         this.ttsSysView.setVisibility(showSys ? View.VISIBLE : View.GONE);
      }
      if (this.ttsGotoView != null) {
         // 没有正在念的句子时（空闲 / 刚结束）跳回没有意义，置灰而不是隐藏 —— 布局不会跳
         boolean hasPos = st != TtsSession.STATE_IDLE && this.ttsSentStart >= 0L;
         this.ttsGotoView.setAlpha(hasPos ? 1.0F : 0.4F);
         this.ttsGotoView.setEnabled(hasPos);
      }
   }

   /**
    * 打开系统的「文字转语音」设置页。
    * 国产 ROM 的该页面 Action 并不统一：先试 Android 原生的 TTS_SETTINGS，
    * 失败了退到系统设置首页，让用户自己点进去，而不是什么都不做。
    */
   private void openSystemTtsSettings() {
      String[] actions = {"com.android.settings.TTS_SETTINGS",
              android.provider.Settings.ACTION_SETTINGS};
      for (String action : actions) {
         try {
            android.content.Intent intent = new android.content.Intent(action);
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            this.startActivity(intent);
            return;
         } catch (Exception e) {
            Log.e(TAG, "打开系统语音设置失败：" + action, e);
         }
      }
      FileUtils.makeText(this, "请手动到 系统设置 → 文字转语音 中检查语音引擎");
   }

   // ===================== 听书：跟随翻页 / 当前句高亮 / 位置 =====================

   /**
    * 当前句变化：记下范围，分页模式把视图跟到该句所在页，并重画该页高亮。
    *
    * <p>★只做分页模式。滚动模式要在 WebView 的 DOM 里插 span，而窗口化渲染（128K 块）会
    * 整体重写 DOM，span 必丢 —— 得在每个 chunk 渲染完成后重放一次高亮，属于下一阶段。
    * 这里刻意不碰滚动模式，避免「高亮闪一下就消失」的假实现。
    */
   private void applyTtsSentence(long start, long end) {
      // ★后台念的是**另一本书**时绝不能动本书视图：换句回调来自全局会话、不带书身份，
      //   不判就会用 B 的偏移把 A 翻到 pageIndexForOffset(B 的偏移) 去（表现为「打开书自己乱跳」）。
      //   sessionBook 为空（会话还没 attach 过任何书）时不拦，避免误伤。
      String sessionBook = this.tts().getBookPath();
      if (!TextUtils.isEmpty(sessionBook) && !TextUtils.equals(sessionBook, this.bookPath)) return;
      this.ttsSentStart = start;
      this.ttsSentEnd = end;
      if (this.settings == null || this.settings.pageMode != 1) return;
      if (!this.ttsCanFollow()) {
         this.refreshTtsHighlight(this.pager.getCurrentItem());
         return;
      }
      int target = Math.max(0, Math.min(this.pageIndexForOffset(start), this.pageStartChars.size() - 1));
      if (target == this.pager.getCurrentItem()) {
         this.refreshTtsHighlight(target);
      } else {
         this.ttsJumpPage = target;
         this.ttsJumpAtMs = System.currentTimeMillis();
         this.pager.setCurrentItem(target, true);
      }
   }

   /** 跟随的前置条件：分页模式 + 用户没手动偏离 + 没在切模式 / 选字（别把选区抢掉）。 */
   private boolean ttsCanFollow() {
      return this.settings != null && this.settings.pageMode == 1
              && !this.ttsDetached && !this.switchingMode
              && this.pageSelTv == null
              && this.pageStartChars != null && !this.pageStartChars.isEmpty();
   }

   /** 只重画某一页的正文（含高亮），不触发 RecyclerView 的 change 动画。 */
   private void refreshTtsHighlight(int page) {
      if (page < 0) return;
      View inner = this.pager.getChildAt(0);
      if (!(inner instanceof RecyclerView)) return;
      RecyclerView.ViewHolder vh = ((RecyclerView)inner).findViewHolderForAdapterPosition(page);
      if (!(vh instanceof PageAdapter.VH)) return;
      TextView tv = ((PageAdapter.VH)vh).tv;
      // 正在选字的页不动它：整段重设文本会把选区 span 一起抹掉
      if (tv == this.pageSelTv) return;
      this.bindPageText(tv, page);
   }

   private void clearTtsHighlight() {
      if (this.ttsSentStart < 0L && this.ttsSentEnd < 0L) {
         this.ttsDetached = false;
         this.ttsJumpPage = -1;
         return;
      }
      this.ttsSentStart = -1L;
      this.ttsSentEnd = -1L;
      this.ttsDetached = false;
      this.ttsJumpPage = -1;
      if (this.settings != null && this.settings.pageMode == 1) {
         this.refreshTtsHighlight(this.pager.getCurrentItem());
      }
   }

   /** 面板「播放 / 暂停」。空闲态的播放 = **从当前阅读页起念**（即「从当前页开始听书」）。 */
   private void onTtsPlayPauseClick() {
      TtsSession s = this.tts();
      int st = s.getState();
      if (st == TtsSession.STATE_PLAYING || st == TtsSession.STATE_PREPARING) {
         s.pause();
      } else if (st == TtsSession.STATE_PAUSED) {
         s.resume();
      } else {
         if (this.content == null || TextUtils.isEmpty(this.content.fullText)) {
            FileUtils.makeText(this, "正文还没有加载完成，请稍候再试");
            return;
         }
         this.requestNotificationPermission();
         s.play(this.readingOffset());
      }
      this.refreshTtsPanel();
   }

   /** 面板「回到听书位置」：把视图拉回正在念的那句，**不改听书进度**（不在听书中则跳到上次听到处）。 */
   private void jumpToTtsSentence() {
      TtsSession s = this.tts();
      long off = s.getSentenceEnd() > s.getSentenceStart() ? s.getSentenceStart() : s.getCursor();
      if (this.content == null) return;
      this.ttsDetached = false;
      if (this.settings.pageMode == 1 && this.pageStartChars != null && !this.pageStartChars.isEmpty()) {
         int page = this.pageIndexForOffset(off);
         this.ttsJumpPage = page;          // 与跟随同一套标记：这次翻页是我们自己发的
         this.ttsJumpAtMs = System.currentTimeMillis();
         this.pager.setCurrentItem(page, true);
      } else {
         this.jumpToOffset(off);
      }
      this.refreshTtsPanel();
   }

   /** 面板「从当前页播放」：以当前阅读位置为起点重开，已在念也照办。 */
   private void restartTtsFromHere() {
      if (this.content == null || TextUtils.isEmpty(this.content.fullText)) {
         FileUtils.makeText(this, "正文还没有加载完成，请稍候再试");
         return;
      }
      this.ttsDetached = false;
      this.ttsSentStart = -1L;
      this.ttsSentEnd = -1L;
      this.requestNotificationPermission();
      this.tts().playFrom(this.readingOffset());
      this.refreshTtsPanel();
   }

   /**
    * 用户手动翻页时的听书处理：翻到的页不是当前句所在页，就停止自动跟随，
    * 让用户安心看别处，想回去时点面板「回到听书位置」。
    *
    * <p>★刻意**不弹提示、也不在面板写「已偏离」**：听书时前后翻看是常态，每翻一页就提示一次太吵。
    *
    * <p>判据用「目标页 + 时刻」：跟随自己发的 setCurrentItem 也会走 onPageSelected，
    * 那一次不能算用户偏离，否则刚跟过去就被判成偏离、下一句再也不跟随。
    */
   private void onTtsPageTurnedByUser(int position) {
      TtsSession s = this.ttsSession;
      if (s == null) return;
      if (!s.isActive() && s.getState() != TtsSession.STATE_PAUSED) return;
      if (this.ttsSentStart < 0L) return;
      boolean selfJump = position == this.ttsJumpPage
              && System.currentTimeMillis() - this.ttsJumpAtMs < 1500L;
      this.ttsJumpPage = -1;
      if (selfJump) return;
      this.ttsDetached = position != this.pageIndexForOffset(this.ttsSentStart);
      this.refreshTtsPanel();
   }

   /**
    * 打开书时的听书跟位（只跟「本次进程里真的在听」，绝不按存档跳）。
    *
    * <p>唯一保留的情形：{@code session.isActive()}（播放中 / 准备中），说明后台此刻确实在念这本书，
    * 于是把视图跟到当前句 —— 换句回调只在「换句」时来，刚进页面时不会自己动，所以这里补一次。
    *
    * <p>★{@code STATE_IDLE} 时**一律不动阅读位置**，这是刻意设计、不要改回去：
    * 会话空闲既可能是「本次进程里停了」，也可能是「进程重启后只剩 SP 存档」，
    * 后者按存档跳过去就等于「记住了上一次听书的位置」，而用户明确要求
    * → 打开 TXT 就停在上次的**阅读进度**（{@code TxtBook.lastCharOffset}）。
    * 存档本身仍然保留：面板「回到听书位置」与「退出去再进来继续听」都要用它。
    */
   private void maybeResumeTts() {
      if (this.ttsResumeDone || this.content == null || TextUtils.isEmpty(this.content.fullText)) {
         return;
      }
      TtsSession s = this.tts();
      String sessionBook = s.getBookPath();
      // 后台念的是**另一本书**：不要用它的偏移去动这本书的位置
      if (!TextUtils.isEmpty(sessionBook) && !TextUtils.equals(sessionBook, this.bookPath)) return;

      // ★只有「本次真的在听（播放中 / 准备中）」才把视图跟到当前句。
      //   会话空闲时（含进程重启后只剩存档）**一律不动位置** —— 打开书就停在上次的阅读进度，
      //   不去翻上一个会话听到哪里（2026-11-13 用户明确要求）。
      if (s.isActive()) {
         long a = s.getSentenceStart();
         long b = s.getSentenceEnd();
         if (b > a) {
            this.ttsResumeDone = true;
            this.applyTtsSentence(a, b);
            return;
         }
      }
      this.ttsResumeDone = true;
   }

   private interface IntSetter {
      void set(int var1);
   }

   interface OnDeleteListener {
      void onDelete(EbookBookmark var1);
   }

   private interface SeekLabel {
      String fmt(int var1);
   }

   private interface SegPick {
      void onPick(int var1);
   }

   /** 扫描正文候选标题行的勾选回调（minSdk 21 无 java.util.function，自定义）。 */
   private interface TocCandidatePick {
      void onPick(List<String> lines);
   }

   private interface TocItemClick {
      void onItem(int var1);
   }
}
