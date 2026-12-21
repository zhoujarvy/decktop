package com.decktop.status;

import android.content.Context;

import com.decktop.status.direct.DirectFetcher;
import com.decktop.status.direct.Http;

import org.json.JSONObject;

/**
 * 快照入口（来源固定）：
 * GLM → 手机直连 open.bigmodel.cn
 * NAS → 手机直连 FNOS-API（内网/穿透双地址自动切换）
 * 打印机 → NAS aggregator 中转（内网/穿透双地址自动切换，常驻 MQTT + 实时通知）
 * 产出 JSON 与 aggregator /status 同构——渲染/widget 层无感。
 */
public final class Api {

    private Api() {}

    /** 拉取快照；失败抛异常（消息已给人读）。 */
    public static JSONObject fetchStatus(Context ctx) throws Exception {
        JSONObject glm = Prefs.moduleGlm(ctx) ? DirectFetcher.glm(ctx) : off();
        JSONObject nas = Prefs.moduleNas(ctx) ? DirectFetcher.nas(ctx) : off();
        JSONObject bambu = Prefs.moduleBambu(ctx) ? bambuViaAgg(ctx) : off();

        JSONObject out = new JSONObject();
        out.put("ts", System.currentTimeMillis() / 1000);
        out.put("glm", glm);
        out.put("nas", nas);
        out.put("bambu", bambu);
        out.put("ok", glm.optBoolean("ok") || nas.optBoolean("ok") || bambu.optBoolean("ok"));
        return out;
    }

    /** 打印机数据经 NAS aggregator（双地址 failover）。 */
    private static JSONObject bambuViaAgg(Context ctx) {
        String base = Prefs.baseUrl(ctx);
        if (base.isEmpty()) return DirectFetcher.errGroupExt("未配置打印机中转地址");
        try {
            JSONObject agg = Http.getJsonAny(
                    new String[]{base + "/status", Prefs.baseUrl2(ctx) + "/status"},
                    Prefs.token(ctx), 12000);
            JSONObject g = agg.optJSONObject("bambu");
            return g != null ? g : DirectFetcher.errGroupExt("中转服务未返回打印机数据");
        } catch (Exception e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            if (m.contains("401")) return DirectFetcher.errGroupExt("中转鉴权失败（401）");
            return DirectFetcher.errGroupExt("中转连接失败：" + m);
        }
    }

    private static JSONObject off() {
        return DirectFetcher.errGroupExt("模块已关闭");
    }

    /** 设置页「测试连接」用。 */
    public static String testConnection(Context ctx) throws Exception {
        JSONObject o = fetchStatus(ctx);
        return "GLM " + part(o, "glm") + " · NAS " + part(o, "nas")
                + " · 打印机 " + part(o, "bambu");
    }

    private static String part(JSONObject o, String key) {
        JSONObject g = o.optJSONObject(key);
        if (g == null) return "未启用";
        if (g.optBoolean("ok")) return "正常";
        String err = g.optString("error", "");
        return "异常" + (err.isEmpty() ? "" : "（" + err + "）");
    }
}
