package com.comicreader.utils;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.comicreader.R;

/**
 * 浮层/面板里的「垂直滚动条」：与书架右侧那条（{@code activity_main.xml} 的
 * {@code @id/scrollbar_container}）**同一套外观与交互** ——
 * 顶部上箭头（跳首条）＋ 可拖动滑杆 ＋ 底部下箭头（跳末条）＋ 左右切换按钮，
 * 列表滚动停止 3 秒后自动隐藏（用户一开始拖动列表就立刻浮现）。
 *
 * <p>布局见 {@code res/layout/overlay_scrollbar.xml}，由漫画分组浮层与电子书分组浮层各自
 * {@code <include>} 一次（所以那套 id 只在「所在面板」内部查找，不与书架那条冲突）。</p>
 *
 * <p>与书架那条只有两点差异，外观与手感刻意保持一致：</p>
 * <ol>
 *   <li>它挂在面板的**列表区 FrameLayout** 里，左右切换改的是 {@code layout_gravity}
 *       （书架那条是 ConstraintLayout 约束），高度按列表区的 {@value #HEIGHT_PERCENT} 现算并垂直居中
 *       —— 与书架「占漫画区 80% 并居中」同口径。</li>
 *   <li>目标 RecyclerView 是**动态取**的（见 {@link Holder}）：面板没打开 / 列表还没建好时返回 null 即可，
 *       不要求调用方在构造时就已经有列表。</li>
 * </ol>
 *
 * <p>★左右位置与书架那条**共用同一份偏好**（见 {@link SidePrefs}）：在任一处点「切换」按钮，
 * 两边都会跟着挪，重启后也保持同一边。</p>
 *
 * <p>用法：{@code OverlayScrollbar bar = OverlayScrollbar.create(panelRoot, holder, prefs);}
 * 面板打开时 {@code bar.setActive(true)}、收起时 {@code bar.setActive(false)}（可为 null，调用方直接 {@code if (bar != null)} 兜底）。</p>
 */
public final class OverlayScrollbar {

    private static final String TAG = "OverlayScrollbar";

    /** 目标列表：面板没打开 / 列表还没建好时返回 null。 */
    public interface Holder {
        @Nullable
        RecyclerView recyclerView();
    }

    /** 左右位置偏好的读写（与书架那条共用同一份偏好，保证两边一致）。 */
    public interface SidePrefs {
        boolean isOnRight();

        void save(boolean onRight);
    }

    /** 与书架一致：滚动停止 3 秒后自动隐藏。 */
    private static final long HIDE_DELAY_MS = 3000L;

    /** 与书架一致：滚动条占「可滚动区域」高度的 80% 并垂直居中。 */
    private static final float HEIGHT_PERCENT = 0.8f;

    private final View container;   // 整条（含首/末页按钮与切换按钮）
    private final View upButton;    // 跳首条
    private final View downButton;  // 跳末条
    private final View swapButton;  // 左右切换
    private final View touchArea;   // 轨道上的透明触摸层（拖动定位用）
    private final View thumb;       // 滚动位置标记

    private final Holder holder;
    private final SidePrefs prefs;

    private final Handler handler = new Handler(Looper.getMainLooper());
    /** ★只能在构造器里建：它引用了空 final 字段 container，字段初始值会在构造器之前求值。 */
    private final Runnable hideRunnable;

    private final RecyclerView.OnScrollListener scrollListener = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrolled(RecyclerView rv, int dx, int dy) {
            updateThumb(rv);
        }

        @Override
        public void onScrollStateChanged(RecyclerView rv, int newState) {
            // 与书架那条同一套时机：开始拖动即浮现，滚停 3 秒后隐藏（惯性滑动中保持现状）
            if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                show();
            } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                scheduleHide();
            }
        }
    };

    private boolean active;
    private boolean sideApplied;

    /**
     * 在面板视图树里找滚动条并创建驱动。面板布局里没有 include 该滚动条时返回 null（调用方按 null 兜底）。
     *
     * @param scope  所在面板的根视图（漫画 {@code @id/group_overlay} / 电子书 {@code @id/ebook_group_overlay}）
     * @param holder 目标列表（动态取，可为空）
     * @param prefs  左右位置偏好的读写（与书架那条共用）
     */
    @Nullable
    public static OverlayScrollbar create(@Nullable View scope, Holder holder, SidePrefs prefs) {
        if (scope == null) return null;
        View container = scope.findViewById(R.id.overlay_scrollbar_container);
        if (container == null) return null;
        return new OverlayScrollbar(container, holder, prefs);
    }

    private OverlayScrollbar(View container, Holder holder, SidePrefs prefs) {
        this.container = container;
        this.hideRunnable = () -> container.setVisibility(View.INVISIBLE);
        this.holder = holder;
        this.prefs = prefs;
        this.upButton = container.findViewById(R.id.overlay_scrollbar_up);
        this.downButton = container.findViewById(R.id.overlay_scrollbar_down);
        this.swapButton = container.findViewById(R.id.overlay_scrollbar_swap);
        this.touchArea = container.findViewById(R.id.overlay_scrollbar_touch);
        this.thumb = container.findViewById(R.id.overlay_scrollbar_thumb);

        container.setVisibility(View.INVISIBLE);
        if (upButton != null) upButton.setOnClickListener(v -> toEdge(true));
        if (downButton != null) downButton.setOnClickListener(v -> toEdge(false));
        if (swapButton != null) swapButton.setOnClickListener(v -> toggleSide());
        if (touchArea != null) touchArea.setOnTouchListener(this::onTouch);
    }

    /**
     * 面板打开时传 true、收起时传 false。
     * 打开时把滚动条挂到当前列表上（重复调用只刷新位置，不会重复注册监听）。
     */
    public void setActive(boolean active) {
        if (this.active == active) {
            if (active) {
                applySideIfNeeded();
                applyHeight();
                updateThumb(holder.recyclerView());
            }
            return;
        }
        this.active = active;
        handler.removeCallbacks(hideRunnable);
        RecyclerView rv = holder.recyclerView();
        if (active) {
            if (rv != null) rv.addOnScrollListener(scrollListener);
            applySideIfNeeded();
            applyHeight();
            updateThumb(rv);
            // 与书架一致：不主动弹出，用户拖动列表时才浮现
            container.setVisibility(View.INVISIBLE);
        } else {
            if (rv != null) rv.removeOnScrollListener(scrollListener);
            container.setVisibility(View.INVISIBLE);
        }
    }

    // ==================== 显隐 ====================

    /** 立即浮现（不排自动隐藏）。 */
    private void show() {
        handler.removeCallbacks(hideRunnable);
        container.setVisibility(View.VISIBLE);
    }

    /** 浮现并续期「3 秒后隐藏」。 */
    private void keepVisible() {
        show();
        scheduleHide();
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideRunnable);
        handler.postDelayed(hideRunnable, HIDE_DELAY_MS);
    }

    // ==================== 交互 ====================

    /** 跳首条 / 跳末条（与书架的上下箭头按钮同一行为）。 */
    private void toEdge(boolean first) {
        RecyclerView rv = holder.recyclerView();
        if (rv != null) {
            RecyclerView.Adapter<?> adapter = rv.getAdapter();
            int count = (adapter == null) ? 0 : adapter.getItemCount();
            if (count > 0) rv.scrollToPosition(first ? 0 : count - 1);
        }
        keepVisible();
    }

    /** 左右切换：与书架那条共用同一份偏好。 */
    private void toggleSide() {
        boolean onRight = !readOnRight();
        if (prefs != null) prefs.save(onRight);
        sideApplied = false;
        applySideIfNeeded();
        keepVisible();
    }

    /** 拖动滑杆 / 点轨道：按触摸位置的比例跳到对应条目（与书架同一算法）。 */
    private boolean onTouch(View v, MotionEvent event) {
        int action = event.getAction();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            RecyclerView rv = holder.recyclerView();
            if (rv == null) return false;
            show();
            float touchHeight = touchArea.getHeight();
            if (touchHeight <= 0) return true;
            float ratio = event.getY() / touchHeight;
            ratio = Math.max(0f, Math.min(1f, ratio));
            RecyclerView.Adapter<?> adapter = rv.getAdapter();
            int count = (adapter == null) ? 0 : adapter.getItemCount();
            if (count > 0) {
                int target = (int) (ratio * count);
                target = Math.max(0, Math.min(target, count - 1));
                rv.scrollToPosition(target);
                setThumbRatio(ratio);
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            scheduleHide();
        }
        return false;
    }

    // ==================== 几何 ====================

    private boolean readOnRight() {
        return prefs == null || prefs.isOnRight();
    }

    private void applySideIfNeeded() {
        if (sideApplied) return;
        applySide();
        sideApplied = true;
    }

    /** 贴左 / 贴右：改 layout_gravity（面板列表区是 FrameLayout）。 */
    private void applySide() {
        ViewGroup.LayoutParams lp = container.getLayoutParams();
        int gravity = (readOnRight() ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL;
        if (lp instanceof FrameLayout.LayoutParams) {
            ((FrameLayout.LayoutParams) lp).gravity = gravity;
        } else if (lp instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) lp).gravity = gravity;
        } else {
            return;
        }
        container.setLayoutParams(lp);
    }

    /** 高度 = 列表区高度的 80%，垂直居中（与书架「占漫画区 80% 并居中」同口径）。 */
    private void applyHeight() {
        View parent = (container.getParent() instanceof View) ? (View) container.getParent() : null;
        if (parent == null) return;
        if (parent.getHeight() <= 0) {
            // 首次打开时列表区还没量过：等它布局完再算一次
            parent.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                           int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    v.removeOnLayoutChangeListener(this);
                    applyHeight();
                }
            });
            return;
        }
        ViewGroup.LayoutParams lp = container.getLayoutParams();
        int target = (int) (parent.getHeight() * HEIGHT_PERCENT);
        if (lp.height != target) {
            lp.height = target;
            container.setLayoutParams(lp);
        }
    }

    /** 按当前滚动位置摆放滑杆（列表滚了但滚动条正隐藏时也要先把位置摆好）。 */
    private void updateThumb(RecyclerView rv) {
        if (touchArea == null || thumb == null || rv == null) return;
        touchArea.post(() -> setThumbRatio(scrollRatio(rv)));
    }

    private void setThumbRatio(float ratio) {
        if (touchArea == null || thumb == null) return;
        try {
            int trackHeight = touchArea.getHeight();
            int thumbHeight = thumb.getHeight();
            if (trackHeight <= 0 || thumbHeight <= 0) return;
            int travel = trackHeight - thumbHeight;
            if (travel <= 0) return;
            float safe = Math.max(0f, Math.min(1f, ratio));
            thumb.setTranslationY(safe * travel);
        } catch (Exception e) {
            Log.e(TAG, "摆放滚动条滑杆失败", e);
        }
    }

    /** 当前滚动位置占「可滚动总距离」的比例（像素级，宫格与列表都适用）。 */
    private static float scrollRatio(RecyclerView rv) {
        int range = rv.computeVerticalScrollRange() - rv.getHeight();
        if (range <= 0) return 0f;
        int offset = rv.computeVerticalScrollOffset();
        return Math.max(0f, Math.min(1f, (float) offset / range));
    }
}
