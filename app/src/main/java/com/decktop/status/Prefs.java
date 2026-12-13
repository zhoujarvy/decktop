package com.decktop.status;

import android.content.Context;
import android.content.SharedPreferences;

/** 全局配置：服务器地址、令牌、模块开关。 */
public final class Prefs {

    private static final String FILE = "decktop";
    private static final String DEF_HOST = "nas.tailfcbe04.ts.net:8443";

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** host:port，不含协议。若用户误填 https:// 前缀则剥掉。 */
    public static String host(Context ctx) {
        String h = sp(ctx).getString("host", DEF_HOST).trim();
        while (h.startsWith("https://")) h = h.substring(8).trim();
        while (h.startsWith("http://")) h = h.substring(7).trim();
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        return h;
    }

    public static void setHost(Context ctx, String v) {
        sp(ctx).edit().putString("host", v == null ? "" : v.trim()).apply();
    }

    public static String token(Context ctx) {
        return sp(ctx).getString("token", "").trim();
    }

    public static void setToken(Context ctx, String v) {
        sp(ctx).edit().putString("token", v == null ? "" : v.trim()).apply();
    }

    public static boolean moduleGlm(Context ctx) {
        return sp(ctx).getBoolean("mod_glm", true);
    }

    public static boolean moduleNas(Context ctx) {
        return sp(ctx).getBoolean("mod_nas", true);
    }

    public static boolean moduleBambu(Context ctx) {
        return sp(ctx).getBoolean("mod_bambu", true);
    }

    public static void setModules(Context ctx, boolean glm, boolean nas, boolean bambu) {
        sp(ctx).edit()
                .putBoolean("mod_glm", glm)
                .putBoolean("mod_nas", nas)
                .putBoolean("mod_bambu", bambu)
                .apply();
    }
}
