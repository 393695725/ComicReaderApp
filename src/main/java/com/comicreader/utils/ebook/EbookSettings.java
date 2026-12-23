package com.comicreader.utils.ebook;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONObject;

/**
 * 电子书阅读设置：全局默认 + 单本覆盖。
 * 主题：0 日間白 / 1 夜间黑 / 2 护眼绿 / 3 自定义。
 * 翻页模式：0 连续滚动 / 1 分页翻页。
 * 字体：0 黑体（无衬线） / 1 宋体（衬线） / 2 楷体（内置 TTF）。
 */
public class EbookSettings {

    public int fontSize = 18;            // sp
    public float lineSpacing = 1.6f;      // 行距倍数
    public float paragraphSpacing = 1.0f; // 段距倍数（相对行高）
    public float firstLineIndent = 2.0f;  // 段落首行缩进，单位「字」(em)，0 = 不缩进
    public int fontType = 0;             // 0 黑体 / 1 宋体 / 2 楷体
    public int theme = 0;                // 0 日 / 1 夜 / 2 护眼 / 3 自定义
    public int marginHorizontal = 16;    // dp
    public int marginVertical = 12;      // dp
    public int topOffset = 0;            // dp，阅读画面上方内边距（0=贴顶；正值整体下移，避开系统状态栏）
    public float brightness = -1f;       // -1 跟随系统，否则 0..1
    public int pageMode = 0;             // 0 滚动 / 1 分页
    public boolean keepScreenOn = true;
    public int textAlign = 1;            // 0 左对齐 / 1 两端对齐 / 2 右对齐
    public int autoScrollIntervalMs = 3000; // 分页模式自动翻页间隔(ms)，范围 1000~20000（即 1s~20s 一页）
    public int tapPageTurn = 0;            // 分页模式点击翻页：0 全屏(点即下一页) / 1 左右(左半屏上一页·右半屏下一页) / 2 关闭
    public int customBg = -1;            // 自定义背景色，-1 未设置
    public int customText = -1;          // 自定义文字色，-1 未设置

    // ===== 电子书库（书架列表）设置：仅作用于电子书数据 =====
    // 排序编码：0 名称正序 / 1 名称倒序 / 2 最近阅读在前 / 3 最近阅读在后 / 4 小→大 / 5 大→小。
    // 菜单展示顺序另见 EbookLibraryFragment.SORT_DISPLAY_ORDER（编码是持久化值，不随展示顺序变）。
    // 默认值 = 最近阅读在前（2026-10-08 用户要求，原默认是 0 名称正序）
    public int ebookSort = 2;            // 默认最近阅读在前
    public int shelfSort = 2;            // 默认最近阅读在前
    public boolean night = true;        // true=夜间(深) false=日间(浅)，仅电子书界面
    public int viewSize = 3;             // 网格列数 2/3/4
    public boolean listMode = false;    // true=列表视图（纵向行式），false=宫格
    public static final int EBK_ACCENT_RED = 0xFFE53935; // 电子书主题亮红
    public int accent = EBK_ACCENT_RED;  // 主题色（默认亮红）
    public int bgColor = -1;             // 书架列表自定义背景色，-1 未设置（由主题色派生）
    // ★书架列表（含分组条目、组内列表）自定义文字色，-1 未设置 = 用昼夜内置主/次文字色。
    // 与 accent 分开存：accent 默认是主题亮红（滑动条 / 百分比徽标 / Tab 指示器 / 选中描边用），
    // 一旦拿它当文字色，列表视图的书名与分组名就会整片变红 —— 所以文字色单独记一份。
    public int shelfTextColor = -1;

    private static final String SP = "ebook_settings";
    private static final String KEY_GLOBAL = "global";
    private static final int SCHEMA_VER = 3;  // 带 schema 标记的数据视为当前编码，跳过迁移
    private static final int SORT_NAME_ASC = 0;  // 名称正序（旧默认值）
    private static final int SORT_TIME_DESC = 2; // 最近阅读在前（新默认值）

    public EbookSettings() {
    }

    public static EbookSettings loadGlobal(Context ctx) {
        EbookSettings s = new EbookSettings();
        SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
        String json = sp.getString(KEY_GLOBAL, null);
        int schemaVer = 0;
        if (!TextUtils.isEmpty(json)) {
            try {
                JSONObject o = new JSONObject(json);
                apply(o, s);
                schemaVer = o.optInt("schema", 0);
            } catch (Exception ignored) {
            }
        }
        // ①仅对无 schema 标记的旧数据执行编码迁移；带 schema 的数据跳过，
        // 否则会错误地把用户选的「最近阅读在前(2)/后(3)」「书架名称倒序(1)」重映射掉
        if (schemaVer == 0) {
            // 迁移：旧棕色主题色（0xFF795548）统一改为亮红，去掉棕色选项
            if (s.accent == 0xFF795548) s.accent = EBK_ACCENT_RED;
            // 迁移：旧 4 档 ebookSort(0-3) / 2 档 shelfSort(0-1) 映射到新 6 档编码
            // 旧 ebookSort: 0 名称A→Z / 1 名称Z→A / 2 大小↓ / 3 最近阅读
            if (s.ebookSort == 2) s.ebookSort = 5;       // 旧=大小↓  → 新=按文件从大到小
            else if (s.ebookSort == 3) s.ebookSort = 2;  // 旧=最近阅读 → 新=最近阅读在前
            // 旧 shelfSort: 0 按名称 / 1 按数量(↓)
            if (s.shelfSort == 1) s.shelfSort = 5;       // 旧=按数量  → 新=按数量从大到小
        }
        // ②schema 3：排序默认值由「名称正序(0)」改为「最近阅读在前(2)」。
        // 只把「仍等于旧默认值」的那一项改成新默认值，用户自己选过的其它排序保持不动
        if (schemaVer < 3) {
            if (s.ebookSort == SORT_NAME_ASC) s.ebookSort = SORT_TIME_DESC;
            if (s.shelfSort == SORT_NAME_ASC) s.shelfSort = SORT_TIME_DESC;
        }
        if (schemaVer < SCHEMA_VER) s.saveGlobal(ctx); // 落盘带 schema 标记，下次不再迁移
        if (s.ebookSort < 0 || s.ebookSort > 5) s.ebookSort = SORT_TIME_DESC;
        if (s.shelfSort < 0 || s.shelfSort > 5) s.shelfSort = SORT_TIME_DESC;
        return s;
    }

    public void saveGlobal(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
        try {
            sp.edit().putString(KEY_GLOBAL, toJson(this)).apply();
        } catch (Exception ignored) {
        }
    }

    /** 读取某本书的设置（全局默认 + 单本覆盖合并）。 */
    public static EbookSettings loadForBook(Context ctx, String path) {
        EbookSettings g = loadGlobal(ctx);
        SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
        String json = sp.getString("book_" + hash(path), null);
        if (!TextUtils.isEmpty(json)) {
            try {
                apply(new JSONObject(json), g);
            } catch (Exception ignored) {
            }
        }
        return g;
    }

    public void saveForBook(Context ctx, String path) {
        SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
        try {
            sp.edit().putString("book_" + hash(path), toJson(this)).apply();
        } catch (Exception ignored) {
        }
    }

    private static void apply(JSONObject o, EbookSettings s) {
        s.fontSize = o.optInt("fontSize", s.fontSize);
        s.lineSpacing = (float) o.optDouble("lineSpacing", s.lineSpacing);
        s.paragraphSpacing = (float) o.optDouble("paragraphSpacing", s.paragraphSpacing);
        s.firstLineIndent = (float) o.optDouble("firstLineIndent", s.firstLineIndent);
        s.fontType = o.optInt("fontType", s.fontType);
        s.theme = o.optInt("theme", s.theme);
        s.marginHorizontal = o.optInt("marginHorizontal", s.marginHorizontal);
        s.marginVertical = o.optInt("marginVertical", s.marginVertical);
        s.topOffset = o.optInt("topOffset", s.topOffset);
        s.brightness = (float) o.optDouble("brightness", s.brightness);
        s.pageMode = o.optInt("pageMode", s.pageMode);
        s.keepScreenOn = o.optBoolean("keepScreenOn", s.keepScreenOn);
        s.textAlign = o.optInt("textAlign", s.textAlign);
        s.autoScrollIntervalMs = o.optInt("autoScrollIntervalMs", s.autoScrollIntervalMs);
        s.tapPageTurn = o.optInt("tapPageTurn", s.tapPageTurn);
        s.customBg = o.optInt("customBg", s.customBg);
        s.customText = o.optInt("customText", s.customText);
        s.ebookSort = o.optInt("ebookSort", s.ebookSort);
        s.shelfSort = o.optInt("shelfSort", s.shelfSort);
        s.night = o.optBoolean("night", s.night);
        s.viewSize = o.optInt("viewSize", s.viewSize);
        s.listMode = o.optBoolean("listMode", s.listMode);
        s.accent = o.optInt("accent", s.accent);
        s.bgColor = o.optInt("bgColor", s.bgColor);
        s.shelfTextColor = o.optInt("shelfTextColor", s.shelfTextColor);
    }

    public String toJson(EbookSettings s) {
        JSONObject o = new JSONObject();
        try {
            o.put("fontSize", s.fontSize);
            o.put("lineSpacing", s.lineSpacing);
            o.put("paragraphSpacing", s.paragraphSpacing);
            o.put("firstLineIndent", s.firstLineIndent);
            o.put("fontType", s.fontType);
            o.put("theme", s.theme);
            o.put("marginHorizontal", s.marginHorizontal);
            o.put("marginVertical", s.marginVertical);
            o.put("topOffset", s.topOffset);
            o.put("brightness", s.brightness);
            o.put("pageMode", s.pageMode);
            o.put("keepScreenOn", s.keepScreenOn);
            o.put("textAlign", s.textAlign);
            o.put("autoScrollIntervalMs", s.autoScrollIntervalMs);
            o.put("tapPageTurn", s.tapPageTurn);
            o.put("customBg", s.customBg);
            o.put("customText", s.customText);
            o.put("ebookSort", s.ebookSort);
            o.put("shelfSort", s.shelfSort);
            o.put("night", s.night);
            o.put("viewSize", s.viewSize);
            o.put("listMode", s.listMode);
            o.put("accent", s.accent);
            o.put("bgColor", s.bgColor);
            o.put("shelfTextColor", s.shelfTextColor);
            o.put("schema", SCHEMA_VER);
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    private static String hash(String s) {
        return Integer.toHexString(s == null ? 0 : s.hashCode());
    }
}
