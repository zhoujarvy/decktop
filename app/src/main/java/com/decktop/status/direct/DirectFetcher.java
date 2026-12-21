package com.decktop.status.direct;

import android.content.Context;

import org.json.JSONObject;

/**
 * 直连采集：GLM（open.bigmodel.cn）与飞牛（FNOS-API）。
 * 单路失败产 {ok:false, error:...} group，不炸整体。打印机走 NAS aggregator 中转，不经本类。
 */
public final class DirectFetcher {

    private DirectFetcher() {}

    public interface Fetch {
        JSONObject run() throws Exception;
    }

    public static JSONObject glm(Context ctx) {
        return fetchOne("GLM", () -> GlmDirect.fetch(ctx));
    }

    public static JSONObject nas(Context ctx) {
        return fetchOne("NAS", () -> NasDirect.fetch(ctx));
    }

    static JSONObject fetchOne(String label, Fetch f) {
        try {
            return f.run();
        } catch (Exception e) {
            return errGroupExt(label + ": " + e.getMessage());
        }
    }

    /** 供 Api 组合器使用的公开错误组构造。 */
    public static JSONObject errGroupExt(String msg) {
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
