package com.comicreader.utils;

import android.content.Context;

import com.comicreader.models.ebook.EbookGroup;
import com.comicreader.models.ebook.EbookShelf;
import com.comicreader.models.ebook.TxtBook;
import com.comicreader.utils.ebook.TxtLibraryManager;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 电子书书架 / 电子书数据 的导入导出（与 ComicDataBackup 完全平行，但作用于电子书库）。
 *
 * 文本格式（UTF-8）：头部标记 TYPE=电子书，随后以 [SHELF] / [GROUP] / [BOOK] 分段，每段内 key=value。
 * - 书架记录 name / favorite 以及其包含电子书的路径列表（book=...）
 * - 电子书记录 path / title / author / encoding / addedTime / lastOpenTime /
 *   lastCharOffset / totalChars / chapterCount / shelfId / ext / favorite
 * - 分组记录 g_name / g_favorite / g_createdAt / g_manualSortTime / g_shelf 以及组内书籍路径（g_book=...）
 * 导入时按「书架名」「电子书路径」判断是否存在：已存在则跳过，不新建、不覆盖。
 *
 * ★电子书与漫画同口径：{@code path} 就是**用户磁盘上的原文件路径**，备份隔多久导回来文件还在
 * ⇒ 导入即可打开。文件查不到（被删 / 挪走 / 换设备后本机没有）时就跳过、计入「未能恢复」，
 * **绝不落一条打不开的记录**。
 * ★不再有「应用私有副本」这套：导入不复制副本（见 {@code EbookLibraryFragment}），
 * 备份里因此也没有 {@code sourcePath} 字段。
 * 导入前由 isBackupFor 校验类别，类别不符（如选了漫画备份）直接拒绝。
 *
 * ★与漫画侧同构的两条约定：
 * ① 分组段的键全部加 {@code g_} 前缀、段标记用 [GROUP] 且排在 [BOOK] 之前 ——
 *    旧版 App 只认 [SHELF]/[BOOK]，遇到 [GROUP] 会跳过该行（无 =），随后的 g_xxx 键在
 *    SHELF/BOOK 分支里也没有同名 key，于是被整体忽略，不会把分组名写进书名。
 * ② 分组用**书架名**（g_shelf，空 = 未分类）而不是 shelfId：shelfId 是本机生成的
 *    （"s_"+时间戳+随机数），换设备后完全对不上，只有名字能对上。
 *    电子书本身没有 id、成员身份就是路径，所以组内成员直接存路径。
 */
public class EbookDataBackup {

    private static final String MAGIC = "# ComicReader Data Backup";
    private static final String VERSION = "VERSION=2";
    /** 导出类别标记：写入文件头部，导入时据此校验格式。 */
    public static final String CATEGORY = "电子书";

    public static class ExportResult {
        public int shelfCount;
        public int bookCount;
        public int groupCount;
        public File file;
        public String error;
    }

    public static class ImportResult {
        public int newShelves;
        public int newBooks;
        public int newGroups;
        public int skippedBooks;
        /** 备份里记的原文件在本机找不到、没能恢复的本数（不落库，避免留下打不开的记录） */
        public int missingBooks;
        public String error;
    }

    /**
     * 进度回调（可选）：{@code done} / {@code total} 均为「条目数」，只在导出 / 导入过程中被调用，
     * 供宿主在底部胶囊上显示「正在导出中… 3/128」。
     * <p>★回调在**后台线程**被调用：实现里只许做轻量动作（宿主自己 post 回主线程再碰 View）。</p>
     */
    public interface ProgressListener {
        void onProgress(int done, int total);
    }

    // ===================== 导出 =====================

    public static ExportResult exportData(Context ctx, TxtLibraryManager lib, File outFile) {
        return exportData(ctx, lib, outFile, null);
    }

    /** 导出（带进度回调，{@code listener} 可为 null）；进度按电子书条目数推进。 */
    public static ExportResult exportData(Context ctx, TxtLibraryManager lib, File outFile,
                                          ProgressListener listener) {
        ExportResult r = new ExportResult();
        try {
            List<EbookShelf> shelves = lib.getShelves();
            List<TxtBook> books = lib.getAll();

            StringBuilder sb = new StringBuilder();
            sb.append(MAGIC).append('\n').append(VERSION).append('\n')
                    .append("TYPE=").append(CATEGORY).append("\n\n");

            // 书架：name + favorite + 成员电子书路径
            for (EbookShelf shelf : shelves) {
                sb.append("[SHELF]\n");
                sb.append("name=").append(escape(shelf.getName())).append('\n');
                sb.append("favorite=").append(shelf.isFavorite()).append('\n');
                for (TxtBook b : books) {
                    if (shelf.getId().equals(b.getShelfId())) {
                        sb.append("book=").append(escape(b.getPath())).append('\n');
                    }
                }
                sb.append('\n');
            }

            // 分组：name + favorite + 排序键 + 所属书架名 + 组内书籍路径（放在 [BOOK] 之前）
            Map<String, String> shelfIdToName = new HashMap<>();
            for (EbookShelf s : shelves) {
                if (s.getId() != null) shelfIdToName.put(s.getId(), s.getName());
            }
            for (EbookGroup g : lib.getGroups()) {
                if (g == null || g.getName() == null || g.getName().isEmpty()) continue;
                sb.append("[GROUP]\n");
                sb.append("g_name=").append(escape(g.getName())).append('\n');
                sb.append("g_favorite=").append(g.isFavorite()).append('\n');
                sb.append("g_createdAt=").append(g.getCreatedAt()).append('\n');
                sb.append("g_manualSortTime=").append(g.getManualSortTime()).append('\n');
                // shelfId 为空串 = 未分类；找不到对应书架名时也按未分类处理
                String shelfName = shelfIdToName.get(g.getShelfId());
                sb.append("g_shelf=").append(escape(shelfName == null ? "" : shelfName)).append('\n');
                for (String p : g.getBookPaths()) {
                    sb.append("g_book=").append(escape(p)).append('\n');
                }
                sb.append('\n');
                r.groupCount++;
            }

            // 电子书：全量字段
            final int progressTotal = books.size();
            int progressDone = 0;
            for (TxtBook b : books) {
                if (listener != null) listener.onProgress(++progressDone, progressTotal);
                sb.append("[BOOK]\n");
                sb.append("path=").append(escape(b.getPath())).append('\n');
                sb.append("title=").append(escape(b.getTitle())).append('\n');
                sb.append("author=").append(escape(b.getAuthor())).append('\n');
                sb.append("encoding=").append(escape(b.getEncoding())).append('\n');
                sb.append("addedTime=").append(b.getAddedTime()).append('\n');
                sb.append("lastOpenTime=").append(b.getLastOpenTime()).append('\n');
                sb.append("lastCharOffset=").append(b.getLastCharOffset()).append('\n');
                sb.append("totalChars=").append(b.getTotalChars()).append('\n');
                sb.append("chapterCount=").append(b.getChapterCount()).append('\n');
                sb.append("shelfId=").append(escape(b.getShelfId())).append('\n');
                sb.append("ext=").append(escape(b.getExt())).append('\n');
                sb.append("favorite=").append(b.isFavorite()).append('\n');
                sb.append('\n');
                r.bookCount++;
            }

            r.shelfCount = shelves.size();
            File parent = outFile.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(outFile), StandardCharsets.UTF_8))) {
                w.write(sb.toString());
            }
            r.file = outFile;
        } catch (Exception e) {
            r.error = e.getMessage();
        }
        return r;
    }

    // ===================== 导入 =====================

    public static ImportResult importData(Context ctx, TxtLibraryManager lib, File inFile) {
        return importData(ctx, lib, inFile, null);
    }

    /** 导入（带进度回调，{@code listener} 可为 null）；进度按备份文件里的电子书条目数推进。 */
    public static ImportResult importData(Context ctx, TxtLibraryManager lib, File inFile,
                                          ProgressListener listener) {
        ImportResult r = new ImportResult();
        try {
            List<ShelfEntry> shelfEntries = new ArrayList<>();
            List<BookEntry> bookEntries = new ArrayList<>();
            List<GroupEntry> groupEntries = new ArrayList<>();
            parse(inFile, shelfEntries, bookEntries, groupEntries);

            List<EbookShelf> allShelves = lib.getShelves();
            Map<String, EbookShelf> byName = new HashMap<>();
            for (EbookShelf s : allShelves) byName.put(s.getName(), s);

            // 书架：按「名称」判定已存在则复用（不新建、不覆盖），否则新建
            Map<String, EbookShelf> shelfNameToShelf = new HashMap<>();
            for (ShelfEntry se : shelfEntries) {
                if (se.name == null || se.name.isEmpty()) continue;
                EbookShelf existing = byName.get(se.name);
                EbookShelf s;
                if (existing != null) {
                    s = existing;
                } else {
                    s = lib.addShelf(se.name);
                    if (s != null && se.favorite) lib.setShelfFavorite(s.getId(), true);
                    byName.put(se.name, s);
                    r.newShelves++;
                }
                shelfNameToShelf.put(se.name, s);
            }

            // 路径 -> 所属书架名（用于给电子书指派书架）
            Map<String, String> pathToShelfName = new HashMap<>();
            for (ShelfEntry se : shelfEntries) {
                for (String p : se.bookPaths) {
                    if (!pathToShelfName.containsKey(p)) pathToShelfName.put(p, se.name);
                }
            }

            Set<String> existingPaths = new HashSet<>();
            for (TxtBook b : lib.getAll()) existingPaths.add(b.getPath());

            final int progressTotal = bookEntries.size();
            int progressDone = 0;
            for (BookEntry be : bookEntries) {
                if (listener != null) listener.onProgress(++progressDone, progressTotal);
                if (be.path == null || be.path.isEmpty()) continue;
                // ★与漫画同口径：备份里记的就是**用户磁盘上的原文件路径**，照路径落库即可。
                //   文件查不到（被删 / 挪走 / 换设备后本机没有）→ 跳过并计入 missingBooks，
                //   绝不落一条打不开的记录。
                //   ★但缺「所有文件访问」权限时 isFile() 会假返回 false（查不到 ≠ 不存在），
                //   这时不能据此判定，否则整个书库都会被误判成「原始文件找不到」。
                if (!new File(be.path).isFile() && FileUtils.hasFullFileAccess(ctx)) {
                    r.missingBooks++;
                    continue;
                }
                if (existingPaths.contains(be.path)) {
                    r.skippedBooks++; // 电子书已存在：忽略
                    continue;
                }
                TxtBook b = new TxtBook(be.path);
                if (be.title != null && !be.title.isEmpty()) b.setTitle(be.title);
                if (be.author != null) b.setAuthor(be.author);
                if (be.encoding != null) b.setEncoding(be.encoding);
                b.setAddedTime(be.addedTime);
                b.setLastOpenTime(be.lastOpenTime);
                b.setLastCharOffset(be.lastCharOffset);
                b.setTotalChars(be.totalChars);
                b.setChapterCount(be.chapterCount);
                if (be.ext != null && !be.ext.isEmpty()) b.setExt(be.ext);
                b.setFavorite(be.favorite);

                String shelfName = pathToShelfName.get(be.path);
                EbookShelf target = shelfName != null ? shelfNameToShelf.get(shelfName) : null;
                b.setShelfId(target != null ? target.getId() : "");

                lib.add(b);
                existingPaths.add(be.path);
                r.newBooks++;
            }

            // 分组：必须在电子书导入之后做 —— 只有本机确实登记了这本书才把它加进分组
            importGroups(lib, groupEntries, existingPaths, r);
        } catch (Exception e) {
            r.error = e.getMessage();
        }
        return r;
    }

    /**
     * 导入分组：按「书架名 + 分组名」判重，已存在则整体跳过（与书架/电子书的「不覆盖」口径一致）。
     *
     * <p>电子书没有 id、成员身份就是路径，所以组内成员无需像漫画那样换算 id，直接按路径取；
     * 但仍要过滤掉本机没有的路径，否则分组里会挂着打不开的书。</p>
     */
    private static void importGroups(TxtLibraryManager lib, List<GroupEntry> groupEntries,
                                     Set<String> existingPaths,
                                     ImportResult r) {
        if (groupEntries == null || groupEntries.isEmpty()) return;
        List<EbookGroup> allGroups = lib.getGroups();
        Map<String, EbookShelf> shelfByName = new HashMap<>();
        Map<String, String> shelfIdToName = new HashMap<>();
        for (EbookShelf s : lib.getShelves()) {
            if (s.getName() != null) shelfByName.put(s.getName(), s);
            if (s.getId() != null) shelfIdToName.put(s.getId(), s.getName());
        }
        // 判重键：书架名 + 分组名（书架名为空 = 未分类）
        Set<String> existingKeys = new HashSet<>();
        for (EbookGroup g : allGroups) {
            existingKeys.add(shelfIdToName.get(g.getShelfId()) + "" + g.getName());
        }

        for (GroupEntry ge : groupEntries) {
            if (ge.name == null || ge.name.isEmpty()) continue;
            EbookShelf target = (ge.shelfName == null || ge.shelfName.isEmpty())
                    ? null : shelfByName.get(ge.shelfName);
            String shelfId = target != null ? target.getId() : "";
            String key = ((ge.shelfName == null) ? "" : ge.shelfName) + "" + ge.name;
            if (existingKeys.contains(key)) continue;

            List<String> paths = new ArrayList<>();
            for (String p : ge.bookPaths) {
                if (p == null || p.isEmpty()) continue;
                if (!existingPaths.contains(p)) continue; // 本机没有这本书：不进分组
                if (!paths.contains(p)) paths.add(p);
            }
            // 备份里本来有成员、却一本都没还原出来（原始文件都找不到了）：不建空分组，
            // 否则书架上会多一个点不开的空分组（与 deleteBooks 里「空分组自动删掉」同一口径）
            if (!ge.bookPaths.isEmpty() && paths.isEmpty()) continue;
            EbookGroup g = new EbookGroup(ge.name, shelfId);
            g.setBookPaths(paths);
            g.setFavorite(ge.favorite);
            g.setManualSortTime(ge.manualSortTime);
            if (ge.createdAt > 0) {
                g = new EbookGroup(g.getId(), g.getName(), g.getShelfId(),
                        g.getBookPaths(), ge.createdAt, g.isFavorite());
                g.setManualSortTime(ge.manualSortTime);
            }
            allGroups.add(g);
            existingKeys.add(key);
            r.newGroups++;
        }
        if (r.newGroups > 0) {
            for (EbookGroup g : allGroups) {
                if (g != null && g.getId() != null && !g.getId().isEmpty()) {
                    lib.addGroup(g);   // addGroup 内部就是「按 id 覆盖 + saveGroups」
                }
            }
        }
    }

    // ===================== 解析 =====================

    private static void parse(File inFile, List<ShelfEntry> shelves, List<BookEntry> books,
                              List<GroupEntry> groups) throws Exception {
        ShelfEntry curShelf = null;
        BookEntry curBook = null;
        GroupEntry curGroup = null;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                new FileInputStream(inFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                if (line.startsWith("TYPE=")) continue; // 头部类别标记，跳过
                if (line.equals("[SHELF]")) {
                    curShelf = new ShelfEntry();
                    shelves.add(curShelf);
                    curBook = null;
                    curGroup = null;
                    continue;
                } else if (line.equals("[GROUP]")) {
                    curGroup = new GroupEntry();
                    groups.add(curGroup);
                    curShelf = null;
                    curBook = null;
                    continue;
                } else if (line.equals("[BOOK]")) {
                    curBook = new BookEntry();
                    books.add(curBook);
                    curShelf = null;
                    curGroup = null;
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String key = line.substring(0, eq);
                String val = unescape(line.substring(eq + 1));
                if (curGroup != null) {
                    switch (key) {
                        case "g_name": curGroup.name = val; break;
                        case "g_favorite": curGroup.favorite = Boolean.parseBoolean(val); break;
                        case "g_createdAt": curGroup.createdAt = parseLongSafe(val); break;
                        case "g_manualSortTime": curGroup.manualSortTime = parseLongSafe(val); break;
                        case "g_shelf": curGroup.shelfName = val; break;
                        case "g_book": curGroup.bookPaths.add(val); break;
                        default: break;
                    }
                } else if (curShelf != null) {
                    if ("name".equals(key)) curShelf.name = val;
                    else if ("favorite".equals(key)) curShelf.favorite = Boolean.parseBoolean(val);
                    else if ("book".equals(key)) curShelf.bookPaths.add(val);
                } else if (curBook != null) {
                    switch (key) {
                        case "path": curBook.path = val; break;
                        case "title": curBook.title = val; break;
                        case "author": curBook.author = val; break;
                        case "encoding": curBook.encoding = val; break;
                        case "addedTime": curBook.addedTime = parseLongSafe(val); break;
                        case "lastOpenTime": curBook.lastOpenTime = parseLongSafe(val); break;
                        case "lastCharOffset": curBook.lastCharOffset = parseLongSafe(val); break;
                        case "totalChars": curBook.totalChars = parseLongSafe(val); break;
                        case "chapterCount": curBook.chapterCount = parseIntSafe(val); break;
                        case "shelfId": curBook.shelfId = val; break;
                        case "ext": curBook.ext = val; break;
                        case "favorite": curBook.favorite = Boolean.parseBoolean(val); break;
                        default: break;
                    }
                }
            }
        }
    }

    // ===================== 类别检测 / 格式校验 =====================

    /** 读取文件头部 TYPE= 标记，返回类别（漫画/电子书）或 null（无标记）。 */
    public static String detectCategory(File f) {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            int guard = 0;
            while ((line = br.readLine()) != null && guard < 50) {
                guard++;
                line = line.trim();
                if (line.startsWith("TYPE=")) {
                    return line.substring("TYPE=".length()).trim();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 判断文件是否为指定类别的备份：类别匹配即通过；无 TYPE 标记时回退到 MAGIC 嗅探（兼容旧版漫画备份）。 */
    public static boolean isBackupFor(File f, String expected) {
        String cat = detectCategory(f);
        if (expected.equals(cat)) return true;
        if (cat == null) return hasMagic(f);
        return false;
    }

    private static boolean hasMagic(File f) {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            int guard = 0;
            while ((line = br.readLine()) != null && guard < 50) {
                guard++;
                if (line.contains("ComicReader Data Backup")) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    // ===================== 小工具 =====================

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("=", "\\=");
    }

    private static String unescape(String s) {
        if (s == null) return "";
        // 先还原被转义的分隔符相关字符，再还原反斜杠
        return s.replace("\\=", "=").replace("\\n", "\n").replace("\\r", "\r").replace("\\\\", "\\");
    }

    private static int parseIntSafe(String s) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; }
    }

    private static long parseLongSafe(String s) {
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return 0; }
    }

    private static class ShelfEntry {
        String name;
        boolean favorite;
        List<String> bookPaths = new ArrayList<>();
    }

    private static class BookEntry {
        String path;
        String title;
        String author;
        String encoding;
        long addedTime;
        long lastOpenTime;
        long lastCharOffset;
        long totalChars;
        int chapterCount;
        String shelfId;
        String ext;
        boolean favorite;
    }

    /** 分组段（键全部带 g_ 前缀，理由见类注释）。 */
    private static class GroupEntry {
        String name;
        boolean favorite;
        long createdAt;
        long manualSortTime;
        String shelfName;                 // 空 = 未分类
        List<String> bookPaths = new ArrayList<>();
    }
}
