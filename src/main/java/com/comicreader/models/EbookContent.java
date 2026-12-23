package com.comicreader.models;

import java.util.ArrayList;
import java.util.List;

/**
 * 电子书内容数据模型，包含章节列表及其HTML内容
 */
public class EbookContent {
    private String title;
    private String author;
    private String coverPath; // 提取的封面图片缓存路径
    private final List<Chapter> chapters = new ArrayList<>();
    private int lastReadChapter = 0;

    public static class Chapter {
        private final String title;
        private final String htmlContent;

        public Chapter(String title, String htmlContent) {
            this.title = title != null ? title : "";
            this.htmlContent = htmlContent != null ? htmlContent : "";
        }

        public String getTitle() { return title; }
        public String getHtmlContent() { return htmlContent; }
    }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getAuthor() { return author; }
    public void setAuthor(String author) { this.author = author; }

    public String getCoverPath() { return coverPath; }
    public void setCoverPath(String coverPath) { this.coverPath = coverPath; }

    public List<Chapter> getChapters() { return chapters; }
    public void addChapter(Chapter chapter) { chapters.add(chapter); }

    public int getChapterCount() { return chapters.size(); }

    public Chapter getChapter(int index) {
        if (index >= 0 && index < chapters.size()) {
            return chapters.get(index);
        }
        return null;
    }

    public int getLastReadChapter() { return lastReadChapter; }
    public void setLastReadChapter(int chapter) { this.lastReadChapter = Math.max(0, Math.min(chapter, chapters.size() - 1)); }

    public String getChapterTitle(int index) {
        Chapter ch = getChapter(index);
        return ch != null ? ch.getTitle() : "";
    }

    public boolean isEmpty() { return chapters.isEmpty(); }
}
