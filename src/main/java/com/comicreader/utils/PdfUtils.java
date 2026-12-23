package com.comicreader.utils;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * PDF 工具箱核心实现 —— 全部基于 Android 原生 API，零第三方依赖。
 * - 图片→PDF：PdfDocument 逐图成页（顺序由调用方决定）
 * - PDF 合并：PdfRenderer 逐页渲染后按顺序写入新文档
 * - PDF→图片 / 拆分：PdfRenderer 逐页渲染为位图（漫画 PDF 本质为位图，无损且最稳）
 *
 * 输出命名规则（见需求）：
 *  - 图片→PDF / 合并：{文件夹名}_{第一个文件名}_{最后一个文件名}.pdf
 *  - PDF→图片：生成 {文件名} 文件夹，内部每页 {文件名}_0001.png …
 *  - 所有生成文件若已存在，自动改为 “原名 (1)” 并提示用户
 *
 * 调用方需在后台线程执行本类方法，并通过 PdfTaskListener 回调切回 UI 线程。
 */
public final class PdfUtils {

    public static final int TYPE_IMG_TO_PDF = 0;
    public static final int TYPE_MERGE_PDF = 1;
    public static final int TYPE_PDF_TO_IMG = 2;
    public static final int TYPE_SPLIT_PDF = 3;

    public interface PdfTaskListener {
        void onProgress(int current, int total);

        void onFinished(List<File> outputs);

        void onError(String error);
    }

    private PdfUtils() {
    }

    /** 输出目录：优先 /Download/ComicReader，失败回退到应用私有 Download */
    public static File getOutputDir(Context ctx) {
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "ComicReader");
        if (!dir.exists() && !dir.mkdirs()) {
            File fallback = new File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ComicReader");
            fallback.mkdirs();
            return fallback;
        }
        return dir;
    }

    /** 文件展示名（去除列取失败时兜底）。
     *  同时支持 content://（系统选择器 / 文档提供器）与 file://（本应用文件浏览器回传的绝对路径）。 */
    public static String getDisplayName(Context ctx, Uri uri) {
        String name = null;
        String scheme = uri.getScheme();
        if ("file".equalsIgnoreCase(scheme)) {
            // 文件浏览器回传的 file:// 路径：直接从路径取文件名
            String p = uri.getPath();
            if (p != null) {
                int slash = p.lastIndexOf('/');
                name = slash >= 0 ? p.substring(slash + 1) : p;
            }
        } else {
            try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) name = c.getString(idx);
                }
            } catch (Exception ignore) {
            }
        }
        if (name == null || name.isEmpty()) name = "file_" + System.currentTimeMillis();
        return name;
    }

    // ===================== 命名规则 =====================

    /** 图片→PDF / 合并：{文件夹名}_{第一个文件名}_{最后一个文件名}（无扩展名） */
    private static String buildComboName(Context ctx, List<Uri> uris) {
        if (uris.isEmpty()) return "合并文件";
        String folder = getParentFolderName(ctx, uris.get(0));
        String first = stripExt(getDisplayName(ctx, uris.get(0)));
        String last = stripExt(getDisplayName(ctx, uris.get(uris.size() - 1)));
        String core = (folder != null && !folder.isEmpty() ? folder + "_" : "") + first + "_" + last;
        return sanitizeFileName(core);
    }

    /** 根据用户选择的类型，返回「首选目标」文件/文件夹（用于存在性预检与提示） */
    public static File suggestTarget(Context ctx, int type, List<Uri> uris, File outDir) {
        if (type == TYPE_IMG_TO_PDF || type == TYPE_MERGE_PDF) {
            return new File(outDir, buildComboName(ctx, uris) + ".pdf");
        } else if (type == TYPE_PDF_TO_IMG || type == TYPE_SPLIT_PDF) {
            if (uris.isEmpty()) return new File(outDir, "output");
            String base = stripExt(getDisplayName(ctx, uris.get(0)));
            return new File(outDir, sanitizeFileName(base));
        }
        return new File(outDir, "output.pdf");
    }

    /** 文件名非法字符清洗 */
    private static String sanitizeFileName(String s) {
        if (s == null) s = "";
        return s.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /**
     * 若目标已存在，返回不冲突的新文件：依次尝试 "原名 (1)" / " (2)" …
     * 对文件夹同样有效（无扩展名时 ext 为空）。
     */
    public static File resolveNewFile(File desired) {
        if (!desired.exists()) return desired;
        File parent = desired.getParentFile();
        if (parent == null) parent = new File(".");
        String name = desired.getName();
        String base = name, ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            ext = name.substring(dot);
        }
        int n = 1;
        File cand;
        do {
            cand = new File(parent, base + " (" + n + ")" + ext);
            n++;
        } while (cand.exists());
        return cand;
    }

    // ===================== 路径 / 文件夹辅助 =====================

    /** 从 Uri 尽力解析出真实文件路径（file:// 或常见 content:// 文档提供器） */
    private static String getFilePath(Context ctx, Uri uri) {
        String scheme = uri.getScheme();
        if ("file".equalsIgnoreCase(scheme)) return uri.getPath();
        String auth = uri.getAuthority();
        if ("com.android.externalstorage.documents".equals(auth)) {
            String id = DocumentsContract.getDocumentId(uri);
            if (id != null) {
                if (id.startsWith("primary:")) {
                    return Environment.getExternalStorageDirectory() + "/" + id.substring("primary:".length());
                } else if (id.startsWith("raw:")) {
                    return id.substring("raw:".length());
                } else {
                    return new File(Environment.getExternalStorageDirectory(), id.replace(':', '/')).getPath();
                }
            }
        } else if ("com.android.providers.downloads.documents".equals(auth)) {
            String id = DocumentsContract.getDocumentId(uri);
            if (id != null) {
                if (id.startsWith("raw:")) return id.substring("raw:".length());
                try {
                    long lid = Long.parseLong(id);
                    String p = queryDataColumn(ctx, ContentUris.withAppendedId(
                            Uri.parse("content://downloads/public_downloads"), lid));
                    if (p != null) return p;
                } catch (NumberFormatException ignore) {
                }
                if (id.contains(":")) {
                    String p = queryDataColumn(ctx, Uri.parse("content://downloads/public_downloads/" + id.split(":")[1]));
                    if (p != null) return p;
                }
            }
        } else if ("com.android.providers.media.documents".equals(auth)) {
            String id = DocumentsContract.getDocumentId(uri);
            if (id != null) {
                String[] parts = id.split(":");
                String type = parts[0];
                Uri cUri = null;
                if ("image".equals(type)) cUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                else if ("video".equals(type)) cUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                else if ("audio".equals(type)) cUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                if (cUri != null && parts.length > 1) {
                    String p = queryDataColumn(ctx, cUri, parts[1]);
                    if (p != null) return p;
                }
            }
        }
        return queryDataColumn(ctx, uri);
    }

    private static String queryDataColumn(Context ctx, Uri uri) {
        return queryDataColumn(ctx, uri, null);
    }

    private static String queryDataColumn(Context ctx, Uri uri, String idSelection) {
        String[] proj = {"_data"};
        String sel = null;
        String[] selArgs = null;
        if (idSelection != null) {
            sel = "_id=?";
            selArgs = new String[]{idSelection};
        }
        try (Cursor c = ctx.getContentResolver().query(uri, proj, sel, selArgs, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex("_data");
                if (idx >= 0) {
                    String p = c.getString(idx);
                    if (p != null && !p.isEmpty()) return p;
                }
            }
        } catch (Exception ignore) {
        }
        return null;
    }

    /** 取源文件所在文件夹名（用于输出命名；无法解析时返回 null，命名时省略该项） */
    private static String getParentFolderName(Context ctx, Uri uri) {
        String path = getFilePath(ctx, uri);
        if (path == null) return null;
        File parent = new File(path).getParentFile();
        return parent != null ? parent.getName() : null;
    }

    /** 供排序页加载缩略图（图片类型），解码失败返回 null */
    public static Bitmap loadThumb(Context ctx, Uri uri, int maxDim) {
        try {
            return decodeSampled(ctx, uri, maxDim);
        } catch (Exception e) {
            return null;
        }
    }

    // ===================== 1. 图片 → PDF =====================
    public static void imagesToPdf(Context ctx, List<Uri> imageUris, File outDir, PdfTaskListener l) throws Exception {
        if (imageUris.isEmpty()) {
            l.onError("未选择图片");
            return;
        }
        int total = imageUris.size();
        PdfDocument doc = new PdfDocument();
        File outFile = resolveNewFile(new File(outDir, buildComboName(ctx, imageUris) + ".pdf"));
        int pageIndex = 1;
        for (Uri uri : imageUris) {
            Bitmap bmp = decodeSampled(ctx, uri, 2000);
            if (bmp != null) {
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(bmp.getWidth(), bmp.getHeight(), pageIndex).create();
                PdfDocument.Page page = doc.startPage(info);
                page.getCanvas().drawBitmap(bmp, 0, 0, null);
                doc.finishPage(page);
                bmp.recycle();
            }
            l.onProgress(pageIndex, total);
            pageIndex++;
        }
        writeDoc(doc, outFile);
        List<File> outs = new ArrayList<>();
        outs.add(outFile);
        l.onFinished(outs);
    }

    // ===================== 2. PDF 合并 =====================
    public static void mergePdfs(Context ctx, List<Uri> pdfUris, File outDir, PdfTaskListener l) throws Exception {
        if (pdfUris.isEmpty()) {
            l.onError("未选择 PDF");
            return;
        }
        int total = pdfUris.size();
        PdfDocument outDoc = new PdfDocument();
        File outFile = resolveNewFile(new File(outDir, buildComboName(ctx, pdfUris) + ".pdf"));
        int pageIndex = 1;
        for (Uri uri : pdfUris) {
            PdfRenderer renderer = openRenderer(ctx, uri);
            if (renderer == null) {
                l.onProgress(pageIndex, total);
                continue;
            }
            try {
                int count = renderer.getPageCount();
                for (int i = 0; i < count; i++) {
                    PdfRenderer.Page page = renderer.openPage(i);
                    Bitmap bmp = renderPage(page);
                    PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(bmp.getWidth(), bmp.getHeight(), pageIndex).create();
                    PdfDocument.Page outPage = outDoc.startPage(info);
                    outPage.getCanvas().drawBitmap(bmp, 0, 0, null);
                    outDoc.finishPage(outPage);
                    bmp.recycle();
                    page.close();
                    l.onProgress(pageIndex, total);
                    pageIndex++;
                }
            } finally {
                renderer.close();
            }
        }
        writeDoc(outDoc, outFile);
        List<File> outs = new ArrayList<>();
        outs.add(outFile);
        l.onFinished(outs);
    }

    // ===================== 3. PDF → 图片 =====================
    public static void pdfToImages(Context ctx, List<Uri> pdfUris, File outDir, PdfTaskListener l) throws Exception {
        int total = countAllPages(ctx, pdfUris);
        int pageIndex = 1;
        List<File> outs = new ArrayList<>();
        for (Uri uri : pdfUris) {
            String base = stripExt(getDisplayName(ctx, uri));
            File subDir = resolveNewFile(new File(outDir, sanitizeFileName(base)));
            subDir.mkdirs();
            String prefix = subDir.getName();
            PdfRenderer renderer = openRenderer(ctx, uri);
            if (renderer == null) continue;
            try {
                int count = renderer.getPageCount();
                for (int i = 0; i < count; i++) {
                    PdfRenderer.Page page = renderer.openPage(i);
                    Bitmap bmp = renderPage(page);
                    File img = resolveNewFile(new File(subDir,
                            String.format(Locale.ROOT, "%s_%04d.png", prefix, i + 1)));
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, new FileOutputStream(img));
                    bmp.recycle();
                    page.close();
                    outs.add(img);
                    l.onProgress(pageIndex, total);
                    pageIndex++;
                }
            } finally {
                renderer.close();
            }
        }
        l.onFinished(outs);
    }

    // ===================== 4. PDF 拆分 =====================
    public static void splitPdf(Context ctx, List<Uri> pdfUris, File outDir, PdfTaskListener l) throws Exception {
        int total = countAllPages(ctx, pdfUris);
        int pageIndex = 1;
        List<File> outs = new ArrayList<>();
        for (Uri uri : pdfUris) {
            String base = stripExt(getDisplayName(ctx, uri));
            File subDir = resolveNewFile(new File(outDir, sanitizeFileName(base)));
            subDir.mkdirs();
            String prefix = subDir.getName();
            PdfRenderer renderer = openRenderer(ctx, uri);
            if (renderer == null) continue;
            try {
                int count = renderer.getPageCount();
                for (int i = 0; i < count; i++) {
                    PdfRenderer.Page page = renderer.openPage(i);
                    Bitmap bmp = renderPage(page);
                    PdfDocument single = new PdfDocument();
                    PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(bmp.getWidth(), bmp.getHeight(), 1).create();
                    PdfDocument.Page outPage = single.startPage(info);
                    outPage.getCanvas().drawBitmap(bmp, 0, 0, null);
                    single.finishPage(outPage);
                    bmp.recycle();
                    page.close();
                    File out = resolveNewFile(new File(subDir,
                            String.format(Locale.ROOT, "%s-%d.pdf", prefix, i + 1)));
                    writeDoc(single, out);
                    outs.add(out);
                    l.onProgress(pageIndex, total);
                    pageIndex++;
                }
            } finally {
                renderer.close();
            }
        }
        l.onFinished(outs);
    }

    // ===================== 渲染尺寸上限（阅读器等调用方共用） =====================

    /**
     * 单张页面位图的单边上限（像素）。
     *
     * <p>注意：这不是清晰度的闸门，只是防 1:100 这类极端比例的兜底 —— 硬件加速绘制时
     * 框架对位图的真正检查只有下面的「总字节数」（RecordingCanvas.MAX_BITMAP_SIZE），
     * 超过 GPU 单纹理边长的位图由绘制层自动分块（tile）上载，单边大并不直接失败。</p>
     */
    public static final int MAX_PAGE_BITMAP_DIM = 32767;

    /**
     * 单张页面位图的绝对像素上限（≈88MB，ARGB_8888 每像素 4 字节）。
     *
     * <p>为什么必须封顶：硬件加速绘制时框架会用 RecordingCanvas.MAX_BITMAP_SIZE
     * （= max(ro.hwui.max_texture_allocation_size, 100MB)）拦掉过大的位图，
     * 一 setImageBitmap 就在 draw 阶段抛
     * "Canvas: trying to draw too large(xxxbytes) bitmap" 崩溃 —— 这是框架抛的，
     * 调用方的 try/catch 包不住，只能在“生成位图之前”把尺寸压下来。
     * 88MB 留足余量低于 100MB。</p>
     */
    public static final long MAX_PAGE_BITMAP_PIXELS = 22_000_000L;

    /**
     * 按“目标宽度”算 PDF 页的渲染尺寸，并钳进安全范围（等比收缩，不拉伸）。
     *
     * <p>PDF 页的宽高比完全由文件决定。长条页（扫描件、条漫导出的 PDF，1:20 以上很常见）
     * 若按“屏幕宽 × 质量倍率”当宽度、高度按比例算，字节数会过百 MB，一显示就崩。
     * 这里保持宽高比等比缩小。</p>
     *
     * <p>★钳制以「总字节数」为闸门，而不是单边边长：把高度钳到 4096 会让 1:20+ 的长条页
     * 宽度只剩 ~180px，显示时拉宽到屏宽就是 6 倍拉伸 —— 不崩了，但全是马赛克。
     * 字节预算取「绝对上限」与「进程堆的 1/4」中较小者：阅读器里同一时刻最多 2 张大页位图
     * 共存（当前显示 + 相邻预渲染/预绑定），2×(堆/4) = 堆/2，给 app 基线留足余量防 OOM。</p>
     *
     * <p>确定性很重要：同一个页面 + 同一个目标宽度必须每次算出完全一样的尺寸
     * （maxMemory 进程内恒定，不破坏确定性），否则预渲染写进缓存的位图会和前台渲染
     * 要的尺寸对不上，缓存永远不命中。</p>
     *
     * @param pageWidth   页面原始宽（PdfRenderer.Page#getWidth）
     * @param pageHeight  页面原始高（PdfRenderer.Page#getHeight）
     * @param targetWidth 期望渲染宽度（屏宽 × 质量倍率；双页模式取半屏宽 × 倍率）
     * @return int[]{width, height}，两维都 ≥ 1；入参非法时按 1 处理，不会返回 null
     */
    public static int[] fitPageBitmapSize(int pageWidth, int pageHeight, int targetWidth) {
        if (pageWidth <= 0) pageWidth = 1;
        if (pageHeight <= 0) pageHeight = 1;
        if (targetWidth < 1) targetWidth = 1;
        float scale = targetWidth / (float) pageWidth;

        // 上限①：单边 —— 只防极端比例的位数爆炸，不是清晰度闸门
        float longest = Math.max(pageWidth, pageHeight) * scale;
        if (longest > MAX_PAGE_BITMAP_DIM) {
            scale *= MAX_PAGE_BITMAP_DIM / longest;
        }

        // 上限②：总字节 —— 真正的闸门。绝对上限 88MB < 100MB 绘制硬限；
        // 同时不超过堆的 1/4（阅读器同一时刻最多 2 张大位图共存，防 OOM）。
        long budgetBytes = Math.min(MAX_PAGE_BITMAP_PIXELS * 4L,
                Runtime.getRuntime().maxMemory() / 4);
        double pixels = (double) pageWidth * pageHeight * scale * scale;
        double maxPixels = budgetBytes / 4.0;
        if (pixels > maxPixels) {
            scale *= (float) Math.sqrt(maxPixels / pixels);
        }

        int w = Math.max(1, Math.round(pageWidth * scale));
        int h = Math.max(1, Math.round(pageHeight * scale));
        return new int[]{w, h};
    }

    // ===================== 内部辅助 =====================

    private static int countAllPages(Context ctx, List<Uri> pdfUris) {
        int total = 0;
        for (Uri uri : pdfUris) {
            PdfRenderer r = openRenderer(ctx, uri);
            if (r == null) continue;
            try {
                total += r.getPageCount();
            } finally {
                r.close();
            }
        }
        return total;
    }

    private static PdfRenderer openRenderer(Context ctx, Uri uri) {
        try {
            ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) return null;
            return new PdfRenderer(pfd);
        } catch (Exception e) {
            return null;
        }
    }

    /** 渲染单页为位图，按 2x 提升清晰度，并在内存超限时自动降采样 */
    private static Bitmap renderPage(PdfRenderer.Page page) {
        int w = page.getWidth();
        int h = page.getHeight();
        float scale = 2.0f;
        while ((int) (w * scale) * (int) (h * scale) * 4 > 50_000_000 && scale > 0.5f) {
            scale -= 0.5f;
        }
        Bitmap bmp = Bitmap.createBitmap((int) (w * scale), (int) (h * scale), Bitmap.Config.ARGB_8888);
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        return bmp;
    }

    private static Bitmap decodeSampled(Context ctx, Uri uri, int maxDim) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        try (InputStream is = cr.openInputStream(uri)) {
            BitmapFactory.decodeStream(is, null, opts);
        }
        int w = opts.outWidth;
        int h = opts.outHeight;
        int inSample = 1;
        while (w / inSample > maxDim || h / inSample > maxDim) {
            inSample *= 2;
        }
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = inSample;
        try (InputStream is = cr.openInputStream(uri)) {
            return BitmapFactory.decodeStream(is, null, opts);
        }
    }

    private static void writeDoc(PdfDocument doc, File file) throws Exception {
        FileOutputStream fos = new FileOutputStream(file);
        doc.writeTo(fos);
        fos.close();
        doc.close();
    }
}
