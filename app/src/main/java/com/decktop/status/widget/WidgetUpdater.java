package com.decktop.status.widget;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.widget.RemoteViews;

import com.decktop.status.Api;
import com.decktop.status.MainActivity;
import com.decktop.status.Prefs;
import com.decktop.status.R;
import com.decktop.status.StatusSnapshot;
import com.decktop.status.StatusStore;
import com.decktop.status.Ui;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Widget 刷新核心：拉数据 → 存快照 → 更新全部 4 种 widget → 排下次闹钟。
 * 打印中 5 分钟、空闲 30 分钟。
 */
public final class WidgetUpdater {

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final int RC_ALARM = 1001;
    private static final int RC_OPEN = 1002;

    private WidgetUpdater() {}

    /** 幂等刷新：已在进行则跳过本次。任何异常都被吞掉并记录，绝不杀进程。 */
    public static void updateAll(Context ctx) {
        updateAll(ctx, null, null);
    }

    /**
     * 带 widget 实例 ids 的刷新：push 时对该 provider 额外用 updateAppWidget(ids, rv)
     * 实例级更新（MIUI/HyperOS 桌面对 provider 级更新支持不稳，双通道最可靠）。
     */
    public static void updateAll(Context ctx, Class<?> triggerProvider, int[] triggerIds) {
        if (!RUNNING.compareAndSet(false, true)) return;
        final Context app = ctx.getApplicationContext();
        final Class<?> fProvider = triggerProvider;
        final int[] fIds = triggerIds;
        new Thread(() -> {
            try {
                JSONObject raw = null;
                try {
                    raw = Api.fetchStatus(app);
                } catch (Exception ignored) {
                }
                if (raw != null) StatusStore.save(app, raw);
                StatusSnapshot s = raw != null
                        ? StatusSnapshot.fromJson(raw)
                        : StatusStore.load(app);
                if (s != null) {
                    try {
                        renderAll(app, s, fProvider, fIds);
                        noteWidgetUpdate(app);
                    } catch (Throwable e) {
                        storeWidgetError(app, e);
                    }
                    try {
                        maybeNotifyPrintEvent(app, s);
                    } catch (Throwable e) {
                        storeWidgetError(app, e);
                    }
                    try {
                        scheduleNext(app, s);
                    } catch (Throwable e) {
                        storeWidgetError(app, e);
                    }
                }
            } catch (Throwable e) {
                storeWidgetError(app, e);
            } finally {
                RUNNING.set(false);
            }
        }).start();
    }

    private static void noteWidgetUpdate(Context app) {
        try {
            String t = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
                    .format(new Date());
            app.getSharedPreferences("status", Context.MODE_PRIVATE).edit()
                    .putString("last_widget_update", t).commit();
        } catch (Throwable ignored) {
        }
    }

    /** 打印状态转变通知：进行中 → 完成/失败时发系统通知（点开进 APP）。 */
    private static void maybeNotifyPrintEvent(Context app, StatusSnapshot s) {
        if (!Prefs.notiPrint(app)) return;
        StatusSnapshot.Bambu b = s.bambu;
        if (b == null) return;
        String cur = b.state != null ? b.state : "";
        String prev = app.getSharedPreferences("status", Context.MODE_PRIVATE)
                .getString("bambu_state", null);
        app.getSharedPreferences("status", Context.MODE_PRIVATE).edit()
                .putString("bambu_state", cur).apply();
        if (prev == null || prev.equals(cur)) return;
        boolean wasActive = "RUNNING".equals(prev) || "PAUSE".equals(prev)
                || "PREPARE".equals(prev) || "SLICING".equals(prev);
        if (!wasActive) return;
        String title = null;
        if ("FINISH".equals(cur)) title = "打印完成";
        else if ("FAILED".equals(cur)) title = "打印失败";
        if (title == null) return;

        NotificationManager nm = (NotificationManager) app.getSystemService(
                Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        String channel = "print_status";
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                    channel, "打印状态", NotificationManager.IMPORTANCE_DEFAULT));
        }
        String job = b.job != null ? "「" + b.job + "」" : "";
        String text = title + job + (b.hmsCount > 0
                ? " · HMS 报警 " + b.hmsCount + " 条" : "");
        Intent open = new Intent(app, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(app, RC_OPEN + 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(app, channel)
                : new Notification.Builder(app);
        nb.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("拓竹 A1")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true);
        nm.notify((int) System.currentTimeMillis(), nb.build());
    }

    private static void storeWidgetError(Context app, Throwable e) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(sw));
            app.getSharedPreferences("status", Context.MODE_PRIVATE).edit()
                    .putString("widget_err",
                            "widget 刷新异常: " + e + "\n" + sw.toString())
                    .commit();
        } catch (Throwable ignored) {
        }
    }

    static void renderAll(Context ctx, StatusSnapshot s,
                           Class<?> triggerProvider, int[] triggerIds) {
        renderOverview(ctx, s, triggerProvider, triggerIds);
        renderGlm(ctx, s, triggerProvider, triggerIds);
        renderNas(ctx, s, triggerProvider, triggerIds);
        renderBambu(ctx, s, triggerProvider, triggerIds);
    }

    // ---------- 通用 ----------

    private static RemoteViews base(Context ctx, int layoutId) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), layoutId);
        Intent open = new Intent(ctx, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(ctx, RC_OPEN, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_root, pi);
        return rv;
    }

    /**
     * 多通道 push：provider 级（ComponentName，覆盖该 provider 全部实例）+
     * 逐实例级（自己枚举 ids 推送——不依赖广播触发，部分小米桌面只认实例级更新，
     * 且 HyperOS 拦截广播时 APP 前台仍能主动刷新 widget）。
     */
    private static void push(Context ctx, Class<?> provider, RemoteViews rv,
                             Class<?> triggerProvider, int[] triggerIds) {
        AppWidgetManager wm = AppWidgetManager.getInstance(ctx);
        if (wm == null) return;
        try {
            wm.updateAppWidget(new ComponentName(ctx, provider), rv);
        } catch (Throwable ignored) {
        }
        int[] ids = null;
        try {
            ids = wm.getAppWidgetIds(new ComponentName(ctx, provider));
        } catch (Throwable ignored) {
        }
        if (ids == null || ids.length == 0) {
            ids = (provider == triggerProvider && triggerIds != null) ? triggerIds : null;
        }
        if (ids != null) {
            for (int id : ids) {
                try {
                    wm.updateAppWidget(id, rv);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * 用 ImageView 承载程序生成的进度条位图（RemoteViews 无法给 ProgressBar 动态着色）。
     * 位图固定宽，靠 fitXY 水平拉伸到实际宽度。
     */
    private static void bar(Context ctx, RemoteViews rv, int id, Double pct, int fillColor, int heightDp) {
        float density = ctx.getResources().getDisplayMetrics().density;
        int h = Math.max(2, Math.round(heightDp * density));
        int w = 720;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = h / 2f;
        p.setColor(0x14FFFFFF);
        c.drawRoundRect(new RectF(0, 0, w, h), r, r, p);
        if (pct != null && pct > 0) {
            p.setColor(fillColor);
            float fw = w * (float) Math.max(0, Math.min(100, pct)) / 100f;
            c.drawRoundRect(new RectF(0, 0, fw, h), r, r, p);
        }
        rv.setImageViewBitmap(id, bmp);
    }

    private static String timeText() {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
    }

    // ---------- 概览 4x2 ----------

    private static void renderOverview(Context ctx, StatusSnapshot s,
                                       Class<?> tp, int[] ti) {
        RemoteViews rv = base(ctx, R.layout.widget_overview);
        rv.setTextViewText(R.id.w_time, timeText());

        if (Prefs.moduleGlm(ctx) && s.glm != null && s.glm.usedPct != null) {
            rv.setTextViewText(R.id.w_glm_pct, Ui.pctText(s.glm.usedPct) + "%");
            bar(ctx, rv, R.id.w_glm_bar, s.glm.usedPct, Ui.glmColor(s.glm.usedPct), 5);
        } else {
            rv.setTextViewText(R.id.w_glm_pct, "--");
            bar(ctx, rv, R.id.w_glm_bar, null, 0, 5);
        }

        if (Prefs.moduleNas(ctx) && s.nas != null && s.nas.cpu != null) {
            rv.setTextViewText(R.id.w_nas_pct, Ui.pctText(s.nas.cpu) + "%");
            bar(ctx, rv, R.id.w_nas_bar, s.nas.cpu, Ui.pctColor(s.nas.cpu), 5);
        } else {
            rv.setTextViewText(R.id.w_nas_pct, "--");
            bar(ctx, rv, R.id.w_nas_bar, null, 0, 5);
        }

        Double mem = (Prefs.moduleNas(ctx) && s.nas != null) ? s.nas.mem : null;
        if (mem != null) {
            rv.setTextViewText(R.id.w_ov_mem_pct, Ui.pctText(mem) + "%");
            bar(ctx, rv, R.id.w_ov_mem_bar, mem, Ui.pctColor(mem), 5);
        } else {
            rv.setTextViewText(R.id.w_ov_mem_pct, "--");
            bar(ctx, rv, R.id.w_ov_mem_bar, null, 0, 5);
        }

        if (Prefs.moduleBambu(ctx) && s.bambu != null && s.bambu.progress != null) {
            rv.setTextViewText(R.id.w_bambu_pct, Ui.pctText(s.bambu.progress) + "%");
            bar(ctx, rv, R.id.w_bambu_bar, s.bambu.progress,
                    Ui.stateColor(s.bambu.state, s.bambu.online), 5);
        } else {
            rv.setTextViewText(R.id.w_bambu_pct, "--");
            bar(ctx, rv, R.id.w_bambu_bar, null, 0, 5);
        }

        // meta 行：打印机详情 + GLM 重置/余额
        StringBuilder meta = new StringBuilder();
        if (Prefs.moduleBambu(ctx) && s.bambu != null) {
            StatusSnapshot.Bambu b = s.bambu;
            if (!b.online) {
                meta.append("打印机离线");
            } else if ("RUNNING".equals(b.state) || "PAUSE".equals(b.state)) {
                meta.append(b.stateText != null ? b.stateText : "")
                        .append(b.remainingMin != null && b.remainingMin > 0
                                ? " · 剩 " + Ui.remainingText(b.remainingMin) : "")
                        .append(" · 层 ").append(b.layer != null ? b.layer : "--")
                        .append("/").append(b.layers != null ? b.layers : "--");
            } else if (b.hmsCount > 0) {
                meta.append("HMS 报警 ").append(b.hmsCount).append(" 条");
            } else {
                meta.append(b.stateText != null ? b.stateText : "--");
            }
        } else {
            meta.append("打印机模块已禁用");
        }
        if (Prefs.moduleGlm(ctx) && s.glm != null) {
            if (s.glm.resetText != null) meta.append(" · GLM 重置 ").append(s.glm.resetText);
            if (s.glm.balanceText != null) meta.append(" · ").append(s.glm.balanceText);
        }
        rv.setTextViewText(R.id.w_meta, meta.toString());

        push(ctx, OverviewWidget.class, rv, tp, ti);
    }

    // ---------- GLM 4x2 ----------

    private static void renderGlm(Context ctx, StatusSnapshot s,
                                   Class<?> tp, int[] ti) {
        RemoteViews rv = base(ctx, R.layout.widget_glm);
        if (!Prefs.moduleGlm(ctx)) {
            rv.setTextViewText(R.id.w_glm_pct, "已禁用");
            rv.setTextViewText(R.id.w_glm_reset, "在 APP 设置中开启");
            rv.setTextViewText(R.id.w_glm_min, "");
            rv.setTextViewText(R.id.w_glm_window, "");
            rv.setTextViewText(R.id.w_glm_balance, "");
            rv.setTextViewText(R.id.w_glm_used, "");
            bar(ctx, rv, R.id.w_glm_bar, null, 0, 6);
            bar(ctx, rv, R.id.w_glm_winbar, null, 0, 4);
            push(ctx, GlmWidget.class, rv, tp, ti);
            return;
        }
        StatusSnapshot.Glm g = s.glm != null ? s.glm : new StatusSnapshot.Glm();
        int color = g.ok ? Ui.COL_GLM : Ui.COL_OFF;

        rv.setInt(R.id.w_glm_dot, "setColorFilter", color);
        rv.setTextViewText(R.id.w_glm_pct,
                g.usedPct != null ? Ui.pctText(g.usedPct) + "%" : "--%");
        bar(ctx, rv, R.id.w_glm_bar, g.usedPct, Ui.glmColor(g.usedPct), 6);

        // 窗口流逝进度条（对齐桌面卡片双进度条设计）
        Double elapsed = null;
        double total = MainActivity.windowTotalMin(g.windowLabel);
        if (total > 0 && g.resetInMin != null) {
            elapsed = Math.max(0, Math.min(100, (1 - g.resetInMin / total) * 100));
        }
        bar(ctx, rv, R.id.w_glm_winbar, elapsed, elapsed != null ? Ui.COL_INFO : Ui.COL_OFF, 4);
        rv.setTextViewText(R.id.w_glm_used,
                elapsed != null ? "窗口已过 " + Math.round(elapsed) + "%" : "窗口进度 --");

        rv.setTextViewText(R.id.w_glm_reset, "重置 "
                + (g.resetText != null ? g.resetText : "--:--"));
        rv.setTextViewText(R.id.w_glm_min, g.resetInMin != null
                ? "剩 " + g.resetInMin + " 分" : "");
        rv.setTextViewText(R.id.w_glm_window,
                g.windowLabel != null ? g.windowLabel : "--窗口");
        rv.setTextViewText(R.id.w_glm_balance,
                g.balanceText != null ? "余额 " + g.balanceText : "余额 --");
        rv.setTextViewText(R.id.w_glm_stale, g.stale ? "缓存数据" : "");
        push(ctx, GlmWidget.class, rv, tp, ti);
    }

    // ---------- NAS 4x2 ----------

    private static void renderNas(Context ctx, StatusSnapshot s,
                                   Class<?> tp, int[] ti) {
        RemoteViews rv = base(ctx, R.layout.widget_nas);
        if (!Prefs.moduleNas(ctx)) {
            rv.setTextViewText(R.id.w_nas_containers, "模块已禁用");
            rv.setTextViewText(R.id.w_nas_meta, "在 APP 设置中开启");
            rv.setTextViewText(R.id.w_nas_cpu_pct, "--");
            rv.setTextViewText(R.id.w_nas_mem_pct, "--");
            bar(ctx, rv, R.id.w_nas_cpu, null, 0, 5);
            bar(ctx, rv, R.id.w_nas_mem, null, 0, 5);
            rv.setViewVisibility(R.id.w_nas_v0_row, android.view.View.GONE);
            rv.setViewVisibility(R.id.w_nas_v1_row, android.view.View.GONE);
            push(ctx, NasWidget.class, rv, tp, ti);
            return;
        }
        StatusSnapshot.Nas n = s.nas != null ? s.nas : new StatusSnapshot.Nas();

        int dotColor = !n.online ? Ui.COL_OFF : (n.stale ? Ui.COL_WARN : Ui.COL_OK);
        rv.setInt(R.id.w_nas_dot, "setColorFilter", dotColor);

        if (n.cpu != null) {
            rv.setTextViewText(R.id.w_nas_cpu_pct, Ui.pctText(n.cpu) + "%");
            bar(ctx, rv, R.id.w_nas_cpu, n.cpu, Ui.pctColor(n.cpu), 5);
        } else {
            rv.setTextViewText(R.id.w_nas_cpu_pct, "--");
            bar(ctx, rv, R.id.w_nas_cpu, null, 0, 5);
        }
        if (n.mem != null) {
            rv.setTextViewText(R.id.w_nas_mem_pct, Ui.pctText(n.mem) + "%");
            bar(ctx, rv, R.id.w_nas_mem, n.mem, Ui.pctColor(n.mem), 5);
        } else {
            rv.setTextViewText(R.id.w_nas_mem_pct, "--");
            bar(ctx, rv, R.id.w_nas_mem, null, 0, 5);
        }

        rv.setTextViewText(R.id.w_nas_containers,
                "容器 " + n.containersRunning + " / " + n.containersTotal);

        // 右列卷 0/1 行条
        List<StatusSnapshot.Volume> vols = n.storage;
        for (int i = 0; i < 2; i++) {
            int rowId = i == 0 ? R.id.w_nas_v0_row : R.id.w_nas_v1_row;
            int nameId = i == 0 ? R.id.w_nas_v0_name : R.id.w_nas_v1_name;
            int barId = i == 0 ? R.id.w_nas_v0_bar : R.id.w_nas_v1_bar;
            int pctId = i == 0 ? R.id.w_nas_v0_pct : R.id.w_nas_v1_pct;
            StatusSnapshot.Volume v = i < vols.size() ? vols.get(i) : null;
            if (v == null || v.usedPct == null) {
                rv.setViewVisibility(rowId, android.view.View.GONE);
            } else {
                rv.setViewVisibility(rowId, android.view.View.VISIBLE);
                rv.setTextViewText(nameId,
                        v.name != null ? v.name.replace("/vol", "盘") : "盘" + (i + 1));
                rv.setTextViewText(pctId, Ui.pctText(v.usedPct) + "%");
                bar(ctx, rv, barId, v.usedPct, Ui.pctColor(v.usedPct), 5);
            }
        }

        // meta：第 3 卷起摘要 + 状态
        StringBuilder vol = new StringBuilder();
        for (int i = 2; i < vols.size(); i++) {
            StatusSnapshot.Volume v = vols.get(i);
            if (v.name != null && v.usedPct != null) {
                if (vol.length() > 0) vol.append(" · ");
                vol.append(v.name.replace("/vol", "盘")).append(" ")
                        .append(Ui.pctText(v.usedPct)).append("%");
            }
        }
        if (!n.online) {
            if (vol.length() > 0) vol.append(" · ");
            vol.append("NAS 离线");
        } else if (n.stale) {
            if (vol.length() > 0) vol.append(" · ");
            vol.append("缓存数据");
        } else if (vol.length() == 0) {
            vol.append("在线");
        }
        rv.setTextViewText(R.id.w_nas_meta, vol.toString());
        push(ctx, NasWidget.class, rv, tp, ti);
    }

    // ---------- 拓竹 4x2 ----------

    private static void renderBambu(Context ctx, StatusSnapshot s,
                                     Class<?> tp, int[] ti) {
        RemoteViews rv = base(ctx, R.layout.widget_bambu);
        if (!Prefs.moduleBambu(ctx)) {
            rv.setTextViewText(R.id.w_bambu_badge, "已禁用");
            rv.setTextViewText(R.id.w_bambu_job, "在 APP 设置中开启");
            rv.setTextViewText(R.id.w_bambu_pct, "--");
            rv.setTextViewText(R.id.w_bambu_time, "");
            rv.setTextViewText(R.id.w_bambu_layer, "");
            rv.setTextViewText(R.id.w_bambu_nozzle, "");
            rv.setTextViewText(R.id.w_bambu_bed, "");
            bar(ctx, rv, R.id.w_bambu_bar, null, 0, 6);
            bar(ctx, rv, R.id.w_bambu_nozzle_bar, null, 0, 3);
            bar(ctx, rv, R.id.w_bambu_bed_bar, null, 0, 3);
            push(ctx, BambuWidget.class, rv, tp, ti);
            return;
        }
        StatusSnapshot.Bambu b = s.bambu != null ? s.bambu : new StatusSnapshot.Bambu();
        int color = Ui.stateColor(b.state, b.online);

        rv.setTextViewText(R.id.w_bambu_badge,
                (!b.online ? "离线" : (b.stateText != null ? b.stateText : "未知"))
                        + (b.stale ? "·缓存" : "")
                        + (b.hmsCount > 0 ? " · ⚠" + b.hmsCount : ""));
        rv.setTextColor(R.id.w_bambu_badge, color);
        rv.setTextViewText(R.id.w_bambu_job, b.job != null ? b.job : "空闲");
        rv.setTextViewText(R.id.w_bambu_pct,
                b.progress != null ? Ui.pctText(b.progress) + "%" : "--%");
        rv.setTextViewText(R.id.w_bambu_time, "剩 " + Ui.remainingText(b.remainingMin));
        bar(ctx, rv, R.id.w_bambu_bar, b.progress, color, 6);
        rv.setTextViewText(R.id.w_bambu_layer,
                (b.layer != null ? b.layer : "--") + " / "
                        + (b.layers != null ? b.layers : "--") + " 层");
        rv.setTextViewText(R.id.w_bambu_nozzle, "喷头 "
                + Ui.tempText(b.nozzleTemp, b.nozzleTarget));
        bar(ctx, rv, R.id.w_bambu_nozzle_bar, tempPct(b.nozzleTemp, b.nozzleTarget),
                Ui.hotColor(b.nozzleTemp), 3);
        rv.setTextViewText(R.id.w_bambu_bed, "热床 "
                + Ui.tempText(b.bedTemp, b.bedTarget));
        bar(ctx, rv, R.id.w_bambu_bed_bar, tempPct(b.bedTemp, b.bedTarget),
                Ui.bedColor(b.bedTemp), 3);
        push(ctx, BambuWidget.class, rv, tp, ti);
    }

    /** 温度到达率：cur/target*100；无目标时按是否加热给 100/0。 */
    private static Double tempPct(Double cur, Double target) {
        if (cur == null) return null;
        if (target == null || target <= 0) return cur > 0 ? 100.0 : 0.0;
        return Math.max(0, Math.min(100, cur / target * 100));
    }

    // ---------- 闹钟调度 ----------

    static void scheduleNext(Context ctx, StatusSnapshot s) {
        boolean printing = s.bambu != null && s.bambu.isPrinting();
        scheduleNext(ctx, printing);
    }

    /** 立即重排闹钟（无快照时按空闲间隔）。 */
    public static void poke(Context ctx) {
        scheduleNext(ctx, false);
    }

    private static void scheduleNext(Context ctx, boolean printing) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long at = System.currentTimeMillis() + (printing ? 5L : 30L) * 60_000L;
        PendingIntent pi = alarmIntent(ctx);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    private static PendingIntent alarmIntent(Context ctx) {
        Intent i = new Intent(ctx, AlarmReceiver.class);
        return PendingIntent.getBroadcast(ctx, RC_ALARM, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
