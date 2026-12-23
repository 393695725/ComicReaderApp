package com.comicreader.utils;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.comicreader.R;

/**
 * 自由取色调色盘：色相横条 + 饱和/明度方块。
 * 顶部「书架区 / 漫画区 / 阅读区」三个目标切换；其下「背景 / 文字」两种着色对象切换。
 * 「恢复默认」清除当前（目标+对象）的自定义色（-1）。
 */
public class ColorPickerDialog extends Dialog {

    public static final int TARGET_BOOKSHELF = 0; // 书架区：首页书架条
    public static final int TARGET_COMIC = 1;     // 漫画区：首页漫画列表
    public static final int TARGET_READER = 2;    // 阅读区：ReaderActivity

    public static final int MODE_BG = 0;   // 修改背景颜色
    public static final int MODE_TEXT = 1; // 修改文字颜色

    public interface OnColorPickedListener {
        /** @param target 目标区域（书架区/漫画区/阅读区）
         *  @param mode   着色对象（背景/文字）
         *  @param color  -1 表示恢复默认 */
        void onColorPicked(int target, int mode, int color);
    }

    private int shelfBg, shelfText;
    private int comicBg, comicText;
    private int readerBg, readerText;
    private int currentTarget;
    private int currentMode;
    private int initialTarget = TARGET_BOOKSHELF;
    private int initialMode = MODE_BG;
    // 构造时各槽位的初始值，用于「确定」时仅提交真正发生变化的槽位。
    // 否则同一会话内先后改了「背景」和「文字」，只提交当前项会导致先改的那项丢失，
    // 令背景回退到按文字色派生的颜色（如文字红→背景发红）。
    private int initShelfBg, initShelfText, initComicBg, initComicText, initReaderBg, initReaderText;
    private final OnColorPickedListener listener;

    private SVView svView;
    private HueView hueView;
    private View preview;
    private EditText colorCode;
    private TextView tabShelf, tabComic, tabReader;
    private TextView btnModeBg, btnModeText;

    private final float[] hsv = new float[]{0f, 1f, 1f};
    // 防回环：代码更新文本框内容时，屏蔽 TextWatcher 的解析逻辑
    private boolean suppressTextChange = false;
    private static final int INVALID_COLOR = -2;

    public ColorPickerDialog(Context context,
                             int shelfBg, int shelfText,
                             int comicBg, int comicText,
                             int readerBg, int readerText,
                             OnColorPickedListener listener) {
        super(context);
        this.shelfBg = shelfBg;
        this.shelfText = shelfText;
        this.comicBg = comicBg;
        this.comicText = comicText;
        this.readerBg = readerBg;
        this.readerText = readerText;
        this.listener = listener;
        this.initShelfBg = shelfBg;
        this.initShelfText = shelfText;
        this.initComicBg = comicBg;
        this.initComicText = comicText;
        this.initReaderBg = readerBg;
        this.initReaderText = readerText;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.dialog_color_picker);
        if (getWindow() != null) {
            getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        tabShelf = findViewById(R.id.tab_shelf);
        tabComic = findViewById(R.id.tab_comic);
        tabReader = findViewById(R.id.tab_reader);
        btnModeBg = findViewById(R.id.btn_mode_bg);
        btnModeText = findViewById(R.id.btn_mode_text);
        preview = findViewById(R.id.color_preview);
        colorCode = findViewById(R.id.color_code_edit);
        colorCode.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (suppressTextChange) return;
                int c = parseHexColor(s.toString());
                if (c == INVALID_COLOR) return; // 非法输入，忽略
                Color.colorToHSV(c, hsv);
                setCurrentColor(c);
                preview.setBackgroundColor(c);
                hueView.setHue(hsv[0]);
                svView.setHue(hsv[0]);
                svView.setSV(hsv[1], hsv[2]);
            }
        });

        FrameLayout svContainer = findViewById(R.id.sv_container);
        svView = new SVView(getContext());
        svContainer.addView(svView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout hueContainer = findViewById(R.id.hue_container);
        hueView = new HueView(getContext());
        hueContainer.addView(hueView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tabShelf.setOnClickListener(v -> selectTarget(TARGET_BOOKSHELF));
        tabComic.setOnClickListener(v -> selectTarget(TARGET_COMIC));
        tabReader.setOnClickListener(v -> selectTarget(TARGET_READER));
        btnModeBg.setOnClickListener(v -> selectMode(MODE_BG));
        btnModeText.setOnClickListener(v -> selectMode(MODE_TEXT));

        hueView.setOnHueChangedListener(h -> {
            hsv[0] = h;
            svView.setHue(h);
            updatePreview();
        });
        svView.setOnSVChangedListener((s, v) -> {
            hsv[1] = s;
            hsv[2] = v;
            updatePreview();
        });

        Button btnDefault = findViewById(R.id.btn_default);
        btnDefault.setOnClickListener(v -> {
            setCurrentColor(-1);
            preview.setBackgroundColor(0xFF888888);
            // 重置选择器到中性，方便重新选色
            hsv[0] = 0;
            hsv[1] = 0;
            hsv[2] = 1;
            hueView.setHue(0);
            svView.setHue(0);
            svView.setSV(0, 1);
            syncColorCode(-1);
        });
        findViewById(R.id.btn_cancel).setOnClickListener(v -> dismiss());
        findViewById(R.id.btn_ok).setOnClickListener(v -> {
            // 提交所有发生变化的槽位，而非仅当前选中项：
            // 同一会话内先后改了「背景」和「文字」，若只提交当前项，先改的那项会丢失，
            // 导致背景回退到按文字色派生的颜色（如文字红→背景发红）。
            commitIfChanged(TARGET_BOOKSHELF, MODE_BG, shelfBg, initShelfBg);
            commitIfChanged(TARGET_BOOKSHELF, MODE_TEXT, shelfText, initShelfText);
            commitIfChanged(TARGET_COMIC, MODE_BG, comicBg, initComicBg);
            commitIfChanged(TARGET_COMIC, MODE_TEXT, comicText, initComicText);
            commitIfChanged(TARGET_READER, MODE_BG, readerBg, initReaderBg);
            commitIfChanged(TARGET_READER, MODE_TEXT, readerText, initReaderText);
            dismiss();
        });

        selectTarget(initialTarget);
        selectMode(initialMode);
    }

    /**
     * 打开前设置默认选中的目标区域与着色对象。
     * 例如从阅读页入口打开时默认选中「阅读区 / 背景」。
     */
    public void setInitialSelection(int target, int mode) {
        this.initialTarget = target;
        this.initialMode = mode;
    }

    /** 隐藏顶部目标区域切换行（书架区/漫画区/阅读区），仅保留背景/文字两种着色对象。
     * 适用于电子书等只需单一目标区域的场景。 */
    public void hideTargetTabs() {
        if (tabShelf != null) {
            View parent = (View) tabShelf.getParent();
            if (parent != null) parent.setVisibility(View.GONE);
        }
    }

    // 读取当前（目标+对象）对应的颜色槽
    private int getCurrentColor() {
        int c;
        switch (currentTarget) {
            case TARGET_BOOKSHELF:
                c = currentMode == MODE_TEXT ? shelfText : shelfBg;
                break;
            case TARGET_COMIC:
                c = currentMode == MODE_TEXT ? comicText : comicBg;
                break;
            default:
                c = currentMode == MODE_TEXT ? readerText : readerBg;
        }
        return snapNearNeutral(c);
    }

    /** 把「脏白/脏黑」吸附为纯白/纯黑：用户想选白却因色相残留极淡红/绿/蓝时，避免背景发红发灰。
     *  -1（恢复默认）原样返回，不参与吸附。 */
    private static int snapNearNeutral(int color) {
        if (color == -1) return -1;
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        if (hsv[2] > 0.96f && hsv[1] < 0.08f) return 0xFFFFFFFF; // 极亮且极低饱和 → 纯白
        if (hsv[2] < 0.08f) return 0xFF000000;                    // 极暗 → 纯黑
        return color;
    }

    // 写入当前（目标+对象）对应的颜色槽
    private void setCurrentColor(int c) {
        switch (currentTarget) {
            case TARGET_BOOKSHELF:
                if (currentMode == MODE_TEXT) shelfText = c; else shelfBg = c;
                break;
            case TARGET_COMIC:
                if (currentMode == MODE_TEXT) comicText = c; else comicBg = c;
                break;
            default:
                if (currentMode == MODE_TEXT) readerText = c; else readerBg = c;
                break;
        }
    }

    /** 仅当槽位当前值与初始值不同才回调提交，避免误覆盖其它区域（漫画区/阅读区）的既有设置 */
    private void commitIfChanged(int target, int mode, int current, int initial) {
        if (current != initial && listener != null) {
            listener.onColorPicked(target, mode, current);
        }
    }

    private void selectTarget(int target) {
        currentTarget = target;
        updateTabStyle();
        loadCurrentIntoPicker();
    }

    private void selectMode(int mode) {
        currentMode = mode;
        updateModeStyle();
        loadCurrentIntoPicker();
    }

    // 将当前颜色槽载入选择器（hsv / 预览 / 文本框）
    private void loadCurrentIntoPicker() {
        int color = getCurrentColor();
        if (color == -1) {
            hsv[0] = 0;
            hsv[1] = 0;
            hsv[2] = 1;
            preview.setBackgroundColor(0xFF888888);
        } else {
            Color.colorToHSV(color, hsv);
            preview.setBackgroundColor(color);
        }
        hueView.setHue(hsv[0]);
        svView.setHue(hsv[0]);
        svView.setSV(hsv[1], hsv[2]);
        syncColorCode(color);
    }

    private void updateTabStyle() {
        tabShelf.setBackgroundResource(currentTarget == TARGET_BOOKSHELF ? R.drawable.bg_tab_selected : R.drawable.bg_tab_normal);
        tabComic.setBackgroundResource(currentTarget == TARGET_COMIC ? R.drawable.bg_tab_selected : R.drawable.bg_tab_normal);
        tabReader.setBackgroundResource(currentTarget == TARGET_READER ? R.drawable.bg_tab_selected : R.drawable.bg_tab_normal);
    }

    private void updateModeStyle() {
        btnModeBg.setBackgroundResource(currentMode == MODE_BG ? R.drawable.bg_tab_selected : R.drawable.bg_tab_normal);
        btnModeText.setBackgroundResource(currentMode == MODE_TEXT ? R.drawable.bg_tab_selected : R.drawable.bg_tab_normal);
    }

    private void updatePreview() {
        int c = snapNearNeutral(Color.HSVToColor(hsv));
        setCurrentColor(c);
        preview.setBackgroundColor(c);
        syncColorCode(c);
    }

    // 将颜色同步到文本框：自定义色显示 6 位十六进制；恢复默认（-1）时清空并提示
    private void syncColorCode(int color) {
        suppressTextChange = true;
        if (color == -1) {
            colorCode.setText("");
            colorCode.setHint("默认");
        } else {
            colorCode.setText(String.format("#%06X", color & 0xFFFFFF));
            colorCode.setSelection(colorCode.getText().length());
        }
        suppressTextChange = false;
    }

    // 解析用户输入的颜色代码：支持 #RGB / #RRGGBB / #AARRGGBB，非法返回 INVALID_COLOR
    private int parseHexColor(String s) {
        if (s == null) return INVALID_COLOR;
        String t = s.trim();
        if (t.startsWith("#")) t = t.substring(1);
        if (t.isEmpty()) return INVALID_COLOR;
        try {
            if (t.length() == 3) {
                int r = Integer.parseInt(t.substring(0, 1), 16);
                int g = Integer.parseInt(t.substring(1, 2), 16);
                int b = Integer.parseInt(t.substring(2, 3), 16);
                return Color.rgb(r | (r << 4), g | (g << 4), b | (b << 4));
            } else if (t.length() == 6 || t.length() == 8) {
                return Color.parseColor("#" + t);
            }
        } catch (Exception ignored) {
        }
        return INVALID_COLOR;
    }

    // ===================== SV 方块（饱和度 X / 明度 Y） =====================
    public static class SVView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float hue = 0, s = 1, v = 1;
        private float cursorX, cursorY;
        private OnSVChangedListener listener;

        public SVView(Context context) {
            super(context);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            cursorX = w * s;
            cursorY = h * (1 - v);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            paint.setShader(null);
            paint.setColor(Color.HSVToColor(new float[]{hue, 1, 1}));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(new LinearGradient(0, 0, w, 0, Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(new LinearGradient(0, 0, 0, h, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            int cur = Color.HSVToColor(new float[]{hue, s, v});
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3);
            paint.setColor(isLight(cur) ? Color.BLACK : Color.WHITE);
            canvas.drawCircle(cursorX, cursorY, 9, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE) {
                float x = Math.max(0, Math.min(getWidth(), e.getX()));
                float y = Math.max(0, Math.min(getHeight(), e.getY()));
                s = x / getWidth();
                v = 1 - y / getHeight();
                cursorX = x;
                cursorY = y;
                if (listener != null) listener.onSVChanged(s, v);
                invalidate();
                return true;
            }
            return super.onTouchEvent(e);
        }

        void setHue(float h) {
            hue = h;
            invalidate();
        }

        void setSV(float s, float v) {
            this.s = s;
            this.v = v;
            cursorX = getWidth() * s;
            cursorY = getHeight() * (1 - v);
            invalidate();
        }

        void setOnSVChangedListener(OnSVChangedListener l) {
            listener = l;
        }

        public interface OnSVChangedListener {
            void onSVChanged(float s, float v);
        }
    }

    // ===================== Hue 横条 =====================
    public static class HueView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float hue = 0;
        private float cursorX;
        private OnHueChangedListener listener;

        public HueView(Context context) {
            super(context);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            cursorX = w * hue / 360f;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            int seg = 60;
            float segW = (float) w / seg;
            float[] hsv = new float[]{0, 1, 1};
            for (int i = 0; i < seg; i++) {
                hsv[0] = 360f * i / seg;
                paint.setColor(Color.HSVToColor(hsv));
                canvas.drawRect(i * segW, 0, (i + 1) * segW, h, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(4);
            paint.setColor(Color.WHITE);
            canvas.drawRect(cursorX - 2, 0, cursorX + 2, h, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN || e.getAction() == MotionEvent.ACTION_MOVE) {
                cursorX = Math.max(0, Math.min(getWidth(), e.getX()));
                hue = cursorX / getWidth() * 360f;
                if (listener != null) listener.onHueChanged(hue);
                invalidate();
                return true;
            }
            return super.onTouchEvent(e);
        }

        void setHue(float h) {
            hue = h;
            cursorX = getWidth() * h / 360f;
            invalidate();
        }

        void setOnHueChangedListener(OnHueChangedListener l) {
            listener = l;
        }

        public interface OnHueChangedListener {
            void onHueChanged(float hue);
        }
    }

    private static boolean isLight(int color) {
        return Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114 > 150;
    }
}
