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
}
