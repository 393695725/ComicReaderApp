package com.comicreader.models.ebook;

import org.json.JSONObject;

public class EbookBookmark {
    public String name;          // 当前页第一行文字（书签主显示），旧书签为空时回退到 chapterTitle
    public String chapterTitle;  // 所属章节名（书签下方小字）
    public long charOffset;
    public String note;
    public long time;

    public EbookBookmark() {
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("name", name == null ? "" : name);
            o.put("chapterTitle", chapterTitle == null ? "" : chapterTitle);
            o.put("charOffset", charOffset);
            o.put("note", note == null ? "" : note);
            o.put("time", time);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static EbookBookmark fromJson(JSONObject o) {
        if (o == null) return null;
        EbookBookmark b = new EbookBookmark();
        b.name = o.optString("name", "");
        b.chapterTitle = o.optString("chapterTitle", "");
        b.charOffset = o.optLong("charOffset", 0);
        b.note = o.optString("note", "");
        b.time = o.optLong("time", 0);
        return b;
    }
}
