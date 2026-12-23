package com.comicreader.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import com.comicreader.models.BookShelf;
import com.comicreader.models.Comic;
import com.comicreader.models.ComicGroup;
import com.comicreader.models.PageFavorite;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class ComicStorage {
    private static final String TAG = "ComicStorage";
    // 书架相关常量
    private static final String KEY_BOOKSHELVES = "bookshelves";
    private static final String KEY_COMICS = "comics";

    // 旧的漫画路径相关常量（兼容旧版本）
    private static final String KEY_COMIC_PATHS = "comic_paths";
    private static final String KEY_READING_PROGRESS = "reading_progress_";
    private static final String KEY_LAST_READ_TIME = "last_read_time_"; // 最后阅读时间
    private static final String KEY_FAVORITE_STATUS = "favorite_status_"; // 收藏状态
    private static final String KEY_DARK_MODE = "dark_mode"; // 深色模式设置
    private static final String KEY_SORT_TYPE = "sort_type"; // 排序类型设置（漫画）
    private static final String KEY_BOOKSHELF_SORT_TYPE = "bookshelf_sort_type"; // 排序类型设置（书架）
    private static final String KEY_SORT_DEFAULT_MIGRATED = "sort_default_migrated"; // 排序默认值已迁移过一次（只跑一次）
    private static final String KEY_SHOW_READ_PROGRESS = "show_read_progress"; // 是否显示缩略图阅读进度（左上角进度总页数 + 右下角收藏）
    private static final String KEY_BOOKSHELF_STYLE = "bookshelf_style"; // 书架展示样式：native/cardwall/bottomtab
    private static final String KEY_FAB_POS_X = "fab_pos_x"; // 悬浮球中心 X 归一化坐标（0..1）
    private static final String KEY_FAB_POS_Y = "fab_pos_y"; // 悬浮球中心 Y 归一化坐标（0..1）
    private static final String KEY_READER_COMPARE_ENABLED = "reader_compare_enabled"; // 阅读对比功能开关（默认关闭）
    private static final String KEY_COMPARE_WIN_X = "compare_win_x"; // 对比悬浮窗中心 X 归一化坐标（0..1）
    private static final String KEY_COMPARE_WIN_Y = "compare_win_y"; // 对比悬浮窗中心 Y 归一化坐标（0..1）
    private static final String KEY_COMPARE_WIN_SCALE_X = "compare_win_scale_x"; // 对比悬浮窗宽度比例（1f~2f，默认 1f）
    private static final String KEY_COMPARE_WIN_SCALE_Y = "compare_win_scale_y"; // 对比悬浮窗高度比例（1f~2f，默认 1f）
    private static final String KEY_HELP_SHOWN = "help_shown"; // 帮助提示是否已显示

    // 阅读设置相关常量
    private static final String KEY_READING_MODE = "reading_mode"; // "single" 或 "double"
    private static final String KEY_READING_ORDER = "reading_order"; // "left_to_right" 或 "right_to_left"
    private static final String KEY_PAGE_NUMBER_POSITION = "page_number_position"; // 0: 上边, 1: 下边, 2: 关闭
    private static final String KEY_READING_AUTO_ROTATE = "reading_auto_rotate"; // true 或 false
    private static final String KEY_PAGE_MODE = "page_mode"; // 0: 经典模式, 1: 全屏模式, 2: 左右模式
    private static final String KEY_BRIGHTNESS_VALUE = "brightness_value"; // 亮度值 0.01~1.0，-1 表示跟随系统
    private static final String KEY_DISPLAY_MODE = "display_mode"; // 0: 左右, 1: 上下
    private static final String KEY_DOUBLE_PAGE_FLIP_COUNT = "double_page_flip_count"; // 0: 翻1页, 1: 翻2页
    private static final String KEY_PDF_VIEW_MODE = "pdf_view_mode"; // 0: 分页阅读, 1: 连续滚动阅读（仅 PDF 生效）
    private static final String KEY_AUTO_NEXT_CHAPTER = "auto_next_chapter"; // 边界翻页提示打开上下章（仅开启时生效）
    private static final String KEY_PAGE_FAVORITES = "page_favorites_v1"; // 单页收藏列表（JSON 数组，跨漫画）
    // 目录浏览状态（当前书架页 + 滚动位置），用于华为等后台回收/返回目录后恢复到原位置
    private static final String KEY_BROWSE_PAGER = "browse_pager"; // 当前 ViewPager 页面（0=首页，>=1 对应书架序号+1），仅作兜底
    private static final String KEY_BROWSE_SHELF_ID = "browse_shelf_id"; // 当前选中书架的 ID（优先于索引恢复，避免书架重排后错位）
    private static final String KEY_BROWSE_SCROLL_POS = "browse_scroll_pos"; // 当前页首个可见项 position
    private static final String KEY_BROWSE_SCROLL_OFF = "browse_scroll_off"; // 当前页首个可见项顶部偏移
    private static final String KEY_BROWSE_TAB = "browse_tab"; // 上次停留的模式（0=漫画页, 1=电子书页）

    private SharedPreferences preferences;

    public ComicStorage(Context context) {
        preferences = PreferenceManager.getDefaultSharedPreferences(context);
    }

    public void saveComicPaths(List<String> paths) {
        Set<String> pathSet = new HashSet<>(paths);
        preferences.edit().putStringSet(KEY_COMIC_PATHS, pathSet).apply();
    }

    public List<String> loadComicPaths() {
        Set<String> pathSet = preferences.getStringSet(KEY_COMIC_PATHS, new HashSet<>());
        return new ArrayList<>(pathSet);
    }

    public void addComicPath(String path) {
        List<String> paths = loadComicPaths();
        if (!paths.contains(path)) {
            paths.add(path);
            saveComicPaths(paths);
        }
    }

    /**
     * 批量添加漫画路径：一次性读 + 写，避免循环调用 addComicPath 导致的 O(n^2) 反复读写全量路径集合。
     */
    public void addComicPaths(java.util.Collection<String> newPaths) {
        if (newPaths == null || newPaths.isEmpty()) return;
        List<String> paths = loadComicPaths();
        java.util.Set<String> set = new java.util.HashSet<>(paths);
        boolean changed = false;
        for (String p : newPaths) {
            if (p != null && set.add(p)) {
                changed = true;
            }
        }
        if (changed) {
            saveComicPaths(new ArrayList<>(set));
        }
    }

    // ========== “以目录整体纳入书架”的目录集合（供文件浏览器 O(1) 标记“已添加”，免递归扫描） ==========
    private static final String KEY_SHELF_DIRS = "shelf_dirs";

    /** 记录某目录以整体方式纳入书架（勾选“同时创建书架”添加时调用）。 */
    public void addShelfDir(String dirPath) {
        if (dirPath == null || dirPath.isEmpty()) return;
        String key = dirPath.replace("\\", "/");
        Set<String> set = new HashSet<>(loadShelfDirs());
        if (set.add(key)) {
            preferences.edit().putStringSet(KEY_SHELF_DIRS, set).apply();
        }
    }

    /** 读取全部“已纳入书架”的目录路径集合（绝对路径，分隔符统一为 /）；返回副本避免外部修改内部引用。 */
    public Set<String> loadShelfDirs() {
        Set<String> set = preferences.getStringSet(KEY_SHELF_DIRS, new HashSet<>());
        return new HashSet<>(set);
    }

    /** 判断某目录是否已作为整体纳入书架。 */
    public boolean isShelfDirAdded(String dirPath) {
        if (dirPath == null || dirPath.isEmpty()) return false;
        return loadShelfDirs().contains(dirPath.replace("\\", "/"));
    }

    /** 移除某目录的“已纳入书架”标记（删除书架时调用，使文件浏览器不再误标该目录为已添加）。 */
    public void removeShelfDir(String dirPath) {
        if (dirPath == null || dirPath.isEmpty()) return;
        String key = dirPath.replace("\\", "/");
        Set<String> set = new HashSet<>(loadShelfDirs());
        if (set.remove(key)) {
            preferences.edit().putStringSet(KEY_SHELF_DIRS, set).apply();
        }
    }

    /**
     * 清除全部书架与漫画数据（用户内容数据），用于「设置 → 其他设置 → 清除数据」。
     * 清理范围：
     *  - 每本漫画的阅读进度、最后阅读时间、收藏状态（旧版 per-path 数据）；
     *  - 每本漫画的新版对象（comic_<id>，含可能残留的孤立项）；
     *  - 漫画路径集合、书架集合、以及「目录整体纳入书架」记录集合。
     * 注意：不清除主题、深色模式、排序、阅读设置、悬浮球位置等 App 设置，仅清用户内容。
     */
    public void clearAllData() {
        SharedPreferences.Editor editor = preferences.edit();

        // 1) 清理每本漫画的关联数据（旧版 per-path：进度 / 收藏 / 最后阅读时间）
        List<String> paths = loadComicPaths();
        for (String path : paths) {
            editor.remove(KEY_READING_PROGRESS + path);
            editor.remove(KEY_LAST_READ_TIME + path);
            editor.remove(KEY_FAVORITE_STATUS + path);
            // 新版 comic_<id> 对象（id 由 path 派生，构造失败时跳过该对象清理）
            try {
                Comic comic = new Comic(path, null);
                editor.remove("comic_" + comic.getId());
            } catch (Exception ignored) {
                // path 无法构造 Comic 时忽略
            }
        }

        // 2) 清理可能残留的孤立 comic_<id> 对象（路径已不在列表中但对象仍在）
        for (String key : preferences.getAll().keySet()) {
            if (key.startsWith("comic_")) {
                editor.remove(key);
            }
        }

        // 3) 清空主数据集合
        editor.remove(KEY_PAGE_FAVORITES); // 同时清除全部单页收藏
        editor.remove(KEY_COMIC_PATHS);
        editor.remove(KEY_COMICS);
        editor.remove(KEY_BOOKSHELVES);
        editor.remove(KEY_SHELF_DIRS);
        editor.remove(KEY_COMIC_GROUPS); // 清除全部分组（分组只有一层，随书架数据一并清空）

        // 同时作废分组解析缓存（内存态，仅本次进程有效）
        synchronized (groupsCacheLock) {
            groupsCacheRaw = null;
            groupsCacheParsed = null;
        }

        editor.apply();
        Log.i(TAG, "ComicStorage: 已清除全部书架与漫画数据");
    }

    public void removeComicPath(String path) {
        List<String> paths = loadComicPaths();
        paths.remove(path);
        saveComicPaths(paths);

        // 同时删除阅读进度、最后阅读时间和收藏状态（旧版本数据）
        preferences.edit().remove(KEY_READING_PROGRESS + path).apply();
        preferences.edit().remove(KEY_LAST_READ_TIME + path).apply();
        preferences.edit().remove(KEY_FAVORITE_STATUS + path).apply();

        // 删除新版本数据
        try {
            Comic comic = new Comic(path, null);
            String comicKey = "comic_" + comic.getId();
            preferences.edit().remove(comicKey).apply();
            Log.i(TAG, "ComicStorage: 清除漫画新版本数据 - 路径: " + path + ", ID: " + comic.getId());
        } catch (Exception e) {
            Log.i(TAG, "清除漫画新版本数据失败: " + e.getMessage());
        }
    }

    public void saveReadingProgress(String comicPath, int pageIndex) {
        preferences.edit().putInt(KEY_READING_PROGRESS + comicPath, pageIndex).apply();
    }

    public int loadReadingProgress(String comicPath) {
        return preferences.getInt(KEY_READING_PROGRESS + comicPath, 0);
    }

    public boolean isComicAdded(String path) {
        List<String> paths = loadComicPaths();
        return paths.contains(path);
    }

    /**
     * 获取所有漫画数据
     * 从旧版本存储中获取所有漫画路径并创建Comic对象
     */
    public List<Comic> loadAllComics() {
        List<Comic> comics = new ArrayList<>();
        List<String> paths = loadComicPaths();

        for (String path : paths) {
            try {
                Comic comic = new Comic(path, null);
                comics.add(comic);
            } catch (Exception e) {
                Log.i(TAG, "创建漫画对象失败 - 路径: " + path + ", 错误: " + e.getMessage());
            }
        }

        return comics;
    }

    // 新增：保存最后阅读时间
    public void saveLastReadTime(String comicPath, long timestamp) {
        preferences.edit().putLong(KEY_LAST_READ_TIME + comicPath, timestamp).apply();
    }

    // 读取最后阅读时间
    public long loadLastReadTime(String comicPath) {
        return preferences.getLong(KEY_LAST_READ_TIME + comicPath, 0);
    }

    // 保存收藏状态
    public void saveFavoriteStatus(String comicPath, boolean isFavorite) {
        preferences.edit().putBoolean(KEY_FAVORITE_STATUS + comicPath, isFavorite).apply();
        Log.i(TAG, "ComicStorage: 保存收藏状态 - 路径: " + comicPath + ", 收藏状态: " + isFavorite);
    }

    // 读取收藏状态
    public boolean loadFavoriteStatus(String comicPath) {
        boolean status = preferences.getBoolean(KEY_FAVORITE_STATUS + comicPath, false);
        Log.i(TAG, "ComicStorage: 读取收藏状态 - 路径: " + comicPath + ", 收藏状态: " + status);
        return status;
    }

    // ========== 单页收藏（按「漫画路径 + 页码」唯一标识一页，跨漫画统一管理） ==========

    /** 收藏某漫画的某一页（同一页重复收藏为覆盖更新时间）。 */
    public void addPageFavorite(PageFavorite f) {
        if (f == null || f.pagePath == null) return;
        List<PageFavorite> list = loadAllPageFavoritesRaw();
        // 去重：同 path+page 只保留一条
        list.removeIf(x -> x.pagePath.equals(f.pagePath) && x.pageIndex == f.pageIndex);
        list.add(f);
        savePageFavorites(list);
        Log.i(TAG, "ComicStorage: 收藏页面 - 路径: " + f.pagePath + ", 页: " + f.pageIndex);
    }

    /** 取消某漫画某一页的收藏。 */
    public void removePageFavorite(String path, int pageIndex) {
        if (path == null) return;
        List<PageFavorite> list = loadAllPageFavoritesRaw();
        boolean changed = list.removeIf(x -> x.pagePath.equals(path) && x.pageIndex == pageIndex);
        if (changed) {
            savePageFavorites(list);
            Log.i(TAG, "ComicStorage: 取消收藏 - 路径: " + path + ", 页: " + pageIndex);
        }
    }

    /** 判断某漫画某页是否已收藏。 */
    public boolean isPageFavorited(String path, int pageIndex) {
        if (path == null) return false;
        for (PageFavorite f : loadAllPageFavoritesRaw()) {
            if (f.pagePath.equals(path) && f.pageIndex == pageIndex) return true;
        }
        return false;
    }

    /** 读取全部收藏，按收藏时间倒序（最新在前）。 */
    public List<PageFavorite> getAllPageFavorites() {
        List<PageFavorite> list = loadAllPageFavoritesRaw();
        list.sort((a, b) -> Long.compare(b.favoriteTime, a.favoriteTime));
        return list;
    }

    /** 读取原始收藏列表（不排序），用于内部增删后重写。 */
    private List<PageFavorite> loadAllPageFavoritesRaw() {
        List<PageFavorite> list = new ArrayList<>();
        try {
            String raw = preferences.getString(KEY_PAGE_FAVORITES, null);
            if (raw == null) return list;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                PageFavorite f = PageFavorite.fromJson(arr.optJSONObject(i));
                if (f != null && f.pagePath != null) list.add(f);
            }
        } catch (Exception e) {
            Log.i(TAG, "ComicStorage: 读取收藏列表失败 - " + e.getMessage());
        }
        return list;
    }

    /** 将收藏列表写回 SP（JSON 数组）。 */
    private void savePageFavorites(List<PageFavorite> list) {
        try {
            JSONArray arr = new JSONArray();
            for (PageFavorite f : list) arr.put(f.toJson());
            preferences.edit().putString(KEY_PAGE_FAVORITES, arr.toString()).apply();
        } catch (Exception e) {
            Log.i(TAG, "ComicStorage: 保存收藏列表失败 - " + e.getMessage());
        }
    }

    // 新增：默认文件夹路径相关方法
    private static final String KEY_DEFAULT_FOLDER_PATH = "default_folder_path";

    public String getDefaultFolderPath() {
        return preferences.getString(KEY_DEFAULT_FOLDER_PATH, null);
    }

    public void setDefaultFolderPath(String folderPath) {
        if (folderPath != null) {
            preferences.edit().putString(KEY_DEFAULT_FOLDER_PATH, folderPath).apply();
        } else {
            preferences.edit().remove(KEY_DEFAULT_FOLDER_PATH).apply();
        }
    }

    // 智能目录记忆相关方法
    private static final String KEY_LAST_IMAGE_FOLDER = "last_image_folder";
    private static final String KEY_LAST_PDF_FOLDER = "last_pdf_folder";
    private static final String KEY_LAST_ADDED_TYPE = "last_added_type"; // "image" 或 "pdf"

    // 保存上次添加的目录路径
    public void setLastAddedPath(String path, boolean isPdfFile) {
        String type = isPdfFile ? "pdf" : "image";
        String key = isPdfFile ? KEY_LAST_PDF_FOLDER : KEY_LAST_IMAGE_FOLDER;

        preferences.edit()
                .putString(key, path)
                .putString(KEY_LAST_ADDED_TYPE, type)
                .apply();

        Log.i(TAG, "ComicStorage: 保存上次添加路径 - 类型: " + type + ", 路径: " + path);
    }

    // 获取智能推荐的目录路径
    public String getSmartRecommendedPath() {
        String lastType = preferences.getString(KEY_LAST_ADDED_TYPE, null);
        if (lastType == null) {
            Log.i(TAG, "ComicStorage: 未找到上次添加类型记录");
            return null;
        }

        if ("image".equals(lastType)) {
            // 图片类型：直接返回上次保存的目录（用于导入书架功能）
            String lastImageFolder = preferences.getString(KEY_LAST_IMAGE_FOLDER, null);
            if (lastImageFolder != null) {
                Log.i(TAG, "ComicStorage: 推荐图片目录 - 上次图片目录: " + lastImageFolder);
                return lastImageFolder;
            }
        } else if ("pdf".equals(lastType)) {
            // PDF类型：返回原目录
            String lastPdfPath = preferences.getString(KEY_LAST_PDF_FOLDER, null);
            if (lastPdfPath != null) {
                File pdfFile = new File(lastPdfPath);
                String pdfFolderPath = pdfFile.getParent();
                Log.i(TAG, "ComicStorage: 推荐PDF原目录 - 上次PDF文件: " + lastPdfPath + ", 推荐目录: " + pdfFolderPath);
                return pdfFolderPath;
            }
        }

        return null;
    }

    // 视图模式相关方法
    private static final String KEY_FILE_BROWSER_VIEW_MODE = "file_browser_view_mode"; // "grid" 或 "list"

    // 保存文件浏览器视图模式
    public void setFileBrowserViewMode(boolean isGridMode) {
        String mode = isGridMode ? "grid" : "list";
        preferences.edit().putString(KEY_FILE_BROWSER_VIEW_MODE, mode).apply();
        Log.i(TAG, "ComicStorage: 保存文件浏览器视图模式 - " + mode);
    }

    // 获取文件浏览器视图模式
    public boolean getFileBrowserViewMode() {
        String mode = preferences.getString(KEY_FILE_BROWSER_VIEW_MODE, "list"); // 默认列表模式
        boolean isGridMode = "grid".equals(mode);
        Log.i(TAG, "ComicStorage: 读取文件浏览器视图模式 - " + mode + " (grid: " + isGridMode + ")");
        return isGridMode;
    }

    // 深色模式设置相关方法
    public void saveDarkModeSetting(boolean isDarkMode) {
        preferences.edit().putBoolean(KEY_DARK_MODE, isDarkMode).apply();
    }

    public boolean loadDarkModeSetting() {
        return preferences.getBoolean(KEY_DARK_MODE, true); // 默认开启深色模式
    }

    // 主页漫画视图大小：0=小(每行4个) 1=中(每行3个,默认) 2=大(每行2个) 3=列表(纵向行式)
    private static final String KEY_GRID_VIEW_SIZE = "grid_view_size";

    public void saveGridViewSize(int size) {
        preferences.edit().putInt(KEY_GRID_VIEW_SIZE, size).apply();
    }

    public int loadGridViewSize() {
        int v = preferences.getInt(KEY_GRID_VIEW_SIZE, 1); // 默认中等(3列)
        // ★范围必须含 3（列表）；早期写死 >2 夹到 1 会让「列表」永远失效（选了列表却显示为「中」）
        if (v < 0 || v > 3) v = 1;
        return v;
    }

    // 阅读页使用习惯：0=左手(默认) 1=右手（右手时「上下章」提示框的「是/否」按钮对调位置）
    private static final String KEY_HAND_HABIT = "hand_habit";

    public void saveHandHabit(int habit) {
        preferences.edit().putInt(KEY_HAND_HABIT, habit).apply();
    }

    public int loadHandHabit() {
        int v = preferences.getInt(KEY_HAND_HABIT, 0); // 默认左手
        if (v < 0 || v > 1) v = 0;
        return v;
    }

    // 首页缩略图模糊效果（三档循环）：0=未开启 1=轻度模糊 2=重度模糊，默认未开启
    public static final int BLUR_OFF = 0;   // 原始缩略图不模糊
    public static final int BLUR_LIGHT = 1; // 轻度模糊：BlurTransformation(50, 10)
    public static final int BLUR_HEAVY = 2; // 重度模糊：BlurTransformation(10, 5)
    // 注意：旧版本用 KEY_BLUR_EFFECT_OLD 存的是 boolean，SharedPreferences 不允许同键改类型，
    // 故新档位改用 KEY_BLUR_EFFECT_LEVEL(int)，并在首次读取时把旧 boolean 迁移过来（true→轻度），
    // 这样旧版用户升级不会因类型冲突而崩溃，且原「开/关」偏好尽量保留。
    private static final String KEY_BLUR_EFFECT_OLD = "blur_effect";
    private static final String KEY_BLUR_EFFECT_LEVEL = "blur_effect_level";

    public void saveBlurLevel(int level) {
        int v = level;
        if (v < BLUR_OFF || v > BLUR_HEAVY) v = BLUR_OFF;
        preferences.edit().putInt(KEY_BLUR_EFFECT_LEVEL, v).apply();
    }

    public int loadBlurLevel() {
        // 先读新键；存在且合法则直接返回
        int v = preferences.getInt(KEY_BLUR_EFFECT_LEVEL, -1);
        if (v >= BLUR_OFF && v <= BLUR_HEAVY) return v;
        // 新键缺失：尝试读取旧 boolean 并迁移（避免 ClassCastException），旧「开」映射为轻度模糊
        boolean old = preferences.getBoolean(KEY_BLUR_EFFECT_OLD, false);
        v = old ? BLUR_LIGHT : BLUR_OFF;
        preferences.edit().putInt(KEY_BLUR_EFFECT_LEVEL, v).remove(KEY_BLUR_EFFECT_OLD).apply();
        return v;
    }

    // 漫画列表滚动条左右位置设置（true=右侧，false=左侧）
    private static final String KEY_SCROLLBAR_ON_RIGHT = "scrollbar_on_right";

    public void saveScrollbarOnRight(boolean onRight) {
        preferences.edit().putBoolean(KEY_SCROLLBAR_ON_RIGHT, onRight).apply();
    }

    public boolean loadScrollbarOnRight() {
        return preferences.getBoolean(KEY_SCROLLBAR_ON_RIGHT, true); // 默认右侧
    }

    // ===== 浏览模式（设置 → 主题 → 浏览模式）=====
    // 开启后**不导入书库**，直接读磁盘目录：书库数据（comic_paths / book_shelves / comic_groups）
    // 零改动，这里只存「开关 / 根目录 / 上次停留目录 / 排序方式 / 排序方向」五项偏好。
    private static final String KEY_BROWSE_MODE = "browse_mode";            // 是否处于浏览模式
    private static final String KEY_BROWSE_ROOT = "browse_root";            // 浏览根目录（绝对路径）
    private static final String KEY_BROWSE_LAST_PATH = "browse_last_path";  // 上次停留的目录
    private static final String KEY_BROWSE_SORT_MODE = "browse_sort_mode";  // 0=时间 1=名称 2=大小
    private static final String KEY_BROWSE_SORT_ASC = "browse_sort_asc";    // 正序 / 倒序

    public void saveBrowseMode(boolean on) {
        preferences.edit().putBoolean(KEY_BROWSE_MODE, on).apply();
    }

    public boolean loadBrowseMode() {
        return preferences.getBoolean(KEY_BROWSE_MODE, false); // 默认关闭
    }

    public void saveBrowseRoot(String path) {
        preferences.edit().putString(KEY_BROWSE_ROOT, path).apply();
    }

    /** 浏览根目录；没设置过返回 null（调用方据此提示重新选择） */
    public String loadBrowseRoot() {
        return preferences.getString(KEY_BROWSE_ROOT, null);
    }

    public void saveBrowseLastPath(String path) {
        preferences.edit().putString(KEY_BROWSE_LAST_PATH, path).apply();
    }

    public String loadBrowseLastPath() {
        return preferences.getString(KEY_BROWSE_LAST_PATH, null);
    }

    public void saveBrowseSortMode(int mode) {
        int v = mode;
        if (v < 0 || v > 2) v = 1;
        preferences.edit().putInt(KEY_BROWSE_SORT_MODE, v).apply();
    }

    /** 浏览模式排序方式：0=时间 1=名称（默认） 2=大小 */
    public int loadBrowseSortMode() {
        int v = preferences.getInt(KEY_BROWSE_SORT_MODE, 1);
        if (v < 0 || v > 2) v = 1;
        return v;
    }

    public void saveBrowseSortAsc(boolean asc) {
        preferences.edit().putBoolean(KEY_BROWSE_SORT_ASC, asc).apply();
    }

    /** 浏览模式排序方向：true=正序（默认；时间新→旧 / 大小大→小 / 名称升序） */
    public boolean loadBrowseSortAsc() {
        return preferences.getBoolean(KEY_BROWSE_SORT_ASC, true);
    }

    // ===== 首页「最近阅读」头部展开 / 收起（抽拉式，默认展开）=====
    private static final String KEY_RECENT_HEADER_COLLAPSED = "recent_header_collapsed";

    public void saveRecentHeaderCollapsed(boolean collapsed) {
        preferences.edit().putBoolean(KEY_RECENT_HEADER_COLLAPSED, collapsed).apply();
    }

    /** 首页「最近阅读」头部是否处于收起状态（默认 false = 展开） */
    public boolean loadRecentHeaderCollapsed() {
        return preferences.getBoolean(KEY_RECENT_HEADER_COLLAPSED, false);
    }

    // ===== 电子书侧浏览模式（与漫画侧同一套 UI，状态完全独立）=====
    private static final String KEY_EBROWSE_MODE = "ebook_browse_mode";
    private static final String KEY_EBROWSE_ROOT = "ebook_browse_root";
    private static final String KEY_EBROWSE_LAST_PATH = "ebook_browse_last_path";
    private static final String KEY_EBROWSE_SORT_MODE = "ebook_browse_sort_mode";
    private static final String KEY_EBROWSE_SORT_ASC = "ebook_browse_sort_asc";

    public void saveEbookBrowseMode(boolean on) {
        preferences.edit().putBoolean(KEY_EBROWSE_MODE, on).apply();
    }

    public boolean loadEbookBrowseMode() {
        return preferences.getBoolean(KEY_EBROWSE_MODE, false);
    }

    public void saveEbookBrowseRoot(String path) {
        preferences.edit().putString(KEY_EBROWSE_ROOT, path).apply();
    }

    public String loadEbookBrowseRoot() {
        return preferences.getString(KEY_EBROWSE_ROOT, null);
    }

    public void saveEbookBrowseLastPath(String path) {
        preferences.edit().putString(KEY_EBROWSE_LAST_PATH, path).apply();
    }

    public String loadEbookBrowseLastPath() {
        return preferences.getString(KEY_EBROWSE_LAST_PATH, null);
    }

    public void saveEbookBrowseSortMode(int mode) {
        int v = mode;
        if (v < 0 || v > 2) v = 1;
        preferences.edit().putInt(KEY_EBROWSE_SORT_MODE, v).apply();
    }

    public int loadEbookBrowseSortMode() {
        int v = preferences.getInt(KEY_EBROWSE_SORT_MODE, 1);
        if (v < 0 || v > 2) v = 1;
        return v;
    }

    public void saveEbookBrowseSortAsc(boolean asc) {
        preferences.edit().putBoolean(KEY_EBROWSE_SORT_ASC, asc).apply();
    }

    public boolean loadEbookBrowseSortAsc() {
        return preferences.getBoolean(KEY_EBROWSE_SORT_ASC, true);
    }

    // 阅读页系统状态栏显隐（仅作用于阅读画面，不影响主页/其它界面）
    private static final String KEY_READER_STATUS_BAR = "reader_status_bar_visible";

    public void saveReaderStatusBarVisible(boolean visible) {
        preferences.edit().putBoolean(KEY_READER_STATUS_BAR, visible).apply();
    }

    public boolean loadReaderStatusBarVisible() {
        return preferences.getBoolean(KEY_READER_STATUS_BAR, true); // 默认显示系统状态栏
    }

    // 阅读页面顶部位置补偿（dp）：0=阅读画面贴屏幕顶部；正值整体下移，
    // 用于系统状态栏显示时避开它的遮挡（设置项见设置菜单「顶部位置」）
    private static final String KEY_READER_TOP_OFFSET = "reader_top_offset_dp";

    public void saveReaderTopOffsetDp(int dp) {
        preferences.edit().putInt(KEY_READER_TOP_OFFSET, Math.max(0, dp)).apply();
    }

    public int loadReaderTopOffsetDp() {
        return preferences.getInt(KEY_READER_TOP_OFFSET, 0); // 默认 0：保持贴顶（旧行为）
    }

    // 阅读设置相关方法
    public void saveReadingMode(boolean isDoublePage) {
        String mode = isDoublePage ? "double" : "single";
        preferences.edit().putString(KEY_READING_MODE, mode).apply();
    }

    public boolean loadReadingMode() {
        String mode = preferences.getString(KEY_READING_MODE, "single"); // 默认单页模式
        return "double".equals(mode);
    }

    // PDF 视图模式：0=分页阅读（单页/双页），1=连续滚动阅读
    public void savePdfViewMode(int mode) {
        preferences.edit().putInt(KEY_PDF_VIEW_MODE, mode).apply();
    }

    public int loadPdfViewMode() {
        return preferences.getInt(KEY_PDF_VIEW_MODE, 0); // 默认分页阅读
    }

    // 图片漫画「连续(Webtoon)」阅读模式开关（仅图片漫画生效；PDF 用上面的 pdf_view_mode，电子书不支持）
    private static final String KEY_IMAGE_CONTINUOUS_MODE = "image_continuous_mode"; // false: 分页, true: 连续滚动(Webtoon)
    public void saveImageContinuousMode(boolean enabled) {
        preferences.edit().putBoolean(KEY_IMAGE_CONTINUOUS_MODE, enabled).apply();
    }
    public boolean loadImageContinuousMode() {
        return preferences.getBoolean(KEY_IMAGE_CONTINUOUS_MODE, false); // 默认分页
    }

    // 图片漫画预览宫格设置（全局通用：所有图片漫画共享同一套列数/比例方向）
    private static final String KEY_THUMB_COLUMNS = "thumb_columns";         // 预览列数 3/4/5
    private static final String KEY_THUMB_ORIENTATION = "thumb_orientation"; // 预览比例方向：true=竖向 false=横向
    public void saveThumbColumns(int col) {
        preferences.edit().putInt(KEY_THUMB_COLUMNS, col).apply();
    }
    public int loadThumbColumns() {
        int c = preferences.getInt(KEY_THUMB_COLUMNS, 3); // 默认 3 列
        return (c == 3 || c == 4 || c == 5) ? c : 3;
    }
    public void saveThumbOrientation(boolean vertical) {
        preferences.edit().putBoolean(KEY_THUMB_ORIENTATION, vertical).apply();
    }
    public boolean loadThumbOrientation() {
        return preferences.getBoolean(KEY_THUMB_ORIENTATION, true); // 默认竖向
    }
    private static final String KEY_THUMB_SHOW_NAME = "thumb_show_name"; // 预览是否显示文件名：true=显示 false=隐藏
    public void saveThumbShowName(boolean show) {
        preferences.edit().putBoolean(KEY_THUMB_SHOW_NAME, show).apply();
    }
    public boolean loadThumbShowName() {
        return preferences.getBoolean(KEY_THUMB_SHOW_NAME, true); // 默认显示文件名
    }

    // 自定义背景颜色：-1 表示未设置（跟随昼夜模式默认背景）
    // 三个独立区域：书架区（首页书架条）/ 漫画区（首页漫画列表）/ 阅读区（ReaderActivity）
    private static final String KEY_BOOKSHELF_BG_COLOR = "bookshelf_bg_color";
    private static final String KEY_COMIC_BG_COLOR = "comic_bg_color";
    private static final String KEY_READER_BG_COLOR = "reader_bg_color";
    public void saveBookshelfBgColor(int color) {
        preferences.edit().putInt(KEY_BOOKSHELF_BG_COLOR, color).apply();
    }
    public int loadBookshelfBgColor() {
        return preferences.getInt(KEY_BOOKSHELF_BG_COLOR, -1); // -1=未设置
    }
    public void saveComicBgColor(int color) {
        preferences.edit().putInt(KEY_COMIC_BG_COLOR, color).apply();
    }
    public int loadComicBgColor() {
        return preferences.getInt(KEY_COMIC_BG_COLOR, -1); // -1=未设置
    }
    public void saveReaderBgColor(int color) {
        preferences.edit().putInt(KEY_READER_BG_COLOR, color).apply();
    }
    public int loadReaderBgColor() {
        return preferences.getInt(KEY_READER_BG_COLOR, -1); // -1=未设置
    }

    // 自定义文字颜色：-1 表示未设置（跟随昼夜模式默认文字色）
    // 与背景色对应同样三个区域：书架区 / 漫画区 / 阅读区
    private static final String KEY_BOOKSHELF_TEXT_COLOR = "bookshelf_text_color";
    private static final String KEY_COMIC_TEXT_COLOR = "comic_text_color";
    private static final String KEY_READER_TEXT_COLOR = "reader_text_color";
    public void saveBookshelfTextColor(int color) {
        preferences.edit().putInt(KEY_BOOKSHELF_TEXT_COLOR, color).apply();
    }
    public int loadBookshelfTextColor() {
        return preferences.getInt(KEY_BOOKSHELF_TEXT_COLOR, -1); // -1=未设置
    }
    public void saveComicTextColor(int color) {
        preferences.edit().putInt(KEY_COMIC_TEXT_COLOR, color).apply();
    }
    public int loadComicTextColor() {
        return preferences.getInt(KEY_COMIC_TEXT_COLOR, -1); // -1=未设置
    }
    public void saveReaderTextColor(int color) {
        preferences.edit().putInt(KEY_READER_TEXT_COLOR, color).apply();
    }
    public int loadReaderTextColor() {
        return preferences.getInt(KEY_READER_TEXT_COLOR, -1); // -1=未设置
    }

    // 一键清空全部自定义主题色（背景色 + 文字色）：切换主题 / 昼夜模式时调用，恢复默认
    public void resetAllThemeColors() {
        preferences.edit()
                .remove(KEY_BOOKSHELF_BG_COLOR)
                .remove(KEY_COMIC_BG_COLOR)
                .remove(KEY_READER_BG_COLOR)
                .remove(KEY_BOOKSHELF_TEXT_COLOR)
                .remove(KEY_COMIC_TEXT_COLOR)
                .remove(KEY_READER_TEXT_COLOR)
                .apply();
    }

    public void saveReadingOrder(boolean isRightToLeft, int displayMode) {
        String key = KEY_READING_ORDER + (displayMode == 1 ? "_v" : "_h"); // _h=左右, _v=上下
        String order = isRightToLeft ? "right_to_left" : "left_to_right";
        preferences.edit().putString(key, order).apply();
    }

    public boolean loadReadingOrder(int displayMode) {
        String key = KEY_READING_ORDER + (displayMode == 1 ? "_v" : "_h");
        String order = preferences.getString(key, "left_to_right"); // 默认从左到右
        return "right_to_left".equals(order);
    }

    public void savePageNumberPosition(int position) {
        preferences.edit().putInt(KEY_PAGE_NUMBER_POSITION, position).apply();
    }

    public int loadPageNumberPosition() {
        return preferences.getInt(KEY_PAGE_NUMBER_POSITION, 1); // 默认显示在下边
    }

    // ↓↓ 旧版「自动旋转」布尔接口：已无调用点，仅为历史数据保留。
    //    现行读写一律走下面的 saveReaderRotateMode / loadReaderRotateMode（三档）；
    //    loadReaderRotateMode 在新键缺失时会读这里的旧值做一次迁移。
    public void saveReadingAutoRotate(boolean autoRotate) {
        preferences.edit().putBoolean(KEY_READING_AUTO_ROTATE, autoRotate).apply();
    }

    public boolean loadReadingAutoRotate() {
        return preferences.getBoolean(KEY_READING_AUTO_ROTATE, false); // 默认关闭自动旋转
    }

    // ===== 阅读页屏幕旋转：三档（自动 / 关闭 / 手动） =====
    // 旧版本只有布尔量「自动旋转」(KEY_READING_AUTO_ROTATE)，新版是三态：
    // 读时先找新键，没有就按旧值迁移一次（true→自动 / false→关闭）；写时两个键一起写，
    // 这样老版本回退安装也还能读到「开/关」，不会变成随机默认值。
    private static final String KEY_READER_ROTATE_MODE = "reader_rotate_mode";
    private static final String KEY_READER_MANUAL_ORIENTATION = "reader_manual_orientation";

    public static final int ROTATE_MODE_AUTO = 0;    // 跟随传感器（四向）
    public static final int ROTATE_MODE_OFF = 1;     // 锁定竖屏
    public static final int ROTATE_MODE_MANUAL = 2;  // 不跟随传感器，靠「手动」按钮转 90°

    public static final int ROTATE_ORIENTATION_PORTRAIT = 0;   // 手动档：竖屏
    public static final int ROTATE_ORIENTATION_LANDSCAPE = 1;  // 手动档：横屏

    public void saveReaderRotateMode(int mode) {
        preferences.edit()
                .putInt(KEY_READER_ROTATE_MODE, mode)
                .putBoolean(KEY_READING_AUTO_ROTATE, mode == ROTATE_MODE_AUTO) // 同步旧键，兼容旧版本
                .apply();
    }

    public int loadReaderRotateMode() {
        if (preferences.contains(KEY_READER_ROTATE_MODE)) {
            return preferences.getInt(KEY_READER_ROTATE_MODE, ROTATE_MODE_AUTO);
        }
        // 迁移旧版「自动旋转」开关：开着＝自动，关掉＝关闭
        return preferences.getBoolean(KEY_READING_AUTO_ROTATE, false)
                ? ROTATE_MODE_AUTO : ROTATE_MODE_OFF;
    }

    /** 手动档的目标方向（ROTATE_ORIENTATION_*）。必须落盘：旋转会重建阅读页，不记就转不动。 */
    public void saveReaderManualOrientation(int orientation) {
        preferences.edit().putInt(KEY_READER_MANUAL_ORIENTATION, orientation).apply();
    }

    public int loadReaderManualOrientation() {
        return preferences.getInt(KEY_READER_MANUAL_ORIENTATION, ROTATE_ORIENTATION_PORTRAIT);
    }

    // 翻页模式相关方法
    public void savePageMode(int pageMode) {
        preferences.edit().putInt(KEY_PAGE_MODE, pageMode).apply();
    }

    public int loadPageMode() {
        return preferences.getInt(KEY_PAGE_MODE, 0); // 默认经典模式
    }

    // 亮度调节相关方法
    public void saveBrightnessValue(float value) {
        preferences.edit().putFloat(KEY_BRIGHTNESS_VALUE, value).apply();
    }

    public float loadBrightnessValue() {
        return preferences.getFloat(KEY_BRIGHTNESS_VALUE, -1f); // 默认 -1 表示跟随系统
    }

    // 显示模式相关方法（0: 左右, 1: 上下）
    public void saveDisplayMode(int mode) {
        preferences.edit().putInt(KEY_DISPLAY_MODE, mode).apply();
    }

    public int loadDisplayMode() {
        return preferences.getInt(KEY_DISPLAY_MODE, 0); // 默认左右模式
    }

    // 双页模式翻页数量设置相关方法（0: 翻1页, 1: 翻2页）
    public void saveDoublePageFlipCount(int flipCount) {
        preferences.edit().putInt(KEY_DOUBLE_PAGE_FLIP_COUNT, flipCount).apply();
    }

    public int loadDoublePageFlipCount() {
        return preferences.getInt(KEY_DOUBLE_PAGE_FLIP_COUNT, 0); // 默认翻1页
    }

    // 排序类型设置相关方法
    // 排序默认值 = MainActivity.SortType.TIME_DESC（「最近阅读在前」）的序号 3。
    // 存储值始终是 SortType 序号（与菜单展示顺序解耦），2026-10-08 用户要求把默认由名称正序改为最近阅读在前
    private static final int DEFAULT_SORT_TYPE = 3;

    public void saveSortType(int sortType) {
        preferences.edit().putInt(KEY_SORT_TYPE, sortType).apply();
    }

    public int loadSortType() {
        return preferences.getInt(KEY_SORT_TYPE, DEFAULT_SORT_TYPE); // 默认最近阅读在前
    }

    /**
     * 一次性迁移：排序默认值由「名称正序」改为「最近阅读在前」（2026-10-08 用户要求）。
     *
     * <p>只把「仍等于旧默认值」的那一项改成新默认值 —— 用户自己选过的其它排序保持不动；
     * 迁移过一次后写标记，之后完全尊重用户自己的选择（下次再改默认值也不会覆盖用户设置）。
     *
     * @param oldDefault 旧默认值（SortType 序号）
     * @param newDefault 新默认值（SortType 序号）
     */
    public void migrateSortDefaultOnce(int oldDefault, int newDefault) {
        if (preferences.getBoolean(KEY_SORT_DEFAULT_MIGRATED, false)) return;
        int comicSort = preferences.getInt(KEY_SORT_TYPE, oldDefault);
        int shelfSort = preferences.getInt(KEY_BOOKSHELF_SORT_TYPE, oldDefault);
        SharedPreferences.Editor editor = preferences.edit();
        if (comicSort == oldDefault) editor.putInt(KEY_SORT_TYPE, newDefault);
        if (shelfSort == oldDefault) editor.putInt(KEY_BOOKSHELF_SORT_TYPE, newDefault);
        editor.putBoolean(KEY_SORT_DEFAULT_MIGRATED, true).apply();
    }

    // 书架排序类型设置相关方法（独立于漫画排序）
    public void saveBookshelfSortType(int sortType) {
        preferences.edit().putInt(KEY_BOOKSHELF_SORT_TYPE, sortType).apply();
    }

    public int loadBookshelfSortType() {
        return preferences.getInt(KEY_BOOKSHELF_SORT_TYPE, DEFAULT_SORT_TYPE); // 默认最近阅读在前
    }

    // 缩略图阅读进度显示开关：true=显示左上角进度总页数 + 右下角收藏；false=两者均隐藏
    public void saveShowReadProgress(boolean show) {
        preferences.edit().putBoolean(KEY_SHOW_READ_PROGRESS, show).apply();
    }

    public boolean loadShowReadProgress() {
        return preferences.getBoolean(KEY_SHOW_READ_PROGRESS, true); // 默认开启
    }

    // 书架展示样式：native(原生) / cardwall(卡片墙) / bottomtab(底部Tab)
    public static final String BOOKSHELF_STYLE_NATIVE = "native";
    public static final String BOOKSHELF_STYLE_CARDWALL = "cardwall";
    public static final String BOOKSHELF_STYLE_BOTTOMTAB = "bottomtab";

    public void saveBookshelfStyle(String style) {
        preferences.edit().putString(KEY_BOOKSHELF_STYLE, style).apply();
    }

    public String getBookshelfStyle() {
        return preferences.getString(KEY_BOOKSHELF_STYLE, BOOKSHELF_STYLE_NATIVE); // 默认原生样式
    }

    // 悬浮球（添加漫画按钮）位置：以屏幕可视区域归一化中心坐标存储，重启后恢复
    public void saveFabPosition(float x, float y) {
        preferences.edit()
                .putFloat(KEY_FAB_POS_X, Math.max(0f, Math.min(1f, x)))
                .putFloat(KEY_FAB_POS_Y, Math.max(0f, Math.min(1f, y)))
                .apply();
    }

    // 默认 0.85/0.86，即首次进入时停靠在右下角
    public float getFabPosX() {
        return preferences.getFloat(KEY_FAB_POS_X, 0.85f);
    }

    public float getFabPosY() {
        return preferences.getFloat(KEY_FAB_POS_Y, 0.86f);
    }

    // 阅读对比功能开关：默认关闭；开启后阅读器才显示对比悬浮窗与页码行切换按钮
    public void saveCompareEnabled(boolean enabled) {
        preferences.edit().putBoolean(KEY_READER_COMPARE_ENABLED, enabled).apply();
    }

    /** 加载「阅读对比」功能开关（默认关闭） */
    public boolean loadCompareEnabled() {
        return preferences.getBoolean(KEY_READER_COMPARE_ENABLED, false);
    }

    // 阅读对比悬浮窗位置：以主容器可视区域归一化中心坐标存储，互换重建/重启后恢复
    public void saveCompareWindowPosition(float centerXNorm, float centerYNorm) {
        preferences.edit()
                .putFloat(KEY_COMPARE_WIN_X, Math.max(0f, Math.min(1f, centerXNorm)))
                .putFloat(KEY_COMPARE_WIN_Y, Math.max(0f, Math.min(1f, centerYNorm)))
                .apply();
    }

    /** 对比悬浮窗中心 X（归一化 0..1）；未保存过返回 -1f */
    public float getCompareWindowPosX() {
        return preferences.getFloat(KEY_COMPARE_WIN_X, -1f);
    }

    /** 对比悬浮窗中心 Y（归一化 0..1）；未保存过返回 -1f */
    public float getCompareWindowPosY() {
        return preferences.getFloat(KEY_COMPARE_WIN_Y, -1f);
    }

    /** 是否保存过对比悬浮窗位置（X/Y 均已落盘） */
    public boolean hasCompareWindowPosition() {
        return getCompareWindowPosX() >= 0f && getCompareWindowPosY() >= 0f;
    }

    // 对比悬浮窗宽高比例（各自 1f~2f）：1f=基准 88×118dp，2f=2 倍（宽 176dp / 高 236dp）；越界值夹回 1f~2f
    public void saveCompareWindowScale(float scaleX, float scaleY) {
        preferences.edit()
                .putFloat(KEY_COMPARE_WIN_SCALE_X, clampCompareScale(scaleX))
                .putFloat(KEY_COMPARE_WIN_SCALE_Y, clampCompareScale(scaleY))
                .apply();
    }

    /** 加载对比悬浮窗宽度比例（默认 1f=基准 88dp）；NaN / 越界值一律夹回 1f~2f */
    public float loadCompareWindowScaleX() {
        return clampCompareScale(preferences.getFloat(KEY_COMPARE_WIN_SCALE_X, 1f));
    }

    /** 加载对比悬浮窗高度比例（默认 1f=基准 118dp）；NaN / 越界值一律夹回 1f~2f */
    public float loadCompareWindowScaleY() {
        return clampCompareScale(preferences.getFloat(KEY_COMPARE_WIN_SCALE_Y, 1f));
    }

    /** 比例兜底：NaN / 非正数按 1f，其余夹在 1f~2f */
    private static float clampCompareScale(float scale) {
        if (Float.isNaN(scale) || scale <= 0f) return 1f;
        return Math.max(1f, Math.min(2f, scale));
    }

    // 目录浏览状态（当前书架页 + 滚动位置）相关方法
    public void saveBrowseState(int pager, int firstVisible, int offset) {
        preferences.edit()
                .putInt(KEY_BROWSE_PAGER, pager)
                .putInt(KEY_BROWSE_SCROLL_POS, firstVisible)
                .putInt(KEY_BROWSE_SCROLL_OFF, offset)
                .apply();
    }

    public int loadBrowsePagerPosition(int def) {
        return preferences.getInt(KEY_BROWSE_PAGER, def);
    }

    /**
     * 保存「上次停留的模式」：0=漫画页，1=电子书页。
     * 与浏览位置一样属于「重建后要回到原处」的状态 —— 进程被系统回收、或从阅读器退出时
     * MainActivity 由系统按任务记录重建，都靠它回到原来的界面（否则一律落到漫画页，
     * 在电子书里退出会表现为「重新打开了应用、而且不是电子书书架」）。
     */
    public void saveBrowseTab(int tab) {
        preferences.edit().putInt(KEY_BROWSE_TAB, (tab == 1) ? 1 : 0).apply();
    }

    /** 读取「上次停留的模式」，默认 0（漫画页）。 */
    public int loadBrowseTab() {
        return preferences.getInt(KEY_BROWSE_TAB, 0);
    }

    /** 保存当前选中书架的 ID（null/空表示在首页）。优先于索引恢复，书架重排后仍可定位到同一书架。 */
    public void saveBrowseShelfId(String shelfId) {
        preferences.edit()
                .putString(KEY_BROWSE_SHELF_ID, (shelfId != null) ? shelfId : "")
                .apply();
    }

    // ==================== 阅读器返回上下文 ====================
    // 记录进入阅读器时所属的原始书架与当前漫画路径，供返回主界面后定位到该漫画所在书架/位置。
    // 空串表示 null（首页全部漫画，无书架）。
    private static final String KEY_RETURN_SHELF_ID = "return_shelf_id";
    private static final String KEY_RETURN_COMIC_PATH = "return_comic_path";

    public void saveReturnContext(String shelfId, String comicPath) {
        try {
            preferences.edit()
                    .putString(KEY_RETURN_SHELF_ID, (shelfId != null) ? shelfId : "")
                    .putString(KEY_RETURN_COMIC_PATH, (comicPath != null) ? comicPath : "")
                    .apply();
        } catch (Exception e) {
            Log.i(TAG, "保存返回上下文失败: " + e.getMessage());
        }
    }

    /** 读取返回上下文中的原始书架 ID；空串或不存在返回 null（表示首页全部漫画）。 */
    public String loadReturnShelfId() {
        String v = preferences.getString(KEY_RETURN_SHELF_ID, "");
        return (v == null || v.isEmpty()) ? null : v;
    }

    /** 读取返回上下文中的当前漫画路径；空串或不存在返回 null。 */
    public String loadReturnComicPath() {
        String v = preferences.getString(KEY_RETURN_COMIC_PATH, "");
        return (v == null || v.isEmpty()) ? null : v;
    }

    public void clearReturnContext() {
        try {
            preferences.edit().remove(KEY_RETURN_SHELF_ID).remove(KEY_RETURN_COMIC_PATH).apply();
        } catch (Exception e) {
            Log.i(TAG, "清除返回上下文失败: " + e.getMessage());
        }
    }

    /** 取指定书架下的全部漫画（含完整元数据，shelfId 已加载），用于「最近阅读」入口构造相邻漫画 */
    public List<Comic> getShelfComics(String shelfId, Context context) {
        List<Comic> result = new ArrayList<>();
        if (shelfId == null) return result;
        for (String path : loadComicPaths()) {
            Comic c = createComicFromPath(path, context);
            if (c != null && shelfId.equals(c.getShelfId())) {
                result.add(c);
            }
        }
        return result;
    }

    /** 读取上次保存的选中书架 ID；空串或不存在表示首页（返回 null）。 */
    public String loadBrowseShelfId() {
        String v = preferences.getString(KEY_BROWSE_SHELF_ID, "");
        return (v == null || v.isEmpty()) ? null : v;
    }

    public int loadBrowseScrollPos(int def) {
        return preferences.getInt(KEY_BROWSE_SCROLL_POS, def);
    }

    public int loadBrowseScrollOff(int def) {
        return preferences.getInt(KEY_BROWSE_SCROLL_OFF, def);
    }

    /** 保存"边界翻页提示打开上下章"开关状态 */
    public void saveAutoNextChapter(boolean enabled) {
        preferences.edit().putBoolean(KEY_AUTO_NEXT_CHAPTER, enabled).apply();
    }

    /** 加载"边界翻页提示打开上下章"开关状态（默认开启） */
    public boolean loadAutoNextChapter() {
        return preferences.getBoolean(KEY_AUTO_NEXT_CHAPTER, true);
    }

    // 帮助提示相关方法
    public void setHelpShown(boolean shown) {
        preferences.edit().putBoolean(KEY_HELP_SHOWN, shown).apply();
    }

    public boolean isHelpShown() {
        return preferences.getBoolean(KEY_HELP_SHOWN, false); // 默认未显示
    }

    // ========== 书架相关方法 ==========

    // 保存书架列表
    public void saveBookshelves(List<BookShelf> bookshelves) {
        try {
            List<String> shelfStrings = new ArrayList<>();
            for (BookShelf shelf : bookshelves) {
                // 使用简单的字符串格式存储书架信息
                String shelfString = shelf.getId() + "|" +
                        shelf.getName() + "|" +
                        shelf.isFavorite() + "|" +
                        shelf.getCreatedAt() + "|" +
                        shelf.getLastAccessTime() + "|" +
                        (shelf.getSourceDir() != null ? shelf.getSourceDir() : "");
                shelfStrings.add(shelfString);
            }
            Set<String> shelfSet = new HashSet<>(shelfStrings);
            preferences.edit().putStringSet(KEY_BOOKSHELVES, shelfSet).apply();

            // 保存每个书架的漫画ID列表
            for (BookShelf shelf : bookshelves) {
                saveShelfComics(shelf);
            }
        } catch (Exception e) {
            Log.i(TAG, "保存书架失败: " + e.getMessage());
        }
    }

    // 加载书架列表
    public List<BookShelf> loadBookshelves() {
        try {
            List<BookShelf> bookshelves = new ArrayList<>();
            Set<String> shelfSet = preferences.getStringSet(KEY_BOOKSHELVES, new HashSet<>());

            for (String shelfString : shelfSet) {
                try {
                    String[] parts = shelfString.split("\\|");
                    if (parts.length >= 5) {
                        String id = parts[0];
                        String name = parts[1];
                        boolean isFavorite = Boolean.parseBoolean(parts[2]);
                        long createdAt = Long.parseLong(parts[3]);
                        long lastAccessTime = Long.parseLong(parts[4]);
                        // 第 6 段为来源目录（旧版本无此段，兼容为 null）
                        String sourceDir = parts.length >= 6 ? parts[5] : null;

                        // 加载书架的漫画ID列表
                        List<String> comicIds = loadShelfComics(id);

                        BookShelf shelf = new BookShelf(id, name, comicIds, isFavorite, createdAt, lastAccessTime, sourceDir);
                        bookshelves.add(shelf);
                    }
                } catch (Exception e) {
                    Log.i(TAG, "解析书架数据失败: " + e.getMessage());
                }
            }

            return bookshelves;
        } catch (Exception e) {
            Log.i(TAG, "加载书架失败: " + e.getMessage());
            return new ArrayList<>();
        }
    }

    // 保存书架的漫画ID列表
    private void saveShelfComics(BookShelf shelf) {
        try {
            Set<String> comicIdSet = new HashSet<>(shelf.getComicIds());
            preferences.edit().putStringSet("shelf_comics_" + shelf.getId(), comicIdSet).apply();
        } catch (Exception e) {
            Log.i(TAG, "保存书架漫画列表失败: " + e.getMessage());
        }
    }

    // 加载书架的漫画ID列表
    private List<String> loadShelfComics(String shelfId) {
        try {
            Set<String> comicIdSet = preferences.getStringSet("shelf_comics_" + shelfId, new HashSet<>());
            return new ArrayList<>(comicIdSet);
        } catch (Exception e) {
            Log.i(TAG, "加载书架漫画列表失败: " + e.getMessage());
            return new ArrayList<>();
        }
    }

    // 添加书架
    public void addBookshelf(BookShelf shelf) {
        List<BookShelf> shelves = loadBookshelves();
        shelves.add(shelf);
        saveBookshelves(shelves);
    }

    // 删除书架
    public void deleteBookshelf(String shelfId) {
        List<BookShelf> shelves = loadBookshelves();
        shelves.removeIf(shelf -> shelf.getId().equals(shelfId));
        saveBookshelves(shelves);

        // 删除书架的漫画ID列表
        preferences.edit().remove("shelf_comics_" + shelfId).apply();
    }

    // 更新书架
    public void updateBookshelf(BookShelf shelf) {
        List<BookShelf> shelves = loadBookshelves();
        for (int i = 0; i < shelves.size(); i++) {
            if (shelves.get(i).getId().equals(shelf.getId())) {
                shelves.set(i, shelf);
                saveBookshelves(shelves);
                return;
            }
        }
    }

    // ==================== 漫画分组（书架 -> 分组 -> 单本漫画） ====================
    // 分组整体以一条 JSON 数组存储（顺序稳定，避免 StringSet 无序）；初始为空数组。
    private static final String KEY_COMIC_GROUPS = "comic_groups";

    // 解析缓存：SP 里那份 comic_groups 原始 JSON 串 → 已解析的分组列表。
    // ★与电子书侧 TxtLibraryManager.parsedBooks() 同一套做法：先比引用（SharedPreferences 内存 map
    //   返回的就是同一个 String 实例），再退化为 equals；只要串变了就自动重解析 —— 因此本类的每个写入口
    //   （saveComicGroups / clearAllData / 外部备份还原）都不会读到旧数据，不需要手工清缓存。
    // ★为什么必须缓存：loadComicGroups() 的调用点里有「按分组 id 逐个查」的循环
    //   （MainActivity.batchProcessGroups 批量删/移动分组、findPageGroupByKey），以及主线程上的
    //   findComicGroup / loadComicGroupsForShelf / updateComicGroup —— 每次调用都整表解析一遍，
    //   分组多时就是 N 次整表 JSON 解析（与电子书「取 N 本书 = N 次整表解析」同一类隐患）。
    // ★出口必须给全新对象：返回的分组会被调用方改运行态字段（setCoverPaths / setSortStats /
    //   setManualSortTime），共享缓存实例会把这些临时状态串到下一次加载 —— 而无缓存时每次都是新对象。
    private final Object groupsCacheLock = new Object();
    private String groupsCacheRaw;
    private List<ComicGroup> groupsCacheParsed;

    // 加载全部分组（解析失败/无数据均返回空列表，不抛异常）
    public List<ComicGroup> loadComicGroups() {
        final String json = preferences.getString(KEY_COMIC_GROUPS, null);
        if (json == null || json.isEmpty()) return new ArrayList<>();
        synchronized (groupsCacheLock) {
            if (groupsCacheParsed != null && (json == groupsCacheRaw || json.equals(groupsCacheRaw))) {
                return copyComicGroups(groupsCacheParsed);
            }
        }
        // 解析放在锁外：主线程可能正等这把锁，不能让它陪后台一起等一次整表解析
        List<ComicGroup> parsed = parseComicGroups(json);
        synchronized (groupsCacheLock) {
            groupsCacheRaw = json;
            groupsCacheParsed = parsed;
        }
        return copyComicGroups(parsed);
    }

    // 整表 JSON → 分组列表（纯解析，不读 SP；解析失败返回空列表，不抛异常）
    private List<ComicGroup> parseComicGroups(String json) {
        List<ComicGroup> groups = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", null);
                if (id == null || id.isEmpty()) continue;
                String name = o.optString("name", "分组");
                String shelfId = o.isNull("shelfId") ? null : o.optString("shelfId", null);
                if (shelfId != null && shelfId.isEmpty()) shelfId = null;
                long createdAt = o.optLong("createdAt", System.currentTimeMillis());
                boolean favorite = o.optBoolean("favorite", false); // 旧数据没有该字段，默认未收藏
                List<String> comicIds = new ArrayList<>();
                JSONArray ids = o.optJSONArray("comicIds");
                if (ids != null) {
                    for (int j = 0; j < ids.length(); j++) {
                        String cid = ids.optString(j, null);
                        if (cid != null && !cid.isEmpty()) comicIds.add(cid);
                    }
                }
                ComicGroup group = new ComicGroup(id, name, shelfId, comicIds, createdAt, favorite);
                // 长按拖动摆下的位置（旧数据没有该字段，默认 0 = 未手动摆放，仍按折算值排序）
                group.setManualSortTime(o.optLong("manualSortTime", 0L));
                groups.add(group);
            }
        } catch (Exception e) {
            Log.e(TAG, "加载漫画分组失败", e);
        }
        return groups;
    }

    // 复制一份分组列表：只带持久化字段，coverPaths / sortStats 等运行态字段保持默认空值
    // （与「每次从 JSON 重新解析」出来的对象等价，杜绝缓存实例被调用方改脏）
    private static List<ComicGroup> copyComicGroups(List<ComicGroup> src) {
        List<ComicGroup> out = new ArrayList<>(src.size());
        for (ComicGroup g : src) {
            if (g == null) continue;
            ComicGroup c = new ComicGroup(g.getId(), g.getName(), g.getShelfId(),
                    new ArrayList<>(g.getComicIds()), g.getCreatedAt(), g.isFavorite());
            c.setManualSortTime(g.getManualSortTime());
            out.add(c);
        }
        return out;
    }

    // 保存全部分组
    public void saveComicGroups(List<ComicGroup> groups) {
        try {
            JSONArray arr = new JSONArray();
            if (groups != null) {
                for (ComicGroup g : groups) {
                    if (g == null) continue;
                    JSONObject o = new JSONObject();
                    o.put("id", g.getId());
                    o.put("name", g.getName());
                    // shelfId == null 时写 JSON null，读取端据此还原为「首页」
                    if (g.getShelfId() == null) o.put("shelfId", JSONObject.NULL);
                    else o.put("shelfId", g.getShelfId());
                    o.put("createdAt", g.getCreatedAt());
                    o.put("favorite", g.isFavorite()); // 分组收藏状态（与漫画一致，参与排序）
                    o.put("manualSortTime", g.getManualSortTime()); // 长按拖动摆下的排序位置（0=未手动摆放）
                    JSONArray ids = new JSONArray();
                    for (String cid : g.getComicIds()) ids.put(cid);
                    o.put("comicIds", ids);
                    arr.put(o);
                }
            }
            final String raw = arr.toString();
            preferences.edit().putString(KEY_COMIC_GROUPS, raw).apply();
            // 缓存对齐到刚写出去的这一份：raw 就是同一批数据的序列化结果，而 copyComicGroups 只取
            // 持久化字段，与「重新解析 raw」等价 —— 省掉一次整表重解析，又把 raw 存成同一个 String
            // 实例，下次 load 直接命中引用比较。
            synchronized (groupsCacheLock) {
                groupsCacheRaw = raw;
                groupsCacheParsed = (groups == null)
                        ? new ArrayList<ComicGroup>() : copyComicGroups(groups);
            }
        } catch (Exception e) {
            Log.e(TAG, "保存漫画分组失败", e);
        }
    }

    // 新增分组
    public void addComicGroup(ComicGroup group) {
        List<ComicGroup> groups = loadComicGroups();
        groups.add(group);
        saveComicGroups(groups);
    }

    /**
     * 批量新增分组：一次性读 + 写，避免循环调用 {@link #addComicGroup} 时
     * 「每建一个组都读写一遍整表」（与 {@link #addComicPaths} 同一口径）。
     * <p>「添加漫画」按子项目建组时会一次建出多个分组，走这里。</p>
     */
    public void addComicGroups(java.util.Collection<ComicGroup> newGroups) {
        if (newGroups == null || newGroups.isEmpty()) return;
        List<ComicGroup> groups = loadComicGroups();
        for (ComicGroup g : newGroups) {
            if (g != null) groups.add(g);
        }
        saveComicGroups(groups);
    }

    // 更新分组（按 id 就地替换；不存在则追加）
    public void updateComicGroup(ComicGroup group) {
        if (group == null) return;
        List<ComicGroup> groups = loadComicGroups();
        for (int i = 0; i < groups.size(); i++) {
            if (groups.get(i).getId().equals(group.getId())) {
                groups.set(i, group);
                saveComicGroups(groups);
                return;
            }
        }
        groups.add(group);
        saveComicGroups(groups);
    }

    // 删除分组（只删分组本身，分组内漫画由调用方决定去向）
    public void deleteComicGroup(String groupId) {
        if (groupId == null) return;
        List<ComicGroup> groups = loadComicGroups();
        List<ComicGroup> kept = new ArrayList<>();
        for (ComicGroup g : groups) {
            if (g != null && !groupId.equals(g.getId())) kept.add(g);
        }
        saveComicGroups(kept);
    }

    // 按 id 查找分组
    public ComicGroup findComicGroup(String groupId) {
        if (groupId == null) return null;
        for (ComicGroup g : loadComicGroups()) {
            if (groupId.equals(g.getId())) return g;
        }
        return null;
    }

    // 取某个归属（书架 or 首页）下的分组；shelfId == null 表示首页
    public List<ComicGroup> loadComicGroupsForShelf(String shelfId) {
        List<ComicGroup> result = new ArrayList<>();
        for (ComicGroup g : loadComicGroups()) {
            if (shelfId == null) {
                if (g.getShelfId() == null) result.add(g);
            } else if (shelfId.equals(g.getShelfId())) {
                result.add(g);
            }
        }
        return result;
    }

    // 找出某本漫画所在的分组（一本漫画最多只能属于一个分组，用于「不能二次分组」约束）
    public ComicGroup findGroupContainingComic(String comicId) {
        if (comicId == null) return null;
        for (ComicGroup g : loadComicGroups()) {
            if (g.containsComic(comicId)) return g;
        }
        return null;
    }

    /**
     * 「组内的某本漫画被打开了阅读」后调用：把所属分组的<b>手动摆位</b>清掉，
     * 让分组的排序键回落到 {@code ComicGroup.getSortTime()} 的折算值
     * （{@code max(组内成员最后阅读时间的最大值, 建组时间)}）——
     * 于是读了组内的漫画，整个分组会跟着这条阅读时间前移，而不是被建组时写下的
     * manualSortTime 永久钉在原地（现象＝「读了分组里的漫画，书架上的分组不排到前面」）。
     *
     * <p>为什么是「清掉」而不是「改写为 now」：清掉后排序键自动回落到折算值，
     * 而刚读那本的时间就是此刻，效果等价于把分组的时间键顶到最新，
     * 却不必新增持久化字段、也不改动组内漫画本身。</p>
     *
     * <p>只清 manualSortTime，<b>不动</b> favorite / name / shelfId / 成员，
     * 分组在别处的状态完全不受影响；本来就没手动摆过（值为 0）时直接返回，
     * 不做无谓的落盘。与电子书侧 {@code TxtLibraryManager.touchGroupForBook()} 同一套做法。</p>
     *
     * @param comicId 刚被阅读的漫画 id（不在任何分组里时什么都不做）
     */
    public void clearGroupManualSortTime(String comicId) {
        if (comicId == null) return;
        for (ComicGroup g : loadComicGroups()) {
            if (!g.containsComic(comicId)) continue;
            if (g.getManualSortTime() == 0) return;
            g.setManualSortTime(0);
            updateComicGroup(g);
            return;
        }
    }

    // 保存漫画数据
    public void saveComic(Comic comic) {
        try {
            // 保存漫画基本信息
            String key = "comic_" + comic.getId();
            String comicData = comic.getId() + "|" +
                    comic.getPath() + "|" +
                    comic.getTitle() + "|" +
                    comic.isPdf() + "|" +
                    (comic.getShelfId() != null ? comic.getShelfId() : "null") + "|" +
                    comic.isFavorite() + "|" +
                    comic.getLastReadPage() + "|" +
                    comic.getLastReadTime() + "|" +
                    comic.isEpub() + "|" +
                    comic.isMobi() + "|" +
                    comic.getTotalPages();

            // 合并到同一个 Editor，一次 apply() 完成写入，避免多次 apply() 反复重写整个 SP 文件；
            // 同时保留旧版本兼容 key（reading_progress_/last_read_time_/favorite_status_），确保旧数据仍可读。
            SharedPreferences.Editor editor = preferences.edit();
            editor.putString(key, comicData);
            editor.putInt(KEY_READING_PROGRESS + comic.getPath(), comic.getLastReadPage());
            editor.putLong(KEY_LAST_READ_TIME + comic.getPath(), comic.getLastReadTime());
            editor.putBoolean(KEY_FAVORITE_STATUS + comic.getPath(), comic.isFavorite());
            editor.apply();

            Log.i(TAG, "ComicStorage: 保存漫画完整数据 - ID: " + comic.getId() + ", 标题: " + comic.getTitle() +
                    ", 收藏状态: " + comic.isFavorite() + ", 阅读进度: " + comic.getLastReadPage() +
                    ", 最后阅读时间: " + comic.getLastReadTime() + ", 书架ID: " + comic.getShelfId());
        } catch (Exception e) {
            Log.i(TAG, "保存漫画数据失败: " + e.getMessage());
        }
    }

    // 加载漫画数据
    public Comic loadComic(String comicId, Context context) {
        return buildComic(comicId, preferences.getString("comic_" + comicId, null), context);
    }

    /**
     * 批量加载漫画：先拿一次 SP 全表快照（{@code getAll()} 返回内存 map 的拷贝），再按 id 逐个解析。
     *
     * <p>与 {@link #loadComic} 的区别只在「取字符串」这一段：逐个取是 N 次 SP 查表 + N 把锁，
     * 一次全表快照只有 1 次。书架「打开分组」要还原组内每一本（组可能几十上百本），分组批量
     * 删除 / 移动也是整组还原 —— 这类循环都该走本方法。</p>
     *
     * @param comicIds 漫画 id（顺序保留；查不到的直接跳过）
     * @param context  用于构造 Comic（解析封面 / 内容）
     */
    public List<Comic> loadComics(Collection<String> comicIds, Context context) {
        List<Comic> out = new ArrayList<>();
        if (comicIds == null || comicIds.isEmpty()) return out;
        Map<String, ?> all = preferences.getAll();
        for (String comicId : comicIds) {
            if (comicId == null) continue;
            Object v = all.get("comic_" + comicId);
            Comic c = buildComic(comicId, (v instanceof String) ? (String) v : null, context);
            if (c != null) out.add(c);
        }
        return out;
    }

    // comic_<id> 字符串 → Comic 对象（解析失败返回 null，不抛异常）
    private Comic buildComic(String comicId, String comicData, Context context) {
        try {
            if (comicData != null) {
                String[] parts = comicData.split("\\|");
                if (parts.length >= 8) {
                    String id = parts[0];
                    String path = parts[1];
                    String title = parts[2];
                    String shelfId = parts[4].equals("null") ? null : parts[4];
                    boolean isFavorite = Boolean.parseBoolean(parts[5]);
                    int lastReadPage = Integer.parseInt(parts[6]);
                    long lastReadTime = Long.parseLong(parts[7]);

                    // 创建漫画对象（isPdf/isEpub/isMobi 由构造函数自动识别）
                    Comic comic = new Comic(path, context);
                    comic.setShelfId(shelfId);
                    comic.setTitle(title);
                    comic.setFavorite(isFavorite);
                    comic.setLastReadPage(lastReadPage);
                    comic.setLastReadTime(lastReadTime);

                    // 恢复 totalPages（parts[10]，向后兼容旧数据没有此字段）
                    if (parts.length >= 11) {
                        try {
                            int totalPages = Integer.parseInt(parts[10]);
                            comic.setTotalPages(totalPages);
                        } catch (NumberFormatException ignored) {}
                    }

                    return comic;
                }
            }
        } catch (Exception e) {
            Log.i(TAG, "加载漫画数据失败: " + e.getMessage());
        }
        return null;
    }

    // 与 Comic.getId()（"comic_" + |hash|）和 saveComic 的 key（"comic_" + id）保持一致：
    // 实际存储 key = "comic_" + ("comic_" + |path.hash|) = "comic_comic_" + |hash|。
    private static String comicKeyForPath(String path) {
        return "comic_" + ("comic_" + Math.abs(path.hashCode()));
    }

    /**
     * 只取排序需要的两个字段（最后阅读时间、总页数），不构造 Comic 对象。
     *
     * 用途：分组在书架上要当成「一本漫画」参与排序，需要把组内【每一本】成员都折算成
     * 「最近阅读时间 / 总页数」。用 loadComic 逐本构造会附带 new Comic（含路径解析等开销），
     * 分组大时开销明显；这里直接读 comic_&lt;id&gt; 字符串并按 saveComic 的字段顺序取值即可。
     *
     * 字段顺序（saveComic）：0=id 1=path 2=title 3=isPdf 4=shelfId 5=isFavorite
     *                        6=lastReadPage 7=lastReadTime 8=isEpub 9=isMobi 10=totalPages
     *
     * @return long[]{lastReadTime, totalPages}；无数据或字段缺失时对应项为 0
     */
    public long[] loadComicSortKeys(String comicId) {
        if (comicId == null || comicId.isEmpty()) return new long[]{0L, 0};
        return parseComicSortKeys(preferences.getString("comic_" + comicId, null));
    }

    /**
     * 批量取排序键（最后阅读时间 / 总页数）：一次 SP 全表快照，再按 id 逐个分片解析。
     *
     * <p>书架刷新时分组卡片要遍历【每个分组的每个成员】折算排序键，逐个调
     * {@link #loadComicSortKeys} 就是「总成员数」次 getString + split + parseLong；
     * 本方法把它压成 1 次快照 + 每个成员一次 split（split 与数值解析无法再省）。</p>
     *
     * @return 漫画 id → long[]{最后阅读时间, 总页数}；查不到的 id 不在表中
     */
    public Map<String, long[]> loadComicSortKeysBatch(Collection<String> comicIds) {
        Map<String, long[]> out = new HashMap<>();
        if (comicIds == null || comicIds.isEmpty()) return out;
        Map<String, ?> all = preferences.getAll();
        for (String comicId : comicIds) {
            if (comicId == null || comicId.isEmpty() || out.containsKey(comicId)) continue;
            Object v = all.get("comic_" + comicId);
            out.put(comicId, parseComicSortKeys((v instanceof String) ? (String) v : null));
        }
        return out;
    }

    // comic_<id> 字符串 → {最后阅读时间, 总页数}（字段缺失按 0 计，不抛异常）
    private long[] parseComicSortKeys(String data) {
        long lastReadTime = 0L;
        int totalPages = 0;
        if (data == null) return new long[]{0L, 0};

        // ★不要改回 data.split("\\|")：Android 上 String.split(String) 走
        //   Pattern.compile(regex).split()（正则路径、无缓存），每次调用都要重新编译正则、
        //   分配 String[] 并给每一段 substring。本方法在书架每次刷新时要跑「全部漫画成员数」次
        //   （见 buildShelfReadTimes / 分组排序键），几千本时主线程直接被拖住 —— 真机 MIUIScout
        //   抓到主线程停在 String.split，本条消息处理耗时 2.5 秒。
        //   这里手写单趟扫描：只取第 7 / 10 段，取到第 10 段即收工，不分配数组。
        //   字段顺序见 saveComic：0=id 1=path 2=title 3=isPdf 4=shelfId 5=isFavorite
        //                       6=lastReadPage 7=lastReadTime 8=isEpub 9=isMobi 10=totalPages
        int field = 0;
        int from = 0;
        int n = data.length();
        for (int i = 0; i <= n; ++i) {
            if (i < n && data.charAt(i) != '|') continue;
            if (field == 7) {
                lastReadTime = parseLongField(data, from, i);
            } else if (field == 10) {
                totalPages = parseIntField(data, from, i);
                break;
            }
            ++field;
            from = i + 1;
        }
        return new long[]{lastReadTime, totalPages};
    }

    /** 取 {@code data[from,to)} 的 long；空段或非法值按 0（与原先 try/catch 的语义一致）。 */
    private static long parseLongField(String data, int from, int to) {
        if (to <= from) return 0L;
        try {
            return Long.parseLong(data.substring(from, to));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** 同上，int 版。 */
    private static int parseIntField(String data, int from, int to) {
        if (to <= from) return 0;
        try {
            return Integer.parseInt(data.substring(from, to));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 批量取「阅读进度 + 最后阅读时间」：一次 SP 全表快照，只 split + 数值解析，不构造 Comic。
     *
     * <p>用途：从阅读器返回时，书架上当前这一页的每条都要按存储里的最新进度刷一遍 ——
     * 读者可能连续跳了好几章（末页「打开下一章」会再起一个 ReaderActivity，返回上下文被最后一本覆盖），
     * 回来时**不止一本**的进度变了。逐一 {@code createComicFromPath} 会为每条 new Comic（含 file stat
     * 等开销），整页上百条放主线程不划算；这里只读 {@code comic_<id>} 字符串的第 6/7 段，
     * 与 {@link #loadComicSortKeysBatch} 同一套做法。</p>
     *
     * <p>字段顺序（saveComic）：6=lastReadPage 7=lastReadTime；没有 {@code comic_<id>} 新数据的
     * 回落到旧版 per-path 键（{@code reading_progress_} / {@code last_read_time_}），与
     * {@code createComicFromPath → loadLegacyData} 同源。</p>
     *
     * @return path → long[]{lastReadPage, lastReadTime}；**完全没有记录的 path 不在表里**
     *         （调用方必须跳过，别用 0 覆盖现存值）
     */
    public Map<String, long[]> loadReadingProgressBatch(Collection<String> paths) {
        Map<String, long[]> out = new HashMap<>();
        if (paths == null || paths.isEmpty()) return out;
        Map<String, ?> all = preferences.getAll();
        for (String path : paths) {
            if (path == null || path.isEmpty() || out.containsKey(path)) continue;
            Object v = all.get(comicKeyForPath(path));
            if (v instanceof String) {
                long[] kv = parseReadingProgress((String) v);
                if (kv != null) {
                    out.put(path, kv);
                    continue;
                }
            }
            Object pageV = all.get(KEY_READING_PROGRESS + path);
            Object timeV = all.get(KEY_LAST_READ_TIME + path);
            if (pageV != null || timeV != null) {
                long page = (pageV instanceof Number) ? ((Number) pageV).longValue() : 0L;
                long time = (timeV instanceof Number) ? ((Number) timeV).longValue() : 0L;
                out.put(path, new long[]{page, time});
            }
        }
        return out;
    }

    // comic_<id> 字符串 → {lastReadPage, lastReadTime}；串异常 / 字段不足返回 null（调用方回落旧版键）
    private long[] parseReadingProgress(String data) {
        if (data == null) return null;
        try {
            String[] parts = data.split("\\|");
            if (parts.length < 8) return null;
            long page = 0L;
            long time = 0L;
            try {
                page = Long.parseLong(parts[6]);
            } catch (NumberFormatException ignored) {}
            try {
                time = Long.parseLong(parts[7]);
            } catch (NumberFormatException ignored) {}
            return new long[]{page, time};
        } catch (Exception e) {
            Log.e(TAG, "解析漫画阅读进度失败: " + data, e);
            return null;
        }
    }

    // 获取「继续阅读」列表：近期阅读过且已有进度（lastReadPage>0）的漫画，
    // 按最后阅读时间倒序，最多返回 limit 个。
    //
    // 性能优化：原先对库中【每一本】漫画都 new Comic 再判断进度，库大时在 onResume/冷启动
    // 主线程上会触发 APP_SCOUT_SLOW。这里改为先只读轻量的 comic_<id> 字符串做预筛，
    // 无阅读进度的直接跳过、不再构造 Comic；只有通过预筛的少数几本才走完整 createComicFromPath。
    // 对没有新版对象（仅有旧版 per-path 数据）的漫画，字符串为 null，仍走原回退逻辑，行为不变。
    public List<Comic> getContinueReadingList(int limit, Context context) {
        List<Comic> result = new ArrayList<>();
        for (String path : loadComicPaths()) {
            // 轻量预筛：优先用已保存的 comic_<id> 字符串判断是否有阅读进度
            String data = preferences.getString(comicKeyForPath(path), null);
            if (data != null) {
                String[] parts = data.split("\\|");
                int lastReadPage = 0;
                if (parts.length >= 7) {
                    try {
                        lastReadPage = Integer.parseInt(parts[6]);
                    } catch (NumberFormatException ignored) {
                        // 字段异常：不预筛，落到下面的完整构造逻辑兜底
                    }
                }
                if (lastReadPage <= 0) {
                    continue; // 无进度，直接跳过，省去 new Comic（含 file stat 等开销）
                }
            }
            // 通过预筛或旧版数据：走原逻辑构造（含旧版回退），保证 title/进度/时间一致
            Comic c = createComicFromPath(path, context);
            if (c != null && c.getLastReadPage() > 0) {
                result.add(c);
            }
        }
        result.sort((a, b) -> Long.compare(b.getLastReadTime(), a.getLastReadTime()));
        if (result.size() > limit) {
            result = new ArrayList<>(result.subList(0, limit));
        }
        return result;
    }

    // 从路径创建漫画对象（兼容旧版本）
    public Comic createComicFromPath(String path, Context context) {
        // 轻量化创建，不再在构造函数中扫描文件
        Comic comic = new Comic(path, context);

        // 直接从 SharedPreferences 加载元数据，避免再次创建 Comic
        String key = "comic_" + comic.getId();
        String comicData = preferences.getString(key, null);

        if (comicData != null) {
            try {
                String[] parts = comicData.split("\\|");
                if (parts.length >= 8) {
                    // 直接解析数据设置到 comic 上，避免 loadComic 再次 new Comic
                    String shelfId = parts[4].equals("null") ? null : parts[4];
                    boolean isFavorite = Boolean.parseBoolean(parts[5]);
                    int lastReadPage = Integer.parseInt(parts[6]);
                    long lastReadTime = Long.parseLong(parts[7]);

                    comic.setShelfId(shelfId);
                    comic.setFavorite(isFavorite);
                    comic.setLastReadPage(lastReadPage);
                    comic.setLastReadTime(lastReadTime);
                    // 标题使用保存的
                    if (parts.length > 2 && parts[2] != null && !parts[2].isEmpty()) {
                        comic.setTitle(parts[2]);
                    }
                    // 恢复 totalPages（parts[10]，向后兼容旧数据没有此字段）
                    if (parts.length >= 11) {
                        try {
                            int totalPages = Integer.parseInt(parts[10]);
                            comic.setTotalPages(totalPages);
                        } catch (NumberFormatException ignored) {}
                    }

//                    Log.i(TAG, "ComicStorage: 加载已保存漫画元数据 - ID: " + comic.getId() +
//                            ", 标题: " + comic.getTitle() +
//                            ", 书架ID: " + shelfId +
//                            ", 收藏: " + isFavorite +
//                            ", 进度: " + lastReadPage);
                }
            } catch (Exception e) {
                Log.i(TAG, "解析漫画元数据失败: " + e.getMessage());
                loadLegacyData(comic, path);
            }
        } else {
            // 没有保存的数据，加载旧版本数据
            loadLegacyData(comic, path);
        }

        return comic;
    }

    // 加载旧版本阅读进度等数据
    private void loadLegacyData(Comic comic, String path) {
        comic.setLastReadPage(loadReadingProgress(path));
        comic.setLastReadTime(loadLastReadTime(path));
        comic.setFavorite(loadFavoriteStatus(path));

        if (comic.getLastReadTime() == 0) {
            comic.setLastReadTime(System.currentTimeMillis());
        }

        Log.i(TAG, "ComicStorage: 使用旧版本数据 - 路径: " + path +
                ", 收藏: " + comic.isFavorite() +
                ", 进度: " + comic.getLastReadPage());
    }
}