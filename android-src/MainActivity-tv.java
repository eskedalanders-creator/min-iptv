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

    /** Oppstart: rombildet glir rolig nærmere mens merket toner frem. Vises til forsiden er klar (eller etter 14 s). */
    private void splash() {
        try {
            int bg = getResources().getIdentifier("esk_space", "drawable", getPackageName()), mk = getResources().getIdentifier("esk_merke", "drawable", getPackageName());
            if (bg == 0 || mk == 0) return;
            final boolean low = ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).isLowRamDevice();
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inScaled = false; if (low) o.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
            android.widget.FrameLayout f = new android.widget.FrameLayout(this); f.setBackgroundColor(0xFF020207);
            android.widget.ImageView a = new android.widget.ImageView(this), m = new android.widget.ImageView(this);
            a.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP); a.setImageBitmap(android.graphics.BitmapFactory.decodeResource(getResources(), bg, o));
            android.graphics.BitmapFactory.Options q = new android.graphics.BitmapFactory.Options(); q.inScaled = false;
            m.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER); m.setImageBitmap(android.graphics.BitmapFactory.decodeResource(getResources(), mk, q));
            android.util.DisplayMetrics d = getResources().getDisplayMetrics(); float k = d.widthPixels / 1920f;
            android.widget.FrameLayout.LayoutParams p = new android.widget.FrameLayout.LayoutParams(Math.round(800 * k), Math.round(460 * k), android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL); p.topMargin = Math.round(230 * k);
            f.addView(a, new android.widget.FrameLayout.LayoutParams(-1, -1)); f.addView(m, p);
            addContentView(f, new android.view.ViewGroup.LayoutParams(-1, -1));
            a.setAlpha(0f); a.setScaleX(1.10f); a.setScaleY(1.10f); m.setAlpha(0f); m.setTranslationY(24 * k);
            android.view.animation.Interpolator ease = new android.view.animation.DecelerateInterpolator(1.6f);
            a.animate().alpha(1f).setDuration(700).start();
            android.animation.ObjectAnimator zx = android.animation.ObjectAnimator.ofFloat(a, "scaleX", 1.10f, 1f), zy = android.animation.ObjectAnimator.ofFloat(a, "scaleY", 1.10f, 1f);
            android.animation.AnimatorSet z = new android.animation.AnimatorSet(); z.playTogether(zx, zy); z.setDuration(9000); z.setInterpolator(ease); z.start();
            m.animate().alpha(1f).translationY(0f).setStartDelay(350).setDuration(1100).setInterpolator(ease).start();
            splashView = f;
            f.postDelayed(() -> hideSplash(f), 14000);
        } catch (Exception ignored) { }
    }

    static void hideSplash() { final android.view.View v = splashView; if (v != null) v.post(() -> hideSplash(v)); }

    private static void hideSplash(final android.view.View v) {
        if (v.getParent() == null) return;
        v.animate().alpha(0f).setDuration(350).withEndAction(() -> {
            if (v.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) v.getParent()).removeView(v);
            if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) if (((android.view.ViewGroup) v).getChildAt(i) instanceof android.widget.ImageView) ((android.widget.ImageView) ((android.view.ViewGroup) v).getChildAt(i)).setImageDrawable(null);
            if (splashView == v) splashView = null;
        }).start();
    }
}
