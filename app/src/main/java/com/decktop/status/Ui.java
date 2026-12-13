package com.decktop.status;

import android.content.res.ColorStateList;
import android.graphics.Color;

/** 界面公共工具：阈值着色与格式化。APP 与 Widget 共用。 */
public final class Ui {

    private Ui() {}

    public static final int COL_OK = Color.parseColor("#FF5DD6A2");
    public static final int COL_WARN = Color.parseColor("#FFF5C66B");
    public static final int COL_ERR = Color.parseColor("#FFF07178");
    public static final int COL_INFO = Color.parseColor("#FF6CB8FF");
    public static final int COL_CYAN = Color.parseColor("#FF4DD3D8");
    public static final int COL_HOT = Color.parseColor("#FFFF9E64");
    public static final int COL_GLM = Color.parseColor("#FFA78BFA");
    public static final int COL_NAS = Color.parseColor("#FF6CB8FF");
    public static final int COL_BAMBU = Color.parseColor("#FF5DD6A2");
    public static final int COL_OFF = Color.parseColor("#FF5B6678");

    /** 资源用量阈值色：>=85 红 / >=60 黄 / 其余绿。 */
    public static int pctColor(Double pct) {
        if (pct == null) return COL_OFF;
        if (pct >= 85) return COL_ERR;
        if (pct >= 60) return COL_WARN;
        return COL_OK;
    }

    /** GLM 用量阈值色：>=90 红 / >=75 黄 / 其余绿。 */
    public static int glmColor(Double pct) {
        if (pct == null) return COL_OFF;
        if (pct >= 90) return COL_ERR;
        if (pct >= 75) return COL_WARN;
        return COL_OK;
    }

    /** 进度条百分比文本：null → "--"，否则去尾零。 */
    public static String pctText(Double pct) {
        if (pct == null) return "--";
        if (pct == Math.floor(pct)) return String.valueOf((long) (double) pct);
        return String.valueOf(Math.round(pct * 10) / 10.0);
    }

    /** 打印机 6 状态徽标色。 */
    public static int stateColor(String state, boolean online) {
        if (!online) return COL_OFF;
        if (state == null) return COL_OFF;
        switch (state) {
            case "RUNNING": return COL_OK;
            case "PAUSE": return COL_WARN;
            case "PREPARE":
            case "SLICING": return COL_INFO;
            case "FINISH": return COL_CYAN;
            case "FAILED": return COL_ERR;
            default: return COL_OFF;  // IDLE 等
        }
    }

    /** 喷头温度着色：>=200 橙红 / >=100 黄 / 其余灰。 */
    public static int hotColor(Double temp) {
        if (temp == null) return COL_OFF;
        if (temp >= 200) return COL_HOT;
        if (temp >= 100) return COL_WARN;
        return COL_OFF;
    }

    /** 热床温度着色：>=50 橙红 / >=30 黄 / 其余灰。 */
    public static int bedColor(Double temp) {
        if (temp == null) return COL_OFF;
        if (temp >= 50) return COL_HOT;
        if (temp >= 30) return COL_WARN;
        return COL_OFF;
    }

    /** 剩余时间文本："~2 小时 35 分" / "45 分钟"。 */
    public static String remainingText(Integer min) {
        if (min == null || min <= 0) return "--";
        if (min < 60) return "~" + min + " 分钟";
        int h = min / 60;
        int m = min % 60;
        if (m == 0) return "~" + h + " 小时";
        return "~" + h + " 小时 " + m + " 分";
    }

    /** 温度文本："254 / 255°C"（有目标）或 "254°C"。 */
    public static String tempText(Double cur, Double target) {
        if (cur == null) return "--";
        String t = String.valueOf(Math.round(cur));
        if (target != null && target > 0) {
            return t + " / " + Math.round(target) + "°C";
        }
        return t + "°C";
    }

    public static ColorStateList tint(int color) {
        return ColorStateList.valueOf(color);
    }
}
