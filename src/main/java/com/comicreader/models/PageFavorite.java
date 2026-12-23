package com.comicreader.models;

import org.json.JSONObject;

/**
 * 漫画单页收藏：按「漫画路径 + 页码」唯一标识一页。
 * pageIndex 为 0-based（与 ReaderActivity.currentPageIndex 一致），展示时 +1 给用户看。
 */
public class PageFavorite {
    public String pagePath;     // 漫画文件绝对路径（唯一标识一本漫画）
    public int pageIndex;       // 0-based 页码
    public String comicName;    // 漫画显示名（标题/文件名），用于收藏列表跨漫画区分
    public String shelfName;    // 收藏时所在书架名（首页/全部漫画时为「首页」），用于收藏列表第一行展示
    public long favoriteTime;   // 收藏时间戳（毫秒）

    public PageFavorite() {
    }

    public PageFavorite(String pagePath, int pageIndex, String comicName, String shelfName, long favoriteTime) {
        this.pagePath = pagePath;
        this.pageIndex = pageIndex;
        this.comicName = comicName;
        this.shelfName = shelfName;
        this.favoriteTime = favoriteTime;
    }

    /** 唯一键：用于判断是否同一页收藏。 */
    public String key() {
        return pagePath + ":" + pageIndex;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("path", pagePath == null ? "" : pagePath);
            o.put("page", pageIndex);
            o.put("name", comicName == null ? "" : comicName);
            o.put("shelf", shelfName == null ? "" : shelfName);
            o.put("time", favoriteTime);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static PageFavorite fromJson(JSONObject o) {
        if (o == null) return null;
        PageFavorite f = new PageFavorite();
        f.pagePath = o.optString("path", "");
        f.pageIndex = o.optInt("page", 0);
        f.comicName = o.optString("name", "");
        f.shelfName = o.optString("shelf", "");
        f.favoriteTime = o.optLong("time", 0);
        return f;
    }
}
