package com.comicreader.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import com.comicreader.models.EbookContent;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MOBI/AZW3 文件解析器。
 * MOBI 基于 PalmDB 格式，包含 PalmDOC LZ77 压缩的 HTML 内容。
 * 仅支持 DRM-free 的 MOBI 文件。
 */
public class MobiParser {

    /**
     * 解析 MOBI 文件
     */
    public static EbookContent parse(Context context, String filePath) throws Exception {
        File mobiFile = new File(filePath);
        if (!mobiFile.exists()) throw new Exception("MOBI文件不存在");

        EbookContent content = new EbookContent();

        try (RandomAccessFile raf = new RandomAccessFile(mobiFile, "r")) {
            // 1. 读取 PalmDB 头 (78 bytes)
            ByteBuffer palmHeader = ByteBuffer.allocate(78);
            palmHeader.order(ByteOrder.BIG_ENDIAN);
            raf.readFully(palmHeader.array());
            palmHeader.rewind();

            // 数据库名 (32 bytes)
            byte[] dbName = new byte[32];
            palmHeader.get(dbName);

            // 属性 (2 bytes)
            short attributes = palmHeader.getShort();
            // 版本 (2 bytes)
            short version = palmHeader.getShort();
            // 创建时间
            palmHeader.getInt(); // creation time
            palmHeader.getInt(); // modification time
            palmHeader.getInt(); // backup time
            palmHeader.getInt(); // modification number
            palmHeader.getInt(); // app info offset
            palmHeader.getInt(); // sort info offset
            // 类型 (4 bytes)
            byte[] typeBytes = new byte[4];
            palmHeader.get(typeBytes);
            String type = new String(typeBytes, StandardCharsets.US_ASCII);
            // 创建者 (4 bytes)
            byte[] creatorBytes = new byte[4];
            palmHeader.get(creatorBytes);

            // uniqueIDseed (4 bytes) + nextRecordListID (4 bytes) — 必须跳过，否则 numRecords 偏移错误
            palmHeader.getInt(); // uniqueIDseed
            palmHeader.getInt(); // nextRecordListID

            // 记录数量 (2 bytes) — 位于偏移 76
            int numRecords = palmHeader.getShort() & 0xFFFF;

            android.util.Log.d("MobiParser", "Parse: " + mobiFile.getName() + " type=" + type + " numRecords=" + numRecords);

            if (numRecords == 0) {
                android.util.Log.w("MobiParser", "numRecords=0, trying EPUB fallback");
                // 非标准 MOBI/PalmDB 格式：可能是重命名的 EPUB/ZIP 文件
                // 尝试作为 EPUB 解析
                raf.close();
                try {
                    EbookContent epubContent = EpubParser.parse(context, filePath);
                    if (!epubContent.isEmpty()) {
                        return epubContent;
                    }
                } catch (Exception e) {
                    // EPUB 解析也失败，继续尝试其他方式
                    android.util.Log.e("MobiParser", "EPUB 解析失败: " + filePath, e);
                }
                // 尝试读取为纯文本或 HTML
                return parseMobiAsRaw(filePath);
            }

            // 2. 读取记录偏移列表
            int[] recordOffsets = new int[numRecords];
            byte[] recordAttrs = new byte[numRecords];
            for (int i = 0; i < numRecords; i++) {
                recordOffsets[i] = raf.readInt();
                recordAttrs[i] = raf.readByte();
                raf.read(); // uniqueID (3 bytes)
                raf.read();
                raf.read();
            }

            // 3. 读取第一条记录：PalmDOC header + MOBI header
            raf.seek(recordOffsets[0]);
            int record0Size;
            if (numRecords > 1) {
                record0Size = recordOffsets[1] - recordOffsets[0];
            } else {
                record0Size = (int) (raf.length() - recordOffsets[0]);
            }

            byte[] record0 = new byte[record0Size];
            raf.readFully(record0);
            ByteBuffer rec0Buf = ByteBuffer.wrap(record0);
            rec0Buf.order(ByteOrder.BIG_ENDIAN);

            // PalmDOC header (16 bytes) — 但某些 MOBI 文件没有 PalmDoc header，直接以 "MOBI" 开头
            // 自动检测：如果 record0 前 4 字节是 "MOBI"（0x4D4F4249），则无 PalmDoc header
            int first4 = ByteBuffer.wrap(record0, 0, 4).order(ByteOrder.BIG_ENDIAN).getInt();
            boolean hasPalmDoc = (first4 != 0x4D4F4249); // 不是 "MOBI" 则假设有 PalmDoc header

            short compressionType;
            int textLength;
            short recordCount;
            short recordSize;
            int mobiOffset;

            if (hasPalmDoc) {
                compressionType = rec0Buf.getShort(); // 1=no compression, 2=PalmDOC, 17480=HUFF/CDIC
                rec0Buf.getShort(); // reserved
                textLength = rec0Buf.getInt(); // uncompressed text length
                recordCount = rec0Buf.getShort(); // PDB record count (for text)
                recordSize = rec0Buf.getShort(); // max record size (usually 4096)
                rec0Buf.getInt(); // current position (for encryption)
                mobiOffset = 16;
            } else {
                // 无 PalmDoc header，MOBI header 从 record0 起始处开始
                compressionType = 2; // 默认 PalmDOC 压缩
                textLength = 0;
                recordCount = (short) numRecords;
                recordSize = 4096;
                mobiOffset = 0;
                // rec0Buf 重置到开头
                rec0Buf.position(0);
            }


            // MOBI header 中 "MOBI" magic 占前 4 字节（offset 0-3），之后才是 header 字段
            // 跳过 "MOBI" magic（4 bytes）
            int mobiMagic = rec0Buf.getInt();
            // 现在 position 在 MOBI header offset 4（即 headerLength 位置）
            int mobiLength = rec0Buf.getInt(); // header length
            int mobiType = rec0Buf.getInt();   // Mobipocket type
            int textEncoding = rec0Buf.getInt(); // text encoding: 1252=CP1252, 65001=UTF-8
            int uniqueId = rec0Buf.getInt();   // unique ID
            int fileVersion = rec0Buf.getInt(); // file version


            // MOBI header 字段偏移均相对于 record0 中 MOBI magic 位置
            // 使用 byte[] + readInt 绝对定位，避免 ByteBuffer position 混乱
            int mobiFieldBase = mobiOffset; // MOBI magic 在 record0 中的绝对偏移

            // firstNonBookIndex 在 MOBI 绝对偏移 80 (0x50)
            int firstNonBookIndex = safeReadInt(record0, mobiFieldBase + 80);
            // fullNameOffset 在 MOBI 绝对偏移 84 (0x54)
            int fullNameOffset = safeReadInt(record0, mobiFieldBase + 84);
            // fullNameLength 在 MOBI 绝对偏移 88 (0x58)
            int fullNameLength = safeReadInt(record0, mobiFieldBase + 88);
            // formatVersion (minVersion) 在 MOBI 绝对偏移 104 (0x68)
            int formatVersion = safeReadInt(record0, mobiFieldBase + 104);
            // firstImageIndex 在 MOBI 绝对偏移 108 (0x6C)
            int firstImageIndex = safeReadInt(record0, mobiFieldBase + 108);

            // EXTH flags: MOBI 绝对偏移 128 (0x80)
            int exthFlags = 0;
            if (mobiLength >= 132 && mobiFieldBase + 128 + 4 <= record0Size) {
                exthFlags = readIntBE(record0, mobiFieldBase + 128);
            }

            // 回退逻辑：当 firstNonBookIndex=0 时，尝试从 first/last content record number 推断
            // MOBI 规范 offset 192 (0xc0): first content record number (2 bytes)
            // MOBI 规范 offset 194 (0xc2): last content record number (2 bytes)
            int firstContentRec = 0;
            int lastContentRec = 0;
            if (mobiFieldBase + 194 + 2 <= record0Size) {
                firstContentRec = ((record0[mobiFieldBase + 192] & 0xFF) << 8)
                                | (record0[mobiFieldBase + 193] & 0xFF);
                lastContentRec  = ((record0[mobiFieldBase + 194] & 0xFF) << 8)
                                | (record0[mobiFieldBase + 195] & 0xFF);
            }


            // Read full name (title)
            String title = "";
            if (fullNameLength > 0 && fullNameOffset + fullNameLength <= record0Size) {
                byte[] titleBytes = new byte[fullNameLength];
                System.arraycopy(record0, fullNameOffset, titleBytes, 0, fullNameLength);
                title = new String(titleBytes, getCharset(textEncoding));
            }

            content.setTitle(title.isEmpty() ? mobiFile.getName() : title);

            // 4. Parse EXTH header (located after MOBI header: mobiFieldBase + mobiLength)
            String author = "";
            if ((exthFlags & 0x40) != 0) {
                int exthPos = mobiFieldBase + mobiLength; // EXTH starts right after MOBI header
                if (exthPos + 12 <= record0Size) {
                    String exthId = new String(record0, exthPos, 4, StandardCharsets.US_ASCII);
                    if ("EXTH".equals(exthId)) {
                        int exthLength = ByteBuffer.wrap(record0, exthPos + 4, 4)
                                .order(ByteOrder.BIG_ENDIAN).getInt();
                        int exthCount = ByteBuffer.wrap(record0, exthPos + 8, 4)
                                .order(ByteOrder.BIG_ENDIAN).getInt();

                        int pos = exthPos + 12;
                        for (int i = 0; i < exthCount && pos + 8 <= exthPos + exthLength && pos + 8 <= record0Size; i++) {
                            int exthType = ByteBuffer.wrap(record0, pos, 4).order(ByteOrder.BIG_ENDIAN).getInt();
                            int exthSize = ByteBuffer.wrap(record0, pos + 4, 4).order(ByteOrder.BIG_ENDIAN).getInt();
                            pos += 8;
                            if (exthSize >= 8 && pos + (exthSize - 8) <= exthPos + exthLength
                                    && pos + (exthSize - 8) <= record0Size) {
                                int dataLen = exthSize - 8;
                                byte[] exthData = new byte[dataLen];
                                System.arraycopy(record0, pos, exthData, 0, dataLen);

                                if (exthType == 100) { // author
                                    author = new String(exthData, getCharset(textEncoding));
                                } else if (exthType == 105) { // subject
                                    // could use as tags
                                }
                                pos += dataLen;
                            }
                        }
                    }
                }
            }
            content.setAuthor(author);

            // 5. Determine text record range
            // 优先级：
            //   1. firstNonBookIndex（MOBI 规范 offset 80）— 最可靠
            //   2. PalmDoc recordCount — 当 firstNonBookIndex=0 时回退
            //   3. first/last content record number（MOBI offset 192/194）— 次选回退
            int textStartRecord = 1; // first record after record 0
            int textEndRecord;
            if (firstNonBookIndex > 0) {
                textEndRecord = firstNonBookIndex;
            } else if (recordCount > 0 && recordCount < numRecords) {
                // 回退到 PalmDoc header 中的 recordCount（文本 record 数）
                textEndRecord = recordCount + 1; // +1 因为 record 0 是 header
            } else if (lastContentRec > 0 && lastContentRec < numRecords && lastContentRec >= firstContentRec
                    && firstContentRec > 0) {
                // 回退：使用 first/last content record number（MOBI offset 192/194）
                // 要求 firstContentRec > 0，因为 0 通常意味着字段未设置
                textStartRecord = firstContentRec;
                textEndRecord = lastContentRec + 1;
            } else {
                // 完全无法判断：保守只读前10条 record
                textEndRecord = Math.min(numRecords, 11);
                android.util.Log.w("MobiParser", "Cannot determine text range, using first "
                        + (textEndRecord - 1) + " records conservatively");
            }

            if (compressionType == 17480) { // HUFF/CDIC
                // Complex format - skip for now
                content.addChapter(new EbookContent.Chapter(title, "<html><body><p>此 MOBI 文件使用了 HUFF/CDIC 压缩格式，暂不支持。</p></body></html>"));
                return content;
            }

            // Try to extract cover from first image
            // firstImageIndex >= 1 才是有效的图片 record（record 0 是 header）
            // 如果 firstImageIndex 无效，封面提取推迟到 extractAndReplaceImages 之后
            if (firstImageIndex >= 1 && firstImageIndex < numRecords) {
                String cachedCover = extractMobiCover(context, raf, recordOffsets, firstImageIndex, mobiFile);
                if (cachedCover != null) {
                    content.setCoverPath(cachedCover);
                }
            }

            // Read all text records and decompress
            boolean isCompressed = (compressionType == 2);

            // 读取 MOBI header 中的 extraDataFlags（决定每条记录末尾有多少 trailing bytes）
            // extraDataFlags 位于 MOBI 绝对偏移 242 (0xF2)，2字节，仅在 mobiLength >= 244 时有效
            // 代码读取 4 字节 at offset 240，低 16 位即 flags
            int extraDataFlags = 0;
            if (mobiLength >= 244 && mobiFieldBase + 242 + 2 <= record0Size) {
                // 读取 2 字节 at offset 242 (0xF2) 作为 extraDataFlags
                extraDataFlags = ((record0[mobiFieldBase + 242] & 0xFF) << 8)
                               | (record0[mobiFieldBase + 243] & 0xFF);
                // 校验：0xFFFF 表示字段不存在/无效
                if (extraDataFlags == 0xFFFF) {
                    // 许多 MOBI 文件 trailing bytes 实际存在但 flags 字段未正确设置
                    // 假设 multibyte overlap (flags=1)，这是最常见的 trailing data 类型
                    // 不裁剪 trailing bytes 会导致 record 末尾的额外字节被当作压缩数据解码，产生乱码
                    android.util.Log.w("MobiParser", "extraDataFlags is 0xFFFF (invalid), "
                            + "assuming multibyte overlap trailing data (flags=1)");
                    extraDataFlags = 1;
                }
            } else if (mobiLength >= 244 && mobiFieldBase + 240 + 4 <= record0Size) {
                // 回退：尝试 4 字节读取
                extraDataFlags = readIntBE(record0, mobiFieldBase + 240);
                if (extraDataFlags == -1 || extraDataFlags == 0xFFFFFFFF) {
                    android.util.Log.w("MobiParser", "extraDataFlags(4byte) is invalid, "
                            + "assuming multibyte overlap (flags=1)");
                    extraDataFlags = 1;
                } else {
                    extraDataFlags &= 0xFFFF;
                }
            }

            android.util.Log.d("MobiParser", "extraDataFlags=0x" + Integer.toHexString(extraDataFlags)
                    + " isCompressed=" + (compressionType == 2) + " title=" + content.getTitle());
            android.util.Log.d("MobiParser", "Text records: startRecord=" + textStartRecord + " endRecord=" + textEndRecord
                    + " firstNonBookIndex=" + firstNonBookIndex);

            if (isCompressed) {
                // PalmDoc 每个 text record 有独立的 LZ77 窗口。
                // 逐条独立解压，然后拼接结果。
                ByteArrayOutputStream decompressedBuffer = new ByteArrayOutputStream();
                int totalCompressed = 0;

                // 计算 non-multibyte trailing bytes 数量（用于定位 multibyte overlap bytes）
                int otherTrailingCount = 0;
                for (int bi = 15; bi > 0; bi--) {
                    if ((extraDataFlags & (1 << bi)) != 0) {
                        otherTrailingCount++;
                    }
                }

                for (int i = textStartRecord; i < textEndRecord; i++) {
                    raf.seek(recordOffsets[i]);
                    int size;
                    if (i + 1 < numRecords) {
                        size = recordOffsets[i + 1] - recordOffsets[i];
                    } else {
                        size = (int) (raf.length() - recordOffsets[i]);
                    }

                    byte[] recordData = new byte[size];
                    raf.readFully(recordData);

                    int trailingBytes = countTrailingBytes(recordData, size, extraDataFlags);
                    int dataLen = size - trailingBytes;
                    if (dataLen <= 0) continue;
                    totalCompressed += dataLen;

                    // 计算 multibyte overlap 字节数
                    // record 末尾结构: [compressed_data][other_trailing][overlap_bytes][indicator_byte]
                    // overlap_bytes 是从下一条 record 开头移过来的多字节 UTF-8 字符起始字节
                    // 必须追加到解压结果末尾，否则 record 边界处丢失字节导致乱码
                    int overlapSize = ((extraDataFlags & 1) != 0)
                            ? (trailingBytes - otherTrailingCount - 1) : 0;
                    if (overlapSize < 0) overlapSize = 0;
                    int overlapOffset = dataLen + otherTrailingCount;

                    android.util.Log.d("MobiParser", "  record[" + i + "] size=" + size
                            + " trailing=" + trailingBytes + " dataLen=" + dataLen
                            + " overlap=" + overlapSize);

                    byte[] decRec = palmDocDecompress(recordData, 0, dataLen);
                    if (decRec != null && decRec.length > 0) {
                        try {
                            decompressedBuffer.write(decRec);
                        } catch (Exception e) {
                            // skip
                        }
                    }

                    // 追加 multibyte overlap 字节到解压输出
                    // 这些字节是从下一条 record 开头移过来的多字节 UTF-8 字符起始字节，
                    // 与下一条 record 解压结果的 continuation 字节拼接成完整字符
                    if (overlapSize > 0 && overlapOffset + overlapSize <= size) {
                        decompressedBuffer.write(recordData, overlapOffset, overlapSize);
                    }
                }

                byte[] decompressed = decompressedBuffer.toByteArray();

                String htmlContent = new String(decompressed, getCharset(textEncoding));
                android.util.Log.d("MobiParser", "HTML len=" + htmlContent.length());

                // 解压后乱码检测：统计非ASCII孤立字节（乱码特征）
                int garbledCount = 0;
                for (int bi = 0; bi < decompressed.length; bi++) {
                    int b = decompressed[bi] & 0xFF;
                    // 检测孤立的非ASCII字节（非UTF-8合法序列中的高位字节）
                    // 连续的高位字节可能是合法的UTF-8多字节字符，孤立的是乱码
                    if (b >= 0x80) {
                        // 检查是否为合法UTF-8序列的开始
                        int expectedContinuation = 0;
                        if ((b & 0xE0) == 0xC0) expectedContinuation = 1;
                        else if ((b & 0xF0) == 0xE0) expectedContinuation = 2;
                        else if ((b & 0xF8) == 0xF0) expectedContinuation = 3;
                        if (expectedContinuation > 0) {
                            boolean validSeq = true;
                            for (int ci = 1; ci <= expectedContinuation; ci++) {
                                if (bi + ci >= decompressed.length
                                        || (decompressed[bi + ci] & 0xC0) != 0x80) {
                                    validSeq = false;
                                    break;
                                }
                            }
                            if (!validSeq) garbledCount++;
                            bi += expectedContinuation;
                        } else if (b >= 0xF8) {
                            garbledCount++;
                        }
                    }
                }
                if (garbledCount > 0) {
                    android.util.Log.w("MobiParser", "DECOMPRESSION WARNING: " + garbledCount
                            + " garbled bytes detected (extraDataFlags=" + extraDataFlags + ")");
                }

                // 提取 MOBI 内嵌图片：将 recindex="XXXXX" 替换为 file:// 路径
                htmlContent = extractAndReplaceImages(context, raf, recordOffsets, numRecords,
                        htmlContent, mobiFile, textEndRecord, firstImageIndex, content);

                // 漫画 MOBI：按 <mbp:pagebreak/> 拆分为多个章节，每章=一页，实现翻页
                splitByPagebreak(content, title, htmlContent, context, mobiFile);
            } else {
                // 无压缩：直接读取原始字节
                ByteArrayOutputStream textBuffer = new ByteArrayOutputStream();

                int otherTrailingCount = 0;
                for (int bi = 15; bi > 0; bi--) {
                    if ((extraDataFlags & (1 << bi)) != 0) {
                        otherTrailingCount++;
                    }
                }

                for (int i = textStartRecord; i < textEndRecord; i++) {
                    raf.seek(recordOffsets[i]);
                    int size;
                    if (i + 1 < numRecords) {
                        size = recordOffsets[i + 1] - recordOffsets[i];
                    } else {
                        size = (int) (raf.length() - recordOffsets[i]);
                    }

                    byte[] recordData = new byte[size];
                    raf.readFully(recordData);

                    int trailingBytes = countTrailingBytes(recordData, size, extraDataFlags);
                    int dataLen = size - trailingBytes;
                    if (dataLen <= 0) continue;

                    textBuffer.write(recordData, 0, dataLen);

                    // 追加 multibyte overlap 字节
                    int overlapSize = ((extraDataFlags & 1) != 0)
                            ? (trailingBytes - otherTrailingCount - 1) : 0;
                    if (overlapSize < 0) overlapSize = 0;
                    int overlapOffset = dataLen + otherTrailingCount;
                    if (overlapSize > 0 && overlapOffset + overlapSize <= size) {
                        textBuffer.write(recordData, overlapOffset, overlapSize);
                    }
                }
                String htmlContent = textBuffer.toString(getCharset(textEncoding).name());
                htmlContent = extractAndReplaceImages(context, raf, recordOffsets, numRecords,
                        htmlContent, mobiFile, textEndRecord, firstImageIndex, content);
                splitByPagebreak(content, title, htmlContent, context, mobiFile);
            }
        }

        return content;
    }

    /**
     * 处理非标准 MOBI 文件：尝试作为 ZIP/EPUB 或纯文本读取
     */
    private static EbookContent parseMobiAsRaw(String filePath) throws Exception {
        EbookContent content = new EbookContent();
        File file = new File(filePath);
        content.setTitle(file.getName());

        // 尝试作为 ZIP 解压（可能是重命名的 EPUB）
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(file)) {
            // 查找 HTML/XHTML 文件
            String htmlContent = null;
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry entry = entries.nextElement();
                String name = entry.getName().toLowerCase();
                if (name.endsWith(".html") || name.endsWith(".htm") || name.endsWith(".xhtml")) {
                    java.io.InputStream is = zip.getInputStream(entry);
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        bos.write(buf, 0, n);
                    }
                    is.close();
                    String text = bos.toString("UTF-8");
                    // 找到最长的 HTML 文件（通常是正文）
                    if (htmlContent == null || text.length() > htmlContent.length()) {
                        htmlContent = text;
                    }
                }
            }
            if (htmlContent != null) {
                content.addChapter(new EbookContent.Chapter(file.getName(), htmlContent));
                return content;
            }
        } catch (Exception ignored) {
            // 不是有效的 ZIP 文件
        }

        // 最后尝试：直接读取为文本
        try (java.io.RandomAccessFile raf2 = new java.io.RandomAccessFile(file, "r")) {
            byte[] allBytes = new byte[(int) Math.min(raf2.length(), 5 * 1024 * 1024)]; // 最多 5MB
            raf2.readFully(allBytes);
            // 尝试多种编码
            String text = null;
            for (String enc : new String[]{"UTF-8", "GB2312", "GBK", "windows-1252"}) {
                try {
                    text = new String(allBytes, enc);
                    if (text.contains("<html") || text.contains("<HTML") || text.contains("<body")) {
                        break;
                    }
                } catch (Exception ignored) { }
            }
            if (text == null) {
                text = new String(allBytes, "UTF-8");
            }
            // 如果包含 HTML，直接作为 HTML 章节
            if (text.contains("<html") || text.contains("<HTML")) {
                content.addChapter(new EbookContent.Chapter(file.getName(), text));
            } else {
                // 纯文本：转义后包裹为 HTML
                String escaped = text.replace("&", "&amp;").replace("<", "&lt;")
                        .replace(">", "&gt;");
                content.addChapter(new EbookContent.Chapter(file.getName(),
                        "<html><body><pre>" + escaped + "</pre></body></html>"));
            }
            return content;
        } catch (Exception e) {
            throw new Exception("无法读取 MOBI 文件: " + e.getMessage());
        }
    }

    /**
     * 计算每条文本记录末尾需裁掉的 trailing extra bytes。
     * PalmDoc/MOBI 规范：extraDataFlags 中每个置位表示一种 trailing entry。
     * bit0 = multibyte overlap（变长），其余每个置位 bit = 固定1字节。
     */
    private static int countTrailingBytes(byte[] data, int size, int extraDataFlags) {
        int num = 0;
        int flags = extraDataFlags;
        // 每个 bit（从高位到低位）对应一种 trailing entry
        for (int i = 15; i > 0; i--) {
            if ((flags & (1 << i)) != 0) {
                num += 1;
            }
        }
        // bit0：multibyte overlap，长度由最后一个字节的低2位决定
        if ((flags & 1) != 0) {
            if (size - num > 0) {
                int lastByte = data[size - num - 1] & 0xFF;
                num += (lastByte & 0x03) + 1;
            }
        }
        return num;
    }

    /**
     * PalmDOC LZ77 解压算法。
     *
     * 编码规则（每个 text record 有独立的 LZ77 窗口）：
     *   0x00        → 字面量 0x00
     *   0x01..0x08  → 后跟 c 个字面字节，直接输出
     *   0x09..0x7F  → 字面量（直接输出）
     *   0x80..0xBF  → 2字节 LZ77 反向引用：
     *                 distance = ((c & 0x3F) << 5) | (c2 >> 3)   (11 bits)
     *                 length   = (c2 & 0x07) + 3                 (3 bits)
     *   0xC0..0xFF  → 单字节空格压缩：输出 ' ' + (c ^ 0x80)
     */
    private static byte[] palmDocDecompress(byte[] input, int offset, int length) {
        ArrayList<Byte> output = new ArrayList<>(length * 2); // 预分配
        int pos = offset;
        int end = offset + length;
        int lzCount = 0, lzFailDist = 0, lzFailStart = 0;

        try {
            while (pos < end) {
                int c = input[pos++] & 0xFF;

                if (c == 0x00) {
                    output.add((byte) 0);
                } else if (c <= 0x08) {
                    for (int i = 0; i < c && pos < end; i++) {
                        output.add(input[pos++]);
                    }
                } else if (c <= 0x7F) {
                    output.add((byte) c);
                } else if (c <= 0xBF) {
                    if (pos >= end) break;
                    int c2 = input[pos++] & 0xFF;
                    // PalmDoc LZ77: distance 和 length 编码在 2 字节中
                    // distance = ((c & 0x3F) << 5) | (c2 >> 3)  (11 bits, max 2047)
                    // length   = (c2 & 0x07) + 3                (3 bits, 3..10)
                    int distance = ((c & 0x3F) << 5) | (c2 >> 3);
                    int len = (c2 & 0x07) + 3;
                    lzCount++;
                    if (distance == 0) {
                        lzFailDist++;
                        continue;
                    }
                    int start = output.size() - distance;
                    if (start < 0) {
                        lzFailStart++;
                        continue;
                    }
                    lzCopy(output, distance, len);
                } else {
                    // 0xC0..0xFF: PalmDoc 空格压缩 = ' ' + (c ^ 0x80)
                    output.add((byte) ' ');
                    output.add((byte) (c ^ 0x80));
                }
            }
        } catch (Exception e) {
            // 容忍部分解压错误
        }

        // 一次性转换：只做一次全量拷贝
        byte[] result = new byte[output.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = output.get(i);
        }
        return result;
    }

    /**
     * LZ77 反向引用复制。
     * 直接在 ArrayList 上操作，通过 get(index) 读取已输出的字节，
     * 避免 toByteArray() 全量拷贝。
     */
    private static void lzCopy(ArrayList<Byte> output, int distance, int length) {
        int bufLen = output.size();
        int start = bufLen - distance;
        if (start < 0) return;

        // PalmDoc 允许 length > distance（overlap copy / RLE 效果）
        for (int i = 0; i < length; i++) {
            int srcIdx = start + (i % distance);
            if (srcIdx < bufLen) {
                output.add(output.get(srcIdx));
            }
        }
    }

    private static String extractMobiCover(Context context, RandomAccessFile raf, int[] offsets,
                                           int imageIndex, File mobiFile) {
        try {
            int start = offsets[imageIndex];
            int end;
            if (imageIndex + 1 < offsets.length) {
                end = offsets[imageIndex + 1];
            } else {
                end = (int) raf.length();
            }

            byte[] imageData = new byte[end - start];
            raf.seek(start);
            raf.readFully(imageData);

            Bitmap bitmap = BitmapFactory.decodeByteArray(imageData, 0, imageData.length);
            if (bitmap == null) return null;

            File cacheDir = context.getCacheDir();
            String fileName = "mobi_cover_" + Math.abs(mobiFile.getAbsolutePath().hashCode()) + ".jpg";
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
     * 从 HTML 中提取 recindex="XXXXX" 引用，从 MOBI record 中提取图片数据，
     * 保存到缓存目录，然后将 recindex 替换为 file:// 路径。
     *
     * recindex 是图片序号（从 00001 开始），不等于 PalmDB record index。
     * 图片 record 从文本 record 之后开始，但中间可能夹杂 INDX/FLIS 等非图片 record。
     * 策略：从 textEndRecord 开始扫描，找到第一个真正的图片 record 作为 imageBase，
     * 然后按顺序映射：actualRecord = imageBase + recIndex - 1。
     */

    /**
     * 按 &lt;mbp:pagebreak/&gt; 将 HTML 拆分为多个章节。
     * 漫画 MOBI 通常用 pagebreak 分隔每一页图片，拆分为独立章节后每章=一页，
     * 实现正常的翻页体验。
     * 如果拆分后只有一页，则回退到原始完整 HTML（可能是文字 EPUB）。
     */
    private static void splitByPagebreak(EbookContent content, String title, String html,
                                          Context context, File mobiFile) {
        // 先检查 HTML 是否以 pagebreak 开头，若是则去掉开头的空段
        // 否则 split 后 pages[0] 为空字符串，过滤后第一页内容被标记为 (1/N)
        // 但实际缺少了原本的第一页（开头的 pagebreak 前面的内容丢失了）
        String htmlToSplit = html;
        // 使用宽松正则：匹配 <mbp:pagebr 开头的标签（兼容被乱码破坏的 pagebreak 标签）
        // 严格模式：<mbp:pagebreak/>  宽松模式：<mbp:pagebrea????>  <mbp:pagebre?k/>
        String pagebreakPattern = "(?i)<mbp:pagebr[^>]*>";
        boolean startsWithPagebreak = html.matches("(?is)^\\s*<mbp:pagebr[^>]*>.*");
        if (startsWithPagebreak) {
            // 去掉开头的 pagebreak，避免 split 产生空的第一段
            htmlToSplit = html.replaceFirst("(?i)^\\s*<mbp:pagebr[^>]*>", "");
            android.util.Log.d("MobiParser", "HTML starts with pagebreak, stripping leading pagebreak");
        }

        // 使用宽松正则按 pagebreak 分割
        // 严格模式只匹配 <mbp:pagebreak .../>，宽松模式匹配 <mbp:pagebr...> 
        // 这样即使 pagebreak 标签被乱码部分破坏（如 <mbp:pagebrea????>）也能正确分割
        String[] pages = htmlToSplit.split(pagebreakPattern);

        // 过滤掉空白页面
        java.util.List<String> nonEmptyPages = new java.util.ArrayList<>();
        for (int i = 0; i < pages.length; i++) {
            String page = pages[i];
            String trimmed = page.trim();
            if (!trimmed.isEmpty()) {
                nonEmptyPages.add(trimmed);
            }
        }

        // 诊断：输出分割统计 + 异常页面（长度异常或含非ASCII字符的页面）
        android.util.Log.d("MobiParser", "splitByPagebreak: raw=" + pages.length
                + " nonEmpty=" + nonEmptyPages.size() + " startsWithPB=" + startsWithPagebreak);
        // 只输出异常页面：长度异常（<50 或 >300）或含非ASCII字符
        for (int i = 0; i < nonEmptyPages.size(); i++) {
            String page = nonEmptyPages.get(i);
            boolean hasGarbled = false;
            for (int j = 0; j < page.length(); j++) {
                char ch = page.charAt(j);
                if (ch > 0x7F && ch != '\n' && ch != '\r' && ch != '\t') {
                    // 检查是否为合法的 UTF-8 字符（中文等）或乱码
                    // HTML 标签中的乱码通常是孤立的高位字节
                    if (ch >= 0xFFFD || (ch >= 0xD800 && ch <= 0xDFFF)) {
                        hasGarbled = true;
                        break;
                    }
                }
            }
            if (page.length() < 50 || page.length() > 300 || hasGarbled) {
                String preview = (page.length() > 300 ? page.substring(0, 300) : page);
                preview = preview.replace("\n", "\\n").replace("\r", "\\r");
                android.util.Log.w("MobiParser", "  ABNORMAL page[" + i + "] len=" + page.length()
                        + (hasGarbled ? " GARBLED" : "") + " preview=" + preview);
            }
        }

        if (nonEmptyPages.size() <= 1) {
            // 没有 pagebreak 或只有一页，保留原始HTML作为一个章节
            content.addChapter(new EbookContent.Chapter(title, html));
            return;
        }

        // 检测第一页是否为纯 HTML 头部（不包含 img 标签）
        // MOBI 常见结构：<html><head>...</head><body><mbp:pagebreak/><img .../><mbp:pagebreak/>...
        // split 后 pages[0] 只有头部（无 img），实际图片从 pages[1] 开始
        // 需要把头部提取为模板，跳过它作为独立页
        int startIndex = 0;
        String htmlWrapper = "";
        if (!nonEmptyPages.get(0).toLowerCase().contains("<img")) {
            // 第一页无图片，是 HTML 头部模板
            htmlWrapper = nonEmptyPages.get(0);
            startIndex = 1;
            android.util.Log.d("MobiParser", "Detected HTML wrapper page[0], using as template for " 
                    + (nonEmptyPages.size() - 1) + " image pages");
        }

        int totalPages = nonEmptyPages.size() - startIndex;

        // 当检测到 HTML 包装器（图片模式）时，过滤掉不含 <img> 的页面
        // 避免 TOC 条目、版权信息、无图片索引等被当作页面显示
        if (!htmlWrapper.isEmpty() && nonEmptyPages.size() > startIndex + 1) {
            java.util.List<String> imagePages = new java.util.ArrayList<>();
            // 始终保留包装器页（pages[0]）
            imagePages.add(nonEmptyPages.get(0));
            for (int i = startIndex; i < nonEmptyPages.size(); i++) {
                String page = nonEmptyPages.get(i);
                String lower = page.toLowerCase();
                if (lower.contains("<img") || lower.contains("<image") || lower.contains("<svg")) {
                    imagePages.add(page);
                } else {
                    // 诊断：输出被过滤的非图片页内容
                    String preview = (page.length() > 200 ? page.substring(0, 200) : page);
                    android.util.Log.d("MobiParser", "  FILTERED non-image page[" + i + "]: "
                            + preview.replace("\n", "\\n"));
                }
            }
            int skipped = nonEmptyPages.size() - imagePages.size();
            if (skipped > 0 && imagePages.size() > 1) {  // 至少保留包装器+一个图片页
                android.util.Log.d("MobiParser", "Filtered " + skipped
                        + " non-image pages (TOC/metadata), keeping " + (imagePages.size() - 1) + " image pages");
                nonEmptyPages = imagePages;
                totalPages = nonEmptyPages.size() - startIndex;
            }
        }

        // 移除末尾只包含 HTML 闭合标签的页面（如 </body></html>）
        // MOBI 文本末尾的闭合标签经 pagebreak 拆分后会成为独立空页
        while (nonEmptyPages.size() > 1) {
            String lastPage = nonEmptyPages.get(nonEmptyPages.size() - 1);
            String lower = lastPage.toLowerCase().trim();
            if (!lower.contains("<img") && !lower.contains("<image") && !lower.contains("<svg")
                    && lastPage.length() < 100
                    && (lower.contains("</body>") || lower.contains("</html>"))) {
                nonEmptyPages.remove(nonEmptyPages.size() - 1);
                android.util.Log.d("MobiParser", "Removed trailing HTML closing tags page");
            } else {
                break;
            }
        }

        // ===== 乱码页面修复（邻页推断法）=====
        // MOBI record 边界处可能产生乱码，导致 <img> 标签中的 recindex 被破坏，
        // extractAndReplaceImages 无法匹配替换。这里通过分析相邻正常页面的 recindex
        // 来推断乱码页应该使用的图片序号，从缓存中找到对应图片并重建标签。
        {
            File cacheDir = context.getCacheDir();
            String mobiHash = String.valueOf(Math.abs(mobiFile.getAbsolutePath().hashCode()));

            // 第一遍：从正常页面中提取 recindex，建立 page_index → recindex 映射
            int[] pageRecindex = new int[nonEmptyPages.size()];
            java.util.Arrays.fill(pageRecindex, -1);
            java.util.regex.Pattern srcPattern = java.util.regex.Pattern.compile(
                    "mobi_img_" + mobiHash + "_(\\d+)\\.(?:jpg|png|gif|jpeg)");
            for (int i = 0; i < nonEmptyPages.size(); i++) {
                String page = nonEmptyPages.get(i);
                java.util.regex.Matcher sm = srcPattern.matcher(page);
                if (sm.find()) {
                    try {
                        pageRecindex[i] = Integer.parseInt(sm.group(1));
                    } catch (Exception ignored) {}
                }
            }

            // 第二遍：修复乱码页面
            java.util.List<String> repairedPages = new java.util.ArrayList<>();
            int repairedCount = 0;
            for (int i = 0; i < nonEmptyPages.size(); i++) {
                String page = nonEmptyPages.get(i);
                String lowerPage = page.toLowerCase();
                boolean hasImgTag = lowerPage.contains("<img") || lowerPage.contains("<image");
                boolean hasValidSrc = page.contains("src=\"file://") || page.contains("src='file://");

                if (hasImgTag && !hasValidSrc) {
                    // 需要修复：推断 recindex
                    int inferredRecindex = -1;

                    // 方法1: 从乱码文本中提取部分数字，然后在邻页 recindex 范围内验证
                    java.util.regex.Pattern numPattern = java.util.regex.Pattern.compile("(\\d{2,5})");
                    java.util.regex.Matcher numM = numPattern.matcher(page);
                    while (numM.find()) {
                        try {
                            int val = Integer.parseInt(numM.group(1));
                            // 检查这个数字是否与邻页 recindex 一致或接近
                            int prevRec = (i > 0) ? pageRecindex[i - 1] : -1;
                            int nextRec = (i < pageRecindex.length - 1) ? pageRecindex[i + 1] : -1;
                            if (prevRec > 0 && val >= prevRec && val <= prevRec + 3) {
                                inferredRecindex = val;
                                break;
                            }
                            if (nextRec > 0 && val >= nextRec - 3 && val <= nextRec) {
                                inferredRecindex = val;
                                break;
                            }
                        } catch (Exception ignored) {}
                    }

                    // 方法2: 从邻页推断（prevRec + 1 或 nextRec - 1）
                    if (inferredRecindex < 0) {
                        int prevRec = (i > 0) ? pageRecindex[i - 1] : -1;
                        int nextRec = (i < pageRecindex.length - 1) ? pageRecindex[i + 1] : -1;
                        if (prevRec > 0 && nextRec > 0) {
                            // 如果前后都是连续的，取中间值
                            if (nextRec - prevRec == 2) {
                                inferredRecindex = prevRec + 1;
                            } else if (nextRec - prevRec == 1) {
                                // 前后相邻，当前页可能和前一页相同或+1
                                inferredRecindex = prevRec;
                            }
                        } else if (prevRec > 0) {
                            inferredRecindex = prevRec + 1;
                        } else if (nextRec > 0) {
                            inferredRecindex = nextRec - 1;
                        }
                    }

                    // 方法3: 列出所有缓存文件，找到与推断值最接近的
                    String foundImagePath = null;
                    String foundRecindex = null;
                    if (inferredRecindex > 0) {
                        // 直接用推断值查找缓存文件
                        String[] exts = {".jpg", ".png", ".gif", ".jpeg"};
                        for (String ext : exts) {
                            String cacheName = "mobi_img_" + mobiHash + "_" + inferredRecindex + ext;
                            File cacheFile = new File(cacheDir, cacheName);
                            if (cacheFile.exists() && cacheFile.length() > 0) {
                                foundImagePath = cacheFile.getAbsolutePath();
                                foundRecindex = String.valueOf(inferredRecindex);
                                break;
                            }
                        }
                    }

                    // 方法4: 如果推断值没有对应缓存文件，遍历缓存目录找最接近的
                    if (foundImagePath == null && inferredRecindex > 0) {
                        File[] cacheFiles = cacheDir.listFiles();
                        if (cacheFiles != null) {
                            int bestDiff = Integer.MAX_VALUE;
                            String bestPath = null;
                            String bestIndex = null;
                            java.util.regex.Pattern cachePattern = java.util.regex.Pattern.compile(
                                    "mobi_img_" + mobiHash + "_(\\d+)\\.(?:jpg|png|gif|jpeg)");
                            for (File cf : cacheFiles) {
                                java.util.regex.Matcher cm = cachePattern.matcher(cf.getName());
                                if (cm.find()) {
                                    try {
                                        int cachedIdx = Integer.parseInt(cm.group(1));
                                        int diff = Math.abs(cachedIdx - inferredRecindex);
                                        if (diff < bestDiff && diff <= 2) {
                                            bestDiff = diff;
                                            bestPath = cf.getAbsolutePath();
                                            bestIndex = cm.group(1);
                                        }
                                    } catch (Exception ignored) {}
                                }
                            }
                            if (bestPath != null) {
                                foundImagePath = bestPath;
                                foundRecindex = bestIndex;
                            }
                        }
                    }

                    if (foundImagePath != null) {
                        // 重建页面 HTML
                        String repairedHtml = "<center><div align=\"center\"><div>"
                                + "<img src=\"file://" + foundImagePath + "\" style=\"max-width:100%;height:auto;\"/>"
                                + "</div></div></center>";
                        repairedPages.add(repairedHtml);
                        repairedCount++;
                        // 更新映射，供后续页面推断使用
                        try {
                            pageRecindex[i] = Integer.parseInt(foundRecindex);
                        } catch (Exception ignored) {}
                        android.util.Log.w("MobiParser",
                                "  REPAIRED page[" + i + "] recindex=" + foundRecindex
                                        + " → " + foundImagePath);
                        continue;
                    }

                    // 无法修复：显示错误提示
                    repairedPages.add("<center style=\"color:#666;padding:40px;\">[页面数据损坏]</center>");
                    android.util.Log.w("MobiParser",
                            "  UNREPAIRABLE page[" + i + "] (no matching cache image found)");
                } else {
                    repairedPages.add(page);
                }
            }

            // 始终更新 nonEmptyPages（即使 repairedCount=0，fallback 也可能修改了页面）
            nonEmptyPages = repairedPages;
            if (repairedCount > 0) {
                android.util.Log.w("MobiParser",
                        "Repaired " + repairedCount + "/" + nonEmptyPages.size() + " garbled pages");
            }
        }
        // ===== 乱码页面修复结束 =====

        // 如果有封面且封面不在 HTML 中（recindex 从 00002 开始），在开头插入封面页
        // MOBI 常见情况：record 12 是封面图，但 HTML 中 recindex 从 00002（record 13）开始
        String coverPath = content.getCoverPath();
        boolean coverInserted = false;
        if (coverPath != null && !coverPath.isEmpty()) {
            // 检查 HTML 中是否已经包含了封面图片的引用（检查所有页面内容）
            boolean coverInHtml = false;
            String coverFileName = new java.io.File(coverPath).getName();
            for (String page : nonEmptyPages) {
                if (page.contains(coverFileName)) {
                    coverInHtml = true;
                    break;
                }
            }
            if (!coverInHtml) {
                // 封面不在 HTML 中，需要在开头插入封面页
                String coverHtml = (htmlWrapper.isEmpty() ? "" : htmlWrapper)
                        + "<center><div align=\"center\"><div>"
                        + "<img src=\"file://" + coverPath + "\" style=\"max-width:100%;height:auto;\"/>"
                        + "</div></div></center>";
                content.addChapter(new EbookContent.Chapter(title + " (封面)", coverHtml));
                coverInserted = true;
                totalPages++;
                android.util.Log.d("MobiParser", "Inserted cover page from " + coverPath);
            }
        }

        android.util.Log.d("MobiParser", "Split by pagebreak: " + totalPages + " pages (startIndex=" + startIndex
                + " coverInserted=" + coverInserted + ")");
        for (int i = startIndex; i < nonEmptyPages.size(); i++) {
            String chapterTitle = title + " (" + (i - startIndex + (coverInserted ? 1 : 0) + 1) + "/" + totalPages + ")";
            String pageHtml = htmlWrapper.isEmpty() ? nonEmptyPages.get(i) : htmlWrapper + nonEmptyPages.get(i);
            content.addChapter(new EbookContent.Chapter(chapterTitle, pageHtml));
        }
    }

    private static String extractAndReplaceImages(Context context, RandomAccessFile raf,
                                                   int[] offsets, int numRecords,
                                                   String html, File mobiFile,
                                                   int textEndRecord, int firstImageIndex,
                                                   EbookContent content) {
        // 匹配 recindex="XXXXX"（任意位数，可能有前导零）
        Pattern pattern = Pattern.compile("recindex=\"(\\d+)\"");
        Matcher matcher = pattern.matcher(html);
        StringBuffer sb = new StringBuffer();
        int replacedCount = 0;
        int unknownCount = 0;
        File cacheDir = context.getCacheDir();

        // 动态查找 imageBase：从 textEndRecord 开始扫描，找到第一个真正的图片 record
        int imageBase = textEndRecord;
        if (firstImageIndex > 0) {
            imageBase = firstImageIndex;
        } else {
            // 扫描：跳过非图片 record（INDX, FLIS, FCIS, DATP, 空 record 等）
            for (int i = textEndRecord; i < numRecords && i < textEndRecord + 50; i++) {
                try {
                    int start = offsets[i];
                    int end = (i + 1 < offsets.length) ? offsets[i + 1] : (int) raf.length();
                    int dataLen = end - start;
                    if (dataLen > 0 && dataLen < 10 * 1024 * 1024) {
                        byte[] head = new byte[Math.min(12, dataLen)];
                        raf.seek(start);
                        raf.readFully(head);
                        // 检测是否为已知图片格式
                        if (detectImageFormat(head) != null) {
                            imageBase = i;
                            android.util.Log.d("MobiParser", "Image base at record " + i);
                            break;
                        }
                        // 跳过 INDX/FLIS/FCIS/DATP 等子记录
                        String magic4 = safeAscii(head, 0, 4);
                        if (magic4.equals("INDX") || magic4.equals("FLIS")
                                || magic4.equals("FCIS") || magic4.equals("DATP")) {
                            continue;
                        }
                    }
                } catch (Exception e) {
                    // 扫描失败，继续
                }
            }
        }

        // 封面兜底：如果 firstImageIndex 无效且封面尚未设置，用 imageBase 作为封面
        if (content.getCoverPath() == null && firstImageIndex <= 0 && imageBase > 0 && imageBase < numRecords) {
            String cachedCover = extractMobiCover(context, raf, offsets, imageBase, mobiFile);
            if (cachedCover != null) {
                content.setCoverPath(cachedCover);
                android.util.Log.d("MobiParser", "Fallback cover from imageBase=" + imageBase
                        + " path=" + cachedCover);
            }
        }

        // 清除该 MOBI 文件的旧图片缓存（因为映射关系可能已变化）
        String mobiHash = String.valueOf(Math.abs(mobiFile.getAbsolutePath().hashCode()));
        File[] oldCaches = cacheDir.listFiles();
        int clearedCount = 0;
        if (oldCaches != null) {
            for (File f : oldCaches) {
                String name = f.getName();
                if (name.startsWith("mobi_img_" + mobiHash + "_") && f.isFile()) {
                    f.delete();
                    clearedCount++;
                }
            }
        }
        if (clearedCount > 0) {
            android.util.Log.d("MobiParser", "Cleared " + clearedCount + " old image caches for mobi hash " + mobiHash);
        }

        while (matcher.find()) {
            String recIndexStr = matcher.group(1);
            int recIndex = Integer.parseInt(recIndexStr);
            // recindex 是图片序号（1-based），映射到实际 PalmDB record index
            int actualRecord = imageBase + recIndex - 1;

            String imagePath = null;
            // 检查缓存（用 recIndexStr 做 key，不依赖 actualRecord）
            String cacheName = "mobi_img_" + Math.abs(mobiFile.getAbsolutePath().hashCode())
                    + "_" + recIndexStr + ".jpg";
            File cacheFile = new File(cacheDir, cacheName);
            if (cacheFile.exists() && cacheFile.length() > 0) {
                imagePath = cacheFile.getAbsolutePath();
            } else if (actualRecord >= 0 && actualRecord < numRecords) {
                // 从 MOBI 文件中提取图片 record
                try {
                    int start = offsets[actualRecord];
                    int end;
                    if (actualRecord + 1 < offsets.length) {
                        end = offsets[actualRecord + 1];
                    } else {
                        end = (int) raf.length();
                    }
                    int dataLen = end - start;
                    if (dataLen > 0 && dataLen < 10 * 1024 * 1024) { // 最大 10MB
                        byte[] imgData = new byte[dataLen];
                        raf.seek(start);
                        raf.readFully(imgData);

                        // 判断图片格式
                        String ext = detectImageFormat(imgData);
                        if (ext != null) {
                            cacheName = "mobi_img_" + Math.abs(mobiFile.getAbsolutePath().hashCode())
                                    + "_" + recIndexStr + "." + ext;
                            cacheFile = new File(cacheDir, cacheName);
                            java.io.FileOutputStream fos = new java.io.FileOutputStream(cacheFile);
                            fos.write(imgData);
                            fos.close();
                            imagePath = cacheFile.getAbsolutePath();
                        } else {
                            android.util.Log.w("MobiParser", "  unknown image format at actualRecord="
                                    + actualRecord + " recindex=" + recIndexStr
                                    + " first4=" + hexDump(imgData, 0, Math.min(4, imgData.length)));
                            unknownCount++;
                        }
                    }
                } catch (Exception e) {
                    android.util.Log.w("MobiParser", "  failed to extract actualRecord="
                            + actualRecord + ": " + e.getMessage());
                }
            } else {
                android.util.Log.w("MobiParser", "  actualRecord=" + actualRecord + " out of range [0,"
                        + numRecords + ")");
            }

            if (imagePath != null) {
                matcher.appendReplacement(sb, "src=\"file://" + imagePath + "\"");
                replacedCount++;
            } else {
                // 无法解析：移除这个 img 标签，避免显示为乱码 HTML 碎片
                matcher.appendReplacement(sb, "");
            }
        }
        matcher.appendTail(sb);

        // 后处理：清理任何残留的 recindex 引用（多属性 img 标签中可能遗漏）
        String result = sb.toString();
        int beforeCleanup = result.length();

        // 检查残留的 recindex
        Pattern residualRecindex = Pattern.compile("(?i)recindex=\"\\d+\"");
        Matcher residualMatcher = residualRecindex.matcher(result);
        int residualCount = 0;
        while (residualMatcher.find()) {
            residualCount++;
            int ctxStart = Math.max(0, residualMatcher.start() - 80);
            int ctxEnd = Math.min(result.length(), residualMatcher.end() + 80);
            String ctx = result.substring(ctxStart, ctxEnd).replace("\n", "\\n");
            android.util.Log.w("MobiParser", "  RESIDUAL recindex #" + residualCount + " at pos="
                    + residualMatcher.start() + ": ..." + ctx + "...");
        }

        // 清理含 recindex 的 img 标签（src 未替换成功的）
        int removedImgTags = 0;
        Pattern brokenImgPattern = Pattern.compile("(?i)<img[^>]*recindex=\"\\d+\"[^>]*>");
        Matcher brokenMatcher = brokenImgPattern.matcher(result);
        while (brokenMatcher.find()) {
            removedImgTags++;
            String ctx = result.substring(brokenMatcher.start(), brokenMatcher.end());
            android.util.Log.w("MobiParser", "  BROKEN img tag #" + removedImgTags + ": " + ctx);
        }
        result = result.replaceAll("(?i)<img[^>]*recindex=\"\\d+\"[^>]*>", "");
        result = result.replaceAll("(?i)recindex=\"\\d+\"", "");

        if (residualCount > 0 || removedImgTags > 0) {
            android.util.Log.w("MobiParser", "Post-cleanup: removed " + removedImgTags
                    + " broken img tags, " + residualCount + " residual recindex attrs");
        }

        android.util.Log.d("MobiParser", "Images replaced: " + replacedCount
                + (unknownCount > 0 ? " (" + unknownCount + " unknown)" : ""));
        return result;
    }

    /** 安全地将字节转为 ASCII 字符串（不抛异常） */
    private static String safeAscii(byte[] data, int offset, int len) {
        try {
            return new String(data, offset, len, java.nio.charset.StandardCharsets.US_ASCII);
        } catch (Exception e) {
            return "?";
        }
    }

    /**
     * 根据文件头魔数检测图片格式
     */
    private static String detectImageFormat(byte[] data) {
        if (data.length < 4) return null;
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) return "jpg";
        if (data[0] == (byte) 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') return "png";
        if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F') return "gif";
        if (data[0] == 'B' && data[1] == 'M') return "bmp";
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F') return "webp";
        return null;
    }

    /** 检测前 4 字节是否为已知图片格式的魔数 */
    private static boolean isImageMagic(byte[] data) {
        return detectImageFormat(data) != null;
    }

    /** 十六进制 dump：每字节以空格分隔的两位十六进制 */
    private static String hexDump(byte[] data, int offset, int len) {
        if (data == null) return "null";
        StringBuilder sb = new StringBuilder();
        int end = Math.min(offset + len, data.length);
        for (int i = offset; i < end; i++) {
            if (i > offset) sb.append(' ');
            sb.append(String.format("%02X", data[i] & 0xFF));
        }
        return sb.toString();
    }

    /** 将字节数组前 n 个字节转为可读字符串（可打印 ASCII 直接显示，否则显示十六进制） */
    private static String previewBytes(byte[] data, int n) {
        if (data == null) return "null";
        int len = Math.min(n, data.length);
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < len; i++) {
            int b = data[i] & 0xFF;
            if (b >= 32 && b < 127) {
                sb.append((char) b);
            } else {
                sb.append(String.format("\\x%02X", b));
            }
        }
        sb.append("]");
        return sb.toString();
    }

    /** 安全读取 4 字节 Big-Endian int，偏移超出范围时返回 0 */
    private static int safeReadInt(byte[] data, int offset) {
        if (offset < 0 || offset + 4 > data.length) return 0;
        return readIntBE(data, offset);
    }

    /** 读取 4 字节 Big-Endian int */
    private static int readIntBE(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
                | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    private static java.nio.charset.Charset getCharset(int textEncoding) {
        switch (textEncoding) {
            case 65001:
                return StandardCharsets.UTF_8;
            case 1252:
                try {
                    return java.nio.charset.Charset.forName("windows-1252");
                } catch (Exception e) {
                    return StandardCharsets.ISO_8859_1;
                }
            case 932:
                try {
                    return java.nio.charset.Charset.forName("Shift_JIS");
                } catch (Exception e) {
                    return StandardCharsets.UTF_8;
                }
            default:
                return StandardCharsets.UTF_8;
        }
    }
}
