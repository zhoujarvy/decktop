package com.decktop.status.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;

/** NAS 状态 2x2。 */
public class NasWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context ctx, AppWidgetManager wm, int[] appWidgetIds) {
        WidgetUpdater.updateAll(ctx, NasWidget.class, appWidgetIds);
    }

    @Override
    public void onEnabled(Context ctx) {
        WidgetUpdater.updateAll(ctx);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context ctx, AppWidgetManager wm,
                                          int appWidgetId, android.os.Bundle newOptions) {
        WidgetUpdater.updateAll(ctx, NasWidget.class, new int[]{appWidgetId});
    }
}
