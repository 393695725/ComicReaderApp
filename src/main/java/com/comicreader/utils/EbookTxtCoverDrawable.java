package com.comicreader.utils;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 电子书浏览模式「TXT」卡片封面。
 *
 * <p>版式与 {@code ic_pdf / ic_epub / ic_mobi} 三张图片图标同一支：橙黄色描边文件轮廓 +
 * 右上折角 + 底部实心色带（白色 {@code TXT}）。区别是文档中间那块空白用来写文件名 ——
 * 文件名长度不定，所以用 Drawable 现画（自动换行、行数超限省略），而不是做成固定图片。</p>
 *
 * <p>重心：图形底部贴着色带，整体比 PDF/EPUB/MOBI 的居中图标略靠下，
 * 空出来的中间区域才放得下书名。</p>
 */
public class EbookTxtCoverDrawable extends Drawable {

    /** 橙黄主色 */
    private static final int MAIN_COLOR = 0xFFEFA11C;
    private static final int BAND_TEXT_COLOR = 0xFFFFFFFF;
    private static final int NAME_COLOR_LIGHT = 0xFF1C1B1F;
    private static final int NAME_COLOR_DARK = 0xFFFFFFFF;

    /** 文档高宽比（比卡片 3:4 略窄，左右留呼吸） */
    private static final float DOC_RATIO = 1.30f;
    /** 折角占文档宽度的比例 */
    private static final float FLAP_RATIO = 0.28f;
    /** 行高相对字号的倍数 */
    private static final float LINE_SPACING = 1.22f;

    private final float density;
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint namePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path docPath = new Path();
    private final Path flapPath = new Path();
    private final List<String> lines = new ArrayList<>(3);

    private String fileName = "";
    private boolean darkMode;

    public EbookTxtCoverDrawable(float density, boolean darkMode) {
        this.density = density > 0f ? density : 1f;
        this.darkMode = darkMode;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setColor(MAIN_COLOR);
        bandPaint.setStyle(Paint.Style.FILL);
        bandPaint.setColor(MAIN_COLOR);
        bandTextPaint.setColor(BAND_TEXT_COLOR);
        bandTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        bandTextPaint.setTextAlign(Paint.Align.CENTER);
        namePaint.setTypeface(Typeface.DEFAULT_BOLD);
        namePaint.setTextAlign(Paint.Align.CENTER);
        namePaint.setColor(darkMode ? NAME_COLOR_DARK : NAME_COLOR_LIGHT);
    }

    /** 封面上的书名（已去掉 .txt 后缀） */
    public void setFileName(String name) {
        String next = name == null ? "" : name;
        if (next.equals(fileName)) return;
        fileName = next;
        invalidateSelf();
    }

    public void setDarkMode(boolean dark) {
        if (darkMode == dark) return;
        darkMode = dark;
        namePaint.setColor(darkMode ? NAME_COLOR_DARK : NAME_COLOR_LIGHT);
        invalidateSelf();
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        float w = bounds.width();
        float h = bounds.height();
        if (w <= 0f || h <= 0f) return;

        // 列表模式的小封面（约 56dp 近方形）：只画图形，不塞文件名
        boolean compact = h < w * 1.15f;

        float docW;
        float docH;
        float docLeft;
        float docTop;
        if (compact) {
            docH = h * 0.86f;
            docW = docH / DOC_RATIO;
            if (docW > w * 0.82f) {
                docW = w * 0.82f;
                docH = docW * DOC_RATIO;
            }
            docLeft = bounds.left + (w - docW) / 2f;
            docTop = bounds.top + (h - docH) / 2f;
        } else {
            docH = h * 0.86f;
            docW = docH / DOC_RATIO;
            if (docW > w * 0.80f) {
                docW = w * 0.80f;
                docH = docW * DOC_RATIO;
            }
            docLeft = bounds.left + (w - docW) / 2f;
            // 底部只留 4%，图形整体落在卡片偏下方
            docTop = bounds.top + (h - docH) - h * 0.04f;
        }
        float docRight = docLeft + docW;
        float docBottom = docTop + docH;

        float stroke = Math.max(dp(1.8f), docW * 0.055f);
        float flap = Math.min(docW * FLAP_RATIO, docH * 0.24f);
        float corner = Math.min(stroke * 1.1f, docW * 0.06f);

        // ---- 文档轮廓：左上/左下圆角，右上折角 ----
        docPath.reset();
        docPath.moveTo(docLeft, docBottom - corner);
        docPath.lineTo(docLeft, docTop + corner);
        docPath.quadTo(docLeft, docTop, docLeft + corner, docTop);
        docPath.lineTo(docRight - flap, docTop);
        docPath.lineTo(docRight, docTop + flap);
        docPath.lineTo(docRight, docBottom - corner);
        docPath.quadTo(docRight, docBottom, docRight - corner, docBottom);
        docPath.lineTo(docLeft + corner, docBottom);
        docPath.quadTo(docLeft, docBottom, docLeft, docBottom - corner);
        docPath.close();
        strokePaint.setStrokeWidth(stroke);
        canvas.drawPath(docPath, strokePaint);

        // ---- 折角 ----
        flapPath.reset();
        flapPath.moveTo(docRight - flap, docTop);
        flapPath.lineTo(docRight - flap, docTop + flap);
        flapPath.lineTo(docRight, docTop + flap);
        canvas.drawPath(flapPath, strokePaint);

        // ---- 底部色带（左右各超出文档一点，与图片图标同款） ----
        float bandH = Math.max(dp(12f), docH * 0.135f);
        float bandW = docW * 1.14f;
        float bandLeft = docLeft - (bandW - docW) / 2f;
        float bandBottom = docBottom - docH * 0.02f;
        float bandTop = bandBottom - bandH;
        canvas.drawRect(bandLeft, bandTop, bandLeft + bandW, bandBottom, bandPaint);

        bandTextPaint.setTextSize(bandH * 0.66f);
        Paint.FontMetrics bandFm = bandTextPaint.getFontMetrics();
        float bandBaseline = bandTop + bandH / 2f - (bandFm.ascent + bandFm.descent) / 2f;
        canvas.drawText("TXT", bandLeft + bandW / 2f, bandBaseline, bandTextPaint);

        if (compact) return;

        // ---- 中间空白处：文件名 ----
        float textTop = docTop + flap + docH * 0.05f;
        float textBottom = bandTop - docH * 0.03f;
        if (textBottom - textTop < dp(8f)) return;

        float inset = stroke + docW * 0.07f;
        float textWidth = docW - inset * 2f;
        if (textWidth <= 0f) return;

        float size = Math.min(docW * 0.16f, (textBottom - textTop) * 0.40f);
        if (size < dp(7f)) return;
        namePaint.setTextSize(size);

        int maxLines = (int) ((textBottom - textTop) / (size * LINE_SPACING));
        maxLines = Math.max(1, Math.min(3, maxLines));

        layoutLines(fileName, textWidth, maxLines);
        if (lines.isEmpty()) return;

        Paint.FontMetrics fm = namePaint.getFontMetrics();
        float lineH = size * LINE_SPACING;
        float total = lines.size() * lineH;
        float startY = textTop + ((textBottom - textTop) - total) / 2f;
        float centerX = docLeft + docW / 2f;
        for (int i = 0; i < lines.size(); i++) {
            float baseline = startY + i * lineH + lineH / 2f - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(lines.get(i), centerX, baseline, namePaint);
        }
    }

    /** 按可用宽度把书名断成最多 {@code maxLines} 行，末行放不下就补省略号 */
    private void layoutLines(String text, float maxWidth, int maxLines) {
        lines.clear();
        if (text == null || text.isEmpty() || maxWidth <= 0f || maxLines <= 0) return;
        int i = 0;
        final int n = text.length();
        while (i < n && lines.size() < maxLines) {
            int count = namePaint.breakText(text, i, n, true, maxWidth, null);
            if (count <= 0) break;
            int end = i + count;
            if (end >= n) {
                lines.add(text.substring(i));
                return;
            }
            if (lines.size() == maxLines - 1) {
                // 还有剩余但已经最后一行 —— 逐步回退到一个能放下「…」的位置
                while (end > i && namePaint.measureText(text.substring(i, end) + "…") > maxWidth) {
                    end--;
                }
                int safeEnd = Math.max(i + 1, end);
                lines.add(text.substring(i, safeEnd) + "…");
                return;
            }
            // 尽量在分隔符处断行，别把英文单词/编号切碎
            int cut = end;
            int floor = i + count / 2;
            for (int k = end; k > floor; k--) {
                char c = text.charAt(k - 1);
                if (c == ' ' || c == '-' || c == '_' || c == '.' || c == '·' || c == '、') {
                    cut = k;
                    break;
                }
            }
            lines.add(text.substring(i, cut));
            i = cut;
        }
    }

    private float dp(float value) {
        return value * density;
    }

    @Override
    public void setAlpha(int alpha) {
        strokePaint.setAlpha(alpha);
        bandPaint.setAlpha(alpha);
        bandTextPaint.setAlpha(alpha);
        namePaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        strokePaint.setColorFilter(colorFilter);
        bandPaint.setColorFilter(colorFilter);
        bandTextPaint.setColorFilter(colorFilter);
        namePaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
