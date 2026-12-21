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

    /** 聚合服务器穿透备用地址（Tailscale，选填）。 */
    public static String host2(Context ctx) {
        String h = sp(ctx).getString("host2", "").trim();
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        return h;
    }

    /** 备用 base url 组装与主地址一致：带 scheme 原样，裸地址默认 https。 */
    public static String baseUrl2(Context ctx) {
        String h = host2(ctx);
        if (h.isEmpty()) return "";
        if (h.startsWith("http://") || h.startsWith("https://")) return h;
        return "https://" + h;
    }

    public static void setHost2(Context ctx, String v) {
        sp(ctx).edit().putString("host2", v == null ? "" : v.trim()).apply();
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

    // ---------- GLM（直连 open.bigmodel.cn，来源固定） ----------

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

    /** 飞牛 FNOS-API 穿透备用地址（Tailscale，选填）；裸地址默认 http://（与主地址一致）。 */
    public static String nasBase2(Context ctx) {
        String h = sp(ctx).getString("nas_base2", "").trim();
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        if (h.isEmpty()) return "";
        if (h.startsWith("http://") || h.startsWith("https://")) return h;
        return "http://" + h;
    }

    public static void setNasBase2(Context ctx, String v) {
        sp(ctx).edit().putString("nas_base2", v == null ? "" : v.trim()).apply();
    }

    public static String nasToken(Context ctx) {
        return sp(ctx).getString("nas_token", "").trim();
    }

    public static void setNasToken(Context ctx, String v) {
        sp(ctx).edit().putString("nas_token", v == null ? "" : v.trim()).apply();
    }
}
