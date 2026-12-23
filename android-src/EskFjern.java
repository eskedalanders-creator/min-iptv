package no.minitv.app;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.view.Display;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Fjernstyring av pinnen fra egne enheter via Tailscale.
 * Lytter bare på Tailscale-adressen (tun-grensesnitt, 100.64.0.0/10) – aldri på wifi/hotellnett – og krever koden som vises på TV-en.
 * Egen prosess (:fjern), så den også kan starte appen på nytt hvis den henger. Leser ikke hendelser fra andre apper.
 */
public class EskFjern extends AccessibilityService {
    static final int PORT = 8099;
    private volatile boolean run;
    private volatile ServerSocket srv;
    private Thread loop;
    private final ExecutorService pool = new ThreadPoolExecutor(0, 6, 30, TimeUnit.SECONDS, new SynchronousQueue<>(), (r, e) -> { throw new java.util.concurrent.RejectedExecutionException(); });
    private int wrong = 0;
    private long lockUntil = 0;

    /* ---------- Delt oppsett (leses også av NetToolsPlugin i hovedprosessen) ---------- */
    static File cfgFile(Context c) { return new File(c.getFilesDir(), "fjern.json"); }
    static File offFile(Context c) { return new File(c.getFilesDir(), "fjern-av"); }

    static synchronized JSONObject cfg(Context c, boolean fresh) {
        File f = cfgFile(c);
        if (!fresh && f.exists()) {
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] b = new byte[(int) f.length()]; int n = 0, k;
                while (n < b.length && (k = in.read(b, n, b.length - n)) > 0) n += k;
                JSONObject o = new JSONObject(new String(b, 0, n, StandardCharsets.UTF_8));
                if (o.optString("code").length() == 8 && o.optString("tok").length() == 64) return o;
            } catch (Exception ignored) { }
        }
        try {
            SecureRandom r = new SecureRandom(); byte[] t = new byte[32]; r.nextBytes(t);
            StringBuilder s = new StringBuilder(); for (byte x : t) s.append(String.format("%02x", x));
            JSONObject o = new JSONObject().put("code", String.format(java.util.Locale.ROOT, "%08d", r.nextInt(100000000))).put("tok", s.toString());
            File tmp = new File(c.getFilesDir(), "fjern.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(o.toString().getBytes(StandardCharsets.UTF_8)); }
            tmp.renameTo(f);
            return o;
        } catch (Exception e) { return new JSONObject(); }
    }

    private static boolean ts(InetAddress a) { byte[] b = a.getAddress(); return b.length == 4 && (b[0] & 255) == 100 && (b[1] & 192) == 64; }

    /** Tailscale-adressen, bare fra tun-grensesnittet (hotell/Starlink kan også bruke 100.64/10 på wifi). */
    static InetAddress tsAddr() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || !n.getName().startsWith("tun")) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) if (a instanceof Inet4Address && ts(a)) return a;
            }
        } catch (Exception ignored) { }
        return null;
    }

    /* ---------- Livsløp ---------- */
    @Override protected void onServiceConnected() {
        if (run) return;
        run = true; cfg(this, false);
        loop = new Thread(this::serve, "esk-fjern"); loop.setDaemon(true); loop.start();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override public void onDestroy() { run = false; close(); pool.shutdownNow(); super.onDestroy(); }
    private void close() { try { ServerSocket s = srv; srv = null; if (s != null) s.close(); } catch (Exception ignored) { } }

    private void serve() {
        while (run) {
            InetAddress a = offFile(this).exists() ? null : tsAddr();
            if (a == null) { sleep(5000); continue; }
            try {
                ServerSocket s = new ServerSocket(); s.setReuseAddress(true); s.bind(new InetSocketAddress(a, PORT), 8); s.setSoTimeout(5000); srv = s;
                while (run && !s.isClosed()) {
                    try {
                        final Socket c = s.accept();
                        if (!ts(c.getInetAddress())) { c.close(); continue; }
                        try { pool.execute(() -> handle(c)); } catch (Exception busy) { c.close(); }
                    } catch (SocketTimeoutException t) {
                        if (offFile(this).exists() || !a.equals(tsAddr())) break;
                    }
                }
            } catch (Exception e) { sleep(3000); }
            close();
        }
    }
    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    /* ---------- HTTP ---------- */
    private static String line(InputStream in, int[] left) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); int c;
        while ((c = in.read()) >= 0) { if (--left[0] < 0) throw new Exception("for stor"); if (c == '\n') break; if (c != '\r') b.write(c); }
        return b.toString("UTF-8");
    }
    private static void send(Socket s, String st, String type, byte[] body, String extra) throws Exception {
        OutputStream o = s.getOutputStream();
        o.write(("HTTP/1.1 " + st + "\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n" + extra + "\r\n").getBytes(StandardCharsets.UTF_8));
        o.write(body); o.flush();
    }
    private static void txt(Socket s, String st, String t) throws Exception { send(s, st, "application/json; charset=utf-8", t.getBytes(StandardCharsets.UTF_8), ""); }
    private static boolean same(String a, String b) { return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8)); }

    private void handle(Socket c) {
        try (Socket s = c) {
            s.setSoTimeout(8000);
            InputStream in = new java.io.BufferedInputStream(s.getInputStream()); int[] left = {8192};
            String[] rq = line(in, left).split(" "); if (rq.length < 2) return;
            String cookie = "", h; boolean own = false; int len = 0;
            while (!(h = line(in, left)).isEmpty()) {
                String l = h.toLowerCase(java.util.Locale.ROOT);
                if (l.startsWith("cookie:")) cookie = h.substring(7);
                else if (l.startsWith("content-length:")) len = Integer.parseInt(l.substring(15).trim());
                else if (l.startsWith("x-esk:")) own = true;
            }
            if (len < 0 || len > 2048) { txt(s, "413 Too Large", "{}"); return; }
            byte[] b = new byte[len]; int n = 0, k; while (n < len && (k = in.read(b, n, len - n)) > 0) n += k;
            String body = new String(b, 0, n, StandardCharsets.UTF_8), p = rq[1]; boolean post = "POST".equals(rq[0]);
            JSONObject cf = cfg(this, false); String tok = cf.optString("tok"); boolean ok = false;
            for (String x : cookie.split(";")) { x = x.trim(); if (tok.length() == 64 && x.startsWith("esk=") && same(x.substring(4), tok)) ok = true; }

            if (!post && p.equals("/")) {
                ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] buf = new byte[8192];
                try (InputStream f = getAssets().open("public/fjern.html")) { while ((k = f.read(buf)) > 0) o.write(buf, 0, k); }
                send(s, "200 OK", "text/html; charset=utf-8", o.toByteArray(), "Content-Security-Policy: default-src 'none'; img-src 'self' blob:; connect-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'\r\n"); return;
            }
            if (post && !own) { txt(s, "403 Forbidden", "{}"); return; }
            if (post && p.equals("/login")) { login(s, body.trim(), cf); return; }
            if (!ok) { txt(s, "401 Unauthorized", "{}"); return; }
            if (!post && p.startsWith("/s")) { shot(s); return; }
            if (!post && p.equals("/i")) { txt(s, "200 OK", info().toString()); return; }
            if (post && p.startsWith("/k/")) { txt(s, "200 OK", "{\"ok\":" + key(p.substring(3)) + "}"); return; }
            if (post && p.startsWith("/o/")) { txt(s, "200 OK", "{\"ok\":" + open(p.substring(3)) + "}"); return; }
            if (post && p.equals("/t")) { txt(s, "200 OK", "{\"ok\":" + type(body) + "}"); return; }
            txt(s, "404 Not Found", "{}");
        } catch (Exception ignored) { }
    }

    private synchronized void login(Socket s, String code, JSONObject cf) throws Exception {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < lockUntil) { txt(s, "429 Too Many Requests", "{\"ok\":false,\"vent\":" + ((lockUntil - now) / 1000 + 1) + "}"); return; }
        if (cf.optString("code").length() != 8 || !same(code.replace(" ", ""), cf.optString("code"))) {
            if (++wrong >= 5) { wrong = 0; lockUntil = now + 300000; }
            txt(s, "401 Unauthorized", "{\"ok\":false}"); return;
        }
        wrong = 0;
        send(s, "200 OK", "application/json", "{\"ok\":true}".getBytes(StandardCharsets.UTF_8), "Set-Cookie: esk=" + cf.optString("tok") + "; Path=/; Max-Age=31536000; HttpOnly; SameSite=Strict\r\n");
    }

    /* ---------- Handlinger ---------- */
    private boolean awake() { return ((PowerManager) getSystemService(POWER_SERVICE)).isInteractive(); }
    private boolean wake() {
        if (awake()) return true;
        startActivity(new Intent(this, EskVekk.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        for (int i = 0; i < 20 && !awake(); i++) sleep(150);
        return awake();
    }
    private boolean media(int code) {
        AudioManager m = (AudioManager) getSystemService(AUDIO_SERVICE);
        m.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code)); m.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code)); return true;
    }
    private boolean vol(int d) { ((AudioManager) getSystemService(AUDIO_SERVICE)).adjustSuggestedStreamVolume(d, AudioManager.STREAM_MUSIC, AudioManager.FLAG_SHOW_UI); return true; }

    private boolean key(String k) {
        switch (k) {
            case "up": return performGlobalAction(16);      // GLOBAL_ACTION_DPAD_* (Android 13+)
            case "down": return performGlobalAction(17);
            case "left": return performGlobalAction(18);
            case "right": return performGlobalAction(19);
            case "ok": return performGlobalAction(20);
            case "back": return performGlobalAction(GLOBAL_ACTION_BACK);
            case "home": return performGlobalAction(GLOBAL_ACTION_HOME);
            case "power": return performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
            case "sleep": return performGlobalAction(8);    // LOCK_SCREEN
            case "wake": return wake();
            case "play": return media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            case "volup": return vol(AudioManager.ADJUST_RAISE);
            case "voldn": return vol(AudioManager.ADJUST_LOWER);
            case "mute": return vol(AudioManager.ADJUST_TOGGLE_MUTE);
            default: return false;
        }
    }

    private boolean open(String a) {
        try {
            if (!awake()) wake();
            Intent i = null;
            if (a.equals("univers") || a.equals("restart")) {
                if (a.equals("restart")) {
                    for (ActivityManager.RunningAppProcessInfo p : ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getRunningAppProcesses())
                        if (p.uid == Process.myUid() && p.processName.equals(getPackageName())) Process.killProcess(p.pid);
                    sleep(900);
                }
                i = new Intent(this, MainActivity.class);
            } else if (a.equals("settings")) i = new Intent(Settings.ACTION_SETTINGS);
            else {
                String[] pk = a.equals("tv2") ? new String[]{"no.tv2.sumo"} : a.equals("nrk") ? new String[]{"no.nrk.tv"} : a.equals("netflix") ? new String[]{"com.netflix.ninja"}
                        : a.equals("youtube") ? new String[]{"com.google.android.youtube.tv"} : a.equals("tailscale") ? new String[]{"com.tailscale.ipn"} : new String[0];
                for (String x : pk) { i = getPackageManager().getLeanbackLaunchIntentForPackage(x); if (i == null) i = getPackageManager().getLaunchIntentForPackage(x); }
            }
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); return true;
        } catch (Exception e) { return false; }
    }

    /** Skriver i feltet som er valgt på TV-en (samme vei som et tastatur, virker også i nettsider). */
    private boolean type(String t) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            android.accessibilityservice.InputMethod im = getInputMethod();
            android.accessibilityservice.InputMethod.AccessibilityInputConnection ic = im == null ? null : im.getCurrentInputConnection();
            android.view.inputmethod.EditorInfo ei = im == null ? null : im.getCurrentInputEditorInfo();
            if (ic != null && im.getCurrentInputStarted() && ei != null && ei.inputType != 0) { ic.commitText(t, 1, null); return true; }
        }
        AccessibilityNodeInfo r = getRootInActiveWindow(), f = r == null ? null : r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (f == null || !f.isEditable()) return false;
        Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t);
        return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }

    private JSONObject info() throws Exception {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo(); ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m);
        AccessibilityNodeInfo r = getRootInActiveWindow();
        return new JSONObject().put("awake", awake()).put("app", r == null || r.getPackageName() == null ? "" : r.getPackageName().toString()).put("mem", m.availMem >> 20)
                .put("up", android.os.SystemClock.elapsedRealtime() / 60000).put("name", Settings.Global.getString(getContentResolver(), "device_name"));
    }

    private void shot(Socket s) throws Exception {
        if (!awake()) { txt(s, "409 Conflict", "{\"awake\":false}"); return; }
        final CountDownLatch l = new CountDownLatch(1); final byte[][] out = {null};
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult r) {
                try {
                    Bitmap hw = Bitmap.wrapHardwareBuffer(r.getHardwareBuffer(), r.getColorSpace()), sw = hw.copy(Bitmap.Config.RGB_565, false), sm = Bitmap.createScaledBitmap(sw, 800, 800 * sw.getHeight() / sw.getWidth(), true);
                    ByteArrayOutputStream o = new ByteArrayOutputStream(); sm.compress(Bitmap.CompressFormat.JPEG, 60, o); out[0] = o.toByteArray();
                    r.getHardwareBuffer().close(); hw.recycle(); if (sm != sw) sm.recycle(); sw.recycle();
                } catch (Throwable ignored) { }
                l.countDown();
            }
            @Override public void onFailure(int e) { l.countDown(); }
        });
        l.await(5, TimeUnit.SECONDS);
        if (out[0] == null) txt(s, "503 Unavailable", "{}"); else send(s, "200 OK", "image/jpeg", out[0], "");
    }
}
