package com.decktop.status;

import android.app.Activity;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView statusText;
    private LinearLayout headerDots;
    private LinearLayout cardGlm, cardNas, cardBambu;

    private boolean refreshing = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Android 13+ 通知运行时权限（打印完成提醒）
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
            }
        }

        statusText = findViewById(R.id.main_status);
        headerDots = findViewById(R.id.header_dots);
        cardGlm = findViewById(R.id.card_glm);
        cardNas = findViewById(R.id.card_nas);
        cardBambu = findViewById(R.id.card_bambu);

        ImageButton refresh = findViewById(R.id.btn_refresh);
        refresh.setOnClickListener(v -> refresh());
        ImageButton settings = findViewById(R.id.btn_settings);
        settings.setOnClickListener(v ->
                startActivity(new android.content.Intent(this, SettingsActivity.class)));

        // 诊断信息合并弹窗：上次崩溃堆栈（黑匣子）+ widget 线程异常，截图发回即可定位
        String crash = CrashLog.read(this);
        String werr = getSharedPreferences("status", MODE_PRIVATE).getString("widget_err", null);
        if (crash != null || werr != null) {
            CrashLog.clear(this);
            getSharedPreferences("status", MODE_PRIVATE).edit().remove("widget_err").apply();
            StringBuilder diag = new StringBuilder();
            if (crash != null) diag.append("== 上次崩溃 ==\n").append(crash);
            if (werr != null) {
                if (diag.length() > 0) diag.append("\n\n");
                diag.append("== widget 刷新异常（已自动恢复）==\n").append(werr);
            }
            String msg = diag.length() > 3000 ? diag.substring(0, 3000) + "…" : diag.toString();
            try {
                new android.app.AlertDialog.Builder(this)
                        .setTitle("诊断信息（请截图反馈）")
                        .setMessage(msg)
                        .setPositiveButton("知道了", null)
                        .show();
            } catch (Throwable ignored) {
            }
        }

        // 先渲染缓存，秒显
        StatusSnapshot cached = StatusStore.load(this);
        if (cached != null) {
            String e = render(cached);
            if (e != null) statusText.setText("渲染异常：" + e);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();  // 从设置页回来时配置可能变了
    }

    private void refresh() {
        if (refreshing) return;
        refreshing = true;
        statusText.setText("正在刷新…");
        new Thread(() -> {
            JSONObject raw = null;
            String err = null;
            try {
                raw = Api.fetchStatus(this);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final JSONObject fRaw = raw;
            final String fErr = err;
            if (fRaw != null) StatusStore.save(this, fRaw);
            final StatusSnapshot snap = fRaw != null
                    ? StatusSnapshot.fromJson(fRaw)
                    : StatusStore.load(this);
            main.post(() -> {
                refreshing = false;
                if (snap != null) {
                    String rerr = render(snap);
                    if (rerr != null) {
                        statusText.setText("渲染异常：" + rerr);
                    } else {
                        String now = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
                        statusText.setText((fRaw == null ? "刷新失败，显示缓存 · " : "更新于 ") + now);
                    }
                    // 带动全部桌面小部件同步刷新（不依赖系统广播，绕过 HyperOS 拦截）
                    if (fRaw != null) {
                        try {
                            com.decktop.status.widget.WidgetUpdater.updateAll(MainActivity.this);
                        } catch (Throwable ignored) {
                        }
                    }
                } else {
                    statusText.setText("连接失败：" + (fErr != null ? fErr : "无缓存数据"));
                    renderEmptyDots();
                }
            });
        }).start();
    }

    // ---------- 渲染 ----------

    /** 渲染快照；返回错误描述（null=正常）。渲染异常不再导致闪退。 */
    private String render(StatusSnapshot s) {
        int visGlm = Prefs.moduleGlm(this) ? View.VISIBLE : View.GONE;
        int visNas = Prefs.moduleNas(this) ? View.VISIBLE : View.GONE;
        int visBam = Prefs.moduleBambu(this) ? View.VISIBLE : View.GONE;
        cardGlm.setVisibility(visGlm);
        cardNas.setVisibility(visNas);
        cardBambu.setVisibility(visBam);

        headerDots.removeAllViews();
        if (visGlm == View.VISIBLE) headerDots.addView(dotCell("GLM", s.glm.ok, s.glm.stale, Ui.COL_GLM));
        if (visNas == View.VISIBLE) headerDots.addView(dotCell("NAS", s.nas.ok, s.nas.stale, Ui.COL_NAS));
        if (visBam == View.VISIBLE) headerDots.addView(dotCell("打印", s.bambu.ok, s.bambu.stale, Ui.COL_BAMBU));

        StringBuilder err = new StringBuilder();
        try {
            renderGlm(s.glm);
        } catch (Exception e) {
            err.append("GLM:").append(e);
        }
        try {
            renderNas(s.nas);
        } catch (Exception e) {
            if (err.length() > 0) err.append(' ');
            err.append("NAS:").append(e);
        }
        try {
            renderBambu(s.bambu);
        } catch (Exception e) {
            if (err.length() > 0) err.append(' ');
            err.append("打印机:").append(e);
        }
        return err.length() > 0 ? err.toString() : null;
    }

    private View dotCell(String label, boolean ok, boolean stale, int modColor) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(14);
        cell.setLayoutParams(lp);

        ImageView dot = new ImageView(this);
        dot.setImageResource(R.drawable.shape_dot);
        int color = !ok ? Ui.COL_OFF : (stale ? Ui.COL_WARN : modColor);
        dot.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(7), dp(7));
        cell.addView(dot, dl);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11);
        tv.setTextColor(color);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tl.leftMargin = dp(5);
        cell.addView(tv, tl);
        return cell;
    }

    private void renderEmptyDots() {
        headerDots.removeAllViews();
        headerDots.addView(dotCell("无数据", false, false, Ui.COL_OFF));
    }

    // ===== GLM =====
    private void renderGlm(StatusSnapshot.Glm g) {
        TextView balance = findViewById(R.id.glm_balance);
        TextView used = findViewById(R.id.glm_used);
        ProgressBar bar = findViewById(R.id.glm_bar);
        TextView quota = findViewById(R.id.glm_quota);
        TextView window = findViewById(R.id.glm_window);
        TextView reset = findViewById(R.id.glm_reset);
        ProgressBar timeBar = findViewById(R.id.glm_time_bar);
        TextView error = findViewById(R.id.glm_error);

        balance.setText(g.balanceText != null ? g.balanceText : "¥ --");
        balance.setTextColor(g.balanceText != null ? Ui.COL_GLM : Ui.COL_OFF);

        int usedColor = Ui.glmColor(g.usedPct);
        if (g.usedPct != null) {
            used.setText(Ui.pctText(g.usedPct) + "%");
            used.setTextColor(usedColor);
            bar.setProgress((int) Math.round(g.usedPct));
        } else {
            used.setText("--%");
            used.setTextColor(Ui.COL_OFF);
            bar.setProgress(0);
        }
        bar.setProgressTintList(Ui.tint(usedColor));

        quota.setText("剩余 " + fmtTokens(g.remaining) + " tokens");
        window.setText(g.windowLabel != null ? g.windowLabel : "未知窗口");

        // 窗口已流逝比例
        double total = windowTotalMin(g.windowLabel);
        Integer elapsed = null;
        if (total > 0 && g.resetInMin != null) {
            elapsed = (int) Math.round(Math.max(0, Math.min(100, (1 - g.resetInMin / total) * 100)));
        }
        timeBar.setProgress(elapsed != null ? elapsed : 0);
        timeBar.setProgressTintList(Ui.tint(elapsed != null ? Ui.COL_INFO : Ui.COL_OFF));

        reset.setText("重置 " + (g.resetText != null ? g.resetText : "--:--")
                + (g.resetInMin != null ? " · 剩 " + g.resetInMin + " 分" : ""));

        showError(error, g.error, g.ok, g.stale);
    }

    /** "5小时窗口" → 总分钟数。Widget 窗口流逝条共用。 */
    public static double windowTotalMin(String label) {
        if (label == null) return 0;
        String digits = label.replaceAll("[^0-9.]", "");
        double n;
        try {
            n = digits.isEmpty() ? 0 : Double.parseDouble(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
        if (n <= 0) return 0;
        if (label.contains("月")) return n * 30 * 1440;
        if (label.contains("周")) return n * 7 * 1440;
        if (label.contains("天")) return n * 1440;
        if (label.contains("小时")) return n * 60;
        return 0;
    }

    private static String fmtTokens(Long v) {
        if (v == null) return "--";
        if (v >= 1_000_000) return String.format(Locale.getDefault(), "%.1fM", v / 1e6);
        if (v >= 10_000) return String.valueOf(v / 1000) + "k";
        return String.valueOf(v);
    }

    // ===== NAS =====
    private void renderNas(StatusSnapshot.Nas n) {
        TextView badge = findViewById(R.id.nas_badge);
        ImageView dot = findViewById(R.id.nas_dot);
        ProgressBar cpuBar = findViewById(R.id.nas_cpu_bar);
        TextView cpuPct = findViewById(R.id.nas_cpu_pct);
        ProgressBar memBar = findViewById(R.id.nas_mem_bar);
        TextView memPct = findViewById(R.id.nas_mem_pct);
        TextView containerCount = findViewById(R.id.nas_container_count);
        GridLayout grid = findViewById(R.id.nas_grid);
        TextView error = findViewById(R.id.nas_error);

        int stateColor = !n.online ? Ui.COL_OFF : (n.stale ? Ui.COL_WARN : Ui.COL_OK);
        dot.setColorFilter(stateColor, PorterDuff.Mode.SRC_IN);
        badge.setText(!n.online ? "离线" : (n.stale ? "缓存" : "在线"));
        badge.setTextColor(stateColor);

        bindMetric(cpuBar, cpuPct, n.cpu);
        bindMetric(memBar, memPct, n.mem);

        // 存储卷 0-2
        List<StatusSnapshot.Volume> vols = n.storage;
        for (int i = 0; i < 3; i++) {
            TextView name = findViewById(getResourceId("vol_name_" + i));
            ProgressBar vbar = findViewById(getResourceId("vol_bar_" + i));
            TextView vtext = findViewById(getResourceId("vol_text_" + i));
            View row = findViewById(getResourceId("vol_row_" + i));
            StatusSnapshot.Volume v = (i < vols.size()) ? vols.get(i) : null;
            if (v == null) {
                row.setVisibility(View.GONE);
            } else {
                row.setVisibility(View.VISIBLE);
                name.setText(v.name != null ? v.name : "--");
                int p = v.usedPct != null ? (int) Math.round(v.usedPct) : 0;
                vbar.setProgress(p);
                vbar.setProgressTintList(Ui.tint(Ui.pctColor(v.usedPct)));
                vtext.setText((v.usedText != null ? v.usedText : "--")
                        + " / " + (v.totalText != null ? v.totalText : "--"));
            }
        }

        containerCount.setText(n.containersRunning + " / " + n.containersTotal + " 运行中");
        containerCount.setTextColor(n.containersRunning == n.containersTotal
                ? Ui.COL_OK : Ui.COL_WARN);

        grid.removeAllViews();
        for (StatusSnapshot.Container c : n.containers) {
            grid.addView(containerCell(c));
        }

        showError(error, n.error, n.ok, n.stale);
    }

    private int getResourceId(String name) {
        return getResources().getIdentifier(name, "id", getPackageName());
    }

    private void bindMetric(ProgressBar bar, TextView text, Double pct) {
        if (pct != null) {
            bar.setProgress((int) Math.round(pct));
            bar.setProgressTintList(Ui.tint(Ui.pctColor(pct)));
            text.setText(Ui.pctText(pct) + "%");
            text.setTextColor(Ui.pctColor(pct));
        } else {
            bar.setProgress(0);
            text.setText("--%");
            text.setTextColor(Ui.COL_OFF);
        }
    }

    private View containerCell(StatusSnapshot.Container c) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER_VERTICAL);

        ImageView dot = new ImageView(this);
        dot.setImageResource(R.drawable.shape_dot);
        dot.setColorFilter(c.running ? Ui.COL_OK : Ui.COL_OFF, PorterDuff.Mode.SRC_IN);
        cell.addView(dot, new LinearLayout.LayoutParams(dp(6), dp(6)));

        TextView tv = new TextView(this);
        tv.setText(c.name != null ? c.name : "?");
        tv.setTextSize(10);
        tv.setMaxLines(1);
        tv.setTextColor(c.running ? 0xFF93A0B4 : 0xFF5B6678);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(4);
        cell.addView(tv, tlp);

        GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
        glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1, 1f);
        glp.width = 0;
        glp.height = GridLayout.LayoutParams.WRAP_CONTENT;
        glp.topMargin = dp(6);
        cell.setLayoutParams(glp);
        return cell;
    }

    // ===== 拓竹 =====
    private void renderBambu(StatusSnapshot.Bambu b) {
        TextView badge = findViewById(R.id.bambu_badge);
        TextView job = findViewById(R.id.bambu_job);
        TextView pct = findViewById(R.id.bambu_pct);
        TextView remaining = findViewById(R.id.bambu_remaining);
        TextView layer = findViewById(R.id.bambu_layer);
        ProgressBar bar = findViewById(R.id.bambu_bar);
        ImageView nozzleDot = findViewById(R.id.bambu_nozzle_dot);
        TextView nozzleText = findViewById(R.id.bambu_nozzle_text);
        ProgressBar nozzleBar = findViewById(R.id.bambu_nozzle_bar);
        ImageView bedDot = findViewById(R.id.bambu_bed_dot);
        TextView bedText = findViewById(R.id.bambu_bed_text);
        ProgressBar bedBar = findViewById(R.id.bambu_bed_bar);
        TextView hms = findViewById(R.id.bambu_hms);
        TextView error = findViewById(R.id.bambu_error);

        int stateColor = Ui.stateColor(b.state, b.online);
        String badgeText = !b.online ? "离线"
                : (b.stateText != null ? b.stateText : "未知");
        badge.setText(badgeText + (b.stale ? " · 缓存" : ""));
        badge.setTextColor(stateColor);
        badge.getBackground().mutate().setTint(
                stateColor == Ui.COL_OFF ? 0x1FFFFFFF : (0x26000000 | (stateColor & 0xFFFFFF)));
        job.setText(b.job != null ? b.job : "空闲");
        job.setTextColor(b.job != null ? 0xFFF0F4F9 : 0xFF5B6678);

        int p = b.progress != null ? (int) Math.round(b.progress) : 0;
        pct.setText((b.progress != null ? Ui.pctText(b.progress) : "--") + "%");
        pct.setTextColor(b.progress != null ? stateColor : Ui.COL_OFF);
        bar.setProgress(p);
        bar.setProgressTintList(Ui.tint(stateColor));

        remaining.setText("剩余 " + Ui.remainingText(b.remainingMin));
        layer.setText((b.layer != null ? b.layer : "--") + " / "
                + (b.layers != null ? b.layers : "--") + " 层");

        // 温度两列
        bindTemp(nozzleDot, nozzleText, nozzleBar, b.nozzleTemp, b.nozzleTarget, true);
        bindTemp(bedDot, bedText, bedBar, b.bedTemp, b.bedTarget, false);

        if (b.hmsCount > 0) {
            hms.setVisibility(View.VISIBLE);
            hms.setText("⚠ HMS 报警 " + b.hmsCount + " 条，请在打印机或 Bambu Handy 查看");
        } else {
            hms.setVisibility(View.GONE);
        }

        showError(error, b.error, b.ok, b.stale);
    }

    private void bindTemp(ImageView dot, TextView text, ProgressBar bar,
                          Double cur, Double target, boolean nozzle) {
        int color = nozzle ? Ui.hotColor(cur) : Ui.bedColor(cur);
        dot.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        text.setText(Ui.tempText(cur, target));
        text.setTextColor(cur != null ? 0xFFF0F4F9 : 0xFF5B6678);
        if (cur != null && target != null && target > 0) {
            bar.setProgress((int) Math.round(Math.max(0, Math.min(100, cur / target * 100))));
        } else {
            bar.setProgress(cur != null && cur > 0 ? 100 : 0);
        }
        bar.setProgressTintList(Ui.tint(color));
    }

    private void showError(TextView errorView, String error, boolean ok, boolean stale) {
        if (error != null && !ok) {
            errorView.setVisibility(View.VISIBLE);
            errorView.setText(error);
        } else if (stale) {
            errorView.setVisibility(View.VISIBLE);
            errorView.setText("数据可能过期（上游刷新失败）");
        } else {
            errorView.setVisibility(View.GONE);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
