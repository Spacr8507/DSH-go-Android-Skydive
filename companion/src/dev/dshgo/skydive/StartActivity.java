package dev.dshgo.skydive;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;

/**
 * Invisible hand-off used by the DSH plugin when the overlay service was
 * killed. It starts the foreground service and disappears immediately.
 */
public class StartActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Settings.canDrawOverlays(this)) {
            try {
                Intent service = new Intent(this, MouseOverlayService.class);
                if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(service);
                } else {
                    startService(service);
                }
            } catch (Exception ignored) {
                // The service will report its own error if it can start.
            }
        }
        finish();
    }
}
