package no.minitv.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/** Valgfri oppstart når enheten starter. Av som standard – slås på under Innstillinger i appen. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !"android.intent.action.QUICKBOOT_POWERON".equals(a)) return;
        if (!c.getSharedPreferences("esk", Context.MODE_PRIVATE).getBoolean("autostart", false)) return;
        final PendingResult pr = goAsync();
        final Context app = c.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                Intent m = new Intent(app, MainActivity.class);
                m.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                app.startActivity(m);
            } catch (Exception ignored) { }
            pr.finish();
        }, 1500);
    }
}
