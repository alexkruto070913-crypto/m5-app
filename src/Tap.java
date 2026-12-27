package cam.m5;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Point;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

public class Tap extends AccessibilityService {
    static Tap inst;
    @Override public void onServiceConnected() { inst = this; }
    @Override public void onDestroy() { inst = null; }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    // нажимает на кнопку спуска: снизу по центру, в альбомной ориентации справа
    void shutter(int percent) {
        Point s = new Point();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealSize(s);
        float k = percent / 100f;
        Path p = new Path();
        if (s.x > s.y) p.moveTo(s.x * k, s.y / 2f);
        else p.moveTo(s.x / 2f, s.y * k);
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null);
    }
}
