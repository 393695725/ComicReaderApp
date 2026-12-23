package com.comicreader.adapters.ebook;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.comicreader.R;
import com.comicreader.models.ebook.EbookGroup;
import com.comicreader.models.ebook.TxtBook;
import com.comicreader.utils.ebook.EbookSettings;

import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 电子书书架条目适配器。支持：
 * <ul>
 *   <li>单本电子书（宫格 / 列表两种布局）；</li>
 *   <li><b>分组</b>（与单本电子书混排、按同一套排序规则排序）；</li>
 *   <li>多选（选择集按<b>稳定键</b>存：书 = 文件路径，分组 = {@code "g:"+分组id}）；</li>
 *   <li>长按拖动期间的顺序（由宿主 {@code ItemTouchHelper} 通过 {@link #moveInDragOrder} 直接驱动）。</li>
 * </ul>
 * 结构与漫画侧 {@code ComicAdapter} 对等，只是把「漫画 / 封面图」换成了「电子书 / 名字配色封面」。
 */
public class EbookBookAdapter extends RecyclerView.Adapter<EbookBookAdapter.VH> {

    /** 多选状态的回调：交由外部（EbookLibraryFragment）处理打开/进入多选/计数更新 */
    public interface BookActionListener {
        void onOpen(TxtBook book);

        /** 首次长按进入多选模式 */
        void onSelectionModeEnter();

        /** 选中集合发生变化（增/减） */
        void onSelectionChanged();

        /** 点击分组卡片（打开分组浮层） */
        void onGroupClick(EbookGroup group);

        /**
         * 长按分组卡片 —— <b>普通态</b>：与长按单本电子书完全一致，只负责进入多选并选中该分组，
         * <b>不弹任何菜单</b>。进入多选后再长按一次即升级为拖动。
         */
        void onGroupLongClickEnterSelection(EbookGroup group);

        /** 点击分组卡片上的收藏星标（分组也可收藏，与书架收藏同一套语义） */
        void onGroupFavoriteClick(EbookGroup group);

        /** 点击单本电子书封面右下角的收藏星标（与漫画卡片同一套逻辑：收藏项恒排在最前） */
        void onBookFavoriteClick(TxtBook book);
    }

    /** 多选状态（跨页共享，由各页适配器引用同一实例）。<b>键</b>：书 = 文件路径，分组 = "g:"+id。 */
    public static class SelectionState {
        public boolean active = false;
        public final Set<String> selected = new HashSet<>();
    }

    /**
     * 长按条目的接管钩子：宿主（书架页）可以把「多选态里的长按」升级成「继续保持按压 → 开始拖动」。
     * 返回 true 表示已受理（计时已排上）。普通态的长按不调用它。
     */
    public interface DragPressHandler {
        boolean onDragPress(String dragKey, boolean isGroup);
    }

    /**
     * 分组条目的稳定键前缀。单本电子书的键就是它的绝对路径（以 "/" 开头，天然不会与它冲突），
     * 这样 Fragment 里大量「按 path 操作」的既有代码可以原样复用。
     */
    public static final String KEY_PREFIX_GROUP = "g:";

    /** 判断一个选择/拖动键是否为分组键。 */
    public static boolean isGroupKey(String key) {
        return key != null && key.startsWith(KEY_PREFIX_GROUP);
    }

    /** 分组键 → 分组 id。 */
    public static String groupIdOf(String key) {
        return isGroupKey(key) ? key.substring(KEY_PREFIX_GROUP.length()) : null;
    }

    // 书封配色（温暖、适合做书脊书架的色系）
    private static final int[] COVER_PALETTE = {
            0x8D3B2E, // 深红
            0x2E5E4F, // 墨绿
            0x274472, // 藏青
            0x5A4E2E, // 橄榄褐
            0x4A2E5E, // 紫
            0x1F5C6B, // 青
            0x6B3F1F, // 赭石
            0x3A3A52  // 石板
    };

    // viewType：宫格 / 列表各自独立，切换视图大小或分组/单本切换时强制 ViewHolder 重建
    private static final int VIEW_BOOK = 0;
    private static final int VIEW_BOOK_LIST = 1;
    private static final int VIEW_GROUP = 2;
    private static final int VIEW_GROUP_LIST = 3;

    // 分组卡片封面最多拼贴的张数（2×2 槽位）
    private static final int GROUP_COVER_MAX = 4;
    // 分组缩略图外框色（与漫画分组彩框同一支紫色，深浅底都看得见）
    private static final int GROUP_FRAME_STROKE = 0xFF7C6CFF;

    /**
     * 封面宽高比（高 / 宽），用于「视图大小」切换时<b>长宽等比</b>缩放。
     * <p>取值口径：以布局文件给「中（每行 3 个）」定的封面高 170dp 反推 ——
     * 3 列时列宽 (屏宽−16dp)/3、封面内宽再减 16dp，170dp ÷ 内宽 ≈ <b>1.55</b>
     * （在 1080px / density 2.75 的机器上正好是 1.55）。取 1.55 后：
     * 中（3 列）封面高度与改动前完全一致，大（2 列）/ 小（4 列）才是真正的等比缩放。</p>
     * <p>★分组卡片的拼贴尺寸走同一条比例（ebook_group_item.xml 的
     * {@code layout_constraintDimensionRatio="20:31"} ≈ 1.55），这样两类卡片同高，混排不参差；
     * 只改这里不改布局、或反过来，都会让两类卡片高度对不上。</p>
     */
    private static final float COVER_ASPECT = 1.55f;
    /** 宫格条目左右 padding（ebook_item_book.xml 的 8dp，两侧合计 16dp） */
    private static final int GRID_ITEM_PADDING_DP = 16;

    private final Context context;
    private List<TxtBook> books;
    private final BookActionListener listener;
    private final SelectionState state;
    private final EbookSettings settings;
    private boolean listMode = false;   // true=列表(纵向行式文件预览样式)

    /**
     * 书架/列表文字色（宿主下发的「自定义文字色」；<b>0 = 未自定义</b>，回落到昼夜内置主/次文字色）。
     * <p>★绝不能塞电子书主题色 accent —— 它的默认值是主题亮红（{@code EBK_ACCENT_RED}），
     * 一旦当文字色用，列表视图的书名与分组名会整片变红（用户明确不要）。accent 只用于
     * 滑动条 / 百分比徽标 / Tab 指示器 / 选中描边这类「强调」用途。
     */
    public int listTextColor = 0;

    // ==================== 分组与混排 ====================

    /** 分组列表（与电子书一起按同一规则排序）；为空时行为与「没有分组功能」完全一致 */
    private List<EbookGroup> groupList = new ArrayList<>();

    /**
     * 排序方式：取值与 EbookSettings.ebookSort 的编码一一对应
     * （0=名称正序 1=名称倒序 2=最近打开在前 3=最近打开在后 4=大小正序 5=大小倒序）。
     * 分组本身没有「最后打开时间 / 文件大小」，由宿主用组内成员折算后写进 EbookGroup
     * （sortTime / sortSize，见 {@link EbookGroup#setSortStats}）。
     */
    private int sortType = 0;

    // 混排后的显示顺序：编码 >=0 表示 books 的下标；<0 表示分组，分组下标 = -code-1
    private int[] orderCodes = null;
    private boolean orderValid = false;
    // 在 orderCodes 基础上按搜索关键字过滤后的实际显示顺序
    private final List<Integer> displayCodes = new ArrayList<>();

    // 拖动期间为 true：显示顺序不再由排序规则推导，而是由 ItemTouchHelper 通过 moveInDragOrder()
    // 直接驱动 displayCodes（这样「拖到哪里就插到哪里」的实时让位才对得上）
    private boolean dragOrderActive = false;

    // ★「多选整批拖动」期间临时隐去绘制的键（书 = 路径 / 分组 = "g:<id>"）。
    // 只设 INVISIBLE、**不从显示序列里删**（见 onBindViewHolder）：删掉会让后面的条目顺移填补，
    // 整个列表在长按那一瞬重排，用户看不清是从哪一格拿起来的。传 null / 空集合 = 全部还原。
    private final Set<String> dragHiddenKeys = new HashSet<>();

    private DragPressHandler dragPressHandler;

    // 固定 item 宽度(px)：>0 时网格条目的宽高都钉死成「视图大小」算出的固定值，
    // 不再随 RecyclerView 的实测尺寸漂移（见 applyFixedGridSize）；0 = 不固定。
    private int fixedItemWidth = 0;
    // 固定 item 高度(px)缓存，索引 0=单本书卡片 / 1=分组卡片（0=还没量过）
    private final int[] gridFixedHeight = new int[2];
    /**
     * 「量尺寸」与「取父容器」用的 RecyclerView（onCreateViewHolder 拿到的 parent 就是它）。
     * <p>★<b>绝不能用 itemView.getParent()</b>：RecyclerView 在绑数据之前会先把条目从自己身上
     * detach（→ {@code ViewGroup} 把 {@code mParent} 置为 null），绑定发生在 {@code addView} <b>之前</b>，
     * 所以 {@code onBindViewHolder} 里判 {@code getParent() instanceof ViewGroup} <b>恒为 false</b> ——
     * 于是「钉死宽高」这一步每次都被早退掉，条目尺寸永远停在布局文件的静态值上。
     * 症状极具辨识度：<b>改「视图大小」只有宽度变（宽度由 GridLayoutManager 按跨度给）、
     * 封面高度与字号都不跟着变</b>；而同一段里不依赖 getParent() 的文字缩放却能生效。</p>
     */
    private ViewGroup sizeParent;

    // ==================== 「视图大小」下的文字缩放 ====================
    // 卡片尺寸随「视图大小」（每行 2/3/4 个）变，文字必须同比例跟随，
    // 否则「小图大字 / 大图小字」，且卡片长宽变了文字还停在原尺寸。
    // 基准取「中（每行 3 个）」的列宽：3 列时缩放为 1，与既有观感完全一致。
    private static final float BASE_COVER_TITLE_SP = 16f;    // ebook_item_book.xml → ebook_cover_title
    private static final float BASE_SUB_SP = 11f;            // ebook_item_sub（封面下方那行小字）
    private static final float BASE_GROUP_LABEL_SP = 12f;    // ebook_group_item.xml → ebook_group_label
    private static final float BASE_GROUP_COUNT_SP = 10f;    // ebook_group_count（左上角数量角标）
    private static final float BASE_GROUP_TILE_SP = 8f;      // 拼贴 2×2 四格里的书名
    private static final float GRID_TEXT_SCALE_MIN = 0.7f;   // 字号缩放的安全区间
    private static final float GRID_TEXT_SCALE_MAX = 1.7f;
    /** 宫格文字相对「3 列」的缩放系数；列表模式固定 1（行式布局的文字保持布局默认） */
    private float gridTextScale = 1f;

    public EbookBookAdapter(Context context, List<TxtBook> books, BookActionListener listener,
                            SelectionState state, EbookSettings settings) {
        this.context = context;
        this.books = books;
        this.listener = listener;
        this.state = state;
        this.settings = settings;
    }

    public List<TxtBook> getBooks() {
        return books;
    }

    public void setBooks(List<TxtBook> books) {
        this.books = books;
        invalidateOrder();
        notifyDataSetChanged();
    }

    /** 设置分组列表（与电子书一起按同一规则排序）；传空列表即关闭分组展示 */
    public void setGroups(List<EbookGroup> groups) {
        this.groupList = (groups != null) ? groups : new ArrayList<EbookGroup>();
        invalidateOrder();
        notifyDataSetChanged();
    }

    public List<EbookGroup> getGroups() {
        return groupList;
    }

    public void setListMode(boolean listMode) {
        this.listMode = listMode;
        notifyDataSetChanged();
    }

    /** 设置排序方式（取值同 EbookSettings.ebookSort 编码），分组与电子书一起重排 */
    public void setSortType(int type) {
        if (this.sortType == type) return;
        this.sortType = type;
        invalidateOrder();
        notifyDataSetChanged();
    }

    public int getSortType() {
        return sortType;
    }

    /** 重新计算「分组 + 电子书」的混排顺序并刷新（外部直接改动列表内容后调用）。 */
    public void refreshMixedOrder() {
        invalidateOrder();
        notifyDataSetChanged();
    }

    public void setDragPressHandler(DragPressHandler handler) {
        this.dragPressHandler = handler;
    }

    // ==================== 顺序（排序 / 搜索过滤 / 拖动） ====================

    private void invalidateOrder() {
        orderValid = false;
    }

    private void ensureOrder() {
        // 拖动期间显示顺序由 moveInDragOrder 直接维护，绝不能被排序规则重建覆盖
        if (dragOrderActive) return;
        int expected = (books == null ? 0 : books.size()) + (groupList == null ? 0 : groupList.size());
        if (!orderValid || orderCodes == null || orderCodes.length != expected) {
            rebuildOrder();
        }
    }

    /** 开始拖动：把「当前显示顺序」冻结成拖动期间的顺序基准。 */
    public void beginDragOrder() {
        if (dragOrderActive) return;
        ensureOrder();
        dragOrderActive = true;
    }

    public boolean isDragOrderActive() {
        return dragOrderActive;
    }

    /** 拖动过程中把第 from 个条目移动到第 to 个（插入语义，必须与 notifyItemMoved 一致）。 */
    public void moveInDragOrder(int from, int to) {
        if (!dragOrderActive) return;
        int n = displayCodes.size();
        if (from == to || from < 0 || to < 0 || from >= n || to >= n) return;
        Integer code = displayCodes.remove(from);
        displayCodes.add(to, code);
        notifyItemMoved(from, to);
    }

    /**
     * 拖动准备期把某一条在<b>显示序列</b>里挪到指定下标（不要求「拖动顺序已冻结」）。
     * <p>用途只有一个：整批拖动时其余选中项被剔除后，被拖那一本会跟着往前挪几格；
     * 把它挪回<b>原来的下标</b>，它的布局格子就还是「手指按住的那一格」——
     * 画在上面的卡片正好压住这个洞，旁边的条目也不会被卡片盖住。与漫画侧同一套做法。</p>
     */
    public void moveDisplayItem(int from, int to) {
        ensureOrder();
        final int n = displayCodes.size();
        if (from == to || from < 0 || to < 0 || from >= n || to >= n) return;
        Integer code = displayCodes.remove(from);
        displayCodes.add(to, code);
        notifyItemMoved(from, to);
    }

    /**
     * 结束拖动：只解冻顺序，不重建、不通知 —— 位置数据还要留给调用方算落点。
     * 真正的刷新由调用方紧接着执行 {@link #refreshMixedOrder()}。
     */
    public void endDragOrder() {
        dragOrderActive = false;
    }

    /** 当前位置上是否为分组 */
    public boolean isGroupAtPosition(int position) {
        ensureOrder();
        return isGroupAt(position);
    }

    /** 当前位置上的电子书（不是电子书则返回 null） */
    public TxtBook getBookAtPosition(int position) {
        ensureOrder();
        int code = codeAt(position);
        if (code == NO_CODE || code < 0 || books == null || code >= books.size()) return null;
        return books.get(code);
    }

    /** 当前位置上的分组（不是分组则返回 null） */
    public EbookGroup getGroupAtPosition(int position) {
        ensureOrder();
        int code = codeAt(position);
        if (code == NO_CODE || code >= 0 || groupList == null) return null;
        int gi = -code - 1;
        return (gi < groupList.size()) ? groupList.get(gi) : null;
    }

    /** 当前位置的拖动键（书 = 路径 / 分组 = "g:<id>"）；空位返回 null */
    public String getDragKeyAt(int position) {
        ensureOrder();
        return keyAt(position);
    }

    /** 按键查当前显示位置；不在显示序列中（被搜索过滤掉）返回 -1 */
    public int indexOfDragKey(String key) {
        ensureOrder();
        if (key == null) return -1;
        for (int i = 0; i < displayCodes.size(); i++) {
            if (key.equals(keyAt(i))) return i;
        }
        return -1;
    }

    /** 当前位置是否已收藏（收藏项在排序时恒排在未收藏项之前，拖动只能在同收藏状态的那一段里排位） */
    public boolean isFavoriteAtPosition(int position) {
        EbookGroup g = getGroupAtPosition(position);
        if (g != null) return g.isFavorite();
        TxtBook b = getBookAtPosition(position);
        return b != null && b.isFavorite();
    }

    /** 当前位置参与排序用的时间键：电子书 = 最后打开时间，分组 = 排序时间（手动摆过则取手动值） */
    public long getSortTimeAtPosition(int position) {
        EbookGroup g = getGroupAtPosition(position);
        if (g != null) return g.getSortTime();
        TxtBook b = getBookAtPosition(position);
        return (b != null) ? b.getLastOpenTime() : 0L;
    }

    /** 当前过滤后可见的条目数量（分组 + 电子书，供空状态判断） */
    public int getDisplayedCount() {
        ensureOrder();
        return displayCodes.size();
    }

    /** RecyclerView 实际绑定的条目数 = 分组 + 电子书（已经过滤/排序后的可见顺序） */
    @Override
    public int getItemCount() {
        return getDisplayedCount();
    }

    /** 设置书内搜索关键字，实时过滤当前列表（分组按分组名、电子书按书名匹配） */
    public void setSearchQuery(String query) {
        this.searchQuery = (query == null ? "" : query).toLowerCase().trim();
        ensureOrder();
        rebuildDisplayCodes();
        notifyDataSetChanged();
    }

    private String searchQuery = "";

    // 越界哨兵：取不到条目时返回它（不要用 0，那是合法编码）
    private static final int NO_CODE = Integer.MIN_VALUE;

    private int codeAt(int position) {
        if (position < 0 || position >= displayCodes.size()) return NO_CODE;
        return displayCodes.get(position);
    }

    private String keyAt(int position) {
        int code = codeAt(position);
        if (code == NO_CODE) return null;
        if (code < 0) {
            if (groupList == null) return null;
            int gi = -code - 1;
            if (gi >= groupList.size()) return null;
            EbookGroup g = groupList.get(gi);
            return (g == null) ? null : KEY_PREFIX_GROUP + g.getId();
        }
        if (books == null || code >= books.size()) return null;
        TxtBook b = books.get(code);
        return (b == null) ? null : b.getPath();
    }

    /**
     * 按「收藏优先 + 当前排序方式」把分组当成一本电子书，与电子书一起排序并生成显示编码。
     */
    private void rebuildOrder() {
        int groupCount = (groupList == null) ? 0 : groupList.size();
        int bookCount = (books == null) ? 0 : books.size();
        List<MixedEntry> entries = new ArrayList<>(groupCount + bookCount);
        for (int i = 0; i < groupCount; i++) entries.add(new MixedEntry(groupList.get(i), i));
        for (int i = 0; i < bookCount; i++) entries.add(new MixedEntry(books.get(i), i));

        Collections.sort(entries, (a, b) -> {
            // 收藏优先（收藏的分组恒排在未收藏项之前）
            if (a.favorite != b.favorite) return a.favorite ? -1 : 1;
            final int primary;
            switch (sortType) {
                case 1: // 名称倒序
                    primary = b.name.compareToIgnoreCase(a.name);
                    break;
                case 2: // 最近打开在前
                    primary = Long.compare(b.time, a.time);
                    break;
                case 3: // 最近打开在后
                    primary = Long.compare(a.time, b.time);
                    break;
                case 4: // 大小正序
                    primary = Long.compare(a.size, b.size);
                    break;
                case 5: // 大小倒序
                    primary = Long.compare(b.size, a.size);
                    break;
                case 0: // 名称正序
                default:
                    primary = a.name.compareToIgnoreCase(b.name);
                    break;
            }
            if (primary != 0) return primary;
            // ★排序键完全相同（典型：一批书在同一秒导入、又都没打开过 → lastOpenTime 一模一样）
            //   时必须有确定的先后，否则位置会随装载顺序漂（与漫画侧同口径）。
            return compareTieBreak(a, b);
        });

        orderCodes = new int[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            MixedEntry e = entries.get(i);
            orderCodes[i] = e.isGroup ? -(e.index + 1) : e.index;
        }
        orderValid = true;
        rebuildDisplayCodes();
    }

    /**
     * 排序键相同时的<b>确定性次键</b>（与漫画侧 {@code MainActivity#sortComics} 同口径）。
     * <p><b>为什么必须有</b>：只比时间 / 大小时，一整个「同值段」在比较里都是相等元素，
     * 谁在前取决于<b>输入列表的顺序</b>（稳定排序会沿用当前排列），而那个顺序来自装载顺序 ——
     * 同一批书在重启 / 刷新 / 整批拖动之后就可能换位。次键把比较补成全序，先后从此恒定。</p>
     * <p>取「名称（忽略大小写）」而不是 id / 下标：分卷名按名字排就是用户期望的顺序；
     * 名称也相同时用下标兜底，只为保证比较是全序（不依赖排序算法的稳定性）。</p>
     */
    private static int compareTieBreak(MixedEntry a, MixedEntry b) {
        int byName = a.name.compareToIgnoreCase(b.name);
        if (byName != 0) return byName;
        return Integer.compare(a.index, b.index);
    }

    private void rebuildDisplayCodes() {
        displayCodes.clear();
        if (orderCodes == null) return;
        int groupCount = (groupList == null) ? 0 : groupList.size();
        int bookCount = (books == null) ? 0 : books.size();
        for (int code : orderCodes) {
            if (code < 0) {
                int gi = -code - 1;
                if (gi >= groupCount) continue;
                EbookGroup g = groupList.get(gi);
                if (g == null) continue;
                if (dragHiddenKeys.contains(KEY_PREFIX_GROUP + g.getId())) continue;
                if (!searchQuery.isEmpty()
                        && (g.getName() == null || !g.getName().toLowerCase().contains(searchQuery))) {
                    continue;
                }
                displayCodes.add(code);
            } else {
                if (code >= bookCount) continue;
                TxtBook b = books.get(code);
                if (b == null) continue;
                // 电子书的拖动键就是书的路径（见 keyAt）
                if (dragHiddenKeys.contains(b.getPath())) continue;
                if (!searchQuery.isEmpty()
                        && (b.getTitle() == null || !b.getTitle().toLowerCase().contains(searchQuery))) {
                    continue;
                }
                displayCodes.add(code);
            }
        }
    }

    // 排序用的统一键：把分组和电子书都折算成「名称 / 收藏 / 时间 / 大小」四个可比值
    private static final class MixedEntry {
        final boolean isGroup;
        final int index;
        final String name;
        final boolean favorite;
        final long time;
        final long size;

        MixedEntry(EbookGroup group, int index) {
            this.isGroup = true;
            this.index = index;
            this.name = (group.getName() == null) ? "" : group.getName();
            this.favorite = group.isFavorite();
            // ★「时间 / 大小」由组内成员折算（宿主在刷新分组时写入 EbookGroup）：
            //   time = 组内最后打开时间；size = 组内文件大小之和。
            // 折算尚未就绪时用「组内书籍数」占位，避免拿 0 比较把分组顶到最前。
            this.time = group.getSortTime();
            this.size = group.isStatsReady() ? group.getSortSize() : group.getBookCount();
        }

        MixedEntry(TxtBook book, int index) {
            this.isGroup = false;
            this.index = index;
            this.name = (book.getTitle() == null) ? "" : book.getTitle();
            this.favorite = book.isFavorite();
            this.time = book.getLastOpenTime();
            this.size = book.getSize();
        }
    }

    // ==================== 多选（基于稳定键） ====================

    public boolean isSelectionMode() {
        return state != null && state.active;
    }

    /** 某稳定键当前是否处于选中态（书 = 路径 / 分组 = "g:..."） */
    public boolean isItemSelected(String key) {
        return key != null && state != null && state.selected.contains(key);
    }

    /** 切换某稳定键的选中态，并通知宿主刷新底栏计数 */
    public void toggleItemSelection(String key) {
        if (key == null || state == null) return;
        if (state.selected.contains(key)) state.selected.remove(key);
        else state.selected.add(key);
        if (listener != null) listener.onSelectionChanged();
    }

    public int getSelectedCount() {
        return state == null ? 0 : state.selected.size();
    }

    public Set<String> getSelectedKeys() {
        return (state == null) ? new HashSet<String>() : new HashSet<>(state.selected);
    }

    /**
     * 把选择集收窄成「只选中 key 这一条」，用于多选态下开始拖动时。
     * 返回是否真的发生了变化（本来只选了它自己时返回 false，调用方可跳过多余的重绑）。
     */
    public boolean keepOnlySelection(String key) {
        if (key == null || state == null) return false;
        if (state.selected.size() == 1 && state.selected.contains(key)) return false;
        state.selected.clear();
        state.selected.add(key);
        notifyDataSetChanged();
        if (listener != null) listener.onSelectionChanged();
        return true;
    }

    /**
     * 这次拖动是否应「带上全部选中项一起动」。
     * <p>四个条件<b>全部</b>满足才成立：① 被拖的是单本电子书（拖分组是「合并」语义，不在此列）；
     * ② 当前选中项多于 1 个；③ 被拖的那一条确实在选中集里；
     * ④ 选中集里<b>全是单本电子书</b>（混进分组就退回「只拖自己」，否则「分组和书一起落到某处」
     * 没有明确语义）。</p>
     * <p>与漫画侧 {@code ComicAdapter#isMultiDrag} 同一套判据。不成立时，拖动前会把选择集收窄成
     * 「正在拖的这一条」（见 {@link #keepOnlySelection(String)}）。</p>
     */
    public boolean isMultiDrag(String dragKey) {
        if (dragKey == null || isGroupKey(dragKey)) return false;
        if (state == null || state.selected.size() <= 1 || !state.selected.contains(dragKey)) return false;
        for (String k : state.selected) {
            if (k == null || isGroupKey(k)) return false;
        }
        return true;
    }

    /**
     * 拖动期间临时把一批条目从显示序列里<b>剔除</b>（传 null / 空集合 = 全部还原）。
     * <p>用于「多选整批拖动」：除被拖那本之外的选中项都从列表里拿掉，后面的条目顺移上来把
     * 空位填掉 —— 只留「手指按住的那一格」是空的（被拖那本必须留在显示序列里，
     * ItemTouchHelper 得拿着它的 ViewHolder 才拖得动）。与漫画侧同一套口径。</p>
     * <p>★必须在 {@code startDrag} <b>之前</b>调用（拖动中重绑是已知会冲掉正在拖的 ViewHolder
     * 的反模式）；收尾必须还原，否则那几条会一直从列表里消失。</p>
     */
    public void setDragHiddenKeys(Set<String> keys) {
        dragHiddenKeys.clear();
        if (keys != null) dragHiddenKeys.addAll(keys);
        rebuildDisplayCodes();
        notifyDataSetChanged();
    }

    /**
     * 只清「拖动期间临时隐藏」的键并重建显示序列，<b>不 notify</b>。
     * <p>给拖动收尾用：调用方紧接着还有一次整表刷新（{@code refreshMixedOrder}）。
     * ★合并收尾期间这批是<b>故意</b>保持隐藏的，必须靠这里还原，否则它们会永久不显示。</p>
     */
    public void clearDragHiddenKeys() {
        if (dragHiddenKeys.isEmpty()) return;
        dragHiddenKeys.clear();
        rebuildDisplayCodes();
    }

    public void clearSelection() {
        if (state == null) return;
        state.selected.clear();
        notifyDataSetChanged();
        if (listener != null) listener.onSelectionChanged();
    }

    /** 全选当前显示（过滤后）的所有条目 —— 分组也算一项 */
    public void selectAll() {
        if (state == null) return;
        state.selected.clear();
        ensureOrder();
        for (int i = 0; i < displayCodes.size(); i++) {
            String key = keyAt(i);
            if (key != null) state.selected.add(key);
        }
        notifyDataSetChanged();
        if (listener != null) listener.onSelectionChanged();
    }

    /** 当前选中项里的电子书路径（不含分组）；分组键会被自动忽略 */
    public List<String> getSelectedBookPaths() {
        List<String> out = new ArrayList<>();
        if (state == null) return out;
        for (String key : state.selected) {
            if (key != null && !isGroupKey(key)) out.add(key);
        }
        return out;
    }

    /** 当前选中项里的分组 id 列表（不含电子书） */
    public List<String> getSelectedGroupIds() {
        List<String> out = new ArrayList<>();
        if (state == null) return out;
        for (String key : state.selected) {
            String id = groupIdOf(key);
            if (id != null && !id.isEmpty()) out.add(id);
        }
        return out;
    }

    // 兼容旧调用点：按电子书路径切换选中态
    public void toggleSelection(TxtBook book) {
        if (book == null) return;
        toggleItemSelection(book.getPath());
    }

    // ==================== 视图尺寸固定 ====================

    /**
     * 设置固定 item 宽度(px)：>0 时网格条目（电子书 / 分组）的宽高都钉死成「视图大小」算出的固定值，
     * 不再随 RecyclerView 的实测尺寸漂移（见 {@link #applyFixedGridSize}）；0 = 不固定（列表模式）。
     */
    public void setFixedItemWidth(int widthPx) {
        if (widthPx == fixedItemWidth) return;
        this.fixedItemWidth = widthPx;
        // 文字缩放同列宽一起换档：两者必须同一处推导，否则会出现「卡片换了尺寸、字还停在上一档」
        this.gridTextScale = computeGridTextScale(widthPx);
        gridFixedHeight[0] = 0;
        gridFixedHeight[1] = 0;
        notifyDataSetChanged();
    }

    /**
     * 由列宽反推文字缩放系数：以「中（每行 3 个）」的列宽为 1，列越宽字越大。
     * 用屏幕宽 / 列数推导（与书架的列宽公式同一口径），所以书架上与分组浮层里字号一致。
     */
    private float computeGridTextScale(int widthPx) {
        if (widthPx <= 0) return 1f;
        float density = context.getResources().getDisplayMetrics().density;
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int rvPadding = Math.round(8 * density) * 2;   // 书架页 / 浮层 RecyclerView 的 8dp 内边距
        int base = Math.max(1, (screenW - rvPadding) / 3);
        float scale = widthPx / (float) base;
        return Math.max(GRID_TEXT_SCALE_MIN, Math.min(GRID_TEXT_SCALE_MAX, scale));
    }

    /**
     * 把宫格条目的文字按当前列宽同比例缩放（列表模式不参与，保持布局默认尺寸）。
     * <p>★必须<b>每次绑定都重申</b>：ViewHolder 是复用的，上一个尺寸下设过的字号会残留，
     * 表现为「换个书架回来有的卡片字特别大」。</p>
     */
    private void applyGridTextScale(VH h) {
        if (listMode) return;
        applyGridTextScaleTo(h, gridTextScale);
    }

    /** 按给定缩放系数调字号。量条目高度时的「探针」也走这里，保证量到的高度与真实渲染一致。 */
    private void applyGridTextScaleTo(VH h, float scale) {
        if (h == null) return;
        setSp(h.coverTitle, BASE_COVER_TITLE_SP * scale);
        setSp(h.sub, BASE_SUB_SP * scale);
        setSp(h.groupLabel, BASE_GROUP_LABEL_SP * scale);
        setSp(h.groupCount, BASE_GROUP_COUNT_SP * scale);
        if (h.groupCoverImages != null) {
            for (View v : h.groupCoverImages) setSp(v, BASE_GROUP_TILE_SP * scale);
        }
    }

    private static void setSp(View v, float sp) {
        if (v instanceof TextView) ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
    }

    private int coverHeightPx() {
        return coverHeightPx(fixedItemWidth);
    }

    /** 指定列宽下的封面高度（px）；列宽 <=0 时按 0 处理。 */
    private int coverHeightPx(int itemWidth) {
        float density = context.getResources().getDisplayMetrics().density;
        if (itemWidth <= 0) return 0;
        return Math.max(1, Math.round((itemWidth - GRID_ITEM_PADDING_DP * density) * COVER_ASPECT));
    }

    /**
     * 把网格条目的尺寸钉死成固定值（每次绑定都重申一次）。
     * <p>宽度只由「视图大小」决定；高度是该宽度下量出来的固有高度；两者都给<b>确定值</b>。
     * 原因与漫画侧一致：{@code lp.height=wrap_content} + {@code AT_MOST} 时 RecyclerView
     * 只在「上限 ≥ 当前高度」时就认定不用重测，一旦某次是在容器尺寸未落定时被测量，条目尺寸
     * 就永远停在偏小的值上（表现为「切书架后缩略图变小」）。钉死成确定值后判据变为必须精确相等。</p>
     */
    private void applyFixedGridSize(VH h, boolean isGroup) {
        if (listMode || fixedItemWidth <= 0 || h == null) return;
        View item = h.itemView;
        if (item == null) return;
        ViewGroup.LayoutParams lp = item.getLayoutParams();
        if (lp == null) return;
        // 单本书：封面高度按固定列宽推导（不再依赖实测宽度 + post 回调，避免尺寸漂移）
        if (!isGroup && h.cover != null) {
            ViewGroup.LayoutParams clp = h.cover.getLayoutParams();
            if (clp != null) {
                int ch = coverHeightPx();
                if (clp.height != ch) {
                    clp.height = ch;
                    h.cover.setLayoutParams(clp);
                }
            }
        }
        int height = gridItemHeightPx(gridParent(item));
        if (height <= 0) return;
        if (lp.width != fixedItemWidth || lp.height != height) {
            lp.width = fixedItemWidth;
            lp.height = height;
            item.setLayoutParams(lp);
        }
    }

    /**
     * 量尺寸用的父容器：优先用条目当前的父，取不到就用 {@link #sizeParent}（onCreateViewHolder 的 parent）。
     * <p>绑定期条目是从 RecyclerView 上 detach 下来的（{@code getParent()} 为 null），所以绝大多数
     * 情况下走的都是 {@link #sizeParent} —— 这正是以前「钉尺寸」全程失效的原因（见字段注释）。</p>
     */
    private ViewGroup gridParent(View item) {
        if (item != null && item.getParent() instanceof ViewGroup) return (ViewGroup) item.getParent();
        return sizeParent;
    }

    /**
     * 量一次「当前列宽下网格条目的固有高度」并缓存。
     * <p>单本书与分组卡片各量一份，最终<b>取两者较大值</b>给两种条目共用 —— 这样同一行里
     * 混排的单本与分组高度一致，网格不会参差不齐，也不会因为某一类更高而把整体撑乱。</p>
     */
    private int gridItemHeightPx(ViewGroup parent) {
        if (gridFixedHeight[0] <= 0) gridFixedHeight[0] = measureGridItemHeight(parent, false);
        if (gridFixedHeight[1] <= 0) gridFixedHeight[1] = measureGridItemHeight(parent, true);
        int probed = Math.max(gridFixedHeight[0], gridFixedHeight[1]);
        // 与「按列宽推算的高度」取较大者：推算值必然随列宽成比例变化，
        // 因此条目高度在任何情况下都不会停在上一档列宽上（见 analyticGridHeightPx）。
        return Math.max(probed, analyticGridHeightPx(fixedItemWidth));
    }

    /**
     * 条目高度的<b>按列宽推算值</b>（px）：上下内边距 + 封面高 + 封面与文字行间距 + 一行文字高。
     * 封面高与 {@link #coverHeightPx(int)} 共用同一条 {@link #COVER_ASPECT} 公式，
     * 文字行高也由同一个缩放系数推出，所以它必然随列宽成比例变化。
     *
     * <p>用途：{@link #gridItemHeightPx} 取「实测值 / 推算值」的较大者 —— 实测值更准（含字体内边距），
     * 推算值则兜住「高度被钉在旧档位」的情况：曾经出现过「改了视图大小只有宽度变、高度还留在原档」
     * （宽度由 GridLayoutManager 按跨度给，高度只看条目 LayoutParams）。
     * 推算值用的是字体 descent−ascent，<b>严格小于</b> TextView 的真实行高，
     * 所以实测正常时取不到它，不会凭空多留空。</p>
     */
    private int analyticGridHeightPx(int itemWidth) {
        if (itemWidth <= 0) return 0;
        float density = context.getResources().getDisplayMetrics().density;
        float scale = computeGridTextScale(itemWidth);
        int cover = coverHeightPx(itemWidth);
        int inner = Math.max(1, itemWidth - Math.round(GRID_ITEM_PADDING_DP * density));
        int pad = Math.round(8 * density) * 2;   // 条目上下 8dp 内边距
        int gap = Math.round(6 * density);       // 封面与下方文字行的 6dp 间距
        // 单本卡片：封面（COVER_ASPECT : 1）+ 一行 ebook_item_sub
        int book = pad + cover + gap + textLineHeightPx(BASE_SUB_SP * scale);
        // 分组卡片：2×2 拼贴与单本封面同比例（ebook_group_item.xml 的 20:31）+ 一行分组名
        int group = pad + Math.round(inner * COVER_ASPECT) + gap
                + textLineHeightPx(BASE_GROUP_LABEL_SP * scale);
        return Math.max(book, group);
    }

    /** 一行文字的高度（px，按 SP + 系统字体缩放换算，取字体 descent − ascent）。 */
    private int textLineHeightPx(float sp) {
        Paint p = new Paint();
        p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp,
                context.getResources().getDisplayMetrics()));
        Paint.FontMetrics fm = p.getFontMetrics();
        return Math.max(1, (int) Math.ceil(fm.descent - fm.ascent));
    }

    /** 按固定列宽量一次某类条目的固有高度（0 表示量失败）。 */
    private int measureGridItemHeight(ViewGroup parent, boolean isGroup) {
        return measureGridItemHeightAt(parent, isGroup, fixedItemWidth);
    }

    /**
     * 按「分组 / 单本 × 宫格 / 列表」inflate 一个条目视图。
     * <p>新条目（{@link #onCreateViewHolder}）与量尺寸的探针共用这一处映射；
     * ★探针<b>必须</b>走这里直接 inflate，<b>不能</b>再调 {@code createViewHolder} ——
     * 因为新条目会在创建时顺手「钉一次尺寸」（{@link #applyFixedGridSize}），
     * 而钉尺寸要量高度、量高度又要造一条探针，走 createViewHolder 就会无限递归到栈溢出。</p>
     */
    private View inflateItem(ViewGroup parent, boolean isGroup) {
        int layout;
        if (listMode) {
            layout = isGroup ? R.layout.ebook_group_item_list : R.layout.ebook_item_book_list;
        } else {
            layout = isGroup ? R.layout.ebook_group_item : R.layout.ebook_item_book;
        }
        return LayoutInflater.from(parent.getContext()).inflate(layout, parent, false);
    }

    /**
     * 指定列宽下量一次某类条目的固有高度（px，0 = 量失败）。
     * <p>分组浮层要按「视图大小」算面板高度，而那时列表还没渲染（{@code fixedItemWidth} 可能尚未设），
     * 所以这里允许显式传入列宽，不依赖字段。</p>
     */
    private int measureGridItemHeightAt(ViewGroup parent, boolean isGroup, int itemWidth) {
        if (parent == null || itemWidth <= 0) return 0;
        VH probe = new VH(inflateItem(parent, isGroup), isGroup);
        View item = probe.itemView;
        // ★先套上与该列宽对应的字号缩放再量：字号是随列宽变的，不套的话会按布局默认字号
        //   量出一个偏矮的高度，条目高度被钉死后就会把（更大的）真实文字压掉一截。
        applyGridTextScaleTo(probe, computeGridTextScale(itemWidth));
        if (!isGroup && probe.cover != null) {
            ViewGroup.LayoutParams clp = probe.cover.getLayoutParams();
            if (clp != null) {
                clp.height = coverHeightPx(itemWidth);
                probe.cover.setLayoutParams(clp);
            }
        }
        int widthSpec = View.MeasureSpec.makeMeasureSpec(itemWidth, View.MeasureSpec.EXACTLY);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        item.measure(widthSpec, heightSpec);
        return item.getMeasuredHeight();
    }

    /**
     * 量一行条目的真实高度（px），供分组浮层计算面板高度。
     * <p>宫格：按传入列宽（&lt;=0 时退回本适配器当前的固定列宽）量；列表：按 RecyclerView 宽度撑满量。
     * 两类条目取较大值，保证宫格混排时不参差。量不到返回 0。</p>
     */
    public int measureItemHeightPx(ViewGroup parent, int itemWidth) {
        if (parent == null) return 0;
        if (listMode) {
            VH probe = new VH(inflateItem(parent, false), false);
            int w = parent.getWidth() > 0 ? parent.getWidth()
                    : context.getResources().getDisplayMetrics().widthPixels;
            int widthSpec = View.MeasureSpec.makeMeasureSpec(Math.max(1, w), View.MeasureSpec.EXACTLY);
            probe.itemView.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            return probe.itemView.getMeasuredHeight();
        }
        int width = itemWidth > 0 ? itemWidth : fixedItemWidth;
        if (width <= 0) return 0;
        return Math.max(measureGridItemHeightAt(parent, false, width),
                measureGridItemHeightAt(parent, true, width));
    }

    // ==================== RecyclerView.Adapter ====================

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        final boolean isGroup = (viewType == VIEW_GROUP || viewType == VIEW_GROUP_LIST);
        VH holder = new VH(inflateItem(parent, isGroup), isGroup);
        // onCreateViewHolder 拿到的 parent 就是 RecyclerView：记下来给「钉尺寸」当量算与取父容器用
        // （绑定期 itemView.getParent() 是 null，见 sizeParent 注释），并顺手把新建出来的条目
        // 先钉一次尺寸 —— 这样即使某些路径不触发 onBindViewHolder，条目也不会用布局里的静态高度。
        // 探针不走这个方法（见 inflateItem 注释），所以这里不会递归。
        sizeParent = parent;
        applyFixedGridSize(holder, isGroup);
        return holder;
    }

    @Override
    public int getItemViewType(int position) {
        // 分组与单本、宫格与列表各自使用独立 viewType：
        // 切换视图大小或条目类型时必须让 RecyclerView 重建 ViewHolder（重新 inflate 对应布局）
        ensureOrder();
        if (isGroupAt(position)) return listMode ? VIEW_GROUP_LIST : VIEW_GROUP;
        return listMode ? VIEW_BOOK_LIST : VIEW_BOOK;
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        ensureOrder();
        if (position < 0 || position >= displayCodes.size()) return;
        int code = displayCodes.get(position);
        // ★先把尺寸钉死成「视图大小」算出的固定宽高（列表模式自动跳过），再绑内容
        applyFixedGridSize(h, code < 0);
        // ★文字同样按列宽缩放（列表模式自动跳过）—— 与尺寸同一档，必须每次绑定重申
        applyGridTextScale(h);
        // ★无条件复位缩放：拖动会把条目临时缩到 80%，而重绑不会重置 scale ——
        // 复用到一个带着缩放的 View 就会表现为「缩略图莫名变小」。
        h.itemView.setScaleX(1f);
        h.itemView.setScaleY(1f);
        // ★位移同样必须复位：整批拖动会给被拖条目写 translation（锚点补偿），
        // ViewHolder 复用到别的条目上就会把位移带过去。
        h.itemView.setTranslationX(0f);
        h.itemView.setTranslationY(0f);
        if (code < 0) {
            int gi = -code - 1;
            if (groupList == null || gi < 0 || gi >= groupList.size()) return;
            bindGroup(h, groupList.get(gi));
        } else {
            if (books == null || code >= books.size()) return;
            bindBook(h, books.get(code), position);
        }
    }

    private boolean isGroupAt(int position) {
        return position >= 0 && position < displayCodes.size() && displayCodes.get(position) < 0;
    }

    // ==================== 绑定：单本电子书 ====================

    private void bindBook(VH h, TxtBook b, int position) {
        final String key = b.getPath();
        boolean selected = state != null && state.active && state.selected.contains(key);

        String ext = (b.getExt() != null && !b.getExt().isEmpty()) ? b.getExt().toUpperCase() : "TXT";
        h.coverTitle.setText(b.getTitle());

        int accent = (settings != null) ? settings.accent
                : ContextCompat.getColor(h.itemView.getContext(), R.color.colorAccent);
        int base = coverColorFor(b.getTitle());
        int top = shade(base, 1.18f);
        int bottom = shade(base, 0.78f);
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, bottom});
        gd.setCornerRadii(new float[]{0, 0, 12, 12, 12, 12, 0, 0});
        if (selected) {
            gd.setStroke((int) (4 * h.itemView.getContext().getResources().getDisplayMetrics().density + 0.5f), accent);
        }
        h.cover.setBackground(gd);

        int pct = b.getTotalChars() > 0 ? (int) (b.getLastCharOffset() * 100 / b.getTotalChars()) : 0;
        h.progress.setText(pct + "%");
        h.progress.setBackgroundColor(accent);
        // 进度标签在封面左下角，与左上角的多选勾选标记不再同角：选中时照常显示（漫画侧也是恒显示）
        h.progress.setVisibility(View.VISIBLE);
        // 封面右下角收藏星标：与分组卡片/漫画卡片同一套逻辑（普通态可点切换、多选态禁用）
        if (h.favoriteButton != null) {
            h.favoriteButton.setVisibility(View.VISIBLE);
            h.favoriteButton.setImageResource(b.isFavorite()
                    ? R.drawable.ic_star_filled : R.drawable.ic_star_empty);
            if (state != null && state.active) {
                h.favoriteButton.setEnabled(false);
                h.favoriteButton.setOnClickListener(null);
            } else {
                h.favoriteButton.setEnabled(true);
                h.favoriteButton.setOnClickListener(v -> {
                    if (listener != null) listener.onBookFavoriteClick(b);
                });
            }
        }
        if (listMode) {
            // 列表模式第二行：格式 · 已读进度 · 共几章
            StringBuilder subLine = new StringBuilder(ext);
            subLine.append(" · 已读 ").append(pct).append("%");
            if (b.getChapterCount() > 0) {
                subLine.append(" · 共 ").append(b.getChapterCount()).append("章");
            }
            h.sub.setText(subLine);
        } else {
            String sub = formatSize(b.getSize());
            if (b.getChapterCount() > 0) sub += " · " + b.getChapterCount() + "章";
            if (b.getEncoding() != null && !b.getEncoding().isEmpty()) sub += " · " + b.getEncoding();
            h.sub.setText(sub);
        }
        // 仅长按选中时才跑马灯，平时用省略号收尾，不抢点击
        if (selected) {
            h.sub.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            h.sub.setSelected(true);
        } else {
            h.sub.setEllipsize(TextUtils.TruncateAt.END);
            h.sub.setSelected(false);
        }
        if (settings != null) {
            int subText = listTextColor != 0 ? listTextColor
                    : (settings.night ? 0xFFB0B0B0 : 0xFF606060);
            h.sub.setTextColor(subText);
            // 列表模式下标题不在彩色封面上，需跟随昼夜配色，否则在深/浅背景上不可见
            if (listMode) {
                h.coverTitle.setTextColor(listTextColor != 0 ? listTextColor
                        : (settings.night ? 0xFFFFFFFF
                        : ContextCompat.getColor(h.itemView.getContext(), R.color.dialog_text_primary_light)));
            }
            // 列表模式：行卡片底色随昼夜（与文件浏览器一致；宫格模式保持透明）
            h.itemView.setBackgroundColor(listMode
                    ? (settings.night
                    ? ContextCompat.getColor(h.itemView.getContext(), R.color.cardBackground)
                    : ContextCompat.getColor(h.itemView.getContext(), R.color.file_item_bg_light))
                    : Color.TRANSPARENT);
        }

        h.check.setVisibility(selected ? View.VISIBLE : View.GONE);
        try {
            if (h.check.getBackground() != null) DrawableCompat.setTint(h.check.getBackground(), accent);
        } catch (Exception ignored) {
        }

        h.itemView.setOnClickListener(v -> {
            if (state != null && state.active) {
                toggleItemSelection(key);
                notifyItemChanged(position);
            } else if (listener != null) {
                listener.onOpen(b);
            }
        });
        h.itemView.setOnLongClickListener(v -> {
            if (state == null) return false;
            if (state.active) {
                // 已在多选态：继续保持按压 → 升级为拖动（不受理时才什么都不做）
                if (dragPressHandler != null) dragPressHandler.onDragPress(key, false);
                return true;
            }
            // 普通态长按：只负责进入多选（选中并铺绿底），绝不直接开始拖动
            state.active = true;
            state.selected.add(key);
            if (listener != null) {
                listener.onSelectionModeEnter();
                listener.onSelectionChanged();
            }
            notifyItemChanged(position);
            return true;
        });
    }

    // ==================== 绑定：分组 ====================

    private void bindGroup(VH h, EbookGroup group) {
        final String key = KEY_PREFIX_GROUP + group.getId();
        final boolean selected = state != null && state.active && state.selected.contains(key);

        if (h.groupLabel != null) h.groupLabel.setText(group.getName());
        if (h.groupCount != null) {
            h.groupCount.setText(listMode ? group.getBookCount() + " 本电子书" : group.getBookCount() + " 本");
            h.groupCount.setTextColor(listMode ? groupSubColor(h) : Color.WHITE);
            h.groupCount.setBackgroundColor(listMode ? Color.TRANSPARENT : 0x80000000);
        }
        if (h.groupLabel != null) h.groupLabel.setTextColor(groupTitleColor(h));

        // 行/卡片底色（列表模式恢复行底色；宫格不设背景，卡片自带）
        applyGroupBackground(h, selected);

        bindGroupCovers(h, group, selected);

        // 收藏星标：分组可收藏，普通态可点、多选态禁用（避免误触）
        if (h.favoriteButton != null) {
            h.favoriteButton.setVisibility(View.VISIBLE);
            h.favoriteButton.setImageResource(group.isFavorite()
                    ? R.drawable.ic_star_filled : R.drawable.ic_star_empty);
            if (state != null && state.active) {
                h.favoriteButton.setEnabled(false);
                h.favoriteButton.setOnClickListener(null);
            } else {
                h.favoriteButton.setEnabled(true);
                h.favoriteButton.setOnClickListener(v -> {
                    if (listener != null) listener.onGroupFavoriteClick(group);
                });
            }
        }

        // ★★点击/长按必须与 {@link #bindBook} 一样「在事件发生时」判 {@code state.active}，
        // 绝不能在绑定时用 if/else 把两种行为写死。原因：进入多选的入口不止一个 ——
        // 长按单本电子书走的是宿主 {@code onSelectionModeEnter()} → {@code enterSelectionMode()}，
        // 那条路径**不会重绑任何条目**；绑定时分叉的话，分组条目身上留着的还是
        // 「点一下 = 打开分组」的旧监听器 → 已进多选，点分组却打开分组。
        // 事件时判定则完全不依赖「什么时候重绑」，天然不会陈旧。
        h.itemView.setOnClickListener(v -> {
            if (state != null && state.active) {
                toggleItemSelection(key);
                int pos = h.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos);
            } else if (listener != null) {
                listener.onGroupClick(group);
            }
        });
        h.itemView.setOnLongClickListener(v -> {
            if (state == null) return false;
            if (state.active) {
                // 已在多选态：继续保持按压 → 升级为拖动（拖动不受理时什么都不做）
                if (dragPressHandler != null) dragPressHandler.onDragPress(key, true);
                return true;
            }
            // ★普通态长按分组 = 与长按单本电子书一模一样：只负责进入多选（并选中这个分组）。
            // 绝不弹操作菜单 —— 进多选后再长按一次才是「升级为拖动」。
            state.active = true;
            state.selected.add(key);
            if (listener != null) {
                listener.onGroupLongClickEnterSelection(group);
                listener.onSelectionChanged();
            }
            return true;
        });
    }

    private int groupTitleColor(VH h) {
        if (listTextColor != 0) return listTextColor;
        boolean night = settings != null && settings.night;
        if (listMode) {
            return night ? Color.WHITE
                    : ContextCompat.getColor(h.itemView.getContext(), R.color.dialog_text_primary_light);
        }
        return night ? Color.WHITE : Color.BLACK;
    }

    private int groupSubColor(VH h) {
        if (listTextColor != 0) return listTextColor;
        boolean night = settings != null && settings.night;
        return night ? ContextCompat.getColor(h.itemView.getContext(), R.color.textSecondary)
                : ContextCompat.getColor(h.itemView.getContext(), R.color.dialog_text_secondary_light);
    }

    private void applyGroupBackground(VH h, boolean selected) {
        boolean night = settings != null && settings.night;
        if (selected) {
            h.itemView.setBackgroundResource(night
                    ? R.drawable.selected_bookshelf_background
                    : R.drawable.selected_comic_background);
        } else if (listMode) {
            h.itemView.setBackgroundColor(night
                    ? ContextCompat.getColor(h.itemView.getContext(), R.color.cardBackground)
                    : ContextCompat.getColor(h.itemView.getContext(), R.color.file_item_bg_light));
        } else {
            h.itemView.setBackgroundResource(0);
        }
    }

    /**
     * 分组封面拼贴：<b>始终固定的 2×2 四格</b>（与组内数量无关）——
     * 第 1..N 张贴在左上 → 右上 → 左下 → 右下，不足的格子放中性占位块。
     * 电子书没有封面图，每格按「书名 → 配色」画成一本小书（与单本封面同一套配色），
     * 所以这里不需要任何图片加载，也不存在「先闪空框、内容后补」的时序问题。
     * <p>紫色外框与内容一起在这里挂上（不写在布局的 android:background 上）；选中时换成主题色加粗描边。</p>
     */
    private void bindGroupCovers(VH h, EbookGroup group, boolean selected) {
        List<String> covers = (group != null) ? group.getCoverTitles() : null;
        int count = (covers == null) ? 0 : Math.min(covers.size(), GROUP_COVER_MAX);

        int accent = (settings != null) ? settings.accent
                : ContextCompat.getColor(h.itemView.getContext(), R.color.colorAccent);
        float density = h.itemView.getContext().getResources().getDisplayMetrics().density;
        int radius = (int) ((listMode ? 8 : 14) * density + 0.5f);
        int strokeW = (int) ((selected ? 3 : 2) * density + 0.5f);
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(Color.TRANSPARENT);   // 外框必须透明，才能透出卡片 / 行底色
        frame.setCornerRadius(radius);
        frame.setStroke(strokeW, selected ? accent : GROUP_FRAME_STROKE);
        if (h.groupCoverGrid != null) h.groupCoverGrid.setBackground(frame);

        if (h.groupCoverImages == null) return;
        for (int i = 0; i < GROUP_COVER_MAX; i++) {
            View tile = h.groupCoverImages[i];
            if (tile == null) continue;
            tile.setVisibility(View.VISIBLE);
            String title = (i < count) ? covers.get(i) : null;
            if (title == null) {
                // 空槽位：中性灰块（绝不折叠行 / 放大某一张，保持整齐的 2×2）
                GradientDrawable empty = new GradientDrawable();
                empty.setColor(0x33808080);
                empty.setCornerRadius((int) (4 * density + 0.5f));
                tile.setBackground(empty);
                if (tile instanceof TextView) ((TextView) tile).setText("");
                continue;
            }
            int base = COVER_PALETTE[Math.abs(safeHash(title)) % COVER_PALETTE.length];
            GradientDrawable cover = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{shade(base, 1.18f), shade(base, 0.78f)});
            cover.setCornerRadius((int) (4 * density + 0.5f));
            tile.setBackground(cover);
            // 列表模式格子只有 26dp 左右，写书名只会糊成一团，故只在宫格模式下写书名
            if (tile instanceof TextView) ((TextView) tile).setText(listMode ? "" : title);
        }
    }

    private static int safeHash(String s) {
        return (s == null) ? 0 : s.hashCode();
    }

    /**
     * 书封底色：按书名哈希从 {@link #COVER_PALETTE} 取色。
     * <p>公开是因为电子书「浏览模式」的 TXT 卡也要画同款书名书封 —— 两处必须同一支调色板，
     * 否则同一本书在书架和浏览目录里颜色对不上。</p>
     */
    public static int coverColorFor(String title) {
        return COVER_PALETTE[Math.abs(safeHash(title)) % COVER_PALETTE.length];
    }

    // ==================== VH ====================

    static class VH extends RecyclerView.ViewHolder {
        // 单本电子书
        View cover;
        TextView coverTitle, sub, progress, check;
        // 分组（单本布局中均为 null）
        TextView groupLabel, groupCount;
        View groupCoverGrid;
        LinearLayout groupCoverRow1, groupCoverRow2;
        View[] groupCoverImages;
        ImageView favoriteButton;

        VH(View v, boolean isGroup) {
            super(v);
            if (isGroup) {
                groupLabel = v.findViewById(R.id.ebook_group_label);
                groupCount = v.findViewById(R.id.ebook_group_count);
                groupCoverGrid = v.findViewById(R.id.ebook_group_cover_grid);
                groupCoverRow1 = v.findViewById(R.id.ebook_group_cover_row1);
                groupCoverRow2 = v.findViewById(R.id.ebook_group_cover_row2);
                groupCoverImages = new View[]{
                        v.findViewById(R.id.ebook_group_cover_1),
                        v.findViewById(R.id.ebook_group_cover_2),
                        v.findViewById(R.id.ebook_group_cover_3),
                        v.findViewById(R.id.ebook_group_cover_4)
                };
                favoriteButton = v.findViewById(R.id.favorite_button);
            } else {
                cover = v.findViewById(R.id.ebook_cover);
                coverTitle = v.findViewById(R.id.ebook_cover_title);
                sub = v.findViewById(R.id.ebook_item_sub);
                progress = v.findViewById(R.id.ebook_item_progress);
                check = v.findViewById(R.id.ebook_item_check);
                favoriteButton = v.findViewById(R.id.favorite_button);
            }
        }
    }

    private static int shade(int color, float factor) {
        int r = Math.round(Color.red(color) * factor);
        int g = Math.round(Color.green(color) * factor);
        int b = Math.round(Color.blue(color) * factor);
        r = Math.min(255, Math.max(0, r));
        g = Math.min(255, Math.max(0, g));
        b = Math.min(255, Math.max(0, b));
        return Color.rgb(r, g, b);
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + "KB";
        DecimalFormat f = new DecimalFormat("#.##");
        return f.format(bytes / 1024.0 / 1024.0) + "MB";
    }
}
