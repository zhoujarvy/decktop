package com.decktop.status;

import android.app.Activity;
import android.app.AlarmManager;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.decktop.status.widget.WidgetUpdater;

public class SettingsActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private EditText inputHost, inputToken, inputGlmKey, inputNasBase,
            inputNasToken, inputBambuHost, inputBambuSn, inputBambuCode;
    private Switch swGlm, swNas, swBambu, swNoti;
    private TextView testResult, alarmStatus, notiPermission;
    private Button btnExactAlarm;
    private android.view.View boxAgg, boxDirect;
    private android.widget.RadioGroup rgMode;
    private boolean tokenVisible = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        ImageButton back = findViewById(R.id.btn_back);
        back.setOnClickListener(v -> finish());

        inputHost = findViewById(R.id.input_host);
        inputToken = findViewById(R.id.input_token);
        inputGlmKey = findViewById(R.id.input_glm_key);
        inputNasBase = findViewById(R.id.input_nas_base);
        inputNasToken = findViewById(R.id.input_nas_token);
        inputBambuHost = findViewById(R.id.input_bambu_host);
        inputBambuSn = findViewById(R.id.input_bambu_sn);
        inputBambuCode = findViewById(R.id.input_bambu_code);
        swGlm = findViewById(R.id.sw_glm);
        swNas = findViewById(R.id.sw_nas);
        swBambu = findViewById(R.id.sw_bambu);
        swNoti = findViewById(R.id.sw_noti);
        testResult = findViewById(R.id.test_result);
        alarmStatus = findViewById(R.id.alarm_status);
        notiPermission = findViewById(R.id.noti_permission);
        btnExactAlarm = findViewById(R.id.btn_exact_alarm);
        boxAgg = findViewById(R.id.box_agg);
        boxDirect = findViewById(R.id.box_direct);
        rgMode = findViewById(R.id.rg_mode);

        inputHost.setText(Prefs.host(this));
        inputToken.setText(Prefs.token(this));
        inputGlmKey.setText(Prefs.glmKey(this));
        inputNasBase.setText(Prefs.nasBase(this));
        inputNasToken.setText(Prefs.nasToken(this));
        inputBambuHost.setText(Prefs.bambuHost(this));
        inputBambuSn.setText(Prefs.bambuSn(this));
        inputBambuCode.setText(Prefs.bambuCode(this));
        swGlm.setChecked(Prefs.moduleGlm(this));
        swNas.setChecked(Prefs.moduleNas(this));
        swBambu.setChecked(Prefs.moduleBambu(this));
        swNoti.setChecked(Prefs.notiPrint(this));

        // 数据源模式切换
        rgMode.check(Prefs.directMode(this) ? R.id.rb_direct : R.id.rb_agg);
        applyModeVisibility();
        rgMode.setOnCheckedChangeListener((g, id) -> {
            applyModeVisibility();
            persist();
        });

        // token 显隐
        inputToken.setOnLongClickListener(v -> {
            toggleTokenVisibility();
            return true;
        });

        Button test = findViewById(R.id.btn_test);
        test.setOnClickListener(v -> runTest());

        btnExactAlarm.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    startActivity(new Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            android.net.Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    Toast.makeText(this, "无法打开系统设置：" + e.getMessage(),
                            Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(this, "当前系统无需授权", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void toggleTokenVisibility() {
        tokenVisible = !tokenVisible;
        inputToken.setInputType(tokenVisible
                ? InputType.TYPE_CLASS_TEXT
                : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
        inputToken.setSelection(inputToken.getText().length());
    }

    private void runTest() {
        persist();
        testResult.setText("测试中…");
        new Thread(() -> {
            String msg;
            int color;
            try {
                msg = Api.testConnection(this);
                color = Ui.COL_OK;
            } catch (Exception e) {
                msg = "失败：" + e.getMessage();
                color = Ui.COL_ERR;
            }
            final String fMsg = msg;
            final int fColor = color;
            main.post(() -> {
                testResult.setText(fMsg);
                testResult.setTextColor(fColor);
            });
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAlarmStatus();
        refreshWidgetStatus();
    }

    private void refreshWidgetStatus() {
        String last = getSharedPreferences("status", MODE_PRIVATE)
                .getString("last_widget_update", null);
        TextView w = findViewById(R.id.widget_update_status);
        if (last != null) {
            w.setText("上次小部件刷新：" + last);
            w.setTextColor(Ui.COL_OK);
        } else {
            w.setText("上次小部件刷新：从未（系统可能拦截了刷新，见下方 HyperOS 提示）");
            w.setTextColor(Ui.COL_WARN);
        }

        // 诊断：桌面绑定实例数。0=桌面从未完成绑定（host 层拦截）；>0=绑定正常，渲染层问题
        try {
            android.appwidget.AppWidgetManager wm =
                    android.appwidget.AppWidgetManager.getInstance(this);
            String[][] provs = {
                    {"总览", "com.decktop.status.widget.OverviewWidget"},
                    {"GLM", "com.decktop.status.widget.GlmWidget"},
                    {"NAS", "com.decktop.status.widget.NasWidget"},
                    {"拓竹", "com.decktop.status.widget.BambuWidget"},
            };
            StringBuilder sb = new StringBuilder("桌面绑定实例：");
            int total = 0;
            for (String[] p : provs) {
                int[] ids = wm.getAppWidgetIds(new android.content.ComponentName(
                        getPackageName(), p[1]));
                total += ids.length;
                sb.append(p[0]).append("×").append(ids.length).append(" ");
            }
            TextView bind = findViewById(R.id.widget_bind_status);
            bind.setText(sb.toString().trim());
            bind.setTextColor(total > 0 ? Ui.COL_OK : Ui.COL_ERR);
            if (total == 0) {
                bind.append("\n⚠ 桌面未完成 widget 绑定：请删除桌面上卡占位的 widget，长按桌面空白处→添加小部件→状态面板 里重新添加");
            }
        } catch (Throwable t) {
            try {
                TextView bind = findViewById(R.id.widget_bind_status);
                bind.setText("绑定检测异常：" + t);
                bind.setTextColor(Ui.COL_WARN);
            } catch (Throwable ignored) {
            }
        }

        // 通知权限状态（Android 13+）
        if (Build.VERSION.SDK_INT >= 33) {
            boolean granted = checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (granted) {
                notiPermission.setText("");
            } else {
                notiPermission.setText("⚠ 尚未授予通知权限，收不到打印完成提醒；开关一次本页任意选项或在系统设置里允许通知即可");
            }
        } else {
            notiPermission.setText("");
        }
    }

    private void refreshAlarmStatus() {
        if (Build.VERSION.SDK_INT >= 31) {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            boolean granted = am != null && am.canScheduleExactAlarms();
            alarmStatus.setText("精确闹钟权限：" + (granted ? "已授权（可精确快刷）" : "未授权（刷新可能延迟）"));
            alarmStatus.setTextColor(granted ? Ui.COL_OK : Ui.COL_WARN);
            btnExactAlarm.setVisibility(granted ? android.view.View.GONE : android.view.View.VISIBLE);
        } else {
            alarmStatus.setText("精确闹钟权限：系统无需授权");
            btnExactAlarm.setVisibility(android.view.View.GONE);
        }
    }

    @Override
    protected void onPause() {
        persist();
        super.onPause();
    }

    private void persist() {
        String host = inputHost.getText().toString().trim();
        Prefs.setHost(this, host);
        Prefs.setToken(this, inputToken.getText().toString());
        Prefs.setGlmKey(this, inputGlmKey.getText().toString());
        Prefs.setNasBase(this, inputNasBase.getText().toString());
        Prefs.setNasToken(this, inputNasToken.getText().toString());
        Prefs.setBambuHost(this, inputBambuHost.getText().toString());
        Prefs.setBambuSn(this, inputBambuSn.getText().toString());
        Prefs.setBambuCode(this, inputBambuCode.getText().toString());
        Prefs.setDirectMode(this, rgMode.getCheckedRadioButtonId() == R.id.rb_direct);
        Prefs.setModules(this, swGlm.isChecked(), swNas.isChecked(), swBambu.isChecked());
        Prefs.setNotiPrint(this, swNoti.isChecked());
        WidgetUpdater.updateAll(this);
    }

    private void applyModeVisibility() {
        boolean direct = rgMode.getCheckedRadioButtonId() == R.id.rb_direct;
        boxAgg.setVisibility(direct ? android.view.View.GONE : android.view.View.VISIBLE);
        boxDirect.setVisibility(direct ? android.view.View.VISIBLE : android.view.View.GONE);
    }
}
