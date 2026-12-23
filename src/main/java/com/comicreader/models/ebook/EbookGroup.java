package com.comicreader.models.ebook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 电子书分组：把多本电子书合并成书架上的一个「分组」条目（与漫画分组 ComicGroup 对等的结构）。
 *
 * <p>层级关系（分组只有一层，分组内不允许再建分组）：</p>
 * <pre>
 *   电子书书架(EbookShelf) / 未分类  ->  分组(EbookGroup)  ->  单本电子书(TxtBook)
 * </pre>
 *
 * <p>归属方式与 {@link TxtBook#getShelfId()} 一致：{@code shelfId} 为空串表示「未分类」，
 * 否则挂在对应书架下。电子书没有 id 字段，本模型用<b>文件绝对路径</b>（{@code TxtBook.getPath()}）
 * 作为组内成员的身份，与 {@code TxtLibraryManager} 的全套按 path 存取保持一致。</p>
 */
public class EbookGroup {

    /** 分组 id 前缀（同时是拖动稳定键的前缀，见 EbookBookAdapter.KEY_PREFIX_GROUP）。 */
    public static final String ID_PREFIX = "eg_";

    private String id;                 // 唯一标识符
    private String name;               // 分组名称（显示在书架上，也显示在分组浮层顶部）
    private String shelfId;            // 所属书架 id，空串表示未分类
    private List<String> bookPaths;    // 分组内的电子书路径列表
    private long createdAt;            // 创建时间
    // 是否收藏：分组在书架上被当成一个「书籍对象」参与排序，收藏的分组与收藏状态一起排在最前。
    private boolean favorite;
    // 手动摆位用的排序时间（持久化；0 = 没有被手动拖动过）。
    // 分组自己没有「最后打开时间」，折算值 sortTime 会随组内书被打开而变，
    // 所以「长按把分组拖到某个位置」必须落成一个显式、可持久化的排序键：
    // 由宿主按落点算出，getSortTime() 优先返回它。
    private long manualSortTime;

    // ===== 以下均为运行时派生数据，不持久化 =====
    // 分组卡片上 2×2 拼贴用的书名（最多 4 个，取组内最前面 4 本）。
    // 电子书没有封面图，卡片上的「小书」是按书名配色动态绘制的，所以这里只需要书名。
    private transient List<String> coverTitles = new ArrayList<>();
    // 排序派生键：sortTime = 组内成员最后打开时间的最大值；sortSize = 组内成员文件大小之和。
    // statsReady 表示折算结果是否已就绪：未就绪时排序回退到「组内书籍数」，
    // 避免拿 0 参与比较把分组顶到最前或最后。
    private transient long sortTime;
    private transient long sortSize;
    private transient boolean statsReady;

    public EbookGroup(String name, String shelfId) {
        this.id = ID_PREFIX + UUID.randomUUID().toString();
        this.name = name;
        this.shelfId = (shelfId == null) ? "" : shelfId;
        this.bookPaths = new ArrayList<>();
        this.createdAt = System.currentTimeMillis();
    }

    public EbookGroup(String id, String name, String shelfId, List<String> bookPaths,
                      long createdAt, boolean favorite) {
        this.id = id;
        this.name = name;
        this.shelfId = (shelfId == null) ? "" : shelfId;
        this.bookPaths = (bookPaths != null) ? bookPaths : new ArrayList<String>();
        this.createdAt = createdAt;
        this.favorite = favorite;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id == null ? "" : id);
            o.put("name", name == null ? "" : name);
            o.put("shelfId", shelfId == null ? "" : shelfId);
            JSONArray arr = new JSONArray();
            if (bookPaths != null) {
                for (String p : bookPaths) {
                    if (p != null && !p.isEmpty()) arr.put(p);
                }
            }
            o.put("bookPaths", arr);
            o.put("createdAt", createdAt);
            o.put("favorite", favorite);
            o.put("manualSortTime", manualSortTime);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static EbookGroup fromJson(JSONObject o) {
        if (o == null) return null;
        String id = o.optString("id", "");
        if (id.isEmpty()) return null;
        List<String> paths = new ArrayList<>();
        JSONArray arr = o.optJSONArray("bookPaths");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                String p = arr.optString(i, "");
                if (!p.isEmpty()) paths.add(p);
            }
        }
        EbookGroup g = new EbookGroup(id, o.optString("name", ""), o.optString("shelfId", ""),
                paths, o.optLong("createdAt", 0L), o.optBoolean("favorite", false));
        // 加字段一律用 optXxx(名, 默认值) 读，兼容没有该字段的旧 JSON
        g.setManualSortTime(o.optLong("manualSortTime", 0L));
        return g;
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
        return shelfId == null ? "" : shelfId;
    }

    public void setShelfId(String shelfId) {
        this.shelfId = (shelfId == null) ? "" : shelfId;
    }

    public List<String> getBookPaths() {
        if (bookPaths == null) bookPaths = new ArrayList<>();
        return bookPaths;
    }

    public void setBookPaths(List<String> paths) {
        if (bookPaths == null) bookPaths = new ArrayList<>();
        bookPaths.clear();
        if (paths != null) bookPaths.addAll(paths);
    }

    public void addBookPath(String path) {
        if (path == null || path.isEmpty()) return;
        if (bookPaths == null) bookPaths = new ArrayList<>();
        if (!bookPaths.contains(path)) bookPaths.add(path);
    }

    public void removeBookPath(String path) {
        if (bookPaths != null) bookPaths.remove(path);
    }

    public boolean containsBook(String path) {
        return bookPaths != null && path != null && bookPaths.contains(path);
    }

    public int getBookCount() {
        return bookPaths == null ? 0 : bookPaths.size();
    }

    public void clearBooks() {
        if (bookPaths != null) bookPaths.clear();
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public boolean isFavorite() {
        return favorite;
    }

    public void setFavorite(boolean favorite) {
        this.favorite = favorite;
    }

    /** 拼贴用的书名列表（最多 4 个，运行时派生、不持久化）。 */
    public List<String> getCoverTitles() {
        if (coverTitles == null) coverTitles = new ArrayList<>();
        return coverTitles;
    }

    public void setCoverTitles(List<String> titles) {
        if (coverTitles == null) coverTitles = new ArrayList<>();
        coverTitles.clear();
        if (titles != null) coverTitles.addAll(titles);
    }

    /**
     * 排序键：被手动拖放摆过位的分组用 {@link #manualSortTime}，否则取
     * 「组内成员最后打开时间的最大值」，并<b>至少不早于建组时间</b>。
     *
     * <p>★兜底 {@code createdAt} 的两个作用：① 空分组（{@code sortTime == 0}）不会掉到最末；
     * ② 新建分组天然排在最前 —— 建组时组内书的时间≈建组时刻，与 createdAt 取大即可，
     * 不必再往 manualSortTime 里写一个 now（那样会把分组永久钉在建组那一刻）。</p>
     *
     * <p>★「读了组内书，整个分组要跟着前移」由两处配合达成：本方法让未被手动摆位的分组
     * 直接跟随组内阅读时间；已经被建组/拖动写过 manualSortTime 的分组，则由
     * {@code TxtLibraryManager.touchGroupForBook()} 在组内书被打开阅读时把该值清掉，
     * 于是排序键回落到组内最新阅读时间。</p>
     */
    public long getSortTime() {
        return manualSortTime != 0 ? manualSortTime : Math.max(sortTime, createdAt);
    }

    public long getManualSortTime() {
        return manualSortTime;
    }

    public void setManualSortTime(long manualSortTime) {
        this.manualSortTime = manualSortTime;
    }

    /** 排序键：组内成员文件大小之和（未折算时为 0）。 */
    public long getSortSize() {
        return sortSize;
    }

    public boolean isStatsReady() {
        return statsReady;
    }

    /** 写回折算好的排序键（只能在主线程、且在通知适配器之前调用）。 */
    public void setSortStats(long lastOpenTime, long totalSize) {
        this.sortTime = lastOpenTime;
        this.sortSize = totalSize;
        this.statsReady = true;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        EbookGroup group = (EbookGroup) o;
        return id != null && id.equals(group.id);
    }

    @Override
    public int hashCode() {
        return id == null ? 0 : id.hashCode();
    }
}
