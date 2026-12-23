package no.minitv.app;

import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * TV-hjelp: åpner andre apper (f.eks. TV 2 Play) direkte, henter appens egen logo fra enheten,
 * dobbelt Tilbake for å gå ut, og valgfri oppstart når enheten starter (av som standard).
 */
@CapacitorPlugin(name = "AppLauncher")
public class AppLauncherPlugin extends Plugin {
    private long lastBack = 0;

    @Override
    public void load() {
        getActivity().runOnUiThread(() -> {
            OnBackPressedCallback cb = new OnBackPressedCallback(true) {
                @Override
                public void handleOnBackPressed() {
                    WebView w = getBridge().getWebView();
                    /* Spør siden direkte: traileren (YouTube) legger egne steg i historikken og «spiste» Tilbake-trykket */
                    if (w != null) { w.evaluateJavascript("(function(){try{return typeof window.appBack==='function'?(window.appBack()?1:0):-1}catch(e){return -1}})()", v -> { if ("1".equals(v)) return; if ("-1".equals(v) && w.canGoBack()) { w.goBack(); return; } leave(); }); return; }
                    leave();
                }

                private void leave() {
                    long n = System.currentTimeMillis();
                    if (n - lastBack < 2000) { lastBack = 0; getActivity().moveTaskToBack(true); }
                    else { lastBack = n; Toast.makeText(getContext(), "Trykk Tilbake én gang til for å gå ut", Toast.LENGTH_SHORT).show(); }
                }
            };
            getActivity().getOnBackPressedDispatcher().addCallback(getActivity(), cb);
        });
    }

    private List<String> pkgs(PluginCall call) {
        List<String> out = new ArrayList<>();
        try {
            JSArray a = call.getArray("pkgs");
            if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) { }
        String p = call.getString("pkg");
        if (p != null && !p.isEmpty()) out.add(p);
        return out;
    }

    private Intent launchIntent(String p) {
        PackageManager pm = getContext().getPackageManager();
        Intent i = null;
        try { i = pm.getLeanbackLaunchIntentForPackage(p); } catch (Exception ignored) { }
        if (i == null) { try { i = pm.getLaunchIntentForPackage(p); } catch (Exception ignored) { } }
        return i;
    }

    private static String toDataUrl(Drawable d, int maxW, int maxH) {
        if (d == null) return null;
        try {
            int w = Math.max(1, d.getIntrinsicWidth()), h = Math.max(1, d.getIntrinsicHeight());
            if (w <= 1 || h <= 1) { w = maxW; h = maxH; }
            float s = Math.min(1f, Math.min((float) maxW / w, (float) maxH / h));
            int bw = Math.max(1, Math.round(w * s)), bh = Math.max(1, Math.round(h * s));
            Bitmap b;
            if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null)
                b = Bitmap.createScaledBitmap(((BitmapDrawable) d).getBitmap(), bw, bh, true);
            else {
                b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(b);
                d.setBounds(0, 0, bw, bh);
                d.draw(c);
            }
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
            return "data:image/png;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) { return null; }
    }

    /** Appens TV-banner i høyest mulig oppløsning (standardkallet gir en nedskalert utgave på pinner med lav skjermtetthet). */
    private static Drawable banner(PackageManager pm, String pkg, ApplicationInfo ai) {
        int res = ai.banner;
        try {
            Intent li = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (li != null && li.getComponent() != null) { int b = pm.getActivityInfo(li.getComponent(), 0).getBannerResource(); if (b != 0) res = b; }
        } catch (Exception ignored) { }
        if (res != 0) try {
            Drawable d = pm.getResourcesForApplication(ai).getDrawableForDensity(res, android.util.DisplayMetrics.DENSITY_XXXHIGH, null);
            if (d != null) return d;
        } catch (Exception ignored) { }
        return pm.getApplicationBanner(ai);
    }

    @PluginMethod
    public void info(PluginCall call) {
        PackageManager pm = getContext().getPackageManager();
        JSObject r = new JSObject();
        r.put("tv", isTv());
        for (String p : pkgs(call)) {
            try {
                ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                r.put("installed", true);
                r.put("pkg", p);
                r.put("label", String.valueOf(pm.getApplicationLabel(ai)));
                r.put("banner", toDataUrl(banner(pm, p, ai), 480, 270));
                r.put("icon", toDataUrl(pm.getApplicationIcon(ai), 128, 128));
                call.resolve(r);
                return;
            } catch (Exception ignored) { }
        }
        r.put("installed", false);
        call.resolve(r);
    }

    @PluginMethod
    public void open(PluginCall call) {
        List<String> list = pkgs(call);
        boolean store = Boolean.TRUE.equals(call.getBoolean("store", true));
        getActivity().runOnUiThread(() -> {
            JSObject r = new JSObject();
            for (String p : list) {
                Intent i = launchIntent(p);
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { getContext().startActivity(i); r.put("ok", true); r.put("pkg", p); call.resolve(r); return; } catch (Exception ignored) { }
                }
            }
            r.put("ok", false);
            if (store && !list.isEmpty()) {
                try {
                    Intent s = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + list.get(0)));
                    s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    getContext().startActivity(s);
                    r.put("store", true);
                } catch (Exception e) { r.put("store", false); }
            }
            call.resolve(r);
        });
    }

    private boolean isTv() {
        try {
            UiModeManager u = (UiModeManager) getContext().getSystemService(Context.UI_MODE_SERVICE);
            return u != null && u.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        } catch (Exception e) { return false; }
    }

    private boolean overlayOk() {
        if (Build.VERSION.SDK_INT < 23) return true;
        try { return Settings.canDrawOverlays(getContext()); } catch (Exception e) { return false; }
    }

    private JSObject autoState() {
        SharedPreferences sp = getContext().getSharedPreferences("esk", Context.MODE_PRIVATE);
        JSObject r = new JSObject();
        r.put("on", sp.getBoolean("autostart", false));
        r.put("overlay", overlayOk());
        r.put("tv", isTv());
        return r;
    }

    @PluginMethod
    public void autostart(PluginCall call) {
        Boolean on = call.getBoolean("on");
        if (on != null) getContext().getSharedPreferences("esk", Context.MODE_PRIVATE).edit().putBoolean("autostart", on).apply();
        call.resolve(autoState());
    }

    @PluginMethod
    public void overlaySettings(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getContext().getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(i);
                call.resolve();
            } catch (Exception e) { call.reject("Innstillingen finnes ikke på denne enheten"); }
        });
    }
}
