package dev.dshgo.skydive;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

/** Brings the foreground overlay back after a reboot or an app update. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Settings.canDrawOverlays(context)) return;
        try {
            Intent service = new Intent(context, MouseOverlayService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(service);
            } else {
                context.startService(service);
            }
        } catch (Exception ignored) {
            // Some ROMs refuse a background foreground-service start; the user
            // can still open the app or let the plugin's deep link revive it.
        }
    }
}
