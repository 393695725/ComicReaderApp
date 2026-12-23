package com.comicreader.utils;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import com.comicreader.R;

import java.util.Arrays;

/**
 * 统一的「玻璃弹框」工厂：仿阅读页 promptAdjacentChapter 的观感——
 * 半透明玻璃背景（随昼夜切换 bg_dialog_glass / bg_dialog_glass_light）、
 * 圆角、透明窗口、dim 0.3，按钮为蓝(确认)/灰(取消)圆角矩形。
 *
 * 所有居中弹框都走这里，方便统一修改样式。返回 androidx.appcompat.app.AlertDialog，
 * 调用方可持有引用以在其自定义正文内关闭弹框。
 */
public final class GlassDialogs {

    // 自定义回调（minSdk 21 不支持 java.util.function.*，故自行定义）
    public interface Action {
        void run();
    }

    public interface IntResult {
        void onResult(int which);
    }

    public interface StringResult {
        void onResult(String text);
    }

    /** 带勾选框的确认回调：勾选状态随 onConfirm 传出 */
    public interface CheckboxConfirm {
        void onConfirm(boolean checked);
    }

    private GlassDialogs() {
    }

    /** 文字主色：深色玻璃白字，浅色玻璃深字 */
    private static int textColor(boolean dark) {
        return dark ? 0xE6FFFFFF : 0xFF1C1B1F;
    }

    /** 链接/次要文字色 */
    private static int linkColor(boolean dark) {
        return dark ? 0x9EFFFFFF : 0xFF1565C0;
    }

    /** 构建统一外壳（玻璃背景 + 标题） */
    private static View buildShell(Context ctx, boolean dark, String title) {
        View shell = LayoutInflater.from(ctx).inflate(R.layout.dialog_glass_common, null);
        shell.setBackgroundResource(dark ? R.drawable.bg_dialog_glass : R.drawable.bg_dialog_glass_light);
        TextView titleTv = shell.findViewById(R.id.glass_title);
        if (!TextUtils.isEmpty(title)) {
            titleTv.setVisibility(View.VISIBLE);
            titleTv.setText(title);
            titleTv.setTextColor(textColor(dark));
        }
        return shell;
    }

    /**
     * 通用显示：自定义正文 + 可选的确认/取消/中性按钮。
     * 任一按钮点击后默认关闭弹框；若传入的回调为 null 仅关闭。
     */
    public static AlertDialog show(Context ctx, boolean dark, String title, View body,
                                   String confirmText, Action onConfirm,
                                   String cancelText, Action onCancel,
                                   String neutralText, Action onNeutral) {
        return show(ctx, dark, title, body, confirmText, onConfirm, cancelText, onCancel,
                neutralText, onNeutral, false);
    }

    /**
     * 同 {@link #show(Context, boolean, String, View, String, Action, String, Action, String, Action)}，
     * 但 {@code keepNeutralOpen = true} 时中性按钮点击后**不关闭弹框** ——
     * 供「清空勾选」这类中间操作用：清完用户还要在原弹窗里继续选。
     */
    public static AlertDialog show(Context ctx, boolean dark, String title, View body,
                                   String confirmText, Action onConfirm,
                                   String cancelText, Action onCancel,
                                   String neutralText, Action onNeutral,
                                   boolean keepNeutralOpen) {
        View shell = buildShell(ctx, dark, title);

        FrameLayout bodyContainer = shell.findViewById(R.id.glass_body);
        if (body != null) {
            bodyContainer.addView(body, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // 中性按钮（危险类操作）
        Button neutral = shell.findViewById(R.id.glass_neutral);
        if (!TextUtils.isEmpty(neutralText)) {
            neutral.setVisibility(View.VISIBLE);
            neutral.setText(neutralText);
            neutral.setTextColor(dark ? 0xFFFF8A80 : 0xFFD32F2F);
        }

        // 主按钮栏
        LinearLayout bar = shell.findViewById(R.id.glass_button_bar);
        Button confirm = shell.findViewById(R.id.glass_confirm);
        Button cancel = shell.findViewById(R.id.glass_cancel);
        boolean hasConfirm = !TextUtils.isEmpty(confirmText);
        boolean hasCancel = !TextUtils.isEmpty(cancelText);
        if (hasConfirm || hasCancel) {
            bar.setVisibility(View.VISIBLE);
        }
        if (hasConfirm) {
            confirm.setVisibility(View.VISIBLE);
            confirm.setText(confirmText);
        }
        if (hasCancel) {
            cancel.setVisibility(View.VISIBLE);
            cancel.setText(cancelText);
            // 日间模式：取消按钮用浅灰底+黑描边，避免白底上不可见
            if (!dark) {
                cancel.setBackgroundResource(R.drawable.bg_btn_cancel_light);
                cancel.setTextColor(0xFF333333);
            }
        }

        final AlertDialog dlg = new AlertDialog.Builder(ctx)
                .setView(shell)
                .setCancelable(true)
                .create();

        if (hasConfirm) {
            confirm.setOnClickListener(v -> {
                if (onConfirm != null) onConfirm.run();
                dlg.dismiss();
            });
        }
        if (hasCancel) {
            cancel.setOnClickListener(v -> {
                if (onCancel != null) onCancel.run();
                dlg.dismiss();
            });
        }
        if (!TextUtils.isEmpty(neutralText)) {
            neutral.setOnClickListener(v -> {
                if (onNeutral != null) onNeutral.run();
                if (!keepNeutralOpen) dlg.dismiss();
            });
        }

        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setDimAmount(0.3f);
        }
        return dlg;
    }

    /**
     * 带勾选框的确认弹框：在正文与按钮栏之间渲染一个可选 CheckBox，
     * 确定时通过 {@link CheckboxConfirm#onConfirm(boolean)} 传出勾选状态。
     */
    public static AlertDialog showCheckable(Context ctx, boolean dark, String title, View body,
                                            String checkboxText, boolean checkedDefault,
                                            String confirmText, CheckboxConfirm onConfirm,
                                            String cancelText, Action onCancel) {
        return showCheckableInternal(ctx, dark, title, body, checkboxText, checkedDefault,
                null, confirmText, onConfirm, cancelText, onCancel);
    }

    /**
     * 带「自定义选项视图」的确认弹框：用任意 View（如互斥 RadioGroup）替代单一 CheckBox，
     * 置于正文与按钮栏之间（沿用同一 {@code glass_choice_slot} 槽位）。
     * 选项状态由调用方在 {@code onConfirm} 闭包内自行读取传入的视图。
     */
    public static AlertDialog showCheckable(Context ctx, boolean dark, String title, View body,
                                            View choiceView,
                                            String confirmText, CheckboxConfirm onConfirm,
                                            String cancelText, Action onCancel) {
        return showCheckableInternal(ctx, dark, title, body, null, false,
                choiceView, confirmText, onConfirm, cancelText, onCancel);
    }

    private static AlertDialog showCheckableInternal(Context ctx, boolean dark, String title, View body,
                                                     String checkboxText, boolean checkedDefault,
                                                     View choiceView,
                                                     String confirmText, CheckboxConfirm onConfirm,
                                                     String cancelText, Action onCancel) {
        View shell = buildShell(ctx, dark, title);

        FrameLayout bodyContainer = shell.findViewById(R.id.glass_body);
        if (body != null) {
            bodyContainer.addView(body, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // 选项区（勾选框 或 自定义互斥视图，二者互斥，共用一个槽位）
        FrameLayout slot = shell.findViewById(R.id.glass_choice_slot);
        CheckBox checkbox = shell.findViewById(R.id.glass_checkbox);
        boolean hasChoice = choiceView != null || !TextUtils.isEmpty(checkboxText);
        slot.setVisibility(hasChoice ? View.VISIBLE : View.GONE);
        if (choiceView != null) {
            slot.removeAllViews();
            slot.addView(choiceView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else if (!TextUtils.isEmpty(checkboxText)) {
            checkbox.setVisibility(View.VISIBLE);
            checkbox.setText(checkboxText);
            checkbox.setChecked(checkedDefault);
            checkbox.setTextColor(textColor(dark));
        }

        // 主按钮栏
        LinearLayout bar = shell.findViewById(R.id.glass_button_bar);
        Button confirm = shell.findViewById(R.id.glass_confirm);
        Button cancel = shell.findViewById(R.id.glass_cancel);
        boolean hasConfirm = !TextUtils.isEmpty(confirmText);
        boolean hasCancel = !TextUtils.isEmpty(cancelText);
        if (hasConfirm || hasCancel) {
            bar.setVisibility(View.VISIBLE);
        }
        if (hasConfirm) {
            confirm.setVisibility(View.VISIBLE);
            confirm.setText(confirmText);
        }
        if (hasCancel) {
            cancel.setVisibility(View.VISIBLE);
            cancel.setText(cancelText);
            if (!dark) {
                cancel.setBackgroundResource(R.drawable.bg_btn_cancel_light);
                cancel.setTextColor(0xFF333333);
            }
        }

        final AlertDialog dlg = new AlertDialog.Builder(ctx)
                .setView(shell)
                .setCancelable(true)
                .create();

        if (hasConfirm) {
            confirm.setOnClickListener(v -> {
                if (onConfirm != null) onConfirm.onConfirm(checkbox.isChecked());
                dlg.dismiss();
            });
        }
        if (hasCancel) {
            cancel.setOnClickListener(v -> {
                if (onCancel != null) onCancel.run();
                dlg.dismiss();
            });
        }

        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setDimAmount(0.3f);
        }
        return dlg;
    }

    /**
     * 把弹框正文包进「限高可滚动」容器：正文高度超过屏幕
     * {@link MaxHeightScrollView#DEFAULT_MAX_HEIGHT_RATIO} 时固定为该高度、内部上下滚动，
     * 从而保证正文下方的勾选框与按钮栏始终可见，不会被长正文顶出屏幕。
     *
     * 适用于「正文是一大段文字 / 明细列表」的弹框；
     * 正文本身已是 ListView 等自带滚动的控件时不要套（会造成嵌套滚动冲突）。
     */
    public static View scrollableBody(Context ctx, View body) {
        if (body == null) return null;
        MaxHeightScrollView sv = new MaxHeightScrollView(ctx);
        sv.setFillViewport(false);
        sv.setVerticalScrollBarEnabled(true);
        sv.setMaxHeightRatio(MaxHeightScrollView.DEFAULT_MAX_HEIGHT_RATIO);
        sv.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    /**
     * 统一样式的单选项（供互斥单选组使用）：15sp、文字色随昼夜、勾选圈用主题蓝。
     * 「添加漫画 / 添加电子书 / 删除书架」等弹框里的书架相关选项统一走这里，
     * 避免每个页面各写一份样式导致观感漂移。
     * <p>注意：这里会显式分配 {@code View.generateViewId()}。RadioGroup 的互斥是靠
     * {@code findViewById(mCheckedId)} 取消上一个选中项实现的，而代码 new 出来的 View
     * id 为 {@code View.NO_ID}；若不补 id，RadioGroup.addView 登记选中项时记成 -1，
     * 之后点击其它选项取消不掉旧的，表现为「两个可以同时选中」。</p>
     */
    public static RadioButton radioOption(Context ctx, boolean dark, String text) {
        RadioButton rb = new RadioButton(ctx);
        rb.setId(View.generateViewId());
        rb.setText(text);
        rb.setTextColor(dark ? 0xE6FFFFFF : 0xFF1C1B1F);
        rb.setTextSize(15);
        rb.setButtonTintList(ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.dialog_btn_blue)));
        return rb;
    }

    /**
     * 统一样式的可选勾选框（与 {@link #radioOption} 同一套字号/文字色，勾选色用主题蓝）。
     * <p>用于「互斥单选组 + 一个可选勾选」同时出现在一个弹框里的场景（如添加漫画确认框里的
     * 「将子项目创建为分组」）——勾选项与互斥单选的语义不同，不能拿 RadioButton 顶替。</p>
     */
    public static CheckBox checkOption(Context ctx, boolean dark, String text) {
        CheckBox cb = new CheckBox(ctx);
        cb.setText(text);
        cb.setTextColor(dark ? 0xE6FFFFFF : 0xFF1C1B1F);
        cb.setTextSize(15);
        cb.setButtonTintList(ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.dialog_btn_blue)));
        return cb;
    }

    /**
     * 竖向互斥单选组（按传入顺序排列）。
     * <p><b>不要只依赖 RadioGroup 内建的互斥</b>：它靠 {@code mCheckedId} 记账，而记账发生在
     * {@code addView} 读取子 View id 的时刻；对「new 出来 + 提前 setChecked(true)」的按钮，
     * 某些 ROM/框架版本会把它记成 -1，随后点击其它项时旧项取消不掉，表现为
     * 「多个选项可以同时选中」。这里显式安装互斥监听：任一项变为选中时立即取消同组其它项，
     * 与框架记账解耦（id 仍补上，便于框架的选中态/无障碍语义正常工作）。</p>
     */
    public static RadioGroup radioGroup(Context ctx, RadioButton... options) {
        RadioGroup rg = new RadioGroup(ctx);
        rg.setOrientation(RadioGroup.VERTICAL);
        if (options != null && options.length > 0) {
            final RadioButton[] group = options;
            for (RadioButton rb : group) {
                if (rb.getId() == View.NO_ID) {
                    rb.setId(View.generateViewId());
                }
                // 显式互斥：被选中时取消同组其它项；取消(false)分支直接返回，避免递归
                rb.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    if (!isChecked) return;
                    for (RadioButton other : group) {
                        if (other != buttonView && other.isChecked()) {
                            other.setChecked(false);
                        }
                    }
                });
                rg.addView(rb);
            }
        }
        return rg;
    }

    /** 无中性按钮的简化版 */
    public static AlertDialog show(Context ctx, boolean dark, String title, View body,
                                   String confirmText, Action onConfirm,
                                   String cancelText, Action onCancel) {
        return show(ctx, dark, title, body, confirmText, onConfirm, cancelText, onCancel, null, null);
    }

    /** 纯文字消息弹框 */
    public static AlertDialog message(Context ctx, boolean dark, String title, String msg,
                                      String confirmText, Action onConfirm,
                                      String cancelText, Action onCancel) {
        TextView tv = new TextView(ctx);
        tv.setText(msg);
        tv.setTextColor(textColor(dark));
        tv.setTextSize(15);
        tv.setLineSpacing(6, 1);
        return show(ctx, dark, title, tv, confirmText, onConfirm, cancelText, onCancel);
    }

    /** 输入弹框（确认时回调输入文本） */
    public static AlertDialog input(Context ctx, boolean dark, String title,
                                    String hint, String init,
                                    String confirmText, StringResult onConfirm,
                                    String cancelText, Action onCancel) {
        EditText et = new EditText(ctx);
        et.setTextSize(15);
        et.setTextColor(textColor(dark));
        et.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12));
        et.setBackgroundResource(dark ? R.drawable.glass_input_bg : R.drawable.glass_input_bg_light);
        if (!TextUtils.isEmpty(hint)) et.setHint(hint);
        if (!TextUtils.isEmpty(init)) {
            et.setText(init);
            et.setSelection(init.length());
        }
        return show(ctx, dark, title, et, confirmText,
                () -> {
                    if (onConfirm != null) onConfirm.onResult(et.getText().toString().trim());
                },
                cancelText, onCancel);
    }

    /** 单选列表：点选即回调并关闭 */
    public static AlertDialog singleChoice(Context ctx, boolean dark, String title,
                                           String[] items, int checked,
                                           IntResult onPick,
                                           String cancelText, Action onCancel) {
        return singleChoice(ctx, dark, title, items, checked, onPick,
                null, null, cancelText, onCancel);
    }

    /**
     * 单选列表 + 左侧附加按钮：leftText 走主按钮栏的左槽位（即「取消」左边），
     * 点击后回调 onLeft 并关闭弹框（如目录弹框里的「预览」）。
     * leftText 传 null / 空串则不显示该按钮，退化为普通单选列表。
     */
    public static AlertDialog singleChoice(Context ctx, boolean dark, String title,
                                           String[] items, int checked,
                                           IntResult onPick,
                                           String leftText, Action onLeft,
                                           String cancelText, Action onCancel) {
        return singleChoiceImpl(ctx, dark, title, items, checked, onPick, leftText, onLeft,
                cancelText, onCancel, R.layout.dialog_glass_list_item);
    }

    /**
     * 单选列表·<b>紧凑行</b>：签名与行为和 {@link #singleChoice(Context, boolean, String, String[], int, IntResult, String, Action, String, Action)}
     * 完全一致，只是列表项的上下内边距由 14dp 收到 6dp（见 {@code dialog_glass_list_item_compact}）。
     * <p>★弹框的高度上限不变（{@link MaxHeightListView}），行矮了就能塞下更多行 ——
     * 「目录 / 页码」这类动辄几十上百项的列表用它，一屏能多看约三分之一。</p>
     */
    public static AlertDialog singleChoiceCompact(Context ctx, boolean dark, String title,
                                                  String[] items, int checked,
                                                  IntResult onPick,
                                                  String leftText, Action onLeft,
                                                  String cancelText, Action onCancel) {
        return singleChoiceImpl(ctx, dark, title, items, checked, onPick, leftText, onLeft,
                cancelText, onCancel, R.layout.dialog_glass_list_item_compact);
    }

    /** {@link #singleChoice} 与 {@link #singleChoiceCompact} 的共用实现：唯一差别是列表项布局。 */
    private static AlertDialog singleChoiceImpl(Context ctx, boolean dark, String title,
                                                String[] items, int checked,
                                                IntResult onPick,
                                                String leftText, Action onLeft,
                                                String cancelText, Action onCancel,
                                                int itemLayout) {
        ListView lv = buildList(ctx, dark, items, checked, itemLayout);
        final AlertDialog dlg = show(ctx, dark, title, lv, leftText, onLeft, cancelText, onCancel);
        lv.setOnItemClickListener((parent, view, position, id) -> {
            if (onPick != null) onPick.onResult(position);
            dlg.dismiss();
        });
        // 打开时把当前选中项滚到可见位置：目录/页码等长列表否则永远停在第一项
        scrollToItem(lv, checked);
        return dlg;
    }

    /**
     * 打开弹框时把当前选中项滚到可见位置。
     * 必须 post 一次：ListView 在 show() 之后才完成布局，高度（MaxHeightListView 的限高）
     * 与可见项数此时才确定，长列表提前 setSelection 可能不生效。
     */
    private static void scrollToItem(ListView lv, int position) {
        if (lv == null || position <= 0 || position >= lv.getCount()) return;
        lv.setSelection(position);
        lv.post(() -> lv.setSelection(position));
    }

    /**
     * 普通列表（<b>操作菜单</b>）：点选即回调并关闭，行内<b>不带</b>左侧单选圆点。
     * <p>「移出分组 / 删除」这类只挑一个动作的菜单用它；左侧圆点在
     * {@link #singleChoice} 里表示「当前选中项」，操作菜单没有选中态，画个空圈会误导。</p>
     */
    public static AlertDialog list(Context ctx, boolean dark, String title,
                                   String[] items, IntResult onPick,
                                   String cancelText, Action onCancel) {
        ListView lv = buildList(ctx, dark, items, -1, R.layout.dialog_glass_list_item, false);
        final AlertDialog dlg = show(ctx, dark, title, lv, null, null, cancelText, onCancel);
        lv.setOnItemClickListener((parent, view, position, id) -> {
            if (onPick != null) onPick.onResult(position);
            dlg.dismiss();
        });
        return dlg;
    }

    /** 构建列表视图（含选中高亮与勾选图标），列表项用常规行高 */
    private static ListView buildList(Context ctx, boolean dark, String[] items, int checked) {
        return buildList(ctx, dark, items, checked, R.layout.dialog_glass_list_item);
    }

    /**
     * 构建列表视图，可指定列表项布局（常规行 {@code dialog_glass_list_item} /
     * 紧凑行 {@code dialog_glass_list_item_compact}，见 {@link #singleChoiceCompact}）。
     * ★两个布局的 id（item_text / item_radio）完全一致，所以这里只换布局资源，取控件的逻辑不分支。
     */
    private static ListView buildList(Context ctx, boolean dark, String[] items, int checked, int itemLayout) {
        return buildList(ctx, dark, items, checked, itemLayout, true);
    }

    /** 同上；{@code showIndicator=false} 时行内不显示左侧单选圆点（操作菜单用，见 {@link #list}）。 */
    private static ListView buildList(Context ctx, boolean dark, String[] items, int checked,
                                      int itemLayout, boolean showIndicator) {
        MaxHeightListView lv = new MaxHeightListView(ctx);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        // 限制最大高度，项过多时内部滚动，避免弹框超出屏幕
        int maxH = (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.55);
        lv.setMaxHeight(maxH);
        final int sel = checked;
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                ctx, itemLayout, R.id.item_text,
                Arrays.copyOf(items, items.length)) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                TextView t = v.findViewById(R.id.item_text);
                t.setTextColor(textColor(dark));
                boolean isSel = position == sel;
                // 选中指示：左侧蓝色单选圆点（与「添加漫画」等弹框的 radioOption 同一套样式，
                // 圆点颜色由布局里的 @color/dialog_btn_blue 决定）
                RadioButton radio = v.findViewById(R.id.item_radio);
                if (radio != null) {
                    if (showIndicator) {
                        radio.setChecked(isSel);
                    } else {
                        // 操作菜单：没有「当前选中项」这一说，空圈会误导，直接不显示
                        radio.setVisibility(View.GONE);
                    }
                }
                v.setBackgroundColor(isSel ? (dark ? 0x33FFFFFF : 0x1A000000) : Color.TRANSPARENT);
                return v;
            }
        };
        lv.setAdapter(adapter);
        return lv;
    }

    private static int dp(Context ctx, int value) {
        return (int) (value * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 限制最大高度的 ListView：项过多时内部滚动，避免弹框超出屏幕 */
    private static class MaxHeightListView extends ListView {
        private int maxHeight = Integer.MAX_VALUE;

        public MaxHeightListView(Context context) {
            super(context);
        }

        public void setMaxHeight(int height) {
            this.maxHeight = height;
            requestLayout();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int heightSpec = View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, heightSpec);
        }
    }
}
