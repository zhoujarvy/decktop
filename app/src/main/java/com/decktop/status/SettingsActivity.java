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
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.decktop.status.widget.WidgetUpdater;

public class SettingsActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private EditText inputHost, inputHost2, inputToken, inputGlmKey, inputNasBase,
            inputNasBase2, inputNasToken;
    private Switch swGlm, swNas, swBambu, swNoti;
    private TextView testResult, alarmStatus, notiPermission;
    private Button btnExactAlarm;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        ImageButton back = findViewById(R.id.btn_back);
        back.setOnClickListener(v -> finish());

        inputHost = findViewById(R.id.input_host);
        inputHost2 = findViewById(R.id.input_host2);
        inputToken = findViewById(R.id.input_token);
        inputGlmKey = findViewById(R.id.input_glm_key);
        inputNasBase = findViewById(R.id.input_nas_base);
        inputNasBase2 = findViewById(R.id.input_nas_base2);
        inputNasToken = findViewById(R.id.input_nas_token);
        swGlm = findViewById(R.id.sw_glm);
        swNas = findViewById(R.id.sw_nas);
        swBambu = findViewById(R.id.sw_bambu);
        swNoti = findViewById(R.id.sw_noti);
        testResult = findViewById(R.id.test_result);
        alarmStatus = findViewById(R.id.alarm_status);
        notiPermission = findViewById(R.id.noti_permission);
        btnExactAlarm = findViewById(R.id.btn_exact_alarm);

        inputHost.setText(Prefs.host(this));
        inputHost2.setText(Prefs.host2(this));
        inputToken.setText(Prefs.token(this));
        inputGlmKey.setText(Prefs.glmKey(this));
        inputNasBase.setText(Prefs.nasBase(this));
        inputNasBase2.setText(Prefs.nasBase2(this));
        inputNasToken.setText(Prefs.nasToken(this));
        swGlm.setChecked(Prefs.moduleGlm(this));
        swNas.setChecked(Prefs.moduleNas(this));
        swBambu.setChecked(Prefs.moduleBambu(this));
        swNoti.setChecked(Prefs.notiPrint(this));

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
        boolean vis = (inputToken.getInputType()
                & InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0;
        inputToken.setInputType(vis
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
            w.setText("上次小部件刷新：从未");
            w.setTextColor(Ui.COL_WARN);
        }

        if (Build.VERSION.SDK_INT >= 33) {
            boolean granted = checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            notiPermission.setText(granted ? ""
                    : "尚未授予通知权限，收不到打印完成提醒");
        } else {
            notiPermission.setText("");
        }
    }

    private void refreshAlarmStatus() {
        if (Build.VERSION.SDK_INT >= 31) {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            boolean granted = am != null && am.canScheduleExactAlarms();
            alarmStatus.setText("精确闹钟权限：" + (granted ? "已授权" : "未授权（刷新可能延迟）"));
            alarmStatus.setTextColor(granted ? Ui.COL_OK : Ui.COL_WARN);
            btnExactAlarm.setVisibility(granted ? android.view.View.GONE : android.view.View.VISIBLE);
        } else {
            alarmStatus.setText("精确闹钟权限：无需授权");
            btnExactAlarm.setVisibility(android.view.View.GONE);
        }
    }

    @Override
    protected void onPause() {
        persist();
        super.onPause();
    }

    private void persist() {
        Prefs.setHost(this, inputHost.getText().toString().trim());
        Prefs.setHost2(this, inputHost2.getText().toString());
        Prefs.setToken(this, inputToken.getText().toString());
        Prefs.setGlmKey(this, inputGlmKey.getText().toString());
        Prefs.setNasBase(this, inputNasBase.getText().toString());
        Prefs.setNasBase2(this, inputNasBase2.getText().toString());
        Prefs.setNasToken(this, inputNasToken.getText().toString());
        Prefs.setModules(this, swGlm.isChecked(), swNas.isChecked(), swBambu.isChecked());
        Prefs.setNotiPrint(this, swNoti.isChecked());
        WidgetUpdater.updateAll(this);
    }
}
