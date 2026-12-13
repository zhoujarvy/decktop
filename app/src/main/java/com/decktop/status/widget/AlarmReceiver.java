package com.decktop.status.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 定时刷新闹钟到点。 */
public class AlarmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        WidgetUpdater.updateAll(ctx);
    }
}
