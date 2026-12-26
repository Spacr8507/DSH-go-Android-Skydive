package dev.dshgo.skydive;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class MouseOverlayService extends Service {
    public static final int PORT = 39217;
    public static final String CHANNEL_ID = "skydive_mouse";

    public static volatile boolean running = false;
    public static volatile String lastError = null;

    private WindowManager windowManager;
    private CursorView cursorView;
    private WindowManager.LayoutParams layoutParams;
    private AnnotationView annotationView;
    private WindowManager.LayoutParams annotationParams;
    private volatile boolean annotationsShown = false;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable clearAnnotationsIdle = new Runnable() {
        @Override
        public void run() {
            if (annotationView != null) {
                annotationView.clear();
            }
            hideAnnotationWindowOnMain();
        }
    };
    private volatile boolean shown = false;
    private volatile int cursorX = 0;
    private volatile int cursorY = 0;
    private volatile int screenW = 0;
    private volatile int screenH = 0;
    private volatile ValueAnimator cursorAnimator = null;
    private volatile ServerSocket serverSocket = null;
    private volatile boolean serverStopped = false;

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = false;
        lastError = null;

        createNotificationChannel();
        startForeground(1, buildNotification());

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (!Settings.canDrawOverlays(this)) {
            lastError = "请先允许“显示在其他应用上层”";
            stopSelf();
            return;
        }

        try {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    showOverlayOnMain();
                }
            });
            running = true;
            startServer();
        } catch (Exception e) {
            lastError = "启动失败：" + shortMessage(e);
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) {
            return START_STICKY;
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // keep the overlay alive when the app card is swiped away; some
        // HarmonyOS builds still tear the task down, so reissue the start.
        if (running) {
            try {
                Intent restart = new Intent(getApplicationContext(), MouseOverlayService.class);
                if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(restart);
                } else {
                    startService(restart);
                }
            } catch (Exception ignored) {
                // The system may refuse; the boot receiver/deep link can retry.
            }
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        running = false;
        serverStopped = true;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (Exception ignored) {
            }
            serverSocket = null;
        }
        runOnMainSync(new Runnable() {
            @Override
            public void run() {
                mainHandler.removeCallbacks(clearAnnotationsIdle);
                if (cursorAnimator != null) {
                    cursorAnimator.cancel();
                    cursorAnimator = null;
                }
                if (cursorView != null) {
                    cursorView.cancelPulse();
                }
                hideOverlayOnMain();
                hideAnnotationWindowOnMain();
            }
        });
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "DSH Skydive Mouse",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("悬浮鼠标光标运行状态");
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent intent = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(
                this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("DSH Skydive Mouse")
                .setContentText("悬浮鼠标运行中 · 端口 " + PORT)
                .setContentIntent(pending)
                .setOngoing(true);
        return builder.build();
    }

    private void runOnMainSync(Runnable runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run();
            return;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    runnable.run();
                } finally {
                    latch.countDown();
                }
            }
        });
        try {
            latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private int[] screenSize() {
        DisplayMetrics metrics = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(metrics);
        return new int[]{metrics.widthPixels, metrics.heightPixels};
    }

    private void showOverlayOnMain() {
        if (shown) {
            return;
        }
        int[] size = screenSize();
        screenW = size[0];
        screenH = size[1];
        if (cursorX == 0 && cursorY == 0) {
            cursorX = screenW / 2;
            cursorY = screenH / 2;
        }
        if (cursorView == null) {
            cursorView = new CursorView(this);
        }
        if (layoutParams == null) {
            layoutParams = new WindowManager.LayoutParams(
                    dp(CursorView.SIZE_DP),
                    dp(CursorView.SIZE_DP),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            layoutParams.gravity = Gravity.TOP | Gravity.START;
        }
        if (!Settings.canDrawOverlays(this)) {
            lastError = "悬浮窗权限已被关闭";
            shown = false;
            return;
        }
        placeCursorOnMain(cursorX, cursorY);
        try {
            windowManager.addView(cursorView, layoutParams);
            shown = true;
        } catch (Exception e) {
            lastError = "悬浮鼠标显示失败：" + shortMessage(e);
            shown = false;
        }
    }

    private void hideOverlayOnMain() {
        if (!shown) {
            return;
        }
        try {
            windowManager.removeView(cursorView);
        } catch (Exception ignored) {
        }
        shown = false;
    }

    private void ensureAnnotationWindowOnMain() {
        if (annotationsShown) {
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            lastError = "悬浮窗权限已被关闭";
            return;
        }
        if (annotationView == null) {
            annotationView = new AnnotationView(this);
        }
        if (annotationParams == null) {
            annotationParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            annotationParams.gravity = Gravity.TOP | Gravity.START;
        }
        try {
            windowManager.addView(annotationView, annotationParams);
            annotationsShown = true;
        } catch (Exception e) {
            lastError = "批注层显示失败：" + shortMessage(e);
            annotationsShown = false;
        }
    }

    private void hideAnnotationWindowOnMain() {
        if (!annotationsShown) {
            return;
        }
        try {
            windowManager.removeView(annotationView);
        } catch (Exception ignored) {
        }
        annotationsShown = false;
    }

    private void placeCursorOnMain(int x, int y) {
        if (layoutParams == null) {
            return;
        }
        cursorX = x;
        cursorY = y;
        int tip = dp(CursorView.TIP_DP);
        layoutParams.x = Math.max(0, x - tip);
        layoutParams.y = Math.max(0, y - tip);
        if (shown && cursorView != null) {
            try {
                windowManager.updateViewLayout(cursorView, layoutParams);
            } catch (Exception ignored) {
            }
        }
    }

    private void animateCursorOnMain(int toX, int toY, long duration) {
        if (!shown) {
            showOverlayOnMain();
        }
        int[] size = screenSize();
        screenW = size[0];
        screenH = size[1];
        final int targetX = clamp(toX, 0, screenW);
        final int targetY = clamp(toY, 0, screenH);
        if (cursorAnimator != null) {
            cursorAnimator.cancel();
            cursorAnimator = null;
        }
        if (duration <= 0) {
            placeCursorOnMain(targetX, targetY);
            return;
        }
        final int fromX = cursorX;
        final int fromY = cursorY;
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float fraction = (Float) animation.getAnimatedValue();
                placeCursorOnMain(
                        Math.round(fromX + (targetX - fromX) * fraction),
                        Math.round(fromY + (targetY - fromY) * fraction));
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                placeCursorOnMain(targetX, targetY);
                if (cursorAnimator == animation) {
                    cursorAnimator = null;
                }
            }
        });
        cursorAnimator = animator;
        animator.start();
    }

    private int clamp(int value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }

    private void startServer() {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    ServerSocket socket = new ServerSocket();
                    socket.setReuseAddress(true);
                    socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT));
                    serverSocket = socket;
                    while (!serverStopped) {
                        final Socket client = socket.accept();
                        Thread worker = new Thread(new Runnable() {
                            @Override
                            public void run() {
                                handleClient(client);
                            }
                        }, "skydive-mouse-client");
                        worker.setDaemon(true);
                        worker.start();
                    }
                } catch (Exception e) {
                    if (!serverStopped) {
                        lastError = "端口 " + PORT + " 启动失败：" + shortMessage(e);
                        running = false;
                        stopSelf();
                    }
                }
            }
        }, "skydive-mouse-server");
        thread.setDaemon(true);
        thread.start();
    }

    private void handleClient(Socket socket) {
        try {
            socket.setSoTimeout(30000);
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            PrintWriter out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
            String line;
            while ((line = in.readLine()) != null) {
                JSONObject response;
                try {
                    JSONObject request = new JSONObject(line);
                    response = handleCommand(request);
                } catch (Exception e) {
                    response = new JSONObject();
                    response.put("ok", false);
                    response.put("error", shortMessage(e));
                }
                out.println(response.toString());
            }
        } catch (Exception ignored) {
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    private JSONObject handleCommand(final JSONObject request) throws Exception {
        String cmd = request.optString("cmd", "");
        JSONObject result = new JSONObject();
        if ("ping".equals(cmd)) {
            result.put("ok", true);
            result.put("version", 1);
            result.put("running", true);
            return result;
        }
        if ("status".equals(cmd)) {
            result.put("ok", true);
            result.put("running", true);
            result.put("visible", shown);
            result.put("x", cursorX);
            result.put("y", cursorY);
            result.put("width", screenW);
            result.put("height", screenH);
            return result;
        }
        if ("show".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    showOverlayOnMain();
                }
            });
            result.put("ok", shown);
            if (!shown) result.put("error", lastError == null ? "overlay not visible" : lastError);
            result.put("visible", shown);
            return result;
        }
        if ("hide".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    hideOverlayOnMain();
                }
            });
            result.put("ok", true);
            result.put("visible", shown);
            return result;
        }
        if ("move".equals(cmd)) {
            final int x = request.getInt("x");
            final int y = request.getInt("y");
            final long duration = request.optLong("duration_ms", 120L);
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    animateCursorOnMain(x, y, Math.max(0L, Math.min(duration, 2000L)));
                }
            });
            result.put("ok", shown);
            if (!shown) result.put("error", lastError == null ? "overlay not visible" : lastError);
            result.put("x", Math.max(0, Math.min(x, screenW)));
            result.put("y", Math.max(0, Math.min(y, screenH)));
            return result;
        }
        if ("drag".equals(cmd)) {
            final int x = request.getInt("x");
            final int y = request.getInt("y");
            final int x2 = request.getInt("x2");
            final int y2 = request.getInt("y2");
            final long duration = request.optLong("duration_ms", 400L);
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    if (!shown) {
                        showOverlayOnMain();
                    }
                    int[] size = screenSize();
                    screenW = size[0];
                    screenH = size[1];
                    int sx = clamp(x, 0, screenW);
                    int sy = clamp(y, 0, screenH);
                    int ex = clamp(x2, 0, screenW);
                    int ey = clamp(y2, 0, screenH);
                    if (cursorAnimator != null) {
                        cursorAnimator.cancel();
                        cursorAnimator = null;
                    }
                    placeCursorOnMain(sx, sy);
                    animateCursorOnMain(ex, ey, Math.max(100L, Math.min(duration, 2000L)));
                }
            });
            result.put("ok", shown);
            if (!shown) result.put("error", lastError == null ? "overlay not visible" : lastError);
            result.put("x2", x2);
            result.put("y2", y2);
            return result;
        }
        if ("pulse".equals(cmd)) {
            final boolean right = "right".equalsIgnoreCase(request.optString("button", "left"));
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    if (!shown) {
                        showOverlayOnMain();
                    }
                    if (cursorView != null) {
                        cursorView.pulse(right);
                    }
                }
            });
            result.put("ok", shown);
            if (!shown) result.put("error", lastError == null ? "overlay not visible" : lastError);
            return result;
        }
        if ("draw_line".equals(cmd) || "draw_arrow".equals(cmd)
                || "draw_rect".equals(cmd) || "draw_circle".equals(cmd)) {
            final String command = cmd;
            final int x = request.getInt("x");
            final int y = request.getInt("y");
            final int color = parseColor(request.optString("color", ""));
            final float width = (float) Math.max(1.0, Math.min(40.0, request.optDouble("width", 6.0)));
            final int x2 = request.optInt("x2", 0);
            final int y2 = request.optInt("y2", 0);
            final int radius = request.optInt("radius", 0);
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    ensureAnnotationWindowOnMain();
                    if (annotationView == null) return;
                    if ("draw_line".equals(command)) {
                        annotationView.addLine(x, y, x2, y2, color, width);
                    } else if ("draw_arrow".equals(command)) {
                        annotationView.addArrow(x, y, x2, y2, color, width);
                    } else if ("draw_rect".equals(command)) {
                        annotationView.addRect(x, y, x2, y2, color, width);
                    } else {
                        annotationView.addCircle(x, y, radius, color, width);
                    }
                    // A full-screen transparent layer can be interpreted as an
                    // obstruction by some HarmonyOS builds. Keep it only while
                    // annotations are actually being shown, then reclaim it.
                    mainHandler.removeCallbacks(clearAnnotationsIdle);
                    mainHandler.postDelayed(clearAnnotationsIdle, 30_000L);
                }
            });
            result.put("ok", annotationsShown);
            if (!annotationsShown) result.put("error", lastError == null ? "annotation layer not visible" : lastError);
            return result;
        }
        if ("clear_annotations".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    mainHandler.removeCallbacks(clearAnnotationsIdle);
                    if (annotationView != null) {
                        annotationView.clear();
                    }
                    hideAnnotationWindowOnMain();
                }
            });
            result.put("ok", true);
            return result;
        }
        result.put("ok", false);
        result.put("error", "unknown command");
        return result;
    }

    private int parseColor(String raw) {
        final String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) return Color.rgb(47, 140, 255);
        final String lower = value.toLowerCase(Locale.ROOT);
        if ("red".equals(lower)) return Color.rgb(255, 59, 48);
        if ("green".equals(lower)) return Color.rgb(52, 199, 89);
        if ("yellow".equals(lower)) return Color.rgb(255, 204, 0);
        if ("orange".equals(lower)) return Color.rgb(255, 149, 0);
        if ("white".equals(lower)) return Color.WHITE;
        if ("black".equals(lower)) return Color.BLACK;
        if ("blue".equals(lower)) return Color.rgb(47, 140, 255);
        try {
            return Color.parseColor(value);
        } catch (Exception ignored) {
            return Color.rgb(47, 140, 255);
        }
    }

    private String shortMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty() ? e.getClass().getSimpleName() : message;
    }
}
