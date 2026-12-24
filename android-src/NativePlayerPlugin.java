package no.minitv.app;

import android.content.Intent;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * Innebygd Android-spiller for direkte-TV (ExoPlayer).
 * Lettere og jevnere enn nettleserspilleren på enkle TV-bokser (f.eks. Xiaomi TV Stick med 1 GB minne).
 * Appen sender kanallista og hvilken kanal som skal spilles; spilleren melder tilbake ved kanalbytte og når den lukkes.
 */
@CapacitorPlugin(name = "NativePlayer")
public class NativePlayerPlugin extends Plugin {
    static volatile NativePlayerPlugin inst;
    static volatile String pendingItems = "[]";
    static volatile int pendingIndex = 0;
    static volatile boolean pendingHz = false;

    @Override
    public void load() {
        inst = this;
    }

    @PluginMethod
    public void play(PluginCall call) {
        try {
            pendingItems = call.getString("items", "[]");
            Integer i = call.getInt("index", 0);
            pendingIndex = i == null ? 0 : i;
            pendingHz = Boolean.TRUE.equals(call.getBoolean("hz", false));
            Intent it = new Intent(getContext(), NativePlayerActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            getActivity().startActivity(it);
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    /** Film eller episode i egen spiller (TV). */
    @PluginMethod
    public void film(PluginCall call) {
        try {
            NativeFilmActivity.pending = call.getString("item", "{}");
            Intent it = new Intent(getContext(), NativeFilmActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            getActivity().startActivity(it);
            call.resolve();
        } catch (Exception e) { call.reject(String.valueOf(e.getMessage())); }
    }

    /** Programinfo for kanalen som vises (hentes av appen ved kanalbytte). */
    @PluginMethod
    public void prog(PluginCall call) { NativePlayerActivity.prog(call.getString("key", ""), call.getString("ep", "[]")); call.resolve(); }

    @PluginMethod
    public void filmTekst(PluginCall call) { NativeFilmActivity.tekstInn(call.getString("k", ""), call.getString("srt", ""), call.getString("navn", "Norsk")); call.resolve(); }

    @PluginMethod
    public void filmMelding(PluginCall call) { NativeFilmActivity.melding(call.getString("k", ""), call.getString("t", "")); call.resolve(); }

    @PluginMethod
    public void available(PluginCall call) {
        JSObject r = new JSObject();
        r.put("ok", true);
        r.put("v", 2);
        r.put("film", true);
        call.resolve(r);
    }

    void emit(String ev, JSObject d) {
        notifyListeners(ev, d, true);
    }

    static void send(String ev, JSObject d) {
        NativePlayerPlugin p = inst;
        if (p != null) {
            try { p.emit(ev, d); } catch (Exception ignored) { }
        }
    }
}
