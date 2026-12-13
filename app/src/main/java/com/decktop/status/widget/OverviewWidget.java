package com.decktop.status.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;

/** 状态总览 4x2。 */
public class OverviewWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context ctx, AppWidgetManager wm, int[] appWidgetIds) {
        WidgetUpdater.updateAll(ctx, OverviewWidget.class, appWidgetIds);
    }

    @Override
    public void onEnabled(Context ctx) {
        WidgetUpdater.updateAll(ctx);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager wm,
                                          int appWidgetId, android.os.Bundle newOptions) {
        WidgetUpdater.updateAll(ctx, OverviewWidget.class, new int[]{appWidgetId});
    }
}
