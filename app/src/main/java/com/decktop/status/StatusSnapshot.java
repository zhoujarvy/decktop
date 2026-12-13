package com.decktop.status;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** aggregator /status 的数据模型，APP 与 Widget 共用。 */
public final class StatusSnapshot {

    public final long ts;
    public final Glm glm;
    public final Nas nas;
    public final Bambu bambu;

    private StatusSnapshot(long ts, Glm glm, Nas nas, Bambu bambu) {
        this.ts = ts;
        this.glm = glm;
        this.nas = nas;
        this.bambu = bambu;
    }

    public static StatusSnapshot fromJson(JSONObject o) {
        if (o == null) return null;
        return new StatusSnapshot(
                optLong(o, "ts"),
                Glm.parse(o.optJSONObject("glm")),
                Nas.parse(o.optJSONObject("nas")),
                Bambu.parse(o.optJSONObject("bambu")));
    }

    // ---------- 解析工具 ----------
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

    private static String optStr(JSONObject o, String k) {
        if (o == null || !o.has(k) || o.isNull(k)) return null;
        String s = o.optString(k, null);
        return (s == null || s.isEmpty() || "null".equals(s)) ? null : s;
    }

    private static boolean optBool(JSONObject o, String k) {
        return o != null && o.optBoolean(k, false);
    }

    // ---------- GLM ----------
    public static final class Glm {
        public Glm() {}

        public Double usedPct;
        public String usedText;
        public Long remaining, usage;
        public Integer resetInMin;
        public String resetText, windowLabel, balanceText;
        public boolean ok, stale;
        public String error;

        static Glm parse(JSONObject o) {
            Glm g = new Glm();
            if (o == null) return g;
            g.usedPct = optDouble(o, "used_pct");
            g.usedText = optStr(o, "used_text");
            g.remaining = optLong(o, "remaining");
            g.usage = optLong(o, "usage");
            g.resetInMin = optInt(o, "reset_in_min");
            g.resetText = optStr(o, "reset_text");
            g.windowLabel = optStr(o, "window_label");
            g.balanceText = optStr(o, "balance_text");
            g.ok = optBool(o, "ok");
            g.stale = optBool(o, "stale");
            g.error = optStr(o, "error");
            return g;
        }
    }

    // ---------- NAS ----------
    public static final class Nas {
        public Nas() {}

        public boolean online;
        public Double cpu, mem;
        public int containersRunning, containersTotal;
        public final List<Volume> storage = new ArrayList<>();
        public final List<Container> containers = new ArrayList<>();
        public boolean ok, stale;
        public String error;

        static Nas parse(JSONObject o) {
            Nas n = new Nas();
            if (o == null) return n;
            n.online = optBool(o, "online");
            n.cpu = optDouble(o, "cpu");
            n.mem = optDouble(o, "mem");
            n.containersRunning = o.optInt("containers_running", 0);
            n.containersTotal = o.optInt("containers_total", 0);
            JSONArray st = o.optJSONArray("storage");
            if (st != null) {
                for (int i = 0; i < st.length() && i < 3; i++) {
                    JSONObject v = st.optJSONObject(i);
                    if (v == null) continue;
                    Volume vol = new Volume();
                    vol.name = optStr(v, "name");
                    vol.usedPct = optDouble(v, "used_pct");
                    vol.usedText = optStr(v, "used_text");
                    vol.totalText = optStr(v, "total_text");
                    n.storage.add(vol);
                }
            }
            JSONArray cs = o.optJSONArray("containers");
            if (cs != null) {
                for (int i = 0; i < cs.length(); i++) {
                    JSONObject c = cs.optJSONObject(i);
                    if (c == null) continue;
                    Container cc = new Container();
                    cc.name = optStr(c, "name");
                    cc.running = c.optBoolean("running", false);
                    n.containers.add(cc);
                }
            }
            n.ok = optBool(o, "ok");
            n.stale = optBool(o, "stale");
            n.error = optStr(o, "error");
            return n;
        }
    }

    public static final class Volume {
        public String name;
        public Double usedPct;
        public String usedText, totalText;
    }

    public static final class Container {
        public String name;
        public boolean running;
    }

    // ---------- 拓竹 ----------
    public static final class Bambu {
        public Bambu() {}

        public boolean online;
        public String state, stateText, job;
        public Double progress;
        public Integer layer, layers, remainingMin;
        public Double nozzleTemp, nozzleTarget, bedTemp, bedTarget;
        public int hmsCount;
        public boolean ok, stale;
        public String error;

        static Bambu parse(JSONObject o) {
            Bambu b = new Bambu();
            if (o == null) return b;
            b.online = optBool(o, "online");
            b.state = optStr(o, "state");
            b.stateText = optStr(o, "state_text");
            b.job = optStr(o, "job");
            b.progress = optDouble(o, "progress");
            b.layer = optInt(o, "layer");
            b.layers = optInt(o, "layers");
            b.remainingMin = optInt(o, "remaining_min");
            b.nozzleTemp = optDouble(o, "nozzle_temp");
            b.nozzleTarget = optDouble(o, "nozzle_target");
            b.bedTemp = optDouble(o, "bed_temp");
            b.bedTarget = optDouble(o, "bed_target");
            b.hmsCount = o.optInt("hms_count", 0);
            b.ok = optBool(o, "ok");
            b.stale = optBool(o, "stale");
            b.error = optStr(o, "error");
            return b;
        }

        public boolean isPrinting() {
            return online && "RUNNING".equals(state);
        }
    }
}
