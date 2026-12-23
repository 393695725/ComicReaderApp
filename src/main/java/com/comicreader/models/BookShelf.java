package com.comicreader.models;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class BookShelf {
    private String id;          // 唯一标识符
    private String name;        // 书架名称
    private List<String> comicIds; // 包含的漫画ID列表
    private boolean isFavorite; // 是否收藏
    private long createdAt;     // 创建时间
    private long lastAccessTime; // 最后访问时间
    private String sourceDir;    // 来源目录（勾选“同时创建书架”添加时记录，用于删除书架时联动清除目录“已添加”标记）；null 表示非目录整体添加

    public BookShelf(String name) {
        this.id = UUID.randomUUID().toString();
        this.name = name;
        this.comicIds = new ArrayList<>();
        this.isFavorite = false;
        this.createdAt = System.currentTimeMillis();
        this.lastAccessTime = System.currentTimeMillis();
    }

    // 用于从存储中加载的构造函数
    public BookShelf(String id, String name, List<String> comicIds, boolean isFavorite, long createdAt, long lastAccessTime, String sourceDir) {
        this.id = id;
        this.name = name;
        this.comicIds = comicIds != null ? comicIds : new ArrayList<>();
        this.isFavorite = isFavorite;
        this.createdAt = createdAt;
        this.lastAccessTime = lastAccessTime;
        this.sourceDir = sourceDir != null ? sourceDir.replace("\\", "/") : null;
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

    public List<String> getComicIds() {
        return comicIds;
    }

    public void addComicId(String comicId) {
        if (!comicIds.contains(comicId)) {
            comicIds.add(comicId);
            updateLastAccessTime();
        }
    }

    public void removeComicId(String comicId) {
        comicIds.remove(comicId);
        updateLastAccessTime();
    }

    public boolean containsComic(String comicId) {
        return comicIds.contains(comicId);
    }

    public int getComicCount() {
        return comicIds.size();
    }

    public boolean isFavorite() {
        return isFavorite;
    }

    public void setFavorite(boolean favorite) {
        isFavorite = favorite;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getLastAccessTime() {
        return lastAccessTime;
    }

    public void updateLastAccessTime() {
        this.lastAccessTime = System.currentTimeMillis();
    }

    public String getSourceDir() {
        return sourceDir;
    }

    public void setSourceDir(String sourceDir) {
        this.sourceDir = sourceDir != null ? sourceDir.replace("\\", "/") : null;
    }

    public void clearComics() {
        comicIds.clear();
        updateLastAccessTime();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        BookShelf bookShelf = (BookShelf) o;
        return id.equals(bookShelf.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}