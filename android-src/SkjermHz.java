package no.minitv.app;

import android.app.Activity;
import android.view.Display;
import android.view.WindowManager;

import androidx.media3.exoplayer.ExoPlayer;

import java.util.Arrays;

/**
 * Tilpasser TV-ens bildefrekvens til innholdet (25/50 for norsk TV og sport, 24 for film), så bevegelser ikke hakker.
 * Måler tiden mellom bildene, og bytter bare hvis TV-en har en modus med samme oppløsning som passer bedre.
 */
final class SkjermHz {
    private static final int N = 48;
    private final Activity act;
    private final long[] pts = new long[N];
    private int n = 0;
    private volatile boolean done = false;
    private volatile int gen = 0;
    float fps = 0;

    SkjermHz(Activity a) { act = a; }

    void reset() { gen++; n = 0; done = false; fps = 0; }

    void attach(ExoPlayer p) {
        p.setVideoFrameMetadataListener((ptsUs, releaseNs, format, mediaFormat) -> {
            if (done) return;
            if (n > 0 && (ptsUs <= pts[n - 1] || ptsUs - pts[n - 1] > 200000)) n = 0;
            pts[n++] = ptsUs;
            if (n < N) return;
            done = true;
            long[] d = new long[N - 1];
            for (int i = 1; i < N; i++) d[i - 1] = pts[i] - pts[i - 1];
            long total = pts[N - 1] - pts[0];
            Arrays.sort(d);
            /* ujevn strøm (tapte bilder): ikke gjett */
            if (d[N - 2] > d[(N - 1) / 2] * 3 / 2) { n = 0; done = false; return; }
            final float f = snap((N - 1) * 1000000f / total);
            final int g = gen;
            if (f > 0) act.runOnUiThread(() -> { if (g == gen) { fps = f; apply(f); } });
        });
    }

    private static float snap(float f) {
        float best = 0;
        for (float s : new float[]{23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f}) if (Math.abs(f - s) < Math.abs(f - best)) best = s;
        return Math.abs(f - best) / best < 0.02f ? best : 0;
    }

    /** Avvik fra et helt antall visninger per bilde (0 = perfekt). */
    private static float off(float hz, float f) {
        float r = hz / f;
        int k = Math.round(r);
        return k < 1 ? 1 : Math.abs(r - k) / k;
    }

    private void apply(float f) {
        try {
            Display d = act.getWindowManager().getDefaultDisplay();
            Display.Mode cur = d.getMode(), best = cur;
            if (off(cur.getRefreshRate(), f) < 0.003f) return;
            for (Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() != cur.getPhysicalWidth() || m.getPhysicalHeight() != cur.getPhysicalHeight() || m.getRefreshRate() > 61) continue;
                float a = off(m.getRefreshRate(), f), b = off(best.getRefreshRate(), f);
                if (a < b - 0.0005f || (Math.abs(a - b) <= 0.0005f && m.getRefreshRate() > best.getRefreshRate())) best = m;
            }
            if (best.getModeId() == cur.getModeId() || off(best.getRefreshRate(), f) > 0.01f) return;
            android.util.Log.i("EskHz", f + " bilder/s -> " + best.getRefreshRate() + " Hz");
            WindowManager.LayoutParams lp = act.getWindow().getAttributes();
            lp.preferredDisplayModeId = best.getModeId();
            act.getWindow().setAttributes(lp);
        } catch (Exception ignored) { }
    }
}
