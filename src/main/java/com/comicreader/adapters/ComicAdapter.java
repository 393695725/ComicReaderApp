package com.comicreader.adapters;

import android.content.Context;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.cardview.widget.CardView;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.comicreader.R;
import com.comicreader.models.Comic;
import com.comicreader.models.ComicGroup;
import com.comicreader.utils.BlurTransformation;
import com.comicreader.utils.FileUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import android.util.Log;

public class ComicAdapter extends RecyclerView.Adapter<ComicAdapter.ComicViewHolder> {

    private static final String TAG = "ComicAdapter";

    private Context context;
    private List<Comic> comicList;
    private OnComicClickListener listener;
    private boolean isSelectionMode = false;
    // 选中集合：基于稳定键的 Set（"c:<comicId>" / "g:<groupId>"），不再按 Comic 对象引用持有。
    // 这样分组与单本漫画用同一套选择逻辑（点击切换 / 批量删除 / 批量移动 / 批量分组），
    // 且整表重载（Comic 对象重建）时选中态不会被「按引用失配」冲掉。
    private final Set<String> selectedKeys = new HashSet<>();
    // 拖动期间临时从显示序列里剔除的条目键（"c:<id>" / "g:<id>"）。
    // 「多选整批拖动」时，除被拖那一本之外的选中项都会进这里 —— 它们从列表里消失，
    // 后面的条目顺移上来把空位填掉。★这是用户指定的效果（2026-10-26 v3）：长按的那一格留空、
    // 其余选中项的格子由后面的条目自动补齐，整片网格只有「手指按住的那一格」是个洞。
    // 收尾必须由调用方 setDragHiddenKeys(null) 还原。
    private final Set<String> dragHiddenKeys = new HashSet<>();
    private boolean isDarkMode = false; // 深色模式状态
    private String searchQuery = ""; // 漫画内搜索关键字（小写）
    private int customTextColor = -1; // 自定义文字色：-1 表示跟随主题默认
    private int fixedItemWidth = 0;   // 固定 item 宽度(px)：>0 时覆盖默认，用于「继续阅读」头部与网格列宽对齐
    // 固定 item 高度(px)缓存，索引 0=漫画卡片 / 1=分组卡片（0=还没量过）。
    // 与 fixedItemWidth 配套：宽度一旦变化就作废重算（见 applyFixedGridSize / setFixedItemWidth）。
    private final int[] gridFixedHeight = new int[2];

    /**
     * 量尺寸 / 取父容器用的 RecyclerView（{@code onCreateViewHolder} 收到的那个 parent）。
     * <p>★为什么必须存下它：RecyclerView 是**先**把条目从自己身上 detach、**再** bind、
     * **最后** addView 的（{@code ViewGroup.removeFromArray} 会把 {@code mParent} 置 null），
     * 所以在 {@code onBindViewHolder} 里 {@code itemView.getParent() instanceof ViewGroup}
     * <b>恒为 false</b>。{@code applyFixedGridSize} 以前正是拿它当前置判断 ——
     * 于是「把卡片宽高钉死」这一步每次都被早退掉、成了死代码，条目尺寸只能停在
     * inflate 那一刻的静态值上（容器的静态高度 / GridLayoutManager 按跨度给的宽度）。
     * 症状：切到某个书架时缩略图尺寸、行距与边距漂移，切走再回来才好。</p>
     */
    private ViewGroup sizeParent;

    private boolean gridMode = true;  // true=网格(卡片填满列宽、高度按比例); false=横向续读(固定尺寸)
    private boolean listMode = false;  // true=列表(纵向行式文件预览样式)；优先级高于 gridMode
    private int blurLevel = 0; // 缩略图模糊档位：0=关 1=轻度 2=重度
    private boolean showReadProgress = true; // 是否显示缩略图阅读进度（左上角进度总页数 + 右下角收藏）

    // 分组卡片：与单本漫画放在同一个序列里、按同一套规则排序（收藏优先 + 当前排序方式），
    // 也就是把分组当成一个「漫画对象」参与排序，不再固定排在所有漫画之前。
    // 为空时适配器行为与「没有分组功能」完全一致，「最近阅读」头部等场景也不受影响。
    private List<ComicGroup> groupList = new ArrayList<>();

    // 排序方式：取值与 MainActivity.SortType 的序号一一对应
    //   0=名称正序 1=名称倒序 2=时间正序 3=时间倒序 4=页数正序 5=页数倒序
    // 分组本身没有「总页数 / 最后阅读时间」，由 MainActivity 的后台线程用组内成员折算后
    // 写进 ComicGroup（sortTime / sortPageCount，见 ComicGroup#setSortStats）。
    private static final int SORT_NAME_ASC = 0;
    private int sortType = SORT_NAME_ASC;

    // 混排后的显示顺序：编码 >=0 表示 comicList 的下标；<0 表示分组，分组下标 = -code-1。
    // orderValid=false 或长度与数据对不上时按当前排序规则重建（见 ensureOrder）。
    private int[] orderCodes = null;
    private boolean orderValid = false;
    // 在 orderCodes 基础上按搜索关键字过滤后的实际显示顺序
    private final List<Integer> displayCodes = new ArrayList<>();

    // 拖动期间为 true：显示顺序不再由排序规则推导，而是由 ItemTouchHelper 通过
    // moveInDragOrder() 直接驱动 displayCodes（这样「拖到哪里就插到哪里」的实时让位才对得上）。
    // 拖动结束后调用 endDragOrder() 交回给排序规则，由调用方统一刷新。
    private boolean dragOrderActive = false;

    // viewType：宫格/列表各自独立，切换视图大小或分组/漫画切换时强制 ViewHolder 重建
    private static final int VIEW_COMIC = 0;
    private static final int VIEW_COMIC_LIST = 1;
    private static final int VIEW_GROUP = 2;
    private static final int VIEW_GROUP_LIST = 3;

    // 分组卡片封面最多拼贴的缩略图张数（2×2 槽位）
    private static final int GROUP_COVER_MAX = 4;

    // 拖动用的稳定键前缀：漫画 "c:<comicId>"，分组 "g:<groupId>"。
    // 拖动过程中位置一直在变，靠下标认条目会错位，所以一律用键来标识被拖项与落点目标。
    // MainActivity / BookShelfPagerAdapter 复用这两个常量，不要在别处硬编码。
    public static final String KEY_PREFIX_COMIC = "c:";
    public static final String KEY_PREFIX_GROUP = "g:";

    /**
     * 长按条目的接管钩子：宿主（书架页）可以把「长按」升级成「继续保持按压 → 开始拖动」。
     * <p><b>只在长按（多选）模式下才调用</b>：漫画必须先长按进入多选、条目变绿，
     * 之后在多选态里再长按这一条、继续按住才会被本钩子受理开始拖动。
     * 普通态的长按<b>不</b>调用本钩子 —— 它只负责进入多选模式，绝不直接开始拖动。</p>
     * <p>dragKey 是条目的稳定键（{@link #KEY_PREFIX_COMIC} / {@link #KEY_PREFIX_GROUP} 前缀）。
     * 这里刻意不传 position：调用时列表可能刚因「进入多选模式」重绑过，那一瞬
     * {@code getBindingAdapterPosition()} 会返回 NO_POSITION，用键才靠得住。</p>
     * 返回 true 表示已受理（计时已排上）。只有书架页会设置它；分组弹窗页 / 续读头部不设置，
     * 长按行为保持原样。
     */
    public interface DragPressHandler {
        boolean onDragPress(String dragKey, boolean isGroup);
    }

    // ★唯一调用点（见 ComicAdapter 多选态分支的长按监听）：已经是长按模式，条目本就是绿色选中底，
    //   继续按住即升级为拖动，拖动全程沿用这份样式。
    //   钩子返回 false（不受理拖动，例如非「阅读时间」排序）时，调用方回落到「长按退出多选」。

    private DragPressHandler dragPressHandler;

    public void setDragPressHandler(DragPressHandler handler) {
        this.dragPressHandler = handler;
    }

    public interface OnComicClickListener {
        void onComicClick(Comic comic);
        void onComicLongClick(Comic comic);
        void onFavoriteClick(Comic comic);
        void onSelectionChanged(int selectedCount);
        /** 点击分组卡片（打开分组详情页） */
        void onGroupClick(ComicGroup group);
        /**
         * 长按分组卡片 —— <b>普通态</b>：与长按单本漫画完全一致，只负责进入多选并选中该分组，
         * <b>不弹任何菜单</b>。进入多选后再长按一次即升级为拖动（见 DragPressHandler）。
         */
        void onGroupLongClickEnterSelection(ComicGroup group);
        /** 点击分组卡片上的收藏星标（分组也可收藏，与单本漫画一致） */
        void onGroupFavoriteClick(ComicGroup group);
    }

    public ComicAdapter(Context context, List<Comic> comicList, OnComicClickListener listener) {
        this.context = context;
        this.comicList = comicList;
        this.listener = listener;
    }

    public void setSelectionMode(boolean selectionMode) {
        isSelectionMode = selectionMode;
        if (!selectionMode) {
            selectedKeys.clear();
        }
        notifyDataSetChanged();
    }

    public boolean isSelectionMode() {
        return isSelectionMode;
    }

    public void setDarkMode(boolean darkMode) {
        this.isDarkMode = darkMode;
        notifyDataSetChanged();
    }

    // 设置缩略图模糊档位：0=关 1=轻度 2=重度，并立即刷新
    public void setBlurLevel(int level) {
        this.blurLevel = level;
        notifyDataSetChanged();
    }

    // 设置是否显示缩略图阅读进度（左上角进度总页数 + 右下角收藏），并立即刷新
    public void setShowReadProgress(boolean show) {
        this.showReadProgress = show;
        notifyDataSetChanged();
    }

    // 设置漫画区自定义文字颜色（-1 表示跟随主题默认），并立即刷新
    public void setCustomTextColor(int color) {
        this.customTextColor = color;
        notifyDataSetChanged();
    }

    // 替换底层漫画列表并刷新（用于「继续阅读」头部数据更新）
    public void setComicList(List<Comic> list) {
        this.comicList = list;
        invalidateOrder();
        notifyDataSetChanged();
    }

    // 设置分组列表（与漫画一起按同一规则排序）；传空列表即关闭分组展示
    public void setGroups(List<ComicGroup> groups) {
        this.groupList = (groups != null) ? groups : new ArrayList<ComicGroup>();
        invalidateOrder();
        notifyDataSetChanged();
    }

    public List<ComicGroup> getGroups() {
        return groupList;
    }

    /**
     * 设置排序方式（取值同 MainActivity.SortType 序号），分组与漫画一起重排。
     */
    public void setSortType(int type) {
        if (this.sortType == type) return;
        this.sortType = type;
        invalidateOrder();
        notifyDataSetChanged();
    }

    /**
     * 重新计算「分组 + 漫画」的混排顺序并刷新。
     * 外部直接改动 comicList 内容（长度不变）后调用，否则顺序可能仍是旧的。
     */
    public void refreshMixedOrder() {
        invalidateOrder();
        notifyDataSetChanged();
    }

    // 标记顺序失效：下次取数据时按当前排序规则重建
    private void invalidateOrder() {
        orderValid = false;
    }

    // 数据条数变化 / 顺序失效时重建显示顺序（O(1) 判断，避免每次绑定都重排）
    private void ensureOrder() {
        // 拖动期间显示顺序由 moveInDragOrder 直接维护，绝不能被排序规则重建覆盖
        if (dragOrderActive) return;
        int expected = (comicList == null ? 0 : comicList.size())
                + (groupList == null ? 0 : groupList.size());
        if (!orderValid || orderCodes == null || orderCodes.length != expected) {
            rebuildOrder();
        }
    }

    // ==================== 长按拖动 ====================

    /**
     * 开始拖动：把「当前显示顺序」冻结成拖动期间的顺序基准，之后由 moveInDragOrder 直接改它。
     * 必须由调用方在 ItemTouchHelper 的拖动开始回调里调用。
     */
    public void beginDragOrder() {
        if (dragOrderActive) return;
        ensureOrder();
        dragOrderActive = true;
    }

    public boolean isDragOrderActive() {
        return dragOrderActive;
    }

    /**
     * 拖动过程中把第 from 个条目移动到第 to 个（**插入语义**：中间条目整体让位一格）。
     * 语义必须与 notifyItemMoved(from,to) 完全一致，否则 RecyclerView 会拿到错的数据。
     */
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
     * <p>用途只有一个：整批拖动时其余选中项被剔除后，被拖那一条会跟着往前挪几格；
     * 把它挪回<b>原来的下标</b>，它的布局格子就还是「手指按住的那一格」——
     * 画在上面的卡片正好压住这个洞，旁边的条目也不会被卡片盖住。
     * 这次挪动只动 displayCodes，收尾重建（{@code rebuildDisplayCodes}）时自然作废。</p>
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
     * 结束拖动：只解冻顺序，不重建、不通知 —— 位置数据还要留给调用方算落点（
     * 一重建 displayCodes 就回到排序规则的顺序，落点下标就全错了）。
     * 真正的刷新由调用方紧接着执行 refreshMixedOrder()（或不刷新，表示放弃这次拖动）。
     */
    public void endDragOrder() {
        dragOrderActive = false;
    }

    // 当前位置上是否为分组
    public boolean isGroupAtPosition(int position) {
        ensureOrder();
        return isGroupAt(position);
    }

    // 当前位置上的漫画（不是漫画则返回 null）
    public Comic getComicAtPosition(int position) {
        ensureOrder();
        int code = codeAt(position);
        if (code == NO_CODE || code < 0 || comicList == null || code >= comicList.size()) return null;
        return comicList.get(code);
    }

    // 当前位置上的分组（不是分组则返回 null）
    public ComicGroup getGroupAtPosition(int position) {
        ensureOrder();
        int code = codeAt(position);
        if (code == NO_CODE || code >= 0 || groupList == null) return null;
        int gi = -code - 1;
        return (gi < groupList.size()) ? groupList.get(gi) : null;
    }

    // 当前位置的拖动键（"c:<id>" / "g:<id>"）；空位返回 null
    public String getDragKeyAt(int position) {
        ensureOrder();
        return keyAt(position);
    }

    // 按键查当前显示位置；不在显示序列中（被搜索过滤掉）返回 -1
    public int indexOfDragKey(String key) {
        ensureOrder();
        if (key == null) return -1;
        for (int i = 0; i < displayCodes.size(); i++) {
            if (key.equals(keyAt(i))) return i;
        }
        return -1;
    }

    // 当前位置是否已收藏（收藏项在排序时恒排在未收藏项之前，拖动只能在同收藏状态的那一段里排位）
    public boolean isFavoriteAtPosition(int position) {
        ComicGroup g = getGroupAtPosition(position);
        if (g != null) return g.isFavorite();
        Comic c = getComicAtPosition(position);
        return c != null && c.isFavorite();
    }

    // 当前位置参与排序用的时间键：漫画 = 最后阅读时间，分组 = 排序时间（手动摆过则取手动值）
    public long getSortTimeAtPosition(int position) {
        ComicGroup g = getGroupAtPosition(position);
        if (g != null) return g.getSortTime();
        Comic c = getComicAtPosition(position);
        return (c != null) ? c.getLastReadTime() : 0L;
    }

    // 越界哨兵：取不到条目时返回它（不要用 0，那是合法编码）
    private static final int NO_CODE = Integer.MIN_VALUE;

    private int codeAt(int position) {
        if (position < 0 || position >= displayCodes.size()) return NO_CODE;
        return displayCodes.get(position);
    }

    // 显示位置 -> 拖动键（不做 ensureOrder，供拖动期间的内部循环用）
    private String keyAt(int position) {
        int code = codeAt(position);
        if (code == NO_CODE) return null;
        if (code < 0) {
            if (groupList == null) return null;
            int gi = -code - 1;
            if (gi >= groupList.size()) return null;
            ComicGroup g = groupList.get(gi);
            return (g == null) ? null : KEY_PREFIX_GROUP + g.getId();
        }
        if (comicList == null || code >= comicList.size()) return null;
        Comic c = comicList.get(code);
        return (c == null) ? null : KEY_PREFIX_COMIC + c.getId();
    }

    /**
     * 按「收藏优先 + 当前排序方式」把分组当成一本漫画，与漫画一起排序并生成显示编码。
     * 收藏的排在最前（与 Comic 的排序规则一致）；名称用自然排序，
     * 分组的「时间 / 页数」取组内成员折算出来的 sortTime / sortPageCount，
     * 所以组内任何一本被读过、分组在书架上的名次都会跟着变。
     */
    private void rebuildOrder() {
        int groupCount = (groupList == null) ? 0 : groupList.size();
        int comicCount = (comicList == null) ? 0 : comicList.size();
        List<MixedEntry> entries = new ArrayList<>(groupCount + comicCount);
        for (int i = 0; i < groupCount; i++) entries.add(new MixedEntry(groupList.get(i), i));
        for (int i = 0; i < comicCount; i++) entries.add(new MixedEntry(comicList.get(i), i));

        Collections.sort(entries, (a, b) -> {
            // 收藏优先（分组与漫画同一优先级，收藏的都排在未收藏之前）
            if (a.favorite != b.favorite) return a.favorite ? -1 : 1;
            final int primary;
            switch (sortType) {
                case 1: // 名称倒序
                    primary = FileUtils.compareNameNatural(b.name, a.name);
                    break;
                case 2: // 时间正序
                    primary = Long.compare(a.time, b.time);
                    break;
                case 3: // 时间倒序
                    primary = Long.compare(b.time, a.time);
                    break;
                case 4: // 页数正序
                    primary = Integer.compare(a.count, b.count);
                    break;
                case 5: // 页数倒序
                    primary = Integer.compare(b.count, a.count);
                    break;
                case 0: // 名称正序
                default:
                    primary = FileUtils.compareNameNatural(a.name, b.name);
                    break;
            }
            if (primary != 0) return primary;
            // ★排序键完全相同（典型：一批文件在同一秒导入、又都没读过 → lastReadTime 一模一样）
            //   时必须有确定的先后，否则位置会随装载顺序漂 —— 见 compareTieBreak 的说明。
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
     * 排序键相同时的<b>确定性次键</b>。
     * <p><b>为什么必须有</b>（2026-10-26 用户报「同一时间导入的一批，移动 3 个后显示位置不对」）：
     * 只比时间 / 页数时，一整个「同值段」在比较里都是相等元素，谁在前完全由<b>输入列表的顺序</b>
     * 决定（Collections.sort 是稳定排序，会沿用当前排列）。而那个顺序来自「漫画装载顺序」——
     * 文件系统枚举顺序、批量拖动时被改写过的对象顺序都可能不同，于是同一批文件在重启 / 刷新 /
     * 批量拖动之后就可能换位。次键把比较补成<b>全序</b>，同值段的先后从此恒定。</p>
     * <p>取「名称自然排序」而不是 id / 下标：同一批导入的分卷（第01-10话、第11-20话…）按名字
     * 排就是用户期望的顺序，而且与文件枚举顺序无关。名称也完全相同时用下标兜底，只为保证
     * 比较是全序（不依赖排序算法的稳定性）。</p>
     */
    private static int compareTieBreak(MixedEntry a, MixedEntry b) {
        int byName = FileUtils.compareNameNatural(a.name, b.name);
        if (byName != 0) return byName;
        return Integer.compare(a.index, b.index);
    }

    // 在混排顺序基础上套用搜索关键字过滤，得到真正显示的条目顺序
    private void rebuildDisplayCodes() {
        displayCodes.clear();
        if (orderCodes == null) return;
        int groupCount = (groupList == null) ? 0 : groupList.size();
        int comicCount = (comicList == null) ? 0 : comicList.size();
        for (int code : orderCodes) {
            if (code < 0) {
                int gi = -code - 1;
                if (gi >= groupCount) continue;
                ComicGroup g = groupList.get(gi);
                if (g == null) continue;
                if (dragHiddenKeys.contains(KEY_PREFIX_GROUP + g.getId())) continue;
                if (!searchQuery.isEmpty()
                        && (g.getName() == null || !g.getName().toLowerCase().contains(searchQuery))) {
                    continue;
                }
                displayCodes.add(code);
            } else {
                if (code >= comicCount) continue;
                Comic c = comicList.get(code);
                if (c == null) continue;
                if (dragHiddenKeys.contains(KEY_PREFIX_COMIC + c.getId())) continue;
                if (!searchQuery.isEmpty()
                        && (c.getTitle() == null || !c.getTitle().toLowerCase().contains(searchQuery))) {
                    continue;
                }
                displayCodes.add(code);
            }
        }
    }

    // 排序用的统一键：把分组和漫画都折算成「名称 / 收藏 / 时间 / 数量」四个可比值
    private static final class MixedEntry {
        final boolean isGroup;
        final int index;
        final String name;
        final boolean favorite;
        final long time;
        final int count;

        MixedEntry(ComicGroup group, int index) {
            this.isGroup = true;
            this.index = index;
            this.name = (group.getName() == null) ? "" : group.getName();
            this.favorite = group.isFavorite();
            // ★「时间 / 数量」必须由组内成员折算（loadComicGroups 后台线程写入 ComicGroup）：
            //   time  = 组内最后阅读时间 → 组里读过的漫画一旦被读，分组要跟着往前排；
            //   count = 组内总页数       → 与「漫画按页数排」同一口径。
            // 之前 time 取 createdAt、count 取组内漫画数，导致「读完组内第 2 本后分组不动」
            // （创建时间永不变化，排序键是死的）。
            // 折算尚未就绪时 count 回退到组内漫画数，避免拿 0 比较把分组顶到最前。
            this.time = group.getSortTime();
            this.count = group.isStatsReady() ? group.getSortPageCount() : group.getComicCount();
        }

        MixedEntry(Comic comic, int index) {
            this.isGroup = false;
            this.index = index;
            this.name = (comic.getTitle() == null) ? "" : comic.getTitle();
            this.favorite = comic.isFavorite();
            this.time = comic.getLastReadTime();
            // ★必须用「不触发加载」的版本：rebuildOrder 会对**每一本**漫画取排序键，走
            //   getTotalPages() 时还没加载的漫画会逐个触发 ensureContentLoaded()（目录扫描 +
            //   图片列表 JSON 写盘）—— 213 本的书架切过来全压主线程，实测直接卡死
            //   （AppScout 3.4s、丢 487 帧，用户看到的就是「切换书架失败」）。
            //   内容本应由 loadComicsInBackground 在后台预热好，这里再兜一道，保证主线程零 I/O。
            this.count = comic.getTotalPagesCached();
        }
    }

    // 设置固定 item 宽度(px)：>0 时网格卡片（漫画 / 分组）的宽高都钉死成「视图大小」算出的固定值，
    // 不再随 RecyclerView 的实测尺寸漂移（见 applyFixedGridSize）；0 = 不固定（列表模式 / 未启用）。
    // 宽度变了必须让缓存的高度作废重算，并重绑一次，让已显示的条目立刻换到新尺寸。
    public void setFixedItemWidth(int widthPx) {
        if (widthPx == fixedItemWidth) return; // 值没变就别白重绑一次（切书架时会频繁调用）
        this.fixedItemWidth = widthPx;
        gridFixedHeight[0] = 0;
        gridFixedHeight[1] = 0;
        notifyDataSetChanged();
    }

    // 设置是否为网格模式：true=填满列宽、高度按封面宽高比自适应；
    // false=横向「继续阅读」等场景，使用固定尺寸保持原外观
    public void setGridMode(boolean gridMode) {
        this.gridMode = gridMode;
        notifyDataSetChanged();
    }

    // 设置是否为列表模式（纵向行式文件预览样式）：true=行式；false=宫格/横向续读
    public void setListMode(boolean listMode) {
        this.listMode = listMode;
        notifyDataSetChanged();
    }

    public boolean isListMode() {
        return listMode;
    }

    public boolean isDarkMode() {
        return isDarkMode;
    }

    // ==================== 多选（基于稳定键） ====================

    /** 某稳定键当前是否处于选中态（分组 "g:..." / 漫画 "c:..."） */
    public boolean isItemSelected(String key) {
        return key != null && selectedKeys.contains(key);
    }

    /** 切换某稳定键的选中态，并通知宿主刷新标题栏计数 */
    public void toggleItemSelection(String key) {
        if (key == null) return;
        if (selectedKeys.contains(key)) selectedKeys.remove(key);
        else selectedKeys.add(key);
        if (listener != null) listener.onSelectionChanged(selectedKeys.size());
    }

    /** 当前选中项数量（分组 + 漫画都算一项） */
    public int getSelectedCount() {
        return selectedKeys.size();
    }

    /** 当前所有选中键的拷贝（"c:..." / "g:..."） */
    public Set<String> getSelectedKeys() {
        return new HashSet<>(selectedKeys);
    }

    /** 解析选中键里属于「单本漫画」的部分，返回 Comic 列表（不含分组） */
    public List<Comic> getSelectedComics() {
        List<Comic> result = new ArrayList<>();
        if (comicList == null) return result;
        for (String key : selectedKeys) {
            if (key == null || !key.startsWith(KEY_PREFIX_COMIC)) continue;
            String id = key.substring(KEY_PREFIX_COMIC.length());
            for (Comic c : comicList) {
                if (c != null && id.equals(c.getId())) { result.add(c); break; }
            }
        }
        return result;
    }

    /** 解析选中键里属于「分组」的部分，返回 ComicGroup 列表（不含单本漫画） */
    public List<ComicGroup> getSelectedGroups() {
        List<ComicGroup> result = new ArrayList<>();
        if (groupList == null) return result;
        for (String key : selectedKeys) {
            if (key == null || !key.startsWith(KEY_PREFIX_GROUP)) continue;
            String id = key.substring(KEY_PREFIX_GROUP.length());
            for (ComicGroup g : groupList) {
                if (g != null && id.equals(g.getId())) { result.add(g); break; }
            }
        }
        return result;
    }

    /**
     * 把选择集收窄成「只选中 key 这一条」（其余全部取消），用于多选态下开始拖动时。
     * <p>拖动本质是「挪这一条」，若还挂着别的选中项，拖完之后批量栏（删除 / 移动）
     * 会把「本来没打算动的那几条」一起算进去，操作对象与用户预期不符。所以一旦升级为拖动，
     * 就先把选择集收窄成正在拖的那一条。</p>
     * <p>返回是否真的发生了变化：本来只选了它自己时返回 false，调用方可据此跳过多余的重绑
     * （拖动前重绑是有代价的 —— 会让刚长按出来的绿底闪一下）。</p>
     */
    public boolean keepOnlySelection(String key) {
        if (key == null) return false;
        if (selectedKeys.size() == 1 && selectedKeys.contains(key)) return false;
        selectedKeys.clear();
        selectedKeys.add(key);
        notifyDataSetChanged();
        if (listener != null) {
            listener.onSelectionChanged(1);
        }
        return true;
    }

    /**
     * 这次拖动是否应「带上全部选中项一起动」。
     * <p>四个条件<b>全部</b>满足才成立：① 被拖的是单本漫画（拖分组是「合并」语义，不在此列）；
     * ② 当前选中项多于 1 个；③ 被拖的那一条确实在选中集里；
     * ④ 选中集里<b>全是单本漫画</b>（混进分组就退回「只拖自己」，否则「分组和漫画一起落到某处」
     * 没有明确语义）。</p>
     * <p>不成立时，拖动前会把选择集收窄成「正在拖的这一条」
     * （见 {@code BookShelfPagerAdapter.PageDragCallback} 与 {@link #keepOnlySelection(String)}），
     * 即「拖动 = 挪这一条」的老行为。</p>
     */
    public boolean isMultiDrag(String dragKey) {
        if (dragKey == null || !dragKey.startsWith(KEY_PREFIX_COMIC)) return false;
        if (selectedKeys.size() <= 1 || !selectedKeys.contains(dragKey)) return false;
        for (String k : selectedKeys) {
            if (k == null || !k.startsWith(KEY_PREFIX_COMIC)) return false;
        }
        return true;
    }

    /**
     * 拖动期间临时把一批条目从显示序列里<b>剔除</b>（传 null / 空集合 = 全部还原）。
     * <p>用于「多选整批拖动」：除被拖那一本之外的选中项都从列表里拿掉，后面的条目顺移上来
     * 把空位填掉 —— 用户看到的是「这一批被拿走、网格自动补齐」，只留手指按住的那一格是空的
     * （被拖那一本必须留在显示序列里，ItemTouchHelper 得拿着它的 ViewHolder 才拖得动）。</p>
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
     * <p>给拖动收尾用：调用方紧接着还有一次整表刷新（{@code MainActivity#refreshAfterDrag} 里的
     * {@code refreshMixedOrder}），这里再 notify 一次只会多一帧全量重绑。</p>
     * <p>★合并收尾（松手就并进目标 / 新建分组）期间这批条目是<b>故意</b>保持隐藏的，
     * 必须靠这里还原，否则它们会永久不显示。</p>
     */
    public void clearDragHiddenKeys() {
        if (dragHiddenKeys.isEmpty()) return;
        dragHiddenKeys.clear();
        rebuildDisplayCodes();
    }

    public void clearSelection() {
        selectedKeys.clear();
        notifyDataSetChanged();
        if (listener != null) {
            listener.onSelectionChanged(0);
        }
    }

    public void selectAll() {
        selectedKeys.clear();
        ensureOrder();
        for (int i = 0; i < displayCodes.size(); i++) {
            String key = keyAt(i);
            if (key != null) selectedKeys.add(key);
        }
        notifyDataSetChanged();
        if (listener != null) {
            listener.onSelectionChanged(selectedKeys.size());
        }
    }

    /**
     * 设置漫画内搜索关键字，实时过滤当前列表（分组按分组名、漫画按书名匹配）
     */
    public void setSearchQuery(String query) {
        this.searchQuery = (query == null ? "" : query).toLowerCase().trim();
        ensureOrder();          // 顺序尚未建立时先按当前排序规则建好
        rebuildDisplayCodes();  // 再套用搜索关键字过滤
        notifyDataSetChanged();
    }

    /**
     * 当前过滤后可见的条目数量（分组 + 漫画，供空状态判断）
     */
    public int getDisplayedCount() {
        ensureOrder();
        return displayCodes.size();
    }

    /**
     * 根据搜索关键字过滤后的漫画列表（保持 comicList 自身顺序，仅用于批量勾选等场景；
     * 显示顺序见 displayCodes 的混排结果）
     */
    private List<Comic> getDisplayList() {
        if (comicList == null) {
            return new ArrayList<>();
        }
        if (searchQuery.isEmpty()) {
            return comicList;
        }
        List<Comic> filtered = new ArrayList<>();
        for (Comic comic : comicList) {
            if (comic.getTitle() != null && comic.getTitle().toLowerCase().contains(searchQuery)) {
                filtered.add(comic);
            }
        }
        return filtered;
    }

    /**
     * 兼容旧调用点（如进入多选模式的初始选中）：按漫画稳定键切换选中态。
     * 新代码请直接用 {@link #toggleItemSelection(String)}。
     */
    public void toggleSelection(Comic comic) {
        if (comic == null) return;
        toggleItemSelection(KEY_PREFIX_COMIC + comic.getId());
    }

    @NonNull
    @Override
    public ComicViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view;
        float density = context.getResources().getDisplayMetrics().density;
        final boolean isGroup = (viewType == VIEW_GROUP || viewType == VIEW_GROUP_LIST);
        // onCreateViewHolder 拿到的 parent 就是 RecyclerView：记下来当「钉尺寸」的父容器
        // （绑定期 itemView.getParent() 是 null，见 sizeParent 字段注释）。
        sizeParent = parent;

        if (listMode) {
            // 列表模式：行式文件预览样式（封面缩略图 + 书名 + 进度 + 收藏星标），整行占满宽度
            view = LayoutInflater.from(context).inflate(
                    isGroup ? R.layout.comic_group_item_list : R.layout.comic_item_list, parent, false);
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                view.setLayoutParams(lp);
            }
        } else if (isGroup) {
            // 分组卡片：与漫画卡片同为 CardView，填满列宽、封面按 3:4 比例自适应
            view = LayoutInflater.from(context).inflate(R.layout.comic_group_item, parent, false);
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null) {
                lp.width = (fixedItemWidth > 0) ? fixedItemWidth : ViewGroup.LayoutParams.MATCH_PARENT;
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                view.setLayoutParams(lp);
            }
        } else {
            view = LayoutInflater.from(context).inflate(R.layout.comic_item, parent, false);
            CardView cardView = (CardView) view;

            if (gridMode) {
                // 网格模式：卡片填满所在列宽，高度由 comic_item.xml 中封面 dimensionRatio(3:4) 自动推导，
                // 因此小(4列)/中(3列)/大(2列) 切换时高度按比例同步变化。
                // 横向「最近阅读」头部也走此分支，并通过 fixedItemWidth 指定与网格相同的列宽，使其随视图大小缩放。
                ViewGroup.LayoutParams lp = cardView.getLayoutParams();
                if (lp != null) {
                    lp.width = (fixedItemWidth > 0) ? fixedItemWidth : ViewGroup.LayoutParams.MATCH_PARENT;
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    cardView.setLayoutParams(lp);
                }
            } else {
                // 横向「继续阅读」等场景：固定尺寸，保持原有外观（覆盖网格模式的宽高比约束）
                int w = 130, coverH = 180, h = 240;
                if (FileUtils.isHarmonyOS()) {
                    w = 110;
                    coverH = 150;
                    h = 200;
                }
                ViewGroup.LayoutParams lp = cardView.getLayoutParams();
                if (lp != null) {
                    lp.width = (int) (w * density + 0.5f);
                    lp.height = (int) (h * density + 0.5f);
                    cardView.setLayoutParams(lp);
                }
                ImageView cover = view.findViewById(R.id.comic_cover);
                ViewGroup.LayoutParams cLp = cover.getLayoutParams();
                if (cLp != null) {
                    cLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    cLp.height = (int) (coverH * density + 0.5f);
                    cover.setLayoutParams(cLp);
                }
            }
        }

        return new ComicViewHolder(view, isGroup);
    }

    @Override
    public int getItemViewType(int position) {
        // 分组与漫画、宫格与列表各自使用独立 viewType：
        // 切换视图大小或条目类型时必须让 RecyclerView 重建 ViewHolder（重新 inflate 对应布局）
        ensureOrder();
        if (isGroupAt(position)) return listMode ? VIEW_GROUP_LIST : VIEW_GROUP;
        return listMode ? VIEW_COMIC_LIST : VIEW_COMIC;
    }

    @Override
    public void onBindViewHolder(@NonNull ComicViewHolder holder, int position) {
        ensureOrder();
        if (position < 0 || position >= displayCodes.size()) return;
        int code = displayCodes.get(position);
        // ★网格条目先把尺寸钉死成「视图大小」算出的固定宽高（列表模式自动跳过），再绑内容。
        // 每次绑定都要做：ViewHolder 复用时 onCreateViewHolder 不会重跑，池里的 View
        // 可能带着别的位置 / 别的视图大小留下的尺寸。
        applyFixedGridSize(holder, code < 0);
        // ★顺带无条件复位缩放：拖动会把条目临时缩到 80%（见 BookShelfPagerAdapter），
        // 而重绑不会重置 scale —— 复用到一个带着缩放的 View，就会表现为「缩略图莫名变小」。
        // 拖动期间每帧都会由 onChildDraw 重新按需设置，这里复位不会影响拖动观感。
        holder.itemView.setScaleX(1f);
        holder.itemView.setScaleY(1f);
        // ★同样无条件复位「位移」与「透明度」：RecyclerView 复用 ViewHolder 时不会重置这两个属性，
        // 而它们恰恰会被两处写入 ——
        //   1) ItemTouchHelper 拖动期间逐帧写 setTranslationX/Y（见 BookShelfPagerAdapter.onChildDraw）；
        //   2) 默认条目动画 DefaultItemAnimator 的 change / move 动画本身就是用 translation 驱动的。
        // 只要动画被打断（切书架会 notifyDataSetChanged + 重排，animation 常被中断）或拖动收尾没走
        // 完整路径（兜底守护路径不经过 ItemTouchHelper 的 translation 复位），残留的翻译量就会
        // 被复用到下一本漫画上：整格（连同其中的星标、标题）偏到一边、行距忽大忽小。
        // 复位是幂等的 —— 真正在播的动画下一帧会把值再写回来，不会打断动画。
        holder.itemView.setTranslationX(0f);
        holder.itemView.setTranslationY(0f);
        holder.itemView.setAlpha(1f);
        if (code < 0) {
            int gi = -code - 1;
            if (groupList == null || gi < 0 || gi >= groupList.size()) return;
            bindGroup(holder, groupList.get(gi));
        } else {
            if (comicList == null || code >= comicList.size()) return;
            bindComic(holder, comicList.get(code));
        }
    }

    // position 处的条目是否为分组（编码 <0 即分组）
    private boolean isGroupAt(int position) {
        return position >= 0 && position < displayCodes.size() && displayCodes.get(position) < 0;
    }

    /**
     * 绑定分组卡片：封面为分组内最多 4 本漫画封面的拼贴，标题为分组名，角标显示漫画数量。
     * 普通模式点击进入分组弹窗页、长按弹出分组操作菜单；多选模式与单本漫画一致 —
     * 点击切换选中并铺绿底、长按可升级为拖动（分组本身也能被批量移动 / 删除 / 合并分组）。
     */
    private void bindGroup(ComicViewHolder holder, ComicGroup group) {
        holder.titleTextView.setText(group.getName());

        if (holder.groupCountTextView != null) {
            // 宫格：数量显示在封面左上角竖排区的第 2 行（第 1 行是「合集」角标）
            // 列表：作为第二行「N 本漫画」
            holder.groupCountTextView.setText(listMode
                    ? group.getComicCount() + " 本漫画"
                    : group.getComicCount() + " 本");
        }

        // 文字颜色：与单本漫画保持一致（自定义色 > 列表昼夜分级 / 宫格昼夜）
        int titleColor;
        int subColor;
        if (customTextColor != -1) {
            titleColor = customTextColor;
            subColor = customTextColor;
        } else if (listMode) {
            titleColor = isDarkMode
                    ? ContextCompat.getColor(context, android.R.color.white)
                    : ContextCompat.getColor(context, R.color.dialog_text_primary_light);
            subColor = isDarkMode
                    ? ContextCompat.getColor(context, R.color.textSecondary)
                    : ContextCompat.getColor(context, R.color.dialog_text_secondary_light);
        } else {
            titleColor = isDarkMode
                    ? ContextCompat.getColor(context, android.R.color.white)
                    : ContextCompat.getColor(context, android.R.color.black);
            subColor = titleColor;
        }
        holder.titleTextView.setTextColor(titleColor);
        if (holder.groupCountTextView != null) {
            holder.groupCountTextView.setTextColor(listMode ? subColor : android.graphics.Color.WHITE);
        }

        // 宫格分组卡片左上角的「N 本」色块：列表模式是普通文字（不要半透明底色）
        if (holder.groupCountTextView != null) {
            holder.groupCountTextView.setBackgroundColor(listMode
                    ? android.graphics.Color.TRANSPARENT : 0x80000000);
        }
        // 注：原先这里还有一枚「合集」角标（group_badge，三横图标），
        // 已按需求从布局与代码里一并移除，不再需要引用。

        // 行/卡片底色：列表模式恢复行底色，宫格不设背景（卡片自带）
        applyItemBackground(holder.itemView, false);

        // 封面：分组内最多 4 本漫画的封面 2×2 拼贴。由外部（加载漫画的后台线程）预先解析好
        // 写入 ComicGroup.coverPaths，这里只读缓存，避免在主线程绑定卡片时做文件扫描。
        bindGroupCovers(holder, group);

        // 收藏星标：分组和单本漫画一样可收藏（宫格在卡片右下角、列表在行右侧）。
        // 多选模式下禁用（与单本漫画一致），避免误触收藏。
        final String groupKey = KEY_PREFIX_GROUP + group.getId();
        final boolean groupSelected = isSelectionMode && isItemSelected(groupKey);
        if (holder.favoriteButton != null) {
            holder.favoriteButton.setVisibility(View.VISIBLE);
            if (isSelectionMode) {
                holder.favoriteButton.setEnabled(false);
                holder.favoriteButton.setOnClickListener(null);
            } else {
                holder.favoriteButton.setEnabled(true);
                holder.favoriteButton.setOnClickListener(v -> {
                    if (listener != null) listener.onGroupFavoriteClick(group);
                });
            }
            holder.favoriteButton.setImageResource(group.isFavorite()
                    ? R.drawable.ic_star_filled : R.drawable.ic_star_empty);
        }

        if (isSelectionMode) {
            // 多选模式：分组条目与单本漫画一样可点击切换选中 + 铺绿底（长按可升级为拖动）
            applyItemBackground(holder.itemView, groupSelected);
            holder.itemView.setOnClickListener(v -> {
                toggleItemSelection(groupKey);
                int pos = holder.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos);
            });
            holder.itemView.setOnLongClickListener(v -> {
                // ★多选态长按分组：**只**升级为拖动，**不再弹分组操作菜单**。
                // 菜单里的重命名 / 移动 / 删除 / 收藏已分别由两处覆盖：
                //   ① 多选底部按钮栏（移动 / 删除）对选中项批量操作；
                //   ② 点开分组进入的「分组弹窗页」（页内有重命名 / 移出 / 移出分组）。
                // 分组本身**只用拖拽**：漫画→漫画 新建、漫画→分组 移入、分组→分组 合并
                // （原先批量栏那枚「分组」按钮及其弹窗页已移除）。
                // 长按再弹一个功能重叠的浮层只会挡住拖动、且和批量栏语义打架。
                // 拖动不受理时（非「阅读时间」排序 / 搜索中 / 分组弹窗页）什么都不做，
                // 与「单本漫画多选态长按但拖不动」的回落一致。
                if (dragPressHandler != null) {
                    dragPressHandler.onDragPress(groupKey, true);
                }
                return true;
            });
        } else {
            holder.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onGroupClick(group);
            });
            holder.itemView.setOnLongClickListener(v -> {
                // ★普通态长按分组 = 与长按单本漫画一模一样：只负责进入多选（并选中这个分组）。
                // 绝不弹操作菜单 —— 菜单是「多选态里再长按一次」才有，避免用户只想进多选
                // 却被一个转瞬即逝的浮层菜单劫走手势（浮层还会被升级拖动收掉，手感像出 bug）。
                if (listener != null) listener.onGroupLongClickEnterSelection(group);
                return true;
            });
        }
    }

    /**
     * 分组封面拼贴：**始终固定的 2×2 四格**（与张数无关）——
     *   第 1..N 张贴在左上→右上→左下→右下，张数不足的格子留空（保持小图尺寸，绝不放大/合并）。
     * 这样分组卡片无论组内是 1 本还是 4 本，都是一样的「四格小图」外观，和单本漫画的整块封面一眼区分。
     * 只切 visibility 与行 weight、不 addView/removeView，保证复用 ViewHolder 时不会残留上一次的排布。
     * <p><b>紫色描边的出现时机也由这里控制</b>（不是写在布局的 android:background 上），
     * 原因见下方注释。</p>
     */
    private void bindGroupCovers(ComicViewHolder holder, ComicGroup group) {
        List<String> covers = (group != null) ? group.getCoverPaths() : null;
        int count = (covers == null) ? 0 : Math.min(covers.size(), GROUP_COVER_MAX);

        // ★紫色描边必须和拼贴内容【一起】出现，不能自己先画出来。
        // 它原先挂在 group_cover_grid 的 android:background 上 —— 背景随视图创建立即渲染，
        // 而 4 张小图要等后台线程解析出 coverPaths 才填得上（本方法只读缓存、不做 IO），
        // 于是刷新书架时必然先闪一个「空紫框」、内容随后才补上；
        // 单本漫画那边没有外框、又是整块封面 + Glide 中性灰占位无缝过渡，所以观感对不上。
        // 做法：封面路径还没到手（count==0）时干脆不挂边框，只留 4 格中性灰占位块，
        // 等 coverPaths 到位再把边框连同内容一起挂上 —— 与漫画一致的「同时显示」。
        // ★必须排在下面那个早退【之前】：ViewHolder 是复用的，早退时若不复位，
        // 上一个分组留下的紫框会残留到当前分组上。
        View grid = holder.groupCoverGrid;
        if (grid != null) {
            grid.setBackgroundResource(count > 0
                    ? (listMode ? R.drawable.bg_group_cover_frame_small
                                : R.drawable.bg_group_cover_frame)
                    : 0);
        }

        if (holder.groupCoverImages == null || holder.groupCoverFirstRow == null
                || holder.groupCoverSecondRow == null) return;

        // 两行恒占位：不再按张数折叠第二行（否则 1~2 张会被拉大成整块，就不是「四格小图」了）
        holder.groupCoverSecondRow.setVisibility(View.VISIBLE);
        applyRowWeight(holder.groupCoverFirstRow, 1f);
        applyRowWeight(holder.groupCoverSecondRow, 1f);

        for (int i = 0; i < GROUP_COVER_MAX; i++) {
            ImageView iv = holder.groupCoverImages[i];
            if (iv == null) continue;
            iv.setVisibility(View.VISIBLE);
            String path = (i < count) ? covers.get(i) : null;
            if (path == null) {
                // 空槽位：清掉复用残留的图，放中性占位块 —— 这样「组内不足 4 本」也仍是整齐的 2×2 四格小图，
                // 不会因为某一格被拉大/留黑而变形（占位图绝不能用 ic_launcher_background：那是粉红方块）。
                Glide.with(context).clear(iv);
                iv.setImageResource(R.drawable.cover_placeholder);
                continue;
            }
            com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> rb =
                    Glide.with(context)
                            .load(path)
                            .placeholder(R.drawable.cover_placeholder)
                            .error(R.drawable.cover_placeholder);
            if (blurLevel == 1) {
                rb.override(160, 213).transform(new CenterCrop(), BlurTransformation.LIGHT);
            } else if (blurLevel == 2) {
                rb.override(160, 213).transform(new CenterCrop(), BlurTransformation.HEAVY);
            }
            rb.into(iv);
        }
    }

    /**
     * 把网格条目的尺寸钉死成「由『视图大小』算出的固定值」，每次绑定都重申一次。
     *
     * <p>宽度用 {@link #fixedItemWidth} —— 由外部按 <b>屏幕宽 / 列数 / 间距</b> 算好，只与「视图大小」
     * 设置有关，与 RecyclerView 的实测宽度无关；高度用同一宽度下量出来的固有高度。
     * 两者都给<b>确定值</b>（EXACTLY），条目尺寸因此恒定。</p>
     *
     * <p><b>为什么必须连高度也钉死</b>：RecyclerView 判断已绑定条目要不要重新测量的依据是
     * {@code isMeasurementUpToDate(childSize, spec, lp.height)} —— 当 {@code lp.height} 是
     * {@code wrap_content} 而 spec 是 {@code AT_MOST} 时，只要<b>新的上限 ≥ 当前高度</b>就认定
     * 「不用重测」。于是只要某次条目是在容器（RecyclerView）尺寸还没落定、可用高度偏小时被测量的，
     * 封面就会按偏小的可用高度被压小，之后容器恢复正常也<b>永远不会重新测量</b>
     * —— 表现就是「有时候切到某个书架，缩略图变小了，切走再回来才好」。
     * 高度改成固定值后，判据变成「必须精确等于这个高度」，任何偏差都会触发重测，尺寸不再漂移。</p>
     *
     * <p>列表模式不适用（行式布局撑满宽度、高度按内容自适应），由 {@code listMode} 直接跳过。</p>
     */
    private void applyFixedGridSize(ComicViewHolder holder, boolean isGroup) {
        if (listMode || !gridMode || fixedItemWidth <= 0 || holder == null) return;
        View item = holder.itemView;
        // ★这里**绝不能**用 item.getParent() 当前置判断：绑定期它是 null（见 sizeParent 字段注释），
        //   那样写会让整个方法恒早退、变成死代码。父容器一律走 gridParent()。
        if (item == null) return;
        ViewGroup.LayoutParams lp = item.getLayoutParams();
        if (lp == null) return;
        int height = gridItemHeightPx(gridParent(item), isGroup);
        if (height <= 0) return;
        if (lp.width != fixedItemWidth || lp.height != height) {
            lp.width = fixedItemWidth;
            lp.height = height;
            item.setLayoutParams(lp);
        }
    }

    /**
     * 量尺寸用的父容器：优先用条目当前的父，取不到就回落到 {@link #sizeParent}
     * （{@code onCreateViewHolder} 收到的 RecyclerView）。
     * <p>绑定期条目是从 RecyclerView 上 detach 下来的（{@code getParent()} 为 null），
     * 所以实际上绝大多数情况走的都是 {@code sizeParent}。</p>
     */
    private ViewGroup gridParent(View item) {
        if (item != null && item.getParent() instanceof ViewGroup) return (ViewGroup) item.getParent();
        return sizeParent;
    }

    /**
     * 量一次「当前列宽下条目的固有高度」并缓存（漫画卡片 / 分组卡片各一个缓存）。
     * 尺寸只由列宽决定（3:4 封面 + 固定 38dp 标题 + 卡片阴影余量），与内容无关，量一次就够。
     */
    private int gridItemHeightPx(ViewGroup parent, boolean isGroup) {
        final int idx = isGroup ? 1 : 0;
        if (gridFixedHeight[idx] > 0) return gridFixedHeight[idx];
        final int viewType = listMode
                ? (isGroup ? VIEW_GROUP_LIST : VIEW_COMIC_LIST)
                : (isGroup ? VIEW_GROUP : VIEW_COMIC);
        ComicViewHolder probe = createViewHolder(parent, viewType);
        View item = probe.itemView;
        int widthSpec = View.MeasureSpec.makeMeasureSpec(fixedItemWidth, View.MeasureSpec.EXACTLY);
        int heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        item.measure(widthSpec, heightSpec);
        int height = item.getMeasuredHeight();
        if (height > 0) gridFixedHeight[idx] = height;
        return height;
    }

    // 行高权重：分组封面区的两行按 weight 分配高度（0 表示该行折叠）
    private void applyRowWeight(LinearLayout row, float weight) {
        if (row == null) return;
        ViewGroup.LayoutParams lp = row.getLayoutParams();
        if (lp instanceof LinearLayout.LayoutParams && ((LinearLayout.LayoutParams) lp).weight != weight) {
            LinearLayout.LayoutParams rowLp = (LinearLayout.LayoutParams) lp;
            rowLp.weight = weight;
            row.setLayoutParams(rowLp);
        }
    }

    private void bindComic(ComicViewHolder holder, Comic comic) {
        holder.titleTextView.setText(comic.getTitle());
        // 列表模式第二行是「项数 · 进度」单行文本（宫格仍用 getProgressText() 的两行版本）
        holder.progressTextView.setText(listMode ? buildListSubtitle(comic) : comic.getProgressText());

        // 文字颜色：列表模式对齐文件浏览（主/次文字色分两级），宫格沿用「深色=白、浅色=黑」
        int titleColor;
        int subColor;
        if (customTextColor != -1) {
            // 自定义文字色：覆盖标题与进度文字（优先于昼夜默认）
            titleColor = customTextColor;
            subColor = customTextColor;
        } else if (listMode) {
            titleColor = isDarkMode
                    ? ContextCompat.getColor(context, android.R.color.white)
                    : ContextCompat.getColor(context, R.color.dialog_text_primary_light);
            subColor = isDarkMode
                    ? ContextCompat.getColor(context, R.color.textSecondary)
                    : ContextCompat.getColor(context, R.color.dialog_text_secondary_light);
        } else {
            titleColor = subColor = isDarkMode
                    ? ContextCompat.getColor(context, android.R.color.white)
                    : ContextCompat.getColor(context, android.R.color.black);
        }
        holder.titleTextView.setTextColor(titleColor);
        holder.progressTextView.setTextColor(subColor);

        // 宫格/续读的进度是压在封面上的小色块（半透明底）；列表模式下它是普通次要文字，不要底色
        if (listMode) {
            holder.progressTextView.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        } else if (isDarkMode) {
            holder.progressTextView.setBackgroundColor(0x80000000); // 50%透明黑色
        } else {
            holder.progressTextView.setBackgroundColor(0x80FFFFFF); // 50%透明白色
        }

        // 使用Glide加载封面图片
        if (comic.getCoverPath() != null) {
            com.bumptech.glide.RequestBuilder<android.graphics.drawable.Drawable> rb =
                    Glide.with(context)
                            .load(comic.getCoverPath())
                            .placeholder(R.drawable.cover_placeholder)
                            .error(R.drawable.cover_placeholder);
            // 模糊档位：1=轻度 BlurTransformation(50,10)，2=重度 BlurTransformation(10,5)
            if (blurLevel == 1) {
                // 模糊缩略图无需原图细节，先以小尺寸解码，解码与变换都更快
                rb.override(160, 213).transform(new CenterCrop(), BlurTransformation.LIGHT);
            } else if (blurLevel == 2) {
                rb.override(160, 213).transform(new CenterCrop(), BlurTransformation.HEAVY);
            }
            rb.into(holder.coverImageView);
        } else {
            // 没有封面图片：先清掉可能仍在排队的请求（复用 ViewHolder 时旧请求的回调会落到这块视图上），
            // 再放中性占位块
            Glide.with(context).clear(holder.coverImageView);
            holder.coverImageView.setImageResource(R.drawable.cover_placeholder);
        }

        // 设置收藏按钮状态
        if (comic.isFavorite()) {
            holder.favoriteButton.setImageResource(R.drawable.ic_star_filled);
            Log.i(TAG, "ComicAdapter: 设置收藏状态 - 标题: " + comic.getTitle() + ", 收藏: true");
        } else {
            holder.favoriteButton.setImageResource(R.drawable.ic_star_empty);
            Log.i(TAG, "ComicAdapter: 设置收藏状态 - 标题: " + comic.getTitle() + ", 收藏: false");
        }

        // 阅读进度开关：开启时显示左上角进度总页数 + 右下角收藏；关闭时二者均隐藏
        int progressVis = showReadProgress ? View.VISIBLE : View.GONE;
        holder.progressTextView.setVisibility(progressVis);
        holder.favoriteButton.setVisibility(progressVis);

        // 多选模式下的处理
        if (isSelectionMode) {
            // 显示选择状态（以卡片底色作为选中反馈，不再显示中间绿勾）
            final String comicKey = KEY_PREFIX_COMIC + comic.getId();
            boolean isSelected = isItemSelected(comicKey);

            // 被选中的漫画：标题切到单行跑马灯滚动；未选中恢复两行（与未进入多选时一致）
            applyMarquee(holder, isSelected);

            applyItemBackground(holder.itemView, isSelected);

            // 点击选择/取消选择（用绑定位置刷新，分组项占据前置位置，位置与漫画下标不再相等）
            holder.itemView.setOnClickListener(v -> {
                toggleItemSelection(comicKey);
                int pos = holder.getBindingAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos);
            });

            // 长按（已在长按/多选模式内）：继续保持按压 → 升级为拖动，拖动全程沿用这里的
            // 绿色选中样式（书架的拖动回调不会退回普通态）。拖动不受理时（非「阅读时间」排序 /
            // 搜索中 / 分组弹窗页）才回落到原行为：长按退出多选。
            holder.itemView.setOnLongClickListener(v -> {
                if (dragPressHandler != null
                        && dragPressHandler.onDragPress(KEY_PREFIX_COMIC + comic.getId(), false)) {
                    return true;
                }
                if (listener != null) {
                    listener.onComicLongClick(comic);
                }
                return true;
            });

            // 收藏按钮在多选模式下禁用
            holder.favoriteButton.setEnabled(false);
        } else {
            // 普通模式
            applyItemBackground(holder.itemView, false);

            // 退出多选后恢复默认两行标题（清理可能残留的跑马灯单行状态）
            applyMarquee(holder, false);

            holder.itemView.setOnClickListener(v -> {
                if (listener != null) {
                    listener.onComicClick(comic);
                }
            });

            holder.itemView.setOnLongClickListener(v -> {
                // ★只在「长按模式」里才允许拖动：普通态的长按只负责进入多选（条目变绿），
                // 不再受理拖动 —— 也就是不许「直接在原生书架上拖动」。
                // 想拖动要先长按进入多选，再在多选态里长按这一条、继续按住才会升级为拖动。
                if (listener != null) {
                    listener.onComicLongClick(comic);
                }
                return true;
            });

            // 收藏按钮在普通模式下启用
            holder.favoriteButton.setEnabled(true);
        }

        // 收藏按钮点击事件
        holder.favoriteButton.setOnClickListener(v -> {
            if (!isSelectionMode) {
                v.setClickable(false); // 防止重复点击
                if (listener != null) {
                    listener.onFavoriteClick(comic);
                }
                v.setClickable(true);
            }
        });
    }

    @Override
    public int getItemCount() {
        ensureOrder();
        return displayCodes.size();
    }

    /**
     * 控制选中态标题的显示方式：选中时以单行 marquee 跑马灯横向滚动；
     * 未选中/普通模式恢复为默认两行省略号，避免改变未选中漫画的外观。
     * 说明：Android 原生 TextView 的 marquee 仅支持单行（setSingleLine），故区分单行滚动与两行显示。
     */
    private void applyMarquee(ComicViewHolder holder, boolean on) {
        TextView tv = holder.titleTextView;
        if (on) {
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            tv.setMarqueeRepeatLimit(-1); // -1 = marquee_forever，持续滚动
            tv.setSelected(true);         // 触发跑马灯动画（与阅读页/文件浏览器一致的方式）
        } else {
            tv.setSelected(false);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            if (listMode) {
                // 列表模式：标题恒为单行省略号（文件预览样式）
                tv.setSingleLine(true);
            } else {
                tv.setSingleLine(false);
                tv.setMaxLines(2);
            }
        }
    }

    /**
     * 行卡片/选中底色：列表模式非选中时恢复行底色（与文件浏览一致，随昼夜），
     * 宫格/续读非选中时不设背景（保持卡片自身外观）。
     */
    private void applyItemBackground(View itemView, boolean selected) {
        if (selected) {
            itemView.setBackgroundResource(isDarkMode
                    ? R.drawable.selected_bookshelf_background
                    : R.drawable.selected_comic_background);
        } else if (listMode) {
            itemView.setBackgroundColor(isDarkMode
                    ? ContextCompat.getColor(context, R.color.cardBackground)
                    : ContextCompat.getColor(context, R.color.file_item_bg_light));
        } else {
            itemView.setBackgroundResource(0);
        }
    }

    /**
     * 列表模式第二行：阅读进度 + 总页数（单行）。宫格用 Comic.getProgressText() 的两行版本。
     */
    private String buildListSubtitle(Comic comic) {
        int total = comic.getTotalPages();
        String unit = (comic.isEpub() || comic.isMobi()) ? "章" : "页";
        if (total <= 0) {
            return "未读 · 共 0 " + unit;
        }
        int current = Math.min(Math.max(comic.getLastReadPage(), 0), total - 1);
        int progress = Math.min(100, (int) ((float) current / Math.max(1, total - 1) * 100));
        return "已读 " + progress + "% · 共 " + total + " " + unit;
    }

    public static class ComicViewHolder extends RecyclerView.ViewHolder {
        ImageView coverImageView;
        TextView titleTextView;
        TextView progressTextView;
        ImageView favoriteButton;

        // 以下仅分组卡片布局存在（漫画布局中均为 null）
        TextView groupCountTextView;
        // 注：原先的 groupBadgeView（「合集」三横角标）已随布局一并移除，此处不再保留字段。
        // 拼贴容器：紫色描边挂在它的 background 上，所以 bindGroupCovers 要拿它来控制描边的出现时机。
        View groupCoverGrid;
        LinearLayout groupCoverFirstRow;
        LinearLayout groupCoverSecondRow;
        ImageView[] groupCoverImages;

        public ComicViewHolder(@NonNull View itemView) {
            this(itemView, false);
        }

        public ComicViewHolder(@NonNull View itemView, boolean isGroup) {
            super(itemView);
            if (isGroup) {
                // 分组布局：标题/数量/封面拼贴槽位字段名与漫画不同，需分别取
                titleTextView = itemView.findViewById(R.id.group_label);
                groupCountTextView = itemView.findViewById(R.id.group_count);
                groupCoverGrid = itemView.findViewById(R.id.group_cover_grid);
                groupCoverFirstRow = itemView.findViewById(R.id.group_cover_row1);
                groupCoverSecondRow = itemView.findViewById(R.id.group_cover_row2);
                groupCoverImages = new ImageView[]{
                        itemView.findViewById(R.id.group_cover_1),
                        itemView.findViewById(R.id.group_cover_2),
                        itemView.findViewById(R.id.group_cover_3),
                        itemView.findViewById(R.id.group_cover_4)
                };
                // 分组也可收藏：宫格在卡片右上角、列表在行右侧（布局里同样是 favorite_button）
                favoriteButton = itemView.findViewById(R.id.favorite_button);
                coverImageView = null;
                progressTextView = null;
            } else {
                coverImageView = itemView.findViewById(R.id.comic_cover);
                titleTextView = itemView.findViewById(R.id.comic_title);
                progressTextView = itemView.findViewById(R.id.comic_progress);
                favoriteButton = itemView.findViewById(R.id.favorite_button);
            }
        }
    }
}