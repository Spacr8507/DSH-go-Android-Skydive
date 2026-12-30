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
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowManager;

import org.json.JSONArray;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Foreground service that owns one or more small overlay cursor windows.
 * Every cursor has an id and a colour; the DSH plugin assigns those ids to
 * Agents. A legacy "default" cursor is kept for old callers.
 */
public class MouseOverlayService extends Service {
    public static final int PORT = 39217;
    public static final String CHANNEL_ID = "skydive_mouse";
    private static final String DEFAULT_MOUSE = "default";
    private static final int DEFAULT_COLOR = Color.rgb(47, 140, 255);
    private static final long MAX_JOYSTICK_MS = 30000L;

    public static volatile boolean running = false;
    public static volatile String lastError = null;

    private WindowManager windowManager;
    private AnnotationView annotationView;
    private WindowManager.LayoutParams annotationParams;
    private volatile boolean annotationsShown = false;
    private volatile boolean shown = false;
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
    private final LinkedHashMap<String, CursorState> cursors = new LinkedHashMap<>();
    private volatile int screenW = 0;
    private volatile int screenH = 0;
    private volatile ServerSocket serverSocket = null;
    private volatile boolean serverStopped = false;

    private final class CursorState {
        final String id;
        CursorView view;
        WindowManager.LayoutParams params;
        boolean shown = false;
        int x = 0;
        int y = 0;
        int color;
        ValueAnimator animator;
        boolean joystickActive = false;
        float joystickX = 0f;
        float joystickY = 0f;
        long joystickLast = 0L;
        long joystickEndAt = 0L;
        Runnable joystickTick = null;

        CursorState(String id, int color) {
            this.id = id;
            this.color = color;
        }
    }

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
                    int[] size = screenSize();
                    screenW = size[0];
                    screenH = size[1];
                    CursorState first = getOrCreateCursorOnMain(DEFAULT_MOUSE, DEFAULT_COLOR);
                    showCursorOnMain(first);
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
                for (CursorState cursor : new ArrayList<>(cursors.values())) {
                    removeCursorOnMain(cursor);
                }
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

    private CursorState getOrCreateCursorOnMain(String id, int color) {
        String key = id == null || id.trim().isEmpty() ? DEFAULT_MOUSE : id.trim();
        CursorState cursor = cursors.get(key);
        if (cursor == null) {
            cursor = new CursorState(key, color == 0 ? DEFAULT_COLOR : color);
            cursors.put(key, cursor);
        } else if (color != 0) {
            cursor.color = color;
        }
        ensureCursorWindowOnMain(cursor);
        return cursor;
    }

    private void ensureCursorWindowOnMain(CursorState cursor) {
        if (cursor.view == null) {
            cursor.view = new CursorView(this);
        }
        cursor.view.setAccentColor(cursor.color);
        if (cursor.params == null) {
            cursor.params = new WindowManager.LayoutParams(
                    dp(CursorView.SIZE_DP),
                    dp(CursorView.SIZE_DP),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            cursor.params.gravity = Gravity.TOP | Gravity.START;
        }
    }

    private boolean showCursorOnMain(CursorState cursor) {
        if (cursor == null) return false;
        if (!Settings.canDrawOverlays(this)) {
            lastError = "悬浮窗权限已被关闭";
            return false;
        }
        ensureCursorWindowOnMain(cursor);
        if (cursor.x == 0 && cursor.y == 0) {
            int[] size = screenSize();
            screenW = size[0];
            screenH = size[1];
            if (DEFAULT_MOUSE.equals(cursor.id)) {
                cursor.x = screenW / 2;
                cursor.y = screenH / 2;
            } else {
                int index = 0;
                for (String id : cursors.keySet()) {
                    if (id.equals(cursor.id)) break;
                    index += 1;
                }
                cursor.x = Math.max(dp(20), Math.min(screenW - dp(20),
                        screenW / 2 + (index % 3 - 1) * dp(100)));
                cursor.y = Math.max(dp(20), Math.min(screenH - dp(20),
                        screenH / 2 + (index / 3) * dp(100) - dp(40)));
            }
        }
        placeCursorOnMain(cursor, cursor.x, cursor.y);
        if (!cursor.shown) {
            try {
                windowManager.addView(cursor.view, cursor.params);
                cursor.shown = true;
            } catch (Exception e) {
                lastError = "悬浮鼠标显示失败：" + shortMessage(e);
                cursor.shown = false;
            }
        }
        return cursor.shown;
    }

    private void hideCursorOnMain(CursorState cursor) {
        if (cursor == null) return;
        stopJoystickOnMain(cursor);
        if (cursor.animator != null) {
            cursor.animator.cancel();
            cursor.animator = null;
        }
        if (cursor.view != null) cursor.view.cancelPulse();
        if (cursor.shown && cursor.view != null) {
            try {
                windowManager.removeView(cursor.view);
            } catch (Exception ignored) {
            }
        }
        cursor.shown = false;
    }

    private void removeCursorOnMain(CursorState cursor) {
        if (cursor == null) return;
        hideCursorOnMain(cursor);
        cursors.remove(cursor.id);
    }

    private void placeCursorOnMain(CursorState cursor, int x, int y) {
        if (cursor == null || cursor.params == null) return;
        cursor.x = x;
        cursor.y = y;
        int tip = dp(CursorView.TIP_DP);
        cursor.params.x = Math.max(0, x - tip);
        cursor.params.y = Math.max(0, y - tip);
        if (cursor.shown && cursor.view != null) {
            try {
                windowManager.updateViewLayout(cursor.view, cursor.params);
            } catch (Exception ignored) {
            }
        }
    }

    private void animateCursorOnMain(final CursorState cursor, int toX, int toY, long duration) {
        if (cursor == null) return;
        stopJoystickOnMain(cursor);
        if (!cursor.shown) showCursorOnMain(cursor);
        int[] size = screenSize();
        screenW = size[0];
        screenH = size[1];
        final int targetX = clamp(toX, 0, screenW);
        final int targetY = clamp(toY, 0, screenH);
        if (cursor.animator != null) {
            cursor.animator.cancel();
            cursor.animator = null;
        }
        if (duration <= 0) {
            placeCursorOnMain(cursor, targetX, targetY);
            return;
        }
        final int fromX = cursor.x;
        final int fromY = cursor.y;
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(duration);
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float fraction = (Float) animation.getAnimatedValue();
                placeCursorOnMain(cursor,
                        Math.round(fromX + (targetX - fromX) * fraction),
                        Math.round(fromY + (targetY - fromY) * fraction));
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                placeCursorOnMain(cursor, targetX, targetY);
                if (cursor.animator == animation) {
                    cursor.animator = null;
                }
            }
        });
        cursor.animator = animator;
        animator.start();
        shown = true;
    }

    private void dragCursorOnMain(CursorState cursor, int x, int y, int x2, int y2, long duration) {
        if (cursor == null) return;
        stopJoystickOnMain(cursor);
        if (!cursor.shown) showCursorOnMain(cursor);
        int[] size = screenSize();
        screenW = size[0];
        screenH = size[1];
        int sx = clamp(x, 0, screenW);
        int sy = clamp(y, 0, screenH);
        int ex = clamp(x2, 0, screenW);
        int ey = clamp(y2, 0, screenH);
        if (cursor.animator != null) {
            cursor.animator.cancel();
            cursor.animator = null;
        }
        placeCursorOnMain(cursor, sx, sy);
        animateCursorOnMain(cursor, ex, ey, Math.max(100L, Math.min(duration, 2000L)));
    }

    private void startJoystickOnMain(final CursorState cursor, float jx, float jy, long durationMs) {
        if (cursor == null) return;
        stopJoystickOnMain(cursor);
        double magnitude = Math.hypot(jx, jy);
        if (magnitude < 1.0) return;
        if (magnitude > 100.0) {
            jx = (float) (jx * 100.0 / magnitude);
            jy = (float) (jy * 100.0 / magnitude);
        }
        cursor.joystickX = jx;
        cursor.joystickY = jy;
        cursor.joystickActive = true;
        if (!cursor.shown) showCursorOnMain(cursor);
        int[] size = screenSize();
        screenW = size[0];
        screenH = size[1];
        cursor.joystickLast = SystemClock.uptimeMillis();
        long applied = durationMs > 0L ? Math.min(durationMs, 60000L) : MAX_JOYSTICK_MS;
        cursor.joystickEndAt = cursor.joystickLast + applied;
        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                joystickTickOnMain(cursor);
            }
        };
        cursor.joystickTick = tick;
        mainHandler.postDelayed(tick, 40L);
    }

    private void joystickTickOnMain(final CursorState cursor) {
        if (cursor == null || !cursor.joystickActive) return;
        long now = SystemClock.uptimeMillis();
        if (cursor.joystickEndAt > 0L && now >= cursor.joystickEndAt) {
            stopJoystickOnMain(cursor);
            return;
        }
        long dtMs = Math.max(1L, Math.min(80L, now - cursor.joystickLast));
        cursor.joystickLast = now;
        double magnitude = Math.hypot(cursor.joystickX, cursor.joystickY);
        float speedFraction = (float) Math.min(1.0, magnitude / 100.0);
        float maxSpeed = Math.max(screenW, screenH) * 0.5f;
        float step = maxSpeed * speedFraction * (dtMs / 1000f);
        double angle = Math.atan2(cursor.joystickY, cursor.joystickX);
        int nx = clamp(Math.round(cursor.x + (float) Math.cos(angle) * step), 0, screenW);
        int ny = clamp(Math.round(cursor.y + (float) Math.sin(angle) * step), 0, screenH);
        placeCursorOnMain(cursor, nx, ny);
        if (cursor.joystickActive && cursor.joystickTick != null) {
            mainHandler.postDelayed(cursor.joystickTick, 40L);
        }
    }

    private void stopJoystickOnMain(CursorState cursor) {
        if (cursor == null) return;
        cursor.joystickActive = false;
        if (cursor.joystickTick != null) {
            mainHandler.removeCallbacks(cursor.joystickTick);
            cursor.joystickTick = null;
        }
    }

    private int clamp(int value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }

    private String colorHex(int color) {
        return String.format(Locale.ROOT, "#%06X", color & 0xFFFFFF);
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

    private String requestMouseId(JSONObject request) {
        String id = request.optString("mouse", "");
        return id == null || id.trim().isEmpty() ? DEFAULT_MOUSE : id.trim();
    }

    private JSONObject handleCommand(final JSONObject request) throws Exception {
        String cmd = request.optString("cmd", "");
        final String mouseId = requestMouseId(request);
        final int color = parseColor(request.optString("color", ""));
        final JSONObject result = new JSONObject();
        if ("ping".equals(cmd)) {
            result.put("ok", true);
            result.put("version", 3);
            result.put("running", true);
            result.put("count", cursors.size());
            return result;
        }
        if ("status".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    try {
                        CursorState cursor = cursors.get(mouseId);
                        result.put("ok", true);
                        result.put("running", true);
                        result.put("width", screenW);
                        result.put("height", screenH);
                        result.put("count", cursors.size());
                        result.put("id", cursor == null ? mouseId : cursor.id);
                        result.put("visible", cursor != null && cursor.shown);
                        result.put("x", cursor == null ? 0 : cursor.x);
                        result.put("y", cursor == null ? 0 : cursor.y);
                        result.put("color", cursor == null ? null : colorHex(cursor.color));
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("list".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    try {
                        JSONArray mice = new JSONArray();
                        for (CursorState cursor : cursors.values()) {
                            JSONObject item = new JSONObject();
                            item.put("id", cursor.id);
                            item.put("color", colorHex(cursor.color));
                            item.put("visible", cursor.shown);
                            item.put("x", cursor.x);
                            item.put("y", cursor.y);
                            mice.put(item);
                        }
                        result.put("ok", true);
                        result.put("width", screenW);
                        result.put("height", screenH);
                        result.put("count", cursors.size());
                        result.put("mice", mice);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("create".equals(cmd)) {
            final boolean alsoShow = request.optBoolean("show", false);
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    CursorState cursor = getOrCreateCursorOnMain(mouseId, color);
                    if (alsoShow) showCursorOnMain(cursor);
                    try {
                        result.put("ok", true);
                        result.put("id", cursor.id);
                        result.put("color", colorHex(cursor.color));
                        result.put("visible", cursor.shown);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("remove".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    CursorState cursor = cursors.get(mouseId);
                    removeCursorOnMain(cursor);
                    try {
                        result.put("ok", true);
                        result.put("count", cursors.size());
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("show".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    CursorState cursor = getOrCreateCursorOnMain(mouseId, color);
                    boolean visible = showCursorOnMain(cursor);
                    try {
                        result.put("ok", visible);
                        result.put("visible", visible);
                        if (!visible) result.put("error", lastError == null ? "overlay not visible" : lastError);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("joystick".equals(cmd)) {
            final float jx = (float) request.optDouble("joystick_x", request.optDouble("x", 0.0));
            final float jy = (float) request.optDouble("joystick_y", request.optDouble("y", 0.0));
            final long duration = Math.max(0L, Math.min(60000L, request.optLong("duration_ms", 0L)));
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    CursorState cursor = getOrCreateCursorOnMain(mouseId, color);
                    startJoystickOnMain(cursor, jx, jy, duration);
                    try {
                        result.put("ok", true);
                        result.put("active", cursor.joystickActive);
                        result.put("x", cursor.x);
                        result.put("y", cursor.y);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("joystick_stop".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    CursorState cursor = cursors.get(mouseId);
                    stopJoystickOnMain(cursor);
                    try {
                        result.put("ok", true);
                        result.put("active", false);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("hide".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    CursorState cursor = cursors.get(mouseId);
                    hideCursorOnMain(cursor);
                    try {
                        result.put("ok", true);
                        result.put("visible", cursor != null && cursor.shown);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("hide_all".equals(cmd)) {
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    for (CursorState cursor : cursors.values()) {
                        hideCursorOnMain(cursor);
                    }
                    try {
                        result.put("ok", true);
                        result.put("visible", false);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("move".equals(cmd)) {
            final int x = request.getInt("x");
            final int y = request.getInt("y");
            final long duration = Math.max(0L, Math.min(2000L, request.optLong("duration_ms", 120L)));
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    CursorState cursor = getOrCreateCursorOnMain(mouseId, color);
                    animateCursorOnMain(cursor, x, y, duration);
                    try {
                        result.put("ok", cursor.shown);
                        result.put("visible", cursor.shown);
                        result.put("x", cursor.x);
                        result.put("y", cursor.y);
                        if (!cursor.shown) result.put("error", lastError == null ? "overlay not visible" : lastError);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("drag".equals(cmd)) {
            final int x = request.getInt("x");
            final int y = request.getInt("y");
            final int x2 = request.getInt("x2");
            final int y2 = request.getInt("y2");
            final long duration = Math.max(100L, Math.min(2000L, request.optLong("duration_ms", 400L)));
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    CursorState cursor = getOrCreateCursorOnMain(mouseId, color);
                    dragCursorOnMain(cursor, x, y, x2, y2, duration);
                    try {
                        result.put("ok", cursor.shown);
                        result.put("visible", cursor.shown);
                        result.put("x2", x2);
                        result.put("y2", y2);
                        if (!cursor.shown) result.put("error", lastError == null ? "overlay not visible" : lastError);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("pulse".equals(cmd)) {
            final boolean right = "right".equalsIgnoreCase(request.optString("button", "left"));
            runOnMainSync(new Runnable() {
                @Override
                public void run() {
                    CursorState cursor = getOrCreateCursorOnMain(mouseId, color);
                    if (!cursor.shown) showCursorOnMain(cursor);
                    if (cursor.view != null) cursor.view.pulse(right);
                    try {
                        result.put("ok", cursor.shown);
                        result.put("visible", cursor.shown);
                        if (!cursor.shown) result.put("error", lastError == null ? "overlay not visible" : lastError);
                    } catch (Exception e) {
                        // result is already valid JSON.
                    }
                }
            });
            return result;
        }
        if ("draw_line".equals(cmd) || "draw_arrow".equals(cmd)
                || "draw_rect".equals(cmd) || "draw_circle".equals(cmd)) {
            final String command = cmd;
            final int x = request.getInt("x");
            final int y = request.getInt("y");
            final int drawColor = parseColor(request.optString("color", ""));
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
                        annotationView.addLine(x, y, x2, y2, drawColor, width);
                    } else if ("draw_arrow".equals(command)) {
                        annotationView.addArrow(x, y, x2, y2, drawColor, width);
                    } else if ("draw_rect".equals(command)) {
                        annotationView.addRect(x, y, x2, y2, drawColor, width);
                    } else {
                        annotationView.addCircle(x, y, radius, drawColor, width);
                    }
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
        if (value.isEmpty()) return DEFAULT_COLOR;
        final String lower = value.toLowerCase(Locale.ROOT);
        if ("red".equals(lower)) return Color.rgb(255, 59, 48);
        if ("green".equals(lower)) return Color.rgb(52, 199, 89);
        if ("yellow".equals(lower)) return Color.rgb(255, 204, 0);
        if ("orange".equals(lower)) return Color.rgb(255, 149, 0);
        if ("white".equals(lower)) return Color.WHITE;
        if ("black".equals(lower)) return Color.BLACK;
        if ("blue".equals(lower)) return DEFAULT_COLOR;
        try {
            return Color.parseColor(value);
        } catch (Exception ignored) {
            return DEFAULT_COLOR;
        }
    }

    private String shortMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.isEmpty() ? e.getClass().getSimpleName() : message;
    }
}
