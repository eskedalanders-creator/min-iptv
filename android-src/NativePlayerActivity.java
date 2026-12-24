package no.minitv.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import com.getcapacitor.JSObject;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Fullskjerm direkte-TV med telefonens/boksens egen spiller.
 * Fjernkontroll: opp/ned (og CH+/CH−) bytter kanal, OK åpner kanallista, høyre = neste kilde, tilbake = avslutt.
 * Kanalbytte venter et lite øyeblikk før strømmen startes, så raske trykk ikke åpner mange tilkoblinger
 * (kontoen tillater bare én strøm om gangen).
 */
public class NativePlayerActivity extends Activity {
    private static final int ROWS = 11;
    private static final long ZAP_DELAY = 450;

    private static final class Ch {
        String name = "", key = "", num = "";
        JSONArray ep;
        final List<String> urls = new ArrayList<>();
    }

    static volatile NativePlayerActivity inst;
    private SkjermHz hz;
    private TextView infoProg;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<Ch> list = new ArrayList<>();
    private int idx = 0, cur = 0, src = 0, fails = 0;
    private ExoPlayer player;
    private FrameLayout root;
    private SurfaceView surface;
    private LinearLayout info, listBox;
    private TextView infoNum, infoName, infoMeta, infoClock, status;
    private ProgressBar spin;
    private boolean listOpen = false;
    private float vw = 16, vh = 9;
    private long bufStart = 0;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", new Locale("nb", "NO"));

    private final Runnable hideInfo = () -> { if (!listOpen && info != null) info.setVisibility(View.GONE); };
    private final Runnable startPending = () -> startChannel(cur);
    private final Runnable replay = this::play;
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (player != null && player.getPlaybackState() == Player.STATE_BUFFERING && bufStart > 0
                    && System.currentTimeMillis() - bufStart > 15000) {
                bufStart = 0;
                onFail();
            }
            if (infoClock != null) infoClock.setText(clock.format(new Date()));
            h.postDelayed(this, 3000);
        }
    };

    private final Player.Listener listener = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_BUFFERING) {
                if (bufStart == 0) bufStart = System.currentTimeMillis();
                spin.setVisibility(View.VISIBLE);
            } else if (state == Player.STATE_READY) {
                bufStart = 0; fails = 0;
                spin.setVisibility(View.GONE);
                status.setVisibility(View.GONE);
                updateMeta();
            } else if (state == Player.STATE_ENDED) {
                h.postDelayed(replay, 500);   // direktestrøm som "slutter" – koble til igjen
            }
        }

        @Override public void onPlayerError(PlaybackException e) {
            if (e != null && e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && player != null) {
                player.seekToDefaultPosition();
                player.prepare();
                return;
            }
            onFail();
        }

        @Override public void onVideoSizeChanged(VideoSize s) {
            if (s.width > 0 && s.height > 0) {
                vw = s.width * (s.pixelWidthHeightRatio > 0 ? s.pixelWidthHeightRatio : 1f);
                vh = s.height;
                fit();
                updateMeta();
            }
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        inst = this;
        hz = new SkjermHz(this);
        readList();
        buildUi();
        immersive();
        cur = idx = Math.max(0, Math.min(NativePlayerPlugin.pendingIndex, list.size() - 1));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        readList();
        int i = Math.max(0, Math.min(NativePlayerPlugin.pendingIndex, list.size() - 1));
        if (player != null) startChannel(i); else cur = idx = i;
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (list.isEmpty()) { finish(); return; }
        buildPlayer();
        startChannel(idx);
        h.removeCallbacks(watchdog);
        h.postDelayed(watchdog, 3000);
    }

    @Override
    protected void onStop() {
        super.onStop();
        h.removeCallbacksAndMessages(null);
        releasePlayer();   // frigjør tilkoblingen hos leverandøren med en gang
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (inst == this) inst = null;
        releasePlayer();
        if (!list.isEmpty()) {
            JSObject d = new JSObject();
            d.put("key", list.get(idx).key);
            d.put("index", idx);
            NativePlayerPlugin.send("closed", d);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    static void prog(String key, String ep) {
        final NativePlayerActivity a = inst; if (a == null) return;
        a.h.post(() -> { try { for (Ch c : a.list) if (c.key.equals(key)) c.ep = new JSONArray(ep); a.visProg(a.cur); } catch (Exception ignored) { } });
    }

    private void visProg(int i) {
        if (infoProg == null || list.isEmpty()) return;
        JSONArray e = list.get(i).ep; String s = ""; long t = System.currentTimeMillis();
        if (e != null) for (int j = 0; j < e.length(); j++) {
            JSONObject x = e.optJSONObject(j); if (x == null || x.optLong("e") <= t) continue;
            boolean now = x.optLong("s") <= t;
            if (s.isEmpty()) { s = (now ? "" : "Kl. " + clock.format(new Date(x.optLong("s"))) + "  ") + x.optString("t") + (now ? "   til " + clock.format(new Date(x.optLong("e"))) : ""); if (!now) break; }
            else { s += "     Neste: " + clock.format(new Date(x.optLong("s"))) + "  " + x.optString("t"); break; }
        }
        infoProg.setText(s); infoProg.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /* ---------------- data ---------------- */

    private void readList() {
        list.clear();
        try {
            JSONArray a = new JSONArray(NativePlayerPlugin.pendingItems == null ? "[]" : NativePlayerPlugin.pendingItems);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Ch c = new Ch();
                c.name = o.optString("n", "");
                c.key = o.optString("k", "");
                c.num = o.optString("num", "");
                c.ep = o.optJSONArray("ep");
                String u = o.optString("u", "");
                if (!u.isEmpty()) c.urls.add(u);
                JSONArray alt = o.optJSONArray("a");
                if (alt != null) for (int j = 0; j < alt.length(); j++) {
                    String x = alt.optString(j, "");
                    if (!x.isEmpty() && !c.urls.contains(x)) c.urls.add(x);
                }
                if (!c.urls.isEmpty()) list.add(c);
            }
        } catch (Exception ignored) { }
    }

    /* ---------------- avspilling ---------------- */

    private void buildPlayer() {
        if (player != null) return;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent("VLC/3.0.20 LibVLC/3.0.20")
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(12000)
                .setReadTimeoutMs(15000);
        /* Lite minne på TV-pinner: mindre buffer enn standard, men nok til å tåle ujevnt nett */
        DefaultLoadControl lc = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(8000, 30000, 1500, 3000)
                .build();
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(http))
                .setLoadControl(lc)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(), true)
                .build();
        player.setVideoSurfaceView(surface);
        player.addListener(listener);
        if (NativePlayerPlugin.pendingHz) hz.attach(player);
    }

    private void releasePlayer() {
        if (player == null) return;
        try { player.removeListener(listener); player.stop(); player.release(); } catch (Exception ignored) { }
        player = null;
    }

    private void startChannel(int i) {
        if (list.isEmpty()) return;
        h.removeCallbacks(startPending);
        h.removeCallbacks(replay);
        idx = cur = (i % list.size() + list.size()) % list.size();
        src = 0; fails = 0;
        play();
        showInfo(idx);
        JSObject d = new JSObject();
        d.put("key", list.get(idx).key);
        d.put("index", idx);
        NativePlayerPlugin.send("zap", d);
    }

    private void play() {
        if (player == null || list.isEmpty()) return;
        Ch c = list.get(idx);
        if (src >= c.urls.size()) src = 0;
        String u = c.urls.get(src);
        bufStart = System.currentTimeMillis();
        hz.reset();
        try {
            player.stop();
            player.clearMediaItems();
            player.setMediaItem(StreamUtil.item(u).build());
            player.prepare();
            player.setPlayWhenReady(true);
        } catch (Exception e) {
            onFail();
            return;
        }
        spin.setVisibility(View.VISIBLE);
        if (src > 0) say("Prøver reserve " + (src + 1) + " av " + c.urls.size() + " …");
    }

    private void onFail() {
        if (list.isEmpty()) return;
        Ch c = list.get(idx);
        h.removeCallbacks(replay);
        if (src + 1 < c.urls.size()) {
            src++;
            h.postDelayed(replay, 300);
        } else if (fails < 3) {
            fails++;
            src = 0;
            say("Henter signal på nytt …");
            h.postDelayed(replay, 2500L * fails);
        } else {
            spin.setVisibility(View.GONE);
            say("Fant ikke signal på denne kanalen. Bytt kanal med opp/ned.");
        }
    }

    private void nextSource() {
        if (list.isEmpty()) return;
        Ch c = list.get(idx);
        if (c.urls.size() < 2) { say("Kanalen har bare én kilde"); h.postDelayed(() -> status.setVisibility(View.GONE), 2500); return; }
        src = (src + 1) % c.urls.size();
        fails = 0;
        play();
        say("Kilde " + (src + 1) + " av " + c.urls.size());
    }

    /* ---------------- skjerm ---------------- */

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        surface = new SurfaceView(this);
        root.addView(surface, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
        root.addOnLayoutChangeListener((v, l, t, r, btm, ol, ot, or, ob) -> fit());

        spin = new ProgressBar(this);
        spin.setIndeterminate(true);
        root.addView(spin, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));

        status = text(18, Color.WHITE, false);
        status.setSingleLine(false);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable sb = new GradientDrawable();
        sb.setColor(0xCC000000);
        sb.setCornerRadius(dp(12));
        status.setBackground(sb);
        status.setVisibility(View.GONE);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        slp.topMargin = dp(40);
        root.addView(status, slp);

        /* infolinje nederst */
        info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(48), dp(60), dp(48), dp(28));
        info.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xF0000000, 0x00000000}));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        infoNum = text(30, 0xFFA390FF, true);
        infoName = text(30, Color.WHITE, true);
        infoClock = text(26, 0xFFE5E7EB, false);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nlp.leftMargin = dp(14);
        row.addView(infoNum);
        row.addView(infoName, nlp);
        row.addView(infoClock);
        info.addView(row);
        infoProg = text(19, 0xFFE9E6F2, false);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(5);
        info.addView(infoProg, plp);
        infoMeta = text(15, 0xFFB4B8C5, false);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(6);
        info.addView(infoMeta, mlp);
        root.addView(info, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        info.setVisibility(View.GONE);

        /* kanalliste til venstre (OK) */
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(14), dp(18), dp(14), dp(18));
        GradientDrawable lb = new GradientDrawable();
        lb.setColor(0xF215141D);
        lb.setCornerRadius(dp(16));
        listBox.setBackground(lb);
        for (int i = 0; i < ROWS; i++) {
            TextView t = text(19, Color.WHITE, false);
            t.setPadding(dp(16), dp(9), dp(16), dp(9));
            listBox.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(dp(420), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL);
        llp.leftMargin = dp(36);
        root.addView(listBox, llp);
        listBox.setVisibility(View.GONE);

        setContentView(root);
    }

    private void fit() {
        if (root == null || surface == null) return;
        int W = root.getWidth(), H = root.getHeight();
        if (W == 0 || H == 0 || vw <= 0 || vh <= 0) return;
        float ar = vw / vh;
        int w = W, hh = Math.round(W / ar);
        if (hh > H) { hh = H; w = Math.round(H * ar); }
        ViewGroup.LayoutParams old = surface.getLayoutParams();
        if (old != null && old.width == w && old.height == hh) return;
        surface.setLayoutParams(new FrameLayout.LayoutParams(w, hh, Gravity.CENTER));
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private String label(Ch c, int i) {
        String n = c.num != null && !c.num.isEmpty() ? c.num : String.valueOf(i + 1);
        return n;
    }

    private void showInfo(int i) {
        if (list.isEmpty()) return;
        Ch c = list.get(i);
        infoNum.setText(label(c, i));
        infoName.setText(c.name);
        visProg(c == list.get(cur) ? cur : idx);
        infoClock.setText(clock.format(new Date()));
        updateMeta();
        info.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideInfo);
        h.postDelayed(hideInfo, 4500);
    }

    private void updateMeta() {
        if (infoMeta == null) return;
        StringBuilder sb = new StringBuilder();
        if (cur == idx && player != null) {
            Format f = player.getVideoFormat();
            if (f != null && f.height > 0) {
                sb.append(f.height >= 2000 ? "4K" : f.height + "p");
                if (f.frameRate > 0) sb.append(" · ").append(Math.round(f.frameRate)).append(" fps");
            }
            Format a = player.getAudioFormat();
            if (a != null && a.sampleMimeType != null) {
                String m = a.sampleMimeType;
                if (m.contains("ac3") || m.contains("eac3")) sb.append(sb.length() > 0 ? " · " : "").append("Dolby lyd");
            }
            Ch c = list.isEmpty() ? null : list.get(idx);
            if (c != null && c.urls.size() > 1) sb.append(sb.length() > 0 ? " · " : "").append("kilde ").append(src + 1).append("/").append(c.urls.size());
        }
        if (sb.length() > 0) sb.append("   ");
        sb.append("▲▼ kanal · OK kanalliste · ► kilde · Tilbake avslutt");
        infoMeta.setText(sb.toString());
    }

    private void say(String s) {
        status.setText(s);
        status.setVisibility(View.VISIBLE);
    }

    private void zap(int d) {
        if (list.size() < 2) return;
        cur = ((cur + d) % list.size() + list.size()) % list.size();
        Ch c = list.get(cur);
        infoNum.setText(label(c, cur));
        infoName.setText(c.name);
        visProg(c == list.get(cur) ? cur : idx);
        info.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideInfo);
        h.removeCallbacks(startPending);
        h.postDelayed(startPending, ZAP_DELAY);
    }

    private void openList() {
        if (list.isEmpty()) return;
        listOpen = true;
        cur = idx;
        renderList();
        listBox.setVisibility(View.VISIBLE);
        showInfo(idx);
        h.removeCallbacks(hideInfo);
    }

    private void closeList() {
        listOpen = false;
        listBox.setVisibility(View.GONE);
        cur = idx;
        h.removeCallbacks(hideInfo);
        h.postDelayed(hideInfo, 2500);
    }

    private void moveList(int d) {
        if (list.isEmpty()) return;
        cur = ((cur + d) % list.size() + list.size()) % list.size();
        renderList();
    }

    private void renderList() {
        int n = list.size();
        int start = Math.max(0, Math.min(cur - ROWS / 2, n - ROWS));
        for (int r = 0; r < ROWS; r++) {
            TextView t = (TextView) listBox.getChildAt(r);
            int i = start + r;
            if (i >= n) { t.setVisibility(View.INVISIBLE); continue; }
            t.setVisibility(View.VISIBLE);
            Ch c = list.get(i);
            t.setText((i == idx ? "▶ " : "") + label(c, i) + "   " + c.name);
            t.setTypeface(Typeface.create("sans-serif", i == idx ? Typeface.BOLD : Typeface.NORMAL));
            t.setTextColor(i == cur ? 0xFF120C2B : Color.WHITE);
            if (i == cur) {
                GradientDrawable g = new GradientDrawable();
                g.setColor(0xFFA390FF);
                g.setCornerRadius(dp(10));
                t.setBackground(g);
            } else t.setBackground(null);
        }
    }

    /* ---------------- fjernkontroll ---------------- */

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
                if (listOpen) moveList(-1); else zap(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                if (listOpen) moveList(1); else zap(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (e.getRepeatCount() > 0) return true;
                if (listOpen) { int i = cur; closeList(); if (i != idx) startChannel(i); else showInfo(idx); }
                else openList();
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (!listOpen && e.getRepeatCount() == 0) nextSource();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_INFO:
                if (!listOpen) showInfo(idx);
                return true;
            case KeyEvent.KEYCODE_GUIDE:
            case KeyEvent.KEYCODE_MENU:
                if (listOpen) closeList(); else openList();
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_ESCAPE:
                if (listOpen) { closeList(); return true; }
                finish();
                return true;
            default:
                return super.onKeyDown(code, e);
        }
    }
}
