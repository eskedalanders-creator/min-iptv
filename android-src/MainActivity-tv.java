package no.minitv.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(CastPlugin.class);
        registerPlugin(AutoBridgePlugin.class);
        registerPlugin(NativePlayerPlugin.class);
        registerPlugin(HomeControlPlugin.class);
        registerPlugin(AppLauncherPlugin.class);
        registerPlugin(NetToolsPlugin.class);
        super.onCreate(savedInstanceState);
        /* Posisjon brukes bare for å sperre bilde i bilen når den beveger seg */
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && !getPackageManager().hasSystemFeature("android.software.leanback")) {
            String[] p = Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
            ActivityCompat.requestPermissions(this, p, 77);
        }
    }
}
