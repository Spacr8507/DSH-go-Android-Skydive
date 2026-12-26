package com.dshgo.uhid;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs as the Android shell user through app_process:
 *
 *   app_process -Djava.class.path=/data/local/tmp/dsh-uhid-mouse.dex \
 *       /system/bin com.dshgo.uhid.UhidMouseDaemon 39218
 *
 * Creates a real kernel HID pointer through /dev/uhid. Android's own input
 * stack draws the system mouse cursor. This daemon only moves/hides that
 * cursor; real taps and swipes are still executed by DSH Go's phone-control
 * bridge, which keeps its confirmation and safety rules in force.
 */
public class UhidMouseDaemon {
    private static final int PORT_DEFAULT = 39218;
    private static final int EVENT_SIZE = 4376;
    private static final int EV_DESTROY = 1;
    private static final int EV_START = 2;
    private static final int EV_OPEN = 4;
    private static final int EV_CREATE2 = 11;
    private static final int EV_INPUT2 = 12;
    private static final int REPORT_SIZE = 10;
    private static final int BUS_USB = 0x03;
    private static final int VENDOR_ID = 0x1209;
    private static final int PRODUCT_ID = 0x5359;

    /**
     * Absolute Digitizer/Puck pointer descriptor, adapted from the Linux HID
     * Digitzer/Puck layout. Usage 0x21 (Puck) makes Android treat the axes as a
     * normal mouse cursor instead of a touch screen.
     */
    private static final int[] REPORT_DESC = new int[]{
            0x05, 0x0D, 0x09, 0x01, (byte) 0xA1, 0x01, 0x09, 0x21, (byte) 0xA1, 0x00,
            0x09, 0x42, 0x09, 0x32, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x02, (byte) 0x81, 0x02,
            0x75, 0x06, 0x95, 0x01, (byte) 0x81, 0x01,
            0x05, 0x01, 0x09, 0x01, (byte) 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x05, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x05, (byte) 0x81, 0x02,
            0x75, 0x03, 0x95, 0x01, (byte) 0x81, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x15, 0x00, 0x26, (byte) 0xFF, 0x7F, 0x75, 0x10, 0x95, 0x02, (byte) 0x81, 0x02,
            0x75, 0x08, 0x95, 0x02, (byte) 0x81, 0x01,
            0x09, 0x38, 0x15, (byte) 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x01, (byte) 0x81, 0x06,
            0x05, 0x0C, 0x0A, 0x38, 0x02, (byte) 0x81, 0x06,
            (byte) 0xC0, (byte) 0xC0, (byte) 0xC0,
    };

    private static final Object WRITE_LOCK = new Object();
    private static volatile FileDescriptor uhidFd;
    private static volatile boolean running = true;
    private static volatile boolean kernelStarted = false;
    private static volatile boolean kernelOpened = false;
    private static volatile boolean visible = false;
    private static volatile String lastError = "";
    private static volatile int width = 1600;
    private static volatile int height = 1050;
    private static volatile int cursorX = 800;
    private static volatile int cursorY = 525;
    private static final AtomicInteger dragGeneration = new AtomicInteger(0);

    public static void main(String[] args) {
        int port = PORT_DEFAULT;
        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException ignored) {
                // Keep the default port.
            }
        }
        try {
            uhidFd = Os.open("/dev/uhid", OsConstants.O_RDWR, 0);
        } catch (Exception e) {
            System.err.println("DSH_UHID_ERROR open /dev/uhid: " + describe(e));
            System.exit(2);
        }
        startReader();
        try {
            createDevice();
        } catch (Exception e) {
            System.err.println("DSH_UHID_ERROR create device: " + describe(e));
            System.exit(3);
        }
        try {
            ServerSocket server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 8);
            System.out.println("DSH_UHID_READY port=" + port + " uid=" + Os.getuid());
            System.out.flush();
            while (running) {
                final Socket client = server.accept();
                Thread worker = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handleClient(client);
                    }
                }, "dsh-uhid-client");
                worker.setDaemon(true);
                worker.start();
            }
        } catch (Exception e) {
            System.err.println("DSH_UHID_ERROR server: " + describe(e));
            System.exit(4);
        }
    }

    private static void startReader() {
        Thread reader = new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] buffer = new byte[EVENT_SIZE];
                while (running && uhidFd != null) {
                    try {
                        int n = Os.read(uhidFd, buffer, 0, buffer.length);
                        if (n < 4) continue;
                        int type = getIntLE(buffer, 0);
                        if (type == EV_START) {
                            kernelStarted = true;
                        } else if (type == EV_OPEN) {
                            kernelOpened = true;
                        }
                    } catch (Exception e) {
                        if (running) {
                            lastError = "read: " + describe(e);
                        }
                        break;
                    }
                }
            }
        }, "dsh-uhid-reader");
        reader.setDaemon(true);
        reader.start();
    }

    private static void createDevice() throws Exception {
        int[] center = center();
        byte[] event = new byte[EVENT_SIZE];
        putIntLE(event, 0, EV_CREATE2);
        putString(event, 4, 128, "DSH Skydive Virtual Mouse");
        putString(event, 4 + 128, 64, "");
        putString(event, 4 + 192, 64, "");
        putShortLE(event, 4 + 256, REPORT_DESC.length);
        putShortLE(event, 4 + 258, BUS_USB);
        putIntLE(event, 4 + 260, VENDOR_ID);
        putIntLE(event, 4 + 264, PRODUCT_ID);
        putIntLE(event, 4 + 268, 1);
        putIntLE(event, 4 + 272, 0);
        for (int i = 0; i < REPORT_DESC.length; i++) {
            event[4 + 276 + i] = (byte) REPORT_DESC[i];
        }
        writeEvent(event);

        long deadline = System.currentTimeMillis() + 2000L;
        while (!kernelStarted && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L);
        }
        cursorX = center[0];
        cursorY = center[1];
        visible = true;
        sendHover(cursorX, cursorY);
    }

    private static void handleClient(Socket socket) {
        try {
            socket.setSoTimeout(30000);
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            PrintWriter writer = new PrintWriter(socket.getOutputStream(), true);
            String line;
            while ((line = reader.readLine()) != null) {
                String reply = handleCommand(line.trim());
                writer.println(reply);
            }
        } catch (Exception ignored) {
            // A closed client is normal.
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static String handleCommand(String line) {
        if (line.isEmpty()) return "ERR EMPTY";
        String[] parts = line.split("\\s+");
        String command = parts[0].toUpperCase();
        try {
            if ("PING".equals(command)) {
                return "OK PING uid=" + Os.getuid() + " started=" + (kernelStarted ? 1 : 0)
                        + " opened=" + (kernelOpened ? 1 : 0) + " mode=uhid";
            }
            if ("STATUS".equals(command)) {
                return "OK STATUS visible=" + (visible ? 1 : 0) + " width=" + width + " height=" + height
                        + " x=" + cursorX + " y=" + cursorY + " started=" + (kernelStarted ? 1 : 0)
                        + " opened=" + (kernelOpened ? 1 : 0);
            }
            if ("SIZE".equals(command) && parts.length >= 3) {
                int w = Integer.parseInt(parts[1]);
                int h = Integer.parseInt(parts[2]);
                if (w < 100 || h < 100 || w > 10000 || h > 10000) return "ERR SIZE_RANGE";
                width = w;
                height = h;
                cursorX = clamp(cursorX, 0, width - 1);
                cursorY = clamp(cursorY, 0, height - 1);
                return "OK SIZE " + width + " " + height;
            }
            if ("SHOW".equals(command)) {
                visible = true;
                sendHover(cursorX, cursorY);
                return "OK SHOW";
            }
            if ("HIDE".equals(command)) {
                visible = false;
                sendFlags(0, cursorX, cursorY);
                return "OK HIDE";
            }
            if ("MOVE".equals(command) && parts.length >= 3) {
                int x = clamp(Integer.parseInt(parts[1]), 0, width - 1);
                int y = clamp(Integer.parseInt(parts[2]), 0, height - 1);
                cursorX = x;
                cursorY = y;
                visible = true;
                sendHover(cursorX, cursorY);
                return "OK MOVE " + cursorX + " " + cursorY;
            }
            if ("DRAG".equals(command) && parts.length >= 6) {
                final int x = clamp(Integer.parseInt(parts[1]), 0, width - 1);
                final int y = clamp(Integer.parseInt(parts[2]), 0, height - 1);
                final int x2 = clamp(Integer.parseInt(parts[3]), 0, width - 1);
                final int y2 = clamp(Integer.parseInt(parts[4]), 0, height - 1);
                final int duration = Math.max(50, Math.min(2000, Integer.parseInt(parts[5])));
                visible = true;
                final int generation = dragGeneration.incrementAndGet();
                Thread thread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        long start = System.currentTimeMillis();
                        while (running && generation == dragGeneration.get()) {
                            float t = Math.min(1f, (System.currentTimeMillis() - start) / (float) duration);
                            int px = Math.round(x + (x2 - x) * t);
                            int py = Math.round(y + (y2 - y) * t);
                            cursorX = px;
                            cursorY = py;
                            sendHover(px, py);
                            if (t >= 1f) break;
                            try {
                                Thread.sleep(12L);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                    }
                }, "dsh-uhid-drag");
                thread.setDaemon(true);
                thread.start();
                return "OK DRAG";
            }
            if ("QUIT".equals(command)) {
                running = false;
                System.out.println("DSH_UHID_QUIT");
                return "OK QUIT";
            }
            return "ERR UNKNOWN";
        } catch (Exception e) {
            lastError = describe(e);
            return "ERR " + describe(e);
        }
    }

    private static void sendHover(int x, int y) {
        sendFlags(0x02, x, y);
    }

    private static void sendFlags(int flags, int x, int y) {
        if (uhidFd == null) return;
        int nx = normalize(x, width);
        int ny = normalize(y, height);
        byte[] report = new byte[REPORT_SIZE];
        report[0] = (byte) flags;
        report[1] = 0;
        report[2] = (byte) (nx & 0xFF);
        report[3] = (byte) ((nx >> 8) & 0xFF);
        report[4] = (byte) (ny & 0xFF);
        report[5] = (byte) ((ny >> 8) & 0xFF);
        report[6] = 0;
        report[7] = 0;
        report[8] = 0;
        report[9] = 0;

        byte[] event = new byte[EVENT_SIZE];
        putIntLE(event, 0, EV_INPUT2);
        putShortLE(event, 4, REPORT_SIZE);
        System.arraycopy(report, 0, event, 6, REPORT_SIZE);
        try {
            writeEvent(event);
        } catch (Exception e) {
            lastError = "write: " + describe(e);
        }
    }

    private static void writeEvent(byte[] event) throws Exception {
        synchronized (WRITE_LOCK) {
            FileDescriptor fd = uhidFd;
            if (fd == null) throw new IllegalStateException("uhid not open");
            int written = Os.write(fd, event, 0, event.length);
            if (written != event.length) {
                throw new IllegalStateException("short uhid write " + written + "/" + event.length);
            }
        }
    }

    private static int normalize(int value, int extent) {
        if (extent <= 1) return 0;
        int clamped = clamp(value, 0, extent - 1);
        return Math.round(clamped * 32767f / (extent - 1));
    }

    private static int[] center() {
        return new int[]{Math.max(0, width / 2), Math.max(0, height / 2)};
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) return min;
        if (value > max) return max;
        return value;
    }

    private static void putString(byte[] target, int offset, int length, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        int count = Math.min(bytes.length, length - 1);
        System.arraycopy(bytes, 0, target, offset, count);
    }

    private static void putShortLE(byte[] target, int offset, int value) {
        target[offset] = (byte) (value & 0xFF);
        target[offset + 1] = (byte) ((value >> 8) & 0xFF);
    }

    private static void putIntLE(byte[] target, int offset, int value) {
        target[offset] = (byte) (value & 0xFF);
        target[offset + 1] = (byte) ((value >> 8) & 0xFF);
        target[offset + 2] = (byte) ((value >> 16) & 0xFF);
        target[offset + 3] = (byte) ((value >> 24) & 0xFF);
    }

    private static int getIntLE(byte[] source, int offset) {
        return (source[offset] & 0xFF)
                | ((source[offset + 1] & 0xFF) << 8)
                | ((source[offset + 2] & 0xFF) << 16)
                | ((source[offset + 3] & 0xFF) << 24);
    }

    private static String describe(Throwable t) {
        String message = t.getMessage();
        return t.getClass().getSimpleName() + (message == null || message.isEmpty() ? "" : ": " + message);
    }
}
