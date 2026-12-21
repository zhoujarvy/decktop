package com.decktop.status.direct;

import android.content.Context;

import com.decktop.status.Prefs;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 飞牛 FNOS-API 直连采集（移植自 aggregator fetch_nas）。
 * 产出与 aggregator /status 的 nas group 同构 JSON。
 */
public final class NasDirect {

    private NasDirect() {}

    public static JSONObject fetch(Context ctx) throws Exception {
        String base = Prefs.nasBase(ctx);
        if (base.isEmpty()) throw new Exception("未配置飞牛 NAS 地址");
        String token = Prefs.nasToken(ctx);
        if (token.isEmpty()) throw new Exception("未配置飞牛 NAS Token");
        // 双地址：内网主地址失败自动切穿透备用地址
        String[] urls = {base, Prefs.nasBase2(ctx)};

        // CPU
        JSONObject cpuObj = Http.getJsonAny(url(urls, "/api/monitor/cpu"), token, 8000);
        JSONObject cpuNode = cpuObj.optJSONObject("data");
        JSONObject cpu = cpuNode == null ? null : cpuNode.optJSONObject("cpu");
        JSONObject busy = cpu == null ? null : cpu.optJSONObject("busy");
        Double cpuPct = round1(busy == null ? null : optDouble(busy, "all"));

        // 内存
        JSONObject memObj = Http.getJsonAny(url(urls, "/api/monitor/memory"), token, 8000);
        JSONObject memNode = memObj.optJSONObject("data");
        JSONObject memRaw = memNode == null ? null : memNode.optJSONObject("mem");
        Double total = memRaw == null ? null : optDouble(memRaw, "total");
        Double used = memRaw == null ? null : optDouble(memRaw, "used");
        Double memPct = null;
        if (total != null && total > 0 && used != null) {
            memPct = Math.round(used / total * 1000) / 10.0;
        }

        // 存储卷（data.array[]：fssize=总量 frsize=空闲）
        JSONObject overview = Http.getJsonAny(url(urls, "/api/storage/overview"), token, 10000);
        JSONObject ovData = overview.optJSONObject("data");
        JSONArray vols = ovData == null ? null : ovData.optJSONArray("array");
        JSONArray storage = new JSONArray();
        if (vols != null) {
            for (int i = 0; i < vols.length() && i < 3; i++) {
                JSONObject v = vols.optJSONObject(i);
                if (v == null) continue;
                double vTotal = optDouble(v, "fssize") != null ? optDouble(v, "fssize") : 0;
                double vFree = optDouble(v, "frsize") != null ? optDouble(v, "frsize") : 0;
                double vUsed = Math.max(0, vTotal - vFree);
                double vPct = vTotal > 0 ? Math.round(vUsed / vTotal * 1000) / 10.0 : 0;
                JSONObject s = new JSONObject();
                s.put("name", v.has("mountpoint") && !v.isNull("mountpoint")
                        ? v.optString("mountpoint") : "卷");
                s.put("used_pct", vPct);
                s.put("used_text", fmtBytes(vUsed));
                s.put("total_text", fmtBytes(vTotal));
                storage.put(s);
            }
        }

        // 容器（docker API 风格：Names[0] 带 / 前缀，State=="running"）
        JSONObject lst = Http.getJsonAny(url(urls, "/api/docker/container/ls"), token, 10000);
        JSONArray clist = lst.optJSONArray("data");
        if (clist == null) clist = new JSONArray();
        JSONArray containers = new JSONArray();
        int running = 0;
        for (int i = 0; i < clist.length() && i < 12; i++) {
            JSONObject c = clist.optJSONObject(i);
            if (c == null) continue;
            JSONObject cc = new JSONObject();
            cc.put("name", containerName(c));
            boolean run = "running".equals(c.optString("State"));
            cc.put("running", run);
            if (run) running++;
            containers.put(cc);
        }

        JSONObject n = new JSONObject();
        n.put("online", true);
        n.put("cpu", cpuPct);
        n.put("cpu_text", cpuPct == null ? null : stripZero(cpuPct) + "%");
        n.put("mem", memPct);
        n.put("mem_text", memPct == null ? null : stripZero(memPct) + "%");
        n.put("containers_running", running);
        n.put("containers_total", containers.length());
        n.put("storage", storage);
        n.put("containers", containers);
        n.put("ok", true);
        n.put("stale", false);
        n.put("error", (Object) null);
        return n;
    }

    /** 双基地址 + 路径 → 双 URL 数组。 */
    private static String[] url(String[] bases, String path) {
        return new String[]{bases[0] + path, bases[1] + path};
    }

    private static String containerName(JSONObject c) {
        JSONArray names = c.optJSONArray("Names");
        String v = null;
        if (names != null && names.length() > 0) v = names.optString(0, null);
        if (v == null || v.isEmpty()) v = c.optString("Id", "?");
        while (v.startsWith("/")) v = v.substring(1);
        return v;
    }

    /** 字节量文本（B/KB/MB/GB/TB 自适应精度，照 aggregator fmt_bytes）。 */
    static String fmtBytes(double n) {
        if (n < 0) return "--";
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        int i = 0;
        while (n >= 1024 && i < units.length - 1) {
            n /= 1024;
            i++;
        }
        String num = (n >= 100 || i == 0)
                ? String.valueOf((long) n)
                : String.format(java.util.Locale.getDefault(), "%.1f", n);
        return num + " " + units[i];
    }

    private static Double optDouble(JSONObject o, String k) {
        if (o == null || !o.has(k) || o.isNull(k)) return null;
        try {
            return o.getDouble(k);
        } catch (Exception e) {
            return null;
        }
    }

    static Double round1(Double v) {
        return v == null ? null : Math.round(v * 10) / 10.0;
    }

    static String stripZero(double v) {
        if (v == Math.floor(v)) return String.valueOf((long) v);
        return String.valueOf(Math.round(v * 10) / 10.0);
    }
}
