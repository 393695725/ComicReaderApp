package com.comicreader.utils;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.comicreader.models.BrowseEntry;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 浏览模式的目录扫描器：<b>后台单线程</b>扫一层目录，结果回主线程。
 *
 * <p>★三条铁律（都栽过）：</p>
 * <ol>
 *   <li><b>绝不在列表绑定里做 IO</b>：绑定只读 {@link BrowseEntry} 里的字段，条目一律由本类
 *       在后台算好；文件夹的 2×2 封面走 {@link #requestFolderCovers} 异步补。</li>
 *   <li><b>代际 token</b>：每次 {@link #scan} 自增一枚，回来的结果若 token 已过期就丢弃 ——
 *       快速连点「上一级」时，晚到的旧目录结果会把界面盖回去（表现为「点了返回却跳回原来那层」）。</li>
 *   <li><b>任何一次 {@code listFiles()} 失败都不能把整个目录清空</b>：当前目录读不到时返回
 *       {@link BrowseResult#readFailed} = true 让宿主显示错误态；某个子目录读不到只跳过那一条。</li>
 * </ol>
 *
 * <p>分类规则（与产品口径一致）：</p>
 * <ul>
 *   <li>子目录：有子目录 / 有 PDF / 有电子书 / 图片与其它文件混合 → <b>文件夹卡</b>；
 *       只有图片（无子目录无 PDF 无电子书）→ <b>漫画卡</b>（整目录算一本）；空目录或只含其它扩展名 → 不显示；</li>
 *   <li>当前目录直接的 PDF 文件 → 漫画卡（{@code isPdf} = true）；
 *       .zip / .cbz 压缩包 → 漫画卡（{@code isZip} = true，点开自动解压阅读，
 *       封面由 {@link #requestZipCover} 后台异步取包内首图）；
 *       EPUB / MOBI / AZW3 文件 → 漫画卡（{@code isEbook} = true，点击走电子书阅读器）；</li>
 *   <li>当前目录<b>直接</b>含图片时，额外在最前插一条「本目录漫画（N 张）」。</li>
 * </ul>
 *
 * <p><b>两种模式</b>（{@link #MODE_COMIC} / {@link #MODE_EBOOK}）：目录结构、排序、缓存、并发
 * 全部共用；只有「什么算可显示条目」不同。电子书模式只认 TXT（文件 + 含 TXT 的子目录），
 * 直接 TXT 文件用 {@link BrowseEntry#TYPE_COMIC} + {@code isTxt=true}，点击走 TXT 阅读器。</p>
 *
 * <p>★★<b>只往下探两层</b>：扫某个目录时要给每个子目录定型（文件夹 / 图片漫画），这需要列一次
 * 子目录本身；但子目录的子目录<b>不需要再看</b>（它们的子目录数从上一层就能数出来）。
 * 若在这里递归，打开一个「50 个子目录 × 50 个子目录」的大目录就会发起 2500 次
 * {@code listFiles()}，外置存储上直接假死。所以「列一层拿统计」与「列一层再递归定型子项」
 * 是两个不同的东西：{@link #probe} 只统计不递归，{@link #loadDeep} 才生成子项。</p>
 */
public class BrowseScanner {

    private static final String TAG = "BrowseScanner";

    /** 漫画浏览模式：图片目录 / PDF / EPUB / MOBI */
    public static final int MODE_COMIC = 0;
    /** 电子书浏览模式：只认 TXT 文件与含 TXT 的子目录 */
    public static final int MODE_EBOOK = 1;

    /** 排序方式（与 FileBrowserActivity 完全同口径）：正序默认方向见 {@link #baseCompare} */
    public static final int SORT_TIME = 0;  // 正序＝新→旧
    public static final int SORT_NAME = 1;  // 正序＝自然升序（符号 &lt; 数字 &lt; 字母）
    public static final int SORT_SIZE = 2;  // 正序＝大→小

    /** 目录扫描结果缓存上限（超限直接清空，够用且实现简单） */
    private static final int CACHE_LIMIT = 300;
    /** 文件夹卡 2×2 拼贴最多 4 张 */
    private static final int FOLDER_COVER_MAX = 4;
    /** 补封面时最多再看 8 个子目录（防止超大目录封面迟迟不回） */
    private static final int FOLDER_COVER_SUBDIRS = 8;

    /** 按名称自然序（全项目唯一实现，见 FileUtils.compareNameNatural） */
    private static final Comparator<File> BY_NAME =
            (a, b) -> FileUtils.compareNameNatural(a.getName(), b.getName());

    /** 扫描结果回调（主线程） */
    public interface Callback {
        void onResult(BrowseResult result);
    }

    /** 文件夹封面回调（主线程） */
    public interface CoverCallback {
        void onCoversReady(BrowseEntry entry, List<String> covers);
    }

    /** 一次目录扫描的完整结果 */
    public static final class BrowseResult {
        /** 被扫描的目录 */
        public final File dir;
        /** 已排序的条目（「本目录漫画」→ 文件夹 → 漫画） */
        public final List<BrowseEntry> entries;
        /** 文件夹卡数量 */
        public final int folderCount;
        /** 漫画卡数量（含「本目录漫画」与 PDF） */
        public final int comicCount;
        /** 是否有上级目录（仅用于显示；回上级以宿主记录的根目录为准） */
        public final boolean hasParent;
        /** 该目录是否读取失败（无权限 / IO 错误） */
        public final boolean readFailed;

        BrowseResult(File dir, List<BrowseEntry> entries, int folderCount, int comicCount,
                     boolean hasParent, boolean readFailed) {
            this.dir = dir;
            this.entries = entries;
            this.folderCount = folderCount;
            this.comicCount = comicCount;
            this.hasParent = hasParent;
            this.readFailed = readFailed;
        }
    }

    /** 一层目录的「统计」结果（不递归，不含子项定型） */
    private static final class Probe {
        final long lastModified;
        final List<File> imageFiles;
        final List<File> pdfFiles;
        /** .zip / .cbz 压缩包漫画（同时也计入 otherFileCount，避免「图片+zip」子目录被误判成单本漫画卡） */
        final List<File> zipFiles;
        /** EPUB / MOBI / AZW3 / AZW（单独计，避免被当成「图片+其它」混合而误判） */
        final List<File> ebookFiles;
        /** TXT 文件（仅电子书浏览模式用；与漫画模式的文件分类互不干扰） */
        final List<File> txtFiles;
        final List<File> subDirs;
        /** 其它扩展名文件数（用来判「图片 + 其它混合」） */
        final int otherFileCount;
        /** 直接子项总数（含图片 / PDF / 子目录，已排除隐藏与系统文件） */
        final int directItemCount;
        /** 直接文件大小之和（缺「所有文件访问」权限时可能是假 0，仅用于排序与展示） */
        final long sizeSum;
        final boolean readFailed;

        Probe(long lastModified, List<File> imageFiles, List<File> pdfFiles, List<File> zipFiles,
              List<File> ebookFiles, List<File> txtFiles, List<File> subDirs, int otherFileCount,
              int directItemCount, long sizeSum, boolean readFailed) {
            this.lastModified = lastModified;
            this.imageFiles = imageFiles;
            this.pdfFiles = pdfFiles;
            this.zipFiles = zipFiles;
            this.ebookFiles = ebookFiles;
            this.txtFiles = txtFiles;
            this.subDirs = subDirs;
            this.otherFileCount = otherFileCount;
            this.directItemCount = directItemCount;
            this.sizeSum = sizeSum;
            this.readFailed = readFailed;
        }

        int imageCount() {
            return imageFiles.size();
        }

        int pdfCount() {
            return pdfFiles.size();
        }

        int zipCount() {
            return zipFiles.size();
        }

        int ebookCount() {
            return ebookFiles.size();
        }

        int txtCount() {
            return txtFiles.size();
        }

        int subDirCount() {
            return subDirs.size();
        }

        String firstImagePath() {
            return imageFiles.isEmpty() ? null : FileUtils.pathKey(imageFiles.get(0));
        }
    }

    /** 目录「直接子项」的分类快照（后台算一次、按 path#lastModified 缓存） */
    private static final class DirContent {
        final long lastModified;
        /** 可显示的条目（文件夹 / 图片目录漫画 / 直接 PDF），已排除隐藏文件与空目录 */
        final List<ChildInfo> children;
        final int imageCount;
        final String firstImagePath;
        final int subDirCount;
        final int pdfCount;
        final List<File> txtFiles;
        final int otherFileCount;
        final int directItemCount;
        final long sizeSum;
        final boolean readFailed;

        DirContent(Probe p, List<ChildInfo> children) {
            this.lastModified = p.lastModified;
            this.children = children;
            this.imageCount = p.imageCount();
            this.firstImagePath = p.firstImagePath();
            this.subDirCount = p.subDirCount();
            this.pdfCount = p.pdfCount();
            this.txtFiles = p.txtFiles;
            this.otherFileCount = p.otherFileCount;
            this.directItemCount = p.directItemCount;
            this.sizeSum = p.sizeSum;
            this.readFailed = p.readFailed;
        }
    }

    /** 一个可显示子项的定型信息 */
    private static final class ChildInfo {
        final String name;
        final String path;
        final int type;
        final boolean pdf;
        final boolean epub;
        final boolean mobi;
        final boolean txt;
        final boolean zip;
        final long lastModified;
        final long size;
        final int itemCount;
        final String coverPath;

        ChildInfo(String name, String path, int type, boolean pdf, boolean epub, boolean mobi,
                  boolean txt, boolean zip, long lastModified, long size, int itemCount,
                  String coverPath) {
            this.name = name;
            this.path = path;
            this.type = type;
            this.pdf = pdf;
            this.epub = epub;
            this.mobi = mobi;
            this.txt = txt;
            this.zip = zip;
            this.lastModified = lastModified;
            this.size = size;
            this.itemCount = itemCount;
            this.coverPath = coverPath;
        }
    }

    private final Context appContext;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** 代际：切目录 / 退出浏览模式即自增，让在途结果作废 */
    private final AtomicInteger generation = new AtomicInteger(0);
    /** 目录快照缓存：key = path#lastModified */
    private final Map<String, DirContent> cache = new ConcurrentHashMap<>();
    /** 文件夹封面结果缓存：key = path#lastModified#max */
    private final Map<String, List<String>> coverCache = new ConcurrentHashMap<>();
    /** 在途的封面请求（同一代、同一目录、同一张数只跑一次；跨代不合并，免得旧代把新代挡掉） */
    private final Set<String> coversInFlight = Collections.synchronizedSet(new HashSet<String>());

    public BrowseScanner() {
        this(null);
    }

    /** 传入 Application Context 以支持压缩包首图封面懒加载（不持有 Activity 引用） */
    public BrowseScanner(Context context) {
        this.appContext = (context != null) ? context.getApplicationContext() : null;
    }

    // ==================== 目录扫描 ====================

    /**
     * 扫一层目录。回调一定在主线程；结果过期（又切过目录）则直接丢弃。
     *
     * @param dir      要扫的目录
     * @param sortMode {@link #SORT_TIME} / {@link #SORT_NAME} / {@link #SORT_SIZE}
     * @param sortAsc  是否正序（即「默认方向」：时间新→旧 / 大小大→小 / 名称升序）
     */
    public void scan(final File dir, final int sortMode, final boolean sortAsc, final Callback cb) {
        scan(dir, sortMode, sortAsc, MODE_COMIC, cb);
    }

    /**
     * 扫一层目录（可指定漫画 / 电子书模式）。回调一定在主线程；结果过期（又切过目录）则直接丢弃。
     */
    public void scan(final File dir, final int sortMode, final boolean sortAsc,
                     final int mode, final Callback cb) {
        if (cb == null) return;
        final int safeMode = (mode == MODE_EBOOK) ? MODE_EBOOK : MODE_COMIC;
        final int token = generation.incrementAndGet();
        if (dir == null) {
            mainHandler.post(() -> cb.onResult(new BrowseResult(null, new ArrayList<>(),
                    0, 0, false, true)));
            return;
        }
        executor.execute(() -> {
            BrowseResult result;
            try {
                result = build(dir, sortMode, sortAsc, safeMode);
            } catch (Exception e) {
                // 后台线程里的异常会被线程池静默吞掉（用户只看到「点了没反应」），必须自己兜住
                Log.e(TAG, "扫描目录失败", e);
                result = new BrowseResult(dir, new ArrayList<>(), 0, 0,
                        dir.getParentFile() != null, true);
            }
            final BrowseResult safe = result;
            mainHandler.post(() -> {
                if (token != generation.get()) return; // 已切目录 / 已退出：旧结果作废
                cb.onResult(safe);
            });
        });
    }

    /** 作废在途的扫描与封面结果（切目录自带新 token，不需要调；退出浏览模式时调一次） */
    public void cancelPending() {
        generation.incrementAndGet();
    }

    /** Activity 销毁时调用 */
    public void shutdown() {
        generation.incrementAndGet();
        cache.clear();
        coverCache.clear();
        coversInFlight.clear();
        executor.shutdownNow();
    }

    private BrowseResult build(File dir, int sortMode, boolean sortAsc, int mode) {
        DirContent content = contentOf(dir, mode);
        if (content == null || content.readFailed) {
            return new BrowseResult(dir, new ArrayList<>(), 0, 0,
                    dir.getParentFile() != null, true);
        }
        List<BrowseEntry> entries = new ArrayList<>();
        int folderCount = 0;
        int comicCount = 0;

        // 1) 本目录漫画：仅漫画模式、当前目录直接含图片时插入，恒排最前
        if (mode == MODE_COMIC && content.imageCount > 0) {
            BrowseEntry current = new BrowseEntry("本目录漫画", FileUtils.pathKey(dir),
                    BrowseEntry.TYPE_CURRENT_DIR_COMIC);
            current.setLastModified(content.lastModified);
            current.setItemCount(content.imageCount);
            current.setSize(content.sizeSum);
            List<String> covers = new ArrayList<>(1);
            if (content.firstImagePath != null) covers.add(content.firstImagePath);
            current.setCoverPaths(covers);
            entries.add(current);
            comicCount++;
        }

        // 2) 子项（文件夹 / 图片目录漫画 / 直接 PDF）
        for (ChildInfo child : content.children) {
            BrowseEntry entry = new BrowseEntry(child.name, child.path, child.type);
            entry.setPdf(child.pdf);
            entry.setEpub(child.epub);
            entry.setMobi(child.mobi);
            entry.setTxt(child.txt);
            entry.setZip(child.zip);
            entry.setLastModified(child.lastModified);
            entry.setSize(child.size);
            entry.setItemCount(child.itemCount);
            if (child.coverPath != null) {
                List<String> covers = new ArrayList<>(1);
                covers.add(child.coverPath);
                entry.setCoverPaths(covers);
            }
            entries.add(entry);
            if (child.type == BrowseEntry.TYPE_FOLDER) folderCount++;
            else comicCount++;
        }

        sortEntries(entries, sortMode, sortAsc);
        return new BrowseResult(dir, entries, folderCount, comicCount,
                dir.getParentFile() != null, false);
    }

    /**
     * 排序：<b>「本目录漫画」恒最前，文件夹永远在漫画前</b>；组内按所选方式（再按 {@code sortAsc}
     * 决定是否取反），同键时按名称自然序，保证多次扫描顺序一致。
     * ★按大小时：文件夹比「里面项目数」，文件才比实际字节数（与文件浏览器同口径）。
     */
    private static void sortEntries(List<BrowseEntry> entries, int sortMode, final boolean sortAsc) {
        final int mode = (sortMode == SORT_TIME || sortMode == SORT_SIZE) ? sortMode : SORT_NAME;
        Collections.sort(entries, (a, b) -> {
            // 「本目录漫画」恒最前（浏览模式特有，地位相当于文件浏览器的「返回上一级」）
            if (a.getType() == BrowseEntry.TYPE_CURRENT_DIR_COMIC) return -1;
            if (b.getType() == BrowseEntry.TYPE_CURRENT_DIR_COMIC) return 1;
            int rankA = rankOf(a.getType());
            int rankB = rankOf(b.getType());
            if (rankA != rankB) return Integer.compare(rankA, rankB);
            int cmp = baseCompare(a, b, mode);
            if (!sortAsc) cmp = -cmp;
            if (cmp != 0) return cmp;
            return FileUtils.compareNameNatural(a.getName(), b.getName());
        });
    }

    /** 分组优先级：本目录漫画 0 &lt; 文件夹 1 &lt; 漫画 2 */
    private static int rankOf(int type) {
        if (type == BrowseEntry.TYPE_CURRENT_DIR_COMIC) return 0;
        return (type == BrowseEntry.TYPE_FOLDER) ? 1 : 2;
    }

    /** 「正序」方向的比较：时间新→旧 / 大小（文件夹项目数、文件字节数）大→小 / 名称自然升序 */
    private static int baseCompare(BrowseEntry a, BrowseEntry b, int mode) {
        switch (mode) {
            case SORT_TIME:
                return Long.compare(b.getLastModified(), a.getLastModified());
            case SORT_SIZE:
                // ★文件夹按「里面项目数」；图片目录漫画 / PDF / EPUB / MOBI 按实际字节数
                if (a.getType() == BrowseEntry.TYPE_FOLDER && b.getType() == BrowseEntry.TYPE_FOLDER) {
                    return Long.compare(b.getItemCount(), a.getItemCount());
                }
                return Long.compare(b.getSize(), a.getSize());
            case SORT_NAME:
            default:
                return FileUtils.compareNameNatural(a.getName(), b.getName());
        }
    }

    // ==================== 目录快照（含缓存） ====================

    private DirContent contentOf(File dir, int mode) {
        if (dir == null) return null;
        // ★key 必须含模式：同一目录在漫画模式只算「图片+其它」、电子书模式却要列出 TXT，
        //   共用 key 会让先扫的模式把快照占住，另一侧看到空目录。
        String key = FileUtils.pathKey(dir) + "#" + dir.lastModified() + "#" + mode;
        DirContent cached = cache.get(key);
        if (cached != null) return cached;
        DirContent content;
        try {
            content = loadDeep(dir, mode);
        } catch (Exception e) {
            Log.e(TAG, "读取目录内容失败", e);
            content = null;
        }
        // 读取失败的结果不缓存：用户去授权后再回来，必须能重新读到
        if (content != null && !content.readFailed) {
            if (cache.size() >= CACHE_LIMIT) cache.clear();
            cache.put(key, content);
        }
        return content;
    }

    /**
     * 列一层目录并把每个子项定型成文件夹 / 图片漫画 / PDF。
     * <p>对每个子目录只做一次 {@link #probe}（统计），<b>不再往里递归</b>。</p>
     */
    private DirContent loadDeep(File dir, int mode) {
        Probe p = probe(dir, mode);
        if (p.readFailed) {
            return new DirContent(p, new ArrayList<>());
        }
        if (mode == MODE_EBOOK) {
            return loadDeepEbook(p);
        }
        List<ChildInfo> children = new ArrayList<>();
        for (File sub : p.subDirs) {
            Probe sp = probe(sub, MODE_COMIC);
            if (sp.readFailed) {
                // 读不到的子目录直接跳过，不影响同层其它条目（绝不让整层清空）
                continue;
            }
            boolean hasSubDir = sp.subDirCount() > 0;
            boolean hasPdf = sp.pdfCount() > 0;
            boolean hasEbook = sp.ebookCount() > 0;
            boolean mixed = sp.imageCount() > 0 && sp.otherFileCount > 0;
            int type;
            int itemCount;
            String coverPath;
            if (hasSubDir || hasPdf || hasEbook || mixed) {
                // 有子目录 / 有 PDF / 有电子书 / 图片与其它文件混合 → 只能当文件夹（点进去再看）
                type = BrowseEntry.TYPE_FOLDER;
                itemCount = sp.directItemCount;
                coverPath = null; // 文件夹封面懒加载，扫描阶段不算
            } else if (sp.imageCount() > 0) {
                // 只有图片 → 整目录就是一本图片漫画
                type = BrowseEntry.TYPE_COMIC;
                itemCount = sp.imageCount();
                coverPath = sp.firstImagePath();
            } else {
                // 空目录 / 只含其它扩展名 → 不显示
                continue;
            }
            children.add(new ChildInfo(sub.getName(), FileUtils.pathKey(sub), type, false,
                    false, false, false, false, sub.lastModified(), sp.sizeSum, itemCount,
                    coverPath));
        }
        for (File pdf : p.pdfFiles) {
            children.add(new ChildInfo(pdf.getName(), FileUtils.pathKey(pdf),
                    BrowseEntry.TYPE_COMIC, true, false, false, false, false,
                    pdf.lastModified(), pdf.length(), 0, null));
        }
        // 当前目录直接的 .zip / .cbz：像 PDF 一样是一张漫画卡，封面延迟异步取包内首图，
        // 绝不在扫描阶段解压整包
        for (File zip : p.zipFiles) {
            children.add(new ChildInfo(zip.getName(), FileUtils.pathKey(zip),
                    BrowseEntry.TYPE_COMIC, false, false, false, false, true,
                    zip.lastModified(), zip.length(), 0, null));
        }
        // 电子书直接列在当前目录里：EPUB / MOBI 各自带标记，Adapter 按类型给图标，
        // 点击走 EbookReaderActivity（不能塞给漫画阅读器）
        for (File ebook : p.ebookFiles) {
            boolean epub = FileUtils.isEpubFile(ebook.getName());
            children.add(new ChildInfo(ebook.getName(), FileUtils.pathKey(ebook),
                    BrowseEntry.TYPE_COMIC, false, epub, !epub, false, false,
                    ebook.lastModified(), ebook.length(), 0, null));
        }
        return new DirContent(p, children);
    }

    /**
     * 电子书模式的子项定型：含 TXT 的子目录 → 文件夹卡（封面懒加载会自然落空，显示默认文件夹图标）；
     * 直接 TXT 文件 → 漫画卡位（{@code txt=true}，Adapter 给 ic_file）。空目录 / 无 TXT 目录不显示。
     */
    private DirContent loadDeepEbook(Probe p) {
        List<ChildInfo> children = new ArrayList<>();
        for (File sub : p.subDirs) {
            Probe sp = probe(sub, MODE_EBOOK);
            if (sp.readFailed) continue;
            // 只往下探一层：子目录里有 TXT 或有更深的目录就当文件夹，让用户能继续往里走
            if (sp.txtCount() == 0 && sp.subDirCount() == 0) continue;
            children.add(new ChildInfo(sub.getName(), FileUtils.pathKey(sub),
                    BrowseEntry.TYPE_FOLDER, false, false, false, false, false,
                    sub.lastModified(), sp.sizeSum, sp.txtCount(), null));
        }
        for (File txt : p.txtFiles) {
            children.add(new ChildInfo(txt.getName(), FileUtils.pathKey(txt),
                    BrowseEntry.TYPE_COMIC, false, false, false, true, false,
                    txt.lastModified(), txt.length(), 0, null));
        }
        return new DirContent(p, children);
    }

    /** 只统计一层：图片 / PDF / TXT / 子目录各多少个、直接项总数、文件大小之和。不递归、不构造子项。 */
    private Probe probe(File dir, int mode) {
        File[] files;
        try {
            files = dir.listFiles();
        } catch (Exception e) {
            Log.e(TAG, "列出目录内容失败", e);
            files = null;
        }
        if (files == null) {
            return new Probe(dir.lastModified(), new ArrayList<File>(), new ArrayList<File>(),
                    new ArrayList<File>(), new ArrayList<File>(), new ArrayList<File>(),
                    new ArrayList<File>(), 0, 0, 0L, true);
        }
        List<File> imageFiles = new ArrayList<>();
        List<File> pdfFiles = new ArrayList<>();
        List<File> zipFiles = new ArrayList<>();
        List<File> ebookFiles = new ArrayList<>();
        List<File> txtFiles = new ArrayList<>();
        List<File> subDirs = new ArrayList<>();
        int otherFileCount = 0;
        int directItemCount = 0;
        long sizeSum = 0L;
        for (File f : files) {
            if (f == null) continue;
            String name = f.getName();
            if (FileUtils.isSystemOrHiddenFile(name)) continue;
            directItemCount++;
            if (f.isDirectory()) {
                subDirs.add(f);
                continue;
            }
            sizeSum += f.length();
            if (mode == MODE_EBOOK) {
                if (FileUtils.isTxtFile(name)) txtFiles.add(f);
                else otherFileCount++;
            } else if (FileUtils.isImageFile(name)) {
                imageFiles.add(f);
            } else if (FileUtils.isPdfFile(name)) {
                pdfFiles.add(f);
            } else if (ZipComicExtractor.isZipComicFile(name)) {
                // 计入 otherFileCount：子目录里「图片 + zip」混合时按 mixed 落入文件夹卡，
                // 不让它被误判成只有图片的单本漫画
                zipFiles.add(f);
                otherFileCount++;
            } else if (FileUtils.isEbookFile(name)) {
                ebookFiles.add(f);
            } else {
                otherFileCount++;
            }
        }
        imageFiles.sort(BY_NAME);
        pdfFiles.sort(BY_NAME);
        zipFiles.sort(BY_NAME);
        ebookFiles.sort(BY_NAME);
        txtFiles.sort(BY_NAME);
        subDirs.sort(BY_NAME);
        return new Probe(dir.lastModified(), imageFiles, pdfFiles, zipFiles, ebookFiles,
                txtFiles, subDirs, otherFileCount, directItemCount, sizeSum, false);
    }

    // ==================== 文件夹封面（懒加载） ====================

    /**
     * 请求文件夹卡的 2×2 封面：<b>先看本目录直接图片，再补子目录首图（最多 8 个子目录）</b>。
     * <p>绑定期间绝不能做 IO，所以这条链路是：绑定发现没封面 → 调这里 → 后台算 → 回主线程
     * → 宿主只刷新那一条（{@code notifyItemChanged}）。结果按 path#lastModified 缓存，
     * 同一代内相同请求在途去重。</p>
     */
    public void requestFolderCovers(final BrowseEntry entry, final int max, final CoverCallback cb) {
        if (entry == null || cb == null) return;
        final int limit = Math.max(1, Math.min(max, FOLDER_COVER_MAX));
        final File dir = new File(entry.getPath());
        // ★本方法在主线程被调用（列表绑定期间），绝不能在这里 stat：
        //   mtime 用扫描阶段已经算好、存在 entry 上的 lastModified；
        //   new File(path) 与 pathKey 都只是字符串运算，不触碰磁盘。
        final String cacheKey = FileUtils.pathKey(dir) + "#" + entry.getLastModified() + "#" + limit;
        List<String> cached = coverCache.get(cacheKey);
        if (cached != null && !cached.isEmpty()) {
            final List<String> hit = cached;
            mainHandler.post(() -> cb.onCoversReady(entry, hit));
            return;
        }
        final int token = generation.get();
        // ★去重键带代际：跨代的旧请求不能把新代挡在门外（否则返回上一步再回来，封面永远不加载）
        final String flightKey = cacheKey + "#" + token;
        if (!coversInFlight.add(flightKey)) return;
        executor.execute(() -> {
            List<String> covers;
            try {
                covers = collectCovers(dir, limit);
            } catch (Exception e) {
                Log.e(TAG, "加载文件夹封面失败", e);
                covers = new ArrayList<>();
            }
            final List<String> result = covers;
            coversInFlight.remove(flightKey);
            if (!result.isEmpty()) {
                if (coverCache.size() >= CACHE_LIMIT) coverCache.clear();
                coverCache.put(cacheKey, result);
            }
            mainHandler.post(() -> {
                if (token != generation.get()) return; // 已切目录 / 已退出
                cb.onCoversReady(entry, result);
            });
        });
    }

    /**
     * 异步补 zip / cbz 漫画卡的首图封面：绑定期间绝不碰磁盘，后台只打开 ZipFile 取首张图片
     * （不整包解压），结果回主线程后由宿主精确 {@code notifyItemChanged} 刷新这一条。
     * 沿用 {@link #requestFolderCovers} 的 coverCache / coversInFlight / 代际 token 模式。
     */
    public void requestZipCover(final BrowseEntry entry, final CoverCallback cb) {
        if (entry == null || cb == null || !entry.isZip() || appContext == null) return;
        final File zip = new File(entry.getPath());
        // ★只在主线程做字符串运算：mtime 用扫描阶段已经算好存在 entry 上的值
        final String cacheKey = FileUtils.pathKey(zip) + "#" + entry.getLastModified();
        List<String> cached = coverCache.get(cacheKey);
        if (cached != null && !cached.isEmpty()) {
            final List<String> hit = cached;
            mainHandler.post(() -> cb.onCoversReady(entry, hit));
            return;
        }
        final int token = generation.get();
        final String flightKey = "zip#" + cacheKey + "#" + token;
        if (!coversInFlight.add(flightKey)) return;
        executor.execute(() -> {
            List<String> covers = new ArrayList<>();
            try {
                String cover = ZipComicExtractor.extractFirstCover(appContext,
                        FileUtils.pathKey(zip));
                if (cover != null) covers.add(cover);
            } catch (Exception e) {
                Log.e(TAG, "加载压缩包封面失败", e);
            }
            final List<String> result = covers;
            coversInFlight.remove(flightKey);
            if (!result.isEmpty()) {
                if (coverCache.size() >= CACHE_LIMIT) coverCache.clear();
                coverCache.put(cacheKey, result);
            }
            mainHandler.post(() -> {
                if (token != generation.get()) return; // 已切目录 / 已退出
                cb.onCoversReady(entry, result);
            });
        });
    }

    /**
     * 本目录图片（按名称自然序）打底，不足再补子目录首图 ——
     * 最多看 {@link #FOLDER_COVER_SUBDIRS} 个子目录。
     */
    private List<String> collectCovers(File dir, int limit) {
        List<String> covers = new ArrayList<>();
        File[] children;
        try {
            children = dir.listFiles();
        } catch (Exception e) {
            Log.e(TAG, "列出封面候选失败", e);
            children = null;
        }
        if (children == null) return covers;

        List<File> images = new ArrayList<>();
        List<File> subDirs = new ArrayList<>();
        for (File c : children) {
            if (c == null) continue;
            String name = c.getName();
            if (FileUtils.isSystemOrHiddenFile(name)) continue;
            if (c.isDirectory()) {
                subDirs.add(c);
            } else if (FileUtils.isImageFile(name)) {
                images.add(c);
            }
        }
        images.sort(BY_NAME);
        subDirs.sort(BY_NAME);

        for (File img : images) {
            if (covers.size() >= limit) break;
            covers.add(FileUtils.pathKey(img));
        }
        int scannedDirs = 0;
        for (File sub : subDirs) {
            if (covers.size() >= limit || scannedDirs >= FOLDER_COVER_SUBDIRS) break;
            scannedDirs++;
            String first = firstImage(sub);
            if (first != null) covers.add(first);
        }
        return covers;
    }

    /** 子目录里自然序第一张图片；没有返回 null。 */
    private String firstImage(File dir) {
        File[] files;
        try {
            files = dir.listFiles();
        } catch (Exception e) {
            Log.e(TAG, "列出子目录图片失败", e);
            files = null;
        }
        if (files == null) return null;
        File best = null;
        for (File f : files) {
            if (f == null || f.isDirectory()) continue;
            if (!FileUtils.isImageFile(f.getName())) continue;
            if (best == null || FileUtils.compareNameNatural(f.getName(), best.getName()) < 0) {
                best = f;
            }
        }
        return (best == null) ? null : FileUtils.pathKey(best);
    }
}
