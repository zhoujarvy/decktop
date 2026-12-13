package com.decktop.status.widget;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机重排闹钟并立即刷一次。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            WidgetUpdater.updateAll(ctx);
        }
    }
}
