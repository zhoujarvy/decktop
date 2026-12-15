package com.decktop.status;

import android.content.Context;
import android.content.SharedPreferences;

/** 全局配置：服务器地址、令牌、模块开关。 */
public final class Prefs {

    private static final String FILE = "decktop";

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /**
     * 服务器地址，用户手填（无默认值）。
     * 支持 http:// 前缀（内网明文）或 https:// / 裸 host:port（默认按 https）。
     */
    public static String host(Context ctx) {
        String h = sp(ctx).getString("host", "").trim();
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        return h;
    }

    /** 组装 base url：带 scheme 原样用，裸地址默认 https。 */
    public static String baseUrl(Context ctx) {
        String h = host(ctx);
        if (h.isEmpty()) return "";
        if (h.startsWith("http://") || h.startsWith("https://")) return h;
        return "https://" + h;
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

    /** 打印完成/失败推送通知（默认开）。 */
    public static boolean notiPrint(Context ctx) {
        return sp(ctx).getBoolean("noti_print", true);
    }

    public static void setNotiPrint(Context ctx, boolean v) {
        sp(ctx).edit().putBoolean("noti_print", v).apply();
    }

    // ---------- 数据源模式 ----------
    // aggregator = 聚合服务器（完整体验：拓竹常驻连接/打印通知）
    // direct     = 设备直连（无需服务器，三路内嵌采集）

    public static boolean directMode(Context ctx) {
        return "direct".equals(sp(ctx).getString("mode", "aggregator"));
    }

    public static void setDirectMode(Context ctx, boolean direct) {
        sp(ctx).edit().putString("mode", direct ? "direct" : "aggregator").apply();
    }

    public static String glmKey(Context ctx) {
        return sp(ctx).getString("glm_key", "").trim();
    }

    public static void setGlmKey(Context ctx, String v) {
        sp(ctx).edit().putString("glm_key", v == null ? "" : v.trim()).apply();
    }

    /** 飞牛 FNOS-API 地址；裸地址默认 http://（内网场景，与聚合模式 https 默认相反）。 */
    public static String nasBase(Context ctx) {
        String h = sp(ctx).getString("nas_base", "").trim();
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        if (h.isEmpty()) return "";
        if (h.startsWith("http://") || h.startsWith("https://")) return h;
        return "http://" + h;
    }

    public static void setNasBase(Context ctx, String v) {
        sp(ctx).edit().putString("nas_base", v == null ? "" : v.trim()).apply();
    }

    public static String nasToken(Context ctx) {
        return sp(ctx).getString("nas_token", "").trim();
    }

    public static void setNasToken(Context ctx, String v) {
        sp(ctx).edit().putString("nas_token", v == null ? "" : v.trim()).apply();
    }

    public static String bambuHost(Context ctx) {
        return sp(ctx).getString("bambu_host", "").trim();
    }

    public static void setBambuHost(Context ctx, String v) {
        sp(ctx).edit().putString("bambu_host", v == null ? "" : v.trim()).apply();
    }

    public static String bambuSn(Context ctx) {
        return sp(ctx).getString("bambu_sn", "").trim();
    }

    public static void setBambuSn(Context ctx, String v) {
        sp(ctx).edit().putString("bambu_sn", v == null ? "" : v.trim()).apply();
    }

    public static String bambuCode(Context ctx) {
        return sp(ctx).getString("bambu_code", "").trim();
    }

    public static void setBambuCode(Context ctx, String v) {
        sp(ctx).edit().putString("bambu_code", v == null ? "" : v.trim()).apply();
    }
}
