package it.smg.hu.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import it.smg.hu.R;
import it.smg.hu.ui.MainActivity;
import it.smg.libs.common.Log;

/**
 * The big JazzPlay tile of the Honda home screen. There the big tiles are
 * widgets (Honda's FAQ: the Widget section holds the bigger version of the
 * app launchers): a long press on an empty spot of the home screen, then
 * "Aggiungi widget". A tap opens JazzPlay as its small icon does.
 */
public class LaunchWidget extends AppWidgetProvider {

    private static final String TAG = "LaunchWidget";

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        if (Log.isDebug()) Log.d(TAG, "onUpdate");

        Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (launch == null) {
            launch = new Intent(context, MainActivity.class);
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        PendingIntent pendingIntent = PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT);

        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_launch);
        views.setOnClickPendingIntent(R.id.widget_launch, pendingIntent);
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, views);
        }
    }
}
