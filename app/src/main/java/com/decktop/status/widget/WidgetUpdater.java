package com.decktop.status.widget;

import android.app.AlarmManager;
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
        if (!RUNNING.compareAndSet(false, true)) return;
        final Context app = ctx.getApplicationContext();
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
                        renderAll(app, s);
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

    static void renderAll(Context ctx, StatusSnapshot s) {
        renderOverview(ctx, s);
        renderGlm(ctx, s);
        renderNas(ctx, s);
        renderBambu(ctx, s);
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

    private static void push(Context ctx, Class<?> provider, RemoteViews rv) {
        AppWidgetManager wm = AppWidgetManager.getInstance(ctx);
        if (wm != null) wm.updateAppWidget(new ComponentName(ctx, provider), rv);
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

    private static void renderOverview(Context ctx, StatusSnapshot s) {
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

        if (Prefs.moduleBambu(ctx) && s.bambu != null && s.bambu.progress != null) {
            rv.setTextViewText(R.id.w_bambu_pct, Ui.pctText(s.bambu.progress) + "%");
            bar(ctx, rv, R.id.w_bambu_bar, s.bambu.progress,
                    Ui.stateColor(s.bambu.state, s.bambu.online), 5);
        } else {
            rv.setTextViewText(R.id.w_bambu_pct, "--");
            bar(ctx, rv, R.id.w_bambu_bar, null, 0, 5);
        }

        // meta 行：打印机优先
        String meta;
        if (Prefs.moduleBambu(ctx) && s.bambu != null) {
            StatusSnapshot.Bambu b = s.bambu;
            if (!b.online) {
                meta = "打印机离线";
            } else if ("RUNNING".equals(b.state) || "PAUSE".equals(b.state)) {
                meta = (b.stateText != null ? b.stateText : "")
                        + " " + (b.progress != null ? Ui.pctText(b.progress) + "%" : "")
                        + (b.remainingMin != null && b.remainingMin > 0
                        ? " · " + Ui.remainingText(b.remainingMin) : "");
            } else if (b.hmsCount > 0) {
                meta = "HMS 报警 " + b.hmsCount + " 条";
            } else {
                meta = b.stateText != null ? b.stateText : "--";
            }
        } else {
            meta = "打印机模块已禁用";
        }
        rv.setTextViewText(R.id.w_meta, meta);

        push(ctx, OverviewWidget.class, rv);
    }

    // ---------- GLM 2x2 ----------

    private static void renderGlm(Context ctx, StatusSnapshot s) {
        RemoteViews rv = base(ctx, R.layout.widget_glm);
        if (!Prefs.moduleGlm(ctx)) {
            rv.setTextViewText(R.id.w_glm_pct, "已禁用");
            rv.setTextViewText(R.id.w_glm_reset, "在 APP 设置中开启");
            rv.setTextViewText(R.id.w_glm_meta, "");
            bar(ctx, rv, R.id.w_glm_bar, null, 0, 6);
            push(ctx, GlmWidget.class, rv);
            return;
        }
        StatusSnapshot.Glm g = s.glm != null ? s.glm : new StatusSnapshot.Glm();
        int color = g.ok ? Ui.COL_GLM : Ui.COL_OFF;

        rv.setInt(R.id.w_glm_dot, "setColorFilter", color);
        rv.setTextViewText(R.id.w_glm_pct,
                g.usedPct != null ? Ui.pctText(g.usedPct) + "%" : "--%");
        bar(ctx, rv, R.id.w_glm_bar, g.usedPct, Ui.glmColor(g.usedPct), 6);
        rv.setTextViewText(R.id.w_glm_reset, "重置 "
                + (g.resetText != null ? g.resetText : "--:--")
                + (g.resetInMin != null ? " · 剩 " + g.resetInMin + " 分" : ""));
        rv.setTextViewText(R.id.w_glm_meta,
                (g.balanceText != null ? "余额 " + g.balanceText : "")
                + (g.windowLabel != null ? " · " + g.windowLabel : ""));
        push(ctx, GlmWidget.class, rv);
    }

    // ---------- NAS 2x2 ----------

    private static void renderNas(Context ctx, StatusSnapshot s) {
        RemoteViews rv = base(ctx, R.layout.widget_nas);
        if (!Prefs.moduleNas(ctx)) {
            rv.setTextViewText(R.id.w_nas_containers, "模块已禁用");
            rv.setTextViewText(R.id.w_nas_meta, "在 APP 设置中开启");
            rv.setTextViewText(R.id.w_nas_cpu_pct, "--");
            rv.setTextViewText(R.id.w_nas_mem_pct, "--");
            bar(ctx, rv, R.id.w_nas_cpu, null, 0, 5);
            bar(ctx, rv, R.id.w_nas_mem, null, 0, 5);
            push(ctx, NasWidget.class, rv);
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
        StringBuilder vol = new StringBuilder();
        List<StatusSnapshot.Volume> vols = n.storage;
        for (int i = 0; i < vols.size() && i < 2; i++) {
            StatusSnapshot.Volume v = vols.get(i);
            if (v.name != null && v.usedPct != null) {
                if (vol.length() > 0) vol.append(" · ");
                vol.append(v.name.replace("/vol", "盘")).append(" ")
                        .append(Ui.pctText(v.usedPct)).append("%");
            }
        }
        rv.setTextViewText(R.id.w_nas_meta, vol.length() > 0 ? vol.toString()
                : (!n.online ? "NAS 离线" : "--"));
        push(ctx, NasWidget.class, rv);
    }

    // ---------- 拓竹 2x2 ----------

    private static void renderBambu(Context ctx, StatusSnapshot s) {
        RemoteViews rv = base(ctx, R.layout.widget_bambu);
        if (!Prefs.moduleBambu(ctx)) {
            rv.setTextViewText(R.id.w_bambu_badge, "已禁用");
            rv.setTextViewText(R.id.w_bambu_job, "在 APP 设置中开启");
            rv.setTextViewText(R.id.w_bambu_pct, "--");
            rv.setTextViewText(R.id.w_bambu_time, "");
            rv.setTextViewText(R.id.w_bambu_meta, "");
            bar(ctx, rv, R.id.w_bambu_bar, null, 0, 6);
            push(ctx, BambuWidget.class, rv);
            return;
        }
        StatusSnapshot.Bambu b = s.bambu != null ? s.bambu : new StatusSnapshot.Bambu();
        int color = Ui.stateColor(b.state, b.online);

        rv.setTextViewText(R.id.w_bambu_badge,
                (!b.online ? "离线" : (b.stateText != null ? b.stateText : "未知"))
                        + (b.stale ? "·缓存" : ""));
        rv.setTextColor(R.id.w_bambu_badge, color);
        rv.setTextViewText(R.id.w_bambu_job, b.job != null ? b.job : "空闲");
        rv.setTextViewText(R.id.w_bambu_pct,
                b.progress != null ? Ui.pctText(b.progress) + "%" : "--%");
        rv.setTextViewText(R.id.w_bambu_time, "剩 " + Ui.remainingText(b.remainingMin));
        bar(ctx, rv, R.id.w_bambu_bar, b.progress, color, 6);

        String meta = (b.layer != null && b.layers != null)
                ? ("第 " + b.layer + "/" + b.layers + " 层") : "-- 层";
        if (b.nozzleTemp != null) {
            meta += " · 喷头 " + Math.round(b.nozzleTemp) + "°";
        }
        if (b.bedTemp != null) {
            meta += " · 床 " + Math.round(b.bedTemp) + "°";
        }
        rv.setTextViewText(R.id.w_bambu_meta, meta);
        push(ctx, BambuWidget.class, rv);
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
