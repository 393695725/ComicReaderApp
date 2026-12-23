package com.comicreader.utils;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.ScrollView;

/**
 * 限高可滚动容器：内容高度超过设定上限时，把自身高度钉在上限，内容改为上下滚动。
 *
 * 用途：弹框正文。像「添加漫画」确认框会列出所有选中目录的子项目明细，
 * 目录多、名称长时内容极高，若不做限制就会把下方的勾选框和按钮顶出屏幕。
 * 套上本容器后，正文再长也只占固定高度，勾选框和按钮始终可见，正文内部可上下滑动。
 *
 * 实现要点：不能直接 {@code super.onMeasure(AT_MOST)}——父级传下来的 AT_MOST 会把
 * 子 View 也压到上限高度，结果是内容被裁剪而不是滚动。所以先按「不限高」测出子 View
 * 的真实内容高度，再与上限取较小值作为自身高度。
 */
public class MaxHeightScrollView extends ScrollView {

    /** 正文区占屏幕高度的比例上限：留足标题/勾选框/按钮栏的位置 */
    public static final float DEFAULT_MAX_HEIGHT_RATIO = 0.5f;

    /** 至少保证能显示的内容高度（dp），避免小屏上被压得过矮 */
    private static final int MIN_VISIBLE_DP = 120;

    private int maxHeight = Integer.MAX_VALUE;

    public MaxHeightScrollView(Context context) {
        super(context);
    }

    public MaxHeightScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public MaxHeightScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    /** 设置最大高度（px） */
    public void setMaxHeight(int px) {
        if (px <= 0) return;
        maxHeight = px;
        requestLayout();
    }

    /** 按屏幕高度比例设置最大高度（0~1，如 0.5f 表示不超过半屏） */
    public void setMaxHeightRatio(float ratio) {
        if (ratio <= 0f || ratio > 1f) return;
        float density = getResources().getDisplayMetrics().density;
        int byScreen = (int) (getResources().getDisplayMetrics().heightPixels * ratio + 0.5f);
        int minVisible = (int) (MIN_VISIBLE_DP * density + 0.5f);
        setMaxHeight(Math.max(byScreen, minVisible));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (maxHeight == Integer.MAX_VALUE) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);
        // 父级已给出确定高度：听父级的，不再干预
        if (heightMode == MeasureSpec.EXACTLY) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        // 宽度必须取自 widthMeasureSpec。曾误用高度 spec 的 size 当宽度（两者量纲相同、
        // 都是 px，编译器不会报错），结果正文按"接近屏高"的宽度排版：行数被算少、
        // 每行文字远宽于弹框，右侧被裁 —— 表现为"换行的行显示不全"。
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        if (widthMode == MeasureSpec.UNSPECIFIED || getChildCount() == 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        int innerWidth = widthSize - getPaddingLeft() - getPaddingRight();
        if (innerWidth <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        // 上限：既不超过自身设定，也不超过父级允许的最大高度
        int cap = maxHeight;
        if (heightMode == MeasureSpec.AT_MOST) {
            cap = Math.min(cap, heightSize);
        }

        // 按「宽度已定、高度不限」测出子 View 真实内容高，再与上限取小
        int childWidthSpec = MeasureSpec.makeMeasureSpec(innerWidth, MeasureSpec.EXACTLY);
        int childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int contentHeight = getPaddingTop() + getPaddingBottom();
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            measureChild(child, childWidthSpec, childHeightSpec);
            contentHeight += child.getMeasuredHeight();
        }

        setMeasuredDimension(widthSize, Math.min(contentHeight, cap));
    }
}
