package com.decktop.status;

import android.content.Context;

import com.decktop.status.direct.DirectFetcher;
import com.decktop.status.direct.Http;

import org.json.JSONObject;

/**
 * 快照入口：按数据源模式分发。
 * 聚合服务器模式 → NAS aggregator /status；
 * 设备直连模式  → DirectFetcher 内嵌采集（同构 JSON）。
 */
public final class Api {

    private Api() {}

    /** 拉取快照；失败抛异常（消息已给人读）。 */
    public static JSONObject fetchStatus(Context ctx) throws Exception {
        if (Prefs.directMode(ctx)) return DirectFetcher.fetchStatus(ctx);
        return fetchAggregator(ctx);
    }

    private static JSONObject fetchAggregator(Context ctx) throws Exception {
        String base = Prefs.baseUrl(ctx);
        if (base.isEmpty()) throw new Exception("未配置服务器地址，请到设置页填写");
        try {
            return Http.getJson(base + "/status", Prefs.token(ctx), 12000);
        } catch (Exception e) {
            if (e.getMessage() != null && e.getMessage().contains("401")) {
                throw new Exception("鉴权失败（401）：请检查 API Token");
            }
            throw e;
        }
    }

    /** 设置页「测试连接」用：成功返回描述文本，失败抛异常。 */
    public static String testConnection(Context ctx) throws Exception {
        if (Prefs.directMode(ctx)) {
            JSONObject o = DirectFetcher.fetchStatus(ctx);
            return "直连测试：" + part(o, "glm", "GLM") + " · " + part(o, "nas", "NAS")
                    + " · " + part(o, "bambu", "打印机");
        }
        JSONObject o = fetchAggregator(ctx);
        boolean glmOk = o.has("glm") && o.getJSONObject("glm").optBoolean("ok");
        boolean nasOk = o.has("nas") && o.getJSONObject("nas").optBoolean("ok");
        boolean bambuOk = o.has("bambu") && o.getJSONObject("bambu").optBoolean("ok");
        return "连接成功 · GLM " + (glmOk ? "正常" : "异常")
                + " / NAS " + (nasOk ? "正常" : "异常")
                + " / 打印机 " + (bambuOk ? "正常" : "异常");
    }

    private static String part(JSONObject o, String key, String label) {
        JSONObject g = o.optJSONObject(key);
        if (g == null) return label + " 未启用";
        if (g.optBoolean("ok")) return label + " 正常";
        String err = g.optString("error", "");
        return label + " 异常" + (err.isEmpty() ? "" : "（" + err + "）");
    }
}
