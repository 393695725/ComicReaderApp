package com.comicreader.models.ebook;

import org.json.JSONObject;

import java.io.File;

/**
 * 电子书（TXT）模型。独立存储，不依赖漫画 Comic 类。
 */
public class TxtBook {

    /**
     * 书在磁盘上的绝对路径 —— <b>与漫画同口径：就是用户的原文件</b>（如
     * {@code /storage/emulated/0/.../xx.txt}），<b>不存在「复制一份到应用私有目录」的形态</b>。
     * <p>它就是身份：分组 / 书架 / 阅读进度 / 「已添加」判定全按这个路径，
     * 见 {@code FileUtils#pathKey(File)}（漫画侧同源）。</p>
     */
    private String path;
    private String title;
    private String author;
    private long size;
    private String encoding;
    private long addedTime;
    private long lastOpenTime;
    private long lastCharOffset; // 续读字符偏移
    private long totalChars;
    private int chapterCount;
    private String shelfId; // 所属书架 id，空串/"" 表示未分类
    private String ext;     // 文件后缀（不含点），如 txt，用于封面底部标注
    private boolean favorite; // 是否收藏（与漫画 Comic.isFavorite 同一套语义：收藏项恒排在最前）

    public TxtBook() {
    }

    public TxtBook(String path) {
        this.path = path;
        File f = new File(path);
        String name = f.getName();
        this.title = stripExt(name);
        this.ext = stripExtOnly(name);
        this.size = f.exists() ? f.length() : 0;
        long now = System.currentTimeMillis();
        this.addedTime = now;
        this.lastOpenTime = now;
    }

    private static String stripExt(String n) {
        if (n == null) return "";
        return n.replaceAll("(?i)\\.[^.]+$", "");
    }

    private static String stripExtOnly(String n) {
        if (n == null) return "";
        int i = n.lastIndexOf('.');
        if (i < 0 || i >= n.length() - 1) return "";
        return n.substring(i + 1);
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("path", path == null ? "" : path);
            o.put("title", title == null ? "" : title);
            o.put("author", author == null ? "" : author);
            o.put("size", size);
            o.put("encoding", encoding == null ? "" : encoding);
            o.put("addedTime", addedTime);
            o.put("lastOpenTime", lastOpenTime);
            o.put("lastCharOffset", lastCharOffset);
            o.put("totalChars", totalChars);
            o.put("chapterCount", chapterCount);
            o.put("shelfId", shelfId == null ? "" : shelfId);
            o.put("ext", ext == null ? "" : ext);
            o.put("favorite", favorite);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static TxtBook fromJson(JSONObject o) {
        if (o == null) return null;
        TxtBook b = new TxtBook();
        b.path = o.optString("path", "");
        if (b.path.isEmpty()) return null;
        b.title = o.optString("title", "");
        if (b.title.isEmpty()) b.title = stripExt(new File(b.path).getName());
        b.author = o.optString("author", "");
        b.size = o.optLong("size", 0);
        b.encoding = o.optString("encoding", "");
        b.addedTime = o.optLong("addedTime", 0);
        b.lastOpenTime = o.optLong("lastOpenTime", 0);
        b.lastCharOffset = o.optLong("lastCharOffset", 0);
        b.totalChars = o.optLong("totalChars", 0);
        b.chapterCount = o.optInt("chapterCount", 0);
        b.shelfId = o.optString("shelfId", "");
        b.ext = o.optString("ext", "");
        b.favorite = o.optBoolean("favorite", false);
        return b;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getAuthor() {
        return author;
    }

    public void setAuthor(String author) {
        this.author = author;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }

    public String getEncoding() {
        return encoding;
    }

    public void setEncoding(String encoding) {
        this.encoding = encoding;
    }

    public long getAddedTime() {
        return addedTime;
    }

    public void setAddedTime(long addedTime) {
        this.addedTime = addedTime;
    }

    public long getLastOpenTime() {
        return lastOpenTime;
    }

    public void setLastOpenTime(long lastOpenTime) {
        this.lastOpenTime = lastOpenTime;
    }

    public long getLastCharOffset() {
        return lastCharOffset;
    }

    public void setLastCharOffset(long lastCharOffset) {
        this.lastCharOffset = lastCharOffset;
    }

    public long getTotalChars() {
        return totalChars;
    }

    public void setTotalChars(long totalChars) {
        this.totalChars = totalChars;
    }

    public int getChapterCount() {
        return chapterCount;
    }

    public void setChapterCount(int chapterCount) {
        this.chapterCount = chapterCount;
    }

    public String getShelfId() {
        return shelfId == null ? "" : shelfId;
    }

    public void setShelfId(String shelfId) {
        this.shelfId = shelfId == null ? "" : shelfId;
    }

    public String getExt() {
        return ext == null ? "" : ext;
    }

    public void setExt(String ext) {
        this.ext = ext == null ? "" : ext;
    }

    public boolean isFavorite() {
        return favorite;
    }

    public void setFavorite(boolean favorite) {
        this.favorite = favorite;
    }
}
