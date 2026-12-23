package com.comicreader.utils.ebook;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.comicreader.models.ebook.EbookGroup;
import com.comicreader.models.ebook.EbookShelf;
import com.comicreader.models.ebook.TxtBook;
import com.comicreader.utils.FileUtils;

import org.json.JSONArray;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 电子书库管理：独立 SharedPreferences，不碰漫画 ComicStorage。
 */
public class TxtLibraryManager {

    private static final String TAG = "TxtLibMgr";
    private static final String SP = "ebook_library";
    private final SharedPreferences sp;
    private final Context ctx;

    public TxtLibraryManager(Context ctx) {
        this.ctx = ctx;
        sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /** 书库表在 SP 里的键（读 / 清空 / 写三处必须一致） */
    private static final String KEY_BOOKS = "books";

    /**
     * ★整张书库表的解析缓存（<b>跨实例共享</b>，static）。
     *
     * <p>为什么需要：{@code getAll()} 被界面反复调用（打开分组、刷新书架计数、建路径索引…），
     * 而整表 JSON 解析在几千本时要几十毫秒 —— 每次都重解析是「电子书分组打不开、太慢」的直接原因之一。</p>
     *
     * <p>怎么保证不读到旧数据：缓存按「SP 里那份<b>原始 JSON 串</b>」比对 —— 先比引用（SP 的内存 map
     * 返回的就是同一个 String 实例），再退化为 {@code equals}；串一变就自动重解析。
     * 因此不论谁写（本类 {@code save}、{@link #clearAll()}、外部备份还原）都不需要手工失效。</p>
     *
     * <p>用不可变持有对象 + {@code volatile}，保证「串」与「结果」永远成对（不会读到新串配旧表）。</p>
     */
    private static final class BooksCache {
        final String raw;
        final List<TxtBook> books;

        BooksCache(String raw, List<TxtBook> books) {
            this.raw = raw;
            this.books = books;
        }
    }

    private static volatile BooksCache booksCache = null;

    /**
     * 解析整张书库表（带自失效缓存）。
     * <p>★返回的是缓存内部那一份，<b>调用方只许读、不许改</b> —— {@link #getAll()} 已替调用方拷了一份出来。</p>
     */
    private List<TxtBook> parsedBooks() {
        String raw = sp.getString(KEY_BOOKS, "[]");
        if (raw == null) raw = "[]";
        BooksCache c = booksCache;
        if (c != null && (c.raw == raw || c.raw.equals(raw))) return c.books;
        List<TxtBook> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                TxtBook b = TxtBook.fromJson(arr.getJSONObject(i));
                if (b != null) list.add(b);
            }
        } catch (Exception ignored) {
        }
        booksCache = new BooksCache(raw, list);
        return list;
    }

    /**
     * 全部电子书（按「最后打开时间」倒序）。
     * <p>返回的是<b>新的一份列表</b>（元素仍是缓存里那些 TxtBook）—— 调用方习惯「拿到手改完再整表写回」
     * （见 {@link #add} / {@link #setBookFavorite}），所以必须拷贝，否则会把缓存里那一份也一并改掉。</p>
     */
    public List<TxtBook> getAll() {
        List<TxtBook> list = new ArrayList<>(parsedBooks());
        Collections.sort(list, new Comparator<TxtBook>() {
            @Override
            public int compare(TxtBook a, TxtBook b) {
                return Long.compare(b.getLastOpenTime(), a.getLastOpenTime());
            }
        });
        return list;
    }

    /**
     * 按路径<b>批量</b>取书 —— 一次读表 + 建一次索引。
     *
     * <p>★绝不能写成「循环里逐个 {@link #get}」：那是每本都把整张书库表重新过一遍
     * （旧版 {@code getAll} 甚至每本重解析一次 JSON），组内几百本时就是几百次整表解析，
     * 主线程直接被卡死（「电子书分组打不开、太慢」就是这个）。</p>
     *
     * <p>返回顺序与 {@code paths} 一致；查不到的路径直接跳过（书已被删的情况）。</p>
     */
    public List<TxtBook> getBooks(java.util.Collection<String> paths) {
        List<TxtBook> out = new ArrayList<>();
        if (paths == null || paths.isEmpty()) return out;
        Map<String, TxtBook> byPath = new HashMap<>();
        for (TxtBook b : parsedBooks()) {
            if (b != null && b.getPath() != null) byPath.put(b.getPath(), b);
        }
        for (String p : paths) {
            if (p == null) continue;
            TxtBook b = byPath.get(p);
            if (b != null) out.add(b);
        }
        return out;
    }

    public boolean has(String path) {
        return get(path) != null;
    }

    /**
     * 已添加电子书的<b>绝对路径</b>集合（{@link FileUtils#pathKey(File)} 归一化），
     * 供文件浏览器比对「这本已经加过了」。
     *
     * <p>★<b>与漫画同口径：只看路径</b>（漫画侧是 {@code addedPathKeySet}）。电子书库里的
     * {@code path} 就是用户磁盘上的原文件（见 {@code TxtBook#getPath()}），既唯一又稳定 ——
     * 不像曾经的「文件名 + 字节数」那样，会把**不同目录下的同名同大小文件**误判成同一本。</p>
     *
     * <p>★按路径判定还顺带解决了一件事：<b>它不依赖 stat</b>。缺「所有文件访问」权限时
     * {@code File.length()} / {@code exists()} 都会给出假值（0 / false），而路径串照样拿得到 ——
     * 「已添加」标记不会再因为权限问题误打星（2026-10-16 那两次误判，根子都是拿 stat 当依据）。</p>
     *
     * <p>★判「整个目录是否已添加」的 {@link FileUtils#isAllTxtAdded} 必须用同一把尺，改要一起改。</p>
     */
    public Set<String> getAddedBookPaths() {
        Set<String> keys = new HashSet<>();
        for (TxtBook b : getAll()) {
            String p = b.getPath();
            if (p == null || p.isEmpty()) continue;
            keys.add(FileUtils.pathKey(p));
        }
        return keys;
    }

    /** 按路径取一本（内部走整表缓存，不再每次重解析 JSON）。找不到返回 null。 */
    public TxtBook get(String path) {
        if (path == null) return null;
        for (TxtBook b : parsedBooks()) {
            if (path.equals(b.getPath())) return b;
        }
        return null;
    }

    public void add(TxtBook book) {
        if (book == null || book.getPath() == null || book.getPath().isEmpty()) return;
        List<TxtBook> list = getAll();
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).getPath().equals(book.getPath())) {
                list.set(i, book);
                found = true;
                break;
            }
        }
        if (!found) list.add(book);
        save(list);
    }

    /**
     * 批量加入（一次性读表 + 一次性写回）。
     * <p>★批量导入必须走这里：逐个 {@link #add} 是「每本都读整表 + 写整表」，
     * 几百本时等于 O(N²) 次 JSON 解析/序列化，即使挪到后台也会把整批拖得很久
     * （导入多了黑屏就是这个 + 主线程复制文件一起造成的）。</p>
     */
    public void addBooks(List<TxtBook> books) {
        if (books == null || books.isEmpty()) return;
        List<TxtBook> list = getAll();
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < list.size(); i++) index.put(list.get(i).getPath(), i);
        for (TxtBook book : books) {
            if (book == null || book.getPath() == null || book.getPath().isEmpty()) continue;
            Integer at = index.get(book.getPath());
            if (at != null) {
                list.set(at, book);
            } else {
                list.add(book);
                index.put(book.getPath(), list.size() - 1);
            }
        }
        save(list);
    }

    /**
     * 批量设置所属书架（同样只「读整表 + 写整表」各一次，理由见 {@link #addBooks}）。
     * <p>shelfId 允许空串 —— 空串表示「未分类」（见 {@link TxtBook#getShelfId()}）；
     * paths 为空或 shelfId 为 null 时不做任何事。</p>
     */
    public void setBooksShelf(List<String> paths, String shelfId) {
        if (paths == null || paths.isEmpty() || shelfId == null) return;
        Set<String> want = new HashSet<>(paths);
        List<TxtBook> list = getAll();
        for (TxtBook b : list) {
            if (b.getPath() != null && want.contains(b.getPath())) b.setShelfId(shelfId);
        }
        save(list);
    }

    /**
     * 批量从书库移除（可选连应用私有副本一起删），并把它们从各自所在的分组里摘掉。
     *
     * <p>★批量删除必须走这里：逐个 {@link #remove} / {@link #deleteBook} 是「每本都读整表 + 写整表」，
     * 几百本等于 O(N²) 次 JSON 解析/序列化 —— 即使挪到后台也会拖很久，删的过程中列表越长越慢。
     * 这里书库表与分组表各只「读一次 + 写一次」。</p>
     *
     * @param deleteLocal true = 连**本地文件**一起删：用户磁盘上的原文件会先写一份删除记录
     *                    （{@code ComicReader_Deleted.txt}，与漫画同一个函数）再删，应用自己的私有副本直接删。
     *                    ★<b>不可恢复</b>，所以界面上必须有「同时删除本地文件」复选框 + 二次确认（与漫画一致）；
     *                    凡是「只是把书移出书库、不删文件」的流程（如删书架）一律传 false。
     */
    public List<String> deleteBooks(List<String> paths, boolean deleteLocal) {
        List<String> failedLocal = new ArrayList<>();
        if (paths == null || paths.isEmpty()) return failedLocal;
        Set<String> want = new HashSet<>();
        for (String p : paths) {
            if (p != null && !p.isEmpty()) want.add(p);
        }
        if (want.isEmpty()) return failedLocal;
        // 1) 书库表：一次读 + 一次写
        List<TxtBook> list = getAll();
        list.removeIf(b -> b.getPath() != null && want.contains(b.getPath()));
        save(list);
        // 2) 分组表：把这些书从分组里摘掉（否则会留下「书已删除、分组里还占着空位」）
        List<EbookGroup> groups = getGroups();
        boolean changed = false;
        for (EbookGroup g : groups) {
            for (String p : want) {
                if (g.getBookPaths().contains(p)) {
                    g.removeBookPath(p);
                    changed = true;
                }
            }
        }
        // ★组内一本不剩的分组名存实亡：顺手删掉（与漫画侧 ComicStorage 的空分组自动删除同一口径），
        //   否则书架上会留下一个点不开的空分组。就地 removeIf，不额外读盘。
        boolean pruned = groups.removeIf(g -> g.getBookPaths().isEmpty());
        if (changed || pruned) saveGroups(groups);
        // 3) 本地文件（deleteLocal 才做；逐个 I/O，不涉及 JSON）
        if (deleteLocal) {
            failedLocal = deleteLocalFiles(want);
        }
        return failedLocal;
    }

    /**
     * 删除这批书的本地文件 —— 与漫画侧 {@code MainActivity.batchDeleteComics} 同口径：
     * 按父目录分组，**先给要删的文件写一份删除记录**（{@link FileUtils#writeDeletionLog}，
     * 与漫画共用同一个函数与文件名），再删。
     *
     * <p>★电子书书库里记的就是用户磁盘上的原文件路径（见 {@code TxtBook#getPath()}），
     * 所以这一步删的是**用户的文件**：只能由「同时删除本地文件」这条勾选 + 二次确认的路径进入，
     * 别的流程（删书架 / 移书架）一律不许传 {@code deleteLocal = true}。</p>
     *
     * <p>★<b>先查「所有文件访问」权限再动手</b>：没有它时 Android 11+ 对外置存储的 stat 一律被拒，
     * {@code File.exists()} / {@code isFile()} 会**假返回 false**，{@code delete()} 是不抛异常的
     * no-op。若拿 {@code exists()} 当「文件在不在」的依据，整条删除会被静默跳过，而结果提示照报
     * 「已删除（含本地文件）」—— 用户看到的就是「勾了删除本地文件、磁盘上却还在」。所以无权限时
     * 一律如实计入失败清单，交给界面提示去开权限。</p>
     */
    private List<String> deleteLocalFiles(Set<String> paths) {
        List<String> failed = new ArrayList<>();
        Map<String, List<String>> entriesByParent = new LinkedHashMap<>();
        Map<String, List<File>> filesByParent = new LinkedHashMap<>();
        // ★这次查询的结果每个路径都要用，理由见方法注释
        final boolean fullAccess = FileUtils.hasFullFileAccess(ctx);
        for (String p : paths) {
            if (p == null || p.isEmpty()) continue;
            // 无「所有文件访问」权限时查询结果不可信：如实报失败，别静默漏删
            if (!fullAccess) {
                failed.add(p);
                continue;
            }
            File f = new File(p);
            if (!f.exists()) continue;   // 有权限时 exists() 可信：文件本就不在（用户自己删过），无需处理
            collectForDelete(f, entriesByParent, filesByParent);
        }
        for (Map.Entry<String, List<String>> en : entriesByParent.entrySet()) {
            FileUtils.writeDeletionLog(new File(en.getKey()), en.getValue());   // 记录失败不阻断删除
            List<File> files = filesByParent.get(en.getKey());
            if (files == null) continue;
            for (File f : files) deleteOne(f, failed);
        }
        return failed;
    }

    /** 把待删文件按父目录归档（写删除记录与真正删除分两步做，与漫画侧 batchDeleteComics 同序）。 */
    private static void collectForDelete(File f, Map<String, List<String>> entriesByParent,
                                         Map<String, List<File>> filesByParent) {
        File parent = f.getParentFile();
        if (parent == null) return;
        String key = parent.getAbsolutePath();
        entriesByParent.computeIfAbsent(key, k -> new ArrayList<>())
                .add("名称: " + f.getName() + "\n原路径: " + f.getAbsolutePath());
        filesByParent.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
    }

    /** 删除单个文件（目录递归删）；删完仍在磁盘上就计入失败清单（由调用方提示用户）。 */
    private static void deleteOne(File f, List<String> failed) {
        boolean ok = f.isDirectory() ? FileUtils.deleteRecursive(f) : f.delete();
        if (!ok && f.exists()) {
            failed.add(f.getAbsolutePath());
        }
    }

    public void remove(String path) {
        List<TxtBook> list = getAll();
        list.removeIf(b -> b.getPath().equals(path));
        save(list);
    }

    /**
     * 移除某本电子书的书库记录（<b>不动磁盘上的任何文件</b>）。
     * 要删本地文件走 {@link #deleteBooks(List, boolean)} 的 {@code deleteLocal} 分支
     * （那条路径带删除记录与二次确认），不要在别处顺手删文件。
     */
    public void deleteBook(String path) {
        remove(path);
    }

    public void updateProgress(String path, long charOffset, long totalChars, int chapterCount) {
        TxtBook b = get(path);
        if (b == null) b = new TxtBook(path);
        b.setLastCharOffset(charOffset);
        b.setTotalChars(totalChars);
        b.setChapterCount(chapterCount);
        b.setLastOpenTime(System.currentTimeMillis());
        add(b);
    }

    /** 标记一本书为「最近打开」：仅刷新最后打开时间（用于「最近阅读」排序），不改动阅读进度/元数据。
     *  书不在库内（如已删除但文件尚在）时不做任何动作，避免把已删书重新加回。
     *
     *  <p>★<b>只改内存，不落盘</b>（2026-11-12）。{@link #get} 返回的是缓存里那个 {@link TxtBook} 实例，
     *  所以改完它就等于改到了下一次 {@code save} 的序列化源头上；阅读页 {@code onPause} 里紧随其后的
     *  {@link #updateProgress} 会整表写一次，这次改动自然一并落盘。</p>
     *
     *  <p>原来的实现在这里调了 {@link #add} ⇒ 整库序列化 + 写 SP，而 {@code onPause} 里
     *  {@code markOpened} 与 {@code updateProgress} 各触发一次，等于退出阅读页就把整库写两遍。
     *  书库 3505 本时主线程实测 **62 秒**（2026-11-12 的 bugreport 线程栈：
     *  {@code onPause → markOpened → add → save → TxtBook.toJson → JSONObject.put}），
     *  表现为退出/切书卡顿、跳帧。这里少写一半，大表只剩 {@code updateProgress} 那一次。</p>
     *
     *  <p>已知代价：若本次退出时还没解析出字数（{@code totalChars <= 0}，不会走 {@code updateProgress}），
     *  最后打开时间只留在内存里 —— 冷启动会退回旧值，下次打开该书再刷新一次，不影响任何功能。</p>
     */
    public void markOpened(String path) {
        TxtBook b = get(path);
        if (b == null) return;
        b.setLastOpenTime(System.currentTimeMillis());
        // ★刻意不 add()：整库落盘交给紧随其后的 updateProgress，别在这里再写一遍
    }

    /**
     * 把「只在内存里改过」的书库表落一次盘。
     *
     * <p>只给 {@link #markOpened} 的调用方兜底：正常退出阅读页时紧跟其后的 {@link #updateProgress}
     * 会整表写一次，最后打开时间顺带落盘；但若本次连字数都还没解析出来
     * （{@code totalChars <= 0}，那条分支不会调 {@code updateProgress}），就没有那一次写，
     * 时间会停在内存里、冷启动退回旧值。</p>
     *
     * <p>★「这条路径极少发生」的判断是错的：用户在加载遮罩上点「关闭本书」时，正文还没解析出来，
     * {@code totalChars} 必然为 0，走的就是这里 —— 而这恰恰是大书最容易出现的场景。</p>
     *
     * <p>★必须异步落盘：{@link #save} 要把<b>整库</b>序列化成 JSON，几千本时主线程要几百毫秒到
     * 几十秒。主线程被占住的这段时间里阅读页窗口已经销毁、书架还没画出来，用户看到的就是
     * 「点了关闭就黑屏」（真机实测某次主线程被这条占住 24 秒，随后 {@code onStart} 的消息才入队）。
     * 快照（{@link #getAll}）留在主线程取，只把 JSON 构建 + 写盘丢到后台，避免
     * {@code booksCache} 出现后台线程首次解析的竞态。</p>
     *
     * <p>代价：进程在后台线程写盘完成前被杀，这一次「最后打开时间」会丢 —— 与原先
     * {@code SharedPreferences.apply()} 的异步写盘同一量级，且该值只影响书架排序。</p>
     */
    public void flushOpened() {
        final List<TxtBook> snapshot = getAll();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JSONArray arr = new JSONArray();
                    for (TxtBook b : snapshot) {
                        arr.put(b.toJson());
                    }
                    sp.edit().putString(KEY_BOOKS, arr.toString()).apply();
                } catch (Throwable e) {
                    Log.e(TAG, "异步落盘电子书库失败", e);
                }
            }
        }, "ebook-lib-flush");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    public void updateMeta(String path, String title, String author, String encoding,
                           int chapterCount, long totalChars) {
        TxtBook b = get(path);
        if (b == null) b = new TxtBook(path);
        if (title != null) b.setTitle(title);
        if (author != null) b.setAuthor(author);
        if (encoding != null) b.setEncoding(encoding);
        b.setChapterCount(chapterCount);
        b.setTotalChars(totalChars);
        add(b);
    }

    /**
     * 清除全部电子书数据：清空书库与书架、清空书签与阅读统计，并顺手清掉历史遗留的私有副本目录
     * （{@code filesDir/ebook_imports/} —— 2026-10-16 之前导入的书复制进来的；现在导入不再复制）。
     * 仅作用于电子书，绝不触碰用户原始文件，也不影响漫画。
     */
    public void clearAll() {
        try {
            File dir = new File(ctx.getFilesDir(), "ebook_imports");
            if (dir.exists()) {
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        try { f.delete(); } catch (Exception ignored) {}
                    }
                }
            }
        } catch (Exception ignored) {
        }
        sp.edit().remove("books").remove("shelves").remove(KEY_GROUPS).apply();
        // 书签与统计（仅电子书数据，按书路径隔离）
        try {
            ctx.getSharedPreferences("ebook_bookmarks", Context.MODE_PRIVATE).edit().clear().apply();
            ctx.getSharedPreferences("ebook_stats", Context.MODE_PRIVATE).edit().clear().apply();
        } catch (Exception ignored) {
        }
    }

    // ========== 电子书书架管理（独立于漫画书架） ==========

    private static final String KEY_SHELVES = "shelves";

    public List<EbookShelf> getShelves() {
        List<EbookShelf> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp.getString(KEY_SHELVES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                EbookShelf s = EbookShelf.fromJson(arr.getJSONObject(i));
                if (s != null && !s.getId().isEmpty()) list.add(s);
            }
        } catch (Exception ignored) {
        }
        Collections.sort(list, new Comparator<EbookShelf>() {
            @Override
            public int compare(EbookShelf a, EbookShelf b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        return list;
    }

    public EbookShelf addShelf(String name) {
        if (name == null || name.trim().isEmpty()) return null;
        EbookShelf s = new EbookShelf(name.trim());
        List<EbookShelf> list = getShelves();
        list.add(s);
        saveShelves(list);
        return s;
    }

    public void removeShelf(String id) {
        if (id == null || id.isEmpty()) return;
        // 仅删除书架本身；书架内电子书的处理（一并删除 or 退回未分类）由调用方按需决定
        List<EbookShelf> list = getShelves();
        list.removeIf(s -> s.getId().equals(id));
        saveShelves(list);
    }

    /** 重命名书架（仅修改名称，保持 id 与收藏状态不变）。 */
    public void renameShelf(String id, String name) {
        if (id == null || id.isEmpty() || name == null) return;
        List<EbookShelf> list = getShelves();
        for (EbookShelf s : list) {
            if (s.getId().equals(id)) {
                s.setName(name.trim());
                break;
            }
        }
        saveShelves(list);
    }

    /** 设置书架收藏状态。 */
    public void setShelfFavorite(String id, boolean favorite) {
        if (id == null || id.isEmpty()) return;
        List<EbookShelf> list = getShelves();
        for (EbookShelf s : list) {
            if (s.getId().equals(id)) {
                s.setFavorite(favorite);
                break;
            }
        }
        saveShelves(list);
    }

    private void saveShelves(List<EbookShelf> list) {
        try {
            JSONArray arr = new JSONArray();
            for (EbookShelf s : list) arr.put(s.toJson());
            sp.edit().putString(KEY_SHELVES, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /**
     * 设置单本电子书的收藏状态（收藏的书与收藏的分组/书架一起排在最前，与漫画同一套语义）。
     * <p>★必须走「读整表 → 改这一本 → 整表写回」：{@link #getAll()} 每次都是新反序列化出来的
     * 实例，宿主手里那份改完若不写回，收藏状态留不住。</p>
     */
    public void setBookFavorite(String path, boolean favorite) {
        if (path == null || path.isEmpty()) return;
        List<TxtBook> list = getAll();
        boolean found = false;
        for (TxtBook b : list) {
            if (path.equals(b.getPath())) {
                b.setFavorite(favorite);
                found = true;
                break;
            }
        }
        if (found) save(list);
    }

    /** 将某本书移动到指定书架（shelfId 为空串表示未分类）。 */
    public void setBookShelf(String path, String shelfId) {
        TxtBook b = get(path);
        if (b == null) b = new TxtBook(path);
        b.setShelfId(shelfId == null ? "" : shelfId);
        add(b);
    }

    /** 取指定书架下的书；shelfId 为空或 null 表示未分类。 */
    public List<TxtBook> getByShelf(String shelfId) {
        List<TxtBook> all = getAll();
        List<TxtBook> out = new ArrayList<>();
        boolean unshelved = (shelfId == null || shelfId.isEmpty());
        for (TxtBook b : all) {
            String s = b.getShelfId();
            if (unshelved) {
                if (s == null || s.isEmpty()) out.add(b);
            } else if (shelfId.equals(s)) {
                out.add(b);
            }
        }
        return out;
    }

    // ========== 电子书分组管理（书架 -> 分组 -> 单本电子书，只一层） ==========

    private static final String KEY_GROUPS = "groups";

    /**
     * 全部分组（<b>保持存储顺序</b>，不用 StringSet 以免丢序；排序由适配器按排序方式现排）。
     */
    public List<EbookGroup> getGroups() {
        List<EbookGroup> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp.getString(KEY_GROUPS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                EbookGroup g = EbookGroup.fromJson(arr.optJSONObject(i));
                if (g != null) list.add(g);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public EbookGroup addGroup(String name, String shelfId) {
        EbookGroup g = new EbookGroup(name, shelfId);
        addGroup(g);
        return g;
    }

    public void addGroup(EbookGroup group) {
        if (group == null || group.getId() == null || group.getId().isEmpty()) return;
        List<EbookGroup> list = getGroups();
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (group.getId().equals(list.get(i).getId())) {
                list.set(i, group);
                found = true;
                break;
            }
        }
        if (!found) list.add(group);
        saveGroups(list);
    }

    public void updateGroup(EbookGroup group) {
        addGroup(group);
    }

    public void deleteGroup(String id) {
        if (id == null || id.isEmpty()) return;
        List<EbookGroup> list = getGroups();
        list.removeIf(g -> id.equals(g.getId()));
        saveGroups(list);
    }

    public EbookGroup findGroup(String id) {
        if (id == null || id.isEmpty()) return null;
        for (EbookGroup g : getGroups()) {
            if (id.equals(g.getId())) return g;
        }
        return null;
    }

    /** 取指定书架下的分组；shelfId 为空表示「未分类」。 */
    public List<EbookGroup> getGroupsByShelf(String shelfId) {
        List<EbookGroup> out = new ArrayList<>();
        boolean unshelved = (shelfId == null || shelfId.isEmpty());
        for (EbookGroup g : getGroups()) {
            String s = g.getShelfId();
            if (unshelved) {
                if (s.isEmpty()) out.add(g);
            } else if (shelfId.equals(s)) {
                out.add(g);
            }
        }
        return out;
    }

    /** 反查某本电子书所在的分组（不在任何分组里返回 null）。 */
    public EbookGroup findGroupContainingBook(String path) {
        if (path == null || path.isEmpty()) return null;
        for (EbookGroup g : getGroups()) {
            if (g.containsBook(path)) return g;
        }
        return null;
    }

    /**
     * 「组内的某本书被打开阅读」后调用：把所属分组的<b>手动摆位</b>清掉，
     * 让分组的排序键回到「组内成员最后打开时间的最大值」——
     * 于是读了组内书，整个分组会跟着这条阅读时间前移，而不是被建组时写下的
     * manualSortTime 永久钉在原地（现象＝「分组里的书读了，整组却没排到前面」）。
     *
     * <p>为什么是「清掉」而不是「改写为 now」：清掉后 {@link EbookGroup#getSortTime()}
     * 会自动回落到 max(组内最后阅读时间, 建组时间)，而刚读那本的时间就是此刻，
     * 效果等价于把分组的时间键顶到最新，却不必新增持久化字段、也不改动组内书本身。</p>
     *
     * <p>只清 manualSortTime，<b>不动</b> favorite / name / shelfId / 成员，
     * 分组在别处的状态完全不受影响；本来就没手动摆过（值为 0）时直接返回，
     * 不做无谓的落盘。</p>
     */
    public void touchGroupForBook(String path) {
        EbookGroup g = findGroupContainingBook(path);
        if (g == null || g.getManualSortTime() == 0) return;
        g.setManualSortTime(0);
        saveGroups(getGroupsWithReplacement(g));
    }

    /** 被任何分组收纳的电子书路径集合（用于从书架的扁平列表里剔除组内书）。 */
    public java.util.Set<String> getGroupedBookPaths() {
        java.util.Set<String> set = new java.util.HashSet<>();
        for (EbookGroup g : getGroups()) {
            for (String p : g.getBookPaths()) {
                if (p != null && !p.isEmpty()) set.add(p);
            }
        }
        return set;
    }

    /** 把某本书从它所在的分组里移出（若在分组里），返回该分组；不在分组里返回 null。
     *  注意：<b>不改动 book 的 shelfId</b> —— 移出分组后它仍留在原书架上。 */
    public EbookGroup removeBookFromGroup(String path) {
        EbookGroup g = findGroupContainingBook(path);
        if (g == null) return null;
        g.removeBookPath(path);
        saveGroups(getGroupsWithReplacement(g));
        return g;
    }

    /** 内部：把内存里改过的分组实例替换回存储（其余保持原样）。 */
    private List<EbookGroup> getGroupsWithReplacement(EbookGroup changed) {
        List<EbookGroup> list = getGroups();
        for (int i = 0; i < list.size(); i++) {
            if (changed != null && changed.getId() != null
                    && changed.getId().equals(list.get(i).getId())) {
                list.set(i, changed);
                break;
            }
        }
        return list;
    }

    private void saveGroups(List<EbookGroup> list) {
        try {
            JSONArray arr = new JSONArray();
            for (EbookGroup g : list) arr.put(g.toJson());
            sp.edit().putString(KEY_GROUPS, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void save(List<TxtBook> list) {
        try {
            JSONArray arr = new JSONArray();
            for (TxtBook b : list) arr.put(b.toJson());
            String json = arr.toString();
            sp.edit().putString(KEY_BOOKS, json).apply();
            // 顺手把缓存对齐到刚写出去的那份（省掉下一次 getAll 的重解析）：
            // 存的实例就是传给 putString 的同一个 String，故 getString 回来时引用相等、直接命中
            booksCache = new BooksCache(json, new ArrayList<>(list));
        } catch (Exception ignored) {
        }
    }
}
