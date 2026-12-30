package dev.dshgo.skydive;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private TextView statusView;
    private TextView errorView;
    private Button toggleButton;
    private Button permissionButton;
    private Button keepAliveButton;
    private Button appSettingsButton;
    private boolean pendingStart = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildContent());

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 10);
        }
        updateStatus();
    }

    private View buildContent() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));

        TextView title = new TextView(this);
        title.setText("DSH Skydive Mouse");
        title.setTextSize(24);
        title.setTextColor(Color.rgb(20, 20, 20));
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("给 DSH Go 的 Skydive 插件提供可见的悬浮鼠标。");
        subtitle.setTextSize(15);
        subtitle.setTextColor(Color.rgb(80, 80, 80));
        subtitle.setPadding(0, dp(6), 0, dp(18));
        root.addView(subtitle);

        statusView = new TextView(this);
        statusView.setTextSize(16);
        statusView.setTextColor(Color.rgb(20, 20, 20));
        statusView.setPadding(0, dp(4), 0, dp(8));
        root.addView(statusView);

        errorView = new TextView(this);
        errorView.setTextSize(14);
        errorView.setTextColor(Color.rgb(180, 30, 30));
        errorView.setPadding(0, 0, 0, dp(10));
        errorView.setVisibility(View.GONE);
        root.addView(errorView);

        permissionButton = new Button(this);
        permissionButton.setAllCaps(false);
        permissionButton.setText("允许显示在其他应用上层");
        permissionButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestOverlayPermission();
            }
        });
        root.addView(permissionButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        toggleButton = new Button(this);
        toggleButton.setAllCaps(false);
        toggleButton.setTextSize(16);
        toggleButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (MouseOverlayService.running) {
                    stopService(new Intent(MainActivity.this, MouseOverlayService.class));
                    handler.postDelayed(MainActivity.this::updateStatus, 300);
                } else {
                    startMouse();
                }
            }
        });
        root.addView(toggleButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        keepAliveButton = new Button(this);
        keepAliveButton.setAllCaps(false);
        keepAliveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestIgnoreBatteryOptimization();
            }
        });
        root.addView(keepAliveButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        appSettingsButton = new Button(this);
        appSettingsButton.setAllCaps(false);
        appSettingsButton.setText("打开本 App 系统设置");
        appSettingsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAppSettings();
            }
        });
        root.addView(appSettingsButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView help = new TextView(this);
        help.setTextSize(14);
        help.setTextColor(Color.rgb(70, 70, 70));
        help.setPadding(0, dp(18), 0, 0);
        help.setText("1. 允许“显示在其他应用上层”。\n"
                + "2. 点“开启悬浮鼠标”，屏幕会出现一个箭头光标。\n"
                + "3. 回到 DSH Go，在设置 › 手机操控 › Skydive 模式开启，并在 DSH Skydive Mouse 保持运行。\n"
                + "4. Agent 可以移动光标、左键、右键（长按）、拖动和滚动。插件可为不同子 Agent 创建最多 5 个不同颜色的鼠标；点“关闭悬浮鼠标”会结束全部鼠标。\n"
                + "5. 插件支持鼠标、手柄（虚拟圆圈摇杆持续移动）和触屏（直接点按/长按）三种模式。\n\n"
                + "后台保活：先点“后台保活”，允许忽略电池优化。华为/鸿蒙若仍会停，请到 设置 › 应用和服务 › 应用启动管理 里把本 App 改为手动管理，打开允许自启动、关联启动、后台活动；再打开“本 App 系统设置”里的电池/后台活动。\n\n"
                + "说明：本 App 只负责显示光标、点击波纹和手柄移动。真实点击仍由 DSH Go 的手机操控通道执行，会走 DSH Go 的确认与安全规则。\n\n"
                + "本地端口：" + MouseOverlayService.PORT);
        help.setLineSpacing(dp(3), 1f);
        root.addView(help);

        scroll.addView(root);
        return scroll;
    }

    private void requestOverlayPermission() {
        pendingStart = true;
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            pendingStart = false;
            Toast.makeText(this, "打不开悬浮窗权限页，请在系统设置里手动允许。", Toast.LENGTH_LONG).show();
        }
    }

    private void startMouse() {
        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission();
            return;
        }
        MouseOverlayService.lastError = null;
        Intent intent = new Intent(this, MouseOverlayService.class);
        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        handler.postDelayed(this::updateStatus, 400);
    }

    private void requestIgnoreBatteryOptimization() {
        if (Build.VERSION.SDK_INT < 23) return;
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        if (power != null && power.isIgnoringBatteryOptimizations(getPackageName())) {
            Toast.makeText(this, "已允许忽略电池优化", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) {
                Toast.makeText(this, "打不开电池优化页，请在系统设置里手动允许。", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void openAppSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            Toast.makeText(this, "打不开应用设置页。", Toast.LENGTH_SHORT).show();
        }
    }

    private void updateStatus() {
        boolean overlayAllowed = Settings.canDrawOverlays(this);
        if (permissionButton != null) {
            permissionButton.setText(overlayAllowed
                    ? "悬浮窗权限：已允许"
                    : "允许显示在其他应用上层");
            permissionButton.setEnabled(!overlayAllowed);
        }
        if (toggleButton != null) {
            toggleButton.setText(MouseOverlayService.running
                    ? "关闭悬浮鼠标"
                    : "开启悬浮鼠标");
        }
        if (keepAliveButton != null) {
            PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
            boolean ignored = power != null && power.isIgnoringBatteryOptimizations(getPackageName());
            keepAliveButton.setText(ignored
                    ? "后台保活：已允许忽略电池优化"
                    : "后台保活：允许忽略电池优化");
        }
        if (statusView != null) {
            statusView.setText(MouseOverlayService.running
                    ? "悬浮鼠标：运行中 · 端口 " + MouseOverlayService.PORT
                    : "悬浮鼠标：未运行");
        }
        if (errorView != null) {
            if (MouseOverlayService.lastError != null && !MouseOverlayService.lastError.isEmpty()) {
                errorView.setText("启动失败：" + MouseOverlayService.lastError);
                errorView.setVisibility(View.VISIBLE);
            } else {
                errorView.setVisibility(View.GONE);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
        if (pendingStart && Settings.canDrawOverlays(this)) {
            pendingStart = false;
            startMouse();
        }
    }
}
