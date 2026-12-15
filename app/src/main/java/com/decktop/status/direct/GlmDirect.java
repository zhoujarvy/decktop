package com.decktop.status.direct;

import android.content.Context;

import com.decktop.status.Prefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * GLM Code Plan 直连采集（移植自 aggregator fetch_glm）。
 * 产出与 aggregator /status 的 glm group 同构 JSON。
 */
public final class GlmDirect {

    private static final String QUOTA_URL =
            "https://open.bigmodel.cn/api/monitor/usage/quota/limit";
    private static final String ACCOUNT_URL =
            "https://open.bigmodel.cn/api/biz/account/query-customer-account-report";

    // 额度池单位：1=天 3=小时 5=月 6=周（与 aggregator/桌面卡片一致）
    private static final long UNIT_MS_DAY = 86_400_000L;
    private static final long[] UNIT_MS = {0, UNIT_MS_DAY, 0, 3_600_000L, 0, 30 * UNIT_MS_DAY, 7 * UNIT_MS_DAY};
    private static final String[] UNIT_LABEL = {"", "天", "", "小时", "", "月", "周"};

    private GlmDirect() {}

    public static JSONObject fetch(Context ctx) throws Exception {
        String key = Prefs.glmKey(ctx);
        if (key.isEmpty()) throw new Exception("未配置 GLM API Key");

        JSONObject quota = Http.getJson(QUOTA_URL, key, 15000);
        JSONObject data = quota.optJSONObject("data");
        JSONArray limits = data == null ? null : data.optJSONArray("limits");
        JSONObject pool = null;
        if (limits != null) {
            for (int i = 0; i < limits.length(); i++) {
                JSONObject it = limits.optJSONObject(i);
                if (it != null && "TOKENS_LIMIT".equals(it.optString("type"))) {
                    pool = it;
                    break;
                }
            }
            if (pool == null) {
                for (int i = 0; i < limits.length(); i++) {
                    JSONObject it = limits.optJSONObject(i);
                    if (it != null && "TIME_LIMIT".equals(it.optString("type"))) {
                        pool = it;
                        break;
                    }
                }
            }
        }
        if (pool == null) throw new Exception("额度接口未返回 TOKENS_LIMIT/TIME_LIMIT");

        Double usedPct = round1(optDouble(pool, "percentage"));
        Long remaining = optLong(pool, "remaining");
        Long usage = optLong(pool, "usage");
        Integer number = optInt(pool, "number");
        int unit = pool.optInt("unit", 0);

        String windowLabel = null;
        if (number != null && unit >= 1 && unit < UNIT_LABEL.length && !UNIT_LABEL[unit].isEmpty()) {
            windowLabel = stripZero(number) + UNIT_LABEL[unit] + "窗口";
        }

        Integer resetInMin = null;
        String resetText = null;
        Double nextReset = optDouble(pool, "nextResetTime");
        if (nextReset != null && nextReset > 1e12) {
            long ms = nextReset.longValue();
            resetInMin = (int) Math.max(0, Math.round((ms - System.currentTimeMillis()) / 60000.0));
            resetText = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(ms));
        }

        // 余额接口失败不影响用量（照 aggregator 语义）
        String balanceText = null;
        try {
            JSONObject account = Http.getJson(ACCOUNT_URL, key, 15000);
            JSONObject ad = account.optJSONObject("data");
            if (ad != null) {
                Double bal = optDouble(ad, "availableBalance");
                if (bal == null) bal = optDouble(ad, "balance");
                if (bal != null) balanceText = String.format(Locale.getDefault(), "¥%.2f", bal);
            }
        } catch (Exception ignored) {
        }

        JSONObject g = new JSONObject();
        g.put("used_pct", usedPct);
        g.put("used_text", usedPct == null ? null : stripZero(usedPct) + "%");
        g.put("remaining", remaining);
        g.put("usage", usage);
        g.put("reset_in_min", resetInMin);
        g.put("reset_text", resetText);
        g.put("window_label", windowLabel);
        g.put("balance_text", balanceText);
        g.put("ok", true);
        g.put("stale", false);
        g.put("error", (Object) null);
        return g;
    }

    // ---------- 工具 ----------

    private static Double optDouble(JSONObject o, String k) {
        if (o == null || !o.has(k) || o.isNull(k)) return null;
        try {
            return o.getDouble(k);
        } catch (Exception e) {
            return null;
        }
    }

    private static Long optLong(JSONObject o, String k) {
        Double d = optDouble(o, k);
        return d == null ? null : Math.round(d);
    }

    private static Integer optInt(JSONObject o, String k) {
        Double d = optDouble(o, k);
        return d == null ? null : (int) Math.round(d);
    }

    private static Double round1(Double v) {
        return v == null ? null : Math.round(v * 10) / 10.0;
    }

    /** %g 风格：整数去尾零，小数留一位。 */
    private static String stripZero(double v) {
        if (v == Math.floor(v)) return String.valueOf((long) v);
        return String.valueOf(Math.round(v * 10) / 10.0);
    }
}
