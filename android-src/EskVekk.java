package no.minitv.app;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/** Gjennomsiktig vindu som bare slår på skjermen når pinnen vekkes fra fjernstyringen, og lukker seg selv. */
public class EskVekk extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true); setTurnScreenOn(true);
        new Handler(Looper.getMainLooper()).postDelayed(this::finish, 1500);
    }
}
