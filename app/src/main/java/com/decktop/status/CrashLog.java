package com.decktop.status;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 全局崩溃黑匣子：任何线程未捕获异常的堆栈写入本地，下次启动由 MainActivity 弹窗展示。 */
public final class CrashLog {

    private static final String KEY = "last_crash";

    private CrashLog() {}

    public static void install(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                String time = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
                        .format(new Date());
                // commit() 同步落盘：崩溃路径上 apply 可能来不及刷盘
                sp(app).edit().putString(KEY,
                        time + " 线程[" + t.getName() + "]\n" + sw.toString()).commit();
            } catch (Throwable ignored) {
            }
            // 交回系统默认处理（结束进程 + 系统崩溃框），保持正常崩溃语义
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    public static String read(Context ctx) {
        return sp(ctx).getString(KEY, null);
    }

    public static void clear(Context ctx) {
        sp(ctx).edit().remove(KEY).apply();
    }

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences("status", Context.MODE_PRIVATE);
    }
}
