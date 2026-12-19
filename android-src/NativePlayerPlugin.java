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
            Intent it = new Intent(getContext(), NativePlayerActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            getActivity().startActivity(it);
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void available(PluginCall call) {
        JSObject r = new JSObject();
        r.put("ok", true);
        r.put("v", 1);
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
