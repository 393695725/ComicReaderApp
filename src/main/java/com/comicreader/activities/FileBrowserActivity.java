package com.comicreader.activities;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.Editable;
import android.text.TextPaint;
import android.text.TextWatcher;
import androidx.annotation.NonNull;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListPopupWindow;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.comicreader.R;
import com.comicreader.adapters.FileAdapter;
import com.comicreader.utils.ComicStorage;
import com.comicreader.utils.FileUtils;
import com.comicreader.utils.PdfUtils;
import com.comicreader.utils.GlassDialogs;
import com.comicreader.utils.MaterialDialogs;
import java.io.File;
import org.json.JSONArray;
import org.json.JSONException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class FileBrowserActivity extends AppCompatActivity implements FileAdapter.OnFileClickListener {

    private static final String TAG = "FileBrowserActivity";

    public static final String EXTRA_SELECTED_PATHS = "selected_paths";
    public static final String EXTRA_CURRENT_DIR_NAME = "current_dir_name";
    public static final String EXTRA_CURRENT_DIR_PATH = "current_dir_path"; // 当前浏览目录绝对路径
    /**
     * 只选一个「目录」当浏览根目录（浏览模式用）：为 true 时本页<b>不进入多选</b>，
     * 底部「选择」按钮变成「选择此文件夹」，点它直接以当前目录回传
     * {@link #EXTRA_CURRENT_DIR_PATH} + {@link #EXTRA_CURRENT_DIR_NAME} 并 finish。
     */
    public static final String EXTRA_PICK_ROOT_DIR = "pick_root_dir";
    public static final String EXTRA_CREATE_SHELF = "create_shelf";
    /** 指定新建书架的名称（覆盖 EXTRA_CURRENT_DIR_NAME）；仅当 EXTRA_CREATE_SHELF=true 时生效 */
    public static final String EXTRA_SHELF_NAME = "shelf_name";
    /**
     * 新建书架所对应的「源目录」绝对路径（覆盖 EXTRA_CURRENT_DIR_PATH）；仅当 EXTRA_CREATE_SHELF=true 时生效。
     * 用于两处：书架记录来源目录（删除书架时据此清除目录「已添加」标记）、标记该目录已整体纳入书架。
     */
    public static final String EXTRA_SHELF_DIR = "shelf_dir";

    /**
     * 当前正在浏览的书架名（「添加漫画」时由 MainActivity 传入）。
     * <p>为空 = 当前不在某个书架内（首页 / 全部漫画），此时确认框不提供
     * 「同时新建分组」这一选项 —— 没有书架可挂。</p>
     */
    public static final String EXTRA_CURRENT_SHELF_NAME = "current_shelf_name";
    /** 是否在「当前书架」下新建分组并把本次添加的漫画装进去（与 EXTRA_CREATE_SHELF 互斥单选） */
    public static final String EXTRA_CREATE_GROUP = "create_group";
    /** 新建分组的名称（仅当 EXTRA_CREATE_GROUP=true 时生效）；为空则回落到当前目录名 */
    public static final String EXTRA_GROUP_NAME = "group_name";

    /**
     * 「将所选文件夹创建为分组」：本次在文件浏览器里勾选的<b>每个文件夹</b>各建一个分组，组名取该文件夹名；
     * 该文件夹下被一并加入的子文件夹（各自是一本漫画）就装进这个分组 —— 分组数 = 勾选的文件夹数。
     * <p>与 {@link #EXTRA_CREATE_SHELF} <b>可并存</b>（先建书架、再在其下按所选文件夹分组）；
     * 与 {@link #EXTRA_CREATE_GROUP}（整批装进同一个分组）语义互斥，选择页保证不会同时传 true。</p>
     */
    public static final String EXTRA_GROUP_PER_FOLDER = "group_per_folder";
    /** 本次勾选的文件夹绝对路径（仅 EXTRA_GROUP_PER_FOLDER=true 时携带；顺序＝勾选顺序） */
    public static final String EXTRA_GROUP_FOLDER_DIRS = "group_folder_dirs";

    // ===== 纯文件选择器模式（PDF 工具 / 电子书导入复用本页面，自带全选）=====
    /** 选择器模式：传入 PICK_MODE_* 之一即进入纯选择器形态；不传=默认的“添加漫画” */
    public static final String EXTRA_PICK_MODE = "pick_mode";
    /** 选择器模式下的顶栏标题（未选中任何项时显示） */
    public static final String EXTRA_PICK_TITLE = "pick_title";
    public static final String PICK_MODE_IMAGE = "image"; // 仅图片
    public static final String PICK_MODE_PDF = "pdf";     // 仅 PDF
    public static final String PICK_MODE_TXT = "txt";     // 仅 TXT（电子书导入）

    /** 选择器模式：是否允许“同时创建书架”。传入 true 时，确认选择后会弹“是否添加”确认框
     *  （含“同时创建书架”勾选框），与漫画添加流程一致。当前仅电子书导入使用。 */
    public static final String EXTRA_ALLOW_CREATE_SHELF = "allow_create_shelf";

    /**
     * 调用方传入的「已添加电子书的绝对路径」列表，由电子书模块填充
     * （{@code TxtLibraryManager#getAddedBookPaths()}）。
     * <p>★与漫画同一把尺：<b>只看绝对路径</b>（见 {@link FileUtils#pathKey(File)}）——
     * 电子书库里的 path 就是用户磁盘上的原文件，所以路径既唯一又稳定。
     * 列表里给这类 TXT 打五角星并禁止再勾选，与漫画侧「已添加的图片/PDF 打星且禁选」完全对齐。</p>
     */
    public static final String EXTRA_ADDED_BOOK_PATHS = "added_book_paths";

    /**
     * 纯选择器模式下是否允许勾选「文件夹」（整目录导入）。电子书导入置 true：
     * 选中文件夹后会把其中（含各级子目录）的所有 .txt 一并导入，与漫画「添加漫画」里
     * 勾选文件夹的用法一致。默认 false（PDF 等选择器仍只允许挑文件）。
     */
    public static final String EXTRA_PICK_FOLDERS = "pick_folders";
    /**
     * 两步式选择（电子书「添加」用）：初始**不进多选**，底部照常是「取消 / 宫格或列表 / 选择」，
     * 点一行只用于**进入目录**；点了「选择」之后才进多选、才能勾选。
     * <p>与漫画「添加漫画」（{@code pickMode == null} 的默认走法）完全一致。为什么要这个开关：
     * 纯选择器模式（PDF 工具 / 电子书导入的旧走法）一进来就常驻多选态，用户没法先浏览目录。</p>
     */
    public static final String EXTRA_STEP_SELECT = "step_select";

    private RecyclerView fileRecyclerView;
    private FileAdapter fileAdapter;
    private List<File> fileList;
    private File currentDirectory;
    private File[] cachedDirectoryFiles; // 缓存已解析的文件列表，避免重复listFiles()
    private File pendingScrollToFile = null; // 进入父目录后，列表需定位回的原所在子目录（null=不滚动）
    private TextView currentPathTextView;
    private TextView directoryStatsTextView;
    private ComicStorage comicStorage;

    // ===== 快捷目录下拉菜单（所有模式通用）=====
    private ListPopupWindow dirMenuPopup;     // 当前展开的菜单实例
    private View dirMenuAnchor;               // 锚定视图（标题），用于刷新后重新弹出
    private static final String PREFS = "comic_reader_prefs";
    private static final String KEY_SHORTCUTS = "picker_shortcut_dirs";
    private List<String> addedComicPaths; // 存储已添加的漫画路径
    private List<String> addedShelfDirs;  // 存储“以目录整体纳入书架”的目录绝对路径
    private boolean isGridMode = false; // false: 列表模式, true: 宫格模式
    private androidx.appcompat.widget.Toolbar toolbar; // Toolbar实例

    // 多选 / 统一选择器相关视图
    private View bottomNavigation;
    private View selectionActionBar;
    private Button addButton;
    private Button selectAllButton2;
    private List<File> storageVolumes; // 所有可用的存储卷（内部 + SD卡）

    // ★把勾选的文件夹展开成 .txt 书单要递归扫整棵子树（重 IO），绝不能放在主线程 ——
    // 单线程队列串行跑，扫完回主线程再弹确认框（曾因主线程递归扫描直接卡成黑屏）
    private final java.util.concurrent.ExecutorService pickExpandExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    // 后台展开结果（一次性缓存）：选择一变（签名不同）即作废，避免用陈旧结果回传
    private volatile ArrayList<String> pickExpandResult = null;
    private volatile String pickExpandSignature = null;

    // 「添加漫画」的目录展开（递归所有层级子文件夹）结果：与上面的 .txt 展开共用同一个后台队列，
    // 同样按签名一次性缓存 —— 递归扫描整棵目录树是重 IO，绝不能在主线程做。
    private volatile DirExpandResult dirExpandResult = null;
    private volatile String dirExpandSignature = null;

    // 工具栏自定义视图
    private TextView toolbarTitleTextView;
    private TextView toolbarDirNameTextView;

    // 排序
    private static final int SORT_TIME = 0;      // 按时间（正序＝新→旧）
    private static final int SORT_NAME = 1;      // 按文件名称（正序＝A→Z）
    private static final int SORT_SIZE = 2;      // 按文件大小（正序＝大→小）
    private static final int SORT_ADDED = 3;     // 按已添加（正序＝有星标的在前，再按名称；未添加的沉到最后）
    private int currentSortMode = SORT_NAME;

    /**
     * 排序方向：true＝正序（即上面各排序方式注释里的默认顺序），false＝倒序。
     * 交互：点菜单里非当前项 → 换排序方式并回到正序；点当前项 → 正序 ⇄ 倒序。
     * ★「目录优先」是列表的固定规则，不随方向变化：倒序只反「目录之间 / 文件之间」的先后。
     */
    private boolean sortAscending = true;
    /** 顶部工具栏的排序菜单项：图标随正序/倒序切换（三横线 + 一个朝右三角） */
    private android.view.MenuItem sortMenuItem;

    /**
     * 只选「浏览根目录」模式（见 {@link #EXTRA_PICK_ROOT_DIR}）：不进入多选、书架选项全部失效，
     * 底部按钮改成「选择此文件夹」并直接回传当前目录。
     */
    private boolean pickRootDir = false;

    /**
     * “已添加”条目的路径集合（O(1) 判定，供排序使用）。
     * 内容 = 已添加漫画路径 + “整体纳入书架”的目录路径，与列表里五角星标记同一判定口径，
     * 在 {@link #loadAddedComicPaths()} 中随数据源一起刷新（切换目录前会先刷新，排序时已是最新）。
     */
    private final Set<String> addedPathKeySet = new HashSet<>();

    /**
     * 调用方传入的「已添加电子书绝对路径」集合（见 {@link #EXTRA_ADDED_BOOK_PATHS}），
     * 与 addedPathKeySet 分开存放：两者的来源不同（漫画库 vs 电子书库），
     * 但键的形态完全一致（都是 {@link FileUtils#pathKey(File)} 归一化后的绝对路径）。
     */
    private final Set<String> addedBookPathSet = new HashSet<>();

    /**
     * 目录「里面项目数」缓存：按大小排序时文件夹按直接子项数排，
     * ★比较器会被 O(n log n) 次调用，绝不能在那里反复 listFiles()，故构建列表时一次性算好。
     * key = pathKey，value = 直接子项数；每次构建当前目录列表时重算。
     */
    private final Map<String, Integer> dirItemCountCache = new HashMap<>();

    // 当前目录基础列表（已排序+过滤，不含"返回上一级"）
    private List<File> currentFiles;

    // 搜索
    private boolean isSearchActive = false;
    private String searchKeyword = "";
    private boolean suppressTextWatcher = false; // 程序化改文字时屏蔽回调
    private View searchContainer;
    private EditText searchEditText;
    private View searchClearButton;

    public static final String EXTRA_DEFAULT_FOLDER_PATH = "default_folder_path";

    // 纯选择器模式：非 null 时本页只用于“挑文件”，常驻多选态（全选可用），
    // 确认后直接把选中文件路径回传给调用方，不弹“创建书架”确认框。
    private String pickMode = null;
    private String pickTitle = "选择文件";
    /** 选择器模式是否允许“同时创建书架”（电子书导入置 true，PDF/图片工具为 false） */
    private boolean allowCreateShelf = false;
    /** 选择器模式是否允许勾选文件夹（整目录导入）：见 {@link #EXTRA_PICK_FOLDERS} */
    private boolean allowPickFolders = false;
    /**
     * 两步式选择（见 {@link #EXTRA_STEP_SELECT}）：初始不进多选，点「选择」才进。
     * <p>只对纯选择器模式（{@code pickMode != null}）有意义；漫画「添加漫画」本来就是两步式。</p>
     */
    private boolean stepSelect = false;
    /**
     * 当前所在书架名（仅「添加漫画」时由 MainActivity 传入；空 = 首页添加，不提供建分组选项）。
     * 有了它才会提供「同时新建分组：Y」这个选项，并保证分组挂到正确的书架下。
     * ★选项文案里**不显示书架名**（2026-10-10 用户要求，与「同时创建书架：X」对仗）。
     */
    private String currentShelfName = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_file_browser);

        // 禁用屏幕旋转，始终保持竖向
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);

        // 读取选择器模式（PDF 工具 / 电子书导入调用时传入）
        pickMode = getIntent().getStringExtra(EXTRA_PICK_MODE);
        String t = getIntent().getStringExtra(EXTRA_PICK_TITLE);
        if (t != null && !t.isEmpty()) pickTitle = t;
        // 选择器模式是否允许“同时创建书架”（电子书导入 = true；PDF/图片工具不传 = false）
        allowCreateShelf = getIntent().getBooleanExtra(EXTRA_ALLOW_CREATE_SHELF, false);
        // 选择器模式是否允许勾选文件夹（电子书导入 = true；PDF 等工具不传 = false）
        allowPickFolders = getIntent().getBooleanExtra(EXTRA_PICK_FOLDERS, false);
        // 两步式选择（电子书「添加」传 true）：初始不进多选，底部保留「宫格 / 列表 + 选择」
        stepSelect = getIntent().getBooleanExtra(EXTRA_STEP_SELECT, false);
        // 只选「浏览根目录」：复用本页的目录导航能力，但**不进多选、不出书架选项**，
        // 点底部按钮直接以当前目录回传（浏览模式的「重新选择根目录」就走这条）
        pickRootDir = getIntent().getBooleanExtra(EXTRA_PICK_ROOT_DIR, false);
        if (pickRootDir) {
            allowCreateShelf = false;
            allowPickFolders = false;
            stepSelect = false;
        }
        // 当前所在书架名（仅书架内添加时传入）：用于确认框的「同时新建分组」选项（文案本身不显示书架名）
        String shelfNameExtra = getIntent().getStringExtra(EXTRA_CURRENT_SHELF_NAME);
        currentShelfName = (shelfNameExtra != null && !shelfNameExtra.isEmpty()) ? shelfNameExtra : null;
        // 已添加电子书的绝对路径（仅电子书导入传）：用于给已导入的 TXT 打五角星并禁选
        ArrayList<String> srcPaths = getIntent().getStringArrayListExtra(EXTRA_ADDED_BOOK_PATHS);
        addedBookPathSet.clear();
        if (srcPaths != null) {
            for (String k : srcPaths) {
                // ★统一成绝对路径 + 正斜杠（与书库、与漫画同一把尺）；不做小写化
                if (k != null && !k.isEmpty()) addedBookPathSet.add(FileUtils.pathKey(k));
            }
        }

        fileRecyclerView = findViewById(R.id.file_list);
        currentPathTextView = findViewById(R.id.current_path);
        directoryStatsTextView = findViewById(R.id.directory_stats);
        Button cancelButton = findViewById(R.id.cancel_button);
        Button selectButton = findViewById(R.id.select_button);
        toolbar = findViewById(R.id.toolbar); // 获取Toolbar实例
        toolbarTitleTextView = findViewById(R.id.toolbar_title);
        toolbarDirNameTextView = findViewById(R.id.toolbar_dir_name);
        // 所有模式：左上角标题可点击，弹出快捷目录下拉菜单（应用统一圆角卡片样式）
        if (toolbarTitleTextView != null) {
            toolbarTitleTextView.setClickable(true);
            toolbarTitleTextView.setOnClickListener(v -> showDirMenu(v));
        }
        setupToolbar();

        fileList = new ArrayList<>();
        comicStorage = new ComicStorage(this);
        addedComicPaths = new ArrayList<>();
        addedShelfDirs = new ArrayList<>();
        storageVolumes = FileUtils.getStorageVolumes(); // 检测所有存储卷（内部+SD卡）
        Log.i(TAG, "FileBrowserActivity: 检测到 " + storageVolumes.size() + " 个存储卷");
        for (File vol : storageVolumes) {
            Log.i(TAG, "  - " + vol.getAbsolutePath());
        }

        // 从存储中读取保存的视图模式
        isGridMode = comicStorage.getFileBrowserViewMode();
        Log.i(TAG, "FileBrowserActivity: 读取保存的视图模式 - 宫格模式: " + isGridMode);

        // 统一选择器：合并"添加漫画"与"导入书架"，标题固定为"添加漫画"；
        // 纯选择器模式下改用调用方传入的标题（如"选择图片" / "选择 PDF"）
        if (toolbarTitleTextView != null) {
            if (pickRootDir) toolbarTitleTextView.setText("选择浏览根目录");
            else toolbarTitleTextView.setText(pickMode != null
                    ? pickTitle : getString(R.string.unified_picker_title));
        }
        Log.i(TAG, "FileBrowserActivity: 统一选择器已启用");

        // 获取已添加的漫画路径列表
        loadAddedComicPaths();

        // 设置RecyclerView
        setupRecyclerView();
        fileAdapter = new FileAdapter(this, fileList, this, addedComicPaths, addedShelfDirs);
        fileAdapter.setGridMode(isGridMode);
        fileAdapter.setPickMode(pickMode);
        // 选择器模式下文件夹「整行点击」的语义（与 isPersistentPickerMode 同一口径）：
        // 常驻多选（PDF 工具等）＝进入该目录；两步式（电子书「添加」）＝勾选该文件夹 ——
        // 与漫画「添加漫画」的目录完全一致（点「选择」后才进多选，此时整行点击就该是勾选）。
        fileAdapter.setFolderRowOpensInSelectionMode(isPersistentPickerMode());
        fileAdapter.setAllowFolderPick(allowPickFolders);
        // 先喂一次“已添加电子书”键：首屏绑定发生在 onCreate 之后，
        // 但目录跳转流程未必一定走到 loadAddedComicPaths（权限分支会早退），这里补一次兜底
        fileAdapter.setAddedBookPaths(new ArrayList<>(addedBookPathSet));
        fileRecyclerView.setAdapter(fileAdapter);

        // 跟随设置里的日间/夜间，统一改背景、路径文字、列表项配色
        applyDarkMode(comicStorage.loadDarkModeSetting());

        // 取消按钮：多选态=退出多选；普通态=退出页面
        cancelButton.setOnClickListener(v -> {
            if (fileAdapter != null && fileAdapter.isSelectionMode()) {
                exitSelectionMode();
            } else {
                finish();
            }
        });

        // 选择按钮：普通态进入多选模式（空选），等待用户点选条目；
        // 「只选浏览根目录」模式下改成「选择此文件夹」＝直接把当前目录回传（不进多选）
        selectButton.setText(pickRootDir ? "选择此文件夹" : "选择");
        selectButton.setOnClickListener(v -> {
            if (pickRootDir) {
                commitRootPick();
                return;
            }
            if (fileAdapter != null && !fileAdapter.isSelectionMode()) {
                enterSelectionMode();
            }
        });

        // 添加查看模式切换按钮
        Button viewModeButton = findViewById(R.id.view_mode_button);
        viewModeButton.setOnClickListener(v -> toggleViewMode());

        // 多选操作栏按钮
        bottomNavigation = findViewById(R.id.bottom_navigation);
        selectionActionBar = findViewById(R.id.selection_action_bar);
        selectAllButton2 = findViewById(R.id.select_all_button2);
        addButton = findViewById(R.id.add_button);
        Button selectionCancelButton = findViewById(R.id.selection_cancel_button);

        selectAllButton2.setOnClickListener(v -> {
            if (fileAdapter != null) fileAdapter.selectAll();
        });
        // 「只选浏览根目录」模式不提供「添加」语义（该按钮在非多选态本就不可见，这里再兜一层）
        addButton.setOnClickListener(v -> {
            if (pickRootDir) return;
            commitSelection();
        });
        selectionCancelButton.setOnClickListener(v -> {
            // 常驻多选态的纯选择器（PDF 工具等）：取消 = 直接退出选择器；
            // 两步式（电子书「添加」）与漫画「添加漫画」：取消 = 只退出多选，仍留在目录页
            if (isPersistentPickerMode()) {
                finish();
                return;
            }
            exitSelectionMode();
        });

        // 常驻多选态的纯选择器：一进来就处于多选态，底部即为「取消 / 全选 / 确定」
        // ★两步式（EXTRA_STEP_SELECT，电子书「添加」）不在这里进多选：先让用户自由浏览目录，
        //   底部照旧是「取消 / 宫格或列表 / 选择」，点「选择」才进多选（与漫画「添加漫画」一致）。
        if (pickMode != null) {
            addButton.setText(R.string.confirm);
            if (!stepSelect) fileAdapter.enterSelectionMode();
        }
        // 所有模式：标题初始即显示「名称 ▾」下拉箭头，提示可点击打开快捷目录菜单。
        // 含「添加漫画」常规模式，与 PDF 工具等选择器保持一致。
        updateSelectionUi(0);

        // 检查存储权限
        if (FileUtils.hasFullFileAccess(this)) {
            // 有权限，初始化文件浏览
            initializeFileBrowser();
        } else {
            // 无权限，请求权限
            requestStoragePermission();
        }

        // 注册返回键回调，替代已废弃的 onBackPressed()
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                // 多选模式下，返回键先退出多选，避免带着选中态跳转目录
                // （常驻多选态的纯选择器，返回键仍按目录层级回退）
                if (!isPersistentPickerMode() && fileAdapter != null && fileAdapter.isSelectionMode()) {
                    exitSelectionMode();
                    return;
                }
                // 安全检查：如果currentDirectory为null，直接退出
                if (currentDirectory == null) {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                    return;
                }
                // 处于 /storage/ 层级时，直接退出
                if ("/storage".equals(currentDirectory.getAbsolutePath())) {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                    return;
                }
                // 判断当前是否为存储卷根目录
                boolean isVolRoot = isStorageVolumeRoot(currentDirectory);
                boolean hasMultiVolumes = storageVolumes != null && storageVolumes.size() > 1;
                // 单存储卷 + 卷根目录 = 直接退出
                if (isVolRoot && !hasMultiVolumes) {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                    return;
                }
                // 多存储卷 + 卷根目录 = 跳转到 /storage/ 供用户选择其他存储卷
                if (isVolRoot && hasMultiVolumes) {
                    File storageRoot = new File("/storage");
                    if (storageRoot.exists() && storageRoot.canRead()) {
                        navigateToDirectory(storageRoot);
                        return;
                    }
                }
                // 如果有父目录可访问，返回上一级
                File parent = currentDirectory.getParentFile();
                if (parent != null && parent.exists() && parent.canRead()) {
                    navigateToDirectory(parent);
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });
    }



    private void requestStoragePermission() {
        boolean isHarmonyOS = FileUtils.isHarmonyOS();

        if (isHarmonyOS) {
            // HarmonyOS系统，请求基本的读写权限
            Log.i(TAG, "HarmonyOS系统，请求基本存储权限");
            ActivityCompat.requestPermissions(this,
                    new String[]{
                            android.Manifest.permission.READ_EXTERNAL_STORAGE,
                            android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                    },
                    1001);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11及以上版本，请求管理存储权限
            Log.i(TAG, "Android 11+系统，请求管理存储权限");
            try {
                Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.addCategory("android.intent.category.DEFAULT");
                intent.setData(android.net.Uri.parse("package:" + getPackageName()));
                startActivityForResult(intent, 1001);
            } catch (Exception e) {
                Intent intent = new Intent();
                intent.setAction(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                startActivityForResult(intent, 1001);
            }
        } else {
            // Android 10及以下版本，请求读写存储权限
            Log.i(TAG, "Android 10-系统，请求读写存储权限");
            ActivityCompat.requestPermissions(this,
                    new String[]{
                            android.Manifest.permission.READ_EXTERNAL_STORAGE,
                            android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                    },
                    1001);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 1001) {
            if (FileUtils.hasFullFileAccess(this)) {
                // 权限授予成功，初始化文件浏览
                initializeFileBrowser();
            } else {
                // 权限授予失败，显示错误提示
                showPermissionDeniedDialog();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 1001) {
            // 检查权限是否被授予
            if (FileUtils.hasFullFileAccess(this)) {
                initializeFileBrowser();
            } else {
                showPermissionDeniedDialog();
            }
        }
    }

    private void showPermissionDeniedDialog() {
        MaterialDialogs.builder(this, comicStorage.loadDarkModeSetting())
                .setTitle("存储权限被拒绝")
                .setMessage("需要存储权限才能浏览和添加漫画文件。\n" +
                        "Android 11及以上版本需要授予\"管理所有文件\"权限。")
                .setPositiveButton("授予权限", (dialog, which) -> requestStoragePermission())
                .setNegativeButton("取消", (dialog, which) -> finish())
                .show();
    }

    private void initializeFileBrowser() {
        try {
            Log.i(TAG, "=== 文件浏览器初始化开始 ===");

            // 优先使用「上次访问/添加退出时的目录」——记住用户退出或添加成功时所在的目录
            // 纯选择器模式各自记一份（图片/PDF/TXT 互不干扰），没有记录时退回漫画目录
            SharedPreferences prefs = getSharedPreferences("comic_reader_prefs", MODE_PRIVATE);
            String lastPath = prefs.getString(lastPathKey(), null);
            if (lastPath == null && pickMode != null) {
                lastPath = prefs.getString("last_accessed_path", null);
            }
            Log.i(TAG, "上次访问路径: " + lastPath);
            if (lastPath != null) {
                File lastDir = new File(lastPath);
                Log.i(TAG, "上次访问目录存在: " + lastDir.exists() + ", 可读: " + lastDir.canRead());
                if (lastDir.exists() && lastDir.canRead()) {
                    Log.i(TAG, "✓ 使用上次访问/添加退出时的目录: " + lastPath);
                    navigateToDirectory(lastDir);
                    return;
                } else {
                    Log.i(TAG, "✗ 上次访问目录不可访问");
                }
            } else {
                Log.i(TAG, "✗ 无上次访问路径");
            }

            // 其次尝试使用智能推荐的目录路径
            String smartRecommendedPath = comicStorage.getSmartRecommendedPath();
            Log.i(TAG, "智能推荐路径: " + smartRecommendedPath);
            if (smartRecommendedPath != null) {
                File smartDir = new File(smartRecommendedPath);
                Log.i(TAG, "智能推荐目录存在: " + smartDir.exists() + ", 可读: " + smartDir.canRead());
                if (smartDir.exists() && smartDir.canRead()) {
                    Log.i(TAG, "✓ 使用智能推荐的目录: " + smartRecommendedPath);
                    navigateToDirectory(smartDir);
                    return;
                } else {
                    Log.i(TAG, "✗ 智能推荐目录不可访问");
                }
            } else {
                Log.i(TAG, "✗ 无智能推荐路径");
            }

            // 再次尝试使用默认文件夹路径（如果有）
            String defaultFolderPath = getIntent().getStringExtra(EXTRA_DEFAULT_FOLDER_PATH);
            Log.i(TAG, "默认文件夹路径: " + defaultFolderPath);
            if (defaultFolderPath != null) {
                File defaultDir = new File(defaultFolderPath);
                Log.i(TAG, "默认目录存在: " + defaultDir.exists() + ", 可读: " + defaultDir.canRead());
                if (defaultDir.exists() && defaultDir.canRead()) {
                    Log.i(TAG, "✓ 使用默认文件夹: " + defaultFolderPath);
                    navigateToDirectory(defaultDir);
                    return;
                } else {
                    Log.i(TAG, "✗ 默认目录不可访问");
                }
            } else {
                Log.i(TAG, "✗ 无默认文件夹路径");
            }

            // 准备备选目录列表
            List<File> candidateDirs = new ArrayList<>();

            // 如果有多个存储卷（内部+SD卡），首先尝试显示 /storage/ 让用户选择
            if (storageVolumes.size() > 1) {
                File storageRoot = new File("/storage");
                if (storageRoot.exists() && storageRoot.canRead()) {
                    Log.i(TAG, "多存储卷检测，导航到 /storage/ 供用户选择");
                    navigateToDirectory(storageRoot);
                    return;
                }
            }

            // 首先尝试外部存储根目录
            candidateDirs.add(Environment.getExternalStorageDirectory());

            // 添加外部 SD 卡路径
            for (File vol : storageVolumes) {
                if (!vol.getAbsolutePath().equals(Environment.getExternalStorageDirectory().getAbsolutePath())) {
                    candidateDirs.add(vol);
                    Log.i(TAG, "SD卡候选目录: " + vol.getAbsolutePath());
                }
            }

            // 添加常用目录
            candidateDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));
            candidateDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM));
            candidateDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES));
            candidateDirs.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS));

            // HarmonyOS特殊路径
            candidateDirs.add(new File("/sdcard"));
            candidateDirs.add(new File("/sdcard/Download"));
            candidateDirs.add(new File("/sdcard/Pictures"));
            candidateDirs.add(new File("/sdcard/Documents"));

            // 尝试访问备选目录
            for (File dir : candidateDirs) {
                if (dir != null && dir.exists() && dir.canRead() && dir.isDirectory()) {
                    Log.i(TAG, "成功访问目录: " + dir.getAbsolutePath());

                    // 检查目录是否有内容
                    File[] files = dir.listFiles();
                    if (files != null && files.length > 0) {
                        Log.i(TAG, "目录包含 " + files.length + " 个文件/文件夹");
                        navigateToDirectory(dir);
                        return;
                    } else {
                        Log.i(TAG, "目录存在但为空: " + dir.getAbsolutePath());
                    }
                } else {
                    Log.i(TAG, "无法访问目录: " + (dir != null ? dir.getAbsolutePath() : "null"));
                }
            }

            // 如果所有目录都无法访问，显示错误信息
            MaterialDialogs.builder(this, comicStorage.loadDarkModeSetting())
                    .setTitle("存储访问错误")
                    .setMessage("无法访问存储目录，请检查权限设置")
                    .setPositiveButton("重试", (dialog, which) -> {
                        if (FileUtils.hasFullFileAccess(this)) {
                            initializeFileBrowser();
                        } else {
                            requestStoragePermission();
                        }
                    })
                    .setNegativeButton("取消", (dialog, which) -> finish())
                    .show();
        } catch (Exception e) {
            Log.e(TAG, "初始化文件浏览失败", e);
            FileUtils.makeText(this, "无法访问文件系统");
        }
    }

    /** 目录记忆使用的 SharedPreferences 键：默认模式与各选择器模式互相独立 */
    private String lastPathKey() {
        return pickMode == null ? "last_accessed_path" : ("last_pick_path_" + pickMode);
    }

    private void setupRecyclerView() {
        if (isGridMode) {
            // 宫格模式：每行显示4张
            GridLayoutManager gridLayoutManager = new GridLayoutManager(this, 4);
            fileRecyclerView.setLayoutManager(gridLayoutManager);
        } else {
            // 列表模式
            fileRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        }
    }

    /**
     * 跟随设置里的日间/夜间，统一改 FileBrowser 页面背景、路径文字、列表项配色。
     * 颜色程序化设置（与 MainActivity.applyDarkMode 同思路），不改动其它页面。
     */
    private void applyDarkMode(boolean darkMode) {
        int pageBg = darkMode ? android.R.color.black : android.R.color.white;
        int subTextColor = darkMode ? R.color.textSecondary : R.color.dialog_text_secondary_light;

        // 窗口与根布局背景
        getWindow().getDecorView().setBackgroundColor(ContextCompat.getColor(this, pageBg));
        View root = findViewById(R.id.root_layout);
        if (root != null) {
            root.setBackgroundColor(ContextCompat.getColor(this, pageBg));
        }

        // 顶部路径 / 统计文字
        if (currentPathTextView != null) {
            currentPathTextView.setTextColor(ContextCompat.getColor(this, subTextColor));
        }
        if (directoryStatsTextView != null) {
            directoryStatsTextView.setTextColor(ContextCompat.getColor(this, subTextColor));
        }

        // 文件列表项（文字+右侧箭头+卡片背景在 FileAdapter 内处理）
        if (fileAdapter != null) {
            fileAdapter.setDarkMode(darkMode);
        }

        // 搜索栏（位于工具栏下方，跟随日/夜间）
        if (searchContainer != null) {
            searchContainer.setBackgroundColor(darkMode
                    ? ContextCompat.getColor(this, R.color.cardBackground)
                    : ContextCompat.getColor(this, R.color.file_item_bg_light));
        }
        if (searchEditText != null) {
            searchEditText.setTextColor(ContextCompat.getColor(this,
                    darkMode ? android.R.color.white : android.R.color.black));
            searchEditText.setHintTextColor(ContextCompat.getColor(this,
                    darkMode ? R.color.textSecondary : R.color.dialog_text_secondary_light));
        }
        if (searchClearButton != null) {
            ((TextView) searchClearButton).setTextColor(ContextCompat.getColor(this,
                    darkMode ? android.R.color.white : android.R.color.black));
        }
    }

    private void toggleViewMode() {
        isGridMode = !isGridMode;

        // 保存视图模式到存储
        comicStorage.setFileBrowserViewMode(isGridMode);
        Log.i(TAG, "FileBrowserActivity: 切换视图模式 - 新的宫格模式: " + isGridMode);

        setupRecyclerView();

        // 重用同一个适配器，只切换模式，不清除Glide缓存
        fileAdapter.setGridMode(isGridMode);

        // 更新按钮图标
        Button viewModeButton = findViewById(R.id.view_mode_button);
        if (isGridMode) {
            viewModeButton.setText("列表");
        } else {
            viewModeButton.setText("宫格");
        }
    }

    /**
     * 判断目录是否为存储卷根路径（内部存储或SD卡根目录）
     */
    private boolean isStorageVolumeRoot(File dir) {
        if (storageVolumes == null) return false;
        for (File vol : storageVolumes) {
            if (vol.getAbsolutePath().equals(dir.getAbsolutePath())) {
                return true;
            }
        }
        return false;
    }

    private void navigateToDirectory(File directory) {
        // /storage/emulated 不可直接读取，重定向到内部存储根目录
        if ("/storage/emulated".equals(directory.getAbsolutePath())) {
            File internalStorage = Environment.getExternalStorageDirectory();
            if (internalStorage.exists() && internalStorage.canRead()) {
                Log.i(TAG, "FileBrowserActivity: /storage/emulated 不可读，重定向到 " + internalStorage.getAbsolutePath());
                directory = internalStorage;
            }
        }

        // 记录"进入上一级"后要定位回的子目录：仅当本次是从某子目录返回其父目录时，
        // 才在父目录列表重建后滚动定位到该子目录，避免回上层时列表跳到顶部。
        File oldDirectory = currentDirectory;
        if (oldDirectory != null
                && directory.getAbsolutePath().equals(oldDirectory.getParent())) {
            pendingScrollToFile = oldDirectory;
        } else {
            pendingScrollToFile = null;
        }

        currentDirectory = directory;
        currentPathTextView.setText(directory.getAbsolutePath());
        // 顶部导航栏显示当前目录名称（过长跑马灯滚动）
        if (toolbarDirNameTextView != null) {
            toolbarDirNameTextView.setText(directory.getName());
            // setText 会重建 Layout 并停掉旧的滚动，而已处于选中态时 setSelected(true) 是空操作，
            // 所以先取消选中再置选中，保证连续切到另一个长名称目录时跑马灯能重新开始
            toolbarDirNameTextView.setSelected(false);
            toolbarDirNameTextView.setSelected(true);
        }

        // 保存当前访问的路径（选择器模式写入各自的键，不覆盖“添加漫画”的目录记忆）
        SharedPreferences prefs = getSharedPreferences("comic_reader_prefs", MODE_PRIVATE);
        prefs.edit().putString(lastPathKey(), directory.getAbsolutePath()).apply();

        // 获取目录下的所有文件和文件夹（只调用一次listFiles，缓存结果）
        cachedDirectoryFiles = directory.listFiles();

        // 诊断：打印当前目录 listFiles() 实际返回内容（含 PDF/电子书判断），
        // 用于排查"文件夹能显示、PDF/电子书不显示"类问题
        printDirectoryContents(directory);

        // 重新加载已添加的漫画路径，确保最新状态
        loadAddedComicPaths();

        // 进入新目录时退出搜索态，避免跨目录残留过滤
        exitSearchInternal();

        // 构建当前目录的基础列表（已排序+过滤，不含"返回上一级"）
        currentFiles = buildSortedFilteredList(cachedDirectoryFiles);

        // 应用到适配器（含搜索 / 返回上一级处理）
        applyFileListToAdapter();

        // 更新目录统计信息（使用缓存的文件列表，不再重复调用listFiles）
        updateDirectoryStats();
    }

    // ===================== 工具栏：菜单 / 排序 / 搜索 =====================

    /**
     * 配置工具栏：右上角菜单（搜索 + 排序），以及搜索栏视图与监听。
     */
    private void setupToolbar() {
        // 右上角菜单：搜索 + 排序
        toolbar.inflateMenu(R.menu.file_browser_menu);
        sortMenuItem = toolbar.getMenu().findItem(R.id.action_sort);
        updateSortIcon(); // 首次进入按当前方向落位
        toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_search) {
                showSearchBar();
                return true;
            } else if (id == R.id.action_sort) {
                View anchor = toolbar.findViewById(R.id.action_sort);
                showSortPopup(anchor != null ? anchor : toolbar);
                return true;
            }
            return false;
        });

        // 搜索栏视图
        searchContainer = findViewById(R.id.search_container);
        searchEditText = findViewById(R.id.search_edittext);
        searchClearButton = findViewById(R.id.search_clear);

        searchEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (suppressTextWatcher) return;
                applySearch(s == null ? "" : s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        // 清除按钮：有文字则清空；无文字则收起搜索栏
        searchClearButton.setOnClickListener(v -> {
            if (searchEditText.getText().length() > 0) {
                searchEditText.setText("");
            } else {
                hideSearchBar();
            }
        });
    }

    /** 当前排序比较器（方向见 {@link #sortAscending}）。 */
    private Comparator<File> getFileComparator() {
        return this::compareBySortMode;
    }

    /**
     * 按当前排序方式比较（正序口径），再按 {@link #sortAscending} 决定是否取反。
     * 目录始终排在文件前面，再按所选方式排序。
     * 特例：{@link #SORT_ADDED} 以“是否已添加（有星标）”为第一关键字，
     * 此时不再套用“目录优先”，否则未添加的目录会插到已添加的文件前面，违背该排序的目的。
     */
    private int compareBySortMode(File f1, File f2) {
        if (currentSortMode == SORT_ADDED) {
            boolean a1 = isAddedEntry(f1);
            boolean a2 = isAddedEntry(f2);
            if (a1 != a2) return withDirection(a1 ? -1 : 1); // 已添加（星标）在前，未添加沉到最后
            return withDirection(FileUtils.compareNameNatural(f1.getName(), f2.getName()));
        }
        if (f1.isDirectory() && !f2.isDirectory()) return -1;
        if (!f1.isDirectory() && f2.isDirectory()) return 1;
        switch (currentSortMode) {
            case SORT_TIME:
                return withDirection(Long.compare(f2.lastModified(), f1.lastModified())); // 新→旧
            case SORT_SIZE:
                // ★文件夹按「里面项目数」排，文件才按实际字节数（两者都遵循当前排序方向）
                if (f1.isDirectory() && f2.isDirectory()) {
                    return withDirection(Integer.compare(dirItemCount(f2), dirItemCount(f1)));
                }
                return withDirection(Long.compare(f2.length(), f1.length()));             // 大→小
            case SORT_NAME:
            default:
                return withDirection(FileUtils.compareNameNatural(f1.getName(), f2.getName()));
        }
    }

    /** 倒序时把比较结果取反（0 仍是 0）。只用于「同一排序方式内部」，不影响目录优先。 */
    private int withDirection(int cmp) {
        return sortAscending ? cmp : -cmp;
    }

    /** 目录直接子项数（构建列表时算好，排序时 O(1) 查询） */
    private int dirItemCount(File dir) {
        Integer n = dirItemCountCache.get(FileUtils.pathKey(dir));
        return n == null ? 0 : n;
    }

    /**
     * 条目是否“已添加”（列表里会显示五角星标记）：命中已添加漫画路径、
     * 或命中“以目录整体纳入书架”的目录路径、或（电子书选择器里）命中已导入电子书的绝对路径即算已添加。
     * 与 FileAdapter 的星标判定同源，均走预构建集合的 O(1) 查询（排序时会被 O(n log n) 次调用）。
     */
    private boolean isAddedEntry(File file) {
        if (file == null) return false;
        if (addedPathKeySet.contains(FileUtils.pathKey(file))) return true;
        // 电子书同样按绝对路径判定（与漫画同一把尺），必须与 FileAdapter 的星标同源，
        // 否则「按已添加排序」的位置会和星标打架
        if (file.isDirectory()) return false;
        return addedBookPathSet.contains(FileUtils.pathKey(file));
    }

    /**
     * 由目录原始文件列表构建当前目录基础列表：过滤 + 排序（不含"返回上一级"）。
     */
    private List<File> buildSortedFilteredList(File[] files) {
        List<File> result = new ArrayList<>();
        if (files == null) return result;
        dirItemCountCache.clear();
        for (File f : files) {
            if (shouldShowFile(f)) {
                result.add(f);
                if (f.isDirectory()) {
                    File[] children = f.listFiles();
                    dirItemCountCache.put(FileUtils.pathKey(f),
                            children == null ? 0 : children.length);
                }
            }
        }
        result.sort(getFileComparator());
        return result;
    }

    /**
     * 把当前目录列表（currentFiles）应用到适配器。
     * 搜索态：仅按关键词过滤当前目录，不显示"返回上一级"。
     * 非搜索态：按需追加"返回上一级"到列表开头。
     */
    private void applyFileListToAdapter() {
        fileList.clear();

        // 防御：currentFiles 尚未构建（一般发生在导航重建前的过渡）时不崩溃
        if (currentFiles == null) {
            fileAdapter.notifyDataSetChanged();
            return;
        }

        if (isSearchActive && searchKeyword != null && !searchKeyword.isEmpty()) {
            String kw = searchKeyword.toLowerCase();
            for (File f : currentFiles) {
                if (f.getName().toLowerCase().contains(kw)) {
                    fileList.add(f);
                }
            }
            fileAdapter.notifyDataSetChanged();
            return;
        }

        boolean isVolRoot = isStorageVolumeRoot(currentDirectory);
        boolean hasMultiVolumes = storageVolumes != null && storageVolumes.size() > 1;
        boolean isStorageLevel = "/storage".equals(currentDirectory.getAbsolutePath());
        if (!isStorageLevel && (!isVolRoot || (isVolRoot && hasMultiVolumes))) {
            File parent = (isVolRoot && hasMultiVolumes) ? new File("/storage") : currentDirectory.getParentFile();
            if (parent != null && parent.exists() && parent.canRead()) {
                fileList.add(0, parent);
            }
        }
        fileList.addAll(currentFiles);
        fileAdapter.notifyDataSetChanged();

        // 进入父目录后，将列表滚动定位回之前所在的子目录（避免跳到顶部）。
        // 用 post 确保在本次布局完成后再滚动，定位才准确。
        if (pendingScrollToFile != null) {
            final String targetPath = pendingScrollToFile.getAbsolutePath();
            int targetPos = -1;
            for (int i = 0; i < fileList.size(); i++) {
                if (fileList.get(i).getAbsolutePath().equals(targetPath)) {
                    targetPos = i;
                    break;
                }
            }
            if (targetPos >= 0) {
                final int pos = targetPos;
                fileRecyclerView.post(() -> fileRecyclerView.scrollToPosition(pos));
            }
            pendingScrollToFile = null;
        }
    }

    private void applySearch(String keyword) {
        searchKeyword = (keyword == null) ? "" : keyword.trim();
        isSearchActive = !searchKeyword.isEmpty();
        applyFileListToAdapter();
    }

    private void showSearchBar() {
        if (searchContainer != null) {
            searchContainer.setVisibility(View.VISIBLE);
        }
        if (searchEditText != null) {
            searchEditText.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(searchEditText, InputMethodManager.SHOW_IMPLICIT);
            }
        }
    }

    private void hideSearchBar() {
        isSearchActive = false;
        searchKeyword = "";
        if (searchEditText != null) {
            searchEditText.setText("");
        }
        if (searchContainer != null) {
            searchContainer.setVisibility(View.GONE);
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && searchEditText != null) {
            imm.hideSoftInputFromWindow(searchEditText.getWindowToken(), 0);
        }
        applyFileListToAdapter();
    }

    /** 进入新目录时调用：仅重置搜索 UI 状态，列表随后会重建。 */
    private void exitSearchInternal() {
        isSearchActive = false;
        searchKeyword = "";
        if (searchEditText != null) {
            // 程序化清空会触发 TextWatcher，此时 currentFiles 尚未重建，需屏蔽
            suppressTextWatcher = true;
            searchEditText.setText("");
            suppressTextWatcher = false;
        }
        if (searchContainer != null) {
            searchContainer.setVisibility(View.GONE);
        }
    }

    private void showSortPopup(View anchor) {
        boolean dark = comicStorage.loadDarkModeSetting();
        final int[] modes = { SORT_TIME, SORT_NAME, SORT_SIZE, SORT_ADDED };
        final String[] labels = {
                getString(R.string.sort_time),
                getString(R.string.sort_name),
                getString(R.string.sort_size),
                getString(R.string.sort_added)
        };

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, R.layout.popup_scope_item, R.id.text, labels) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                View row = super.getView(position, convertView, parent);
                TextView tv = row.findViewById(R.id.text);
                ImageView icon = row.findViewById(R.id.sort_icon);
                if (modes[position] == currentSortMode) {
                    tv.setTextColor(ContextCompat.getColor(FileBrowserActivity.this, R.color.colorAccent));
                    tv.setTypeface(tv.getTypeface(), Typeface.BOLD);
                    // 只有当前排序项带方向图标：↑ 正序 / ↓ 倒序（复用 convertView 时也重新设一遍）
                    icon.setImageResource(sortAscending ? R.drawable.ic_sort_asc : R.drawable.ic_sort_desc);
                    icon.setVisibility(View.VISIBLE);
                } else {
                    tv.setTextColor(ContextCompat.getColor(FileBrowserActivity.this,
                            dark ? android.R.color.white : android.R.color.black));
                    tv.setTypeface(tv.getTypeface(), Typeface.NORMAL);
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

        // 按最宽项测量内容宽度，限制不超过屏幕宽度的一半（与快捷目录菜单一致）
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        int hPad = (int) (14 * density * 2);
        // 当前排序项右侧还有一枚方向图标（18dp + 6dp 间距，见 popup_scope_item.xml），宽度要一并留出
        int iconSpace = (int) ((18 + 6) * density);
        TextPaint paint = new TextPaint();
        paint.setTextSize(16 * scaled);
        int textMax = 0;
        for (int i = 0; i < labels.length; i++) {
            int w = (int) Math.ceil(paint.measureText(labels[i]));
            if (modes[i] == currentSortMode) w += iconSpace;
            textMax = Math.max(textMax, w);
        }
        int contentWidth = Math.min(textMax + hPad, getResources().getDisplayMetrics().widthPixels / 2);
        popup.setContentWidth(contentWidth);

        popup.setOnItemClickListener((parent, view, position, id) -> {
            popup.dismiss();
            setSortMode(modes[position]);
        });
        popup.show();
    }

    /**
     * 左上角标题点击：弹出快捷目录下拉菜单（应用统一圆角卡片样式，与 MainActivity 同款）。
     * 菜单内容（自上而下）：
     *   1) 固定项「下载目录」→ 跳转到 PdfUtils.getOutputDir()（/Download/ComicReader），不可删除；
     *   2) 用户快捷目录（按添加先后排序），每项右侧有「✕」可删除；
     *   3) 操作项「添加当前目录」→ 把当前浏览目录加入快捷目录。
     * 所有模式（添加漫画 / 添加电子书 / 各 PDF 工具）通用。
     */
    private void showDirMenu(View anchor) {
        this.dirMenuAnchor = anchor;
        boolean dark = comicStorage.loadDarkModeSetting();

        List<DirEntry> entries = new ArrayList<>();
        entries.add(new DirEntry(DirEntry.TYPE_DOWNLOAD, getString(R.string.download_dir), null, false));
        for (String p : loadShortcuts()) {
            entries.add(new DirEntry(DirEntry.TYPE_SHORTCUT, new File(p).getName(), p, true));
        }
        entries.add(new DirEntry(DirEntry.TYPE_ADD, getString(R.string.add_current_dir), null, false));

        ArrayAdapter<DirEntry> adapter = new ArrayAdapter<DirEntry>(this, R.layout.popup_dir_item, R.id.text, entries) {
            @NonNull
            @Override
            public View getView(int position, View convertView, @NonNull ViewGroup parent) {
                DirEntry e = getItem(position);
                View v = convertView;
                if (v == null) v = getLayoutInflater().inflate(R.layout.popup_dir_item, parent, false);
                TextView tv = v.findViewById(R.id.text);
                tv.setText(e.label);
                tv.setTextColor(ContextCompat.getColor(FileBrowserActivity.this,
                        dark ? android.R.color.white : android.R.color.black));
                TextView del = v.findViewById(R.id.delete);
                if (e.deletable) {
                    del.setVisibility(View.VISIBLE);
                    del.setOnClickListener(x -> showRemoveConfirm(e, anchor));
                } else {
                    del.setVisibility(View.GONE);
                }
                return v;
            }
        };

        ListPopupWindow popup = new ListPopupWindow(this);
        popup.setAnchorView(anchor);
        popup.setDropDownGravity(Gravity.START);
        popup.setModal(true);
        popup.setBackgroundDrawable(AppCompatResources.getDrawable(this,
                dark ? R.drawable.material_menu_bg_dark : R.drawable.material_menu_bg));
        popup.setAdapter(adapter);

        // 按最宽项测量内容宽度（含可删除项的删除按钮占位），与 MainActivity 弹窗同思路
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        int hPad = (int) (14 * density * 2);
        int delW = (int) (36 * density);
        TextPaint paint = new TextPaint();
        paint.setTextSize(16 * scaled);
        int textMax = 0;
        for (DirEntry e : entries) textMax = Math.max(textMax, (int) Math.ceil(paint.measureText(e.label)));
        int contentWidth = textMax + hPad;
        for (DirEntry e : entries) {
            if (e.deletable) contentWidth = Math.max(contentWidth, textMax + hPad + delW);
        }
        // 限制下拉菜单宽度不超过屏幕的一半（长目录名由 item 内 ellipsize 省略号截断）
        int maxWidth = getResources().getDisplayMetrics().widthPixels / 2;
        contentWidth = Math.min(contentWidth, maxWidth);
        popup.setContentWidth(contentWidth);

        popup.setOnItemClickListener((parent, view, position, id) -> {
            DirEntry e = entries.get(position);
            popup.dismiss();
            if (e.type == DirEntry.TYPE_DOWNLOAD) {
                jumpToDir(PdfUtils.getOutputDir(FileBrowserActivity.this),
                        getString(R.string.download_dir_unreachable));
            } else if (e.type == DirEntry.TYPE_SHORTCUT) {
                jumpToDir(new File(e.path), getString(R.string.download_dir_unreachable));
            } else if (e.type == DirEntry.TYPE_ADD) {
                addCurrentShortcut();
            }
        });
        popup.show();
        dirMenuPopup = popup;
    }

    /** 跳转到目录（存在/可创建且可读才跳，否则提示） */
    private void jumpToDir(File dir, String failMsg) {
        if ((dir.exists() || dir.mkdirs()) && dir.canRead() && dir.isDirectory()) {
            navigateToDirectory(dir);
        } else {
            FileUtils.makeText(this, failMsg);
        }
    }

    /** 把当前浏览目录加入快捷目录（去重），并刷新菜单 */
    private void addCurrentShortcut() {
        if (currentDirectory == null) {
            FileUtils.makeText(this, getString(R.string.download_dir_unreachable));
            return;
        }
        String path = currentDirectory.getAbsolutePath();
        List<String> list = loadShortcuts();
        if (list.contains(path)) {
            FileUtils.makeText(this, getString(R.string.shortcut_exists));
            return;
        }
        list.add(path);
        saveShortcuts(list);
        FileUtils.makeText(this, getString(R.string.shortcut_added));
        if (dirMenuPopup != null && dirMenuPopup.isShowing()) dirMenuPopup.dismiss();
        showDirMenu(dirMenuAnchor);
    }

    /** 删除确认弹窗（应用统一 GlassDialogs 玻璃弹框样式）；确认后移除并刷新菜单 */
    private void showRemoveConfirm(DirEntry e, View anchor) {
        boolean dark = comicStorage.loadDarkModeSetting();

        // 统一玻璃弹框正文（与 GlassDialogs.message 同款文字样式）
        TextView msg = new TextView(this);
        msg.setText(getString(R.string.remove_shortcut_msg, e.label));
        msg.setTextColor(dark ? 0xE6FFFFFF : 0xFF1C1B1F);
        msg.setTextSize(15);
        msg.setLineSpacing(6, 1);

        GlassDialogs.showCheckable(this, dark,
                getString(R.string.remove_shortcut_title), msg,
                null, false,
                getString(android.R.string.ok), (checked) -> {
                    List<String> list = loadShortcuts();
                    list.remove(e.path);
                    saveShortcuts(list);
                    FileUtils.makeText(this, getString(R.string.shortcut_removed));
                    if (dirMenuPopup != null && dirMenuPopup.isShowing()) dirMenuPopup.dismiss();
                    showDirMenu(anchor);
                },
                getString(android.R.string.cancel), null);
    }

    // ===== 快捷目录持久化（comic_reader_prefs / picker_shortcut_dirs，JSON 数组保序）=====
    private List<String> loadShortcuts() {
        List<String> list = new ArrayList<>();
        String raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_SHORTCUTS, "");
        if (raw == null || raw.isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String p = arr.optString(i);
                if (p != null && !p.isEmpty()) list.add(p);
            }
        } catch (JSONException ignore) {
        }
        return list;
    }

    private void saveShortcuts(List<String> list) {
        JSONArray arr = new JSONArray();
        for (String p : list) arr.put(p);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_SHORTCUTS, arr.toString()).apply();
    }

    /** 下拉菜单条目（type 决定行为，deletable 决定是否显示删除按钮） */
    private static final class DirEntry {
        static final int TYPE_DOWNLOAD = 0;
        static final int TYPE_SHORTCUT = 1;
        static final int TYPE_ADD = 2;

        final int type;
        final String label;
        final String path;     // TYPE_SHORTCUT 时的绝对路径
        final boolean deletable;

        DirEntry(int type, String label, String path, boolean deletable) {
            this.type = type;
            this.label = label;
            this.path = path;
            this.deletable = deletable;
        }
    }

    /**
     * 排序菜单点击：非当前项 → 换成该排序方式并回到正序；点当前项 → 正序 ⇄ 倒序。
     * （原来点当前项直接 return，现在还要反向重排，所以去掉了那个早退。）
     */
    /** 顶部排序按钮图标与浏览模式目录栏同款：正序三角在顶部、倒序在底部。 */
    private void updateSortIcon() {
        if (sortMenuItem != null) {
            sortMenuItem.setIcon(sortAscending
                    ? R.drawable.ic_browse_sort_asc : R.drawable.ic_browse_sort_desc);
        }
    }

    private void setSortMode(int mode) {
        if (currentSortMode == mode) {
            sortAscending = !sortAscending;   // 再点一次当前排序方式：正序 ⇄ 倒序
        } else {
            currentSortMode = mode;
            sortAscending = true;             // 换排序方式：回到该方式的默认顺序（正序）
        }
        if (currentFiles != null) {
            currentFiles.sort(getFileComparator());
        }
        updateSortIcon();
        applyFileListToAdapter();
    }

    private void updateDirectoryStats() {
        if (currentDirectory == null || directoryStatsTextView == null) {
            return;
        }

        // 使用已缓存的文件列表，避免重复调用listFiles()
        File[] files = cachedDirectoryFiles;
        if (files != null) {
            int totalCount = files.length;
            int folderCount = 0;
            int fileCount = 0;

            for (File file : files) {
                if (file.isDirectory()) {
                    folderCount++;
                } else {
                    fileCount++;
                }
            }

            String statsText = String.format("共 %d 项 (%d 个文件夹, %d 个文件)", totalCount, folderCount, fileCount);
            directoryStatsTextView.setText(statsText);
        } else {
            directoryStatsTextView.setText("无法读取目录内容");
        }
    }

    private void showErrorDialog(String message) {
        TextView messageView = new TextView(this);
        messageView.setText(message);
        messageView.setPadding(20, 20, 20, 20);
        messageView.setTextSize(16);

        MaterialDialogs.builder(this, comicStorage.loadDarkModeSetting())
                .setTitle("提示")
                .setView(messageView)
                .setPositiveButton("确定", null)
                .show();
    }





    @Override
    protected void onDestroy() {
        // 释放后台线程：目录「已添加」扫描（FileAdapter 内部）与本页的文件夹展开队列。
        // 在途任务的结果会被丢弃，不再触碰已销毁页面持有的缓存 / 列表。
        if (fileAdapter != null) fileAdapter.release();
        pickExpandExecutor.shutdownNow();
        super.onDestroy();
    }

    private void loadAddedComicPaths() {
        // 纯选择器模式与漫画库无关：不做“已添加”标记，也不因已添加而禁选。
        // 例外是电子书选择器：它的“已添加”由调用方经 EXTRA_ADDED_BOOK_PATHS 传入
        // （按绝对路径判定，见 addedBookPathSet），不受这里清空的影响。
        List<String> paths = pickMode != null ? new ArrayList<>() : comicStorage.loadComicPaths();
        addedComicPaths.clear();
        addedComicPaths.addAll(paths);

        // 同步加载“已纳入书架”的目录集合，供“已添加”标记 O(1) 判定（免递归扫描）
        List<String> shelfDirs = pickMode != null
                ? new ArrayList<>() : new ArrayList<>(comicStorage.loadShelfDirs());
        addedShelfDirs.clear();
        addedShelfDirs.addAll(shelfDirs);

        // 同步刷新「已添加」O(1) 判定集合（“按已添加排序”与星标标记共用同一口径）
        addedPathKeySet.clear();
        for (String p : addedComicPaths) {
            if (p != null) addedPathKeySet.add(p.replace("\\", "/"));
        }
        for (String d : addedShelfDirs) {
            if (d != null) addedPathKeySet.add(d.replace("\\", "/"));
        }

        if (fileAdapter != null) {
            fileAdapter.setAddedComicPaths(addedComicPaths);
            fileAdapter.setAddedShelfDirs(addedShelfDirs);
            fileAdapter.setAddedBookPaths(new ArrayList<>(addedBookPathSet));
            fileAdapter.notifyDataSetChanged();
        }
    }

    // 判断文件是否应该显示
    private boolean shouldShowFile(File file) {
        String name = file.getName();

        // 过滤隐藏文件（以.开头的文件）
        if (name.startsWith(".")) {
            Log.i(TAG, "过滤隐藏文件: " + name);
            return false;
        }

        // 过滤系统文件夹
        String[] systemFolders = {
                "Android",
                "data",
                "obb",
                "system",
                "System Volume Information",
                "lost+found",
                ".system",
                ".android",
                ".cache",
                ".thumbnails",
                "DCIM/.thumbnails"
        };

        for (String systemFolder : systemFolders) {
            if (name.equalsIgnoreCase(systemFolder)) {
                Log.i(TAG, "过滤系统文件夹: " + name);
                return false;
            }
        }

        // 文件夹显示规则：非隐藏、非系统的文件夹都显示
        if (file.isDirectory()) {
            return true;
        }

        // 纯选择器模式：只显示目标类型的文件（图片 / PDF / TXT），其余一律隐藏
        if (pickMode != null) {
            String lower = name.toLowerCase();
            if (PICK_MODE_IMAGE.equals(pickMode)) return FileUtils.isImageFile(lower);
            if (PICK_MODE_PDF.equals(pickMode)) return FileUtils.isPdfFile(lower);
            if (PICK_MODE_TXT.equals(pickMode)) return lower.endsWith(".txt");
            return false;
        }

        // 文件显示规则：只显示支持的文件类型（图片、PDF、EPUB、MOBI）
        if (FileUtils.isImageFile(name) || FileUtils.isPdfFile(name) || FileUtils.isEbookFile(name)) {
            return true;
        } else {
            Log.i(TAG, "过滤不支持的文件类型: " + name);
            return false;
        }
    }



    // 添加一个方法来打印目录内容，用于调试
    private void printDirectoryContents(File directory) {
        File[] files = directory.listFiles();
        if (files != null) {
            Log.i(TAG, "目录 " + directory.getAbsolutePath() + " 包含 " + files.length + " 个文件/文件夹：");
            for (File file : files) {
                String type = file.isDirectory() ? "文件夹" : "文件";
                boolean isImage = FileUtils.isImageFile(file.getName());
                boolean isPdf = FileUtils.isPdfFile(file.getName());
                boolean isEpub = FileUtils.isEpubFile(file.getName());
                boolean isMobi = FileUtils.isMobiFile(file.getName());
                Log.i(TAG, type + ": " + file.getName()
                        + " (图片: " + isImage + ", PDF: " + isPdf
                        + ", EPUB: " + isEpub + ", MOBI: " + isMobi + ")");
            }
        } else {
            Log.i(TAG, "无法读取目录 " + directory.getAbsolutePath());
        }
    }



    @Override
    public void onFileClick(File file) {
        Log.i(TAG, "FileBrowserActivity: 点击文件 - 路径: " + file.getAbsolutePath() + ", 是目录: " + file.isDirectory());

        // 判断是否为"返回上一级"：多存储卷时卷根目录的上一级是 /storage/
        boolean isBackToParent;
        if (isStorageVolumeRoot(currentDirectory) && storageVolumes != null && storageVolumes.size() > 1) {
            isBackToParent = file.equals(new File("/storage"));
        } else {
            isBackToParent = file.equals(currentDirectory.getParentFile());
        }

        if (isBackToParent) {
            // 点击了"返回上一级"
            Log.i(TAG, "FileBrowserActivity: 点击返回上一级");
            navigateToDirectory(file);
        } else if (file.isDirectory()) {
            // 点击了文件夹
            Log.i(TAG, "FileBrowserActivity: 点击文件夹，导航到: " + file.getAbsolutePath());
            navigateToDirectory(file);
        } else {
            // 「只选浏览根目录」模式只认目录：点文件不做任何事 ——
            // 该模式下底部「添加」是 no-op（见 addButton 的守卫），一旦进多选用户就退不出去
            if (pickRootDir) {
                return;
            }
            // 点击了文件：普通模式下选中该文件并进入多选（=单选），由底部栏决定添加/导入
            Log.i(TAG, "FileBrowserActivity: 点击文件: " + file.getAbsolutePath());
            enterSelectionWith(file);
        }
    }

    // ===================== 多选 / 统一选择器 =====================

    @Override
    public void onFileLongClick(File file) {
        // 「只选浏览根目录」模式不提供多选语义：长按一律不响应（否则会卡在退不出去的多选态）
        if (pickRootDir) {
            return;
        }
        // 长按任意条目（父目录除外）进入多选并切换选中
        if (isParentEntry(file)) {
            return;
        }
        Log.i(TAG, "FileBrowserActivity: 长按条目: " + file.getAbsolutePath());
        enterSelectionWith(file);
    }

    @Override
    public void onSelectionChanged(int count) {
        updateSelectionUi(count);
    }

    /** 判断给定的 file 是否为列表中的"返回上一级"父目录项 */
    private boolean isParentEntry(File file) {
        if (currentDirectory == null || file == null) return false;
        if (isStorageVolumeRoot(currentDirectory) && storageVolumes != null && storageVolumes.size() > 1) {
            return file.equals(new File("/storage"));
        }
        File parent = currentDirectory.getParentFile();
        return parent != null && file.equals(parent);
    }

    /** 进入多选模式并选中指定条目（父目录除外） */
    private void enterSelectionWith(File file) {
        if (isParentEntry(file)) {
            return;
        }
        if (fileAdapter != null) {
            if (!fileAdapter.isSelectionMode()) {
                fileAdapter.enterSelectionMode();
            }
            fileAdapter.toggleSelection(file);
        }
    }

    private void enterSelectionMode() {
        if (fileAdapter != null) {
            fileAdapter.enterSelectionMode();
        }
        updateSelectionUi(fileAdapter != null ? fileAdapter.getSelectedPaths().size() : 0);
    }

    private void exitSelectionMode() {
        if (fileAdapter != null) {
            fileAdapter.exitSelectionMode();
        }
        updateSelectionUi(0);
    }

    /**
     * 是否处于「常驻多选」的纯选择器模式（PDF 工具等旧走法）：一进页面就进多选态、
     * 底部是「取消 / 全选 / 确定」，没有「宫格 / 列表 + 选择」那一步，返回键也不退出多选。
     * <p>两步式的电子书「添加」（{@link #EXTRA_STEP_SELECT}）与漫画「添加漫画」
     * （{@code pickMode == null}，默认模式）都不属于这一类 —— 两者初始都能自由浏览目录，
     * 点「选择」才进多选、点「取消」只退多选。</p>
     */
    private boolean isPersistentPickerMode() {
        return pickMode != null && !stepSelect;
    }

    /** 根据选中数量切换底部操作栏显隐，并更新标题与按钮可用态 */
    private void updateSelectionUi(int count) {
        boolean inSelection = fileAdapter != null && fileAdapter.isSelectionMode();
        if (bottomNavigation != null) {
            bottomNavigation.setVisibility(inSelection ? View.GONE : View.VISIBLE);
        }
        if (selectionActionBar != null) {
            selectionActionBar.setVisibility(inSelection ? View.VISIBLE : View.GONE);
        }
        // 多选时底部导航栏(GONE)被选择栏替代，需把列表底边约束切到选择栏，
        // 否则列表会探到屏幕底部、被 56dp 的选择栏遮挡最后一项
        if (fileRecyclerView != null) {
            ConstraintLayout.LayoutParams lp =
                    (ConstraintLayout.LayoutParams) fileRecyclerView.getLayoutParams();
            lp.bottomToTop = inSelection ? R.id.selection_action_bar : R.id.bottom_navigation;
            fileRecyclerView.setLayoutParams(lp);
        }
        if (toolbarTitleTextView != null) {
            // 「只选浏览根目录」模式有自己固定的标题（它既不是 pickMode 也不是默认的添加漫画）
            String baseTitle = pickRootDir
                    ? "选择浏览根目录"
                    : (pickMode != null ? pickTitle : getString(R.string.unified_picker_title));
            // 常驻多选态的纯选择器：未选中任何项时仍显示功能标题，选中后才显示计数
            boolean showCount = inSelection && (count > 0 || !isPersistentPickerMode());
            if (showCount) {
                toolbarTitleTextView.setText(getString(R.string.selected_count, count));
            } else {
                // 标题可点击打开快捷目录菜单，加下拉箭头提示可点击（所有模式）
                toolbarTitleTextView.setText(baseTitle + " ▾");
            }
        }
        boolean hasSelection = count > 0;
        if (addButton != null) {
            addButton.setEnabled(hasSelection);
            addButton.setAlpha(hasSelection ? 1.0f : 0.5f);
        }
    }

    /**
     * 「只选浏览根目录」模式：把当前所在目录直接回传给调用方（浏览模式的根目录）。
     * <p>与 {@link #commitSelection()} 完全独立：不弹任何确认框、不看勾选集，也不涉及书架 / 分组。</p>
     */
    private void commitRootPick() {
        Intent result = new Intent();
        result.putExtra(EXTRA_CURRENT_DIR_PATH,
                currentDirectory != null ? currentDirectory.getAbsolutePath() : "");
        result.putExtra(EXTRA_CURRENT_DIR_NAME,
                currentDirectory != null ? currentDirectory.getName() : "");
        setResult(RESULT_OK, result);
        finish();
    }

    /**
     * 提交选择。
     * <p>「添加漫画」（{@code pickMode == null}）：先在本页面弹出"是否添加漫画"确认框
     * （互斥单选 + 「将所选文件夹创建为分组」勾选框），确认后再把选中路径、当前目录名、
     * 是否建书架回传给 MainActivity 执行实际添加；选中文件夹会自动展开其"各级子文件夹"一并加入，并在确认框下方提示总数与每个选中目录下包含的子文件数量。</p>
     * <p>纯选择器模式（PDF 工具 / 电子书导入）：直接把选中路径回传调用方；
     * 电子书导入允许勾选文件夹（{@link #EXTRA_PICK_FOLDERS}），此时先把文件夹展开成
     * 其中的 .txt 书单，并按 {@link #EXTRA_ALLOW_CREATE_SHELF} 决定是否弹"是否添加电子书"
     * 确认框（选项与「添加漫画」完全对齐）。</p>
     */
    private void commitSelection() {
        if (fileAdapter == null) {
            return;
        }
        ArrayList<String> selectedPaths = fileAdapter.getSelectedPaths();
        if (selectedPaths.isEmpty()) {
            FileUtils.makeText(this, pickMode != null ? "请先选择文件" : "请先选择要添加的内容");
            return;
        }

        // ===== 纯选择器模式：默认直接把选中文件路径回传给调用方，不弹“添加漫画”确认框 =====
        // 顺序已按“全选=列表顺序 / 手选=点击顺序”排好（图片转PDF/PDF合并 依赖此顺序）；
        // 电子书选择器允许勾选文件夹时，下面的展开步骤会把目录换成其中的 .txt 文件。
        // 除电子书（自己拉长成 .txt 书单）外，目录在纯选择器模式里仍不可勾选（见 FileAdapter）。
        if (pickMode != null) {
            // 电子书选择器允许勾选「文件夹」（整目录导入）：先把勾选的文件夹展开成其中的 .txt 书单，
            // 与直接勾选的文件合并去重、保序；已在书库里的同名书顺手剔除，避免整目录重导一遍。
            ArrayList<String> pickedFolders = new ArrayList<>();
            if (allowPickFolders) {
                for (String p : selectedPaths) {
                    File f = new File(p);
                    if (f.isDirectory()) pickedFolders.add(f.getAbsolutePath());
                }
                if (!pickedFolders.isEmpty()) {
                    // 展开目录＝递归扫子树（重 IO）：先看后台是否已经算好，没好就丢后台再重入本方法
                    ArrayList<String> expanded = takePickExpansion(selectedPaths);
                    if (expanded == null) {
                        startFolderExpansion(selectedPaths);
                        return;
                    }
                    selectedPaths = expanded;
                    if (selectedPaths.isEmpty()) {
                        FileUtils.makeText(this, "勾选的文件夹里没有可导入的电子书");
                        return;
                    }
                }
            }
            Intent resultIntent = new Intent();
            resultIntent.putStringArrayListExtra(EXTRA_SELECTED_PATHS, selectedPaths);
            resultIntent.putExtra(EXTRA_CURRENT_DIR_NAME,
                    currentDirectory != null ? currentDirectory.getName() : "");
            resultIntent.putExtra(EXTRA_CURRENT_DIR_PATH,
                    currentDirectory != null ? currentDirectory.getAbsolutePath() : "");

            // 允许“同时创建书架”（电子书导入）时：弹“是否添加电子书”确认框，选项与「添加漫画」**完全一致**
            // （互斥单选 + 「将所选文件夹创建为分组」勾选框）；确认后把建书架 / 建分组信息一并回传。
            if (allowCreateShelf) {
                String dirName = currentDirectory != null ? currentDirectory.getName() : "";
                boolean darkMode = comicStorage.loadDarkModeSetting();
                // 第一项**恒为**「在当前书架添加」（★2026-10-10 用户要求：不再按有没有「当前书架」
                // 分叉，旧文案「仅添加，不创建书架」已废弃并删除）。
                // inShelf 现在只用于决定要不要给出「同时新建分组」这一项。
                final boolean inShelf = currentShelfName != null;
                // 恰好勾选 1 个文件夹时：与「添加漫画」一致，书架名可在「该目录名 / 父目录名」间二选一
                final boolean singleFolder = pickedFolders.size() == 1;
                final String dirGroupName = !dirName.isEmpty() ? dirName : "新建分组";
                final File selFolder = singleFolder ? new File(pickedFolders.get(0)) : null;
                String parentName = dirName;
                if (singleFolder && (parentName == null || parentName.isEmpty())) {
                    File pf = selFolder.getParentFile();
                    if (pf != null) parentName = pf.getName();
                }
                final String fParentName = (parentName == null) ? "" : parentName;
                final String groupName = singleFolder ? selFolder.getName() : dirGroupName;

                // 互斥单选，顺序：在当前书架添加（★默认选中）/ 同时创建书架（选中目录名 / 父目录名 /
                // 当前目录名）/ 同时新建分组（仅书架内添加时出现）
                final RadioButton rbNone = GlassDialogs.radioOption(this, darkMode,
                        getString(R.string.add_in_current_shelf));
                final RadioButton rbSelected = singleFolder
                        ? GlassDialogs.radioOption(this, darkMode,
                                getString(R.string.create_shelf_together, selFolder.getName()))
                        : null;
                final RadioButton rbParent = singleFolder
                        ? GlassDialogs.radioOption(this, darkMode,
                                getString(R.string.create_shelf_together, fParentName))
                        : null;
                final RadioButton rbShelf = singleFolder
                        ? null
                        : GlassDialogs.radioOption(this, darkMode,
                                getString(R.string.create_shelf_together, dirName));
                final RadioButton rbGroup = inShelf
                        ? GlassDialogs.radioOption(this, darkMode,
                                getString(R.string.create_group_in_shelf, groupName))
                        : null;
                rbNone.setChecked(true);
                RadioGroup rg;
                if (singleFolder) {
                    rg = (rbGroup != null)
                            ? GlassDialogs.radioGroup(this, rbNone, rbSelected, rbParent, rbGroup)
                            : GlassDialogs.radioGroup(this, rbNone, rbSelected, rbParent);
                } else {
                    rg = (rbGroup != null)
                            ? GlassDialogs.radioGroup(this, rbNone, rbShelf, rbGroup)
                            : GlassDialogs.radioGroup(this, rbNone, rbShelf);
                }
                // 勾选里有文件夹时，额外给出独立勾选框「将所选文件夹创建为分组（N 个）」
                // （勾上后「同时新建分组」隐藏 —— 两者语义互斥，见 buildAddOptionsView）
                final AddOptions addOptions = buildAddOptionsView(darkMode, rg, rbNone, rbGroup,
                        pickedFolders);
                GlassDialogs.showCheckable(this, darkMode,
                        getString(R.string.ebook_confirm_add),
                        buildFolderExpandHint(darkMode, pickedFolders, selectedPaths.size()),
                        addOptions.view,
                        getString(R.string.confirm), (checked) -> {
                            boolean createShelf;
                            String shelfName;
                            if (rbSelected != null && rbSelected.isChecked()) {
                                createShelf = true;
                                shelfName = selFolder.getName();
                            } else if (rbParent != null && rbParent.isChecked()) {
                                createShelf = true;
                                shelfName = fParentName;
                            } else if (rbShelf != null && rbShelf.isChecked()) {
                                createShelf = true;
                                shelfName = dirName;
                            } else {
                                createShelf = false;
                                shelfName = "";
                            }
                            boolean createGroup = !createShelf && rbGroup != null && rbGroup.isChecked();
                            boolean groupPerFolder = addOptions.isFolderGroupChecked();
                            if (groupPerFolder) createGroup = false;
                            resultIntent.putExtra(EXTRA_CREATE_SHELF, createShelf);
                            resultIntent.putExtra(EXTRA_SHELF_NAME, shelfName);
                            // 不新建书架：留在「当前书架」，并把本批电子书整组装进用该名字新建的分组
                            resultIntent.putExtra(EXTRA_CREATE_GROUP, createGroup);
                            resultIntent.putExtra(EXTRA_GROUP_NAME, createGroup ? groupName : "");
                            // 「将所选文件夹创建为分组」：连同勾选的文件夹清单一起回传，调用方据此各自建组
                            resultIntent.putExtra(EXTRA_GROUP_PER_FOLDER, groupPerFolder);
                            if (groupPerFolder && !pickedFolders.isEmpty()) {
                                resultIntent.putStringArrayListExtra(EXTRA_GROUP_FOLDER_DIRS,
                                        new ArrayList<>(pickedFolders));
                            }
                            setResult(RESULT_OK, resultIntent);
                            finish();
                        },
                        getString(R.string.cancel), null);
                return;
            }
            setResult(RESULT_OK, resultIntent);
            finish();
            return;
        }

        // 展开：递归扫描勾选文件夹下**所有层级**的子文件夹（重 IO）→ 先在后台算好，算完重入本方法。
        // 结果按「排序后的选中路径」做签名一次性缓存，选择一变旧结果自动作废。
        DirExpandResult expand = takeDirExpansion(selectedPaths);
        if (expand == null) {
            startDirExpansion(selectedPaths);
            return;
        }
        final ArrayList<String> paths = expand.paths;
        final int subFileTotal = expand.subFolderTotal;
        final java.util.List<String> folderNames = expand.folderNames;
        final java.util.List<Integer> folderCounts = expand.folderCounts;
        final java.util.List<String> groupFolderDirs = expand.groupFolderDirs;

        String dirName = currentDirectory != null ? currentDirectory.getName() : "";
        Log.i(TAG, "FileBrowserActivity: 提交选择 - 选中: " + selectedPaths.size()
                + ", 展开后: " + paths.size() + ", 子文件: " + subFileTotal);

        // 确认框下方提示：本次会一并将多少"各级子文件夹"加入，并列出每个选中目录的数量
        View body = null;
        if (subFileTotal > 0) {
            boolean dark = comicStorage.loadDarkModeSetting();
            TextView hint = new TextView(this);
            StringBuilder sb = new StringBuilder();
            sb.append(getString(R.string.add_comic_subfile_header, subFileTotal));
            for (int i = 0; i < folderNames.size(); i++) {
                int c = folderCounts.get(i);
                if (c <= 0) continue; // 没有子文件的文件夹不在明细中列出
                sb.append("\n• ").append(folderNames.get(i))
                        .append("：").append(c).append(" 个项目");
            }
            hint.setText(sb.toString());
            hint.setTextSize(13);
            hint.setTextColor(ContextCompat.getColor(this,
                    dark ? R.color.textSecondary : R.color.dialog_text_secondary_light));
            int pad = (int) (12 * getResources().getDisplayMetrics().density + 0.5f);
            hint.setPadding(0, pad, 0, pad);
            // 明细可能几十行（目录多、名称长），必须限制高度并允许上下滚动，
            // 否则会把下方的「同时创建书架」勾选框和确定/取消按钮顶出屏幕
            body = GlassDialogs.scrollableBody(this, hint);
        }

        boolean dark = comicStorage.loadDarkModeSetting();

        // 选中文件夹：仅当用户勾选的目录恰好 1 个时，提供「用父目录名 / 用选中目录名」二选一的书架名
        List<File> selFolders = new ArrayList<>();
        for (String p : selectedPaths) {
            File f = new File(p);
            if (f.isDirectory()) selFolders.add(f);
        }
        boolean singleFolder = selFolders.size() == 1;


        if (singleFolder) {
            // 父目录（当前浏览目录）：兜底用选中文件夹的上一层，保证文案里始终有名字
            String parentName = dirName;
            String parentPath = currentDirectory != null ? currentDirectory.getAbsolutePath() : "";
            if (parentName == null || parentName.isEmpty()) {
                File pf = selFolders.get(0).getParentFile();
                if (pf != null) {
                    parentName = pf.getName();
                    parentPath = pf.getAbsolutePath();
                }
            }
            final String fParentName = parentName;
            final String fParentPath = parentPath;
            final File selFolder = selFolders.get(0);

            // 互斥单选，顺序：在当前书架添加（★默认选中）/ 同时创建书架（选中的目录名）
            // / 同时创建书架（父目录名）/ 同时新建分组（仅书架内添加时出现）
            final boolean inShelf = currentShelfName != null;
            final RadioButton rbNone = GlassDialogs.radioOption(this, dark,
                    getString(R.string.add_in_current_shelf));
            final RadioButton rbSelected = GlassDialogs.radioOption(this, dark,
                    getString(R.string.create_shelf_together, selFolder.getName()));
            final RadioButton rbParent = GlassDialogs.radioOption(this, dark,
                    getString(R.string.create_shelf_together, fParentName));
            // 「同时新建分组」：仅当本次是从某个书架内发起的添加才提供（首页添加无书架可挂）。
            // 分组名沿用书架名同一套命名规则，取「选中的那个文件夹」的名字。
            final String groupNameOfFolder = selFolder.getName();
            final RadioButton rbGroup = inShelf
                    ? GlassDialogs.radioOption(this, dark,
                            getString(R.string.create_group_in_shelf, groupNameOfFolder))
                    : null;
            rbNone.setChecked(true);
            RadioGroup rg = (rbGroup != null)
                    ? GlassDialogs.radioGroup(this, rbNone, rbSelected, rbParent, rbGroup)
                    : GlassDialogs.radioGroup(this, rbNone, rbSelected, rbParent);
            // 勾选里有文件夹时，在单选区下方再挂一个独立勾选框「将所选文件夹创建为分组」
            // （勾上后「同时新建分组」会隐藏 —— 两者语义互斥，见 buildAddOptionsView）
            final AddOptions addOptions = buildAddOptionsView(dark, rg, rbNone, rbGroup,
                    groupFolderDirs);
            GlassDialogs.showCheckable(this, dark, getString(R.string.confirm_add_comic), body,
                    addOptions.view,
                    getString(R.string.confirm), (checked) -> {
                        boolean createShelf;
                        boolean createGroup;
                        String shelfName;
                        String shelfDir;
                        String groupName;
                        if (rbSelected.isChecked()) {
                            // 书架名/来源目录都取「选中的那个文件夹」本身
                            createShelf = true;
                            createGroup = false;
                            shelfName = selFolder.getName();
                            shelfDir = selFolder.getAbsolutePath();
                            groupName = "";
                        } else if (rbParent.isChecked()) {
                            createShelf = true;
                            createGroup = false;
                            shelfName = fParentName;
                            shelfDir = fParentPath;
                            groupName = "";
                        } else if (rbGroup != null && rbGroup.isChecked()) {
                            // 不新建书架：留在「当前书架」，并在其下用该名字新建一个分组装本次添加的漫画
                            createShelf = false;
                            groupName = groupNameOfFolder;
                            shelfName = "";
                            shelfDir = "";
                            createGroup = true;
                        } else {
                            createShelf = false;
                            createGroup = false;
                            shelfName = "";
                            shelfDir = "";
                            groupName = "";
                        }
                        // 「将所选文件夹创建为分组」是独立勾选项，与「同时新建分组（整批一个组）」互斥
                        boolean groupPerFolder = addOptions.isFolderGroupChecked();
                        if (groupPerFolder) createGroup = false;
                        sendAddResult(paths, dirName, createShelf, shelfName, shelfDir,
                                createGroup, groupName, groupPerFolder, groupFolderDirs);
                    },
                    getString(R.string.cancel), null);
        } else {
            // 多目录 / 纯文件：互斥单选「在当前书架添加（★默认选中）/ 同时创建书架：父目录名 /
            // 同时新建分组（仅书架内添加时出现）」；第一项恒用「在当前书架添加」（见上）
            final String parentPath = currentDirectory != null ? currentDirectory.getAbsolutePath() : "";
            final boolean inShelf = currentShelfName != null;
            final RadioButton rbNone = GlassDialogs.radioOption(this, dark,
                    getString(R.string.add_in_current_shelf));
            final RadioButton rbShelf = GlassDialogs.radioOption(this, dark,
                    getString(R.string.create_shelf_together, dirName));
            // 「同时新建分组」：同上，仅书架内添加才提供；分组名取当前浏览目录名
            final String groupNameOfDir = !dirName.isEmpty() ? dirName : "新建分组";
            final RadioButton rbGroup = inShelf
                    ? GlassDialogs.radioOption(this, dark,
                            getString(R.string.create_group_in_shelf, groupNameOfDir))
                    : null;
            rbNone.setChecked(true);
            RadioGroup rg = (rbGroup != null)
                    ? GlassDialogs.radioGroup(this, rbNone, rbShelf, rbGroup)
                    : GlassDialogs.radioGroup(this, rbNone, rbShelf);
            // 同上：勾选里有文件夹时额外给出「将所选文件夹创建为分组」勾选框
            final AddOptions addOptions = buildAddOptionsView(dark, rg, rbNone, rbGroup,
                    groupFolderDirs);
            GlassDialogs.showCheckable(this, dark, getString(R.string.confirm_add_comic), body,
                    addOptions.view,
                    getString(R.string.confirm), (checked) -> {
                        boolean createShelf = rbShelf.isChecked();
                        boolean createGroup = !createShelf && rbGroup != null && rbGroup.isChecked();
                        boolean groupPerFolder = addOptions.isFolderGroupChecked();
                        if (groupPerFolder) createGroup = false;
                        sendAddResult(paths, dirName, createShelf,
                                createShelf ? dirName : "",
                                createShelf ? parentPath : "",
                                createGroup, createGroup ? groupNameOfDir : "",
                                groupPerFolder, groupFolderDirs);
                    },
                    getString(R.string.cancel), null);
        }
    }

    /**
     * 选择器模式（允许勾选文件夹）下，把勾选的文件夹展开成其中的 .txt 书单（含各级子目录），
     * 与直接勾选的文件合并去重并保序；已在书库里的同名书自动剔除（电子书书库以文件名认书），
     * 避免「整个目录加过一次后，再点一次又把几十本重导一遍」。
     * <p>扫描规则与列表里文件夹「已添加」判定（{@code FileUtils.isAllTxtAdded}）同源，两边永远一致。</p>
     * <p>★跳过「已导入」用的是绝对路径（{@code addedPaths}），与列表星标、与漫画同一把尺。</p>
     */
    private ArrayList<String> expandPickedFolders(ArrayList<String> selectedPaths, Set<String> addedPaths) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String p : selectedPaths) {
            File f = new File(p);
            if (f.isDirectory()) {
                java.util.LinkedHashSet<String> txts = new java.util.LinkedHashSet<>();
                FileUtils.collectTxtFiles(f, txts);
                for (String t : txts) {
                    // ★collectTxtFiles 产出的就是 pathKey 形态的绝对路径，直接拿去比对
                    if (addedPaths != null && addedPaths.contains(t)) continue; // 已导入过 → 不再重复导入
                    out.add(t);
                }
            } else {
                out.add(p);
            }
        }
        return new ArrayList<>(out);
    }

    /**
     * 后台把勾选的文件夹展开成 .txt 书单（递归扫子树是重 IO，绝不能在主线程做），
     * 完成后回主线程重走一遍 {@link #commitSelection()} —— 届时直接消费展开结果。
     */
    private void startFolderExpansion(final ArrayList<String> selectedPaths) {
        final String sig = pickSignature(selectedPaths);
        final ArrayList<String> snapshot = new ArrayList<>(selectedPaths);
        // 快照「已添加路径」集合：后台线程要读它，别和主线程的写碰在一起
        final Set<String> addedPaths = new HashSet<>(addedBookPathSet);
        if (addButton != null) addButton.setEnabled(false);
        FileUtils.makeText(this, "正在统计所选文件夹…");
        pickExpandExecutor.execute(() -> {
            final ArrayList<String> expanded = expandPickedFolders(snapshot, addedPaths);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                // 恢复「确定」按钮状态（展开期间被禁用），随后重入提交
                if (fileAdapter != null) updateSelectionUi(fileAdapter.getSelectedPaths().size());
                if (expanded.isEmpty()) {
                    FileUtils.makeText(this, "勾选的文件夹里没有可导入的电子书");
                    return;
                }
                pickExpandResult = expanded;
                pickExpandSignature = sig;
                commitSelection();
            });
        });
    }

    /**
     * 取「勾选文件夹展开结果」：命中则消费掉（一次性）；未命中（尚未展开 / 选择已变化）返回 null。
     */
    private ArrayList<String> takePickExpansion(ArrayList<String> selectedPaths) {
        String sig = pickSignature(selectedPaths);
        ArrayList<String> result = pickExpandResult;
        String cachedSig = pickExpandSignature;
        pickExpandResult = null;
        pickExpandSignature = null;
        if (result == null || cachedSig == null || !cachedSig.equals(sig)) return null;
        return result;
    }

    /** 「添加漫画」目录展开结果：待加入路径 + 每个勾选文件夹递归命中的项目数（确认框明细用） */
    private static final class DirExpandResult {
        final ArrayList<String> paths;
        final java.util.List<String> folderNames;
        final java.util.List<Integer> folderCounts;
        final java.util.List<String> groupFolderDirs;
        final int subFolderTotal;

        DirExpandResult(ArrayList<String> paths, java.util.List<String> folderNames,
                        java.util.List<Integer> folderCounts, java.util.List<String> groupFolderDirs,
                        int subFolderTotal) {
            this.paths = paths;
            this.folderNames = folderNames;
            this.folderCounts = folderCounts;
            this.groupFolderDirs = groupFolderDirs;
            this.subFolderTotal = subFolderTotal;
        }
    }

    /** 递归展开的最大层级（与 FileUtils 里 .txt 扫描的上限同量级，兜底防符号链接成环） */
    private static final int MAX_DIR_EXPAND_DEPTH = 12;
    /** 一次展开最多下钻的目录数：超大目录树的保护阀，超了就不再往里钻（避免扫描跑不完） */
    private static final int MAX_DIR_EXPAND_VISITS = 6000;

    /**
     * 递归展开勾选的文件夹：**所有层级**里「显示规则允许、且自身含可读漫画内容」的子文件夹
     * 都作为一本书加入 —— 原实现只展开直接子文件夹（一层），漫画放在「作者 / 系列 / 卷」这类
     * 深目录里就漏加了。
     * <p>勾选的父文件夹本身始终保留在结果里（顺序在前，用于回溯目录），它是否作为一本漫画加入，
     * 仍由 MainActivity 按「是否含可读内容」判定，这里不替它做决定。</p>
     * <p>★重 IO：每层都要 listFiles + 判内容，只能后台调用（见 {@link #startDirExpansion}）。</p>
     */
    private DirExpandResult expandDirsRecursively(ArrayList<String> selectedPaths) {
        java.util.LinkedHashSet<String> expandedSet = new java.util.LinkedHashSet<>(selectedPaths);
        java.util.List<String> folderNames = new java.util.ArrayList<>();
        java.util.List<Integer> folderCounts = new java.util.ArrayList<>();
        java.util.List<String> groupFolderDirs = new java.util.ArrayList<>();
        int[] budget = {MAX_DIR_EXPAND_VISITS};
        int total = 0;
        for (String path : selectedPaths) {
            File f = new File(path);
            if (f.isDirectory()) {
                groupFolderDirs.add(f.getAbsolutePath());
                int c = collectDescendantDirs(f, expandedSet, 1, budget);
                total += c;
                folderNames.add(f.getName());
                folderCounts.add(c);
                // 父文件夹加入集合（保持顺序 / 用于回溯目录），本体是否有内容在添加时判定
                expandedSet.add(f.getAbsolutePath());
            } else {
                expandedSet.add(f.getAbsolutePath());
            }
        }
        return new DirExpandResult(new ArrayList<>(expandedSet), folderNames, folderCounts,
                groupFolderDirs, total);
    }

    /** 单棵子树递归：返回本次新加入「待添加」的文件夹个数；隐藏 / 系统目录整枝跳过 */
    private int collectDescendantDirs(File dir, java.util.Set<String> out, int depth, int[] budget) {
        if (dir == null || depth > MAX_DIR_EXPAND_DEPTH || budget[0] <= 0) return 0;
        File[] children = dir.listFiles();
        if (children == null) return 0;
        int added = 0;
        for (File child : children) {
            if (budget[0] <= 0) break;
            if (!child.isDirectory()) continue;
            if (!shouldShowFile(child)) continue;
            budget[0]--;
            if (FileUtils.hasReadableComicContent(child) && out.add(child.getAbsolutePath())) {
                added++;
            }
            added += collectDescendantDirs(child, out, depth + 1, budget);
        }
        return added;
    }

    /** 后台展开勾选的文件夹（递归所有层级），算完回主线程重入 {@link #commitSelection()} 弹确认框 */
    private void startDirExpansion(final ArrayList<String> selectedPaths) {
        final String sig = pickSignature(selectedPaths);
        final ArrayList<String> snapshot = new ArrayList<>(selectedPaths);
        if (addButton != null) addButton.setEnabled(false);
        FileUtils.makeText(this, "正在统计所选文件夹…");
        pickExpandExecutor.execute(() -> {
            final DirExpandResult result = expandDirsRecursively(snapshot);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                // 恢复「确定」按钮状态（展开期间被禁用），随后重入提交
                if (fileAdapter != null) updateSelectionUi(fileAdapter.getSelectedPaths().size());
                dirExpandResult = result;
                dirExpandSignature = sig;
                commitSelection();
            });
        });
    }

    /** 取「添加漫画」的目录展开结果：命中则消费掉（一次性）；未命中（还没算完 / 选择变了）返回 null */
    private DirExpandResult takeDirExpansion(ArrayList<String> selectedPaths) {
        String sig = pickSignature(selectedPaths);
        DirExpandResult result = dirExpandResult;
        String cachedSig = dirExpandSignature;
        dirExpandResult = null;
        dirExpandSignature = null;
        if (result == null || cachedSig == null || !cachedSig.equals(sig)) return null;
        return result;
    }

    /** 选择签名：用「排序后的选中路径」标识一次展开请求，选择一变旧结果就作废。 */
    private static String pickSignature(ArrayList<String> selectedPaths) {
        ArrayList<String> copy = new ArrayList<>(selectedPaths);
        java.util.Collections.sort(copy);
        return copy.toString();
    }

    /**
     * 「是否添加电子书」确认框的正文提示：勾选的文件夹会被展开，这里告知本次实际会加入多少本。
     * 没有勾选文件夹时返回 null（正文留空，维持原样）。
     */
    private View buildFolderExpandHint(boolean dark, List<String> pickedFolders, int bookCount) {
        if (pickedFolders == null || pickedFolders.isEmpty()) return null;
        TextView hint = new TextView(this);
        hint.setText("本次将加入 " + bookCount + " 本电子书\n（勾选的文件夹已自动展开其中的全部 .txt）");
        hint.setTextSize(13);
        hint.setTextColor(ContextCompat.getColor(this,
                dark ? R.color.textSecondary : R.color.dialog_text_secondary_light));
        int pad = (int) (12 * getResources().getDisplayMetrics().density + 0.5f);
        hint.setPadding(0, pad, 0, pad);
        return hint;
    }

    /**
     * 回传添加结果（是否创建书架、书架名、书架对应的源目录、是否在当前书架建分组、
     * 是否按所选文件夹建分组）给 MainActivity。
     */
    private void sendAddResult(ArrayList<String> paths, String dirName,
                              boolean createShelf, String shelfName, String shelfDir,
                              boolean createGroup, String groupName,
                              boolean groupPerFolder, List<String> groupFolderDirs) {
        Intent resultIntent = new Intent();
        resultIntent.putStringArrayListExtra(EXTRA_SELECTED_PATHS, paths);
        resultIntent.putExtra(EXTRA_CURRENT_DIR_NAME, dirName);
        resultIntent.putExtra(EXTRA_CURRENT_DIR_PATH,
                currentDirectory != null ? currentDirectory.getAbsolutePath() : "");
        resultIntent.putExtra(EXTRA_CREATE_SHELF, createShelf);
        resultIntent.putExtra(EXTRA_SHELF_NAME, shelfName != null ? shelfName : "");
        resultIntent.putExtra(EXTRA_SHELF_DIR, shelfDir != null ? shelfDir : "");
        // 「同时新建分组」：与建书架互斥；MainActivity 据此在目标书架下建分组并装入本批漫画
        resultIntent.putExtra(EXTRA_CREATE_GROUP, createGroup);
        resultIntent.putExtra(EXTRA_GROUP_NAME, groupName != null ? groupName : "");
        // 「将所选文件夹创建为分组」：连同勾选的文件夹清单一起回传，MainActivity 据此各自建组
        resultIntent.putExtra(EXTRA_GROUP_PER_FOLDER, groupPerFolder);
        if (groupPerFolder && groupFolderDirs != null && !groupFolderDirs.isEmpty()) {
            resultIntent.putStringArrayListExtra(EXTRA_GROUP_FOLDER_DIRS,
                    new ArrayList<>(groupFolderDirs));
        }
        setResult(RESULT_OK, resultIntent);
        finish();
    }

    /**
     * 构建「添加漫画」确认框的选项区：互斥单选组，可在其下方再挂一个独立勾选框
     * 「将所选文件夹创建为分组（N 个）」。
     * <p>两个选项的语义互斥：勾选框是「勾选的每个文件夹各建一个分组」，单选里的
     * 「同时新建分组」是「整批装进同一个分组」。勾选期间把后者隐藏掉；
     * 若它此刻正被选中，回落到「在当前书架添加」。</p>
     *
     * @param folderDirs 本次勾选的文件夹路径；为空（或 null）时不显示勾选框
     */
    private AddOptions buildAddOptionsView(boolean dark, RadioGroup rg, RadioButton rbNone,
                                           RadioButton rbGroup, List<String> folderDirs) {
        if (folderDirs == null || folderDirs.isEmpty()) {
            return new AddOptions(rg, null);
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(rg, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final CheckBox cb = GlassDialogs.checkOption(this, dark,
                getString(R.string.create_group_per_folder, folderDirs.size()));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (8 * getResources().getDisplayMetrics().density + 0.5f);
        box.addView(cb, lp);
        if (rbGroup != null) {
            cb.setOnCheckedChangeListener((v, checked) -> {
                if (checked) {
                    if (rbGroup.isChecked()) rbNone.setChecked(true);
                    rbGroup.setVisibility(View.GONE);
                } else {
                    rbGroup.setVisibility(View.VISIBLE);
                }
            });
        }
        return new AddOptions(box, cb);
    }

    /** {@link #buildAddOptionsView} 的结果：选项区视图 + 勾选框（勾选里没有文件夹时为 null） */
    private static final class AddOptions {
        final View view;
        final CheckBox folderGroupCheck;

        AddOptions(View view, CheckBox folderGroupCheck) {
            this.view = view;
            this.folderGroupCheck = folderGroupCheck;
        }

        /** 是否勾选了「将所选文件夹创建为分组」 */
        boolean isFolderGroupChecked() {
            return folderGroupCheck != null && folderGroupCheck.isChecked();
        }
    }
}