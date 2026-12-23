package com.comicreader.models;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 漫画分组：把多本单本漫画合并成书架上的一个「分组」条目。
 *
 * 层级关系（分组只有一层，分组内不允许再建分组）：
 *   书架(BookShelf) / 首页  ->  分组(ComicGroup)  ->  单本漫画(Comic)
 *
 * 归属方式与 Comic.shelfId 一致：shelfId == null 表示挂在首页，否则挂在对应书架下。
 * 漫画通过 Comic.getId()（形如 "comic_<hash>"）关联，与 BookShelf.comicIds 保持同一套 ID 体系。
 */
public class ComicGroup {

    private String id;              // 唯一标识符
    private String name;            // 分组名称（显示在书架上，也显示在分组详情页顶部）
    private String shelfId;         // 所属书架ID，null 表示首页
    private List<String> comicIds;  // 分组内的漫画ID列表
    private long createdAt;         // 创建时间
    // 是否收藏：分组在书架上被当成一个「漫画对象」参与排序，
    // 因此和单本漫画一样支持收藏（收藏的分组与收藏的漫画一起排在最前）。
    private boolean favorite;
    // 分组封面缩略图（取分组内最前面最多 4 本漫画的封面，书架卡片上拼贴显示）：
    // 运行时解析的缓存，不持久化。由加载漫画的后台线程填好，卡片绑定只读它，
    // 避免主线程做文件扫描。最多 4 张对应卡片的 2×2 拼贴槽位。
    private transient List<String> coverPaths = new ArrayList<>();

    // ===== 排序用的派生键（同样不持久化）=====
    // 分组在书架上被当成「一本漫画」参与排序（见 ComicAdapter.rebuildOrder），
    // 但它自己没有「最后阅读时间 / 总页数」，必须由成员漫画折算出来：
    //   sortTime      = 组内成员 lastReadTime 的最大值 —— 这个分组最近被读到什么时候
    //   sortPageCount = 组内成员 totalPages 之和      —— 这个分组一共有多少页
    // 由加载分组数据的后台线程算好后写回（要读盘，不能在主线程做）。
    // statsReady 表示折算结果是否已就绪：未就绪时排序回退到「组内漫画数」，
    // 避免拿 0 参与比较把分组顶到最前或最后。
    private transient long sortTime;
    private transient int sortPageCount;
    private transient boolean statsReady;

    // 手动摆位用的排序时间（持久化；0 = 没有被手动拖动过）。
    // 分组自己没有 lastReadTime，折算值 sortTime 会随组内漫画被阅读而变，
    // 所以「长按把分组拖到某个位置」必须落成一个显式、可持久化的排序键：
    // 由 MainActivity 按落点算出（上一名的排序时间 - 1s），getSortTime() 优先返回它。
    private long manualSortTime;

    public ComicGroup(String name, String shelfId) {
        this.id = "group_" + UUID.randomUUID().toString();
        this.name = name;
        this.shelfId = shelfId;
        this.comicIds = new ArrayList<>();
        this.createdAt = System.currentTimeMillis();
    }

    // 用于从存储中加载的构造函数
    public ComicGroup(String id, String name, String shelfId, List<String> comicIds, long createdAt) {
        this(id, name, shelfId, comicIds, createdAt, false);
    }

    // 用于从存储中加载的构造函数（含收藏状态）
    public ComicGroup(String id, String name, String shelfId, List<String> comicIds, long createdAt,
                      boolean favorite) {
        this.id = id;
        this.name = name;
        this.shelfId = shelfId;
        this.comicIds = comicIds != null ? comicIds : new ArrayList<>();
        this.createdAt = createdAt;
        this.favorite = favorite;
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getShelfId() {
        return shelfId;
    }

    public void setShelfId(String shelfId) {
        this.shelfId = shelfId;
    }

    public List<String> getComicIds() {
        return comicIds;
    }

    public void addComicId(String comicId) {
        if (comicId != null && !comicIds.contains(comicId)) {
            comicIds.add(comicId);
        }
    }

    public void removeComicId(String comicId) {
        comicIds.remove(comicId);
    }

    public boolean containsComic(String comicId) {
        return comicIds.contains(comicId);
    }

    public int getComicCount() {
        return comicIds.size();
    }

    public void clearComics() {
        comicIds.clear();
    }

    public long getCreatedAt() {
        return createdAt;
    }

    // 是否收藏（与 Comic.isFavorite 语义一致，排序时收藏项优先）
    public boolean isFavorite() {
        return favorite;
    }

    public void setFavorite(boolean favorite) {
        this.favorite = favorite;
    }

    // 分组封面缩略图列表（最多 4 张，按 comicIds 顺序）
    public List<String> getCoverPaths() {
        if (coverPaths == null) coverPaths = new ArrayList<>();
        return coverPaths;
    }

    public void setCoverPaths(List<String> paths) {
        if (coverPaths == null) coverPaths = new ArrayList<>();
        coverPaths.clear();
        if (paths != null) coverPaths.addAll(paths);
    }

    /**
     * 排序键：被手动拖放摆过位的分组用 {@link #manualSortTime}，否则取
     * 「组内成员最后阅读时间的最大值」，并<b>至少不早于建组时间</b>。
     *
     * <p>★兜底 {@code createdAt} 的两个作用：① 空分组 / 组内漫画都没读过（{@code sortTime == 0}）
     * 不会掉到最末；② 新建分组天然排在最前 —— 建组时组内漫画的阅读时间≈建组时刻，与 createdAt
     * 取大即可，<b>不必再往 manualSortTime 里写一个 now</b>（那样会把分组永久钉在建组那一刻，
     * 之后组内漫画读了整组名次也不动 —— 这正是「读了分组里的漫画，书架上的分组不提前」的根因）。</p>
     *
     * <p>★「读了组内漫画，整个分组要跟着前移」由两处配合达成：本方法让<b>未被手动摆位</b>的分组
     * 直接跟随组内阅读时间；已经被建组/拖动写过 manualSortTime 的分组，则由
     * {@code ComicStorage.clearGroupManualSortTime()} 在组内漫画被阅读时把该值清掉，
     * 于是排序键回落到「组内最新阅读时间」（与电子书侧 {@code EbookGroup#getSortTime()} 同一套规则）。</p>
     */
    public long getSortTime() {
        return manualSortTime != 0 ? manualSortTime : Math.max(sortTime, createdAt);
    }

    // 手动摆位的排序时间（0 = 未手动摆放）
    public long getManualSortTime() {
        return manualSortTime;
    }

    public void setManualSortTime(long manualSortTime) {
        this.manualSortTime = manualSortTime;
    }

    // 排序键：组内成员的总页数之和（0 = 尚未折算）
    public int getSortPageCount() {
        return sortPageCount;
    }

    // 折算结果是否已就绪（未就绪时排序回退到组内漫画数）
    public boolean isStatsReady() {
        return statsReady;
    }

    // 写回后台折算好的排序键（只能在主线程、且在通知适配器之前调用）
    public void setSortStats(long lastReadTime, int totalPages) {
        this.sortTime = lastReadTime;
        this.sortPageCount = totalPages;
        this.statsReady = true;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ComicGroup group = (ComicGroup) o;
        return id.equals(group.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
