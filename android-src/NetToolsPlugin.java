package no.minitv.app;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.TrafficStats;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.StatFs;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Nettverk for reise: status (wifi-signal, målt nett, innlogging kreves, VPN/Tailscale), databruk, lagring og minne.
 * Overvåker bare mens appen er i forgrunnen (ingen bakgrunnstjeneste).
 * portal(): åpner hotellets innloggingsside i et eget vindu og lukker det når nettet virker.
 */
@CapacitorPlugin(name = "NetTools")
public class NetToolsPlugin extends Plugin {
    private ConnectivityManager.NetworkCallback cb;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView portal;
    private OnBackPressedCallback portalBack;
    private Runnable portalPoll;

    private ConnectivityManager cm() { return (ConnectivityManager) getContext().getSystemService(Context.CONNECTIVITY_SERVICE); }

    private JSObject state() {
        JSObject r = new JSObject();
        try {
            ConnectivityManager c = cm();
            Network n = c.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : c.getNetworkCapabilities(n);
            boolean vpn = false;
            for (Network x : c.getAllNetworks()) {
                NetworkCapabilities xc = c.getNetworkCapabilities(x);
                if (xc != null && xc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) vpn = true;
            }
            r.put("online", nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
            r.put("validated", nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
            r.put("captive", nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL));
            r.put("metered", c.isActiveNetworkMetered());
            r.put("vpn", vpn);
            String t = "ingen";
            if (nc != null) {
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) t = "wifi";
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) t = "kabel";
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) t = "mobil";
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) t = "vpn";
                r.put("downKbps", nc.getLinkDownstreamBandwidthKbps());
            }
            r.put("transport", t);
            if ("wifi".equals(t)) {
                try {
                    WifiManager wm = (WifiManager) getContext().getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                    WifiInfo wi = wm.getConnectionInfo();
                    if (wi != null) {
                        r.put("rssi", wi.getRssi());
                        r.put("linkMbps", wi.getLinkSpeed());
                        r.put("freqMHz", wi.getFrequency());
                        String ssid = wi.getSSID();
                        if (ssid != null && !ssid.contains("unknown ssid")) r.put("ssid", ssid.replace("\"", ""));
                    }
                } catch (Exception ignored) { }
            }
            try {
                LinkProperties lp = n == null ? null : c.getLinkProperties(n);
                if (lp != null && android.os.Build.VERSION.SDK_INT >= 28 && lp.isPrivateDnsActive()) r.put("privateDns", lp.getPrivateDnsServerName() == null ? "automatisk" : lp.getPrivateDnsServerName());
            } catch (Exception ignored) { }
        } catch (Exception e) { r.put("err", String.valueOf(e.getMessage())); }
        try {
            int uid = Process.myUid();
            r.put("rxAll", TrafficStats.getTotalRxBytes());
            r.put("txAll", TrafficStats.getTotalTxBytes());
            r.put("rxApp", TrafficStats.getUidRxBytes(uid));
            r.put("txApp", TrafficStats.getUidTxBytes(uid));
        } catch (Exception ignored) { }
        try {
            StatFs fs = new StatFs(getContext().getFilesDir().getAbsolutePath());
            r.put("diskFree", fs.getAvailableBytes());
            r.put("diskTotal", fs.getTotalBytes());
        } catch (Exception ignored) { }
        try {
            ActivityManager am = (ActivityManager) getContext().getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            r.put("memAvail", mi.availMem);
            r.put("memTotal", mi.totalMem);
            r.put("memLow", mi.lowMemory);
            Debug.MemoryInfo dm = new Debug.MemoryInfo();
            Debug.getMemoryInfo(dm);
            r.put("memApp", (long) dm.getTotalPss() * 1024L);
        } catch (Exception ignored) { }
        try {
            PackageInfo pi = getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0);
            r.put("version", pi.versionName);
            r.put("pkg", getContext().getPackageName());
        } catch (Exception ignored) { }
        return r;
    }

    @PluginMethod
    public void status(PluginCall call) { call.resolve(state()); }

    @Override
    protected void handleOnResume() {
        super.handleOnResume();
        if (cb != null) return;
        cb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { emit(); }
            @Override public void onLost(Network n) { emit(); }
            @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) { emit(); }
        };
        try { cm().registerNetworkCallback(new NetworkRequest.Builder().build(), cb); } catch (Exception e) { cb = null; }
    }

    private long lastEmit = 0;
    private void emit() {
        long now = System.currentTimeMillis();
        if (now - lastEmit < 1500) return;
        lastEmit = now;
        try { notifyListeners("net", state()); } catch (Exception ignored) { }
    }

    @Override
    protected void handleOnPause() {
        super.handleOnPause();
        if (cb != null) { try { cm().unregisterNetworkCallback(cb); } catch (Exception ignored) { } cb = null; }
    }

    /* ---- Innlogging på hotell-wifi ---- */
    private void endPortal(boolean ok) {
        if (portalPoll != null) { main.removeCallbacks(portalPoll); portalPoll = null; }
        if (portalBack != null) { portalBack.remove(); portalBack = null; }
        if (portal != null) {
            WebView w = portal; portal = null;
            try { ((ViewGroup) w.getParent()).removeView(w); } catch (Exception ignored) { }
            try { w.destroy(); } catch (Exception ignored) { }
        }
        JSObject o = new JSObject(); o.put("online", ok);
        try { notifyListeners("portal", o); } catch (Exception ignored) { }
    }

    private static boolean internetOk() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://connectivitycheck.gstatic.com/generate_204").openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(4000); c.setReadTimeout(4000); c.setUseCaches(false);
            return c.getResponseCode() == 204;
        } catch (Exception e) { return false; } finally { if (c != null) c.disconnect(); }
    }

    @PluginMethod
    public void portal(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            if (portal != null) { call.resolve(); return; }
            WebView w = new WebView(getActivity());
            portal = w;
            w.setBackgroundColor(Color.WHITE);
            w.getSettings().setJavaScriptEnabled(true);
            w.getSettings().setDomStorageEnabled(true);
            w.getSettings().setAllowFileAccess(false);
            w.getSettings().setAllowContentAccess(false);
            w.setWebViewClient(new WebViewClient());
            w.setFocusable(true);
            ViewGroup root = getActivity().findViewById(android.R.id.content);
            root.addView(w, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            w.requestFocus();
            w.loadUrl("http://connectivitycheck.gstatic.com/generate_204");
            portalBack = new OnBackPressedCallback(true) {
                @Override public void handleOnBackPressed() { if (portal != null && portal.canGoBack()) portal.goBack(); else endPortal(false); }
            };
            getActivity().getOnBackPressedDispatcher().addCallback(getActivity(), portalBack);
            portalPoll = new Runnable() {
                int n = 0;
                @Override public void run() {
                    if (portal == null) return;
                    new Thread(() -> {
                        boolean ok = internetOk();
                        main.post(() -> {
                            if (portal == null) return;
                            if (ok && n > 0) endPortal(true);
                            else if (++n < 200) main.postDelayed(portalPoll, 3000);
                        });
                    }).start();
                }
            };
            main.postDelayed(portalPoll, 3000);
            call.resolve();
        });
    }

    @PluginMethod
    public void closePortal(PluginCall call) { getActivity().runOnUiThread(() -> { endPortal(false); call.resolve(); }); }

    @Override
    protected void handleOnDestroy() {
        if (cb != null) { try { cm().unregisterNetworkCallback(cb); } catch (Exception ignored) { } cb = null; }
        super.handleOnDestroy();
    }

    /** Henter en stor liste strømmende og sender bare valgte kategorier og felter videre i små porsjoner. */
    @PluginMethod
    public void catalog(final PluginCall call) {
        final String url = call.getString("url"), id = call.getString("id"), kind = call.getString("kind", "vod");
        final java.util.HashSet<String> cats = new java.util.HashSet<>();
        try { com.getcapacitor.JSArray a = call.getArray("cats"); for (int i = 0; a != null && i < a.length(); i++) cats.add(a.getString(i)); } catch (Exception ignored) { }
        if (url == null || !url.matches("(?i)^https?://.*")) { call.reject("ugyldig adresse"); return; }
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(20000); c.setReadTimeout(60000);
                c.setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20");
                int st = c.getResponseCode();
                JSObject res = new JSObject(); res.put("status", st); res.put("retryAfter", c.getHeaderField("Retry-After"));
                int total = 0, batches = 0;
                if (st >= 200 && st < 300) {
                    boolean live = "live".equals(kind), ser = "ser".equals(kind);
                    org.json.JSONArray out = new org.json.JSONArray();
                    try (android.util.JsonReader r = new android.util.JsonReader(new java.io.InputStreamReader(new java.io.BufferedInputStream(c.getInputStream(), 65536), "UTF-8"))) {
                        r.setLenient(true);
                        r.beginArray();
                        while (r.hasNext()) {
                            if (r.peek() != android.util.JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                            String sid = "", name = "", logo = "", cat = "", ext = "", rt = "", ad = "", genre = "", rt5 = "";
                            r.beginObject();
                            while (r.hasNext()) {
                                String k = r.nextName();
                                switch (k) {
                                    case "stream_id": if (!ser) sid = val(r); else r.skipValue(); break;
                                    case "series_id": if (ser) sid = val(r); else r.skipValue(); break;
                                    case "name": name = val(r); break;
                                    case "stream_icon": if (!ser) logo = val(r); else r.skipValue(); break;
                                    case "cover": if (ser) logo = val(r); else r.skipValue(); break;
                                    case "category_id": cat = val(r); break;
                                    case "container_extension": ext = val(r); break;
                                    case "rating": rt = val(r); break;
                                    case "rating_5based": rt5 = val(r); break;
                                    case "added": if (!ser) ad = val(r); else r.skipValue(); break;
                                    case "last_modified": if (ser) ad = val(r); else r.skipValue(); break;
                                    case "genre": genre = val(r); break;
                                    default: r.skipValue();
                                }
                            }
                            r.endObject();
                            total++;
                            if (sid.isEmpty() || !cats.contains(cat)) continue;
                            if (rt.isEmpty() || rt.equals("0")) rt = rt5;
                            org.json.JSONArray a = new org.json.JSONArray();
                            Object nid; try { nid = Long.parseLong(sid); } catch (Exception e) { nid = sid; }
                            a.put(nid).put(name).put(logo).put(cat);
                            if (ser) a.put(rt.isEmpty() ? "0" : rt).put(ad.isEmpty() ? "0" : ad).put("").put(genre);
                            else if (!live) a.put(ext.isEmpty() ? "mp4" : ext).put(rt.isEmpty() ? "0" : rt).put(ad.isEmpty() ? "0" : ad);
                            out.put(a);
                            if (out.length() >= 400) { send(id, out); batches++; out = new org.json.JSONArray(); Thread.sleep(25); }
                        }
                        r.endArray();
                    }
                    if (out.length() > 0) { send(id, out); batches++; }
                }
                res.put("total", total); res.put("batches", batches);
                call.resolve(res);
            } catch (Throwable e) {
                /* Aldri ta med adressen i feilen – den inneholder innlogging */
                call.reject("Nettverksfeil: " + e.getClass().getSimpleName());
            } finally { if (c != null) c.disconnect(); }
        }, "esk-katalog").start();
    }

    private void send(String id, org.json.JSONArray rows) {
        JSObject o = new JSObject(); o.put("id", id); o.put("rows", rows.toString()); notifyListeners("catalog", o);
    }

    private static String val(android.util.JsonReader r) throws java.io.IOException {
        switch (r.peek()) {
            case STRING: case NUMBER: return r.nextString().replace('\n', ' ').replace('\r', ' ').trim();
            case BOOLEAN: return String.valueOf(r.nextBoolean());
            default: r.skipValue(); return "";
        }
    }

    /** Bildestørrelse: like stor svart kant på alle sider, i prosent av skjermen (0–5 per side). */
    @PluginMethod
    public void inset(final PluginCall call) {
        final int pct = Math.max(0, Math.min(5, call.getInt("pct", 0)));
        main.post(() -> {
            try {
                WebView w = getBridge().getWebView();
                android.util.DisplayMetrics m = getContext().getResources().getDisplayMetrics();
                int x = m.widthPixels * pct / 100, y = m.heightPixels * pct / 100;
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) w.getLayoutParams();
                lp.setMargins(x, y, x, y); w.setLayoutParams(lp);
                getActivity().getWindow().getDecorView().setBackgroundColor(Color.BLACK);
                call.resolve();
            } catch (Exception e) { call.reject("kunne ikke endre bildestørrelsen"); }
        });
    }

    /** Forsiden er klar: fjern oppstartsbildet. */
    /** Fjernstyring via Tailscale (EskFjern). Adresse og kode vises bare på TV-en. */
    @PluginMethod
    public void remote(PluginCall call) {
        Context c = getContext(); JSObject r = new JSObject();
        try {
            if (call.getBoolean("off", false)) EskFjern.offFile(c).createNewFile();
            if (call.getBoolean("on", false)) EskFjern.offFile(c).delete();
            String en = android.provider.Settings.Secure.getString(c.getContentResolver(), "enabled_accessibility_services");
            r.put("svc", en != null && en.contains(c.getPackageName() + "/")); r.put("on", !EskFjern.offFile(c).exists());
            java.net.InetAddress a = EskFjern.tsAddr(); r.put("addr", a == null ? "" : a.getHostAddress() + ":" + EskFjern.PORT);
            r.put("code", EskFjern.cfg(c, call.getBoolean("fresh", false)).optString("code"));
        } catch (Exception e) { r.put("svc", false); }
        call.resolve(r);
    }

    @PluginMethod
    public void ready(PluginCall call) { MainActivity.hideSplash(); call.resolve(); }

    private java.io.File haFile() { return new java.io.File(getContext().getFilesDir(), "reise-ha.json"); }

    /**
     * Status til Home Assistant. Adresse og webhook-ID leses fra en privat fil på pinnen og gis aldri til nettsiden eller loggen.
     * Uten json: bare om det er satt opp. off=true: sletter filen (koble fra).
     */
    @PluginMethod
    public void report(final PluginCall call) {
        final JSObject r = new JSObject();
        if (Boolean.TRUE.equals(call.getBoolean("off", false))) { r.put("set", !haFile().delete() && haFile().exists()); call.resolve(r); return; }
        final String body = call.getString("json");
        if (!haFile().exists()) { r.put("set", false); call.resolve(r); return; }
        if (body == null) { r.put("set", true); call.resolve(r); return; }
        new Thread(() -> {
            HttpURLConnection c = null; r.put("set", true);
            try {
                byte[] b = java.nio.file.Files.readAllBytes(haFile().toPath());
                org.json.JSONObject o = new org.json.JSONObject(new String(b, "UTF-8"));
                String u = o.getString("url").replaceAll("/+$", ""), id = o.getString("id");
                if (!u.startsWith("https://") || !id.matches("[A-Za-z0-9_-]{32,128}")) throw new IllegalStateException();
                c = (HttpURLConnection) new URL(u + "/api/webhook/" + id).openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000); c.setRequestMethod("POST"); c.setDoOutput(true); c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Content-Type", "application/json");
                c.getOutputStream().write(body.getBytes("UTF-8"));
                int st = c.getResponseCode(); r.put("status", st); r.put("ok", st >= 200 && st < 300);
            } catch (Throwable e) { r.put("ok", false); r.put("why", e instanceof java.net.UnknownHostException ? "finner ikke Home Assistant (Tailscale av?)" : "ingen forbindelse"); }
            finally { if (c != null) c.disconnect(); }
            call.resolve(r);
        }, "esk-status").start();
    }
}
