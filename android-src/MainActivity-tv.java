package no.minitv.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    private static long goneT = 0;
    private static int goneN = 0;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(CastPlugin.class);
        registerPlugin(AutoBridgePlugin.class);
        registerPlugin(NativePlayerPlugin.class);
        registerPlugin(HomeControlPlugin.class);
        registerPlugin(AppLauncherPlugin.class);
        registerPlugin(NetToolsPlugin.class);
        super.onCreate(savedInstanceState);
        splash();
        /* Går nettsiden tom for minne, bygges den opp igjen i stedet for at hele appen krasjer (maks 3 ganger på 5 min) */
        if (getBridge() != null) getBridge().addWebViewListener(new com.getcapacitor.WebViewListener() {
            @Override
            public boolean onRenderProcessGone(android.webkit.WebView w, android.webkit.RenderProcessGoneDetail d) {
                long now = System.currentTimeMillis();
                if (now - goneT > 5 * 60000) { goneT = now; goneN = 0; }
                final boolean again = ++goneN <= 3;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    if (again) recreate();
                    else { android.widget.Toast.makeText(getApplicationContext(), "Pinnen er tom for minne. Start appen på nytt.", android.widget.Toast.LENGTH_LONG).show(); finish(); }
                });
                return true;
            }
        });
        /* Posisjon brukes bare for å sperre bilde i bilen når den beveger seg */
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && !getPackageManager().hasSystemFeature("android.software.leanback")) {
            String[] p = Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
            ActivityCompat.requestPermissions(this, p, 77);
        }
    }

    private static android.view.View splashView;

    /** Eskedals Univers-bilde over siden til forsiden er klar (eller etter 14 s). */
    private void splash() {
        try {
            int id = getResources().getIdentifier("esk_splash", "drawable", getPackageName());
            if (id == 0) return;
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565; o.inScaled = false;
            android.widget.ImageView v = new android.widget.ImageView(this);
            v.setBackgroundColor(0xFF05060F); v.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            v.setImageBitmap(android.graphics.BitmapFactory.decodeResource(getResources(), id, o));
            addContentView(v, new android.view.ViewGroup.LayoutParams(-1, -1));
            splashView = v;
            v.postDelayed(() -> hideSplash(v), 14000);
        } catch (Exception ignored) { }
    }

    static void hideSplash() { final android.view.View v = splashView; if (v != null) v.post(() -> hideSplash(v)); }

    private static void hideSplash(final android.view.View v) {
        if (v.getParent() == null) return;
        v.animate().alpha(0f).setDuration(350).withEndAction(() -> {
            if (v.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) v.getParent()).removeView(v);
            if (v instanceof android.widget.ImageView) ((android.widget.ImageView) v).setImageDrawable(null);
            if (splashView == v) splashView = null;
        }).start();
    }
}
