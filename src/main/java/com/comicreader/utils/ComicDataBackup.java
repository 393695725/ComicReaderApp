package com.comicreader.utils;

import android.content.Context;
import androidx.annotation.Nullable;

import com.comicreader.models.BookShelf;
import com.comicreader.models.Comic;
import com.comicreader.models.ComicGroup;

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
 * 漫画书架 / 漫画数据 的导入导出。
 *
 * 文本格式（UTF-8）：以 {SHELF} / {GROUP} / {COMIC} 分段，每段内 key=value。
 * - 书架记录 name / favorite 以及其包含漫画的路径列表（comic=...）
 * - 漫画记录 path / title / pdf / epub / mobi / favorite / lastReadPage / lastReadTime / totalPages
 * - 分组记录 g_name / g_favorite / g_createdAt / g_manualSortTime / g_shelf 以及组内漫画路径（g_comic=...）
 * 导入时按「书架名」「漫画路径」判断是否存在：已存在则跳过，不新建、不覆盖。
 *
 * ★分组段的所有键都加了 {@code g_} 前缀，且段标记用 [GROUP]：这样**旧版 App 导入新文件时不会串味** ——
 * 旧版解析器只认 [SHELF]/[COMIC]，遇到 [GROUP] 会因「无 =」跳过该行，随后的 g_xxx 键在
 * SHELF/COMIC 分支里也没有同名 key，于是被整体忽略，不会把分组名写进漫画标题、也不会把组内
 * 漫画路径当成书架成员。
 * ★分组内成员一律用**漫画路径**而不是 comicId：id 是 "comic_"+abs(path.hashCode())（Comic.generateIdFromPath），
 * 换设备后书架 id/分组 id 等本地 id 全部对不上，只有路径是跨设备稳定的身份（与书架成员同一套做法）。
 * 同理 g_shelf 存的是**书架名**（空 = 首页），导入时再按名字换成本机的书架 id。
 */
public class ComicDataBackup {

    private static final String MAGIC = "# ComicReader Data Backup";
    private static final String VERSION = "VERSION=2";
    /** 导出类别标记：漫画 / 电子书，写入文件头部，导入时据此校验格式。 */
    public static final String CATEGORY = "漫画";

    public static class ExportResult {
        public int shelfCount;
        public int comicCount;
        public int groupCount;
        public File file;
        public String error;
    }

    public static class ImportResult {
        public int newShelves;
        public int newComics;
        public int newGroups;
        public int skippedComics;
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

    public static ExportResult exportData(Context ctx, ComicStorage storage, File outFile) {
        return exportData(ctx, storage, outFile, null);
    }

    /**
     * 导出（带进度回调，{@code listener} 可为 null）。
     * <p>进度按「漫画条目数」推进：前半段一本一本 {@code createComicFromPath}（重 I/O：读图片列表 /
     * PDF 页数），后半段拼串写文件，所以 {@code total = 漫画数 × 2}。</p>
     */
    public static ExportResult exportData(Context ctx, ComicStorage storage, File outFile,
                                          ProgressListener listener) {
        ExportResult r = new ExportResult();
        try {
            List<String> paths = storage.loadComicPaths();
            List<BookShelf> shelves = storage.loadBookshelves();

            // id -> Comic 映射，便于书架反查漫画路径
            Map<String, Comic> byId = new HashMap<>();
            final int progressTotal = paths.size() * 2;
            int progressDone = 0;
            for (String p : paths) {
                if (listener != null) listener.onProgress(++progressDone, progressTotal);
                Comic c = storage.createComicFromPath(p, ctx);
                if (c != null) byId.put(c.getId(), c);
            }

            StringBuilder sb = new StringBuilder();
            sb.append(MAGIC).append('\n').append(VERSION).append('\n')
                    .append("TYPE=").append(CATEGORY).append("\n\n");

            // 书架：name + favorite + 成员漫画路径
            for (BookShelf shelf : shelves) {
                sb.append("[SHELF]\n");
                sb.append("name=").append(escape(shelf.getName())).append('\n');
                sb.append("favorite=").append(shelf.isFavorite()).append('\n');
                for (String cid : shelf.getComicIds()) {
                    Comic c = byId.get(cid);
                    if (c != null && c.getPath() != null) {
                        sb.append("comic=").append(escape(c.getPath())).append('\n');
                    }
                }
                sb.append('\n');
            }

            // 分组：name + favorite + 排序键 + 所属书架名 + 组内漫画路径
            // ★放在 [COMIC] 之前导出：这样即使旧版 App 导入，也只会整段忽略，不会串进漫画字段。
            List<ComicGroup> groups = storage.loadComicGroups();
            Map<String, String> shelfIdToName = new HashMap<>();
            for (BookShelf s : shelves) {
                if (s.getId() != null) shelfIdToName.put(s.getId(), s.getName());
            }
            for (ComicGroup g : groups) {
                if (g == null || g.getName() == null || g.getName().isEmpty()) continue;
                sb.append("[GROUP]\n");
                sb.append("g_name=").append(escape(g.getName())).append('\n');
                sb.append("g_favorite=").append(g.isFavorite()).append('\n');
                sb.append("g_createdAt=").append(g.getCreatedAt()).append('\n');
                sb.append("g_manualSortTime=").append(g.getManualSortTime()).append('\n');
                // shelfId 为 null 表示首页；找不到对应书架名时也按首页处理，避免导出一堆无效 id
                String shelfName = (g.getShelfId() != null) ? shelfIdToName.get(g.getShelfId()) : null;
                sb.append("g_shelf=").append(escape(shelfName == null ? "" : shelfName)).append('\n');
                for (String cid : g.getComicIds()) {
                    Comic c = byId.get(cid);
                    if (c != null && c.getPath() != null) {
                        sb.append("g_comic=").append(escape(c.getPath())).append('\n');
                    }
                }
                sb.append('\n');
                r.groupCount++;
            }

            // 漫画：全量字段
            for (Comic c : byId.values()) {
                if (listener != null) listener.onProgress(++progressDone, progressTotal);
                if (c.getPath() == null) continue;
                sb.append("[COMIC]\n");
                sb.append("path=").append(escape(c.getPath())).append('\n');
                sb.append("title=").append(escape(c.getTitle())).append('\n');
                sb.append("pdf=").append(c.isPdf()).append('\n');
                sb.append("epub=").append(c.isEpub()).append('\n');
                sb.append("mobi=").append(c.isMobi()).append('\n');
                sb.append("favorite=").append(c.isFavorite()).append('\n');
                sb.append("lastReadPage=").append(c.getLastReadPage()).append('\n');
                sb.append("lastReadTime=").append(c.getLastReadTime()).append('\n');
                sb.append("totalPages=").append(c.getTotalPages()).append('\n');
                sb.append('\n');
                r.comicCount++;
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

    public static ImportResult importData(Context ctx, ComicStorage storage, File inFile) {
        return importData(ctx, storage, inFile, null);
    }

    /** 导入（带进度回调，{@code listener} 可为 null）；进度按备份文件里的漫画条目数推进。 */
    public static ImportResult importData(Context ctx, ComicStorage storage, File inFile,
                                         ProgressListener listener) {
        ImportResult r = new ImportResult();
        try {
            List<ShelfEntry> shelfEntries = new ArrayList<>();
            List<ComicEntry> comicEntries = new ArrayList<>();
            List<GroupEntry> groupEntries = new ArrayList<>();
            parse(inFile, shelfEntries, comicEntries, groupEntries);

            List<BookShelf> allShelves = storage.loadBookshelves();
            Map<String, BookShelf> byName = new HashMap<>();
            for (BookShelf s : allShelves) byName.put(s.getName(), s);

            // 书架：按「名称」判定已存在则复用（不新建、不覆盖），否则新建
            Map<String, BookShelf> shelfNameToShelf = new HashMap<>();
            for (ShelfEntry se : shelfEntries) {
                if (se.name == null || se.name.isEmpty()) continue;
                BookShelf existing = byName.get(se.name);
                BookShelf s;
                if (existing != null) {
                    s = existing;
                } else {
                    s = new BookShelf(se.name);
                    s.setFavorite(se.favorite);
                    allShelves.add(s);
                    byName.put(se.name, s);
                    r.newShelves++;
                }
                shelfNameToShelf.put(se.name, s);
            }

            // 路径 -> 所属书架名（用于给漫画指派书架）
            Map<String, String> pathToShelfName = new HashMap<>();
            for (ShelfEntry se : shelfEntries) {
                for (String p : se.comicPaths) {
                    if (!pathToShelfName.containsKey(p)) pathToShelfName.put(p, se.name);
                }
            }

            Set<String> existingPaths = new HashSet<>(storage.loadComicPaths());
            List<String> newPaths = new ArrayList<>();

            final int progressTotal = comicEntries.size();
            int progressDone = 0;
            for (ComicEntry ce : comicEntries) {
                if (listener != null) listener.onProgress(++progressDone, progressTotal);
                if (ce.path == null || ce.path.isEmpty()) continue;
                if (existingPaths.contains(ce.path)) {
                    r.skippedComics++; // 漫画已存在：忽略
                    continue;
                }
                Comic c = new Comic(ce.path, ctx);
                if (ce.title != null && !ce.title.isEmpty()) c.setTitle(ce.title);
                c.setFavorite(ce.favorite);
                c.setLastReadPage(ce.lastReadPage);
                c.setLastReadTime(ce.lastReadTime);
                c.setTotalPages(ce.totalPages);

                String shelfName = pathToShelfName.get(ce.path);
                BookShelf target = shelfName != null ? shelfNameToShelf.get(shelfName) : null;
                c.setShelfId(target != null ? target.getId() : null);
                storage.saveComic(c);
                if (target != null) target.getComicIds().add(c.getId());
                newPaths.add(ce.path);
                existingPaths.add(ce.path);
                r.newComics++;
            }

            if (!newPaths.isEmpty()) {
                storage.addComicPaths(newPaths);
            }
            // 持久化（含新建书架，以及被追加了新漫画的已有书架）
            storage.saveBookshelves(allShelves);

            // 分组：必须在漫画导入之后做 —— 组内成员按「路径」换算成本机 comicId，
            // 只有本机确实登记了这本漫画才该进分组，否则分组会指向不存在的条目。
            importGroups(storage, groupEntries, existingPaths, r);
        } catch (Exception e) {
            r.error = e.getMessage();
        }
        return r;
    }

    /**
     * 导入分组：按「书架名 + 分组名」判重，已存在则整体跳过（与书架/漫画的「不覆盖」口径一致）。
     *
     * <p>组内成员路径换算 id 的规则与 {@code Comic} 构造器里的
     * {@code "comic_" + Math.abs(path.hashCode())} 保持一致；{@code existingPaths} 是
     * 「本机已登记的漫画路径」（导入过程里已把新导入的补进去），只有命中它的成员才会被加进分组。</p>
     */
    private static void importGroups(ComicStorage storage, List<GroupEntry> groupEntries,
                                     Set<String> existingPaths, ImportResult r) {
        if (groupEntries == null || groupEntries.isEmpty()) return;
        List<ComicGroup> allGroups = storage.loadComicGroups();
        Map<String, BookShelf> shelfByName = new HashMap<>();
        Map<String, String> shelfIdToName = new HashMap<>();
        for (BookShelf s : storage.loadBookshelves()) {
            if (s.getName() != null) shelfByName.put(s.getName(), s);
            if (s.getId() != null) shelfIdToName.put(s.getId(), s.getName());
        }
        // 判重键：书架名 + 分组名（书架名为空 = 首页）
        Set<String> existingKeys = new HashSet<>();
        for (ComicGroup g : allGroups) {
            String sn = (g.getShelfId() != null) ? shelfIdToName.get(g.getShelfId()) : null;
            existingKeys.add(((sn == null) ? "" : sn) + " " + g.getName());
        }

        for (GroupEntry ge : groupEntries) {
            if (ge.name == null || ge.name.isEmpty()) continue;
            BookShelf target = (ge.shelfName == null || ge.shelfName.isEmpty())
                    ? null : shelfByName.get(ge.shelfName);
            String shelfId = target != null ? target.getId() : null;
            String key = ((ge.shelfName == null) ? "" : ge.shelfName) + " " + ge.name;
            if (existingKeys.contains(key)) continue;

            List<String> ids = new ArrayList<>();
            for (String p : ge.comicPaths) {
                if (p == null || p.isEmpty()) continue;
                if (!existingPaths.contains(p)) continue; // 本机没有这本漫画：不进分组
                String cid = "comic_" + Math.abs(p.hashCode());
                if (!ids.contains(cid)) ids.add(cid);
            }
            // 直接用带 createdAt 的构造器，保留建组时间（分组排序在 manualSortTime==0 时会回退到它）
            ComicGroup g = new ComicGroup(ge.name, shelfId);
            for (String cid : ids) g.addComicId(cid);
            g.setFavorite(ge.favorite);
            g.setManualSortTime(ge.manualSortTime);
            if (ge.createdAt > 0) {
                g = new ComicGroup(g.getId(), g.getName(), g.getShelfId(),
                        g.getComicIds(), ge.createdAt, g.isFavorite());
                g.setManualSortTime(ge.manualSortTime);
            }
            allGroups.add(g);
            existingKeys.add(key);
            r.newGroups++;
        }
        if (r.newGroups > 0) {
            storage.saveComicGroups(allGroups);
        }
    }

    // ===================== 解析 =====================

    private static void parse(File inFile, List<ShelfEntry> shelves, List<ComicEntry> comics,
                              List<GroupEntry> groups) throws Exception {
        ShelfEntry curShelf = null;
        ComicEntry curComic = null;
        GroupEntry curGroup = null;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                new FileInputStream(inFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                if (line.equals("[SHELF]")) {
                    curShelf = new ShelfEntry();
                    shelves.add(curShelf);
                    curComic = null;
                    curGroup = null;
                    continue;
                } else if (line.equals("[GROUP]")) {
                    curGroup = new GroupEntry();
                    groups.add(curGroup);
                    curShelf = null;
                    curComic = null;
                    continue;
                } else if (line.equals("[COMIC]")) {
                    curComic = new ComicEntry();
                    comics.add(curComic);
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
                        case "g_comic": curGroup.comicPaths.add(val); break;
                        default: break;
                    }
                } else if (curShelf != null) {
                    if ("name".equals(key)) curShelf.name = val;
                    else if ("favorite".equals(key)) curShelf.favorite = Boolean.parseBoolean(val);
                    else if ("comic".equals(key)) curShelf.comicPaths.add(val);
                } else if (curComic != null) {
                    switch (key) {
                        case "path": curComic.path = val; break;
                        case "title": curComic.title = val; break;
                        case "pdf": curComic.pdf = Boolean.parseBoolean(val); break;
                        case "epub": curComic.epub = Boolean.parseBoolean(val); break;
                        case "mobi": curComic.mobi = Boolean.parseBoolean(val); break;
                        case "favorite": curComic.favorite = Boolean.parseBoolean(val); break;
                        case "lastReadPage": curComic.lastReadPage = parseIntSafe(val); break;
                        case "lastReadTime": curComic.lastReadTime = parseLongSafe(val); break;
                        case "totalPages": curComic.totalPages = parseIntSafe(val); break;
                        default: break;
                    }
                }
            }
        }
    }

    // ===================== 类别检测 / 格式校验 =====================

    /** 读取文件头部 TYPE= 标记，返回类别（漫画/电子书）或 null（无标记，可能为旧版备份）。 */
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

    /** 判断文件是否为指定类别的备份：类别匹配即通过；无 TYPE 标记时回退到 MAGIC 嗅探（兼容旧版）。 */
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
        List<String> comicPaths = new ArrayList<>();
    }

    private static class ComicEntry {
        String path;
        String title;
        boolean pdf;
        boolean epub;
        boolean mobi;
        boolean favorite;
        int lastReadPage;
        long lastReadTime;
        int totalPages;
    }

    /** 分组段（键全部带 g_ 前缀，理由见类注释）。 */
    private static class GroupEntry {
        String name;
        boolean favorite;
        long createdAt;
        long manualSortTime;
        String shelfName;                 // 空 = 首页
        List<String> comicPaths = new ArrayList<>();
    }
}
