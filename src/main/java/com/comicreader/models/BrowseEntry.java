package com.comicreader.models;

import java.util.ArrayList;
import java.util.List;

/**
 * 浏览模式（不导入书库、直接读磁盘目录）下的一个列表条目。
 *
 * <p>与 {@link Comic} / {@link ComicGroup} 完全无关：浏览模式<b>只读</b>磁盘，条目是目录扫描的
 * 临时产物，不落库、不需要 id，也不会写 {@code comic_paths} / {@code book_shelves} /
 * {@code comic_groups} 任何一份数据。所以这里刻意不复用 {@code Comic}（它带着收藏、阅读进度、
 * 书架归属这些书库概念，浏览态一律不显示也不写入）。</p>
 *
 * <p>三种类型：</p>
 * <ul>
 *   <li>{@link #TYPE_FOLDER} —— 文件夹卡（2×2 封面拼贴）。当前目录的某个子目录满足
 *       「有子目录 / 有 PDF / 图片与其它文件混合」任一条时，就是这个类型；</li>
 *   <li>{@link #TYPE_COMIC} —— 漫画卡。来源：① 子目录里「只有图片」→ 整目录算一本图片漫画；
 *       ② 当前目录直接的 PDF 文件（{@link #isPdf()} = true，封面用 PDF 图标）；
 *       ③ 当前目录直接的 .zip / .cbz 压缩包（{@link #isZip()} = true，点开自动解压阅读，
 *       封面先显示压缩包图标，再由后台异步补包内首图）；</li>
 *   <li>{@link #TYPE_CURRENT_DIR_COMIC} —— 「本目录漫画（N 张）」。当前目录<b>直接</b>含图片时
 *       由扫描器插到列表最前，点它读的就是当前目录本身。</li>
 * </ul>
 */
public class BrowseEntry {

    /** 文件夹卡 */
    public static final int TYPE_FOLDER = 0;
    /** 漫画卡（图片目录 / 当前目录下的 PDF 文件） */
    public static final int TYPE_COMIC = 1;
    /** 「本目录漫画（N 张）」：读的是当前目录本身，恒排在列表最前 */
    public static final int TYPE_CURRENT_DIR_COMIC = 2;

    /** 显示名（文件夹名 / 目录名 / PDF / zip 文件名；本目录漫画固定为「本目录漫画」） */
    private String name = "";
    /** 绝对路径（统一正斜杠，见 {@link com.comicreader.utils.FileUtils#pathKey(String)}） */
    private String path = "";
    private int type = TYPE_COMIC;
    /** 仅 PDF 文件条目为 true（封面用文件浏览器同款 PDF 图标，不做首页缩略图） */
    private boolean pdf = false;
    /** EPUB 文件条目（封面用 ic_epub，点击走电子书阅读器） */
    private boolean epub = false;
    /** MOBI / AZW3 / AZW 文件条目（封面用 ic_mobi，点击走电子书阅读器） */
    private boolean mobi = false;
    /** TXT 文件条目：仅电子书浏览模式出现，封面用 ic_file，点击走 TXT 阅读器 EbookReaderActivity */
    private boolean txt = false;
    /** ZIP / CBZ 压缩包漫画条目：来源为当前目录直接的压缩包，点开走 ReaderActivity 自动解压阅读 */
    private boolean zip = false;
    private long lastModified = 0L;
    /** 字节数：文件条目 = 文件大小；目录条目 = 直接文件大小之和 */
    private long size = 0L;
    /** 文件夹 = 直接子项数；图片漫画 / 本目录漫画 = 图片张数；PDF = 0 */
    private int itemCount = 0;
    /** 封面路径：文件夹最多 4 张（2×2 拼贴）、漫画 1 张、PDF 为空 */
    private List<String> coverPaths = new ArrayList<>();
    /**
     * 文件夹封面是否<b>已经请求过</b>（不是「正在加载」）。
     * <p>★语义刻意做成「一旦请求就不再请求」：没有封面的文件夹回调回来是空列表，
     * 若在回调里复位它，就会变成「请求 → 回调 → notifyItemChanged → 重绑 → 再请求」的死循环。</p>
     */
    private boolean coversRequested = false;

    public BrowseEntry() {
    }

    public BrowseEntry(String name, String path, int type) {
        this.name = (name == null) ? "" : name;
        this.path = (path == null) ? "" : path;
        this.type = type;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = (name == null) ? "" : name;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = (path == null) ? "" : path;
    }

    public int getType() {
        return type;
    }

    public void setType(int type) {
        this.type = type;
    }

    public boolean isPdf() {
        return pdf;
    }

    public void setPdf(boolean pdf) {
        this.pdf = pdf;
    }

    public boolean isEpub() {
        return epub;
    }

    public void setEpub(boolean epub) {
        this.epub = epub;
    }

    public boolean isMobi() {
        return mobi;
    }

    public void setMobi(boolean mobi) {
        this.mobi = mobi;
    }

    public boolean isTxt() {
        return txt;
    }

    public void setTxt(boolean txt) {
        this.txt = txt;
    }

    public boolean isZip() {
        return zip;
    }

    public void setZip(boolean zip) {
        this.zip = zip;
    }

    /** 是否电子书文件（EPUB / MOBI / AZW3），点击走 EbookReaderActivity */
    public boolean isEbook() {
        return epub || mobi;
    }

    public long getLastModified() {
        return lastModified;
    }

    public void setLastModified(long lastModified) {
        this.lastModified = lastModified;
    }

    public long getSize() {
        return size;
    }

    public void setSize(long size) {
        this.size = size;
    }

    public int getItemCount() {
        return itemCount;
    }

    public void setItemCount(int itemCount) {
        this.itemCount = itemCount;
    }

    public List<String> getCoverPaths() {
        return coverPaths;
    }

    public void setCoverPaths(List<String> coverPaths) {
        this.coverPaths = (coverPaths == null) ? new ArrayList<>() : coverPaths;
    }

    /** 首张封面路径；没有封面返回 null。 */
    public String getCoverPath() {
        if (coverPaths == null || coverPaths.isEmpty()) return null;
        String p = coverPaths.get(0);
        return (p == null || p.isEmpty()) ? null : p;
    }

    public boolean isCoversRequested() {
        return coversRequested;
    }

    public void setCoversRequested(boolean coversRequested) {
        this.coversRequested = coversRequested;
    }

    /** 是否文件夹卡 */
    public boolean isFolder() {
        return type == TYPE_FOLDER;
    }

    /** 是否可阅读条目（图片目录 / 本目录漫画 / PDF / ZIP / 电子书） */
    public boolean isReadableComic() {
        return type == TYPE_COMIC || type == TYPE_CURRENT_DIR_COMIC;
    }
}
