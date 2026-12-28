package app.wm.nativeplayer;

import android.appwidget.AppWidgetProvider;
import android.content.Context;

/** See WmStandardWidget: Velora's manifest-registered cassette provider is authoritative. */
public final class WmCassetteWidget extends AppWidgetProvider {
    private WmCassetteWidget() {}
    public static void updateAll(Context context) {}
}
