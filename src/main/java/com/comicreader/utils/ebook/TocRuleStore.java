package com.comicreader.utils.ebook;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 自定义目录规则的存取：按**单本**存（key = 书路径的 hash，与
 * {@link EbookSettings} 的单本覆盖同一套 hash 口径），SP 复用电子书设置的
 * {@code ebook_settings}。
 *
 * <p>目录格式基本是每本书的事（同站点导出才一致），所以不做「全局规则」——
 * 一本书设一次，恢复默认即删除记录、回到 TxtParser 的内置正则。</p>
 *
 * <p>★每本书存**两条**：正向自定义规则（{@code tocRule_}）与排除规则（{@code tocRuleEx_}），
 * 互相独立 —— 可以只设排除（把误匹配的年月日行踢掉）而不配正向规则。</p>
 */
public final class TocRuleStore {

    private static final String SP = "ebook_settings";
    private static final String KEY_PREFIX = "tocRule_";
    private static final String KEY_EX_PREFIX = "tocRuleEx_";

    private TocRuleStore() {
    }

    /** 取本书自定义规则；null = 未设置（用内置规则）。 */
    public static String load(Context ctx, String path) {
        if (ctx == null || path == null) return null;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
            String v = sp.getString(KEY_PREFIX + hash(path), null);
            return (v == null || v.trim().isEmpty()) ? null : v;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 取本书排除规则；null = 未设置。 */
    public static String loadExclude(Context ctx, String path) {
        if (ctx == null || path == null) return null;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
            String v = sp.getString(KEY_EX_PREFIX + hash(path), null);
            return (v == null || v.trim().isEmpty()) ? null : v;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static void save(Context ctx, String path, String regex) {
        save(ctx, path, regex, null);
    }

    /**
     * 保存正向规则与排除规则：**互相独立**，各自的空串/null = 删除对应记录
     * （只填排除、不填正向也是合法状态）。
     */
    public static void save(Context ctx, String path, String regex, String excludeRegex) {
        if (ctx == null || path == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
            SharedPreferences.Editor ed = sp.edit();
            if (regex == null || regex.trim().isEmpty()) {
                ed.remove(KEY_PREFIX + hash(path));
            } else {
                ed.putString(KEY_PREFIX + hash(path), regex);
            }
            if (excludeRegex == null || excludeRegex.trim().isEmpty()) {
                ed.remove(KEY_EX_PREFIX + hash(path));
            } else {
                ed.putString(KEY_EX_PREFIX + hash(path), excludeRegex);
            }
            ed.apply();
        } catch (Exception ignored) {
        }
    }

    /** 恢复默认：删除两条记录（正向 + 排除），回到 TxtParser 内置 CHAPTER。 */
    public static void clear(Context ctx, String path) {
        if (ctx == null || path == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE);
            sp.edit().remove(KEY_PREFIX + hash(path)).remove(KEY_EX_PREFIX + hash(path)).apply();
        } catch (Exception ignored) {
        }
    }

    private static String hash(String s) {
        return Integer.toHexString(s == null ? 0 : s.hashCode());
    }
}
