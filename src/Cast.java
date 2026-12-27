package cam.m5;

import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Intent;
import android.graphics.*;
import android.hardware.display.DisplayManager;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.*;
import android.os.*;
import android.util.DisplayMetrics;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.util.*;

public class Cast extends Service {
    static UUID id(String n) { return UUID.fromString("6e40000" + n + "-b5a3-f393-e0a9-e50e24dcca9e"); }
    final Handler h = new Handler(Looper.getMainLooper());
    final ArrayDeque<byte[]> queue = new ArrayDeque<>();
    MediaProjection proj;
    ImageReader reader;
    BluetoothGatt gatt;
    BluetoothGattCharacteristic rx;
    BluetoothLeScanner scanner;
    boolean ready, waiting;
    long sent;

    void toast(String s) { h.post(() -> Toast.makeText(this, s, Toast.LENGTH_SHORT).show()); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        if (i == null || proj != null) return START_NOT_STICKY;
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("c", "M5Cam", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "c")
                .setContentTitle("M5Cam передаёт экран")
                .setSmallIcon(android.R.drawable.ic_menu_camera).build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, 32); else startForeground(1, n);
        proj = getSystemService(MediaProjectionManager.class)
                .getMediaProjection(i.getIntExtra("res", 0), i.getParcelableExtra("data"));
        proj.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { stopSelf(); }
        }, h);
        DisplayMetrics d = getResources().getDisplayMetrics();
        int w = d.widthPixels / 4, ht = d.heightPixels / 4;
        reader = ImageReader.newInstance(w, ht, PixelFormat.RGBA_8888, 2);
        proj.createVirtualDisplay("m5", w, ht, d.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, h);
        scan();
        h.post(tick);
        return START_NOT_STICKY;
    }

    void scan() {
        scanner = getSystemService(BluetoothManager.class).getAdapter().getBluetoothLeScanner();
        if (scanner == null) { toast("Включите Bluetooth"); stopSelf(); return; }
        toast("Ищу M5Cam...");
        scanner.startScan(Collections.singletonList(new ScanFilter.Builder().setDeviceName("M5Cam").build()),
                new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), found);
    }

    final ScanCallback found = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) {
            if (gatt != null) return;
            scanner.stopScan(this);
            gatt = r.getDevice().connectGatt(Cast.this, false, events, BluetoothDevice.TRANSPORT_LE);
        }
    };

    final BluetoothGattCallback events = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) g.requestMtu(247);
            else if (state == BluetoothProfile.STATE_DISCONNECTED) { toast("Стик отключился"); h.post(() -> stopSelf()); }
        }
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) { g.discoverServices(); }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService s = g.getService(id("1"));
            if (s == null) return;
            rx = s.getCharacteristic(id("2"));
            rx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            BluetoothGattCharacteristic tx = s.getCharacteristic(id("3"));
            g.setCharacteristicNotification(tx, true);
            BluetoothGattDescriptor c = tx.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"));
            c.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            g.writeDescriptor(c);
        }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            h.post(() -> { ready = true; toast("Подключено. Откройте камеру"); });
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if ("OK".equals(new String(c.getValue()))) h.post(() -> waiting = false);
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            h.post(() -> next());
        }
    };

    void next() {
        byte[] p = queue.poll();
        if (p == null || gatt == null) return;
        rx.setValue(p);
        if (!gatt.writeCharacteristic(rx)) queue.clear();
    }

    final Runnable tick = new Runnable() {
        @Override public void run() {
            frame();
            h.postDelayed(this, 120);
        }
    };

    void frame() {
        if (!ready || !queue.isEmpty() || (waiting && SystemClock.elapsedRealtime() - sent < 1500)) return;
        Image img = reader.acquireLatestImage();
        if (img == null) return;
        Image.Plane pl = img.getPlanes()[0];
        int w = img.getWidth(), ht = img.getHeight();
        Bitmap full = Bitmap.createBitmap(pl.getRowStride() / pl.getPixelStride(), ht, Bitmap.Config.ARGB_8888);
        full.copyPixelsFromBuffer(pl.getBuffer());
        img.close();
        // середина экрана в формате 16:9
        int cw = w, ch = w * 9 / 16;
        if (ch > ht) { ch = ht; cw = ht * 16 / 9; }
        Bitmap crop = Bitmap.createBitmap(full, (w - cw) / 2, (ht - ch) / 2, cw, ch);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Bitmap.createScaledBitmap(crop, 160, 90, true).compress(Bitmap.CompressFormat.JPEG, 40, out);
        byte[] b = out.toByteArray();
        if (b.length > 9000) return;
        queue.add(new byte[]{'F', (byte) b.length, (byte) (b.length >> 8)});
        for (int i = 0; i < b.length; i += 180) {
            int n = Math.min(180, b.length - i);
            byte[] p = new byte[n + 1];
            p[0] = 'D';
            System.arraycopy(b, i, p, 1, n);
            queue.add(p);
        }
        waiting = true;
        sent = SystemClock.elapsedRealtime();
        next();
    }

    @Override public void onDestroy() {
        h.removeCallbacks(tick);
        if (scanner != null) try { scanner.stopScan(found); } catch (Exception ignored) {}
        if (gatt != null) gatt.close();
        if (proj != null) proj.stop();
    }
}
