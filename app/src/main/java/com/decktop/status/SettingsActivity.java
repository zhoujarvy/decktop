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
    private EditText inputHost, inputToken;
    private Switch swGlm, swNas, swBambu;
    private TextView testResult, alarmStatus;
    private Button btnExactAlarm;
    private boolean tokenVisible = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        ImageButton back = findViewById(R.id.btn_back);
        back.setOnClickListener(v -> finish());

        inputHost = findViewById(R.id.input_host);
        inputToken = findViewById(R.id.input_token);
        swGlm = findViewById(R.id.sw_glm);
        swNas = findViewById(R.id.sw_nas);
        swBambu = findViewById(R.id.sw_bambu);
        testResult = findViewById(R.id.test_result);
        alarmStatus = findViewById(R.id.alarm_status);
        btnExactAlarm = findViewById(R.id.btn_exact_alarm);

        inputHost.setText(Prefs.host(this));
        inputToken.setText(Prefs.token(this));
        swGlm.setChecked(Prefs.moduleGlm(this));
        swNas.setChecked(Prefs.moduleNas(this));
        swBambu.setChecked(Prefs.moduleBambu(this));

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
        if (TextUtils.isEmpty(host)) host = "nas.tailfcbe04.ts.net:8443";
        Prefs.setHost(this, host);
        Prefs.setToken(this, inputToken.getText().toString());
        Prefs.setModules(this, swGlm.isChecked(), swNas.isChecked(), swBambu.isChecked());
        WidgetUpdater.updateAll(this);
    }
}
