package com.decktop.status;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 访问 NAS 聚合服务（HTTPS + Bearer）。 */
public final class Api {

    private Api() {}

    /** 拉取 /status 快照；失败抛异常（消息已给人读）。 */
    public static JSONObject fetchStatus(Context ctx) throws Exception {
        String host = Prefs.host(ctx);
        if (host.isEmpty()) throw new Exception("未配置服务器地址");
        String token = Prefs.token(ctx);
        URL url = new URL("https://" + host + "/status");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            if (!token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(12000);
            int code = conn.getResponseCode();
            if (code == 401) throw new Exception("鉴权失败（401）：请检查 API Token");
            if (code != 200) throw new Exception("HTTP " + code);
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            return new JSONObject(sb.toString());
        } finally {
            conn.disconnect();
        }
    }

    /** 设置页「测试连接」用：成功返回描述文本，失败抛异常。 */
    public static String testConnection(Context ctx) throws Exception {
        JSONObject o = fetchStatus(ctx);
        boolean glmOk = o.has("glm") && o.getJSONObject("glm").optBoolean("ok");
        boolean nasOk = o.has("nas") && o.getJSONObject("nas").optBoolean("ok");
        boolean bambuOk = o.has("bambu") && o.getJSONObject("bambu").optBoolean("ok");
        return "连接成功 · GLM " + (glmOk ? "正常" : "异常")
                + " / NAS " + (nasOk ? "正常" : "异常")
                + " / 打印机 " + (bambuOk ? "正常" : "异常");
    }
}
