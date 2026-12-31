package com.comicreader.models;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import com.comicreader.utils.FileUtils;
import com.comicreader.utils.ZipComicExtractor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class Comic {
    private static final String TAG = "Comic";
    private String id;          // 唯一标识符
    private String title;
    private String path;
    private List<String> imagePaths;
    private int lastReadPage;
    private String coverPath;
    private long lastReadTime; // 最后阅读时间（时间戳）
    private boolean isFavorite; // 是否被收藏
    private boolean isPdf; // 是否为PDF文件
    private boolean isEpub; // 是否为 EPUB 文件
    private boolean isMobi; // 是否为 MOBI/AZW3 文件
    private boolean isZip; // 是否为 .zip / .cbz 漫画压缩包
    private int pdfPageCount; // PDF文件的页数
    private int ebookPageCount = -1; // 电子书章节数，-1 表示未加载
    private String shelfId;    // 所属书架ID（null表示在首页）
    private Context context;   // 保存context引用用于懒加载
    private boolean contentLoaded = false; // 标记是否已加载内容

    public Comic(String path, Context context) {
        // 基于文件路径生成一致的ID，而不是每次都生成新的UUID
        this.id = generateIdFromPath(path);
        this.path = path;
        this.context = context;
        File file = new File(path);
        this.isPdf = file.isFile() && path.toLowerCase().endsWith(".pdf");
        this.isEpub = file.isFile() && FileUtils.isEpubFile(path);
        this.isMobi = file.isFile() && FileUtils.isMobiFile(path);
        this.isZip = file.isFile() && ZipComicExtractor.isZipComicFile(path);
        this.title = file.getName();
        this.imagePaths = null; // 懒加载
        this.lastReadPage = 0;
        this.isFavorite = false;
        this.pdfPageCount = -1; // -1 表示未初始化
        this.coverPath = null;
        this.contentLoaded = false;
    }

    /**
     * 确保内容已加载，懒加载模式
     * 只有当真正需要 imagePaths/coverPath/pdfPageCount 时才扫描文件系统
     */
    private void ensureContentLoaded() {
        if (contentLoaded) return;
        contentLoaded = true;

        if (imagePaths == null) {
            imagePaths = new ArrayList<>();
        }

        if (isPdf) {
            // PDF文件 - 合并封面生成和页数获取，只打开一次PDF
            imagePaths.add(path);
            if (context != null) {
                loadPdfInfo(path);
            }
            if (pdfPageCount <= 0) {
                pdfPageCount = 10;
            }
        } else if (isEpub || isMobi) {
            // 电子书文件 - 文件路径作为内容引用
            imagePaths.add(path);
            if (context != null) {
                loadEbookInfo(path);
            }
        } else if (isZip) {
            // 压缩包漫画 - 后台自动解压后的真实图片目录
            loadZipContent();
        } else {
            // 图片文件夹 - 仅当 imagePaths 为空时才扫描；优先命中缓存，避免每次切书架/刷新都整目录 listFiles + 排序
            if (imagePaths.isEmpty()) {
                File directory = new File(path);
                if (directory.isDirectory()) {
                    List<String> cached = readImageListCache(directory);
                    if (cached != null && !cached.isEmpty()) {
                        imagePaths.addAll(cached);
                        if (coverPath == null) {
                            coverPath = imagePaths.get(0);
                        }
                    } else {
                        loadContentFromDisk();
                        if (!imagePaths.isEmpty()) {
                            writeImageListCache(directory, imagePaths);
                        }
                    }
                } else {
                    loadContentFromDisk();
                }
            }
        }
    }

    /**
     * 一次性加载PDF封面和页数，只打开一次PDF文件
     */
    private void loadPdfInfo(String pdfPath) {
        try {
            File pdfFile = new File(pdfPath);
            if (!pdfFile.exists()) return;

            ParcelFileDescriptor fileDescriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer renderer = new PdfRenderer(fileDescriptor);

            // 获取页数
            pdfPageCount = renderer.getPageCount();

            // 生成封面（如果还没有缓存的话）
            if (renderer.getPageCount() > 0) {
                File cacheDir = context.getCacheDir();
                String coverFileName = "pdf_cover_" + pdfFile.hashCode() + ".jpg";
                File coverFile = new File(cacheDir, coverFileName);

                if (!coverFile.exists()) {
                    PdfRenderer.Page page = renderer.openPage(0);
                    int width = 300;
                    int height = (int) (page.getHeight() * (width / (float) page.getWidth()));
                    Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    FileOutputStream outputStream = new FileOutputStream(coverFile);
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 80, outputStream);
                    outputStream.flush();
                    outputStream.close();
                    bitmap.recycle();
                    page.close();
                }
                coverPath = coverFile.getAbsolutePath();
            }

            renderer.close();
            fileDescriptor.close();
        } catch (Exception e) {
            Log.i(TAG, "Comic: 加载PDF信息失败: " + e.getMessage());
        }
    }

    /**
     * 加载电子书封面和章节数，生成封面缓存。
     * 若缓存不存在，则调用 EbookCoverExtractor 快速提取封面。
     * 注意：此方法在后台线程（loadComicsInBackground）中执行，可以做 I/O。
     */
    private void loadEbookInfo(String ebookPath) {
        try {
            File ebookFile = new File(ebookPath);
            if (!ebookFile.exists()) return;

            // 先检查缓存（排除空文件/损坏文件）
            File cacheDir = context.getCacheDir();
            String coverFileName = getEbookCoverFileName(ebookPath);
            File coverFile = new File(cacheDir, coverFileName);
            if (coverFile.exists() && coverFile.length() > 0) {
                coverPath = coverFile.getAbsolutePath();
                return;
            }
            // 删除旧的空/损坏缓存文件
            if (coverFile.exists()) {
                coverFile.delete();
            }

            // 缓存不存在时，调用快速封面提取器
            String extracted = com.comicreader.utils.EbookCoverExtractor.extractCover(context, ebookPath);
            if (extracted != null) {
                coverPath = extracted;
            }
        } catch (Exception e) {
            Log.i(TAG, "Comic: 加载电子书信息失败: " + e.getMessage());
        }
    }

    /**
     * 获取电子书封面缓存文件名
     */
    public String getEbookCoverFileName(String path) {
        String prefix = FileUtils.isEpubFile(path) ? "epub_cover_" : "mobi_cover_";
        return prefix + Math.abs(new File(path).getAbsolutePath().hashCode()) + ".jpg";
    }

    /**
     * 获取电子书内容缓存文件名
     */
    public String getEbookContentPath(String path) {
        String prefix = FileUtils.isEpubFile(path) ? "epub_content_" : "mobi_content_";
        return prefix + Math.abs(new File(path).getAbsolutePath().hashCode()) + ".json";
    }

    private void loadContentFromDisk() {
        // 加载图片文件夹内容
        File directory = new File(path);
        File[] files = directory.listFiles();

        if (files != null) {
            for (File file : files) {
                // 只加载当前目录下的图片文件，不递归子目录
                if (!file.isDirectory() && FileUtils.isImageFile(file.getName())) {
                    imagePaths.add(file.getAbsolutePath());
                }
            }

            // 按文件名自然排序（统一走 FileUtils.compareNameNatural）：
            // 数字段按数值比较，且同前缀的系列各自聚在一起——
            // 不会再出现「001 / B1 / 002 / B2」这种把系列打散的交错顺序。
            Collections.sort(imagePaths, new Comparator<String>() {
                @Override
                public int compare(String s1, String s2) {
                    return FileUtils.compareNameNatural(
                            new File(s1).getName(), new File(s2).getName());
                }
            });

            // 设置封面为第一张图片
            if (!imagePaths.isEmpty()) {
                coverPath = imagePaths.get(0);
            }
        }
    }

    /**
     * 加载压缩包漫画的页面列表：页面来自内部缓存目录 cacheDir/zip_comic/<id>/。
     * <p>解压是重 IO，绝不在主线程同步做：若在主线程且缓存尚未就绪，直接返回空列表
     * 且不置 {@code contentLoaded}，等调用方（ReaderActivity / 后台预热）解压完成后再读取。
     * 缓存目录里的页名带 {@code 0001_} 顺序前缀，按自然序排列即包内原顺序。</p>
     */
    private void loadZipContent() {
        if (context == null) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
                && ZipComicExtractor.cachedDir(context, path) == null) {
            contentLoaded = false;
            return;
        }
        File dir = ZipComicExtractor.extract(context, path);
        if (dir == null) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        List<String> pages = new ArrayList<>();
        for (File f : files) {
            if (f != null && f.isFile() && FileUtils.isImageFile(f.getName())) {
                pages.add(f.getAbsolutePath());
            }
        }
        Collections.sort(pages, new Comparator<String>() {
            @Override
            public int compare(String s1, String s2) {
                return FileUtils.compareNameNatural(
                        new File(s1).getName(), new File(s2).getName());
            }
        });
        imagePaths.addAll(pages);
        if (!imagePaths.isEmpty()) {
            coverPath = imagePaths.get(0);
        }
    }

    /**
     * 图片文件夹图片列表缓存：避免每次切书架/刷新都整目录 listFiles + 排序。
     * 以「目录绝对路径 + 目录 lastModified」为 key 存到 cache 目录（JSON：mtime + 排序后的图片路径列表）。
     * 目录内容变动（增删图片）会改变 lastModified，缓存自动失效后重新扫描。
     */
    private File getImageListCacheFile(String dirAbsPath) {
        if (context == null) return null;
        File cacheDir = context.getCacheDir();
        // 前缀带版本号：排序 / 过滤规则变更时（imglist_ → imglist2_ → imglist3_ → imglist4_）
        // 旧缓存自然失效，避免升级后仍沿用旧结果。
        // imglist3_：自然排序改为 Windows 式「符号 < 数字 < 字母」（数字排到英文字母前面）后必须提版本，
        // 否则目录 mtime 未变、缓存仍然命中，页序看起来「没生效」。
        // imglist4_：开始过滤系统 / 隐藏 / 元数据文件（macOS 的 ._xxx.jpg、.DS_Store 等），
        // 这类文件当初被当成漫画页收进了缓存，必须提版本让缓存重扫，否则仍会拿旧列表当封面。
        return new File(cacheDir, "imglist4_" + Math.abs(dirAbsPath.hashCode()) + ".json");
    }

    private List<String> readImageListCache(File directory) {
        File f = getImageListCacheFile(directory.getAbsolutePath());
        if (f == null || !f.exists()) return null;
        try {
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new FileReader(f));
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            JSONObject obj = new JSONObject(sb.toString());
            long mtime = obj.optLong("mtime", -1);
            if (mtime != directory.lastModified()) return null; // 目录已变动，缓存失效
            JSONArray arr = obj.optJSONArray("paths");
            if (arr == null) return null;
            List<String> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                list.add(arr.getString(i));
            }
            return list;
        } catch (Exception e) {
            return null;
        }
    }

    private void writeImageListCache(File directory, List<String> paths) {
        File f = getImageListCacheFile(directory.getAbsolutePath());
        if (f == null) return;
        try {
            JSONObject obj = new JSONObject();
            obj.put("mtime", directory.lastModified());
            JSONArray arr = new JSONArray();
            for (String p : paths) arr.put(p);
            obj.put("paths", arr);
            FileWriter fw = new FileWriter(f);
            fw.write(obj.toString());
            fw.close();
        } catch (Exception e) {
            // 缓存写入失败不影响主流程
        }
    }

    /**
     * 让图片列表缓存失效（删除页面后调用）。
     * 正常情况删除文件会改变目录 lastModified，缓存读取时自校验就会失效；
     * 但个别 ROM 的目录 mtime 更新时机不可靠，这里显式删掉缓存兜底，
     * 避免重进阅读页时又拿回「含已删页面」的旧列表。
     */
    public void invalidateImageListCache() {
        File f = getImageListCacheFile(path);
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private void loadFilesFromDirectory(File directory) {
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    // 递归加载子目录
                    loadFilesFromDirectory(file);
                } else if (FileUtils.isImageFile(file.getName())) {
                    imagePaths.add(file.getAbsolutePath());
                }
                // PDF文件在这里被忽略，不会被添加到图片文件夹中
            }
        }
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getPath() {
        return path;
    }

    public int getLastReadPage() {
        return lastReadPage;
    }

    public void setLastReadPage(int lastReadPage) {
        this.lastReadPage = lastReadPage;
    }

    public List<String> getImagePaths() {
        ensureContentLoaded();
        return imagePaths;
    }

    public String getCoverPath() {
        ensureContentLoaded();
        return coverPath;
    }

    public String getShelfId() {
        return shelfId;
    }

    public void setShelfId(String shelfId) {
        this.shelfId = shelfId;
    }

    public int getTotalPages() {
        ensureContentLoaded();
        if (isPdf) {
            int pages = pdfPageCount > 0 ? pdfPageCount : 10;
            return pages;
        }
        if (isEpub || isMobi) {
            return ebookPageCount > 0 ? ebookPageCount : 1;
        }
        return imagePaths != null ? imagePaths.size() : 0;
    }

    /**
     * 取总页数，但<b>绝不触发内容加载</b>（不扫目录、不写图片列表缓存、不填充 imagePaths）。
     * <p><b>为什么必须有它</b>：适配器重建混排顺序时（{@code ComicAdapter.rebuildOrder}）要为
     * <b>每一本</b>漫画取一个排序用的页数键。若走 {@link #getTotalPages()}，尚未加载的漫画会逐个
     * 触发 {@link #ensureContentLoaded()} —— 目录 {@code listFiles} + 图片列表 JSON 序列化写盘，
     * 一个 213 本的书架切过来这一串全压在<b>主线程</b>（实测直接卡死：AppScout 3.4s、丢 487 帧，
     * 用户看到的现象就是「切换书架失败」）。</p>
     * <p>正常路径下内容已由 {@code MainActivity.loadComicsInBackground} 在<b>后台线程</b>预热好，
     * 这里只是兜底：保证主线程永远不会因为取一个排序键而做文件 I/O。
     * 拿不到时返回 0 —— 只影响「按页数排序」的名次，名称 / 时间排序完全不受影响。</p>
     */
    public int getTotalPagesCached() {
        if (contentLoaded) return getTotalPages(); // 已加载：ensureContentLoaded 会立即返回，无额外开销
        if (isPdf) return pdfPageCount > 0 ? pdfPageCount : 10;
        if (isEpub || isMobi) return ebookPageCount > 0 ? ebookPageCount : 1;
        return imagePaths != null ? imagePaths.size() : 0;
    }

    /**
     * 生成PDF文件的封面图片
     * @param context Context对象
     * @param pdfPath PDF文件路径
     * @return 生成的封面图片路径，如果生成失败返回null
     */
    private String generatePdfCover(Context context, String pdfPath) {
        try {
            File pdfFile = new File(pdfPath);
            if (!pdfFile.exists()) {
                Log.i(TAG, "Comic: PDF文件不存在: " + pdfPath);
                return null;
            }

            // 创建临时文件来保存封面图片
            File cacheDir = context.getCacheDir();
            String coverFileName = "pdf_cover_" + pdfFile.hashCode() + ".jpg";
            File coverFile = new File(cacheDir, coverFileName);

            // 如果封面文件已经存在，直接返回
            if (coverFile.exists()) {
                Log.i(TAG, "Comic: PDF封面已存在: " + coverFile.getAbsolutePath());
                return coverFile.getAbsolutePath();
            }

            // 使用PdfRenderer渲染第一页
            ParcelFileDescriptor fileDescriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer pdfRenderer = new PdfRenderer(fileDescriptor);

            if (pdfRenderer.getPageCount() > 0) {
                // 打开第一页
                PdfRenderer.Page page = pdfRenderer.openPage(0);

                // 创建位图，使用合适的尺寸
                int width = 300; // 封面宽度
                int height = (int) (page.getHeight() * (width / (float) page.getWidth()));
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);

                // 渲染页面到位图
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);

                // 保存位图到文件
                FileOutputStream outputStream = new FileOutputStream(coverFile);
                bitmap.compress(Bitmap.CompressFormat.JPEG, 80, outputStream);
                outputStream.flush();
                outputStream.close();

                // 清理资源
                bitmap.recycle();
                page.close();

                Log.i(TAG, "Comic: 成功生成PDF封面: " + coverFile.getAbsolutePath());
                return coverFile.getAbsolutePath();
            }

            // 清理资源
            pdfRenderer.close();
            fileDescriptor.close();

        } catch (Exception e) {
            Log.e(TAG, "生成PDF封面失败", e);
        }

        return null;
    }

    public boolean isPdf() {
        return isPdf;
    }

    public boolean isEpub() {
        return isEpub;
    }

    public boolean isMobi() {
        return isMobi;
    }

    public boolean isZip() {
        return isZip;
    }

    public void setZip(boolean zip) {
        isZip = zip;
    }

    /** 是否为电子书格式 (EPUB/MOBI) */
    public boolean isEbook() {
        return isEpub || isMobi;
    }

    public void setTotalPages(int totalPages) {
        if (totalPages > 0) {
            if (isPdf) {
                this.pdfPageCount = totalPages;
            } else if (isEpub || isMobi) {
                this.ebookPageCount = totalPages;
            }
        }
    }

    public void setCoverPath(String coverPath) {
        this.coverPath = coverPath;
    }

    public long getLastReadTime() {
        return lastReadTime;
    }

    public void setLastReadTime(long lastReadTime) {
        this.lastReadTime = lastReadTime;
    }

    public boolean isFavorite() {
        return isFavorite;
    }

    public void setFavorite(boolean favorite) {
        isFavorite = favorite;
    }

    /**
     * 获取PDF文件的实际页数
     * @param context Context对象
     * @param pdfPath PDF文件路径
     * @return PDF文件的实际页数，如果获取失败返回0
     */
    private int getActualPdfPageCount(Context context, String pdfPath) {
        try {
            File pdfFile = new File(pdfPath);
            if (!pdfFile.exists()) {
                Log.i(TAG, "Comic: PDF文件不存在: " + pdfPath);
                return 0;
            }

            ParcelFileDescriptor fileDescriptor = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer pdfRenderer = new PdfRenderer(fileDescriptor);

            int pageCount = pdfRenderer.getPageCount();
            Log.i(TAG, "Comic: 获取PDF实际页数: " + pageCount + ", 路径: " + pdfPath);

            // 清理资源
            pdfRenderer.close();
            fileDescriptor.close();

            return pageCount;
        } catch (Exception e) {
            Log.e(TAG, "获取PDF页数失败", e);
            return 0;
        }
    }

    public String getProgressText() {
        int totalPages = getTotalPages();
        if (totalPages > 0) {
            int currentPage = Math.min(lastReadPage, totalPages - 1);
            int progress = Math.min(100, (int) ((float) currentPage / Math.max(1, totalPages - 1) * 100));
            if (isEpub || isMobi) {
                return String.format("已读 %d%%\n共%d章", progress, totalPages);
            }
            return String.format("已读 %d%%\n共%d页", progress, totalPages);
        }
        return "未读\n共0页";
    }

    // 基于文件路径生成一致的ID
    private String generateIdFromPath(String path) {
        // 使用路径的哈希码生成ID，确保相同路径生成相同ID
        return "comic_" + Math.abs(path.hashCode());
    }
}