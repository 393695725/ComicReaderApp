package com.comicreader.activities;

import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.comicreader.R;
import com.comicreader.utils.PdfUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 排序页：图片→PDF 与 PDF 合并前，先让用户拖动调整顺序。
 * 进入：EXTRA_TYPE + EXTRA_URIS（选中文件）
 * 退出：RESULT_OK + EXTRA_ORDERED（调整后的 Uri 顺序）
 */
public class PdfReorderActivity extends AppCompatActivity {

    public static final String EXTRA_TYPE = "type";
    public static final String EXTRA_URIS = "uris";
    public static final String EXTRA_ORDERED = "ordered";

    private int type;
    private ArrayList<Uri> uris;
    private ArrayList<Bitmap> thumbs;
    private boolean isImage;
    private ReorderAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_pdf_reorder);

        type = getIntent().getIntExtra(EXTRA_TYPE, PdfUtils.TYPE_IMG_TO_PDF);
        uris = getIntent().getParcelableArrayListExtra(EXTRA_URIS);
        if (uris == null) uris = new ArrayList<>();

        isImage = (type == PdfUtils.TYPE_IMG_TO_PDF);

        TextView title = findViewById(R.id.reorder_title);
        title.setText(isImage ? "调整图片顺序" : "调整 PDF 顺序");

        Button start = findViewById(R.id.reorder_start);
        start.setText(isImage ? "生成 PDF" : "合并 PDF");

        findViewById(R.id.reorder_back).setOnClickListener(v -> finish());

        RecyclerView recycler = findViewById(R.id.reorder_list);
        recycler.setLayoutManager(new LinearLayoutManager(this));

        thumbs = isImage ? new ArrayList<>() : null;
        if (isImage) {
            for (int i = 0; i < uris.size(); i++) thumbs.add(null);
            loadThumbsInBackground();
        }
        adapter = new ReorderAdapter(uris, thumbs, isImage);
        recycler.setAdapter(adapter);

        ItemTouchHelper helper = new ItemTouchHelper(
                new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
                    @Override
                    public boolean onMove(@NonNull RecyclerView rv, @NonNull RecyclerView.ViewHolder a,
                                          @NonNull RecyclerView.ViewHolder b) {
                        adapter.move(a.getBindingAdapterPosition(), b.getBindingAdapterPosition());
                        return true;
                    }

                    @Override
                    public void onSwiped(@NonNull RecyclerView.ViewHolder vh, int dir) {
                    }
                });
        helper.attachToRecyclerView(recycler);

        start.setOnClickListener(v -> {
            ArrayList<Uri> ordered = new ArrayList<>(adapter.getUris());
            if (thumbs != null) {
                for (Bitmap bm : thumbs) {
                    if (bm != null && !bm.isRecycled()) bm.recycle();
                }
            }
            android.content.Intent res = new android.content.Intent();
            res.putParcelableArrayListExtra(EXTRA_ORDERED, ordered);
            setResult(RESULT_OK, res);
            finish();
        });
    }

    private void loadThumbsInBackground() {
        new Thread(() -> {
            for (int i = 0; i < uris.size(); i++) {
                Bitmap bm = PdfUtils.loadThumb(this, uris.get(i), 200);
                if (i < thumbs.size()) thumbs.set(i, bm);
            }
            runOnUiThread(() -> adapter.notifyDataSetChanged());
        }).start();
    }

    private static class ReorderAdapter extends RecyclerView.Adapter<ReorderAdapter.VH> {
        private final List<Uri> uris;
        private final List<Bitmap> thumbs;
        private final boolean isImage;

        ReorderAdapter(List<Uri> uris, List<Bitmap> thumbs, boolean isImage) {
            this.uris = uris;
            this.thumbs = thumbs;
            this.isImage = isImage;
        }

        List<Uri> getUris() {
            return uris;
        }

        void move(int from, int to) {
            if (from < 0 || to < 0 || from >= uris.size() || to >= uris.size()) return;
            Collections.swap(uris, from, to);
            if (thumbs != null) Collections.swap(thumbs, from, to);
            notifyItemMoved(from, to);
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_reorder, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            Uri uri = uris.get(pos);
            h.title.setText(PdfUtils.getDisplayName(h.itemView.getContext(), uri));
            h.index.setText(String.valueOf(pos + 1));
            if (isImage) {
                Bitmap bm = (thumbs != null && pos < thumbs.size()) ? thumbs.get(pos) : null;
                if (bm != null && !bm.isRecycled()) {
                    h.thumb.setImageBitmap(bm);
                    h.thumb.setVisibility(View.VISIBLE);
                } else {
                    h.thumb.setVisibility(View.GONE);
                }
                h.pdfIcon.setVisibility(View.GONE);
            } else {
                h.thumb.setVisibility(View.GONE);
                h.pdfIcon.setVisibility(View.VISIBLE);
            }
        }

        @Override
        public int getItemCount() {
            return uris.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            ImageView thumb;
            ImageView pdfIcon;
            TextView title;
            TextView index;

            VH(View v) {
                super(v);
                thumb = v.findViewById(R.id.thumb);
                pdfIcon = v.findViewById(R.id.pdf_icon);
                title = v.findViewById(R.id.item_title);
                index = v.findViewById(R.id.item_index);
            }
        }
    }
}
