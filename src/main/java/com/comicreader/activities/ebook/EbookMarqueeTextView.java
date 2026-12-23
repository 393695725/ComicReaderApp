package com.comicreader.activities.ebook;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.animation.ValueAnimator;

/**
 * 无缝循环跑马灯：文字持续向左流动，到头后从视图右侧「接着出现」，
 * 而不是像系统 marquee 那样滚完一下弹回开头重放。
 * 原理：把同一段文字画两份（中间留 gap），位移按「单份宽度+gap」取模，
 * 当第二份正好补到第一份起点时动画复位，视觉上无限连续。
 *
 * 文本不超过视图宽度时，退化为静态左对齐显示（不滚动）。
 */
public class EbookMarqueeTextView extends View {

    private String mText = "";
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float mTextWidth = 0f;
    private float mGap = 0f;          // 两份文字之间的间隔（px）
    private float mOffset = 0f;       // 当前向左位移（px）
    private float mSpeed = 0f;        // 滚动速度（px/秒）
    private ValueAnimator mAnimator = null;
    private int mTextColor = 0xFFFFFFFF;

    public EbookMarqueeTextView(Context context) {
        super(context);
        init(context, null);
    }

    public EbookMarqueeTextView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context, attrs);
    }

    private void init(Context context, AttributeSet attrs) {
        float density = context.getResources().getDisplayMetrics().density;
        mSpeed = 45f * density;                 // 约 45dp/s，舒适可读
        mGap = 40f * density;                   // 重复之间的间隔
        mPaint.setAntiAlias(true);
        mPaint.setColor(mTextColor);
        mPaint.setTextAlign(Paint.Align.LEFT);
        // 允许通过标准属性 android:textColor / android:textSize 指定
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs,
                    new int[]{android.R.attr.textColor, android.R.attr.textSize});
            mTextColor = a.getColor(0, 0xFFFFFFFF);
            float ts = a.getDimension(1, 12f * density);
            mPaint.setTextSize(ts);
            a.recycle();
        } else {
            mPaint.setTextSize(12f * density);
        }
    }

    /** 设置文字。文本未变化则不重启动画（避免滚动中进度刷新导致反复回弹）。 */
    public void setText(String text) {
        String t = (text == null) ? "" : text;
        if (t.equals(mText)) return;
        mText = t;
        measureText();
        resetAndStart();
    }

    public void setTextColor(int color) {
        mTextColor = color;
        mPaint.setColor(color);
        invalidate();
    }

    public void setTextSizeSp(float sp) {
        mPaint.setTextSize(sp * getResources().getDisplayMetrics().density);
        measureText();
        resetAndStart();
    }

    private void measureText() {
        mTextWidth = mPaint.measureText(mText);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        int hSize = MeasureSpec.getSize(heightMeasureSpec);
        int h = (int) (mPaint.getTextSize() * 1.4f);
        if (hMode == MeasureSpec.EXACTLY) h = hSize;
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        resetAndStart();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (mAnimator != null) {
            mAnimator.cancel();
            mAnimator = null;
        }
    }

    private void resetAndStart() {
        if (mAnimator != null) {
            mAnimator.cancel();
            mAnimator = null;
        }
        if (mTextWidth <= getWidth() || getWidth() <= 0) {
            mOffset = 0f;
            invalidate();
            return;
        }
        float total = mTextWidth + mGap;
        mAnimator = ValueAnimator.ofFloat(0f, total);
        mAnimator.setDuration((long) (total / mSpeed * 1000f));
        mAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mAnimator.setRepeatMode(ValueAnimator.RESTART);
        mAnimator.setInterpolator(new LinearInterpolator());
        mAnimator.addUpdateListener(anim -> {
            mOffset = (float) anim.getAnimatedValue();
            invalidate();
        });
        mAnimator.start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mText.isEmpty()) return;

        Paint.FontMetrics fm = mPaint.getFontMetrics();
        float textHeight = fm.descent - fm.ascent;
        float baseline = (getHeight() - textHeight) / 2f - fm.ascent;

        if (mTextWidth <= getWidth()) {
            // 静态左对齐
            canvas.drawText(mText, 0f, baseline, mPaint);
        } else {
            // 画两份：第一份在 -offset，第二份在 -offset + 单份宽 + gap
            canvas.drawText(mText, -mOffset, baseline, mPaint);
            canvas.drawText(mText, -mOffset + mTextWidth + mGap, baseline, mPaint);
        }
    }
}
