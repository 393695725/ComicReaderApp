package com.comicreader.activities;

import android.app.ProgressDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.cardview.widget.CardView;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.comicreader.R;
import com.comicreader.utils.ComicStorage;
import com.comicreader.utils.FileUtils;
import com.comicreader.utils.MaterialDialogs;
import com.comicreader.utils.PdfUtils;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * PDF 工具箱主页面：图片→PDF、PDF 合并、PDF→图片、PDF 拆分四个功能入口，
 * 点击后通过系统文件选择器多选，后台线程调用 PdfUtils 处理，进度与最近任务在本页展示。
 */
public class PdfToolsActivity extends AppCompatActivity {

    private static final int REQ_PICK = 1001;
    private static final int REQ_REORDER = 1002;
    private static final String PREFS = "pdf_tools_history";
    private static final String KEY_HISTORY = "history";
    private static final String[] TYPE_NAMES = {"图片转 PDF", "PDF 合并", "PDF 转图片", "PDF 拆分"};

    private int pendingType;
    private ComicStorage comicStorage;
    private ProgressDialog progressDialog;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private RecyclerView recentList;
    private RecentAdapter recentAdapter;
    private final List<HistoryItem> history = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pdf_tools);

        comicStorage = new ComicStorage(this);
        findViewById(R.id.back_btn).setOnClickListener(v -> finish());

        // 四个入口统一改用本应用文件浏览器（自带全选），按类型过滤文件
        findViewById(R.id.card_img_to_pdf).setOnClickListener(v ->
                pick(PdfUtils.TYPE_IMG_TO_PDF, FileBrowserActivity.PICK_MODE_IMAGE, "选择图片"));
        findViewById(R.id.card_merge_pdf).setOnClickListener(v ->
                pick(PdfUtils.TYPE_MERGE_PDF, FileBrowserActivity.PICK_MODE_PDF, "选择 PDF"));
        findViewById(R.id.card_pdf_to_img).setOnClickListener(v ->
                pick(PdfUtils.TYPE_PDF_TO_IMG, FileBrowserActivity.PICK_MODE_PDF, "选择 PDF"));
        findViewById(R.id.card_split_pdf).setOnClickListener(v ->
                pick(PdfUtils.TYPE_SPLIT_PDF, FileBrowserActivity.PICK_MODE_PDF, "选择 PDF"));

        recentList = findViewById(R.id.recent_list);
        recentList.setLayoutManager(new LinearLayoutManager(this));
        loadHistory();
        recentAdapter = new RecentAdapter(history);
        recentList.setAdapter(recentAdapter);
        refreshRecentVisibility();

        // 跟随设置里的日间/夜间，统一改背景、图标、文字配色（需在 adapter 就绪后调用，
        // 以便最近任务列表项也按当前模式着色）
        applyPdfToolsTheme();

        findViewById(R.id.clear_history_btn).setOnClickListener(v -> confirmClearHistory());
    }

    /**
     * 跟随设置里的日间/夜间，统一改页面背景、工具栏、图标、文字与卡片配色。
     * 应用使用运行时暗色标志（ComicStorage.loadDarkModeSetting），不依赖 night 资源限定符，
     * 因此在此按暗色标志逐项着色，与 FileBrowserActivity.applyDarkMode 同思路。
     */
    private void applyPdfToolsTheme() {
        boolean dark = comicStorage.loadDarkModeSetting();
        int pageBg = ContextCompat.getColor(this, dark ? R.color.windowBackground : R.color.file_item_bg_light);
        int cardBg = ContextCompat.getColor(this, dark ? R.color.cardBackground : R.color.white);
        int titleColor = ContextCompat.getColor(this, dark ? R.color.textPrimary : R.color.dialog_text_primary_light);
        int subColor = ContextCompat.getColor(this, dark ? R.color.textSecondary : R.color.dialog_text_secondary_light);
        int iconTint = ContextCompat.getColor(this, R.color.white); // 紫底白图标，昼夜通用

        // 窗口与根布局背景（根 LinearLayout 写死了 windowBackground，需一并覆盖）
        getWindow().getDecorView().setBackgroundColor(pageBg);
        View root = ((ViewGroup) findViewById(android.R.id.content)).getChildAt(0);
        if (root != null) root.setBackgroundColor(pageBg);

        // 工具栏：背景 + 返回图标 + 标题
        View toolbar = findViewById(R.id.toolbar);
        if (toolbar != null) toolbar.setBackgroundColor(pageBg);
        ImageView back = findViewById(R.id.back_btn);
        if (back != null) back.setColorFilter(titleColor);
        TextView title = findViewById(R.id.title);
        if (title != null) title.setTextColor(titleColor);

        // 副标题（对漫画 PDF 进行合并·拆分·转换）
        TextView subtitle = findViewById(R.id.pdf_tools_subtitle);
        if (subtitle != null) subtitle.setTextColor(subColor);

        // 四张功能卡片：背景 + 内部文字/图标
        int[] cardIds = {R.id.card_img_to_pdf, R.id.card_merge_pdf, R.id.card_pdf_to_img, R.id.card_split_pdf};
        for (int id : cardIds) {
            CardView card = findViewById(id);
            if (card == null) continue;
            card.setCardBackgroundColor(cardBg);
            styleCardContent(card, titleColor, subColor, iconTint);
        }

        // 最近任务标题
        TextView recentTitle = findViewById(R.id.recent_header_title);
        if (recentTitle != null) recentTitle.setTextColor(titleColor);

        // 最近任务列表项：背景与文字随昼夜（在 RecentAdapter.onBindViewHolder 内同步）
        if (recentAdapter != null) recentAdapter.setDark(dark);
    }

    /** 递归给卡片内文字（粗体=标题色、其余=副色）与图标（白）着色 */
    private void styleCardContent(ViewGroup vg, int titleColor, int subColor, int iconTint) {
        for (int i = 0; i < vg.getChildCount(); i++) {
            View c = vg.getChildAt(i);
            if (c instanceof TextView) {
                TextView tv = (TextView) c;
                boolean bold = tv.getTypeface() != null && tv.getTypeface().isBold();
                tv.setTextColor(bold ? titleColor : subColor);
            } else if (c instanceof ImageView) {
                ((ImageView) c).setColorFilter(iconTint);
            } else if (c instanceof ViewGroup) {
                styleCardContent((ViewGroup) c, titleColor, subColor, iconTint);
            }
        }
    }

    private void confirmClearHistory() {
        if (history.isEmpty()) return;
        MaterialDialogs.builder(this, comicStorage.loadDarkModeSetting())
                .setTitle("清除记录")
                .setMessage("确定要清除全部最近任务记录吗？此操作不可恢复。")
                .setPositiveButton("清除", (d, w) -> {
                    history.clear();
                    saveHistory();
                    if (recentAdapter != null) recentAdapter.notifyDataSetChanged();
                    refreshRecentVisibility();
                    FileUtils.makeText(this, "已清除记录");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshRecentVisibility() {
        int vis = history.isEmpty() ? View.GONE : View.VISIBLE;
        findViewById(R.id.recent_header).setVisibility(vis);
        recentList.setVisibility(vis);
    }

    /**
     * 启动本应用文件浏览器（纯选择器模式）：自带全选按钮，按 pickMode 过滤文件类型。
     * 确认后回传选中文件的绝对路径列表（有序），再由 onActivityResult 转成 Uri 处理。
     */
    private void pick(int type, String pickMode, String title) {
        pendingType = type;
        Intent intent = new Intent(this, FileBrowserActivity.class);
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_MODE, pickMode);
        intent.putExtra(FileBrowserActivity.EXTRA_PICK_TITLE, title);
        startActivityForResult(intent, REQ_PICK);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_PICK) {
            // 从文件浏览器（纯选择器模式）回传的绝对路径列表，转为 Uri
            ArrayList<String> paths = data.getStringArrayListExtra(FileBrowserActivity.EXTRA_SELECTED_PATHS);
            if (paths == null || paths.isEmpty()) {
                FileUtils.makeText(this, "未选择文件");
                return;
            }
            List<Uri> uris = new ArrayList<>();
            for (String p : paths) {
                uris.add(Uri.fromFile(new File(p)));
            }
            // 图片转 PDF / PDF 合并：多于 1 个文件时进入排序页
            if ((pendingType == PdfUtils.TYPE_IMG_TO_PDF || pendingType == PdfUtils.TYPE_MERGE_PDF)
                    && uris.size() > 1) {
                Intent re = new Intent(this, PdfReorderActivity.class);
                re.putExtra(PdfReorderActivity.EXTRA_TYPE, pendingType);
                re.putParcelableArrayListExtra(PdfReorderActivity.EXTRA_URIS, new ArrayList<>(uris));
                startActivityForResult(re, REQ_REORDER);
            } else {
                prepareAndRun(pendingType, uris);
            }
        } else if (requestCode == REQ_REORDER) {
            ArrayList<Uri> ordered = data.getParcelableArrayListExtra(PdfReorderActivity.EXTRA_ORDERED);
            if (ordered != null && !ordered.isEmpty()) {
                prepareAndRun(pendingType, ordered);
            }
        }
    }

    /**
     * 运行前检查首选输出是否已存在：已存在则提示用户，确认后自动以 “原名 (1)” 另存。
     */
    private void prepareAndRun(int type, List<Uri> uris) {
        File outDir = PdfUtils.getOutputDir(this);
        File desired = PdfUtils.suggestTarget(this, type, uris, outDir);
        if (desired.exists()) {
            final File renamed = PdfUtils.resolveNewFile(desired);
            MaterialDialogs.builder(this, comicStorage.loadDarkModeSetting())
                    .setTitle("文件已存在")
                    .setMessage(desired.getName() + " 已存在，将另存为：\n" + renamed.getName())
                    .setPositiveButton("继续", (d, w) -> runTask(type, uris))
                    .setNegativeButton("取消", null)
                    .show();
        } else {
            runTask(type, uris);
        }
    }

    private void runTask(int type, List<Uri> uris) {
        File outDir = PdfUtils.getOutputDir(this);
        showProgress();
        new Thread(() -> {
            try {
                PdfUtils.PdfTaskListener listener = new PdfUtils.PdfTaskListener() {
                    @Override
                    public void onProgress(int current, int total) {
                        mainHandler.post(() -> updateProgress(current, total));
                    }

                    @Override
                    public void onFinished(List<File> outputs) {
                        mainHandler.post(() -> {
                            dismissProgress();
                            String path = outputs.isEmpty() ? outDir.getAbsolutePath() : outputs.get(0).getAbsolutePath();
                            addHistory(type, path, outputs.size());
                            FileUtils.makeText(PdfToolsActivity.this,
                                    "处理完成，共 " + outputs.size() + " 个文件");
                        });
                    }

                    @Override
                    public void onError(String error) {
                        mainHandler.post(() -> {
                            dismissProgress();
                            FileUtils.makeText(PdfToolsActivity.this, "处理失败：" + error);
                        });
                    }
                };
                switch (type) {
                    case PdfUtils.TYPE_IMG_TO_PDF:
                        PdfUtils.imagesToPdf(this, uris, outDir, listener);
                        break;
                    case PdfUtils.TYPE_MERGE_PDF:
                        PdfUtils.mergePdfs(this, uris, outDir, listener);
                        break;
                    case PdfUtils.TYPE_PDF_TO_IMG:
                        PdfUtils.pdfToImages(this, uris, outDir, listener);
                        break;
                    case PdfUtils.TYPE_SPLIT_PDF:
                        PdfUtils.splitPdf(this, uris, outDir, listener);
                        break;
                }
            } catch (Exception e) {
                mainHandler.post(() -> {
                    dismissProgress();
                    FileUtils.makeText(PdfToolsActivity.this, "处理失败：" + e.getMessage());
                });
            }
        }).start();
    }

    private void showProgress() {
        progressDialog = new ProgressDialog(this);
        progressDialog.setMessage("处理中…");
        progressDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progressDialog.setCancelable(false);
        progressDialog.show();
    }

    private void updateProgress(int current, int total) {
        if (progressDialog != null && progressDialog.isShowing()) {
            progressDialog.setMax(Math.max(total, 1));
            progressDialog.setProgress(current);
            progressDialog.setMessage("处理中… " + current + "/" + total);
        }
    }

    private void dismissProgress() {
        if (progressDialog != null && progressDialog.isShowing()) {
            progressDialog.dismiss();
        }
    }

    // ===================== 最近任务 持久化 =====================
    private void loadHistory() {
        String raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_HISTORY, "");
        if (raw.isEmpty()) return;
        for (String line : raw.split(";")) {
            if (line.isEmpty()) continue;
            String[] parts = line.split("\\|\\|\\|");
            if (parts.length >= 4) {
                history.add(new HistoryItem(Integer.parseInt(parts[0]), parts[1], parts[2], parts[3]));
            }
        }
    }

    private void addHistory(int type, String path, int count) {
        String time = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date());
        history.add(0, new HistoryItem(type, TYPE_NAMES[type], path, time));
        if (history.size() > 20) history.remove(history.size() - 1);
        saveHistory();
        if (recentAdapter != null) recentAdapter.notifyDataSetChanged();
        refreshRecentVisibility();
    }

    private void saveHistory() {
        StringBuilder sb = new StringBuilder();
        for (HistoryItem h : history) {
            sb.append(h.type).append("|||").append(h.name).append("|||")
                    .append(h.path).append("|||").append(h.time).append(";");
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_HISTORY, sb.toString()).apply();
    }

    private static class HistoryItem {
        int type;
        String name;
        String path;
        String time;

        HistoryItem(int t, String n, String p, String tm) {
            type = t;
            name = n;
            path = p;
            time = tm;
        }
    }

    private static class RecentAdapter extends RecyclerView.Adapter<RecentAdapter.VH> {
        private final List<HistoryItem> items;
        private boolean dark = true;

        RecentAdapter(List<HistoryItem> items) {
            this.items = items;
        }

        void setDark(boolean dark) {
            this.dark = dark;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_recent_task, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            HistoryItem it = items.get(pos);
            String fname = it.path.contains("/") ? it.path.substring(it.path.lastIndexOf('/') + 1) : it.path;
            h.title.setText(it.name + "（" + fname + "）");
            h.sub.setText(it.time + " · " + it.path);
            // 背景与文字随昼夜（feat/recent_item_bg 固定深色，日间改用浅色表面）
            int itemBg = ContextCompat.getColor(h.itemView.getContext(),
                    dark ? R.color.cardBackground : R.color.white);
            int titleColor = ContextCompat.getColor(h.itemView.getContext(),
                    dark ? R.color.textPrimary : R.color.dialog_text_primary_light);
            int subColor = ContextCompat.getColor(h.itemView.getContext(),
                    dark ? R.color.textSecondary : R.color.dialog_text_secondary_light);
            h.itemView.setBackgroundColor(itemBg);
            h.title.setTextColor(titleColor);
            h.sub.setTextColor(subColor);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            TextView title;
            TextView sub;

            VH(View v) {
                super(v);
                title = v.findViewById(R.id.recent_title);
                sub = v.findViewById(R.id.recent_sub);
            }
        }
    }
}
