package com.decktop.status.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;

/** GLM 用量 2x2。 */
public class GlmWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context ctx, AppWidgetManager wm, int[] appWidgetIds) {
        WidgetUpdater.updateAll(ctx, GlmWidget.class, appWidgetIds);
    }

    @Override
    public void onEnabled(Context ctx) {
        WidgetUpdater.updateAll(ctx);
    }
}
