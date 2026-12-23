package com.comicreader.utils;

import android.graphics.Bitmap;

import androidx.annotation.NonNull;

import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool;
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation;

import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * 无依赖的模糊变换：先缩放到固定极小工作分辨率再对缩略图做可分离盒式模糊（StackBlur），
 * 避免引入第三方库。配合 Glide 使用，作用于漫画/书架缩略图。
 *
 * 性能要点（切换书架卡顿的根因修复）：
 *  - 模糊只在「长边固定上限」的极小图上进行，开销与源图尺寸无关、恒定且极小；
 *    上屏时由 ImageView 平滑放大，视觉观感与在大图上模糊一致。
 *  - 复用 dv 查找表，避免每次变换都分配大数组造成的 GC 抖动（批量加载时尤其明显）。
 */
public class BlurTransformation extends BitmapTransformation {
    private static final String ID = "com.comicreader.utils.BlurTransformation";
    private static final byte[] ID_BYTES = ID.getBytes(CHARSET);

    // 模糊查找表缓存：key = divsum，避免每次变换重新分配 256*divsum 的 int 数组
    private static final Map<Integer, int[]> DV_CACHE = new HashMap<>();

    private final int maxSide;   // 工作图长边上限（px）：越小越快，观感越柔和
    private final int radiusDiv; // 模糊半径 = 工作图短边 / radiusDiv

    // 预置档位（参数为 maxSide, radiusDiv）：实例不可变，可复用以命中 Glide 缓存
    // maxSide越大越清晰 radiusDiv越大越清晰
    public static final BlurTransformation LIGHT = new BlurTransformation(80, 40); // 轻度模糊
    public static final BlurTransformation HEAVY = new BlurTransformation(20, 10);  // 重度模糊

    public BlurTransformation() {
        // 长边 50px、半径约为短边的 1/10：模糊更弱、细节更清晰，开销仍极小
        this(50, 10);
    }

    public BlurTransformation(int maxSide, int radiusDiv) {
        this.maxSide = Math.max(8, maxSide);
        this.radiusDiv = Math.max(1, radiusDiv);
    }

    @NonNull
    @Override
    protected Bitmap transform(@NonNull BitmapPool pool, @NonNull Bitmap toTransform,
                               int outWidth, int outHeight) {
        int w = toTransform.getWidth();
        int h = toTransform.getHeight();
        if (w <= 0 || h <= 0) return toTransform;

        // 等比缩放到固定极小工作分辨率（长边 maxSide），模糊开销恒定
        int sw, sh;
        if (w >= h) {
            sw = Math.min(w, maxSide);
            sh = Math.max(1, sw * h / w);
        } else {
            sh = Math.min(h, maxSide);
            sw = Math.max(1, sh * w / h);
        }
        // 缩放到小尺寸再模糊：性能更好且视觉更柔和（放大后自然模糊）
        Bitmap sampled = Bitmap.createScaledBitmap(toTransform, sw, sh, true);
        int radius = Math.max(1, Math.min(sw, sh) / radiusDiv);
        return fastBlur(sampled, radius);
    }

    /** 经典 StackBlur（盒式模糊，可分离），就地处理并返回同一 Bitmap。 */
    private static Bitmap fastBlur(Bitmap bmp, int radius) {
        if (radius < 1 || bmp == null) return bmp;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int[] pix = new int[w * h];
        bmp.getPixels(pix, 0, w, 0, 0, w, h);

        int wm = w - 1;
        int hm = h - 1;
        int wh = w * h;
        int div = radius + radius + 1;
        int[] r = new int[wh];
        int[] g = new int[wh];
        int[] b = new int[wh];
        int rsum, gsum, bsum, x, y, i, p, yp, yi, yw;
        int[] vmin = new int[Math.max(w, h)];

        int divsum = (div + 1) >> 1;
        divsum *= divsum;
        int[] dv = getDv(divsum);

        yw = yi = 0;
        int[][] stack = new int[div][3];
        int stackpointer;
        int stackstart;
        int[] sir;
        int rbs;
        int r1 = radius + 1;
        int routsum, goutsum, boutsum;
        int rinsum, ginsum, binsum;

        for (y = 0; y < h; y++) {
            rinsum = ginsum = binsum = routsum = goutsum = boutsum = rsum = gsum = bsum = 0;
            for (i = -radius; i <= radius; i++) {
                p = pix[yi + Math.min(wm, Math.max(i, 0))];
                sir = stack[i + radius];
                sir[0] = (p & 0xff0000) >> 16;
                sir[1] = (p & 0x00ff00) >> 8;
                sir[2] = (p & 0x0000ff);
                rbs = r1 - Math.abs(i);
                rsum += sir[0] * rbs;
                gsum += sir[1] * rbs;
                bsum += sir[2] * rbs;
                if (i > 0) {
                    rinsum += sir[0];
                    ginsum += sir[1];
                    binsum += sir[2];
                } else {
                    routsum += sir[0];
                    goutsum += sir[1];
                    boutsum += sir[2];
                }
            }
            stackpointer = radius;

            for (x = 0; x < w; x++) {
                r[yi] = dv[rsum];
                g[yi] = dv[gsum];
                b[yi] = dv[bsum];
                rsum -= routsum;
                gsum -= goutsum;
                bsum -= boutsum;

                stackstart = stackpointer - radius + div;
                sir = stack[stackstart % div];
                routsum -= sir[0];
                goutsum -= sir[1];
                boutsum -= sir[2];

                if (y == 0) {
                    vmin[x] = Math.min(x + radius + 1, wm);
                }
                p = pix[yw + vmin[x]];
                sir[0] = (p & 0xff0000) >> 16;
                sir[1] = (p & 0x00ff00) >> 8;
                sir[2] = (p & 0x0000ff);
                rinsum += sir[0];
                ginsum += sir[1];
                binsum += sir[2];
                rsum += rinsum;
                gsum += ginsum;
                bsum += binsum;

                stackpointer = (stackpointer + 1) % div;
                sir = stack[stackpointer % div];
                routsum += sir[0];
                goutsum += sir[1];
                boutsum += sir[2];

                rinsum -= sir[0];
                ginsum -= sir[1];
                binsum -= sir[2];
                yi++;
            }
            yw += w;
        }

        for (x = 0; x < w; x++) {
            rinsum = ginsum = binsum = routsum = goutsum = boutsum = rsum = gsum = bsum = 0;
            yp = -radius * w;
            for (i = -radius; i <= radius; i++) {
                yi = Math.max(0, yp) + x;
                sir = stack[i + radius];
                sir[0] = r[yi];
                sir[1] = g[yi];
                sir[2] = b[yi];
                rbs = r1 - Math.abs(i);
                rsum += sir[0] * rbs;
                gsum += sir[1] * rbs;
                bsum += sir[2] * rbs;
                if (i > 0) {
                    rinsum += sir[0];
                    ginsum += sir[1];
                    binsum += sir[2];
                } else {
                    routsum += sir[0];
                    goutsum += sir[1];
                    boutsum += sir[2];
                }
                if (i < hm) {
                    yp += w;
                }
            }
            yi = x;
            stackpointer = radius;
            for (y = 0; y < h; y++) {
                pix[yi] = (0xff000000 & pix[yi]) | (dv[rsum] << 16) | (dv[gsum] << 8) | dv[bsum];
                rsum -= routsum;
                gsum -= goutsum;
                bsum -= boutsum;

                stackstart = stackpointer - radius + div;
                sir = stack[stackstart % div];
                routsum -= sir[0];
                goutsum -= sir[1];
                boutsum -= sir[2];

                if (x == 0) {
                    vmin[y] = Math.min(y + r1, hm) * w;
                }
                p = x + vmin[y];
                sir[0] = r[p];
                sir[1] = g[p];
                sir[2] = b[p];
                rinsum += sir[0];
                ginsum += sir[1];
                binsum += sir[2];
                rsum += rinsum;
                gsum += ginsum;
                bsum += binsum;

                stackpointer = (stackpointer + 1) % div;
                sir = stack[stackpointer % div];
                routsum += sir[0];
                goutsum += sir[1];
                boutsum += sir[2];

                rinsum -= sir[0];
                ginsum -= sir[1];
                binsum -= sir[2];
                yi += w;
            }
        }

        bmp.setPixels(pix, 0, w, 0, 0, w, h);
        return bmp;
    }

    /** 复用 dv 查找表，避免每次变换分配大数组（批量加载时显著减少 GC 抖动）。 */
    private static int[] getDv(int divsum) {
        synchronized (DV_CACHE) {
            int[] cached = DV_CACHE.get(divsum);
            if (cached != null) return cached;
            int[] dv = new int[256 * divsum];
            for (int i = 0; i < dv.length; i++) {
                dv[i] = (i / divsum);
            }
            DV_CACHE.put(divsum, dv);
            return dv;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        BlurTransformation that = (BlurTransformation) o;
        return maxSide == that.maxSide && radiusDiv == that.radiusDiv;
    }

    @Override
    public int hashCode() {
        int result = maxSide;
        result = 31 * result + radiusDiv;
        return result;
    }

    @Override
    public void updateDiskCacheKey(@NonNull MessageDigest messageDigest) {
        messageDigest.update(ID_BYTES);
        messageDigest.update(String.valueOf(maxSide).getBytes(CHARSET));
        messageDigest.update(String.valueOf(radiusDiv).getBytes(CHARSET));
    }
}
