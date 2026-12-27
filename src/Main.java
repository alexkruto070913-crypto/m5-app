package cam.m5;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;

public class Main extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(40, 200, 40, 40);
        Button start = new Button(this), stop = new Button(this);
        start.setText("СТАРТ");
        stop.setText("СТОП");
        box.addView(start);
        box.addView(stop);
        setContentView(box);
        requestPermissions(Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        start.setOnClickListener(v -> startActivityForResult(m.createScreenCaptureIntent(), 2));
        stop.setOnClickListener(v -> stopService(new Intent(this, Cast.class)));
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 2 && res == RESULT_OK)
            startForegroundService(new Intent(this, Cast.class).putExtra("res", res).putExtra("data", data));
    }
}
