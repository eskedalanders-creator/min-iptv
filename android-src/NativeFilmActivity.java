package no.minitv.app;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Filmer og episoder i full skjerm på TV, med maskinvaredekoding.
 * Fjernkontroll: OK = pause, venstre/høyre = spol (hold inne for raskere), ned = tekst og lyd, tilbake = avslutt.
 * Norsk tekst: innebygd spor hvis filen har det, ellers sender appen inn tekst den har hentet på nett.
 */
public class NativeFilmActivity extends Activity {
    private static final int ROWS = 9, LILLA = 0xFFA390FF, MORK = 0xFF120C2B, FLATE = 0xF215141D;
    static volatile NativeFilmActivity inst;
    static volatile String pending = "{}";

    private static final class Sub { long s, e; String t, n; }
    private static final class Row { String t; boolean head, on; Runnable ok; Runnable[] adj; Row(String t) { this.t = t; } }

    private final Handler h = new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    private SkjermHz hz;
    private boolean match = true;
    private FrameLayout root, bilder;
    private SurfaceView surface;
    private LinearLayout info, meny;
    private TextView tittel, tid, meta, status, tekst;
    private ProgressBar bar, spin;
    private String url = "", navn = "", key = "";
    private boolean harNeste = false, vilTekst = true, klar = false, ended = false, menyOpen = false, sendt = false, valgtTekst = false, bruker = false;
    private long pos = 0, dur = 0, seekTo = -1, bufStart = 0;
    private int fails = 0, gen = 0;
    private String feil = "";
    private float vw = 16, vh = 9;
    private final List<Sub> ext = new ArrayList<>();
    private String extNavn = "";
    private boolean extPaa = false;
    private long extOff = 0;
    /* oversettelse av tekst i filen */
    private TekstForhand forhand;
    private boolean ovsPaa = false, ovsMeldt = false, vilOvs = true;
    private volatile boolean ovsJobb = false;
    private long ovsVent = 0;
    private int ovsFeil = 0;
    private String ovsFra = "en", ovsNavn = "engelsk";
    private final java.util.TreeMap<Long, Sub> ovs = new java.util.TreeMap<>();
    private int storrelse = 24;
    private final List<Row> rows = new ArrayList<>();
    private int mi = 0;

    private final Runnable hideInfo = () -> { if (player != null && player.getPlayWhenReady() && seekTo < 0) info.setVisibility(View.GONE); };
    private final Runnable replay = this::start;
    private final Runnable hideStatus = () -> status.setVisibility(View.GONE);
    private final Runnable commitSeek = () -> { if (player != null && seekTo >= 0) { player.seekTo(seekTo); } seekTo = -1; visInfo(3000); };
    private final Runnable tick = new Runnable() {
        int n = 0;
        @Override public void run() {
            if (player != null) {
                if (klar) { pos = player.getCurrentPosition(); long d = player.getDuration(); if (d != C.TIME_UNSET && d > 0) dur = d; }
                if (info.getVisibility() == View.VISIBLE) tegnTid();
                tegnExt(); if (ovsPaa) oversett();
                if (++n % 60 == 0 && klar && player.isPlaying()) send("pos");
                if (player.getPlaybackState() == Player.STATE_BUFFERING && bufStart > 0 && System.currentTimeMillis() - bufStart > 25000) { bufStart = 0; gikkGalt("Får ikke data fra leverandøren", true); }
            }
            h.postDelayed(this, 250);
        }
    };

    private final Player.Listener listener = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int st) {
            if (st == Player.STATE_BUFFERING) { if (bufStart == 0) bufStart = System.currentTimeMillis(); spin.setVisibility(View.VISIBLE); }
            else if (st == Player.STATE_READY) {
                bufStart = 0; spin.setVisibility(View.GONE); status.setVisibility(View.GONE);
                if (!klar) { klar = true; visInfo(4500); }
                h.postDelayed(() -> { if (player != null && player.isPlaying()) fails = 0; }, 30000);
            } else if (st == Player.STATE_ENDED && klar) {
                ended = true; if (dur > 0) pos = dur;
                if (harNeste) { send("ended"); si("Neste episode …", 0); spin.setVisibility(View.VISIBLE); final int g = gen; h.postDelayed(() -> { if (g == gen) finish(); }, 20000); }
                else finish();
            }
        }
        @Override public void onIsPlayingChanged(boolean p) { if (p) h.postDelayed(hideInfo, 3000); }
        @Override public void onPlayerError(PlaybackException e) {
            int code = 0; Throwable t = e;
            while (t != null) { if (t instanceof HttpDataSource.InvalidResponseCodeException) { code = ((HttpDataSource.InvalidResponseCodeException) t).responseCode; break; } t = t.getCause(); }
            if (code == 401 || code == 403) { gikkGalt("Leverandøren avviste avspillingen (" + code + ")", false); return; }
            if (code == 404 || code == 410) { gikkGalt("Filmen finnes ikke hos leverandøren lenger", false); return; }
            if (e.errorCode >= 4000 && e.errorCode < 5000) { gikkGalt("Pinnen klarer ikke formatet i denne filen", false); return; }
            if (e.errorCode >= 3000 && e.errorCode < 4000) { gikkGalt("Filen kan ikke leses", fails < 1); return; }
            gikkGalt("Mistet forbindelsen", true);
        }
        @Override public void onVideoSizeChanged(VideoSize s) {
            if (s.width > 0 && s.height > 0) { vw = s.width * (s.pixelWidthHeightRatio > 0 ? s.pixelWidthHeightRatio : 1f); vh = s.height; fit(); }
        }
        @Override public void onTracksChanged(Tracks t) { velgSpor(t); if (menyOpen) { byggMeny(); tegnMeny(); } }
        @Override public void onCues(CueGroup g) { tegnCues(g); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        inst = this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        storrelse = getSharedPreferences("film", MODE_PRIVATE).getInt("tekst", 24);
        hz = new SkjermHz(this);
        bygg(); immersive(); les();
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); les(); if (player != null) start(); }
    @Override protected void onStart() { super.onStart(); if (url.isEmpty()) { finish(); return; } lagSpiller(); start(); h.removeCallbacks(tick); h.post(tick); }
    @Override protected void onStop() { super.onStop(); if (klar && !ended) send("pos"); h.removeCallbacksAndMessages(null); slipp(); }
    @Override protected void onDestroy() { super.onDestroy(); slipp(); if (inst == this) inst = null; if (!sendt) { sendt = true; send("closed"); } }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }

    private void les() {
        try {
            JSONObject o = new JSONObject(pending);
            url = o.optString("u"); navn = o.optString("t"); key = o.optString("k"); pos = o.optLong("pos", 0) * 1000; harNeste = o.optBoolean("next"); vilTekst = o.optBoolean("sub", true); vilOvs = o.optBoolean("mt", true); match = o.optBoolean("hz", true);
        } catch (Exception e) { url = ""; }
        gen++; dur = 0; klar = false; ended = false; fails = 0; feil = ""; seekTo = -1; valgtTekst = false; ext.clear(); extPaa = false; extOff = 0; extNavn = ""; ovsAv(); ovs.clear();
        if (menyOpen) lukkMeny();
        tekst.setVisibility(View.GONE); bilder.removeAllViews(); tittel.setText(navn); status.setVisibility(View.GONE);
    }

    /** Ferdig hentet tekst (srt) fra appen. */
    static void tekstInn(String k, String srt, String navn) {
        final NativeFilmActivity a = inst; if (a == null) return;
        a.h.post(() -> {
            if (!a.key.equals(k)) return;
            a.lesSrt(srt);
            if (a.ext.isEmpty()) { a.si("Teksten kunne ikke leses", 3000); return; }
            a.extNavn = navn; a.extPaa = true; a.valgtTekst = true; a.avTekstspor(); a.si(navn + " tekst", 2200);
        });
    }
    static void melding(String k, String t) { final NativeFilmActivity a = inst; if (a != null) a.h.post(() -> { if (a.key.equals(k)) a.si(t, 3500); }); }

    private static final Pattern TID = Pattern.compile("(\\d+):(\\d+):(\\d+)[,.](\\d+)\\s*-->\\s*(\\d+):(\\d+):(\\d+)[,.](\\d+)");
    private static long ms(Matcher m, int i) { String f = (m.group(i + 3) + "000").substring(0, 3); return ((Long.parseLong(m.group(i)) * 60 + Long.parseLong(m.group(i + 1))) * 60 + Long.parseLong(m.group(i + 2))) * 1000 + Long.parseLong(f); }
    private void lesSrt(String srt) {
        ext.clear();
        Sub c = null; StringBuilder b = new StringBuilder();
        for (String l : (srt == null ? "" : srt.replace("\uFEFF", "").replace("\r", "") + "\n\n").split("\n", -1)) {
            Matcher m = TID.matcher(l);
            if (m.find()) { c = new Sub(); c.s = ms(m, 1); c.e = ms(m, 5); b.setLength(0); continue; }
            if (l.trim().isEmpty()) { if (c != null && b.length() > 0) { c.t = b.toString().trim(); ext.add(c); } c = null; b.setLength(0); }
            else if (c != null) b.append(b.length() > 0 ? "\n" : "").append(l.replaceAll("\\{\\\\[^}]*\\}", ""));
        }
        ext.sort((x, y) -> Long.compare(x.s, y.s));
    }

    /* ---------------- avspilling ---------------- */
    private void lagSpiller() {
        if (player != null) return;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory().setUserAgent("VLC/3.0.20 LibVLC/3.0.20").setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15000).setReadTimeoutMs(20000);
        int mc = ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryClass();
        DefaultLoadControl lc = new DefaultLoadControl.Builder().setBufferDurationsMs(20000, 120000, 1800, 4000).setTargetBufferBytes((mc >= 192 ? 72 : 28) * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build();
        player = new ExoPlayer.Builder(this, new TekstForhand.Fabrikk(this, forhand = nyForhand())).setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(new androidx.media3.datasource.DefaultDataSource.Factory(this, http))).setLoadControl(lc)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true).setHandleAudioBecomingNoisy(true).build();
        player.setVideoSurfaceView(surface);
        player.addListener(listener);
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
        if (match) hz.attach(player);
    }
    private TekstForhand nyForhand() {
        final TekstForhand[] t = new TekstForhand[1];
        t[0] = new TekstForhand((a, b, x) -> { final int g = gen; h.post(() -> { if (g == gen && ovsPaa && forhand == t[0]) nyLinje(a, b, x); }); });
        t[0].aktiv = ovsPaa;
        return t[0];
    }
    private void slipp() { if (player == null) return; try { player.removeListener(listener); player.stop(); player.release(); } catch (Exception ignored) { } player = null; }

    private void start() {
        if (player == null || url.isEmpty()) return;
        h.removeCallbacks(replay); hz.reset(); bufStart = System.currentTimeMillis(); spin.setVisibility(View.VISIBLE);
        player.setMediaItem(MediaItem.fromUri(url), Math.max(0, pos));
        player.prepare(); player.setPlayWhenReady(true);
        visInfo(6000);
    }

    private void gikkGalt(String m, boolean igjen) {
        feil = m;
        if (igjen && fails < 5) { fails++; si(m + " – prøver igjen …", 0); h.removeCallbacks(replay); h.postDelayed(replay, 1500L * fails); return; }
        spin.setVisibility(View.GONE); si(m, 0); final int g = gen; h.postDelayed(() -> { if (g == gen) finish(); }, 4500);
    }

    private void send(String ev) {
        JSObject d = new JSObject();
        d.put("ev", ev); d.put("k", key); d.put("pos", pos / 1000); d.put("dur", dur / 1000); d.put("ended", ended); d.put("ok", klar); d.put("feil", feil);
        NativePlayerPlugin.send("film", d);
    }

    /* ---------------- spor ---------------- */
    private static boolean norsk(Format f) { String l = String.valueOf(f.language).toLowerCase(Locale.ROOT), n = String.valueOf(f.label).toLowerCase(Locale.ROOT); return l.matches("^(no|nb|nn|nor|nob|nno)([-_].*)?$") || n.contains("norsk") || n.contains("norw") || n.contains("bokm"); }
    private static boolean tvungen(Format f) { return (f.selectionFlags & C.SELECTION_FLAG_FORCED) != 0 || String.valueOf(f.label).toLowerCase(Locale.ROOT).contains("forced"); }
    private String sporNavn(Format f, int i) {
        String s = f.label != null && f.label.length() > 2 ? f.label : null;
        if (norsk(f)) return (String.valueOf(f.language).matches("(?i)nn|nno|no-nno") ? "Norsk nynorsk" : "Norsk") + (tvungen(f) ? " (bare fremmedspråk)" : s != null && s.toLowerCase().matches(".*(sdh|cc|hørsel|hearing).*") ? " (for hørselshemmede)" : "");
        if (f.language != null && !f.language.equals("und")) { String l = new Locale(f.language).getDisplayLanguage(new Locale("nb")); if (!l.isEmpty()) { l = l.substring(0, 1).toUpperCase() + l.substring(1); s = s == null || s.toLowerCase().contains(l.toLowerCase()) ? (s == null ? l : s) : l + " – " + s; } }
        if (s == null) s = "Spor " + (i + 1);
        if (tvungen(f) && !s.toLowerCase().contains("forced")) s += " (bare fremmedspråk)";
        return s;
    }
    /** Norsk først, så nordisk og engelsk, deretter resten slik filen har dem. */
    private static int rang(Format f) { if (norsk(f)) return tvungen(f) ? 1 : 0; String l = String.valueOf(f.language).toLowerCase(Locale.ROOT); return l.startsWith("sv") || l.startsWith("swe") ? 2 : l.startsWith("da") ? 3 : l.startsWith("en") ? 4 : 5; }
    private String lydNavn(Format f, int i) {
        String s = sporNavn(f, i), m = String.valueOf(f.sampleMimeType);
        String k = m.contains("eac3") ? "Dolby Digital Plus" : m.contains("ac3") ? "Dolby Digital" : m.contains("true-hd") ? "Dolby TrueHD" : m.contains("dts") ? "DTS" : "";
        String ch = f.channelCount >= 8 ? "7.1" : f.channelCount >= 6 ? "5.1" : f.channelCount == 2 ? "stereo" : "";
        return s + (k.isEmpty() ? "" : " · " + k) + (ch.isEmpty() ? "" : " · " + ch);
    }

    private void velgSpor(Tracks t) {
        if (t.getGroups().isEmpty()) return;
        boolean lyd = false, lydOk = false; Tracks.Group no = null; int noi = 0; JSArray tk = new JSArray(); boolean noLyd = false;
        for (Tracks.Group g : t.getGroups()) for (int i = 0; i < g.length; i++) {
            Format f = g.getTrackFormat(i);
            if (g.getType() == C.TRACK_TYPE_AUDIO) { lyd = true; if (g.isTrackSupported(i)) lydOk = true; if (g.isTrackSelected(i) && norsk(f)) noLyd = true; }
            if (g.getType() == C.TRACK_TYPE_TEXT && g.isTrackSupported(i)) { tk.put(String.valueOf(f.language)); if (norsk(f) && !tvungen(f) && no == null) { no = g; noi = i; } }
        }
        if (lyd && !lydOk) si("Lydformatet støttes ikke av pinnen eller TV-en", 6000);
        if (valgtTekst) return;
        valgtTekst = true;
        if (vilTekst && no != null) { paaSpor(no, noi); return; }
        if (vilTekst && vilOvs && !noLyd && ovsStart(t)) return;
        JSObject d = new JSObject(); d.put("ev", "spor"); d.put("k", key); d.put("tekst", tk); d.put("trenger", vilTekst && !noLyd); NativePlayerPlugin.send("film", d);
    }
    private void paaSpor(Tracks.Group g, int i) {
        ovsAv();
        extPaa = false; tekst.setVisibility(View.GONE);
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), i)).build());
    }
    /* ---------------- oversettelse av tekstsporet i filen ---------------- */
    private static final String[][] SPRAK = {{"en", "engelsk"}, {"sv", "svensk"}, {"da", "dansk"}, {"de", "tysk"}, {"nl", "nederlandsk"}, {"fr", "fransk"}, {"es", "spansk"}, {"it", "italiensk"}, {"pt", "portugisisk"}, {"fi", "finsk"}, {"pl", "polsk"}};
    /** Beste kilde: engelsk, svensk, dansk …; helst uten beskrivelser for hørselshemmede, aldri «bare fremmedspråk». */
    private Object[] ovsKilde(Tracks t) {
        Object[] best = null; int bp = 999;
        for (Tracks.Group g : t.getGroups()) if (g.getType() == C.TRACK_TYPE_TEXT) for (int i = 0; i < g.length; i++) {
            Format f = g.getTrackFormat(i); String l = String.valueOf(f.language).toLowerCase(Locale.ROOT), n = String.valueOf(f.label).toLowerCase(Locale.ROOT);
            if (!TekstForhand.kanLeses(f) || norsk(f) || tvungen(f) || n.contains("comment")) continue;
            int p = 900; for (int k = 0; k < SPRAK.length; k++) if (l.equals(SPRAK[k][0]) || l.startsWith(SPRAK[k][0] + "-")) { p = k * 10; break; }
            if (n.contains("sdh") || n.contains("cc") || (f.roleFlags & C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0) p += 3;
            if (p < bp && p < 900) { bp = p; best = new Object[]{g, i, p / 10}; }
        }
        return best;
    }
    private boolean ovsStart(Tracks t) {
        Object[] k = ovsKilde(t); if (k == null || player == null || forhand == null) return false;
        String[] sp = SPRAK[(Integer) k[2]];
        if (!sp[0].equals(ovsFra)) ovs.clear();
        avTekstspor(); extPaa = false; ovsFra = sp[0]; ovsNavn = sp[1]; ovsPaa = true; ovsMeldt = false; ovsVent = 0; ovsFeil = 0; forhand.aktiv = true;
        final Tracks.Group g = (Tracks.Group) k[0]; final int i = (Integer) k[1], ge = gen;
        /* gå via «av», så spilleren bytter til leseren som henter teksten på forhånd */
        h.postDelayed(() -> { if (player != null && ovsPaa && ge == gen) player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), i)).build()); }, 60);
        return true;
    }
    private void ovsAv() { ovsPaa = false; if (forhand != null) forhand.aktiv = false; }

    private void nyLinje(long s, long e, String t) {
        Sub foer = ovs.lowerEntry(s) == null ? null : ovs.lowerEntry(s).getValue();
        if (foer != null && foer.e < 0) foer.e = s;
        String x = Oversetter.rens(t);
        if (x.isEmpty() || ovs.containsKey(s)) return;
        Sub u = new Sub(); u.s = s; u.e = e; u.t = x; ovs.put(s, u);
    }

    /** Oversetter det som kommer de neste to minuttene, det nærmeste først. */
    private void oversett() {
        if (ovsJobb || System.currentTimeMillis() < ovsVent) return;
        final List<Sub> l = new ArrayList<>(); int tegn = 0; boolean haster = false;
        for (Sub u : ovs.tailMap(Math.max(0, pos - 6000)).values()) {
            if (u.n != null) continue;
            if (u.s > pos + 180000 || l.size() >= 40 || tegn > 2500) break;
            if (u.s < pos + 20000) haster = true;
            l.add(u); tegn += u.t.length();
        }
        if (l.isEmpty() || (!haster && l.size() < 12)) return;   // samle opp til gode, sammenhengende bolker
        final List<String> inn = new ArrayList<>(); for (Sub u : l) inn.add(u.t);
        final String fra = ovsFra; final int g = gen; ovsJobb = true;
        new Thread(() -> {
            List<String> ut = null; String f = "";
            try { ut = Oversetter.til(fra, inn); } catch (Exception e) { f = String.valueOf(e.getMessage()); }
            final List<String> u2 = ut; final String fe = f;
            h.post(() -> {
                ovsJobb = false; if (g != gen) return;
                if (u2 != null) { ovsFeil = 0; for (int i = 0; i < l.size(); i++) l.get(i).n = u2.get(i); android.util.Log.i("EskOvs", l.size() + " replikker, " + (l.get(0).s - pos) / 1000 + " s før de vises");
                    if (!ovsMeldt) { ovsMeldt = true; si("Norsk tekst, oversatt fra " + ovsNavn, 3000); } }
                else { ovsFeil++; boolean nei = fe != null && fe.contains("HTTP 4"); /* tjenesten sier nei: vent et kvarter */ ovsVent = System.currentTimeMillis() + (nei ? 900000L : Math.min(60000, 3000L * ovsFeil)); android.util.Log.w("EskOvs", "feil " + fe); if (ovsFeil == 3 || nei && ovsFeil == 1) si("Oversettelsen svarer ikke – viser " + ovsNavn + " tekst", 4000); }
            });
        }).start();
    }

    private void avTekstspor() { ovsAv(); if (player != null) player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()); bilder.removeAllViews(); }

    private void tegnCues(CueGroup g) {
        bilder.removeAllViews();
        if (extPaa || ovsPaa) return;
        StringBuilder b = new StringBuilder();
        for (Cue c : g.cues) {
            if (c.text != null) b.append(b.length() > 0 ? "\n" : "").append(c.text.toString().trim());
            else if (c.bitmap != null) {
                int W = surface.getWidth(), H = surface.getHeight(), ox = (root.getWidth() - W) / 2, oy = (root.getHeight() - H) / 2;
                int w = Math.round((c.size == Cue.DIMEN_UNSET ? .5f : c.size) * W), hh = c.bitmapHeight == Cue.DIMEN_UNSET ? w * c.bitmap.getHeight() / Math.max(1, c.bitmap.getWidth()) : Math.round(c.bitmapHeight * H);
                float x = c.position == Cue.DIMEN_UNSET ? .5f - (float) w / W / 2 : c.position, y = c.line == Cue.DIMEN_UNSET ? .85f : c.line;
                int px = Math.round(x * W), py = Math.round(y * H);
                if (c.positionAnchor == Cue.ANCHOR_TYPE_MIDDLE) px -= w / 2; else if (c.positionAnchor == Cue.ANCHOR_TYPE_END) px -= w;
                if (c.lineAnchor == Cue.ANCHOR_TYPE_MIDDLE) py -= hh / 2; else if (c.lineAnchor == Cue.ANCHOR_TYPE_END) py -= hh;
                ImageView v = new ImageView(this); v.setImageBitmap(c.bitmap); v.setScaleType(ImageView.ScaleType.FIT_XY);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, hh, Gravity.TOP | Gravity.LEFT); lp.leftMargin = ox + px; lp.topMargin = oy + py; bilder.addView(v, lp);
            }
        }
        visTekst(b.toString());
    }
    private void visTekst(String s) {
        if (s == null || s.isEmpty()) { if (tekst.getVisibility() != View.GONE) tekst.setVisibility(View.GONE); return; }
        if (tekst.getVisibility() == View.VISIBLE && s.equals(tekst.getTag())) return;
        tekst.setTag(s); tekst.setText(s.indexOf('<') >= 0 ? Html.fromHtml(s.replace("\n", "<br>"), 0) : s); tekst.setTextSize(TypedValue.COMPLEX_UNIT_SP, storrelse); tekst.setVisibility(View.VISIBLE);
    }
    private void tegnExt() {
        if (ovsPaa) {
            long t = pos - extOff; StringBuilder b = new StringBuilder(); java.util.Map.Entry<Long, Sub> x = ovs.floorEntry(t);
            for (int i = 0; i < 2 && x != null; i++) { Sub u = x.getValue(); if ((u.e < 0 ? u.s + 6000 : u.e) > t) b.insert(0, (u.n != null ? u.n : u.t) + (b.length() > 0 ? "\n" : "")); x = ovs.lowerEntry(x.getKey()); }
            visTekst(b.toString()); return;
        }
        if (!extPaa || ext.isEmpty()) return;
        long t = pos - extOff; int a = 0, z = ext.size() - 1;
        while (a < z) { int m = (a + z + 1) / 2; if (ext.get(m).s <= t) a = m; else z = m - 1; }
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, a - 2); i <= a; i++) { Sub s = ext.get(i); if (s.s <= t && s.e > t) b.append(b.length() > 0 ? "\n" : "").append(s.t); }
        visTekst(b.toString());
    }

    /* ---------------- skjerm ---------------- */
    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }
    private TextView txt(float sp, int c, boolean b) { TextView t = new TextView(this); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); t.setTextColor(c); t.setTypeface(Typeface.create(b ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL)); t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END); return t; }
    private static GradientDrawable flate(int c, int r) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(r); return g; }
    private static FrameLayout.LayoutParams fl(int w, int hh, int g) { return new FrameLayout.LayoutParams(w, hh, g); }

    private void bygg() {
        final int M = ViewGroup.LayoutParams.MATCH_PARENT, W = ViewGroup.LayoutParams.WRAP_CONTENT;
        root = new FrameLayout(this); root.setBackgroundColor(Color.BLACK);
        surface = new SurfaceView(this); root.addView(surface, fl(M, M, Gravity.CENTER));
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fit());
        bilder = new FrameLayout(this); root.addView(bilder, fl(M, M, Gravity.CENTER));
        tekst = txt(24, Color.WHITE, true); tekst.setSingleLine(false); tekst.setEllipsize(null); tekst.setGravity(Gravity.CENTER); tekst.setShadowLayer(dp(3), 0, dp(1), 0xFF000000); tekst.setBackground(flate(0x73000000, dp(6))); tekst.setPadding(dp(12), dp(4), dp(12), dp(5));
        FrameLayout.LayoutParams tl = fl(W, W, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL); tl.bottomMargin = dp(30); tl.leftMargin = tl.rightMargin = dp(90); root.addView(tekst, tl); tekst.setVisibility(View.GONE);
        spin = new ProgressBar(this); spin.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(LILLA)); root.addView(spin, fl(dp(52), dp(52), Gravity.CENTER));
        status = txt(17, Color.WHITE, false); status.setPadding(dp(18), dp(10), dp(18), dp(10)); status.setBackground(flate(FLATE, dp(14)));
        FrameLayout.LayoutParams sl = fl(W, W, Gravity.TOP | Gravity.CENTER_HORIZONTAL); sl.topMargin = dp(34); root.addView(status, sl); status.setVisibility(View.GONE);

        info = new LinearLayout(this); info.setOrientation(LinearLayout.VERTICAL); info.setPadding(dp(48), dp(70), dp(48), dp(28));
        info.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xF20D0C13, 0xB30D0C13, 0x000D0C13}));
        tittel = txt(26, Color.WHITE, true); info.addView(tittel);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); bar.setMax(1000);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{flate(0x40FFFFFF, dp(3)), new ClipDrawable(flate(0x59FFFFFF, dp(3)), Gravity.LEFT, ClipDrawable.HORIZONTAL), new ClipDrawable(flate(LILLA, dp(3)), Gravity.LEFT, ClipDrawable.HORIZONTAL)});
        ld.setId(0, android.R.id.background); ld.setId(1, android.R.id.secondaryProgress); ld.setId(2, android.R.id.progress); bar.setProgressDrawable(ld);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(M, dp(5)); bl.topMargin = dp(12); bl.bottomMargin = dp(8); info.addView(bar, bl);
        LinearLayout r = new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL); tid = txt(16, Color.WHITE, true); meta = txt(15, 0xFFB4B0C0, false); meta.setGravity(Gravity.END);
        r.addView(tid); r.addView(meta, new LinearLayout.LayoutParams(0, W, 1)); info.addView(r); root.addView(info, fl(M, W, Gravity.BOTTOM)); info.setVisibility(View.GONE);

        meny = new LinearLayout(this); meny.setOrientation(LinearLayout.VERTICAL); meny.setPadding(dp(14), dp(16), dp(14), dp(16)); meny.setBackground(flate(FLATE, dp(20)));
        for (int i = 0; i < ROWS; i++) { TextView t = txt(17, Color.WHITE, false); t.setPadding(dp(14), dp(8), dp(14), dp(8)); meny.addView(t, new LinearLayout.LayoutParams(M, W)); }
        FrameLayout.LayoutParams ml = fl(dp(380), W, Gravity.END | Gravity.CENTER_VERTICAL); ml.rightMargin = dp(36); root.addView(meny, ml); meny.setVisibility(View.GONE);
        setContentView(root);
    }
    private void fit() {
        if (root == null || root.getWidth() == 0) return;
        int W = root.getWidth(), H = root.getHeight(), w = W, hh = Math.round(W * vh / vw); if (hh > H) { hh = H; w = Math.round(H * vw / vh); }
        ViewGroup.LayoutParams o = surface.getLayoutParams(); if (o.width == w && o.height == hh) return; surface.setLayoutParams(fl(w, hh, Gravity.CENTER));
    }
    @SuppressWarnings("deprecation") private void immersive() { getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION); }
    private void si(String s, long ms) { status.setText(s); status.setVisibility(View.VISIBLE); h.removeCallbacks(hideStatus); if (ms > 0) h.postDelayed(hideStatus, ms); }
    private static String kl(long ms) { long s = Math.max(0, ms / 1000); return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60); }
    private void tegnTid() {
        long p = seekTo >= 0 ? seekTo : pos;
        tid.setText((player != null && !player.getPlayWhenReady() ? "Pause   " : "") + kl(p) + (dur > 0 ? " / " + kl(dur) : ""));
        bar.setProgress(dur > 0 ? (int) (p * 1000 / dur) : 0); bar.setSecondaryProgress(dur > 0 && player != null ? (int) (player.getBufferedPosition() * 1000 / dur) : 0);
        StringBuilder b = new StringBuilder(); Format f = player == null ? null : player.getVideoFormat(), a = player == null ? null : player.getAudioFormat();
        if (f != null && f.width > 0) b.append(f.width >= 3000 ? "4K" : f.width >= 1800 ? "1080p" : f.width >= 1200 ? "720p" : f.height + "p");
        if (f != null && f.colorInfo != null && (f.colorInfo.colorTransfer == C.COLOR_TRANSFER_ST2084 || f.colorInfo.colorTransfer == C.COLOR_TRANSFER_HLG)) b.append(" HDR");
        if (a != null && a.channelCount > 0) b.append(b.length() > 0 ? " · " : "").append(a.channelCount >= 8 ? "7.1" : a.channelCount >= 6 ? "5.1" : "stereo");
        meta.setText((b.length() > 0 ? b + "     " : "") + "◀ ▶ spol    OK pause    ▼ tekst og lyd");
    }
    private void visInfo(long ms) { tegnTid(); info.setVisibility(View.VISIBLE); h.removeCallbacks(hideInfo); h.postDelayed(hideInfo, ms); }

    /* ---------------- meny: tekst og lyd ---------------- */
    private void hode(String t) { Row r = new Row(t); r.head = true; rows.add(r); }
    private Row rad(String t, boolean on, Runnable ok) { Row r = new Row(t); r.on = on; r.ok = ok; rows.add(r); return r; }
    private void byggMeny() {
        rows.clear(); if (player == null) return;
        boolean sporPaa = false; List<Runnable> lyd = new ArrayList<>();
        hode("Teksting"); Row av = rad("Av", false, () -> { extPaa = false; avTekstspor(); tekst.setVisibility(View.GONE); });
        Object[] ok0 = ovsKilde(player.getCurrentTracks()); if (ok0 != null) rad("Norsk (oversatt fra " + SPRAK[(Integer) ok0[2]][1] + ")", ovsPaa, () -> ovsStart(player.getCurrentTracks()));
        if (!ext.isEmpty()) rad(extNavn + " (hentet)", extPaa, () -> { avTekstspor(); extPaa = true; });
        int n = 0; final List<Object[]> tx = new ArrayList<>();
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) if (g.getType() == C.TRACK_TYPE_TEXT) for (int i = 0; i < g.length; i++) if (g.isTrackSupported(i)) tx.add(new Object[]{g, i});
        tx.sort((a, b) -> Integer.compare(rang(((Tracks.Group) a[0]).getTrackFormat((Integer) a[1])), rang(((Tracks.Group) b[0]).getTrackFormat((Integer) b[1]))));
        for (Object[] o : tx) { final Tracks.Group g = (Tracks.Group) o[0]; final int k = (Integer) o[1]; boolean on = g.isTrackSelected(k) && !extPaa && !ovsPaa; sporPaa |= on; rad(sporNavn(g.getTrackFormat(k), n++), on, () -> paaSpor(g, k)); }
        av.on = !sporPaa && !extPaa && !ovsPaa;
        final int tekstSlutt = rows.size();
        rad(ext.isEmpty() ? "Hent norsk tekst" : "Hent en annen tekst", false, () -> { JSObject d = new JSObject(); d.put("ev", "hent"); d.put("k", key); d.put("neste", !ext.isEmpty()); NativePlayerPlugin.send("film", d); si("Leter etter norsk tekst …", 0); lukkMeny(); });
        if (extPaa || ovsPaa) rad("Tekst kommer " + (extOff == 0 ? "i takt" : String.format(new Locale("nb"), "%.1f s %s", Math.abs(extOff) / 1000f, extOff > 0 ? "senere" : "tidligere")), false, null).adj = new Runnable[]{() -> extOff -= 500, () -> extOff += 500};
        rad("Størrelse " + (storrelse <= 20 ? "liten" : storrelse <= 24 ? "vanlig" : storrelse <= 28 ? "stor" : "ekstra stor"), false, null).adj = new Runnable[]{() -> str(-4), () -> str(4)};
        if (rows.size() - tekstSlutt > 0 && tekstSlutt > 4) { List<Row> f = new ArrayList<>(rows.subList(tekstSlutt, rows.size())); int fra = 2 + (ext.isEmpty() ? 0 : 1) + (ok0 == null ? 0 : 1); while (fra < tekstSlutt && rows.get(fra).t.startsWith("Norsk")) fra++; rows.subList(tekstSlutt, rows.size()).clear(); rows.addAll(fra, f); }
        hode("Lyd"); n = 0;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) if (g.getType() == C.TRACK_TYPE_AUDIO) for (int i = 0; i < g.length; i++) {
            final int k = i; boolean ok = g.isTrackSupported(i); Row r = rad(lydNavn(g.getTrackFormat(i), n++) + (ok ? "" : " (støttes ikke)"), g.isTrackSelected(i), !ok ? null : () -> player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), k)).build())); }
        if (harNeste) { hode("Episode"); rad("Neste episode", false, () -> { lukkMeny(); send("neste"); si("Neste episode …", 0); }); }
        mi = Math.max(0, Math.min(mi, rows.size() - 1)); if (rows.get(mi).head) mi++;
    }
    private void str(int d) { storrelse = Math.max(20, Math.min(32, storrelse + d)); getSharedPreferences("film", MODE_PRIVATE).edit().putInt("tekst", storrelse).apply(); tekst.setTextSize(TypedValue.COMPLEX_UNIT_SP, storrelse); }
    private void tegnMeny() {
        int st = Math.max(0, Math.min(mi - ROWS / 2, rows.size() - ROWS));
        for (int i = 0; i < ROWS; i++) {
            TextView t = (TextView) meny.getChildAt(i); int j = st + i; if (j >= rows.size()) { t.setVisibility(View.GONE); continue; }
            Row r = rows.get(j); t.setVisibility(View.VISIBLE); t.setText(r.head ? r.t : (r.on ? "✓  " : r.adj != null ? "◀  " : "     ") + r.t + (r.adj != null ? "  ▶" : ""));
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, r.head ? 14 : 17); t.setTextColor(r.head ? 0xFFB4B0C0 : j == mi ? MORK : Color.WHITE); t.setBackground(j == mi ? flate(LILLA, dp(12)) : null);
        }
    }
    private void apneMeny() { menyOpen = true; mi = 1; byggMeny(); for (int i = 0; i < rows.size(); i++) if (rows.get(i).on) { mi = i; break; } tegnMeny(); info.setVisibility(View.GONE); meny.setVisibility(View.VISIBLE); }
    private void lukkMeny() { menyOpen = false; meny.setVisibility(View.GONE); }
    private void flytt(int d) { int i = mi; do { i += d; } while (i >= 0 && i < rows.size() && rows.get(i).head); if (i >= 0 && i < rows.size()) { mi = i; tegnMeny(); } }

    /* ---------------- fjernkontroll ---------------- */
    private void spol(int retn, int rep) {
        if (player == null || !klar) return;
        long st = rep > 24 ? 60000 : rep > 10 ? 30000 : 10000;
        if (seekTo < 0) seekTo = player.getCurrentPosition();
        seekTo = Math.max(0, seekTo + retn * st); if (dur > 0) seekTo = Math.min(seekTo, Math.max(0, dur - 5000));
        visInfo(4000); h.removeCallbacks(commitSeek); h.postDelayed(commitSeek, 550);
    }
    private void pause() { if (player == null || !klar) return; boolean p = !player.getPlayWhenReady(); player.setPlayWhenReady(p); visInfo(2500); if (!p) send("pos"); }

    @Override public boolean onKeyDown(int c, KeyEvent e) {
        int rep = e.getRepeatCount();
        if (menyOpen) switch (c) {
            case KeyEvent.KEYCODE_DPAD_UP: flytt(-1); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: flytt(1); return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT: { Row r = rows.get(mi); if (r.adj != null) { r.adj[c == KeyEvent.KEYCODE_DPAD_LEFT ? 0 : 1].run(); byggMeny(); tegnMeny(); } return true; }
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: if (rep == 0) { Row r = rows.get(mi); if (r.ok != null) { r.ok.run(); if (menyOpen) h.postDelayed(() -> { if (menyOpen) { byggMeny(); tegnMeny(); } }, 150); } } return true;
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_MENU: lukkMeny(); return true;
        }
        switch (c) {
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_MEDIA_REWIND: spol(-1, rep); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: spol(1, rep); return true;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_SPACE: if (rep == 0) pause(); return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY: if (player != null && !player.getPlayWhenReady()) pause(); return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: if (player != null && player.getPlayWhenReady()) pause(); return true;
            case KeyEvent.KEYCODE_MEDIA_NEXT: if (harNeste) { send("neste"); si("Neste episode …", 0); } return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_MENU: case KeyEvent.KEYCODE_CAPTIONS: case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK: if (player != null) apneMeny(); return true;
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_INFO: visInfo(5000); return true;
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_MEDIA_STOP: finish(); return true;
            default: return super.onKeyDown(c, e);
        }
    }
}
