package com.decktop.status;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** 快照持久化：APP 秒显缓存、Widget 无网兜底。 */
public final class StatusStore {

    private static final String FILE = "status";
    private static final String KEY_RAW = "raw";
    private static final String KEY_TS = "ts";

    private StatusStore() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static void save(Context ctx, JSONObject raw) {
        sp(ctx).edit()
                .putString(KEY_RAW, raw.toString())
                .putLong(KEY_TS, System.currentTimeMillis())
                .apply();
    }

    /** 返回缓存快照，没有则 null。 */
    public static StatusSnapshot load(Context ctx) {
        String raw = sp(ctx).getString(KEY_RAW, null);
        if (raw == null || raw.isEmpty()) return null;
        try {
            return StatusSnapshot.fromJson(new JSONObject(raw));
        } catch (Exception e) {
            return null;
        }
    }
}
