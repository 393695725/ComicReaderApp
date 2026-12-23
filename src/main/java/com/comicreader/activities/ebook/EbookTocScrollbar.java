package com.comicreader.activities.ebook;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * 目录右侧的竖向滚动条（自绘，取代「旋转 270° 的 SeekBar」写法）。
 *
 * 约定：progress 0 = 顶部（列表第一条），progress 100 = 底部（列表最后一条）。
 * 滑块常驻显示；手指拖动即滚动，松手回调 onRelease。列表自身滚动时由外部调用
 * setProgress(int) 同步滑块位置（不会触发监听，避免死循环）。
 */
public class EbookTocScrollbar extends View {

    public interface OnProgressListener {
        /** fromUser=true 表示手指拖动触发；setProgress 不会触发此回调。 */
        void onProgress(int progress, boolean fromUser);
        /** 手指抬起 / 取消。 */
        void onRelease();
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int progress = 0;          // 0..100
    private final int max = 100;
    private float thumbH;              // 滑块高度(px)
    private float pad;                 // 轨道内边距(px)
    private OnProgressListener listener;

    public EbookTocScrollbar(Context c) { super(c); init(); }
    public EbookTocScrollbar(Context c, AttributeSet a) { super(c, a); init(); }
    public EbookTocScrollbar(Context c, AttributeSet a, int style) { super(c, a, style); init(); }

    private void init() {
        float density = getResources().getDisplayMetrics().density;
        thumbH = 44 * density;
        pad = 4 * density;
        applyTheme(true);
    }

    /** 昼夜切换配色。滑块用绿色，日夜都清晰；轨道按深浅取色。 */
    public void applyTheme(boolean dark) {
        trackPaint.setColor(dark ? 0x33FFFFFF : 0x33000000);
        thumbPaint.setColor(0xFF4CAF50);
        invalidate();
    }

    public void setOnProgressListener(OnProgressListener l) { listener = l; }

    public void setProgress(int p) {
        int np = Math.max(0, Math.min(max, p));
        if (np != progress) {
            progress = np;
            invalidate();
        }
    }
    public int getProgress() { return progress; }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float innerW = w - 2 * pad;
        float r = innerW / 2f;

        // 轨道：竖向圆角条
        RectF track = new RectF(pad, pad, w - pad, h - pad);
        canvas.drawRoundRect(track, r, r, trackPaint);

        // 滑块：竖向圆角块，位置 = progress 在可滑动行程上的映射
        float travel = (h - 2 * pad) - thumbH;
        if (travel < 0) travel = 0;
        float ty = pad + travel * (progress / (float) max);
        RectF thumb = new RectF(pad, ty, w - pad, ty + thumbH);
        canvas.drawRoundRect(thumb, r, r, thumbPaint);
    }

    /** 取当前滑块中心对应的字符进度（供气泡等使用）。 */
    private int progressFromY(float y) {
        float travel = (getHeight() - 2 * pad) - thumbH;
        if (travel <= 0) return 0;
        float ty = Math.max(pad, Math.min(pad + travel, y - thumbH / 2f));
        int p = Math.round((ty - pad) / travel * max);
        return Math.max(0, Math.min(max, p));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (getHeight() == 0) return false;
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE: {
                int p = progressFromY(e.getY());
                if (p != progress) {
                    progress = p;
                    invalidate();
                }
                if (listener != null) listener.onProgress(p, true);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (listener != null) listener.onRelease();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}
