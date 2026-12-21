package com.decktop.status.direct;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 直连采集共用的 HTTP GET JSON 工具。 */
public final class Http {

    private Http() {}

    /** GET JSON；bearer 非空时带 Authorization；失败抛人读异常。 */
    public static JSONObject getJson(String url, String bearer, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            if (bearer != null && !bearer.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + bearer);
            }
            conn.setRequestProperty("Accept", "application/json");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            int code = conn.getResponseCode();
            if (code == 401) throw new Exception("鉴权失败（401）");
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

    /**
     * 双地址 failover：依序尝试非空 url；连接失败/超时切下一个（如 内网 IP → Tailscale 穿透）；
     * HTTP 4xx（鉴权等业务错）直接上抛——换地址也一样错，不浪费时间。
     */
    public static JSONObject getJsonAny(String[] urls, String bearer, int timeoutMs)
            throws Exception {
        Exception last = null;
        for (String url : urls) {
            if (url == null || url.isEmpty()) continue;
            try {
                return getJson(url, bearer, timeoutMs);
            } catch (Exception e) {
                String m = e.getMessage() == null ? "" : e.getMessage();
                if (m.contains("401") || m.startsWith("HTTP 4")) throw e;
                last = e;
            }
        }
        throw last != null ? last : new Exception("未配置可用地址");
    }
}
