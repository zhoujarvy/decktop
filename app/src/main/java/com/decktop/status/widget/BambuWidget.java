package com.decktop.status.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;

/** 拓竹打印 2x2。 */
public class BambuWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context ctx, AppWidgetManager wm, int[] appWidgetIds) {
        WidgetUpdater.updateAll(ctx, BambuWidget.class, appWidgetIds);
    }

    @Override
    public void onEnabled(Context ctx) {
        WidgetUpdater.updateAll(ctx);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager wm,
                                          int appWidgetId, android.os.Bundle newOptions) {
        WidgetUpdater.updateAll(ctx, BambuWidget.class, new int[]{appWidgetId});
    }
}
