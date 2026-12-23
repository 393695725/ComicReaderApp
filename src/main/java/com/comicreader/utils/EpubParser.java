package com.comicreader.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.comicreader.models.EbookContent;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import android.util.Log;

/**
 * EPUB 文件解析器。
 * EPUB 本质上是一个 ZIP 包，包含 XHTML 内容和元数据。
 * 直接解析 ZIP 结构，无需外部库。
 */
public class EpubParser {

    private static final String TAG = "EpubParser";

    /**
     * 解析 EPUB 文件，提取所有章节内容
     */
    public static EbookContent parse(Context context, String filePath) throws Exception {
        EbookContent content = new EbookContent();
        File epubFile = new File(filePath);
        if (!epubFile.exists()) throw new Exception("EPUB文件不存在");

        // 为当前 EPUB 创建图片缓存目录，避免 base64 内联导致 OOM
        String epubHash = String.valueOf(Math.abs(epubFile.getAbsolutePath().hashCode()));
        File imageCacheDir = new File(context.getCacheDir(), "epub_images_" + epubHash);
        if (!imageCacheDir.exists()) {
            imageCacheDir.mkdirs();
        }

        try (ZipFile zip = new ZipFile(epubFile)) {
            // 1. 读取 container.xml 找到 OPF 文件路径
            String opfPath = findOpfPath(zip);
            if (opfPath == null) throw new Exception("无法找到 content.opf");

            // OPF 所在目录用于解析相对路径
            String opfDir = new File(opfPath).getParent();
            if (opfDir == null) opfDir = "";

            // 2. 解析 OPF 获取元数据和 spine
            String opfContent = readZipEntry(zip, opfPath);
            OpfData opfData = parseOpf(opfContent);

            content.setTitle(opfData.title);
            content.setAuthor(opfData.author);

            // 3. 提取封面图片
            if (opfData.coverId != null) {
                String coverHref = opfData.manifest.get(opfData.coverId);
                if (coverHref != null) {
                    String coverPath = resolvePath(opfDir, coverHref);
                    String cachedCover = extractCoverImage(context, zip, coverPath, epubFile);
                    if (cachedCover != null) {
                        content.setCoverPath(cachedCover);
                    }
                }
            }

            // 如果通过 coverId 没找到，尝试查找 meta name="cover"
            if (content.getCoverPath() == null && opfData.coverHref != null) {
                String coverPath = resolvePath(opfDir, opfData.coverHref);
                String cachedCover = extractCoverImage(context, zip, coverPath, epubFile);
                if (cachedCover != null) {
                    content.setCoverPath(cachedCover);
                }
            }

            // 4. 按 spine 顺序读取每个章节的 HTML 内容
            for (String idref : opfData.spine) {
                String href = opfData.manifest.get(idref);
                if (href == null) continue;

                String chapterPath = resolvePath(opfDir, href);
                String htmlContent = readZipEntry(zip, chapterPath);
                if (htmlContent == null) continue;

                // 章节标题：尝试从 spine 对应项的 toc 标题获取，或用文件名
                String chapterTitle = opfData.spineTitles.get(idref);
                if (chapterTitle == null || chapterTitle.isEmpty()) {
                    chapterTitle = new File(href).getName();
                }

                // 将图片等资源提取到缓存目录，使用 file:// 路径替代 base64 内联
                String chapterDir = new File(href).getParent();
                if (chapterDir == null) chapterDir = "";
                String originalHtml = htmlContent;
                htmlContent = embedResources(zip, htmlContent, resolvePath(opfDir, chapterDir), opfDir, imageCacheDir);

                // 调试：打印前3章和前2章的HTML片段（不超过300字符）
                int chapterIndex = content.getChapterCount();
                if (chapterIndex < 3) {
                    String preview = originalHtml.length() > 300
                            ? originalHtml.substring(0, 300) : originalHtml;
                    Log.i(TAG, "EpubParser: 章节[" + chapterIndex + "] " + chapterTitle
                            + " htmlLen=" + originalHtml.length()
                            + " preview=" + preview.replace("\n", "\\n"));
                }

                content.addChapter(new EbookContent.Chapter(chapterTitle, htmlContent));
            }
        }

        return content;
    }

    /**
     * 在 container.xml 中找到 rootfile 的 full-path
     */
    private static String findOpfPath(ZipFile zip) throws Exception {
        ZipEntry containerEntry = zip.getEntry("META-INF/container.xml");
        if (containerEntry == null) return null;

        String xml = readZipEntry(zip, "META-INF/container.xml");
        if (xml == null) return null;

        // 简单 XML 解析：找 rootfile full-path="..."
        String tag = "full-path=\"";
        int idx = xml.indexOf(tag);
        if (idx < 0) return null;
        idx += tag.length();
        int end = xml.indexOf('"', idx);
        if (end < 0) return null;
        return xml.substring(idx, end);
    }

    /**
     * 解析 OPF 文件提取元数据和清单
     */
    private static OpfData parseOpf(String xml) {
        OpfData data = new OpfData();

        // 提取 title
        data.title = extractXmlText(xml, "dc:title");
        if (data.title == null) data.title = extractXmlText(xml, "title");

        // 提取 author
        data.author = extractXmlText(xml, "dc:creator");
        if (data.author == null) data.author = extractXmlText(xml, "creator");

        // 解析 manifest: <item id="x" href="y" media-type="z"/>
        int manifestStart = xml.indexOf("<manifest>");
        int manifestEnd = xml.indexOf("</manifest>");
        if (manifestStart >= 0 && manifestEnd > manifestStart) {
            String manifestStr = xml.substring(manifestStart, manifestEnd);
            parseItems(manifestStr, data.manifest);
        }

        // 查找 cover 的 id
        // 方式1: <meta name="cover" content="xxx"/>
        String metaCover = extractMetaContent(xml, "cover");
        if (metaCover != null) data.coverId = metaCover;

        // 方式2: 在 manifest 中找 id 或 properties 含 cover 的项
        if (data.coverId == null) {
            data.coverId = findCoverInManifest(data.manifest);
        }

        // 查找 cover href (item href)
        if (data.coverId != null) {
            data.coverHref = data.manifest.get(data.coverId);
        }

        // 解析 spine: <itemref idref="x"/>
        int spineStart = xml.indexOf("<spine");
        int spineEnd = xml.indexOf("</spine>");
        if (spineStart >= 0 && spineEnd > spineStart) {
            String spineStr = xml.substring(spineStart, spineEnd);
            parseSpineItems(spineStr, data.spine, data.spineTitles);
        }

        return data;
    }

    private static String extractXmlText(String xml, String tag) {
        // 找 <tag>text</tag>
        String open = "<" + tag + ">";
        String open2 = "<" + tag + " ";
        int idx = xml.indexOf(open);
        if (idx < 0) {
            idx = xml.indexOf(open2);
            if (idx >= 0) {
                idx = xml.indexOf(">", idx) + 1;
            }
        } else {
            idx += open.length();
        }

        if (idx < 0 || idx >= xml.length()) return null;

        String close = "</" + tag + ">";
        int end = xml.indexOf(close, idx);
        if (end < 0) return null;

        return xml.substring(idx, end).trim();
    }

    private static String extractMetaContent(String xml, String name) {
        // <meta name="xxx" content="yyy"/>
        String pattern = "name=\"" + name + "\"";
        int idx = xml.indexOf(pattern);
        if (idx < 0) return null;

        String contentPattern = "content=\"";
        int contentIdx = xml.indexOf(contentPattern, idx);
        if (contentIdx < 0) return null;

        contentIdx += contentPattern.length();
        int end = xml.indexOf('"', contentIdx);
        if (end < 0) return null;

        return xml.substring(contentIdx, end);
    }

    private static void parseItems(String xml, java.util.Map<String, String> manifest) {
        int idx = 0;
        while ((idx = xml.indexOf("<item", idx)) >= 0) {
            int end = xml.indexOf("/>", idx);
            if (end < 0) end = xml.indexOf(">", idx);
            if (end < 0) break;

            String itemStr = xml.substring(idx, end);
            String id = extractAttr(itemStr, "id");
            String href = extractAttr(itemStr, "href");
            if (id != null && href != null) {
                manifest.put(id, href);
            }
            idx = end + 2;
        }
    }

    private static String findCoverInManifest(java.util.Map<String, String> manifest) {
        // 找 id 包含 "cover" 的图片项
        for (java.util.Map.Entry<String, String> entry : manifest.entrySet()) {
            String id = entry.getKey().toLowerCase();
            String href = entry.getValue().toLowerCase();
            if ((id.contains("cover") || href.contains("cover"))
                    && (href.endsWith(".jpg") || href.endsWith(".jpeg")
                    || href.endsWith(".png") || href.endsWith(".gif")
                    || href.endsWith(".webp"))) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static void parseSpineItems(String xml, java.util.List<String> spine,
                                         java.util.Map<String, String> titles) {
        int idx = 0;
        while ((idx = xml.indexOf("idref=\"", idx)) >= 0) {
            idx += 7;
            int end = xml.indexOf('"', idx);
            if (end < 0) break;
            spine.add(xml.substring(idx, end));
            idx = end + 1;
        }
    }

    private static String extractAttr(String element, String attr) {
        String pattern = attr + "=\"";
        int idx = element.indexOf(pattern);
        if (idx < 0) return null;
        idx += pattern.length();
        int end = element.indexOf('"', idx);
        if (end < 0) return null;
        return element.substring(idx, end);
    }

    /**
     * 读取 ZIP 中的文本内容
     */
    private static String readZipEntry(ZipFile zip, String path) {
        try {
            ZipEntry entry = zip.getEntry(path);
            if (entry == null) {
                // 大小写不敏感
                for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                    ZipEntry ze = e.nextElement();
                    if (ze.getName().equalsIgnoreCase(path)) {
                        entry = ze;
                        break;
                    }
                }
            }
            if (entry == null) return null;

            InputStream is = zip.getInputStream(entry);
            byte[] bytes = readAllBytes(is);
            is.close();

            // 尝试 UTF-8，如果失败则尝试其他编码
            String content = new String(bytes, StandardCharsets.UTF_8);
            return content;
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] readAllBytes(InputStream is) throws Exception {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        byte[] data = new byte[4096];
        int n;
        while ((n = is.read(data, 0, data.length)) != -1) {
            buffer.write(data, 0, n);
        }
        return buffer.toByteArray();
    }

    /**
     * 导出封面图片到缓存目录
     */
    private static String extractCoverImage(Context context, ZipFile zip, String coverPath, File epubFile) {
        try {
            ZipEntry entry = zip.getEntry(coverPath);
            if (entry == null) {
                // 大小写不敏感
                for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                    ZipEntry ze = e.nextElement();
                    if (ze.getName().equalsIgnoreCase(coverPath)) {
                        entry = ze;
                        break;
                    }
                }
            }
            if (entry == null) return null;

            InputStream is = zip.getInputStream(entry);
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            is.close();
            if (bitmap == null) return null;

            File cacheDir = context.getCacheDir();
            String fileName = "epub_cover_" + Math.abs(epubFile.getAbsolutePath().hashCode()) + ".jpg";
            File coverFile = new File(cacheDir, fileName);

            if (!coverFile.exists()) {
                int w = Math.min(bitmap.getWidth(), 300);
                int h = bitmap.getHeight() * w / bitmap.getWidth();
                Bitmap scaled = Bitmap.createScaledBitmap(bitmap, w, h, true);
                FileOutputStream fos = new FileOutputStream(coverFile);
                scaled.compress(Bitmap.CompressFormat.JPEG, 80, fos);
                fos.flush();
                fos.close();
                scaled.recycle();
            }
            bitmap.recycle();
            return coverFile.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 将 EPUB 内部的图片等资源提取到缓存目录，用 file:// 路径替换引用
     * 支持三种图片引用方式：
     * 1. &lt;img src="..."&gt; - HTML 图片标签
     * 2. &lt;image href="..."&gt; 或 &lt;image xlink:href="..."&gt; - SVG 图片标签
     * 3. background-image: url(...) - CSS 背景图片
     * 避免 base64 内联导致的内存溢出（OOM）
     */
    private static String embedResources(ZipFile zip, String html, String chapterDir,
                                         String opfDir, File imageCacheDir) {
        StringBuilder result = new StringBuilder(html.length() + 4096);
        boolean hasReplacement = false;

        // 先处理 <link rel="stylesheet"> 标签，将 CSS 文件提取到缓存
        int cssLinkIdx = 0;
        StringBuilder cssProcessed = new StringBuilder(html.length() + 2048);
        while (cssLinkIdx < html.length()) {
            int linkStart = html.indexOf("<link", cssLinkIdx);
            if (linkStart < 0) {
                cssProcessed.append(html, cssLinkIdx, html.length());
                break;
            }
            cssProcessed.append(html, cssLinkIdx, linkStart);
            int linkTagEnd = html.indexOf(">", linkStart);
            if (linkTagEnd < 0) {
                cssProcessed.append(html, linkStart, html.length());
                break;
            }
            String linkTag = html.substring(linkStart, linkTagEnd + 1);
            String rel = extractAttr(linkTag, "rel");
            String href = extractAttr(linkTag, "href");
            if (rel != null && rel.equalsIgnoreCase("stylesheet") && href != null
                    && !href.startsWith("http") && !href.startsWith("file:")) {
                String cssPath = resolvePath(chapterDir, href);
                String cachedPath = extractResourceToCache(zip, cssPath, opfDir, imageCacheDir);
                if (cachedPath != null) {
                    linkTag = linkTag.replace("href=\"" + href + "\"",
                            "href=\"file://" + cachedPath + "\"");
                    Log.i(TAG, "EpubParser: CSS替换成功 href=" + href + " -> file://" + cachedPath);
                    hasReplacement = true;
                } else {
                    Log.i(TAG, "EpubParser: CSS提取失败 href=" + href + " path=" + cssPath);
                }
            }
            cssProcessed.append(linkTag);
            cssLinkIdx = linkTagEnd + 1;
        }
        String processedHtml = cssProcessed.toString();

        // 再处理图片引用
        int idx = 0;
        while (idx < processedHtml.length()) {
            // 查找下一个可能的图片引用位置
            int imgStart = processedHtml.indexOf("<img", idx);
            int svgImageStart = processedHtml.indexOf("<image", idx);
            int cssUrlStart = processedHtml.indexOf("url(", idx);

            // 跳过不相关的 url() 出现位置
            while (cssUrlStart >= 0 && cssUrlStart < idx) {
                cssUrlStart = processedHtml.indexOf("url(", cssUrlStart + 4);
            }

            // 找到最近的一个
            int nextPos = processedHtml.length();
            if (imgStart >= 0 && imgStart < nextPos) nextPos = imgStart;
            if (svgImageStart >= 0 && svgImageStart < nextPos) nextPos = svgImageStart;
            if (cssUrlStart >= 0 && cssUrlStart < nextPos) nextPos = cssUrlStart;

            if (nextPos >= processedHtml.length()) {
                result.append(processedHtml, idx, processedHtml.length());
                break;
            }

            // 复制到匹配位置之前的文本
            result.append(processedHtml, idx, nextPos);
            idx = nextPos;

            if (nextPos == imgStart) {
                // 处理 <img src="...">
                int tagEnd = processedHtml.indexOf(">", imgStart);
                if (tagEnd < 0) {
                    result.append(processedHtml, imgStart, processedHtml.length());
                    break;
                }
                String imgTag = processedHtml.substring(imgStart, tagEnd + 1);
                String src = extractAttr(imgTag, "src");
                if (src != null && !src.startsWith("http") && !src.startsWith("data:") && !src.startsWith("file:")) {
                    String resourcePath = resolvePath(chapterDir, src);
                    String cachedPath = extractResourceToCache(zip, resourcePath, opfDir, imageCacheDir);
                    if (cachedPath != null) {
                        imgTag = imgTag.replace("src=\"" + src + "\"",
                                "src=\"file://" + cachedPath + "\"");
                        Log.i(TAG, "EpubParser: img替换成功 src=" + src + " -> file://" + cachedPath);
                        hasReplacement = true;
                    } else {
                        Log.i(TAG, "EpubParser: img提取失败 src=" + src + " path=" + resourcePath);
                    }
                }
                result.append(imgTag);
                idx = tagEnd + 1;

            } else if (nextPos == svgImageStart) {
                // 处理 SVG <image href="..." xlink:href="...">
                int tagEnd = processedHtml.indexOf(">", svgImageStart);
                // SVG image 可能是自闭合 <image ... /> 或 <image ...></image>
                int selfClose = processedHtml.indexOf("/>", svgImageStart);
                if (selfClose >= 0 && (tagEnd < 0 || selfClose < tagEnd)) {
                    tagEnd = selfClose + 1; // 包含 />
                }
                if (tagEnd < 0) {
                    result.append(processedHtml, svgImageStart, processedHtml.length());
                    break;
                }
                String imageTag = processedHtml.substring(svgImageStart, tagEnd + 1);
                // 尝试 href 属性
                String href = extractAttr(imageTag, "href");
                if (href == null) {
                    href = extractAttr(imageTag, "xlink:href");
                }
                if (href != null && !href.startsWith("http") && !href.startsWith("data:") && !href.startsWith("file:")) {
                    String resourcePath = resolvePath(chapterDir, href);
                    String cachedPath = extractResourceToCache(zip, resourcePath, opfDir, imageCacheDir);
                    if (cachedPath != null) {
                        if (imageTag.contains("xlink:href=\"" + href + "\"")) {
                            imageTag = imageTag.replace("xlink:href=\"" + href + "\"",
                                    "xlink:href=\"file://" + cachedPath + "\"");
                        } else {
                            imageTag = imageTag.replace("href=\"" + href + "\"",
                                    "href=\"file://" + cachedPath + "\"");
                        }
                        Log.i(TAG, "EpubParser: SVG image替换成功 href=" + href + " -> file://" + cachedPath);
                        hasReplacement = true;
                    } else {
                        Log.i(TAG, "EpubParser: SVG image提取失败 href=" + href + " path=" + resourcePath);
                    }
                }
                result.append(imageTag);
                idx = tagEnd + 1;

            } else if (nextPos == cssUrlStart) {
                // 处理 CSS url(...)
                int urlStart = cssUrlStart + 4; // 跳过 "url("
                // 跳过可能的空白和引号
                while (urlStart < processedHtml.length() && (processedHtml.charAt(urlStart) == ' ' || processedHtml.charAt(urlStart) == '\t')) {
                    urlStart++;
                }
                char quote = 0;
                if (urlStart < processedHtml.length() && (processedHtml.charAt(urlStart) == '"' || processedHtml.charAt(urlStart) == '\'')) {
                    quote = processedHtml.charAt(urlStart);
                    urlStart++;
                }
                int urlEnd = urlStart;
                if (quote != 0) {
                    urlEnd = processedHtml.indexOf(quote, urlStart);
                } else {
                    while (urlEnd < processedHtml.length() && processedHtml.charAt(urlEnd) != ')' && processedHtml.charAt(urlEnd) != ' '
                            && processedHtml.charAt(urlEnd) != '\t' && processedHtml.charAt(urlEnd) != '\n') {
                        urlEnd++;
                    }
                }
                if (urlEnd < 0 || urlEnd >= processedHtml.length()) {
                    result.append("url(");
                    idx = cssUrlStart + 4;
                    continue;
                }
                String urlPath = processedHtml.substring(urlStart, urlEnd);
                int closingParen = processedHtml.indexOf(")", urlEnd);
                if (closingParen < 0) {
                    result.append("url(");
                    idx = cssUrlStart + 4;
                    continue;
                }
                if (urlPath != null && !urlPath.startsWith("http") && !urlPath.startsWith("data:") && !urlPath.startsWith("file:")) {
                    String resourcePath = resolvePath(chapterDir, urlPath);
                    String cachedPath = extractResourceToCache(zip, resourcePath, opfDir, imageCacheDir);
                    if (cachedPath != null) {
                        result.append("url(file://" + cachedPath + ")");
                        Log.i(TAG, "EpubParser: CSS url替换成功 url=" + urlPath + " -> file://" + cachedPath);
                        hasReplacement = true;
                        idx = closingParen + 1;
                        continue;
                    } else {
                        Log.i(TAG, "EpubParser: CSS url提取失败 url=" + urlPath + " path=" + resourcePath);
                    }
                }
                // 无法处理，原样复制
                result.append(processedHtml, cssUrlStart, closingParen + 1);
                idx = closingParen + 1;
            }
        }
        if (!hasReplacement) {
            Log.i(TAG, "EpubParser: embedResources未找到任何图片引用（可能使用CSS background-image或SVG image标签，已尝试所有方式）");
        }
        return result.toString();
    }

    /**
     * 将 ZIP 中的资源文件提取到缓存目录，返回绝对路径
     * 已存在则不重复提取
     */
    private static String extractResourceToCache(ZipFile zip, String path, String opfDir, File cacheDir) {
        try {
            ZipEntry entry = zip.getEntry(path);
            if (entry == null) {
                // 尝试从 opfDir 解析
                String altPath = resolvePath(opfDir, path);
                entry = zip.getEntry(altPath);
            }
            if (entry == null) {
                // 大小写不敏感查找
                for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
                    ZipEntry ze = e.nextElement();
                    if (ze.getName().equalsIgnoreCase(path)) {
                        entry = ze;
                        break;
                    }
                }
            }
            if (entry == null) return null;

            // 用路径的 hash 作为缓存文件名，避免重复提取
            String entryHash = String.valueOf(Math.abs(path.hashCode()));
            String ext = "";
            int dotIdx = path.lastIndexOf('.');
            if (dotIdx >= 0) {
                ext = path.substring(dotIdx);
            }
            File cachedFile = new File(cacheDir, entryHash + ext);

            // 已缓存则直接返回
            if (cachedFile.exists()) {
                return cachedFile.getAbsolutePath();
            }

            // 提取到缓存文件
            InputStream is = zip.getInputStream(entry);
            FileOutputStream fos = new FileOutputStream(cachedFile);
            byte[] buffer = new byte[8192];
            int n;
            while ((n = is.read(buffer)) != -1) {
                fos.write(buffer, 0, n);
            }
            fos.flush();
            fos.close();
            is.close();

            return cachedFile.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    private static String guessMimeType(String filename) {
        String lower = filename.toLowerCase();
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        return "image/jpeg";
    }

    /**
     * 路径解析：处理 ".." 和 "." 
     */
    private static String resolvePath(String base, String relative) {
        if (relative.startsWith("/")) return relative.substring(1);
        String combined = base.isEmpty() ? relative : base + "/" + relative;
        // 处理 .. 路径
        String[] parts = combined.split("/");
        java.util.List<String> resolved = new java.util.ArrayList<>();
        for (String part : parts) {
            if (part.equals("..")) {
                if (!resolved.isEmpty()) resolved.remove(resolved.size() - 1);
            } else if (!part.equals(".") && !part.isEmpty()) {
                resolved.add(part);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < resolved.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(resolved.get(i));
        }
        return sb.toString();
    }

    // 内部数据结构
    private static class OpfData {
        String title;
        String author;
        String coverId;
        String coverHref;
        final java.util.Map<String, String> manifest = new java.util.LinkedHashMap<>();
        final java.util.List<String> spine = new java.util.ArrayList<>();
        final java.util.Map<String, String> spineTitles = new java.util.HashMap<>();
    }
}
