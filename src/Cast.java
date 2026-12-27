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
import java.io.ByteArrayOutputStream;
import java.util.*;

public class Cast extends Service {
    static int quality = 45, zoom = 10, shift = 50, shutter = 87, rot = 3;   // поворот: 0, 90, 180, 270
    static boolean running;
    static String status = "";
    static Bitmap last;

    static UUID id(String n) { return UUID.fromString("6e40000" + n + "-b5a3-f393-e0a9-e50e24dcca9e"); }
    final Handler h = new Handler(Looper.getMainLooper());
    final ArrayDeque<byte[]> queue = new ArrayDeque<>();
    MediaProjection proj;
    ImageReader reader;
    BluetoothGatt gatt;
    BluetoothGattCharacteristic rx;
    BluetoothLeScanner scanner;
    boolean ready, waiting, video;
    long sent, recStart, recSent;
    boolean gallery, galDirty;
    int item;
    final List<long[]> items = new ArrayList<>();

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
        int w = d.widthPixels / 3, ht = d.heightPixels / 3;
        reader = ImageReader.newInstance(w, ht, PixelFormat.RGBA_8888, 2);
        proj.createVirtualDisplay("m5", w, ht, d.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, h);
        running = true;
        scan();
        h.post(tick);
        return START_NOT_STICKY;
    }

    void scan() {
        BluetoothAdapter a = getSystemService(BluetoothManager.class).getAdapter();
        scanner = a.getBluetoothLeScanner();
        if (scanner == null) { status = "Включите Bluetooth"; return; }
        status = "Ищу M5Cam...";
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

    // стик отключился: закрываем и ищем снова
    void lost() {
        ready = false;
        waiting = false;
        queue.clear();
        if (gatt != null) gatt.close();
        gatt = null;
        if (running) h.postDelayed(() -> { if (running && gatt == null) scan(); }, 1500);
    }

    void command(String s) {
        if (s.equals("OK")) waiting = false;
        else if (s.startsWith("M:")) {
            video = s.equals("M:2");
            recStart = 0;
            gallery = s.equals("M:3");
            if (gallery) loadGallery();
        }
        else if (s.startsWith("J:")) quality = Integer.parseInt(s.substring(2));
        else if (s.equals("NEXT") && !items.isEmpty()) { item = (item + 1) % items.size(); galDirty = true; }
        else if (s.equals("SHOT") && Tap.inst != null) {
            Tap.inst.shutter(shutter);
            if (video) {
                recStart = recStart == 0 ? SystemClock.elapsedRealtime() : 0;
                recSent = 0;
                if (recStart == 0) send("S--;1;0;0");
            }
        }
    }

    // 30 последних фото и видео телефона
    void loadGallery() {
        items.clear();
        item = 0;
        try (android.database.Cursor c = getContentResolver().query(
                android.provider.MediaStore.Files.getContentUri("external"),
                new String[]{"_id", "media_type"}, "media_type IN (1,3)", null, "date_added DESC")) {
            while (c != null && c.moveToNext() && items.size() < 30)
                items.add(new long[]{c.getLong(0), c.getInt(1)});
        }
        if (items.isEmpty()) send("LNO FILES / NO ACCESS");
        galDirty = true;
    }

    Bitmap thumb() {
        long[] it = items.get(item);
        boolean vid = it[1] == 3;
        send("L" + (item + 1) + "/" + items.size() + (vid ? " VIDEO" : " PHOTO"));
        if (Build.VERSION.SDK_INT < 29) return null;
        android.net.Uri base = vid ? android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                : android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        try {
            Bitmap t = getContentResolver().loadThumbnail(
                    android.content.ContentUris.withAppendedId(base, it[0]), new android.util.Size(320, 180), null);
            Bitmap out = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888);
            float k = Math.min(160f / t.getWidth(), 90f / t.getHeight());
            float w = t.getWidth() * k, ht = t.getHeight() * k;
            new Canvas(out).drawBitmap(t, null,
                    new RectF((160 - w) / 2, (90 - ht) / 2, (160 + w) / 2, (90 + ht) / 2), null);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    void send(String s) {
        queue.add(s.getBytes());
        if (queue.size() == 1) next();
    }

    final BluetoothGattCallback events = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int st, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) g.requestMtu(247);
            else if (state == BluetoothProfile.STATE_DISCONNECTED) h.post(() -> lost());
        }
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int st) { g.discoverServices(); }
        @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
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
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) {
            h.post(() -> { ready = true; status = "Подключено. Откройте камеру"; });
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            String s = new String(c.getValue());
            h.post(() -> command(s));
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int st) {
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
            long now = SystemClock.elapsedRealtime();
            if (ready && queue.isEmpty()) {
                if (recStart != 0 && now - recSent > 1000) {
                    recSent = now;
                    send("S--;1;1;" + (now - recStart) / 1000);
                } else frame();
            }
            h.postDelayed(this, 80);
        }
    };

    void frame() {
        if (waiting && SystemClock.elapsedRealtime() - sent < 1500) return;
        if (gallery) {
            if (!galDirty || items.isEmpty()) return;
            galDirty = false;
            Bitmap t = thumb();
            if (t != null) { last = t; push(); }
            return;
        }
        Image img = reader.acquireLatestImage();
        if (img == null) return;
        Image.Plane pl = img.getPlanes()[0];
        int w = img.getWidth(), ht = img.getHeight();
        Bitmap full = Bitmap.createBitmap(pl.getRowStride() / pl.getPixelStride(), ht, Bitmap.Config.ARGB_8888);
        full.copyPixelsFromBuffer(pl.getBuffer());
        img.close();
        Matrix m = new Matrix();
        m.postRotate(rot * 90);
        full = Bitmap.createBitmap(full, 0, 0, w, ht, m, true);
        w = full.getWidth();
        ht = full.getHeight();
        int cw = w * 10 / zoom, ch = cw * 9 / 16;
        if (ch > ht) { ch = ht * 10 / zoom; cw = ch * 16 / 9; }
        Bitmap crop = Bitmap.createBitmap(full, (w - cw) / 2, (ht - ch) * shift / 100, cw, ch);
        last = Bitmap.createScaledBitmap(crop, 160, 90, true);
        push();
    }

    void push() {
        boolean idle = queue.isEmpty();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        last.compress(Bitmap.CompressFormat.JPEG, quality, out);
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
        if (idle) next();
    }

    @Override public void onDestroy() {
        running = false;
        last = null;
        h.removeCallbacksAndMessages(null);
        if (scanner != null) try { scanner.stopScan(found); } catch (Exception ignored) {}
        if (gatt != null) gatt.close();
        if (proj != null) proj.stop();
    }
}
