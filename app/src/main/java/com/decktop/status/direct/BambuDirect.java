package com.decktop.status.direct;

import android.content.Context;

import com.decktop.status.Prefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Map;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;

/**
 * 拓竹 A1 MQTT 直连采集（移植自 aggregator _BamMqtt，改为短连接一次性查询）：
 * 连接 → 认证（用户名 bblp/bblb 轮换，A1 实测拒 bblb 社区文档）→
 * 订阅 report → 发 pushall → 收一包全量 report 即断开。
 *
 * 已踩坑纪律（README 踩坑 11-13）：
 * - 每条报文体必须消费（含 CONNACK/SUBACK），否则字节流失步
 * - report 字段直接挂 print 下，无 print_status 嵌套
 * - A1 仅容忍 1 条 MQTT 局域网连接（与 NAS aggregator/Bambu Studio 互踢）
 */
public final class BambuDirect {

    private static final int CONNECT_TIMEOUT = 10_000;
    private static final int READ_TIMEOUT = 8_000;
    private static final String[] USERS = {"bblp", "bblb"};
    private static final int[][] PORT_MODES = {{8883, 1}, {1883, 0}};  // [端口, TLS?]

    private static final Map<String, String> STATE_TEXT = new HashMap<>();

    static {
        STATE_TEXT.put("IDLE", "空闲");
        STATE_TEXT.put("PREPARE", "准备中");
        STATE_TEXT.put("SLICING", "切片中");
        STATE_TEXT.put("RUNNING", "打印中");
        STATE_TEXT.put("PAUSE", "已暂停");
        STATE_TEXT.put("FINISH", "打印完成");
        STATE_TEXT.put("FAILED", "打印失败");
    }

    private BambuDirect() {}

    public static JSONObject fetch(Context ctx) throws Exception {
        String host = Prefs.bambuHost(ctx);
        String sn = Prefs.bambuSn(ctx);
        String code = Prefs.bambuCode(ctx);
        if (host.isEmpty() || sn.isEmpty() || code.isEmpty()) {
            throw new Exception("未配置拓竹（需 IP、序列号、访问码）");
        }
        String reportTopic = "device/" + sn + "/report";

        Exception lastErr = null;
        for (int[] pm : PORT_MODES) {
            try {
                JSONObject report = query(host, pm[0], pm[1] == 1, sn, code, reportTopic);
                return toGroup(report, true);
            } catch (AuthRejectedException e) {
                throw e;  // 认证被拒换端口也没用，直接上抛
            } catch (Exception e) {
                lastErr = e;  // 连接失败/超时 → 换另一端口模式重试
            }
        }
        throw lastErr != null ? lastErr : new Exception("打印机连接失败");
    }

    /** 单次会话：返回 print 节点 JSON。 */
    private static JSONObject query(String host, int port, boolean tls, String sn,
                                    String code, String reportTopic) throws Exception {
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT);
        Socket sock = tls ? wrapTls(raw, host, port) : raw;
        try {
            sock.setSoTimeout(READ_TIMEOUT);
            InputStream in = sock.getInputStream();
            OutputStream out = sock.getOutputStream();

            // 认证：bblp 优先，被拒轮换 bblb
            String lastRc = "?";
            JSONObject print = null;
            boolean authed = false;
            for (String user : USERS) {
                out.write(mqConnect("decktop-app-" + System.currentTimeMillis(), user, code));
                out.flush();
                int[] head = readHeader(in);
                byte[] ack = readN(in, head[1]);
                if ((head[0] >> 4) == 2 && ack.length >= 2 && (ack[1] & 0xFF) == 0) {
                    authed = true;
                    break;
                }
                lastRc = ack.length > 1 ? String.valueOf(ack[1] & 0xFF) : "?";
            }
            if (!authed) {
                throw new AuthRejectedException("打印机拒绝认证（rc=" + lastRc
                        + "）：请检查访问码与局域网模式");
            }

            // 订阅 report + 请求全量推送
            out.write(mqSubscribe(1, reportTopic));
            out.write(mqPublish("device/" + sn + "/request",
                    "{\"pushing\":{\"sequence_id\":\"1\",\"command\":\"pushall\"}}"));
            out.flush();

            // 收报文直到 report（其他报文丢弃但必须读完整）
            long deadline = System.currentTimeMillis() + READ_TIMEOUT;
            while (System.currentTimeMillis() < deadline) {
                int[] h = readHeader(in);
                byte[] body = readN(in, h[1]);
                if ((h[0] >> 4) != 3) continue;  // 只关心 PUBLISH
                // PUBLISH body: topic 字符串 + (QoS>0 时 packet id) + payload
                int tlen = ((body[0] & 0xFF) << 8) | (body[1] & 0xFF);
                String topic = new String(body, 2, tlen, StandardCharsets.UTF_8);
                if (!reportTopic.equals(topic)) continue;
                int qos = (h[0] >> 1) & 3;
                int off = 2 + tlen + (qos > 0 ? 2 : 0);
                JSONObject msg = new JSONObject(new String(body, off,
                        body.length - off, StandardCharsets.UTF_8));
                JSONObject p = msg.optJSONObject("print");
                if (p != null) return p;
            }
            throw new Exception("打印机未上报数据（pushall 无响应）");
        } finally {
            try {
                sock.getOutputStream().write(new byte[]{(byte) 0xE0, 0x00});  // DISCONNECT
                sock.getOutputStream().flush();
            } catch (Exception ignored) {
            }
            try {
                sock.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** 8883 是自签 TLS：信任所有证书。 */
    private static Socket wrapTls(Socket raw, String host, int port) throws Exception {
        SSLContext sc = SSLContext.getInstance("TLS");
        sc.init(null, new X509TrustManager[]{new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) {}

            public void checkServerTrusted(X509Certificate[] chain, String authType) {}

            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        }}, new SecureRandom());
        SSLSocketFactory f = sc.getSocketFactory();
        SSLSocket s = (SSLSocket) f.createSocket(raw, host, port, true);
        s.startHandshake();
        return s;
    }

    // ---------- MQTT 3.1.1 报文 ----------

    private static byte[] mqRemaining(int n) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        while (true) {
            byte b = (byte) (n % 128);
            n /= 128;
            if (n > 0) b |= (byte) 0x80;
            o.write(b);
            if (n == 0) return o.toByteArray();
        }
    }

    private static byte[] mqPkt(int first, byte[] body) {
        byte[] rem = mqRemaining(body.length);
        byte[] o = new byte[1 + rem.length + body.length];
        o[0] = (byte) first;
        System.arraycopy(rem, 0, o, 1, rem.length);
        System.arraycopy(body, 0, o, 1 + rem.length, body.length);
        return o;
    }

    private static byte[] mqConnect(String clientId, String user, String pwd) {
        byte[] vh = concat(concat(concat(str16("MQTT"),
                        new byte[]{4, (byte) 0xC2, 0, 60}), str16(clientId)),
                concat(str16(user), str16(pwd)));
        return mqPkt(0x10, vh);
    }

    private static byte[] mqSubscribe(int pktId, String topic) {
        byte[] id = {(byte) (pktId >> 8), (byte) pktId};
        byte[] t = str16(topic);
        return mqPkt(0x82, concat(concat(id, t), new byte[]{0}));
    }

    private static byte[] mqPublish(String topic, String payload) {
        return mqPkt(0x30, concat(str16(topic), payload.getBytes(StandardCharsets.UTF_8)));
    }

    /** 2 字节长度前缀字符串。 */
    private static byte[] str16(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        byte[] o = new byte[2 + b.length];
        o[0] = (byte) (b.length >> 8);
        o[1] = (byte) b.length;
        System.arraycopy(b, 0, o, 2, b.length);
        return o;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] o = new byte[a.length + b.length];
        System.arraycopy(a, 0, o, 0, a.length);
        System.arraycopy(b, 0, o, a.length, b.length);
        return o;
    }

    /** 读固定字节数；流断抛异常。 */
    private static byte[] readN(InputStream in, int n) throws Exception {
        byte[] buf = new byte[n];
        int got = 0;
        while (got < n) {
            int r = in.read(buf, got, n - got);
            if (r < 0) throw new Exception("打印机关闭了连接");
            got += r;
        }
        return buf;
    }

    /** 读 MQTT fixed header：首字节 + remaining length（1-4 字节变长）。 */
    private static int[] readHeader(InputStream in) throws Exception {
        int b1 = in.read() & 0xFF;
        if (b1 < 0) throw new Exception("打印机关闭了连接");
        int n = 0, mult = 1;
        for (int i = 0; i < 4; i++) {
            int b = in.read();
            if (b < 0) throw new Exception("打印机关闭了连接");
            n += (b & 0x7F) * mult;
            mult *= 128;
            if ((b & 0x80) == 0) break;
        }
        return new int[]{b1, n};
    }

    // ---------- print 节点 → bambu group ----------

    private static JSONObject toGroup(JSONObject p, boolean online) throws Exception {
        String state = p.optString("gcode_state", null);
        String stateText = state != null ? STATE_TEXT.getOrDefault(state, state) : "未知";
        Double progress = optRound1(p, "mc_percent");
        Integer remaining = optInt(p, "mc_remaining_time");
        if (remaining == null || remaining <= 0) remaining = null;
        JSONArray hms = p.optJSONArray("hms");

        JSONObject b = new JSONObject();
        b.put("online", online);
        b.put("state", state);
        b.put("state_text", stateText);
        b.put("job", p.has("subtask_name") && !p.isNull("subtask_name")
                ? p.optString("subtask_name") : null);
        b.put("progress", progress);
        b.put("layer", optInt(p, "layer_num"));
        b.put("layers", optInt(p, "total_layer_num"));
        b.put("remaining_min", remaining);
        b.put("nozzle_temp", optRound1(p, "nozzle_temper"));
        b.put("nozzle_target", optRound1(p, "nozzle_target_temper"));
        b.put("bed_temp", optRound1(p, "bed_temper"));
        b.put("bed_target", optRound1(p, "bed_target_temper"));
        b.put("hms_count", hms == null ? 0 : hms.length());
        b.put("ok", true);
        b.put("stale", false);
        b.put("error", (Object) null);
        return b;
    }

    private static Double optRound1(JSONObject o, String k) {
        if (!o.has(k) || o.isNull(k)) return null;
        try {
            return Math.round(o.getDouble(k) * 10) / 10.0;
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer optInt(JSONObject o, String k) {
        if (!o.has(k) || o.isNull(k)) return null;
        try {
            return (int) Math.round(o.getDouble(k));
        } catch (Exception e) {
            return null;
        }
    }

    private static class AuthRejectedException extends Exception {
        AuthRejectedException(String msg) {
            super(msg);
        }
    }
}
