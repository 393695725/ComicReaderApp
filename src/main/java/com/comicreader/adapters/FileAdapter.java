package com.comicreader.adapters;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.comicreader.R;
import com.comicreader.utils.FileUtils;

import androidx.core.content.ContextCompat;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import android.util.Log;

public class FileAdapter extends RecyclerView.Adapter<FileAdapter.FileViewHolder> {

    private static final String TAG = "FileAdapter";

    private Context context;
    private List<File> fileList;
    private OnFileClickListener listener;

    public interface OnFileClickListener {
        void onFileClick(File file);
        void onFileLongClick(File file);
        void onSelectionChanged(int count);
    }

    private boolean isGridMode = false;
    private boolean isDarkMode = true; // 默认深色，与原硬编码配色一致
    private java.util.Set<String> addedPathSet; // HashSet O(1)查找
    // “以目录整体纳入书架”的目录绝对路径集合（O(1)判定“已添加”，免递归扫描子树）
    private java.util.Set<String> addedShelfDirSet;
    // 已添加电子书的“来源键”集合（文件名小写）。电子书导入后原路径不再可知，
    // 书库里的身份就是文件名，故按名比对；由电子书模块经 Intent 传入，只有电子书选择器非空。
    private java.util.Set<String> addedBookPathSet;
    // 电子书选择器是否允许「勾选文件夹」（整目录导入）：true 时目录可被多选，且目录会显示收藏图标
    private boolean allowFolderPick = false;
    // 目录「已添加」判定的缓存（key=目录绝对路径，value=是否整目录已导入）。
    // ★只在主线程读写：后台算完经 mainHandler 回投后再填，故无需加锁
    private final java.util.Map<String, Boolean> folderAddedCache = new java.util.HashMap<>();
    // 正在后台扫描中的目录（同一条目不重复派发任务）
    private final java.util.Set<String> folderScanPending = new java.util.HashSet<>();
    // 扫描任务的「代」：书库集合一变就 +1，让在途任务的结果作废，
    // 否则旧书库算出的判定会被写进新缓存（错标星标 / 错禁选）
    private int folderScanGeneration = 0;
    // ★递归扫目录树是重 IO（每个目录一次 listFiles），绝不能放在绑定（主线程）里 ——
    // 单线程队列串行跑，算完回主线程填缓存、只刷新受影响的那几行。
    // 这一条是「打开电子书添加时卡死黑屏」（APP_SCOUT_HANG）的根治点。
    private final java.util.concurrent.ExecutorService folderScanExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean released = false;
    /** 一次最多排队多少个目录扫描（防御：异常目录树不要把队列堆爆） */
    private static final int MAX_PENDING_FOLDER_SCANS = 64;

    // 多选态（LinkedHashSet 保序：全选=列表显示顺序，手选=点击先后顺序，
    // 图片转 PDF / PDF 合并依赖这个顺序作为初始页序）
    private boolean isSelectionMode = false;
    private java.util.Set<String> selectedPaths = new java.util.LinkedHashSet<>();

    // 纯文件选择器模式：null=默认（添加漫画），否则只允许勾选对应类型的文件
    // 取值见 FileBrowserActivity.PICK_MODE_*
    private String pickMode = null;

    /** 设置纯文件选择器模式（"image" / "pdf" / "txt"），null 表示默认的添加漫画模式 */
    public void setPickMode(String mode) {
        this.pickMode = mode;
        notifyDataSetChanged();
    }

    /**
     * 选择器模式下文件夹「整行点击」的语义（与 FileBrowserActivity.isPersistentPickerMode 同一口径）：
     * <ul>
     *   <li><b>true</b>（常驻多选的选择器模式，如 PDF 工具）：进入该目录。
     *       一进页面就是多选态，若整行点击也拿去勾选就永远进不去子目录；
     *       文件夹的勾选靠长按 / 点左侧多选框。</li>
     *   <li><b>false</b>（默认：漫画「添加漫画」与两步式的电子书「添加」）：勾选该文件夹。
     *       这两种都是「先自由浏览，点底部『选择』才进多选」，既然已经点过「选择」，
     *       整行点击自然应该是勾选条目 —— 与漫画添加目录完全一致（用户要求，2026-10-16）。</li>
     * </ul>
     */
    private boolean folderRowOpensInSelectionMode = false;

    /** 设置选择器模式下文件夹整行点击是否用于「进入目录」（见 {@link #folderRowOpensInSelectionMode}）。 */
    public void setFolderRowOpensInSelectionMode(boolean open) {
        if (this.folderRowOpensInSelectionMode == open) return;
        this.folderRowOpensInSelectionMode = open;
        if (isSelectionMode) notifyDataSetChanged();
    }

    public void setDarkMode(boolean darkMode) {
        if (isDarkMode == darkMode) return; // 没变不刷新
        isDarkMode = darkMode;
        notifyDataSetChanged();
    }

    public FileAdapter(Context context, List<File> fileList, OnFileClickListener listener,
                       List<String> addedComicPaths, List<String> addedShelfDirs) {
        this.context = context;
        this.fileList = fileList;
        this.listener = listener;
        setAddedComicPaths(addedComicPaths);
        setAddedShelfDirs(addedShelfDirs);
    }

    public void setAddedComicPaths(List<String> paths) {
        // 构建新集合（统一路径分隔符），用于与现有集合做内容对比
        java.util.Set<String> newSet = new java.util.HashSet<>();
        if (paths != null) {
            for (String p : paths) {
                newSet.add(p.replace("\\", "/"));
            }
        }
        // 内容未变化时直接返回：已添加漫画是全局状态，切换目录时不会变化。
        // 跳过重建 addedPathSet，可避免每次切目录都重算所有文件夹子树，
        // 这正是切换文件夹 / 上下滑动卡顿的根因。
        if (addedPathSet != null && addedPathSet.equals(newSet)) {
            return;
        }
        addedPathSet = newSet;
    }

    /** 设置“以目录整体纳入书架”的目录集合（与 addedPathSet 共用 O(1) 判定）。 */
    public void setAddedShelfDirs(List<String> dirs) {
        java.util.Set<String> newSet = new java.util.HashSet<>();
        if (dirs != null) {
            for (String d : dirs) {
                newSet.add(d.replace("\\", "/"));
            }
        }
        if (addedShelfDirSet != null && addedShelfDirSet.equals(newSet)) {
            return;
        }
        addedShelfDirSet = newSet;
    }

    /**
     * 设置「已添加电子书」的<b>绝对路径</b>集合（{@link FileUtils#pathKey(File)} 归一化），
     * 用于电子书选择器里的五角星与禁选。与书库侧同一把尺（见
     * {@code TxtLibraryManager#getAddedBookPaths()}），也是漫画侧 {@code setAddedComicPaths} 的同一口径。
     */
    public void setAddedBookPaths(List<String> paths) {
        java.util.Set<String> newSet = new java.util.HashSet<>();
        if (paths != null) {
            for (String k : paths) {
                if (k == null || k.isEmpty()) continue;
                // ★绝不做小写化：Linux 文件系统路径大小写敏感（曾经用文件名当键才需要）
                newSet.add(FileUtils.pathKey(k));
            }
        }
        if (addedBookPathSet != null && addedBookPathSet.equals(newSet)) {
            return;
        }
        addedBookPathSet = newSet;
        // 书库内容变了：清缓存 + 清在途标记 + 换代（在途任务的结果一律作废，不再回填）
        folderAddedCache.clear();
        folderScanPending.clear();
        folderScanGeneration++;
    }

    /**
     * 设置电子书选择器是否允许勾选「文件夹」（整目录导入）。
     * <p>漫画选择器不用设置 —— 它本来就允许勾选目录。</p>
     */
    public void setAllowFolderPick(boolean allow) {
        if (this.allowFolderPick == allow) return;
        this.allowFolderPick = allow;
        folderAddedCache.clear();
        folderScanPending.clear();
        folderScanGeneration++;
        notifyDataSetChanged();
    }

    public void setGridMode(boolean gridMode) {
        if (isGridMode == gridMode) return; // 模式没变，无需更新
        isGridMode = gridMode;
        // 不清除Glide全局缓存 — 只需要刷新当前RecyclerView即可
        notifyDataSetChanged();
    }

    // ===================== 多选态 =====================

    public boolean isSelectionMode() {
        return isSelectionMode;
    }

    public void enterSelectionMode() {
        if (isSelectionMode) return;
        isSelectionMode = true;
        notifyDataSetChanged();
    }

    public void exitSelectionMode() {
        if (!isSelectionMode) return;
        isSelectionMode = false;
        selectedPaths.clear();
        notifyDataSetChanged();
    }

    public boolean isSelected(File file) {
        return selectedPaths.contains(file.getAbsolutePath().replace("\\", "/"));
    }

    public void toggleSelection(File file) {
        if (file == null || !isSelectable(file)) return;
        String key = file.getAbsolutePath().replace("\\", "/");
        if (selectedPaths.contains(key)) {
            selectedPaths.remove(key);
        } else {
            selectedPaths.add(key);
        }
        notifyDataSetChanged();
        if (listener != null) {
            listener.onSelectionChanged(selectedPaths.size());
        }
    }

    public void selectAll() {
        for (int i = 0; i < fileList.size(); i++) {
            File f = fileList.get(i);
            if (!isParentDirectory(f, i) && isSelectable(f)) {
                selectedPaths.add(f.getAbsolutePath().replace("\\", "/"));
            }
        }
        notifyDataSetChanged();
        if (listener != null) {
            listener.onSelectionChanged(selectedPaths.size());
        }
    }

    public ArrayList<String> getSelectedPaths() {
        ArrayList<String> result = new ArrayList<>();
        result.addAll(selectedPaths);
        return result;
    }

    /**
     * 判断文件是否可被多选加入：仅【文件夹 / PDF / 电子书(EPUB、MOBI / TXT)】可选；
     * 图片、其他不支持的文件、以及【已添加过】的文件或文件夹均不可选
     * （长按不会进入/切换多选态，多选框也不显示）。
     * 注意：是否"已添加"与列表里展示的星形标记共用同一判定
     * （{@link #isFileAdded} / {@link #isSourceAdded}），
     * 因此已添加项与图片一样不可被多选。
     */
    public boolean isSelectable(File file) {
        if (file == null) return false;
        // 纯选择器模式：只允许勾选符合目标类型的“文件”；电子书选择器额外允许勾选「文件夹」
        // （整目录导入，见 allowFolderPick），此时目录整行点击仍用于进入目录、勾选靠长按/多选框
        if (pickMode != null) {
            // 电子书选择器允许勾选文件夹（整目录导入）：已全部导入过的目录不可再选，
            // 否则整个目录会被反复重导一遍（书库以文件名认书，重导只会覆盖同名副本）
            if (file.isDirectory()) {
                if (!allowFolderPick) return false;
                return !isFolderSourceAdded(file);
            }
            // 已添加过的电子书（TXT）不可再选：与列表里的五角星标记同一判定，
            // 否则同一本书能被反复勾选导入（导入只会覆盖同名副本，等于白做）
            if (isSourceAdded(file)) {
                return false;
            }
            String n = file.getName().toLowerCase(Locale.US);
            switch (pickMode) {
                case "image":
                    return FileUtils.isImageFile(n);
                case "pdf":
                    return FileUtils.isPdfFile(n);
                case "txt":
                    return FileUtils.isTxtFile(n);
                default:
                    return false;
            }
        }
        if (file.isDirectory()) {
            // 文件夹：路径整体已添加（图片漫画）或内部 PDF/电子书全部已添加（含子文件夹递归）时，视为不可再选
            if (isFolderAdded(file)) return false;
            return true;
        }
        // 文件：已添加过的项不可再选（与图片文件处理一致）
        if (isFileAdded(file.getAbsolutePath())) return false;
        String name = file.getName();
        return FileUtils.isPdfFile(name) || FileUtils.isEbookFile(name);
    }

    // 判断是否为父目录（返回上一级）
    private boolean isParentDirectory(File file, int position) {
        // 父目录总是添加在列表的第一个位置
        if (position == 0) {
            // 进一步验证：检查文件名是否为父目录名称（通常是上级目录的实际名称）
            // 或者检查是否是通过FileBrowserActivity添加的父目录
            String fileName = file.getName();

            // 从FileBrowserActivity的逻辑来看，父目录是通过getParentFile()获取的
            // 所以它的名称就是实际的父目录名称，而不是".."

            // 我们可以通过以下方式判断：
            // 1. 位置在第一个
            // 2. 如果列表中有其他文件，可以验证它是否是其他文件的父目录
            if (fileList.size() > 1) {
                File secondFile = fileList.get(1);
                if (secondFile != null) {
                    File secondFileParent = secondFile.getParentFile();
                    if (secondFileParent != null) {
                        // 检查第一个文件是否是第二个文件的父目录
                        boolean isParent = file.getAbsolutePath().equals(secondFileParent.getParentFile().getAbsolutePath());
                        return isParent;
                    }
                }
            }

            // 如果只有一个文件，也认为它是父目录（虽然这种情况很少见）
            return true;
        }
        return false;
    }

    @Override
    public int getItemViewType(int position) {
        // 区分宫格和列表模式，防止 RecyclerView 跨模式复用 ViewHolder
        return isGridMode ? 1 : 0;
    }

    @NonNull
    @Override
    public FileViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layoutId = viewType == 1 ? R.layout.file_item_grid : R.layout.file_item;
        View view = LayoutInflater.from(context).inflate(layoutId, parent, false);
        return new FileViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull FileViewHolder holder, int position) {
        File file = fileList.get(position);

        holder.fileNameTextView.setText(file.getName());
        if (!isGridMode && holder.filePathTextView != null) {
            if (isParentDirectory(file, position)) {
                // 返回上一级：保持原样（显示完整路径）
                holder.filePathTextView.setText(file.getAbsolutePath());
            } else if (file.isDirectory()) {
                // 文件夹：第二行显示文件夹内文件数量
                int itemCount = countFolderItems(file);
                holder.filePathTextView.setText(itemCount + " 项");
            } else {
                // 文件：第二行显示 后缀 + 大小(MB)
                String suffix = getFileSuffix(file.getName());
                String sizeText = formatSizeToMb(file.length());
                holder.filePathTextView.setText(suffix + "  " + sizeText);
            }
        }

        // 第三行：显示文件修改时间（即按时间排序所依据的时间，文件夹与文件均显示）
        if (holder.fileTimeTextView != null) {
            holder.fileTimeTextView.setText(formatFileTime(file.lastModified()));
        }

        // 强制重置ImageView的所有属性，防止ViewHolder复用导致的问题
        resetImageView(holder.fileIconImageView);
        // 隐藏 file_type_label，默认由各分支按需显示
        if (holder.fileTypeLabel != null) {
            holder.fileTypeLabel.setVisibility(View.GONE);
        }

        if (file.isDirectory()) {
            // 文件夹图标
            holder.fileIconImageView.setVisibility(View.VISIBLE);
            holder.fileIconImageView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);

            // 检查是否为父目录（返回上一级）
            boolean isParent = isParentDirectory(file, position);
            if (isParent) {
                // 父目录使用特殊图标
                holder.fileIconImageView.setImageResource(R.drawable.ic_parent_folder);
            } else {
                // 普通文件夹
                holder.fileIconImageView.setImageResource(R.drawable.ic_folder);
            }

            holder.fileArrowImageView.setVisibility(View.VISIBLE);

            // 检查文件夹是否已添加（图片文件夹整体添加，或 PDF/电子书全部已添加含子文件夹递归）。
            // 父目录（返回上一级）跳过判定，避免递归扫描整棵父目录树导致卡顿。
            // 已添加判定：漫画侧走路径集合（目录整体纳入书架）；电子书选择器里额外按
            // 「目录内 .txt 是否已全部导入」判定（书库以文件名认书），两者任一命中即打星
            boolean isAdded = isParent ? false
                    : (isFolderAdded(file) || isFolderSourceAdded(file));

            if (isAdded) {
                // 文件夹已添加，显示星形标记
                if (holder.pdfStarMarkImageView != null) {
                    holder.pdfStarMarkImageView.setVisibility(View.VISIBLE);
                    holder.pdfStarMarkImageView.bringToFront();
                }
            } else {
                if (holder.pdfStarMarkImageView != null) {
                    holder.pdfStarMarkImageView.setVisibility(View.GONE);
                }
            }

            // 隐藏勾选标记
            if (holder.checkmarkImageView != null) {
                holder.checkmarkImageView.setVisibility(View.GONE);
            }
        } else {
            // 检查是否为图片文件
            if (FileUtils.isImageFile(file.getName())) {
                // 图片文件 - 强制设置正确的尺寸和显示模式
                holder.fileIconImageView.setVisibility(View.VISIBLE);
                holder.fileIconImageView.setScaleType(ImageView.ScaleType.CENTER_CROP);

                // 确保ImageView尺寸固定
                ViewGroup.LayoutParams params = holder.fileIconImageView.getLayoutParams();
                if (params != null) {
                    params.width = isGridMode ? 300 : 150;
                    params.height = isGridMode ? 300 : 150;
                    holder.fileIconImageView.setLayoutParams(params);
                }

                // 使用Glide加载真实的图片缩略图，并指定固定尺寸
                int targetWidth = isGridMode ? 300 : 150;
                int targetHeight = isGridMode ? 300 : 150;

                // 先清除现有图片
                holder.fileIconImageView.setImageDrawable(null);

                Glide.with(context)
                        .load(file)
                        .override(targetWidth, targetHeight) // 强制指定固定尺寸
                        .centerCrop() // 使用centerCrop确保填充整个ImageView
                        .placeholder(R.drawable.ic_image)
                        .error(R.drawable.ic_image)
                        .diskCacheStrategy(DiskCacheStrategy.NONE) // 禁用磁盘缓存
                        .skipMemoryCache(true) // 跳过内存缓存
                        .into(holder.fileIconImageView);

                // 隐藏PDF星形标记
                if (holder.pdfStarMarkImageView != null) {
                    holder.pdfStarMarkImageView.setVisibility(View.GONE);
                }

                // 检查图片文件是否已添加
                boolean isAdded = isFileAdded(file.getAbsolutePath());
                if (isAdded) {
                    // 图片已添加，显示星形标记
                    if (holder.pdfStarMarkImageView != null) {
                        holder.pdfStarMarkImageView.setVisibility(View.VISIBLE);
                        holder.pdfStarMarkImageView.bringToFront();
                    }
                } else {
                    if (holder.pdfStarMarkImageView != null) {
                        holder.pdfStarMarkImageView.setVisibility(View.GONE);
                    }
                }
                // 隐藏勾选标记
                holder.checkmarkImageView.setVisibility(View.GONE);
            } else {
                // 检查是否为PDF文件
                if (file.getName().toLowerCase().endsWith(".pdf")) {
                    // PDF文件
                    holder.fileIconImageView.setVisibility(View.VISIBLE);
                    holder.fileIconImageView.setImageResource(R.drawable.ic_pdf);

                    // 检查PDF是否已添加
                    boolean isAdded = isFileAdded(file.getAbsolutePath());

                    // 根据添加状态显示或隐藏PDF星形标记
                    if (holder.pdfStarMarkImageView != null) {
                        if (isAdded) {
                            holder.pdfStarMarkImageView.setVisibility(View.VISIBLE);
                            holder.pdfStarMarkImageView.bringToFront();
                        } else {
                            holder.pdfStarMarkImageView.setVisibility(View.GONE);
                        }
                    } else {
                    }

                    if (isAdded) {
                        // PDF已添加，显示左下角勾选标记
                        if (holder.checkmarkImageView != null) {
                            holder.checkmarkImageView.setVisibility(View.VISIBLE);
                            // 设置左下角位置
                            setCheckmarkPosition(holder.checkmarkImageView, "bottom_left");
                            holder.checkmarkImageView.bringToFront();
                            holder.checkmarkImageView.invalidate();
                        } else {
                        }
                    } else {
                        if (holder.checkmarkImageView != null) {
                            holder.checkmarkImageView.setVisibility(View.GONE);
                        }
                    }
                } else if (FileUtils.isEpubFile(file.getName())) {
                    // EPUB 电子书 - 使用 ic_epub 图标（描边文件 + 色带 + 白字）
                    holder.fileIconImageView.setVisibility(View.VISIBLE);
                    holder.fileIconImageView.setImageResource(R.drawable.ic_epub);
                    if (holder.checkmarkImageView != null) {
                        holder.checkmarkImageView.setVisibility(View.GONE);
                    }

                    // 检查 EPUB 是否已添加
                    boolean isAdded = isFileAdded(file.getAbsolutePath());
                    if (holder.pdfStarMarkImageView != null) {
                        if (isAdded) {
                            holder.pdfStarMarkImageView.setVisibility(View.VISIBLE);
                            holder.pdfStarMarkImageView.bringToFront();
                        } else {
                            holder.pdfStarMarkImageView.setVisibility(View.GONE);
                        }
                    }
                } else if (FileUtils.isMobiFile(file.getName())) {
                    // MOBI 电子书 - 使用 ic_mobi 图标（描边文件 + 色带 + 白字）
                    holder.fileIconImageView.setVisibility(View.VISIBLE);
                    holder.fileIconImageView.setImageResource(R.drawable.ic_mobi);
                    if (holder.checkmarkImageView != null) {
                        holder.checkmarkImageView.setVisibility(View.GONE);
                    }

                    // 检查 MOBI 是否已添加
                    boolean isAdded = isFileAdded(file.getAbsolutePath());
                    if (holder.pdfStarMarkImageView != null) {
                        if (isAdded) {
                            holder.pdfStarMarkImageView.setVisibility(View.VISIBLE);
                            holder.pdfStarMarkImageView.bringToFront();
                        } else {
                            holder.pdfStarMarkImageView.setVisibility(View.GONE);
                        }
                    }
                } else if (FileUtils.isTxtFile(file.getName())) {
                    // TXT 文本 - 使用 ic_txt 图标（描边文件 + 色带 + 白字，橙黄），
                    // 与 PDF / EPUB / MOBI 三张图同一套版式
                    holder.fileIconImageView.setVisibility(View.VISIBLE);
                    holder.fileIconImageView.setImageResource(R.drawable.ic_txt);
                    if (holder.checkmarkImageView != null) {
                        holder.checkmarkImageView.setVisibility(View.GONE);
                    }

                    // 检查 TXT 是否已添加
                    boolean isAdded = isFileAdded(file.getAbsolutePath()) || isSourceAdded(file);
                    if (holder.pdfStarMarkImageView != null) {
                        if (isAdded) {
                            holder.pdfStarMarkImageView.setVisibility(View.VISIBLE);
                            holder.pdfStarMarkImageView.bringToFront();
                        } else {
                            holder.pdfStarMarkImageView.setVisibility(View.GONE);
                        }
                    }
                } else {
                    // 其他类型文件：沿用通用文件图标（蓝色 ic_file）
                    holder.fileIconImageView.setVisibility(View.VISIBLE);
                    holder.fileIconImageView.setImageResource(R.drawable.ic_file);
                    holder.checkmarkImageView.setVisibility(View.GONE);
                    // 星形标记仍按“已添加”显示：电子书侧按文件名判定（见 isSourceAdded），
                    // 与漫画的路径判定或起来，任一命中即打星
                    boolean isAdded = isFileAdded(file.getAbsolutePath()) || isSourceAdded(file);
                    if (holder.pdfStarMarkImageView != null) {
                        if (isAdded) {
                            holder.pdfStarMarkImageView.setVisibility(View.VISIBLE);
                            holder.pdfStarMarkImageView.bringToFront();
                        } else {
                            holder.pdfStarMarkImageView.setVisibility(View.GONE);
                        }
                    }
                }
            }
            holder.fileArrowImageView.setVisibility(View.GONE);
        }

        // ===== 昼夜主题：文字颜色 + 右侧箭头图标 + 卡片背景随设置改变 =====
        int nameColor = isDarkMode
                ? ContextCompat.getColor(context, android.R.color.white)
                : ContextCompat.getColor(context, R.color.dialog_text_primary_light);
        int pathColor = isDarkMode
                ? ContextCompat.getColor(context, R.color.textSecondary)
                : ContextCompat.getColor(context, R.color.dialog_text_secondary_light);
        int arrowColor = isDarkMode
                ? ContextCompat.getColor(context, android.R.color.white)
                : ContextCompat.getColor(context, android.R.color.black);

        holder.fileNameTextView.setTextColor(nameColor);
        if (holder.filePathTextView != null) {
            holder.filePathTextView.setTextColor(pathColor);
        }
        // 右侧箭头图标（仅文件夹项可见）随昼夜着色
        if (holder.fileArrowImageView.getVisibility() == View.VISIBLE) {
            holder.fileArrowImageView.setColorFilter(arrowColor,
                    android.graphics.PorterDuff.Mode.SRC_IN);
        }
        // 项卡片背景随昼夜（日间浅灰、夜间深色，避免在白底上显示黑卡）
        holder.itemView.setBackgroundColor(isDarkMode
                ? ContextCompat.getColor(context, R.color.cardBackground)
                : ContextCompat.getColor(context, R.color.file_item_bg_light));

        // ===== 多选态：白色多选框 + 选中底色/边框（图片等不支持的文件不显示多选框）=====
        if (holder.selectionCheckbox != null) {
            boolean selectable = isSelectable(file) && !isParentDirectory(file, holder.getAdapterPosition());
            boolean inSelection = isSelectionMode && selectable;
            if (inSelection) {
                boolean sel = isSelected(file);
                // 多选态隐藏旧的“已添加”绿色对钩，避免与新多选框视觉冲突
                if (holder.checkmarkImageView != null) {
                    holder.checkmarkImageView.setVisibility(View.GONE);
                }
                // 显示白色多选框：选中=蓝底白钩，未选中=白框空态
                holder.selectionCheckbox.setVisibility(View.VISIBLE);
                holder.selectionCheckbox.setImageResource(sel
                        ? R.drawable.ic_checkbox_checked
                        : R.drawable.ic_checkbox_unchecked);
                // 点「多选框」也切换选中：常驻多选的选择器模式（PDF 工具等）下，文件夹的整行
                // 点击被用来进入目录，勾选只能靠长按或这里，给一个明确、好点的勾选入口
                holder.selectionCheckbox.setOnClickListener(v -> toggleSelection(file));
                if (sel) {
                    // 选中行：底色 + 边框
                    holder.itemView.setBackgroundResource(R.drawable.bg_selected_item);
                } else {
                    holder.itemView.setBackgroundColor(isDarkMode
                            ? ContextCompat.getColor(context, R.color.cardBackground)
                            : ContextCompat.getColor(context, R.color.file_item_bg_light));
                }
            } else {
                // 普通模式 / 父目录：隐藏多选框，恢复普通卡片底色
                holder.selectionCheckbox.setVisibility(View.GONE);
                holder.selectionCheckbox.setOnClickListener(null);
                holder.itemView.setBackgroundColor(isDarkMode
                        ? ContextCompat.getColor(context, R.color.cardBackground)
                        : ContextCompat.getColor(context, R.color.file_item_bg_light));
            }
        }

        // ===== 名称跑马灯：仅列表模式下“被选中”的行，名称过长时滚动显示完整名称 =====
        // 目的：目录/文件名称过长会被省略号截断，多选时勾中后滚动一遍才能确认选的是哪一项；
        // 只让选中行滚动（未选中行仍用省略号收尾），避免整屏文字同时滚动干扰阅读。
        // 宫格模式不启用：名称是 2 行布局，改成单行跑马灯会让该格高度变化、网格出现错位。
        setMarqueeName(holder.fileNameTextView,
                !isGridMode && isSelectionMode && isSelected(file));

        holder.itemView.setOnClickListener(v -> {
            if (isSelectionMode) {
                // 常驻多选的选择器模式（folderRowOpensInSelectionMode，如 PDF 工具）：文件夹整行
                // 点击用于「进入目录」—— 一进页面就是多选，若整行点击也拿去勾选就永远进不去子目录；
                // 文件夹的勾选改由长按 / 点左侧多选框完成。
                // 两步式（漫画「添加漫画」与电子书「添加」）不走这里：点过「选择」就说明要勾选了，
                // 整行点击=勾选该文件夹（与漫画添加目录一致，用户要求 2026-10-16）。
                if (folderRowOpensInSelectionMode && file.isDirectory()) {
                    if (listener != null) listener.onFileClick(file);
                    return;
                }
                // 多选态：点击切换选中（父目录、图片等不支持的文件不可选）
                if (isParentDirectory(file, holder.getAdapterPosition()) || !isSelectable(file)) {
                    return;
                }
                toggleSelection(file);
            } else {
                listener.onFileClick(file);
            }
        });
        holder.itemView.setOnLongClickListener(v -> {
            if (isSelectionMode) {
                // 多选态：图片等不支持的文件长按不切换选中
                if (isParentDirectory(file, holder.getAdapterPosition()) || !isSelectable(file)) return true;
                toggleSelection(file);
            } else {
                // 普通态：图片等不支持选择的文件长按不进入多选态
                if (!isSelectable(file)) return true;
                listener.onFileLongClick(file);
            }
            return true;
        });
    }

    /**
     * 切换名称 TextView 的跑马灯：
     * <ul>
     *   <li>开启：改成单行 + MARQUEE 省略，并置选中态触发滚动（文字未超宽时不会滚，天然只在“过长”时滚动）；</li>
     *   <li>关闭：还原 XML 里的单行 + END 省略（省略号收尾）。</li>
     * </ul>
     * 注意 ViewHolder 会被复用，所以两态都要显式设置，不能只写开启分支。
     * setSelected 前后各调一次是为了在“已是选中态”的复绑场景下也产生一次真实的状态翻转，
     * 从而重新拉起跑马灯（setText 会重建 Layout 并停掉旧的滚动）。
     */
    private void setMarqueeName(TextView tv, boolean marquee) {
        if (tv == null) return;
        if (marquee) {
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            tv.setMarqueeRepeatLimit(-1); // -1 = marquee_forever，无限循环
            tv.setSelected(false);
            tv.setSelected(true);
        } else {
            tv.setSelected(false);
            tv.setSingleLine(false);
            tv.setMaxLines(1); // 还原 file_item.xml 的单行 + 省略号收尾
            tv.setEllipsize(TextUtils.TruncateAt.END);
        }
    }

    /**
     * 重置ImageView的所有状态，防止ViewHolder复用导致的显示问题
     */
    private void resetImageView(ImageView imageView) {
        if (imageView == null) return;

        // 清除现有图片
        imageView.setImageDrawable(null);

        // 重置显示属性
        imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        imageView.setAdjustViewBounds(false);
        imageView.setCropToPadding(false);
        imageView.setScaleX(1.0f);
        imageView.setScaleY(1.0f);
        imageView.setTranslationX(0.0f);
        imageView.setTranslationY(0.0f);
    }

    @Override
    public int getItemCount() {
        return fileList != null ? fileList.size() : 0;
    }



    /**
     * 检查文件是否已添加到漫画列表 (O(1) HashSet查找)
     */
    private boolean isFileAdded(String filePath) {
        if (addedPathSet == null || addedPathSet.isEmpty()) return false;
        return addedPathSet.contains(filePath.replace("\\", "/"));
    }

    /**
     * 电子书（TXT）是否已在书库里（O(1) 查找，按<b>绝对路径</b>比对，见 {@link FileUtils#pathKey(File)}）。
     *
     * <p>★<b>与漫画同口径：只看路径</b>。电子书库里的 {@code path} 就是用户磁盘上的原文件
     * （{@code TxtBook#getPath()}），路径既唯一又稳定，不像曾经的「文件名 + 字节数」那样会把
     * **不同目录下的同名同大小文件**认成同一本（打星又勾不上）。</p>
     *
     * <p>★按路径判定<b>不依赖 stat</b>：缺「所有文件访问」权限时 {@code File.length()} /
     * {@code exists()} 会给出假值，而路径串照样拿得到 —— 不会再因为权限问题误打星
     * （2026-10-16 那两次误报的根子，就是拿 stat 结果当依据）。</p>
     *
     * <p>集合由电子书模块经 {@link #setAddedBookPaths(List)} 传入；
     * 集合为空时恒 false（PDF / 图片等选择器不受影响）。</p>
     */
    private boolean isSourceAdded(File file) {
        if (file == null || file.isDirectory()) return false;
        if (addedBookPathSet == null || addedBookPathSet.isEmpty()) return false;
        return addedBookPathSet.contains(FileUtils.pathKey(file));
    }

    /**
     * 判定文件夹是否已添加（用于星形标记与可选择性）：
     * 1) 图片漫画文件夹整体添加（addedPathSet 命中该目录路径）；或
     * 2) 该目录曾以“整体纳入书架”（勾选创建书架）方式加入（addedShelfDirSet 命中）。
     * 两个集合均为 O(1) 查询，无需递归扫描子树，渲染列表时无 IO、无卡顿。
     */
    private boolean isFolderAdded(File folder) {
        if (folder == null || !folder.isDirectory()) return false;
        String key = folder.getAbsolutePath().replace("\\", "/");
        if (addedPathSet != null && addedPathSet.contains(key)) return true;
        return addedShelfDirSet != null && addedShelfDirSet.contains(key);
    }

    /**
     * 电子书选择器：目录是否「已添加」—— 目录（含各级子目录）内的 .txt 全部已在书库里
     * （按绝对路径比对，见 {@link #isSourceAdded}）。目录里没有任何 .txt 时恒 false。
     * 结果按目录路径缓存，避免列表滚动时反复递归扫描子树。
     */
    private boolean isFolderSourceAdded(File folder) {
        if (!allowFolderPick || folder == null || !folder.isDirectory()) return false;
        if (addedBookPathSet == null || addedBookPathSet.isEmpty()) return false;
        String key = folder.getAbsolutePath().replace("\\", "/");
        Boolean cached = folderAddedCache.get(key);
        if (cached != null) return cached;
        // ★结论未知时先按「未添加」渲染，并派一个后台任务去算；算完回主线程填缓存、只刷新这一行。
        // 绝不能在这里同步递归扫描 —— 那是主线程卡死（黑屏）的直接原因。
        scheduleFolderScan(key);
        return false;
    }

    /**
     * 派发一次「目录内 .txt 是否已全部导入」的后台扫描（同一目录不会重复排队）。
     * <p>结果经 {@link #mainHandler} 回主线程后：填缓存 → 若变成「已添加」则顺手摘掉它的选中态
     * → 只刷新列表里正好是这个目录的那几行（不整表重绑）。</p>
     */
    private void scheduleFolderScan(String dirKey) {
        if (released || dirKey == null) return;
        if (folderScanPending.contains(dirKey)) return;
        if (folderScanPending.size() >= MAX_PENDING_FOLDER_SCANS) return;
        folderScanPending.add(dirKey);
        final int generation = folderScanGeneration;
        final java.util.Set<String> keys = addedBookPathSet; // 快照引用：书库一变就会被换代作废
        folderScanExecutor.execute(() -> {
            final boolean added = FileUtils.isAllTxtAdded(new File(dirKey), keys);
            mainHandler.post(() -> {
                if (released || generation != folderScanGeneration) return; // 页面已销毁 / 书库已变化
                folderScanPending.remove(dirKey);
                folderAddedCache.put(dirKey, added);
                if (added) onFolderBecameAdded(dirKey);
                refreshFolderRow(dirKey);
            });
        });
    }

    /** 后台扫描结果回填后，只刷新列表里「正好是这个目录」的那些行，避免整表重绑。 */
    private void refreshFolderRow(String dirKey) {
        if (fileList == null) return;
        for (int i = 0; i < fileList.size(); i++) {
            File f = fileList.get(i);
            if (f != null && f.isDirectory() && dirKey.equals(f.getAbsolutePath().replace("\\", "/"))) {
                notifyItemChanged(i);
            }
        }
    }

    /** 扫描完发现「整目录已导入」：它随即变为不可勾选，若已在选中集合里就摘掉并通知宿主。 */
    private void onFolderBecameAdded(String dirKey) {
        if (selectedPaths.remove(dirKey) && listener != null) {
            listener.onSelectionChanged(selectedPaths.size());
        }
    }

    /**
     * 释放后台扫描线程。宿主 Activity 在 {@code onDestroy} 里调用；
     * 调用后在途任务的结果一律丢弃（不再触碰缓存与列表）。
     */
    public void release() {
        released = true;
        folderScanPending.clear();
        folderScanExecutor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
    }

    // 注：原 computeFolderState 递归扫描子树的逻辑已移除 —— “已添加”判定改为
    // addedPathSet / addedShelfDirSet 的 O(1) 查询（见 isFolderAdded）。

    /** 统计文件夹内的条目数量（文件 + 子文件夹） */
    private int countFolderItems(File dir) {
        File[] children = dir.listFiles();
        return children != null ? children.length : 0;
    }

    /** 取文件后缀（大写），无后缀返回 FILE */
    private String getFileSuffix(String name) {
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot < name.length() - 1) {
            return name.substring(dot + 1).toUpperCase(Locale.US);
        }
        return "FILE";
    }

    /** 字节数格式化为 MB（保留 1 位小数） */
    private String formatSizeToMb(long bytes) {
        double mb = bytes / (1024.0 * 1024.0);
        return String.format(Locale.US, "%.1f MB", mb);
    }



    /**
     * 设置勾选标记的位置
     */
    private void setCheckmarkPosition(ImageView checkmarkView, String position) {
        if (checkmarkView == null) {
            Log.i(TAG, "FileAdapter: checkmarkView 为 null");
            return;
        }

        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) checkmarkView.getLayoutParams();
        if (params == null) {
            params = new ViewGroup.MarginLayoutParams(40, 40); // 默认大小
            Log.i(TAG, "FileAdapter: 创建新的 LayoutParams");
        }

        switch (position) {
            case "bottom_right":
                // 右下角
                params.setMargins(0, 0, 8, 8);
                break;
            case "bottom_left":
                // 左下角
                params.setMargins(8, 0, 0, 8);
                break;
            case "top_right":
                // 右上角（多选勾选标记）
                params.setMargins(0, 8, 8, 0);
                break;
            default:
                params.setMargins(0, 0, 0, 0);
                break;
        }

        checkmarkView.setLayoutParams(params);
        checkmarkView.bringToFront(); // 确保勾选标记显示在最上层
        Log.i(TAG, "FileAdapter: 设置勾选标记位置为 " + position + ", margins: " +
                params.leftMargin + "," + params.topMargin + "," +
                params.rightMargin + "," + params.bottomMargin);
    }

    // 文件修改时间格式化器（主线程顺序绑定，非线程安全类在此单线程环境下复用安全）
    private static final java.text.SimpleDateFormat FILE_TIME_FORMAT =
            new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault());

    private static String formatFileTime(long timeMillis) {
        if (timeMillis <= 0) return "";
        return FILE_TIME_FORMAT.format(new java.util.Date(timeMillis));
    }

    public static class FileViewHolder extends RecyclerView.ViewHolder {
        ImageView fileIconImageView;
        TextView fileTypeLabel;
        TextView fileNameTextView;
        TextView filePathTextView;
        TextView fileTimeTextView; // 第三行：文件修改时间
        ImageView fileArrowImageView;
        ImageView checkmarkImageView; // 勾选标记（已添加绿色对钩）
        ImageView selectionCheckbox; // 多选框（白色框/白钩）
        ImageView pdfStarMarkImageView; // PDF星形标记

        public FileViewHolder(@NonNull View itemView) {
            super(itemView);
            fileIconImageView = itemView.findViewById(R.id.file_icon);
            fileTypeLabel = itemView.findViewById(R.id.file_type_label);
            fileNameTextView = itemView.findViewById(R.id.file_name);
            // 宫格模式下没有filePathTextView，所以可能为null
            try {
                filePathTextView = itemView.findViewById(R.id.file_path);
            } catch (Exception e) {
                filePathTextView = null;
            }
            // 宫格模式下没有fileTimeTextView（第三行时间），同样可能为null
            try {
                fileTimeTextView = itemView.findViewById(R.id.file_time);
            } catch (Exception e) {
                fileTimeTextView = null;
            }
            fileArrowImageView = itemView.findViewById(R.id.file_arrow);
            checkmarkImageView = itemView.findViewById(R.id.file_checkmark);
            selectionCheckbox = itemView.findViewById(R.id.selection_checkbox);
            try {
                pdfStarMarkImageView = itemView.findViewById(R.id.pdf_star_mark);
            } catch (Exception e) {
                pdfStarMarkImageView = null;
            }
        }
    }
}