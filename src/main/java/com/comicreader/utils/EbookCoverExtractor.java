package com.comicreader.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 电子书封面快速提取工具。
 * 只提取封面图片，不解析正文，速度极快。
 * 支持 EPUB 和 MOBI/AZW3。
 */
public class EbookCoverExtractor {

    /**
     * 提取封面图片到 Cache 目录，返回缓存文件路径。
     * 若缓存已存在则直接返回，不重复解析。
     * 返回 null 表示无封面或提取失败。
     */
    public static String extractCover(Context context, String filePath) {
        if (filePath == null) return null;
        String lower = filePath.toLowerCase();
        if (lower.endsWith(".epub")) {
            return extractEpubCover(context, filePath);
        } else if (lower.endsWith(".mobi") || lower.endsWith(".azw")
                || lower.endsWith(".azw3") || lower.endsWith(".prc")) {
            return extractMobiCover(context, filePath);
        }
        return null;
    }

    // ─────────────────────────── EPUB ───────────────────────────

    private static String extractEpubCover(Context context, String filePath) {
        File epubFile = new File(filePath);
        if (!epubFile.exists()) return null;

        // 检查缓存
        String cacheFileName = "epub_cover_" + Math.abs(epubFile.getAbsolutePath().hashCode()) + ".jpg";
        File coverFile = new File(context.getCacheDir(), cacheFileName);
        if (coverFile.exists()) return coverFile.getAbsolutePath();

        try (ZipFile zip = new ZipFile(epubFile)) {
            // 1. 读 container.xml → opf 路径
            String opfPath = readZipText(zip, "META-INF/container.xml");
            if (opfPath == null) return null;
            String rootfilePath = extractAttr(opfPath, "full-path");
            if (rootfilePath == null) return null;

            String opfDir = parentDir(rootfilePath);

            // 2. 读 OPF 文件
            String opf = readZipText(zip, rootfilePath);
            if (opf == null) return null;

            // 3. 提取 manifest
            java.util.Map<String, String> manifest = new java.util.LinkedHashMap<>();
            int mStart = opf.indexOf("<manifest");
            int mEnd = opf.indexOf("</manifest>");
            if (mStart >= 0 && mEnd > mStart) {
                String ms = opf.substring(mStart, mEnd);
                int idx = 0;
                while ((idx = ms.indexOf("<item", idx)) >= 0) {
                    int end = ms.indexOf("/>", idx);
                    if (end < 0) end = ms.indexOf(">", idx);
                    if (end < 0) break;
                    String item = ms.substring(idx, end);
                    String id = extractAttr(item, "id");
                    String href = extractAttr(item, "href");
                    if (id != null && href != null) manifest.put(id, href);
                    idx = end + 2;
                }
            }

            // 4. 查找 cover id
            // 方式1: <meta name="cover" content="xxx"/>
            String coverId = extractMetaContent(opf, "cover");
            // 方式2: item 有 properties="cover-image"
            if (coverId == null) {
                coverId = findCoverByProperties(opf);
            }
            // 方式3: id 或 href 含 "cover" 的图片
            if (coverId == null) {
                coverId = findCoverInManifest(manifest);
            }

            if (coverId == null) return null;

            String coverHref = manifest.get(coverId);
            if (coverHref == null) return null;

            String coverZipPath = resolvePath(opfDir, coverHref);

            // 5. 提取图片 → 缓存
            ZipEntry entry = findEntry(zip, coverZipPath);
            if (entry == null) return null;

            InputStream is = zip.getInputStream(entry);
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            is.close();
            if (bitmap == null) return null;

            return saveCoverBitmap(bitmap, coverFile);
        } catch (Exception e) {
            return null;
        }
    }

    // ─────────────────────────── MOBI ───────────────────────────

    private static String extractMobiCover(Context context, String filePath) {
        File mobiFile = new File(filePath);
        if (!mobiFile.exists()) return null;

        // 检查缓存
        String cacheFileName = "mobi_cover_" + Math.abs(mobiFile.getAbsolutePath().hashCode()) + ".jpg";
        File coverFile = new File(context.getCacheDir(), cacheFileName);
        android.util.Log.d("MobiCover", "cache=" + coverFile.getAbsolutePath()
                + " exists=" + coverFile.exists());
        if (coverFile.exists() && coverFile.length() > 0) return coverFile.getAbsolutePath();
        // 如果缓存文件存在但大小为0（之前写入失败），删除重新生成
        if (coverFile.exists()) coverFile.delete();

        try (RandomAccessFile raf = new RandomAccessFile(mobiFile, "r")) {
            // PalmDB 头：共 78 bytes，记录数在偏移 76（2 bytes）
            raf.seek(76);
            int numRecords = raf.readShort() & 0xFFFF;
            if (numRecords < 2) return null;

            // 读取记录偏移表（每条 8 bytes：4 offset + 1 attr + 3 uniqueId）
            int[] offsets = new int[numRecords];
            raf.seek(78);
            for (int i = 0; i < numRecords; i++) {
                offsets[i] = raf.readInt();
                raf.skipBytes(4); // attr(1) + uniqueId(3)
            }

            // 读取 record0（PalmDoc header + MOBI header）
            int rec0Size = (numRecords > 1) ? offsets[1] - offsets[0] : (int) (raf.length() - offsets[0]);
            if (rec0Size < 20) return null;
            byte[] rec0 = new byte[rec0Size];
            raf.seek(offsets[0]);
            raf.readFully(rec0);

            // 直接使用 rec0 字节数组按偏移读取，避免 ByteBuffer position 累积混乱
            // MOBI header 字段偏移均相对于 record0 中 MOBI magic 位置
            int first4 = readInt(rec0, 0);
            int mobiFieldBase;
            if (first4 == 0x4D4F4249) {
                mobiFieldBase = 0;
            } else {
                mobiFieldBase = 16;
            }

            // MOBI header length 在绝对偏移 mobiFieldBase + 4
            int mobiLength = readInt(rec0, mobiFieldBase + 4);
            if (mobiFieldBase + 108 + 4 > rec0Size) return null;

            // firstImageIndex: MOBI 绝对偏移 108 (0x6C)
            int firstImageIndex = -1;
            if (mobiFieldBase + 108 + 4 <= rec0Size) {
                firstImageIndex = readInt(rec0, mobiFieldBase + 108);
            }

            // EXTH flags: MOBI 绝对偏移 128 (0x80)
            int exthFlags = 0;
            if (mobiLength >= 132 && mobiFieldBase + 128 + 4 <= rec0Size) {
                exthFlags = readInt(rec0, mobiFieldBase + 128);
            }

            // 从 EXTH 中读取 coverOffset（type=201）或 thumbOffset（type=202）
            int coverOffset = -1;
            if ((exthFlags & 0x40) != 0) {
                int exthPos = mobiFieldBase + mobiLength; // EXTH 紧跟在 MOBI header 后
                if (exthPos + 12 <= rec0Size) {
                    if (rec0[exthPos] == 'E' && rec0[exthPos + 1] == 'X'
                            && rec0[exthPos + 2] == 'T' && rec0[exthPos + 3] == 'H') {
                        int exthLen = readInt(rec0, exthPos + 4);
                        int exthCount = readInt(rec0, exthPos + 8);
                        int pos = exthPos + 12;
                        for (int i = 0; i < exthCount && pos + 8 <= exthPos + exthLen && pos + 8 <= rec0Size; i++) {
                            int type = readInt(rec0, pos);
                            int size = readInt(rec0, pos + 4);
                            if (size >= 8) {
                                int dataLen = size - 8;
                                if (type == 201 && dataLen == 4) {
                                    coverOffset = readInt(rec0, pos + 8);
                                } else if (type == 202 && dataLen == 4 && coverOffset < 0) {
                                    coverOffset = readInt(rec0, pos + 8);
                                }
                                pos += size;
                            } else {
                                break;
                            }
                        }
                    } else {
                        // EXTH magic not found
                    }
                }
            }

            // 确定封面图片在哪个 record
            // MOBI 规范：imageRecordIndex = firstImageIndex + coverOffset
            // firstImageIndex == 0 通常表示没有图片，但 coverOffset 存在时应以 EXTH 为准
            int imageRecordIndex = -1;
            if (coverOffset >= 0 && firstImageIndex > 0) {
                // 有 EXTH coverOffset 且 firstImageIndex 有效
                imageRecordIndex = firstImageIndex + coverOffset;
            } else if (coverOffset >= 0 && firstImageIndex == 0) {
                // firstImageIndex=0 但有 coverOffset：直接用 coverOffset+1（record 0 是 header）
                imageRecordIndex = 1 + coverOffset;
            } else if (firstImageIndex > 0 && firstImageIndex < numRecords) {
                // 没有 EXTH，直接用 firstImageIndex
                imageRecordIndex = firstImageIndex;
            }

            // 兜底：firstImageIndex=0 且没有 EXTH coverOffset → 扫描文本 record 之后找第一张图片
            if (imageRecordIndex < 0) {
                // 先确定文本 record 范围：读 PalmDoc header 的 recordCount
                int textEndRecord = 1; // 至少 record 0 是 header
                int first4rec0 = readInt(rec0, 0);
                if (first4rec0 != 0x4D4F4249) {
                    // 有 PalmDoc header：offset 8 = recordCount (2 bytes)
                    if (rec0Size >= 10) {
                        int recordCount = ((rec0[8] & 0xFF) << 8) | (rec0[9] & 0xFF);
                        if (recordCount > 0 && recordCount < numRecords) {
                            textEndRecord = recordCount + 1; // +1 因为 record 0 是 header
                        }
                    }
                }
                // 扫描 textEndRecord 之后的 record，找第一张图片
                for (int i = textEndRecord; i < numRecords && i < textEndRecord + 50; i++) {
                    int start = offsets[i];
                    int end = (i + 1 < offsets.length) ? offsets[i + 1] : (int) raf.length();
                    int dataLen = end - start;
                    if (dataLen > 0 && dataLen < 10 * 1024 * 1024) {
                        byte[] head = new byte[Math.min(12, dataLen)];
                        raf.seek(start);
                        raf.readFully(head);
                        // 检测是否为已知图片格式
                        String fmt = detectImageFormat(head);
                        if (fmt != null) {
                            imageRecordIndex = i;
                            break;
                        }
                        // 跳过 INDX/FLIS/FCIS/DATP 等子记录
                        try {
                            String magic4 = new String(head, 0, 4, java.nio.charset.StandardCharsets.US_ASCII);
                        if (magic4.equals("INDX") || magic4.equals("FLIS")
                                || magic4.equals("FCIS") || magic4.equals("DATP")) {
                            continue;
                        }
                        } catch (Exception ignored) {}
                    }
                }
            }

            if (imageRecordIndex < 0 || imageRecordIndex >= numRecords) {
                return null;
            }

            // 读取图片数据
            int imgStart = offsets[imageRecordIndex];
            int imgEnd = (imageRecordIndex + 1 < numRecords) ? offsets[imageRecordIndex + 1] : (int) raf.length();
            int imgSize = imgEnd - imgStart;
            if (imgSize <= 0 || imgSize > 5 * 1024 * 1024) return null;

            byte[] imgData = new byte[imgSize];
            raf.seek(imgStart);
            raf.readFully(imgData);

            Bitmap bitmap = BitmapFactory.decodeByteArray(imgData, 0, imgData.length);
            if (bitmap == null) {
                return null;
            }

            return saveCoverBitmap(bitmap, coverFile);
        } catch (Exception e) {
            android.util.Log.e("MobiCover", "Error: " + e.getMessage(), e);
            return null;
        }
    }

    // ─────────────────────────── 工具方法 ───────────────────────────

    private static String saveCoverBitmap(Bitmap bitmap, File outFile) {
        try {
            int w = Math.min(bitmap.getWidth(), 400);
            int h = (w == bitmap.getWidth()) ? bitmap.getHeight()
                    : bitmap.getHeight() * w / bitmap.getWidth();
            Bitmap scaled = Bitmap.createScaledBitmap(bitmap, w, h, true);
            FileOutputStream fos = new FileOutputStream(outFile);
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, fos);
            fos.flush();
            fos.close();
            if (scaled != bitmap) scaled.recycle();
            bitmap.recycle();
            return outFile.getAbsolutePath();
        } catch (Exception e) {
            bitmap.recycle();
            return null;
        }
    }

    private static int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    /** 通过魔数检测图片格式，返回扩展名（不含点），未知格式返回 null */
    private static String detectImageFormat(byte[] data) {
        if (data.length < 4) return null;
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) return "jpg";
        if (data[0] == (byte) 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') return "png";
        if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F') return "gif";
        if (data[0] == 'B' && data[1] == 'M') return "bmp";
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F') return "webp";
        return null;
    }

    private static String readZipText(ZipFile zip, String path) {
        try {
            ZipEntry entry = findEntry(zip, path);
            if (entry == null) return null;
            InputStream is = zip.getInputStream(entry);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            is.close();
            return bos.toString("UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    private static ZipEntry findEntry(ZipFile zip, String path) {
        ZipEntry entry = zip.getEntry(path);
        if (entry != null) return entry;
        // 大小写不敏感
        for (java.util.Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements(); ) {
            ZipEntry ze = e.nextElement();
            if (ze.getName().equalsIgnoreCase(path)) return ze;
        }
        return null;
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

    private static String extractMetaContent(String xml, String name) {
        String pattern = "name=\"" + name + "\"";
        int idx = xml.indexOf(pattern);
        if (idx < 0) {
            // 也尝试 content 在前的写法
            pattern = "content=\"";
            // 简单查找 <meta ... cover ...>
        }
        if (idx < 0) return null;
        // 在这个 tag 附近找 content="..."
        int tagStart = xml.lastIndexOf('<', idx);
        int tagEnd = xml.indexOf('>', idx);
        if (tagEnd < 0) return null;
        String tag = xml.substring(Math.max(0, tagStart), tagEnd);
        return extractAttr(tag, "content");
    }

    private static String findCoverByProperties(String opf) {
        // <item ... properties="cover-image" .../>
        int idx = 0;
        while ((idx = opf.indexOf("properties=\"cover-image\"", idx)) >= 0) {
            int tagStart = opf.lastIndexOf('<', idx);
            int tagEnd = opf.indexOf("/>", idx);
            if (tagEnd < 0) tagEnd = opf.indexOf(">", idx);
            if (tagStart >= 0 && tagEnd > tagStart) {
                String item = opf.substring(tagStart, tagEnd);
                String id = extractAttr(item, "id");
                if (id != null) return id;
            }
            idx++;
        }
        return null;
    }

    private static String findCoverInManifest(java.util.Map<String, String> manifest) {
        for (java.util.Map.Entry<String, String> entry : manifest.entrySet()) {
            String id = entry.getKey().toLowerCase();
            String href = entry.getValue().toLowerCase();
            if ((id.contains("cover") || href.contains("cover"))
                    && isImageExtension(href)) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static boolean isImageExtension(String href) {
        return href.endsWith(".jpg") || href.endsWith(".jpeg")
                || href.endsWith(".png") || href.endsWith(".gif")
                || href.endsWith(".webp");
    }

    private static String parentDir(String path) {
        int slash = path.lastIndexOf('/');
        return slash > 0 ? path.substring(0, slash) : "";
    }

    private static String resolvePath(String base, String relative) {
        if (relative.startsWith("/")) return relative.substring(1);
        String combined = base.isEmpty() ? relative : base + "/" + relative;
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
}
