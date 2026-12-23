package com.comicreader.models.ebook;

import org.json.JSONObject;

/**
 * 电子书书架（独立于漫画书架）。仅记录 id 与名称，书籍通过 TxtBook.shelfId 关联。
 */
public class EbookShelf {

    private String id;
    private String name;
    private boolean favorite;

    public EbookShelf() {
    }

    public EbookShelf(String name) {
        this.id = "s_" + System.currentTimeMillis() + "_" + (int) (Math.random() * 1000);
        this.name = name;
        this.favorite = false;
    }

    public EbookShelf(String id, String name) {
        this.id = id;
        this.name = name;
        this.favorite = false;
    }

    public EbookShelf(String id, String name, boolean favorite) {
        this.id = id;
        this.name = name;
        this.favorite = favorite;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id == null ? "" : id);
            o.put("name", name == null ? "" : name);
            o.put("favorite", favorite);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static EbookShelf fromJson(JSONObject o) {
        if (o == null) return null;
        return new EbookShelf(o.optString("id", ""), o.optString("name", ""), o.optBoolean("favorite", false));
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public boolean isFavorite() {
        return favorite;
    }

    public void setFavorite(boolean favorite) {
        this.favorite = favorite;
    }
}
