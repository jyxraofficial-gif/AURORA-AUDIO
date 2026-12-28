package app.wm.nativeplayer;

import android.appwidget.AppWidgetProvider;
import android.content.Context;

/**
 * Compatibility bridge. Velora's registered widget providers live in
 * com.aurora.audio.widgets and own the actual RemoteViews/resources.
 * OpenWalkman's native media service calls these hooks; keeping them as
 * no-ops prevents duplicate, unregistered widget implementations.
 */
public final class WmStandardWidget extends AppWidgetProvider {
    private WmStandardWidget() {}
    public static void updateAll(Context context) {}
    static void updateProgress(Context context) {}
}
