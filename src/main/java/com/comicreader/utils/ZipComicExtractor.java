package com.comicreader.utils;

import android.content.Context;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * ZIP / CBZ 压缩包漫画解压器。
 *
 * <p>约定：</p>
 * <ul>
 *   <li>整包解压结果放在 {@code cacheDir/zip_comic/<id>/}，其中 {@code <id>} 由
 *       「压缩包路径 + 修改时间 + 字节数」哈希得到，源文件变化后自动换新目录；</li>
 *   <li>只抽取图片条目（{@link FileUtils#isImageFile(String)}），按包内路径自然排序后
 *       扁平输出为 {@code 0001_原名.jpg}、{@code 0002_原名.jpg}……；</li>
 *   <li>解压先写临时目录，全部成功后再改名，避免半成品目录被当成可用缓存；</li>
 *   <li>封面走 {@link #extractFirstCover(Context, String)}，只读取包内第一张图片，
 *       不整包解压。</li>
 * </ul>
 */
public final class ZipComicExtractor {

    private static final String TAG = "ZipComicExtractor";

    private static final String DIR_CACHE = "zip_comic";
    private static final String DIR_COVER = "zip_covers";
    private static final String MARKER_DONE = ".done";
    private static final String TEMP_PREFIX = ".tmp_";
    private static final String PART_SUFFIX = ".part";

    /** 最多保留几个已解压缓存目录 */
    private static final int MAX_KEEP_DIRS = 8;
    /** 已解压缓存总占用上限（超出后淘汰最旧的） */
    private static final long MAX_TOTAL_BYTES = 512L * 1024 * 1024;

    /** 最多保留几张 zip 封面缓存 */
    private static final int MAX_KEEP_COVERS = 120;
    /** zip 封面缓存总占用上限 */
    private static final long MAX_KEEP_COVER_BYTES = 64L * 1024 * 1024;

    private static final int BUFFER_SIZE = 16 * 1024;
    /** 临时目录 / 残留 part 文件超过该时间才允许清理，避免误删正在写入的目录 */
    private static final long STALE_TEMP_MS = 30L * 60 * 1000;

    /** 每个缓存 id 一把锁：同一压缩包并发解压 / 取封面只做一次，不同压缩包互不阻塞 */
    private static final ConcurrentHashMap<String, Object> LOCKS = new ConcurrentHashMap<>();

    private ZipComicExtractor() {
        // 不可实例化
    }

    // ==================== 对外接口 ====================

    /** 文件名是否为 ZIP / CBZ 压缩包漫画（仅判断扩展名，不碰磁盘） */
    public static boolean isZipComicFile(String path) {
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.US);
        return lower.endsWith(".zip") || lower.endsWith(".cbz");
    }

    /**
     * 已解压缓存的目录；还没解压过、解压失败或源文件已变化时返回 null。
     * 这是轻量判断，可在判断是否需要在后台解压时调用（但不要在列表绑定期做重 IO）。
     */
    public static File cachedDir(Context context, String comicPath) {
        if (context == null || comicPath == null) return null;
        File zip = new File(comicPath);
        File cacheRoot = context.getCacheDir();
        if (cacheRoot == null || !zip.isFile()) return null;
        File dir = new File(new File(cacheRoot, DIR_CACHE), cacheId(zip));
        if (dir.isDirectory() && new File(dir, MARKER_DONE).isFile()) return dir;
        return null;
    }

    /**
     * 解压压缩包漫画到缓存目录并返回图片目录；失败（非 zip、无图片、IO 异常）返回 null。
     * <p>重 IO，绝不能在主线程调用。</p>
     */
    public static File extract(Context context, String comicPath) {
        if (context == null || comicPath == null) return null;
        final File zip = new File(comicPath);
        final File cacheRoot = context.getCacheDir();
        if (cacheRoot == null || !zip.isFile()) return null;

        final String id = cacheId(zip);
        final File root = new File(cacheRoot, DIR_CACHE);
        synchronized (lockFor("extract:" + id)) {
            File dir = new File(root, id);
            if (dir.isDirectory() && new File(dir, MARKER_DONE).isFile()) {
                touch(dir);
                return dir;
            }
            if (!root.isDirectory() && !root.mkdirs()) {
                Log.w(TAG, "无法创建解压缓存目录: " + root);
                return null;
            }

            File tmp = new File(root, TEMP_PREFIX + id);
            deleteRecursively(tmp);
            if (!tmp.mkdirs()) {
                Log.w(TAG, "无法创建临时解压目录: " + tmp);
                return null;
            }

            ZipFile zf = null;
            boolean ok = false;
            try {
                zf = new ZipFile(zip);
                List<ZipEntry> images = collectImageEntries(zf);
                if (images.isEmpty()) {
                    Log.w(TAG, "压缩包内没有可识别图片: " + zip.getName());
                    return null;
                }

                int saved = 0;
                for (ZipEntry entry : images) {
                    String base = baseName(entry.getName());
                    String outName = String.format(Locale.US, "%04d_%s",
                            saved + 1, safeFileName(base));
                    File out = new File(tmp, outName);
                    if (copyEntry(zf, entry, out) && out.length() > 0) {
                        saved++;
                    } else {
                        // 空文件 / 损坏条目直接丢弃，不占用页序号
                        //noinspection ResultOfMethodCallIgnored
                        out.delete();
                    }
                }
                if (saved == 0) {
                    Log.w(TAG, "压缩包内图片全部读取失败: " + zip.getName());
                    return null;
                }

                // 写入完成标记：只有带标记的目录才会被 cachedDir 命中
                if (!new File(tmp, MARKER_DONE).createNewFile()) {
                    Log.w(TAG, "写入解压完成标记失败: " + tmp);
                    return null;
                }

                // 同 id 的旧目录（理论上不存在）先清掉，再原子改名
                deleteRecursively(dir);
                if (!tmp.renameTo(dir)) {
                    Log.e(TAG, "解压目录改名失败: " + tmp + " -> " + dir);
                    return null;
                }
                ok = true;
                return dir;
            } catch (Exception e) {
                Log.e(TAG, "解压压缩包失败: " + zip.getName(), e);
                return null;
            } finally {
                if (zf != null) {
                    try {
                        zf.close();
                    } catch (IOException ignored) {
                    }
                }
                if (!ok) {
                    deleteRecursively(tmp);
                }
            }
        }
    }

    /**
     * 取压缩包漫画的首图封面：直接打开 ZipFile 只解出第一张图片到
     * {@code cacheDir/zip_covers/<id>.<ext>}，不整包解压。失败返回 null。
     * <p>重 IO，必须在后台线程调用。</p>
     */
    public static String extractFirstCover(Context context, String comicPath) {
        if (context == null || comicPath == null) return null;
        final File zip = new File(comicPath);
        final File cacheRoot = context.getCacheDir();
        if (cacheRoot == null || !zip.isFile()) return null;

        final String id = cacheId(zip);
        final File coverDir = new File(cacheRoot, DIR_COVER);
        synchronized (lockFor("cover:" + id)) {
            File cached = findCover(coverDir, id);
            if (cached != null && cached.length() > 0) {
                touch(cached);
                return cached.getAbsolutePath();
            }
            if (!coverDir.isDirectory() && !coverDir.mkdirs()) {
                Log.w(TAG, "无法创建封面缓存目录: " + coverDir);
                return null;
            }

            File part = new File(coverDir, "." + id + PART_SUFFIX);
            ZipFile zf = null;
            boolean ok = false;
            try {
                zf = new ZipFile(zip);
                List<ZipEntry> images = collectImageEntries(zf);
                if (images.isEmpty()) return null;

                ZipEntry first = images.get(0);
                String ext = imageExt(baseName(first.getName()));
                File out = new File(coverDir, id + ext);
                //noinspection ResultOfMethodCallIgnored
                part.delete();

                if (!copyEntry(zf, first, part) || part.length() == 0) {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    return null;
                }
                //noinspection ResultOfMethodCallIgnored
                out.delete();
                if (!part.renameTo(out)) {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    return null;
                }
                ok = true;
                return out.getAbsolutePath();
            } catch (Exception e) {
                Log.e(TAG, "读取压缩包封面失败: " + zip.getName(), e);
                return null;
            } finally {
                if (zf != null) {
                    try {
                        zf.close();
                    } catch (IOException ignored) {
                    }
                }
                if (!ok) {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                }
            }
        }
    }

    /**
     * 清理过期的解压缓存与封面缓存：按最近使用时间保留最新若干个目录 / 文件，
     * 并控制总占用。只应在后台线程调用，且刚解压的目录 / 刚生成的封面一定保留。
     */
    public static void prune(Context context) {
        if (context == null) return;
        File cacheRoot = context.getCacheDir();
        if (cacheRoot == null) return;
        final long now = System.currentTimeMillis();

        // 1) 解压目录
        File root = new File(cacheRoot, DIR_CACHE);
        File[] children = root.listFiles();
        if (children != null) {
            List<File> dirs = new ArrayList<>();
            for (File f : children) {
                if (f == null) continue;
                if (f.getName().startsWith(TEMP_PREFIX)) {
                    // 残留的临时目录（上次解压中途被杀）——过期的直接清掉
                    if (now - f.lastModified() > STALE_TEMP_MS) deleteRecursively(f);
                } else if (f.isDirectory()) {
                    dirs.add(f);
                }
            }
            Collections.sort(dirs, NEWEST_FIRST);
            long total = 0L;
            int kept = 0;
            for (File d : dirs) {
                long size = dirSize(d);
                // 最新的一个无条件保留，避免 prunes 把刚解压的当前漫画删掉
                boolean keep = kept == 0
                        || (kept < MAX_KEEP_DIRS && total + size <= MAX_TOTAL_BYTES);
                if (keep) {
                    total += size;
                    kept++;
                } else {
                    deleteRecursively(d);
                }
            }
        }

        // 2) 封面缓存
        File coverDir = new File(cacheRoot, DIR_COVER);
        File[] covers = coverDir.listFiles();
        if (covers != null) {
            List<File> files = new ArrayList<>();
            for (File f : covers) {
                if (f == null || !f.isFile()) continue;
                if (f.getName().endsWith(PART_SUFFIX)) {
                    if (now - f.lastModified() > STALE_TEMP_MS) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                } else {
                    files.add(f);
                }
            }
            Collections.sort(files, NEWEST_FIRST);
            long total = 0L;
            int kept = 0;
            for (File f : files) {
                boolean keep = kept == 0
                        || (kept < MAX_KEEP_COVERS && total + f.length() <= MAX_KEEP_COVER_BYTES);
                if (keep) {
                    total += f.length();
                    kept++;
                } else {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
    }

    // ==================== 内部实现 ====================

    private static final Comparator<File> NEWEST_FIRST = new Comparator<File>() {
        @Override
        public int compare(File a, File b) {
            return Long.compare(b.lastModified(), a.lastModified());
        }
    };

    private static Object lockFor(String key) {
        Object lock = LOCKS.get(key);
        if (lock == null) {
            synchronized (LOCKS) {
                lock = LOCKS.get(key);
                if (lock == null) {
                    lock = new Object();
                    LOCKS.put(key, lock);
                }
            }
        }
        return lock;
    }

    /** 缓存 id：路径 + 修改时间 + 文件大小做 SHA-1，源文件一变就自动失效 */
    private static String cacheId(File zip) {
        String raw = FileUtils.pathKey(zip) + "|" + zip.lastModified() + "|" + zip.length();
        return sha1Hex(raw).substring(0, 24);
    }

    private static String sha1Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                int v = b & 0xFF;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Exception e) {
            // 理论上不会发生；兜底用 hashCode，保证仍能生成稳定 id
            return String.format(Locale.US, "%016x%016x", (long) s.hashCode(), (long) s.length());
        }
    }

    /** 收集包内所有图片条目，按包内完整路径自然排序 */
    private static List<ZipEntry> collectImageEntries(ZipFile zf) {
        List<ZipEntry> images = new ArrayList<>();
        Enumeration<? extends ZipEntry> en = zf.entries();
        while (en.hasMoreElements()) {
            ZipEntry entry = en.nextElement();
            if (entry == null || entry.isDirectory()) continue;
            String name = entry.getName();
            if (name == null || isJunkEntry(name)) continue;
            if (!FileUtils.isImageFile(baseName(name))) continue;
            images.add(entry);
        }
        Collections.sort(images, new Comparator<ZipEntry>() {
            @Override
            public int compare(ZipEntry a, ZipEntry b) {
                return FileUtils.compareNameNatural(normalizePath(a.getName()),
                        normalizePath(b.getName()));
            }
        });
        return images;
    }

    private static String normalizePath(String name) {
        return name == null ? "" : name.replace('\\', '/');
    }

    /** 跳过 macOS 资源叉、NAS 缩略图、隐藏目录等非漫画内容 */
    private static boolean isJunkEntry(String name) {
        String[] segments = normalizePath(name).split("/");
        for (String seg : segments) {
            if (seg.isEmpty()) continue;
            if (seg.startsWith(".")) return true;
            if (seg.equalsIgnoreCase("__MACOSX")) return true;
            String lower = seg.toLowerCase(Locale.US);
            if (lower.startsWith("@eadir") || lower.startsWith("#recycle")
                    || lower.startsWith("$recycle.bin")) {
                return true;
            }
        }
        return false;
    }

    private static String baseName(String name) {
        String n = normalizePath(name);
        int slash = n.lastIndexOf('/');
        return slash >= 0 ? n.substring(slash + 1) : n;
    }

    /** 输出文件名清洗：只保留最后一段、替换非法字符、限制长度，避免路径穿越与超长文件名 */
    private static String safeFileName(String base) {
        if (base == null || base.isEmpty()) return "page";
        String name = base;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot).toLowerCase(Locale.US) : "";
        stem = stem.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (stem.length() > 80) stem = stem.substring(0, 80);
        if (stem.isEmpty()) stem = "page";
        return stem + ext;
    }

    private static String imageExt(String base) {
        String lower = base == null ? "" : base.toLowerCase(Locale.US);
        int dot = lower.lastIndexOf('.');
        if (dot <= 0) return ".img";
        String ext = lower.substring(dot);
        // 只接受纯字母数字扩展名，避免奇怪字符进入缓存文件名
        if (ext.length() < 2 || ext.length() > 6) return ".img";
        for (int i = 1; i < ext.length(); i++) {
            char c = ext.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9'))) return ".img";
        }
        return ext;
    }

    private static File findCover(File coverDir, String id) {
        if (!coverDir.isDirectory()) return null;
        File[] files = coverDir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (f == null || !f.isFile()) continue;
            String n = f.getName();
            if (n.startsWith(id + ".") && !n.endsWith(PART_SUFFIX)) return f;
        }
        return null;
    }

    /** 把 zip 条目流式复制到目标文件；失败（如加密 / 损坏条目）返回 false */
    private static boolean copyEntry(ZipFile zf, ZipEntry entry, File out) {
        InputStream in = null;
        OutputStream os = null;
        try {
            in = new BufferedInputStream(zf.getInputStream(entry), BUFFER_SIZE);
            os = new BufferedOutputStream(new FileOutputStream(out), BUFFER_SIZE);
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) != -1) {
                os.write(buf, 0, n);
            }
            os.flush();
            return true;
        } catch (Exception e) {
            Log.w(TAG, "读取压缩包条目失败: " + entry.getName() + " (" + e.getMessage() + ")");
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            return false;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
            if (os != null) {
                try {
                    os.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static void touch(File f) {
        //noinspection ResultOfMethodCallIgnored
        f.setLastModified(System.currentTimeMillis());
    }

    private static long dirSize(File dir) {
        if (dir == null) return 0L;
        if (dir.isFile()) return dir.length();
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long sum = 0L;
        for (File f : files) {
            if (f != null) sum += dirSize(f);
        }
        return sum;
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] files = f.listFiles();
            if (files != null) {
                for (File child : files) {
                    deleteRecursively(child);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
