package com.comicreader.utils;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Environment;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 通用工具类 — 统一定义文件类型判断、系统检测、权限检查等共用方法
 */
public final class FileUtils {

    private FileUtils() {
        // 不可实例化
    }

    // ==================== 文件名类型判断 ====================

    /** 支持的图片扩展名 */
    private static final String[] IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".gif", ".webp"};

    /** 与真实内容同后缀、但其实是系统 / 缩略图元数据的固定文件名（小写比较） */
    private static final String[] SYSTEM_META_NAMES = {"thumbs.db", "ehthumbs.db", "desktop.ini"};

    /** 系统 / 缩略图 / 回收站目录名（前缀匹配，小写比较）：群晖 NAS 的 @eaDir、回收站等 */
    private static final String[] SYSTEM_META_PREFIXES = {"@eadir", "#recycle", "$recycle.bin"};

    /**
     * 判断是否为「系统 / 隐藏 / 元数据」文件 —— 这类文件不是用户内容，绝不能当成漫画页或封面。
     * <p>典型来源：</p>
     * <ul>
     *   <li>macOS 在 U 盘 / 移动硬盘上生成的 AppleDouble 伴生文件（{@code ._xxx.jpg}）与 {@code .DS_Store}；</li>
     *   <li>Windows 的 {@code Thumbs.db} / {@code desktop.ini}；</li>
     *   <li>群晖等 NAS 的 {@code @eaDir} 缩略图目录、{@code #recycle} 回收站。</li>
     * </ul>
     * <p>危害：{@code ._xxx.jpg} 的扩展名与真图片完全一致，只按后缀判断会被收进图片列表；
     * 而自然排序里 {@code "."} 属符号类（权重最低）排在真实文件名之前，
     * 于是它被选作「封面」并成为第 1 页 —— 实际是 4KB 资源分叉数据，
     * Glide 解码报 {@code setDataSource failed: status = 0x80000000}，表现为封面空白 / 首几页黑屏。</p>
     */
    public static boolean isSystemOrHiddenFile(String filename) {
        if (filename == null || filename.isEmpty()) return false;
        // 以 "." 开头：.DS_Store、._xxx.jpg、.thumbnails 等
        if (filename.charAt(0) == '.') return true;
        String lower = filename.toLowerCase(Locale.US);
        for (String name : SYSTEM_META_NAMES) {
            if (lower.equals(name)) return true;
        }
        for (String prefix : SYSTEM_META_PREFIXES) {
            if (lower.startsWith(prefix)) return true;
        }
        return false;
    }

    /** 判断文件名是否为图片（系统 / 隐藏文件一律不算） */
    public static boolean isImageFile(String filename) {
        if (filename == null || isSystemOrHiddenFile(filename)) return false;
        String lower = filename.toLowerCase(Locale.US);
        for (String ext : IMAGE_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    /** 判断文件名是否为PDF（系统 / 隐藏文件一律不算） */
    public static boolean isPdfFile(String filename) {
        if (filename == null || isSystemOrHiddenFile(filename)) return false;
        return filename.toLowerCase(Locale.US).endsWith(".pdf");
    }

    /** 判断文件名是否为 EPUB（系统 / 隐藏文件一律不算） */
    public static boolean isEpubFile(String filename) {
        if (filename == null || isSystemOrHiddenFile(filename)) return false;
        return filename.toLowerCase(Locale.US).endsWith(".epub");
    }

    /** 判断文件名是否为 MOBI/AZW3（系统 / 隐藏文件一律不算） */
    public static boolean isMobiFile(String filename) {
        if (filename == null || isSystemOrHiddenFile(filename)) return false;
        String lower = filename.toLowerCase(Locale.US);
        return lower.endsWith(".mobi") || lower.endsWith(".azw3") || lower.endsWith(".azw");
    }

    /** 判断文件名是否为电子书（EPUB / MOBI / AZW3） */
    public static boolean isEbookFile(String filename) {
        return isEpubFile(filename) || isMobiFile(filename);
    }

    /**
     * 判断文件名是否为 TXT 纯文本（系统 / 隐藏文件一律不算）。
     * <p>电子书模块导入的就是 .txt；漫画侧的「添加漫画」不认这一类型，
     * 它只出现在电子书选择器（{@code PICK_MODE_TXT}）里。</p>
     */
    public static boolean isTxtFile(String filename) {
        if (filename == null || isSystemOrHiddenFile(filename)) return false;
        return filename.toLowerCase(Locale.US).endsWith(".txt");
    }

    /** 目录树递归扫描的最大深度（收集 .txt / 判定「整目录已添加」共用同一上限，保证两侧口径一致）。 */
    private static final int MAX_TXT_SCAN_DEPTH = 8;

    /**
     * 递归收集目录内所有 .txt 文件（含各级子目录，跳过隐藏 / 系统文件），
     * 把绝对路径（统一成正斜杠）加入 {@code out}。
     * <p>电子书模块按「整个目录」导入时用它把文件夹展开成书单；深度上限
     * {@link #MAX_TXT_SCAN_DEPTH}，避免异常深的目录树把界面卡住。</p>
     */
    public static void collectTxtFiles(File dir, java.util.Collection<String> out) {
        collectTxtFiles(dir, out, 0);
    }

    private static void collectTxtFiles(File dir, java.util.Collection<String> out, int depth) {
        if (dir == null || out == null || depth > MAX_TXT_SCAN_DEPTH) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            String name = c.getName();
            if (isSystemOrHiddenFile(name)) continue;
            if (c.isDirectory()) {
                collectTxtFiles(c, out, depth + 1);
            } else if (isTxtFile(name)) {
                out.add(pathKey(c));
            }
        }
    }

    /**
     * 路径键：绝对路径统一成正斜杠形式，供「已添加」判定这类<b>按路径比对</b>的场景使用。
     *
     * <p>★电子书与漫画<b>共用同一把尺</b>：漫画侧内联写的 {@code getAbsolutePath().replace("\\", "/")}
     * 就是这个表达式，两边算出来的键必须完全一致。</p>
     *
     * <p>★<b>绝不做大小写归一</b>：Linux 文件系统大小写敏感，把路径小写化会让键与真实路径对不上
     * （曾经用「文件名小写 + 字节数」当键，才需要小写）。</p>
     */
    public static String pathKey(File f) {
        if (f == null) return "";
        String p = f.getAbsolutePath();
        return p == null ? "" : p.replace("\\", "/");
    }

    /** {@link #pathKey(File)} 的字符串入参版本（null 返回空串）。 */
    public static String pathKey(String path) {
        if (path == null) return "";
        return path.replace("\\", "/");
    }

    /**
     * 判断一个目录（含各级子目录）内的 .txt 是否<b>全部</b>已在电子书书库里。
     * <p>{@code addedPaths} 为书库中已有电子书的<b>绝对路径</b>集合（{@link #pathKey(File)}）。
     * 目录内没有任何 .txt 时返回 false —— 无从判断「已添加」，与漫画侧「无内容不算已添加」一致。</p>
     * <p>与 {@link #collectTxtFiles(File, java.util.Collection)} 使用同一套扫描规则与深度上限，
     * 保证「列表上显示已添加」与「点进去实际会导入哪些」永远一致。</p>
     * <p>★★这是<b>重 IO</b>：要递归整棵子树，每个目录一次 {@code listFiles()}，外置存储上还可能很慢。
     * 因此<b>绝不能在主线程调用</b> —— 曾在 {@code FileAdapter.onBindViewHolder} 里同步调用它，
     * 把主线程卡死 5 秒以上（APP_SCOUT_HANG，表现为「打开电子书添加时黑屏」）。
     * 只允许在后台线程里调用（见 {@code FileAdapter} 的后台扫描器）。</p>
     */
    public static boolean isAllTxtAdded(File dir, java.util.Set<String> addedPaths) {
        if (dir == null || !dir.isDirectory() || addedPaths == null || addedPaths.isEmpty()) return false;
        TxtAddedStat stat = new TxtAddedStat();
        scanTxtAdded(dir, addedPaths, stat, 0);
        return stat.total > 0 && stat.total == stat.added;
    }

    /** {@link #scanTxtAdded} 的可变统计状态 */
    private static final class TxtAddedStat {
        int total;    // 已扫到的 .txt 总数
        int added;    // 其中已在书库里的数量
        boolean miss; // 已发现「不在书库」的 .txt —— 结论已定，整棵子树可以立刻收工
    }

    private static void scanTxtAdded(File dir, java.util.Set<String> addedPaths, TxtAddedStat stat, int depth) {
        if (stat.miss || depth > MAX_TXT_SCAN_DEPTH) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (stat.miss) return; // 兄弟节点也不必再看
            String name = c.getName();
            if (isSystemOrHiddenFile(name)) continue;
            if (c.isDirectory()) {
                scanTxtAdded(c, addedPaths, stat, depth + 1);
            } else if (isTxtFile(name)) {
                stat.total++;
                // ★与漫画同口径按「绝对路径」判定：它不依赖 stat，缺「所有文件访问」权限也不会出假结果
                if (addedPaths.contains(pathKey(c))) {
                    stat.added++;
                } else {
                    // 只要有一本没进书库就谈不上「已全部添加」：立即收工，
                    // 不必把（可能上万项的）子树走完才知道结论
                    stat.miss = true;
                    return;
                }
            }
        }
    }

    /**
     * 判断文件夹是否包含可直接阅读的内容（直接子文件中存在图片 / PDF / 电子书）。
     * <p>用于决定该文件夹能否作为一本漫画加入：只有含直接可读内容的文件夹才加入，
     * 否则仅处理其（已在展开列表中单独列出的）子文件夹。</p>
     */
    public static boolean hasReadableComicContent(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        File[] children = dir.listFiles();
        if (children == null) return false;
        for (File child : children) {
            if (child.isFile()) {
                String name = child.getName();
                if (isImageFile(name) || isPdfFile(name) || isEbookFile(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 判断文件夹本体是否包含直接的「图片」内容（不含 PDF / 电子书）。
     * <p>用于区分两类文件夹：
     * 含图片 → 视为「图片漫画文件夹」，整本作为一本漫画加入；
     * 不含图片（但可能含 PDF / 电子书）→ 不把文件夹作为一本漫画，而是拆成内部每个 PDF / 电子书单独加入。</p>
     */
    public static boolean hasImageContent(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        File[] children = dir.listFiles();
        if (children == null) return false;
        for (File child : children) {
            if (child.isFile() && isImageFile(child.getName())) {
                return true;
            }
        }
        return false;
    }

    // ==================== 系统检测 ====================

    private static Boolean sIsHarmonyOS = null;

    /** 检查是否为HarmonyOS/华为/荣耀系统（结果缓存，只检测一次） */
    public static boolean isHarmonyOS() {
        if (sIsHarmonyOS != null) return sIsHarmonyOS;
        try {
            // 方式1：鸿蒙特征类（部分机型不存在，需配合方式2）
            Class.forName("com.huawei.system.BuildEx");
            sIsHarmonyOS = true;
        } catch (Exception e) {
            // 方式2：通过厂商/品牌/版本标识兜底判断华为与荣耀
            String brand = Build.BRAND != null ? Build.BRAND.toLowerCase() : "";
            String manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER.toLowerCase() : "";
            String display = Build.DISPLAY != null ? Build.DISPLAY.toLowerCase() : "";
            String fingerprint = Build.FINGERPRINT != null ? Build.FINGERPRINT.toLowerCase() : "";
            String hardware = Build.HARDWARE != null ? Build.HARDWARE.toLowerCase() : "";
            boolean huaweiLike = brand.contains("huawei") || brand.contains("honor")
                    || manufacturer.contains("huawei") || manufacturer.contains("honor")
                    || display.contains("emui") || display.contains("harmony") || display.contains("magic")
                    || fingerprint.contains("huawei") || fingerprint.contains("honor")
                    || hardware.contains("kirin") || hardware.contains("hi3") || hardware.contains("hi6");
            sIsHarmonyOS = huaweiLike;
        }
        return sIsHarmonyOS;
    }

    // ==================== 存储权限检查 ====================

    /**
     * 检查是否有完整的存储访问权限
     * <p>兼容 Android 10- / 11+ / 13+ / HarmonyOS 多种场景</p>
     * <p>关键点：Android 10(API 29) 起 WRITE_EXTERNAL_STORAGE 已被平台设为
     * maxSdkVersion=28，在更高版本上 checkSelfPermission 永远返回 DENIED，
     * 因此绝不能把它作为"是否有权限"的硬性条件，否则菜单永远弹不出。</p>
     */
    public static boolean checkStoragePermission(Context context) {
        // 管理所有文件权限（Android 11+ 非鸿蒙定制 ROM 常见，鸿蒙部分机型也支持）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && Environment.isExternalStorageManager()) {
            return true;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+：以媒体读取权限为准（READ_MEDIA_IMAGES 或 旧版 READ_EXTERNAL_STORAGE）
            boolean hasImages = ContextCompat.checkSelfPermission(context,
                    Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED;
            boolean hasLegacy = ContextCompat.checkSelfPermission(context,
                    Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
            return hasImages || hasLegacy;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11/12：只需 READ_EXTERNAL_STORAGE（WRITE 在 API29+ 已不可授予）
            return ContextCompat.checkSelfPermission(context,
                    Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        }

        // Android 10 及以下：需要 READ + WRITE
        boolean hasRead = ContextCompat.checkSelfPermission(context,
                Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        boolean hasWrite = ContextCompat.checkSelfPermission(context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        return hasRead && hasWrite;
    }

    /**
     * 判断应用是否拥有"真正可枚举任意文件"的存储访问权限。
     * <p>与 {@link #checkStoragePermission(Context)} 的区别：Android 11+ 上后者仅凭
     * {@code READ_MEDIA_IMAGES} 就返回 true，但该媒体权限无法让 {@code File} API 枚举
     * PDF / EPUB / MOBI 等非媒体文件（只能读图片）。文件浏览器、导入书架等依赖
     * {@code File.listFiles()} 枚举全部文件类型的功能，必须以"管理所有文件"权限为准，
     * 否则会出现"文件夹能显示、PDF / 电子书却不显示"的问题。</p>
     */
    public static boolean hasFullFileAccess(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+：必须拥有"管理所有文件"权限
            return Environment.isExternalStorageManager();
        }
        // Android 10 及以下：READ + WRITE
        boolean hasRead = ContextCompat.checkSelfPermission(context,
                Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        boolean hasWrite = ContextCompat.checkSelfPermission(context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
        return hasRead && hasWrite;
    }

    // ==================== Toast 消息 ====================

    private static Toast sCurrentToast;

    /**
     * 快速显示一条消息，自动覆盖前一条，防止排队。
     * 使用自定义 TextView 视图（而非系统 Toast.makeText），避免华为/鸿蒙等 ROM
     * 在 Toast 左侧自动注入应用图标；并跟随当前昼夜模式反转配色。
     *
     * 停留时长固定 {@link Toast#LENGTH_LONG}，全工程不分场景统一，不对外暴露入参。
     */
    public static void makeText(Context context, String message) {
        if (sCurrentToast != null) {
            sCurrentToast.cancel();
        }
        // 自定义纯文字视图：ROM 无法注入图标
        TextView tv = new TextView(context);
        tv.setText(message);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        int paddingH = dpToPx(context, 16);
        int paddingV = dpToPx(context, 8);
        tv.setPadding(paddingH, paddingV, paddingH, paddingV);

        // 跟随昼夜模式反转配色：夜间=白底黑字，日间=黑底白字
        boolean isDarkMode = true; // 默认夜间（与 ComicStorage 默认一致）
        try {
            isDarkMode = new ComicStorage(context).loadDarkModeSetting();
        } catch (Exception ignored) {
            // 读取失败则回落夜间默认
        }
        int bgColor, textColor;
        if (isDarkMode) {
            bgColor = Color.WHITE;
            textColor = Color.BLACK;
        } else {
            bgColor = Color.BLACK;
            textColor = Color.WHITE;
        }
        tv.setTextColor(textColor);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dpToPx(context, 8));
        tv.setBackground(bg);

        sCurrentToast = new Toast(context);
        sCurrentToast.setView(tv);
        sCurrentToast.setDuration(Toast.LENGTH_LONG);//显示时间3.5s
        sCurrentToast.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM, 0, dpToPx(context, 64));

        // 原生带图标的 Toast
//        sCurrentToast = Toast.makeText(context, message, Toast.LENGTH_LONG);

        sCurrentToast.show();
    }

    /** dp 转 px 工具 */
    private static int dpToPx(Context context, int dp) {
        return (int) (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                context.getResources().getDisplayMetrics()) + 0.5f);
    }

    // ==================== 递归删除 ====================

    /**
     * 递归删除文件或文件夹（文件夹会删除其下所有内容）。
     * @return 最终目标是否成功删除
     */
    public static boolean deleteRecursive(File file) {
        if (file == null) return false;
        if (!file.exists()) return true;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        return file.delete();
    }

    // ==================== 删除记录 ====================

    /**
     * 在指定目录写入（追加）一份删除记录 txt，记录被删除项的名称与原路径，
     * 便于事后追溯被删内容。文件名固定为 {@code ComicReader_Deleted.txt}。
     *
     * @param parentDir 删除目标所在目录（记录文件写在这里）
     * @param entries   每条记录，例如 "名称: xxx\n原路径: /abs/path"
     */
    public static void writeDeletionLog(File parentDir, List<String> entries) {
        if (parentDir == null || !parentDir.isDirectory()
                || entries == null || entries.isEmpty()) {
            return;
        }
        File log = new File(parentDir, "ComicReader_Deleted.txt");
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        try (FileWriter fw = new FileWriter(log, true)) {
            fw.write("==== 删除时间: " + sdf.format(new Date()) + " ====\n");
            for (String entry : entries) {
                fw.write(entry + "\n");
            }
            fw.write("\n");
        } catch (IOException e) {
            // 记录失败不应阻断删除主流程
        }
    }

    // ==================== 存储卷检测 ====================

    /**
     * 获取所有可访问的存储卷（内部存储 + 外部SD卡）
     * <p>扫描 /storage/ 目录，识别 SD 卡挂载点</p>
     */
    public static List<File> getStorageVolumes() {
        List<File> volumes = new ArrayList<>();

        // 内部存储
        File internal = Environment.getExternalStorageDirectory();
        if (internal != null && internal.exists()) {
            volumes.add(internal);
        }

        // 扫描 /storage/ 查找外部 SD 卡
        File storageDir = new File("/storage");
        if (storageDir.exists() && storageDir.canRead()) {
            File[] files = storageDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isDirectory() && f.canRead()
                            && !f.getName().equals("emulated")
                            && !f.getName().equals("self")) {
                        // 是有效的挂载卷（至少包含一些内容）
                        String[] children = f.list();
                        if (children != null && children.length > 0) {
                            volumes.add(f);
                        }
                    }
                }
            }
        }

        return volumes;
    }

    // ==================== 名称自然排序 ====================

    /** 段类别权重：符号 &lt; 数字 &lt; 字母（对齐 Windows 资源管理器 / StrCmpLogicalW 的名称排序） */
    private static final int RANK_SYMBOL = 0;
    private static final int RANK_NUMBER = 1;
    private static final int RANK_LETTER = 2;

    /**
     * 名称自然排序（全项目唯一实现，漫画页序 / 文件浏览 / 书架列表 / 上下章顺序都走这里）。
     *
     * <p>逐字符比较，只在「两边同时是数字」时把连续数字整体当成一个数字段按数值比较。
     * 字符按类别排先后，顺序为 <b>符号 &lt; 数字 &lt; 字母</b>（对齐 Windows 资源管理器
     * 使用的 {@code StrCmpLogicalW}）。</p>
     *
     * <ul>
     *   <li>两边都是数字 → 读完整个数字段按数值比较（1 &lt; 2 &lt; 10，而不是字典序 1 &lt; 10 &lt; 2）；</li>
     *   <li>类别不同 → 类别小的在前，因此 <b>数字排在英文字母前面</b>：
     *       {@code 001.jpg 002.jpg cover.jpg}（而不再是 {@code cover.jpg 001.jpg 002.jpg}）；
     *       符号开头的 {@code -x.jpg} 又排在数字段之前，与 Windows 一致；</li>
     *   <li>类别相同 → 忽略大小写比较字符本身；</li>
     *   <li>一方已耗尽 → 短的在前（{@code a.jpg} 排在 {@code a1.jpg} 前）。</li>
     * </ul>
     *
     * <p><b>为什么必须逐字符，而不是按「非数字段」整段比较：</b>整段比较会把扩展名一起吞进
     * 字母段，{@code a.jpg} 的段是 {@code "a.jpg"}、{@code a1.jpg} 的段是 {@code "a"}，
     * 整段比较直接判 {@code "a"} 是前缀而返回，于是 {@code a1.jpg} 被错排到 {@code a.jpg} 前面。
     * 逐字符比较时 {@code a.jpg} 在第 2 个位置拿 {@code '.'}（符号）与 {@code a1.jpg} 的
     * {@code '1'}（数字）比，符号优先，顺序才正确。</p>
     *
     * <p><b>另外「数字段要整体按数值比」也不能省：</b>旧的「抽取名称中第一个数字段再比大小」写法
     * 会把 {@code 001} 与 {@code B1} 都算成 1 而判为相等，排序退化成目录枚举顺序，
     * 出现 {@code 001 B1 002 B2} 这种把同系列打散的交错结果。现在的结果是
     * {@code 001 002 003 B1 B2 B3}，与 Windows 资源管理器一致。</p>
     */
    public static int compareNameNatural(String a, String b) {
        if (a == null) a = "";
        if (b == null) b = "";
        int i = 0, j = 0;
        int lenA = a.length(), lenB = b.length();
        while (i < lenA && j < lenB) {
            char ca = a.charAt(i);
            char cb = b.charAt(j);
            boolean da = Character.isDigit(ca);
            boolean db = Character.isDigit(cb);

            if (da && db) {
                // 数字段：读到段尾，按「去前导零后的位数 + 字典序」比较（等价数值比较且不会溢出）
                int startA = i;
                while (i < lenA && Character.isDigit(a.charAt(i))) i++;
                int startB = j;
                while (j < lenB && Character.isDigit(b.charAt(j))) j++;
                int sigA = startA;
                while (sigA < i - 1 && a.charAt(sigA) == '0') sigA++;
                int sigB = startB;
                while (sigB < j - 1 && b.charAt(sigB) == '0') sigB++;
                int cmp = Integer.compare(i - sigA, j - sigB);
                if (cmp == 0) cmp = a.substring(sigA, i).compareTo(b.substring(sigB, j));
                if (cmp != 0) return cmp;
                // 数值相同（如 001 与 1）：位数少的在前，保证比较器稳定可传递
                cmp = Integer.compare(i - startA, j - startB);
                if (cmp != 0) return cmp;
                continue; // 数字段相等，继续比后面的字符
            }

            // 至少一边不是数字：按字符类别比较，类别相同再忽略大小写比字符本身
            int rankA = charRank(ca);
            int rankB = charRank(cb);
            if (rankA != rankB) return Integer.compare(rankA, rankB);
            char ua = Character.toUpperCase(ca);
            char ub = Character.toUpperCase(cb);
            if (ua != ub) return Character.compare(ua, ub);
            i++;
            j++;
        }
        // 一方已耗尽：剩余越长越靠后
        return Integer.compare(lenA - i, lenB - j);
    }

    /**
     * 单字符类别权重：数字 → {@link #RANK_NUMBER}，字母（含中文等）→ {@link #RANK_LETTER}，
     * 其余（{@code _ - ( [ . 空格} 等）→ {@link #RANK_SYMBOL}。
     */
    private static int charRank(char c) {
        if (Character.isDigit(c)) return RANK_NUMBER;
        return Character.isLetter(c) ? RANK_LETTER : RANK_SYMBOL;
    }
}
