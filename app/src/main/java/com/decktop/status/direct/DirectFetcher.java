package com.decktop.status.direct;

import android.content.Context;

import com.decktop.status.Prefs;

import org.json.JSONObject;

/**
 * 设备直连模式入口：三路采集 → 与 aggregator /status 同构的 JSON。
 * 单路失败产 {ok:false, error:...} group，不炸整体（与 aggregator group() 语义一致）。
 * 下游 StatusSnapshot.fromJson / 渲染层 / widget 层零改动。
 */
public final class DirectFetcher {

    private DirectFetcher() {}

    public static JSONObject fetchStatus(Context ctx) throws Exception {
        JSONObject out = new JSONObject();
        out.put("ts", System.currentTimeMillis() / 1000);

        JSONObject glm = fetchOne(Prefs.moduleGlm(ctx), "GLM", () -> GlmDirect.fetch(ctx));
        JSONObject nas = fetchOne(Prefs.moduleNas(ctx), "NAS", () -> NasDirect.fetch(ctx));
        JSONObject bambu = fetchOne(Prefs.moduleBambu(ctx), "拓竹", () -> BambuDirect.fetch(ctx));

        out.put("glm", glm);
        out.put("nas", nas);
        out.put("bambu", bambu);
        out.put("ok", glm.optBoolean("ok") || nas.optBoolean("ok") || bambu.optBoolean("ok"));
        return out;
    }

    private interface Fetch {
        JSONObject run() throws Exception;
    }

    private static JSONObject fetchOne(boolean enabled, String label, Fetch f) {
        if (!enabled) return errGroup(label + "模块已关闭");
        try {
            return f.run();
        } catch (Exception e) {
            return errGroup(label + ": " + e.getMessage());
        }
    }

    private static JSONObject errGroup(String msg) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("stale", false);
            o.put("error", msg);
        } catch (Exception ignored) {
        }
        return o;
    }
}
