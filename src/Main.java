package cam.m5;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.function.IntConsumer;

public class Main extends Activity {
    final Handler h = new Handler(Looper.getMainLooper());
    LinearLayout box;
    TextView status;
    ImageView preview;
    Button start;
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }
    <T extends View> T add(T v, int height) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, height < 0 ? height : dp(height));
        p.topMargin = dp(10);
        box.addView(v, p);
        return v;
    }
    TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return add(t, -2);
    }
    Button button(String s, int color) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextColor(Color.WHITE);
        b.setBackground(round(color, 28));
        return add(b, 56);
    }
    void slider(String name, int max, int value, IntConsumer set) {
        text(name, 14, Color.LTGRAY);
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setProgress(value);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int v, boolean u) { set.accept(v); }
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) {}
        });
        add(s, 36);
    }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(36), dp(20), dp(20));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);
        scroll.addView(box);
        setContentView(scroll);

        text("M5CAM", 30, Color.WHITE).setLetterSpacing(0.2f);
        status = text("", 16, Color.CYAN);
        preview = add(new ImageView(this), 180);
        preview.setBackground(round(0xFF161616, 12));
        start = button("● СТАРТ", 0xFFD32F2F);
        Button turn = button("Поворот: " + Cast.rot * 90 + "°", 0xFF333333);
        turn.setOnClickListener(v -> {
            Cast.rot = (Cast.rot + 1) % 4;
            turn.setText("Поворот: " + Cast.rot * 90 + "°");
        });
        slider("Чёткость картинки", 50, Cast.quality - 20, v -> Cast.quality = v + 20);
        slider("Увеличение", 20, Cast.zoom - 10, v -> Cast.zoom = v + 10);
        slider("Сдвиг кадра вверх / вниз", 100, Cast.shift, v -> Cast.shift = v);
        slider("Где кнопка спуска в камере", 30, Cast.shutter - 68, v -> Cast.shutter = v + 68);
        button("Разрешить спуск кнопкой M5", 0xFF333333).setOnClickListener(
                v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        requestPermissions(Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                    "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_MEDIA_VIDEO",
                    "android.permission.READ_EXTERNAL_STORAGE"}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
        start.setOnClickListener(v -> {
            if (Cast.running) stopService(new Intent(this, Cast.class));
            else startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), 2);
        });
        h.post(refresh);
    }

    final Runnable refresh = new Runnable() {
        public void run() {
            status.setText((Cast.running ? Cast.status : "Нажмите СТАРТ")
                    + (Tap.inst != null ? "\nСпуск M5: включён" : "\nСпуск M5: выключен"));
            start.setText(Cast.running ? "■ СТОП" : "● СТАРТ");
            preview.setImageBitmap(Cast.last);
            h.postDelayed(this, 300);
        }
    };

    @Override protected void onDestroy() {
        h.removeCallbacks(refresh);
        super.onDestroy();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 2 && res == RESULT_OK)
            startForegroundService(new Intent(this, Cast.class).putExtra("res", res).putExtra("data", data));
    }
}
