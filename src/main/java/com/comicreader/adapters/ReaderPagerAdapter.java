package com.comicreader.adapters;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.target.Target;
import com.comicreader.models.Comic;
import com.comicreader.utils.PdfUtils;
import com.github.chrisbanes.photoview.OnMatrixChangedListener;
import com.github.chrisbanes.photoview.PhotoView;

import java.util.List;

/**
 * ViewPager2 适配器，用于单页模式
 * 每个页面是一个 PhotoView，支持缩放和滑动翻页
 */
public class ReaderPagerAdapter extends RecyclerView.Adapter<ReaderPagerAdapter.PageViewHolder> {

    public interface OnPageSelectedListener {
        void onPageSelected(int position);
    }

    public interface OnScaleChangedListener {
        void onScaleChanged(float scale);
    }

    private Context context;
    private Comic comic;
    private PdfRenderer pdfRenderer;
    private List<String> imagePaths;
    private int totalPages;
    private OnPageSelectedListener pageSelectedListener;
    private OnScaleChangedListener scaleChangedListener;

    // 页面位图缓存：离屏翻页命中缓存直接显示，避免重复渲染
    private final LruCache<Integer, Bitmap> pageCache;
    private final Handler mainHandler;

    public ReaderPagerAdapter(Context context, Comic comic, PdfRenderer pdfRenderer) {
        this.context = context;
        this.comic = comic;
        this.pdfRenderer = pdfRenderer;
        if (comic != null) {
            this.imagePaths = comic.getImagePaths();
            this.totalPages = comic.getTotalPages();
        }
        // 页面位图缓存：约 1/32 内存，最少 1MB
        int cacheSize = (int) (Runtime.getRuntime().maxMemory() / 32);
        this.pageCache = new LruCache<Integer, Bitmap>(Math.max(cacheSize, 1024 * 1024)) {
            @Override
            protected int sizeOf(Integer key, Bitmap bitmap) {
                return bitmap.getAllocationByteCount();
            }

            @Override
            protected void entryRemoved(boolean evicted, Integer key, Bitmap oldValue, Bitmap newValue) {
                if (evicted && oldValue != null && !oldValue.isRecycled()) {
                    oldValue.recycle();
                }
            }
        };
        this.mainHandler = new Handler(Looper.getMainLooper());
    }

    public void setOnPageSelectedListener(OnPageSelectedListener listener) {
        this.pageSelectedListener = listener;
    }

    /**
     * 页数发生变化（如「删除当前页」把某一页从磁盘删掉）后刷新数据源与总页数。
     * comic.getImagePaths() 返回的是同一个 List 实例，ReaderActivity 已就地 remove，
     * 这里重新取一次引用并同步 totalPages，再整体重绑，保证 getItemCount() 与真实页数一致。
     * <p>注意：pageCache 不在这里清理。图片漫画根本不用该缓存（只有 PDF 分支走它），
     * 而删除功能只对图片漫画开放，所以缓存必然是空的；若将来放开 PDF 删页，
     * 必须在「索引前移」之前先给当前显示的位图做一次引用保护再 evictAll，否则会用到已 recycle 的位图。</p>
     */
    public void refreshPages() {
        if (comic == null) return;
        this.imagePaths = comic.getImagePaths();
        this.totalPages = comic.getTotalPages();
        notifyDataSetChanged();
    }

    public void setOnScaleChangedListener(OnScaleChangedListener listener) {
        this.scaleChangedListener = listener;
    }

    @NonNull
    @Override
    public PageViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        PhotoView photoView = new PhotoView(context);
        photoView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        photoView.setScaleType(ImageView.ScaleType.FIT_CENTER);

        // [F] 与 setupPhotoViewScaleSettings() 一致的缩放范围：最小 80%（缩到原始显示尺寸的 80% 并保持）
        photoView.setMinimumScale(0.8f);
        photoView.setMediumScale(2.5f);
        photoView.setMaximumScale(5.0f);
        // [F] 禁用 PhotoView 内置双击缩放，避免与 ReaderActivity 双击放大逻辑叠加
        photoView.setOnDoubleTapListener(null);

        // 监听缩放变化，解决与 ViewPager2 的滑动冲突
        photoView.setOnMatrixChangeListener(new OnMatrixChangedListener() {
            @Override
            public void onMatrixChanged(RectF rect) {
                float scale = photoView.getScale();
                if (scaleChangedListener != null) {
                    scaleChangedListener.onScaleChanged(scale);
                }
            }
        });

        return new PageViewHolder(photoView);
    }

    @Override
    public void onBindViewHolder(@NonNull PageViewHolder holder, int position) {
        PhotoView photoView = holder.photoView;

        if (comic == null || position < 0 || position >= totalPages) {
            return;
        }

        if (comic.isPdf()) {
            // PDF：渲染对应页到 Bitmap
            renderPdfPage(photoView, position);
        } else {
            // 图片：用 Glide 加载（按屏宽上限解码，避免大图 OOM）
            String imagePath = imagePaths.get(position);
            int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
            Glide.with(context)
                    .load(imagePath)
                    .diskCacheStrategy(DiskCacheStrategy.ALL)
                    .override((int) (screenWidth * 2f), Target.SIZE_ORIGINAL)
                    .into(photoView);
        }

        // 每次绑定新页时重置缩放
        photoView.setScale(1.0f, false);
    }

    @Override
    public int getItemCount() {
        return totalPages;
    }

    /**
     * 渲染 PDF 页面到 PhotoView
     * 优化：改为后台线程渲染，避免翻页时主线程卡顿；渲染完成后切回主线程更新视图。
     * 命中页面缓存则直接显示，避免来回滑动重复渲染。
     */
    private void renderPdfPage(PhotoView photoView, int pageIndex) {
        if (pdfRenderer == null || pageIndex < 0 || pageIndex >= pdfRenderer.getPageCount()) {
            return;
        }

        // 已渲染则直接显示，避免来回滑动重复渲染
        Bitmap cached = pageCache.get(pageIndex);
        if (cached != null && !cached.isRecycled()) {
            photoView.setImageBitmap(cached);
            return;
        }

        // 标记本视图正在渲染的页，渲染完成后校验仍是该页才写入，防止错位/闪烁
        photoView.setTag(pageIndex);
        new Thread(() -> {
            try {
                PdfRenderer.Page page = pdfRenderer.openPage(pageIndex);

                int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
                // 按全屏宽乘质量倍率渲染，保证清晰（与 ReaderActivity 保持一致）。
                // ★长条页必须过尺寸钳制：位图字节数超框架绘制硬上限会在 draw 阶段直接崩
                //   （Canvas: trying to draw too large(...bytes) bitmap），详见 PdfUtils。
                int[] renderSize = PdfUtils.fitPageBitmapSize(page.getWidth(), page.getHeight(),
                        (int) (screenWidth * 1.5f));
                int width = renderSize[0];
                int height = renderSize[1];

                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                page.close();

                // ★超大页不进缓存：本缓存在淘汰时会 recycle 旧位图（与阅读页共享缓存不同！），
                //   超大位图一 put 就因远超容量被挤出并 recycle，紧接着 setImageBitmap
                //   显示的就是已回收位图，draw 必崩。直接只显示不缓存，翻回来重渲。
                if (bitmap.getAllocationByteCount() <= pageCache.maxSize()) {
                    pageCache.put(pageIndex, bitmap);
                }
                mainHandler.post(() -> {
                    Object tag = photoView.getTag();
                    if (tag instanceof Integer && (Integer) tag == pageIndex) {
                        photoView.setImageBitmap(bitmap);
                    }
                });
            } catch (Exception e) {
                Log.e("ReaderPagerAdapter", "渲染 PDF 页面失败: page=" + pageIndex, e);
            }
        }).start();
    }

    public static class PageViewHolder extends RecyclerView.ViewHolder {
        public PhotoView photoView;

        PageViewHolder(@NonNull View itemView) {
            super(itemView);
            this.photoView = (PhotoView) itemView;
        }
    }
}
