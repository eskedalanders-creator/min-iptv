package no.minitv.app;

import android.content.Context;
import android.os.Looper;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.text.Cue;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.exoplayer.BaseRenderer;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.FormatHolder;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.extractor.text.CueDecoder;
import androidx.media3.extractor.text.CuesWithTiming;

import java.nio.ByteBuffer;
import java.util.ArrayList;

/**
 * Leser tekstsporet i filen så langt fram som spilleren har bufret, i stedet for idet teksten skal vises.
 * Slik rekker teksten å bli oversatt i god tid. Bare aktiv når oversettelse er valgt.
 */
final class TekstForhand extends BaseRenderer {
    interface Mottak { void linje(long startMs, long endMs, String tekst); }

    volatile boolean aktiv = false;
    private final Mottak ut;
    private final DecoderInputBuffer buf = new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL);
    private final CueDecoder dekoder = new CueDecoder();
    private long offset = 0;
    private boolean slutt = false;

    TekstForhand(Mottak m) { super(C.TRACK_TYPE_TEXT); ut = m; }

    /** Tekst (ikke bildebaserte undertekster) kan oversettes. */
    static boolean kanLeses(Format f) {
        String m = String.valueOf(f.sampleMimeType) + " " + f.codecs;
        return m.contains("x-media3-cues") && !m.contains("pgs") && !m.contains("vobsub") && !m.contains("dvbsub");
    }

    @Override public String getName() { return "TekstForhand"; }
    @Override public int supportsFormat(Format f) { return RendererCapabilities.create(aktiv && kanLeses(f) ? C.FORMAT_HANDLED : C.FORMAT_UNSUPPORTED_TYPE); }
    @Override protected void onStreamChanged(Format[] f, long startUs, long offsetUs, MediaSource.MediaPeriodId id) { offset = offsetUs; slutt = false; }
    @Override protected void onPositionReset(long posUs, boolean joining) { slutt = false; }
    @Override public boolean isReady() { return true; }
    @Override public boolean isEnded() { return slutt; }

    @Override public void render(long posUs, long elapsedUs) {
        for (int i = 0; i < 40 && !slutt; i++) {
            FormatHolder h = getFormatHolder();
            buf.clear();
            int r = readSource(h, buf, 0);
            if (r == C.RESULT_FORMAT_READ) continue;
            if (r != C.RESULT_BUFFER_READ) return;
            if (buf.isEndOfStream()) { slutt = true; return; }
            buf.flip();
            ByteBuffer d = buf.data;
            if (d == null) continue;
            try {
                CuesWithTiming c = dekoder.decode(buf.timeUs, d.array(), d.arrayOffset(), d.limit());
                StringBuilder b = new StringBuilder();
                for (Cue q : c.cues) if (q.text != null) b.append(b.length() > 0 ? "\n" : "").append(q.text.toString().trim());
                long s = (buf.timeUs - offset) / 1000;
                ut.linje(s, c.durationUs == C.TIME_UNSET ? -1 : s + c.durationUs / 1000, b.toString());
            } catch (Exception ignored) { }
        }
    }

    static final class Fabrikk extends DefaultRenderersFactory {
        private final TekstForhand t;
        Fabrikk(Context c, TekstForhand t) { super(c); this.t = t; }
        @Override protected void buildTextRenderers(Context c, TextOutput o, Looper l, int mode, ArrayList<Renderer> out) { out.add(t); super.buildTextRenderers(c, o, l, mode, out); }
    }
}
